"""Monster Catalog (Data Catalog stage 5) - MonsterTable + K map spawns + T1/T2 capture + Quest/Item links. Read-only.

Separate claims, never merged:
  STATIC_CONFIRMED  record/value exists in the T1 GameDb (MonsterTable)
  K_STATIC          spawn point read from a K (Korean official) map file - reference, not T1 data
  SPAWN_CONFIRMED   PcMonsterAppear of this monster seen in a T1/T2 capture (per set)
  NOT_OBSERVED      no capture evidence (not "does not spawn")
  QUEST_DROP (QuestTable b31)  vs  NORMAL_DROP (MonsterTable b31 drop list)  vs  PI_DROP (PiItemDrop objects in MonsterTable b31)
Monster id (3010001) and instance id (T1 0x70xxxxxx / T2 0x400000xx) are separate fields; instance -> monster only via
PcMonsterAppear. T1 and T2 instance numbering are recorded separately (not unified).

Inputs: analysis/dttb-json/T1/{MonsterTable,SkillTable,BuffTable,ItemTable}.json, analysis/dttb-json/T2/MonsterTable.json,
        analysis/dttb-json/MonsterTable.json (K), analysis/catalog/quest-catalog.json, item-catalog.json,
        extracted/T1/GameDb/@th/{MapDb,MonsterCardTable,CombatStatPresetDb}.bml.xml, extracted/official/GameDb/@kr/MonsterCardTable.bml.xml,
        extracted/official/Map/**.bml.xml (K map files), analysis/net/*/decoded.jsonl
Outputs (analysis/catalog/): monster-catalog.json/.csv, monster-field-definitions.json, monster-quest-links.json,
        monster-drop-links.json, monster-spawn-links.json, monster-capture-links.json, monster-catalog-verify.json

usage:  python tools/monster_catalog.py     (after quest_catalog.py)
"""
import collections, csv, glob, hashlib, json, os, re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
J = lambda *p: os.path.join(ROOT, *p)
CAT = J('analysis', 'catalog')
load = lambda p: json.load(open(p, encoding='utf-8'))
T1 = lambda t: {r['id']: r for r in load(J('analysis', 'dttb-json', 'T1', t + '.json'))}

EV = {
    'drops': 'b31 ends with [multiplier, count, (item, qty, rate)*count]; 1106/1668 monsters have it; every captured PdItemSpawn '
             'after a monster death is explained: NORMAL_DROP 23 (T1 16, T2 7), QUEST_DROP 15, money 24, unexplained 0',
    'skills': 'u64 (level<<32 | SkillTable id) inside b31; captured PdSkillCast by monster instances: skill in the monster\'s b31 7/7',
    'preset': 'b7 string = <Preset name> of CombatStatPresetDb (fighter, archer, little, eliteFighter, Minion, boss*, ...)',
    'scale': 'BML probabilities use "P" + value with 1048576 = 100 %: spawnNumber1Pb + spawnNumber2Pb = P786432 + P262144 = 1048576; '
             'MonsterSpawn pb P1048576 on single-monster points. b31 rates are raw ints of the same size - kept raw (scale LIKELY same)',
    'level': 'spawn level comes from the K map MonsterSpawn minLevel..maxLevel (captured T1 levels inside the range 410/410); '
             'b27 is close to it (3010022 b27=2, range 2-3) but its exact role is UNKNOWN',
    'hp': 'captured T1 appear HP == CombatStatPresetDb DefaultPreset[level].maxHp * Preset(b7).hpMultiplier 663/667 (3 lower = damaged, 1 higher)',
    'name': 'no name field in MonsterTable; names only from MonsterCardTable (101 cards, monsterId attribute)',
}
FIELDS = {
    'b2': ('monster_reference', 'UNKNOWN', 'values are MonsterTable ids (checked); meaning UNKNOWN'),
    'b7': ('combat_preset_name', 'CONFIRMED', 'preset + hp'),
    'b25': ('death_sound_path', 'LIKELY', 'paths ending in ...Die'),
    'b27': ('base_level', 'LIKELY', 'level'),
    'b31': ('skills_buffs_scripts_drops', 'CONFIRMED', 'drops + skills (sub-parts: drops CONFIRMED, skills CONFIRMED, buffs/PiItemDrop LIKELY, rest UNKNOWN)'),
    'b37': (None, 'UNKNOWN', '[x, n, values...]; some values are map ids but captured maps are listed only 12/24 -> not a spawn map list'),
    'b33': (None, 'UNKNOWN', 'list with ItemTable ids, 15 records'),
}


def mapdb():
    t = open(J('extracted', 'T1', 'GameDb', '@th', 'MapDb.bml.xml'), encoding='utf-8').read()
    out = {}
    for gm in re.finditer(r'<MapGroup id="n(\d+)"[^>]*>(.*?)</MapGroup>', t, re.S):
        for m in re.finditer(r'<Map id="(\d+)" name="([^"]*)" path="([^"]*)"', gm.group(2)):
            out[int(gm.group(1)) * 256 + int(m.group(1))] = (m.group(3), m.group(2))
    return out


def k_spawns(maps):
    """K map files: MoMonster points in file order, with MonsterSpawn candidates (raw P values kept)."""
    out = []
    for mid, (path, name) in sorted(maps.items()):
        p = J('extracted', 'official', path + '.bml.xml')
        if not os.path.exists(p):
            continue
        x = open(p, encoding='utf-8', errors='replace').read()
        n_npc = len(re.findall(r'<MoNpc\b', x))
        for idx, (attrs, body) in enumerate(re.findall(r'<MoMonster\b([^>]*)>(.*?)</MoMonster>', x, re.S)):
            a = dict(re.findall(r'(\w+)="([^"]*)"', attrs))
            cands = []
            for ms in re.findall(r'<MonsterSpawn\b([^>]*)/?>', body):      # attribute order differs between files
                ma = dict(re.findall(r'(\w+)="([^"]*)"', ms))
                if 'monsterId' in ma:
                    cands.append(dict(monster_id=int(ma['monsterId']), pb_raw=ma.get('pb'),
                                      other_attrs={k: v for k, v in ma.items() if k not in ('monsterId', 'pb')} or None))
            out.append(dict(map=mid, map_path=path, map_name=name, point_index=idx, npc_count=n_npc,
                            pos=[float(v) for v in a.get('pos', '0 0 0').split()], regen_time_raw=a.get('regenTime'),
                            spawn_number_pb_raw={k: v for k, v in a.items() if k.startswith('spawnNumber')},
                            veteran_pb_raw=a.get('spawnVeteranPb'), idle_move=a.get('idleMoveType'), candidates=cands,
                            status='K_STATIC'))
    return out


def parse_b31(v, items, skills, buffs):
    """returns dict(normal_drops, multiplier_raw, skills, buffs, pi_drops, parse_status)."""
    drops, mult = [], None
    for c in range(1, 80):
        p = len(v) - 1 - 3 * c
        if p < 2:
            break
        if v[p] == c and all(isinstance(v[p + 1 + 3 * j], int) and v[p + 1 + 3 * j] in items for j in range(c)):
            drops = [dict(item=v[p + 1 + 3 * j], qty=v[p + 2 + 3 * j], rate_raw=v[p + 3 + 3 * j]) for j in range(c)]
            mult = v[p - 1]
            break
    sk = [dict(skill=x & 0xffffffff, level=x >> 32) for x in v if isinstance(x, int) and not isinstance(x, bool)
          and x >> 32 and (x & 0xffffffff) in skills]
    bf = sorted({x for x in v if isinstance(x, int) and not isinstance(x, bool) and x in buffs})
    pi, quest = [], None
    for x in v:
        if isinstance(x, dict) and x.get('@') == 'PiQuestFilter':
            quest = x['v'][4] if len(x['v']) > 4 else None
        if isinstance(x, dict) and x.get('@') == 'PiItemDrop':
            pi.append(dict(item=x['v'][3], qty=x['v'][4] if len(x['v']) > 4 else None, quest_filter=quest, raw=x['v']))
            quest = None
    return dict(normal_drops=drops, multiplier_raw=mult, skills=sk, buffs=bf, pi_drops=pi)


def card_names(path):
    if not os.path.exists(path):
        return {}
    t = open(path, encoding='utf-8', errors='replace').read()
    return {int(m): n for n, m in re.findall(r'<MonsterCard id="\d+" name="([^"]*)" monsterId="(\d+)"', t)}


def captures(mon_ids):
    """per set: appear / death / drop / skill cast / damage events; instance -> monster only from PcMonsterAppear."""
    ev = collections.defaultdict(list)
    conflicts = []
    for f in sorted(glob.glob(J('analysis', 'net', '*', 'decoded.jsonl'))):
        sess = os.path.basename(os.path.dirname(f)); cset = sess[:2]
        mon, cur, last = {}, None, None
        for line in open(f, encoding='utf-8'):
            e = json.loads(line)
            if e.get('ev') != 'pkt' or not e.get('fields'):
                continue
            c, v = e['cls'], e['fields'].get('v')
            if not isinstance(v, list) or not v:
                continue
            base = dict(set=cset, session=sess, t=e['t'], map=cur)
            if c == 'PdChaMoveZone' and isinstance(v[1], int):
                cur = v[1]
            elif c == 'PcMonsterAppear':
                if v[0] in mon and mon[v[0]] != v[1]:
                    conflicts.append((sess, hex(v[0]), mon[v[0]], v[1]))
                mon[v[0]] = v[1]
                ev[v[1]].append(dict(base, kind='appear', instance='0x%08X' % v[0], stat_mask=v[3], appear_raw=v[4:]))
            elif c == 'PdIntelChangeState' and isinstance(v[0], str):
                inst = int.from_bytes(bytes.fromhex(v[0])[:4], 'little')
                if inst in mon:
                    last = (e['t'], inst)
                    ev[mon[inst]].append(dict(base, kind='state_change(death)', instance='0x%08X' % inst))
            elif c == 'PdItemSpawn' and isinstance(v[1], int):
                if last and e['t'] - last[0] < 500:
                    ev[mon[last[1]]].append(dict(base, kind='drop_spawn', instance='0x%08X' % last[1], item=v[1], raw=v))
            elif c == 'PdSkillCast' and len(v) > 3 and v[2] in mon and isinstance(v[3], int):
                ev[mon[v[2]]].append(dict(base, kind='skill_cast', instance='0x%08X' % v[2], skill=v[3] & 0xffffffff, level=v[3] >> 32))
            elif c == 'PdStatArchive' and len(v) > 2 and v[2] in mon:
                ev[mon[v[2]]].append(dict(base, kind='stat_update(damage/hp)', instance='0x%08X' % v[2], raw=v[3:]))
            elif c == 'PcZoRemove' and isinstance(v[0], int) and (v[0] & 0xffffffff) in mon:
                ev[mon[v[0] & 0xffffffff]].append(dict(base, kind='remove', instance='0x%08X' % (v[0] & 0xffffffff)))
    return ev, conflicts


def main():
    M, S, B, I = T1('MonsterTable'), T1('SkillTable'), T1('BuffTable'), T1('ItemTable')
    m2 = {r['id']: r for r in load(J('analysis', 'dttb-json', 'T2', 'MonsterTable.json'))}
    mk = {r['id'] for r in load(J('analysis', 'dttb-json', 'MonsterTable.json'))}
    names_t1 = card_names(J('extracted', 'T1', 'GameDb', '@th', 'MonsterCardTable.bml.xml'))
    names_k = card_names(J('extracted', 'official', 'GameDb', '@kr', 'MonsterCardTable.bml.xml'))
    presets = dict(re.findall(r'<Preset name="([^"]*)" hpMultiplier="([^"]*)"',
                              open(J('extracted', 'T1', 'GameDb', '@th', 'CombatStatPresetDb.bml.xml'), encoding='utf-8').read()))
    items = {x['item_id']: x for x in load(J(CAT, 'item-catalog.json'))['items']}
    quests = load(J(CAT, 'quest-catalog.json'))['quests']
    maps = mapdb()
    spawns = k_spawns(maps)
    ev, conflicts = captures(set(M))
    issues = collections.defaultdict(list)

    # quest links (from Quest Catalog)
    qlinks = []
    for q in quests:
        for k, m in enumerate(q['missions'] or []):
            if m['kind'] == 0:
                qlinks.append(dict(quest=q['quest_id'], role='mission_kill', mission=k, monster=m['target'], count=m.get('count'),
                                   monster_exists=m['target'] in M, observed_final=m.get('observed_final')))
        for d in q['drops'] or []:
            qlinks.append(dict(quest=q['quest_id'], role='quest_drop_source', source_kind=d['kind'], monster=d['source'], item=d['item'],
                               count=d['count'], rate_raw=d['rate_raw'], monster_exists=(d['source'] in M) if d['kind'] == 0 else None,
                               item_exists=d['item'] in items))
    for l in qlinks:
        if l.get('monster_exists') is False:
            issues['quest_monster_missing'].append(l)
        if l.get('item_exists') is False:
            issues['quest_drop_item_missing'].append(l)
    q_by_mon = collections.defaultdict(list)
    for l in qlinks:
        q_by_mon[l['monster']].append(l)

    # per monster
    mons, rows, drop_links, spawn_links, cap_links = [], [], [], [], []
    sp_by = collections.defaultdict(list)
    for s in spawns:
        for c in s['candidates']:
            sp_by[c['monster_id']].append(s)
    drops_ok = collections.Counter()
    for mid, r in sorted(M.items()):
        raw = {k: v for k, v in r.items() if k != 'id'}
        b31 = parse_b31(r['b31'], I, S, B)
        for d in b31['normal_drops']:
            if d['item'] not in items:
                issues['normal_drop_item_missing'].append((mid, d['item']))
        for d in b31['pi_drops']:
            if d['item'] not in items:
                issues['pi_drop_item_missing'].append((mid, d['item']))
        if 'b2' in r and r['b2'] not in M:
            issues['b2_not_monster'].append((mid, r['b2']))
        evs = ev.get(mid, [])
        qd_items = {l['item'] for l in q_by_mon.get(mid, []) if l['role'] == 'quest_drop_source'}
        nd_items = {d['item'] for d in b31['normal_drops']}
        pi_items = {d['item'] for d in b31['pi_drops']}
        obs_drops = []
        for x in evs:
            if x['kind'] == 'drop_spawn':
                cls = 'MONEY' if x['item'] == 0 else 'NORMAL_DROP' if x['item'] in nd_items else 'QUEST_DROP' if x['item'] in qd_items \
                    else 'PI_DROP' if x['item'] in pi_items else 'UNEXPLAINED'
                drops_ok[(x['set'], cls)] += 1
                obs_drops.append(dict(set=x['set'], session=x['session'], t=x['t'], item=x['item'], classified=cls))
        sk_ids = {s_['skill'] for s_ in b31['skills']}
        casts = [x for x in evs if x['kind'] == 'skill_cast']
        for x in casts:
            if x['skill'] not in sk_ids:
                issues['cast_skill_not_in_b31'].append((mid, x['skill']))
        sets_seen = sorted({x['set'] for x in evs if x['kind'] == 'appear'})
        cap_maps = sorted({(x['set'], x['map']) for x in evs if x['kind'] == 'appear'})
        preset = r.get('b7') if isinstance(r.get('b7'), str) else (r['b7'][0] if isinstance(r.get('b7'), list) else None)
        m = dict(monster_id=mid, id_group=mid // 10000,
                 names=dict(card_name_t1=names_t1.get(mid), card_name_k=names_k.get(mid),
                            name_status='LIKELY (MonsterCardTable name)' if mid in names_t1 or mid in names_k else 'UNKNOWN (no name source)'),
                 t1_exists=True, t2_exists=mid in m2, k_exists=mid in mk, static_status='STATIC_CONFIRMED', raw=raw,
                 combat_preset=dict(raw_field='b7', raw_value=r.get('b7'), preset=preset, preset_found=preset in presets,
                                    hp_multiplier_raw=presets.get(preset), status='CONFIRMED' if preset in presets else 'UNKNOWN'),
                 base_level=dict(raw_field='b27', raw_value=r.get('b27'), status='LIKELY') if 'b27' in r else None,
                 skills=[dict(s_, raw_field='b31', status='CONFIRMED (structure)', observed=any(x['skill'] == s_['skill'] for x in casts)) for s_ in b31['skills']] or None,
                 buffs=[dict(buff=b_, raw_field='b31', status='LIKELY') for b_ in b31['buffs']] or None,
                 normal_drops=[dict(d, drop_type='NORMAL_DROP', raw_field='b31', status='CONFIRMED', rate_note='raw (scale LIKELY 1048576 = 100 %)',
                                    item_class=((items.get(d['item']) or {}).get('classification', {}).get('item_class') or {}).get('decoded'),
                                    item_korean=(items.get(d['item']) or {}).get('names', {}).get('korean_name')) for d in b31['normal_drops']] or None,
                 drop_multiplier_raw=b31['multiplier_raw'],
                 pi_drops=[dict(d, drop_type='PI_DROP', status='LIKELY') for d in b31['pi_drops']] or None,
                 quest_links=q_by_mon.get(mid) or None,
                 k_spawn_points=[dict(map=s_['map'], map_path=s_['map_path'], point_index=s_['point_index'], pos=s_['pos'],
                                      regen_time_raw=s_['regen_time_raw'], status='K_STATIC') for s_ in sp_by.get(mid, [])] or None,
                 capture=dict(sets=sets_seen, maps=['%s:%s' % x for x in cap_maps],
                              counts={k: n for k, n in collections.Counter('%s:%s' % (x['set'], x['kind']) for x in evs).items()},
                              drops=obs_drops or None),
                 spawn_status={st: ('SPAWN_CONFIRMED' if st in sets_seen else 'NOT_OBSERVED') for st in ('T1', 'T2')})
        mons.append(m)
        for d in m['normal_drops'] or []:
            drop_links.append(dict(monster=mid, **{k: d[k] for k in ('item', 'qty', 'rate_raw', 'drop_type', 'status')},
                                   observed=[o for o in obs_drops if o['item'] == d['item']] or 'NOT_OBSERVED'))
        for d in m['pi_drops'] or []:
            drop_links.append(dict(monster=mid, item=d['item'], qty=d['qty'], quest_filter=d['quest_filter'], drop_type='PI_DROP', status='LIKELY',
                                   observed=[o for o in obs_drops if o['item'] == d['item']] or 'NOT_OBSERVED'))
        for l in q_by_mon.get(mid, []):
            if l['role'] == 'quest_drop_source':
                drop_links.append(dict(monster=mid, item=l['item'], qty=l['count'], rate_raw=l['rate_raw'], quest=l['quest'], drop_type='QUEST_DROP',
                                       status='CONFIRMED', observed=[o for o in obs_drops if o['item'] == l['item']] or 'NOT_OBSERVED'))
        rows.append({'monster_id': mid, 'card_name_k': names_k.get(mid), 'card_name_t1': names_t1.get(mid), 't1_exists': 1,
                     't2_exists': int(mid in m2), 'static_status': 'STATIC_CONFIRMED', 'b7_preset': preset, 'b27_base_level': r.get('b27'),
                     'skills': ';'.join('%d:%d' % (s_['skill'], s_['level']) for s_ in b31['skills']),
                     'normal_drops': ';'.join('%d x%d r%d' % (d['item'], d['qty'], d['rate_raw']) for d in b31['normal_drops']),
                     'pi_drops': ';'.join(str(d['item']) for d in b31['pi_drops']),
                     'quest_missions': ';'.join(str(l['quest']) for l in q_by_mon.get(mid, []) if l['role'] == 'mission_kill'),
                     'quest_drops': ';'.join('%d:%d' % (l['quest'], l['item']) for l in q_by_mon.get(mid, []) if l['role'] == 'quest_drop_source'),
                     'k_spawn_maps': ';'.join(sorted({str(s_['map']) for s_ in sp_by.get(mid, [])})),
                     't1_spawn': m['spawn_status']['T1'], 't2_spawn': m['spawn_status']['T2'], 'capture_maps': ';'.join(m['capture']['maps']),
                     'capture_counts': ';'.join('%s=%d' % kv for kv in sorted(m['capture']['counts'].items())),
                     **{b: (json.dumps(raw[b], ensure_ascii=False) if b in raw else '') for b in ['b%d' % i for i in range(38)]}})

    # spawn links: K points + rule check against T1 captures (only maps whose points are all single-spawn)
    cap_inst = {}
    for mid, evs in ev.items():
        for x in evs:
            if x['kind'] == 'appear' and x['set'] == 'T1':
                cap_inst.setdefault((x['map'], int(x['instance'], 16)), mid)
    rule_by_map = {}
    for mp in sorted({s['map'] for s in spawns}):
        pts = [s for s in spawns if s['map'] == mp]
        single = all(set(s['spawn_number_pb_raw']) <= {'spawnNumber1Pb'} for s in pts)
        checked = match = 0
        for s in pts:
            inst = 0x70000000 | mp << 12 | (s['npc_count'] + s['point_index'])
            s['predicted_t1_instance'] = '0x%08X' % inst if single else None
            if single and (mp, inst) in cap_inst:
                checked += 1; match += cap_inst[(mp, inst)] in [c['monster_id'] for c in s['candidates']]
        t1n = len({k for k in cap_inst if k[0] == mp})
        if t1n:
            rule_by_map[mp] = dict(points=len(pts), single_spawn_points_only=single, t1_captured_instances=t1n, checked=checked, match=match)
    spawn_links = dict(rule='T1 instance = 0x70000000 | map<<12 | (npc count + MoMonster index) - applied only where every point spawns 1 monster',
                       rule_check_by_map=rule_by_map, points=spawns)
    for mid, evs in ev.items():
        for x in evs:
            cap_links.append(dict(monster=mid, **{k: x[k] for k in ('set', 'session', 't', 'map', 'kind', 'instance')},
                                  **{k: x[k] for k in ('item', 'skill', 'level') if k in x}))
    inst_patterns = collections.defaultdict(set)
    for l in cap_links:
        inst_patterns[l['set']].add(l['instance'][:6])

    dump = lambda fn, o: json.dump(o, open(os.path.join(CAT, fn), 'w', encoding='utf-8'), ensure_ascii=False, indent=1, default=str)
    fdefs = {}
    for i in range(38):
        b = 'b%d' % i
        vals = [r[b] for r in M.values() if b in r]
        interp, st, e_ = FIELDS.get(b, (None, 'UNKNOWN', ''))
        fdefs[b] = dict(raw_field=b, interpreted_field=interp, status=st if vals else 'ABSENT', evidence=' | '.join(EV.get(x.strip(), x.strip()) for x in e_.split('+')) if vals else
                        'never present in T1 MonsterTable', filled=len(vals), types=dict(collections.Counter(type(v).__name__ for v in vals)),
                        distinct=len({json.dumps(v, ensure_ascii=False) for v in vals}))
    fdefs['_b31_parts'] = dict(normal_drops=EV['drops'], skills=EV['skills'], buffs='ints that are BuffTable ids (LIKELY)',
                               pi_drops='PiItemDrop objects, preceded by PiQuestFilter(quest) (LIKELY conditional drop)',
                               multiplier='value before the drop count (1065353216 = 1.0f in 1078) - UNKNOWN',
                               probability_scale='LIKELY (strong static evidence): rate_raw / 2^20 in 0..1 - max 1048576, none above 2^20; '
                                                 '432/432 quest-drop rates = floor(short decimal * 2^20); K map spawnNumber1..4Pb (P values) sum to '
                                                 '2^20 +-3 at 9,612/9,814 spawn points (drop-table-analysis.json)',
                               probability_semantics='UNKNOWN: 57/1,106 monsters have normal-drop rates summing above 1.0 (not one distribution); '
                                                     'independent roll per entry, multiplier use and the runtime formula are not established; '
                                                     'rates are kept raw and never converted to %',
                               relation_to_world_drop='b31 = Monster-ID keyed normal / script (PiItemDrop) drop system. The World Drop system '
                                                      '(GameConstDbLocal, rank / map group / difficulty / level) is separate: world-drop-catalog.json. '
                                                      'Item overlap world-drop pool vs b31 normal drops = 0, vs quest drops = 0 (STATIC_CONFIRMED). '
                                                      'GameConstDb monsterEv_money 0.4 / monsterEv_worldDrop 0.3 / monsterEv_monsterDrop 0.3: runtime roll '
                                                      'sequence UNKNOWN. This field interpretation is unchanged.')
    fdefs['_provenance'] = dict(source='T1 Thai GameDb (pk_24460834.chi -> GameDb/@th/MonsterTable.dttb, extracted/T1 2026-09-29 02:07, '
                                       'unchanged by the 22:43 patch)',
                                available_but_unused=['T1 GameDb/@jp', 'T1 GameDb/@kr', 'T1 GameDb/@us'],
                                k='K MonsterTable = reference only; K-only rows are data found only in K (not interpreted as service content)')
    fdefs['_evidence_rules'] = EV
    fdefs['_instance_patterns'] = {k: sorted(v) for k, v in inst_patterns.items()}
    dump('monster-field-definitions.json', fdefs)
    dump('monster-quest-links.json', dict(note='from quest-catalog.json (QuestTable b30 kind 0, b31)', links=qlinks))
    dump('monster-drop-links.json', dict(types=dict(NORMAL_DROP='MonsterTable b31 tail list', QUEST_DROP='QuestTable b31',
                                                    PI_DROP='PiItemDrop objects in MonsterTable b31'), links=drop_links))
    dump('monster-spawn-links.json', spawn_links)
    dump('monster-capture-links.json', dict(instance_patterns={k: sorted(v) for k, v in inst_patterns.items()},
                                            note='T1 instances 0x70xxxxxx (map-based), T2 0x400000xx - kept separate', events=cap_links))
    sha = lambda p: hashlib.sha256(open(p, 'rb').read()).hexdigest()
    json.dump(dict(meta=dict(generated_by='tools/monster_catalog.py', records=len(mons),
                             monstertable_dttb_sha256=dict(T1=sha(J('extracted', 'T1', 'GameDb', '@th', 'MonsterTable.dttb')),
                                                           T2=sha(J('extracted', 'T2', 'GameDb', '@th', 'MonsterTable.dttb')))),
                   monsters=mons), open(os.path.join(CAT, 'monster-catalog.json'), 'w', encoding='utf-8'), ensure_ascii=False, default=str)
    with open(os.path.join(CAT, 'monster-catalog.csv'), 'w', encoding='utf-8-sig', newline='') as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys())); w.writeheader(); w.writerows(rows)
    print('monsters', len(mons))
    verify(M, m2, mons, issues, conflicts, drops_ok, rule_by_map, qlinks, items)


def verify(M, m2, mons, issues, conflicts, drops_ok, rule_by_map, qlinks, items):
    orig = {k: {a: b for a, b in r.items() if a != 'id'} for k, r in M.items()}
    res = dict(rows=dict(catalog=len(mons), monstertable=len(M)), duplicate_ids=len(mons) - len({m['monster_id'] for m in mons}),
               json_roundtrip_mismatch=sum(1 for m in mons if m['raw'] != orig[m['monster_id']]))
    n = bad = 0
    with open(os.path.join(CAT, 'monster-catalog.csv'), encoding='utf-8-sig') as f:
        for row in csv.DictReader(f):
            n += 1
            back = {b: json.loads(row[b]) for b in ['b%d' % i for i in range(38)] if row[b] != ''}
            bad += back != orig[int(row['monster_id'])]
    res.update(csv_rows=n, csv_roundtrip_mismatch=bad,
               t1_equals_t2=sorted(json.dumps(r, sort_keys=True) for r in M.values()) == sorted(json.dumps(r, sort_keys=True) for r in m2.values()),
               issues={k: v[:20] for k, v in issues.items()}, issue_counts={k: len(v) for k, v in issues.items()},
               instance_to_monster_conflicts=conflicts, captured_drop_classification={'%s:%s' % k: v for k, v in drops_ok.items()},
               spawn_rule_by_map=rule_by_map)
    res['quest_links'] = dict(mission_kill=sum(1 for l in qlinks if l['role'] == 'mission_kill'),
                              quest_drop=sum(1 for l in qlinks if l['role'] == 'quest_drop_source'),
                              monster_missing=sum(1 for l in qlinks if l.get('monster_exists') is False),
                              item_missing=sum(1 for l in qlinks if l.get('item_exists') is False))
    # bidirectional: every quest link appears on the monster record; every monster normal drop item is in the item catalog
    mq = {(l['quest'], l['role'], l['monster']) for m in mons for l in (m['quest_links'] or [])}
    mon_links = [l for l in qlinks if l['role'] == 'mission_kill' or l.get('source_kind') == 0]
    res['quest_links_on_monster_records'] = dict(monster_kind_links=len(mon_links),
                                                 found_on_monster_record=sum(1 for l in mon_links if (l['quest'], l['role'], l['monster']) in mq),
                                                 non_monster_sources_kind1=len(qlinks) - len(mon_links))
    res['status_separation'] = dict(
        spawn_confirmed_without_appear=sum(1 for m in mons for st, v in m['spawn_status'].items()
                                          if v == 'SPAWN_CONFIRMED' and not any(k.startswith(st + ':appear') for k in m['capture']['counts'])),
        k_static_marked_other=sum(1 for m in mons for p in (m['k_spawn_points'] or []) if p['status'] != 'K_STATIC'))
    res.update(combat_checks(M))
    json.dump(res, open(os.path.join(CAT, 'monster-catalog-verify.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1, default=str)
    print('verify:', json.dumps(res, ensure_ascii=False, default=str)[:3000])


def combat_checks(M):
    """captured PcMonsterAppear (stat mask 07..04: appear_raw[3] = level, [4] = hp) against
    (a) K map MonsterSpawn minLevel..maxLevel at the predicted spawn point (single-spawn maps only) and
    (b) CombatStatPresetDb DefaultPreset[level].maxHp * Preset(b7).hpMultiplier. T1 and T2 counted separately."""
    t = open(J('extracted', 'T1', 'GameDb', '@th', 'CombatStatPresetDb.bml.xml'), encoding='utf-8').read()
    hp = [int(x) for x in re.findall(r'<CombatStat maxHp="(\d+)"', re.search(r'<DefaultPreset>(.*?)</DefaultPreset>', t, re.S).group(1))]
    mult = {n: float(m) for n, m in re.findall(r'<Preset name="([^"]*)" hpMultiplier="([^"]*)"', t)}
    sp = load(os.path.join(CAT, 'monster-spawn-links.json'))['points']
    pred = {(p['map'], int(p['predicted_t1_instance'], 16)): p for p in sp if p.get('predicted_t1_instance')}
    lvl, hpc = collections.Counter(), collections.Counter()
    for f in sorted(glob.glob(J('analysis', 'net', '*', 'decoded.jsonl'))):
        cset = os.path.basename(os.path.dirname(f))[:2]; cur = None
        for line in open(f, encoding='utf-8'):
            e = json.loads(line)
            if e.get('ev') != 'pkt' or not e.get('fields'):
                continue
            v = e['fields'].get('v')
            if e['cls'] == 'PdChaMoveZone' and v:
                cur = v[1]
            if e['cls'] != 'PcMonsterAppear' or not v:
                continue
            lv, h = v[7], v[8]
            p = pred.get((cur, v[0])) if cset == 'T1' else None
            if p:
                c = [x for x in p['candidates'] if x['monster_id'] == v[1]]
                oa = (c[0].get('other_attrs') or {}) if c else {}
                lvl['%s:%s' % (cset, (int(oa['minLevel']) <= lv <= int(oa['maxLevel'])) if 'minLevel' in oa else 'no_level_attrs')] += 1
            b7 = M[v[1]]['b7'] if isinstance(M[v[1]]['b7'], str) else M[v[1]]['b7'][0]
            if 0 < lv <= len(hp):
                exp = round(hp[lv - 1] * mult.get(b7, 1))
                hpc['%s:%s' % (cset, 'hp==max' if h == exp else 'hp<max(damaged?)' if h < exp else 'hp>max(ANOMALY/UNKNOWN)')] += 1
            else:
                hpc['%s:level_value_outside_preset_table' % cset] += 1
    return dict(appear_level_in_k_spawn_range=dict(lvl), appear_hp_vs_preset_formula=dict(hpc))


if __name__ == '__main__':
    main()
