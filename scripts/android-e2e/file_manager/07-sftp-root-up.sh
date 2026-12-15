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

# BACK with retries: a bare keyevent died silently once under set -e on a
# transient adb nonzero (host load, 2026-11-21), one failed shell must not
# kill an otherwise-green scenario.
back_key() {
    local i
    for i in 1 2 3; do
        if adb_e shell input keyevent 4 >/dev/null 2>&1; then return 0; fi
        sleep 2
    done
    fail "BACK keyevent failed 3x"
}

# Critical state-transition taps: wraps e2e_tap_text's own 5 dump+tap
# attempts in 3 outer rounds, under host load uiautomator dumps can fail
# repeatedly (2026-11-22, concurrent e2e runs) and one bare call kills the
# scenario. Safe to retry: a tap only fires after the node was FOUND in a
# fresh dump, so an already-changed screen won't re-tap.
tap_retry() { # TEXT
    local i
    for i in 1 2 3; do
        if e2e_tap_text "$1"; then return 0; fi
        sleep 2
    done
    fail "could not find+tap: $1"
}

# Bare adb shell calls die silently under set -e on transient adb nonzero
# (three different call sites hit across 2026-11-21/22 runs: wm size,
# keyevent, force-stop). Retry + loud failure for every bare call left in
# this scenario.
stop_app() {
    local i
    for i in 1 2 3; do
        if adb_e shell am force-stop "$PKG" >/dev/null 2>&1; then return 0; fi
        sleep 2
    done
    fail "force-stop failed 3x"
}

launch_app() {
    local i
    for i in 1 2 3; do
        if e2e_launch "$PKG/.MainActivity"; then return 0; fi
        sleep 2
    done
    fail "activity launch failed 3x"
}

input_tap() { # X Y
    local i
    for i in 1 2 3; do
        if adb_e shell input tap "$1" "$2" >/dev/null 2>&1; then return 0; fi
        sleep 2
    done
    fail "input tap failed 3x"
}

shot() { # NAME, screenshot the active display + status-bar contrast assert
    e2e_shot_active_display "$1"
    e2e_assert_status_bar_legible "$E2E_OUT/$1.png" "$1"
}

# Pane-indicator pixel checks (Option A): the ACTIVE pane's breadcrumb bar
# fills with primaryContainer (blue-tinted: B clearly exceeds R in the light
# theme), the inactive bar stays neutral surfaceVariant gray. Crumb buttons
# are dump-located; the sample point sits inside the button's padding so the
# pixel is pure bar color, never a glyph.
bar_rgb_at_crumb() { # PNG CRUMB, prints "R G B"
    # Sample 8px ABOVE the crumb's top edge, on its center x: the dump may
    # locate the padded TextButton or the inner Text node (both observed),
    # and in the latter case x1+6 lands inside a glyph, but the bar Surface
    # spans well past the text vertically, so by1-8 is blank bar color in
    # both shapes. (x1+6 sampling passed 3 runs by glyph-shape luck, then
    # bit: 2026-11-21.)
    read -r bx1 by1 bx2 by2 <<< "$(e2e_node_bounds "$2")"
    e2e_pixel_rgb "$1" $(((bx1 + bx2) / 2)) $((by1 - 8))
}

assert_bar_neutral() { # PNG CRUMB, bar must be unchanged surfaceVariant
    local png="$1" crumb="$2" rgb r g b d1 d2
    rgb=$(bar_rgb_at_crumb "$png" "$crumb")
    read -r r g b <<< "$rgb"
    d1=$((r - g)); [ $d1 -lt 0 ] && d1=$((-d1))
    d2=$((g - b)); [ $d2 -lt 0 ] && d2=$((-d2))
    { [ "$d1" -le 6 ] && [ "$d2" -le 6 ]; } \
        || fail "bar must stay neutral in single-pane/folded (rgb $rgb): $png"
}

assert_pane_fills() { # PNG ACTIVE_CRUMB INACTIVE_CRUMB
    local png="$1" ac="$2" ic="$3" rgb r g b d1 d2
    rgb=$(bar_rgb_at_crumb "$png" "$ac")
    read -r r g b <<< "$rgb"
    [ $((b - r)) -ge 10 ] || fail "active pane bar not filled (rgb $rgb): $png"
    rgb=$(bar_rgb_at_crumb "$png" "$ic")
    read -r r g b <<< "$rgb"
    d1=$((r - g)); [ $d1 -lt 0 ] && d1=$((-d1))
    d2=$((g - b)); [ $d2 -lt 0 ] && d2=$((-d2))
    { [ "$d1" -le 6 ] && [ "$d2" -le 6 ]; } \
        || fail "inactive pane bar must stay surfaceVariant (rgb $rgb): $png"
}

# Dual-pane fill-follows-focus walk: left pane (SFTP) starts active; tap a
# right-pane row and the fill must move right; tap a left-pane row and it
# must move back. Only valid in an UNFOLDED (dual-pane) posture with the
# left pane on srv-e2e and the right pane on local root.
pane_fill_flow() { # TAG
    local tag="$1"
    e2e_assert_text "SRV-E2E"
    e2e_assert_text "INTERNAL MEMORY"
    shot "$tag-pane-a-left-active"
    assert_pane_fills "$E2E_OUT/$tag-pane-a-left-active.png" "SRV-E2E" "INTERNAL MEMORY"
    tap_retry "Download"                     # right-pane row → active moves right
    sleep 2
    shot "$tag-pane-b-right-active"
    assert_pane_fills "$E2E_OUT/$tag-pane-b-right-active.png" "INTERNAL MEMORY" "SRV-E2E"
    tap_retry "projects"                        # left-pane row → active moves back
    sleep 2
    shot "$tag-pane-c-left-again"
    assert_pane_fills "$E2E_OUT/$tag-pane-c-left-again.png" "SRV-E2E" "INTERNAL MEMORY"
    diag "pane indicator: fill follows the active pane both ways"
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
    mkdir -p /tmp/fm-e2e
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
    launch_app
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

    back_key
    e2e_wait_text "demo" 15
    shot "$tag-2-home-parent"

    back_key
    e2e_wait_text "etc" 15                   # real filesystem root listing
    e2e_assert_text "home"
    if e2e_text_on_screen "Up one level"; then
        fail "Up button still visible at the server root"
    fi
    shot "$tag-3-root"
    diag "up-navigation above home reached / (Up stops there)"

    # Back down through the entries: / → /home → home. While the root list
    # is still scrolled to its top, so "home" is in the dump and tappable.
    tap_retry "home"
    e2e_wait_text "demo" 15
    tap_retry "demo"
    e2e_wait_text "projects" 15
    e2e_assert_text "DEMO"
    shot "$tag-4-back-in-home"
    diag "navigated back down into home via entries"

    # Crumb navigation above and below home.
    tap_retry "HOME"                      # crumb at home → /home
    e2e_wait_text "guest" 15
    tap_retry "Up one level"              # Up works above home → "/"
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
    tap_retry "SRV-E2E"                    # connection crumb → home
    e2e_wait_text "projects" 15
    diag "crumb navigation verified (HOME, root, connection crumb)"
}

# Top-bar half taps (v20): in the dual-pane layout, tapping the bar's empty
# background focuses the pane on that side; the title follows the focus; and
# the real controls (drawer, refresh, overflow) keep priority, they work
# WITHOUT moving focus. Assumes pane_fill_flow's end state: left pane in the
# SFTP projects folder (title "projects"), right pane in local Download.
bar_focus_flow() { # TAG
    local tag="$1" w h tx1 ty1 tx2 ty2 ty
    read -r w h <<< "$(e2e_disp_size)"
    case $w in ''|*[!0-9]*) fail "bad display width from wm size: [$w]" ;; esac
    read -r tx1 ty1 tx2 ty2 <<< "$(e2e_node_bounds "projects")"   # active title anchors the bar y
    ty=$(((ty1 + ty2) / 2))
    input_tap $((w * 3 / 4)) "$ty"   # right-half background → focus right
    sleep 2
    shot "$tag-bar-right-focus"
    assert_pane_fills "$E2E_OUT/$tag-bar-right-focus.png" "INTERNAL MEMORY" "SRV-E2E"
    e2e_assert_text "Download"                    # title followed the focus
    input_tap $((w / 3)) "$ty"       # left-half background → focus left
    sleep 2
    shot "$tag-bar-left-focus"
    assert_pane_fills "$E2E_OUT/$tag-bar-left-focus.png" "SRV-E2E" "INTERNAL MEMORY"
    e2e_assert_text "projects"

    diag "top bar: half taps move the focus"
    # Re-focus right, then exercise every control: each must work WITHOUT
    # stealing the focus (fill stays right, title stays Download).
    input_tap $((w * 3 / 4)) "$ty"; sleep 2
    e2e_assert_text "Download"
    tap_retry "Open drawer"
    e2e_wait_text "Add connection" 10
    back_key; sleep 1.5
    e2e_wait_text "Download" 10
    shot "$tag-bar-after-drawer"
    assert_pane_fills "$E2E_OUT/$tag-bar-after-drawer.png" "INTERNAL MEMORY" "SRV-E2E"
    tap_retry "Refresh"; sleep 2
    shot "$tag-bar-after-refresh"
    assert_pane_fills "$E2E_OUT/$tag-bar-after-refresh.png" "INTERNAL MEMORY" "SRV-E2E"
    e2e_assert_text "Download"
    tap_retry "More options"
    e2e_wait_text "New folder" 10
    back_key; sleep 1.5
    shot "$tag-bar-after-overflow"
    assert_pane_fills "$E2E_OUT/$tag-bar-after-overflow.png" "INTERNAL MEMORY" "SRV-E2E"
    e2e_assert_text "Download"
    diag "top bar: drawer/refresh/overflow work without stealing focus"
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

# Display override with verification: a bare `wm size` once failed silently
# under set -e (transient adb nonzero, 2026-11-21 phone run) and the
# scenario died with no message. Retry, then READ BACK the override.
set_display_override() { # WxH DENSITY
    local want="$1" dens="$2" i
    for i in 1 2 3; do
        if adb_e shell wm size "$want" >/dev/null 2>&1 \
            && adb_e shell wm density "$dens" >/dev/null 2>&1 \
            && adb_e shell wm size 2>/dev/null | grep -q "Override size: $want"; then
            return 0
        fi
        sleep 2
    done
    fail "display override $want/$dens did not take effect"
}

if e2e_is_fold_avd; then
    diag "fold AVD: folded pass"
    e2e_set_posture CLOSED
    connect_fixture
    walk_up_flow "07-folded"
    # Folded single-pane: the bar must be unchanged (no indicator in the pager).
    assert_bar_neutral "$E2E_OUT/07-folded-4-back-in-home.png" "SRV-E2E"
    # Folded top bar behaves as today: controls work, no focus zones.
    # (Settle first: right after 06's heavy matrix the emulator can be busy
    # enough that uiautomator dumps fail for several seconds straight.)
    diag "folded: top bar controls"
    sleep 3
    tap_retry "Refresh"; sleep 2
    e2e_wait_text "demo" 30
    tap_retry "More options"
    e2e_wait_text "New folder" 30
    back_key; sleep 1.5
    e2e_assert_text "demo"

    diag "fold AVD: unfold cycles, then unfolded pass"
    e2e_set_posture CLOSED
    e2e_set_posture OPENED
    e2e_set_posture CLOSED
    e2e_set_posture OPENED
    stop_app; sleep 1
    launch_app
    # DataStore restore must land back on the saved absolute home.
    e2e_wait_text "projects" 30
    walk_up_flow "07-unfolded"
    pane_fill_flow "07-unfolded"
    bar_focus_flow "07-unfolded"
    e2e_set_posture CLOSED
else
    diag "phone AVD: portrait pass"
    connect_fixture
    walk_up_flow "07-portrait"
    # Single-pane pager: bar unchanged (no indicator when there is no
    # inactive pane to contrast with).
    assert_bar_neutral "$E2E_OUT/07-portrait-4-back-in-home.png" "SRV-E2E"

    diag "phone AVD: wm-size unfolded pass"
    set_display_override 2076x2152 480
    sleep 2
    stop_app; sleep 1
    e2e_launch "$PKG/.MainActivity"
    e2e_wait_text "projects" 30
    walk_up_flow "07-unfolded"
    # 2076px at 480dpi is 692dp, still under the 700dp two-pane breakpoint,
    # so this posture is single-pane: the bar must stay neutral.
    assert_bar_neutral "$E2E_OUT/07-unfolded-4-back-in-home.png" "SRV-E2E"

    diag "phone AVD: wm-size dual-pane pass (390dpi = 851dp, over the breakpoint)"
    # The real unfolded inner display is 2076x2152 @390dpi; reproducing that
    # density makes the fake posture render the actual dual-pane layout so
    # the Option A indicator is exercised on the phone AVD too.
    set_display_override 2076x2152 390
    sleep 2
    stop_app; sleep 1
    launch_app
    e2e_wait_text "projects" 30
    pane_fill_flow "07-dualpane"
    bar_focus_flow "07-dualpane"
    adb_e shell wm size reset || true
    adb_e shell wm density reset || true
    adb_e shell wm size 2>/dev/null | grep -q "Override size" && fail "wm-size override survived reset" || true
fi

diag "ALL PASS"
