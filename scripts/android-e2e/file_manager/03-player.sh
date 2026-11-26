#!/usr/bin/env bash
# file_manager: audio mini player end-to-end.
#
# Seed: two real WAV files (5s, 7s) + one corrupt .mp3 in /storage/emulated/0/Music.
# Flow: tap audio -> mini player appears and plays; pause/resume; expand sheet,
# seek, dismiss; second file replaces the track; player survives multi-select;
# corrupt file -> error snackbar, no player; deleting the playing file stops it.
#
# Run standalone: ANDROID_SERIAL=<serial> E2E_OUT=<dir> E2E_PKG=com.connor.filemanager \
#   bash scripts/android-e2e/file_manager/03-player.sh
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
export PATH="/run/current-system/sw/bin:$PATH"

diag() { echo "[file_manager-player] $*"; }
fail() { echo "e2e: FAIL, $*" >&2; exit 1; }

has_seekbar() { e2e_dump | grep -q 'class="android.widget.SeekBar"'; }

long_press_text() { # TEXT, press-and-hold at the node's center (first match =
    local center    # list row; the player bar title renders later in the dump)
    center=$(e2e_node_center "$1")
    adb_e shell input swipe "$center" "$center" 900
}

# ---------- setup ----------
diag "granting all-files access + seed files"
# Fresh app state every run: panel locations persist in DataStore, so a
# reused AVD would relaunch straight into the previous folder (this bit
# 03 once 02-share left the panel on Download).
adb_e shell pm clear "$PKG" >/dev/null
adb_e shell appops set --uid "$PKG" MANAGE_EXTERNAL_STORAGE allow
adb_e shell am force-stop "$PKG" 2>/dev/null || true
adb_e shell "rm -f '/storage/emulated/0/Music/e2e_song_one.wav' \
    '/storage/emulated/0/Music/e2e_song_two.wav' '/storage/emulated/0/Music/e2e_zbroken.mp3' \
    '/storage/emulated/0/Music/e2e_song_one (1).wav'"
adb_e shell mkdir -p /storage/emulated/0/Music
seed_dir="$(dirname "$0")/assets"
if [ ! -f "$seed_dir/e2e_song_one.wav" ]; then
    mkdir -p "$seed_dir"
    python3 - "$seed_dir" <<'PY'
import wave, struct, math, sys
d = sys.argv[1]
def make(path, secs, freq):
    w = wave.open(path, 'w'); w.setnchannels(1); w.setsampwidth(2); w.setframerate(22050)
    for i in range(22050*secs):
        w.writeframesraw(struct.pack('<h', int(12000*math.sin(2*math.pi*freq*i/22050))))
    w.close()
make(f"{d}/e2e_song_one.wav", 90, 440)
make(f"{d}/e2e_song_two.wav", 120, 330)
PY
fi
head -c 50000 /dev/urandom > /tmp/fm_e2e_zbroken.mp3
adb_e push "$seed_dir/e2e_song_one.wav" /storage/emulated/0/Music/ >/dev/null
adb_e push "$seed_dir/e2e_song_two.wav" /storage/emulated/0/Music/ >/dev/null
adb_e push /tmp/fm_e2e_zbroken.mp3 /storage/emulated/0/Music/e2e_zbroken.mp3 >/dev/null
[ "$(adb_e shell test -f /storage/emulated/0/Music/e2e_song_one.wav && echo yes)" = "yes" ] \
    || fail "seed files missing on device"

# ---------- part 1: tap audio -> player appears ----------
e2e_launch "$PKG/.MainActivity"
# The app restores each panel's last folder: the storage root shows "Internal
# Memory" as title, a resumed folder shows it as the uppercase breadcrumb crumb.
e2e_wait_text "INTERNAL MEMORY" 30
if ! e2e_dump | grep -q 'text="MUSIC"'; then
    e2e_tap_text "Music"
    e2e_wait_text "MUSIC" 20
fi
e2e_wait_text "e2e_song_one.wav" 20

diag "tap a wav -> mini player appears"
e2e_tap_text "e2e_song_one.wav"
e2e_wait_text "Pause" 15
e2e_assert_text "Now playing: e2e_song_one.wav"
e2e_wait_text "1:30" 10  # duration subtitle proves prepare finished
e2e_screenshot "01-mini-playing"

diag "pause / resume"
e2e_tap_text "Pause"
e2e_wait_text "Play" 10
e2e_assert_text "Now playing: e2e_song_one.wav"  # player bar still shown
e2e_screenshot "02-mini-paused"
e2e_tap_text "Play"
e2e_wait_text "Pause" 10

# ---------- part 2: expand sheet, seek ----------
diag "expand sheet"
e2e_tap_text "Now playing: e2e_song_one.wav"
e2e_wait_text "Dismiss player" 15
# Overlay reachability (lib.sh): the sheet's play/pause control must be
# fully on screen with no scrolling.
e2e_assert_fully_visible "Pause"
e2e_assert_text "Seek slider"
has_seekbar || fail "expanded sheet has no seek slider"
e2e_assert_text "1:30"          # sheet duration label
e2e_screenshot "03-expanded"

diag "seek"
read -r x1 y1 x2 y2 <<< "$(
    b=""; for i in 1 2 3 4 5; do
        b=$(e2e_node_bounds "Seek slider" 2>/dev/null || true)
        [ -n "$b" ] && break
        sleep 1
    done
    echo "$b"
)"
[ -n "${x1:-}" ] || fail "seek slider bounds not found in dump"
# drag the thumb toward the end of the track
adb_e shell input swipe $(( (x1+x2)/2 )) $(( (y1+y2)/2 )) $(( x1 + (x2-x1)*3/4 )) $(( (y1+y2)/2 )) 400
sleep 1.5
# elapsed must have moved away from the start ("0:0x" -> a later second)
elapsed=$(e2e_dump | grep -oE 'text="[0-9]+:[0-9]{2}"' | cut -d'"' -f2 | sort -u | tr '\n' ' ' || true)
case "$elapsed" in
    *"0:00"*) fail "seek did not move position (times on screen: $elapsed)";;
    *) diag "elapsed values after seek: $elapsed";;
esac
e2e_screenshot "04-seeked"

diag "dismiss sheet back to mini bar"
e2e_tap_text "Dismiss player"
sleep 1
e2e_assert_text "Now playing: e2e_song_one.wav"
has_seekbar && fail "sheet did not dismiss"

# ---------- part 3: second file replaces the track ----------
diag "second file replaces the track"
e2e_tap_text "e2e_song_two.wav"
e2e_wait_text "Now playing: e2e_song_two.wav" 15
e2e_wait_text "2:00" 10  # new duration => replaced, not still track one
e2e_assert_text "Pause"
e2e_screenshot "05-replaced"

# ---------- part 4: player survives multi-select ----------
diag "multi-select keeps the mini player (stacked)"
long_press_text "e2e_song_two.wav"
e2e_wait_text "item(s) selected" 15
e2e_wait_text "Share" 10                      # selection bar is up
e2e_assert_text "Now playing: e2e_song_two.wav"
e2e_assert_text "Stop playback"               # mini player controls still present
e2e_screenshot "06-selection-stacked"
e2e_tap_text "Clear selection" 2>/dev/null || true
# clear via the X in the selection top bar if the label tap found nothing
e2e_dump | grep -q 'content-desc="Clear selection"' && e2e_tap_text "Clear selection" || true
sleep 1

# ---------- part 5: corrupt file -> snackbar, no player ----------
diag "corrupt file: error snackbar, player dismissed"
e2e_tap_text "e2e_zbroken.mp3"
sleep 1.5
# uiautomator dumps don't reliably capture the transient snackbar window
# (the "Can't play ..." snackbar shows on screen but is absent from dumps),
# so the snackbar itself is proven by screenshot; the deterministic dump
# assertion is that the player bar is gone.
e2e_screenshot "09-corrupt-snackbar"
sleep 2
e2e_dump | grep -q 'content-desc="Pause"' && fail "player should be gone after corrupt file"
e2e_dump | grep -q "Now playing:" && fail "player bar should be dismissed after corrupt file"

# ---------- part 6: deleting the playing file stops the player ----------
diag "delete the playing file -> player stops"
e2e_tap_text "e2e_song_one.wav"
e2e_wait_text "Pause" 15
long_press_text "e2e_song_one.wav"
e2e_wait_text "item(s) selected" 15
e2e_tap_text "Delete"
e2e_wait_text "Delete 1 item(s)?" 10
e2e_screenshot "07-delete-confirm"
e2e_tap_text "Delete"                         # confirm
e2e_wait_text "Deleted 1 item(s)" 20
sleep 1.5
e2e_dump | grep -q "Now playing:" && fail "player should stop after its file is deleted"
e2e_dump | grep -q 'content-desc="Pause"' && fail "player controls should be gone after delete"
e2e_screenshot "08-deleted-stopped"

diag "PASS"
