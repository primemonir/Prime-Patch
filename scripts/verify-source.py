#!/usr/bin/env python3
"""Offline source-integrity checks for Prime Patch releases.

This checks repository invariants only. It does not replace Gradle compilation,
Android lint, native builds, or device-level validation.
"""
from __future__ import annotations

import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
errors: list[str] = []
passed: list[str] = []


def check(condition: bool, message: str) -> None:
    (passed if condition else errors).append(message)


required = [
    "LICENSE",
    "NOTICE.md",
    "kernel/LICENSE",
    "build.sh",
    "manager/gradlew",
    "manager/gradle/wrapper/gradle-wrapper.jar",
    "manager/gradle/wrapper/gradle-wrapper.properties",
    "manager/app/build.gradle.kts",
    "manager/app/src/main/AndroidManifest.xml",
    "manager/app/src/main/java/com/rifsxd/ksunext/Natives.kt",
    "manager/app/src/main/java/com/rifsxd/ksunext/ui/prime/PrimeSecurity.kt",
    "userspace/ksud/Cargo.toml",
    "docs/PRIME_PATCH_1.0.0_ENGINEERING_REPORT.md",
]
check(all((ROOT / item).is_file() for item in required), "required source/build/license files exist")

build_gradle = (ROOT / "manager/build.gradle.kts").read_text(encoding="utf-8")
check(bool(re.search(r'fun\s+getVersionName\(\)\s*:\s*String\s*=\s*"1\.0\.0"', build_gradle)),
      "application version name is 1.0.0")
check(bool(re.search(r'fun\s+getVersionCode\(\)\s*:\s*Int\s*=\s*120002', build_gradle)),
      "application version code is fixed at 120002")

launcher = (ROOT / "manager/app/src/main/res/mipmap-anydpi/ic_launcher.xml").read_text(encoding="utf-8")
check("@drawable/prime_patch_launcher_foreground" in launcher and "@drawable/prime_patch_monochrome" in launcher,
      "adaptive launcher icon uses the custom Prime Patch mark and monochrome variant")
check((ROOT / "manager/app/src/main/res/drawable/prime_patch_launcher_foreground.xml").is_file()
      and (ROOT / "manager/app/src/main/res/drawable/prime_patch_monochrome.xml").is_file(),
      "custom launcher foreground and monochrome vector assets exist")
branding = ROOT / "assets/branding"
check(all((branding / name).is_file() for name in ("primepatch-mark.svg", "primepatch-mark.png", "primepatch-icon-preview.png", "BRAND_GUIDE.md")),
      "editable logo source, high-resolution mark, icon preview, and brand guide are packaged")
try:
    import struct
    png = (branding / "primepatch-mark.png").read_bytes()
    preview = (branding / "primepatch-icon-preview.png").read_bytes()
    mark_size = struct.unpack(">II", png[16:24])
    preview_size = struct.unpack(">II", preview[16:24])
    check(png.startswith(b"\x89PNG\r\n\x1a\n") and mark_size == (1024, 1024),
          "master logo PNG is a valid 1024x1024 raster asset")
    check(preview.startswith(b"\x89PNG\r\n\x1a\n") and preview_size == (512, 512),
          "launcher preview PNG is a valid 512x512 raster asset")
except (OSError, struct.error):
    check(False, "branding PNG assets can be inspected")
check("dual angular PP monogram" in (branding / "BRAND_GUIDE.md").read_text(encoding="utf-8"),
      "brand guide documents the new emblem and design tokens")
about = (ROOT / "manager/app/src/main/java/com/rifsxd/ksunext/ui/component/AboutCard.kt").read_text(encoding="utf-8")
check("R.drawable.prime_patch_launcher_foreground" in about and "ValueAnimator.areAnimatorsEnabled()" in about,
      "About uses the shared brand mark and honors Android animation preference")

resource_files = list((ROOT / "manager/app/src/main/res").rglob("*.xml"))
xml_errors: list[str] = []
for file in resource_files:
    try:
        ET.parse(file)
    except (ET.ParseError, OSError) as exc:
        xml_errors.append(f"{file.relative_to(ROOT)}: {exc}")
check(not xml_errors, f"resource XML parses ({len(resource_files)} files; {len(xml_errors)} errors)")

strings_files = list((ROOT / "manager/app/src/main/res").glob("values*/strings.xml"))
telegram_files = []
telegram_bad = []
for file in strings_files:
    content = file.read_text(encoding="utf-8")
    if "t.me/" in content or "telegram" in content.lower():
        telegram_files.append(file)
        if "https://t.me/Primemonir2" not in content:
            telegram_bad.append(str(file.relative_to(ROOT)))
check(not telegram_bad, f"Telegram support link normalized ({len(telegram_files)} relevant string files)")

manager_gradle = (ROOT / "manager/app/build.gradle.kts").read_text(encoding="utf-8").lower()
version_catalog = (ROOT / "manager/gradle/libs.versions.toml").read_text(encoding="utf-8").lower()
check("firebase" not in manager_gradle and "firebase" not in version_catalog,
      "no Firebase dependency declared in app build or version catalog")

# FileProvider must expose only app-owned cache files used for diagnostic sharing.
file_paths = ET.parse(ROOT / "manager/app/src/main/res/xml/filepaths.xml").getroot()
check(file_paths.find("root-path") is None and file_paths.find("cache-path") is not None,
      "FileProvider is restricted to app cache instead of exposing filesystem root")
manifest = ET.parse(ROOT / "manager/app/src/main/AndroidManifest.xml").getroot()
android_ns = "{http://schemas.android.com/apk/res/android}"
webui = manifest.find(".//activity[@android:name='.ui.webui.WebUIActivity']", {"android": "http://schemas.android.com/apk/res/android"})
provider = manifest.find(".//provider[@android:name='androidx.core.content.FileProvider']", {"android": "http://schemas.android.com/apk/res/android"})
check(webui is not None and webui.get(android_ns + "exported") == "false",
      "privileged module WebView activity is not exported")
check(provider is not None and provider.get(android_ns + "exported") == "false" and provider.get(android_ns + "grantUriPermissions") == "true",
      "diagnostic FileProvider is non-exported and uses temporary URI grants")

security = (ROOT / "manager/app/src/main/java/com/rifsxd/ksunext/ui/prime/PrimeSecurity.kt").read_text(encoding="utf-8")
check("Natives.isFullFeatured()" in security,
      "security center verifies manager/kernel API and root-shell availability")
check("waitFor(1500, TimeUnit.MILLISECONDS)" in security,
      "system-property subprocess has a bounded wait")
check("CheckLevel.INFO" in security and "Encryption status is not exposed reliably" in security,
      "unknown encryption status is represented as informational, not automatically failed")
check("Screen-lock status is unavailable" in security and "USB debugging status is unavailable" in security,
      "unavailable screen-lock/debugging signals are not falsely reported as disabled")
check("if (report.scored < 4) return \"Limited data\"" in security,
      "security grade avoids overconfident labels when too few checks are measurable")
prime_kit = (ROOT / "manager/app/src/main/java/com/rifsxd/ksunext/ui/prime/PrimeKit.kt").read_text(encoding="utf-8")
quick_actions = (ROOT / "manager/app/src/main/java/com/rifsxd/ksunext/ui/prime/PrimeQuickActions.kt").read_text(encoding="utf-8")
check("if (animationsEnabled)" in prime_kit and "else {\n        0f\n    }" in prime_kit,
      "score-ring rotation is omitted when Android animations are disabled")
check("ValueAnimator.areAnimatorsEnabled()" in quick_actions and "snap()" in quick_actions,
      "quick-action press animation respects Android reduced-motion settings")
ksu_cli = (ROOT / "manager/app/src/main/java/com/rifsxd/ksunext/ui/util/KsuCli.kt").read_text(encoding="utf-8")
check("private fun shellQuote(value: String)" in ksu_cli and "value.replace(\"'\", \"'\\\\''\")" in ksu_cli,
      "root command arguments use POSIX shell quoting for dynamic values")
check("if (!SAFE_MODULE_ID.matches(moduleId))" in ksu_cli and "Invalid module ID" in ksu_cli,
      "module actions reject unsafe module identifiers before invoking root")
check("if (lkm is LkmSelection.KmiString && !SAFE_KMI.matches(lkm.value))" in ksu_cli,
      "KMI values are validated before constructing the boot-patch command")
check("copyUriToCache(uri, file)" in ksu_cli and "The selected file could not be opened" in ksu_cli and "destination.length() <= 0L" in ksu_cli,
      "boot and module file imports reject unreadable or empty URI content")
check("profile set-template ${shellQuote(id)} ${shellQuote(template)}" in ksu_cli and "profile delete-template ${shellQuote(id)}" in ksu_cli,
      "profile template identifiers and payloads are shell-quoted")
check("SAFE_PACKAGE_NAME.matches(packageName)" in ksu_cli and "SAFE_FEATURE.matches(feature)" in ksu_cli,
      "package names and feature keys are validated before shell invocation")
check("finally {\n        bootFile?.delete()\n        lkmFile?.delete()\n    }" in ksu_cli,
      "temporary boot and LKM files are cleaned up even if patch invocation throws")
check("suspend fun isInstallPartitionAvailable(ota: Boolean = false)" in ksu_cli and "partition !in currentPartitions" in ksu_cli and "[ -e /dev/block/by-name/${partition}${suffix} ]" in ksu_cli,
      "direct-install capability checks the detected partition in the requested slot")
install_screen = (ROOT / "manager/app/src/main/java/com/rifsxd/ksunext/ui/screen/Install.kt").read_text(encoding="utf-8")
check("Natives.isFullFeatured() && isInstallPartitionAvailable(ota = false)" in install_screen and "Natives.isFullFeatured() && isAbDevice() && isInstallPartitionAvailable(ota = true)" in install_screen,
      "direct and inactive-slot installation choices are gated by engine and partition checks")
flash_screen = (ROOT / "manager/app/src/main/java/com/rifsxd/ksunext/ui/screen/Flash.kt").read_text(encoding="utf-8")
check("suspend fun flashIt(" in flash_screen and "Direct installation is unavailable" in flash_screen and "!Natives.isFullFeatured() || !isInstallPartitionAvailable(ota = flashIt.ota)" in flash_screen,
      "direct/inactive-slot installs revalidate root and target partition immediately before execution")
check("Channel<Pair<Boolean, String>>" in flash_screen and "Consume output on the main coroutine" in flash_screen,
      "flash output is marshalled to the main coroutine before Compose state changes")
webview = (ROOT / "manager/app/src/main/java/com/rifsxd/ksunext/ui/webui/WebUIActivity.kt").read_text(encoding="utf-8")
check("private fun isTrustedWebUiOrigin" in webview and "blockedWebResponse(403, \"Blocked\")" in webview and "blockedWebResponse(404, \"Not Found\")" in webview,
      "privileged module WebView blocks non-local origins and missing local resources instead of network fallback")
check("settings.allowContentAccess = false" in webview and "WebSettings.MIXED_CONTENT_NEVER_ALLOW" in webview and "settings.allowFileAccess = false" in webview,
      "privileged WebView disables content/file access and mixed content")
check("it.matches(Regex(\"^[A-Za-z][A-Za-z0-9._-]*$\"))" in webview and "External links leave the privileged WebView" in webview,
      "module WebView validates module path IDs and routes external navigation outside the privileged context")

if shutil_which := __import__("shutil").which("bash"):
    scripts = [ROOT / "build.sh", ROOT / "manager/setup.sh"]
    result = subprocess.run([shutil_which, "-n", *map(str, scripts)], capture_output=True, text=True)
    check(result.returncode == 0, "build shell scripts pass bash -n")
else:
    check(False, "bash is available for shell syntax validation")

if errors:
    print("FAIL: offline source verification")
    for item in errors:
        print(f"  - {item}")
    for item in passed:
        print(f"  PASS: {item}")
    sys.exit(1)

print("PASS: offline source verification")
for item in passed:
    print(f"  PASS: {item}")
print("NOTE: this does not verify Kotlin compilation, Gradle resource processing, APK generation, or device behavior.")
