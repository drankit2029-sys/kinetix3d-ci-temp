#!/usr/bin/env bash
set -euo pipefail


verify_vision_review() {
  local log_dir="$1" vision_json="$2"
  test -d "$log_dir"
  test -s "$vision_json"
  python3 - "$log_dir" "$vision_json" <<'PY'
import json, os, struct, sys


log_dir, path = sys.argv[1], sys.argv[2]
with open(path, "r", encoding="utf-8") as f:
    data = json.load(f)


required_files = {
    "p0a_00_clean_empty.png",
    "p0a_portrait_transport_sync.png",
    "p0a_portrait_trim_handles.png",
    "p0a_compact_320x568.png",
    "p0a_landscape_832x384.png",
    "p0a_foldable_673x841.png",
    "p0a_tablet_1280x800.png",
}
for fname in sorted(required_files):
    fpath = os.path.join(log_dir, fname)
    assert os.path.isfile(fpath) and os.path.getsize(fpath) > 0, f"missing capture PNG on disk: {fpath}"
    with open(fpath, "rb") as pf:
        header = pf.read(24)
    assert len(header) >= 24 and header[:8] == b"\x89PNG\r\n\x1a\n", f"invalid PNG magic: {fpath}"
    w, h = struct.unpack(">II", header[16:24])
    assert w > 0 and h > 0, f"zero PNG dimensions: {fpath} ({w}x{h})"


reviewed = {os.path.basename(str(p)) for p in data.get("reviewed_files", [])}
missing = sorted(required_files - reviewed)
assert not missing, f"VISION_REVIEW_JSON missing reviewed_files: {missing}"


findings = data.get("findings")
notes = data.get("notes")
has_findings = isinstance(findings, list) and any(str(x).strip() for x in findings)
has_notes = isinstance(notes, str) and bool(notes.strip())
assert has_findings or has_notes, "VISION_REVIEW_JSON must include non-empty 'findings' or 'notes'"


blockers = data.get("blockers")
major = data.get("major")
assert blockers == 0 and major == 0, f"VISION_REVIEW_JSON gate failed: blockers={blockers}, major={major}"
PY
}


if [ "${1:-}" = "--verify-vision" ]; then
  if [ "$#" -ne 3 ]; then
    echo "Usage: $0 --verify-vision <log_dir> <vision_json>" >&2
    exit 2
  fi
  verify_vision_review "$2" "$3"
  echo "VISION_REVIEW_JSON verified OK: $3 ($2)"
  exit 0
fi


# Re-entrant hardware lock (acquired before creating timestamped LOG_DIR so waiting never leaves orphan empty dirs)
if [ "${SM_M366B_LOCK_HELD:-0}" != "1" ]; then
  exec env SM_M366B_LOCK_HELD=1 flock -w 900 /tmp/sm_m366b_adb.lock bash "$0" "$@"
fi


PHONE="${PHONE:-$(adb devices | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/{print $1; exit}')}"
PKG="${PKG:-com.kinetix3d.studio}"
ACTIVITY="${ACTIVITY:-$PKG/.MainActivity}"
LOG_DIR="${LOG_DIR:-/tmp/kinetix_wave_p0_p0a_$(date +%Y%m%d_%H%M%S)}"
FIXTURE_LOCAL_DIR="${FIXTURE_LOCAL_DIR:-/tmp/kinetix_p0a_fixtures}"
MEDIA_DIR="/sdcard/Movies/KinetixTest"
SCRCPY_PID=""
mkdir -p "$LOG_DIR" "$FIXTURE_LOCAL_DIR"
test -n "$PHONE"


stop_scrcpy_session() {
  if [ -n "$SCRCPY_PID" ]; then
    kill -TERM "$SCRCPY_PID" 2>/dev/null || true
    local _i _st=""
    for _i in $(seq 1 20); do
      _st="$(ps -o stat= -p "$SCRCPY_PID" 2>/dev/null | tr -d ' ' || true)"
      [ -z "$_st" ] && break
      case "$_st" in Z*) break ;; esac
      sleep 0.25
    done
    _st="$(ps -o stat= -p "$SCRCPY_PID" 2>/dev/null | tr -d ' ' || true)"
    if [ -n "$_st" ]; then
      case "$_st" in Z*) ;; *) kill -9 "$SCRCPY_PID" 2>/dev/null || true ;; esac
    fi
    wait "$SCRCPY_PID" 2>/dev/null || true
    SCRCPY_PID=""
  fi
}
cleanup_on_exit() {
  stop_scrcpy_session
  if [ -n "${PHONE:-}" ]; then
    adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null 2>&1 || true
  fi
}
trap 'cleanup_on_exit' EXIT


validate_png() {
  local path="$1" exp_w="${2:-}" exp_h="${3:-}"
  python3 - "$path" "$exp_w" "$exp_h" <<'PY'
import struct, sys
path, exp_w, exp_h = sys.argv[1], sys.argv[2], sys.argv[3]
with open(path, "rb") as f:
    header = f.read(24)
assert len(header) >= 24 and header[:8] == b"\x89PNG\r\n\x1a\n", f"invalid PNG magic: {path}"
w, h = struct.unpack(">II", header[16:24])
assert w > 0 and h > 0, f"zero PNG dimensions: {w}x{h}"
if exp_w and exp_h:
    assert w == int(exp_w) and h == int(exp_h), f"dimension mismatch {w}x{h} != {exp_w}x{exp_h}"
PY
}


resolve_content_uri() {
  local name="$1" query
  query="$(adb -s "$PHONE" shell content query --uri content://media/external/video/media --projection _id:_display_name 2>/dev/null | tr -d '\r' || true)"
  python3 - "$name" "$query" <<'PY'
import re, sys
name, text = sys.argv[1], sys.argv[2]
for line in text.splitlines():
    if name in line:
        m = re.search(r"_id=(\d+)", line)
        if m:
            print("content://media/external/video/media/" + m.group(1))
            sys.exit(0)
sys.exit(1)
PY
}


ensure_media_fixture() {
  local name="$1" dur="$2" freq="$3" uri=""
  uri="$(resolve_content_uri "$name" || true)"
  if [ -z "$uri" ]; then
    if [ ! -s "$FIXTURE_LOCAL_DIR/$name" ]; then
      ffmpeg -y -f lavfi -i "testsrc2=size=1920x1080:rate=30:duration=${dur}" \
        -f lavfi -i "sine=frequency=${freq}:sample_rate=48000:duration=${dur}" \
        -c:v libx264 -pix_fmt yuv420p -profile:v high -g 30 -c:a aac -b:a 128k -shortest \
        "$FIXTURE_LOCAL_DIR/$name" >/dev/null 2>&1 </dev/null
    fi
    adb -s "$PHONE" shell mkdir -p "$MEDIA_DIR" >/dev/null 2>&1 || true
    adb -s "$PHONE" push "$FIXTURE_LOCAL_DIR/$name" "$MEDIA_DIR/$name" >/dev/null
    adb -s "$PHONE" shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$MEDIA_DIR/$name" >/dev/null 2>&1 || true
    sleep 2
    uri="$(resolve_content_uri "$name" || true)"
  fi
  test -n "$uri"
  echo "$uri"
}


# 0. Display 0 pre-check: awake, unlocked, animation scales 1.0/1.0/1.0
for s in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb -s "$PHONE" shell settings put global "$s" 1.0
done
adb -s "$PHONE" shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
adb -s "$PHONE" shell wm dismiss-keyguard >/dev/null 2>&1 || true
adb -s "$PHONE" shell dumpsys power | grep -q "mWakefulness=Awake"
! adb -s "$PHONE" shell dumpsys window | grep -q "isKeyguardShowing=true"


# Calibrated SM-M366B (1080x2340 @ 450 dpi, 2.8125 px/dp) Display 0 coordinates
# Row 2 (Edit Tools + Pinned Zoom) center Y: ~1410 px (recalibrated on device
# 2026-12-10 from burst1 captures: narrow 48dp Row1+Row2 sits ~50px above the
# pre-P0A transport+track-action stack); Unselected V1 center: 1700; Selected V1 center: 1903
ROW2_Y="${ROW2_Y:-1410}"
RIPPLE_X="${RIPPLE_X:-390}"
SYNC_X="${SYNC_X:-530}"
ZOOM_OUT_X="${ZOOM_OUT_X:-737}"
V1_UNSELECTED_Y="${V1_UNSELECTED_Y:-1700}"
V1_SELECTED_Y="${V1_SELECTED_Y:-1903}"
CLIP1_TAP_X="${CLIP1_TAP_X:-400}"
# Header width = 76 dp (213.75 px). After 1x ZoomOut: pxPerSecond = 56 dp/s (157.5 px/s).
# 4s Clip 1 right edge = 213.75 + 4 * 157.5 = 843.75 px (flush cut with Clip 2, so actualRightOuterPx = 0).
# Start swipe at 820 px (23.75 px / ~8.4 dp INSIDE Clip 1's 44 dp flush-cut right trim handle, clear of Clip 2 and Back edge).
RIGHT_EDGE_X="${RIGHT_EDGE_X:-820}"


# 1a. Clean cold start (pm clear, re-grant POST_NOTIFICATIONS, zero extras, clipCount=0 + empty screenshot)
adb -s "$PHONE" shell pm clear "$PKG" >/dev/null
adb -s "$PHONE" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb -s "$PHONE" logcat -c
adb -s "$PHONE" shell am start -W -n "$ACTIVITY" >/dev/null
sleep 3
adb -s "$PHONE" shell dumpsys window | grep -q "$PKG"
adb -s "$PHONE" exec-out screencap -p > "$LOG_DIR/p0a_00_clean_empty.png"
validate_png "$LOG_DIR/p0a_00_clean_empty.png" 1080 2340
! adb -s "$PHONE" logcat -d | grep -qE "Winter Olympics|Music Bed|B-Roll|Interview"
! adb -s "$PHONE" logcat -d -s KinetixProxy:V | grep -qE "clipCount=[1-9]"
! adb -s "$PHONE" logcat -d | grep -qE "FATAL EXCEPTION|ANR in ${PKG}|OutOfMemoryError"


# 1b. Multi-clip non-destructive SAF import (Clip 1 = 4s, Clip 2 = 2s with explicit append mode)
URI1="${URI1:-$(ensure_media_fixture "real_h264_aac.mp4" 4 440)}"
URI2="${URI2:-$(ensure_media_fixture "real_short_2s.mp4" 2 660)}"
adb -s "$PHONE" logcat -c
adb -s "$PHONE" shell am start -W -n "$ACTIVITY" --grant-read-uri-permission -d "$URI1" -t "video/mp4" --es kinetix_import_uri "$URI1" >/dev/null
sleep 4
adb -s "$PHONE" shell dumpsys window | grep -q "$PKG"
adb -s "$PHONE" shell am start -W -n "$ACTIVITY" --grant-read-uri-permission -d "$URI2" -t "video/mp4" --es kinetix_import_uri "$URI2" --es kinetix_import_mode append >/dev/null
sleep 4
adb -s "$PHONE" logcat -d -s KinetixProxy:V | grep -q "clipCount=2"


# 2. Display 0 Portrait Transport + Ripple/Sync screenshot + KEYCODE_SPACE transport parity
adb -s "$PHONE" shell input tap "$RIPPLE_X" "$ROW2_Y"
sleep 0.6
adb -s "$PHONE" shell input tap "$SYNC_X" "$ROW2_Y"
sleep 0.6
adb -s "$PHONE" exec-out screencap -p > "$LOG_DIR/p0a_portrait_transport_sync.png"
validate_png "$LOG_DIR/p0a_portrait_transport_sync.png" 1080 2340
# Turn Ripple back off for independent trim/move checks; verify KEYCODE_SPACE play/pause toggle
adb -s "$PHONE" shell input tap "$RIPPLE_X" "$ROW2_Y"
sleep 0.5
adb -s "$PHONE" shell input keyevent KEYCODE_SPACE >/dev/null
sleep 0.5
adb -s "$PHONE" shell input keyevent KEYCODE_SPACE >/dev/null
sleep 0.5


# 3. Real-Touch Clip Edge Trim Delta + recompDuringDrag=0 Assertion
# Deterministic reset (recalibrated on device 2026-12-10): the KEYCODE_SPACE
# transport check above starts playback, whose page auto-scroll shifts the
# flush-cut right edge out of the calibrated start zone. Relaunching resets
# playhead+scroll to 0 while keeping the persisted 2-clip project.
adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null
sleep 1
adb -s "$PHONE" shell am start -W -n "$ACTIVITY" >/dev/null
sleep 3
adb -s "$PHONE" shell input tap "$CLIP1_TAP_X" "$V1_UNSELECTED_Y"
sleep 0.8
adb -s "$PHONE" exec-out screencap -p > "$LOG_DIR/p0a_portrait_trim_handles.png"
validate_png "$LOG_DIR/p0a_portrait_trim_handles.png" 1080 2340
adb -s "$PHONE" shell input tap "$ZOOM_OUT_X" "$ROW2_Y"
sleep 0.6


adb -s "$PHONE" logcat -c
adb -s "$PHONE" shell input swipe "$RIGHT_EDGE_X" "$V1_SELECTED_Y" "$((RIGHT_EDGE_X - 120))" "$V1_SELECTED_Y" 450
sleep 1.2
TRIM_LINE="$(adb -s "$PHONE" logcat -d -s KinetixTimeline:V | grep "gesture=clip_trim" | tail -n 1)"
TRIM_METRIC="$(adb -s "$PHONE" logcat -d -s KinetixDragMetric:V | grep "gesture=clip_trim" | tail -n 1)"
test -n "$TRIM_LINE" && test -n "$TRIM_METRIC"
python3 - "$TRIM_LINE" "$TRIM_METRIC" <<'PY'
import re, sys
line, metric = sys.argv[1], sys.argv[2]
old_d = int(re.search(r"oldDurUs=(\d+)", line).group(1))
new_d = int(re.search(r"newDurUs=(\d+)", line).group(1))
overlap = int(re.search(r"overlap=(\d+)", line).group(1))
undo_d = int(re.search(r"undoDelta=(\d+)", line).group(1))
recomp = int(re.search(r"recompDuringDrag=(\d+)", metric).group(1))
assert new_d < old_d and overlap == 0 and undo_d == 1 and recomp == 0, f"trim assert failed: {line} | {metric}"
PY


# 4. Real-Touch Clip Move Collision-Clamp + recompDuringDrag=0 Assertion
adb -s "$PHONE" logcat -c
adb -s "$PHONE" shell input draganddrop 420 "$V1_SELECTED_Y" 860 "$V1_SELECTED_Y" 900
sleep 1.2
MOVE_LINE="$(adb -s "$PHONE" logcat -d -s KinetixTimeline:V | grep "gesture=clip_move" | tail -n 1)"
MOVE_METRIC="$(adb -s "$PHONE" logcat -d -s KinetixDragMetric:V | grep "gesture=clip_move" | tail -n 1)"
test -n "$MOVE_LINE" && test -n "$MOVE_METRIC"
python3 - "$MOVE_LINE" "$MOVE_METRIC" <<'PY'
import re, sys
line, metric = sys.argv[1], sys.argv[2]
old_s = int(re.search(r"oldStartUs=(\d+)", line).group(1))
new_s = int(re.search(r"newStartUs=(\d+)", line).group(1))
overlap = int(re.search(r"overlap=(\d+)", line).group(1))
undo_d = int(re.search(r"undoDelta=(\d+)", line).group(1))
recomp = int(re.search(r"recompDuringDrag=(\d+)", metric).group(1))
assert new_s > old_s and new_s >= 500_000 and overlap == 0 and undo_d == 1 and recomp == 0, f"move assert failed: {line} | {metric}"
PY
! adb -s "$PHONE" logcat -d | grep -qE "FATAL EXCEPTION|ANR in ${PKG}|OutOfMemoryError"


# 5. Per-Gate Virtual Display Captures for all 4 non-native form factors
# Uses proven scrcpy --new-display + 64-bit SurfaceFlinger SF_VD_ID + PNG header/dimension check
capture_vd_form_factor() {
  local name="$1" geom="$2" tap_x="${3:-}" tap_y="${4:-}"
  local exp_w exp_h sf_before vd_id="" sf_vd_id="" sf out="$LOG_DIR/${name}.png"
  exp_w="$(echo "$geom" | cut -dx -f1)"
  exp_h="$(echo "$geom" | cut -dx -f2 | cut -d/ -f1)"
  sf_before="$(adb -s "$PHONE" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2}' | tr '\n' ' ' || true)"
  scrcpy -s "$PHONE" --new-display="$geom" --no-audio --no-control --max-fps=60 >"$LOG_DIR/${name}_scrcpy.log" 2>&1 &
  SCRCPY_PID=$!
  for _ in $(seq 1 24); do
    sleep 0.5
    vd_id="$(grep -oE "\(id=[0-9]+\)" "$LOG_DIR/${name}_scrcpy.log" 2>/dev/null | head -n 1 | tr -dc '0-9' || true)"
    sf_vd_id=""
    for sf in $(adb -s "$PHONE" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2}' | tr -d '\r'); do
      case " $sf_before " in *" $sf "*) ;; *) sf_vd_id="$sf"; break ;; esac
    done
    if [ -n "$vd_id" ] && [ "$vd_id" != "0" ] && [ -n "$sf_vd_id" ]; then break; fi
  done
  test -n "$vd_id" && [ "$vd_id" != "0" ] && test -n "$sf_vd_id"
  adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null 2>&1 || true
  sleep 0.5
  adb -s "$PHONE" shell am start -W --display "$vd_id" -n "$ACTIVITY" >/dev/null
  local focused=0 _i
  for _i in $(seq 1 10); do
    if adb -s "$PHONE" shell dumpsys window displays 2>/dev/null \
      | awk -v vd="$vd_id" '$0 ~ ("mDisplayId="vd" "){f=1} f&&/mCurrentFocus/{print; exit}' \
      | grep -q "$PKG"; then
      focused=1
      break
    fi
    sleep 1
  done
  test "$focused" -eq 1
  sleep 1.5
  if [ -n "$tap_x" ] && [ -n "$tap_y" ]; then
    adb -s "$PHONE" shell input -d "$vd_id" tap "$tap_x" "$tap_y"
    sleep 0.8
  fi
  rm -f "$out"
  adb -s "$PHONE" exec-out screencap -d "$sf_vd_id" -p > "$out"
  validate_png "$out" "$exp_w" "$exp_h"
  stop_scrcpy_session
}


# Compact Phone (720x1280/360, 2.25 px/dp): V1 center Y ≈ (290.2 + 48 + 32 + 22) * 2.25 = 883 px;
# Clip 1 (~0.76..4.0s at default pxPerSecond = 72f -> 162 px/s, header 171 px) spans x ≈ 294..720 px -> tap (500, 883) to select Clip 1.
capture_vd_form_factor "p0a_compact_320x568"   "720x1280/360" 500 883
capture_vd_form_factor "p0a_landscape_832x384" "2340x1080/450"
capture_vd_form_factor "p0a_foldable_673x841"  "1768x2208/420"
capture_vd_form_factor "p0a_tablet_1280x800"   "2560x1600/320"


# 6. Gate E Mandatory Cleanup & Explicit 0-Leftover Verification
adb -s "$PHONE" shell "rm -rf \
  /sdcard/Movies/KinetixTest \
  /sdcard/Movies/kinetix_rc1_fixture_15s.mp4 \
  /sdcard/Android/data/${PKG}/files/kinetix-test.mp4 \
  /sdcard/Android/data/${PKG}/files/kinetix-test.png \
  /sdcard/Android/data/${PKG}/files/kinetix-import-*.mp4 \
  /sdcard/Android/data/${PKG}/files/proxies \
  /data/local/tmp/kinetix_anim_*.mp4"
LEFTOVER="$(adb -s "$PHONE" shell "ls -1d \
  /sdcard/Movies/KinetixTest \
  /sdcard/Android/data/${PKG}/files/proxies \
  /sdcard/Android/data/${PKG}/files/kinetix-import-*.mp4 \
  /data/local/tmp/kinetix_anim_*.mp4 2>/dev/null || true" | tr -d '\r')"
test -z "$LEFTOVER"
REMAIN_SCRCPY="$(pgrep -x scrcpy 2>/dev/null || true)"
test -z "$REMAIN_SCRCPY"
for s in window_animation_scale transition_animation_scale animator_duration_scale; do
  test "$(adb -s "$PHONE" shell settings get global "$s" | tr -d '\r')" = "1.0"
done


# 7. Executable Multimodal Vision Review Contract Gate (VISION_REVIEW_JSON)
if [ -n "${VISION_REVIEW_JSON:-}" ]; then
  verify_vision_review "$LOG_DIR" "$VISION_REVIEW_JSON"
  echo "VISION_REVIEW_JSON verified OK: $VISION_REVIEW_JSON ($LOG_DIR)"
else
  echo "Captures ready in $LOG_DIR. After multimodal inspection, write $LOG_DIR/vision_review_p0a.json and run:"
  echo "  bash $0 --verify-vision \"$LOG_DIR\" \"$LOG_DIR/vision_review_p0a.json\""
fi
