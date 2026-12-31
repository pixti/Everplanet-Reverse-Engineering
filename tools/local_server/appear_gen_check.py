"""Byte-level check: server-generated packets (world_state.py, game data only) vs the T1 real-server captures.

  1. PdChaMoveZone : every T1 capture (all sessions' events.jsonl) vs pd_cha_move_zone(map, player, pos, field2,
                     entry flag) - field2 / player / pos are the capture's inputs (state, not map data); every
                     other byte must come from the serializer.
  3. PdPortalAppear: same snapshots vs World(map).portals + every captured portal move's destination vs targetMapId.
  2. PdNpcAppear   : every NPC of the 7 captured map snapshots (fixtures/T1-*-zones.json) vs World(map).npcs
                     (K map file only). Reports identical / differing fields / capture-only / generated-only.

usage:  python tools/local_server/appear_gen_check.py [--out analysis/appear-gen/check.json]
exit 1 when a byte differs outside the documented exceptions (state-3 path NPC, non-static NPC).
"""
import argparse, glob, json, os, struct, sys
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE)
import world_state as W

NET = os.path.join(ROOT, 'analysis', 'net')
ZONE_FIXTURES = [os.path.join(HERE, 'fixtures', f) for f in ('T1-1-zones.json', 'T1-2-zones.json', 'T1-3-zones.json', 'T1-4-zones.json')]
NPC_FIELDS = [('hash', 0, 4), ('inst', 4, 8), ('npc_id', 8, 12), ('x', 12, 14), ('y', 14, 16), ('orient', 16, 32),
              ('f5..f9', 32, 40), ('state', 40, 44), ('state_tail', 44, None)]


def field_diff(a, b, fields):
    out = []
    for name, s, e in fields:
        if a[s:e] != b[s:e]:
            out.append(dict(field=name, capture=a[s:e].hex(), generated=b[s:e].hex()))
    return out


# baseline T1 sessions of these checks (the real-server captures they were written against). Later live captures
# (2026-10-03 onward, analysis/world/sessions) carry another server's tick / zone values and are analysed separately.
BASELINE_CUTOFF = 'T1-20261003'


def baseline_sessions():
    return [s for s in sorted(glob.glob(os.path.join(NET, 'T1-*'))) if os.path.basename(s) < BASELINE_CUTOFF
            and os.path.isfile(os.path.join(s, 'events.jsonl'))]


def check_move_zone():
    rows, bad = [], 0
    for s in baseline_sessions():
        f = os.path.join(s, 'events.jsonl')
        if not os.path.exists(f):
            continue
        for line in open(f, encoding='utf-8'):
            e = json.loads(line)
            if e.get('ev') != 'pkt' or e.get('cls') != 'PdChaMoveZone':
                continue
            b = bytes.fromhex(e['hex'])
            m, f2, pl = struct.unpack_from('<III', b, 20)
            pos = struct.unpack_from('<3f', b, 36)
            entry = b[56] == 1
            g = W.pd_cha_move_zone(m, pl, pos, f2, entry=entry)
            r = dict(session=os.path.basename(s), t=e['t'], map=m, len=len(b), kind='entry' if entry else 'portal',
                     field2=f2, identical=g == b)
            if g != b:
                r['diff'] = [dict(off=i, capture='%02x' % b[i], generated='%02x' % g[i]) for i in range(min(len(b), len(g))) if b[i] != g[i]]
                r['len_generated'] = len(g)
                bad += 1
            rows.append(r)
    return rows, bad


def check_npcs(world):
    rows, summary = [], dict(identical=0, differ=0, capture_only=0, generated_only=0)
    seen = set()
    for zf in ZONE_FIXTURES:
        zd = json.load(open(zf, encoding='utf-8'))
        for m, z in zd['zones'].items():
            key = (os.path.basename(zf), m)
            ms = world.map(int(m))
            cap = {e['inst']: bytes.fromhex(e['hex']) for e in z['entities'] if e['kind'] == 'npc'}
            gen = {i: n.appear() for i, n in (ms.npcs.items() if ms else [])}
            for inst in sorted(set(cap) | set(gen)):
                r = dict(fixture=key[0], map=int(m), inst='0x%08X' % inst)
                if inst not in gen:
                    r.update(result='capture_only', npc_id=struct.unpack_from('<I', cap[inst], 8)[0],
                             note='not in the K map file: server-side spawn (UNKNOWN source), capture bytes only')
                elif inst not in cap:
                    r.update(result='generated_only', npc_id=ms.npcs[inst].npc_id)
                elif cap[inst] == gen[inst]:
                    r.update(result='identical', npc_id=ms.npcs[inst].npc_id)
                else:
                    n = ms.npcs[inst]
                    r.update(result='differ', npc_id=n.npc_id, idle_move=n.idle_move, path_id=n.path_id,
                             diff=field_diff(cap[inst], gen[inst], NPC_FIELDS), len=(len(cap[inst]), len(gen[inst])))
                summary[r['result']] += 1
                rows.append(r)
            seen.add(int(m))
    return rows, summary


PORTAL_FIELDS = [('hash', 0, 4), ('inst', 4, 8), ('u16 u16 u8', 8, 13), ('pos', 13, 25), ('orient', 25, 41),
                 ('target code', 41, 45), ('u32', 45, 49), ('isInvisible', 49, 50), ('u8', 50, 51), ('modelPath', 51, None)]


def captured_monster_counts():
    """{map: number of PcMonsterAppear in the first snapshot of that map} (the server's multi-spawn roll)."""
    out = {}
    for zf in ZONE_FIXTURES:
        for m, z in json.load(open(zf, encoding='utf-8'))['zones'].items():
            out.setdefault(int(m), sum(1 for e in z['entities'] if e['kind'] == 'monster'))
    return out


def check_portals(world):
    rows, summary = [], dict(identical=0, differ=0, capture_only=0, generated_only=0)
    for zf in ZONE_FIXTURES:
        zd = json.load(open(zf, encoding='utf-8'))
        for m, z in zd['zones'].items():
            ms = world.map(int(m))
            cap = {e['inst']: bytes.fromhex(e['hex']) for e in z['entities'] if e['kind'] == 'portal'}
            gen = {i: p.appear() for i, p in (ms.portals.items() if ms else [])}
            for inst in sorted(set(cap) | set(gen)):
                r = dict(fixture=os.path.basename(zf), map=int(m), inst='0x%08X' % inst)
                if inst not in gen:
                    r['result'] = 'capture_only'
                elif inst not in cap:
                    r.update(result='generated_only', target=ms.portals[inst].target_raw)
                else:
                    p = ms.portals[inst]
                    r.update(target=p.target_raw, invisible=p.invisible, model=p.model,
                             result='identical' if cap[inst] == gen[inst] else 'differ')
                    if r['result'] == 'differ':
                        r['diff'] = field_diff(cap[inst], gen[inst], PORTAL_FIELDS)
                summary[r['result']] += 1
                rows.append(r)
    # destinations: every captured PuEnterPortal -> PdChaMoveZone (all fixtures) vs the world portal's targetMapId
    dest = []
    for zf in ZONE_FIXTURES:
        for k, pr in json.load(open(zf, encoding='utf-8')).get('portals', {}).items():
            p = world.portal(pr['inst'])
            dest.append(dict(fixture=os.path.basename(zf), inst=k, from_map=pr['from_map'], to_map=pr['to_map'],
                             world_target=p.target_map if p else None, world_from=(pr['inst'] >> 12) & 0xffff,
                             match=bool(p) and p.target_map == pr['to_map'] and ((pr['inst'] >> 12) & 0xffff) == pr['from_map']))
    return rows, summary, dest


REACTOR_FIELDS = [('hash', 0, 4), ('inst', 4, 8), ('reactorId', 8, 12), ('ordinal', 12, 16), ('i32 -1', 16, 20),
                  ('pos', 20, 32), ('orient', 32, 48), ('scale', 48, 52), ('u32', 52, 56), ('clock', 56, 60), ('tail', 60, None)]


def check_reactors(world):
    """captured PdReactorAppear vs World(map).reactors. The clock (+56) is a send time -> the captured value is given
    to the serializer as input (checked separately by check_reactor_clock)."""
    rows, summary = [], dict(identical=0, differ=0, capture_only=0, generated_only=0)
    for zf in ZONE_FIXTURES:
        zd = json.load(open(zf, encoding='utf-8'))
        for m, z in zd['zones'].items():
            ms = world.map(int(m))
            cap = {e['inst']: bytes.fromhex(e['hex']) for e in z['entities'] if e['kind'] == 'reactor'}
            for inst in sorted(set(cap) | set(ms.reactors if ms else {})):
                r = dict(fixture=os.path.basename(zf), map=int(m), inst='0x%08X' % inst)
                st = ms.reactors.get(inst) if ms else None
                if st is None:
                    r['result'] = 'capture_only'
                elif inst not in cap:
                    r.update(result='generated_only', reactor=st.reactor_id)
                else:
                    g = st.appear(struct.unpack_from('<I', cap[inst], 56)[0])
                    r.update(reactor=st.reactor_id, ordinal=st.ordinal, result='identical' if g == cap[inst] else 'differ')
                    if g != cap[inst]:
                        r['diff'] = field_diff(cap[inst], g, REACTOR_FIELDS)
                summary[r['result']] += 1
                rows.append(r)
    return rows, summary


def check_reactor_clock():
    """per T1 session: PdReactorAppear clock - capture time vs PrSyncTick high dword - capture time (both ms clocks)."""
    out = []
    for sd in baseline_sessions():
        f = os.path.join(sd, 'events.jsonl')
        if not os.path.exists(f):
            continue
        hi, rc = [], []
        for line in open(f, encoding='utf-8'):
            e = json.loads(line)
            if e.get('ev') != 'pkt':
                continue
            if e['cls'] == 'PrSyncTick':
                hi.append(struct.unpack_from('<I', bytes.fromhex(e['hex']), 8)[0] - e['t'])
            elif e['cls'] == 'PdReactorAppear':
                rc.append(struct.unpack_from('<I', bytes.fromhex(e['hex']), 56)[0] - e['t'])
        if hi and rc:
            out.append(dict(session=os.path.basename(sd), synctick_hi_minus_t=[min(hi), max(hi)],
                            reactor_clock_minus_t=[min(rc), max(rc)], reactors=len(rc),
                            max_gap_ms=max(abs(a - b) for a in (min(rc), max(rc)) for b in (min(hi), max(hi)))))
    return out


def captured_monsters():
    """{map: [(inst, monster, level, x, y, rank)]} of the first snapshot of each map (the real server's roll)."""
    out = {}
    for zf in ZONE_FIXTURES:
        for m, z in json.load(open(zf, encoding='utf-8'))['zones'].items():
            if int(m) in out:
                continue
            out[int(m)] = []
            for e in z['entities']:
                if e['kind'] == 'monster':
                    a = W.parse_monster_appear(bytes.fromhex(e['hex']))
                    out[int(m)].append((a['inst'], a['monster'], a['level'], a['x'], a['y'], a['rank']))
    return out


def check_monsters():
    """every captured PcMonsterAppear (all 4 snapshot files) vs pd_monster_appear(inst, monster, level, max HP, x, y, rank)
    - monster / level / position / rank = the capture's roll (input); HP = the CombatStatPresetDb formula; the rest
    generated. Reports each difference by kind."""
    rows, summary = [], {}
    for zf in ZONE_FIXTURES:
        for m, z in json.load(open(zf, encoding='utf-8'))['zones'].items():
            for e in z['entities']:
                if e['kind'] != 'monster':
                    continue
                b = bytes.fromhex(e['hex'])
                a = W.parse_monster_appear(b)
                mx = W.monster_max_hp(a['monster'], a['level'], a['rank'])
                g = W.pd_monster_appear(a['inst'], a['monster'], a['level'], mx, a['x'], a['y'], a['rank'])
                if g == b:
                    k = 'identical'
                elif a['len'] < 90:
                    k = 'short 73 B form (state %d, not generated)' % a['state']
                elif a['hp'] < (mx or 0) and W.pd_monster_appear(a['inst'], a['monster'], a['level'], a['hp'], a['x'], a['y'], a['rank']) == b:
                    k = 'current HP below max (damaged), else identical'
                elif a['f6'] != 2 and W.pd_monster_appear(a['inst'], a['monster'], a['level'], mx, a['x'], a['y'], a['rank'], a['f6']) == b:
                    k = 'f6 = %d (UNKNOWN), else identical' % a['f6']
                elif g[:-1] == b[:-1] and b[-1] != 0:
                    k = 'last u8 = %d (UNKNOWN), else identical' % b[-1]
                else:
                    k = 'DIFFERENT'
                summary[k] = summary.get(k, 0) + 1
                rows.append(dict(fixture=os.path.basename(zf), map=int(m), inst='0x%08X' % a['inst'], monster=a['monster'],
                                 level=a['level'], hp=a['hp'], max_hp=mx, rank=a['rank'], result=k))
    return rows, summary


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--out', default=os.path.join(ROOT, 'analysis', 'appear-gen', 'check.json'))
    a = ap.parse_args()
    world = W.World(monster_slots=captured_monster_counts())
    mz, mz_bad = check_move_zone()
    npc, npc_sum = check_npcs(world)
    por, por_sum, dest = check_portals(world)
    rea, rea_sum = check_reactors(world)
    mon, mon_sum = check_monsters()
    clock = check_reactor_clock()
    unexplained = [r for r in npc if r['result'] == 'differ' and r.get('idle_move') != 'path']
    print('PdChaMoveZone: %d T1 captures, %d identical, %d differ' % (len(mz), len(mz) - mz_bad, mz_bad))
    for r in mz:
        if not r['identical']:
            print('  DIFF %s t=%s map %s %s: %s' % (r['session'], r['t'], r['map'], r['kind'], r['diff']))
    print('PdNpcAppear: %s' % npc_sum)
    for r in npc:
        if r['result'] in ('differ', 'capture_only'):
            print('  %s %s map %s %s npc %s %s' % (r['result'], r['fixture'], r['map'], r['inst'], r['npc_id'],
                                                  r.get('diff') or r.get('note')))
    print('PdPortalAppear: %s' % por_sum)
    for r in por:
        if r['result'] != 'identical':
            print('  %s %s map %s %s %s' % (r['result'], r['fixture'], r['map'], r['inst'], r.get('diff') or r.get('target')))
    print('portal destinations (captured PuEnterPortal -> PdChaMoveZone): %d/%d match the map file targetMapId' % (
        sum(d['match'] for d in dest), len(dest)))
    for d in dest:
        if not d['match']:
            print('  MISMATCH', d)
    print('PdReactorAppear (clock = captured input): %s' % rea_sum)
    for r in rea:
        if r['result'] != 'identical':
            print('  %s %s map %s %s %s' % (r['result'], r['fixture'], r['map'], r['inst'], r.get('diff') or r.get('reactor')))
    print('PcMonsterAppear (monster/level/position/rank = captured roll, HP = formula): %s' % mon_sum)
    for c in clock:
        print('  clock %s: reactor clock - t %s, PrSyncTick high dword - t %s, max gap %d ms (%d appears)' % (
            c['session'], c['reactor_clock_minus_t'], c['synctick_hi_minus_t'], c['max_gap_ms'], c['reactors']))
    os.makedirs(os.path.dirname(a.out), exist_ok=True)
    json.dump(dict(move_zone=mz, npc=npc, npc_summary=npc_sum, portal=por, portal_summary=por_sum, portal_dest=dest,
                   reactor=rea, reactor_summary=rea_sum, reactor_clock=clock, monster=mon, monster_summary=mon_sum,
                   unexplained_npc_diffs=len(unexplained), move_zone_diffs=mz_bad),
              open(a.out, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('->', os.path.relpath(a.out, ROOT))
    return 1 if unexplained or por_sum['differ'] or rea_sum['differ'] or mon_sum.get('DIFFERENT') or \
        not all(d['match'] for d in dest) else 0


if __name__ == '__main__':
    sys.exit(main())
