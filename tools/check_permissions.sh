#!/bin/sh
# Fails if the APK asks for a permission MockOpen must never have: it works offline and needs no
# storage, phone-state or location access. Usage: sh tools/check_permissions.sh path/to/app.apk
set -e
APK=${1:?usage: check_permissions.sh app.apk}
BT=$(ls -d "${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"/build-tools/* | sort | tail -1)
perms=$("$BT/aapt2" dump permissions "$APK" | sed -n "s/.*name='\([^']*\)'.*/\1/p")
bad=$(printf '%s\n' "$perms" | grep -E 'INTERNET|NETWORK_STATE|WIFI_STATE|READ_PHONE_STATE|EXTERNAL_STORAGE|MANAGE_EXTERNAL|LOCATION|READ_MEDIA_' || true)
if [ -n "$bad" ]; then
  echo "FAIL: $APK asks for permissions MockOpen must not have:"; printf '  %s\n' $bad; exit 1
fi
echo "permissions ok: $(printf '%s ' $perms)"
