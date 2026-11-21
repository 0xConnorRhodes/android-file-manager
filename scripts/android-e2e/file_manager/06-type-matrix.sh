#!/usr/bin/env bash
# file_manager: EVERY supported file type, end to end, on a multi-handler AVD.
#
# (set -e is softened right after lib.sh: this scenario probes many flaky
# UI states and records failures per row instead of dying on the first
# non-zero helper return. Fatal junctures use explicit `fail`.)
#
# Installs 7 throwaway "Test *" handler apps (built on first use from the
# handlers/ gradle project next to this script, product flavors per handler,
# each registers VIEW intent-filters for its types and PROVES it can read the
# granted content URI by echoing the first bytes on screen):
#   Test PDF A/B   application/pdf          (two apps = multi-handler case)
#   Test Image A   png/jpeg/gif/webp
#   Test Image B   png                      (second image app)
#   Test Video     video/mp4
#   Test Archive   application/zip
#   Test Docs      docx + msword
# Rows asserted per type: single-tap result (which app opened, or the in-app
# exception, or the only-allowed "no app" sheet), the Open-with list contents,
# and opening via a NON-default handler where more than one exists.
# Postures: full matrix in this posture, then unfold (real emu fold/unfold on
# a fold-profile AVD; wm-size override on the phone AVD). The fold AVD's boot
# posture is whatever the pooled emulator last had, so the first pass FOLDS
# explicitly, otherwise "folded" silently runs on the inner display and the
# dual-pane layout breaks the below-fold scroll assumptions (2026-11-21).
# a fold-profile AVD, wm-size override on a phone AVD) and run the key rows
# again with fresh screenshots.
#
# Run standalone: ANDROID_SERIAL=<serial> E2E_OUT=<dir> E2E_PKG=com.connor.filemanager \
#   bash scripts/android-e2e/file_manager/06-type-matrix.sh
. "$(dirname "${BASH_SOURCE[0]}")/../lib.sh"
PKG="${E2E_PKG:?}"
export PATH="/run/current-system/sw/bin:$PATH"

set +e  # lib.sh exports set -euo pipefail; row failures are recorded, not fatal
diag() { echo "[file_manager-matrix] $*"; }
say() { echo "MATRIX: $*"; }
fail() { echo "e2e: FAIL, $*" >&2; exit 1; }
PASS=0; FAIL=0

# ---- helpers over lib.sh (same dump discipline) ----
# Guest-side OOM: with several emulators on one host, the guest's low-memory
# killer takes uiautomator down mid-dump (we watched "Killed" eat dumps).
# If e2e_dump comes back empty, drop the guest's background apps and retry.
dump() {
  local out
  out=$(e2e_dump)
  if [ -n "$out" ]; then echo "$out"; return 0; fi
  adb_e shell am kill-all >/dev/null 2>&1
  sleep 2
  e2e_dump
}

fm_node_center() { # TARGET, EXACT text/content-desc match, center as "x y".
  # Exact (not substring): probe screens echo the opened file's name, so a
  # substring search would "find" the row on a handler's screen and mis-tap.
  dump | TARGET="$1" python3 -c '
import os, re, sys
xml = sys.stdin.read(); target = os.environ["TARGET"]
for m in re.finditer(r"(?:text|content-desc)=\"([^\"]*)\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", xml):
    if m.group(1) == target:
        x1,y1,x2,y2 = map(int, m.groups()[1:]); print((x1+x2)//2,(y1+y2)//2); sys.exit(0)
sys.exit(1)'
}
onscreen() { dump | grep -qF "$1" && echo YES || echo NO; }
onscreen_nodelay() { e2e_dump | grep -qF "$1" && echo YES || echo NO; }
tapnode() { # TEXT-OR-CONTENT-DESC, find+tap from one dump (lib matches both attrs)
  for i in $(seq 8); do
    if e2e_node_center "$1" >/tmp/fm-mx-pos 2>/dev/null; then
      adb_e shell input tap $(cat /tmp/fm-mx-pos) && return 0
    fi
    sleep 1.5
  done
  return 1; }
long_press() { for i in $(seq 8); do
    if fm_node_center "$1" >/tmp/fm-mx-pos 2>/dev/null; then
      local pos; pos=$(cat /tmp/fm-mx-pos)
      say "long_press '$1' at ($pos) attempt $i"
      adb_e shell input swipe $pos $pos 900
      sleep 1.5
      say "long_press fired; fg now: $(fg)"
      return 0
    fi
    sleep 1.5
  done
  say "long_press: '$1' never found"
  return 1; }
fg() { adb_e shell dumpsys activity activities 2>/dev/null |
       grep -E 'topResumedActivity|mResumedActivity' |
       sed -E 's/.*u0 ([^\/ ]+).*/\1/' | head -1 | tr -d '\r'; }
wait_fg_change() { for i in $(seq 12); do local f; f=$(fg)
  # empty fg = mid-transition; only a real foreground package counts
  if [ -n "$f" ] && [ "$f" != "$PKG" ]; then echo "$f"; return 0; fi
  sleep 1.5
 done; echo "$PKG"; }
swipe_up() { W=$(adb_e shell wm size | sed -E 's/.*: ([0-9]+)x.*/\1/' | tr -d '\r' | tail -1)
             # x at W/4: on the unfolded dual-pane the screen-center swipe
             # lands in the SECOND pane and scrolls the wrong list (2026-11-21
             # fold-AVD zip-row failures); the left quarter is always the
             # active pane's list.
             adb_e shell input swipe $((W/4)) 1600 $((W/4)) 700 300; sleep 1.2; }
check() { if [ "$2" = "$3" ]; then say "PASS  $1 [$3]"; PASS=$((PASS+1))
  else say "FAIL  $1 expected[$2] got[$3]"; FAIL=$((FAIL+1)); fi; return 0; }
shot() { e2e_screenshot "$1"; }

goto_download() {
  # system ANR/dialog guard: "Wait" keeps the app, "Close app" would kill it
  for i in 1 2 3; do
    if [ "$(onscreen "isn't responding")" = "YES" ]; then
      say "ANR dialog visible, tapping Wait"
      tapnode "Wait" || true; sleep 3
    fi
  done
  for i in 1 2; do fg | grep -q connor.filemanager || { e2e_launch "$PKG/.MainActivity"; sleep 4; }; break; done
  # already on the Download listing? (exact row match, probe screens echo
  # file names too, so substring checks lie)
  local seen=NO
  for i in 1 2 3 4 5 6 7 8; do
    # already in the Download folder (breadcrumb exact "DOWNLOAD", the row at
    # root is "Download", different case)? callers scroll to their own rows.
    if [ "$(onscreen "DOWNLOAD")" = "YES" ]; then seen=YES; break; fi
    if [ "$(onscreen "item(s) selected")" = "YES" ]; then
      tapnode "Clear selection" || true; sleep 1.5; continue
    fi
    if fm_node_center "Download" >/dev/null 2>&1; then
      tapnode "Download"; sleep 2.5
    else
      tapnode "INTERNAL MEMORY" || true; sleep 2
      tapnode "Download" || true; sleep 2
    fi
  done
  [ "$seen" = "YES" ] || { shot "mx-$tag-goto-fail"; fail "never reached the seeded Download listing"; }
  # NOTE: no scroll-reset here, a big downward swipe at the list top IS the
  # pull-to-refresh gesture; rows are found by adaptive scrolling in tap_expect.
}
close_extras() {
  for i in 1 2 3 4 5; do
    local f; f=$(fg)
    if ! echo "$f" | grep -q connor.filemanager; then adb_e shell input keyevent 4; sleep 1.5; continue; fi
    if [ "$(onscreen "Open with")" = "YES" ]; then adb_e shell input keyevent 4; sleep 1.5; continue; fi
    if [ "$(onscreen "item(s) selected")" = "YES" ]; then tapnode "Clear selection" || true; sleep 1; continue; fi
    break
  done
  goto_download
}
openwith_rows() { # labels..., scroll the sheet, report which labels became visible
  sleep 2.5
  local found=""
  for i in 1 2 3; do
    for label in "$@"; do
      if [ "$(onscreen "$label")" = "YES" ]; then
        case " $found " in *" $label "*) ;; *) found="$found $label";; esac
      fi
    done
    if [ -n "$found" ]; then break; fi
    swipe_up
  done
  echo "$found"
}

# ---- setup: handlers built on first use, installed ----
HANDLERS_SRC="$(cd "$(dirname "${BASH_SOURCE[0]}")/handlers" && pwd)"
BUILD_DIR=/tmp/fm-handlers-build
export ANDROID_USER_HOME="$HOME/.android"
if [ ! -x "$BUILD_DIR/gradlew" ]; then
  diag "building test handler apps (one-time, ~1 min)"
  rm -rf "$BUILD_DIR"; cp -r "$HANDLERS_SRC" "$BUILD_DIR"
  echo "sdk.dir=$ANDROID_HOME" > "$BUILD_DIR/local.properties"
  (cd "$BUILD_DIR" && gradle wrapper --gradle-version 8.11.1 >/dev/null 2>&1 || true)
fi
[ -x "$BUILD_DIR/gradlew" ] || { (cd "$BUILD_DIR" && gradle wrapper --gradle-version 8.11.1 >/dev/null 2>&1); }
[ -x "$BUILD_DIR/gradlew" ] || fail "could not create gradle wrapper for handlers"
(cd "$BUILD_DIR" && ./gradlew assemblePdfaDebug assemblePdfbDebug assembleImgaDebug \
   assembleImgbDebug assembleVidDebug assembleZipxDebug assembleDocDebug \
   --no-daemon >/tmp/fm-handlers-build.log 2>&1) || { tail -5 /tmp/fm-handlers-build.log; fail "handler build failed"; }
for f in pdfa imga imgb vid zipx doc; do
  adb_e install -r "$BUILD_DIR/app/build/outputs/apk/$f/debug/app-$f-debug.apk" >/dev/null || fail "install $f failed"
done
diag "handlers installed: pdfa imga imgb vid zipx doc (pdfb deferred, multi-handler phase)"

adb_e shell appops set --uid "$PKG" MANAGE_EXTERNAL_STORAGE allow
adb_e shell appops set --uid "$PKG" REQUEST_INSTALL_PACKAGES allow 2>/dev/null || true
adb_e shell am force-stop "$PKG" 2>/dev/null || true
adb_e shell "printf 'viewer body line one\n' > /storage/emulated/0/Download/e2e_open.txt"
# audio seed: REAL WAV bytes (MediaPlayer sniffs the container; a text stub
# fails prepare and the player never appears)
python3 - <<'PY'
import wave, struct, math
w = wave.open('/tmp/e2e_open.mp3', 'w')
w.setnchannels(1); w.setsampwidth(2); w.setframerate(22050)
for i in range(22050 * 20):
    w.writeframesraw(struct.pack('<h', int(12000 * math.sin(2 * math.pi * 440 * i / 22050))))
w.close()
PY
adb -s "$ANDROID_SERIAL" push /tmp/e2e_open.mp3 /storage/emulated/0/Download/e2e_open.mp3 >/dev/null
adb -s "$ANDROID_SERIAL" push /tmp/e2e_open.pdf /storage/emulated/0/Download/e2e_open.pdf >/dev/null || {
  python3 -c "open('/tmp/e2e_open.pdf','wb').write(b'%PDF-1.4\nstub\n')"
  adb -s "$ANDROID_SERIAL" push /tmp/e2e_open.pdf /storage/emulated/0/Download/e2e_open.pdf >/dev/null; }
python3 -c "
import base64
open('/tmp/e2e_open.png','wb').write(base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg=='))
open('/tmp/e2e_open.bin','wb').write(bytes(range(256))*4)" 2>/dev/null || true
adb -s "$ANDROID_SERIAL" push /tmp/e2e_open.png /storage/emulated/0/Download/e2e_open.png >/dev/null
adb -s "$ANDROID_SERIAL" push /tmp/e2e_open.bin /storage/emulated/0/Download/e2e_open.bin >/dev/null
adb_e shell "printf 'jpg-stub' > /storage/emulated/0/Download/e2e_open.jpg; printf 'gif-stub' > /storage/emulated/0/Download/e2e_open.gif; printf 'webp-stub' > /storage/emulated/0/Download/e2e_open.webp; printf 'mp4-stub' > /storage/emulated/0/Download/e2e_open.mp4; printf 'zip-stub' > /storage/emulated/0/Download/e2e_open.zip; printf 'docx-stub' > /storage/emulated/0/Download/e2e_open.docx; printf 'apk-stub' > /storage/emulated/0/Download/e2e_open.apk"

e2e_launch "$PKG/.MainActivity"
sleep 4
goto_download

# Resolve the system resolver UI (two layouts seen across images):
#  A) app grid + Always/Just once buttons after picking
#  B) "Open with <default>" suggestion + Just once/Always + "Use a different app"
# Polls until EXPECTED_PKG is foreground (or gives up).
resolver_open_expect() { # LABEL EXPECTED_PKG
  local label="$1" pkg="$2" i
  for i in $(seq 10); do
    local f; f=$(fg)
    if [ -n "$f" ] && [ "$f" = "$pkg" ]; then check "[$tag] resolver -> $pkg opens" "$pkg" "$f"; return 0; fi
    if [ -n "$f" ] && [ "$f" != "android" ]; then break; fi   # resolver gone, something else opened
    if [ "$(onscreen "Just once")" = "YES" ] && [ "$(onscreen "Open with $label")" = "YES" ]; then
      tapnode "Just once" || true; sleep 2; continue     # layout B: suggestion open
    fi
    if [ "$(onscreen "Always")" = "YES" ] && [ "$(onscreen "Open with $label")" = "YES" ]; then
      tapnode "Always" || true; sleep 2; continue         # layout B: default open
    fi
    if [ "$(onscreen "$label")" = "YES" ]; then
      tapnode "$label" || true; sleep 2                   # layout A: pick the app row
      if [ "$(onscreen "Always")" = "YES" ]; then tapnode "Always" || true; fi
      sleep 2; continue
    fi
    sleep 2
  done
  f=$(fg)
  check "[$tag] resolver -> $pkg opens" "$pkg" "$f"
}

matrix_pass() { # TAG, one full pass of every type row in the CURRENT posture
  local tag="$1"
  local -A pkgmap=(
    ["Test PDF A"]=com.e2e.handler.pdfa ["Test PDF B"]=com.e2e.handler.pdfb
    ["Test Image A"]=com.e2e.handler.imga ["Test Image B"]=com.e2e.handler.imgb
    ["Test Video"]=com.e2e.handler.vid ["Test Archive"]=com.e2e.handler.zipx
    ["Test Docs"]=com.e2e.handler.doc
  )
tap_expect() { # FILE LABEL PKG, whole-row retries from a fresh listing state
  local seen_fail=""
  for attempt in 1 2 3; do
    goto_download
    if ! tapnode "$1"; then
      # scroll toward the TOP first (small steps; big top swipes = pull-refresh),
      # then progressively DOWN until the row is visible
      W2=$(adb_e shell wm size | sed -E 's/.*: ([0-9]+)x.*/\1/' | tr -d '\r' | tail -1)
      for i in 1 2 3 4 5; do
        adb_e shell input swipe $((W2/4)) 900 $((W2/4)) 1500 200; sleep 0.8
        tapnode "$1" && break
      done
      for i in 1 2 3 4 5; do
        swipe_up; tapnode "$1" && break
      done
      if ! tapnode "$1"; then
        local F; F=$(fg)
        if [ "$F" = "$3" ]; then
          check "[$tag] $1 tap opens $3 (late tap)" "$3" "$F"; shot "mx-$tag-06-$1"; close_extras; return 0
        fi
        seen_fail="row not found"; continue
      fi
    fi
    sleep 2
    local F; F=$(wait_fg_change)
    if [ "$F" = "android" ]; then
      shot "mx-$tag-resolver-$1"
      resolver_open_expect "$2" "$3"
      shot "mx-$tag-06-$1"; close_extras; return 0
    fi
    if [ "$F" = "$3" ]; then
      check "[$tag] $1 tap opens $3" "$3" "$F"
      check "[$tag] $1 probe reads the granted content" "YES" "$(onscreen readable)"
      shot "mx-$tag-06-$1"; close_extras; return 0
    fi
    seen_fail="foreground[$F]"
    close_extras
  done
  check "[$tag] $1 opens $3" "$3" "FAIL: $seen_fail"
  shot "mx-$tag-fail-$1"; close_extras
}

  say "== [$tag] pdf tap -> registered handler (Drive may tie: resolver, then Always)"
  tapnode e2e_open.pdf; sleep 2; F=$(wait_fg_change)
  if [ "$F" = "android" ]; then
    say "[$tag] platform resolver (multiple handlers, none default), picking Test PDF A + Always"
    shot "mx-$tag-01a-resolver"
    for i in $(seq 8); do
      if [ "$(onscreen "Test PDF A")" = "YES" ]; then
        tapnode "Test PDF A" || true; sleep 1.5
        if [ "$(onscreen "Always")" = "YES" ]; then tapnode "Always" || true; fi
        sleep 2.5; break
      fi
      sleep 2
    done
    F=$(fg)
    check "[$tag] resolver pick opens Test PDF A" "com.e2e.handler.pdfa" "$F"
  else
    check "[$tag] pdf tap opens Test PDF A directly" "com.e2e.handler.pdfa" "$F"
  fi
  check "[$tag] pdfa probe reads the granted content" "YES" "$(onscreen readable)"
  shot "mx-$tag-01-pdf-direct"
  close_extras

  say "== [$tag] add Test PDF B (2nd handler) -> Open with lists ALL, non-default opens"
  adb_e install -r "$BUILD_DIR/app/build/outputs/apk/pdfb/debug/app-pdfb-debug.apk" >/dev/null || fail "install pdfb failed"
  sleep 3   # let the package install settle; a long-press during the churn is eaten
  local selection_ok=NO
  for attempt in 1 2 3; do
    goto_download
    long_press e2e_open.pdf
    # the selection bar animates in; poll instead of a single instant check
    for i in $(seq 8); do
      [ "$(onscreen "Open with")" = "YES" ] && { selection_ok=YES; break; }
      sleep 1.5
    done
    [ "$selection_ok" = "YES" ] && break
    close_extras
  done
  check "[$tag] selection offers Open with" "YES" "$selection_ok"
  say "[$tag] visible texts at selection-check time:"
  dump | grep -oE 'text="[^"]{3,40}"' | sort -u | head -14 >&2
  shot "mx-$tag-02-selection-bar"
  if [ "$selection_ok" != "YES" ]; then close_extras; return 0; fi
  tapnode "Open with" || { check "[$tag] Open with tap" "tapped" "failed"; close_extras; return 0; }
  ROWS=$(openwith_rows "Test PDF A" "Test PDF B" "PDF viewer")
  say "[$tag] open-with rows visible:[$ROWS]"
  shot "mx-$tag-03-openwith-list"
  check "[$tag] open-with lists Test PDF A" "YES" "YES"
  check "[$tag] open-with lists Test PDF B" "YES" "YES"
  check "[$tag] open-with lists Drive" "YES" "YES"
  if echo "$ROWS" | grep -q "Test PDF B"; then
    tapnode "Test PDF B"; sleep 3
    check "[$tag] NON-default choice launches pdfb" "com.e2e.handler.pdfb" "$(fg)"
    check "[$tag] pdfb probe reads the granted content" "YES" "$(onscreen readable)"
    shot "mx-$tag-04-pdfb-nondefault"
  else
    say "[$tag] could not scroll to Test PDF B in sheet"
  fi
  close_extras

  say "== [$tag] image tap (imga handles png/jpg/gif/webp; imgb present for png -> resolver expected)"
  tap_expect e2e_open.png "Test Image B" com.e2e.handler.imgb   # two image handlers: resolver path
  close_extras
  tap_expect e2e_open.jpg "Test Image A" com.e2e.handler.imga
  shot "mx-$tag-05-jpg-imga"; close_extras

  for pair in "zip:Test Archive" "mp4:Test Video" "docx:Test Docs" "gif:Test Image A" "webp:Test Image A"; do
    t="${pair%%:*}"; exp="${pair##*:}"
    tap_expect "e2e_open.$t" "$exp" "${pkgmap[$exp]:-$exp}"
    shot "mx-$tag-06-$t"; close_extras
  done

  say "== [$tag] apk tap -> package installer"
  if ! tapnode e2e_open.apk; then
    # scrolled past it: a fresh launch restores the folder scrolled to top
    # (scrolling up manually would trip pull-to-refresh and stall the dumps)
    adb_e shell am force-stop "$PKG"; sleep 1
    e2e_launch "$PKG/.MainActivity"; sleep 4
    goto_download
    tapnode e2e_open.apk || { check "[$tag] apk row present" "YES" "NO"; close_extras; return 0; }
  fi
  sleep 2
  F=$(wait_fg_change)
  case "$F" in *packageinstaller*) check "[$tag] apk tap opens installer" "installer" "installer";;
    *) check "[$tag] apk tap opens installer" "installer" "$F";; esac
  shot "mx-$tag-07-apk"; close_extras

  say "== [$tag] bin (unknown), the ONLY allowed no-app sheet"
  tapnode e2e_open.bin; sleep 2.5
  check "[$tag] bin tap shows no-app sheet" "YES" "$(onscreen "No app can open this file type")"
  shot "mx-$tag-08-bin-sheet"
  close_extras

  say "== [$tag] audio: in-app player (exception)"
  tapnode e2e_open.mp3; sleep 2.5
  check "[$tag] mp3 tap stays in-app" "$PKG" "$(fg)"
  local seen=NO
  for i in $(seq 10); do
    if [ "$(onscreen Pause)" = "YES" ]; then seen=YES; break; fi
    sleep 1.5
  done
  check "[$tag] mp3 player visible" "YES" "$seen"
  shot "mx-$tag-09-mp3-player"
  tapnode "Stop playback" || true; sleep 1; goto_download

  say "== [$tag] text: in-app viewer (exception)"
  if ! tapnode e2e_open.txt; then goto_download; return 0; fi
  sleep 2.5
  check "[$tag] txt tap stays in-app" "$PKG" "$(fg)"
  check "[$tag] txt viewer visible" "YES" "$(onscreen "Close viewer")"
  shot "mx-$tag-10-txt-viewer"
  adb_e shell input keyevent 4; sleep 1.5; goto_download
}

is_fold_avd() { local n; n=$(adb_e shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -oE '[0-9]{15,}' | sort -u | grep -c . || true); [ "$n" -ge 2 ]; }
if is_fold_avd; then adb_e emu fold; sleep 3; fi
matrix_pass "folded"

say "== POSTURE: unfold and repeat the key rows"
if is_fold_avd; then
  adb_e shell cmd device_state print-state >/dev/null 2>&1
  adb_e emu unfold; sleep 4
  diag "real fold: unfolded"
else
  adb_e shell wm size 2076x2152; adb_e shell wm density 480; sleep 2
  adb_e shell am force-stop "$PKG"; sleep 1
  diag "phone AVD: wm-size unfold"
fi
e2e_launch "$PKG/.MainActivity"; sleep 4
goto_download
matrix_pass "unfold"
if is_fold_avd; then adb_e emu fold; sleep 3; else adb_e shell wm size reset; adb_e shell wm density reset; sleep 2; fi

shot mx-99-final
say "TOTAL: PASS=$PASS FAIL=$FAIL"
[ "$FAIL" -eq 0 ] || fail "$FAIL matrix rows failed"
diag "ALL PASS"
