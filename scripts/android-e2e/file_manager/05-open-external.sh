#!/usr/bin/env bash
# file_manager: external opening + Open-with sheet + in-app text viewer.
#
# Seed: text/wav/png/pdf/bin files in /storage/emulated/0/Download.
# Flow: tap txt -> IN-APP text viewer (exception #1); tap wav -> in-app mini
# player (exception #2); tap pdf/bin -> Open-with sheet (no handler on the
# AVD) with the six Open-as types; long-press + "Open with"
# action -> the sheet for a chosen file; tap png -> launches whichever app
# the AVD has for image/png (foreground leaves our package), else the sheet.
#
# Postures: on the phone AVD the text viewer + sheet are screenshotted in
# portrait and the wm-size unfolded posture with fold/unfold cycles. On a
# real fold-profile AVD (two displays detected) the same flows run per
# posture via adb emu fold/unfold, screenshotting the active display
# (cover display explicitly while folded, display 0 reads black there).
#
# Run standalone: ANDROID_SERIAL=<serial> E2E_OUT=<dir> E2E_PKG=com.connor.filemanager \
#   bash scripts/android-e2e/file_manager/05-open-external.sh
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
export PATH="/run/current-system/sw/bin:$PATH"

diag() { echo "[file_manager-open] $*"; }
fail() { echo "e2e: FAIL, $*" >&2; exit 1; }

long_press_text() { # TEXT, press-and-hold at the node's center
    local center
    center=$(e2e_node_center "$1")
    adb_e shell input swipe "$center" "$center" 900
}

our_pkg_fg() { # is OUR resumed activity in the foreground?
    adb_e shell dumpsys activity activities 2>/dev/null | grep mResumedActivity | grep -q "$PKG"
}

# Dismiss the Open-with sheet, verified. BACK normally works; if the sheet
# survived (predictive-back races under emulator load), tap the scrim.
close_sheet() {
    for i in 1 2 3; do
        e2e_text_on_screen "Open with" || return 0
        adb_e shell input keyevent 4
        sleep 1.5
        e2e_text_on_screen "Open with" || return 0
        if center=$(e2e_node_center "Close sheet" 2>/dev/null); then
            adb_e shell input tap $center
            sleep 1.5
        fi
    done
    fail "Open-with sheet would not dismiss"
}

# Land the active panel on the seeded Download listing, whatever folder the
# DataStore panel-restore resurrected (pm clear + this = posture relaunches
# both end up somewhere predictable). Clears leftover sheets/selection first:
# a back press dismissed one too few and everything downstream misfires.
goto_download() {
    close_sheet || true
    if e2e_text_on_screen "item(s) selected"; then
        tap_retry "Clear selection" || true
        sleep 1
    fi
    e2e_wait_text "INTERNAL MEMORY" 30   # root title or resumed breadcrumb
    if ! e2e_text_on_screen "e2e_open.txt"; then
        if e2e_text_on_screen "Download"; then
            tap_retry "Download"
        else
            tap_retry "INTERNAL MEMORY"  # breadcrumb back to connection root
            e2e_wait_text "Download" 10
            tap_retry "Download"
        fi
    fi
    e2e_wait_text "e2e_open.txt" 15
    sleep 1
}

handler_count() { # MIME, external ACTION_VIEW handlers for this type
    adb_e shell pm query-activities --brief -a android.intent.action.VIEW -t "$1" 2>/dev/null |
        grep -c '/' || true
}

# Screenshot the ACTIVE display. While a fold AVD is folded, display 0 is
# black/stale (skill: foldables notes), pass the cover display id explicitly.
shot_active() { # NAME
    local name="$1" display_arg=""
    local ids
    ids=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null |
        grep -oE '[0-9]{15,}' | sort -u)
    local n
    n=$(echo "$ids" | grep -c . || true)
    if [ "$n" -ge 2 ] && adb_e shell cmd device_state print-state 2>/dev/null | grep -q "CLOSED"; then
        display_arg="-d $(echo "$ids" | tail -1)"
        diag "folded: shooting cover display $display_arg"
    fi
    adb_e shell screencap $display_arg -p /data/local/tmp/e2e_shot.png
    adb_e pull /data/local/tmp/e2e_shot.png "$E2E_OUT/$name.png" >/dev/null
    adb_e shell rm -f /data/local/tmp/e2e_shot.png
    head -c 4 "$E2E_OUT/$name.png" | od -An -tx1 | grep -q "89 50 4e 47" \
        || fail "screenshot $name is not a PNG"
}

tap_retry() { # TEXT, fresh dump+tap until the node responds
    local i center
    for i in $(seq 10); do
        if center=$(e2e_node_center "$1" 2>/dev/null); then
            adb_e shell input tap $center
            sleep 1.5
            return 0
        fi
        sleep 2
    done
    e2e_dump > "$E2E_OUT/last-tap-miss-$1.xml" 2>/dev/null || true
    fail "could not find+tap: $1"
}

# One full pass of the open flows, tagged for the current posture.
flow_pass() { # TAG
    local tag="$1"

    # --- text -> IN-APP viewer (exception) ---
    tap_retry "e2e_open.txt"
    e2e_wait_text "Close viewer" 10
    e2e_wait_text "viewer body line" 10
    if e2e_text_on_screen "Showing the first"; then
        fail "truncation note shown for a tiny file"
    fi
    shot_active "10-text-viewer-$tag"
    adb_e shell input keyevent 4   # BACK dismisses the viewer (onDismissRequest)
    sleep 1.5

    # --- audio -> IN-APP player (exception) ---
    tap_retry "e2e_open.wav"
    e2e_wait_text "Pause" 15
    e2e_wait_text "Now playing: e2e_open.wav" 10
    shot_active "11-player-$tag"
    tap_retry "Stop playback"
    sleep 1

    # --- pdf -> EXTERNAL default handler (spec #2); sheet only if none.
    # google_apis images ship Drive's PdfViewer (isDefault=true), so the tap
    # should hand off; a bare image without handlers shows the sheet instead.
    local pdf_handlers
    pdf_handlers=$(handler_count application/pdf)
    diag "pdf handlers on this image: $pdf_handlers"
    tap_retry "e2e_open.pdf"
    sleep 6
    if [ "$pdf_handlers" -gt 0 ]; then
        our_pkg_fg && fail "pdf tap stayed in-app though $pdf_handlers handlers exist"
        diag "pdf opened externally (default handler)"
        shot_active "12-pdf-external-$tag"
        adb_e shell input keyevent 4
        sleep 2
    else
        e2e_wait_text "Open with" 10
        e2e_wait_text "No app can open this file type" 10
        shot_active "12-openwith-pdf-$tag"
        adb_e shell input keyevent 4
        sleep 1.5
    fi

    # --- unknown extension (octet-stream) -> Open-with sheet + Open-as ---
    # (the external pdf back may land us one level up, the app's own back
    # handler navigates up; re-enter Download first)
    goto_download
    tap_retry "e2e_open.bin"
    e2e_wait_text "Open with" 10
    e2e_wait_text "No app can open this file type" 10
    e2e_wait_text "Open as…" 10
    e2e_wait_text "Image" 10
    shot_active "14-openwith-bin-$tag"
    # Overlay reachability (lib.sh): the last Open-as row must be fully on
    # screen with NO scrolling (the sheet sizes to its content; the old
    # whole-sheet scroll is gone), then Document is tapped directly.
    e2e_wait_text "Any" 10
    e2e_assert_fully_visible "Any"
    tap_retry "Document"
    sleep 1.5
    shot_active "15-openas-document-$tag"
    close_sheet
    sleep 1

    # --- selection bar "Open with" action ---
    goto_download
    long_press_text "e2e_open.txt"
    e2e_wait_text "item(s) selected" 10
    e2e_wait_text "Open with" 10   # labeled (wide) or content-desc (narrow)
    shot_active "16-selection-openwith-$tag"
    tap_retry "Open with"
    e2e_wait_text "Open as…" 10
    shot_active "17-openwith-sheet-txt-$tag"
    close_sheet
    # leave selection via the bar's X (back would navigate up a level);
    # the sheet dismissal may already have dropped it
    if e2e_text_on_screen "item(s) selected"; then
        tap_retry "Clear selection"
    fi
    sleep 1.5

    # --- png -> whichever handler the image ships, else the sheet ---
    local png_handlers
    png_handlers=$(handler_count image/png)
    diag "png handlers on this image: $png_handlers"
    goto_download
    tap_retry "e2e_open.png"
    sleep 6
    if [ "$png_handlers" -gt 0 ]; then
        our_pkg_fg && fail "png tap stayed in-app though $png_handlers handlers exist"
        diag "external open verified: foreground left $PKG"
        shot_active "18-external-open-$tag"
        adb_e shell input keyevent 4
        sleep 2
    else
        e2e_wait_text "Open with" 10
        diag "no png handler: sheet fallback verified instead"
        shot_active "18-external-nohandler-$tag"
        adb_e shell input keyevent 4
        sleep 1.5
    fi
}

is_fold_avd() {
    local n
    n=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -oE '[0-9]{15,}' | sort -u | grep -c . || true)
    [ "$n" -ge 2 ]
}

set_posture() { # CLOSED|OPENED, real fold state on a fold AVD
    if [ "$1" = "CLOSED" ]; then adb_e emu fold; else adb_e emu unfold; fi
    sleep 3
}

# ---------- setup ----------
diag "granting all-files access"
# Fresh app state every run: panel locations persist in DataStore, so a
# reused AVD would relaunch straight into the previous folder.
adb_e shell pm clear "$PKG" >/dev/null
adb_e shell appops set --uid "$PKG" MANAGE_EXTERNAL_STORAGE allow
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb_e shell am force-stop "$PKG" 2>/dev/null || true

diag "seed test files"
adb_e shell mkdir -p /storage/emulated/0/Download
seed_dir="$(dirname "${BASH_SOURCE[0]}")/assets"
if [ ! -f "$seed_dir/e2e_open.wav" ]; then
    python3 - "$seed_dir" <<'PY'
import wave, struct, math, sys, os
d = sys.argv[1]
w = wave.open(os.path.join(d, "e2e_open.wav"), 'w')
w.setnchannels(1); w.setsampwidth(2); w.setframerate(22050)
for i in range(22050*20):
    w.writeframesraw(struct.pack('<h', int(12000*math.sin(2*math.pi*440*i/22050))))
w.close()
PY
fi
# tiny valid 1x1 png
python3 -c "
import base64, sys
png = base64.b64decode(
'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==')
open('/tmp/fm_e2e_open.png','wb').write(png)
open('/tmp/fm_e2e_open.pdf','wb').write(b'%PDF-1.4\n%% e2e stub\n')
open('/tmp/fm_e2e_open.bin','wb').write(bytes(range(256))*4)
"
adb_e shell "printf 'viewer body line one\nviewer body line two\n' > /storage/emulated/0/Download/e2e_open.txt"
adb_e push "$seed_dir/e2e_open.wav" /storage/emulated/0/Download/ >/dev/null
adb_e push /tmp/fm_e2e_open.png /storage/emulated/0/Download/e2e_open.png >/dev/null
adb_e push /tmp/fm_e2e_open.pdf /storage/emulated/0/Download/e2e_open.pdf >/dev/null
adb_e push /tmp/fm_e2e_open.bin /storage/emulated/0/Download/e2e_open.bin >/dev/null
adb_e shell "rm -rf /storage/emulated/0/Download/E2EDir '/storage/emulated/0/Download/E2EDir (1)'"

FOLD=false
is_fold_avd && FOLD=true
diag "fold AVD: $FOLD"

# reset any wm-size override a previous crashed run left on this AVD
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

e2e_launch "$PKG/.MainActivity"
goto_download

if $FOLD; then
    set_posture CLOSED
    flow_pass "folded"
    set_posture OPENED
    flow_pass "unfold"
    # fold → unfold → fold cycles, then re-check the viewer (inset drift)
    set_posture CLOSED
    set_posture OPENED
    set_posture CLOSED
    set_posture OPENED
    tap_retry "e2e_open.txt"
    e2e_wait_text "Close viewer" 10
    shot_active "18-text-viewer-cycled"
    adb_e shell input keyevent 4
    sleep 1.5
    set_posture CLOSED
else
    # phone AVD: portrait flow, then the wm-size unfolded posture + cycles
    flow_pass "folded"
    adb_e shell wm size 2076x2152
    adb_e shell wm density 480
    sleep 2
    adb_e shell am force-stop "$PKG"; sleep 1
    e2e_launch "$PKG/.MainActivity"
    goto_download
    flow_pass "unfold"
    adb_e shell wm size reset; adb_e shell wm density reset
    sleep 2
    adb_e shell am force-stop "$PKG"; sleep 1
    e2e_launch "$PKG/.MainActivity"
    goto_download
    tap_retry "e2e_open.txt"
    e2e_wait_text "Close viewer" 10
    shot_active "18-text-viewer-cycled"
    adb_e shell input keyevent 4
    sleep 1.5
fi

e2e_screenshot "99-final"
diag "ALL PASS"
