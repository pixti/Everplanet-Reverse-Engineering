"""Map Catalog (Data Catalog stage 8) - MapDb + K map files (NPC / MonsterSpawn / Portal / Reactor / other objects)
+ T1/T2 capture + links to the NPC / Monster / Quest / Skill / Item catalogs. Read-only on every input.

Sources kept apart:
  MapDb (T1 == T2 byte-identical; K MapDb = reference)         -> catalog rows (one per MapDb <Map> entry of T1)
  K map files (extracted/official/Map, Korean official client)  -> K_STATIC objects (T1/T2 map files are not extracted)
  captures (analysis/net/T1-*, T2-*)                            -> CAPTURE_CONFIRMED per set; everything else NOT_OBSERVED
Numeric map id = group number * 256 + map id is applied only to "n" groups (verified on captured n1 maps 257-263);
other group kinds (i = instance with layer/variant, h, ...) have no numeric id here (UNKNOWN).
Instance rules (T1): NPC = 0x70000000 | map<<12 | npc index (npc-catalog 50/50); monster = + npc count + point index on
single-spawn maps (monster-catalog 109/109); portal / reactor = next indices after NPC + monster slots (checked here, per map).

usage:  python tools/map_catalog.py     (after npc/monster/quest/skill/item catalogs and cross_catalog.py)
"""
import collections, csv, glob, hashlib, json, os, re, struct

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
J = lambda *p: os.path.join(ROOT, *p)
CAT = J('analysis', 'catalog')
load = lambda fn: json.load(open(os.path.join(CAT, fn), encoding='utf-8'))
TAGS = ('MoNpc', 'MoMonster', 'MoPortal', 'MoReactor', 'MoBreakable', 'MoRegion', 'MoPath', 'MoSound', 'MoDummy', 'MoTrampoline', 'MoProp')


def attrs(s):
    return dict(re.findall(r'(\w+)="([^"]*)"', s))


def mapdb(path, enc='utf-8'):
    t = open(path, encoding=enc, errors='replace').read()
    rows = []
    for gm in re.finditer(r'<MapGroup ([^>]*)>(.*?)</MapGroup>', t, re.S):
        ga = attrs(gm.group(1)); gid = ga.get('id', '')
        m_ = re.match(r'([a-z]+)(\d+)$', gid)
        prefix, gnum = (m_.group(1), int(m_.group(2))) if m_ else (gid, None)
        for mm in re.finditer(r'<Map ([^>]*?)/?>', gm.group(2)):
            a = attrs(mm.group(1))
            key = '%s:%s' % (gid, a['id']) if 'id' in a else '%s:L%sV%s' % (gid, a.get('layer'), a.get('variant'))
            num = gnum * 256 + int(a['id']) if prefix == 'n' and 'id' in a and gnum is not None else None
            rows.append(dict(key=key, group_id=gid, group_prefix=prefix, group_num=gnum, group_attrs=ga, map_attrs=a, map_id_numeric=num))
    return rows


def map_file(path):
    p = J('extracted', 'official', path + '.bml.xml')
    if not os.path.exists(p):
        return None
    x = open(p, encoding='utf-8', errors='replace').read()
    counts = {t: len(re.findall(r'<%s\b' % t, x)) for t in TAGS}
    npcs = [attrs(a) for a in re.findall(r'<MoNpc\b([^>]*)>', x)]
    mons = []
    for a, body in re.findall(r'<MoMonster\b([^>]*)>(.*?)</MoMonster>', x, re.S):
        mons.append(dict(attrs=attrs(a), spawns=[attrs(s) for s in re.findall(r'<MonsterSpawn\b([^>]*)/?>', body) if 'monsterId' in s]))
    portals = [attrs(a) for a in re.findall(r'<MoPortal\b([^>]*)>', x)]
    reactors = [attrs(a) for a in re.findall(r'<MoReactor\b([^>]*)>', x)]
    breakables = [attrs(a) for a in re.findall(r'<MoBreakable\b([^>]*)>', x)]
    return dict(file='extracted/official/' + path + '.bml.xml', sha256=hashlib.sha256(open(p, 'rb').read()).hexdigest(),
                counts=counts, npcs=npcs, monsters=mons, portals=portals, reactors=reactors, breakables=breakables)


def target_exists(tkey, rows):
    """targetMapId forms: 'n1:2' (group:map id), 'i7:2' (instance group:layer), 'i7' (group), 'e3' (group)."""
    if not tkey:
        return False
    keys = {x['key'] for x in rows}
    if tkey in keys:
        return True
    g, _, rest = tkey.partition(':')
    if not rest:
        return any(x['group_id'] == g for x in rows)
    return any(x['group_id'] == g and x['map_attrs'].get('layer') == rest for x in rows)


def fl(hexs, i):
    return struct.unpack_from('<f', bytes.fromhex(hexs), 4 * i)[0]


def captures():
    """per set: visits, appear objects per map, portal transitions."""
    out = dict(visits=collections.Counter(), npc=[], monster=[], portal=[], reactor=[], transitions=[])
    for f in sorted(glob.glob(J('analysis', 'net', '*', 'decoded.jsonl'))):
        sess = os.path.basename(os.path.dirname(f)); st = sess[:2]
        cur, pend = None, None
        for line in open(f, encoding='utf-8'):
            e = json.loads(line)
            if e.get('ev') != 'pkt' or not e.get('fields'):
                continue
            c, v = e['cls'], e['fields'].get('v')
            if not isinstance(v, list) or not v:
                continue
            if c == 'PuEnterPortal':
                pend = (cur, v[0], e['t'])
            elif c == 'PdChaMoveZone' and isinstance(v[1], int):
                if pend:
                    out['transitions'].append(dict(set=st, session=sess, t=pend[2], source_map=pend[0], portal_instance='0x%08X' % pend[1], dest_map=v[1]))
                    pend = None
                cur = v[1]; out['visits'][(st, cur)] += 1
            elif c == 'PdNpcAppear':
                out['npc'].append(dict(set=st, session=sess, map=cur, instance=v[0], npc_id=v[1], pos_raw=[v[2], v[3]]))
            elif c == 'PcMonsterAppear':
                out['monster'].append(dict(set=st, session=sess, map=cur, instance=v[0], monster_id=v[1]))
            elif c == 'PdPortalAppear':
                pos = [struct.unpack('<f', struct.pack('<I', x & 0xffffffff))[0] for x in v[4:7]]
                out['portal'].append(dict(set=st, session=sess, map=cur, instance=v[0], pos=pos, raw1=v[1:4]))
            elif c == 'PdReactorAppear' and isinstance(v[5], str):
                out['reactor'].append(dict(set=st, session=sess, map=cur, instance=v[0], reactor_id=v[1], pos=[fl(v[5], i) for i in range(3)]))
    return out


def main():
    t1 = mapdb(J('extracted', 'T1', 'GameDb', '@th', 'MapDb.bml.xml'))
    t2_same = hashlib.sha256(open(J('extracted', 'T1', 'GameDb', '@th', 'MapDb.bml.xml'), 'rb').read()).hexdigest() == \
        hashlib.sha256(open(J('extracted', 'T2', 'GameDb', '@th', 'MapDb.bml.xml'), 'rb').read()).hexdigest()
    k = mapdb(J('extracted', 'official', 'GameDb', '@kr', 'MapDb.bml.xml'), enc='cp949')
    kkeys = {r['key'] for r in k}
    npcs = {x['npc_id']: x for x in load('npc-catalog.json')['npcs']}
    mons = {x['monster_id']: x for x in load('monster-catalog.json')['monsters']}
    quests = {x['quest_id']: x for x in load('quest-catalog.json')['quests']}
    skills = {x['skill_id']: x for x in load('skill-catalog.json')['skills']}
    items = {x['item_id']: 1 for x in load('item-catalog.json')['items']}
    reactor_ids = {r['id'] for r in json.load(open(J('analysis', 'dttb-json', 'T1', 'ReactorTable.json'), encoding='utf-8'))}
    breakable_ids = {r['id'] for r in json.load(open(J('analysis', 'dttb-json', 'T1', 'BreakableTable.json'), encoding='utf-8'))}
    cap = captures()
    key_by_num = {r['map_id_numeric']: r['key'] for r in t1 if r['map_id_numeric'] is not None}
    files = {}
    issues = collections.defaultdict(list)
    rows, maps = [], []
    npc_links, mon_links, portal_links, reactor_links = [], [], [], []
    dup_keys = [k_ for k_, n in collections.Counter(r['key'] for r in t1).items() if n > 1]
    dup_nums = [k_ for k_, n in collections.Counter(r['map_id_numeric'] for r in t1 if r['map_id_numeric'] is not None).items() if n > 1]
    cap_by_map = collections.defaultdict(lambda: collections.defaultdict(list))
    for kind in ('npc', 'monster', 'portal', 'reactor'):
        for x in cap[kind]:
            cap_by_map[(x['set'], x['map'])][kind].append(x)
    for r in t1:
        path = r['map_attrs'].get('path')
        if path not in files:
            files[path] = map_file(path) if path else None
        mf = files[path]
        num = r['map_id_numeric']
        obj = dict(npcs=[], monster_points=[], portals=[], reactors=[], breakables=[])
        rule_ok = dict(npc=None, monster=None, portal=None, reactor=None)
        if mf:
            n_npc = len(mf['npcs'])
            single = all(set(k2 for k2 in m['attrs'] if k2.startswith('spawnNumber')) <= {'spawnNumber1Pb'} for m in mf['monsters'])
            # monster slots before portals: known only for single-spawn maps (= number of points)
            mslots = len(mf['monsters']) if single else None
            for i, a in enumerate(mf['npcs']):
                nid = int(a.get('npcId', 0))
                inst = (0x70000000 | num << 12 | i) if num is not None else None
                obj['npcs'].append(dict(index=i, npc_id=nid, pos=a.get('pos'), other_attrs={k2: v for k2, v in a.items() if k2 not in ('npcId', 'pos')},
                                        npc_in_t1=nid in npcs, predicted_t1_instance='0x%08X' % inst if inst else None, status='K_STATIC'))
                if nid not in npcs:
                    issues['npc_not_in_T1_NpcTable'].append((r['key'], nid))
            for i, m in enumerate(mf['monsters']):
                cands = [dict(monster_id=int(s['monsterId']), in_t1=int(s['monsterId']) in mons, raw_attrs=s) for s in m['spawns']]
                for c in cands:
                    if not c['in_t1']:
                        issues['monster_not_in_T1_MonsterTable'].append((r['key'], c['monster_id']))
                inst = (0x70000000 | num << 12 | (n_npc + i)) if (num is not None and single) else None
                obj['monster_points'].append(dict(index=i, pos=m['attrs'].get('pos'), raw_attrs=m['attrs'], candidates=cands,
                                                  probability_note='P values raw (1048576 = 100 % LIKELY)',
                                                  predicted_t1_instance='0x%08X' % inst if inst else None,
                                                  instance_rule='single-spawn map' if single else 'UNKNOWN (points may spawn 2)', status='K_STATIC'))
            for i, a in enumerate(mf['portals']):
                tgt = a.get('targetMapId', '')
                tm = re.match(r'n(\d+):\s*(\d+)$', tgt)
                tnum = int(tm.group(1)) * 256 + int(tm.group(2)) if tm else None
                tkey = tgt.replace(' ', '') if tgt else None
                inst = (0x70000000 | num << 12 | (n_npc + mslots + i)) if (num is not None and mslots is not None) else None
                exists = target_exists(tkey, t1)
                obj['portals'].append(dict(index=i, pos=a.get('pos'), target_raw=tgt, target_map_numeric=tnum, target_exists_in_mapdb=exists,
                                           raw_attrs=a, predicted_t1_instance='0x%08X' % inst if inst else None, status='K_STATIC'))
                if tgt and not exists:
                    issues['portal_target_not_in_MapDb'].append((r['key'], tgt))
            for i, a in enumerate(mf['reactors']):
                rid = int(a.get('reactorId', 0))
                inst = (0x70000000 | num << 12 | (n_npc + mslots + len(mf['portals']) + i)) if (num is not None and mslots is not None) else None
                obj['reactors'].append(dict(index=i, reactor_id=rid, in_t1_reactortable=rid in reactor_ids, pos=a.get('pos'), raw_attrs=a,
                                            predicted_t1_instance='0x%08X' % inst if inst else None, status='K_STATIC'))
                if rid not in reactor_ids:
                    issues['reactor_not_in_T1_ReactorTable'].append((r['key'], rid))
            for a in mf['breakables']:
                bid = int(a.get('breakableId', a.get('id', 0)) or 0)
                obj['breakables'].append(dict(raw_attrs=a, in_t1_breakabletable=bid in breakable_ids if bid else None))
            # capture checks per set
            for st in ('T1', 'T2'):
                cm = cap_by_map.get((st, num), {})
                if not cm:
                    continue
                if st == 'T1':
                    pn = {int(o['predicted_t1_instance'], 16): o for o in obj['npcs'] if o['predicted_t1_instance']}
                    ok = [(x['instance'] in pn and pn[x['instance']]['npc_id'] == x['npc_id']) for x in {x['instance']: x for x in cm.get('npc', [])}.values()]
                    rule_ok['npc'] = '%d/%d' % (sum(ok), len(ok)) if ok else None
                    pm = {int(o['predicted_t1_instance'], 16): o for o in obj['monster_points'] if o['predicted_t1_instance']}
                    capm = {x['instance']: x for x in cm.get('monster', [])}
                    okm = [(i_ in pm and x['monster_id'] in [c['monster_id'] for c in pm[i_]['candidates']]) for i_, x in capm.items()] if pm else []
                    rule_ok['monster'] = '%d/%d' % (sum(okm), len(okm)) if okm else ('UNKNOWN (1:N spawn)' if capm else None)
                    pp = {int(o['predicted_t1_instance'], 16): o for o in obj['portals'] if o['predicted_t1_instance']}
                    capp = {x['instance']: x for x in cm.get('portal', [])}
                    if not pp and capp:          # 1:N maps: portal indices follow the captured monster slot count (checked, LIKELY)
                        base = min(capp)
                        pp = {base + i: o for i, o in enumerate(obj['portals'])}
                    okp = [(i_ in pp and all(abs(a_ - b_) < 0.05 for a_, b_ in zip(x['pos'], [float(z) for z in pp[i_]['pos'].split()]))) for i_, x in capp.items()]
                    rule_ok['portal'] = '%d/%d (instance+pos)' % (sum(okp), len(okp)) if okp else None
                    pr = {int(o['predicted_t1_instance'], 16): o for o in obj['reactors'] if o['predicted_t1_instance']}
                    capr = {x['instance']: x for x in cm.get('reactor', [])}
                    if not pr and capr:
                        base = min(capr)
                        pr = {base + i: o for i, o in enumerate(obj['reactors'])}
                    okr = [(i_ in pr and pr[i_]['reactor_id'] == x['reactor_id'] and
                            all(abs(a_ - b_) < 0.05 for a_, b_ in zip(x['pos'][:2], [float(z) for z in pr[i_]['pos'].split()][:2]))) for i_, x in capr.items()]
                    rule_ok['reactor'] = '%d/%d (instance+id+pos)' % (sum(okr), len(okr)) if okr else None
        # static map -> npc -> quest (indirect, not a playable-path claim)
        mq = dict(start=sorted({q for o in obj['npcs'] if o['npc_in_t1'] for q in npcs[o['npc_id']]['quests']['start_b15']}),
                  report=sorted({q for o in obj['npcs'] if o['npc_in_t1'] for q in npcs[o['npc_id']]['quests']['report_b32']}))
        mon_ids = sorted({c['monster_id'] for p in obj['monster_points'] for c in p['candidates'] if c['in_t1']})
        chain = dict(skills=len({s['skill'] for m in mon_ids for s in (mons[m]['skills'] or [])}),
                     buffs=len({b for m in mon_ids for s in (mons[m]['skills'] or []) for b in (skills[s['skill']]['B_buffs']['srbuff_ids'] or [])}),
                     normal_drop_items=len({d['item'] for m in mon_ids for d in (mons[m]['normal_drops'] or [])}),
                     quest_items=len({e['item'] for q in mq['start'] + mq['report'] for e in (quests[q]['reward_items'] or []) + (quests[q]['accept_items'] or [])}))
        visits = {st: cap['visits'].get((st, num), 0) for st in ('T1', 'T2')} if num is not None else {}
        entry = dict(key=r['key'], map_id_numeric=num,
                     map_id_status='CONFIRMED (n1 captured)' if num in {m for (_, m) in cap['visits']} else ('LIKELY (n-group rule)' if num is not None else 'UNKNOWN (non-n group)'),
                     group=dict(id=r['group_id'], prefix=r['group_prefix'], raw_attrs=r['group_attrs']), raw_attrs=r['map_attrs'],
                     sources=dict(T1_MapDb=True, T2_MapDb=t2_same, K_MapDb=r['key'] in kkeys, K_map_file=mf['file'] if mf else None,
                                  K_map_file_sha256=mf['sha256'] if mf else None),
                     object_counts=mf['counts'] if mf else None, objects=obj,
                     capture=dict(visits=visits, npc_appear=len({x['instance'] for st in ('T1', 'T2') for x in cap_by_map.get((st, num), {}).get('npc', [])}),
                                  monster_appear_instances={st: len({x['instance'] for x in cap_by_map.get((st, num), {}).get('monster', [])}) for st in ('T1', 'T2')},
                                  instance_rule_checks_T1=rule_ok),
                     capture_status='CAPTURE_CONFIRMED' if any(visits.values()) else 'NOT_OBSERVED',
                     map_npc_quest_static=mq, map_monster_chain_static=chain)
        maps.append(entry)
        for o in obj['npcs']:
            npc_links.append(dict(map=r['key'], map_id=num, npc_id=o['npc_id'], index=o['index'], predicted_t1_instance=o['predicted_t1_instance'], status='K_STATIC'))
        for p in obj['monster_points']:
            for c in p['candidates']:
                mon_links.append(dict(map=r['key'], map_id=num, point=p['index'], monster_id=c['monster_id'], raw_attrs=c['raw_attrs'],
                                      point_attrs=p['raw_attrs'], status='K_STATIC'))
        for p in obj['portals']:
            portal_links.append(dict(source_map=r['key'], source_map_id=num, index=p['index'], target_raw=p['target_raw'],
                                     target_map_id=p['target_map_numeric'], predicted_t1_instance=p['predicted_t1_instance'], status='K_STATIC'))
        for p in obj['reactors']:
            reactor_links.append(dict(map=r['key'], map_id=num, index=p['index'], reactor_id=p['reactor_id'], predicted_t1_instance=p['predicted_t1_instance'], status='K_STATIC'))
        rows.append({'key': r['key'], 'map_id_numeric': num, 'group_prefix': r['group_prefix'], 'name': r['map_attrs'].get('name'),
                     'path': r['map_attrs'].get('path'), 'K_map_file': int(bool(mf)), 'K_MapDb': int(r['key'] in kkeys),
                     'npcs': len(obj['npcs']), 'monster_points': len(obj['monster_points']), 'portals': len(obj['portals']),
                     'reactors': len(obj['reactors']), 'breakables': len(obj['breakables']),
                     'other_objects': sum((mf['counts'] if mf else {}).get(t, 0) for t in ('MoRegion', 'MoPath', 'MoSound', 'MoDummy', 'MoTrampoline', 'MoProp')),
                     'T1_visits': visits.get('T1', ''), 'T2_visits': visits.get('T2', ''), 'capture_status': entry['capture_status'],
                     'rule_npc': rule_ok['npc'] or '', 'rule_monster': rule_ok['monster'] or '', 'rule_portal': rule_ok['portal'] or '', 'rule_reactor': rule_ok['reactor'] or '',
                     'static_start_quests': len(mq['start']), 'static_report_quests': len(mq['report']),
                     'raw_map_attrs': json.dumps(r['map_attrs'], ensure_ascii=False)})

    # portal graph: static edges vs captured transitions
    t1_trans = collections.Counter((x['set'], x['source_map'], x['dest_map']) for x in cap['transitions'])
    pred_portal = {(p['source_map_id'], int(p['predicted_t1_instance'], 16)): p for p in portal_links if p['predicted_t1_instance']}
    edges = collections.defaultdict(lambda: dict(static=0, captured=collections.Counter()))
    for p in portal_links:
        if p['source_map_id'] is not None and p['target_map_id'] is not None:
            edges[(p['source_map_id'], p['target_map_id'])]['static'] += 1
    for (st, s, d), n in t1_trans.items():
        edges[(s, d)]['captured'][st] += n
    graph = [dict(source=s, dest=d, static_portals=v['static'], captured=dict(v['captured']),
                  status='CAPTURE_CONFIRMED' if v['captured'] and v['static'] else ('CAPTURE_ONLY (no K portal)' if v['captured'] else 'STATIC (NOT_OBSERVED)'))
             for (s, d), v in sorted(edges.items())]
    # transitions: portal instance -> PdPortalAppear position (same session, same map) -> K portal with that position -> static target
    appear_pos = {(a['session'], a['map'], a['instance']): a['pos'] for a in cap['portal']}
    k_portals = collections.defaultdict(list)
    for m in maps:
        for o in m['objects']['portals']:
            k_portals[m['map_id_numeric']].append(o)
    trans_check = []
    for x in cap['transitions']:
        pos = appear_pos.get((x['session'], x['source_map'], int(x['portal_instance'], 16)))
        hit = [o for o in k_portals.get(x['source_map'], []) if pos and
               all(abs(a_ - b_) < 0.05 for a_, b_ in zip(pos, [float(z) for z in o['pos'].split()]))]
        tgt = hit[0]['target_map_numeric'] if len(hit) == 1 else None
        trans_check.append(dict(x, matched_by='PdPortalAppear position' if hit else None, static_target=tgt,
                                match=(tgt == x['dest_map']) if len(hit) == 1 else None))

    dump = lambda fn, o: json.dump(o, open(os.path.join(CAT, fn), 'w', encoding='utf-8'), ensure_ascii=False, indent=1, default=str)
    json.dump(dict(meta=dict(generated_by='tools/map_catalog.py', rows=len(maps), mapdb_T1_equals_T2=t2_same,
                             note='rows = T1 MapDb <Map> entries; objects from K map files (K_STATIC); capture per set'),
                   maps=maps), open(os.path.join(CAT, 'map-catalog.json'), 'w', encoding='utf-8'), ensure_ascii=False, default=str)
    with open(os.path.join(CAT, 'map-catalog.csv'), 'w', encoding='utf-8-sig', newline='') as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys())); w.writeheader(); w.writerows(rows)
    dump('map-field-definitions.json', dict(
        MapDb=dict(Map_attrs='raw attributes kept (id, name, path, rebirthMapId, openMapType, layer, variant, linkMapId, openMapFlagIdx, levelRange, '
                             'cannotMoveByWarpItem (and misspelled cannnotMoveByWarpItem / openMapTyle kept as in the data), town, mapBuffId)',
                   interpretation=dict(id='map id inside the group (n groups: numeric = group*256+id, CONFIRMED on captured maps 257-263)',
                                       name='display name (LIKELY)', path='map file path (CONFIRMED: K file at that path holds the NPCs/monsters/portals seen in T1)',
                                       others='UNKNOWN / not interpreted')),
        MoNpc=dict(npcId='NpcTable id (CONFIRMED)', pos='x y z (capture NPC pos = round(x*4), round(y*4): 50/50)', baseNiIdx='UNKNOWN'),
        MoMonster='see monster-field / monster-spawn-links (pos, spawnNumber*Pb, spawnVeteranPb, regenTime, idleMoveType; MonsterSpawn monsterId/minLevel/maxLevel/pb)',
        MoPortal=dict(targetMapId='destination map key (CONFIRMED on captured T1 transitions, see verify)', pos='x y z floats (capture PdPortalAppear floats equal)',
                      outNiIdx='UNKNOWN (arrival index?)', targetMapObjectId='UNKNOWN', portalType='UNKNOWN', others='raw'),
        MoReactor=dict(reactorId='ReactorTable id', pos='x y z (capture PdReactorAppear float pos)', orient='raw', scale='raw', heightOffset='raw', tag='raw'),
        rules=dict(npc_instance='0x70000000|map<<12|npc index', monster_instance='+ npc count + point index (single-spawn maps)',
                   portal_instance='+ npc count + monster slots + portal index (monster slots known only on single-spawn maps)',
                   reactor_instance='+ portals', status='checked per map in map-catalog (rule_*)')))
    dump('map-npc-links.json', dict(links=npc_links))
    dump('map-monster-links.json', dict(links=mon_links))
    dump('map-portal-links.json', dict(links=portal_links, graph=graph, transitions_vs_static=trans_check))
    dump('map-reactor-links.json', dict(links=reactor_links))
    dump('map-capture-links.json', dict(visits=[dict(set=s, map=m, count=n) for (s, m), n in sorted(cap['visits'].items(), key=str)],
                                        transitions=cap['transitions'], portal_appear=cap['portal'], reactor_appear=cap['reactor']))
    verify(t1, k, maps, dup_keys, dup_nums, issues, npc_links, mon_links, portal_links, reactor_links, graph, trans_check, cap, npcs, mons, files)


def verify(t1, k, maps, dup_keys, dup_nums, issues, npc_links, mon_links, portal_links, reactor_links, graph, trans_check, cap, npcs, mons, files):
    cross = load('cross-catalog-verify.json')
    n_maps = [m for m in maps if m['group']['prefix'] == 'n']
    # reproduce the NPC / Monster catalog subsets (n-group maps, T1 ids)
    npc_placements_n = sum(1 for m in n_maps for o in m['objects']['npcs'] if o['npc_in_t1'])
    mon_entries_n = sum(1 for m in n_maps for p in m['objects']['monster_points'] for c in p['candidates'] if c['in_t1'])
    cap_npc_in = collections.Counter(); cap_mon_in = collections.Counter()
    for st in ('T1', 'T2'):
        for x in {(y['instance'], y['npc_id'], y['map']): y for y in cap['npc'] if y['set'] == st}.values():
            kmaps = {m['map_id_numeric'] for m in n_maps for o in m['objects']['npcs'] if o['npc_id'] == x['npc_id']}
            cap_npc_in['%s:%s' % (st, x['map'] in kmaps)] += 1
        for mid, mp in {(y['monster_id'], y['map']) for y in cap['monster'] if y['set'] == st}:
            kmaps = {m['map_id_numeric'] for m in n_maps for p in m['objects']['monster_points'] for c in p['candidates'] if c['monster_id'] == mid}
            cap_mon_in['%s:%s' % (st, mp in kmaps)] += 1
    res = dict(rows=dict(t1_mapdb=len(t1), k_mapdb=len(k), catalog=len(maps), with_K_map_file=sum(1 for m in maps if m['sources']['K_map_file']),
                         n_group=len(n_maps), by_prefix=dict(collections.Counter(m['group']['prefix'] for m in maps)),
                         K_only_entries=sorted({x['key'] for x in k} - {x['key'] for x in t1})),
               duplicate_map_keys=dup_keys, duplicate_numeric_ids=dup_nums,
               totals=dict(npc_placements=len(npc_links), monster_points=sum(len(m['objects']['monster_points']) for m in maps),
                           monster_spawn_entries=len(mon_links), portals=len(portal_links), reactors=len(reactor_links),
                           breakables=sum(len(m['objects']['breakables']) for m in maps),
                           distinct_map_files=len([f for f in files.values() if f])),
               issues={k_: v[:30] for k_, v in issues.items()}, issue_counts={k_: len(v) for k_, v in issues.items()},
               reproduce=dict(npc_k_placements_n_group_T1_npcs=dict(now=npc_placements_n, cross_catalog=737),
                              monster_k_spawn_entries_n_group=dict(now=mon_entries_n, cross_catalog=11762),
                              npc_capture_map_in_K=dict(now=dict(cap_npc_in), cross_catalog=cross['capture']['npc_capture_map_in_K_placement']),
                              monster_capture_map_in_K=dict(now=dict(cap_mon_in), cross_catalog=cross['capture']['monster_capture_map_in_K_spawn'])),
               instance_rules_T1={m['key']: m['capture']['instance_rule_checks_T1'] for m in maps if any(m['capture']['instance_rule_checks_T1'].values())},
               portal_transitions_vs_static=collections.Counter('%s:%s' % (x['set'], x['match']) for x in trans_check),
               portal_graph=dict(edges=len(graph), status=dict(collections.Counter(g['status'] for g in graph))),
               capture=dict(maps_visited={st: sorted({m for (s, m) in cap['visits'] if s == st}) for st in ('T1', 'T2')},
                            capture_confirmed_rows=sum(1 for m in maps if m['capture_status'] == 'CAPTURE_CONFIRMED'),
                            not_observed_rows=sum(1 for m in maps if m['capture_status'] == 'NOT_OBSERVED')))
    json.dump(res, open(os.path.join(CAT, 'map-catalog-verify.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1, default=str)
    print(json.dumps(res, ensure_ascii=False, default=str)[:4000])


if __name__ == '__main__':
    main()
