#!/usr/bin/env bash
set -euo pipefail


MODE="capture"
for arg in "$@"; do
  case "$arg" in
    --verify-vision) MODE="verify_vision" ;;
    *) echo "FAIL: Unknown argument: $arg" >&2; exit 2 ;;
  esac
done


REPO_ROOT="${REPO_ROOT:-$(cd "$(dirname "$0")/.." && pwd)}"
OUT_DIR="${OUT_DIR:-/tmp/kinetix-task-011a-burst}"
VISION_REVIEW_JSON="${VISION_REVIEW_JSON:-$OUT_DIR/VISION_REVIEW_JSON}"
mkdir -p "$OUT_DIR/screenshots" "$OUT_DIR/metrics"
cd "$REPO_ROOT"


REQUIRED_PNGS=(
  "01_display0_cold_start.png"
  "02_display0_playback_fx.png"
  "03_display0_oss_licenses.png"
  "04_display0_oss_licenses_13x.png"
  "04b_display0_oss_licenses_landscape.png"
  "05_vd_compact_13x_workspace.png"
  "06_vd_landscape_workspace.png"
  "07_vd_foldable_workspace.png"
  "08_vd_tablet_workspace.png"
)


run_vision_gate() {
  echo "=== [Vision Gate] Zero-Hint Multimodal Review Verification ==="
  python3 - "$VISION_REVIEW_JSON" "$OUT_DIR/screenshots" "$OUT_DIR/metrics/vision_summary.json" "${REQUIRED_PNGS[@]}" << 'PY'
import hashlib, json, os, sys


vpath, shots_dir, summary_out = sys.argv[1], sys.argv[2], sys.argv[3]
expected = sys.argv[4:]


if not os.path.isfile(vpath):
    raise SystemExit(
        f"VISION_PENDING: missing {vpath} "
        f"(inspect all {len(expected)} PNGs in {shots_dir} with zero hints, write {vpath}, "
        f"then run: bash scripts/burst_task_011a_sm_m366b.sh --verify-vision)"
    )


data = json.load(open(vpath, encoding="utf-8"))
if not isinstance(data, dict):
    raise SystemExit("VISION_GATE_FAIL: root JSON value must be an object")




def parse_count(val, name, required=True):
    if val is None:
        if required:
            raise SystemExit(f"VISION_GATE_FAIL: missing required severity field '{name}'")
        return 0
    if isinstance(val, bool):
        raise SystemExit(f"VISION_GATE_FAIL: '{name}' must not be a boolean ({val!r})")
    if isinstance(val, int):
        if val < 0:
            raise SystemExit(f"VISION_GATE_FAIL: '{name}' must be >= 0 (got {val})")
        return val
    if isinstance(val, list):
        return len(val)
    raise SystemExit(
        f"VISION_GATE_FAIL: '{name}' must be a non-negative int or list (got {type(val).__name__})"
    )




raw_p0 = data["p0"] if "p0" in data else data.get("blockers")
raw_p1 = data["p1"] if "p1" in data else data.get("major")
raw_p2 = data["p2"] if "p2" in data else data.get("minor", 0)
p0 = parse_count(raw_p0, "p0/blockers", required=True)
p1 = parse_count(raw_p1, "p1/major", required=True)
p2 = parse_count(raw_p2, "p2/minor", required=False)


entries_by_file = {}
if isinstance(data.get("files"), list):
    for item in data["files"]:
        if isinstance(item, dict) and isinstance(item.get("file"), str):
            entries_by_file[os.path.basename(item["file"].strip())] = item
elif isinstance(data.get("screenshots"), dict):
    for fn, item in data["screenshots"].items():
        if isinstance(item, dict):
            entries_by_file[os.path.basename(str(fn).strip())] = item
else:
    raise SystemExit(
        "VISION_GATE_FAIL: missing 'files' list (or 'screenshots' object) with per-file observation + sha256"
    )


missing, bad_obs, bad_hash = [], [], []
for fn in expected:
    entry = entries_by_file.get(fn)
    if not isinstance(entry, dict):
        missing.append(fn)
        continue
    if len(str(entry.get("observation", "")).strip()) < 20:
        bad_obs.append(fn)
    fp = os.path.join(shots_dir, fn)
    if not os.path.isfile(fp) or os.path.getsize(fp) <= 4096:
        bad_hash.append(f"{fn}(missing_or_tiny_on_disk)")
        continue
    disk_sha = hashlib.sha256(open(fp, "rb").read()).hexdigest().lower()
    if str(entry.get("sha256", "")).strip().lower() != disk_sha:
        bad_hash.append(f"{fn}(sha256_mismatch)")


if missing or bad_obs or bad_hash or p0 != 0 or p1 != 0:
    raise SystemExit(
        f"VISION_GATE_FAIL missing={missing} bad_obs={bad_obs} bad_hash={bad_hash} "
        f"p0={p0} p1={p1} p2={p2}"
    )


with open(summary_out, "w", encoding="utf-8") as fh:
    json.dump({"p0": p0, "p1": p1, "p2": p2, "files_verified": len(expected)}, fh, indent=2)
print(f"VISION_GATE_PASS reviewed={len(expected)} sha256_verified={len(expected)} p0={p0} p1={p1} p2={p2}")
PY
}


if [ "$MODE" = "verify_vision" ]; then
  run_vision_gate
  echo "PASS: burst_task_011a_sm_m366b.sh --verify-vision certified all ${#REQUIRED_PNGS[@]} PNGs."
  exit 0
fi


# ---- Pre-Flight Cumulative Static Gate (before acquiring device lock) ----
echo "=== [Pre-Flight] Cumulative Regression & Release Artifact Gate ==="
python3 - "$REPO_ROOT" "$OUT_DIR/metrics/cumulative_invariants.json" << 'PY'
import hashlib, json, re, sys
from pathlib import Path


root = Path(sys.argv[1])
out_json = Path(sys.argv[2])


FORBIDDEN_5 = {
    "core-model/src/main/kotlin/com/kinetix3d/model/ProjectState.kt":
        "2d3136490a5bc2b8a7dfbf5fd34baabd4c4f10872feba4d314ad6c4bd7b70b8a",
    "engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuad.kt":
        "53a9ddf26a99a3c7de655daa4df718711ba281510ffaa69bdda0ffaa5c58457e",
    "engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuadEs3.kt":
        "1b3ce4ed8dcddc49af5dc4b6e57388a490479ec852cf6a6efcf808df0720623d",
    "gradle/libs.versions.toml":
        "46df65a22db6bf30a37430d000157f28da95922af5f5eb16f380c3737def0788",
    "settings.gradle.kts":
        "a2edbdbb9b22084c016fdb62cbc4e085682be8478f7158927a8d6d00ceed9dcc",
}


errors = []
for rel, expected_sha in FORBIDDEN_5.items():
    fp = root / rel
    if not fp.is_file():
        errors.append(f"Missing Forbidden-5 file: {rel}")
        continue
    actual = hashlib.sha256(fp.read_bytes()).hexdigest().lower()
    if actual != expected_sha:
        errors.append(f"Forbidden-5 hash drift on {rel}: actual={actual} expected={expected_sha}")


schema_txt = (root / "core-model/src/main/kotlin/com/kinetix3d/model/KinetixOperatorSchema.kt").read_text(encoding="utf-8")
m_core = re.search(r"val coreV100:\s*List<KinetixOperatorSchema>\s*=\s*listOf\((.*?)\)", schema_txt, re.DOTALL)
core_items = [x.strip() for x in m_core.group(1).split(",") if x.strip()] if m_core else []
if len(core_items) != 14:
    errors.append(f"KinetixOperatorCatalog.coreV100.size={len(core_items)} != 14")


rust_txt = (root / "engine-media/rust/src/lib.rs").read_text(encoding="utf-8")
m_abi = re.search(r"const\s+KINETIX_AUDIO_ABI_VERSION:\s*jint\s*=\s*(\d+)\s*;", rust_txt)
abi_ver = int(m_abi.group(1)) if m_abi else -1
if abi_ver != 4:
    errors.append(f"KINETIX_AUDIO_ABI_VERSION={abi_ver} != 4")


report = {
    "status": "PASS" if not errors else "FAIL",
    "forbidden5_verified": len(FORBIDDEN_5),
    "coreV100_size": len(core_items),
    "kinetix_audio_abi_version": abi_ver,
    "errors": errors,
}
out_json.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
print(json.dumps(report, indent=2))
if errors:
    raise SystemExit(1)
PY
python3 "$REPO_ROOT/scripts/audit_dead_wires.py"
python3 "$REPO_ROOT/scripts/verify_all_shaders_glslang.py" --repo-root "$REPO_ROOT" --json-out "$OUT_DIR/metrics/shaders.json"
python3 "$REPO_ROOT/scripts/verify_release_aab.py" --json-out "$OUT_DIR/metrics/release_aab.json"


# Re-entrant shared-device flock guard (900 s timeout)
if [ "${SM_M366B_LOCK_HELD:-0}" != "1" ]; then
  export SM_M366B_LOCK_HELD=1
  exec flock -w 900 /tmp/sm_m366b_adb.lock "$0" "$@"
fi


PRIMARY_SERIAL="${PRIMARY_SERIAL:-RZCY61Z8TPD}"
TCPIP_FALLBACK="${TCPIP_FALLBACK:-100.82.141.117:5555}"
PKG="com.kinetix3d.studio"
ACTIVITY="${PKG}/.MainActivity"
DEBUG_APK="${KINETIX_DEBUG_APK:-$REPO_ROOT/app/build/outputs/apk/debug/app-debug.apk}"
RELEASE_APK="${KINETIX_RELEASE_APK:-$REPO_ROOT/app/build/outputs/apk/release/app-release.apk}"


PHONE=""
SCRCPY_PID=""
VD_ID=""
SF_VD_ID=""
EXPECTED_W=0
EXPECTED_H=0
FIXTURE_NAME="kinetix_release_fixture.mp4"
FIXTURE_LOCAL="$OUT_DIR/$FIXTURE_NAME"
FIXTURE_REMOTE="/sdcard/Movies/KinetixTest/$FIXTURE_NAME"
EXPORTED_MP4=""
APP_PID=""
ORIG_ACCEL_ROT=""
ORIG_USER_ROT=""
ROTATION_MODIFIED=0
GATE_E_DONE=0


resolve_device() {
  if adb -s "$PRIMARY_SERIAL" get-state >/dev/null 2>&1; then
    PHONE="$PRIMARY_SERIAL"
    return 0
  fi
  adb connect "$TCPIP_FALLBACK" >/dev/null 2>&1 || true
  if adb -s "$TCPIP_FALLBACK" get-state >/dev/null 2>&1; then
    PHONE="$TCPIP_FALLBACK"
    return 0
  fi
  echo "FAIL: Neither USB ($PRIMARY_SERIAL) nor TCP/IP ($TCPIP_FALLBACK) SM-M366B reachable" >&2
  exit 1
}


check_device_awake_unlocked() {
  local phase="${1:-check}"
  local policy="" state=""
  policy="$(adb -s "$PHONE" shell dumpsys window policy 2>/dev/null || true)"
  if printf '%s\n' "$policy" | grep -qE 'mAwake=false|screenState=SCREEN_STATE_OFF'; then
    echo "INFO: Screen dark at ${phase}; sending KEYCODE_WAKEUP only"
    adb -s "$PHONE" shell input keyevent KEYCODE_WAKEUP
    sleep 1
    policy="$(adb -s "$PHONE" shell dumpsys window policy 2>/dev/null || true)"
  fi
  state="$(python3 - "$phase" "$policy" << 'PY'
import re, sys


phase, policy = sys.argv[1], sys.argv[2]
if not policy.strip():
    raise SystemExit(f"DEVICE_LOCK_FAIL({phase}): empty dumpsys window policy output")
if re.search(r"\bmAwake=false\b|\bscreenState=SCREEN_STATE_OFF\b", policy):
    raise SystemExit(f"DEVICE_LOCK_FAIL({phase}): device screen is still dark after KEYCODE_WAKEUP")
if not re.search(r"\bmAwake=true\b|\bscreenState=SCREEN_STATE_ON\b", policy):
    raise SystemExit(f"DEVICE_LOCK_FAIL({phase}): could not confirm awake/screen-on state in dumpsys window policy")


if re.search(r"\b(?:isStatusBarKeyguard|mShowingLockscreen|mDreamingLockscreen|mInputRestricted|isKeyguardLocked|keyguardShowing)=true\b", policy):
    raise SystemExit(f"DEVICE_LOCK_FAIL({phase}): keyguard is locked; aborting immediately")


in_kg = False
for line in policy.splitlines():
    if "KeyguardServiceDelegate" in line or "KeyguardStateMonitor" in line:
        in_kg = True
        continue
    if in_kg:
        if line and not line[0].isspace():
            in_kg = False
            continue
        if re.search(r"\b(?:showing|isShowing|mIsShowing)=true\b", line):
            raise SystemExit(f"DEVICE_LOCK_FAIL({phase}): keyguard delegate reports showing=true; aborting immediately")


print(f"DEVICE_AWAKE_UNLOCKED_PASS({phase})")
PY
)"
  echo "$state"
}


check_thermal_guard() {
  local phase="$1"
  local th_out bat_out
  th_out="$(adb -s "$PHONE" shell dumpsys thermalservice 2>/dev/null || true)"
  bat_out="$(adb -s "$PHONE" shell dumpsys battery 2>/dev/null || true)"
  python3 - "$phase" "$th_out" "$bat_out" << 'PY'
import re, sys
phase, th, bat = sys.argv[1], sys.argv[2], sys.argv[3]
m_th = re.search(r"Thermal Status:\s*([A-Za-z0-9_]+)", th)
if not m_th:
    raise SystemExit(f"THERMAL_GUARD_FAIL({phase}): missing Thermal Status")
status = m_th.group(1).upper()
if status not in ("0", "1", "NONE", "LIGHT"):
    raise SystemExit(f"THERMAL_GUARD_FAIL({phase}): status={status} >= MODERATE")
m_bat = re.search(r"temperature:\s*(\d+)", bat)
if not m_bat:
    raise SystemExit(f"THERMAL_GUARD_FAIL({phase}): missing battery temperature")
temp = int(m_bat.group(1))
if temp >= 420:
    raise SystemExit(f"THERMAL_GUARD_FAIL({phase}): battery_temp={temp} >= 420")
print(f"THERMAL_GUARD_PASS({phase}): status={status} battery_temp={temp/10.0:.1f}C")
PY
}


cleanup_vd() {
  if [ -n "${SCRCPY_PID:-}" ]; then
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
  fi
  SCRCPY_PID=""
  VD_ID=""
  SF_VD_ID=""
}


cleanup_gate_e() {
  if [ "$GATE_E_DONE" -eq 1 ]; then
    return 0
  fi
  GATE_E_DONE=1
  local rc=0
  cleanup_vd
  if [ -n "${PHONE:-}" ]; then
    check_device_awake_unlocked "exit_cleanup" || rc=1
    adb -s "$PHONE" shell am force-stop "$PKG" || rc=1
    adb -s "$PHONE" shell "settings put system font_scale 1.0" || rc=1
    if [ "${ROTATION_MODIFIED:-0}" -eq 1 ]; then
      adb -s "$PHONE" shell "settings put system user_rotation ${ORIG_USER_ROT:-0}" || rc=1
      adb -s "$PHONE" shell "settings put system accelerometer_rotation ${ORIG_ACCEL_ROT:-1}" || rc=1
      ROTATION_MODIFIED=0
    fi
    adb -s "$PHONE" shell "settings put global overlay_display_devices null" || rc=1
    adb -s "$PHONE" shell "settings put global window_animation_scale 1.0 && settings put global transition_animation_scale 1.0 && settings put global animator_duration_scale 1.0" || rc=1
    adb -s "$PHONE" shell "rm -f /sdcard/kinetix_ui.xml" || rc=1
    adb -s "$PHONE" shell "rm -f '$FIXTURE_REMOTE'" || rc=1
    adb -s "$PHONE" shell "rmdir /sdcard/Movies/KinetixTest 2>/dev/null || true"
    if [ -n "${EXPORTED_MP4:-}" ]; then
      adb -s "$PHONE" shell "rm -f '$EXPORTED_MP4'" || rc=1
    fi


    for uri in \
      "content://media/external/video/media" \
      "content://media/external/downloads" \
      "content://media/external/images/media"; do
      adb -s "$PHONE" shell "content delete --uri $uri --where \"_display_name LIKE 'kinetix-export-%' OR _display_name='$FIXTURE_NAME'\"" >/dev/null || rc=1
    done


    local pending_total=0 pending_n=0 q_out=""
    for uri in \
      "content://media/external/video/media?includePending=1" \
      "content://media/external/downloads?includePending=1" \
      "content://media/external/images/media?includePending=1"; do
      if ! q_out="$(adb -s "$PHONE" shell "content query --uri '$uri' --projection _id --where \"is_pending=1 AND (relative_path LIKE '%Kinetix3D%' OR _display_name LIKE 'kinetix-export-%')\"")"; then
        echo "GATE_E_FAIL: MediaStore content query failed for $uri" >&2
        rc=1
        continue
      fi
      pending_n="$(printf '%s\n' "$q_out" | grep -c 'Row:' || true)"
      pending_total=$((pending_total + pending_n))
    done
    if [ "$pending_total" -ne 0 ]; then
      echo "GATE_E_FAIL: found $pending_total IS_PENDING=1 MediaStore rows" >&2
      rc=1
    fi


    adb -s "$PHONE" uninstall "$PKG" >/dev/null 2>&1 || true
    if [ -n "$(adb -s "$PHONE" shell pm path "$PKG" 2>/dev/null | tr -d '\r\n ')" ]; then
      echo "GATE_E_FAIL: $PKG still installed after uninstall" >&2
      rc=1
    fi


    local fscale ovl w_sc t_sc a_sc
    fscale="$(adb -s "$PHONE" shell settings get system font_scale | tr -d '\r')"
    ovl="$(adb -s "$PHONE" shell settings get global overlay_display_devices | tr -d '\r')"
    w_sc="$(adb -s "$PHONE" shell settings get global window_animation_scale | tr -d '\r')"
    t_sc="$(adb -s "$PHONE" shell settings get global transition_animation_scale | tr -d '\r')"
    a_sc="$(adb -s "$PHONE" shell settings get global animator_duration_scale | tr -d '\r')"
    python3 - "$fscale" "$ovl" "$w_sc" "$t_sc" "$a_sc" << 'PY' || rc=1
import sys
fs, ovl, ws, ts, as_ = sys.argv[1:6]
if abs(float(fs) - 1.0) > 1e-3:
    raise SystemExit(f"GATE_E_FAIL: font_scale={fs}")
if ovl not in ("null", "", "None"):
    raise SystemExit(f"GATE_E_FAIL: overlay_display_devices={ovl!r}")
for name, val in (("window", ws), ("transition", ts), ("animator", as_)):
    if abs(float(val) - 1.0) > 1e-3:
        raise SystemExit(f"GATE_E_FAIL: {name}_animation_scale={val}")
print("GATE_E_PASS: settings restored, MediaStore pending=0, APK uninstalled")
PY
  fi
  if pgrep -f "scrcpy.*--new-display" >/dev/null 2>&1; then
    echo "GATE_E_FAIL: leaked scrcpy --new-display process detected" >&2
    rc=1
  fi
  return "$rc"
}


on_exit() {
  local exit_code=$?
  if ! cleanup_gate_e; then
    if [ "$exit_code" -eq 0 ]; then
      exit_code=1
    fi
  fi
  exit "$exit_code"
}
trap on_exit EXIT


validate_png() {
  local p="$1" ew="$2" eh="$3"
  python3 - "$p" "$ew" "$eh" << 'PY'
import struct, sys
p, ew, eh = sys.argv[1], int(sys.argv[2]), int(sys.argv[3])
d = open(p, "rb").read(24)
assert len(d) == 24 and d[:8] == b"\x89PNG\r\n\x1a\n", f"Invalid PNG magic: {p}"
w, h = struct.unpack(">II", d[16:24])
if ew > 0 and eh > 0:
    assert (w, h) == (ew, eh), f"PNG dim mismatch {p}: {w}x{h} != {ew}x{eh}"
else:
    assert w > 0 and h > 0, f"Invalid PNG dims {p}: {w}x{h}"
PY
}


get_display0_size() {
  local sz sw sh rot
  sz="$(adb -s "$PHONE" shell wm size | awk '/Physical size:/ {print $3; exit}' | tr -d '\r')"
  sw="${sz%x*}"
  sh="${sz#*x}"
  rot="$(adb -s "$PHONE" shell "dumpsys input 2>/dev/null | awk '/SurfaceOrientation:/ {print \$2; exit}'" | tr -d '\r' || true)"
  if [ -z "$rot" ]; then
    rot="$(adb -s "$PHONE" shell "settings get system user_rotation" 2>/dev/null | tr -d '\r' || true)"
  fi
  if [ "$rot" = "1" ] || [ "$rot" = "3" ]; then
    printf '%sx%s\n' "$sh" "$sw"
  else
    printf '%sx%s\n' "$sw" "$sh"
  fi
}


capture_display0_png() {
  local out="$1"
  local sz sw sh
  sz="$(get_display0_size)"
  sw="${sz%x*}"
  sh="${sz#*x}"
  # Adaptation (SM-M366B / Android 16): `screencap -d 0` rejects the logical
  # DisplayManager id ("Display Id '0' is not valid"); the SF id is a 64-bit
  # token and the default display is the built-in panel, so omit -d here.
  adb -s "$PHONE" exec-out screencap -p > "$out"
  validate_png "$out" "$sw" "$sh"
}


find_display0_node() {
  local query="$1"
  local region="${2:-any}"
  local match_mode="${3:-exact}"
  local xml="$OUT_DIR/ui_display0.xml"
  local sz sw sh
  sz="$(get_display0_size)"
  sw="${sz%x*}"
  sh="${sz#*x}"
  local dump_ok=0
  for _ in 1 2 3; do
    if adb -s "$PHONE" shell "uiautomator dump /sdcard/kinetix_ui.xml >/dev/null 2>&1 && cat /sdcard/kinetix_ui.xml" > "$xml" 2>/dev/null && grep -q '<hierarchy' "$xml" 2>/dev/null; then
      dump_ok=1
      break
    fi
    sleep 0.5
  done
  if [ "$dump_ok" -ne 1 ]; then
    echo "FAIL: uiautomator dump failed on Display 0 after 3 attempts" >&2
    return 1
  fi
  python3 - "$xml" "$query" "$sw" "$sh" "$region" "$match_mode" << 'PY'
import re, sys, xml.etree.ElementTree as ET
xml_path, query, sw, sh, region, match_mode = (
    sys.argv[1],
    sys.argv[2].strip().lower(),
    int(sys.argv[3]),
    int(sys.argv[4]),
    sys.argv[5],
    sys.argv[6].strip().lower(),
)
if match_mode not in ("exact", "contains"):
    raise SystemExit(f"FAIL: invalid match_mode={match_mode!r}")
tree = ET.parse(xml_path)
matches = []
for node in tree.iter("node"):
    txt = (node.attrib.get("text") or "").strip().lower()
    desc = (node.attrib.get("content-desc") or "").strip().lower()
    if match_mode == "contains":
        if query not in txt and query not in desc:
            continue
    else:
        if query != txt and query != desc:
            continue
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.attrib.get("bounds", ""))
    if not m:
        continue
    x1, y1, x2, y2 = map(int, m.groups())
    cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
    if region == "bottom" and cy < int(sh * 0.78):
        continue
    if region == "lower" and cy < int(sh * 0.50):
        continue
    if region == "sheet" and cy < int(sh * 0.12):
        continue
    if region == "top" and cy > int(sh * 0.22):
        continue
    if x1 >= 0 and x2 <= sw and y1 >= 0 and y2 <= sh and (x2 - x1) >= 24 and (y2 - y1) >= 48:
        matches.append((cx, cy))
if matches:
    cx, cy = max(matches, key=lambda pt: pt[1]) if region in ("sheet", "lower", "bottom") else matches[0]
    print(f"{cx} {cy}")
    raise SystemExit(0)
raise SystemExit(1)
PY
}


tap_display0_ui() {
  local query="$1"
  local region="${2:-any}"
  local match_mode="${3:-exact}"
  local xy
  xy="$(find_display0_node "$query" "$region" "$match_mode")"
  if [ -z "$xy" ]; then
    echo "FAIL: Could not find Display 0 UI node '$query' (region=$region, match_mode=$match_mode)" >&2
    return 1
  fi
  # shellcheck disable=SC2086
  adb -s "$PHONE" shell input -d 0 tap $xy
  sleep 1
}


scroll_and_tap_display0() {
  local query="$1"
  local region="${2:-any}"
  local match_mode="${3:-exact}"
  local xy sz sw sh
  if xy="$(find_display0_node "$query" "$region" "$match_mode" 2>/dev/null)" && [ -n "$xy" ]; then
    # shellcheck disable=SC2086
    adb -s "$PHONE" shell input -d 0 tap $xy
    sleep 1
    return 0
  fi
  sz="$(get_display0_size)"
  sw="${sz%x*}"
  sh="${sz#*x}"
  local y_start y_end max_swipes
  if [ "$sh" -lt "$sw" ]; then
    y_start=$((sh * 58 / 100))
    y_end=$((sh * 28 / 100))
    max_swipes=8
  else
    y_start=$((sh * 72 / 100))
    y_end=$((sh * 28 / 100))
    max_swipes=6
  fi
  for _ in $(seq 1 "$max_swipes"); do
    adb -s "$PHONE" shell input -d 0 swipe "$((sw / 2))" "$y_start" "$((sw / 2))" "$y_end" 250
    sleep 0.6
    if xy="$(find_display0_node "$query" "$region" "$match_mode" 2>/dev/null)" && [ -n "$xy" ]; then
      # shellcheck disable=SC2086
      adb -s "$PHONE" shell input -d 0 tap $xy
      sleep 1
      return 0
    fi
  done
  echo "FAIL: Could not scroll to '$query' (region=$region, match_mode=$match_mode) on Display 0" >&2
  return 1
}


# §4-local text-centre tap (local bypass of find_display0_node's 48px filter):
# on SM-M366B (450dpi) the §4 Material text nodes are 45px tall (Settings
# overflow item [583,292][721,337], "Open Source Licenses" button text
# [355,1844][725,1889], OSS/settings "Done" text [803,1673][888,1718] /
# [803,2047][888,2092]) while their clickable parent rows/buttons are 135px
# (48dp). find_display0_node matches only the text/content-desc node, so the
# 45px text is rejected and a bare tap dies silently under set -e (same trap
# as §3 Export). This finder therefore locates the exact text node with sane
# local bounds (fully on-screen, w>=24px, h>=20px), taps its centre (inside
# the clickable parent), prints the tapped bounds, and verifies the expected
# post-tap state. The global 48px filter is intentionally NOT lowered: other
# steps rely on it to reject look-alike labels. scroll mode mirrors
# scroll_and_tap_display0's swipe geometry for the Settings dialog list.
# match_attr=desc_top matches content-desc instead of text, restricted to the
# top region (cy<=22%H, mirroring find_display0_node "top"): needed only for
# the compact-landscape "More actions" icon node ([1773,191][1829,235], h=44px
# in the 32dp landscape bar, vs h=56px in portrait).
tap_display0_center_text() {
  local stage="$1"
  local query="$2"
  local verify="${3:-none}"
  local scroll_mode="${4:-none}"
  local tap_mode="${5:-tap}"
  local match_attr="${6:-text}"
  if ! python3 - "$PHONE" "$OUT_DIR/ui_display0.xml" "$stage" "$query" "$verify" "$scroll_mode" "$tap_mode" "$match_attr" << 'PY'
import re, subprocess, sys, time
import xml.etree.ElementTree as ET


phone, out_xml, stage, query, verify, scroll_mode, tap_mode, match_attr = sys.argv[1:9]


def fail(s, detail):
    print(f"FAIL: S4 center-tap stage={s}: {detail}", file=sys.stderr)
    raise SystemExit(1)


def dump_nodes(s):
    for _ in range(3):
        r = subprocess.run(
            ["adb", "-s", phone, "shell",
             "uiautomator dump /sdcard/kinetix_ui.xml >/dev/null 2>&1 && cat /sdcard/kinetix_ui.xml"],
            capture_output=True, text=True,
        )
        if "<hierarchy" in r.stdout:
            open(out_xml, "w", encoding="utf-8").write(r.stdout)
            return list(ET.fromstring(r.stdout).iter("node"))
        time.sleep(0.5)
    fail(s, "uiautomator dump failed after 3 attempts")


def display_size(s):
    r = subprocess.run(["adb", "-s", phone, "shell", "wm", "size"], capture_output=True, text=True)
    m = re.search(r"Physical size:\s*(\d+)x(\d+)", r.stdout)
    if not m:
        fail(s, f"could not parse 'wm size' output: {r.stdout.strip()!r}")
    sw, sh = int(m.group(1)), int(m.group(2))
    r = subprocess.run(["adb", "-s", phone, "shell", "settings", "get", "system", "user_rotation"],
                       capture_output=True, text=True)
    if r.stdout.strip() in ("1", "3"):
        sw, sh = sh, sw
    return sw, sh


def parse_bounds(node):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.attrib.get("bounds", ""))
    if not m:
        return None
    return tuple(map(int, m.groups()))


def exact_candidates(nodes, value, sw, sh):
    # Local sane-bounds bypass (see shell comment): fully on-screen exact
    # match, w>=24px (same as global finder), h>=20px instead of global 48px.
    # match_attr=desc_top matches content-desc restricted to cy<=22%H.
    attr = "content-desc" if match_attr == "desc_top" else "text"
    candidates = []
    seen = []
    for node in nodes:
        if (node.attrib.get(attr) or "").strip() != value:
            continue
        b = parse_bounds(node)
        if b is None:
            continue
        x1, y1, x2, y2 = b
        seen.append(node.attrib.get("bounds", ""))
        cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
        if match_attr == "desc_top" and cy > int(sh * 0.22):
            continue
        if x1 >= 0 and x2 <= sw and y1 >= 0 and y2 <= sh and (x2 - x1) >= 24 and (y2 - y1) >= 20:
            candidates.append((y1, x1, cx, cy, node.attrib.get("bounds", "")))
    candidates.sort()
    return candidates, seen


def text_bounds(nodes, value):
    for node in nodes:
        if (node.attrib.get("text") or "").strip() == value and parse_bounds(node) is not None:
            return node.attrib.get("bounds", "")
    return None


sw, sh = display_size(stage)
if sh < sw:
    y_start, y_end, max_swipes = int(sh * 0.58), int(sh * 0.28), 8
else:
    y_start, y_end, max_swipes = int(sh * 0.72), int(sh * 0.28), 6
attempts = (max_swipes + 1) if scroll_mode == "scroll" else 5
found = None
seen = []
for attempt in range(attempts):
    nodes = dump_nodes(stage)
    candidates, seen = exact_candidates(nodes, query, sw, sh)
    if candidates:
        found = candidates[0]
        break
    if attempt + 1 >= attempts:
        break
    if scroll_mode == "scroll":
        subprocess.run(["adb", "-s", phone, "shell", "input", "-d", "0", "swipe",
                        str(sw // 2), str(y_start), str(sw // 2), str(y_end), "250"],
                       capture_output=True, text=True)
        time.sleep(0.6)
    else:
        time.sleep(1)
if found is None:
    fail(stage, f"no on-screen exact {match_attr} {query!r} node (w>=24, h>=20, inside {sw}x{sh}) "
                f"after {attempts} attempt(s) scroll={scroll_mode}; seen bounds={seen}")
_, _, cx, cy, bounds = found
if tap_mode == "check":
    print(f"CENTER_TAP_STAGE_PASS({stage}): found {query!r} at {cx},{cy} bounds={bounds} (check-only)")
    raise SystemExit(0)
subprocess.run(["adb", "-s", phone, "shell", "input", "-d", "0", "tap", str(cx), str(cy)],
               capture_output=True, text=True)
time.sleep(1)
print(f"CENTER_TAP_STAGE_PASS({stage}): tapped {query!r} center {cx},{cy} bounds={bounds}")

if verify == "none":
    raise SystemExit(0)
for _ in range(5):
    time.sleep(1)
    nodes = dump_nodes(f"{stage}_verify")
    if verify == "settings_dialog":
        hit = text_bounds(nodes, "Project settings")
        if hit is not None:
            print(f"CENTER_TAP_STAGE_PASS({stage}_verify): Settings dialog 'Project settings' bounds={hit}")
            raise SystemExit(0)
    elif verify == "oss_viewer":
        for node in nodes:
            txt = (node.attrib.get("text") or "").strip()
            if "Open Source Notices" in txt or txt == "Unable to load open source license notices.":
                print(f"CENTER_TAP_STAGE_PASS({stage}_verify): OSS viewer notices text bounds={node.attrib.get('bounds', '')} len={len(txt)}")
                raise SystemExit(0)
    elif verify == "gone":
        if text_bounds(nodes, query) is None:
            print(f"CENTER_TAP_STAGE_PASS({stage}_verify): {query!r} gone after tap")
            raise SystemExit(0)
    else:
        fail(f"{stage}_verify", f"unknown verify mode {verify!r}")
fail(f"{stage}_verify", f"post-tap verification {verify!r} not satisfied within 5s after tapping {query!r} bounds={bounds}")
PY
  then
    echo "FAIL: §4 centre-tap stage=$stage query='$query' verify=$verify failed on Display 0" >&2
    return 1
  fi
}


start_vd_session() {
  local geom="$1" label="$2"
  cleanup_vd
  EXPECTED_W="$(echo "$geom" | cut -dx -f1)"
  EXPECTED_H="$(echo "$geom" | cut -dx -f2 | cut -d/ -f1)"
  if [ $((EXPECTED_W % 2)) -ne 0 ] || [ $((EXPECTED_H % 2)) -ne 0 ]; then
    echo "FAIL: Non-even VD dimensions in $geom" >&2
    return 1
  fi
  local sf_before
  sf_before="$(adb -s "$PHONE" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2}' | tr '\n' ' ' || true)"
  scrcpy -s "$PHONE" --new-display="$geom" --no-audio --no-control --max-fps=60 >"$OUT_DIR/scrcpy_${label}.log" 2>&1 &
  SCRCPY_PID=$!
  for _ in $(seq 1 24); do
    sleep 0.5
    VD_ID="$(grep -oE '\(id=[0-9]+\)' "$OUT_DIR/scrcpy_${label}.log" 2>/dev/null | head -n 1 | tr -dc '0-9' || true)"
    SF_VD_ID=""
    for sf in $(adb -s "$PHONE" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2}' | tr -d '\r'); do
      case " $sf_before " in *" $sf "*) ;; *) SF_VD_ID="$sf"; break ;; esac
    done
    if [ -n "$VD_ID" ] && [ "$VD_ID" != "0" ] && [ -n "$SF_VD_ID" ]; then
      return 0
    fi
  done
  echo "FAIL: Could not resolve VD_ID ($VD_ID) and 64-bit SF_VD_ID ($SF_VD_ID) for $geom" >&2
  return 1
}


capture_vd_png() {
  local out="$1"
  for _ in 1 2 3; do
    rm -f "$out"
    test -n "$SF_VD_ID"
    kill -0 "$SCRCPY_PID" 2>/dev/null
    adb -s "$PHONE" exec-out screencap -d "$SF_VD_ID" -p >"$out" 2>/dev/null || true
    if validate_png "$out" "$EXPECTED_W" "$EXPECTED_H" 2>/dev/null; then
      return 0
    fi
    sleep 1
  done
  echo "FAIL: Invalid VD screenshot at $out (expected ${EXPECTED_W}x${EXPECTED_H})" >&2
  return 1
}


test -f "$DEBUG_APK" || { echo "FAIL: Missing debug APK at $DEBUG_APK" >&2; exit 1; }
test -f "$RELEASE_APK" || { echo "FAIL: Missing release APK at $RELEASE_APK" >&2; exit 1; }
resolve_device
check_device_awake_unlocked "pre_flight"
check_thermal_guard "pre_flight"


# ---- 0. Debug APK StrictMode Cold-Start Disk-I/O Gate ----
echo "=== [0/6] Debug APK StrictMode Cold-Start Check ==="
adb -s "$PHONE" uninstall "$PKG" >/dev/null 2>&1 || true
adb -s "$PHONE" install -r -g "$DEBUG_APK"
adb -s "$PHONE" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb -s "$PHONE" shell am force-stop "$PKG"
sleep 1
adb -s "$PHONE" logcat -c
adb -s "$PHONE" shell am start -W -n "$ACTIVITY" > "$OUT_DIR/debug_cold_start.txt"
sleep 2
DEBUG_PID="$(adb -s "$PHONE" shell pidof -s "$PKG" | tr -d '\r')"
test -n "$DEBUG_PID" || { echo "FAIL: Could not resolve debug PID for $PKG" >&2; exit 1; }
adb -s "$PHONE" logcat -d -v time --pid="$DEBUG_PID" > "$OUT_DIR/debug_strictmode.log"
python3 - "$OUT_DIR/debug_strictmode.log" "$OUT_DIR/metrics/debug_strictmode.json" << 'PY'
import json, re, sys


lines = open(sys.argv[1], encoding="utf-8", errors="replace").read().splitlines()
out_json = sys.argv[2]


start_re = re.compile(
    r"StrictMode policy violation|DiskReadViolation|DiskWriteViolation",
    re.IGNORECASE,
)
disk_io_re = re.compile(r"DiskReadViolation|DiskWriteViolation", re.IGNORECASE)
frame_re = re.compile(
    r"(?:StrictMode[^:]*:\s+|\A\s+)(?:at\s+\S+|Caused by:|Suppressed:|\.\.\.\s+\d+\s+more)",
    re.IGNORECASE,
)
strictmode_tag_re = re.compile(r"StrictMode", re.IGNORECASE)


blocks: list[list[str]] = []
current: list[str] | None = None
for line in lines:
    if start_re.search(line):
        # If a StrictMode policy violation header was immediately followed by the
        # violation class line before any stack frames, keep them in the same block.
        if (
            current is not None
            and len(current) == 1
            and "StrictMode policy violation" in current[0]
            and disk_io_re.search(line)
            and not disk_io_re.search(current[0])
        ):
            current.append(line)
        else:
            if current is not None:
                blocks.append(current)
            current = [line]
    elif current is not None:
        if frame_re.search(line) or (strictmode_tag_re.search(line) and re.search(r":\s+\S", line)):
            current.append(line)
        else:
            blocks.append(current)
            current = None
if current is not None:
    blocks.append(current)


disk_blocks = [b for b in blocks if disk_io_re.search("\n".join(b))]
app_blocks = [b for b in disk_blocks if "com.kinetix3d." in "\n".join(b)]
framework_blocks = [b for b in disk_blocks if "com.kinetix3d." not in "\n".join(b)]


report = {
    "status": "PASS" if not app_blocks else "FAIL",
    "app_strict_mode_io": len(app_blocks),
    "framework_strict_mode_io": len(framework_blocks),
    "app_samples": ["\n".join(b[:6]) for b in app_blocks[:5]],
    "framework_samples": [b[0] for b in framework_blocks[:5]],
}
with open(out_json, "w", encoding="utf-8") as fh:
    json.dump(report, fh, indent=2)
print(
    f"DEBUG_STRICTMODE_CHECK: status={report['status']} "
    f"app_strict_mode_io={report['app_strict_mode_io']} "
    f"framework_strict_mode_io={report['framework_strict_mode_io']}"
)
assert not app_blocks, f"STRICT_MODE_IO_FAIL: app_strict_mode_io={len(app_blocks)} samples={report['app_samples']}"
PY


# Uninstall debug APK cleanly before installing release APK (prevents signature mismatch)
adb -s "$PHONE" shell am force-stop "$PKG" || true
adb -s "$PHONE" uninstall "$PKG"
if [ -n "$(adb -s "$PHONE" shell pm path "$PKG" 2>/dev/null | tr -d '\r\n ')" ]; then
  echo "FAIL: $PKG still installed after debug uninstall" >&2
  exit 1
fi


# Install R8-minified release APK cleanly
adb -s "$PHONE" install -r -g "$RELEASE_APK"
adb -s "$PHONE" shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb -s "$PHONE" logcat -c


# ---- 1. Cold-Start TTID (< 1500 ms) on Display 0 ----
adb -s "$PHONE" shell am force-stop "$PKG"
sleep 1
START_OUT="$(adb -s "$PHONE" shell am start -W -n "$ACTIVITY")"
printf '%s\n' "$START_OUT" > "$OUT_DIR/cold_start.txt"
TTID_MS="$(python3 - "$START_OUT" << 'PY'
import re, sys
m = re.search(r"TotalTime:\s*(\d+)", sys.argv[1])
if not m:
    raise SystemExit("FAIL: missing TotalTime in am start -W output")
ttid = int(m.group(1))
assert ttid < 1500, f"COLD_START_FAIL: TTID {ttid} ms >= 1500 ms"
print(ttid)
PY
)"
echo "COLD_START_PASS: TTID=${TTID_MS}ms (< 1500 ms)"
sleep 2
capture_display0_png "$OUT_DIR/screenshots/01_display0_cold_start.png"


# ---- 2. Push & Import Real H.264+AAC MP4 Fixture via SAF + Apply FX on Display 0 ----
if [ ! -s "$FIXTURE_LOCAL" ]; then
  ffmpeg -y -f lavfi -i testsrc2=size=720x1280:rate=30:duration=10 \
    -f lavfi -i sine=frequency=440:sample_rate=48000:duration=10 \
    -c:v libx264 -pix_fmt yuv420p -c:a aac -b:a 128k -movflags +faststart \
    "$FIXTURE_LOCAL" >/dev/null 2>&1 </dev/null
fi
adb -s "$PHONE" shell "mkdir -p /sdcard/Movies/KinetixTest"
adb -s "$PHONE" push "$FIXTURE_LOCAL" "$FIXTURE_REMOTE" >/dev/null
adb -s "$PHONE" shell "content call --uri content://media --method scan_file --arg '$FIXTURE_REMOTE'" >/dev/null 2>&1 \
  || adb -s "$PHONE" shell "content call --uri content://media --method scan_volume --arg external_primary" >/dev/null 2>&1 \
  || true
adb -s "$PHONE" shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$FIXTURE_REMOTE" >/dev/null 2>&1 || true
sleep 2


FIXTURE_STEM="${FIXTURE_NAME%.mp4}"
tap_display0_ui "Import Media" "any"
sleep 1
# SAF picker determinism: the app launches OpenDocument with
# video/*,image/*,audio/* (KinetixStudioApp.kt), so DocumentsUI opens in the
# Images root (e.g. Images / WhatsApp Images), where the video fixture never
# appears. Live SM-M366B dumps show: "Show roots" (content-desc, top-left
# hamburger) opens the roots drawer containing a "Videos" row; the Videos
# root then lists folders (not a flat file list), so tap the script-created
# KinetixTest folder before scrolling to the fixture inside it.
# DocumentsUI remembers its last root across picker launches, so the picker
# may reopen in Images, Recent, or Videos/KinetixTest. Region "sheet" picks
# the lowest exact match, which disambiguates the drawer "Videos" row from
# breadcrumb/header "Videos" nodes earlier in the tree (region "any" would
# tap the breadcrumb and miss the drawer row).
if ! tap_display0_ui "Show roots" "top" "exact"; then
  echo "FAIL: SAF picker 'Show roots' hamburger not found after Import Media on Display 0" >&2
  exit 1
fi
sleep 1
if ! tap_display0_ui "Videos" "sheet" "exact"; then
  echo "FAIL: SAF 'Videos' category not found in picker roots drawer on Display 0" >&2
  exit 1
fi
sleep 1
if ! scroll_and_tap_display0 "KinetixTest" "any" "exact"; then
  echo "FAIL: SAF 'KinetixTest' folder not found under Videos category on Display 0" >&2
  exit 1
fi
sleep 1
if ! scroll_and_tap_display0 "$FIXTURE_STEM" "any" "contains"; then
  echo "FAIL: SAF fixture '$FIXTURE_NAME' not found/tappable inside KinetixTest folder on Display 0" >&2
  exit 1
fi
DAG_READY=0
for _ in $(seq 1 15); do
  sleep 1
  if adb -s "$PHONE" logcat -d -s KinetixRenderStats:V 2>/dev/null | grep -q "backend=DAG_VIDEO"; then
    DAG_READY=1
    break
  fi
done
test "$DAG_READY" -eq 1 || { echo "FAIL: Imported fixture did not reach backend=DAG_VIDEO within 15s" >&2; exit 1; }


tap_display0_ui "FX" "bottom"
tap_display0_ui "+ Add Effect" "any"
# Add Operator sheet determinism (OperatorDeepSearchSheet.kt): results are
# searchOperators(index, query, categoryFilter) and OperatorSearchIndex
# returns emptyList() for a blank query, so the sheet opens with NO result
# rows in any category -- tapping Warp's category chip "Distort" (DISTORT ->
# "Distort", KinetixOperatorSchema.kt warp category) alone still shows
# nothing, and scrolling the empty list never reveals Warp. Warp
# (displayName "Warp") only appears after typing in the search field
# (content-desc "Operator search field"); its result row shows text "Warp"
# with subtext "DISTORT". The search-field node (43px) and chip text nodes
# (39px) fall under find_display0_node's 48px min-height filter, and after
# typing the EditText itself carries text "Warp" above the results, so tap
# exact dump bounds per stage and require the result below the field.
if ! python3 - "$PHONE" "$OUT_DIR/ui_display0.xml" << 'PY'
import re, subprocess, sys, time
import xml.etree.ElementTree as ET


phone, out_xml = sys.argv[1], sys.argv[2]


def fail(stage, detail):
    print(f"FAIL: Add Operator sheet stage={stage}: {detail}", file=sys.stderr)
    raise SystemExit(1)


def dump_nodes(stage):
    for _ in range(3):
        r = subprocess.run(
            ["adb", "-s", phone, "shell",
             "uiautomator dump /sdcard/kinetix_ui.xml >/dev/null 2>&1 && cat /sdcard/kinetix_ui.xml"],
            capture_output=True, text=True,
        )
        if "<hierarchy" in r.stdout:
            open(out_xml, "w", encoding="utf-8").write(r.stdout)
            return list(ET.fromstring(r.stdout).iter("node"))
        time.sleep(0.5)
    fail(stage, "uiautomator dump failed after 3 attempts")


def center(node):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.attrib.get("bounds", ""))
    if not m:
        return None
    x1, y1, x2, y2 = map(int, m.groups())
    return ((x1 + x2) // 2, (y1 + y2) // 2, y1, y2)


def tap_at(stage, cx, cy):
    subprocess.run(["adb", "-s", phone, "shell", "input", "-d", "0", "tap", str(cx), str(cy)],
                   capture_output=True, text=True)
    time.sleep(1)


def tap_exact(stage, attr, value):
    for node in dump_nodes(stage):
        if (node.attrib.get(attr) or "").strip() == value:
            c = center(node)
            if c:
                tap_at(stage, c[0], c[1])
                print(f"ADD_OPERATOR_STAGE_PASS({stage}): tapped {value!r} at {c[0]},{c[1]}")
                return
    fail(stage, f"node {attr}={value!r} not found in Add Operator sheet dump")


# Stage 1: Warp's category chip (narrows results to DISTORT operators).
tap_exact("distort_chip", "text", "Distort")

# Stage 2: focus the search field, then type the query that populates results.
tap_exact("search_field", "content-desc", "Operator search field")
r = subprocess.run(["adb", "-s", phone, "shell", "input", "text", "Warp"],
                   capture_output=True, text=True)
if r.returncode != 0:
    fail("warp_search_input", f"adb input text Warp failed rc={r.returncode} {r.stderr.strip()}")
print("ADD_OPERATOR_STAGE_PASS(warp_search_input): typed 'Warp'")

# Stage 3: tap the Warp result row below the search field (never the
# EditText, which itself carries the typed text "Warp" above the results).
for _ in range(5):
    time.sleep(1)
    nodes = dump_nodes("warp_result")
    field_bottom = None
    for node in nodes:
        if (node.attrib.get("content-desc") or "").strip() == "Operator search field":
            c = center(node)
            if c:
                field_bottom = c[3]
                break
    if field_bottom is None:
        continue
    candidates = []
    for node in nodes:
        if (node.attrib.get("text") or "").strip() != "Warp":
            continue
        if node.attrib.get("class") == "android.widget.EditText":
            continue
        c = center(node)
        if c and c[2] >= field_bottom + 20:
            candidates.append((c[2], c[0], c[1]))
    if candidates:
        candidates.sort()
        _, cx, cy = candidates[0]
        tap_at("warp_result", cx, cy)
        print(f"ADD_OPERATOR_STAGE_PASS(warp_result): tapped Warp result at {cx},{cy}")
        raise SystemExit(0)
fail("warp_result", "no 'Warp' result row below the search field within 5s of typing 'Warp'")
PY
then
  echo "FAIL: Add Operator Warp navigation failed (stages: distort_chip, search_field, warp_search_input, warp_result) on Display 0" >&2
  exit 1
fi
sleep 1
WARP_ADDED=0
for _ in $(seq 1 5); do
  if find_display0_node "FX Stack (1)" "any" "exact" >/dev/null 2>&1; then
    WARP_ADDED=1
    break
  fi
  sleep 1
done
if [ "$WARP_ADDED" -ne 1 ]; then
  echo "FAIL: Warp operator not added to FX stack (expected 'FX Stack (1)') after tapping Warp result in Add Operator sheet" >&2
  exit 1
fi
echo "WARP_FX_STACK_PASS: Warp added (FX Stack (1))"


# ---- 3. Real Export Flow Verification on Display 0 ----
# Export entry determinism (StudioViewportContainer.kt StudioTopBar,
# ~1221-1240): the top-bar Export pill is a clickable Box
# (defaultMinSize(iconTouchTarget), onClick sets showExportSheetState=true,
# opening ExportStudioSheet directly) with NO contentDescription/testTag/
# semantics merge; its child Text "Export" (12sp, clickable=false) is the
# only a11y label. The look-alike node the old `tap_display0_ui "Export"
# "sheet"` relied on is the PortraitSheet tab label (StudioDialogs.kt:431/
# 435, 5-tab row FX|Media|Export|Device|Audio): observed
# [489,389][591,428] (h=39px < find_display0_node's 48px minimum, centre
# x=540 = middle tab cell), which only switches the sheet tab to the panel
# holding "Open Export Studio". The 48px filter rejected that label and the
# bare tap died silently under set -e. Deterministic path: dismiss
# PortraitSheet if open (its ModalBottomSheet title node, StudioDialogs.kt:
# 736), tap the top-bar Export text centre (inside the pill's clickable
# parent; observed cold bounds [923,128][1029,196], centre 976,162 on
# 1080x2340), then require ExportStudioSheet ("Export Studio" title +
# "Start Export" action) before tapping Start Export.
if ! python3 - "$PHONE" "$OUT_DIR/ui_display0.xml" << 'PY'
import re, subprocess, sys, time
import xml.etree.ElementTree as ET


phone, out_xml = sys.argv[1], sys.argv[2]


def fail(stage, detail):
    print(f"FAIL: Export entry stage={stage}: {detail}", file=sys.stderr)
    raise SystemExit(1)


def dump_nodes(stage):
    for _ in range(3):
        r = subprocess.run(
            ["adb", "-s", phone, "shell",
             "uiautomator dump /sdcard/kinetix_ui.xml >/dev/null 2>&1 && cat /sdcard/kinetix_ui.xml"],
            capture_output=True, text=True,
        )
        if "<hierarchy" in r.stdout:
            open(out_xml, "w", encoding="utf-8").write(r.stdout)
            return list(ET.fromstring(r.stdout).iter("node"))
        time.sleep(0.5)
    fail(stage, "uiautomator dump failed after 3 attempts")


def center(node):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.attrib.get("bounds", ""))
    if not m:
        return None
    x1, y1, x2, y2 = map(int, m.groups())
    return ((x1 + x2) // 2, (y1 + y2) // 2, y1, y2)


def tap_at(stage, cx, cy):
    subprocess.run(["adb", "-s", phone, "shell", "input", "-d", "0", "tap", str(cx), str(cy)],
                   capture_output=True, text=True)
    time.sleep(1)


def display_size(stage):
    r = subprocess.run(["adb", "-s", phone, "shell", "wm", "size"], capture_output=True, text=True)
    m = re.search(r"Physical size:\s*(\d+)x(\d+)", r.stdout)
    if not m:
        fail(stage, f"could not parse 'wm size' output: {r.stdout.strip()!r}")
    sw, sh = int(m.group(1)), int(m.group(2))
    r = subprocess.run(["adb", "-s", phone, "shell", "settings", "get", "system", "user_rotation"],
                       capture_output=True, text=True)
    if r.stdout.strip() in ("1", "3"):
        sw, sh = sh, sw
    return sw, sh


def portrait_sheet_present(nodes):
    return any(
        (node.attrib.get("text") or "").strip().startswith("Inspector / FX / Media / Export")
        for node in nodes
    )


# Stage 1: PortraitSheet (open after §2 Warp) occludes the top bar -- its
# tab-label "Export" node is the only Export node in the dump then. Dismiss
# it (ModalBottomSheet shouldDismissOnBackPress) so the top-bar pill is
# reachable; on a fresh main screen this stage is a no-op.
nodes = dump_nodes("portrait_sheet_dismiss")
if portrait_sheet_present(nodes):
    subprocess.run(["adb", "-s", phone, "shell", "input", "-d", "0", "keyevent", "KEYCODE_BACK"],
                   capture_output=True, text=True)
    time.sleep(1)
    nodes = dump_nodes("portrait_sheet_dismiss")
    if portrait_sheet_present(nodes):
        fail("portrait_sheet_dismiss", "PortraitSheet still present after KEYCODE_BACK; top-bar Export occluded")
    print("EXPORT_STAGE_PASS(portrait_sheet_dismiss): dismissed PortraitSheet via KEYCODE_BACK")
else:
    print("EXPORT_STAGE_PASS(portrait_sheet_dismiss): PortraitSheet absent, top bar reachable")

# Stage 2: tap the top-bar Export pill by its Text centre. The pill is the
# rightmost top-bar child, so require the top region (cy <= 22% of height,
# mirroring find_display0_node "top") and right side (cx >= 75% of width);
# the 39px sheet-tab label (centre x=540 on 1080px) can never match both.
sw, sh = display_size("top_bar_export")
nodes = dump_nodes("top_bar_export")
candidates = []
export_nodes = []
for node in nodes:
    if (node.attrib.get("text") or "").strip() != "Export":
        continue
    c = center(node)
    if not c:
        continue
    export_nodes.append((node.attrib.get("bounds", ""), c[0], c[1]))
    if c[1] <= int(sh * 0.22) and c[0] >= int(sw * 0.75):
        candidates.append((c[0], c[1], node.attrib.get("bounds", "")))
if not candidates:
    fail("top_bar_export",
         f"no top-bar Export text node (top<=22%H, right>=75%W of {sw}x{sh}); all Export text nodes={export_nodes}")
candidates.sort(key=lambda item: -item[0])
cx, cy, bounds = candidates[0]
tap_at("top_bar_export", cx, cy)
print(f"EXPORT_STAGE_PASS(top_bar_export): tapped top-bar Export at {cx},{cy} bounds={bounds}")

# Stage 3: ExportStudioSheet must open directly from the pill tap.
for _ in range(5):
    time.sleep(1)
    nodes = dump_nodes("export_studio_sheet_open")
    has_title = any((n.attrib.get("text") or "").strip() == "Export Studio" for n in nodes)
    start_bounds = None
    for node in nodes:
        if (node.attrib.get("content-desc") or "").strip() == "Start Export" or \
           (node.attrib.get("text") or "").strip() == "Start Export":
            start_bounds = node.attrib.get("bounds", "")
            break
    if has_title and start_bounds:
        print(f"EXPORT_STAGE_PASS(export_studio_sheet_open): 'Export Studio' title + 'Start Export' bounds={start_bounds}")
        raise SystemExit(0)
fail("export_studio_sheet_open", "ExportStudioSheet did not open after top-bar Export tap (no 'Export Studio' title + 'Start Export' action within 5s)")
PY
then
  echo "FAIL: Export entry navigation failed (stages: portrait_sheet_dismiss, top_bar_export, export_studio_sheet_open) on Display 0" >&2
  exit 1
fi
if ! scroll_and_tap_display0 "Start Export" "lower"; then
  echo "FAIL: 'Start Export' action not found/tappable in ExportStudioSheet on Display 0" >&2
  exit 1
fi
EXPORT_DONE=0
for _ in $(seq 1 30); do
  sleep 1
  EXP_LOG="$(adb -s "$PHONE" logcat -d -s KinetixExport:V 2>/dev/null || true)"
  if printf '%s\n' "$EXP_LOG" | grep -qiE "export failed|error"; then
    echo "FAIL: Release APK export reported failure:" >&2
    printf '%s\n' "$EXP_LOG" >&2
    exit 1
  fi
  if printf '%s\n' "$EXP_LOG" | grep -qi "done frames="; then
    EXPORT_DONE=1
    break
  fi
done
test "$EXPORT_DONE" -eq 1 || { echo "FAIL: Timed out waiting for release APK KinetixExport 'done' within 30s" >&2; exit 1; }
EXPORTED_MP4="$(adb -s "$PHONE" shell "ls -t /sdcard/Movies/Kinetix3D/kinetix-export-*.mp4 2>/dev/null | head -n 1" | tr -d '\r')"
test -n "$EXPORTED_MP4" || { echo "FAIL: Release APK export completed without producing an MP4" >&2; exit 1; }
EXPORTED_BYTES="$(adb -s "$PHONE" shell "stat -c%s '$EXPORTED_MP4' 2>/dev/null" | tr -d '\r')"
if ! [[ "$EXPORTED_BYTES" =~ ^[0-9]+$ ]] || [ "$EXPORTED_BYTES" -le 4096 ]; then
  echo "FAIL: Exported MP4 is missing or too small on device (${EXPORTED_BYTES:-0} bytes): $EXPORTED_MP4" >&2
  exit 1
fi
echo "RELEASE_EXPORT_PASS: $EXPORTED_MP4 (${EXPORTED_BYTES} bytes)"


# Dismiss ExportStudioSheet ("Done" with KEYCODE_BACK fallback), then
# PortraitSheet only if still present: the §3 entry above already dismissed
# it before the top-bar tap, and an unconditional extra BACK on MainActivity
# would exit to the launcher.
if ! tap_display0_ui "Done" "lower" 2>/dev/null; then
  adb -s "$PHONE" shell input -d 0 keyevent KEYCODE_BACK
  sleep 1
fi
if find_display0_node "Inspector / FX / Media / Export / Device / Audio" "any" "exact" >/dev/null 2>&1; then
  adb -s "$PHONE" shell input -d 0 keyevent KEYCODE_BACK
  sleep 1
fi
sleep 1
find_display0_node "More actions" "top" >/dev/null \
  || { echo "FAIL: MainActivity top bar ('More actions') not visible after dismissing ExportStudioSheet and PortraitSheet" >&2; exit 1; }


# ---- 4. Settings -> Open Source Licenses on Display 0 (1.0x and 1.3x font scale) ----
# Settings/OSS/Done taps go through tap_display0_center_text (§4-local centre
# tap): every one of those text nodes is 45px (< global 48px filter) inside a
# 135px clickable parent. "More actions" is a >=48px icon node, so it keeps
# tap_display0_ui, now fail-closed instead of dying silently under set -e.
if ! tap_display0_ui "More actions" "top"; then
  echo "FAIL: §4 'More actions' overflow button not found/tappable (1.0x) on Display 0" >&2
  exit 1
fi
if ! tap_display0_center_text "settings_entry_1_0x" "Settings" "settings_dialog"; then
  # One retry: a transient missed "More actions" tap leaves the overflow
  # closed (finder sees no Settings node at all); re-tap and retry once.
  echo "INFO: §4 Settings entry (1.0x) retry: re-tapping 'More actions' overflow button" >&2
  if ! tap_display0_ui "More actions" "top"; then
    echo "FAIL: §4 'More actions' overflow button not found/tappable (1.0x retry)" >&2
    exit 1
  fi
  if ! tap_display0_center_text "settings_entry_1_0x_retry" "Settings" "settings_dialog"; then
    echo "FAIL: §4 Settings entry (1.0x overflow item centre-tap) failed on Display 0" >&2
    exit 1
  fi
fi
if ! tap_display0_center_text "oss_licenses_1_0x" "Open Source Licenses" "oss_viewer" "scroll"; then
  echo "FAIL: §4 'Open Source Licenses' button not found/tappable (1.0x) on Display 0" >&2
  exit 1
fi
sleep 1
capture_display0_png "$OUT_DIR/screenshots/03_display0_oss_licenses.png"
if ! tap_display0_center_text "oss_done_1_0x" "Done" "gone"; then
  echo "FAIL: §4 OSS viewer 'Done' button not found/tappable (1.0x) on Display 0" >&2
  exit 1
fi


# Verify Settings -> OSS Licenses dialog scrolling & pinned 48dp Done button under 1.3x font scale
adb -s "$PHONE" shell "settings put system font_scale 1.3"
sleep 1
if ! tap_display0_ui "More actions" "top"; then
  echo "FAIL: §4 'More actions' overflow button not found/tappable (1.3x) on Display 0" >&2
  exit 1
fi
if ! tap_display0_center_text "settings_entry_1_3x" "Settings" "settings_dialog"; then
  echo "INFO: §4 Settings entry (1.3x) retry: re-tapping 'More actions' overflow button" >&2
  if ! tap_display0_ui "More actions" "top"; then
    echo "FAIL: §4 'More actions' overflow button not found/tappable (1.3x retry)" >&2
    exit 1
  fi
  if ! tap_display0_center_text "settings_entry_1_3x_retry" "Settings" "settings_dialog"; then
    echo "FAIL: §4 Settings entry (1.3x overflow item centre-tap) failed on Display 0" >&2
    exit 1
  fi
fi
if ! tap_display0_center_text "oss_licenses_1_3x" "Open Source Licenses" "oss_viewer" "scroll"; then
  echo "FAIL: §4 'Open Source Licenses' button not found/tappable (1.3x) on Display 0" >&2
  exit 1
fi
sleep 1
capture_display0_png "$OUT_DIR/screenshots/04_display0_oss_licenses_13x.png"
if ! tap_display0_center_text "oss_done_1_3x" "Done" "gone"; then
  echo "FAIL: §4 OSS viewer 'Done' button not found/tappable (1.3x) on Display 0" >&2
  exit 1
fi
adb -s "$PHONE" shell "settings put system font_scale 1.0"
sleep 1


# Verify Settings -> OSS Licenses dialog in compact landscape (user_rotation=1, ~832x384 dp)
ORIG_ACCEL_ROT="$(adb -s "$PHONE" shell settings get system accelerometer_rotation 2>/dev/null | tr -d '\r')"
ORIG_USER_ROT="$(adb -s "$PHONE" shell settings get system user_rotation 2>/dev/null | tr -d '\r')"
[[ "$ORIG_ACCEL_ROT" =~ ^[01]$ ]] || ORIG_ACCEL_ROT="1"
[[ "$ORIG_USER_ROT" =~ ^[0-3]$ ]] || ORIG_USER_ROT="0"
ROTATION_MODIFIED=1
adb -s "$PHONE" shell "settings put system accelerometer_rotation 0 && settings put system user_rotation 1"
sleep 1
# Compact-landscape entry (measured on SM-M366B, 832dp wide): no direct
# Settings gear (StudioTopBar showSettings needs >=840dp) and the "More
# actions" icon node is only 44px tall in the 32dp landscape bar
# ([1773,191][1829,235]), so a find_display0_node "More actions" "top" probe
# always fails the global 48px filter and the old else-branch gear tap could
# never succeed. Probe/tap the overflow button by content-desc centre
# (desc_top, local h>=20 bypass); only on >=840dp-wide displays does the
# direct gear exist, handled fail-closed in the else branch.
if tap_display0_center_text "more_actions_landscape_probe" "More actions" "none" "none" "check" "desc_top" >/dev/null 2>&1; then
  if ! tap_display0_center_text "more_actions_landscape" "More actions" "none" "none" "tap" "desc_top"; then
    echo "FAIL: §4 'More actions' overflow button not found/tappable (compact landscape)" >&2
    exit 1
  fi
  if ! tap_display0_center_text "settings_entry_landscape" "Settings" "settings_dialog"; then
    echo "INFO: §4 Settings entry (compact landscape) retry: re-tapping 'More actions' overflow button" >&2
    if ! tap_display0_center_text "more_actions_landscape_retry" "More actions" "none" "none" "tap" "desc_top"; then
      echo "FAIL: §4 'More actions' overflow button not found/tappable (compact landscape retry)" >&2
      exit 1
    fi
    if ! tap_display0_center_text "settings_entry_landscape_retry" "Settings" "settings_dialog"; then
      echo "FAIL: §4 Settings entry (compact landscape overflow item centre-tap) failed on Display 0" >&2
      exit 1
    fi
  fi
else
  # Direct top-bar Settings gear (content-desc "Settings" icon node, >=48px):
  # the global finder applies here; verify the dialog opened fail-closed.
  if ! tap_display0_ui "Settings" "top"; then
    echo "FAIL: §4 direct top-bar 'Settings' gear not found/tappable (compact landscape, no overflow button)" >&2
    exit 1
  fi
  if ! tap_display0_center_text "settings_dialog_landscape_gear" "Project settings" "none" "none" "check"; then
    echo "FAIL: §4 Settings dialog ('Project settings') did not open after compact-landscape gear tap on Display 0" >&2
    exit 1
  fi
fi
if ! tap_display0_center_text "oss_licenses_landscape" "Open Source Licenses" "oss_viewer" "scroll"; then
  echo "FAIL: §4 'Open Source Licenses' button not found/tappable (compact landscape) on Display 0" >&2
  exit 1
fi
sleep 1
if ! tap_display0_center_text "oss_done_landscape_check" "Done" "none" "none" "check"; then
  echo "FAIL: §4 Pinned 'Done' button not visible/tappable in compact-landscape OSS Licenses dialog" >&2
  exit 1
fi
capture_display0_png "$OUT_DIR/screenshots/04b_display0_oss_licenses_landscape.png"
if ! tap_display0_center_text "oss_done_landscape" "Done" "gone"; then
  echo "FAIL: §4 OSS viewer 'Done' button not found/tappable (compact landscape) on Display 0" >&2
  exit 1
fi
adb -s "$PHONE" shell "settings put system user_rotation $ORIG_USER_ROT && settings put system accelerometer_rotation $ORIG_ACCEL_ROT"
ROTATION_MODIFIED=0
sleep 1


APP_PID="$(adb -s "$PHONE" shell pidof -s "$PKG" | tr -d '\r')"
test -n "$APP_PID" || { echo "FAIL: Could not resolve running PID for $PKG" >&2; exit 1; }
adb -s "$PHONE" logcat -d -v time --pid="$APP_PID" > "$OUT_DIR/release_session.log"


# ---- 5. Active FX Playback Capture & Isolated Steady-State Playback Telemetry Window ----
tap_display0_ui "Play" "any"
sleep 1
capture_display0_png "$OUT_DIR/screenshots/02_display0_playback_fx.png"
adb -s "$PHONE" logcat -c
sleep 4
adb -s "$PHONE" logcat -d -v time --pid="$APP_PID" -s \
  KinetixRecomp:V \
  KinetixRenderStats:V \
  KinetixDagExecutor:W \
  KinetixTestPattern:W \
  KinetixRenderThread:W \
  KinetixEglCore:W \
  KinetixQuadEs3:W \
  KinetixAudioNative:W > "$OUT_DIR/playback_recomp.log"
tap_display0_ui "Pause" "any"
PSS_KB="$(adb -s "$PHONE" shell dumpsys meminfo "$PKG" | awk '/TOTAL PSS:/ {print $3; exit}' | tr -d '\r')"


python3 - \
  "$OUT_DIR/release_session.log" \
  "$OUT_DIR/playback_recomp.log" \
  "${PSS_KB:-0}" \
  "$TTID_MS" \
  "$OUT_DIR/metrics/release_telemetry.json" << 'PY'
import json, re, sys


session_log = open(sys.argv[1], encoding="utf-8", errors="replace").read()
playback_log = open(sys.argv[2], encoding="utf-8", errors="replace").read()
pss_mb = int(sys.argv[3]) / 1024.0
ttid_ms = int(sys.argv[4])
out_json = sys.argv[5]


r8_crashes = re.findall(
    r"(?:FATAL EXCEPTION|ClassNotFoundException|NoSuchMethodError|UnsatisfiedLinkError|SerializationException)",
    session_log + "\n" + playback_log,
)


gl_err_pattern = re.compile(
    r"(?:"
    r"[WE]/[^\n]*(?:glError|GL error|0x0?50[0-9a-fA-F]|Too many fragment texture|"
    r"EGL initialize failed|test pattern shader failed|DAG executor initialization failed|"
    r"frame draw/swap failed|ES2 context; DAG executor disabled)"
    r"|[WE]/(?:KinetixRenderThread|KinetixDagExecutor|KinetixTestPattern|KinetixEglCore|KinetixQuadEs3|KinetixRenderStats|KinetixAudioNative)\b[^\n]*"
    r")",
    re.IGNORECASE,
)
gl_warns = gl_err_pattern.findall(session_log + "\n" + playback_log)


recomp = sum(1 for line in playback_log.splitlines() if "KinetixRecomp" in line and "scope=" in line)
frames = [int(m) for m in re.findall(r"frames=(\d+)", playback_log)]
passes = [int(m) for m in re.findall(r"passes=(\d+)", playback_log)]
has_dag_video = any("backend=DAG_VIDEO" in line for line in playback_log.splitlines())


assert not r8_crashes, f"RELEASE_CRASH_FAIL: {r8_crashes[:5]}"
assert not gl_warns, f"GL_ERROR_FAIL: {gl_warns[:5]}"
assert recomp == 0, f"RECOMP_FAIL: steady-state playback KinetixRecomp={recomp}"
assert len(frames) >= 2 and frames[-1] > frames[0], (
    f"PLAYBACK_FRAMES_FAIL: KinetixRenderStats did not advance during steady-state playback: {frames}"
)
assert has_dag_video and passes and max(passes) > 0, (
    f"DAG_EXECUTION_FAIL: expected backend=DAG_VIDEO with passes > 0, got has_dag_video={has_dag_video} passes={passes}"
)
assert 0.0 < pss_mb < 380.0, f"PSS_FAIL: {pss_mb:.1f} MB out of (0, 380)"


metrics = {
    "ttid_ms": ttid_ms,
    "r8_crashes": len(r8_crashes),
    "gl_warns": len(gl_warns),
    "steady_recomp_count": recomp,
    "frames_start": frames[0],
    "frames_end": frames[-1],
    "max_passes": max(passes),
    "pss_mb": round(pss_mb, 1),
}
with open(out_json, "w", encoding="utf-8") as fh:
    json.dump(metrics, fh, indent=2)
print(f"RELEASE_TELEMETRY_PASS: {metrics}")
PY


# ---- 6. 4 Canonical Virtual Displays (Unoccluded Workspaces; Zero uiautomator on VDs) ----
for entry in \
  "05_vd_compact_13x_workspace.png:compact_13x:320x568/160:1.3" \
  "06_vd_landscape_workspace.png:landscape:2340x1080/450:1.0" \
  "07_vd_foldable_workspace.png:foldable:1768x2208/420:1.0" \
  "08_vd_tablet_workspace.png:tablet:2560x1600/320:1.0"; do
  IFS=':' read -r out_name tag geom fscale <<< "$entry"
  adb -s "$PHONE" shell "settings put system font_scale $fscale"
  start_vd_session "$geom" "$tag"
  adb -s "$PHONE" shell am force-stop "$PKG"
  adb -s "$PHONE" shell am start --display "$VD_ID" -W -n "$ACTIVITY" >/dev/null
  sleep 2
  capture_vd_png "$OUT_DIR/screenshots/$out_name"
  cleanup_vd
  if [ "$fscale" != "1.0" ]; then
    adb -s "$PHONE" shell "settings put system font_scale 1.0"
  fi
done
adb -s "$PHONE" shell "settings put system font_scale 1.0"


check_thermal_guard "post_burst"
cleanup_gate_e || exit $?


run_vision_gate
