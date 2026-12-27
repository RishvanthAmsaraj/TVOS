"""Fits someone's own photo to TV OS's Home: fit_photo.py <photo> <background.jpg to write> [zoom 1.0] [middle 0.5] [light 1.0]

Home puts two pills in the top corners, the date over the dock (y 677 to 720 of 1080) and the dock below it (750 to 1026). So a
photo works best with its faces between the pills and the date, and quiet behind the date.
  zoom    how much larger than just filling the screen; what is too much is cut off at the top, so a larger zoom also lifts the picture
  middle  what part of the photo's width stands in the middle of the screen (0 left, 1 right)
  light   how much of the light is left behind the date and the dock; it falls off softly from y 590 to 715, like a lamp's
"""
import sys
import numpy as np
from PIL import Image
src, out = sys.argv[1:3]; zoom, middle, light = (float(sys.argv[i]) if len(sys.argv) > i else d for i, d in ((3, 1.0), (4, 0.5), (5, 1.0)))
W, H = 1920, 1080
p = Image.open(src).convert('RGB'); k = max(W / p.width, H / p.height) * zoom; w, h = W / k, H / k
x = min(max(p.width * middle - w / 2, 0), p.width - w); y = p.height - h
a = np.asarray(p.resize((W, H), Image.LANCZOS, box=(x, y, x + w, y + h)), np.float32) / 255
t = np.clip((np.arange(H, dtype=np.float32) - 590) / (715 - 590), 0, 1); t = t * t * (3 - 2 * t)
a = (a ** 2.2 * (1 - (1 - light) * t)[:, None, None]) ** (1 / 2.2)                             # (light adds up in linear light)
a = a * 255 + np.random.default_rng(1).uniform(-0.5, 0.5, (H, W, 1)).astype(np.float32)       # dithered, so the fall-off doesn't band
Image.fromarray(np.clip(a + 0.5, 0, 255).astype(np.uint8)).save(out, quality=95, subsampling=0)
