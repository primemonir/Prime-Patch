# Prime Patch 4.0.0 — engineering notes

## Included in this update
- Refined Prime Patch visual components and page transitions in the Compose UI.
- Navigation transitions respect Android's system animator setting, including disabled animations.
- Added/retained the Prime Security Center checks for screen lock, storage encryption, patch age, ADB, verified boot and SELinux. The score is an informational local assessment, not a guarantee of device security.
- Fixed the profile editor's selected group, capability and flag chips so tapping them reopens the relevant selector.
- Made `setup.sh` safe to rerun without repeatedly appending duplicate Gradle properties.
- Moved optional signing credentials to the user's Gradle properties file rather than the project properties file.
- Set the non-Git version fallback to 4.0.0 and version-code major to 4.

## Verification
- Parsed all 44 XML files under `app/src/main`: no XML parse errors.
- `bash -n setup.sh`: passed.
- Tested `setup.sh` property update behavior with a stub Gradle wrapper: passed.
- Release compilation could not be verified in this environment because the Gradle 9.2.0 distribution could not be downloaded (`services.gradle.org` DNS/network unavailable). Please run `./gradlew clean assembleRelease` in an environment with Android SDK/NDK and network/cache access before publishing.
