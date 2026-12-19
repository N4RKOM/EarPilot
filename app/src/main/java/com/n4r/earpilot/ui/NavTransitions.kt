package com.n4r.earpilot.ui

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/**
 * Page transitions, driven by the theme's expressive motion springs so they can be interrupted
 * (a quick back press mid-transition) and follow a predictive back gesture.
 *
 * - [sharedAxis]: M3 shared axis X for going deeper and back: pages slide a short distance
 *   in the direction of travel while cross-fading.
 * - [fadeThrough]: M3 fade through for pages that replace one another without hierarchy,
 *   such as the detail pane of list-detail.
 */
@Immutable
internal class PageTransitions(
    val enter: EnterTransition,
    val exit: ExitTransition,
    val popEnter: EnterTransition,
    val popExit: ExitTransition,
)

/** How far a page travels in the shared axis transition, as in the M3 motion spec. */
private val SHARED_AXIS_DISTANCE = 30.dp

/** The incoming page grows from this scale in the fade through transition. */
private const val FADE_THROUGH_INITIAL_SCALE = 0.92f

@Composable
internal fun sharedAxisTransitions(): PageTransitions {
    val motion = MaterialTheme.motionScheme
    val distance = with(LocalDensity.current) { SHARED_AXIS_DISTANCE.roundToPx() }
    val slide = motion.defaultSpatialSpec<IntOffset>()
    val fadeInSpec = motion.defaultEffectsSpec<Float>()
    val fadeOutSpec = motion.fastEffectsSpec<Float>()
    return PageTransitions(
        enter = slideInHorizontally(slide) { distance } + fadeIn(fadeInSpec),
        exit = slideOutHorizontally(slide) { -distance } + fadeOut(fadeOutSpec),
        popEnter = slideInHorizontally(slide) { -distance } + fadeIn(fadeInSpec),
        popExit = slideOutHorizontally(slide) { distance } + fadeOut(fadeOutSpec),
    )
}

@Composable
internal fun fadeThroughTransitions(): PageTransitions {
    val motion = MaterialTheme.motionScheme
    // Effects specs, not spatial ones: the scale must not overshoot past full size.
    val enter = fadeIn(motion.defaultEffectsSpec()) +
        scaleIn(motion.defaultEffectsSpec(), initialScale = FADE_THROUGH_INITIAL_SCALE)
    val exit = fadeOut(motion.fastEffectsSpec())
    return PageTransitions(enter = enter, exit = exit, popEnter = enter, popExit = exit)
}
