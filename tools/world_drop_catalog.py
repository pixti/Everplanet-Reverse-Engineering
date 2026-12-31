"""World Drop Catalog - the rank / map-group / level based drop system in GameDb GameConstDbLocal (separate from the
Monster-ID keyed MonsterTable b31 drop list).  Read-only on all inputs; K data is NOT part of this catalog.

Chain kept for every value: raw attribute string exactly as written in the BML (e.g. value="F0.018")  ->  number as
written (no % conversion, no rescaling)  ->  status.

Inputs
  extracted/T1/GameDb/@th/GameConstDbLocal.bml(.xml), ContentDb, GameConstDb   (T1 Thai GameDb = catalog source)
  extracted/T2/GameDb/@th/...                                                   (T2, equality check only)
  analysis/dttb-json/T1|T2/ItemTable.json      item pool (b21 = isWorldDrop, analysis/catalog/item-flag-name-evidence.json)
  analysis/catalog/item-catalog.json           item classification (for pool grouping, LIKELY)
  analysis/catalog/monster-drop-links.json     b31 normal / quest drops (overlap check)
  analysis/catalog/map-catalog.json            map groups (reference check)
Outputs (analysis/catalog/)
  world-drop-catalog.json            structured catalog (count probabilities, grade/category selection, NeGrade, level
                                     range, limits, item pool, relations, anomalies, provenance)
  world-drop-field-definitions.json  every field: meaning, status, evidence
  world-drop-item-links.json         item -> world drop pool membership (+ selector family, LIKELY)
  world-drop-catalog.csv             flat rows of all probability entries (raw strings kept)
  world-drop-catalog-verify.json     verification

usage:  python tools/world_drop_catalog.py
"""
import collections, csv, hashlib, json, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
J = lambda *p: os.path.join(ROOT, *p)
CAT = J('analysis', 'catalog')
SRC = {'T1': J('extracted', 'T1', 'GameDb', '@th'), 'T2': J('extracted', 'T2', 'GameDb', '@th')}
sha = lambda p: hashlib.sha256(open(p, 'rb').read()).hexdigest()
load = lambda p: json.load(open(p, encoding='utf-8'))


def attrs(tag):
    return dict(re.findall(r'(\w+)="([^"]*)"', tag))


def num(raw):
    """number exactly as written after the type prefix ('F0.018' -> 0.018); no unit conversion."""
    return float(raw[1:]) if raw[:1] in 'FP' else float(raw)


def parse(src):
    x = open(os.path.join(src, 'GameConstDbLocal.bml.xml'), encoding='utf-8').read()
    out = dict(count_prob=[], item_drop=[], ne_grade=[], level_range=[], anomalies=[])
    for m in re.finditer(r'<WorldDropCountProb (mapGroupId="[^"]*")>(.*?)</WorldDropCountProb>', x, re.S):
        g = attrs(m.group(1))['mapGroupId']
        for p in re.findall(r'<Prob [^>]*/>', m.group(2)):
            a = attrs(p)
            out['count_prob'].append(dict(map_group=g, difficulty=int(a['difficulty']), rank=a['rank'], count=int(a['count']),
                                          raw_value=a['value'], value_as_written=num(a['value'])))
    for m in re.finditer(r'<WorldItemDropTable mapGroupId="([^"]*)"\s*/>', x):
        out['anomalies'].append(dict(kind='ANOMALY', what='empty self-closing <WorldItemDropTable mapGroupId="%s"/> element' % m.group(1),
                                     note='a full element with the same mapGroupId follows; which one the runtime keeps = UNKNOWN'))
    for m in re.finditer(r'<WorldItemDropTable mapGroupId="([^"]*)">(.*?)</WorldItemDropTable>', x, re.S):
        g = m.group(1)
        for t in re.finditer(r'<WorldItemDropType type="(\w+)">(.*?)</WorldItemDropType>', m.group(2), re.S):
            for i, p in enumerate(re.findall(r'<Prob [^>]*/>', t.group(2))):
                a = attrs(p)
                k = next(k for k in a if k != 'pb')
                out['item_drop'].append(dict(map_group=g, drop_type=t.group(1), row=i, selector_kind=k, selector_value=a[k],
                                             raw_pb=a['pb'], pb_as_written=num(a['pb'])))
    blk = re.search(r'<WorldItemDropNeGradeProb>(.*?)</WorldItemDropNeGradeProb>', x, re.S).group(1)
    for p in re.findall(r'<Prob [^>]*/>', blk):
        a = attrs(p)
        out['ne_grade'].append(dict(grade=a['grade'], raw_value=a['value'], value_as_written=num(a['value'])))
    blk = re.search(r'<WorldDropLevelRange>(.*?)</WorldDropLevelRange>', x, re.S).group(1)
    for p in re.findall(r'<LevelRange [^>]*/>', blk):
        a = attrs(p)
        k = next(k for k in a if k != 'levelRange')
        out['level_range'].append(dict(selector_kind=k, selector_value=a[k], raw_levelRange=a['levelRange'],
                                       parts=[int(v) for v in a['levelRange'].split()]))
    cdb = open(os.path.join(src, 'ContentDb.bml.xml'), encoding='utf-8').read()
    out['content_limits'] = [dict(countryCode=attrs(t).get('countryCode'), raw_worldDropItemMaxLevel=attrs(t).get('worldDropItemMaxLevel'))
                             for t in re.findall(r'<Content [^>]*/>', cdb)]
    gc = attrs(re.search(r'<GameConstDb [^>]*>', open(os.path.join(src, 'GameConstDb.bml.xml'), encoding='utf-8').read()).group(0))
    out['gameconst'] = {k: gc.get(k) for k in ('monsterEv_money', 'monsterEv_worldDrop', 'monsterEv_monsterDrop')}
    out['source_files'] = {f: sha(os.path.join(src, f)) for f in ('GameConstDbLocal.bml', 'ContentDb.bml', 'GameConstDb.bml')}
    return out


FIELDS = {
    'count_prob': dict(
        xml='GameConstDbLocal / WorldDropCountProbList / WorldDropCountProb[mapGroupId] / Prob[difficulty, rank, count, value]',
        meaning='probability of dropping `count` world-drop items, per difficulty and monster rank',
        status='CONFIRMED (structure, static)', evidence=['tag names present in T1 GameClient.exe', 'BML comment "필드 및 던전 난이도, 랭크별 월드 드랍할 아이템 개수를 결정하는 확률 테이블"',
                                                         'per (difficulty, rank) the values over count 0..5 sum to 1.0']),
    'count_prob.map_group': dict(meaning='map group key; only n0 exists (comment: world-wide common table, n0 mandatory)', status='CONFIRMED (value) / scope of n0 LIKELY (comment)'),
    'count_prob.difficulty': dict(meaning='difficulty 0..4; 0 = field (not dungeon)', status='values CONFIRMED / 0 = field LIKELY (comment mentions field and dungeon difficulty)'),
    'count_prob.rank': dict(meaning='monster rank normal / veteran / chief', status='CONFIRMED (value); how a monster gets its rank at runtime UNKNOWN (K map XML has spawnVeteranPb/spawnChiefPb - INFERENCE)'),
    'count_prob.count': dict(meaning='number of world-drop items', status='LIKELY (comment "아이템 개수")'),
    'count_prob.raw_value': dict(meaning="probability as written, 'F' = float literal", status='raw preserved; scale 0..1 LIKELY (sums = 1.0); runtime semantics UNKNOWN'),
    'item_drop': dict(
        xml='GameConstDbLocal / WorldItemDropTableList / WorldItemDropTable[mapGroupId] / WorldItemDropType[type] / Prob[weaponGrade|armorGrade|ornamentGrade|itemClass, pb]',
        meaning='choice of item family + grade (or non-equipment item class) for each world-drop item',
        status='CONFIRMED (structure, static)', evidence=['BML comment "랭크별 월드 드랍할 아이템 등급을 결정하는 확률 테이블 / 무기 등급(weaponGrade), 방어구 등급(armorGrade), 장신구 등급(ornamentGrade), 비장비(itemClass)"',
                                                         'pb over one WorldItemDropType sums to ~1.0 (0.9995..1.0001)']),
    'item_drop.map_group': dict(meaning='n1..n8 = map groups of the Map Catalog (n1 Evergreen, n2 Ithaca ...)', status='CONFIRMED (ids exist in map-catalog group ids)'),
    'item_drop.drop_type': dict(meaning='rankNormal / rankVeteran / rankChief (monster ranks) and treasureLowClass / treasureMiddleClass / treasureHighClass / treasureHorde (treasure boxes; DunNormalTable DungeonWorldDrop type refers to these)', status='values CONFIRMED / treasure = box LIKELY'),
    'item_drop.selector_kind': dict(meaning='weaponGrade / armorGrade / ornamentGrade -> equipment family + ItemGrade name; itemClass -> non-equipment ItemClass name (potion, food)', status='CONFIRMED (comment + enum names)'),
    'item_drop.raw_pb': dict(meaning="probability as written, 'F' = float literal", status='raw preserved; scale 0..1 LIKELY; runtime semantics UNKNOWN'),
    'ne_grade': dict(xml='GameConstDbLocal / WorldItemDropNeGradeProb / Prob[grade, value]', meaning='grade distribution used for non-equipment world drops (comment "비장비 아이템의 경우 등급별 확률")', status='CONFIRMED (structure) / use at runtime UNKNOWN'),
    'level_range': dict(xml='GameConstDbLocal / WorldDropLevelRange / LevelRange[weaponGrade|armorGrade|ornamentGrade|itemClass, levelRange]', meaning='level deviation "a b" per family/grade (comment "level 편차")', status='CONFIRMED (structure) / below-above interpretation of the two numbers LIKELY / reference level (monster or player) UNKNOWN'),
    'content_limits': dict(xml='ContentDb / Content[countryCode] @worldDropItemMaxLevel', meaning='upper item level for world drops per country block', status='CONFIRMED (value) / which countryCode block applies to T1 at runtime UNKNOWN'),
    'gameconst': dict(xml='GameConstDb @monsterEv_money / monsterEv_worldDrop / monsterEv_monsterDrop', meaning='three weights 0.4 / 0.3 / 0.3 naming money, world drop, monster drop side by side',
                      status='values CONFIRMED / "separate layers" LIKELY (names) / runtime roll sequence (3-way split or not) UNKNOWN'),
    'item_pool': dict(source='ItemTable b21 = isWorldDrop (= 1)', meaning='candidate items for world drops', status='field name CONFIRMED (item-flag-name-evidence.json: DTTB reader and XML loader both +0x46); '
                      'pool = selection source LIKELY (families and potion/food classes match the selector rows); selection rule UNKNOWN'),
    'item_pool.selector_family': dict(meaning='weapon / armor / ornament / itemClass family of a pool item, from Item Catalog classification', status='LIKELY (Item Catalog is_weapon / is_armor / is_accessory are LIKELY)'),
}


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    data = {s: parse(p) for s, p in SRC.items()}
    t1 = data['T1']
    items = {r['id']: r for r in load(J('analysis', 'dttb-json', 'T1', 'ItemTable.json'))}
    items2 = {r['id']: r for r in load(J('analysis', 'dttb-json', 'T2', 'ItemTable.json'))}
    flag_ev = load(J(CAT, 'item-flag-name-evidence.json'))
    icat = {x['item_id']: x for x in load(J(CAT, 'item-catalog.json'))['items']}
    enums = load(J(CAT, 'item-enums.json'))
    ic = enums['ItemClass']['values']
    grade_names = enums['ItemGrade']['values']
    pool = sorted(i for i, r in items.items() if r.get('b21') == 1)
    pool2 = sorted(i for i, r in items2.items() if r.get('b21') == 1)

    def family(iid):
        c = icat[iid]['classification']
        cls = (c.get('item_class') or {}).get('decoded')
        if (c.get('is_weapon') or {}).get('value'):
            return 'weapon'
        if (c.get('is_armor') or {}).get('value'):
            return 'armor'
        if (c.get('is_accessory') or {}).get('value'):
            return 'ornament'
        if cls in ('potion', 'food'):
            return 'itemClass:' + cls
        return None
    pool_rows = []
    for iid in pool:
        r = items[iid]
        pool_rows.append(dict(item_id=iid, b21_raw=r['b21'], id_group=iid // 1000000,
                              b45_item_class_raw=r.get('b45'), item_class=ic[r['b45']] if r.get('b45') is not None else None,
                              b46_grade_raw=r.get('b46'), grade=(grade_names[r['b46']] if r.get('b46') is not None else None),
                              grade_note=None if r.get('b46') is not None else 'b46 absent (common presumed, Item Catalog LIKELY)',
                              b38_level_a_raw=r.get('b38'), b44_level_b_raw=r.get('b44'),
                              selector_family=family(iid), selector_family_status='LIKELY'))
    fam = collections.Counter(p['selector_family'] for p in pool_rows)

    # relation to MonsterTable b31 / quest drops
    dl = load(J(CAT, 'monster-drop-links.json'))['links']
    normal = {l['item'] for l in dl if l['drop_type'] == 'NORMAL_DROP'}
    quest = {l['item'] for l in dl if l['drop_type'] == 'QUEST_DROP'}
    pidrop = {l['item'] for l in dl if l['drop_type'] == 'PI_DROP'}
    relation = dict(
        monster_b31='Monster-ID keyed drop list (normal drops, PiItemDrop script drops) - Monster Catalog, unchanged',
        world_drop='rank / map group / difficulty / level based system in GameConstDbLocal - this catalog',
        overlap_pool_vs_b31_normal=len(set(pool) & normal), overlap_pool_vs_quest_drop=len(set(pool) & quest),
        overlap_pool_vs_b31_pi_drop=len(set(pool) & pidrop),
        overlap_status='STATIC_CONFIRMED (item id sets from T1 data)',
        layers=dict(values=t1['gameconst'], structural_separation='STATIC_CONFIRMED (different tables, different keys, disjoint item sets)',
                    runtime_roll_sequence='UNKNOWN (whether money / world drop / monster drop are one 3-way roll, independent rolls, or weights of something else is not established)'),
        community_wording='community "equipment drop table" = equipment-centred World Drop system (pool 1,072 equipment + 48 potion/food; selector rows include potion/food) - not equipment-only')

    # map group references
    groups = {m['group']['id'] for m in load(J(CAT, 'map-catalog.json'))['maps'] if m.get('group')}
    used_groups = sorted({r['map_group'] for r in t1['item_drop']} | {r['map_group'] for r in t1['count_prob']})
    provenance = dict(
        source='T1 Thai GameDb: EverPlanet_Free_Server/Data/pk_24460834.chi -> GameDb/@th (extracted/T1/GameDb/@th, extracted 2026-09-29 02:07)',
        source_note='GameConstDbLocal.bml / ContentDb.bml / GameConstDb.bml are unchanged by the 2026-09-29 22:43 launcher patch (only BuffTable changed)',
        available_but_unused=['T1 GameDb/@jp (pk_3318347a.chi)', 'T1 GameDb/@kr (pk_4bd8da3a.chi)', 'T1 GameDb/@us (pk_5d92567a.chi)'],
        available_but_unused_note='T1-only locale sets (2026-09-23); their GameConstDbLocal is byte-identical to @th after BML decoding; '
                                  'the @kr set is a T1 locale file, not the Korean service data',
        t2='T2 Thai GameDb used for the equality check only',
        k='K (build 1842) world drop values differ (drop-table-analysis.json T1_vs_K) and are NOT part of this catalog')

    meta = dict(generated_by='tools/world_drop_catalog.py', provenance=provenance,
                statuses='CONFIRMED / LIKELY / UNKNOWN (+ ANOMALY); probabilities kept as raw strings and numbers-as-written, never converted to %',
                sources={s: d['source_files'] for s, d in data.items()},
                item_flag_evidence='analysis/catalog/item-flag-name-evidence.json (sha256 %s)' % sha(J(CAT, 'item-flag-name-evidence.json')))
    cat = dict(meta=meta,
               count_prob=t1['count_prob'], item_drop=t1['item_drop'], ne_grade=t1['ne_grade'], level_range=t1['level_range'],
               content_limits=t1['content_limits'], gameconst=t1['gameconst'],
               item_pool=dict(count=len(pool), by_selector_family=dict(fam), by_id_group=dict(collections.Counter(str(p['id_group']) for p in pool_rows)),
                              items=pool_rows),
               relation_to_monster_drop=relation, anomalies=t1['anomalies'],
               map_groups_used=used_groups)
    dump = lambda fn, o: json.dump(o, open(os.path.join(CAT, fn), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    dump('world-drop-catalog.json', cat)
    dump('world-drop-field-definitions.json', dict(fields=FIELDS, item_pool_field=flag_ev['fields']['b21'], provenance=provenance))
    dump('world-drop-item-links.json', dict(note='item -> world drop pool (ItemTable b21 = isWorldDrop); selector_family LIKELY',
                                            links=[dict(item=p['item_id'], pool='world_drop', selector_family=p['selector_family'],
                                                        grade_raw=p['b46_grade_raw'], status='CONFIRMED (b21 = 1)') for p in pool_rows]))
    with open(os.path.join(CAT, 'world-drop-catalog.csv'), 'w', encoding='utf-8-sig', newline='') as f:
        w = csv.writer(f)
        w.writerow(['section', 'map_group', 'difficulty', 'rank_or_type', 'count_or_selector_kind', 'selector_value', 'raw', 'number_as_written'])
        for r in t1['count_prob']:
            w.writerow(['count_prob', r['map_group'], r['difficulty'], r['rank'], r['count'], '', r['raw_value'], r['value_as_written']])
        for r in t1['item_drop']:
            w.writerow(['item_drop', r['map_group'], '', r['drop_type'], r['selector_kind'], r['selector_value'], r['raw_pb'], r['pb_as_written']])
        for r in t1['ne_grade']:
            w.writerow(['ne_grade', '', '', '', 'grade', r['grade'], r['raw_value'], r['value_as_written']])
        for r in t1['level_range']:
            w.writerow(['level_range', '', '', '', r['selector_kind'], r['selector_value'], r['raw_levelRange'], ''])

    # ---- verify ----
    res = {}
    strip = lambda d: {k: v for k, v in d.items() if k != 'source_files'}
    res['t1_equals_t2'] = strip(data['T1']) == strip(data['T2']) and pool == pool2
    res['source_files_t1_equals_t2'] = data['T1']['source_files'] == data['T2']['source_files']
    sums = collections.defaultdict(float)
    for r in t1['count_prob']:
        sums[(r['map_group'], r['difficulty'], r['rank'])] += r['value_as_written']
    res['count_prob_groups'] = len(sums)
    res['count_prob_sum_not_1'] = [[list(k), round(v, 6)] for k, v in sums.items() if abs(v - 1) > 1e-6]
    s2 = collections.defaultdict(float)
    for r in t1['item_drop']:
        s2[(r['map_group'], r['drop_type'])] += r['pb_as_written']
    res['item_drop_blocks'] = len(s2)
    res['item_drop_sum_range'] = [round(min(s2.values()), 6), round(max(s2.values()), 6)]
    res['item_drop_sum_outside_0.999_1.001'] = [[list(k), round(v, 6)] for k, v in s2.items() if abs(v - 1) > 0.001]
    x = open(os.path.join(SRC['T1'], 'GameConstDbLocal.bml.xml'), encoding='utf-8').read()
    res['raw_roundtrip'] = dict(
        count_prob=sum(1 for r in t1['count_prob'] if 'rank="%s" count="%d" value="%s"' % (r['rank'], r['count'], r['raw_value']) in x) == len(t1['count_prob']),
        item_drop=sum(1 for r in t1['item_drop'] if '%s="%s" pb="%s"' % (r['selector_kind'], r['selector_value'], r['raw_pb']) in x) == len(t1['item_drop']),
        prob_tags_in_xml=len(re.findall(r'<Prob ', x)), prob_rows_parsed=len(t1['count_prob']) + len(t1['item_drop']) + len(t1['ne_grade']))
    res['map_group_refs'] = dict(used=used_groups, missing_in_map_catalog=[g for g in used_groups if g != 'n0' and g not in groups],
                                 n0='world-wide key (comment), not a map group')
    res['selector_values'] = dict(grades_unknown=[r['selector_value'] for r in t1['item_drop'] if r['selector_kind'] != 'itemClass' and r['selector_value'] not in grade_names],
                                  classes_unknown=[r['selector_value'] for r in t1['item_drop'] if r['selector_kind'] == 'itemClass' and r['selector_value'] not in ic])
    res['pool'] = dict(count=len(pool), in_item_catalog=sum(1 for i in pool if i in icat), families=dict(fam),
                       overlap_b31_normal=relation['overlap_pool_vs_b31_normal'], overlap_quest=relation['overlap_pool_vs_quest_drop'])
    res['ok'] = (res['t1_equals_t2'] and not res['count_prob_sum_not_1'] and not res['item_drop_sum_outside_0.999_1.001']
                 and all(v for k, v in res['raw_roundtrip'].items() if isinstance(v, bool))
                 and res['raw_roundtrip']['prob_tags_in_xml'] == res['raw_roundtrip']['prob_rows_parsed']
                 and not res['map_group_refs']['missing_in_map_catalog'] and not any(res['selector_values'].values())
                 and res['pool']['in_item_catalog'] == len(pool))
    dump('world-drop-catalog-verify.json', res)
    print(json.dumps(res, ensure_ascii=False)[:2500])


if __name__ == '__main__':
    main()
