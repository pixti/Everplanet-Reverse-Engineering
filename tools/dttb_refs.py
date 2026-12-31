"""Resolve which table each runtime id->record map (the 26 hash_map globals seen by
tools/dttb_emu.py as {"ref": G, "id": N}) belongs to, by matching the looked-up ids
against every table's id set.  Input/Output: analysis/dttb-json/*.json.

    python tools/dttb_refs.py        # prints global -> table (hit ratio) and who references it
"""
import json, os, glob, collections

D = 'analysis/dttb-json'

def walk(v, path, out):
    if isinstance(v, dict):
        if 'ref' in v:
            out.append((path, v['ref'], v['id']))
        for k, x in v.items():
            walk(x, path + ('.' + k if k not in ('v',) else ''), out)
    elif isinstance(v, list):
        for x in v:
            walk(x, path, out)

def load():
    tabs = {}
    for p in glob.glob(os.path.join(D, '*.json')):
        tabs[os.path.basename(p)[:-5]] = json.load(open(p, encoding='utf-8'))
    return tabs

def resolve(tabs):
    ids = {t: {r['id'] for r in rows} for t, rows in tabs.items()}
    refs = collections.defaultdict(list)      # G -> [(table, field, id)]
    for t, rows in tabs.items():
        for r in rows:
            for k, v in r.items():
                if k.startswith('b'):
                    out = []; walk(v, k, out)
                    for path, g, i in out:
                        refs[g].append((t, path, i))
    result = {}
    for g, lst in refs.items():
        vals = [i for _, _, i in lst if isinstance(i, int)]
        best = max(ids, key=lambda t: sum(1 for i in vals if i in ids[t]))
        hit = sum(1 for i in vals if i in ids[best])
        users = collections.Counter('%s.%s' % (t, p) for t, p, _ in lst)
        result[g] = dict(table=best if hit else None, hit=hit, total=len(vals), users=users)
    return result

if __name__ == '__main__':
    for g, r in sorted(resolve(load()).items(), key=lambda kv: -kv[1]['total']):
        print('%s -> %-20s %5d/%-5d  used by %s' % (g, r['table'], r['hit'], r['total'],
              ', '.join('%s(%d)' % kv for kv in r['users'].most_common(6))))
