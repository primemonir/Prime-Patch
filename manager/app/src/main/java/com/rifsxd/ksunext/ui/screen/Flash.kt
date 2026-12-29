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
    var text by remember { mutableStateOf("") }
    val logContent = remember { StringBuilder() }
    var showFloatAction by rememberSaveable { mutableStateOf(false) }

    val snackBarHost = LocalSnackbarHost.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    var flashing by rememberSaveable {
        mutableStateOf(FlashingStatus.FLASHING)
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
        if (!confirmed || pendingFlashIt == null || text.isNotEmpty() || hasFlashed) return@LaunchedEffect
        hasFlashed = true
        val output = Channel<Pair<Boolean, String>>(Channel.UNLIMITED)
        val operation = async(Dispatchers.IO) {
            try {
                flashIt(
                    pendingFlashIt!!,
                    onStdout = { output.trySend(false to it) },
                    onStderr = { output.trySend(true to it) }
                )
            } catch (error: Exception) {
                FlashResult(1, error.message ?: "The operation failed unexpectedly.", false)
            } finally {
                output.close()
            }
        }

        // Consume output on the main coroutine, batched per drain;
        // root-shell callbacks never mutate Compose state.
        for ((isError, line) in output) {
            var display = text
            var currentIsError = isError
            var currentLine = line
            while (true) {
                appendCappedLog(logContent, currentLine + "\n")
                if (!currentIsError) {
                    val lineText = currentLine + "\n"
                    display = if (lineText.startsWith("\u001b[H\u001b[J")) { // clear command
                        lineText.substring(6)
                    } else {
                        appendCappedLog(display, lineText)
                    }
                }
                val next = output.tryReceive().getOrNull() ?: break
                currentIsError = next.first
                currentLine = next.second
            }
            text = display
        }

        val result = operation.await()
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
            PrimePatchHeader(flashing)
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

suspend fun flashIt(
    flashIt: FlashIt,
    onStdout: (String) -> Unit,
    onStderr: (String) -> Unit
): FlashResult {
    if (Natives.isLateLoadMode && (
            flashIt is FlashIt.FlashAnyKernel ||
                flashIt is FlashIt.FlashUninstall ||
                flashIt is FlashIt.FlashRestore ||
                flashIt is FlashIt.FlashBoot && (flashIt.boot == null || flashIt.ota)
            )
    ) {
        return FlashResult(1, "", false)
    }

    return when (flashIt) {
        is FlashIt.FlashBoot -> {
            // Revalidate sensitive direct/inactive-slot installs immediately before root work.
            if ((flashIt.boot == null || flashIt.ota) &&
                (!Natives.isFullFeatured() || !isInstallPartitionAvailable(ota = flashIt.ota))
            ) {
                FlashResult(
                    1,
                    "Direct installation is unavailable: the root engine or target partition could not be verified.",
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
private fun PrimePatchHeader(status: FlashingStatus) {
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
        FlashingStatus.FLASHING -> "Applying patch. Keep this screen open."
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
