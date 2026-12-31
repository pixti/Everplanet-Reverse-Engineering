"""T1 captures: every monster -> player hit (PdStatArchive with the damage record, mask byte12 0x60) with the attacker's
monster id / level (PcMonsterAppear), the preceding PdSkillCast, interval per attacker, and the player's LevelInfo.
usage: python tools/hits_taken.py [session ...]  -> analysis/world/state/hits-taken.json + summary on stdout"""
import json, os, sys, struct, collections
ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
NET = os.path.join(ROOT, 'analysis', 'net')
PLAYER = 2303                     # 히나냥 (all three T1 sessions)
SESS = sys.argv[1:] or ['T1-20261003-181707', 'T1-20261003-201302', 'T1-20261004-013539']

def main():
    out = []
    for s in SESS:
        p = os.path.join(NET, s, 'decoded.jsonl')
        if not os.path.exists(p):
            continue
        mons, last_cast, pid, lvinfo, last_hit = {}, {}, None, {}, {}
        import re
        infos = []                     # (t, LevelInfo dict) from the raw events (decoded.jsonl has no hex)
        for l in open(os.path.join(NET, s, 'events.jsonl'), encoding='utf-8'):
            if '"PuLeaveLog_LevelInfo"' in l:
                e = json.loads(l)
                m = re.search(r"<LNFO ([^/]*)/>", bytes.fromhex(e['hex']).decode('utf-16le', 'ignore'))
                if m:
                    infos.append((e['t'], dict(re.findall(r"(\w+)='([^']*)'", m.group(1)))))
        for l in open(p, encoding='utf-8'):
            e = json.loads(l)
            if e.get('ev') != 'pkt':
                continue
            c, v = e['cls'], (e.get('fields') or {}).get('v')
            if c == 'PcMonsterAppear' and v:
                mons[v[0]] = (v[1], v[7] if len(v) > 7 else None, v)
            elif c == 'PdChaMoveZone' and v:
                pid = v[3] if len(v) > 3 else pid
            elif c == 'PdSkillCast' and v and len(v) > 3:
                last_cast[v[2]] = (e['t'], v[3] & 0xffffffff if isinstance(v[3], int) else v[3])
            elif c == 'PdStatArchive' and v and isinstance(v[0], str) and len(v[0]) == 30 and v[0][24:26] == '60' \
                    and v[0][:2] == '02' and len(v) >= 18 and v[2] == PLAYER:
                hp, f4, f5, f6, real, f8, f9, f10, raw, f12, atk, f14, skill = v[3:16]
                prior = [d for t, d in infos if t <= e['t']]
                lvinfo = prior[-1] if prior else (infos[0][1] if infos else {})
                mon = mons.get(atk)
                prev = last_hit.get(atk)
                last_hit[atk] = e['t']
                out.append(dict(session=s, t=e['t'], player=v[2], hp=hp, f4=f4, f5=f5, f6=f6, real=real, f8=f8, f9=f9,
                                f10=f10, raw=raw, f12=f12, attacker=atk, skill=skill, tail=v[16:],
                                monster=mon[0] if mon else None, mlevel=mon[1] if mon else None,
                                gap_ms=(e['t'] - prev) if prev else None,
                                cast_dt=(e['t'] - last_cast[atk][0]) if atk in last_cast else None,
                                cast_skill=last_cast.get(atk, (0, None))[1],
                                plevel=lvinfo.get('l'), pdef=lvinfo.get('pdef'), pdod=lvinfo.get('pdod'), mhp=lvinfo.get('mhp')))
    dst = os.path.join(ROOT, 'analysis', 'world', 'state', 'hits-taken.json')
    json.dump(out, open(dst, 'w', encoding='utf-8'), indent=0)
    print('%d hits -> %s' % (len(out), dst))
    g = collections.defaultdict(list)
    for h in out:
        g[(h['monster'], h['mlevel'], h['skill'])].append(h)
    for k, hs in sorted(g.items(), key=lambda x: str(x[0])):
        gaps = sorted(h['gap_ms'] for h in hs if h['gap_ms'] and h['gap_ms'] < 6000)
        print('mon %s L%s skill %s n=%d raw %s real %s f4 %s f10 %s f12 %s gaps %s plv %s pdef %s' % (
            k[0], k[1], k[2], len(hs), dict(collections.Counter(h['raw'] for h in hs)),
            dict(collections.Counter(h['real'] for h in hs)), sorted(set(h['f4'] for h in hs)), sorted(set(h['f10'] for h in hs)),
            sorted(set(h['f12'] for h in hs)), gaps[:8], sorted(set(h['plevel'] for h in hs)), sorted(set(h['pdef'] for h in hs))))

if __name__ == '__main__':
    main()
