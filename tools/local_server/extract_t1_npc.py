"""Extract the NPC dialog responses of the T1 real-server captures into fixtures/T1-npc.json.

Read-only on the captures (events.jsonl opened for reading, sha256 recorded).
For every NPC instance that was greeted (PuNpcInteractHello) the server's PdNpcInteractResponse is
stored as ORIGINAL bytes. Sources in priority order: T1-1 (the character localhost replays), then T1-2.
Responses for the same NPC are identical within a session; across sessions NPC 0x70101002 differs in
field [2] only (T1-1: 0, T1-2: -1, meaning UNKNOWN) -> the higher-priority capture is used, the other
variant is listed for reference. The NPC table id comes from the zone fixtures (PdNpcAppear).

LOCAL ONLY (derived from real-server captures).

usage:  python tools/local_server/extract_t1_npc.py            (T1-1, T1-2 -> fixtures/T1-npc.json)
        python tools/local_server/extract_t1_npc.py extra      (T1-3, T1-4 -> fixtures/T1-npc-extra.json; NPCs of
                                                                 fixtures/T1-npc.json keep priority in profile_t1)
"""
import hashlib, json, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
SESSIONS = [('T1-1', 'analysis/net/T1-20260929-030325'), ('T1-2', 'analysis/net/T1-20260929-221218')]
ZONES = [os.path.join(HERE, 'fixtures', f) for f in ('T1-1-zones.json', 'T1-2-zones.json')]
OUT = os.path.join(HERE, 'fixtures', 'T1-npc.json')
EXTRA_SESSIONS = [('T1-4', 'analysis/net/T1-20260930-125822'), ('T1-3', 'analysis/net/T1-20260929-224433')]
EXTRA_ZONES = [os.path.join(HERE, 'fixtures', f) for f in ('T1-1-zones.json', 'T1-2-zones.json', 'T1-4-zones.json', 'T1-3-zones.json')]
EXTRA_OUT = os.path.join(HERE, 'fixtures', 'T1-npc-extra.json')


def main():
    global SESSIONS, ZONES, OUT
    if len(sys.argv) > 1 and sys.argv[1] == 'extra':
        SESSIONS, ZONES, OUT = EXTRA_SESSIONS, EXTRA_ZONES, EXTRA_OUT
    npc_table = {}
    for z in ZONES:
        if os.path.exists(z):
            for m, zone in json.load(open(z, encoding='utf-8'))['zones'].items():
                for x in zone['entities']:
                    if x['kind'] == 'npc':
                        npc_table.setdefault(x['inst'], (x['table_id'], int(m)))
    npcs, sources = {}, {}
    for tag, rel in SESSIONS:
        src = os.path.join(ROOT, rel, 'events.jsonl')
        sources[tag] = dict(session=rel, events_sha256=hashlib.sha256(open(src, 'rb').read()).hexdigest())
        for l in open(src, encoding='utf-8'):
            e = json.loads(l)
            if e.get('ev') != 'pkt' or e['cls'] != 'PdNpcInteractResponse':
                continue
            b = bytes.fromhex(e['hex'])
            inst = int.from_bytes(b[8:12], 'little')                 # field [1] = NPC instance
            key = '0x%08X' % inst
            rec = npcs.setdefault(key, dict(inst=inst, npc_id=npc_table.get(inst, (None, None))[0],
                                            map=npc_table.get(inst, (None, None))[1], response_hex=None,
                                            source=None, t=None, variants=[]))
            if rec['response_hex'] is None:
                rec.update(response_hex=e['hex'], source=tag, t=e['t'], len=len(b))
            elif e['hex'] != rec['response_hex'] and all(v['hex'] != e['hex'] for v in rec['variants']):
                base = bytes.fromhex(rec['response_hex'])
                diff = [i for i in range(max(len(b), len(base))) if b[i:i + 1] != base[i:i + 1]]
                rec['variants'].append(dict(source=tag, t=e['t'], differs_at=diff, hex=e['hex']))
    json.dump(dict(sources=sources, note='T1 real-server PdNpcInteractResponse, ORIGINAL bytes. LOCAL ONLY.',
                   npcs=npcs), open(OUT, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    for k, r in sorted(npcs.items()):
        print('%s npc %s map %s: %d B from %s%s' % (k, r['npc_id'], r['map'], r['len'], r['source'],
              ''.join(' | variant %s differs at %s' % (v['source'], v['differs_at']) for v in r['variants'])))
    print('->', OUT)


if __name__ == '__main__':
    main()
