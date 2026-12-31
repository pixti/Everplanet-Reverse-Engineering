"""K 클라 DTTB 테이블 전 필드 인벤토리 — 의미 확인 상태 + 자동 힌트.

입력  analysis/dttb-json/*.json (K), analysis/catalog/*-field-definitions.json, 아래 REGISTRY (10-01 이후 localhost 코드/문서에서 확인된 의미)
출력  analysis/catalog/field-inventory.json, analysis/reports/unknown-fields.md

상태: CONFIRMED / LIKELY / UNKNOWN (값 있음, 의미 모름) / EMPTY (K 에서 값 0건)
자동 힌트는 추정(SUSPECTED)일 뿐 — 의미 확정이 아님.
"""
import collections, glob, json, os, re, struct, sys

ROOT = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
J = os.path.join(ROOT, 'analysis', 'dttb-json')
CAT = os.path.join(ROOT, 'analysis', 'catalog')

# (table, field) -> (meaning, status, source)
REGISTRY = {
    ('BreakableTable', 'b0'): ('이름', 'LIKELY', 'ep_server 로그 표기'),
    ('BreakableTable', 'b9'): ('파괴 결과 [n,(flags,pb/1048576,[actions])..]', 'CONFIRMED', 'world_state.breakable_outcomes, T1 100/100'),
    ('BuffTable', 'b1'): ('버프 그룹 (같은 그룹 교체)', 'LIKELY', 'ep_server._buff_on'),
    ('BuffTable', 'b4'): ('이름', 'CONFIRMED', 'world_state.region_info'),
    ('BuffTable', 'b5'): ('설명 문구', 'CONFIRMED', 'world_state.region_info'),
    ('BuffTable', 'b12'): ('지속 시간 ms', 'CONFIRMED', 'T1 버프 만료, ep_server'),
    ('BuffTable', 'b13'): ('틱 주기 ms', 'CONFIRMED', 'features/region-debuff.md'),
    ('BuffTable', 'b21'): ('효과 목록 (b21[1]=17 HP/MP 회복, [2] 1 HP 2 MP, [3] f32 양) — 나머지 효과 종류 UNKNOWN', 'LIKELY', 'world_state.buff_tick, region-debuff'),
    ('EventSpaceTable', 'b0'): ('이름', 'CONFIRMED', 'world_state.region_info'),
    ('EventSpaceTable', 'b3'): ('진입 액션 (PiBuffAttach 등)', 'CONFIRMED', 'features/region-debuff.md'),
    ('EventSpaceTable', 'b4'): ('이탈 액션', 'CONFIRMED', 'features/region-debuff.md'),
    ('ItemStatPresetTable', 'b3'): ('스탯 프리셋 값 목록', 'LIKELY', 'inventory.py presets'),
    ('ItemTable', 'b19'): ('장착 관련 bool 플래그', 'LIKELY', 'inventory.equip_info'),
    ('ItemTable', 'b28'): ('사용 스킬', 'CONFIRMED', 'inventory.item_use'),
    ('ItemTable', 'b30'): ('사용 시전 ms', 'CONFIRMED', 'inventory.item_use'),
    ('ItemTable', 'b32'): ('사용 스크립트 (PiRandomItemGive 등)', 'CONFIRMED', 'inventory.item_use, K 644종'),
    ('ItemTable', 'b38'): ('요구 레벨', 'LIKELY', 'T3 목록 라벨 23,278/23,278 + 장착 검사 사용 (t3-itemcode-compare.md)'),
    ('ItemTable', 'b39'): ('장착 조건 값 (레벨 상한?)', 'UNKNOWN', 'inventory.equip_info 에서 읽기만'),
    ('ItemTable', 'b40'): ('착용 가능 직업 비트열 [?, hex]', 'LIKELY', 'inventory.equip_info'),
    ('ItemTable', 'b44'): ('아이템 레벨', 'LIKELY', 'T3 목록 라벨 23,278/23,278'),
    ('MonsterTable', 'b11'): ('선공 여부 (값 있으면 선공)', 'LIKELY', 'profile_t1 monster_aggressive'),
    ('MonsterTable', 'b21'): ('걷기 속도 f32 (×4 = 패킷 단위)', 'LIKELY', 'profile_t1 monster_speed'),
    ('MonsterTable', 'b22'): ('달리기 속도 f32 (×4)', 'LIKELY', 'profile_t1 monster_speed'),
    ('MonsterTable', 'b27'): ('기본 레벨', 'LIKELY', 'world_state.monster_level_range'),
    ('MonsterTable', 'b31'): ('스킬·버프·드롭 묶음 [?,?,n,(u64 skill|lv<<32, 쿨 ms)×n, f32, drops..] — 앞 2칸·f32 UNKNOWN', 'LIKELY', 'world_state.monster_attack_profile'),
    ('NpcTable', 'b11'): ('대화 상태머신', 'CONFIRMED', 'npc_dialog.py'),
    ('NpcTable', 'b12'): ('대화 보조 키/값 쌍', 'LIKELY', 'npc_dialog.py sb'),
    ('QuestTable', 'b7'): ('[mapGroupId, level] — XML mapGroupId@0x20 + level@0x24 연속 (profile_t1 은 [1] 을 퀘스트 레벨로 사용)', 'CONFIRMED', 'dttb-field-names + profile_t1'),
    ('QuestTable', 'b34'): ('보상 경험치 단위', 'CONFIRMED', 'profile_t1, T1 보상 일치'),
    ('QuestTable', 'b35'): ('보상 마블', 'CONFIRMED', 'profile_t1, T1 보상 일치'),
    ('QuestTable', 'b36'): ('1 = 보상 선택형 (b37 중 1개)', 'CONFIRMED', 'PqQuestReport +12 선택번호'),
    ('QuestTable', 'b37'): ('보상 아이템 [flags][item][가변]', 'CONFIRMED', 'profile_t1'),
    ('QuestTable', 'b38'): ('고정 보상 (항상 지급)', 'CONFIRMED', 'T1 quest 23'),
    ('QuestTable', 'b39'): ('[1, 1701NNNN] 전직 지정', 'CONFIRMED', 'progression quest_jobs, T1 3557→18'),
    ('ReactorTable', 'b0'): ('이름', 'CONFIRMED', 'world_state.reactor_name'),
    ('ReactorTable', 'b1'): ('재생성 ms', 'LIKELY', 'reactor_engine regen'),
    ('ReactorTable', 'b3'): ('isStationary (고정형) — localhost 는 이 값으로 맵 안 ordinal 을 매김 (해석 재검토 필요)', 'CONFIRMED', 'dttb-field-names; world_state reactors'),
    ('ReactorTable', 'b7'): ('상태머신', 'CONFIRMED', 'reactor_machine.py (파서 98%)'),
    ('RegionTable', 'b1'): ('지역 이름 (여행 거점 등)', 'CONFIRMED', 'ep_server 부활 [3]'),
    ('RegionTable', 'b4'): ('EventSpace 참조', 'CONFIRMED', 'features/region-debuff.md'),
    ('SkillTable', 'b15'): ('1 = 스킬 포인트 비용 없음', 'LIKELY', 'progression.skills'),
    ('SkillTable', 'b16'): ('기본 스킬 객체 (재사용 대기 포함)', 'LIKELY', 'world_state.skill_cooldown_ms, T1 7/7'),
    ('SkillTable', 'b17'): ('레벨별 객체 (최대 레벨·요구 레벨·hit ms·SrDamage)', 'CONFIRMED', 'world_state.monster_skill'),
    ('VehicleTable', 'b5'): ('[탑승 스킬 u64, ..]', 'CONFIRMED', 'inventory.vehicles, 탈것 스왑 실기'),
    # ---- 2026-10-10 값 구조 해석 (tools/field_inventory.py 실행 중 확인, 근거 = 데이터 대조) ----
    ('BuffTable', 'b0'): ('ID 복사 (모든 행 값 = id)', 'CONFIRMED', '데이터 4636/4636'),
    ('RecipeTable', 'b0'): ('ID 복사', 'CONFIRMED', '데이터 1275/1275'),
    ('RegionTable', 'b0'): ('ID 복사', 'CONFIRMED', '데이터 733/733'),
    ('SkillTable', 'b0'): ('ID 복사', 'CONFIRMED', '데이터 + skill-field-definitions'),
    ('BuffTable', 'b20'): ('능력치 변경 목록 statMod [n,(종류,스탯,?,f32)..] — 설명문 {statMod:0:x1} 이 참조', 'LIKELY', '데이터 구조 + b5 설명 치환자'),
    ('BuffTable', 'b22'): ('피해 반사 [9,-1,f32 비율] (피해 반사·화염 보호막·방패 버프만)', 'LIKELY', '버프 이름 대조 + XML 하위 로더 reflectRatio/reflectDamage'),
    ('BuffTable', 'b23'): ('확률 부착 버프 [3, 확률/1048576, 버프 id] (정의·신궁·극기)', 'LIKELY', 'XML 하위 로더 buffProb/buffId + 데이터'),
    ('BuffTable', 'b24'): ('시각·소리 효과 목록 (Fx/Sound 경로, f32 크기)', 'LIKELY', '데이터 구조'),
    ('BuffTable', 'b25'): ('연결 대상 id (탈것 24xxxxxx · 아이템 · 가디언)', 'LIKELY', 'ID 참조 대조 (인력거 타기 → 24000001)'),
    ('ItemTable', 'b67'): ('장비 발동 스킬 [7, n, 스킬 u64, 확률/1048576] (얼어붙은 귀걸이 3%)', 'LIKELY', '데이터 구조'),
    ('ItemTable', 'b68'): ('알 부화 결과표 [7, (3, 결과, 확률/1048576)..] (토토 씨알·앵무새 알)', 'LIKELY', '데이터 구조'),
    ('MonsterTable', 'b23'): ('[movingTerrain, behaviorInWater] 짝 (XML 0x44/0x48 연속)', 'LIKELY', 'dttb-field-names PARTIAL + XML 순서'),
    ('MonsterTable', 'b33'): ('피격 중 드롭 목록 (live drop; liveItemDropHpDiff/liveMoney* 와 같이 쓰임, 샌드백류)', 'LIKELY', '데이터 + XML live* 속성 이웃'),
    ('MonsterTable', 'b37'): ('[f32 소유 반경?, n, 출현 맵 id..] (3010001 → 257)', 'LIKELY', '데이터 (맵 번호) + XML liveDropOwnershipRadius 이웃'),
    ('QuestTable', 'b20'): ('배타 퀘스트 목록 (자객 492 ↔ 의적 493 등)', 'LIKELY', '데이터 대조'),
    ('AchvTable', 'b9'): ('달성 조건 목록 (dungeonClear 등 조건 문자열 + 대상 id)', 'LIKELY', '데이터 구조'),
    ('AchvTable', 'b10'): ('보상 아이템 [n, (개수, 아이템)..]', 'LIKELY', '데이터 구조'),
    ('AchvTable', 'b11'): ('보상 칭호 [1, TitleTable id, ?]', 'LIKELY', 'TitleTable 참조 203/203'),
    ('ItemSetTable', 'b0'): ('세트 이름 + (값 있으면) 세트 능력치 [이름, n, (스탯,0,f32)..]', 'LIKELY', 'XML name + 데이터 (명품 세트 74~78/4/5)'),
    ('ItemSetTable', 'b1'): ('세트 효과 이펙트 [?, Fx 경로, 부착 노드]', 'LIKELY', '데이터 구조'),
    ('ItemSetTable', 'b2'): ('세트 구성 아이템 id 목록 (u32 hex)', 'CONFIRMED', '용맹한 독수리 세트 → 상의·하의·신발·모자·장갑'),
    ('ItemSetTable', 'b3'): ('[n, ?, 필요 개수] 세트 단계 (1,1,2 / 1,1,3 ..) — 세부 UNKNOWN', 'LIKELY', '데이터 분포'),
    ('ItemSetTable', 'b4'): ('서비스 국가 목록 [n, "kr", "jp"..]', 'LIKELY', '데이터'),
    ('ItemStatPresetTable', 'b5'): ('능력치 목록 [n,(스탯,0,f32)..,..]', 'LIKELY', '데이터 구조 (XML minLevel 첫 칸)'),
    ('ItemStatPresetTable', 'b7'): ('적용 아이템 분류 목록 (u32 hex = ItemClass 값)', 'LIKELY', '값 16~57 = b45 itemClass 범위'),
    ('NpcTable', 'b13'): ('혼잣말 말풍선 [?, n, 문구, 간격 ms, ..]', 'LIKELY', '데이터 (150000 ms)'),
    ('ReactorTable', 'b8'): ('[?, n, 맵 id..] 배치 맵 목록 (5010001 평평한 바위 → 260)', 'LIKELY', '데이터 (맵 번호)'),
    ('RecipeTable', 'b8'): ('제작 결과 아이템 [?, 개수, 아이템]', 'LIKELY', '데이터 구조 (이름 "제조법: X" ↔ 아이템 X)'),
    ('RecipeTable', 'b9'): ('대성공 결과 [확률/1048576, .., 아이템, 프리셋]', 'LIKELY', 'XML criticalPb 이웃 + 데이터'),
    ('RecipeTable', 'b10'): ('재료 목록 [n, (개수, 아이템)..]', 'LIKELY', '데이터 구조'),
    ('BingoTable', 'b1'): ('빙고 칸 업적 id 목록 (25칸)', 'LIKELY', 'AchvTable 참조 398'),
    ('BingoTable', 'b2'): ('줄 완성 보상 아이템', 'LIKELY', '데이터 구조'),
    ('BingoTable', 'b3'): ('빙고 수별 보상 아이템', 'LIKELY', '데이터 구조'),
    ('GeneralScriptTable', 'b0'): ('스크립트 이름 (설명)', 'CONFIRMED', '데이터'),
    ('GeneralScriptTable', 'b1'): ('스크립트 액션 (PiReactorCall/PiQuestFilter/..)', 'CONFIRMED', '데이터 (리액터 상태머신과 같은 Pi* 객체)'),
    ('GuardianTable', 'b1'): ('[modelPath, posOffset f32×3]', 'LIKELY', 'XML modelPath@0x8 + posOffset@0xc'),
    ('GuardianTable', 'b2'): ('[n, 스킬 u64, 주기 ms 2000]', 'LIKELY', '데이터 구조'),
    ('TitleTable', 'b5'): ('칭호 능력치 [n,(17,스탯,f32)..]', 'LIKELY', '버프 효과 17 = 능력치 변경과 같은 형식'),
    ('CoupleTable', 'b2'): ('단계 기준값 u32 목록 (10000/500000/1000000/2000000/5000000)', 'LIKELY', 'hex 해독'),
    ('CoupleTable', 'b3'): ('커플 칭호 + 능력치 [7, 칭호 id, ..]', 'LIKELY', 'TitleTable 19002001 참조'),
    ('RegionTable', 'b7'): ('지역 속성 (키<<8 | 값) u32 목록 (0x201,0x301,..,0x512) — 키 의미 UNKNOWN', 'UNKNOWN', 'hex 해독'),
}

DEF_FILES = {'ItemTable': 'item', 'MonsterTable': 'monster', 'NpcTable': 'npc', 'QuestTable': 'quest', 'SkillTable': 'skill'}

# ID 범위 -> 테이블 (dttb-schema.md 2장)
ID_SPACES = [
    (1, 5336, 'QuestTable?'), (1011001, 1999999, 'BuffTable'), (2010001, 2999991, 'SkillTable'),
    (3000001, 3990016, 'MonsterTable'), (4000001, 4990015, 'NpcTable'), (5010001, 15990051, 'ReactorTable'),
    (6000001, 6990015, 'RegionTable'), (7000001, 7990005, 'EventSpaceTable'), (9000041, 9009999, 'ItemStatPresetTable'),
    (14000001, 14009087, 'BreakableTable'), (16010001, 16130098, 'AchvTable'), (19000001, 19080004, 'TitleTable'),
    (20000001, 20080049, 'ItemSetTable'), (21010002, 21080002, 'QuestGroupTable'), (23000001, 23000110, 'GuardianTable'),
    (24000001, 24010024, 'VehicleTable'), (31000001, 31000022, 'BingoTable'), (201010001, 399000909, 'ItemTable'),
]


def load_ids():
    ids = {}
    for f in glob.glob(os.path.join(J, '*.json')):
        t = os.path.basename(f)[:-5]
        ids[t] = {r['id'] for r in json.load(open(f, encoding='utf-8'))}
    return ids


def defs_status(table):
    k = DEF_FILES.get(table)
    if not k:
        return {}
    d = json.load(open(os.path.join(CAT, '%s-field-definitions.json' % k), encoding='utf-8'))
    out = {}
    for f, v in d.items():
        if isinstance(v, dict) and re.fullmatch(r'b\d+', f):
            out[f] = (v.get('interpreted_field'), v.get('status'), '%s-field-definitions.json' % k)
    return out


def kind(v):
    if isinstance(v, str): return 'str'
    if isinstance(v, bool): return 'bool'
    if isinstance(v, int): return 'int'
    if isinstance(v, float): return 'float'
    if isinstance(v, list): return 'list'
    if isinstance(v, dict): return 'obj:' + str(v.get('@', ''))
    return type(v).__name__


def as_f32(i):
    if not isinstance(i, int) or i < 0x3a000000 or i > 0x4c000000:
        return None
    f = struct.unpack('<f', struct.pack('<I', i))[0]
    return f if 1e-3 < abs(f) < 1e7 else None


def flat_ints(v, out, depth=0):
    if depth > 4 or len(out) > 2000: return
    if isinstance(v, bool): return
    if isinstance(v, int): out.append(v)
    elif isinstance(v, list):
        for x in v: flat_ints(x, out, depth + 1)
    elif isinstance(v, dict):
        flat_ints(v.get('v'), out, depth + 1)


def hints(table, field, vals, all_ids):
    """자동 추정 (SUSPECTED)."""
    h = []
    ks = collections.Counter(kind(v) for v in vals)
    ints = [v for v in vals if isinstance(v, int) and not isinstance(v, bool)]
    strs = [v for v in vals if isinstance(v, str)]
    if strs:
        paths = sum(1 for s in strs if '/' in s and not re.search('[가-힣]', s))
        if paths > len(strs) / 2: h.append('리소스 경로 문자열')
        elif any(re.search('[가-힣]', s) for s in strs): h.append('한국어 텍스트')
        elif all(re.fullmatch(r'[0-9a-fA-F]+', s) for s in strs[:50]): h.append('hex 바이트열 (비트맵/플래그?)')
        else: h.append('식별자 문자열 (enum 이름?)')
    if ints:
        d = set(ints)
        if d <= {0, 1}: h.append('0/1 플래그')
        elif len(d) <= 12 and max(d) < 256: h.append('작은 enum (%s)' % ','.join(map(str, sorted(d))))
        f = [as_f32(i) for i in ints]
        if sum(1 for x in f if x is not None) > len(ints) * 0.8: h.append('f32 비트 (예 %.3g)' % next(x for x in f if x is not None))
        if any(i == 1048576 for i in ints) or (max(d) <= 1048576 and sum(1 for i in ints if i % 1024 == 0 and i) > len(ints) * 0.6 and max(d) > 1000):
            h.append('확률 /1048576 가능')
        if sum(1 for i in ints if i % 1000 == 0 and i >= 1000) > len(ints) * 0.7 and max(d) < 10 ** 8: h.append('ms 시간값 가능')
    # 다른 테이블 ID 참조 (중첩 포함)
    nums = []
    for v in vals[:3000]: flat_ints(v, nums)
    refs = collections.Counter()
    for n in nums:
        if n < 1000000: continue
        for t, s in all_ids.items():
            if n in s and t != table:
                refs[t] += 1
    tot = len([n for n in nums if n >= 1000000]) or 1
    for t, c in refs.most_common(3):
        if c >= 3 and c / tot > 0.05:
            h.append('%s ID 참조 %d건' % (t, c))
    objs = collections.Counter()

    def walk(v, d=0):
        if d > 6: return
        if isinstance(v, dict):
            if v.get('@'): objs[v['@']] += 1
            for x in v.values(): walk(x, d + 1)
        elif isinstance(v, list):
            for x in v: walk(x, d + 1)
    for v in vals[:4000]: walk(v)
    if objs:
        h.append('객체 ' + ', '.join('%s %d' % (n, c) for n, c in objs.most_common(6)))
    return h


def sample(vals, n=3):
    out, seen = [], set()
    for v in vals:
        s = json.dumps(v, ensure_ascii=False)
        if s in seen: continue
        seen.add(s)
        out.append(s if len(s) <= 90 else s[:87] + '...')
        if len(out) >= n: break
    return out


NAMES = os.path.join(CAT, 'dttb-field-names.json')


def main():
    all_ids = load_ids()
    names = json.load(open(NAMES, encoding='utf-8')) if os.path.exists(NAMES) else {}
    inv = {}
    for f in sorted(glob.glob(os.path.join(J, '*.json'))):
        t = os.path.basename(f)[:-5]
        rows = json.load(open(f, encoding='utf-8'))
        cols = sorted({k for r in rows for k in r if re.fullmatch(r'b\d+', k)}, key=lambda x: int(x[1:]))
        known = defs_status(t)
        fields = []
        for c in cols:
            vals = [r[c] for r in rows if r.get(c) not in (None, '', [], {})]
            m = REGISTRY.get((t, c))
            src = None
            nf = ((names.get(t) or {}).get('fields') or {}).get(c) or {}
            attr = nf.get('name') if nf.get('status') in ('CONFIRMED', 'LIKELY', 'PARTIAL') else None
            attr_st = nf.get('status') if attr else None
            if m:
                meaning, st, src = m
            elif c in known and known[c][1] in ('CONFIRMED', 'LIKELY'):
                meaning, st, src = known[c]
            else:
                meaning, st = None, 'UNKNOWN'
            if attr and st == 'UNKNOWN' and attr_st != 'PARTIAL':
                meaning, st, src = attr, attr_st, 'dttb-field-names.json (클라 XML 속성명 = DTTB 오프셋 %s)' % nf.get('dttb_offset')
            if not vals:
                st = 'EMPTY'
            ks = collections.Counter(kind(v) for v in vals)
            distinct = len({json.dumps(v, sort_keys=True) for v in vals})
            fields.append(dict(field=c, status=st, meaning=meaning, source=src, attr=attr, attr_status=attr_st, filled=len(vals), rows=len(rows),
                               types=dict(ks), distinct=distinct, sample=sample(vals),
                               hints=hints(t, c, vals, all_ids) if st == 'UNKNOWN' else []))
        inv[t] = dict(rows=len(rows), fields=fields)
    json.dump(inv, open(os.path.join(CAT, 'field-inventory.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    write_md(inv)


IMPORTANCE = {  # 게임 기능 영향 (localhost 구현 관점) — 사람 판단
    'BuffTable': 1, 'SkillTable': 1, 'MonsterTable': 1, 'ItemTable': 1, 'QuestTable': 1,
    'ItemSetTable': 2, 'ItemStatPresetTable': 2, 'ReactorTable': 2, 'NpcTable': 2, 'AchvTable': 2, 'RecipeTable': 2,
    'BreakableTable': 3, 'RegionTable': 3, 'EventSpaceTable': 3, 'VehicleTable': 3, 'TitleTable': 3, 'GuardianTable': 3,
    'QuestGroupTable': 3, 'BingoTable': 3, 'CoupleTable': 4, 'GeneralScriptTable': 3, 'MapRegenRateTable': 4,
}


def write_md(inv):
    L = ['# K 클라 DTTB 테이블 — 의미 모르는 필드 전수 목록', '',
         '생성: `python tools/field_inventory.py` (입력 analysis/dttb-json = K 데이터). 상세 = `analysis/catalog/field-inventory.json`.',
         '', '- 상태: CONFIRMED / LIKELY = 의미 확인·추정, **UNKNOWN = 값은 있는데 의미 모름**, EMPTY = K 데이터에 값 0건 (조사 불필요)',
         '- 의미 출처: 기존 *-field-definitions.json (09-30) + 이후 localhost 코드·문서에서 확인된 것 (tools/field_inventory.py REGISTRY)',
         '- "자동 힌트"는 값 모양으로 본 추정(SUSPECTED)일 뿐 — 확정은 클라 역직렬화 코드(dttb-schema.md 2장 deser VA)·사용처 분석 필요',
         '- 필드 이름은 DTTB 바이너리에 없지만, 클라에 같은 테이블의 **XML 로더**가 남아 있어 속성 이름 → 구조체 오프셋을 얻을 수 있음.',
         '  DTTB 리더(Unicorn 실행)의 bN 오프셋과 같으면 이름 확정 → `tools/dttb_field_names.py` → `analysis/catalog/dttb-field-names.json`', '',
         '## 0. 핵심 발견 (2026-10-10)', '',
         '- 이름 복원 전 UNKNOWN 173 → 복원·구조 해석 후 **8** (아래 2장). 나머지는 이름은 있으나 enum 값 의미 미해독 (3장).',
         '- 독립 근거 일치로 방법 검증: ItemTable b52 = maxDurability, b53 = defaultPrice (기존 내구도·상점가 분석과 같음), b38 = requiredLevel (기존 장착 검사 +0x90), MonsterTable b21/b22 = defaultMoveSpeed/combatMoveSpeed (기존 걷기/달리기 속도), b11 = isHostile (기존 선공).',
         '- localhost 코드와 어긋난 해석 2건 (동작은 현재 데이터에서 같음):',
         '  - BreakableTable b2 = statPreset (값 hardBreakable/breakable/little = 전투 프리셋 이름), b3 = isShowDamage, **b4 = isDeathless** — 서버는 "hardBreakable + b3" 을 안 부서짐으로 처리 중. 원본 의미대로면 안 부서짐 = b4 (현재 데이터는 샌드백 2종만 b3=b4=1 이라 결과 동일).',
         '  - ReactorTable b3 = isStationary (고정형) — 서버는 이 값으로 맵 안 순번(ordinal)을 매김. 순번 규칙 근거 재확인 필요.',
         '- T3 패치노트 관련 데이터 위치: 세트 효과 = ItemSetTable b0(세트 능력치)·b2(구성품)·b3(단계), 버프 해제/교체 = BuffTable b1 rid·b2 gid·b3 glevel·b11 maxStackAmount·b15 isNotDetach·b18 nextBuffId·b19 nextBuffAttachAfter, 반사 = BuffTable b22, 몬스터 기절 면역 = MonsterTable b19 isNoStunImmobilize, 퀘스트 반복 = QuestTable b9 repeatableType·b10 repeatCount·b11 acceptableDay, 배타 퀘스트 = b20.',
         '']
    L += ['## 1. 테이블별 요약', '', '| 우선 | 테이블 | 레코드 | 필드 | CONFIRMED | LIKELY | **UNKNOWN** | EMPTY |', '|---|---|---|---|---|---|---|---|']
    tot = collections.Counter()
    for t in sorted(inv, key=lambda t: (IMPORTANCE.get(t, 9), t)):
        c = collections.Counter(f['status'] for f in inv[t]['fields'])
        tot.update(c)
        L.append('| %d | %s | %d | %d | %d | %d | **%d** | %d |' % (IMPORTANCE.get(t, 9), t, inv[t]['rows'], len(inv[t]['fields']),
                 c['CONFIRMED'], c['LIKELY'], c['UNKNOWN'], c['EMPTY']))
    L.append('| | **합계** | | %d | %d | %d | **%d** | %d |' % (sum(tot.values()), tot['CONFIRMED'], tot['LIKELY'], tot['UNKNOWN'], tot['EMPTY']))
    L += ['', '우선 = localhost 기능 영향 (1 전투·성장 핵심, 2 콘텐츠, 3 부가, 4 거의 무관).', '']
    L += ['## 2. UNKNOWN 필드 상세 (우선순위 순)', '']
    for t in sorted(inv, key=lambda t: (IMPORTANCE.get(t, 9), t)):
        un = [f for f in inv[t]['fields'] if f['status'] == 'UNKNOWN']
        if not un: continue
        L += ['### %s (UNKNOWN %d / %d)' % (t, len(un), len(inv[t]['fields'])), '',
              '| 필드 | 채움 | 종류 | 서로 다른 값 | 자동 힌트 | 예시 |', '|---|---|---|---|---|---|']
        for f in sorted(un, key=lambda f: -f['filled']):
            ty = ','.join('%s %d' % (k, v) for k, v in f['types'].items())
            ex = ' · '.join('`%s`' % s.replace('|', '\\|').replace('`', "'") for s in f['sample'][:2])
            L.append('| %s | %d (%.0f%%) | %s | %d | %s | %s |' % (f['field'], f['filled'], 100.0 * f['filled'] / max(1, f['rows']), ty,
                     f['distinct'], '; '.join(f['hints']) or '-', ex))
        L.append('')
    DECODED = {('ItemTable', 'armorMaterial'), ('ItemTable', 'grade'), ('ItemTable', 'sfxType'), ('ItemTable', 'bindType'),
               ('ItemTable', 'itemClass')}   # item-enums.json (exe enum 이름 배열) 에서 이미 해독
    L += ['## 3. 이름은 확인, 값(enum) 의미는 미확인', '',
          '속성 이름은 클라 원본으로 확정됐지만 숫자 값이 무엇을 뜻하는지 아직 모르는 열거형 필드. exe 의 enum 이름 배열(item-enums.json 방식)로 풀 수 있는 후보.', '',
          '| 테이블 | 필드 | 속성명 | 값 분포 |', '|---|---|---|---|']
    for t in sorted(inv, key=lambda t: (IMPORTANCE.get(t, 9), t)):
        rows = json.load(open(os.path.join(J, t + '.json'), encoding='utf-8'))
        for f in inv[t]['fields']:
            a = f.get('attr') or ''
            if not a or (t, a) in DECODED or not re.search(r'(Type|Rank|Material|Terrain|Grade|ship|Usage|Faction|Method|InWater|^type$|^grade$)', a):
                continue
            c = collections.Counter(r[f['field']] for r in rows if isinstance(r.get(f['field']), int))
            if not c or len(c) > 40:
                continue
            L.append('| %s | %s | %s | %s |' % (t, f['field'], a, ', '.join('%s×%d' % kv for kv in sorted(c.items())[:14]) + (' …' if len(c) > 14 else '')))
    L.append('')
    L += ['## 4. 의미가 있는 필드 (전체)', '', '클라 원본 속성명 = 클라이언트 XML 로더의 속성 이름이 DTTB 리더와 같은 구조체 오프셋에 저장됨 (tools/dttb_field_names.py, CONFIRMED) / L = 순서 추정.', '',
          '| 테이블 | 필드 | 클라 원본 속성명 | 의미 (해석) | 상태 | 출처 |', '|---|---|---|---|---|---|']
    for t in sorted(inv):
        for f in inv[t]['fields']:
            if f['status'] in ('CONFIRMED', 'LIKELY'):
                an = (f['attr'] or '') + {'LIKELY': ' (L)', 'PARTIAL': ' (첫 칸만)'}.get(f['attr_status'], '')
                L.append('| %s | %s | %s | %s | %s | %s |' % (t, f['field'], an, '' if f['meaning'] == f['attr'] else str(f['meaning']).replace('|', '/'),
                                                          f['status'], f['source'] or ''))
    open(os.path.join(ROOT, 'analysis', 'reports', 'unknown-fields.md'), 'w', encoding='utf-8').write('\n'.join(L) + '\n')
    print('fields', sum(tot.values()), dict(tot))


if __name__ == '__main__':
    main()
