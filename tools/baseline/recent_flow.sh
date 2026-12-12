#!/bin/sh
# Scripted check of the Recent and copies fixes on the pinned emulator: recent_flow.sh <debug apk>
# Needs a debuggable build (run-as plants an old private copy). Every step prints PASS or FAIL; exits 1 on any FAIL.
#  1. 79c98bf: a PDF opened from another app (VIEW intent with a temporary grant) reopens from Recent after
#     the app is force-stopped (the grant is gone by then).
#  2. Copies: that PDF is copied into Documents/MockOpen and listed under "MockOpen files"; opening the same
#     file again from the other app reuses the copy instead of making "plain (1).pdf".
#  3. e4f3177: a private copy left by an earlier version (filesDir/recents) moves to Documents/MockOpen with
#     the same size, its Recent entry follows it, and the private file is deleted.
#  4. Quick Preview hands a file to the full viewer, which keeps it.
set -e
abspath() { case "$1" in /*) echo "$1";; *) echo "$PWD/$1";; esac; }
APK=$(abspath "$1")
cd "$(dirname "$0")"
FX=../../testdata
. ./ui.sh
sh ./emulator_setup.sh >/dev/null
adb install -r "$APK" >/dev/null
set +e   # from here every step reports PASS or FAIL instead of stopping the script
fails=0
check() { if [ "$1" = 0 ]; then echo "PASS  $2"; else echo "FAIL  $2"; fails=$((fails + 1)); fi; }

adb shell pm clear app.folio >/dev/null
adb shell rm -rf /sdcard/Documents/MockOpen /sdcard/Documents/Folio
adb shell rm -f /sdcard/Download/plain.pdf
adb push "$FX/plain.pdf" /sdcard/Download/plain.pdf >/dev/null
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/plain.pdf >/dev/null
sleep 2
id=$(adb shell content query --uri content://media/external/file --projection _id --where "_data=\'/storage/emulated/0/Download/plain.pdf\'" | sed -n 's/.*_id=\([0-9]*\).*/\1/p' | head -1)
[ -n "$id" ] || { echo "FAIL  plain.pdf not in MediaStore"; exit 1; }
view() {
  adb shell am start -W -a android.intent.action.VIEW -t application/pdf -d "content://media/external/file/$id" \
    --grant-read-uri-permission -n app.folio/.MainActivity >/dev/null
}

# 1 and 2: open from "another app"
view
wait_text "1 / 2" 20; check $? "VIEW intent opens the PDF"
copies=$(adb shell ls /sdcard/Documents/MockOpen 2>/dev/null | tr -d '\r')
[ "$copies" = "plain.pdf" ]; check $? "the copy is Documents/MockOpen/plain.pdf (found: $copies)"
adb shell am force-stop app.folio
adb shell am start -W -n app.folio/.MainActivity >/dev/null
wait_text "plain.pdf" 10; check $? "after force-stop, plain.pdf is in Recent"
tap_text "plain.pdf" >/dev/null 2>&1
wait_text "1 / 2" 20; check $? "79c98bf: it reopens from Recent after force-stop"
adb shell am force-stop app.folio
view
wait_text "1 / 2" 20
copies=$(adb shell ls /sdcard/Documents/MockOpen 2>/dev/null | tr -d '\r' | tr '\n' ' ')
[ "$copies" = "plain.pdf " ]; check $? "opening it again from the other app reuses the copy (found: $copies)"
adb shell am force-stop app.folio
adb shell am start -W -n app.folio/.MainActivity >/dev/null
tap_text "Files" >/dev/null 2>&1
wait_text "MOCKOPEN FILES" 10 && wait_text "plain.pdf" 5; check $? "Files lists the copy under MOCKOPEN FILES"
tap_text "Home" >/dev/null 2>&1

# 3: an old private copy moves to Documents/MockOpen
adb shell am force-stop app.folio
adb shell pm clear app.folio >/dev/null
adb shell am start -W -n app.folio/.MainActivity >/dev/null   # creates the data folders
adb shell am force-stop app.folio
bytes=$(wc -c < "$FX/marks.pdf" | tr -d ' ')
adb push "$FX/marks.pdf" /data/local/tmp/old.pdf >/dev/null
adb shell chmod 644 /data/local/tmp/old.pdf
adb shell run-as app.folio sh -c "'mkdir -p files/recents shared_prefs && cp /data/local/tmp/old.pdf files/recents/old.pdf'"
dir=$(adb shell run-as app.folio pwd | tr -d '\r')
T=$(mktemp)
cat > "$T" <<EOF
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="recents">[{&quot;u&quot;:&quot;file://$dir/files/recents/old.pdf&quot;,&quot;n&quot;:&quot;old.pdf&quot;,&quot;t&quot;:1}]</string>
</map>
EOF
adb push "$T" /data/local/tmp/folio.xml >/dev/null
rm -f "$T"
adb shell chmod 644 /data/local/tmp/folio.xml
adb shell run-as app.folio sh -c "'cp /data/local/tmp/folio.xml shared_prefs/folio.xml'"
adb shell am start -W -n app.folio/.MainActivity >/dev/null
sleep 4
moved=$(adb shell stat -c %s /sdcard/Documents/MockOpen/old.pdf 2>/dev/null | tr -d '\r')
[ "$moved" = "$bytes" ]; check $? "e4f3177: the private copy is in Documents/MockOpen with the same size ($moved of $bytes bytes)"
adb shell run-as app.folio ls files/recents/old.pdf >/dev/null 2>&1 && gone=1 || gone=0
check $gone "e4f3177: the private copy was deleted after the size matched"
adb shell am force-stop app.folio
prefs=$(adb shell run-as app.folio cat shared_prefs/folio.xml | tr -d '\r')
# org.json writes "/" as "\/", so match without slashes
echo "$prefs" | grep -q 'content:.*media' && ! echo "$prefs" | grep -q 'file:'
check $? "e4f3177: its Recent entry now points at the moved copy"
adb shell am start -W -n app.folio/.MainActivity >/dev/null
tap_text "old.pdf" >/dev/null 2>&1
wait_text "1 / 2" 20; check $? "the moved copy opens from Recent"
adb shell am force-stop app.folio
adb shell rm -f /data/local/tmp/old.pdf /data/local/tmp/folio.xml

# 4. Quick Preview: a PDF from another app shows in the card; "Open in MockOpen" hands it to the full
#    viewer, which keeps the copy, so it still opens from Recent once the other app's grant is gone.
adb shell pm clear app.folio >/dev/null
adb shell rm -rf /sdcard/Documents/MockOpen
adb shell am start -W -a android.intent.action.VIEW -t application/pdf -d "content://media/external/file/$id" \
  --grant-read-uri-permission -n app.folio/.QuickPreviewActivity >/dev/null
wait_text "Open in MockOpen" 15; check $? "Quick Preview shows the card"
wait_text "2 pages · 2 KB" 10; check $? "the card names the pages and size"
tap_text "Open in MockOpen" >/dev/null 2>&1
wait_text "1 / 2" 20; check $? "Open in MockOpen opens the full viewer"
copies=$(adb shell ls /sdcard/Documents/MockOpen 2>/dev/null | tr -d '\r')
[ "$copies" = "plain.pdf" ]; check $? "the viewer kept a copy (found: $copies)"
adb shell am force-stop app.folio
adb shell am start -W -n app.folio/.MainActivity >/dev/null
tap_text "plain.pdf" >/dev/null 2>&1
wait_text "1 / 2" 20; check $? "it reopens from Recent after force-stop"
adb shell am force-stop app.folio

echo "recent flow: $fails failed"
[ "$fails" = 0 ]
