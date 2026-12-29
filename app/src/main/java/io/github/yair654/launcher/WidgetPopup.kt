package io.github.yair654.launcher

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A widget over the home screen, opened by a swipe on an app or a gesture. A tap beside it closes
 * it, and its corner can be pulled to change its size.
 */
@SuppressLint("ViewConstructor")
class WidgetPopup(private val home: HomeView, val item: Item, from: View?) : FrameLayout(home.act) {
    private val page = home.page(home.desk.current)
    /** On a plate of its own, as many widgets are partly clear and would mix with what is below. */
    private val card =
        FrameLayout(context).apply {
            background = Ui(home.act, true).let { it.round(it.p.card, round()) }
            clipToOutline = true
            addView(home.act.widgetView(item))
        }
    private val spot = RectF()
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private var at = 0f
    private val move = Spring(this, 430f) { show(it) }
    private var closing = false
    private var pulled = false
    private var x0 = 0f
    private var y0 = 0f
    private var w0 = 0
    private var h0 = 0
    private var bar: View? = null

    init {
        setWillNotDraw(false)
        layoutDirection = LAYOUT_DIRECTION_LTR
        clipChildren = false
        if (from != null && from.isAttachedToWindow) {
            val p = IntArray(2)
            val me = IntArray(2)
            from.getLocationInWindow(p)
            home.getLocationInWindow(me)
            spot.set(
                (from as? IconView)?.iconRect()
                    ?: RectF(0f, 0f, from.width.toFloat(), from.height.toFloat())
            )
            spot.offset((p[0] - me[0]).toFloat(), (p[1] - me[1]).toFloat())
        } else spot.set(home.width / 2f, home.height / 2f, home.width / 2f, home.height / 2f)
        addView(card)
        isFocusableInTouchMode = true
        inset()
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

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        val h = MeasureSpec.getSize(hs)
        val roomW = (w - paddingLeft - paddingRight).coerceAtLeast(1)
        val roomH = (h - paddingTop - paddingBottom).coerceAtLeast(1)
        card.layoutParams.width = (item.w * page.cellW).roundToInt().coerceIn(1, roomW)
        card.layoutParams.height = (item.h * page.cellH).roundToInt().coerceIn(1, roomH)
        super.onMeasure(ws, hs)
    }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = card.measuredWidth
        val h = card.measuredHeight
        val gap = 14.dp
        fun within(v: Float, low: Int, high: Int) = v.toInt().coerceIn(low, maxOf(low, high))
        val x = within(spot.centerX() - w / 2, paddingLeft, width - paddingRight - w)
        // Beside the app when there is room, so it can still be seen what was swiped.
        val y =
            if (spot.top - gap - h >= paddingTop) (spot.top - gap - h).toInt()
            else if (spot.bottom + gap + h <= height - paddingBottom) (spot.bottom + gap).toInt()
            else within(spot.centerY() - h / 2, paddingTop, height - paddingBottom - h)
        card.layout(x, y, x + w, y + h)
        bar?.let {
            val bx =
                within(
                    x + (w - it.measuredWidth) / 2f,
                    paddingLeft,
                    width - paddingRight - it.measuredWidth,
                )
            val under = y + h + gap
            val by =
                if (under + it.measuredHeight <= height - paddingBottom) under
                else maxOf(paddingTop, y - gap - it.measuredHeight)
            it.layout(bx, by, bx + it.measuredWidth, by + it.measuredHeight)
        }
        show(at)
    }

    fun open() {
        closing = false
        requestFocus()
        post { if (isAttachedToWindow) move.start(at, 1f) }
    }

    fun close(slow: Boolean) {
        closing = true
        val end = {
            home.removeView(this)
            home.glass.set("popup", 0f)
            home.recede(0f)
        }
        if (slow && isAttachedToWindow && card.width > 0) move.start(at, 0f) { end() }
        else {
            move.stop()
            end()
        }
    }

    private fun show(t: Float) {
        at = t
        if (card.width == 0) return
        card.pivotX = spot.centerX() - card.left
        card.pivotY = spot.centerY() - card.top
        val s = .4f + .6f * t
        card.scaleX = s
        card.scaleY = s
        card.alpha = (t * 1.8f).coerceIn(0f, 1f)
        bar?.alpha = t.coerceIn(0f, 1f)
        setBackgroundColor((0x4D * t.coerceIn(0f, 1f)).toInt() shl 24)
        home.recede(t)
        home.glass.set("popup", t)
    }

    /** The corner to pull, drawn as a short bend around it. */
    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c)
        val r = round() + 6f.dp
        val x = card.right + 6f.dp
        val y = card.bottom + 6f.dp
        pen.style = Paint.Style.STROKE
        pen.strokeCap = Paint.Cap.ROUND
        pen.strokeWidth = (if (pulled) 5f else 4f).dp
        pen.color = Color.argb((210 * at.coerceIn(0f, 1f)).toInt(), 255, 255, 255)
        c.drawArc(x - 2 * r, y - 2 * r, x, y, 12f, 66f, false, pen)
    }

    private fun round() = maxOf(8, Prefs.widgetRound.value).dp.toFloat()

    private fun onCorner(e: MotionEvent) =
        e.x > card.right - 14.dp &&
            e.x < card.right + 34.dp &&
            e.y > card.bottom - 14.dp &&
            e.y < card.bottom + 34.dp

    override fun onInterceptTouchEvent(e: MotionEvent) =
        e.actionMasked == MotionEvent.ACTION_DOWN && onCorner(e)

    /** While it closes, touches go to what is below. */
    override fun dispatchTouchEvent(e: MotionEvent) =
        !(closing && e.actionMasked == MotionEvent.ACTION_DOWN) && super.dispatchTouchEvent(e)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.x
                y0 = e.y
                w0 = item.w
                h0 = item.h
                pulled = onCorner(e)
                if (pulled) Motion.buzz(this, false)
                invalidate()
            }
            MotionEvent.ACTION_MOVE ->
                if (pulled) {
                    val step = if (Prefs.halfCells.value) 1 else 2
                    fun by(d: Float, cell: Float) = (d / cell / step).roundToInt() * step
                    val w = (w0 + by(e.x - x0, page.cellW)).coerceIn(2, Prefs.deskCols.value * 2)
                    val h = (h0 + by(e.y - y0, page.cellH)).coerceIn(2, Prefs.deskRows.value * 2)
                    if (w != item.w || h != item.h) {
                        item.w = w
                        item.h = h
                        Motion.buzz(this, false)
                        requestLayout()
                    }
                }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL ->
                if (pulled) {
                    pulled = false
                    Store.save(item)
                    invalidate()
                } else if (abs(e.x - x0) < 20.dp && abs(e.y - y0) < 20.dp) home.closePopup()
        }
        return true
    }

    /** A long press on the widget: its own options, when it has any. */
    fun held(): Boolean {
        if (bar != null || !home.act.canReconfigure(item)) return false
        val ui = Ui(home.act, true)
        bar =
            ui.tools(
                    listOf(
                        ui.tool(R.drawable.s_tune, words(R.string.options)) {
                            home.closePopup()
                            home.act.reconfigure(item)
                        }
                    )
                )
                .also { addView(it, LayoutParams(108.dp, WRAP_CONTENT)) }
        return true
    }
}
