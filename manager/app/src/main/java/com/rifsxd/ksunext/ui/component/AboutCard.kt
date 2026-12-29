package com.rifsxd.ksunext.ui.component

import android.animation.ValueAnimator

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.rifsxd.ksunext.BuildConfig
import com.rifsxd.ksunext.R

private const val DEVELOPER_NAME = "Prime Monir"
private const val DEVELOPER_SITE = "https://prime-web.netlify.app/"
private const val UPSTREAM_NAME = "KernelSU Next"

private val HeaderColors = listOf(
    Color(0xFF2B2D6B),
    Color(0xFF5E60E8),
    Color(0xFF3F41C4),
    Color(0xFF5E60E8)
)

@Preview
@Composable
fun AboutCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        tonalElevation = 6.dp
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
        ) {
            AboutHeader()
            AboutBody()
        }
    }
}

@Composable
fun AboutDialog(dismiss: () -> Unit) {
    Dialog(onDismissRequest = { dismiss() }) {
        AboutCard()
    }
}

@Composable
private fun AboutHeader() {
    // Slowly drifting gradient behind the logo
    val transition = rememberInfiniteTransition(label = "prime_header")
    val motionEnabled = ValueAnimator.areAnimatorsEnabled()
    val shift by transition.animateFloat(
        initialValue = 0f,
        targetValue = if (motionEnabled) 900f else 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "shift"
    )
    val pulse by transition.animateFloat(
        initialValue = 0.96f,
        targetValue = if (motionEnabled) 1.04f else 0.96f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    // Light sweep that glides across the logo every few seconds
    val sweep by transition.animateFloat(
        initialValue = -250f,
        targetValue = if (motionEnabled) 450f else -250f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweep"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.linearGradient(
                    colors = HeaderColors,
                    start = Offset(shift, 0f),
                    end = Offset(shift + 700f, 500f),
                    tileMode = TileMode.Mirror
                )
            )
            .padding(vertical = 28.dp, horizontal = 24.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Surface(
                modifier = Modifier
                    .size(72.dp)
                    .scale(if (motionEnabled) pulse else 1f),
                color = Color.Black,
                shape = CircleShape,
                shadowElevation = 8.dp
            ) {
                Image(
                    painter = painterResource(id = R.drawable.prime_patch_logo),
                    contentDescription = null,
                    modifier = Modifier
                        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        Color.White.copy(alpha = 0.40f),
                                        Color.Transparent
                                    ),
                                    start = Offset(sweep, 0f),
                                    end = Offset(sweep + 140f, 140f)
                                ),
                                blendMode = BlendMode.SrcAtop
                            )
                        }
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = stringResource(id = R.string.app_name),
                color = Color.White,
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "v${BuildConfig.VERSION_NAME.removePrefix("v")}",
                color = Color.White.copy(alpha = 0.85f),
                fontSize = 13.sp
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "কথার চেয়ে কাজেই আমার পরিচয়",
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun AboutBody() {
    val uriHandler = LocalUriHandler.current

    Column(modifier = Modifier.padding(horizontal = 22.dp, vertical = 18.dp)) {
        SectionTitle("About Prime Patch")
        Text(
            text = "Prime Patch is a kernel-based root management app for Android. " +
                    "It lets you grant or deny root per app, manage modules, " +
                    "control mount and SELinux behaviour with per-app profiles, " +
                    "and review root activity through the built-in log.",
            style = MaterialTheme.typography.bodyMedium
        )

        Spacer(Modifier.height(16.dp))
        SectionTitle("Highlights")
        listOf(
            "Per-app root permissions and profiles",
            "Module manager with backup & restore",
            "KernelSU Next-based root-management foundation",
            "Transparent compatibility and recovery guidance",
            "WebUI support for modules",
            "Superuser activity log",
            "Premium Material 3 interface with accessible motion"
        ).forEach { line ->
            Row(
                modifier = Modifier.padding(vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
                Spacer(Modifier.width(10.dp))
                Text(text = line, style = MaterialTheme.typography.bodyMedium)
            }
        }

        Spacer(Modifier.height(18.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Developer",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = DEVELOPER_NAME,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Version ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { uriHandler.openUri(DEVELOPER_SITE) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Visit website")
                }
                Button(
                    onClick = { uriHandler.openUri("mailto:primemonir3.0@gmail.com") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Email support")
                }
                Button(
                    onClick = { uriHandler.openUri("https://t.me/Primemonir") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Telegram")
                }
                Button(
                    onClick = { uriHandler.openUri("https://youtube.com/@pm-tech01") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("YouTube")
                }
                Button(
                    onClick = { uriHandler.openUri("https://github.com/primemonir/Prime-Patch") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("GitHub — Source Code")
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Text(
            text = "Prime Patch 1.0.0 · KernelSU Next-based manager",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Based on $UPSTREAM_NAME",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Open source under GPL-3.0 · Prime Monir",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(bottom = 6.dp)
    )
}
