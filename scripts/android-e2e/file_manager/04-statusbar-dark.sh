#!/usr/bin/env bash
# file_manager: status bar icon contrast in dark mode.
#
# Regression for 2026-11-11: themes.xml hardcoded windowLightStatusBar=true,
# so in dark mode the system clock/status icons drew dark-on-dark over the
# app's dark top bar (unreadable). Forces night mode, screenshots the main
# screen (layout pass owns "readable or not"), checks the system's recorded
# status-bar appearance, then restores day mode.
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
export PATH="/run/current-system/sw/bin:$PATH"

restore() { adb_e shell cmd uimode night no; }
fail() { echo "e2e: FAIL, $*" >&2; restore; exit 1; }
trap restore EXIT

adb_e shell cmd uimode night yes
adb_e shell cmd uimode night yes >/dev/null # ensure applied before launch

e2e_launch "$PKG/.MainActivity"
e2e_wait_text "Internal Memory" 30
e2e_screenshot "04-statusbar-dark"

# The system records the status-bar icon appearance per window:
# appearsLight=false means light icons (what dark mode needs).
if adb_e shell dumpsys window | grep -q "appearsLight=true"; then
    fail "status bar still set to dark icons (appearsLight=true) in night mode"
fi
diag "status bar appearance: light icons in night mode"

# Live-toggle path: configChanges includes uiMode, so no recreation happens;
# the WindowCompat SideEffect must flip the appearance without a restart.
adb_e shell cmd uimode night no
sleep 2
if adb_e shell dumpsys window | grep -q "appearsLight=false"; then
    fail "status bar stayed light-icon after switching back to day mode"
fi
e2e_screenshot "04-statusbar-day"
diag "status bar appearance: dark icons in day mode (no recreation)"

diag "ALL PASS"
