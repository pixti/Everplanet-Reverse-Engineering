"""Balloon / airship routes (NPC service 9) from the K GameDb AtlasDb, packet forms from T1-20261004-013539
(analysis/world/features/balloon.md):

  AtlasDb  <Stop stopId type(1 in-planet, 2 between planets) mapId posDummy/>   <Line stopId0 stopId1 cost scenePropPath..>
           T1 checks: line 2-3 cost 82 (붙박이 야영지 <-> 에버그린 항구), line 8-9 cost 540 (에버그린 -> 이타카 하늘빛 항구),
           landing = the stop map's MoDummy posDummy (259 stop0 (131.05, 26.35, 3.45), 513 stop1 (75.81, 134.41, 0.38)).
  C PqChaTransport [u32 from stop][u32 to stop]
  S PrChaTransport [20 B 0]
    PdChangeLevel [mask byte12 0x04][0][u32 1][kind 1 money vint -cost]
    PdChaMoveScene [u32 player][u8 from][u8 to][u8 dir]   dir 0 = stopId0 -> stopId1, 2 = the other way (T1 3/3)
  C PuChaMoveSceneProgress [f32 x, y, z][f32 progress] every ~1 s
  S (first progress 1.0) PdChaMoveSceneEnd [u32 player][f32 departure stop position]
    + PdChaMoveZone 62 B to the destination stop, tail [from][to][dir + 1][0][0][0]
  C (in the new map, progress 0 -> 1 again) -> S PdChaMoveSceneEnd [player][destination stop position]
"""
import os, re, struct

HERE = os.path.dirname(os.path.abspath(__file__))
ATLAS = os.path.join(HERE, '..', '..', 'extracted', 'official', 'GameDb', '@kr', 'AtlasDb.bml.xml')
_atlas = None


def atlas():
    """-> (stops {id: dict(type, map_key, dummy)}, lines {(a, b): dict(cost, a, b)})"""
    global _atlas
    if _atlas is None:
        stops, lines = {}, {}
        if os.path.exists(ATLAS):
            s = open(ATLAS, encoding='utf-8').read()
            for m in re.finditer(r'<Stop ([^>]*?)/?>', s):
                a = dict(re.findall(r'(\w+)="([^"]*)"', m.group(1)))
                if 'stopId' in a:
                    stops[int(a['stopId'])] = dict(type=int(a.get('type', 1)), map_key=a.get('mapId'), dummy=a.get('posDummy'),
                                                   opened=a.get('isOpened') == '1')
            for m in re.finditer(r'<Line ([^>]*?)/?>', s):
                a = dict(re.findall(r'(\w+)="([^"]*)"', m.group(1)))
                if 'cost' in a:
                    x, y = int(a['stopId0']), int(a['stopId1'])
                    lines[(x, y)] = dict(cost=int(a['cost']), a=x, b=y)
        _atlas = (stops, lines)
    return _atlas


def route(frm, to):
    """-> dict(cost, dir, line) for a ride frm -> to, or None (no line between the two stops)."""
    stops, lines = atlas()
    ln = lines.get((frm, to)) or lines.get((to, frm))
    if not ln:
        return None
    return dict(cost=ln['cost'], dir=0 if ln['a'] == frm else 2, line=ln)


def stop_target(world, stop_id):
    """-> (map id, (x, y, z)) of a stop: its map's MoDummy posDummy, or (None, None)."""
    st = atlas()[0].get(stop_id)
    if not st:
        return None, None
    m = world.map_by_key(st['map_key'])
    ms = world.map(m) if m is not None else None
    pos = ms.dummy_pos(st['dummy']) if ms else None
    return m, pos
