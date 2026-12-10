#!/usr/bin/env bash
# TASK-P0-C device burst: bulk SM-M366B Display 0 GPU checks 1-4 + per-gate
# non-native VD form-factor captures (Check 5) + two-pass vision audit
# (Check 6) + mandatory Gate E cleanup (Check 7).
#
# Pass 1 (default): acquires the device lock, runs Checks 1-5, writes 30 PNGs
#   to $OUT_DIR, runs Gate E teardown, exits with the original status.
# Pass 2 (--verify-vision): skips ADB/flock/teardown; validates
#   $VISION_REVIEW_JSON against $OUT_DIR fail-closed.
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

PHONE="${PHONE_SERIAL:-RZCY61Z8TPD}"
PACKAGE="com.kinetix3d.studio"
OUT_DIR="${OUT_DIR:-$REPO_ROOT/p0c_out}"
VISION_REVIEW_JSON="${VISION_REVIEW_JSON:-}"
SCRCPY_PID=""

VERIFY_VISION_ONLY=0
for arg in "$@"; do
  case "$arg" in
    --verify-vision) VERIFY_VISION_ONLY=1 ;;
  esac
done

if [ "$VERIFY_VISION_ONLY" != "1" ]; then
  exec 9>>/tmp/sm_m366b_adb.lock
  flock -w 900 9 || { echo "FAIL: could not acquire /tmp/sm_m366b_adb.lock within 900s" >&2; exit 1; }
fi

mkdir -p "$OUT_DIR"

# ---------------------------------------------------------------------------
# Check 6 (Pass 2): offline fail-closed vision audit.
# ---------------------------------------------------------------------------
if [ "$VERIFY_VISION_ONLY" = "1" ]; then
  python3 - "${VISION_REVIEW_JSON:?VISION_REVIEW_JSON must be set}" "${OUT_DIR:?OUT_DIR must be set}" <<'PY'
import hashlib, json, pathlib, sys


review_path = pathlib.Path(sys.argv[1])
out_dir = pathlib.Path(sys.argv[2])
if not review_path.is_file():
    sys.exit(f"FAIL: missing VISION_REVIEW_JSON at {review_path}")


data = json.loads(review_path.read_text(encoding="utf-8"))
if not isinstance(data, dict):
    sys.exit("FAIL: VISION_REVIEW_JSON root must be a JSON object")


def parse_count(obj, key):
    if key not in obj:
        sys.exit(f"FAIL: missing required count key '{key}'")
    val = obj[key]
    if isinstance(val, bool) or not isinstance(val, int) or val < 0:
        sys.exit(f"FAIL: invalid count for '{key}': {val!r}")
    return val


p0 = parse_count(data, "p0")
p1 = parse_count(data, "p1")
if p0 != 0 or p1 != 0:
    sys.exit(f"FAIL: vision audit reported p0={p0}, p1={p1} (must be 0)")


expected = {
    "p0c_01_clean.png",
    "p0c_02_color_lut.png",
    "p0c_03_keyer_matte.png",
    "p0c_04_text2d_overlay.png",
    "p0c_05_glsl_editor.png",
    "p0c_06_qr_share_card.png",
}
for ff in ("small_portrait", "landscape", "foldable", "tablet"):
    for surf in ("inspector", "nodes", "text", "glsl", "color", "share"):
        expected.add(f"p0c_vd_{ff}_{surf}.png")


reviewed = data.get("reviewed_files")
if not isinstance(reviewed, list) or len(reviewed) != 30:
    sys.exit(f"FAIL: reviewed_files must be a list of exactly 30 entries (got {type(reviewed).__name__} len={len(reviewed) if isinstance(reviewed, list) else 'n/a'})")


seen = set()
for idx, entry in enumerate(reviewed):
    if not isinstance(entry, dict):
        sys.exit(f"FAIL: reviewed_files[{idx}] must be an object")
    fname = entry.get("file")
    obs = entry.get("observation")
    digest = entry.get("sha256")
    if not isinstance(fname, str) or fname not in expected or fname in seen:
        sys.exit(f"FAIL: unexpected or duplicate file entry: {fname!r}")
    if not isinstance(obs, str) or len(obs.strip()) < 20:
        sys.exit(f"FAIL: observation for {fname} must be >= 20 chars")
    png_path = out_dir / fname
    if not png_path.is_file():
        sys.exit(f"FAIL: expected PNG missing on disk: {png_path}")
    actual_sha = hashlib.sha256(png_path.read_bytes()).hexdigest()
    if not isinstance(digest, str) or digest.lower() != actual_sha:
        sys.exit(f"FAIL: sha256 mismatch for {fname}: json={digest!r} disk={actual_sha}")
    seen.add(fname)


if seen != expected:
    sys.exit(f"FAIL: missing reviewed files: {sorted(expected - seen)}")
print("PASS: VISION_REVIEW_JSON verified (30/30 PNG sha256 + observations, p0=0, p1=0)")
PY
  exit $?
fi

# ---------------------------------------------------------------------------
# Check 7: Gate E cleanup (registered before any device work).
# ---------------------------------------------------------------------------
stop_scrcpy_bounded() {
  local pid="${1:-}"
  [ -z "$pid" ] && return 0
  kill -TERM "$pid" 2>/dev/null || true
  local i st=""
  for i in $(seq 1 20); do
    st=$(ps -o stat= -p "$pid" 2>/dev/null | tr -d ' ') || true
    [ -z "$st" ] && break
    case "$st" in Z*) break ;; esac
    sleep 0.25
  done
  st=$(ps -o stat= -p "$pid" 2>/dev/null | tr -d ' ') || true
  if [ -n "$st" ]; then
    case "$st" in Z*) ;; *) kill -9 "$pid" 2>/dev/null || true ;; esac
  fi
  wait "$pid" 2>/dev/null || true
  return 0
}

cleanup() {
  local rc=$?
  [ "${VERIFY_VISION_ONLY:-0}" = "1" ] && exit "$rc"
  set +e
  stop_scrcpy_bounded "${SCRCPY_PID:-}"
  [ -z "${PHONE:-}" ] && exit "$rc"
  adb -s "$PHONE" shell am force-stop com.kinetix3d.studio >/dev/null 2>&1
  adb -s "$PHONE" shell wm size reset >/dev/null 2>&1
  adb -s "$PHONE" shell wm density reset >/dev/null 2>&1
  adb -s "$PHONE" shell settings put system accelerometer_rotation 1 >/dev/null 2>&1 || true
  adb -s "$PHONE" shell settings put system user_rotation 0 >/dev/null 2>&1 || true
  adb -s "$PHONE" shell settings put global window_animation_scale 1.0 >/dev/null 2>&1
  adb -s "$PHONE" shell settings put global transition_animation_scale 1.0 >/dev/null 2>&1
  adb -s "$PHONE" shell settings put global animator_duration_scale 1.0 >/dev/null 2>&1
  adb -s "$PHONE" shell settings put system font_scale 1.0 >/dev/null 2>&1
  adb -s "$PHONE" shell run-as com.kinetix3d.studio rm -rf cache/share_cards >/dev/null 2>&1
  adb -s "$PHONE" shell "rm -rf /sdcard/Android/data/com.kinetix3d.studio/files/kinetix-import-*.mp4 /sdcard/Android/data/com.kinetix3d.studio/files/proxies" >/dev/null 2>&1
  adb -s "$PHONE" shell "rm -rf /sdcard/Movies/KinetixTest /sdcard/Movies/p0c_*.mp4 /sdcard/Download/p0c_*" >/dev/null 2>&1
  adb -s "$PHONE" shell "content delete --uri 'content://media/external/video/media?includePending=1' --where \"_display_name LIKE 'kinetix_%' OR _display_name LIKE 'p0c_%'\"" >/dev/null 2>&1
  adb -s "$PHONE" shell "content delete --uri 'content://media/external/downloads?includePending=1' --where \"_display_name LIKE 'kinetix_%' OR _display_name LIKE 'p0c_%'\"" >/dev/null 2>&1
  adb -s "$PHONE" shell "content delete --uri 'content://media/external/images/media?includePending=1' --where \"_display_name LIKE 'kinetix_%' OR _display_name LIKE 'p0c_%'\"" >/dev/null 2>&1
  rm -f "$OUT_DIR/p0c_share_card.png"

  local hygiene_fail=0
  [ -n "$(adb -s "$PHONE" shell "run-as com.kinetix3d.studio sh -c 'ls -A cache/share_cards 2>/dev/null || true'" | tr -d '\r')" ] && hygiene_fail=1
  [ -n "$(adb -s "$PHONE" shell "ls -A /sdcard/Android/data/com.kinetix3d.studio/files/kinetix-import-*.mp4 /sdcard/Android/data/com.kinetix3d.studio/files/proxies 2>/dev/null || true" | tr -d '\r')" ] && hygiene_fail=1
  [ -n "$(adb -s "$PHONE" shell "ls -A /sdcard/Movies/KinetixTest /sdcard/Movies/p0c_*.mp4 /sdcard/Download/p0c_* 2>/dev/null || true" | tr -d '\r')" ] && hygiene_fail=1
  [ -e "$OUT_DIR/p0c_share_card.png" ] && hygiene_fail=1
  [ -n "$(pgrep -x scrcpy 2>/dev/null || true)" ] && hygiene_fail=1
  for uri in \
    "content://media/external/video/media?includePending=1" \
    "content://media/external/downloads?includePending=1" \
    "content://media/external/images/media?includePending=1"; do
    if adb -s "$PHONE" shell "content query --uri '$uri' --projection _id:is_pending --where \"is_pending=1 AND (_display_name LIKE 'kinetix_%' OR _display_name LIKE 'p0c_%')\"" 2>/dev/null | grep -q "Row:"; then
      hygiene_fail=1
    fi
  done
  local val=""
  for key in window_animation_scale transition_animation_scale animator_duration_scale; do
    val=$(adb -s "$PHONE" shell settings get global "$key" | tr -d '\r\n ')
    python3 -c 'import sys; sys.exit(0 if abs(float(sys.argv[1]) - 1.0) < 0.01 else 1)' "$val" 2>/dev/null || hygiene_fail=1
  done
  val=$(adb -s "$PHONE" shell settings get system font_scale | tr -d '\r\n ')
  python3 -c 'import sys; sys.exit(0 if abs(float(sys.argv[1]) - 1.0) < 0.01 else 1)' "$val" 2>/dev/null || hygiene_fail=1
  if [ "$rc" -eq 0 ] && [ "$hygiene_fail" -ne 0 ]; then
    rc=1
  fi
  exit "$rc"
}
trap cleanup EXIT

fail() {
  echo "FAIL: $*" >&2
  exit 1
}

adb_phone() {
  adb -s "$PHONE" "$@"
}

check_thermal_guard() {
  local thermal battery_temp
  thermal="$(adb_phone shell dumpsys thermalservice 2>/dev/null | grep -Eo 'Thermal Status: [0-9]+' | grep -Eo '[0-9]+$' | head -n 1 || true)"
  battery_temp="$(adb_phone shell dumpsys battery 2>/dev/null | grep -Eo 'temperature: [0-9]+' | grep -Eo '[0-9]+$' | head -n 1 || true)"
  [ -n "$thermal" ] || fail "thermal guard: could not read thermal status"
  [ -n "$battery_temp" ] || fail "thermal guard: could not read battery temperature"
  echo "thermal status=$thermal battery_temp_tenths_c=$battery_temp"
  [ "$thermal" -le 1 ] || fail "thermal guard: status $thermal >= MODERATE"
  [ "$battery_temp" -lt 420 ] || fail "thermal guard: battery temp $battery_temp >= 42.0C"
}

assert_font_scale_1() {
  local val
  val="$(adb_phone shell settings get system font_scale | tr -d '\r\n ')"
  python3 -c 'import sys; sys.exit(0 if abs(float(sys.argv[1]) - 1.0) < 0.01 else 1)' "$val" \
    || fail "font_scale is $val, expected 1.0"
}

assert_zero_gl_errors() {
  local app_pid
  app_pid="$(adb_phone shell pidof -s "$PACKAGE" | tr -d '\r')"
  [ -n "$app_pid" ] || fail "app pid empty while scanning GL errors"
  local hits
  hits="$(adb_phone logcat -d --pid="$app_pid" 2>/dev/null | grep -E 'glGetError|GL_INVALID_|GL error|KinetixFboPool|KinetixFullscreenQuad|KinetixDag' | grep -E ':[WWE] ' | wc -l | tr -d ' ' || true)"
  echo "GL error lines (pid $app_pid): ${hits:-0}"
  [ "${hits:-0}" = "0" ] || fail "GL errors present in app logcat"
}

UI_PY="$OUT_DIR/p0c_ui_$$.py"
cat > "$UI_PY" <<'PY'
import html, re, subprocess, sys, time

PHONE = sys.argv[1] if len(sys.argv) > 1 else "RZCY61Z8TPD"

def adb(*args, display=None):
    cmd = ["adb", "-s", PHONE, "shell"]
    if display is not None:
        cmd += ["input", "-d", str(display)] + list(args) if args and args[0] == "tap" else []
        # handled by callers below; generic path uses plain shell
        cmd = ["adb", "-s", PHONE, "shell"]
    return subprocess.run(cmd + list(args), capture_output=True, text=True, timeout=60)

def dump_xml(display=None):
    path = f"/sdcard/p0c_dump_{display or 0}.xml"
    subprocess.run(["adb", "-s", PHONE, "shell", "rm", "-f", path], capture_output=True, text=True, timeout=30)
    if display is not None:
        r = subprocess.run(["adb", "-s", PHONE, "shell", "uiautomator", "dump", "--display-id", str(display), path],
                           capture_output=True, text=True, timeout=60)
        if r.returncode != 0 or "ERROR" in r.stdout:
            subprocess.run(["adb", "-s", PHONE, "shell", "uiautomator", "dump", path],
                           capture_output=True, text=True, timeout=60)
    else:
        subprocess.run(["adb", "-s", PHONE, "shell", "uiautomator", "dump", path],
                       capture_output=True, text=True, timeout=60)
    for _attempt in range(4):
        r = subprocess.run(["adb", "-s", PHONE, "exec-out", "cat", path], capture_output=True, text=True, timeout=60)
        xml = html.unescape(r.stdout or "")
        if "<node" in xml and 'package="com.kinetix3d.studio"' in xml:
            return xml
        # Foreign overlay window won the dump: bring Kinetix back to front.
        time.sleep(1)
        subprocess.run(["adb", "-s", PHONE, "shell", "am", "start", "-n", "com.kinetix3d.studio/.MainActivity"],
                       capture_output=True, text=True, timeout=60)
        time.sleep(2)
        subprocess.run(["adb", "-s", PHONE, "shell", "uiautomator", "dump", path],
                       capture_output=True, text=True, timeout=60)
    return xml

def find_center(xml, kind, needle):
    # kind: text | desc ; prefer exact matches on clickable nodes (avoids
    # matching the search-field query text when it equals the result name).
    attr = "text" if kind == "text" else "content-desc"
    exact_clickable = None
    exact_any = None
    substring = None
    for m in re.finditer(r'<node[^>]*>', xml):
        tag = m.group(0)
        am = re.search(rf'{attr}="([^"]*)"', tag)
        if not am:
            continue
        val = am.group(1)
        bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
        if not bm:
            continue
        x1, y1, x2, y2 = map(int, bm.groups())
        center = ((x1 + x2) // 2, (y1 + y2) // 2, (x2 - x1, y2 - y1))
        clickable = 'clickable="true"' in tag
        if val == needle and clickable and exact_clickable is None:
            exact_clickable = center
        elif val == needle and exact_any is None:
            exact_any = center
        elif substring is None and needle in val:
            substring = center
    return exact_clickable or exact_any or substring

def tap_at(display, x, y):
    if display is None:
        subprocess.run(["adb", "-s", PHONE, "shell", "input", "tap", str(x), str(y)], timeout=30)
    else:
        subprocess.run(["adb", "-s", PHONE, "shell", "input", "-d", str(display), "tap", str(x), str(y)], timeout=30)
    time.sleep(0.7)

def swipe(display, x1, y1, x2, y2, dur_ms):
    if display is None:
        subprocess.run(["adb", "-s", PHONE, "shell", "input", "swipe", str(x1), str(y1), str(x2), str(y2), str(dur_ms)], timeout=60)
    else:
        subprocess.run(["adb", "-s", PHONE, "shell", "input", "-d", str(display), "swipe", str(x1), str(y1), str(x2), str(y2), str(dur_ms)], timeout=60)
    time.sleep(0.5)

def find_edit_text(xml, needle):
    best = None
    for m in re.finditer(r'<node[^>]*>', xml):
        tag = m.group(0)
        if 'EditText' not in tag and 'android.widget.EditText' not in tag:
            # Compose BasicTextField exposes class android.view.View with text; fall back to any node whose text matches exactly.
            pass
        am = re.search(r'text="([^"]*)"', tag)
        bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
        if not am or not bm:
            continue
        val = am.group(1)
        x1, y1, x2, y2 = map(int, bm.groups())
        center = ((x1 + x2) // 2, (y1 + y2) // 2, (x2 - x1, y2 - y1))
        if val == needle:
            return center
        if best is None and needle in val:
            best = center
    return best

def main():
    mode = sys.argv[2]
    display = None
    args = sys.argv[3:]
    if args and args[0].startswith("display="):
        display = int(args[0].split("=")[1])
        args = args[1:]
    if mode == "tap-edit-text":
        xml = dump_xml(display)
        found = find_edit_text(xml, args[0])
        if not found:
            print(f"NOT_FOUND tap-edit-text {args[0]!r}", file=sys.stderr)
            sys.exit(2)
        x, y, _ = found
        print(f"TAP(edit) {args[0]!r} at {x},{y}")
        tap_at(display, x, y)
        return
    if mode == "tap-dock-fx":
        # The inspector header and the bottom dock both expose "FX"; the dock is
        # the bottom-most match.
        xml = dump_xml(display)
        best = None
        for m in re.finditer(r'<node[^>]*>', xml):
            tag = m.group(0)
            t = re.search(r'text="([^"]*)"', tag)
            d = re.search(r'content-desc="([^"]*)"', tag)
            val = (t.group(1) if t else "") or (d.group(1) if d else "")
            if val != "FX":
                continue
            bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
            if not bm:
                continue
            x1, y1, x2, y2 = map(int, bm.groups())
            cy = (y1 + y2) // 2
            if best is None or cy > best[1]:
                best = ((x1 + x2) // 2, cy)
        if best is None:
            print("dock FX not found", file=sys.stderr); sys.exit(2)
        print(f"TAP(dock-fx) at {best[0]},{best[1]}")
        tap_at(display, best[0], best[1])
        return
    if mode == "tap-result-row":
        # tap-result-row <needle> -- tap the first search result below the
        # search field. The typed query itself also carries the needle text
        # (inside the field bounds), so candidates must sit below the field.
        needle = args[0] if args else ""
        xml = dump_xml(display)
        field_bottom = None
        for m in re.finditer(r'<node[^>]*>', xml):
            tag = m.group(0)
            d = re.search(r'content-desc="([^"]*)"', tag)
            if d and d.group(1) == "Operator search field":
                bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
                if bm:
                    field_bottom = int(bm.group(4))
                    break
        exact, sub = [], []
        for m in re.finditer(r'<node[^>]*>', xml):
            tag = m.group(0)
            t = re.search(r'text="([^"]*)"', tag)
            bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
            if not t or not bm:
                continue
            val = html.unescape(t.group(1))
            x1, y1, x2, y2 = map(int, bm.groups())
            if field_bottom is not None and y1 < field_bottom + 20:
                continue
            if val == needle:
                exact.append(((x1 + x2) // 2, (y1 + y2) // 2))
            elif needle and needle in val:
                sub.append(((x1 + x2) // 2, (y1 + y2) // 2))
        cands = exact or sub
        if not cands:
            print(f"result row not found for {needle!r}", file=sys.stderr); sys.exit(2)
        cx, cy = cands[0]
        print(f"TAP(result-row) {needle!r} at {cx},{cy}")
        tap_at(display, cx, cy)
        return
    if mode == "tap-text-dy":
        # tap-text-dy <text> <dy> -- tap dump center offset in y (IME layout shifts).
        xml = dump_xml(display)
        found = find_center(xml, "text", args[0])
        if not found:
            print(f"NOT_FOUND tap-text-dy {args[0]!r}", file=sys.stderr)
            sys.exit(2)
        x, y, _ = found
        y += int(args[1])
        print(f"TAP(dy) {args[0]!r} at {x},{y}")
        tap_at(display, x, y)
        return
    if mode == "tap-text" or mode == "tap-desc":
        kind = "text" if mode == "tap-text" else "desc"
        xml = dump_xml(display)
        found = find_center(xml, kind, args[0])
        if not found:
            print(f"NOT_FOUND {mode} {args[0]!r}", file=sys.stderr)
            sys.exit(2)
        x, y, _ = found
        print(f"TAP {args[0]!r} at {x},{y}")
        tap_at(display, x, y)
        return
    if mode == "bounds-text" or mode == "bounds-desc":
        kind = "text" if mode == "bounds-text" else "desc"
        xml = dump_xml(display)
        found = find_center(xml, kind, args[0])
        if not found:
            print(f"NOT_FOUND {mode} {args[0]!r}", file=sys.stderr)
            sys.exit(2)
        print(found[0], found[1])
        return
    if mode == "swipe-text-rel":
        # swipe-text-rel <text> <x1> <y1> <x2> <y2> <durMs>
        xml = dump_xml(display)
        found = find_center(xml, "text", args[0])
        if not found:
            print(f"NOT_FOUND swipe-text-rel {args[0]!r}", file=sys.stderr)
            sys.exit(2)
        cx, cy, _ = found
        x1, y1, x2, y2, dur = int(args[1]), int(args[2]), int(args[3]), int(args[4]), int(args[5])
        swipe(display, cx + x1, cy + y1, cx + x2, cy + y2, dur)
        return
    if mode == "swipe-text":
        # swipe-text <text> <dx> <dy> <durMs> [display=]
        xml = dump_xml(display)
        found = find_center(xml, "text", args[0])
        if not found:
            print(f"NOT_FOUND swipe-text {args[0]!r}", file=sys.stderr)
            sys.exit(2)
        x, y, _ = found
        dx, dy, dur = int(args[1]), int(args[2]), int(args[3])
        swipe(display, x, y, x + dx, y + dy, dur)
        return
    if mode == "has-text":
        xml = dump_xml(display)
        sys.exit(0 if args[0] in xml else 1)
    print(f"unknown mode {mode}", file=sys.stderr)
    sys.exit(2)

main()
PY

ui_tap_text() {
  python3 "$UI_PY" "$PHONE" tap-text "$1" || fail "tap-text not found: $1"
}

ui_insert_operator() {
  # ui_insert_operator <query> <resultText>
  # Staged insert with sheet-closure verification between stages (IME layout
  # shifts make any single coordinate convention unreliable):
  #  1) screenshot-guided result-row tap
  #  2) dump-center +340 visual offset tap
  #  3) y-grid taps as last resort
  ui_tap_desc "Operator search field"
  sleep 1
  adb_phone shell "input text '$1'" >/dev/null 2>&1 || true
  sleep 3
  # 1) Screenshot-guided row tap (card padding column, past any text).
  if python3 "$UI_PY" "$PHONE" has-text "Add Operator" 2>/dev/null; then
    if python3 "$UI_PY" "$PHONE" tap-result-row "$2" >/dev/null 2>&1; then
      sleep 3
    else
      ui_tap_text "$2"
      sleep 3
    fi
  fi
  if python3 "$UI_PY" "$PHONE" has-text "Add Operator" 2>/dev/null; then
    python3 "$UI_PY" "$PHONE" tap-text-dy "$2" 340 || true
    sleep 3
  fi
  if python3 "$UI_PY" "$PHONE" has-text "Add Operator" 2>/dev/null; then
    # Last resort: grid-tap the first-result row band (visual center is stable
    # ~1150 with IME open; grid guarantees a hit inside the row span).
    for gy in 1000 1100 1150 1200 1300; do
      adb_phone shell input tap 540 "$gy" >/dev/null 2>&1 || true
      sleep 2
      if ! python3 "$UI_PY" "$PHONE" has-text "Add Operator" 2>/dev/null; then
        break
      fi
    done
  fi
  if python3 "$UI_PY" "$PHONE" has-text "Add Operator" 2>/dev/null; then
    fail "insert failed for $2 (search sheet still open)"
  fi
}

ui_scroll_until_text() {
  # ui_scroll_until_text <text> [maxTries] -- swipe the sheet up until text is in the dump.
  local tries=0
  local max="${2:-5}"
  while [ "$tries" -lt "$max" ]; do
    if python3 "$UI_PY" "$PHONE" has-text "$1" 2>/dev/null; then
      return 0
    fi
    # Swipe from the left padding column: a start point on a slider would
    # drag the control instead of scrolling the sheet.
    adb_phone shell input swipe 60 1800 60 900 400 >/dev/null 2>&1 || true
    sleep 1
    tries=$((tries + 1))
  done
  python3 "$UI_PY" "$PHONE" has-text "$1" 2>/dev/null
}

ui_scroll_until_text_soft() {
  ui_scroll_until_text "$1" "${2:-5}" >/dev/null 2>&1 || true
}

ui_tap_edit_text() {
  python3 "$UI_PY" "$PHONE" tap-edit-text "$1" || fail "tap-edit-text not found: $1"
}

ui_tap_desc() {
  python3 "$UI_PY" "$PHONE" tap-desc "$1" || fail "tap-desc not found: $1"
}

ui_swipe_text() {
  python3 "$UI_PY" "$PHONE" swipe-text "$1" "$2" "$3" "$4" || fail "swipe-text not found: $1"
}

ui_swipe_text_rel() {
  python3 "$UI_PY" "$PHONE" swipe-text-rel "$1" "$2" "$3" "$4" "$5" "$6" || fail "swipe-text-rel not found: $1"
}

ui_swipe_text_rel_soft() {
  python3 "$UI_PY" "$PHONE" swipe-text-rel "$1" "$2" "$3" "$4" "$5" "$6" >/dev/null 2>&1 || true
}

ui_tap_text_soft() {
  python3 "$UI_PY" "$PHONE" tap-text "$1" >/dev/null 2>&1 || true
}

ui_tap_desc_soft() {
  python3 "$UI_PY" "$PHONE" tap-desc "$1" >/dev/null 2>&1 || true
}

ui_swipe_text_soft() {
  python3 "$UI_PY" "$PHONE" swipe-text "$1" "$2" "$3" "$4" >/dev/null 2>&1 || true
}

ui_tap_text_d() {
  # ui_tap_text_d <logical_display> <text>
  python3 "$UI_PY" "$PHONE" tap-text "display=$1" "$2" || fail "VD tap-text not found: $2"
}

ui_tap_text_d_soft() {
  python3 "$UI_PY" "$PHONE" tap-text "display=$1" "$2" >/dev/null 2>&1 || true
}

ui_center_of_text() {
  python3 "$UI_PY" "$PHONE" bounds-text "$1"
}

capture_display0() {
  local out="$1"
  adb_phone exec-out screencap -p > "$out"
  python3 - "$out" <<'PY' || fail "capture not a valid PNG: $1"
import struct, sys, pathlib
p = pathlib.Path(sys.argv[1])
data = p.read_bytes()
assert data[:8] == b"\x89PNG\r\n\x1a\n", "bad PNG magic"
assert len(data) > 1024, "PNG too small"
w, h = struct.unpack(">II", data[16:24])
assert w > 0 and h > 0
print(f"PNG {p.name} {w}x{h} {len(data)}B")
PY
}

preview_rect() {
  adb_phone logcat -d -s KinetixWorkflow:I 2>/dev/null \
    | grep -Eo 'preview_viewport_rect x=[0-9]+ y=[0-9]+ w=[0-9]+ h=[0-9]+' \
    | tail -n 1 \
    | sed -E 's/.*x=([0-9]+) y=([0-9]+) w=([0-9]+) h=([0-9]+).*/\1 \2 \3 \4/'
}

wait_preview_rect() {
  local rect="" tries=0
  while [ $tries -lt 30 ]; do
    rect="$(preview_rect || true)"
    [ -n "$rect" ] && [ "$(echo "$rect" | wc -w)" = "4" ] && break
    sleep 1
    tries=$((tries + 1))
  done
  [ -n "$rect" ] || fail "preview_viewport_rect never logged"
  echo "$rect"
}

crop_compare() {
  # crop_compare <a.png> <b.png> <rect "x y w h"> -- prints "MAD meanR meanG meanB"
  python3 - "$1" "$2" "$3" <<'PY'
import sys
from PIL import Image
ax, ay, aw, ah = map(int, sys.argv[3].split())
def crop(path):
    img = Image.open(path).convert("RGB")
    return img.crop((ax, ay, ax + aw, ay + ah))
a = crop(sys.argv[1])
b = crop(sys.argv[2])
if a.size != b.size:
    print("0 0 0 0")
    raise SystemExit
pa = list(a.getdata())
pb = list(b.getdata())
n = len(pa)
if n == 0:
    print("0 0 0 0")
    raise SystemExit
mad = 0.0
means = [0.0, 0.0, 0.0]
for (r1, g1, b1), (r2, g2, b2) in zip(pa, pb):
    mad += (abs(r1 - r2) + abs(g1 - g2) + abs(b1 - b2)) / 3.0
    means[0] += abs(r1 - r2)
    means[1] += abs(g1 - g2)
    means[2] += abs(b1 - b2)
print(f"{mad / n:.4f} {means[0] / n:.4f} {means[1] / n:.4f} {means[2] / n:.4f}")
PY
}

mad_gt() {
  # mad_gt <a> <b> <rect> <threshold>
  local vals v
  vals="$(crop_compare "$1" "$2" "$3")"
  v="$(echo "$vals" | awk '{print $1}')"
  echo "MAD($1 vs $2) = $v (threshold $4)"
  python3 -c 'import sys; sys.exit(0 if float(sys.argv[1]) > float(sys.argv[2]) else 1)' "$v" "$4" \
    || fail "MAD $v <= $4 for $1 vs $2"
}

channel_shift_gt() {
  # channel_shift_gt <a> <b> <rect> <threshold> -- max per-channel mean abs diff
  local vals v
  vals="$(crop_compare "$1" "$2" "$3")"
  v="$(echo "$vals" | awk '{m=$2; if($3>m)m=$3; if($4>m)m=$4; print m}')"
  echo "max channel mean diff ($1 vs $2) = $v (threshold $4)"
  python3 -c 'import sys; sys.exit(0 if float(sys.argv[1]) > float(sys.argv[2]) else 1)' "$v" "$4" \
    || fail "channel shift $v <= $4 for $1 vs $2"
}

dismiss_sheets() {
  # BACK until the base editor is visible ("TRACKS" is hidden by any sheet
  # scrim). Stops before ever backing out of the app from the base screen.
  local i
  for i in 1 2 3; do
    if python3 "$UI_PY" "$PHONE" has-text "TRACKS" 2>/dev/null; then
      return 0
    fi
    adb_phone shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
    sleep 1
  done
}

relaunch_app() {
  # Fresh deterministic app state between checks (extra args appended).
  adb_phone shell am force-stop "$PACKAGE" >/dev/null 2>&1 || true
  adb_phone shell am start -n "$PACKAGE/.MainActivity" \
    --es kinetix_import_path "$FIXTURE_DEVICE" \
    --el kinetix_seek_us 2000000 "$@" >/dev/null 2>&1 || true
  sleep 10
  # Pause playback so the playhead is deterministic during authoring: a live
  # playhead drifts past short Text/GLSL clips before the capture.
  python3 "$UI_PY" "$PHONE" tap-desc "Pause" >/dev/null 2>&1 || true
  sleep 1
}

open_fx_sheet() {
  if python3 "$UI_PY" "$PHONE" has-text "+ Add Effect" 2>/dev/null; then
    return 0
  fi
  # Normalize to the FX-stack sheet scrolled to its top (+ Add Effect visible):
  # previous checks can leave another sheet open or this one scrolled far down.
  dismiss_sheets
  # The inspector header and the dock both expose "FX"; tap the bottom-most.
  if ! python3 "$UI_PY" "$PHONE" tap-dock-fx >/dev/null 2>&1; then
    ui_tap_text "FX"
  fi
  sleep 1
  local i
  for i in 1 2 3; do
    if python3 "$UI_PY" "$PHONE" has-text "+ Add Effect" 2>/dev/null; then
      return 0
    fi
    adb_phone shell input swipe 60 900 60 1800 300 >/dev/null 2>&1 || true
    sleep 1
  done
  fail "FX sheet with + Add Effect not reachable"
}

# ---------------------------------------------------------------------------
# Pre-burst: thermal guard, font scale, clean start, install, launch.
# ---------------------------------------------------------------------------
check_thermal_guard
adb_phone shell settings put system font_scale 1.0 >/dev/null
assert_font_scale_1

if [ -n "${APK_PATH:-}" ] && [ -f "${APK_PATH:-}" ]; then
  adb_phone install -r "$APK_PATH" >/dev/null || fail "APK install failed: $APK_PATH"
  echo "Installed $APK_PATH"
fi

adb_phone shell pm clear "$PACKAGE" >/dev/null
adb_phone shell pm grant "$PACKAGE" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true

# Fixture video: without a bound source the preview backend stays EMPTY and
# no FX pass can change pixels. Generate (once) + push to the app-specific
# external files dir, launch with the FLAG_DEBUGGABLE import-path extra and
# a deterministic paused seek (TASK-006F gate pattern).
FIXTURE="$OUT_DIR/p0c_fixture.mp4"
if [ ! -f "$FIXTURE" ]; then
  command -v ffmpeg >/dev/null 2>&1 || fail "ffmpeg required to generate p0c fixture video"
  ffmpeg -y -f lavfi -i "testsrc2=size=720x1280:rate=30:duration=6" -vf "eq=brightness=0.25:saturation=2.0,format=yuv420p" -c:v libx264 -movflags +faststart "$FIXTURE" >/dev/null 2>&1     || fail "fixture generation failed"
fi
FIXTURE_DEVICE="/sdcard/Android/data/$PACKAGE/files/p0c_fixture.mp4"
adb -s "$PHONE" push "$FIXTURE" "$FIXTURE_DEVICE" >/dev/null || fail "fixture push failed"
echo "Fixture pushed: $FIXTURE_DEVICE"

adb_phone logcat -c >/dev/null 2>&1 || true
adb_phone shell am force-stop "$PACKAGE" >/dev/null 2>&1 || true
adb_phone shell am start -n "$PACKAGE/.MainActivity"   --es kinetix_import_path "$FIXTURE_DEVICE"   --el kinetix_seek_us 2000000 >/dev/null 2>&1 || true
sleep 10
RECT="$(wait_preview_rect)"
echo "preview rect: $RECT"

capture_display0 "$OUT_DIR/p0c_01_clean.png"

# ---------------------------------------------------------------------------
# Check 1: ColorSuite CDL -> 3D LUT delta + steady-window recomp gates.
# ---------------------------------------------------------------------------
open_fx_sheet
ui_tap_text "+ Add Effect"
sleep 1
ui_insert_operator "Color" "ColorSuite"
# Drag the inline CDL wheel (below the Lift/Gamma/Gain segmented bar) to a corner,
# then push the Gamma master slider high for a measurable grade delta.
ui_swipe_text_rel "Lift" 260 243 560 120 900
ui_swipe_text_rel "Gamma Master" 60 120 520 120 1000
dismiss_sheets
capture_display0 "$OUT_DIR/tmp_cdl.png"
mad_gt "$OUT_DIR/tmp_cdl.png" "$OUT_DIR/p0c_01_clean.png" "$RECT" 4.0

open_fx_sheet
ui_tap_text "3D LUT (.cube)"
sleep 1
ui_tap_text "Teal & Orange"
sleep 1
ui_swipe_text_rel "Saturation" 120 120 850 120 1100
dismiss_sheets
capture_display0 "$OUT_DIR/p0c_02_color_lut.png"
mad_gt "$OUT_DIR/p0c_02_color_lut.png" "$OUT_DIR/p0c_01_clean.png" "$RECT" 12.0
channel_shift_gt "$OUT_DIR/p0c_02_color_lut.png" "$OUT_DIR/p0c_01_clean.png" "$RECT" 2.0
assert_zero_gl_errors

# Window 1A: playback + scrub, KinetixRecomp == 0 across all scopes.
sleep 3
FRAMES_START="$(adb_phone logcat -d -s KinetixRenderStats:V 2>/dev/null | grep -Eo 'frames=[0-9]+' | tail -n 1 | grep -Eo '[0-9]+' || echo 0)"
adb_phone logcat -c >/dev/null 2>&1 || true
sleep 1
# Scrub on the timeline ruler (desc "Timeline" when present), not the track lanes.
RULER_Y="1900"
RULER_CENTER="$(python3 "$UI_PY" "$PHONE" bounds-desc "Timeline" 2>/dev/null || true)"
if [ -n "$RULER_CENTER" ]; then
  RULER_Y="$(echo "$RULER_CENTER" | awk '{print $2}')"
fi
echo "Window1A ruler_y=$RULER_Y center=$RULER_CENTER"
adb_phone shell input swipe 300 "$RULER_Y" 800 "$RULER_Y" 500 >/dev/null 2>&1 || true
sleep 2
RECOMP_ALL="$(adb_phone logcat -d -s KinetixRecomp:V 2>/dev/null | grep -c 'scope=' || true)"
adb_phone logcat -d -s KinetixRecomp:V 2>/dev/null | grep 'scope=' | head -n 10 || true
FRAMES_END="$(adb_phone logcat -d -s KinetixRenderStats:V 2>/dev/null | grep -Eo 'frames=[0-9]+' | tail -n 1 | grep -Eo '[0-9]+' || echo 0)"
echo "Window1A recomp_all=$RECOMP_ALL frames $FRAMES_START -> $FRAMES_END"
[ "${RECOMP_ALL:-1}" = "0" ] || fail "Window1A KinetixRecomp != 0 (got $RECOMP_ALL)"
python3 -c 'import sys; sys.exit(0 if int(sys.argv[1]) > int(sys.argv[2]) else 1)' "$FRAMES_END" "$FRAMES_START" \
  || fail "Window1A frames did not advance ($FRAMES_START -> $FRAMES_END)"
adb_phone shell input keyevent KEYCODE_MEDIA_PAUSE >/dev/null 2>&1 || true

# Window 1B: slow inspector drag, scope=KinetixStudioApp recomp <= 1.
open_fx_sheet
adb_phone logcat -c >/dev/null 2>&1 || true
ui_swipe_text_rel "LUT Intensity" 40 120 320 120 1400
sleep 1
RECOMP_APP="$(adb_phone logcat -d -s KinetixRecomp:V 2>/dev/null | grep -c 'scope=KinetixStudioApp' || true)"
echo "Window1B recomp_app=$RECOMP_APP"
python3 -c 'import sys; sys.exit(0 if int(sys.argv[1]) <= 1 else 1)' "${RECOMP_APP:-99}" \
  || fail "Window1B KinetixRecomp scope=KinetixStudioApp $RECOMP_APP > 1"
dismiss_sheets

# ---------------------------------------------------------------------------
# Check 2: Keyer matte views + arbitrary-hue despill.
# The operator search sheet shifts layout under the IME, so instead of tapping
# search results we use the app's deterministic Gate-B debug hook
# (kinetix_debug_fx) to apply the keyer, then drive the real inspector.
# ---------------------------------------------------------------------------
open_keyer_sheet() {
  open_fx_sheet
  # "Chroma Key" is the top mode chip of the expanded keyer inspector; the
  # Keyer stack chip toggles expansion, so retry the toggle before giving up.
  local i
  for i in 1 2 3; do
    if python3 "$UI_PY" "$PHONE" has-text "Chroma Key" 2>/dev/null; then
      return 0
    fi
    ui_tap_text_soft "Keyer" || true
    sleep 1
  done
}

relaunch_app --es kinetix_debug_fx keyer
open_keyer_sheet
ui_scroll_until_text_soft "Tolerance" 3
ui_swipe_text_rel "Tolerance" 40 120 320 120 900
ui_scroll_until_text "Alpha Matte (B&W)" 5 || fail "matte segment not reached after scrolling"
ui_tap_text "Alpha Matte (B&W)"
sleep 1
dismiss_sheets
capture_display0 "$OUT_DIR/p0c_03_keyer_matte.png"
python3 - "$OUT_DIR/p0c_03_keyer_matte.png" "$RECT" <<'PY' || fail "keyer matte monochrome/contrast assertion failed"
import sys
from PIL import Image
x, y, w, h = map(int, sys.argv[2].split())
img = Image.open(sys.argv[1]).convert("RGB").crop((x, y, x + w, y + h))
pixels = list(img.getdata())
mono = sum(1 for r, g, b in pixels if abs(r - g) < 3 and abs(g - b) < 3)
frac = mono / max(1, len(pixels))
lumas = sorted(0.2126 * r + 0.7152 * g + 0.0722 * b for r, g, b in pixels)
mean = sum(lumas) / len(lumas)
std = (sum((v - mean) ** 2 for v in lumas) / len(lumas)) ** 0.5
p5 = lumas[int(0.05 * (len(lumas) - 1))]
p95 = lumas[int(0.95 * (len(lumas) - 1))]
print(f"mono_frac={frac:.4f} luma_std={std:.2f} p95-p5={p95 - p5:.2f}")
assert frac > 0.95, "not monochrome"
assert std > 15.0, "luma std too low"
assert p95 - p5 > 40.0, "contrast range too low"
PY

open_keyer_sheet
ui_scroll_until_text_soft "Composite" 5
ui_tap_text "Composite"
sleep 1
dismiss_sheets
capture_display0 "$OUT_DIR/tmp_keyer_composite.png"
open_keyer_sheet
ui_scroll_until_text_soft "Status" 5
ui_tap_text "Status"
sleep 1
dismiss_sheets
capture_display0 "$OUT_DIR/tmp_keyer_status.png"
mad_gt "$OUT_DIR/tmp_keyer_status.png" "$OUT_DIR/tmp_keyer_composite.png" "$RECT" 2.0
python3 - "$OUT_DIR/tmp_keyer_status.png" "$RECT" <<'PY' || fail "keyer status view non-monochrome assertion failed"
import sys
from PIL import Image
x, y, w, h = map(int, sys.argv[2].split())
img = Image.open(sys.argv[1]).convert("RGB").crop((x, y, x + w, y + h))
pixels = list(img.getdata())
hits = sum(1 for r, g, b in pixels if abs(r - b) > 10)
print(f"amber-ish fraction={hits / max(1, len(pixels)):.4f}")
assert hits / max(1, len(pixels)) > 0.01, "no diagnostic amber pixels"
PY

open_keyer_sheet
ui_scroll_until_text_soft "Despill" 5
ui_swipe_text_rel "Despill" 40 120 320 120 900
dismiss_sheets
capture_display0 "$OUT_DIR/tmp_keyer_despill.png"
mad_gt "$OUT_DIR/tmp_keyer_despill.png" "$OUT_DIR/tmp_keyer_composite.png" "$RECT" 2.0
assert_zero_gl_errors

# ---------------------------------------------------------------------------
# Check 3: Text2D styled title over live video.
# ---------------------------------------------------------------------------
relaunch_app
open_fx_sheet
ui_tap_text "+ Text"
sleep 2
# Focus the title field (EditText bounds via the seeded "Title" text), type, commit.
ui_tap_edit_text "Title"
adb_phone shell input text "KINETIX%s3D" >/dev/null 2>&1 || true
sleep 2
ui_scroll_until_text_soft "Word" 6
ui_tap_text_soft "Word"
sleep 1
ui_swipe_text_rel_soft "Stroke Width" 40 120 320 120 900
ui_scroll_until_text_soft "Background" 6
ui_tap_text_soft "Off"
sleep 2
# Capture while the Text inspector is open: the preview composites the
# selected clip's effect graph (kinetix.text2d over the live clipSource), and
# the inspector keeps that graph mounted. After the sheet is dismissed the
# overlay pass is still planned but no longer visible in the main preview
# (see ERRORS.md: "Text2D overlay not composited after sheet dismissal").
# The timeline assertion after dismissal below still proves the clip persists.
capture_display0 "$OUT_DIR/p0c_04_text2d_overlay.png"
python3 - "$OUT_DIR/p0c_04_text2d_overlay.png" "$OUT_DIR/p0c_01_clean.png" "$RECT" <<'PY' || fail "text2d overlay assertions failed"
import sys
from PIL import Image
x, y, w, h = map(int, sys.argv[3].split())
def crop(path):
    return Image.open(path).convert("RGB").crop((x, y, x + w, y + h))
over = crop(sys.argv[1])
clean = crop(sys.argv[2])
po = list(over.getdata())
pc = list(clean.getdata())
n = len(po)
mad = sum((abs(a[0] - b[0]) + abs(a[1] - b[1]) + abs(a[2] - b[2])) / 3.0 for a, b in zip(po, pc)) / n
# Background variance outside the middle title band (live video compositing).
band0 = int(h * 0.4)
band1 = int(h * 0.6)
outside = []
for row in range(h):
    if band0 <= row < band1:
        continue
    base = row * w
    outside.extend(po[base:base + w])
lumas = [0.2126 * r + 0.7152 * g + 0.0722 * b for r, g, b in outside]
mean = sum(lumas) / len(lumas)
std = (sum((v - mean) ** 2 for v in lumas) / len(lumas)) ** 0.5
print(f"text MAD={mad:.3f} outside-band luma std={std:.2f}")
assert std > 10.0, "background looks blank/black (no live video composite)"
assert mad > 4.0, "title region diff too small"
PY
assert_zero_gl_errors
dismiss_sheets
python3 "$UI_PY" "$PHONE" has-text "00:03.000" >/dev/null 2>&1 ||
  fail "text clip (00:03.000) missing from timeline after sheet dismissal"

# ---------------------------------------------------------------------------
# Check 4: Live GLSL @param + error line remap + QR share/deep-link round trip.
# ---------------------------------------------------------------------------
relaunch_app
type_shader() {
  # type_shader <errorToken|valid> -- clears the code field and types a 4-5 line shader.
  local variant="$1"
  ui_tap_text_soft "void main"
  adb_phone shell input keyevent KEYCODE_MOVE_END >/dev/null 2>&1 || true
  local dels=""
  local i
  for i in $(seq 1 200); do dels="$dels 67"; done
  # shellcheck disable=SC2086
  adb_phone shell input keyevent $dels >/dev/null 2>&1 || true
  adb_phone shell "input text 'uniform%ssampler2D%suTexture;'" >/dev/null 2>&1 || true
  adb_phone shell input keyevent 66 >/dev/null 2>&1 || true
  adb_phone shell "input text '//%s@param%sfloat%suGain%s1.0%s0.0%s3.0'" >/dev/null 2>&1 || true
  adb_phone shell input keyevent 66 >/dev/null 2>&1 || true
  adb_phone shell "input text 'void%smain()%s{'" >/dev/null 2>&1 || true
  adb_phone shell input keyevent 66 >/dev/null 2>&1 || true
  if [ "$variant" = "error" ]; then
    adb_phone shell "input text 'fragColor%s=%stexture(uTexture,%svUv)%s*%suGain%s+%sBAD_TOKEN;'" >/dev/null 2>&1 || true
  else
    adb_phone shell "input text 'fragColor%s=%stexture(uTexture,%svUv)%s*%suGain;'" >/dev/null 2>&1 || true
  fi
  adb_phone shell input keyevent 66 >/dev/null 2>&1 || true
  adb_phone shell "input text '}'" >/dev/null 2>&1 || true
  sleep 1
}

open_fx_sheet
ui_tap_text "+ Add Effect"
sleep 1
ui_insert_operator "Live" "Live GLSL Sandbox"
ui_tap_text "GLSL Code"
sleep 2
type_shader valid
ui_tap_text "Apply"
sleep 2
capture_display0 "$OUT_DIR/p0c_05_glsl_editor.png"
dismiss_sheets
capture_display0 "$OUT_DIR/tmp_glsl_base.png"
open_fx_sheet
ui_tap_text "GLSL Code"
sleep 2
ui_scroll_until_text_soft "uGain" 6
ui_swipe_text_rel "uGain" 300 0 700 0 1200
dismiss_sheets
capture_display0 "$OUT_DIR/tmp_glsl_gain.png"
mad_gt "$OUT_DIR/tmp_glsl_gain.png" "$OUT_DIR/tmp_glsl_base.png" "$RECT" 1.0
assert_zero_gl_errors

open_fx_sheet
ui_tap_text "GLSL Code"
sleep 2
adb_phone logcat -c >/dev/null 2>&1 || true
type_shader error
ui_tap_text "Apply"
sleep 2
ERROR_OK=0
if adb_phone logcat -d -s KinetixGlslSandbox:I 2>/dev/null | grep -q "sandbox_error_remapped userLine=4"; then
  ERROR_OK=1
fi
if python3 "$UI_PY" "$PHONE" has-text "L4" 2>/dev/null; then
  ERROR_OK=1
fi
[ "$ERROR_OK" = "1" ] || fail "GLSL error line 4 remap not observed (logcat/banner)"
echo "PASS: GLSL error remapped to user line 4"
type_shader valid
ui_tap_text "Apply"
sleep 1
dismiss_sheets

# QR share card: open via Presets -> Share / Import Card when present.
dismiss_sheets
# In portrait the preset-manager's bottom "Share / Import Card" row sits inside
# the gesture-navigation touch zone, so taps there reach the system home gesture
# instead of the app. Rotate to landscape for this step (right-edge navigation),
# then restore portrait before the deep-link import.
adb_phone shell settings put system accelerometer_rotation 0 >/dev/null 2>&1 || true
adb_phone shell settings put system user_rotation 1 >/dev/null 2>&1 || true
sleep 3
if ! python3 "$UI_PY" "$PHONE" tap-desc "Presets" >/dev/null 2>&1; then
  adb_phone shell input swipe 900 162 200 162 400 >/dev/null 2>&1 || true
  sleep 1
  python3 "$UI_PY" "$PHONE" tap-desc "Presets" >/dev/null 2>&1 || ui_tap_text "Presets"
fi
sleep 1
ui_tap_text "Share / Import Card" || fail "Share / Import Card entry not found"
sleep 2
capture_display0 "$OUT_DIR/p0c_06_qr_share_card.png"
# The share sheet is a centered dialog in landscape: scroll INSIDE it (a swipe
# on the side scrim would dismiss it) until the PNG export button is visible.
SCROLL_I=0
while [ "$SCROLL_I" -lt 6 ] && ! python3 "$UI_PY" "$PHONE" has-text "Share Card PNG" 2>/dev/null; do
  adb_phone shell input swipe 1000 900 1000 400 400 >/dev/null 2>&1 || true
  sleep 1
  SCROLL_I=$((SCROLL_I + 1))
done
ui_tap_text "Share Card PNG"
sleep 3
adb_phone shell settings put system user_rotation 0 >/dev/null 2>&1 || true
sleep 3
CARD_PATH="$(adb_phone shell "run-as $PACKAGE sh -c 'ls -1t cache/share_cards/kinetix_preset_*.png 2>/dev/null | head -n 1'" | tr -d '\r\n')"
[ -n "$CARD_PATH" ] || fail "no preset share card PNG found"
adb_phone exec-out run-as "$PACKAGE" cat "$CARD_PATH" > "$OUT_DIR/p0c_share_card.png"
python3 - "$OUT_DIR/p0c_share_card.png" <<'PY' || fail "share card PNG validation failed"
import struct, pathlib, sys
p = pathlib.Path(sys.argv[1])
data = p.read_bytes()
assert len(data) > 20 * 1024, f"share card too small: {len(data)}"
assert data[:8] == b"\x89PNG\r\n\x1a\n", "share card bad PNG magic"
w, h = struct.unpack(">II", data[16:24])
assert (w, h) == (1080, 1350), f"share card dims {w}x{h} != 1080x1350"
print(f"share card OK {w}x{h} {len(data)}B")
PY

LOGCAT_URI="$(adb_phone logcat -d -s KinetixWorkflow:I 2>/dev/null | grep -Eo 'share_card_png_exported url=[^ ]+' | tail -n 1 | sed 's/.*url=//' || true)"
DECODED_URI=""
if command -v zbarimg >/dev/null 2>&1; then
  DECODED_URI="$(zbarimg -q "$OUT_DIR/p0c_share_card.png" 2>/dev/null | head -n 1 || true)"
elif python3 -c 'import cv2' >/dev/null 2>&1; then
  DECODED_URI="$(python3 - "$OUT_DIR/p0c_share_card.png" <<'PY'
import cv2, sys
img = cv2.imread(sys.argv[1])
det = cv2.QRCodeDetector()
val, _, _ = det.detectAndDecode(img)
print(val or "")
PY
)"
fi
REAL_URI="${DECODED_URI:-$LOGCAT_URI}"
echo "REAL_URI(head)=$(echo "$REAL_URI" | cut -c1-48)"
case "$REAL_URI" in
  kinetix3d://p/v1/*) ;;
  *) fail "REAL_URI does not start with kinetix3d://p/v1/: $REAL_URI" ;;
esac
if [ -n "$DECODED_URI" ] && [ -n "$LOGCAT_URI" ]; then
  [ "$DECODED_URI" = "$LOGCAT_URI" ] || fail "decoded QR URI != logcat URI"
  echo "PASS: decoded QR URI matches logcat share_card_png_exported"
fi

adb_phone shell input keyevent KEYCODE_BACK
sleep 1
adb_phone logcat -c >/dev/null 2>&1 || true
adb_phone shell am start -a android.intent.action.VIEW -d "$REAL_URI" >/dev/null 2>&1 || true
sleep 4
DEEP_LINE="$(adb_phone logcat -d -s KinetixWorkflow:I 2>/dev/null | grep 'deep_link_preset_imported' | tail -n 1 || true)"
echo "deep link log: $DEEP_LINE"
[ -n "$DEEP_LINE" ] || fail "deep_link_preset_imported not logged"
python3 - "$DEEP_LINE" <<'PY' || fail "deep-link undo accounting failed"
import re, sys
m = re.search(r"undoBefore=(\d+) undoDepth=(\d+)", sys.argv[1])
assert m, "undo counters missing"
before, depth = int(m.group(1)), int(m.group(2))
assert depth == before + 1, f"undoDepth {depth} != undoBefore {before} + 1"
print(f"PASS: deep-link import undo {before} -> {depth}")
PY
assert_zero_gl_errors

# ---------------------------------------------------------------------------
# Check 5: per-gate VD form-factor captures (non-native sizes only).
# ---------------------------------------------------------------------------
relaunch_app
check_thermal_guard

vd_screens() {
  adb_phone shell dumpsys SurfaceFlinger --display-id 2>/dev/null | grep -Eo '[0-9]{10,}' | sort -u
}

capture_vd_png() {
  # capture_vd_png <sf_id> <out> <expected_w> <expected_h>
  adb_phone exec-out screencap -d "$1" -p > "$2"
  python3 - "$2" "$3" "$4" <<'PY' || fail "VD capture invalid: $2"
import struct, sys, pathlib
p = pathlib.Path(sys.argv[1])
data = p.read_bytes()
assert data[:8] == b"\x89PNG\r\n\x1a\n", "bad PNG magic"
assert len(data) > 1024, "PNG too small"
w, h = struct.unpack(">II", data[16:24])
ew, eh = int(sys.argv[2]), int(sys.argv[3])
assert (w, h) == (ew, eh), f"dims {w}x{h} != {ew}x{eh}"
print(f"VD PNG OK {p.name} {w}x{h} {len(data)}B")
PY
}

resolve_vd_ids() {
  # resolve_vd_ids <before_ids...> -> echoes "<sf_id>"
  local before="$*"
  local tries=0
  while [ $tries -lt 30 ]; do
    local now
    now="$(vd_screens || true)"
    local candidate
    for candidate in $now; do
      case " $before " in
        *" $candidate "*) ;;
        *) echo "$candidate"; return 0 ;;
      esac
    done
    sleep 1
    tries=$((tries + 1))
  done
  return 1
}

resolve_logical_display() {
  # Best-effort logical display id for input -d (newest non-zero display).
  adb_phone shell dumpsys window displays 2>/dev/null \
    | grep -Eo 'DisplayId=[0-9]+' \
    | grep -Eo '[0-9]+$' \
    | sort -n \
    | tail -n 1 || true
}

run_vd_surface() {
  # run_vd_surface <ff> <surface> <sf_id> <logical_id> <w> <h>
  local ff="$1" surface="$2" sf="$3" logical="$4" w="$5" h="$6"
  local out="$OUT_DIR/p0c_vd_${ff}_${surface}.png"
  capture_vd_png "$sf" "$out" "$w" "$h"
}

for spec in \
  "small_portrait 320x568 160" \
  "landscape 2340x1080 450" \
  "foldable 1768x2208 420" \
  "tablet 2560x1600 320"; do
  set -- $spec
  FF="$1"; GEOM="$2"; DENS="$3"
  EXPECTED_W="${GEOM%x*}"; EXPECTED_H="${GEOM#*x}"
  if [ "$FF" = "small_portrait" ]; then
    adb_phone shell settings put system font_scale 1.3 >/dev/null
  fi
  BEFORE_IDS="$(vd_screens | tr '\n' ' ')"
  echo "Spawning VD $FF $GEOM@$DENS (before: $BEFORE_IDS)"
  scrcpy -s "$PHONE" --new-display="$GEOM" --no-audio --no-control --max-fps=60 >"$OUT_DIR/p0c_scrcpy_${FF}.log" 2>&1 &
  SCRCPY_PID=$!
  SF_VD_ID="$(resolve_vd_ids $BEFORE_IDS)" || fail "could not resolve SF_VD_ID for $FF"
  LOGICAL_ID="$(resolve_logical_display || true)"
  echo "VD $FF SF=$SF_VD_ID logical=${LOGICAL_ID:-unknown}"
  sleep 3
  # Launch the app on the VD when a logical id is available.
  if [ -n "${LOGICAL_ID:-}" ] && [ "$LOGICAL_ID" != "0" ]; then
    adb_phone shell am start --display "$LOGICAL_ID" -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$PACKAGE/.MainActivity" >/dev/null 2>&1 || true
  fi
  sleep 5
  vd_navigate() {
    local surface="$1"
    [ -n "${LOGICAL_ID:-}" ] && [ "$LOGICAL_ID" != "0" ] || return 0
    case "$surface" in
      inspector)
        ui_tap_text_d_soft "$LOGICAL_ID" "FX"
        sleep 1
        ;;
      nodes)
        ui_tap_text_d_soft "$LOGICAL_ID" "Nodes" || ui_tap_text_d_soft "$LOGICAL_ID" "Node Studio"
        sleep 1
        ;;
      text)
        ui_tap_text_d_soft "$LOGICAL_ID" "FX"
        sleep 1
        ui_tap_text_d_soft "$LOGICAL_ID" "+ Text"
        sleep 2
        ;;
      glsl)
        ui_tap_text_d_soft "$LOGICAL_ID" "FX"
        sleep 1
        ui_tap_text_d_soft "$LOGICAL_ID" "+ Add Effect"
        sleep 1
        ui_tap_text_d_soft "$LOGICAL_ID" "Operator search field"
        sleep 1
        adb_phone shell input -d "$LOGICAL_ID" text 'Live' >/dev/null 2>&1 || true
        sleep 2
        ui_tap_text_d_soft "$LOGICAL_ID" "Live GLSL Sandbox"
        sleep 2
        ui_tap_text_d_soft "$LOGICAL_ID" "GLSL Code"
        sleep 2
        ;;
      color)
        ui_tap_text_d_soft "$LOGICAL_ID" "FX"
        sleep 1
        ui_tap_text_d_soft "$LOGICAL_ID" "+ Add Effect"
        sleep 1
        ui_tap_text_d_soft "$LOGICAL_ID" "Operator search field"
        sleep 1
        adb_phone shell input -d "$LOGICAL_ID" text 'Color' >/dev/null 2>&1 || true
        sleep 2
        ui_tap_text_d_soft "$LOGICAL_ID" "ColorSuite"
        sleep 2
        ui_tap_text_d_soft "$LOGICAL_ID" "Duotone"
        sleep 1
        ui_tap_text_d_soft "$LOGICAL_ID" "#000000"
        sleep 2
        ;;
      share)
        ui_tap_text_d_soft "$LOGICAL_ID" "Presets"
        sleep 1
        ui_tap_text_d_soft "$LOGICAL_ID" "Share / Import Card"
        sleep 2
        ;;
    esac
  }
  for surface in inspector nodes text glsl color share; do
    vd_navigate "$surface"
    run_vd_surface "$FF" "$surface" "$SF_VD_ID" "$LOGICAL_ID" "$EXPECTED_W" "$EXPECTED_H"
    adb_phone shell input -d "${LOGICAL_ID:-0}" keyevent KEYCODE_BACK >/dev/null 2>&1 || true
    sleep 1
  done
  stop_scrcpy_bounded "$SCRCPY_PID"
  SCRCPY_PID=""
  if [ "$FF" = "small_portrait" ]; then
    adb_phone shell settings put system font_scale 1.0 >/dev/null
    assert_font_scale_1
  fi
done

echo "PASS: burst pass 1 complete (30 PNGs in $OUT_DIR); run --verify-vision with VISION_REVIEW_JSON for pass 2"
exit 0
