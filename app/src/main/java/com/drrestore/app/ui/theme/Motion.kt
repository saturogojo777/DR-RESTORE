package com.drrestore.app.ui.theme

import android.provider.Settings
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/**
 * Motion, on springs.
 *
 * M3 Expressive moved motion from durations to spring physics: spatial springs may overshoot (they
 * move position, size, corners), effect springs never do (they change colour and opacity, and an
 * overshooting colour flashes a wrong shade). Two families, three speeds — those are the only values
 * this app uses, so every animation feels like the same product.
 *
 * `ANIMATOR_DURATION_SCALE = 0` means the user turned animations off in the system settings; every
 * spring then collapses to a snap and the staggered entrance is skipped ([rememberReduceMotion]).
 */
object DrMotion {

    /** Move something: may bounce a little. */
    fun <T> spatial(): FiniteAnimationSpec<T> = spring(
        dampingRatio = 0.8f,
        stiffness = Spring.StiffnessMediumLow,
    )

    /** Small things — a chip's scale, a chevron's rotation. */
    fun <T> spatialFast(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.6f, stiffness = 900f)

    /** Colour, alpha, elevation: critically damped, never bounces. */
    fun <T> effects(): FiniteAnimationSpec<T> = tween(durationMillis = 220, easing = FastOutSlowInEasing)

    fun <T> effectsShort(): FiniteAnimationSpec<T> = tween(durationMillis = 140, easing = FastOutSlowInEasing)

    /** Stagger step between sections that appear together. */
    const val STAGGER_MS = 55L
    const val ENTER_MS = 260
}

@Composable
fun rememberReduceMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE) == 0f
        }.getOrDefault(false)
    }
}
