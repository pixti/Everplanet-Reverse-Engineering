"""Server-side world state built from game data (not from captures) + the packet serializers that turn that state
into client packets.  Analysis / field status: analysis/reports/appear-generation.md.

    Game Data (K map files via analysis/catalog/map-catalog.json, MapDb)
      -> World -> MapState (npcs, portals*, reactors*, monsters*)        (* later steps)
      -> serializers below (pd_cha_move_zone, pd_npc_appear)
      -> client

Object instance ids  [CONFIRMED, captures 7 maps: 50/50 static NPCs]:
    inst = 0x70000000 | map_id << 12 | slot,  slot = index over the map file objects in the order
    MoNpc, MoMonster (spawn points), MoPortal, MoReactor   (tools/map_catalog.py 'predicted_t1_instance').
NPC slots never depend on the monster spawn rule (NPCs come first), so every map file NPC has its instance.
"""
import json, math, os, struct, sys
from wire import msg, u8, u16, u32, i32, wstr, server_tick_ms

HERE = os.path.dirname(os.path.abspath(__file__))
MAP_CATALOG = os.path.join(HERE, '..', '..', 'analysis', 'catalog', 'map-catalog.json')
ARRIVAL_OFFSET = 2.0           # = profile_t1.ARRIVAL_OFFSET (captures 9/9)


# ---- serializers ------------------------------------------------------------------------------------------------

def zone_key(map_id):
    """16 B zoneKey = [u32 1][u16 map id][u16 0][u64 0]   [CONFIRMED 23/23 T1 + 6/6 T2 PdChaMoveZone].
    instance dungeon (is_dungeon): [u32 2][u32 dungeon map id][u32 0][u32 1]   [T1 i1 x2, i2 x2: 4/4]."""
    if is_dungeon(map_id):
        return u32(2) + u32(int(map_id)) + u32(0) + u32(1)
    return u32(1) + u16(map_id) + b'\0' * 10


# ---- instance dungeons (analysis/world/features/dungeon.md) ---------------------------------------------------------
# MapDb group 'iN', <Map layer L variant V> -> map id 0x400000 | N << 10 | L << 3 | V   (T1: i1 L1V1 0x00400409,
# i2 L1V1 0x00400809 in PdChaMoveZone / PuChaMoveZoneAck, 4/4; the layer / variant bit split is LIKELY - only L1V1 seen).
# Object instances 0x7000_0000 | N << 20 | slot (T1 i1 0x7010xxxx, i2 0x7020xxxx = a field map id with index 0, which
# no field map has; slots = the field map rule NPC -> monsters -> portals -> reactors -> breakables, i1 T1 40/40).
DUNGEON_BIT = 0x400000


def dungeon_map_id(n, layer=1, variant=1):
    return DUNGEON_BIT | (n << 10) | (layer << 3) | variant


def is_dungeon(map_id):
    try:
        return bool(int(map_id) & DUNGEON_BIT)
    except (TypeError, ValueError):
        return False


def dungeon_parts(map_id):
    """-> (N, layer, variant)"""
    m = int(map_id)
    return (m >> 10) & 0xff, (m >> 3) & 0x7f, m & 7


# tail after [i32 -1 +48][u32 0 +52]: [u8 flag +56] then
#   flag 1 (game-server entry, 62 B): 5 bytes                      (T1: 00 00 00 00 00 x5, 01 00 00 00 01 x1 = UNKNOWN)
#   flag 0 (portal move, 73 B):       [wstr ""][wstr ""] + 8 bytes   (T1 17/17 all zero)
MZ_TAIL_ENTRY = b'\x01' + b'\0' * 5
MZ_TAIL_PORTAL = b'\x00' + b'\0' * 16


def pd_cha_move_zone(map_id, player_id, pos, field2, entry=False, tail=None):
    """PdChaMoveZone  [zoneKey 16][u32 map][u32 field2][u32 player][u32 0][f32 x,y,z][i32 -1][u32 0][tail]
    field2 (+24) = the server tick (wire.server_tick_ms) at which that zone was created (World.zone_tick), always <= the
    PrSyncTick high dword (T1 captures 6/6 sessions -0.8..-15.7 h behind the tick, T2 = 0). The client stamps the static
    map props with it (K 0x790a3f world+0x502c4 = field2 + clock offset) - CONFIRMED (collision-k-vs-t1.md 15장)."""
    return msg('PdChaMoveZone', zone_key(map_id), u32(map_id), u32(field2), u32(player_id), u32(0),
               struct.pack('<3f', *pos), i32(-1), u32(0),
               tail if tail is not None else (MZ_TAIL_ENTRY if entry else MZ_TAIL_PORTAL))


NPC_ORIENT_NONE = b'\0' * 16


def set_move_zone_field2(b, field2):
    """a PdChaMoveZone (captured bytes or built) with field2 (+24) replaced"""
    return b[:24] + u32(field2) + b[28:]


def pd_npc_appear(inst, npc_id, x4, y4, orient=None, f5=0, f6=0, f8=0, f9=0, state=1, state_tail=b'\0'):
    """PdNpcAppear (45 B for state 1)  [u32 inst][u32 npc][u16 x][u16 y][f32 x4 orient][u8 f5][u8 f6][u32 cnt 0]
    [u8 f8][u8 f9][u32 state][state tail]
      x, y   = round(map file pos * 4)                                   CONFIRMED 50/50
      orient = map file 'orient' quaternion (4 f32), absent -> 16 zero B  CONFIRMED 50/50
      state 1 + [u8 0]: standing NPC (49/50). state 3 + 21 B: 'idleMoveType=path' NPC (4010022, 1 sample:
      [u8 3][u16 x,y][u32 0][u32 0][u16 x,y][u16 x,y] - a path segment, meaning LIKELY) -> not generated.
      f5 f6 cnt f8 f9: 0 in 50/50, meaning UNKNOWN."""
    o = struct.pack('<4f', *orient) if orient else NPC_ORIENT_NONE
    return msg('PdNpcAppear', u32(inst), u32(npc_id), u16(x4), u16(y4), o, u8(f5), u8(f6), u32(0), u8(f8), u8(f9),
               u32(state), state_tail)


PORTAL_ORIENT_NONE = struct.pack('<4f', 1.0, 0.0, 0.0, 0.0)


def portal_target_code(target_raw):
    """PdPortalAppear +0x34 u32: 0 for a field map target 'nG:M' (CONFIRMED 11/11); instance-dungeon target 'iN[:...]'
    -> 0x400000 | N << 10 (LIKELY 2/2: i1 0x00400400, i2 0x00400800); other targets ('e...') UNKNOWN -> 0."""
    t = (target_raw or '').replace(' ', '')
    if t.startswith('i'):
        n = t[1:].split(':')[0]
        if n.isdigit():
            return 0x400000 | int(n) << 10
    return 0


def pd_portal_appear(inst, pos, orient=None, target_code=0, invisible=0, model=''):
    """PdPortalAppear (55 B + 2 x len(modelPath))
    [u32 inst][u16 0][u16 0][u8 1][f32 x,y,z][f32 x4 orient][u32 target code][u32 0][u8 isInvisible][u8 1][wstr modelPath]
      pos         = map file MoPortal pos (f32 of the text value)          CONFIRMED 13/13
      orient      = (1,0,0,0) when the map file has no 'orient'            CONFIRMED 13/13; with 'orient': the 4 values
                    (same quaternion order as PdNpcAppear)                  UNKNOWN (no captured portal has one)
      target code = portal_target_code(targetMapId)                        0: CONFIRMED 11/11, dungeon: LIKELY 2/2
      isInvisible = map file isInvisible (absent = 0)                      CONFIRMED 1/1 + 12/12
      modelPath   = map file modelPath, else ''                            CONFIRMED 1/1 + 12/12
      u16 0, u16 0, u8 1, u32 0, u8 1: 13/13 constant, meaning UNKNOWN."""
    o = struct.pack('<4f', *orient) if orient else PORTAL_ORIENT_NONE
    return msg('PdPortalAppear', u32(inst), u16(0), u16(0), u8(1), struct.pack('<3f', *pos[:3]), o,
               u32(target_code), u32(0), u8(invisible), u8(1), wstr(model or ''))


REACTOR_ORIENT_NONE = PORTAL_ORIENT_NONE


def server_clock_hi(tick=None):
    """the u32 clock of PdReactorAppear +56: T1 = the HIGH dword of the PrSyncTick u64 the same server sends, at the time
    of sending (4/4 T1 sessions, +-10 ms) = the server tick (wire.server_tick_ms, messages.pr_sync_tick high dword)."""
    return server_tick_ms() if tick is None else tick & 0xffffffff


def pd_reactor_appear(inst, reactor_id, ordinal, pos, orient=None, scale=1.0, clock=0):
    """PdReactorAppear (70 B)
    [u32 inst][u32 reactorId][u32 ordinal][i32 -1][f32 x,y,z][f32 x4 orient][f32 scale][u32 0][u32 clock][wstr ""][u32 cnt 0]
    [u8 0][u8 0]
      reactorId / pos / orient / scale = map file MoReactor (orient absent -> (1,0,0,0), scale absent -> 1.0)  CONFIRMED 144/144
        (heightOffset / isAbsHeight are NOT applied to the packet z: CONFIRMED on 52 captured reactors that have them)
      ordinal = 1-based rank among the map's reactors whose ReactorTable b3 = 1 (slot order), else 0   see appear-generation.md
      clock   = server_clock_hi() at sending                                                         CONFIRMED (relation)
      i32 -1, u32 0, wstr "", cnt 0, u8 0, u8 0: 144/144 constant, meaning UNKNOWN."""
    o = struct.pack('<4f', *orient) if orient else REACTOR_ORIENT_NONE
    return msg('PdReactorAppear', u32(inst), u32(reactor_id), u32(ordinal), i32(-1), struct.pack('<3f', *pos[:3]), o,
               struct.pack('<f', scale), u32(0), u32(clock), wstr(''), u32(0), u8(0), u8(0))


MONSTER_MASK = bytes.fromhex('070000000000000000000400000000')   # StatArchive mask of every captured appear (667/667)


def pd_monster_appear(inst, monster_id, level, hp, x4, y4, rank=0, f6=2):
    """PcMonsterAppear (93 B; 92 B when HP < 32 is a 1-byte vint)
    [u32 inst][u32 monsterId][u8 rank][b15 mask][u8 0][u8 1][u8 f6][u8 level][vint HP][u8 0][u32 0][u16 x][u16 y]
    [u32 state 2][u32 0][u32 0][u32 0][u16 x,y][u16 x,y][u32 0][u8 3][u16 x,y][u32 0][u32 0][u16 x,y][u16 x,y][u8 0]
      monsterId          spawn point candidate (pb roll)                                   CONFIRMED 532/532 in the point's list
      level              uniform roll in the candidate minLevel..maxLevel (MonsterTable b27 / 1 if absent)  CONFIRMED range 532/532
      HP                 current HP; max = CombatStatPresetDb DefaultPreset[level].maxHp x preset hpMultiplier (MonsterTable b7)
                         x GameConstDb hpModRate_<rank>                                   CONFIRMED 664/667 (3 = damaged)
      rank (u8 +12)      0 normal (666/667); 2 once with HP = 2 x max (hpModRate_Veteran = 2) -> veteran LIKELY 1/1
      level              u8 (original reader: CONFIRMED - a 2-byte vint 57 breaks the read; the captured L57 is 0x39)
      f6                 2 (661/667), 1 for the 6 level-57..59 3010004/5 appears; the reader ignores it for the level
                         width (any f6 + u8 level reads 93/93)                                     meaning UNKNOWN
      x, y               position (world x 4), repeated 7 times; state 2 + [u8 3] block = the PdNpcAppear path-state layout
                         with start = end (standing)                                       structure CONFIRMED, meaning LIKELY
      73 B form (4/667): state 6 and no path block -> the client draws a grey, untargetable monster (not generated).
      mask, u8 0/1, u32 0 fields: constant in all captures, meaning UNKNOWN."""
    xy = struct.pack('<HH', x4 & 0xffff, y4 & 0xffff)
    return msg('PcMonsterAppear', u32(inst), u32(monster_id), u8(rank), MONSTER_MASK, u8(0), u8(1), u8(f6),
               u8(level), _vint(hp), u8(0), u32(0), xy, u32(2), u32(0), u32(0), u32(0), xy, xy, u32(0), u8(3), xy,
               u32(0), u32(0), xy, xy, u8(0))


def _read_vint(b, p):
    b0 = b[p]; c = b0 >> 6
    if c == 3:
        return struct.unpack_from('<i', b, p + 1)[0], p + 5
    if c == 0:
        v, n = b0 & 31, 1
    elif c == 1:
        v, n = (b0 & 31) | b[p + 1] << 5, 2
    else:
        v, n = (b0 & 31) | (b[p + 1] | b[p + 2] << 8) << 5, 3
    return (-1 - v if b0 & 0x20 else v), p + n


def parse_monster_appear(b):
    """captured PcMonsterAppear -> dict(inst, monster, rank, f6, level, hp, x, y, state, len) (layout of pd_monster_appear)."""
    inst, mid = struct.unpack_from('<II', b, 4)
    level = b[31]                      # u8 (original reader: a vint 57 is mis-read, the captured L57 is the byte 0x39)
    hp, p = _read_vint(b, 32)
    x, y = struct.unpack_from('<HH', b, p + 5)
    state = struct.unpack_from('<I', b, p + 9)[0]
    return dict(inst=inst, monster=mid, rank=b[12], f6=b[30], level=level, hp=hp, x=x, y=y, state=state, len=len(b))


def _vint(v):
    """WriteVarInt (= messages.vint; ReadVarInt 0xadcae0)."""
    neg = v < 0
    w = -1 - v if neg else v
    sg = 0x20 if neg else 0
    if w < 32:
        return bytes([w | sg])
    if w < 32 << 8:
        return bytes([0x40 | sg | (w & 31), w >> 5])
    if w < 32 << 16:
        return bytes([0x80 | sg | (w & 31)]) + struct.pack('<H', w >> 5)
    return b'\xc0' + struct.pack('<i', v)


GAMEDB_K = os.path.join(HERE, '..', '..', 'extracted', 'official', 'GameDb', '@kr')
MONSTER_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'MonsterTable.json')    # Korean GameDb
_combat = None


def combat_tables():
    """(DefaultPreset maxHp by level, preset hpMultiplier, rank hpModRate, MonsterTable) from the Korean GameDb."""
    global _combat
    if _combat is None:
        import re
        t = open(os.path.join(GAMEDB_K, 'CombatStatPresetDb.bml.xml'), encoding='utf-8').read()
        hp = [int(x) for x in re.findall(r'<CombatStat maxHp="(\d+)"', t)]
        mult = {a: float(b) for a, b in re.findall(r'<Preset name="(\w+)" hpMultiplier="([\d.]+)"', t)}
        g = open(os.path.join(GAMEDB_K, 'GameConstDb.bml.xml'), encoding='utf-8').read(4000)
        rank = {k.lower(): float(v) for k, v in re.findall(r'hpModRate_(Veteran|Chief|MiniBoss|Boss)="([\d.]+)"', g)}
        mt = {r['id']: r for r in json.load(open(MONSTER_TABLE, encoding='utf-8'))} if os.path.exists(MONSTER_TABLE) else {}
        _combat = (hp, mult, rank, mt)
    return _combat


# rank byte -> GameConstDb *ModRate_<rank> key. CONFIRMED (client T1 0x51e896 CzMonster name prefix: byte 2 -> StringBag
# 'veteran' 강인한, 3 -> 'chief' 우두머리; T1 1/1 veteran HP x2, T3 veteran = 2). 0 / 1 = normal (T1 0, T3 1).
RANKS = {0: None, 1: None, 2: 'veteran', 3: 'chief'}
_rank_mods = None
SPAWN_RANKS = True      # ep_server --monster-ranks on|off (veteran / chief rolls of world-rolled monsters)


def rank_mod(kind, rank):
    """GameConstDb <kind>ModRate_<Rank> (kind 'hp' / 'damage' / 'xp' / 'money'): veteran 2 / 2 / 2 / 2, chief 4 / 3 / 4 / 4."""
    global _rank_mods
    if _rank_mods is None:
        import re
        g = open(os.path.join(GAMEDB_K, 'GameConstDb.bml.xml'), encoding='utf-8').read()
        _rank_mods = {(k.lower(), r.lower()): float(v) for k, r, v in
                      re.findall(r'\b(hp|damage|xp|money)ModRate_(Veteran|Chief|MiniBoss|Boss)="([\d.]+)"', g)}
    return _rank_mods.get((kind, RANKS.get(rank) or ''), 1.0)


def roll_rank(point, rng):
    """rank of one spawned monster from its map file point: spawnChiefPb then spawnVeteranPb (/2^20; e.g. 6 % / 1 %).
    Per-monster independent roll + chief checked first = localhost rule (the server's order UNKNOWN)."""
    a = (point or {}).get('raw_attrs') or {}
    r = rng.random() * 1048576
    ch, vt = _pb(a.get('spawnChiefPb')), _pb(a.get('spawnVeteranPb'))
    if r < ch:
        return 3
    if r < ch + vt:
        return 2
    return 0


# ---- monster attacks (analysis/world/features/monster-attack.md; tools/hits_taken.py = T1 400 hits on 2303) ----------
SKILL_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'SkillTable.json')
_attack = None


def _attack_tables():
    """(DefaultPreset physMeleeDamage by level, preset damageMultiplier, rank damageModRate, SkillTable rows)."""
    global _attack
    if _attack is None:
        import re
        t = open(os.path.join(GAMEDB_K, 'CombatStatPresetDb.bml.xml'), encoding='utf-8').read()
        d = t[t.find('<DefaultPreset'):t.find('</DefaultPreset>')]
        melee = [int(x) for x in re.findall(r'<CombatStat [^>]*\bphysMeleeDamage="(\d+)"', d)]
        global _dps
        _dps = [int(x) for x in re.findall(r'<CombatStat [^>]*\bmainWeaponDps="(\d+)"', d)]
        mult = {a: float(b) for a, b in re.findall(r'<Preset name="(\w+)" hpMultiplier="[^"]*" damageMultiplier="([\d.]+)"', t)}
        g = open(os.path.join(GAMEDB_K, 'GameConstDb.bml.xml'), encoding='utf-8').read(4000)
        rank = {k.lower(): float(v) for k, v in re.findall(r'damageModRate_(Veteran|Chief|MiniBoss|Boss)="([\d.]+)"', g)}
        st = {r['id']: r for r in json.load(open(SKILL_TABLE, encoding='utf-8'))} if os.path.exists(SKILL_TABLE) else {}
        _attack = (melee, mult, rank, st)
    return _attack


def _f32(i):
    return struct.unpack('<f', struct.pack('<I', int(i) & 0xffffffff))[0]


def skill_cooldown_ms(skill_id, default=2000):
    """cooldown of a skill: SkillTable b16 'Skill' record, the first int 100..600000 followed by 0 (2150002/3/5/6
    5000/5000/3000/3000, 2160003/4 2000 = the T1 cooldown archive values 5000 / 3000 / 2000 sent at once; LIKELY - the
    record layout is flag-driven)"""
    st = _attack_tables()[3].get(skill_id)
    b16 = (st or {}).get('b16')
    v = b16.get('v') if isinstance(b16, dict) else None
    for i in range(3, len(v or []) - 1):
        if isinstance(v[i], int) and 100 <= v[i] <= 600000 and v[i + 1] == 0:
            return v[i]
    return default


def monster_skill(skill_id):
    """SkillTable b17 'Skill' of a monster skill -> dict(hit_ms, mult) or None.
      hit_ms = the first integer after the skill's first field (2061022 [165520, 420, ..] -> 420; 2061010 [165521, name,
               1550, ..] -> 1550) = the u32 the T1 server put in every hit record of that skill (400/400)  CONFIRMED
      mult   = SrDamage float (평타 1.0, 독니 2.0; observed damage ratio 3.7 : 8.6)                      LIKELY
               ~55 ranged / magic skills store a 64-bit value = two f32 [low][high] (2061017 fireball [12.0][1.0],
               2061570 lightning [24.0][2.0]; low = 12 x high in almost all): mult = HIGH (same scale as the melee
               values). Before 2026-10-06 the low f32 was used -> x12 / x24 hits (K: L11/L22 casters hit 265-304).
               T1 2061570 (3010042 L10) 2 hits: observed / model base = 1.25 -> low 24 DISPROVEN, high 2.0 LIKELY."""
    st = _attack_tables()[3].get(skill_id)
    b17 = (st or {}).get('b17')
    if not isinstance(b17, list) or len(b17) < 2 or not isinstance(b17[1], dict):
        return None
    v = b17[1].get('v') or []
    # flag bit 0x4 (165524 vs 165520) = projectile skill: [flag][f32 projectile speed][cast ms]..; T1 hit ms = cast ms +
    # 25..66 ms flight (2061570 1180 -> 1229 / 1246, 2061309 500 -> 525..551, 8/8) -> cast ms (flight time UNKNOWN).
    # Before 2026-10-06 the speed f32 was read as the hit ms (1,097,859,072 ms) -> the client never applied those hits.
    proj = bool(v and isinstance(v[0], int) and v[0] & 4 and len(v) > 2 and isinstance(v[1], int) and isinstance(v[2], int))
    hit_ms = v[2] if proj else next((x for x in v[1:] if isinstance(x, int)), 0)
    mult = None
    for x in v:
        if isinstance(x, dict) and x.get('@') == 'SrDamage' and len(x.get('v', [])) > 1:
            raw = x['v'][1]
            if isinstance(raw, int):
                mult = _f32(raw >> 32) if raw > 0xffffffff else _f32(raw)
    return dict(skill=skill_id, hit_ms=hit_ms, mult=mult)


def monster_attack_profile(monster_id, level, rank=0):
    """-> dict(attack, skills=[dict(skill, skill64, cooldown_ms, hit_ms, mult)]) or None.
      attack = CombatStatPresetDb DefaultPreset[level].physMeleeDamage x preset damageMultiplier (MonsterTable b7)
               x GameConstDb damageModRate_<rank>                       (monster maxHp uses the same rows: CONFIRMED)
      skills = MonsterTable b31 [?, ?, n, (u64 skill | level << 32, cooldown ms) x n, f32, drops...]
               (3010002: 독니 10000 + 평타 2000, 3010004: 평타 2000; T1 hit gaps 1.9-2.0 s)       LIKELY"""
    melee, mult, rmod, _ = _attack_tables()
    mt = combat_tables()[3].get(monster_id) or {}
    if not level or level < 1 or level > len(melee):
        return None
    b7 = mt.get('b7')
    preset = b7[0] if isinstance(b7, list) else b7
    atk = melee[level - 1] * mult.get(preset, 1.0) * rmod.get(RANKS.get(rank) or '', 1.0)
    b31 = mt.get('b31') or []
    skills = []
    if len(b31) > 3 and isinstance(b31[2], int):
        for k in range(b31[2]):
            if 4 + 2 * k >= len(b31):
                break
            s64, cd = b31[3 + 2 * k], b31[4 + 2 * k]
            info = monster_skill(s64 & 0xffffffff)
            if info:
                skills.append(dict(info, skill64=s64, cooldown_ms=cd))
    return dict(attack=atk, preset=preset, skills=skills, dps=(_dps[level - 1] if _dps and level <= len(_dps) else None),
                melee=melee[level - 1]) if skills else None


# damage MODEL (fitted, NOT the real formula - which is server-side and UNKNOWN). T1 400 hits (hits_taken.py):
#   damage = round(attack x skill mult x X / (pdef + X) x U(1 - var, 1 + var)), min 1, X = 5.34 x monster level + 28.0
#     pdef = the player's physical defense from the client LevelInfo 'pdef'; var = DefaultPreset mainWeaponVar 0.15
#     27 (monster, level, skill, player pdef) groups: mean within ~15 % except 3020071 (obs 0.19 vs 0.27)
#   dodge: kind 0x21, T1 66 / 395 = 16.7 % (all levels together; pdod / level dependence UNKNOWN)
HIT_X_PER_LEVEL, HIT_X_BASE, HIT_VAR, HIT_DODGE_RATE, HIT_DODGE_A = 5.34, 28.0, 0.15, 0.167, 4
HIT_DEFAULT_PDEF = 210          # T1 2303 L9-L13 LevelInfo pdef 203-242, used until the client reports its own


_dps = None

# ORIGINAL client hit formula (2026-10-07, analysis/world/features/damage-formula.md): T1 GameClient.exe 0xa030f0 run in
# Unicorn (tools/combat_emu.py) - the client's generic attacker/defender function (player -> monster damage uses it):
#   pre    = (mainWeaponDps + subWeaponDps + skill add) x physMeleeDamage x 0.01 x weapon slowness x skill SrDamage
#            mult, x (1 +- mainWeaponVar)                                                (monster rows: DefaultPreset[L])
#   reduce = 0.25 x defender physDefense / (27 x attacker level + 150) + defender physMeleeAbsorbBonus
#            + 0.05 x (defender level - attacker level), clamped to [-0.1, cap] (cap 0.7 / 1.0 by a flag)
#   damage = trunc(pre x (1 - reduce))          probes: def 200 @L10 -> x0.88, +2 / +10 levels -> x0.89 / x0.50,
#                                               attacker 20 levels above -> x1.10 (floor -0.1)
# The T1 free server's hits fit the same formula WITHOUT the level term (3010004 L5 vs L9: 5.0 vs observed 5.1) - a
# free-server simplification; the original rule is the client's. Player absorb bonus: not reported (LevelInfo) -> 0.
REDUCE_FLOOR, REDUCE_CAP_PLAYER = -0.1, 0.7      # cap: 0.7 with the defender flag (player defender LIKELY), else 1.0
DAMAGE_MODEL = 'original'                         # ep_server --damage-model original | t1fit


_emu, _emu_lock, _rows = None, None, None


def _preset_rows():
    global _rows
    if _rows is None:
        import re
        t = open(os.path.join(GAMEDB_K, 'CombatStatPresetDb.bml.xml'), encoding='utf-8').read()
        d = t[t.find('<DefaultPreset'):t.find('</DefaultPreset>')]
        _rows = [dict(re.findall(r'(\w+)="([^"]*)"', m)) for m in re.findall(r'<CombatStat ([^>]*)/>', d)]
    return _rows


def combat_emu_init():
    """load the client image into Unicorn once (~0.5 s) - called at server start, not inside a game thread"""
    global _emu, _emu_lock
    import threading
    if _emu is None:
        sys.path.insert(0, os.path.join(HERE, '..'))
        import combat_emu
        _emu, _emu_lock = combat_emu.Emu(), threading.Lock()
        _emu.FIELDS, _emu.FLOATS = combat_emu.FIELDS, combat_emu.FLOATS
        _preset_rows()
    return _emu


def monster_hit_client(mlevel, dmg_mult, skill, plevel, pstats, rng):
    """(kind, damage, outcome) from the ORIGINAL client hit function T1 0xa030f0 executed in Unicorn (tools/combat_emu.py):
    hit / crit (x2) / block / dodge chances and the damage all come from the client code. Attacker = the monster's
    CombatStatPresetDb DefaultPreset[level] row with physMelee/RangeDamage x (preset damageMultiplier x rank
    damageModRate); defender = the player: level, physDefense / physDodge / physBlockChance / physDodgeChanceBonus from
    the client's LevelInfo (pdef / pdod / pbc / pdcb; missing -> defaults below). Outcome: 1 hit, 2 crit, 3 block,
    4 dodge. ~0.25 ms per hit. Field flags 0 (no battle-level cap, reduction cap 1.0)."""
    combat_emu_init()
    r = _preset_rows()[max(1, min(mlevel, len(_preset_rows()))) - 1]
    att = {}
    for k, v in r.items():
        if k in _emu.FIELDS:
            att[k] = float(v) if k in _emu.FLOATS else int(float(v))
    for k in ('physMeleeDamage', 'physRangeDamage'):
        att[k] = int(round(att.get(k, 0) * dmg_mult))
    dfn = dict(physDefense=int(pstats.get('pdef') or 0), physDodge=int(pstats.get('pdod') or 0),
               physBlockChance=float(pstats.get('pbc') or 0.0), physDodgeChanceBonus=float(pstats.get('pdcb') or 0.0))
    with _emu_lock:
        res = _emu.run(mlevel, att, plevel, dfn, kind=0, sr={8: float(skill.get('mult') or 1.0)},
                       seed=rng.getrandbits(32))
    out = res['result']
    if out == 4 or out == 5:
        return 0x21, 0, out
    return 0x22, max(1, res['dmg']), out


def monster_hit(attack, skill, mlevel, pdef, rng, plevel=None, dps=None, absorb=0.0, model=None):
    """-> (kind, damage): kind 0x21 dodge (damage 0) or 0x22 hit. model 'original' needs plevel and dps."""
    if rng.random() < HIT_DODGE_RATE:
        return 0x21, 0
    if (model or DAMAGE_MODEL) == 'original' and plevel and dps:
        pdef = HIT_DEFAULT_PDEF if pdef is None else max(0, pdef)
        pre = dps * attack * 0.01 * (skill.get('mult') or 1.0) * rng.uniform(1 - HIT_VAR, 1 + HIT_VAR)
        red = 0.25 * pdef / (27 * mlevel + 150) + absorb + 0.05 * (plevel - mlevel)
        red = min(max(red, REDUCE_FLOOR), REDUCE_CAP_PLAYER)
        return 0x22, max(1, int(pre * (1 - red)))
    x = HIT_X_PER_LEVEL * mlevel + HIT_X_BASE
    pdef = HIT_DEFAULT_PDEF if pdef is None else max(0, pdef)
    d = attack * (skill.get('mult') or 1.0) * x / (pdef + x) * rng.uniform(1 - HIT_VAR, 1 + HIT_VAR)
    return 0x22, max(1, int(round(d)))


def monster_max_hp(monster_id, level, rank=0):
    hp, mult, rmod, mt = combat_tables()
    if not level or level < 1 or level > len(hp):
        return None
    b7 = (mt.get(monster_id) or {}).get('b7')
    preset = b7[0] if isinstance(b7, list) else b7
    r = rmod.get(RANKS.get(rank) or '', 1.0)
    return int(round(hp[level - 1] * mult.get(preset, 1.0) * r))


def monster_level_range(monster_id, cand_attrs):
    _, _, _, mt = combat_tables()
    base = (mt.get(monster_id) or {}).get('b27') or 1
    return int(cand_attrs.get('minLevel', base)), int(cand_attrs.get('maxLevel', cand_attrs.get('minLevel', base)))


# ---- world state ------------------------------------------------------------------------------------------------

def _floats(s):
    return [float(v) for v in s.split()] if s else []


def obj_inst(map_id, slot):
    if is_dungeon(map_id):
        n, layer, variant = dungeon_parts(map_id)
        # layer / variant > 1: this server's band choice (UNKNOWN, no capture); World._obj looks dungeons up by content
        return 0x70000000 | (n << 20) | ((layer - 1) << 16) | ((variant - 1) << 14) | slot
    return 0x70000000 | (map_id << 12) | slot


def target_dungeon(target_raw):
    """'iN' / 'iN:...' -> N, else None"""
    t = (target_raw or '').replace(' ', '')
    if t.startswith('i'):
        n = t[1:].split(':')[0]
        return int(n) if n.isdigit() else None
    return None


def target_map_numeric(target_raw):
    """'nG:M' -> G * 256 + M (MapDb numeric id); instance dungeons / other kinds -> None."""
    t = (target_raw or '').replace(' ', '')
    if t.startswith('n') and ':' in t:
        g, m = t[1:].split(':', 1)
        if g.isdigit() and m.isdigit():
            return int(g) * 256 + int(m)
    return None


class NpcState:
    __slots__ = ('inst', 'npc_id', 'pos', 'orient', 'idle_move', 'path_id', 'source')

    def __init__(self, inst, npc_id, pos, orient=None, idle_move=None, path_id=None, source='K map file'):
        self.inst, self.npc_id, self.pos, self.orient = inst, npc_id, pos, orient
        self.idle_move, self.path_id, self.source = idle_move, path_id, source

    @property
    def x4(self):
        return int(round(self.pos[0] * 4))

    @property
    def y4(self):
        return int(round(self.pos[1] * 4))

    def appear(self):
        # path NPCs: the patrol (state 3) is not generated (path data / timing UNKNOWN) -> sent standing (state 1)
        return pd_npc_appear(self.inst, self.npc_id, self.x4, self.y4, self.orient)


UNOBSERVED_PORTAL_ATTRS = ('orient', 'portalType', 'targetMapObjectId', 'enterGeneralScriptId', 'checkChaLevelLimit')


class PortalState:
    __slots__ = ('inst', 'index', 'pos', 'orient', 'target_raw', 'target_map', 'invisible', 'model', 'attrs', 'source',
                 'portal_type')

    def __init__(self, inst, index, pos, a, source='K map file'):
        self.inst, self.index, self.pos, self.attrs, self.source = inst, index, pos, a, source
        self.portal_type = a.get('portalType')     # 'hubSave' (12 town portals -> n8:1) / 'hubLoad' (n8:1 only)
        ori = _floats(a.get('orient'))
        self.orient = ori if len(ori) == 4 else None
        self.target_raw = (a.get('targetMapId') or '').replace(' ', '')
        self.target_map = target_map_numeric(self.target_raw)
        self.invisible = 1 if a.get('isInvisible') == '1' else 0
        self.model = a.get('modelPath') or ''

    def unobserved_attrs(self):
        """map file attributes that no captured portal had (their effect on the packet / server is UNKNOWN)."""
        return sorted(k for k in self.attrs if k in UNOBSERVED_PORTAL_ATTRS)

    def appear(self):
        return pd_portal_appear(self.inst, self.pos, self.orient, portal_target_code(self.target_raw), self.invisible, self.model)


NPC_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'NpcTable.json')           # Korean GameDb
NPC_STACK_DIST = 1.5
_npc_names = None


def npc_names():
    """{npc id: NpcTable b0 name} (Korean GameDb)."""
    global _npc_names
    if _npc_names is None:
        _npc_names = {r['id']: r.get('b0') for r in json.load(open(NPC_TABLE, encoding='utf-8'))} if os.path.exists(NPC_TABLE) else {}
    return _npc_names


class MonsterState:
    """one spawned monster (a slot of the map).  source 'capture' = the captured snapshot's roll (monster id, level,
    position, rank kept), 'world' = rolled here from the map file spawn point."""
    __slots__ = ('inst', 'monster_id', 'level', 'rank', 'max_hp', 'x4', 'y4', 'point', 'home', 'idle_type', 'regen_ms', 'source')

    def __init__(self, inst, monster_id, level, x4, y4, point=None, rank=0, source='world'):
        self.inst, self.monster_id, self.level, self.rank, self.source = inst, monster_id, level, rank, source
        self.x4, self.y4, self.point = int(x4), int(y4), point
        self.max_hp = monster_max_hp(monster_id, level, rank)
        pa = (point or {}).get('raw_attrs') or {}
        pp = _floats(pa.get('pos'))
        self.home = (pp[0] * 4, pp[1] * 4) if len(pp) >= 2 else (self.x4, self.y4)
        self.idle_type = pa.get('idleMoveType')
        self.regen_ms = int(pa['regenTime']) if (pa.get('regenTime') or '').isdigit() else None

    def appear(self, hp=None, pos=None):
        x, y = pos if pos else (self.x4, self.y4)
        return pd_monster_appear(self.inst, self.monster_id, self.level, self.max_hp if hp is None else hp,
                                 int(round(x)), int(round(y)), self.rank)


def _pb(v):
    return int(v[1:]) if isinstance(v, str) and v[:1] == 'P' and v[1:].isdigit() else 0


def roll_point(point, rng, rule='roll'):
    """[(monster id, level, candidate attrs)] spawned by one map file monster point: count by spawnNumberNPb (default
    profile of the file; the _Dif2/_Dif3 difficulty variants are ignored), each monster by the candidates' pb, level
    uniform in minLevel..maxLevel. Veteran / chief rolls (spawnVeteranPb / spawnChiefPb) are NOT made (rank encoding
    UNKNOWN beyond 1 veteran sample)."""
    a = point.get('raw_attrs') or {}
    counts = [(int(k[len('spawnNumber'):-2]), _pb(v)) for k, v in a.items()
              if k.startswith('spawnNumber') and k.endswith('Pb') and k[len('spawnNumber'):-2].isdigit()]
    n = 1
    if counts and rule == 'roll':
        r, acc = rng.random() * 1048576, 0
        n = counts[-1][0]
        for c, pb in sorted(counts):
            acc += pb
            if r < acc:
                n = c
                break
    cands = point.get('candidates') or []
    out = []
    for _ in range(n):
        if not cands:
            break
        r, acc, pick = rng.random() * sum(_pb(c['raw_attrs'].get('pb')) or 1 for c in cands), 0, cands[-1]
        for c in cands:
            acc += _pb(c['raw_attrs'].get('pb')) or 1
            if r < acc:
                pick = c
                break
        lo, hi = monster_level_range(pick['monster_id'], pick['raw_attrs'])
        out.append((pick['monster_id'], rng.randint(lo, max(lo, hi)), pick['raw_attrs']))
    return out


REACTOR_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'ReactorTable.json')   # Korean GameDb
UNOBSERVED_REACTOR_ATTRS = ('tag', 'firstTimeoutBonus')
_reactor_table = None


def reactor_table():
    global _reactor_table
    if _reactor_table is None:
        _reactor_table = {r['id']: r for r in json.load(open(REACTOR_TABLE, encoding='utf-8'))} if os.path.exists(REACTOR_TABLE) else {}
    return _reactor_table


class ReactorState:
    __slots__ = ('inst', 'index', 'reactor_id', 'pos', 'orient', 'scale', 'ordinal', 'attrs', 'source')

    def __init__(self, inst, index, reactor_id, pos, a, ordinal, source='K map file'):
        self.inst, self.index, self.reactor_id, self.pos, self.attrs, self.source = inst, index, reactor_id, pos, a, source
        ori = _floats(a.get('orient'))
        self.orient = ori if len(ori) == 4 else None
        self.scale = float(a['scale']) if a.get('scale') else 1.0
        self.ordinal = ordinal

    def unobserved_attrs(self):
        return sorted(k for k in self.attrs if k in UNOBSERVED_REACTOR_ATTRS)

    def appear(self, clock=None):
        return pd_reactor_appear(self.inst, self.reactor_id, self.ordinal, self.pos, self.orient, self.scale,
                                 server_clock_hi() if clock is None else clock)


class MapState:
    def __init__(self, map_id, row, monster_slots=None, captured_monsters=None, rng=None, spawn_rule='roll'):
        self.map_id, self.key = map_id, row.get('key')
        self.name = (row.get('raw_attrs') or {}).get('name')
        self.rebirth_key = (row.get('raw_attrs') or {}).get('rebirthMapId')    # MapDb rebirthMapId ('n1:3')
        o = row.get('objects') or {}
        self.file = (row.get('sources') or {}).get('K_map_file')
        self.has_file = bool(self.file)
        self.npcs = {}
        for n in o.get('npcs') or []:
            a = n.get('other_attrs') or {}
            p = _floats(n.get('pos'))
            if len(p) < 2:
                continue
            ori = _floats(a.get('orient')) or None
            st = NpcState(obj_inst(map_id, n['index']), n['npc_id'], p, ori if ori and len(ori) == 4 else None,
                          a.get('idleMoveType'), a.get('idlePathId'))
            self.npcs[st.inst] = st
        # same-character NPC versions placed on top of each other (only map 2049 n8:1 in all 452 maps: Polo 4081059 /
        # 4081011 / 4081071, Bosjim 4080032 / 4080035, Maho 4081072 / 4081092 - same NpcTable b0 name, < 1.5 apart,
        # different shop lists). Which version the real server spawns is UNKNOWN (no capture) -> SUSPECTED rule: only
        # the first one (map file order) is sent; the others stay in the world state (dialog / table lookups).
        self.npc_hidden = {}
        nt = npc_names()
        lst = list(self.npcs.values())
        for i, a in enumerate(lst):
            if a.inst in self.npc_hidden:
                continue
            for b in lst[i + 1:]:
                if b.inst not in self.npc_hidden and nt.get(a.npc_id) and nt.get(a.npc_id) == nt.get(b.npc_id) and \
                        math.hypot(a.pos[0] - b.pos[0], a.pos[1] - b.pos[1]) < NPC_STACK_DIST:
                    self.npc_hidden[b.inst] = a.inst
        # object slots: NPCs, then one slot per SPAWNED monster, then portals, then reactors.
        # monster slot count: single-spawn map (every point has spawnNumber1Pb only) = number of points (CONFIRMED 5 maps);
        # multi-spawn map = monsters actually spawned (261: 4 + 37 = 0x29, 262: 4 + 61 = 0x41 = first portal slot,
        # CONFIRMED 2/2) = a server roll -> the captured snapshot's monster count (monster_slots) when there is one,
        # else the maximum (spawnNumber2Pb points counted 2; the real server's roll for an uncaptured map is UNKNOWN).
        pts = o.get('monster_points') or []
        spawn_keys = [[k for k in (p.get('raw_attrs') or {}) if k.startswith('spawnNumber') and k.endswith('Pb')] for p in pts]
        self.single_spawn = all(set(ks) <= {'spawnNumber1Pb'} for ks in spawn_keys)
        # monsters: the captured snapshot's roll when there is one, else rolled here (roll_point) in point order with
        # consecutive slots per point (LIKELY: 261/262 captured instances follow the point order, wander blurs it)
        nbase = len(o.get('npcs') or [])
        self.monsters = {}
        if captured_monsters is not None:
            for inst, mid, level, x4, y4, rank in captured_monsters:
                slot = (inst & 0xfff) - nbase
                pt = pts[slot] if self.single_spawn and 0 <= slot < len(pts) else self._nearest_point(pts, mid, x4, y4)
                self.monsters[inst] = MonsterState(inst, mid, level, x4, y4, pt, rank, 'capture')
            if self.single_spawn:
                # T1: a single-spawn map has one live monster per point (257/258/260/263 entries: every point; a
                # snapshot taken while one was dead lacks it - 260 T1-4: 46 of 47). The absent slot is rolled here.
                import random
                rng = rng or random.Random()
                for i, p in enumerate(pts):
                    inst = obj_inst(map_id, nbase + i)
                    if inst not in self.monsters:
                        pp = _floats(p.get('pos'))
                        for mid, level, _ in roll_point(p, rng)[:1]:
                            self.monsters[inst] = MonsterState(inst, mid, level, pp[0] * 4, pp[1] * 4, p,
                                                               roll_rank(p, rng) if SPAWN_RANKS else 0, 'world (slot absent from the snapshot)')
        else:
            import random
            rng = rng or random.Random()
            slot = nbase
            for p in pts:
                pp = _floats(p.get('pos'))
                for mid, level, _ in roll_point(p, rng, spawn_rule):
                    st = MonsterState(obj_inst(map_id, slot), mid, level, pp[0] * 4, pp[1] * 4, p,
                                      roll_rank(p, rng) if SPAWN_RANKS else 0, 'world')
                    self.monsters[st.inst] = st
                    slot += 1
        if self.single_spawn:
            self.monster_slots, self.monster_slots_src = len(pts), 'spawn points (single-spawn map)'
        elif monster_slots is not None:
            self.monster_slots, self.monster_slots_src = monster_slots, 'captured snapshot monster count'
        else:
            self.monster_slots, self.monster_slots_src = len(self.monsters), 'world roll, rule %s' % spawn_rule
        base = nbase + self.monster_slots
        self.portals = {}
        for x in o.get('portals') or []:
            p = _floats(x.get('pos'))
            if len(p) < 3:
                continue
            st = PortalState(obj_inst(map_id, base + x['index']), x['index'], p, x.get('raw_attrs') or {})
            self.portals[st.inst] = st
        base += len(o.get('portals') or [])
        self.reactors, rank = {}, 0
        rt = reactor_table()
        for x in o.get('reactors') or []:
            p = _floats(x.get('pos'))
            if len(p) < 3:
                continue
            rid = x['reactor_id']
            ordinal = 0
            if (rt.get(rid) or {}).get('b3') == 1:
                rank += 1
                ordinal = rank
            st = ReactorState(obj_inst(map_id, base + x['index']), x['index'], rid, p, x.get('raw_attrs') or {}, ordinal)
            self.reactors[st.inst] = st
        self.portal_pos = [_floats(x['pos']) for x in o.get('portals') or [] if x.get('pos')]
        pts2 = [_floats(x['pos'])[:2] for k in ('npcs', 'monster_points', 'portals', 'reactors') for x in o.get(k) or [] if x.get('pos')]
        self.centroid = (sum(q[0] for q in pts2) / len(pts2), sum(q[1] for q in pts2) / len(pts2)) if pts2 else None

    def near(self, pos):
        """the capture arrival rule (9/9 portal moves): 2 units from a portal toward the map interior, 45 deg snap."""
        x, y, z = pos[:3]
        cx, cy = self.centroid or (x, y)
        a = round(math.atan2(cy - y, cx - x) / (math.pi / 4)) * (math.pi / 4)
        return (x + ARRIVAL_OFFSET * math.cos(a), y + ARRIVAL_OFFSET * math.sin(a), z)

    def entry_pos(self):
        """entry position for a map entered WITHOUT a captured / rule arrival: near() of the map file's FIRST portal.
        The real server's spawn point for such an entry is UNKNOWN. Returns ((x, y, z), how) or (None, reason)."""
        if not self.portal_pos:
            return None, 'map %d has no portal in its map file' % self.map_id
        return self.near(self.portal_pos[0]), 'rule(first portal of the map file)'

    def dummy_pos(self, name):
        """<MoDummy id=name pos=..> of the map file -> (x, y, z) or None ('#start', '#hostilearrive', ...)."""
        if name == '#start':
            return self.start_pos()[0]
        import re
        f = self.file and os.path.join(HERE, '..', '..', self.file)
        if not f or not os.path.exists(f):
            return None
        m = re.search(r'<MoDummy\b[^>]*\bid="%s"[^>]*>' % re.escape(name), open(f, encoding='utf-8').read())
        p = _floats(re.search(r'\bpos="([^"]*)"', m.group(0)).group(1)) if m else []
        return tuple(p[:3]) if len(p) >= 3 else None

    def start_pos(self):
        """the map file's <MoDummy id="#start" pos=...> -> ((x, y, z), how) or (None, reason).
        T1 town revive (M-K2, PuCharRebirth [1]) arrived in 259 at (87.0, 60.0, 0.2421875) = exactly the 259 map file
        '#start' dummy [CONFIRMED 1/1]. 450 of 452 MapDb rows have a rebirthMapId whose map file has one."""
        if getattr(self, '_start', None) is None:
            import re
            f = self.file and os.path.join(HERE, '..', '..', self.file)
            m = None
            if f and os.path.exists(f):
                m = re.search(r'<MoDummy\b[^>]*\bid="#start"[^>]*>', open(f, encoding='utf-8').read())
            p = _floats(re.search(r'\bpos="([^"]*)"', m.group(0)).group(1)) if m else []
            self._start = ((tuple(p[:3]), 'map file #start dummy') if len(p) >= 3 else
                           (None, 'map %d: no #start dummy in its map file %s' % (self.map_id, self.file)))
        return self._start

    @staticmethod
    def _nearest_point(pts, mid, x4, y4):
        """spawn point of a captured monster on a multi-spawn map (no instance rule): the nearest point that lists the
        monster (captured appears lie <= 70 units from it; wander blurs it -> LIKELY)."""
        best = None
        for p in pts:
            if mid not in [c['monster_id'] for c in p.get('candidates') or []]:
                continue
            pp = _floats(p.get('pos'))
            d = (pp[0] * 4 - x4) ** 2 + (pp[1] * 4 - y4) ** 2
            if best is None or d < best[0]:
                best = (d, p)
        return best[1] if best else None

    def monster_appears(self):
        return [('PcMonsterAppear', m.appear(), 'world(monster %d L%d HP %s %s)' % (m.monster_id, m.level, m.max_hp, m.source))
                for m in self.monsters.values()]

    def hub_portal(self, kind):
        """the map's portal with portalType == kind ('hubSave' / 'hubLoad'), or None."""
        return next((p for p in self.portals.values() if p.portal_type == kind), None)

    def npc_appears(self):
        return [('PdNpcAppear', n.appear(), 'world(npc %d @%d,%d %s)' % (n.npc_id, n.x4, n.y4, n.source))
                for n in self.npcs.values() if n.inst not in self.npc_hidden]

    def portal_appears(self):
        out = []
        for p in self.portals.values():
            extra = p.unobserved_attrs()
            out.append(('PdPortalAppear', p.appear(), 'world(portal %d -> %s, K map file%s)' % (
                p.index, p.target_raw or '?', '; unobserved attrs %s' % ','.join(extra) if extra else '')))
        return out


    def reactor_appears(self, clock=None):
        out = []
        for r in self.reactors.values():
            extra = r.unobserved_attrs()
            out.append(('PdReactorAppear', r.appear(clock), 'world(reactor %d %d, K map file%s)' % (
                r.index, r.reactor_id, '; unobserved attrs %s' % ','.join(extra) if extra else '')))
        return out


class World:
    """game data -> per-map state.  Maps are created on first use (452 MapDb rows)."""

    def __init__(self, catalog=MAP_CATALOG, monster_slots=None, captured_monsters=None, seed=None, spawn_rule='roll'):
        import random
        # monster count of a map WITHOUT a captured snapshot: 'roll' = T1 server (spawnNumberNPb roll per point:
        # 261 37 / 262 61 vs expectation 36.8 / 62.4), 'one' = T2 server (one monster per point: 261 30 / 262 44)
        self.spawn_rule = spawn_rule
        self.monster_slots = monster_slots or {}      # {map: captured spawned-monster count} (multi-spawn maps)
        self.captured_monsters = captured_monsters or {}   # {map: [(inst, monster, level, x4, y4, rank)]} snapshot rolls
        self.rng = random.Random(seed)
        self._rows = {}
        if os.path.exists(catalog):
            for r in json.load(open(catalog, encoding='utf-8'))['maps']:
                m = r.get('map_id_numeric')
                k = str(r.get('key') or '')
                if m is None and k.startswith('i') and ':L' in k and 'V' in k:      # 'i1:L1V1' -> dungeon map id
                    g, lv = k[1:].split(':L')
                    l, v = lv.split('V')
                    if g.isdigit() and l.isdigit() and v.isdigit():
                        m = dungeon_map_id(int(g), int(l), int(v))
                if m is not None and m not in self._rows:
                    self._rows[m] = r
        self.maps = {}
        self.zone_ticks = {}       # {map: server tick of the zone's creation} -> PdChaMoveZone field2

    def zone_tick(self, map_id):
        """server tick at which this server's zone (map instance) was created: the first time a player is sent into it
        (zones are not torn down while the server runs; the T1 server kept one value per map for a whole run)."""
        return self.zone_ticks.setdefault(int(map_id), server_tick_ms())

    def has_map(self, map_id):
        return int(map_id) in self._rows

    def map_by_key(self, key):
        """numeric map id of a MapDb key ('n1:3' -> 259), or None."""
        if getattr(self, '_by_key', None) is None:
            self._by_key = {r.get('key'): m for m, r in self._rows.items()}
        return self._by_key.get(key)

    def town_rebirth(self, map_id):
        """town revive target of a field map (PuCharRebirth [1]): MapDb rebirthMapId of map_id -> that map's '#start'
        dummy. T1 M-K2: 260 (rebirthMapId n1:3) -> 259 (87.0, 60.0, 0.2421875) [CONFIRMED 1/1].
        -> (map id, (x, y, z), how) or (None, None, reason)."""
        ms = self.map(map_id)
        if ms is None or not ms.rebirth_key:
            return None, None, 'map %s: no MapDb rebirthMapId' % map_id
        dest = self.map_by_key(ms.rebirth_key)
        if dest is None or self.map(dest) is None:
            return None, None, 'map %s: rebirthMapId %s is not a known map' % (map_id, ms.rebirth_key)
        pos, how = self.map(dest).start_pos()
        if pos is None:
            return None, None, how
        return dest, pos, 'MapDb rebirthMapId %s -> %s' % (ms.rebirth_key, how)

    def map(self, map_id):
        m = int(map_id)
        if m not in self.maps:
            if m not in self._rows:
                return None
            self.maps[m] = MapState(m, self._rows[m], self.monster_slots.get(m), self.captured_monsters.get(m), self.rng,
                                    self.spawn_rule)
        return self.maps[m]

    def _obj(self, inst, kind):
        if not inst or (inst >> 28) != 7:
            return None
        for m, ms in self.maps.items():                 # dungeon instances (their band is not a field map id)
            if is_dungeon(m) and inst in getattr(ms, kind):
                return getattr(ms, kind)[inst]
        hi = (inst >> 12) & 0xffff
        ms = self.map(hi) if hi & 0xff else None
        return getattr(ms, kind).get(inst) if ms else None

    def new_dungeon(self, map_id):
        """a fresh instance of a dungeon map (every PuEnterDungeon creates one; T1 re-entry after a clear = new
        monsters / reactors). -> MapState"""
        m = int(map_id)
        if m not in self._rows:
            return None
        self.maps.pop(m, None)
        self.zone_ticks.pop(m, None)
        return self.map(m)

    def dungeon_by_group(self, n):
        """first map (lowest layer / variant) of MapDb group 'iN', or None."""
        ids = sorted(m for m in self._rows if is_dungeon(m) and dungeon_parts(m)[0] == n)
        return ids[0] if ids else None

    def npc(self, inst):
        """NpcState for an instance id of any map (map id is inside the instance)."""
        return self._obj(inst, 'npcs')

    def portal(self, inst):
        """PortalState for an instance id of any map."""
        return self._obj(inst, 'portals')

    def monster(self, inst):
        return self._obj(inst, 'monsters')

    def reactor(self, inst):
        """ReactorState for an instance id of any map."""
        return self._obj(inst, 'reactors')


# ---- heal skills (potions, planet water; analysis/world/features/potion.md) -----------------------------------------
# SkillTable b17 [max level, Skill per level], entry v[-1] = SrHeal [flags, a, b]; flag bits (from 6 forms + texts):
#   0x01 HP flat  0x02 HP percent (a = f32 %)  0x04 HP over time (a total, b per tick)
#   0x08 MP flat  0x10 MP percent              0x20 MP over time
#   9 = HP a + MP b now ('체력 240과 마나 150을 즉시'), 18 = HP a% + MP b% now, 5 = HP a over time b/tick, 40 = MP likewise,
#   6 / 48 = HP / MP a% over time (b meaning UNKNOWN)
def heal_skill(skill_id, level=1):
    st = _attack_tables()[3].get(skill_id)
    b17 = (st or {}).get('b17')
    if not isinstance(b17, list) or len(b17) < 2:
        return None
    entries = [x for x in b17[1:] if isinstance(x, dict)]
    e = entries[max(0, min(len(entries), level or 1) - 1)] if entries else None
    for x in (e or {}).get('v') or []:
        if isinstance(x, dict) and x.get('@') == 'SrHeal' and len(x.get('v', [])) >= 3:
            f, a, b = x['v'][:3]
            return dict(flags=f, a=a, b=b, text=next((y for y in e['v'] if isinstance(y, str)), ''))
    return None


def heal_amounts(h, max_hp, max_mp):
    """-> (instant HP, instant MP, over-time HP total, HP per tick, over-time MP total, MP per tick) for a heal_skill."""
    f, a, b = h['flags'], h['a'], h['b']
    pct = lambda v, mx: int(_f32(v) * (mx or 0) / 100.0)
    hp = mp = hot = hot_t = mot = mot_t = 0
    if f & 0x01 and not f & 0x04:
        hp = a
    if f & 0x02 and not f & 0x04:
        hp = pct(a, max_hp)
    if f & 0x08 and not f & 0x20:
        mp = b if f & 0x07 else a          # 9: HP a + MP b; 8 alone: MP a
    if f & 0x10 and not f & 0x20:
        mp = pct(b if f & 0x07 else a, max_mp)
    if f & 0x04:
        hot = pct(a, max_hp) if f & 0x02 else a
        hot_t = max(1, hot // 5) if f & 0x02 else max(1, b)
    if f & 0x20:
        mot = pct(a, max_mp) if f & 0x10 else a
        mot_t = max(1, mot // 5) if f & 0x10 else max(1, b)
    return hp, mp, hot, hot_t, mot, mot_t


BUFF_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'BuffTable.json')
_buffs = None


def buff_row(buff_id):
    global _buffs
    if _buffs is None:
        _buffs = {r['id']: r for r in json.load(open(BUFF_TABLE, encoding='utf-8'))} if os.path.exists(BUFF_TABLE) else {}
    return _buffs.get(buff_id)


def next_buff(buff_id):
    """-> (next buff id, attach after ms) or (None, 0). BuffTable b18 nextBuffId / b19 nextBuffAttachAfter (CONFIRMED
    field names, dttb-field-names.json). b18 points at the FIRST row of the next group (e.g. 절대 보호 1060280..1060307
    all -> 1060308) and that group has the same b8 level ladder -> the row of the b18 group (same b1) with the current
    buff's b8 level is used, else the b18 row itself (LIKELY - data structure; the client has no code choosing it,
    analysis/reports/t3-static-verification.md 5). b8 empty = level 1. Food: 1112072 -> 1114072 after 15000 ms."""
    row = buff_row(buff_id) or {}
    nxt = row.get('b18')
    if not nxt or not buff_row(nxt):
        return None, 0
    level = row.get('b8') or 1
    group = buff_row(nxt).get('b1') or nxt
    if level != (buff_row(nxt).get('b8') or 1):
        buff_row(0)
        same = [i for i, r in _buffs.items() if (r.get('b1') or i) == group and (r.get('b8') or 1) == level]
        if same:
            nxt = min(same)
    return nxt, int(row.get('b19') or 0)


def skill_srwarp(skill_id, level=1):
    """SrWarp of a warp skill (SkillTable b17 level entry) -> its value list or None. Observed forms:
    [1, 1] = the saved travel point (2110100 / 2110101 '여행 거점으로 이동'), [3, 2, map id] = a fixed map
    (2110102 '붙박이 야영지로 순간 이동' -> 259)."""
    st = _attack_tables()[3].get(skill_id)
    b17 = (st or {}).get('b17')
    if not isinstance(b17, list):
        return None
    entries = [x for x in b17[1:] if isinstance(x, dict)]
    if not entries:
        return None
    e = entries[max(0, min(len(entries), level or 1) - 1)]
    for x in e.get('v') or []:
        if isinstance(x, dict) and x.get('@') == 'SrWarp':
            return list(x.get('v') or [])
    return None


def skill_srbuff(skill_id, level=1):
    """SrBuff buff id of a buff skill at a level (SkillTable b17 entry SrBuff [.., .., .., buff id]) or None."""
    st = _attack_tables()[3].get(skill_id)
    b17 = (st or {}).get('b17')
    if not isinstance(b17, list):
        return None
    entries = [x for x in b17[1:] if isinstance(x, dict)]
    if not entries:
        return None
    e = entries[max(0, min(len(entries), level or 1) - 1)]
    for x in e.get('v') or []:
        if isinstance(x, dict) and x.get('@') == 'SrBuff' and len(x.get('v', [])) >= 4:
            return x['v'][3]
    return None


def buff_tick(buff_id):
    """periodic HP / MP effect of a buff -> dict(stat 'hp'|'mp', per_tick, tick_ms, duration_ms) or None.
    BuffTable b21 = [?, 17 flat, stat (1 HP, 2 MP), f32 value per tick], b13 tick ms, b12 duration ms
    (1111000 food: 31 x 10 ticks of 3 s = '체력 310' CONFIRMED by text; 1040005 poison: -3 every 2 s for 10 s = T1 ticks)."""
    r = buff_row(buff_id)
    b21 = (r or {}).get('b21')
    if not isinstance(b21, list) or len(b21) < 4 or b21[1] != 17 or b21[2] not in (1, 2) or not r.get('b13'):
        return None
    return dict(stat='hp' if b21[2] == 1 else 'mp', per_tick=int(round(_f32(b21[3]))), tick_ms=r['b13'], duration_ms=r.get('b12') or 0)


# ---- event regions (analysis/world/features/region-debuff.md) -------------------------------------------------------
# The client tests its position against the map file's <MoRegion pos regionId radius> circles itself and reports the
# set it is inside with PuChaEsNotify (T1 72/72, T3 11/11: n = 1 + id on enter, n = 0 on leave). The server side
# (CONFIRMED by data, T3 6020901 -> 1022003 ON 1/1): RegionTable b4 = EventSpaceTable id, EventSpaceTable b3 = the
# enter script, b4 = the leave script, each [1, n, action x n] (leading 1 UNKNOWN). Damage areas = PiBuffAttach on
# enter + PiBuffDetach on leave of one BuffTable debuff (515 해저 화산 부근 -> 1022003 좀 뜨거운 물, -30 HP every 2 s,
# no b12 duration = while inside).
REGION_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'RegionTable.json')
EVENT_SPACE_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'EventSpaceTable.json')
_regions = _spaces = None


def region_row(region_id):
    global _regions
    if _regions is None:
        _regions = {r['id']: r for r in json.load(open(REGION_TABLE, encoding='utf-8'))} if os.path.exists(REGION_TABLE) else {}
    return _regions.get(region_id)


def event_space_row(space_id):
    global _spaces
    if _spaces is None:
        _spaces = {r['id']: r for r in json.load(open(EVENT_SPACE_TABLE, encoding='utf-8'))} if os.path.exists(EVENT_SPACE_TABLE) else {}
    return _spaces.get(space_id)


def region_scripts(region_id):
    """-> dict(space, enter [actions], leave [actions]) of a region's event space, or None (no b4 / no row).
    action = {'@': 'PiBuffAttach', 'v': [...]} as stored in EventSpaceTable."""
    sp = (region_row(region_id) or {}).get('b4')
    return space_scripts(sp) if sp else None


def space_scripts(sp):
    """-> dict(space, name, enter, leave) of an EventSpaceTable row (regions via RegionTable b4, reactor states via their
    b7 state field v80), or None."""
    row = event_space_row(sp) if sp else None
    if not row:
        return None
    acts = lambda s: [a for a in (s[2:] if isinstance(s, list) else []) if isinstance(a, dict)]
    return dict(space=sp, name=row.get('b0'), enter=acts(row.get('b3')), leave=acts(row.get('b4')))


def map_regions(ms):
    """MapState -> [dict(region, pos (x, y, z), radius)] from the K map file <MoRegion pos regionId radius> (the circles
    the client tests itself; GameConsole display / test only - the server never decides region entry)."""
    import re
    if getattr(ms, '_regions', None) is not None:
        return ms._regions
    out = []
    f = ms.file and os.path.join(HERE, '..', '..', ms.file)
    if f and os.path.exists(f):
        for m in re.finditer(r'<MoRegion ([^>]*?)/?>', open(f, encoding='utf-8').read()):
            a = dict(re.findall(r'(\w+)="([^"]*)"', m.group(1)))
            p = _floats(a.get('pos'))
            if a.get('regionId', '').isdigit() and len(p) >= 3:
                out.append(dict(region=int(a['regionId']), pos=tuple(p[:3]), radius=float(a.get('radius') or 0)))
    ms._regions = out
    return out


def region_info(region_id):
    """display summary of a region: name, EventSpace, enter / leave actions, buffs it attaches (+ tick)."""
    row = region_row(region_id) or {}
    sc = region_scripts(region_id) or {}
    buffs = []
    for a in sc.get('enter', []):
        if a.get('@') == 'PiBuffAttach' and len(a.get('v') or []) > 4:
            b = a['v'][4]
            br = buff_row(b) or {}
            buffs.append(dict(buff=b, name=br.get('b4'), text=br.get('b5'), tick=buff_tick(b)))
    return dict(region=region_id, name=row.get('b1'), space=sc.get('space'),
                space_name=(event_space_row(sc['space']) or {}).get('b0') if sc.get('space') else None,
                enter=[a.get('@') for a in sc.get('enter', [])], leave=[a.get('@') for a in sc.get('leave', [])], buffs=buffs)


# ---- breakables (barrels / boxes; analysis/world/features/breakable.md) ------------------------------------------------
# instance = the slots right after the map's reactors, in map file order (T1 513: last reactor 0x70201036, breakables
# 0x70201037..; 100 captured appears). PdBreakableAppear 68 B (T1 100/100):
#   [u32 inst][u32 BreakableTable id][15 B mask 03..04][u8 0][u8 1][u8 5][u8 1][u8 1][u16 x4][u16 y4][f32 x, y, z]
#   [f32 x4 rotation 1,0,0,0][f32 scale 1]
BREAKABLE_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'BreakableTable.json')
_brk = None


def breakable_row(bid):
    global _brk
    if _brk is None:
        _brk = {r['id']: r for r in json.load(open(BREAKABLE_TABLE, encoding='utf-8'))} if os.path.exists(BREAKABLE_TABLE) else {}
    return _brk.get(bid)


def breakable_outcomes(bid):
    """BreakableTable b9 = [n, (flags, pb /1,048,576, [flags & 1: 1, n actions, actions..])..] -> [(pb, [actions])]."""
    v = (breakable_row(bid) or {}).get('b9') or []
    out, p = [], 1
    try:
        for _ in range(v[0]):
            f, pb = v[p], v[p + 1]; p += 2
            acts = []
            if f & 1:
                n = v[p + 1]; p += 2
                acts = v[p:p + n]; p += n
            out.append((pb, acts))
    except (IndexError, TypeError):
        pass
    return out


class BreakableState:
    __slots__ = ('inst', 'index', 'breakable_id', 'pos', 'regen_ms', 'orient', 'scale')

    def __init__(self, inst, index, bid, pos, regen_ms, orient=None, scale=1.0):
        self.inst, self.index, self.breakable_id, self.pos, self.regen_ms = inst, index, bid, pos, regen_ms
        self.orient, self.scale = orient, scale

    def appear(self):
        # flag byte (T1 513 100/100): 0x01 = regenerating barrel (regenTime), 0x10 = fixed (no regenTime), | 0x02 = orient
        x, y, z = self.pos[:3]
        fl = (0x01 if self.regen_ms else 0x10) | (0x02 if self.orient else 0)
        return msg('PdBreakableAppear', u32(self.inst), u32(self.breakable_id), bytes.fromhex('030000000000000000000400000000'),
                   u8(0), u8(1), u8(5), u8(1), u8(fl), u16(int(round(x * 4))), u16(int(round(y * 4))), struct.pack('<3f', x, y, z),
                   struct.pack('<4f', *(self.orient or (1.0, 0.0, 0.0, 0.0))), struct.pack('<f', self.scale))


def map_breakables(ms):
    """MapState -> {inst: BreakableState} from the K map file MoBreakable list (first BreakableSpawn candidate)."""
    import re
    if getattr(ms, '_breakables', None) is not None:
        return ms._breakables
    out = {}
    f = ms.file and os.path.join(HERE, '..', '..', ms.file)
    if f and os.path.exists(f):
        s = open(f, encoding='utf-8').read()
        base = max([r.index for r in ms.reactors.values()] + [-1])
        first = (max(ms.reactors) + 1) if ms.reactors else None
        if first is None:
            first = obj_inst(ms.map_id, len(ms.npcs) + ms.monster_slots + len(ms.portals))
        for k, m in enumerate(re.finditer(r'<MoBreakable ([^>]*)>(.*?)</MoBreakable>', s, re.S)):
            a = dict(re.findall(r'(\w+)="([^"]*)"', m.group(1)))
            bid = re.search(r'breakableId="(\d+)"', m.group(2))
            p = _floats(a.get('pos'))
            if bid and len(p) >= 3:
                ori = _floats(a.get('orient'))
                st = BreakableState(first + k, k, int(bid.group(1)), p, int(a['regenTime']) if a.get('regenTime', '').isdigit() else None,
                                    tuple(ori) if len(ori) == 4 else None, float(a['scale']) if a.get('scale') else 1.0)
                out[st.inst] = st
    ms._breakables = out
    return out


def reactor_name(rid):
    """ReactorTable b0 (name)"""
    return (reactor_table().get(rid) or {}).get('b0')


def skill_mp_cost(skill_id, level=1):
    """MP cost of a skill level: SkillTable b17 [max level, Skill..] entry 'Skill' v = [flags, ..]; flags & 0x100 with
    no bits 0x02..0x80 -> after the optional description (flags & 1) [u32 cost type][u32 amount], type 4 = MP
    (4792 entries; 5 / 8 / 132 = other resources, not charged). T1: 2150004 L1 1, 2150003 L1..3 1 / 2 / 3."""
    st = _attack_tables()[3].get(skill_id)
    b17 = (st or {}).get('b17')
    if not isinstance(b17, list) or len(b17) < 2:
        return 0
    entries = [x for x in b17[1:] if isinstance(x, dict) and x.get('@') == 'Skill']
    if not entries:
        return 0
    v = entries[max(0, min(len(entries), level or 1) - 1)].get('v') or []
    f = v[0] if v and isinstance(v[0], int) else 0
    if f & 0x40 and not f & 0xBE and len(v) > 3 and v[2] == 4 and isinstance(v[3], int):
        return v[3]                       # [flags 0x200140][cooldown][4 MP][amount] (미끄러지기 L1 11 MP) LIKELY
    if not f & 0x100 or f & 0xFE:
        return 0
    p = 2 if f & 1 else 1
    if len(v) > p + 1 and v[p] == 4 and isinstance(v[p + 1], int):
        return v[p + 1]
    return 0


# ---- rogue bubble (FP) - analysis/reports/t3-static-verification.md 6 ----------------------------------------------
# client: StatArchive bit 3 (mask byte0 0x08, u16) -> unit +0x38 (K 0x574267); HUD bubbles = FP / 100 (K 0x91845d),
# 8 bubble images in MainBar fpPanel -> max 800 (LIKELY). The client never raises FP itself (LIKELY).
FP_PER_BUBBLE, FP_MAX = 100, 800
COST_FP = 16


def _skill_level_blocks(skill_id, level=1):
    """[level entry 'Skill' v, base b16 'Skill' v] of a skill (level entry first; either may be missing)."""
    st = _attack_tables()[3].get(skill_id) or {}
    out = []
    b17 = st.get('b17')
    if isinstance(b17, list):
        ents = [x for x in b17[1:] if isinstance(x, dict) and x.get('@') == 'Skill']
        if ents:
            out.append(ents[max(0, min(len(ents), level or 1) - 1)].get('v') or [])
    b16 = st.get('b16')
    if isinstance(b16, dict) and b16.get('@') == 'Skill':
        out.append(b16.get('v') or [])
    return out


def skill_fp_cost(skill_id, level=1):
    """bubble cost: 'Skill' cost pair [type][amount] with type 16 (18 rows, all rogue 2040xxx, amount 100 = one bubble;
    the client marks quick slots with template +0x64 >= 100 as 'Bubble', K 0x919d9e). Pair position = after one value
    per flag bit 0..7 (flags & 0x100 = cost present) - the same layout skill_mp_cost reads (LIKELY)."""
    for v in _skill_level_blocks(skill_id, level):
        f = v[0] if v and isinstance(v[0], int) else 0
        if not f & 0x100:
            continue
        p = 1 + bin(f & 0xff).count('1')
        if len(v) > p + 1 and v[p] == COST_FP and isinstance(v[p + 1], int):
            return v[p + 1]
    return 0


def _sr_fields_wide(sr):
    """SrDamage v = [mask hex (3 bytes = fields 0..23), values..] -> {field: raw value}. _sr_fields reads byte 0 only."""
    v = sr.get('v') or []
    if not v or not isinstance(v[0], str):
        return {}
    bits = [8 * k + i for k in range(len(v[0]) // 2) for i in range(8) if int(v[0][2 * k:2 * k + 2], 16) >> i & 1]
    return dict(zip(bits, v[1:]))


def skill_fp_gain(skill_id, level=1):
    """-> (main weapon gain, sub weapon gain) in FP (= tooltip '버블획득: 주무기 {dmgFpGain}% / 보조 무기
    {dmgFpGainSub}%', % of one 100-FP bubble). SrDamage field 14 = u64 (low 32 main, high 32 sub): present in 30 skills,
    27 of them carry that tooltip and every tooltip skill has it (LIKELY; field order <-> name not read from the reader).
    Level entry over the base record."""
    st = _attack_tables()[3].get(skill_id) or {}
    raw = None
    for blk in (st.get('b16'), ) + tuple(_skill_level_blocks(skill_id, level)[:1]):
        vals = blk.get('v') if isinstance(blk, dict) else blk
        for x in vals or []:
            if isinstance(x, dict) and x.get('@') == 'SrDamage':
                f = _sr_fields_wide(x)
                if isinstance(f.get(14), int):
                    raw = f[14]
    if raw is None:
        return 0, 0
    return raw & 0xffffffff, raw >> 32


# ---- player area skills (hammer throw 2160003, spin 2160007 ...) - analysis/world/features/area-skills.md ----------
# T1-1 (T1-20260929-030325 t 264.9): PuCharUseSkill_AreaEvent -> cooldown, PdSkillCast, PdAreaEventCreate/Move, then the
# SERVER judged the hit and sent the record (+32 ms, 51 B, messages.pd_stat_archive_area_hit) - unlike Dd skills,
# whose damage the client computes. Damage rule of the server UNKNOWN -> localhost: the client formula structure
# (damage-formula.md) calibrated with the client's own Dd hits (Conn._dd_calib).

def _sr_fields(sr):
    """SrDamage v = [mask hex, values..]: bit i of the mask (byte 0, LSB first) = field i present.
    field 0 = dmgDamage (x weapon attack), 3 = dmgAttrBonusBase (74), 4 = dmgAttrBonusRatio, 5 = ? (CONFIRMED by the
    tooltips '무기 공격력 {dmgDamage}%+{dmgAttrBonusBase}의 {dmgAttrBonusRatio}%' and the masks 09/08/38/11/19)."""
    v = sr.get('v') or []
    if not v or not isinstance(v[0], str):
        return {}
    mask, out, k = int(v[0][:2], 16), {}, 1
    for i in range(8):
        if mask >> i & 1 and k < len(v):
            x = v[k]
            out[i] = x if i == 3 else _f32(x) if isinstance(x, int) else x
            k += 1
    return out


def skill_damage_coef(skill_id, level=1):
    """-> dict(d = dmgDamage, base = dmgAttrBonusBase, r = dmgAttrBonusRatio) of a skill level (level entry over the
    base record), or None."""
    st = _attack_tables()[3].get(skill_id) or {}
    b16, b17 = st.get('b16'), st.get('b17')
    f = {}
    for x in ((b16 or {}).get('v') or []) if isinstance(b16, dict) else []:
        if isinstance(x, dict) and x.get('@') == 'SrDamage':
            f.update(_sr_fields(x))
    if isinstance(b17, list):
        ents = [x for x in b17[1:] if isinstance(x, dict) and x.get('@') == 'Skill']
        if ents:
            e = ents[max(0, min(len(ents), level or 1) - 1)]
            for x in e.get('v') or []:
                if isinstance(x, dict) and x.get('@') == 'SrDamage':
                    f.update(_sr_fields(x))
    if not f:
        return None
    return dict(d=float(f.get(0, 1.0)), base=float(f.get(3, 0) or 0), r=float(f.get(4, 0.0)))


def skill_area(skill_id):
    """SrAreaEvent of a player skill -> dict(interval_ms, ticks, radius, range) in WORLD units, or None.
    2160003 [1,1,939,1024,128,1,3,8.0,6,2.2,1,9.0]: '전방 9m' = 9.0 range, 2.2 hit radius, 8.0 flight speed (SUSPECTED)
    2160007 [1,1,299,128,128,1,5,6,3.0,1]: 3.0 radius around the caster, 5 hits every 299 ms (SUSPECTED)
    Field meanings are read from these two records only (no reader decoded) -> LIKELY / SUSPECTED."""
    st = _attack_tables()[3].get(skill_id) or {}
    b16 = st.get('b16')
    v = None
    for x in ((b16 or {}).get('v') or []) if isinstance(b16, dict) else []:
        if isinstance(x, dict) and x.get('@') == 'SrAreaEvent':
            v = x.get('v')
    if not v or len(v) < 8:
        return None
    fl = [_f32(x) for x in v[7:] if isinstance(x, int) and x > 0x3f000000]
    rng = max([f for f in fl if f >= 5.0 and f != 8.0] or [0.0])
    rad = max([f for f in fl if 0.5 <= f < 5.0] or [2.0])
    ticks = v[6] if isinstance(v[6], int) and 1 <= v[6] <= 10 else 1
    if rng:                                   # projectile: one pass along the flight line
        ticks = 1
    return dict(interval_ms=int(v[2]) if isinstance(v[2], int) else 300, ticks=ticks, radius=rad, range=rng)


def skill_max_targets(skill_id, default=5):
    """'대상: {stMaxCount}명': base Skill record ... 25|27, N ... (2160003 [.., 1.0, 25, 4, ..] -> 4, 2160007
    [.., 4, 27, 3, ..] -> 3) SUSPECTED."""
    st = _attack_tables()[3].get(skill_id) or {}
    v = (st.get('b16') or {}).get('v') if isinstance(st.get('b16'), dict) else None
    for i in range(4, len(v or []) - 1):
        if v[i] in (25, 27) and isinstance(v[i + 1], int) and 1 <= v[i + 1] <= 20:
            return v[i + 1]
    return default


def weapon_attack_estimate(plevel):
    """ItemStatCalcDb dps for an item of the player's level: LevelMulti 3.2 (<66) / 3.9 x level + 28.8 (LIKELY: the
    equipped weapon's own level / grade not used)."""
    return (3.2 if plevel < 66 else 3.9) * plevel + 28.8


def player_skill_base(skill_id, level, plevel, pmd):
    """the client formula's pre-defence damage, without the weapon-speed factor (calibrated away):
    (weapon attack + base x r) x physMeleeDamage x 0.01 x d."""
    c = skill_damage_coef(skill_id, level)
    if not c:
        return None
    return (weapon_attack_estimate(plevel) + c['base'] * c['r']) * (pmd or 100) * 0.01 * c['d']


def defence_factor(plevel, mlevel, mdef, absorb=0.0):
    """1 - reduction (client 0xa030f0): 0.25 x def / (27 x attacker L + 150) + absorb + 0.05 x (defender L - attacker L),
    [-0.1, 1.0]."""
    red = 0.25 * (mdef or 0) / (27 * plevel + 150) + (absorb or 0.0) + 0.05 * (mlevel - plevel)
    return 1 - min(max(red, REDUCE_FLOOR), 1.0)


def monster_defense(mlevel):
    """(physDefense, physMeleeAbsorbBonus) of CombatStatPresetDb DefaultPreset[level] (L22: 0, 0.25)."""
    rows = _preset_rows()
    r = rows[max(1, min(mlevel or 1, len(rows))) - 1]
    try:
        return float(r.get('physDefense') or 0), float(r.get('physMeleeAbsorbBonus') or 0)
    except ValueError:
        return 0.0, 0.0


def skill_level_cooldown_ms(skill_id, level=1):
    """cooldown from the skill LEVEL entry when it carries one: b17 'Skill' v = [flags 0x200040, cooldown ms, 4 (MP),
    MP, Sr..] (미끄러지기 2160010 L1..3 6000 / 5000 / 4000 = the tooltip '재사용 대기시간 감소'), else the base-record rule
    (skill_cooldown_ms). LIKELY."""
    st = _attack_tables()[3].get(skill_id) or {}
    b17 = st.get('b17')
    if isinstance(b17, list):
        ents = [x for x in b17[1:] if isinstance(x, dict) and x.get('@') == 'Skill']
        if ents:
            v = ents[max(0, min(len(ents), level or 1) - 1)].get('v') or []
            if len(v) > 3 and isinstance(v[0], int) and v[0] & 0x40 and isinstance(v[1], int) and 100 <= v[1] <= 600000 and v[2] == 4:
                return v[1]
    return skill_cooldown_ms(skill_id)
