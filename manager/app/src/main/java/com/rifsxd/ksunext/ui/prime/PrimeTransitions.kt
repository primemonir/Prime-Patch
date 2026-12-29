package com.rifsxd.ksunext.ui.prime

import android.animation.ValueAnimator

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.navigation.NavBackStackEntry
import com.ramcosta.composedestinations.animations.NavHostAnimatedDestinationStyle
import com.rifsxd.ksunext.ui.screen.BottomBarDestination

/**
 * Prime page transitions.
 *  - tab to tab: the page glides sideways with depth (scale) and a delayed fade
 *  - opening a detail page: it rises from below while the page behind recedes
 *  - closing a detail page: it sinks away while the page behind comes forward
 */
class PrimeTransitions(private val dir: Int) : NavHostAnimatedDestinationStyle() {

    private val emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    private val tabRoutes: List<String> = BottomBarDestination.entries.map { it.direction.route }

    private fun tabIndex(route: String?): Int = tabRoutes.indexOf(route)

    // Respect Android's system animation setting (including Remove animations).
    private fun motionDuration(milliseconds: Int): Int =
        if (ValueAnimator.areAnimatorsEnabled()) milliseconds else 0

    override val enterTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        val t = tabIndex(targetState.destination.route)
        val i = tabIndex(initialState.destination.route)
        if (t != -1 && i != -1) {
            val sign = (if (t > i) 1 else -1) * dir
            slideInHorizontally(
                animationSpec = tween(motionDuration(460), easing = emphasized),
                initialOffsetX = { (it * 0.28f).toInt() * sign }
            ) + fadeIn(tween(motionDuration(360), delayMillis = motionDuration(70), easing = LinearOutSlowInEasing)) +
                    scaleIn(tween(motionDuration(460), easing = emphasized), initialScale = 0.92f)
        } else {
            slideInVertically(
                animationSpec = tween(motionDuration(480), easing = emphasized),
                initialOffsetY = { (it * 0.10f).toInt() }
            ) + fadeIn(tween(motionDuration(340), delayMillis = motionDuration(60), easing = LinearOutSlowInEasing)) +
                    scaleIn(tween(motionDuration(480), easing = emphasized), initialScale = 0.94f)
        }
    }

    override val exitTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        val t = tabIndex(targetState.destination.route)
        val i = tabIndex(initialState.destination.route)
        if (t != -1 && i != -1) {
            val sign = (if (t > i) 1 else -1) * dir
            slideOutHorizontally(
                animationSpec = tween(motionDuration(360), easing = emphasized),
                targetOffsetX = { -(it * 0.20f).toInt() * sign }
            ) + fadeOut(tween(motionDuration(220))) + scaleOut(tween(motionDuration(360), easing = emphasized), targetScale = 0.94f)
        } else {
            fadeOut(tween(motionDuration(260))) + scaleOut(tween(motionDuration(420), easing = emphasized), targetScale = 0.92f)
        }
    }

    override val popEnterTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition = {
        val t = tabIndex(targetState.destination.route)
        val i = tabIndex(initialState.destination.route)
        if (t != -1 && i != -1) {
            val sign = (if (t > i) 1 else -1) * dir
            slideInHorizontally(
                animationSpec = tween(motionDuration(460), easing = emphasized),
                initialOffsetX = { (it * 0.28f).toInt() * sign }
            ) + fadeIn(tween(motionDuration(360), delayMillis = motionDuration(70), easing = LinearOutSlowInEasing)) +
                    scaleIn(tween(motionDuration(460), easing = emphasized), initialScale = 0.92f)
        } else {
            fadeIn(tween(motionDuration(340), delayMillis = motionDuration(60), easing = LinearOutSlowInEasing)) +
                    scaleIn(tween(motionDuration(420), easing = emphasized), initialScale = 1.06f)
        }
    }

    override val popExitTransition: AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition = {
        val t = tabIndex(targetState.destination.route)
        val i = tabIndex(initialState.destination.route)
        if (t != -1 && i != -1) {
            val sign = (if (t > i) 1 else -1) * dir
            slideOutHorizontally(
                animationSpec = tween(motionDuration(360), easing = emphasized),
                targetOffsetX = { -(it * 0.20f).toInt() * sign }
            ) + fadeOut(tween(motionDuration(220))) + scaleOut(tween(motionDuration(360), easing = emphasized), targetScale = 0.94f)
        } else {
            slideOutVertically(
                animationSpec = tween(motionDuration(420), easing = emphasized),
                targetOffsetY = { (it * 0.10f).toInt() }
            ) + fadeOut(tween(motionDuration(260))) + scaleOut(tween(motionDuration(420), easing = emphasized), targetScale = 0.94f)
        }
    }
}
