package io.github.yair654.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The live preview at the top of a settings page: the user's own home screen and wallpaper, built
 * from the real pages and icons. Sample apps stand in for what isn't there. [show] gets the setting
 * that changed and plays its animation if it has one.
 */
@SuppressLint("ViewConstructor")
class Preview(
    private val act: Activity,
    private val ui: Ui,
    private val of: String,
    /** Whether the window it is in can be looked through to the wallpaper. */
    private val see: Boolean = true,
) : ViewGroup(act) {
    /** A small phone and a close-up are two panels; the others are one. */
    private val two = of in setOf("home", "drawer", "icons", "look")
    private val metrics = resources.displayMetrics
    private val screenW = minOf(metrics.widthPixels, metrics.heightPixels)
    private val screenH =
        maxOf(metrics.widthPixels, metrics.heightPixels).coerceAtMost((screenW * 2.17f).toInt())
    private val tall = if (resources.configuration.screenHeightDp > 720) 216.dp else 176.dp
    /**
     * Empty for a moment when Android starts the launcher again straight in settings: then this
     * waits, and is shown again once they are read.
     */
    private var apps = emptyList<AppInfo>()
    private val stage = if (of in setOf("home", "dock", "icons", "look")) Stage() else null
    private val list = if (of == "drawer") DrawerStage() else null
    private val near = Near()
    private val folder = if (of == "folders") OpenFolder() else null
    private val widgets = if (of == "widgets") Page(act, 0, 0) else null
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private var key = ""
    /** The user's widgets as still pictures; they are the same all the time this is in view. */
    private val stills = HashMap<Long, Bitmap?>()

    init {
        setWillNotDraw(false)
        layoutDirection = LAYOUT_DIRECTION_LTR
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        if (!two) {
            outlineProvider = round(24f.dp)
            clipToOutline = true
        }
        listOfNotNull(stage, list, folder, widgets).forEach { addView(it) }
        if (of != "dock" && of != "widgets") addView(near)
        show("")
    }

    /** The apps, or their icons, changed: the same again, without moving. */
    fun refresh() = show(key, false)

    fun show(k: String, move: Boolean = true) {
        key = k
        apps = Apps.visible.filter { !it.work }.ifEmpty { Apps.visible }
        if (apps.isEmpty()) return
        if (widgets?.childCount == 0)
            widgets.apply {
                lines = true
                val own =
                    Store.items
                        .filter { it.kind == Kind.WIDGET && it.container == Item.DESK }
                        .filter { still(it) != null }
                        .sortedByDescending { it.w * it.h }
                addView(own.getOrNull(0)?.let { Still(it, true) } ?: Sample(0))
                addView(own.getOrNull(1)?.let { Still(it, true) } ?: Sample(1))
                addView(icon(2))
                addView(icon(3))
            }
        if (
            k in
                setOf(
                    "icon_pack",
                    "icon_shape",
                    "icon_reshape",
                    "icon_one_color",
                    "icon_one_color_rest",
                )
        )
            Icons.clear()
        stage?.show()
        list?.show()
        near.show()
        folder?.show()
        widgets?.apply {
            cols = 4
            rows = 2
            padL = 14.dp
            padR = 14.dp
            padT = 10.dp
            padB = 10.dp
            val over = Prefs.overlap.value
            val at =
                listOf(
                    Box(1, 0, 0, 4, 4),
                    if (over) Box(2, 3, 1, 4, 2) else Box(2, 4, 0, 4, 2),
                    Box(3, 4, if (over) 3 else 2, 2, 2).let {
                        if (over) Box(3, 9, 9, 2, 2) else it
                    },
                    if (over) Box(4, 9, 9, 2, 2) else Box(4, 6, 2, 2, 2),
                )
            views().forEachIndexed { n, v ->
                v.tag =
                    Item(
                        id = n + 1L,
                        kind = Kind.APP,
                        x = at[n].x,
                        y = at[n].y,
                        w = at[n].w,
                        h = at[n].h,
                    )
                v.invalidateOutline()
                v.invalidate()
                (v as? IconView)?.bind(
                    app(n),
                    Look.desk().let { Look(minOf(it.icon, 52.dp), true, 12, Color.WHITE, true) },
                )
            }
            requestLayout()
        }
        requestLayout()
        invalidate()
        // After the home screen behind has taken the change in, or a busy phone would skip the
        // movement.
        if (move && k.isNotEmpty() && isAttachedToWindow)
            post { if (key == k && isAttachedToWindow) play(k) }
    }

    private fun app(n: Int): AppInfo = apps[n % apps.size]

    /** Null when the home screen isn't there to take it from, or the widget can't be drawn. */
    private fun still(i: Item): Bitmap? =
        stills.getOrPut(i.id) {
            val v = HomeActivity.now?.home?.viewOf(i)?.takeIf { it.width > 0 && it.height > 0 }
            v?.let {
                try {
                    Bitmap.createBitmap(it.width / 2, it.height / 2, Bitmap.Config.ARGB_8888)
                        .also { b ->
                            val c = Canvas(b)
                            c.scale(.5f, .5f)
                            it.draw(c)
                        }
                } catch (_: Exception) {
                    null
                }
            }
        }

    /** The apps and folders of the main page, as they are read. */
    private val ownIcons
        get() =
            Store.on(Item.DESK, Prefs.defaultPage.value)
                .filter { !it.isWidget }
                .sortedWith(compareBy({ it.y }, { it.x }))

    /** One that may be shown open: what is in a locked one stays there. */
    private val ownFolder
        get() =
            Store.items.firstOrNull {
                it.isFolder &&
                    it.container != Item.DRAWER &&
                    !it.locked &&
                    !it.cover &&
                    Store.inside(it).size > 1
            }

    private fun icon(n: Int) =
        IconView(act).apply {
            isClickable = false
            isFocusable = false
            bind(app(n), Look.desk())
        }

    private fun round(r: Float) =
        object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) =
                o.setRoundRect(0, 0, v.width, v.height, r)
        }

    // Not touchable.
    override fun onInterceptTouchEvent(e: MotionEvent) = true

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        setMeasuredDimension(w, tall)
        if (apps.isEmpty()) return
        fun full(v: View, a: Int, b: Int) =
            v.measure(
                MeasureSpec.makeMeasureSpec(a, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(b, MeasureSpec.EXACTLY),
            )
        stage?.let { full(it, screenW, screenH) }
        list?.let { full(it, screenW, screenH) }
        widgets?.let { full(it, w, tall) }
        folder?.let { full(it, it.wide, it.high) }
        full(near, room(w), tall)
    }

    private val phoneW
        get() = (screenW * tall / screenH.toFloat()).roundToInt()

    private fun room(w: Int) =
        when (of) {
            "home",
            "drawer",
            "icons",
            "look" -> w - phoneW - 10.dp
            "folders" -> 120.dp
            else -> w
        }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        if (apps.isEmpty()) return
        fun put(v: View, x: Float, y: Float, s: Float) {
            v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            v.pivotX = 0f
            v.pivotY = 0f
            v.scaleX = s
            v.scaleY = s
            v.translationX = x
            v.translationY = y
        }
        val phone = stage ?: list
        if (of == "dock") {
            val s = w / screenW.toFloat()
            put(stage!!, 0f, tall - screenH * s, s)
        } else phone?.let { put(it, 0f, 0f, phoneW / screenW.toFloat()) }
        widgets?.layout(0, 0, w, tall)
        near.layout(w - near.measuredWidth, 0, w, tall)
        folder?.let {
            near.layout(0, 0, near.measuredWidth, tall)
            val left = near.measuredWidth.toFloat()
            val s = minOf(1f, (w - left - 14.dp) / it.wide, (tall - 20f.dp) / it.high)
            put(it, left + (w - left - 14.dp - it.wide * s) / 2, (tall - it.high * s) / 2, s)
        }
    }

    override fun onDraw(c: Canvas) {
        if (!two) wall(c, width.toFloat(), height.toFloat(), 0f)
    }

    /**
     * The wallpaper, seen through the window: Android shows it there, and gives it to no app. For
     * settings about bright wallpapers it is a bright sky, and a dark one where there is no window
     * to look through.
     */
    private fun wall(c: Canvas, w: Float, h: Float, shift: Float) {
        val day = key in setOf("desk_label_shadow", "top_shade")
        if (!day && c.isHardwareAccelerated && see) {
            c.drawColor(0, android.graphics.PorterDuff.Mode.CLEAR)
            return
        }
        pen.color = Color.BLACK
        pen.shader =
            LinearGradient(
                0f,
                0f,
                w * .4f,
                h,
                if (day) 0xFFF4EFE6.toInt() else 0xFF22324A.toInt(),
                if (day) 0xFFBFD3E0.toInt() else 0xFF45617C.toInt(),
                Shader.TileMode.CLAMP,
            )
        c.drawRect(0f, 0f, w, h, pen)
        pen.shader = null
        val x = -shift * w * .35f
        pen.color = if (day) 0xFFFFFFFF.toInt() else 0x2EFFFFFF
        c.drawCircle(w * .86f + x, h * .15f, minOf(w, h) * .1f, pen)
        pen.color = if (day) 0x59708FA3 else 0x33101C2C
        c.drawPath(
            Path().apply {
                moveTo(-w + x, h)
                lineTo(-w + x, h * .78f)
                cubicTo(-w * .3f + x, h * .55f, w * .2f + x, h * .95f, w * .7f + x, h * .74f)
                cubicTo(w * 1.1f + x, h * .58f, w * 1.4f + x, h * .8f, w * 2f + x, h * .7f)
                lineTo(w * 2f + x, h)
                close()
            },
            pen,
        )
    }

    private fun play(k: String) {
        val p =
            when (k) {
                "desk_effect",
                "desk_infinite",
                "indicator",
                "wallpaper_scroll" -> stage?.desk
                "dock_pages",
                "dock_infinite" -> stage?.dock?.takeIf { it.count > 1 }
                "drawer_effect",
                "drawer_infinite" -> list?.pager
                else -> null
            }
        if (p != null) {
            val a = if (p === stage?.desk) stage.main else 0
            val b = if (a + 1 < p.count) a + 1 else maxOf(0, a - 1)
            removeCallbacks(back)
            back =
                if (k.endsWith("infinite")) {
                    // Past the last page: round to the first, or a push that gives a little and
                    // comes back.
                    p.jump(p.count - 1)
                    Runnable {
                        if (p.loop) p.go(p.count)
                        else {
                            p.grab()
                            Motion.run(
                                260,
                                step = { p.drag(-p.width * .5f * it) },
                                end = {
                                    p.release(0f)
                                    back = Runnable { p.go(a) }
                                    postDelayed(back, 600)
                                },
                            )
                        }
                    }
                } else {
                    if (p.pos != a.toFloat()) p.jump(a)
                    Runnable {
                        if (p.current == a) {
                            p.go(b)
                            postDelayed(back, (700 * 100L / Prefs.speed.value).coerceAtLeast(500))
                        } else p.go(a)
                    }
                }
            postDelayed(back, if (k.endsWith("infinite")) 350 else 60)
        }
        if (k == "speed" || k == "glass" || k == "glass_strength") stage?.cover(k == "speed")
        if (k == "open_anim") stage?.launch()
    }

    private var back = Runnable {}

    override fun onDetachedFromWindow() {
        removeCallbacks(back)
        super.onDetachedFromWindow()
    }

    /** The home screen at its full size, drawn small. */
    private inner class Stage : ViewGroup(act) {
        val desk = Pager(act)
        val dock = Pager(act)
        /** Where the main page is among the ones here. */
        var main = 0
            private set

        private val dots = Indicator(act, desk)
        private val bar = 32.dp
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
        private var sheet = 0f
        private var opened = 0f
        private var how = ""
        private val slide =
            Spring(this, 300f) {
                sheet = it
                blur()
                invalidate()
            }
        private var foot = 0
        private var dockH = 0
        private var hold = Runnable {}

        init {
            setWillNotDraw(false)
            outlineProvider = round(60f.dp)
            clipToOutline = true
            addView(desk)
            addView(dots)
            addView(dock)
        }

        fun show() {
            val c = Prefs.deskCols.value
            val r = Prefs.deskRows.value
            fillDesk(c, r)
            dockH =
                if (!Prefs.dock.value) 0
                else
                    Look.dock().let {
                        it.icon +
                            (if (it.label) (it.sp * metrics.scaledDensity * 1.35f).toInt() + 5.dp
                            else 0)
                    } + Prefs.dockPadV.value.dp * 2 + Prefs.dockBottom.value.dp
            foot = 16.dp + if (Prefs.homeSearch.value == "below") 60.dp else 0
            val over = if (Prefs.homeSearch.value == "above") 60.dp else 0
            val many = Prefs.dockCols.value
            val row = (0 until many).map { sample(Box(0, it * 2, 0, 2, 2)) }
            fill(
                dock,
                if (Store.items.none { it.container == Item.DOCK })
                    (0 until Prefs.dockPages.value).map { row }
                else
                    (0 until Prefs.dockPages.value).map { p ->
                        // A page of the dock that was just added has nothing on it yet.
                        placed(Store.on(Item.DOCK, p), many, 1).ifEmpty {
                            if (key == "dock_pages" || key == "dock_infinite") row else emptyList()
                        }
                    },
            )
            desk.effect = Prefs.deskEffect.value
            desk.loop = Prefs.deskInfinite.value
            dock.loop = Prefs.dockInfinite.value
            dock.visibility = if (dockH > 0) VISIBLE else INVISIBLE
            dots.visibility = if (Prefs.indicator.value == "none") INVISIBLE else VISIBLE
            val look = Look.desk()
            val low = Look.dock()
            var n = 0
            for (p in pages(desk)) {
                p.cols = c
                p.rows = r
                p.padL = Prefs.padSide.value.dp
                p.padR = p.padL
                p.padT = bar + Prefs.padTop.value.dp
                p.padB =
                    foot +
                        dockH +
                        over +
                        (if (Prefs.indicator.value == "none") 0 else 18.dp) +
                        Prefs.padBottom.value.dp
                dress(p, look) { app(n++) }
                p.requestLayout()
            }
            n = apps.size / 2
            for (p in pages(dock)) {
                p.cols = Prefs.dockCols.value
                p.rows = 1
                val inset = if (Prefs.dockStyle.value == "panel") 10 else 0
                p.padL = (Prefs.dockPadSide.value + inset).dp
                p.padR = p.padL
                p.padT = Prefs.dockPadV.value.dp
                p.padB = foot + Prefs.dockBottom.value.dp + Prefs.dockPadV.value.dp
                dress(p, low) { app(n++) }
                p.requestLayout()
            }
            desk.onMove = {
                dots.invalidate()
                if (Prefs.wallpaperScroll.value) {
                    moveWallpaper(it)
                    invalidate()
                }
            }
            if (key != "glass" && key != "glass_strength" && key != "speed") {
                slide.stop()
                sheet = 0f
                blur()
            }
            requestLayout()
            invalidate()
            dots.invalidate()
        }

        private fun pages(p: Pager) = (0 until p.count).map { p.getChildAt(it) as Page }

        /** The user's pages, or sample ones when there is nothing on them yet. */
        private fun fillDesk(c: Int, r: Int) {
            val real = Store.items.any { it.container == Item.DESK }
            val half = key == "half_cells" && Prefs.halfCells.value && c > 2
            if (!real || key == "half_cells") {
                main = 0
                fill(
                    desk,
                    (0..1).map { page ->
                        // Half steps show as one row that stands between the others.
                        val l = ArrayList<Item>()
                        for (y in 0 until r) for (x in 0 until c) if (page == 0 || y >= r - 2) {
                            val moved = half && page == 0 && y == r / 2
                            if (!moved) l += sample(Box(0, x * 2, y * 2, 2, 2))
                            else if (x < c - 1) l += sample(Box(0, x * 2 + 1, y * 2, 2, 2))
                        }
                        l
                    },
                )
                if (desk.pos > 1f) desk.jump(0)
                return
            }
            val from = desk.count == 0
            val away = PagesByTime.hidden()
            val all = (0 until Prefs.pages.value).filter { it !in away }
            val at = all.indexOf(Prefs.defaultPage.value).coerceAtLeast(0)
            // A few around the main one are enough, and keep this quick.
            val some = all.subList((at - 2).coerceAtLeast(0), minOf(all.size, at + 4))
            main = some.indexOf(all[at])
            val pages = some.map { placed(Store.on(Item.DESK, it), c, r) }.toMutableList()
            val moves = setOf("desk_effect", "desk_infinite", "indicator", "wallpaper_scroll")
            if (pages.size == 1 && key in moves)
                pages += (0 until c).map { sample(Box(0, it * 2, (r - 1) * 2, 2, 2)) }
            fill(desk, pages)
            if (from || desk.pos > desk.count - 1) desk.jump(main)
        }

        private fun sample(b: Box) =
            Item(id = SAMPLE, kind = Kind.APP, x = b.x, y = b.y, w = b.w, h = b.h)

        /**
         * Copies of these, each where it would be in a grid of this size. While a slider is still
         * moving nothing on the home screen itself changes.
         */
        private fun placed(l: List<Item>, c: Int, r: Int): List<Item> {
            val copies =
                l.sortedWith(compareBy({ it.rank }, { it.id })).map {
                    it.copy().apply {
                        w = w.coerceAtMost(c * 2)
                        h = h.coerceAtMost(r * 2)
                    }
                }
            val (stay, move) = copies.partition { it.box.inside(c, r) }
            val done = stay.toMutableList()
            for (i in move) Grid.first(done.map { it.box }, i.id, i.w, i.h, c, r)?.let {
                i.x = it.x
                i.y = it.y
                done += i
            }
            return done
        }

        /** The same views again where they can stay, as this runs at every step of a slider. */
        private fun fill(p: Pager, all: List<List<Item>>) {
            while (p.count > all.size) p.removeViewAt(p.count - 1)
            while (p.count < all.size) p.addView(Page(act, 0, p.count))
            for ((page, l) in pages(p).zip(all)) {
                val old = page.views()
                val same =
                    old.size == l.size &&
                        old.zip(l).all { (v, i) ->
                            if (i.isWidget) v is Still && v.item.id == i.id else v is IconView
                        }
                if (!same) {
                    page.removeAllViews()
                    for (i in l) page.addView(if (i.isWidget) Still(i) else icon(0))
                }
                page.views().zip(l).forEach { (v, i) -> v.tag = i }
            }
        }

        private fun dress(p: Page, look: Look, sample: () -> AppInfo) {
            for (v in p.views()) {
                val i = v.tag as Item
                if (v is IconView) if (i.id == SAMPLE) v.bind(sample(), look) else v.bind(i, look)
                v.invalidateOutline()
            }
        }

        private fun moveWallpaper(p: Float) {
            if (!see || windowToken == null || desk.count < 2) return
            try {
                android.app.WallpaperManager.getInstance(act)
                    .setWallpaperOffsets(windowToken, (p / (desk.count - 1)).coerceIn(0f, 1f), .5f)
            } catch (_: Exception) {}
        }

        override fun onMeasure(ws: Int, hs: Int) {
            setMeasuredDimension(screenW, screenH)
            fun m(v: View, h: Int) =
                v.measure(
                    MeasureSpec.makeMeasureSpec(screenW, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
                )
            m(desk, screenH)
            m(dock, dockH + foot)
            m(dots, 18.dp)
        }

        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
            desk.layout(0, 0, screenW, screenH)
            dock.layout(0, screenH - dockH - foot, screenW, screenH)
            val y = screenH - dockH - foot - if (Prefs.homeSearch.value == "above") 60.dp else 0
            dots.layout(0, y - 18.dp, screenW, y)
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            wall(c, w, h, if (Prefs.wallpaperScroll.value) desk.pos else 0f)
            if (Prefs.topShade.value) {
                brush.shader =
                    LinearGradient(0f, 0f, 0f, bar * 1.6f, 0x66000000, 0, Shader.TileMode.CLAMP)
                c.drawRect(0f, 0f, w, bar * 1.6f, brush)
                brush.shader = null
            }
            if (!Prefs.hideStatus.value) {
                brush.color = Color.WHITE
                brush.textSize = 15f.dp
                brush.typeface = Type.of(act, 600)
                c.drawText("12:30", 22f.dp, 22f.dp, brush)
                c.drawRoundRect(RectF(w - 46.dp, 11f.dp, w - 22.dp, 22f.dp), 3f.dp, 3f.dp, brush)
                c.drawCircle(w - 58.dp, 16.5f.dp, 5f.dp, brush)
            }
            if (dockH > 0)
                HomeView.dockBack(c, brush, w, h, h - dockH - foot, 0f, 0f, foot.toFloat(), 1f)
        }

        override fun dispatchDraw(c: Canvas) {
            super.dispatchDraw(c)
            val w = width.toFloat()
            val h = height.toFloat()
            if (Prefs.homeSearch.value != "none") {
                val low =
                    if (Prefs.homeSearch.value == "below") h - 24.dp else h - dockH - foot - 6.dp
                brush.color = ui.p.card and 0xFFFFFF or (0xEB shl 24)
                c.drawRoundRect(RectF(20f.dp, low - 48.dp, w - 20.dp, low), 24f.dp, 24f.dp, brush)
                brush.color = ui.p.soft
                brush.textSize = 16f.dp
                brush.typeface = Type.of(act, 400)
                c.drawText(words(R.string.search), 52f.dp, low - 18.dp, brush)
                brush.style = Paint.Style.STROKE
                brush.strokeWidth = 2f.dp
                c.drawCircle(37f.dp, low - 25.dp, 5f.dp, brush)
                c.drawLine(41f.dp, low - 21.dp, 45f.dp, low - 17.dp, brush)
                brush.style = Paint.Style.FILL
            }
            if (sheet > 0f) {
                // The drawer, on its way up or standing there.
                val top = h * (1 - sheet)
                val back = if (ui.p.dark) Prefs.drawerColorNight.value else Prefs.drawerColor.value
                brush.color = Glass.thin(act, back)
                c.drawRect(0f, top, w, h, brush)
                val ink = if (IconView.light(back or 0xFF000000.toInt())) 0x24000000 else 0x33FFFFFF
                brush.color = ink
                c.drawRoundRect(
                    RectF(20f.dp, top + 40.dp, w - 20.dp, top + 88.dp),
                    24f.dp,
                    24f.dp,
                    brush,
                )
                for (y in 0..5) for (x in 0..3) c.drawCircle(
                    w * (x + .5f) / 4,
                    top + 150.dp + y * 105f.dp,
                    26f.dp,
                    brush,
                )
            }
            if (opened > 0f) {
                val from =
                    (desk.getChildAt(desk.current) as? Page)?.let { p ->
                        p.views().filterIsInstance<IconView>().lastOrNull()?.let { v ->
                            v.iconRect().apply { offset(v.left.toFloat(), v.top.toFloat()) }
                        }
                    } ?: RectF(w / 2, h / 2, w / 2, h / 2)
                val k = opened
                val whole = RectF(0f, 0f, w, h)
                val r =
                    when (how) {
                        "reveal" ->
                            RectF(
                                from.left * (1 - k),
                                from.top * (1 - k),
                                from.right + (w - from.right) * k,
                                from.bottom + (h - from.bottom) * k,
                            )
                        "slide" -> whole.apply { offset(0f, h * (1 - k)) }
                        "none" -> whole
                        else -> whole.apply { inset(w * .1f * (1 - k), h * .1f * (1 - k)) }
                    }
                brush.color = 0xFFF7F8FA.toInt()
                brush.alpha = if (how == "system") (255 * k).toInt() else 255
                c.drawRoundRect(r, 28f.dp * (1 - k) + 2.dp, 28f.dp * (1 - k) + 2.dp, brush)
                c.save()
                c.clipRect(r)
                brush.color = 0xFFD5DAE1.toInt()
                brush.alpha = if (how == "none") 255 else (255 * k).toInt()
                c.drawRoundRect(RectF(24f.dp, 60f.dp, w * .6f, 84f.dp), 6f.dp, 6f.dp, brush)
                for (y in 0..4) c.drawRoundRect(
                    RectF(24f.dp, 130.dp + y * 90f.dp, w - 24.dp, 200.dp + y * 90f.dp),
                    16f.dp,
                    16f.dp,
                    brush,
                )
                c.restore()
                brush.alpha = 255
            }
        }

        private fun blur() {
            if (Build.VERSION.SDK_INT >= 31) {
                val r =
                    if (Prefs.glass.value) Prefs.glassStrength.value * metrics.density * sheet / 2
                    else 0f
                val e =
                    if (r > 1) RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP) else null
                desk.setRenderEffect(e)
                dock.setRenderEffect(e)
            }
        }

        /**
         * The drawer comes over the home screen; for its speed it goes again, for the glass it
         * stays.
         */
        fun cover(leave: Boolean) {
            removeCallbacks(hold)
            if (leave) {
                hold = Runnable { slide.start(sheet, 0f) }
                slide.start(0f, 1f) { postDelayed(hold, 350) }
            } else {
                slide.stop()
                sheet = .8f
                blur()
                invalidate()
            }
        }

        fun launch() {
            removeCallbacks(hold)
            how = Prefs.openAnim.value
            opened = 0f
            hold = Runnable {
                opened = 0f
                invalidate()
            }
            Motion.run(
                if (how == "none") 1 else 380,
                step = {
                    opened = it.coerceAtLeast(.001f)
                    invalidate()
                },
                end = { postDelayed(hold, 900) },
            )
        }

        override fun onDetachedFromWindow() {
            removeCallbacks(hold)
            slide.stop()
            super.onDetachedFromWindow()
        }
    }

    private val night
        get() =
            if (key == "drawer_color_night" || key == "folder_color_night") true
            else if (key == "drawer_color" || key == "folder_color") false else ui.p.dark

    private val drawerBack
        get() = if (night) Prefs.drawerColorNight.value else Prefs.drawerColor.value

    private fun inkOn(back: Int) =
        if (Color.alpha(back) > 110 && IconView.light(back)) 0xFF15181C.toInt() else Color.WHITE

    private val sorted
        get() =
            when (Prefs.drawerSort.value) {
                "new" -> apps.sortedByDescending { it.installed }
                "used" -> apps.sortedByDescending { Apps.openCount(it.key) }
                else -> apps
            }

    private fun sampleFolder(n: Int, from: Int = 0) =
        (0 until n).map {
            app(from + it).let { a ->
                Item(
                    id = -1L - it,
                    kind = Kind.APP,
                    target = a.key.substringBefore('|'),
                    user = a.serial,
                )
            }
        }

    /** The drawer at its full size, drawn small. */
    private inner class DrawerStage : ViewGroup(act) {
        val pager = Pager(act)
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
        private var top = 0
        private var bottom = 0
        private var ink = 0

        init {
            setWillNotDraw(false)
            outlineProvider = round(60f.dp)
            clipToOutline = true
            pager.layoutDirection = Words.direction
            addView(pager)
        }

        fun show() {
            ink = inkOn(drawerBack)
            val look = Look.drawer(ink)
            val s = Prefs.drawerSearch.value
            top =
                32.dp +
                    (if (s != "bottom") 60.dp else 0) +
                    if (Prefs.drawerTabBar.value) 44.dp else 0
            bottom = 16.dp + if (s == "bottom") 60.dp else 0
            val room = screenH - top - bottom
            val cols = if (look.row) 1 else Prefs.drawerCols.value
            val rows =
                if (look.row) room / maxOf(look.icon + 12.dp, 52.dp) else Prefs.drawerRows.value
            pager.effect = Prefs.drawerEffect.value
            pager.loop = Prefs.drawerInfinite.value
            while (pager.count < 2) pager.addView(Page(act, 0, pager.count))
            val usual =
                if (Prefs.drawerFrequent.value)
                    Apps.frequent(cols).ifEmpty { apps.shuffled(java.util.Random(4)).take(cols) }
                else emptyList()
            for (n in 0..1) (pager.getChildAt(n) as Page).let { p ->
                p.cols = cols
                p.rows = rows
                val side = Prefs.drawerPadSide.value.dp
                val more = side + if (letters) 12.dp else 0
                p.padL = if (rtl) more else side
                p.padR = if (rtl) side else more
                val many = if (n == 0) cols * rows else cols
                while (p.childCount > many) p.removeViewAt(p.childCount - 1)
                while (p.childCount < many) p.addView(icon(0))
                // One folder among them: first, or where its name puts it.
                val at =
                    if (Prefs.drawerFoldersFirst.value || Prefs.drawerSort.value != "name") 0
                    else cols + 1
                val l = sorted
                var k = n * 3
                p.views().forEachIndexed { i, v ->
                    v as IconView
                    v.sample = null
                    val j = i - if (n == 0) usual.size else 0
                    if (n == 0 && i < usual.size) v.bind(usual[i], look)
                    else if (n == 0 && j == at) {
                        val own =
                            Store.items.firstOrNull { it.container == Item.DRAWER && !it.locked }
                        if (own == null) v.sample = sampleFolder(4, 5)
                        v.bind(
                            own ?: Item(kind = Kind.FOLDER, title = words(R.string.folder)),
                            look,
                        )
                    } else v.bind(l[k++ % l.size], look)
                    v.tag =
                        Item(
                            id = i + 1L,
                            kind = Kind.APP,
                            x = across(i % cols, cols) * 2,
                            y = i / cols * 2,
                        )
                }
                p.requestLayout()
            }
            requestLayout()
            invalidate()
        }

        private val rtl
            get() = Words.direction == LAYOUT_DIRECTION_RTL

        /** The drawer is laid out for reading, so in Hebrew it goes from the right. */
        private fun across(n: Int, of: Int) = if (rtl) of - 1 - n else n

        private val letters
            get() =
                Prefs.drawerScroller.value &&
                    Prefs.drawerStyle.value != "horizontal" &&
                    Prefs.drawerSort.value == "name"

        override fun onMeasure(ws: Int, hs: Int) {
            setMeasuredDimension(screenW, screenH)
            pager.measure(
                MeasureSpec.makeMeasureSpec(screenW, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(screenH - top - bottom, MeasureSpec.EXACTLY),
            )
        }

        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) =
            pager.layout(0, top, screenW, screenH - bottom)

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            wall(c, w, h, 0f)
            c.drawColor(drawerBack)
            val s = Prefs.drawerSearch.value
            val y = if (s == "bottom") h - 70.dp else 38f.dp
            fun faint(a: Int) = ink and 0xFFFFFF or (a shl 24)
            if (s != "none") {
                brush.color = faint(0x1C)
                c.drawRoundRect(
                    if (rtl) RectF(52f.dp, y, w - 16.dp, y + 48.dp)
                    else RectF(16f.dp, y, w - 52.dp, y + 48.dp),
                    24f.dp,
                    24f.dp,
                    brush,
                )
                brush.color = faint(0x88)
                brush.textSize = 17f.dp
                brush.typeface = Type.of(act, 400)
                if (rtl) brush.textAlign = Paint.Align.RIGHT
                c.drawText(
                    words(R.string.search_apps),
                    if (rtl) w - 36.dp else 36f.dp,
                    y + 30.dp,
                    brush,
                )
                brush.textAlign = Paint.Align.LEFT
            }
            brush.color = ink
            for (i in -1..1) c.drawCircle(
                if (rtl) 26f.dp else w - 26.dp,
                y + 24.dp + i * 6f.dp,
                2f.dp,
                brush,
            )
            if (Prefs.drawerTabBar.value) {
                val m = top - 44f.dp
                brush.textSize = 16f.dp
                brush.typeface = Type.of(act, 500)
                brush.textAlign = Paint.Align.CENTER
                val own = Tab.all().map { it.name }.take(2)
                val names =
                    listOf(words(R.string.apps)) +
                        own.ifEmpty { listOf(words(R.string.work), words(R.string.games)) }
                for ((n, t) in names.withIndex()) {
                    val on = n == pager.current
                    brush.color = if (on) ink else faint(0x99)
                    val x = w * (across(n, names.size) + .5f) / names.size
                    c.drawText(t, x, m + 27.dp, brush)
                    if (on) {
                        brush.color =
                            Accent.text(
                                Accent.of(act, !IconView.light(drawerBack or 0xFF000000.toInt())),
                                drawerBack or 0xFF000000.toInt(),
                            )
                        c.drawRoundRect(
                            RectF(x - 28.dp, m + 37.dp, x + 28.dp, m + 41.dp),
                            2f.dp,
                            2f.dp,
                            brush,
                        )
                    }
                }
                brush.textAlign = Paint.Align.LEFT
            }
            if (letters) {
                brush.color = faint(0xB3)
                brush.textSize = 13f.dp
                brush.typeface = Type.of(act, 500)
                brush.textAlign = Paint.Align.CENTER
                val a = top + 24f.dp
                val step = (h - bottom - a - 20.dp) / 26
                for (i in 0..25) c.drawText(
                    ('A' + i).toString(),
                    if (rtl) 11f.dp else w - 11.dp,
                    a + i * step + 10.dp,
                    brush,
                )
                brush.textAlign = Paint.Align.LEFT
            }
        }
    }

    /** At its real size: a piece of the screen, as wide apart as there. */
    private inner class Near : ViewGroup(act) {
        private var cell = 1
        private var controls: View? = null

        fun show() {
            val dots = of == "dots"
            val list = of == "drawer"
            val look =
                when (of) {
                    "drawer" -> Look.drawer(inkOn(drawerBack))
                    "dots" -> Look(76.dp, true, 14, Color.WHITE, true)
                    "folders" ->
                        Look.desk().let {
                            Look(
                                minOf((it.icon * 1.25f).toInt(), 92.dp),
                                true,
                                14,
                                Color.WHITE,
                                true,
                            )
                        }
                    "icons",
                    "look" ->
                        Look.desk().let {
                            Look(minOf(it.icon, 64.dp), true, it.sp, it.color, it.shadow)
                        }
                    else -> Look.desk()
                }
            val most = 4
            while (childCount > most + (if (controls == null) 0 else 1)) removeViewAt(
                childCount - 1
            )
            if (childCount == 0) for (n in 0 until most) addView(icon(n))
            if (of == "look" && controls == null)
                controls =
                    android.widget
                        .LinearLayout(act)
                        .apply {
                            gravity = android.view.Gravity.CENTER
                            background = ui.round(ui.p.card, 20f.dp)
                            setPadding(14.dp, 0, 14.dp, 0)
                            addView(
                                ui.button(words(R.string.done), true) {}
                                    .apply {
                                        isClickable = false
                                        setPadding(0, 11.dp, 0, 11.dp)
                                        minHeight = 0
                                        minimumHeight = 0
                                    },
                                android.widget.LinearLayout.LayoutParams(
                                        0,
                                        ViewGroup.LayoutParams.WRAP_CONTENT,
                                        1f,
                                    )
                                    .apply { marginEnd = 14.dp },
                            )
                            addView(
                                ui.toggle("", null, { true }, {}).let { r ->
                                    (r as ViewGroup).getChildAt(r.childCount - 1).also {
                                        r.removeView(it)
                                    }
                                }
                            )
                        }
                        .also { addView(it) }
            for (n in 0 until most) (getChildAt(n) as IconView).apply {
                sample = null
                count = null
                caption = null
                val folder = ownFolder
                val own = if (list || dots) null else ownIcons.getOrNull(n)
                if (of == "folders" && n == 0 && folder != null && key != "folder_cover_new")
                    bind(folder.copy(), look)
                else if (of == "folders" && n == 0) {
                    val c = key == "folder_cover_new" && Prefs.folderCover.value
                    sample = sampleFolder(9)
                    bind(
                        Item(
                                kind = Kind.FOLDER,
                                title = if (c) app(0).label else words(R.string.folder),
                            )
                            .also { it.cover = c },
                        look,
                    )
                } else if (dots && n == 2) {
                    sample = sampleFolder(4, 2)
                    count = if (Prefs.dots.value == "off" || !Prefs.dotFolders.value) 0 else 7
                    bind(Item(kind = Kind.FOLDER, title = words(R.string.folder)), look)
                } else {
                    if (dots) count = if (Prefs.dots.value == "off") 0 else if (n == 0) 1 else 12
                    if (list && n == 1 && (look.lines > 1 || key == "drawer_label_lines"))
                        caption = words(R.string.an_app_with_a)
                    if (own != null) bind(own, look)
                    else if (list) bind(sorted.let { it[n % it.size] }, look)
                    else bind(if (dots) app(n) else app(n + 6), look)
                }
            }
            requestLayout()
            invalidate()
        }

        override fun onMeasure(ws: Int, hs: Int) {
            val w = MeasureSpec.getSize(ws)
            val h = MeasureSpec.getSize(hs)
            setMeasuredDimension(w, h)
            val look = (getChildAt(0) as IconView).look
            val inner = w - 16.dp
            cell =
                when (of) {
                    "home" -> (screenW - Prefs.padSide.value.dp * 2) / Prefs.deskCols.value
                    "drawer" ->
                        if (look.row) inner
                        else (screenW - Prefs.drawerPadSide.value.dp * 2) / Prefs.drawerCols.value
                    "folders" -> inner
                    "dots" -> inner / 3
                    else -> inner / 3
                }.coerceIn(24.dp, inner)
            val rowH =
                if (look.row) maxOf(look.icon + 12.dp, 52.dp)
                else
                    (look.icon +
                            (if (look.label)
                                    look.sp * metrics.scaledDensity * 1.35f * look.lines + 6.dp
                                else 0f)
                                .toInt() +
                            8.dp)
                        .coerceAtMost(h)
            for (n in 0 until 4) getChildAt(n)
                .measure(
                    MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(rowH, MeasureSpec.EXACTLY),
                )
            controls?.measure(
                MeasureSpec.makeMeasureSpec(inner, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(68.dp, MeasureSpec.EXACTLY),
            )
        }

        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l
            val h = b - t
            val row = (getChildAt(0) as IconView).look.row
            val many =
                if (row) (h / getChildAt(0).measuredHeight).coerceIn(1, 4)
                else if (of == "folders") 1
                else
                    ((w - 16.dp) / cell).coerceIn(
                        1,
                        if (of == "dots" || of == "look" || of == "icons") 3 else 4,
                    )
            val one = getChildAt(0).measuredHeight
            val low = controls?.let { 68.dp + 10.dp } ?: 0
            val rtl = of == "drawer" && Words.direction == LAYOUT_DIRECTION_RTL
            for (n in 0 until 4) getChildAt(n).let { v ->
                if (rtl) v.layoutDirection = LAYOUT_DIRECTION_RTL
                v.visibility = if (n < many) VISIBLE else INVISIBLE
                val x =
                    if (row) 8.dp else (w - many * cell) / 2 + (if (rtl) many - 1 - n else n) * cell
                val y = if (row) (h - many * one) / 2 + n * one else (h - one - low) / 2
                v.layout(x, y, x + cell, y + one)
            }
            controls?.let {
                val y = (h - one - low) / 2 + one + 10.dp
                it.layout(8.dp, y, w - 8.dp, y + 68.dp)
            }
        }

        init {
            setWillNotDraw(false)
            if (two) {
                outlineProvider = round(20f.dp)
                clipToOutline = true
            }
        }

        override fun onDraw(c: Canvas) {
            if (two) wall(c, width.toFloat(), height.toFloat(), 0f)
            if (of == "drawer") c.drawColor(drawerBack)
        }
    }

    private inner class OpenFolder : ViewGroup(act) {
        private var cols = 3
        private var cellW = 1
        private var cellH = 1
        private val p = 10.dp
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG)
        private var back = 0
        private var ink = 0
        private var n = 6
        private var title = ""
        private val name
            get() = if (Prefs.folderTitle.value) 40.dp else 0

        val wide
            get() = cellW * cols + p * 2

        val high
            get() = cellH * ceil(n / cols.toFloat()).toInt() + p * 2 + name

        init {
            setWillNotDraw(false)
        }

        fun show() {
            back = if (night) Prefs.folderColorNight.value else Prefs.folderColor.value
            ink = if (IconView.light(back)) 0xFF15181C.toInt() else Color.WHITE
            // Enough apps to fill the most columns, when that is what changes.
            val own = ownFolder?.takeIf { key != "folder_cols" }
            val inside = own?.let { Store.seen(it) }.orEmpty().take(9)
            title = own?.title.orEmpty().ifEmpty { words(R.string.folder) }
            n =
                if (key == "folder_cols")
                    when (Prefs.folderCols.value) {
                        2 -> 4
                        3 -> 9
                        4 -> 12
                        else -> Prefs.folderCols.value * 3
                    }
                else if (own != null) inside.size else 6
            cols = if (key == "folder_cols") Prefs.folderCols.value else FolderPanel.columns(n)
            val look = Look.folder(ink)
            cellW = look.icon + 28.dp
            cellH =
                look.icon +
                    (if (look.label) (look.sp * metrics.scaledDensity * 1.3f).toInt() + 5.dp
                    else 0) +
                    18.dp
            while (childCount > n) removeViewAt(childCount - 1)
            while (childCount < n) addView(icon(0))
            for (i in 0 until n) (getChildAt(i) as IconView).let { v ->
                inside.getOrNull(i)?.let { v.bind(it, look) } ?: v.bind(app(i), look)
            }
            requestLayout()
            invalidate()
        }

        override fun onMeasure(ws: Int, hs: Int) {
            setMeasuredDimension(wide, high)
            for (i in 0 until childCount) getChildAt(i)
                .measure(
                    MeasureSpec.makeMeasureSpec(cellW, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(cellH, MeasureSpec.EXACTLY),
                )
        }

        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
            for (i in 0 until childCount) {
                val x = p + FolderPanel.column(i, cols) * cellW
                val y = p + i / cols * cellH
                getChildAt(i).layout(x, y, x + cellW, y + cellH)
            }
        }

        override fun onDraw(c: Canvas) {
            val r = Prefs.folderRadius.value.dp.toFloat()
            val all = RectF(0f, 0f, width.toFloat(), height.toFloat())
            brush.color = back
            c.drawRoundRect(all, r, r, brush)
            if (Prefs.folderFrame.value) {
                val h = 1f.dp
                all.inset(h, h)
                brush.style = Paint.Style.STROKE
                brush.strokeWidth = 2 * h
                brush.color = ink and 0xFFFFFF or (0x33 shl 24)
                c.drawRoundRect(all, (r - h).coerceAtLeast(0f), (r - h).coerceAtLeast(0f), brush)
                brush.style = Paint.Style.FILL
            }
            if (name > 0) {
                brush.color = ink
                brush.textSize = 16f.dp
                brush.typeface = Type.of(act, 500)
                brush.textAlign = Paint.Align.CENTER
                c.drawText(
                    android.text.TextUtils.ellipsize(
                            title,
                            android.text.TextPaint(brush),
                            width - 20f.dp,
                            android.text.TextUtils.TruncateAt.END,
                        )
                        .toString(),
                    width / 2f,
                    height - 18f.dp,
                    brush,
                )
                brush.textAlign = Paint.Align.LEFT
            }
        }
    }

    /**
     * One of the user's widgets. Among the settings for widgets it keeps its form in a place of
     * another one.
     */
    private inner class Still(val item: Item, val whole: Boolean = false) : View(act) {
        private val pic = still(item)
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val r = RectF()

        init {
            outlineProvider =
                object : ViewOutlineProvider() {
                    override fun getOutline(v: View, o: Outline) {
                        place()
                        o.setRoundRect(
                            r.left.toInt(),
                            r.top.toInt(),
                            r.right.toInt(),
                            r.bottom.toInt(),
                            Prefs.widgetRound.value.dp.toFloat(),
                        )
                    }
                }
            clipToOutline = true
        }

        private fun place() {
            r.set(0f, 0f, width.toFloat(), height.toFloat())
            if (!whole || pic == null || width == 0) return
            val k = minOf(r.width() / pic.width, r.height() / pic.height)
            r.inset((r.width() - pic.width * k) / 2, (r.height() - pic.height * k) / 2)
        }

        override fun onDraw(c: Canvas) {
            place()
            if (pic != null) c.drawBitmap(pic, null, r, brush) else c.drawColor(0x59101316)
        }
    }

    private companion object {
        /** The number of an item that stands for no real one. */
        const val SAMPLE = -7L
    }

    /** Two widgets made up for this: a month, and the weather. */
    private inner class Sample(val n: Int) : View(act) {
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            outlineProvider =
                object : ViewOutlineProvider() {
                    override fun getOutline(v: View, o: Outline) =
                        o.setRoundRect(
                            0,
                            0,
                            v.width,
                            v.height,
                            Prefs.widgetRound.value.dp.toFloat(),
                        )
                }
            clipToOutline = true
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (n == 0) {
                c.drawColor(0xFFF7F8FA.toInt())
                brush.color = 0xFF1C2733.toInt()
                brush.textSize = 16f.dp
                brush.typeface = Type.of(act, 600)
                c.drawText(words(R.string.october), 16f.dp, 28f.dp, brush)
                val gx = (w - 28.dp) / 7
                val gy = (h - 46.dp) / 5
                brush.textAlign = Paint.Align.CENTER
                brush.typeface = Type.of(act, 400)
                brush.textSize = 11.5f.dp
                for (i in 1..31) {
                    val x = 14.dp + ((i - 1) % 7 + .5f) * gx
                    val y = 38.dp + ((i - 1) / 7 + .5f) * gy
                    if (i == 16) {
                        brush.color = 0xFF2F5D7C.toInt()
                        c.drawCircle(x, y, minOf(gx, gy) * .52f, brush)
                        brush.color = Color.WHITE
                    } else brush.color = 0xFF4A5663.toInt()
                    c.drawText(i.toString(), x, y + 4.dp, brush)
                }
                brush.textAlign = Paint.Align.LEFT
            } else {
                c.drawColor(0xFF2F5D7C.toInt())
                brush.color = 0xFFF3D9A4.toInt()
                c.drawCircle(w - 34.dp, h / 2, 15f.dp, brush)
                brush.color = Color.WHITE
                brush.textSize = 30f.dp
                brush.typeface = Type.of(act, 500)
                c.drawText("21°", 16f.dp, h / 2 + 5.dp, brush)
                brush.textSize = 12.5f.dp
                brush.typeface = Type.of(act, 400)
                c.drawText(words(R.string.clear_tonight), 16f.dp, h / 2 + 24.dp, brush)
            }
        }
    }
}
