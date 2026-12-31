"""For a C2S class, print each occurrence in T1/T2 captures with the S2C packets that follow within a window.

python tools/c2s_followers.py PuCharUseSkill_Buff [--win 1.5] [--set T1] [--max 20] [--hex]
"""
import json, glob, os, sys, argparse

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ap = argparse.ArgumentParser()
ap.add_argument('cls'); ap.add_argument('--win', type=float, default=1.5); ap.add_argument('--set', default='T1')
ap.add_argument('--max', type=int, default=20); ap.add_argument('--hex', action='store_true')
ap.add_argument('--skip', default='PqSyncTick,PrSyncTick,PdChaPosNotify,PdIntelIdlePathMove,PuChaPosNotify,PuLeaveLog_Position,PdNpcIdlePathMove')
a = ap.parse_args()
skip = set(a.skip.split(','))
shown = 0
for d in sorted(glob.glob(os.path.join(ROOT, 'analysis/net/%s-*' % a.set))):
    f = os.path.join(d, 'decoded.jsonl')
    if not os.path.exists(f):
        continue
    pk = []
    with open(f, encoding='utf-8', errors='replace') as fh:
        for line in fh:
            if '"ev": "pkt"' in line:
                pk.append(json.loads(line))
    for i, p in enumerate(pk):
        if p['dir'] != 'C2S' or p['cls'] != a.cls:
            continue
        print('== %s t %.2f  %s' % (os.path.basename(d), p['wall'], json.dumps(p['fields'].get('v'), ensure_ascii=False)[:300]))
        for q in pk[i + 1:]:
            if q['wall'] - p['wall'] > a.win:
                break
            if q['cls'] in skip:
                continue
            v = json.dumps(q['fields'].get('v'), ensure_ascii=False)[:260]
            print('   %+.2f %s %-28s %s%s' % (q['wall'] - p['wall'], q['dir'], q['cls'], v, ('  hex ' + q.get('hex', '')) if a.hex else ''))
        shown += 1
        if shown >= a.max:
            sys.exit()
