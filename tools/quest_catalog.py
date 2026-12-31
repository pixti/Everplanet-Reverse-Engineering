"""Quest Catalog (Data Catalog stage 4) - QuestTable + NPC + Item + Monster + T1/T2 capture. Read-only on inputs.

Every derived value keeps raw_field + raw_value. Static facts (QuestTable) and capture facts are separate:
  STATIC_CONFIRMED (in T1 GameDb) / CAPTURE_CONFIRMED (seen in T1/T2 capture) / NOT_OBSERVED (not seen; not "impossible").

Inputs: analysis/dttb-json/T1/{QuestTable,QuestGroupTable,TitleTable,MonsterTable,NpcTable,ItemTable}.json,
        analysis/dttb-json/T2/QuestTable.json, analysis/dttb-json/QuestTable.json (K names),
        analysis/catalog/item-catalog.json, npc-catalog.json, analysis/net/*/decoded.jsonl
Outputs (analysis/catalog/): quest-catalog.json / .csv, quest-field-definitions.json, quest-links.json, quest-catalog-verify.json

usage:  python tools/quest_catalog.py     (after item_catalog.py / npc_catalog.py)
"""
import collections, csv, glob, hashlib, json, os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
J = lambda *p: os.path.join(ROOT, *p)
CAT = J('analysis', 'catalog')
ITEM_REF = '0xea46cc'
load = lambda p: json.load(open(p, encoding='utf-8'))
T1 = lambda t: {r['id']: r for r in load(J('analysis', 'dttb-json', 'T1', t + '.json'))}

EV = {
    'npc_capture': 'T1 accept dialog NPC == b15 (8/8), report NPC == b32 (7/7) (npc-catalog.md 6)',
    'chain': 'b14 -> next quest exists 987/987 and the next quest\'s b19 lists this quest 987/987; T1-1 follow-ups 18->19, 20->22, 21->23',
    'items_accept': 'quest 20 b26 = 231002000 = PrQuestAccept(20) item (T1-1)',
    'items_reward': 'quest 18 b37 = 203021101, 17 -> 203010101/203011101/203031003, 93 -> 203065173 in PrQuestReport (T1-1, T1-2)',
    'missions': 'layout [n, (mask, kind, target(bit0), count(bit1), extra(bit2), text(bit3))...] parses 2337/2337 exactly; '
                'kind 0 targets in MonsterTable 181/181, kind 2 in ItemTable 1324/1324; PdQuestUpdateMission counts end at b30 count '
                '(21: 1->2->3 = 3, T2 39: mission 0 -> 5 = 5, mission 1 -> 1 = 1); quest 20 kind 3 progressed by item 231002000 script '
                'PiQuestAchieve(20)',
    'drops': 'layout [n, (kind, [extra if kind 1], source, item, count, rate)...]; captures: every PdItemSpawn of a b31 item '
             'followed the death of a b31 source monster 15/15 (231002100 <- 3010022 x9, 231003000 <- 3010002 x6)',
    'b35_report': 'the b35 value appears in the PrQuestReport of the same quest 7/7 (17, 18, 19, 20, 21, 22, 93) as the pair (1, b35); '
                  'which stat it is: UNKNOWN',
    'group': 'b12 values are QuestGroupTable ids 227/227',
    'title': 'b40 [1, id, n]: id in TitleTable 45/45',
    'job': 'b21 decodes to exe JobClass values; quest 64 b21 = [cadetMagician], K title "마법사 전직 안내장" (magician job-change guide)',
    'level': 'quest 64 b17 = 10; T2 accepted it 20 s after the character reached level 10 (t2-action-mapping.md 2)',
}
FIELDS = {
    'b0': ('title', 'LIKELY', 'K same id = Korean quest title'),
    'b5': (None, 'UNKNOWN', '"a"'), 'b6': ('summary_text', 'LIKELY', 'text with {n:npcId} tags'),
    'b7': (None, 'UNKNOWN', '[bit flags 256/768/2048..., small n]'), 'b8': (None, 'UNKNOWN', 'flag 1'),
    'b9': (None, 'UNKNOWN', '1..3; exe has a quest repeat enum (none/limitless/daily/weekly) but K titles do not support mapping'),
    'b10': (None, 'UNKNOWN', ''), 'b11': (None, 'UNKNOWN', ''),
    'b12': ('quest_group', 'LIKELY', 'group'), 'b13': (None, 'UNKNOWN', 'flag 1'),
    'b14': ('next_quest', 'CONFIRMED', 'chain'), 'b15': ('start_npc', 'CONFIRMED', 'npc_capture'),
    'b16': ('start_dialog', 'LIKELY', 'greeting text of the start NPC'), 'b17': ('level_requirement', 'LIKELY', 'level'),
    'b18': (None, 'UNKNOWN', '2..100'), 'b19': ('prerequisite_quests', 'CONFIRMED', 'chain'),
    'b20': (None, 'UNKNOWN', 'short int list'), 'b21': ('job_class_requirement', 'LIKELY', 'job'),
    'b23': (None, 'UNKNOWN', ''), 'b24': (None, 'UNKNOWN', ''), 'b25': (None, 'UNKNOWN', ''),
    'b26': ('accept_items', 'CONFIRMED', 'items_accept'), 'b27': (None, 'UNKNOWN', 'flag 1'), 'b28': (None, 'UNKNOWN', ''),
    'b30': ('missions', 'CONFIRMED', 'missions'), 'b31': ('quest_drops', 'CONFIRMED', 'drops'),
    'b32': ('report_npc', 'CONFIRMED', 'npc_capture'), 'b33': ('report_dialog', 'LIKELY', 'text'),
    'b34': (None, 'UNKNOWN', '1..80, not found in PrQuestReport'), 'b35': ('reward_value_b35', 'LIKELY', 'b35_report'),
    'b36': (None, 'UNKNOWN', 'flag 1'), 'b37': ('reward_items', 'CONFIRMED', 'items_reward'),
    'b38': (None, 'UNKNOWN', 'item list, not observed'), 'b39': (None, 'UNKNOWN', '[n, 17xxxxxx] - id space of no decoded table'),
    'b40': ('reward_title', 'LIKELY', 'title'), 'b41': ('completion_dialog', 'LIKELY', 'text'),
    'b42': ('script_objects', 'LIKELY', 'Pi* objects (PiBuffAttach, PiLimitedValueCheck...), trigger UNKNOWN'),
    'b43': (None, 'UNKNOWN', 'always 0'), 'b45': (None, 'UNKNOWN', 'always 0'),
}
KIND = {0: ('monster', 'CONFIRMED'), 2: ('item', 'CONFIRMED'), 3: ('script/custom (no target)', 'LIKELY'), 1: (None, 'UNKNOWN')}


def packed_list(v):
    """[n, payload] with payload int / u64 (2 x u32) / hex u32 string -> list of n ints, or None."""
    if not isinstance(v, list) or not v:
        return None
    n, out = v[0], []
    for x in v[1:]:
        if isinstance(x, str):
            b = bytes.fromhex(x)
            w = 1 if len(b) == n else 4
            out += [int.from_bytes(b[i:i + w], 'little') for i in range(0, len(b), w)]
        elif isinstance(x, int) and n == 2 and len(v) == 2:
            out += [x & 0xffffffff, x >> 32]
        else:
            out.append(x)
    return out if len(out) == n else None


def missions(v):
    n, i, out = v[0], 1, []
    for _ in range(n):
        m, kind = v[i], v[i + 1]; i += 2
        e = dict(mask=m, kind=kind)
        for bit, key in ((1, 'target'), (2, 'count'), (4, 'extra'), (8, 'text')):
            if m & bit:
                e[key] = v[i]; i += 1
        out.append(e)
    return out, i == len(v)


def drops(v):
    n, i, out = v[0], 1, []
    for _ in range(n):
        k = v[i]; i += 1; e = dict(kind=k)
        if k == 1:
            e['extra'] = v[i]; i += 1
        e.update(source=v[i], item=v[i + 1], count=v[i + 2], rate_raw=v[i + 3]); i += 4
        out.append(e)
    return out, i == len(v)


def item_entries(v):
    """[n, (mask, item ref(bit0), qty(bit1), extra...)] - same layout as NpcTable b9."""
    pos = [i for i, x in enumerate(v) if isinstance(x, dict) and x.get('ref') == ITEM_REF]
    out = []
    for k, i in enumerate(pos):
        end = (pos[k + 1] - 1) if k + 1 < len(pos) else len(v)
        extra = v[i + 1:end]; e = dict(mask=v[i - 1], item=v[i]['id'])
        if e['mask'] & 2 and extra:
            e['qty'] = extra[0]; extra = extra[1:]
        if extra:
            e['extra'] = extra
        out.append(e)
    return out, len(out) == v[0]


def captures():
    ev = collections.defaultdict(list)
    for f in sorted(glob.glob(J('analysis', 'net', '*', 'decoded.jsonl'))):
        sess = os.path.basename(os.path.dirname(f)); cset = sess[:2]
        inst2npc, dialog, mon, last_death = {}, None, {}, None
        for line in open(f, encoding='utf-8'):
            e = json.loads(line)
            if e.get('ev') != 'pkt' or not e.get('fields'):
                continue
            c, v = e['cls'], e['fields'].get('v')
            if not isinstance(v, list) or not v:
                continue
            base = dict(set=cset, session=sess, t=e['t'])
            if c == 'PdNpcAppear':
                inst2npc[v[0]] = v[1]
            elif c == 'PcMonsterAppear':
                mon[v[0]] = v[1]
            elif c == 'PdIntelChangeState' and isinstance(v[0], str):
                last_death = (e['t'], int.from_bytes(bytes.fromhex(v[0])[:4], 'little'))
            elif c == 'PuNpcInteractHello':
                dialog = v[0]
            elif c == 'PqQuestAccept':
                ev[v[0]].append(dict(base, kind='accept_request', npc_id=inst2npc.get(dialog), instance_source='last PuNpcInteractHello'))
            elif c == 'PrQuestAccept':
                ev[v[0]].append(dict(base, kind='accept_answer', items=sorted(set(_refs(v)))))
            elif c == 'PqQuestReport' and isinstance(v[0], str):
                b = bytes.fromhex(v[0]); inst = int.from_bytes(b[0:4], 'little'); q = int.from_bytes(b[4:8], 'little')
                ev[q].append(dict(base, kind='report_request', npc_id=inst2npc.get(inst or dialog),
                                  instance_source='request [0]' if inst else 'last PuNpcInteractHello',
                                  choice=int.from_bytes(b[8:12], 'little', signed=True)))
            elif c == 'PrQuestReport':
                ev[v[1]].append(dict(base, kind='report_answer', items=sorted(set(_refs(v))), ints=[x for x in v if isinstance(x, int)]))
            elif c == 'PdQuestUpdateMission' and isinstance(v[0], str):
                b = bytes.fromhex(v[0]); w = [int.from_bytes(b[i:i + 4], 'little') for i in range(0, len(b), 4)]
                ev[w[0]].append(dict(base, kind='mission_update', mission=w[1], fields=w[2:]))
            elif c == 'PdItemSpawn' and isinstance(v[1], int):
                src = mon.get(last_death[1]) if last_death and e['t'] - last_death[0] < 500 else None
                ev[('drop', v[1])].append(dict(base, kind='item_spawn', monster_id=src))
    return ev


def _refs(v):
    if isinstance(v, dict):
        if v.get('ref') == ITEM_REF:
            yield v['id']
        for x in v.values():
            yield from _refs(x)
    elif isinstance(v, list):
        for x in v:
            yield from _refs(x)


def main():
    Q, G, TT, M, N, I = T1('QuestTable'), T1('QuestGroupTable'), T1('TitleTable'), T1('MonsterTable'), T1('NpcTable'), T1('ItemTable')
    q2 = {r['id'] for r in load(J('analysis', 'dttb-json', 'T2', 'QuestTable.json'))}
    kq = {r['id']: r for r in load(J('analysis', 'dttb-json', 'QuestTable.json'))}
    kn = {r['id']: r.get('b0') for r in load(J('analysis', 'dttb-json', 'NpcTable.json'))}
    ki = {r['id']: r.get('b0') for r in load(J('analysis', 'dttb-json', 'ItemTable.json'))}
    enums = load(J(CAT, 'item-enums.json'))
    jobc = ['none', 'cadetFighter', 'cadetMagician', 'cadetArcher', 'cadetRogue', 'cadetVampire', 'cadetGuarder', 'cadetErif', 'cadetAron',
            'cadetBomby', 'regularFighter', 'regularMagician', 'regularArcher', 'regularRogue', 'regularVampire', 'regularGuarder',
            'regularErif', 'regularAron', 'regularBomby', 'warrior', 'knight', 'sorcerer', 'wizard', 'hunter', 'sniper', 'thief',
            'assassin', 'magnumVampire', 'vampire_2_2', 'thunderGuarder', 'guarder_2_2', 'masterErif', 'erif_2_2', 'roseAron',
            'aron_2_2', 'blastBomby', 'bomby_2_2', 'swordMaster', 'paladin', 'demonicRuler', 'holyMagician', 'beastMaster',
            'sharpshooter', 'darkWind', 'shadow', 'vampire_3_1', 'vampire_3_2', 'guarder_3_1', 'guarder_3_2', 'erif_3_1', 'erif_3_2',
            'aron_3_1', 'aron_3_2', 'bomby_3_1', 'bomby_3_2']          # exe JobClass array @0xe7c5b8 (position = value)
    ev = captures()
    issues = collections.defaultdict(list)
    quests, rows = [], []
    for qid, r in sorted(Q.items()):
        raw = {k: v for k, v in r.items() if k != 'id'}
        ms, ok = missions(r['b30']) if 'b30' in r else ([], True)
        if not ok:
            issues['b30_parse'].append(qid)
        ds, ok = drops(r['b31']) if 'b31' in r else ([], True)
        if not ok:
            issues['b31_parse'].append(qid)
        acc, ok1 = item_entries(r['b26']) if 'b26' in r else ([], True)
        rew, ok2 = item_entries(r['b37']) if 'b37' in r else ([], True)
        b38, ok3 = item_entries(r['b38']) if 'b38' in r else ([], True)
        for name, okx in (('b26', ok1), ('b37', ok2), ('b38', ok3)):
            if not okx:
                issues[name + '_parse'].append(qid)
        prereq = packed_list(r.get('b19')) if 'b19' in r else None
        if 'b19' in r and prereq is None:
            issues['b19_parse'].append(qid)
        jobs = packed_list(r.get('b21')) if 'b21' in r else None
        # reference checks
        for f in ('b15', 'b32'):
            if f in r and r[f] not in N:
                issues['npc_missing'].append((qid, f, r[f]))
        for e in ms:
            t = e.get('target')
            if e['kind'] == 0 and t not in M:
                issues['mission_monster_missing'].append((qid, t))
            if e['kind'] == 2 and t not in I:
                issues['mission_item_missing'].append((qid, t))
        for e in acc + rew + b38:
            if e['item'] not in I:
                issues['item_missing'].append((qid, e['item']))
        for e in ds:
            if e['item'] not in I:
                issues['drop_item_missing'].append((qid, e['item']))
            if e['kind'] == 0 and e['source'] not in M:
                issues['drop_monster_missing'].append((qid, e['source']))
        if 'b14' in r and r['b14'] not in Q:
            issues['next_missing'].append(qid)
        for p in prereq or []:
            if p not in Q:
                issues['prereq_missing'].append((qid, p))
        # captures
        cap = ev.get(qid, [])
        obs = collections.Counter((x['set'], x['kind']) for x in cap)
        acc_npc = [x for x in cap if x['kind'] == 'accept_request' and x['npc_id']]
        rep_npc = [x for x in cap if x['kind'] == 'report_request' and x['npc_id']]
        rep_ans = [x for x in cap if x['kind'] == 'report_answer']
        b35_seen = None
        if rep_ans and 'b35' in r:
            b35_seen = any(r['b35'] in x['ints'] for x in rep_ans)
        upd = [x for x in cap if x['kind'] == 'mission_update']
        mission_obs = {}
        for x in upd:
            mission_obs.setdefault(x['mission'], []).append(x['fields'][-1])
        drop_obs = []
        srcs = collections.defaultdict(set)
        for e in ds:
            srcs[e['item']].add(e['source'])
        for it, ss in srcs.items():                      # each spawn once per item, against all b31 sources of that item
            for x in ev.get(('drop', it), []):
                drop_obs.append(dict(set=x['set'], session=x['session'], t=x['t'], item=it, monster_id=x['monster_id'],
                                     matches_source=(x['monster_id'] in ss) if x['monster_id'] else None))
        q = dict(
            quest_id=qid, names=dict(t1_b0=r.get('b0'), korean_title=kq.get(qid, {}).get('b0'),
                                     name_source='K QuestTable b0 (reference only)' if qid in kq else None),
            t1_exists=True, t2_exists=qid in q2, k_exists=qid in kq, static_status='STATIC_CONFIRMED', raw=raw,
            npc=dict(start=dict(raw_field='b15', raw_value=r.get('b15'), korean_name=kn.get(r.get('b15')), status='CONFIRMED') if 'b15' in r else None,
                     report=dict(raw_field='b32', raw_value=r.get('b32'), korean_name=kn.get(r.get('b32')), status='CONFIRMED') if 'b32' in r else None),
            chain=dict(next_b14=r.get('b14'), prerequisites_b19=prereq, status='CONFIRMED'),
            requirements=dict(level_b17=dict(raw_field='b17', raw_value=r.get('b17'), status='LIKELY') if 'b17' in r else None,
                              job_b21=dict(raw_field='b21', raw_value=r.get('b21'), decoded=[jobc[j] if j < len(jobc) else None for j in jobs] if jobs else None,
                                           status='LIKELY') if 'b21' in r else None),
            group_b12=dict(raw_field='b12', raw_value=r['b12'], group_b0=G.get(r['b12'], {}).get('b0'), status='LIKELY') if 'b12' in r else None,
            missions=[dict(e, kind_name=KIND.get(e['kind'], (None, 'UNKNOWN'))[0], kind_status=KIND.get(e['kind'], (None, 'UNKNOWN'))[1],
                           target_korean=(kn.get(e.get('target')) if e['kind'] == 0 else ki.get(e.get('target')) if e['kind'] == 2 else None),
                           observed_final=mission_obs.get(k)) for k, e in enumerate(ms)] or None,
            drops=[dict(e, rate_note='raw; 1048576 = 2^20 (scale UNKNOWN)', item_korean=ki.get(e['item'])) for e in ds] or None,
            accept_items=[dict(e, korean=ki.get(e['item'])) for e in acc] or None,
            reward_items=[dict(e, korean=ki.get(e['item'])) for e in rew] or None,
            b38_items=[dict(e, status='UNKNOWN meaning') for e in b38] or None,
            reward_title_b40=dict(raw_value=r['b40'], title_b0=TT.get(r['b40'][1], {}).get('b0'), status='LIKELY') if 'b40' in r else None,
            reward_value_b35=dict(raw_field='b35', raw_value=r.get('b35'), status='LIKELY', seen_in_report=b35_seen) if 'b35' in r else None,
            observed=dict(counts={'%s:%s' % k: n for k, n in sorted(obs.items())},
                          accept_npc=[dict(set=x['set'], session=x['session'], npc_id=x['npc_id'], matches_b15=x['npc_id'] == r.get('b15')) for x in acc_npc],
                          report_npc=[dict(set=x['set'], session=x['session'], npc_id=x['npc_id'], source=x['instance_source'],
                                           choice=x['choice'], matches_b32=x['npc_id'] == r.get('b32')) for x in rep_npc],
                          accept_answer_items=sorted({i for x in cap if x['kind'] == 'accept_answer' for i in x['items']}),
                          report_answer_items=sorted({i for x in cap if x['kind'] == 'report_answer' for i in x['items']}),
                          drops=drop_obs),
            capture_status='CAPTURE_CONFIRMED' if cap else 'NOT_OBSERVED')
        quests.append(q)
        rows.append({'quest_id': qid, 'korean_title': q['names']['korean_title'], 't1_exists': 1, 't2_exists': int(qid in q2),
                     'static_status': 'STATIC_CONFIRMED', 'b15_start_npc': r.get('b15'), 'start_npc_korean': kn.get(r.get('b15')),
                     'b32_report_npc': r.get('b32'), 'report_npc_korean': kn.get(r.get('b32')), 'b14_next_quest': r.get('b14'),
                     'b19_prerequisites': ';'.join(map(str, prereq or [])), 'b17_level': r.get('b17'),
                     'b21_jobs': ';'.join(q['requirements']['job_b21']['decoded'] or []) if q['requirements']['job_b21'] and q['requirements']['job_b21']['decoded'] else '',
                     'b12_group': r.get('b12'),
                     'missions': ';'.join('%s:%s x%s' % (m['kind_name'] or 'kind%d' % m['kind'], m.get('target', '-'), m.get('count', '-')) for m in q['missions'] or []),
                     'drops': ';'.join('%s<-%s' % (d['item'], d['source']) for d in q['drops'] or []),
                     'accept_items_b26': ';'.join(str(e['item']) for e in acc), 'reward_items_b37': ';'.join(str(e['item']) for e in rew),
                     'b35': r.get('b35'), 'capture_status': q['capture_status'],
                     'observed': ';'.join('%s=%d' % (k, n) for k, n in q['observed']['counts'].items()),
                     **{b: (json.dumps(raw[b], ensure_ascii=False) if b in raw else '') for b in ['b%d' % i for i in range(46)]}})

    os.makedirs(CAT, exist_ok=True)
    fdefs = {}
    for i in range(46):
        b = 'b%d' % i
        vals = [r[b] for r in Q.values() if b in r]
        interp, st, ev_ = FIELDS.get(b, (None, 'UNKNOWN', ''))
        fdefs[b] = dict(raw_field=b, interpreted_field=interp, status=st if vals else 'ABSENT',
                        evidence=EV.get(ev_, ev_) if vals else 'never present in T1 QuestTable', filled=len(vals),
                        types=dict(collections.Counter(type(v).__name__ for v in vals)),
                        distinct=len({json.dumps(v, ensure_ascii=False) for v in vals}))
    fdefs['_mission_kinds'] = {str(k): dict(name=v[0], status=v[1]) for k, v in KIND.items()}
    fdefs['_evidence_rules'] = EV
    dump = lambda fn, o: json.dump(o, open(os.path.join(CAT, fn), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    dump('quest-field-definitions.json', fdefs)
    links = dict(npc_quest=[dict(quest=q['quest_id'], start=q['npc']['start']['raw_value'] if q['npc']['start'] else None,
                                 report=q['npc']['report']['raw_value'] if q['npc']['report'] else None) for q in quests],
                 quest_item=[dict(quest=q['quest_id'], role=role, item=e['item']) for q in quests
                             for role, lst in (('accept_b26', q['accept_items']), ('reward_b37', q['reward_items']), ('b38', q['b38_items']),
                                               ('mission_target', [m | {'item': m['target']} for m in q['missions'] or [] if m['kind'] == 2]),
                                               ('quest_drop', q['drops'])) for e in (lst or [])],
                 quest_monster=[dict(quest=q['quest_id'], role=role, monster=m) for q in quests
                                for role, m in ([('mission_kill', x['target']) for x in q['missions'] or [] if x['kind'] == 0] +
                                                [('drop_source', x['source']) for x in q['drops'] or [] if x['kind'] == 0])],
                 quest_chain=[dict(quest=q['quest_id'], next=q['chain']['next_b14'], prerequisites=q['chain']['prerequisites_b19']) for q in quests
                              if q['chain']['next_b14'] or q['chain']['prerequisites_b19']])
    dump('quest-links.json', links)
    sha = lambda p: hashlib.sha256(open(p, 'rb').read()).hexdigest()
    json.dump(dict(meta=dict(generated_by='tools/quest_catalog.py', records=len(quests),
                             questtable_dttb_sha256=dict(T1=sha(J('extracted', 'T1', 'GameDb', '@th', 'QuestTable.dttb')),
                                                         T2=sha(J('extracted', 'T2', 'GameDb', '@th', 'QuestTable.dttb')))),
                   quests=quests), open(os.path.join(CAT, 'quest-catalog.json'), 'w', encoding='utf-8'), ensure_ascii=False)
    with open(os.path.join(CAT, 'quest-catalog.csv'), 'w', encoding='utf-8-sig', newline='') as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys())); w.writeheader(); w.writerows(rows)
    print('quests', len(quests))
    verify(Q, quests, issues)


def verify(Q, quests, issues):
    orig = {qid: {k: v for k, v in r.items() if k != 'id'} for qid, r in Q.items()}
    res = dict(rows=dict(catalog=len(quests), questtable=len(Q)), duplicate_ids=len(quests) - len({q['quest_id'] for q in quests}),
               json_roundtrip_mismatch=sum(1 for q in quests if q['raw'] != orig[q['quest_id']]))
    n = bad = 0
    with open(os.path.join(CAT, 'quest-catalog.csv'), encoding='utf-8-sig') as f:
        for row in csv.DictReader(f):
            n += 1
            back = {b: json.loads(row[b]) for b in ['b%d' % i for i in range(46)] if row[b] != ''}
            bad += back != orig[int(row['quest_id'])]
    t2 = load(J('analysis', 'dttb-json', 'T2', 'QuestTable.json'))
    res.update(csv_rows=n, csv_roundtrip_mismatch=bad,
               t1_equals_t2=sorted(json.dumps(r, sort_keys=True) for r in Q.values()) == sorted(json.dumps(r, sort_keys=True) for r in t2),
               issues={k: v for k, v in issues.items()})
    obs = [q for q in quests if q['capture_status'] == 'CAPTURE_CONFIRMED']
    res['captured_quests'] = len(obs)
    res['accept_npc_vs_b15'] = collections.Counter(str(x['matches_b15']) + ':' + x['set'] for q in obs for x in q['observed']['accept_npc'])
    res['report_npc_vs_b32'] = collections.Counter(str(x['matches_b32']) + ':' + x['set'] + ':' + x['source'] for q in obs for x in q['observed']['report_npc'])
    res['b35_in_report'] = collections.Counter(str(q['reward_value_b35']['seen_in_report']) for q in obs if q['reward_value_b35'] and q['reward_value_b35']['seen_in_report'] is not None)
    res['reward_items_in_report'] = collections.Counter(
        str(set(e['item'] for e in q['reward_items'] or []) <= set(q['observed']['report_answer_items'])) for q in obs
        if q['observed']['report_answer_items'] and q['reward_items'])
    res['accept_items_in_accept_answer'] = collections.Counter(
        str(set(e['item'] for e in q['accept_items'] or []) <= set(q['observed']['accept_answer_items'])) for q in obs
        if q['observed']['accept_answer_items'] and q['accept_items'])
    res['mission_final_vs_count'] = collections.Counter(
        str(max(m['observed_final']) == m.get('count')) for q in obs for m in q['missions'] or [] if m.get('observed_final'))
    res['drops_vs_source'] = collections.Counter(str(d['matches_source']) for q in quests for d in (q['observed']['drops'] or []))
    json.dump(res, open(os.path.join(CAT, 'quest-catalog-verify.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1, default=str)
    print('verify:', json.dumps(res, ensure_ascii=False, default=str)[:2500])


if __name__ == '__main__':
    main()
