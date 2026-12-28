package io.github.yair654.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import kotlin.math.roundToInt

/** One page of the home screen or of the dock: puts each thing at its half-cell place. */
class Page(c: Context, val container: Long, val index: Int) : ViewGroup(c) {
    var cols = 5
    var rows = 5
    var padL = 0
    var padT = 0
    var padR = 0
    var padB = 0
    /** Places shown while something is held above the page, instead of the saved ones. */
    var preview: Map<Long, Box> = emptyMap()
        set(v) {
            if (field != v) {
                val old = places()
                field = v
                requestLayout()
                from = old
            }
        }

    private var from: Map<View, Pair<Int, Int>>? = null
    var ghost: Box? = null
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    var lines = false
        set(v) {
            if (field != v) {
                field = v
                invalidate()
            }
        }

    var framed = false
        set(v) {
            field = v
            invalidate()
        }

    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
    }

    val cellW
        get() = (width - padL - padR) / (cols * 2f)

    val cellH
        get() = (height - padT - padB) / (rows * 2f)

    private fun places() =
        (0 until childCount).associate { getChildAt(it).let { v -> v to (v.left to v.top) } }

    fun itemOf(v: View) = v.tag as Item

    fun views() = (0 until childCount).map { getChildAt(it) }

    /** Things that lie over each other are drawn, and touched, from the lowest up. */
    fun stack() {
        val l = views().sortedWith(compareBy({ itemOf(it).rank }, { itemOf(it).id }))
        if (l != views()) l.forEach { bringChildToFront(it) }
    }

    fun rect(b: Box) =
        RectF(
            padL + b.x * cellW,
            padT + b.y * cellH,
            padL + (b.x + b.w) * cellW,
            padT + (b.y + b.h) * cellH,
        )

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        val h = MeasureSpec.getSize(hs)
        setMeasuredDimension(w, h)
        val cw = (w - padL - padR) / (cols * 2f)
        val ch = (h - padT - padB) / (rows * 2f)
        for (v in views()) {
            val i = itemOf(v)
            val b = preview[i.id] ?: i.box
            val gap = if (v is IconView || i.tight) 0 else Prefs.widgetGap.value.dp
            v.measure(
                MeasureSpec.makeMeasureSpec(
                    ((b.w * cw).roundToInt() - gap * 2).coerceAtLeast(1),
                    MeasureSpec.EXACTLY,
                ),
                MeasureSpec.makeMeasureSpec(
                    ((b.h * ch).roundToInt() - gap * 2).coerceAtLeast(1),
                    MeasureSpec.EXACTLY,
                ),
            )
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val old = from
        from = null
        for (v in views()) {
            val i = itemOf(v)
            val at = rect(preview[i.id] ?: i.box)
            val gap = if (v is IconView || i.tight) 0 else Prefs.widgetGap.value.dp
            val x = at.left.roundToInt() + gap
            val y = at.top.roundToInt() + gap
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
            val was = old?.get(v)
            if (was != null && (was.first != x || was.second != y)) {
                v.translationX += was.first - x
                v.translationY += was.second - y
                v.animate()
                    .translationX(0f)
                    .translationY(0f)
                    .setDuration(Motion.time(180))
                    .setInterpolator(Motion.out)
                    .start()
            }
        }
    }

    override fun onDraw(c: Canvas) {
        if (framed) {
            pen.style = Paint.Style.FILL
            pen.color = 0x24FFFFFF
            c.drawRoundRect(
                RectF(4f.dp, padT - 12f.dp, width - 4f.dp, height - padB + 12f.dp),
                36f.dp,
                36f.dp,
                pen,
            )
        }
        if (lines) {
            pen.style = Paint.Style.FILL
            pen.color = 0x73FFFFFF
            for (y in 0..rows) for (x in 0..cols) c.drawCircle(
                padL + x * 2 * cellW,
                padT + y * 2 * cellH,
                1.5f.dp,
                pen,
            )
        }
        ghost?.let {
            val r = rect(it)
            r.inset(5f.dp, 5f.dp)
            pen.style = Paint.Style.FILL
            pen.color = 0x40FFFFFF
            c.drawRoundRect(r, 18f.dp, 18f.dp, pen)
        }
    }
}
