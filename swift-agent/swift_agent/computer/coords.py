"""Vision-to-screen coordinate mapper (derived from nanoMuse `nanomuse/computer/coords.py`).

Portions derived from UI-TARS-desktop (https://github.com/bytedance/UI-TARS-desktop),
Copyright (c) 2025 Bytedance, Inc. and its affiliates, Apache License 2.0:
``smart_resize`` follows ``smartResizeForV15`` and ``from_norm`` / ``box_centre``
follow ``parseBoxToScreenCoords``.
"""

from __future__ import annotations

import math
from collections.abc import Sequence
from dataclasses import dataclass

IMAGE_FACTOR = 28
MIN_PIXELS = 100 * IMAGE_FACTOR * IMAGE_FACTOR
MAX_PIXELS = 16384 * IMAGE_FACTOR * IMAGE_FACTOR
MAX_RATIO = 200
NORM = 1000
PICTURE_MAX_PIXELS = 2_000_000


def _round_by(num: float, factor: int) -> int:
    return int(round(num / factor)) * factor


def _floor_by(num: float, factor: int) -> int:
    return int(math.floor(num / factor)) * factor


def _ceil_by(num: float, factor: int) -> int:
    return int(math.ceil(num / factor)) * factor


def smart_resize(
    height: int,
    width: int,
    factor: int = IMAGE_FACTOR,
    min_pixels: int = MIN_PIXELS,
    max_pixels: int = MAX_PIXELS,
    max_ratio: int = MAX_RATIO,
) -> tuple[int, int]:
    if height <= 0 or width <= 0:
        raise ValueError("a picture needs a positive width and height")
    if max(height, width) / min(height, width) > max_ratio:
        raise ValueError(f"aspect ratio must be below {max_ratio}")
    h_bar = max(factor, _round_by(height, factor))
    w_bar = max(factor, _round_by(width, factor))
    if h_bar * w_bar > max_pixels:
        beta = math.sqrt((height * width) / max_pixels)
        h_bar = max(factor, _floor_by(height / beta, factor))
        w_bar = max(factor, _floor_by(width / beta, factor))
    elif h_bar * w_bar < min_pixels:
        beta = math.sqrt(min_pixels / (height * width))
        h_bar = _ceil_by(height * beta, factor)
        w_bar = _ceil_by(width * beta, factor)
    return w_bar, h_bar


def picture_size(
    screen_w: int,
    screen_h: int,
    max_width: int = 0,
    max_pixels: int = PICTURE_MAX_PIXELS,
) -> tuple[int, int]:
    if screen_w <= 0 or screen_h <= 0:
        return 0, 0
    w, h = float(screen_w), float(screen_h)
    if max_width and w > max_width:
        h = h * max_width / w
        w = float(max_width)
    if max_pixels and w * h > max_pixels:
        k = math.sqrt(max_pixels / (w * h))
        w, h = w * k, h * k
    try:
        return smart_resize(max(1, int(round(h))), max(1, int(round(w))))
    except ValueError:
        return int(round(w)), int(round(h))


def box_centre(box: Sequence[float]) -> tuple[float, float]:
    values = [float(v) for v in box]
    if len(values) == 2:
        return values[0], values[1]
    if len(values) != 4:
        raise ValueError("expected [x, y] or [x1, y1, x2, y2]")
    x1, y1, x2, y2 = values
    return (x1 + x2) / 2.0, (y1 + y2) / 2.0


def from_norm(x: float, y: float, image_w: int, image_h: int) -> tuple[float, float]:
    px = round(x / NORM * image_w * NORM) / NORM
    py = round(y / NORM * image_h * NORM) / NORM
    return px, py


@dataclass(frozen=True)
class Mapping:
    screen_w: int
    screen_h: int
    image_w: int
    image_h: int

    def picture_to_screen(self, px: float, py: float) -> tuple[int, int]:
        sx = int(round(px * self.screen_w / max(1, self.image_w)))
        sy = int(round(py * self.screen_h / max(1, self.image_h)))
        return (
            max(0, min(self.screen_w - 1, sx)),
            max(0, min(self.screen_h - 1, sy)),
        )

    def norm_to_screen(self, nx: float, ny: float) -> tuple[int, int]:
        px, py = from_norm(nx, ny, self.image_w, self.image_h)
        return self.picture_to_screen(px, py)
