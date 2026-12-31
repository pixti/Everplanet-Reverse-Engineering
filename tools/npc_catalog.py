"""NPC Catalog (Data Catalog stage 3) - NpcTable + GameServiceType + shop + quest + T1/T2 capture. Read-only on inputs.

Kept apart on purpose:
  npc_id (NpcTable key, e.g. 4010003)  vs  instance id (map object id in captures, e.g. 0x70102001)
  STATIC_CONFIRMED  = the record / value exists in the T1 GameDb (NpcTable etc.)
  K_STATIC          = placement read from K (Korean official) map files - reference, not T1 data
  CAPTURE_CONFIRMED = seen in a T1/T2 real-server capture
  NOT_OBSERVED      = present in data, not seen in any capture (NOT the same as "does not exist in game")
  "service code meaning confirmed" (npc-services.json) vs "this NPC offers the service" (per NPC) are separate claims.

Inputs
  analysis/dttb-json/T1/NpcTable.json, QuestTable.json   (T1 decode, original deserializer)
  analysis/dttb-json/T2/NpcTable.json                     (T2 decode; dttb byte-identical to T1)
  analysis/dttb-json/NpcTable.json                        (K, Korean reference names)
  analysis/catalog/item-enums.json (GameServiceType), item-catalog.json (item links)
  extracted/T1/GameDb/@th/MapDb.bml.xml, extracted/official/Map/**.bml.xml (K map files, MoNpc)
  analysis/net/*/decoded.jsonl                            (T1-*, T2-* captures)
Outputs (analysis/catalog/)
  npc-catalog.json / npc-catalog.csv / npc-field-definitions.json / npc-services.json / npc-shop-links.json /
  npc-quest-links.json / npc-catalog-verify.json

usage:  python tools/npc_catalog.py      (after tools/item_structure.py and tools/item_catalog.py)
"""
import collections, csv, glob, hashlib, json, os, re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
J = lambda *p: os.path.join(ROOT, *p)
CAT = J('analysis', 'catalog')
ITEM_REF = '0xea46cc'
load = lambda p: json.load(open(p, encoding='utf-8'))

EV = {
    'svc_capture': 'every PuNpcInteractService code observed for an NPC instance (T1-1, T1-4, T2-C) is in that NPC\'s decoded b8 list; '
                   '12 NPC ids / 17 NPC-code pairs, 0 exceptions',
    'enum_rule': 'exe enum arrays: position = value (none=0); GameServiceType verified by captures 02/09/0x0e/0x10/0x16/0x21/0x33',
    'shop_capture': 'NPC 4010003 b9 lists 203010001 (T1-1 PqShopBuy at 0x70102001) and 203020001 (localhost PqShopBuy at 0x70102001)',
    'dialog_capture': 'b11 text after "start" == text of the captured PdNpcInteractResponse of the same NPC',
    'quest_npc': 'T1-1: accept NPC == QuestTable b15 5/5, report NPC == b32 5/5 (t1-coverage.md); rechecked below from captures',
    'map_rule': 'map id = MapGroup number*256 + Map id (MapDb); 258 = n1:2 Map/Evergreen/A2',
    'inst_rule': 'instance id = 0x70000000 | map<<12 | index; index = order of MoNpc in the map file (checked below per map)',
}
FIELDS = {
    'b0': ('name', 'LIKELY', 'string on 1142/1154; K same id = Korean NPC name'),
    'b1': ('title', 'LIKELY', 'K titles (무기 상인, 방어구 상인, 잡화상인…) agree with the decoded b8 services'),
    'b4': (None, 'UNKNOWN', '"a" on 14 records'),
    'b5': ('npc_reference', 'UNKNOWN', 'values are NpcTable ids (checked below); meaning UNKNOWN'),
    'b6': (None, 'UNKNOWN', '1..4, 40 records'), 'b7': (None, 'UNKNOWN', '20..49, 44 records'),
    'b8': ('service_list', 'CONFIRMED', 'svc_capture; values = GameServiceType (enum_rule)'),
    'b9': ('shop_list', 'CONFIRMED', 'shop_capture; entry layout [mask, item(bit0), qty(bit1), extra(bit2/bit3)] - '
                                      'item CONFIRMED, qty LIKELY, extra UNKNOWN'),
    'b10': (None, 'UNKNOWN', '2..22, 23 records'),
    'b11': ('dialog_script', 'CONFIRMED', 'dialog_capture (first text of "start")'),
    'b12': ('dialog_extra_keys', 'LIKELY', 'lists of (key, text) such as "Q1", "done", "GiveLvItem"'),
    'b13': (None, 'UNKNOWN', 'lists; some contain speech-like text and numbers (150000, 60000) - meaning UNKNOWN'),
}


def walk_refs(v):
    if isinstance(v, dict):
        if v.get('ref') == ITEM_REF:
            yield v['id']
        for x in v.values():
            yield from walk_refs(x)
    elif isinstance(v, list):
        for x in v:
            yield from walk_refs(x)


def decode_b8(v):
    """[count, payload] -> list of u32 service codes, or None if the count does not match.
    payload forms in the data: one int (count 1), one u64 holding two u32 (count 2), hex string of u32 LE (count 3..7)."""
    n, rest = v[0], v[1:]
    out = []
    for x in rest:
        if isinstance(x, str):
            b = bytes.fromhex(x)
            out += [int.from_bytes(b[i:i + 4], 'little') for i in range(0, len(b), 4)]
        elif isinstance(x, int) and n == 2 and len(rest) == 1:
            out += [x & 0xffffffff, x >> 32]
        else:
            out.append(x)
    return out if len(out) == n else None


def decode_b9(v):
    """[count, entries...]; entry = mask, then item ref if bit0, then the following ints up to the next entry.
    Entry starts are found from the item refs (every entry in the data has bit0). Returns (entries, ok)."""
    n = v[0]
    pos = [i for i, x in enumerate(v) if isinstance(x, dict) and x.get('ref') == ITEM_REF]
    entries = []
    for k, i in enumerate(pos):
        mask = v[i - 1]
        end = (pos[k + 1] - 1) if k + 1 < len(pos) else len(v)
        extra = v[i + 1:end]
        e = dict(mask=mask, item=v[i]['id'])
        if mask & 2 and extra:
            e['qty'] = extra[0]; extra = extra[1:]
        if extra:
            e['extra'] = extra
        entries.append(e)
    ok = len(entries) == n and all(isinstance(e['mask'], int) and e['mask'] & 1 for e in entries) and (not pos or pos[0] == 2)
    return entries, ok


def dialog_texts(b11):
    """texts following the key "start" in b11 (b11 = [n, ..., "start", text, ...])."""
    out = []
    for i, x in enumerate(b11 or []):
        if x == 'start' and i + 1 < len(b11) and isinstance(b11[i + 1], str):
            out.append(b11[i + 1])
    return out


def map_files():
    """(map id -> (path, name)) from T1 MapDb; map id = group number*256 + id."""
    t = open(J('extracted', 'T1', 'GameDb', '@th', 'MapDb.bml.xml'), encoding='utf-8').read()
    out = {}
    for gm in re.finditer(r'<MapGroup id="n(\d+)"[^>]*>(.*?)</MapGroup>', t, re.S):
        g = int(gm.group(1))
        for m in re.finditer(r'<Map id="(\d+)" name="([^"]*)" path="([^"]*)"', gm.group(2)):
            out[g * 256 + int(m.group(1))] = (m.group(3), m.group(2))
    return out


def k_placements(maps):
    """K map files: ordered MoNpc per map -> list of (map, index, npc_id, pos)."""
    out = []
    for mid, (path, name) in sorted(maps.items()):
        p = J('extracted', 'official', path + '.bml.xml')
        if not os.path.exists(p):
            continue
        for idx, m in enumerate(re.finditer(r'<MoNpc pos="([^"]*)" npcId="(\d+)"', open(p, encoding='utf-8', errors='replace').read())):
            out.append(dict(map=mid, map_path=path, map_name=name, index=idx, npc_id=int(m.group(2)),
                            pos=[float(x) for x in m.group(1).split()],
                            predicted_instance='0x%08X' % (0x70000000 | mid << 12 | idx)))
    return out


def captures():
    """per session: spawns, interactions. Instance -> npc id only from PdNpcAppear (never guessed)."""
    spawns, inter = [], []
    for f in sorted(glob.glob(J('analysis', 'net', '*', 'decoded.jsonl'))):
        sess = os.path.basename(os.path.dirname(f)); cset = sess[:2]
        cur_map, dialog, svc_inst = None, None, None
        for line in open(f, encoding='utf-8'):
            e = json.loads(line)
            if e.get('ev') != 'pkt' or not e.get('fields'):
                continue
            c, v = e['cls'], e['fields'].get('v')
            if not isinstance(v, list):
                v = []
            base = dict(set=cset, session=sess, t=e['t'], cls=c)
            if c == 'PdChaMoveZone' and len(v) > 1 and isinstance(v[1], int):
                cur_map = v[1]
            elif c == 'PdNpcAppear' and len(v) > 3:
                spawns.append(dict(base, instance=v[0], npc_id=v[1], x=v[2], y=v[3], map=cur_map))
            elif c == 'PuNpcInteractHello' and v:
                dialog = v[0]; inter.append(dict(base, kind='hello', instance=v[0]))
            elif c == 'PdNpcInteractResponse' and len(v) > 1:
                texts = [x for x in v if isinstance(x, str) and x not in ('', 'start')]
                inter.append(dict(base, kind='response', instance=v[1], texts=texts))
            elif c == 'PuNpcInteractService' and v:
                svc_inst = v[0] & 0xffffffff
                inter.append(dict(base, kind='service', instance=svc_inst, code=v[0] >> 32))
            elif c == 'PqQuestAccept' and v:
                inter.append(dict(base, kind='quest_accept', instance=dialog, quest=v[0], instance_source='last PuNpcInteractHello'))
            elif c == 'PqQuestReport' and v and isinstance(v[0], str):
                b = bytes.fromhex(v[0]); inst = int.from_bytes(b[0:4], 'little')
                inter.append(dict(base, kind='quest_report', instance=inst or dialog, quest=int.from_bytes(b[4:8], 'little'),
                                  instance_source='request field [0]' if inst else 'last PuNpcInteractHello (field [0] = 0)'))
            elif c == 'PqShopBuy' and v and isinstance(v[0], str):
                b = bytes.fromhex(v[0])
                inter.append(dict(base, kind='shop_buy', instance=int.from_bytes(b[0:4], 'little'),
                                  item=int.from_bytes(b[4:8], 'little'), qty=int.from_bytes(b[12:16], 'little'),
                                  total=int.from_bytes(b[16:20], 'little'), instance_source='request field [0]'))
            elif c in ('PqShopSell', 'PqShopRebuy'):
                inter.append(dict(base, kind='shop_sell' if c == 'PqShopSell' else 'shop_rebuy', instance=svc_inst,
                                  instance_source='last PuNpcInteractService'))
    return spawns, inter


def main():
    t1 = load(J('analysis', 'dttb-json', 'T1', 'NpcTable.json'))
    t2 = load(J('analysis', 'dttb-json', 'T2', 'NpcTable.json'))
    kn = {r['id']: r for r in load(J('analysis', 'dttb-json', 'NpcTable.json'))}
    quests = load(J('analysis', 'dttb-json', 'T1', 'QuestTable.json'))
    enums = load(J(CAT, 'item-enums.json'))
    gst = enums['GameServiceType']['values']
    items = {x['item_id']: x for x in load(J(CAT, 'item-catalog.json'))['items']}
    by_id = {r['id']: r for r in t1}
    t2ids = {r['id'] for r in t2}
    maps = map_files()
    kpl = k_placements(maps)
    spawns, inter = captures()

    inst2npc = {}                                  # (set, instance) -> npc id, from PdNpcAppear only
    conflicts = []
    for s in spawns:
        k = (s['set'], s['instance'])
        if k in inst2npc and inst2npc[k] != s['npc_id']:
            conflicts.append(dict(instance='0x%08X' % s['instance'], set=s['set'], ids=[inst2npc[k], s['npc_id']]))
        inst2npc.setdefault(k, s['npc_id'])
    for x in inter:
        x['npc_id'] = inst2npc.get((x['set'], x['instance']))

    # ---------------- services
    svc_obs = collections.defaultdict(set)             # npc -> codes observed
    for x in inter:
        if x['kind'] == 'service' and x['npc_id']:
            svc_obs[x['npc_id']].add(x['code'])
    services = {}
    for code, name in enumerate(gst):
        services[code] = dict(value=code, hex='0x%02X' % code, enum_name=name,
                              enum_source='GameClient.exe(T1) GameServiceType %s idx %d' % (enums['GameServiceType']['table_va'], code),
                              value_status='CONFIRMED' if name != 'none' else 'n/a',
                              meaning_capture_confirmed=False, meaning_evidence=None, static_npcs=[], capture_npcs=[])
    CAPTURE_MEANING = {0x02: 'shop window, PqShopBuy/PqShopSell/PqShopRebuy follow (T1-1, T1-4, T2-C)',
                       0x09: 'PqChaTransport follows (T1-4)', 0x0e: 'PdOnOpenPostBox follows (T1-4)',
                       0x10: 'guild search UI (T2, PdUiOpen name)', 0x16: 'PqGuildApplyMember follows (T1-4)',
                       0x21: 'PqRepair follows (T1-4)', 0x33: 'PqMonsterCardBookOpen follows (T1-4, T2)'}
    for code, ev in CAPTURE_MEANING.items():
        services[code].update(meaning_capture_confirmed=True, meaning_evidence=ev)
    b8_bad = []
    npc_services = {}
    for r in t1:
        if 'b8' in r:
            codes = decode_b8(r['b8'])
            if codes is None:
                b8_bad.append(r['id']); continue
            npc_services[r['id']] = codes
            for c in codes:
                if c in services:
                    services[c]['static_npcs'].append(r['id'])
    for npc, codes in svc_obs.items():
        for c in codes:
            services[c]['capture_npcs'].append(npc)
    svc_check = [(npc, sorted(c), sorted(npc_services.get(npc, [])), c <= set(npc_services.get(npc, []))) for npc, c in svc_obs.items()]

    # ---------------- shop
    shop, b9_bad, shop_item_missing = {}, [], []
    buys = collections.defaultdict(list)
    for x in inter:
        if x['kind'] == 'shop_buy':
            buys[(x['npc_id'], x['item'])].append(x)
    for r in t1:
        if 'b9' not in r:
            continue
        entries, ok = decode_b9(r['b9'])
        if not ok:
            b9_bad.append(r['id'])
        rows = []
        for e in entries:
            it = items.get(e['item'])
            if it is None:
                shop_item_missing.append((r['id'], e['item']))
            obs = buys.get((r['id'], e['item']), [])
            rows.append(dict(entry_mask=e['mask'], item_id=e['item'], qty=e.get('qty'), qty_status='LIKELY' if 'qty' in e else None,
                             extra=e.get('extra'), extra_status='UNKNOWN' if 'extra' in e else None,
                             item_in_catalog=it is not None,
                             item_class=((it or {}).get('classification', {}).get('item_class') or {}).get('decoded'),
                             item_price_b53=(it or {}).get('raw', {}).get('b53'),
                             listed='STATIC_CONFIRMED',
                             buy_observed=[dict(set=o['set'], session=o['session'], t=o['t'], qty=o['qty'], total=o['total'])
                                           for o in obs] or 'NOT_OBSERVED'))
        shop[r['id']] = dict(npc_id=r['id'], decode_ok=ok, entries=rows,
                             npc_offers_shop_service=bool({2, 3, 4, 5, 6, 7, 8} & set(npc_services.get(r['id'], []))))

    # ---------------- quests
    qlinks = []
    acc_obs = collections.defaultdict(list); rep_obs = collections.defaultdict(list)
    for x in inter:
        if x['kind'] == 'quest_accept':
            acc_obs[x['quest']].append(x)
        elif x['kind'] == 'quest_report':
            rep_obs[x['quest']].append(x)
    bad_q_npc = []
    for q in quests:
        s, rpt = q.get('b15'), q.get('b32')
        for n in (s, rpt):
            if isinstance(n, int) and n not in by_id:
                bad_q_npc.append((q['id'], n))
        if s is None and rpt is None and q['id'] not in acc_obs and q['id'] not in rep_obs:
            continue
        ao = [dict(set=o['set'], session=o['session'], t=o['t'], instance='0x%08X' % o['instance'] if o['instance'] else None,
                   npc_id=o['npc_id'], matches_b15=(o['npc_id'] == s) if o['npc_id'] else None) for o in acc_obs.get(q['id'], [])]
        ro = [dict(set=o['set'], session=o['session'], t=o['t'], instance='0x%08X' % o['instance'] if o['instance'] else None,
                   npc_id=o['npc_id'], instance_source=o['instance_source'],
                   matches_b32=(o['npc_id'] == rpt) if o['npc_id'] else None) for o in rep_obs.get(q['id'], [])]
        qlinks.append(dict(quest_id=q['id'], title_b0=q.get('b0'),
                           start_npc_b15=s, report_npc_b32=rpt, static_status='STATIC_CONFIRMED',
                           field_meaning_status=dict(b15='CONFIRMED', b32='CONFIRMED', b26='CONFIRMED', b37='CONFIRMED'),
                           accept_items_b26=sorted(set(walk_refs(q.get('b26')))), reward_items_b37=sorted(set(walk_refs(q.get('b37')))),
                           accept_observed=ao or 'NOT_OBSERVED', report_observed=ro or 'NOT_OBSERVED'))
    q_start = collections.defaultdict(list); q_rep = collections.defaultdict(list)
    for x in qlinks:
        if x['start_npc_b15']:
            q_start[x['start_npc_b15']].append(x['quest_id'])
        if x['report_npc_b32']:
            q_rep[x['report_npc_b32']].append(x['quest_id'])

    # ---------------- K placements vs captures
    inst_rule = []
    cap_inst = {(s['map'], s['instance']): s['npc_id'] for s in spawns if s['set'] == 'T1'}
    kp_by = collections.defaultdict(list)
    for p in kpl:
        kp_by[p['npc_id']].append(p)
        key = (p['map'], int(p['predicted_instance'], 16))
        if key in cap_inst:
            inst_rule.append((p['map'], p['predicted_instance'], p['npc_id'], cap_inst[key], p['npc_id'] == cap_inst[key]))
    cap_maps = sorted({s['map'] for s in spawns if s['set'] == 'T1'})
    map_count_cmp = {m: dict(k_movnpc=sum(1 for p in kpl if p['map'] == m),
                             t1_captured=len({s['instance'] for s in spawns if s['set'] == 'T1' and s['map'] == m})) for m in cap_maps}

    # ---------------- per NPC
    npcs, rows = [], []
    sp_by = collections.defaultdict(list)
    for s in spawns:
        sp_by[s['npc_id']].append(s)
    in_by = collections.defaultdict(list)
    for x in inter:
        if x['npc_id']:
            in_by[x['npc_id']].append(x)
    dialog_check = []
    for r in t1:
        nid = r['id']; raw = {k: v for k, v in r.items() if k != 'id'}
        codes = npc_services.get(nid)
        svc = [dict(raw_field='b8', value=c, hex='0x%02X' % c, enum_name=gst[c] if c < len(gst) else None,
                    enum_source='GameServiceType', provides_status='STATIC_CONFIRMED',
                    capture='CAPTURE_CONFIRMED' if c in svc_obs.get(nid, set()) else 'NOT_OBSERVED') for c in (codes or [])]
        insts = {}
        for s in sp_by.get(nid, []):
            k = (s['set'], s['instance'])
            d = insts.setdefault(k, dict(set=s['set'], instance='0x%08X' % s['instance'], map=s['map'],
                                         map_path=maps.get(s['map'], (None,))[0], pos_raw=[s['x'], s['y']], sessions=set()))
            d['sessions'].add(s['session'])
        ints = collections.Counter((x['set'], x['kind']) for x in in_by.get(nid, []))
        resp_texts = {t for x in in_by.get(nid, []) if x['kind'] == 'response' for t in x['texts']}
        dtexts = dialog_texts(r.get('b11'))
        if resp_texts:
            dialog_check.append((nid, bool(set(dtexts) & resp_texts)))
        spawned = bool(insts)
        npc = dict(npc_id=nid, id_group=nid // 10000, id_sub=(nid // 10000) % 100,
                   names=dict(t1_b0=r.get('b0'), t1_b1=r.get('b1'), korean_name=kn.get(nid, {}).get('b0'),
                              korean_title=kn.get(nid, {}).get('b1'), name_source='K NpcTable b0/b1 (reference only)' if nid in kn else None),
                   t1_exists=True, t2_exists=nid in t2ids, k_exists=nid in kn, static_status='STATIC_CONFIRMED',
                   raw=raw,
                   services=svc or None, services_decode_ok=(codes is not None) if 'b8' in r else None,
                   shop=dict(listed_items=len(shop[nid]['entries']), decode_ok=shop[nid]['decode_ok']) if nid in shop else None,
                   quests=dict(start_b15=q_start.get(nid, []), report_b32=q_rep.get(nid, [])),
                   dialog_start_texts=len(dtexts),
                   k_static_placements=[dict(p, status='K_STATIC') for p in kp_by.get(nid, [])],
                   capture_spawns=[dict(d, sessions=sorted(d['sessions']), status='CAPTURE_CONFIRMED') for d in insts.values()],
                   capture_interactions={'%s:%s' % k: n for k, n in sorted(ints.items())},
                   capture_status='CAPTURE_CONFIRMED' if spawned else 'NOT_OBSERVED')
        npcs.append(npc)
        rows.append({
            'npc_id': nid, 'id_group': nid // 10000, 'korean_name': npc['names']['korean_name'], 'korean_title': npc['names']['korean_title'],
            'name_source': 'K' if nid in kn else '', 't1_exists': 1, 't2_exists': int(nid in t2ids), 'static_status': 'STATIC_CONFIRMED',
            'b8_services': ';'.join('%s=%s' % (s['hex'], s['enum_name']) for s in svc), 'b8_status': 'CONFIRMED' if svc else '',
            'services_capture_confirmed': ';'.join(s['hex'] for s in svc if s['capture'] == 'CAPTURE_CONFIRMED'),
            'shop_items': npc['shop']['listed_items'] if npc['shop'] else '',
            'quest_start_b15': ';'.join(map(str, npc['quests']['start_b15'])), 'quest_report_b32': ';'.join(map(str, npc['quests']['report_b32'])),
            'k_static_maps': ';'.join(sorted({str(p['map']) for p in kp_by.get(nid, [])})),
            'capture_instances': ';'.join('%s:%s@%s' % (d['set'], d['instance'], d['map']) for d in insts.values()),
            'capture_status': npc['capture_status'],
            'capture_interactions': ';'.join('%s=%d' % (k, n) for k, n in npc['capture_interactions'].items()),
            **{b: (json.dumps(raw[b], ensure_ascii=False) if b in raw else '') for b in ['b%d' % i for i in range(14)]}})

    os.makedirs(CAT, exist_ok=True)
    dump = lambda fn, o, ind=1: json.dump(o, open(os.path.join(CAT, fn), 'w', encoding='utf-8'), ensure_ascii=False, indent=ind,
                                          default=lambda x: sorted(x) if isinstance(x, set) else str(x))
    # field definitions + stats
    fdefs = {}
    for i in range(14):
        b = 'b%d' % i
        vals = [r[b] for r in t1 if b in r]
        interp, st, ev = FIELDS.get(b, (None, 'UNKNOWN', 'no evidence'))
        fdefs[b] = dict(raw_field=b, interpreted_field=interp, status=st if vals else 'ABSENT', evidence=EV.get(ev, ev) if vals else
                        'never present in T1 NpcTable', filled=len(vals), fill_pct=round(100 * len(vals) / len(t1), 1),
                        types=dict(collections.Counter(type(v).__name__ for v in vals)),
                        distinct=len({json.dumps(v, ensure_ascii=False) for v in vals}),
                        top=[[json.loads(x) if len(x) < 150 else x[:150], n] for x, n in
                             collections.Counter(json.dumps(v, ensure_ascii=False) for v in vals).most_common(5)])
    b5ref = [r['b5'] for r in t1 if 'b5' in r]
    fdefs['_notes'] = dict(b5_values_in_npctable='%d/%d' % (sum(v in by_id for v in b5ref), len(b5ref)),
                           evidence_rules=EV, id_rule='npc_id = 4XX_YYYY: 400-408, 499 groups; meaning of group UNKNOWN (see report)',
                           b8_decode_failures=b8_bad, b9_decode_failures=b9_bad)
    dump('npc-field-definitions.json', fdefs)
    dump('npc-services.json', dict(rule=EV['enum_rule'], note='value/meaning (this file) and "NPC provides it" (npc-catalog services) are separate claims',
                                   services=[dict(s, static_npcs=sorted(set(s['static_npcs'])), capture_npcs=sorted(set(s['capture_npcs'])))
                                             for s in services.values()]))
    dump('npc-shop-links.json', dict(layout='b9 = [count, (mask, item ref if bit0, qty if bit1, extra if bit2/bit3)...]',
                                     status=dict(listed='STATIC_CONFIRMED (item appears in NpcTable b9)',
                                                 buyable_on_t1='only where buy_observed; otherwise NOT_OBSERVED'),
                                     shops=list(shop.values())))
    dump('npc-quest-links.json', dict(rule=EV['quest_npc'], quests=qlinks))
    sha = lambda p: hashlib.sha256(open(p, 'rb').read()).hexdigest()
    meta = dict(generated_by='tools/npc_catalog.py', records=len(npcs),
                npctable_dttb_sha256=dict(T1=sha(J('extracted', 'T1', 'GameDb', '@th', 'NpcTable.dttb')),
                                          T2=sha(J('extracted', 'T2', 'GameDb', '@th', 'NpcTable.dttb'))),
                instance_conflicts=conflicts, service_capture_check=svc_check, dialog_check=dialog_check,
                instance_rule_check=inst_rule, map_count_compare=map_count_cmp)
    json.dump(dict(meta=meta, npcs=npcs), open(os.path.join(CAT, 'npc-catalog.json'), 'w', encoding='utf-8'), ensure_ascii=False,
              default=lambda x: sorted(x) if isinstance(x, set) else str(x))
    with open(os.path.join(CAT, 'npc-catalog.csv'), 'w', encoding='utf-8-sig', newline='') as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys())); w.writeheader(); w.writerows(rows)
    print('npcs', len(npcs))
    verify(t1, t2, by_id, gst, shop_item_missing, bad_q_npc, conflicts, svc_check, inst_rule, dialog_check, b8_bad, b9_bad)


def verify(t1, t2, by_id, gst, shop_item_missing, bad_q_npc, conflicts, svc_check, inst_rule, dialog_check, b8_bad, b9_bad):
    cat = load(os.path.join(CAT, 'npc-catalog.json'))['npcs']
    orig = {r['id']: {k: v for k, v in r.items() if k != 'id'} for r in t1}
    res = dict(rows=dict(catalog=len(cat), npctable=len(t1)), duplicate_ids=len(cat) - len({x['npc_id'] for x in cat}),
               json_roundtrip_mismatch=sum(1 for x in cat if x['raw'] != orig[x['npc_id']]))
    bad = n = 0
    with open(os.path.join(CAT, 'npc-catalog.csv'), encoding='utf-8-sig') as f:
        for row in csv.DictReader(f):
            n += 1
            back = {b: json.loads(row[b]) for b in ['b%d' % i for i in range(14)] if row[b] != ''}
            bad += back != orig[int(row['npc_id'])]
    res.update(csv_rows=n, csv_roundtrip_mismatch=bad, t1_equals_t2=sorted(json.dumps(r, sort_keys=True) for r in t1) ==
               sorted(json.dumps(r, sort_keys=True) for r in t2))
    res['enum_errors'] = sum(1 for x in cat for s in (x['services'] or []) if s['enum_name'] != (gst[s['value']] if s['value'] < len(gst) else None))
    res['services_out_of_enum'] = sorted({s['value'] for x in cat for s in (x['services'] or []) if s['value'] >= len(gst)})
    res['b8_decode_failures'] = b8_bad
    res['b9_decode_failures'] = b9_bad
    res['shop_items_not_in_item_catalog'] = shop_item_missing
    res['quest_npc_refs_not_in_npctable'] = bad_q_npc
    res['instance_to_npc_conflicts'] = conflicts
    res['service_capture_vs_b8'] = dict(npcs=len(svc_check), all_in_b8=all(x[3] for x in svc_check),
                                        exceptions=[x for x in svc_check if not x[3]])
    res['instance_rule_vs_capture'] = dict(checked=len(inst_rule), match=sum(1 for x in inst_rule if x[4]),
                                           mismatch=[x for x in inst_rule if not x[4]])
    res['dialog_b11_vs_response'] = dict(npcs=len(dialog_check), match=sum(1 for x in dialog_check if x[1]),
                                         mismatch=[x[0] for x in dialog_check if not x[1]])
    res['status_separation'] = dict(
        capture_confirmed_without_spawn=sum(1 for x in cat if x['capture_status'] == 'CAPTURE_CONFIRMED' and not x['capture_spawns']),
        not_observed_with_spawn=sum(1 for x in cat if x['capture_status'] == 'NOT_OBSERVED' and x['capture_spawns']),
        k_static_marked_capture=sum(1 for x in cat for p in x['k_static_placements'] if p['status'] != 'K_STATIC'))
    json.dump(res, open(os.path.join(CAT, 'npc-catalog-verify.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1, default=str)
    print('verify:', json.dumps(res, ensure_ascii=False, default=str)[:3000])


if __name__ == '__main__':
    main()
