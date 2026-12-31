"""Export reference values from the Python server (F:/dev/EverPlanet/tools/local_server) for the Java tests.

The Java server must produce the same bytes / numbers as the Python reference implementation for the same inputs.
This script calls the Python functions with fixed inputs (no clock, no random) and writes the golden files under
src/test/resources/golden/. Re-run it when the Python reference changes:

    py -3.13 tools/java_golden_export.py   (run from F:devverPlanet; writes EverPlanet_Server/src/test/resources/golden)

Files: python-messages.json (wire primitives), python-character.json (saves -> PrChaSelect / PrChaList, character
creation, progression formulas, inventory rules).
"""
import argparse, copy, json, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, '..', '..', 'EverPlanet_Server', 'src', 'test', 'resources', 'golden')
ap = argparse.ArgumentParser()
ap.add_argument('--reference-root', default=os.path.join(HERE, '..'))
args = ap.parse_args()
REF = os.path.abspath(args.reference_root)
sys.path.insert(0, os.path.join(REF, 'tools', 'local_server'))
import wire, messages as M                     # noqa: E402  (reference implementation)
import char_store as CS, account_store as ACC, inventory as INV, progression as PG   # noqa: E402


def write(name, data, compact=False):
    with open(os.path.join(OUT, name), 'w', encoding='utf-8', newline='\n') as f:
        if compact:
            json.dump(data, f, separators=(',', ':'), ensure_ascii=True, sort_keys=True)
        else:
            json.dump(data, f, indent=1, ensure_ascii=True, sort_keys=True)
        f.write('\n')
    print('wrote', name)


# ---- wire primitives -----------------------------------------------------------------------------------------------
TOKEN = bytes(range(32))
NAMES = ['PcFirstMessage', 'PqSyncTick', 'PrSyncTick', 'PqSyncDateTime', 'PrSyncDateTime', 'PqLogin', 'PrLogin',
         'PqWorldList', 'PrWorldList', 'PqWorldSelect', 'PrWorldSelect', 'PqWorldMoveIn', 'PrWorldMoveIn',
         'PqAuthLogin', 'PrAuthLogin', 'PqChaList', 'PrChaList', 'PqChaSelect', 'PrChaSelect', 'PdChaMoveServer',
         'PuChaEnterServer', 'PdChaMoveZone', 'PuChaMoveZoneAck', 'PqChaOut', 'PrChaOut', 'A', '\u00e9']
VINTS = [0, 1, 31, 32, -1, -32, -33, 8191, 8192, 2097151, 2097152, -2097152, 2147483647, -2147483648]
write('python-messages.json', {
    'source': 'python reference: tools/local_server/wire.py + messages.py',
    'classHash': {n: '%08x' % wire.class_hash(n) for n in NAMES},
    'messages': {
        'pcFirstMessage_209': M.pc_first_message(209).hex(),
        'pcFirstMessage_118': M.pc_first_message(118).hex(),
        'prSyncTick_0d46e6fe_635ba5e1': M.pr_sync_tick(0x0d46e6fe, 0x635ba5e1).hex(),
        'prWorldSelectT1_127.0.0.1_3392_token0to31': M.pr_world_select_t1('127.0.0.1', 3392, TOKEN).hex(),
        'pdChaMoveServer_127.0.0.1_3392_token0to31': M.pd_cha_move_server('127.0.0.1', 3392, TOKEN).hex(),
        'frame_prSyncTick': wire.frame(M.pr_sync_tick(1, 2)).hex(),
    },
    'vint': {str(v): M.vint(v).hex() for v in VINTS},
})

# ---- character -----------------------------------------------------------------------------------------------------
SAVES = os.path.join(REF, 'tools', 'local_server', 'saves')
saves = {cid: json.load(open(os.path.join(SAVES, 'character-%d.json' % cid), encoding='utf-8')) for cid in (899, 900, 901)}
for s in saves.values():      # the live server serializes Shared.to_save(): quests in numeric order
    s['active_quests'] = {q: s['active_quests'][q] for q in sorted(s['active_quests'], key=int)}
CS.set_bag_size(48)
INV.BAG_SIZE = CS.BAG
chaselect = {str(cid): CS.serialize_chaselect(CS.template()['segments'], CS.chaselect_state(s)).hex() for cid, s in saves.items()}
entries = [ACC.list_entry(s, i, deleting=(cid == 901)) for i, (cid, s) in enumerate(sorted(saves.items()))]
look = saves[900]['look']
created = {}
for cls in range(1, 10):
    req = dict(name='g%d' % cls, cls=cls, gender=2, face=look['face'], skin=look['skin'], skin_colour=look['skin_colour'],
               hair=look['hair'], hair_colour=look['hair_colour'])
    s = ACC.new_character(1000 + cls, req)
    s.pop('created')
    created[str(cls)] = dict(save=s, prChaCreate=ACC.pr_cha_create(0, ACC.list_entry(s, cls)).hex())
CS.set_bag_size(24)
INV.BAG_SIZE = CS.BAG
template24 = CS.serialize_chaselect(CS.template()['segments'], CS.chaselect_state(CS.default_state())).hex()
template_list = ACC.pr_cha_list([ACC.list_entry(CS.default_state(), 0)]).hex()

items = sorted({int(h[2:10][6:8] + h[2:10][4:6] + h[2:10][2:4] + h[2:10][0:2], 16)
                for s in saves.values() for h in s['records'].values() if h[:2] in ('01', '03', '05', '07', '0f')})
items += [203010001, 202010004, 231002100, 206010001, 204890001, 203054003, 201381001, 201526001, 203080710]
records = sorted({h for s in saves.values() for h in s['records'].values()})
worn = []
for h in records:
    r = INV.parse_record(bytes.fromhex(h))
    if r['dur'] is not None and INV.max_durability(r['item']) > 0:
        for d in (0, 1, INV.max_durability(r['item']) // 2, INV.max_durability(r['item']) - 1):
            rec = INV.with_durability(bytes.fromhex(h), d)
            cost, why = INV.repair_cost(rec)
            worn.append(dict(record=rec.hex(), cost=cost, refused=why is not None))

write('python-character.json', {
    'source': 'python reference: char_store.py, account_store.py, inventory.py, progression.py',
    'prChaSelect_bag48': chaselect,
    'prChaSelect_template_bag24': template24,
    'prChaList_template': template_list,
    'prChaList': ACC.pr_cha_list(entries).hex(),
    'encodedIds': {str(i): ACC.enc_u32(i).hex() for i in (0, 1, 899, 900, 901, 0x12345678, 0xffffffff)},
    'created': created,
    'createLook': look,
    'items': {str(i): dict(maxStack=INV.Inventory.max_stack(i), price=INV.Inventory.price(i), bag=INV.Inventory.bag_for(i),
                           slots=INV.equip_slots(i), maxDurability=INV.max_durability(i), value=INV.item_value(i)[0],
                           vehicle=INV.vehicle_for_capsule(i)) for i in items},
    'records': {h: {k: v for k, v in INV.parse_record(bytes.fromhex(h)).items()} for h in records},
    'repair': worn,
    'needXp': {str(l): PG.need_xp(l) for l in range(1, 101)},
    'mobs': {'%d,%d' % (a, b): PG.mobs(a, b) for a in range(1, 60, 3) for b in range(1, 60, 4)},
    'moneyAmount': {str(l): PG.money_amount(l) for l in range(1, 101)},
    'maxHpMp': {'%d,%d' % (j, l): list(PG.player_max_hp_mp(j, l)[:2]) for j in range(0, 56) for l in (1, 2, 10, 30, 48, 99, 200)},
    'skillRules': {str(k): PG.skill_rule(k) for k in (2160001, 2160002, 2160003, 2160050, 2150004, 2010001, 2040001)},
    'questJobChange': {str(q): PG.quest_job_change(q) for q in range(3540, 3570)},
})

# ---- world ---------------------------------------------------------------------------------------------------------
import hashlib                                   # noqa: E402
import world_state as W                          # noqa: E402
from profile_t1 import ProfileT1                 # noqa: E402

CLOCK = 777
W.server_clock_hi = lambda tick=None: CLOCK      # deterministic reactor clock (the live server writes its tick)
CS.set_bag_size(48)
INV.BAG_SIZE = CS.BAG
prof = ProfileT1(entry_batch='zone', uncaptured_maps=True)
world = prof.world


def digest(parts):
    return hashlib.sha256(b''.join(parts)).hexdigest()


def pos3(p):
    return None if p is None else [round(float(v), 4) for v in p[:3]]


maps = {}
for m in sorted(world._rows):
    ms = world.map(m)
    if not ms.has_file:
        continue
    single = ms.single_spawn
    # slots after the monsters (portals, reactors, breakables) depend on the monster count: random on a multi-spawn map
    # without a capture -> only the packets without the instance id are comparable there
    fixed = single or prof.has_zone(m)
    rec = dict(
        npcs=digest([b for _, b, _ in ms.npc_appears()]),
        portals=digest([b if fixed else b[8:] for _, b, _ in ms.portal_appears()]),
        reactors=digest([b if fixed else b[8:] for _, b, _ in ms.reactor_appears(CLOCK)]),
        breakables=digest([st.appear() if fixed else st.appear()[8:] for st in W.map_breakables(ms).values()]),
        fixedSlots=fixed,
        npcCount=len(ms.npc_appears()), portalCount=len(ms.portals), reactorCount=len(ms.reactors),
        breakableCount=len(W.map_breakables(ms)),
        start=pos3(ms.start_pos()[0]), entry=pos3(ms.entry_pos()[0]),
        monsterSlots=ms.monster_slots if (single or prof.has_zone(m)) else None,
        rebirth=None)
    d, p, _ = world.town_rebirth(m)
    rec['rebirth'] = [d, pos3(p)] if d is not None else None
    if prof.has_zone(m):
        batch = prof.entry_batch_src(str(m))
        rec['entryBatch'] = [[c, b.hex() if 'slot absent' not in s else None] for c, b, s in batch]
    maps[str(m)] = rec

arrivals = {}
for m, sps in prof.static_portals.items():
    for sp in sps:
        if sp[3] and world.has_map(sp[3]):
            pos, how = prof.arrival_pos(int(m), int(sp[3]))
            arrivals['%d,%d' % (m, sp[3])] = pos3(pos) if pos else None
mz = {}
for dst, src in ((258, 257), (257, 258), (259, 258), (260, 259), (263, 262), (513, 263), (2049, 263)):
    b, how = prof.build_move_zone(dst, src)
    mz['%d,%d' % (dst, src)] = b.hex() if b else None
b, how = prof.build_move_zone(257, entry=True, pos=(65.1, 285.9, -3.3))
mz['257,entry'] = b.hex()

mons = {}
for mid in sorted(W.combat_tables()[3])[:4000:13]:
    for lvl in (1, 10, 48, 99):
        for rank in (0, 2, 3):
            mons['%d,%d,%d' % (mid, lvl, rank)] = W.monster_max_hp(mid, lvl, rank)
write('python-world.json', {
    'source': 'python reference: world_state.py + profile_t1.py (entry batch zone, uncaptured maps on, reactor clock 777)',
    'clock': CLOCK, 'playerId': prof.player_id, 'maps': maps, 'arrivals': arrivals, 'moveZone': mz, 'monsterMaxHp': mons,
    'zoneKey': {str(m): W.zone_key(m).hex() for m in (257, 259, 2049, W.dungeon_map_id(1), W.dungeon_map_id(5, 2, 3))},
    'objInst': {'%d,%d' % (m, s): W.obj_inst(m, s) for m in (257, 2049, W.dungeon_map_id(1), W.dungeon_map_id(5, 2, 3)) for s in (0, 7, 300)},
})

# ---- game message builders -----------------------------------------------------------------------------------------
import npc_dialog as ND, dungeon as D, planet as PL     # noqa: E402
ARC = bytes.fromhex('020000000000000000000200000000' '00' 'b9a40170' '0a000000' '00000000' '01' '5f' 'aabbcc')
ENTS = [M.inv_money(-200), M.inv_set(406, 203010001, 5), M.inv_set(200, 201526001, 1), M.inv_remove(406, 1), M.inv_bank(50),
        M.inv_move(200, 16, -1, 201526001, 0), M.inv_update(16, bytes.fromhex('05f10a030c04001e00'))]
builders = {
    'chaSay': M.pd_cha_say(899, 'HINAnyan', '안녕 hello').hex(),
    'npcInteractAction': M.pd_npc_interact_action(0x70101000, 899, b'\x02\0\0\0').hex(),
    'intelChangeState': M.pd_intel_change_state(0x70101003, 5, 899).hex(),
    'intelDead': M.pd_intel_change_state_dead(0x70101003).hex(),
    'zoRemove': M.pc_zo_remove(0x70101003).hex(),
    'idlePathMove': M.pd_intel_idle_path_move(0x70101003, 300, 1200, 330, 1180, 9.6).hex(),
    'moveApproach': M.pc_intel_move_approach(0x70101003, 300, 1200, 899, 320, 1190, 12.4, 3.0).hex(),
    'moveTo': M.pc_intel_move_to(0x70101003, 300, 1200, 330, 1180, 9.6).hex(),
    'combatCondition': M.pd_combat_condition(899, True).hex(),
    'skillCast': M.pd_skill_cast(899, 2160003 | 1 << 32, 7).hex(),
    'skillCastPos': M.pd_skill_cast(899, 2111103 | 1 << 32, 0xff, (65.1, 285.9, -3.3)).hex(),
    'areaEventCreate': M.pd_area_event_create(0x7fff0001, 899, 2160003 | 1 << 32, 300, 1200).hex(),
    'areaEventMove': M.pd_area_event_move(0x7fff0001, 3, 300, 1200).hex(),
    'itemSpawn': M.pd_item_spawn(0x60100001, 203010001, 0, 899, 300, 1200).hex(),
    'itemSpawnMoney': M.pd_item_spawn(0x60100002, 0, 7, 899, 300, 1200, 0).hex(),
    'prItemGet': M.pr_item_get(899, item=203010001).hex(),
    'prItemGetMoney': M.pr_item_get(899, money=7).hex(),
    'pdItemGet': M.pd_item_get(231002100).hex(),
    'ownership': M.pd_item_ownership_change(0x60100001).hex(),
    'questUpdateMission': M.pd_quest_update_mission(18, 0, 2, 3).hex(),
    'shopBuy': M.pr_shop_buy(203010001, 5, ENTS[:2]).hex(),
    'shopSell': M.pr_shop_sell(ENTS[3:4] + ENTS[:1], 203010001, 1, 15).hex(),
    'shopRebuy': M.pr_shop_rebuy(203010001, 1, ENTS[:2]).hex(),
    'invenUse': M.pr_inven_use(406, ENTS[3:4]).hex(),
    'invenMove': M.pr_inven_move(ENTS[5:6]).hex(),
    'repair': M.pr_repair(ENTS[6:7] + [M.inv_money(-9)]).hex(),
    'schoolSkillLearn': M.pr_school_skill_learn(2160003, 3, 3).hex(),
    'vehicleAcquired': M.pd_vehicle_acquired(24000710).hex(),
    'questAccept': M.pr_quest_accept(20, ENTS[1:2]).hex(),
    'questAcceptEmpty': M.pr_quest_accept(19).hex(),
    'questReport': M.pr_quest_report(0x70102001, 18, 1200, 4000000, 440, 220, ENTS[:2]).hex(),
    'questReportLevel': M.pr_quest_report(0x70102001, 18, 50, 4000000, 440, 220, ENTS[:1], level=3, used_sp=2).hex(),
    'changeLevel': M.pd_change_level(765, 4000000, 160, 80).hex(),
    'changeLevelUp': M.pd_change_level(12, 4000000, 214, 107, level=4, skill_points=1).hex(),
    'openRebirth': M.pd_open_rebirth_dlg(0).hex(),
    'reactorOk': M.pr_reactor_trigger_t1(0x7010101F, 15010002, 2).hex(),
    'reactorFail': M.pr_reactor_trigger_fail(0x701FE006, 15000007, 437).hex(),
    'reactorT2': M.pr_reactor_trigger(899, 0x7010101F).hex(),
    'reactorState': M.pd_reactor_change_state(0x7010101F, 1, 12345).hex(),
    'reactorRemoved': M.pd_reactor_removed(0x7010101F).hex(),
    'zoneEffect': M.pd_zone_effect(899, '', '@smoke').hex(),
    'zoneEffectText': M.pd_zone_effect(0, '불꽃이 타오른다', '').hex(),
    'zoSay': M.pd_zo_say(0x500B0001, '누구냐!').hex(),
    'hpMp': M.pd_stat_archive_hp_mp(899, hp=527, mp=200).hex(),
    'hpOnly': M.pd_stat_archive_hp_mp(899, hp=0).hex(),
    'mpOnly': M.pd_stat_archive_hp_mp(899, mp=12).hex(),
    'fp': M.pd_stat_archive_hp_mp(899, fp=300).hex(),
    'hpMpInv': M.pd_stat_archive_hp_mp_inv(899, ENTS[3:4], hp=600, mp=None).hex(),
    'durability': M.pd_stat_archive_durability_event(899, 3, -20).hex(),
    'hitTaken': M.pd_stat_archive_hit_taken(899, 500, 420, -31, 0x22, 0x70101003, 2061022, b=31, level=1).hex(),
    'hitDodge': M.pd_stat_archive_hit_taken(899, 500, 420, 0, 0x21, 0x70101003, 2061022, a=4, level=1).hex(),
    'areaHit': M.pd_stat_archive_area_hit(0x70101003, 12, 17, 899, 2160003, 1).hex(),
    'dotTick': M.pd_stat_archive_dot_tick(899, 470, 30).hex(),
    'ddHit': M.pd_stat_archive_hit(ARC, 64).hex(),
    'healRecord': M.pd_stat_archive_heal_record(899, 126, 'hp', 40, 899, 4, 2111103 | 1 << 32).hex(),
    'castRecord': M.pd_stat_archive_cast_record(1509, 6, 2119009 | 1 << 32).hex(),
    'buffOn': M.pd_stat_archive_buff(899, 0x0D1F2A, 1013001, True, 777).hex(),
    'buffOff': M.pd_stat_archive_buff(899, 0x3001, 1111000, False).hex(),
    'buffs': M.pd_stat_archive_buffs(899, [(0x3001, 1118006, False, 0), (0x3001, 1118006, True, 555)]).hex(),
    'ride': M.pd_stat_archive_ride(899, 24000710, 1011103, True).hex(),
    'inventory': M.pd_stat_archive_inv(899, ENTS).hex(),
    'inventoryBlock': M.inv_block(ENTS).hex(),
    'changeQuickSlot': M.pr_change_quick_slot(bytes.fromhex('00000000' '0100000002' '01d1af190c')).hex(),
    'npcResponse': ND.response(0x70104000, '안녕', ['예', '아니오'], 'start', '$PlanetCreate').hex(),
    'dungeonStatus': D.pr_query_dungeon_status(1).hex(),
    'missionEnter': D.mission_enter([(0, 11), (0, 1)]).hex(),
    'missionUpdate': D.mission_update(0, 1, 1).hex(),
    'dungeonClear': D.dungeon_clear(1, 1, 1, 0).hex(),
    'dunResult': D.dun_normal_result().hex(),
    'dunRank': D.dungeon_rank_update().hex(),
    'exitPortal': D.exit_portal_appear(D.EXIT_INST, 123.83, 57.21).hex(),
    'planetEnter': PL.enter_move_zone(899, 'HINAnyan', 'HINAnyan플래닛', 899, 4321).hex(),
    'boardRecord': PL.board_record(dict(kind=0, body='반가워', author=900, author_name='친구', time=1760000000, secret=1)).hex(),
    'entries': [e.hex() for e in ENTS],
}
write('python-builders.json', {'source': 'python reference: messages.py, npc_dialog.py, dungeon.py, planet.py', 'builders': builders})

# ---- data rules ------------------------------------------------------------------------------------------------------
import reactor_machine as RM                    # noqa: E402
skill_ids = sorted(W._attack_tables()[3])
skills = {}
for sid in skill_ids[::5] + [2160003, 2160007, 2160010, 2111103, 2111104, 2119009, 2110100, 2110102, 2150004, 2030012, 2061022, 2061570]:
    h = W.heal_skill(sid, 1)
    ms = W.monster_skill(sid)
    dc = W.skill_damage_coef(sid, 1)
    ar = W.skill_area(sid)
    skills[str(sid)] = dict(mp1=W.skill_mp_cost(sid, 1), mp3=W.skill_mp_cost(sid, 3), fp=W.skill_fp_cost(sid, 1), gain=list(W.skill_fp_gain(sid, 1)),
                            cd=W.skill_cooldown_ms(sid), lcd=W.skill_level_cooldown_ms(sid, 2), warp=W.skill_srwarp(sid, 1), buff=W.skill_srbuff(sid, 1),
                            heal=[h['flags'], h['a'], h['b']] if h else None, hit=[ms['hit_ms'], ms['mult']] if ms else None,
                            coef=[dc['d'], dc['base'], dc['r']] if dc else None,
                            area=[ar['interval_ms'], ar['ticks'], ar['radius'], ar['range']] if ar else None, targets=W.skill_max_targets(sid))
buffs = {}
for bid in sorted(W._buffs or W.buff_row(0) or W._buffs)[::3]:
    nb = W.next_buff(bid)
    bt = W.buff_tick(bid)
    buffs[str(bid)] = dict(next=list(nb) if nb[0] else None, tick=[bt['stat'], bt['per_tick'], bt['tick_ms'], bt['duration_ms']] if bt else None)
reactors = {}
for rid, t in sorted(RM.table().items())[::4]:
    st = t['states']
    reactors[str(rid)] = None if st is None else [[s['name'], s.get('model'), s.get('v80'), s.get('v100'),
                                                    [[tr['type'], tr['ms'], tr['signal'], [[x['kind'], x['next'], x['prob'], [a.get('@') for a in x['actions']]]
                                                                                             for x in tr['transitions']]] for tr in s['triggers']]] for s in st]
npcs = {}
for nid, t in sorted(ND.table().items())[::3]:
    st = t['states']
    npcs[str(nid)] = None if st is None else [[s['name'], len(s['text']), [[c['next'], c['label']] for c in s['choices']], [a.get('@') for a in s['actions']],
                                                bool(s['script'])] for s in st]
quests = {str(q): dict(level=r['level'], exp=r['exp_units'], money=r['money'], reward=[list(x) for x in r['reward']], one=r['choose_one'],
                       fixed=[list(x) for x in r['fixed']], accept=[list(x) for x in r['accept_items']], giver=r['giver'], reporter=r['reporter'],
                       missions=[list(m) for m in prof.missions.get(q, [])])
          for q, r in sorted(prof.quest_rules.items())[::3]}
mons = {}
for mid in sorted(prof.monster_speed)[::4]:
    try:
        ap = W.monster_attack_profile(mid, 10, 0)
    except TypeError:
        ap = 'error'               # b31 holds a record where a skill id is expected: the reference raises here
    mons[str(mid)] = dict(speed=list(prof.monster_speed[mid]), aggressive=mid in prof.monster_aggressive,
                          drops=[list(d) for d in prof.normal_drops.get(mid, [])], quest=[list(d) for d in prof.quest_drops.get(mid, [])],
                          attack=ap if ap in (None, 'error') else [ap['attack'], ap['dps'], ap['melee'], [[s['skill'], s['skill64'], s['cooldown_ms'], s['hit_ms'], s['mult']] for s in ap['skills']]])
npcinst = {}
for m in (257, 258, 259, 263, 513, 2049):
    ms = world.map(m)
    for inst in list(ms.npcs)[:40]:
        r = prof.npc_response(inst)
        npcinst['%d' % inst] = None if r is None else dict(body=r[0].hex(), npc=r[2], services=prof.npc_services(inst))
randoms = {}
INV.item_use(0)
for it, u in sorted(INV._use.items())[::7]:
    for name, v in u['actions']:
        if name == 'PiRandomItemGive':
            ents, dist = INV._random_entries(v)
            randoms[str(it)] = dict(ents=[[e[1], e[2], e[8]] for e in ents], dist=[list(d) for d in dist])
write('python-rules.json', {'source': 'python reference: world_state / reactor_machine / npc_dialog / profile_t1 / inventory',
                            'skills': skills, 'buffs': buffs, 'reactors': reactors, 'npcs': npcs, 'quests': quests, 'monsters': mons,
                            'npcResponses': npcinst, 'randomGives': randoms}, compact=True)

# ---- collision world (tools/collision/world.py) ---------------------------------------------------------------------
import random                                   # noqa: E402
sys.path.insert(0, os.path.join(REF, 'tools', 'collision'))
import world as CW                              # noqa: E402
coll = {}
for m in (257, 263, 513, 516, 2049):
    try:
        cw = CW.CollisionWorld(m)
    except Exception as e:                      # map without a K file / models
        coll[str(m)] = dict(error=str(e))
        continue
    ws = sorted(cw.walls, key=lambda w: (w.kind, w.x0, w.y0, w.x1, w.y1))
    rnd = random.Random(m)
    xs = [w.x0 for w in cw.walls] + [w.x1 for w in cw.walls]
    ys = [w.y0 for w in cw.walls] + [w.y1 for w in cw.walls]
    moves = []
    for _ in range(300):
        x0 = rnd.uniform(min(xs), max(xs)); y0 = rnd.uniform(min(ys), max(ys))
        a = rnd.uniform(0, 6.283); d = rnd.uniform(0.5, 15)
        r = cw.move(x0, y0, x0 + d * __import__('math').cos(a), y0 + d * __import__('math').sin(a))
        moves.append([x0, y0, d, a, r.x, r.y, len(r.hits), len(r.path)])
    coll[str(m)] = dict(stats=cw.stats(), n=len(cw.walls),
                        sample=[[w.kind, w.x0, w.y0, w.x1, w.y1, w.zmin, w.zmax, w.base_z, w.ent] for w in ws[::max(1, len(ws) // 60)]],
                        moves=moves)
write('python-collision.json', {'source': 'python reference tools/collision/world.py', 'maps': coll}, compact=True)

# ---- client hit function 0xa030f0 under Unicorn (tools/combat_emu.py) --------------------------------------------
sys.path.insert(0, os.path.join(REF, 'tools'))
import combat_emu as CEM                        # noqa: E402
emu = CEM.Emu()
rnd = random.Random(20261014)
ATT_KEYS = ['maxHp', 'physMeleeDamage', 'physRangeDamage', 'mainWeaponDps', 'mainWeaponVar', 'mainWeaponSlowness', 'subWeaponDps',
            'physHit', 'physCrit', 'physCritChanceBonus', 'physHitChanceBonus', 'physCritDamageBonus']
DEF_KEYS = ['maxHp', 'physDefense', 'physDodge', 'physBlockChance', 'physDodgeChanceBonus', 'physResileChanceBonus',
            'physMeleeAbsorbBonus', 'physRangeAbsorbBonus', 'physBlockAbsorbBonus']
cases = []
for n in range(3000):
    al, dl = rnd.randint(1, 95), rnd.randint(1, 95)
    att = dict(maxHp=rnd.randint(50, 30000), physMeleeDamage=rnd.randint(10, 400), physRangeDamage=rnd.randint(10, 400),
               mainWeaponDps=rnd.randint(5, 600), mainWeaponVar=rnd.choice([0.0, 0.1, 0.15, 0.2, 0.995]), mainWeaponSlowness=rnd.choice([1.0, 1.4, 2.2, 3.0]),
               subWeaponDps=rnd.randint(0, 80), physHit=rnd.randint(0, 900), physCrit=rnd.randint(0, 900),
               physCritChanceBonus=rnd.choice([0.0, 0.02, 0.1]), physHitChanceBonus=rnd.choice([0.0, 0.03]),
               physCritDamageBonus=rnd.choice([0.0, 0.25]))
    dfn = dict(maxHp=rnd.randint(100, 20000), physDefense=rnd.randint(0, 900), physDodge=rnd.randint(0, 700),
               physBlockChance=rnd.choice([0.0, 0.05, 0.2, 0.7]), physDodgeChanceBonus=rnd.choice([0.0, 0.04]),
               physResileChanceBonus=rnd.choice([0.0, 0.03, -0.05]), physMeleeAbsorbBonus=rnd.choice([0.0, 0.1, 0.3]),
               physRangeAbsorbBonus=rnd.choice([0.0, 0.2]), physBlockAbsorbBonus=rnd.choice([0.0, 0.2, 0.6]))
    for k in ('mainWeaponVar', 'mainWeaponSlowness', 'physCritChanceBonus', 'physHitChanceBonus', 'physCritDamageBonus'):
        att[k] = float(att[k])
    kind = rnd.choice([0, 0, 1])
    mult = rnd.choice([1.0, 1.5, 2.0, 0.8])
    seed = rnd.getrandbits(32)
    r = emu.run(al, att, dl, dfn, kind=kind, sr={8: mult}, seed=seed)
    cases.append(dict(al=al, att=att, dl=dl, dfn=dfn, kind=kind, mult=mult, seed=seed, result=r['result'], pre=r['pre'], dmg=r['dmg']))
write('python-hit.json', {'source': 'T1 GameClient.exe 0xa030f0 under Unicorn (tools/combat_emu.py)', 'cases': cases}, compact=True)

# ---- monster -> player through world_state.monster_hit_client (preset row x damage multiplier) ----------------------
class _Seed:
    def __init__(self, v):
        self.v = v

    def getrandbits(self, n):
        return self.v


mhits = []
for n in range(600):
    ml, pl = rnd.randint(1, 95), rnd.randint(1, 95)
    dm = rnd.choice([1.0, 1.3, 2.6, 0.75])
    mult = rnd.choice([1.0, 1.5, 2.0])
    st = dict(pdef=rnd.randint(0, 800), pdod=rnd.randint(0, 700), pbc=rnd.choice([0.0, 0.1]), pdcb=rnd.choice([0.0, 0.05]))
    seed = rnd.getrandbits(32)
    kind, dmg, out = W.monster_hit_client(ml, dm, dict(mult=mult), pl, st, _Seed(seed))
    mhits.append(dict(ml=ml, dm=dm, mult=mult, pl=pl, st=st, seed=seed, kind=kind, dmg=dmg, out=out))
write('python-monster-hit.json', {'source': 'world_state.monster_hit_client (Unicorn)', 'cases': mhits}, compact=True)
