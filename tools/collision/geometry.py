"""Wall geometry of a map from the game's own prop models (read only) - analysis/reports/collision-analysis.md.

  MoProp -> .xs scene graph -> meshes the client flags as collision ('$' subtree / 'Collision', see
  prop_collision.scene) -> MESH chunk vertices + triangles (xdic.decode_mesh) -> world space (node + prop transform)
  -> near-vertical triangles (|normal z| < 0.5, height >= 0.3) projected to 2D wall segments.

Used to test movement segments (monster packets, player positions) against walls.  Ground-like (flat) collision
triangles are excluded: they are walkable surfaces (bridges, docks, 'footable'), not blocks.
"""
import json, math, os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE); sys.path.insert(0, os.path.join(HERE, '..'))
import xdic, epcrypt, prop_collision as PC

_mesh_cache = {}


def model_meshes(prop_path):
    """[(name, local Tf, collision flag, verts, tris)] of a prop model."""
    if prop_path in _mesh_cache:
        return _mesh_cache[prop_path]
    out = []
    f = os.path.join(PC.DATA, prop_path.replace('/', os.sep) + '.xs')
    sc = PC.scene(prop_path)
    if sc and os.path.exists(f):
        try:
            sub, cs = xdic.chunks(open(f, 'rb').read())
            import xml.etree.ElementTree as ET
            head = ET.fromstring(epcrypt.parse_bxml(cs[0]['data']).to_xml())
            base = int(head.attrib.get('geometryBaseXdicId', 0))
            geo = {c['id']: c for c in cs if c['type'] == 'MESH'}
            sg = ET.fromstring(epcrypt.parse_bxml(cs[1]['data']).to_xml())

            def walk(el, tf, coll):
                for ch in el:
                    t2 = tf.child(PC.node_tf(ch.attrib))
                    nm = ch.attrib.get('name', '')
                    c2 = PC.collision_flag(nm, coll)
                    if ch.tag == 'SiMesh' and 'geometryIdx' in ch.attrib:
                        g = geo.get(base + int(ch.attrib['geometryIdx']))
                        if g is not None:
                            d = epcrypt.qlz_decompress(g['data']) if g['data'][:1] == b'\x03' else g['data']
                            try:
                                v, t = xdic.decode_mesh(d)
                                out.append((nm, t2, c2, v, t))
                            except Exception:
                                pass
                    walk(ch, t2, c2)
            walk(sg, PC.Tf(), False)
        except Exception:
            pass
    _mesh_cache[prop_path] = out
    return out


def map_walls(map_id, name_filter=None):
    """[(x0, y0, x1, y1, prop, mesh name, zmin, zmax)] 2D wall segments of the map's collision meshes."""
    cat = json.load(open(PC.MAP_CATALOG, encoding='utf-8'))
    row = next(r for r in cat['maps'] if r.get('map_id_numeric') == int(map_id))
    text = open(os.path.join(PC.ROOT, row['sources']['K_map_file']), encoding='utf-8').read()
    segs = []
    for a in re.findall(r'<MoProp ([^>]*)/>', text):
        at = dict(re.findall(r'(\w+)="([^"]*)"', a))
        if name_filter and not re.search(name_filter, at['propPath']):
            continue
        ms = model_meshes(at['propPath'])
        if not ms:
            continue
        pos = PC.floats(at['pos'], 3)
        pos[2] += float(at.get('heightOffset', 0))
        s = float(at.get('scale', 1))
        ptf = PC.Tf(pos, PC.floats(at.get('orient'), 4, (1, 0, 0, 0)), (s, s, s))
        for nm, tf, coll, v, t in ms:
            if not coll:
                continue
            w = ptf.child(tf)
            wv = [w.apply(p) for p in v]
            for i, j, k in t:
                a_, b_, c_ = wv[i], wv[j], wv[k]
                ux, uy, uz = b_[0] - a_[0], b_[1] - a_[1], b_[2] - a_[2]
                vx, vy, vz = c_[0] - a_[0], c_[1] - a_[1], c_[2] - a_[2]
                nx, ny, nz = uy * vz - uz * vy, uz * vx - ux * vz, ux * vy - uy * vx
                nl = math.sqrt(nx * nx + ny * ny + nz * nz) or 1
                zs = (a_[2], b_[2], c_[2])
                if abs(nz / nl) >= 0.5 or max(zs) - min(zs) < 0.3:
                    continue
                pts = sorted((a_, b_, c_), key=lambda p: (p[0], p[1]))
                # 2D extent of a vertical triangle = segment between its two most distant projected points
                best = max(((p, q) for p in pts for q in pts), key=lambda pq: (pq[0][0] - pq[1][0]) ** 2 + (pq[0][1] - pq[1][1]) ** 2)
                (x0, y0, _), (x1, y1, _) = best
                if (x0 - x1) ** 2 + (y0 - y1) ** 2 > 1e-6:
                    segs.append((x0, y0, x1, y1, at['propPath'], nm, min(zs), max(zs)))
    return segs


def cross(ax, ay, bx, by, cx, cy, dx, dy):
    """2D segment AB intersects CD (proper or touching)."""
    def orient(px, py, qx, qy, rx, ry):
        return (qx - px) * (ry - py) - (qy - py) * (rx - px)
    d1, d2 = orient(cx, cy, dx, dy, ax, ay), orient(cx, cy, dx, dy, bx, by)
    d3, d4 = orient(ax, ay, bx, by, cx, cy), orient(ax, ay, bx, by, dx, dy)
    return (d1 > 0) != (d2 > 0) and (d3 > 0) != (d4 > 0)


class WallIndex:
    """grid index of wall segments for fast crossing tests."""
    def __init__(self, segs, cell=4.0):
        self.segs, self.cell, self.grid = segs, cell, {}
        for n, s in enumerate(segs):
            for gx in range(int(min(s[0], s[2]) // cell), int(max(s[0], s[2]) // cell) + 1):
                for gy in range(int(min(s[1], s[3]) // cell), int(max(s[1], s[3]) // cell) + 1):
                    self.grid.setdefault((gx, gy), []).append(n)

    def crossing(self, ax, ay, bx, by, z=None):
        c = self.cell
        cand = set()
        for gx in range(int(min(ax, bx) // c), int(max(ax, bx) // c) + 1):
            for gy in range(int(min(ay, by) // c), int(max(ay, by) // c) + 1):
                cand.update(self.grid.get((gx, gy), ()))
        hits = []
        for n in cand:
            s = self.segs[n]
            if z is not None and not (s[6] - 0.5 <= z + 1.0 and s[7] >= z + 0.3):
                continue
            if cross(ax, ay, bx, by, s[0], s[1], s[2], s[3]):
                hits.append(s)
        return hits
