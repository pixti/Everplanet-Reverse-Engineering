"""Per C2S class: which S2C classes follow within WIN seconds in T1 captures (share of occurrences).
python tools/c2s_response_profile.py [--win 1.0] [cls ...]  -> analysis/net/c2s-response-profile.json"""
import json, glob, os, sys, collections
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
WIN = float(sys.argv[sys.argv.index('--win') + 1]) if '--win' in sys.argv else 1.0
only = [a for a in sys.argv[1:] if a.startswith('P')]
NOISE = {'PqSyncTick', 'PrSyncTick', 'PdChaPosNotify', 'PdIntelIdlePathMove', 'PdNpcIdlePathMove', 'PdChaSnapshots',
         'PcIntelMoveTo', 'PcIntelMoveApproach', 'PdIntelChangeState', 'PcMonsterAppear', 'PcZoRemove', 'PdAchvUpdateMission'}
occ = collections.Counter(); fol = collections.defaultdict(collections.Counter); first = {}
for f in sorted(glob.glob(os.path.join(ROOT, 'analysis/net/T1-*/decoded.jsonl'))):
    pk = [json.loads(l) for l in open(f, encoding='utf-8') if '"ev": "pkt"' in l]
    pk = [p for p in pk if 'cls' in p]
    for i, p in enumerate(pk):
        if p['dir'] != 'C2S' or (only and p['cls'] not in only):
            continue
        occ[p['cls']] += 1
        got = set()
        for q in pk[i + 1:]:
            if q['wall'] - p['wall'] > WIN:
                break
            if q['dir'] == 'C2S':
                if q['cls'] == p['cls']:
                    break
                continue
            if q['cls'] not in NOISE:
                got.add(q['cls'])
        for c in got:
            fol[p['cls']][c] += 1
out = {c: dict(n=occ[c], follow={k: v for k, v in fol[c].most_common()}) for c in sorted(occ)}
if not only:
    json.dump(out, open(os.path.join(ROOT, 'analysis/net/c2s-response-profile.json'), 'w'), indent=1)
for c in sorted(occ):
    print('%-36s n=%-5d %s' % (c, occ[c], ', '.join('%s %d' % kv for kv in fol[c].most_common(6))))
