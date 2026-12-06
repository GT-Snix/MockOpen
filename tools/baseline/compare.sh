#!/bin/sh
# Compares a new capture with the baseline: compare.sh <baseline-dir> <new-dir> [side-by-side-dir]
# PASS per fixture needs every image to pass the pixel check and the structure to match exactly.
abspath() { case "$1" in /*) echo "$1";; *) echo "$PWD/$1";; esac; }
BASE=$(abspath "$1"); NEW=$(abspath "$2"); SBS=$(abspath "${3:-$NEW/failures}")
cd "$(dirname "$0")"; BIN=../../testdata/.bin; mkdir -p "$SBS"; fail=0
for name in plain rotate90 cropbox marks rotated-marks; do
  ok=1; notes=""
  for img in "$BASE"/$name-*.png; do
    f=$(basename "$img")
    if [ ! -f "$NEW/$f" ]; then ok=0; notes="$notes missing:$f"; continue; fi
    r=$("$BIN/compare" "$img" "$NEW/$f" "$SBS/$f") || { ok=0; notes="$notes $f:$r"; }
  done
  if ! diff -q "$BASE/$name-structure.txt" "$NEW/$name-structure.txt" >/dev/null; then
    ok=0; notes="$notes structure:"; notes="$notes$(diff "$BASE/$name-structure.txt" "$NEW/$name-structure.txt" | grep '^[<>]' | tr '\n' ';')"
  fi
  if [ $ok = 1 ]; then echo "PASS $name"; else echo "FAIL $name$notes"; fail=1; fi
done
exit $fail
