# Adds the fixed set of marks to page 1 of the open document. Source after ui.sh.
# Coordinates are screen pixels on the pinned 1080x2400 emulator, inside page 1 of a portrait Letter page.
# stroke x1 y1 x2 y2: one finger drag as explicit touch events (down, 12 moves, up) in a single shell call,
# so every run produces exactly the same points. "input swipe" samples on a timer and can cut strokes short.
stroke() {
  cmd="input motionevent DOWN $1 $2"
  for i in 1 2 3 4 5 6 7 8 9 10 11 12; do
    cmd="$cmd; input motionevent MOVE $(( $1 + ($3 - $1) * i / 12 )) $(( $2 + ($4 - $2) * i / 12 ))"
  done
  adb shell "$cmd; input motionevent UP $3 $4"
}
# The tool bar is wider than the screen; two swipes reach either end however far it is scrolled.
tool_bar_end() { adb shell input swipe 900 2266 100 2266 200; adb shell input swipe 900 2266 100 2266 200; sleep 1; }
tool_bar_start() { adb shell input swipe 100 2266 900 2266 200; adb shell input swipe 100 2266 900 2266 200; sleep 1; }
add_marks() {
  tap_text "Pen"
  stroke 150 480 900 480        # horizontal ink stroke
  stroke 150 1450 500 1180      # diagonal ink stroke
  tap_text "Highlight"
  stroke 280 1320 750 1320      # highlighter over the first text line
  tap_text "Text"
  adb shell input tap 600 1450
  wait_text "Type here"
  adb shell input text "Baseline%snote"
  tap_text "24"
  tap_text "Done"
  tool_bar_end
  tap_text "Cover"
  stroke 680 720 960 900        # white cover box
  tap_text "Sign"
  tap_text "Draw signature"
  stroke 250 1200 500 1000
  stroke 500 1000 800 1200
  tap_text "Use"
  adb shell input tap 760 1250                     # place the signature
  tool_bar_start
  tap_text "View"
}
