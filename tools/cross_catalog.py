"""Cross-Catalog Validation (Data Catalog stage 7) - reference integrity between the Item / Skill / Buff / Monster / Quest /
NPC / Map catalogs and T1/T2 separation. Read-only: no catalog is rewritten, no meaning is promoted.

Each relation is built from BOTH sides where two catalogs hold it (e.g. Item catalog raw b28 vs Skill catalog F_item users) and the
two sides are compared. Broken reference = target id absent from the target table/catalog. Not observed != error.

Classification used: CONFIRMED / LIKELY / UNKNOWN / ANOMALY / NOT_OBSERVED / BROKEN_REFERENCE / DUPLICATE / SOURCE_MISMATCH
(relation status = the status the source catalog already gave; nothing is upgraded here).

Inputs: analysis/catalog/{item,npc,quest,monster,skill}-catalog.json and their link/verify files, npc-services.json,
        npc-shop-links.json, monster-spawn-links.json, skill-capture-links.json, analysis/dttb-json/T1/BuffTable.json
Outputs: analysis/catalog/cross-catalog-links.json, cross-catalog-verify.json, cross-catalog-summary.csv

usage:  python tools/cross_catalog.py      (after all catalog tools)
"""
import collections, csv, json, os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CAT = os.path.join(ROOT, 'analysis', 'catalog')
load = lambda fn: json.load(open(os.path.join(CAT, fn), encoding='utf-8'))
CONFIRMED_SERVICES = {0x02, 0x09, 0x0E, 0x10, 0x16, 0x21, 0x33}
PREVIOUS = {  # values reported by the individual catalog steps (to detect changes)
    'item_skill_bidirectional': 787, 'monster_skill_bidirectional': 3481, 'quest_monster_links_on_monster': 613,
    'npc_shop_entries': 5545, 'npc_shop_distinct_items': 1709, 'quest_drop_capture_match': 15, 'monster_cast_in_b31': 7,
    'npc_instance_rule': 50, 'monster_instance_rule_single_spawn': 109, 'quest_start_npc_t1': 8, 'quest_report_npc_t1': 7,
}


def rel(name, rows, forward, reverse=None, status=None, note=None):
    """summary of one relation: forward = set of (src, dst) from side A, reverse = set from side B (or None)."""
    out = dict(relation=name, source_status=status, note=note, references=len(forward),
               broken=[r for r in rows if r.get('broken')][:50], broken_count=sum(1 for r in rows if r.get('broken')))
    if reverse is not None:
        out.update(reverse_references=len(reverse), bidirectional=len(forward & reverse),
                   only_forward=sorted(forward - reverse)[:30], only_forward_count=len(forward - reverse),
                   only_reverse=sorted(reverse - forward)[:30], only_reverse_count=len(reverse - forward))
    return out


def main():
    items = {x['item_id']: x for x in load('item-catalog.json')['items']}
    npcs = {x['npc_id']: x for x in load('npc-catalog.json')['npcs']}
    quests = {x['quest_id']: x for x in load('quest-catalog.json')['quests']}
    mons = {x['monster_id']: x for x in load('monster-catalog.json')['monsters']}
    skills = {x['skill_id']: x for x in load('skill-catalog.json')['skills']}
    buffs = {r['id'] for r in json.load(open(os.path.join(ROOT, 'analysis', 'dttb-json', 'T1', 'BuffTable.json'), encoding='utf-8'))}
    services = {s['value']: s for s in load('npc-services.json')['services']}
    shops = load('npc-shop-links.json')['shops']
    spawn = load('monster-spawn-links.json')
    scap = load('skill-capture-links.json')['events']
    verifies = {n: load(n + '-catalog-verify.json') for n in ('item', 'npc', 'quest', 'monster', 'skill')}
    R, links = [], collections.defaultdict(list)

    # ---- Item -> Skill (Item catalog raw b28) vs Skill catalog F_item users
    fw = {(i, x['raw']['b28']) for i, x in items.items() if 'b28' in x['raw']}
    rv = {(u['item'], s) for s, x in skills.items() for u in (x['F_item']['users_b28'] or [])}
    rows = [dict(item=i, skill=s, broken=s not in skills) for i, s in fw]
    links['Item->Skill'] = rows
    R.append(rel('Item->Skill (ItemTable b28)', rows, fw, rv, 'CONFIRMED'))
    # capture: item catalog observed skill_activation vs skill catalog F:item_use
    obs_item_skill = collections.Counter()
    for i, x in items.items():
        for o in x['observed']:
            if o['usage'] == 'skill_activation':
                obs_item_skill['%s:%s' % (o['set'], o['status'])] += 1

    # ---- Item <-> Quest (Item catalog xref QuestTable.* vs Quest catalog lists)
    role_map = {'b26': 'accept', 'b37': 'reward', 'b38': 'b38'}
    fw_iq = {(x['record'], role_map[x['field']], i) for i, it in items.items() for x in it['xref'] if x['table'] == 'QuestTable'}
    rv_iq = set()
    for q, x in quests.items():
        for role, lst in (('accept', x['accept_items']), ('reward', x['reward_items']), ('b38', x['b38_items'])):
            for e in lst or []:
                rv_iq.add((q, role, e['item']))
    rows = [dict(quest=q, role=r_, item=i, broken=(i not in items) or (q not in quests)) for q, r_, i in rv_iq]
    links['Quest->Item'] = rows
    R.append(rel('Quest->Item (b26 accept / b37 reward / b38) vs Item xref', rows, rv_iq, fw_iq, 'b26/b37 CONFIRMED, b38 UNKNOWN'))
    qd = {(q, e['item']) for q, x in quests.items() for e in x['drops'] or []}
    mt = {(q, m['target']) for q, x in quests.items() for m in x['missions'] or [] if m['kind'] == 2}
    rows = [dict(quest=q, item=i, role='quest_drop', broken=i not in items) for q, i in qd] + \
           [dict(quest=q, item=i, role='mission_collect', broken=i not in items) for q, i in mt]
    links['Quest->Item (drop/mission)'] = rows
    R.append(rel('Quest->Item (b31 quest drop)', [r for r in rows if r['role'] == 'quest_drop'], qd, None, 'CONFIRMED'))
    R.append(rel('Quest->Item (b30 kind 2 collect mission)', [r for r in rows if r['role'] == 'mission_collect'], mt, None, 'CONFIRMED'))
    # capture: quest accept/report answer items vs static
    cap_q_items = collections.Counter()
    for q, x in quests.items():
        o = x['observed']
        if o['accept_answer_items'] and x['accept_items']:
            cap_q_items['accept:%s' % ({e['item'] for e in x['accept_items']} <= set(o['accept_answer_items']))] += 1
        if o['report_answer_items'] and x['reward_items']:
            cap_q_items['reward:%s' % ({e['item'] for e in x['reward_items']} <= set(o['report_answer_items']))] += 1
    q20 = quests[20]
    special_q20 = dict(accept_items=[e['item'] for e in q20['accept_items'] or []], accept_answer=q20['observed']['accept_answer_items'])

    # ---- Skill -> Buff
    fw_sb = set()
    for s, x in skills.items():
        for b in (x['B_buffs']['srbuff_ids'] or []):
            fw_sb.add((s, b, 'SrBuff'))
        for b in (x['B_buffs']['other_object_buff_ids'] or []):
            fw_sb.add((s, b, 'other_object'))
        if x['B_buffs']['b7_buff']:
            fw_sb.add((s, x['B_buffs']['b7_buff'], 'b7'))
    rows = [dict(skill=s, buff=b, via=v, broken=b not in buffs) for s, b, v in fw_sb]
    links['Skill->Buff'] = rows
    R.append(rel('Skill->Buff', rows, {(s, b) for s, b, _ in fw_sb}, None, 'SrBuff CONFIRMED (class) / other LIKELY / b7 UNKNOWN meaning'))
    buff_to_skill = collections.defaultdict(set)
    for s, b, _ in fw_sb:
        buff_to_skill[b].add(s)
    cap_buff = collections.Counter(); anomalies = []
    for e in scap:
        if e['kind'] != 'buff_after_use':
            continue
        x = skills[e['skill']]
        static = set(x['B_buffs']['srbuff_ids'] or []) | set(x['B_buffs']['other_object_buff_ids'] or [])
        ok = all(b in static for b in e['buffs'])
        cap_buff['%s:%s' % (e['set'], ok)] += 1
        if not ok:
            anomalies.append(dict(type='ANOMALY', where='Skill->Buff capture', set=e['set'], session=e['session'], t=e['t'], skill=e['skill'],
                                  observed_buffs=e['buffs'], static_buffs=sorted(static),
                                  note='T2 2110230 observed 1011001 vs SrBuff 1011101 (kept as ANOMALY/UNKNOWN)' if e['skill'] == 2110230
                                  else 'T1 time-window noise: an already active buff (earlier mount) captured in the 1 s window'))

    # ---- Monster <-> Skill
    fw_ms = {(m, s['skill']) for m, x in mons.items() for s in (x['skills'] or [])}
    rv_ms = {(u['monster'], s) for s, x in skills.items() for u in (x['E_monster']['users_b31'] or [])}
    rows = [dict(monster=m, skill=s, broken=s not in skills) for m, s in fw_ms]
    links['Monster->Skill'] = rows
    R.append(rel('Monster->Skill (MonsterTable b31)', rows, fw_ms, rv_ms, 'CONFIRMED'))
    cast = [e for e in scap if e['kind'] == 'E:monster_cast']
    cast_ok = sum(1 for e in cast if (e['monster_id'], e['skill']) in fw_ms)

    # ---- Skill -> Monster / Item / Quest (objects inside Skill)
    for tname, target in (('Monster', mons), ('Item', items), ('Quest', quests)):
        pairs = {(s, r['id'], r['cls']) for s, x in skills.items() for r in (x['C_effect']['object_refs'] or []) if r['table'] == tname}
        rows = [dict(skill=s, target=t, via=c, broken=t not in target) for s, t, c in pairs]
        links['Skill->' + tname] = rows
        R.append(rel('Skill->%s (Pi*/Sr* objects)' % tname, rows, {(s, t) for s, t, _ in pairs}, None, 'LIKELY (PiQuestAchieve class CONFIRMED)'))

    # ---- Monster -> Item (normal drop / PI drop)
    nd = {(m, d['item']) for m, x in mons.items() for d in x['normal_drops'] or []}
    pi = {(m, d['item']) for m, x in mons.items() for d in x['pi_drops'] or []}
    rows = [dict(monster=m, item=i, type='NORMAL_DROP', broken=i not in items) for m, i in nd] + \
           [dict(monster=m, item=i, type='PI_DROP', broken=i not in items) for m, i in pi]
    links['Monster->Item'] = rows
    R.append(rel('Monster->Item (NORMAL_DROP, b31 list)', [r for r in rows if r['type'] == 'NORMAL_DROP'], nd, None, 'CONFIRMED'))
    R.append(rel('Monster->Item (PI_DROP)', [r for r in rows if r['type'] == 'PI_DROP'], pi, None, 'LIKELY'))
    qdm = {(d['source'], d['item']) for q, x in quests.items() for d in x['drops'] or [] if d['kind'] == 0}
    overlap = nd & qdm
    cap_drop = collections.Counter(o['classified'] + ':' + o['set'] for x in mons.values() for o in (x['capture']['drops'] or []))

    # ---- Quest <-> Monster
    fw_qm = {(q, 'mission_kill', m['target']) for q, x in quests.items() for m in x['missions'] or [] if m['kind'] == 0} | \
            {(q, 'quest_drop_source', d['source']) for q, x in quests.items() for d in x['drops'] or [] if d['kind'] == 0}
    rv_qm = {(l['quest'], l['role'], m) for m, x in mons.items() for l in (x['quest_links'] or [])}
    rows = [dict(quest=q, role=r_, monster=m, broken=m not in mons) for q, r_, m in fw_qm]
    links['Quest->Monster'] = rows
    R.append(rel('Quest->Monster (b30 kill / b31 drop source)', rows, fw_qm, rv_qm, 'CONFIRMED'))
    kind1 = sum(1 for x in quests.values() for d in x['drops'] or [] if d['kind'] == 1)

    # ---- Quest <-> NPC
    fw_qn = {(q, 'start', x['npc']['start']['raw_value']) for q, x in quests.items() if x['npc']['start']} | \
            {(q, 'report', x['npc']['report']['raw_value']) for q, x in quests.items() if x['npc']['report']}
    rv_qn = {(q, 'start', n) for n, x in npcs.items() for q in x['quests']['start_b15']} | \
            {(q, 'report', n) for n, x in npcs.items() for q in x['quests']['report_b32']}
    rows = [dict(quest=q, role=r_, npc=n, broken=n not in npcs) for q, r_, n in fw_qn]
    links['Quest->NPC'] = rows
    R.append(rel('Quest->NPC (b15 start / b32 report) vs NPC catalog', rows, fw_qn, rv_qn, 'CONFIRMED'))
    cap_qn = collections.Counter()
    for q, x in quests.items():
        for a in x['observed']['accept_npc']:
            cap_qn['accept:%s:%s' % (a['set'], a['matches_b15'])] += 1
        for a in x['observed']['report_npc']:
            cap_qn['report:%s:%s:%s' % (a['set'], a['source'].split()[0], a['matches_b32'])] += 1

    # ---- NPC -> Item (shop b9) vs Item catalog xref NpcTable.b9 ; NPC -> service
    fw_ni = {(s['npc_id'], e['item_id']) for s in shops for e in s['entries']}
    rv_ni = {(x['record'], i) for i, it in items.items() for x in it['xref'] if x['table'] == 'NpcTable' and x['field'] == 'b9'}
    rows = [dict(npc=n, item=i, broken=i not in items) for n, i in fw_ni]
    links['NPC->Item'] = rows
    R.append(rel('NPC->Item (NpcTable b9 shop list) vs Item xref', rows, fw_ni, rv_ni, 'CONFIRMED (listing); buyable only where observed'))
    shop_entries = sum(len(s['entries']) for s in shops)
    svc_rows = []
    for n, x in npcs.items():
        for s in x['services'] or []:
            svc_rows.append(dict(npc=n, service=s['value'], enum_name=s['enum_name'], broken=s['value'] not in services,
                                 meaning='CONFIRMED' if s['value'] in CONFIRMED_SERVICES else 'enum name only (UNKNOWN behaviour)',
                                 npc_provides_capture=s['capture']))
    links['NPC->Service'] = svc_rows
    svc_summary = collections.Counter('%s:%s' % (r['meaning'].split()[0], r['npc_provides_capture']) for r in svc_rows)

    # ---- NPC -> Map / Monster -> Map
    npc_map = [dict(npc=n, map=p['map'], instance=p['predicted_instance'], source='K_STATIC') for n, x in npcs.items() for p in x['k_static_placements']] + \
              [dict(npc=n, map=c['map'], instance=c['instance'], source='CAPTURE:' + c['set']) for n, x in npcs.items() for c in x['capture_spawns']]
    links['NPC->Map'] = npc_map
    mon_map = [dict(monster=m, map=p['map'], point=p['point_index'], source='K_STATIC') for m, x in mons.items() for p in (x['k_spawn_points'] or [])] + \
              [dict(monster=m, map=int(c.split(':')[1]) if c.split(':')[1] != 'None' else None, source='CAPTURE:' + c.split(':')[0])
               for m, x in mons.items() for c in x['capture']['maps']]
    links['Monster->Map'] = mon_map
    k_npc_ids = {r['npc'] for r in npc_map if r['source'] == 'K_STATIC'}
    k_mon_ids = {r['monster'] for r in mon_map if r['source'] == 'K_STATIC'}
    # static placements that name ids missing from the T1 tables (K map files may reference K-only ids)
    from_k_missing_npc = sorted({p['npc_id'] for x in [spawn] for p in []})       # NPC catalog only keeps placements of T1 npcs
    raw_k_mon_missing = sorted({c['monster_id'] for p in spawn['points'] for c in p['candidates'] if c['monster_id'] not in mons})
    # capture maps of npcs/monsters vs static K placements
    cap_npc_vs_k = collections.Counter()
    for n, x in npcs.items():
        kmaps = {p['map'] for p in x['k_static_placements']}
        for c in x['capture_spawns']:
            cap_npc_vs_k['%s:%s' % (c['set'], c['map'] in kmaps if kmaps else 'no_K_placement')] += 1
    cap_mon_vs_k = collections.Counter()
    for m, x in mons.items():
        kmaps = {p['map'] for p in (x['k_spawn_points'] or [])}
        for c in x['capture']['maps']:
            st, mp = c.split(':')
            cap_mon_vs_k['%s:%s' % (st, (int(mp) in kmaps) if kmaps and mp != 'None' else 'no_K_placement')] += 1

    # ---- Map -> NPC -> Quest (static path, not a claim of playability)
    map_quest = collections.defaultdict(lambda: dict(npcs=set(), start=set(), report=set(), captured_accept=set(), captured_report=set()))
    for r in npc_map:
        if r['map'] is None:
            continue
        mq = map_quest[r['map']]
        x = npcs[r['npc']]
        mq['npcs'].add(r['npc']); mq['start'] |= set(x['quests']['start_b15']); mq['report'] |= set(x['quests']['report_b32'])
    for q, x in quests.items():
        for a in x['observed']['accept_npc']:
            for r in npc_map:
                if r['npc'] == a['npc_id'] and r['source'].startswith('CAPTURE:' + a['set']):
                    map_quest[r['map']]['captured_accept'].add(q)
    map_quest_rows = [dict(map=m, npcs=len(v['npcs']), static_start_quests=len(v['start']), static_report_quests=len(v['report']),
                           captured_accept_quests=sorted(v['captured_accept'])) for m, v in sorted(map_quest.items()) if m is not None]

    # ---- capture chains (fully observed paths)
    chains = []
    for i, x in items.items():
        for o in x['observed']:
            if o['usage'] == 'skill_activation' and o['status'] == 'CONFIRMED':
                s = x['raw']['b28']
                bs = [e for e in scap if e['kind'] == 'buff_after_use' and e['skill'] == s and e['set'] == o['set']]
                chains.append(dict(chain='Item->Skill->Buff', set=o['set'], item=i, skill=s,
                                   buff_observed=sorted({b for e in bs for b in e['buffs']}), static_srbuff=skills[s]['B_buffs']['srbuff_ids']))
    for m, x in mons.items():
        if x['capture']['sets']:
            casts = sorted({e['skill'] for e in cast if e['monster_id'] == m})
            drops = collections.Counter(o['classified'] for o in (x['capture']['drops'] or []))
            qs = [l['quest'] for l in (x['quest_links'] or [])]
            chains.append(dict(chain='Map->Monster->Skill/Drop->Quest', monster=m, capture_maps=x['capture']['maps'], casts_observed=casts,
                               drops_observed=dict(drops), quest_links_static=qs,
                               quest_observed=[q for q in qs if quests[q]['capture_status'] == 'CAPTURE_CONFIRMED']))
    for q, x in quests.items():
        if x['capture_status'] == 'CAPTURE_CONFIRMED' and (x['observed']['accept_npc'] or x['observed']['report_npc']):
            nids = {a['npc_id'] for a in x['observed']['accept_npc'] + x['observed']['report_npc']}
            chains.append(dict(chain='Quest->NPC->Map', quest=q, npcs=sorted(nids),
                               npc_capture_maps=sorted({c['map'] for n in nids if n in npcs for c in npcs[n]['capture_spawns']})))

    # ---- T1/T2 separation
    t12 = {n: v.get('t1_equals_t2') for n, v in verifies.items()}
    mixed = dict(
        item_observed_without_set=sum(1 for x in items.values() for o in x['observed'] if o.get('set') not in ('T1', 'T2')),
        npc_spawns_without_set=sum(1 for x in npcs.values() for c in x['capture_spawns'] if c.get('set') not in ('T1', 'T2')),
        monster_maps_without_set=sum(1 for x in mons.values() for c in x['capture']['maps'] if c.split(':')[0] not in ('T1', 'T2')),
        skill_events_without_set=sum(1 for e in scap if e.get('set') not in ('T1', 'T2')))
    t1t2_diff = [dict(item='Skill 2110230 buff after use', T1='not used', T2='1011001 observed (static SrBuff 1011101)', status='ANOMALY/UNKNOWN'),
                 dict(item='Monster instance ids', T1='0x70xxxxxx map-based (109/109 single-spawn maps)', T2='0x400000xx sequence', status='separate structures'),
                 dict(item='PcMonsterAppear level/HP fields', T1='level + HP (formula 663/667)', T2='values outside preset table', status='UNKNOWN (T2)'),
                 dict(item='PqQuestReport [0]', T1='npc instance', T2='0', status='CONFIRMED difference'),
                 dict(item='GameDb tables', T1='Item/Npc/Quest/Monster/Skill/Buff dttb', T2='byte-identical', status='same')]

    # ---- duplicates
    dup = dict(item=len(items) - len(set(items)), npc=len(npcs) - len(set(npcs)), quest=len(quests) - len(set(quests)),
               monster=len(mons) - len(set(mons)), skill=len(skills) - len(set(skills)))

    # ---- anomalies carried over (not re-judged)
    anomalies += [dict(type='ANOMALY', where='Monster HP formula', note='1 T1 appear with HP above DefaultPreset*hpMultiplier (monster-catalog)'),
                  dict(type='ANOMALY', where='Skill name tag', note='7 skills name monster ids absent from T1 and K MonsterTable; 12 tag != b31 user (skill-catalog)'),
                  dict(type='ANOMALY', where='NPC 0x70107045 (4010051)', note='T1/T2 captured, absent from the K map file of 263 (npc-catalog)')]
    for m in raw_k_mon_missing:
        anomalies.append(dict(type='SOURCE_MISMATCH', where='K map MonsterSpawn', monster=m, note='K map file spawns a monster id absent from T1 MonsterTable'))

    # ---- raw reference counts (with repeats) vs distinct pairs -> DUPLICATE (repeated reference, not an error)
    ms_raw = [(m, s['skill']) for m, x in mons.items() for s in (x['skills'] or [])]
    qm_raw = [(l['quest'], l['role'], m) for m, x in mons.items() for l in (x['quest_links'] or [])]
    sb_raw = sum(1 for x in skills.values() for _ in (x['B_buffs']['srbuff_ids'] or []) + (x['B_buffs']['other_object_buff_ids'] or [])) +         sum(1 for x in skills.values() if x['B_buffs']['b7_buff'])
    ni_raw = [(s['npc_id'], e['item_id']) for s in shops for e in s['entries']]
    qd_raw = [(q, e['item']) for q, x in quests.items() for e in x['drops'] or []]
    duplicate_refs = dict(
        monster_skill=dict(raw=len(ms_raw), distinct=len(set(ms_raw)), repeated=len(ms_raw) - len(set(ms_raw)),
                           note='same skill listed more than once in one monster b31 (e.g. different levels)'),
        quest_monster=dict(raw=len(qm_raw), distinct=len(set(qm_raw)), repeated=len(qm_raw) - len(set(qm_raw)),
                           note='same monster in several missions / drop entries of one quest'),
        skill_buff=dict(raw=sb_raw, distinct=len({(s, b) for s, b, _ in fw_sb})),
        npc_item=dict(raw=len(ni_raw), distinct=len(set(ni_raw)), repeated=len(ni_raw) - len(set(ni_raw)),
                      note='same item listed twice in one shop with different entry masks'),
        quest_drop=dict(raw=len(qd_raw), distinct=len(set(qd_raw)), repeated=len(qd_raw) - len(set(qd_raw))))
    # ---- previous-result reproduction (previous numbers counted raw references)
    now = dict(item_skill_bidirectional=len(fw & rv), monster_skill_bidirectional=sum(1 for p in ms_raw if p in rv_ms),
               quest_monster_links_on_monster=sum(1 for p in qm_raw if p in fw_qm), npc_shop_entries=shop_entries, npc_shop_distinct_items=len({i for _, i in fw_ni}),
               quest_drop_capture_match=verifies['quest']['drops_vs_source'].get('True'), monster_cast_in_b31=cast_ok,
               npc_instance_rule=verifies['npc']['instance_rule_vs_capture']['match'],
               monster_instance_rule_single_spawn=sum(v['match'] for v in spawn['rule_check_by_map'].values() if v['single_spawn_points_only']),
               quest_start_npc_t1=cap_qn.get('accept:T1:True', 0), quest_report_npc_t1=cap_qn.get('report:T1:request:True', 0))
    changes = {k: dict(previous=PREVIOUS[k], now=now[k]) for k in PREVIOUS if PREVIOUS[k] != now[k]}

    verify = dict(row_counts=dict(item=len(items), npc=len(npcs), quest=len(quests), monster=len(mons), skill=len(skills), buff_t1=len(buffs)),
                  duplicates=dup, duplicate_references=duplicate_refs, relations=R,
                  capture=dict(item_skill_activation=dict(obs_item_skill), skill_buff_after_use=dict(cap_buff), monster_cast_in_b31='%d/%d' % (cast_ok, len(cast)),
                               monster_drop_classification=dict(cap_drop), quest_items=dict(cap_q_items), quest_npc=dict(cap_qn),
                               quest20_accept=special_q20, npc_capture_map_in_K_placement=dict(cap_npc_vs_k),
                               monster_capture_map_in_K_spawn=dict(cap_mon_vs_k)),
                  services=dict(svc_summary), quest_drop_items_also_normal_drop=len(overlap), quest_drop_kind1_non_monster=kind1,
                  map_rules=dict(npc_instance='%d/%d' % (verifies['npc']['instance_rule_vs_capture']['match'], verifies['npc']['instance_rule_vs_capture']['checked']),
                                 monster_instance_by_map=spawn['rule_check_by_map'],
                                 monster_1toN_maps_unknown=[m for m, v in spawn['rule_check_by_map'].items() if not v['single_spawn_points_only']]),
                  t1_t2=dict(tables_identical=t12, capture_records_without_set=mixed, differences=t1t2_diff),
                  anomalies=anomalies, previous_vs_now=dict(reproduced={k: now[k] for k in PREVIOUS if k not in changes}, changed=changes),
                  k_map_monster_ids_absent_from_T1=raw_k_mon_missing)
    json.dump(dict(links={k: v for k, v in links.items()}, map_npc_quest=map_quest_rows, capture_chains=chains),
              open(os.path.join(CAT, 'cross-catalog-links.json'), 'w', encoding='utf-8'), ensure_ascii=False, default=str)
    json.dump(verify, open(os.path.join(CAT, 'cross-catalog-verify.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1, default=str)
    with open(os.path.join(CAT, 'cross-catalog-summary.csv'), 'w', encoding='utf-8-sig', newline='') as f:
        w = csv.writer(f)
        w.writerow(['relation', 'source_status', 'references', 'broken', 'reverse_references', 'bidirectional', 'only_forward', 'only_reverse'])
        for r in R:
            w.writerow([r['relation'], r['source_status'], r['references'], r['broken_count'], r.get('reverse_references', ''),
                        r.get('bidirectional', ''), r.get('only_forward_count', ''), r.get('only_reverse_count', '')])
    for r in R:
        print('%-62s refs %6d broken %3d%s' % (r['relation'], r['references'], r['broken_count'],
              '' if 'bidirectional' not in r else '  bi %d (only fwd %d, only rev %d)' % (r['bidirectional'], r['only_forward_count'], r['only_reverse_count'])))
    print('reproduced', verify['previous_vs_now']['reproduced']); print('changed', changes)
    print('capture', json.dumps(verify['capture'], default=str)[:1500])
    print('anomalies', len(anomalies), 'k map monsters absent', len(raw_k_mon_missing))
    print('duplicate refs', json.dumps(duplicate_refs))


if __name__ == '__main__':
    main()
