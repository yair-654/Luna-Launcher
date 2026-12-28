package io.github.yair654.launcher

import android.app.Activity
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.WindowManager

/**
 * The optional blur behind the drawer and open folders: Android blurs the wallpaper, and our own
 * icons are blurred here.
 */
class Glass(private val act: Activity, private val behind: () -> List<View>) {
    private val asked = HashMap<String, Float>()
    private var now = -1
    private var wall = 0

    /** The drawer and folders each report how far open they are. The highest wins. */
    fun set(who: String, amount: Float) {
        asked[who] = amount
        if (Build.VERSION.SDK_INT < 31) return
        val r =
            if (on(act))
                ((asked.values.maxOrNull() ?: 0f) *
                        Prefs.glassStrength.value *
                        act.resources.displayMetrics.density)
                    .toInt()
            else 0
        // Blur the icons on every frame, but the wallpaper only in a few steps because it's
        // expensive.
        val full =
            (Prefs.glassStrength.value * act.resources.displayMetrics.density)
                .toInt()
                .coerceAtLeast(1)
        val step = if (r == 0) 0 else (r * STEPS + full - 1) / full * full / STEPS
        if (step != wall) {
            wall = step
            act.window.attributes =
                act.window.attributes.apply {
                    flags =
                        if (step > 0) flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
                        else flags and WindowManager.LayoutParams.FLAG_BLUR_BEHIND.inv()
                    blurBehindRadius = step
                }
        }
        if (r == now || r != 0 && kotlin.math.abs(r - now) < 3) return
        now = r
        val e =
            if (r > 0) RenderEffect.createBlurEffect(r / 2f, r / 2f, Shader.TileMode.CLAMP)
            else null
        behind().forEach { it.setRenderEffect(e) }
    }

    companion object {
        private const val STEPS = 5

        fun can(a: Activity) =
            Build.VERSION.SDK_INT >= 31 && a.windowManager.isCrossWindowBlurEnabled

        fun on(a: Activity) = Prefs.glass.value && can(a)

        /** A background's color: thinner over glass, or there would be no glass to see. */
        fun thin(a: Activity, color: Int) =
            if (on(a))
                color and 0xFFFFFF or ((android.graphics.Color.alpha(color) * .55f).toInt() shl 24)
            else color
    }
}
