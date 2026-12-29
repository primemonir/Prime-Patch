package com.rifsxd.ksunext.ui.prime

import android.app.KeyguardManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build
import android.provider.Settings
import com.rifsxd.ksunext.Natives
import java.util.concurrent.TimeUnit

enum class CheckLevel { GOOD, WARN, INFO }

data class SecurityCheck(
    val title: String,
    val detail: String,
    val level: CheckLevel
)

data class SecurityReport(
    val score: Int,
    val checks: List<SecurityCheck>
) {
    val passed: Int get() = checks.count { it.level == CheckLevel.GOOD }
    val scored: Int get() = checks.count { it.level != CheckLevel.INFO }
}

/** Device security checks that need no root. Call from a background thread. */
object PrimeSecurity {

    /** Read a system property without allowing a stuck child process to hang diagnostics. */
    private fun readProp(key: String): String {
        var process: Process? = null
        return try {
            process = Runtime.getRuntime().exec(arrayOf("getprop", key))
            if (!process.waitFor(1500, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly()
                ""
            } else {
                process.inputStream.bufferedReader().use { it.readText() }.trim()
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            ""
        } catch (_: Exception) {
            ""
        } finally {
            process?.destroy()
        }
    }

    private fun readGlobalSetting(context: Context, key: String): Boolean? = try {
        Settings.Global.getInt(context.contentResolver, key, 0) == 1
    } catch (_: Exception) {
        null
    }

    /**
     * A high score based on only one or two readable signals can be misleading.
     * Require a minimum number of scored checks before assigning a broad grade.
     */
    fun gradeFor(report: SecurityReport): String {
        if (report.scored < 4) return "Limited data"
        return when {
            report.score >= 85 -> "Excellent"
            report.score >= 65 -> "Good"
            report.score >= 40 -> "Fair"
            else -> "At risk"
        }
    }

    fun evaluate(context: Context, engineDetected: Boolean): SecurityReport {
        val checks = mutableListOf<SecurityCheck>()
        var score = 100

        // 1. Screen lock
        val keyguard = try {
            context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        } catch (_: Exception) {
            null
        }
        val hasLock = try { keyguard?.isDeviceSecure } catch (_: Exception) { null }
        if (hasLock == false) score -= 20
        checks += SecurityCheck(
            "Screen lock",
            when (hasLock) {
                true -> "A PIN, pattern or password protects this device."
                false -> "No secure screen lock is set. Anyone holding the phone can open it."
                null -> "Screen-lock status is unavailable on this device."
            },
            when (hasLock) {
                true -> CheckLevel.GOOD
                false -> CheckLevel.WARN
                null -> CheckLevel.INFO
            }
        )

        // 2. Storage encryption
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
        val enc = try { dpm?.storageEncryptionStatus } catch (_: Exception) { null }
        val encrypted = enc == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE ||
                enc == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_DEFAULT_KEY ||
                enc == DevicePolicyManager.ENCRYPTION_STATUS_ACTIVE_PER_USER
        val encryptionKnown = enc != null && enc != DevicePolicyManager.ENCRYPTION_STATUS_UNSUPPORTED
        if (encryptionKnown && !encrypted) score -= 15
        checks += SecurityCheck(
            "Storage encryption",
            when {
                encrypted -> "Android reports storage encryption as active."
                encryptionKnown -> "Android reports storage encryption as inactive."
                else -> "Encryption status is not exposed reliably on this device."
            },
            when {
                encrypted -> CheckLevel.GOOD
                encryptionKnown -> CheckLevel.WARN
                else -> CheckLevel.INFO
            }
        )

        // 3. Security patch age
        val patch = Build.VERSION.SECURITY_PATCH
        val days = try {
            java.time.temporal.ChronoUnit.DAYS.between(
                java.time.LocalDate.parse(patch),
                java.time.LocalDate.now()
            )
        } catch (_: Throwable) {
            -1L
        }
        when {
            days < 0 -> checks += SecurityCheck("Security patch", "Patch level: $patch", CheckLevel.INFO)
            days <= 120 -> checks += SecurityCheck(
                "Security patch",
                "Up to date ($patch, $days days old).",
                CheckLevel.GOOD
            )
            else -> {
                score -= 15
                checks += SecurityCheck(
                    "Security patch",
                    "Patch level $patch is $days days old. Install system updates when available.",
                    CheckLevel.WARN
                )
            }
        }

        // 4. USB debugging
        val adb = readGlobalSetting(context, Settings.Global.ADB_ENABLED)
        if (adb == true) score -= 10
        checks += SecurityCheck(
            "USB debugging",
            when (adb) {
                true -> "USB debugging is on. Turn it off when you are not using it."
                false -> "USB debugging is off."
                null -> "USB debugging status is unavailable."
            },
            when (adb) {
                true -> CheckLevel.WARN
                false -> CheckLevel.GOOD
                null -> CheckLevel.INFO
            }
        )

        // 5. Developer options (informational)
        val dev = readGlobalSetting(context, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED)
        checks += SecurityCheck(
            "Developer options",
            when (dev) {
                true -> "Developer options are enabled."
                false -> "Developer options are disabled."
                null -> "Developer-options status is unavailable."
            },
            CheckLevel.INFO
        )

        // 6. Verified boot / bootloader
        val vb = readProp("ro.boot.verifiedbootstate")
        when (vb) {
            "green" -> checks += SecurityCheck(
                "Verified boot",
                "Boot chain verified, bootloader locked.",
                CheckLevel.GOOD
            )
            "orange" -> {
                score -= 20
                checks += SecurityCheck(
                    "Verified boot",
                    "Bootloader is unlocked. The system image is not verified.",
                    CheckLevel.WARN
                )
            }
            "yellow", "red" -> {
                score -= 10
                checks += SecurityCheck(
                    "Verified boot",
                    "Verified boot state: $vb.",
                    CheckLevel.WARN
                )
            }
            else -> checks += SecurityCheck(
                "Verified boot",
                "Your device does not report its boot state.",
                CheckLevel.INFO
            )
        }

        // 7. SELinux
        val selinux = try {
            java.io.File("/sys/fs/selinux/enforce").readText().trim()
        } catch (_: Throwable) {
            ""
        }
        when (selinux) {
            "1" -> checks += SecurityCheck("SELinux", "Enforcing.", CheckLevel.GOOD)
            "0" -> {
                score -= 15
                checks += SecurityCheck(
                    "SELinux",
                    "Permissive. Security policy is not enforced.",
                    CheckLevel.WARN
                )
            }
            else -> checks += SecurityCheck(
                "SELinux",
                "Status is hidden from apps by the system.",
                CheckLevel.INFO
            )
        }

        // 8. Root engine. A manager JNI flag alone does not prove root operations work.
        val rootOperational = try {
            engineDetected && Natives.isFullFeatured()
        } catch (_: Exception) {
            false
        }
        checks += SecurityCheck(
            "Prime Patch engine",
            when {
                !engineDetected -> "No compatible KernelSU Next manager/kernel pair was detected."
                rootOperational -> "Manager, kernel API compatibility, and root-shell availability were verified."
                else -> "Manager detected, but root operation or manager/kernel API compatibility could not be verified."
            },
            // Root availability is operational metadata, not a security-score pass/fail item.
            CheckLevel.INFO
        )

        return SecurityReport(score.coerceIn(0, 100), checks)
    }
}
