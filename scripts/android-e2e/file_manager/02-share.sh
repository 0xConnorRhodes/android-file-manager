#!/usr/bin/env bash
# file_manager: Share action end-to-end.
#
# Long-press one file → Share is offered in the selection bar; long-press a
# second → still offered (multi-select path); tapping Share opens the system
# share sheet (chooser shows the title the app passed, "Share 2 files");
# back dismisses it without sharing and the selection survives.
#
# Assertions are dump-based (lib.sh); screenshots land in $E2E_OUT for the
# layout pass.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
export PATH="/run/current-system/sw/bin:$PATH"

diag() { echo "[file_manager] $*"; }
fail() { echo "e2e: FAIL, $*" >&2; exit 1; }

long_press_text() { # TEXT, press-and-hold at the node's center
    local center; center=$(e2e_node_center "$1")
    adb_e shell input swipe "$center" "$center" 900
}

# ---------- setup ----------
diag "granting all-files access + pushing share fixtures"
# Fresh app state every run: panel locations persist in DataStore, so a
# reused AVD would relaunch straight into the previous folder.
adb_e shell pm clear "$PKG" >/dev/null
adb_e shell appops set --uid "$PKG" MANAGE_EXTERNAL_STORAGE allow
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
printf 'share fixture one\n' | adb_e shell 'cat > /storage/emulated/0/Download/share-one.txt'
printf 'share fixture two\n' | adb_e shell 'cat > /storage/emulated/0/Download/share-two.txt'

# ---------- selection + share ----------
e2e_launch "$PKG/.MainActivity"
e2e_wait_text "Internal Memory" 30
e2e_tap_text "Download"
e2e_wait_text "share-one.txt" 20
e2e_wait_text "share-two.txt" 10

diag "long-press one file → Share offered"
long_press_text "share-one.txt"
e2e_wait_text "item(s) selected" 10
e2e_assert_text "Share"
e2e_screenshot "01-share-offered-single"

diag "long-press a second file → Share still offered"
long_press_text "share-two.txt"
e2e_wait_text "2 item(s) selected" 10
e2e_assert_text "Share"
e2e_screenshot "02-share-offered-multi"

diag "tap Share → system share sheet (chooser) appears"
e2e_tap_text "Share"
# API 35's chooser (com.android.intentresolver) renders its own headline
# from the payload, "Sharing 2 files" proves the sheet got both streams;
# the app-passed title is ignored on this OS level.
e2e_wait_text "Sharing 2 files" 20
e2e_screenshot "03-share-sheet"

diag "dismiss the sheet without sending"
adb_e shell input keyevent 4
e2e_wait_text "2 item(s) selected" 15
e2e_wait_text "share-one.txt" 15
e2e_screenshot "04-dismissed-back-to-selection"

adb_e shell rm -f /storage/emulated/0/Download/share-one.txt /storage/emulated/0/Download/share-two.txt

diag "ALL PASS"
