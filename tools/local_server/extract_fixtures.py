"""Extract the WORLD-SERVER segment of the T2 capture into a local fixture file.
Read-only on the capture (events.jsonl is never written).

World segment = from the client's 2nd connect (the address PrWorldSelect handed out) until
that socket is closed or the capture ends.  Every packet keeps its ORIGINAL plaintext bytes
(hex, exactly as captured) plus t / dir / class.  Nothing is altered here.

The fixture contains character names and account-ish values -> LOCAL ONLY, never quote it in
docs (docs mask these values).

usage:  python tools/local_server/extract_fixtures.py [session_dir] [out_json]
"""
import json, os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SESSION = os.path.join(ROOT, 'analysis', 'net', 'T2-20260928-205605')
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'fixtures', 'T2-world.json')

def main():
    session = sys.argv[1] if len(sys.argv) > 1 else SESSION
    out = sys.argv[2] if len(sys.argv) > 2 else OUT
    ev = [json.loads(l) for l in open(os.path.join(session, 'events.jsonl'), encoding='utf-8')]

    # connect events are logged twice (duplicate hook) -> unique by (t, sock)
    connects = sorted({(e['t'], e['sock']): e for e in ev
                       if e.get('ev') == 'sock' and e.get('fn') == 'connect'}.values(),
                      key=lambda e: e['t'])
    if len(connects) < 2:
        sys.exit('no second (world) connect in capture')
    wc = connects[1]
    close_t = min((e['t'] for e in ev if e.get('ev') == 'sock' and e.get('fn') == 'closesocket'
                   and e.get('sock') == wc['sock'] and e['t'] > wc['t']), default=None)
    port = int(wc['dst'].rsplit(':', 1)[1])

    pk = [e for e in ev if e.get('ev') == 'pkt' and e['t'] >= wc['t']
          and (close_t is None or e['t'] <= close_t)]
    pk.sort(key=lambda e: e['t'])        # stable: keeps capture order within the same ms
    rows = [dict(i=i, t=e['t'], dir=e['dir'], cls=e['cls'], len=e['len'], hex=e['hex'])
            for i, e in enumerate(pk)]
    trunc = [r['i'] for r in rows if len(r['hex']) // 2 != r['len']]

    os.makedirs(os.path.dirname(out), exist_ok=True)
    json.dump(dict(source=os.path.relpath(session, ROOT).replace('\\', '/'),
                   note='T2 capture, world-server segment, ORIGINAL plaintext bytes. LOCAL ONLY.',
                   world_connect_t=wc['t'], world_port=port, world_close_t=close_t,
                   count=len(rows), truncated=trunc, packets=rows),
              open(out, 'w', encoding='utf-8'), ensure_ascii=False, indent=0)
    s2c = sum(r['dir'] == 'S2C' for r in rows)
    print('world connect t=%d port=%d close=%s -> %d packets (S2C %d, C2S %d), truncated %d'
          % (wc['t'], port, close_t, len(rows), s2c, len(rows) - s2c, len(trunc)))
    print('->', out)

if __name__ == '__main__':
    main()
