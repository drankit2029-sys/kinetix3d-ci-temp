#!/usr/bin/env python3
"""Dead-wire static auditor for Kinetix3D Studio (TASK-FIX-006, stdlib only).

Rules:
  1. Interactive editor widget call-site wiring (ui-studio, excl. declarations
     and @Preview functions): required named callbacks must be passed.
  2. Write-only @Volatile fields (RenderThread.kt, DagRenderExecutor.kt):
     unqualified reads via (?<![\\w.])<name> -- receiver-qualified accesses
     such as ticket.<name> never mask a write-only field.
  3. Swallowed initialisation runCatching (RenderThread.kt,
     MediaCodecSource.kt): runCatching { ...initialize()/createSource()... }
     chained to .getOrDefault()/.getOrNull() without .onFailure + Log.
     Teardown-only blocks (release()/close()/latch.await()/makeCurrent())
     never contain initialize()/createSource() and are ignored.
  4. Dummy local sample curve (StudioDialogs.kt): remember { mutableStateOf(
     sampleCurve ...) } or a DualModeGraphEditor with zero state/callbacks.
  5. Forbidden-file guard (--check-git-base <ref>): zero diff on the six
     forbidden files relative to <ref>.

Exit 0 when dead_wire_count == 0, else 1. JSON: {"status", "dead_wire_count",
"violations": [...]}.
"""

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

FORBIDDEN_FILES = [
    "gradle/libs.versions.toml",
    "settings.gradle.kts",
    "app/src/main/AndroidManifest.xml",
    "core-model/src/main/kotlin/com/kinetix3d/model/ProjectState.kt",
    "engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuad.kt",
    "engine-render/src/main/kotlin/com/kinetix3d/render/FullscreenQuadEs3.kt",
]

WIDGET_CALLBACKS = {
    "Stage3DInspectorPanel": ["onStateChange", "onStateCommit"],
    "Particles3DPhysicsPanel": ["onStateChange", "onStateCommit"],
    "OmniTrackpadDeck": ["onTransientOverridesChanged", "onCommitOverrides"],
    "DualModeGraphEditor": ["onCurveChanged", "onCurveCommit", "onEasingChanged"],
    "PresetShareCardSheet": ["onImportPayload"],
    "LiveGlslEditorSheet": ["onApply"],
}

VOLATILE_FILES = {"RenderThread.kt", "DagRenderExecutor.kt"}
RUNCATCHING_FILES = {"RenderThread.kt", "MediaCodecSource.kt"}


def mask_kotlin(text):
    """Blank comments/strings/char literals, preserving length and newlines."""
    out = list(text)
    n = len(text)
    i = 0

    def blank(a, b):
        for k in range(a, min(b, n)):
            if out[k] != "\n":
                out[k] = " "

    while i < n:
        c = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if c == "/" and nxt == "/":
            j = text.find("\n", i)
            j = n if j < 0 else j
            blank(i, j)
            i = j
        elif c == "/" and nxt == "*":
            j = text.find("*/", i + 2)
            j = n if j < 0 else j + 2
            blank(i, j)
            i = j
        elif text.startswith('"""', i):
            j = text.find('"""', i + 3)
            j = n if j < 0 else j + 3
            blank(i, j)
            i = j
        elif c == '"':
            j = i + 1
            while j < n and text[j] != '"' and text[j] != "\n":
                if text[j] == "\\":
                    j += 1
                j += 1
            j = min(j + 1, n)
            blank(i, j)
            i = j
        elif c == "'":
            # Char literal only when a closing quote is nearby (e.g. '\n', '(').
            j = i + 1
            if j < n and text[j] == "\\":
                j += 2
            else:
                j += 1
            if j < n and text[j] == "'":
                blank(i, j + 1)
                i = j + 1
            else:
                i += 1
        else:
            i += 1
    return "".join(out)


def line_of(text, pos):
    return text.count("\n", 0, pos) + 1


def matching(text, open_pos, open_ch, close_ch):
    """Index of the close char balancing text[open_pos], or -1."""
    depth = 0
    for i in range(open_pos, len(text)):
        ch = text[i]
        if ch == open_ch:
            depth += 1
        elif ch == close_ch:
            depth -= 1
            if depth == 0:
                return i
    return -1


def split_top_level(args):
    parts = []
    depth_paren = depth_brace = depth_bracket = 0
    start = 0
    for i, ch in enumerate(args):
        if ch == "(":
            depth_paren += 1
        elif ch == ")":
            depth_paren -= 1
        elif ch == "{":
            depth_brace += 1
        elif ch == "}":
            depth_brace -= 1
        elif ch == "[":
            depth_bracket += 1
        elif ch == "]":
            depth_bracket -= 1
        elif ch == "," and depth_paren == 0 and depth_brace == 0 and depth_bracket == 0:
            parts.append(args[start:i])
            start = i + 1
    tail = args[start:]
    if tail.strip():
        parts.append(tail)
    return [p for p in (x.strip() for x in parts) if p]


def rel_posix(root, path):
    try:
        return path.resolve().relative_to(root.resolve()).as_posix()
    except Exception:
        return path.as_posix()


def preview_ranges(masked):
    """Body ranges of functions annotated @Preview."""
    ranges = []
    for m in re.finditer(r"@Preview\b", masked):
        fun = re.search(r"\bfun\b", masked[m.end():])
        if not fun:
            continue
        pos = m.end() + fun.end()
        paren = masked.find("(", pos)
        if paren < 0:
            continue
        close = matching(masked, paren, "(", ")")
        if close < 0:
            continue
        brace = masked.find("{", close)
        eq = masked.find("=", close)
        if brace < 0 or (0 <= eq < brace and "\n" not in masked[close:eq]):
            continue
        end = matching(masked, brace, "{", "}")
        if end >= 0:
            ranges.append((brace, end))
    return ranges


def in_ranges(pos, ranges):
    return any(a <= pos <= b for a, b in ranges)


def make_violation(rule, file, symbol, line, message):
    return {
        "rule": rule,
        "file": file,
        "symbol": symbol,
        "line": line,
        "message": message,
    }


def rule_widget_wiring(root, violations):
    ui_root = root / "ui-studio" / "src" / "main" / "kotlin"
    if not ui_root.is_dir():
        return
    for path in sorted(ui_root.rglob("*.kt")):
        text = path.read_text(encoding="utf-8", errors="replace")
        masked = mask_kotlin(text)
        rel = rel_posix(root, path)
        previews = preview_ranges(masked)
        is_studio_dialogs = path.name == "StudioDialogs.kt"

        # Rule 4a: remember { mutableStateOf(sampleCurve...) } in StudioDialogs.kt.
        if is_studio_dialogs:
            for m in re.finditer(
                r"remember\b[^{}]*\{.{0,160}?mutableStateOf\s*\([^)]*\bsampleCurve\b",
                masked,
                re.DOTALL,
            ):
                violations.append(
                    make_violation(
                        "dummy_sample_curve",
                        rel,
                        "sampleCurve",
                        line_of(masked, m.start()),
                        "remember { mutableStateOf(sampleCurve ...) } dummy local sample curve",
                    )
                )

        for widget, required in WIDGET_CALLBACKS.items():
            for m in re.finditer(r"\b" + re.escape(widget) + r"\s*\(", masked):
                if in_ranges(m.start(), previews):
                    continue
                # Function declaration: `fun Widget(` (incl. @Composable fun).
                if re.search(r"\bfun\s*$", masked[: m.start()]):
                    continue
                open_pos = masked.find("(", m.start())
                close_pos = matching(masked, open_pos, "(", ")")
                if close_pos < 0:
                    continue
                args = masked[open_pos + 1 : close_pos]
                line = line_of(masked, m.start())
                for cb in required:
                    if not re.search(r"\b" + re.escape(cb) + r"\s*=", args):
                        violations.append(
                            make_violation(
                                "widget_call_site_wiring",
                                rel,
                                widget,
                                line,
                                "%s call site missing required callback %s" % (widget, cb),
                            )
                        )
                # Rule 4b: DualModeGraphEditor with zero state/callbacks.
                if is_studio_dialogs and widget == "DualModeGraphEditor":
                    parts = split_top_level(args)
                    if all(re.match(r"modifier\s*=", p) for p in parts):
                        violations.append(
                            make_violation(
                                "dummy_sample_curve",
                                rel,
                                widget,
                                line,
                                "DualModeGraphEditor(modifier = ...) with zero state/callbacks",
                            )
                        )


def rule_write_only_volatile(root, violations):
    for path in sorted(root.rglob("*.kt")):
        parts = set(path.parts)
        if "build" in parts or ".git" in parts:
            continue
        if path.name not in VOLATILE_FILES:
            continue
        text = path.read_text(encoding="utf-8", errors="replace")
        masked = mask_kotlin(text)
        rel = rel_posix(root, path)
        decl_re = re.compile(
            r"@Volatile\s+(?:private\s+|internal\s+|protected\s+|public\s+)*"
            r"(?:lateinit\s+)?var\s+([A-Za-z_][A-Za-z0-9_]*)"
        )
        for dm in decl_re.finditer(masked):
            name = dm.group(1)
            reads = 0
            for om in re.finditer(r"(?<![\w.])" + re.escape(name) + r"\b", masked):
                if om.start() == dm.start(1):
                    continue
                rest = masked[om.end() : om.end() + 48]
                if re.match(r"\s*=(?!=)", rest):
                    continue  # assignment LHS or named-argument label
                if re.match(r"\s*:(?!=)", rest):
                    continue  # parameter/type declaration position
                reads += 1
            if reads == 0:
                violations.append(
                    make_violation(
                        "write_only_volatile",
                        rel,
                        name,
                        line_of(masked, dm.start()),
                        "@Volatile var %s is only declared/assigned, never read unqualified" % name,
                    )
                )


def rule_swallowed_runcatching(root, violations):
    for path in sorted(root.rglob("*.kt")):
        parts = set(path.parts)
        if "build" in parts or ".git" in parts:
            continue
        if path.name not in RUNCATCHING_FILES:
            continue
        text = path.read_text(encoding="utf-8", errors="replace")
        masked = mask_kotlin(text)
        rel = rel_posix(root, path)
        for m in re.finditer(r"\brunCatching\s*\{", masked):
            open_pos = masked.find("{", m.start())
            close_pos = matching(masked, open_pos, "{", "}")
            if close_pos < 0:
                continue
            block = masked[open_pos + 1 : close_pos]
            im = re.search(r"\b(initialize|createSource)\s*\(", block)
            if not im:
                continue
            # Parse the immediate call chain after the closing brace.
            i = close_pos + 1
            chain = []
            while True:
                while i < len(masked) and masked[i] in " \t\r\n":
                    i += 1
                if i >= len(masked) or masked[i] != ".":
                    break
                ident = re.match(r"\.([A-Za-z_][A-Za-z0-9_]*)", masked[i:])
                if not ident:
                    break
                chain.append("." + ident.group(1))
                i += ident.end()
                while i < len(masked) and masked[i] in " \t\r\n":
                    i += 1
                if i < len(masked) and masked[i] == "(":
                    end = matching(masked, i, "(", ")")
                    if end < 0:
                        i = len(masked)
                        break
                    chain.append(masked[i : end + 1])
                    i = end + 1
                elif i < len(masked) and masked[i] == "{":
                    end = matching(masked, i, "{", "}")
                    if end < 0:
                        i = len(masked)
                        break
                    chain.append(masked[i : end + 1])
                    i = end + 1
            chain_text = "".join(chain)
            if not re.search(r"\.(getOrDefault|getOrNull)\s*\(", chain_text):
                continue
            has_on_failure_log = bool(
                re.search(r"\.onFailure\b.{0,400}?\bLog\s*\.", chain_text, re.DOTALL)
            )
            if not has_on_failure_log:
                violations.append(
                    make_violation(
                        "swallowed_run_catching",
                        rel,
                        im.group(1),
                        line_of(masked, m.start()),
                        "runCatching { ...%s()... } calls getOrDefault/getOrNull "
                        "without .onFailure + Log. logging" % im.group(1),
                    )
                )


def rule_forbidden_file_guard(root, base_ref, violations):
    if not base_ref:
        return
    try:
        proc = subprocess.run(
            ["git", "-C", str(root), "diff", "--name-only", base_ref, "--"] + FORBIDDEN_FILES,
            capture_output=True,
            text=True,
            timeout=60,
        )
    except Exception as exc:  # pragma: no cover - git missing etc.
        violations.append(
            make_violation("forbidden_file_guard", FORBIDDEN_FILES[0], "", 0,
                           "forbidden-file guard failed to run: %s" % exc)
        )
        return
    if proc.returncode != 0:
        violations.append(
            make_violation("forbidden_file_guard", FORBIDDEN_FILES[0], "", 0,
                           "forbidden-file guard git diff failed: %s" % proc.stderr.strip())
        )
        return
    for line in proc.stdout.splitlines():
        line = line.strip()
        if line:
            violations.append(
                make_violation(
                    "forbidden_file_guard",
                    line,
                    Path(line).name,
                    0,
                    "forbidden file modified relative to %s" % base_ref,
                )
            )


def load_allowlist(allowlist_path):
    if not allowlist_path:
        return []
    p = Path(allowlist_path)
    if not p.is_file():
        return []
    try:
        data = json.loads(p.read_text(encoding="utf-8"))
    except Exception:
        return []
    entries = data.get("entries", []) if isinstance(data, dict) else []
    return [e for e in entries if isinstance(e, dict)]


def is_allowlisted(violation, entries):
    for e in entries:
        if e.get("rule") != violation["rule"]:
            continue
        efile = str(e.get("file", ""))
        vfile = violation["file"]
        if efile and not (vfile == efile or vfile.endswith("/" + efile) or efile.endswith("/" + vfile)):
            continue
        esym = str(e.get("symbol", ""))
        if esym and esym != violation["symbol"]:
            continue
        return True
    return False


def resolve_allowlist(root, allowlist_arg):
    if allowlist_arg:
        p = Path(allowlist_arg)
        if p.is_file():
            return p
        cand = root / allowlist_arg
        if cand.is_file():
            return cand
        return p
    cand = root / "scripts" / "dead_wire_allowlist.json"
    if cand.is_file():
        return cand
    return Path("scripts/dead_wire_allowlist.json")


def audit_repo(repo_root=".", allowlist=None, check_git_base=None):
    root = Path(repo_root).resolve()
    allowlist_path = resolve_allowlist(root, allowlist)
    entries = load_allowlist(allowlist_path)
    violations = []
    rule_widget_wiring(root, violations)
    rule_write_only_volatile(root, violations)
    rule_swallowed_runcatching(root, violations)
    rule_forbidden_file_guard(root, check_git_base, violations)

    kept = []
    suppressed = 0
    for v in violations:
        if is_allowlisted(v, entries):
            suppressed += 1
        else:
            kept.append(v)
    kept.sort(key=lambda v: (v["file"], v["line"], v["rule"], v["symbol"]))
    return {
        "status": "PASS" if not kept else "FAIL",
        "dead_wire_count": len(kept),
        "violations": kept,
        "suppressed_count": suppressed,
        "repo_root": str(root),
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description="Kinetix3D dead-wire static auditor")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--allowlist", default=None)
    parser.add_argument("--json-out", default=None)
    parser.add_argument("--check-git-base", default=None)
    args = parser.parse_args(argv)

    result = audit_repo(args.repo_root, args.allowlist, args.check_git_base)
    print(
        "dead-wire audit: %s dead_wire_count=%d suppressed=%d"
        % (result["status"], result["dead_wire_count"], result["suppressed_count"])
    )
    for v in result["violations"]:
        print(
            "  VIOLATION %s:%s %s [%s] %s"
            % (v["file"], v["line"], v["symbol"], v["rule"], v["message"])
        )
    if args.json_out:
        out = Path(args.json_out)
        if out.parent and str(out.parent) != "":
            out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    return 0 if result["dead_wire_count"] == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
