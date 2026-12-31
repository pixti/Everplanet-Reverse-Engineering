"""Extract every game connection of the T1-1 real-server capture into a local fixture file.
Read-only on the capture (events.jsonl is opened for reading only; its sha256 is recorded).

Connections are split at each S2C PcFirstMessage (the server speaks first on every connection).
Role = first non-sync C2S request: PqLogin -> login, PqWorldMoveIn -> world,
PuChaEnterServer -> game  (analysis/reports/t1-server-state-machine.md §2).
Every packet keeps its ORIGINAL plaintext bytes (hex) + t / dir / class.

The fixture contains account keys, character names, tokens -> LOCAL ONLY, never quote it in docs.

usage:  python tools/local_server/extract_t1_fixtures.py [session_dir] [out_json]
"""
import hashlib, json, os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SESSION = os.path.join(ROOT, 'analysis', 'net', 'T1-20260929-030325')
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'fixtures', 'T1-1.json')
ROLE = {'PqLogin': 'login', 'PqWorldMoveIn': 'world', 'PuChaEnterServer': 'game'}
SYNC = {'PqSyncTick', 'PqSyncDateTime'}


def main():
    session = sys.argv[1] if len(sys.argv) > 1 else SESSION
    out = sys.argv[2] if len(sys.argv) > 2 else OUT
    src = os.path.join(session, 'events.jsonl')
    sha = hashlib.sha256(open(src, 'rb').read()).hexdigest()
    pk = [e for e in map(json.loads, open(src, encoding='utf-8')) if e.get('ev') == 'pkt']

    conns = []
    for e in pk:
        if e['cls'] == 'PcFirstMessage' and e['dir'] == 'S2C':
            conns.append(dict(idx=len(conns), role=None, packets=[]))
        if not conns:
            continue                                    # nothing before the first connection
        c = conns[-1]
        if c['role'] is None and e['dir'] == 'C2S' and e['cls'] not in SYNC:
            c['role'] = ROLE.get(e['cls'], 'unknown')
        c['packets'].append(dict(t=e['t'], dir=e['dir'], cls=e['cls'], len=e['len'], hex=e['hex']))

    trunc = [(c['idx'], i) for c in conns for i, p in enumerate(c['packets'])
             if len(p['hex']) // 2 != p['len']]
    os.makedirs(os.path.dirname(out), exist_ok=True)
    json.dump(dict(source=os.path.relpath(session, ROOT).replace('\\', '/'), events_sha256=sha,
                   note='T1-1 real-server capture, all connections, ORIGINAL plaintext bytes. LOCAL ONLY.',
                   truncated=trunc, connections=conns),
              open(out, 'w', encoding='utf-8'), ensure_ascii=False, indent=0)
    for c in conns:
        s2c = sum(p['dir'] == 'S2C' for p in c['packets'])
        print('c%d %-6s %5d packets (S2C %d, C2S %d)' % (c['idx'], c['role'], len(c['packets']), s2c,
                                                        len(c['packets']) - s2c))
    print('truncated packets:', trunc or 'none')
    print('events sha256:', sha)
    print('->', out)


if __name__ == '__main__':
    main()
