#!/usr/bin/env bash
set -euo pipefail


REPO_ROOT="${REPO_ROOT:-$(cd "$(dirname "$0")/.." && pwd)}"
OUT_DIR="${OUT_DIR:-/tmp/kinetix-task-011a-avd}"
mkdir -p "$OUT_DIR"
cd "$REPO_ROOT"


echo "=== [1/8] Cumulative Regression Invariants (Forbidden-5 SHA-256, coreV100, Audio ABI) ==="
python3 - "$REPO_ROOT" "$OUT_DIR/cumulative_invariants.json" << 'PY'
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


echo "=== [2/8] Multi-GPU GLSL ES 3.00 Static + glslangValidator Gate ==="
GLSL_ARGS=(--repo-root "$REPO_ROOT" --json-out "$OUT_DIR/shaders.json")
if command -v glslangValidator >/dev/null 2>&1 || [ "${CI:-false}" = "true" ]; then
  GLSL_ARGS+=(--require-glslang)
fi
python3 scripts/verify_all_shaders_glslang.py "${GLSL_ARGS[@]}"


echo "=== [3/8] Full Module Unit Tests + Rust cargo test ==="
cargo test --manifest-path engine-media/rust/Cargo.toml
./gradlew \
  :core-model:test \
  :core-evaluator:test \
  :core-platform-api:testDebugUnitTest \
  :engine-media:testDebugUnitTest \
  :engine-render:testDebugUnitTest \
  :ui-studio:testDebugUnitTest \
  :app:testDebugUnitTest \
  --console=plain


echo "=== [4/8] Android Lint + Standalone ktlint-1.8.0 ==="
./gradlew lintDebug --console=plain
KTLINT_BIN="${KTLINT_BIN:-$HOME/.cache/check-on-phone/ktlint-1.8.0}"
if [ ! -x "$KTLINT_BIN" ]; then
  KTLINT_BIN="$(command -v ktlint || true)"
fi
test -n "$KTLINT_BIN" && test -x "$KTLINT_BIN" || {
  echo "FAIL: Standalone ktlint binary not found at \$HOME/.cache/check-on-phone/ktlint-1.8.0 or PATH" >&2
  exit 1
}
"$KTLINT_BIN" --relative \
  "app/src/**/*.kt" \
  "core-evaluator/src/**/*.kt" \
  "core-model/src/**/*.kt" \
  "core-platform-api/src/**/*.kt" \
  "engine-media/src/**/*.kt" \
  "engine-render/src/**/*.kt" \
  "ui-studio/src/**/*.kt"


echo "=== [5/8] Dead-Wire Audit (dead_wire_count == 0) ==="
python3 scripts/audit_dead_wires.py


echo "=== [6/8] Fail-Closed Release Signing Negative Test ==="
if env -u KINETIX_KEYSTORE_PATH -u KINETIX_KEYSTORE_PASSWORD -u KINETIX_KEY_ALIAS -u KINETIX_KEY_PASSWORD \
  ./gradlew :app:bundleRelease --console=plain >"$OUT_DIR/failclosed_check.log" 2>&1; then
  if [ ! -f "$REPO_ROOT/keystore.properties" ]; then
    echo "FAIL: :app:bundleRelease succeeded without signing credentials!" >&2
    exit 1
  fi
  echo "INFO: keystore.properties present locally; skipped missing-credential negative test."
else
  grep -q "FAIL-CLOSED RELEASE SIGNING" "$OUT_DIR/failclosed_check.log" \
    || { echo "FAIL: bundleRelease failed for unexpected reason:" >&2; tail -n 30 "$OUT_DIR/failclosed_check.log" >&2; exit 1; }
  echo "PASS: :app:bundleRelease failed closed without release signing credentials."
fi


echo "=== [7/8] Assemble Debug/Release APKs + Bundle Release AAB ==="
SIGN_FLAG=()
if [ -z "${KINETIX_KEYSTORE_PATH:-}" ] && [ ! -f "$REPO_ROOT/keystore.properties" ]; then
  SIGN_FLAG=(-PkinetixAllowDebugSign=true)
fi
./gradlew :app:assembleDebug :app:assembleRelease :app:bundleRelease "${SIGN_FLAG[@]}" --console=plain


echo "=== [8/8] Release AAB + APK Compliance Verifier ==="
python3 scripts/verify_release_aab.py --json-out "$OUT_DIR/release_aab.json"


echo "PASS: scripts/verify_task_011a_avd.sh succeeded."
