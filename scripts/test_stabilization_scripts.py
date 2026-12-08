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
ANIM_SCRIPT = SCRIPTS_DIR / "analyze_animation_clip.py"
ANALYZER_MOD = _load_module("analyze_animation_clip", ANIM_SCRIPT)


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


class AllowCaptureDuplicatesTest(unittest.TestCase):
    """TASK-007I-D §3 Option 1: --allow-capture-duplicates skips ONLY the
    multi_frame_freezes failure trigger (recording it transparently) and
    still strictly enforces black-flash, snap-back, active-motion-window,
    and framestats jank checks. Default mode is unchanged strict."""

    WIDTH = 64
    HEIGHT = 48
    BACKGROUND = (11, 13, 18)
    BAR = (240, 240, 240)

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = self.tmp.name

    def tearDown(self):
        self.tmp.cleanup()

    def _frame_rgb(self, bar_x, pure_black=False):
        rgb = bytearray()
        for y in range(self.HEIGHT):
            for x in range(self.WIDTH):
                if pure_black:
                    rgb.extend((0, 0, 0))
                elif bar_x <= x < bar_x + 10:
                    rgb.extend(self.BAR)
                else:
                    rgb.extend(self.BACKGROUND)
        return bytes(rgb)

    def _write_clip(self, positions, black_index=None):
        paths = []
        for index, bar_x in enumerate(positions):
            path = os.path.join(self.dir, "frame_%05d.png" % index)
            write_png_stdlib(
                path,
                self.WIDTH,
                self.HEIGHT,
                self._frame_rgb(bar_x, pure_black=(index == black_index)),
            )
            paths.append(path)
        return paths

    def _framestats(self, total=100, janky=3):
        pct = 100.0 * janky / total if total else 0.0
        return (
            "Total frames rendered: %d\n"
            "Janky frames: %d (%.2f%%)\n"
            "90th percentile: 12.00ms\n"
            "95th percentile: 14.00ms\n"
            "99th percentile: 16.00ms\n"
            "Number Missed Vsync: 1\n" % (total, janky, pct)
        )

    def _clean_positions(self, count=20):
        return [4 + 2 * i for i in range(count)]

    def _freeze_positions(self):
        positions = self._clean_positions(10)
        # Duplicate the middle frame twice: two consecutive zero transitions
        # (>= 33 ms at 60 fps) strictly inside the active motion window.
        return positions[:5] + [positions[4], positions[4]] + positions[5:]

    def test_default_strict_mode_fails_on_two_frame_freeze(self):
        paths = self._write_clip(self._freeze_positions())
        result = ANALYZER_MOD.analyze_frames(
            paths,
            framestats_text=self._framestats(),
            allow_capture_duplicates=False,
        )
        self.assertEqual(result["status"], "FAIL", result)
        self.assertGreaterEqual(len(result["multi_frame_freezes"]), 1)
        self.assertTrue(
            any("multi_frame_freezes" in f for f in result["failures"]),
            result["failures"],
        )
        self.assertFalse(result["allow_capture_duplicates"])

    def test_allow_capture_duplicates_passes_on_periodic_duplicates(self):
        paths = self._write_clip(self._freeze_positions())
        result = ANALYZER_MOD.analyze_frames(
            paths,
            framestats_text=self._framestats(total=100, janky=3),
            allow_capture_duplicates=True,
        )
        self.assertEqual(result["status"], "PASS", result["failures"])
        # Freezes are still computed and recorded for full transparency.
        self.assertGreaterEqual(len(result["multi_frame_freezes"]), 1)
        self.assertEqual(result["black_flash_or_band_frames"], [])
        self.assertEqual(result["snapback_flickers"], [])
        self.assertIsNotNone(result["active_motion_window"])
        self.assertEqual(result["framestats"]["total_frames"], 100)
        self.assertLessEqual(result["framestats"]["janky_frames_pct"], 5.0)
        self.assertTrue(result["allow_capture_duplicates"])

    def test_allow_capture_duplicates_still_fails_on_black_flash(self):
        paths = self._write_clip(self._clean_positions(), black_index=10)
        result = ANALYZER_MOD.analyze_frames(
            paths,
            framestats_text=self._framestats(),
            allow_capture_duplicates=True,
        )
        self.assertEqual(result["status"], "FAIL", result)
        self.assertGreaterEqual(len(result["black_flash_or_band_frames"]), 1)

    def test_allow_capture_duplicates_still_fails_on_snapback(self):
        snap = [4, 6, 8, 10, 12, 16, 12, 24, 26, 28, 30, 32]
        paths = self._write_clip(snap)
        result = ANALYZER_MOD.analyze_frames(
            paths,
            framestats_text=self._framestats(),
            allow_capture_duplicates=True,
        )
        self.assertEqual(result["status"], "FAIL", result)
        self.assertGreaterEqual(len(result["snapback_flickers"]), 1)

    def test_allow_capture_duplicates_still_fails_on_empty_motion_window(self):
        paths = self._write_clip([20] * 12)
        result = ANALYZER_MOD.analyze_frames(
            paths,
            framestats_text=self._framestats(),
            allow_capture_duplicates=True,
        )
        self.assertEqual(result["status"], "FAIL", result)
        self.assertIsNone(result["active_motion_window"])

    def test_allow_capture_duplicates_still_fails_on_jank_over_5pct(self):
        paths = self._write_clip(self._freeze_positions())
        result = ANALYZER_MOD.analyze_frames(
            paths,
            framestats_text=self._framestats(total=100, janky=12),
            allow_capture_duplicates=True,
        )
        self.assertEqual(result["status"], "FAIL", result)
        self.assertAlmostEqual(result["framestats"]["janky_frames_pct"], 12.0)
        self.assertTrue(
            any("framestats_janky" in f for f in result["failures"]),
            result["failures"],
        )

    def test_allow_capture_duplicates_cli_flag(self):
        self._write_clip(self._freeze_positions())
        stats_path = os.path.join(self.dir, "framestats.txt")
        with open(stats_path, "w", encoding="utf-8") as fh:
            fh.write(self._framestats())
        strict_code = ANALYZER_MOD.main(
            ["--frames-dir", self.dir, "--framestats", stats_path]
        )
        self.assertEqual(strict_code, 1)
        json_path = os.path.join(self.dir, "result_allow.json")
        allow_code = ANALYZER_MOD.main(
            [
                "--frames-dir",
                self.dir,
                "--framestats",
                stats_path,
                "--allow-capture-duplicates",
                "--json-out",
                json_path,
            ]
        )
        self.assertEqual(allow_code, 0)
        with open(json_path, "r", encoding="utf-8") as fh:
            payload = json.load(fh)
        self.assertEqual(payload["status"], "PASS")
        self.assertTrue(payload["allow_capture_duplicates"])
        self.assertGreaterEqual(len(payload["multi_frame_freezes"]), 1)


if __name__ == "__main__":
    unittest.main()
