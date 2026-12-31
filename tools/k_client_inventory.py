"""K (한국 서비스판) 클라이언트 전 파일 인벤토리 + 형식 판독.

저장소 루트(= K 원본 클라) 의 원본 파일을 하나도 빠짐없이 읽고
  1) 원본 파일 (루트, HShield/, Data/) : 크기·시각·SHA256·매직·형식·PE 정보·텍스트 요약
  2) 추출본 extracted/official (57,621 + bml→xml 6,196) : 확장자·폴더별 매직 분포, 파싱 성공 여부
  3) bml.xml 전 파일 : 폴더별 루트 요소·1단계 자식 태그 (스키마 개요)
을 analysis/k-inventory/ 에 JSON 으로 남긴다.  원본은 읽기만 한다.

실행: python tools/k_client_inventory.py   (저장소 루트에서, numpy 있는 Python)
"""
import collections, hashlib, json, os, re, struct, sys, zlib, datetime
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, 'tools'))
OUT = os.path.join(ROOT, 'analysis', 'k-inventory')

# 작업용(우리가 만든) 루트 항목 — 원본 아님
WORK_DIRS = {'analysis', 'tools', 'docs', 'extracted', 'devdata', 'Download',
             'EverPlanet_Free_Server', 'EverPlanet_Free_Server_2', 'EverPlanet_Free_Server_3',
             '.claude', '.idea', '__pycache__'}
WORK_FILES = {'README.md', 'WORK.md', 'RunEverPlanet.bat', 'RunEverPlanetServer.bat',
              'RunEverPlanetServer_boost.bat', 'RunGameConsole.bat', 'RunKShimClient.bat',
              'RunT1Capture.bat', 'RunT1Client.bat', '설정하지',
              'EverPlanet-전체-아이템코드-20261008.txt', 'T3_패치노트.xlsx'}
# 서비스 배포물이 아닌 외부 산출물 (출처 메모)
NOT_SHIPPED = {'GameClient_DP.exe': '언패킹 덤프 (2025-05-21, 커뮤니티에서 받은 언패킹 참고 파일 — 사용자 확인 2026-10-11)',
               'GameClient.CT': 'Cheat Engine 테이블 (2020-12-02, 커뮤니티 접속 참고 파일 — 2026-10-11 삭제, 원문은 ct-analysis.md 부록)'}


def sha(b):
    return hashlib.sha256(b).hexdigest()


def ts(p):
    return datetime.datetime.fromtimestamp(os.path.getmtime(p)).strftime('%Y-%m-%d %H:%M')


# ---------------------------------------------------------------- PE
def pe_info(b):
    if b[:2] != b'MZ':
        return None
    e = struct.unpack_from('<I', b, 0x3c)[0]
    if b[e:e + 4] != b'PE\0\0':
        return None
    mach, nsec, tstamp = struct.unpack_from('<HHI', b, e + 4)
    opt_sz, chars = struct.unpack_from('<HH', b, e + 20)
    o = e + 24
    magic = struct.unpack_from('<H', b, o)[0]
    pe32p = magic == 0x20b
    sub = struct.unpack_from('<H', b, o + 68)[0]
    nrva_off = o + (108 if pe32p else 92)
    ndd = struct.unpack_from('<I', b, nrva_off)[0]
    dd = [struct.unpack_from('<II', b, nrva_off + 4 + 8 * i) for i in range(min(ndd, 16))]
    so = o + opt_sz
    secs = []
    for i in range(nsec):
        n, vs, va, rs, ro = struct.unpack_from('<8sIIII', b, so + 40 * i)
        secs.append((n.rstrip(b'\0').decode('latin1'), va, vs, ro, rs))

    def rva2off(r):
        for n, va, vs, ro, rs in secs:
            if va <= r < va + max(vs, rs):
                return r - va + ro
        return None

    imports = []
    if len(dd) > 1 and dd[1][0]:
        p = rva2off(dd[1][0])
        while p is not None and p + 20 <= len(b):
            name_rva = struct.unpack_from('<I', b, p + 12)[0]
            if not name_rva:
                break
            q = rva2off(name_rva)
            if q is None:
                imports.append('?')
            else:
                imports.append(b[q:b.index(b'\0', q)].decode('latin1'))
            p += 20
            if len(imports) > 200:
                break
    ent = {}
    for n, va, vs, ro, rs in secs:
        d = b[ro:ro + rs]
        if d:
            c = collections.Counter(d)
            import math
            ent[n] = round(-sum(v / len(d) * math.log2(v / len(d)) for v in c.values()), 2)
    ver = {}
    for k in ('CompanyName', 'FileDescription', 'FileVersion', 'ProductName', 'ProductVersion',
              'OriginalFilename', 'InternalName', 'LegalCopyright'):
        m = re.search(re.escape(k.encode('utf-16le')) + rb'\0\0(?:\0\0)?((?:[^\0].|\0[^\0])*?)\0\0', b)
        if m:
            try:
                ver[k] = m.group(1).decode('utf-16le', 'replace').strip('\0').strip()
            except Exception:
                pass
    return {'machine': hex(mach), 'pe32+': pe32p, 'subsystem': sub,
            'dll': bool(chars & 0x2000),
            'timestamp': datetime.datetime.fromtimestamp(tstamp, datetime.UTC).strftime('%Y-%m-%d %H:%M:%S') if tstamp else 0,
            'sections': [(s[0], s[4], ent.get(s[0])) for s in secs],
            'imports': imports, 'version': ver,
            'signed': len(dd) > 4 and dd[4][0] != 0}


# ---------------------------------------------------------------- 원본 파일 분류
def classify(path, b):
    name = os.path.basename(path)
    ext = os.path.splitext(name)[1].lower()
    m = b[:16]
    info = {}
    if b[:2] == b'MZ':
        info['format'] = 'PE'
        info['pe'] = pe_info(b)
    elif name.endswith('.chi'):
        info['format'] = 'CHI archive'
        try:
            info['magic'] = b[:64].decode('utf-16le').strip('\0')
        except Exception:
            pass
    elif m[:4] == b'SZDD':
        info['format'] = 'SZDD (MS compress.exe)'
    elif m[:4] == b'MSCF':
        info['format'] = 'CAB'
    elif m[:2] == b'\x78\xda' or m[:2] == b'\x78\x9c':
        info['format'] = 'zlib'
        try:
            raw = zlib.decompress(b)
            info['zlib_raw'] = len(raw)
            info['zlib_head'] = raw[:64].hex()
        except Exception as ex:
            info['zlib_err'] = str(ex)
    elif m[:4] == b'GS11':
        info['format'] = 'GS11 (Gsxs)'
    elif m[:4] == b'PIN1':
        info['format'] = 'PIN1 S-container'
    elif m[:2] == b'\xff\xfe' or (len(b) > 4 and b[1] == 0 and b[3] == 0 and 32 <= b[0] < 127):
        t = b.decode('utf-16le', 'replace').lstrip('﻿')
        info['format'] = 'text utf-16le'
        info['text_lines'] = t.count('\n') + 1
        info['text_head'] = t[:300]
    elif m.startswith(b'AhnLab'):
        info['format'] = 'AhnLab Security Core Data (암호화)'
    elif all(32 <= c < 127 or c in (9, 10, 13) for c in b[:512]) and b:
        t = b.decode('cp949', 'replace')
        info['format'] = 'text'
        info['text_lines'] = t.count('\n') + 1
        info['text_head'] = t[:400]
    elif m[:2] == b'BM':
        info['format'] = 'BMP'
        w, h = struct.unpack_from('<ii', b, 18)
        info['bmp'] = (w, h, struct.unpack_from('<H', b, 28)[0])
    else:
        info['format'] = 'binary (미상)'
    info['magic16'] = m.hex()
    return info


def scan_sources():
    rows = []
    for dp, dns, fns in os.walk(ROOT):
        rel = os.path.relpath(dp, ROOT).replace('\\', '/')
        if rel == '.':
            dns[:] = [d for d in dns if d not in WORK_DIRS]
            fns = [f for f in fns if f not in WORK_FILES]
        for f in sorted(fns):
            p = os.path.join(dp, f)
            r = os.path.relpath(p, ROOT).replace('\\', '/')
            b = open(p, 'rb').read()
            row = {'path': r, 'size': len(b), 'mtime': ts(p), 'sha256': sha(b)}
            if f in NOT_SHIPPED and '/' not in r:
                row['provenance'] = NOT_SHIPPED[f]
            if f.endswith('.chi'):
                row['format'] = 'CHI archive'
                row['magic'] = b[:64].decode('utf-16le', 'replace').split('\0')[0]
            else:
                row.update(classify(p, b))
            rows.append(row)
    return rows


# ---------------------------------------------------------------- 로그 요약
def log_summary(path):
    b = open(path, 'rb').read()
    t = b.decode('utf-16le', 'replace') if b[1:2] == b'\0' else b.decode('cp949', 'replace')
    lines = [l for l in t.splitlines() if l.strip()]
    dates = re.findall(r'(20\d\d)[/.-] ?(\d{1,2})[/.-] ?(\d{1,2})', t)
    tags = collections.Counter(re.findall(r'\[([A-Z][A-Za-z_]{2,})\]', t))
    return {'lines': len(lines), 'first': lines[0][:200] if lines else '', 'last': lines[-1][:200] if lines else '',
            'date_min': '-'.join(min(dates)) if dates else None, 'date_max': '-'.join(max(dates, key=lambda d: (int(d[0]), int(d[1]), int(d[2])))) if dates else None,
            'tags': tags.most_common(15)}


# ---------------------------------------------------------------- 추출본
def scan_extracted():
    base = os.path.join(ROOT, 'extracted', 'official')
    by_ext = collections.defaultdict(lambda: {'n': 0, 'bytes': 0, 'magic': collections.Counter(), 'dirs': collections.Counter()})
    bml = collections.defaultdict(lambda: {'n': 0, 'roots': collections.Counter(), 'child': collections.Counter(), 'bad': 0})
    xml_bad = []
    for dp, dns, fns in os.walk(base):
        rel = os.path.relpath(dp, base).replace('\\', '/')
        top = rel.split('/')[0]
        for f in fns:
            p = os.path.join(dp, f)
            ext = f.rsplit('.', 1)[-1].lower() if '.' in f else ''
            if f.endswith('.bml.xml'):
                ext = 'bml.xml'
            with open(p, 'rb') as fh:
                head = fh.read(16)
            sz = os.path.getsize(p)
            e = by_ext[ext]
            e['n'] += 1
            e['bytes'] += sz
            e['dirs'][top] += 1
            if ext in ('xs', 'smy', 'trn'):
                mg = head[:12].decode('latin1')
            elif ext == 'ava':
                mg = head[:16].hex()
            elif ext == 'nav':
                mg = head[:8].hex()
            elif ext == 'dttb':
                mg = head[:4].decode('latin1')
            else:
                mg = head[:4].hex()
            e['magic'][mg] += 1
            if ext == 'bml.xml':
                key = top + '/' + (rel.split('/')[1] if '/' in rel else '')
                g = bml[key]
                g['n'] += 1
                try:
                    r = ET.parse(p).getroot()
                    g['roots'][r.tag] += 1
                    for c in r:
                        g['child'][c.tag] += 1
                except Exception as ex:
                    g['bad'] += 1
                    xml_bad.append((os.path.relpath(p, base), str(ex)[:80]))
    ext_out = {k: {'n': v['n'], 'bytes': v['bytes'], 'dirs': dict(v['dirs']),
                   'magic_top': v['magic'].most_common(6), 'magic_kinds': len(v['magic'])}
               for k, v in sorted(by_ext.items(), key=lambda kv: -kv[1]['n'])}
    bml_out = {k: {'n': v['n'], 'roots': v['roots'].most_common(8), 'children_top': v['child'].most_common(12), 'parse_fail': v['bad']}
               for k, v in sorted(bml.items())}
    return ext_out, bml_out, xml_bad


def chi_map():
    """official-files.tsv → 아카이브별 최상위 폴더·파일 수."""
    m = collections.defaultdict(lambda: collections.Counter())
    p = os.path.join(ROOT, 'analysis', 'chi', 'official-files.tsv')
    for line in open(p, encoding='utf-8'):
        a = line.rstrip('\n').split('\t')
        if len(a) >= 3:
            m[a[0]][a[1].split('/')[0]] += 1
    return {k: dict(v) for k, v in sorted(m.items())}


def main():
    os.makedirs(OUT, exist_ok=True)
    src = scan_sources()
    logs = {}
    for r in src:
        if r['path'].lower().endswith('.log'):
            logs[r['path']] = log_summary(os.path.join(ROOT, r['path']))
    cm = chi_map()
    for r in src:
        if r['path'].startswith('Data/') and r['path'].endswith('.chi'):
            c = cm.get(os.path.basename(r['path']), {})
            r['chi_files'] = sum(c.values())
            r['chi_top'] = c
    json.dump(src, open(os.path.join(OUT, 'source-files.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    json.dump(logs, open(os.path.join(OUT, 'logs.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    ext, bml, bad = scan_extracted()
    json.dump({'by_ext': ext, 'bml_by_folder': bml, 'xml_parse_fail': bad},
              open(os.path.join(OUT, 'extracted-official.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    fmt = collections.Counter(r.get('format') for r in src)
    print('source files', len(src), dict(fmt))
    print('chi archives', sum(1 for r in src if r.get('format') == 'CHI archive'),
          'files in tsv', sum(r.get('chi_files', 0) for r in src))
    print('extracted', sum(v['n'] for v in ext.values()), 'xml fail', len(bad))


if __name__ == '__main__':
    main()
