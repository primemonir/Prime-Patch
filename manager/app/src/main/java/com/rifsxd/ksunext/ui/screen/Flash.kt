package com.rifsxd.ksunext.ui.screen

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Parcelable
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.text.BidiFormatter
import androidx.lifecycle.compose.dropUnlessResumed
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import com.ramcosta.composedestinations.navigation.EmptyDestinationsNavigator
import com.rifsxd.ksunext.Natives
import com.rifsxd.ksunext.R
import com.rifsxd.ksunext.ui.component.ConfirmResult
import com.rifsxd.ksunext.ui.component.KeyEventBlocker
import com.rifsxd.ksunext.ui.component.rememberConfirmDialog
import com.rifsxd.ksunext.ui.theme.GREEN
import com.rifsxd.ksunext.ui.theme.ORANGE
import com.rifsxd.ksunext.ui.theme.RED
import com.rifsxd.ksunext.ui.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import java.io.BufferedInputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import java.util.zip.ZipInputStream

enum class FlashingStatus {
    FLASHING,
    SUCCESS,
    FAILED
}

fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

// Lets you flash modules sequentially when mutiple zipUris are selected
fun flashModulesSequentially(
    uris: List<Uri>,
    onStdout: (String) -> Unit,
    onStderr: (String) -> Unit
): FlashResult {
    var needsReboot = false
    for (uri in uris) {
        flashModule(uri, onStdout, onStderr).apply {
            needsReboot = needsReboot || showReboot
            if (code != 0) {
                return FlashResult(code, err, needsReboot)
            }
        }
    }
    return FlashResult(0, "", needsReboot)
}

/**
 * @author weishu
 * @date 2023/1/1.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Destination<RootGraph>
fun FlashScreen(
    navigator: DestinationsNavigator,
    flashIt: FlashIt
) {

    // Log stays in memory only: rememberSaveable would put the whole log in
    // the saved-instance-state Bundle (TransactionTooLarge on large logs).
    var text by remember { mutableStateOf("Starting…\n") }
    val logContent = remember { StringBuilder() }
    var showFloatAction by rememberSaveable { mutableStateOf(false) }

    val snackBarHost = LocalSnackbarHost.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    var flashing by rememberSaveable {
        mutableStateOf(FlashingStatus.FLASHING)
    }
    var elapsedSeconds by remember { mutableStateOf(0) }
    LaunchedEffect(flashing) {
        if (flashing == FlashingStatus.FLASHING) {
            elapsedSeconds = 0
            while (true) {
                kotlinx.coroutines.delay(1000)
                elapsedSeconds += 1
                // Heartbeat written directly by the UI timer (hang-6):
                // even if the operation/channel stalls underneath, the
                // log visibly advances every 5s and never looks frozen.
                if (elapsedSeconds % 5 == 0) {
                    text = appendCappedLog(text, "Still working… ${elapsedSeconds}s\n")
                }
            }
        }
    }

    val context = LocalContext.current

    val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val developerOptionsEnabled = prefs.getBoolean("enable_developer_options", false)
    val softRebootAfterModuleFlash = prefs.getBoolean("soft_reboot_after_module_flash", false)

    val activity = context.findActivity()

    val view = LocalView.current
    DisposableEffect(flashing) {
        view.keepScreenOn = flashing == FlashingStatus.FLASHING
        onDispose {
            view.keepScreenOn = false
        }
    }

    BackHandler(enabled = flashing == FlashingStatus.FLASHING) {
        // Disable back button if flashing is running
    }

    BackHandler(enabled = flashing != FlashingStatus.FLASHING) {
        navigator.popBackStack()
    }

    val confirmDialog = rememberConfirmDialog()
    var confirmed by rememberSaveable { mutableStateOf(flashIt !is FlashIt.FlashModules && flashIt !is FlashIt.FlashAnyKernel) }
    var pendingFlashIt by rememberSaveable { mutableStateOf<FlashIt?>(null) }
    var hasFlashed by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(flashIt) {
        when {
            flashIt is FlashIt.FlashModules && !confirmed -> {
                val uris = flashIt.uris
                val modules = withContext(Dispatchers.IO) {
                    uris.map { uri -> uri.getModuleMetadata(context) }
                }
                val moduleDetails = modules.mapIndexed { index, module ->
                    buildString {
                        append("${index + 1}. ${module.fileName}\n")
                        append("- ${context.getString(R.string.module_id)}: ${module.id}\n")
                        append("- ${context.getString(R.string.module)}: ${module.name}\n")
                        append("- ${context.getString(R.string.module_version)}: ${module.version}\n")
                        append("- ${context.getString(R.string.module_author)}: ${module.author}\n")
                    }
                }.joinToString("\n\n")
                val confirmContent = moduleDetails
                val confirmTitle = context.getString(R.string.module)
                val result = confirmDialog.awaitConfirm(
                    title = confirmTitle,
                    content = confirmContent,
                    markdown = true
                )
                if (result == ConfirmResult.Confirmed) {
                    confirmed = true
                    pendingFlashIt = flashIt
                } else {
                    // User cancelled, go back
                    navigator.popBackStack()
                }
            }
            flashIt is FlashIt.FlashAnyKernel && !confirmed -> {
                val name = flashIt.uri.getFileName(context)
                val confirmContent =
                    context.getString(R.string.anykernel_flash_prompt, name)
                // reuse the existing label for title
                val confirmTitle = context.getString(R.string.flash_anykernel)
                val result = confirmDialog.awaitConfirm(
                    title = confirmTitle,
                    content = confirmContent,
                    markdown = true
                )
                if (result == ConfirmResult.Confirmed) {
                    confirmed = true
                    pendingFlashIt = flashIt
                } else {
                    navigator.popBackStack()
                }
            }
            else -> {
                confirmed = true
                pendingFlashIt = flashIt
            }
        }
    }

    LaunchedEffect(confirmed, pendingFlashIt) {
        // hasFlashed alone guards re-entry. The old text.isNotEmpty() check
        // could leave this screen spinning forever without ever starting
        // the operation (Prime, 2026-12-30).
        if (!confirmed || pendingFlashIt == null || hasFlashed) return@LaunchedEffect
        hasFlashed = true
        text = appendCappedLog(text, "Operation started.\n")
        val output = Channel<Pair<Boolean, String>>(Channel.UNLIMITED)
        val operation = async(Dispatchers.IO) {
            try {
                flashIt(
                    pendingFlashIt!!,
                    onStdout = { output.trySend(false to it) },
                    onStderr = { output.trySend(true to it) }
                )
            } catch (error: Throwable) {
                // Throwable, not just Exception: an Error here used to
                // kill the operation silently — log froze after the
                // last stage line and only the UI timer kept printing
                // (Prime, 2026-12-31, build 120017).
                output.trySend(
                    true to "Operation failed: ${error.javaClass.simpleName}: " +
                        (error.message ?: "no detail")
                )
                FlashResult(1, error.message ?: "The operation failed unexpectedly.", false)
            } finally {
                output.close()
            }
        }

        // Watchdog: the log must never sit silent and the screen must
        // never spin forever, whatever step stalls underneath. A
        // heartbeat line every 10s, and a hard stop that ends the screen
        // with a clear error (Prime, 2026-12-30 11:06 — 60s on
        // "Checking operation…" with nothing after it).
        val isLocalPatch = pendingFlashIt is FlashIt.FlashBoot &&
            (pendingFlashIt as FlashIt.FlashBoot).boot != null &&
            !(pendingFlashIt as FlashIt.FlashBoot).ota
        val hardLimitSeconds = if (isLocalPatch) 180 else 360
        val watchdog = launch {
            var waited = 0
            while (flashing == FlashingStatus.FLASHING && waited < hardLimitSeconds) {
                kotlinx.coroutines.delay(10_000)
                waited += 10
                if (flashing != FlashingStatus.FLASHING) break
                if (waited >= hardLimitSeconds) {
                    output.trySend(
                        true to "Stopped waiting after ${hardLimitSeconds}s — the operation did not finish. " +
                            "Try Select file patch; it needs no root and finishes in seconds."
                    )
                    flashing = FlashingStatus.FAILED
                    operation.cancel()
                } else {
                    // heartbeat is written by the UI timer (hang-6)
                }
            }
        }

        // Consume output on the main coroutine, batched per drain;
        // root-shell callbacks never mutate Compose state.
        // Single-writer appends on the main thread (hang-6): the old
        // snapshot-and-reassign batch could overwrite heartbeat lines
        // written meanwhile, making a working patch look frozen.
        for ((isError, line) in output) {
            appendCappedLog(logContent, line + "\n")
            val lineText = line + "\n"
            text = if (!isError && lineText.startsWith("\u001b[H\u001b[J")) { // clear command
                lineText.substring(6)
            } else {
                appendCappedLog(text, lineText)
            }
        }

        val result = operation.await()
        watchdog.cancel()
        if (flashing != FlashingStatus.FLASHING) return@LaunchedEffect
        if (result.code != 0) {
            text = appendCappedLog(
                text,
                context.getString(R.string.flash_error_output, result.code, result.err)
            )
        }
        if (result.showReboot) {
            text = appendCappedLog(text, "\n\n\n")
            showFloatAction = true
        }
        flashing = if (result.code == 0) FlashingStatus.SUCCESS else FlashingStatus.FAILED
    }

    Scaffold(
        topBar = {
            TopBar(
                flashing,
                onBack = dropUnlessResumed {
                    navigator.popBackStack()
                },
                onSave = {
                    scope.launch {
                        val format = SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.getDefault())
                        val date = format.format(Date())
                        val file = File(
                            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                            "KernelSU_Next_install_log_${date}.log"
                        )
                        file.writeText(logContent.toString())
                        snackBarHost.showSnackbar(context.getString(R.string.log_saved_to, BidiFormatter.getInstance().unicodeWrap(file.absolutePath)))
                    }
                },
                scrollBehavior = scrollBehavior
            )
        },
        floatingActionButton = {
            if (flashIt is FlashIt.FlashModules && (flashing == FlashingStatus.SUCCESS) && showFloatAction) {
                // Reboot button for modules flashing
                ExtendedFloatingActionButton(
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                reboot(if (softRebootAfterModuleFlash) "soft-reboot" else "")
                            }
                        }
                    },
                    icon = { Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.reboot)) },
                    text = { Text(text = stringResource(R.string.reboot)) }
                )
            }

            if (flashIt is FlashIt.FlashAnyKernel && (flashing == FlashingStatus.SUCCESS)) {
                ExtendedFloatingActionButton(
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                reboot()
                            }
                        }
                    },
                    icon = { Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.reboot)) },
                    text = { Text(text = stringResource(R.string.reboot)) }
                )
            }

            if (flashIt is FlashIt.FlashAnyKernel && (flashing == FlashingStatus.FAILED)) {
                ExtendedFloatingActionButton(
                    text = { Text(text = stringResource(R.string.close)) },
                    icon = { Icon(Icons.Filled.Close, contentDescription = null) },
                    onClick = {
                        navigator.popBackStack()
                    }
                )
            }

            if (flashIt is FlashIt.FlashModules && (flashing == FlashingStatus.FAILED)) {
                // Close button for modules flashing
                ExtendedFloatingActionButton(
                    text = { Text(text = stringResource(R.string.close)) },
                    icon = { Icon(Icons.Filled.Close, contentDescription = null) },
                    onClick = {
                        navigator.popBackStack()
                    }
                )
            }

            if (flashIt is FlashIt.FlashBoot && (flashing == FlashingStatus.SUCCESS || flashing == FlashingStatus.FAILED)) {
                val isLocalPatch = flashIt.boot != null && !flashIt.ota
                val isDirectOrOta = flashIt.boot == null || flashIt.ota

                if (flashing == FlashingStatus.FAILED) {
                    // Always show close on failure
                    ExtendedFloatingActionButton(
                        text = { Text(text = stringResource(R.string.close)) },
                        icon = { Icon(Icons.Filled.Close, contentDescription = null) },
                        onClick = {
                            navigator.popBackStack()
                        }
                    )
                } else if (flashing == FlashingStatus.SUCCESS) {
                    if (isLocalPatch) {
                        // Local patching: show only Close
                        ExtendedFloatingActionButton(
                            text = { Text(text = stringResource(R.string.close)) },
                            icon = { Icon(Icons.Filled.Close, contentDescription = null) },
                            onClick = {
                                navigator.popBackStack()
                            }
                        )
                    } else if (isDirectOrOta) {
                        // Direct install or OTA inactive slot: show only Reboot
                        ExtendedFloatingActionButton(
                            onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        reboot()
                                    }
                                }
                            },
                            icon = { Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.reboot)) },
                            text = { Text(text = stringResource(R.string.reboot)) }
                        )
                    }
                }
            }

            if ((flashIt is FlashIt.FlashUninstall || flashIt is FlashIt.FlashRestore) && (flashing == FlashingStatus.SUCCESS || flashing == FlashingStatus.FAILED)) {
                if (flashing == FlashingStatus.SUCCESS) {
                    // Show reboot button on successful uninstall or restore
                    ExtendedFloatingActionButton(
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    reboot()
                                }
                            }
                        },
                        icon = { Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.reboot)) },
                        text = { Text(text = stringResource(R.string.reboot)) }
                    )
                } else {
                    // Show close button on failure
                    ExtendedFloatingActionButton(
                        text = { Text(text = stringResource(R.string.close)) },
                        icon = { Icon(Icons.Filled.Close, contentDescription = null) },
                        onClick = {
                            navigator.popBackStack()
                        }
                    )
                }
            }
        },
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackBarHost) }
    ) { innerPadding ->
        KeyEventBlocker {
            it.key == Key.VolumeDown || it.key == Key.VolumeUp
        }
        Column(
            modifier = Modifier
                .fillMaxSize(1f)
                .padding(innerPadding)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
        ) {
            PrimePatchHeader(flashing, elapsedSeconds)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(scrollState),
            ) {
                LaunchedEffect(text) {
                    scrollState.animateScrollTo(scrollState.maxValue)
                }
                Text(
                    modifier = Modifier.padding(8.dp),
                    text = if (developerOptionsEnabled) logContent.toString() else text,
                    fontSize = MaterialTheme.typography.bodySmall.fontSize,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = MaterialTheme.typography.bodySmall.lineHeight,
                )
            }
        }
    }
}

data class ModuleMetadata(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val fileName: String,
)

fun Uri.getModuleMetadata(context: Context): ModuleMetadata {
    val fileName = getFileName(context)
    val properties = mutableMapOf<String, String>()

    try {
        context.contentResolver.openInputStream(this)?.use { inputStream ->
            ZipInputStream(BufferedInputStream(inputStream)).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name == "module.prop") {
                        zip.bufferedReader(Charsets.UTF_8).useLines { lines ->
                            lines.forEach { line ->
                                val trimmed = line.trim()
                                if (trimmed.isEmpty() || trimmed.startsWith("#") || !trimmed.contains("=")) return@forEach
                                val (key, value) = trimmed.split("=", limit = 2)
                                properties[key.trim()] = value.trim()
                            }
                        }
                        break
                    }
                    entry = zip.nextEntry
                }
            }
        }
    } catch (ignored: Exception) {
    }

    val id = properties["id"].takeUnless { it.isNullOrBlank() } ?: "unknown"
    val name = properties["name"].takeUnless { it.isNullOrBlank() } ?: "unknown"
    val version = properties["version"].takeUnless { it.isNullOrBlank() } ?: "unknown"
    val author = properties["author"].takeUnless { it.isNullOrBlank() } ?: "unknown"

    return ModuleMetadata(id = id, name = name, version = version, author = author, fileName = fileName)
}

fun Uri.getFileName(context: Context): String {
    val contentResolver = context.contentResolver
    val cursor = contentResolver.query(this, null, null, null, null)
    return cursor?.use {
        val nameIndex = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (it.moveToFirst() && nameIndex != -1) {
            it.getString(nameIndex)
        } else {
            this.lastPathSegment ?: "unknown.zip"
        }
    } ?: (this.lastPathSegment ?: "unknown.zip")
}

@Parcelize
sealed class FlashIt : Parcelable {
    data class FlashBoot(
        val boot: Uri? = null,
        val lkm: LkmSelection,
        val ota: Boolean,
        val allowShell: Boolean = false,
        val enableAdb: Boolean = false
    ) : FlashIt()

    data class FlashModules(val uris: List<Uri>) : FlashIt()

    data class FlashAnyKernel(val uri: Uri) : FlashIt()

    data object FlashRestore : FlashIt()

    data object FlashUninstall : FlashIt()
}

/**
 * Native late-load check with a hard 5s cap. The ioctl itself should answer
 * instantly, but on 2026-12-30 the Flash screen sat on "Checking operation…"
 * for 60s+ with no further log line (Prime's screenshot) — no check on this
 * screen may ever wait without a bound again. Returns null on timeout.
 */
private fun isLateLoadModeBounded(): Boolean? {
    var result: Boolean? = null
    val worker = Thread {
        result = runCatching { Natives.isLateLoadMode }.getOrDefault(false)
    }
    worker.isDaemon = true
    worker.start()
    worker.join(5_000)
    return if (worker.isAlive) null else result
}

suspend fun flashIt(
    flashIt: FlashIt,
    onStdout: (String) -> Unit,
    onStderr: (String) -> Unit
): FlashResult {
    // Local file patch needs no root and no kernel state at all. It must
    // never touch the native driver check first: that check is exactly
    // where the screen hung on "Checking operation…" while the original
    // KernelSU Next finished the same patch instantly (Prime, 2026-12-30
    // 11:06). Go straight to the patch, like upstream does.
    val isLocalPatch = flashIt is FlashIt.FlashBoot && flashIt.boot != null && !flashIt.ota
    if (isLocalPatch) {
        onStdout("Local file patch — no root check needed.")
    } else {
        onStdout("Checking operation…")
        val lateLoad = isLateLoadModeBounded()
        if (lateLoad == null) {
            val msg = "Root engine check timed out after 5s. " +
                "Use Select file patch instead — it needs no root."
            onStderr(msg)
            return FlashResult(1, msg, false)
        }
        onStdout("Operation check done.")
        if (lateLoad && (
                flashIt is FlashIt.FlashAnyKernel ||
                    flashIt is FlashIt.FlashUninstall ||
                    flashIt is FlashIt.FlashRestore ||
                    flashIt is FlashIt.FlashBoot && (flashIt.boot == null || flashIt.ota)
                )
        ) {
            return FlashResult(1, "", false)
        }
    }

    return when (flashIt) {
        is FlashIt.FlashBoot -> {
            // Revalidate sensitive direct/inactive-slot installs immediately before root work.
            // Bounded at 15s: isFullFeatured() asks libsu about root, which
            // can block on an approval that never arrives.
            val verified = if (flashIt.boot == null || flashIt.ota) {
                onStdout("Verifying target partition…")
                kotlinx.coroutines.withTimeoutOrNull(15_000) {
                    withContext(Dispatchers.IO) {
                        Natives.isFullFeatured() && isInstallPartitionAvailable(ota = flashIt.ota)
                    }
                } ?: false.also {
                    onStderr("Partition verification timed out after 15s.")
                }
            } else {
                true
            }
            if ((flashIt.boot == null || flashIt.ota) && !verified) {
                FlashResult(
                    1,
                    "Direct installation is unavailable: the root engine or target partition could not be verified. Use Select file patch instead.",
                    false
                )
            } else {
                installBoot(
                    flashIt.boot,
                    flashIt.lkm,
                    flashIt.ota,
                    flashIt.allowShell,
                    flashIt.enableAdb,
                    onStdout,
                    onStderr
                )
            }
        }

        is FlashIt.FlashAnyKernel -> flashAnyKernelZip(
            flashIt.uri,
            onStdout,
            onStderr
        )

        is FlashIt.FlashModules -> {
            flashModulesSequentially(flashIt.uris, onStdout, onStderr)
        }

        FlashIt.FlashRestore -> restoreBoot(onStdout, onStderr)

        FlashIt.FlashUninstall -> uninstallPermanently(onStdout, onStderr)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopBar(
    status: FlashingStatus,
    onBack: () -> Unit = {},
    onSave: () -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null
) {
    TopAppBar(
        title = {
            Text(
                stringResource(
                    when (status) {
                        FlashingStatus.FLASHING -> R.string.flashing
                        FlashingStatus.SUCCESS -> R.string.flash_success
                        FlashingStatus.FAILED -> R.string.flash_failed
                    }
                ),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Black,
                color = when (status) {
                    FlashingStatus.FLASHING -> ORANGE
                    FlashingStatus.SUCCESS -> GREEN
                    FlashingStatus.FAILED -> RED
                }
            )
        },
        navigationIcon = {
            IconButton(
                onClick = { if (status != FlashingStatus.FLASHING) onBack() },
                enabled = status != FlashingStatus.FLASHING
            ) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null) }
        },
        actions = {
            IconButton(
                onClick = { if (status != FlashingStatus.FLASHING) onSave() },
                enabled = status != FlashingStatus.FLASHING
            ) {
                Icon(
                    imageVector = Icons.Filled.Save,
                    contentDescription = null
                )
            }
        },
        windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        scrollBehavior = scrollBehavior
    )
}

@Preview
@Composable
fun InstallPreview() {
    InstallScreen(EmptyDestinationsNavigator)
}


/**
 * Prime patch animation.
 * While patching: two counter-rotating rings and a pulsing core.
 * On success: the ring closes and a check mark draws itself.
 * On failure: the ring closes in red and a cross draws itself.
 */
@Composable
private fun PrimePatchHeader(status: FlashingStatus, elapsedSeconds: Int = 0) {
    val infinite = androidx.compose.animation.core.rememberInfiniteTransition(label = "prime_patch")
    val spinA by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(2600, easing = androidx.compose.animation.core.LinearEasing)
        ),
        label = "prime_patch_a"
    )
    val spinB by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(4200, easing = androidx.compose.animation.core.LinearEasing)
        ),
        label = "prime_patch_b"
    )
    val pulse by infinite.animateFloat(
        initialValue = 0.82f,
        targetValue = 1.08f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(1100, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            androidx.compose.animation.core.RepeatMode.Reverse
        ),
        label = "prime_patch_pulse"
    )
    val done = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(status) {
        if (status == FlashingStatus.FLASHING) {
            done.snapTo(0f)
        } else {
            done.animateTo(
                1f,
                androidx.compose.animation.core.tween(750, easing = androidx.compose.animation.core.FastOutSlowInEasing)
            )
        }
    }
    val tint = when (status) {
        FlashingStatus.FLASHING -> ORANGE
        FlashingStatus.SUCCESS -> GREEN
        FlashingStatus.FAILED -> RED
    }
    val caption = when (status) {
        FlashingStatus.FLASHING -> "Applying patch… ${elapsedSeconds}s — keep this screen open."
        FlashingStatus.SUCCESS -> "Patch applied"
        FlashingStatus.FAILED -> "Patch failed. See the log below."
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp, bottom = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.size(112.dp)) {
            val r = size.minDimension / 2f
            val stroke = r * 0.10f
            val outer = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke)
            val outerTl = androidx.compose.ui.geometry.Offset(stroke / 2f, stroke / 2f)
            val inset = r * 0.26f
            val inner = androidx.compose.ui.geometry.Size(size.width - inset * 2f, size.height - inset * 2f)
            val innerTl = androidx.compose.ui.geometry.Offset(inset, inset)

            if (status == FlashingStatus.FLASHING) {
                rotate(spinA) {
                    drawArc(
                        color = tint, startAngle = 0f, sweepAngle = 110f, useCenter = false,
                        topLeft = outerTl, size = outer,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round
                        )
                    )
                    drawArc(
                        color = tint.copy(alpha = 0.45f), startAngle = 180f, sweepAngle = 70f, useCenter = false,
                        topLeft = outerTl, size = outer,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round
                        )
                    )
                }
                rotate(spinB) {
                    drawArc(
                        color = tint.copy(alpha = 0.8f), startAngle = 40f, sweepAngle = 90f, useCenter = false,
                        topLeft = innerTl, size = inner,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = stroke * 0.7f, cap = androidx.compose.ui.graphics.StrokeCap.Round
                        )
                    )
                    drawArc(
                        color = tint.copy(alpha = 0.35f), startAngle = 220f, sweepAngle = 60f, useCenter = false,
                        topLeft = innerTl, size = inner,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = stroke * 0.7f, cap = androidx.compose.ui.graphics.StrokeCap.Round
                        )
                    )
                }
                drawCircle(color = tint.copy(alpha = 0.22f), radius = r * 0.34f * pulse)
                drawCircle(color = tint, radius = r * 0.17f * pulse)
            } else {
                val t = done.value
                drawArc(
                    color = tint, startAngle = -90f, sweepAngle = 360f * t, useCenter = false,
                    topLeft = outerTl, size = outer,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                )
                val c = center
                val sw = stroke * 0.9f
                if (status == FlashingStatus.SUCCESS) {
                    val p0 = androidx.compose.ui.geometry.Offset(c.x - r * 0.30f, c.y + r * 0.02f)
                    val p1 = androidx.compose.ui.geometry.Offset(c.x - r * 0.08f, c.y + r * 0.24f)
                    val p2 = androidx.compose.ui.geometry.Offset(c.x + r * 0.32f, c.y - r * 0.20f)
                    val s1 = (t / 0.4f).coerceIn(0f, 1f)
                    val s2 = ((t - 0.4f) / 0.6f).coerceIn(0f, 1f)
                    drawLine(tint, p0, androidx.compose.ui.geometry.lerp(p0, p1, s1), strokeWidth = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    if (s2 > 0f) {
                        drawLine(tint, p1, androidx.compose.ui.geometry.lerp(p1, p2, s2), strokeWidth = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                } else {
                    val a0 = androidx.compose.ui.geometry.Offset(c.x - r * 0.24f, c.y - r * 0.24f)
                    val a1 = androidx.compose.ui.geometry.Offset(c.x + r * 0.24f, c.y + r * 0.24f)
                    val b0 = androidx.compose.ui.geometry.Offset(c.x + r * 0.24f, c.y - r * 0.24f)
                    val b1 = androidx.compose.ui.geometry.Offset(c.x - r * 0.24f, c.y + r * 0.24f)
                    val s1 = (t / 0.5f).coerceIn(0f, 1f)
                    val s2 = ((t - 0.5f) / 0.5f).coerceIn(0f, 1f)
                    drawLine(tint, a0, androidx.compose.ui.geometry.lerp(a0, a1, s1), strokeWidth = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    if (s2 > 0f) {
                        drawLine(tint, b0, androidx.compose.ui.geometry.lerp(b0, b1, s2), strokeWidth = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    }
                }
            }
        }
        Text(
            text = caption,
            style = MaterialTheme.typography.labelLarge,
            color = tint,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}
