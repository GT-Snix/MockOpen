#!/bin/sh
# Builds MockOpen and drops the APK in this folder. Pass "install" to also push it to a USB-connected phone.
set -e
cd "$(dirname "$0")"
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
# MockOpen's release key lives outside the repo; its password lives in the Keychain.
if [ -f "$HOME/Keys/mockopen/mockopen-release.jks" ] && PW=$(security find-generic-password -s mockopen-release-keystore -a GT-Snix -w 2>/dev/null); then
    export MOCKOPEN_KEYSTORE="$HOME/Keys/mockopen/mockopen-release.jks" MOCKOPEN_KEYSTORE_PASSWORD="$PW"
else
    echo "Release key not found: signing with the local debug key." >&2
fi
if command -v gradle >/dev/null 2>&1; then G=gradle; else G=./gradlew; fi
$G --console=plain -q :app:assembleRelease
cp app/build/outputs/apk/release/app-release.apk MockOpen.apk
ls -lh MockOpen.apk
sh tools/check_permissions.sh MockOpen.apk
[ "$1" = "install" ] && adb install -r MockOpen.apk
