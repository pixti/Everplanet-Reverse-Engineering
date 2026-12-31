"""Compare two collision_probe_detail.py runs (K vs T1) stage by stage - analysis/reports/collision-k-vs-t1.md.

  python tools/collision/probe_compare.py --k analysis/trace/k-collision-detail-*.jsonl --t1 analysis/trace/t1-collision-detail-*.jsonl
         [--report analysis/reports/collision-k-vs-t1.md]   (rewrites only the block between the RESULTS markers)

Per run (only the intervals where the player walked: ground.horizontal calls > 0):
  stage chain   gather (MapEntity) -> prop sweep -> bbox (= BvTree calls) -> BvTree triangles -> triangle sweep -> hit
                -> horizontal sweep result type 5 -> groundStep blocked -> slideStep -> stop -> Physics position
  WeaponShop00  the MapEntity whose bbox (+0x98) matches the shop (map 259 MoProp (122.36, 56.40), '$block' AABB
                x 117.68..126.14, y 51.48..60.11) - its node pointers, node count, collision-off byte;
                whether those nodes appear in the horizontal sweep samples (= gathered for the move)
  positions     Physics positions inside the shop AABB (the client let the player in)
Verdict (A..E of the request) from the numbers only; a stage with no data is reported as such.
"""
import argparse, collections, glob, json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
SHOP_POS = (122.36, 56.40)
SHOP_AABB = ((117.675, 51.476), (126.142, 60.112))
def rel(p):
    try:
        return os.path.relpath(p, ROOT)
    except ValueError:
        return p


BEGIN, END = '<!-- RESULTS (tools/collision/probe_compare.py) -->', '<!-- /RESULTS -->'


def load(path):
    head, stats, mod = None, [], None
    for line in open(path, encoding='utf-8'):
        try:
            e = json.loads(line)
        except ValueError:
            continue
        if e.get('ev') == 'probe':
            head = e
        elif e.get('ev') == 'module':
            mod = e.get('path')
        elif e.get('ev') == 'stats':
            stats.append(e['s'])
    return head, mod, stats


def inside_shop(p, pad=0.0):
    (x0, y0), (x1, y1) = SHOP_AABB
    return p and x0 - pad <= p[0] <= x1 + pad and y0 - pad <= p[1] <= y1 + pad


def summarize(path):
    head, mod, stats = load(path)
    act = [s for s in stats if s['sweep'].get('ground.horizontal', {}).get('calls', 0) > 0]
    T = collections.Counter()
    types = collections.Counter(); site_types = collections.defaultdict(collections.Counter)
    shop_ents, samples, pos, ents_seen = {}, [], [], 0
    for s in act:
        for site, v in s['sweep'].items():
            T['sweep.%s.calls' % site] += v['calls']; T['sweep.%s.hit' % site] += v['hit']
            for t, n in v.get('types', {}).items():
                site_types[site][int(t)] += n
        for k in ('prop', 'bvtree', 'tri', 'step', 'slide', 'walk', 'gather'):
            for kk, vv in s.get(k, {}).items():
                T['%s.%s' % (k, kk)] += vv
        for ptr, e in s.get('entities', {}).items():
            ents_seen += 1
            bb = e['bbox']
            cx, cy = (bb[0] + bb[3]) / 2, (bb[1] + bb[4]) / 2
            if abs(cx - SHOP_POS[0]) < 3 and abs(cy - SHOP_POS[1]) < 3 and bb[3] - bb[0] > 4:
                shop_ents[ptr] = e
        samples += s.get('samples', [])
        for x in s.get('samples', []):
            for m in x.get('node_tf', []):
                T['node_tf.identity' if (m[3] == 0 and m[7] == 0 and m[11] == 0) else 'node_tf.placed'] += 1
        if s.get('pos'):
            pos.append(s['pos'])
    shop_nodes = set(n for e in shop_ents.values() for n in e.get('node_ptr', []))
    shop_samples = [x for x in samples if shop_nodes & set(x.get('node_ptr', []))]
    return dict(path=path, head=head, module=mod, intervals=len(stats), active=len(act), T=T, site_types=site_types,
                shop_ents=shop_ents, shop_nodes=shop_nodes, samples=samples, shop_samples=shop_samples,
                pos_inside=sum(1 for p in pos if inside_shop(p)), pos_n=len(pos), entities_seen=ents_seen)


def chain(r):
    """[(stage, value)] in pipeline order for the comparison table."""
    T, st = r['T'], r['site_types'].get('ground.horizontal', {})
    return [
        ('walking intervals (2 s) used', r['active']),
        ('1 horizontal sweep calls', T['sweep.ground.horizontal.calls']),
        ('2 horizontal sweep hits (all types)', T['sweep.ground.horizontal.hit']),
        ('3 horizontal hit types', dict(sorted(st.items())) or '-'),
        ('   down sweep calls / hits', '%d / %d' % (T['sweep.ground.down.calls'], T['sweep.ground.down.hit'])),
        ('4 MapEntity gathered (filter calls) / collision-off', '%d / %d' % (T['gather.calls'], T['gather.off'])),
        ('5 WeaponShop00 entity seen (bbox match)', '%d (nodes %s, off %s)' % (
            len(r['shop_ents']), sorted(set(e['nodes'] for e in r['shop_ents'].values())) or '-',
            sorted(set(e['off'] for e in r['shop_ents'].values())) or '-')),
        ('6 WeaponShop00 nodes in horizontal-sweep samples', '%d of %d samples' % (len(r['shop_samples']), len(r['samples']))),
        ('6b gathered node world matrix (+0x8c): identity / placed', '%d / %d' % (T['node_tf.identity'], T['node_tf.placed'])),
        ('7 prop sweep calls / hits', '%d / %d' % (T['prop.calls'], T['prop.hits'])),
        ('8 BvTree calls (= nodes past the bbox test) / with 0 tris', '%d / %d' % (T['bvtree.calls'], T['bvtree.zero'])),
        ('9 BvTree triangles', T['bvtree.tris']),
        ('10 triangle sweeps / hits', '%d / %d' % (T['tri.calls'], T['tri.hits'])),
        ('11 horizontal result type 5 (prop)', st.get(5, 0)),
        ('12 groundStep calls / blocked (AL 0)', '%d / %d' % (T['step.calls'], T['step.blocked'])),
        ('13 slideStep calls / ok', '%d / %d' % (T['slide.calls'], T['slide.ok'])),
        ('14 walkGround stopped', T['walk.stopped']),
        ('15 Physics positions inside the shop AABB', '%d of %d' % (r['pos_inside'], r['pos_n'])),
    ]


def first_zero(r):
    T, st = r['T'], r['site_types'].get('ground.horizontal', {})
    order = [('horizontal sweep', T['sweep.ground.horizontal.calls']), ('WeaponShop00 gathered', len(r['shop_ents'])),
             ('prop sweep', T['prop.calls']), ('bbox -> BvTree', T['bvtree.calls']), ('BvTree triangles', T['bvtree.tris']),
             ('triangle sweep', T['tri.calls']), ('triangle hit', T['tri.hits']), ('prop result (type 5)', st.get(5, 0)),
             ('groundStep blocked', T['step.blocked'])]
    for name, v in order:
        if not v:
            return name
    return None


def verdict(k, t):
    if not k['active'] or not t['active']:
        return 'NO DATA: %s run has no walking interval' % ('K' if not k['active'] else 'T1')
    k5, t5 = k['site_types'].get('ground.horizontal', {}).get(5, 0), t['site_types'].get('ground.horizontal', {}).get(5, 0)
    kz, tz = first_zero(k), first_zero(t)
    if k['shop_ents'] and t['shop_ents'] and not k5 and not t5:
        return 'A: both gather WeaponShop00, neither gets a horizontal prop hit (K stops at "%s", T1 at "%s")' % (kz, tz)
    if t5 and not k5:
        if kz and kz != tz:
            return 'D (B): T1 gets prop hits, K first drops to 0 at "%s" (T1: %s)' % (kz, tz or 'no zero stage')
        return 'B: T1 gets horizontal prop hits, K does not'
    if t5 and k5:
        if k['pos_inside'] and not t['pos_inside']:
            return 'E: both get prop hits, but only K ends inside the shop -> compare the result struct / position write'
        return 'C: both get horizontal prop hits -> compare what the step does with them (blocked / slide / stop)'
    if k5 and not t5:
        return 'K gets prop hits, T1 does not (unexpected; check the T1 run conditions)'
    return 'neither gets prop hits and the shop was not gathered in both -> check the test position (K "%s", T1 "%s")' % (kz, tz)


def table(k, t):
    rows = ['| 단계 | K | T1 |', '|---|---|---|']
    for (name, kv), (_, tv) in zip(chain(k), chain(t)):
        rows.append('| %s | %s | %s |' % (name, kv, tv))
    return '\n'.join(rows)


def sample_lines(r, n=2):
    out = []
    for x in (r['shop_samples'] or r['samples'])[:n]:
        out.append('- start %s move %s r %.2f h %.2f flag %s | nodes %d (shop %s) | prop %d bvt-tris %d tri %d/%d | hit %s type %s t %.3f out %s | '
                   'groundStep %s Physics %s -> %s' % (
                       x.get('start'), x.get('move'), x.get('r', 0), x.get('h', 0), x.get('flag'), x.get('nodes', 0),
                       bool(set(x.get('node_ptr', [])) & r['shop_nodes']), x.get('prop_calls', 0), x.get('bvt_tris', 0),
                       x.get('tri_calls', 0), x.get('tri_hits', 0), x.get('hit'), x.get('type'), x.get('t') or 0, x.get('out'),
                       x.get('step_ret'), x.get('phys_before'), x.get('phys_after')))
        for m in x.get('node_tf', [])[:6]:
            out.append('  - node world matrix (+0x8c) %s' % m)
    return '\n'.join(out) or '- (샘플 없음)'


def report(k, t):
    def shop(r):
        if not r['shop_ents']:
            return '- WeaponShop00 MapEntity: 기록 없음'
        return '\n'.join('- entity %s bbox %s nodes %d off %s bbox_unset %s node_ptr %s' % (
            p, e['bbox'], e['nodes'], e['off'], e.get('bbox_unset'), e.get('node_ptr')) for p, e in list(r['shop_ents'].items())[:3])
    return '\n'.join([
        BEGIN,
        '', '### 실행 파일', '- K : `%s` (exe %s, 간격 %d, 걷기 %d)' % (rel(k['path']), k['module'], k['intervals'], k['active']),
        '- T1: `%s` (exe %s, 간격 %d, 걷기 %d)' % (rel(t['path']), t['module'], t['intervals'], t['active']),
        '', '### 단계별 수치 (걷기 구간 합계)', table(k, t),
        '', '### 처음 0 이 되는 단계', '- K : %s' % (first_zero(k) or '없음 (모든 단계 > 0)'), '- T1: %s' % (first_zero(t) or '없음 (모든 단계 > 0)'),
        '', '### WeaponShop00 MapEntity', '**K**', shop(k), '', '**T1**', shop(t),
        '', '### 수평 sweep 샘플 (입력 → 노드 → BvTree → 삼각형 → 결과 → groundStep → Physics 위치)', '**K**', sample_lines(k), '', '**T1**', sample_lines(t),
        '', '### 판정 (수치 기준)', '- ' + verdict(k, t), '', END])


def main():
    try:
        sys.stdout.reconfigure(encoding='utf-8')
    except Exception:
        pass
    ap = argparse.ArgumentParser()
    ap.add_argument('--k', required=True)
    ap.add_argument('--t1', required=True)
    ap.add_argument('--report', default=os.path.join(ROOT, 'analysis', 'reports', 'collision-k-vs-t1.md'))
    a = ap.parse_args()
    pick = lambda p: sorted(glob.glob(p))[-1] if any(c in p for c in '*?') else p
    k, t = summarize(pick(a.k)), summarize(pick(a.t1))
    block = report(k, t)
    print(block)
    if a.report and os.path.exists(a.report):
        text = open(a.report, encoding='utf-8').read()
        if BEGIN in text and END in text:
            text = text[:text.index(BEGIN)] + block + text[text.index(END) + len(END):]
            open(a.report, 'w', encoding='utf-8').write(text)
            print('\n-> results written into %s' % rel(a.report))


if __name__ == '__main__':
    main()
