# The recorded 3D road of a clip (road.jsonl) dressed from France's laser survey (IGN LiDAR HD): every tree at its
# measured height and crown (needle trees as cones), utility poles, hedges and garden walls at their height, and the
# map's buildings at their measured height. Each recorded frame is first laid on the survey: its map buildings are
# moved and turned until they sit on the survey's buildings, so what is added stands where the drawn map has it.
# Usage: lidar_scene.py <clip-dir> [month 1-12: the season to dress for; default the clip's]   (.venv-train)
# Writes <clip>/lidar/road.lidar.jsonl (for roadreplay --rec), objects.csv and register.csv (how each frame sat).
import sys, os, math, json, datetime
import numpy as np
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from lidar import Rasters, track, FAR, RES

VEG = np.array([70, 150, 60]); LOW = np.array([90, 110, 40]); BUILT = np.array([180, 20, 20])
def near(cls, col): return np.abs(cls.astype(int) - col).sum(-1) < 30

def label(mask):
    """Connected parts of [mask] (8-neighbours): an int grid, 0 outside."""
    lab = np.zeros(mask.shape, np.int32); n = 0
    H, W = mask.shape
    for i, j in zip(*np.nonzero(mask)):
        if lab[i, j]: continue
        n += 1; lab[i, j] = n; q = [(i, j)]
        while q:
            a, b = q.pop()
            for x in (a - 1, a, a + 1):
                for y in (b - 1, b, b + 1):
                    if 0 <= x < H and 0 <= y < W and mask[x, y] and not lab[x, y]: lab[x, y] = n; q.append((x, y))
    return lab, n

class Scene:
    def __init__(self, clip):
        self.t, sm, lat = track(clip)
        pad = (FAR + 20) / math.cos(math.radians(lat))
        self.ras = ras = Rasters(sm[:, 0].min() - pad, sm[:, 1].min() - pad, sm[:, 0].max() + pad, sm[:, 1].max() + pad, lat)
        k = ras.k
        # Local metres: east from the grid's left edge, north from its top (negative down the grid).
        self.gps = np.stack([(sm[:, 0] - ras.x0) / k, (sm[:, 1] - ras.y1) / k], 1)
        self.h = ras.h; self.veg = near(ras.cls, VEG) | near(ras.cls, LOW); self.built = near(ras.cls, BUILT)
        self.lat = lat

    def cell(self, e, n):
        H, W = self.h.shape
        return np.clip((-n / RES).astype(int), 0, H - 1), np.clip((e / RES).astype(int), 0, W - 1)

    def en(self, r, c): return (c + 0.5) * RES, -(r + 0.5) * RES

    def near_track(self, m):
        H, W = self.h.shape
        close = np.zeros((H, W), bool); cells = int(m / RES)
        r, c = self.cell(self.gps[:, 0], self.gps[:, 1])
        for a, b in zip(r, c): close[max(a - cells, 0):a + cells, max(b - cells, 0):b + cells] = True
        return close

    def objects(self, within=60):
        """Trees, needle trees, poles, hedges, walls and shrubs: (kind, east, north, turn, len, height)."""
        h, veg, built = self.h, self.veg, self.built
        close = self.near_track(within)
        out = []
        # Poles: tall and thin. A tree's crown covers tens of cells; a pole hits one or a few, its cells mostly read as
        # ground in the class map (too few of its points to outvote the ground beneath).
        tall, n = label(close & (h > 3))
        used = np.zeros(h.shape, bool)
        for i in range(1, n + 1):
            rr, cc = np.nonzero(tall == i)
            if len(rr) > 6: continue
            top = h[rr, cc].max()
            leafy = veg[rr, cc].mean() > 0.5
            if (not leafy and not built[rr, cc].mean() > 0.5) or (top >= 5 and len(rr) <= 3):
                j = np.argmax(h[rr, cc]); e, nn = self.en(rr[j], cc[j])
                out.append(('pole', e, nn, 0.0, 0.0, max(float(top), 7.0)))
                used[rr, cc] = True
        # Hedges and walls: in 3 m squares, cells of a low band running one way. Squares of tall hedge too: a row of
        # leylandii is a hedge, not a row of trees, when it is under 3 m across.
        b = int(3 / RES)
        green = close & veg & (h > 0.6) & ~used
        wall = close & built & (h > 0.6) & (h < 3.5)
        hedged = np.zeros(h.shape, bool)
        H, W = h.shape
        for kind, mask, cap in (('hedge', green, 4.5), ('wall', wall, 3.5)):
            for r0 in range(0, H - b, b):
                for c0 in range(0, W - b, b):
                    rr, cc = np.nonzero(mask[r0:r0 + b, c0:c0 + b])
                    if len(rr) < b: continue
                    hs = h[r0 + rr, c0 + cc]
                    if kind == 'hedge' and np.percentile(hs, 90) > cap: continue
                    e, nn = cc * RES, -rr * RES
                    w, v = np.linalg.eigh(np.cov(np.stack([e, nn])))
                    # Long one way, thin the other: under 2.8 m across (four standard deviations).
                    if w[1] < 2.5 * max(w[0], 0.01) or 4 * math.sqrt(max(w[0], 0)) > 2.8: continue
                    run = math.degrees(math.atan2(v[0, 1], v[1, 1]))
                    proj = e * v[0, 1] + nn * v[1, 1]
                    length = float(proj.max() - proj.min() + RES)
                    ce, cn = self.en(r0 + rr.mean(), c0 + cc.mean())
                    out.append((kind, ce, cn, run - 90, length, float(np.percentile(hs, 90))))
                    if kind == 'hedge': hedged[r0 + rr, c0 + cc] = True
        # Trees: the tops of what is leafy and over 3 m, not already a hedge; each crown the cells nearest its top.
        crown = close & veg & (h > 2.5) & ~hedged & ~used
        from numpy.lib.stride_tricks import sliding_window_view
        win = 7
        hm = sliding_window_view(np.pad(np.where(crown, h, 0), win // 2), (win, win)).max((-1, -2))
        tops = np.argwhere(crown & (h >= hm) & (h > 3.5))
        tops = tops[np.argsort(-h[tops[:, 0], tops[:, 1]])]
        kept = []
        for r, c in tops:
            th = h[r, c]
            if all((r - a) ** 2 + (c - b2) ** 2 > (max(2.0, 0.22 * th) / RES) ** 2 for a, b2 in kept): kept.append((r, c))
        if kept:
            kt = np.array(kept)
            cr, cc = np.nonzero(crown)
            d2 = (cr[:, None] - kt[None, :, 0]) ** 2 + (cc[:, None] - kt[None, :, 1]) ** 2
            own = d2.argmin(1); dist = np.sqrt(d2[np.arange(len(own)), own]) * RES
            for i, (r, c) in enumerate(kt):
                th = float(h[r, c])
                mine = (own == i) & (dist < 0.6 * th)
                area = mine.sum() * RES * RES
                e, nn = self.en(r, c)
                # A "crown" of a few cells, 5 m up or more, is a pole wearing ivy or a lamp: no tree is that thin.
                if area < 2.6 and th >= 5:
                    out.append(('pole', e, nn, 0.0, 0.0, max(th, 7.0))); continue
                rad = max(math.sqrt(area / math.pi), 1.0)
                # Needle trees stand slim: a crown under a fifth of the height across its half.
                kind = 'conifer' if th > 6 and rad / th < 0.2 else 'tree'
                out.append((kind, e, nn, 0.0, 2 * rad, th))
        # A hedge or wall one height along its run, and its stretches overlapping: the median of its neighbours within 5 m.
        for kind in ('hedge', 'wall'):
            idx = [i for i, o in enumerate(out) if o[0] == kind]
            if not idx: continue
            P = np.array([(out[i][1], out[i][2]) for i in idx]); Hs = np.array([out[i][5] for i in idx])
            d = np.hypot(P[:, None, 0] - P[None, :, 0], P[:, None, 1] - P[None, :, 1])
            for j, i in enumerate(idx):
                o = out[i]
                out[i] = (o[0], o[1], o[2], o[3], o[4] + 0.6, float(np.median(Hs[d[j] < 5])))
        # Low leafy blobs left: shrubs.
        low, n = label(close & veg & (h > 1.0) & (h <= 2.5) & ~hedged & ~used)
        for i in range(1, n + 1):
            rr, cc = np.nonzero(low == i)
            if 6 <= len(rr) <= 40:
                e, nn = self.en(rr.mean(), cc.mean()); out.append(('shrub', e, nn, 0.0, 0.0, 0.0))
        return out

    def gps_pose(self, s):
        """The car's place (local metres) and heading at [s] seconds, from the GPS track."""
        t, g = self.t, self.gps
        e = np.interp(s, t, g[:, 0]); n = np.interp(s, t, g[:, 1])
        for span in (1, 2, 4, 8):
            de = np.interp(s + span, t, g[:, 0]) - np.interp(s - span, t, g[:, 0])
            dn = np.interp(s + span, t, g[:, 1]) - np.interp(s - span, t, g[:, 1])
            if math.hypot(de, dn) > 3: break
        return e, n, math.atan2(de, dn)

def to_geo(x, z, e0, n0, th):
    return e0 + z * math.sin(th) + x * math.cos(th), n0 + z * math.cos(th) - x * math.sin(th)

def to_frame(e, n, e0, n0, th):
    de, dn = e - e0, n - n0
    return de * math.cos(th) - dn * math.sin(th), de * math.sin(th) + dn * math.cos(th)

def inside(px, pz, ring):
    """Points (arrays) inside polygon ring [x, z, x, z, ...]."""
    xs, zs = ring[0::2], ring[1::2]; m = len(xs); res = np.zeros(px.shape, bool)
    for i in range(m):
        x1, z1, x2, z2 = xs[i], zs[i], xs[(i + 1) % m], zs[(i + 1) % m]
        cross = ((z1 > pz) != (z2 > pz)) & (px < (x2 - x1) * (pz - z1) / ((z2 - z1) or 1e-9) + x1)
        res ^= cross
    return res

def samples(buildings, reach=90):
    """Points inside the frame's buildings within [reach] m, a metre apart: what registration lays on the survey."""
    pts = []
    for b in buildings:
        r = b['ring']; xs, zs = r[0::2], r[1::2]
        if min(math.hypot(x, z) for x, z in zip(xs, zs)) > reach: continue
        gx, gz = np.meshgrid(np.arange(min(xs), max(xs), 1.0), np.arange(min(zs), max(zs), 1.0))
        gx, gz = gx.ravel(), gz.ravel(); m = inside(gx, gz, r)
        pts += list(zip(gx[m], gz[m]))
    return np.array(pts) if pts else np.zeros((0, 2))

def road_samples(a):
    """Points on the frame's own road, a metre or two apart within its width: what must be open ground in the survey."""
    path = a.get('path', []); hw = a.get('halfWidth') or 3.0
    pts = []
    for i in range(len(path) // 2 - 1):
        x0, z0, x1, z1 = path[i * 2:i * 2 + 4]
        L = math.hypot(x1 - x0, z1 - z0)
        if L < 0.1: continue
        nx, nz = (z1 - z0) / L, -(x1 - x0) / L
        for t in np.arange(0, L, 2.0):
            if math.hypot(x0 + (x1 - x0) * t / L, z0 + (z1 - z0) * t / L) > 80: continue
            for off in np.arange(-hw + 0.75, hw - 0.7, 1.0):
                pts.append((x0 + (x1 - x0) * t / L + nx * off, z0 + (z1 - z0) * t / L + nz * off))
    return np.array(pts) if pts else np.zeros((0, 2))

def register(sc, bpts, rpts, e0, n0, th0, ge0, gn0, gth0):
    """The frame's origin and heading that lay its buildings on the survey's buildings and its road on open ground,
    best, near ([e0], [n0], [th0]): coarse, then fine. Moving off it costs a little, so a frame that tells little stays put."""
    occ = ((sc.h > 2.2) & sc.built).astype(np.float32)
    free = (sc.h < 0.4).astype(np.float32)
    wb = 0.5 if len(bpts) >= 60 else 0.0
    wr = (1 - wb) if len(rpts) >= 20 else 0.0
    if wb + wr == 0: return None
    wb, wr = wb / (wb + wr), wr / (wb + wr)
    def lay(pts, grid, ths, es, ns):
        out = []
        for th in ths:
            c, s_ = math.cos(th), math.sin(th)
            ge = pts[:, 1] * s_ + pts[:, 0] * c; gn = pts[:, 1] * c - pts[:, 0] * s_
            out.append(np.stack([grid[sc.cell(ge + e, gn + ns[:, None])].mean(1) for e in es]))   # (es, ns)
        return np.stack(out)                                                                    # (ths, es, ns)
    def search(es, ns, ths):
        v = np.zeros((len(ths), len(es), len(ns)))
        if wb: v += wb * lay(bpts, occ, ths, es, ns)
        if wr: v += wr * lay(rpts, free, ths, es, ns)
        # Cost from the GPS's own pose, not the last frame's: open ground scores alike everywhere, and a frame that
        # tells nothing must not let the correction walk away. Past 12 m or 10 degrees off it, not considered.
        sh = np.hypot((es - ge0)[None, :, None], (ns - gn0)[None, None, :]); tu = np.abs(np.degrees(ths - gth0))[:, None, None]
        cost = 0.006 * sh + 0.01 * tu + 10.0 * ((sh > 12) | (tu > 10))
        i, j, k = np.unravel_index(np.argmax(v - cost), v.shape)
        return float(v[i, j, k]), float(es[j]), float(ns[k]), float(ths[i])
    q, e, n, th = search(np.arange(-8, 8.1, 1) + e0, np.arange(-8, 8.1, 1) + n0, np.radians(np.arange(-6, 6.1, 1.5)) + th0)
    q, e, n, th = search(np.arange(-1, 1.1, 0.25) + e, np.arange(-1, 1.1, 0.25) + n, np.radians(np.arange(-1.5, 1.6, 0.5)) + th)
    return q, e, n, th

def smooth(v, k=7):
    p = k // 2; v = np.pad(v, p, mode='edge')
    return np.array([np.median(v[i:i + k]) for i in range(len(v) - 2 * p)])

if __name__ == '__main__':
    clip = sys.argv[1]
    meta = json.load(open(os.path.join(clip, 'clip.json')))
    month = int(sys.argv[2]) if len(sys.argv) > 2 else datetime.datetime.fromtimestamp(meta['at'] / 1000).month
    sc = Scene(clip)
    objs = sc.objects()
    out = os.path.join(clip, 'lidar'); os.makedirs(out, exist_ok=True)
    with open(os.path.join(out, 'objects.csv'), 'w') as f:
        f.write('kind,east,north,turn,len,height\n')
        for o in objs: f.write(','.join(str(round(v, 2)) if isinstance(v, float) else v for v in o) + '\n')
    kinds = {}
    for o in objs: kinds[o[0]] = kinds.get(o[0], 0) + 1
    print('objects', kinds)
    lines = [json.loads(l) for l in open(os.path.join(clip, 'road.jsonl'))]
    # Each frame laid on the survey; where too little of its map is building, the correction of its neighbours.
    reg = []
    de = dn = dth = 0.0        # the last frame's correction: the next starts from it
    for d in lines:
        a = d['sketch']['picture'].get('around') or {}
        e0, n0, th0 = sc.gps_pose(d['offsetMs'] / 1000)
        bpts = samples(a.get('buildings', [])); rpts = road_samples(a)
        got = register(sc, bpts, rpts, e0 + de, n0 + dn, th0 + dth, e0, n0, th0) if not a.get('offRoad') else None
        if got:
            q, e, n, th = got
            de, dn, dth = e - e0, n - n0, th - th0
            reg.append((d['offsetMs'], q, len(bpts) + len(rpts), de, dn, dth, e0, n0, th0))
        else: reg.append((d['offsetMs'], -1, 0, np.nan, np.nan, np.nan, e0, n0, th0))
    R = np.array(reg, float)
    good = R[:, 1] > 0.6
    for col in (3, 4, 5):
        v = R[:, col].copy()
        v[~good] = np.interp(np.nonzero(~good)[0], np.nonzero(good)[0], v[good]) if good.any() else 0
        R[:, col] = smooth(v)
    np.savetxt(os.path.join(out, 'register.csv'), R, delimiter=',', fmt='%.3f',
               header='ms,score,points,de,dn,dth,gps_e,gps_n,gps_th', comments='')
    print(f'registered {good.sum()} of {len(R)} frames (score over 0.6); median score {np.median(R[good, 1]) if good.any() else 0:.2f}; '
          f'median shift {np.nanmedian(np.hypot(R[:, 3], R[:, 4])):.1f} m, turn {np.degrees(np.nanmedian(np.abs(R[:, 5]))):.1f} deg')
    O = np.array([(o[1], o[2]) for o in objs])
    with open(os.path.join(out, 'road.lidar.jsonl'), 'w') as f:
        for d, r in zip(lines, R):
            pic = d['sketch']['picture']; a = pic.get('around')
            if a is None: f.write(json.dumps(d) + '\n'); continue
            e0, n0, th = r[6] + r[3], r[7] + r[4], r[8] + r[5]
            # The map's buildings at their measured height: the tall end of their roofs' cells.
            for b in a.get('buildings', []):
                ring = b['ring']; xs, zs = ring[0::2], ring[1::2]
                if min(math.hypot(x, z) for x, z in zip(xs, zs)) > 150: continue
                gx, gz = np.meshgrid(np.arange(min(xs), max(xs), RES), np.arange(min(zs), max(zs), RES))
                gx, gz = gx.ravel(), gz.ravel(); m = inside(gx, gz, ring)
                if m.sum() < 4: continue
                ge, gn = to_geo(gx[m], gz[m], e0, n0, th)
                rr, cc = sc.cell(ge, gn); hs = sc.h[rr, cc][sc.built[rr, cc] & (sc.h[rr, cc] > 2)]
                if len(hs) >= max(4, 0.3 * m.sum()): b['height'] = round(float(np.percentile(hs, 85)), 1)
            # Its props: the survey's about the frame, nearest first; the lamps and benches it had kept.
            x, z = to_frame(O[:, 0], O[:, 1], e0, n0, th)
            keep = (z > -10) & (z < 140) & (np.abs(x) < 60)
            props = [p for p in a.get('props', []) if p['kind'] not in ('tree', 'shrub', 'hedge')]
            for i in np.nonzero(keep)[0][np.argsort(np.hypot(x, z)[keep])][:260]:
                kd, _, _, turn, ln, ht = objs[i]
                seed = (int(O[i, 0] * 37) ^ int(O[i, 1] * 101)) & 0x7FFFFFFF
                props.append({'kind': kd, 'x': round(float(x[i]), 2), 'z': round(float(z[i]), 2),
                              'turn': round(turn - math.degrees(th), 1), 'seed': seed, 'len': round(ln, 2), 'height': round(ht, 2)})
            a['props'] = props; a['month'] = month
            f.write(json.dumps(d) + '\n')
    print('month', month, '->', os.path.join(out, 'road.lidar.jsonl'))
