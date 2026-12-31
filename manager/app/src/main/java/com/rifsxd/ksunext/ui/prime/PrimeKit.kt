package com.rifsxd.ksunext.ui.prime

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

/** Cards rise and fade in one after another. index = position in the list. */
fun Modifier.primeAppear(index: Int = 0): Modifier = composed {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            progress.snapTo(1f)
        } else {
            delay(index * 70L)
            progress.animateTo(1f, tween(durationMillis = 520, easing = FastOutSlowInEasing))
        }
    }
    this.graphicsLayer {
        alpha = progress.value
        translationY = (1f - progress.value) * 48f
    }
}

@Composable
fun PrimeSectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = Color(0xFF16A34A),
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.4.sp,
        modifier = modifier.padding(start = 4.dp, top = 8.dp)
    )
}

/** Circular gauge: rotating tick ring, gradient arc that sweeps to the score, counting number. */
@Composable
fun PrimeScoreRing(
    score: Int?,
    caption: String,
    modifier: Modifier = Modifier,
    ringSize: Dp = 176.dp,
    centerText: String? = null
) {
    val animationsEnabled = ValueAnimator.areAnimatorsEnabled()
    val target = (score ?: 0).coerceIn(0, 100) / 100f
    val progress = remember { Animatable(0f) }
    LaunchedEffect(score, animationsEnabled) {
        if (animationsEnabled) {
            progress.animateTo(target, tween(durationMillis = 1400, easing = FastOutSlowInEasing))
        } else {
            progress.snapTo(target)
        }
    }
    val spin = if (animationsEnabled) {
        val infinite = rememberInfiniteTransition(label = "prime_ring")
        val animatedSpin by infinite.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(durationMillis = 24000, easing = LinearEasing)),
            label = "prime_ring_spin"
        )
        animatedSpin
    } else {
        0f
    }
    val primary = MaterialTheme.colorScheme.primary
    val accent = MaterialTheme.colorScheme.tertiary
    val track = MaterialTheme.colorScheme.surfaceVariant
    val tick = MaterialTheme.colorScheme.onSurfaceVariant

    Box(modifier = modifier.size(ringSize), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val minDim = size.minDimension
            val stroke = minDim * 0.075f
            val inset = stroke / 2f + minDim * 0.06f
            val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)

            rotate(spin) {
                val r = minDim / 2f - minDim * 0.02f
                for (i in 0 until 60) {
                    val a = Math.toRadians(i * 6.0)
                    val p = Offset(
                        center.x + (r * cos(a)).toFloat(),
                        center.y + (r * sin(a)).toFloat()
                    )
                    val major = i % 5 == 0
                    drawCircle(
                        color = tick.copy(alpha = if (major) 0.55f else 0.22f),
                        radius = if (major) 2.6f else 1.6f,
                        center = p
                    )
                }
            }

            drawArc(
                color = track,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = stroke)
            )
            rotate(-90f) {
                drawArc(
                    brush = Brush.sweepGradient(listOf(primary, accent, primary)),
                    startAngle = 0f,
                    sweepAngle = 360f * progress.value,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val shown by animateIntAsState(
                targetValue = score ?: 0,
                animationSpec = tween(durationMillis = if (animationsEnabled) 1400 else 0),
                label = "prime_ring_number"
            )
            Text(
                text = centerText ?: if (score == null) "…" else shown.toString(),
                fontSize = (ringSize.value * if (centerText != null) 0.34f else 0.26f).sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = caption,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** Big gradient screen title with a quiet subtitle. */
@Composable
fun PrimeTitle(title: String, subtitle: String, modifier: Modifier = Modifier) {
    val brush = Brush.linearGradient(
        listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)
    )
    Column(modifier = modifier) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineLarge.copy(brush = brush),
            fontSize = 36.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = (-0.5).sp
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
