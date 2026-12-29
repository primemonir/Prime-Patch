# Changelog

## Prime Patch 1.0.0

- Set the manager's user-facing application version to `1.0.0` and assigned a deterministic release version code (`120002`) for ZIP-based builds.
- Added the supplied email and Telegram actions plus the build-configured release version to the About card.
- Corrected the Telegram support link across localized resources and aligned the default issue-report URL with its GitHub label.
- Hardened the root build script with fail-fast checks for the NDK and `cross`, strict shell behavior, explicit artifact staging, and no implicit `adb install`.
- Reworked build and compatibility documentation to distinguish manager APK builds from kernel/userspace builds and to explain the manager-certificate trust requirement.
- Added an engineering audit, offline source-verification script, and explicit build/device-test limitations.
- Corrected root-engine reporting so the Security Center distinguishes manager detection from verified root-shell/API operation.
- Added bounded system-property subprocess handling, unknown-encryption reporting, and reduced-motion behavior for Prime Patch entrance/ring animations.

This release retains the supplied Prime Patch source tree and its KernelSU-Next-derived kernel, userspace, and manager architecture; it does not claim universal device support.

## Prime Patch 1.0.0 — additional hardening

- Quote dynamic root-shell arguments and validate module IDs, KMI values, feature names, and package names.
- Reject unreadable or empty module/boot/LKM imports and clean temporary files after failed or completed operations.
- Avoid overconfident Security Center grades when too few checks are measurable.
- Respect Android reduced-motion settings in score-ring and quick-action animations.
- Restore thread interruption when the bounded system-property probe is cancelled/interrupted.
- Reduced sensitive diagnostic logging for module install/action and SELinux policy output; log command status rather than full policy content or installer output.
- Gate direct and inactive-slot installation choices on a full-featured manager/kernel pair and a verified default partition; recheck capability immediately before the privileged operation.
- Route flash stdout/stderr through a channel so Compose state and the on-screen log are updated on the main coroutine rather than directly from root-shell callbacks.
- Harden the privileged module WebView: validate module IDs, disable file/content access and mixed content, block non-local origins and network fallback, and open external HTTP(S) navigation outside the root-capable WebView.


## Prime Patch 1.0.0 — visual polish pass

- Added a custom Prime Patch shield/PP vector mark with violet and electric-cyan accents.
- Updated the Android adaptive launcher icon to use the shared custom foreground and a monochrome icon for supported launcher theming.
- Reused the same mark in the About header to keep the app identity consistent.
- Refined the launcher canvas to a deeper obsidian tone and made the About header's motion visually static when Android animations are disabled.
- Expanded About highlights to clarify the KernelSU Next foundation and compatibility/recovery guidance without promising universal support.

## Visual identity refinement

- Replaced the simple single-letter mark with a custom angular dual-PP emblem, precision orbit ring, crown-like prime signal, and energy slash.
- Regenerated high-resolution transparent brand art, launcher previews, density-specific legacy icons, and monochrome icon assets.
- Updated adaptive launcher foreground and monochrome vectors to align with the new mark.
- Added a compact brand guide documenting clear-space and color tokens.
- No root-engine, kernel, or boot-image compatibility claim is implied by the visual refresh.

## Final source audit — 2026-10-24

- Restricted the diagnostic `FileProvider` to the app cache directory. The previous broad filesystem-root mapping was unnecessary because bug reports are created in `cacheDir`; removing it reduces the files that can be exposed through temporary share URIs.
- Extended the offline verification script to check the `FileProvider` path boundary, provider export/URI-grant settings, and that the privileged module WebView activity remains non-exported.
- Re-ran offline source, XML, Python syntax, and shell syntax checks after the change. Android Gradle compilation and device testing remain unverified because the build environment lacks the Gradle distribution/network access and Android SDK/device.
