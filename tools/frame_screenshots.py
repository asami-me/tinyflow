# SPDX-License-Identifier: GPL-3.0-or-later
"""Wrap raw Android screenshots in a clean device bezel for the README gallery.

Usage:
  # Frame every PNG in a folder into docs/images/
  python tools/frame_screenshots.py path/to/raw_screenshots/ --out docs/images

  # Frame a single screenshot to a specific output file
  python tools/frame_screenshots.py raw_main.png --out docs/images/screen-main.png

  # Capture directly from a connected ADB device and frame it
  python tools/frame_screenshots.py --adb docs/images/screen-main.png

Requires Pillow (`pip install pillow`).
"""

from __future__ import annotations

import argparse
import io
import subprocess
import sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter


def frame_screenshot(
    src: Image.Image,
    *,
    screen_width: int = 740,
    bezel: int = 22,
    screen_radius: int = 84,
    padding: int = 44,
    punch_hole: bool = False,
) -> Image.Image:
    """Return a transparent RGBA image with `src` framed inside a dark-titanium bezel."""
    img = src.convert("RGBA")
    aspect = img.height / max(img.width, 1)
    screen_height = round(screen_width * aspect)
    img = img.resize((screen_width, screen_height), Image.Resampling.LANCZOS)

    phone_w = screen_width + bezel * 2
    phone_h = screen_height + bezel * 2
    outer_radius = screen_radius + bezel

    canvas_w = phone_w + padding * 2
    canvas_h = phone_h + padding * 2
    px, py = padding, padding

    canvas = Image.new("RGBA", (canvas_w, canvas_h), (0, 0, 0, 0))

    # Soft multi-layer drop shadow
    shadow = Image.new("RGBA", (canvas_w, canvas_h), (0, 0, 0, 0))
    sdraw = ImageDraw.Draw(shadow)
    sdraw.rounded_rectangle(
        [px + 4, py + 18, px + phone_w - 4, py + phone_h + 14],
        radius=outer_radius,
        fill=(0, 0, 0, 105),
    )
    shadow = shadow.filter(ImageFilter.GaussianBlur(radius=24))
    canvas.alpha_composite(shadow)

    # Subtle hardware buttons on right edge
    body = Image.new("RGBA", (canvas_w, canvas_h), (0, 0, 0, 0))
    bdraw = ImageDraw.Draw(body)
    btn_x0 = px + phone_w - 2
    btn_x1 = px + phone_w + 5
    bdraw.rounded_rectangle(
        [btn_x0, py + int(phone_h * 0.21), btn_x1, py + int(phone_h * 0.275)],
        radius=3,
        fill=(43, 45, 41, 255),
    )
    bdraw.rounded_rectangle(
        [btn_x0, py + int(phone_h * 0.30), btn_x1, py + int(phone_h * 0.41)],
        radius=3,
        fill=(43, 45, 41, 255),
    )

    # Dark-titanium outer bezel with subtle highlight stroke
    bdraw.rounded_rectangle(
        [px, py, px + phone_w, py + phone_h],
        radius=outer_radius,
        fill=(26, 27, 25, 255),
        outline=(78, 82, 76, 255),
        width=3,
    )
    bdraw.rounded_rectangle(
        [px + 3, py + 3, px + phone_w - 3, py + phone_h - 3],
        radius=outer_radius - 3,
        outline=(14, 15, 14, 255),
        width=3,
    )
    canvas.alpha_composite(body)

    # Clip screenshot to rounded screen corners
    mask = Image.new("L", (screen_width, screen_height), 0)
    mdraw = ImageDraw.Draw(mask)
    mdraw.rounded_rectangle(
        [0, 0, screen_width, screen_height],
        radius=screen_radius,
        fill=255,
    )
    screen_layer = Image.new("RGBA", (screen_width, screen_height), (0, 0, 0, 0))
    screen_layer.paste(img, (0, 0), mask)

    if punch_hole:
        cdraw = ImageDraw.Draw(screen_layer)
        r = max(12, screen_width // 54)
        cx = screen_width // 2
        cy = int(r * 2.4)
        cdraw.ellipse([cx - r, cy - r, cx + r, cy + r], fill=(11, 12, 11, 255))

    canvas.paste(screen_layer, (px + bezel, py + bezel), screen_layer)
    return canvas


def capture_from_adb(adb_path: str) -> Image.Image:
    proc = subprocess.run(
        [adb_path, "exec-out", "screencap", "-p"],
        check=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    return Image.open(io.BytesIO(proc.stdout))


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description="Frame Android screenshots for the TinyFlow README.")
    parser.add_argument("inputs", nargs="*", type=Path, help="PNG files or a directory of PNGs.")
    parser.add_argument("--out", type=Path, default=Path("docs/images"), help="Output file or directory.")
    parser.add_argument("--adb", type=Path, metavar="OUT_PNG", help="Capture via `adb exec-out screencap -p` and frame.")
    parser.add_argument("--adb-bin", default="adb", help="Path to adb executable (default: adb).")
    parser.add_argument("--width", type=int, default=740, help="Target inner screen width in pixels (default: 740).")
    parser.add_argument("--camera", action="store_true", help="Draw a subtle top-center camera punch-hole.")
    args = parser.parse_args(argv)

    if args.adb:
        raw = capture_from_adb(args.adb_bin)
        framed = frame_screenshot(raw, screen_width=args.width, punch_hole=args.camera)
        args.adb.parent.mkdir(parents=True, exist_ok=True)
        framed.save(args.adb, optimize=True)
        print(f"Captured & framed -> {args.adb} ({framed.size[0]}x{framed.size[1]})")
        return 0

    if not args.inputs:
        parser.error("Provide one or more PNG paths/folders, or use --adb OUT_PNG.")

    files: list[Path] = []
    for item in args.inputs:
        if item.is_dir():
            files.extend(sorted(p for p in item.iterdir() if p.suffix.lower() in {".png", ".jpg", ".jpeg", ".webp"}))
        elif item.is_file():
            files.append(item)
        else:
            print(f"Skipping missing path: {item}", file=sys.stderr)

    if not files:
        print("No image files found.", file=sys.stderr)
        return 1

    single_file_out = len(files) == 1 and args.out.suffix.lower() == ".png"
    for src_path in files:
        dst_path = args.out if single_file_out else (args.out / f"{src_path.stem}.png")
        dst_path.parent.mkdir(parents=True, exist_ok=True)
        with Image.open(src_path) as im:
            framed = frame_screenshot(im, screen_width=args.width, punch_hole=args.camera)
            framed.save(dst_path, optimize=True)
        print(f"Framed {src_path} -> {dst_path} ({framed.size[0]}x{framed.size[1]})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
