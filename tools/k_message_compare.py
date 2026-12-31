"""K (GameClient_DP.exe, memory dump of the Korean build 1842) vs T1 (GameClient.exe, build 1828):
per-class comparison of the message deserializer (read) functions. Static only - nothing is executed.

Class -> vtable is found independently in each exe from its OWN class registry (message classes have no RTTI:
only 150 '.?AV' type descriptors exist in either exe and none is a message class):
  static initializers  push parent; push factory; push size; push arg; mov ecx, "<Class>"; mov edi, info; call Register
  (T1 Register 0xae8680 = dttb_emu.REGISTER; the K Register is located by its instruction signature)
  -> factory -> first `mov dword ptr [reg], <vtable>` in the factory or in a constructor it calls (depth 2).
read function = vtable[3] (vtable + 0xC), write function = vtable[5] (+0x14) - the layout of proto-catalog.json
(the static T1 path is checked against the T1 catalog's own vtable values).

Function comparison: instruction stream normalised (mnemonic + operands, hex constants >= 0x10000 replaced by 'A'),
read until 'ret'. Direct call targets are followed pairwise (same call position in both functions) up to depth 2.
  CONFIRMED_SAME  read (and followed callees) identical; addresses may differ
  DIFFERENT       both sides found, instruction streams differ (first difference recorded)
  K_ONLY / T1_ONLY  class registered in one exe only
  UNKNOWN         class in the T1 catalog but its K registration / vtable / read function could not be located

Inputs (read only): EverPlanet_Free_Server/GameClient.exe, GameClient_DP.exe, analysis/net/proto-catalog.json
Output: analysis/catalog/korean-client-message-compare.json

usage:  python tools/k_message_compare.py
"""
import collections, hashlib, json, os, re, struct
import pefile
from capstone import Cs, CS_ARCH_X86, CS_MODE_32

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
J = lambda *p: os.path.join(ROOT, *p)
OUT = J('analysis', 'catalog', 'korean-client-message-compare.json')
md = Cs(CS_ARCH_X86, CS_MODE_32)
ADDR = re.compile(r'0x[0-9a-f]{5,}')
PROLOGUE = bytes([0x55, 0x8B, 0xEC])
T1_REGISTER = 0xae8680


class Image:
    def __init__(self, path):
        self.path = path
        self.pe = pefile.PE(path, fast_load=True)
        self.d = open(path, 'rb').read()
        self.base = self.pe.OPTIONAL_HEADER.ImageBase
        self.sha256 = hashlib.sha256(self.d).hexdigest()
        self.cache = {}

    def off(self, va):
        try:
            o = self.pe.get_offset_from_rva(va - self.base)
            return o if o is not None and 0 <= o < len(self.d) else None
        except Exception:
            return None

    def u32(self, va):
        o = self.off(va)
        return struct.unpack_from('<I', self.d, o)[0] if o is not None and o + 4 <= len(self.d) else None

    def exec_ranges(self):
        return [(self.base + x.VirtualAddress, x.PointerToRawData, x.SizeOfRawData)
                for x in self.pe.sections if x.Characteristics & 0x20000000]

    def func(self, va, maxn=600):
        key = (va, maxn)
        if key in self.cache:
            return self.cache[key]
        o = self.off(va)
        if o is None:
            self.cache[key] = (None, None)
            return self.cache[key]
        seq, calls = [], []
        furthest = va                       # furthest in-function branch target seen so far
        prev_terminal = False               # previous instruction was ret / unconditional jmp
        for ins in md.disasm(self.d[o:o + 8000], va):
            # a new function (push ebp after ret/jmp) or int3 padding ends the current one even if an earlier
            # branch seemed to point further (jump tables / data are not followed)
            if ins.mnemonic == 'int3' or (prev_terminal and ins.mnemonic == 'push' and ins.op_str == 'ebp'):
                break
            prev_terminal = ins.mnemonic in ('ret', 'jmp')
            seq.append(ins.mnemonic + ' ' + ADDR.sub('A', ins.op_str))
            if ins.mnemonic == 'jmp' and ins.op_str.startswith('dword ptr [') and '*4' in ins.op_str:
                # switch / jump-table dispatch: the table is data and the case bodies are not followed
                seq.append('<JUMP_TABLE: not followed>')
                break
            tgt = int(ins.op_str, 16) if re.match(r'0x[0-9a-f]+$', ins.op_str) else None
            if ins.mnemonic == 'call' and tgt is not None:
                calls.append((len(seq) - 1, tgt))
            elif ins.mnemonic.startswith('j') and tgt is not None:
                if va <= tgt <= ins.address + 0x800:
                    furthest = max(furthest, tgt)
                elif ins.mnemonic == 'jmp':
                    # far unconditional jump = tail call: compared as a callee; the function ends here
                    # unless an earlier branch still targets code after this point
                    calls.append((len(seq) - 1, tgt))
                    if furthest <= ins.address:
                        break
            if ins.mnemonic == 'ret' and furthest <= ins.address:
                break
            if len(seq) >= maxn:
                break
        self.cache[key] = (seq, calls)
        return self.cache[key]

    def find_function(self, seq, k=24):
        """VAs of functions (starting with push ebp; mov ebp, esp) whose first k normalised instructions equal seq[:k]."""
        key = tuple(seq[:k])
        hits = []
        for va0, raw, size in self.exec_ranges():
            seg = self.d[raw:raw + size]
            i = seg.find(PROLOGUE)
            while i >= 0:
                s_, _ = self.func(va0 + i, maxn=k)
                if s_ and tuple(s_[:k]) == key:
                    hits.append(va0 + i)
                i = seg.find(PROLOGUE, i + 1)
        return hits

    def call_sites(self, target):
        out = []
        for va0, raw, size in self.exec_ranges():
            seg = self.d[raw:raw + size]
            i = seg.find(b'\xe8')
            while 0 <= i < len(seg) - 5:
                if (va0 + i + 5 + struct.unpack_from('<i', seg, i + 1)[0]) & 0xffffffff == target:
                    out.append(va0 + i)
                i = seg.find(b'\xe8', i + 1)
        return out

    def cstr(self, va):
        o = self.off(va)
        if o is None:
            return None
        e = self.d.find(b'\0', o)
        try:
            s = self.d[o:e].decode('ascii')
        except UnicodeDecodeError:
            return None
        return s if s and s.isprintable() else None

    def registry(self, register_va):
        reg = {}
        for cs in self.call_sites(register_va):
            ins = None
            for back in range(40, 8, -1):
                o = self.off(cs - back)
                if o is None:
                    continue
                lst = list(md.disasm(self.d[o:o + back + 5], cs - back))
                if lst and lst[-1].address == cs:
                    ins = lst
                    break
            if not ins:
                continue
            pushes = [x.op_str for x in ins if x.mnemonic == 'push']
            ecx = [x.op_str for x in ins if x.mnemonic == 'mov' and x.op_str.startswith('ecx, 0x')]
            if len(pushes) < 4 or not ecx:
                continue
            name = self.cstr(int(ecx[-1][5:], 16))
            if not name:
                continue
            try:
                reg[name] = dict(factory=int(pushes[-3], 0), size=int(pushes[-2], 0), call_site=cs)
            except ValueError:
                continue
        return reg

    def vtable_of(self, factory, depth=2):
        """factory = allocate + call constructor. In a constructor the base-class vtable is stored first and the
        derived one overwrites it, so the LAST `mov dword ptr [reg], <ptr to code pointers>` is taken. Callees are
        tried last-first (the first call in a factory is the allocator)."""
        o = self.off(factory)
        if o is None:
            return None
        calls, stores = [], []
        for ins in md.disasm(self.d[o:o + 1200], factory):
            m = re.match(r'dword ptr \[(e[a-z]{2})\], (0x[0-9a-f]+)$', ins.op_str)
            if ins.mnemonic == 'mov' and m:
                v = int(m.group(2), 16)
                first = self.u32(v)
                if first is not None and self.off(first) is not None and v != first:
                    stores.append(v)
            if ins.mnemonic == 'call' and ins.op_str.startswith('0x'):
                calls.append(int(ins.op_str, 16))
            if ins.mnemonic == 'ret':
                break
        if stores:
            return stores[-1]
        if depth > 0:
            for c in reversed(calls):
                v = self.vtable_of(c, depth - 1)
                if v:
                    return v
        return None


def compare(t1, k, a, b, depth=2, seen=None):
    seen = seen if seen is not None else set()
    if (a, b) in seen:
        return True, None
    seen.add((a, b))
    sa, ca = t1.func(a)
    sb, cb = k.func(b)
    if sa is None or sb is None:
        return False, dict(reason='unreadable', t1=hex(a), k=hex(b))
    if sa != sb:
        i = next((i for i, (x, y) in enumerate(zip(sa, sb)) if x != y), min(len(sa), len(sb)))
        return False, dict(reason='instructions differ', t1=hex(a), k=hex(b), t1_len=len(sa), k_len=len(sb), first_diff=i,
                           t1_ins=sa[i] if i < len(sa) else None, k_ins=sb[i] if i < len(sb) else None)
    partial = '<JUMP_TABLE: not followed>' in sa
    if depth > 0:
        for (pa, ta), (pb, tb) in zip(ca, cb):
            same, det = compare(t1, k, ta, tb, depth - 1, seen)
            if not same:
                return False, dict(reason='callee differs', at=pa, callee=det)
            partial = partial or bool(det and det.get('partial'))
    return True, dict(t1=hex(a), k=hex(b), length=len(sa), callees_checked=len(ca), partial=partial)


def class_hash(name):
    h = 0
    for ch in name:
        h = (h * 0x1003f + ord(ch)) & 0x7fffffff
    return h or 1


def main():
    t1 = Image(J('EverPlanet_Free_Server', 'GameClient.exe'))
    k = Image(J('GameClient_DP.exe'))
    cat = {e['name']: e for e in json.load(open(J('analysis', 'net', 'proto-catalog.json'), encoding='utf-8'))}
    reg_seq, _ = t1.func(T1_REGISTER)
    k_register = k.find_function(reg_seq)
    print('K Register candidates', [hex(x) for x in k_register])
    reg1 = t1.registry(T1_REGISTER)
    regk = k.registry(k_register[0]) if len(k_register) == 1 else {}
    vt1 = {n: t1.vtable_of(r['factory']) for n, r in reg1.items()}
    vtk = {n: k.vtable_of(r['factory']) for n, r in regk.items()}
    check = collections.Counter()
    for n, e in cat.items():
        v = vt1.get(n)
        if n not in reg1:
            check['t1_not_in_static_registry'] += 1
        elif v is None:
            check['t1_vtable_not_found'] += 1
        else:
            check['t1_vtable_match' if v == int(e['vtable'], 16) else 't1_vtable_differs'] += 1
    rows, cls = [], collections.Counter()
    for n in sorted(cat):
        e = cat[n]
        row = dict(name=n, hash_catalog=e['hash'], hash_computed='%08x' % class_hash(n), t1_vtable=e['vtable'],
                   t1_read=e['read_fn'], t1_write=e['write_fn'], skeleton_t1=e.get('skeleton'))
        kvt = vtk.get(n)
        if n not in regk:
            row.update(status='UNKNOWN' if (n.encode() + b'\0') in k.d else 'T1_ONLY', reason='not in K static registry')
        elif not kvt:
            row.update(status='UNKNOWN', reason='K vtable not found from factory', k_factory=hex(regk[n]['factory']))
        else:
            kr, kw = k.u32(kvt + 0xc), k.u32(kvt + 0x14)
            row.update(k_factory=hex(regk[n]['factory']), k_size=regk[n]['size'], t1_size=reg1.get(n, {}).get('size'),
                       k_vtable=hex(kvt), k_read=hex(kr) if kr else None, k_write=hex(kw) if kw else None)
            if not kr:
                row.update(status='UNKNOWN', reason='K vtable slot unreadable')
            else:
                same, det = compare(t1, k, int(e['read_fn'], 16), kr)
                wsame, wdet = compare(t1, k, int(e['write_fn'], 16), kw) if kw else (None, None)
                row.update(status='CONFIRMED_SAME' if same else 'DIFFERENT', read_detail=det, write_same=wsame,
                           write_detail=None if wsame else wdet, same_address=(int(e['read_fn'], 16) == kr))
        cls[row['status']] += 1
        rows.append(row)
    k_only = sorted(n for n in regk if n not in reg1)
    t1_only = sorted(n for n in reg1 if n not in regk)
    out = dict(generated_by='tools/k_message_compare.py', t1_exe=dict(path=t1.path, sha256=t1.sha256),
               k_dump=dict(path=k.path, sha256=k.sha256), k_register=[hex(x) for x in k_register],
               registry_sizes=dict(T1=len(reg1), K=len(regk)), t1_static_path_vs_catalog=dict(check),
               classes=len(rows), status_counts=dict(cls), k_only_registered_classes=k_only,
               t1_only_registered_classes=t1_only, rows=rows)
    json.dump(out, open(OUT, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('registry', len(reg1), len(regk), 't1 path check', dict(check))
    print('status', dict(cls))
    print('K-only registered', len(k_only), k_only[:30])
    print('T1-only registered', len(t1_only), t1_only[:30])
    for r in rows:
        if r['status'] != 'CONFIRMED_SAME':
            print(' ', r['name'], r['status'], json.dumps(r.get('read_detail') or r.get('reason'))[:220])


if __name__ == '__main__':
    main()
