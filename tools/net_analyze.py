"""Analyse one decoded nettrace session (analysis/net/<SET>-<time>/decoded.jsonl).

Writes <session>/report.md (+ report.json):
  - session / process / socket summary (server addresses are NOT written: EP_HIDEIP owner request)
  - mark segments: C2S / S2C message sequence (repeats collapsed) and counts
  - prefix -> direction check (Pq/Pr/Pd/Pu/Pc ...)
  - every message class linked to the static catalog (analysis/net/proto-catalog.json)
  - GameDb/DTTB id cross reference: {"ref"} fields, runtime `lookup` events (map -> table by id
    majority) and large integers that are ids of a table (analysis/dttb-csv/ids.tsv)
  - file / chi resource access per segment
Sensitive values (login / auth / character-select blobs, strings in account messages, the
character name) are masked in the report; events.jsonl / decoded.jsonl stay local and raw.

    python tools/net_analyze.py analysis/net/T2-20260928-205605
"""
import json, os, sys, collections

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CATALOG = os.path.join(ROOT, 'analysis', 'net', 'proto-catalog.json')
IDS = os.path.join(ROOT, 'analysis', 'dttb-csv', 'ids.tsv')
SENSITIVE = {'PqLogin', 'PrLogin', 'PqAuthLogin', 'PrAuthLogin', 'PcKeyAuthRequest', 'PqKeyAuthRequest',
             'PrKeyAuthRequest', 'PqChaSelect', 'PcFirstMessage', 'PuLeaveLog_Login'}
MIN_ID = 1_000_000          # plain integers below this are not treated as table ids (except refs)

def load_ids():
    ids = {}
    for ln in open(IDS, encoding='utf-8').read().splitlines()[1:]:
        i, t, n, *_ = ln.split('\t') + ['']
        ids.setdefault(int(i), (t, n))
    return ids

def walk(v, out, path=''):
    if isinstance(v, dict):
        if 'ref' in v:
            out.append(('ref', v['ref'], v['id'], path)); return
        for k, x in v.items():
            if k != '@':
                walk(x, out, path)
    elif isinstance(v, list):
        for i, x in enumerate(v):
            walk(x, out, path + '[%d]' % i)
    elif isinstance(v, int):
        out.append(('int', None, v, path))

def strings(v, out):
    if isinstance(v, str): out.append(v)
    elif isinstance(v, dict): [strings(x, out) for k, x in v.items() if k != '@']
    elif isinstance(v, list): [strings(x, out) for x in v]

def mask(v, names):
    if isinstance(v, str): return '<str:%d>' % len(v) if v else ''
    if isinstance(v, int): return '<int>' if abs(v) > 255 else v
    if isinstance(v, list): return [mask(x, names) for x in v]
    if isinstance(v, dict): return {k: (x if k == '@' else mask(x, names)) for k, x in v.items()}
    return v

def scrub(v, names):
    if isinstance(v, str): return '<charname>' if v in names else v
    if isinstance(v, list): return [scrub(x, names) for x in v]
    if isinstance(v, dict): return {k: scrub(x, names) for k, x in v.items()}
    return v

def main(sess):
    ev = [json.loads(l) for l in open(os.path.join(sess, 'decoded.jsonl'), encoding='utf-8')]
    cat = {r['name']: r for r in json.load(open(CATALOG))}
    ids = load_ids()
    meta = next(e for e in ev if e['ev'] == 'session')
    # character names = strings of PrChaList (masked everywhere in the report)
    charnames = set()
    for e in ev:
        if e['ev'] == 'pkt' and e.get('cls') == 'PrChaList':
            s = []; strings(e.get('fields'), s); charnames |= {x for x in s if x and not x.isdigit()}
    # segments
    segs = [dict(name='(attach 이전)', ev=[])]
    for e in ev:
        if e['ev'] == 'mark':
            segs.append(dict(name=e['text'], wall=e.get('wall'), ev=[]))
        else:
            segs[-1]['ev'].append(e)
    L = ['# 세션 분석: %s' % os.path.basename(sess), '',
         '- 세트: **%s** (T1/T2 혼합 금지) / 시작 %s / 모드 %s' % (meta['set'], meta['started'],
                                                                 'wait ' + str(meta.get('wait')) if meta.get('wait') else 'launcher'),
         '- 훅 주소 기준 PE: T1 언패킹 exe (`ref_pe`) — 이 세션의 `code-match` 여부: **%s**' %
         ('예' if any(e['ev'] == 'code-match' for e in ev) else '아니오 (패킷 무효)'),
         '- 서버 주소는 운영자 요청(EP_HIDEIP)에 따라 기록하지 않음. 계정/인증/캐릭터 식별 값은 마스킹.', '']
    ready = next((e for e in ev if e['ev'] == 'ready'), {})
    L.append('- 실행 exe 경로: `%s`' % ready.get('path'))
    GAME = ('everplanet', 'gameclient', 'epinject', 'hsupdate', 'ngm', 'nmservice', 'ehsvc', 'playeverplanet')
    procs = [e for e in ev if e['ev'] == 'proc' and any(g in e['name'].lower() for g in GAME)]
    if procs:
        L.append('- 캡처 중 새로 생성된 프로세스 (이름, 부모 pid 관계): ' +
                 ', '.join('%s(%d←%d)' % (p['name'], p['pid'], p['ppid']) for p in procs[:30]))
    socks = collections.Counter('%s rv=%s' % (e['fn'], e.get('rv')) for e in ev if e['ev'] == 'sock')
    L += ['- 소켓 이벤트: ' + ', '.join('%s ×%d' % kv for kv in socks.items()), '']

    pk = [e for e in ev if e['ev'] == 'pkt']
    # direction check
    d = collections.defaultdict(collections.Counter)
    for e in pk: d[e['cls'][:2]][e['dir']] += 1
    L += ['## 1. 접두사 ↔ 방향 검증 (이 세션 실측)', '', '| 접두사 | C2S | S2C | 판정 |', '|---|---|---|---|']
    for p, c in sorted(d.items()):
        verdict = 'C2S 전용' if not c['S2C'] else ('S2C 전용' if not c['C2S'] else '양방향')
        L.append('| %s | %d | %d | %s |' % (p, c['C2S'], c['S2C'], verdict))
    classes = collections.Counter((e['dir'], e['cls']) for e in pk)
    q = {n[2:] for _, n in classes if n.startswith('Pq')}; r = {n[2:] for _, n in classes if n.startswith('Pr')}
    L += ['', '- Pq 인데 Pr 미관측: %s' % (sorted(q - r) or '없음'),
          '- 요청(Pq) 없이 온 Pr (서버 주도 Pr): %s' % (sorted(r - q) or '없음'), '']

    # segments
    L += ['## 2. mark 구간별 메시지 흐름', '',
          'mark 는 사용자가 입력한 시각이라 실제 동작보다 늦을 수 있음 (경계는 근사).', '']
    for s in segs:
        pks = [e for e in s['ev'] if e['ev'] == 'pkt']
        L.append('### %s  (C2S %d / S2C %d)' % (s['name'], sum(1 for e in pks if e['dir'] == 'C2S'),
                                               sum(1 for e in pks if e['dir'] == 'S2C')))
        L.append('```')
        cur, run = None, 0
        def flush():
            if cur: L.append('%s%s' % (cur, ' ×%d' % run if run > 1 else ''))
        for e in s['ev']:
            if e['ev'] == 'sock':
                flush(); cur, run = None, 0; L.append('   [socket %s rv=%s]' % (e['fn'], e.get('rv')))
            elif e['ev'] == 'pkt':
                k = '%s %s' % ('C→S' if e['dir'] == 'C2S' else '    S→C', e['cls'])
                if k == cur: run += 1
                else: flush(); cur, run = k, 1
        flush(); L += ['```', '']

    # classes + catalog
    L += ['## 3. 관측 메시지 클래스 (정적 카탈로그 연결)', '',
          '| 방향 | 클래스 | 횟수 | 해시 | 카탈로그 read fn | 첫 관측 필드 (마스킹) |', '|---|---|---|---|---|---|']
    first = {}
    for e in pk: first.setdefault(e['cls'], e)
    for (dr, n), k in sorted(classes.items(), key=lambda t: (t[0][1][:2], t[0][1])):
        e = first[n]; f = e.get('fields')
        f = mask(f, charnames) if n in SENSITIVE else scrub(f, charnames)
        s = json.dumps(f, ensure_ascii=False)
        s = s if len(s) < 180 else s[:180] + '…'
        c = cat.get(n, {})
        L.append('| %s | %s | %d | %s | %s | `%s` |' % (dr, n, k, e.get('hash'), c.get('read_fn', '(없음)'),
                                                        s.replace('|', '\\|')))
    # id cross ref
    refs = collections.defaultdict(lambda: collections.defaultdict(set))   # table -> id -> {msg}
    for e in pk:
        if e['cls'] in SENSITIVE: continue
        out = []; walk(e.get('fields'), out)
        for kind, g, v, path in out:
            if not isinstance(v, int): continue
            if kind == 'ref' or v >= MIN_ID:
                if v in ids:
                    refs[ids[v][0]][v].add(e['cls'])
    # runtime lookups -> table by id majority
    lk = collections.defaultdict(list)
    for e in ev:
        if e['ev'] == 'lookup': lk[e['map']].append(e['id'])
    L += ['', '## 4. 런타임 id→레코드 맵 조회 (`lookup`, 구간별 최초 1회)', '',
          '| 맵 전역 | 조회 수 | 추정 테이블 (id 일치) | 예 |', '|---|---|---|---|']
    maptab = {}
    for g, v in sorted(lk.items(), key=lambda t: -len(t[1])):
        tc = collections.Counter(ids[i][0] for i in v if i in ids)
        best = tc.most_common(1)[0] if tc else (None, 0)
        maptab[g] = best[0]
        ex = sorted({i for i in v if i in ids})[:3]
        L.append('| %s | %d | %s (%d/%d) | %s |' % (g, len(v), best[0], best[1], len(v),
                                                   ', '.join('%d %s' % (i, ids[i][1][:14]) for i in ex)))
    for e in ev:
        if e['ev'] == 'lookup' and e['id'] in ids and maptab.get(e['map']) == ids[e['id']][0]:
            refs[ids[e['id']][0]][e['id']].add('lookup')
    L += ['', '## 5. 실제 사용된 GameDb/DTTB ID (패킷 필드 + 런타임 조회)', '',
          '정수 ≥ %d 이 해당 테이블 id 이면 매칭 (그 미만은 `ref`/`lookup` 만). 우연 일치 가능성은 표의 출처로 판단.' % MIN_ID, '']
    for t in sorted(refs):
        L += ['### %s (%d개)' % (t, len(refs[t])), '', '| id | 이름 | 출처 메시지 |', '|---|---|---|']
        for i in sorted(refs[t]):
            L.append('| %d | %s | %s |' % (i, ids[i][1][:30], ', '.join(sorted(refs[t][i]))[:120]))
        L.append('')
    # files / chi per segment
    L += ['## 6. 파일 / CHI 리소스 접근 (구간별)', '', '| 구간 | 파일 열기 | 서로 다른 .chi | CHI 리소스 조회 | 예 |', '|---|---|---|---|---|']
    for s in segs:
        fl = [e for e in s['ev'] if e['ev'] == 'file']
        chi = {os.path.basename(e['path']) for e in fl if e['path'].lower().endswith('.chi')}
        cr = [e['name'] for e in s['ev'] if e['ev'] == 'chi' and e.get('name')]
        top = [n for n, _ in collections.Counter(cr).most_common(4)]
        L.append('| %s | %d | %d | %d | %s |' % (s['name'], len(fl), len(chi), len(cr), ', '.join(top)))
    open(os.path.join(sess, 'report.md'), 'w', encoding='utf-8').write('\n'.join(L) + '\n')
    json.dump(dict(directions={p: dict(c) for p, c in d.items()},
                   classes=['%s %s %d' % (a, b, k) for (a, b), k in classes.items()],
                   maps=maptab, ids={t: sorted(v) for t, v in refs.items()}),
              open(os.path.join(sess, 'report.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('wrote', os.path.join(sess, 'report.md'))

if __name__ == '__main__':
    main(sys.argv[1])
