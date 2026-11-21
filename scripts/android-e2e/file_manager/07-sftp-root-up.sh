#!/usr/bin/env bash
# file_manager: SFTP up-navigation above the home folder to the real root.
#
# Regression surface for the absolute-SFTP-location change (2026-11-20):
# connections used to open in a home-relative model where path "" WAS the
# root, Up stopped at home and "/" was just an alias for home. Now the home
# is canonicalized to its absolute server path once per connection, so Up
# (button and back) walks home's parents up to "/", breadcrumbs above home
# show real segments, and "/" lists the server's filesystem root.
#
# Flow: wizard-connect (password leg) → home listing; BACK up to /home, BACK
# up to "/"; assert the root listing and that the Up button is GONE at "/";
# navigate back down through the entries into home; then crumb navigation:
# HOME crumb up, Up button to "/", connection crumb back to home.
#
# Postures: fold AVD, folded then unfolded passes with fold/unfold cycles;
# phone AVD, portrait then wm-size unfolded pass. The second pass relaunches
# the app and rides DataStore restore (the saved location is the absolute
# home path), which also exercises location persistence across restarts.
# Every screenshot gets the status-bar contrast assertion.
#
# Run standalone: ANDROID_SERIAL=<serial> E2E_OUT=<dir> E2E_PKG=com.connor.filemanager \
#   bash scripts/android-e2e/file_manager/07-sftp-root-up.sh
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
export PATH="/run/current-system/sw/bin:$PATH"

diag() { echo "[file_manager-rootup] $*"; }
fail() { echo "e2e: FAIL, $*" >&2; exit 1; }

type_into_field_at() { # X Y TEXT, focus field, clear, type, dismiss IME
    adb_e shell input tap "$1" "$2"; sleep 1
    for _ in $(seq 1 24); do adb_e shell input keyevent 67; done
    [ -n "$3" ] && adb_e shell input text "$3"
    adb_e shell input keyevent 4; sleep 0.5
}

shot() { # NAME, screenshot the active display + status-bar contrast assert
    e2e_shot_active_display "$1"
    e2e_assert_status_bar_legible "$E2E_OUT/$1.png" "$1"
}

# EditText centers in ONE dump, top-to-bottom order.
edit_field_centers() { # N, prints "x y" pairs for the first N EditTexts
    e2e_dump | E2E_N="$1" python3 -c '
import os, re, sys
want = int(os.environ["E2E_N"])
fields = []
for m in re.finditer(r"<node[^>]*class=\"[^\"]*EditText[^\"]*\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", sys.stdin.read()):
    x1, y1, x2, y2 = map(int, m.groups())
    fields.append(((x1 + x2) // 2, (y1 + y2) // 2))
    if len(fields) >= want:
        break
print(" ".join("%s %s" % f for f in fields))
'
}

# ---------- fixture server on host loopback :2222 ----------
port2222_open() { timeout 2 bash -c '</dev/tcp/127.0.0.1/2222' 2>/dev/null; }

# Reuse only a listener whose backing files still exist: a stale orphan from
# an older session (script/venv deleted, process alive) answers on the port
# and every assertion against it fails confusingly
# (the stale-orphan and password-leg lesson).
server_backed_by_live_files() {
    local pid script
    pid=$(pgrep -f 'sftp_server\.py' | head -1) || return 1
    [ -n "$pid" ] || return 1
    script=$(tr '\0' '\n' < "/proc/$pid/cmdline" 2>/dev/null |
        grep -E 'sftp_server\.py$' | head -1) || return 1
    [ -n "$script" ] && [ -f "$script" ]
}

ensure_sftp_fixture() {
    if port2222_open; then
        if server_backed_by_live_files; then
            diag "reusing live :2222 fixture server"
            return 0
        fi
        diag ":2222 held by a stale orphan (backing files gone), killing it"
        pkill -f 'sftp_server\.py' 2>/dev/null || true
        sleep 1
    fi
    if ! /tmp/sftpvenv-e2e/bin/python -c 'import paramiko' 2>/dev/null; then
        # The venv must IMPORT paramiko, not merely exist: a half-wiped venv
        # (bin/python present, site-packages gutted) passed the old -x check
        # and the server never came up (hit 2026-11-20 on tp).
        rm -rf /tmp/sftpvenv-e2e
        python3 -m venv /tmp/sftpvenv-e2e
        /tmp/sftpvenv-e2e/bin/pip -q install paramiko
    fi
    ASSET_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/assets" && pwd)"
    [ -f /tmp/fm-e2e/sftpkey ] || ssh-keygen -t ed25519 -N "" -f /tmp/fm-e2e/sftpkey -q
    setsid /tmp/sftpvenv-e2e/bin/python "$ASSET_DIR/sftp_server.py" \
        >/tmp/sftp_server-e2e.log 2>&1 </dev/null &
    for _ in $(seq 20); do
        port2222_open && break
        sleep 1
    done
    port2222_open || { cat /tmp/sftp_server-e2e.log >&2 || true; fail "paramiko test server did not start on :2222"; }
}

# ---------- wizard: password-auth connection ----------
connect_fixture() {
    e2e_launch "$PKG/.MainActivity"
    e2e_wait_text "Internal Memory" 30
    e2e_tap_text "Open drawer"
    e2e_wait_text "Add connection" 10
    e2e_tap_text "Add connection"
    e2e_wait_text "Type" 10
    e2e_tap_text "NEXT"
    e2e_wait_text "Server details" 10
    read -r nx1 ny1 nx2 ny2 nx3 ny3 <<< "$(edit_field_centers 3)"
    [ -n "$nx3" ] || fail "server details fields not found"
    type_into_field_at "$nx1" "$ny1" "srv-e2e"
    type_into_field_at "$nx2" "$ny2" "10.0.2.2"
    type_into_field_at "$nx3" "$ny3" "2222"
    e2e_tap_text "NEXT"
    e2e_wait_text "Username" 10
    read -r ux1 uy1 ux2 uy2 <<< "$(edit_field_centers 2)"
    type_into_field_at "$ux1" "$uy1" "demo"
    type_into_field_at "$ux2" "$uy2" "testpass"
    e2e_tap_text "NEXT"
    e2e_wait_text "Review" 10
    e2e_tap_text "CONNECT"
    # Home listing (a directory in the host user's home) + connection crumb.
    e2e_wait_text "projects" 30
    e2e_wait_text "SRV-E2E" 15
    e2e_assert_text "DEMO"   # breadcrumb shows the home's real segments
    diag "connected; absolute home listing rendered"
}

# One full up-and-down walk. Assumes the app sits on the (absolute) home
# listing. TAG names the screenshot prefix so posture passes don't overwrite.
walk_up_flow() { # TAG
    local tag="$1"
    # Up button IS available at home now (path is the absolute home, not "").
    e2e_assert_text "Up one level"
    shot "$tag-1-home"

    adb_e shell input keyevent 4; sleep 2   # back → /home
    e2e_wait_text "demo" 15
    shot "$tag-2-home-parent"

    adb_e shell input keyevent 4; sleep 2   # back → "/"
    e2e_wait_text "etc" 15                   # real filesystem root listing
    e2e_assert_text "home"
    if e2e_text_on_screen "Up one level"; then
        fail "Up button still visible at the server root"
    fi
    shot "$tag-3-root"
    diag "up-navigation above home reached / (Up stops there)"

    # Back down through the entries: / → /home → home. While the root list
    # is still scrolled to its top, so "home" is in the dump and tappable.
    e2e_tap_text "home"
    e2e_wait_text "demo" 15
    e2e_tap_text "demo"
    e2e_wait_text "projects" 15
    e2e_assert_text "DEMO"
    shot "$tag-4-back-in-home"
    diag "navigated back down into home via entries"

    # Crumb navigation above and below home.
    e2e_tap_text "HOME"                      # crumb at home → /home
    e2e_wait_text "guest" 15
    e2e_tap_text "Up one level"              # Up works above home → "/"
    e2e_wait_text "etc" 15
    # Below-fold proof of the root listing: 19 entries at "/", "usr" sorts
    # past the viewport, so scroll it into view and assert. e2e_scroll_to_text
    # only reveals items BELOW the viewport, so this must be the last thing
    # done on "/", the crumb bar (always in the dump) is what navigates next.
    e2e_scroll_to_text "usr"
    e2e_assert_text "usr"
    if e2e_text_on_screen "Up one level"; then
        fail "Up button still visible at the server root (second visit)"
    fi
    e2e_tap_text "SRV-E2E"                    # connection crumb → home
    e2e_wait_text "projects" 15
    diag "crumb navigation verified (HOME, root, connection crumb)"
}

# ---------- setup ----------
diag "granting all-files access"
adb_e shell pm clear "$PKG" >/dev/null
adb_e shell appops set --uid "$PKG" MANAGE_EXTERNAL_STORAGE allow
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
# reset any wm-size override a previous crashed run left on this AVD
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

ensure_sftp_fixture

if e2e_is_fold_avd; then
    diag "fold AVD: folded pass"
    e2e_set_posture CLOSED
    connect_fixture
    walk_up_flow "07-folded"

    diag "fold AVD: unfold cycles, then unfolded pass"
    e2e_set_posture CLOSED
    e2e_set_posture OPENED
    e2e_set_posture CLOSED
    e2e_set_posture OPENED
    adb_e shell am force-stop "$PKG"; sleep 1
    e2e_launch "$PKG/.MainActivity"
    # DataStore restore must land back on the saved absolute home.
    e2e_wait_text "projects" 30
    walk_up_flow "07-unfolded"
    e2e_set_posture CLOSED
else
    diag "phone AVD: portrait pass"
    connect_fixture
    walk_up_flow "07-portrait"

    diag "phone AVD: wm-size unfolded pass"
    adb_e shell wm size 2076x2152
    adb_e shell wm density 480
    sleep 2
    adb_e shell am force-stop "$PKG"; sleep 1
    e2e_launch "$PKG/.MainActivity"
    e2e_wait_text "projects" 30
    walk_up_flow "07-unfolded"
    adb_e shell wm size reset
    adb_e shell wm density reset
fi

diag "ALL PASS"
