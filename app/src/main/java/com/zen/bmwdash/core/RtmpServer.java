package com.zen.bmwdash.core;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A small RTMP receiver for one live camera that pushes video to us (such as the Hi Rokid app's Custom RTMP).
 * It speaks just enough of the protocol to accept a publisher and hands over H.264 video; audio is ignored.
 * The newest publisher replaces an older one.
 */
public final class RtmpServer {
    public interface Listener {
        /** a camera started publishing under this stream key */
        void onPublish(String app, String key);
        /** the H.264 decoder configuration record (sent once, or again if the camera restarts its encoder) */
        void onConfig(byte[] avcDecoderConfigurationRecord);
        /** one picture: length-prefixed NAL units; ms is the camera's own clock */
        void onVideo(byte[] data, int offset, int length, long ms, boolean key);
        /** the camera sent something we cannot use (such as H.265) */
        void onProblem(String text);
        /** the camera went away */
        void onClosed(String why);
    }

    private final int wanted;
    private final Listener listener;
    private ServerSocket server;
    private volatile boolean closed;
    private volatile Socket current;

    public RtmpServer(int port, Listener listener) { this.wanted = port; this.listener = listener; }

    /** @return the port in use */
    public int start() throws IOException {
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(wanted));
        Thread t = new Thread(this::accept, "rtmp-accept");
        t.setDaemon(true);
        t.start();
        return server.getLocalPort();
    }

    public void stop() {
        closed = true;
        try { if (server != null) server.close(); } catch (IOException ignored) { }
        try { Socket s = current; if (s != null) s.close(); } catch (IOException ignored) { }
    }

    private void accept() {
        while (!closed) {
            try {
                Socket s = server.accept();
                s.setTcpNoDelay(true);
                Socket old = current;
                current = s;
                try { if (old != null) old.close(); } catch (IOException ignored) { }
                Thread t = new Thread(() -> new Connection(s).run(), "rtmp-conn");
                t.setDaemon(true);
                t.start();
            } catch (IOException e) { if (closed) return; }
        }
    }

    // ------------------------------------------------------------------ one connection

    private final class Connection {
        final Socket socket;
        DataInputStream in;
        OutputStream out;
        int inChunk = 128, outChunk = 128;
        long window = 2_500_000, received, acked;
        int publishStream = 1;
        String app = "", key = "";
        boolean publishing, problemSaid;
        final Map<Integer, Chunk> chunks = new HashMap<>();

        Connection(Socket s) { socket = s; }

        void run() {
            String why = "stream ended";
            try {
                in = new DataInputStream(new java.io.BufferedInputStream(socket.getInputStream(), 65536));
                out = new java.io.BufferedOutputStream(socket.getOutputStream(), 8192);
                handshake();
                while (!closed) readChunk();
            } catch (EOFException e) { why = "camera disconnected";
            } catch (IOException e) { why = socket == current ? String.valueOf(e.getMessage()) : "replaced by a newer connection";
            } catch (RuntimeException e) { why = "unreadable data (" + e + ")"; }
            try { socket.close(); } catch (IOException ignored) { }
            if (publishing) listener.onClosed(why);
        }

        void handshake() throws IOException {
            int c0 = in.readUnsignedByte();
            if (c0 != 3) throw new IOException("not RTMP");
            byte[] c1 = new byte[1536];
            in.readFully(c1);
            byte[] s1 = new byte[1536];
            new java.util.Random().nextBytes(s1);
            for (int i = 0; i < 8; i++) s1[i] = 0;
            out.write(3);
            out.write(s1);
            out.write(c1);                 // S2 echoes C1
            out.flush();
            in.readFully(new byte[1536]);   // C2
        }

        final class Chunk {
            long ts, delta; int length, type, stream; boolean extended;
            ByteArrayOutputStream body = new ByteArrayOutputStream(); int got;
        }

        void readChunk() throws IOException {
            int b = in.readUnsignedByte();
            received++;
            int fmt = b >> 6, csid = b & 0x3F;
            if (csid == 0) { csid = 64 + in.readUnsignedByte(); received++; }
            else if (csid == 1) { csid = 64 + in.readUnsignedByte() + in.readUnsignedByte() * 256; received += 2; }
            Chunk c = chunks.get(csid);
            if (c == null) { c = new Chunk(); chunks.put(csid, c); }
            boolean fresh = c.got == 0;
            if (fmt <= 2) {
                long t = u24();
                received += 3;
                if (fmt <= 1) {
                    c.length = (int) u24(); c.type = in.readUnsignedByte(); received += 4;
                    if (c.length < 0 || c.length > 8_000_000) throw new IOException("bad message size");
                }
                if (fmt == 0) { c.stream = Integer.reverseBytes(in.readInt()); received += 4; }
                c.extended = t == 0xFFFFFF;
                if (c.extended) { t = in.readInt() & 0xFFFFFFFFL; received += 4; }
                if (fmt == 0) { c.ts = t; c.delta = 0; } else { c.delta = t; c.ts += t; }
            } else if (fresh) {
                // a new message that repeats the last header: same delta again
                c.ts += c.delta;
                if (c.extended) { in.readInt(); received += 4; }
            } else if (c.extended) { in.readInt(); received += 4; }
            int want = Math.min(inChunk, c.length - c.got);
            byte[] part = new byte[want];
            in.readFully(part);
            received += want;
            c.body.write(part);
            c.got += want;
            if (c.got >= c.length) {
                byte[] msg = c.body.toByteArray();
                c.body.reset(); c.got = 0;
                handle(c.type, c.stream, c.ts, msg);
            }
            if (received - acked >= window / 2) { acked = received; send(2, 3, 0, be32((int) (received & 0x7FFFFFFF))); }
        }

        long u24() throws IOException { return (in.readUnsignedByte() << 16) | (in.readUnsignedByte() << 8) | in.readUnsignedByte(); }

        void handle(int type, int stream, long ts, byte[] m) throws IOException {
            switch (type) {
                case 1: if (m.length >= 4) inChunk = Math.max(1, ((m[0] & 0x7F) << 24) | ((m[1] & 0xFF) << 16) | ((m[2] & 0xFF) << 8) | (m[3] & 0xFF)); break;
                case 5: if (m.length >= 4) window = Math.max(1000, ((m[0] & 0xFF) << 24L) | ((m[1] & 0xFF) << 16) | ((m[2] & 0xFF) << 8) | (m[3] & 0xFF)); break;
                case 20: command(stream, m); break;
                case 9: video(ts, m); break;
                default: break; // audio, metadata, acknowledgements: not needed
            }
        }

        void command(int stream, byte[] m) throws IOException {
            List<Object> v = Amf.decode(m);
            if (v.isEmpty() || !(v.get(0) instanceof String)) return;
            String name = (String) v.get(0);
            double tx = v.size() > 1 && v.get(1) instanceof Double ? (Double) v.get(1) : 0;
            switch (name) {
                case "connect": {
                    if (v.size() > 2 && v.get(2) instanceof Map) { Object a = ((Map<?, ?>) v.get(2)).get("app"); if (a instanceof String) app = (String) a; }
                    send(2, 5, 0, be32(2_500_000));
                    ByteArrayOutputStream pb = new ByteArrayOutputStream();
                    pb.write(be32(2_500_000)); pb.write(2);
                    send(2, 6, 0, pb.toByteArray());
                    send(2, 4, 0, new byte[]{0, 0, 0, 0, 0, 0});
                    Map<String, Object> props = new LinkedHashMap<>();
                    props.put("fmsVer", "FMS/3,0,1,123"); props.put("capabilities", 31.0);
                    Map<String, Object> info = new LinkedHashMap<>();
                    info.put("level", "status"); info.put("code", "NetConnection.Connect.Success");
                    info.put("description", "Connection succeeded."); info.put("objectEncoding", 0.0);
                    send(3, 20, 0, Amf.encode("_result", tx, props, info));
                    break;
                }
                case "createStream": send(3, 20, 0, Amf.encode("_result", tx, null, 1.0)); break;
                case "releaseStream": case "FCPublish": send(3, 20, 0, Amf.encode("_result", tx, null)); break;
                case "publish": {
                    key = v.size() > 3 && v.get(3) instanceof String ? (String) v.get(3) : "";
                    publishStream = stream == 0 ? 1 : stream;
                    send(2, 4, 0, new byte[]{0, 0, 0, 0, 0, (byte) publishStream});
                    Map<String, Object> info = new LinkedHashMap<>();
                    info.put("level", "status"); info.put("code", "NetStream.Publish.Start");
                    info.put("description", "Publishing " + key); info.put("details", key);
                    send(5, 20, publishStream, Amf.encode("onStatus", 0.0, null, info));
                    publishing = true;
                    listener.onPublish(app, key);
                    break;
                }
                case "deleteStream": case "closeStream": throw new EOFException();
                default: break;
            }
        }

        void video(long ts, byte[] m) {
            if (m.length < 2) return;
            int b0 = m[0] & 0xFF;
            boolean key = ((b0 >> 4) & 7) == 1;
            if ((b0 & 0x80) != 0) {          // the newer "enhanced" header names the codec by four letters
                String cc = m.length >= 5 ? new String(m, 1, 4, java.nio.charset.StandardCharsets.ISO_8859_1) : "";
                if (!problemSaid) { problemSaid = true; listener.onProblem(cc.equals("hvc1") ? "The glasses send H.265. Set them to H.264 in Hi Rokid" : "Unsupported video format " + cc); }
                return;
            }
            int codec = b0 & 0x0F;
            if (codec != 7) { if (!problemSaid) { problemSaid = true; listener.onProblem(codec == 12 ? "The glasses send H.265. Set them to H.264 in Hi Rokid" : "Unsupported video codec " + codec); } return; }
            int kind = m[1] & 0xFF;
            if (kind == 0) listener.onConfig(java.util.Arrays.copyOfRange(m, 5, m.length));
            else if (kind == 1 && m.length > 5) listener.onVideo(m, 5, m.length - 5, ts, key);
        }

        // ---- sending ----

        void send(int csid, int type, int stream, byte[] payload) throws IOException {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            o.write(csid);                                   // format 0, chunk stream 2..63
            o.write(0); o.write(0); o.write(0);              // time
            o.write(payload.length >> 16); o.write(payload.length >> 8); o.write(payload.length);
            o.write(type);
            o.write(stream); o.write(stream >> 8); o.write(stream >> 16); o.write(stream >> 24);
            for (int p = 0; p < payload.length; p += outChunk) {
                if (p > 0) o.write(0xC0 | csid);             // format 3: the rest of the same message
                o.write(payload, p, Math.min(outChunk, payload.length - p));
            }
            out.write(o.toByteArray());
            out.flush();
        }
    }

    private static byte[] be32(int v) { return new byte[]{(byte) (v >> 24), (byte) (v >> 16), (byte) (v >> 8), (byte) v}; }

    // ------------------------------------------------------------------ the little data language commands use (AMF0)

    static final class Amf {
        static List<Object> decode(byte[] d) {
            List<Object> out = new ArrayList<>();
            int[] p = {0};
            try { while (p[0] < d.length) out.add(value(d, p)); } catch (RuntimeException ignored) { }
            return out;
        }

        private static Object value(byte[] d, int[] p) {
            int t = d[p[0]++] & 0xFF;
            switch (t) {
                case 0: { long bits = 0; for (int i = 0; i < 8; i++) bits = (bits << 8) | (d[p[0]++] & 0xFF); return Double.longBitsToDouble(bits); }
                case 1: return d[p[0]++] != 0;
                case 2: return str(d, p, 2);
                case 12: return str(d, p, 4);
                case 3: return object(d, p);
                case 8: p[0] += 4; return object(d, p);
                case 10: { int n = ((d[p[0]] & 0xFF) << 24) | ((d[p[0] + 1] & 0xFF) << 16) | ((d[p[0] + 2] & 0xFF) << 8) | (d[p[0] + 3] & 0xFF); p[0] += 4;
                    List<Object> l = new ArrayList<>(); for (int i = 0; i < n && i < 100000; i++) l.add(value(d, p)); return l; }
                case 11: p[0] += 10; return 0.0;
                case 5: case 6: return null;
                default: throw new IllegalStateException("type " + t);
            }
        }

        private static String str(byte[] d, int[] p, int lenBytes) {
            int n = 0;
            for (int i = 0; i < lenBytes; i++) n = (n << 8) | (d[p[0]++] & 0xFF);
            String s = new String(d, p[0], n, java.nio.charset.StandardCharsets.UTF_8);
            p[0] += n;
            return s;
        }

        private static Map<String, Object> object(byte[] d, int[] p) {
            Map<String, Object> m = new LinkedHashMap<>();
            while (true) {
                int n = ((d[p[0]] & 0xFF) << 8) | (d[p[0] + 1] & 0xFF);
                if (n == 0) { p[0] += 3; return m; }       // end marker: empty name then 0x09
                String k = str(d, p, 2);
                m.put(k, value(d, p));
            }
        }

        static byte[] encode(Object... values) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            for (Object v : values) write(o, v);
            return o.toByteArray();
        }

        @SuppressWarnings("unchecked")
        private static void write(ByteArrayOutputStream o, Object v) {
            if (v == null) o.write(5);
            else if (v instanceof Double) { o.write(0); long b = Double.doubleToLongBits((Double) v); for (int i = 7; i >= 0; i--) o.write((int) (b >> (8 * i))); }
            else if (v instanceof Boolean) { o.write(1); o.write((Boolean) v ? 1 : 0); }
            else if (v instanceof String) { o.write(2); text(o, (String) v); }
            else if (v instanceof Map) {
                o.write(3);
                for (Map.Entry<String, Object> e : ((Map<String, Object>) v).entrySet()) { text(o, e.getKey()); write(o, e.getValue()); }
                o.write(0); o.write(0); o.write(9);
            } else throw new IllegalArgumentException(String.valueOf(v));
        }

        private static void text(ByteArrayOutputStream o, String s) {
            byte[] b = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            o.write(b.length >> 8); o.write(b.length);
            o.write(b, 0, b.length);
        }
    }
}
