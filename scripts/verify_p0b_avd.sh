#!/usr/bin/env bash
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"


# 1. Forbidden-6 untouched relative to shared P0-0 base branch
FORBIDDEN=(
  "gradle/libs.versions.toml"
  "settings.gradle.kts"
  "app/src/main/AndroidManifest.xml"
  "core-model/src/main/kotlin/com/kinetix3d/model/ProjectState.kt"
  "engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuad.kt"
  "engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuadEs3.kt"
)
BASE_REF="${P0B_BASE_REF:-feat/wave-p0-base}"
test -z "$(git diff --name-only "$BASE_REF" -- "${FORBIDDEN[@]}")"


# 2. Dead-wire & hygiene audit (0 dead widget callbacks, 0 forbidden edits)
python3 scripts/audit_dead_wires.py --repo-root "$REPO_ROOT" --check-git-base "$BASE_REF"


# 3. ktlint on touched Kotlin files
KTLINT_BIN="$(command -v ktlint || echo "$HOME/.cache/check-on-phone/ktlint-1.8.0")"
test -x "$KTLINT_BIN"
mapfile -t TOUCHED_KT < <(git diff --name-only --diff-filter=ACMR "$BASE_REF" -- '*.kt')
if [ "${#TOUCHED_KT[@]}" -gt 0 ]; then
  "$KTLINT_BIN" --relative "${TOUCHED_KT[@]}"
fi


# 4. Pure JVM unit tests + Android unit tests + Android lint + APK builds
./gradlew --no-daemon \
  :core-model:test :core-evaluator:test \
  :engine-render:testDebugUnitTest :ui-studio:testDebugUnitTest :app:testDebugUnitTest \
  :app:lintDebug :app:assembleDebug :app:assembleRelease --console=plain


# 5. Release APK size (< 35 MB) & 16 KB ELF alignment
RELEASE_APK="app/build/outputs/apk/release/app-release-unsigned.apk"
test -f "$RELEASE_APK" || RELEASE_APK="app/build/outputs/apk/release/app-release.apk"
test "$(stat -c%s "$RELEASE_APK")" -lt 36700160
zipalign -c -P 16 4 "$RELEASE_APK"


# 6. Compose UI Real-Pointer Tests on AVD (non-GPU)
./gradlew --no-daemon :ui-studio:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.kinetix3d.ui.P0BPointerGestureTest \
  --console=plain
