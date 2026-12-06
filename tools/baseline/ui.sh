# Helpers for driving the emulator by on-screen text. Source this file.
# tap_text "label" taps the centre of the first node whose text or content-desc equals label.
dump_ui() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml; }
find_bounds() { # $1 = exact text or content-desc; prints "x y" of the centre
  dump_ui | tr '>' '\n' | grep -E "(text|content-desc)=\"$1\"" | head -1 \
    | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/' \
    | awk 'NF==4 {print int(($1+$3)/2), int(($2+$4)/2)}'
}
tap_text() { # $1 label, waits up to ~10 s for it to appear
  local xy i
  for i in 1 2 3 4 5 6 7 8 9 10; do
    xy=$(find_bounds "$1")
    if [ -n "$xy" ]; then adb shell input tap $xy; sleep 1; return 0; fi
    sleep 1
  done
  echo "tap_text: '$1' not found" >&2; return 1
}
wait_text() { local i; for i in $(seq 1 ${2:-15}); do [ -n "$(find_bounds "$1")" ] && return 0; sleep 1; done; echo "wait_text: '$1' not found" >&2; return 1; }
