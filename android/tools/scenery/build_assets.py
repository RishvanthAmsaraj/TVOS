"""Turns the finished pictures (relight.py, then tone.py) into TV OS's assets. build_assets.py <4K scenes dir> <Antonio-Light.ttf (beside this file)> <assets/scene dir> [dawn,...]
  dawn/day/dusk/night.jpg  the picture at each time of day, 1920x1080: the stand-in until the video plays, and what the
                           glass is made from
  dawn-2160.mp4, -1080.mp4 the same as a one-picture video for the TV's video plane (encode.ps1, pack_video.py; needs
                           Windows)
  hill.png                 the scenery's outline where the clock stands (1080p pixels x 480..1440, y 80..620), white = scenery
  digits.png               the clock's glyphs 0-9 and : as glass: red/green = which way the surface leans, blue = depth
                           inside the edge x 8, alpha = coverage; one after another, each CELL_PAD wider on both sides"""
import os, subprocess, sys, tempfile
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from PIL import Image, ImageDraw, ImageFont
from scipy.ndimage import gaussian_filter as gf, distance_transform_edt as edt
src, ttf, out = sys.argv[1:4]
HERE = os.path.dirname(os.path.abspath(__file__)); sys.path.insert(0, HERE)
from pack_video import pack
small = {}
WANT = sys.argv[4].split(',') if len(sys.argv) > 4 else ['dawn', 'day', 'dusk', 'night']
for n in WANT:
    big = Image.open(f'{src}/scene-{n}.jpg'); small[n] = big.resize((1920, 1080), Image.LANCZOS)
    small[n].save(f'{out}/{n}.jpg', quality=91, optimize=True, progressive=False)
with tempfile.TemporaryDirectory(dir=src) as tmp:
    def video(job):
        n, h = job; pic, raw = os.path.abspath(f'{src}/scene-{n}.jpg'), f'{tmp}/{n}-{h}.mp4'
        if h == 1080: pic = f'{tmp}/{n}.png'; small[n].save(pic)
        r = subprocess.run(['powershell.exe', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', os.path.join(HERE, 'encode.ps1'),
                            os.path.normpath(pic), os.path.normpath(raw), '160' if h == 2160 else '90'], capture_output=True, text=True)
        assert os.path.exists(raw) and os.path.getsize(raw), r.stderr
        return (n, *pack(raw, f'{out}/{n}-{h}.mp4'))
    with ThreadPoolExecutor(3) as ex:                      # (graphics chips encode only a few videos at once)
        for v in ex.map(video, [(n, h) for h in (2160, 1080) for n in small]): print('video', *v)
cut = Image.open(f'{src}/scene-cut.png').convert('L').resize((1920, 1080), Image.LANCZOS)
cut.crop((480, 80, 1440, 620)).save(f'{out}/hill.png', optimize=True)
S, HGT, PAD = 8, 360, 4
f = ImageFont.truetype(ttf, 400); b = f.getbbox('0'); size = 400 * HGT / (b[3] - b[1])
f = ImageFont.truetype(ttf, round(size * S)); top = f.getbbox('0')[1]
cells, starts, advs, x = [], [], [], 0
for ch in '0123456789:':
    adv = f.getlength(ch) / S; w = int(np.ceil(adv)) + 2 * PAD; h = HGT + 2 * PAD
    m = Image.new('L', (w * S, h * S), 0); ImageDraw.Draw(m).text((PAD * S, PAD * S - top), ch, font=f, fill=255)
    M = np.asarray(m) > 127; D = ((edt(M) - edt(~M)) / S).astype(np.float32)
    D = np.asarray(Image.fromarray(D).resize((w, h), Image.BOX)); D = gf(D, .5)
    gy, gx = np.gradient(gf(D, 1.6)); nl = np.maximum(np.hypot(gx, gy), .25)
    a = np.clip(D + .5, 0, 1); k = a > 0
    c = np.zeros((h, w, 4), np.uint8)
    c[..., 0] = np.where(k, np.clip(-gx / nl * 127 + 128, 0, 255), 0); c[..., 1] = np.where(k, np.clip(-gy / nl * 127 + 128, 0, 255), 0)
    c[..., 2] = np.where(k, np.clip(D * 8, 0, 255), 0); c[..., 3] = a * 255 + .5
    cells.append(c); starts.append(x); advs.append(round(adv, 2)); x += w; print(ch, 'adv %.2f' % adv, 'deepest %.1f' % D.max())
Image.fromarray(np.concatenate(cells, 1), 'RGBA').save(f'{out}/digits.png', optimize=True)
print('STARTS', starts + [x]); print('ADVANCES', advs, 'height', HGT + 2 * PAD)
