#!/bin/sh
# Builds Folio and drops the APK in this folder. Pass "install" to also push it to a USB-connected phone.
set -e
cd "$(dirname "$0")"
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
if command -v gradle >/dev/null 2>&1; then G=gradle; else G=./gradlew; fi
$G --console=plain -q :app:assembleRelease
cp app/build/outputs/apk/release/app-release.apk Folio.apk
ls -lh Folio.apk
[ "$1" = "install" ] && adb install -r Folio.apk
