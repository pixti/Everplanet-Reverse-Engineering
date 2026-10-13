"""Export reference values from the Python server (F:/dev/EverPlanet/tools/local_server) for the Java tests.

The Java server must produce the same bytes / numbers as the Python reference implementation for the same inputs.
This script calls the Python functions with fixed inputs (no clock, no random) and writes the golden files under
src/test/resources/golden/. Re-run it when the Python reference changes:

    python tools/export_python_golden.py [--reference-root ../EverPlanet]

Files: python-messages.json (wire primitives), python-character.json (saves -> PrChaSelect / PrChaList, character
creation, progression formulas, inventory rules).
"""
import argparse, copy, json, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(HERE, '..', 'src', 'test', 'resources', 'golden')
ap = argparse.ArgumentParser()
ap.add_argument('--reference-root', default=os.path.join(HERE, '..', '..', 'EverPlanet'))
args = ap.parse_args()
REF = os.path.abspath(args.reference_root)
sys.path.insert(0, os.path.join(REF, 'tools', 'local_server'))
import wire, messages as M                     # noqa: E402  (reference implementation)
import char_store as CS, account_store as ACC, inventory as INV, progression as PG   # noqa: E402


def write(name, data):
    with open(os.path.join(OUT, name), 'w', encoding='utf-8', newline='\n') as f:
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
