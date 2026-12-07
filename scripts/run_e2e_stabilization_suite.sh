#!/usr/bin/env bash
# TASK-FIX-006 E2E stabilization harness + STABILIZATION_GREEN_RECEIPT.json.
#
# Steps:
#   1. Static & build gates: dead-wire audit, Python unittests, and (unless
#      --skip-gradle) forbidden-file guard, touched-file ktlint, full Gradle
#      gate, JVM test count from XML reports, 16 KB ELF LOAD alignment check,
#      zipalign -c -P 16 4.
#   2. Non-intrusive device matrix: physical SM-M366B (USB RZCY61Z8TPD or
#      TCP/IP resolved via ro.serialno/ro.product.model) via scrcpy virtual
#      displays, or a running AVD via wm size/density. A sleeping/locked or
#      unplugged phone is recorded SKIPPED_ASLEEP_OR_UNPLUGGED and is NEVER
#      woken or touched.
#   3. Honest receipt: GREEN only when Gradle was not skipped and every
#      static + Gradle + ELF + zipalign + live device visual/logcat check
#      passed; PARTIAL_SKIPPED_GRADLE with --skip-gradle;
#      PARTIAL_PENDING_DEVICE when no unlocked device was available.
set -euo pipefail

RECEIPT_OUT="STABILIZATION_GREEN_RECEIPT.json"
SKIP_GRADLE=0
while [ "$#" -gt 0 ]; do
  case "$1" in
    --skip-gradle) SKIP_GRADLE=1; shift ;;
    --receipt-out)
      if [ "$#" -lt 2 ]; then
        echo "error: --receipt-out needs a value (use --receipt-out <path>)" >&2
        exit 2
      fi
      RECEIPT_OUT="$2"; shift 2 ;;
    --receipt-out=*) RECEIPT_OUT="${1#--receipt-out=}"; shift ;;
    *) echo "unknown arg: $1" >&2; exit 2 ;;
  esac
done

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

LOG_DIR="${LOG_DIR:-/tmp/kinetix-fix-006-logs}"
mkdir -p "$LOG_DIR" "$LOG_DIR/captures"
CAPTURE_DIR="$LOG_DIR/captures"
rm -f "$CAPTURE_DIR"/*.png 2>/dev/null || true

SCRCPY_PID=""
AVD_SERIAL=""
AVD_RESIZED=0
cleanup() {
  if [ -n "${SCRCPY_PID:-}" ]; then
    kill "${SCRCPY_PID:-}" >/dev/null 2>&1 || true
    wait "${SCRCPY_PID:-}" >/dev/null 2>&1 || true
  fi
  if [ -n "${AVD_SERIAL:-}" ] && [ "${AVD_RESIZED:-0}" = "1" ]; then
    adb -s "${AVD_SERIAL:-}" shell wm size reset >/dev/null 2>&1 || true
    adb -s "${AVD_SERIAL:-}" shell wm density reset >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT

echo "=== FIX-006 E2E stabilization suite ==="
echo "repo=$ROOT log_dir=$LOG_DIR skip_gradle=$SKIP_GRADLE receipt=$RECEIPT_OUT"

# ---------------- Step 1: static & build gates ----------------
DEAD_WIRE_COUNT=-1
DEAD_PASS=false
if python3 scripts/audit_dead_wires.py --json-out "$LOG_DIR/dead_wires.json" \
    >"$LOG_DIR/dead_wires.log" 2>&1; then
  DEAD_PASS=true
fi
cat "$LOG_DIR/dead_wires.log" || true
if [ -f "$LOG_DIR/dead_wires.json" ]; then
  DEAD_WIRE_COUNT="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["dead_wire_count"])' "$LOG_DIR/dead_wires.json" 2>/dev/null || echo -1)"
fi

PYTEST_PASS=false
if python3 -m unittest scripts/test_stabilization_scripts.py -v \
    >"$LOG_DIR/python_tests.log" 2>&1; then
  PYTEST_PASS=true
fi
tail -n 20 "$LOG_DIR/python_tests.log" || true

GIT_BASE="${GIT_BASE:-origin/main}"
if ! git rev-parse --verify "${GIT_BASE}^{commit}" >/dev/null 2>&1; then
  GIT_BASE="$(git rev-parse HEAD)"
fi

FORBIDDEN_PASS=false
KTLINT_PASS=false
GRADLE_PASS=false
JVM_TEST_COUNT=0
ELF_PASS=false
ELF_SO_COUNT=0
ZIPALIGN_PASS=false
RELEASE_APK=""

if [ "$SKIP_GRADLE" = "0" ]; then
  # Forbidden-file guard.
  FORBIDDEN_LIST="$(git diff --name-only "$GIT_BASE" -- \
    gradle/libs.versions.toml settings.gradle.kts \
    app/src/main/AndroidManifest.xml \
    core-model/src/main/kotlin/com/kinetix3d/model/ProjectState.kt \
    engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuad.kt \
    engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuadEs3.kt 2>/dev/null || true)"
  if [ -z "$FORBIDDEN_LIST" ]; then
    FORBIDDEN_PASS=true
    echo "forbidden-file guard: PASS (vs $GIT_BASE)"
  else
    echo "forbidden-file guard: FAIL" >&2
    printf '%s\n' "$FORBIDDEN_LIST" >&2
  fi

  # Touched-file ktlint (--relative). Scripts-only changes touch no .kt.
  TOUCHED_KT=""
  while IFS= read -r f; do
    [ -f "$f" ] && TOUCHED_KT="$TOUCHED_KT $f"
  done <<EOF
$(git diff --name-only "$GIT_BASE" -- '*.kt' 2>/dev/null || true)
$(git ls-files --others --exclude-standard -- '*.kt' 2>/dev/null || true)
EOF
  # shellcheck disable=SC2086
  set -- $TOUCHED_KT
  if [ "$#" -eq 0 ]; then
    KTLINT_PASS=true
    echo "ktlint: PASS (no touched .kt files vs $GIT_BASE)"
  else
    KTLINT_BIN=""
    if command -v ktlint >/dev/null 2>&1; then
      KTLINT_BIN="$(command -v ktlint)"
    elif [ -x "$HOME/.cache/check-on-phone/ktlint-1.8.0" ]; then
      KTLINT_BIN="$HOME/.cache/check-on-phone/ktlint-1.8.0"
    fi
    if [ -n "$KTLINT_BIN" ] && "$KTLINT_BIN" --relative "$@" >"$LOG_DIR/ktlint.log" 2>&1; then
      KTLINT_PASS=true
      echo "ktlint: PASS ($# touched files)"
    else
      echo "ktlint: FAIL (see $LOG_DIR/ktlint.log)" >&2
      [ -f "$LOG_DIR/ktlint.log" ] && cat "$LOG_DIR/ktlint.log" || true
    fi
  fi

  echo "=== Gradle gate (test lintDebug assembleDebug assembleRelease) ==="
  if ./gradlew --no-daemon test lintDebug :app:assembleDebug :app:assembleRelease \
      >"$LOG_DIR/gradle.log" 2>&1; then
    GRADLE_PASS=true
  else
    echo "Gradle gate: FAIL (tail of $LOG_DIR/gradle.log)" >&2
    tail -n 60 "$LOG_DIR/gradle.log" >&2 || true
  fi

  JVM_TEST_COUNT="$(python3 - <<'PY'
import glob, sys
import xml.etree.ElementTree as ET
total = 0
for path in glob.glob("**/build/test-results/**/*.xml", recursive=True):
    try:
        root = ET.parse(path).getroot()
    except Exception:
        continue
    if root.tag == "testsuite":
        try:
            total += int(root.get("tests", 0))
        except ValueError:
            pass
print(total)
PY
)"
  echo "jvm_test_count=$JVM_TEST_COUNT"

  RELEASE_APK="$(ls -1 app/build/outputs/apk/release/*.apk 2>/dev/null | head -n 1 || true)"
  if [ -n "$RELEASE_APK" ] && [ -f "$RELEASE_APK" ]; then
    if python3 - "$RELEASE_APK" "$LOG_DIR/elf_check.json" <<'PY'
import json, struct, sys, zipfile
apk, out_path = sys.argv[1], sys.argv[2]
count = 0
all16k = True
details = []
with zipfile.ZipFile(apk) as zf:
    for name in zf.namelist():
        if not (name.startswith("lib/") and name.endswith(".so")):
            continue
        data = zf.read(name)
        if len(data) < 64 or data[:4] != b"\x7fELF" or data[4] != 2:
            continue
        count += 1
        e_phoff = struct.unpack("<Q", data[32:40])[0]
        e_phentsize, e_phnum = struct.unpack("<HH", data[54:58])
        ok = True
        for i in range(e_phnum):
            off = e_phoff + i * e_phentsize
            if off + 56 > len(data):
                break
            p_type = struct.unpack("<I", data[off:off + 4])[0]
            p_align = struct.unpack("<Q", data[off + 48:off + 56])[0]
            if p_type == 1 and p_align < 16384:
                ok = False
        details.append({"so": name, "elf64": True, "align16k": ok})
        if not ok:
            all16k = False
result = {"so_count_64bit": count, "pass": bool(count >= 10 and all16k), "details": details}
json.dump(result, open(out_path, "w"), indent=2)
print(json.dumps(result))
sys.exit(0 if result["pass"] else 1)
PY
then
      ELF_PASS=true
    fi
    ELF_SO_COUNT="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["so_count_64bit"])' "$LOG_DIR/elf_check.json" 2>/dev/null || echo 0)"
    echo "16K ELF: pass=$ELF_PASS so_count=$ELF_SO_COUNT ($LOG_DIR/elf_check.json)"

    ZIPALIGN_BIN=""
    if command -v zipalign >/dev/null 2>&1; then
      ZIPALIGN_BIN="$(command -v zipalign)"
    else
      ZIPALIGN_BIN="$(ls -1 "$HOME"/Android/Sdk/build-tools/*/zipalign 2>/dev/null | sort -V | tail -n 1 || true)"
    fi
    if [ -n "$ZIPALIGN_BIN" ] && "$ZIPALIGN_BIN" -c -P 16 4 "$RELEASE_APK" \
        >"$LOG_DIR/zipalign.log" 2>&1; then
      ZIPALIGN_PASS=true
      echo "zipalign -c -P 16 4: PASS"
    else
      echo "zipalign -c -P 16 4: FAIL" >&2
      cat "$LOG_DIR/zipalign.log" >&2 2>/dev/null || true
    fi
  else
    echo "16K ELF / zipalign: FAIL (no release APK found)" >&2
  fi
fi

# ---------------- Step 2: device matrix (non-intrusive) ----------------
DEVICE_EXECUTED=false
DEVICE_SERIAL=""
DEVICE_STATUS="NO_DEVICE_ATTACHED"
VISUAL_PASS=false
LOGCAT_PASS=false
VISUAL_JSON="$LOG_DIR/visual_check.json"
rm -f "$VISUAL_JSON" || true

resolve_physical_serial() {
  local serial model serialno
  serial="$(adb devices 2>/dev/null | awk 'NR>1 && $2=="device" {print $1; exit}' || true)"
  # Prefer an exact SM-M366B / RZCY61Z8TPD match across all attached devices.
  for s in $(adb devices 2>/dev/null | awk 'NR>1 && $2=="device" {print $1}'); do
    model="$(adb -s "$s" shell getprop ro.product.model 2>/dev/null | tr -d '\r' || true)"
    serialno="$(adb -s "$s" shell getprop ro.serialno 2>/dev/null | tr -d '\r' || true)"
    case "$s" in emulator-*) continue ;; esac
    if [ "${serialno:-}" = "RZCY61Z8TPD" ] || [ "${model:-}" = "SM-M366B" ]; then
      printf '%s' "$s"
      return 0
    fi
  done
  printf '%s' "$serial"
}

PHYS_SERIAL="$(resolve_physical_serial || true)"
DEBUG_APK="app/build/outputs/apk/debug/app-debug.apk"

check_logcat() {
  local serial="$1"
  adb -s "$serial" logcat -d >"$LOG_DIR/logcat.txt" 2>/dev/null || true
  python3 - "$LOG_DIR/logcat.txt" "$LOG_DIR/logcat_check.json" <<'PY'
import json, sys
raw = open(sys.argv[1], "rb").read()
text = raw.decode("utf-8", errors="replace")
fatal = text.count("FATAL EXCEPTION")
media_fail = text.count("Could not initialize media pipeline")
result = {
    "fatal_exception_count": fatal,
    "media_pipeline_failure_count": media_fail,
    "pass": fatal == 0 and media_fail == 0,
}
json.dump(result, open(sys.argv[2], "w"), indent=2)
print(json.dumps(result))
sys.exit(0 if result["pass"] else 1)
PY
}

run_visual_check() {
  if python3 scripts/check_ui_screenshots.py "$CAPTURE_DIR" \
      --json-out "$VISUAL_JSON" >"$LOG_DIR/visual_check.log" 2>&1; then
    # Require captures from the form-factor matrix (no silent empty pass).
    local checked
    checked="$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["checked_count"])' "$VISUAL_JSON" 2>/dev/null || echo 0)"
    if [ "${checked:-0}" -ge 5 ]; then
      VISUAL_PASS=true
    else
      echo "visual check: only $checked captures (expected 5 form factors)" >&2
    fi
  fi
  cat "$LOG_DIR/visual_check.log" 2>/dev/null || true
}

FORMS="1080x2340/450 2340x1080/450 1812x2176/420 2560x1600/320 1920x1080/240"

if [ -n "${PHYS_SERIAL:-}" ]; then
  MODEL="$(adb -s "$PHYS_SERIAL" shell getprop ro.product.model 2>/dev/null | tr -d '\r' || true)"
  if [ "${MODEL:-}" = "SM-M366B" ]; then
    WAKE="$(adb -s "$PHYS_SERIAL" shell dumpsys power 2>/dev/null | grep -E 'mWakefulness=' | head -n 1 || true)"
    LOCKED="$(adb -s "$PHYS_SERIAL" shell dumpsys window windows 2>/dev/null | grep -E 'isKeyguardShowing=true|mDreamingLockscreen=true' | head -n 1 || true)"
    echo "phone $PHYS_SERIAL wake='$WAKE' locked='$LOCKED'"
    if printf '%s' "$WAKE" | grep -qE 'Asleep|Dozing'; then
      DEVICE_STATUS="SKIPPED_ASLEEP_OR_UNPLUGGED"
    elif [ -n "${LOCKED:-}" ]; then
      DEVICE_STATUS="SKIPPED_ASLEEP_OR_UNPLUGGED"
    else
      DEVICE_EXECUTED=true
      DEVICE_SERIAL="$PHYS_SERIAL"
      DEVICE_STATUS="EXECUTED"
      if [ -f "$DEBUG_APK" ]; then
        echo "installing $DEBUG_APK on $PHYS_SERIAL ..."
        adb -s "$PHYS_SERIAL" install -r "$DEBUG_APK" >"$LOG_DIR/adb_install.log" 2>&1 || true
        cat "$LOG_DIR/adb_install.log" || true
        for form in $FORMS; do
          size="${form%%/*}"
          w="${size%x*}"
          h="${size##*x}"
          dpi="${form##*/}"
          echo "--- scrcpy virtual display $size/$dpi ---"
          scrcpy -s "$PHYS_SERIAL" --new-display="$size/$dpi" --no-audio --no-control --max-fps=60 \
            >"$LOG_DIR/scrcpy_$size.log" 2>&1 &
          SCRCPY_PID=$!
          SF_VD_ID=""
          for _ in 1 2 3 4 5 6 7 8 9 10; do
            SF_VD_ID="$(adb -s "$PHYS_SERIAL" shell dumpsys SurfaceFlinger --display-id 2>/dev/null | awk '/scrcpy/ {print $2; exit}' || true)"
            SF_VD_ID="$(printf '%s' "${SF_VD_ID:-}" | tr -d '\r')"
            [ -n "${SF_VD_ID:-}" ] && break
            sleep 2
          done
          echo "SF_VD_ID=${SF_VD_ID:-<none>} scrcpy_pid=${SCRCPY_PID:-}"
          if [ -n "${SF_VD_ID:-}" ]; then
            # am start --display wants the Android display id (scrcpy logs
            # "New display: WxH/DPI (id=<n>)"), not the SurfaceFlinger id.
            ANDROID_VD_ID="$(grep -Eo '\(id=[0-9]+\)' "$LOG_DIR/scrcpy_$size.log" 2>/dev/null | head -n 1 | tr -dc '0-9' || true)"
            echo "ANDROID_VD_ID=${ANDROID_VD_ID:-<none>}"
            if [ -n "${ANDROID_VD_ID:-}" ]; then
              adb -s "$PHYS_SERIAL" shell am start --display "$ANDROID_VD_ID" -n com.kinetix3d.studio/.MainActivity \
                >"$LOG_DIR/am_start_$size.log" 2>&1 || true
            else
              adb -s "$PHYS_SERIAL" shell am start --display "$SF_VD_ID" -n com.kinetix3d.studio/.MainActivity \
                >"$LOG_DIR/am_start_$size.log" 2>&1 || true
            fi
            sleep 4
            if adb -s "$PHYS_SERIAL" shell screencap -d "$SF_VD_ID" -p "/sdcard/fix006_$size.png" \
                >"$LOG_DIR/screencap_$size.log" 2>&1; then
              adb -s "$PHYS_SERIAL" pull "/sdcard/fix006_$size.png" "$CAPTURE_DIR/phone_$size.png" \
                >>"$LOG_DIR/screencap_$size.log" 2>&1 || true
            else
              echo "screencap failed for $size; trying screenrecord+ffmpeg fallback" >&2
              cat "$LOG_DIR/screencap_$size.log" >&2 2>/dev/null || true
              adb -s "$PHYS_SERIAL" shell screenrecord --size "$size" --time-limit 3 "/sdcard/fix006_$size.mp4" \
                >>"$LOG_DIR/screencap_$size.log" 2>&1 || true
              adb -s "$PHYS_SERIAL" pull "/sdcard/fix006_$size.mp4" "$LOG_DIR/fix006_$size.mp4" \
                >>"$LOG_DIR/screencap_$size.log" 2>&1 || true
              if [ -f "$LOG_DIR/fix006_$size.mp4" ]; then
                ffmpeg -y -i "$LOG_DIR/fix006_$size.mp4" -frames:v 1 "$CAPTURE_DIR/phone_$size.png" \
                  >>"$LOG_DIR/screencap_$size.log" 2>&1 || true
              fi
            fi
          else
            echo "no scrcpy virtual display id resolved for $size" >&2
            cat "$LOG_DIR/scrcpy_$size.log" >&2 2>/dev/null || true
          fi
          if [ -n "${SCRCPY_PID:-}" ]; then
            kill "${SCRCPY_PID:-}" >/dev/null 2>&1 || true
            wait "${SCRCPY_PID:-}" >/dev/null 2>&1 || true
            SCRCPY_PID=""
          fi
          sleep 1
        done
        if check_logcat "$PHYS_SERIAL"; then
          LOGCAT_PASS=true
        fi
        run_visual_check
      else
        DEVICE_STATUS="EXECUTED_NO_DEBUG_APK"
        echo "device present but $DEBUG_APK missing; cannot install" >&2
      fi
    fi
  fi
fi

if [ "$DEVICE_EXECUTED" = "false" ]; then
  AVD_CANDIDATE="$(adb devices 2>/dev/null | awk 'NR>1 && $2=="device" && $1 ~ /^emulator-/ {print $1; exit}' || true)"
  if [ -n "${AVD_CANDIDATE:-}" ]; then
    AVD_SERIAL="$AVD_CANDIDATE"
    echo "no usable physical phone; using running AVD $AVD_SERIAL"
    if [ -f "$DEBUG_APK" ]; then
      DEVICE_EXECUTED=true
      DEVICE_SERIAL="$AVD_SERIAL"
      DEVICE_STATUS="EXECUTED_AVD"
      AVD_RESIZED=1
      adb -s "$AVD_SERIAL" install -r "$DEBUG_APK" >"$LOG_DIR/adb_install_avd.log" 2>&1 || true
      adb -s "$AVD_SERIAL" shell am start -n com.kinetix3d.studio/.MainActivity \
        >"$LOG_DIR/am_start_avd.log" 2>&1 || true
      for form in $FORMS; do
        size="${form%%/*}"
        dpi="${form##*/}"
        adb -s "$AVD_SERIAL" shell wm size "$size" >/dev/null 2>&1 || true
        adb -s "$AVD_SERIAL" shell wm density "$dpi" >/dev/null 2>&1 || true
        sleep 3
        adb -s "$AVD_SERIAL" shell am start -n com.kinetix3d.studio/.MainActivity \
          >/dev/null 2>&1 || true
        sleep 2
        adb -s "$AVD_SERIAL" shell screencap -p "/sdcard/fix006_avd_$size.png" \
          >"$LOG_DIR/screencap_avd_$size.log" 2>&1 || true
        adb -s "$AVD_SERIAL" pull "/sdcard/fix006_avd_$size.png" "$CAPTURE_DIR/avd_$size.png" \
          >>"$LOG_DIR/screencap_avd_$size.log" 2>&1 || true
      done
      if check_logcat "$AVD_SERIAL"; then
        LOGCAT_PASS=true
      fi
      run_visual_check
    else
      DEVICE_STATUS="AVD_PRESENT_NO_DEBUG_APK"
    fi
  elif [ "$DEVICE_STATUS" = "NO_DEVICE_ATTACHED" ]; then
    DEVICE_STATUS="SKIPPED_ASLEEP_OR_UNPLUGGED"
    if [ -z "${PHYS_SERIAL:-}" ]; then
      DEVICE_STATUS="NO_DEVICE_ATTACHED"
    fi
  fi
fi

# ---------------- Step 3: receipt ----------------
GATES_PASSED="["
add_gate() {
  if [ "$GATES_PASSED" != "[" ]; then GATES_PASSED="$GATES_PASSED, "; fi
  GATES_PASSED="$GATES_PASSED\"$1\""
}
[ "$DEAD_PASS" = "true" ] && add_gate "dead_wires" || true
[ "$PYTEST_PASS" = "true" ] && add_gate "python_unittests" || true
[ "$FORBIDDEN_PASS" = "true" ] && add_gate "forbidden_files" || true
[ "$KTLINT_PASS" = "true" ] && add_gate "ktlint" || true
[ "$GRADLE_PASS" = "true" ] && add_gate "gradle" || true
[ "$ELF_PASS" = "true" ] && add_gate "elf16k" || true
[ "$ZIPALIGN_PASS" = "true" ] && add_gate "zipalign" || true
[ "$VISUAL_PASS" = "true" ] && add_gate "device_visual" || true
[ "$LOGCAT_PASS" = "true" ] && add_gate "logcat" || true
GATES_PASSED="$GATES_PASSED]"

ALL_BUT_DEVICE=true
for v in "$DEAD_PASS" "$PYTEST_PASS" "$FORBIDDEN_PASS" "$KTLINT_PASS" "$GRADLE_PASS" "$ELF_PASS" "$ZIPALIGN_PASS"; do
  [ "$v" = "true" ] || ALL_BUT_DEVICE=false
done

if [ "$SKIP_GRADLE" = "1" ]; then
  STATUS="PARTIAL_SKIPPED_GRADLE"
elif [ "$ALL_BUT_DEVICE" = "true" ] && [ "$DEVICE_EXECUTED" = "false" ]; then
  STATUS="PARTIAL_PENDING_DEVICE"
elif [ "$ALL_BUT_DEVICE" = "true" ] && [ "$VISUAL_PASS" = "true" ] && [ "$LOGCAT_PASS" = "true" ]; then
  STATUS="GREEN"
else
  STATUS="FAIL"
fi

COMMIT_SHA="$(git rev-parse HEAD)"
TIMESTAMP_UTC="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
VISUAL_RESULTS="[]"
if [ -f "$VISUAL_JSON" ]; then
  VISUAL_RESULTS="$(python3 -c 'import json,sys; print(json.dumps(json.load(open(sys.argv[1]))["results"]))' "$VISUAL_JSON" 2>/dev/null || echo '[]')"
fi

RECEIPT_ABS="$RECEIPT_OUT"
case "$RECEIPT_ABS" in
  /*) ;;
  *) RECEIPT_ABS="$ROOT/$RECEIPT_OUT" ;;
esac
mkdir -p "$(dirname "$RECEIPT_ABS")"
export COMMIT_SHA TIMESTAMP_UTC DEAD_WIRE_COUNT GRADLE_PASS JVM_TEST_COUNT
export ELF_PASS ELF_SO_COUNT ZIPALIGN_PASS DEVICE_EXECUTED DEVICE_SERIAL DEVICE_STATUS
export VISUAL_RESULTS GATES_PASSED STATUS SKIP_GRADLE VISUAL_PASS LOGCAT_PASS DEAD_PASS PYTEST_PASS
python3 - "$RECEIPT_ABS" <<'PY'
import json, os, sys
receipt = {
    "commit_sha": os.environ["COMMIT_SHA"],
    "timestamp_utc": os.environ["TIMESTAMP_UTC"],
    "dead_wire_count": int(os.environ["DEAD_WIRE_COUNT"]),
    "gradle_pass": os.environ["GRADLE_PASS"] == "true",
    "jvm_test_count": int(os.environ["JVM_TEST_COUNT"]),
    "elf16k_pass": os.environ["ELF_PASS"] == "true",
    "elf16k_so_count": int(os.environ["ELF_SO_COUNT"]),
    "zipalign_pass": os.environ["ZIPALIGN_PASS"] == "true",
    "device_executed": os.environ["DEVICE_EXECUTED"] == "true",
    "device_serial": os.environ.get("DEVICE_SERIAL") or None,
    "device_status": os.environ.get("DEVICE_STATUS", ""),
    "visual_check_results": json.loads(os.environ.get("VISUAL_RESULTS") or "[]"),
    "visual_pass": os.environ.get("VISUAL_PASS") == "true",
    "logcat_pass": os.environ.get("LOGCAT_PASS") == "true",
    "python_tests_pass": os.environ.get("PYTEST_PASS") == "true",
    "skip_gradle": os.environ.get("SKIP_GRADLE") == "1",
    "gates_passed": json.loads(os.environ.get("GATES_PASSED") or "[]"),
    "status": os.environ["STATUS"],
}
out = sys.argv[1]
with open(out, "w", encoding="utf-8") as fh:
    json.dump(receipt, fh, indent=2)
    fh.write("\n")
print(json.dumps(receipt, indent=2))
PY

echo "receipt written: $RECEIPT_ABS status=$STATUS"
# Honest exit: non-GREEN honest partials still emit the receipt; fail only on FAIL.
if [ "$STATUS" = "FAIL" ]; then
  exit 1
fi
exit 0
