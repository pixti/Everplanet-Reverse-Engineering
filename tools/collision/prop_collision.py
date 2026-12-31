"""Per-map collision footprints from the game's own data (read only) - analysis/reports/collision-analysis.md.

  map file MoProp (pos, orient w x y z, scale, heightOffset, propPath)
    -> Prop model <propPath>.xs (XDIC SCENE001, tools/collision/xdic.py)
       chunk 1 <Scene><User shadow footable translucent/>   chunk 2 <SiNode> scene graph
    -> every SiMesh named '$block' (an untextured mesh: the client builds a collision mesh for '$' nodes,
       0xb63aa0 -> 0xb66200 Thai / 0xb626b0 -> 0xb64e10 K; '$block' is compared by name at 0xb62c8d)
    -> its local boundingBox m(..) M(..) transformed by the node hierarchy (translate / rotate quaternion
       w x y z / scale) and the MoProp placement -> world AABB (x, y, z ranges)

The AABB is the bounding box of the '$block' mesh, not the mesh itself (MESH chunks are not decoded) - LIKELY
a close fit for box-shaped blocks, larger for rotated ones.

usage: python tools/collision/prop_collision.py <map id> [--out analysis/collision/<map>.json]
"""
import argparse, json, math, os, re, sys
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
import xdic

DATA = os.path.join(ROOT, 'extracted', 'official')
MAP_CATALOG = os.path.join(ROOT, 'analysis', 'catalog', 'map-catalog.json')
_scene_cache = {}


def qrot(q, v):
    w, x, y, z = q
    vx, vy, vz = v
    # v' = q v q*
    tx = 2 * (y * vz - z * vy); ty = 2 * (z * vx - x * vz); tz = 2 * (x * vy - y * vx)
    return (vx + w * tx + (y * tz - z * ty), vy + w * ty + (z * tx - x * tz), vz + w * tz + (x * ty - y * tx))


def floats(s, n=None, default=None):
    if s is None:
        return default
    v = [float(x) for x in s.replace('m(', '').replace('M(', '').replace(')', '').split()]
    return v if n is None else v[:n]


class Tf:
    """affine transform as (translate, rotate quat, uniform-ish scale vector) composed parent * child."""
    def __init__(self, t=(0, 0, 0), q=(1, 0, 0, 0), s=(1, 1, 1)):
        self.t, self.q, self.s = tuple(t), tuple(q), tuple(s)

    def apply(self, p):
        p = (p[0] * self.s[0], p[1] * self.s[1], p[2] * self.s[2])
        p = qrot(self.q, p)
        return (p[0] + self.t[0], p[1] + self.t[1], p[2] + self.t[2])

    def child(self, c):
        # self * c : p -> self(c(p)); scale composition assumes uniform parent scale (props: uniform)
        t = self.apply(c.t)
        w1, x1, y1, z1 = self.q; w2, x2, y2, z2 = c.q
        q = (w1 * w2 - x1 * x2 - y1 * y2 - z1 * z2, w1 * x2 + x1 * w2 + y1 * z2 - z1 * y2,
             w1 * y2 - x1 * z2 + y1 * w2 + z1 * x2, w1 * z2 + x1 * y2 - y1 * x2 + z1 * w2)
        s = (self.s[0] * c.s[0], self.s[1] * c.s[1], self.s[2] * c.s[2])
        return Tf(t, q, s)


def node_tf(attrs):
    return Tf(floats(attrs.get('translate'), 3, (0, 0, 0)), floats(attrs.get('rotate'), 4, (1, 0, 0, 0)),
              floats(attrs.get('scale'), 3, (1, 1, 1)))


def collision_flag(name, parent_flag):
    """client rule (Thai 0xb62be0 / K 0xb617f0, re-read 2026-10-03): a node WITH a name gets flag = name starts with
    '$' (a named non-'$' child of a '$' node is NOT collision); a node without a name inherits the parent's flag.
    ('Collision' / 'CollisionOff' are compared with another node string (0xb3fd10), not the name - absent in the data.)
    Every SiMesh with the flag gets a PhysicsProperty + CmMesh (0xb63aa0 -> 0xb66200), '$block' sets bit 2."""
    return name.startswith('$') if name else parent_flag


def scene(prop_path):
    """(User attrs, [(mesh name, local Tf, bbox min, bbox max)]) of a prop model, or None."""
    if prop_path in _scene_cache:
        return _scene_cache[prop_path]
    f = os.path.join(DATA, prop_path.replace('/', os.sep) + '.xs')
    res = None
    if os.path.exists(f):
        try:
            sub, cs, xs = xdic.xml_chunks(f)
            import xml.etree.ElementTree as ET
            head = ET.fromstring(xs[0][1])
            user = dict((head.find('User').attrib if head.find('User') is not None else {}))
            sg = ET.fromstring(xs[1][1])
            meshes = []

            def walk(el, tf, coll):
                for ch in el:
                    t2 = tf.child(node_tf(ch.attrib))
                    nm = ch.attrib.get('name', '')
                    c2 = collision_flag(nm, coll)
                    if ch.tag == 'SiMesh':
                        bb = ch.attrib.get('boundingBox', '')
                        m = re.match(r'm\(([^)]*)\) M\(([^)]*)\)', bb)
                        if m:
                            meshes.append((nm, t2, floats(m.group(1)), floats(m.group(2)), c2))
                    walk(ch, t2, c2)
            walk(sg, Tf(), False)
            res = (user, meshes)
        except Exception as e:
            res = ({'error': str(e)}, [])
    _scene_cache[prop_path] = res
    return res


def corners(mn, mx):
    return [(x, y, z) for x in (mn[0], mx[0]) for y in (mn[1], mx[1]) for z in (mn[2], mx[2])]


def map_row(map_id):
    """map catalog row of a numeric map id; dungeon instance ids (0x400000 | N << 10 | layer << 3 | variant, no numeric
    id in the catalog) are found by their key 'i<N>:L<layer>V<variant>' (before 2026-10-06: StopIteration -> no server
    collision in any dungeon)."""
    m = int(map_id)
    cat = json.load(open(MAP_CATALOG, encoding='utf-8'))
    for r in cat['maps']:
        if r.get('map_id_numeric') == m:
            return r
    if m & 0x400000:
        key = 'i%d:L%dV%d' % ((m >> 10) & 0xfff, (m >> 3) & 0x7f, m & 7)
        for r in cat['maps']:
            if r.get('key') == key:
                return r
    raise KeyError('map %d (0x%X) not in the map catalog' % (m, m))


def map_blocks(map_id, all_collision=False):
    """'$block' footprints; all_collision=True adds every other mesh the client flags as collision ('$' subtree)."""
    row = map_row(map_id)
    path = os.path.join(ROOT, row['sources']['K_map_file'])
    text = open(path, encoding='utf-8').read()
    out, stats = [], dict(props=0, with_model=0, with_block=0, blocks=0, collision_meshes=0, missing_model=0)
    for a in re.findall(r'<MoProp ([^>]*)/>', text):
        at = dict(re.findall(r'(\w+)="([^"]*)"', a))
        stats['props'] += 1
        sc = scene(at['propPath'])
        if sc is None:
            stats['missing_model'] += 1
            continue
        stats['with_model'] += 1
        user, meshes = sc
        pos = floats(at['pos'], 3)
        pos[2] += float(at.get('heightOffset', 0))
        s = float(at.get('scale', 1))
        ptf = Tf(pos, floats(at.get('orient'), 4, (1, 0, 0, 0)), (s, s, s))
        blocks = [m for m in meshes if m[0] == '$block']
        if blocks:
            stats['with_block'] += 1
        for name, tf, mn, mx, c in meshes:
            if name != '$block' and not (all_collision and c):
                continue
            w = ptf.child(tf)
            pts = [w.apply(cc) for cc in corners(mn, mx)]
            out.append(dict(prop=at['propPath'], prop_pos=pos[:3], user=user, kind='$block' if name == '$block' else '$mesh',
                            mesh=name, aabb=[[round(min(p[i] for p in pts), 3) for i in range(3)],
                                             [round(max(p[i] for p in pts), 3) for i in range(3)]]))
            stats['blocks' if name == '$block' else 'collision_meshes'] += 1
    return dict(map=int(map_id), map_file=row['sources']['K_map_file'], stats=stats, blocks=out)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('map', type=int)
    ap.add_argument('--out')
    a = ap.parse_args()
    d = map_blocks(a.map)
    out = a.out or os.path.join(ROOT, 'analysis', 'collision', '%d.json' % a.map)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    json.dump(d, open(out, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print(d['map'], d['map_file'], d['stats'], '->', os.path.relpath(out, ROOT))


if __name__ == '__main__':
    main()
