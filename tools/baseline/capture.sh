#!/bin/sh
# Captures a baseline run: capture.sh <apk> <outdir>
# For each fixture: fresh app data, open through the system picker, optional applied rotation, optional marks,
# screenshot, Save over the original, pull the saved PDF, render it and dump its structure.
set -e
abspath() { case "$1" in /*) echo "$1";; *) echo "$PWD/$1";; esac; }
APK=$(abspath "$1"); OUT=$(abspath "$2")
cd "$(dirname "$0")"
ROOT=../..; FX=$ROOT/testdata; BIN=$FX/.bin
mkdir -p "$OUT" "$BIN"
for s in render structure compare; do [ "$BIN/$s" -nt "$s.swift" ] || swiftc -O -o "$BIN/$s" "$s.swift"; done
. ./ui.sh
. ./marks.sh
sh ./emulator_setup.sh
adb install -r "$APK" >/dev/null

# name:rotate_in_folio:marks
for spec in plain:0:0 rotate90:0:0 cropbox:0:0 marks:0:1 rotated-marks:1:1; do
  name=${spec%%:*}; rest=${spec#*:}; rot=${rest%%:*}; mk=${rest#*:}
  echo "== $name"
  adb shell pm clear app.folio >/dev/null
  adb shell rm -f "/sdcard/Download/$name.pdf"
  # Copies left in Documents/MockOpen by other checks show up in the picker under the same name.
  adb shell rm -f "/sdcard/Documents/MockOpen/$name.pdf" "/sdcard/Documents/Folio/$name.pdf"
  adb push "$FX/$name.pdf" "/sdcard/Download/$name.pdf" >/dev/null
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file:///sdcard/Download/$name.pdf" >/dev/null
  adb shell am start -n app.folio/.MainActivity >/dev/null
  tap_text "Open a file"
  if ! wait_text "$name.pdf" 5; then tap_text "Show roots"; tap_text "Downloads"; fi
  tap_text "$name.pdf"
  wait_text "1 / 2"
  if [ "$rot" = 1 ]; then
    tap_text "More"; tap_text "Organize pages"; wait_text "Pages"
    adb shell input tap 195 500; tap_text "Right"; tap_text "Back"; wait_text "1 / 2"
  fi
  [ "$mk" = 1 ] && add_marks
  sleep 3
  adb exec-out screencap -p > "$OUT/$name-screen.png"
  tap_text "More"; tap_text "Save"; wait_text "Saved"
  adb pull "/sdcard/Download/$name.pdf" "$OUT/$name-saved.pdf" >/dev/null
  "$BIN/render" "$OUT/$name-saved.pdf" "$OUT" "$name-saved" >/dev/null
  "$BIN/structure" "$OUT/$name-saved.pdf" > "$OUT/$name-structure.txt"
done
echo "captured into $OUT"
