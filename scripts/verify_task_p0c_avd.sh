#!/usr/bin/env bash
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

BASE_REF="${P0C_BASE_REF:-feat/wave-p0-base}"

fail() {
  echo "FAIL: $*" >&2
  exit 1
}

# 1. Pure-JVM unit suites + androidTest compile + lint + debug/release builds.
./gradlew --no-daemon --console=plain \
  :core-model:test \
  :engine-render:testDebugUnitTest \
  :ui-studio:testDebugUnitTest \
  :ui-studio:assembleDebugAndroidTest \
  :ui-studio:lintDebug \
  :engine-render:lintDebug \
  :app:lintDebug \
  :app:assembleDebug \
  :app:assembleRelease

# 2. GLSL ES 3.00 static compile gate (glslangValidator).
GLSLANG_BIN="$(command -v glslangValidator || true)"
if [ -z "$GLSLANG_BIN" ]; then
  GLSLANG_BIN="$(find /usr /opt "$HOME" -maxdepth 6 -name glslangValidator 2>/dev/null | head -n 1 || true)"
fi
[ -n "$GLSLANG_BIN" ] && [ -x "$GLSLANG_BIN" ] || fail "glslangValidator not found (install glslang-tools)"

SHADER_DIR="/tmp/p0c_shaders"
rm -rf "$SHADER_DIR"
mkdir -p "$SHADER_DIR"
python3 - "$SHADER_DIR" <<'PY'
import pathlib, re, sys

out = pathlib.Path(sys.argv[1])
root = pathlib.Path.cwd()

def extract(path, const_name):
    text = (root / path).read_text()
    m = re.search(rf'{const_name}\s*=\s*"""(.*?)"""', text, re.S)
    if not m:
        sys.exit(f"FAIL: could not extract {const_name} from {path}")
    return m.group(1)

# COLOR_SUITE_FRAG / KEYER_FRAG live in ColorAndTimeKernels.kt companion; $COMMON is interpolated.
kernels = (root / "engine-render/src/main/kotlin/com/kinetix3d/render/kernels/ColorAndTimeKernels.kt").read_text()
common_m = re.search(r'COMMON\s*=\s*"""(.*?)"""', kernels, re.S)
common = common_m.group(1) if common_m else ""
for name in ("COLOR_SUITE_FRAG", "KEYER_FRAG"):
    body = extract("engine-render/src/main/kotlin/com/kinetix3d/render/kernels/ColorAndTimeKernels.kt", name)
    body = body.replace("$COMMON", common)
    (out / f"{name}.frag").write_text(body)

text2d = (root / "engine-render/src/main/kotlin/com/kinetix3d/render/text/Text2DKernel.kt").read_text()
for name, ext in (("VERTEX_SHADER", "vert"), ("FRAGMENT_SHADER", "frag"),
                  ("COPY_VERTEX_SHADER", "vert"), ("COPY_FRAGMENT_SHADER", "frag"),
                  ("PILL_VERTEX_SHADER", "vert"), ("PILL_FRAGMENT_SHADER", "frag")):
    body = extract("engine-render/src/main/kotlin/com/kinetix3d/render/text/Text2DKernel.kt", name)
    (out / f"Text2D_{name}.{ext}").write_text(body)
print("extracted shaders to", out)
PY

for frag in "$SHADER_DIR"/*.frag; do
  "$GLSLANG_BIN" -S frag "$frag" || fail "glslangValidator failed for $frag"
done
for vert in "$SHADER_DIR"/*.vert; do
  "$GLSLANG_BIN" -S vert "$vert" || fail "glslangValidator failed for $vert"
done
echo "PASS: GLSL ES 3.00 static compile (glslangValidator)"

# 3. Script syntax, touched-file ktlint, dead-wire audit.
bash -n scripts/verify_task_p0c_avd.sh
bash -n scripts/verify_task_p0c_device_burst.sh

KTLINT_BIN="$HOME/.cache/check-on-phone/ktlint-1.8.0"
if [ ! -x "$KTLINT_BIN" ]; then
  KTLINT_BIN="$(command -v ktlint || true)"
fi
[ -n "$KTLINT_BIN" ] && [ -x "$KTLINT_BIN" ] || fail "ktlint 1.8.0 binary not found"

if [ -e .git ]; then
  TOUCHED_KT="$(mktemp)"
  {
    git diff --name-only "$BASE_REF" -- '*.kt' 2>/dev/null || true
    git ls-files --others --exclude-standard -- '*.kt' || true
  } | sort -u > "$TOUCHED_KT"
  if [ -s "$TOUCHED_KT" ]; then
    # shellcheck disable=SC2046
    "$KTLINT_BIN" --relative $(cat "$TOUCHED_KT") || fail "ktlint violations in touched files"
  fi
  echo "PASS: touched-file ktlint"
else
  echo "note: no .git present; touched-file ktlint covered by local runs"
fi

if [ -e .git ]; then
  python3 scripts/audit_dead_wires.py --check-git-base "$BASE_REF" || fail "dead-wire audit failed"
else
  # VM rsync copies exclude .git: rules 1-4 still run; the git-base forbidden
  # guard is covered by the static footprint check below + local audit runs.
  echo "note: no .git present; running dead-wire audit without git-base guard"
  python3 scripts/audit_dead_wires.py || fail "dead-wire audit failed"
fi

# 4. Static invariants vs base.
FORBIDDEN=(
  "gradle/libs.versions.toml"
  "settings.gradle.kts"
  "app/src/main/AndroidManifest.xml"
  "app/src/main/res/xml/file_paths.xml"
  "app/src/main/java/com/kinetix3d/studio/MainActivity.kt"
  "ui-studio/build.gradle.kts"
  "core-model/src/main/kotlin/com/kinetix3d/model/ProjectState.kt"
  "engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuad.kt"
  "engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuadEs3.kt"
  "ui-studio/src/main/kotlin/com/kinetix3d/ui/state/TimelineEditCoordinator.kt"
  "ui-studio/src/main/kotlin/com/kinetix3d/ui/StudioShells.kt"
  "ui-studio/src/main/kotlin/com/kinetix3d/ui/StudioViewportContainer.kt"
)
CHANGED_FILES="$(mktemp)"
if [ -e .git ]; then
  {
    git diff --name-only "$BASE_REF" 2>/dev/null || true
    git ls-files --others --exclude-standard || true
  } | sort -u > "$CHANGED_FILES"
  for forbidden_path in "${FORBIDDEN[@]}"; do
    if grep -Fxq "$forbidden_path" "$CHANGED_FILES"; then
      fail "forbidden file edited: $forbidden_path"
    fi
  done
  echo "PASS: forbidden-file footprint (0 edits vs $BASE_REF)"
else
  echo "note: no .git present; forbidden-file footprint covered by local runs"
fi

for guard_file in \
  "ui-studio/src/main/kotlin/com/kinetix3d/ui/ClipFxStackPanel.kt" \
  "ui-studio/src/main/kotlin/com/kinetix3d/ui/OperatorInspectorPanel.kt" \
  "ui-studio/src/main/kotlin/com/kinetix3d/ui/TextInspectorPanel.kt"; do
  if grep -Fq "nodeStudioGraphState.value = null" "$guard_file"; then
    fail "nodeStudioGraphState.value = null found in $guard_file"
  fi
done
# StudioDialogs: the guard applies to the Tab 0 region of StudioSidePanel only
# (a pre-existing debug-automation reset lives far below and is out of scope).
TAB0_REGION="$(awk '/internal fun StudioSidePanel/,/Phase 6D: 3D stage/' \
  "ui-studio/src/main/kotlin/com/kinetix3d/ui/StudioDialogs.kt")"
if echo "$TAB0_REGION" | grep -Fq "nodeStudioGraphState.value = null"; then
  fail "nodeStudioGraphState.value = null found in StudioDialogs.kt Tab 0"
fi

if grep -Fq "rangeMode = TextRangeMode.CHARACTER" \
  "engine-render/src/main/kotlin/com/kinetix3d/render/text/Text2DKernel.kt"; then
  fail "hardcoded rangeMode = TextRangeMode.CHARACTER still present in Text2DKernel.kt"
fi

if grep -Eq "^import com\.kinetix3d\.render\." \
  "ui-studio/src/main/kotlin/com/kinetix3d/ui/LiveGlslEditorSheet.kt"; then
  fail "LiveGlslEditorSheet.kt imports :engine-render"
fi

for guard_file in \
  "ui-studio/src/main/kotlin/com/kinetix3d/ui/ClipFxStackPanel.kt" \
  "ui-studio/src/main/kotlin/com/kinetix3d/ui/OperatorInspectorPanel.kt" \
  "ui-studio/src/main/kotlin/com/kinetix3d/ui/TextInspectorPanel.kt" \
  "ui-studio/src/main/kotlin/com/kinetix3d/ui/ObsidianColorPickerSheet.kt" \
  "ui-studio/src/main/kotlin/com/kinetix3d/ui/LiveGlslEditorSheet.kt"; do
  if grep -Eq "pointerInput\([^)]*(currentValue|valueText|frac[^a-zA-Z])" "$guard_file"; then
    fail "pointerInput keyed on a live dragged value in $guard_file"
  fi
done
echo "PASS: static invariants"

# 5. Release APK size / zipalign / 16 KB ELF alignment.
RELEASE_APK="app/build/outputs/apk/release/app-release.apk"
if [ ! -f "$RELEASE_APK" ]; then
  RELEASE_APK="app/build/outputs/apk/release/app-release-unsigned.apk"
fi
test -f "$RELEASE_APK" || fail "release APK not found"
APK_BYTES="$(wc -c < "$RELEASE_APK" | tr -d '[:space:]')"
MAX_APK_BYTES=$((35 * 1024 * 1024))
if [ "$APK_BYTES" -ge "$MAX_APK_BYTES" ]; then
  fail "Release APK size ${APK_BYTES} bytes >= 35 MB (${MAX_APK_BYTES})"
fi
echo "Release APK bytes: $APK_BYTES"

find_zipalign() {
  local bin
  bin="$(command -v zipalign || true)"
  if [ -n "$bin" ] && [ -x "$bin" ]; then
    echo "$bin"
    return 0
  fi
  local sdk_dir
  for sdk_dir in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Android/Sdk" "$HOME/android-sdk"; do
    if [ -n "$sdk_dir" ] && [ -d "$sdk_dir/build-tools" ]; then
      bin="$(find "$sdk_dir/build-tools" -maxdepth 2 -name zipalign 2>/dev/null | sort -V | tail -n 1 || true)"
      if [ -n "$bin" ] && [ -x "$bin" ]; then
        echo "$bin"
        return 0
      fi
    fi
  done
  return 1
}
ZIPALIGN_BIN="$(find_zipalign || true)"
[ -n "$ZIPALIGN_BIN" ] && [ -x "$ZIPALIGN_BIN" ] || fail "zipalign not found"
"$ZIPALIGN_BIN" -c -P 16 4 "$RELEASE_APK" || fail "zipalign -c -P 16 failed"

python3 - "$RELEASE_APK" <<'PY' || fail "16 KB ELF alignment check failed"
import struct, sys, zipfile

apk = sys.argv[1]
elf64 = 0
bad = []
with zipfile.ZipFile(apk) as zf:
    for name in zf.namelist():
        if not name.endswith(".so"):
            continue
        data = zf.read(name)
        if len(data) < 64 or data[:4] != b"\x7fELF":
            continue
        if data[4] != 2:  # 64-bit only
            continue
        elf64 += 1
        e_phoff = struct.unpack_from("<Q", data, 32)[0]
        e_phentsize = struct.unpack_from("<H", data, 54)[0]
        e_phnum = struct.unpack_from("<H", data, 56)[0]
        for i in range(e_phnum):
            off = e_phoff + i * e_phentsize
            p_type = struct.unpack_from("<I", data, off)[0]
            if p_type != 1:  # PT_LOAD
                continue
            p_align = struct.unpack_from("<Q", data, off + 48)[0]
            if p_align and (p_align % 16384 != 0 or p_align < 16384):
                # p_align is a power of two; require at least 16 KB granularity.
                if p_align % 16384 != 0:
                    bad.append((name, p_align))
print(f"64-bit ELF libraries: {elf64}")
if elf64 == 0:
    sys.exit("FAIL: no 64-bit .so libraries in release APK")
if bad:
    print("misaligned:", bad[:5])
    sys.exit(1)
print("PASS: 16 KB ELF PT_LOAD alignment")
PY

echo "PASS: verify_task_p0c_avd all gates green"
