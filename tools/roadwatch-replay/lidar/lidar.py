# What stands beside a clip's road as France's laser survey has it (IGN LiDAR HD, open licence): the height of everything
# above the ground (MNH, 0.5 m grid), what it is (class map) and the aerial photo, around the clip's GPS track; then the
# view from the car drawn from them (voxel-column rendering, flat ground) beside the camera's frame, to see whether trees,
# hedges, walls and buildings land where the camera has them.
# Usage: lidar.py <clip-dir> [every-s]   (run with .venv-train; sends the clip's area to data.geopf.fr, like aerial.py)
# Rasters are cached in lidar-tiles/; sheets go to <clip>/lidar/.
import sys, json, math, os, subprocess, urllib.request, urllib.parse, hashlib
import numpy as np
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
CACHE = os.path.join(HERE, 'lidar-tiles')
WMS = 'https://data.geopf.fr/wms-r/wms?'
R = 6378137.0
RES = 0.5            # ground metres a pixel
CAM_H = 1.3          # the phone's height over the road, metres
FAR = 120.0

def fetch(layer, fmt, bbox, w, h, style=''):
    q = dict(SERVICE='WMS', VERSION='1.3.0', REQUEST='GetMap', LAYERS=layer, STYLES=style, CRS='EPSG:3857',
             BBOX=','.join(f'{v:.2f}' for v in bbox), WIDTH=w, HEIGHT=h, FORMAT=fmt)
    url = WMS + urllib.parse.urlencode(q)
    os.makedirs(CACHE, exist_ok=True)
    p = os.path.join(CACHE, hashlib.sha1(url.encode()).hexdigest()[:16])
    if not os.path.exists(p):
        req = urllib.request.Request(url, headers={'User-Agent': 'road-lidar/1'})
        with urllib.request.urlopen(req, timeout=60) as r:
            if not r.headers.get('Content-Type', '').startswith(fmt.split(';')[0]):
                raise RuntimeError(f'{layer}: {r.headers.get("Content-Type")} {r.read(300)!r}')
            open(p, 'wb').write(r.read())
    return p

def merc(lat, lon):
    return R * math.radians(lon), R * math.asinh(math.tan(math.radians(lat)))

class Rasters:
    """Height above ground, class colours and the photo on one grid of RES ground metres, north up."""
    def __init__(self, x0, y0, x1, y1, lat):
        self.k = 1 / math.cos(math.radians(lat))           # mercator metres a ground metre
        step = RES * self.k
        self.x0, self.y1, self.step = x0, y1, step
        W = int((x1 - x0) / step) + 1; H = int((y1 - y0) / step) + 1
        self.h = np.zeros((H, W), np.float32); self.cls = np.zeros((H, W, 3), np.uint8); self.rgb = np.zeros((H, W, 3), np.uint8)
        T = 1024
        for ty in range(0, H, T):
            for tx in range(0, W, T):
                w = min(T, W - tx); hh = min(T, H - ty)
                bb = (x0 + tx * step, y1 - (ty + hh) * step, x0 + (tx + w) * step, y1 - ty * step)
                p = fetch('IGNF_LIDAR-HD_MNH_ELEVATION.ELEVATIONGRIDCOVERAGE.WGS84G', 'image/x-bil;bits=32', bb, w, hh)
                v = np.fromfile(p, '<f4').reshape(hh, w)
                self.h[ty:ty + hh, tx:tx + w] = np.where((v > -50) & (v < 400), v, 0)   # no-data reads huge or negative
                p = fetch('IGNF_LIDAR-HD_CLASS', 'image/png', bb, w, hh, 'cartes-classes')
                self.cls[ty:ty + hh, tx:tx + w] = np.asarray(Image.open(p).convert('RGB'))
                p = fetch('ORTHOIMAGERY.ORTHOPHOTOS', 'image/jpeg', bb, w, hh)
                self.rgb[ty:ty + hh, tx:tx + w] = np.asarray(Image.open(p).convert('RGB'))

    def cell(self, mx, my):
        c = np.clip(((mx - self.x0) / self.step).astype(int), 0, self.h.shape[1] - 1)
        r = np.clip(((self.y1 - my) / self.step).astype(int), 0, self.h.shape[0] - 1)
        return r, c

def track(clip):
    s = [p for p in json.load(open(os.path.join(clip, 'clip.json')))['samples'] if p.get('lat') is not None]
    t = np.array([p['offsetMs'] for p in s], float) / 1000
    xy = np.array([merc(p['lat'], p['lng']) for p in s])
    k = 3   # the GPS steps a metre or two
    sm = np.stack([np.convolve(np.pad(xy[:, i], k, mode='edge'), np.ones(2 * k + 1) / (2 * k + 1), mode='valid') for i in (0, 1)], 1)
    return t, sm, s[0]['lat']

def camera(clip):
    out = []
    for line in open(os.path.join(clip, 'road.jsonl')):
        d = json.loads(line); out.append((d['offsetMs'] / 1000, d['horizonY'], d['carX'], d['hfov']))
    return np.array(out)

def pose(t, sm, at):
    x = np.interp(at, t, sm[:, 0]); y = np.interp(at, t, sm[:, 1])
    # Heading from where the car was a second before to a second after (standing: the last known).
    for span in (1, 2, 4, 8):
        dx = np.interp(at + span, t, sm[:, 0]) - np.interp(at - span, t, sm[:, 0])
        dy = np.interp(at + span, t, sm[:, 1]) - np.interp(at - span, t, sm[:, 1])
        if math.hypot(dx, dy) > 3: break
    return x, y, math.atan2(dx, dy)          # heading clockwise from north

def render(ras, x, y, head, hfov, horizon, carX, W, H, colour):
    """Voxel columns: march each screen column's ray near to far, fill what each cell's top rises above."""
    f = W / 2 / math.tan(math.radians(hfov) / 2)
    us = np.arange(W)
    off = np.arctan((us - carX * W) / f)
    ang = head + off
    sx, sy = np.sin(ang), np.cos(ang)
    img = np.zeros((H, W, 3), np.float32); img[:] = (150, 180, 215)      # sky
    ybuf = np.full(W, H, np.int32)
    hz = horizon * H
    d = 1.5
    while d < FAR:
        mx = x + sx * d * ras.k; my = y + sy * d * ras.k
        r, c = ras.cell(mx, my)
        h = ras.h[r, c]
        z = d * np.cos(off)
        top = np.clip((hz - (h - CAM_H) * f / z).astype(np.int32), 0, H)
        col = colour[r, c].astype(np.float32)
        fog = min(d / FAR, 1) ** 1.5 * 0.6
        col = col * (1 - fog) + np.array([150, 180, 215]) * fog
        for u in np.nonzero(top < ybuf)[0]:
            img[top[u]:ybuf[u], u] = col[u]
        ybuf = np.minimum(ybuf, top)
        d += max(0.25, d * 0.01)
    return img.astype(np.uint8)

def frame(video, at, W, H):
    p = subprocess.run(['ffmpeg', '-v', 'error', '-ss', f'{at:.2f}', '-i', video, '-frames:v', '1', '-vf', f'scale={W}:{H}',
                        '-f', 'rawvideo', '-pix_fmt', 'rgb24', '-'], capture_output=True, check=True).stdout
    return np.frombuffer(p, np.uint8).reshape(H, W, 3)

if __name__ == '__main__':
    clip = sys.argv[1]; every = float(sys.argv[2]) if len(sys.argv) > 2 else 4
    t, sm, lat = track(clip)
    pad = (FAR + 20) / math.cos(math.radians(lat))
    ras = Rasters(sm[:, 0].min() - pad, sm[:, 1].min() - pad, sm[:, 0].max() + pad, sm[:, 1].max() + pad, lat)
    print(f'{clip}: grid {ras.h.shape[1]}x{ras.h.shape[0]}, height max {ras.h.max():.1f} m, '
          f'cells over 2 m {np.mean(ras.h > 2) * 100:.0f} %')
    out = os.path.join(clip, 'lidar'); os.makedirs(out, exist_ok=True)
    # From above: height, class, photo, with the track.
    top = np.concatenate([np.repeat(np.clip(ras.h * 12, 0, 255).astype(np.uint8)[..., None], 3, 2), ras.cls, ras.rgb], 1)
    for i in range(3):
        r, c = ras.cell(sm[:, 0], sm[:, 1]); top[r, c + i * ras.h.shape[1]] = (255, 0, 255)
    Image.fromarray(top).save(os.path.join(out, 'above.jpg'), quality=85)
    cam = camera(clip)
    W, H = 640, 360
    shade = np.clip(ras.rgb.astype(np.float32) * np.where(ras.h[..., None] > 0.5, 0.85, 1.0), 0, 255).astype(np.uint8)
    for at in np.arange(max(t[0], cam[0, 0]), min(t[-1], cam[-1, 0]), every):
        i = np.argmin(abs(cam[:, 0] - at)); _, hy, cx, hfov = cam[i]
        hy = (hy - 0.125) / 0.75          # the phone's horizon is on its 4:3 frame; the film is its middle 16:9
        x, y, head = pose(t, sm, at)
        a = frame(os.path.join(clip, 'clip.mp4'), at, W, H)
        b = render(ras, x, y, head, hfov, hy, cx, W, H, shade)
        c = render(ras, x, y, head, hfov, hy, cx, W, H, ras.cls)
        Image.fromarray(np.concatenate([a, b, c], 1)).save(os.path.join(out, f'{at:05.1f}.jpg'), quality=85)
        print(f'{at:5.1f} s', flush=True)
