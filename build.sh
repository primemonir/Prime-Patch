#!/usr/bin/env bash
set -euo pipefail

# Build the Rust userspace daemon, stage it for the Android manager, then build
# the release APK. This script does not install anything on a connected device.
: "${ANDROID_NDK_HOME:=${ANDROID_NDK_ROOT:-}}"
if [[ -z "${ANDROID_NDK_HOME}" || ! -d "${ANDROID_NDK_HOME}" ]]; then
    echo "ERROR: Set ANDROID_NDK_HOME (or ANDROID_NDK_ROOT) to an installed Android NDK." >&2
    exit 2
fi
export ANDROID_NDK_HOME
export ANDROID_NDK_ROOT="${ANDROID_NDK_ROOT:-$ANDROID_NDK_HOME}"
ndk_host_tag="linux-x86_64"
ndk_sysroot="${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/${ndk_host_tag}/sysroot"
if [[ ! -d "${ndk_sysroot}" ]]; then
    echo "ERROR: Expected NDK sysroot not found: ${ndk_sysroot}" >&2
    echo "On non-Linux hosts, adjust ndk_host_tag for your installed NDK." >&2
    exit 2
fi
export BINDGEN_EXTRA_CLANG_ARGS_aarch64_linux_android="--sysroot=${ndk_sysroot} -I${ndk_sysroot}/usr/include/aarch64-linux-android -I${ndk_sysroot}/usr/include"

if ! command -v cross >/dev/null 2>&1; then
    echo "ERROR: Rust 'cross' is required to build userspace/ksud." >&2
    exit 2
fi

cross build --target aarch64-linux-android --release --manifest-path ./userspace/ksud/Cargo.toml
mkdir -p manager/app/src/main/jniLibs/arm64-v8a/
install -m 0644 userspace/ksud/target/aarch64-linux-android/release/ksud manager/app/src/main/jniLibs/arm64-v8a/libksud.so

cd manager
bash ./setup.sh
