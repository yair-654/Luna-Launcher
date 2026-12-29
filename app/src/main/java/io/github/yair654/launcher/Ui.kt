package io.github.yair654.launcher

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The one color that marks what can be pressed or is on: the phone's own (from the wallpaper),
 * plain ink, or the user's.
 */
object Accent {
    fun of(c: Context, dark: Boolean): Int =
        when (Prefs.accent.value) {
            "phone" ->
                if (Build.VERSION.SDK_INT >= 31)
                    c.getColor(
                        if (dark) android.R.color.system_accent1_200
                        else android.R.color.system_accent1_600
                    )
                else if (dark) 0xFFA9C7E8.toInt() else 0xFF1F4E79.toInt()
            "ink" -> if (dark) 0xFFF1F2F4.toInt() else 0xFF15181B.toInt()
            else -> Prefs.accentColor.value or 0xFF000000.toInt()
        }

    /** Black or white, whichever is readable on [color]. */
    fun on(color: Int) = if (Color.luminance(color) > .36f) 0xFF15181B.toInt() else Color.WHITE

    fun contrast(a: Int, b: Int): Float {
        val x = Color.luminance(a) + .05f
        val y = Color.luminance(b) + .05f
        return maxOf(x, y) / minOf(x, y)
    }

    /** The color as text on [back]: moved toward black or white until it can be read. */
    fun text(color: Int, back: Int): Int {
        val to = if (Color.luminance(back) > .36f) Color.BLACK else Color.WHITE
        for (k in 0..10) {
            val x = mix(color, to, k / 10f)
            if (contrast(x, back) >= 4.5f) return x
        }
        return to
    }

    fun mix(a: Int, b: Int, k: Float) =
        Color.argb(
            (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * k).roundToInt(),
            (Color.red(a) + (Color.red(b) - Color.red(a)) * k).roundToInt(),
            (Color.green(a) + (Color.green(b) - Color.green(a)) * k).roundToInt(),
            (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k).roundToInt(),
        )
}

/** Holds a panel at the bottom of the screen, which a pull down closes. */
class Pull(c: Context, private val panel: View, private val close: () -> Unit) : FrameLayout(c) {
    /** From 1, all of it on the screen, to 0. */
    var onMove: ((Float) -> Unit)? = null
    private val slop = ViewConfiguration.get(c).scaledTouchSlop
    private var x0 = 0f
    private var y0 = 0f
    private var ready = false
    private var held = false
    private var speed: VelocityTracker? = null

    private fun put(y: Float) {
        panel.translationY = y
        onMove?.invoke(1 - y / panel.height.coerceAtLeast(1))
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.x
                y0 = e.y
                held = false
                ready = e.y > panel.top + panel.translationY && !scrolled(this, e.x, e.y)
                speed?.recycle()
                speed = VelocityTracker.obtain().also { it.addMovement(e) }
            }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(e)
                val dy = e.y - y0
                if (ready && dy > slop && dy > abs(e.x - x0)) {
                    held = true
                    panel.animate().cancel()
                    // From where it is, when it was still on its way back.
                    y0 += slop - panel.translationY
                }
            }
        }
        return held
    }

    /** Whether something there is scrolled, and has to come back to its top first. */
    private fun scrolled(g: ViewGroup, x: Float, y: Float): Boolean =
        (0 until g.childCount).any { n ->
            val v = g.getChildAt(n)
            val cx = x + g.scrollX - v.left - v.translationX
            val cy = y + g.scrollY - v.top - v.translationY
            cx >= 0 &&
                cy >= 0 &&
                cx < v.width &&
                cy < v.height &&
                (v.canScrollVertically(-1) && v !is TextView ||
                    v is ViewGroup && scrolled(v, cx, cy))
        }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!held) return super.onTouchEvent(e)
        speed?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> put((e.y - y0).coerceAtLeast(0f))
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                held = false
                if (e.actionMasked == MotionEvent.ACTION_UP) put((e.y - y0).coerceAtLeast(0f))
                val v =
                    speed?.run {
                        computeCurrentVelocity(1000)
                        yVelocity
                    } ?: 0f
                val away =
                    e.actionMasked == MotionEvent.ACTION_UP &&
                        (v > 700f.dp || panel.translationY > panel.height * .35f && v > -200f.dp)
                panel
                    .animate()
                    .translationY(if (away) panel.height.toFloat() else 0f)
                    .setDuration(Motion.time(if (away) 180 else 220))
                    .setInterpolator(Motion.out)
                    .setUpdateListener { put(panel.translationY) }
                    .withEndAction { if (away) close() }
                    .start()
            }
        }
        return true
    }
}

/**
 * The colors of the launcher's own screens. [over]: for what floats over the wallpaper, which is
 * always dark.
 */
class Paper(c: Context, over: Boolean = false) {
    val dark = over || Prefs.dark(c)
    val bg = if (dark) 0xFF0F1113.toInt() else 0xFFF1F2F4.toInt()
    val card = if (dark) 0xFF1C1F22.toInt() else Color.WHITE
    /** A shade off a card, for fields, tracks and quiet buttons. */
    val fill = if (dark) 0xFF2A2E32.toInt() else 0xFFE9EBEE.toInt()
    val ink = if (dark) 0xFFF1F2F4.toInt() else 0xFF15181B.toInt()
    val soft = if (dark) 0xFFA3A9B0.toInt() else 0xFF5E656D.toInt()
    val line = if (dark) 0xFF2D3236.toInt() else 0xFFE4E6E9.toInt()
    val accent = Accent.of(c, dark)
    val onAccent = Accent.on(accent)
    val accentText = Accent.text(accent, card)
    val accentTextOnBg = Accent.text(accent, bg)
    /** A light tint of the accent color. */
    val tint = Accent.mix(card, accent, if (dark) .22f else .13f)
}

/**
 * Rubik, drawn for Hebrew and Latin together. Only the launcher's own screens use it; app names
 * keep the phone's font.
 */
object Type {
    private val made = HashMap<Int, Typeface>()

    fun of(c: Context, weight: Int): Typeface =
        made.getOrPut(weight) {
            try {
                Typeface.Builder(c.assets, "rubik.ttf")
                    .setFontVariationSettings("'wght' $weight")
                    .setWeight(weight)
                    .build()
            } catch (_: Exception) {
                null
            } ?: Typeface.DEFAULT
        }
}

/** A switch with a knob that stretches while it moves. */
class Toggle(c: Context, private var on: Boolean, private val p: Paper) : View(c) {
    private var at = if (on) 1f else 0f
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val spring =
        Spring(this, 420f) {
            at = it
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun set(v: Boolean) {
        if (v != on) {
            on = v
            spring.start(at, if (v) 1f else 0f)
        }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(50.dp, 30.dp)

    override fun onDraw(c: Canvas) {
        val t = at.coerceIn(0f, 1f)
        val k = if (layoutDirection == LAYOUT_DIRECTION_RTL) 1 - t else t
        val h = height.toFloat()
        val w = width.toFloat()
        pen.color = Accent.mix(if (p.dark) 0xFF3A4046.toInt() else 0xFFCDD2D7.toInt(), p.accent, t)
        c.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, pen)
        val r = h / 2 - 4.dp
        val x = h / 2 + (w - h) * k
        val more = sin(t * PI).toFloat() * 4.dp
        pen.color = Accent.mix(Color.WHITE, p.onAccent, t)
        c.drawRoundRect(x - r - more, h / 2 - r, x + r + more, h / 2 + r, r, r, pen)
    }
}

/**
 * A slider with a mark for each step where there's room. The number itself is written beside the
 * setting's name.
 */
class Ruler(
    c: Context,
    private val pref: IntPref,
    private val p: Paper,
    private val moved: (Int, Boolean) -> Unit,
) : View(c) {
    var value = pref.value
        set(v) {
            field = v.coerceIn(pref.min, pref.max)
            invalidate()
        }

    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val steps = (pref.max - pref.min) / pref.step
    private val rtl
        get() = layoutDirection == LAYOUT_DIRECTION_RTL

    private var press = 0f
    private val spring =
        Spring(this, 500f) {
            press = it
            invalidate()
        }

    init {
        isFocusable = true
        contentDescription = ""
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), 44.dp)

    private fun x(v: Int): Float {
        val f = (v - pref.min).toFloat() / (pref.max - pref.min)
        return 16.dp + (width - 32.dp) * (if (rtl) 1 - f else f)
    }

    override fun onDraw(c: Canvas) {
        val y = height / 2f
        val t = 7f.dp
        val at = x(value)
        pen.color = p.fill
        c.drawRoundRect(8f.dp, y - t, width - 8f.dp, y + t, t, t, pen)
        pen.color = p.accent
        if (rtl) c.drawRoundRect(at, y - t, width - 8f.dp, y + t, t, t, pen)
        else c.drawRoundRect(8f.dp, y - t, at, y + t, t, t, pen)
        if (steps <= (width - 32.dp) / 14.dp)
            for (s in 0..steps) {
                val v = pref.min + s * pref.step
                if (v == value) continue
                pen.color = if (v < value) p.onAccent else p.soft
                pen.alpha = 110
                c.drawCircle(x(v), y, 1.5f.dp, pen)
            }
        // The handle gets narrower while held.
        val w = 3f.dp - 1f.dp * press
        val h = 14f.dp + 2f.dp * press
        pen.color = p.card
        c.drawRect(at - w - 5.dp, y - t - 1.dp, at + w + 5.dp, y + t + 1.dp, pen)
        pen.color = p.accent
        c.drawRoundRect(at - w, y - h, at + w, y + h, w, w, pen)
        if (isFocused && !isInTouchMode) {
            pen.style = Paint.Style.STROKE
            pen.strokeWidth = 2f.dp
            pen.color = p.accentText
            c.drawRoundRect(2f, 2f, width - 2f, height - 2f, 12f.dp, 12f.dp, pen)
            pen.style = Paint.Style.FILL
        }
    }

    private var x0 = 0f
    private var y0 = 0f
    private var held = false

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.x
                y0 = e.y
                held = false
                spring.start(press, 1f)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!held && abs(e.x - x0) > 6.dp && abs(e.x - x0) > abs(e.y - y0)) {
                    held = true
                    parent.requestDisallowInterceptTouchEvent(true)
                }
                if (held) to(e.x, false)
            }
            MotionEvent.ACTION_UP -> {
                to(e.x, true)
                spring.start(press, 0f)
            }
            MotionEvent.ACTION_CANCEL -> {
                pref.trial = null
                value = pref.value
                moved(value, true)
                spring.start(press, 0f)
            }
        }
        return true
    }

    private fun to(px: Float, end: Boolean) {
        val f = ((px - 16.dp) / (width - 32.dp)).coerceIn(0f, 1f).let { if (rtl) 1 - it else it }
        val v = pref.min + (f * steps).roundToInt() * pref.step
        if (v != value) {
            value = v
            Motion.buzz(this, false)
        }
        moved(value, end)
    }

    override fun onDetachedFromWindow() {
        pref.trial = null
        super.onDetachedFromWindow()
    }

    private fun nudge(by: Int) {
        value += by * pref.step
        moved(value, true)
    }

    override fun onKeyDown(k: Int, e: android.view.KeyEvent): Boolean =
        when (k) {
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                nudge(if (rtl) -1 else 1)
                true
            }
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> {
                nudge(if (rtl) 1 else -1)
                true
            }
            else -> super.onKeyDown(k, e)
        }

    override fun onInitializeAccessibilityNodeInfo(i: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(i)
        i.className = "android.widget.SeekBar"
        i.rangeInfo =
            AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,
                pref.min.toFloat(),
                pref.max.toFloat(),
                value.toFloat(),
            )
        i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(a: Int, b: android.os.Bundle?): Boolean =
        when (a) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> {
                nudge(1)
                true
            }
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> {
                nudge(-1)
                true
            }
            else -> super.performAccessibilityAction(a, b)
        }
}

/** Rows, buttons and sheets for the launcher's own screens. */
class Ui(val c: Context, over: Boolean = false) {
    val p = Paper(c, over)

    fun text(s: CharSequence, sp: Float, color: Int = p.ink, bold: Boolean = false) =
        TextView(c).apply {
            text = s
            textSize = sp
            setTextColor(color)
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            typeface = Type.of(c, if (bold) 600 else 400)
        }

    fun press(r: Float = 0f) =
        RippleDrawable(
            android.content.res.ColorStateList.valueOf(if (p.dark) 0x26FFFFFF else 0x14000000),
            null,
            round(Color.WHITE, r),
        )

    fun pic(id: Int, color: Int = p.ink) =
        android.widget.ImageView(c).apply {
            setImageResource(id)
            setColorFilter(color)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    /** A picture with a word under it, for the panels that float over the home screen. */
    fun tool(icon: Int, s: String, color: Int = p.ink, click: () -> Unit) =
        column().apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(2.dp, 10.dp, 2.dp, 9.dp)
            isFocusable = true
            background = press(18f.dp)
            contentDescription = s
            addView(pic(icon, color), LinearLayout.LayoutParams(24.dp, 24.dp))
            addView(
                text(s, 11.5f, color).apply {
                    typeface = Type.of(c, 500)
                    maxLines = 2
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    setPadding(0, 4.dp, 0, 0)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
            setOnClickListener {
                Motion.buzz(this, false)
                click()
            }
        }

    /**
     * Those side by side, each at least [least] wide and as wide as the longest word in any of
     * them. What doesn't fit in [room] goes on more lines, evenly. Its minimum width is what it
     * needs.
     */
    fun tools(
        l: List<View>,
        room: Int = c.resources.displayMetrics.widthPixels - 24.dp,
        least: Int = 64.dp,
    ) =
        column().apply {
            background = round(p.card and 0xFFFFFF or (0xF2 shl 24), 26f.dp)
            setPadding(6.dp, 4.dp, 6.dp, 4.dp)
            isClickable = true
            elevation = 6f.dp
            val word =
                l.flatMap { v ->
                        val t = (v as ViewGroup).getChildAt(1) as TextView
                        t.text.split(' ').map { t.paint.measureText(it) }
                    }
                    .maxOrNull() ?: 0f
            val one = maxOf(least, word.roundToInt() + 6.dp)
            val fit = ((room - 12.dp) / one).coerceAtLeast(1)
            val lines = (l.size + fit - 1) / fit
            val across = if (lines == 0) 1 else (l.size + lines - 1) / lines
            minimumWidth = across * one + 12.dp
            for (some in l.chunked(across)) addView(
                LinearLayout(c).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    weightSum = across.toFloat()
                    some.forEach { addView(it, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)) }
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
        }

    /** Groups rows into a card with rounded outer corners. */
    fun group(rows: List<View>) =
        column().apply {
            clipToOutline = true
            outlineProvider =
                object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) =
                        o.setRoundRect(0, 0, v.width, v.height, 24f.dp)
                }
            rows.forEach { join(this, it) }
            layoutParams =
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    setMargins(16.dp, 4.dp, 16.dp, 4.dp)
                }
        }

    fun join(card: LinearLayout, v: View) {
        val back = v.background
        v.background = round(p.card, 5f.dp)
        v.foreground = back
        card.addView(
            v,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                if (card.childCount > 0) topMargin = 2.dp
            },
        )
    }

    /**
     * Puts every run of rows in [from] into cards; headings, notes and buttons stay between them.
     */
    fun cards(from: LinearLayout) {
        val all = (0 until from.childCount).map { from.getChildAt(it) }
        from.removeAllViews()
        val run = ArrayList<View>()
        fun end() {
            if (run.isNotEmpty()) {
                from.addView(group(run.toList()))
                run.clear()
            }
        }
        for (v in all) if (v.tag == LOOSE) {
            end()
            from.addView(v)
        } else run += v
        end()
    }

    fun column(pad: Int = 0) =
        LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, 0, pad, 0)
        }

    fun rule() =
        View(c).apply {
            setBackgroundColor(p.line)
            layoutParams =
                LinearLayout.LayoutParams(MATCH_PARENT, 1.dp).apply {
                    setMargins(24.dp, 6.dp, 24.dp, 6.dp)
                }
        }

    fun round(color: Int, r: Float) =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(color)
            cornerRadius = r
        }

    fun section(s: String) =
        text(s, 14f, p.accentTextOnBg, true).apply {
            tag = LOOSE
            setPadding(28.dp, 24.dp, 28.dp, 6.dp)
            isAccessibilityHeading = true
        }

    /** A note in plain words, under the settings it is about. */
    fun note(s: String) =
        text(s, 14f, p.soft).apply {
            tag = LOOSE
            setPadding(28.dp, 8.dp, 28.dp, 12.dp)
            setLineSpacing(3f.dp, 1f)
        }

    fun row(
        title: String,
        sub: String? = null,
        end: View? = null,
        click: (() -> Unit)? = null,
    ): LinearLayout =
        LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = 60.dp
            setPadding(20.dp, 11.dp, 20.dp, 11.dp)
            val col = column()
            col.addView(text(title, 16f))
            if (sub != null)
                col.addView(
                    text(sub, 13f, p.soft).apply {
                        setPadding(0, 2.dp, 0, 0)
                        tag = "sub"
                    }
                )
            addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (end != null)
                addView(
                    end,
                    LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                        marginStart = 16.dp
                    },
                )
            if (click != null) {
                background = press()
                isFocusable = true
                setOnClickListener { click() }
            }
        }

    fun toggle(title: String, sub: String?, get: () -> Boolean, set: (Boolean) -> Unit): View {
        val s = Toggle(c, get(), p)
        return row(title, sub, s) {
                set(!get())
                s.set(get())
            }
            .apply {
                accessibilityDelegate =
                    object : View.AccessibilityDelegate() {
                        override fun onInitializeAccessibilityNodeInfo(
                            v: View,
                            i: AccessibilityNodeInfo,
                        ) {
                            super.onInitializeAccessibilityNodeInfo(v, i)
                            i.className = "android.widget.Switch"
                            i.isCheckable = true
                            @Suppress("DEPRECATION") i.isChecked = get()
                        }
                    }
            }
    }

    /** [live] is told of every step on the way, [changed] once it is let go. */
    fun slider(
        title: String,
        sub: String?,
        pref: IntPref,
        live: () -> Unit = {},
        changed: () -> Unit,
    ): View =
        column().apply {
            val num = text("", 16f, p.ink, true)
            fun show(v: Int) {
                num.text =
                    if (pref.unit == "%" || pref.unit.isEmpty()) "$v${pref.unit}"
                    else "$v ${pref.unit}"
            }
            show(pref.value)
            addView(
                row(title, sub, num).apply {
                    setPadding(20.dp, 13.dp, 20.dp, 0)
                    minimumHeight = 0
                }
            )
            addView(
                Ruler(c, pref, p) { v, end ->
                        show(v)
                        if (!end) {
                            if (pref.value != v) {
                                pref.trial = v
                                live()
                            }
                        } else {
                            pref.trial = null
                            if (v != pref.value) {
                                pref.value = v
                                changed()
                            } else live()
                        }
                    }
                    .apply { contentDescription = title },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    marginStart = 12.dp
                    marginEnd = 12.dp
                    bottomMargin = 6.dp
                },
            )
        }

    fun choice(title: String, sub: String?, pref: ChoicePref, changed: () -> Unit): View {
        val v =
            text(pref.label(), 15f, p.accentText).apply {
                maxWidth = 170.dp
                textAlignment = View.TEXT_ALIGNMENT_VIEW_END
            }
        return row(title, sub, v) {
                choose(
                    title,
                    pref.options.map { words(it.second) },
                    pref.options.indexOfFirst { it.first == pref.value },
                ) { n ->
                    pref.value = pref.options[n].first
                    v.text = pref.label()
                    changed()
                }
            }
            .apply { setTag(R.id.options, pref.options.map { words(it.second) }) }
    }

    fun button(s: String, main: Boolean = false, click: () -> Unit) =
        text(s, 16f, if (main) p.onAccent else p.ink, true).apply {
            tag = LOOSE
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_GRAVITY
            setPadding(20.dp, 16.dp, 20.dp, 16.dp)
            isFocusable = true
            background =
                RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x22000000),
                    round(if (main) p.accent else p.fill, 28f.dp),
                    round(Color.WHITE, 28f.dp),
                )
            setOnTouchListener { v, e ->
                if (e.actionMasked == MotionEvent.ACTION_DOWN)
                    v.animate().scaleX(.97f).scaleY(.97f).setDuration(90).start()
                else if (e.actionMasked != MotionEvent.ACTION_MOVE)
                    v.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
                false
            }
            setOnClickListener { click() }
        }

    fun field(value: String, hint: String, back: Int = p.fill, changed: (String) -> Unit) =
        EditText(c).apply {
            setText(value)
            this.hint = hint
            textSize = 16f
            setTextColor(p.ink)
            setHintTextColor(p.soft)
            typeface = Type.of(c, 400)
            isSingleLine = true
            background =
                android.graphics.drawable.InsetDrawable(
                    round(back, 26f.dp),
                    16.dp,
                    4.dp,
                    16.dp,
                    4.dp,
                )
            tag = LOOSE
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            setPadding(36.dp, 18.dp, 36.dp, 18.dp)
            addTextChangedListener(
                object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}

                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, d: Int) {}

                    override fun afterTextChanged(s: android.text.Editable) = changed(s.toString())
                }
            )
        }

    /** What lies around a [panel] at the bottom of a dialog: a tap there closes it too. */
    fun pull(d: Dialog, panel: View) =
        Pull(c, panel) {
                // It is off the screen already.
                d.window?.setWindowAnimations(0)
                d.dismiss()
            }
            .apply { onMove = { d.window?.decorView?.background?.alpha = (255 * it).toInt() } }

    fun sheet(title: String?, make: LinearLayout.(Dialog) -> Unit): Dialog {
        val d =
            Dialog(
                c,
                if (p.dark) android.R.style.Theme_Material_NoActionBar
                else android.R.style.Theme_Material_Light_NoActionBar,
            )
        val body = column()
        body.addView(
            View(c).apply { background = round(p.line, 3f.dp) },
            LinearLayout.LayoutParams(36.dp, 5.dp).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = 10.dp
            },
        )
        if (title != null)
            body.addView(
                text(title, 26f, p.ink, true).apply {
                    setPadding(24.dp, 18.dp, 24.dp, 10.dp)
                    isAccessibilityHeading = true
                }
            )
        body.make(d)
        for (n in 1 until body.childCount) (body.getChildAt(n) as? TextView)?.let {
            if (
                it.gravity and Gravity.HORIZONTAL_GRAVITY_MASK != Gravity.CENTER_HORIZONTAL &&
                    it !is EditText
            )
                it.setPadding(20.dp, it.paddingTop, 20.dp, it.paddingBottom)
        }
        val scroll =
            ScrollView(c).apply {
                addView(body)
                background =
                    android.graphics.drawable.GradientDrawable().apply {
                        setColor(p.card)
                        val r = 30f.dp
                        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                    }
                clipToOutline = true
                isVerticalScrollBarEnabled = false
                clipToPadding = false
                isClickable = true
            }
        val root =
            pull(d, scroll).apply {
                addView(
                    scroll,
                    FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM),
                )
                setOnClickListener { d.dismiss() }
                setOnApplyWindowInsetsListener { v, i ->
                    val b = bars(i)
                    v.setPadding(0, b.top + 40.dp, 0, 0)
                    scroll.setPadding(0, 0, 0, b.bottom + 12.dp)
                    i
                }
            }
        d.setContentView(root)
        d.window!!.apply {
            setBackgroundDrawable(ColorDrawable(0x80000000.toInt()))
            setLayout(MATCH_PARENT, MATCH_PARENT)
            edgeToEdge(this)
            setWindowAnimations(android.R.style.Animation_InputMethod)
            setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        }
        d.show()
        if (!p.dark) Pickers.lightBars(d.window!!, true)
        return d
    }

    /** Marks the chosen one in a list. */
    fun tick() =
        pic(R.drawable.s_check, p.accentText).apply {
            layoutParams = LinearLayout.LayoutParams(24.dp, 24.dp)
        }

    fun choose(title: String, options: List<String>, now: Int = -1, picked: (Int) -> Unit) =
        sheet(title) { d ->
            options.forEachIndexed { n, s ->
                addView(
                    row(s, null, if (n == now) tick() else null) {
                            d.dismiss()
                            picked(n)
                        }
                        .apply { if (n == now) isSelected = true }
                )
            }
        }

    fun ask(title: String, body: String, yes: String, go: () -> Unit) =
        sheet(title) { d ->
            addView(
                text(body, 16f, p.soft).apply {
                    setPadding(24.dp, 0, 24.dp, 22.dp)
                    setLineSpacing(3f.dp, 1f)
                }
            )
            addView(
                LinearLayout(c).apply {
                    setPadding(20.dp, 0, 20.dp, 10.dp)
                    addView(
                        button(words(R.string.cancel)) { d.dismiss() },
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                    )
                    addView(
                        button(yes, true) {
                            d.dismiss()
                            go()
                        },
                        LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = 10.dp },
                    )
                }
            )
        }

    companion object {
        /** Marks what doesn't belong in a card. */
        const val LOOSE = "loose"

        /**
         * [foot] is the bottom without the keyboard: the home screen stays where it is when one
         * opens.
         */
        class Bars(
            val left: Int,
            val top: Int,
            val right: Int,
            val bottom: Int,
            val keyboard: Int,
            val foot: Int = bottom,
        )

        @Suppress("DEPRECATION")
        fun bars(i: WindowInsets): Bars =
            if (Build.VERSION.SDK_INT >= 30) {
                val s =
                    i.getInsetsIgnoringVisibility(
                        WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout()
                    )
                val t =
                    i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val k = i.getInsets(WindowInsets.Type.ime())
                Bars(s.left, t.top, s.right, maxOf(t.bottom, k.bottom), k.bottom, s.bottom)
            } else {
                val b = i.systemWindowInsetBottom
                Bars(
                    i.systemWindowInsetLeft,
                    i.systemWindowInsetTop,
                    i.systemWindowInsetRight,
                    b,
                    if (b > 150.dp) b else 0,
                    @Suppress("DEPRECATION") i.stableInsetBottom,
                )
            }

        @Suppress("DEPRECATION")
        fun edgeToEdge(w: android.view.Window) {
            if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false)
            else
                w.decorView.systemUiVisibility =
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            w.statusBarColor = Color.TRANSPARENT
            w.navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false
        }
    }
}
