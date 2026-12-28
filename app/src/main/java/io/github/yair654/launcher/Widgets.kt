package io.github.yair654.launcher

import android.app.Dialog
import android.appwidget.AppWidgetProviderInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Every widget on the phone, by app. A tap opens an app's widgets; a tap on one puts it on the page
 * in view.
 */
class WidgetPicker(private val act: HomeActivity) {
    private class Group(
        val pkg: String,
        val name: String,
        val widgets: List<AppWidgetProviderInfo>,
    )

    fun show() {
        if (Prefs.lockDesk.value) {
            act.say(words(R.string.the_home_screen_is))
            return
        }
        val ui = Ui(act)
        val p = ui.p
        val pm = act.packageManager
        val hidden =
            if (Prefs.hiddenNoWidgets.value)
                Prefs.hidden.value
                    .map { it.substringBefore('/') to it.substringAfter('|').toLong() }
                    .toSet()
            else emptySet()
        val groups =
            Apps.launcher.profiles
                .filter { !Apps.isPrivate(it) }
                .flatMap { u ->
                    try {
                        act.widgets.getInstalledProvidersForProfile(u)
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
                .filter {
                    it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0
                }
                .groupBy { it.provider.packageName to serial(it) }
                .filterKeys { it !in hidden }
                .map { (k, l) ->
                    Group(
                        k.first,
                        try {
                            pm.getApplicationLabel(pm.getApplicationInfo(k.first, 0)).toString()
                        } catch (_: Exception) {
                            k.first
                        },
                        l.sortedBy { it.loadLabel(pm).lowercase() },
                    )
                }
                .sortedBy { it.name.lowercase() }
        val main = Handler(Looper.getMainLooper())
        val pool = Executors.newFixedThreadPool(2)
        val d =
            Dialog(
                act,
                if (p.dark) android.R.style.Theme_Material_NoActionBar
                else android.R.style.Theme_Material_Light_NoActionBar,
            )
        var open: Group? = null
        var query = ""
        lateinit var rows: Rows<Any>
        fun flat(): List<Any> {
            val q = Search.plain(query)
            return if (q.isEmpty())
                groups.flatMap { g -> listOf<Any>(g) + if (g === open) g.widgets else emptyList() }
            else
                groups
                    .filter { g ->
                        Search.plain(g.name).contains(q) ||
                            g.widgets.any { Search.plain(it.loadLabel(pm)).contains(q) }
                    }
                    .flatMap { listOf<Any>(it) + it.widgets }
        }
        rows =
            Rows(
                flat(),
                {
                    FrameLayout(act).apply {
                        layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                    }
                },
            ) { v, x ->
                v as FrameLayout
                v.removeAllViews()
                if (x is Group)
                    v.addView(
                        ui.row(
                                x.name,
                                counted(R.plurals.widgets, x.widgets.size),
                                ui.text(if (x === open) "−" else "+", 20f, p.soft),
                            ) {
                                open = if (open === x) null else x
                                rows.show(flat())
                            }
                            .apply {
                                val im = ImageView(act)
                                addView(
                                    im,
                                    0,
                                    LinearLayout.LayoutParams(36.dp, 36.dp).apply {
                                        marginEnd = 16.dp
                                    },
                                )
                                v.tag = x
                                pool.execute {
                                    val i =
                                        try {
                                            pm.getApplicationIcon(x.pkg)
                                        } catch (_: Exception) {
                                            null
                                        }
                                    main.post { if (v.tag === x) im.setImageDrawable(i) }
                                }
                            }
                    )
                else {
                    x as AppWidgetProviderInfo
                    val (w, h) = act.home.widgetSize(x)
                    val im =
                        ImageView(act).apply {
                            adjustViewBounds = true
                            maxHeight = 170.dp
                            scaleType = ImageView.ScaleType.FIT_START
                        }
                    v.tag = x
                    v.addView(
                        ui.column().apply {
                            setPadding(72.dp, 6.dp, 20.dp, 16.dp)
                            background = ui.press()
                            isFocusable = true
                            addView(im, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
                            addView(
                                ui.text(x.loadLabel(pm), 15f).apply { setPadding(0, 6.dp, 0, 0) }
                            )
                            addView(ui.text("${w / 2} × ${h / 2}", 13f, p.soft))
                            setOnClickListener {
                                d.dismiss()
                                add(x, w, h)
                            }
                        }
                    )
                    pool.execute {
                        val i =
                            try {
                                x.loadPreviewImage(act, 0) ?: x.loadIcon(act, 0)
                            } catch (_: Throwable) {
                                null
                            }
                        main.post { if (v.tag === x) im.setImageDrawable(i) }
                    }
                }
            }
        val col =
            ui.column().apply {
                setBackgroundColor(p.bg)
                addView(
                    ui.text(words(R.string.widgets), 30f, p.ink, true).apply {
                        setPadding(24.dp, 28.dp, 24.dp, 10.dp)
                    }
                )
                addView(
                    ui.field("", words(R.string.find_a_widget), p.card) {
                        query = it
                        rows.show(flat())
                    }
                )
                addView(
                    ui.row(words(R.string.launcher_shortcut), words(R.string.an_icon_that_opens)) {
                        d.dismiss()
                        ui.choose(
                            words(R.string.what_should_it_do),
                            Actions.own.map { words(it.second) },
                        ) { n ->
                            val i = Item(kind = Kind.LINK, extra = "action:" + Actions.own[n].first)
                            Store.placeAnywhere(i, act.home.desk.current)
                            Store.save(i)
                            act.home.sync()
                            act.home.desk.goTo(i.screen)
                        }
                    }
                )
                addView(
                    RecyclerView(act).apply {
                        layoutManager = LinearLayoutManager(act)
                        adapter = rows
                        itemAnimator = null
                    },
                    LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f),
                )
                setOnApplyWindowInsetsListener { v, i ->
                    val b = Ui.bars(i)
                    v.setPadding(b.left, b.top, b.right, b.bottom)
                    i
                }
            }
        d.setContentView(col)
        d.setOnDismissListener { pool.shutdownNow() }
        d.window!!.apply {
            setBackgroundDrawable(ColorDrawable(p.bg))
            setLayout(MATCH_PARENT, MATCH_PARENT)
            Ui.edgeToEdge(this)
            Pickers.lightBars(this, !p.dark)
        }
        d.show()
    }

    private fun serial(i: AppWidgetProviderInfo) =
        act.getSystemService(android.os.UserManager::class.java).getSerialNumberForUser(i.profile)

    private fun add(x: AppWidgetProviderInfo, w: Int, h: Int) {
        val i =
            Item(
                kind = Kind.WIDGET,
                target = x.provider.flattenToString(),
                user = serial(x),
                w = w,
                h = h,
            )
        Store.placeAnywhere(i, act.home.desk.current)
        act.home.sync()
        act.home.desk.goTo(i.screen)
        act.setUp(i)
    }
}

class WidgetHost(c: android.content.Context, id: Int) : android.appwidget.AppWidgetHost(c, id) {
    override fun onCreateView(c: android.content.Context, id: Int, info: AppWidgetProviderInfo?) =
        WidgetView(c)
}

/**
 * A widget: it tells its app how big it really is, and gives it round corners when the app didn't.
 */
class WidgetView(c: android.content.Context) : android.appwidget.AppWidgetHostView(c) {
    private var told = 0 to 0
    private val cut = android.graphics.Rect()
    private var round = 0f

    init {
        outlineProvider =
            object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) {
                    if (round > 0 && !cut.isEmpty) o.setRoundRect(cut, round)
                    else o.setRect(0, 0, v.width, v.height)
                }
            }
    }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(ch, l, t, r, b)
        val d = resources.displayMetrics.density
        val now = (width / d).toInt() to (height / d).toInt()
        if (appWidgetId > 0 && now != told && now.first > 0 && now.second > 0) {
            told = now
            try {
                updateAppWidgetOptions(size(now.first, now.second))
            } catch (e: Exception) {
                Log.error("telling a widget its size", e)
            }
        }
        corners()
    }

    /**
     * Only the widget's own background is cut, so one that floats inside its place, or has a shape
     * of its own, stays whole.
     */
    fun corners() {
        val b = back(this)
        val own = b != null && b.id == android.R.id.background && b.clipToOutline
        round = if (own) 0f else Prefs.widgetRound.value.dp.toFloat()
        if (b == null || b === this) cut.set(0, 0, width, height)
        else {
            cut.set(0, 0, b.width, b.height)
            try {
                offsetDescendantRectToMyCoords(b, cut)
            } catch (_: IllegalArgumentException) {
                cut.set(0, 0, width, height)
            }
        }
        clipToOutline = round > 0
        invalidateOutline()
    }

    /**
     * What a widget lies on: what it says is its background, or the first thing in it that draws
     * and holds the rest.
     */
    private fun back(v: View): View? {
        val said = ArrayList<View>()
        fun look(x: View) {
            if (x.id == android.R.id.background) said += x
            if (x is android.view.ViewGroup) for (n in 0 until x.childCount) look(x.getChildAt(n))
        }
        look(v)
        if (said.size == 1) return said[0]
        return if (childCount > 0) guess(getChildAt(0)) else null
    }

    private fun guess(v: View): View? {
        if (v.visibility != VISIBLE) return null
        if (v.background != null || !v.willNotDraw()) return v
        if (v !is android.view.ViewGroup) return v
        val seen = (0 until v.childCount).mapNotNull { guess(v.getChildAt(it)) }
        return if (seen.size > 1) v else seen.firstOrNull()
    }

    companion object {
        /** A size in dp, in each of the ways apps ask for it. */
        fun size(w: Int, h: Int) =
            android.os.Bundle().apply {
                putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, w)
                putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, w)
                putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, h)
                putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, h)
                if (android.os.Build.VERSION.SDK_INT >= 31)
                    putParcelableArrayList(
                        android.appwidget.AppWidgetManager.OPTION_APPWIDGET_SIZES,
                        arrayListOf(android.util.SizeF(w.toFloat(), h.toFloat())),
                    )
            }
    }
}

/**
 * The resize frame. The edge follows the finger while the widget resizes in steps. The buttons
 * beside it always stay on screen.
 */
class ResizeFrame(private val home: HomeView, private val i: Item, private val v: View) :
    FrameLayout(home.act) {
    private val page = v.parent as Page
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private var box = i.box
    private var grab = 0 // 1 left, 2 top, 4 right, 8 bottom; 16 the widget itself
    private var start = box
    private var from = RectF()
    private var x0 = 0f
    private var y0 = 0f
    /** Where the frame is drawn now, on its way to the widget's edges. */
    private val shown = RectF(rect()).apply { inset(-10f.dp, -10f.dp) }
    private val left = RectF()
    private var seen = 0f
    private val settle =
        Spring(this, 520f) { k ->
            val r = rect()
            shown.set(
                mix(left.left, r.left, k),
                mix(left.top, r.top, k),
                mix(left.right, r.right, k),
                mix(left.bottom, r.bottom, k),
            )
            invalidate()
        }
    private val ui = Ui(home.act, true)
    private var bar: View? = null

    init {
        setWillNotDraw(false)
        isClickable = true
        clipChildren = false
        tools()
        toRest()
        Motion.run(
            160,
            step = {
                seen = it
                invalidate()
            },
        )
    }

    private fun mix(a: Float, b: Float, k: Float) = a + (b - a) * k

    private fun rect() = page.rect(box)

    private fun toRest() {
        left.set(shown)
        settle.start(0f, 1f)
    }

    private fun tools() {
        val old = bar
        val l = ArrayList<View>()
        if (home.act.canReconfigure(i))
            l +=
                ui.tool(R.drawable.s_tune, words(R.string.options)) {
                    home.endResize()
                    home.act.reconfigure(i)
                }
        if (
            Prefs.overlap.value ||
                Store.on(i.container, i.screen).any { it !== i && it.box.hits(i.box) }
        ) {
            l += ui.tool(R.drawable.s_front, words(R.string.to_front)) { home.layer(i, true) }
            l += ui.tool(R.drawable.s_behind, words(R.string.to_back)) { home.layer(i, false) }
        }
        if (Prefs.widgetGap.value > 0)
            l +=
                ui.tool(
                    R.drawable.s_space,
                    if (i.tight) words(R.string.add_margin) else words(R.string.no_margin),
                ) {
                    i.tight = !i.tight
                    Store.save(i)
                    page.requestLayout()
                    tools()
                }
        l +=
            ui.tool(R.drawable.s_delete, words(R.string.remove), 0xFFFF8A80.toInt()) {
                home.endResize()
                home.remove(i)
            }
        l += ui.tool(R.drawable.s_check, words(R.string.done), ui.p.accentText) { home.endResize() }
        val room = home.width - home.bars.left - home.bars.right - 24.dp
        bar =
            ui.tools(l).also { b ->
                addView(b, LayoutParams(minOf(room, l.size * 72.dp + 12.dp), WRAP_CONTENT))
                if (old == null) {
                    b.alpha = 0f
                    b.scaleX = .92f
                    b.scaleY = .92f
                    b.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(Motion.time(200))
                        .setInterpolator(Motion.out)
                        .start()
                }
            }
        old?.let { removeView(it) }
    }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val v = bar ?: return
        val at = rect()
        val w = v.measuredWidth
        val h = v.measuredHeight
        val gap = 16.dp
        val low = height - home.bars.foot - 12.dp - h
        val high = home.bars.top + 8.dp
        val x =
            (at.centerX() - w / 2)
                .toInt()
                .coerceIn(
                    home.bars.left + 12.dp,
                    (width - home.bars.right - 12.dp - w).coerceAtLeast(home.bars.left + 12.dp),
                )
        // Under the widget, or over it, or over its lower edge when it fills the screen.
        val y =
            if (at.bottom + gap <= low) (at.bottom + gap).toInt()
            else if (at.top - gap - h >= high) (at.top - gap - h).toInt() else low
        val was = v.left to v.top
        val moved = v.width > 0 && was != (x to y)
        v.layout(x, y, x + w, y + h)
        if (moved) {
            v.translationX = (was.first - x).toFloat() + v.translationX
            v.translationY = (was.second - y).toFloat() + v.translationY
            v.animate()
                .translationX(0f)
                .translationY(0f)
                .setDuration(Motion.time(220))
                .setInterpolator(Motion.out)
                .start()
        }
    }

    override fun onDraw(c: Canvas) {
        val r = shown
        val q =
            (if (i.tight || Prefs.widgetRound.value == 0) 6 else Prefs.widgetRound.value + 3)
                .dp
                .toFloat()
        val a = (255 * seen).toInt()
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = 4f.dp
        pen.color = Color.argb(a / 4, 0, 0, 0)
        c.drawRoundRect(r, q, q, pen)
        pen.strokeWidth = 2f.dp
        pen.color = Color.argb(a, 255, 255, 255)
        c.drawRoundRect(r, q, q, pen)
        pen.style = Paint.Style.FILL
        for ((n, p) in
            listOf(
                1 to (r.left to r.centerY()),
                4 to (r.right to r.centerY()),
                2 to (r.centerX() to r.top),
                8 to (r.centerX() to r.bottom),
            )) {
            val held = grab and n != 0
            val along = (if (held) 20f else 15f).dp
            val thick = (if (held) 4f else 3f).dp
            val w = if (n == 1 || n == 4) thick else along
            val h = if (n == 1 || n == 4) along else thick
            pen.color = Color.argb(a / 4, 0, 0, 0)
            c.drawRoundRect(
                p.first - w - 1.dp,
                p.second - h - 1.dp,
                p.first + w + 1.dp,
                p.second + h + 1.dp,
                thick + 1.dp,
                thick + 1.dp,
                pen,
            )
            pen.color = if (held) ui.p.accent else Color.argb(a, 255, 255, 255)
            c.drawRoundRect(p.first - w, p.second - h, p.first + w, p.second + h, thick, thick, pen)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val r = rect()
                val n = 26.dp
                x0 = e.x
                y0 = e.y
                start = box
                from.set(r)
                grab = 0
                if (e.y > r.top - n && e.y < r.bottom + n) {
                    if (abs(e.x - r.left) < n) grab = grab or 1
                    else if (abs(e.x - r.right) < n) grab = grab or 4
                }
                if (e.x > r.left - n && e.x < r.right + n) {
                    if (abs(e.y - r.top) < n) grab = grab or 2
                    else if (abs(e.y - r.bottom) < n) grab = grab or 8
                }
                if (grab == 0) {
                    if (r.contains(e.x, e.y)) grab = 16
                    else {
                        home.endResize()
                        return false
                    }
                } else {
                    settle.stop()
                    shown.set(r)
                    Motion.buzz(this, false)
                    invalidate()
                }
            }
            MotionEvent.ACTION_MOVE ->
                if (grab == 16) {
                    if (kotlin.math.hypot(e.x - x0, e.y - y0) > 8.dp) {
                        grab = 0
                        home.drag.ready(v, x0, y0)
                        home.carry()
                        home.endResize()
                    }
                } else if (grab != 0) {
                    val step = if (Prefs.halfCells.value) 1 else 2
                    val least = 2
                    val dx = ((e.x - x0) / page.cellW / step).roundToInt() * step
                    val dy = ((e.y - y0) / page.cellH / step).roundToInt() * step
                    var l = start.x
                    var t = start.y
                    var r = start.x + start.w
                    var b = start.y + start.h
                    if (grab and 1 != 0) l = (l + dx).coerceIn(0, (r - least).coerceAtLeast(0))
                    if (grab and 4 != 0)
                        r = (r + dx).coerceIn(l + least, maxOf(l + least, page.cols * 2))
                    if (grab and 2 != 0) t = (t + dy).coerceIn(0, (b - least).coerceAtLeast(0))
                    if (grab and 8 != 0)
                        b = (b + dy).coerceIn(t + least, maxOf(t + least, page.rows * 2))
                    val n = Box(i.id, l, t, r - l, b - t)
                    val others =
                        Store.on(page.container, page.index).filter { it !== i }.map { it.box }
                    if (
                        n != box &&
                            (Prefs.overlap.value || Grid.isFree(others, n, page.cols, page.rows))
                    ) {
                        box = n
                        page.preview = mapOf(i.id to n)
                        Motion.buzz(this, false)
                    }
                    shown.set(from)
                    if (grab and 1 != 0)
                        shown.left =
                            (from.left + e.x - x0).coerceIn(
                                page.padL - 6f.dp,
                                from.right - page.cellW * least,
                            )
                    if (grab and 4 != 0)
                        shown.right =
                            (from.right + e.x - x0).coerceIn(
                                from.left + page.cellW * least,
                                page.width - page.padR + 6f.dp,
                            )
                    if (grab and 2 != 0)
                        shown.top =
                            (from.top + e.y - y0).coerceIn(
                                page.padT - 6f.dp,
                                from.bottom - page.cellH * least,
                            )
                    if (grab and 8 != 0)
                        shown.bottom =
                            (from.bottom + e.y - y0).coerceIn(
                                from.top + page.cellH * least,
                                page.height - page.padB + 6f.dp,
                            )
                    bar?.alpha = .35f
                    invalidate()
                }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                if (grab == 16) {
                    grab = 0
                    home.endResize()
                } else if (grab != 0) {
                    i.x = box.x
                    i.y = box.y
                    i.w = box.w
                    i.h = box.h
                    Store.save(i)
                    page.preview = emptyMap()
                    page.requestLayout()
                    grab = 0
                    toRest()
                    requestLayout()
                    bar?.animate()?.alpha(1f)?.setDuration(Motion.time(160))?.start()
                }
            }
        }
        return true
    }

    fun leave() {
        settle.stop()
        // Fading out, but no longer touchable.
        home.overlay.add(this)
        animate()
            .alpha(0f)
            .setDuration(Motion.time(130))
            .withEndAction { home.overlay.remove(this) }
            .start()
    }
}
