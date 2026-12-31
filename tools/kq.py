"""K exe query helper. usage: py -3.13 kq.py <cmd> args...
  name <MsgName>...      : string VA(s) + imm xrefs with 12 instrs context before/after
  dis <va> [n]           : disassemble
  func <va>              : until ret
  xref <va>              : imm / call refs
  str <text>             : find ascii + utf16 occurrences and their imm xrefs
"""
import sys, re, struct, pickle, os
sys.path.insert(0, r'F:\dev\EverPlanet\tools')
from disasm import Image

EXE = r'F:\dev\EverPlanet\GameClient_DP.exe'
im = Image(EXE)
codes = list(im.code_sections())
code_data = [(va, im.read(va, sz)) for va, sz in codes]
whole = im.img
base = im.base

def find_bytes(b):
    return [base + m.start() for m in re.finditer(re.escape(b), whole)]

def imm_refs(tgt):
    pat = struct.pack('<I', tgt)
    out = []
    for sva, data in code_data:
        for m in re.finditer(re.escape(pat), data):
            out.append(sva + m.start())
    return out

def call_refs(tgt):
    out = []
    for sva, data in code_data:
        for m in re.finditer(rb'[\xe8\xe9]', data):
            off = m.start()
            if off + 5 > len(data): continue
            rel = struct.unpack('<i', data[off + 1:off + 5])[0]
            if sva + off + 5 + rel == tgt:
                out.append(('call' if data[off] == 0xe8 else 'jmp', sva + off))
    return out

def context(va, before=40, after=60):
    # disassemble from va-before bytes, sync to an instruction boundary that hits va
    for back in range(before, 0, -1):
        start = va - back
        ins = list(im.md.disasm(im.read(start, back + after), start))
        if any(i.address <= va < i.address + i.size for i in ins):
            # check alignment to va's instruction start
            for i in ins:
                pass
            return ins
    return list(im.md.disasm(im.read(va, after), va))

def show(va, before=40, after=60):
    for i in context(va, before, after):
        mark = '>>' if i.address <= va < i.address + i.size else '  '
        print(mark, im.annotate(i))

cmd = sys.argv[1]
if cmd == 'name' or cmd == 'str':
    for t in sys.argv[2:]:
        hits = find_bytes(t.encode() + b'\x00') + find_bytes(t.encode('utf-16le') + b'\x00\x00')
        for h in hits:
            # make sure it's start of string
            if im.read(h - 1, 1) not in (b'\x00',) and not im.read(h - 2, 2) == b'\x00\x00':
                pass
            refs = imm_refs(h)
            print(f'== {t} @ {h:08x} refs {[hex(r) for r in refs]}')
            for r in refs[:6]:
                show(r, 30, 70)
                print('--')
elif cmd == 'dis':
    im.dis(int(sys.argv[2], 16), int(sys.argv[3]) if len(sys.argv) > 3 else 60)
elif cmd == 'func':
    im.func(int(sys.argv[2], 16))
elif cmd == 'xref':
    t = int(sys.argv[2], 16)
    print('imm', [hex(x) for x in imm_refs(t)])
    print('call', [(k, hex(x)) for k, x in call_refs(t)])
elif cmd == 'ctx':
    show(int(sys.argv[2], 16), int(sys.argv[3]) if len(sys.argv) > 3 else 40, int(sys.argv[4]) if len(sys.argv) > 4 else 80)

def msg_info(name):
    hits = [h for h in find_bytes(name.encode() + b'\x00') if im.read(h - 1, 1) == b'\x00']
    for h in hits:
        for r in imm_refs(h):
            if im.read(r - 1, 1) != b'\xb9':
                continue
            ins = context(r, 30, 20)
            factory = size = glob = None
            for k, i in enumerate(ins):
                if i.address == r - 1:
                    # previous pushes
                    pushes = [x for x in ins[:k] if x.mnemonic == 'push']
                    if len(pushes) >= 3:
                        factory = int(pushes[-3].op_str, 16); size = int(pushes[-2].op_str, 16)
                    nxt = ins[k + 1]
                    if nxt.mnemonic == 'mov' and nxt.op_str.startswith('edi'):
                        glob = int(nxt.op_str.split(',')[1], 16)
            vt = None
            if factory:
                for i in im.md.disasm(im.read(factory, 80), factory):
                    if i.mnemonic == 'mov' and i.op_str.startswith('dword ptr [eax],'):
                        vt = int(i.op_str.split(',')[1], 16)
                    if i.mnemonic == 'ret': break
            out = dict(name=name, factory=factory, size=size, glob=glob, vtable=vt)
            if vt:
                out['vt_refs'] = [hex(x) for x in imm_refs(vt) if not (factory <= x < factory + 0x40)]
                out['vfuncs'] = [hex(im.u32(vt + 4 * j)) for j in range(8)]
            if glob:
                out['handler_refs'] = []
                for x in imm_refs(glob + 8):
                    for i in im.md.disasm(im.read(x - 2, 20), x - 2):
                        if i.mnemonic == 'push' and i.op_str.startswith('0x'):
                            out['handler_refs'].append((hex(x), i.op_str)); break
            return out

if cmd == 'msg':
    for n in sys.argv[2:]:
        print(msg_info(n))

def func_start(va):
    d = im.read(va - 0x3000, 0x3000)
    i = d.rfind(b'\xcc\x55\x8b\xec')
    j = d.rfind(b'\xcc\xcc\x55\x8b\xec')
    return va - 0x3000 + i + 1
if cmd == 'start':
    print(hex(func_start(int(sys.argv[2], 16))))
if cmd == 'fdis':  # disasm whole function containing va, grep-friendly
    s = func_start(int(sys.argv[2], 16))
    im.func(s)
if cmd == 'writes':  # writes [reg+off] in range: writes <from> <len> <off>
    a = int(sys.argv[2], 16); n = int(sys.argv[3], 16); off = sys.argv[4]
    for i in im.md.disasm(im.read(a, n), a):
        if i.mnemonic == 'mov' and ('+ ' + off + '], ') in i.op_str and 'esp' not in i.op_str and 'ebp' not in i.op_str:
            print(hex(i.address), i.mnemonic, i.op_str)
