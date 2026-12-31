"""State timeline of a capture session (offline) - player / monster state changes per mark segment.

input : analysis/net/<SET>-<time>/events.jsonl   (tools/nettrace.py run; marks = segments)
output: <session>/state-timeline.md     readable, one section per mark segment
        <session>/state-timeline.jsonl  every state event (machine readable, for later formula work)

What is decoded (layouts CONFIRMED earlier, see analysis/world/state/*.md):
  PdChaMoveZone      [hash][zoneKey 16][u32 map][u32 field2][u32 player][u32 0][f32 x,y,z]  -> map change, player id
  PuChaPosNotify     x,y = u16 / 100 (+17/+19), z = (u16 +21 - 0x8000) / 100                 -> player position
  PdStatArchive      [hash][mask 15][u8][u32 entity] + fields by mask; mask0 0x02 = HP vint, 0x04 = MP vint
                     (other set mask bits are listed as 'bits' - unknown stat fields show up there)
  PdChangeLevel      mask form of messages.pd_change_level: level, exp, SP, vitality, granted / base EXP
  PuCharUseSkill_Dd  skill + per target [inst, HP delta] (messages.dd_archives / dd_delta) = damage the client computed
  PdSkillCast        [hash][mask 15][u8][u32 caster][u32 skill][u32 level?]          -> who used which skill
  PdIntelChangeState [hash][u32 inst][u32 state][u32 0][u32 target]                  -> monster AI state + target
  PcMonsterAppear    world_state.parse_monster_appear (inst, monster, level, hp)
  PcZoRemove         [u32 inst]
  PuLeaveLog_LevelInfo  client stat report (UTF-16 <LNFO .../>): level, max HP/MP, all derived stats, equipment
usage: python tools/state_timeline.py analysis/net/T1-YYYYMMDD-HHMMSS
"""
import collections, csv, json, os, struct, sys
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, os.path.join(HERE, 'local_server')); sys.path.insert(0, HERE)
import messages as M
import world_state as W

STATE = {1: '배회?', 2: '?', 3: '?', 4: '경계', 5: '추격/공격', 6: '귀환', 7: '?', 8: '사망'}   # from monster-move-analysis (4/5/6/8 LIKELY)


def names():
    out = collections.defaultdict(dict)
    with open(os.path.join(ROOT, 'analysis', 'dttb-csv', 'ids.tsv'), encoding='utf-8') as f:
        for row in csv.reader(f, delimiter='\t'):
            if len(row) >= 3 and row[0].isdigit():
                out[row[1]][int(row[0])] = row[2]
    return out


def vint(b, p):
    try:
        return M.read_vint(b, p)
    except Exception:
        return None, p


def bits(mask):
    return [i * 8 + j for i, x in enumerate(mask) for j in range(8) if x >> j & 1]


def change_level(b):
    """PdChangeLevel in the mask form the server / T1 kill packets use; None if another form."""
    m, p = b[4:19], 20
    out = {}
    if m[0] & 0x01:
        out['level'] = b[p]; p += 1
    if not m[10] & 0x80:
        return None
    out['exp'] = struct.unpack_from('<I', b, p)[0]; p += 4
    if m[11] & 0x01:
        out['sp'] = struct.unpack_from('<I', b, p + 4)[0]; p += 8
    if m[11] & 0x40:
        out['vitality'] = struct.unpack_from('<I', b, p)[0]; p += 4
    if m[12] & 0x80:
        out['gained'], p = vint(b, p)
        p += 4
    if m[13] & 0x01:
        out['base'], p = vint(b, p)
    return out


def main(sess):
    N = names()
    mapname = {}
    try:
        import xml.etree.ElementTree as ET
        for g in ET.parse(os.path.join(ROOT, 'extracted', 'official', 'GameDb', '@kr', 'MapDb.bml.xml')).getroot():
            for m in g:
                if m.get('id'):
                    mapname['%s:%s' % (g.get('id'), m.get('id'))] = m.get('name')
    except Exception:
        pass
    cat = {r.get('map_id_numeric'): r['key'] for r in json.load(open(os.path.join(ROOT, 'analysis', 'catalog', 'map-catalog.json'), encoding='utf-8'))['maps']}
    mname = lambda mid: '%s(%s)' % (mapname.get(cat.get(mid), '?'), mid)

    player, mon = None, {}            # mon[inst] = dict(id, name, level, hp, max)
    players = set()                   # PdChaMoveZone player ids + entities with an MP field (monsters have none - LIKELY)
    last_mark = (None, -1)
    ent = collections.defaultdict(dict)   # entity -> last hp / mp
    seg, segs = 'start', collections.OrderedDict(start=dict(t0=0, rows=[], ev=collections.Counter()))
    out = []
    pos, last_pos_t = None, -10 ** 9

    def who(e):
        if e == player or e in players:
            return '플레이어' if len(players) <= 1 else '플레이어(%s)' % e
        if e in mon:
            return '%s#%x' % (mon[e]['name'], e & 0xfff)
        return '0x%x' % e if e and e > 0xffff else str(e)

    def add(t, kind, text, **kw):
        d = dict(t=t, seg=seg, kind=kind, text=text, **kw)
        out.append(d)
        segs[seg]['rows'].append(d)

    for line in open(os.path.join(sess, 'events.jsonl'), encoding='utf-8'):
        e = json.loads(line)
        t = e.get('t', 0)
        if e.get('ev') == 'mark':
            if last_mark[0] == e['text'] and t - last_mark[1] < 1000:     # the same mark from a 2nd attached script
                continue
            last_mark = (e['text'], t)
            seg = '%s' % e['text']
            while seg in segs:
                seg += "'"
            segs[seg] = dict(t0=t, rows=[], ev=collections.Counter())
            continue
        if e.get('ev') != 'pkt' or 'hex' not in e:
            continue
        c, b = e['cls'], bytes.fromhex(e['hex'])
        segs[seg]['ev'][c] += 1
        try:
            if c == 'PdChaMoveZone' and len(b) >= 48:
                mid, f2, pl = struct.unpack_from('<III', b, 20)
                x, y, z = struct.unpack_from('<3f', b, 36)
                player = pl
                players.add(pl)
                add(t, 'map', '맵 이동 → %s 도착 (%.1f, %.1f, %.1f)' % (mname(mid), x, y, z), map=mid, field2=f2, player=pl, pos=[x, y, z])
            elif c == 'PuChaPosNotify' and len(b) >= 23:
                x, y, z = struct.unpack_from('<HHH', b, 17)
                p = (x / 100.0, y / 100.0, (z - 0x8000) / 100.0)
                if pos is None or abs(p[0] - pos[0]) + abs(p[1] - pos[1]) > 3 or t - last_pos_t > 10000:
                    out.append(dict(t=t, seg=seg, kind='pos', pos=p))
                    segs[seg].setdefault('pos', []).append(p)
                    last_pos_t = t
                pos = p
            elif c == 'PcMonsterAppear':
                a = W.parse_monster_appear(b)
                nm = N['MonsterTable'].get(a['monster'], str(a['monster']))
                mon[a['inst']] = dict(id=a['monster'], name=nm, level=a['level'], hp=a.get('hp'))
                ent[a['inst']]['hp'] = a.get('hp')
                out.append(dict(t=t, seg=seg, kind='appear', inst=a['inst'], monster=a['monster'], level=a['level'], hp=a.get('hp')))
            elif c == 'PdStatArchive' and len(b) >= 24:
                mask, en = b[4:19], struct.unpack_from('<I', b, 20)[0]
                p, ch = 24, []
                if mask[0] & 0x04:
                    players.add(en)
                for bit, key in ((0x02, 'hp'), (0x04, 'mp')):
                    if mask[0] & bit:
                        v, p = vint(b, p)
                        if v is None:
                            break
                        old = ent[en].get(key)
                        ent[en][key] = v
                        if old != v:
                            ch.append('%s %s → %s%s' % (key.upper(), old if old is not None else '?', v,
                                                         ' (%+d)' % (v - old) if isinstance(old, int) else ''))
                other = [x for x in bits(mask) if x not in (1, 2)]
                if ch:
                    add(t, 'stat', '%s %s' % (who(en), ', '.join(ch)), entity=en, bits=other)
                elif other:
                    out.append(dict(t=t, seg=seg, kind='archive', entity=en, bits=other, len=len(b)))
                    segs[seg].setdefault('archive_bits', collections.Counter())[tuple(other)] += 1
            elif c == 'PdChangeLevel':
                cl = change_level(b)
                if cl:
                    add(t, 'level', 'EXP %s%s%s' % (cl.get('exp'), ' (+%s, base %s)' % (cl['gained'], cl.get('base')) if 'gained' in cl else '',
                                                  ' · 레벨업 → L%d, SP %s' % (cl['level'], cl.get('sp')) if 'level' in cl else ''), **cl)
            elif c == 'PuCharUseSkill_Dd' and len(b) >= 12:
                skill = struct.unpack_from('<I', b, 4)[0]
                for arc in M.dd_archives(b):
                    tg, d = M.dd_target(arc), M.dd_delta(arc)
                    add(t, 'damage', '플레이어 → %s : %s (스킬 %s %s)' % (who(tg), d, skill, N['SkillTable'].get(skill, '')),
                        target=tg, delta=d, skill=skill, monster=(mon.get(tg) or {}).get('id'), level=(mon.get(tg) or {}).get('level'))
            elif c == 'PdSkillCast' and len(b) >= 32:
                caster, skill, lv = struct.unpack_from('<III', b, 20)
                if caster != player:
                    add(t, 'cast', '%s 스킬 사용 %s %s (lv? %s)' % (who(caster), skill, N['SkillTable'].get(skill, ''), lv),
                        caster=caster, skill=skill, lv=lv)
                else:
                    out.append(dict(t=t, seg=seg, kind='cast', caster=caster, skill=skill, lv=lv))
            elif c == 'PdIntelChangeState' and len(b) >= 20:
                inst, st = struct.unpack_from('<II', b, 4)
                tg = struct.unpack_from('<I', b, 16)[0] if len(b) >= 20 else 0
                add(t, 'ai', '%s 상태 %s(%s)%s' % (who(inst), st, STATE.get(st, '?'), ' 대상 %s' % who(tg) if tg else ''), inst=inst, state=st, target=tg)
            elif c == 'PuLeaveLog_LevelInfo':
                # the client's own stat report (UTF-16 '<LNFO l=.. mhp=.. pmd=.. str=.. eq=..'/>), sent at level-up,
                # quest report, relog: every derived stat the stat window shows (T1 2026-10-03, = S-0 window values)
                import re
                txt = b.decode('utf-16le', errors='ignore')
                m = re.search(r"<LNFO ([^/]*)/>", txt)
                if m:
                    d = dict(re.findall(r"(\w+)='([^']*)'", m.group(1)))
                    add(t, 'levelinfo', '클라 능력치 보고 L%s: HP %s MP %s 근접공 %s 원거리공 %s 명중 %s 치명 %s 회피 %s 물방 %s 마뎀 %s 마명 %s 마치 %s 마방 %s | 힘 %s 지 %s 정 %s 민 %s 강 %s' % tuple(
                        d.get(k, '-') for k in ('l', 'mhp', 'mmp', 'pmd', 'prd', 'phit', 'pcri', 'pdod', 'pdef', 'sdmg', 'shit', 'scri', 'sdef', 'str', 'itl', 'dex', 'agi', 'sta')), **{'stats': d})
            elif c == 'PcZoRemove':
                inst = struct.unpack_from('<I', b, 4)[0]
                if inst in mon:
                    add(t, 'remove', '%s 제거' % who(inst), inst=inst)
        except (struct.error, IndexError, KeyError, TypeError) as ex:
            out.append(dict(t=t, seg=seg, kind='error', cls=c, error=str(ex)))

    with open(os.path.join(sess, 'state-timeline.jsonl'), 'w', encoding='utf-8') as f:
        for d in out:
            f.write(json.dumps(d, ensure_ascii=False) + '\n')
    L = ['# 상태 변화 타임라인 — %s' % os.path.basename(sess), '',
         '`python tools/state_timeline.py %s` 생성. 시각 = 캡처 시작 기준 초. 플레이어 엔티티 %s (맵 이동 패킷 id + MP 필드 보유 엔티티).' % (os.path.relpath(sess, ROOT).replace(os.sep, '/'), sorted(players)), '',
         '| 구간 (책갈피) | 시작 | 상태 이벤트 | 데미지 줌 | 플레이어 HP 변화 | 맵 |', '|---|---|---|---|---|---|']
    for name, s in segs.items():
        rows = s['rows']
        dmg = [r['delta'] for r in rows if r['kind'] == 'damage']
        taken = [r for r in rows if r['kind'] == 'stat' and r.get('entity') in players and 'HP' in r['text']]
        maps = [r['map'] for r in rows if r['kind'] == 'map']
        L.append('| %s | %.1f | %d | %s | %d | %s |' % (name, s['t0'] / 1000.0, len(rows), ('%d회 합 %d' % (len(dmg), -sum(dmg))) if dmg else '-',
                                                    len(taken), ', '.join(mname(m) for m in maps) or '-'))
    for name, s in segs.items():
        L += ['', '## %s  (%.1f s~)' % (name, s['t0'] / 1000.0), '']
        if s.get('pos'):
            L.append('- 위치: %s → %s (%d 샘플)' % ('(%.1f, %.1f)' % s['pos'][0][:2], '(%.1f, %.1f)' % s['pos'][-1][:2], len(s['pos'])))
        if s.get('archive_bits'):
            L.append('- HP/MP 외 아카이브 필드 비트: %s' % ', '.join('%s×%d' % (list(k), v) for k, v in s['archive_bits'].most_common(6)))
        top = ', '.join('%s %d' % kv for kv in s['ev'].most_common(8))
        L.append('- 패킷: %s' % (top or '-'))
        if s['rows']:
            L += ['', '| 시각 | 종류 | 내용 |', '|---|---|---|']
            for r in s['rows'][:400]:
                L.append('| %.2f | %s | %s |' % (r['t'] / 1000.0, r['kind'], r['text']))
            if len(s['rows']) > 400:
                L.append('| … | | %d 줄 더 (jsonl 참고) |' % (len(s['rows']) - 400))
    open(os.path.join(sess, 'state-timeline.md'), 'w', encoding='utf-8').write('\n'.join(L) + '\n')
    print('segments %d, state events %d -> %s' % (len(segs), len(out), os.path.join(sess, 'state-timeline.md')))


if __name__ == '__main__':
    main(sys.argv[1].rstrip('/\\'))
