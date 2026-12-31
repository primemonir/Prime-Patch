package com.rifsxd.ksunext.ui.util

import android.app.Activity
import android.content.Intent
import android.content.ContentResolver
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.content.ContentValues
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.os.Parcelable
import android.os.SystemClock
import android.provider.OpenableColumns
import android.system.Os
import android.util.Log
import com.rifsxd.ksunext.BuildConfig
import com.rifsxd.ksunext.Natives
import com.rifsxd.ksunext.R
import com.rifsxd.ksunext.ksuApp
import com.topjohnwu.superuser.CallbackList
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ShellUtils
import com.topjohnwu.superuser.io.SuFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.parcelize.Parcelize
import org.json.JSONArray
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

/**
 * @author weishu
 * @date 2023/1/1.
 */
private const val TAG = "KsuCli"
private const val BUSYBOX = "/data/adb/ksu/bin/busybox"
private val SAFE_MODULE_ID = Regex("^[A-Za-z][A-Za-z0-9._-]*$")
private val SAFE_KMI = Regex("^[A-Za-z0-9._-]+$")
private val SAFE_FEATURE = Regex("^[A-Za-z0-9_-]+$")
private val SAFE_PACKAGE_NAME = Regex("^[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+$")

/** Quote one value for a POSIX shell command; never interpolate raw user/file data. */
private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

/** Cap for on-screen flash/action logs: keeps saved state and recomposition bounded. */
const val MAX_LOG_CHARS = 256 * 1024

fun appendCappedLog(current: String, addition: String): String {
    if (addition.isEmpty()) return current
    val tail = if (addition.length > MAX_LOG_CHARS) addition.takeLast(MAX_LOG_CHARS) else addition
    if (current.length + tail.length <= MAX_LOG_CHARS) return current + tail
    val combined = (current + tail).takeLast(MAX_LOG_CHARS)
    val firstNewline = combined.indexOf('\n')
    return if (firstNewline in 0 until combined.length - 1) {
        combined.substring(firstNewline + 1)
    } else {
        combined
    }
}

fun appendCappedLog(builder: StringBuilder, addition: String) {
    builder.append(addition)
    if (builder.length > MAX_LOG_CHARS) {
        builder.delete(0, builder.length - MAX_LOG_CHARS)
    }
}

private fun getKsuDaemonPath(): String {
    return ksuApp.applicationInfo.nativeLibraryDir + File.separator + "libksud.so"
}

data class FlashResult(val code: Int, val err: String, val showReboot: Boolean) {
    constructor(result: Shell.Result, showReboot: Boolean) : this(result.code, result.err.joinToString("\n"), showReboot)
    constructor(result: Shell.Result) : this(result, result.isSuccess)
}

inline fun <T> withNewRootShell(
    globalMnt: Boolean = false,
    block: Shell.() -> T
): T {
    return createRootShell(globalMnt).use(block)
}

fun Uri.getFileName(context: Context): String? {
    var fileName: String? = null
    val contentResolver: ContentResolver = context.contentResolver
    val cursor: Cursor? = contentResolver.query(this, null, null, null, null)
    cursor?.use {
        if (it.moveToFirst()) {
            fileName = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
        }
    }
    return fileName
}

fun createRootShellBuilder(globalMnt: Boolean = false): Shell.Builder {
    return Shell.Builder.create().run {
        val cmd = buildString {
            append("${getKsuDaemonPath()} debug su")
            if (globalMnt) append(" -g")
            append(" || ")
            append("su")
            if (globalMnt) append(" --mount-master")
            append(" || ")
            append("sh")
        }
        setCommands("sh", "-c", cmd)
    }
}

fun createRootShell(globalMnt: Boolean = false): Shell {
    return runCatching {
        createRootShellBuilder(globalMnt).build()
    }.getOrElse { e ->
        Log.w(TAG, "su failed: ", e)
        Shell.Builder.create().apply {
            if (globalMnt) setFlags(Shell.FLAG_MOUNT_MASTER)
        }.build()
    }
}

fun execKsud(args: String, newShell: Boolean = false, globalMnt: Boolean = false): Boolean {
    return if (newShell) {
        withNewRootShell(globalMnt = globalMnt) {
            ShellUtils.fastCmdResult(this, "${getKsuDaemonPath()} $args")
        }
    } else {
        ShellUtils.fastCmdResult("${getKsuDaemonPath()} $args")
    }
}

suspend fun getFeatureStatus(feature: String): String = withContext(Dispatchers.IO) {
    if (!SAFE_FEATURE.matches(feature)) return@withContext ""
    val shell = createRootShell(true)
    
    val out = shell.newJob()
        .add("${getKsuDaemonPath()} feature check $feature").to(ArrayList<String>(), null).exec().out
    out.firstOrNull()?.trim().orEmpty()
}

suspend fun getFeaturePersistValue(feature: String): Long? = readFeatureValue("--config $feature")

// Current value in kernel
suspend fun getFeatureValue(feature: String): Long? = readFeatureValue(feature)

private suspend fun readFeatureValue(args: String): Long? = withContext(Dispatchers.IO) {
    val feature = args.removePrefix("--config ")
    if (!SAFE_FEATURE.matches(feature)) return@withContext null
    val shell = createRootShell(true)
    
    val out = shell.newJob()
        .add("${getKsuDaemonPath()} feature get $args").to(ArrayList<String>(), null).exec().out
    val valueLine = out.firstOrNull { it.trim().startsWith("Value:") } ?: return@withContext null
    valueLine.substringAfter("Value:").trim().toLongOrNull()
}

fun install() {
    val start = SystemClock.elapsedRealtime()
    val libadbroot = File(ksuApp.applicationInfo.nativeLibraryDir, "libadbroot.so").absolutePath
    val result = execKsud("install --libadbroot $libadbroot", true)
    Log.w(TAG, "install result: $result, cost: ${SystemClock.elapsedRealtime() - start}ms")
}

fun listModules(): String {
    val out =
        Shell.cmd("${getKsuDaemonPath()} module list").to(ArrayList(), null).exec().out
    return out.joinToString("\n").ifBlank { "[]" }
}

fun getModuleCount(): Int {
    return runCatching {
        JSONArray(listModules()).length()
    }.getOrDefault(0)
}

fun getSuperuserCount(): Int {
    return Natives.getSuperuserCount()
}

fun toggleModule(id: String, enable: Boolean): Boolean {
    if (!SAFE_MODULE_ID.matches(id)) {
        Log.w(TAG, "Refusing toggle for invalid module id")
        return false
    }
    val cmd = if (enable) {
        "module enable ${shellQuote(id)}"
    } else {
        "module disable ${shellQuote(id)}"
    }
    val result = execKsud(cmd, true)
    Log.i(TAG, "$cmd result: $result")
    return result
}

fun uninstallModule(id: String): Boolean {
    if (!SAFE_MODULE_ID.matches(id)) {
        Log.w(TAG, "Refusing uninstall for invalid module id")
        return false
    }
    val cmd = "module uninstall ${shellQuote(id)}"
    val result = execKsud(cmd, true)
    Log.i(TAG, "uninstall module $id result: $result")
    return result
}

fun restoreModule(id: String): Boolean {
    if (!SAFE_MODULE_ID.matches(id)) {
        Log.w(TAG, "Refusing restore for invalid module id")
        return false
    }
    val cmd = "module restore ${shellQuote(id)}"
    val result = execKsud(cmd, true)
    Log.i(TAG, "restore module $id result: $result")
    return result
}

fun getSelinuxEnforce(): Boolean? {
    return runCatching {
        val out = ShellUtils.fastCmd("getenforce").trim()
        when {
            out.equals("Enforcing", ignoreCase = true) -> true
            out.equals("Permissive", ignoreCase = true) -> false
            else -> null
        }
    }.getOrNull()
}

fun setSelinuxEnforce(enforce: Boolean): Boolean {
    return runCatching {
        val valStr = if (enforce) "1" else "0"
        ShellUtils.fastCmdResult("setenforce $valStr")
    }.getOrDefault(false)
}

private fun processUiPrintLine(s: String?): Pair<Int, String?> {
    if (s == null) {
        return Pair(1,null)
    }

    val check1 = s.startsWith("ui_print")
    val trimmed = s.trim()
    val check2 = trimmed.startsWith("ui_print")
    if (!check1 && check2) return Pair(1,null)

    return if(check1) {
        Pair(1,trimmed.drop(8).dropWhile { it.isWhitespace() })
    }
    else {
        Pair(2, trimmed)
    }
}

private fun flashWithIO_ak3(
    cmd: String,
    onStdout: (String) -> Unit,
    onStderr: (String) -> Unit
): Shell.Result {

    val stdoutCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            val (type, text) = processUiPrintLine(s)
            if(type == 1) {
                text?.let(onStdout)
            } else {
                text?.let(onStderr)
            }
        }
    }

    val stderrCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            onStderr(s ?: "")
        }
    }

    return withNewRootShell {
        newJob().add(cmd).to(stdoutCallback, stderrCallback).exec()
    }
}

/**
 * Root-shell work with a hard timeout. Before this, a shell that never
 * answered (su prompt waiting for approval, ksud not recognised as manager)
 * left the Flash screen spinning forever with an empty log
 * (Prime, 2026-12-30). Now the shell is closed on timeout and the user
 * sees a clear error instead of an endless spinner.
 */
private fun flashWithIO(
    cmd: String,
    onStdout: (String) -> Unit,
    onStderr: (String) -> Unit,
    timeoutSeconds: Long = 300
): FlashResult {
    val stdoutCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            onStdout(s ?: "")
        }
    }
    val stderrCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            onStderr(s ?: "")
        }
    }

    onStdout("Starting root shell…")
    // Shell creation itself can block forever waiting for a su approval
    // that never comes (Prime Patch is not the recognised manager yet).
    // It must run inside the timed worker, not before it — otherwise the
    // timeout never applies and the screen spins on "Starting…" forever
    // (Prime, 2026-12-30 01:38).
    var shell: Shell? = null
    var result: Shell.Result? = null
    var failure: Exception? = null
    val worker = Thread {
        try {
            val created = createRootShell()
            shell = created
            onStdout(if (created.isRoot) "Root shell ready." else "Shell ready (no root).")
            result = created.newJob().add(cmd).to(stdoutCallback, stderrCallback).exec()
        } catch (error: Exception) {
            failure = error
        }
    }
    worker.isDaemon = true
    worker.start()
    worker.join(TimeUnit.SECONDS.toMillis(timeoutSeconds))
    if (worker.isAlive) {
        runCatching { shell?.close() }
        val msg = "Timed out after ${timeoutSeconds}s. The operation did not finish. " +
            "If a root permission popup appeared, allow it and try again. " +
            "If no popup appeared, this app is not the recognised root manager yet — " +
            "use Select file patch instead."
        onStderr(msg)
        return FlashResult(1, msg, false)
    }
    runCatching { shell?.close() }
    failure?.let {
        val msg = it.message ?: it.javaClass.simpleName
        onStderr(msg)
        return FlashResult(1, msg, false)
    }
    val r = result ?: return FlashResult(1, "No result from shell.", false)
    return FlashResult(r)
}

/**
 * Run ksud directly as the app process (no root shell). Patching a selected
 * boot image file does not need root; going through a root shell made the
 * patch hang forever on phones where Prime Patch is not the recognised
 * manager yet (su approval never arrives). Streams output line by line and
 * kills the process on timeout, so the screen always ends with a result.
 */
private fun runKsudDirect(
    args: List<String>,
    onStdout: (String) -> Unit,
    onStderr: (String) -> Unit,
    timeoutSeconds: Long = 60
): FlashResult {
    val ksud = File(getKsuDaemonPath())
    onStdout("Patch engine: ${ksud.absolutePath} (${ksud.length() / 1024} KB, executable=${ksud.canExecute()})")
    onStdout("Command: ${args.joinToString(" ")}")
    val command = listOf(getKsuDaemonPath()) + args
    val process = try {
        ProcessBuilder(command)
            .redirectErrorStream(true)
            .start()
    } catch (error: Exception) {
        val msg = "Patch engine could not start: ${error.message ?: error.javaClass.simpleName}"
        onStderr(msg)
        return FlashResult(1, msg, false)
    }
    val outThread = Thread {
        runCatching {
            process.inputStream.bufferedReader().forEachLine { onStdout(it) }
        }
    }
    outThread.isDaemon = true
    outThread.start()
    runCatching { process.outputStream.close() }
    // Heartbeat so the log never sits silent: if the engine stalls, the
    // user sees it is still running and for how long, then the timeout
    // ends it with a clear error instead of an endless spinner.
    var waited = 0L
    var finished = false
    while (!finished && waited < timeoutSeconds) {
        finished = process.waitFor(5, TimeUnit.SECONDS)
        if (!finished) {
            waited += 5
            onStdout("Still patching… ${waited}s")
        }
    }
    if (!finished) {
        process.destroyForcibly()
        val msg = "Patch timed out after ${timeoutSeconds}s and was stopped. " +
            "Check the selected image and try again."
        onStderr(msg)
        return FlashResult(1, msg, false)
    }
    outThread.join(2000)
    val code = process.exitValue()
    onStdout("Patch engine finished (code $code).")
    return FlashResult(code, if (code == 0) "" else "Patch engine exited with code $code.", false)
}

/** Copy a patched image into the public Downloads folder (no root needed). */
private fun publishToDownloads(file: File, onStdout: (String) -> Unit): String? {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = ksuApp.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
            ) ?: return@runCatching null
            ksuApp.contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            } ?: return@runCatching null
            onStdout("Saved to Downloads/${file.name}")
            "Downloads/${file.name}"
        }.getOrNull()
    }
    @Suppress("DEPRECATION")
    val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    return runCatching {
        val dest = File(dir, file.name)
        file.copyTo(dest, overwrite = true)
        onStdout("Saved to ${dest.absolutePath}")
        dest.absolutePath
    }.getOrNull()
}

/** Reject a random/wrong file immediately instead of spinning on it. */
private fun validateBootImage(file: File): String? {
    if (file.length() < 4096) return "Selected file is too small to be a boot image."
    val header = ByteArray(16)
    val read = runCatching {
        file.inputStream().use { it.read(header) }
    }.getOrDefault(0)
    if (read < 8) return "Selected file could not be read."
    val magic = String(header, 0, 8, Charsets.US_ASCII)
    val known = listOf("ANDROID!", "VNDRBOOT", "BOOTLDR!", "DHTB", "BLOB", "KRNL")
    return if (known.any { magic.startsWith(it) }) null
    else "Selected file is not a boot/init_boot image (bad header). " +
        "Select the stock boot.img or init_boot.img for this device."
}

fun flashModule(
    uri: Uri,
    onStdout: (String) -> Unit,
    onStderr: (String) -> Unit
): FlashResult {
    val file = File(ksuApp.cacheDir, "module.zip")
    val copyError = copyUriToCache(uri, file)
    if (copyError != null) {
        onStderr(copyError)
        return FlashResult(1, copyError, false)
    }
    return try {
        val cmd = "module install ${shellQuote(file.absolutePath)}"
        val result = flashWithIO("${getKsuDaemonPath()} $cmd", onStdout, onStderr)
        Log.i("KernelSU", "install module exit code: ${result.code}")
        val showReboot = result.code == 0 && moduleNeedsReboot(file)
        FlashResult(result.code, result.err, showReboot)
    } finally {
        file.delete()
    }
}

// A hot installed module goes live without leaving the "update" flag behind
private fun moduleNeedsReboot(zip: File): Boolean {
    val id = runCatching {
        ZipFile(zip).use { archive ->
            val entry = archive.getEntry("module.prop") ?: return@use null
            archive.getInputStream(entry).bufferedReader().useLines { lines ->
                lines.map { it.trim() }.firstOrNull { it.startsWith("id=") }?.substringAfter('=')?.trim()
            }
        }
    }.getOrNull()
    if (id == null || !SAFE_MODULE_ID.matches(id)) return true
    val dir = "/data/adb/modules/$id"
    // Any failure to check counts as needing a reboot
    return !ShellUtils.fastCmdResult("[ -d $dir ] && [ ! -e $dir/update ]")
}

fun runModuleAction(
    moduleId: String, onStdout: (String) -> Unit, onStderr: (String) -> Unit
): Boolean {
    if (!SAFE_MODULE_ID.matches(moduleId)) {
        Log.w(TAG, "Refusing module action for invalid module id")
        onStderr("Invalid module ID")
        return false
    }
    val shell = createRootShell(true)

    val stdoutCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            onStdout(s ?: "")
        }
    }

    val stderrCallback: CallbackList<String?> = object : CallbackList<String?>() {
        override fun onAddElement(s: String?) {
            onStderr(s ?: "")
        }
    }

    val result = shell.newJob().add("${getKsuDaemonPath()} module action ${shellQuote(moduleId)}")
        .to(stdoutCallback, stderrCallback).exec()
    Log.i("KernelSU", "Module action exit code: ${result.code}")

    return result.isSuccess
}

fun restoreBoot(
    onStdout: (String) -> Unit, onStderr: (String) -> Unit
): FlashResult {
    val result = flashWithIO("${getKsuDaemonPath()} boot-restore -f", onStdout, onStderr)
    return FlashResult(result.code, result.err, result.code == 0)
}

fun uninstallPermanently(
    onStdout: (String) -> Unit, onStderr: (String) -> Unit
): FlashResult {
    val result = flashWithIO("${getKsuDaemonPath()} uninstall --package-name ${BuildConfig.APPLICATION_ID}", onStdout, onStderr)
    return FlashResult(result.code, result.err, result.code == 0)
}

@Parcelize
sealed class LkmSelection : Parcelable {
    data class LkmUri(val uri: Uri) : LkmSelection()
    data class KmiString(val value: String) : LkmSelection()
    data object KmiNone : LkmSelection()
}

private fun copyUriToCache(uri: Uri, destination: File): String? =
    copyUriToCacheTimed(uri, destination, onStdout = null, checkBootHeader = false)

/**
 * Selected-file copy — hang-9 rewrite (Prime, 2026-12-31: -9 still sat
 * 26s+ on the Downloads provider with no stage log after "Opening").
 *
 * Audit finding: upstream KernelSU Next patches the same file on the
 * same phone in seconds with a plain contentResolver stream copy.
 * Every Prime Patch build that hung added provider IPC *before* the
 * stream (MediaStore DATA query for "msf:" ids, openFileDescriptor
 * fstat) — none of which upstream does. So -10 goes back to the
 * upstream order and adds only observation + a stall watchdog:
 *  1. raw:/primary: document ids resolve to a real path by pure
 *     string parsing (no IPC) — direct kernel copy when readable.
 *  2. Otherwise the upstream stream copy, 256 KB buffer, header
 *     checked inline, progress logged.
 *  3. A watchdog closes the stream if no byte moves for 12s, so a
 *     wedged provider fails fast with guidance instead of spinning.
 * No MediaStore query, no openFileDescriptor anywhere in this path.
 */
private class CopyProgress {
    @Volatile var stage: String = "starting"
    @Volatile var copied: Long = 0
    @Volatile var lastProgressAt: Long = SystemClock.elapsedRealtime()
    @Volatile var openStream: java.io.InputStream? = null
    @Volatile var stalled: Boolean = false
}

private fun directPathFor(uri: Uri): File? = runCatching {
    if (uri.scheme == "file") {
        return@runCatching uri.path?.let { File(it) }
            ?.takeIf { it.canRead() && it.length() > 0 }
    }
    if (!DocumentsContract.isDocumentUri(ksuApp, uri)) return@runCatching null
    val id = DocumentsContract.getDocumentId(uri)
    val file = when {
        id.startsWith("raw:") -> File(id.removePrefix("raw:"))
        id.startsWith("primary:") ->
            File(Environment.getExternalStorageDirectory(), id.removePrefix("primary:"))
        else -> null
    }
    file?.takeIf { it.canRead() && it.length() > 0 }
}.getOrNull()

private fun documentIdKind(uri: Uri): String = runCatching {
    if (uri.scheme == "file") return@runCatching "file"
    if (!DocumentsContract.isDocumentUri(ksuApp, uri)) return@runCatching "content"
    val id = DocumentsContract.getDocumentId(uri)
    when {
        id.startsWith("raw:") -> "raw"
        id.startsWith("primary:") -> "primary"
        id.startsWith("msf:") -> "msf"
        id.all { it.isDigit() } -> "numeric"
        else -> "other"
    }
}.getOrDefault("unknown")

private fun copyUriToCacheFast(
    uri: Uri,
    destination: File,
    onStdout: ((String) -> Unit)?,
    checkBootHeader: Boolean,
    progress: CopyProgress
): String? {
    val startedAt = SystemClock.elapsedRealtime()
    onStdout?.invoke(
        "Opening selected file… (provider: ${uri.authority ?: "file"}, " +
            "id: ${documentIdKind(uri)})"
    )
    destination.delete()
    val knownMagic = listOf("ANDROID!", "VNDRBOOT", "BOOTLDR!", "DHTB", "BLOB", "KRNL")
    fun headerError(head: ByteArray, read: Int): String? {
        if (!checkBootHeader) return null
        if (read < 8) return "The selected file could not be opened. Re-select it and try again."
        val magic = String(head, 0, 8, Charsets.US_ASCII)
        if (knownMagic.none { magic.startsWith(it) }) {
            return "Selected file is not a boot/init_boot image (bad header). " +
                "Select the stock boot.img or init_boot.img for this device."
        }
        onStdout?.invoke("Boot image header OK. Copying…")
        return null
    }
    fun tooLarge(bytes: Long): String? =
        if (checkBootHeader && bytes > 512L * 1024 * 1024) {
            destination.delete()
            "Selected file is too large for a boot image. " +
                "Select the stock boot.img or init_boot.img (usually under 128 MB)."
        } else null

    var lastLoggedMb = 0L
    fun noteProgress(done: Long, total: Long) {
        progress.copied = done
        progress.lastProgressAt = SystemClock.elapsedRealtime()
        val mb = done / 1024 / 1024
        if (mb >= lastLoggedMb + 4) {
            lastLoggedMb = mb
            onStdout?.invoke(
                "Copying… $mb MB" +
                    if (total > 0) " / ${total / 1024 / 1024} MB" else ""
            )
        }
    }

    return try {
        val direct = directPathFor(uri)
        if (direct != null) {
            progress.stage = "direct read"
            onStdout?.invoke(
                "Direct read: ${direct.name} (${direct.length() / 1024 / 1024} MB)"
            )
            val total = direct.length()
            tooLarge(total)?.let { return it }
            java.io.FileInputStream(direct).use { input ->
                progress.openStream = input
                java.io.FileOutputStream(destination).use { output ->
                    val inChannel = input.channel
                    val outChannel = output.channel
                    var copied = 0L
                    if (checkBootHeader) {
                        val header = ByteArray(16)
                        var read = 0
                        while (read < header.size) {
                            val n = input.read(header, read, header.size - read)
                            if (n <= 0) break
                            read += n
                        }
                        headerError(header, read)?.let { return it }
                        output.write(header, 0, read)
                        copied += read
                        noteProgress(copied, total)
                    }
                    var position = inChannel.position()
                    while (position < total) {
                        val chunk = minOf(16L * 1024 * 1024, total - position)
                        val sent = inChannel.transferTo(position, chunk, outChannel)
                        if (sent <= 0) break
                        position += sent
                        copied += sent
                        tooLarge(copied)?.let { return it }
                        noteProgress(copied, total)
                    }
                }
            }
        } else {
            // Upstream order: stream first, no provider IPC before it.
            progress.stage = "opening stream"
            val input = ksuApp.contentResolver.openInputStream(uri)
                ?: return "The selected file could not be opened. Re-select it and try again."
            progress.openStream = input
            progress.stage = "stream copy"
            progress.lastProgressAt = SystemClock.elapsedRealtime()
            onStdout?.invoke("Stream open. Reading…")
            input.use { source ->
                destination.outputStream().buffered(256 * 1024).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var copied = 0L
                    var headerChecked = !checkBootHeader
                    var firstChunk = true
                    while (true) {
                        val n = source.read(buffer)
                        if (n <= 0) break
                        if (firstChunk) {
                            onStdout?.invoke("First data received ($n bytes). Copying…")
                            firstChunk = false
                        }
                        if (!headerChecked) {
                            headerError(buffer, n)?.let { return it }
                            headerChecked = true
                        }
                        output.write(buffer, 0, n)
                        copied += n
                        tooLarge(copied)?.let { return it }
                        noteProgress(copied, -1)
                    }
                }
            }
        }
        if (destination.length() <= 0L) {
            destination.delete()
            "The selected file is empty."
        } else {
            val seconds = (SystemClock.elapsedRealtime() - startedAt) / 1000.0
            onStdout?.invoke(
                "Copy done: ${destination.length() / 1024} KB in " +
                    String.format(Locale.US, "%.1f", seconds) + "s"
            )
            null
        }
    } catch (error: Exception) {
        destination.delete()
        if (progress.stalled) {
            "Reading the selected file stalled (${progress.stage}, " +
                "${progress.copied / 1024} KB copied). The Downloads provider " +
                "is not responding. Move the image to Internal storage root " +
                "with the Files app and select it from there, or grant " +
                "Prime Patch all-files access in Settings."
        } else {
            "Unable to read the selected file: ${error.message ?: error.javaClass.simpleName}"
        }
    }
}

/**
 * Copy with a stall watchdog: a provider that stops answering must
 * fail fast with the stage named, never spin silently. The copy runs
 * into a unique temp file; an abandoned worker can never corrupt or
 * race the next attempt's destination.
 */
private fun copyUriToCacheTimed(
    uri: Uri,
    destination: File,
    timeoutSeconds: Long = 90,
    onStdout: ((String) -> Unit)? = null,
    checkBootHeader: Boolean = false
): String? {
    val temp = File(destination.parentFile, destination.name + ".tmp-" + SystemClock.elapsedRealtime())
    val progress = CopyProgress()
    var error: String? = "Copy did not finish."
    val worker = Thread {
        error = copyUriToCacheFast(uri, temp, onStdout, checkBootHeader, progress)
    }
    worker.isDaemon = true
    worker.start()
    val startedAt = SystemClock.elapsedRealtime()
    var lastHeartbeatAt = startedAt
    while (worker.isAlive) {
        worker.join(1_000)
        if (!worker.isAlive) break
        val now = SystemClock.elapsedRealtime()
        val elapsedSeconds = (now - startedAt) / 1000
        val stallSeconds = (now - progress.lastProgressAt) / 1000
        if (stallSeconds >= 12 && !progress.stalled) {
            progress.stalled = true
            onStdout?.invoke(
                "No data for ${stallSeconds}s (${progress.stage}). " +
                    "Closing the stalled stream…"
            )
            runCatching { progress.openStream?.close() }
        }
        if (now - lastHeartbeatAt >= 5_000) {
            lastHeartbeatAt = now
            onStdout?.invoke(
                "Still reading selected file… ${elapsedSeconds}s " +
                    "(${progress.stage}, ${progress.copied / 1024} KB copied)"
            )
        }
        if (elapsedSeconds >= timeoutSeconds) {
            progress.stalled = true
            runCatching { progress.openStream?.close() }
            return "Reading the selected file timed out after ${timeoutSeconds}s " +
                "(${progress.stage}, ${progress.copied / 1024} KB copied). " +
                "Move the image to Internal storage root with the Files app " +
                "and select it from there."
        }
    }
    return if (error != null) {
        temp.delete()
        error
    } else {
        destination.delete()
        if (temp.renameTo(destination)) null
        else {
            temp.copyTo(destination, overwrite = true)
            temp.delete()
            null
        }
    }
}

fun installBoot(
    bootUri: Uri?,
    lkm: LkmSelection,
    ota: Boolean,
    allowShell: Boolean,
    enableAdb: Boolean,
    onStdout: (String) -> Unit,
    onStderr: (String) -> Unit,
): FlashResult {
    if (lkm is LkmSelection.KmiString && !SAFE_KMI.matches(lkm.value)) {
        return FlashResult(1, "Invalid KMI value", false)
    }

    onStdout("Prime Patch v${BuildConfig.VERSION_NAME} build ${BuildConfig.VERSION_CODE}")
    onStdout(
        when {
            bootUri != null && !ota -> "Preparing… (select file patch, no root needed)"
            ota -> "Preparing… (install to inactive slot)"
            else -> "Preparing… (direct install)"
        }
    )
    val bootFile = bootUri?.let { uri ->
        val file = File(ksuApp.cacheDir, "boot.img")
        onStdout("Reading selected image…")
        val error = copyUriToCacheTimed(uri, file, onStdout = onStdout, checkBootHeader = true)
        if (error != null) {
            onStderr(error)
            return FlashResult(1, error, false)
        }
        onStdout("Selected image copied (${file.length() / 1024} KB). Checking header…")
        val invalid = validateBootImage(file)
        if (invalid != null) {
            file.delete()
            onStderr(invalid)
            return FlashResult(1, invalid, false)
        }
        onStdout("Boot image header OK.")
        file
    }

    var lkmFile: File? = null
    val lkmArg: List<String> = when (lkm) {
        is LkmSelection.LkmUri -> {
            val file = File(ksuApp.cacheDir, "kernelsu-tmp-lkm.ko")
            val error = copyUriToCacheTimed(lkm.uri, file)
            if (error != null) {
                bootFile?.delete()
                onStderr(error)
                return FlashResult(1, error, false)
            }
            lkmFile = file
            listOf("-m", file.absolutePath)
        }
        is LkmSelection.KmiString -> listOf("--kmi", lkm.value)
        LkmSelection.KmiNone -> emptyList()
    }

    try {
        // Local file patch (selected boot.img, not OTA): no root needed.
        // Run ksud directly so it can never hang waiting for a root shell
        // approval that may never come (Prime, 2026-12-30).
        if (bootFile != null && !ota) {
            val outDir = File(ksuApp.cacheDir, "patched").apply {
                deleteRecursively()
                mkdirs()
            }
            val args = mutableListOf("boot-patch", "-b", bootFile.absolutePath)
            if (allowShell) args += "--allow-shell"
            if (enableAdb) args += "--enable-adbd"
            args += lkmArg
            args += listOf("-o", outDir.absolutePath)
            onStdout("Patching image…")
            val result = runKsudDirect(args, onStdout, onStderr)
            if (result.code != 0) return result
            val patched = outDir.listFiles()?.filter { it.isFile && it.length() > 0 }
                ?.maxByOrNull { it.lastModified() }
            if (patched == null) {
                val msg = "Patch finished but no patched image was produced."
                onStderr(msg)
                return FlashResult(1, msg, false)
            }
            // Output always carries the Prime Patch name in Downloads,
            // never an upstream kernelsu_next_* name.
            val named = if (patched.name.startsWith("PrimePatch_patched_")) {
                patched
            } else {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                val renamed = File(outDir, "PrimePatch_patched_$stamp.img")
                if (patched.renameTo(renamed)) renamed else patched
            }
            onStdout("Patched image ready: ${named.name} (${named.length() / 1024} KB). Saving to Downloads…")
            val published = publishToDownloads(named, onStdout)
            if (published == null) {
                onStdout("Patched image kept at ${named.absolutePath}")
            }
            onStdout("Done. Flash the patched image with fastboot to install root.")
            return FlashResult(0, "", false)
        }

        // Direct install / OTA inactive slot: needs the root shell.
        var cmd = "boot-patch"
        cmd += if (bootFile == null) " -f" else " -b ${shellQuote(bootFile.absolutePath)}"
        if (allowShell) cmd += " --allow-shell"
        if (enableAdb) cmd += " --enable-adbd"
        if (ota) cmd += " -u"
        if (lkmArg.isNotEmpty()) {
            cmd += " ${lkmArg[0]} ${shellQuote(lkmArg[1])}"
        }
        val downloadsDir =
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        cmd += " -o ${shellQuote(downloadsDir.absolutePath)}"
        val result = flashWithIO("${getKsuDaemonPath()} $cmd", onStdout, onStderr)
        Log.i("KernelSU", "install boot result: ${result.code == 0}")
        return FlashResult(result.code, result.err, bootUri == null && result.code == 0)
    } finally {
        bootFile?.delete()
        lkmFile?.delete()
    }
}

fun reboot(reason: String = "") {
    // Allowlist only: reason is interpolated into a root shell command below.
    if (reason !in setOf("", "soft-reboot", "recovery")) {
        Log.w(TAG, "Refusing reboot with unsupported reason")
        return
    }
    if (reason == "soft-reboot") {
        // ksud (userspace)
        com.rifsxd.ksunext.ui.util.execKsud("soft-reboot", true, true)
        return
    }

    if (reason == "recovery") {
        // KEYCODE_POWER = 26, hide incorrect "Factory data reset" message
        ShellUtils.fastCmdResult("/system/bin/input keyevent 26")
    }
    ShellUtils.fastCmdResult("/system/bin/svc power reboot $reason || /system/bin/reboot $reason")
}

fun flashAnyKernelZip(
    uri: Uri,
    onStdout: (String) -> Unit,
    onStderr: (String) -> Unit
): FlashResult {
    val resolver = ksuApp.contentResolver

    val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
    val tmpFile = File(ksuApp.cacheDir, "anykernel_${timestamp}.zip")
    resolver.openInputStream(uri).use { input ->
        tmpFile.outputStream().use { out ->
            input?.copyTo(out)
        }
    }

    val destZip = tmpFile.absolutePath
    val destZipName = File(destZip).name
    val destDirFile = File(ksuApp.cacheDir, "anykernel3_${timestamp}")
    val destDir = destDirFile.absolutePath

    // Validate that the zip contains the required META-INF installer script
    val hasInstaller = runCatching {
        java.util.zip.ZipFile(tmpFile).use { zip ->
            zip.getEntry("META-INF/com/google/android/update-binary") != null
        }
    }.getOrDefault(false)

    if (!hasInstaller) {
        tmpFile.delete()
        val errMsg = "Invalid AnyKernel3 zip: META-INF/com/google/android/update-binary not found!"
        onStderr(errMsg)
        return FlashResult(1, "", false)
    }

    val cmd = """
                mkdir -p '$destDir' && \
                $BUSYBOX unzip -p -o '$destZip' "META-INF/com/google/android/update-binary" > '$destDir/update-binary' 2>/dev/null && \
                cp '$destZip' '$destDir/$destZipName' 2>/dev/null || true && \
                $BUSYBOX chmod 755 '$destDir/update-binary' && \
                $BUSYBOX chown root:root '$destDir/update-binary' && \
                (cd '$destDir' && \
                    if [ -f './update-binary' ]; then \
                        AKHOME='$destDir/tmp' $BUSYBOX ash '$destDir/update-binary' 3 1 '$destDir/$destZipName'; \
                    else \
                        echo 'No installer script found' >&2; exit 1; \
                    fi)
            """.trimIndent().replace(Regex("\\s+\\\\\\s*"), " ")

    val result = flashWithIO_ak3(cmd, onStdout, onStderr)
    try {
        return FlashResult(result, result.isSuccess)
    } finally {
        try {
            runCatching {
                createRootShell(true).use { sh ->
                    sh.newJob().add("rm -rf '$destDir' '$destZip'").exec()
                }
            }
        } catch (_: Throwable) {
        }
    }
}

fun rootAvailable() = Shell.isAppGrantedRoot() == true

fun isInitBoot(): Boolean {
    return !Os.uname().release.contains("android12-")
}

/**
 * Run a ksud info command directly (no libsu shell). ShellUtils/Shell.cmd
 * go through libsu's main shell, which tries to obtain root first and can
 * block forever on a su approval that never arrives — that is how the
 * Flash screen sat on "Starting…" with an empty log (Prime, 2026-12-30).
 * Info commands need no root, so exec ksud plainly with a hard timeout.
 */
private fun runKsudInfo(args: List<String>, timeoutSeconds: Long = 5): List<String> {
    return runCatching {
        val process = ProcessBuilder(listOf(getKsuDaemonPath()) + args)
            .redirectErrorStream(true)
            .start()
        runCatching { process.outputStream.close() }
        val lines = mutableListOf<String>()
        val reader = Thread {
            runCatching { process.inputStream.bufferedReader().forEachLine { lines += it } }
        }
        reader.isDaemon = true
        reader.start()
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return@runCatching emptyList()
        }
        reader.join(1000)
        if (process.exitValue() == 0) lines else emptyList()
    }.getOrDefault(emptyList())
}

suspend fun getCurrentKmi(): String = withContext(Dispatchers.IO) {
    runKsudInfo(listOf("boot-info", "current-kmi")).firstOrNull()?.trim().orEmpty()
}

suspend fun getSupportedKmis(): List<String> = withContext(Dispatchers.IO) {
    runKsudInfo(listOf("boot-info", "supported-kmis"))
        .filter { it.isNotBlank() }.map { it.trim() }
}

fun loadSusfsGuardLkm(kmi: String? = null): Boolean {
    val args = buildString {
        append("susfs load")
        if (kmi != null) {
            require(kmi.matches(Regex("[A-Za-z0-9._-]+"))) { "Invalid KMI: $kmi" }
            append(" --kmi ")
            append(kmi)
        }
    }
    return execKsud(args, newShell = true, globalMnt = true)
}

fun unloadSusfsGuardLkm(): Boolean =
    execKsud("susfs unload", newShell = true, globalMnt = true)

suspend fun isSusfsGuardLkmLoaded(): Boolean = withContext(Dispatchers.IO) {
    createRootShell(true).newJob()
        .add("test -d /sys/module/susfs_guard_lkm")
        .exec()
        .isSuccess
}

suspend fun getSusfsAutoLoadEnabled(): Boolean = withContext(Dispatchers.IO) {
    val shell = createRootShell(true)
    val result = shell.newJob()
        .add("${getKsuDaemonPath()} susfs autoload status")
        .to(ArrayList<String>(), null)
        .exec()
    result.isSuccess && result.out.any { it.trim() == "enabled" }
}

fun setSusfsAutoLoadEnabled(enabled: Boolean, fallbackKmi: String? = null): Boolean {
    val args = if (enabled) {
        require(fallbackKmi != null && fallbackKmi.matches(Regex("[A-Za-z0-9._-]+"))) {
            "A valid KMI is required to enable SUSFS auto-load"
        }
        "susfs autoload enable --kmi $fallbackKmi"
    } else {
        "susfs autoload disable"
    }
    return execKsud(args, newShell = true, globalMnt = true)
}

suspend fun isAbDevice(): Boolean = withContext(Dispatchers.IO) {
    runKsudInfo(listOf("boot-info", "is-ab-device"))
        .firstOrNull()?.trim().toBoolean()
}

suspend fun getDefaultPartition(): String = withContext(Dispatchers.IO) {
    val fromKsud = runKsudInfo(listOf("boot-info", "default-partition"))
        .firstOrNull()?.trim().orEmpty()
    fromKsud.ifBlank {
        if (!Os.uname().release.contains("android12-")) "init_boot" else "boot"
    }
}

suspend fun getSlotSuffix(ota: Boolean): String = withContext(Dispatchers.IO) {
    val args = if (ota) {
        listOf("boot-info", "slot-suffix", "--ota")
    } else {
        listOf("boot-info", "slot-suffix")
    }
    runKsudInfo(args).firstOrNull()?.trim().orEmpty()
}

suspend fun getAvailablePartitions(): List<String> = withContext(Dispatchers.IO) {
    // No root shell here: creating one can hang on su approval before the
    // Flash screen prints a single log line (Prime, 2026-12-30).
    runKsudInfo(listOf("boot-info", "available-partitions"))
        .filter { it.isNotBlank() }.map { it.trim() }
}

/** Verify that the actual default patch partition exists in the requested slot. */
suspend fun isInstallPartitionAvailable(ota: Boolean = false): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val partition = getDefaultPartition()
        if (partition !in setOf("boot", "init_boot", "vendor_boot")) return@runCatching false
        val currentPartitions = getAvailablePartitions().toSet()
        if (partition !in currentPartitions) return@runCatching false
        val suffix = getSlotSuffix(ota)
        if (ota && suffix !in setOf("_a", "_b")) return@runCatching false
        if (suffix.isNotEmpty() && suffix !in setOf("_a", "_b")) return@runCatching false
        File("/dev/block/by-name/${partition}${suffix}").exists()
    }.getOrDefault(false)
}

fun hasMagisk(): Boolean {
    val result = ShellUtils.fastCmdResult("which magisk")
    Log.i(TAG, "has magisk: $result")
    return result
}

fun isSepolicyValid(rules: String?): Boolean {
    if (rules == null) {
        return true
    }
    val result =
        Shell.cmd("${getKsuDaemonPath()} sepolicy check ${shellQuote(rules)}").to(ArrayList(), null)
            .exec()
    return result.isSuccess
}

fun getSepolicy(pkg: String): String {
    val result =
        Shell.cmd("${getKsuDaemonPath()} profile get-sepolicy ${shellQuote(pkg)}").to(ArrayList(), null)
            .exec()
    Log.d(TAG, "get sepolicy exit code: ${result.code}")
    return result.out.joinToString("\n")
}

fun setSepolicy(pkg: String, rules: String): Boolean {
    val result = Shell.cmd("${getKsuDaemonPath()} profile set-sepolicy ${shellQuote(pkg)} ${shellQuote(rules)}")
        .to(ArrayList(), null).exec()
    Log.i(TAG, "set sepolicy result: ${result.code}")
    return result.isSuccess
}

fun listAppProfileTemplates(): List<String> {
    return Shell.cmd("${getKsuDaemonPath()} profile list-templates").to(ArrayList(), null)
        .exec().out
}

fun getAppProfileTemplate(id: String): String {
    return Shell.cmd("${getKsuDaemonPath()} profile get-template ${shellQuote(id)}")
        .to(ArrayList(), null).exec().out.joinToString("\n")
}

fun getFileName(context: Context, uri: Uri): String {
    var name = context.getString(R.string.module_unknown)
    if (uri.scheme == ContentResolver.SCHEME_CONTENT) {
        val cursor: Cursor? = context.contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                name = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
            }
        }
    } else if (uri.scheme == "file") {
        name = uri.lastPathSegment ?: context.getString(R.string.module_unknown)
    }
    return name
}

fun currentMountSystem(): String {
    val result = ShellUtils.fastCmd("${getKsuDaemonPath()} module mount").trim()
    return result.substringAfter(":").substringAfter(" ").trim()
}

fun getModuleSize(dir: File): Long {
    val result = ShellUtils.fastCmd("$BUSYBOX du -sb ${shellQuote(dir.absolutePath)} | awk '{print $1}'").trim()
    return result.toLongOrNull() ?: 0L
}

fun isSuCompatDisabled(): Boolean {
    return !Natives.isSuEnabled()
}

fun zygiskRequired(dir: File): Boolean {
    return (SuFile(dir, "zygisk").listFiles()?.size ?: 0) > 0
}

fun isZygiskImpl(dir: File): Boolean {
    return SuFile(dir, "bin/zygiskd").exists() || SuFile(dir, "bin/zygiskd64").exists()
}

fun refreshActivity(context: Context) {
    if (context is Activity) {
        context.recreate()
    }
}

fun restartActivity(context: Context) {
    val packageManager = context.packageManager
    val intent = packageManager.getLaunchIntentForPackage(context.packageName)
    intent?.addFlags(
        Intent.FLAG_ACTIVITY_NEW_TASK or
        Intent.FLAG_ACTIVITY_CLEAR_TASK or
        Intent.FLAG_ACTIVITY_CLEAR_TOP
    )
    context.startActivity(intent)
    if (context is Activity) {
        context.finish()
    }
}

fun getSuSFS(): String {
    return ShellUtils.fastCmd("${getKsuDaemonPath()} susfs support")
}

fun getSuSFSVersion(): String {
    return ShellUtils.fastCmd("${getKsuDaemonPath()} susfs version")
}

fun getSuSFSVariant(): String {
    return ShellUtils.fastCmd("${getKsuDaemonPath()} susfs variant")
}

fun getSuSFSFeatures(): String {
    return ShellUtils.fastCmd("${getKsuDaemonPath()} susfs features")
}

fun getMetaModule(): String {
    return ShellUtils.fastCmd("${getKsuDaemonPath()} module metamodule")
}

fun setAppProfileTemplate(id: String, template: String): Boolean {
    val cmd = "${getKsuDaemonPath()} profile set-template ${shellQuote(id)} ${shellQuote(template)}"
    return Shell.cmd(cmd)
        .to(ArrayList(), null).exec().isSuccess
}

fun deleteAppProfileTemplate(id: String): Boolean {
    return Shell.cmd("${getKsuDaemonPath()} profile delete-template ${shellQuote(id)}")
        .to(ArrayList(), null).exec().isSuccess
}

fun forceStopApp(packageName: String) {
    if (!SAFE_PACKAGE_NAME.matches(packageName)) {
        Log.w(TAG, "Refusing force-stop for invalid package name")
        return
    }
    val result = Shell.cmd("am force-stop ${shellQuote(packageName)}").exec()
    Log.d(TAG, "force-stop command exit code: ${result.code}")
}

fun launchApp(packageName: String) {
    if (!SAFE_PACKAGE_NAME.matches(packageName)) {
        Log.w(TAG, "Refusing launch for invalid package name")
        return
    }
    val result =
        Shell.cmd("cmd package resolve-activity --brief ${shellQuote(packageName)} | tail -n 1 | xargs cmd activity start-activity -n")
            .exec()
    Log.d(TAG, "launch command exit code: ${result.code}")
}

fun restartApp(packageName: String) {
    forceStopApp(packageName)
    launchApp(packageName)
}

fun getRiskStatus(): Boolean? {
    return runCatching {
        val out = ShellUtils
            .fastCmd("${getKsuDaemonPath()} module risk status")
            .trim()

        when {
            out.equals("Enabled", ignoreCase = true) -> true
            out.equals("Disabled", ignoreCase = true) -> false
            else -> null
        }
    }.getOrNull()
}

fun setRisk(enabled: Boolean): Boolean {
    return runCatching {
        val command = if (enabled) "enable" else "disable"

        ShellUtils.fastCmdResult(
            "${getKsuDaemonPath()} module risk $command"
        )
    }.getOrDefault(false)
}

fun nonRootShell(command: String): Boolean {
    val process = ProcessBuilder("sh", "-c", command)
        .redirectErrorStream(true)
        .start()
    process.inputStream.bufferedReader().readText()
    return process.waitFor() == 0
}
