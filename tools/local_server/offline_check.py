"""Offline checks for the planned world server (no game, no network):

  1. decode  every fixture packet (T2 world segment) with the ORIGINAL T1 GameClient.exe
             readObject (Unicorn, tools/dttb_emu.py): class must match the hash and the reader
             must consume the packet exactly.
  2. ids     collect the game-data ids the packets reference and check each one against the
             T1 (and, for comparison, T2) GameDb tables extracted to extracted/T1, extracted/T2.

Id sources (how each id is located — see analysis/reports/net-message-schema.md §4):
  ref   runtime hash_map lookups the reader itself performs  ({"ref": map global, "id": N})
  pos   fixed positional fields of observed messages (npcId, monsterId, reactorId, questId, ...)
  map   PdChaMoveZone mapId / PdEnterEield

usage:  python tools/local_server/offline_check.py [--json analysis/localtest/offline-check.json]
"""
import argparse, collections, json, os, re, struct, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, HERE); sys.path.insert(0, os.path.join(ROOT, 'tools'))
os.chdir(ROOT)
import wire
import dttb_emu as de
import dttb_parse as dp

FIX = os.path.join(HERE, 'fixtures', 'T2-world.json')
GAMEDB = {'T1': 'extracted/T1/GameDb/@th', 'T2': 'extracted/T2/GameDb/@th'}

# runtime table map globals -> table (WORK.md 39: dttb_refs CONFIRMED for Item/ItemStatPreset,
# the rest from the T2 capture analysis)
REFMAP = {'0xea46cc': 'ItemTable', '0xea4590': 'ItemStatPresetTable', '0xea4694': 'NpcTable',
          '0xea4598': 'ReactorTable', '0xea463c': 'RegionTable', '0xea470c': 'QuestTable',
          '0xea4708': 'VehicleTable', '0xea4584': 'AchvTable', '0xea4560': 'BuffTable',
          '0xea46a0': 'SkillTable', '0xea46d0': 'MonsterTable'}

# positional ids: class -> [(index in decoded top-level values, table)]
POS = {'PdNpcAppear': [(1, 'NpcTable')], 'PdNpcPosNotify': [(1, 'NpcTable')],
       'PcMonsterAppear': [(1, 'MonsterTable')], 'PdReactorAppear': [(1, 'ReactorTable')],
       'PrQuestAccept': [(0, 'QuestTable')], 'PdItemSpawn': [(1, 'ItemTable')],
       'PdVehicleAcquired': [(1, 'VehicleTable')]}

def walk_refs(v, out):
    if isinstance(v, dict):
        if 'ref' in v and 'id' in v:
            out.append((v['ref'], v['id']))
        for x in v.values(): walk_refs(x, out)
    elif isinstance(v, list):
        for x in v: walk_refs(x, out)

def table_ids(setname, table):
    dp.DIR = GAMEDB[setname]
    if not os.path.exists(os.path.join(dp.DIR, table + '.dttb')):
        return None
    return {rid for rid, _, _ in dp.records(table)}

def mapdb(setname):
    x = open(os.path.join(GAMEDB[setname], 'MapDb.bml.xml'), encoding='utf-8').read()
    res = {}
    for g in re.finditer(r'<MapGroup id="n(\d+)"(.*?)</MapGroup>', x, re.S):
        for m in re.finditer(r'<Map id="(\d+)" name="([^"]*)" path="([^"]*)"', g.group(2)):
            res[(int(g.group(1)) << 8) | int(m.group(1))] = ('n%s:%s' % (g.group(1), m.group(1)),
                                                              m.group(2), m.group(3))
    return res

def main():
    ap = argparse.ArgumentParser(); ap.add_argument('--json')
    a = ap.parse_args()
    fx = json.load(open(FIX, encoding='utf-8'))
    emu = de.DeserEmu()                                       # T1 GameClient.exe
    names = {wire.class_hash(n): n for n in fx and {p['cls'] for p in fx['packets']}}

    # ---- 1. decode ----
    per_cls = collections.OrderedDict(); bad = []; decoded = []
    for p in fx['packets']:
        data = bytes.fromhex(p['hex'])
        h = struct.unpack_from('<I', data)[0]
        st = per_cls.setdefault((p['dir'], p['cls']), [0, 0])
        st[0] += 1
        try:
            log, used = emu.run_object(data)
            cls = next((c for _, k, c in log if k == 'c' and c), None)
            ok = used == len(data) and cls == p['cls'] and names.get(h) == p['cls']
            vals = de._val([(k, c) for _, k, c in log])
        except Exception as ex:
            ok, used, cls, vals = False, None, 'ERROR %s' % ex, None
        if ok: st[1] += 1
        else: bad.append(dict(i=p['i'], cls=p['cls'], got=cls, used=used, len=len(data)))
        decoded.append((p, vals))
    n_ok = sum(v[1] for v in per_cls.values())
    print('== 1. decode with T1 reader: %d/%d packets clean (%d classes)'
          % (n_ok, len(fx['packets']), len(per_cls)))
    for (d, c), (n, k) in per_cls.items():
        print('   %-3s %-28s %4d  %s' % (d, c, n, 'OK' if n == k else 'FAIL %d' % (n - k)))
    for b in bad[:20]: print('   BAD', b)

    # ---- 2. ids ----
    used_ids = collections.defaultdict(lambda: collections.Counter())   # table -> id -> count
    where = collections.defaultdict(set)
    for p, vals in decoded:
        if vals is None: continue
        v = vals.get('v', []) if isinstance(vals, dict) else vals
        refs = []; walk_refs(vals, refs)
        for g, i in refs:
            t = REFMAP.get(g, 'unknown-map ' + g); used_ids[t][i] += 1; where[(t, i)].add(p['cls'])
        for idx, t in POS.get(p['cls'], []):
            if idx < len(v) and isinstance(v[idx], int):
                used_ids[t][v[idx]] += 1; where[(t, v[idx])].add(p['cls'])
        if p['cls'] == 'PdChaMoveZone': used_ids['Map'][v[1]] += 1; where[('Map', v[1])].add(p['cls'])
        if p['cls'] == 'PdEnterEield': used_ids['Map'][v[0]] += 1; where[('Map', v[0])].add(p['cls'])

    # PrChangeQuickSlot: 6/11 fault inside the emulator (type 2/7 slots). Its wire layout is
    # simple, so read the ids by hand: [u8][u32 slot][u8 type][u32 id]; type 1 = skill,
    # type 2 = item, type 7 = UNKNOWN (value equals the PdVehicleAcquired id).
    QS = {1: 'SkillTable', 2: 'ItemTable', 7: 'VehicleTable'}
    for p in fx['packets']:
        if p['cls'] == 'PrChangeQuickSlot':
            b = bytes.fromhex(p['hex'])[4:]
            if len(b) == 10:
                typ, i = b[5], struct.unpack_from('<I', b, 6)[0]
                t = QS.get(typ, 'quickslot-type%d' % typ)
                used_ids[t][i] += 1; where[(t, i)].add('PrChangeQuickSlot(manual)')

    # value scan (heuristic, marked as such): every int >= 1000 in any decoded value that is
    # a T2 table id is counted as a candidate reference of that table.
    def ints(v, out):
        if isinstance(v, bool): return
        if isinstance(v, int) and v >= 1000: out.add(v)
        elif isinstance(v, dict): [ints(x, out) for x in v.values()]
        elif isinstance(v, list): [ints(x, out) for x in v]
    allints = collections.defaultdict(set)
    for p, vals in decoded:
        if vals is not None:
            s_ = set(); ints(vals, s_)
            for i in s_: allints[i].add(p['cls'])
    scan = {}
    for t in ('SkillTable', 'AchvTable', 'RegionTable', 'TitleTable', 'BuffTable', 'QuestTable',
              'ItemTable', 'NpcTable', 'MonsterTable', 'ReactorTable', 'VehicleTable'):
        s2 = table_ids('T2', t) or set(); s1 = table_ids('T1', t) or set()
        hit = sorted(i for i in allints if i in s2)
        scan[t] = dict(candidates=len(hit), missing_T1=[i for i in hit if i not in s1],
                       sample={str(i): sorted(allints[i])[:3] for i in hit[:8]})

    print('\n== 2. ids referenced by the world packets vs T1 / T2 GameDb')
    report = dict(decode=dict(ok=n_ok, total=len(fx['packets']), bad=bad,
                              classes={'%s %s' % k: v for k, v in per_cls.items()}), ids={})
    maps = {s: mapdb(s) for s in GAMEDB}
    for t in sorted(used_ids):
        ids = sorted(used_ids[t])
        if t == 'Map':
            rows = [dict(id=i, T1=maps['T1'].get(i), T2=maps['T2'].get(i)) for i in ids]
            for r in rows:
                print('   Map %d: T1 %s | T2 %s' % (r['id'], r['T1'], r['T2']))
            report['ids'][t] = rows; continue
        s1, s2 = table_ids('T1', t), table_ids('T2', t)
        miss1 = [i for i in ids if s1 is None or i not in s1]
        miss2 = [i for i in ids if s2 is None or i not in s2]
        print('   %-20s used %4d distinct | missing in T1: %d | missing in T2: %d%s'
              % (t, len(ids), len(miss1), len(miss2), ('  T1-missing ' + str(miss1[:12])) if miss1 else ''))
        report['ids'][t] = dict(used=len(ids), missing_T1=miss1, missing_T2=miss2,
                                where={str(i): sorted(where[(t, i)]) for i in miss1})
    print('\n== 2b. heuristic value scan (int in packet == T2 table id), candidates / missing in T1')
    for t, r in scan.items():
        print('   %-14s %3d candidates, missing in T1: %s   e.g. %s'
              % (t, r['candidates'], r['missing_T1'][:10], list(r['sample'].items())[:3]))
    report['scan_heuristic'] = scan
    if a.json:
        json.dump(report, open(a.json, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
        print('\n->', a.json)

if __name__ == '__main__':
    main()
