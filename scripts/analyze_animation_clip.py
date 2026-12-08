#!/usr/bin/env python3
"""Full-clip 60 fps animation, transition & frame-drop verification gate (TASK-007I).

Analyzes 100% of frames in sorted order (NEVER first/middle/last sampling):

  1. Non-empty active motion window and zero multi-frame freezes inside it.
     d[i] = MAD(frame[i], frame[i-1]) over a deterministic strided RGB grid
     (stride 4 on >= 256px frames, stride 1 on small frames; when Pillow is
     available the exact full-frame mean absolute difference is computed via
     ImageChops histogram, which is >= the strided estimate in coverage).
     A freeze is a contiguous run of >= --min-freeze-frames transitions
     (default 2, i.e. >= 33 ms at 60 fps) with d[i] < --freeze-threshold
     strictly inside [first_motion, last_motion].
  2. Transient pure-black flash / perimeter black-band frames.
     Pure black is R<=2 and G<=2 and B<=2 (never #090B0E/#0B0D12 chrome).
     A frame is flagged on full-frame pure-black ratio >= 0.90, a collapsed
     center viewport (mean < 3.0 AND std < 1.5), or any outer 4% perimeter
     strip with > 0.95 pure-black pixels (matching check_ui_screenshots.py).
  3. 1-frame snap-back flickers (frame reverts to frame[i-2] for one frame
     while frame[i-1] had advanced and frame[i+1] resumes forward).
  4. dumpsys gfxinfo framestats audit (header summary, falling back to
     ---PROFILEDATA--- CSV rows): total_frames > 0 and janky pct <= max.

Input is either --frames-dir <dir> of PNGs or --clip <path.mp4>, which is
extracted at a constant target fps via
ffmpeg -y -i <clip> -vf "fps=<fps>" -vsync cfr <tmp>/frame_%05d.png
so any >= 33 ms VFR stall materializes as >= 2 near-identical 60 fps frames.

JSON: {"status": "PASS"|"FAIL", "frame_count": N,
       "active_motion_window": [start, end] | null,
       "multi_frame_freezes": [...], "black_flash_or_band_frames": [...],
       "snapback_flickers": [...], "framestats": {...} | null,
       "allow_capture_duplicates": bool,
       "failures": [...]}
Exit 0 on PASS, 1 on FAIL.

Opt-in --allow-capture-duplicates (TASK-007I-D §3 Option 1, used ONLY on
t4_continuous_60fps): multi_frame_freezes are still computed and recorded
for full transparency, but that single failure trigger is skipped. Every
other strict check still applies unchanged: non-empty active_motion_window,
0 black-flash/perimeter-band frames, 0 snap-back flickers, total_frames > 0,
and framestats.janky_frames_pct <= max. Default False keeps t1/t2/t3 and all
future UI transition tests strictly unchanged.
"""

import argparse
import glob
import json
import math
import os
import re
import subprocess
import sys
import tempfile
from collections import deque

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from check_ui_screenshots import decode_png_stdlib, load_rgb  # noqa: E402

try:
    from PIL import Image, ImageChops, ImageStat

    _HAS_PIL = True
except ImportError:  # pragma: no cover - exercised only without Pillow
    _HAS_PIL = False


def _grid_stride(width, height):
    return 4 if max(width, height) >= 256 else 1


class _Frame:
    __slots__ = ("index", "width", "height", "rgb", "sampled", "image")

    def __init__(self, index, width, height, rgb):
        self.index = index
        self.width = width
        self.height = height
        self.rgb = rgb
        self.sampled = None
        self.image = Image.frombytes("RGB", (width, height), rgb) if _HAS_PIL else None

    def sampled_bytes(self):
        """Deterministic strided RGB grid bytes (stride 4 on >= 256px)."""
        if self.sampled is None:
            stride = _grid_stride(self.width, self.height)
            if stride == 1:
                self.sampled = self.rgb
            else:
                step = stride * 3
                row_len = self.width * 3
                out = bytearray()
                for y in range(0, self.height, stride):
                    row = self.rgb[y * row_len : (y + 1) * row_len]
                    for channel in range(3):
                        out.extend(row[channel::step])
                self.sampled = bytes(out)
        return self.sampled


def _mad(a, b):
    """Mean absolute RGB difference between two _Frame objects."""
    if a.image is not None and b.image is not None and a.image.size == b.image.size:
        hist = ImageChops.difference(a.image, b.image).histogram()
        total = 0.0
        count = 0
        for channel in range(3):
            base = channel * 256
            for value in range(256):
                n = hist[base + value]
                if n:
                    total += value * n
                    count += n
        return total / count if count else 0.0
    sa = a.sampled_bytes()
    sb = b.sampled_bytes()
    n = min(len(sa), len(sb))
    if n == 0:
        return 0.0
    return sum(abs(sa[i] - sb[i]) for i in range(n)) / n


def _is_black_frame(frame, edge_fraction=0.04):
    """True if full-frame pure-black, collapsed center, or perimeter band."""
    width, height = frame.width, frame.height
    if _HAS_PIL and frame.image is not None:
        lut = [255 if value <= 2 else 0 for value in range(256)]
        channels = frame.image.split()
        mask = ImageChops.multiply(
            ImageChops.multiply(channels[0].point(lut), channels[1].point(lut)),
            channels[2].point(lut),
        )

        def black_ratio(img):
            total = img.size[0] * img.size[1]
            return (img.histogram()[255] / total) if total else 0.0

        if black_ratio(mask) >= 0.90:
            return True
        x0, x1 = int(width * 0.25), int(width * 0.75)
        y0, y1 = int(height * 0.20), int(height * 0.55)
        if x1 <= x0:
            x1 = min(width, x0 + 1)
        if y1 <= y0:
            y1 = min(height, y0 + 1)
        center = frame.image.crop((x0, y0, x1, y1)).convert("L")
        stat = ImageStat.Stat(center)
        if stat.stddev[0] < 1.5 and stat.mean[0] < 3.0:
            return True
        thick_x = max(1, int(round(edge_fraction * width)))
        thick_y = max(1, int(round(edge_fraction * height)))
        strips = [
            mask.crop((0, 0, width, thick_y)),
            mask.crop((0, height - thick_y, width, height)),
            mask.crop((0, 0, thick_x, height)),
            mask.crop((width - thick_x, 0, width, height)),
        ]
        return any(black_ratio(strip) > 0.95 for strip in strips)

    # Pure-stdlib fallback over the strided grid.
    stride = _grid_stride(width, height)
    thick_x = max(1, int(round(edge_fraction * width)))
    thick_y = max(1, int(round(edge_fraction * height)))
    full_total = full_black = 0
    center_total = center_sq = center_n = 0.0
    center_count = 0
    strip_total = {"top": 0, "bottom": 0, "left": 0, "right": 0}
    strip_black = {"top": 0, "bottom": 0, "left": 0, "right": 0}
    rgb = frame.rgb
    for y in range(0, height, stride):
        row_base = y * width * 3
        for x in range(0, width, stride):
            idx = row_base + x * 3
            black = rgb[idx] <= 2 and rgb[idx + 1] <= 2 and rgb[idx + 2] <= 2
            full_total += 1
            if black:
                full_black += 1
            if x < thick_x:
                strip_total["left"] += 1
                if black:
                    strip_black["left"] += 1
            if x >= width - thick_x:
                strip_total["right"] += 1
                if black:
                    strip_black["right"] += 1
            if y < thick_y:
                strip_total["top"] += 1
                if black:
                    strip_black["top"] += 1
            if y >= height - thick_y:
                strip_total["bottom"] += 1
                if black:
                    strip_black["bottom"] += 1
            if int(width * 0.25) <= x < int(width * 0.75) and int(height * 0.20) <= y < int(height * 0.55):
                lum = 0.2126 * rgb[idx] + 0.7152 * rgb[idx + 1] + 0.0722 * rgb[idx + 2]
                center_total += lum
                center_sq += lum * lum
                center_count += 1
    if full_total and full_black / full_total >= 0.90:
        return True
    if center_count:
        mean = center_total / center_count
        var = max(0.0, center_sq / center_count - mean * mean)
        if math.sqrt(var) < 1.5 and mean < 3.0:
            return True
    for name in strip_total:
        if strip_total[name] and strip_black[name] / strip_total[name] > 0.95:
            return True
    return False


def parse_framestats(text):
    """Parse dumpsys gfxinfo framestats summary and/or PROFILEDATA rows."""
    if text is None:
        return None
    stats = {
        "total_frames": None,
        "janky_frames": None,
        "janky_frames_pct": None,
        "p90_ms": None,
        "p95_ms": None,
        "p99_ms": None,
        "missed_vsync": None,
    }
    match = re.search(r"Total frames rendered:\s*(\d+)", text)
    if match:
        stats["total_frames"] = int(match.group(1))
    match = re.search(r"Janky frames:\s*(\d+)\s*\(([\d.]+)%\)", text)
    if match:
        stats["janky_frames"] = int(match.group(1))
        stats["janky_frames_pct"] = float(match.group(2))
    for key, label in (("p90_ms", "90th percentile"), ("p95_ms", "95th percentile"), ("p99_ms", "99th percentile")):
        match = re.search(label + r":\s*([\d.]+)\s*ms", text)
        if match:
            stats[key] = float(match.group(1))
    match = re.search(r"Number Missed Vsync:\s*(\d+)", text)
    if match:
        stats["missed_vsync"] = int(match.group(1))

    frame_ms = []
    for line in text.splitlines():
        parts = [part.strip() for part in line.split(",")]
        if len(parts) < 14:
            continue
        try:
            flags = int(parts[0])
            intended = int(parts[1])
            completed = int(parts[13])
        except (ValueError, IndexError):
            continue
        if flags != 0 or completed <= intended or intended < 0 or completed < 0:
            continue
        frame_ms.append((completed - intended) / 1e6)

    if stats["total_frames"] is None and frame_ms:
        ordered = sorted(frame_ms)
        janky = sum(1 for value in ordered if value > 16.67)

        def percentile(pct):
            idx = min(len(ordered) - 1, max(0, math.ceil(pct / 100.0 * len(ordered)) - 1))
            return round(ordered[idx], 6)

        stats["total_frames"] = len(ordered)
        stats["janky_frames"] = janky
        stats["janky_frames_pct"] = round(100.0 * janky / len(ordered), 6) if ordered else 0.0
        stats["p90_ms"] = percentile(90)
        stats["p95_ms"] = percentile(95)
        stats["p99_ms"] = percentile(99)
    elif stats["total_frames"] is None:
        stats["total_frames"] = 0
        stats["janky_frames"] = stats["janky_frames"] or 0
        stats["janky_frames_pct"] = stats["janky_frames_pct"] if stats["janky_frames_pct"] is not None else 0.0
    return stats


def analyze_frames(paths, fps=60.0, motion_threshold=1.0, freeze_threshold=0.15,
                   min_freeze_frames=2, snapback_ratio=0.25, max_jank_pct=5.0,
                   framestats_text=None, allow_capture_duplicates=False):
    failures = []
    deltas = []  # deltas[i] = MAD(frame[i], frame[i-1]) for i >= 1; index 0 unused
    black_frames = []
    snapbacks = []
    window = deque(maxlen=4)  # (index, frame, delta_from_prev)
    frame_count = 0

    for index, path in enumerate(paths):
        width, height, rgb = load_rgb(path)
        frame = _Frame(index, width, height, rgb)
        frame_count += 1
        if _is_black_frame(frame):
            black_frames.append(index)
        delta = _mad(frame, window[-1][1]) if window else 0.0
        deltas.append(delta)
        window.append((index, frame, delta))
        if len(window) == 4:
            # Oldest..newest: a=frame[i-3], b=frame[i-2], c=frame[i-1], d=frame[i].
            # The snap-back candidate is c (index i-1); its stored delta is
            # MAD(frame[i-1], frame[i-2]).
            (_, fa, _), (_, fb, _), (ic, fc, step_prev), (_, fd, _) = window
            if step_prev >= motion_threshold:
                revert = _mad(fc, fa)
                resumed = _mad(fd, fb)
                forward = _mad(fd, fc)
                if revert <= snapback_ratio * step_prev and resumed < forward:
                    snapbacks.append(ic)

    active = [i for i in range(1, frame_count) if deltas[i] >= motion_threshold]
    active_window = [active[0], active[-1]] if active else None
    freezes = []
    if active_window is not None:
        run_start = None
        for i in range(active_window[0], active_window[1] + 1):
            if deltas[i] < freeze_threshold:
                if run_start is None:
                    run_start = i
            else:
                if run_start is not None and i - run_start >= min_freeze_frames:
                    freezes.append({"start": run_start, "end": i - 1, "length": i - run_start})
                run_start = None
        if run_start is not None and active_window[1] + 1 - run_start >= min_freeze_frames:
            freezes.append(
                {"start": run_start, "end": active_window[1], "length": active_window[1] + 1 - run_start}
            )
    else:
        failures.append(
            "zero_active_motion: no frame transition >= motion_threshold %s" % motion_threshold
        )
    if freezes and not allow_capture_duplicates:
        failures.append("multi_frame_freezes: %d freeze run(s) >= %d frames inside active motion window"
                        % (len(freezes), min_freeze_frames))
    if black_frames:
        failures.append("black_flash_or_band_frames: %d frame(s) flagged" % len(black_frames))
    if snapbacks:
        failures.append("snapback_flickers: %d 1-frame snap-back flicker(s)" % len(snapbacks))

    stats = parse_framestats(framestats_text) if framestats_text is not None else None
    if stats is not None:
        if not stats["total_frames"]:
            failures.append("framestats_zero_frames: total_frames == 0")
        elif stats["janky_frames_pct"] is not None and stats["janky_frames_pct"] > max_jank_pct:
            failures.append(
                "framestats_janky_frames_pct %.4f > %.4f" % (stats["janky_frames_pct"], max_jank_pct)
            )

    return {
        "status": "PASS" if not failures else "FAIL",
        "frame_count": frame_count,
        "active_motion_window": active_window,
        "multi_frame_freezes": freezes,
        "black_flash_or_band_frames": black_frames,
        "snapback_flickers": snapbacks,
        "framestats": stats,
        "allow_capture_duplicates": bool(allow_capture_duplicates),
        "failures": failures,
    }


def _extract_clip(clip_path, fps):
    tmpdir = tempfile.mkdtemp(prefix="kinetix_anim_frames_")
    pattern = os.path.join(tmpdir, "frame_%05d.png")
    cmd = [
        "ffmpeg", "-y", "-i", clip_path,
        "-vf", "fps=%g" % fps, "-vsync", "cfr", pattern,
    ]
    subprocess.run(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
    return tmpdir


def main(argv=None):
    parser = argparse.ArgumentParser(
        description="Full-clip 60 fps animation, transition & frame-drop gate"
    )
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument("--frames-dir", default=None, help="Directory of PNG frames (100% analyzed)")
    group.add_argument("--clip", default=None, help="MP4 clip (extracted at constant --fps)")
    parser.add_argument("--framestats", default=None, help="Path to dumpsys gfxinfo framestats output")
    parser.add_argument("--fps", type=float, default=60.0)
    parser.add_argument("--motion-threshold", type=float, default=1.0)
    parser.add_argument("--freeze-threshold", type=float, default=0.15)
    parser.add_argument("--min-freeze-frames", type=int, default=2)
    parser.add_argument("--snapback-ratio", type=float, default=0.25)
    parser.add_argument("--max-jank-pct", type=float, default=5.0)
    parser.add_argument(
        "--allow-capture-duplicates",
        action="store_true",
        default=False,
        help=(
            "Record but do not fail on multi-frame capture duplicates "
            "(TASK-007I-D Option 1, t4_continuous_60fps only). All other "
            "strict checks still apply."
        ),
    )
    parser.add_argument("--json-out", default=None)
    args = parser.parse_args(argv)

    framestats_text = None
    if args.framestats:
        with open(args.framestats, "r", encoding="utf-8", errors="replace") as fh:
            framestats_text = fh.read()

    tmpdir = None
    try:
        if args.clip:
            tmpdir = _extract_clip(args.clip, args.fps)
            paths = sorted(glob.glob(os.path.join(tmpdir, "*.png")))
        else:
            paths = sorted(glob.glob(os.path.join(args.frames_dir, "*.png")))
        result = analyze_frames(
            paths,
            fps=args.fps,
            motion_threshold=args.motion_threshold,
            freeze_threshold=args.freeze_threshold,
            min_freeze_frames=args.min_freeze_frames,
            snapback_ratio=args.snapback_ratio,
            max_jank_pct=args.max_jank_pct,
            framestats_text=framestats_text,
            allow_capture_duplicates=args.allow_capture_duplicates,
        )
    finally:
        if tmpdir:
            for name in os.listdir(tmpdir):
                os.remove(os.path.join(tmpdir, name))
            os.rmdir(tmpdir)

    print(
        "animation clip gate: %s frame_count=%d active_motion_window=%s "
        "freezes=%d black=%d snapbacks=%d framestats=%s"
        % (
            result["status"],
            result["frame_count"],
            result["active_motion_window"],
            len(result["multi_frame_freezes"]),
            len(result["black_flash_or_band_frames"]),
            len(result["snapback_flickers"]),
            result["framestats"],
        )
    )
    for failure in result["failures"]:
        print("  FAIL %s" % failure)
    if args.json_out:
        parent = os.path.dirname(os.path.abspath(args.json_out))
        if parent:
            os.makedirs(parent, exist_ok=True)
        with open(args.json_out, "w", encoding="utf-8") as fh:
            json.dump(result, fh, indent=2)
            fh.write("\n")
    return 0 if result["status"] == "PASS" else 1


if __name__ == "__main__":
    sys.exit(main())
