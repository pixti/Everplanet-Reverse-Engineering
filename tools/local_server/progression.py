"""Character progression rules recovered from the T1 client + T1 GameDb, checked against the T1 captures.

need_xp(L)  = LevelDb[L].maxMobXp * mobs(L, L)                        [CONFIRMED]
              T1 GameClient.exe LevelDb loader 0x5699f7..0x569a34 (maxMobXp * call 0x569bb0(level, level));
              captures: L2 1210 (634 = x0.5), L3 1800 (1525+480-205), L4+L5 2210+2660 = 4870 (1931+3360-421),
              L6 3750 (421 = x0.1, 587 = x0.2).
mob_xp(m, c)= mobs(m, c) for a monster of level m killed at character level c   [CONFIRMED 12/13 captured kills]
              = the "base" field (last vint) of every captured kill PdChangeLevel; the T1 server granted
              XP_RATE x base (160 = 2 x 80, 214 = 2 x 107, quests 440 = 2 x 220 ...).
mobs(a, b)  = 0x569bb0: a == b -> 10a + 90; a > b -> 5(a + b + 18) (a - b >= 10: 10b + 140);
              a < b -> trunc(TABLE[min(b - a, 10)] * (10a + 90)), TABLE = float[11] @0xe85884 (x87 product).
money(m)    = round(LevelDb[m].ev * GameConstDb.moneyDropEvMultiply (0.4)) with chance moneyDropProb (0.7)
              [LIKELY: captured 7 for level-1 and 9 for level-3 monsters, 24/24 drops].
skill points field (PdChangeLevel / PrSchoolSkillLearn mask bit 88 = [u32 0][u32 n]) = skill points USED, not gained
              [CONFIRMED: T1-1 learns 2160050 L1 -> 0, 2160002 L2 -> 1, 2160003 L2 -> 2, T1-4 2160003 L3 -> 3; level-up
              packets carry the unchanged value (L3 0, L4 1, L6 2)]. The points available per level are computed by the
              client (UNKNOWN here); a learn costs 1, skills with SkillTable b15 = 1 (2160050) cost 0 (LIKELY).
skill rules: SkillTable b17 = [max level, one Skill entry per level], entry v[2] = required character level (LIKELY:
              2160003 1,2,3,..; text "레벨 {skillLearnReqLv}").
"""
import os, re, struct

HERE = os.path.dirname(os.path.abspath(__file__))
GAMEDB = os.path.join(HERE, '..', '..', 'extracted', 'T1', 'GameDb', '@th')
TABLE = [1.0, 0.9, 0.8, 0.7, 0.6, 0.45, 0.27, 0.16, 0.1, 0.06, 0.05]
TABLE = [struct.unpack('<f', struct.pack('<f', x))[0] for x in TABLE]   # the client's float32 values
XP_RATE = 2                      # T1 server: granted = 2 x base (all captured kills and quest rewards)

_levels, _const = {}, {}


def _load():
    if _levels:
        return
    for m in re.finditer(r'<xp level="(\d+)" maxMobXp="(\d+)" ev="(\d+)"', open(os.path.join(GAMEDB, 'LevelDb.bml.xml'), encoding='utf-8').read()):
        _levels[int(m.group(1))] = (int(m.group(2)), int(m.group(3)))
    head = open(os.path.join(GAMEDB, 'GameConstDb.bml.xml'), encoding='utf-8').readline()
    for k in ('moneyDropProb', 'moneyDropEvMultiply'):
        _const[k] = float(re.search(k + r'="([0-9.]+)"', head).group(1))


def mobs(a, b):
    if a == b:
        return 10 * a + 90
    if a > b:
        return 10 * b + 140 if a - b >= 10 else int((a + b + 18) * 10 * 0.5)
    return int(TABLE[min(b - a, 10)] * (10 * a + 90))


def need_xp(level):
    _load()
    mx = _levels.get(level, (None,))[0]
    return mx * mobs(level, level) if mx else None


def mob_xp(monster_level, char_level):
    """(granted, base) EXP for one kill."""
    base = mobs(int(monster_level), int(char_level))
    return XP_RATE * base, base


def money_drop(monster_level, rng):
    _load()
    if rng.random() >= _const['moneyDropProb']:
        return 0
    ev = _levels.get(int(monster_level), (0, 0))[1]
    return max(1, int(round(ev * _const['moneyDropEvMultiply'])))


def money_amount(level):
    """money of one drop at a level without the drop-chance roll: round(LevelDb ev x moneyDropEvMultiply)."""
    _load()
    ev = _levels.get(int(level), (0, 0))[1]
    return max(1, int(round(ev * _const['moneyDropEvMultiply'])))


def add_xp(level, exp, gained):
    """-> (new level, new exp within level, levels gained)."""
    up = 0
    while True:
        need = need_xp(level)
        if not need or exp + gained < need:
            return level, exp + gained, up
        gained -= need - exp
        exp, level, up = 0, level + 1, up + 1


_skills = {}
SKILL_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'T1', 'SkillTable.json')


def skill_rule(skill):
    """dict(max_level, req_levels, cost) or None (SkillTable T1)."""
    if not _skills:
        import json
        for r in json.load(open(SKILL_TABLE, encoding='utf-8')):
            b17 = r.get('b17') or []
            if not b17 or not isinstance(b17[0], int):
                continue
            req = [e['v'][2] if isinstance(e, dict) and len(e.get('v', [])) > 2 and isinstance(e['v'][2], int) else None
                   for e in b17[1:]]
            _skills[int(r['id'])] = dict(max_level=b17[0], req_levels=req, cost=0 if str(r.get('b15')) == '1' else 1)
    return _skills.get(int(skill))


# ---- player maximum HP / MP (T1 2303 LevelInfo L1..L13 + K localhost L48; analysis/world/state/character-stats.md) ----
# max MP = 15 x level + 5 x itl                                  [CONFIRMED: T1 13 levels incl. +5 buffs, title +6 aside;
#                                                                 K L48 guarder 15x48 + 5x29 = 865 = client]
# max HP = round(maxHpFactor x (g(level) + sta)),  g(L) = 0.10237 L^2 + 2.04887 L + 10.1664   [LIKELY, least squares:
#          vampire L1..L13 (11 levels) and K L48 guarder 3283 all exact; buffs +5 sta = +40; archer L1 5.5 x (12.37 + 20)
#          = 178 = client; T1 guarder L3/L6 +25 and an earlier K L48 3308 (+25) = some equipment / effect, SUSPECTED]
#          (first fit (5L^2 + 97L + 492) / 48 from L1..L13 only gave L48 3306 > client 3283 -> the client showed 3306/3283)
# itl / sta = JobClassDb AttrTable_<class>[level] (base attributes; equipment / buffs / skills / titles NOT added).
JOBDB_K = os.path.join(HERE, '..', '..', 'extracted', 'official', 'GameDb', '@kr', 'JobClassDb.bml.xml')
# job byte -> AttrTable class. CONFIRMED (2026-10-07): ItemTable b40 job lists of each class's JobClassDb starter gear
# (201381001 fighter [1 5 9 10 21 22], 201515001 vampire [17..20 29 30], 201526001 Narin [31..36], 201537001 Erif [37..42],
# aron 43..48 / bomby 49..54 from the shared armour lists); cadet = first id, create choice 1..9 = CLASSES order.
CLASSES = ['fighter', 'magician', 'archer', 'rogue', 'vampire', 'guarder', 'erif', 'aron', 'bomby']
CLASS_JOBS = {'fighter': [1, 5, 9, 10, 21, 22], 'magician': [2, 6, 11, 12, 23, 24], 'archer': [3, 7, 13, 14, 25, 26],
              'rogue': [4, 8, 15, 16, 27, 28], 'vampire': [17, 18, 19, 20, 29, 30], 'guarder': [31, 32, 33, 34, 35, 36],
              'erif': [37, 38, 39, 40, 41, 42], 'aron': [43, 44, 45, 46, 47, 48], 'bomby': [49, 50, 51, 52, 53, 54]}
JOB_CLASS = {j: c for c, js in CLASS_JOBS.items() for j in js}

# job change quests: QuestTable b39 [1, 1701NNNN] (47 quests; 1702xxxx = profession learning). NNNN -> job byte by the
# quest names (전사/마법사/궁수/도적의 길 (하) 1..4, 새로운 용사/기사/흑마법사/백마법사/사냥꾼/저격수/의적/자객의 탄생 5..12,
# 뱀파이어의 길 (하) 13, 나린의 길 15, 번개지기 나린의 길 24, 에리프의 길 25, 마스터 에리프의 길 26) and StringBag job names;
# 13 -> 18 CONFIRMED (T1 3557 report -> PrChangeJobClass last byte 0x12). 16 / 18 / 23 (vampire 2nd-job quests 3351-3353)
# UNKNOWN -> not changed.
JOB_CHANGE = {17010001: 5, 17010002: 6, 17010003: 7, 17010004: 8, 17010005: 9, 17010006: 10, 17010007: 11,
              17010008: 12, 17010009: 13, 17010010: 14, 17010011: 15, 17010012: 16, 17010013: 18, 17010015: 32,
              17010024: 33, 17010025: 38, 17010026: 39}
_quest_jobs = None


def quest_job_change(quest):
    """-> new job byte of a job change quest (QuestTable b39), else None"""
    global _quest_jobs
    if _quest_jobs is None:
        import json
        p = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'QuestTable.json')
        _quest_jobs = {}
        if os.path.exists(p):
            for r in json.load(open(p, encoding='utf-8')):
                b = r.get('b39')
                if isinstance(b, list) and len(b) > 1 and b[1] in JOB_CHANGE:
                    _quest_jobs[r['id']] = JOB_CHANGE[b[1]]
    return _quest_jobs.get(int(quest))
_attr = None


def attr_tables():
    global _attr
    if _attr is None:
        _attr = {}
        s = open(JOBDB_K, encoding='utf-8').read() if os.path.exists(JOBDB_K) else ''
        for m in re.finditer(r'<AttrTable_(\w+) maxHpFactor="([\d.]+)"[^>]*>(.*?)</AttrTable_\1>', s, re.S):
            rows = [dict((k, int(v)) for k, v in re.findall(r'(\w+)="(\d+)"', r)) for r in re.findall(r'<AttrTable ([^/]*)/>', m.group(3))]
            _attr[m.group(1)] = (float(m.group(2)), rows)
    return _attr


STAT_MOD_K = 0.009999999776482582        # K 0xd7d920: float 0.01 widened to double


def apply_stat_mod_int(cur, flat=0.0, pct=0.0, direct=False, cap=None):
    """one integer stat through the client's ApplyStatModifierList (K 0x582360, CONFIRMED static,
    analysis/reports/t3-static-verification.md 2): delta = cur x pct x 0.01f + flat computed on the FPU, stored to a
    float32 (fstp dword) and truncated toward zero by _ftol2 (0xc4de20); 'direct' stats (descriptor flag +5, the
    elemental ones) skip the float32 store. Result = cur + delta, capped by the stat's maximum. pct / flat are the
    float32 modifier pair (+4 / +0). Python doubles stand in for the x87 80-bit intermediate (exact except at
    float32 rounding ties). Not used by the server yet: it does not apply % modifiers itself (client LevelInfo wins)."""
    f32 = lambda x: struct.unpack('<f', struct.pack('<f', x))[0]
    v = cur * f32(pct) * STAT_MOD_K + f32(flat)
    if not direct:
        v = f32(v)
    out = cur + int(v)                        # int() truncates toward zero like cvttsd2si
    return min(out, cap) if cap is not None else out


def player_max_hp_mp(job, level):
    """-> (max HP, max MP, how) from the base attributes of the job's AttrTable at this level, or (None, None, reason)."""
    t = attr_tables()
    cls = JOB_CLASS.get(job, 'fighter')
    if cls not in t or not level or level < 1 or level > len(t[cls][1]):
        return None, None, 'no AttrTable for job %s level %s' % (job, level)
    factor, rows = t[cls]
    a = rows[level - 1]
    g = 0.10237 * level * level + 2.04887 * level + 10.1664
    hp = int(round(factor * (g + a['sta'])))
    mp = 15 * level + 5 * a['itl']
    return hp, mp, 'formula(%s L%d sta %d itl %d%s; equipment/buffs not counted)' % (
        cls, level, a['sta'], a['itl'], '' if job in JOB_CLASS else ', job %s UNKNOWN -> fighter table' % job)
