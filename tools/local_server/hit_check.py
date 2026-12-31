"""rebuild every captured T1 monster -> player hit record (PdStatArchive, player 2303) with messages.pd_stat_archive_hit_taken
-> (identical, different, examples). Used by ep_selftest part19."""
import json, os, sys, collections
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import messages as M
NET = os.path.join(HERE, '..', '..', 'analysis', 'net')
SESSIONS = ['T1-20261003-181707', 'T1-20261003-201302', 'T1-20261004-013539']


def check(player=2303):
    ok, bad, kinds = 0, [], collections.Counter()
    for s in SESSIONS:
        dp, ep = os.path.join(NET, s, 'decoded.jsonl'), os.path.join(NET, s, 'events.jsonl')
        if not (os.path.exists(dp) and os.path.exists(ep)):
            continue
        raw = collections.defaultdict(list)
        for l in open(ep, encoding='utf-8'):
            if '"PdStatArchive"' in l:
                e = json.loads(l); raw[e['t']].append(bytes.fromhex(e['hex']))
        for l in open(dp, encoding='utf-8'):
            if '"PdStatArchive"' not in l:
                continue
            e = json.loads(l); v = (e.get('fields') or {}).get('v')
            if not v or v[0] != M.HIT_MASK.hex() or v[2] != player:
                continue
            hp, hit_ms, f103, _, change, _, _, kind = v[3:11]
            rest, a, b, i = v[11:], None, None, 0
            if kind & 1:
                a = rest[i]; i += 1
            if kind & 2:
                b = rest[i]; i += 1
            c = -1
            if kind & 0x20:
                c = rest[i]; i += 1
            mine = M.pd_stat_archive_hit_taken(player, hp, hit_ms, change, kind, rest[i], rest[i + 2], a, b, rest[i + 3], f103, c)
            kinds[kind] += 1
            if mine in raw[e['t']]:
                ok += 1
            else:
                bad.append((s, e['t'], v))
    return ok, bad, kinds


if __name__ == '__main__':
    ok, bad, kinds = check()
    print('identical %d, different %d, kinds %s' % (ok, len(bad), dict(kinds)))
    for x in bad[:5]:
        print(x)
