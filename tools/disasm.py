"""Static disassembly / xref helper for 32-bit PE (capstone).
usage:
  python tools/disasm.py <pe> dis <va> [count]        disassemble
  python tools/disasm.py <pe> func <va>               disassemble from va until ret-padding
  python tools/disasm.py <pe> xref <va>               find imm32 / call / jmp references to va
  python tools/disasm.py <pe> str <va>                read string (ascii/utf16) at va
"""
import sys, struct, re, pefile
from capstone import Cs, CS_ARCH_X86, CS_MODE_32

class Image:
    def __init__(self, path):
        self.pe = pefile.PE(path)
        self.base = self.pe.OPTIONAL_HEADER.ImageBase
        self.img = self.pe.get_memory_mapped_image()
        self.md = Cs(CS_ARCH_X86, CS_MODE_32)
        self.imports = {}
        for d in getattr(self.pe, 'DIRECTORY_ENTRY_IMPORT', []):
            for i in d.imports:
                self.imports[i.address] = f"{d.dll.decode()}!{(i.name or str(i.ordinal).encode()).decode()}"
    def read(self, va, n): return self.img[va - self.base: va - self.base + n]
    def u32(self, va): return struct.unpack('<I', self.read(va, 4))[0]
    def code_sections(self):
        for s in self.pe.sections:
            if s.Characteristics & 0x20000000:
                yield self.base + s.VirtualAddress, s.Misc_VirtualSize
    def annotate(self, ins):
        out = f"{ins.address:08x}  {ins.mnemonic:6} {ins.op_str}"
        for m in re.finditer(r'0x([0-9a-f]{6,8})', ins.op_str):
            v = int(m.group(1), 16)
            if v in self.imports: out += f"   ; {self.imports[v]}"
            else:
                s = self.string_at(v)
                if s: out += f"   ; {s!r}"
        return out
    def string_at(self, va):
        try: b = self.read(va, 256)
        except Exception: return None
        if len(b) < 4: return None
        m = re.match(rb'((?:[\x20-\x7e]\x00){3,})', b)
        if m: return 'L' + m.group(1).decode('utf-16le')
        m = re.match(rb'([\x20-\x7e]{4,})\x00', b)
        if m: return m.group(1).decode()
        return None
    def dis(self, va, count=60):
        for i, ins in enumerate(self.md.disasm(self.read(va, count * 16), va)):
            if i >= count: break
            print(self.annotate(ins))
    def func(self, va, maxn=3000):
        for i, ins in enumerate(self.md.disasm(self.read(va, maxn * 16), va)):
            print(self.annotate(ins))
            if ins.mnemonic in ('ret', 'int3') and self.read(ins.address + ins.size, 1) in (b'\xcc', b'\x90'):
                break
            if i > maxn: break
    def xref(self, tgt):
        pat = struct.pack('<I', tgt)
        for sva, size in self.code_sections():
            data = self.read(sva, size)
            for m in re.finditer(re.escape(pat), data):
                print(f"imm  {sva + m.start():08x}")
            for m in re.finditer(rb'[\xe8\xe9]', data):
                off = m.start()
                if off + 5 > len(data): continue
                rel = struct.unpack('<i', data[off + 1:off + 5])[0]
                if sva + off + 5 + rel == tgt:
                    print(f"{'call' if data[off]==0xe8 else 'jmp '} {sva + off:08x}")

if __name__ == '__main__':
    im = Image(sys.argv[1]); cmd = sys.argv[2]; va = int(sys.argv[3], 16)
    if cmd == 'dis': im.dis(va, int(sys.argv[4]) if len(sys.argv) > 4 else 60)
    elif cmd == 'func': im.func(va)
    elif cmd == 'xref': im.xref(va)
    elif cmd == 'str': print(im.string_at(va))
