#!/bin/sh
# Runs spikes B and D on a real phone connected over USB debugging. Branch spike/a-b-d only.
#   sh tools/spike/phone.sh
# It installs the spike build over Folio (same signing key, your recent files stay), runs both spikes,
# pulls the results into tools/spike/phone-results/, then reinstalls the normal pre-refactor build.
set -e
cd "$(dirname "$0")/../.."
OUT=tools/spike/phone-results; mkdir -p "$OUT"
n=$(adb devices | grep -c "device$")
[ "$n" = 1 ] || { echo "connect exactly one device (found $n); stop the emulator first"; exit 1; }
{
  echo "manufacturer: $(adb shell getprop ro.product.manufacturer | tr -d '\r')"
  echo "model: $(adb shell getprop ro.product.model | tr -d '\r')"
  echo "android: $(adb shell getprop ro.build.version.release | tr -d '\r') (API $(adb shell getprop ro.build.version.sdk | tr -d '\r'))"
  echo "build: $(adb shell getprop ro.build.fingerprint | tr -d '\r')"
  echo "screen: $(adb shell wm size | tail -1 | tr -d '\r'), density $(adb shell wm density | tail -1 | tr -d '\r')"
} | tee "$OUT/device.txt"
python3 -I tools/spike/spike_fixtures.py "$OUT/in" >/dev/null
adb install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null
for f in spike_b.pdf spike_d.pdf; do adb push "$OUT/in/$f" /data/local/tmp/$f >/dev/null; adb shell chmod 644 /data/local/tmp/$f; done
adb shell run-as app.folio sh -c "'rm -rf files/spike && mkdir -p files/spike/in && cp /data/local/tmp/spike_b.pdf /data/local/tmp/spike_d.pdf files/spike/in/'"
for s in D B; do
  adb logcat -c
  adb shell am start -n app.folio/.SpikeActivity --es spike $s >/dev/null
  i=0; until adb logcat -d -s FolioSpike:I | grep -q "DONE $s"; do i=$((i+1)); [ $i -gt 300 ] && { echo "spike $s timed out"; exit 1; }; sleep 1; done
  echo "spike $s done"
done
adb exec-out run-as app.folio tar cf - files/spike/out | tar xf - -C "$OUT"
adb install -r testdata/pre-refactor.apk >/dev/null
echo "results in $OUT; Folio is back to the normal build"
