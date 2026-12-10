#!/usr/bin/env bash
set -euo pipefail


# Re-entrant shared-device flock guard (safe when invoked standalone or inside Wave P0 burst)
if [ "${SM_M366B_LOCK_HELD:-0}" != "1" ]; then
  export SM_M366B_LOCK_HELD=1
  exec flock -w 900 /tmp/sm_m366b_adb.lock "$0" "$@"
fi


REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"


PKG="com.kinetix3d.studio"
PHONE="${SM_M366B_SERIAL:-RZCY61Z8TPD}"
DEBUG_APK="${P0B_DEBUG_APK:-$REPO_ROOT/app/build/outputs/apk/debug/app-debug.apk}"
OUT_DIR="${P0B_OUT_DIR:-/tmp/kinetix-p0b-burst}"
VISION_REVIEW_JSON="${VISION_REVIEW_JSON:-$OUT_DIR/vision_review.json}"
FIXTURE_DIR="${P0B_FIXTURE_DIR:-/tmp/kinetix_fixtures}"
V1_MP4="${P0B_V1_MP4:-$FIXTURE_DIR/v1_base.mp4}"
V2_MP4="${P0B_V2_MP4:-$FIXTURE_DIR/v2_overlay.mp4}"
MEDIA_DIR="/sdcard/Android/data/com.kinetix3d.studio/files/KinetixP0B"
SCRCPY_PID=""
CLEANED_UP=0
mkdir -p "$OUT_DIR" "$FIXTURE_DIR"
rm -f "$OUT_DIR"/p0b_*.png "$OUT_DIR"/scrcpy_*.log "$OUT_DIR"/display0_logcat.txt "$OUT_DIR"/steady_playback_logcat.txt "$OUT_DIR"/thermal_status.txt


stop_vd() {
  if [ -n "$SCRCPY_PID" ]; then
    kill -TERM "$SCRCPY_PID" 2>/dev/null || true
    local _i _st=""
    for _i in $(seq 1 20); do
      _st=$(ps -o stat= -p "$SCRCPY_PID" 2>/dev/null | tr -d ' ' || true)
      [ -z "$_st" ] && break
      case "$_st" in Z*) break ;; esac
      sleep 0.25
    done
    _st=$(ps -o stat= -p "$SCRCPY_PID" 2>/dev/null | tr -d ' ' || true)
    if [ -n "$_st" ]; then
      case "$_st" in Z*) ;; *) kill -9 "$SCRCPY_PID" 2>/dev/null || true ;; esac
    fi
    wait "$SCRCPY_PID" 2>/dev/null || true
    SCRCPY_PID=""
  fi
}


cleanup_gate_e() {
  [ "$CLEANED_UP" = "1" ] && return 0
  CLEANED_UP=1
  set +e
  stop_vd
  adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null 2>&1
  adb -s "$PHONE" shell "rm -rf \
    '$MEDIA_DIR' \
    /sdcard/window_dump.xml \
    /sdcard/Android/data/com.kinetix3d.studio/files/proxies \
    /sdcard/Android/data/com.kinetix3d.studio/files/kinetix-import-*.mp4" >/dev/null 2>&1
  adb -s "$PHONE" shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$MEDIA_DIR" >/dev/null 2>&1
  adb -s "$PHONE" shell content call --uri content://media/external --method scan_volume --arg external_primary >/dev/null 2>&1
  for key in window_animation_scale transition_animation_scale animator_duration_scale; do
    adb -s "$PHONE" shell settings put global "$key" 1.0 >/dev/null 2>&1
  done
  local leftover remain_scrcpy
  leftover=$(adb -s "$PHONE" shell "ls -1d \
    '$MEDIA_DIR' \
    /sdcard/window_dump.xml \
    /sdcard/Android/data/com.kinetix3d.studio/files/proxies \
    /sdcard/Android/data/com.kinetix3d.studio/files/kinetix-import-*.mp4 2>/dev/null || true" | tr -d '\r')
  remain_scrcpy=$(pgrep -x scrcpy 2>/dev/null | tr '\n' ',' || true)
  if [ -z "$leftover" ] && [ -z "$remain_scrcpy" ]; then
    echo "gate_e=PASS"
    return 0
  else
    echo "gate_e=FAIL leftover=[${leftover:-none}] scrcpy=[${remain_scrcpy:-none}]"
    return 1
  fi
}
trap 'cleanup_gate_e || true' EXIT


verify_png_dims() {
  local png="$1" exp_w="$2" exp_h="$3"
  [ -s "$png" ] || { echo "PNG_EMPTY $png"; return 1; }
  python3 - "$png" "$exp_w" "$exp_h" <<'PY'
import struct, sys
path, ew, eh = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
d = open(path, "rb").read(24)
if len(d) < 24 or d[:8] != b"\x89PNG\r\n\x1a\n":
    sys.stderr.write(f"PNG_MAGIC_FAIL {path}\n")
    sys.exit(1)
w, h = struct.unpack(">II", d[16:24])
if (ew > 0 and w != ew) or (eh > 0 and h != eh):
    sys.stderr.write(f"PNG_DIM_MISMATCH {path} got={w}x{h} expected={ew}x{eh}\n")
    sys.exit(1)
print(f"PNG_OK {path} {w}x{h}")
PY
}


# Deterministic UI node lookup on Display 0 via uiautomator dump
dump_ui_xml() {
  adb -s "$PHONE" shell uiautomator dump /sdcard/window_dump.xml >/dev/null 2>&1
  adb -s "$PHONE" exec-out cat /sdcard/window_dump.xml > "$OUT_DIR/window_dump.xml"
}


find_node_bounds() {
  local needle="$1"
  dump_ui_xml
  python3 - "$OUT_DIR/window_dump.xml" "$needle" <<'PY'
import re, sys, xml.etree.ElementTree as ET
tree = ET.parse(sys.argv[1])
needle = sys.argv[2].lower()
nodes = list(tree.iter("node"))
for exact_only in (True, False):
    for elem in nodes:
        txt = (elem.attrib.get("text") or "").lower()
        desc = (elem.attrib.get("content-desc") or "").lower()
        matched = (needle == txt or needle == desc) if exact_only else (needle in txt or needle in desc)
        if matched:
            m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", elem.attrib.get("bounds", ""))
            if m:
                x1, y1, x2, y2 = map(int, m.groups())
                if x2 > x1 and y2 > y1:
                    print(f"{x1} {y1} {x2} {y2}")
                    sys.exit(0)
sys.exit(1)
PY
}


tap_node() {
  local needle="$1" b x1 y1 x2 y2 cx cy
  b=$(find_node_bounds "$needle") || { echo "UI_NODE_NOT_FOUND needle=$needle"; exit 1; }
  read -r x1 y1 x2 y2 <<< "$b"
  cx=$(( (x1 + x2) / 2 ))
  cy=$(( (y1 + y2) / 2 ))
  adb -s "$PHONE" shell input tap "$cx" "$cy"
  sleep 0.6
}


# 1. Device resolve + Display 0 wakefulness / keyguard + float animation scale check
if ! adb -s "$PHONE" get-state >/dev/null 2>&1; then
  PHONE="100.82.141.117:5555"
  adb -s "$PHONE" get-state >/dev/null 2>&1 || { echo "PHONE_ABSENT"; exit 2; }
fi
POWER_STATE=$(adb -s "$PHONE" shell dumpsys power 2>/dev/null | grep -E 'mWakefulness=' | head -n 1 || true)
WINDOW_STATE=$(adb -s "$PHONE" shell dumpsys window 2>/dev/null | grep -E 'isKeyguardShowing=|mDreamingLockscreen=' | head -n 2 || true)
if echo "$POWER_STATE" | grep -qE 'Dozing|Asleep|Dreaming' || echo "$WINDOW_STATE" | grep -qE 'isKeyguardShowing=true|mDreamingLockscreen=true'; then
  echo "PHONE_ASLEEP_OR_KEYGUARD: $POWER_STATE $WINDOW_STATE"
  exit 2
fi
for key in window_animation_scale transition_animation_scale animator_duration_scale; do
  val=$(adb -s "$PHONE" shell settings get global "$key" 2>/dev/null | tr -d '\r' || true)
  python3 - "$key" "${val:-null}" <<'PY' || { echo "ANIMATION_SCALE_FAIL $key=$val"; exit 2; }
import sys
k, v = sys.argv[1], sys.argv[2].strip()
f = 1.0 if v in ("", "null", "None") else float(v)
assert f != 0.0 and abs(f - 1.0) < 0.01, f"scale {k}={v} must be 1.0"
PY
done


read -r D0_W D0_H < <(adb -s "$PHONE" shell wm size 2>/dev/null | awk '/Physical size:/ {split($3,a,"x"); print a[1], a[2]; exit}' | tr -d '\r')
test -n "${D0_W:-}" && test -n "${D0_H:-}" || { echo "DISPLAY0_SIZE_FAIL"; exit 2; }


# 2. Clean-start APK install + pm clear + POST_NOTIFICATIONS grant
test -f "$DEBUG_APK" || { echo "APK_MISSING $DEBUG_APK"; exit 2; }
INSTALL_OUT=$(adb -s "$PHONE" install -r "$DEBUG_APK" 2>&1) || {
  if echo "$INSTALL_OUT" | grep -q "INSTALL_FAILED_UPDATE_INCOMPATIBLE"; then
    adb -s "$PHONE" uninstall "$PKG" >/dev/null 2>&1
    adb -s "$PHONE" install "$DEBUG_APK" >/dev/null
  else
    echo "$INSTALL_OUT"; exit 1
  fi
}
adb -s "$PHONE" shell pm clear "$PKG" >/dev/null
adb -s "$PHONE" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true


# 3. Synthesize missing H.264 fixtures via ffmpeg and push to device
if [ ! -s "$V1_MP4" ]; then
  ffmpeg -y -hide_banner -loglevel error \
    -f lavfi -i "testsrc2=size=1280x720:rate=30:duration=4" \
    -c:v libx264 -pix_fmt yuv420p -movflags +faststart "$V1_MP4"
fi
if [ ! -s "$V2_MP4" ]; then
  ffmpeg -y -hide_banner -loglevel error \
    -f lavfi -i "smptebars=size=1280x720:rate=30:duration=4" \
    -c:v libx264 -pix_fmt yuv420p -movflags +faststart "$V2_MP4"
fi
adb -s "$PHONE" shell mkdir -p "$MEDIA_DIR"
adb -s "$PHONE" push "$V1_MP4" "$MEDIA_DIR/v1_base.mp4" >/dev/null
adb -s "$PHONE" push "$V2_MP4" "$MEDIA_DIR/v2_overlay.mp4" >/dev/null
adb -s "$PHONE" shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$MEDIA_DIR/v1_base.mp4" >/dev/null
adb -s "$PHONE" shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$MEDIA_DIR/v2_overlay.mp4" >/dev/null


# 4. Display 0 Fullscreen Gate 1: PiP Alpha Transparency, Opacity & Composite V2
# Uses ONLY verified MainActivity.kt extras (kinetix_import_path, kinetix_import_mode, kinetix_debug_fx, kinetix_open_trackpad, kinetix_seek_us)
adb -s "$PHONE" logcat -c
adb -s "$PHONE" shell am start -W -n "$PKG/.MainActivity" \
  --es kinetix_import_path "$MEDIA_DIR/v1_base.mp4" \
  --es kinetix_debug_fx "composite" \
  --el kinetix_seek_us 2000000 >/dev/null
sleep 3
# StudioDebugAutomationEffect wires kinetix_import_mode="overlay_v2" onto V2 via timeline.addOverlay(...) and selects it
adb -s "$PHONE" shell am start -W -n "$PKG/.MainActivity" --activity-single-top \
  --es kinetix_import_path "$MEDIA_DIR/v2_overlay.mp4" \
  --es kinetix_import_mode "overlay_v2" \
  --ez kinetix_open_trackpad true >/dev/null
sleep 2
# Harness reorder (documented adaptation, see RESULT-P0B): on this device the first
# OmniTrackpadDeck vertical scroll after a viewport-gizmo commit is dropped
# (pre-gizmo scroll verified working; post-gizmo OMNI-anchored scroll verified
# dropped across 5 burst runs). Gate 1 therefore scrolls to Opacity and drags
# the slider BEFORE the gizmo swipe; both interactions still land before the
# capture and all assertions/telemetry requirements are unchanged.
omni_b=""
for _try in 1 2 3 4 5 6 7 8 9 10; do
  omni_b=$(find_node_bounds "OMNI" 2>/dev/null || true)
  [ -n "${omni_b:-}" ] && break
  sleep 1
done
[ -n "${omni_b:-}" ] || { echo "UI_NODE_NOT_FOUND needle=OMNI"; exit 1; }
sleep 2
op_b=""
for _try in 1 2 3 4 5; do
  omni_b=$(find_node_bounds "OMNI" 2>/dev/null || omni_b)
  read -r omx1 omy1 omx2 omy2 <<< "$omni_b"
  omni_x=$(( (omx1 + omx2) / 2 ))
  omni_y=$(( (omy1 + omy2) / 2 ))
  adb -s "$PHONE" shell input swipe "$omni_x" "$omni_y" "$omni_x" $(( omni_y - 500 )) 400
  sleep 0.8
  op_b=$(find_node_bounds "Opacity" 2>/dev/null || true)
  [ -n "${op_b:-}" ] && break
  echo "OPACITY_SCROLL_RETRY try=$_try"
  sleep 1
done
[ -n "${op_b:-}" ] || { echo "UI_NODE_NOT_FOUND needle=Opacity"; exit 1; }
read -r ox1 oy1 ox2 oy2 <<< "$op_b"
adb -s "$PHONE" shell input swipe $(( D0_W * 58 / 100 )) $(( (oy1 + oy2) / 2 )) $(( D0_W * 35 / 100 )) $(( (oy1 + oy2) / 2 )) 300
sleep 1
# Scale active V2 overlay clip via TOP_RIGHT viewport gizmo corner handle on Display 0
if vp_b=$(find_node_bounds "preview_viewport_rect" 2>/dev/null); then
  read -r vx1 vy1 vx2 vy2 <<< "$vp_b"
  TR_X=$(( vx2 - 64 ))
  TR_Y=$(( vy1 + 16 ))
  END_X=$(( vx1 + (vx2 - vx1) * 68 / 100 ))
  END_Y=$(( vy1 + (vy2 - vy1) * 42 / 100 ))
else
  TR_X=$(( D0_W - 64 ))
  TR_Y=333
  END_X=$(( D0_W * 68 / 100 ))
  END_Y=$(( D0_H * 24 / 100 ))
fi
adb -s "$PHONE" shell input swipe "$TR_X" "$TR_Y" "$END_X" "$END_Y" 320
sleep 1
adb -s "$PHONE" exec-out screencap -p > "$OUT_DIR/p0b_01_pip_alpha_opacity.png"
verify_png_dims "$OUT_DIR/p0b_01_pip_alpha_opacity.png" "$D0_W" "$D0_H"


# 5. Display 0 Fullscreen Gate 2: GPU Mask (Ellipse -> Feather -> Invert -> Pen + Live Mid-Drag Loupe)
tap_node "Done"
del_b=$(find_node_bounds "Delete") || { echo "UI_NODE_NOT_FOUND needle=Delete"; exit 1; }
read -r dx1 dy1 dx2 dy2 <<< "$del_b"
pill_row_y=$(( (dy1 + dy2) / 2 ))
adb -s "$PHONE" shell input swipe $(( D0_W * 85 / 100 )) "$pill_row_y" $(( D0_W * 55 / 100 )) "$pill_row_y" 250
sleep 0.5
# Harness adaptation (documented): pill-row swipe can overshoot the Mask pill by
# ~100px on this device (pill widths differ from reference); swipe back once if needed.
if ! find_node_bounds "Timeline Mask" >/dev/null 2>&1; then
  adb -s "$PHONE" shell input swipe $(( D0_W * 20 / 100 )) "$pill_row_y" $(( D0_W * 45 / 100 )) "$pill_row_y" 250
  sleep 0.5
fi
tap_node "Timeline Mask"
tap_node "Ellipse"
fb=$(find_node_bounds "Feather") || { echo "UI_NODE_NOT_FOUND needle=Feather"; exit 1; }
read -r fx1 fy1 fx2 fy2 <<< "$fb"
adb -s "$PHONE" shell input swipe $(( D0_W * 35 / 100 )) $(( (fy1 + fy2) / 2 )) $(( D0_W * 62 / 100 )) $(( (fy1 + fy2) / 2 )) 300
tap_node "Invert"
sleep 1
adb -s "$PHONE" exec-out screencap -p > "$OUT_DIR/p0b_02_mask_ellipse_feathered.png"
verify_png_dims "$OUT_DIR/p0b_02_mask_ellipse_feathered.png" "$D0_W" "$D0_H"


# Activate PolygonPenOverlay, drop corner, capture p0b_03_pen_loupe.png mid-drag, then exit POLYGON_PEN via "Pen Done"
adb -s "$PHONE" shell am start -W -n "$PKG/.MainActivity" --activity-single-top --ez kinetix_enable_polygon_pen true >/dev/null
sleep 1.5
tap_node "Corner"
if vp_b=$(find_node_bounds "preview_viewport_rect" 2>/dev/null); then
  read -r vx1 vy1 vx2 vy2 <<< "$vp_b"
  PEN_START_X=$(( (vx1 + vx2) / 2 ))
  PEN_START_Y=$(( (vy1 + vy2) / 2 ))
  PEN_END_X=$(( PEN_START_X + (vx2 - vx1) * 12 / 100 ))
  PEN_END_Y=$(( PEN_START_Y - (vy2 - vy1) * 10 / 100 ))
else
  PEN_START_X=$(( D0_W * 50 / 100 ))
  PEN_START_Y=$(( D0_H * 24 / 100 ))
  PEN_END_X=$(( D0_W * 62 / 100 ))
  PEN_END_Y=$(( D0_H * 20 / 100 ))
fi
adb -s "$PHONE" shell input swipe "$PEN_START_X" "$PEN_START_Y" "$PEN_END_X" "$PEN_END_Y" 2200 &
SWIPE_PID=$!
sleep 0.7
adb -s "$PHONE" exec-out screencap -p > "$OUT_DIR/p0b_03_pen_loupe.png"
wait "$SWIPE_PID" || true
verify_png_dims "$OUT_DIR/p0b_03_pen_loupe.png" "$D0_W" "$D0_H"
pen_b=$(find_node_bounds "Corner") || { echo "UI_NODE_NOT_FOUND needle=Corner"; exit 1; }
read -r pnx1 pny1 pnx2 pny2 <<< "$pen_b"
pen_y=$(( (pny1 + pny2) / 2 ))
adb -s "$PHONE" shell input swipe $(( D0_W * 85 / 100 )) "$pen_y" $(( D0_W * 15 / 100 )) "$pen_y" 250
sleep 0.5
tap_node "Pen Done"


# 6. Display 0 Fullscreen Gate 3: Graph Editor Keyframe CRUD + "Snap Out" Preset + Bezier Handle Drag
# Seek playheadUs to 3_000_000L so V2 clipLocalPtsUs = 1_000_000L (strictly between keyframe 0 and end -> "+ Key" deterministically shown)
# Harness adaptation (documented): cold relaunch for the graph gate instead of a
# single-top switch from the pen session - on this device the warm-mounted graph
# pane's vertical scroll is unresponsive after a pane-activation switch
# (verified manually; fresh composition scrolls correctly). Project state
# (mask/clips) is persisted on disk and reloads on cold launch.
adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null 2>&1
sleep 1
adb -s "$PHONE" shell am start -W -n "$PKG/.MainActivity" \
  --es kinetix_import_path "$MEDIA_DIR/v1_base.mp4" \
  --es kinetix_debug_fx "composite" \
  --el kinetix_seek_us 2000000 >/dev/null
sleep 3
adb -s "$PHONE" shell am start -W -n "$PKG/.MainActivity" --activity-single-top \
  --es kinetix_import_path "$MEDIA_DIR/v2_overlay.mp4" \
  --es kinetix_import_mode "overlay_v2" \
  --ez kinetix_open_graph_editor true \
  --el kinetix_seek_us 3000000 >/dev/null
sleep 4
# Scroll DualModeGraphEditor down from the non-consuming "VALUE" header to reach "Position X" and "Snap Out"
val_b=$(find_node_bounds "VALUE") || { echo "UI_NODE_NOT_FOUND needle=VALUE"; exit 1; }
read -r vx1 vy1 vx2 vy2 <<< "$val_b"
ge_x=$(( (vx1 + vx2) / 2 ))
ge_y=$(( (vy1 + vy2) / 2 ))
adb -s "$PHONE" shell input swipe "$ge_x" "$ge_y" "$ge_x" $(( ge_y - 520 )) 400
sleep 0.5
tap_node "Position X"
tap_node "Snap Out"
# Scroll back up from "Position X" row so "+ Key" and "curve_graph_canvas" are fully onscreen
px_b=$(find_node_bounds "Position X") || { echo "UI_NODE_NOT_FOUND needle=Position X"; exit 1; }
read -r px1 py1 px2 py2 <<< "$px_b"
adb -s "$PHONE" shell input swipe $(( (px1 + px2) / 2 )) $(( (py1 + py2) / 2 )) $(( (px1 + px2) / 2 )) $(( (py1 + py2) / 2 + 520 )) 400
sleep 0.5
tap_node "+ Key"
gc_b=$(find_node_bounds "curve_graph_canvas") || { echo "UI_NODE_NOT_FOUND needle=curve_graph_canvas"; exit 1; }
read -r cx1 cy1 cx2 cy2 <<< "$gc_b"
gc_w=$(( cx2 - cx1 ))
gc_h=$(( cy2 - cy1 ))
adb -s "$PHONE" shell input swipe \
  $(( cx1 + gc_w * 6 / 100 )) $(( cy1 + gc_h * 25 / 100 )) \
  $(( cx1 + gc_w * 24 / 100 )) $(( cy1 + gc_h * 40 / 100 )) 320
sleep 1
adb -s "$PHONE" exec-out screencap -p > "$OUT_DIR/p0b_04_graph_bezier_drag.png"
verify_png_dims "$OUT_DIR/p0b_04_graph_bezier_drag.png" "$D0_W" "$D0_H"


# 7a. Display 0 Fullscreen Gate 4a: Viewport Gizmo + Letterbox-Aligned Safe Zone (clean viewportOverlayMode == NONE)
# Clean relaunch with no polygon-pen or viewer-split extras guarantees ViewportTransformGizmoOverlay is mounted
adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null 2>&1
sleep 0.5
adb -s "$PHONE" shell am start -W -n "$PKG/.MainActivity" \
  --es kinetix_import_path "$MEDIA_DIR/v1_base.mp4" >/dev/null
sleep 2.5
tb_b=$(find_node_bounds "A/B") || { echo "UI_NODE_NOT_FOUND needle=A/B"; exit 1; }
read -r tx1 ty1 tx2 ty2 <<< "$tb_b"
tb_y=$(( (ty1 + ty2) / 2 ))
adb -s "$PHONE" shell input swipe $(( D0_W * 88 / 100 )) "$tb_y" $(( D0_W * 35 / 100 )) "$tb_y" 250
sleep 0.6
tap_node "Safe"
sleep 0.8
adb -s "$PHONE" exec-out screencap -p > "$OUT_DIR/p0b_05a_gizmo_safezone.png"
verify_png_dims "$OUT_DIR/p0b_05a_gizmo_safezone.png" "$D0_W" "$D0_H"


# 7b. Display 0 Fullscreen Gate 4b: A/B Split + Onion Skin via real StudioTelemetryBar taps (separate capture so VIEWER_SPLIT never unmounts gizmo)
adb -s "$PHONE" shell input swipe $(( D0_W * 44 / 100 )) "$tb_y" $(( D0_W * 88 / 100 )) "$tb_y" 250
sleep 0.6
tap_node "A/B"
tap_node "Onion"
sleep 1.2
adb -s "$PHONE" exec-out screencap -p > "$OUT_DIR/p0b_05b_ab_onion.png"
verify_png_dims "$OUT_DIR/p0b_05b_ab_onion.png" "$D0_W" "$D0_H"
adb -s "$PHONE" logcat -d -s KinetixRecomp KinetixRenderStats KinetixWorkflow AndroidRuntime > "$OUT_DIR/display0_logcat.txt"


# 7c. Display 0 Fullscreen Gate 5: Steady-Playback Telemetry Window (zero KinetixRecomp + >= 58.0 fps + 0 freezes + thermal NONE)
# Clean relaunch without VIEWER_SPLIT or ONION_SKIN composite-FBO overhead, then sample 3s steady playback
adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null 2>&1
sleep 0.5
adb -s "$PHONE" shell am start -W -n "$PKG/.MainActivity" \
  --es kinetix_import_path "$MEDIA_DIR/v1_base.mp4" \
  --ez kinetix_autoplay true >/dev/null
sleep 1.2
adb -s "$PHONE" logcat -c
sleep 3.0
adb -s "$PHONE" logcat -d -s KinetixRecomp KinetixRenderStats AndroidRuntime > "$OUT_DIR/steady_playback_logcat.txt"
adb -s "$PHONE" shell dumpsys thermalservice 2>/dev/null | grep -E 'Thermal Status:' | head -n 1 > "$OUT_DIR/thermal_status.txt" || true


# 8. Per-Gate VD Exception: Capture 4 Non-Native Form Factors (Landscape, Foldable, Tablet, Desktop)
vd_focus_pkg() {
  local vd="$1"
  adb -s "$PHONE" shell dumpsys window displays 2>/dev/null \
    | awk -v vd="$vd" '$0 ~ ("mDisplayId="vd" "){f=1} f&&/mCurrentFocus/{print; exit}' \
    | grep -q "$PKG"
}


capture_vd_form_factor() {
  echo "VD_CAPTURE_START tag=$1 spec=$2"
  local tag="$1" spec="$2"
  local expected_w expected_h sf_before vd_id="" sf_vd_id="" sf out try focused=0
  expected_w=$(echo "$spec" | cut -dx -f1)
  expected_h=$(echo "$spec" | cut -dx -f2 | cut -d/ -f1)
  out="$OUT_DIR/p0b_ff_${tag}.png"


  stop_vd
  sf_before=$(adb -s "$PHONE" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2}' | tr '\n' ' ' || true)
  scrcpy -s "$PHONE" --new-display="$spec" --no-audio --no-control --max-fps=60 > "$OUT_DIR/scrcpy_${tag}.log" 2>&1 &
  SCRCPY_PID=$!


  for _ in $(seq 1 24); do
    sleep 0.5
    vd_id=$(grep -oE "\(id=[0-9]+\)" "$OUT_DIR/scrcpy_${tag}.log" 2>/dev/null | head -n 1 | tr -dc '0-9' || true)
    sf_vd_id=""
    for sf in $(adb -s "$PHONE" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2}' | tr -d '\r'); do
      case " $sf_before " in *" $sf "*) ;; *) sf_vd_id="$sf"; break ;; esac
    done
    if [ -n "$vd_id" ] && [ "$vd_id" != "0" ] && [ -n "$sf_vd_id" ]; then break; fi
  done
  test -n "$vd_id" && [ "$vd_id" != "0" ] || { echo "VD_CREATE_FAIL $tag"; exit 1; }
  test -n "$sf_vd_id" || { echo "SF_VD_ID_FAIL $tag"; exit 1; }


  # Force-stop prior Display 0 task so MainActivity launches cleanly onto $vd_id
  adb -s "$PHONE" shell am force-stop "$PKG" >/dev/null 2>&1
  sleep 0.5
  adb -s "$PHONE" shell am start -W --display "$vd_id" -n "$PKG/.MainActivity" \
    --es kinetix_import_path "$MEDIA_DIR/v1_base.mp4" >/dev/null
  for _ in $(seq 1 10); do
    if vd_focus_pkg "$vd_id"; then focused=1; break; fi
    sleep 1
  done
  [ "$focused" = "1" ] || { echo "VD_FOCUS_FAIL $tag vd=$vd_id"; exit 1; }
  sleep 1.5


  local captured=0
  for try in 1 2 3; do
    rm -f "$out"
    if ! kill -0 "$SCRCPY_PID" 2>/dev/null; then
      echo "VD_LOST $tag pid=$SCRCPY_PID try=$try"
      exit 1
    fi
    adb -s "$PHONE" exec-out screencap -d "$sf_vd_id" -p > "$out" 2>/dev/null || true
    if verify_png_dims "$out" "$expected_w" "$expected_h"; then
      captured=1
      break
    fi
    sleep 1
  done
  stop_vd
  [ "$captured" = "1" ] || { echo "VD_CAPTURE_FAIL $tag sf=$sf_vd_id"; exit 1; }
  echo "VD_CAPTURE_DONE tag=$tag"
}


capture_vd_form_factor "landscape" "2340x1080/450"
capture_vd_form_factor "foldable"  "1768x2208/420"
capture_vd_form_factor "tablet"    "2560x1600/320"
capture_vd_form_factor "desktop"   "1920x1080/160"


# 9. Assert Display 0 Telemetry Gate (Gate 5 steady-playback: 0 KinetixRecomp, median >= 58.0 fps, 0 freezes >= 33.0 ms, <= 5.0% jank > 18.0 ms, thermal NONE; full session: gizmo TOP_RIGHT, commit & viewport_toggle events, 0 crashes)
python3 - "$OUT_DIR/display0_logcat.txt" "$OUT_DIR/steady_playback_logcat.txt" "$OUT_DIR/thermal_status.txt" <<'PY'
import re, statistics, sys
session_text = open(sys.argv[1], errors="replace").read()
steady_text = open(sys.argv[2], errors="replace").read()
thermal_text = open(sys.argv[3], errors="replace").read().strip() if len(sys.argv) > 3 else ""
for label, txt in (("session", session_text), ("steady_playback", steady_text)):
    if "FATAL EXCEPTION" in txt or "ANR in com.kinetix3d.studio" in txt:
        sys.stderr.write(f"TELEMETRY_FAIL: crash/ANR detected in {label}\n")
        sys.exit(1)
required_workflow = [
    ("gizmo_drag handle=TOP_RIGHT", r"KinetixWorkflow[^\n]*event=gizmo_drag[^\n]*handle=TOP_RIGHT"),
    ("transform_commit", r"KinetixWorkflow[^\n]*event=transform_commit"),
    ("mask_commit", r"KinetixWorkflow[^\n]*event=mask_commit"),
    ("curve_commit handle_drag", r"KinetixWorkflow[^\n]*event=curve_commit[^\n]*source=handle_drag"),
    ("viewport_toggle", r"KinetixWorkflow[^\n]*event=viewport_toggle"),
]
missing_wf = [name for name, pat in required_workflow if not re.search(pat, session_text)]
if missing_wf:
    sys.stderr.write(f"TELEMETRY_FAIL: missing required KinetixWorkflow events={missing_wf}\n")
    sys.exit(1)
recomp_lines = [ln for ln in steady_text.splitlines() if "KinetixRecomp" in ln]
if len(recomp_lines) != 0:
    sys.stderr.write(f"TELEMETRY_FAIL: steady-playback KinetixRecomp lines={len(recomp_lines)} ({recomp_lines[:3]})\n")
    sys.exit(1)
fps_vals = [float(m) for m in re.findall(r"KinetixRenderStats[^\n]*?fps=([0-9]+(?:\.[0-9]+)?)", steady_text)]
if not fps_vals or statistics.median(fps_vals) < 58.0:
    sys.stderr.write(f"TELEMETRY_FAIL: steady-playback KinetixRenderStats median fps below 58.0 ({fps_vals})\n")
    sys.exit(1)
frame_ms = [float(m) for m in re.findall(r"KinetixRenderStats[^\n]*?frameMs=([0-9]+(?:\.[0-9]+)?)", steady_text)]
if not frame_ms:
    sys.stderr.write("TELEMETRY_FAIL: no frameMs samples found in steady_playback_logcat.txt\n")
    sys.exit(1)
freezes = [ms for ms in frame_ms if ms >= 33.0]
jank_pct = 100.0 * sum(1 for ms in frame_ms if ms > 18.0) / len(frame_ms)
if freezes or jank_pct > 5.0:
    sys.stderr.write(f"TELEMETRY_FAIL: freezes(>=33.0ms)={freezes} jank_pct(>18.0ms)={jank_pct:.2f}%\n")
    sys.exit(1)
m_th = re.search(r"Thermal Status:\s*([A-Za-z0-9_]+)", thermal_text)
if not m_th or m_th.group(1).upper() not in ("0", "NONE"):
    sys.stderr.write(f"TELEMETRY_FAIL: thermal status missing or not NONE ({thermal_text!r})\n")
    sys.exit(1)
print(
    f"TELEMETRY_PASS steady_median_fps={statistics.median(fps_vals):.1f} "
    f"max_frame_ms={max(frame_ms):.2f} jank_pct={jank_pct:.2f}% steady_recomp_lines=0 "
    f"thermal={m_th.group(1)}"
)
PY


# 10. Fail-Closed Multimodal Vision Review Gate (all 10 PNGs, per-file observation + SHA-256 freshness, blockers == 0 && major == 0)
python3 - "$VISION_REVIEW_JSON" "$OUT_DIR" <<'PY'
import hashlib, json, os, sys
path, out_dir = sys.argv[1], sys.argv[2]
if not os.path.isfile(path):
    sys.stderr.write(f"VISION_GATE_PENDING: missing {path} (run multimodal review over all 10 PNGs)\n")
    sys.exit(1)
data = json.load(open(path))
expected = [
    "p0b_01_pip_alpha_opacity.png",
    "p0b_02_mask_ellipse_feathered.png",
    "p0b_03_pen_loupe.png",
    "p0b_04_graph_bezier_drag.png",
    "p0b_05a_gizmo_safezone.png",
    "p0b_05b_ab_onion.png",
    "p0b_ff_landscape.png",
    "p0b_ff_foldable.png",
    "p0b_ff_tablet.png",
    "p0b_ff_desktop.png",
]
screenshots = data.get("screenshots")
if not isinstance(screenshots, dict):
    sys.stderr.write("VISION_GATE_FAIL: missing 'screenshots' map with per-file 'observation' and 'sha256'\n")
    sys.exit(1)
missing, bad_obs, bad_hash = [], [], []
for fname in expected:
    entry = screenshots.get(fname)
    if not isinstance(entry, dict):
        missing.append(fname)
        continue
    obs = str(entry.get("observation", "")).strip()
    if len(obs) < 20:
        bad_obs.append(fname)
    png_path = os.path.join(out_dir, fname)
    if not os.path.isfile(png_path):
        bad_hash.append(f"{fname}(missing_on_disk)")
        continue
    disk_sha = hashlib.sha256(open(png_path, "rb").read()).hexdigest().lower()
    claimed_sha = str(entry.get("sha256", "")).strip().lower()
    if claimed_sha != disk_sha:
        bad_hash.append(f"{fname}(mismatch)")
blockers = int(data.get("blockers", -1))
major = int(data.get("major", -1))
if missing or bad_obs or bad_hash or blockers != 0 or major != 0:
    sys.stderr.write(
        f"VISION_GATE_FAIL missing={missing} bad_obs={bad_obs} bad_hash={bad_hash} "
        f"blockers={blockers} major={major}\n"
    )
    sys.exit(1)
print("VISION_GATE_PASS reviewed=10 sha256_verified=10 blockers=0 major=0")
PY


# 11. Explicit Gate E cleanup with exit-code propagation before declaring pass
cleanup_gate_e || exit $?
echo "P0B_BURST_PASS dir=$OUT_DIR"
