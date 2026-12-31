"""Extract the map-entry initialisation packets of the T1-1 real-server capture into
fixtures/T1-1-zones.json (Phase 5.1, analysis/reports/t1-localhost-gap-analysis.md §A).

Read-only on the capture: events.jsonl (original bytes) and decoded.jsonl (field values, only to
describe the entities) are opened for reading; the events sha256 is recorded.

Zones = the FIRST entry of each map on a game-server connection: the S2C packets from PdChaMoveZone
up to (not including) PrAchvInit, restricted to
  PdNpcAppear, PdPortalAppear, PdReactorAppear, PcMonsterAppear   -> "entities" (capture order)
  PdChangeLevel                                                  -> "after_entities"
  (T1-1: map 257 = c4 first entry, map 258 = c4 portal entry)
Portals = every PuEnterPortal [portal inst] and the PdChaMoveZone the server answered with
  -> "portals": {inst: {from_map, to_map, move_zone_hex}}   (Phase 5.1+ portal move)
Deliberately NOT extracted: PcZoRemove (ids the client does not know), PdAchvUpdateMission,
PdIntelIdlePathMove (monster movement), PdItemAppear / PdStatArchive, PrAchvInit /
PrEsaleQueryMySales (request answers, already in fixtures/T1-1.json).

Every entity keeps its ORIGINAL bytes ("hex") plus a description that separates
  kind / table / table_id   -> checkable in the T1 GameDb (extracted/T1/GameDb/@th)
  inst / pos / raw fields   -> exist ONLY in the capture (server-side placement / spawn data)
LOCAL ONLY (derived from a real-server capture).

usage:  python tools/local_server/extract_t1_zones.py [session_dir] [out_json]
"""
import hashlib, json, os, struct, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, 'tools'))
SESSION = os.path.join(ROOT, 'analysis', 'net', 'T1-20260929-030325')
OUT = os.path.join(HERE, 'fixtures', 'T1-1-zones.json')
T1_GAMEDB = os.path.join(ROOT, 'extracted', 'T1', 'GameDb', '@th')

KIND = {'PdNpcAppear': ('npc', 'NpcTable'), 'PdPortalAppear': ('portal', None),
        'PdReactorAppear': ('reactor', 'ReactorTable'), 'PcMonsterAppear': ('monster', 'MonsterTable')}
AFTER = {'PdChangeLevel'}


def f32(u):
    return round(struct.unpack('<f', struct.pack('<I', u & 0xffffffff))[0], 3)


def describe(cls, v):
    kind, table = KIND[cls]
    d = dict(kind=kind, inst=v[0])
    if cls == 'PdNpcAppear':             # [inst, npcId, x, y, b16, …]
        d.update(table=table, table_id=v[1], pos=[v[2], v[3]])
    elif cls == 'PcMonsterAppear':       # [inst, monsterId, 0, b15, 0, 1, 2, 1, hp?, 0, 0, x, y, …]
        d.update(table=table, table_id=v[1], pos=[v[11], v[12]])
    elif cls == 'PdReactorAppear':       # [inst, reactorId, 0, -1, -1, b12 float x3, b16, …]
        d.update(table=table, table_id=v[1], pos=list(struct.unpack('<3f', bytes.fromhex(v[5]))))
        d['pos'] = [round(x, 3) for x in d['pos']]
    elif cls == 'PdPortalAppear':        # [inst, 0, 0, 1, float x, float y, float z, b16, …]
        d.update(table=None, table_id=None, pos=[f32(v[4]), f32(v[5]), f32(v[6])])
    return d


def table_ids(table):
    import dttb_parse as dp
    dp.DIR = T1_GAMEDB
    return {rid for rid, _, _ in dp.records(table)}


def main():
    session = sys.argv[1] if len(sys.argv) > 1 else SESSION
    out = sys.argv[2] if len(sys.argv) > 2 else OUT
    src = os.path.join(session, 'events.jsonl')
    sha = hashlib.sha256(open(src, 'rb').read()).hexdigest()
    ev = [json.loads(l) for l in open(src, encoding='utf-8')]
    dec = [json.loads(l) for l in open(os.path.join(session, 'decoded.jsonl'), encoding='utf-8')]
    assert len(ev) == len(dec)
    pk = [(e, d) for e, d in zip(ev, dec) if e.get('ev') == 'pkt']

    conn, role = -1, {}
    zones, portals = {}, {}
    cur_map, pending_portal = None, None
    for i, (e, d) in enumerate(pk):
        if e['cls'] == 'PcFirstMessage':
            conn += 1
        if e['dir'] == 'C2S' and conn not in role and e['cls'] not in ('PqSyncTick', 'PqSyncDateTime'):
            role[conn] = e['cls']
        if role.get(conn) != 'PuChaEnterServer':
            continue
        if e['cls'] == 'PuEnterPortal':
            pending_portal = (d['fields']['v'][0], cur_map, e['t'])
        if e['cls'] != 'PdChaMoveZone':
            continue
        m = d['fields']['v'][1]
        if pending_portal:
            inst, frm, t = pending_portal
            mzb = bytes.fromhex(e['hex'])
            portals['0x%08X' % inst] = dict(inst=inst, from_map=frm, to_map=m, request_t=t, move_zone_t=e['t'],
                                            source='capture', move_zone_hex=e['hex'],
                                            # per-session values inside PdChaMoveZone (kept as captured):
                                            # +28 u32 = player id (= the session's character id, CONFIRMED)
                                            # +24 u32 = field [2] (per session / map group, meaning UNKNOWN)
                                            player_id=struct.unpack_from('<I', mzb, 28)[0], player_id_offset=28,
                                            field2=struct.unpack_from('<I', mzb, 24)[0],
                                            pos=[round(x, 3) for x in struct.unpack_from('<3f', mzb, 36)])
            pending_portal = None
        cur_map = m
        if str(m) in zones:
            continue
        ents, after = [], []
        end_t = None
        for e2, d2 in pk[i + 1:]:
            if e2['cls'] == 'PrAchvInit':
                end_t = e2['t']; break
            if e2['dir'] != 'S2C':
                continue
            if e2['cls'] in KIND:
                x = describe(e2['cls'], d2['fields']['v'])
                x.update(cls=e2['cls'], t=e2['t'], len=e2['len'], source='capture', hex=e2['hex'])
                ents.append(x)
            elif e2['cls'] in AFTER:
                after.append(dict(cls=e2['cls'], t=e2['t'], len=e2['len'], source='capture', hex=e2['hex']))
        zones[str(m)] = dict(zone_key=bytes.fromhex(e['hex'])[4:20].hex(), conn=conn, move_zone_t=e['t'],
                             end_t=end_t, entities=ents, after_entities=after)

    # GameDb check of the entity kinds (T1 set) — placement stays capture-only
    all_ents = [x for z in zones.values() for x in z['entities']]
    for table in sorted({x['table'] for x in all_ents if x['table']}):
        ids = table_ids(table)
        for x in all_ents:
            if x['table'] == table:
                x['in_t1_gamedb'] = x['table_id'] in ids
    for z in zones.values():
        z['gamedb_checked'] = {t: sorted({x['table_id'] for x in z['entities'] if x['table'] == t and x['in_t1_gamedb']})
                               for t in sorted({x['table'] for x in z['entities'] if x['table']})}

    doc = dict(source=os.path.relpath(session, ROOT).replace(os.sep, '/'), events_sha256=sha,
               note='T1-1 real-server map-entry packets, ORIGINAL bytes. LOCAL ONLY. '
                    'kind/table_id: checkable in T1 GameDb; inst/pos/other fields and portal targets: capture only.',
               zones=zones, portals=portals)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    json.dump(doc, open(out, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    from collections import Counter
    for m, z in zones.items():
        print('zone %s (conn c%d, t %d..%s): %s, after: %s' % (
            m, z['conn'], z['move_zone_t'], z['end_t'], dict(Counter(x['cls'] for x in z['entities'])),
            dict(Counter(x['cls'] for x in z['after_entities']))))
    for k, p in portals.items():
        print('portal %s: map %s -> %s (request t %d, PdChaMoveZone t %d, %d B)' % (
            k, p['from_map'], p['to_map'], p['request_t'], p['move_zone_t'], len(p['move_zone_hex']) // 2))
    print('missing in T1 GameDb:', [x['table_id'] for x in all_ents if x.get('in_t1_gamedb') is False] or 'none')
    print('events sha256:', sha)
    print('->', out)


if __name__ == '__main__':
    main()
