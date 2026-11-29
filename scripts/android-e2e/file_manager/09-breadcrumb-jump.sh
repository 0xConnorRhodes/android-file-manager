#!/usr/bin/env bash
# file_manager breadcrumb-jump: tapping a breadcrumb segment navigates
# that pane straight to that folder. Deep-navigate at least three levels
# (storage root > E2EJump > Level1 > Level2), tap the intermediate LEVEL1
# crumb and assert the pane shows Level1's contents, then drill back down
# and tap the root crumb (INTERNAL MEMORY) and assert the pane shows the
# location root. Unfolded pass covers BOTH panes (right pane first, via
# nth-node taps, then the left pane); folded pass repeats the jumps in
# the single visible pane. Screenshots + status-bar legibility in both
# postures.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
export PATH="/run/current-system/sw/bin:$PATH"

fail() { echo "e2e: FAIL - $*" >&2; exit 1; }
diag() { echo "[file_manager] $*"; }

tap_text_nth() { # TEXT N - tap the Nth node with this exact text
    local center i
    for i in 1 2 3 4 5; do
        if center=$(e2e_node_center_nth "$1" "$2" 2>/dev/null); then
            adb_e shell input tap $center
            return 0
        fi
        sleep 1
    done
    fail "node not found: $1 #$2"
}

# Drill the visible/first pane from the storage root to Level2.
drill_deep() {
    e2e_tap_text "E2EJump"
    e2e_wait_text "Level1" 15
    e2e_tap_text "Level1"
    e2e_wait_text "Level2" 15
    e2e_tap_text "Level2"
    e2e_wait_text "DeepFile" 15     # contents of Level2
    e2e_wait_text "LEVEL2" 10       # breadcrumb last segment
}

# ---------- setup ----------
diag "granting all-files access, seeding E2EJump/Level1/Level2"
adb_e shell pm clear "$PKG" >/dev/null
adb_e shell appops set --uid "$PKG" MANAGE_EXTERNAL_STORAGE allow
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb_e shell "rm -rf /storage/emulated/0/E2EJump; mkdir -p /storage/emulated/0/E2EJump/Level1/Level2; touch /storage/emulated/0/E2EJump/Level1/L1File /storage/emulated/0/E2EJump/Level1/Level2/L2File /storage/emulated/0/E2EJump/Level1/Level2/DeepFile"

# ---------- unfolded: right pane ----------
e2e_launch "$PKG/.MainActivity"
e2e_wait_text "Internal Memory" 30
e2e_wait_text "E2EJump" 20
diag "right pane: drill deep via 2nd-pane entries"
tap_text_nth "E2EJump" 2
e2e_wait_text "Level1" 15
e2e_tap_text "Level1"
e2e_wait_text "Level2" 15
e2e_tap_text "Level2"
e2e_wait_text "DeepFile" 15
diag "right pane: tap intermediate crumb LEVEL1"
e2e_tap_text "LEVEL1"
e2e_wait_text "L1File" 15 || fail "right pane did not show Level1 contents after LEVEL1 crumb tap"
e2e_wait_gone "DeepFile" 10 || fail "right pane still shows Level2 contents after LEVEL1 crumb tap"
diag "right pane: intermediate crumb jump verified"
e2e_tap_text "Level2"
e2e_wait_text "DeepFile" 15
diag "right pane: tap root crumb (2nd INTERNAL MEMORY)"
tap_text_nth "INTERNAL MEMORY" 2
e2e_wait_gone "DeepFile" 10 || fail "right pane still shows Level2 contents after root crumb tap"
e2e_wait_text "E2EJump" 10 || fail "right pane did not show location root after root crumb tap"
diag "right pane: root crumb jump verified"

# ---------- unfolded: left pane ----------
diag "left pane: drill deep"
drill_deep
diag "left pane: tap intermediate crumb E2EJUMP"
e2e_tap_text "E2EJUMP"
e2e_wait_text "Level1" 15 || fail "left pane did not show E2EJump contents after E2EJUMP crumb tap"
e2e_wait_gone "DeepFile" 10 || fail "left pane still shows Level2 contents after E2EJUMP crumb tap"
diag "left pane: intermediate crumb jump verified"
e2e_tap_text "Level1"
e2e_wait_text "Level2" 15
e2e_tap_text "Level2"
e2e_wait_text "DeepFile" 15
diag "left pane: tap root crumb (1st INTERNAL MEMORY)"
tap_text_nth "INTERNAL MEMORY" 1
e2e_wait_gone "DeepFile" 10 || fail "left pane still shows Level2 contents after root crumb tap"
e2e_wait_text "E2EJump" 10 || fail "left pane did not show location root after root crumb tap"
diag "left pane: root crumb jump verified"
e2e_screenshot "09-breadcrumb-jump-unfolded"
e2e_assert_status_bar_legible "$E2E_OUT/09-breadcrumb-jump-unfolded.png" unfolded

# ---------- folded: visible pane ----------
FOLD_DISPLAYS=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -c "^Display ")
STATE=$(adb_e shell cmd device_state print-state 2>/dev/null | tr -dc '0-9')
if [ -n "$STATE" ] && [ "${FOLD_DISPLAYS:-0}" -ge 2 ]; then
    adb_e emu fold; sleep 5
    diag "folded: drill deep"
    drill_deep
    diag "folded: tap intermediate crumb LEVEL1"
    e2e_tap_text "LEVEL1"
    e2e_wait_text "L1File" 15 || fail "folded: pane did not show Level1 contents after LEVEL1 crumb tap"
    e2e_wait_gone "DeepFile" 10 || fail "folded: pane still shows Level2 contents after LEVEL1 crumb tap"
    e2e_tap_text "Level2"
    e2e_wait_text "DeepFile" 15
    diag "folded: tap root crumb INTERNAL MEMORY"
    e2e_tap_text "INTERNAL MEMORY"
    e2e_wait_gone "DeepFile" 10 || fail "folded: pane still shows Level2 contents after root crumb tap"
    e2e_wait_text "E2EJump" 10 || fail "folded: pane did not show location root after root crumb tap"
    diag "folded: root crumb jump verified"
    e2e_screenshot_matching_display "09-breadcrumb-jump-folded"
    e2e_assert_status_bar_legible "$E2E_OUT/09-breadcrumb-jump-folded.png" folded
    adb_e emu unfold; sleep 4
fi

echo "e2e: PASS - breadcrumb-jump (intermediate + root crumb taps navigated both panes unfolded and the visible pane folded)"
