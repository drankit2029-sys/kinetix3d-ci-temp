#!/usr/bin/env bash
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

BASE_REF="${1:-${P00_BASE_REF:-main}}"

# 1. Full unit-test suite, :ui-studio androidTest compile, Android Lint & Debug/Release builds
./gradlew --no-daemon \
  :core-model:test \
  :core-evaluator:test \
  :core-platform-api:testDebugUnitTest \
  :engine-media:testDebugUnitTest \
  :engine-render:testDebugUnitTest \
  :ui-studio:testDebugUnitTest \
  :app:testDebugUnitTest \
  :ui-studio:assembleDebugAndroidTest \
  :ui-studio:lintDebug \
  :engine-render:lintDebug \
  :app:lintDebug \
  :app:assembleDebug \
  :app:assembleRelease \
  --console=plain

# 2. Release APK size (< 35 MB), zipalign 16 KB page alignment & ELF PT_LOAD 16 KB check
RELEASE_APK="app/build/outputs/apk/release/app-release.apk"
if [ ! -f "$RELEASE_APK" ]; then
  RELEASE_APK="app/build/outputs/apk/release/app-release-unsigned.apk"
fi
test -f "$RELEASE_APK"
APK_BYTES="$(wc -c < "$RELEASE_APK" | tr -d '[:space:]')"
MAX_APK_BYTES=$((35 * 1024 * 1024))
if [ "$APK_BYTES" -ge "$MAX_APK_BYTES" ]; then
  echo "FAIL: Release APK size ${APK_BYTES} bytes >= 35 MB (${MAX_APK_BYTES})" >&2
  exit 1
fi

find_zipalign() {
  local bin
  bin="$(command -v zipalign || true)"
  if [ -n "$bin" ] && [ -x "$bin" ]; then
    echo "$bin"
    return 0
  fi

  local local_sdk=""
  if [ -f "local.properties" ]; then
    local_sdk="$(grep -E '^sdk\.dir=' local.properties | head -n 1 | cut -d= -f2- | sed 's/\\:/:/g; s/\\\\/\\/g' || true)"
  fi

  local sdk_dir
  for sdk_dir in \
    "${ANDROID_HOME:-}" \
    "${ANDROID_SDK_ROOT:-}" \
    "$local_sdk" \
    "$HOME/Android/Sdk" \
    "$HOME/android-sdk"; do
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
if [ -z "$ZIPALIGN_BIN" ] || [ ! -x "$ZIPALIGN_BIN" ]; then
  echo "FAIL: zipalign not found in PATH, ANDROID_HOME, ANDROID_SDK_ROOT, local.properties, \$HOME/Android/Sdk, or \$HOME/android-sdk" >&2
  exit 1
fi
"$ZIPALIGN_BIN" -c -P 16 4 "$RELEASE_APK"

python3 - "$RELEASE_APK" <<'PY'
import struct, sys, zipfile

apk_path = sys.argv[1]
elf64_count = 0
with zipfile.ZipFile(apk_path, "r") as zf:
    so_entries = [n for n in zf.namelist() if n.startswith("lib/") and n.endswith(".so")]
    if not so_entries:
        raise SystemExit("FAIL: No native .so libraries found in release APK")
    for name in so_entries:
        data = zf.read(name)
        if len(data) < 64 or data[:4] != b"\x7fELF":
            raise SystemExit(f"FAIL: Invalid ELF header in {name}")
        elf_class = data[4]
        if elf_class != 2:
            continue  # 16 KB PT_LOAD requirement applies to 64-bit ABIs (arm64-v8a / x86_64)
        elf64_count += 1
        e_phoff = struct.unpack_from("<Q", data, 32)[0]
        e_phentsize, e_phnum = struct.unpack_from("<HH", data, 54)
        pt_load_count = 0
        for i in range(e_phnum):
            off = e_phoff + i * e_phentsize
            p_type = struct.unpack_from("<I", data, off)[0]
            if p_type == 1:  # PT_LOAD
                pt_load_count += 1
                p_align = struct.unpack_from("<Q", data, off + 48)[0]
                if p_align < 16384 or (p_align % 16384) != 0:
                    raise SystemExit(f"FAIL: {name} PT_LOAD p_align={p_align} is not a positive 16 KB multiple")
        if pt_load_count < 1:
            raise SystemExit(f"FAIL: {name} has 0 PT_LOAD segments")
if elf64_count < 10:
    raise SystemExit(f"FAIL: Expected >= 10 64-bit .so libs in release APK, found {elf64_count}")
print(f"PASS: Verified 16 KB ELF PT_LOAD alignment across {elf64_count} 64-bit native libs ({len(so_entries)} total .so)")
PY

# 3. Touched + untracked Kotlin files ktlint (0 violations)
KTLINT_BIN="$(command -v ktlint || echo "$HOME/.cache/check-on-phone/ktlint-1.8.0")"
test -x "$KTLINT_BIN"
mapfile -t TOUCHED_KT < <(
  {
    git diff --name-only --diff-filter=ACMR "$BASE_REF" -- '*.kt'
    git ls-files --others --exclude-standard -- '*.kt'
  } | sort -u
)
if [ "${#TOUCHED_KT[@]}" -gt 0 ]; then
  "$KTLINT_BIN" --relative "${TOUCHED_KT[@]}"
fi

# 4. Dead-wire audit (Rules 1-4 active; --check-git-base applies to downstream tracks P0-A..D)
python3 scripts/audit_dead_wires.py --repo-root "$REPO_ROOT"

# 5. Track P0-0 footprint & settings.gradle.kts hygiene check
if grep -q 'mavenLocal' settings.gradle.kts; then
  echo "FAIL: mavenLocal() still present in settings.gradle.kts" >&2
  exit 1
fi
python3 - "$BASE_REF" <<'PY'
import subprocess, sys

base_ref = sys.argv[1]
allowed = {
    "engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuad.kt",
    "engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuadEs3.kt",
    "engine-render/src/main/kotlin/com/kinetix3d/render/text/TextRangeSelector.kt",
    "engine-render/src/test/kotlin/com/kinetix3d/render/FullscreenQuadConstructibilityTest.kt",
    "engine-render/src/test/kotlin/com/kinetix3d/render/VelocityTimeRemapEvalTest.kt",
    "app/src/main/AndroidManifest.xml",
    "app/src/main/res/xml/file_paths.xml",
    "app/src/main/java/com/kinetix3d/studio/DeepLinkUriSanitizer.kt",
    "app/src/main/java/com/kinetix3d/studio/MainActivity.kt",
    "app/src/test/java/com/kinetix3d/studio/DeepLinkUriSanitizerTest.kt",
    "core-model/src/main/kotlin/com/kinetix3d/model/ProjectState.kt",
    "core-model/src/main/kotlin/com/kinetix3d/model/StudioClipboardHelper.kt",
    "core-model/src/test/kotlin/com/kinetix3d/model/ProjectStateInvariantsTest.kt",
    "core-model/src/test/kotlin/com/kinetix3d/model/StudioClipboardHelperTest.kt",
    "ui-studio/src/main/kotlin/com/kinetix3d/ui/KinetixStudioApp.kt",
    "ui-studio/src/main/kotlin/com/kinetix3d/ui/state/MediaImportCoordinator.kt",
    "gradle/libs.versions.toml",
    "settings.gradle.kts",
    "ui-studio/build.gradle.kts",
    "scripts/verify_p00_base.sh",
}
diff_out = subprocess.check_output(
    ["git", "diff", "--name-only", base_ref], text=True
).splitlines()
untracked = subprocess.check_output(
    ["git", "ls-files", "--others", "--exclude-standard"], text=True
).splitlines()
unexpected = sorted((set(diff_out) | set(untracked)) - allowed)
if unexpected:
    raise SystemExit(f"FAIL: Files outside P0-0 footprint: {unexpected}")
print("PASS: Track P0-0 file footprint verified")
PY

# 6. Dual (debug + release) merged-manifest permission allowlist, attributes, deep links & file_paths.xml XML validation
DEBUG_MANIFEST="app/build/intermediates/merged_manifests/debug/processDebugManifest/AndroidManifest.xml"
RELEASE_MANIFEST="app/build/intermediates/merged_manifests/release/processReleaseManifest/AndroidManifest.xml"
test -f "$DEBUG_MANIFEST"
test -f "$RELEASE_MANIFEST"
python3 - "$DEBUG_MANIFEST" "$RELEASE_MANIFEST" "app/src/main/res/xml/file_paths.xml" <<'PY'
import sys
import xml.etree.ElementTree as ET

ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
debug_manifest, release_manifest, file_paths_path = sys.argv[1], sys.argv[2], sys.argv[3]

allowed_permissions = {
    "android.permission.FOREGROUND_SERVICE",
    "android.permission.FOREGROUND_SERVICE_MEDIA_PROCESSING",
    "android.permission.POST_NOTIFICATIONS",
    "android.permission.VIBRATE",
    "android.permission.WRITE_EXTERNAL_STORAGE",
    "com.kinetix3d.studio.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
}
required_cfg = {
    "orientation", "screenSize", "smallestScreenSize", "screenLayout",
    "density", "layoutDirection", "keyboard", "keyboardHidden",
    "navigation", "uiMode", "fontScale",
}


def audit_manifest(manifest_path: str) -> None:
    root = ET.parse(manifest_path).getroot()
    for perm in root.findall("uses-permission") + root.findall("uses-permission-sdk-23"):
        name = perm.attrib.get(f"{ANDROID_NS}name", "")
        if name not in allowed_permissions:
            raise SystemExit(f"FAIL ({manifest_path}): Unexpected permission in merged manifest: {name}")
        if name == "android.permission.WRITE_EXTERNAL_STORAGE":
            if perm.attrib.get(f"{ANDROID_NS}maxSdkVersion") != "28":
                raise SystemExit(f"FAIL ({manifest_path}): WRITE_EXTERNAL_STORAGE must carry android:maxSdkVersion=\"28\"")

    gles_ok = any(
        f.attrib.get(f"{ANDROID_NS}glEsVersion") == "0x00030000"
        and f.attrib.get(f"{ANDROID_NS}required") == "true"
        for f in root.findall("uses-feature")
    )
    if not gles_ok:
        raise SystemExit(f"FAIL ({manifest_path}): Missing required GLES 3.0 <uses-feature>")

    app = root.find("application")
    if app is None:
        raise SystemExit(f"FAIL ({manifest_path}): Missing <application> element")
    if app.attrib.get(f"{ANDROID_NS}hardwareAccelerated") != "true":
        raise SystemExit(f"FAIL ({manifest_path}): <application> must set android:hardwareAccelerated=\"true\"")
    if app.attrib.get(f"{ANDROID_NS}largeHeap") == "true":
        raise SystemExit(f"FAIL ({manifest_path}): <application> must not set android:largeHeap=\"true\"")

    main_act = None
    for act in app.findall("activity"):
        name = act.attrib.get(f"{ANDROID_NS}name", "")
        if name.endswith(".MainActivity") or name == "com.kinetix3d.studio.MainActivity":
            main_act = act
            break
    if main_act is None:
        raise SystemExit(f"FAIL ({manifest_path}): MainActivity not found in merged manifest")

    cfg_tokens = set(main_act.attrib.get(f"{ANDROID_NS}configChanges", "").split("|"))
    missing_cfg = required_cfg - cfg_tokens
    if missing_cfg:
        raise SystemExit(f"FAIL ({manifest_path}): MainActivity configChanges missing tokens: {sorted(missing_cfg)}")

    found_custom_scheme = False
    found_https_scheme = False
    for flt in main_act.findall("intent-filter"):
        actions = {a.attrib.get(f"{ANDROID_NS}name") for a in flt.findall("action")}
        cats = {c.attrib.get(f"{ANDROID_NS}name") for c in flt.findall("category")}
        if "android.intent.action.VIEW" not in actions:
            continue
        if not {"android.intent.category.DEFAULT", "android.intent.category.BROWSABLE"}.issubset(cats):
            continue
        data_nodes = flt.findall("data")
        if len(data_nodes) != 1:
            raise SystemExit(f"FAIL ({manifest_path}): Keep ACTION_VIEW <data> entries in separate <intent-filter> blocks")
        d = data_nodes[0].attrib
        scheme = d.get(f"{ANDROID_NS}scheme")
        host = d.get(f"{ANDROID_NS}host")
        prefix = d.get(f"{ANDROID_NS}pathPrefix")
        if scheme == "kinetix3d" and host == "p" and prefix == "/v1/":
            found_custom_scheme = True
        if scheme == "https" and host == "kx3d.app" and prefix == "/p/":
            if flt.attrib.get(f"{ANDROID_NS}autoVerify") == "true":
                raise SystemExit(f"FAIL ({manifest_path}): https://kx3d.app intent-filter must not set android:autoVerify=\"true\"")
            found_https_scheme = True

    if not (found_custom_scheme and found_https_scheme):
        raise SystemExit(f"FAIL ({manifest_path}): Missing expected ACTION_VIEW deep-link intent-filters on MainActivity")

audit_manifest(debug_manifest)
audit_manifest(release_manifest)

fp_root = ET.parse(file_paths_path).getroot()
ext_dl_ok = any(
    e.tag == "external-path" and e.attrib.get("name") == "ext_downloads" and e.attrib.get("path") == "Download/Kinetix3D/"
    for e in fp_root
)
share_cards_ok = any(
    e.tag == "cache-path" and e.attrib.get("name") == "share_cards" and e.attrib.get("path") == "share_cards/"
    for e in fp_root
)
if not (ext_dl_ok and share_cards_ok):
    raise SystemExit("FAIL: file_paths.xml missing ext_downloads or share_cards entries")

print("PASS: Debug and release merged manifests, attributes, deep links, and file_paths.xml verified")
PY

echo "PASS: Track P0-0 base gate green."
