"""All buff elements (PdStatArchive mask ..0202..) in T1 captures: buff id, name, duration, on/off timeline.
python tools/t1_buffs.py [--player-only] [--id BUFF]"""
import json, glob, os, collections, sys
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
B = {r['id']: r for r in json.load(open(os.path.join(ROOT, 'analysis/dttb-json/BuffTable.json'), encoding='utf-8'))}
want = int(sys.argv[sys.argv.index('--id') + 1]) if '--id' in sys.argv else None
seen = collections.defaultdict(list)
for f in sorted(glob.glob(os.path.join(ROOT, 'analysis/net/T1-*/decoded.jsonl'))):
    s = os.path.basename(os.path.dirname(f))
    for line in open(f, encoding='utf-8'):
        if '"PdStatArchive"' not in line or '0202000000' not in line:
            continue
        p = json.loads(line)
        v = p.get('fields', {}).get('v')
        if not v or v[0] != "000000000000000000000202000000":
            continue
        n, i = v[3], 4
        for k in range(n):
            ser = v[i]; bid = v[i + 1]['id'] if isinstance(v[i + 1], dict) else v[i + 1]
            on, tick = v[i + 5], v[i + 6]
            seen[bid].append((s[3:], round(p['wall'], 2), v[2], ser, on, tick))
            i += 10
for bid, l in sorted(seen.items()):
    if want and bid != want:
        continue
    r = B.get(bid, {})
    print(bid, r.get('b4'), '|', (r.get('b5') or '')[:50], '| dur', r.get('b12'), 'tick', r.get('b13'), '| n', len(l))
    for e in (l if want else l[:3]):
        print('    ', e)
