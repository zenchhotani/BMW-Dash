package com.zen.bmwdash

import android.content.ContentResolver
import android.content.ContentValues
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.meta.wearable.dat.camera.types.VideoFrame
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Meta Ray-Ban Display glasses as the picture source. The glasses send compressed H.265 over Bluetooth;
 * the phone decodes it onto the screen, hands pictures to the AI and records the stream into clips without
 * re-encoding. The connection itself belongs to [MetaHud]. Only created when turned on in Glasses.
 */
internal class MetaCamera(private val view: SurfaceView, private val host: RokidCamera.Host) : PictureSource, MetaHud.CameraSink {
    private val lock = Object()
    @Volatile private var closed = false
    @Volatile private var live = false
    @Volatile private var copying = false
    private var surface: Surface? = null
    private var codec: MediaCodec? = null
    private var width = 0
    private var height = 0
    private var vps: ByteArray? = null
    private var sps: ByteArray? = null
    private var pps: ByteArray? = null
    private var csd: ByteArray? = null
    private var needKey = true
    private var lastKey: ByteArray? = null
    private var lastKeyUs = 0L
    private var lastCopyAt = 0L
    private var copyBmp: Bitmap? = null
    private var copyBuf: ByteBuffer? = null
    private val copyThread = HandlerThread("meta-copy").also { it.start() }
    private val copyHandler = Handler(copyThread.looper)

    // recording
    private var muxer: MediaMuxer? = null
    private var pfd: ParcelFileDescriptor? = null
    private var clipUri: Uri? = null
    private var clipResolver: ContentResolver? = null
    private var clip: UsbCamera.Clip? = null
    private var track = -1
    private var muxing = false
    private var clipT0 = -1L

    override fun start() {
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(h: SurfaceHolder) { synchronized(lock) { surface = h.surface; startDecoder() } }
            override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, hh: Int) {}
            override fun surfaceDestroyed(h: SurfaceHolder) { synchronized(lock) { stopDecoder(); surface = null } }
        })
        val hud = MetaHud.instance
        if (hud == null) { host.onNote("Connect the Meta glasses in Glasses first"); return }
        hud.setCameraSink(this)
        host.onNote("Waiting for the Meta glasses camera…")
    }

    override fun live(): Boolean = live && !closed

    override fun onGlassesStream(streaming: Boolean, text: String) {
        if (!streaming && live && (text == "STOPPED" || text == "CLOSED")) lost("Glasses camera stopped")
    }

    private fun lost(why: String) {
        val was: Boolean
        synchronized(lock) {
            was = live; live = false
            stopDecoder(); finishClip(false)
            vps = null; sps = null; pps = null; csd = null; lastKey = null
        }
        if (was && !closed) host.onUsbLost(why)
    }

    override fun onGlassesFrame(frame: VideoFrame) {
        if (closed || !frame.isCompressed) return
        val buf = frame.buffer
        val data = ByteArray(buf.remaining())
        val pos = buf.position(); buf.get(data); buf.position(pos)
        var key = false
        // pick out parameter sets (32 VPS, 33 SPS, 34 PPS) and note full pictures (16..21)
        for ((s, e) in nals(data)) {
            if (e - s < 2) continue
            when ((data[s].toInt() shr 1) and 0x3F) {
                32 -> vps = withStart(data, s, e)
                33 -> sps = withStart(data, s, e)
                34 -> pps = withStart(data, s, e)
                in 16..21 -> key = true
            }
        }
        val v = vps; val sp = sps; val pp = pps
        if (csd == null && v != null && sp != null && pp != null) {
            csd = v + sp + pp
            width = frame.width; height = frame.height
            val first: Boolean
            synchronized(lock) { first = !live; live = true; startDecoder() }
            if (first) host.onUsbLive(width, height)
        }
        if (frame.isCodecConfig || csd == null) return
        val us = frame.presentationTimeUs
        synchronized(lock) {
            if (key) { lastKey = data; lastKeyUs = us }
            record(data, us, key)
            val c = codec ?: return
            if (needKey && !key) return
            try {
                val i = c.dequeueInputBuffer(8000)
                if (i < 0) { needKey = true; return }
                val b = c.getInputBuffer(i)
                if (b == null || b.capacity() < data.size) { c.queueInputBuffer(i, 0, 0, 0, 0); needKey = true; return }
                b.clear(); b.put(data)
                needKey = false
                c.queueInputBuffer(i, 0, data.size, us, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            } catch (e: Exception) { Log.w(TAG, "decode in", e); needKey = true }
        }
    }

    // ---- decoder (call with the lock held) ----
    private fun startDecoder() {
        val s = surface; val cs = csd
        if (closed || codec != null || s == null || !s.isValid || cs == null || width <= 0) return
        try {
            val f = MediaFormat.createVideoFormat("video/hevc", width, height)
            f.setByteBuffer("csd-0", ByteBuffer.wrap(cs))
            if (Build.VERSION.SDK_INT >= 30) f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            val c = MediaCodec.createDecoderByType("video/hevc")
            c.configure(f, s, null, 0)
            c.start()
            codec = c
            needKey = true
            Thread({ drain(c) }, "meta-drain").apply { isDaemon = true }.start()
            lastKey?.let { k ->
                val i = c.dequeueInputBuffer(20000)
                if (i >= 0) c.getInputBuffer(i)?.let { b ->
                    if (b.capacity() >= k.size) { b.clear(); b.put(k); c.queueInputBuffer(i, 0, k.size, lastKeyUs, MediaCodec.BUFFER_FLAG_KEY_FRAME); needKey = false }
                }
            }
        } catch (e: Throwable) {
            Log.e(TAG, "decoder", e); codec = null
            host.onNote("The phone could not decode the glasses video: ${e.message}")
        }
    }

    private fun stopDecoder() {
        val c = codec; codec = null
        if (c == null) return
        try { c.stop() } catch (_: Throwable) {}
        try { c.release() } catch (_: Throwable) {}
    }

    private fun drain(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (!closed && c === codec) {
            try {
                val i = c.dequeueOutputBuffer(info, 20000)
                if (i >= 0) { c.releaseOutputBuffer(i, true); maybeCopy() }
            } catch (_: Throwable) { return }
        }
    }

    private fun maybeCopy() {
        val now = SystemClock.elapsedRealtime()
        if (copying || width <= 0 || now - lastCopyAt < 120 || !host.wantsFrame()) return
        if (!view.isShown || view.width <= 0) return
        lastCopyAt = now
        val w = minOf(width, 1280); val h = maxOf(1, height * w / width)
        try {
            var bmp = copyBmp
            if (bmp == null || bmp.width != w || bmp.height != h) {
                bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); copyBmp = bmp
                copyBuf = ByteBuffer.allocateDirect(w * h * 4)
            }
            copying = true
            val b = bmp!!
            PixelCopy.request(view, b, { result ->
                try {
                    if (result == PixelCopy.SUCCESS && !closed) {
                        val cb = copyBuf!!; cb.clear(); b.copyPixelsToBuffer(cb)
                        host.onUsbFrame(cb, b.width, b.height)
                    }
                } catch (e: Throwable) { Log.w(TAG, "copy", e) } finally { copying = false }
            }, copyHandler)
        } catch (e: Throwable) { copying = false; Log.w(TAG, "pixelcopy", e) }
    }

    // ---- recording: the stream's own H.265 goes into an MP4 ----
    override fun startClip(resolver: ContentResolver, values: ContentValues, c: UsbCamera.Clip) {
        synchronized(lock) {
            val cs = csd
            if (!live || cs == null || clip != null) { c.failed("not ready"); return }
            try {
                values.put(MediaStore.Video.Media.IS_PENDING, 1)
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: run { c.failed("could not create the file"); return }
                val p = resolver.openFileDescriptor(uri, "rw") ?: run { c.failed("could not open the file"); return }
                val m = MediaMuxer(p.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                val f = MediaFormat.createVideoFormat("video/hevc", width, height)
                f.setByteBuffer("csd-0", ByteBuffer.wrap(cs))
                track = m.addTrack(f)
                muxer = m; pfd = p; clipUri = uri; clipResolver = resolver; clip = c
                muxing = false; clipT0 = -1
            } catch (e: Throwable) {
                Log.e(TAG, "start clip", e); muxer = null; pfd = null; clip = null
                c.failed(e.message ?: "error")
            }
        }
    }

    override fun stopClip() { synchronized(lock) { finishClip(true) } }

    private fun record(data: ByteArray, us: Long, key: Boolean) {
        val m = muxer ?: return
        try {
            if (!muxing) {
                if (!key) return
                m.start(); muxing = true; clipT0 = us
                clip?.started()
            }
            val bi = MediaCodec.BufferInfo()
            bi.set(0, data.size, maxOf(0L, us - clipT0), if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
            m.writeSampleData(track, ByteBuffer.wrap(data), bi)
        } catch (e: Throwable) { Log.e(TAG, "write", e); finishClip(true) }
    }

    private fun finishClip(report: Boolean) {
        val m = muxer ?: return
        val p = pfd; val uri = clipUri; val r = clipResolver; val c = clip
        var started = muxing
        muxer = null; pfd = null; clip = null; muxing = false; clipUri = null
        try { if (started) m.stop() } catch (e: Throwable) { started = false }
        try { m.release() } catch (_: Throwable) {}
        try { p?.close() } catch (_: Throwable) {}
        try {
            if (uri != null && r != null) {
                if (started) { val v = ContentValues(); v.put(MediaStore.Video.Media.IS_PENDING, 0); r.update(uri, v, null, null) }
                else r.delete(uri, null, null)
            }
        } catch (_: Throwable) {}
        if (report && c != null) { if (started && uri != null) c.saved(uri) else c.failed("no video arrived") }
    }

    override fun release() {
        closed = true; live = false
        MetaHud.instance?.setCameraSink(null)
        synchronized(lock) { finishClip(false); stopDecoder() }
        try { copyThread.quitSafely() } catch (_: Throwable) {}
    }

    companion object {
        private const val TAG = "MetaCamera"

        /** NAL unit bounds (start, end) after each 00 00 01 / 00 00 00 01 start code */
        fun nals(d: ByteArray): List<Pair<Int, Int>> {
            val starts = ArrayList<Int>()
            var i = 0
            while (i + 2 < d.size) {
                if (d[i].toInt() == 0 && d[i + 1].toInt() == 0 && d[i + 2].toInt() == 1) { starts.add(i + 3); i += 3 } else i++
            }
            val out = ArrayList<Pair<Int, Int>>()
            for (k in starts.indices) {
                var end = if (k + 1 < starts.size) starts[k + 1] - 3 else d.size
                if (k + 1 < starts.size && end > 0 && d[end - 1].toInt() == 0) end-- // 4-byte start code
                out.add(starts[k] to end)
            }
            return out
        }

        private fun withStart(d: ByteArray, s: Int, e: Int): ByteArray {
            val o = ByteArrayOutputStream(e - s + 4)
            o.write(0); o.write(0); o.write(0); o.write(1); o.write(d, s, e - s)
            return o.toByteArray()
        }
    }
}
