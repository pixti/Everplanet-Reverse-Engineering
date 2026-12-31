"""Skill Catalog (Data Catalog stage 6) - SkillTable + BuffTable + Item/Monster/Quest links + T1/T2 capture. Read-only.

Kept apart (categories A-F of the request):
  A static definition (SkillTable raw b0..b17, Skill objects per level)     B buffs referenced by the skill
  C visual / effect / script data (strings, Pi*/Sr* objects)              D skills used by characters (capture)
  E skills used by monsters (capture + MonsterTable b31)                   F skills triggered by item use (ItemTable b28 + capture)
Statuses: CONFIRMED / LIKELY / UNKNOWN / NOT_OBSERVED. Links found only by "an int inside an object equals an id of table X"
are LIKELY unless (object class, position) was confirmed by a capture.

Inputs: analysis/dttb-json/T1/{SkillTable,BuffTable,ItemTable,MonsterTable,QuestTable}.json, analysis/dttb-json/T2/SkillTable.json,
        analysis/dttb-json/SkillTable.json (K names), analysis/catalog/{item,monster}-catalog.json, analysis/net/*/decoded.jsonl
Outputs (analysis/catalog/): skill-catalog.json/.csv, skill-field-definitions.json, skill-links.json, skill-buff-links.json,
        skill-item-links.json, skill-monster-links.json, skill-capture-links.json, skill-catalog-verify.json

usage:  python tools/skill_catalog.py     (after monster_catalog.py)
"""
import collections, csv, glob, hashlib, json, os, re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
J = lambda *p: os.path.join(ROOT, *p)
CAT = J('analysis', 'catalog')
load = lambda p: json.load(open(p, encoding='utf-8'))
T1 = lambda t: {r['id']: r for r in load(J('analysis', 'dttb-json', 'T1', t + '.json'))}
REF_BUFF = '0xea4560'          # capture reference map; 132/132 ids are BuffTable ids

EV = {
    'levels': 'b17 = [n, Skill x n]: count matches 4406/4406; every captured skill level (use, cast, learn: T1 150, T2 30) <= n',
    'capture_ids': 'every skill id in T1/T2 packets (PuCharUseSkill_*, PdSkillCast, PqSchoolSkillLearn, PrSchoolSkillLearn) is a SkillTable id',
    'srbuff': 'SrBuff objects carry BuffTable ids; captures: potion 203031003 -> skill 2119009 -> SrBuff 1118006 seen in PdStatArchive '
              'buff ref after use (T1-4); vehicle skill 2110323 -> SrBuff 1011103 seen after mounting (T1-4)',
    'b7': 'b7 values are BuffTable ids 59/59; meaning UNKNOWN',
    'monster_b31': 'MonsterTable b31 u64 (level<<32 | skill id); captured monster PdSkillCast skills in b31 7/7 (monster-catalog)',
    'monster_name_tag': 'skill names like "[3010001] ..." (monster id in brackets) - compared with MonsterTable b31 users',
    'item_b28': 'ItemTable b28 = skill used when the item is used (item-catalog, CONFIRMED)',
    'pi_quest': 'PiQuestAchieve v[4] = quest id (confirmed on item 231002000 -> quest 20); PiQuestFilter v[4] = quest id (LIKELY)',
}


def objs(v):
    if isinstance(v, dict):
        if '@' in v:
            yield v
        for x in v.values():
            yield from objs(x)
    elif isinstance(v, list):
        for x in v:
            yield from objs(x)


def ints(v):
    if isinstance(v, bool):
        return
    if isinstance(v, int):
        yield v
    elif isinstance(v, list):
        for x in v:
            yield from ints(x)


def strings(v):
    if isinstance(v, str):
        yield v
    elif isinstance(v, dict):
        for x in v.values():
            yield from strings(x)
    elif isinstance(v, list):
        for x in v:
            yield from strings(x)


def object_links(skill_row, tabs):
    """(class, position, table, id) for ints inside Pi*/Sr* objects of b16/b17 that are ids of Buff/Monster/Item tables,
    plus quest ids at v[4] of PiQuestAchieve / PiQuestFilter."""
    out = []
    for o in objs([skill_row.get('b16'), skill_row.get('b17')]):
        c, v = o['@'], o.get('v') or []
        if c in ('Skill', 'SkillCondition'):
            continue
        for i, x in enumerate(v):
            if isinstance(x, bool) or not isinstance(x, int):
                continue
            for tname in ('Buff', 'Monster', 'Item'):
                if x in tabs[tname]:
                    out.append((c, i, tname, x))
        if c in ('PiQuestAchieve', 'PiQuestFilter') and len(v) > 4 and isinstance(v[4], int) and v[4] in tabs['Quest']:
            out.append((c, 4, 'Quest', v[4]))
    return out


def captures(monster_inst_sets):
    ev = []
    for f in sorted(glob.glob(J('analysis', 'net', '*', 'decoded.jsonl'))):
        sess = os.path.basename(os.path.dirname(f)); cset = sess[:2]
        mons = {}
        last_use = None
        for line in open(f, encoding='utf-8'):
            e = json.loads(line)
            if e.get('ev') != 'pkt' or not e.get('fields'):
                continue
            c, v = e['cls'], e['fields'].get('v')
            base = dict(set=cset, session=sess, t=e['t'], cls=c)
            if c == 'PcMonsterAppear' and isinstance(v, list):
                mons[v[0]] = v[1]
            if not isinstance(v, list) or not v:
                continue
            if c.startswith('PuCharUseSkill') and isinstance(v[0], int):
                slot = v[2] if len(v) > 2 and isinstance(v[2], int) else None
                x = dict(base, kind='D:character_use' if slot in (None, -1) else 'F:item_use', skill=v[0] & 0xffffffff,
                         level=v[0] >> 32, slot=slot)
                ev.append(x); last_use = x
            elif c == 'PdSkillCast' and len(v) > 3 and isinstance(v[3], int) and v[3] > 2 ** 32:
                caster = v[2]
                ev.append(dict(base, kind='E:monster_cast' if caster in mons else 'cast_other', skill=v[3] & 0xffffffff,
                               level=v[3] >> 32, caster='0x%08X' % caster, monster_id=mons.get(caster)))
            elif c == 'PqSchoolSkillLearn':
                ev.append(dict(base, kind='learn_request', skill=v[0]))
            elif c == 'PrSchoolSkillLearn' and len(v) > 5:
                ev.append(dict(base, kind='learn_answer', skill=v[4], level=v[5]))
            elif c == 'PuLeaveLog_SkillStat' and isinstance(v[0], str):
                for sk, lv, _ in re.findall(r'(\d+):(\d+):(\d+)', v[0]):
                    ev.append(dict(base, kind='client_log_skillstat', skill=int(sk), level=int(lv)))
            if c == 'PdStatArchive' and last_use and e['t'] - last_use['t'] < 1000:
                b = list(_refs(v, REF_BUFF))
                if b:
                    ev.append(dict(base, kind='buff_after_use', skill=last_use['skill'], buffs=b, use_kind=last_use['kind']))
    return ev


def _refs(v, h):
    if isinstance(v, dict):
        if v.get('ref') == h:
            yield v['id']
        for x in v.values():
            yield from _refs(x, h)
    elif isinstance(v, list):
        for x in v:
            yield from _refs(x, h)


def main():
    S, Bf, It, Mo, Qu = T1('SkillTable'), T1('BuffTable'), T1('ItemTable'), T1('MonsterTable'), T1('QuestTable')
    s2 = {r['id']: r for r in load(J('analysis', 'dttb-json', 'T2', 'SkillTable.json'))}
    ks = {r['id']: r for r in load(J('analysis', 'dttb-json', 'SkillTable.json'))}
    tabs = dict(Buff=set(Bf), Monster=set(Mo), Item=set(It), Quest=set(Qu))
    mcat = {m['monster_id']: m for m in load(J(CAT, 'monster-catalog.json'))['monsters']}
    ev = captures(None)
    issues = collections.defaultdict(list)

    # monster -> skill (from Monster Catalog, MonsterTable b31)
    mon_users = collections.defaultdict(list)
    for mid, m in mcat.items():
        for s in m['skills'] or []:
            mon_users[s['skill']].append(dict(monster=mid, level=s['level']))
    # item -> skill (ItemTable b28/b29)
    item_users = collections.defaultdict(list)
    for iid, r in It.items():
        if 'b28' in r:
            item_users[r['b28']].append(dict(item=iid, level_b29=r.get('b29')))
            if r['b28'] not in S:
                issues['item_b28_missing_skill'].append((iid, r['b28']))
    cap_by = collections.defaultdict(list)
    for x in ev:
        cap_by[x['skill']].append(x)
        if x['skill'] not in S:
            issues['capture_skill_missing'].append(x)
    buff_links, item_links, mon_links, cap_links, all_links = [], [], [], [], []
    skills, rows = [], []
    for sid, r in sorted(S.items()):
        raw = {k: v for k, v in r.items() if k != 'id'}
        n_lv = r['b17'][0] if 'b17' in r else None
        if 'b17' in r and r['b17'][0] != len(r['b17']) - 1:
            issues['b17_count_mismatch'].append(sid)
        ol = object_links(r, tabs)
        srbuffs = sorted({x for c, i, t, x in ol if c == 'SrBuff' and t == 'Buff'})
        other_buffs = sorted({x for c, i, t, x in ol if c != 'SrBuff' and t == 'Buff'})
        tag = re.match(r'\[(\d{7})\]', r.get('b1') or '')
        tag_mon = int(tag.group(1)) if tag else None
        users_m = mon_users.get(sid, [])
        users_i = item_users.get(sid, [])
        caps = cap_by.get(sid, [])
        for u in users_i:
            if u['level_b29'] and n_lv and u['level_b29'] > n_lv:
                issues['item_level_above_skill_levels'].append((u['item'], sid, u['level_b29'], n_lv))
        for u in users_m:
            if n_lv and u['level'] > n_lv:
                issues['monster_level_above_skill_levels'].append((u['monster'], sid, u['level'], n_lv))
        if tag_mon and tag_mon not in Mo:
            issues['name_tag_monster_missing'].append((sid, tag_mon))
        buff_after = collections.Counter()
        for x in caps:
            if x['kind'] == 'buff_after_use':
                for b in x['buffs']:
                    buff_after['in_skill' if b in srbuffs or b in other_buffs or b == r.get('b7') else 'not_in_skill'] += 1
        kinds = collections.Counter('%s:%s' % (x['set'], x['kind']) for x in caps)
        levels_ok = all(('level' not in x) or x['level'] is None or not n_lv or x['level'] <= n_lv for x in caps)
        sk = dict(skill_id=sid, id_group=sid // 10000,
                  names=dict(t1_b1=r.get('b1'), korean_name=ks.get(sid, {}).get('b1'), name_source='K SkillTable b1 (reference only)' if sid in ks else None),
                  t1_exists=True, t2_exists=sid in s2, k_exists=sid in ks, static_status='STATIC_CONFIRMED', raw=raw,
                  A_static=dict(b0_equals_id=r.get('b0') == sid, levels_b17=dict(raw_field='b17', count=n_lv, status='CONFIRMED'),
                                base_object_b16=('Skill' if isinstance(r.get('b16'), dict) else None),
                                level_mask_raw=[o['v'][0] for o in (r['b17'][1:] if 'b17' in r else []) if isinstance(o, dict) and o.get('v')]),
                  B_buffs=dict(srbuff_ids=srbuffs or None, srbuff_status='CONFIRMED (class) / ids by BuffTable membership',
                               other_object_buff_ids=other_buffs or None, b7_buff=r.get('b7'), b7_status='UNKNOWN meaning (BuffTable id)',
                               capture_buff_after_use=dict(buff_after) or None),
                  C_effect=dict(result_classes=dict(collections.Counter(o['@'] for o in objs([r.get('b16'), r.get('b17')]) if o['@'] not in ('Skill',))),
                                fx_paths=sorted({s for s in strings([r.get('b16'), r.get('b17')]) if s.startswith(('Fx/', 'Sound/'))}) or None,
                                object_refs=[dict(cls=c, pos=i, table=t, id=x, status='LIKELY') for c, i, t, x in ol if t != 'Buff'] or None),
                  D_character_use=kinds.get('T1:D:character_use', 0) + kinds.get('T2:D:character_use', 0),
                  E_monster=dict(users_b31=users_m or None, name_tag_monster=tag_mon,
                                 name_tag_in_users=(tag_mon in {u['monster'] for u in users_m}) if tag_mon and users_m else None),
                  F_item=dict(users_b28=users_i or None),
                  capture=dict(counts=dict(kinds), levels_within_b17=levels_ok if caps else None),
                  capture_status='CAPTURE_CONFIRMED' if caps else 'NOT_OBSERVED')
        skills.append(sk)
        for b in srbuffs:
            buff_links.append(dict(skill=sid, buff=b, via='SrBuff', status='CONFIRMED (class)'))
        for b in other_buffs:
            buff_links.append(dict(skill=sid, buff=b, via='other object', status='LIKELY'))
        if 'b7' in r:
            buff_links.append(dict(skill=sid, buff=r['b7'], via='b7', status='UNKNOWN meaning'))
        for u in users_i:
            item_links.append(dict(skill=sid, item=u['item'], item_level_b29=u['level_b29'], via='ItemTable b28', status='CONFIRMED'))
        for c, i, t, x in ol:
            if t == 'Item':
                item_links.append(dict(skill=sid, item=x, via='%s[%d]' % (c, i), status='LIKELY'))
        for u in users_m:
            mon_links.append(dict(skill=sid, monster=u['monster'], level=u['level'], via='MonsterTable b31', status='CONFIRMED (structure)',
                                  observed=any(x['kind'] == 'E:monster_cast' and x.get('monster_id') == u['monster'] for x in caps)))
        for c, i, t, x in ol:
            if t in ('Monster', 'Quest'):
                all_links.append(dict(skill=sid, table=t, id=x, via='%s[%d]' % (c, i),
                                      status='CONFIRMED' if (c == 'PiQuestAchieve' and t == 'Quest') else 'LIKELY'))
        for x in caps:
            cap_links.append(dict(x))
        rows.append({'skill_id': sid, 'korean_name': sk['names']['korean_name'], 't1_exists': 1, 't2_exists': int(sid in s2),
                     'static_status': 'STATIC_CONFIRMED', 'levels_b17': n_lv, 'srbuff_ids': ';'.join(map(str, srbuffs)),
                     'b7_buff': r.get('b7'), 'result_classes': ';'.join(sorted(sk['C_effect']['result_classes'])),
                     'monster_users': len(users_m), 'item_users': len(users_i), 'name_tag_monster': tag_mon,
                     'capture_status': sk['capture_status'], 'capture_counts': ';'.join('%s=%d' % kv for kv in sorted(kinds.items())),
                     **{b: (json.dumps(raw[b], ensure_ascii=False) if b in raw else '') for b in ['b%d' % i for i in range(18)]}})

    dump = lambda fn, o: json.dump(o, open(os.path.join(CAT, fn), 'w', encoding='utf-8'), ensure_ascii=False, indent=1, default=str)
    FIELDS = {'b0': ('skill_id_copy', 'CONFIRMED', 'b0 == id 4415/4415'), 'b1': ('name', 'LIKELY', 'K same id = Korean skill name; monster skills carry "[monsterId]"'),
              'b7': ('buff_reference', 'LIKELY', 'b7'), 'b16': ('base_skill_object', 'LIKELY', 'Skill object shared by all levels (description, fx, timing)'),
              'b17': ('levels', 'CONFIRMED', 'levels')}
    fdefs = {}
    for i in range(18):
        b = 'b%d' % i
        vals = [r[b] for r in S.values() if b in r]
        interp, st, e_ = FIELDS.get(b, (None, 'UNKNOWN', ''))
        fdefs[b] = dict(raw_field=b, interpreted_field=interp, status=st if vals else 'ABSENT', evidence=EV.get(e_, e_) if vals else
                        'never present in T1 SkillTable', filled=len(vals), types=dict(collections.Counter(type(v).__name__ for v in vals)),
                        distinct=len({json.dumps(v, ensure_ascii=False) for v in vals}))
    fdefs['_skill_object'] = dict(note='Skill objects are presence-masked (v[0] = mask); per-bit field meanings are NOT decoded here (UNKNOWN). '
                                       'Result objects kept by class: SrDamage, SrBuff, SrHeal, SrAreaEvent, SrForceMove, ...',
                                  srbuff=EV['srbuff'])
    fdefs['_capture_reference_maps'] = {'0xea46cc': 'ItemTable', '0xea4560': 'BuffTable (132/132)', '0xea4590': 'ItemStatPresetTable (10/10)',
                                        '0xea4584': 'AchvTable (7/7)', '0xea470c': 'QuestTable (3/3)'}
    fdefs['_evidence_rules'] = EV
    dump('skill-field-definitions.json', fdefs)
    dump('skill-buff-links.json', dict(links=buff_links))
    dump('skill-item-links.json', dict(links=item_links))
    dump('skill-monster-links.json', dict(links=mon_links))
    dump('skill-links.json', dict(note='Skill -> Monster / Quest refs found inside Pi*/Sr* objects', links=all_links))
    dump('skill-capture-links.json', dict(kinds=dict(D='character use (slot -1)', E='monster cast (caster = PcMonsterAppear instance)',
                                                     F='item use (slot != -1)'), events=cap_links))
    sha = lambda p: hashlib.sha256(open(p, 'rb').read()).hexdigest()
    json.dump(dict(meta=dict(generated_by='tools/skill_catalog.py', records=len(skills),
                             skilltable_dttb_sha256=dict(T1=sha(J('extracted', 'T1', 'GameDb', '@th', 'SkillTable.dttb')),
                                                         T2=sha(J('extracted', 'T2', 'GameDb', '@th', 'SkillTable.dttb')))),
                   skills=skills), open(os.path.join(CAT, 'skill-catalog.json'), 'w', encoding='utf-8'), ensure_ascii=False, default=str)
    with open(os.path.join(CAT, 'skill-catalog.csv'), 'w', encoding='utf-8-sig', newline='') as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys())); w.writeheader(); w.writerows(rows)
    print('skills', len(skills))
    verify(S, s2, skills, issues, ev, mon_users, item_users, mcat, It, Bf, buff_links)


def verify(S, s2, skills, issues, ev, mon_users, item_users, mcat, It, Bf, buff_links):
    orig = {k: {a: b for a, b in r.items() if a != 'id'} for k, r in S.items()}
    res = dict(rows=dict(catalog=len(skills), skilltable=len(S)), duplicate_ids=len(skills) - len({s['skill_id'] for s in skills}),
               json_roundtrip_mismatch=sum(1 for s in skills if s['raw'] != orig[s['skill_id']]))
    n = bad = 0
    with open(os.path.join(CAT, 'skill-catalog.csv'), encoding='utf-8-sig') as f:
        for row in csv.DictReader(f):
            n += 1
            back = {b: json.loads(row[b]) for b in ['b%d' % i for i in range(18)] if row[b] != ''}
            bad += back != orig[int(row['skill_id'])]
    res.update(csv_rows=n, csv_roundtrip_mismatch=bad,
               t1_equals_t2=sorted(json.dumps(r, sort_keys=True) for r in S.values()) == sorted(json.dumps(r, sort_keys=True) for r in s2.values()),
               issues={k: v[:20] for k, v in issues.items()}, issue_counts={k: len(v) for k, v in issues.items()})
    res['monster_to_skill'] = dict(refs=sum(len(v) for v in mon_users.values()), skills_missing=sum(1 for k in mon_users if k not in S),
                                   bidirectional=sum(1 for s in skills for u in (s['E_monster']['users_b31'] or [])
                                                     if any(x['skill'] == s['skill_id'] for x in (mcat[u['monster']]['skills'] or []))))
    res['item_to_skill'] = dict(refs=sum(len(v) for v in item_users.values()), skills_missing=sum(1 for k in item_users if k not in S),
                                bidirectional=sum(1 for s in skills for u in (s['F_item']['users_b28'] or []) if It[u['item']].get('b28') == s['skill_id']))
    res['skill_to_buff'] = dict(links=len(buff_links), buff_missing=sum(1 for l in buff_links if l['buff'] not in Bf))
    c = collections.Counter('%s:%s' % (x['set'], x['kind']) for x in ev)
    res['capture_events'] = dict(c)
    res['capture_skill_ids_missing'] = sum(1 for x in ev if x['skill'] not in S)
    res['capture_levels_within_b17'] = collections.Counter(str(s['capture']['levels_within_b17']) for s in skills if s['capture']['levels_within_b17'] is not None)
    mc = [x for x in ev if x['kind'] == 'E:monster_cast']
    res['monster_cast_in_b31'] = collections.Counter(str(x['skill'] in {sk['skill'] for sk in (mcat[x['monster_id']]['skills'] or [])}) for x in mc)
    bu = [x for x in ev if x['kind'] == 'buff_after_use']
    res['buff_after_use_in_skill'] = collections.Counter(
        '%s:%s' % (x['set'], all(b in (next(s for s in skills if s['skill_id'] == x['skill'])['B_buffs']['srbuff_ids'] or []) or
                              b in (next(s for s in skills if s['skill_id'] == x['skill'])['B_buffs']['other_object_buff_ids'] or [])
                              for b in x['buffs'])) for x in bu)
    res['name_tag_vs_b31_users'] = collections.Counter(str(s['E_monster']['name_tag_in_users']) for s in skills if s['E_monster']['name_tag_in_users'] is not None)
    fi = [x for x in ev if x['kind'] == 'F:item_use']
    res['item_use_skill_has_item_b28'] = collections.Counter(str(x['skill'] in item_users) for x in fi)
    json.dump(res, open(os.path.join(CAT, 'skill-catalog-verify.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1, default=str)
    print('verify:', json.dumps(res, ensure_ascii=False, default=str)[:3000])


if __name__ == '__main__':
    main()
