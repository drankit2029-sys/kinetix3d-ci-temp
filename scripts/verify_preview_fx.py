#!/usr/bin/env python3
"""TASK-006F Gate B: uncheatable paused-frame live-FX pixel diff.

Compares the preview viewport crop of two screenshots taken on the exact same
paused video frame (2.000 s): one with a clean graph, one with the ColorSuite ->
Blur -> Glow graph. Uses PIL when available, else falls back to ffmpeg raw RGB.

Asserts:
  * clean crop has non-trivial visual variance (std > 15.0), not solid black/white
  * mean_abs_diff(clean_crop, fx_crop) >= 8.0 (out of 255)
"""

import argparse
import subprocess
import sys

Y0_FRACTION = 0.08
Y1_FRACTION = 0.34
MIN_STD = 15.0
MIN_MEAN_ABS_DIFF = 8.0


def load_rgb_ffmpeg(path):
    probe = subprocess.run(
        [
            "ffprobe", "-v", "error", "-select_streams", "v:0",
            "-show_entries", "stream=width,height", "-of", "csv=p=0:s=x", path,
        ],
        check=True, capture_output=True, text=True,
    ).stdout.strip()
    width, height = (int(v) for v in probe.split("x")[:2])
    raw = subprocess.run(
        [
            "ffmpeg", "-v", "error", "-i", path, "-f", "rawvideo",
            "-pix_fmt", "rgb24", "-",
        ],
        check=True, capture_output=True,
    ).stdout
    expected = width * height * 3
    if len(raw) < expected:
        raise SystemExit(f"ffmpeg produced {len(raw)} bytes, expected {expected}")
    return width, height, raw


def load_rgb(path):
    try:
        from PIL import Image
    except ImportError:
        return load_rgb_ffmpeg(path)
    with Image.open(path) as im:
        rgb = im.convert("RGB")
        return rgb.width, rgb.height, rgb.tobytes()


def crop(width, height, raw):
    y0 = int(height * Y0_FRACTION)
    y1 = int(height * Y1_FRACTION)
    rows = []
    for y in range(y0, y1):
        start = (y * width) * 3
        rows.append(raw[start:start + width * 3])
    return b"".join(rows), (y1 - y0) * width


def stats(pixels):
    count = len(pixels)
    total = sum(pixels)
    mean = total / count
    variance = sum((v - mean) ** 2 for v in pixels) / count
    return mean, variance ** 0.5, min(pixels), max(pixels)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("clean")
    parser.add_argument("fx")
    parser.add_argument("--out", default="fx_pixel_diff.txt")
    args = parser.parse_args()

    cw, ch, craw = load_rgb(args.clean)
    fw, fh, fraw = load_rgb(args.fx)
    if (cw, ch) != (fw, fh):
        raise SystemExit(f"screenshot size mismatch: {cw}x{ch} vs {fw}x{fh}")

    clean_crop, npix = crop(cw, ch, craw)
    fx_crop, _ = crop(fw, fh, fraw)
    cmean, cstd, cmin, cmax = stats(clean_crop)
    fmean, fstd, _, _ = stats(fx_crop)
    mad = sum(abs(a - b) for a, b in zip(clean_crop, fx_crop)) / npix

    lines = [
        f"image={cw}x{ch} crop_y={Y0_FRACTION:.2f}..{Y1_FRACTION:.2f} pixels={npix}",
        f"clean mean={cmean:.2f} std={cstd:.2f} min={cmin} max={cmax}",
        f"fx    mean={fmean:.2f} std={fstd:.2f}",
        f"mean_abs_diff={mad:.3f} (threshold {MIN_MEAN_ABS_DIFF})",
        f"clean_std={cstd:.3f} (threshold {MIN_STD})",
    ]
    ok = cstd > MIN_STD and not (cmin == cmax) and mad >= MIN_MEAN_ABS_DIFF
    lines.append("RESULT=" + ("PASS" if ok else "FAIL"))
    report = "\n".join(lines) + "\n"
    with open(args.out, "w", encoding="utf-8") as handle:
        handle.write(report)
    sys.stdout.write(report)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
