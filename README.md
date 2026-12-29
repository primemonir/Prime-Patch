# Prime Patch

Prime Patch is an Android manager derived from [KernelSU-Next](https://github.com/KernelSU-Next/KernelSU-Next), itself derived from [KernelSU](https://github.com/tiann/KernelSU). It is not a universal rooting tool: operation depends on a compatible kernel/userspace installation and a manager APK trusted by that installation.

**Application release:** `1.0.0`

## Source and build

Open `manager/` in Android Studio or use the command line. The project currently configures JDK 21, Android SDK / Build Tools 36, and the NDK version declared in `manager/gradle/libs.versions.toml`. The Gradle wrapper uses Gradle 9.2.0 and downloads it if it is not already cached.

For a manager-only build, from `manager/`:

```bash
bash ./gradlew :app:assembleDebug
# or
bash ./gradlew :app:assembleRelease
```

For a build that refreshes the Rust userspace daemon first, from the repository root:

```bash
bash ./build.sh
```

The latter requires a Linux x86-64 Android NDK, Rust, and `cross`, with network/dependency access as required by Cargo and Gradle. It builds the `aarch64-linux-android` `ksud` binary and stages it at `manager/app/src/main/jniLibs/arm64-v8a/libksud.so`, then invokes the release build. It does **not** install an APK on a connected device. The manager's configured native ABI filters include `arm64-v8a`, `x86_64`, and `riscv64`; the root script only rebuilds the arm64 `ksud` payload.

Release signing is optional and must use your own keystore. Keep signing credentials outside the source archive and repository. The Android Gradle plugin reads the `KEYSTORE_FILE`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` properties through the configured signing plugin.

## Kernel / manager trust relationship

The kernel only recognizes a manager whose signing-certificate size and SHA-256 match the values configured in `kernel/Kbuild` (`KSU_NEXT_MANAGER_SIZE` / `KSU_NEXT_MANAGER_HASH`). A Prime Patch APK signed with a different key is not automatically trusted by an existing KernelSU-Next kernel. Build or configure the kernel with the intended manager certificate using the upstream project's documented process. Do not weaken this check as a workaround.

## What this source contains

- Prime Patch branding and Compose UI changes layered onto the KernelSU-Next manager.
- Kernel-side code, Rust `ksud` userspace, module handling, boot-image patching code, and installation tooling inherited/adapted from the upstream architecture.
- The manager's existing root-status, superuser-permission, module, and install flows, subject to the installed kernel/userspace capabilities.

A source file or UI flow is not proof of device compatibility. Boot image installation and kernel builds are device-specific and must be validated against the target device and its recovery path.

## Release verification

See `docs/PRIME_PATCH_1.0.0_ENGINEERING_REPORT.md` for the source audit, changes, verification results, and known limitations. Run `python3 scripts/verify-source.py` from the repository root for offline source-integrity checks. These checks do not replace Kotlin compilation, Android lint, APK generation, or device testing. A full Gradle build requires the Gradle distribution and Android dependencies to be available.

## Prime Patch branding assets

The app's adaptive launcher icon uses a custom Prime Patch shield/PP mark with violet and electric-cyan accents. Editable and presentation assets are maintained in `assets/branding/`: `primepatch-mark.svg` (source), `primepatch-mark.png` (high-resolution transparent mark), and `primepatch-icon-preview.png` (dark app-icon preview). Android launcher resources are in `manager/app/src/main/res/drawable/` and `mipmap-anydpi/`.
