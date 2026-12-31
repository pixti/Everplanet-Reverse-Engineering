"""HP of every monster in the zone fixtures, as the T1 real server stated it in the captured PcMonsterAppear.

For each monster entity of fixtures/T1-*-zones.json the identical captured packet (same capture time and bytes) is
looked up in its session's events.jsonl, and field [8] of the ORIGINAL-reader decode of that packet (decoded.jsonl,
same index) is taken as the monster's HP. [8] = HP is CONFIRMED: every captured PuCharUseSkill_Dd answer
(PdStatArchive of the target) starts from this value and subtracts the client's damage (32/32, T1-1 T1-2 T1-4), and
the Monster Catalog HP formula matches it 663/667.
Map spawn regenTime (Map Catalog monster point of the predicted instance) is recorded next to it; the T1 respawn
delays observed after a kill agree with it (257: 5000 ms <-> 5.0-6.0 s, 260: 7000 ms <-> 7.2-7.6 s, 258: 10000 ms <->
no respawn within 9 s). Maps without an instance rule (261, 262) get regen None (UNKNOWN).

Output: fixtures/T1-monster-hp.json   {zone file: {map: {"0x7010xxxx": {monster, hp, regen_ms}}}}
usage:  python tools/local_server/extract_t1_monster_hp.py
"""
import json, os

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
ZONE_FILES = ['T1-1-zones.json', 'T1-2-zones.json', 'T1-4-zones.json', 'T1-3-zones.json']
OUT = os.path.join(HERE, 'fixtures', 'T1-monster-hp.json')


def main():
    maps = {m['map_id_numeric']: m for m in json.load(open(os.path.join(ROOT, 'analysis', 'catalog', 'map-catalog.json'),
                                                           encoding='utf-8'))['maps'] if m.get('map_id_numeric')}
    regen = {}
    for m in maps.values():
        for p in m['objects'].get('monster_points') or []:
            if p.get('predicted_t1_instance'):
                regen[int(p['predicted_t1_instance'], 16)] = int(p['raw_attrs']['regenTime']) if p['raw_attrs'].get('regenTime') else None
    out, stats = {}, dict(monsters=0, hp_found=0, regen_known=0)
    for zf in ZONE_FILES:
        z = json.load(open(os.path.join(HERE, 'fixtures', zf), encoding='utf-8'))
        sess = os.path.join(ROOT, z['source'])
        raw = [e for e in map(json.loads, open(os.path.join(sess, 'events.jsonl'), encoding='utf-8')) if e.get('ev') == 'pkt']
        dec = [e for e in map(json.loads, open(os.path.join(sess, 'decoded.jsonl'), encoding='utf-8')) if e.get('ev') == 'pkt']
        assert len(raw) == len(dec)
        idx = {(e['t'], e['hex']): i for i, e in enumerate(raw) if e['cls'] == 'PcMonsterAppear'}
        out[zf] = {}
        for m, zone in z['zones'].items():
            for x in zone['entities']:
                if x['kind'] != 'monster':
                    continue
                stats['monsters'] += 1
                i = idx.get((x['t'], x['hex']))
                v = (dec[i].get('fields') or {}).get('v') if i is not None else None
                hp = v[8] if v and len(v) > 8 and isinstance(v[8], int) else None
                stats['hp_found'] += hp is not None
                rg = regen.get(x['inst'])
                stats['regen_known'] += rg is not None
                out[zf].setdefault(m, {})['0x%08X' % x['inst']] = dict(monster=x['table_id'], hp=hp, regen_ms=rg)
    json.dump(dict(note='HP = PcMonsterAppear field [8] of the captured packet (original-reader decode); regen_ms = Map '
                        'Catalog regenTime of the predicted instance (None = no instance rule, UNKNOWN). LOCAL ONLY.',
                   stats=stats, zones=out), open(OUT, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print(stats, '->', OUT)


if __name__ == '__main__':
    main()
