#!/bin/sh
# One command per refactor step: check.sh <apk>
# Captures all fixtures, compares them with baseline/ (pixels + structure) and times big200.pdf.
set -e
abspath() { case "$1" in /*) echo "$1";; *) echo "$PWD/$1";; esac; }
APK=$(abspath "$1")
cd "$(dirname "$0")"
RUN=../../testdata/runs/$(date +%Y%m%d-%H%M%S); mkdir -p "$RUN"
sh ./capture.sh "$APK" "$RUN" > "$RUN/capture.log" 2>&1 || { echo "capture failed, see $RUN/capture.log"; exit 1; }
status=0; sh ./compare.sh ../../baseline "$RUN" "$RUN/failures" || status=1
sh ./perf.sh "$APK" "$RUN/perf.txt" | tail -3
echo "baseline: $(grep median ../../baseline/perf.txt)"
echo "run saved in $RUN"
exit $status
