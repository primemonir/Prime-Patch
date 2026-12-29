package com.rifsxd.ksunext.ui.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import com.rifsxd.ksunext.Natives
import com.rifsxd.ksunext.ui.prime.CheckLevel
import com.rifsxd.ksunext.ui.prime.PrimeScoreRing
import com.rifsxd.ksunext.ui.prime.PrimeSectionHeader
import com.rifsxd.ksunext.ui.prime.PrimeSecurity
import com.rifsxd.ksunext.ui.prime.PrimeTitle
import com.rifsxd.ksunext.ui.prime.SecurityCheck
import com.rifsxd.ksunext.ui.prime.SecurityReport
import com.rifsxd.ksunext.ui.prime.primeAppear
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Destination<RootGraph>
@Composable
fun SecurityScreen(navigator: DestinationsNavigator) {
    val context = LocalContext.current
    var scanKey by remember { mutableStateOf(0) }
    var report by remember { mutableStateOf<SecurityReport?>(null) }

    LaunchedEffect(scanKey) {
        report = null
        report = withContext(Dispatchers.IO) {
            PrimeSecurity.evaluate(context, Natives.isManager)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 130.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        PrimeTitle(
            title = "Security Center",
            subtitle = "Live checks of this device. No root needed.",
            modifier = Modifier
                .padding(top = 20.dp)
                .primeAppear(0)
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp)
                .primeAppear(0),
            contentAlignment = Alignment.Center
        ) {
            PrimeScoreRing(
                score = report?.score,
                caption = report?.let { PrimeSecurity.gradeFor(it) } ?: "Scanning"
            )
        }

        report?.let { r ->
            Text(
                text = "${r.passed} of ${r.scored} checks passed",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.fillMaxWidth(),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
            PrimeSectionHeader("Checks")
            r.checks.forEachIndexed { i, check ->
                SecurityCheckCard(check, Modifier.primeAppear(i + 1))
            }
            OutlinedButton(
                onClick = { scanKey += 1 },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Scan again")
            }
        }
    }
}

@Composable
private fun SecurityCheckCard(check: SecurityCheck, modifier: Modifier = Modifier) {
    val tint = when (check.level) {
        CheckLevel.GOOD -> Color(0xFF2E9E6B)
        CheckLevel.WARN -> Color(0xFFE0A030)
        CheckLevel.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val icon = when (check.level) {
        CheckLevel.GOOD -> Icons.Filled.CheckCircle
        CheckLevel.WARN -> Icons.Filled.Warning
        CheckLevel.INFO -> Icons.Filled.Info
    }
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(tint.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = check.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = check.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
