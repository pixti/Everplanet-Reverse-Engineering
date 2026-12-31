"""DTTB 필드 이름 복원 — 클라 자신의 두 리더가 같은 구조체 오프셋에 쓰는지 대조 (item_flag_names.py 일반화).

  1. DTTB 역직렬화 (bN = presence 비트) — Unicorn 실행(tools/dttb_emu.py), bN 마다 첫 기록 주소 → 레코드 오프셋
  2. 같은 테이블의 XML 로더 — 속성 이름 비교 `mov ecx, L"name"` + 비교 루프 뒤, 레코드 포인터에 `add/lea reg, imm`
     (또는 `[reg+imm]` 직접 기록) → 이름별 오프셋
  두 오프셋이 같으면 이름 채택 (CONFIRMED). XML 쪽 오프셋을 못 뽑은 이름은 순서 근거만 (LIKELY 후보, 따로 표기).

실행: Python313 (unicorn/capstone/pefile)   python tools/dttb_field_names.py [테이블...]
출력: analysis/catalog/dttb-field-names.json
"""
import json, os, re, struct, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import dttb_emu as de, dttb_parse as dp, dttb_scan as ds
from capstone import Cs, CS_ARCH_X86, CS_MODE_32
import pefile

OUT = os.path.join('analysis', 'catalog', 'dttb-field-names.json')
MAX_RECORDS = 4000


def load_pe():
    pe = pefile.PE(de.EXE)
    base, img = pe.OPTIONAL_HEADER.ImageBase, pe.get_memory_mapped_image()
    text = [s for s in pe.sections if s.Name.startswith(b'.text')][0]
    return base, img, base + text.VirtualAddress, img[text.VirtualAddress:text.VirtualAddress + text.Misc_VirtualSize]


def wstr_at(img, base, va):
    o = va - base
    if o < 0 or o >= len(img) - 2:
        return None
    m = re.match(rb'((?:[A-Za-z0-9_][\x00]){2,64})\x00\x00', img[o:o + 140])
    return m.group(1).decode('utf-16-le') if m else None


def all_wstr_refs(base, img, tva, tc):
    """[(addr, name)] for every `mov ecx, L"identifier"` (any compare style)."""
    out = []
    for m in re.finditer(rb'\xb9(....)', tc, re.S):
        s = wstr_at(img, base, struct.unpack('<I', m.group(1))[0])
        if s:
            out.append((tva + m.start(), s))
    return out


def compare_sites(base, img, tva, tc):
    """[(addr, name)] for `mov ecx, L"name"` immediately followed by a wide-char compare loop."""
    out = []
    for m in re.finditer(rb'\xb9(....)', tc, re.S):
        va = struct.unpack('<I', m.group(1))[0]
        s = wstr_at(img, base, va)
        if not s:
            continue
        h = tva + m.start()
        nxt = img[h - base + 5:h - base + 24]
        if b'\x66\x8b' in nxt[:6] or b'\x66\x3b' in nxt[:12]:       # mov dx, word ptr / cmp dx, word ptr
            out.append((h, s))
    return out


SKIP_REG = re.compile(r'^(esp|ebp)')


def store_offset(md, img, base, start, end):
    """first record-relative offset used after the compare at `start` (segment up to `end`)."""
    code = img[start - base:end - base]
    seen_test = False
    for ins in md.disasm(code, start):
        op, s = ins.mnemonic, ins.op_str
        if (op == 'test' and s in ('bl, bl', 'al, al', 'cl, cl', 'dl, dl')) or                 (op == 'cmp' and re.match(r'byte ptr \[esp \+ (0x[0-9a-f]+|\d+)\], 0$', s)):
            seen_test = True
            continue
        if not seen_test:
            continue
        m = re.match(r'(e[a-z]{2}), (0x[0-9a-f]+|\d+)$', s)
        if op == 'add' and m and not SKIP_REG.match(m.group(1)):
            v = int(m.group(2), 0)
            if 0 < v < 0x800:
                return v, hex(ins.address)
        m = re.match(r'(e[a-z]{2}), (?:dword ptr )?\[(e[a-z]{2}) \+ (0x[0-9a-f]+|\d+)\]$', s)
        if op == 'lea' and m and not SKIP_REG.match(m.group(2)):
            v = int(m.group(3), 0)
            if 0 < v < 0x800:
                return v, hex(ins.address)
        m = re.match(r'(?:byte|word|dword|qword) ptr \[(e[a-z]{2}) \+ (0x[0-9a-f]+|\d+)\](?:, |$)', s)
        if op in ('mov', 'fstp', 'fst', 'movss', 'movsd', 'movq', 'movups', 'movdqu') and m and not SKIP_REG.match(m.group(1)):
            v = int(m.group(2), 0)
            if 0 < v < 0x800:
                return v, hex(ins.address)
    return None, None


def xml_clusters(base, img, tva, tc):
    md = Cs(CS_ARCH_X86, CS_MODE_32)
    sites = sorted(compare_sites(base, img, tva, tc))
    clusters, cur = [], []
    for i, (a, n) in enumerate(sites):
        if cur and a - cur[-1][0] > 0x600:
            clusters.append(cur); cur = []
        cur.append((a, n))
    if cur:
        clusters.append(cur)
    out = []
    for c in clusters:
        rows = []
        for i, (a, n) in enumerate(c):
            end = c[i + 1][0] if i + 1 < len(c) else a + 0x200
            off, at = store_offset(md, img, base, a, min(end, a + 0x400))
            rows.append(dict(addr=hex(a), name=n, offset=off, store_insn=at))
        out.append(rows)
    return out


def dttb_offsets(name, emu, want_bits):
    """bN -> first record-relative store offset; runs until every present bit (want_bits) is seen."""
    s = ds.schema(name)
    rs = de.find_resize(s['loaddttb'], s['deser']) if s['loaddttb'] else None
    conv = de.find_conv(s['loaddttb'], s['deser'])
    emu.setup(s['deser'], s['loc'], s['K'], s['stride'], rs, conv)
    found, tried = {}, set()
    for rid, K, body in dp.records(name):
        try:
            log, used = emu.run(body)
        except Exception:
            continue
        rec = emu._u32(emu.heap_base) if rs else emu.heap_base
        for j, (bit, kind, chunk) in enumerate(log):
            if not isinstance(bit, int) or bit in found:
                continue
            tried.add(bit)
            if j in emu.addrs:
                off = emu.addrs[j] - rec
                if 0 <= off < (s['stride'] or 0x1000):
                    found[bit] = dict(offset=off, read_size=len(chunk), kind=kind, sample_record=rid)
        if want_bits <= set(found) | (tried - set(found)) and len(tried) >= len(want_bits):
            break
    return found, s


STR_NAME = re.compile(r'(^name$|^title$|^desc|Desc$|^text$|Text$|^dev(Comment|EnglishName|NoTranCc|Summary)$|Path$|Sfx$|Fx$|^say$|Sound$|Visual$|^modelName$|^modelPath$)')


def type_ok(name, vals):
    """attribute name vs decoded DTTB values: string-like names need strings, is*/flags need small ints."""
    if not vals:
        return True
    strs = sum(1 for v in vals if isinstance(v, str))
    ints = sum(1 for v in vals if isinstance(v, int) and not isinstance(v, bool))
    if STR_NAME.search(name) and not name.endswith('Id') and ints > strs:
        return False
    if re.match(r'^is[A-Z]', name) and strs > ints:
        return False
    return True


def split_runs(clusters):
    runs = []
    for c in clusters:
        cur = []
        for r in c:
            if r['name'] == 'id' and cur:
                runs.append(cur); cur = []
            cur.append(r)
        if cur:
            runs.append(cur)
    return runs


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    only = set(sys.argv[1:])
    base, img, tva, tc = load_pe()
    clusters = xml_clusters(base, img, tva, tc)
    runs = split_runs(clusters)
    refs = all_wstr_refs(base, img, tva, tc)
    emu = de.DeserEmu()
    result = {}
    for name in ds.TABLES:
        if only and name not in only:
            continue
        if name in ('GeneralScriptTable', 'MapRegenRateTable'):
            continue
        inv = json.load(open(os.path.join('analysis', 'dttb-json', name + '.json'), encoding='utf-8'))
        want = {int(k[1:]) for r in inv for k in r if re.fullmatch(r'b\d+', k)}
        try:
            dt, s = dttb_offsets(name, emu, want)
        except Exception as e:
            print(name, 'dttb emu failed', e); continue
        offs = {v['offset']: b for b, v in dt.items()}
        near = [r for r in runs if abs(int(r[0]['addr'], 16) - s['deser']) <= 0x10000]
        scored = sorted(((len({offs[x['offset']] for x in r if x['offset'] in offs}), r) for r in near),
                        key=lambda t: (t[1][0]['name'] != 'id', -t[0], abs(int(t[1][0]['addr'], 16) - s['deser'])))   # main loader (starts with id) first
        used_runs = [r for sc, r in scored if sc > 0]
        score = 0
        fields = {}
        for b, v in sorted(dt.items()):
            fields['b%d' % b] = dict(dttb_offset=hex(v['offset']), read_size=v['read_size'], kind=str(v['kind']), sample_record=v['sample_record'],
                                     name=None, status='UNKNOWN')
        vals = {}
        for row in inv:
            for k, v in row.items():
                if k.startswith('b') and v not in (None, '', [], {}) and len(vals.setdefault(k, [])) < 50:
                    vals[k].append(v)
        for r in [x for run in used_runs for x in run]:
            if r['offset'] in offs:
                f = fields['b%d' % offs[r['offset']]]
                if not type_ok(r['name'], vals.get('b%d' % offs[r['offset']], [])):
                    f.setdefault('rejected', []).append(r['name'])
                    continue
                if f['name']:
                    if f['name'] != r['name']:
                        f.setdefault('also', []).append(r['name'])
                    continue
                lists = sum(1 for v in vals.get('b%d' % offs[r['offset']], []) if isinstance(v, list))
                if lists > len(vals.get('b%d' % offs[r['offset']], [])) / 2:
                    # 묶음(목록) 필드: 첫 기록 오프셋만 일치 — 첫 칸의 이름일 수 있음
                    f.update(name=r['name'], status='PARTIAL', xml_compare=r['addr'], xml_store=r['store_insn'],
                             basis='목록 값 필드 — 첫 기록 오프셋만 XML 속성과 일치 (첫 칸 이름 / 묶음 전체 의미 아님)')
                else:
                    f.update(name=r['name'], status='CONFIRMED', xml_compare=r['addr'], xml_store=r['store_insn'])
                score += 1
        xml_rows = sorted([x for run in used_runs for x in run], key=lambda x: int(x['addr'], 16))
        if xml_rows:
            # 다른 비교 방식(함수 호출)으로 처리되는 속성도 순서 추정에 쓰도록 같은 구간의 이름 참조를 끼워 넣음
            have = {x['addr'] for x in xml_rows}
            main = [x for x in used_runs[0]]
            lo, hi = int(main[0]['addr'], 16), int(main[-1]['addr'], 16) + 0x1000
            extra = [dict(addr=hex(a), name=n, offset=None, store_insn=None) for a, n in refs
                     if lo <= a <= hi and hex(a) not in have]
            xml_rows = sorted(xml_rows + extra, key=lambda x: int(x['addr'], 16))
        # 순서 추정: 확정된 앞뒤 필드 사이에 XML 이름(오프셋 미추출)이 1개 남고 bN 도 1개 남으면 LIKELY
        pos = {r['addr']: i for i, r in enumerate(xml_rows)}
        conf = [(int(k[1:]), pos[f['xml_compare']]) for k, f in fields.items()
                if f['status'] == 'CONFIRMED' and f.get('xml_compare') in pos]
        bits = sorted(int(k[1:]) for k in fields)
        todo = []
        for k, f in fields.items():
            if f['status'] != 'UNKNOWN':
                continue
            b = int(k[1:])
            lo = max([c for c in conf if c[0] < b], default=None)
            hi = min([c for c in conf if c[0] > b], default=None)
            if not lo or (hi and hi[1] <= lo[1]):
                continue
            # 다음 이름이 같은 로더(가까운 주소) 안일 때만
            seg = xml_rows[lo[1] + 1:hi[1] if hi else len(xml_rows)]
            gap_names = []
            prev = int(xml_rows[lo[1]]['addr'], 16)
            for r in seg:
                if int(r['addr'], 16) - prev > 0x400:
                    break
                prev = int(r['addr'], 16)
                if r['offset'] is None or int(r['offset']) not in offs:
                    gap_names.append(r)
            gap_bits = [x for x in bits if lo[0] < x < (hi[0] if hi else 10 ** 6) and fields['b%d' % x]['status'] == 'UNKNOWN']
            ok = len(gap_names) == len(gap_bits) if hi else len(gap_names) >= len(gap_bits)
            if ok and gap_bits:
                cand = gap_names[gap_bits.index(b)]['name']
                vl = vals.get(k, [])
                if type_ok(cand, vl) and sum(1 for v in vl if isinstance(v, list)) <= len(vl) / 2:
                    todo.append((f, dict(name=cand, status='LIKELY',
                                         basis='XML 순서 (앞뒤 확정 필드 사이 1:1)' if hi else 'XML 순서 (마지막 확정 필드 뒤 연속, 뒤쪽 앵커 없음)')))
        for f, u in todo:
            f.update(u)
        result[name] = dict(deser=hex(s['deser']), stride=hex(s['stride'] or 0), xml_loader=xml_rows[0]['addr'] if xml_rows else None,
                            matched=score, xml_names=[dict(name=r['name'], offset=hex(r['offset']) if r['offset'] is not None else None)
                                                      for r in xml_rows], fields=fields)
        print('%-20s bits %3d  xml names %3d  matched %3d' % (name, len(dt), len(xml_rows), score))
    old = json.load(open(OUT, encoding='utf-8')) if os.path.exists(OUT) and only else {}
    old.update(result)
    json.dump(old, open(OUT, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)


if __name__ == '__main__':
    main()
