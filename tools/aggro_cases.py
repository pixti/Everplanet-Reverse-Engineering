"""Aggro / chase / release cases from real-server captures (T1 by default; --set T2 for comparison).

For every monster that turned on the capturing player (PdIntelChangeState state 4 with target = the player) and every
aggressive-candidate monster that came close WITHOUT turning, rebuilds the moment from the capture alone:
  monster position  = replay of PcMonsterAppear / PdIntelIdlePathMove / PcIntelMoveTo / PcIntelMoveApproach /
                      PcIntelMoveStop segments (packet units / 4 = world units)
  player position   = last PuChaPosNotify x, y, z (u16 / 100, z = (u16 - 0x8000) / 100)
  monster height    = terrain ALT2 at its x, y (int16 / 100, 177 x 129 for 176 x 128 maps; LIKELY: median |player z -
                      terrain| 0.23 on 259)  - only when the map's .trn is known
  line of sight     = collision walls crossed by the straight player-monster line (tools/collision/world.py, field maps)
  provocation       = the player hit that monster (Dd target / area event) in the last PROVOKE_S seconds ('hit'),
                      hit another monster within GROUP_R of it ('group?'), else 'unprovoked'
  release           = state 6 (leash) on a monster engaged with the player: distances player-monster / monster-spawn,
                      chase time
Also the chase stream: PcIntelMoveApproach resend gaps, target vs the player's last position, run speed.

Output: analysis/world/aggro/aggro-cases.json + a printed summary. Needs Python313 (numpy) for LoS / height.
python tools/aggro_cases.py [--set T1] [--no-los]
"""
import json, glob, os, sys, struct, math, collections, argparse

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, 'tools', 'collision'))
sys.path.insert(0, os.path.join(ROOT, 'tools'))
ap = argparse.ArgumentParser()
ap.add_argument('--set', default='T1'); ap.add_argument('--no-los', action='store_true')
ap.add_argument('--near', type=float, default=15.0, help='negative sample: idle monster came within this (world units)')
a = ap.parse_args()

PROVOKE_S, GROUP_R, INSIDE_R = 3.0, 6.0, 12.5
f32 = lambda v: struct.unpack('<f', struct.pack('<I', v & 0xffffffff))[0]
u16 = lambda v: v & 0xffff

MON = {r['monster_id']: r for r in json.load(open(os.path.join(ROOT, 'analysis/catalog/monster-catalog.json'), encoding='utf-8'))['monsters']}
MAPCAT = json.load(open(os.path.join(ROOT, 'analysis/catalog/map-catalog.json'), encoding='utf-8'))['maps']

_terrain, _cw = {}, {}


def terrain(map_id):
    if map_id in _terrain:
        return _terrain[map_id]
    _terrain[map_id] = None
    try:
        import xdic, epcrypt
        r = next(r for r in MAPCAT if r.get('map_id_numeric') == map_id)
        mf = os.path.join(ROOT, (r.get('sources') or {}).get('K_map_file') or '')
        path = mf.replace('.bml.xml', '.trn')
        if not mf.endswith('.bml.xml') or not os.path.exists(path):
            return None
        import re
        txt = open(mf, encoding='utf-8', errors='replace').read(200000)
        cx = re.search(r'chunkCountX="(\d+)"', txt)
        sub, cs = xdic.chunks(open(path, 'rb').read())
        alt = epcrypt.qlz_decompress(next(c for c in cs if c['type'] == 'ALT2')['data'])
        n = len(alt) // 2
        H = struct.unpack('<%dh' % n, alt)
        W = int(cx.group(1)) * 8 + 1 if cx else None
        if not W:
            for w in (177, 129, 257, 225, 193, 161, 145, 113, 97, 65):
                if n % w == 0:
                    W = w; break
        _terrain[map_id] = (H, W, n // W)
    except Exception as e:
        print('terrain %s: %s' % (map_id, e))
    return _terrain[map_id]


def height(map_id, x, y):
    t = terrain(map_id)
    if not t:
        return None
    H, W, Hh = t
    ix, iy = int(math.floor(x)), int(math.floor(y))
    if not (0 <= ix < W - 1 and 0 <= iy < Hh - 1):
        return None
    fx, fy = x - ix, y - iy
    g = lambda i, j: H[j * W + i] / 100.0
    return (g(ix, iy) * (1 - fx) * (1 - fy) + g(ix + 1, iy) * fx * (1 - fy) + g(ix, iy + 1) * (1 - fx) * fy
            + g(ix + 1, iy + 1) * fx * fy)


def walls(map_id, p, q, z=None):
    if a.no_los or not isinstance(map_id, int):
        return None
    if map_id not in _cw:
        try:
            import world as CW
            _cw[map_id] = CW.world(map_id)
        except Exception as e:
            print('collision %s: %s' % (map_id, e)); _cw[map_id] = None
    cw = _cw[map_id]
    if cw is None:
        return None
    ws = cw.crossing(p[0], p[1], q[0], q[1], z)
    return sorted(set(w.kind for w in ws))


class Mon:
    __slots__ = ('inst', 'mid', 'level', 'rank', 'home', 'seg', 'state', 'alert_t', 'engaged', 'min_d', 'min_info', 'inside_since', 'home_pos', 'home_t')

    def __init__(self, inst, mid, level, rank, x, y):
        self.inst, self.mid, self.level, self.rank = inst, mid, level, rank
        self.home = (x, y); self.seg = (x, y, x, y, 0.0, 0.0, 0.0)
        self.state, self.alert_t, self.engaged, self.min_d, self.min_info, self.inside_since = 'idle', None, False, 1e9, None, None
        self.home_pos, self.home_t = None, None

    def pos(self, t):
        x0, y0, x1, y1, t0, sp, rng = self.seg
        d = math.hypot(x1 - x0, y1 - y0)
        if rng and d > 0:                 # approach: the mover stops 'range' short of the target
            k = max(0.0, d - rng) / d
            x1, y1, d = x0 + (x1 - x0) * k, y0 + (y1 - y0) * k, d * k
        if d == 0 or sp <= 0:
            return (x1, y1) if t >= t0 else (x0, y0)
        f = max(0.0, min(1.0, (t - t0) * sp / d))
        return (x0 + (x1 - x0) * f, y0 + (y1 - y0) * f)

    def move(self, t, x0, y0, x1, y1, sp, rng=0.0, homing=False):
        self.seg = (x0, y0, x1, y1, t, sp, rng)
        self.home_pos, self.home_t = ((x0, y0), t) if homing else (None, None)

    def hpos(self, t, target):
        """homing replay: advance from the last homing position towards the target's live position."""
        if self.home_pos is None:
            return self.pos(t)
        (x, y), sp, rng = self.home_pos, self.seg[5], self.seg[6]
        if target is not None and t > self.home_t:
            dx, dy = target[0] - x, target[1] - y
            d = math.hypot(dx, dy)
            step = min(sp * (t - self.home_t), max(0.0, d - rng))
            if d > 0:
                x, y = x + dx / d * step, y + dy / d * step
        self.home_pos, self.home_t = (x, y), t
        return (x, y)


def aggressive(mid):
    r = MON.get(mid) or {}
    return bool((r.get('raw') or {}).get('b11'))


def session(path):
    pk = [json.loads(l) for l in open(path, encoding='utf-8', errors='replace') if '"ev": "pkt"' in l]
    pk = [p for p in pk if 'cls' in p and 'fields' in p]
    me, cur_map, lvl, ppos = None, None, None, None
    mons, hits = {}, collections.deque()
    out = dict(alerts=[], negatives=[], releases=[], chase=[])
    last_app = {}
    for p in pk:
        c, v, t = p['cls'], p['fields'].get('v') or [], p['wall']
        if c == 'PdChaMoveZone' and p['dir'] == 'S2C':
            mons.clear(); hits.clear(); last_app.clear()
            key = bytes.fromhex(v[0]) if v and isinstance(v[0], str) else b''
            kind = struct.unpack_from('<I', key, 0)[0] if len(key) >= 4 else None
            cur_map = v[1] if kind == 1 and len(v) > 1 else (('dungeon/%s' % key[4:8].hex()) if kind == 2 else None)
            if len(v) > 3 and isinstance(v[3], int):
                me = v[3]
        elif c == 'PuChaPosNotify' and len(v) >= 9:
            for m in mons.values():
                if m.home_pos is not None and ppos:
                    m.hpos(t, ppos)
            ppos = (u16(v[6]) / 100.0, u16(v[7]) / 100.0, (u16(v[8]) - 0x8000) / 100.0)
            # negative samples: idle aggressive-candidate monsters near the player
            for m in mons.values():
                if m.state != 'idle':
                    continue
                mx, my = m.pos(t)
                d = math.hypot(mx - ppos[0], my - ppos[1])
                if d < m.min_d:
                    m.min_d, m.min_info = d, (t, (mx, my), ppos, lvl, cur_map)
                if d <= INSIDE_R and m.inside_since is None:
                    m.inside_since = t
                elif d > INSIDE_R:
                    m.inside_since = None
        elif c == 'PuLeaveLog_LevelInfo' and v and isinstance(v[0], str) and "l='" in v[0]:
            try:
                lvl = int(v[0].split("l='")[1].split("'")[0])
            except ValueError:
                pass
        elif c == 'PcMonsterAppear' and len(v) > 12:
            m = Mon(v[0], v[1], v[7], v[2], v[11] / 4.0, v[12] / 4.0)
            old = mons.get(v[0])
            if old is not None:
                flush_negative(old, out)
            mons[v[0]] = m
        elif c == 'PdIntelIdlePathMove' and len(v) >= 7 and v[0] in mons:
            mons[v[0]].move(t, v[1] / 4.0, v[2] / 4.0, v[3] / 4.0, v[4] / 4.0, f32(v[6]) / 4.0)
        elif c == 'PcIntelMoveTo' and len(v) >= 7 and v[0] in mons:
            mons[v[0]].move(t, v[2] / 4.0, v[3] / 4.0, v[4] / 4.0, v[5] / 4.0, f32(v[6]) / 4.0)
        elif c == 'PcIntelMoveStop' and len(v) >= 4 and v[0] in mons:
            mons[v[0]].move(t, v[2] / 4.0, v[3] / 4.0, v[2] / 4.0, v[3] / 4.0, 0.0)
        elif c == 'PcIntelMoveApproach' and len(v) >= 13 and v[0] in mons:
            m = mons[v[0]]
            prev = last_app.get(v[0])
            rx, ry = m.pos(t)
            jump = math.hypot(rx - v[2] / 4.0, ry - v[3] / 4.0)
            hx, hy = m.hpos(t, ppos) if (m.home_pos is not None) else (rx, ry)
            hjump = math.hypot(hx - v[2] / 4.0, hy - v[3] / 4.0)
            m.move(t, v[2] / 4.0, v[3] / 4.0, v[9] / 4.0, v[10] / 4.0, f32(v[12]) / 4.0, f32(v[11]), homing=(me is not None and v[4] == me))
            if me is not None and v[4] == me:
                out['chase'].append(dict(t=round(t, 2), inst=v[0], gap=round(t - prev, 2) if prev else None,
                                         start=(v[2] / 4.0, v[3] / 4.0), target=(v[9] / 4.0, v[10] / 4.0),
                                         player=ppos[:2] if ppos else None, range=round(f32(v[11]), 2),
                                         run=round(f32(v[12]) / 4.0, 3),
                                         target_vs_player=round(math.hypot(v[9] / 4.0 - ppos[0], v[10] / 4.0 - ppos[1]), 2) if ppos else None,
                                         start_vs_replay=round(jump, 2), start_vs_homing=round(hjump, 2)))
                last_app[v[0]] = t
        elif c == 'PuCharUseSkill_Dd':
            for i, x in enumerate(v):
                if i > 8 and isinstance(x, str) and len(x) == 30 and i + 2 < len(v) and isinstance(v[i + 2], int):
                    hits.append((t, v[i + 2]))
        elif c == 'PdIntelChangeState' and v and isinstance(v[0], str):
            b = bytes.fromhex(v[0])
            inst, st, tgt = struct.unpack_from('<I', b, 0)[0], struct.unpack_from('<I', b, 4)[0], struct.unpack_from('<I', b, 12)[0]
            m = mons.get(inst)
            if m is None:
                continue
            while hits and t - hits[0][0] > PROVOKE_S:
                hits.popleft()
            if st == 4 and me is not None and tgt == me:
                mx, my = m.pos(t)
                d = math.hypot(mx - ppos[0], my - ppos[1]) if ppos else None
                why = 'hit' if any(h[1] == inst for h in hits) else None
                if not why:
                    near = [math.hypot(*(lambda q: (q[0] - mx, q[1] - my))(mons[h[1]].pos(t))) for h in hits if h[1] in mons]
                    why = ('group? %.1f' % min(near)) if near and min(near) <= GROUP_R else 'unprovoked'
                h = height(cur_map, mx, my) if isinstance(cur_map, int) else None
                out['alerts'].append(dict(t=round(t, 2), map=cur_map, inst=inst, monster=m.mid, mlevel=m.level, plevel=lvl,
                                          dlevel=(m.level - lvl) if lvl else None, why=why, dist=round(d, 2) if d is not None else None,
                                          b11=aggressive(m.mid), mpos=(round(mx, 2), round(my, 2)), ppos=ppos,
                                          mz=round(h, 2) if h is not None else None,
                                          dz=round(ppos[2] - h, 2) if (h is not None and ppos) else None,
                                          walls=walls(cur_map, ppos, (mx, my), ppos[2]) if (ppos and why == 'unprovoked') else None,
                                          home_d=round(math.hypot(mx - m.home[0], my - m.home[1]), 2), state_before=m.state,
                                          closest_before=round(m.min_d, 2) if m.min_d < 1e8 else None,
                                          closest_before_t=round(t - m.min_info[0], 2) if m.min_info else None,
                                          inside_s=round(t - m.inside_since, 2) if getattr(m, 'inside_since', None) else None))
                m.state, m.alert_t, m.engaged = 'alert', t, True
                m.min_d, m.min_info, m.inside_since = 1e9, None, None
            elif st == 4:
                m.state = 'alert-other'
            elif st == 5 and tgt == me:
                m.state = 'chase'
            elif st in (3, 6):
                if m.engaged and ppos:
                    mx, my = m.pos(t)
                    out['releases'].append(dict(t=round(t, 2), map=cur_map, inst=inst, monster=m.mid,
                                                d_player=round(math.hypot(mx - ppos[0], my - ppos[1]), 2),
                                                d_home=round(math.hypot(mx - m.home[0], my - m.home[1]), 2),
                                                p_home=round(math.hypot(ppos[0] - m.home[0], ppos[1] - m.home[1]), 2),
                                                chase_s=round(t - m.alert_t, 2) if m.alert_t else None))
                m.state, m.engaged = 'return', False
            elif st == 2:
                m.state = 'idle'
            elif st == 8:
                m.state = 'dead'
        elif c == 'PcZoRemove' and v and v[0] in mons:
            flush_negative(mons.pop(v[0]), out)
    for m in mons.values():
        flush_negative(m, out)
    return me, out


def flush_negative(m, out):
    if m.min_info and m.min_d <= a.near:
        t, mp, pp, lvl, mp_map = m.min_info
        h = height(mp_map, mp[0], mp[1]) if isinstance(mp_map, int) else None
        out['negatives'].append(dict(t=round(t, 2), map=mp_map, inst=m.inst, monster=m.mid, mlevel=m.level, plevel=lvl,
                                     dlevel=(m.level - lvl) if lvl else None, min_dist=round(m.min_d, 2), b11=aggressive(m.mid),
                                     dz=round(pp[2] - h, 2) if (h is not None) else None,
                                     walls=walls(mp_map, pp, mp, pp[2]) if m.min_d <= 12 else None))
    m.min_d, m.min_info = 1e9, None


res = {}
for d in sorted(glob.glob(os.path.join(ROOT, 'analysis/net/%s-*' % a.set))):
    f = os.path.join(d, 'decoded.jsonl')
    if os.path.exists(f):
        me, out = session(f)
        res[os.path.basename(d)] = dict(player=me, **out)
os.makedirs(os.path.join(ROOT, 'analysis/world/aggro'), exist_ok=True)
json.dump(res, open(os.path.join(ROOT, 'analysis/world/aggro/aggro-cases-%s.json' % a.set), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)

AL = [x for s in res.values() for x in s['alerts']]
NG = [x for s in res.values() for x in s['negatives']]
RL = [x for s in res.values() for x in s['releases']]
CH = [x for s in res.values() for x in s['chase']]
print('sessions', {k: (v['player'], len(v['alerts']), len(v['negatives'])) for k, v in res.items()})
print('alerts on the player', len(AL), collections.Counter(x['why'].split()[0] for x in AL))
print('\n-- unprovoked alerts')
for x in sorted((x for x in AL if x['why'] == 'unprovoked'), key=lambda x: x['dist'] or 0):
    print('  map %s m %d L%s vs L%s (d%+s) dist %s dz %s b11 %s walls %s state %s' % (
        x['map'], x['monster'], x['mlevel'], x['plevel'], x['dlevel'], x['dist'], x['dz'], x['b11'], x['walls'], x['state_before']))
print('\n-- negatives (idle monster came within %.0f, never turned): by b11' % a.near)
for b in (True, False):
    sub = [x for x in NG if x['b11'] == b]
    print('  b11=%s n=%d' % (b, len(sub)))
    for x in sorted(sub, key=lambda x: x['min_dist'])[:25]:
        print('     m %d L%s vs L%s (d%+s) min %s dz %s walls %s' % (x['monster'], x['mlevel'], x['plevel'], x['dlevel'], x['min_dist'], x['dz'], x['walls']))
print('\n-- releases (state 6 after engaging the player)')
for x in RL:
    print('  ', x)
gaps = [x['gap'] for x in CH if x['gap']]
tv = [x['target_vs_player'] for x in CH if x['target_vs_player'] is not None]
print('\n-- chase: %d approaches, resend gap median %s (min %s max %s), target-vs-player median %s, runs %s' % (
    len(CH), sorted(gaps)[len(gaps) // 2] if gaps else None, min(gaps) if gaps else None, max(gaps) if gaps else None,
    sorted(tv)[len(tv) // 2] if tv else None, collections.Counter(x['run'] for x in CH).most_common(5)))

print('\n-- unprovoked alerts per monster (world units; closest_before = nearest idle approach before the alert)')
by = collections.defaultdict(list)
for x in AL:
    if x['why'] == 'unprovoked':
        by[x['monster']].append(x)
for mid, l in sorted(by.items(), key=lambda kv: -len(kv[1])):
    ds = sorted(x['dist'] for x in l)
    print('  %d n=%d b11=%s dist min %.2f med %.2f max %.2f | dlevel %s | closest_before<dist-1: %d | inside>2s: %d' % (
        mid, len(l), l[0]['b11'], ds[0], ds[len(ds) // 2], ds[-1], sorted(set(x['dlevel'] for x in l if x['dlevel'] is not None)),
        sum(1 for x in l if x['closest_before'] is not None and x['closest_before'] < x['dist'] - 1),
        sum(1 for x in l if x['inside_s'] and x['inside_s'] > 2)))
print('\n-- unprovoked: dist vs closest_before vs inside_s (field + dungeon)')
for x in sorted((x for x in AL if x['why'] == 'unprovoked'), key=lambda x: -(x['inside_s'] or 0))[:25]:
    print('   m %d d %.2f closest %s (%.1fs before) inside %s s dz %s map %s' % (x['monster'], x['dist'], x['closest_before'], x['closest_before_t'] or 0, x['inside_s'], x['dz'], x['map']))

if CH:
    gl = sorted(x['gap'] for x in CH if x['gap'] and x['gap'] < 10)
    print('\n-- chase resend gaps (s): p10 %.2f p25 %.2f p50 %.2f p75 %.2f p90 %.2f' % tuple(gl[int(len(gl) * q)] for q in (.1, .25, .5, .75, .9)))
    sj = sorted(x['start_vs_replay'] for x in CH if x['start_vs_replay'] is not None)
    print('-- approach start vs replayed position (world): p50 %.2f p90 %.2f p99 %.2f max %.2f  (>1.0: %d of %d)' % (
        sj[len(sj) // 2], sj[int(len(sj) * .9)], sj[int(len(sj) * .99)], sj[-1], sum(1 for x in sj if x > 1.0), len(sj)))
    rg = collections.Counter(x['range'] for x in CH)
    print('-- approach range field:', rg.most_common(6))

    sh = sorted(x['start_vs_homing'] for x in CH if x.get('start_vs_homing') is not None and x['gap'] and x['gap'] < 3)
    sj = sorted(x['start_vs_replay'] for x in CH if x.get('start_vs_homing') is not None and x['gap'] and x['gap'] < 3)
    print('-- consecutive approaches (gap < 3 s, n=%d): start vs STRAIGHT replay p50 %.2f p90 %.2f | vs HOMING replay p50 %.2f p90 %.2f' % (
        len(sh), sj[len(sj) // 2], sj[int(len(sj) * .9)], sh[len(sh) // 2], sh[int(len(sh) * .9)]))
