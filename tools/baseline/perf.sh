#!/bin/sh
# Times big200.pdf: perf.sh <apk> <outfile>
# Open-to-first-page: cold app start, tap the file in Recent, then poll the screen on the device until a pixel inside
# page 1's photo turns colourful. Resolution is one screen grab (~100 ms on the pinned emulator). 5 runs, median.
# Memory: dumpsys meminfo TOTAL PSS after opening, and after scrolling to page 200.
set -e
abspath() { case "$1" in /*) echo "$1";; *) echo "$PWD/$1";; esac; }
APK=$(abspath "$1"); OUT=$(abspath "$2")
cd "$(dirname "$0")"
FX=../../testdata
. ./ui.sh
sh ./emulator_setup.sh >/dev/null
adb install -r "$APK" >/dev/null
adb shell pm clear app.folio >/dev/null
adb shell rm -f /sdcard/Download/big200.pdf
adb push "$FX/big200.pdf" /sdcard/Download/big200.pdf >/dev/null
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/big200.pdf >/dev/null
# first open goes through the picker so the file lands in Recent with a lasting permission
adb shell am start -n app.folio/.MainActivity >/dev/null
tap_text "Open a file"
if ! wait_text "big200.pdf" 5; then tap_text "Show roots"; tap_text "Downloads"; fi
tap_text "big200.pdf"; wait_text "1 / 200" 60

X=530; Y=1006; OFF=$(( 16 + (Y * 1080 + X) * 4 ))
times=""
for run in 1 2 3 4 5; do
  adb shell am force-stop app.folio
  adb shell am start -W -n app.folio/.MainActivity >/dev/null
  wait_text "big200.pdf"
  xy=$(find_bounds "big200.pdf")
  ms=$(adb shell "
    t0=\$(date +%s%N); input tap $xy
    while :; do
      screencap /data/local/tmp/s.raw
      set -- \$(dd if=/data/local/tmp/s.raw bs=1 skip=$OFF count=3 2>/dev/null | od -An -tu1)
      mx=\$1; mn=\$1; for v in \$2 \$3; do [ \$v -gt \$mx ] && mx=\$v; [ \$v -lt \$mn ] && mn=\$v; done
      [ \$((mx - mn)) -gt 40 ] && break
      [ \$(( (\$(date +%s%N) - t0) / 1000000 )) -gt 30000 ] && break
    done
    echo \$(( (\$(date +%s%N) - t0) / 1000000 ))" | tr -d '\r')
  echo "run $run: ${ms} ms"
  times="$times $ms"
done
median=$(echo $times | tr ' ' '\n' | sort -n | sed -n 3p)
sleep 2
pss_open=$(adb shell dumpsys meminfo app.folio | awk '/TOTAL PSS:/ {print $3; exit} /^ *TOTAL / {print $2; exit}')
# scroll to the end: fling until the last page is on screen (the indicator shows the top page, so it ends on 199 or 200)
for i in $(seq 1 40); do
  for j in 1 2 3 4 5 6 7 8; do adb shell input swipe 540 1900 540 400 60; done
  [ -n "$(find_bounds "(199|200) / 200")" ] && break
done
[ -n "$(find_bounds "(199|200) / 200")" ] || { echo "did not reach page 200"; exit 1; }
sleep 2
pss_end=$(adb shell dumpsys meminfo app.folio | awk '/TOTAL PSS:/ {print $3; exit} /^ *TOTAL / {print $2; exit}')
{
  echo "apk: $(basename "$APK")  sha256: $(shasum -a 256 "$APK" | cut -c1-16)"
  echo "open-to-first-page runs (ms):$times"
  echo "open-to-first-page median: $median ms"
  echo "total PSS after open: $pss_open KB"
  echo "total PSS at page 200: $pss_end KB"
} | tee "$OUT"
