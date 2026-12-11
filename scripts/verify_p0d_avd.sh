#!/usr/bin/env bash
set -euo pipefail


REPO_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$REPO_ROOT"


BASE_REF="${P0D_BASE_REF:-feat/wave-p0-base}"
KTLINT_BIN="${KTLINT_BIN:-$HOME/.cache/check-on-phone/ktlint-1.8.0}"


echo "=== [1/9] Forbidden 6-file check against $BASE_REF ==="
FORBIDDEN=(
  "gradle/libs.versions.toml"
  "settings.gradle.kts"
  "app/src/main/AndroidManifest.xml"
  "core-model/src/main/kotlin/com/kinetix3d/model/ProjectState.kt"
  "engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuad.kt"
  "engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuadEs3.kt"
)
CHANGED_FILES="$(git diff --name-only "$BASE_REF"...HEAD)"
for f in "${FORBIDDEN[@]}"; do
  if printf '%s\n' "$CHANGED_FILES" | grep -Fxq "$f"; then
    echo "FAIL: Forbidden file modified: $f" >&2
    exit 1
  fi
done


echo "=== [2/9] Rust DSP unit tests + Android JNI build ==="
(cd engine-media/rust && cargo test)
./gradlew :engine-media:cargoBuildDebug


echo "=== [3/9] JVM unit test suites (5 modules) ==="
./gradlew \
  :engine-media:testDebugUnitTest \
  :engine-render:testDebugUnitTest \
  :core-platform-api:testDebugUnitTest \
  :ui-studio:testDebugUnitTest \
  :app:testDebugUnitTest


echo "=== [4/9] Library NewApi / minSdk 26 Android Lint ==="
./gradlew \
  :core-platform-api:lintDebug \
  :engine-media:lintDebug \
  :engine-render:lintDebug


echo "=== [5/9] Release APK build, < 35 MB size cap & zipalign -P 16 ==="
./gradlew :app:assembleRelease
RELEASE_APK="$(find app/build/outputs/apk/release -maxdepth 2 -name '*.apk' | head -n 1)"
test -n "$RELEASE_APK" -a -f "$RELEASE_APK"
APK_BYTES="$(stat -c%s "$RELEASE_APK")"
MAX_BYTES=$((35 * 1024 * 1024))
echo "Release APK: $RELEASE_APK ($APK_BYTES bytes)"
if [ "$APK_BYTES" -ge "$MAX_BYTES" ]; then
  echo "FAIL: Release APK exceeds 35 MB ($APK_BYTES >= $MAX_BYTES)" >&2
  exit 1
fi
ZIPALIGN_BIN="$(find "${ANDROID_HOME:-$HOME/Android/Sdk}/build-tools" -name zipalign 2>/dev/null | sort -V | tail -n 1)"
test -n "$ZIPALIGN_BIN"
"$ZIPALIGN_BIN" -c -P 16 4 "$RELEASE_APK"


echo "=== [6/9] 16 KB ELF LOAD alignment check across all >= 10 64-bit .so libs ==="
TMP_SO_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_SO_DIR"' EXIT
unzip -qo "$RELEASE_APK" 'lib/arm64-v8a/*.so' 'lib/x86_64/*.so' -d "$TMP_SO_DIR"
python3 - "$TMP_SO_DIR" << 'PY'
import glob, os, subprocess, sys


so_files = sorted(
    glob.glob(os.path.join(sys.argv[1], "lib/arm64-v8a/*.so"))
    + glob.glob(os.path.join(sys.argv[1], "lib/x86_64/*.so"))
)
assert len(so_files) >= 10, f"Expected >= 10 64-bit .so libraries, found {len(so_files)}"
for so_file in so_files:
    out = subprocess.check_output(["readelf", "-lW", so_file], text=True)
    for line in out.splitlines():
        parts = line.split()
        if parts and parts[0] == "LOAD":
            align = int(parts[-1], 0)
            assert align >= 16384, f"{so_file} has LOAD alignment < 16384: {parts[-1]} ({align})"
print(f"Verified 16 KB ELF LOAD alignment on {len(so_files)} 64-bit .so libraries.")
PY


echo "=== [7/9] Touched Kotlin files ktlint ==="
if [ -x "$KTLINT_BIN" ]; then
  mapfile -t TOUCHED_KT < <(git diff --name-only --diff-filter=ACMR "$BASE_REF"...HEAD | grep -E '\.kt$' || true)
  if [ "${#TOUCHED_KT[@]}" -gt 0 ]; then
    "$KTLINT_BIN" "${TOUCHED_KT[@]}"
  fi
else
  echo "FAIL: ktlint binary not found at $KTLINT_BIN" >&2
  exit 1
fi


echo "=== [8/9] Dead-wire static audit ==="
python3 scripts/audit_dead_wires.py --repo-root "$REPO_ROOT" --check-git-base "$BASE_REF"


echo "=== [9/9] Core node catalog & schema parity invariant (coreV100.size == 14) ==="
./gradlew :core-model:test --tests '*ModelAndCatalogTest*' --tests '*Stage3DSchemaParityTest*'


echo "PASS: verify_p0d_avd.sh completed cleanly."
