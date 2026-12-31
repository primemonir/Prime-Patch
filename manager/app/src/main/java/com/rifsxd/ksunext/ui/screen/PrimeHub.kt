package com.rifsxd.ksunext.ui.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import android.widget.Toast
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import com.rifsxd.ksunext.Natives
import com.rifsxd.ksunext.ui.prime.PrimeSectionHeader
import com.rifsxd.ksunext.ui.prime.PrimeTitle
import com.rifsxd.ksunext.ui.prime.primeAppear
import com.rifsxd.ksunext.ui.util.getSuSFSVersion
import com.topjohnwu.superuser.ShellUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Prime Hub — one place that shows, live from the device, which root-manager
 * technologies are present (Magisk / KernelSU family / APatch-KernelPatch /
 * SuSFS / Zygisk) and manages KPM files.
 *
 * Honest KPM note: loading a .kpm needs the KernelPatch core inside the
 * kernel (APatch/FolkPatch). Prime Patch's LKM is KernelSU-based, so this
 * screen detects + stores KPM files and reports load support truthfully;
 * it never fakes a load. Kernel-side KPM integration is a later phase.
 * GPL: based on KernelSU Next (GPL-3.0), credit kept in About/LICENSE.
 */
@Destination<RootGraph>
@Composable
fun PrimeHubScreen(navigator: DestinationsNavigator) {
    var scanKey by remember { mutableStateOf(0) }
    var rows by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var kpmFiles by remember { mutableStateOf<List<String>>(emptyList()) }
    var kpmSupport by remember { mutableStateOf("Checking…") }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val kpmPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val name = uri.lastPathSegment?.substringAfterLast('/')
                        ?.takeIf { it.endsWith(".kpm", true) } ?: "module.kpm"
                    val tmp = java.io.File(context.cacheDir, name)
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { input.copyTo(it) }
                    } ?: return@runCatching false
                    ShellUtils.fastCmd(
                        "mkdir -p /data/adb/kpm && cp '${tmp.absolutePath}' '/data/adb/kpm/$name' && chmod 644 '/data/adb/kpm/$name'"
                    )
                    tmp.delete()
                    true
                }.getOrDefault(false)
            }
            Toast.makeText(
                context,
                if (ok) "KPM saved to /data/adb/kpm" else "KPM import failed (root needed)",
                Toast.LENGTH_SHORT
            ).show()
            scanKey += 1
        }
    }

    LaunchedEffect(scanKey) {
        withContext(Dispatchers.IO) {
            fun sh(cmd: String): String =
                runCatching { ShellUtils.fastCmd(cmd).trim() }.getOrDefault("")
            fun yes(cmd: String): Boolean = sh(cmd) == "yes"

            val magisk = yes("[ -d /data/adb/magisk ] && echo yes")
            val apatch = yes("[ -d /data/adb/ap ] || [ -e /data/adb/kpimg ] && echo yes")
            val kpatch = yes("[ -d /data/adb/kpatch ] && echo yes")
            val modules = sh("ls /data/adb/modules 2>/dev/null | wc -l").ifBlank { "0" }
            val susfs = runCatching { getSuSFSVersion().trim() }.getOrDefault("")
            val zygisk = runCatching { Natives.isZygiskEnabled() }.getOrDefault(false)
            val selinux = sh("getenforce").ifBlank { "unknown" }
            val kernel = sh("uname -r").ifBlank { "unknown" }
            val kmiMatch = Regex("""(\d+\.\d+)\.\d+-(android\d+)-""").find(kernel)
            val kmi = if (kmiMatch != null) {
                "${kmiMatch.groupValues[2]}-${kmiMatch.groupValues[1]}"
            } else {
                "non-GKI (no KMI — KernelPatch edition path)"
            }
            val kallsyms = yes("[ -r /proc/kallsyms ] && [ \$(head -c 20 /proc/kallsyms 2>/dev/null | grep -c 0000000000000000) -eq 0 ] && echo yes")
            val avb = sh("getprop ro.boot.verifiedbootstate").ifBlank { "unknown" }
            val slot = sh("getprop ro.boot.slot_suffix").ifBlank { "A/B n/a" }

            rows = listOf(
                "Prime Patch (KernelSU Next base)" to
                    if (Natives.isManager) "Active — this app is the manager" else "Not the active manager",
                "SuSFS hide (SukiSU / ReSukiSU / Wild)" to
                    if (susfs.isNotBlank()) "Version $susfs" else "Not detected on this kernel",
                "Zygisk (Magisk / Zygisk Next)" to if (zygisk) "Enabled" else "Not enabled",
                "App profile umount (DenyList equivalent)" to "Built in — Superuser → app profile",
                "Modules installed" to modules,
                "Magisk" to if (magisk) "Detected (/data/adb/magisk)" else "Not present",
                "APatch / FolkPatch" to if (apatch) "Detected" else "Not present",
                "KernelPatch core" to if (kpatch) "Detected" else "Not present",
                "SELinux" to selinux,
                "Kernel" to kernel,
                "KMI" to kmi,
                "KALLSYMS (KernelPatch/KPM requirement)" to
                    if (kallsyms) "Available" else "Not readable / zeroed",
                "Verified boot" to avb,
                "Boot slot" to slot
            )

            kpmSupport = when {
                apatch || kpatch -> "KernelPatch core found — KPM load supported by that core"
                else -> "No KernelPatch core in this kernel — KPM files can be stored here, " +
                    "loading needs kernel-side KPM integration (planned phase, not faked)"
            }
            kpmFiles = sh("ls /data/adb/kpm 2>/dev/null")
                .lines().map { it.trim() }.filter { it.endsWith(".kpm") }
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
            title = "KPM",
            subtitle = "Kernel modules + every root technology, live. By Prime Monir.",
            modifier = Modifier.padding(top = 20.dp).primeAppear(0)
        )

        PrimeSectionHeader("Feature matrix")
        rows.forEachIndexed { i, (name, value) ->
            Card(
                modifier = Modifier.fillMaxWidth().primeAppear(i + 1),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        value,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        PrimeSectionHeader("KPM manager (APatch technology)")
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(kpmSupport, style = MaterialTheme.typography.bodySmall)
                if (kpmFiles.isEmpty()) {
                    Text(
                        "No .kpm files in /data/adb/kpm yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    kpmFiles.forEach { f ->
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                f,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedButton(onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        runCatching {
                                            ShellUtils.fastCmd("rm -f '/data/adb/kpm/$f'")
                                        }
                                    }
                                    scanKey += 1
                                }
                            }) { Text("Delete") }
                        }
                    }
                }
            }
        }

        OutlinedButton(
            onClick = { kpmPicker.launch(arrayOf("*/*")) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Import .kpm file")
        }
        OutlinedButton(onClick = { scanKey += 1 }, modifier = Modifier.fillMaxWidth()) {
            Text("Scan again")
        }
        Text(
            "Prime Patch by Prime Monir · Based on KernelSU Next (GPL-3.0) — full credit in About.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
