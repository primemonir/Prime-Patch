package com.rifsxd.ksunext.ui.screen

import android.app.Activity.RESULT_OK
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.dropUnlessResumed
import com.ramcosta.composedestinations.annotation.Destination
import com.ramcosta.composedestinations.annotation.RootGraph
import com.ramcosta.composedestinations.navigation.DestinationsNavigator
import com.ramcosta.composedestinations.navigation.EmptyDestinationsNavigator
import com.rifsxd.ksunext.R
import com.rifsxd.ksunext.ksuApp
import com.rifsxd.ksunext.ui.LocalNavBarEnabled
import com.rifsxd.ksunext.ui.LocalScrollState
import com.rifsxd.ksunext.ui.component.rememberLoadingDialog
import com.rifsxd.ksunext.ui.rememberScrollConnection
import com.rifsxd.ksunext.ui.util.LocalSnackbarHost
import com.rifsxd.ksunext.ui.util.reboot
import com.topjohnwu.superuser.ShellUtils
import com.topjohnwu.superuser.io.SuFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.*

private const val BUSYBOX = "/data/adb/ksu/bin/busybox"

private const val MAX_RESTORE_TAR_BYTES = 2L * 1024 * 1024 * 1024
private const val MAX_RESTORE_EXTRACTED_BYTES = 4L * 1024 * 1024 * 1024
private const val MAX_RESTORE_TAR_ENTRIES = 20_000
private val SAFE_RESTORE_MODULE_ID = Regex("^[A-Za-z][A-Za-z0-9._-]*$")

/** Stream [uri] into [tmpPath], refusing anything over the restore size cap. */
private fun copyRestoreTarToTmp(uri: Uri, tmpPath: String): Boolean {
    return try {
        val input = ksuApp.contentResolver.openInputStream(uri) ?: return false
        input.use { source ->
            SuFile(tmpPath).newOutputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    total += read
                    if (total > MAX_RESTORE_TAR_BYTES) return false
                    out.write(buffer, 0, read)
                }
            }
        }
        SuFile(tmpPath).length() > 0L
    } catch (e: Exception) {
        e.printStackTrace()
        false
    }
}

/**
 * Validate every entry of the tar at [tmpPath] before any root extraction:
 * no absolute paths, no ".." segments, no symlink/hardlink/device/fifo
 * entries, bounded entry count and total extracted size. When
 * [allowlistOnly] is set the only permitted entry is ".allowlist";
 * otherwise every top-level entry must be a module id directory that
 * contains a module.prop.
 */
private fun isSafeRestoreTar(tmpPath: String, allowlistOnly: Boolean): Boolean {
    val names = ShellUtils.fastCmd("$BUSYBOX tar -tf '$tmpPath'")
        .lines().filter { it.isNotEmpty() }
    if (names.isEmpty() || names.size > MAX_RESTORE_TAR_ENTRIES) return false

    val verbose = ShellUtils.fastCmd("$BUSYBOX tar -tvf '$tmpPath'")
        .lines().filter { it.isNotEmpty() }
    if (verbose.size != names.size) return false
    var extractedBytes = 0L
    for (line in verbose) {
        // Only regular files and directories may be restored as root.
        if (line.firstOrNull() !in setOf('-', 'd')) return false
        val size = line.split(Regex("\\s+")).getOrNull(2)?.toLongOrNull() ?: return false
        extractedBytes += size
        if (extractedBytes > MAX_RESTORE_EXTRACTED_BYTES) return false
    }

    val moduleIds = mutableSetOf<String>()
    val modulesWithProp = mutableSetOf<String>()
    for (rawName in names) {
        var name = rawName
        while (name.startsWith("./")) name = name.removePrefix("./")
        if (name.isEmpty() || name.startsWith("/") || name.contains('\u0000')) return false
        val segments = name.trimEnd('/').split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return false
        if (allowlistOnly) {
            if (name != ".allowlist") return false
        } else {
            val id = segments.first()
            if (!SAFE_RESTORE_MODULE_ID.matches(id)) return false
            moduleIds += id
            if (segments.size == 2 && segments[1] == "module.prop") modulesWithProp += id
        }
    }
    return allowlistOnly || (moduleIds.isNotEmpty() && moduleIds == modulesWithProp)
}

/**
 * Backs up /data/adb/modules as a tar into [destUri].
 * Tar is written to cacheDir, streamed to the user-chosen URI, then deleted.
 */
private suspend fun backupModulesToUri(uri: Uri): Boolean = withContext(Dispatchers.IO) {
    val modulesDir = SuFile("/data/adb/modules")
    if (modulesDir.listFiles()?.isEmpty() != false) return@withContext false

    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
    val tmpPath   = "${ksuApp.cacheDir}/modules_backup_$timestamp.tar"

    val tarCmd = "$BUSYBOX tar -cpf '$tmpPath' -C /data/adb/modules \$(ls /data/adb/modules)"
    if (!ShellUtils.fastCmdResult(tarCmd)) return@withContext false

    return@withContext try {
        SuFile(tmpPath).newInputStream().use { input ->
            ksuApp.contentResolver.openOutputStream(uri)?.use { out ->
                input.copyTo(out)
            }
        }
        true
    } catch (e: Exception) {
        e.printStackTrace()
        false
    } finally {
        SuFile(tmpPath).delete()
    }
}

/**
 * Backs up /data/adb/ksu/.allowlist as a tar into [destUri].
 * Tar is written to cacheDir, streamed to the user-chosen URI, then deleted.
 */
private suspend fun backupAllowlistToUri(uri: Uri): Boolean = withContext(Dispatchers.IO) {
    if (!SuFile("/data/adb/ksu/.allowlist").exists()) return@withContext false

    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
    val tmpPath   = "${ksuApp.cacheDir}/allowlist_backup_$timestamp.tar"

    val tarCmd = "$BUSYBOX tar -cpf '$tmpPath' -C /data/adb/ksu .allowlist"
    if (!ShellUtils.fastCmdResult(tarCmd)) return@withContext false

    return@withContext try {
        SuFile(tmpPath).newInputStream().use { input ->
            ksuApp.contentResolver.openOutputStream(uri)?.use { out ->
                input.copyTo(out)
            }
        }
        true
    } catch (e: Exception) {
        e.printStackTrace()
        false
    } finally {
        SuFile(tmpPath).delete()
    }
}

/**
 * Restores modules from a tar at [srcUri].
 * URI is streamed into cacheDir, every tar entry is validated, extraction
 * happens in a staging directory under modules_update, and only validated
 * module directories are moved into place.
 */
private suspend fun restoreModulesFromUri(uri: Uri): Boolean = withContext(Dispatchers.IO) {
    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
    val tmpPath   = "${ksuApp.cacheDir}/modules_restore_$timestamp.tar"
    val staging   = "/data/adb/modules_update/.prime_restore_staging_$timestamp"

    try {
        if (!copyRestoreTarToTmp(uri, tmpPath)) return@withContext false
        if (!isSafeRestoreTar(tmpPath, allowlistOnly = false)) return@withContext false

        val extractCmd = "mkdir -p '$staging' && $BUSYBOX tar -xpf '$tmpPath' -C '$staging'"
        if (!ShellUtils.fastCmdResult(extractCmd)) return@withContext false

        val staged = SuFile(staging).listFiles()?.map { it.name } ?: return@withContext false
        if (staged.isEmpty() || staged.any { !SAFE_RESTORE_MODULE_ID.matches(it) }) {
            return@withContext false
        }
        for (id in staged) {
            val moveCmd = "rm -rf '/data/adb/modules_update/$id' && " +
                "mv '$staging/$id' '/data/adb/modules_update/$id'"
            if (!ShellUtils.fastCmdResult(moveCmd)) return@withContext false
        }
        true
    } finally {
        SuFile(tmpPath).delete()
        ShellUtils.fastCmdResult("rm -rf '$staging'")
    }
}

/**
 * Restores allowlist from a tar at [srcUri].
 * Only a tar whose single entry is ".allowlist" is accepted; extraction
 * happens in a staging directory and the file is then moved into place.
 */
private suspend fun restoreAllowlistFromUri(uri: Uri): Boolean = withContext(Dispatchers.IO) {
    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
    val tmpPath   = "${ksuApp.cacheDir}/allowlist_restore_$timestamp.tar"
    val staging   = "/data/adb/ksu/.prime_restore_staging_$timestamp"

    try {
        if (!copyRestoreTarToTmp(uri, tmpPath)) return@withContext false
        if (!isSafeRestoreTar(tmpPath, allowlistOnly = true)) return@withContext false

        val extractCmd = "mkdir -p '$staging' && $BUSYBOX tar -xpf '$tmpPath' -C '$staging'"
        if (!ShellUtils.fastCmdResult(extractCmd)) return@withContext false
        if (!SuFile("$staging/.allowlist").isFile) return@withContext false

        ShellUtils.fastCmdResult("mv -f '$staging/.allowlist' '/data/adb/ksu/.allowlist'")
    } finally {
        SuFile(tmpPath).delete()
        ShellUtils.fastCmdResult("rm -rf '$staging'")
    }
}

// ─────────────────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Destination<RootGraph>
@Composable
fun BackupRestoreScreen(navigator: DestinationsNavigator) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    val snackBarHost = LocalSnackbarHost.current

    val scrollState = LocalScrollState.current
    val navBarEnabled = LocalNavBarEnabled.current
    val isNavBarHidden = (scrollState?.isScrollingDown?.value ?: false) || (navBarEnabled?.value == false)
    val navBarPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + if (isNavBarHidden) 0.dp else 112.dp

    Scaffold(
        topBar = {
            TopBar(
                onBack = dropUnlessResumed { navigator.popBackStack() },
                scrollBehavior = scrollBehavior
            )
        },
        snackbarHost = {
            SnackbarHost(
                hostState = snackBarHost,
                modifier = Modifier.padding(
                    bottom = navBarPadding
                )
            )
        },
        contentWindowInsets = WindowInsets.safeDrawing.only(
            WindowInsetsSides.Top + WindowInsetsSides.Horizontal
        )
    ) { paddingValues ->
        val loadingDialog = rememberLoadingDialog()
        val context: Context = LocalContext.current
        val scope         = rememberCoroutineScope()
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val softRebootAfterModuleFlash = prefs.getBoolean("soft_reboot_after_module_flash", false)
        
        // Track which backup/restore type was last requested so the single
        // launcher knows what to do when the file-picker returns.
        val lastBackupType  = rememberSaveable { mutableStateOf("module") }
        val lastRestoreType = rememberSaveable { mutableStateOf("module") }
        val lastBackupName  = rememberSaveable { mutableStateOf("") }

        val backupSuccess   = stringResource(R.string.backup_success)
        val backupFailed    = stringResource(R.string.backup_failed)
        val restoreSuccess  = stringResource(R.string.restore_success)
        val restoreFailed   = stringResource(R.string.restore_failed)
        val reboot          = stringResource(R.string.reboot)

        // ── CREATE DOCUMENT launcher (backup) ────────────────────────────────
        val createBackupLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode != RESULT_OK) return@rememberLauncherForActivityResult
            val uri = result.data?.data ?: return@rememberLauncherForActivityResult
            scope.launch {
                val ok = loadingDialog.withLoading {
                    if (lastBackupType.value == "allowlist") {
                        backupAllowlistToUri(uri)
                    } else {
                        backupModulesToUri(uri)
                    }
                }
                snackBarHost.showSnackbar(
                    message = if (ok) backupSuccess else backupFailed,
                    duration = SnackbarDuration.Short
                )
            }
        }

        // ── GET CONTENT launcher (restore) ───────────────────────────────────
        val openRestoreLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode != RESULT_OK) return@rememberLauncherForActivityResult
            val uri = result.data?.data ?: return@rememberLauncherForActivityResult
            scope.launch {
                val ok = loadingDialog.withLoading {
                    if (lastRestoreType.value == "allowlist") {
                        restoreAllowlistFromUri(uri)
                    } else {
                        restoreModulesFromUri(uri)
                    }
                }
                if (ok && lastRestoreType.value == "module") {
                    val result = snackBarHost.showSnackbar(
                        message = restoreSuccess,
                        actionLabel = reboot,
                        duration = SnackbarDuration.Long
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        reboot(if (softRebootAfterModuleFlash) "soft-reboot" else "")
                    }
                } else {
                    snackBarHost.showSnackbar(
                        message = if (ok) restoreSuccess else restoreFailed,
                        duration = SnackbarDuration.Short
                    )
                }
            }
        }

        // ── Content ───────────────────────────────────────────────────────────
        Column(
            modifier = Modifier
                .padding(paddingValues)
                .let { modifier ->
                    val bottomBarScrollState = LocalScrollState.current
                    val bottomBarScrollConnection = bottomBarScrollState?.let {
                        rememberScrollConnection(
                            isScrollingDown = it.isScrollingDown,
                            scrollOffset = it.scrollOffset,
                            previousScrollOffset = it.previousScrollOffset,
                            threshold = 30f
                        )
                    }
                    if (bottomBarScrollConnection != null) {
                        modifier
                            .nestedScroll(bottomBarScrollConnection)
                            .nestedScroll(scrollBehavior.nestedScrollConnection)
                    } else {
                        modifier.nestedScroll(scrollBehavior.nestedScrollConnection)
                    }
                }
                .verticalScroll(rememberScrollState())
        ) {

            // ── Module backup ─────────────────────────────────────────────────
            val moduleBackup = stringResource(R.string.module_backup)
            ListItem(
                leadingContent = { Icon(Icons.Filled.Backup, moduleBackup) },
                headlineContent = {
                    Text(
                        text = moduleBackup,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                modifier = Modifier.clickable {
                    val ts        = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                    val suggested = "modules_backup_$ts.tar"
                    lastBackupName.value  = suggested
                    lastBackupType.value  = "module"
                    createBackupLauncher.launch(
                        Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "application/x-tar"
                            putExtra(Intent.EXTRA_TITLE, suggested)
                        }
                    )
                }
            )

            // ── Module restore ────────────────────────────────────────────────
            val moduleRestore = stringResource(R.string.module_restore)
            ListItem(
                leadingContent = {
                    Icon(
                        Icons.Filled.Restore,
                        moduleRestore,
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                },
                headlineContent = {
                    Text(
                        text = moduleRestore,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                modifier = Modifier.clickable {
                    lastRestoreType.value = "module"
                    openRestoreLauncher.launch(
                        Intent(Intent.ACTION_GET_CONTENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "application/x-tar"
                        }
                    )
                }
            )

            HorizontalDivider(thickness = Dp.Hairline)

            // ── Allowlist backup ──────────────────────────────────────────────
            val allowlistBackup = stringResource(R.string.allowlist_backup)
            ListItem(
                leadingContent = { Icon(Icons.Filled.Backup, allowlistBackup) },
                headlineContent = {
                    Text(
                        text = allowlistBackup,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                modifier = Modifier.clickable {
                    val ts        = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                    val suggested = "allowlist_backup_$ts.tar"
                    lastBackupName.value  = suggested
                    lastBackupType.value  = "allowlist"
                    createBackupLauncher.launch(
                        Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "application/x-tar"
                            putExtra(Intent.EXTRA_TITLE, suggested)
                        }
                    )
                }
            )

            // ── Allowlist restore ─────────────────────────────────────────────
            val allowlistRestore = stringResource(R.string.allowlist_restore)
            ListItem(
                leadingContent = { Icon(Icons.Filled.Restore, allowlistRestore) },
                headlineContent = {
                    Text(
                        text = allowlistRestore,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                modifier = Modifier.clickable {
                    lastRestoreType.value = "allowlist"
                    openRestoreLauncher.launch(
                        Intent(Intent.ACTION_GET_CONTENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "application/x-tar"
                        }
                    )
                }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopBar(
    onBack: () -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null
) {
    TopAppBar(
        title = {
            Text(
                text = stringResource(R.string.backup_restore),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Black
            )
        },
        navigationIcon = {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
            }
        },
        windowInsets = WindowInsets.safeDrawing.only(
            WindowInsetsSides.Top + WindowInsetsSides.Horizontal
        ),
        scrollBehavior = scrollBehavior
    )
}

@Preview
@Composable
private fun BackupPreview() {
    BackupRestoreScreen(EmptyDestinationsNavigator)
}