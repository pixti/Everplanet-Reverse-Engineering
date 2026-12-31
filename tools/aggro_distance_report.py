"""Aggro distances per monster from the real-server case files (analysis/world/aggro/aggro-cases-<set>.json, made by
tools/aggro_cases.py). All distances in WORLD units (packet units / 4; PuChaPosNotify u16 / 100). Separates:
  detection  = unprovoked alerts: player-monster distance at the alert (+ the closest approach before it, how long the
               player had been within 12.5 before the alert)
  near-miss  = idle aggressive candidates that came close and did NOT alert (negatives)
  release    = state 6 (leash) on an engaged monster: player-monster and monster-home distances
  chase      = PcIntelMoveApproach range field (packet units / 4 -> world) = approach stop distance
Every set is a fan / third-party server (T1, T2 Thai free servers, T3 community server): their rules are THEIR
implementations, not the 2017 original. Output: printed tables + analysis/world/aggro/distance-report.json

python tools/aggro_distance_report.py
"""
import json, os, statistics, collections

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
AG = os.path.join(ROOT, 'analysis', 'world', 'aggro')
NAMES = {}
for line in open(os.path.join(ROOT, 'analysis', 'dttb-csv', 'ids.tsv'), encoding='utf-8'):
    p = line.rstrip('\n').split('\t')
    if len(p) >= 3 and p[1] == 'MonsterTable':
        NAMES[int(p[0])] = p[2]


def q(v):
    v = sorted(v)
    if not v:
        return None
    pick = lambda f: v[min(len(v) - 1, int(f * (len(v) - 1) + 0.5))]
    return dict(n=len(v), min=v[0], p25=pick(0.25), med=pick(0.5), p75=pick(0.75), max=v[-1])


def main():
    out = {}
    for s in ('T1', 'T2', 'T3'):
        f = os.path.join(AG, 'aggro-cases-%s.json' % s)
        if not os.path.exists(f):
            continue
        d = json.load(open(f, encoding='utf-8'))
        det, near, rel, rng, first = collections.defaultdict(list), collections.defaultdict(list), [], [], {}
        why = collections.Counter()
        for sess, x in d.items():
            for a in x['alerts']:
                why[a['why']] += 1
                if a['why'] != 'unprovoked':
                    continue
                key = (sess, a['inst'])
                det[a['monster']].append(dict(dist=a['dist'], closest=a.get('closest_before'), inside=a.get('inside_s'),
                                              dz=a.get('dz'), dl=a.get('dlevel'), b11=a.get('b11'), walls=a.get('walls'),
                                              first=key not in first))
                first[key] = 1
            for n in x['negatives']:
                near[n['monster']].append(dict(min=n['min_dist'], dz=n.get('dz'), b11=n.get('b11')))
            rel += [r for r in x['releases']]
            rng += [c['range'] / 4.0 for c in x['chase'] if c.get('range')]
        print('\n==== %s  alerts by cause %s' % (s, dict(why)))
        print('  detection (unprovoked alerts, world units): monster | n | first-per-instance dist quartiles | all dist quartiles | dz med | level diff range | b11')
        rows = []
        for m, L in sorted(det.items(), key=lambda kv: -len(kv[1])):
            fd = [e['dist'] for e in L if e['first']]
            dl = [e['dl'] for e in L if e['dl'] is not None]
            dz = [abs(e['dz']) for e in L if e['dz'] is not None]
            r = dict(monster=m, name=NAMES.get(m), n=len(L), first=q(fd), all=q([e['dist'] for e in L]),
                     dz_med=statistics.median(dz) if dz else None, dlevel=[min(dl), max(dl)] if dl else None,
                     b11=L[0]['b11'], inside_s=q([e['inside'] for e in L if e['inside'] is not None]))
            rows.append(r)
            print('  %d %-10s n%3d | first %s | all %s | dz %s | dl %s | b11 %s' % (
                m, (NAMES.get(m) or '')[:10], len(L), _fmt(r['first']), _fmt(r['all']),
                '%.1f' % r['dz_med'] if r['dz_med'] is not None else '-', r['dlevel'], r['b11']))
        print('  near-miss (idle candidates close, no alert): monster | n | min distance quartiles')
        nm = []
        for m, L in sorted(near.items(), key=lambda kv: -len(kv[1])):
            r = dict(monster=m, name=NAMES.get(m), n=len(L), min=q([e['min'] for e in L]), b11=L[0]['b11'])
            nm.append(r)
            print('  %d %-10s n%3d | %s | b11 %s' % (m, (NAMES.get(m) or '')[:10], len(L), _fmt(r['min']), r['b11']))
        rq = dict(d_player=q([r['d_player'] for r in rel]), d_home=q([r['d_home'] for r in rel if r.get('d_home') is not None]),
                  chase_s=q([r['chase_s'] for r in rel if r.get('chase_s') is not None]))
        print('  release (state 6): player-monster %s | monster-home %s | chase s %s' % (_fmt(rq['d_player']), _fmt(rq['d_home']), _fmt(rq['chase_s'])))
        print('  approach range field (world): %s' % _fmt(q(rng)))
        out[s] = dict(causes=dict(why), detection=rows, near_miss=nm, release=rq, approach_range=q(rng))
    json.dump(out, open(os.path.join(AG, 'distance-report.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)


def _fmt(x):
    if not x:
        return '-'
    return '%.1f/%.1f/%.1f/%.1f/%.1f' % (x['min'], x['p25'], x['med'], x['p75'], x['max'])


if __name__ == '__main__':
    main()
