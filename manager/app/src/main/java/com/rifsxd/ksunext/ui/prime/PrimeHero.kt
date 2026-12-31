package com.rifsxd.ksunext.ui.prime

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Top card on Home: root status in the premium hero design (Prime, 2026-12-30).
 * Same card, ring animation and colours the Security posture card had — only
 * the content changed: the ring shows the root state, the text beside it says
 * Working / Not Working / Supported. Security moved down to the tiles.
 * Tapping opens Patch (install or update root) unless the kernel is unsupported.
 */
@Composable
fun PrimeHeroCard(
    isManager: Boolean,
    ksuVersion: Int?,
    supported: Boolean,
    onPatch: () -> Unit
) {
    val working = isManager && ksuVersion != null
    val headline = when {
        working -> "Root Working"
        supported -> "Root Not Working"
        else -> "Unsupported"
    }
    val detail = when {
        working -> "Prime Patch is active on this device."
        supported -> "Supported device — root is not installed yet."
        else -> "This kernel is not supported by Prime Patch."
    }
    val tapHint = when {
        working -> "Tap to update root"
        supported -> "Tap to patch"
        else -> "Patch is unavailable on this kernel"
    }
    // Ring sweep only: full when working, partial when supported-but-not-rooted.
    val ringScore = when {
        working -> 100
        supported -> 35
        else -> 0
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .then(if (working || supported) Modifier.clickable(onClick = onPatch) else Modifier),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            PrimeScoreRing(
                score = ringScore,
                caption = headline.removePrefix("Root "),
                ringSize = 128.dp,
                centerText = if (working) "✓" else "✕"
            )
            Spacer(Modifier.width(18.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "ROOT STATUS",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = headline,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = tapHint,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
