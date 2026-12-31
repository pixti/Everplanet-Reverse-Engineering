"""Server -> client messages for the login phase, built to the layouts confirmed from
T1 GameClient.exe readers + T1/T2 captures (analysis/reports/net-message-schema.md §3, §4).
selftest.py feeds every message to the original client readObject (Unicorn) and requires
exact consumption with the right class.
"""
import struct, time
from wire import msg, u8, u16, u32, i32, u64, wstr, class_hash, server_tick_ms

# PrLogin as produced by the client's own serializer for a default object
# (tools/dttb_emu.py serialize_default). result (+0xc) = 0. We only replace the wstr at
# wire offset 22 (object +0x20).
PRLOGIN_DEFAULT = bytes.fromhex(
    'a7e4ef560000000000000000000000000000000000000000000000000000000000000000000000'
    '00000000000064000000500000000c000000000000000000000000000000000000000000000000'
    '00000000000000500000000000000000000000010000000000000000a04e02000000000000000000'
    '000000000000000000000000000000')
PRLOGIN_WSTR_AT = 22

def pc_first_message(country=209):
    """[+c u32, +10 u16, +12 u8 country, +14 u16 patchVer, +18 wstr patchInfo,
        +1c u32 keyA, +20 u32 keyB, +24 u8[32]]  keyA == keyB -> K = 0 (plaintext)."""
    return msg('PcFirstMessage', u32(0), u16(0), u8(country), u16(0), wstr(''),
               u32(0), u32(0), b'\0' * 32)

def pr_sync_tick(client_tick=0, server_tick=None):
    """PrSyncTick u64 = [u32 low = the client tick of the PqSyncTick being answered, echoed]
                        [u32 high = server tick ms (wire.server_tick_ms)]
    capture T1-20260928-204328: Pq ..aaa0ec0b -> Pr aaa0ec0b e45c0162. Client (T1 0x6582e3): rtt/2 = (now - low) / 2,
    clock offset = now - high - rtt/2 (min-rtt sample -> [g+0xf8])."""
    return msg('PrSyncTick', u32(client_tick), u32(server_tick_ms() if server_tick is None else server_tick))

def pq_sync_client_tick(body):
    """PqSyncTick [u32 hash][u32 client tick]"""
    return struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else 0

def pr_sync_date_time(value=1):
    return msg('PrSyncDateTime', u32(value))

def pr_login(name='localtest', f28=None):
    b = PRLOGIN_DEFAULT
    assert b[PRLOGIN_WSTR_AT:PRLOGIN_WSTR_AT + 4] == b'\0\0\0\0'
    out = bytearray(b[:PRLOGIN_WSTR_AT] + wstr(name) + b[PRLOGIN_WSTR_AT + 4:])
    if f28 is not None:
        # object +0x28 u8 (after +0x20 wstr, +0x24 u8, +0x26 u16). The T1 PrLogin handler maps it
        # through table 0xe7b180 into session+0x20 = PIN2 flag (analysis/reports/pin2-gate.md).
        # Experiment only: T2 real-server capture value 186 -> flag 0.
        out[prlogin_f28_offset(name)] = f28 & 0xff
    return bytes(out)

def prlogin_f28_offset(name='localtest'):
    return PRLOGIN_WSTR_AT + 4 + 2 * len(name) + 1 + 2

def pr_world_list(world_id=1, name='LocalTest'):
    # cnt, {u16 id, wstr name, u16, u8, u8}  (T1 capture: [1, 1, "EverPlanet", 1, 4, 0])
    return msg('PrWorldList', u32(1), u16(world_id), wstr(name), u16(1), u8(4), u8(0))

def pr_world_select(ip='127.0.0.1', port=13393, world_id=1, result=0):
    # +c i32 result, +10 u64 {ip[4] network order, port u16 LE, u16 worldId}, u8
    addr = bytes(int(x) for x in ip.split('.')) + u16(port) + u16(world_id)
    return msg('PrWorldSelect', i32(result), addr, u8(0))


# ---- T1 real-server forms (analysis/reports/t1-server-state-machine.md §3) -----------------
# Additive only; the functions above (T2-form PrWorldSelect etc.) are unchanged.

def addr_u64(ip, port, tail=0):
    """u64 server address as the T1 real server sends it: ip[4] (network order) + port u16 LE +
    u16 tail (T1-1: 0).  CONFIRMED: T1-1 PrWorldSelect / PdChaMoveServer decode to the login IP:3392."""
    return bytes(int(x) for x in ip.split('.')) + u16(port) + u16(tail)

def token_block(token):
    """[u8 1][u32 32][32 raw bytes] — as in T1-1 PrWorldSelect / PdChaMoveServer (the client echoes
    the 32 bytes in PqWorldMoveIn / PuChaEnterServer, CONFIRMED)."""
    assert len(token) == 32
    return u8(1) + u32(32) + token

def pr_world_select_t1(ip, port, token, result=0):
    """53 B: [i32 result][u64 addr][token block]."""
    return msg('PrWorldSelect', i32(result), addr_u64(ip, port), token_block(token))

def pd_cha_move_server(ip, port, token):
    """49 B: [u64 addr][token block]  (T1-1: sent right after PrChaSelect)."""
    return msg('PdChaMoveServer', addr_u64(ip, port), token_block(token))


# ---- chat (analysis/reports/t1-2-portal-chat.md §4, t1-3-chat-commands.md) ---------------------
# T1 real server, 6/6 observed (T1-2 x5, T1-3 x1):
#   C PuChaSay  071fd014 [u32 0][wstr ""][wstr text]
#   S PdChaSay  4e45f983 [u32 speaker character id][u32 0][wstr character name][u32 0][wstr same text]
# The two u32 0 fields and the empty wstr are what every capture contained (meaning UNKNOWN).

def parse_pu_cha_say(body):
    """-> (f0 u32, f1 str, text str) from a PuChaSay body (hash included)."""
    import wire as _w
    r = _w.Reader(body[4:])
    return r.u32(), r.wstr(), r.wstr()

def pd_cha_say(speaker_id, name, text, f1=0, f3=0):
    return msg('PdChaSay', u32(speaker_id), u32(f1), wstr(name), u32(f3), wstr(text))


# ---- NPC dialog (T1 real server, analysis/reports/t1-npc-dialog.md) -------------------------------
# S PdNpcInteractAction 16 B: static layout +c:b12 = [u32 dialog NPC instance][u32 player id][4 raw bytes]
# where the 4 raw bytes are the client's PuNpcInteractAction payload bytes 4..7 (T1: code u8 + 3 zero bytes).
# T1-1/T1-2: every PuNpcInteractAction sent while a dialog NPC is active was echoed in order (71/71, 41/41).

def pd_npc_interact_action(npc_inst, player_id, action_code4):
    assert len(action_code4) == 4
    return msg('PdNpcInteractAction', u32(npc_inst), u32(player_id), action_code4)


# ---- combat (T1 real server; analysis/localhost-a0 + extract_t1_monster_hp.py) --------------------------------------
# C PuCharUseSkill_Dd: [u32 hash][u64 skill][u32 tick][i32 -1][u8][u8][u16][u16][12 B][u8 archive count][3 B]
#     then per target an archive: [15 B mask][u8 0][u32 target][u32][u32][u8][vint HP delta] ...  (last byte of the
#     request is not part of the last archive)
# S PdStatArchive (target): [15 B mask | byte0 |= 0x02][u8 0][u32 target][vint new HP][rest of the request archive]
#     new HP = max(0, previous HP + delta); previous HP starts at the captured PcMonsterAppear field [8].
#     Checked against every captured hit (T1-1, T1-2, T1-4): 18 byte-exact, 12 differing only in one byte (archive
#     field [10], which the server changed in 12/32 cases - meaning UNKNOWN, echoed here), 1 two-target request (both
#     answers byte-exact), 1 capture where the server answered a hit late with the previous hit's damage.
# S PdIntelChangeState [u32 target][u32 8][12 zero bytes] = death, 33/33 kills identical.
# S PcZoRemove [u32 target][u32 0] 1.5-2.8 s after the death (33/33).

def read_vint(b, p):
    """ReadVarInt 0xadcae0 (tools/dttb_emu.py _vint) -> (value, next position)."""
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


def vint(v):
    neg = v < 0
    w = -1 - v if neg else v
    s = 0x20 if neg else 0
    if w < 32:
        return bytes([w | s])
    if w < 32 << 8:
        return bytes([0x40 | s | (w & 31), w >> 5])
    if w < 32 << 16:
        return bytes([0x80 | s | (w & 31)]) + struct.pack('<H', w >> 5)
    return b'\xc0' + struct.pack('<i', v)


def dd_archives(req):
    """per-target archives of a PuCharUseSkill_Dd request (see above); [] for a swing without target."""
    if len(req) < 43 or req[38] == 0:
        return []
    n, p, starts = req[38], 42, []
    while len(starts) < n and p + 30 <= len(req):
        starts.append(p)
        q = req.find(req[p + 1:p + 15], p + 20)             # next archive's mask (its byte 0 may differ)
        if q < 0:
            break
        p = q - 1
    return [req[s:(starts[k + 1] if k + 1 < len(starts) else len(req) - 1)] for k, s in enumerate(starts)]


def dd_target(arc):
    return struct.unpack_from('<I', arc, 16)[0]


def dd_delta(arc):
    return read_vint(arc, 29)[0]


def pd_stat_archive_hit(arc, hp):
    m = bytearray(arc[:15]); m[0] |= 0x02
    return u32(class_hash('PdStatArchive')) + bytes(m) + arc[15:20] + vint(hp) + arc[20:]


def pd_intel_change_state_dead(inst):
    return msg('PdIntelChangeState', u32(inst), u32(8), b'\0' * 12)


def pc_zo_remove(inst):
    return msg('PcZoRemove', u32(inst), u32(0))


# PdItemOwnershipChange [u32 ground item inst][u32 owner][u8 owner kind][u8] (T1 13/13: owner 0 kind 0 = anyone may
# pick it up, ~111-156 s after the drop; client owner check T1 0x6a2830: kind 1/3 = character id, 2 = party, 0 = anyone)
def pd_item_ownership_change(inst, owner=0, kind=0):
    return msg('PdItemOwnershipChange', u32(inst), u32(owner), u8(kind), u8(0))


# EXP on kill: the T1-1 real server sent PdChangeLevel right after each death, carrying the player's new
# TOTAL exp as a u32 at raw offset 20 (+ HP 384 at 16, +0xac stat at 24). We replay a captured exp-form
# packet and patch only the total (analysis/reports/monster-move-analysis.md decode). Nothing else recomputed.
PD_CHANGELEVEL_EXP_TEMPLATE = bytes.fromhex(
    'e0958b2700000000000000000000804080010000fd020000b9df3c004005000000005002')  # 36 B, total-exp @20 = 765

def pd_change_level_exp(total_exp):
    b = bytearray(PD_CHANGELEVEL_EXP_TEMPLATE)
    struct.pack_into('<I', b, 20, int(total_exp) & 0xffffffff)
    return bytes(b)


# ---- progression / items (T1 captures; tools/local_server/progression.py, inventory.py) ----------------------------
# PdChangeLevel (kill / level-up), field order = mask bit order (CONFIRMED against all 36 B captures and the level-up
# blocks of PrQuestReport 244941 / 314917 / 386764):
#   [15 B mask][u8 0] [u8 level      if mask[0]  & 0x01]
#                     [u32 exp in level  (mask[10] & 0x80)]
#                     [u32 0][u32 skill points  if mask[11] & 0x01]   (L3: 2, L4: 1 after 2 learns, L6: 2)
#                     [u32 vitality      (mask[11] & 0x40)]
#                     [vint granted EXP  (mask[12] & 0x80)] [u32 0][vint base EXP  (mask[13] & 0x01)]
PD_CHANGELEVEL_MASK = bytes.fromhex('000000000000000000008040800100')

def pd_change_level(exp, vitality, gained, base, level=None, skill_points=None):
    m = bytearray(PD_CHANGELEVEL_MASK)
    out = b''
    if level is not None:
        m[0] |= 0x01
        out += u8(level)
    out += u32(exp)
    if level is not None:
        m[11] |= 0x01
        out += u32(0) + u32(skill_points or 0)
    out += u32(vitality) + vint(gained) + u32(0) + vint(base)
    return u32(class_hash('PdChangeLevel')) + bytes(m) + b'\0' + out


# PdItemSpawn (39 B, 55 captured): [u32 inst][u32 item][u32 0][u8 0][u32 money][u32 owner][u8 1][u8 0]
#   [u16 x][u16 y][u16 x][u16 y][u32 t]  (item drops: item != 0, money 0; money drops: item 0; t UNKNOWN, 293 most common)
def pd_item_spawn(inst, item, money, owner, x, y, t=293):
    return msg('PdItemSpawn', u32(inst), u32(item), u32(0), u8(0), u32(money), u32(owner), u8(1), u8(0),
               u16(x), u16(y), u16(x), u16(y), u32(t))


# inventory change entries (inside PdStatArchive / Pr* answers, mask[12] & 0x04): [u32 count] + entries
#   01 vint(delta)                      money change (pickup +7, buy -200, sell +50)
#   03 u16 slot, u8 flags, u32 item [, vint count if flags & 2]     slot content (flags 1 = count 1, 3 = with count)
#   05 u16 slot, vint n                 remove n from slot (sell, use)
def inv_money(delta):
    return b'\x01' + vint(delta)

def inv_set(slot, item, count):
    return b'\x03' + u16(slot) + (u8(1) + u32(item) if count == 1 else u8(3) + u32(item) + vint(count))

def inv_remove(slot, n):
    return b'\x05' + u16(slot) + vint(n)

INV_MASK_PD = bytes.fromhex('000000000000000000000200040000')   # PdStatArchive: entity (+ player id) + inventory
INV_MASK_PR = bytes.fromhex('000000000000000000000000040000')   # inside Pr* answers: inventory only

def inv_block(entries, player=None):
    head = (INV_MASK_PD + b'\0' + u32(player)) if player is not None else (INV_MASK_PR + b'\0')
    return head + u32(len(entries)) + b''.join(entries)

def pd_stat_archive_inv(player, entries):
    return u32(class_hash('PdStatArchive')) + inv_block(entries, player)


# PrItemGet (13 captured): [u32 0][u32 0][u32 player][u32 player] + item: [u8 1][u32 item][u32 0][u8 0] | money: [u8 0][u32 amount][u8 0]
def pr_item_get(player, item=0, money=0):
    tail = (u8(1) + u32(item) + u32(0) + u8(0)) if item else (u8(0) + u32(money) + u8(0))
    return msg('PrItemGet', u32(0), u32(0), u32(player), u32(player), tail)

# PdItemGet (reactor give, T2 x6): [u32 0 x4][u8 1][u32 item][u32 0][u8 0]
def pd_item_get(item):
    return msg('PdItemGet', u32(0), u32(0), u32(0), u32(0), u8(1), u32(item), u32(0), u8(0))


# PdQuestUpdateMission (24 B): [u32 quest][u32 mission index][u32 1][u32 previous][u32 new]  (T1 kill + item missions)
def pd_quest_update_mission(quest, mission, prev, new):
    return msg('PdQuestUpdateMission', u32(quest), u32(mission), u32(1), u32(prev), u32(new))


# shop (T1-1 / T1-4 captures):
#   PqShopBuy [u32 npc][u32 item][u32 0][u32 count][u32 total price] -> PrShopBuy [u32 0][u8 3][u32 item][vint count] + inv
#   PqShopSell [u32 slot][u32 count] -> PrShopSell [u32 0] + inv + rebuy list [u8 1][8 B 0][u8 3][u32 item][vint count]
#   PqShopRebuy [u32 index] -> PrShopRebuy [u32 0][u8 3][u32 item][vint count] + inv + [5 B 0]
def pr_shop_buy(item, count, entries):
    return msg('PrShopBuy', u32(0), u8(3), u32(item), vint(count), inv_block(entries))

def pr_shop_sell(entries, item, count, price=0):
    # rebuy element (T1 handler 0xab1750 -> list add 0xa252b0, max 12, oldest dropped): [u8 1][u32 0][u32 price][item].
    # T1 captures price 0; T3 (K client) = the sell money (15 / 20 / 40) - the K rebuy tab showed nothing with 0
    return msg('PrShopSell', u32(0), inv_block(entries), u8(1), u32(0), u32(price), u8(3), u32(item), vint(count))

def pr_shop_rebuy(item, count, entries):
    return msg('PrShopRebuy', u32(0), u8(3), u32(item), vint(count), inv_block(entries), b'\0' * 5)


# reactor (T2 x6: PuCharActivity_InteractWithReactor, ~3 s cast, PqReactorTrigger [u32 inst][u64 0]):
#   PrReactorTrigger [u8 0][u32 player][u32 inst][23 B 0], PdReactorRemovedNotify [u32 inst]
def pr_reactor_trigger(player, inst):
    return msg('PrReactorTrigger', u8(0), u32(player), u32(inst), b'\0' * 23)

def pd_reactor_removed(inst):
    return msg('PdReactorRemovedNotify', u32(inst))


def parse_inv_entries(b):
    """(kind, slot, item, count) of an inventory-only block (mask INV_MASK_PR) inside a Pr* answer:
    kind 3 = slot content (flags 1 item, 2 count, 8 serial u32; others raise), kind 5 = remove count from slot,
    kind 1 = money (slot None, count = delta)."""
    p = b.find(INV_MASK_PR)
    if p < 0:
        return []
    p += 16
    n = struct.unpack_from('<I', b, p)[0]; p += 4
    out = []
    for _ in range(n):
        k = b[p]; p += 1
        if k == 1:
            v, p = read_vint(b, p)
            out.append((1, None, None, v))
        elif k == 5:
            slot = struct.unpack_from('<H', b, p)[0]; p += 2
            v, p = read_vint(b, p)
            out.append((5, slot, None, v))
        elif k == 3:
            slot, f = struct.unpack_from('<HB', b, p); p += 3
            if f & ~0x0b:
                raise ValueError('flags 0x%x' % f)
            item = struct.unpack_from('<I', b, p)[0]; p += 4
            cnt = 1
            if f & 2:
                cnt, p = read_vint(b, p)
            if f & 8:
                p += 8                        # serial u64 (T1-2 PrInvenUse: b7230300 00000000)
            out.append((3, slot, item, cnt))
        else:
            raise ValueError('entry kind %d' % k)
    return out


# ---- monster movement / AI (T1 captures; extract_t1_wander.py) ----------------------------------------------------
# coordinates: u16 = K map world position x 4 (CONFIRMED). speeds in those units per second.
# PdIntelIdlePathMove [u32 inst][u16 x0][u16 y0][u16 x1][u16 y1][u32 0][f32 walk = b21 x 4]          (1,995 captured)
# PcIntelMoveApproach [u32 inst][u32 0][u16 x0][u16 y0][u32 target][u32 0][u32 0][u16 x1][u16 y1][f32 3.0][f32 run = b22 x 4]
#                     x1,y1 = the target player's last PuChaPosNotify position (21/21)
# PdIntelChangeState  [u32 inst][u32 state][u32 0][u32 target][u32 0]  state 2 idle (after MoveStop), 4 alert,
#                     5 combat (sent with each Approach), 8 dead
def pd_intel_idle_path_move(inst, x0, y0, x1, y1, speed):
    return msg('PdIntelIdlePathMove', u32(inst), u16(x0), u16(y0), u16(x1), u16(y1), u32(0), struct.pack('<f', speed))

def pc_intel_move_approach(inst, x0, y0, target, x1, y1, run, rng=3.0):
    return msg('PcIntelMoveApproach', u32(inst), u32(0), u16(x0), u16(y0), u32(target), u32(0), u32(0),
               u16(x1), u16(y1), struct.pack('<ff', rng, run))

def pd_intel_change_state(inst, state, target=0):
    return msg('PdIntelChangeState', u32(inst), u32(state), u32(0), u32(target), u32(0))


def pu_cha_pos(body):
    """PuChaPosNotify (35 B): [u32 tick][u16][u8][f32][u8][u8][u16 x][u16 y]... x,y = world x 100 (u16)
    -> packet units (world x 4) = value / 25 (CONFIRMED: equals the PcIntelMoveApproach target 21/21)."""
    x, y = struct.unpack_from('<HH', body, 17)
    return x / 25.0, y / 25.0


# item use (T1-1 / T1-2 / T1-4):
#   PqInvenUse [u32 slot] -> PrInvenUse [u8 1][u32 slot][u8 1] + inventory block (05 slot 1; + 03 for a given item)
#   PuCharUseSkill_Buff [u64 skill][u32 tick][i32 slot | -1][u32 1][archive ...][u8 seq][u32 skill][u8 lvl][ff][00]
#     -> PdSkillCast [mask 0200][u8 0][u32 player][u64 skill][u8 seq][12 B 0][u8 0]  (+ buff archive, + 05 slot 1)
def pr_inven_use(slot, entries):
    return msg('PrInvenUse', u8(1), u32(slot), u8(1), inv_block(entries))

PD_SKILLCAST_MASK = bytes.fromhex('000000000000000000000200000000')

def pd_skill_cast(player, skill64, seq, pos=None):
    """pos = the 12 bytes after seq: f32 x, y, z (world). T1 sends 0 there (672 of 675), T2 the caster position (34/34)."""
    tail = struct.pack('<3f', *pos) if pos else b'\0' * 12
    return u32(class_hash('PdSkillCast')) + PD_SKILLCAST_MASK + b'\0' + u32(player) + u64(skill64) + u8(seq) + tail + b'\0'


# PqSchoolSkillLearn [u32 skill] -> PrSchoolSkillLearn [u32 0][mask: 0x20 @10 skill, 0x01 @11 used SP][u8 0]
#   [u32 1][u32 skill][u8 level][u32 0][u32 used skill points]          (T1-1 x3, T1-4 x1 rebuilt identical)
PR_SKILL_LEARN_MASK = bytes.fromhex('000000000000000000002001000000')

def pr_school_skill_learn(skill, level, used_sp):
    return msg('PrSchoolSkillLearn', u32(0), PR_SKILL_LEARN_MASK, b'\0', u32(1), u32(skill), u8(level), u32(0), u32(used_sp))


# vehicles (T1-4):
#   PuInvenUseFuncItem [u32 slot][u32 item][u32 serial][wstr ""] -> PdStatArchive (05 slot 1) + PdVehicleAcquired
#   PdVehicleAcquired [u8 1][u32 vehicle id][u32 x]  x: T1-4 237024499 after a 7.5-day capsule, T2 login list 65535
#   ride / dismount (PuCharUseSkill_Buff / _BuffDetach with the vehicle's ride skill, slot -1):
#   PdStatArchive [mask 0202][0][player][u32 1][u32 vehicle id][u32 buff][9 B 0][u8 1 on / 0 off][10 B 0]
#   + PdSkillCast(seq 0xff)                                                    (T1-2 x3, T1-4 x5 rebuilt identical)
def pd_vehicle_acquired(vehicle, x=65535):
    return msg('PdVehicleAcquired', u8(1), u32(vehicle), u32(x))

BUFF_MASK = bytes.fromhex('000000000000000000000202000000')

def pd_stat_archive_ride(player, vehicle, buff, on):
    return u32(class_hash('PdStatArchive')) + BUFF_MASK + b'\0' + u32(player) + u32(1) + u32(vehicle) + u32(buff) \
        + b'\0' * 9 + u8(1 if on else 0) + b'\0' * 10


# projectile / area skill (T1-1 hammer throw 2160003 x2):
#   PuCharUseSkill_AreaEvent [u64 skill][u32 tick][i32 -1][u16 x][u16 y][12 B 0][u8 0]   (x,y = target point)
#   PdAreaEventCreate [u32 area inst][u32 owner][u64 skill][u32 0][u16 x][u16 y]
#   PdAreaEventMove   [u32 area inst][u32 0][u32 n][u32 x][u32 y]      (n == the PdSkillCast byte of the same cast)
#   PcZoRemove(area inst) ~1.66 s later
def pd_area_event_create(inst, owner, skill64, x, y):
    return msg('PdAreaEventCreate', u32(inst), u32(owner), u64(skill64), u32(0), u16(x), u16(y))

def pd_area_event_move(inst, n, x, y):
    return msg('PdAreaEventMove', u32(inst), u32(0), u32(n), u32(x), u32(y))


# PcIntelMoveTo [u32 inst][u32 0][u16 x0][u16 y0][u16 x1][u16 y1][f32 speed]   (leash: state 6 + MoveTo home at walk)
def pc_intel_move_to(inst, x0, y0, x1, y1, speed):
    return msg('PcIntelMoveTo', u32(inst), u32(0), u16(x0), u16(y0), u16(x1), u16(y1), struct.pack('<f', speed))

# PdCombatCondition [u32 player][u32 1 in combat / 0 out]
def pd_combat_condition(player, on):
    return msg('PdCombatCondition', u32(player), u32(1 if on else 0))

# PqChangeQuickSlot [payload] -> PrChangeQuickSlot [u8 1][payload]   (T1-2, T1-4: 2/2)
def pr_change_quick_slot(req):
    return u32(class_hash('PrChangeQuickSlot')) + u8(1) + req[4:]

# quests (T1-1/T1-2: 7 reports, 10 accepts):
#   PrQuestAccept [u32 quest][u32 0][u32 0][15 B mask][u8 0] (+ inventory block for QuestTable b26 items)
#   PrQuestReport [u32 npc][u32 quest][u32 0][u32 0] + PdChangeLevel-layout block with mask 0x04 @12 = reward
#   entries (money QuestTable b35, b37 items, 05 removal of item-mission items) before the granted / base EXP.
def pr_quest_accept(quest, entries=None):
    if entries:
        return msg('PrQuestAccept', u32(quest), u32(0), u32(0), inv_block(entries))
    return msg('PrQuestAccept', u32(quest), u32(0), u32(0), b'\0' * 16)

def pr_quest_report(npc, quest, exp, vitality, gained, base, entries, level=None, used_sp=None):
    m = bytearray(PD_CHANGELEVEL_MASK); m[12] |= 0x04
    out = b''
    if level is not None:
        m[0] |= 0x01; out += u8(level)
    out += u32(exp)
    if level is not None:
        m[11] |= 0x01; out += u32(0) + u32(used_sp or 0)
    out += u32(vitality) + u32(len(entries)) + b''.join(entries) + vint(gained) + u32(0) + vint(base)
    return msg('PrQuestReport', u32(npc), u32(quest), u32(0), u32(0), bytes(m), b'\0', out)


# inventory move (client static analysis, no T1 capture):
#   PqInvenMove [u32 from][u32 to][i32 n]  (writer 0x6f8cf0: 12 raw bytes at +0xc; n = -1 = whole slot)
#   PrInvenMove [u32 result][archive]      (reader 0x6fca20: u32 +0xc, archive 0x975ab0)
#   inventory entry kind 6 (reader 0x44f880 / writer 0x44fa30): [u16 a][u16 b][vint n][u32 item a][u32 item b]
#   applied by 0x44f440: n == -1 or n >= count -> swap the two slot records, else move n (merge / new stack).
def inv_move(frm, to, n, item_from, item_to):
    return b'\x06' + u16(frm) + u16(to) + vint(n) + u32(item_from) + u32(item_to or 0)

def pr_inven_move(entries, result=0):
    return msg('PrInvenMove', u32(result), inv_block(entries))


# durability / repair (analysis/reports/durability-repair.md):
#   inventory entry kind 7 (reader 0x44f880 -> same path as kind 3: [u16 slot][item record 0xa24f30]; applied by 0x44f815:
#   the slot record is replaced like kind 3, but only when the slot already holds an item) = "update the record of an
#   occupied slot". The record is the SAME record as in PrChaSelect / kind 3 (T1-4 PrRepair = the PrChaSelect record of
#   slot 16 with only the durability u16 29 -> 30; T2 PdStatArchive = the login kind 3 records of slots 9 / 10, 30 -> 29).
#   PqRepair [u32 type][u32 slot] (PqRepair +0xc / +0x10, built by 0x9577e0): 4 = one slot (IfRepairList, captured
#   [4][16]); 5 = sent by IfRepairEquip after summing the 30 worn slots (LIKELY: repair all worn); 6 = IfRepairList
#   slotIdx -2 (UNKNOWN). PrRepair [u32 result][inventory block] (T1-4: [0] + kind 7 + kind 1 money -9).
def inv_update(slot, record):
    return b'\x07' + u16(slot) + record

def pr_repair(entries, result=0):
    return msg('PrRepair', u32(result), inv_block(entries))


# ---- player HP / MP, death, revive (T1-20261004-013539 M-K t 6488.9 / 6530.6, M-K2 t 6645.9 / 6668.3) --------------
# PdStatArchive [mask: byte0 0x02 HP, 0x04 MP; byte10 0x02 entity][u8 0][u32 player][vint HP][vint MP]
#   revive: mask 06 = HP 527 + MP 200 (4f10 4806), sent before AND after the revive PdChaMoveZone (2/2)
# PdStatArchive [mask byte10 0x02, byte12 0x10][u8 0][u32 player][u16 kind][i16 amount] = the client's durability event:
#   reader stores char +0xd8 / +0xda, 0x8c04b6 posts GeSelfDurabilityChanged, 0x56f7bc -> 0x56fc50(kind, amount) changes
#   the worn durabilities ITSELF (T1 exe static): kind 1 = armor slots 7-12, 17 by amount, 2 = weapon slots 16, 17,
#   3 = all 30 worn slots by -GameConstDb durabilityLossDeathPenalty (+0x1b4, 20) percent (the packet amount is not used),
#   8 = all 30 by -durabilityLossDeathPenaltyProtected (+0x1b8, 14); 4-7 other forms (UNKNOWN). T1 death: [3][-20] (2/2),
#   just before the HP-0 archive; T1 combat [1][1] (armor -1). No kind 7 inventory entry follows (2/2).
# PdOpenRebirthDlg [12 B: u32 0][u32 EXP lost][u32 0]: field deaths 0 (2/2); dungeon death 142 = the EXP the server took
#   at that moment (1/1, LIKELY meaning).
# PuCharRebirth [u32 type]: 1 = town (MapDb rebirthMapId '#start'), 2 = where the player died, 5 = dungeon start (T1 1/1 each)
ENTITY_MASK10 = 0x02

def pd_stat_archive_hp_mp(player, hp=None, mp=None, fp=None):
    """fp = rogue bubble points: mask byte0 0x08 (bit 3), u16 after MP in reader order (K 0x574267 stores it at unit
    +0x38, the HUD draws FP / 100 bubbles) - no capture of this bit (no rogue on T1/T2): original reader only."""
    m = bytearray(15); m[10] = ENTITY_MASK10
    out = b''
    if hp is not None:
        m[0] |= 0x02; out += vint(hp)
    if mp is not None:
        m[0] |= 0x04; out += vint(mp)
    if fp is not None:
        m[0] |= 0x08; out += u16(fp)
    return u32(class_hash('PdStatArchive')) + bytes(m) + b'\0' + u32(player) + out

def pd_stat_archive_hp_mp_inv(player, entries, hp=None, mp=None):
    """potion / heal answer (T1 2/2: 2111104 L1 and 2111107 L1): [mask byte0 HP 0x02 / MP 0x04, byte10 0x02, byte12 0x04]
    [0][player][vint HP][vint MP][u32 n][inventory entries]  e.g. ..04..0200 04.. ff080000 5f02 01000000 05 9301 01"""
    m = bytearray(15); m[10] = ENTITY_MASK10; m[12] = 0x04
    out = b''
    if hp is not None:
        m[0] |= 0x02; out += vint(hp)
    if mp is not None:
        m[0] |= 0x04; out += vint(mp)
    return u32(class_hash('PdStatArchive')) + bytes(m) + b'\0' + u32(player) + out + u32(len(entries)) + b''.join(entries)

DUR_EVENT_DEATH = 3

def pd_stat_archive_durability_event(player, kind, amount):
    m = bytearray(15); m[10] = ENTITY_MASK10; m[12] = 0x10
    return u32(class_hash('PdStatArchive')) + bytes(m) + b'\0' + u32(player) + u16(kind) + struct.pack('<h', amount)

def pd_open_rebirth_dlg(exp_lost=0):
    return msg('PdOpenRebirthDlg', u32(0), u32(exp_lost), u32(0))

# PuCharRebirth [u32 kind] = the K revive window button order (Stage/Game/Rebirth/Rebirth.bml btnRebirth_*, K 0x9e6d07 loop
# from 1; T1 1 / 2 / 5 agree, K 7 seen 2026-10-07): 1 rebirthMap (town) 2 deadPos (here) 3 wayPoint 4 indunLayer
# 5 indunFirstLayer 6 indunEntrance 7 startPos (start of the current map) 8 premium (revive item) 9 exitRoom
REBIRTH_TOWN, REBIRTH_HERE, REBIRTH_DUNGEON = 1, 2, 5
REBIRTH_WAYPOINT, REBIRTH_LAYER, REBIRTH_ENTRANCE, REBIRTH_START, REBIRTH_PREMIUM, REBIRTH_EXIT_ROOM = 3, 4, 6, 7, 8, 9


# monster -> player hit (T1 3 sessions, 400 hits on 2303; tools/hits_taken.py, selftest part19 rebuilds them all):
#   PdSkillCast [mask byte10 0x02][0][u32 monster][u64 skill | level << 32][u8 0xff][13 B 0]   (= pd_skill_cast, seq 0xff)
#   PdStatArchive [mask byte0 0x02 HP, byte10 0x02, byte12 0x60][0][u32 player][vint new HP] + damage record:
#     [u32 skill hit ms (SkillTable)][u32 103][u8 1][vint HP change][u8 0][u8 1][u8 kind]
#     [u8 a if kind & 1][u16 b if kind & 2][i16 c if kind & 0x20][u32 attacker][u8 0][u32 skill][u8 skill level][u8 0xff]
#   kind 0x22 = hit (b = damage, c = -1), 0x21 = dodge (a = 4, change 0), 0x02 = poison tick of a debuff (hit ms 0, b 3),
#   0x23 (5, meaning UNKNOWN: a 3, b 1..3, change -1..-3)
HIT_MASK = bytes.fromhex('020000000000000000000200600000')
HIT_HIT, HIT_DODGE, HIT_DOT = 0x22, 0x21, 0x23

HIT_DOT_TICK = 0x02

def pd_stat_archive_hit_taken(player, hp, hit_ms, change, kind, attacker, skill, a=None, b=None, level=1, f103=103, c=-1):
    out = u32(hit_ms) + u32(f103) + u8(1) + vint(change) + u8(0) + u8(1) + u8(kind)
    if kind & 1:
        out += u8(a)
    if kind & 2:
        out += u16(b)
    if kind & 0x20:
        out += struct.pack('<h', c)
    out += u32(attacker) + u8(0) + u32(skill) + u8(level) + u8(0xff)
    return u32(class_hash('PdStatArchive')) + HIT_MASK + b'\0' + u32(player) + vint(hp) + out

# player area skill hit (server-judged), T1-20260929-030325 t 265.921 hammer throw 2160003 on 0x70101010 (51 B, rebuilt
# byte-identical in selftest part39): [target][vint HP][u32 0][u32 103][u8 2][vint -dmg][u8 0][u8 1][u8 kind 0x02]
# [u16 dmg][u32 attacker][u8 0][u32 skill][u8 skill level][u8 0]. Differences from a monster->player record: u8 2 after
# 103 (1 there) and the last byte 0 (0xff there) - meanings UNKNOWN, copied.
def pd_stat_archive_area_hit(target, hp, dmg, attacker, skill, level=1):
    dmg = max(0, min(int(dmg), 0xffff))
    out = (u32(0) + u32(103) + u8(2) + vint(-dmg) + u8(0) + u8(1) + u8(2) + u16(dmg) + u32(attacker) + u8(0) +
           u32(skill) + u8(level & 0xff) + u8(0))
    return u32(class_hash('PdStatArchive')) + HIT_MASK + bytes(1) + u32(target) + vint(max(0, int(hp))) + out

# debuff tick without a source (T1-20260930-125822 t 318.1..326.1: the poisoning monster died at 317.98 -> the
# remaining ticks of 1040005 came in this 41 B form, 4/4; raw 318118 rebuilt byte-identical in selftest part33):
#   [u32 hit ms 0][u32 39][u8 9][vint HP change][u8 0][u8 1][u8 kind 0x02][u16 amount]  - no attacker / skill tail.
# 103 -> 39 (bit 0x40) and 1 -> 9 (bit 0x08) = the original reader's "no source" form; which bit selects it UNKNOWN.
# Used for area debuffs (EventSpace PiBuffAttach), which have no attacker.
def pd_stat_archive_dot_tick(player, hp, amount):
    out = u32(0) + u32(39) + u8(9) + vint(-amount) + u8(0) + u8(1) + u8(HIT_DOT_TICK) + u16(amount)
    return u32(class_hash('PdStatArchive')) + HIT_MASK + b'\0' + u32(player) + vint(hp) + out

def parse_pu_char_rebirth(body):
    return struct.unpack_from('<I', body, 4)[0]


# ---- reactors, T1 form (T1-20261004-013539: 40 triggers; reactor_machine.py) -----------------------------------------
# PqReactorTrigger [u32 inst][u32 arg][u32 0]   arg = stage / option (dungeon switches 2, 3), else 0
# PrReactorTrigger ok   [u8 1][u32 inst][u32 reactor][u32 arg][u32 0][u32 0][u8 1]                       26 B
#                  fail [u8 0][u32 inst][u32 reactor][u32 0][u32 0][u32 0][u8 0][u32 msg][u8 0xff][u32 0][u8 0]
#                  (planet water 2nd use: msg 437 '이미 약수를 마셨다')
# PdReactorChangeState [u32 inst][u32 state index in ReactorTable b7 order][u32 server tick]
# PdZoneEffect [u32 entity or 0][wstr text][wstr effect '@ShineB' / '@smoke' / '@cameraShock3'][8 B 0]
# PdZoSay [u32 speaker entity][wstr ''][wstr text]
def pr_reactor_trigger_t1(inst, reactor, arg=0):
    return msg('PrReactorTrigger', u8(1), u32(inst), u32(reactor), u32(arg), u32(0), u32(0), u8(1))

def pr_reactor_trigger_fail(inst, reactor, msg_id):
    return msg('PrReactorTrigger', u8(0), u32(inst), u32(reactor), u32(0), u32(0), u32(0), u8(0), u32(msg_id), u8(0xff),
               u32(0), u8(0))

def pd_reactor_change_state(inst, state, tick=None):
    return msg('PdReactorChangeState', u32(inst), u32(state), u32(server_tick_ms() if tick is None else tick))

def pd_zone_effect(entity, text='', effect=''):
    return msg('PdZoneEffect', u32(entity), wstr(text), wstr(effect), u32(0), u32(0))

def pd_zo_say(entity, text):
    return msg('PdZoSay', u32(entity), wstr(''), wstr(text))


# buff element (StatArchive mask byte10 0x02 entity, byte11 0x02 buffs): [u32 n=1][u32 serial][u32 buff id][9 B 0]
#   [u8 1 on][u32 server tick][6 B 0]  - T1 2026-10-04 t 2058.05 my-planet entry '별의 축복 1' 1013001 serial 0x0D1F2A,
#   tick = the PdReactorAppear clock of the same moment. Off: [u8 0] + 10 B 0 (the vehicle dismount form).
def pd_stat_archive_buffs(player, elems):
    """several buff elements in one archive: elems = [(serial, buff, on, tick)]. T1 after every zone ack (T1-20260930-
    125822 t 187905, 84 B, 2 elements: the active buff OFF then ON with its tick) - rebuilt byte-identical in selftest."""
    out = b''
    for serial, buff, on, tick in elems:
        out += u32(serial) + u32(buff) + b'\0' * 9 + ((u8(1) + u32(tick) + b'\0' * 6) if on else (u8(0) + b'\0' * 10))
    return u32(class_hash('PdStatArchive')) + BUFF_MASK + b'\0' + u32(player) + u32(len(elems)) + out


def pd_stat_archive_buff(player, serial, buff, on=True, tick=None):
    tail = (u8(1) + u32(server_tick_ms() if tick is None else tick) + b'\0' * 6) if on else (u8(0) + b'\0' * 10)
    return u32(class_hash('PdStatArchive')) + BUFF_MASK + b'\0' + u32(player) + u32(1) + u32(serial) + u32(buff) + b'\0' * 9 + tail


# cast record (StatArchive mask byte10 0x02 entity, byte12 0x40): [u32 0x40][u32 caster][u8 seq][u32 skill][u8 level][u8 ff]
#   T1-20260929-221218 t 186.63 (신속 물약 III 2119009 L1, seq 6) rebuilt byte-identical:
#   5a72f028 000000000000000000000200400000 00 e5050000 40000000 e5050000 06 61552000 01 ff
def pd_stat_archive_cast_record(player, seq, skill64):
    m = bytearray(15); m[10] = 0x02; m[12] = 0x40
    return u32(class_hash('PdStatArchive')) + bytes(m) + b'\0' + u32(player) + u32(0x40) + u32(player) + u8(seq) \
        + u32(skill64 & 0xffffffff) + u8(skill64 >> 32) + u8(0xff)


# heal result record (StatArchive mask byte0 0x02 HP / 0x04 MP, byte10 0x02, byte12 0x60 = the record block the
# monster-hit archive also uses): [vint current value][u32 0][u32 kind][u8 3][vint amount][u32 caster][u8 seq]
# [u32 skill][u8 level][u8 ff]. kind = 0x41 | stat bit (HP 0x43, MP 0x45). T3 2026-10-05 (analysis/world/
# t3-comparison.md): HP potion 2111103 [126 / 0x43 / 40] and MP potion 2111104 x2 [115, 130 / 0x45 / 28] rebuilt
# byte-identical; amount = SrHeal per tick; the original reader reads all of it. T1 never sent it - LIKELY the record
# the client plays the potion skill's effect / sound from (K: no effect without it).
def pd_stat_archive_heal_record(player, value, stat, amount, caster, seq, skill64):
    bit = 0x02 if stat == 'hp' else 0x04
    m = bytearray(15); m[0] = bit; m[10] = 0x02; m[12] = 0x60
    return u32(class_hash('PdStatArchive')) + bytes(m) + b'\0' + u32(player) + vint(value) + u32(0) + u32(0x41 | bit) \
        + u8(3) + vint(amount) + u32(caster) + u8(seq) + u32(skill64 & 0xffffffff) + u8(skill64 >> 32) + u8(0xff)


def inv_bank(delta):
    """inventory entry kind 2 = vault (my planet safe) money change (T1 PrInvenDeposit / PrInvenWithdraw, 10/10)."""
    return b'\x02' + vint(delta)
