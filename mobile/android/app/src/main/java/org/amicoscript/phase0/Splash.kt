package org.amicoscript.phase0

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Outline
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.core.graphics.ColorUtils
import androidx.core.splashscreen.SplashScreenViewProvider
import kotlin.math.hypot
import kotlin.math.max

/** The launch blue at [progress]: from a circle around [button] that fills the window to the button itself. */
internal fun splashShape(width: Float, height: Float, button: Rect, progress: Float): Rect {
    val center = button.center
    val radius = hypot(max(center.x, width - center.x), max(center.y, height - center.y))
    return lerp(Rect(center, radius), button, progress)
}

/**
 * The launch blue closes onto Record, the way recording opens from it. Without the button it only fades.
 * [covering] tells whether it still lies behind the status bar, and [removed] when it is gone.
 */
internal fun SplashScreenViewProvider.close(button: Rect?, statusBar: Int, covering: (Boolean) -> Unit, removed: () -> Unit) {
    val splash = view
    // Some phones hand over a splash without its icon, and the library then throws.
    val mark = runCatching { iconView }.getOrNull()
    fun finish() { remove(); removed() }
    fun fade(duration: Long) {
        splash.animate().alpha(0f).setDuration(duration).withEndAction(::finish).start()
    }
    if (button == null || splash.width == 0) { covering(false); fade(180); return }

    val field = splash.context.getColor(R.color.splash_field)
    val record = splash.context.getColor(R.color.launcher_cobalt)
    var shape = splashShape(splash.width.toFloat(), splash.height.toFloat(), button, 0f)
    splash.outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) = shape.run {
            outline.setRoundRect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt(), minOf(width, height) / 2)
        }
    }
    splash.clipToOutline = true
    ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 340
        interpolator = PathInterpolator(.4f, 0f, .2f, 1f)
        addUpdateListener {
            val progress = it.animatedValue as Float
            shape = splashShape(splash.width.toFloat(), splash.height.toFloat(), button, progress)
            splash.invalidateOutline()
            mark?.alpha = (1 - progress * 4).coerceAtLeast(0f)
            if (field != record) splash.setBackgroundColor(ColorUtils.blendARGB(field, record, progress))
            covering(shape.top < statusBar / 2f)
        }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) = fade(90) // The label appears on the button.
        })
        start()
    }
}
