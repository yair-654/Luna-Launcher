package io.github.yair654.launcher

import android.graphics.Color
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.ceil

/**
 * An open folder. Each icon animates from its spot in the folder's icon to its place in the grid,
 * and back. A single spring drives everything, so it can be reversed halfway.
 */
class FolderPanel(private val home: HomeView, val item: Item, private val from: View?) :
    FrameLayout(home.act) {
    private val dark = Prefs.dark(context)
    private val back =
        Glass.thin(home.act, if (dark) Prefs.folderColorNight.value else Prefs.folderColor.value)
    private val ink =
        if (IconView.light(if (dark) Prefs.folderColorNight.value else Prefs.folderColor.value))
            0xFF15181C.toInt()
        else Color.WHITE
    private val grid = Grid2()
    private val scroll =
        ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(grid)
            clipToPadding = false
            overScrollMode = OVER_SCROLL_NEVER
        }
    private val plate = Plate(if (Prefs.folderFrame.value) ink and 0xFFFFFF or (0x24 shl 24) else 0)
    private val box =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
        }
    private val spot = RectF()
    /** The middle of the icon and its name together: what the panel is centered on. */
    private val middle: Float
    private var gap = -1
    private val look = Look.folder(ink)
    private var cols = 2
    private val cellW: Int
    private val cellH: Int
    private val pad = 10.dp
    private val name = android.widget.EditText(context)
    /** A folder without a name doesn't keep an empty line for one. */
    private val named = Prefs.folderTitle.value && !item.title.isNullOrBlank()
    private var at = 0f
    private val move = Spring(this, 430f) { show(it) }
    private var closing = false
    private val icon = from as? IconView

    init {
        layoutDirection = Words.direction
        grid.layoutDirection = View.LAYOUT_DIRECTION_LTR
        if (from != null && from.isAttachedToWindow) {
            val p = IntArray(2)
            val me = IntArray(2)
            from.getLocationInWindow(p)
            home.getLocationInWindow(me)
            spot.set(icon?.iconRect() ?: RectF(0f, 0f, from.width.toFloat(), from.height.toFloat()))
            spot.offset((p[0] - me[0]).toFloat(), (p[1] - me[1]).toFloat())
            middle = p[1] - me[1] + from.height / 2f
        } else {
            spot.set(
                home.width * .5f - 28.dp,
                home.height * .5f - 28.dp,
                home.width * .5f + 28.dp,
                home.height * .5f + 28.dp,
            )
            middle = spot.centerY()
        }
        val room = home.width - home.bars.left - home.bars.right - 24.dp - pad * 2
        cellW = minOf(look.icon + 28.dp, room / Prefs.folderCols.value.coerceIn(2, 4))
        cellH =
            look.icon +
                (if (look.label)
                    (look.sp * resources.displayMetrics.scaledDensity * 1.3f).toInt() + 5.dp
                else 0) +
                18.dp
        box.background = plate
        box.clipToOutline = true
        box.outlineProvider =
            object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) =
                    plate.cut.let {
                        o.setRoundRect(
                            it.left.toInt(),
                            it.top.toInt(),
                            it.right.toInt(),
                            it.bottom.toInt(),
                            plate.round,
                        )
                    }
            }
        for (g in listOf(this, box, scroll, grid)) g.clipChildren = false
        box.addView(
            scroll,
            LinearLayout.LayoutParams(WRAP_CONTENT, 0, 1f).apply {
                setMargins(pad, pad, pad, if (named) 0 else pad)
            },
        )
        if (named)
            box.addView(
                name.apply {
                    setText(item.title.orEmpty())
                    setTextColor(ink)
                    textSize = 15f
                    typeface = Type.of(context, 500)
                    background = null
                    isSingleLine = true
                    textAlignment = TEXT_ALIGNMENT_CENTER
                    setPadding(12.dp, 4.dp, 12.dp, 14.dp)
                    imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                    isEnabled = !Prefs.lockDesk.value
                    setOnFocusChangeListener { _, on -> if (!on) rename() }
                    setOnEditorActionListener { _, _, _ ->
                        rename()
                        clearFocus()
                        hideKeyboard()
                        true
                    }
                },
                LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
            )
        addView(box, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        setOnClickListener { home.closeFolder() }
        // Takes the focus, so opening a folder doesn't open the keyboard.
        isFocusableInTouchMode = true
        refresh()
        inset()
    }

    private fun hideKeyboard() =
        context
            .getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(windowToken, 0)

    private fun rename() {
        if (!named) return
        val t = name.text.toString().trim().ifEmpty { null }
        if (t != item.title && Store.byId(item.id) != null) {
            item.title = t
            Store.save(item)
            (home.viewOf(item) as? IconView)?.refresh()
            home.drawer.refresh()
        }
    }

    fun inset() {
        setPadding(
            home.bars.left + 12.dp,
            home.bars.top + 12.dp,
            home.bars.right + 12.dp,
            home.bars.bottom + 12.dp,
        )
        requestLayout()
    }

    /**
     * How far down it may reach. On the home screen that is the dock, so a folder in the dock or
     * just over it opens above itself. Lying on its side the phone has no room for that.
     */
    private fun floor(h: Int): Int {
        val all = h - paddingBottom
        if (home.drawer.open > 0f || !home.dockOn) return all
        return minOf(all, home.dockTop - 8.dp).takeIf { it - paddingTop > h / 2 } ?: all
    }

    override fun onMeasure(ws: Int, hs: Int) {
        // Only as tall as it needs, up to most of the screen; then it scrolls.
        val rows = ceil(grid.childCount / cols.toFloat()).toInt().coerceAtLeast(1)
        val room = floor(MeasureSpec.getSize(hs)) - paddingTop
        if (named)
            name.measure(
                MeasureSpec.makeMeasureSpec(cellW * cols + pad * 2, MeasureSpec.EXACTLY),
                MeasureSpec.UNSPECIFIED,
            )
        box.layoutParams.width = cellW * cols + pad * 2
        box.layoutParams.height =
            minOf(room, rows * cellH + pad + if (named) name.measuredHeight else pad)
        super.onMeasure(ws, hs)
    }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        // Around the icon it came from, moved in where it would cross an edge.
        val x =
            (spot.centerX() - box.measuredWidth / 2)
                .toInt()
                .coerceIn(
                    paddingLeft,
                    (width - paddingRight - box.measuredWidth).coerceAtLeast(paddingLeft),
                )
        val y =
            (middle - box.measuredHeight / 2)
                .toInt()
                .coerceIn(
                    paddingTop,
                    (floor(height) - box.measuredHeight).coerceAtLeast(paddingTop),
                )
        box.layout(x, y, x + box.measuredWidth, y + box.measuredHeight)
        show(at)
    }

    fun refresh() {
        // Something held over the folder already has a place in it, kept empty until it is let go.
        val guest =
            home.drag.lifted?.takeIf {
                it.container != item.id &&
                    !it.isFolder &&
                    it.kind != Kind.WIDGET &&
                    home.folder === this
            }
        val l = Store.seen(item) + listOfNotNull(guest)
        if (l.isEmpty()) return
        cols = columns(l.size)
        val old = grid.views().associateBy { it.item!!.id }
        grid.removeAllViews()
        for (i in l) grid.addView(
            (old[i.id]
                    ?: IconView(context).apply {
                        setOnClickListener {
                            home.act.open(this.item!!, this)
                            if (this.item!!.kind != Kind.FOLDER)
                                home.postDelayed(
                                    {
                                        if (home.folder === this@FolderPanel)
                                            home.closeFolder(false)
                                    },
                                    350,
                                )
                        }
                    })
                .apply {
                    bind(i, this@FolderPanel.look)
                    tag = i
                    visibility = if (home.drag.lifted === i) INVISIBLE else VISIBLE
                }
        )
        requestLayout()
    }

    fun redot() = grid.views().forEach { it.redot() }

    // Opening and closing

    /** The animation starts exactly where the folder's icon draws its apps. */
    private val alive = icon != null && item.icon == null

    /** Also reverses a close that is still running. */
    fun open() {
        closing = false
        requestFocus()
        post {
            if (isAttachedToWindow) {
                if (alive) icon?.alpha = 0f
                move.start(at, 1f)
            }
        }
    }

    private fun lerp(a: Float, b: Float, k: Float) = a + (b - a) * k

    private fun show(t: Float) {
        at = t
        if (box.width == 0) return
        val rest = t >= 1f
        val x = spot.left - box.left
        val y = spot.top - box.top
        plate.cut.set(
            lerp(x, 0f, t),
            lerp(y, 0f, t),
            lerp(x + spot.width(), box.width.toFloat(), t),
            lerp(y + spot.height(), box.height.toFloat(), t),
        )
        plate.round =
            lerp(
                spot.width() *
                    if (alive && item.isFolder && !item.cover && Prefs.folderShape.value != "none")
                        Icons.roundness(Icons.folderShape())
                    else .25f,
                Prefs.folderRadius.value.dp.toFloat(),
                t,
            )
        val first =
            if (
                alive &&
                    !item.cover &&
                    Prefs.folderShape.value != "none" &&
                    Prefs.folderPreview.value != "first"
            )
                Prefs.folderBack.value
            else back and 0xFFFFFF
        plate.color = Accent.mix(first, back, (t * 2).coerceAtMost(1f))
        box.elevation = if (back ushr 24 < 255) 0f else 10f.dp * t
        box.invalidateOutline()
        plate.invalidateSelf()
        box.clipChildren = rest
        for ((n, v) in grid.views().withIndex()) {
            val f = v.iconRect()
            v.pivotX = f.centerX()
            v.pivotY = f.centerY()
            if (rest) {
                v.scaleX = 1f
                v.scaleY = 1f
                if (gap < 0) {
                    v.translationX = 0f
                    v.translationY = 0f
                }
                v.alpha = 1f
                v.words = 1f
                continue
            }
            val m = if (alive) icon!!.small(n) else null
            val s = lerp((m?.width() ?: (spot.width() * .3f)) / f.width(), 1f, t)
            v.scaleX = s
            v.scaleY = s
            val mx =
                spot.left - box.left +
                    (m?.let { it.centerX() - icon!!.iconRect().left } ?: (spot.width() / 2))
            val my =
                spot.top - box.top +
                    (m?.let { it.centerY() - icon!!.iconRect().top } ?: (spot.height() / 2))
            v.translationX = (mx - (scroll.left + v.left + f.centerX())) * (1 - t)
            v.translationY = (my - (scroll.top - scroll.scrollY + v.top + f.centerY())) * (1 - t)
            v.alpha = if (m != null) 1f else t
            v.words = ((t - .45f) / .55f).coerceIn(0f, 1f)
        }
        name.alpha = ((t - .5f) * 2).coerceIn(0f, 1f)
        if (!alive) {
            icon?.alpha = 1 - t
            box.alpha = (t * 2.5f).coerceAtMost(1f)
        }
        setBackgroundColor((0x4D * t).toInt() shl 24)
        home.recede(t)
        home.glass.set("folder", t)
    }

    /** While closing, touches go to what is below. */
    override fun dispatchTouchEvent(e: MotionEvent) =
        !(closing && e.actionMasked == MotionEvent.ACTION_DOWN) && super.dispatchTouchEvent(e)

    fun close(slow: Boolean, then: () -> Unit) {
        closing = true
        rename()
        hideKeyboard()
        val end = {
            home.removeView(this)
            home.glass.set("folder", 0f)
            home.recede(0f)
            from?.alpha = 1f
            home.viewOf(item)?.alpha = 1f
            then()
        }
        if (slow && isAttachedToWindow && box.width > 0) move.start(at, 0f) { end() }
        else {
            move.stop()
            end()
        }
    }

    private class Plate(private val line: Int) : android.graphics.drawable.Drawable() {
        val cut = RectF()
        var round = 0f
        var color = 0
        private val pen = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)

        override fun draw(c: android.graphics.Canvas) {
            pen.color = color
            c.drawRoundRect(cut, round, round, pen)
            if (line != 0) {
                val h = .5f.dp
                pen.color = line
                pen.style = android.graphics.Paint.Style.STROKE
                pen.strokeWidth = 1f.dp
                c.drawRoundRect(
                    cut.left + h,
                    cut.top + h,
                    cut.right - h,
                    cut.bottom - h,
                    round - h,
                    round - h,
                    pen,
                )
                pen.style = android.graphics.Paint.Style.FILL
            }
        }

        override fun setAlpha(a: Int) {}

        override fun setColorFilter(f: android.graphics.ColorFilter?) {}

        @Deprecated("") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    companion object {
        /** 2 and 1, a box of four, 3 and 2, a box of nine; wider only when there are more. */
        fun columns(n: Int) =
            (if (n <= 1) 1 else if (n <= 4) 2 else if (n <= 9) 3 else if (n <= 16) 4 else 8)
                .coerceAtMost(maxOf(Prefs.folderCols.value, 1))

        /** The four apps in the corner where one starts to read an open folder of [n]. */
        fun corner(n: Int) =
            columns(n).let { c -> if (c < 2) listOf(0) else listOf(0, 1, c, c + 1) }

        /** The column app n is in, counted from the left. In Hebrew the first is on the right. */
        fun column(n: Int, cols: Int) =
            if (Words.direction == View.LAYOUT_DIRECTION_RTL) cols - 1 - n % cols else n % cols
    }

    // Order inside

    fun contains(x: Float, y: Float): Boolean {
        val m = 16.dp
        return x >= box.left - m && x <= box.right + m && y >= box.top - m && y <= box.bottom + m ||
            x >= spot.left - m &&
                x <= spot.right + m &&
                y >= minOf(spot.top, box.top.toFloat()) - m &&
                y <= maxOf(spot.bottom, box.bottom.toFloat()) + m
    }

    private fun place(cx: Float, cy: Float): Int {
        val gx = cx - box.left - scroll.left
        val gy = cy - box.top - scroll.top + scroll.scrollY
        return (gy / cellH).toInt().coerceAtLeast(0) * cols +
            column((gx / cellW).toInt().coerceIn(0, cols - 1), cols)
    }

    fun hover(i: Item, cx: Float, cy: Float) {
        val n = place(cx, cy).coerceIn(0, grid.childCount - 1)
        if (cy > box.bottom - 40.dp && cy < box.bottom) scroll.smoothScrollBy(0, 24.dp)
        else if (cy < box.top + 40.dp && cy > box.top) scroll.smoothScrollBy(0, -24.dp)
        if (n == gap) return
        gap = n
        grid.order =
            grid
                .views()
                .filter { it.item !== i }
                .toMutableList<View>()
                .also { l ->
                    grid
                        .views()
                        .firstOrNull { it.item === i }
                        ?.let { l.add(n.coerceAtMost(l.size), it) }
                }
        grid.slide()
    }

    fun unhover() {
        if (gap >= 0) {
            gap = -1
            grid.order = null
            grid.slide()
        }
    }

    fun settle(i: Item, cx: Float, cy: Float) {
        val l = Store.inside(item).filter { it !== i }.toMutableList()
        l.add(place(cx, cy).coerceIn(0, l.size), i)
        if (i.container != item.id) {
            i.container = item.id
            i.w = 2
            i.h = 2
        }
        l.forEachIndexed { n, k -> k.rank = n }
        Store.save(*l.toTypedArray())
        refresh()
    }

    private inner class Grid2 : ViewGroup(context) {
        var order: List<View>? = null

        fun views() = (0 until childCount).map { getChildAt(it) as IconView }

        fun slide() {
            val was = views().associateWith { it.left to it.top }
            place()
            for ((v, p) in was) if (p.first != v.left || p.second != v.top) {
                v.translationX += p.first - v.left
                v.translationY += p.second - v.top
                v.animate()
                    .translationX(0f)
                    .translationY(0f)
                    .setDuration(Motion.time(170))
                    .setInterpolator(Motion.out)
                    .start()
            }
        }

        override fun onMeasure(ws: Int, hs: Int) {
            for (v in views()) v.measure(
                MeasureSpec.makeMeasureSpec(cellW, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(cellH, MeasureSpec.EXACTLY),
            )
            setMeasuredDimension(cellW * cols, cellH * ceil(childCount / cols.toFloat()).toInt())
        }

        override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) = place()

        private fun place() {
            (order ?: views()).forEachIndexed { n, v ->
                val x = column(n, cols) * cellW
                val y = n / cols * cellH
                v.layout(x, y, x + cellW, y + cellH)
            }
        }
    }
}
