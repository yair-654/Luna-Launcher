package io.github.yair654.launcher

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import kotlin.math.abs

/** Widgets in one place. In [Store] they are in the stack's item, like apps in a folder. */
object Stacks {
    /** [i], or every widget in it, onto [on], which is a widget or a stack already. */
    fun put(i: Item, on: Item): Item {
        val new = if (i.kind == Kind.STACK) Store.inside(i) else listOf(i)
        val stack =
            if (on.kind == Kind.STACK) on
            else
                Item(
                        kind = Kind.STACK,
                        container = on.container,
                        screen = on.screen,
                        x = on.x,
                        y = on.y,
                        w = on.w,
                        h = on.h,
                        rank = on.rank,
                    )
                    .also {
                        it.tight = on.tight
                        Store.save(it)
                        on.container = it.id
                        on.rank = 0
                        Store.save(on)
                    }
        new.forEach { add(stack, it) }
        if (i.kind == Kind.STACK) Store.delete(i)
        return stack
    }

    /** At the end, and showing. */
    fun add(stack: Item, i: Item) {
        val last = Store.inside(stack)
        i.rank = (last.maxOfOrNull { it.rank } ?: -1) + 1
        i.container = stack.id
        stack.extra = "${last.size}"
        // One that waits for Android's permission is kept only once it has that.
        if (i.id != 0L || i.widgetId != 0) Store.save(i)
        Store.save(stack)
    }

    /** One place nearer to the first, or to the last. It stays the one that shows. */
    fun shift(i: Item, stack: Item, by: Int) {
        val l = Store.inside(stack).toMutableList()
        val at = l.indexOf(i)
        if (at < 0 || at + by !in l.indices) return
        l.add(at + by, l.removeAt(at))
        l.forEachIndexed { n, k -> k.rank = n }
        stack.extra = "${at + by}"
        Store.save(stack, *l.toTypedArray())
    }

    /** Back on the page, at the size it had. */
    fun takeOut(i: Item, stack: Item) {
        i.rank = 0
        Store.placeAnywhere(i, stack.screen)
        Store.save(i)
        Store.tidyFolder(stack)
    }
}

/** A stack on the page. A swipe sideways goes to the next widget; [HomeView] moves it. */
@SuppressLint("ViewConstructor")
class StackView(private val act: HomeActivity, val item: Item) : FrameLayout(act) {
    val pager = Pager(act)
    private var inside = emptyList<Item>()
    private val views = HashMap<Long, View>()
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    /** The dots show while it moves and for a moment after. */
    var seen = 0f
        private set

    /** Another of its widgets shows. */
    var onTurn: (() -> Unit)? = null
    private val fade = Runnable {
        Motion.run(
            400,
            step = {
                seen = 1 - it
                invalidate()
            },
        )
    }

    init {
        addView(pager)
        clipToOutline = true
        outlineProvider =
            object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) =
                    o.setRoundRect(0, 0, v.width, v.height, Prefs.widgetRound.value.dp.toFloat())
            }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        pager.onMove = { showDots() }
        pager.onSettle = { n ->
            if (item.extra != "$n" && inside.size > 1) {
                item.extra = "$n"
                Store.save(item)
                onTurn?.invoke()
            }
            describe()
        }
        sync()
    }

    val shown: Item?
        get() = inside.getOrNull(pager.current)

    val shownView: View?
        get() = shown?.let { views[it.id] }

    /** Whether a swipe that way stays in the stack. At its ends the page moves instead. */
    fun canGo(next: Boolean) = if (next) pager.target < pager.count - 1 else pager.target > 0

    fun sync() {
        val now = Store.inside(item)
        if (now == inside) return
        views.keys.filter { id -> now.none { it.id == id } }.forEach { views.remove(it) }
        inside = now
        pager.removeAllViews()
        for (i in now) {
            val v = views.getOrPut(i.id) { act.widgetView(i) }
            (v.parent as? ViewGroup)?.removeView(v)
            pager.addView(v)
        }
        pager.jump((item.extra.toIntOrNull() ?: 0).coerceIn(0, (now.size - 1).coerceAtLeast(0)))
    }

    /** One of its widgets got its number from Android. */
    fun renew(i: Item) {
        views.remove(i.id)
        inside = emptyList()
        sync()
    }

    private fun describe() {
        contentDescription = words(R.string.stack_page, pager.current + 1, pager.count)
    }

    fun showDots() {
        seen = 1f
        removeCallbacks(fade)
        postDelayed(fade, 1200)
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        invalidateOutline()
        showDots()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(fade)
        super.onDetachedFromWindow()
    }

    override fun dispatchDraw(c: Canvas) {
        super.dispatchDraw(c)
        val n = pager.count
        if (n < 2 || seen <= 0f) return
        val gap = 11f.dp
        val y = height - 11f.dp
        val x = width / 2f - gap * (n - 1) / 2
        // On a plate of their own, as a widget can have any color there.
        pen.color = Color.argb((110 * seen).toInt(), 0, 0, 0)
        c.drawRoundRect(x - 9.dp, y - 6.dp, x + gap * (n - 1) + 9.dp, y + 6.dp, 6f.dp, 6f.dp, pen)
        for (i in 0 until n) {
            val near = (1 - abs(pager.offset(i))).coerceIn(0f, 1f)
            pen.color = Color.argb(((120 + 135 * near) * seen).toInt(), 255, 255, 255)
            c.drawCircle(x + i * gap, y, (2f + near) * 1f.dp, pen)
        }
    }

    override fun onInitializeAccessibilityNodeInfo(i: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(i)
        if (canGo(true))
            i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (canGo(false))
            i.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(a: Int, b: Bundle?): Boolean {
        val by =
            when (a) {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 1
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -1
                else -> return super.performAccessibilityAction(a, b)
            }
        if (!canGo(by > 0)) return false
        pager.goTo(pager.target + by)
        return true
    }
}
