package com.zen.bmwdash

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.util.Log
import com.meta.wearable.dat.core.Wearables
import com.meta.wearable.dat.core.selectors.AutoDeviceSelector
import com.meta.wearable.dat.core.session.DeviceSession
import com.meta.wearable.dat.core.session.DeviceSessionState
import com.meta.wearable.dat.core.types.RegistrationState
import com.meta.wearable.dat.display.Display
import com.meta.wearable.dat.display.addDisplay
import com.meta.wearable.dat.display.removeDisplay
import com.meta.wearable.dat.display.types.DisplayState
import com.meta.wearable.dat.display.views.CornerRadius
import com.meta.wearable.dat.display.views.ImageSize
import com.zen.bmwdash.core.Advisor
import com.zen.bmwdash.core.HudPicker
import com.zen.bmwdash.core.SignalColor
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Glanceable driving HUD on the colour display of Meta Ray-Ban Display glasses, through Meta's Wearables
 * Device Access Toolkit. The phone keeps doing all the camera and AI work; the glasses only get one small
 * picture (speed, limit, next turn, the car ahead and one alert line) when something on it changes.
 * Black is see-through on the lens, so the picture is drawn on black. Tapping the HUD locks the current clip.
 */
class MetaHud(context: Context, private val listener: Listener) {
    interface Listener {
        fun onHudStatus(text: String)
        fun onHudLockClip()
    }

    private val app = context.applicationContext
    private val errors = CoroutineExceptionHandler { _, e -> Log.e(TAG, "glasses", e); say("Glasses error: ${e.message}") }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + errors)
    private val picker = HudPicker()

    @Volatile private var session: DeviceSession? = null
    @Volatile private var display: Display? = null
    @Volatile private var ready = false
    @Volatile private var starting = false
    @Volatile private var sending = false
    private var watchJob: Job? = null
    private var lastKey = ""
    private var lastSent = 0L
    @Volatile var status = "Not connected"; private set

    private fun say(s: String) { status = s; listener.onHudStatus(s) }

    /** reconnect quietly when the app comes back, only if BMW Dash was already approved */
    fun autoStart(activity: Activity) {
        if (!initDone) { initDone = true; Wearables.initialize(app).onFailure { e, _ -> say("Glasses toolkit could not start: ${e.description}") } }
        if (Wearables.registrationState.value == RegistrationState.REGISTERED) start(activity)
    }

    /** connect (asks Meta AI to register BMW Dash the first time), then open the display */
    fun start(activity: Activity) {
        if (starting || session != null) return
        starting = true
        if (!initDone) {
            initDone = true
            Wearables.initialize(app).onFailure { e, _ -> say("Glasses toolkit could not start: ${e.description}") }
        }
        scope.launch {
            try {
                if (Wearables.registrationState.value != RegistrationState.REGISTERED) {
                    say("Approve BMW Dash in the Meta AI app…")
                    activity.runOnUiThread { Wearables.startRegistration(activity) }
                    Wearables.registrationState.first { it == RegistrationState.REGISTERED }
                }
                say("Connecting to the glasses…")
                openSession()
            } finally { starting = false }
        }
    }

    private fun openSession() {
        Wearables.createSession(AutoDeviceSelector()).fold(
            onSuccess = { s ->
                session = s
                scope.launch { s.errors.collect { e -> say("Glasses: ${e.description}") } }
                scope.launch {
                    s.state.collect { st ->
                        when (st) {
                            DeviceSessionState.STARTED -> if (display == null) attach(s)
                            DeviceSessionState.STOPPED -> {
                                ready = false; display = null; session = null
                                watchJob?.cancel(); watchJob = null
                                say("Glasses disconnected. Tap Connect to start again")
                            }
                            else -> {}
                        }
                    }
                }
                s.start()
            },
            onFailure = { e, _ -> say("Could not connect: ${e.description}") },
        )
    }

    private fun attach(s: DeviceSession) {
        s.addDisplay().fold(
            onSuccess = { d ->
                display = d
                watchJob = scope.launch {
                    d.state.collect { st ->
                        ready = st == DisplayState.STARTED
                        if (ready) { lastKey = ""; say("Glasses HUD on") }
                        else if (st == DisplayState.STOPPED) say("Glasses display closed")
                    }
                }
            },
            onFailure = { e, _ -> say("Display not available: ${e.description}") },
        )
    }

    fun stop() {
        ready = false
        val s = session
        session = null; display = null
        try { s?.removeDisplay(); s?.stop() } catch (e: Exception) { Log.w(TAG, "stop", e) }
        say("Not connected")
    }

    fun release() { stop(); scope.cancel() }

    /** called with the same input the dash uses for glasses; cheap when nothing changed */
    fun update(input: HudPicker.Input, leadMeters: Double) {
        if (!ready || display == null) return
        input.turns = false // the turn has its own row here
        picker.update(input)
        val alert = picker.line()
        val mph = input.mph
        val sp = (input.speed * if (mph) 2.23694 else 3.6).roundToLong()
        val lim = if (input.limit.isNaN()) -1 else (input.limit * if (mph) 2.23694 else 3.6).roundToLong()
        val turn = if (input.turnDir != 0 && !input.turnMeters.isNaN() && input.turnMeters < 3000)
            "${input.turnDir}|${dist(input.turnMeters, mph)}" else ""
        val lead = if (!leadMeters.isNaN() && leadMeters < 150) dist(leadMeters, mph) +
            (if (input.speed > 3) String.format(Locale.US, " · %.1f s", leadMeters / input.speed) else "") else ""
        val urgent = input.alarm != null || input.level >= Advisor.DANGER
        val key = "$sp|$lim|$turn|$lead|$alert|${input.level}|${input.alarm}|${input.light}"
        val now = SystemClock.elapsedRealtime()
        val gap = if (urgent) 150 else 600
        if (key == lastKey && now - lastSent < 20_000) return  // resend now and then so the lens does not sleep
        if (now - lastSent < gap || sending) return
        lastKey = key; lastSent = now
        val bmp = draw(sp, lim, mph, turn, lead, alert, input.level, input.alarm != null, input.light)
        val d = display ?: return
        sending = true
        scope.launch {
            try {
                d.sendContent {
                    flexBox(onClick = { listener.onHudLockClip() }) {
                        image(bitmap = bmp, sizePreset = ImageSize.FILL, cornerRadius = CornerRadius.MEDIUM)
                    }
                }.onFailure { e, _ -> Log.w(TAG, "send: ${e.description}") }
            } finally { sending = false }
        }
    }

    private fun dist(m: Double, mph: Boolean): String = if (mph) {
        val ft = m * 3.28084
        if (ft < 1000) "${(ft / 50).roundToLong() * 50} ft" else String.format(Locale.US, "%.1f mi", m / 1609.34)
    } else if (m < 1000) "${(m / 10).roundToLong() * 10} m" else String.format(Locale.US, "%.1f km", m / 1000)

    // ---------------------------------------------------------------- the picture
    private val bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun draw(sp: Long, lim: Long, mph: Boolean, turn: String, lead: String, alert: String,
                     level: Int, alarm: Boolean, light: Int): Bitmap {
        val w = 480; val h = 300
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.BLACK)
        val over = lim > 0 && sp > lim + 2
        // speed
        p.typeface = bold; p.textAlign = Paint.Align.LEFT
        p.color = if (over) RED else Color.WHITE; p.textSize = 104f
        c.drawText(sp.toString(), 18f, 104f, p)
        val sw = p.measureText(sp.toString())
        p.textSize = 26f; p.color = GREY
        c.drawText(if (mph) "mph" else "km/h", 26f + sw, 104f, p)
        // limit sign
        if (lim > 0) {
            val cx = w - 70f; val cy = 64f; val r = 50f
            p.style = Paint.Style.FILL; p.color = Color.WHITE; c.drawCircle(cx, cy, r, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 11f; p.color = RED; c.drawCircle(cx, cy, r - 5f, p)
            p.style = Paint.Style.FILL; p.color = Color.BLACK; p.textAlign = Paint.Align.CENTER
            p.textSize = if (lim >= 100) 36f else 44f
            c.drawText(lim.toString(), cx, cy + p.textSize * 0.36f, p)
        }
        // traffic light dot
        if (light == SignalColor.RED || light == SignalColor.GREEN || light == SignalColor.YELLOW) {
            p.style = Paint.Style.FILL
            p.color = when (light) { SignalColor.RED -> RED; SignalColor.YELLOW -> AMBER; else -> GREEN }
            c.drawCircle(w - 160f, 64f, 16f, p)
        }
        var y = 150f
        // next turn
        if (turn.isNotEmpty()) {
            val dir = turn.substringBefore('|').toInt(); val dtext = turn.substringAfter('|')
            arrow(c, 40f, y + 8f, dir)
            p.style = Paint.Style.FILL; p.textAlign = Paint.Align.LEFT; p.color = CYAN; p.textSize = 40f
            c.drawText((if (dir < 0) "Left in " else "Right in ") + dtext, 82f, y + 22f, p)
            y += 62f
        }
        // car ahead
        if (lead.isNotEmpty()) {
            p.textAlign = Paint.Align.LEFT; p.color = Color.WHITE; p.textSize = 32f
            c.drawText("Car ahead  $lead", 22f, y + 14f, p)
        }
        // alert bar
        val col = when { alarm || level >= Advisor.DANGER -> RED; level >= Advisor.WARN || alert.startsWith("!") -> AMBER; alert.isEmpty() -> 0; else -> CYAN }
        if (col != 0) {
            p.style = Paint.Style.FILL; p.color = col
            c.drawRoundRect(RectF(10f, h - 66f, w - 10f, h - 8f), 18f, 18f, p)
            p.color = Color.BLACK; p.textAlign = Paint.Align.CENTER; p.textSize = 34f
            var t = alert.replace("!", "").trim()
            while (p.measureText(t) > w - 40 && t.length > 4) t = t.substring(0, t.length - 2) + "…"
            c.drawText(t, w / 2f, h - 25f, p)
        } else {
            p.style = Paint.Style.FILL; p.color = GREEN; p.textAlign = Paint.Align.LEFT; p.textSize = 24f
            c.drawText("● Clear", 22f, h - 24f, p)
        }
        return b
    }

    private fun arrow(c: Canvas, x: Float, y: Float, dir: Int) {
        p.style = Paint.Style.STROKE; p.strokeWidth = 8f; p.color = CYAN; p.strokeCap = Paint.Cap.ROUND
        val path = Path()
        path.moveTo(x, y + 20f); path.lineTo(x, y - 6f); path.lineTo(x + dir * 24f, y - 6f)
        c.drawPath(path, p)
        p.style = Paint.Style.FILL
        val head = Path()
        head.moveTo(x + dir * 34f, y - 6f); head.lineTo(x + dir * 20f, y - 18f); head.lineTo(x + dir * 20f, y + 6f); head.close()
        c.drawPath(head, p)
    }

    companion object {
        private const val TAG = "MetaHud"
        @Volatile private var initDone = false
        private val RED = Color.rgb(255, 70, 70)
        private val AMBER = Color.rgb(255, 176, 32)
        private val GREEN = Color.rgb(60, 220, 120)
        private val CYAN = Color.rgb(40, 210, 240)
        private val GREY = Color.rgb(170, 180, 195)
    }
}
