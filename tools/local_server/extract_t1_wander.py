"""Monster idle-wander model measured from every T1 capture -> fixtures/T1-monster-wander.json.

PdIntelIdlePathMove (24 B) = [hash][u32 inst][u16 x0][u16 y0][u16 x1][u16 y1][u32 0][f32 speed]   (1,995 captured)
  - coordinates = K map world position x 4                       [CONFIRMED: appear / K spawn point 4.00, n 532]
  - speed = MonsterTable b21 x 4 (walk), units per second          [CONFIRMED: 11 monster types, 3.3 / 4.4 / 2.2]
  - segments chain: x0,y0 == previous x1,y1                         [CONFIRMED: 1,506 / 1,506]
  - next segment = previous send + travel (dist / speed) + wait     [the wait list below, median 7.0 s]
  - targets lie around the K map spawn point (x 4): |dx|,|dy| <= ~63  [offset list below]
The server does not know the exact random rule, so the localhost wander draws from these measured lists
(empirical distributions, LIKELY) instead of replaying any monster's captured path.
"""
import glob, json, math, os, struct, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.join(HERE, '..', '..')
OUT = os.path.join(HERE, 'fixtures', 'T1-monster-wander.json')


def main():
    spawn = {}
    for r in json.load(open(os.path.join(ROOT, 'analysis', 'catalog', 'map-catalog.json'), encoding='utf-8'))['maps']:
        for p in (r.get('objects') or {}).get('monster_points') or []:
            if p.get('predicted_t1_instance') and p.get('pos'):
                x, y = [float(v) for v in p['pos'].split()[:2]]
                spawn[int(p['predicted_t1_instance'], 16)] = (4 * x, 4 * y)
    offsets, waits, first, n = [], [], [], 0
    sessions = sorted(glob.glob(os.path.join(ROOT, 'analysis', 'net', 'T1-*', 'events.jsonl')))
    for f in sessions:
        last, appear = {}, {}
        for line in open(f, encoding='utf-8'):
            e = json.loads(line)
            if e.get('ev') != 'pkt' or e.get('dir') != 'S2C':
                continue
            b = bytes.fromhex(e['hex']); c = e['cls']; w = e['wall']
            if c == 'PcMonsterAppear' and len(b) >= 60:
                sys.path.insert(0, HERE)
                from profile_t1 import appear_level_pos
                inst = struct.unpack_from('<I', b, 4)[0]
                appear[inst] = (w, appear_level_pos(b)[1]); last.pop(inst, None)
            elif c == 'PdIntelIdlePathMove':
                inst, x0, y0, x1, y1, _, sp = struct.unpack_from('<IHHHHIf', b, 4)
                n += 1
                p = last.get(inst)
                if p and (x0, y0) == (p[3], p[4]) and p[5] > 0:
                    waits.append(round(w - p[0] - math.hypot(p[3] - p[1], p[4] - p[2]) / p[5], 2))
                elif not p and inst in appear and (x0, y0) == tuple(appear[inst][1]):
                    first.append(round(w - appear[inst][0], 2))
                last[inst] = (w, x0, y0, x1, y1, sp)
                if inst in spawn:
                    offsets.append((round(x1 - spawn[inst][0], 1), round(y1 - spawn[inst][1], 1)))
            elif c in ('PcIntelMoveApproach', 'PcIntelMoveTo', 'PcIntelMoveStop', 'PdIntelChangeState'):
                last.pop(struct.unpack_from('<I', b, 4)[0], None)
    json.dump({'sources': [os.path.basename(os.path.dirname(f)) for f in sessions], 'moves': n,
               'offsets_from_spawn': offsets, 'waits_after_arrival_s': sorted(waits),
               'first_move_after_appear_s': sorted(first)},
              open(OUT, 'w', encoding='utf-8'))
    print('moves %d -> offsets %d, waits %d (median %.1f s), first delays %d -> %s'
          % (n, len(offsets), len(waits), sorted(waits)[len(waits) // 2], len(first), OUT))


if __name__ == '__main__':
    main()
