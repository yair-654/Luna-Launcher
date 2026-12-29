package io.github.yair654.launcher

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.AdapterView
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * The home screen with its pages, dock and everything that opens above them. All touches go through
 * here first, so this is the one place that decides between taps, page swipes, the drawer, pinches
 * and dragging.
 */
class HomeView(val act: HomeActivity) : FrameLayout(act) {
    val desk = Pager(act)
    val dock = Pager(act)
    private val dotsView = Indicator(act, desk)
    private val pill = pill()
    val glass = Glass(act) { listOf(desk, dock, dotsView, pill) }
    val drawer = Drawer(this)
    val drag = Drag(this)
    var folder: FolderPanel? = null
        private set

    /** A widget that a swipe opened. */
    var popup: WidgetPopup? = null
        private set

    /** A folder that is still closing. */
    private var leaving: FolderPanel? = null

    var menu: ItemMenu? = null
        private set

    /** Several things being chosen, to move them together. */
    var several: Several? = null
        private set

    private var frame: ResizeFrame? = null
    private var bar: View? = null
    private var undo: View? = null
    var hiddenList: android.app.Dialog? = null
    var managing = false
        private set

    var bars = Ui.Companion.Bars(0, 0, 0, 0, 0)
        private set

    /** Views by item. They are kept, because recreating widgets is slow. */
    private val views = HashMap<Long, View>()
    private val wall = WallpaperManager.getInstance(act)
    private val shade = Paint()

    val dockOn
        get() = Prefs.dock.value && !Prefs.dockHidden.value

    val dockHeight
        get() =
            if (!dockOn) 0
            else
                Look.dock().let {
                    it.icon +
                        (if (it.label)
                            (it.sp * resources.displayMetrics.scaledDensity * 1.35f).toInt() + 5.dp
                        else 0)
                } + Prefs.dockPadV.value.dp * 2 + Prefs.dockBottom.value.dp

    /** Room for a search bar under the dock, or over it. */
    private val under0
        get() = if (Prefs.homeSearch.value == "below") 60.dp else 0

    private val over0
        get() = if (Prefs.homeSearch.value == "above") 60.dp else 0

    /** Where the dock ends, counted from the bottom of the screen. */
    private val foot
        get() = bars.foot + under0

    val dockTop
        get() = height - dockHeight - foot

    private val dotsHeight
        get() = if (Prefs.indicator.value == "none") 0 else 18.dp

    init {
        clipChildren = false
        setWillNotDraw(false)
        // Never mirror the home screen in RTL. Positions are the user's own.
        layoutDirection = LAYOUT_DIRECTION_LTR
        addView(desk, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        addView(dotsView)
        addView(dock)
        addView(pill)
        addView(drawer, LayoutParams(MATCH_PARENT, MATCH_PARENT))
        desk.onMove = { p ->
            dotsView.invalidate()
            if (Prefs.wallpaperScroll.value && windowToken != null) offsetWallpaper(p)
        }
        desk.onSettle = { announce() }
        dock.onMove = { invalidate() }
        setOnApplyWindowInsetsListener { _, i ->
            bars = Ui.bars(i)
            arrange()
            drawer.inset()
            folder?.inset()
            popup?.inset()
            i
        }
        restyle()
    }

    /** The search bar on the home screen: it opens the drawer, ready to type in. */
    private fun pill() =
        LinearLayout(act).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(18.dp, 0, 18.dp, 0)
            isClickable = true
            isFocusable = true
            contentDescription = words(R.string.search_apps)
            layoutDirection = Words.direction
            setOnClickListener { drawer.search() }
        }

    private fun dressPill() {
        val ui = Ui(act)
        val p = ui.p
        pill.removeAllViews()
        pill.background = ui.round(p.card and 0xFFFFFF or (0xEB shl 24), 24f.dp)
        pill.foreground = ui.press(24f.dp)
        pill.addView(ui.pic(R.drawable.s_search, p.soft), LinearLayout.LayoutParams(22.dp, 22.dp))
        pill.addView(
            ui.text(words(R.string.search), 16f, p.soft).apply { setPadding(14.dp, 0, 0, 0) }
        )
    }

    private fun offsetWallpaper(p: Float) =
        try {
            wall.setWallpaperOffsetSteps(if (desk.seen > 1) 1f / (desk.seen - 1) else 0f, 0f)
            wall.setWallpaperOffsets(
                windowToken,
                if (desk.seen > 1) (p / (desk.seen - 1)).coerceIn(0f, 1f) else .5f,
                .5f,
            )
        } catch (_: Exception) {}

    private fun announce() {
        if (desk.seen > 1)
            desk.getChildAt(desk.current)?.contentDescription =
                words(R.string.page_of, desk.spotOf(desk.current) + 1, desk.seen)
    }

    // Building the pages

    /** Reads every setting again: after a change in settings, or of the phone's own look. */
    fun restyle() {
        Store.refit()
        desk.effect = Prefs.deskEffect.value
        desk.loop = Prefs.deskInfinite.value
        dock.effect = "none"
        dock.loop = Prefs.dockInfinite.value
        dressPill()
        arrange()
        sync()
        drawer.restyle()
        folder?.let { closeFolder(false) }
        closePopup(false)
        invalidate()
    }

    private fun arrange() {
        val h = dockHeight
        dock.visibility = if (managing) INVISIBLE else if (dockOn) VISIBLE else GONE
        dock.layoutParams = LayoutParams(MATCH_PARENT, h + foot, Gravity.BOTTOM)
        dotsView.layoutParams =
            LayoutParams(MATCH_PARENT, dotsHeight, Gravity.BOTTOM).apply {
                bottomMargin = h + foot + over0
            }
        pill.visibility = if (Prefs.homeSearch.value == "none" || managing) GONE else VISIBLE
        pill.layoutParams =
            LayoutParams(MATCH_PARENT, 48.dp, Gravity.BOTTOM).apply {
                setMargins(
                    bars.left + 20.dp,
                    0,
                    bars.right + 20.dp,
                    if (under0 > 0) bars.foot + 8.dp else h + foot + 6.dp,
                )
            }
        for (i in 0 until desk.count) (desk.getChildAt(i) as Page).apply {
            cols = Prefs.deskCols.value
            rows = Prefs.deskRows.value
            padL = bars.left + Prefs.padSide.value.dp
            padR = bars.right + Prefs.padSide.value.dp
            padT = bars.top + Prefs.padTop.value.dp
            padB = foot + h + over0 + dotsHeight + Prefs.padBottom.value.dp
            requestLayout()
        }
        for (i in 0 until dock.count) (dock.getChildAt(i) as Page).apply {
            cols = Prefs.dockCols.value
            rows = 1
            val inset = if (Prefs.dockStyle.value == "panel") 10 else 0
            padL = bars.left + (Prefs.dockPadSide.value + inset).dp
            padR = bars.right + (Prefs.dockPadSide.value + inset).dp
            padT = Prefs.dockPadV.value.dp
            padB = foot + Prefs.dockBottom.value.dp + Prefs.dockPadV.value.dp
            requestLayout()
        }
        bar?.setPadding(12.dp, 0, 12.dp, bars.foot + 10.dp)
        invalidate()
    }

    /** Updates the views from [Store]. Cheap to call. */
    fun sync() {
        val firstTime = desk.count == 0
        fun fit(p: Pager, n: Int, container: Long) {
            while (p.count > n) p.removeViewAt(p.count - 1)
            while (p.count < n) p.addView(Page(act, container, p.count))
        }
        fit(desk, Prefs.pages.value, Item.DESK)
        fit(dock, Prefs.dockPages.value, Item.DOCK)
        arrange()
        hidePages()
        val here = Store.items.filter { it.container == Item.DESK || it.container == Item.DOCK }
        // Compare the item and not just its id. A restored layout reuses the same ids.
        val now = here.associateBy { it.id }
        views
            .filter { (id, v) -> now[id] !== v.tag }
            .keys
            .toList()
            .forEach { id -> views.remove(id)?.let { (it.parent as? ViewGroup)?.removeView(it) } }
        val deskLook = Look.desk()
        val dockLook = Look.dock()
        for (i in here) {
            val pager = if (i.container == Item.DESK) desk else dock
            val page = pager.getChildAt(i.screen.coerceIn(0, pager.count - 1)) as Page
            val v =
                views.getOrPut(i.id) {
                    if (i.kind == Kind.WIDGET) act.widgetView(i)
                    else if (i.kind == Kind.STACK) StackView(act, i)
                    else IconView(act).apply { setOnClickListener { tap(this) } }
                }
            v.tag = i
            if (v.parent !== page) {
                (v.parent as? ViewGroup)?.removeView(v)
                page.addView(v)
            }
            if (v is StackView) v.sync()
            if (v is IconView) v.bind(i, if (i.container == Item.DESK) deskLook else dockLook)
            v.visibility = if (drag.lifted === i || i in drag.along) INVISIBLE else VISIBLE
        }
        for (p in listOf(desk, dock)) for (n in 0 until p.count) (p.getChildAt(n) as Page).let {
            it.stack()
            it.requestLayout()
        }
        if (firstTime) desk.jump(Prefs.defaultPage.value)
        else if (desk.pos > desk.seen - 1 && !desk.moving) desk.jump(desk.count - 1)
        dotsView.invalidate()
        invalidate()
        folder?.refresh()
    }

    /**
     * Pages that aren't for now are skipped. Not while pages are edited or something is moved, and
     * the page in view stays with [stay].
     */
    fun hidePages(stay: Boolean = false) {
        if (drag.active) return
        val off = if (managing) emptySet() else PagesByTime.hidden()
        desk.hidden = if (stay) off - desk.current else off
        dotsView.invalidate()
    }

    fun redot() {
        views.values.forEach { (it as? IconView)?.redot() }
        drawer.redot()
        folder?.redot()
    }

    fun viewOf(i: Item): View? = views[i.id]

    /** A widget whose number changed needs a new view. */
    fun renew(i: Item) {
        (views[i.container] as? StackView)?.renew(i)
        views.remove(i.id)?.let { (it.parent as? ViewGroup)?.removeView(it) }
        sync()
    }

    fun page(n: Int) = desk.getChildAt(n) as Page

    /** Whether something else on its page lies over or under it. */
    fun overlaps(i: Item) = Store.on(i.container, i.screen).any { it !== i && it.box.hits(i.box) }

    /** Over everything it touches on its page, or under it. */
    fun layer(i: Item, front: Boolean) {
        val others = Store.on(i.container, i.screen).filter { it !== i }
        i.rank =
            if (others.isEmpty()) 0
            else if (front) others.maxOf { it.rank } + 1 else others.minOf { it.rank } - 1
        Store.save(i)
        (views[i.id]?.parent as? Page)?.let {
            it.stack()
            it.invalidate()
        }
    }

    /** The size a widget starts at, in half cells: whole cells enough for what it says it needs. */
    fun widgetSize(w: AppWidgetProviderInfo): Pair<Int, Int> {
        val p = page(desk.current)
        val c = Prefs.deskCols.value
        val r = Prefs.deskRows.value
        val cw = (p.cellW * 2).takeIf { it > 0 } ?: 72f.dp
        val ch = (p.cellH * 2).takeIf { it > 0 } ?: 90f.dp
        return ceil((w.minWidth / cw).toDouble()).toInt().coerceIn(1, c) * 2 to
            ceil((w.minHeight / ch).toDouble()).toInt().coerceIn(1, r) * 2
    }

    // Drawing

    override fun onDraw(c: Canvas) {
        if (Prefs.topShade.value) {
            shade.shader =
                LinearGradient(0f, 0f, 0f, bars.top * 1.6f, 0x66000000, 0, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, width.toFloat(), bars.top * 1.6f, shade)
            shade.shader = null
        }
        if (dockOn && !managing)
            dockBack(
                c,
                shade,
                width.toFloat(),
                height.toFloat(),
                dockTop.toFloat(),
                bars.left.toFloat(),
                bars.right.toFloat(),
                foot.toFloat(),
                dock.alpha,
            )
    }

    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c)
        drag.draw(c)
    }

    fun behind(open: Float) {
        for (v in listOf(desk, dock, dotsView, pill)) {
            v.alpha = 1 - open
        }
        if (!managing) {
            val s = 1 - open * .06f
            desk.scaleX = s
            desk.scaleY = s
        }
        invalidate()
    }

    fun recede(k: Float) {
        if (managing || drawer.open > 0f) return
        val s = 1 - k * .035f
        desk.pivotX = desk.width / 2f
        desk.pivotY = desk.height / 2f
        desk.scaleX = s
        desk.scaleY = s
    }

    // Touch

    private enum class Mode {
        NONE,
        PAGE,
        STACK,
        DOCK,
        DRAWER,
        FINGERS,
        CARRY,
        DONE,
    }

    private var mode = Mode.NONE
    private val slop = ViewConfiguration.get(act).scaledTouchSlop
    private var x0 = 0f
    private var y0 = 0f
    private var speed: VelocityTracker? = null
    private var under: View? = null
    private var childTook = false
    private var slid = false
    private var scrolls = false
    private var lastTap = 0L
    private var lastX = 0f
    private var lastY = 0f
    private var second = false
    private var span0 = 1f
    private var angle0 = 0f
    private var mid0 = 0f
    private val hold = Runnable { held() }

    override fun requestDisallowInterceptTouchEvent(no: Boolean) {
        childTook = no
        if (no) removeCallbacks(hold)
        super.requestDisallowInterceptTouchEvent(no)
    }

    private val plainHome
        get() =
            folder == null &&
                popup == null &&
                menu == null &&
                frame == null &&
                several == null &&
                !drawer.over &&
                !managing

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            mode = Mode.NONE
            childTook = false
            slid = false
            x0 = e.x
            y0 = e.y
            speed?.recycle()
            speed = VelocityTracker.obtain()
            // An app that waits to see whether a second tap follows: it does, so it stays closed.
            removeCallbacks(waiting)
            under = find(e.x, e.y)
            val w = (under as? StackView)?.shownView ?: under
            scrolls = w is AppWidgetHostView && hasList(w)
            second =
                SystemClock.uptimeMillis() - lastTap < 300 &&
                    hypot(e.x - lastX, e.y - lastY) < 60.dp
            removeCallbacks(hold)
            if (!managing) postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
            // A page caught while it is still moving stays under the finger.
            if (plainHome && desk.moving && y0 < dockTop) {
                mode = Mode.PAGE
                desk.grab()
                removeCallbacks(hold)
                speed!!.addMovement(e)
                return true
            }
        }
        // On a slow phone a quick swipe may arrive as just a down and an up.
        if (
            e.actionMasked == MotionEvent.ACTION_UP &&
                mode == Mode.NONE &&
                hypot(e.x - x0, e.y - y0) > slop
        ) {
            val m = MotionEvent.obtain(e)
            m.action = MotionEvent.ACTION_MOVE
            dispatchTouchEvent(m)
            m.recycle()
        }
        speed?.addMovement(e)
        // The second finger always lands a bit later. Undo what the first one already started.
        if (
            e.actionMasked == MotionEvent.ACTION_POINTER_DOWN &&
                e.pointerCount == 2 &&
                mode in setOf(Mode.PAGE, Mode.STACK, Mode.DOCK, Mode.DRAWER) &&
                !managing &&
                e.eventTime - e.downTime < 250
        ) {
            when (mode) {
                Mode.PAGE -> desk.release(0f)
                Mode.STACK -> (under as StackView).pager.release(0f)
                Mode.DOCK -> dock.release(0f)
                else -> drawer.jump(false)
            }
            fingers(e)
            return true
        }
        if (mode == Mode.NONE) {
            decide(e)
            // Only apps and folders can be chosen, so nothing else is pressed meanwhile.
            if (mode == Mode.NONE && several != null && under !is IconView && y0 < several!!.top) {
                removeCallbacks(hold)
                return true
            }
            // Items can't be pressed while editing pages. A tap leaves that mode.
            if (mode == Mode.NONE && managing && y0 < (bar?.top ?: height)) {
                removeCallbacks(hold)
                if (e.actionMasked == MotionEvent.ACTION_UP && hypot(e.x - x0, e.y - y0) < slop)
                    manage(false)
                return true
            }
            if (mode == Mode.NONE) {
                super.dispatchTouchEvent(e)
                if (
                    e.actionMasked == MotionEvent.ACTION_UP ||
                        e.actionMasked == MotionEvent.ACTION_CANCEL
                )
                    removeCallbacks(hold)
                return true
            }
            // We take over the touch, so cancel the press on the child.
            removeCallbacks(hold)
            cancelChildren(e)
        }
        follow(e)
        return true
    }

    private fun cancelChildren(e: MotionEvent) {
        val c = MotionEvent.obtain(e)
        c.action = MotionEvent.ACTION_CANCEL
        super.dispatchTouchEvent(c)
        c.recycle()
    }

    private fun decide(e: MotionEvent) {
        val dx = e.x - x0
        val dy = e.y - y0
        when (e.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN ->
                if (plainHome && e.pointerCount == 2 && !childTook) fingers(e)
                else removeCallbacks(hold)
            MotionEvent.ACTION_MOVE -> {
                if (hypot(dx, dy) > slop) {
                    removeCallbacks(hold)
                    // Once it moved it isn't a tap, so a slanted swipe never opens an app.
                    if (plainHome && under is IconView && !slid) {
                        slid = true
                        cancelChildren(e)
                    }
                }
                if ((managing || several != null && abs(dx) > abs(dy)) && abs(dx) > slop) {
                    mode = Mode.PAGE
                    desk.grab()
                    x0 += if (dx > 0) slop else -slop
                    return
                }
                if (!plainHome || childTook) return
                if (abs(dx) > slop && abs(dx) > abs(dy)) {
                    val inDock = dockOn && y0 > dockTop && dock.count > 1
                    val inStack = (under as? StackView)?.canGo(dx < 0) == true
                    mode = if (inDock) Mode.DOCK else if (inStack) Mode.STACK else Mode.PAGE
                    pagerOf(mode).grab()
                    // Subtract only the touch slop. A quick flick has already moved far by its
                    // first event.
                    x0 += if (dx > 0) slop else -slop
                } else if (abs(dy) > slop && abs(dy) >= abs(dx) && !scrolls) vertical(dy < 0, e)
            }
            MotionEvent.ACTION_UP ->
                if (
                    plainHome &&
                        (under == null || under is IconView && tapsCount) &&
                        hypot(dx, dy) < slop &&
                        e.eventTime - e.downTime < 250
                ) {
                    if (second) {
                        lastTap = 0
                        // On an app, the second tap is the gesture's and not the app's.
                        if (under != null) mode = Mode.DONE
                        Prefs.gesture("double")
                            .takeIf { it.isNotEmpty() }
                            ?.let { act.perform(it, null) }
                    } else {
                        lastTap = SystemClock.uptimeMillis()
                        lastX = e.x
                        lastY = e.y
                        if (windowToken != null && under == null)
                            try {
                                wall.sendWallpaperCommand(
                                    windowToken,
                                    WallpaperManager.COMMAND_TAP,
                                    e.x.toInt(),
                                    e.y.toInt(),
                                    0,
                                    null,
                                )
                            } catch (_: Exception) {}
                    }
                }
        }
    }

    private fun pagerOf(m: Mode) =
        when (m) {
            Mode.DOCK -> dock
            Mode.STACK -> (under as StackView).pager
            else -> desk
        }

    private fun fingers(e: MotionEvent) {
        mode = Mode.FINGERS
        span0 = span(e).coerceAtLeast(1f)
        angle0 = angle(e)
        mid0 = (e.getY(0) + e.getY(1)) / 2
    }

    /** Whether a tap on an app may be the first half of a double tap. */
    private val tapsCount
        get() =
            Prefs.tapApps.value &&
                listOf("double", "dup", "ddown").any { Prefs.gesture(it).isNotEmpty() }

    private fun vertical(up: Boolean, e: MotionEvent) {
        val icon = (under as? IconView)?.takeIf { onPicture(it) }
        if (icon?.item != null && act.swipe(icon.item!!, up, icon)) {
            mode = Mode.DONE
            return
        }
        val after = if (second) Prefs.gesture(if (up) "dup" else "ddown") else ""
        val what = after.ifEmpty { Prefs.gesture(if (up) "up" else "down") }
        if (up && what == "drawer") {
            mode = Mode.DRAWER
            y0 -= slop
            drawer.grab()
            return
        }
        mode = Mode.DONE
        if (what.isNotEmpty()) act.perform(what, null)
    }

    /**
     * Whether the touch started on the icon itself. In the empty space around it, a swipe belongs
     * to the home screen.
     */
    private fun onPicture(v: IconView): Boolean {
        val at = IntArray(2)
        val me = IntArray(2)
        v.getLocationInWindow(at)
        getLocationInWindow(me)
        return v.iconRect()
            .apply {
                offset((at[0] - me[0]).toFloat(), (at[1] - me[1]).toFloat())
                inset(-3f.dp, -3f.dp)
            }
            .contains(x0, y0)
    }

    private fun span(e: MotionEvent) = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))

    private fun angle(e: MotionEvent) =
        (atan2(e.getY(1) - e.getY(0), e.getX(1) - e.getX(0)) * 180 / PI).toFloat()

    private fun follow(e: MotionEvent) {
        val end =
            e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL
        val lost = e.actionMasked == MotionEvent.ACTION_CANCEL
        fun v(): VelocityTracker = speed!!.also { it.computeCurrentVelocity(1000, 8000f.dp) }
        when (mode) {
            Mode.PAGE,
            Mode.STACK,
            Mode.DOCK -> {
                val p = pagerOf(mode)
                val k = if (managing) MANAGE else 1f
                if (!lost && (end || e.actionMasked == MotionEvent.ACTION_MOVE))
                    p.drag((e.x - x0) / k)
                // At its last widget too, where it is the page that moves.
                if (!managing) (under as? StackView)?.showDots()
                if (end) p.release(if (lost) 0f else v().xVelocity / k)
            }
            Mode.DRAWER -> {
                if (!lost) drawer.pull((y0 - e.y) / (height * .62f))
                if (end) drawer.release(if (lost) 0f else v().yVelocity)
            }
            Mode.FINGERS ->
                if (e.pointerCount >= 2 && e.actionMasked == MotionEvent.ACTION_MOVE) {
                    val k = span(e) / span0
                    var turn = angle(e) - angle0
                    if (turn > 180) turn -= 360
                    if (turn < -180) turn += 360
                    val dy = (e.getY(0) + e.getY(1)) / 2 - mid0
                    val g =
                        when {
                            k < .75f -> "in"
                            k > 1.35f -> "out"
                            turn > 25 -> "cw"
                            turn < -25 -> "ccw"
                            dy < -50.dp -> "up2"
                            dy > 50.dp -> "down2"
                            else -> null
                        }
                    if (g != null) {
                        mode = Mode.DONE
                        Prefs.gesture(g).takeIf { it.isNotEmpty() }?.let { act.perform(it, null) }
                    }
                }
            Mode.CARRY ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_MOVE -> drag.move(e.x, e.y)
                    MotionEvent.ACTION_UP -> {
                        drag.move(e.x, e.y)
                        drag.drop()
                    }
                    MotionEvent.ACTION_CANCEL -> drag.cancel()
                    else -> {}
                }
            else -> {}
        }
        if (end) mode = Mode.DONE
    }

    private fun held() {
        if (mode != Mode.NONE || childTook || menu != null || managing || frame != null) return
        several?.let {
            val v = under as? IconView ?: return
            cancelPress()
            Motion.buzz(this)
            if (v.item !in it.chosen) it.toggle(v.item!!)
            mode = Mode.CARRY
            drag.ready(v, x0, y0)
            return
        }
        if (popup != null) {
            if (popup!!.held()) {
                Motion.buzz(this)
                mode = Mode.DONE
                cancelPress()
            }
            return
        }
        val v = under
        // What has text, like a folder's name, takes a long press itself.
        if (v == null && (folder != null || drawer.over)) return
        cancelPress()
        when {
            v is IconView -> {
                Motion.buzz(this)
                mode = Mode.CARRY
                drag.ready(v, x0, y0)
                menu = ItemMenu(this, v).also { it.show() }
            }
            v != null -> {
                Motion.buzz(this)
                mode = Mode.CARRY
                drag.ready(v, x0, y0)
            }
            !(pill.visibility == VISIBLE && y0 > pill.top && y0 < pill.bottom) -> {
                Motion.buzz(this)
                mode = Mode.DONE
                manage(true)
            }
        }
    }

    private fun cancelPress() {
        val now = SystemClock.uptimeMillis()
        val c = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, x0, y0, 0)
        super.dispatchTouchEvent(c)
        c.recycle()
    }

    /**
     * For things carried from the widget list or a menu, where the finger went down on another
     * view.
     */
    fun carry() {
        mode = Mode.CARRY
    }

    private fun hasList(g: ViewGroup): Boolean {
        for (i in 0 until g.childCount) {
            val v = g.getChildAt(i)
            if (
                v.visibility == VISIBLE &&
                    (v is AdapterView<*> && v !is android.widget.Spinner ||
                        v is android.widget.ScrollView ||
                        v is ViewGroup && hasList(v))
            )
                return true
        }
        return false
    }

    /** The icon or widget at a point, in whatever is on top there. */
    fun find(x: Float, y: Float): View? {
        val top: View? =
            when {
                menu != null -> null
                popup != null -> return null
                folder != null -> folder
                drawer.over -> drawer
                else -> null
            }
        if (top != null)
            return hit(
                top as ViewGroup,
                x - top.left - top.translationX,
                y - top.top - top.translationY,
            )
        if (menu != null || managing) return null
        if (pill.visibility == VISIBLE && y > pill.top && y < pill.bottom) return null
        if (dockOn && several == null && y > dock.top) return hit(dock, x, y - dock.top)
        return hit(desk, x, y)
    }

    private fun hit(g: ViewGroup, x: Float, y: Float): View? {
        for (i in g.childCount - 1 downTo 0) {
            val v = g.getChildAt(i)
            if (v.visibility != VISIBLE) continue
            val cx = x + g.scrollX - v.left - v.translationX
            val cy = y + g.scrollY - v.top - v.translationY
            if (cx < 0 || cy < 0 || cx >= v.width || cy >= v.height) continue
            if (v is IconView || v.tag is Item) return v
            if (v is ViewGroup)
                hit(v, cx, cy)?.let {
                    return it
                }
        }
        return null
    }

    private var tapped: IconView? = null
    private val waiting = Runnable { tapped?.let { v -> v.item?.let { act.open(it, v) } } }

    private fun tap(v: IconView) {
        several?.let {
            it.toggle(v.item!!)
            return
        }
        tapped = v
        // No double tap from a keyboard or a screen reader.
        if (tapsCount && lastTap > 0 && SystemClock.uptimeMillis() - lastTap < 100)
            postDelayed(waiting, 280)
        else waiting.run()
    }

    // What opens over the home screen

    /** Returns false if nothing was open. */
    fun closeAll(): Boolean {
        val was =
            menu != null ||
                folder != null ||
                popup != null ||
                frame != null ||
                managing ||
                several != null ||
                drawer.open > 0f ||
                drag.active
        if (drag.active) drag.cancel()
        closeMenu()
        endResize()
        endSeveral()
        if (managing) manage(false)
        if (folder != null) closeFolder()
        closePopup()
        drawer.slide(false)
        return was
    }

    /** Back closes one thing at a time, the topmost first. */
    fun closeTop(): Boolean {
        when {
            drag.active -> drag.cancel()
            menu != null -> closeMenu()
            frame != null -> endResize()
            several != null -> endSeveral()
            managing -> manage(false)
            popup != null -> closePopup()
            folder != null -> closeFolder()
            drawer.open > 0f -> if (!drawer.back()) drawer.slide(false)
            else -> return false
        }
        return true
    }

    /** Close and reset everything when leaving the screen. */
    fun settle() {
        closeMenu()
        endResize()
        if (drag.active) drag.cancel()
        endSeveral()
        closePopup(false)
        if (Prefs.drawerCloseOnOpen.value) {
            closeFolder(false)
            drawer.jump(false)
        }
    }

    fun onShown() {
        hidePages()
        redot()
        if (folder == null) for (v in listOf(desk, dock)) v.invalidate()
    }

    /** Closes what needs unlocking. */
    fun lockAway() {
        hiddenList?.dismiss()
        hiddenList = null
        if (folder?.item?.locked == true) closeFolder(false)
    }

    fun goMain() = desk.goTo(Prefs.defaultPage.value.coerceIn(0, (desk.count - 1).coerceAtLeast(0)))

    fun closeMenu() {
        menu?.let {
            it.gone()
            menu = null
        }
    }

    fun openFolder(i: Item, from: View?) =
        act.guarded(i.locked) {
            if (folder != null) return@guarded
            val old = leaving
            leaving = null
            folder =
                if (old?.item === i) old.also { it.open() }
                else {
                    old?.close(false) {}
                    FolderPanel(this, i, from).also {
                        addView(it, LayoutParams(MATCH_PARENT, MATCH_PARENT))
                        it.open()
                    }
                }
        }

    fun closeFolder(slow: Boolean = true) {
        val f = folder ?: return
        folder = null
        leaving = f
        f.close(slow) { if (leaving === f) leaving = null }
    }

    /** A widget over the home screen. The first time, Android may ask about it before. */
    fun popUp(i: Item, from: View?) {
        if (popup != null) return
        if (i.widgetId == 0) {
            act.setUp(i) { popUp(i, null) }
            return
        }
        popup =
            WidgetPopup(this, i, from).also {
                addView(it, LayoutParams(MATCH_PARENT, MATCH_PARENT))
                it.open()
            }
    }

    fun closePopup(slow: Boolean = true) {
        popup?.let {
            popup = null
            it.close(slow)
        }
    }

    fun resize(i: Item) {
        endResize()
        val v = views[i.id] ?: return
        frame =
            ResizeFrame(this, i, v).also { addView(it, LayoutParams(MATCH_PARENT, MATCH_PARENT)) }
    }

    fun endResize() {
        frame?.let {
            frame = null
            it.leave()
        }
    }

    fun choose(first: Item) {
        if (several != null) return
        several = Several(this, first).also { it.show() }
        dim(true)
    }

    fun markChosen() =
        views.values.forEach { v -> (v as? IconView)?.chosen = several?.chosen?.contains(v.item) }

    fun endSeveral() {
        val s = several ?: return
        several = null
        s.leave()
        markChosen()
        dim(false)
    }

    /** The dock and what is around it go away under a bar with buttons. */
    private fun dim(on: Boolean) {
        Motion.run(
            200,
            step = {
                for (v in listOf(dock, dotsView, pill)) v.alpha = if (on) 1 - it else it
                invalidate()
            },
        )
    }

    /** Takes something off the home screen, and offers it back for a few seconds. */
    fun remove(i: Item) = remove(listOf(i))

    fun remove(l: List<Item>) {
        val homes = l.mapNotNull { Store.byId(it.container) }.distinct()
        val all = l.map { it to Store.delete(it) }
        homes.forEach { Store.tidyFolder(it) }
        sync()
        drawer.refresh()
        val only = l.singleOrNull()
        offerBack(
            if (only == null) counted(R.plurals.removed_several, l.size)
            else if (only.isFolder && !only.cover) words(R.string.folder_removed)
            else words(R.string.removed),
            {
                for ((i, gone) in all) {
                    // The folder or stack it was in can be gone too by now.
                    val lost =
                        i.container != Item.DESK &&
                            i.container != Item.DOCK &&
                            i.container != Item.DRAWER &&
                            Store.byId(i.container) == null
                    if (lost) Store.placeAnywhere(i, desk.current)
                    else if (i.container == Item.DESK && !Prefs.overlap.value && !isFree(i))
                        Store.placeAnywhere(i, i.screen)
                    Store.save(*gone.toTypedArray())
                }
                sync()
                drawer.refresh()
            },
        ) {
            act.letGo(all.flatMap { it.second })
        }
    }

    private fun isFree(i: Item) =
        Grid.isFree(
            Store.on(Item.DESK, i.screen).map { it.box },
            i.box,
            Prefs.deskCols.value,
            Prefs.deskRows.value,
        )

    private fun offerBack(s: String, back: () -> Unit, gone: () -> Unit) {
        undo?.let { (it.tag as Runnable).run() }
        val ui = Ui(act, true)
        val v =
            LinearLayout(act).apply {
                layoutDirection = Words.direction
                gravity = Gravity.CENTER_VERTICAL
                background = ui.round(ui.p.card, 26f.dp)
                elevation = 6f.dp
                addView(
                    ui.text(s, 15f, Color.WHITE).apply { setPadding(20.dp, 14.dp, 20.dp, 14.dp) }
                )
            }
        var kept = false
        val end =
            object : Runnable {
                override fun run() {
                    removeCallbacks(this)
                    if (undo === v) undo = null
                    removeView(v)
                    if (!kept) gone()
                }
            }
        v.tag = end
        v.addView(
            ui.text(words(R.string.undo), 15f, ui.p.accentText, true).apply {
                setPadding(20.dp, 14.dp, 20.dp, 14.dp)
                setOnClickListener {
                    kept = true
                    end.run()
                    back()
                }
            }
        )
        undo = v
        addView(
            v,
            LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                .apply { bottomMargin = dockHeight + foot + over0 + 20.dp },
        )
        postDelayed(end, 5000)
    }

    // Managing pages

    fun manage(on: Boolean) {
        if (on == managing || drag.active) return
        if (on) {
            closeMenu()
            closeFolder(false)
            drawer.jump(false)
        }
        managing = on
        hidePages(!on)
        desk.overview = on
        val from = desk.scaleX
        val to = if (on) MANAGE else 1f
        desk.pivotX = width / 2f
        desk.pivotY = height * .12f
        Motion.run(
            240,
            step = {
                val s = from + (to - from) * it
                desk.scaleX = s
                desk.scaleY = s
                val a = if (on) 1 - it else it
                dock.alpha = a
                dotsView.alpha = a
                pill.alpha = a
                invalidate()
            },
        )
        for (i in 0 until desk.count) page(i).let {
            it.lines = on
            it.framed = on
        }
        bar?.let { b ->
            bar = null
            // Fading out, but no longer touchable.
            overlay.add(b)
            b.animate()
                .translationY(b.height.toFloat() + 40.dp)
                .setDuration(Motion.time(180))
                .withEndAction { overlay.remove(b) }
                .start()
        }
        pill.visibility = if (on || Prefs.homeSearch.value == "none") GONE else VISIBLE
        if (!on) {
            dock.visibility = if (dockOn) VISIBLE else GONE
            return
        }
        dock.visibility = INVISIBLE
        bar =
            manageBar().also {
                addView(it, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
                it.setPadding(12.dp, 0, 12.dp, bars.foot + 10.dp)
                it.translationY = 220f.dp
                it.animate()
                    .translationY(0f)
                    .setDuration(Motion.time(240))
                    .setInterpolator(Motion.out)
                    .start()
            }
        announce()
    }

    private fun manageBar(): View {
        val ui = Ui(act, true)
        return ui.column().apply {
            clipChildren = false
            clipToPadding = false
            addView(
                ui.tools(
                    listOf(
                        ui.tool(R.drawable.s_left, words(R.string.move_left)) { movePage(-1) },
                        ui.tool(R.drawable.s_main, words(R.string.set_as_main)) {
                            Prefs.defaultPage.value = desk.current
                            act.say(words(R.string.the_home_button_now))
                        },
                        ui.tool(R.drawable.s_add, words(R.string.add_page)) { addPage() },
                        ui.tool(R.drawable.s_delete, words(R.string.delete)) { removePage() },
                        ui.tool(R.drawable.s_right, words(R.string.move_right)) { movePage(1) },
                    )
                ),
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = 8.dp },
            )
            addView(
                ui.tools(
                    listOf(
                        ui.tool(R.drawable.s_wallpaper, words(R.string.wallpaper)) {
                            act.perform("wallpaper", null)
                        },
                        ui.tool(R.drawable.s_widget, words(R.string.widgets)) {
                            manage(false)
                            WidgetPicker(act).show()
                        },
                        ui.tool(R.drawable.s_settings, words(R.string.settings)) { act.settings() },
                    )
                ),
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
        }
    }

    private fun addPage() {
        if (Prefs.pages.value >= Prefs.pages.max) {
            act.say(words(R.string.thats_as_many_pages))
            return
        }
        val at = desk.current + 1
        Store.items
            .filter { it.container == Item.DESK && it.screen >= at }
            .onEach { it.screen++ }
            .let { Store.save(*it.toTypedArray()) }
        PagesByTime.moved { if (it >= at) it + 1 else it }
        if (Prefs.defaultPage.value >= at) Prefs.defaultPage.value += 1
        Prefs.pages.value += 1
        sync()
        for (i in 0 until desk.count) page(i).let {
            it.lines = true
            it.framed = true
        }
        desk.goTo(at)
    }

    private fun removePage() {
        if (desk.count == 1) {
            act.say(words(R.string.this_is_the_only))
            return
        }
        val n = desk.current
        val on = Store.on(Item.DESK, n)
        val go = {
            val gone = on.flatMap { Store.delete(it) }
            act.letGo(gone)
            Store.items
                .filter { it.container == Item.DESK && it.screen > n }
                .onEach { it.screen-- }
                .let { Store.save(*it.toTypedArray()) }
            PagesByTime.moved { if (it == n) null else if (it > n) it - 1 else it }
            if (Prefs.defaultPage.value >= n && Prefs.defaultPage.value > 0)
                Prefs.defaultPage.value -= 1
            Prefs.pages.value -= 1
            sync()
        }
        if (on.isEmpty()) go()
        else
            Ui(act).ask(
                words(R.string.remove_this_page),
                counted(R.plurals.goes_with_page, on.size),
                words(R.string.remove),
            ) {
                go()
            }
    }

    private fun movePage(by: Int) {
        val a = desk.current
        val b = a + by
        if (b !in 0 until desk.count) return
        val l =
            Store.items
                .filter { it.container == Item.DESK && (it.screen == a || it.screen == b) }
                .onEach { it.screen = if (it.screen == a) b else a }
        Store.save(*l.toTypedArray())
        PagesByTime.moved { if (it == a) b else if (it == b) a else it }
        if (Prefs.defaultPage.value == a) Prefs.defaultPage.value = b
        else if (Prefs.defaultPage.value == b) Prefs.defaultPage.value = a
        sync()
        desk.goTo(b)
    }

    companion object {
        const val MANAGE = .74f

        /** What the dock's icons lie on, from [top] down; [foot] is the room under the dock. */
        fun dockBack(
            c: Canvas,
            pen: Paint,
            w: Float,
            h: Float,
            top: Float,
            left: Float,
            right: Float,
            foot: Float,
            alpha: Float,
        ) {
            if (Prefs.dockStyle.value == "none") return
            pen.isAntiAlias = true
            pen.color = Prefs.dockColor.value
            pen.alpha = (Color.alpha(Prefs.dockColor.value) * alpha).toInt()
            val r = Prefs.dockRadius.value.dp.toFloat()
            if (Prefs.dockStyle.value == "edge")
                c.drawRoundRect(RectF(0f, top, w, h + r), r, r, pen)
            else
                c.drawRoundRect(
                    RectF(
                        left + 10f.dp,
                        top,
                        w - right - 10f.dp,
                        h - foot - Prefs.dockBottom.value.dp.toFloat(),
                    ),
                    r,
                    r,
                    pen,
                )
            pen.alpha = 255
        }
    }
}

@SuppressLint("ViewConstructor")
class Indicator(c: Context, private val desk: Pager) : View(c) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val n = desk.seen
        if (n < 2) return
        val y = height / 2f
        pen.setShadowLayer(2f.dp, 0f, .5f.dp, 0x66000000)
        if (Prefs.indicator.value == "line") {
            val w = (width * .5f).coerceAtMost(220f.dp)
            val x = (width - w) / 2
            val k = w / n
            pen.color = 0x4DFFFFFF
            c.drawRoundRect(x, y - 1.5f.dp, x + w, y + 1.5f.dp, 2f.dp, 2f.dp, pen)
            val p = desk.pos.coerceIn(0f, n - 1f)
            pen.color = Color.WHITE
            c.drawRoundRect(x + p * k, y - 1.5f.dp, x + (p + 1) * k, y + 1.5f.dp, 2f.dp, 2f.dp, pen)
        } else {
            val gap = 14f.dp
            val x = width / 2f - gap * (n - 1) / 2
            for (i in 0 until n) {
                val near = (1 - abs(desk.offset(i))).coerceIn(0f, 1f)
                pen.color = Color.argb((110 + 145 * near).toInt(), 255, 255, 255)
                c.drawCircle(x + i * gap, y, (2.3f + 1.4f * near) * 1f.dp, pen)
            }
        }
    }
}
