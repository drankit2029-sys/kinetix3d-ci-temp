#!/usr/bin/env python3
"""5-form-factor screenshot visual gate (TASK-FIX-006).

Uses PIL.Image when installed, with an exported pure-Python stdlib PNG
decoder (decode_png_stdlib -> (width, height, rgb_bytes)) built on zlib +
struct. The decoder concatenates ALL IDAT chunks before decompressing
(required for real Android screencap -p multi-IDAT PNGs) and implements all
5 scanline unfilters (0=None, 1=Sub, 2=Up, 3=Average, 4=Paeth) for 8-bit
RGB (color_type 2) and RGBA (color_type 6) PNGs.

Checks per PNG:
  1. Outer-perimeter pure-black dead-band: top/bottom/left/right
     --edge-fraction strips; pure black is R<=2 and G<=2 and B<=2 (never
     #090B0E/#0B0D12 Obsidian chrome). Fails if any strip exceeds
     --max-edge-black-ratio pure-black pixels.
  2. Center viewport collapse: x in [25%..75%], y in [20%..55%] luminance
     mean/std. Fails if std < --min-center-std AND mean < --min-center-mean.

JSON: {"status": "PASS"|"FAIL", "checked_count": N, "results": [...]}.
Exit 0 on all pass, 1 on any failure.
"""

import argparse
import glob
import json
import math
import os
import struct
import sys
import zlib


def _paeth(a, b, c):
    p = a + b - c
    pa = abs(p - a)
    pb = abs(p - b)
    pc = abs(p - c)
    if pa <= pb and pa <= pc:
        return a
    if pb <= pc:
        return b
    return c


def decode_png_stdlib(path):
    """Decode an 8-bit RGB/RGBA PNG with stdlib only.

    Returns (width, height, rgb_bytes) with alpha dropped for RGBA.
    """
    with open(path, "rb") as fh:
        data = fh.read()
    return decode_png_bytes_stdlib(data)


def decode_png_bytes_stdlib(data):
    if len(data) < 8 or data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("not a PNG file")
    pos = 8
    width = height = None
    bit_depth = color_type = None
    idat = bytearray()
    while pos + 8 <= len(data):
        (length,) = struct.unpack(">I", data[pos : pos + 4])
        ctype = data[pos + 4 : pos + 8]
        chunk_start = pos + 8
        chunk_end = chunk_start + length
        if chunk_end + 4 > len(data):
            raise ValueError("truncated PNG chunk")
        chunk = data[chunk_start:chunk_end]
        if ctype == b"IHDR":
            width, height, bit_depth, color_type = struct.unpack(">IIBB", chunk[:10])
        elif ctype == b"IDAT":
            idat.extend(chunk)
        elif ctype == b"IEND":
            break
        pos = chunk_end + 4
    if width is None:
        raise ValueError("missing IHDR")
    if bit_depth != 8:
        raise ValueError("unsupported bit depth %r (only 8)" % (bit_depth,))
    if color_type == 2:
        bpp = 3
    elif color_type == 6:
        bpp = 4
    else:
        raise ValueError("unsupported color type %r (only 2=RGB, 6=RGBA)" % (color_type,))

    raw = zlib.decompress(bytes(idat))
    stride = width * bpp
    expected = (stride + 1) * height
    if len(raw) < expected:
        raise ValueError("decompressed data too short: %d < %d" % (len(raw), expected))

    out = bytearray(width * height * 3)
    prev_row = bytearray(stride)
    src = 0
    for y in range(height):
        ftype = raw[src]
        src += 1
        row = bytearray(raw[src : src + stride])
        src += stride
        if ftype == 0:
            pass
        elif ftype == 1:
            for x in range(bpp, stride):
                row[x] = (row[x] + row[x - bpp]) & 0xFF
        elif ftype == 2:
            for x in range(stride):
                row[x] = (row[x] + prev_row[x]) & 0xFF
        elif ftype == 3:
            for x in range(stride):
                left = row[x - bpp] if x >= bpp else 0
                row[x] = (row[x] + ((left + prev_row[x]) >> 1)) & 0xFF
        elif ftype == 4:
            for x in range(stride):
                left = row[x - bpp] if x >= bpp else 0
                up_left = prev_row[x - bpp] if x >= bpp else 0
                row[x] = (row[x] + _paeth(left, prev_row[x], up_left)) & 0xFF
        else:
            raise ValueError("unknown PNG filter %d" % ftype)
        prev_row = row
        if bpp == 3:
            out[y * stride : (y + 1) * stride] = row
        else:
            base = y * width * 3
            o = base
            for x in range(width):
                s = x * 4
                out[o] = row[s]
                out[o + 1] = row[s + 1]
                out[o + 2] = row[s + 2]
                o += 3
    return width, height, bytes(out)


def load_rgb(path):
    """(width, height, rgb_bytes); Pillow when available, else stdlib."""
    try:
        from PIL import Image

        with Image.open(path) as img:
            rgb = img.convert("RGB")
            return rgb.size[0], rgb.size[1], rgb.tobytes()
    except ImportError:
        return decode_png_stdlib(path)


def _is_pure_black(rgb, idx):
    return rgb[idx] <= 2 and rgb[idx + 1] <= 2 and rgb[idx + 2] <= 2


def check_png_file(
    path,
    edge_fraction=0.04,
    max_edge_black_ratio=0.95,
    min_center_std=1.5,
    min_center_mean=3.0,
):
    result = {
        "path": str(path),
        "status": "PASS",
        "width": None,
        "height": None,
        "edge_black_ratio": {},
        "center_mean": None,
        "center_std": None,
        "failures": [],
    }
    try:
        width, height, rgb = load_rgb(path)
    except Exception as exc:
        result["status"] = "FAIL"
        result["failures"].append("decode_failed: %s" % exc)
        return result
    result["width"] = width
    result["height"] = height

    thick_x = max(1, int(round(edge_fraction * width)))
    thick_y = max(1, int(round(edge_fraction * height)))

    def strip_ratio(coords):
        total = 0
        black = 0
        for (x, y) in coords:
            idx = (y * width + x) * 3
            total += 1
            if _is_pure_black(rgb, idx):
                black += 1
        return (black / total) if total else 0.0

    strips = {
        "top": ((x, y) for y in range(thick_y) for x in range(width)),
        "bottom": ((x, y) for y in range(height - thick_y, height) for x in range(width)),
        "left": ((x, y) for x in range(thick_x) for y in range(height)),
        "right": ((x, y) for x in range(width - thick_x, width) for y in range(height)),
    }
    for name, coords in strips.items():
        ratio = strip_ratio(coords)
        result["edge_black_ratio"][name] = round(ratio, 6)
        if ratio > max_edge_black_ratio:
            result["status"] = "FAIL"
            result["failures"].append(
                "edge_%s_pure_black_ratio %.4f > %.4f" % (name, ratio, max_edge_black_ratio)
            )

    x0 = int(width * 0.25)
    x1 = int(width * 0.75)
    y0 = int(height * 0.20)
    y1 = int(height * 0.55)
    if x1 <= x0:
        x1 = min(width, x0 + 1)
    if y1 <= y0:
        y1 = min(height, y0 + 1)
    count = 0
    total = 0.0
    total_sq = 0.0
    for y in range(y0, y1):
        row_base = y * width * 3
        for x in range(x0, x1):
            idx = row_base + x * 3
            lum = 0.2126 * rgb[idx] + 0.7152 * rgb[idx + 1] + 0.0722 * rgb[idx + 2]
            total += lum
            total_sq += lum * lum
            count += 1
    if count:
        mean = total / count
        var = max(0.0, total_sq / count - mean * mean)
        std = math.sqrt(var)
    else:
        mean = 0.0
        std = 0.0
    result["center_mean"] = round(mean, 6)
    result["center_std"] = round(std, 6)
    if std < min_center_std and mean < min_center_mean:
        result["status"] = "FAIL"
        result["failures"].append(
            "center_viewport_collapsed mean %.4f std %.4f (min_mean %.4f min_std %.4f)"
            % (mean, std, min_center_mean, min_center_std)
        )
    return result


def collect_pngs(inputs):
    files = []
    for item in inputs:
        if os.path.isdir(item):
            for p in sorted(glob.glob(os.path.join(item, "**", "*.png"), recursive=True)):
                files.append(p)
            for p in sorted(glob.glob(os.path.join(item, "*.png"))):
                if p not in files:
                    files.append(p)
        else:
            files.append(item)
    # Dedupe preserving order.
    seen = set()
    out = []
    for f in files:
        if f not in seen:
            seen.add(f)
            out.append(f)
    return out


def main(argv=None):
    parser = argparse.ArgumentParser(description="Kinetix3D screenshot visual gate")
    parser.add_argument("inputs", nargs="+", help="PNG files or directories")
    parser.add_argument("--json-out", default=None)
    parser.add_argument("--edge-fraction", type=float, default=0.04)
    parser.add_argument("--max-edge-black-ratio", type=float, default=0.95)
    parser.add_argument("--min-center-std", type=float, default=1.5)
    parser.add_argument("--min-center-mean", type=float, default=3.0)
    args = parser.parse_args(argv)

    files = collect_pngs(args.inputs)
    results = []
    for f in files:
        r = check_png_file(
            f,
            edge_fraction=args.edge_fraction,
            max_edge_black_ratio=args.max_edge_black_ratio,
            min_center_std=args.min_center_std,
            min_center_mean=args.min_center_mean,
        )
        results.append(r)
        print("%s %s %sx%s" % (r["status"], f, r["width"], r["height"]))
        for failure in r["failures"]:
            print("  FAIL %s: %s" % (f, failure))

    if not files:
        overall = "FAIL"
    else:
        overall = "PASS" if all(r["status"] == "PASS" for r in results) else "FAIL"
    payload = {"status": overall, "checked_count": len(results), "results": results}
    print("screenshot visual gate: %s checked_count=%d" % (overall, len(results)))
    if args.json_out:
        parent = os.path.dirname(os.path.abspath(args.json_out))
        if parent:
            os.makedirs(parent, exist_ok=True)
        with open(args.json_out, "w", encoding="utf-8") as fh:
            json.dump(payload, fh, indent=2)
            fh.write("\n")
    return 0 if overall == "PASS" else 1


if __name__ == "__main__":
    sys.exit(main())
