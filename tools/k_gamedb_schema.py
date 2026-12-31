"""K GameDb (extracted/official/GameDb) 의 모든 bml.xml 표 스키마 덤프.

요소 경로별 출현 수, 속성 이름별 출현 수·값 예시 (최대 4)·숫자 범위를 뽑아
analysis/k-inventory/gamedb-schema.json 과 사람이 읽는 gamedb-schema.md 를 만든다.
원본은 읽기만 한다.   실행: python tools/k_gamedb_schema.py  (저장소 루트)
"""
import collections, glob, json, os, re
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BASE = os.path.join(ROOT, 'extracted', 'official', 'GameDb')
OUT = os.path.join(ROOT, 'analysis', 'k-inventory')
NUM = re.compile(r'^-?\d+(\.\d+)?$')


def schema(path):
    root = ET.parse(path).getroot()
    paths = collections.OrderedDict()

    def walk(e, p):
        q = p + '/' + e.tag
        s = paths.setdefault(q, {'n': 0, 'attrs': collections.OrderedDict(), 'text': 0})
        s['n'] += 1
        if (e.text or '').strip():
            s['text'] += 1
        for k, v in e.attrib.items():
            a = s['attrs'].setdefault(k, {'n': 0, 'ex': [], 'min': None, 'max': None, 'distinct': set()})
            a['n'] += 1
            if len(a['distinct']) < 200:
                a['distinct'].add(v)
            if len(a['ex']) < 4 and v not in a['ex']:
                a['ex'].append(v[:60])
            if NUM.match(v):
                f = float(v)
                a['min'] = f if a['min'] is None else min(a['min'], f)
                a['max'] = f if a['max'] is None else max(a['max'], f)
        for c in e:
            walk(c, q)

    walk(root, '')
    for s in paths.values():
        for a in s['attrs'].values():
            a['distinct'] = len(a['distinct']) if len(a['distinct']) < 200 else '200+'
    return root.tag, paths


def main():
    res = {}
    md = ['# K GameDb bml 표 스키마 (자동 생성: tools/k_gamedb_schema.py)', '',
          '경로 = 요소 경로, n = 출현 수, 속성: 이름(출현 수, 고유값 수, 범위 또는 예시).', '']
    for p in sorted(glob.glob(os.path.join(BASE, '**', '*.bml.xml'), recursive=True)):
        rel = os.path.relpath(p, BASE).replace('\\', '/')
        tag, paths = schema(p)
        res[rel] = {'root': tag, 'paths': paths}
        md.append('## ' + rel + '  (root `' + tag + '`, ' + str(os.path.getsize(p)) + ' B xml)')
        for q, s in paths.items():
            al = []
            for k, a in s['attrs'].items():
                rng = ('%g~%g' % (a['min'], a['max'])) if a['min'] is not None else '/'.join(a['ex'][:3])
                al.append('%s(%d,%s,%s)' % (k, a['n'], a['distinct'], rng))
            md.append('- `%s` ×%d%s %s' % (q, s['n'], ' text' if s['text'] else '', ' '.join(al)[:700]))
        md.append('')
    os.makedirs(OUT, exist_ok=True)
    json.dump(res, open(os.path.join(OUT, 'gamedb-schema.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    open(os.path.join(OUT, 'gamedb-schema.md'), 'w', encoding='utf-8').write('\n'.join(md))
    print(len(res), 'tables')


if __name__ == '__main__':
    main()
