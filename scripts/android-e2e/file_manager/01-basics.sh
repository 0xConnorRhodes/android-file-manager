#!/usr/bin/env bash
# file_manager: core flows end-to-end on a fresh AVD.
#
# 1. Local: list storage, create a folder via the overflow menu, select it
#    (long-press), copy, paste into Download from the second panel.
# 2. Remote: create an SFTP connection to the host loopback (10.0.2.2:2222,
#    served by a paramiko test server this script bootstraps) and assert the
#    remote home listing renders.
#
# Assertions are dump-based (lib.sh); screenshots land in $E2E_OUT for the
# layout pass.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
export PATH="/run/current-system/sw/bin:$PATH"

port2222_open() { timeout 2 bash -c '</dev/tcp/127.0.0.1/2222' 2>/dev/null && return 0 || return 1; }

diag() { echo "[file_manager] $*"; }
fail() { echo "e2e: FAIL, $*" >&2; exit 1; }

long_press_text() { # TEXT, press-and-hold at the node's center
    local center; center=$(e2e_node_center "$1")
    adb_e shell input swipe "$center" "$center" 900
}

type_into_field_at() { # X Y TEXT, focus field, clear, type, dismiss IME
    adb_e shell input tap "$1" "$2"; sleep 1
    for _ in $(seq 1 24); do adb_e shell input keyevent 67; done
    [ -n "$3" ] && adb_e shell input text "$3"
    adb_e shell input keyevent 4; sleep 0.5
}

# ---------- setup ----------
diag "granting all-files access"
# Fresh app state every run: panel locations persist in DataStore, so a
# reused AVD would relaunch straight into the previous folder and the
# "Internal Memory" title wait below would never see the root.
adb_e shell pm clear "$PKG" >/dev/null
adb_e shell appops set --uid "$PKG" MANAGE_EXTERNAL_STORAGE allow
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb_e shell "rm -rf /storage/emulated/0/E2EDir /storage/emulated/0/Download/E2EDir \
    '/storage/emulated/0/E2EDir (1)'"  # stale conflict-rename leftovers grow
                                      # the root list and push "Music" below
                                      # the fold for later scenarios' taps
                                      # (single string: adb joins argv, so the
                                      # parens must be quoted REMOTELY too)

# ---------- part 1: local flows ----------
e2e_launch "$PKG/.MainActivity"
e2e_wait_text "Internal Memory" 30
e2e_wait_text "Download" 20

diag "create folder via overflow menu"
e2e_tap_text "More options"
e2e_wait_text "New folder" 10
e2e_tap_text "New folder"
e2e_wait_text "Create" 10
# NameDialog: single EditText, prefilled "New folder"
read -r fx fy <<< "$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
for m in re.finditer(r"<node[^>]*class=\"[^\"]*EditText[^\"]*\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", xml):
    x1, y1, x2, y2 = map(int, m.groups())
    print((x1 + x2) // 2, (y1 + y2) // 2)
    break
')"
type_into_field_at "$fx" "$fy" "E2EDir"
e2e_tap_text "Create"
e2e_wait_text "E2EDir" 15
[ "$(adb_e shell test -d /storage/emulated/0/E2EDir && echo yes)" = "yes" ] \
    || fail "E2EDir not on disk at storage root"
diag "folder created on disk"

diag "select + copy"
long_press_text "E2EDir"
e2e_wait_text "item(s) selected" 10
e2e_tap_text "Copy"
e2e_wait_text "in clipboard" 10

diag "second panel → paste (conflict-renamed)"
adb_e shell input swipe 950 1200 100 1200 300; sleep 1.5
e2e_wait_text "Internal Memory" 15
e2e_wait_text "in clipboard" 10 || fail "clipboard chip lost across panels"
e2e_tap_text "Paste"
e2e_wait_text "E2EDir (1)" 20
[ "$(adb_e shell "test -d '/storage/emulated/0/E2EDir (1)' && echo yes")" = "yes" ] \
    || fail "E2EDir (1) not pasted on disk"
diag "cross-panel copy verified on disk (conflict rename)"

e2e_screenshot "01-local-flows-done"

# ---------- part 2: SFTP ----------
diag "bootstrap paramiko sftp test server on host loopback :2222"
if ! port2222_open; then
    [ -x /tmp/sftpvenv-e2e/bin/python ] || {
        python3 -m venv /tmp/sftpvenv-e2e
        /tmp/sftpvenv-e2e/bin/pip -q install paramiko
    }
    ASSET_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/assets" && pwd)"
    mkdir -p /tmp/fm-e2e
    [ -f /tmp/fm-e2e/sftpkey ] || ssh-keygen -t ed25519 -N "" -f /tmp/fm-e2e/sftpkey -q
    setsid /tmp/sftpvenv-e2e/bin/python "$ASSET_DIR/sftp_server.py" \
        >/tmp/sftp_server-e2e.log 2>&1 </dev/null &
    for _ in $(seq 20); do
        ss -tln 2>/dev/null | grep -q ":2222 " && break
        sleep 1
    done
fi
port2222_open || fail "paramiko test server did not start on :2222"

diag "new connection wizard → SFTP"
e2e_tap_text "Open drawer"
e2e_wait_text "Add connection" 10
e2e_tap_text "Add connection"
e2e_wait_text "Type" 10
e2e_tap_text "NEXT"
e2e_wait_text "Server details" 10
# Three EditTexts in order: display name, host, port
read -r nx1 ny1 nx2 ny2 nx3 ny3 <<< "$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
fields = []
for m in re.finditer(r"<node[^>]*class=\"[^\"]*EditText[^\"]*\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", xml):
    x1, y1, x2, y2 = map(int, m.groups())
    fields.append(((x1 + x2) // 2, (y1 + y2) // 2))
print(" ".join("%s %s" % f for f in fields[:3]))
')"
[ -n "$nx3" ] || fail "server details fields not found"
type_into_field_at "$nx1" "$ny1" "srv-e2e"
type_into_field_at "$nx2" "$ny2" "10.0.2.2"
type_into_field_at "$nx3" "$ny3" "2222"
e2e_tap_text "NEXT"
e2e_wait_text "Username" 10
read -r ux1 uy1 ux2 uy2 <<< "$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
fields = []
for m in re.finditer(r"<node[^>]*class=\"[^\"]*EditText[^\"]*\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", xml):
    x1, y1, x2, y2 = map(int, m.groups())
    fields.append(((x1 + x2) // 2, (y1 + y2) // 2))
print(" ".join("%s %s" % f for f in fields[:2]))
')"
type_into_field_at "$ux1" "$uy1" "demo"
type_into_field_at "$ux2" "$uy2" "testpass"
e2e_tap_text "NEXT"
e2e_wait_text "Review" 10
e2e_tap_text "CONNECT"
e2e_wait_text "projects" 30   # a directory in the fixture home listing
e2e_wait_text "SRV-E2E" 15  # breadcrumb = connection display name (uppercased)
diag "SFTP connected and remote listing rendered"

e2e_screenshot "02-sftp-remote-listing"

# ---------- part 3: key auth (OpenSSH V1 container, the Termux-style key) ----------
diag "second connection: SSH key auth via key file"
# Dump-and-tap with retries: the wait+tap pair races the dump (known flake).
e2e_tap_retry() { # TEXT, up to 10 fresh dump+tap attempts
    local i center
    for i in $(seq 10); do
        if center=$(e2e_node_center "$1" 2>/dev/null); then
            adb_e shell input tap $center
            sleep 1.5
            return 0
        fi
        sleep 2
    done
    e2e_dump > "$E2E_OUT/last-tap-miss.xml" || true
    fail "could not find+tap: $1"
}
adb_e push /tmp/fm-e2e/sftpkey /sdcard/Download/sftpkey
e2e_tap_retry "More options"
e2e_wait_text "New connection" 10
e2e_tap_retry "New connection"
e2e_wait_text "Type" 10
e2e_tap_text "NEXT"
e2e_wait_text "Server details" 10
read -r kx1 ky1 kx2 ky2 kx3 ky3 <<< "$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
fields = []
for m in re.finditer(r"<node[^>]*class=\"[^\"]*EditText[^\"]*\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", xml):
    x1, y1, x2, y2 = map(int, m.groups())
    fields.append(((x1 + x2) // 2, (y1 + y2) // 2))
print(" ".join("%s %s" % f for f in fields[:3]))
')"
type_into_field_at "$kx1" "$ky1" "srv-key"
type_into_field_at "$kx2" "$ky2" "10.0.2.2"
type_into_field_at "$kx3" "$ky3" "2222"
e2e_tap_text "NEXT"
e2e_tap_retry "NEXT"
e2e_wait_text "SSH private key" 10
e2e_tap_retry "SSH private key"
e2e_wait_text "Load from file" 10 || { e2e_dump > "$E2E_OUT/auth-step-debug.xml"; fail "auth step did not switch to key mode"; }
# username is the first EditText, then load the key from the SAF picker
read -r ux uy <<< "$(e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
for m in re.finditer(r"<node[^>]*class=\"[^\"]*EditText[^\"]*\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", xml):
    x1, y1, x2, y2 = map(int, m.groups())
    print((x1 + x2) // 2, (y1 + y2) // 2)
    break
')"
type_into_field_at "$ux" "$uy" "demo"
e2e_tap_retry "Load from file"
sleep 2
# SAF: land on the Downloads view (remembered or via roots), then SCROLL —
# sftpkey sorts to the bottom of the grid (push preserves the host file's
# old mtime), so it's below the fold on a fresh picker
if ! e2e_wait_text "sftpkey" 8; then
    e2e_tap_retry "Show roots" || true
    sleep 1
    e2e_tap_retry "Downloads" || true
    e2e_wait_text "Downloads" 15
fi
e2e_scroll_to_text "sftpkey"
e2e_tap_retry "sftpkey"
e2e_tap_retry "NEXT"
e2e_wait_text "Review" 10
e2e_tap_retry "CONNECT"
e2e_wait_text "projects" 30
e2e_wait_text "SRV-KEY" 15
diag "key auth connected (OpenSSH V1 container parsed)"

e2e_screenshot "03-key-auth-remote"

diag "ALL PASS"
