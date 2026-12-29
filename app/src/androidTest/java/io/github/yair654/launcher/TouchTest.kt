package io.github.yair654.launcher

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlin.math.cos
import kotlin.math.sin
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Real fingers on the real home screen. Clears what the launcher has on the device. */
@RunWith(AndroidJUnit4::class)
class TouchTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private lateinit var a: HomeActivity
    private val h
        get() = a.home

    private fun onMain(f: () -> Unit) = ins.runOnMainSync(f)

    private fun <T> get(f: () -> T): T {
        var r: T? = null
        onMain { r = f() }
        @Suppress("UNCHECKED_CAST")
        return r as T
    }

    private fun rest(ms: Long = 700) {
        SystemClock.sleep(ms)
        ins.waitForIdleSync()
    }

    /** Waits for something to become so: the test device can be very slow. */
    private fun until(what: String, f: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 15000
        while (SystemClock.uptimeMillis() < end) {
            if (get(f)) return
            SystemClock.sleep(60)
        }
        fail(what)
    }

    @Before
    fun start() {
        onMain { Apps.reload() }
        until("apps") { Apps.ready && Apps.all.size > 5 }
        onMain {
            Prefs.sp.edit().clear().putBoolean("first_run", false).commit()
            Apps.dropCaches()
            Store.replaceAll(emptyList())
        }
        a =
            ins.startActivitySync(
                Intent(ins.targetContext, HomeActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ) as HomeActivity
        until("laid out") { h.width > 0 && h.desk.count > 0 }
        rest()
    }

    @After
    fun end() {
        if (::a.isInitialized) onMain { a.finish() }
        rest(300)
    }

    private fun app(n: Int) =
        Apps.all[n].let {
            Item(kind = Kind.APP, target = it.key.substringBefore('|'), user = it.serial)
        }

    private fun put(vararg i: Item) {
        onMain {
            Store.save(*i)
            h.sync()
        }
        rest()
    }

    private fun send(act: Int, vararg p: Pair<Float, Float>, down: Long, at: Long) {
        val pr =
            Array(p.size) {
                MotionEvent.PointerProperties().apply {
                    id = it
                    toolType = MotionEvent.TOOL_TYPE_FINGER
                }
            }
        val co =
            Array(p.size) {
                MotionEvent.PointerCoords().apply {
                    x = p[it].first
                    y = p[it].second
                    pressure = 1f
                    size = 1f
                }
            }
        val e =
            MotionEvent.obtain(
                down,
                at,
                act,
                p.size,
                pr,
                co,
                0,
                0,
                1f,
                1f,
                0,
                0,
                android.view.InputDevice.SOURCE_TOUCHSCREEN,
                0,
            )
        onMain { h.dispatchTouchEvent(e) }
        e.recycle()
    }

    private fun swipe(
        x: Float,
        y: Float,
        x2: Float,
        y2: Float,
        ms: Long = 160,
        hold: Long = 0,
        steps: Int = 10,
        end: Boolean = true,
    ) {
        val d = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_DOWN, x to y, down = d, at = d)
        if (hold > 0) SystemClock.sleep(hold)
        val s = d + hold
        for (i in 1..steps) {
            val k = i / steps.toFloat()
            send(
                MotionEvent.ACTION_MOVE,
                x + (x2 - x) * k to y + (y2 - y) * k,
                down = d,
                at = s + ms * i / steps,
            )
            if (hold > 0) SystemClock.sleep(ms / steps)
        }
        if (end) send(MotionEvent.ACTION_UP, x2 to y2, down = d, at = s + ms + 1)
    }

    private fun tap(x: Float, y: Float) {
        val d = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_DOWN, x to y, down = d, at = d)
        send(MotionEvent.ACTION_UP, x to y, down = d, at = d + 40)
    }

    private fun mix(p: Pair<Float, Float>, q: Pair<Float, Float>, k: Float) =
        Pair(p.first + (q.first - p.first) * k, p.second + (q.second - p.second) * k)

    private fun two(
        from: Pair<Pair<Float, Float>, Pair<Float, Float>>,
        to: Pair<Pair<Float, Float>, Pair<Float, Float>>,
    ) {
        val d = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_DOWN, from.first, down = d, at = d)
        send(
            MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            from.first,
            from.second,
            down = d,
            at = d + 5,
        )
        for (i in 1..12) send(
            MotionEvent.ACTION_MOVE,
            mix(from.first, to.first, i / 12f),
            mix(from.second, to.second, i / 12f),
            down = d,
            at = d + 5 + i * 12,
        )
        send(
            MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            to.first,
            to.second,
            down = d,
            at = d + 170,
        )
        send(MotionEvent.ACTION_UP, to.first, down = d, at = d + 175)
    }

    private fun mid(i: Item): Pair<Float, Float> = get {
        val v = h.viewOf(i) as IconView
        val at = IntArray(2)
        v.getLocationInWindow(at)
        val r = v.iconRect()
        at[0] + r.centerX() to at[1] + r.centerY()
    }

    private val w
        get() = h.width.toFloat()

    private val t
        get() = h.height.toFloat()

    @Test
    fun swipeUpOpensTheDrawerAndBackClosesIt() {
        swipe(w / 2, t * .6f, w / 2, t * .2f)
        until("open") { h.drawer.open == 1f }
        onMain { assertTrue(h.closeTop()) }
        until("closed") { h.drawer.open == 0f }
    }

    @Test
    fun veryQuickFlickOpensTheDrawer() {
        swipe(w / 2, t * .6f, w / 2, t * .4f, ms = 50, steps = 2)
        until("open") { h.drawer.open == 1f }
    }

    @Test
    fun swipesOnABusyPhone() {
        // Only the start and the end arrive; then only one place between them.
        swipe(w / 2, t * .65f, w / 2, t * .2f, ms = 300, steps = 0)
        until("open") { h.drawer.open == 1f }
        onMain {
            h.drawer.jump(false)
            Prefs.pages.value = 2
            h.sync()
        }
        rest()
        val d = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_DOWN, w / 2 to t * .65f, down = d, at = d)
        send(MotionEvent.ACTION_MOVE, w / 2 to t * .5f, down = d, at = d + 120)
        send(MotionEvent.ACTION_UP, w / 2 to t * .2f, down = d, at = d + 900)
        until("open") { h.drawer.open == 1f }
        onMain { h.drawer.jump(false) }
        rest()
        swipe(w * .85f, t * .4f, w * .15f, t * .4f, ms = 300, steps = 0)
        until("page 2") { h.desk.pos == 1f }
    }

    @Test
    fun smallSwipeDoesNot() {
        swipe(w / 2, t * .6f, w / 2, t * .55f, ms = 600)
        rest(1200)
        assertEquals(0f, get { h.drawer.open })
    }

    @Test
    fun pullingDownClosesTheDrawer() {
        onMain { h.drawer.jump(true) }
        rest()
        swipe(w / 2, t * .4f, w / 2, t * .8f)
        until("closed") { h.drawer.open == 0f }
    }

    @Test
    fun pagesTurnAndStopAtTheEnds() {
        onMain {
            Prefs.pages.value = 3
            h.sync()
        }
        rest()
        swipe(w * .8f, t * .4f, w * .2f, t * .4f)
        until("page 2") { h.desk.pos == 1f }
        swipe(w * .8f, t * .4f, w * .2f, t * .4f)
        until("page 3") { h.desk.pos == 2f }
        swipe(w * .8f, t * .4f, w * .2f, t * .4f)
        rest(1200)
        until("back on page 3") { h.desk.pos == 2f && !h.desk.moving }
    }

    @Test
    fun pagesGoAround() {
        onMain {
            Prefs.pages.value = 2
            Prefs.deskInfinite.value = true
            h.restyle()
        }
        rest(1000)
        swipe(w * .2f, t * .4f, w * .8f, t * .4f)
        until("last page") { h.desk.pos == 1f }
        swipe(w * .2f, t * .4f, w * .8f, t * .4f)
        until("first page") { h.desk.pos == 0f }
    }

    @Test
    fun everyPageEffectEndsStraight() {
        onMain {
            Prefs.pages.value = 2
            h.sync()
        }
        for ((e, _) in Prefs.deskEffect.options) {
            onMain {
                h.desk.effect = e
                h.desk.jump(0)
                h.desk.grab()
                h.desk.drag(-w * .4f)
                h.desk.jump(1)
            }
            val v = get { h.desk.getChildAt(1) }
            assertEquals(e, 0f, v.translationX)
            assertEquals(e, 0f, v.rotationY)
            assertEquals(e, 1f, v.alpha)
            assertEquals(e, 1f, v.scaleX)
            assertEquals(e, View.INVISIBLE, get { h.desk.getChildAt(0).visibility })
        }
    }

    /**
     * What the gestures were told to do is noted by giving each one a different page to manage or
     * thing to hide.
     */
    private fun does(g: String, f: () -> Unit) {
        onMain {
            Prefs.gestures.forEach { it.first.value = "" }
            Prefs.gestures.first { it.first.key == "g_$g" }.first.value = "dock"
            Prefs.dockHidden.value = false
        }
        rest()
        f()
        until("gesture $g") { Prefs.dockHidden.value }
    }

    @Test
    fun twoFingerGestures() {
        val x = w / 2
        val y = t * .45f
        does("in") { two((x - 200 to y) to (x + 200 to y), (x - 60 to y) to (x + 60 to y)) }
        does("out") { two((x - 60 to y) to (x + 60 to y), (x - 220 to y) to (x + 220 to y)) }
        does("up2") {
            two((x - 80 to y) to (x + 80 to y), (x - 80 to y - 300) to (x + 80 to y - 300))
        }
        does("down2") {
            two((x - 80 to y) to (x + 80 to y), (x - 80 to y + 300) to (x + 80 to y + 300))
        }
        // Turned step by step, as fingers do.
        for ((g, s) in listOf("cw" to 1, "ccw" to -1)) does(g) {
            val r = 170f
            val q = Math.toRadians(45.0 * s)
            two(
                (x - r to y) to (x + r to y),
                (x - r * cos(q).toFloat() to y - r * sin(q).toFloat()) to
                    (x + r * cos(q).toFloat() to y + r * sin(q).toFloat()),
            )
        }
    }

    @Test
    fun tapsAndSwipes() {
        val x = w / 2
        val y = t * .45f
        does("double") {
            tap(x, y)
            tap(x, y)
        }
        does("down") { swipe(x, y, x, y + 400) }
        does("up") { swipe(x, y, x, y - 400) }
        does("dup") {
            tap(x, y)
            swipe(x, y, x, y - 400)
        }
        does("ddown") {
            tap(x, y)
            swipe(x, y, x, y + 400)
        }
    }

    private fun cover(): Item {
        val f = Item(kind = Kind.FOLDER, x = 4, y = 4).apply { cover = true }
        put(f)
        put(
            app(0).apply { container = f.id },
            app(1).apply {
                container = f.id
                rank = 1
            },
        )
        return f
    }

    @Test
    fun coverFolderOpensOnlyBySwipingUp() {
        val f = cover()
        val (x, y) = mid(f)
        swipe(x, y, x, y - 300)
        until("folder") { h.folder != null }
        assertEquals("the drawer stays shut", 0f, get { h.drawer.open })
        onMain { h.closeAll() }
        until("shut") { h.folder == null }
    }

    @Test
    fun coverFolderLooksLikeItsApp() {
        val f = cover()
        onMain {
            val v = h.viewOf(f) as IconView
            assertFalse(v.showsFolder)
            assertEquals(Apps.all[0].label, v.label)
            assertEquals(Apps.all[0].label, v.contentDescription)
        }
    }

    @Test
    fun ownSwipeOnAnIcon() {
        val i =
            app(0).apply {
                x = 4
                y = 4
                swipeDown = "dock"
            }
        put(i)
        val (x, y) = mid(i)
        swipe(x, y, x, y + 300)
        until("its own swipe") { Prefs.dockHidden.value }
    }

    @Test
    fun carriedToAHalfPlace() {
        val i =
            app(0).apply {
                x = 0
                y = 0
            }
        put(i)
        val (x, y) = mid(i)
        val p = get { h.page(0) }
        swipe(x, y, x + p.cellW * 3, y + p.cellH * 5, ms = 500, hold = 900)
        until("dropped") { !h.drag.active }
        assertEquals(Box(i.id, 3, 5, 2, 2), i.box)
        onMain { Prefs.halfCells.value = false }
        rest()
        val (x2, y2) = mid(i)
        swipe(x2, y2, x2 + p.cellW, y2 + p.cellH, ms = 500, hold = 900)
        until("dropped") { !h.drag.active }
        assertEquals(0, i.x % 2)
        assertEquals(0, i.y % 2)
    }

    @Test
    fun carriedOntoAnotherMakesAFolder() {
        val i =
            app(0).apply {
                x = 0
                y = 0
            }
        val j =
            app(1).apply {
                x = 4
                y = 4
            }
        put(i, j)
        val (x, y) = mid(i)
        val (x2, y2) = mid(j)
        swipe(x, y, x2, y2, ms = 700, hold = 900)
        until("folder") { Store.items.any { it.isFolder } }
        val f = Store.items.first { it.isFolder }
        assertEquals(listOf(j.id, i.id), Store.inside(f).map { it.id })
        assertEquals(Box(f.id, 4, 4, 2, 2), f.box)
    }

    @Test
    fun carriedToTheDockAndBack() {
        val i =
            app(0).apply {
                x = 0
                y = 0
            }
        put(i)
        val (x, y) = mid(i)
        val dy = get { h.height - h.bars.bottom - h.dockHeight / 2f }
        swipe(x, y, w / 2, dy, ms = 700, hold = 900)
        until("in the dock") { i.container == Item.DOCK }
        val (x2, y2) = mid(i)
        swipe(x2, y2, w / 2, t * .4f, ms = 700, hold = 900)
        until("back") { i.container == Item.DESK }
    }

    @Test
    fun heldAtTheEdgeTurnsThePage() {
        val i =
            app(0).apply {
                x = 0
                y = 0
            }
        put(i)
        val (x, y) = mid(i)
        swipe(x, y, w - 5, t * .4f, ms = 600, hold = 900, end = false)
        until("a new page") { h.desk.pos == 1f }
        val d = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_MOVE, w / 2 to t * .4f, down = d, at = d)
        send(MotionEvent.ACTION_UP, w / 2 to t * .4f, down = d, at = d + 5)
        until("moved") { i.screen == 1 && !h.drag.active }
        assertEquals(2, Prefs.pages.value)
        val (x2, y2) = mid(i)
        swipe(x2, y2, x2 + 100, y2, ms = 500, hold = 900)
        until("dropped") { !h.drag.active }
        assertEquals("no spare page is left behind", 2, Prefs.pages.value)
    }

    @Test
    fun removedAndPutBack() {
        val i =
            app(0).apply {
                x = 2
                y = 2
            }
        put(i)
        val (x, y) = mid(i)
        swipe(x, y, w * .2f, get { h.bars.top + 20f }, ms = 700, hold = 900)
        until("gone") { Store.items.isEmpty() }
        onMain {
            fun f(g: android.view.ViewGroup): View? {
                for (n in 0 until g.childCount) {
                    val v = g.getChildAt(n)
                    if ((v as? android.widget.TextView)?.text == "Undo") return v
                    (v as? android.view.ViewGroup)?.let {
                        f(it)?.let { r ->
                            return r
                        }
                    }
                }
                return null
            }
            f(h)!!.performClick()
        }
        until("back") { Store.items.size == 1 }
        assertEquals(2, i.x)
    }

    @Test
    fun lockedHomeScreenStaysAsItIs() {
        val i =
            app(0).apply {
                x = 0
                y = 0
            }
        put(i)
        onMain { Prefs.lockDesk.value = true }
        rest()
        val (x, y) = mid(i)
        swipe(x, y, x + 300, y + 400, ms = 500, hold = 900)
        rest()
        assertEquals(0, i.x)
        assertFalse(get { h.drag.active })
    }

    @Test
    fun iconsAreEvenlySpaced() {
        onMain {
            Prefs.deskCols.value = 4
            for (n in 0 until 4) Store.save(
                app(n).apply {
                    x = n * 2
                    y = 2
                }
            )
            h.restyle()
        }
        rest()
        val m = Store.items.map { mid(it) }
        assertEquals(1, m.map { it.second }.distinct().size)
        val g = m.zipWithNext { a, b -> b.first - a.first }
        assertTrue("$g", g.max() - g.min() <= 1.5f)
    }

    @Test
    fun managePagesAndBack() {
        swipe(w / 2, t * .4f, w / 2, t * .4f, ms = 10, hold = 1000)
        until("managing") { h.managing }
        tap(w / 2, t * .3f)
        until("back") { !h.managing }
        rest(900)
        assertFalse("it stays closed", get { h.managing })
        until("the dock is back") { h.dock.visibility == View.VISIBLE && h.dock.alpha == 1f }
    }

    @Test
    fun aNewLayoutNeverReusesOldViews() {
        val i = app(0)
        put(i)
        assertTrue(get { h.viewOf(i) } is IconView)
        val n = Item(id = i.id, kind = Kind.WIDGET, target = "a.w/a.w.Clock", w = 6, h = 4)
        onMain {
            Store.replaceAll(listOf(n))
            h.sync()
        }
        rest()
        assertTrue(get { h.viewOf(n) } is Placeholder)
    }

    private fun icons(g: android.view.ViewGroup): List<IconView> {
        val l = ArrayList<IconView>()
        for (n in 0 until g.childCount) {
            val v = g.getChildAt(n)
            if (v.visibility != View.VISIBLE) continue
            if (v is IconView) l += v else if (v is android.view.ViewGroup) l += icons(v)
        }
        return l
    }

    private fun at(v: View): Pair<Float, Float> {
        val p = IntArray(2)
        v.getLocationInWindow(p)
        return p[0].toFloat() to p[1].toFloat()
    }

    @Test
    fun swipeBesideACoverFolderIsTheDrawers() {
        val f = cover()
        val (x, y) = mid(f)
        val r = get { (h.viewOf(f) as IconView).iconRect() }
        val e = x + r.width() / 2 + 12
        swipe(e, y, e, y - 500)
        until("drawer") { h.drawer.open == 1f }
        assertNull(get { h.folder })
    }

    @Test
    fun slantedSwipeNeverOpensAFolder() {
        val f = Item(kind = Kind.FOLDER, x = 4, y = 6)
        put(f)
        put(
            app(0).apply { container = f.id },
            app(1).apply {
                container = f.id
                rank = 1
            },
        )
        val (x, y) = mid(f)
        for (k in listOf(26f, 34f, 45f)) {
            swipe(x, y, x + k, y - k, ms = 90, steps = 4)
            rest(500)
            assertNull("$k", get { h.folder })
            onMain {
                h.closeAll()
                h.drawer.jump(false)
            }
            rest()
        }
        tap(x, y)
        until("a real tap does") { h.folder != null }
    }

    @Test
    fun folderFliesOutAndBack() {
        val f = Item(kind = Kind.FOLDER, x = 0, y = 0, title = "Five")
        put(f)
        put(
            *Array(5) { n ->
                app(n).apply {
                    container = f.id
                    rank = n
                }
            }
        )
        val (x, y) = mid(f)
        tap(x, y)
        until("open") { h.folder != null }
        rest(1200)
        val tops = get {
            icons(h.folder!!).map {
                it.top to (it.translationX == 0f && it.scaleX == 1f && it.alpha == 1f)
            }
        }
        assertEquals(
            "three and two",
            listOf(3, 2),
            tops.groupBy { it.first }.toSortedMap().values.map { it.size },
        )
        assertTrue(tops.all { it.second })
        assertTrue(get { (h.viewOf(f) as IconView).hollow })
        onMain { h.closeTop() }
        until("closed") { h.folder == null }
        until("its icon is back") { !(h.viewOf(f) as IconView).hollow }
        until("full size") { h.desk.scaleX == 1f }
    }

    @Test
    fun whichWidgetIsOnTop() {
        onMain { Prefs.overlap.value = true }
        val p = Item(kind = Kind.WIDGET, target = "a.w/a.w.A", w = 6, h = 4)
        val q = Item(kind = Kind.WIDGET, target = "a.w/a.w.B", x = 2, y = 2, w = 6, h = 4)
        put(p, q)
        fun top(): Any? = get { h.page(0).views().last().tag }
        assertSame(q, top())
        onMain { h.layer(p, true) }
        assertSame(p, top())
        assertSame(
            p,
            get {
                h.find(
                        h.page(0).rect(Box(0, 3, 2, 2, 2)).centerX(),
                        h.page(0).rect(Box(0, 3, 2, 2, 2)).centerY(),
                    )!!
                    .tag
            },
        )
        onMain { h.layer(p, false) }
        assertSame(q, top())
        onMain { h.sync() }
        assertSame(q, top())
    }

    @Test
    fun widgetToolsAreWholeOnTheScreen() {
        val i = Item(kind = Kind.WIDGET, target = "a.w/a.w.A", x = 0, y = 0, w = 2, h = 2)
        put(i)
        for ((x, y, w2, h2) in
            listOf(
                listOf(0, 0, 2, 2),
                listOf(8, 0, 2, 2),
                listOf(0, 0, 10, 10),
                listOf(8, 8, 2, 2),
            )) {
            onMain {
                i.x = x
                i.y = y
                i.w = w2
                i.h = h2
                h.sync()
                h.resize(i)
            }
            rest()
            val bar = get { (h.getChildAt(h.childCount - 1) as ResizeFrame).getChildAt(0) }
            val (l, t2) = get { at(bar) }
            assertTrue("$x $y", l >= 0 && l + bar.width <= w && t2 >= 0 && t2 + bar.height <= t)
            onMain { h.endResize() }
            rest(300)
        }
    }

    @Test
    fun threeDotsAreNotLetters() {
        onMain { h.drawer.jump(true) }
        rest(1200)
        fun find(g: android.view.ViewGroup): View? {
            for (n in 0 until g.childCount) {
                val v = g.getChildAt(n)
                if (v.contentDescription == "More") return v
                (v as? android.view.ViewGroup)?.let {
                    find(it)?.let { r ->
                        return r
                    }
                }
            }
            return null
        }
        val b = get { find(h.drawer)!! }
        var hit = false
        onMain { b.setOnClickListener { hit = true } }
        val (x, y) = get { at(b) }
        tap(x + b.width / 2f, y + b.height / 2f)
        until("pressed") { hit }
    }

    @Test
    fun searchKeepsIconsAsBigAndShowsRecent() {
        onMain {
            Apps.opened(Apps.all[2])
            h.drawer.jump(true)
        }
        rest(1200)
        val big = get { icons(h.drawer).first().iconRect().width() }
        onMain { h.drawer.search() }
        rest(2500)
        assertEquals(Apps.all[2].key, get { icons(h.drawer).first().app!!.key })
        assertEquals(big, get { icons(h.drawer).first().iconRect().width() })
        onMain { h.closeTop() }
        rest()
        onMain { h.closeTop() }
        until("closed") { h.drawer.open == 0f }
    }

    @Test
    fun theLauncherIsInItsOwnDrawer() {
        assertEquals(1, Apps.visible.count { it.self })
    }

    @Test
    fun searchBarSitsByTheDock() {
        for (k in listOf("above", "below", "none")) {
            onMain {
                Prefs.homeSearch.value = k
                h.restyle()
            }
            rest()
            assertEquals(View.VISIBLE, get { h.dock.visibility })
            assertTrue(get { h.page(0).let { it.height - it.padB } <= h.dock.top + 1 })
        }
    }

    /** Pictures of a folder on its way open, for looking at. */
    @Test
    fun folderFrames() {
        val f = Item(kind = Kind.FOLDER, x = 4, y = 6, title = "Five")
        put(f)
        put(
            *Array(5) { n ->
                app(n).apply {
                    container = f.id
                    rank = n
                }
            }
        )
        rest(1500)
        onMain { h.openFolder(f, h.viewOf(f)) }
        until("open") { h.folder != null }
        rest(1500)
        val m =
            FolderPanel::class.java.getDeclaredMethod("show", Float::class.java).apply {
                isAccessible = true
            }
        for ((n, k) in listOf(0f, .2f, .45f, .7f, 1f).withIndex()) onMain {
            m.invoke(h.folder, k)
            val b =
                android.graphics.Bitmap.createBitmap(
                    h.width,
                    h.height,
                    android.graphics.Bitmap.Config.ARGB_8888,
                )
            val c = android.graphics.Canvas(b)
            c.drawColor(0xFF7A5C80.toInt())
            h.draw(c)
            java.io.File(ins.targetContext.filesDir, "frame$n.png").outputStream().use {
                b.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it)
            }
        }
    }

    @Test
    fun menuNeverTellsOfACoverFolder() {
        fun words(g: android.view.ViewGroup): List<String> =
            (0 until g.childCount).flatMap { n ->
                val v = g.getChildAt(n)
                if (v is android.widget.TextView) listOf(v.text.toString())
                else if (v is android.view.ViewGroup) words(v) else emptyList()
            }
        val f = cover()
        val plain =
            app(0).apply {
                x = 8
                y = 8
            }
        put(plain)
        fun menu(i: Item) = get {
            val m = ItemMenu(h, h.viewOf(i) as IconView)
            m.show()
            words(h.getChildAt(h.childCount - 1) as android.view.ViewGroup).also { m.gone() }
        }
        assertEquals("the same menu as the app itself", menu(plain), menu(f))
    }

    private fun all(g: android.view.ViewGroup): List<View> =
        (0 until g.childCount).flatMap { n ->
            val v = g.getChildAt(n)
            listOf(v) + if (v is android.view.ViewGroup) all(v) else emptyList()
        }

    private fun press(v: View) {
        val (x, y) = get { at(v) }
        tap(x + v.width / 2f, y + v.height / 2f)
    }

    private fun folder(x: Int, y: Int, vararg n: Int): Item {
        val f = Item(kind = Kind.FOLDER, x = x, y = y)
        put(f)
        put(
            *n.mapIndexed { r, k ->
                    app(k).apply {
                        container = f.id
                        rank = r
                    }
                }
                .toTypedArray()
        )
        return f
    }

    @Test
    fun heldOverAFolderItOpensAndTakesIt() {
        val f = folder(4, 4, 0, 1, 2)
        val i =
            app(3).apply {
                x = 0
                y = 0
            }
        put(i)
        val (x, y) = mid(i)
        val (x2, y2) = mid(f)
        swipe(x, y, x2, y2, ms = 600, hold = 900, end = false)
        until("it opens") { h.folder?.item === f }
        rest(900)
        // To the first place inside.
        val (x3, y3) =
            get {
                val v = icons(h.folder!!).first()
                val p = at(v)
                p.first + v.width / 2 to p.second + v.height / 3
            }
        val d = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_MOVE, x3 to y3, down = d, at = d)
        rest(500)
        send(MotionEvent.ACTION_UP, x3 to y3, down = d, at = d + 5)
        until("inside") { !h.drag.active && i.container == f.id }
        assertEquals(i.id, Store.inside(f).first().id)
        assertEquals(4, Store.inside(f).size)
    }

    @Test
    fun carriedPastAFolderItStaysShut() {
        val f = folder(4, 4, 0, 1)
        val i =
            app(3).apply {
                x = 0
                y = 0
            }
        put(i)
        val (x, y) = mid(i)
        val (x2, y2) = mid(f)
        swipe(x, y, x2, y2 + (y2 - y), ms = 400, hold = 900)
        until("dropped") { !h.drag.active }
        rest(900)
        assertNull(get { h.folder })
        assertEquals(Item.DESK, i.container)
    }

    @Test
    fun leftAgainItGoesToTheHomeScreen() {
        val f = folder(4, 6, 0, 1)
        val i =
            app(3).apply {
                x = 0
                y = 0
            }
        put(i)
        val (x, y) = mid(i)
        val (x2, y2) = mid(f)
        swipe(x, y, x2, y2, ms = 600, hold = 900, end = false)
        until("open") { h.folder != null }
        rest(900)
        val (tx, ty) =
            get {
                val q = h.page(0).rect(Box(0, 0, 0, 2, 2))
                q.centerX() to q.centerY()
            }
        val d = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_MOVE, tx to ty, down = d, at = d)
        send(MotionEvent.ACTION_UP, tx to ty, down = d, at = d + 5)
        until("dropped") { !h.drag.active }
        assertEquals(Item.DESK, i.container)
        assertEquals(2, Store.inside(f).size)
        until("shut") { h.folder == null }
    }

    @Test
    fun openFolderIsCenteredOnItsPlace() {
        for (n in listOf(2, 4, 5)) {
            onMain {
                Store.replaceAll(emptyList())
                h.sync()
            }
            val f = folder(4, 6, *IntArray(n) { it })
            onMain {
                f.title = "A name"
                Store.save(f)
                h.sync()
            }
            rest()
            val y = get { h.viewOf(f)!!.let { at(it).second + it.height / 2f } }
            onMain { h.openFolder(f, h.viewOf(f)) }
            rest(1600)
            val b = get { panel() }
            assertEquals("$n", y, (b.top + b.bottom) / 2f, 2.5f)
            onMain { h.closeFolder(false) }
            rest(300)
        }
    }

    /** The closed folder shows the corner of the open one, on the right in Hebrew. */
    @Test
    fun closedFolderShowsTheCornerOfTheOpenOne() {
        val f = folder(4, 4, 0, 1, 2, 3, 4, 5)
        for (l in listOf("en", "he")) {
            onMain {
                Prefs.folderPreview.value = "full"
                Prefs.language.value = l
            }
            rest(2500)
            onMain {
                a =
                    androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                        .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                        .filterIsInstance<HomeActivity>()
                        .first()
            }
            until("laid out") { h.viewOf(f)?.isLaidOut == true }
            val v = get { h.viewOf(f) as IconView }
            val small = get { (0..5).associateWith { v.small(it) }.filterValues { it != null } }
            assertEquals(l, setOf(0, 1, 3, 4), small.keys)
            onMain { h.openFolder(f, v) }
            rest(1600)
            val at = get { icons(h.folder!!).map { at(it) } }
            // The same side in the picture and in the open folder.
            assertEquals(l == "en", at[0].first < at[1].first)
            assertEquals(l == "en", small[0]!!.left < small[1]!!.left)
            assertEquals(at[0].first, at[3].first, 1f)
            assertEquals(small[0]!!.left, small[3]!!.left, 1f)
            onMain { h.closeFolder(false) }
            rest(300)
        }
    }

    /** Where the open folder's panel is. */
    private fun panel(): android.graphics.Rect {
        val v = h.folder!!.getChildAt(0)
        return android.graphics.Rect(v.left, v.top, v.right, v.bottom)
    }

    @Test
    fun foldersLowDownOpenAboveTheDock() {
        val low = folder(2, (get { h.page(0).rows } - 1) * 2, 0, 1, 2, 3, 4, 5, 6)
        val dock = Item(kind = Kind.FOLDER, container = Item.DOCK, x = 2)
        put(dock)
        put(
            *(0..3)
                .map {
                    app(it).apply {
                        container = dock.id
                        rank = it
                    }
                }
                .toTypedArray()
        )
        for (f in listOf(low, dock)) {
            onMain { h.openFolder(f, h.viewOf(f)) }
            rest(1600)
            assertTrue(get { panel().bottom <= h.dockTop })
            onMain { h.closeFolder(false) }
            rest(300)
        }
    }

    /** The finger is still on the icon in the dock when the folder has opened above it. */
    @Test
    fun heldOverAFolderInTheDockItStaysOpen() {
        val f = Item(kind = Kind.FOLDER, container = Item.DOCK, x = 4)
        put(f)
        put(
            *(0..2)
                .map {
                    app(it).apply {
                        container = f.id
                        rank = it
                    }
                }
                .toTypedArray()
        )
        val i =
            app(3).apply {
                x = 0
                y = 0
            }
        put(i)
        val (x, y) = mid(i)
        val (x2, y2) = mid(f)
        swipe(x, y, x2, y2, ms = 600, hold = 900, end = false)
        until("it opens") { h.folder?.item === f }
        rest(1500)
        assertNotNull(get { h.folder })
        val d = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_UP, x2 to y2, down = d, at = d + 5)
        until("inside") { !h.drag.active && i.container == f.id }
    }

    /** A gesture works wherever it begins, and an app still opens at a tap. */
    @Test
    fun gesturesOverApps() {
        val i =
            app(0).apply {
                x = 4
                y = 6
            }
        put(i)
        val (x, y) = mid(i)
        does("up") { swipe(x, y, x, y - 400) }
        does("down") { swipe(x, y, x, y + 400) }
        does("in") { two((x - 200 to y) to (x + 200 to y), (x - 60 to y) to (x + 60 to y)) }
        does("up2") {
            two((x - 80 to y) to (x + 80 to y), (x - 80 to y - 300) to (x + 80 to y - 300))
        }
        onMain { Prefs.tapApps.value = true }
        does("double") {
            tap(x, y)
            tap(x, y)
        }
        assertEquals("the app stays shut", 0, get { Apps.openCount(Apps.all[0].key) })
        onMain { Prefs.gestures.forEach { it.first.value = "" } }
        tap(x, y)
        until("it opens") { Apps.openCount(Apps.all[0].key) == 1 }
    }

    /** A new name counts everywhere: here, in the drawer and in search. */
    @Test
    fun aNewNameCountsEverywhere() {
        val i = app(0)
        put(i)
        val x = Apps.all[0]
        val real = x.name
        fun edit(name: String?, press: String?) {
            val d = get { EditSheet(a).item(i) }
            rest(900)
            fun views() = all(d.window!!.decorView as android.view.ViewGroup)
            fun tap(s: String) = onMain {
                var v = views().first { (it as? android.widget.TextView)?.text?.toString() == s }
                while (!v.hasOnClickListeners()) v = v.parent as View
                v.performClick()
            }
            if (name != null)
                onMain { views().filterIsInstance<android.widget.EditText>().first().setText(name) }
            rest(300)
            if (press != null) tap(press)
            rest(300)
            tap("Save")
            rest(900)
        }
        edit("Mine", null)
        assertNull(i.title)
        assertEquals("Mine", get { x.label })
        assertEquals("Mine", get { (h.viewOf(i) as IconView).label })
        assertEquals("search finds it", x.key, get { Search.apps("Mine").first().key })
        // One that an import gave to this place alone stays until it is changed.
        onMain { i.title = "Here" }
        edit(null, null)
        assertEquals("Here", i.title)
        assertEquals("Mine", get { x.label })
        edit("There", null)
        assertNull(i.title)
        assertEquals("There", get { x.label })
        edit(null, "Use the original name")
        assertEquals(real, get { x.label })
        assertEquals(real, get { (h.viewOf(i) as IconView).label })
    }

    /** What the drawer shows when the tab it was on is gone, as when private space is locked. */
    @Test
    fun aTabThatGoesLeavesTheFirst() {
        onMain {
            Tab.save(listOf(Tab("Mine", listOf(Apps.all[1].key), false)))
            h.restyle()
            h.drawer.jump(true)
        }
        rest(1200)
        press(get { all(h.drawer).first { (it as? android.widget.TextView)?.text == "Mine" } })
        until("its page is seen") { icons(h.drawer).map { it.app?.key } == listOf(Apps.all[1].key) }
        onMain {
            Tab.save(emptyList())
            h.drawer.refresh()
        }
        until("all apps") {
            icons(h.drawer).count { v -> v.isShown && at(v).first in 0f..w && v.width > 0 } > 3
        }
    }

    @Test
    fun theHomeScreenIsNotMirrored() {
        val i =
            app(0).apply {
                x = 0
                y = 0
            }
        put(i)
        val was = mid(i)
        onMain { Prefs.language.value = "he" }
        val old = a
        until("made again") { old.isDestroyed }
        rest(1500)
        onMain {
            a =
                androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED)
                    .filterIsInstance<HomeActivity>()
                    .first()
        }
        until("laid out") { h.width > 0 && h.viewOf(i) != null }
        rest(800)
        assertEquals(was, mid(i))
        assertEquals("רשימת האפליקציות", words(R.string.app_drawer))
        onMain { h.drawer.jump(true) }
        rest(1200)
        val l = get { icons(h.drawer).map { at(it).first to it.label } }
        assertTrue("the drawer reads from the right", l[0].first > l[1].first)
    }

    @Test
    fun lettersShowTheirOwnApps() {
        onMain { h.drawer.jump(true) }
        rest(1500)
        val l = get { all(h.drawer).first { it.contentDescription == "Jump to a letter" } }
        val m =
            l.javaClass.getDeclaredField("marks").apply { isAccessible = true }.get(l)
                as List<Pair<String, Int>>
        assertTrue(m.size > 2)
        fun num(s: String) =
            l.javaClass.getDeclaredMethod(s).apply { isAccessible = true }.invoke(l) as Float
        for (k in listOf(1, m.size - 1)) {
            val x = w - 15
            val y = get { num("top") + num("step") * (k + .5f) }
            val d = SystemClock.uptimeMillis()
            send(MotionEvent.ACTION_DOWN, x to y, down = d, at = d)
            rest(700)
            val see = get { icons(h.drawer).map { it.label to it.alpha } }
            val on = see.filter { it.second == 1f }
            assertTrue(
                "${m[k].first}: $see",
                on.isNotEmpty() &&
                    on.all { Search.plain(it.first).startsWith(m[k].first.lowercase()) },
            )
            assertTrue(
                see.filter { it.second != 1f }
                    .none { Search.plain(it.first).startsWith(m[k].first.lowercase()) }
            )
            send(MotionEvent.ACTION_UP, x to y, down = d, at = d + 900)
            until("all bright again") { icons(h.drawer).all { it.alpha == 1f } }
        }
    }

    /** What stands above a page of settings has to look different after each of them. */
    @Test
    fun previewsShowWhatIsChanged() {
        fun <T> other(p: Pref<T>): T {
            @Suppress("UNCHECKED_CAST")
            return when (p) {
                is BoolPref -> !p.value
                is IntPref ->
                    (if (p.value + p.step * 2 <= p.max) p.value + p.step * 2
                    else if (p.value + p.step <= p.max) p.value + p.step else p.value - p.step * 2)
                is ChoicePref -> p.options.first { it.first != p.value }.first
                is ColorPref -> 0xFF228833.toInt()
                else -> p.value
            }
                as T
        }
        val same = ArrayList<String>()
        fun page(of: String, vararg l: Pref<*>, first: () -> Unit = {}) {
            onMain {
                Prefs.sp.edit().clear().putBoolean("first_run", false).commit()
                first()
            }
            val v = get { Preview(a, Ui(a), of) }
            fun picture(): Int {
                onMain {
                    v.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), 0)
                    v.layout(0, 0, v.measuredWidth, v.measuredHeight)
                }
                rest(150)
                return get {
                    val b =
                        android.graphics.Bitmap.createBitmap(
                            v.width,
                            v.height,
                            android.graphics.Bitmap.Config.ARGB_8888,
                        )
                    v.draw(android.graphics.Canvas(b))
                    val px = IntArray(b.width * b.height)
                    b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
                    px.contentHashCode()
                }
            }
            fun still(): Int {
                var was = picture()
                repeat(12) {
                    rest(250)
                    val now = picture()
                    if (now == was) return now
                    was = now
                }
                fail("$of never holds still")
                return 0
            }
            still()
            for (p in l) {
                @Suppress("UNCHECKED_CAST") val q = p as Pref<Any>
                val was = q.value
                onMain { v.show(p.key) }
                val one = still()
                onMain {
                    q.value = other(q)
                    v.show(p.key)
                }
                if (still() == one) same += p.key
                onMain {
                    q.value = was
                    v.show("")
                }
            }
        }
        with(Prefs) {
            page(
                "home",
                deskCols,
                deskRows,
                halfCells,
                deskIcon,
                deskLabels,
                deskLabelSize,
                deskLabelColor,
                deskShadow,
                padSide,
                padTop,
                padBottom,
                indicator,
                homeSearch,
                hideStatus,
                topShade,
            )
            page(
                "dock",
                dock,
                dockCols,
                dockIcon,
                dockLabels,
                dockStyle,
                dockPadV,
                dockPadSide,
                dockBottom,
            )
            page("dock", dockLabelSize, dockColor, dockRadius) {
                dockStyle.value = "panel"
                dockLabels.value = true
            }
            page("widgets", widgetGap, overlap)
            page(
                "folders",
                folderPreview,
                folderShape,
                folderBack,
                folderFrame,
                folderCover,
                folderCols,
                folderLabels,
                folderTitle,
                folderColor,
                folderColorNight,
                folderRadius,
            )
            page(
                "drawer",
                drawerStyle,
                drawerCols,
                drawerRows,
                drawerPadSide,
                drawerFrequent,
                drawerScroller,
                drawerIcon,
                drawerLabels,
                drawerLabelSize,
                drawerLines,
                drawerSearch,
                drawerTabBar,
                drawerFoldersFirst,
                drawerColor,
                drawerColorNight,
            )
            page("look", iconShape, font)
            page("dots", dots, dotColor, dotSize, dotCorner, dotFolders)
        }
        assertEquals("settings that change nothing to see", emptyList<String>(), same)
    }

    /** What is about movement moves once, and then stands as before. */
    @Test
    fun previewsPlayMovement() {
        fun page(of: String, vararg l: Pair<Pref<*>, Any>) {
            val v = get {
                Preview(a, Ui(a), of).also {
                    a.addContentView(it, android.widget.FrameLayout.LayoutParams(1000, -2))
                }
            }
            rest(1500)
            fun picture() = get {
                val b =
                    android.graphics.Bitmap.createBitmap(
                        v.width,
                        v.height,
                        android.graphics.Bitmap.Config.ARGB_8888,
                    )
                v.draw(android.graphics.Canvas(b))
                val px = IntArray(b.width * b.height)
                b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
                px.contentHashCode()
            }
            for ((p, to) in l) {
                @Suppress("UNCHECKED_CAST")
                onMain {
                    (p as Pref<Any>).value = to
                    v.show("")
                }
                rest(1500)
                val still = picture()
                onMain { v.show(p.key) }
                val seen = HashSet<Int>()
                val end = SystemClock.uptimeMillis() + 2500
                while (SystemClock.uptimeMillis() < end) seen += picture()
                android.util.Log.i("PLAY", "${p.key} ${seen.size}")
                assertTrue("${p.key} moves", seen.any { it != still })
                until("${p.key} comes to rest") { true }
                rest(2500)
                assertEquals("${p.key} ends as it was", still, picture())
            }
            onMain { (v.parent as android.view.ViewGroup).removeView(v) }
        }
        with(Prefs) {
            page("home", deskEffect to "stack", deskInfinite to true, deskInfinite to false)
            page(
                "look",
                openAnim to "slide",
                openAnim to "reveal",
                openAnim to "none",
                speed to 100,
            )
            page("drawer", drawerEffect to "cube")
            page("dock", dockPages to 3)
        }
    }

    /** Android can bring settings back before the list of apps is read. */
    @Test
    fun previewsWaitForTheApps() {
        val all = Apps.all
        for (of in listOf("home", "dock", "widgets", "folders", "drawer", "look", "dots")) {
            val v = get {
                Apps.set(emptyList())
                Preview(a, Ui(a), of)
            }
            onMain {
                v.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), 0)
                v.layout(0, 0, v.measuredWidth, v.measuredHeight)
                v.draw(
                    android.graphics.Canvas(
                        android.graphics.Bitmap.createBitmap(
                            v.width,
                            v.height,
                            android.graphics.Bitmap.Config.ARGB_8888,
                        )
                    )
                )
                Apps.set(all)
                v.show("")
                v.measure(View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY), 0)
                v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            }
        }
    }

    @Test
    fun aSliderShowsBeforeItIsLetGo() {
        val p = Prefs.deskIcon
        onMain {
            p.trial = 180
            assertEquals(180, p.value)
            assertEquals(120, Prefs.sp.getInt(p.key, p.def))
            p.trial = null
            assertEquals(120, p.value)
        }
    }

    /**
     * The Home gesture is for a press while already home. Coming from an app, Android marks the
     * call.
     */
    @Test
    fun comingHomeIsNotASecondPress() {
        onMain { Prefs.gestures.first { it.first.key == "g_home" }.first.value = "drawer" }
        until("focus") { a.hasWindowFocus() }
        rest(1500)
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        onMain {
            ins.callActivityOnNewIntent(
                a,
                Intent(i).addFlags(Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT),
            )
        }
        rest(1500)
        assertEquals(0f, get { h.drawer.open })
        onMain { ins.callActivityOnNewIntent(a, i) }
        until("the drawer") { h.drawer.open == 1f }
    }

    @Test
    fun searchAnswersAndAsksTheWeb() {
        fun cards(): List<String> = get {
            all(h.drawer)
                .filterIsInstance<android.widget.TextView>()
                .filter { it.isShown }
                .map { it.text.toString() }
        }
        fun type(s: String) {
            onMain { all(h.drawer).filterIsInstance<android.widget.EditText>().first().setText(s) }
            rest(900)
        }
        onMain {
            Units.load(a)
            h.drawer.jump(true)
        }
        rest(1200)
        type("18% of 240")
        assertTrue(cards().toString(), "= 43.2" in cards())
        assertTrue(cards().any { it == "Search the web for \"18% of 240\"" })
        onMain { Prefs.webEngine.value = "duckduckgo" }
        type("zzqq")
        assertTrue(
            cards().toString(),
            cards().any { it.endsWith("Search DuckDuckGo for \"zzqq\"") },
        )
        onMain {
            Prefs.answers.value = false
            Prefs.webSearch.value = false
        }
        type("2+2")
        assertFalse(cards().any { it.startsWith("=") || it.contains("DuckDuckGo") })
        assertTrue(cards().any { it == "No app called that" })
    }

    /** What is found, by what the apps on this phone tell Android themselves. */
    @Test
    fun appsAreFoundByWhatTheyCanDo() {
        fun has(q: String, p: String) =
            until("$q: $p") { Search.apps(q).any { it.cn.packageName.contains(p) } }
        has("browser", "webview")
        has("דפדפן", "webview")
        has("מצלמה", "camera")
        has("calls", "dialer")
        has("sms", "messaging")
        has("alarm", "deskclock")
        has("browsre", "webview")
    }

    /** Right after a folder or the drawer begins to close, the first press already counts. */
    @Test
    fun aPressWhileSomethingCloses() {
        val f = folder(4, 4, 0, 1)
        val g = folder(0, 6, 2, 3)
        val (x, y) = mid(f)
        val (gx, gy) = mid(g)
        fun shut() {
            onMain { h.closeAll() }
            rest(1200)
        }
        for (k in 1..3) {
            tap(x, y)
            until("open") { h.folder?.item === f }
            rest(900)
            onMain { h.closeFolder() }
            tap(x, y)
            until("the same folder again") { h.folder?.item === f }
            rest(1200)
            assertEquals("one folder", 1, get { panels() })
            onMain { h.closeFolder() }
            tap(gx, gy)
            until("another folder") { h.folder?.item === g }
            rest(1200)
            assertEquals("one folder", 1, get { panels() })
            assertEquals("the first is back in its icon", 1f, get { h.viewOf(f)!!.alpha })
            shut()
            assertEquals(0, get { panels() })
            assertEquals(1f, get { h.desk.scaleX })
            onMain { h.drawer.jump(true) }
            rest()
            onMain { h.drawer.slide(false) }
            tap(x, y)
            until("from the drawer") { h.folder?.item === f }
            until("the drawer shut") { h.drawer.open == 0f }
            shut()
            onMain { h.manage(true) }
            rest()
            onMain { h.manage(false) }
            rest(400)
            tap(x, y)
            until("after managing pages") { h.folder?.item === f }
            shut()
        }
    }

    private fun panels() = (0 until h.childCount).count { h.getChildAt(it) is FolderPanel }

    /** Any app can open the settings, with whatever it likes. */
    @Test
    fun settingsOpenedOnAPageThatIsntThere() {
        fun ask(page: String) =
            Intent(ins.targetContext, SettingsActivity::class.java)
                .putExtra("page", page)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val s = ins.startActivitySync(ask("nonsense"))
        try {
            rest()
            for (p in listOf("nonsense", "", "folders", "nonsense")) {
                ins.targetContext.startActivity(ask(p))
                rest(400)
                assertFalse(p, s.isFinishing)
            }
        } finally {
            onMain { s.finish() }
            rest()
        }
    }

    private fun <T> settings(f: ((String) -> List<Pair<String, String>>) -> T): T {
        val s =
            ins.startActivitySync(
                Intent(ins.targetContext, SettingsActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        rest()
        try {
            return f { q ->
                val top = s.window.decorView as android.view.ViewGroup
                onMain { all(top).filterIsInstance<android.widget.EditText>().first().setText(q) }
                until("found $q") { all(top).any { it.tag == q } }
                get {
                    // A row's title, and the page it is on.
                    all(top)
                        .filterIsInstance<android.widget.LinearLayout>()
                        .filter {
                            it.isShown &&
                                it.orientation == android.widget.LinearLayout.VERTICAL &&
                                it.childCount > 1 &&
                                (0 until it.childCount).all { n ->
                                    it.getChildAt(n) is android.widget.TextView
                                } &&
                                (it.getChildAt(0) as android.widget.TextView).textSize <
                                    30f * s.resources.displayMetrics.scaledDensity
                        }
                        .map {
                            fun t(n: Int) =
                                (it.getChildAt(n) as android.widget.TextView).text.toString()
                            t(0) to t(it.childCount - 1)
                        }
                }
            }
        } finally {
            onMain { s.finish() }
            rest()
        }
    }

    @Test
    fun settingsAreFound() = settings { find ->
        fun first(q: String) = find(q).firstOrNull()?.first
        assertEquals("Sums and units" to "Search", find("currency").first())
        assertEquals("Sums and units", first("מטבע"))
        assertEquals("Sums and units", first("curr"))
        assertEquals("the page before what is on it", "Icons", first("icon"))
        assertEquals("Dark mode", first("dark mode"))
        assertEquals("Dark mode", first("עיצוב כהה"))
        assertEquals("Dark mode", first("night mode"))
        assertEquals("Name size", first("font size"))
        assertEquals("Icon size", first("icon size"))
        assertEquals("Icon size", first("iocn size"))
        assertEquals("Folders", first("folders"))
        assertEquals("Gestures", first("gestures"))
        assertEquals("Reset all settings", first("defaults"))
        assertEquals("Include in the phone's backup", first("seedvault"))
        val l = find("wallpaper").map { it.first }
        assertEquals("Wallpaper moves with the pages", l.first())
        assertTrue(find("qqxz").isEmpty())
    }

    @Test
    fun colorsOnlyForTheModesInUse() {
        fun back(l: List<Pair<String, String>>) =
            l.filter { it.first.startsWith("Background color") && it.second == "Folders" }
                .map { it.first }
        val both = listOf("Background color, light mode", "Background color, dark mode")
        // The first one is the closed folder's own.
        assertEquals(listOf("Background color") + both, settings { back(it("background color")) })
        for (k in listOf("on", "off")) {
            onMain { Prefs.night.value = k }
            assertEquals(
                listOf("Background color", "Background color"),
                settings { back(it("background color")) },
            )
        }
    }

    @Test
    fun aTabEndsTheSearch() {
        onMain {
            Tab.save(listOf(Tab("Mine", listOf(Apps.all[1].key), false)))
            h.restyle()
            h.drawer.jump(true)
        }
        rest(1200)
        onMain { h.drawer.search() }
        rest(1200)
        press(get { all(h.drawer).first { (it as? android.widget.TextView)?.text == "Mine" } })
        until("its page is seen") { icons(h.drawer).map { it.app?.key } == listOf(Apps.all[1].key) }
        assertEquals(
            1f,
            get { (all(h.drawer).first { it is android.widget.HorizontalScrollView }).alpha },
        )
    }

    @Test
    fun searchIsClearedOrChosenWhole() {
        onMain { h.drawer.jump(true) }
        rest(1200)
        val e = get {
            all(h.drawer).first { it is android.widget.EditText } as android.widget.EditText
        }
        val x = get { all(h.drawer).first { it.contentDescription == "Clear" } }
        assertEquals(View.GONE, x.visibility)
        onMain {
            e.requestFocus()
            e.setText("cam")
            e.clearFocus()
        }
        rest()
        assertEquals(View.VISIBLE, x.visibility)
        press(e)
        until("all of it is chosen") { e.isFocused && e.selectionStart == 0 && e.selectionEnd == 3 }
        press(x)
        until("empty") { e.text.isEmpty() && x.visibility == View.GONE }
    }

    // Several at once, stacks, pop-ups and pages that come and go

    private fun held(p: Pair<Float, Float>) =
        swipe(p.first, p.second, p.first, p.second, ms = 40, hold = 900, steps = 1)

    @Test
    fun severalAreMovedTogether() {
        Prefs.pages.value = 2
        val l = (0..2).map { n -> app(n).apply { x = n * 2 } }
        put(*l.toTypedArray())
        onMain { h.choose(l[0]) }
        rest()
        mid(l[1]).let { tap(it.first, it.second) }
        mid(l[2]).let { tap(it.first, it.second) }
        until("three are chosen") { h.several?.chosen?.size == 3 }
        val (x, y) = mid(l[0])
        val c = get { h.page(0).cellH }
        swipe(x, y, x, y + c * 4, ms = 700, hold = 900)
        until("dropped") { !h.drag.active && h.several == null }
        assertEquals("all went down", listOf(4, 4, 4), l.map { it.y })
        assertEquals("in the form they had", listOf(0, 2, 4), l.map { it.x })
        assertTrue("and show again", get { l.all { h.viewOf(it)!!.visibility == View.VISIBLE } })
    }

    @Test
    fun severalBecomeAFolderOrGoAndComeBack() {
        val l = (0..3).map { n -> app(n).apply { x = n * 2 } }
        put(*l.toTypedArray())
        onMain {
            Several.makeFolder(l.take(2))
            h.sync()
        }
        assertEquals(2, Store.items.count { it.container == Item.DESK && it.kind == Kind.APP })
        assertEquals(l[0].container, l[1].container)
        onMain { h.remove(listOf(l[2], l[3])) }
        rest()
        assertEquals("a folder with its two", 3, Store.items.size)
        val undo = get {
            all(h).last { it is android.widget.TextView && it.text == words(R.string.undo) }
        }
        onMain { undo.performClick() }
        rest()
        assertEquals(5, Store.items.size)
        assertEquals(listOf(4, 6), listOf(l[2].x, l[3].x))
    }

    private fun widget(x: Int, y: Int) =
        Item(kind = Kind.WIDGET, x = x, y = y, w = 4, h = 4, target = "a.b/a.b.W$x")

    private fun center(i: Item): Pair<Float, Float> = get {
        val v = h.viewOf(i)!!
        val at = IntArray(2)
        v.getLocationInWindow(at)
        at[0] + v.width / 2f to at[1] + v.height / 2f
    }

    @Test
    fun widgetOnAWidgetMakesAStackThatSwipes() {
        Prefs.pages.value = 2
        val a = widget(0, 0)
        val b = widget(4, 4)
        put(a, b)
        val from = center(b)
        val to = center(a)
        swipe(from.first, from.second, to.first, to.second, ms = 900, hold = 900, steps = 20)
        until("a stack") { Store.items.any { it.kind == Kind.STACK } }
        val s = Store.items.first { it.kind == Kind.STACK }
        assertEquals(listOf(a, b), Store.inside(s))
        onMain { h.endResize() }
        rest()
        val v = get { h.viewOf(s) as StackView }
        assertSame("the one that came shows", b, get { v.shown })
        val (x, y) = center(s)
        swipe(x - 60, y, x + 160, y)
        until("the first") { v.shown === a && !v.pager.moving }
        assertEquals("the page stayed", 0f, h.desk.pos)
        swipe(x + 60, y, x - 160, y)
        until("the second again") { v.shown === b && !v.pager.moving }
        until("the dots go") { v.seen == 0f }
        swipe(x + 60, y, x - 260, y)
        assertTrue("and come back where it ends", get { v.seen } > 0f)
        until("at its end the page moves") { h.desk.pos == 1f }
    }

    private fun stackOf(vararg l: Item): Item {
        put(*l)
        onMain {
            l.drop(1).fold(l[0]) { on, i -> Stacks.put(i, on) }
            h.sync()
        }
        rest()
        return Store.items.first { it.kind == Kind.STACK }
    }

    @Test
    fun aStackTurnsWhileItsFrameIsOpen() {
        val a = widget(2, 2)
        val b = widget(2, 2)
        val s = stackOf(a, b)
        val v = get { h.viewOf(s) as StackView }
        assertSame(b, get { v.shown })
        onMain { h.resize(s) }
        rest()
        val (x, y) = center(s)
        swipe(x - 60, y, x + 160, y)
        until("the first") { v.shown === a && !v.pager.moving }
        assertEquals("it didn't move", 2 to 2, s.x to s.y)
        assertFalse(h.drag.active)
        swipe(x, y, x, y + get { h.page(0).cellH } * 3, ms = 900, hold = 900, steps = 20)
        until("held first, it is carried") { !h.drag.active && s.y > 2 }
        onMain { h.endResize() }
    }

    @Test
    fun widgetsInAStackChangePlaces() {
        val a = widget(0, 0)
        val b = widget(0, 0)
        val d = widget(0, 0)
        val s = stackOf(a, b, d)
        val v = get { h.viewOf(s) as StackView }
        onMain {
            Stacks.shift(d, s, -1)
            v.sync()
        }
        assertEquals(listOf(a, d, b), Store.inside(s))
        assertSame("it still shows", d, get { v.shown })
        onMain { Stacks.shift(a, s, -1) }
        assertEquals("the first has nowhere to go", listOf(a, d, b), Store.inside(s))
        onMain { h.resize(s) }
        rest()
        fun names() = all(h).filterIsInstance<android.widget.TextView>().map { it.text.toString() }
        val tools = get { names() }
        assertTrue(tools.containsAll(listOf("Move earlier", "Move later", "Unstack")))
        assertFalse("nothing lies over it", "Bring forward" in tools)
        onMain { v.pager.goTo(2) }
        until("no later one") { "Move later" !in names() }
        onMain { h.endResize() }
    }

    @Test
    fun widgetsOverlapOrStack() {
        onMain { Prefs.overlap.value = true }
        val a = widget(0, 0)
        val b = widget(4, 8)
        put(a, b)
        val from = center(b)
        val to = center(a)
        val high = get { h.page(0).cellH } * a.h
        // Two thirds of the way over it.
        swipe(from.first, from.second, to.first, to.second + high * .33f, 900, 900, 20)
        until("a stack") { Store.items.any { it.kind == Kind.STACK } }
        onMain { h.endResize() }
    }

    @Test
    fun toolsAreNeverCut() {
        for (n in listOf(3, 8, 10)) {
            val ui = Ui(a)
            val l = get { List(n) { ui.tool(R.drawable.s_add, "Bring forward") {} } }
            val room = 340.dp
            get {
                val v = ui.tools(l, room)
                assertTrue("$n", v.minimumWidth <= room)
                v.measure(
                    View.MeasureSpec.makeMeasureSpec(v.minimumWidth, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.UNSPECIFIED,
                )
                v.layout(0, 0, v.measuredWidth, v.measuredHeight)
                all(v).filterIsInstance<android.widget.TextView>().forEach { t ->
                    val k = t.layout
                    assertEquals("whole words", "Bring ", t.text.substring(0, k.getLineEnd(0)))
                    assertEquals(0, k.getEllipsisCount(k.lineCount - 1))
                }
            }
        }
    }

    @Test
    fun panelsArePulledDown() {
        val d = get { Ui(a).choose("Which?", listOf("One", "Two")) {} }
        rest(900)
        val root = (d.window!!.decorView as android.view.ViewGroup)
        val pull = get { all(root).filterIsInstance<Pull>().first() }
        fun drag(by: Float, ms: Long) {
            val t0 = SystemClock.uptimeMillis()
            val y = pull.height - 200f
            for (n in 0..10) {
                val e =
                    MotionEvent.obtain(
                        t0,
                        t0 + ms * n / 10,
                        if (n == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE,
                        300f,
                        y + by * n / 10,
                        0,
                    )
                onMain { root.dispatchTouchEvent(e) }
            }
            val e = MotionEvent.obtain(t0, t0 + ms + 200, MotionEvent.ACTION_UP, 300f, y + by, 0)
            onMain { root.dispatchTouchEvent(e) }
        }
        drag(60f, 2000)
        rest(600)
        assertTrue("a little isn't enough", d.isShowing)
        drag(600f, 300)
        until("closed") { !d.isShowing }
    }

    /** On the last frame a closing folder looks as its icon does right after. */
    @Test
    fun aFolderEndsAsItsIcon() {
        val f = folder(2, 2, 0, 1, 2)
        for (shape in listOf("circle", "squircle", "teardrop", "square")) for (preview in
            listOf("grid", "full")) {
            onMain {
                Prefs.folderShape.value = shape
                Prefs.folderPreview.value = preview
                h.sync()
            }
            rest(700)
            fun picture() = get {
                val b =
                    android.graphics.Bitmap.createBitmap(
                        h.width,
                        h.height,
                        android.graphics.Bitmap.Config.ARGB_8888,
                    )
                h.draw(android.graphics.Canvas(b))
                val v = h.viewOf(f) as IconView
                val at = IntArray(2)
                v.getLocationInWindow(at)
                val r = v.iconRect()
                android.graphics.Bitmap.createBitmap(
                    b,
                    at[0] + r.left.toInt(),
                    at[1] + r.top.toInt(),
                    r.width().toInt(),
                    r.height().toInt(),
                )
            }
            onMain { h.openFolder(f, h.viewOf(f)) }
            until("open") { (h.viewOf(f) as IconView).let { it.hollow && it.words == 0f } }
            rest(1500)
            onMain { h.folder!!.show(0f) }
            val before = picture()
            onMain { h.closeFolder(false) }
            rest(500)
            val after = picture()
            var off = 0
            for (x in 0 until after.width) for (y in 0 until after.height) {
                val p = before.getPixel(x, y)
                val q = after.getPixel(x, y)
                if (kotlin.math.abs((p ushr 24) - (q ushr 24)) > 60) off++
            }
            val share = off * 100f / (after.width * after.height)
            assertTrue("$shape $preview: $share% differs", share < 1.5f)
        }
        onMain {
            Prefs.folderShape.reset()
            Prefs.folderPreview.reset()
        }
    }

    /** Nothing passes over the app that a cover folder shows, or stays around it. */
    @Test
    fun aCoverFolderLeavesNoTrail() {
        val f = cover()
        onMain { h.openFolder(f, h.viewOf(f)) }
        until("open") { (h.viewOf(f) as IconView).let { it.hollow && it.words == 0f } }
        rest(1500)
        onMain {
            h.folder!!.show(.4f)
            val l = icons(h.folder!!)
            assertEquals(1f, l[0].alpha)
            assertTrue("over the others", l.drop(1).all { it.translationZ < l[0].translationZ })
            assertTrue("already gone", l.drop(1).all { it.alpha == 0f })
        }
        onMain { h.closeFolder(false) }
        rest()
    }

    @Test
    fun widgetNextToAWidgetOnlyMakesRoom() {
        val a = widget(0, 0)
        val b = widget(4, 4)
        put(a, b)
        val from = center(b)
        swipe(
            from.first,
            from.second,
            from.first,
            from.second - get { h.page(0).cellH } * 4,
            ms = 900,
            hold = 900,
            steps = 20,
        )
        until("dropped") { !h.drag.active }
        assertTrue(Store.items.none { it.kind == Kind.STACK })
        assertEquals(4 to 0, b.x to b.y)
    }

    @Test
    fun popupOpensOverTheHomeScreen() {
        val p = widget(0, 0).apply { container = Item.POPUP }
        val i = app(0).apply { y = 6 }
        put(p, i)
        onMain {
            i.swipeUp = "widget:${p.id}"
            p.widgetId = -5
        }
        val (x, y) = mid(i)
        swipe(x, y, x, y - 300)
        until("open") { h.popup != null }
        rest()
        assertEquals("not the drawer", 0f, h.drawer.open)
        tap(w - 8, t * .8f)
        until("a tap beside it closes it") { h.popup == null }
        onMain { p.widgetId = 0 }
    }

    /** Hours that begin an hour from now and last a minute. */
    private fun notNow(): PagesByTime.Rule {
        val t = java.util.Calendar.getInstance()
        val at =
            (t.get(java.util.Calendar.HOUR_OF_DAY) * 60 + t.get(java.util.Calendar.MINUTE) + 60) %
                (24 * 60 - 1)
        return PagesByTime.Rule(at, at + 1)
    }

    @Test
    fun hiddenPagesAreSkipped() {
        onMain {
            Prefs.pages.value = 3
            PagesByTime.set(1, notNow())
            h.sync()
        }
        rest()
        until("two show") { h.desk.seen == 2 }
        swipe(w * .8f, t * .5f, w * .2f, t * .5f)
        until("the third comes after the first") { h.desk.current == 2 && !h.desk.moving }
        assertEquals(1f, h.desk.pos)
        onMain { h.manage(true) }
        until("all are there to edit") { h.desk.seen == 3 }
        assertEquals(2, h.desk.current)
        onMain { h.manage(false) }
        until("and two again") { h.desk.seen == 2 }
        onMain { Prefs.pageRules.reset() }
    }

    @Test
    fun heldFolderNameIsSelected() {
        val f = folder(2, 2, 0, 1)
        onMain {
            f.title = "Two words"
            h.sync()
            h.openFolder(f, h.viewOf(f))
        }
        rest(1500)
        val name = get {
            all(h.folder!!).first { it is android.widget.EditText } as android.widget.EditText
        }
        val (x, y) = get { at(name) }
        held(x + name.width / 2f - 30 to y + name.height * .4f)
        until("a word is selected") { name.hasSelection() }
        assertTrue(get { h.folder != null })
        onMain { h.closeFolder(false) }
    }

    @Test
    fun folderNameComesBackBeforeItIsShut() {
        val f = folder(2, 2, 0, 1)
        onMain {
            f.title = "Name"
            h.sync()
        }
        val v = get { h.viewOf(f) as IconView }
        onMain { h.openFolder(f, v) }
        until("the name is in the open folder") { v.words == 0f && v.hollow }
        val seen = ArrayList<Float>()
        onMain { h.closeFolder() }
        until("shut") {
            seen += v.words
            !v.hollow
        }
        assertEquals(1f, get { v.words })
        assertEquals("never back", seen.sorted(), seen)
    }
}
