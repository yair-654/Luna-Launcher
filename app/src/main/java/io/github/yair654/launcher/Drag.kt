package io.github.yair654.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Drag and drop, from the long press to the drop. */
class Drag(private val home: HomeView) {
    var lifted: Item? = null
        private set

    val active
        get() = lifted != null

    /** What moves along with it, when several things were chosen. */
    var along = emptyList<Item>()
        private set

    private var item: Item? = null
    private var isNew = false
    private var pic: Bitmap? = null
    private var gx = 0f
    private var gy = 0f // from the finger to the picture's middle
    private var x = 0f
    private var y = 0f
    private var x0 = 0f
    private var y0 = 0f
    private var grow = 0f
    private var over: IconView? = null
    /** The widget it would make a stack with. */
    private var onto: View? = null
    private var plan: List<Box>? = null
    private var planPage: Page? = null
    private var pagesBefore = 1
    private var edge = 0
    private var barHot = -1
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val slop = android.view.ViewConfiguration.get(home.context).scaledTouchSlop

    private val show = Runnable {
        val p = planPage
        val l = plan
        if (p != null && l != null) p.preview = l.drop(1).associateBy { it.id }
    }
    private val turn =
        object : Runnable {
            override fun run() {
                if (!active || edge == 0) return
                val to = home.desk.beside(edge)
                if (to != null) {
                    clearPlan()
                    home.desk.go(home.desk.spotOf(home.desk.target) + edge)
                    Motion.buzz(home, false)
                }
                home.postDelayed(this, 750)
            }
        }
    private var leaving = false
    /**
     * Opens a folder when something is held over it, so it can be placed inside. Locked folders
     * stay closed and just take the item.
     */
    private val enterFolder = Runnable {
        val v = over
        val t = v?.item
        if (active && t != null && t.isFolder && !t.locked && home.folder == null) {
            v.inviting = 0f
            over = null
            clearPlan()
            setEdge(0)
            Motion.buzz(home, false)
            home.openFolder(t, v)
            home.folder?.refresh()
            home.invalidate()
        }
    }
    private val leaveFolder = Runnable {
        leaving = false
        if (active && home.folder != null) {
            home.closeFolder()
            look()
        }
    }

    /** Held long enough to be lifted, but not moved yet. */
    fun ready(v: View, fx: Float, fy: Float) {
        var tag = v.tag as? Item ?: (v as? IconView)?.item
        var app = (v as? IconView)?.app
        // Dragging out of the drawer copies, it doesn't move.
        if (tag?.container == Item.DRAWER) {
            item = null
            return
        }
        if (tag != null && Store.byId(tag.container)?.container == Item.DRAWER) {
            app = Apps.of(tag)
            tag = null
        }
        if (app?.secret == true) {
            item = null
            return
        }
        isNew = tag == null
        item =
            tag
                ?: app?.let {
                    Item(kind = Kind.APP, target = it.key.substringBefore('|'), user = it.serial)
                }
                ?: return
        x0 = fx
        y0 = fy
        x = fx
        y = fy
        val at = IntArray(2)
        val me = IntArray(2)
        v.getLocationInWindow(at)
        home.getLocationInWindow(me)
        if (v is IconView) {
            pic = v.snapshot()
            val r = v.iconRect()
            gx = at[0] - me[0] + r.centerX() - fx
            gy = at[1] - me[1] + r.centerY() - fy
        } else {
            pic = picture(v)
            gx = at[0] - me[0] + v.width / 2f - fx
            gy = at[1] - me[1] + v.height / 2f - fy
        }
    }

    /**
     * Something that isn't on the screen yet: a widget from the list, or an app's shortcut from its
     * menu.
     */
    fun take(i: Item, b: Bitmap, fx: Float, fy: Float) {
        item = i
        isNew = true
        pic = b
        gx = 0f
        gy = -b.height * .25f
        x0 = fx
        y0 = fy
        x = fx
        y = fy
        home.carry()
        lift()
    }

    private fun picture(v: View): Bitmap =
        Bitmap.createBitmap(
                v.width.coerceAtLeast(1),
                v.height.coerceAtLeast(1),
                Bitmap.Config.ARGB_8888,
            )
            .also {
                // Some widgets can't be drawn to a bitmap. Use a plain shape for those.
                try {
                    v.draw(Canvas(it))
                } catch (_: Exception) {
                    it.eraseColor(0x40FFFFFF)
                }
            }

    private fun lift() {
        val i = item ?: return
        if (Prefs.lockDesk.value && (isNew || i.container != Item.DRAWER)) {
            item = null
            home.act.say(words(R.string.the_home_screen_is))
            home.closeMenu()
            return
        }
        lifted = i
        along = home.several?.chosen?.filter { it !== i }.orEmpty()
        home.endSeveral()
        pagesBefore = Prefs.pages.value
        home.closeMenu()
        if (home.folder == null || isNew) home.closeFolder()
        home.drawer.slide(false)
        // An empty page to drop on, when the last one has something. It goes again if it isn't
        // used.
        if (
            Store.items.any { it.container == Item.DESK && it.screen == pagesBefore - 1 } &&
                pagesBefore < Prefs.pages.max
        )
            Prefs.pages.value = pagesBefore + 1
        home.sync()
        for (n in 0 until home.desk.count) home.page(n).lines = true
        Motion.run(
            160,
            step = {
                grow = it
                home.invalidate()
            },
        )
    }

    fun move(fx: Float, fy: Float) {
        x = fx
        y = fy
        if (!active) {
            if (item != null && hypot(x - x0, y - y0) > slop * 1.3f) lift() else return
        }
        if (!active) return
        look()
        home.invalidate()
    }

    private val cx
        get() = x + gx

    private val cy
        get() = y + gy

    private val barHeight
        get() = home.bars.top + 58.dp

    /** What can be done by letting go at the top of the screen. */
    private val bar: List<Int>
        get() {
            val i = lifted ?: return emptyList()
            val app = if (i.kind == Kind.APP && along.isEmpty()) Apps.of(i) else null
            return listOf(if (isNew) R.string.cancel else R.string.remove) +
                if (app != null && home.act.canUninstall(app)) listOf(R.string.uninstall)
                else emptyList()
        }

    private fun look() {
        val i = lifted ?: return
        // In an open folder only the order changes.
        home.folder?.let { f ->
            if (f.contains(x, y)) {
                leaving = false
                home.removeCallbacks(leaveFolder)
                f.hover(i, cx, cy)
            } else {
                f.unhover()
                if (!leaving) {
                    leaving = true
                    home.postDelayed(leaveFolder, 280)
                }
            }
            return
        }
        barHot =
            if (y < barHeight)
                (x / (home.width / bar.size.coerceAtLeast(1))).toInt().coerceIn(0, bar.size - 1)
            else -1
        if (barHot >= 0) {
            notOver()
            clearPlan()
            setEdge(0)
            return
        }
        val inDock = home.dockOn && !i.isWidget && y > home.dock.top
        setEdge(if (inDock) 0 else if (x < 22.dp) -1 else if (x > home.width - 22.dp) 1 else 0)
        if (home.desk.moving && !inDock) {
            notOver()
            clearPlan()
            return
        }
        val pager = if (inDock) home.dock else home.desk
        val page = pager.getChildAt(pager.current) as? Page ?: return
        val py = cy - pager.top
        // Over the middle of an app: a folder with it. Over a folder: into it.
        val target =
            if (i.isWidget || i.isFolder) null
            else
                page.views().filterIsInstance<IconView>().firstOrNull { v ->
                    val t = v.item!!
                    if (t === i || t in along) return@firstOrNull false
                    // Measure from its saved place and not from where it moved to, or it keeps
                    // running away from the finger.
                    val at = page.rect(t.box)
                    val r = v.iconRect()
                    hypot(at.left + r.centerX() - cx, at.top + r.centerY() - py) <
                        r.width() * (if (t.isFolder) .5f else .36f)
                }
        if (target !== over) {
            over?.inviting = 0f
            over = target
            home.removeCallbacks(enterFolder)
            if (target?.item?.isFolder == true) home.postDelayed(enterFolder, 650)
            if (target != null) {
                clearPlan()
                Motion.run(140, step = { if (over === target) target.inviting = it })
                Motion.buzz(home, false)
            }
        }
        if (over != null) return
        val under = if (i.isWidget) page.views().lastOrNull { covers(page, it, i, py) } else null
        if (under !== onto) {
            onto = under
            if (under != null) {
                clearPlan()
                Motion.buzz(home, false)
            }
        }
        if (onto != null) return
        val w = i.w
        val h = if (inDock) 2 else i.h
        val step = if (Prefs.halfCells.value) 1 else 2
        fun snap(v: Float, max: Int) =
            ((v / step).roundToInt() * step).coerceIn(0, max.coerceAtLeast(0))
        val bx = snap((cx - page.padL) / page.cellW - w / 2f, page.cols * 2 - w)
        // An icon is held by its picture, which sits a little above its cell's middle when it has a
        // name.
        val by = snap((py - page.padT) / page.cellH - h / 2f, page.rows * 2 - h)
        val b = Box(i.id, bx, by, w, h)
        if (planPage === page && plan?.first() == b) return
        val all =
            Store.on(page.container, page.index).filter { it !== i && it !in along }.map { it.box }
        val free = Prefs.overlap.value && i.isWidget && b.inside(page.cols, page.rows)
        val p = if (free) listOf(b) else Grid.push(all, b, page.cols, page.rows)
        home.removeCallbacks(show)
        if (planPage !== page)
            planPage?.let {
                it.preview = emptyMap()
                it.ghost = null
            }
        planPage = page
        plan = p
        page.ghost = if (p == null) null else b
        // Wait before moving things away, so dragging across the page doesn't shuffle everything.
        if (p == null || p.size == 1) page.preview = emptyMap() else home.postDelayed(show, 240)
    }

    /**
     * Whether the held widget's middle is on the middle of this one. Nearer its edges it only makes
     * room. Where widgets may overlap nothing makes room, and covering most of one is enough, or
     * they would look like a stack without being one.
     */
    private fun covers(page: Page, v: View, i: Item, py: Float): Boolean {
        val t = page.itemOf(v)
        if (!t.isWidget || t === i) return false
        val r = page.rect(t.box)
        if (Prefs.overlap.value) {
            val w = i.w * page.cellW
            val h = i.h * page.cellH
            val both = RectF(cx - w / 2, py - h / 2, cx + w / 2, py + h / 2)
            val larger = maxOf(w * h, r.width() * r.height())
            if (both.intersect(r) && both.width() * both.height() > larger / 2) return true
        }
        r.inset(r.width() * .28f, r.height() * .28f)
        return r.contains(cx, py)
    }

    private fun notOver() {
        home.removeCallbacks(enterFolder)
        onto = null
        over?.inviting = 0f
        over = null
    }

    private fun setEdge(e: Int) {
        if (e == edge) return
        edge = e
        home.removeCallbacks(turn)
        if (e != 0) home.postDelayed(turn, 480)
    }

    private fun clearPlan() {
        home.removeCallbacks(show)
        planPage?.let {
            it.preview = emptyMap()
            it.ghost = null
        }
        planPage = null
        plan = null
    }

    fun drop() {
        // Dropped while the page was still scrolling: jump to it.
        if (active && home.desk.moving) {
            home.desk.jump(home.desk.target)
            look()
        }
        home.removeCallbacks(enterFolder)
        // Dropped outside a folder that is still closing: it goes on the home screen.
        if (active)
            home.folder
                ?.takeIf { !it.contains(x, y) }
                ?.let {
                    it.unhover()
                    home.closeFolder()
                    look()
                }
        val i = lifted
        if (i == null) {
            // Held and let go in place: a widget shows its frame.
            item?.takeIf { it.isWidget && !isNew && !Prefs.lockDesk.value }?.let { home.resize(it) }
            item = null
            pic = null
            return
        }
        val hot = barHot
        val does = bar
        val into = over?.item
        val stack = onto?.let { it.tag as Item }
        val more = along
        val page = planPage
        val p = plan
        val f = home.folder
        val was = i.container
        val oldFolder = Store.byId(was)
        when {
            hot >= 0 -> {
                finish()
                if (does[hot] == R.string.uninstall) Apps.of(i)?.let { home.act.uninstall(it) }
                else if (does[hot] == R.string.remove) home.remove(listOf(i) + more)
                return
            }
            f != null -> {
                f.unhover()
                f.settle(i, cx, cy)
                more.forEach { join(f.item, it) }
                if (i.kind == Kind.SHORTCUT && was != i.container)
                    Apps.pinShortcuts(i.target, i.user)
            }
            into != null -> {
                putInto(into, i)
                Store.byId(i.container)?.let { t -> more.forEach { join(t, it) } }
            }
            stack != null -> {
                val on = Stacks.put(i, stack)
                val new = isNew
                finish()
                if (new) home.act.setUp(i) else home.resize(on)
                return
            }
            page != null && p != null -> {
                // How far each was from this one, to keep the form they had together.
                val apart =
                    more.map {
                        if (it.container == i.container && it.screen == i.screen)
                            it.x - i.x to it.y - i.y
                        else 0 to 0
                    }
                more.forEach { it.screen = -1 }
                val here = Store.on(page.container, page.index)
                val moved =
                    p.drop(1).mapNotNull { b ->
                        here
                            .firstOrNull { it.id == b.id }
                            ?.also {
                                it.x = b.x
                                it.y = b.y
                            }
                    }
                if (moved.isNotEmpty()) Store.save(*moved.toTypedArray())
                i.container = page.container
                i.screen = page.index
                i.x = p[0].x
                i.y = p[0].y
                if (was != page.container) i.rank = 0
                if (page.container == Item.DOCK) {
                    i.w = 2
                    i.h = 2
                }
                if (i.kind == Kind.WIDGET && isNew) {
                    finish()
                    home.act.setUp(i)
                    return
                }
                Store.save(i)
                follow(i, more, apart)
                if (i.kind == Kind.SHORTCUT && isNew) Apps.pinShortcuts(i.target, i.user)
            }
            else -> {
                if (!isNew || planPage != null) home.act.say(words(R.string.theres_no_room_for))
            }
        }
        if (oldFolder != null && i.container != was) Store.tidyFolder(oldFolder)
        val stay = i.isWidget && !isNew
        finish()
        if (stay) home.resize(i)
    }

    /** Into a folder too, unless it is a folder itself: that one stays where it was. */
    private fun join(folder: Item, i: Item) {
        if (i.isFolder) return
        i.rank = (Store.inside(folder).maxOfOrNull { it.rank } ?: -1) + 1
        i.container = folder.id
        i.w = 2
        i.h = 2
        Store.save(i)
    }

    /** The others go to where they were beside the one that was held, or the nearest free place. */
    private fun follow(first: Item, more: List<Item>, apart: List<Pair<Int, Int>>) {
        for ((i, by) in more.zip(apart)) {
            val dock = first.container == Item.DOCK
            val cols = if (dock) Prefs.dockCols.value else Prefs.deskCols.value
            val rows = if (dock) 1 else Prefs.deskRows.value
            if (dock) {
                i.w = 2
                i.h = 2
            }
            fun near(step: Int) =
                Grid.nearest(
                    Store.on(first.container, first.screen).map { it.box },
                    i.id,
                    (first.x + by.first).coerceIn(0, (cols * 2 - i.w).coerceAtLeast(0)),
                    (first.y + by.second).coerceIn(0, (rows * 2 - i.h).coerceAtLeast(0)),
                    i.w,
                    i.h,
                    cols,
                    rows,
                    step,
                )
            // In line with it, and between the others only when that is all there is.
            val spot = near(2) ?: near(1)
            if (spot != null) {
                i.container = first.container
                i.screen = first.screen
                i.x = spot.x
                i.y = spot.y
            } else Store.placeAnywhere(i, if (dock) home.desk.current else first.screen)
            Store.save(i)
        }
    }

    private fun putInto(t: Item, i: Item) {
        if (t.isFolder) {
            i.rank = (Store.inside(t).maxOfOrNull { it.rank } ?: -1) + 1
            i.container = t.id
            i.w = 2
            i.h = 2
            Store.save(i)
        } else {
            val f =
                Item(
                        kind = Kind.FOLDER,
                        container = t.container,
                        screen = t.screen,
                        x = t.x,
                        y = t.y,
                        w = t.w,
                        h = t.h,
                    )
                    .apply { cover = Prefs.folderCover.value }
            Store.save(f)
            t.container = f.id
            t.rank = 0
            i.container = f.id
            i.rank = 1
            i.w = 2
            i.h = 2
            Store.save(t, i)
        }
        if (i.kind == Kind.SHORTCUT) Apps.pinShortcuts(i.target, i.user)
    }

    fun cancel() {
        if (active) finish()
        else {
            item = null
            pic = null
        }
    }

    private fun finish() {
        home.removeCallbacks(turn)
        home.removeCallbacks(leaveFolder)
        home.removeCallbacks(enterFolder)
        leaving = false
        edge = 0
        barHot = -1
        over?.inviting = 0f
        over = null
        clearPlan()
        lifted = null
        along = emptyList()
        item = null
        pic = null
        grow = 0f
        // The spare page stays only when something was put on it.
        if (
            Prefs.pages.value > pagesBefore &&
                Store.items.none { it.container == Item.DESK && it.screen >= pagesBefore }
        ) {
            Prefs.pages.value = pagesBefore
            if (home.desk.target >= pagesBefore) home.desk.jump(pagesBefore - 1)
        }
        home.sync()
        home.drawer.refresh()
        for (n in 0 until home.desk.count) home.page(n).lines = false
        home.invalidate()
    }

    fun draw(c: Canvas) {
        val b = pic ?: return
        if (!active) return
        if (home.folder == null) {
            val does = bar
            val h = barHeight.toFloat()
            val w = home.width / does.size.toFloat()
            pen.alpha = 255
            for ((n, s) in does.withIndex()) {
                pen.color =
                    if (n == barHot) (if (s == R.string.cancel) Color.WHITE else 0xFFE5484D.toInt())
                    else 0xE61C1F22.toInt()
                pen.alpha = (Color.alpha(pen.color) * grow).toInt()
                val g = 6f.dp
                c.drawRoundRect(
                    n * w + (if (n == 0) 12.dp.toFloat() else g),
                    home.bars.top + 4f.dp,
                    (n + 1) * w - (if (n == does.size - 1) 12.dp.toFloat() else g),
                    h,
                    27f.dp,
                    27f.dp,
                    pen,
                )
                pen.color =
                    if (n == barHot && s == R.string.cancel) 0xFF15181C.toInt() else Color.WHITE
                pen.alpha = (255 * grow).toInt()
                pen.textAlign = Paint.Align.CENTER
                pen.textSize = 15f.dp
                pen.typeface = Type.of(home.context, 600)
                c.drawText(words(s), (n + .5f) * w, (home.bars.top + 4.dp + h) / 2 + 5.dp, pen)
            }
        }
        val i = lifted!!
        onto?.let { drawStack(c, it) }
        val k =
            if (onto != null) .7f
            else if (i.isWidget) 1f else (1 + .14f * grow) * (if (over != null) .8f else 1f)
        val w = b.width * k
        val h = b.height * k
        pen.color = Color.BLACK
        pen.alpha = if (i.isWidget) 200 else 235
        c.drawBitmap(b, null, RectF(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), pen)
        if (along.isNotEmpty()) {
            val r = 13f.dp
            val x = cx + w / 2 - r * .5f
            val y = cy - h / 2 + r * .5f
            pen.color = Color.WHITE
            pen.alpha = 255
            c.drawCircle(x, y, r, pen)
            label(c, "${along.size + 1}", x, y, 0xFF15181C.toInt())
        }
    }

    private fun label(c: Canvas, s: String, x: Float, y: Float, color: Int) {
        pen.color = color
        pen.textAlign = Paint.Align.CENTER
        pen.textSize = 14f.dp
        pen.typeface = Type.of(home.context, 600)
        c.drawText(s, x, y - (pen.ascent() + pen.descent()) / 2, pen)
    }

    /** The widget below lights up and says what letting go would do. */
    private fun drawStack(c: Canvas, v: View) {
        val r = (v.parent as Page).rect((v.tag as Item).box)
        val q = Prefs.widgetRound.value.dp + 2f.dp
        pen.color = 0x73FFFFFF
        c.drawRoundRect(r, q, q, pen)
        val s = words(if (v is StackView) R.string.add_to_the_stack else R.string.stack_them)
        pen.textSize = 14f.dp
        pen.typeface = Type.of(home.context, 600)
        val w = pen.measureText(s) / 2 + 16.dp
        // Over the widget, as the finger and what it holds cover its middle.
        val y = if (r.top - 24.dp > barHeight) r.top - 24.dp else r.bottom + 24.dp
        pen.color = 0xE61C1F22.toInt()
        c.drawRoundRect(r.centerX() - w, y - 17.dp, r.centerX() + w, y + 17.dp, 17f.dp, 17f.dp, pen)
        label(c, s, r.centerX(), y, Color.WHITE)
    }
}
