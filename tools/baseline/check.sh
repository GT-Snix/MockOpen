#!/bin/sh
# One command per refactor step: check.sh <apk>
# Captures all fixtures, compares them with baseline/ (pixels + structure) and times big200.pdf.
set -e
cd "$(dirname "$0")"
RUN=../../testdata/runs/$(date +%Y%m%d-%H%M%S); mkdir -p "$RUN"
sh ./capture.sh "$1" "$RUN" > "$RUN/capture.log" 2>&1 || { echo "capture failed, see $RUN/capture.log"; exit 1; }
status=0; sh ./compare.sh ../../baseline "$RUN" "$RUN/failures" || status=1
sh ./perf.sh "$1" "$RUN/perf.txt" | tail -3
echo "baseline: $(grep median ../../baseline/perf.txt)"
echo "run saved in $RUN"
exit $status
