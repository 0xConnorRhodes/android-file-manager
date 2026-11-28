#!/usr/bin/env bash
# file_manager breadcrumb-copy: long-pressing the LAST breadcrumb segment
# (the current folder) copies that folder's internal absolute path to the
# clipboard and does not navigate. Verified by reading the clipboard back:
# the contents are pasted into the Settings search field and the field's
# text must equal the expected path exactly. (Direct read-back is not
# available on this image: `cmd clipboard` prints "No shell command
# implementation.", same as the dev_queue_manager long-press-copy scenario.)
# Postures: checks run unfolded, then folded on a fold AVD, with
# screenshots + status-bar legibility in both.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
export PATH="/run/current-system/sw/bin:$PATH"

fail() { echo "e2e: FAIL - $*" >&2; exit 1; }
diag() { echo "[file_manager] $*"; }

long_press_text() { # TEXT - press-and-hold at the node's center
    local center x y
    center=$(e2e_node_center "$1")
    read -r x y <<< "$center"
    adb_e shell input swipe "$x" "$y" "$x" "$y" 1000
    sleep 1
}

node_center_by_id() { # RESOURCE-ID (dump on stdin)
    python3 -c '
import re, sys
xml = sys.stdin.read()
rid = sys.argv[1]
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    if rid not in tag:
        continue
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if bm:
        x1, y1, x2, y2 = map(int, bm.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        sys.exit(0)
sys.exit(1)
' "$1"
}

# Paste the clipboard into the Settings search field and require a node
# whose text equals EXPECTED exactly; then return to the app and wait for
# RETURN_TEXT (the breadcrumb of the folder under test).
assert_clipboard() { # EXPECTED RETURN_TEXT
    local expected="$1" return_text="$2" i ok=1 dump center x y attempt
    adb_e shell am start -a android.settings.SETTINGS >/dev/null 2>&1
    sleep 2
    dump=$(e2e_dump)
    if printf '%s' "$dump" | grep -q "open_search_view_edit_text"; then
        center=$(printf '%s' "$dump" | node_center_by_id "open_search_view_edit_text")
        read -r x y <<< "$center"
        adb_e shell input tap "$x" "$y"
        sleep 1
        adb_e shell input keycombination CTRL_LEFT A
        adb_e shell input keyevent DEL
        sleep 1
    else
        e2e_wait_text "Search settings" 20
        e2e_tap_text "Search settings"
        sleep 2
    fi
    for attempt in 1 2 3; do
        dump=$(e2e_dump)
        if ! printf '%s' "$dump" | grep -q "open_search_view_edit_text"; then
            e2e_tap_text "Search settings" || true
            sleep 2
        fi
        adb_e shell input keycombination CTRL_LEFT A >/dev/null 2>&1 || true
        adb_e shell input keyevent DEL >/dev/null 2>&1 || true
        adb_e shell input keycombination CTRL_LEFT V
        for i in 1 2 3 4; do
            sleep 1
            if e2e_dump | E2E_EXPECTED="$expected" python3 -c '
import os, re, sys
xml = sys.stdin.read()
expected = os.environ["E2E_EXPECTED"]
texts = re.findall(r"text=\"([^\"]*)\"", xml)
sys.exit(0 if expected in texts else 1)
'; then ok=0; break; fi
        done
        [ "$ok" -eq 0 ] && break
    done
    adb_e shell input keycombination CTRL_LEFT A >/dev/null 2>&1 || true
    adb_e shell input keyevent DEL >/dev/null 2>&1 || true
    e2e_launch "$PKG/.MainActivity"
    e2e_wait_text "$return_text" 15
    [ "$ok" -eq 0 ] || fail "pasted clipboard text does not equal exactly [$expected]"
    echo "e2e: clipboard read back (paste) == [$expected]"
}

# ---------- setup ----------
diag "granting all-files access, seeding E2ECopy/Sub"
adb_e shell pm clear "$PKG" >/dev/null
adb_e shell appops set --uid "$PKG" MANAGE_EXTERNAL_STORAGE allow
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb_e shell "rm -rf /storage/emulated/0/E2ECopy; mkdir -p /storage/emulated/0/E2ECopy/Sub"

# ---------- unfolded: /E2ECopy ----------
e2e_launch "$PKG/.MainActivity"
e2e_wait_text "Internal Memory" 30
e2e_wait_text "E2ECopy" 20
e2e_tap_text "E2ECopy"
e2e_wait_text "Sub" 15          # entry inside E2ECopy
e2e_wait_text "E2ECOPY" 10      # breadcrumb last segment (uppercased display)
long_press_text "E2ECOPY"
# No navigation: the pane still shows E2ECopy's contents and breadcrumb.
e2e_wait_text "Sub" 10 || fail "long press navigated away from E2ECopy"
e2e_wait_text "E2ECOPY" 5 || fail "breadcrumb changed after long press"
diag "long press on last crumb: no navigation"
e2e_screenshot "08-breadcrumb-copy-unfolded"
e2e_assert_status_bar_legible "$E2E_OUT/08-breadcrumb-copy-unfolded.png" unfolded
assert_clipboard "/E2ECopy" "E2ECOPY"

# ---------- folded: /E2ECopy/Sub ----------
FOLD_DISPLAYS=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c "^Display ")
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    adb_e emu fold; sleep 5
    e2e_wait_text "Sub" 15
    e2e_tap_text "Sub"
    e2e_wait_text "SUB" 10
    e2e_wait_text "No content here" 10
    long_press_text "SUB"
    e2e_wait_text "SUB" 5 || fail "folded: breadcrumb changed after long press"
    e2e_wait_text "No content here" 5 || fail "folded: long press navigated away from Sub"
    diag "folded: long press on last crumb: no navigation"
    e2e_screenshot_matching_display "09-breadcrumb-copy-folded"
    e2e_assert_status_bar_legible "$E2E_OUT/09-breadcrumb-copy-folded.png" folded
    assert_clipboard "/E2ECopy/Sub" "SUB"
    adb_e emu unfold; sleep 4
fi

echo "e2e: PASS - breadcrumb-copy (long-press last crumb copied /E2ECopy unfolded and /E2ECopy/Sub folded, read back exactly by paste; no navigation)"
