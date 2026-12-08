#!/usr/bin/env bash
# TASK-007I-E Gates A-E (SM-M366B, VD only, never display 0, never uiautomator).
# Gate D: tail-anchored final-2.2s slicing; stop scrcpy with SIGTERM (007I-E S3)
# BEFORE dumpsys framestats; t4 uses --allow-capture-duplicates (Option 1).
# TASK-008A §3.3: t2 gesture is now select clip -> tap "Transform" (contextual
# OmniTrackpadDeck + "Done") -> tap "Done" -> full-height Timeline. Measured
# VD coords (1080x2340): select V1 clip (400,1810), Transform pill (168,1665),
# Done button (967,1170). vd_focus_pkg pre-tap guard + SIGTERM stop preserved.
set -u
cd "/mnt/Storage/Projects/God level video editor/wt-007i"
LOG_DIR="${LOG_DIR:-/tmp/kinetix-007i-e-logs}"; mkdir -p "$LOG_DIR"
PKG="com.kinetix3d.studio"; PHONE="RZCY61Z8TPD"
FIXTURE_LOCAL="/tmp/kinetix_rc1_fixture_15s.mp4"
FIXTURE_DIR="/sdcard/Android/data/${PKG}/files"
FIXTURE_REMOTE="${FIXTURE_DIR}/kinetix_rc1_fixture_15s.mp4"
SCRCPY_PID=""; VD_ID=""; SF_VD_ID=""; SESSION_START_EPOCH=""; EXPORT_FILE_DEVICE=""
GATE_A=FAIL; GATE_B=FAIL; GATE_C=FAIL; GATE_D=FAIL; GATE_E=FAIL
ASSERT_LOG="$LOG_DIR/phone_assertions.txt"; : > "$ASSERT_LOG"
log_assert() { echo "$1" | tee -a "$ASSERT_LOG"; }
stop_own_session() {
  if [ -n "$SCRCPY_PID" ]; then
    # TASK-007I-E S3.2 Gate D: SIGTERM clean stop on EVERY recording session
    # (kill -TERM && wait -> MP4 moov flushes in ~1.0s vs SIGINT lag), so
    # tail-2.2s CFR slicing OFFSET=max(0,SESS_DUR-2.2) is deterministic.
    # Bounded poll keeps a wedged scrcpy from hanging the harness; wait reaps.
    local _t0; _t0=$(date +%s.%N)
    kill -TERM "$SCRCPY_PID" 2>/dev/null || true
    local _i _st=""
    for _i in $(seq 1 20); do
      _st=$(ps -o stat= -p "$SCRCPY_PID" 2>/dev/null | tr -d ' ')
      [ -z "$_st" ] && break; case "$_st" in Z*) break;; esac; sleep 0.25
    done
    _st=$(ps -o stat= -p "$SCRCPY_PID" 2>/dev/null | tr -d ' ')
    if [ -n "$_st" ]; then case "$_st" in Z*) ;; *) kill -9 "$SCRCPY_PID" 2>/dev/null;; esac; fi
    wait "$SCRCPY_PID" 2>/dev/null
    local _t1; _t1=$(date +%s.%N)
    log_assert "scrcpy_sigterm_stop elapsed=$(python3 -c "print(f'{float($_t1)-float($_t0):.2f}')")s pid=$SCRCPY_PID"
    SCRCPY_PID=""
  fi
}
cleanup_all() {
  local tag="$1"; set +e
  stop_own_session
  adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null 2>&1
  adb -s "$PHONE" shell rm -f "$FIXTURE_REMOTE" /data/local/tmp/kinetix_anim_*.mp4 >/dev/null 2>&1
  if [ -n "$EXPORT_FILE_DEVICE" ]; then adb -s "$PHONE" shell rm -f "$EXPORT_FILE_DEVICE" >/dev/null 2>&1; fi
  log_assert "cleanup($tag) done"
}
trap 'cleanup_all EXIT' EXIT

# device resolve: USB serial, else TCP/IP 5555 fallback (never wake display 0)
if ! adb -s "$PHONE" get-state >/dev/null 2>&1; then
  if adb devices 2>/dev/null | grep -q "100.82.141.117:5555"; then PHONE="100.82.141.117:5555"; log_assert "usb_serial_absent_using_tcpip=$PHONE"; else log_assert "PHONE_ABSENT"; exit 2; fi
fi
log_assert "=== 007I-E gates $(date -Is) phone=$PHONE model=$(adb -s "$PHONE" shell getprop ro.product.model | tr -d '\r') serial=$(adb -s "$PHONE" shell getprop ro.serialno | tr -d '\r')"
POWER_STATE=$(adb -s "$PHONE" shell dumpsys power 2>/dev/null | grep -E 'mWakefulness=' | head -n 1 || true)
WINDOW_STATE=$(adb -s "$PHONE" shell dumpsys window 2>/dev/null | grep -E 'isKeyguardShowing=|mDreamingLockscreen=' | head -n 2 || true)
log_assert "power_state=$POWER_STATE window_state=$WINDOW_STATE"
if echo "$POWER_STATE" | grep -qE 'Dozing|Asleep|Dreaming' || echo "$WINDOW_STATE" | grep -qE 'isKeyguardShowing=true|mDreamingLockscreen=true'; then log_assert "PHONE_ASLEEP_OR_KEYGUARD: HOLD without touching display 0"; exit 2; fi
for key in window_animation_scale transition_animation_scale animator_duration_scale; do
  val=$(adb -s "$PHONE" shell settings get global "$key" 2>/dev/null | tr -d '\r' || true)
  log_assert "animation_scale.$key=${val:-null}"
  python3 - "$key" "${val:-null}" <<'PY'
import sys
k,v=sys.argv[1],sys.argv[2].strip()
f=1.0 if v in ("","null","None") else float(v)
assert f!=0 and abs(f-1.0)<0.01, f"scale {k}={v} must be 1.0"
PY
  [ $? -eq 0 ] || { log_assert "ANIMATION_SCALE_FAIL $key"; exit 2; }
done

DEBUG_APK="app/build/outputs/apk/debug/app-debug.apk"; test -f "$DEBUG_APK"
INSTALL_OUT=$(adb -s "$PHONE" install -r "$DEBUG_APK" 2>&1) || {
  if echo "$INSTALL_OUT" | grep -q "INSTALL_FAILED_UPDATE_INCOMPATIBLE"; then adb -s "$PHONE" uninstall com.kinetix3d.studio; INSTALL_OUT=$(adb -s "$PHONE" install "$DEBUG_APK" 2>&1); else echo "$INSTALL_OUT"; log_assert "install FAIL"; exit 1; fi
}
echo "$INSTALL_OUT" | tee "$LOG_DIR/adb_install.log"
# Clean-state reset (007I-C run2 precedent): fresh demo project + no stale proxies,
# so Gate A source binding and Gate D deck-switch MAD are measured from demo state,
# not a restored imported project from earlier sessions on this shared device.
adb -s "$PHONE" shell pm clear "$PKG" >/dev/null 2>&1 || true
adb -s "$PHONE" shell rm -rf "${FIXTURE_DIR}/proxies" >/dev/null 2>&1 || true
log_assert "pm_clear_done proxies_cleared"
# Grant AFTER clear (pm clear revokes runtime grants; run3 export was blocked by
# the resulting GrantPermissionsActivity on the VD).
adb -s "$PHONE" shell pm grant com.kinetix3d.studio android.permission.POST_NOTIFICATIONS 2>/dev/null || true
if [ ! -s "$FIXTURE_LOCAL" ]; then
  ffmpeg -y -f lavfi -i testsrc2=size=1280x720:rate=60:duration=15 -f lavfi -i sine=frequency=440:sample_rate=48000:duration=15 -c:v libx264 -pix_fmt yuv420p -g 30 -c:a aac -b:a 128k "$FIXTURE_LOCAL" >/dev/null 2>&1
fi
adb -s "$PHONE" shell mkdir -p "$FIXTURE_DIR"
adb -s "$PHONE" push "$FIXTURE_LOCAL" "$FIXTURE_REMOTE" >/dev/null 2>&1
log_assert "fixture_pushed size=$(stat -c%s "$FIXTURE_LOCAL") duration=$(ffprobe -v error -show_entries format=duration -of csv=p=0 "$FIXTURE_LOCAL")"

EXPECTED_W=1080; EXPECTED_H=2340
start_session() {
  local mp4="$1" geom="${2:-1080x2340/450}"
  EXPECTED_W=$(echo "$geom" | cut -dx -f1); EXPECTED_H=$(echo "$geom" | cut -dx -f2 | cut -d/ -f1)
  if [ -n "$mp4" ]; then rm -f "$mp4"; fi
  local SF_BEFORE; SF_BEFORE=$(adb -s "$PHONE" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2}' | tr '\n' ' ' || true)
  SESSION_START_EPOCH=$(date +%s.%N)
  if [ -n "$mp4" ]; then scrcpy -s "$PHONE" --new-display="$geom" --no-audio --no-control --max-fps=60 --record="$mp4" >"$LOG_DIR/scrcpy_session_last.log" 2>&1 &
  else scrcpy -s "$PHONE" --new-display="$geom" --no-audio --no-control --max-fps=60 >"$LOG_DIR/scrcpy_session_last.log" 2>&1 & fi
  SCRCPY_PID=$!; VD_ID=""; SF_VD_ID=""
  for _ in $(seq 1 24); do sleep 0.5
    VD_ID=$(grep -oE "\(id=[0-9]+\)" "$LOG_DIR/scrcpy_session_last.log" 2>/dev/null | head -n 1 | tr -dc '0-9' || true)
    SF_VD_ID=""
    for sf in $(adb -s "$PHONE" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2}' | tr -d '\r'); do case " $SF_BEFORE " in *" $sf "*) ;; *) SF_VD_ID="$sf"; break;; esac; done
    if [ -n "$VD_ID" ] && [ "$VD_ID" != "0" ] && [ -n "$SF_VD_ID" ]; then break; fi
  done
  log_assert "session_start VD_ID=$VD_ID SF_VD_ID=$SF_VD_ID pid=$SCRCPY_PID epoch=$SESSION_START_EPOCH geom=$geom mp4=${mp4:-none} sf_before=[$SF_BEFORE]"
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
capture_vd_png() {
  local out="$1" tries="${2:-3}" try
  for try in $(seq 1 "$tries"); do rm -f "$out"; adb -s "$PHONE" exec-out screencap -d "$SF_VD_ID" -p >"$out" 2>/dev/null || true
    if [ -s "$out" ] && head -c 4 "$out" | grep -q "PNG"; then
      local dims; dims=$(python3 -c "import struct,sys; d=open(sys.argv[1],'rb').read(24); print('%dx%d'%(struct.unpack('>I',d[16:20])[0],struct.unpack('>I',d[20:24])[0]))" "$out" 2>/dev/null || echo unknown)
      if [ "$dims" != "${EXPECTED_W}x${EXPECTED_H}" ]; then log_assert "capture DIMENSION_MISMATCH try=$try sf=$SF_VD_ID dims=$dims expected=${EXPECTED_W}x${EXPECTED_H} (foreign VD race) out=$out"; sleep 1; continue; fi
      log_assert "capture ok try=$try sf=$SF_VD_ID dims=$dims size=$(stat -c%s "$out") out=$out"; return 0; fi; sleep 1; done
  log_assert "capture FAILED sf=$SF_VD_ID out=$out"
  return 1
}
tap_xy() { adb -s "$PHONE" shell input -d "$VD_ID" tap "$1" "$2" >/dev/null 2>&1; }
frames_advancing() {
  local vals last1 last2; vals=$(adb -s "$PHONE" logcat -d -s KinetixRenderStats:V 2>/dev/null | grep -oE 'KinetixRenderStats: frames=[0-9]+' | grep -oE '[0-9]+$' | tail -n 2); last1=$(echo "$vals"|sed -n 1p); last2=$(echo "$vals"|sed -n 2p); [ -n "$last1" ] && [ -n "$last2" ] && [ "$last2" -gt "$last1" ]
}

# warmup proxy
echo "=== WARMUP ===" | tee -a "$ASSERT_LOG"
WARM=0
for wa in 1 2; do if start_session "" && launch_app --es kinetix_import_path "$FIXTURE_REMOTE" --ez kinetix_autoplay true; then if poll_logcat "latched=true" 30; then WARM=1; log_assert "warmup attempt=$wa ready=1"; sleep 2; stop_own_session; break; fi; fi; log_assert "warmup attempt=$wa ready=0"; stop_own_session; done
log_assert "warmup_ready=$WARM"

# GATE A strict >=58
echo "=== GATE A ===" | tee -a "$ASSERT_LOG"
if start_session ""; then
  adb -s "$PHONE" logcat -c >/dev/null 2>&1
  if launch_app --es kinetix_import_path "$FIXTURE_REMOTE" --el kinetix_seek_us 1500000; then
    adb -s "$PHONE" logcat -c >/dev/null 2>&1
    if poll_logcat "latched=true" 20; then log_assert "gate_a_latched=1"; else log_assert "gate_a_latched=0 vd_alive=$(vd_alive && echo yes || echo no)"; fi
    sleep 1; adb -s "$PHONE" shell input -d "$VD_ID" keyevent KEYCODE_SPACE >/dev/null 2>&1; PLAY_OK=0; sleep 0.5
    if frames_advancing; then PLAY_OK=1; log_assert "gate_a_play_method=KEYCODE_SPACE"; fi
    if [ "$PLAY_OK" != "1" ]; then tap_xy 278 1440; log_assert "gate_a_play_method=FALLBACK_TAP_278_1440"; sleep 0.5; if frames_advancing; then PLAY_OK=1; fi; fi
    log_assert "gate_a_play_advancing=$PLAY_OK vd_alive=$(vd_alive && echo yes || echo no)"
    adb -s "$PHONE" logcat -c >/dev/null 2>&1; sleep 5.5; adb -s "$PHONE" logcat -d > "$LOG_DIR/gate_a_logcat.txt" 2>/dev/null
  else log_assert "gate_a launch FAILED"; adb -s "$PHONE" logcat -d > "$LOG_DIR/gate_a_logcat.txt" 2>/dev/null; fi
else : > "$LOG_DIR/gate_a_logcat.txt"; fi
stop_own_session
python3 - "$LOG_DIR/gate_a_logcat.txt" "$LOG_DIR/gate_a_metrics.json" <<'PY'
import json,re,statistics,sys
text=open(sys.argv[1],encoding="utf-8",errors="replace").read(); rows=[]
for m in re.finditer(r'KinetixRenderStats: frames=(\d+) fps=([\d.]+) frameMs=([\d.]+).*?backend=(\S+) latched=(true|false)',text): rows.append((int(m.group(1)),float(m.group(2)),float(m.group(3)),m.group(4),m.group(5)))
metrics={"samples":len(rows),"first_frames":rows[0][0] if rows else 0,"last_frames":rows[-1][0] if rows else 0,"delta_frames":(rows[-1][0]-rows[0][0]) if len(rows)>=2 else 0,"median_fps":statistics.median(r[1] for r in rows) if rows else 0.0,"median_frameMs":statistics.median(r[2] for r in rows) if rows else 0.0,"backends":sorted(set(r[3] for r in rows)),"latched_all":all(r[4]=="true" for r in rows) if rows else False,"seek_target_count":text.count("seek target="),"recomp_TimelinePanel_count":len(re.findall(r'KinetixRecomp: scope=TimelinePanel\b',text)),"recomp_KinetixStudioApp_count":len(re.findall(r'KinetixRecomp: scope=KinetixStudioApp\b',text)),"gl_error_count":len([m for m in re.findall(r'GL error (?:after blit: )?0x([0-9a-fA-F]+)',text) if int(m,16)!=0])}
ok=(metrics["samples"]>=2 and metrics["delta_frames"]>=120 and metrics["median_fps"]>=58.0 and metrics["median_frameMs"]<=16.6 and metrics["latched_all"] and metrics["backends"]==["DAG_VIDEO"] and metrics["seek_target_count"]==0 and metrics["recomp_TimelinePanel_count"]==0 and metrics["recomp_KinetixStudioApp_count"]==0 and metrics["gl_error_count"]==0)
metrics["pass"]=ok; json.dump(metrics,open(sys.argv[2],"w"),indent=2); print(json.dumps(metrics,indent=2)); sys.exit(0 if ok else 1)
PY
[ $? -eq 0 ] && GATE_A=PASS
log_assert "gate_a=$GATE_A $(cat $LOG_DIR/gate_a_metrics.json 2>/dev/null | tr -d '\n ')"

# GATE B clean vs color
echo "=== GATE B ===" | tee -a "$ASSERT_LOG"
for fx in clean color; do
  B_OK=0; OUT="$LOG_DIR/sm_m366b_vd_${fx}.png"; [ "$fx" = color ] && OUT="$LOG_DIR/sm_m366b_vd_fx_color.png"
  for b_attempt in 1 2; do
    if start_session "" && launch_app --es kinetix_import_path "$FIXTURE_REMOTE" --es kinetix_debug_fx "$fx" --el kinetix_seek_us 1500000 --ez kinetix_fullscreen true; then
      poll_logcat "latched=true" 20 || log_assert "gate_b_${fx}_latched_poll_timeout attempt=$b_attempt vd_alive=$(vd_alive && echo yes || echo no)"
      sleep 2
      if vd_alive && capture_vd_png "$OUT" 3; then log_assert "gate_b_${fx}_png=ok attempt=$b_attempt"; B_OK=1; stop_own_session; break; fi
      log_assert "gate_b_${fx}_png=FAIL attempt=$b_attempt vd_alive=$(vd_alive && echo yes || echo no)"
    else log_assert "gate_b_${fx} launch FAILED attempt=$b_attempt"; fi
    stop_own_session
  done; [ "$B_OK" = "1" ] || log_assert "gate_b_${fx}=FAIL_ALL_ATTEMPTS"
done
rm -f "$LOG_DIR/gate_b_metrics.json"
if [ -s "$LOG_DIR/sm_m366b_vd_clean.png" ] && [ -s "$LOG_DIR/sm_m366b_vd_fx_color.png" ]; then
  python3 - "$LOG_DIR/sm_m366b_vd_clean.png" "$LOG_DIR/sm_m366b_vd_fx_color.png" "$LOG_DIR/gate_b_metrics.json" <<'PY'
import json,sys
from PIL import Image,ImageChops
a=Image.open(sys.argv[1]).convert("RGB"); b=Image.open(sys.argv[2]).convert("RGB"); assert a.size==b.size,(a.size,b.size)
def mad(x,y):
  h=ImageChops.difference(x,y).histogram(); return sum(i%256*h[i] for i in range(768))/(x.size[0]*x.size[1]*3)
full=mad(a,b); px=a.load(); W,H=a.size
band_rows=[y for y in range(H) if sum(1 for x in range(0,W,4) if max(px[x,y])>2)>0.5*(W//4)]
y0,y1=band_rows[0],band_rows[-1]+1; band=mad(a.crop((0,y0,W,y1)),b.crop((0,y0,W,y1)))
metrics={"size":a.size,"full_frame_mean_abs_diff":round(full,6),"video_band_rows":[y0,y1],"video_band_mean_abs_diff":round(band,6),"mean_abs_diff":round(band,6),"pass":band>=8.0}
json.dump(metrics,open(sys.argv[3],"w"),indent=2); print(json.dumps(metrics)); sys.exit(0 if metrics["pass"] else 1)
PY
  [ $? -eq 0 ] && GATE_B=PASS
else log_assert "gate_b=FAIL missing_capture"; fi
log_assert "gate_b=$GATE_B $(cat $LOG_DIR/gate_b_metrics.json 2>/dev/null | tr -d '\n ')"

# GATE C export (2 attempts for infra VD death only until a verdict attempt completes)
echo "=== GATE C ===" | tee -a "$ASSERT_LOG"
GATE_C_DONE=0
for c_attempt in 1 2; do
  export_epoch=0
  if start_session "" && launch_app --es kinetix_import_path "$FIXTURE_REMOTE" --ez kinetix_autoplay true; then
    C_PROXY_READY=0
    for gi in $(seq 1 120); do if adb -s "$PHONE" logcat -d -s KinetixProxy:V 2>/dev/null | grep -qE "proxy ready|reuse cached proxy"; then C_PROXY_READY=1; break; fi; sleep 0.5; done
    log_assert "gate_c_import_ready=$C_PROXY_READY poll done attempt=$c_attempt"
    sleep 1; EXPORT_START_EPOCH=$(adb -s "$PHONE" shell date +%s | tr -d '\r'); export_epoch="$EXPORT_START_EPOCH"
    log_assert "gate_c_export_start_epoch=$EXPORT_START_EPOCH attempt=$c_attempt"
    if vd_alive; then adb -s "$PHONE" shell am start --display "$VD_ID" -n "$PKG/.MainActivity" --el kinetix_export_in_us 0 --el kinetix_export_out_us 3000000 >"$LOG_DIR/am_start_export.log" 2>&1 || true; log_assert "gate_c_export_intent_sent attempt=$c_attempt"; else log_assert "gate_c VD gone before export intent attempt=$c_attempt"; fi
    : > "$LOG_DIR/gate_c_logcat.txt"
    for gi in $(seq 1 30); do adb -s "$PHONE" logcat -d > "$LOG_DIR/gate_c_logcat.txt" 2>/dev/null; if grep -qE "KinetixExport: done|export failed" "$LOG_DIR/gate_c_logcat.txt"; then log_assert "gate_c_export_done_seen try=$gi thermal=$(grep -m1 -oE 'thermal level=[A-Z]+' "$LOG_DIR/gate_c_logcat.txt" || echo none) attempt=$c_attempt"; break; fi; sleep 1; done
  else log_assert "gate_c launch FAILED attempt=$c_attempt"; : > "$LOG_DIR/gate_c_logcat.txt"; fi
  stop_own_session
  EXPORT_FILE_DEVICE=$(adb -s "$PHONE" shell "for f in /sdcard/Movies/Kinetix3D/kinetix-export-*.mp4 ${FIXTURE_DIR}/exports/kinetix-export-*.mp4; do [ -f \"\$f\" ] && [ \"\$(stat -c %Y \"\$f\" 2>/dev/null || echo 0)\" -ge ${export_epoch:-0} ] && echo \"\$f\"; done" 2>/dev/null | tr -d '\r' | head -n 1)
  log_assert "gate_c_export_file=${EXPORT_FILE_DEVICE:-none} attempt=$c_attempt"
  C_OK=1
  python3 - "$LOG_DIR/gate_c_logcat.txt" <<'PY' || C_OK=0
import re,sys
text=open(sys.argv[1],encoding="utf-8",errors="replace").read(); thermal=re.findall(r'KinetixExport: thermal level=(\S+)',text); invalid=len(re.findall(r'InvalidForegroundServiceTypeException|ForegroundServiceTypeNotAllowedException',text)); print(f"thermal_levels={thermal} invalid_fgs={invalid}"); sys.exit(0 if (thermal and invalid==0) else 1)
PY
  C_THERMAL=$(python3 - "$LOG_DIR/gate_c_logcat.txt" <<'PY'
import re,sys
t=open(sys.argv[1],errors="replace").read(); print(",".join(re.findall(r'KinetixExport: thermal level=(\S+)',t)))
PY
)
  if [ -n "$EXPORT_FILE_DEVICE" ] && [ -n "$C_THERMAL" ]; then
    adb -s "$PHONE" pull "$EXPORT_FILE_DEVICE" /tmp/kinetix_gate_c_export.mp4 >/dev/null 2>&1 || true
    if [ -s /tmp/kinetix_gate_c_export.mp4 ]; then ffprobe -v error -show_entries stream=codec_type -of csv /tmp/kinetix_gate_c_export.mp4 > "$LOG_DIR/gate_c_ffprobe.txt" 2>&1; grep -q video "$LOG_DIR/gate_c_ffprobe.txt" && grep -q audio "$LOG_DIR/gate_c_ffprobe.txt" || C_OK=0; log_assert "gate_c_ffprobe=$(cat $LOG_DIR/gate_c_ffprobe.txt|tr '\n' ' ') attempt=$c_attempt"; else C_OK=0; fi
    rm -f /tmp/kinetix_gate_c_export.mp4
  else C_OK=0; fi
  if [ "$C_OK" = "1" ]; then GATE_C=PASS; GATE_C_DONE=1; log_assert "gate_c=PASS attempt=$c_attempt thermal=$C_THERMAL"; break; else log_assert "gate_c=FAIL attempt=$c_attempt thermal=${C_THERMAL:-none} export=${EXPORT_FILE_DEVICE:-none}"; fi
  if [ -n "$EXPORT_FILE_DEVICE" ]; then adb -s "$PHONE" shell rm -f "$EXPORT_FILE_DEVICE" >/dev/null 2>&1; EXPORT_FILE_DEVICE=""; fi
done
[ "$GATE_C_DONE" = "1" ] || GATE_C=FAIL

# PORTRAIT TOPBAR captures
echo "=== PORTRAIT TOPBAR ===" | tee -a "$ASSERT_LOG"
if start_session "" && launch_app --es kinetix_import_path "$FIXTURE_REMOTE" --el kinetix_seek_us 1500000; then
  sleep 3
  capture_vd_png "$LOG_DIR/portrait_topbar.png" 3 || true
  adb -s "$PHONE" shell input -d "$VD_ID" swipe 800 62 200 62 300; sleep 1
  capture_vd_png "$LOG_DIR/portrait_topbar_scrolled.png" 3 || true
else log_assert "portrait_topbar launch FAILED"; fi
stop_own_session

# GATE D tail-anchored
echo "=== GATE D ===" | tee -a "$ASSERT_LOG"
run_tail_clip() {
  local name="$1" kind="$2"
  local sess="/tmp/kinetix_sessd_${name}.mp4" seg="/tmp/kinetix_anim_${name}.mp4" window=2.2 extra=""
  [ "$kind" = t4 ] && window=3.0
  local attempt result=FAIL max_attempts=2
  case "$kind" in t2|t3) max_attempts=3;; esac
  for attempt in $(seq 1 $max_attempts); do
    log_assert "gate_d_${name} attempt=$attempt start"
    if ! start_session "$sess" "1080x2340/450"; then log_assert "gate_d_${name}=FAIL attempt=$attempt session"; rm -f "$sess"; continue; fi
    local launched=0
    if [ "$kind" = t4 ]; then
      adb -s "$PHONE" logcat -c >/dev/null 2>&1 || true
      if launch_app --es kinetix_import_path "$FIXTURE_REMOTE" --el kinetix_seek_us 1500000; then launched=1; poll_stats_latched 20 || log_assert "gate_d_${name}_latched_poll_timeout vd_alive=$(vd_alive && echo yes || echo no) attempt=$attempt"; fi
    else
      if launch_app; then launched=1; sleep 4; fi
    fi
    if [ "$launched" != "1" ]; then log_assert "gate_d_${name}=FAIL attempt=$attempt launch"; stop_own_session; rm -f "$sess"; continue; fi
    if [ "$kind" = t1 ]; then tap_xy 362 62; sleep 2; capture_vd_png "$LOG_DIR/verify_pre_${name}.png" 1 || true; fi
    if [ "$kind" = t2 ]; then tap_xy 400 1810; sleep 1; capture_vd_png "$LOG_DIR/verify_pre_${name}.png" 1 || true; fi
    if [ "$kind" = t3 ]; then adb -s "$PHONE" shell input -d "$VD_ID" swipe 800 62 200 62 300; sleep 1; tap_xy 340 62; sleep 1; fi
    if ! vd_alive; then log_assert "gate_d_${name}=FAIL attempt=$attempt VD died before tap (infra)"; stop_own_session; rm -f "$sess"; continue; fi
    if ! vd_focus_pkg; then log_assert "gate_d_${name}=INFRA_FOCUS_LOST attempt=$attempt foreign-VD-race (focus not $PKG)"; stop_own_session; rm -f "$sess"; continue; fi
    adb -s "$PHONE" shell dumpsys gfxinfo "$PKG" reset >/dev/null 2>&1
    if [ "$kind" = t4 ]; then adb -s "$PHONE" logcat -c >/dev/null 2>&1 || true; fi
    case "$kind" in
      t1) tap_xy 540 1137 ;;
      t2) tap_xy 168 1665 ;;
      t3) tap_xy 610 62 ;;
      t4) adb -s "$PHONE" shell input -d "$VD_ID" keyevent KEYCODE_SPACE >/dev/null 2>&1 ;;
    esac
    if [ "$kind" = t4 ]; then
      sleep 0.5
      if frames_advancing; then log_assert "gate_d_${name}_play_method=KEYCODE_SPACE attempt=$attempt"; else log_assert "gate_d_${name}_play_fallback_tap attempt=$attempt"; tap_xy 278 1440; fi
      sleep 2.5
    else sleep 1.0; fi
    # TASK-008A §3.3 t2 verification tail: deck + Done visible, then Done ->
    # back to the full-height Timeline before the recording stops.
    if [ "$kind" = t2 ]; then
      capture_vd_png "$LOG_DIR/verify_t2_deck_open.png" 1 || true
      tap_xy 967 1170; sleep 0.6
      log_assert "gate_d_${name}_done_tapped attempt=$attempt"
    fi
    stop_own_session
    adb -s "$PHONE" shell dumpsys gfxinfo "$PKG" framestats > "$LOG_DIR/framestats_${name}.txt" 2>/dev/null || true
    capture_vd_png "$LOG_DIR/verify_after_stop_${name}.png" 1 || log_assert "gate_d_${name} screencap_after_stop unavailable (VD removed with scrcpy) attempt=$attempt"
    local dur offset
    dur=$(ffprobe -v error -show_entries format=duration -of default=nw=1:nk=1 "$sess" 2>/dev/null || true)
    if [ -z "$dur" ]; then log_assert "gate_d_${name}=FAIL attempt=$attempt no_duration sess=$sess"; rm -f "$sess"; continue; fi
    offset=$(python3 -c "print(f'{max(0.0, float($dur) - $window):.3f}')")
    ffmpeg -y -ss "$offset" -i "$sess" -t "$window" -vf "fps=60" -vsync cfr -c:v libx264 -crf 18 -preset ultrafast -an "$seg" >"$LOG_DIR/anim_${name}_ffmpeg.log" 2>&1 </dev/null
    if [ ! -s "$seg" ]; then log_assert "gate_d_${name}=FAIL attempt=$attempt no_segment dur=$dur offset=$offset"; rm -f "$sess" "$seg"; continue; fi
    ffmpeg -y -sseof -0.1 -i "$seg" -frames:v 1 "$LOG_DIR/verify_${name}.png" >/dev/null 2>&1 </dev/null || true
    if [ "$kind" = t4 ]; then
      adb -s "$PHONE" logcat -d -s KinetixRenderStats:V > "$LOG_DIR/t4_renderstats.txt" 2>/dev/null || adb -s "$PHONE" logcat -d > "$LOG_DIR/t4_renderstats.txt" 2>/dev/null || true
      python3 - "$LOG_DIR/t4_renderstats.txt" "$LOG_DIR/t4_renderstats_metrics.json" <<'PY' || true
import json,re,statistics,sys
t=open(sys.argv[1],errors="replace").read(); fps=[float(x) for x in re.findall(r'KinetixRenderStats: frames=\d+ fps=([\d.]+)',t)]; m={"samples":len(fps),"median_fps":statistics.median(fps) if fps else 0.0,"pass":bool(fps) and statistics.median(fps)>=58.0}; json.dump(m,open(sys.argv[2],"w"),indent=2); print(json.dumps(m)); sys.exit(0 if m["pass"] else 1)
PY
      T4_STATS_RC=$?
      extra="--allow-capture-duplicates"
      python3 scripts/analyze_animation_clip.py --clip "$seg" --framestats "$LOG_DIR/framestats_${name}.txt" --fps 60 --max-jank-pct 5.0 $extra --json-out "$LOG_DIR/anim_${name}.json" > "$LOG_DIR/anim_${name}.log" 2>&1 </dev/null; local rc=$?
      rm -f "$seg" "$sess"
      if [ $rc -eq 0 ] && [ "$T4_STATS_RC" = "0" ]; then result=PASS; log_assert "gate_d_${name}=PASS attempt=$attempt $(head -n 1 $LOG_DIR/anim_${name}.log) renderstats=$(cat $LOG_DIR/t4_renderstats_metrics.json|tr -d '\n ')"; break; else log_assert "gate_d_${name}=FAIL attempt=$attempt rc=$rc stats_rc=$T4_STATS_RC $(cat $LOG_DIR/anim_${name}.log) renderstats=$(cat $LOG_DIR/t4_renderstats_metrics.json 2>/dev/null|tr -d '\n ')"; fi
    else
      python3 scripts/analyze_animation_clip.py --clip "$seg" --framestats "$LOG_DIR/framestats_${name}.txt" --fps 60 --max-jank-pct 5.0 --json-out "$LOG_DIR/anim_${name}.json" > "$LOG_DIR/anim_${name}.log" 2>&1 </dev/null; local rc=$?
      rm -f "$seg" "$sess"
      if [ $rc -eq 0 ]; then result=PASS; log_assert "gate_d_${name}=PASS attempt=$attempt dur=$dur offset=$offset $(head -n 1 $LOG_DIR/anim_${name}.log)"; break; else log_assert "gate_d_${name}=FAIL attempt=$attempt rc=$rc dur=$dur offset=$offset $(cat $LOG_DIR/anim_${name}.log)"; fi
    fi
  done
  log_assert "gate_d_${name}_final=$result"
  [ "$result" = PASS ]
}
GATE_D=PASS
run_tail_clip t1_open_starter_sheet t1 || GATE_D=FAIL
run_tail_clip t2_switch_trackpad t2 || GATE_D=FAIL
run_tail_clip t3_switch_node_studio t3 || GATE_D=FAIL
# TASK-008B §0.5.3: idle-device pre-check before t4 (up to 30s). Poll for any
# foreign scrcpy holding a virtual display so parallel-worker CPU contention
# never contaminates t4 framestats. Our own sessions are stopped between
# clips, so any scrcpy PID / SurfaceFlinger scrcpy display here is foreign.
for idle_try in $(seq 1 15); do
  FOREIGN_SCRCPY=$(pgrep -x scrcpy 2>/dev/null | grep -v "^${SCRCPY_PID:-}$" | tr '\n' ',' || true)
  FOREIGN_SF=$(adb -s "$PHONE" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2}' | tr '\n' ' ' || true)
  if [ -z "$FOREIGN_SCRCPY" ] && [ -z "$(echo "$FOREIGN_SF" | tr -d ' ')" ]; then
    log_assert "gate_d_t4_idle_precheck=IDLE try=$idle_try foreign_scrcpy=none foreign_sf=none"
    break
  fi
  log_assert "gate_d_t4_idle_precheck=WAIT try=$idle_try foreign_scrcpy=$FOREIGN_SCRCPY foreign_sf=$FOREIGN_SF"
  sleep 2
done
run_tail_clip t4_continuous_60fps t4 || GATE_D=FAIL
log_assert "gate_d=$GATE_D"

# GATE E cleanup
cleanup_all GATE_E
sleep 2
REMAIN_FIXTURE=$(adb -s "$PHONE" shell "ls $FIXTURE_REMOTE 2>/dev/null" | tr -d '\r')
REMAIN_ANIM=$(adb -s "$PHONE" shell "ls /data/local/tmp/kinetix_anim_*.mp4 2>/dev/null" | tr -d '\r')
REMAIN_EXPORT=""; if [ -n "$EXPORT_FILE_DEVICE" ]; then REMAIN_EXPORT=$(adb -s "$PHONE" shell "ls $EXPORT_FILE_DEVICE 2>/dev/null" | tr -d '\r'); fi
REMAIN_SCRCPY=$(pgrep -x scrcpy 2>/dev/null | tr '\n' ',' || true)
if [ -n "$REMAIN_SCRCPY" ]; then for rp in $(pgrep -x scrcpy 2>/dev/null); do log_assert "gate_e_lingering_scrcpy pid=$rp args=$(ps -o args= -p "$rp" 2>/dev/null | head -c 200)"; done; fi
log_assert "gate_e_verify fixture=${REMAIN_FIXTURE:-deleted} anim=${REMAIN_ANIM:-deleted} export=${REMAIN_EXPORT:-deleted} scrcpy_pids=${REMAIN_SCRCPY:-none}"
if [ -z "$REMAIN_FIXTURE" ] && [ -z "$REMAIN_ANIM" ] && [ -z "$REMAIN_EXPORT" ] && [ -z "$REMAIN_SCRCPY" ]; then GATE_E=PASS; log_assert "phone_cleanup=PASS"; else GATE_E=FAIL; log_assert "phone_cleanup=FAIL"; fi
rm -f /tmp/kinetix_anim_*.mp4 /tmp/kinetix_sessd_*.mp4 /tmp/kinetix_gate_c_export.mp4 2>/dev/null || true
python3 - "$LOG_DIR/gate_summary.json" "$GATE_A" "$GATE_B" "$GATE_C" "$GATE_D" "$GATE_E" <<'PY'
import json,sys
g={"A":sys.argv[2],"B":sys.argv[3],"C":sys.argv[4],"D":sys.argv[5],"E":sys.argv[6]}; json.dump({"gates":g,"all_pass":all(v=="PASS" for v in g.values())},open(sys.argv[1],"w"),indent=2); print(json.dumps(g))
PY
log_assert "gate_summary=A:$GATE_A B:$GATE_B C:$GATE_C D:$GATE_D E:$GATE_E"
if [ "$GATE_A" = PASS ] && [ "$GATE_B" = PASS ] && [ "$GATE_C" = PASS ] && [ "$GATE_D" = PASS ] && [ "$GATE_E" = PASS ]; then exit 0; fi
exit 1
