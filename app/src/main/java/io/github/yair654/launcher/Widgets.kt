package io.github.yair654.launcher

import android.annotation.SuppressLint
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
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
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
 * Every widget on the phone, by app, in a panel. A tap on an app opens its widgets; a tap on one
 * puts it on the page in view, or gives it to [picked].
 */
class WidgetPicker(
    private val act: HomeActivity,
    private val title: String = words(R.string.widgets),
    private val picked: ((Item) -> Unit)? = null,
) {
    private class Group(
        val pkg: String,
        val name: String,
        val widgets: List<AppWidgetProviderInfo>,
    )

    /** One or two widgets side by side, and whether they end their app's card. */
    private class Line(val widgets: List<AppWidgetProviderInfo>, val last: Boolean)

    private val ui = Ui(act)
    private val p = ui.p
    private val pm = act.packageManager
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(2)
    /** What was made once stays, so nothing flickers while the list moves. */
    private val made = HashMap<AppWidgetProviderInfo, View>()

    private fun locked() =
        (picked == null && Prefs.lockDesk.value).also {
            if (it) act.say(words(R.string.the_home_screen_is))
        }

    private fun groups(): List<Group> {
        val hidden =
            if (Prefs.hiddenNoWidgets.value)
                Prefs.hidden.value
                    .map { it.substringBefore('/') to it.substringAfter('|').toLong() }
                    .toSet()
            else emptySet()
        return Apps.launcher.profiles
            .filter { !Apps.isPrivate(it) }
            .flatMap { u ->
                try {
                    act.widgets.getInstalledProvidersForProfile(u)
                } catch (_: Exception) {
                    emptyList()
                }
            }
            .filter(::shows)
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
    }

    /** The widgets of one app alone. */
    fun show(app: AppInfo) {
        if (locked()) return
        val l = of(act, app).sortedBy { it.loadLabel(pm).lowercase() }
        ui.sheet(app.label) { d ->
                setPadding(12.dp, 0, 12.dp, 0)
                lines(l).forEach { addView(tiles(it.widgets, d)) }
            }
            .setOnDismissListener { pool.shutdownNow() }
    }

    fun show() {
        if (locked()) return
        val groups = groups()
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
                groups.flatMap { g ->
                    listOf<Any>(g) + if (g === open) lines(g.widgets) else emptyList()
                }
            else
                groups
                    .filter { g ->
                        Search.plain(g.name).contains(q) ||
                            g.widgets.any { Search.plain(it.loadLabel(pm)).contains(q) }
                    }
                    .flatMap { listOf<Any>(it) + lines(it.widgets) }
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
                v.tag = x
                val r = 24f.dp
                val top = x is Group
                val foot = if (x is Line) x.last else x !== open && query.isBlank()
                v.setPadding(16.dp, if (top) 8.dp else 0, 16.dp, 0)
                val t = if (top) r else 0f
                val b = if (foot) r else 0f
                val back =
                    android.graphics.drawable.GradientDrawable().apply {
                        setColor(p.card)
                        cornerRadii = floatArrayOf(t, t, t, t, b, b, b, b)
                    }
                val inside =
                    if (x is Group)
                        header(x, x === open || query.isNotBlank()) {
                            open = if (open === x) null else x
                            rows.show(flat())
                        }
                    else
                        tiles((x as Line).widgets, d).apply {
                            setPadding(8.dp, 0, 8.dp, if (x.last) 12.dp else 4.dp)
                        }
                inside.foreground = inside.background
                inside.background = back
                inside.clipToOutline = true
                v.addView(inside)
            }
        val list =
            RecyclerView(act).apply {
                layoutManager = LinearLayoutManager(act)
                adapter =
                    if (picked != null) rows
                    else androidx.recyclerview.widget.ConcatAdapter(rows, own(d))
                itemAnimator = null
                clipToPadding = false
            }
        val col =
            ui.column().apply {
                background =
                    android.graphics.drawable.GradientDrawable().apply {
                        setColor(p.bg)
                        val r = 30f.dp
                        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                    }
                clipToOutline = true
                isClickable = true
                addView(
                    View(act).apply { background = ui.round(p.line, 3f.dp) },
                    LinearLayout.LayoutParams(36.dp, 5.dp).apply {
                        gravity = android.view.Gravity.CENTER_HORIZONTAL
                        topMargin = 10.dp
                    },
                )
                addView(
                    ui.text(title, 26f, p.ink, true).apply {
                        setPadding(24.dp, 16.dp, 24.dp, 8.dp)
                        isAccessibilityHeading = true
                    }
                )
                addView(
                    ui.field("", words(R.string.find_a_widget), p.card) {
                            query = it
                            rows.show(flat())
                        }
                        .apply {
                            val glass = act.getDrawable(R.drawable.s_search)!!.mutate()
                            glass.setTint(p.soft)
                            glass.setBounds(0, 0, 22.dp, 22.dp)
                            setCompoundDrawablesRelative(glass, null, null, null)
                            compoundDrawablePadding = 12.dp
                        }
                )
                addView(list, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            }
        val root =
            ui.pull(d, col).apply {
                addView(
                    col,
                    FrameLayout.LayoutParams(
                        MATCH_PARENT,
                        MATCH_PARENT,
                        android.view.Gravity.BOTTOM,
                    ),
                )
                setOnClickListener { d.dismiss() }
                setOnApplyWindowInsetsListener { v, i ->
                    val b = Ui.bars(i)
                    v.setPadding(b.left, b.top + 28.dp, b.right, 0)
                    list.setPadding(0, 0, 0, b.bottom + 16.dp)
                    i
                }
            }
        d.setContentView(root)
        d.setOnDismissListener { pool.shutdownNow() }
        d.window!!.apply {
            setBackgroundDrawable(ColorDrawable(0x80000000.toInt()))
            setLayout(MATCH_PARENT, MATCH_PARENT)
            Ui.edgeToEdge(this)
            setWindowAnimations(android.R.style.Animation_InputMethod)
            if (!p.dark) Pickers.lightBars(this, true)
        }
        d.show()
    }

    /** After the apps: icons that open something of the launcher itself. */
    private fun own(d: Dialog) =
        Rows(listOf(0), { FrameLayout(act).apply { setPadding(16.dp, 8.dp, 16.dp, 0) } }) { v, _ ->
            v as FrameLayout
            v.layoutParams = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            v.removeAllViews()
            v.addView(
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
                    .apply {
                        foreground = background
                        background = ui.round(p.card, 24f.dp)
                        clipToOutline = true
                    }
            )
        }

    private fun header(g: Group, open: Boolean, tap: () -> Unit) =
        ui.row(
                g.name,
                counted(R.plurals.widgets, g.widgets.size),
                ui.pic(R.drawable.s_open, p.soft).apply {
                    layoutParams = LinearLayout.LayoutParams(22.dp, 22.dp)
                    rotation = if (open) 180f else 0f
                },
                tap,
            )
            .apply {
                minimumHeight = 72.dp
                val im = ImageView(act)
                addView(im, 0, LinearLayout.LayoutParams(42.dp, 42.dp).apply { marginEnd = 16.dp })
                later({
                    try {
                        pm.getApplicationIcon(g.pkg)
                    } catch (_: Exception) {
                        null
                    }
                }) {
                    im.setImageDrawable(it)
                }
            }

    /** Two narrow ones share a line; a wide one has it alone. */
    private fun lines(l: List<AppWidgetProviderInfo>): List<Line> {
        val (narrow, wide) = l.partition { act.home.widgetSize(it).first <= 4 }
        val all = narrow.chunked(2) + wide.map { listOf(it) }
        return all.mapIndexed { n, x -> Line(x, n == all.size - 1) }
    }

    private fun tiles(l: List<AppWidgetProviderInfo>, d: Dialog) =
        LinearLayout(act).apply {
            for (x in l) {
                val v = made.getOrPut(x) { tile(x) }
                (v.parent as? android.view.ViewGroup)?.removeView(v)
                v.setOnClickListener {
                    d.dismiss()
                    add(x)
                }
                addView(
                    v,
                    LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply {
                        setMargins(4.dp, 4.dp, 4.dp, 4.dp)
                    },
                )
            }
        }

    /** A widget as it will look, over its name and size. */
    private fun tile(x: AppWidgetProviderInfo): View {
        val (w, h) = act.home.widgetSize(x)
        val page = act.home.page(act.home.desk.current)
        val spot =
            FrameLayout(act).apply {
                // Many widgets are made of light text alone, for a wallpaper behind them.
                background = ui.round(Accent.mix(p.accent, 0xFF5F6B7A.toInt(), .6f), 18f.dp)
                clipToOutline = true
                minimumHeight = 120.dp
                setPadding(10.dp, 12.dp, 10.dp, 12.dp)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        fun put(v: View) {
            spot.removeAllViews()
            spot.addView(
                v,
                FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, android.view.Gravity.CENTER),
            )
        }
        fun picture() =
            later({
                try {
                    x.loadPreviewImage(act, 0)
                } catch (_: Throwable) {
                    null
                }
                    ?: try {
                        x.loadIcon(act, 0)
                    } catch (_: Throwable) {
                        null
                    }
            }) {
                put(
                    ImageView(act).apply {
                        adjustViewBounds = true
                        maxHeight = 150.dp
                        setImageDrawable(it)
                    }
                )
            }
        fun live(r: android.widget.RemoteViews) {
            val v = SampleWidget(act)
            v.setAppWidget(-1, x)
            v.updateAppWidget(r)
            if (v.failed) picture()
            else put(Shrunk(act, v, (w * page.cellW).toInt(), (h * page.cellH).toInt(), 170.dp))
        }
        later({ sample(x) }) { if (it != null) live(it) else picture() }
        return ui.column().apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            background = ui.press(20f.dp)
            setPadding(4.dp, 4.dp, 4.dp, 10.dp)
            isFocusable = true
            addView(spot, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            addView(
                ui.text(x.loadLabel(pm), 14f).apply {
                    typeface = Type.of(act, 500)
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, 10.dp, 0, 0)
                }
            )
            addView(
                ui.text("${w / 2} × ${h / 2}", 12.5f, p.soft).apply {
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                }
            )
        }
    }

    /** What a widget says it looks like: what its app drew for this phone, or else its layout. */
    private fun sample(x: AppWidgetProviderInfo): android.widget.RemoteViews? {
        if (android.os.Build.VERSION.SDK_INT >= 35)
            try {
                val home = AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN
                act.widgets.getWidgetPreview(x.provider, x.profile, home)?.let {
                    return it
                }
            } catch (_: Exception) {}
        return if (android.os.Build.VERSION.SDK_INT >= 31 && x.previewLayout != 0)
            android.widget.RemoteViews(x.provider.packageName, x.previewLayout)
        else null
    }

    private fun <T> later(get: () -> T, use: (T) -> Unit) {
        if (pool.isShutdown) return
        pool.execute {
            val x = get()
            main.post { if (!pool.isShutdown) use(x) }
        }
    }

    private fun serial(i: AppWidgetProviderInfo) =
        act.getSystemService(android.os.UserManager::class.java).getSerialNumberForUser(i.profile)

    private fun add(x: AppWidgetProviderInfo) {
        val (w, h) = act.home.widgetSize(x)
        val i =
            Item(
                kind = Kind.WIDGET,
                target = x.provider.flattenToString(),
                user = serial(x),
                w = w,
                h = h,
                title = x.loadLabel(act.packageManager),
            )
        if (picked != null) {
            picked.invoke(i)
            return
        }
        Store.placeAnywhere(i, act.home.desk.current)
        act.home.sync()
        act.home.desk.goTo(i.screen)
        act.setUp(i)
    }

    companion object {
        private fun shows(i: AppWidgetProviderInfo) =
            i.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_HIDE_FROM_PICKER == 0

        /** An app's widgets. */
        fun of(act: HomeActivity, app: AppInfo): List<AppWidgetProviderInfo> =
            try {
                act.widgets
                    .getInstalledProvidersForPackage(app.cn.packageName, app.user)
                    .filter(::shows)
            } catch (_: Exception) {
                emptyList()
            }
    }
}

/** A widget that is only looked at, before it is added. */
@SuppressLint("ViewConstructor")
private class SampleWidget(c: android.content.Context) : WidgetView(c) {
    var failed = false
        private set

    override fun getErrorView(): View {
        failed = true
        return View(context)
    }
}

/** Something at its real size, [w] by [h], made small enough for its place. It takes no touches. */
@SuppressLint("ViewConstructor")
private class Shrunk(
    c: android.content.Context,
    private val v: View,
    private val w: Int,
    private val h: Int,
    private val high: Int,
) : android.view.ViewGroup(c) {
    private var k = 1f

    init {
        addView(v)
    }

    override fun onMeasure(ws: Int, hs: Int) {
        val room = MeasureSpec.getSize(ws)
        v.measure(
            MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
        )
        k = minOf(1f, room / w.toFloat(), high / h.toFloat())
        setMeasuredDimension(room, (h * k).roundToInt())
    }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        v.pivotX = 0f
        v.pivotY = 0f
        v.scaleX = k
        v.scaleY = k
        val x = ((r - l - w * k) / 2).roundToInt()
        v.layout(x, 0, x + w, h)
    }

    override fun onInterceptTouchEvent(e: MotionEvent) = true

    @SuppressLint("ClickableViewAccessibility") override fun onTouchEvent(e: MotionEvent) = false
}

class WidgetHost(c: android.content.Context, id: Int) : android.appwidget.AppWidgetHost(c, id) {
    override fun onCreateView(c: android.content.Context, id: Int, info: AppWidgetProviderInfo?) =
        WidgetView(c)
}

/**
 * A widget: it tells its app how big it really is, and gives it round corners when the app didn't.
 */
open class WidgetView(c: android.content.Context) : android.appwidget.AppWidgetHostView(c) {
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
    /** 1 left, 2 top, 4 right, 8 bottom; 16 the widget itself, 32 a swipe between a stack's. */
    private var grab = 0
    private var speed: VelocityTracker? = null
    /** Held in its middle, it is carried away. */
    private val hold = Runnable { if (grab == 16) lift() }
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
        (v as? StackView)?.onTurn = { if (grab == 0) tools() }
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

    private fun lift() {
        grab = 0
        removeCallbacks(hold)
        Motion.buzz(this)
        home.drag.ready(v, x0, y0)
        home.carry()
        home.endResize()
    }

    /** Where the screen's edge is a handle, a pull there isn't the back gesture. */
    private fun keepHandles() {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        val r = rect()
        val q = 32.dp
        systemGestureExclusionRects =
            listOf(r.left, r.right).map { x ->
                android.graphics.Rect(
                    x.toInt() - q,
                    r.centerY().toInt() - q,
                    x.toInt() + q,
                    r.centerY().toInt() + q,
                )
            }
    }

    private fun toRest() {
        left.set(shown)
        settle.start(0f, 1f)
    }

    private fun tools() {
        val old = bar
        val l = ArrayList<View>()
        val stack = v as? StackView
        val one = stack?.shown ?: i
        if (home.act.canReconfigure(one))
            l +=
                ui.tool(R.drawable.s_tune, words(R.string.options)) {
                    home.endResize()
                    home.act.reconfigure(one)
                }
        if (stack != null) {
            l +=
                ui.tool(R.drawable.s_add, words(R.string.add_widget)) {
                    home.endResize()
                    WidgetPicker(home.act, words(R.string.which_widget)) { n ->
                            Stacks.add(i, n)
                            home.act.setUp(n)
                        }
                        .show()
                }
            l +=
                ui.tool(R.drawable.s_up, words(R.string.unstack)) {
                    home.endResize()
                    Stacks.takeOut(one, i)
                    home.sync()
                    home.desk.goTo(one.screen)
                }
            fun shift(by: Int) {
                Stacks.shift(one, i, by)
                stack.sync()
                stack.showDots()
                tools()
            }
            if (stack.canGo(false))
                l += ui.tool(R.drawable.s_left, words(R.string.move_earlier)) { shift(-1) }
            if (stack.canGo(true))
                l += ui.tool(R.drawable.s_right, words(R.string.move_later)) { shift(1) }
        }
        if (home.overlaps(i)) {
            l += ui.tool(R.drawable.s_front, words(R.string.bring_forward)) { home.layer(i, true) }
            l += ui.tool(R.drawable.s_behind, words(R.string.send_behind)) { home.layer(i, false) }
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
                home.remove(one)
            }
        l += ui.tool(R.drawable.s_check, words(R.string.done), ui.p.accentText) { home.endResize() }
        val room = home.width - home.bars.left - home.bars.right - 24.dp
        bar =
            ui.tools(l, room, 72.dp).also { b ->
                addView(b, LayoutParams(minOf(room, b.minimumWidth), WRAP_CONTENT))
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
        keepHandles()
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
            // Whole, also where the widget reaches the edge of the screen.
            val x = p.first.coerceIn(w + 2.dp, width - w - 2.dp)
            pen.color = Color.argb(a / 4, 0, 0, 0)
            c.drawRoundRect(
                x - w - 1.dp,
                p.second - h - 1.dp,
                x + w + 1.dp,
                p.second + h + 1.dp,
                thick + 1.dp,
                thick + 1.dp,
                pen,
            )
            pen.color = if (held) ui.p.accent else Color.argb(a, 255, 255, 255)
            c.drawRoundRect(x - w, p.second - h, x + w, p.second + h, thick, thick, pen)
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
                    if (r.contains(e.x, e.y)) {
                        grab = 16
                        postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                        speed?.recycle()
                        speed = VelocityTracker.obtain().also { it.addMovement(e) }
                    } else {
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
            MotionEvent.ACTION_MOVE -> {
                val stack = v as? StackView
                if (grab == 32) {
                    speed?.addMovement(e)
                    stack?.pager?.drag(e.x - x0)
                } else if (grab == 16) {
                    speed?.addMovement(e)
                    val dx = e.x - x0
                    if (kotlin.math.hypot(dx, e.y - y0) > 8.dp) {
                        // A stack still turns to its other widgets.
                        if (stack != null && stack.pager.count > 1 && abs(dx) > abs(e.y - y0)) {
                            grab = 32
                            removeCallbacks(hold)
                            x0 += if (dx > 0) 8.dp else -8.dp
                            stack.pager.grab()
                            stack.showDots()
                        } else lift()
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
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(hold)
                if (grab == 32) {
                    grab = 0
                    speed?.computeCurrentVelocity(1000)
                    (v as StackView)
                        .pager
                        .release(
                            if (e.actionMasked == MotionEvent.ACTION_UP) speed?.xVelocity ?: 0f
                            else 0f
                        )
                } else if (grab == 16) {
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
        removeCallbacks(hold)
        (v as? StackView)?.onTurn = null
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
