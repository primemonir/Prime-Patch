# Prime Patch 1.0.0 — Engineering Audit and Verification Report

Date: 2026-10-24  
Scope: supplied `PrimePatch-v4.0.0-complete-source.zip` and `KernelSU-Next-dev.zip`.

## Executive summary

Both supplied ZIP archives passed Python's ZIP CRC/integrity check. The Prime Patch archive is a derivative of the same KernelSU-Next architecture represented by the reference archive, not a separate manager that needs the entire upstream tree copied into it. The existing project already contains Android manager code, kernel code, Rust `ksud` userspace, module tooling, and boot-image patching code. The release changes therefore preserve that structure and focus on release identity, safer build orchestration, support-link correction, and build/compatibility documentation.

A full Android build was attempted but could not get past Gradle wrapper bootstrap because this environment cannot resolve `services.gradle.org`. No APK was produced, and no Android device or emulator runtime tests were performed.

## Source inventory and architecture map

### Prime Patch archive

- `manager/`: Android manager project; Gradle Kotlin DSL, version catalog, wrapper, app module, Compose UI, manifest, resources, and native CMake integration.
- `manager/app/src/main/java/com/rifsxd/ksunext/`: manager implementation. `KernelSUApplication.kt` configures libsu shell integration, image loading, HTTP client, and application-scoped view-model ownership. `ui/viewmodel/SuperUserViewModel.kt` and `ModuleViewModel.kt` back app and module state. `ui/util/KsuCli.kt` contains CLI/root operations used by the manager. `ui/screen/Install.kt` and related installation screens implement existing install flows.
- `manager/app/src/main/jniLibs/arm64-v8a/libksud.so`: an included arm64 userspace payload (5,518,544 bytes in the supplied archive). The root build script can rebuild and replace it.
- `userspace/ksud/`: Rust userspace source. `src/boot_patch.rs` uses the `android-bootimg` parser/patcher and contains boot image version and partition selection logic. `src/lkm_image.rs` contains additional LKM image handling.
- `kernel/`: kernel-side implementation, UAPI, manager APK signature checks, hooks, module and permission logic, and build configuration. `kernel/Kbuild` defines the manager certificate size/hash used by the kernel to recognize a manager.
- `scripts/`, `website/`, `docs/`, `build.sh`, `justfile`: install/update scripts, upstream documentation, web documentation, and build workflows.
- `LICENSE`, `NOTICE.md`, and `kernel/LICENSE`: license/attribution material retained in the final source.

### Upstream reference archive

The supplied `KernelSU-Next-dev.zip` has the same major project boundaries: `manager/`, `kernel/`, `userspace/ksud/`, `scripts/`, and documentation. The manager module is also `manager/app` and uses the `com.rifsxd.ksunext` Kotlin namespace. This confirms that Prime Patch already carries a direct derivative of the upstream manager/kernel/userspace architecture. Blindly copying the upstream repository over Prime Patch would overwrite branding and project-specific work and was not done.

### Integration relationship

- Presentation and app state: Prime Patch Compose manager in `manager/app`.
- Manager-to-root interface: existing KernelSU-Next manager code, libsu shell support, and the `ksud` command path in `ui/util/KsuCli.kt`.
- Root implementation: kernel source and UAPI in `kernel/`.
- Userspace: Rust `userspace/ksud/`; boot-image parsing/patching is in `boot_patch.rs` and LKM image operations in `lkm_image.rs`.
- Device-specific installation: kernel build configuration, image/partition layout, bootloader state, and installation tooling. These are not made universal by changing the Android manager.
- Manager trust: `kernel/Kbuild` defaults `KSU_NEXT_MANAGER_SIZE` and `KSU_NEXT_MANAGER_HASH` to the upstream values. A Prime Patch APK signed with another certificate will not automatically be trusted. Kernel certificate configuration and manager signing must match; weakening signature checks is not an acceptable workaround.

## Implemented in this release

1. `manager/build.gradle.kts`: manager `versionName` is now deterministic `1.0.0` for ZIP builds. `versionCode` is fixed at `120002`, above the previous ZIP fallback `120001`, instead of depending on Git metadata. Note: a privately built prior APK made from a Git checkout may have a higher commit-derived version code; that exact historical value cannot be inferred from the supplied source ZIP.
2. `build.sh`: added strict shell failure handling, explicit NDK and `cross` prerequisites, a clear missing-sysroot error, deterministic `ksud` staging, and removed the automatic `adb install` side effect. The script builds the arm64 Rust payload and delegates to `manager/setup.sh` for the release build.
3. `manager/app/src/main/res/values*/strings.xml`: normalized the Telegram support URL to the user-supplied `https://t.me/Primemonir2` across localized resources and corrected the default locale's GitHub issue action to match its label (the upstream issue tracker already used by other locales).
4. `README.md`: clarified build prerequisites, release commands, manager/kernel certificate coupling, ABI limitations of the root build script, and device-specific caveats.
5. `manager/app/src/main/java/com/rifsxd/ksunext/ui/component/AboutCard.kt`: added the actual BuildConfig version and the supplied email and Telegram contact actions to the About card.
6. `CHANGELOG.md`: added the release change summary.
7. `manager/app/src/main/java/com/rifsxd/ksunext/ui/prime/PrimeSecurity.kt`: corrected the engine status check so a manager-detection flag alone is not reported as operational; the status now also verifies manager/kernel API compatibility and root-shell availability. System-property subprocess execution has a bounded wait, and unavailable encryption status is reported as informational rather than automatically scored as a failure.
8. `manager/app/src/main/java/com/rifsxd/ksunext/ui/prime/PrimeHero.kt` and `PrimeKit.kt`: clarified loading text and made entrance/ring animations respect Android's animator setting.
9. `scripts/verify-source.py`: added repeatable offline checks for required source files, release metadata, XML well-formedness, localized Telegram links, absence of Firebase dependencies, key root-status invariants, and shell syntax.

## Baseline build attempt

Command run:

```bash
cd /mnt/data/primepatch_work/PrimePatch/manager
bash ./gradlew :app:assembleDebug --no-daemon
```

Result: **blocked before Gradle configuration/build**. The wrapper attempted to download Gradle 9.2.0 from `https://services.gradle.org/distributions/gradle-9.2.0-bin.zip` and failed with `java.net.UnknownHostException: services.gradle.org`. This is an environment/network bootstrap failure, not evidence that source compilation passes or fails. No Gradle distribution was present in the local wrapper cache at the time of the attempt.

## Verification performed

- Both source archives: ZIP integrity check passed (`ZipFile.testzip()` returned no corrupt member).
- Parsed all 43 Android resource XML files with Python's XML parser: 43 passed, 0 errors. (The earlier audit also counted one additional non-resource XML file in its broader 44-file scan.) Verified the Telegram URL in all 24 relevant localized/default `strings.xml` resources.
- Shell syntax validation: `bash -n build.sh manager/setup.sh` passed; the new `python3 scripts/verify-source.py` offline verification script passed all checks.
- Security Center source review: manager detection is no longer treated as proof of operational root; `Natives.isFullFeatured()` is checked from the existing background IO context. The property subprocess is bounded to 1.5 seconds.
- Static source checks: confirmed app-facing version string, deterministic version code, project package ID, supplied support URL in all localized resource files, About contact actions, retained license files, and no Firebase dependency was introduced.
- Android compilation, resource linking through AGP, lint, APK inspection, emulator tests, and device-level root operations: **not run successfully / not available** because Gradle bootstrap was blocked and no device test environment was supplied.

## Feature truth and compatibility boundaries

The source contains actual upstream-derived superuser permission, module, CLI, and boot-image patching implementations; these are not newly invented by this release. Their runtime success depends on the installed kernel/userspace pairing and device. A source-level boot patcher is not proof that every input image or device is supported. The manager's direct-install/flash paths require correct device state, partition selection, compatible kernel configuration, correct signing/trust configuration, and a recovery path.

The supplied manager project configures native ABI filters for `arm64-v8a`, `x86_64`, and `riscv64`, but `build.sh` rebuilds only the arm64 `ksud` payload. Do not infer equal userspace support across all configured ABIs from the Gradle ABI list alone.

## Security and licensing notes

- GPL license files and `NOTICE.md` are retained.
- No Firebase or telemetry dependency was added.
- No private signing keys or credentials were added.
- Kernel manager-signature validation remains intact.
- No anti-cheat, banking-security, or third-party integrity bypass was added.
- `build.sh` no longer installs an APK automatically on a connected device.

## Follow-up work completed after the initial audit

- Corrected Security Center wording and root-operational classification to avoid treating a manager flag alone as proof of working root.
- Bounded the `getprop` child process wait and handled unavailable storage-encryption, screen-lock, and debugging status as unknown/informational rather than definite failures or disabled states.
- Added reduced-motion handling for Prime Patch's entrance and score-ring animations.
- Added `scripts/verify-source.py` and ran it successfully. It checks source/release invariants offline; it is not a substitute for Android compilation or runtime tests.

## Remaining blockers / recommended next steps

1. Run `bash ./gradlew :app:assembleDebug --no-daemon` and `bash ./gradlew :app:assembleRelease --no-daemon` in an environment with Gradle distribution and Maven repository access.
2. If building the Rust daemon from source, install the documented Rust toolchain, `cross`, Android NDK, and native build prerequisites; verify the staged `libksud.so` matches the intended kernel/userspace revision.
3. Build the kernel with the intended Prime Patch manager certificate size/hash and the appropriate device kernel configuration; retain the original boot image and a tested recovery method.
4. Test app startup, root-state reporting, grant/revoke, module operations, image import/patch output, install behavior, and failure paths on a non-critical test device before distributing a release APK.

## Additional security and reliability pass

A further source-level pass hardened root-command argument handling and file imports:

- Added a POSIX shell-quoting helper and applied it to dynamic module IDs, KMI values, profile template IDs/content, SELinux policy arguments, package names, and relevant file paths.
- Added validation for module IDs, KMI values, feature names, and package names before they reach root shell commands.
- Module actions now refuse malformed module IDs instead of interpolating them into a privileged command.
- Module ZIP and boot/LKM image imports now fail with an explicit error if the content URI cannot be opened or yields an empty file; temporary module and image files are cleaned up after use.
- Removed content URIs and full SELinux policy/module command output from routine logs; log command status instead of potentially sensitive payloads.
- Security Center now reports `Limited data` instead of a broad positive grade when fewer than four scored checks are measurable.
- Reduced-motion handling now avoids the score-ring rotation animation and snaps quick-action press feedback when Android animations are disabled.
- The system-property probe restores the thread interrupt flag when its wait is interrupted.

These changes have offline source-verification coverage. They have not yet been validated by a full Android Gradle build or device-level root operations because Gradle distribution bootstrap is blocked by network DNS failure in this environment.
- Direct and inactive-slot install choices are now shown only when the manager/kernel pair is full-featured and the selected default partition is present in the relevant slot. The flash dispatcher repeats this check immediately before invoking the privileged operation, so stale UI state cannot bypass the guard.
- Flash operation callbacks now publish output through a channel consumed by the main coroutine. Compose state and the in-memory log are no longer mutated directly from the IO/root-shell callback thread; unexpected operation exceptions are converted into an explicit failed result.
- Hardened `WebUIActivity`, which hosts module-provided UI alongside a privileged JavaScript bridge: module IDs are validated before constructing the module webroot; file/content access and mixed content are disabled; only the `https://mui.kernelsu.org` asset-loader origin is served; missing local assets and non-local subresources are blocked instead of falling through to network; external HTTP(S) navigations are handed to the external browser. This may affect modules that depend on remote CDN assets; such content must be packaged locally to retain the privileged bridge boundary.

## Final follow-up validation status

- `python3 scripts/verify-source.py`: passed all declared offline checks after the additional hardening changes.
- `python3 -m py_compile scripts/verify-source.py`: passed.
- `bash -n build.sh manager/setup.sh`: passed.
- An ad hoc Kotlin/JVM harness compiled the actual `PrimeSecurity.kt` against minimal Android API stubs and passed four grade-classification cases (limited-data, excellent, good, at-risk). This is a focused unit-style check, not an Android build.
- A Kotlin compiler parse pass over changed Kotlin sources emitted no parser/syntax diagnostics, but compilation exited nonzero because Android/Compose/third-party classpaths are not available; it is not counted as a successful compile.
- A second `:app:assembleDebug` attempt remains blocked before Gradle configuration by `java.net.UnknownHostException: services.gradle.org` while downloading Gradle 9.2.0.
- The environment has no configured Android SDK (`ANDROID_HOME` and `ANDROID_SDK_ROOT` unset), no `adb`, and no Rust `cargo`/`rustc` toolchain in `PATH`. Therefore no APK, native rebuild, emulator test, or device-level root/flash test was produced.
- A focused POSIX shell-quoting round-trip harness passed five values, including whitespace, an embedded single quote, a shell-injection-shaped string, and a newline. The injection-shaped value was passed as one argument and did not create its marker file.


## Visual polish pass (2026-10-24)

- Added an original Prime Patch shield/PP mark as editable SVG, transparent PNG, and icon preview under `assets/branding/`.
- Updated adaptive launcher foreground and monochrome resources and regenerated density-specific legacy launcher PNGs.
- Reused the launcher mark in the About dialog and expanded its feature notes to clarify the KernelSU Next foundation.
- The About header suppresses visible logo movement when Android animator settings are disabled.
- Added offline verification assertions for the shared brand assets.

The logo is a source-authored vector design; it is not a claim of official upstream KernelSU Next branding. Visual inspection of the generated icon preview was performed. This pass does not change the status of the unavailable Gradle distribution, full Android build, or device-level verification.

## Final visual identity refinement (2026-10-24)

The former shield/single-P treatment was replaced with a more distinctive dual angular PP emblem. The mark combines a violet-to-cyan precision orbit, chrome-highlighted diagonal energy cut, and crown-like prime signal. Updated assets include the editable SVG master, 1024px transparent PNG, 512px icon preview, density-specific legacy launcher PNGs, adaptive foreground/monochrome vectors, and a concise brand guide. This is Prime Patch-specific artwork and is not presented as official KernelSU Next branding. The app icon artwork is a design change only; it does not change kernel compatibility, signing trust, boot-image support, or device-level verification status.

## Final packaging audit — 2026-10-24

A final security-oriented review found that `manager/app/src/main/res/xml/filepaths.xml` granted the `FileProvider` a broad `<root-path path="." />` mapping. The only verified use of this provider shares bug-report archives generated under the application's `cacheDir`, so the root mapping was unnecessary. It has been removed and replaced with a cache-only mapping. The provider remains non-exported and shares content via temporary URI grants. `scripts/verify-source.py` now asserts this boundary and checks that the privileged module WebView activity remains non-exported. Offline verification, XML parsing, Python syntax validation, and shell syntax validation pass after this change.

This remains a source-level audit result, not a substitute for Android Gradle compilation, APK inspection, or device testing.
