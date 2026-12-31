"""Drop-table survey: world drop (GameConstDbLocal), star drop, dungeon drops, PiItemWorldDrop, ItemTable isWorldDrop
flag, MonsterTable b31 comparison, probability-scale evidence, community report E comparison.  Read-only.

Sources (never mixed; each value is tagged with its source):
  T1 = extracted/T1/GameDb/@th  (pk_24460834.chi, extracted 2026-09-29 02:07; drop files identical to current T1 Data)
  T2 = extracted/T2/GameDb/@th
  K  = extracted/official/GameDb/@kr  (K build 1842, reference only)
  DTTB decodes: analysis/dttb-json/T1|T2/*.json, K = analysis/dttb-json/*.json
Note: the extracted *.bml.xml keep comment nodes as bare text lines, so tags are read with regular expressions.

Output: analysis/catalog/drop-table-analysis.json
usage:  python tools/drop_table_analysis.py
"""
import os, re, json, glob, math, collections, sys

J = os.path.join
SRC = {'T1': ('extracted/T1/GameDb/@th', 'analysis/dttb-json/T1'),
       'T2': ('extracted/T2/GameDb/@th', 'analysis/dttb-json/T2'),
       'K': ('extracted/official/GameDb/@kr', 'analysis/dttb-json')}
S20 = 1 << 20
COMMUNITY_E = {'normal': {'1': 0.036}, 'veteran': {'2': 1.0}, 'chief': {'2': 0.6, '3': 0.4}}  # COMMUNITY_REPORT only


def fval(v):
    return float(v[1:]) if v[:1] in 'FP' and v[1:] else float(v)


def attrs(tag):
    return dict(re.findall(r'(\w+)="([^"]*)"', tag))


def block(x, name):
    m = re.search(r'<%s\b[^>]*>(.*?)</%s>' % (name, name), x, re.S)
    return m.group(1) if m else ''


def world_drop(x):
    cnt = {}
    for m in re.finditer(r'<WorldDropCountProb (mapGroupId="[^"]*")>(.*?)</WorldDropCountProb>', x, re.S):
        g = attrs(m.group(1))['mapGroupId']
        for p in re.finditer(r'<Prob [^>]*/>', m.group(2)):
            a = attrs(p.group(0))
            cnt.setdefault(g, {}).setdefault(a['difficulty'], {}).setdefault(a['rank'], {})[a['count']] = fval(a['value'])
    tab = {}
    for m in re.finditer(r'<WorldItemDropTable (mapGroupId="[^"]*")>(.*?)</WorldItemDropTable>', x, re.S):
        g = attrs(m.group(1))['mapGroupId']
        for t in re.finditer(r'<WorldItemDropType type="(\w+)">(.*?)</WorldItemDropType>', m.group(2), re.S):
            rows = []
            for p in re.finditer(r'<Prob [^>]*/>', t.group(2)):
                a = attrs(p.group(0))
                k = next(k for k in a if k != 'pb')
                rows.append([k, a[k], fval(a['pb'])])
            tab.setdefault(g, {})[t.group(1)] = dict(rows=rows, pb_sum=round(sum(r[2] for r in rows), 6))
    ne = {attrs(p)['grade']: fval(attrs(p)['value']) for p in re.findall(r'<Prob [^>]*/>', block(x, 'WorldItemDropNeGradeProb'))}
    lr = []
    for p in re.findall(r'<LevelRange [^>]*/>', block(x, 'WorldDropLevelRange')):
        a = attrs(p)
        k = next(k for k in a if k != 'levelRange')
        lr.append([k, a[k], a['levelRange']])
    return cnt, tab, ne, lr


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    out = dict(generated_by='tools/drop_table_analysis.py', sources={k: v[0] for k, v in SRC.items()}, per_source={})
    for s, (gdb, dj) in SRC.items():
        x = open(J(gdb, 'GameConstDbLocal.bml.xml'), encoding='utf-8').read()
        cnt, tab, ne, lr = world_drop(x)
        gc = open(J(gdb, 'GameConstDb.bml.xml'), encoding='utf-8').read()
        head = attrs(re.search(r'<GameConstDb [^>]*>', gc).group(0))
        cdb = open(J(gdb, 'ContentDb.bml.xml'), encoding='utf-8').read()
        wmax = {attrs(t).get('countryCode'): attrs(t).get('worldDropItemMaxLevel') for t in re.findall(r'<Content [^>]*/>', cdb)}
        sd = open(J(gdb, 'GameConstDb_StarDrop.bml.xml'), encoding='utf-8').read()
        star = [dict(attrs(m.group(1)), items=len(re.findall(r'<Item id=', m.group(2))))
                for m in re.finditer(r'<StarItemDrop ([^>]*)>(.*?)</StarItemDrop>', sd, re.S)]
        dun = {}
        for f in ('DunNormalTable', 'DunHordeTable', 'DunTowerTable', 'SpecifiedDifficultyDb'):
            p = J(gdb, f + '.bml.xml')
            if not os.path.exists(p):
                continue
            t = open(p, encoding='utf-8').read()
            dun[f] = dict(DungeonItemDrop=len(re.findall(r'<DungeonItemDrop ', t)),
                          DungeonWorldDrop=len(re.findall(r'<DungeonWorldDrop ', t)),
                          DungeonWorldDrop_types=dict(collections.Counter(re.findall(r'<DungeonWorldDrop [^>]*type="(\w+)"', t))),
                          DungeonRewardItem=len(re.findall(r'<DungeonRewardItem ', t)),
                          RandomItemDrop_nonempty=len(re.findall(r'<RandomItemDrop [^/]', t)))
        # DTTB side
        items = {r['id']: r for r in json.load(open(J(dj, 'ItemTable.json'), encoding='utf-8'))}
        wd = {i for i, r in items.items() if r.get('b21') == 1}
        mons = json.load(open(J(dj, 'MonsterTable.json'), encoding='utf-8'))
        mon_pi = collections.Counter()
        for r in mons:
            for o in re.findall(r'"@": "(Pi\w*Drop\w*)"', json.dumps(r)):
                mon_pi[o] += 1
        piw = {}
        for tname in ('BreakableTable', 'ReactorTable'):
            p = J(dj, tname + '.json')
            if os.path.exists(p):
                piw[tname] = dict(collections.Counter(
                    json.dumps(m) for m in re.findall(r'\{"@": "PiItemWorldDrop", "v": (\[[^\]]*\])', open(p, encoding='utf-8').read())))
        out['per_source'][s] = dict(
            world_drop_count_prob=cnt, world_item_drop_table=tab, world_item_drop_ne_grade_prob=ne,
            world_drop_level_range=lr, content_worldDropItemMaxLevel=wmax,
            gameconst_monsterEv={k: head.get(k) for k in ('monsterEv_money', 'monsterEv_worldDrop', 'monsterEv_monsterDrop',
                                                         'moneyDropProb', 'moneyDropProb_Veteran', 'moneyDropProb_Chief')},
            star_item_drop=dict(tables=len(re.findall(r'<StarItemDropTable\b', sd)), entries=len(star),
                                items=sum(e['items'] for e in star)),
            dungeon_drops=dun,
            item_isWorldDrop_b21=dict(count=len(wd), by_id_group=dict(collections.Counter(str(i // 1000000) for i in wd)),
                                      by_itemclass_b45=dict(collections.Counter(str(items[i].get('b45')) for i in wd)),
                                      by_grade_b46=dict(collections.Counter(str(items[i].get('b46', 'absent')) for i in wd))),
            monster_table_drop_objects=dict(mon_pi), pi_item_world_drop_raw=piw)
        print(s, 'count-prob groups', list(cnt), 'item-drop groups', len(tab), 'isWorldDrop', len(wd), 'monster Pi objs', dict(mon_pi))

    # T1 vs K differences (world drop)
    t1, k = out['per_source']['T1'], out['per_source']['K']
    dif = []
    for g in sorted(set(t1['world_drop_count_prob']) | set(k['world_drop_count_prob'])):
        for d in sorted(set(t1['world_drop_count_prob'].get(g, {})) | set(k['world_drop_count_prob'].get(g, {}))):
            for rk in ('normal', 'veteran', 'chief'):
                a = t1['world_drop_count_prob'].get(g, {}).get(d, {}).get(rk)
                b = k['world_drop_count_prob'].get(g, {}).get(d, {}).get(rk)
                if a != b:
                    dif.append(dict(mapGroupId=g, difficulty=d, rank=rk, T1=a, K=b))
    tdif = sum(1 for g in set(t1['world_item_drop_table']) | set(k['world_item_drop_table'])
               for ty in set(t1['world_item_drop_table'].get(g, {})) | set(k['world_item_drop_table'].get(g, {}))
               if t1['world_item_drop_table'].get(g, {}).get(ty) != k['world_item_drop_table'].get(g, {}).get(ty))
    out['T1_vs_K'] = dict(count_prob_diffs=dif, item_drop_type_blocks_differing=tdif,
                          T1_equals_T2=out['per_source']['T1']['world_drop_count_prob'] == out['per_source']['T2']['world_drop_count_prob']
                          and out['per_source']['T1']['world_item_drop_table'] == out['per_source']['T2']['world_item_drop_table'])

    # community report E vs raw data (difficulty 0, mapGroupId n0)
    comp = {}
    for s in ('T1', 'T2', 'K'):
        d0 = out['per_source'][s]['world_drop_count_prob'].get('n0', {}).get('0', {})
        comp[s] = {rk: {c: v for c, v in d0.get(rk, {}).items() if v} for rk in ('normal', 'veteran', 'chief')}
    out['community_E_vs_raw'] = dict(community_report=COMMUNITY_E, raw_difficulty0_nonzero=comp,
                                     matches={s: all(abs(comp[s][rk].get(c, 0) - v) < 1e-9 for rk, cv in COMMUNITY_E.items() for c, v in cv.items())
                                              for s in comp})

    # MonsterTable b31 vs isWorldDrop (T1)
    links = json.load(open('analysis/catalog/monster-drop-links.json', encoding='utf-8'))['links']
    items1 = {r['id']: r for r in json.load(open('analysis/dttb-json/T1/ItemTable.json', encoding='utf-8'))}
    wd1 = {i for i, r in items1.items() if r.get('b21') == 1}
    nd = [l for l in links if l['drop_type'] == 'NORMAL_DROP']
    qd = [l for l in links if l['drop_type'] == 'QUEST_DROP']
    nd_items = {l['item'] for l in nd}
    out['b31_vs_world_drop_T1'] = dict(
        b31_normal_entries=len(nd), b31_normal_distinct_items=len(nd_items), b31_monsters=len({l['monster'] for l in nd}),
        b31_items_by_id_group=dict(collections.Counter(str(i // 1000000) for i in nd_items)),
        b31_items_equipment_201=sum(1 for i in nd_items if i // 1000000 == 201),
        isWorldDrop_items=len(wd1), overlap_items=len(nd_items & wd1),
        overlap_with_quest_drop=len({l['item'] for l in qd} & wd1),
        classification='C (different drop systems); world drop = equipment (+potion/food) pool, b31 = per-monster item list')

    # probability scale evidence
    def floor_dec(v, nd_=4):
        return any(math.floor(round(v / S20, n) * S20) == v for n in range(1, nd_ + 1))
    nv = [l['rate_raw'] for l in nd]
    qv = [l['rate_raw'] for l in qd]
    per_mon = collections.defaultdict(int)
    for l in nd:
        per_mon[l['monster']] += l['rate_raw']
    spawn_sum, vet = collections.Counter(), collections.Counter()
    for f in glob.glob('extracted/official/Map/**/*.bml.xml', recursive=True):
        for m in re.finditer(r'<MoMonster [^>]*>', open(f, encoding='utf-8').read()):
            ps = [int(v) for v in re.findall(r'spawnNumber\dPb="P(\d+)"', m.group(0))]
            if ps:
                spawn_sum[sum(ps)] += 1
    n_sp = sum(spawn_sum.values())
    out['probability_scale'] = dict(
        b31_normal=dict(n=len(nv), max=max(nv), over_2p20=sum(v > S20 for v in nv),
                        floor_of_decimal_le4=sum(floor_dec(v) for v in nv),
                        floor_of_decimal_le6=sum(floor_dec(v, 6) for v in nv),
                        top_values=[[v, round(v / S20, 6), n] for v, n in collections.Counter(nv).most_common(10)],
                        monsters_rate_sum_gt_1=sum(v > S20 + 8 for v in per_mon.values()), monsters=len(per_mon),
                        max_rate_sum=round(max(per_mon.values()) / S20, 4)),
        b31_quest=dict(n=len(qv), max=max(qv), floor_of_decimal_le4=sum(floor_dec(v) for v in qv)),
        K_map_spawnNumberPb_sum=dict(spawn_points=n_sp,
                                     within_3_of_2p20=sum(n for s_, n in spawn_sum.items() if abs(s_ - S20) <= 3),
                                     top=[[s_, n] for s_, n in spawn_sum.most_common(6)]),
        xml_float_examples='DunNormalTable pb F0.044998 / F0.009999 / F0.038401: just below/above round decimals, consistent with '
                           'a fixed-point round trip; exact conversion formula UNKNOWN (floor(p*2^20)/2^20 gives 0.044999, not 0.044998)')
    json.dump(out, open('analysis/catalog/drop-table-analysis.json', 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('T1 vs K count-prob diffs', len(dif), 'item-drop blocks differing', tdif, 'T1==T2', out['T1_vs_K']['T1_equals_T2'])
    print('community E matches', out['community_E_vs_raw']['matches'])
    print('b31 vs world', {k: v for k, v in out['b31_vs_world_drop_T1'].items() if k != 'classification'})
    print('prob', json.dumps(out['probability_scale'])[:900])


if __name__ == '__main__':
    main()
