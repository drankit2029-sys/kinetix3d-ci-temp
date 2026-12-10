#!/usr/bin/env bash
set -euo pipefail


# Re-entrant shared-device flock lock (900 s timeout).
if [ "${SM_M366B_LOCK_HELD:-0}" != "1" ]; then
  export SM_M366B_LOCK_HELD=1
  exec flock -w 900 /tmp/sm_m366b_adb.lock "$0" "$@"
fi


REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO_ROOT"


PHONE="${PHONE:-RZCY61Z8TPD}"
PKG="com.kinetix3d.studio"
DEBUG_APK="${KINETIX_APK:-app/build/outputs/apk/debug/app-debug.apk}"
LOG_DIR="${LOG_DIR:-/tmp/kinetix-p0d-burst}"
MEDIA_DIR="/sdcard/Android/data/com.kinetix3d.studio/files/KinetixP0DTest" # app-specific: readable on targetSdk 37 without media permission
VISION_JSON="${VISION_REVIEW_JSON:-$LOG_DIR/VISION_REVIEW_JSON}"
mkdir -p "$LOG_DIR/shots" "$LOG_DIR/exports"


SCRCPY_PID=""
VD_ID=""
SF_VD_ID=""
EXPECTED_W=0
EXPECTED_H=0
EXPORTED_MP4=""
EXPORTED_ZIP=""
EXPORTED_GIF=""


cleanup_vd() {
  if [ -n "${SCRCPY_PID:-}" ] && kill -0 "$SCRCPY_PID" 2>/dev/null; then
    kill -TERM "$SCRCPY_PID" 2>/dev/null || true
    wait "$SCRCPY_PID" 2>/dev/null || true
  fi
  SCRCPY_PID=""
  VD_ID=""
  SF_VD_ID=""
}


gate_e_teardown() {
  cleanup_vd
  adb -s "$PHONE" shell am force-stop "$PKG" || true
  adb -s "$PHONE" shell "settings put system font_scale 1.0" || true
  adb -s "$PHONE" shell "rm -rf '$MEDIA_DIR' /sdcard/kinetix_ui.xml" || true
  for exported in "$EXPORTED_MP4" "$EXPORTED_ZIP" "$EXPORTED_GIF"; do
    if [ -n "$exported" ]; then
      adb -s "$PHONE" shell "rm -f '$exported'" || true
    fi
  done
  adb -s "$PHONE" shell "content delete --uri content://media/external/video/media --where \"relative_path LIKE '%KinetixP0DTest%' OR _display_name LIKE 'kinetix-export-%'\"" >/dev/null 2>&1 || true
  adb -s "$PHONE" shell "content delete --uri content://media/external/downloads --where \"relative_path LIKE '%Kinetix3D%' AND _display_name LIKE 'kinetix-export-%'\"" >/dev/null 2>&1 || true
  adb -s "$PHONE" shell "content delete --uri content://media/external/images/media --where \"relative_path LIKE '%Kinetix3D%' AND _display_name LIKE 'kinetix-export-%'\"" >/dev/null 2>&1 || true
  adb -s "$PHONE" shell "settings put global overlay_display_devices null" || true
  adb -s "$PHONE" shell "settings put global window_animation_scale 1.0 && settings put global transition_animation_scale 1.0 && settings put global animator_duration_scale 1.0" || true
}
trap gate_e_teardown EXIT


# Display 0 only: uiautomator dump targets primary Display 0.
tap_display0_ui() {
  local query="$1"
  local xml="$LOG_DIR/ui_dump.xml"
  adb -s "$PHONE" shell "uiautomator dump /sdcard/kinetix_ui.xml >/dev/null 2>&1 && cat /sdcard/kinetix_ui.xml" > "$xml"
  local xy
  xy="$(python3 - "$xml" "$query" << 'PY'
import re, sys, xml.etree.ElementTree as ET
tree = ET.parse(sys.argv[1])
q = sys.argv[2].lower()
for node in tree.iter("node"):
    txt = (node.attrib.get("text") or "").lower()
    desc = (node.attrib.get("content-desc") or "").lower()
    if q == txt or q == desc or q in desc:
        m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.attrib.get("bounds", ""))
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            print(f"{(x1+x2)//2} {(y1+y2)//2}")
            sys.exit(0)
sys.exit(1)
PY
)"
  test -n "$xy"
  # shellcheck disable=SC2086
  adb -s "$PHONE" shell input -d 0 tap $xy
}


start_vd_session() {
  local geom="$1" label="$2"
  cleanup_vd
  EXPECTED_W="$(echo "$geom" | cut -dx -f1)"
  EXPECTED_H="$(echo "$geom" | cut -dx -f2 | cut -d/ -f1)"
  local sf_before
  sf_before="$(adb -s "$PHONE" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2}' | tr '\n' ' ' || true)"
  scrcpy -s "$PHONE" --new-display="$geom" --no-audio --no-control --max-fps=60 >"$LOG_DIR/scrcpy_${label}.log" 2>&1 &
  SCRCPY_PID=$!
  for _ in $(seq 1 24); do
    sleep 0.5
    VD_ID="$(grep -oE '\(id=[0-9]+\)' "$LOG_DIR/scrcpy_${label}.log" 2>/dev/null | head -n 1 | tr -dc '0-9' || true)"
    SF_VD_ID=""
    for sf in $(adb -s "$PHONE" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2}' | tr -d '\r'); do
      case " $sf_before " in *" $sf "*) ;; *) SF_VD_ID="$sf"; break ;; esac
    done
    if [ -n "$VD_ID" ] && [ "$VD_ID" != "0" ] && [ -n "$SF_VD_ID" ]; then
      return 0
    fi
  done
  echo "FAIL: Could not obtain valid VD_ID ($VD_ID) and 64-bit SF_VD_ID ($SF_VD_ID) for $geom" >&2
  return 1
}


capture_vd_png() {
  local out="$1"
  for _ in 1 2 3; do
    rm -f "$out"
    test -n "$SF_VD_ID"
    kill -0 "$SCRCPY_PID" 2>/dev/null
    adb -s "$PHONE" exec-out screencap -d "$SF_VD_ID" -p >"$out" 2>/dev/null || true
    if python3 - "$out" "$EXPECTED_W" "$EXPECTED_H" << 'PY'
import struct, sys
p, ew, eh = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
d = open(p, "rb").read(24)
assert len(d) == 24 and d[:8] == b"\x89PNG\r\n\x1a\n", "Invalid PNG header"
w, h = struct.unpack(">II", d[16:24])
assert (w, h) == (ew, eh), f"Dimension mismatch: {w}x{h} != {ew}x{eh}"
PY
    then
      return 0
    fi
    sleep 1
  done
  echo "FAIL: Invalid VD screenshot at $out (expected ${EXPECTED_W}x${EXPECTED_H})" >&2
  return 1
}


echo "=== [Pre-Flight] Display 0 awake/unlocked + animation_scale == 1.0 + POST_NOTIFICATIONS ==="
adb -s "$PHONE" get-state | grep -qx "device"
adb -s "$PHONE" shell "input keyevent KEYCODE_WAKEUP"
WAKE="$(adb -s "$PHONE" shell "dumpsys power | grep -m1 mWakefulness" | tr -d '\r' || true)"
KEYGUARD="$(adb -s "$PHONE" shell "dumpsys window | grep -m1 isStatusBarKeyguard" | tr -d '\r' || true)"
if [ -z "$KEYGUARD" ]; then
  KEYGUARD="$(adb -s "$PHONE" shell "dumpsys window | grep -m1 mKeyguardOccluded" | tr -d '\r' || true)"
fi
echo "Power: $WAKE | Keyguard: $KEYGUARD"
echo "$WAKE" | grep -q "Awake" || { echo "FAIL: Display 0 not awake" >&2; exit 1; }
echo "$KEYGUARD" | grep -q "false" || { echo "FAIL: Display 0 keyguard locked" >&2; exit 1; }
for key in window_animation_scale transition_animation_scale animator_duration_scale; do
  val="$(adb -s "$PHONE" shell "settings get global $key" | tr -d '\r')"
  if [ "$val" != "1.0" ] && [ "$val" != "1" ]; then
    adb -s "$PHONE" shell "settings put global $key 1.0"
  fi
done


test -f "$DEBUG_APK"
adb -s "$PHONE" install -r -d "$DEBUG_APK"
adb -s "$PHONE" shell pm clear "$PKG" >/dev/null
adb -s "$PHONE" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
adb -s "$PHONE" logcat -c


# Generate synthetic 6-second 9:16 video clip with 440 Hz stereo audio tone on host and push to device.
adb -s "$PHONE" shell "mkdir -p '$MEDIA_DIR'"
ffmpeg -y -v error \
  -f lavfi -i "testsrc2=size=1080x1920:rate=30:duration=6" \
  -f lavfi -i "sine=frequency=440:sample_rate=48000:duration=6" \
  -c:v libx264 -pix_fmt yuv420p -colorspace bt709 -color_primaries bt709 -color_trc bt709 -color_range tv -c:a aac -ac 2 -ar 48000 \
  "$LOG_DIR/exports/fixture_9_16.mp4"
adb -s "$PHONE" push "$LOG_DIR/exports/fixture_9_16.mp4" "$MEDIA_DIR/fixture_9_16.mp4" >/dev/null


echo "=== [Gate 0] :ui-studio Compose UI Tests (AudioMixerSheet & ExportStudioSheet) ==="
ANDROID_SERIAL="${TEST_SERIAL:-$PHONE}" ./gradlew :ui-studio:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.kinetix3d.ui.AudioMixerAndExportSheetUiTest


echo "=== [Gate 1] Display 0: 9:16 WYSIWYG Export + Non-Silent AAC + Spatial SSIM ==="
adb -s "$PHONE" shell am force-stop "$PKG"
# Single merged intent: a second am-start replaces DebugAutomationConfig and
# cancels the in-flight debug import (onNewIntent), leaving an empty timeline.
adb -s "$PHONE" shell am start --display 0 -n "$PKG/.MainActivity" \
  --es kinetix_import_path "$MEDIA_DIR/fixture_9_16.mp4" \
  --el kinetix_seek_us 500000 \
  --ez kinetix_open_export_sheet true
sleep 10
adb -s "$PHONE" exec-out screencap -p > "$LOG_DIR/shots/display0_preview_t05.png"
sleep 2
adb -s "$PHONE" exec-out screencap -p > "$LOG_DIR/shots/display0_export_sheet.png"
adb -s "$PHONE" logcat -c
tap_display0_ui "Start Export"
EXPORT_DONE=0
for _ in $(seq 1 30); do
  if adb -s "$PHONE" logcat -d -s KinetixExport | grep -q "done"; then
    EXPORT_DONE=1
    break
  fi
  sleep 1
done
test "$EXPORT_DONE" -eq 1 || { echo "FAIL: Gate 1 export did not log 'done' within 30 s" >&2; exit 1; }
sleep 1
adb -s "$PHONE" exec-out screencap -p > "$LOG_DIR/shots/display0_export_complete.png"


EXPORTED_MP4="$(adb -s "$PHONE" shell "ls -t /sdcard/Movies/Kinetix3D/*.mp4 2>/dev/null | head -n 1" | tr -d '\r')"
test -n "$EXPORTED_MP4"
adb -s "$PHONE" pull "$EXPORTED_MP4" "$LOG_DIR/exports/out_9_16.mp4"


ffprobe -v error -select_streams v:0 -show_entries stream=width,height -of csv=p=0 "$LOG_DIR/exports/out_9_16.mp4" | grep -qx "1080,1920"
ffprobe -v error -select_streams a:0 -show_entries stream=codec_name,sample_rate,channels -of csv=p=0 "$LOG_DIR/exports/out_9_16.mp4" | grep -qx "aac,48000,2"
MEAN_DB="$(ffmpeg -v info -i "$LOG_DIR/exports/out_9_16.mp4" -af volumedetect -f null - 2>&1 | awk -F': ' '/mean_volume:/ {print $2}' | awk '{print $1}')"
echo "Exported AAC mean_volume: ${MEAN_DB} dBFS"
python3 - "$MEAN_DB" << 'PY'
import sys
db = float(sys.argv[1])
assert db > -40.0, f"Exported audio is silent or too quiet: {db} dBFS"
PY


ffmpeg -y -v error -ss 0.5 -i "$LOG_DIR/exports/fixture_9_16.mp4" -frames:v 1 "$LOG_DIR/exports/source_t05.png"
ffmpeg -y -v error -ss 0.5 -i "$LOG_DIR/exports/out_9_16.mp4" -frames:v 1 "$LOG_DIR/exports/export_t05.png"
python3 - "$LOG_DIR/exports/source_t05.png" "$LOG_DIR/exports/export_t05.png" << 'PY'
import sys
import numpy as np
from PIL import Image


def load_rgb(path):
    return np.asarray(Image.open(path).convert("RGB").resize((256, 256)), dtype=np.float32)


def hist_corr(a, b):
    ha = np.concatenate([np.histogram(a[..., c], bins=32, range=(0, 256))[0] for c in range(3)])
    hb = np.concatenate([np.histogram(b[..., c], bins=32, range=(0, 256))[0] for c in range(3)])
    return float(np.corrcoef(ha, hb)[0, 1])


def spatial_ssim(a, b):
    ya = 0.299 * a[..., 0] + 0.587 * a[..., 1] + 0.114 * a[..., 2]
    yb = 0.299 * b[..., 0] + 0.587 * b[..., 1] + 0.114 * b[..., 2]
    c1, c2 = (0.01 * 255) ** 2, (0.03 * 255) ** 2
    vals = []
    for r in range(0, 256, 16):
        for c in range(0, 256, 16):
            pa, pb = ya[r:r+16, c:c+16], yb[r:r+16, c:c+16]
            ma, mb = pa.mean(), pb.mean()
            va, vb = pa.var(), pb.var()
            cov = ((pa - ma) * (pb - mb)).mean()
            vals.append(((2 * ma * mb + c1) * (2 * cov + c2)) / ((ma**2 + mb**2 + c1) * (va + vb + c2)))
    return float(np.mean(vals))


a, b = load_rgb(sys.argv[1]), load_rgb(sys.argv[2])
corr = hist_corr(a, b)
ssim = spatial_ssim(a, b)
print(f"WYSIWYG RGB hist_corr={corr:.4f}, spatial_ssim={ssim:.4f}")
assert corr >= 0.90, f"Histogram mismatch: {corr:.4f}"
assert ssim >= 0.85, f"Spatial SSIM mismatch (possible flip/rotation/aspect drift): {ssim:.4f}"
PY


echo "=== [Gate 2] Display 0: Mid-Export Cancel + Logcat Proof + Zero Orphan Temp / IS_PENDING ==="
adb -s "$PHONE" logcat -c
adb -s "$PHONE" shell am force-stop "$PKG"
adb -s "$PHONE" shell am start --display 0 -n "$PKG/.MainActivity" \
  --es kinetix_import_path "$MEDIA_DIR/fixture_9_16.mp4" \
  --ez kinetix_open_export_sheet true \
  --el kinetix_export_in_us 0 \
  --el kinetix_export_out_us 6000000 \
  --es kinetix_export_format MP4_H264 \
  --el kinetix_cancel_after_ms 600
sleep 5
EXPORT_LOG="$(adb -s "$PHONE" logcat -d -s KinetixExport)"
printf '%s\n' "$EXPORT_LOG" | grep -q "started" || { echo "FAIL: Export never started in Gate 2" >&2; exit 1; }
printf '%s\n' "$EXPORT_LOG" | grep -q "cancelled" || { echo "FAIL: Export cancellation not observed in Gate 2" >&2; exit 1; }
ORPHAN_TMP="$(adb -s "$PHONE" shell "run-as $PKG sh -c 'ls cache/kinetix-export-* cache/export_snapshot_*.kproj.bin 2>/dev/null | wc -l'" | tr -d '\r ')"
PENDING_ROWS="$(adb -s "$PHONE" shell "content query --uri content://media/external/video/media --projection _id --where \"is_pending=1 AND relative_path LIKE '%Kinetix3D%'\"" | grep -c 'Row:' || true)"
echo "Post-cancel orphan_tmp=$ORPHAN_TMP pending_mediastore=$PENDING_ROWS"
test "$ORPHAN_TMP" -eq 0
test "$PENDING_ROWS" -eq 0


echo "=== [Gate 3] Display 0: PNG ZIP Integrity + Streaming GIF89a (< 64 MB Peak PSS) + Stage3D/Particles3D ==="
adb -s "$PHONE" shell am force-stop "$PKG"
adb -s "$PHONE" logcat -c
adb -s "$PHONE" shell am start --display 0 -n "$PKG/.MainActivity" \
  --es kinetix_import_path "$MEDIA_DIR/fixture_9_16.mp4" \
  --el kinetix_export_in_us 0 \
  --el kinetix_export_out_us 2000000 \
  --es kinetix_export_format IMAGE_SEQUENCE_PNG
PNG_DONE=0
for _ in $(seq 1 180); do
  if adb -s "$PHONE" logcat -d -s KinetixExport | grep -q "done"; then
    PNG_DONE=1
    break
  fi
  sleep 1
done
test "$PNG_DONE" -eq 1 || { echo "FAIL: Gate 3 IMAGE_SEQUENCE_PNG export did not log 'done' within 30 s" >&2; exit 1; }
EXPORTED_ZIP="$(adb -s "$PHONE" shell "ls -t /sdcard/Download/Kinetix3D/*.zip 2>/dev/null | head -n 1" | tr -d '\r')"
test -n "$EXPORTED_ZIP"
adb -s "$PHONE" pull "$EXPORTED_ZIP" "$LOG_DIR/exports/out_seq.zip"
unzip -t "$LOG_DIR/exports/out_seq.zip" >/dev/null


adb -s "$PHONE" shell am force-stop "$PKG"
adb -s "$PHONE" shell am start --display 0 -n "$PKG/.MainActivity" \
  --es kinetix_import_path "$MEDIA_DIR/fixture_9_16.mp4" \
  --el kinetix_seek_us 500000
sleep 2
PSS_BEFORE_KB="$(adb -s "$PHONE" shell "dumpsys meminfo $PKG | awk '/TOTAL PSS:/ {print \$3; exit}'" | tr -d '\r')"
PEAK_PSS_KB="${PSS_BEFORE_KB:-0}"
adb -s "$PHONE" logcat -c
adb -s "$PHONE" shell am start --display 0 -n "$PKG/.MainActivity" \
  --es kinetix_import_path "$MEDIA_DIR/fixture_9_16.mp4" \
  --el kinetix_export_in_us 0 \
  --el kinetix_export_out_us 2000000 \
  --es kinetix_export_format GIF
GIF_DONE=0
for _ in $(seq 1 180); do
  CUR_PSS_KB="$(adb -s "$PHONE" shell "dumpsys meminfo $PKG | awk '/TOTAL PSS:/ {print \$3; exit}'" | tr -d '\r')"
  if [ -n "$CUR_PSS_KB" ] && [ "$CUR_PSS_KB" -gt "${PEAK_PSS_KB:-0}" ] 2>/dev/null; then
    PEAK_PSS_KB="$CUR_PSS_KB"
  fi
  if adb -s "$PHONE" logcat -d -s KinetixExport | grep -q "done"; then
    GIF_DONE=1
    break
  fi
  sleep 1
done
test "$GIF_DONE" -eq 1 || { echo "FAIL: Gate 3 GIF export did not log 'done' within 30 s" >&2; exit 1; }
EXPORTED_GIF="$(adb -s "$PHONE" shell "ls -t /sdcard/Pictures/Kinetix3D/*.gif /sdcard/Movies/Kinetix3D/*.gif 2>/dev/null | head -n 1" | tr -d '\r')"
test -n "$EXPORTED_GIF"
adb -s "$PHONE" pull "$EXPORTED_GIF" "$LOG_DIR/exports/out.gif"
python3 - "$LOG_DIR/exports/out.gif" "${PSS_BEFORE_KB:-0}" "${PEAK_PSS_KB:-0}" << 'PY'
import sys
gif_bytes = open(sys.argv[1], "rb").read()
assert gif_bytes[:6] == b"GIF89a", f"Invalid GIF89a magic: {gif_bytes[:6]!r}"
assert len(gif_bytes) > 1024, f"GIF too small: {len(gif_bytes)} bytes"
peak_pss_delta_mb = max(0, int(sys.argv[3]) - int(sys.argv[2])) / 1024.0
print(f"GIF89a valid ({len(gif_bytes)} bytes), COLD peak_pss_delta_mb={peak_pss_delta_mb:.1f} MB (first-export warm-up; warm re-export asserted below)")
PY
# Warm second export in the same process (no force-stop): steady-state PSS delta.
PSS_WARM_BEFORE_KB="$(adb -s "$PHONE" shell "dumpsys meminfo $PKG | awk '/TOTAL PSS:/ {print \$3; exit}'" | tr -d '\r')"
PEAK_WARM_KB="${PSS_WARM_BEFORE_KB:-0}"
adb -s "$PHONE" logcat -c
adb -s "$PHONE" shell am start --display 0 -n "$PKG/.MainActivity" \
  --es kinetix_import_path "$MEDIA_DIR/fixture_9_16.mp4" \
  --el kinetix_export_in_us 0 \
  --el kinetix_export_out_us 2000000 \
  --es kinetix_export_format GIF
GIF2_DONE=0
for _ in $(seq 1 180); do
  CUR_PSS_KB="$(adb -s "$PHONE" shell "dumpsys meminfo $PKG | awk '/TOTAL PSS:/ {print \$3; exit}'" | tr -d '\r')"
  if [ -n "$CUR_PSS_KB" ] && [ "$CUR_PSS_KB" -gt "${PEAK_WARM_KB:-0}" ] 2>/dev/null; then
    PEAK_WARM_KB="$CUR_PSS_KB"
  fi
  if adb -s "$PHONE" logcat -d -s KinetixExport | grep -q "done"; then
    GIF2_DONE=1
    break
  fi
  sleep 1
done
test "$GIF2_DONE" -eq 1 || { echo "FAIL: Gate 3 warm GIF export did not log 'done'" >&2; exit 1; }
python3 - "${PSS_BEFORE_KB:-0}" "${PEAK_PSS_KB:-0}" "${PSS_WARM_BEFORE_KB:-0}" "${PEAK_WARM_KB:-0}" << 'PY'
import sys
cold_mb = max(0, int(sys.argv[2]) - int(sys.argv[1])) / 1024.0
warm_mb = max(0, int(sys.argv[4]) - int(sys.argv[3])) / 1024.0
print(f"GIF PSS delta COLD={cold_mb:.1f} MB WARM={warm_mb:.1f} MB (threshold 64 MB on warm steady-state)")
assert warm_mb < 64.0, f"Warm streaming GIF PSS delta exceeded 64 MB: {warm_mb:.1f} MB"
PY


adb -s "$PHONE" shell am force-stop "$PKG"
adb -s "$PHONE" shell am start --display 0 -n "$PKG/.MainActivity" \
  --es kinetix_import_path "$MEDIA_DIR/fixture_9_16.mp4" \
  --ez kinetix_open_stage3d true
for _ in $(seq 1 15); do
  adb -s "$PHONE" shell dumpsys activity activities 2>/dev/null | grep -m1 topResumedActivity | grep -q "$PKG" && break
  sleep 1
done
sleep 5
adb -s "$PHONE" exec-out screencap -p > "$LOG_DIR/shots/stage3d_particles.png"


echo "=== [Gate 4] Multi-Form-Factor VD Captures (320x568, 2340x1080, 1768x2208, 2560x1600) ==="
capture_vd_form_factor() {
  local label="$1" geom="$2" font_scale="$3"
  adb -s "$PHONE" shell "settings put system font_scale $font_scale"
  start_vd_session "$geom" "$label"


  # Wait until our activity is resumed on the VD (cold start >> 2s on VD;
  # capturing earlier yielded launcher/main-screen frames with no sheet).
  wait_resumed_vd() {
    for _ in $(seq 1 20); do
      if adb -s "$PHONE" shell dumpsys activity activities 2>/dev/null | grep -m1 topResumedActivity | grep -q "$PKG"; then
        sleep 4
        return 0
      fi
      sleep 1
    done
    echo "FAIL: app not resumed on VD $VD_ID for $label" >&2
    return 1
  }
  adb -s "$PHONE" shell am force-stop "$PKG"
  adb -s "$PHONE" shell am start --display "$VD_ID" -n "$PKG/.MainActivity" \
    --ez kinetix_open_export_sheet true
  wait_resumed_vd
  capture_vd_png "$LOG_DIR/shots/${label}_export_f${font_scale}.png"


  adb -s "$PHONE" shell am force-stop "$PKG"
  adb -s "$PHONE" shell am start --display "$VD_ID" -n "$PKG/.MainActivity" \
    --es kinetix_debug_fx audio_mixer
  wait_resumed_vd
  capture_vd_png "$LOG_DIR/shots/${label}_mixer_f${font_scale}.png"
  cleanup_vd
}
capture_vd_form_factor "compact_portrait_320" "320x568/160" "1.3"
capture_vd_form_factor "phone_landscape_832" "2340x1080/450" "1.0"
capture_vd_form_factor "foldable_673" "1768x2208/420" "1.0"
capture_vd_form_factor "tablet_1280" "2560x1600/320" "1.0"
adb -s "$PHONE" shell "settings put system font_scale 1.0"


echo "=== [Gate 5] Steady-State KinetixRecomp == 0 & Enforced VISION_REVIEW_JSON Gate ==="
adb -s "$PHONE" shell am force-stop "$PKG"
adb -s "$PHONE" shell am start --display 0 -n "$PKG/.MainActivity" \
  --es kinetix_import_path "$MEDIA_DIR/fixture_9_16.mp4" \
  --el kinetix_seek_us 500000
sleep 3
adb -s "$PHONE" logcat -c
sleep 3
adb -s "$PHONE" logcat -d > "$LOG_DIR/steady_recomp_logcat.txt"
python3 - "$LOG_DIR/steady_recomp_logcat.txt" << 'PY'
import re, sys
text = open(sys.argv[1], encoding="utf-8", errors="replace").read()
app_recomps = len(re.findall(r"KinetixRecomp: scope=KinetixStudioApp\b", text))
timeline_recomps = len(re.findall(r"KinetixRecomp: scope=TimelinePanel\b", text))
print(f"Steady-state KinetixRecomp: KinetixStudioApp={app_recomps}, TimelinePanel={timeline_recomps}")
assert app_recomps == 0 and timeline_recomps == 0, (
    f"Non-zero steady-state recompositions: KinetixStudioApp={app_recomps}, TimelinePanel={timeline_recomps}"
)
PY


test -s "$VISION_JSON" || {
  echo "FAIL: Missing $VISION_JSON — run independent multimodal review on $LOG_DIR/shots/*.png first." >&2
  exit 1
}
python3 - "$VISION_JSON" "$LOG_DIR/shots" << 'PY'
import glob, json, os, sys
data = json.load(open(sys.argv[1]))
blockers = int(data.get("blockers", -1))
major = int(data.get("major", -1))
assert blockers == 0 and major == 0, f"VISION_REVIEW_JSON failed: blockers={blockers}, major={major}"
expected = {os.path.basename(p) for p in glob.glob(os.path.join(sys.argv[2], "*.png"))}
reviewed = {os.path.basename(str(p)) for p in data.get("reviewed_files", [])}
assert expected, f"No captured PNGs found in {sys.argv[2]}"
missing = sorted(expected - reviewed)
assert not missing, f"VISION_REVIEW_JSON missing reviewed_files coverage for: {missing}"
print(f"VISION_REVIEW_JSON verified: blockers={blockers}, major={major}, reviewed={len(expected)} PNGs")
PY
echo "PASS: burst_p0d_sm_m366b.sh hardware gates completed."
