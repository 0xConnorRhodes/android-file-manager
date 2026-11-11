#!/usr/bin/env bash
# file_manager: status bar icon contrast in dark mode.
#
# Regression for 2026-11-11: themes.xml hardcoded windowLightStatusBar=true,
# so in dark mode the system clock/status icons drew dark-on-dark over the
# app's dark top bar (unreadable). Forces night mode, screenshots the main
# screen (layout pass owns "readable or not"), asserts the system-recorded
# status-bar appearance flips both ways, including across a live toggle,
# which exercises the WindowCompat sync (configChanges includes uiMode, so
# there is no activity recreation on theme change).
#
# No pm clear here: after clearing app data, the package-level
# MANAGE_EXTERNAL_STORAGE op reads "default" and the root list renders
# empty even though the uid-level op is "allow" (observed 2026-11-11).
# The uppercase INTERNAL MEMORY text is on screen both at root (section
# header) and inside folders (breadcrumb), so the wait is state-proof.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
export PATH="/run/current-system/sw/bin:$PATH"

restore() { adb_e shell cmd uimode night no; }
diag() { echo "[file_manager-statusbar] $*"; }
fail() { echo "e2e: FAIL, $*" >&2; restore; exit 1; }
trap restore EXIT

adb_e shell appops set --uid "$PKG" MANAGE_EXTERNAL_STORAGE allow
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true

wait_appearance() { # +|-FLAG TIMEOUT_S, poll mLastAppearance until FLAG is (not) present
    local neg="$1" flag="${1#-}" timeout="${2:-10}" waited=0
    while true; do
        local count
        count=$(adb_e shell dumpsys window | grep "mLastAppearance=" | grep -c "$flag") || true
        if { [ "$neg" = "+$flag" ] && [ "${count:-0}" -gt 0 ]; } || \
           { [ "$neg" = "-$flag" ] && [ "${count:-0}" -eq 0 ]; }; then
            return 0
        fi
        if [ "$waited" -ge "$timeout" ]; then
            echo "e2e: timed out waiting for mLastAppearance to $([ "$neg" = "+$flag" ] && echo set || echo clear) $flag" >&2
            adb_e shell dumpsys window | grep "mLastAppearance=" >&2 || true
            return 1
        fi
        sleep 1
        waited=$((waited + 1))
    done
}

adb_e shell cmd uimode night yes
sleep 1
adb_e shell cmd uimode night yes >/dev/null # ensure applied before launch

e2e_launch "$PKG/.MainActivity"
e2e_wait_text "INTERNAL MEMORY" 30
adb_e shell dumpsys window | grep -q "mLastAppearance=" \
    || fail "mLastAppearance not in dumpsys window output, assertion would be blind"
e2e_screenshot "04-statusbar-dark"
wait_appearance -LIGHT_STATUS_BARS 10 \
    || fail "status bar still dark icons (LIGHT_STATUS_BARS set) in night mode"
diag "night mode: light status icons"

# Live-toggle path: no recreation happens, the WindowCompat SideEffect must
# flip the appearance in place.
adb_e shell cmd uimode night no
wait_appearance +LIGHT_STATUS_BARS 10 \
    || fail "status bar stayed light-icon after switching back to day mode"
e2e_screenshot "04-statusbar-day"
diag "day mode: dark status icons (live toggle, no recreation)"

diag "ALL PASS"
