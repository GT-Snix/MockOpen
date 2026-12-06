#!/bin/sh
# Pins the emulator so baselines are comparable. See docs/BASELINE.md. Fails if the device isn't the pinned one.
set -e
want_sdk=36; want_size="1080x2400"; want_density=420; want_locale="en-US"
adb wait-for-device
[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] || { echo "emulator not booted"; exit 1; }
sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
size=$(adb shell wm size | sed -n 's/.*: //p' | tail -1 | tr -d '\r')
density=$(adb shell wm density | sed -n 's/.*: //p' | tail -1 | tr -d '\r')
locale=$(adb shell getprop ro.product.locale | tr -d '\r')
[ "$sdk" = "$want_sdk" ] && [ "$size" = "$want_size" ] && [ "$density" = "$want_density" ] && [ "$locale" = "$want_locale" ] || {
  echo "wrong device: sdk=$sdk size=$size density=$density locale=$locale"; exit 1; }
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
adb shell settings put system font_scale 1.0
adb shell settings put system screen_off_timeout 1800000
adb shell svc power stayon true
# Status bar demo mode: fixed clock, full battery, no notifications, so screenshots don't drift.
adb shell settings put global sysui_demo_allowed 1
demo() { adb shell am broadcast -a com.android.systemui.demo -e command "$@" >/dev/null; }
demo enter
demo clock -e hhmm 1200
demo battery -e level 100 -e plugged false
demo network -e wifi show -e level 4 -e mobile show -e level 4 -e datatype none
demo notifications -e visible false
echo "pinned: sdk=$sdk size=$size density=$density locale=$locale"
