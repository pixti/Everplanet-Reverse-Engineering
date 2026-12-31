"""World atlas: md documents per map for T1 play notes - analysis/world/.

Layout (CATEGORIES below decides where every MapDb group goes; add a category / change a folder rule there):
  planets/<NN 행성>/<NN 지역>.md                         n1..n8   field maps (key n<g>:<id>)
  dungeons/<NN 행성>/<iN 던전>/<LxVy 층 이름>.md          i*       instance maps (key i<g>:L<layer>V<variant>),
                                                                 planet = group of rebirthMapId (else linkMapId)
  events/<eN 이벤트>.md                                    e*
  arenas/<hN 투기장>.md                                    h*
  INDEX.md                                                 every map: key, number, name, category, link
Each folder gets a README.md (list). Data part of a map doc (between AUTO markers) is regenerated from:
  K MapDb @kr (extracted/official/GameDb/@kr/MapDb.bml.xml)  -> Korean group / map names, level range, town, rebirth
  Map Catalog (analysis/catalog/map-catalog.json)            -> map number, capture status, portals / NPCs /
                                                                 monster spawn points / reactors (K map files)
  analysis/dttb-csv/ids.tsv (K tables)                       -> Korean NPC / monster / reactor names
Everything outside the AUTO block (play observations, localhost notes) is kept when the file already exists.

usage: python tools/world_atlas.py
"""
import collections, csv, json, os, re
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
WORLD = os.path.join(ROOT, 'analysis', 'world')
BEGIN, END = '<!-- AUTO:BEGIN (tools/world_atlas.py 가 다시 만듦 - 이 안은 고치지 마세요) -->', '<!-- AUTO:END -->'
P100 = 1048576.0
PLANET_ORDER = ['n1', 'n2', 'n3', 'n4', 'n5', 'n6', 'n7', 'n8']       # 에버그린 이타카 리버런 아스마라 노바루나 라비네 아리온 로돈

# category: (group id regex, top folder, title, how a map is placed). Order = INDEX order. Groups matching none
# (n255 작업맵) are skipped.
CATEGORIES = [
    ('planet',  r'^n[1-8]$', 'planets',  '행성 지역'),
    ('dungeon', r'^i\d+$',   'dungeons', '던전 (인스턴스)'),
    ('event',   r'^e\d+$',   'events',   '이벤트 맵'),
    ('arena',   r'^h\d+$',   'arenas',   '투기장'),
]

OBS_TEMPLATE = '''
## 관찰 기록 (T1 실플레이)

> 사용자가 알려준 내용을 날짜와 함께 아래에 추가합니다. 위치는 `!위치` 또는 화면 좌표 기준.

### 진입 / 도착 위치
| 날짜 | 어떻게 들어왔나 (캐릭터 생성 직후 / 포탈 / 귀환 / 입장 NPC 등) | 도착 위치 | 비고 |
|---|---|---|---|

### 포탈
| 날짜 | 탄 포탈 (위치 / 목적지) | 나온 맵 · 위치 | 비고 |
|---|---|---|---|

### 몬스터 (개체 수 · 리스폰)
| 날짜 | 몬스터 | 본 마릿수 | 리스폰 시간 (초) | 비고 |
|---|---|---|---|---|

### NPC · 리액터 · 환경
| 날짜 | 대상 | 관찰 내용 |
|---|---|---|

### 관련 실험
- (예: M-001)

## Localhost 비교
| 항목 | T1 | Localhost | 상태 |
|---|---|---|---|
'''


def names():
    out = collections.defaultdict(dict)
    with open(os.path.join(ROOT, 'analysis', 'dttb-csv', 'ids.tsv'), encoding='utf-8') as f:
        for row in csv.reader(f, delimiter='\t'):
            if len(row) >= 3 and row[0].isdigit():
                out[row[1]][int(row[0])] = row[2]
    return out


_REACTORS = None


def reactor_spawns(rid):
    """[(monster id, level)] a reactor summons (ReactorTable b7 PiMonsterSpawn [.., monster, 2, level, …]) - the
    monster info window lists these as '<map>소환' (T1 UI 2026-10-03: 에버그린 항구 괴혈병 환자 21곳 = 21 spawner reactors)"""
    global _REACTORS
    if _REACTORS is None:
        _REACTORS = {}
        for x in json.load(open(os.path.join(ROOT, 'analysis', 'dttb-json', 'ReactorTable.json'), encoding='utf-8')):
            out = []
            def walk(v):
                if isinstance(v, dict):
                    if v.get('@') == 'PiMonsterSpawn' and len(v.get('v', [])) > 5:
                        out.append((v['v'][3], v['v'][5]))
                    for w in v.values():
                        walk(w)
                elif isinstance(v, list):
                    for w in v:
                        walk(w)
            walk(x)
            _REACTORS[x['id']] = sorted(set(out))
    return _REACTORS.get(rid, [])


def kr_mapdb():
    """-> groups {gid: {name, desc, maps: [key ...]}}, maps {key: attrs}. Instance keys = gid:L<layer>V<variant>."""
    root = ET.parse(os.path.join(ROOT, 'extracted', 'official', 'GameDb', '@kr', 'MapDb.bml.xml')).getroot()
    groups, maps = collections.OrderedDict(), {}
    for g in root:
        gid = g.get('id')
        groups[gid] = dict(name=g.get('name') or gid, desc=g.get('desc') or '', maps=[])
        for m in g:
            if m.tag != 'Map':
                continue
            sub = m.get('id') or ('L%sV%s' % (m.get('layer'), m.get('variant')) if m.get('layer') else None)
            if sub:
                key = '%s:%s' % (gid, sub)
                maps[key] = dict(m.attrib)
                groups[gid]['maps'].append(key)
    return groups, maps


def fpos(s, n=2):
    v = [float(x) for x in (s or '').split()]
    return '(%s)' % ', '.join('%.1f' % x for x in v[:n]) if v else '-'


def safe(s):
    return re.sub(r'[\\/:*?"<>|]', '_', s or '').strip()


def url(path, start):
    return os.path.relpath(path, start).replace(os.sep, '/').replace(' ', '%20')


def sub_sort(key):
    s = key.split(':', 1)[1]
    m = re.match(r'L(\d+)V(\d+)', s)
    return (int(m.group(1)), int(m.group(2))) if m else (int(s), 0) if s.isdigit() else (0, 0)


def planet_of(gid, kmaps, groups):
    """planet group of a dungeon: its maps' rebirthMapId (else linkMapId) group, most common"""
    c = collections.Counter()
    for k in groups[gid]['maps']:
        a = kmaps[k]
        for ref in (a.get('rebirthMapId'), a.get('linkMapId')):
            if ref and ref.split(':')[0] in PLANET_ORDER:
                c[ref.split(':')[0]] += 1
                break
    return c.most_common(1)[0][0] if c else None


def layout(groups, kmaps):
    """-> [(key, category, folder, filename, group id)] for every placed map"""
    out = []
    pdir = {g: '%02d %s' % (i, groups[g]['name'].replace(' ', '')) for i, g in enumerate(PLANET_ORDER, 1)}
    for gid, g in groups.items():
        cat = next((c for c in CATEGORIES if re.match(c[1], gid)), None)
        if cat is None:
            continue
        kind, _, top, _ = cat
        keys = sorted(g['maps'], key=sub_sort)
        for k in keys:
            nm = kmaps[k].get('name') or k
            sub = k.split(':', 1)[1]
            if kind == 'planet':
                folder, fn = os.path.join(WORLD, top, pdir[gid]), '%02d %s.md' % (int(sub), safe(nm))
            elif kind == 'dungeon':
                p = planet_of(gid, kmaps, groups)
                folder = os.path.join(WORLD, top, pdir.get(p, '99 기타'), '%s %s' % (gid, safe(g['name'])))
                fn = '%s %s.md' % (sub, safe(nm))
            else:
                folder, fn = os.path.join(WORLD, top), '%s %s.md' % (gid, safe(nm))
            out.append((k, kind, folder, fn, gid))
    return out


def map_doc(key, row, kr, group, kmaps, N, paths, here):
    row = row or {}
    o = row.get('objects') or {}
    ra = row.get('raw_attrs') or {}
    name = kr.get('name') or ra.get('name') or key
    num = row.get('map_id_numeric')
    lv = (kr.get('levelRange') or ra.get('levelRange') or '').split()
    reb, link = kr.get('rebirthMapId') or ra.get('rebirthMapId'), kr.get('linkMapId') or ra.get('linkMapId')
    town = (kr.get('town') or ra.get('town')) == 'true'
    cap = row.get('capture_status', 'NOT_IN_CATALOG')

    def ref(k):
        if not k:
            return '-'
        nm = (kmaps.get(k) or {}).get('name', '')
        return '[%s](%s) `%s`' % (nm, url(paths[k], here), k) if k in paths and nm else '%s `%s`' % (nm or '?', k)

    if num is None:
        entry = '없음 — 인스턴스/이벤트 맵 (맵 번호 없음, 입장 방식 미구현)'
    elif cap == 'CAPTURE_CONFIRMED':
        entry = '항상 (캡처 스냅샷)'
    else:
        entry = '`--uncaptured-maps` 필요 (게임 데이터로 생성) · `!이동 %s`' % num
    lines = [BEGIN, '', '# %s' % name, '',
             '> %s · `%s`%s%s' % (group['name'], key, ' · 맵 번호 **%s**' % num if num else '', ' · **마을**' if town else ''), '',
             '| 항목 | 값 |', '|---|---|',
             '| 영문 이름 (T1 MapDb) | %s |' % ra.get('name', '-'),
             '| 레벨 범위 | %s |' % ('%s ~ %s' % (lv[0], lv[-1]) if lv else '-'),
             '| 부활 맵 | %s |' % ref(reb)]
    if link:
        lines.append('| 연결 맵 (linkMapId) | %s |' % ref(link))
    lines += ['| 맵 파일 | `%s` |' % (kr.get('path') or ra.get('path') or '-'),
              '| 맵 열림 | %s |' % (kr.get('openMapType') or ra.get('openMapType') or '-'),
              '| 캡처 (T1/T2) | %s |' % cap,
              '| Localhost 진입 | %s |' % entry, '']
    if not row:
        lines += ['_Map Catalog 에 없는 맵 — 오브젝트 데이터 없음._', '', END]
        return name, '\n'.join(lines)
    ps = o.get('portals') or []
    lines += ['## 포탈 (%d)' % len(ps), '']
    if ps:
        lines += ['| # | 위치 | 목적지 |', '|---|---|---|']
        for p in ps:
            t = p.get('target_raw')
            tn = p.get('target_map_numeric')
            lines.append('| %d | %s | %s%s |' % (p['index'], fpos(p.get('pos')), ref(t), ' (%s)' % tn if tn else ''))
    lines.append('')
    ns = o.get('npcs') or []
    lines += ['## NPC (%d)' % len(ns), '']
    if ns:
        lines += ['| 이름 | NPC ID | 위치 |', '|---|---|---|']
        for n in ns:
            lines.append('| %s | %s | %s |' % (N['NpcTable'].get(n['npc_id'], '?'), n['npc_id'], fpos(n.get('pos'))))
    lines.append('')
    mp = o.get('monster_points') or []
    agg = collections.OrderedDict()
    for p in mp:
        a = p.get('raw_attrs') or {}
        regen = int(a.get('regenTime') or 0)
        for c in p.get('candidates') or []:
            ca = c.get('raw_attrs') or {}
            m = agg.setdefault(c['monster_id'], dict(points=0, lv=set(), regen=collections.Counter(), pb=[], veteran=0))
            m['points'] += 1
            m['lv'].update(x for x in (ca.get('minLevel'), ca.get('maxLevel')) if x)
            m['regen'][regen] += 1
            m['pb'].append(float((ca.get('pb') or 'P1048576')[1:]) / P100)
            m['veteran'] += 1 if 'spawnVeteranPb' in a else 0
    multi = any(any(k.startswith('spawnNumber') and not k.startswith('spawnNumber1') for k in (p.get('raw_attrs') or {})) for p in mp)
    lines += ['## 몬스터 스폰 (지점 %d개)' % len(mp), '']
    if agg:
        lines += ['| 몬스터 | ID | 레벨 | 스폰 지점 | 리스폰 (맵 데이터 regenTime) | 지점당 확률 | 정예 가능 지점 |', '|---|---|---|---|---|---|---|']
        for mid, m in agg.items():
            lvs = sorted(int(x) for x in m['lv'])
            reg = ', '.join('%gs×%d' % (r / 1000.0, c) for r, c in sorted(m['regen'].items()))
            pbs = sorted(set(round(x * 100) for x in m['pb']))
            lvt = ('%d~%d' % (lvs[0], lvs[-1]) if lvs[0] != lvs[-1] else str(lvs[0])) if lvs else '-'
            lines.append('| %s | %s | %s | %d | %s | %s | %d |' % (N['MonsterTable'].get(mid, '?'), mid, lvt, m['points'], reg,
                                                                 '/'.join('%d%%' % x for x in pbs), m['veteran']))
        lines += ['', '- %s. 실제 동시 마릿수·리스폰 체감은 아래 관찰 기록으로 확인.' % (
            '일부 지점은 2마리 이상 가능 (spawnNumber2+)' if multi else '지점마다 1마리 (모든 지점 spawnNumber1)')]
        lines += ['', '<details><summary>스폰 지점 전체 좌표</summary>', '', '| # | 위치 | 몬스터 | regenTime |', '|---|---|---|---|']
        for p in mp:
            lines.append('| %d | %s | %s | %ss |' % (p['index'], fpos(p.get('pos')),
                         ' / '.join(N['MonsterTable'].get(c['monster_id'], str(c['monster_id'])) for c in p.get('candidates') or []),
                         int((p.get('raw_attrs') or {}).get('regenTime') or 0) / 1000.0))
        lines += ['', '</details>']
    lines.append('')
    rs = o.get('reactors') or []
    summon = collections.Counter()
    for r in rs:
        for mid, lv in reactor_spawns(r['reactor_id']):
            summon[(mid, lv, r['reactor_id'])] += 1
    if summon:
        lines += ['## 리액터 소환 몬스터 (정보창 "소환")', '', '| 몬스터 | ID | 레벨 | 소환 리액터 | 개수 |', '|---|---|---|---|---|']
        for (mid, lv, rid), c in sorted(summon.items()):
            lines.append('| %s | %s | %s | %s %s | %d |' % (N['MonsterTable'].get(mid) or '(이름 데이터 없음)', mid, lv, N['ReactorTable'].get(rid, '?'), rid, c))
        lines.append('')
    lines += ['## 리액터 (%d)' % len(rs), '']
    if rs:
        cnt = collections.Counter(r['reactor_id'] for r in rs)
        lines += ['| 리액터 | ID | 개수 | 위치 (앞 3개) |', '|---|---|---|---|']
        for rid, c in cnt.most_common():
            pos = ' '.join([fpos(r.get('pos')) for r in rs if r['reactor_id'] == rid][:3])
            lines.append('| %s | %s | %d | %s |' % (N['ReactorTable'].get(rid, '?'), rid, c, pos))
    lines += ['', END]
    return name, '\n'.join(lines)


def write_doc(path, auto):
    if os.path.exists(path):
        text = open(path, encoding='utf-8').read()
        text = (text[:text.index(BEGIN)] + auto + text[text.index(END) + len(END):]) if BEGIN in text and END in text else auto + '\n' + text
    else:
        text = auto + '\n' + OBS_TEMPLATE
    open(path, 'w', encoding='utf-8').write(text)


def counts(row):
    o = (row or {}).get('objects') or {}
    return tuple(len(o.get(k) or []) for k in ('portals', 'npcs', 'monster_points', 'reactors'))


def main():
    N = names()
    groups, kmaps = kr_mapdb()
    rows = {r['key']: r for r in json.load(open(os.path.join(ROOT, 'analysis', 'catalog', 'map-catalog.json'), encoding='utf-8'))['maps']}
    lay = layout(groups, kmaps)
    paths = {k: os.path.join(folder, fn) for k, kind, folder, fn, gid in lay}
    written = collections.Counter()
    for k, kind, folder, fn, gid in lay:
        os.makedirs(folder, exist_ok=True)
        _, auto = map_doc(k, rows.get(k), kmaps[k], groups[gid], kmaps, N, paths, folder)
        write_doc(paths[k], auto)
        written[kind] += 1
    # folder READMEs: one table per folder of map docs
    by_folder = collections.defaultdict(list)
    for k, kind, folder, fn, gid in lay:
        by_folder[folder].append((k, kind, fn, gid))
    head = '| 맵 | 키 | 번호 | 레벨 | 마을 | 포탈 | NPC | 몬스터 지점 | 리액터 |\n|---|---|---|---|---|---|---|---|---|'
    for folder, items in by_folder.items():
        gid = items[0][3]
        kind = items[0][1]
        title = groups[gid]['name'] if kind in ('planet', 'dungeon') else dict((c[0], c[3]) for c in CATEGORIES)[kind]
        L = ['# %s' % title, '']
        if kind in ('planet', 'dungeon'):
            L += ['> %s' % groups[gid]['desc'].replace('|', ' '), '']
        L.append(head)
        for k, _, fn, g2 in items:
            km, r = kmaps[k], rows.get(k) or {}
            lv = (km.get('levelRange') or '').split()
            L.append('| [%s](%s) | `%s` | %s | %s | %s | %d | %d | %d | %d |' % (
                km.get('name') or k, fn.replace(' ', '%20'), k, r.get('map_id_numeric') or '-', '%s~%s' % (lv[0], lv[-1]) if lv else '-',
                '마을' if km.get('town') == 'true' else '', *counts(r)))
        open(os.path.join(folder, 'README.md'), 'w', encoding='utf-8').write('\n'.join(L) + '\n')
    # category READMEs for nested categories (dungeons: planet folders -> dungeon folders)
    dung = os.path.join(WORLD, 'dungeons')
    if os.path.isdir(dung):
        L = ['# 던전 (인스턴스)', '', '행성 = 던전 맵의 부활 맵(rebirthMapId, 없으면 linkMapId)이 속한 행성. 키 형식 `i<그룹>:L<층>V<변형>`.', '',
             '| 행성 | 던전 | 그룹 | 맵 수 | 설명 |', '|---|---|---|---|---|']
        seen = []
        for k, kind, folder, fn, gid in lay:
            if kind == 'dungeon' and gid not in seen:
                seen.append(gid)
                planet = os.path.basename(os.path.dirname(folder))
                L.append('| %s | [%s](%s) | `%s` | %d | %s |' % (planet, groups[gid]['name'], url(os.path.join(folder, 'README.md'), dung), gid,
                                                              len(groups[gid]['maps']), groups[gid]['desc'].replace('|', ' ')))
        open(os.path.join(dung, 'README.md'), 'w', encoding='utf-8').write('\n'.join(L) + '\n')
    # INDEX: every placed map
    L = ['# 전체 맵 색인', '', '키 · 맵 번호 · 이름으로 찾기. `python tools/world_atlas.py` 가 생성.', '',
         '| 범주 | 키 | 번호 | 이름 | 그룹 | 문서 |', '|---|---|---|---|---|---|']
    cat_title = dict((c[0], c[3]) for c in CATEGORIES)
    for k, kind, folder, fn, gid in lay:
        r = rows.get(k) or {}
        L.append('| %s | `%s` | %s | %s | %s | [열기](%s) |' % (cat_title[kind], k, r.get('map_id_numeric') or '-', kmaps[k].get('name') or k,
                                                             groups[gid]['name'], url(paths[k], WORLD)))
    open(os.path.join(WORLD, 'INDEX.md'), 'w', encoding='utf-8').write('\n'.join(L) + '\n')
    print('maps written:', dict(written), 'folders:', len(by_folder), 'catalog rows without K name:',
          sorted(k for k in rows if k not in kmaps)[:10])


if __name__ == '__main__':
    main()
