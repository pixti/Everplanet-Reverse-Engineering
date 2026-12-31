"""Export the project's game data / network audit as searchable CSV (GameConsole + people). Generated - never edit.

python tools/export_data_csv.py [--out devdata/csv] [--refresh-network]

Every CSV is rebuilt from the data the project already uses (nothing is re-typed by hand):
  K GameDb @kr XML ................ extracted/official/GameDb/@kr/*.bml.xml (Korean names, MapDb, events, jobs ...)
  catalogs ........................ analysis/catalog/*-catalog.csv/json (item / npc / quest / monster / skill / map)
  DTTB json ....................... analysis/dttb-json/*.json (BuffTable, TitleTable, AchvTable, ReactorTable ...)
  Korean names of DTTB rows ....... analysis/dttb-csv/ids.tsv
  server rules .................... tools/local_server (world_state.World map ids, inventory.bag_for, dungeon.table ...)
  network ......................... analysis/net/proto-catalog.json (all classes), c2s-inventory.json (observed counts),
                                    c2s-response-profile.json (T1 answers), tools/local_server/ep_server.py (handlers, ast)
Columns 'evidence' / 'status' keep the project vocabulary (CONFIRMED / LIKELY / UNKNOWN / DATA ...). Values whose
meaning is not known are exported raw, never interpreted here.
"""
import argparse, ast, csv, collections, glob, json, os, re, struct, subprocess, sys, xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
J = lambda *p: os.path.join(ROOT, *p)
KDB = J('extracted', 'official', 'GameDb', '@kr')
sys.path.insert(0, J('tools', 'local_server'))

f32 = lambda v: round(struct.unpack('<f', struct.pack('<I', v & 0xffffffff))[0], 4) if isinstance(v, int) else ''


def write(path, header, rows):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, 'w', encoding='utf-8-sig', newline='') as f:
        w = csv.writer(f)
        w.writerow(header)
        for r in rows:
            w.writerow(['' if v is None else v for v in r])
    print('%-40s %6d rows' % (os.path.relpath(path, ROOT), len(rows)))
    return len(rows)


def read_csv(path):
    with open(path, encoding='utf-8-sig') as f:
        return list(csv.DictReader(f))


def ids_names():
    out = collections.defaultdict(dict)
    with open(J('analysis', 'dttb-csv', 'ids.tsv'), encoding='utf-8') as f:
        next(f)
        for line in f:
            p = line.rstrip('\n').split('\t')
            if len(p) >= 3 and p[0].isdigit():
                out[p[1]][int(p[0])] = p[2]
    return out


def dttb(name):
    p = J('analysis', 'dttb-json', name + '.json')
    return json.load(open(p, encoding='utf-8')) if os.path.exists(p) else []


def xml_root(name):
    return ET.parse(os.path.join(KDB, name + '.bml.xml')).getroot()


def stringbag_group(group):
    s = open(os.path.join(KDB, 'StringBag.bml.xml'), encoding='utf-8').read()
    m = re.search(r'<Group k="%s">(.*?)</Group>' % group, s, re.S)
    return dict(re.findall(r'<S k="([^"]*)" v="([^"]*)"', m.group(1))) if m else {}


# ---------------------------------------------------------------------------------------------------------------------
def maps_and_dungeons(out):
    import world_state as W
    import dungeon as D
    world = W.World()
    key2id = {r.get('key'): m for m, r in world._rows.items()}
    cat = {r['key']: r for r in read_csv(J('analysis', 'catalog', 'map-catalog.csv'))}
    snap = set()
    try:
        from profile_t1 import ProfileT1
        _pf = ProfileT1(entry_batch='zone')
        snap = {m for m in world._rows if _pf.has_zone(m)}
    except Exception as e:
        print('  (T1 snapshots not read: %s)' % e)
    dun_tab = D.table()
    rows, drows = [], []
    for g in xml_root('MapDb'):
        gid, gname = g.get('id'), g.get('name') or g.get('id')
        prefix = re.match(r'[a-z]+', gid).group(0)
        for m in g:
            if m.tag != 'Map':
                continue
            sub = m.get('id') or ('L%sV%s' % (m.get('layer'), m.get('variant')) if m.get('layer') else None)
            key = '%s:%s' % (gid, sub)
            a = m.attrib
            path = a.get('path', '')
            code = path.rsplit('/', 1)[-1]
            mid = key2id.get(key)
            c = cat.get(key, {})
            has_file = bool(c.get('K_map_file'))
            kind = {'n': '필드' if a.get('town') != 'true' else '마을', 'i': '던전', 'e': '이벤트맵', 'h': '아레나'}.get(prefix, prefix)
            if gid == 'n255':
                kind = '작업맵'
            if prefix == 'n':
                if mid in snap:
                    move = '구현됨 (T1 스냅샷)'
                elif mid is not None and has_file:
                    move = '구현됨 (--uncaptured-maps 필요)'
                else:
                    move = '미구현 (맵 파일/ID 없음)'
            elif prefix == 'i':
                move = '던전 입장 경로' if mid is not None else '미구현'
            else:
                move = '미구현 (숫자 ID 규칙 UNKNOWN)' if mid is None else '데이터만'
            rows.append([mid if mid is not None else '', '0x%X' % mid if mid is not None and mid >= 0x10000 else '', key, gid,
                         gname, code, a.get('name', ''), (json.loads(c['raw_map_attrs']).get('name') if c.get('raw_map_attrs') else ''),
                         kind, a.get('town', ''), a.get('levelRange', ''), a.get('rebirthMapId', ''), a.get('openMapType', ''),
                         c.get('npcs', ''), c.get('monster_points', ''), c.get('portals', ''), c.get('reactors', ''),
                         c.get('T1_visits', ''), c.get('capture_status', ''), move, path,
                         'K MapDb @kr + map-catalog', 'CONFIRMED' if mid is not None and prefix == 'n' else
                         ('CONFIRMED (i1/i2 T1)' if prefix == 'i' and mid is not None else 'DATA')])
        if prefix == 'i':
            n = int(gid[1:])
            maps_ = [k for k in (('%s:%s' % (gid, ('L%sV%s' % (m.get('layer'), m.get('variant')) if m.get('layer') else m.get('id'))))
                                 for m in g if m.tag == 'Map')]
            first = world.dungeon_by_group(n)
            dn = dun_tab.get(n)
            if n == 1:
                st = '구현 완료 / K 실기 확인'
            elif dn:
                st = '구현 (DunNormal 일반 규칙) / K 실기 미확인'
            elif first is not None:
                st = '부분 구현 (이동만, 미션·클리어 규칙 없음)'
            else:
                st = '미구현'
            drows.append([n, gid, gname, first if first is not None else '', '0x%X' % first if first is not None else '',
                          len(maps_), ' '.join(maps_[:12]), 'DunNormalTable' if dn else '',
                          len(dn['layers']) if dn else '', st, 'K MapDb @kr + dungeon.py',
                          'CONFIRMED (T1 i1 entry/clear 1/1)' if n == 1 else ('CONFIRMED (T1 i2 entry 2/2)' if n == 2 else 'DATA')])
    n1 = write(os.path.join(out, 'maps.csv'),
               ['map_id', 'map_id_hex', 'key', 'group', 'region', 'code', 'name_kr', 'name_en_t1', 'kind', 'town',
                'level_range', 'rebirth_map', 'open_map_type', 'npcs', 'monster_points', 'portals', 'reactors', 't1_visits',
                'capture_status', 'server_move', 'path', 'source', 'evidence'], rows)
    write(os.path.join(out, 'dungeons.csv'),
          ['group_no', 'group', 'name_kr', 'first_map_id', 'first_map_hex', 'maps', 'map_keys', 'rule_table', 'layers',
           'status', 'source', 'evidence'], drows)
    return world


def portals_reactors(out, names):
    cat = json.load(open(J('analysis', 'catalog', 'map-catalog.json'), encoding='utf-8'))['maps']
    prow, rplace = [], collections.Counter()
    for r in cat:
        o = r.get('objects') or {}
        for p in o.get('portals') or []:
            ra = p.get('raw_attrs') or {}
            prow.append([r.get('map_id_numeric') or '', r.get('key'), p.get('index'), p.get('pos'), p.get('target_raw'),
                         p.get('target_map_numeric') or '', ra.get('portalType', ''), ra.get('isInvisible', ''),
                         p.get('predicted_t1_instance', ''), p.get('status', ''), 'map-catalog (K map file)'])
        for x in o.get('reactors') or []:
            rplace[x.get('reactor_id')] += 1
    write(os.path.join(out, 'portals.csv'), ['map_id', 'map_key', 'index', 'pos', 'target_key', 'target_map_id',
                                             'portal_type', 'invisible', 't1_instance', 'status', 'source'], prow)
    rrows = []
    for r in dttb('ReactorTable'):
        b7 = r.get('b7') or []
        kinds = sorted({x.get('@') for x in b7 if isinstance(x, dict)}) if isinstance(b7, list) else []
        rrows.append([r['id'], names['ReactorTable'].get(r['id'], r.get('b0', '')), rplace.get(r['id'], 0),
                      ' '.join(k for k in kinds if k), 'ReactorTable (T1 DTTB) + map-catalog', 'DATA'])
    write(os.path.join(out, 'reactors.csv'), ['reactor_id', 'name', 'map_placements', 'script_classes', 'source', 'evidence'], rrows)


def items(out):
    import inventory as INV
    vehicles = {v for v in INV.vehicles()}
    rows = []
    bagname = {200: '장비', 400: '소비', 600: '재료', 800: '퀘스트', 1000: '기타'}
    for r in read_csv(J('analysis', 'catalog', 'item-catalog.csv')):
        iid = int(r['item_id'])
        try:
            bag = INV.Inventory.bag_for(iid)
        except Exception:
            bag = None
        veh = INV.vehicle_for_capsule(iid) if r.get('b45_item_class_raw') == '93' else None
        kind = '탈것' if veh else bagname.get(bag, '기타')
        rows.append([iid, r['korean_name'], kind, bag or '', r['id_group_label'], r['item_class'], r['category'],
                     r['equip_type'], r['grade'], r['usable'], r['b28_use_skill'], r['b8_max_stack'],
                     r['b53_shop_price_unit'], r['b52_max_durability'], veh if veh in vehicles else (veh or ''),
                     r['observed_status'], 'item-catalog (T1 ItemTable + K names)', r.get('category_status') or 'DATA'])
    write(os.path.join(out, 'items.csv'),
          ['item_id', 'name_kr', 'kind', 'bag', 'id_group', 'item_class', 'category', 'equip_type', 'grade', 'usable',
           'use_skill', 'max_stack', 'shop_price_unit', 'max_durability', 'vehicle_id', 'observed', 'source', 'evidence'], rows)


def npcs(out):
    rows = [[r['npc_id'], r['korean_name'], r['korean_title'], r['b8_services'], r['shop_items'][:200],
             r['quest_start_b15'], r['quest_report_b32'], r['k_static_maps'], r['capture_status'], r['static_status'],
             'npc-catalog'] for r in read_csv(J('analysis', 'catalog', 'npc-catalog.csv'))]
    write(os.path.join(out, 'npcs.csv'), ['npc_id', 'name_kr', 'title_kr', 'services', 'shop_items', 'quest_start',
                                          'quest_report', 'k_maps', 'capture_status', 'evidence', 'source'], rows)


def monsters(out, names, aggressive):
    import world_state as W
    mt = W.combat_tables()[3]
    rows = []
    for r in read_csv(J('analysis', 'catalog', 'monster-catalog.csv')):
        mid = int(r['monster_id'])
        raw = mt.get(mid) or {}
        lvl = int(r['b27_base_level']) if r['b27_base_level'].isdigit() else None
        hp = W.monster_max_hp(mid, lvl, 0) if lvl else None
        rows.append([mid, names['MonsterTable'].get(mid, '') or r['card_name_k'], r['b7_preset'], lvl or '', hp or '',
                     f32(raw.get('b21')) if raw.get('b21') else '', f32(raw.get('b22')) if raw.get('b22') else '',
                     'LIKELY 선공 (b11)' if mid in aggressive else '', r['skills'][:120], len([x for x in r['normal_drops'].split(';') if x]),
                     r['k_spawn_maps'][:120], r['capture_maps'], r['static_status'], 'monster-catalog + K MonsterTable name',
                     'base level LIKELY (b27), HP = CombatStatPresetDb formula CONFIRMED 664/667'])
    write(os.path.join(out, 'monsters.csv'),
          ['monster_id', 'name_kr', 'preset', 'base_level', 'hp_at_base_level', 'walk_speed', 'run_speed', 'aggressive',
           'skills', 'normal_drop_count', 'k_spawn_maps', 'capture_maps', 'static_status', 'source', 'evidence'], rows)


def skills(out):
    import world_state as W
    rows = []
    for r in read_csv(J('analysis', 'catalog', 'skill-catalog.csv')):
        sid = int(r['skill_id'])
        try:
            mp = W.skill_mp_cost(sid, 1)
        except Exception:
            mp = None
        rows.append([sid, r['korean_name'], r['levels_b17'], r['srbuff_ids'][:120], r['result_classes'], mp if mp is not None else '',
                     r['monster_users'], r['item_users'], r['capture_status'], r['capture_counts'], r['static_status'], 'skill-catalog'])
    write(os.path.join(out, 'skills.csv'), ['skill_id', 'name_kr', 'levels', 'srbuff_ids', 'result_classes', 'mp_cost_l1',
                                            'monster_users', 'item_users', 'capture_status', 'capture_counts', 'evidence', 'source'], rows)


def quests(out):
    rows = [[r['quest_id'], r['korean_title'], r['b15_start_npc'], r['start_npc_korean'], r['b32_report_npc'],
             r['report_npc_korean'], r['b17_level'], r['b21_jobs'], r['missions'][:160], r['reward_items_b37'][:120],
             r['observed'], r['capture_status'], r['static_status'], 'quest-catalog']
            for r in read_csv(J('analysis', 'catalog', 'quest-catalog.csv'))]
    write(os.path.join(out, 'quests.csv'), ['quest_id', 'title_kr', 'start_npc', 'start_npc_name', 'report_npc',
                                            'report_npc_name', 'level', 'jobs', 'missions', 'rewards', 'observed',
                                            'capture_status', 'evidence', 'source'], rows)


def buffs_titles_achv(out):
    import world_state as W
    rows = []
    for r in dttb('BuffTable'):
        fx = [x for x in (r.get('b24') or []) if isinstance(x, str) and ('/' in x or x.isalpha())]
        bt = W.buff_tick(r['id'])
        rows.append([r['id'], r.get('b1') or '', r.get('b4', ''), (r.get('b5') or '')[:120], r.get('b12') or '', r.get('b13') or '',
                     ('%s %+d / %s ms' % (bt['stat'], bt['per_tick'], bt['tick_ms'])) if bt else '', ' '.join(sorted(set(fx)))[:160],
                     json.dumps(r.get('b20'), ensure_ascii=False)[:120] if r.get('b20') else '', 'BuffTable (T1 DTTB)',
                     'b12 duration / b13 tick CONFIRMED (T1 poison, food text); b20 stat mods raw'])
    write(os.path.join(out, 'buffs.csv'), ['buff_id', 'group_b1', 'name', 'desc', 'duration_ms', 'tick_ms', 'periodic',
                                           'fx_sound_motion', 'stat_mods_raw', 'source', 'evidence'], rows)
    write(os.path.join(out, 'titles.csv'), ['title_id', 'name', 'desc', 'effect_raw', 'server_impl', 'source'],
          [[r['id'], r.get('b0', ''), (r.get('b4') or '')[:120], json.dumps(r.get('b5'), ensure_ascii=False)[:160],
            '칭호 변경 에코만 (획득·효과 미구현)', 'TitleTable (T1 DTTB)'] for r in dttb('TitleTable')])
    arows = []
    for r in dttb('AchvTable'):
        b9 = r.get('b9') or []
        conds = sorted({x for x in b9 if isinstance(x, str) and re.fullmatch(r'[a-z][A-Za-z]+', x)}) if isinstance(b9, list) else []
        arows.append([r['id'], r.get('b0', ''), (r.get('b1') or '')[:120], ' '.join(conds), r.get('b3', ''), r.get('b8', ''),
                      '미구현 (PqAchvInit 고정 응답)', 'AchvTable (T1 DTTB)', 'fields b3..b8 UNKNOWN'])
    write(os.path.join(out, 'achievements.csv'), ['achv_id', 'name', 'desc', 'condition_types', 'b3', 'b8', 'server_impl',
                                                  'source', 'evidence'], arows)


def professions_jobs(out):
    rows = []
    for e in xml_root('ProfessionDb').iter():
        if e.tag in ('ProfessionDb',):
            continue
        if e.attrib:
            rows.append([e.tag, e.get('id') or e.get('type') or e.get('level') or e.get('levelDiff') or '',
                         e.get('name', ''), json.dumps(e.attrib, ensure_ascii=False), '미구현 (PqLearnProfession K 관측 6회)',
                         'K ProfessionDb @kr'])
    write(os.path.join(out, 'professions.csv'), ['element', 'id', 'name', 'attrs', 'server_impl', 'source'], rows)
    names = stringbag_group('JobClass')
    weapons = {e.get('jobClass'): e.get('mainWeapons') for e in xml_root('JobClassDb').iter('EquipableItems')}
    import progression as PG
    known = {}
    for num, fam in PG.JOB_CLASS.items():
        known.setdefault(fam, []).append(num)
    obs = {'cadetVampire': '17 (T1 2303 L1~12, LIKELY)', 'regularVampire': '18 (T1 2303 전직 후, LIKELY)'}
    rows = [[k, v, weapons.get(k, ''), obs.get(k, ''), 'UNKNOWN' if k not in obs else 'LIKELY',
             '미구현 (PqChangeJobClass 미관측, PrChangeJobClass 의미 UNKNOWN)', 'K StringBag JobClass + JobClassDb']
            for k, v in names.items()]
    rows.append(['(guarder 템플릿)', '', '', '31 (K 세이브 템플릿 / T1-1 캐릭터)', 'LIKELY', '', 'char_store.template_job'])
    write(os.path.join(out, 'jobs.csv'), ['job_class', 'name_kr', 'weapons', 'job_byte', 'job_byte_evidence', 'change_impl', 'source'], rows)


def events(out):
    rows = []
    def add(table, eid, name, typ, period, items, maps, note):
        rows.append([table, eid, name, typ, period, items, maps, 'DATA (K GameDb @kr)', '미구현', 'K 실기 미확인', note])
    for cal in xml_root('AttendanceCalendarTable'):
        d = cal.find('DefaultReward')
        add('AttendanceCalendarTable', cal.get('id'), '출석 달력 %s' % cal.get('id'), 'attendance', '',
            ' '.join(filter(None, [d.get('itemId') if d is not None else ''] +
                            ['%s@%s' % (it.get('itemId'), r.get('accum')) for r in cal.iter('AttendanceReward') for it in r.iter('ItemDelta')])),
            '', 'PqAttendanceReward 미관측 - 응답 형식 UNKNOWN')
    for ev in xml_root('DtEventTable'):
        add('DtEventTable', ev.get('id'), ev.get('name', ''), 'period event', ev.get('eventDate', ''),
            ' '.join(sorted({it.get('itemId') for it in ev.iter('ItemDelta')})), '', '일일 접속 / 시간 / 누적 보상, PqDtEvent 미관측')
    for grp in xml_root('FunEventTableLocal'):
        for ev in grp:
            p = ev.find('Param')
            items_ = ' '.join(x.get('id') for x in (p.iter() if p is not None else []) if x.tag in ('DungeonReward', 'Item') and x.get('id'))
            maps_ = ' '.join('%s@%s' % (x.get('id'), x.get('mapId')) for x in (p.iter('Spawn') if p is not None else []))
            add('FunEventTableLocal', ev.get('id'), ev.get('tag', ''), ev.get('type', ''),
                '%s ~ %s' % (ev.get('startTime', ''), ev.get('endTime', '')), items_, maps_,
                (p.get('questId') and 'questId %s' % p.get('questId')) or '상시 이벤트: 서버가 자동 적용하던 것')
    for mi in xml_root('MonsterInvasionTable'):
        add('MonsterInvasionTable', mi.get('id'), mi.get('name', ''), 'monster invasion', '',
            '', mi.get('mapId', ''), 'boss %s / miniboss %s / veteran %s reactors, pos %s' % (
                mi.get('spawnBossReactorId'), mi.get('spawnMiniBossReactorId'), mi.get('spawnVeteranReactorId'), mi.get('spawonPos')))
    sd = xml_root('GameConstDb_StarDrop')
    for k, t in enumerate(sd.iter('StarItemDrop')):
        its = [i.get('id') for i in t.iter('Item')]
        add('GameConstDb_StarDrop', k + 1, '별 아이템 드롭 %d' % (k + 1), 'star item drop',
            'L%s~%s pb %s~%s' % (t.get('minLevel'), t.get('maxLevel'), t.get('minLevelPb'), t.get('maxLevelPb')),
            '%d items: %s' % (len(its), ' '.join(its[:8])), '', '')
    for e in xml_root('PcCafeDbLocal'):
        if e.tag == 'PcCafePremium':
            add('PcCafeDbLocal', e.get('level'), 'PC방 보너스 %s' % e.get('level'), 'pc cafe', '', e.get('buffId', ''), '', 'buff')
    for e in xml_root('PartyEventTable'):
        if e.tag == 'PartyEvent':
            add('PartyEventTable', e.get('id'), e.get('name', ''), 'party bonus', '', ' '.join(v.get('v') for v in e.iter('Value')), '', '')
    write(os.path.join(out, 'events.csv'), ['source_table', 'event_id', 'name', 'type', 'period', 'related_items',
                                            'related_maps', 'data', 'server_impl', 'k_client', 'notes'], rows)


# ---------------------------------------------------------------------------------------------------------------------
PARTIAL = {   # analysis/world/k-client-request-audit.md 3장 (2026-10-05): handled but incomplete
    'PuCharUseSkill_Buff': '탈것·소모품만 생성, 직업 자기 버프는 캡처 재생',
    'PuCharUseSkill_BuffDetach': '탈것만', 'PuCharUseSkill_AreaEvent': '연출만 (피해·쿨다운 없음)',
    'PuCharUseSkill_Heal': 'HP/MP 정상, 이펙트 미표시 (K 실기)', 'PuCharActivity_InteractWithReactor': '무시 (PqReactorTrigger 로 처리)',
    'PqSchoolSkillLearn': '레벨+1 (필요 레벨·SP 검사 LIKELY 규칙 미적용)', 'PuChaEsNotify': '에코만 (이벤트 지역 서버 동작 UNKNOWN)',
    'PuChangeTitle': '에코만 (획득·효과·저장 없음)', 'PqPlanetGetRanking': '빈 목록', 'PqInvenDeposit': '금고 돈만',
    'PqInvenWithdraw': '금고 돈만'}
IMPORTANCE = {   # same document 2장 / 4장
    'PqChaCreate': '중', 'PqChaCheckName': '중', 'PuCharUseSkill_ForceMove': '중', 'PqLearnProfession': '중',
    'PqQueryDungeonRankingFirstTime': '낮', 'PuAchvCompleteStMission': '낮', 'PqMonsterCardBookOpenDeckSlot': '낮',
    'PqGuildApplyMember': '낮', 'PqGuildSearch': '낮', 'PuChaDeleteComplete': '낮', 'PqChangeJobClass': '높',
    'PqQuestCancel': '높', 'PqInvenRemove': '높', 'PqInvenSort': '중', 'PqEnchantItem': '중', 'PuStuckOut': '중',
    'PuCharDetachBuff': '중', 'PuSaveKeyActionMap': '중', 'PqLearnRecipe': '중', 'PqProduceFromRecipe': '중',
    'PqAchvReceiveReward': '중', 'PqAttendanceReward': '중', 'PuWarpPointRun': '중', 'PqWarpPointGetByCname': '중'}


def handlers():
    src = open(J('tools', 'local_server', 'ep_server.py'), encoding='utf-8').read()
    out = {}
    for node in ast.walk(ast.parse(src)):
        if isinstance(node, ast.FunctionDef) and node.name.startswith('on_P'):
            seg = ast.get_source_segment(src, node) or ''
            n = node.end_lineno - node.lineno
            kind = 'impl'
            if n <= 3 and ('self.reply(' in seg or 'entry_answers' in seg):
                kind = 'fixture'
            elif n <= 3 and ('_replay' in seg):
                kind = 'replay'
            out[node.name[3:]] = (kind, node.lineno)
        elif isinstance(node, ast.Assign):
            for t in node.targets:
                if isinstance(t, ast.Name) and t.id.startswith('on_P'):
                    out[t.id[3:]] = ('no-answer', node.lineno)
    out['PqSyncTick'] = out['PqSyncDateTime'] = ('impl', 0)
    return out, src


def network(out, refresh):
    if refresh or not os.path.exists(J('analysis', 'net', 'c2s-inventory.json')):
        subprocess.run([sys.executable, J('tools', 'c2s_inventory.py')], check=False)
    cat = json.load(open(J('analysis', 'net', 'proto-catalog.json')))
    inv = {r['name']: r for r in json.load(open(J('analysis', 'net', 'c2s-inventory.json'), encoding='utf-8'))}
    prof_p = J('analysis', 'net', 'c2s-response-profile.json')
    prof = json.load(open(prof_p)) if os.path.exists(prof_p) else {}
    hand, src = handlers()
    code = ''.join(open(p, encoding='utf-8').read() for p in glob.glob(J('tools', 'local_server', '*.py')))
    # S2C observation counts from the decoded captures (cached in c2s-inventory? no -> count here, quick grep)
    s2c = collections.Counter()
    c2s_other = collections.Counter()
    for f in glob.glob(J('analysis', 'net', 'T[12]-*', 'decoded.jsonl')):
        st = os.path.basename(os.path.dirname(f))[:2]
        with open(f, encoding='utf-8', errors='replace') as fh:
            for line in fh:
                m = re.search(r'"dir": "(S2C|C2S)", "cls": "([A-Za-z_0-9]+)"', line)
                if m:
                    if m.group(1) == 'S2C':
                        s2c[(st, m.group(2))] += 1
                    elif m.group(2)[:2] not in ('Pq', 'Pu'):
                        c2s_other[m.group(2)] += 1
    req, resp, audit = [], [], []
    names = sorted(c['name'] for c in cat if c['name'][:2] in ('Pq', 'Pu'))
    bycat = {c['name']: c for c in cat}
    for i, n in enumerate(names, 1):
        c, r = bycat[n], inv.get(n, {})
        obs = (r.get('t1_cap') or 0) + (r.get('t2_cap') or 0) + (r.get('k_log') or 0)
        h = hand.get(n)
        if h is None:
            status = '관측·미처리' if obs else '미관측'
        elif n in PARTIAL:
            status = '부분 구현'
        elif h[0] in ('fixture', 'replay'):
            status = '부분 구현 (캡처 재생/고정 응답)'
        elif h[0] == 'no-answer':
            status = '확인된 무응답 (T1 응답 없음)'
        else:
            status = '서버 처리'
        follow = prof.get(n, {}).get('follow', {})
        ev = 'CONFIRMED (T1 %d)' % r.get('t1_cap') if r.get('t1_cap') else ('K 로그만' if r.get('k_log') else
                                                                          ('T2만' if r.get('t2_cap') else 'NOT_OBSERVED'))
        req.append([i, c['hash'], n, 'C2S', c.get('wire_len'), 'Y' if obs else 'N', 'Y' if h else 'N', status,
                    IMPORTANCE.get(n, ''), PARTIAL.get(n, ''), ev])
        audit.append([i, n, r.get('t1_cap', 0), r.get('t2_cap', 0), r.get('k_log', 0), h[0] if h else '', h[1] if h else '',
                      status, ' '.join('%s %d' % kv for kv in list(follow.items())[:6]), prof.get(n, {}).get('n', ''),
                      IMPORTANCE.get(n, ''), PARTIAL.get(n, ''), 'analysis/world/k-client-request-audit.md', ev])
    write(os.path.join(out, 'network', 'request_packets.csv'),
          ['index', 'packet_id', 'packet_name', 'direction', 'size_default', 'observed', 'server_handled',
           'implementation_status', 'importance', 'notes', 'evidence_level'], req)
    write(os.path.join(out, 'network', 'request_audit.csv'),
          ['index', 'packet_name', 't1_count', 't2_count', 'k_localhost_log', 'handler_kind', 'handler_line',
           'implementation_status', 't1_answers_within_1s', 't1_samples', 'importance', 'notes', 'source', 'evidence_level'], audit)
    for i, c in enumerate(sorted((c for c in cat if c['name'][:2] not in ('Pq', 'Pu', 'Pi')), key=lambda c: c['name']), 1):
        n = c['name']
        t1, t2 = s2c[('T1', n)], s2c[('T2', n)]
        gen = bool(re.search(r"['\"]%s['\"]" % n, code))
        direction = 'S2C' if (t1 or t2) else ('C2S?' if c2s_other.get(n) else 'S2C? (접두사 규칙 LIKELY)')
        if c2s_other.get(n):
            direction = 'C2S'
        resp.append([i, c['hash'], n, direction, c.get('wire_len'), t1, t2, c2s_other.get(n, 0), 'Y' if gen else 'N',
                     '서버 생성/전송 코드 있음' if gen else ('캡처에만 있음' if (t1 or t2) else '미관측·미사용'),
                     'CONFIRMED (캡처)' if (t1 or t2) else 'NOT_OBSERVED'])
    write(os.path.join(out, 'network', 'response_packets.csv'),
          ['index', 'packet_id', 'packet_name', 'direction', 'size_default', 't1_count', 't2_count', 'c2s_count',
           'server_code', 'status', 'evidence_level'], resp)
    extra = sorted(c2s_other)
    summary = dict(request_classes_pq_pu=len(names), other_classes_seen_c2s=extra,
                   requests_including_other_c2s=len(names) + len(extra),
                   observed=sum(1 for r in req if r[5] == 'Y'), handled=sum(1 for r in req if r[6] == 'Y'),
                   observed_unhandled=sum(1 for r in req if r[7] == '관측·미처리'), not_observed=sum(1 for r in req if r[7] == '미관측'))
    json.dump(summary, open(os.path.join(out, 'network', 'summary.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('network summary:', summary)
    return summary


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--out', default=J('devdata', 'csv'))
    ap.add_argument('--refresh-network', action='store_true', help='re-run tools/c2s_inventory.py first')
    a = ap.parse_args()
    names = ids_names()
    from profile_t1 import ProfileT1
    try:
        aggressive = ProfileT1().monster_aggressive
    except Exception:
        aggressive = set()
    maps_and_dungeons(a.out)
    portals_reactors(a.out, names)
    items(a.out)
    npcs(a.out)
    monsters(a.out, names, aggressive)
    skills(a.out)
    quests(a.out)
    buffs_titles_achv(a.out)
    professions_jobs(a.out)
    events(a.out)
    network(a.out, a.refresh_network)


if __name__ == '__main__':
    main()
