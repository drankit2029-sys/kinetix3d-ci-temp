#!/usr/bin/env python3
"""Unit tests for TASK-FIX-006 stabilization scripts (stdlib unittest).

Run: python3 -m unittest scripts/test_stabilization_scripts.py -v
"""

import binascii
import importlib.util
import json
import os
import struct
import subprocess
import sys
import tempfile
import unittest
import zlib
from pathlib import Path

SCRIPTS_DIR = Path(__file__).resolve().parent
REPO_ROOT = SCRIPTS_DIR.parent
AUDIT_SCRIPT = SCRIPTS_DIR / "audit_dead_wires.py"
CHECK_SCRIPT = SCRIPTS_DIR / "check_ui_screenshots.py"


def _load_module(name, path):
    spec = importlib.util.spec_from_file_location(name, str(path))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


CHECK_MOD = _load_module("check_ui_screenshots", CHECK_SCRIPT)


def _paeth(a, b, c):
    p = a + b - c
    pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
    if pa <= pb and pa <= pc:
        return a
    return b if pb <= pc else c


def _chunk(ctype, data):
    crc = binascii.crc32(ctype + data) & 0xFFFFFFFF
    return struct.pack(">I", len(data)) + ctype + data + struct.pack(">I", crc)


def write_png_stdlib(path, width, height, rgb, filters=None, split_idat=False):
    """Pure-stdlib PNG writer; filters[i] is the scanline filter for row i."""
    bpp = 3
    stride = width * bpp
    if filters is None:
        filters = [0] * height
    raw = bytearray()
    for y in range(height):
        row = rgb[y * stride : (y + 1) * stride]
        prev = rgb[(y - 1) * stride : y * stride] if y > 0 else bytes(stride)
        f = filters[y % len(filters)]
        raw.append(f)
        for x in range(stride):
            left = row[x - bpp] if x >= bpp else 0
            up = prev[x]
            up_left = prev[x - bpp] if x >= bpp else 0
            if f == 0:
                pred = 0
            elif f == 1:
                pred = left
            elif f == 2:
                pred = up
            elif f == 3:
                pred = (left + up) // 2
            else:
                pred = _paeth(left, up, up_left)
            raw.append((row[x] - pred) & 0xFF)
    compressed = zlib.compress(bytes(raw))
    out = bytearray(b"\x89PNG\r\n\x1a\n")
    ihdr = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    out += _chunk(b"IHDR", ihdr)
    if split_idat:
        third = max(1, len(compressed) // 3)
        parts = [
            compressed[:third],
            compressed[third : 2 * third],
            compressed[2 * third :],
        ]
        for part in parts:
            if part:
                out += _chunk(b"IDAT", part)
    else:
        out += _chunk(b"IDAT", compressed)
    out += _chunk(b"IEND", b"")
    Path(path).write_bytes(bytes(out))


def solid_rgb(width, height, color):
    return bytes(color) * (width * height)


def run_audit(repo_root, allowlist=None):
    out_json = Path(tempfile.mkdtemp(prefix="fix006-audit-")) / "audit_out.json"
    cmd = [
        sys.executable,
        str(AUDIT_SCRIPT),
        "--repo-root",
        str(repo_root),
        "--json-out",
        str(out_json),
    ]
    if allowlist is not None:
        cmd += ["--allowlist", str(allowlist)]
    proc = subprocess.run(cmd, capture_output=True, text=True, timeout=120)
    data = {}
    if out_json.is_file():
        data = json.loads(out_json.read_text(encoding="utf-8"))
    return proc, data


def make_temp_repo(tmp):
    root = Path(tmp)
    ui_dir = root / "ui-studio/src/main/kotlin/com/kinetix3d/ui"
    render_dir = root / "engine-render/src/main/kotlin/com/kinetix3d/render"
    scripts_dir = root / "scripts"
    for d in (ui_dir, render_dir, scripts_dir):
        d.mkdir(parents=True, exist_ok=True)
    (scripts_dir / "dead_wire_allowlist.json").write_text(
        json.dumps({"entries": []}), encoding="utf-8"
    )
    return root, ui_dir, render_dir, scripts_dir


class AuditDeadWiresTest(unittest.TestCase):
    def test_live_repo_zero_dead_wires(self):
        proc, data = run_audit(REPO_ROOT, REPO_ROOT / "scripts/dead_wire_allowlist.json")
        self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
        self.assertEqual(data.get("status"), "PASS")
        self.assertEqual(data.get("dead_wire_count"), 0, data)

    def test_catches_unwired_dual_mode_graph_editor(self):
        with tempfile.TemporaryDirectory() as tmp:
            root, ui_dir, _, _ = make_temp_repo(tmp)
            (ui_dir / "StudioDialogs.kt").write_text(
                "package com.kinetix3d.ui\n"
                "@Composable fun Host() {\n"
                "    DualModeGraphEditor(modifier = Modifier.weight(1f))\n"
                "}\n",
                encoding="utf-8",
            )
            proc, data = run_audit(root)
            self.assertEqual(proc.returncode, 1, proc.stdout + proc.stderr)
            rules = {(v["rule"], v["symbol"]) for v in data.get("violations", [])}
            self.assertIn(("widget_call_site_wiring", "DualModeGraphEditor"), rules)
            self.assertGreaterEqual(data.get("dead_wire_count", 0), 1)

    def test_catches_unwired_stage3d_missing_commit(self):
        with tempfile.TemporaryDirectory() as tmp:
            root, ui_dir, _, _ = make_temp_repo(tmp)
            (ui_dir / "StudioDialogs.kt").write_text(
                "package com.kinetix3d.ui\n"
                "@Composable fun Host(layoutMode: Int) {\n"
                "    Stage3DInspectorPanel(layoutMode = layoutMode, onStateChange = { })\n"
                "}\n",
                encoding="utf-8",
            )
            proc, data = run_audit(root)
            self.assertEqual(proc.returncode, 1, proc.stdout + proc.stderr)
            msgs = [v["message"] for v in data.get("violations", [])]
            self.assertTrue(
                any("Stage3DInspectorPanel" in m and "onStateCommit" in m for m in msgs),
                data,
            )

    def test_catches_write_only_volatile_even_with_ticket_read(self):
        with tempfile.TemporaryDirectory() as tmp:
            root, _, render_dir, _ = make_temp_repo(tmp)
            (render_dir / "RenderThread.kt").write_text(
                "package com.kinetix3d.render\n"
                "class RenderThread {\n"
                "    @Volatile private var foo = 0\n"
                "    fun setFoo(v: Int) { foo = v }\n"
                "    fun useTicket(ticket: Ticket) { val x = ticket.foo }\n"
                "}\n"
                "class Ticket { var foo = 0 }\n",
                encoding="utf-8",
            )
            proc, data = run_audit(root)
            self.assertEqual(proc.returncode, 1, proc.stdout + proc.stderr)
            hits = [
                v for v in data.get("violations", [])
                if v["rule"] == "write_only_volatile" and v["symbol"] == "foo"
            ]
            self.assertEqual(len(hits), 1, data)

    def test_catches_swallowed_runcatching_initialize(self):
        with tempfile.TemporaryDirectory() as tmp:
            root, _, render_dir, _ = make_temp_repo(tmp)
            (render_dir / "RenderThread.kt").write_text(
                "package com.kinetix3d.render\n"
                "class Dag { fun initialize(): Boolean = true }\n"
                "class RenderThread {\n"
                "    fun init(dag: Dag) {\n"
                "        val ok = runCatching { dag.initialize() }.getOrDefault(false)\n"
                "    }\n"
                "}\n",
                encoding="utf-8",
            )
            proc, data = run_audit(root)
            self.assertEqual(proc.returncode, 1, proc.stdout + proc.stderr)
            hits = [
                v for v in data.get("violations", [])
                if v["rule"] == "swallowed_run_catching"
            ]
            self.assertEqual(len(hits), 1, data)

    def test_respects_explicit_allowlist_entry(self):
        with tempfile.TemporaryDirectory() as tmp:
            root, _, render_dir, scripts_dir = make_temp_repo(tmp)
            (render_dir / "RenderThread.kt").write_text(
                "package com.kinetix3d.render\n"
                "class RenderThread {\n"
                "    @Volatile private var foo = 0\n"
                "    fun setFoo(v: Int) { foo = v }\n"
                "    fun useTicket(ticket: Ticket) { val x = ticket.foo }\n"
                "}\n"
                "class Ticket { var foo = 0 }\n",
                encoding="utf-8",
            )
            allowlist = {
                "entries": [
                    {
                        "rule": "write_only_volatile",
                        "file": "engine-render/src/main/kotlin/com/kinetix3d/render/RenderThread.kt",
                        "symbol": "foo",
                        "reason": "Read via ticket.foo",
                    }
                ]
            }
            allow_path = scripts_dir / "dead_wire_allowlist.json"
            allow_path.write_text(json.dumps(allowlist), encoding="utf-8")
            proc, data = run_audit(root, allow_path)
            self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
            self.assertEqual(data.get("dead_wire_count"), 0, data)


class CheckUiScreenshotsTest(unittest.TestCase):
    def test_decode_png_stdlib_multi_idat_all_filters(self):
        width, height = 7, 5
        rgb = bytes((i * 37 + 11) % 256 for i in range(width * height * 3))
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "filters.png")
            write_png_stdlib(
                path, width, height, rgb, filters=[0, 1, 2, 3, 4], split_idat=True
            )
            w, h, decoded = CHECK_MOD.decode_png_stdlib(path)
            self.assertEqual((w, h), (width, height))
            self.assertEqual(decoded, rgb)

    def test_rejects_pure_black_top_edge_band(self):
        width = height = 100
        rgb = bytearray(solid_rgb(width, height, (16, 32, 48)))
        for y in range(10):
            for x in range(width):
                idx = (y * width + x) * 3
                rgb[idx : idx + 3] = b"\x00\x00\x00"
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "top_black.png")
            write_png_stdlib(path, width, height, bytes(rgb), filters=[0, 1, 2, 3, 4])
            result = CHECK_MOD.check_png_file(path)
            self.assertEqual(result["status"], "FAIL", result)
            self.assertGreater(result["edge_black_ratio"]["top"], 0.95)

    def test_rejects_collapsed_black_center(self):
        width = height = 100
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "collapsed.png")
            write_png_stdlib(path, width, height, solid_rgb(width, height, (0, 0, 0)))
            result = CHECK_MOD.check_png_file(path)
            self.assertEqual(result["status"], "FAIL", result)
            self.assertLess(result["center_std"], 1.5)
            self.assertLess(result["center_mean"], 3.0)

    def test_passes_obsidian_calibrated_grid(self):
        width = height = 200
        rgb = bytearray(solid_rgb(width, height, (11, 13, 18)))  # #0B0D12
        # #1A202C 24px grid lines across the viewport.
        for gx in range(0, width, 24):
            for y in range(height):
                for dx in (0, 1):
                    x = gx + dx
                    if x < width:
                        idx = (y * width + x) * 3
                        rgb[idx : idx + 3] = bytes((26, 32, 44))
        for gy in range(0, height, 24):
            for x in range(width):
                for dy in (0, 1):
                    y = gy + dy
                    if y < height:
                        idx = (y * width + x) * 3
                        rgb[idx : idx + 3] = bytes((26, 32, 44))
        # #090B0E perimeter chrome (4% strips) over the grid.
        thick = max(1, int(round(0.04 * width)))
        for y in range(height):
            for x in range(width):
                if x < thick or x >= width - thick or y < thick or y >= height - thick:
                    idx = (y * width + x) * 3
                    rgb[idx : idx + 3] = bytes((9, 11, 14))
        with tempfile.TemporaryDirectory() as tmp:
            path = os.path.join(tmp, "obsidian.png")
            write_png_stdlib(path, width, height, bytes(rgb), filters=[0, 1, 2, 3, 4])
            result = CHECK_MOD.check_png_file(path)
            self.assertEqual(result["status"], "PASS", result)
            self.assertGreater(result["center_std"], 2.0, result)


if __name__ == "__main__":
    unittest.main()
