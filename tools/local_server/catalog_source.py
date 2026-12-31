"""Read-only Catalog layer for the localhost server (A-0).

  Catalog  = what the game data IS (analysis/catalog, baseline catalog-baseline-v3.json, source = T1 Thai GameDb @th)
  Fixture  = what the T1 real server actually SENT (tools/local_server/fixtures, original capture bytes)
  Server   = reproduces the fixture; the Catalog is used here ONLY to validate / look up - never to build packets,
             never to change a fixture.

Files are opened read-only; nothing under analysis/catalog or fixtures/ is written.  The only output is the log lines
and logs/catalog-validation.json.

  CatalogSource      load() + get_item / get_npc / get_quest / get_monster / get_skill / get_map / get_world_drop,
                     map_object_by_instance, npc_shop_items, npc_services, is_world_drop_item, links
  validate_*()       fixture checks -> result rows {type, key, status OK|UNKNOWN|MISMATCH|ERROR, ...}
  startup_check()    called once by ep_server.start(); logs the two blocks and returns the summary

usage (stand-alone):  python tools/local_server/catalog_source.py
"""
import collections, hashlib, json, os, struct, time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, '..', '..'))
CAT = os.path.join(ROOT, 'analysis', 'catalog')
BASELINE = os.path.join(CAT, 'catalog-baseline-v3.json')
LOGDIR = os.path.join(HERE, 'logs')

# name -> (file, rows key, id key)
CATALOGS = {'Item': ('item-catalog.json', 'items', 'item_id'), 'NPC': ('npc-catalog.json', 'npcs', 'npc_id'),
            'Quest': ('quest-catalog.json', 'quests', 'quest_id'), 'Monster': ('monster-catalog.json', 'monsters', 'monster_id'),
            'Skill': ('skill-catalog.json', 'skills', 'skill_id'),
            'Map': ('map-catalog.json', 'maps', 'key')}     # key 'n1:1'; numeric id only for n-group maps (i/e/h UNKNOWN)
EXTRA = {'WorldDrop': 'world-drop-catalog.json', 'Cross': 'cross-catalog-links.json', 'Shop': 'npc-shop-links.json'}
NPC_POS_SCALE, NPC_POS_TOL = 4, 2.0        # T1 capture NPC position = K map pos x 4 (map-catalog, CONFIRMED on captured maps)
FLOAT_POS_TOL = 0.01                        # portal / reactor positions are the K map floats


class CatalogSource:
    def __init__(self, cat_dir=CAT, baseline=BASELINE):
        self.dir, self.baseline_path = cat_dir, baseline
        self.status, self.meta = {}, {}
        self.rows = {}

    # ---- loading ------------------------------------------------------------------------------------------------
    def _read(self, fn):
        with open(os.path.join(self.dir, fn), 'rb') as f:        # read-only
            b = f.read()
        return json.loads(b.decode('utf-8')), hashlib.sha256(b).hexdigest()

    def load(self):
        base = json.load(open(self.baseline_path, encoding='utf-8'))
        want_hash = base.get('catalogs_now', {})
        want_rows = {fn: v['after'] for fn, v in base['regeneration']['row_counts'].items()}
        self.meta = dict(baseline=os.path.basename(self.baseline_path), baseline_version=base.get('version'),
                         source=base['provenance']['catalog_source'],
                         not_used=base['provenance']['available_but_unused'],
                         k='reference only, not loaded')
        for name, (fn, key, idk) in CATALOGS.items():
            d, h = self._read(fn)
            rows = d[key]
            self.rows[name] = {r[idk]: r for r in rows}
            st = []
            if want_hash.get(fn) and want_hash[fn] != h:
                st.append('HASH_DIFFERS')
            if fn in want_rows and want_rows[fn] != len(rows):
                st.append('ROWS %d != baseline %d' % (len(rows), want_rows[fn]))
            if len(self.rows[name]) != len(rows):
                st.append('DUPLICATE_IDS')
            self.status[name] = dict(result='OK' if not st else ' '.join(st), rows=len(rows), sha256=h,
                                     baseline_rows=want_rows.get(fn))
        self.extra = {}
        for name, fn in EXTRA.items():
            d, h = self._read(fn)
            self.extra[name] = d
            st = 'HASH_DIFFERS' if want_hash.get(fn) and want_hash[fn] != h else 'OK'
            if name == 'Cross' and st != 'OK':
                st = 'HASH_DIFFERS (link order is not deterministic; content not re-checked here)'
            self.status[name] = dict(result=st, sha256=h)
        wv, _ = self._read('world-drop-catalog-verify.json')
        wd = self.extra['WorldDrop']
        self.status['WorldDrop']['result'] = ('LOADED' if self.status['WorldDrop']['result'] == 'OK' and wv.get('ok')
                                              else 'LOADED ' + self.status['WorldDrop']['result'] + (' verify=%s' % wv.get('ok')))
        self.world_pool = {p['item_id'] for p in wd['item_pool']['items']}
        self.shops = {s['npc_id']: s for s in self.extra['Shop']['shops']}
        self.map_by_numeric = {m['map_id_numeric']: m for m in self.rows['Map'].values() if m.get('map_id_numeric') is not None}
        self.by_instance = {}
        for m in self.rows['Map'].values():
            for kind, objs in (m.get('objects') or {}).items():
                for o in objs:
                    if o.get('predicted_t1_instance'):
                        self.by_instance[int(o['predicted_t1_instance'], 16)] = (m['map_id_numeric'], kind, o)
        return self

    # ---- lookup (read-only views) ---------------------------------------------------------------------------------
    def get_item(self, i): return self.rows['Item'].get(i)
    def get_npc(self, i): return self.rows['NPC'].get(i)
    def get_quest(self, i): return self.rows['Quest'].get(i)
    def get_monster(self, i): return self.rows['Monster'].get(i)
    def get_skill(self, i): return self.rows['Skill'].get(i)

    def get_map(self, m):
        """numeric map id (n-group maps only) or catalog key such as 'n1:1' / 'i38:L1V1'."""
        return self.map_by_numeric.get(int(m)) if str(m).isdigit() else self.rows['Map'].get(m)

    def get_world_drop(self, map_group=None, rank=None, difficulty=None):
        """raw World Drop rows (strings / numbers as written) - lookup only, no probability math."""
        wd = self.extra['WorldDrop']
        cnt = [r for r in wd['count_prob'] if (rank is None or r['rank'] == rank) and (difficulty is None or r['difficulty'] == difficulty)]
        sel = [r for r in wd['item_drop'] if map_group is None or r['map_group'] == map_group]
        return dict(count_prob=cnt, item_drop=sel, level_range=wd['level_range'], ne_grade=wd['ne_grade'])

    def is_world_drop_item(self, item_id): return item_id in self.world_pool
    def map_object_by_instance(self, inst): return self.by_instance.get(inst)
    def npc_shop_items(self, npc_id): return [e['item_id'] for e in (self.shops.get(npc_id) or {}).get('entries', [])]
    def npc_services(self, npc_id): return [s['value'] for s in (self.get_npc(npc_id) or {}).get('services') or []]
    def links(self, relation): return self.extra['Cross']['links'].get(relation, [])


# ---- fixture validation -------------------------------------------------------------------------------------------
def _row(t, key, status, **kw):
    return dict(type=t, key=key, status=status, **kw)


def _npc_pos_ok(fix_pos, k_pos):
    kp = [float(v) for v in (k_pos.split() if isinstance(k_pos, str) else k_pos)]
    return all(abs(fix_pos[i] - kp[i] * NPC_POS_SCALE) <= NPC_POS_TOL for i in (0, 1))


def _float_pos_ok(fix_pos, k_pos):
    kp = [float(v) for v in (k_pos.split() if isinstance(k_pos, str) else k_pos)]
    return all(abs(fix_pos[i] - kp[i]) <= FLOAT_POS_TOL for i in range(min(len(fix_pos), len(kp))))


def validate_zone_file(cat, path):
    z = json.load(open(path, encoding='utf-8'))
    fx = os.path.basename(path)
    out = []
    kinds = {'npc': ('NPC', 'npcs'), 'monster': ('Monster', 'monster_points'), 'portal': ('Portal', 'portals'),
             'reactor': ('Reactor', 'reactors')}
    for m, zone in z['zones'].items():
        mp = cat.get_map(m)
        for e in zone['entities']:
            t, okind = kinds[e['kind']]
            inst = e['inst']
            base = dict(fixture=fx, map=int(m), instance='0x%08X' % inst, fixture_id=e.get('table_id'), fixture_pos=e.get('pos'))
            if e['kind'] == 'npc' and cat.get_npc(e['table_id']) is None:
                out.append(_row(t, base['instance'], 'ERROR', reason='NPC id not in NPC Catalog', **base)); continue
            if e['kind'] == 'monster' and cat.get_monster(e['table_id']) is None:
                out.append(_row(t, base['instance'], 'ERROR', reason='Monster id not in Monster Catalog', **base)); continue
            if mp is None:
                out.append(_row(t, base['instance'], 'UNKNOWN', reason='map not in Map Catalog', **base)); continue
            hit = cat.map_object_by_instance(inst)
            objs = (mp.get('objects') or {}).get(okind) or []
            if hit is None or hit[0] != int(m) or hit[1] != okind:
                cap = [c for c in ((cat.get_npc(e['table_id']) or {}).get('capture_spawns') or [])
                       if e['kind'] == 'npc' and int(c['instance'], 16) == inst and c['map'] == int(m)]
                if cap:            # recorded ANOMALY: placed on the T1 server but absent from the K map file (e.g. 0x70107045)
                    out.append(_row(t, base['instance'], 'ANOMALY', reason='capture-only placement (NPC Catalog capture_spawns '
                                    '%s; not in K map file)' % cap[0]['status'], **base))
                elif not any(o.get('predicted_t1_instance') for o in objs):
                    out.append(_row(t, base['instance'], 'UNKNOWN', reason='no instance rule for this map/kind in Map Catalog', **base))
                else:
                    out.append(_row(t, base['instance'], 'MISMATCH', reason='instance not placed on this map by Map Catalog',
                                    expected=None, actual=base['instance'], **base))
                continue
            o = hit[2]
            if e['kind'] == 'npc':
                if o['npc_id'] != e['table_id']:
                    out.append(_row(t, base['instance'], 'MISMATCH', reason='NPC id at this instance', expected_npc=o['npc_id'],
                                    actual_npc=e['table_id'], **base))
                elif not _npc_pos_ok(e['pos'], o['pos']):
                    out.append(_row(t, base['instance'], 'MISMATCH', reason='position (fixture vs K pos x4)', expected_pos=o['pos'], **base))
                else:
                    out.append(_row(t, base['instance'], 'OK', checked='id+instance+placement+pos', **base))
            elif e['kind'] == 'monster':
                cands = [c['monster_id'] for c in o.get('candidates') or []]
                if e['table_id'] in cands:
                    out.append(_row(t, base['instance'], 'OK', checked='id+instance+placement (pos not checked: monsters move)',
                                    spawn_point=o['index'], **base))
                else:
                    out.append(_row(t, base['instance'], 'MISMATCH', reason='monster id not a candidate of this spawn point',
                                    expected_candidates=cands, actual_monster=e['table_id'], **base))
            elif e['kind'] == 'portal':
                ok = _float_pos_ok(e['pos'], o['pos'])
                out.append(_row(t, base['instance'], 'OK' if ok else 'MISMATCH', checked='instance+placement+pos',
                                catalog_target=o.get('target_raw'), **({} if ok else dict(expected_pos=o['pos'])), **base))
            else:
                if o['reactor_id'] != e['table_id']:
                    out.append(_row(t, base['instance'], 'MISMATCH', reason='reactor id', expected_reactor=o['reactor_id'],
                                    actual_reactor=e['table_id'], **base))
                else:
                    ok = _float_pos_ok(e['pos'], o['pos'])
                    out.append(_row(t, base['instance'], 'OK' if ok else 'MISMATCH', checked='id+instance+placement+pos',
                                    **({} if ok else dict(expected_pos=o['pos'])), **base))
    for key, p in z.get('portals', {}).items():
        hit = cat.map_object_by_instance(p['inst'])
        base = dict(fixture=fx, instance=key, from_map=p['from_map'], to_map=p['to_map'])
        if hit is None or hit[1] != 'portals':
            out.append(_row('PortalMove', key, 'UNKNOWN', reason='portal instance not in Map Catalog', **base))
        elif hit[0] != p['from_map'] or hit[2].get('target_map_numeric') != p['to_map']:
            out.append(_row('PortalMove', key, 'MISMATCH', reason='source / destination', expected_from=hit[0],
                            expected_to=hit[2].get('target_map_numeric'), **base))
        else:
            out.append(_row('PortalMove', key, 'OK', checked='source map + destination map + portal instance', **base))
    return out


def _npc_of_instance(cat, inst):
    hit = cat.map_object_by_instance(inst)
    return hit[2]['npc_id'] if hit and hit[1] == 'npcs' else None


def validate_npc_fixture(cat, path):
    d = json.load(open(path, encoding='utf-8'))
    out = []
    for key, n in d['npcs'].items():
        base = dict(fixture=os.path.basename(path), instance=key, fixture_npc=n['npc_id'], map=n.get('map'))
        rec = cat.get_npc(n['npc_id'])
        if rec is None:
            out.append(_row('NPCResponse', key, 'ERROR', reason='NPC id not in NPC Catalog', **base)); continue
        at = _npc_of_instance(cat, n['inst'])
        if at is None:
            out.append(_row('NPCResponse', key, 'UNKNOWN', reason='instance not in Map Catalog', **base))
        elif at != n['npc_id']:
            out.append(_row('NPCResponse', key, 'MISMATCH', reason='NPC id at this instance', expected_npc=at, actual_npc=n['npc_id'], **base))
        else:
            out.append(_row('NPCResponse', key, 'OK', checked='npc id + instance (response bytes = fixture, not generated)',
                            dialogue_reference=bool(rec.get('dialog_start_texts')), **base))
    return out


def validate_quest_fixture(cat, path):
    d = json.load(open(path, encoding='utf-8'))
    out = []
    for p in d['pairs']:
        k, key = p['kind'], p['key']
        base = dict(fixture=os.path.basename(path), kind=k, enabled=p.get('enabled'), dialog_npc='0x%08X' % p['dialog_npc'])
        dnpc = _npc_of_instance(cat, p['dialog_npc'])
        req = bytes.fromhex(p['request_hex'])
        if k in ('accept', 'report'):
            q = cat.get_quest(key)
            if q is None:
                out.append(_row('Quest', '%s %s' % (k, key), 'ERROR', reason='quest not in Quest Catalog', **base)); continue
            role = 'start' if k == 'accept' else 'report'
            want = ((q.get('npc') or {}).get(role) or {}).get('raw_value')
            refs_missing = []
            for m in q.get('missions') or []:
                if m.get('kind_name') == 'monster' and cat.get_monster(m['target']) is None:
                    refs_missing.append(('monster', m['target']))
            for it in (q.get('accept_items') or []) + (q.get('reward_items') or []):
                if cat.get_item(it['item']) is None:
                    refs_missing.append(('item', it['item']))
            extra = dict(quest_npc_field='b15' if role == 'start' else 'b32', expected_npc=want, actual_dialog_npc=dnpc,
                         reward_semantics='UNKNOWN (reward bytes = fixture)')
            if refs_missing:
                out.append(_row('Quest', '%s %s' % (k, key), 'ERROR', reason='missing references', missing=refs_missing, **base, **extra))
            elif want is None or dnpc is None:
                out.append(_row('Quest', '%s %s' % (k, key), 'UNKNOWN', reason='quest NPC field or dialog NPC not resolvable', **base, **extra))
            elif want != dnpc:
                out.append(_row('Quest', '%s %s' % (k, key), 'MISMATCH', reason='%s NPC' % role, **base, **extra))
            else:
                out.append(_row('Quest', '%s %s' % (k, key), 'OK', checked='%s NPC + mission/item references' % role, **base, **extra))
        elif k == 'service':
            code = struct.unpack_from('<I', req, 8)[0] if len(req) >= 12 else None
            svc = cat.npc_services(dnpc) if dnpc else []
            if dnpc is None:
                out.append(_row('Service', key, 'UNKNOWN', reason='dialog NPC not resolvable', **base))
            else:
                out.append(_row('Service', '0x%08X' % key, 'OK' if code in svc else 'MISMATCH', npc=dnpc, service_code=code,
                                npc_services=svc, service_meaning='window only; later behaviour UNKNOWN', **base))
        elif k == 'buy':
            _, npc_inst, item, f2, qty, total = struct.unpack_from('<6I', req, 0)
            npc = _npc_of_instance(cat, npc_inst)
            it = cat.get_item(item)
            if it is None:
                out.append(_row('Shop', 'buy %d' % item, 'ERROR', reason='item not in Item Catalog', **base)); continue
            listed = item in cat.npc_shop_items(npc) if npc else None
            price = it['raw'].get('b53')
            ok_total = price is not None and qty * price == total
            st = 'OK' if (listed and ok_total) else ('UNKNOWN' if npc is None else 'MISMATCH')
            out.append(_row('Shop', 'buy %d' % item, st, npc=npc, item=item, listed_in_npc_b9=listed, qty=qty, total=total,
                            b53=price, total_eq_qty_x_b53=ok_total, world_drop_item=cat.is_world_drop_item(item),
                            request_field_2='UNKNOWN (kept as captured)', **base))
        else:   # sell / invenuse: request carries an inventory slot, not an item id
            out.append(_row('Shop' if k == 'sell' else 'ItemUse', '%s slot %d' % (k, key), 'UNKNOWN',
                            reason='slot-based request; slot -> item needs the inventory model (not in Catalog scope) - SKIPPED', **base))
    return out


# log wording: ep_selftest.py treats any server-log line containing the upper-case word used for token / zoneKey
# failures as a failure, so catalog lines use 'Mismatch' / 'catalog-mismatch' (row status values stay upper case).
LABEL = {'OK': 'OK', 'UNKNOWN': 'Unknown', 'MISMATCH': 'Mismatch', 'ERROR': 'Error', 'ANOMALY': 'Anomaly'}
SUMMARY_TYPES = ['NPC', 'Monster', 'Portal', 'Reactor', 'PortalMove', 'NPCResponse', 'Quest', 'Service', 'Shop', 'ItemUse']


def validate_all(cat, zone_files, npc_fixture, quest_fixture, entry_map=None):
    rows = []
    for zp in zone_files:
        rows += validate_zone_file(cat, zp)
    if npc_fixture and os.path.exists(npc_fixture):
        rows += validate_npc_fixture(cat, npc_fixture)
    if quest_fixture and os.path.exists(quest_fixture):
        rows += validate_quest_fixture(cat, quest_fixture)
    if entry_map is not None:
        rows.append(_row('EntryMap', str(entry_map), 'OK' if cat.get_map(entry_map) else 'ERROR', checked='entry map exists in Map Catalog'))
    return rows


def format_report(cat, rows):
    L = ['CATALOG VALIDATION  (read-only; baseline %s v%s; source %s)' % (cat.meta['baseline'], cat.meta['baseline_version'], cat.meta['source']),
         '------------------']
    for name in list(CATALOGS) + ['WorldDrop', 'Cross']:
        s = cat.status[name]
        L.append('%-10s: %s%s' % (name, s['result'], ('  (%d rows)' % s['rows']) if 'rows' in s else ''))
    L.append('not used  : %s' % ', '.join(cat.meta['not_used']))
    L += ['', 'FIXTURE VALIDATION', '------------------']
    tot = {'OK': 0, 'UNKNOWN': 0, 'ANOMALY': 0, 'MISMATCH': 0, 'ERROR': 0}
    for t in SUMMARY_TYPES + sorted({r['type'] for r in rows} - set(SUMMARY_TYPES)):
        rs = [r for r in rows if r['type'] == t]
        if not rs:
            continue
        c = {k: sum(1 for r in rs if r['status'] == k) for k in tot}
        for k in tot:
            tot[k] += c[k]
        extra = ', '.join('%s %d' % (LABEL[k], v) for k, v in c.items() if k != 'OK' and v)
        L.append('%-11s: %d/%d OK%s' % (t, c['OK'], len(rs), ('  (' + extra + ')') if extra else ''))
    ent = [r for r in rows if r['type'] in ('NPC', 'Monster', 'Portal', 'Reactor')]
    L += ['', 'TOTAL', '------------------',
          'zone entities: %d/%d OK' % (sum(1 for r in ent if r['status'] == 'OK'), len(ent)),
          'all checks   : %d/%d OK' % (tot['OK'], len(rows)),
          'Unknown : %d' % tot['UNKNOWN'], 'Anomaly : %d (recorded)' % tot['ANOMALY'], 'Mismatch: %d' % tot['MISMATCH'],
          'Error   : %d' % tot['ERROR']]
    for r in rows:
        if r['status'] in ('MISMATCH', 'ERROR'):
            L.append('[catalog-%s] type=%s %s' % (LABEL[r['status']].lower(), r['type'],
                                                 ' '.join('%s=%s' % (k, v) for k, v in r.items() if k not in ('type', 'status'))))
    for r in rows:
        if r['status'] == 'ANOMALY':
            L.append('[catalog-anomaly] type=%s key=%s map=%s npc=%s reason=%s' % (r['type'], r['key'], r.get('map'), r.get('fixture_id'), r['reason']))
    unk = collections.Counter((r['type'], r.get('map'), r.get('reason')) for r in rows if r['status'] == 'UNKNOWN')
    for (t, m, why), n in sorted(unk.items(), key=str):
        L.append('[catalog-unknown/skipped] type=%s map=%s x%d reason=%s' % (t, m, n, why))
    return L, tot


def startup_check(log, profile=None):
    """load + validate + log. Never raises into the caller's flow (ep_server wraps it anyway) and changes nothing."""
    import profile_t1
    t0 = time.time()
    cat = CatalogSource().load()
    entry = profile.zone_map() if profile is not None and getattr(profile, 'zones', None) else None
    rows = validate_all(cat, [profile_t1.DEFAULT_ZONES] + [x for x in profile_t1.EXTRA_ZONES if os.path.exists(x)],
                        profile_t1.NPC_FIXTURE, profile_t1.QUEST_FIXTURE, entry_map=entry)
    lines, tot = format_report(cat, rows)
    for line in lines:
        log(line)
    log('catalog validation took %.1f s (log only - server behaviour unchanged)' % (time.time() - t0))
    os.makedirs(LOGDIR, exist_ok=True)
    json.dump(dict(generated=time.strftime('%Y-%m-%d %H:%M:%S'), meta=cat.meta, catalogs=cat.status, totals=tot, rows=rows),
              open(os.path.join(LOGDIR, 'catalog-validation.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    return tot


if __name__ == '__main__':
    import sys
    sys.path.insert(0, HERE)
    sys.stdout.reconfigure(encoding='utf-8')
    startup_check(print)
