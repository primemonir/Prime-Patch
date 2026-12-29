package com.rifsxd.ksunext.ui.screen

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import com.rifsxd.ksunext.ui.prime.PrimeSectionHeader
import com.rifsxd.ksunext.ui.prime.PrimeTitle
import com.rifsxd.ksunext.ui.prime.primeAppear

private data class DeviceSection(val title: String, val rows: List<Pair<String, String>>)

private fun buildDeviceSections(context: Context): List<DeviceSection> {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    val memInfo = ActivityManager.MemoryInfo()
    am?.getMemoryInfo(memInfo)
    val ram = if (am != null) Formatter.formatFileSize(context, memInfo.totalMem) else "Unknown"

    val storage = try {
        val stat = StatFs(Environment.getDataDirectory().path)
        val total = stat.blockCountLong * stat.blockSizeLong
        val free = stat.availableBlocksLong * stat.blockSizeLong
        "${Formatter.formatFileSize(context, total - free)} used of ${Formatter.formatFileSize(context, total)}"
    } catch (_: Throwable) {
        "Unknown"
    }

    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val percent = if (level >= 0 && scale > 0) "${level * 100 / scale}%" else "Unknown"
    val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
    val tempText = if (temp != null && temp != Int.MIN_VALUE) "${temp / 10.0} °C" else "Unknown"
    val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0

    val dm = context.resources.displayMetrics

    val hardware = mutableListOf(
        "Model" to "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
        "Device" to Build.DEVICE,
        "Board" to Build.BOARD,
        "Hardware" to Build.HARDWARE
    )
    if (Build.VERSION.SDK_INT >= 31) {
        hardware += "SoC" to "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}"
    }
    hardware += "CPU ABI" to Build.SUPPORTED_ABIS.joinToString(", ")
    hardware += "CPU cores" to Runtime.getRuntime().availableProcessors().toString()
    hardware += "RAM" to ram
    hardware += "Storage" to storage

    return listOf(
        DeviceSection("Hardware", hardware),
        DeviceSection(
            "Display and power",
            listOf(
                "Resolution" to "${dm.widthPixels} × ${dm.heightPixels}",
                "Density" to "${dm.densityDpi} dpi",
                "Battery" to percent,
                "Battery temperature" to tempText,
                "Power" to if (plugged) "Charging" else "On battery"
            )
        ),
        DeviceSection(
            "Software",
            listOf(
                "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                "Security patch" to Build.VERSION.SECURITY_PATCH,
                "Build number" to Build.DISPLAY,
                "Kernel" to (System.getProperty("os.version") ?: "Unknown"),
                "Bootloader" to Build.BOOTLOADER,
                "Baseband" to (Build.getRadioVersion() ?: "Unknown"),
                "Build type" to "${Build.TYPE} / ${Build.TAGS}",
                "Fingerprint" to Build.FINGERPRINT
            )
        )
    )
}

@Destination<RootGraph>
@Composable
fun DeviceScreen(navigator: DestinationsNavigator) {
    val context = LocalContext.current
    val sections = remember { buildDeviceSections(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .navigationBarsPadding()
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { navigator.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            PrimeTitle(title = "Device", subtitle = "Everything about this phone")
        }

        sections.forEachIndexed { index, section ->
            Column(
                modifier = Modifier.primeAppear(index),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PrimeSectionHeader(section.title)
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                        section.rows.forEach { (label, value) ->
                            Row(modifier = Modifier.padding(vertical = 6.dp)) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(120.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
