#!/usr/bin/env bash
# TASK-008E permanent verification (SM-M366B, virtual display ONLY, never display 0,
# never kills foreign apps, animation scales 1.0/1.0/1.0, SIGTERM scrcpy teardown).
#
# Gates:
#   1  Clean cold start (pm clear, no extras): zero fake demo clips + Import empty state.
#   2  Real-video SAF content:// import matrix via the debuggable kinetix_import_uri
#      hook (H.264+AAC, HEVC Main10 10-bit HDR, 90-degree portrait) - exercises the
#      exact contentResolver.openInputStream + OpenableColumns.DISPLAY_NAME +
#      describeFile + MediaCodecSource pipeline (NOT the synthetic import_path bypass).
#   3  Stage H1 gestures: ruler scrub (KinetixTimeline gesture=scrub, >= 2 s seek) and
#      1-finger timeline scroll across the V1 clip body (gesture=scroll, >= 100 px,
#      v1InUs UNCHANGED, no clip_move).
#   4  5-form-factor raw PNG capture + intelligent multimodal vision critique gate
#      (VISION_CRITIQUE_JSON must exist with 0 P0 / 0 P1 findings before merge).
#   5  Gates A-E parity (t1-t4 <= 5.0% jank, 0 freezes >= 33 ms, KinetixRecomp == 0,
#      >= 58 fps) with VD-alive recovery, plus the mandatory Gate E fixture sweep.
#
# Requires a phone lease first:  ~/bin/resmgr request --resource phone --need either \
#   --task "TASK-008E device gates"
# Heavy Gradle builds are NOT run here: build + pull the APK from the VM:
#   ssh kinetix3d-tunnel 'cd ~/kinetix3d-studio && ./gradlew :app:assembleDebug'
#   scp kinetix3d-tunnel:~/kinetix3d-studio/app/build/outputs/apk/debug/app-debug.apk .
set -u
# TASK-008C §5.2 re-entrant shared-device flock lock (900 s against collisions).
if [ "${SM_M366B_LOCK_HELD:-0}" != "1" ]; then
  export SM_M366B_LOCK_HELD=1
  exec flock -w 900 /tmp/sm_m366b_adb.lock "$0" "$@"
fi
REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO_ROOT"
LOG_DIR="${LOG_DIR:-/tmp/kinetix-008e-logs}"; mkdir -p "$LOG_DIR"
PKG="com.kinetix3d.studio"; PHONE="RZCY61Z8TPD"
DEBUG_APK="${KINETIX_APK:-app/build/outputs/apk/debug/app-debug.apk}"
FIXTURE_LOCAL_DIR="/tmp/kinetix_008e_fixtures"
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
log_assert "=== 008E gates $(date -Is) phone=$PHONE model=$(adb -s "$PHONE" shell getprop ro.product.model | tr -d '\r') serial=$(adb -s "$PHONE" shell getprop ro.serialno | tr -d '\r')"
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
vd_alive() { [ -n "$VD_ID" ] && adb -s "$PHONE" shell dumpsys window displays 2>/dev/null | grep -q "mDisplayId=$VD_ID "; }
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
frames_advancing() {
  local vals last1 last2
  vals=$(adb -s "$PHONE" logcat -d -s KinetixRenderStats:V 2>/dev/null | grep -oE 'KinetixRenderStats: frames=[0-9]+' | grep -oE '[0-9]+$' | tail -n 2)
  last1=$(echo "$vals" | sed -n 1p); last2=$(echo "$vals" | sed -n 2p)
  [ -n "$last1" ] && [ -n "$last2" ] && [ "$last2" -gt "$last1" ]
}
no_crash_since() { adb -s "$PHONE" logcat -d 2>/dev/null | grep -cE "FATAL EXCEPTION|ANR in ${PKG}|OutOfMemoryError" || true; }
tap_xy() { adb -s "$PHONE" shell input -d "$VD_ID" tap "$1" "$2" >/dev/null 2>&1; }
swipe_xy() { adb -s "$PHONE" shell input -d "$VD_ID" swipe "$1" "$2" "$3" "$4" "${5:-300}" >/dev/null 2>&1; }

# TASK-008E §5.2.5 VD-disappearance recovery guard: a capture is valid only when
# scrcpy is still alive AND the PNG is real (> 1024 bytes, not a 98-byte
# "Display Id ... is not valid" error). Never silently passes on a missing VD.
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
    # 98-byte "Display Id ... is not valid" error or truncated PNG: retry.
    log_assert "capture INVALID try=$try out=$out size=$(stat -c%s "$out" 2>/dev/null || echo 0)"
    sleep 1
  done
  log_assert "capture FAILED sf=$SF_VD_ID out=$out"
  return 1
}
# Recreate the VD once after an unexpected scrcpy exit with zero app crashes.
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
# GATE 1 - Clean cold start (P0-2)
# ===========================================================================
echo "=== GATE 1 clean cold start ===" | tee -a "$ASSERT_LOG"
if start_session "1080x2340/450"; then
  adb -s "$PHONE" shell pm clear "$PKG" >/dev/null 2>&1 || true
  adb -s "$PHONE" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
  adb -s "$PHONE" logcat -c >/dev/null 2>&1 || true
  if launch_app; then
    sleep 3
    UI_OK=0
    for ui_try in 1 2 3; do
      adb -s "$PHONE" shell uiautomator dump /sdcard/kinetix_ui.xml >/dev/null 2>&1 || true
      adb -s "$PHONE" exec-out cat /sdcard/kinetix_ui.xml > "$LOG_DIR/gate1_ui.xml" 2>/dev/null || true
      if [ -s "$LOG_DIR/gate1_ui.xml" ]; then UI_OK=1; break; fi
      sleep 1
    done
    CAPTURE_OK=0
    capture_vd_png "$LOG_DIR/01_portrait_empty.png" 3 && CAPTURE_OK=1
    CRASHES=$(no_crash_since); log_assert "gate1 crashes=$CRASHES"
    if [ "$UI_OK" = "1" ]; then
      FAKE_COUNT=$(grep -oE "Winter Olympics|Music Bed|B-Roll|Interview" "$LOG_DIR/gate1_ui.xml" | wc -l || true)
      IMPORT_COUNT=$(grep -o "Import" "$LOG_DIR/gate1_ui.xml" | wc -l || true)
      log_assert "gate1 fake_demo_occurrences=$FAKE_COUNT import_occurrences=$IMPORT_COUNT"
      [ "$FAKE_COUNT" = "0" ] && [ "$IMPORT_COUNT" -ge 1 ] && [ "$CRASHES" = "0" ] && GATE_1=PASS
    else
      # uiautomator is killed by the OS on a secondary display (exit 137), so the
      # text assertions fall back to the raw capture + the multimodal Gate 4
      # review of 01_portrait_empty.png (still a hard merge gate).
      log_assert "gate1 uiautomator dump unavailable (delegating text assertions to raw capture + vision)"
      [ "$CAPTURE_OK" = "1" ] && [ "$CRASHES" = "0" ] && GATE_1=PASS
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
# GATE 2 - Real-video SAF content:// import matrix (P0-1)
# ===========================================================================
echo "=== GATE 2 real SAF import matrix ===" | tee -a "$ASSERT_LOG"
mkdir -p "$FIXTURE_LOCAL_DIR"
gen_fixtures() {
  local base="$FIXTURE_LOCAL_DIR/base_portrait.mp4"
  if [ ! -s "$FIXTURE_LOCAL_DIR/real_h264_aac.mp4" ]; then
    ffmpeg -y -f lavfi -i testsrc2=size=1920x1080:rate=30:duration=4 \
      -f lavfi -i sine=frequency=440:sample_rate=48000:duration=4 \
      -c:v libx264 -pix_fmt yuv420p -profile:v high -g 30 -c:a aac -b:a 128k -shortest \
      "$FIXTURE_LOCAL_DIR/real_h264_aac.mp4" >/dev/null 2>&1 </dev/null
  fi
  if [ ! -s "$FIXTURE_LOCAL_DIR/real_hevc10_hdr.mp4" ]; then
    ffmpeg -y -f lavfi -i testsrc2=size=1920x1080:rate=30:duration=4 \
      -f lavfi -i sine=frequency=660:sample_rate=48000:duration=4 \
      -c:v libx265 -pix_fmt yuv420p10le -tag:v hvc1 \
      -x265-params "profile=main10:colorprim=bt2020:transfer=smpte2084:colormatrix=bt2020nc:log-level=none" \
      -c:a aac -b:a 128k -shortest "$FIXTURE_LOCAL_DIR/real_hevc10_hdr.mp4" >/dev/null 2>&1 </dev/null
  fi
  if [ ! -s "$FIXTURE_LOCAL_DIR/real_portrait_rot90.mp4" ]; then
    ffmpeg -y -f lavfi -i testsrc2=size=1920x1080:rate=30:duration=4 \
      -f lavfi -i sine=frequency=880:sample_rate=48000:duration=4 \
      -c:v libx264 -pix_fmt yuv420p -g 30 -c:a aac -b:a 128k -shortest "$base" >/dev/null 2>&1 </dev/null
    ffmpeg -y -i "$base" -c copy -metadata:s:v:0 rotate=90 \
      "$FIXTURE_LOCAL_DIR/real_portrait_rot90.mp4" >/dev/null 2>&1 </dev/null
    rm -f "$base"
  fi
}
gen_fixtures
for f in real_h264_aac.mp4 real_hevc10_hdr.mp4 real_portrait_rot90.mp4; do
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

if start_session "1080x2340/450"; then
  adb -s "$PHONE" shell mkdir -p "$MEDIA_DIR" >/dev/null 2>&1 || true
  for f in real_h264_aac.mp4 real_hevc10_hdr.mp4 real_portrait_rot90.mp4; do
    adb -s "$PHONE" push "$FIXTURE_LOCAL_DIR/$f" "$MEDIA_DIR/$f" >/dev/null 2>&1 || log_assert "push FAILED $f"
    adb -s "$PHONE" shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$MEDIA_DIR/$f" >/dev/null 2>&1 || true
  done
  sleep 2
  G2_OK=1
  for f in real_h264_aac.mp4 real_hevc10_hdr.mp4 real_portrait_rot90.mp4; do
    URI=$(resolve_content_uri "$f" || true)
    if [ -z "$URI" ]; then
      log_assert "gate2 $f content_uri UNRESOLVED (MediaStore scan failed)"; G2_OK=0; continue
    fi
    log_assert "gate2 $f uri=$URI"
    adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null 2>&1
    # Fresh app data per import: no restored source_path can satisfy latched=true
    # before THIS content:// import has actually decoded a frame.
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
        if [ "$f" = "real_h264_aac.mp4" ]; then sleep 1; capture_vd_png "$LOG_DIR/02_portrait_imported.png" 3 || true; fi
      else
        log_assert "gate2 $f import log TIMEOUT"; G2_OK=0
      fi
      CRASHES=$(no_crash_since); log_assert "gate2 $f crashes=$CRASHES"
      [ "$CRASHES" = "0" ] || G2_OK=0
      if adb -s "$PHONE" logcat -d 2>/dev/null | grep -qE "FATAL EXCEPTION|ANR in ${PKG}|OutOfMemoryError"; then G2_OK=0; fi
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
# GATE 3 - Stage H1 scrub + scroll gestures (P0-3 / P0-4)
# Calibrated on the SM-M366B VD 1080x2340/450 (2.8125 px/dp).
# ===========================================================================
echo "=== GATE 3 scrub + scroll ===" | tee -a "$ASSERT_LOG"
# Ruler 48.dp hit band starts under the compact/normal transport rows; V1 is the
# first track under the ruler. Calibrated on the SM-M366B VD 1080x2340/450:
# ruler row 1504..1639, V1 1639..1763, A1 1763..1887. Override via env after a
# layout change.
SCRUB_Y="${SCRUB_Y:-1570}"
V1_CLIP_Y="${V1_CLIP_Y:-1700}"
SCRUB_FROM_X="${SCRUB_FROM_X:-300}"
SCRUB_TO_X="${SCRUB_TO_X:-750}"
SCROLL_FROM_X="${SCROLL_FROM_X:-900}"
SCROLL_TO_X="${SCROLL_TO_X:-300}"
if start_session "1080x2340/450"; then
  URI=$(resolve_content_uri real_h264_aac.mp4 || true)
  if [ -n "$URI" ] && launch_app --grant-read-uri-permission -d "$URI" -t "video/mp4" --es kinetix_import_uri "$URI" --ez kinetix_autoplay true; then
    poll_logcat "import kind=" 30 || log_assert "gate3 import timeout"
    poll_stats_latched 30 || log_assert "gate3 latched timeout"
    sleep 2
    adb -s "$PHONE" shell dumpsys gfxinfo "$PKG" reset >/dev/null 2>&1 || true
    # --- scrub across the ruler ---
    adb -s "$PHONE" logcat -c >/dev/null 2>&1 || true
    FRAMES_BEFORE=$(adb -s "$PHONE" logcat -d -s KinetixRenderStats:V 2>/dev/null | grep -oE 'frames=[0-9]+' | tail -1 | cut -d= -f2)
    swipe_xy "$SCRUB_FROM_X" "$SCRUB_Y" "$SCRUB_TO_X" "$SCRUB_Y" 400
    sleep 1.5
    SCRUB_LINE=$(adb -s "$PHONE" logcat -d -s KinetixTimeline:V 2>/dev/null | grep "gesture=scrub" | tail -n 1)
    log_assert "gate3 scrub_line=${SCRUB_LINE:-none}"
    if [ -n "$SCRUB_LINE" ]; then
      SCRUB_US=$(echo "$SCRUB_LINE" | grep -oE "playheadUs=[0-9]+" | cut -d= -f2)
      SCRUB_V1=$(echo "$SCRUB_LINE" | grep -oE "v1InUs=[0-9]+" | cut -d= -f2)
      log_assert "gate3 scrub_playheadUs=$SCRUB_US scrub_v1InUs=$SCRUB_V1"
      if [ "${SCRUB_US:-0}" -ge 2000000 ]; then
        # preview must have produced new frames after the scrub
        sleep 1
        FRAMES_AFTER=$(adb -s "$PHONE" logcat -d -s KinetixRenderStats:V 2>/dev/null | grep -oE 'frames=[0-9]+' | tail -1 | cut -d= -f2)
        log_assert "gate3 frames_before=${FRAMES_BEFORE:-none} frames_after=${FRAMES_AFTER:-none}"
        if [ -n "${FRAMES_BEFORE:-}" ] && [ -n "${FRAMES_AFTER:-}" ] && [ "$FRAMES_AFTER" -gt "$FRAMES_BEFORE" ]; then
          G3_SCRUB=1
        else
          G3_SCRUB=0
        fi
      else
        G3_SCRUB=0
      fi
    else
      G3_SCRUB=0; SCRUB_V1=""
    fi
    # --- 1-finger horizontal swipe across the V1 clip body = SCROLL, never move ---
    adb -s "$PHONE" logcat -c >/dev/null 2>&1 || true
    swipe_xy "$SCROLL_FROM_X" "$V1_CLIP_Y" "$SCROLL_TO_X" "$V1_CLIP_Y" 400
    sleep 2.5
    SCROLL_LINE=$(adb -s "$PHONE" logcat -d -s KinetixTimeline:V 2>/dev/null | grep "gesture=scroll" | tail -n 1)
    MOVE_HITS=$(adb -s "$PHONE" logcat -d -s KinetixTimeline:V 2>/dev/null | grep -c "gesture=clip_move" || true)
    log_assert "gate3 scroll_line=${SCROLL_LINE:-none} clip_move_lines=$MOVE_HITS"
    if [ -n "$SCROLL_LINE" ]; then
      SCROLL_PX=$(echo "$SCROLL_LINE" | grep -oE "scrollPx=[0-9]+" | cut -d= -f2)
      SCROLL_V1=$(echo "$SCROLL_LINE" | grep -oE "v1InUs=[0-9]+" | cut -d= -f2)
      log_assert "gate3 scrollPx=$SCROLL_PX scroll_v1InUs=$SCROLL_V1 (scrub_v1InUs=$SCRUB_V1)"
      if [ "${SCROLL_PX:-0}" -ge 100 ] && [ "${SCROLL_V1:-x}" = "${SCRUB_V1:-y}" ] && [ "$MOVE_HITS" = "0" ]; then
        G3_SCROLL=1
      else
        G3_SCROLL=0
      fi
    else
      G3_SCROLL=0
    fi
    log_assert "gate3 scrub=$G3_SCRUB scroll=$G3_SCROLL"
    [ "$G3_SCRUB" = "1" ] && [ "$G3_SCROLL" = "1" ] && GATE_3=PASS
    CRASHES=$(no_crash_since); log_assert "gate3 crashes=$CRASHES"
    [ "$CRASHES" = "0" ] || GATE_3=FAIL
  else
    log_assert "gate3 import launch FAILED uri=$URI"
  fi
  stop_own_session
else
  log_assert "gate3 session FAILED"
fi
log_assert "gate3=$GATE_3"

# ===========================================================================
# GATE 4 - 5-form-factor raw captures + intelligent multimodal vision critique
# (NO rigid pixel rules: the vision verdict is recorded in VISION_CRITIQUE_JSON)
# ===========================================================================
echo "=== GATE 4 5-form-factor captures ===" | tee -a "$ASSERT_LOG"
G4_DIR="$LOG_DIR/gate4"; mkdir -p "$G4_DIR"
cp -f "$LOG_DIR/01_portrait_empty.png" "$G4_DIR/01_portrait_empty.png" 2>/dev/null || true
cp -f "$LOG_DIR/02_portrait_imported.png" "$G4_DIR/02_portrait_imported.png" 2>/dev/null || true
LANDSCAPE_SELECT_X="${LANDSCAPE_SELECT_X:-500}"
LANDSCAPE_SELECT_Y="${LANDSCAPE_SELECT_Y:-766}"
g4_capture() {
  local name="$1" geom="$2" extra="${3:-}" attempt ok=0
  for attempt in 1 2; do
    if start_session "$geom"; then
      URI=$(resolve_content_uri real_h264_aac.mp4 || true)
      local -a args=()
      if [ -n "$URI" ]; then
        args=(--grant-read-uri-permission -d "$URI" -t "video/mp4" --es kinetix_import_uri "$URI")
      fi
      if launch_app "${args[@]}"; then
        [ -n "$URI" ] && { poll_logcat "import kind=" 30 || true; poll_stats_latched 20 || true; }
        if [ "$extra" = "select" ]; then tap_xy "$LANDSCAPE_SELECT_X" "$LANDSCAPE_SELECT_Y"; sleep 1; fi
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
  log_assert "gate4 $name=$([ "$ok" = 1 ] && echo PASS || echo FAIL) geom=$geom"
  [ "$ok" = "1" ]
}
G4_OK=1
g4_capture 03_landscape_unselected "2340x1080/450" import || G4_OK=0
g4_capture 04_landscape_selected "2340x1080/450" select || G4_OK=0
g4_capture 05_foldable "1768x2208/420" import || G4_OK=0
g4_capture 06_tablet "2560x1600/320" import || G4_OK=0
if [ "$G4_OK" = "1" ] && python3 scripts/check_ui_screenshots.py "$G4_DIR" --json-out "$LOG_DIR/gate4_screenshots.json" >>"$ASSERT_LOG" 2>&1; then
  log_assert "gate4 screenshot_noncollapse_gate=PASS count=$(ls "$G4_DIR"/*.png 2>/dev/null | wc -l)"
else
  log_assert "gate4 screenshot_noncollapse_gate=FAIL"
fi
# Multimodal vision critique hard gate: the reviewer inspects the RAW PNGs with an
# open-ended real-editor prompt and records {"p0":0,"p1":0,...} in the JSON file.
VISION_JSON="${VISION_CRITIQUE_JSON:-$LOG_DIR/vision_critique.json}"
if [ -s "$VISION_JSON" ] && python3 - "$VISION_JSON" <<'PY'
import json, sys
d = json.load(open(sys.argv[1]))
ok = int(d.get("p0", 1)) == 0 and int(d.get("p1", 1)) == 0
print("vision_critique p0=%s p1=%s ok=%s" % (d.get("p0"), d.get("p1"), ok))
sys.exit(0 if ok else 1)
PY
then
  VISION=PASS
else
  log_assert "vision_critique=PENDING (multimodal reviewer must record 0 P0 / 0 P1 in $VISION_JSON before merge)"
fi
if [ "$G4_OK" = "1" ] && [ -s "$LOG_DIR/gate4_screenshots.json" ] && python3 - "$LOG_DIR/gate4_screenshots.json" <<'PY'
import json, sys
sys.exit(0 if json.load(open(sys.argv[1])).get("status") == "PASS" else 1)
PY
then GATE_4=PASS; fi
log_assert "gate4=$GATE_4 vision=$VISION"

# ===========================================================================
# GATE 5 - Strict Gates A-E parity + mandatory Gate E fixture cleanup
# ===========================================================================
echo "=== GATE 5 A-E parity ===" | tee -a "$ASSERT_LOG"
PARITY_DIR="$LOG_DIR/parity007ie"; mkdir -p "$PARITY_DIR"
SM_M366B_LOCK_HELD=1 LOG_DIR="$PARITY_DIR" bash scripts/gates_007ie.sh >"$LOG_DIR/parity_007ie_stdout.log" 2>&1 || true
if [ -s "$PARITY_DIR/gate_summary.json" ] && python3 - "$PARITY_DIR/gate_summary.json" <<'PY'
import json, sys
g = json.load(open(sys.argv[1])).get("gates", {})
need = ["A", "B", "C", "D", "E"]
missing = [k for k in need if g.get(k) != "PASS"]
print("parity_from_007ie", {k: g.get(k) for k in need})
sys.exit(0 if not missing else 1)
PY
then PARITY_AE=PASS; fi
log_assert "parity_A-E=$PARITY_AE (from scripts/gates_007ie.sh)"

# ---- Gate E mandatory fixture cleanup sweep ----
adb -s "$PHONE" shell "rm -rf \
  /sdcard/Movies/KinetixTest \
  /sdcard/Movies/kinetix_rc1_fixture_15s.mp4 \
  /sdcard/Android/data/com.kinetix3d.studio/files/kinetix-test.mp4 \
  /sdcard/Android/data/com.kinetix3d.studio/files/kinetix-test.png \
  /sdcard/Android/data/com.kinetix3d.studio/files/kinetix-import-*.mp4 \
  /sdcard/Android/data/com.kinetix3d.studio/files/proxies \
  /data/local/tmp/kinetix_anim_*.mp4"
LEFTOVER=$(adb -s "$PHONE" shell "ls -1 \
  /sdcard/Movies/kinetix_rc1_fixture_15s.mp4 \
  /sdcard/Android/data/com.kinetix3d.studio/files/kinetix-test.mp4 \
  /sdcard/Android/data/com.kinetix3d.studio/files/kinetix-test.png 2>/dev/null || true" | tr -d '\r')
LEFTOVER_EXTRA=$(adb -s "$PHONE" shell "ls -1d \
  /sdcard/Movies/KinetixTest \
  /sdcard/Android/data/com.kinetix3d.studio/files/proxies \
  /sdcard/Android/data/com.kinetix3d.studio/files/kinetix-import-*.mp4 \
  /data/local/tmp/kinetix_anim_*.mp4 2>/dev/null || true" | tr -d '\r')
REMAIN_SCRCPY=$(pgrep -x scrcpy 2>/dev/null | tr '\n' ',' || true)
log_assert "gate_e leftover=[${LEFTOVER:-none}] extra=[${LEFTOVER_EXTRA:-none}] scrcpy_pids=${REMAIN_SCRCPY:-none}"
if [ -z "$LEFTOVER" ] && [ -z "$LEFTOVER_EXTRA" ] && [ -z "$REMAIN_SCRCPY" ]; then GATE_E=PASS; fi
log_assert "gate_e=$GATE_E"

python3 - "$LOG_DIR/gate_summary.json" "$GATE_1" "$GATE_2" "$GATE_3" "$GATE_4" "$VISION" "$PARITY_AE" "$GATE_E" <<'PY'
import json, sys
g = {"G1_clean_start": sys.argv[2], "G2_saf_import": sys.argv[3], "G3_scrub_scroll": sys.argv[4],
     "G4_form_factors": sys.argv[5], "VISION_critique": sys.argv[6], "G5_parity_A-E": sys.argv[7],
     "GATE_E_cleanup": sys.argv[8]}
json.dump({"gates": g, "all_pass": all(v == "PASS" for v in g.values())}, open(sys.argv[1], "w"), indent=2)
print(json.dumps(g))
PY
log_assert "gate_summary=G1:$GATE_1 G2:$GATE_2 G3:$GATE_3 G4:$GATE_4 VISION:$VISION PARITY_AE:$PARITY_AE GATE_E:$GATE_E"
if [ "$GATE_1" = PASS ] && [ "$GATE_2" = PASS ] && [ "$GATE_3" = PASS ] && [ "$GATE_4" = PASS ] &&
  [ "$VISION" = PASS ] && [ "$PARITY_AE" = PASS ] && [ "$GATE_E" = PASS ]; then exit 0; fi
exit 1
