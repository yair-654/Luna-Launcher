package io.github.yair654.launcher

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.res.Resources
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

val Int.dp
    get() = (this * Resources.getSystem().displayMetrics.density).roundToInt()
val Float.dp
    get() = this * Resources.getSystem().displayMetrics.density

/**
 * A critically damped spring. It continues with the finger's speed and can be caught at any time.
 */
class Spring(
    private val view: View,
    private val strength: Float = 320f,
    private val near: Float = .001f,
    private val set: (Float) -> Unit,
) {
    private var at = 0f
    private var to = 0f
    private var v = 0f
    private var last = 0L
    private var done: (() -> Unit)? = null
    var running = false
        private set

    val goal
        get() = to

    private val tick =
        object : Runnable {
            override fun run() {
                if (!running) return
                val now =
                    view.drawingTime.takeIf { it > 0 } ?: android.os.SystemClock.uptimeMillis()
                // Catch up after a dropped frame, but not in one big jump.
                val dt = ((if (last == 0L) 16 else now - last).coerceIn(1, 40)) / 1000f
                last = now
                val w = sqrt(strength) * Prefs.speed.value / 100f
                // Closed-form solution, so it looks the same at 60 and 120 Hz.
                val x = at - to
                val c = v + w * x
                val e = exp(-w * dt)
                at = to + (x + c * dt) * e
                v = (v - w * c * dt) * e
                if (abs(at - to) < near && abs(v) < near * 20) {
                    running = false
                    at = to
                    set(at)
                    done?.also { done = null }?.invoke()
                } else {
                    set(at)
                    view.postOnAnimation(this)
                }
            }
        }

    fun start(from: Float, goal: Float, speed: Float = 0f, then: (() -> Unit)? = null) {
        stop()
        at = from
        to = goal
        v = speed
        last = 0
        done = then
        if (!ValueAnimator.areAnimatorsEnabled()) {
            at = goal
            set(goal)
            done = null
            then?.invoke()
            return
        }
        running = true
        view.postOnAnimation(tick)
    }

    fun stop() {
        running = false
        done = null
        view.removeCallbacks(tick)
    }
}

object Motion {
    val out = PathInterpolator(.05f, .7f, .1f, 1f)

    fun time(ms: Int) = (ms * 100L / Prefs.speed.value).coerceAtLeast(1)

    fun run(
        ms: Int,
        ip: android.animation.TimeInterpolator = out,
        step: (Float) -> Unit,
        end: () -> Unit = {},
    ): Animator =
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = time(ms)
            interpolator = ip
            addUpdateListener { step(it.animatedValue as Float) }
            addListener(
                object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: Animator) = end()
                }
            )
            start()
        }

    fun buzz(v: View, strong: Boolean = true) {
        if (Prefs.haptics.value)
            v.performHapticFeedback(
                if (strong) HapticFeedbackConstants.LONG_PRESS
                else HapticFeedbackConstants.CLOCK_TICK
            )
    }
}

/**
 * How pages move past each other. d is how far a page is from the middle: 0 in view, 1 one page to
 * the right.
 */
object Effects {
    fun reset(v: View) {
        v.rotation = 0f
        v.rotationX = 0f
        v.rotationY = 0f
        v.scaleX = 1f
        v.scaleY = 1f
        v.alpha = 1f
        v.pivotX = v.width / 2f
        v.pivotY = v.height / 2f
        v.translationZ = 0f
    }

    fun apply(v: View, name: String, d: Float) {
        reset(v)
        val w = v.width.toFloat()
        val h = v.height.toFloat()
        val a = abs(d)
        v.translationX = d * w
        if (d == 0f || a >= 1f) return
        v.cameraDistance = 9000f * v.resources.displayMetrics.density
        when (name) {
            "fade" -> {
                v.translationX = d * w * .35f
                v.alpha = max(0f, 1 - a * 1.6f)
            }
            "zoom" -> {
                val s = 1 - a * .45f
                v.scaleX = s
                v.scaleY = s
                v.alpha = 1 - a * .7f
                v.translationX = d * w * .85f
            }
            "cube" -> {
                v.pivotX = if (d < 0) w else 0f
                v.rotationY = 90 * d
                v.alpha = if (a > .98f) 0f else 1f
            }
            "cube_in" -> {
                v.pivotX = if (d < 0) w else 0f
                v.rotationY = -88 * d
                v.cameraDistance = 14000f * v.resources.displayMetrics.density
            }
            "stack" ->
                if (d > 0) {
                    val s = 1 - a * .3f
                    v.translationX = 0f
                    v.scaleX = s
                    v.scaleY = s
                    v.alpha = 1 - a
                } else v.translationZ = 1f
            "flip" -> {
                v.translationX = 0f
                v.rotationY = -180 * d
                v.alpha = if (a > .5f) 0f else 1f
            }
            "door" -> {
                v.pivotX = if (d < 0) 0f else w
                v.translationX = 0f
                v.rotationY = 90 * d
                v.alpha = 1 - a
            }
            "tilt" -> {
                v.pivotX = if (d < 0) w else 0f
                v.rotationY = 28 * d
            }
            "windmill" -> {
                v.pivotY = h * 1.6f
                v.rotation = d * 34
                v.translationX = 0f
                v.alpha = if (a > .97f) 0f else 1f
            }
            "accordion" -> {
                v.pivotX = if (d < 0) w else 0f
                v.scaleX = 1 - a
            }
            "throw" -> {
                val s = 1 + a * .5f * (if (d < 0) 1 else -1)
                v.scaleX = s
                v.scaleY = s
                v.rotation = d * 12
                v.alpha = 1 - a
            }
        }
    }
}
