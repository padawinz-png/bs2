package com.browserscrape.app

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Autoclicker for the in-app page. A floating bar carries one button that steps through
 * Activate → Select → Ready → Stop:
 * - Activate draws a target on the page that you can drag,
 * - Select locks the target where it is,
 * - Ready starts clicking there at the chosen interval,
 * - Stop (or reaching the time or cycle limit) ends it and goes back to Activate.
 * Clicks are real taps sent to the page, like the autoswiper's swipes.
 */
class AutoClicker(
    private val activity: Activity,
    private val webView: WebView,
    /** Called when the clicker opens, closes or changes state, so the menu icon can follow. */
    private val onStateChanged: () -> Unit,
    /** Loads the page (like the Load button) and calls back when the load has finished. */
    private val loadPage: (done: () -> Unit) -> Unit,
) {
    enum class State(val button: String) { ACTIVATE("Activate"), SELECT("Select"), READY("Ready"), STOP("Stop") }

    data class Config(
        val interval: Long, val unit: IntervalUnit, val loop: Boolean, val timeLimitSec: Long, val cycles: Int,
        /** Load the page after every click, [loadDelay] [loadUnit] after the click. */
        val loadAfter: Boolean = false, val loadDelay: Long = 1, val loadUnit: IntervalUnit = IntervalUnit.SEC,
    ) {
        val intervalMs: Long get() = (interval * unit.ms).coerceAtLeast(MIN_INTERVAL_MS)
        val loadDelayMs: Long get() = (loadDelay * loadUnit.ms).coerceAtLeast(0)
    }

    enum class IntervalUnit(val label: String, val ms: Long) { MS("ms", 1), SEC("sec", 1000), MIN("min", 60_000) }

    private val handler = Handler(Looper.getMainLooper())
    private val dp = activity.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    private var overlay: FrameLayout? = null
    private var target: TargetView? = null
    private var bar: LinearLayout? = null
    private var stateButton: MaterialButton? = null
    private var statusText: TextView? = null
    private var settingsButton: ImageButton? = null

    var state = State.ACTIVATE
        private set
    /** True while the floating bar is showing. */
    val active: Boolean get() = overlay != null

    /** Locked target, in page (WebView) coordinates. */
    private var clickX = 0f
    private var clickY = 0f
    private var clicks = 0
    private var startedAt = 0L
    private var config = load()

    // ---- settings ----

    private fun prefs() = AppSettings.prefs(activity)

    private fun load(): Config {
        val p = prefs()
        return Config(
            interval = p.getLong("autoclick_interval", 1),
            unit = runCatching { IntervalUnit.valueOf(p.getString("autoclick_unit", "SEC")!!) }.getOrDefault(IntervalUnit.SEC),
            loop = p.getBoolean("autoclick_loop", true),
            timeLimitSec = p.getLong("autoclick_time", 0),
            cycles = p.getInt("autoclick_cycles", 0),
            loadAfter = p.getBoolean("autoclick_load", false),
            loadDelay = p.getLong("autoclick_load_delay", 1),
            loadUnit = runCatching { IntervalUnit.valueOf(p.getString("autoclick_load_unit", "SEC")!!) }.getOrDefault(IntervalUnit.SEC),
        )
    }

    private fun save(c: Config) {
        config = c
        prefs().edit()
            .putLong("autoclick_interval", c.interval)
            .putString("autoclick_unit", c.unit.name)
            .putBoolean("autoclick_loop", c.loop)
            .putLong("autoclick_time", c.timeLimitSec)
            .putInt("autoclick_cycles", c.cycles)
            .putBoolean("autoclick_load", c.loadAfter)
            .putLong("autoclick_load_delay", c.loadDelay)
            .putString("autoclick_load_unit", c.loadUnit.name)
            .apply()
    }

    /**
     * The settings window: click interval with its unit, and when to stop (loop, an amount of
     * time, or a number of cycles). Its Activate button opens the floating bar and the target.
     */
    fun showSettings() {
        if (state == State.STOP) return
        val c = config
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(8), px(20), 0) }
        fun label(t: String, top: Int = 12) = TextView(activity).apply {
            text = t
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
            setPadding(0, px(top), 0, px(2))
        }
        box.addView(label("Click interval", 4))
        val intervalRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val interval = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(c.interval.toString())
            setSelectAllOnFocus(true)
        }
        intervalRow.addView(interval, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val unit = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, IntervalUnit.entries.map { it.label })
            setSelection(c.unit.ordinal)
        }
        intervalRow.addView(unit, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        box.addView(intervalRow)

        box.addView(label("Stop after"))
        val loop = CheckBox(activity).apply { text = "Loop (until you press Stop)"; isChecked = c.loop }
        box.addView(loop)
        val time = EditText(activity).apply {
            hint = "mm:ss"
            inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
            if (c.timeLimitSec > 0) setText(formatTime(c.timeLimitSec * 1000))
        }
        val cycles = EditText(activity).apply {
            hint = "Number of clicks"
            inputType = InputType.TYPE_CLASS_NUMBER
            if (c.cycles > 0) setText(c.cycles.toString())
        }
        fun field(name: String, edit: EditText) = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(activity).apply { text = name; minWidth = px(130) })
            addView(edit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        box.addView(field("Amount of time", time))
        box.addView(field("Cycles", cycles))
        box.addView(label("Load"))
        val loadAfter = CheckBox(activity).apply { text = "Load after every click"; isChecked = c.loadAfter }
        box.addView(loadAfter)
        val loadRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val loadDelay = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(c.loadDelay.toString())
            setSelectAllOnFocus(true)
        }
        val loadUnit = Spinner(activity).apply {
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, IntervalUnit.entries.map { it.label })
            setSelection(c.loadUnit.ordinal)
        }
        loadRow.addView(TextView(activity).apply { text = "Delay before Load"; minWidth = px(130) })
        loadRow.addView(loadDelay, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        loadRow.addView(loadUnit)
        box.addView(loadRow)
        fun applyLoad() { loadDelay.isEnabled = loadAfter.isChecked; loadUnit.isEnabled = loadAfter.isChecked }
        loadAfter.setOnCheckedChangeListener { _, _ -> applyLoad() }
        applyLoad()
        box.addView(TextView(activity).apply {
            text = "With Loop off, it stops at whichever comes first. With Load on, each round is: click, wait the delay, Load (adds new images and videos), then wait the interval. Clicks go to the page in the app."
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
            setPadding(0, px(8), 0, 0)
        })
        fun applyLoop() { time.isEnabled = !loop.isChecked; cycles.isEnabled = !loop.isChecked }
        loop.setOnCheckedChangeListener { _, _ -> applyLoop() }
        applyLoop()

        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Autoclicker")
            .setView(android.widget.ScrollView(activity).apply { addView(box) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (state == State.ACTIVATE) "Activate" else "Save", null)
            .show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val n = interval.text.toString().trim().toLongOrNull()
            if (n == null || n <= 0) { interval.error = "Enter how often to click"; return@setOnClickListener }
            val timeSec = parseTime(time.text.toString())
            if (time.text.isNotBlank() && timeSec == null) { time.error = "Use minutes:seconds, e.g. 01:30"; return@setOnClickListener }
            val cyc = cycles.text.toString().trim().toIntOrNull() ?: 0
            if (!loop.isChecked && (timeSec ?: 0) <= 0 && cyc <= 0) {
                Toast.makeText(activity, "Tick Loop, or give an amount of time or a number of cycles", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val ld = loadDelay.text.toString().trim().toLongOrNull()
            if (loadAfter.isChecked && (ld == null || ld < 0)) { loadDelay.error = "Enter the delay before Load"; return@setOnClickListener }
            save(Config(n, IntervalUnit.entries[unit.selectedItemPosition], loop.isChecked, timeSec ?: 0, cyc,
                loadAfter.isChecked, ld ?: 1, IntervalUnit.entries[loadUnit.selectedItemPosition]))
            dialog.dismiss()
            if (state == State.ACTIVATE) { open(); activate() } else updateStatus()
        }
    }

    // ---- the floating bar and target ----

    @SuppressLint("ClickableViewAccessibility")
    private fun open() {
        if (overlay != null) return
        val content = activity.findViewById<FrameLayout>(android.R.id.content)
        val o = FrameLayout(activity) // not clickable: touches outside the bar and target reach the page
        val t = TargetView(activity).apply { visibility = View.GONE }
        o.addView(t, FrameLayout.LayoutParams(px(TARGET_DP), px(TARGET_DP)))
        val surface = MaterialColors.getColor(webView, com.google.android.material.R.attr.colorSurfaceContainerHigh, Color.DKGRAY)
        val b = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(8), px(4), px(4), px(4))
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = px(28).toFloat(); setColor(surface) }
            elevation = px(6).toFloat()
            isClickable = true
        }
        val button = MaterialButton(activity).apply { setOnClickListener { next() } }
        b.addView(button)
        val status = TextView(activity).apply {
            setPadding(px(10), 0, px(6), 0)
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium)
            maxLines = 2
        }
        b.addView(status)
        val gear = smallButton(R.drawable.ic_settings, "Autoclicker settings") { showSettings() }
        b.addView(gear, LinearLayout.LayoutParams(px(40), px(40)))
        b.addView(smallButton(R.drawable.ic_close, "Close the autoclicker") { close() }, LinearLayout.LayoutParams(px(40), px(40)))
        o.addView(b, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
        content.addView(o, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // The bar sits at the top of the page view; drag it by its text if it covers what you want to click.
        o.post {
            b.translationX = ((o.width - b.width) / 2).coerceAtLeast(0).toFloat()
            b.translationY = (pageTopIn(o) + px(8)).toFloat()
        }
        status.setOnTouchListener(dragger(b, clamp = false))
        t.setOnTouchListener(dragger(t, clamp = true))
        overlay = o; target = t; bar = b; stateButton = button; statusText = status; settingsButton = gear
        setState(State.ACTIVATE)
    }

    private fun smallButton(icon: Int, desc: String, onClick: () -> Unit) = ImageButton(activity).apply {
        setImageResource(icon)
        imageTintList = android.content.res.ColorStateList.valueOf(MaterialColors.getColor(webView, com.google.android.material.R.attr.colorOnSurfaceVariant))
        background = null
        contentDescription = desc
        setOnClickListener { onClick() }
    }

    private fun pageTopIn(o: View): Int {
        val a = IntArray(2); val b = IntArray(2)
        webView.getLocationOnScreen(a); o.getLocationOnScreen(b)
        return a[1] - b[1]
    }

    /** Drags [v] around (the target only while it can still move). */
    private fun dragger(v: View, clamp: Boolean): View.OnTouchListener {
        var dx = 0f; var dy = 0f
        return View.OnTouchListener { _, e ->
            if (clamp && state != State.SELECT) return@OnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx = v.translationX - e.rawX; dy = v.translationY - e.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    val parent = v.parent as View
                    v.translationX = (e.rawX + dx).coerceIn(0f, (parent.width - v.width).toFloat())
                    v.translationY = (e.rawY + dy).coerceIn(0f, (parent.height - v.height).toFloat())
                    true
                }
                else -> true
            }
        }
    }

    /** The bar's button. */
    private fun next() {
        when (state) {
            State.ACTIVATE -> activate()
            State.SELECT -> lock()
            State.READY -> start()
            State.STOP -> stop()
        }
    }

    /** Shows the target in the middle of the page, ready to be dragged. */
    private fun activate() {
        val o = overlay ?: return
        val t = target ?: return
        t.visibility = View.VISIBLE
        t.locked = false
        val a = IntArray(2); val b = IntArray(2)
        webView.getLocationOnScreen(a); o.getLocationOnScreen(b)
        t.translationX = (a[0] - b[0] + webView.width / 2 - px(TARGET_DP) / 2).toFloat()
        t.translationY = (a[1] - b[1] + webView.height / 2 - px(TARGET_DP) / 2).toFloat()
        setState(State.SELECT)
    }

    /** Locks the target's centre as the click point, if it's on the page. */
    private fun lock() {
        val t = target ?: return
        val tl = IntArray(2); val wl = IntArray(2)
        t.getLocationOnScreen(tl); webView.getLocationOnScreen(wl)
        val x = tl[0] + t.width / 2f - wl[0]
        val y = tl[1] + t.height / 2f - wl[1]
        if (x < 0 || y < 0 || x > webView.width || y > webView.height) {
            Toast.makeText(activity, "Put the target on the page first", Toast.LENGTH_SHORT).show()
            return
        }
        clickX = x; clickY = y
        t.locked = true
        setState(State.READY)
    }

    /** Changes with every start, so callbacks from an earlier run are ignored. */
    private var runId = 0
    private var loading = false

    private fun start() {
        runId++
        loading = false
        clicks = 0
        startedAt = SystemClock.uptimeMillis()
        setState(State.STOP)
        handler.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (state != State.STOP) return
            val c = config
            val elapsed = SystemClock.uptimeMillis() - startedAt
            if (!c.loop && ((c.timeLimitSec > 0 && elapsed >= c.timeLimitSec * 1000) || (c.cycles > 0 && clicks >= c.cycles))) {
                stop()
                Toast.makeText(activity, "Autoclicker done: $clicks click${if (clicks == 1) "" else "s"} in ${formatTime(elapsed)}", Toast.LENGTH_SHORT).show()
                return
            }
            click()
            clicks++
            updateStatus()
            if (!c.loadAfter) { handler.postDelayed(this, c.intervalMs); return }
            // Click, wait, Load, and only then wait the interval for the next click.
            val round = runId
            handler.postDelayed({
                if (state != State.STOP || round != runId) return@postDelayed
                loading = true
                updateStatus()
                var finished = false
                val next = {
                    if (!finished && state == State.STOP && round == runId) {
                        finished = true
                        loading = false
                        updateStatus()
                        handler.postDelayed(this, c.intervalMs)
                    }
                }
                handler.postDelayed(next, LOAD_TIMEOUT_MS) // go on even if a load never answers
                loadPage { handler.post(next) }
            }, c.loadDelayMs)
        }
    }

    /** A real tap (finger down, then up) at the locked point. */
    private fun click() {
        val down = SystemClock.uptimeMillis()
        val x = clickX; val y = clickY
        fun send(action: Int) {
            val ev = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
            ev.source = InputDevice.SOURCE_TOUCHSCREEN
            webView.dispatchTouchEvent(ev)
            ev.recycle()
        }
        send(MotionEvent.ACTION_DOWN)
        handler.postDelayed({ send(MotionEvent.ACTION_UP) }, (config.intervalMs / 2).coerceIn(5, 40))
    }

    /** Stops clicking and goes back to Activate (the bar stays; ✕ closes it). */
    fun stop() {
        runId++
        loading = false
        handler.removeCallbacks(tick) // a click's finger-up still goes out; pending Loads see the new runId
        target?.visibility = View.GONE
        setState(State.ACTIVATE)
    }

    /** Stops and closes the bar and target. */
    fun close() {
        handler.removeCallbacksAndMessages(null)
        overlay?.let { (it.parent as? ViewGroup)?.removeView(it) }
        overlay = null; target = null; bar = null; stateButton = null; statusText = null; settingsButton = null
        state = State.ACTIVATE
        onStateChanged()
    }

    fun reset() = close()

    private fun setState(s: State) {
        state = s
        stateButton?.text = s.button
        settingsButton?.visibility = if (s == State.STOP) View.GONE else View.VISIBLE
        updateStatus()
        onStateChanged()
    }

    private fun updateStatus() {
        val c = config
        val every = "every ${c.interval} ${c.unit.label}"
        statusText?.text = when (state) {
            State.ACTIVATE -> "Autoclicker\n$every"
            State.SELECT -> "Drag the target,\nthen Select"
            State.READY -> "Target locked\n$every" + if (c.loadAfter) ", Load after each" else ""
            State.STOP -> "$clicks click${if (clicks == 1) "" else "s"} · ${formatTime(SystemClock.uptimeMillis() - startedAt)}" +
                (if (loading) " · loading" else "") + "\n" +
                if (c.loop) "loop" else listOfNotNull(
                    c.timeLimitSec.takeIf { it > 0 }?.let { "until ${formatTime(it * 1000)}" },
                    c.cycles.takeIf { it > 0 }?.let { "max $it" },
                ).joinToString(", ")
        }
    }

    /** The draggable crosshair. Blue while it can move, red once locked. */
    private class TargetView(context: Context) : View(context) {
        var locked = false
            set(v) { field = v; invalidate() }
        private val d = context.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * d }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            val r = width / 2f - 4 * d
            val color = if (locked) Color.rgb(211, 47, 47) else Color.rgb(31, 111, 235)
            fill.color = Color.argb(50, Color.red(color), Color.green(color), Color.blue(color))
            canvas.drawCircle(cx, cy, r, fill)
            paint.color = Color.WHITE; paint.strokeWidth = 5 * d
            canvas.drawCircle(cx, cy, r, paint)
            paint.color = color; paint.strokeWidth = 3 * d
            canvas.drawCircle(cx, cy, r, paint)
            canvas.drawLine(cx, cy - r, cx, cy - 6 * d, paint)
            canvas.drawLine(cx, cy + 6 * d, cx, cy + r, paint)
            canvas.drawLine(cx - r, cy, cx - 6 * d, cy, paint)
            canvas.drawLine(cx + 6 * d, cy, cx + r, cy, paint)
            fill.color = color
            canvas.drawCircle(cx, cy, 2.5f * d, fill)
        }
    }

    companion object {
        private const val TARGET_DP = 64
        private const val MIN_INTERVAL_MS = 20L
        private const val LOAD_TIMEOUT_MS = 30_000L

        fun formatTime(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format("%02d:%02d", s / 60, s % 60)
        }

        /** "mm:ss", "m:ss", "ss" or "h:mm:ss" to seconds; null if it can't be read. Blank is 0. */
        fun parseTime(text: String): Long? {
            val t = text.trim()
            if (t.isEmpty()) return 0
            val parts = t.split(':', '.').map { it.trim().toLongOrNull() ?: return null }
            if (parts.size > 3 || parts.any { it < 0 }) return null
            return parts.fold(0L) { acc, v -> acc * 60 + v }
        }
    }
}
