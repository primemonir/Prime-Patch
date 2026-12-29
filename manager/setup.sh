#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")"

# Keep this script safe to run repeatedly: update known keys rather than
# appending duplicate Gradle properties on every invocation.
touch gradle.properties
set_property() {
    local key="$1" value="$2"
    if grep -qE "^${key//./\\.}=" gradle.properties; then
        sed -i "s|^${key//./\\.}=.*|${key}=${value}|" gradle.properties
    else
        printf '%s=%s\n' "$key" "$value" >> gradle.properties
    fi
}

set_property "android.useAndroidX" "true"
set_property "org.gradle.jvmargs" "-Xmx2048m"
set_property "org.gradle.parallel" "true"
set_property "org.gradle.vfs.watch" "true"

# Optional signing secrets belong in the user's Gradle config, not this project.
# This avoids accidentally committing keystore credentials with the source tree.
if [[ -n "${MY_KEYSTORE_PASSWORD:-}${MY_KEY_ALIAS:-}${MY_KEY_PASSWORD:-}${MY_KEYSTORE_FILE:-}" ]]; then
    mkdir -p "${GRADLE_USER_HOME:-$HOME/.gradle}"
    user_gradle_properties="${GRADLE_USER_HOME:-$HOME/.gradle}/gradle.properties"
    touch "$user_gradle_properties"
    set_user_property() {
        local key="$1" value="$2"
        local escaped_value
        escaped_value="${value//\\/\\\\}"
        escaped_value="${escaped_value//&/\\&}"
        escaped_value="${escaped_value//|/\\|}"
        if grep -qF "${key}=" "$user_gradle_properties"; then
            sed -i "s|^${key//./\\.}=.*|${key}=${escaped_value}|" "$user_gradle_properties"
        else
            printf '%s=%s\n' "$key" "$value" >> "$user_gradle_properties"
        fi
    }
    if [[ -n "${MY_KEYSTORE_PASSWORD:-}" ]]; then set_user_property "KEYSTORE_PASSWORD" "$MY_KEYSTORE_PASSWORD"; fi
    if [[ -n "${MY_KEY_ALIAS:-}" ]]; then set_user_property "KEY_ALIAS" "$MY_KEY_ALIAS"; fi
    if [[ -n "${MY_KEY_PASSWORD:-}" ]]; then set_user_property "KEY_PASSWORD" "$MY_KEY_PASSWORD"; fi
    if [[ -n "${MY_KEYSTORE_FILE:-}" ]]; then set_user_property "KEYSTORE_FILE" "$MY_KEYSTORE_FILE"; fi
fi

if [[ ! -x ./gradlew ]]; then
    chmod +x ./gradlew
fi

./gradlew clean assembleRelease
