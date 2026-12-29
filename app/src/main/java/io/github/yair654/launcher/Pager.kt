package io.github.yair654.launcher

import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign

/** Horizontal pages, used for the home screen, the dock and the drawer tabs. */
open class Pager(c: Context) : ViewGroup(c) {
    /** Which page is in view; 1.5 is halfway between the second and the third. */
    var pos = 0f
        private set

    var effect = "none"
    var loop = false
    /**
     * Whether it follows a finger by itself. The home screen's is moved by HomeView, which has more
     * gestures to tell apart.
     */
    var touch = false
    var onMove: ((Float) -> Unit)? = null
    var onSettle: ((Int) -> Unit)? = null
    private val spring = Spring(this, 260f) { place(it) }
    val count
        get() = childCount

    /**
     * Pages that are skipped now. Everything about moving counts only the others, [pos] too; pages
     * themselves always keep their numbers.
     */
    var hidden = emptySet<Int>()
        set(v) {
            if (v == field) return
            val at = target
            spring.stop()
            field = v
            place(spotOf(at).toFloat())
            onSettle?.invoke(current)
        }

    val seen
        get() = if (hidden.isEmpty()) count else (0 until count).count { it !in hidden }

    private fun pageAt(spot: Int) =
        if (hidden.isEmpty()) spot
        else (0 until count).filter { it !in hidden }.getOrElse(spot) { 0 }

    /** Where a page is among those that show; for a hidden one, the place it would have. */
    fun spotOf(page: Int) =
        if (hidden.isEmpty()) page
        else (0 until page).count { it !in hidden }.coerceAtMost((seen - 1).coerceAtLeast(0))

    val current
        get() = pageAt(wrap(pos.roundToInt()))

    /** The page it is going to, or is on. */
    val target
        get() = if (spring.running) pageAt(wrap(spring.goal.roundToInt())) else current

    /** The page next to that one, or null at the end. */
    fun beside(by: Int): Int? {
        val to = spotOf(target) + by
        return if (to in 0 until seen || looping) pageAt(wrap(to)) else null
    }

    val moving
        get() = spring.running

    private val looping
        get() = loop && seen > 1

    /** The next page is to the right, or to the left where one reads from the right. */
    private val way
        get() = if (layoutDirection == LAYOUT_DIRECTION_RTL) -1 else 1

    init {
        clipChildren = false
        clipToPadding = false
    }

    private fun wrap(i: Int) =
        if (seen == 0) 0 else if (looping) Math.floorMod(i, seen) else i.coerceIn(0, seen - 1)

    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        val h = MeasureSpec.getSize(hs)
        setMeasuredDimension(w, h)
        for (i in 0 until childCount) getChildAt(i)
            .measure(
                MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY),
            )
    }

    override fun onLayout(ch: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) getChildAt(i).layout(0, 0, r - l, b - t)
        place(pos)
    }

    /** How far the page at a spot is from the middle now, the short way round when they loop. */
    fun offset(i: Int): Float {
        var d = i - pos
        if (looping) {
            val n = seen
            d -= n * floor((d + n / 2f) / n)
            if (n == 2 && d == -1f && pos > wrap(pos.roundToInt())) d = 1f
        }
        return d
    }

    private fun place(p: Float) {
        pos = p
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (i in hidden) {
                v.visibility = View.INVISIBLE
                continue
            }
            val d = offset(spotOf(i))
            val see = abs(d) < 1f || overview
            // Hidden pages cost nothing to draw, and TalkBack and taps don't find them.
            v.visibility = if (see) View.VISIBLE else View.INVISIBLE
            if (see)
                if (overview) {
                    Effects.reset(v)
                    v.translationX = d * way * width * 1.04f
                } else Effects.apply(v, effect, d * way)
        }
        onMove?.invoke(p)
    }

    /** All pages plainly side by side, as when managing pages. */
    var overview = false
        set(v) {
            field = v
            place(pos)
        }

    fun jump(i: Int) {
        spring.stop()
        place(wrap(spotOf(i)).toFloat())
        onSettle?.invoke(current)
    }

    fun grab() {
        spring.stop()
        startPos = pos
    }

    private var startPos = 0f

    /** dx in pixels since grab. Past the first or last page it follows less and less. */
    fun drag(dx: Float) {
        var p = startPos - way * dx / width.coerceAtLeast(1)
        if (!looping) {
            val end = (seen - 1).coerceAtLeast(0).toFloat()
            if (p < 0) p = -give(-p) else if (p > end) p = end + give(p - end)
        }
        place(p)
    }

    private fun give(x: Float) = .22f * x / (x + .5f)

    /** Lets go at a speed in pixels a second. */
    fun release(vx: Float) {
        val w = width.coerceAtLeast(1)
        val speed = -way * vx / w
        val moved = pos - startPos
        val fast =
            abs(vx) > 380 * resources.displayMetrics.density &&
                (moved == 0f || sign(speed) == sign(moved))
        val from = startPos.roundToInt()
        go(
            if (fast) from + sign(speed).toInt()
            else if (abs(moved) > .5f) pos.roundToInt()
            else if (abs(moved) > .33f) from + sign(moved).toInt() else from,
            speed,
        )
    }

    fun go(to: Int, speed: Float = 0f) {
        val end = if (looping) to else to.coerceIn(0, (seen - 1).coerceAtLeast(0))
        spring.start(pos, end.toFloat(), speed) {
            place(wrap(end).toFloat())
            onSettle?.invoke(current)
        }
    }

    /** To a page by the nearest way. */
    fun goTo(page: Int) {
        val d = offset(spotOf(page))
        go((pos + d).roundToInt())
    }

    // Following a finger by itself
    private val slop = ViewConfiguration.get(c).scaledPagingTouchSlop
    private var x0 = 0f
    private var y0 = 0f
    private var held = false
    private var speed: VelocityTracker? = null

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        if (!touch) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                x0 = e.x
                y0 = e.y
                held = moving
                speed?.recycle()
                speed = VelocityTracker.obtain()
                speed?.addMovement(e)
                if (held) {
                    grab()
                    parent.requestDisallowInterceptTouchEvent(true)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                speed?.addMovement(e)
                if (
                    !held &&
                        seen > 1 &&
                        abs(e.x - x0) > slop &&
                        abs(e.x - x0) > abs(e.y - y0) * 1.4f
                ) {
                    held = true
                    x0 += if (e.x > x0) slop else -slop
                    grab()
                    parent.requestDisallowInterceptTouchEvent(true)
                }
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL ->
                if (held) {
                    release(0f)
                    held = false
                }
        }
        return held
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!touch) return false
        speed?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (held) drag(e.x - x0) else onInterceptTouchEvent(e)
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL ->
                if (held) {
                    if (e.actionMasked == MotionEvent.ACTION_UP) drag(e.x - x0)
                    speed?.computeCurrentVelocity(1000)
                    release(
                        if (e.actionMasked == MotionEvent.ACTION_UP) speed?.xVelocity ?: 0f else 0f
                    )
                    held = false
                }
        }
        return true
    }
}
