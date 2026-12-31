"""CollisionWorld - per-map collision geometry + 2D collide-and-slide (server prototype).

Analysis: analysis/reports/collision-analysis.md 16~19장 (2026-10-03 static trace of the original client).

What the ORIGINAL CLIENT collides against (Thai GameClient.exe / K GameClient_DP.exe, CONFIRMED static):
  Physics per CzCharacterBase (0x8874f0, ctor args (MapHolder, 0.3, 1.0)); each step 0x889070 builds a contact context and
    0x6ce910 -> MapHolder 0x61c450 : MapEntity objects in the box whose collision node list is not empty and whose
                                     'collision off' byte (+0x7c) is 0 (0x725ab0) -> their PhysicsProperty/CmMesh nodes
    0x6cfca0 sweep (sphere, sub-stepped) against
      0x61b4a0 terrain heightmap triangles (1 world unit cells)
      0x61b9e0 MoPath id="block*" polylines -> vertical quads z -30..+30 (two lists: id[5]=='1' -> +0x60, else +0x5c)
               + map-border walls on the outer chunks (skipped when MapHolder+0x50214 == 3)
      0x61c230 liquid planes
      0x6d0460 the MapEntity CmMesh triangles (BvTree query 0xb54240)
  anti-stuck (0x725a50 at MapEntity registration 0x60d360): if the local player's position (MapHolder+0x50290) is inside an
    entity's collision meshes, that entity's collision is switched off (+0x7c = 1).
  Monsters (CzMonster -> CzIntel -> CzUnit -> CzObject) have NO Physics object: no horizontal collision on the client,
    only floor snapping (0x61b290 vertical ray). The server (it owns monster positions) must keep them out of walls.

This module rebuilds the blocking part in 2D for the server:
  'mesh'   near-vertical triangles of every '$'-flagged mesh of every MoProp (client rule prop_collision.collision_flag)
  'block'  the same from meshes named '$block' (invisible blockers)
  'mopath' MoPath id="block*" walls (cubic Bezier through the vertices' control points - tessellation count UNKNOWN, 8/seg)
  'border' map border (chunkCountX x 8, chunkCountY x 8 world units)
NOT modelled (UNKNOWN / out of scope): terrain slopes, liquids, z of monsters (band relative to the prop base instead),
  exact capsule size (radius 0.3 from the Physics ctor arg - LIKELY), footable/translucent meaning, the '$block' bit use.

Units: world units (map file / PuChaPosNotify x100). The server's monster packets use packet units = world x 4.
"""
import json, math, os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import prop_collision as PC
import geometry

RADIUS = 0.3            # Physics ctor argument (0xd21ea8 = 0.3) - LIKELY the character radius
STEP = 0.35             # walls lower than this above the feet are stepped over (UNKNOWN exact value)
HEIGHT = 1.8            # body top above the feet (UNKNOWN exact value)
SKIN = 0.02             # keep this far from a wall after a hit
MOPATH_Z = (-30.0, 30.0)
BEZIER_STEPS = 8
KINDS_ALL = ('mesh', 'block', 'mopath', 'border')


class Wall:
    __slots__ = ('x0', 'y0', 'x1', 'y1', 'zmin', 'zmax', 'base_z', 'kind', 'src', 'ent')

    def __init__(self, x0, y0, x1, y1, zmin, zmax, base_z, kind, src, ent):
        self.x0, self.y0, self.x1, self.y1 = x0, y0, x1, y1
        self.zmin, self.zmax, self.base_z, self.kind, self.src, self.ent = zmin, zmax, base_z, kind, src, ent

    def name(self):
        return '%s:%s' % (self.kind, self.src.split('/')[-1])

    def __repr__(self):
        return '<Wall %s (%.2f,%.2f)-(%.2f,%.2f) z %.1f..%.1f>' % (self.name(), self.x0, self.y0, self.x1, self.y1, self.zmin, self.zmax)


def _map_row(map_id):
    return PC.map_row(map_id)


def _bezier(p0, c1, p3, c0, n):
    p1 = (p0[0] + c1[0], p0[1] + c1[1])
    p2 = (p3[0] + c0[0], p3[1] + c0[1])
    out = []
    for i in range(1, n + 1):
        t = i / float(n); u = 1 - t
        out.append((u * u * u * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t * t * t * p3[0],
                    u * u * u * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t * t * t * p3[1]))
    return out


def mopath_blocks(text):
    """[(id, [(x, y)...], category)] of the map file's MoPath id="block*" (client 0x609b1a: id compared with 'block' over
    5 chars; 0x609b59: id[5] == '1' -> category 1 (list +0x60) else 0 (list +0x5c) - meaning UNKNOWN)."""
    out = []
    for m in re.finditer(r'<MoPath ([^>]*)>(.*?)</MoPath>', text, re.S):
        at = dict(re.findall(r'(\w+)="([^"]*)"', m.group(1)))
        pid = at.get('id', '')
        if pid[:5].lower() != 'block':
            continue
        off = PC.floats(at.get('pos'), 3, (0, 0, 0))
        circ = re.search(r'isCircular="1"', m.group(2)) is not None
        vs = []
        for v in re.findall(r'<Vertex ([^>]*)/>', m.group(2)):
            va = dict(re.findall(r'(\w+)="([^"]*)"', v))
            p = PC.floats(va['pos'], 3)
            vs.append(((p[0] + off[0], p[1] + off[1]), PC.floats(va.get('control0'), 2, (0, 0)), PC.floats(va.get('control1'), 2, (0, 0))))
        if len(vs) < 2:
            continue
        pairs = list(zip(vs, vs[1:])) + ([(vs[-1], vs[0])] if circ else [])
        pts = [vs[0][0]]
        for a, b in pairs:
            pts += _bezier(a[0], a[2], b[0], b[1], BEZIER_STEPS)
        out.append((pid, pts, 1 if len(pid) > 5 and pid[5] == '1' else 0))
    return out


def build_walls(map_id, kinds=KINDS_ALL):
    """[Wall] of a map from the game's own data (K map file + Prop models)."""
    row = _map_row(map_id)
    text = open(os.path.join(PC.ROOT, row['sources']['K_map_file']), encoding='utf-8').read()
    walls = []
    if 'mesh' in kinds or 'block' in kinds:
        ent = 0
        for a in re.findall(r'<MoProp ([^>]*)/>', text):
            at = dict(re.findall(r'(\w+)="([^"]*)"', a))
            ms = geometry.model_meshes(at['propPath'])
            ent += 1
            if not ms:
                continue
            pos = PC.floats(at['pos'], 3)
            pos[2] += float(at.get('heightOffset', 0))
            s = float(at.get('scale', 1))
            ptf = PC.Tf(pos, PC.floats(at.get('orient'), 4, (1, 0, 0, 0)), (s, s, s))
            for nm, tf, coll, v, t in ms:
                kind = 'block' if nm == '$block' else 'mesh'
                if not coll or kind not in kinds:
                    continue
                w = ptf.child(tf)
                wv = [w.apply(p) for p in v]
                for i, j, k in t:
                    seg = _steep_segment(wv[i], wv[j], wv[k])
                    if seg:
                        walls.append(Wall(seg[0], seg[1], seg[2], seg[3], seg[4], seg[5], pos[2], kind, at['propPath'], ent))
    if 'mopath' in kinds:
        for pid, pts, cat in mopath_blocks(text):
            for (x0, y0), (x1, y1) in zip(pts, pts[1:]):
                if (x0 - x1) ** 2 + (y0 - y1) ** 2 > 1e-8:
                    walls.append(Wall(x0, y0, x1, y1, MOPATH_Z[0], MOPATH_Z[1], 0.0, 'mopath', '%s/cat%d' % (pid, cat), -1))
    if 'border' in kinds:
        m = re.search(r'<Map [^>]*chunkCountX="(\d+)" chunkCountY="(\d+)"', text)
        if m:
            w, h = int(m.group(1)) * 8.0, int(m.group(2)) * 8.0
            for x0, y0, x1, y1 in ((0, 0, w, 0), (w, 0, w, h), (w, h, 0, h), (0, h, 0, 0)):
                walls.append(Wall(x0, y0, x1, y1, MOPATH_Z[0], MOPATH_Z[1], 0.0, 'border', 'map', -2))
    return walls


def _steep_segment(a, b, c):
    """2D segment of a near-vertical triangle (|normal z| < 0.5, height >= 0.3) - same filter as geometry.map_walls."""
    ux, uy, uz = b[0] - a[0], b[1] - a[1], b[2] - a[2]
    vx, vy, vz = c[0] - a[0], c[1] - a[1], c[2] - a[2]
    nx, ny, nz = uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx
    nl = math.sqrt(nx * nx + ny * ny + nz * nz)
    if nl == 0:
        return None
    zs = (a[2], b[2], c[2])
    if abs(nz / nl) >= 0.5 or max(zs) - min(zs) < 0.3:
        return None
    pts = (a, b, c)
    p, q = max(((p, q) for p in pts for q in pts), key=lambda pq: (pq[0][0] - pq[1][0]) ** 2 + (pq[0][1] - pq[1][1]) ** 2)
    if (p[0] - q[0]) ** 2 + (p[1] - q[1]) ** 2 <= 1e-6:
        return None
    return p[0], p[1], q[0], q[1], min(zs), max(zs)


def _clip_z(poly, z, keep_above):
    out = []
    for i in range(len(poly)):
        p, q = poly[i], poly[(i + 1) % len(poly)]
        pin, qin = (p[2] >= z, q[2] >= z) if keep_above else (p[2] <= z, q[2] <= z)
        if pin:
            out.append(p)
        if pin != qin and q[2] != p[2]:
            t = (z - p[2]) / (q[2] - p[2])
            out.append((p[0] + t * (q[0] - p[0]), p[1] + t * (q[1] - p[1]), z))
    return out


def _band_segment(a, b, c, z0, z1):
    """2D segment of the part of a near-vertical triangle inside the height band z0..z1 (None outside). Keeps holes such
    as an open door: a big triangle above the door no longer blocks the doorway (unlike _steep_segment)."""
    if _steep_segment(a, b, c) is None:
        return None
    poly = _clip_z(_clip_z([a, b, c], z0, True), z1, False)
    if len(poly) < 2:
        return None
    p, q = max(((p, q) for p in poly for q in poly), key=lambda pq: (pq[0][0] - pq[1][0]) ** 2 + (pq[0][1] - pq[1][1]) ** 2)
    if (p[0] - q[0]) ** 2 + (p[1] - q[1]) ** 2 <= 1e-6:
        return None
    return p[0], p[1], q[0], q[1], z0, z1


def model_walls(path, pos, orient=None, scale=1.0, ent=-3, kind='entity'):
    """walls of one placed model's collision ('$') meshes, cut at the body band above its base (pos z + STEP ..
    pos z + HEIGHT) - for server-placed entities (reactors: gates / bars) whose model changes with their state."""
    ms = geometry.model_meshes(path)
    if not ms:
        return []
    s = float(scale or 1.0)
    ptf = PC.Tf(list(pos[:3]), tuple(orient) if orient else (1, 0, 0, 0), (s, s, s))
    z0, z1 = pos[2] + STEP, pos[2] + HEIGHT
    out = []
    for nm, tf, coll, v, t in ms:
        if not coll:
            continue
        w = ptf.child(tf)
        wv = [w.apply(p) for p in v]
        for i, j, k in t:
            seg = _band_segment(wv[i], wv[j], wv[k], z0, z1)
            if seg:
                out.append(Wall(seg[0], seg[1], seg[2], seg[3], seg[4], seg[5], pos[2], kind, path, ent))
    return out


def _closest_on_seg(px, py, w):
    dx, dy = w.x1 - w.x0, w.y1 - w.y0
    L = dx * dx + dy * dy
    t = 0.0 if L == 0 else max(0.0, min(1.0, ((px - w.x0) * dx + (py - w.y0) * dy) / L))
    return w.x0 + dx * t, w.y0 + dy * t


def _ray_circle(px, py, dx, dy, cx, cy, r):
    """smallest t >= 0 where p + t d enters the circle (c, r), or None."""
    fx, fy = px - cx, py - cy
    a = dx * dx + dy * dy
    b = 2 * (fx * dx + fy * dy)
    c = fx * fx + fy * fy - r * r
    if a == 0:
        return None
    disc = b * b - 4 * a * c
    if disc < 0:
        return None
    s = math.sqrt(disc)
    t = (-b - s) / (2 * a)
    return t if t >= 0 else None


def sweep_circle_segment(px, py, dx, dy, r, w):
    """time of impact t in [0, 1] of a circle (radius r) moving p -> p + d against wall segment w, or None.
    Only approaching contacts count (moving away from a wall it already touches is free)."""
    best = None
    ex, ey = w.x1 - w.x0, w.y1 - w.y0
    L = math.hypot(ex, ey)
    if L > 0:
        nx, ny = -ey / L, ex / L
        side = (px - w.x0) * nx + (py - w.y0) * ny
        if side < 0:
            nx, ny, side = -nx, -ny, -side
        vn = dx * nx + dy * ny
        if vn < 0:                                   # moving towards the line
            t = (r - side) / vn if side > r else 0.0
            if t <= 1.0:
                hx, hy = px + dx * t - nx * r, py + dy * t - ny * r
                u = ((hx - w.x0) * ex + (hy - w.y0) * ey) / (L * L)
                if 0.0 <= u <= 1.0:
                    best = t
    for cx, cy in ((w.x0, w.y0), (w.x1, w.y1)):     # end caps
        fx, fy = px - cx, py - cy
        if fx * dx + fy * dy >= 0:                   # not approaching this end
            continue
        if fx * fx + fy * fy <= r * r:
            t = 0.0
        else:
            t = _ray_circle(px, py, dx, dy, cx, cy, r)
        if t is not None and t <= 1.0 and (best is None or t < best):
            best = t
    return best


class MoveResult:
    __slots__ = ('x', 'y', 'blocked', 'slid', 'hits', 'path')

    def __init__(self, x, y, hits, path):
        self.x, self.y, self.hits, self.path = x, y, hits, path
        self.blocked = bool(hits)
        self.slid = len(path) > 2

    def __repr__(self):
        return '<Move (%.2f,%.2f) blocked=%s slid=%s hits=%s>' % (self.x, self.y, self.blocked, self.slid, [h.name() for h in self.hits][:3])


class CollisionWorld:
    """walls of one map + grid index + queries. All coordinates in world units."""

    def __init__(self, map_id, walls=None, kinds=KINDS_ALL, cell=4.0):
        self.map_id = int(map_id)
        self.kinds = tuple(kinds)
        self.walls = walls if walls is not None else build_walls(map_id, kinds)
        self.cell, self.grid = cell, {}
        self.dyn = {}                      # key -> [Wall]: server-placed entities (reactor gates), changed at run time
        for n, w in enumerate(self.walls):
            for gx in range(int(min(w.x0, w.x1) // cell), int(max(w.x0, w.x1) // cell) + 1):
                for gy in range(int(min(w.y0, w.y1) // cell), int(max(w.y0, w.y1) // cell) + 1):
                    self.grid.setdefault((gx, gy), []).append(n)

    def set_dynamic(self, key, walls):
        if walls:
            self.dyn[key] = list(walls)
        else:
            self.dyn.pop(key, None)

    def clear_dynamic(self):
        self.dyn.clear()

    def dynamic_crossing(self, x0, y0, x1, y1):
        """dynamic walls (closed gates) the straight segment crosses - sight test."""
        return [w for ws in self.dyn.values() for w in ws if geometry.cross(x0, y0, x1, y1, w.x0, w.y0, w.x1, w.y1)]

    def stats(self):
        c = {}
        for w in self.walls:
            c[w.kind] = c.get(w.kind, 0) + 1
        return c

    def _near(self, x0, y0, x1, y1, pad):
        c = self.cell
        out = set()
        for gx in range(int((min(x0, x1) - pad) // c), int((max(x0, x1) + pad) // c) + 1):
            for gy in range(int((min(y0, y1) - pad) // c), int((max(y0, y1) + pad) // c) + 1):
                out.update(self.grid.get((gx, gy), ()))
        near = [self.walls[n] for n in out]
        if self.dyn:
            lo_x, hi_x, lo_y, hi_y = min(x0, x1) - pad, max(x0, x1) + pad, min(y0, y1) - pad, max(y0, y1) + pad
            for ws in self.dyn.values():
                near += [w for w in ws if max(w.x0, w.x1) >= lo_x and min(w.x0, w.x1) <= hi_x
                         and max(w.y0, w.y1) >= lo_y and min(w.y0, w.y1) <= hi_y]
        return near

    @staticmethod
    def _in_band(w, z):
        """the wall overlaps the body [feet + STEP, feet + HEIGHT]; z None (monsters: no z on the server) -> feet = the
        prop's base z (its MoProp pos z + heightOffset)."""
        if w.kind in ('mopath', 'border'):
            return True
        feet = w.base_z if z is None else z
        return w.zmax >= feet + STEP and w.zmin <= feet + HEIGHT

    def overlapping(self, x, y, z=None, r=RADIUS):
        """walls touching the circle (x, y, r) in the body band."""
        out = []
        for w in self._near(x, y, x, y, r):
            if self._in_band(w, z):
                cx, cy = _closest_on_seg(x, y, w)
                if (cx - x) ** 2 + (cy - y) ** 2 < r * r:
                    out.append(w)
        return out

    def stuck_entities(self, x, y, z=None, r=RADIUS):
        """prop instances whose walls overlap the circle at (x, y): ignored for a move that starts there (client
        anti-stuck 0x725a50 switches such an entity's collision off). MoPath / border walls never switch off."""
        return set(w.ent for w in self.overlapping(x, y, z, r) if w.ent >= 0)

    def crossing(self, x0, y0, x1, y1, z=None):
        """walls the straight segment crosses (diagnostics; no radius)."""
        out = []
        for w in self._near(x0, y0, x1, y1, 0.0):
            if self._in_band(w, z) and geometry.cross(x0, y0, x1, y1, w.x0, w.y0, w.x1, w.y1):
                out.append(w)
        return out

    def first_hit(self, px, py, dx, dy, z=None, r=RADIUS, ignore=()):
        best_t, best_w = None, None
        for w in self._near(px, py, px + dx, py + dy, r):
            if (w.ent in ignore) or not self._in_band(w, z):
                continue
            t = sweep_circle_segment(px, py, dx, dy, r, w)
            if t is not None and (best_t is None or t < best_t):
                best_t, best_w = t, w
        return best_t, best_w

    def move(self, x0, y0, x1, y1, z=None, r=RADIUS, slide=True, max_iter=4):
        """collide-and-slide: circle (r) from (x0, y0) towards (x1, y1). Returns MoveResult (end position, walls hit,
        path polyline). Without a hit the end is exactly (x1, y1)."""
        ignore = self.stuck_entities(x0, y0, z, r)
        px, py = x0, y0
        dx, dy = x1 - x0, y1 - y0
        hits, path = [], [(x0, y0)]
        for _ in range(max_iter):
            if dx * dx + dy * dy < 1e-10:
                break
            t, w = self.first_hit(px, py, dx, dy, z, r, ignore)
            if w is None:
                px, py = px + dx, py + dy
                path.append((px, py))
                break
            hits.append(w)
            ln = math.hypot(dx, dy)
            back = min(t, SKIN / ln) if ln > 0 else 0.0
            px, py = px + dx * (t - back), py + dy * (t - back)
            path.append((px, py))
            if not slide:
                break
            # contact normal: from the closest point of the wall to the circle centre
            cx, cy = _closest_on_seg(px, py, w)
            nx, ny = px - cx, py - cy
            nl = math.hypot(nx, ny)
            if nl < 1e-9:
                ex, ey = w.x1 - w.x0, w.y1 - w.y0
                el = math.hypot(ex, ey) or 1.0
                nx, ny = -ey / el, ex / el
            else:
                nx, ny = nx / nl, ny / nl
            rx, ry = dx * (1 - t + back), dy * (1 - t + back)        # remaining motion
            vn = rx * nx + ry * ny
            dx, dy = rx - vn * nx, ry - vn * ny                       # slide along the wall
        else:
            pass
        if len(path) == 1:
            path.append((px, py))
        return MoveResult(px, py, hits, path)


_cache = {}


def world(map_id, kinds=KINDS_ALL):
    key = (int(map_id), tuple(kinds))
    if key not in _cache:
        _cache[key] = CollisionWorld(map_id, kinds=kinds)
    return _cache[key]


if __name__ == '__main__':
    import argparse, time
    ap = argparse.ArgumentParser(description='collision world of a map; optional move query (world units)')
    ap.add_argument('map', type=int)
    ap.add_argument('--move', nargs=4, type=float, metavar=('X0', 'Y0', 'X1', 'Y1'))
    ap.add_argument('--z', type=float)
    a = ap.parse_args()
    t = time.time()
    cw = CollisionWorld(a.map)
    print('map %d: %s walls in %.2f s' % (a.map, cw.stats(), time.time() - t))
    if a.move:
        print(cw.move(*a.move, z=a.z))
