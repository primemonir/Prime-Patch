package com.rifsxd.ksunext.ui.prime

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

data class PrimeDockItem(
    val label: String,
    val iconSelected: ImageVector,
    val iconIdle: ImageVector
)

/**
 * Prime Dock v2.
 * The bar has a smooth notch cut into its top edge. A single glowing orb floats inside that notch.
 * When the tab changes, the notch and the orb glide to the new tab on a spring, the orb bounces,
 * its icon cross-fades, and the label under it changes.
 */
@Composable
fun PrimeDock(
    items: List<PrimeDockItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val barColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val primary = MaterialTheme.colorScheme.primary
    val idleTint = MaterialTheme.colorScheme.onSurfaceVariant
    val count = items.size.coerceAtLeast(1)

    var widthPx by remember { mutableStateOf(0) }

    val slot by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow),
        label = "prime_dock_slot"
    )

    val bounce = remember { Animatable(1f) }
    LaunchedEffect(selectedIndex) {
        bounce.snapTo(0.78f)
        bounce.animateTo(
            1f,
            spring(dampingRatio = Spring.DampingRatioHighBouncy, stiffness = Spring.StiffnessMedium)
        )
    }

    val infinite = rememberInfiniteTransition(label = "prime_dock_fx")
    val ringAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 3200, easing = LinearEasing)),
        label = "prime_dock_ring"
    )
    val halo by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            tween(durationMillis = 1800, easing = FastOutSlowInEasing),
            RepeatMode.Restart
        ),
        label = "prime_dock_halo"
    )

    val totalHeight = 110.dp
    val barTop = 36.dp
    val orbSize = 56.dp
    val notchDepth = 26.dp

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(totalHeight)
                .onSizeChanged { widthPx = it.width }
        ) {
            // Bar with notch + glow under the orb
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val top = barTop.toPx()
                val corner = 24.dp.toPx()
                val hw = 46.dp.toPx()
                val depth = notchDepth.toPx()
                val cx = (slot + 0.5f) * (w / count)

                val x0 = (cx - hw * 1.5f).coerceAtLeast(corner)
                val x1 = (cx + hw * 1.5f).coerceAtMost(w - corner)

                val path = Path().apply {
                    moveTo(0f, h)
                    lineTo(0f, top + corner)
                    quadraticTo(0f, top, corner, top)
                    lineTo(x0, top)
                    cubicTo(cx - hw * 0.8f, top, cx - hw * 0.9f, top + depth, cx, top + depth)
                    cubicTo(cx + hw * 0.9f, top + depth, cx + hw * 0.8f, top, x1, top)
                    lineTo(w - corner, top)
                    quadraticTo(w, top, w, top + corner)
                    lineTo(w, h)
                    close()
                }

                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(primary.copy(alpha = 0.30f), Color.Transparent),
                        center = Offset(cx, top - 6.dp.toPx()),
                        radius = 84.dp.toPx()
                    ),
                    radius = 84.dp.toPx(),
                    center = Offset(cx, top - 6.dp.toPx())
                )
                drawPath(path = path, color = barColor)
                drawPath(path = path, color = lineColor, style = Stroke(width = 1.dp.toPx()))
            }

            // Idle icons
            Row(modifier = Modifier.fillMaxSize()) {
                items.forEachIndexed { index, item ->
                    val selected = index == selectedIndex
                    val presence by animateFloatAsState(
                        targetValue = if (selected) 0f else 1f,
                        animationSpec = tween(260),
                        label = "prime_dock_idle"
                    )
                    val interaction = remember { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clickable(interactionSource = interaction, indication = null) {
                                if (!selected) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                onSelect(index)
                            },
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Icon(
                            imageVector = item.iconIdle,
                            contentDescription = item.label,
                            tint = idleTint,
                            modifier = Modifier
                                .padding(bottom = 24.dp)
                                .size(24.dp)
                                .graphicsLayer {
                                    alpha = presence
                                    val s = 0.6f + 0.4f * presence
                                    scaleX = s
                                    scaleY = s
                                }
                        )
                    }
                }
            }

            // The orb
            val orbPx = with(density) { orbSize.toPx() }
            val orbCenterY = with(density) { (barTop - 6.dp).toPx() }
            Box(
                modifier = Modifier
                    .offset {
                        val cx = (slot + 0.5f) * (widthPx.toFloat() / count)
                        IntOffset((cx - orbPx / 2f).roundToInt(), (orbCenterY - orbPx / 2f).roundToInt())
                    }
                    .size(orbSize),
                contentAlignment = Alignment.Center
            ) {
                // pulsing halo
                Box(
                    modifier = Modifier
                        .size(orbSize)
                        .graphicsLayer {
                            val s = 1f + 0.45f * halo
                            scaleX = s
                            scaleY = s
                            alpha = 0.40f * (1f - halo)
                        }
                        .background(primary, CircleShape)
                )
                // body
                Box(
                    modifier = Modifier
                        .size(orbSize)
                        .graphicsLayer {
                            scaleX = bounce.value
                            scaleY = bounce.value
                        }
                        .shadow(
                            elevation = 14.dp,
                            shape = CircleShape,
                            ambientColor = primary,
                            spotColor = primary
                        )
                        .background(
                            Brush.linearGradient(listOf(lerp(primary, Color.White, 0.30f), primary)),
                            CircleShape
                        )
                        .drawBehind {
                            rotate(ringAngle) {
                                drawCircle(
                                    brush = Brush.sweepGradient(
                                        listOf(Color.Transparent, Color.White.copy(alpha = 0.9f), Color.Transparent)
                                    ),
                                    radius = size.minDimension / 2f - 2.dp.toPx(),
                                    style = Stroke(width = 2.5.dp.toPx())
                                )
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Crossfade(
                        targetState = selectedIndex,
                        animationSpec = tween(280),
                        label = "prime_dock_icon"
                    ) { idx ->
                        val item = items.getOrNull(idx)
                        if (item != null) {
                            Icon(
                                imageVector = item.iconSelected,
                                contentDescription = item.label,
                                tint = Color.White,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                }
            }

            // Label under the notch
            val labelWidthDp = with(density) { (widthPx.toFloat() / count).toDp() }
            Box(
                modifier = Modifier
                    .offset {
                        val cx = (slot + 0.5f) * (widthPx.toFloat() / count)
                        val half = widthPx.toFloat() / count / 2f
                        IntOffset(
                            (cx - half).roundToInt(),
                            with(density) { (barTop + notchDepth + 8.dp).roundToPx() }
                        )
                    }
                    .width(labelWidthDp),
                contentAlignment = Alignment.TopCenter
            ) {
                Crossfade(
                    targetState = selectedIndex,
                    animationSpec = tween(240),
                    label = "prime_dock_label"
                ) { idx ->
                    Text(
                        text = items.getOrNull(idx)?.label ?: "",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = primary,
                        maxLines = 1
                    )
                }
            }
        }
        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsBottomHeight(WindowInsets.navigationBars)
                .background(barColor)
        )
    }
}
