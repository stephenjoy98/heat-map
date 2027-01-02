#!/usr/bin/env bash
# Emulator smoke test, run by CI on a booted emulator: installs the debug APK, skips onboarding, records a short
# walk along a street, taps through the main screens and saves a screenshot of each, a screen recording, the
# UI tree where a tap missed, and the logs. Exits non-zero only if the app crashed.
#
#   tools/emulator-smoke.sh <debug.apk> <version> [output dir] [suite]
#
# suite = map, timeline, settings, more or all (default). CI runs the suites at the same time, each on its own
# emulator (app-common docs/CI.md); screenshot names don't overlap, so they can share one folder.
set -uo pipefail

APK=$1
VERSION=$2
OUT=${3:-emulator-output}
SUITE=${4:-all}
PKG=io.github.stephenjoy98.heatmap
mkdir -p "$OUT"
NOTES="$OUT/steps.txt"
: > "$NOTES"

note() { echo "$*" | tee -a "$NOTES"; }

# Waits (default 2 s, or $2) for the screen to settle, then saves a screenshot. Taps already wait for what
# they tap, so this pause only covers the animation into the new screen.
shot() {
    sleep "${2:-2}"
    adb exec-out screencap -p > "$OUT/$1.png" && note "screenshot $1"
}

# The emulator itself sometimes shows "… isn't responding" (often the launcher); tap Wait so it doesn't block.
dismiss_system_dialogs() {
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
    if adb shell cat /sdcard/ui.xml | grep -q "isn't responding\|keeps stopping"; then
        local xy
        xy=$(adb shell cat /sdcard/ui.xml | python3 -I -c "
import re, sys
for m in re.finditer(r'text=\"(Wait|Close app|OK)\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]', sys.stdin.read()):
    x1, y1, x2, y2 = map(int, m.groups()[1:])
    print((x1 + x2) // 2, (y1 + y2) // 2)
    break
")
        if [ -n "$xy" ]; then
            # shellcheck disable=SC2086
            adb shell input tap $xy
            note "dismissed a system 'not responding' dialog"
            sleep 2
        fi
    fi
}

# Taps the centre of the first on-screen element whose text (mode text) or content description (mode desc)
# is exactly $2. Saves the UI tree and notes it if there's no such element.
tap() {
    local mode=$1 label=$2
    # One UI dump per tap: the same tree tells whether a system dialog is in the way.
    # A failed dump leaves the last screen's file behind (app-common docs/CI.md trap 9): clear both first, try twice.
    rm -f "$OUT/.ui.xml"; adb shell rm -f /sdcard/ui.xml
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || { sleep 1; adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; }
    adb pull /sdcard/ui.xml "$OUT/.ui.xml" > /dev/null 2>&1
    if grep -q "isn't responding\|keeps stopping" "$OUT/.ui.xml" 2> /dev/null; then
        dismiss_system_dialogs
        adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
        adb pull /sdcard/ui.xml "$OUT/.ui.xml" > /dev/null 2>&1
    fi
    local xy
    xy=$(python3 -I - "$OUT/.ui.xml" "$mode" "$label" <<'PY'
import re, sys, xml.etree.ElementTree as ET
path, mode, label = sys.argv[1:4]
attr = "text" if mode == "text" else "content-desc"
try:
    root = ET.parse(path).getroot()
except Exception:
    sys.exit(0)
for node in root.iter("node"):
    if node.get(attr) == label:
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
)
    if [ -n "$xy" ]; then
        # shellcheck disable=SC2086
        adb shell input tap $xy
        note "tapped $mode \"$label\" at $xy"
    else
        local name
        name="missing-$(echo "$label" | tr -c 'A-Za-z0-9' '-')"
        cp "$OUT/.ui.xml" "$OUT/$name.xml" 2>/dev/null
        note "MISSING $mode \"$label\" (UI tree saved as $name.xml)"
    fi
}

back() { adb shell input keyevent KEYCODE_BACK; sleep "${1:-1}"; }

# Prints "x y" for the centre of the first element whose text is exactly $1 (nothing if there's none).
centre_of() {
    # A failed dump leaves the last screen's file behind (app-common docs/CI.md trap 9): clear both first, try twice.
    rm -f "$OUT/.ui.xml"; adb shell rm -f /sdcard/ui.xml
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || { sleep 1; adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; }
    adb pull /sdcard/ui.xml "$OUT/.ui.xml" > /dev/null 2>&1
    python3 -I - "$OUT/.ui.xml" "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(0)
for node in root.iter("node"):
    if node.get("text") == sys.argv[2]:
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
}

# Centre of the first element whose text starts with $1 (mode "prefix") or whose content-desc is $1 (mode "desc").
centre_match() {
    # A failed dump leaves the last screen's file behind (app-common docs/CI.md trap 9): clear both first, try twice.
    rm -f "$OUT/.ui.xml"; adb shell rm -f /sdcard/ui.xml
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || { sleep 1; adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; }
    adb pull /sdcard/ui.xml "$OUT/.ui.xml" > /dev/null 2>&1
    python3 -I - "$OUT/.ui.xml" "$1" "$2" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(0)
mode, want = sys.argv[2], sys.argv[3]
for node in root.iter("node"):
    ok = (node.get("text") or "").startswith(want) if mode == "prefix" else node.get("content-desc") == want
    if ok:
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
}

# Centre of the first stay on the Timeline. Its title is the address when Android knows one and "Stayed here" when not,
# so it's found by the line below ("2:48 AM – 2:49 AM · 1 min"); a trip has the same line, but a distance in its title.
stay_centre() {
    # A failed dump leaves the last screen's file behind (app-common docs/CI.md trap 9): clear both first, try twice.
    rm -f "$OUT/.ui.xml"; adb shell rm -f /sdcard/ui.xml
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || { sleep 1; adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; }
    adb pull /sdcard/ui.xml "$OUT/.ui.xml" > /dev/null 2>&1
    python3 -I - "$OUT/.ui.xml" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(0)
title = None
for node in root.iter("node"):
    text = node.get("text") or ""
    if not text:
        continue
    if title is not None and re.search(r"\d – \d|[AP]M – \d", text) and re.search(r"· (\d+ h )?\d+ min$", text):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", title.get("bounds", "")))
        # Not behind the dock, which covers the bottom of the list.
        if not re.search(r"· [\d.,]+\s(km|m|mi|ft)\b", title.get("text")) and y2 < 2000:
            print((x1 + x2) // 2, (y1 + y2) // 2)
            break
    title = node
PY
}

# "true" or "false": the switch in the settings row titled $1 (nothing if it isn't on screen). The switch comes after
# the title in the UI tree and is as high up as its row, so it's the first one that ends below the title's top.
switch_state() {
    # A failed dump leaves the last screen's file behind (app-common docs/CI.md trap 9): clear both first, try twice.
    rm -f "$OUT/.ui.xml"; adb shell rm -f /sdcard/ui.xml
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || { sleep 1; adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; }
    adb pull /sdcard/ui.xml "$OUT/.ui.xml" > /dev/null 2>&1
    python3 -I - "$OUT/.ui.xml" "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(0)
top = None
for node in root.iter("node"):
    y1, y2 = [int(n) for n in re.findall(r"\d+", node.get("bounds", ""))][1::2] or (0, 0)
    if top is None:
        if node.get("text") == sys.argv[2]:
            top = y1
    elif node.get("checkable") == "true" and y2 > top:
        print(node.get("checked"))
        break
PY
}

# Like tap, but scrolls down (up to 5 times) until the element is on screen.
tap_scrolling() {
    local mode=$1 label=$2 attr
    [ "$mode" = text ] && attr=text || attr=content-desc
    for _ in 1 2 3 4 5; do
        adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
        if adb shell cat /sdcard/ui.xml | grep -q "$attr=\"$label\""; then
            tap "$mode" "$label"
            return
        fi
        adb shell input swipe 540 1700 540 700 300
        sleep 1
    done
    tap "$mode" "$label"
}

adb wait-for-device
note "Location Ticker $VERSION on $(adb shell getprop ro.build.version.release | tr -d '\r') (API $(adb shell getprop ro.build.version.sdk | tr -d '\r'))"

# -g grants the runtime permissions it asks for; background location needs its own grant.
adb install -r -g "$APK" | tee -a "$NOTES"
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION ACCESS_BACKGROUND_LOCATION POST_NOTIFICATIONS ACTIVITY_RECOGNITION; do
    adb shell pm grant "$PKG" "android.permission.$p" > /dev/null 2>&1 || true
done

# Skip onboarding and "What's new", and don't let the emulator try to update itself.
cat > "$OUT/.ticker.xml" <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="onboarded" value="true" />
    <string name="last_seen_version">$VERSION</string>
    <boolean name="auto_update" value="false" />
    <boolean name="auto_interval" value="true" />
</map>
XML
adb push "$OUT/.ticker.xml" /data/local/tmp/ticker.xml > /dev/null
adb shell chmod 644 /data/local/tmp/ticker.xml
adb shell run-as "$PKG" mkdir -p shared_prefs
adb shell run-as "$PKG" cp /data/local/tmp/ticker.xml shared_prefs/ticker.xml || note "couldn't preset settings"

# Every haptic played goes to the log (app-common's docs/HAPTICS.md); steps.txt lists them at the end.
adb shell setprop log.tag.Haptics VERBOSE
# A bigger log, so the first steps' lines (the slider's STEPs) are still there when the end reads it.
adb logcat -G 16M || true
adb logcat -c
# Start at Surrey Central, BC.
adb emu geo fix -122.8490 49.1891 > /dev/null
adb shell screenrecord --time-limit 175 --bit-rate 3000000 /sdcard/run.mp4 &
REC=$!

adb shell am start -W -n "$PKG/.ui.MainActivity" | tee -a "$NOTES"
sleep 5
dismiss_system_dialogs
shot 01-map 10

# Suite map: record a walk, the layers sheet (map colours, Ice, VC theme, Fog), None, the altimeter, orbit.
suite_map() {

    # Record a short walk north along King George Boulevard, a fix every 2 seconds.
    tap desc "Start recording"
    for i in $(seq 0 24); do
        lat=$(python3 -c "print(f'{49.1891 + $i * 0.00012:.6f}')")
        adb emu geo fix -122.8490 "$lat" > /dev/null
        sleep 2
    done
    shot 02-recording 2

    # Map colours: open the layers sheet, unfold Map colours and drag the colour slider (just above its Muted / Vivid labels) to Vivid.
    tap desc "Map layers"
    shot 02a-layers 2
    # Map colours is folded away: open it first.
    tap text "Map colours"
    sleep 1
    # The 3D route heights row pushes the slider below the fold: scroll until its labels show.
    for _ in 1 2 3 4; do
        read -r mx my <<< "$(centre_of Muted)"
        [ -n "${mx:-}" ] && [ "$my" -lt 2000 ] && break
        adb shell input swipe 540 1500 540 600 500
        sleep 1
    done
    read -r mx my <<< "$(centre_of Muted)"
    read -r vx vy <<< "$(centre_of Vivid)"
    if [ -n "${mx:-}" ] && [ -n "${vx:-}" ]; then
        adb shell input swipe "$mx" $((my - 70)) "$vx" $((vy - 70)) 1500
        note "dragged Map colours to Vivid"
    else
        note "MISSING the Map colours slider"
    fi
    shot 02b-layers-vivid 2
    # Heatmap colours: Ice, then the map with it.
    tap_scrolling text "Ice"
    shot 02d-layers-ice 2
    back
    shot 02c-map-vivid 4
    # VC🌴 map theme, then back to Default.
    tap desc "Map layers"
    # Matched by its start, in case the dump writes the palm emoji differently.
    read -r cx cy <<< "$(centre_match prefix 'VC')"
    if [ -n "${cx:-}" ]; then adb shell input tap "$cx" "$cy"; note "tapped the VC theme tile"; else note "MISSING the VC theme tile"; fi
    sleep 1
    back
    shot 02g-map-coast 5
    tap desc "Map layers"
    tap text "Default"
    back
    # Fog of war: the map hidden except where the dots are, with the explored share in the top bar; then back to Fire.
    tap desc "Map layers"
    tap_scrolling text "Fog"
    back
    shot 02e-map-fog 4
    read -r ex ey <<< "$(centre_of explored)"
    [ -n "${ex:-}" ] || note "MISSING the explored share"
    tap desc "Map layers"
    tap_scrolling text "Fire"
    back
    # None hides every route and dot; 3D location raises the marker (only seen tilted), turned on for the 3D shots.
    # The altimeter opens "Check your height" (GPS, ground from terrain, barometer).
    # A failed dump leaves the last screen's file behind (app-common docs/CI.md trap 9): clear both first, try twice.
    rm -f "$OUT/.ui.xml"; adb shell rm -f /sdcard/ui.xml
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || { sleep 1; adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; }
    adb pull /sdcard/ui.xml "$OUT/.ui.xml" > /dev/null 2>&1
    alt_xy=$(python3 -I - "$OUT/.ui.xml" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(0)
for node in root.iter("node"):
    d = node.get("content-desc") or ""
    if d.endswith("above sea level") or d == "Height unknown":
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
    )
    if [ -n "$alt_xy" ]; then
        # shellcheck disable=SC2086
        adb shell input tap $alt_xy
        note "tapped the altimeter at $alt_xy"
        shot 02g-altitude-check 6
        back
    else
        note "MISSING the altimeter"
    fi
    # Orbit: tilt into 3D with the compass, long-press it to circle your location, then stop and lay the map flat.
    compass_xy() {
        adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1
        adb pull /sdcard/ui.xml "$OUT/.ui.xml" > /dev/null 2>&1
        python3 -I - "$OUT/.ui.xml" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(0)
for node in root.iter("node"):
    if (node.get("content-desc") or "").startswith("Compass:"):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
    }
    cxy=$(compass_xy)
    if [ -n "$cxy" ]; then
        # shellcheck disable=SC2086
        adb shell input tap $cxy
        sleep 3
        cxy=$(compass_xy)
        # shellcheck disable=SC2086
        set -- $cxy
        adb shell input swipe "$1" "$2" "$1" "$2" 900
        note "long-pressed the compass in 3D (orbit)"
        shot 02h-orbit 7
        tap text "Orbiting · tap to stop"
        sleep 2
        cxy=$(compass_xy)
        # shellcheck disable=SC2086
        adb shell input tap $cxy
        sleep 2
        cxy=$(compass_xy)
        # shellcheck disable=SC2086
        adb shell input tap $cxy
        note "stopped the orbit and laid the map flat again"
    else
        note "MISSING the compass"
    fi
    tap desc "Map layers"
    tap_scrolling text "None"
    back
    shot 02f-map-none 4
    tap desc "Map layers"
    tap_scrolling text "Routes"
    tap_scrolling text "3D location"
    back
}

# Suite timeline: record a walk, the Timeline (dots, move a stretch), Questions, selecting, the account page.
suite_timeline() {
    # Record a short walk north along King George Boulevard, a fix every 2 seconds.
    tap desc "Start recording"
    for i in $(seq 0 24); do
        lat=$(python3 -c "print(f'{49.1891 + $i * 0.00012:.6f}')")
        adb emu geo fix -122.8490 "$lat" > /dev/null
        sleep 2
    done
    shot 02-recording 2


    # Give the trip detector the time the map suite spends before the Timeline.
    sleep 45
    tap desc "Timeline"
    shot 03-timeline 5
    # Dots on the Timeline map, then back to Routes.
    tap text "Dots"
    shot 03a-timeline-dots 4
    # Move a stretch of dots: Move, drag the handle, snap to a road, then cancel (nothing saved).
    read -r mx my <<< "$(centre_match prefix 'Move')"
    if [ -n "${mx:-}" ]; then
        adb shell input tap "$mx" "$my"
        sleep 2
        shot 03b-move-dots 1
        read -r hx hy <<< "$(centre_match desc 'Drag to move these dots')"
        if [ -n "${hx:-}" ]; then
            adb shell input swipe "$hx" "$hy" $((hx + 160)) $((hy + 120)) 900
            note "dragged the move handle"
            sleep 1
            shot 03c-moved-dots 1
        else
            note "MISSING the move handle"
        fi
        tap text "Snap to a road"
        sleep 6
        shot 03d-moved-snapped 1
        tap text "Cancel"
    else
        note "MISSING the Move button"
    fi
    tap text "Routes"
    tap text "Questions"
    shot 04-questions 3
    tap text "Trips"
    sleep 2
    # Long-press a stay: "Select…" starts selecting with it; the bar counts trips and stays.
    stay_xy=$(stay_centre)
    if [ -n "$stay_xy" ]; then
        # shellcheck disable=SC2086
        set -- $stay_xy
        adb shell input swipe "$1" "$2" "$1" "$2" 900
        note "long-pressed a stay at $stay_xy"
        shot 04a-stay-menu 2
        # Only a stay's menu has this row, so it shows that the right thing was pressed.
        [ -n "$(centre_of 'Add a trip here')" ] || note "MISSING the stay's menu"
        tap text "Select…"
        shot 04b-stay-selected 3
        tap desc "Stop selecting"
        sleep 2
    else
        cp "$OUT/.ui.xml" "$OUT/missing-stay.xml" 2> /dev/null
        note "MISSING a stay to long-press (UI tree saved as missing-stay.xml)"
    fi

    tap desc "Account"
    shot 05-account 3
    back

    # A flight: 900 km/h north for over a minute, a fix every 2 seconds. It has to be kept as a line, not skipped as GPS jumps.
    tap desc "Map"
    since=$(adb shell date +%s | tr -d '\r')
    # Two minutes north at 250 m/s with GPS reporting the speed (486 knots), as on a phone. The place follows the clock:
    # moving it in steps made the emulator repeat a place and then leap at 500 m/s, which is rightly skipped as a jump.
    fly() {
        python3 - <<'PY'
import subprocess, time
start = time.time()
while (t := time.time() - start) < 120:
    lat = 49.1949 + t * 250 / 111320
    subprocess.run(["adb", "emu", "geo", "fix", "-122.8490", f"{lat:.6f}", "0", "10", "486"], stdout=subprocess.DEVNULL)
    time.sleep(0.2)
subprocess.run(["adb", "emu", "geo", "fix", "-122.8490", f"{lat:.6f}", "0", "10", "0"], stdout=subprocess.DEVNULL)
PY
    }
    # With the app closed the question is a notification, with it open a sheet.
    adb shell input keyevent KEYCODE_HOME
    fly &
    flying=$!
    # Recording is at every 15 s after standing still, so give it time to notice.
    sleep 45
    adb shell cmd statusbar expand-notifications
    shot 05a-flight-notification 2
    # Asked of Android itself: on screen it can be folded into one group with the recording notification.
    adb shell dumpsys notification --noredact | grep "What kind of trip is this?" > /dev/null || note "MISSING the trip type notification"
    adb shell cmd statusbar collapse
    adb shell am start -n "$PKG/.ui.MainActivity" > /dev/null 2>&1
    sleep 4
    shot 05b-flight-sheet 1
    tap text "Something else"
    shot 05b2-flight-all-modes 1
    tap text "Flight"
    shot 05b3-flight-picked 1
    wait "$flying"
    points() { adb shell "run-as $PKG sqlite3 databases/points.db '$1'" 2>&1 | tr -d '\r'; }
    fast=$(points "SELECT COUNT(*) FROM points WHERE time > ${since}000 AND lat > 49.2")
    note "flight: $fast dots kept in 120 s at 900 km/h"
    note "flight: seconds between dots, and how many: $(points "SELECT (time - (SELECT MAX(q.time) FROM points q WHERE q.time < p.time)) / 1000 AS s, COUNT(*) FROM points p WHERE time > ${since}000 AND lat > 49.2 GROUP BY s" | tr '\n' ' ')"
    # One every second once it has noticed.
    case "$fast" in
        '' | *[!0-9]*) note "MISSING the flight's dots (couldn't count them)" ;;
        *) [ "$fast" -ge 50 ] || note "MISSING the flight's dots ($fast kept)" ;;
    esac
    for _ in 1 2 3; do tap desc "Zoom out"; sleep 1; done
    shot 05c-flight-map 6
    tap desc "Timeline"
    shot 05d-flight-timeline 5
}

# Suite settings: Settings and every page inside it, Updates, About.
suite_settings() {
    # Settings: the short list, then every page inside it.
    tap desc "Settings"
    shot 06-settings 3
    tap text "Look and feel"
    shot 09b-settings-look 2
    # A tap right after Back must not reach the page that is leaving (seen in MedicRx: it changed a setting unseen). With
    # animations on, five times slower so the window is wide whatever the emulator's speed, tap where "Material expressive"
    # was while the page slides away. Its value must not change.
    read -r ex ey <<< "$(centre_of 'Material expressive')"
    expressive() { adb shell "run-as $PKG cat shared_prefs/ticker.xml" | grep -o 'name="expressive" value="[a-z]*"'; }
    if [ -n "${ex:-}" ]; then
        was=$(expressive)
        adb shell settings put global animator_duration_scale 5
        adb shell "input keyevent KEYCODE_BACK; sleep 0.3; input tap $ex $ey"
        sleep 3
        adb shell settings put global animator_duration_scale 0
        now=$(expressive)
        if [ "$was" != "$now" ]; then
            note "FAILED: a tap right after Back reached the page that was leaving (expressive: '$was' became '$now')"
            LEAKED_TAP=1
        else
            note "a tap right after Back stayed off the page that was leaving"
        fi
        # Whatever the tap did instead, start again from the settings list.
        for _ in 1 2 3; do [ -n "$(centre_of 'Look and feel')" ] && break; back; done
    else
        note "MISSING Material expressive"
        back
    fi
    # Localization (app-common): change the date format, and the date on the Settings list must follow.
    tap_scrolling text "Localization"
    shot 09c-settings-localization 2
    tap text "Date format"
    shot 09d-date-format 2
    tap text "Jan 31, 2028"
    sleep 1
    back
    sleep 1
    if [ -n "$(centre_of 'Dates as Jan 31, 2028')" ]; then
        note "the date format changed: Dates as Jan 31, 2028"
    else
        note "MISSING the new date format on the Settings list (Dates as Jan 31, 2028)"
    fi
    shot 09e-settings-dates-changed 1
    # Back to the top of the list for the next steps.
    adb shell input swipe 540 700 540 1900 300
    adb shell input swipe 540 700 540 1900 300
    sleep 1
    tap text "Recording"
    shot 07-settings-recording 3
    # The exact interval's box only shows with the automatic interval off.
    tap text "Automatic interval"
    shot 07h-settings-exact-interval 2
    tap text "Automatic interval"
    tap_scrolling text "Places"
    shot 07c-settings-places 3
    tap text "Add a place"
    shot 07i-add-a-place 4
    tap desc "Cancel"
    # The editor needs a moment to go, or it gets the Back meant for the Places page.
    sleep 2
    back
    tap_scrolling text "Battery"
    shot 08-settings-battery 3
    tap text "Battery saver"
    shot 09-battery-saver 2
    tap text "User"
    back
    back
    tap text "Map and trips"
    sleep 1
    shot 07d-settings-map-top 1
    # The Recalculate 3D routes card (scrolled into view, not run).
    # How far one swipe goes varies, so swipe until the button shows.
    for _ in 1 2 3 4; do
        read -r rx ry <<< "$(centre_of 'Recalculate everything')"
        [ -n "${rx:-}" ] && break
        adb shell input swipe 540 1700 540 700 300
        sleep 1
    done
    [ -n "${rx:-}" ] || read -r rx ry <<< "$(centre_of 'Recalculate everything')"
    if [ -n "${rx:-}" ]; then note "found Recalculate everything at $rx $ry"; else note "MISSING Recalculate everything"; fi
    shot 07b-settings-map 3
    back
    tap text "Map and trips"
    tap text "Travel modes"
    shot 07e-settings-modes 3
    tap text "Cycling"
    shot 07j-edit-mode 2
    # Don't open "Change", the colour picker: its rainbow bar crashes the emulator itself (phones draw it fine; Pulse's
    # battery graph did the same), and with the emulator gone the test hangs until the job's time is up.
    tap text "Cancel"
    # Let the edit sheet finish closing, or the first Back is spent on it and the second only leaves Travel modes.
    sleep 2
    back
    back
    tap_scrolling text "Insights"
    shot 07f-settings-insights 2
    back
    tap_scrolling text "Permissions and data"
    shot 07g-settings-permissions 3
    back
    tap_scrolling text "Updates"
    shot 10-settings-updates 4
    back

    # About: folded features, the apps list and the credit at the bottom.
    tap_scrolling text "About Location Ticker"
    shot 10c-about 4
    # "See all N features" slides up a sheet with every feature; back closes it.
    xy=$(centre_match prefix "See all")
    if [ -n "$xy" ]; then adb shell input tap $xy; note "tapped See all at $xy"; else note "MISSING \"See all\" features row"; fi
    shot 10d-about-features 2
    adb shell input swipe 540 1900 540 700 300
    shot 10d2-about-features-scrolled 2
    back
    sleep 1
    for i in 1 2 3 4 5 6; do adb shell input swipe 540 1800 540 300 300; done
    shot 10e-about-bottom 4
    back
    # The backup in Google Drive (2.88.0): the Backup page's states, from the debug build's preview (the emulator has no Google account).
    for state in OLD MOVING NOWHERE DRIVE FULL NOT_ALLOWED; do
        adb shell am start -n "$PKG/.debug.DrivePreviewActivity" --es state "$state" > /dev/null 2>&1
        low=$(echo "$state" | tr 'A-Z_' 'a-z-')
        shot "11-drive-$low" 3
        if [ "$state" = DRIVE ]; then
            adb shell input swipe 540 1900 540 600 400
            shot "11-drive-$low-storage" 2
        fi
        adb shell input keyevent KEYCODE_BACK
        sleep 1
    done
}

# Suite more: record a walk, Insights, Profile, follow me, full screen, the widget, winter, What's new.
suite_more() {
    # Record a short walk north along King George Boulevard, a fix every 2 seconds.
    tap desc "Start recording"
    for i in $(seq 0 24); do
        lat=$(python3 -c "print(f'{49.1891 + $i * 0.00012:.6f}')")
        adb emu geo fix -122.8490 "$lat" > /dev/null
        sleep 2
    done
    shot 02-recording 2


    tap desc "Map"
    sleep 2
    tap desc "Account"
    sleep 1
    tap text "Insights"
    shot 11-insights 6
    adb shell input swipe 540 1800 540 500 400
    shot 12-insights-lower 2
    adb shell input swipe 540 1800 540 500 400
    shot 13-insights-bottom 2
    back

    tap text "Profile"
    shot 14-profile 6
    # Areas: the map of explored squares, in red.
    tap text "AREAS ›"
    shot 14a-areas-map 6
    back
    # Breakdowns as a pie chart (the card is further down), then back to bars.
    tap_scrolling desc "Show as a pie chart"
    shot 14b-profile-pie 3
    tap desc "Show as bars"
    back
    back
    tap desc "Map"
    shot 15-map-after 4

    # Follow me: long-press the location button (its description starts "Go to my latest position" or "Turn map").
    # A failed dump leaves the last screen's file behind (app-common docs/CI.md trap 9): clear both first, try twice.
    rm -f "$OUT/.ui.xml"; adb shell rm -f /sdcard/ui.xml
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1 || { sleep 1; adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; }
    adb pull /sdcard/ui.xml "$OUT/.ui.xml" > /dev/null 2>&1
    read -r fx fy <<< "$(python3 -I - "$OUT/.ui.xml" <<'PY'
import re, sys, xml.etree.ElementTree as ET
try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(0)
for node in root.iter("node"):
    d = node.get("content-desc") or ""
    if "long-press to follow you" in d:
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
    )"
    if [ -n "${fx:-}" ]; then
        adb shell input swipe "$fx" "$fy" "$fx" "$fy" 900
        note "long-pressed the location button (follow me)"
        shot 15a-follow 4
        adb shell input swipe 540 1000 300 1000 300
        note "dragged the map while following (it should keep following)"
        shot 15b-follow-drag 6
        adb shell input swipe "$fx" "$fy" "$fx" "$fy" 900
        note "long-pressed it again to stop following"
    else
        note "MISSING the location button for follow me"
    fi

    # Full screen: only the compass, location, zoom, layers and full-screen buttons stay; the second shot is taken
    # mid-animation to catch the controls flying out.
    tap desc "Full screen"
    sleep 0.15
    adb exec-out screencap -p > "$OUT/16a-fullscreen-moving.png"
    shot 16-fullscreen 2
    tap desc "Exit full screen"
    shot 17-fullscreen-exit 2

    # The widget itself can't be placed here; ask for a refresh so its drawing code runs.
    adb shell am broadcast -a android.appwidget.action.APPWIDGET_UPDATE -n "$PKG/.widget.FollowWidget" > /dev/null 2>&1
    sleep 3

    # 1.x (2026-12-22): the winter switch, then What's new after an update (short, then all the notes). Pretends the
    # last version seen was 1.0.0 and opens the app again.
    adb shell am force-stop "$PKG"; sleep 1
    adb shell am start -W -n "$PKG/.ui.MainActivity" > /dev/null
    sleep 3
    shot 90-home-dock 2
    tap desc "Settings"
    tap_scrolling text "Look and feel"
    sleep 1
    WINTER_BEFORE=$(switch_state Winter)
    tap_scrolling text "Winter"
    shot 91-winter-switched 2
    WINTER_AFTER=$(switch_state Winter)
    if [ -n "$WINTER_BEFORE" ] && [ "$WINTER_BEFORE" != "$WINTER_AFTER" ]; then
        note "Winter row tap flipped the switch ($WINTER_BEFORE -> $WINTER_AFTER)"
    else
        note "MISSING Winter switch flip on row tap ($WINTER_BEFORE -> $WINTER_AFTER)"
    fi
    tap_scrolling text "Winter"
    shot 92-winter-back 2
    adb shell am force-stop "$PKG"; sleep 1
    adb shell "run-as $PKG sed -i 's|name=\"last_seen_version\">[^<]*<|name=\"last_seen_version\">1.0.0<|' shared_prefs/ticker.xml"
    adb shell am start -W -n "$PKG/.ui.MainActivity" > /dev/null
    shot 93-whats-new-short 6
    tap text "All the notes"
    shot 94-whats-new-all 3
    tap text "Got it"
    shot 95-after-whats-new 2

    # A voyage from Vancouver to Juneau yesterday, with no signal on the way: filed as Ship, it follows the shipping
    # lanes. Too long for a ferry route, so nothing is asked of the network.
    adb shell am force-stop "$PKG"; sleep 1
    ship=$(adb shell "run-as $PKG cat shared_prefs/ticker.xml" | python3 -c '
import html, re, sys
m = re.search(r"\{[^{}]*\"Ship\"[^{}]*\}", html.unescape(sys.stdin.read()))
print(re.search(r"\"id\":(\d+)", m.group()).group(1) if m else "")')
    [ -n "$ship" ] || { note "MISSING the Ship mode"; return; }
    python3 - "$ship" "$(adb shell date +%s | tr -d '\r')" > "$OUT/.ship.sql" <<'PY'
import sys
mode, now = sys.argv[1], int(sys.argv[2])
day = (now // 86400 - 1) * 86400
dots = [(3600 * 2 + i * 60, 49.29 + i * 0.002, -123.11 - i * 0.004) for i in range(4)]
dots += [(3600 * 22 + i * 60, 58.29 + i * 0.002, -134.40 - i * 0.004) for i in range(4)]
a, b = dots[0], dots[-1]
print(f"INSERT INTO trips (id, start_time, end_time, distance_m, mode, inferred_mode, confidence, needs_review, start_lat, start_lon, end_lat, end_lon) "
      f"VALUES (9000, {(day + a[0]) * 1000}, {(day + b[0]) * 1000}, 1243000, {mode}, {mode}, 1, 0, {a[1]}, {a[2]}, {b[1]}, {b[2]});")
for t, lat, lon in dots:
    print(f"INSERT INTO points (time, lat, lon, accuracy, interval_ms, mode, trip_id) VALUES ({(day + t) * 1000}, {lat:.5f}, {lon:.5f}, 8, 60000, {mode}, 9000);")
PY
    adb shell "run-as $PKG sqlite3 databases/points.db" < "$OUT/.ship.sql" 2>&1 | tee -a "$NOTES"
    rm -f "$OUT/.ship.sql"
    adb shell am start -W -n "$PKG/.ui.MainActivity" > /dev/null
    sleep 12
    path=$(adb shell "run-as $PKG sqlite3 databases/points.db 'SELECT status, length(poly), max_lat - min_lat FROM trip_paths WHERE trip_id = 9000'" 2>&1 | tr -d '\r')
    note "ship: path status, length and degrees of latitude: $path"
    case "$path" in *"|"[1-9]*"|"*) ;; *) note "MISSING the shipping lanes on the voyage" ;; esac
    tap desc "Timeline"
    sleep 2
    tap desc "Previous"
    shot 96-ship-timeline 6
}

case "$SUITE" in
    map) suite_map ;;
    timeline) suite_timeline ;;
    settings) suite_settings ;;
    more) suite_more ;;
    all) suite_map; suite_timeline; suite_settings; suite_more ;;
    *) note "Unknown suite: $SUITE"; exit 2 ;;
esac


kill "$REC" 2> /dev/null
wait "$REC" 2> /dev/null
sleep 3
adb pull /sdcard/run.mp4 "$OUT/run.mp4" > /dev/null 2>&1 && note "saved run.mp4"

# The widget's follow me button, as the widget sends it (its receiver isn't exported, so this needs a root shell):
# from the home screen it turns follow me on without opening the app (recording every second, shown in the
# notification), and the map follows when the app comes back; a second tap turns it off.
if adb root > /dev/null 2>&1; then
    sleep 3
    adb wait-for-device
    toggle() { adb shell am broadcast -a io.github.stephenjoy98.heatmap.TOGGLE_FOLLOW -n "$PKG/.widget.FollowWidget" > /dev/null 2>&1; }
    adb shell input keyevent KEYCODE_HOME
    sleep 2
    toggle
    note "widget button on the home screen: follow me on"
    sleep 4
    adb shell cmd statusbar expand-notifications
    shot 18-widget-follow-notification 3
    adb shell cmd statusbar collapse
    adb shell am start -n "$PKG/.ui.MainActivity" > /dev/null 2>&1
    note "opened the app while follow me is on"
    shot 19-widget-follow-map 5
    adb shell input keyevent KEYCODE_HOME
    sleep 2
    toggle
    note "widget button again: follow me off"
    sleep 3
    adb shell am start -n "$PKG/.ui.MainActivity" > /dev/null 2>&1
    shot 20-widget-follow-off 5
else
    note "no root shell: skipped the widget's follow me button"
fi

adb logcat -d > "$OUT/logcat.txt"
note "haptics played: $(grep -o 'Haptics *: .*' "$OUT/logcat.txt" | sed 's/.*: //' | tr -d '\r' | sort | uniq -c | awk '{printf "%s x%s, ", $2, $1}')"
case "$SUITE" in
    map | all) grep -q "Haptics *: STEP" "$OUT/logcat.txt" || note "MISSING haptic STEP (the Map colours slider)" ;;
    timeline) for kind in GRAB DROP; do grep -q "Haptics *: $kind" "$OUT/logcat.txt" || note "MISSING haptic $kind (the move handle)"; done ;;
esac
adb logcat -d -b crash > "$OUT/crash.txt"
rm -f "$OUT/.ui.xml" "$OUT/.ticker.xml"

if grep -q "Process: $PKG" "$OUT/crash.txt"; then
    note "CRASH: see crash.txt"
    exit 1
fi
if [ "${LEAKED_TAP:-0}" = 1 ]; then
    note "FAILED: see the tap after Back above"
    exit 1
fi
if ! adb shell pidof "$PKG" > /dev/null; then
    note "The app isn't running at the end of the test"
    exit 1
fi
note "No crashes"
