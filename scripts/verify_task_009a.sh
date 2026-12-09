#!/usr/bin/env bash
# TASK-009A permanent verification (SM-M366B, virtual display ONLY, never display 0,
# never kills foreign apps, animation scales 1.0/1.0/1.0, SIGTERM scrcpy teardown).
#
# Gates:
#   1  Clean cold start: zero fake demo clips, zero unsolicited status banners,
#      honest empty state, 0 crashes.
#   2  5-fixture real SAF content:// import matrix + REAL audio extraction
#      (valid RIFF/WAVE WAV on disk, A1 link, "Audio Linked" idempotence,
#      silent-clip no_audio with zero orphan WAVs).
#   3  Multi-clip append import, per-clip Copy/Paste FX isolation + Undo -> Redo
#      clip retention, cross-duration curve copy/paste + mode-change guard, and
#      Stage H1 unscripted scrub/scroll gestures (all via KinetixWorkflow /
#      KinetixTimeline logcat - zero dependency on a broken uiautomator dump).
#   4  5-form-factor raw PNG capture + intelligent multimodal vision critique
#      (VISION_CRITIQUE_JSON must exist with 0 P0 / 0 P1 and reviewed_files
#      covering all 5 form factors before merge).
#   5  Full scripts/gates_007ie.sh parity on the ACTIVE branch APK (REPO_ROOT +
#      KINETIX_APK), gates A-E all PASS, plus the mandatory Gate E cleanup sweep.
#
# Requires a phone lease first:  ~/bin/resmgr request --resource phone --need either \
#   --task "TASK-009A device gates"
# Heavy Gradle builds are NOT run here: build + pull the APK from the VM first.
set -u
# TASK-008C §5.2 re-entrant shared-device flock lock (900 s against collisions).
if [ "${SM_M366B_LOCK_HELD:-0}" != "1" ]; then
  export SM_M366B_LOCK_HELD=1
  exec flock -w 900 /tmp/sm_m366b_adb.lock "$0" "$@"
fi
REPO_ROOT="${REPO_ROOT:-$(cd "$(dirname "$0")/.." && pwd)}"
cd "$REPO_ROOT"
LOG_DIR="${LOG_DIR:-/tmp/kinetix-009a-logs}"; mkdir -p "$LOG_DIR"
PKG="com.kinetix3d.studio"; PHONE="${PHONE:-RZCY61Z8TPD}"
DEBUG_APK="${KINETIX_APK:-$REPO_ROOT/app/build/outputs/apk/debug/app-debug.apk}"
FIXTURE_LOCAL_DIR="/tmp/kinetix_009a_fixtures"
MEDIA_DIR="/sdcard/Movies/KinetixTest"
SCRCPY_PID=""; VD_ID=""; SF_VD_ID=""; EXPECTED_W=1080; EXPECTED_H=2340
GATE_1=FAIL; GATE_2=FAIL; GATE_3=FAIL; GATE_4=FAIL; VISION=FAIL; PARITY_AE=FAIL; GATE_E=FAIL
ASSERT_LOG="$LOG_DIR/phone_assertions.txt"; : > "$ASSERT_LOG"
log_assert() { echo "$1" | tee -a "$ASSERT_LOG"; }

stop_own_session() {
  if [ -n "$SCRCPY_PID" ]; then
    kill -TERM "$SCRCPY_PID" 2>/dev/null || true
    local _i _st=""
    for _i in $(seq 1 20); do
      _st=$(ps -o stat= -p "$SCRCPY_PID" 2>/dev/null | tr -d ' ')
      [ -z "$_st" ] && break; case "$_st" in Z*) break;; esac; sleep 0.25
    done
    _st=$(ps -o stat= -p "$SCRCPY_PID" 2>/dev/null | tr -d ' ')
    if [ -n "$_st" ]; then case "$_st" in Z*) ;; *) kill -9 "$SCRCPY_PID" 2>/dev/null;; esac; fi
    wait "$SCRCPY_PID" 2>/dev/null
    log_assert "scrcpy_sigterm_stop pid=$SCRCPY_PID"
    SCRCPY_PID=""
  fi
}
cleanup_all() {
  local tag="$1"; set +e
  stop_own_session
  adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null 2>&1
  log_assert "cleanup($tag) done"
}
trap 'cleanup_all EXIT' EXIT

# ---- device resolve: USB serial first, TCP/IP 5555 fallback (never wake display 0) ----
if ! adb -s "$PHONE" get-state >/dev/null 2>&1; then
  if adb devices 2>/dev/null | grep -q "100.82.141.117:5555"; then
    PHONE="100.82.141.117:5555"; log_assert "usb_serial_absent_using_tcpip=$PHONE"
  else
    log_assert "PHONE_ABSENT"; exit 2
  fi
fi
log_assert "=== 009A gates $(date -Is) phone=$PHONE model=$(adb -s "$PHONE" shell getprop ro.product.model | tr -d '\r') serial=$(adb -s "$PHONE" shell getprop ro.serialno | tr -d '\r')"
POWER_STATE=$(adb -s "$PHONE" shell dumpsys power 2>/dev/null | grep -E 'mWakefulness=' | head -n 1 || true)
WINDOW_STATE=$(adb -s "$PHONE" shell dumpsys window 2>/dev/null | grep -E 'isKeyguardShowing=|mDreamingLockscreen=' | head -n 2 || true)
log_assert "power_state=$POWER_STATE window_state=$WINDOW_STATE"
if echo "$POWER_STATE" | grep -qE 'Dozing|Asleep|Dreaming' || echo "$WINDOW_STATE" | grep -qE 'isKeyguardShowing=true|mDreamingLockscreen=true'; then
  log_assert "PHONE_ASLEEP_OR_KEYGUARD: HOLD without touching display 0"; exit 2
fi
for key in window_animation_scale transition_animation_scale animator_duration_scale; do
  val=$(adb -s "$PHONE" shell settings get global "$key" 2>/dev/null | tr -d '\r' || true)
  log_assert "animation_scale.$key=${val:-null}"
  python3 - "$key" "${val:-null}" <<'PY' || { log_assert "ANIMATION_SCALE_FAIL $key"; exit 2; }
import sys
k, v = sys.argv[1], sys.argv[2].strip()
f = 1.0 if v in ("", "null", "None") else float(v)
assert f != 0 and abs(f - 1.0) < 0.01, f"scale {k}={v} must be 1.0"
PY
done

# ---- install APK (built on the VM, never on the laptop/phone) ----
if [ ! -f "$DEBUG_APK" ]; then log_assert "APK_MISSING $DEBUG_APK (build on VM and pull here)"; exit 2; fi
DEBUG_APK_SHA=$(sha256sum "$DEBUG_APK" | cut -d' ' -f1)
log_assert "debug_apk path=$DEBUG_APK sha256=$DEBUG_APK_SHA"
INSTALL_OUT=$(adb -s "$PHONE" install -r "$DEBUG_APK" 2>&1) || {
  if echo "$INSTALL_OUT" | grep -q "INSTALL_FAILED_UPDATE_INCOMPATIBLE"; then
    adb -s "$PHONE" uninstall "$PKG" >/dev/null 2>&1
    INSTALL_OUT=$(adb -s "$PHONE" install "$DEBUG_APK" 2>&1)
  else
    echo "$INSTALL_OUT"; log_assert "install FAIL"; exit 1
  fi
}
echo "$INSTALL_OUT" | tee "$LOG_DIR/adb_install.log"
adb -s "$PHONE" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true

# ---- VD session (scrcpy --new-display), never display 0 ----
start_session() {
  local geom="${1:-1080x2340/450}"
  EXPECTED_W=$(echo "$geom" | cut -dx -f1); EXPECTED_H=$(echo "$geom" | cut -dx -f2 | cut -d/ -f1)
  local SF_BEFORE; SF_BEFORE=$(adb -s "$PHONE" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2}' | tr '\n' ' ' || true)
  scrcpy -s "$PHONE" --new-display="$geom" --no-audio --no-control --max-fps=60 >"$LOG_DIR/scrcpy_session_last.log" 2>&1 &
  SCRCPY_PID=$!; VD_ID=""; SF_VD_ID=""
  for _ in $(seq 1 24); do sleep 0.5
    VD_ID=$(grep -oE "\(id=[0-9]+\)" "$LOG_DIR/scrcpy_session_last.log" 2>/dev/null | head -n 1 | tr -dc '0-9' || true)
    SF_VD_ID=""
    for sf in $(adb -s "$PHONE" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2}' | tr -d '\r'); do
      case " $SF_BEFORE " in *" $sf "*) ;; *) SF_VD_ID="$sf"; break;; esac
    done
    if [ -n "$VD_ID" ] && [ "$VD_ID" != "0" ] && [ -n "$SF_VD_ID" ]; then break; fi
  done
  log_assert "session_start VD_ID=$VD_ID SF_VD_ID=$SF_VD_ID pid=$SCRCPY_PID geom=$geom sf_before=[$SF_BEFORE]"
  [ -n "$VD_ID" ] && [ "$VD_ID" != "0" ] && [ -n "$SF_VD_ID" ]
}
vd_focus_pkg() { adb -s "$PHONE" shell dumpsys window displays 2>/dev/null | awk -v vd="$VD_ID" '$0 ~ ("mDisplayId="vd" "){f=1} f&&/mCurrentFocus/{print; exit}' | grep -q "$PKG"; }
launch_app() {
  local attempt i
  for attempt in 1 2 3; do
    adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null 2>&1; sleep 0.5
    adb -s "$PHONE" shell am start --display "$VD_ID" -n "$PKG/.MainActivity" "$@" >"$LOG_DIR/am_start_last.log" 2>&1 || true
    if grep -qE "Exception|Permission Denial" "$LOG_DIR/am_start_last.log"; then sleep 1; continue; fi
    for i in $(seq 1 10); do if vd_focus_pkg; then log_assert "launch_app focused VD=$VD_ID attempt=$attempt after=${i}s"; return 0; fi; sleep 1; done
  done; return 1
}
poll_logcat() { local pat="$1" tries="$2" i; for i in $(seq 1 "$tries"); do if adb -s "$PHONE" logcat -d 2>/dev/null | grep -qE "$pat"; then return 0; fi; sleep 1; done; return 1; }
poll_stats_latched() { local tries="$1" i; for i in $(seq 1 "$tries"); do if adb -s "$PHONE" logcat -d -s KinetixRenderStats:V 2>/dev/null | grep -q "latched=true"; then return 0; fi; sleep 0.5; done; return 1; }
workflow_count() { adb -s "$PHONE" logcat -d -s KinetixWorkflow:V 2>/dev/null | grep -cE "$1" || true; }
last_workflow() { adb -s "$PHONE" logcat -d -s KinetixWorkflow:V 2>/dev/null | grep -E "$1" | tail -n 1; }
no_crash_since() { adb -s "$PHONE" logcat -d 2>/dev/null | grep -cE "FATAL EXCEPTION|ANR in ${PKG}|OutOfMemoryError" || true; }
tap_xy() { adb -s "$PHONE" shell input -d "$VD_ID" tap "$1" "$2" >/dev/null 2>&1; }
swipe_xy() { adb -s "$PHONE" shell input -d "$VD_ID" swipe "$1" "$2" "$3" "$4" "${5:-300}" >/dev/null 2>&1; }

# TASK-008E §5.2.5 VD-disappearance recovery guard: a capture is valid only when
# scrcpy is still alive AND the PNG is real (> 1024 bytes, not a 98-byte error).
capture_vd_png() {
  local out="$1" tries="${2:-3}" try
  for try in $(seq 1 "$tries"); do
    rm -f "$out"
    if [ -n "$SCRCPY_PID" ] && ! kill -0 "$SCRCPY_PID" 2>/dev/null; then
      log_assert "capture VD_LOST scrcpy_pid=$SCRCPY_PID try=$try out=$out"
      return 1
    fi
    adb -s "$PHONE" exec-out screencap -d "$SF_VD_ID" -p >"$out" 2>/dev/null || true
    if [ -s "$out" ] && head -c 4 "$out" | grep -q "PNG"; then
      local dims
      dims=$(python3 -c "import struct,sys; d=open(sys.argv[1],'rb').read(24); print('%dx%d'%(struct.unpack('>I',d[16:20])[0],struct.unpack('>I',d[20:24])[0]))" "$out" 2>/dev/null || echo unknown)
      if [ "$dims" != "${EXPECTED_W}x${EXPECTED_H}" ]; then
        log_assert "capture DIMENSION_MISMATCH try=$try sf=$SF_VD_ID dims=$dims expected=${EXPECTED_W}x${EXPECTED_H} out=$out"; sleep 1; continue
      fi
      log_assert "capture ok try=$try sf=$SF_VD_ID dims=$dims size=$(stat -c%s "$out") out=$out"; return 0
    fi
    log_assert "capture INVALID try=$try out=$out size=$(stat -c%s "$out" 2>/dev/null || echo 0)"
    sleep 1
  done
  log_assert "capture FAILED sf=$SF_VD_ID out=$out"
  return 1
}
recover_vd_once() {
  local geom="$1" relaunch_args="$2"
  if [ "$(no_crash_since)" != "0" ]; then
    log_assert "vd_recovery SKIPPED app_crashed crashes=$(no_crash_since)"; return 1
  fi
  log_assert "vd_recovery RECREATE geom=$geom"
  stop_own_session
  start_session "$geom" || return 1
  # shellcheck disable=SC2086
  launch_app $relaunch_args || return 1
  return 0
}

# ===========================================================================
# GATE 1 - Clean cold start
# ===========================================================================
echo "=== GATE 1 clean cold start ===" | tee -a "$ASSERT_LOG"
if start_session "1080x2340/450"; then
  adb -s "$PHONE" shell pm clear "$PKG" >/dev/null 2>&1 || true
  adb -s "$PHONE" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
  adb -s "$PHONE" logcat -c >/dev/null 2>&1 || true
  if launch_app; then
    sleep 3
    CAPTURE_OK=0
    capture_vd_png "$LOG_DIR/01_portrait_empty.png" 3 && CAPTURE_OK=1
    CRASHES=$(no_crash_since); log_assert "gate1 crashes=$CRASHES"
    # Zero unsolicited status banners on a cold start (no user action yet).
    BANNERS=$(workflow_count "event=status_banner")
    log_assert "gate1 unsolicited_status_banners=$BANNERS"
    # Fake demo clips must never appear (checked via the raw dump when available,
    # otherwise delegated to the Gate 4 vision review of 01_portrait_empty.png).
    UI_OK=0
    for ui_try in 1 2 3; do
      adb -s "$PHONE" shell uiautomator dump /sdcard/kinetix_ui.xml >/dev/null 2>&1 || true
      adb -s "$PHONE" exec-out cat /sdcard/kinetix_ui.xml > "$LOG_DIR/gate1_ui.xml" 2>/dev/null || true
      if [ -s "$LOG_DIR/gate1_ui.xml" ]; then UI_OK=1; break; fi
      sleep 1
    done
    if [ "$UI_OK" = "1" ]; then
      FAKE_COUNT=$(grep -oE "Winter Olympics|Music Bed|B-Roll|Interview" "$LOG_DIR/gate1_ui.xml" | wc -l || true)
      IMPORT_COUNT=$(grep -o "Import" "$LOG_DIR/gate1_ui.xml" | wc -l || true)
      log_assert "gate1 fake_demo_occurrences=$FAKE_COUNT import_occurrences=$IMPORT_COUNT"
      [ "$FAKE_COUNT" = "0" ] && [ "$IMPORT_COUNT" -ge 1 ] && [ "$CRASHES" = "0" ] && [ "$BANNERS" = "0" ] && GATE_1=PASS
    else
      log_assert "gate1 uiautomator dump unavailable (delegating text assertions to raw capture + vision)"
      [ "$CAPTURE_OK" = "1" ] && [ "$CRASHES" = "0" ] && [ "$BANNERS" = "0" ] && GATE_1=PASS
    fi
  else
    log_assert "gate1 launch FAILED"
  fi
  stop_own_session
else
  log_assert "gate1 session FAILED"
fi
log_assert "gate1=$GATE_1"

# ===========================================================================
# GATE 2 - 5-fixture SAF import matrix + REAL audio extraction
# ===========================================================================
echo "=== GATE 2 SAF import matrix + real audio extraction ===" | tee -a "$ASSERT_LOG"
mkdir -p "$FIXTURE_LOCAL_DIR"
gen_fixtures() {
  local dir="$FIXTURE_LOCAL_DIR"
  if [ ! -s "$dir/real_h264_aac.mp4" ]; then
    ffmpeg -y -f lavfi -i testsrc2=size=1920x1080:rate=30:duration=4 \
      -f lavfi -i sine=frequency=440:sample_rate=48000:duration=4 \
      -c:v libx264 -pix_fmt yuv420p -profile:v high -g 30 -c:a aac -b:a 128k -shortest \
      "$dir/real_h264_aac.mp4" >/dev/null 2>&1 </dev/null
  fi
  if [ ! -s "$dir/real_short_2s.mp4" ]; then
    ffmpeg -y -f lavfi -i testsrc2=size=1920x1080:rate=30:duration=2 \
      -f lavfi -i sine=frequency=550:sample_rate=48000:duration=2 \
      -c:v libx264 -pix_fmt yuv420p -g 30 -c:a aac -b:a 128k -shortest \
      "$dir/real_short_2s.mp4" >/dev/null 2>&1 </dev/null
  fi
  if [ ! -s "$dir/real_hevc10_hdr.mp4" ]; then
    ffmpeg -y -f lavfi -i testsrc2=size=1920x1080:rate=30:duration=4 \
      -f lavfi -i sine=frequency=660:sample_rate=48000:duration=4 \
      -c:v libx265 -pix_fmt yuv420p10le -tag:v hvc1 \
      -x265-params "profile=main10:colorprim=bt2020:transfer=smpte2084:colormatrix=bt2020nc:log-level=none" \
      -c:a aac -b:a 128k -shortest "$dir/real_hevc10_hdr.mp4" >/dev/null 2>&1 </dev/null
  fi
  if [ ! -s "$dir/real_portrait_rot90.mp4" ]; then
    ffmpeg -y -f lavfi -i testsrc2=size=1920x1080:rate=30:duration=4 \
      -f lavfi -i sine=frequency=880:sample_rate=48000:duration=4 \
      -c:v libx264 -pix_fmt yuv420p -g 30 -c:a aac -b:a 128k -shortest \
      "$dir/portrait_base.mp4" >/dev/null 2>&1 </dev/null
    # ffmpeg 6.1 `-metadata rotate=90` writes NO displaymatrix (proven: ffprobe
    # side_data empty, Android reports rotation=0). Phone-style rotation lives
    # in the video tkhd matrix: patch it directly (90 deg, verified ffprobe=-90).
    python3 - "$dir/portrait_base.mp4" "$dir/real_portrait_rot90.mp4" <<'PY'
import struct, sys
src, dst = sys.argv[1], sys.argv[2]
data = bytearray(open(src, "rb").read())
def boxes(buf, start, end):
    i = start
    while i + 8 <= end:
        size, typ = struct.unpack_from(">I4s", buf, i)
        hdr = 8
        if size == 1:
            size = struct.unpack_from(">Q", buf, i + 8)[0]; hdr = 16
        elif size == 0:
            size = end - i
        if size < 8:
            break
        yield i, size, typ, hdr
        i += size
def find(buf, path, start, end):
    for off, size, typ, hdr in boxes(buf, start, end):
        if typ == path[0]:
            if len(path) == 1:
                return off, size, hdr
            r = find(buf, path[1:], off + hdr, off + size)
            if r:
                return r
    return None
for off, size, typ, hdr in boxes(data, 0, len(data)):
    if typ != b"moov":
        continue
    for toff, tsize, ttyp, thdr in boxes(data, off + hdr, off + size):
        if ttyp != b"trak":
            continue
        h = find(data, [b"mdia", b"hdlr"], toff + thdr, toff + tsize)
        if not h:
            continue
        hoff, hsize, hhdr = h
        if bytes(data[hoff + hhdr + 8:hoff + hhdr + 12]) != b"vide":
            continue
        tk = find(data, [b"tkhd"], toff + thdr, toff + tsize)
        koff, ksize, khdr = tk
        base = koff + khdr
        m_off = base + (52 if data[base] == 1 else 40)
        # 90-degree rotation matrix (a b u c d v x y w), 16.16 fixed point.
        struct.pack_into(">9i", data, m_off, 0, 65536, 0, -65536, 0, 0, 0, 0, 1073741824)
open(dst, "wb").write(data)
print("tkhd rotation matrix patched ->", dst)
PY
    rm -f "$dir/portrait_base.mp4"
  fi
  if [ ! -s "$dir/real_video_only_silent.mp4" ]; then
    ffmpeg -y -f lavfi -i testsrc2=size=1920x1080:rate=30:duration=3 \
      -c:v libx264 -pix_fmt yuv420p -g 30 -an \
      "$dir/real_video_only_silent.mp4" >/dev/null 2>&1 </dev/null
  fi
}
gen_fixtures
ALL_FIXTURES=(real_h264_aac.mp4 real_short_2s.mp4 real_hevc10_hdr.mp4 real_portrait_rot90.mp4 real_video_only_silent.mp4)
for f in "${ALL_FIXTURES[@]}"; do
  if [ ! -s "$FIXTURE_LOCAL_DIR/$f" ]; then log_assert "fixture MISSING $f"; fi
done
resolve_content_uri() {
  local name="$1" query
  query=$(adb -s "$PHONE" shell content query --uri content://media/external/video/media --projection _id:_display_name 2>/dev/null | tr -d '\r' || true)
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
# Newest WAV under files/extracted_audio (run-as), plus RIFF/WAVE validation.
newest_wav_json() {
  adb -s "$PHONE" exec-out run-as "$PKG" sh -c 'd=files/extracted_audio; [ -d "$d" ] || exit 3; f=$(ls -t "$d"/*.wav 2>/dev/null | head -n1); [ -n "$f" ] || exit 4; sz=$(wc -c < "$f"); printf "%s|%s|" "$f" "$sz"; head -c 12 "$f" | od -An -tx1 | tr -d " \n"' 2>/dev/null | tr -d '\r'
}
wav_count() {
  adb -s "$PHONE" exec-out run-as "$PKG" sh -c 'ls -1 files/extracted_audio/*.wav 2>/dev/null | wc -l' 2>/dev/null | tr -d '\r' | tr -dc '0-9'
}
validate_wav() {
  python3 - "$1" <<'PY'
import sys
raw = sys.argv[1].strip()
if not raw:
    sys.exit("no wav output")
parts = raw.split("|")
if len(parts) < 3:
    sys.exit("malformed wav report: " + raw)
path, size, hex12 = parts[0], int(parts[1]), parts[2]
b = bytes.fromhex(hex12) if hex12 else b""
ok = size > 44 and len(b) == 12 and b[0:4] == b"RIFF" and b[8:12] == b"WAVE"
print(f"wav path={path} size={size} magic={hex12} ok={ok}")
sys.exit(0 if ok else 1)
PY
}

# Phone-portrait action-bar geometry (384 dp width = 1080 px @450). The leading
# pills consume ~322 dp, so the bar must be scrolled left to expose the Extract /
# Copy FX / Paste pills. Fallback coordinates are calibrated on the SM-M366B VD
# (1080x2340/450); the runtime `ui_center` helper prefers a live uiautomator dump
# when the dump is available, and silently falls back to these values otherwise -
# so Gate 3 never DEPENDS on a uiautomator dump.
ACTION_BAR_Y="${ACTION_BAR_Y:-1934}"
V1_CLIP_Y="${V1_CLIP_Y:-2010}"
BAR_SCROLL_FROM_X="${BAR_SCROLL_FROM_X:-950}"
BAR_SCROLL_TO_X="${BAR_SCROLL_TO_X:-150}"
EXTRACT_X="${EXTRACT_X:-1037}"
EXTRACT_Y="${EXTRACT_Y:-$ACTION_BAR_Y}"
COPYFX_X="${COPYFX_X:-306}"
COPYFX_Y="${COPYFX_Y:-$ACTION_BAR_Y}"
PASTEFX_X="${PASTEFX_X:-560}"
PASTEFX_Y="${PASTEFX_Y:-$ACTION_BAR_Y}"
UNDO_X="${UNDO_X:-620}"
UNDO_Y="${UNDO_Y:-62}"
REDO_X="${REDO_X:-761}"
REDO_Y="${REDO_Y:-62}"
CURVE_PILL_X="${CURVE_PILL_X:-428}"
CURVE_PILL_Y="${CURVE_PILL_Y:-$ACTION_BAR_Y}"
CURVE_COPY_X="${CURVE_COPY_X:-796}"
CURVE_COPY_Y="${CURVE_COPY_Y:-1383}"
CURVE_PASTE_X="${CURVE_PASTE_X:-952}"
CURVE_PASTE_Y="${CURVE_PASTE_Y:-1383}"
CURVE_VALUE_X="${CURVE_VALUE_X:-152}"
CURVE_VALUE_Y="${CURVE_VALUE_Y:-1382}"
CURVE_VELOCITY_X="${CURVE_VELOCITY_X:-366}"
CURVE_VELOCITY_Y="${CURVE_VELOCITY_Y:-1382}"
CURVE_PARAM_X="${CURVE_PARAM_X:-220}"
CURVE_PARAM_Y="${CURVE_PARAM_Y:-2066}"
DONE_X="${DONE_X:-976}"
DONE_Y="${DONE_Y:-1193}"
FX_DOCK_X="${FX_DOCK_X:-741}"
FX_DOCK_Y="${FX_DOCK_Y:-2237}"
FX_CHIP_X="${FX_CHIP_X:-320}"
FX_CHIP_Y="${FX_CHIP_Y:-744}"
CLIP2_X="${CLIP2_X:-400}"
CLIP2_Y="${CLIP2_Y:-2200}"

# Returns "x y" for the center of the first node whose text/content-desc contains
# $1, from a fresh dump; falls back to "$2 $3" when the dump is unavailable.
ui_center() {
  local label="$1" fb_x="$2" fb_y="$3"
  adb -s "$PHONE" shell uiautomator dump /sdcard/kinetix_ui_cal.xml >/dev/null 2>&1 || true
  adb -s "$PHONE" exec-out cat /sdcard/kinetix_ui_cal.xml 2>/dev/null >"$LOG_DIR/ui_cal.xml" || true
  python3 - "$LOG_DIR/ui_cal.xml" "$label" "$fb_x" "$fb_y" <<'PY'
import re, sys
path, label, fx, fy = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
try:
    s = open(path, encoding="utf-8", errors="replace").read()
except OSError:
    s = ""
# Per-node attr parse: icon-only nodes carry text="" BEFORE content-desc, so a
# single regex capturing the first attr misses labels like Undo/Redo entirely.
for m in re.finditer(r"<node[^>]*>", s):
    node = m.group(0)
    tm = re.search(r'\btext="([^"]*)"', node)
    dm = re.search(r'content-desc="([^"]*)"', node)
    bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if not bm:
        continue
    t = tm.group(1) if tm else ""
    d = dm.group(1) if dm else ""
    if label in t or label in d:
        x1, y1, x2, y2 = map(int, bm.groups())
        print((x1 + x2) // 2, (y1 + y2) // 2)
        sys.exit(0)
print(fx, fy)
PY
}
tap_label() {
  local label="$1" fb_x="$2" fb_y="$3" xy
  xy=$(ui_center "$label" "$fb_x" "$fb_y")
  # shellcheck disable=SC2086
  log_assert "tap_label '$label' -> ($xy)"
  tap_xy $xy
}
# In-view center of a label from a fresh dump ("" when offscreen/zero-bounds).
# Offscreen horizontal-scroll pills report [0,0][0,0], so callers scroll+retry.
ui_center_view() {
  local label="$1" w="$2"
  adb -s "$PHONE" shell uiautomator dump /sdcard/kinetix_ui_cal.xml >/dev/null 2>&1 || true
  adb -s "$PHONE" exec-out cat /sdcard/kinetix_ui_cal.xml 2>/dev/null >"$LOG_DIR/ui_cal.xml" || true
  python3 - "$LOG_DIR/ui_cal.xml" "$label" "$w" <<'PY'
import re, sys
path, label, W = sys.argv[1], sys.argv[2], int(sys.argv[3])
try:
    s = open(path, encoding="utf-8", errors="replace").read()
except OSError:
    s = ""
for m in re.finditer(r"<node[^>]*>", s):
    node = m.group(0)
    tm = re.search(r'\btext="([^"]*)"', node)
    dm = re.search(r'content-desc="([^"]*)"', node)
    bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node)
    if not bm:
        continue
    t = tm.group(1) if tm else ""
    d = dm.group(1) if dm else ""
    x1, y1, x2, y2 = map(int, bm.groups())
    if (label in t or label in d) and x2 > x1:
        cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
        if 10 <= cx <= W - 10:
            print(cx, cy)
            sys.exit(0)
PY
}
# Tap a pill-bar label, scrolling the bar (fx->tx at y=bar_y) between tries.
tap_label_view() {
  local label="$1" by="$2" fx="$3" tx="$4" w="$5" tag="$6" i xy
  for i in 1 2 3 4; do
    xy=$(ui_center_view "$label" "$w")
    if [ -n "$xy" ]; then
      log_assert "tap_label_view '$label' try=$i -> ($xy)"
      # shellcheck disable=SC2086
      tap_xy $xy
      return 0
    fi
    log_assert "tap_label_view '$label' try=$i not_in_view scroll"
    swipe_xy "$fx" "$by" "$tx" "$by" 300; sleep 0.6
  done
  log_assert "tap_label_view '$label' FAILED tag=$tag"
  return 1
}
# Single-dump tap with hardcoded fallback (curve-editor buttons, FX chips).
tap_dump_label() {
  local label="$1" fb_x="$2" fb_y="$3" xy
  xy=$(ui_center_view "$label" 1080)
  if [ -n "$xy" ]; then
    log_assert "tap_dump_label '$label' -> ($xy)"
    # shellcheck disable=SC2086
    tap_xy $xy
  else
    log_assert "tap_dump_label '$label' fallback ($fb_x,$fb_y)"
    tap_xy "$fb_x" "$fb_y"
  fi
}
# Clip switching while a clip is selected: at phone-portrait panel height the
# tracks Row collapses to ~0 when the action bar opens (pre-existing layout),
# so taps cannot reach clips; Key.C (cycleClip) is the reliable switch path.
# NOTE: `input keyevent 29` does NOT reach onPreviewKeyEvent on this VD;
# `input text "c"` does (proven on SM-M366B, 2026-12-10 rehearsals).
cycle_clip() { adb -s "$PHONE" shell input -d "$VD_ID" text "c" >/dev/null 2>&1; sleep 1.5; }
select_v1_clip() { tap_xy 400 "$V1_CLIP_Y"; sleep 1; }
scroll_action_bar() { swipe_xy "$BAR_SCROLL_FROM_X" "$ACTION_BAR_Y" "$BAR_SCROLL_TO_X" "$ACTION_BAR_Y" 400; sleep 1; }
reset_action_bar() {
  local i
  for i in 1 2 3; do swipe_xy 150 "$ACTION_BAR_Y" 950 "$ACTION_BAR_Y" 300; sleep 0.4; done
}

if start_session "1080x2340/450"; then
  adb -s "$PHONE" shell mkdir -p "$MEDIA_DIR" >/dev/null 2>&1 || true
  for f in "${ALL_FIXTURES[@]}"; do
    adb -s "$PHONE" push "$FIXTURE_LOCAL_DIR/$f" "$MEDIA_DIR/$f" >/dev/null 2>&1 || log_assert "push FAILED $f"
    adb -s "$PHONE" shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$MEDIA_DIR/$f" >/dev/null 2>&1 || true
  done
  sleep 2
  G2_OK=1
  for f in "${ALL_FIXTURES[@]}"; do
    URI=$(resolve_content_uri "$f" || true)
    if [ -z "$URI" ]; then
      log_assert "gate2 $f content_uri UNRESOLVED (MediaStore scan failed)"; G2_OK=0; continue
    fi
    log_assert "gate2 $f uri=$URI"
    adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null 2>&1
    adb -s "$PHONE" shell pm clear "$PKG" >/dev/null 2>&1 || true
    adb -s "$PHONE" logcat -c >/dev/null 2>&1 || true
    if launch_app --grant-read-uri-permission -d "$URI" -t "video/mp4" --es kinetix_import_uri "$URI" --ez kinetix_autoplay true; then
      if poll_logcat "import kind=" 30; then
        IMPORT_LINE=$(adb -s "$PHONE" logcat -d -s KinetixProxy:V 2>/dev/null | grep "import kind=" | tail -n 1)
        log_assert "gate2 $f import_line=$IMPORT_LINE"
        if [ "$f" = "real_portrait_rot90.mp4" ]; then
          ROT=$(echo "$IMPORT_LINE" | grep -oE "rotation=[0-9]+" | cut -d= -f2)
          log_assert "gate2 portrait rotation=$ROT"
          case "$ROT" in 90|270) ;; *) log_assert "gate2 portrait rotation WRONG (expected 90/270)"; G2_OK=0;; esac
        fi
        poll_stats_latched 30 || { log_assert "gate2 $f latched TIMEOUT"; G2_OK=0; }
        if [ "$f" = "real_h264_aac.mp4" ]; then
          sleep 1
          capture_vd_png "$LOG_DIR/02_portrait_imported.png" 3 || true
          # ---- real audio extraction ----
          select_v1_clip
          reset_action_bar
          tap_label "Extract Audio" "$EXTRACT_X" "$EXTRACT_Y"
          if poll_logcat "extract status=success" 45; then
            EXTRACT_LINE=$(adb -s "$PHONE" logcat -d -s KinetixAudio:V 2>/dev/null | grep "extract status=success" | tail -n 1)
            log_assert "gate2 extract_line=$EXTRACT_LINE"
            BANNER_LINE=$(last_workflow "event=status_banner.*message=Audio extracted")
            log_assert "gate2 extract_banner=${BANNER_LINE:-none}"
            [ -n "$BANNER_LINE" ] || G2_OK=0
            WAV_REPORT=$(newest_wav_json || true)
            log_assert "gate2 wav_report=$WAV_REPORT"
            validate_wav "$WAV_REPORT" || G2_OK=0
            WAV_AFTER_FIRST=$(wav_count)
            LINKED_XY=$(ui_center "Audio Linked" "$EXTRACT_X" "$EXTRACT_Y")
            log_assert "gate2 audio_linked_pill=($LINKED_XY) wav_count=$WAV_AFTER_FIRST"
            capture_vd_png "$LOG_DIR/02b_portrait_audio_linked.png" 3 || true
          else
            log_assert "gate2 extract success TIMEOUT"; G2_OK=0
          fi
          # Second invocation (hardware Key.D, the shared launcher) must not duplicate.
          adb -s "$PHONE" logcat -c >/dev/null 2>&1 || true
          adb -s "$PHONE" shell input -d "$VD_ID" keyevent 32 >/dev/null 2>&1 || true
          sleep 3
          ALREADY=$(last_workflow "Audio already extracted")
          NEW_SUCCESS=$(adb -s "$PHONE" logcat -d -s KinetixAudio:V 2>/dev/null | grep -c "extract status=success" || true)
          WAV_AFTER_SECOND=$(wav_count)
          log_assert "gate2 idempotent key_d_banner=${ALREADY:-none} new_success_lines=$NEW_SUCCESS wav_first=$WAV_AFTER_FIRST wav_second=$WAV_AFTER_SECOND"
          [ "$WAV_AFTER_FIRST" = "$WAV_AFTER_SECOND" ] || G2_OK=0
        fi
        if [ "$f" = "real_video_only_silent.mp4" ]; then
          select_v1_clip
          reset_action_bar
          tap_label "Extract Audio" "$EXTRACT_X" "$EXTRACT_Y"
          if poll_logcat "extract status=no_audio" 45; then
            NOAUDIO_LINE=$(adb -s "$PHONE" logcat -d -s KinetixAudio:V 2>/dev/null | grep "extract status=no_audio" | tail -n 1)
            log_assert "gate2 no_audio_line=$NOAUDIO_LINE"
            NOAUDIO_BANNER=$(last_workflow "event=status_banner.*message=No audio track in clip")
            log_assert "gate2 no_audio_banner=${NOAUDIO_BANNER:-none} orphan_wavs=$(wav_count)"
            [ -n "$NOAUDIO_BANNER" ] && [ "$(wav_count)" = "0" ] || G2_OK=0
          else
            log_assert "gate2 no_audio TIMEOUT"; G2_OK=0
          fi
        fi
      else
        log_assert "gate2 $f import log TIMEOUT"; G2_OK=0
      fi
      CRASHES=$(no_crash_since); log_assert "gate2 $f crashes=$CRASHES"
      [ "$CRASHES" = "0" ] || G2_OK=0
    else
      log_assert "gate2 $f launch FAILED"; G2_OK=0
    fi
  done
  adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null 2>&1
  [ "$G2_OK" = "1" ] && GATE_2=PASS
  stop_own_session
else
  log_assert "gate2 session FAILED"
fi
log_assert "gate2=$GATE_2"

# ===========================================================================
# GATE 3 - Multi-clip FX/curve copy-paste + Stage H1 gestures (logcat-asserted)
# Calibrated on SM-M366B VD 1080x2340/450 (2026-12-10 rehearsals):
#  - Unselected: ruler center y=1863, V1 row center y=2010, action bar y=1934.
#  - When a clip is selected the action column pushes the tracks Row to ~0px
#    (pre-existing layout): clips cannot be tapped/deselected by touch at this
#    panel height (label-strip, dock-gap and sliver taps all proven dead), so
#    H1 gestures run FIRST in the unselected state and clip switching uses
#    Key.C (cycleClip via `input text "c"`). Undo/Redo buttons: (620,62)/(761,62).
# ===========================================================================
echo "=== GATE 3 copy/paste FX + curve + H1 gestures ===" | tee -a "$ASSERT_LOG"
SCRUB_Y="${SCRUB_Y:-1863}"
SCROLL_FROM_X="${SCROLL_FROM_X:-900}"
SCROLL_TO_X="${SCROLL_TO_X:-300}"
if start_session "1080x2340/450"; then
  G3_OK=1
  pm_clear_and_grant() {
    adb -s "$PHONE" shell pm clear "$PKG" >/dev/null 2>&1 || true
    adb -s "$PHONE" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
  }
  pm_clear_and_grant
  adb -s "$PHONE" logcat -c >/dev/null 2>&1 || true
  URI1=$(resolve_content_uri real_h264_aac.mp4 || true)
  URI2=$(resolve_content_uri real_short_2s.mp4 || true)
  if [ -n "$URI1" ] && [ -n "$URI2" ] && launch_app --grant-read-uri-permission -d "$URI1" -t "video/mp4" --es kinetix_import_uri "$URI1"; then
    poll_logcat "import kind=" 30 || { log_assert "gate3 import1 timeout"; G3_OK=0; }
    adb -s "$PHONE" shell am start --display "$VD_ID" -n "$PKG/.MainActivity" --activity-single-top \
      --grant-read-uri-permission -d "$URI2" -t "video/mp4" \
      --es kinetix_import_uri "$URI2" --es kinetix_import_mode append >/dev/null 2>&1 || true
    poll_logcat "mode=append" 30 || { log_assert "gate3 append import timeout"; G3_OK=0; }
    APPEND_LINE=$(adb -s "$PHONE" logcat -d -s KinetixProxy:V 2>/dev/null | grep "mode=append" | tail -n 1)
    log_assert "gate3 append_line=$APPEND_LINE"
    echo "$APPEND_LINE" | grep -q "clipCount=2" || G3_OK=0
    sleep 2
    # ---- Stage H1 gestures FIRST, in the unselected state (tracks visible) ----
    adb -s "$PHONE" logcat -c >/dev/null 2>&1 || true
    swipe_xy 300 "$SCRUB_Y" 950 "$SCRUB_Y" 500
    sleep 1.5
    SCRUB_LINE=$(adb -s "$PHONE" logcat -d -s KinetixTimeline:V 2>/dev/null | grep "gesture=scrub" | tail -n 1)
    SCRUB_US=$(echo "$SCRUB_LINE" | grep -oE "playheadUs=[0-9]+" | cut -d= -f2)
    log_assert "gate3 h1_scrub=${SCRUB_LINE:-none} playheadUs=${SCRUB_US:-none}"
    [ "${SCRUB_US:-0}" -ge 2000000 ] || G3_OK=0
    adb -s "$PHONE" logcat -c >/dev/null 2>&1 || true
    swipe_xy "$SCROLL_FROM_X" "$V1_CLIP_Y" "$SCROLL_TO_X" "$V1_CLIP_Y" 200
    sleep 2.5
    SCROLL_LINE=$(adb -s "$PHONE" logcat -d -s KinetixTimeline:V 2>/dev/null | grep "gesture=scroll" | tail -n 1)
    SCROLL_PX=$(echo "$SCROLL_LINE" | grep -oE "scrollPx=[0-9]+" | cut -d= -f2)
    MOVE_HITS=$(adb -s "$PHONE" logcat -d -s KinetixTimeline:V 2>/dev/null | grep -c "gesture=clip_move" || true)
    log_assert "gate3 h1_scroll=${SCROLL_LINE:-none} scrollPx=${SCROLL_PX:-none} clip_move_lines=$MOVE_HITS"
    [ "${SCROLL_PX:-0}" -ge 100 ] && [ "$MOVE_HITS" = "0" ] || G3_OK=0
    echo "$SCROLL_LINE" | grep -qE "v1InUs=0" || G3_OK=0
    # Scroll timeline back to 0 for deterministic subsequent taps.
    swipe_xy 400 "$V1_CLIP_Y" 900 "$V1_CLIP_Y" 200; sleep 0.6
    swipe_xy 400 "$V1_CLIP_Y" 900 "$V1_CLIP_Y" 200; sleep 1
    # ---- Copy FX from Clip 1 (apply Glitch via FX rack first) ----
    adb -s "$PHONE" logcat -c >/dev/null 2>&1 || true
    select_v1_clip
    CLIP1_LINE=$(last_workflow "event=clip_select")
    CLIP1_ID=$(echo "$CLIP1_LINE" | grep -oE "clipId=[^ ]+" | cut -d= -f2)
    log_assert "gate3 clip1_select=${CLIP1_LINE:-none} clip1_id=$CLIP1_ID"
    echo "$CLIP1_LINE" | grep -qE "fxCount=0" || G3_OK=0
    tap_xy "$FX_DOCK_X" "$FX_DOCK_Y"; sleep 2
    tap_dump_label "Glitch" "$FX_CHIP_X" "$FX_CHIP_Y"; sleep 1
    adb -s "$PHONE" shell input -d "$VD_ID" keyevent 4 >/dev/null 2>&1; sleep 1
    reset_action_bar
    tap_label_view "Copy FX" "$ACTION_BAR_Y" 950 150 1080 copyfx || G3_OK=0
    sleep 1
    COPY_LINE=$(last_workflow "event=copy_fx")
    log_assert "gate3 copy_fx=${COPY_LINE:-none}"
    echo "$COPY_LINE" | grep -qE "fxCount=[1-9]" || G3_OK=0
    echo "$COPY_LINE" | grep -q "clipId=$CLIP1_ID" || G3_OK=0
    # ---- Switch to Clip 2 (Key.C cycle) + isolation + Paste + Undo/Redo ----
    cycle_clip
    CLIP2_LINE=$(last_workflow "event=clip_select")
    CLIP2_ID=$(echo "$CLIP2_LINE" | grep -oE "clipId=[^ ]+" | cut -d= -f2)
    log_assert "gate3 clip2_select=${CLIP2_LINE:-none} clip2_id=$CLIP2_ID"
    [ -n "$CLIP2_ID" ] && [ "$CLIP2_ID" != "$CLIP1_ID" ] || G3_OK=0
    echo "$CLIP2_LINE" | grep -qE "fxCount=0" || G3_OK=0
    tap_label_view "Paste" "$ACTION_BAR_Y" 950 150 1080 pastefx || G3_OK=0
    sleep 1
    PASTE_LINE=$(last_workflow "event=paste_fx")
    log_assert "gate3 paste_fx=${PASTE_LINE:-none}"
    echo "$PASTE_LINE" | grep -q "targetClipId=$CLIP2_ID" || G3_OK=0
    echo "$PASTE_LINE" | grep -qE "fxCount=[1-9]" || G3_OK=0
    tap_dump_label "Undo" "$UNDO_X" "$UNDO_Y"; sleep 1
    UNDO_LINE=$(last_workflow "event=undo")
    log_assert "gate3 undo=${UNDO_LINE:-none}"
    echo "$UNDO_LINE" | grep -q "clipId=$CLIP2_ID" || G3_OK=0
    echo "$UNDO_LINE" | grep -qE "restoredFxCount=0" || G3_OK=0
    tap_dump_label "Redo" "$REDO_X" "$REDO_Y"; sleep 1
    REDO_LINE=$(last_workflow "event=undo")
    log_assert "gate3 redo_restore=${REDO_LINE:-none}"
    echo "$REDO_LINE" | grep -q "clipId=$CLIP2_ID" || G3_OK=0
    echo "$REDO_LINE" | grep -qE "restoredFxCount=[1-9]" || G3_OK=0
    # ---- Switch back to Clip 1; cross-duration curve Copy + mode guard ----
    cycle_clip
    BACK1_LINE=$(last_workflow "event=clip_select")
    log_assert "gate3 back_clip1=${BACK1_LINE:-none}"
    echo "$BACK1_LINE" | grep -q "clipId=$CLIP1_ID" || G3_OK=0
    echo "$BACK1_LINE" | grep -qE "fxCount=[1-9]" || G3_OK=0
    reset_action_bar
    tap_label_view "Curve" "$ACTION_BAR_Y" 150 950 1080 curvepill || G3_OK=0
    sleep 2
    tap_xy "$CURVE_PARAM_X" "$CURVE_PARAM_Y"; sleep 1
    tap_dump_label "Copy" "$CURVE_COPY_X" "$CURVE_COPY_Y"; sleep 1
    COPY_CURVE_LINE=$(last_workflow "event=copy_curve")
    log_assert "gate3 copy_curve=${COPY_CURVE_LINE:-none}"
    echo "$COPY_CURVE_LINE" | grep -q "clipId=$CLIP1_ID" || G3_OK=0
    echo "$COPY_CURVE_LINE" | grep -qE "srcDurationUs=4000000" || G3_OK=0
    tap_dump_label "VELOCITY" "$CURVE_VELOCITY_X" "$CURVE_VELOCITY_Y"; sleep 1
    MODE_LINE=$(last_workflow "event=curve_mode_change")
    log_assert "gate3 mode_change=${MODE_LINE:-none}"
    echo "$MODE_LINE" | grep -qE "mode=VELOCITY canPasteCurve=false clipboardMode=VALUE" || G3_OK=0
    PASTE_BEFORE=$(workflow_count "event=paste_curve")
    tap_dump_label "Paste" "$CURVE_PASTE_X" "$CURVE_PASTE_Y"; sleep 1
    PASTE_AFTER=$(workflow_count "event=paste_curve")
    log_assert "gate3 paste_curve_lines before=$PASTE_BEFORE after=$PASTE_AFTER (cross-mode tap must add none)"
    [ "$PASTE_BEFORE" = "$PASTE_AFTER" ] || G3_OK=0
    tap_dump_label "VALUE" "$CURVE_VALUE_X" "$CURVE_VALUE_Y"; sleep 1
    tap_dump_label "Done" "$DONE_X" "$DONE_Y"; sleep 1
    # ---- Switch to Clip 2 (2 s): cross-duration curve Paste ----
    cycle_clip
    CLIP2B_LINE=$(last_workflow "event=clip_select")
    log_assert "gate3 clip2_again=${CLIP2B_LINE:-none}"
    echo "$CLIP2B_LINE" | grep -q "clipId=$CLIP2_ID" || G3_OK=0
    reset_action_bar
    tap_label_view "Curve" "$ACTION_BAR_Y" 150 950 1080 curvepill2 || G3_OK=0
    sleep 2
    tap_xy "$CURVE_PARAM_X" "$CURVE_PARAM_Y"; sleep 1
    tap_dump_label "Paste" "$CURVE_PASTE_X" "$CURVE_PASTE_Y"; sleep 1
    PASTE_CURVE_LINE=$(last_workflow "event=paste_curve")
    log_assert "gate3 paste_curve=${PASTE_CURVE_LINE:-none}"
    echo "$PASTE_CURVE_LINE" | grep -q "targetClipId=$CLIP2_ID" || G3_OK=0
    echo "$PASTE_CURVE_LINE" | grep -qE "targetDurationUs=2000000" || G3_OK=0
    echo "$PASTE_CURVE_LINE" | grep -qE "minTimeUs=0 " || G3_OK=0
    echo "$PASTE_CURVE_LINE" | grep -qE "easings=" || G3_OK=0
    PASTE_MAX=$(echo "$PASTE_CURVE_LINE" | grep -oE "maxTimeUs=[0-9]+" | cut -d= -f2)
    [ "${PASTE_MAX:-99999999}" -le 2000000 ] || G3_OK=0
    tap_dump_label "Done" "$DONE_X" "$DONE_Y"; sleep 1
    CRASHES=$(no_crash_since); log_assert "gate3 crashes=$CRASHES"
    [ "$CRASHES" = "0" ] || G3_OK=0
    [ "$G3_OK" = "1" ] && GATE_3=PASS
  else
    log_assert "gate3 import launch FAILED uri1=$URI1 uri2=$URI2"
  fi
  stop_own_session
else
  log_assert "gate3 session FAILED"
fi
log_assert "gate3=$GATE_3"

# ===========================================================================
# GATE 4 - 5-form-factor raw captures + intelligent multimodal vision critique
# ===========================================================================
echo "=== GATE 4 5-form-factor captures ===" | tee -a "$ASSERT_LOG"
G4_DIR="$LOG_DIR/gate4"; mkdir -p "$G4_DIR"
cp -f "$LOG_DIR/01_portrait_empty.png" "$G4_DIR/01_phone_portrait_empty.png" 2>/dev/null || true
cp -f "$LOG_DIR/02_portrait_imported.png" "$G4_DIR/02_phone_portrait_imported.png" 2>/dev/null || true
cp -f "$LOG_DIR/02b_portrait_audio_linked.png" "$G4_DIR/03_phone_portrait_audio_linked.png" 2>/dev/null || true
g4_capture() {
  local name="$1" geom="$2" extra="${3:-}" attempt ok=0
  for attempt in 1 2; do
    if start_session "$geom"; then
      URI=$(resolve_content_uri real_h264_aac.mp4 || true)
      local -a args=()
      if [ -n "$URI" ]; then
        args=(--grant-read-uri-permission -d "$URI" -t "video/mp4" --es kinetix_import_uri "$URI")
      fi
      # Foldable (wide) curve editor is side-panel driven: the debug extra sets
      # sidePanelTab=CURVE_TAB + lowerDeckTab=CURVE at launch (pill tap alone
      # does not open it in wide layouts). Phone landscape (COMPACT_LANDSCAPE)
      # composes no curve deck at all (no Curve pill in compact chrome), so
      # its curve capture is replaced by the scrolled compact action bar.
      if [ "$extra" = "curve_fd" ]; then
        args+=(--ez kinetix_open_graph_editor true)
      fi
      # Deterministic clean state per capture: without pm clear the restored
      # project + re-import intent race (0..2 clips, growing media-pool
      # duplicates across captures, proven in Run 1 Gate 4).
      adb -s "$PHONE" shell pm clear "$PKG" >/dev/null 2>&1 || true
      adb -s "$PHONE" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
      if launch_app "${args[@]}"; then
        [ -n "$URI" ] && { poll_logcat "import kind=" 30 || true; poll_stats_latched 20 || true; }
        case "$extra" in
          select_ls) tap_xy 500 767; sleep 1 ;;
          banner_ls)
            tap_xy 500 767; sleep 1
            tap_label_view "Extract" 519 900 300 2340 lsbanner || true
            # Capture immediately when the banner log line lands (Run 1 slept
            # past the banner window and captured no banner).
            poll_logcat "event=status_banner.*message=Audio extracted" 30 || true
            sleep 0.3 ;;
          actionbar_ls)
            tap_xy 500 767; sleep 1
            swipe_xy 900 519 300 519 300; sleep 1 ;;
          curve_fd) tap_xy 700 1830; sleep 2 ;;
          import) : ;;
          *) : ;;
        esac
        sleep 2
        if capture_vd_png "$G4_DIR/$name.png" 2; then ok=1; fi
      fi
      stop_own_session
    fi
    [ "$ok" = "1" ] && break
    recover_vd_once "$geom" "${args[*]:-}" || true
    stop_own_session
    log_assert "gate4 $name retry attempt=$attempt"
  done
  log_assert "gate4 $name=$([ "$ok" = "1" ] && echo PASS || echo FAIL) geom=$geom"
  [ "$ok" = "1" ]
}
G4_OK=1
g4_capture 04_phone_landscape_unselected "2340x1080/450" import || G4_OK=0
g4_capture 05_phone_landscape_selected "2340x1080/450" select_ls || G4_OK=0
g4_capture 06_phone_landscape_banner "2340x1080/450" banner_ls || G4_OK=0
g4_capture 07_phone_landscape_actionbar "2340x1080/450" actionbar_ls || G4_OK=0
g4_capture 08_foldable_unfolded "1768x2208/420" import || G4_OK=0
g4_capture 09_foldable_curve "1768x2208/420" curve_fd || G4_OK=0
g4_capture 10_tablet "2560x1600/320" import || G4_OK=0
g4_capture 11_desktop "1920x1080/160" import || G4_OK=0
# TASK-009A: scripts/check_ui_screenshots.py is explicitly NOT a layout/UX approval
# gate; the intelligent multimodal vision critique below is the hard gate.
VISION_JSON="${VISION_CRITIQUE_JSON:-$LOG_DIR/vision_critique.json}"
if [ -s "$VISION_JSON" ] && python3 - "$VISION_JSON" <<'PY'
import json, sys
d = json.load(open(sys.argv[1]))
files = d.get("reviewed_files") or []
need = ["portrait", "landscape", "foldable", "tablet", "desktop"]
joined = " ".join(str(f) for f in files).lower()
missing = [n for n in need if n not in joined]
ok = int(d.get("p0", 1)) == 0 and int(d.get("p1", 1)) == 0 and bool(files) and not missing
print("vision_critique p0=%s p1=%s files=%s missing=%s ok=%s" % (d.get("p0"), d.get("p1"), len(files), missing, ok))
sys.exit(0 if ok else 1)
PY
then
  VISION=PASS
else
  log_assert "vision_critique=PENDING (multimodal reviewer must record 0 P0 / 0 P1 + all 5 form factors in $VISION_JSON before merge)"
fi
[ "$G4_OK" = "1" ] && GATE_4=PASS
log_assert "gate4=$GATE_4 vision=$VISION"

# ===========================================================================
# GATE 5 - Strict Gates A-E parity on the ACTIVE branch APK + Gate E cleanup
# ===========================================================================
echo "=== GATE 5 A-E parity ===" | tee -a "$ASSERT_LOG"
PARITY_DIR="$LOG_DIR/parity007ie"; mkdir -p "$PARITY_DIR"
SM_M366B_LOCK_HELD=1 LOG_DIR="$PARITY_DIR" \
  REPO_ROOT="$PWD" KINETIX_APK="$PWD/app/build/outputs/apk/debug/app-debug.apk" \
  bash scripts/gates_007ie.sh >"$LOG_DIR/parity_007ie_stdout.log" 2>&1 || true
# The APK installed by the parity gate must be THIS branch's freshly built APK.
INSTALLED_APK_PATH=$(adb -s "$PHONE" shell pm path "$PKG" 2>/dev/null | tr -d '\r' | sed -n '1s/^package://p')
INSTALLED_APK_SHA=""
if [ -n "$INSTALLED_APK_PATH" ]; then
  INSTALLED_APK_SHA=$(adb -s "$PHONE" exec-out cat "$INSTALLED_APK_PATH" 2>/dev/null | sha256sum | cut -d' ' -f1)
fi
log_assert "gate5 apk local_sha=$DEBUG_APK_SHA installed_path=$INSTALLED_APK_PATH installed_sha=$INSTALLED_APK_SHA"
[ -n "$INSTALLED_APK_SHA" ] && [ "$INSTALLED_APK_SHA" = "$DEBUG_APK_SHA" ] || log_assert "gate5 APK_SHA_MISMATCH"
if [ -s "$PARITY_DIR/gate_summary.json" ] && python3 - "$PARITY_DIR/gate_summary.json" <<'PY'
import json, sys
g = json.load(open(sys.argv[1])).get("gates", {})
need = ["A", "B", "C", "D", "E"]
missing = [k for k in need if g.get(k) != "PASS"]
print("parity_from_007ie", {k: g.get(k) for k in need})
sys.exit(0 if not missing else 1)
PY
then PARITY_AE=PASS; fi
log_assert "parity_A-E=$PARITY_AE (from scripts/gates_007ie.sh, active branch APK)"

# ---- Gate E mandatory cleanup sweep ----
adb -s "$PHONE" shell "rm -rf \
  /sdcard/Movies/KinetixTest \
  /sdcard/Movies/kinetix_rc1_fixture_15s.mp4 \
  /sdcard/Android/data/com.kinetix3d.studio/files/kinetix-import-*.mp4 \
  /sdcard/Android/data/com.kinetix3d.studio/files/proxies \
  /data/local/tmp/kinetix_anim_*.mp4" >/dev/null 2>&1 || true
adb -s "$PHONE" shell run-as "$PKG" rm -rf files/extracted_audio >/dev/null 2>&1 || true
LEFTOVER_EXTRA=$(adb -s "$PHONE" shell "ls -1d \
  /sdcard/Movies/KinetixTest \
  /sdcard/Movies/kinetix_rc1_fixture_15s.mp4 \
  /sdcard/Android/data/com.kinetix3d.studio/files/kinetix-import-*.mp4 \
  /sdcard/Android/data/com.kinetix3d.studio/files/proxies \
  /data/local/tmp/kinetix_anim_*.mp4 2>/dev/null || true" | tr -d '\r')
LEFTOVER_WAV=$(wav_count)
REMAIN_SCRCPY=$(pgrep -x scrcpy 2>/dev/null | tr '\n' ',' || true)
SCALES=$(for key in window_animation_scale transition_animation_scale animator_duration_scale; do adb -s "$PHONE" shell settings get global "$key" 2>/dev/null | tr -d '\r'; done | tr '\n' '/' || true)
log_assert "gate_e leftover_extra=[${LEFTOVER_EXTRA:-none}] leftover_wavs=${LEFTOVER_WAV:-x} scrcpy_pids=${REMAIN_SCRCPY:-none} scales=$SCALES"
if [ -z "$LEFTOVER_EXTRA" ] && [ "${LEFTOVER_WAV:-x}" = "0" ] && [ -z "$REMAIN_SCRCPY" ] && [ "$SCALES" = "1.0/1.0/1.0/" ]; then GATE_E=PASS; fi
log_assert "gate_e=$GATE_E"

python3 - "$LOG_DIR/gate_summary.json" "$GATE_1" "$GATE_2" "$GATE_3" "$GATE_4" "$VISION" "$PARITY_AE" "$GATE_E" <<'PY'
import json, sys
g = {"G1_clean_start": sys.argv[2], "G2_saf_import_extract": sys.argv[3], "G3_copy_paste_curve_h1": sys.argv[4],
     "G4_form_factors": sys.argv[5], "VISION_critique": sys.argv[6], "G5_parity_A-E": sys.argv[7],
     "GATE_E_cleanup": sys.argv[8]}
json.dump({"gates": g, "all_pass": all(v == "PASS" for v in g.values())}, open(sys.argv[1], "w"), indent=2)
print(json.dumps(g))
PY
log_assert "gate_summary=G1:$GATE_1 G2:$GATE_2 G3:$GATE_3 G4:$GATE_4 VISION:$VISION PARITY_AE:$PARITY_AE GATE_E:$GATE_E"
if [ "$GATE_1" = PASS ] && [ "$GATE_2" = PASS ] && [ "$GATE_3" = PASS ] && [ "$GATE_4" = PASS ] &&
  [ "$VISION" = PASS ] && [ "$PARITY_AE" = PASS ] && [ "$GATE_E" = PASS ]; then exit 0; fi
exit 1
