"""Real-server player tracks vs the collision world (read only) - analysis/reports/collision-analysis.md 18장.

For every captured session (analysis/net/*/events.jsonl) the player's own C2S PuChaPosNotify positions (x, y, z = u16 at
+17/+19/+21 of the body incl. the 4-byte hash: x/100, y/100, (z-0x8000)/100) are grouped by the current map (S2C
PdChaMoveZone u16 map id at +8). Consecutive points of the same map (< MAX_GAP s apart, < MAX_STEP world units) form
segments; each segment is tested against the CollisionWorld walls (no radius, body band from the reported z).

The question it answers: which wall KINDS (and which prop models) the real client let the player cross. A kind the
player crossed often while walking normally is NOT a horizontal blocker in the original client.

usage: python tools/collision/track_check.py [--maps 257,258,...] [--json out.json]
"""
import argparse, collections, glob, json, os, struct, sys
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
import world as W

MAX_GAP, MAX_STEP = 3.0, 12.0
VEG = ('Grass', 'Weed', 'Flower', 'Mush', 'plant', 'Plant', 'Bush', 'Tree', 'Leaf', 'Reed', 'Fern', 'Ivy')


def tracks(sessions=None):
    """{(set, session): [(map, t, x, y, z)]}"""
    out = {}
    for ev in sorted(glob.glob(os.path.join(ROOT, 'analysis', 'net', '*', 'events.jsonl'))):
        sess = os.path.basename(os.path.dirname(ev))
        if sessions and sess not in sessions:
            continue
        cur, pts = None, []
        for line in open(ev, encoding='utf-8'):
            try:
                e = json.loads(line)
            except ValueError:
                continue
            if e.get('ev') != 'pkt' or not e.get('hex'):
                continue
            b = bytes.fromhex(e['hex'])
            if e.get('dir') == 'S2C' and e.get('cls') == 'PdChaMoveZone' and len(b) >= 10:
                cur = struct.unpack_from('<H', b, 8)[0]
            elif e.get('dir') == 'C2S' and e.get('cls') == 'PuChaPosNotify' and len(b) >= 23 and cur is not None:
                x, y, z = struct.unpack_from('<HHH', b, 17)
                pts.append((cur, e.get('wall', 0.0), x / 100.0, y / 100.0, (z - 0x8000) / 100.0))
        if pts:
            out[sess] = pts
    return out


def is_veg(src):
    n = src.split('/')[-1]
    return any(v in n for v in VEG)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--maps')
    ap.add_argument('--json')
    a = ap.parse_args()
    want = set(int(m) for m in a.maps.split(',')) if a.maps else None
    tr = tracks()
    by_map = collections.defaultdict(list)
    for sess, pts in tr.items():
        for p, q in zip(pts, pts[1:]):
            if p[0] != q[0] or (want and p[0] not in want):
                continue
            if abs((q[1] or 0) - (p[1] or 0)) > MAX_GAP:
                continue
            if ((q[2] - p[2]) ** 2 + (q[3] - p[3]) ** 2) ** 0.5 > MAX_STEP:
                continue
            by_map[p[0]].append((sess, p, q))
    report = {}
    for m in sorted(by_map):
        try:
            cw = W.world(m)
        except Exception as e:
            print('map %d: no world (%s)' % (m, e)); continue
        kinds = collections.Counter(); models = collections.Counter(); crossed = 0
        cat = collections.Counter()
        for sess, p, q in by_map[m]:
            ws = cw.crossing(p[2], p[3], q[2], q[3], z=min(p[4], q[4]))
            if ws:
                crossed += 1
            seen = set()
            for w in ws:
                key = (w.kind, w.src, w.ent)
                if key in seen:
                    continue
                seen.add(key)
                kinds[w.kind] += 1
                models[w.src.split('/')[-1]] += 1
                cat['veg' if (w.kind == 'mesh' and is_veg(w.src)) else w.kind if w.kind != 'mesh' else 'mesh(non-veg)'] += 1
        report[m] = dict(segments=len(by_map[m]), crossing_segments=crossed, by_kind=dict(kinds), by_category=dict(cat),
                         top_models=models.most_common(12), walls=cw.stats())
        print('map %d: %d segments, %d cross a wall; by category %s; top %s' % (
            m, len(by_map[m]), crossed, dict(cat), models.most_common(8)))
    if a.json:
        json.dump(report, open(a.json, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)


if __name__ == '__main__':
    main()
