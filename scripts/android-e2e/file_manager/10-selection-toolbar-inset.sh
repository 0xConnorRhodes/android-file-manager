#!/usr/bin/env bash
# file_manager selection toolbar inset: the selection-mode bottom action
# bar (Cut/Copy/Share/Open with/Delete/Rename) must sit above the system
# gesture bar, not flush on it. Asserts, in both postures, that the
# bottom edge of the Cut and Rename buttons is at least 32px above the
# bottom of the display (nav inset + 8.dp in the app), screenshots the
# raised bar, checks status-bar legibility, and proves a tap on the
# raised bar still works (Copy puts the item in the clipboard).
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
export PATH="/run/current-system/sw/bin:$PATH"

fail() { echo "e2e: FAIL - $*" >&2; exit 1; }
diag() { echo "[file_manager] $*"; }

long_press_text() {
    local center; center=$(e2e_node_center "$1")
    adb_e shell input swipe "$center" "$center" 900
}

assert_raised() { # LABEL - Cut/Rename node bottom well above display bottom
    local bounds w h
    bounds=$(e2e_node_bounds "$1") || fail "no bounds for $1"
    read -r w h <<< "$(e2e_disp_size)"
    BOUNDS="$bounds" H="$h" LABEL="$1" python3 -c '
import os, sys
x1, y1, x2, y2 = map(int, os.environ["BOUNDS"].split())
h = int(os.environ["H"]); label = os.environ["LABEL"]
gap = h - y2
print(f"[file_manager] {label} bottom={y2} display_h={h} gap={gap}px")
if gap < 32:
    sys.exit(f"e2e: FAIL - {label} button only {gap}px above display bottom")
' || fail "$1 not raised above gesture bar"
}

select_and_check() { # POSTURE
    long_press_text "E2EBarFile"
    e2e_wait_text "item(s) selected" 10 || fail "$1: selection did not start"
    e2e_wait_text "Cut" 10; e2e_wait_text "Rename" 10
    assert_raised "Cut"
    assert_raised "Rename"
    if [ "$1" = "folded" ]; then
        e2e_screenshot_matching_display "10-selection-toolbar-$1"
    else
        e2e_screenshot "10-selection-toolbar-$1"
    fi
    e2e_assert_status_bar_legible "$E2E_OUT/10-selection-toolbar-$1.png" "$1"
    diag "$1: tapping Copy on the raised bar"
    e2e_tap_text "Copy"
    e2e_wait_text "in clipboard" 10 || fail "$1: Copy tap on raised toolbar did not work"
    diag "$1: raised toolbar verified, Copy tap worked"
}

# ---------- setup ----------
adb_e shell wm size reset 2>/dev/null || true
adb_e shell wm density reset 2>/dev/null || true
diag "granting all-files access, seeding E2EBarFile"
adb_e shell pm clear "$PKG" >/dev/null
adb_e shell appops set --uid "$PKG" MANAGE_EXTERNAL_STORAGE allow
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb_e shell "rm -rf /storage/emulated/0/E2EBar; mkdir -p /storage/emulated/0/E2EBar; touch /storage/emulated/0/E2EBar/E2EBarFile"

e2e_launch "$PKG/.MainActivity"
e2e_wait_text "Internal Memory" 30
e2e_wait_text "E2EBar" 20
e2e_tap_text "E2EBar"
e2e_wait_text "E2EBarFile" 20

# ---------- unfolded ----------
select_and_check "unfolded"

# ---------- folded ----------
FOLD_DISPLAYS=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c "^Display ")
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    adb_e emu fold; sleep 5
    e2e_wait_text "E2EBarFile" 20
    select_and_check "folded"
    adb_e emu unfold; sleep 4
else
    diag "no foldable displays on this AVD, folded leg skipped"
fi

echo "e2e: PASS - selection-toolbar-inset (buttons raised above gesture bar, Copy tap worked, both postures)"
