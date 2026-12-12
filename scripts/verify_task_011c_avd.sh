#!/usr/bin/env bash
set -euo pipefail


# Kinetix3D Studio — TASK-011C Consolidated Build, Rust + JVM Unit Test, Lint,
# Release APK/AAB Compliance, Cumulative Regression Static Audit & API <= 36 AVD E2E Gate.
# Run heavy Gradle/Cargo stages exclusively on the remote build VM (`ssh kinetix3d-tunnel`).


ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"


OUT_DIR="${OUT_DIR:-$ROOT_DIR/build/task_011c_verify}"
mkdir -p "$OUT_DIR"
SUMMARY_LOG="$OUT_DIR/verify_summary.log"
: > "$SUMMARY_LOG"
log() { echo "[$(date +%H:%M:%S)] $*" | tee -a "$SUMMARY_LOG"; }


# ---------------------------------------------------------------------------
# Gate 0: Cumulative Regression Pre-Flight (Forbidden-5 + AndroidManifest.xml
# SHA-256, coreV100==14, KINETIX_AUDIO_ABI_VERSION==4, unconditional glslang)
# ---------------------------------------------------------------------------
log "GATE 0: Verifying Forbidden-5 + AndroidManifest.xml SHA-256 hashes and core invariants..."
python3 - "$ROOT_DIR" <<'PY'
import hashlib
import pathlib
import re
import sys


root = pathlib.Path(sys.argv[1])
pinned_files = {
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
    "app/src/main/AndroidManifest.xml":
        "c04faf45395bee98d89eee159bf3227fd846878be1ff8fd6818021c56f77ce9a",
}
for rel, exp in pinned_files.items():
    fp = root / rel
    assert fp.is_file(), f"Missing pinned file: {rel}"
    actual = hashlib.sha256(fp.read_bytes()).hexdigest().lower()
    assert actual == exp, f"Hash drift on {rel}: {actual} != {exp}"


schema_txt = (root / "core-model/src/main/kotlin/com/kinetix3d/model/KinetixOperatorSchema.kt").read_text(encoding="utf-8")
m_core = re.search(r"val coreV100:\s*List<KinetixOperatorSchema>\s*=\s*listOf\((.*?)\)", schema_txt, re.DOTALL)
core_items = [x.strip() for x in m_core.group(1).split(",") if x.strip()] if m_core else []
assert len(core_items) == 14, f"coreV100.size={len(core_items)} != 14"


rust_txt = (root / "engine-media/rust/src/lib.rs").read_text(encoding="utf-8")
m_abi = re.search(r"const\s+KINETIX_AUDIO_ABI_VERSION:\s*jint\s*=\s*(\d+)\s*;", rust_txt)
abi_ver = int(m_abi.group(1)) if m_abi else -1
assert abi_ver == 4, f"KINETIX_AUDIO_ABI_VERSION={abi_ver} != 4"
print(f"GATE0_INVARIANTS_OK pinned={len(pinned_files)} coreV100={len(core_items)} abi={abi_ver}")
PY


python3 "$ROOT_DIR/scripts/verify_all_shaders_glslang.py" --repo-root "$ROOT_DIR" --require-glslang \
  --json-out "$OUT_DIR/shaders.json" | tee "$OUT_DIR/shaders_glslang.log"


# ---------------------------------------------------------------------------
# Gate 1: Rust cargo test (17/17) + Full JVM unit tests across 8 modules
#         (cumulative >= 1195 tests + 21 required JUnit XMLs incl. 011A + 011B + 011C)
# ---------------------------------------------------------------------------
log "GATE 1: Running Rust cargo test and full JVM unit tests across all 8 modules..."
cargo test --manifest-path engine-media/rust/Cargo.toml 2>&1 | tee "$OUT_DIR/cargo_test.log"


./gradlew --no-daemon \
  :core-model:test \
  :core-evaluator:test \
  :core-platform-api:testDebugUnitTest \
  :engine-media:testDebugUnitTest \
  :engine-render:testDebugUnitTest \
  :engine-ai:testDebugUnitTest \
  :ui-studio:testDebugUnitTest \
  :app:testDebugUnitTest \
  2>&1 | tee "$OUT_DIR/gradle_unit_tests.log"


python3 - "$ROOT_DIR" <<'PY'
import pathlib
import sys
import xml.etree.ElementTree as ET


root = pathlib.Path(sys.argv[1])
required_xmls = [
    # Core & pre-existing invariants
    "core-model/build/test-results/test/TEST-com.kinetix3d.model.OperatorCatalogTest.xml",
    "core-model/build/test-results/test/TEST-com.kinetix3d.model.ProjectStateTest.xml",
    "core-platform-api/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.platform.project.PortableProjectArchiveTest.xml",
    "engine-media/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.media.ProxyCacheManagerTest.xml",
    "engine-media/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.media.BeatDetectorTest.xml",
    "engine-media/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.media.ThermalThrottlePolicyTest.xml",
    # TASK-011A cumulative regression suites (4 XMLs)
    "app/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.studio.ReleaseHardeningInvariantsTest.xml",
    "engine-render/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.render.GlslEs300PortabilityTest.xml",
    "engine-render/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.render.ReferenceCountedFboPoolTest.xml",
    "engine-render/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.render.stage3d.PbrLightRigCubemapTest.xml",
    # TASK-011B cumulative regression suites (4 XMLs)
    "core-model/build/test-results/test/TEST-com.kinetix3d.model.GpuCodecQuirksEnforcementTest.xml",
    "engine-media/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.media.OfflineAudioMixerDriftTest.xml",
    "engine-media/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.media.PtsIndexSeekIntegrationTest.xml",
    "engine-render/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.render.HdrToneMapPolicyTest.xml",
    # TASK-011C new unit test suites (7 XMLs)
    "engine-media/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.media.WaveformPyramidCodecTest.xml",
    "engine-media/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.media.StreamingBeatAnalyzerTest.xml",
    "core-platform-api/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.platform.project.PortableProjectArchiveSafTest.xml",
    "engine-media/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.media.ProxyCacheManagerExtendedTest.xml",
    "engine-media/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.media.ThermalPreviewPolicyTest.xml",
    "core-platform-api/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.platform.api.ThermalStatusFlowTest.xml",
    "app/build/test-results/testDebugUnitTest/TEST-com.kinetix3d.studio.ExportThermalWarningTest.xml",
]
module_dirs = [
    "core-model/build/test-results/test",
    "core-evaluator/build/test-results/test",
    "core-platform-api/build/test-results/testDebugUnitTest",
    "engine-media/build/test-results/testDebugUnitTest",
    "engine-render/build/test-results/testDebugUnitTest",
    "ui-studio/build/test-results/testDebugUnitTest",
    "app/build/test-results/testDebugUnitTest",
]
for rel in required_xmls:
    p = root / rel
    assert p.is_file(), f"Missing required JUnit XML: {rel}"
    suite = ET.parse(p).getroot()
    tests = int(suite.attrib.get("tests", "0"))
    failures = int(suite.attrib.get("failures", "0"))
    errors = int(suite.attrib.get("errors", "0"))
    assert tests > 0, f"Zero tests executed in {rel}"
    assert failures == 0 and errors == 0, f"Test failures in {rel}: failures={failures} errors={errors}"


total_tests = 0
for mdir in module_dirs:
    d = root / mdir
    xmls = sorted(d.glob("TEST-*.xml")) if d.is_dir() else []
    assert xmls, f"No JUnit XMLs found in {mdir}"
    for x in xmls:
        s = ET.parse(x).getroot()
        t = int(s.attrib.get("tests", "0"))
        f = int(s.attrib.get("failures", "0"))
        e = int(s.attrib.get("errors", "0"))
        assert f == 0 and e == 0, f"Failure in {x}: failures={f} errors={e}"
        total_tests += t


assert total_tests >= 1195, f"Cumulative JVM test regression: total_tests={total_tests} < 1195"
print(f"JUNIT_XML_OK required={len(required_xmls)} modules={len(module_dirs)} total_tests={total_tests} (>=1195)")
PY


# ---------------------------------------------------------------------------
# Gate 2: lintDebug + Debug/Release APKs + Release AAB + verify_release_aab.py
# ---------------------------------------------------------------------------
log "GATE 2: Running lintDebug, assembling Debug/Release APKs + Release AAB, and running verify_release_aab.py..."
./gradlew --no-daemon \
  :app:lintDebug \
  :app:assembleDebug \
  :app:assembleRelease \
  :app:bundleRelease \
  -PkinetixAllowDebugSign=true \
  2>&1 | tee "$OUT_DIR/gradle_apk_aab.log"


python3 "$ROOT_DIR/scripts/verify_release_aab.py" --json-out "$OUT_DIR/release_aab.json" \
  | tee "$OUT_DIR/release_aab.log"


# ---------------------------------------------------------------------------
# Gate 3: Dual Debug + Release Merged Manifest Permission Audit
# ---------------------------------------------------------------------------
log "GATE 3: Auditing debug and release merged manifests..."
python3 - "$ROOT_DIR" <<'PY'
import pathlib
import re
import sys


root = pathlib.Path(sys.argv[1])


def resolve_manifest(variant: str) -> pathlib.Path:
    primary = root / f"app/build/intermediates/merged_manifests/{variant}/process{variant.capitalize()}MainManifest/AndroidManifest.xml"
    if primary.is_file():
        return primary
    candidates = sorted((root / f"app/build/intermediates/merged_manifests/{variant}").glob("*/AndroidManifest.xml"))
    assert candidates, f"Missing merged manifest for variant={variant}"
    return candidates[0]


manifests = [resolve_manifest("debug"), resolve_manifest("release")]
forbidden = [
    r"android\.permission\.INTERNET",
    r"android\.permission\.CAMERA",
    r"android\.permission\.RECORD_AUDIO",
    r"android\.permission\.READ_MEDIA_[A-Z_]+",
]
for mf in manifests:
    text = mf.read_text(encoding="utf-8")
    for pat in forbidden:
        m = re.search(pat, text)
        assert not m, f"Forbidden permission {m.group(0)} found in {mf}"
print(f"MANIFEST_AUDIT_OK checked={[str(m.relative_to(root)) for m in manifests]}")
PY


# ---------------------------------------------------------------------------
# Gate 4: Dead-Wire Audit + Scoped ktlint-1.8.0 + God-File Line Caps
# ---------------------------------------------------------------------------
log "GATE 4: Running audit_dead_wires.py, scoped ktlint-1.8.0, and god-file line cap checks..."
python3 scripts/audit_dead_wires.py --check-git-base main --json-out "$OUT_DIR/dead_wires.json" | tee "$OUT_DIR/dead_wires.log"


KTLINT_BIN="${KTLINT_BIN:-$HOME/.cache/check-on-phone/ktlint-1.8.0}"
if [ ! -x "$KTLINT_BIN" ]; then
  KTLINT_BIN="$(command -v ktlint-1.8.0 || command -v ktlint || true)"
fi
if [ -z "$KTLINT_BIN" ] || [ ! -x "$KTLINT_BIN" ]; then
  log "FAIL: Standalone ktlint binary not found at \$HOME/.cache/check-on-phone/ktlint-1.8.0 or PATH"
  exit 1
fi
"$KTLINT_BIN" --relative \
  "app/src/**/*.kt" \
  "core-evaluator/src/**/*.kt" \
  "core-model/src/**/*.kt" \
  "core-platform-api/src/**/*.kt" \
  "engine-media/src/**/*.kt" \
  "engine-render/src/**/*.kt" \
  "ui-studio/src/**/*.kt" \
  2>&1 | tee "$OUT_DIR/ktlint.log"


python3 - "$ROOT_DIR" <<'PY'
import pathlib
import sys


root = pathlib.Path(sys.argv[1])
sd = len((root / "ui-studio/src/main/kotlin/com/kinetix3d/ui/StudioDialogs.kt").read_text(encoding="utf-8").splitlines())
dag = len((root / "engine-render/src/main/kotlin/com/kinetix3d/render/DagRenderExecutor.kt").read_text(encoding="utf-8").splitlines())
assert sd <= 1500, f"StudioDialogs.kt still too large: {sd} lines > 1500"
assert dag <= 1080, f"DagRenderExecutor.kt still too large: {dag} lines > 1080"
print(f"DECOMP_LINE_COUNTS_OK StudioDialogs={sd} (<=1500) DagRenderExecutor={dag} (<=1080)")
PY


# ---------------------------------------------------------------------------
# Gate 5: API <= 36 AVD ADB E2E Functional Smoke Suite
# ---------------------------------------------------------------------------
if [ "${SKIP_AVD:-0}" != "1" ]; then
  log "GATE 5: Running API <= 36 AVD ADB E2E functional smoke suite..."
  AVD_SERIAL="$(adb devices | awk '/^emulator-[0-9]+\tdevice$/ {print $1; exit}')"
  if [ -z "$AVD_SERIAL" ]; then
    log "FAIL: No running AVD emulator found (start an API <= 36 AVD or set SKIP_AVD=1 on headless VM)"
    exit 1
  fi
  AVD_SDK="$(adb -s "$AVD_SERIAL" shell getprop ro.build.version.sdk | tr -d '\r')"
  if [ "${AVD_SDK:-99}" -gt 36 ]; then
    log "FAIL: AVD API level $AVD_SDK > 36"
    exit 1
  fi
  DEBUG_APK="$(find app/build/outputs/apk/debug -maxdepth 2 -name '*.apk' | head -n 1)"
  if [ -z "$DEBUG_APK" ] || [ ! -f "$DEBUG_APK" ]; then
    log "FAIL: Debug APK not found for AVD smoke suite"
    exit 1
  fi
  PKG="com.kinetix3d.studio"
  ACTIVITY="$PKG/.MainActivity"
  adb -s "$AVD_SERIAL" uninstall "$PKG" >/dev/null 2>&1 || true
  adb -s "$AVD_SERIAL" install -r "$DEBUG_APK" | tee "$OUT_DIR/avd_install.log"
  adb -s "$AVD_SERIAL" shell am force-stop "$PKG" >/dev/null 2>&1 || true
  adb -s "$AVD_SERIAL" logcat -c


  adb -s "$AVD_SERIAL" shell am start -W -n "$ACTIVITY" --ez kinetix_open_projects true >/dev/null
  sleep 2
  PID_1="$(adb -s "$AVD_SERIAL" shell pidof -s "$PKG" 2>/dev/null | tr -d '\r' || true)"
  adb -s "$AVD_SERIAL" exec-out screencap -p > "$OUT_DIR/avd_projects.png"


  adb -s "$AVD_SERIAL" shell am start -W -n "$ACTIVITY" --ez kinetix_open_settings true >/dev/null
  sleep 2
  adb -s "$AVD_SERIAL" exec-out screencap -p > "$OUT_DIR/avd_settings.png"


  adb -s "$AVD_SERIAL" shell am start -W -n "$ACTIVITY" \
    --es kinetix_simulate_thermal "MODERATE" --ez kinetix_open_export_sheet true >/dev/null
  sleep 2
  PID_2="$(adb -s "$AVD_SERIAL" shell pidof -s "$PKG" 2>/dev/null | tr -d '\r' || true)"
  adb -s "$AVD_SERIAL" exec-out screencap -p > "$OUT_DIR/avd_thermal_export.png"
  if [ -n "$PID_1" ]; then
    adb -s "$AVD_SERIAL" logcat -d -v time --pid="$PID_1" > "$OUT_DIR/avd_smoke_logcat.txt"
  else
    adb -s "$AVD_SERIAL" logcat -d -v time > "$OUT_DIR/avd_smoke_logcat.txt"
  fi
  adb -s "$AVD_SERIAL" shell am force-stop "$PKG" >/dev/null 2>&1 || true


  python3 - "$OUT_DIR" "$PID_1" "$PID_2" <<'PY'
import os
import re
import subprocess
import sys


out_dir, pid1, pid2 = sys.argv[1], sys.argv[2].strip(), sys.argv[3].strip()
assert pid1 and pid2 and pid1 == pid2, f"AVD app PID unstable or crashed: {pid1!r} -> {pid2!r}"


for name in ("avd_projects.png", "avd_settings.png", "avd_thermal_export.png"):
    path = os.path.join(out_dir, name)
    assert os.path.isfile(path) and os.path.getsize(path) > 4096, f"Invalid AVD screenshot: {path}"
    raw = open(path, "rb").read()
    assert raw[:8] == b"\x89PNG\r\n\x1a\n", f"Bad PNG magic: {path}"
    try:
        from PIL import Image, ImageStat
        luma = ImageStat.Stat(Image.open(path).convert("L")).mean[0]
    except ImportError:
        gray = subprocess.check_output(["ffmpeg", "-v", "error", "-i", path, "-f", "rawvideo", "-pix_fmt", "gray", "-"])
        luma = sum(gray) / max(len(gray), 1)
    assert luma > 8.0, f"AVD screenshot too dark ({luma:.2f}): {name}"


logcat_txt = open(os.path.join(out_dir, "avd_smoke_logcat.txt"), encoding="utf-8", errors="replace").read()
lines = logcat_txt.splitlines()


start_re = re.compile(r"StrictMode policy violation|DiskReadViolation|DiskWriteViolation", re.IGNORECASE)
disk_io_re = re.compile(r"DiskReadViolation|DiskWriteViolation", re.IGNORECASE)
frame_re = re.compile(r"(?:StrictMode[^:]*:\s+|\A\s+)(?:at\s+\S+|Caused by:|Suppressed:|\.\.\.\s+\d+\s+more)", re.IGNORECASE)
strictmode_tag_re = re.compile(r"StrictMode", re.IGNORECASE)


blocks, current = [], None
for line in lines:
    if start_re.search(line):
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


app_blocks = [b for b in blocks if disk_io_re.search("\n".join(b)) and "com.kinetix3d." in "\n".join(b)]
assert not app_blocks, f"StrictMode main-thread disk I/O detected on AVD (com.kinetix3d.*): {[' | '.join(b[:4]) for b in app_blocks[:3]]}"


fatal = re.search(r"FATAL EXCEPTION|AndroidRuntime: Process: com\.kinetix3d\.studio", logcat_txt)
assert not fatal, "Fatal crash detected in AVD smoke logcat"
print(f"AVD_SMOKE_OK pid={pid1} app_strict_mode_io=0 screenshots=3")
PY
fi


log "PASS: verify_task_011c_avd.sh completed all gates."
