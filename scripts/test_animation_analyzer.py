#!/usr/bin/env python3
"""Unit tests for the full-clip 60 fps animation analyzer (TASK-007I).

Generates synthetic 8-bit RGB PNGs with stdlib zlib + struct in a
TemporaryDirectory and proves: clean pass, freeze streak fail, pure-black
flash and perimeter black-band fail, 1-frame snap-back fail, >5% janky
framestats fail (header and PROFILEDATA-only), and zero-frame framestats /
zero-motion static clip fail.
"""

import json
import os
import struct
import sys
import tempfile
import unittest
import zlib

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import analyze_animation_clip as analyzer  # noqa: E402

WIDTH = 64
HEIGHT = 48
BACKGROUND = (11, 13, 18)  # #0B0D12 Obsidian chrome (never pure black)
BAR = (240, 240, 240)


def write_png(path, width, height, rgb):
    """Write an 8-bit RGB PNG (filter 0 scanlines) with stdlib only."""

    def chunk(kind, payload):
        crc = zlib.crc32(kind + payload) & 0xFFFFFFFF
        return struct.pack(">I", len(payload)) + kind + payload + struct.pack(">I", crc)

    raw = bytearray()
    stride = width * 3
    for y in range(height):
        raw.append(0)
        raw.extend(rgb[y * stride : (y + 1) * stride])
    png = b"\x89PNG\r\n\x1a\n"
    png += chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(bytes(raw)))
    png += chunk(b"IEND", b"")
    with open(path, "wb") as fh:
        fh.write(png)


def frame_rgb(bar_x, black_top_rows=0, pure_black=False):
    rgb = bytearray()
    for y in range(HEIGHT):
        for x in range(WIDTH):
            if pure_black or y < black_top_rows:
                rgb.extend((0, 0, 0))
            elif bar_x <= x < bar_x + 10:
                rgb.extend(BAR)
            else:
                rgb.extend(BACKGROUND)
    return bytes(rgb)


def write_clip(directory, positions, special=None):
    """positions: bar x per frame. special: {index: ('black',) | ('band',)}"""
    paths = []
    for index, bar_x in enumerate(positions):
        if special and index in special:
            kind = special[index][0]
            if kind == "black":
                rgb = frame_rgb(bar_x, pure_black=True)
            else:
                rgb = frame_rgb(bar_x, black_top_rows=3)  # >4% top strip
        else:
            rgb = frame_rgb(bar_x)
        path = os.path.join(directory, "frame_%05d.png" % index)
        write_png(path, WIDTH, HEIGHT, rgb)
        paths.append(path)
    return paths


def header_framestats(total=100, janky=3):
    pct = 100.0 * janky / total if total else 0.0
    return (
        "Total frames rendered: %d\n"
        "Janky frames: %d (%.2f%%)\n"
        "90th percentile: 12.00ms\n"
        "95th percentile: 14.00ms\n"
        "99th percentile: 16.00ms\n"
        "Number Missed Vsync: 1\n" % (total, janky, pct)
    )


def profiledata_framestats(total=100, janky=12):
    lines = [
        "Flags,IntendedVsync,VSync,OldestInputEvent,NewestInputEvent,"
        "HandleInputStart,AnimationStart,PerformTracesStart,DrawStart,"
        "SyncQueued,SyncStart,IssueDrawCommandsStart,SwapBuffers,"
        "FrameCompleted,DequeueBufferDuration,QueueBufferDuration"
    ]
    for i in range(total):
        frame_ms = 25 if i < janky else 10
        row = [0] * 16
        row[1] = i * 10_000_000
        row[13] = row[1] + frame_ms * 1_000_000
        lines.append(",".join(str(value) for value in row))
    return "\n".join(lines) + "\n"


def run_analyzer(directory, framestats_text=None):
    paths = sorted(
        os.path.join(directory, name) for name in os.listdir(directory) if name.endswith(".png")
    )
    return analyzer.analyze_frames(paths, framestats_text=framestats_text)


class AnimationAnalyzerTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = self.tmp.name

    def tearDown(self):
        self.tmp.cleanup()

    def clean_positions(self, count=20):
        return [4 + 2 * i for i in range(count)]

    # 1. Clean 60 fps smooth animation + clean framestats -> PASS
    def test_clean_animation_and_framestats_pass(self):
        write_clip(self.dir, self.clean_positions())
        result = run_analyzer(self.dir, header_framestats(total=100, janky=3))
        self.assertEqual(result["status"], "PASS", result["failures"])
        self.assertEqual(result["multi_frame_freezes"], [])
        self.assertEqual(result["black_flash_or_band_frames"], [])
        self.assertEqual(result["snapback_flickers"], [])
        self.assertIsNotNone(result["active_motion_window"])
        self.assertEqual(result["framestats"]["total_frames"], 100)
        self.assertAlmostEqual(result["framestats"]["janky_frames_pct"], 3.0)

    # 2. Synthetic 2-frame freeze streak (>= 33 ms) -> FAIL
    def test_two_frame_freeze_streak_fails(self):
        positions = self.clean_positions(10)
        # Duplicate the middle frame twice: two consecutive zero transitions
        # strictly inside the active motion window.
        positions = positions[:5] + [positions[4], positions[4]] + positions[5:]
        write_clip(self.dir, positions)
        result = run_analyzer(self.dir, header_framestats())
        self.assertEqual(result["status"], "FAIL")
        self.assertGreaterEqual(len(result["multi_frame_freezes"]), 1)

    # 3a. Synthetic 1-frame pure-black flash -> FAIL
    def test_pure_black_flash_fails(self):
        write_clip(self.dir, self.clean_positions(), special={10: ("black",)})
        result = run_analyzer(self.dir, header_framestats())
        self.assertEqual(result["status"], "FAIL")
        self.assertGreaterEqual(len(result["black_flash_or_band_frames"]), 1)

    # 3b. Synthetic perimeter black-band frame -> FAIL
    def test_perimeter_black_band_fails(self):
        write_clip(self.dir, self.clean_positions(), special={10: ("band",)})
        result = run_analyzer(self.dir, header_framestats())
        self.assertEqual(result["status"], "FAIL")
        self.assertGreaterEqual(len(result["black_flash_or_band_frames"]), 1)

    # 4. Synthetic 1-frame snap-back flicker -> FAIL
    def test_snapback_flicker_fails(self):
        positions = self.clean_positions(8)
        # frames: ... x=12, x=16(advanced), x=12(revert), x=24(resume past)
        snap = [4, 6, 8, 10, 12, 16, 12, 24, 26, 28, 30, 32]
        write_clip(self.dir, snap)
        result = run_analyzer(self.dir, header_framestats())
        self.assertEqual(result["status"], "FAIL")
        self.assertGreaterEqual(len(snapback := result["snapback_flickers"]), 1)
        self.assertIn(6, snapback)

    # 5a. Synthetic > 5% janky framestats (header) -> FAIL
    def test_header_janky_over_5pct_fails(self):
        write_clip(self.dir, self.clean_positions())
        result = run_analyzer(self.dir, header_framestats(total=100, janky=12))
        self.assertEqual(result["status"], "FAIL")
        self.assertAlmostEqual(result["framestats"]["janky_frames_pct"], 12.0)

    # 5b. Synthetic > 5% janky framestats (PROFILEDATA only) -> FAIL
    def test_profiledata_janky_over_5pct_fails(self):
        write_clip(self.dir, self.clean_positions())
        result = run_analyzer(self.dir, profiledata_framestats(total=100, janky=12))
        self.assertEqual(result["status"], "FAIL")
        self.assertEqual(result["framestats"]["total_frames"], 100)
        self.assertAlmostEqual(result["framestats"]["janky_frames_pct"], 12.0)

    # 6a. Zero-frame framestats -> FAIL with explicit zero-frames reason
    def test_zero_frame_framestats_fails(self):
        write_clip(self.dir, self.clean_positions())
        result = run_analyzer(self.dir, header_framestats(total=0, janky=0))
        self.assertEqual(result["status"], "FAIL")
        self.assertTrue(
            any("framestats_zero_frames" in f for f in result["failures"]),
            result["failures"],
        )

    # 6b. Zero-motion static clip -> FAIL with explicit zero-motion reason
    def test_static_clip_zero_motion_fails(self):
        write_clip(self.dir, [20] * 12)
        result = run_analyzer(self.dir, header_framestats())
        self.assertEqual(result["status"], "FAIL")
        self.assertIsNone(result["active_motion_window"])
        self.assertTrue(
            any("zero_active_motion" in f for f in result["failures"]),
            result["failures"],
        )

    # CLI/main path: json-out emitted, exit code 0 on the clean clip.
    def test_main_cli_clean_passes_and_writes_json(self):
        write_clip(self.dir, self.clean_positions())
        stats_path = os.path.join(self.dir, "framestats.txt")
        with open(stats_path, "w", encoding="utf-8") as fh:
            fh.write(header_framestats(total=100, janky=3))
        json_path = os.path.join(self.dir, "result.json")
        code = analyzer.main(
            ["--frames-dir", self.dir, "--framestats", stats_path, "--json-out", json_path]
        )
        self.assertEqual(code, 0)
        with open(json_path, "r", encoding="utf-8") as fh:
            payload = json.load(fh)
        self.assertEqual(payload["status"], "PASS")
        self.assertEqual(payload["frame_count"], 20)


if __name__ == "__main__":
    unittest.main()
