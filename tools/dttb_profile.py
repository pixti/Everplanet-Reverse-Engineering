"""Per-table / per-bit field profile of the decoded DTTB json (analysis/dttb-json).
Writes analysis/reports/dttb-fields.md: fill count, value shape, distinct count, examples.
    python tools/dttb_profile.py [Table ...]
"""
import json, os, sys, glob, collections
sys.path.insert(0, os.path.dirname(__file__))
import dttb_refs

D = 'analysis/dttb-json'
OUT = 'analysis/reports/dttb-fields.md'

def shape(v):
    if isinstance(v, str): return 'str'
    if isinstance(v, int): return 'int'
    if isinstance(v, dict): return ('obj:' + v['@']) if '@' in v else ('ref' if 'ref' in v else 'dict')
    if isinstance(v, list):
        inner = sorted({shape(x) for x in v})
        return 'list[' + ','.join(inner[:4]) + (',..' if len(inner) > 4 else '') + ']'
    return type(v).__name__

def short(v, n=70):
    s = json.dumps(v, ensure_ascii=False)
    return s if len(s) <= n else s[:n] + '…'

def profile(name, rows):
    bits = collections.defaultdict(list)
    for r in rows:
        for k, v in r.items():
            if k.startswith('b') and k[1:].isdigit():
                bits[int(k[1:])].append(v)
    lines = ['## %s (%d records)' % (name, len(rows)), '',
             '| bit | filled | shape | distinct | examples |', '|---|---|---|---|---|']
    for b in sorted(bits):
        vs = bits[b]
        shapes = collections.Counter(shape(v) for v in vs)
        distinct = len({json.dumps(v, ensure_ascii=False) for v in vs})
        ex, seen = [], set()
        for v in vs:
            s = short(v)
            if s not in seen:
                seen.add(s); ex.append(s)
            if len(ex) == 3: break
        lines.append('| b%d | %d | %s | %d | %s |' % (b, len(vs), ', '.join('%s×%d' % kv for kv in shapes.most_common(2)),
                                                    distinct, ' ; '.join(e.replace('|', '\\|') for e in ex)))
    return '\n'.join(lines) + '\n'

if __name__ == '__main__':
    tabs = dttb_refs.load()
    names = sys.argv[1:] or sorted(tabs, key=lambda t: -len(tabs[t]))
    refs = dttb_refs.resolve(tabs)
    head = ['# DTTB 필드 프로파일 (자동 생성: tools/dttb_profile.py)', '',
            '원본 역직렬화 함수 에뮬레이션(tools/dttb_emu.py) 결과. 필드 이름은 바이너리에 없으므로 `b<마스크 비트>` 로 표기.',
            '`{"ref":G,"id":N}` = 런타임 id→레코드 맵 G 에서 조회되는 참조. G → 테이블 (id 일치율):', '']
    for g, r in refs.items():
        head.append('- `%s` → **%s** (%d/%d)' % (g, r['table'], r['hit'], r['total']))
    body = [profile(n, tabs[n]) for n in names if tabs[n]]
    open(OUT, 'w', encoding='utf-8').write('\n'.join(head) + '\n\n' + '\n'.join(body))
    print('wrote', OUT)
