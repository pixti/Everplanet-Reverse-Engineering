"""Decode DTTB records by running the ORIGINAL per-record deserializer under Unicorn.

Why: the static scanner (dttb_scan.py) cannot size vcall/sub fields.  Here the real
deserializer (e.g. NpcRecord 0x8c29b0) runs against a fake reader object whose vtable
slots trap into Python.  Every reader call is logged together with the mask bit that the
deserializer tested last, so each record becomes {bit: [raw reads]} with exact sizes.
Nothing from the game is executed natively; only the one function under Unicorn.

Reader interface (DttbReader vtable 0xd8d3c4, thiscall):
  +0x20 ensure(n) -> bool     +0x24 read(dst, n) -> n     +0x30 readU32(&out)
  +0x28/+0x2c/+0x34 read u8/u16/u64 (built on +0x24)     +0x38 readObject(&obj)
CRT: malloc 0xc2dc0b, free 0xc2dbd1 are replaced by a bump allocator.

usage:
  python tools/dttb_emu.py NpcTable [N]          # dump first N decoded records
  python tools/dttb_emu.py NpcTable --json out/  # write out/NpcTable.json (all records)
  python tools/dttb_emu.py --all [out/]          # every table -> analysis/dttb-json (~1 min)
Then: tools/dttb_refs.py (ref maps), tools/dttb_profile.py (report), tools/dttb_export.py (csv/ids.tsv).

Also handled: polymorphic objects (+0x38 readObject via the static class registry),
per-table call conventions and record constructors (read from the loader), runtime
id->record hash_maps (fake, logged as refs), ReadWString calls (exact string typing).
"""
import sys, os, struct, json, re
sys.path.insert(0, os.path.dirname(__file__))
from unicorn import Uc, UC_ARCH_X86, UC_MODE_32, UC_HOOK_CODE, UC_PROT_ALL, UcError
from unicorn.x86_const import *
import pefile
from capstone import Cs, CS_ARCH_X86, CS_MODE_32
import dttb_parse as dp
import dttb_scan as ds

EXE = 'EverPlanet_Free_Server/GameClient.exe'
MALLOC, FREE = 0xc2dc0b, 0xc2dbd1
ATEXIT = 0xc2cb45
REGISTER = 0xae8680    # ClassRegistry::Register(ecx=name, edi=info, ...) -> hash map @0xea4734
TRAP = 0x0e000000          # reader vtable stubs + import stubs
STOP = 0x0dead000
STACK = 0x00100000
HEAP = 0x20000000
TEB = 0x7ffd0000
MEM_WRITER_VT = 0xd8dbec      # memory reader/writer used by TcpCom (start +8, cur +0xc, end +0x10)
WRITE_OBJECT = 0xae2ab0       # writer.writeObject(obj): u32 class hash + obj->vtable[+0x14](writer)
READ_OBJECT_WRAP = 0xbe83b0   # TcpCom recv: readObject into *edi (esi = reader)
VINT = 0xadcae0          # ReadVarInt (esi=reader, edi=&out)
WSTR = 0xadc820         # Reader_ReadWString(reader, &str): u32 chars + UTF-16
READER_VT = 0xd8d3c4   # DttbReader vtable in the exe
REGS = {'eax': UC_X86_REG_EAX, 'ebx': UC_X86_REG_EBX, 'ecx': UC_X86_REG_ECX, 'edx': UC_X86_REG_EDX,
        'esi': UC_X86_REG_ESI, 'edi': UC_X86_REG_EDI}
HASHMAP_FIND = 0x667590  # hash_map<int,T>::find(eax=this, &outIter, &key), ret 8
# runtime singletons (filled at game start, not by CRT init) that deserializers resolve ids in.
# In emulation each gets a fake empty object; find() on it answers "found" with a dummy value,
# because only the id (already logged as a read) matters for decoding.  See _fake_globals.
CRT_GLOBALS = {0xeb27ac: 0xe7b288}   # shared empty-string rep (set by static init 0xd02780)
DUMMY_TRAP = TRAP + 0x0e20
CALLEE_SAVED = (UC_X86_REG_EBX, UC_X86_REG_ESI, UC_X86_REG_EDI, UC_X86_REG_EBP)
OBJ_TRAMP = TRAP + 0x0e00
END_TRAMP = TRAP + 0x0e10

def class_hash(name):
    h = 0
    for c in name.encode('latin-1'):
        h = (h * 0x1003f + (c - 256 if c > 127 else c)) & 0xffffffff
    return (h & 0x7fffffff) or 1

class DeserEmu:
    def __init__(self, exe=EXE):
        pe = pefile.PE(exe)
        self.base = pe.OPTIONAL_HEADER.ImageBase
        img = bytearray(pe.get_memory_mapped_image())
        uc = self.uc = Uc(UC_ARCH_X86, UC_MODE_32)
        # import stubs: every IAT slot -> unique trap address (hit = unsupported import)
        self.imports = {}
        n = 0
        for d in getattr(pe, 'DIRECTORY_ENTRY_IMPORT', []):
            for i in d.imports:
                a = TRAP + 0x1000 + n * 4; n += 1
                self.imports[a] = '%s!%s' % (d.dll.decode(), (i.name or b'#%d' % i.ordinal).decode())
                struct.pack_into('<I', img, i.address - self.base, a)
        uc.mem_map(self.base, (len(img) + 0xfff) & ~0xfff)
        uc.mem_write(self.base, bytes(img))
        uc.mem_map(STACK, 0x100000)
        uc.mem_map(STOP, 0x1000); uc.mem_write(STOP, b'\xf4')
        uc.mem_map(TRAP, 0x10000); uc.mem_write(TRAP, b'\xc3' * 0x10000)
        uc.mem_map(HEAP, 0x10000000)
        uc.mem_map(TEB, 0x10000)
        # records are zero-filled instead of constructed: a refcounted string field is then
        # a NULL data pointer whose header sits at 0xfffffff8.  Map that page so the
        # release of the "old" string touches harmless memory (free is a no-op).
        uc.mem_map(0xfffff000, 0x1000)
        # derived-value code (e.g. Recipe -> item stat calc 0x992288) follows NULL pointers inside
        # the dummy looked-up objects.  A zero page lets it run; its results are not used, and
        # every record is still checked to consume exactly its recordLen bytes.
        uc.mem_map(0, 0x10000)
        # CRT-initialised globals the deserializers read (static init 0xd02780 etc.)
        for g, v in CRT_GLOBALS.items():
            uc.mem_write(g, struct.pack('<I', v))
        self._gdt(TEB)
        uc.mem_write(TEB, struct.pack('<I', 0xffffffff))
        # fake reader: object -> vtable(64 slots) -> TRAP+slot*16
        self.vt = TRAP + 0x800
        uc.mem_write(self.vt, b''.join(struct.pack('<I', TRAP + s * 16) for s in range(64)))
        # +0x28/+0x2c/+0x34 (read u8/u16/u64) are built on +0x24 -> run originals; +0x38 is trapped
        for off in (0x28, 0x2c, 0x34):
            uc.mem_write(self.vt + off, struct.pack('<I', self._u32(READER_VT + off)))
        self.reader = TRAP + 0x0f00
        uc.mem_write(self.reader, struct.pack('<I', self.vt))
        uc.hook_add(UC_HOOK_CODE, self._trap, begin=TRAP, end=TRAP + 0xffff)
        uc.hook_add(UC_HOOK_CODE, self._crt, begin=MALLOC, end=MALLOC)
        uc.hook_add(UC_HOOK_CODE, self._crt, begin=FREE, end=FREE)
        uc.hook_add(UC_HOOK_CODE, self._crt, begin=ATEXIT, end=ATEXIT)
        self.bithook = None
        self.heap_top = HEAP
        self._init_registry(bytes(img))
        self.pending = []           # +0x38 trampoline state: (return address, out ptr, entry esp)
        self._fake_globals(bytes(img))
        self.heap_base = self.heap_top          # per-record allocations start here
        uc.hook_add(UC_HOOK_CODE, self._find, begin=HASHMAP_FIND, end=HASHMAP_FIND)
        self.wstr = 0               # 2 = inside ReadWString before the length, 1 = before the chars
        uc.hook_add(UC_HOOK_CODE, self._wstr, begin=WSTR, end=WSTR)
        self.vskip = 0              # reader calls to swallow inside ReadVarInt
        uc.hook_add(UC_HOOK_CODE, self._vint, begin=VINT, end=VINT)

    def _init_registry(self, text):
        """reader+0x38 (read polymorphic object): u32 classHash -> runtime class registry
        (@0xea4734) -> info+0x10 factory() -> obj; *out = obj; obj->vtable[+0xc](reader).
        The registry is filled at CRT init by 1378 static initializers:
            push arg4(parent); push factory; push size; push arg1; mov ecx, "<Class>"; mov edi, info; call Register
        We parse those call sites statically; hash = h*0x1003f + ch over the ASCII name,
        & 0x7fffffff, 0 -> 1 (Register 0xae8739)."""
        md = Cs(CS_ARCH_X86, CS_MODE_32)
        self.classes = {}
        self.classinfo = {}         # name -> hash, factory, size, info (static ClassInfo), parent info
        i = text.find(b'\xe8')
        while i >= 0:
            if (self.base + i + 5 + struct.unpack_from('<i', text, i + 1)[0]) & 0xffffffff == REGISTER:
                for back in range(40, 8, -1):
                    ins = list(md.disasm(text[i - back:i + 5], self.base + i - back))
                    if ins and ins[-1].address == self.base + i:
                        break
                pushes = [x.op_str for x in ins if x.mnemonic == 'push']
                ecx = [x.op_str for x in ins if x.mnemonic == 'mov' and x.op_str.startswith('ecx, 0x')]
                if len(pushes) >= 4 and ecx:
                    na = int(ecx[-1][5:], 16) - self.base
                    name = text[na:text.index(b'\0', na)].decode('latin-1')
                    self.classes[class_hash(name)] = (name, int(pushes[-3], 0))
                    edi = [x.op_str for x in ins if x.mnemonic == 'mov' and x.op_str.startswith('edi, 0x')]
                    self.classinfo[name] = dict(hash=class_hash(name), factory=int(pushes[-3], 0),
                                                size=int(pushes[-2], 0), parent=int(pushes[-4], 0),
                                                info=int(edi[-1][5:], 16) if edi else None)
                    if edi:   # what Register (0xae8786..) stores into the static ClassInfo
                        self.uc.mem_write(int(edi[-1][5:], 16), struct.pack(
                            '<6I', na + self.base, int(pushes[-1], 0), class_hash(name),
                            int(pushes[-2], 0), int(pushes[-3], 0), int(pushes[-4], 0)))
            i = text.find(b'\xe8', i + 1, len(text) - 5)

    def _alloc(self, n):
        p = self.heap_top; self.heap_top += (n + 0x1f) & ~0xf
        self.uc.mem_write(p, b'\0' * n)
        return p

    def _fake_globals(self, text):
        """globals G used as `mov r, [G]; ...; lea eax, [r + 8]; call HASHMAP_FIND` (26 in the
        Thai exe) = runtime singletons, most likely the other tables' id -> record maps."""
        md = Cs(CS_ARCH_X86, CS_MODE_32)
        globs = set()
        i = text.find(b'\xe8')
        while i >= 0:
            if (self.base + i + 5 + struct.unpack_from('<i', text, i + 1)[0]) & 0xffffffff == HASHMAP_FIND:
                for back in range(48, 8, -1):
                    ins = list(md.disasm(text[i - back:i + 5], self.base + i - back))
                    if ins and ins[-1].address == self.base + i:
                        break
                for x in ins[-10:]:
                    m = re.match(r'e[a-z]{2}, dword ptr \[(0x[0-9a-f]+)\]$', x.op_str)
                    if x.mnemonic == 'mov' and m:
                        globs.add(int(m.group(1), 16))
            i = text.find(b'\xe8', i + 1, len(text) - 5)
        # dummy value object: 64 vtable slots -> DUMMY_TRAP (returns 0), zeroed body
        dvt = self._alloc(0x100)
        self.uc.mem_write(dvt, struct.pack('<I', DUMMY_TRAP) * 64)
        self.dummy = self._alloc(0x400)
        self.uc.mem_write(self.dummy, struct.pack('<I', dvt))
        self.fake_maps = {}
        for g in sorted(globs):
            obj = self._alloc(0x100)
            end = self._alloc(0x20)
            self.uc.mem_write(obj + 0xc, struct.pack('<I', end))      # map at obj+8: [this+4] = end
            self.uc.mem_write(g, struct.pack('<I', obj))
            self.fake_maps[obj + 8] = g
        self.node = self._alloc(0x20)

    def _vint(self, uc, addr, size, _):
        """ReadVarInt 0xadcae0 (esi=reader, edi=&int): b0>>6 = class
            0: v=b0&31   1: v=(b0&31)|b1<<5   2: v=(b0&31)|u16<<5   (b0&0x20 -> v=-1-v)
            3: v=next u32 (raw).  Logged as one 'v' entry; its 2..3 reader calls are swallowed."""
        d, p = self.data, self.pos
        if p >= len(d):
            return
        b0 = d[p]; c = b0 >> 6
        if c == 0:
            v, calls = b0 & 31, 1
        elif c == 1:
            v, calls = (b0 & 31) | d[p + 1] << 5, 2
        elif c == 2:
            v, calls = (b0 & 31) | (d[p + 1] | d[p + 2] << 8) << 5, 2
        else:
            v, calls = struct.unpack_from('<i', d, p + 1)[0], 2
        if c < 3 and b0 & 0x20:
            v = -1 - v
        self.addrs[len(self.log)] = uc.reg_read(UC_X86_REG_EDI)
        self.log.append((self.cur, 'v', v))
        self.vskip = calls

    def _wstr(self, uc, addr, size, _):
        self.wstr = 2
        # ReadWString(reader, &field): remember the field address for the length entry
        self.wstr_dst = self._u32(uc.reg_read(UC_X86_REG_ESP) + 8)

    def _find(self, uc, addr, size, _):
        this = uc.reg_read(UC_X86_REG_EAX)
        if this not in self.fake_maps:
            return                                    # a real map: run the original
        sp = uc.reg_read(UC_X86_REG_ESP)
        out, keyp = self._u32(sp + 4), self._u32(sp + 8)
        uc.mem_write(self.node + 8, struct.pack('<II', self._u32(keyp), self.dummy))
        uc.mem_write(out, struct.pack('<I', self.node))
        self.log.append((self.cur, 'ref', self.fake_maps[this]))
        self._ret(out, 8)

    def _gdt(self, fs_base, gdt=0x0c000000):
        # flat 32-bit descriptors for SS/DS/ES + FS based at the fake TEB (SEH frames use fs:[0])
        uc = self.uc
        uc.mem_map(gdt, 0x1000)
        def desc(base, limit, access, flags=0xc):
            d = (limit & 0xffff | (base & 0xffffff) << 16 | access << 40 |
                 ((limit >> 16) & 0xf) << 48 | flags << 52 | (base >> 24) << 56)
            return struct.pack('<Q', d)
        uc.mem_write(gdt + 8 * 1, desc(0, 0xfffff, 0x9a))         # ring0 code
        uc.mem_write(gdt + 8 * 2, desc(0, 0xfffff, 0x92))         # ring0 data/stack (32-bit)
        uc.mem_write(gdt + 8 * 3, desc(fs_base, 0xfff, 0x92))     # FS -> fake TEB
        uc.reg_write(UC_X86_REG_GDTR, (0, gdt, 0x1000, 0))
        for r in (UC_X86_REG_SS, UC_X86_REG_DS, UC_X86_REG_ES):
            uc.reg_write(r, 2 << 3)
        uc.reg_write(UC_X86_REG_FS, 3 << 3)

    # --- helpers
    def _u32(self, a): return struct.unpack('<I', self.uc.mem_read(a, 4))[0]
    def _ret(self, eax, npop):
        uc = self.uc
        sp = uc.reg_read(UC_X86_REG_ESP)
        ra = self._u32(sp)
        uc.reg_write(UC_X86_REG_EAX, eax & 0xffffffff)
        uc.reg_write(UC_X86_REG_ESP, sp + 4 + npop)
        uc.reg_write(UC_X86_REG_EIP, ra)

    def _crt(self, uc, addr, size, _):
        sp = uc.reg_read(UC_X86_REG_ESP)
        if addr == MALLOC:
            n = self._u32(sp + 4) or 1
            p = self.heap_top; self.heap_top += (n + 0x1f) & ~0xf
            uc.mem_write(p, b'\0' * n)
            self._ret(p, 0)          # cdecl
        else:
            self._ret(0, 0)

    def _bit(self, uc, addr, size, _):
        b = self.bitmap.get(addr)
        if b is not None:
            self.cur = b

    def _trap(self, uc, addr, size, _):
        if addr in self.imports:
            raise RuntimeError('import called: ' + self.imports[addr])
        slot = (addr - TRAP) // 16
        sp = uc.reg_read(UC_X86_REG_ESP)
        if slot == 0x20 // 4:                     # ensure(n)
            n = self._u32(sp + 4)
            self._ret(1 if self.pos + n <= len(self.data) else 0, 4)
        elif slot == 0x24 // 4:                   # read(dst, n)
            dst, n = self._u32(sp + 4), self._u32(sp + 8)
            chunk = self.data[self.pos:self.pos + n]
            if len(chunk) < n:
                raise RuntimeError('read past record end')
            uc.mem_write(dst, chunk)
            if self.vskip:                        # byte(s) of a varint, already logged as 'v'
                self.vskip -= 1
            else:
                self.addrs[len(self.log)] = dst
                self.log.append((self.cur, 'ws' if self.wstr == 1 else 'r', chunk))
            self.wstr = 0
            self.pos += n
            self._ret(n, 8)
        elif slot == 0x30 // 4:                   # readU32(&out)
            dst = self._u32(sp + 4)
            chunk = self.data[self.pos:self.pos + 4]
            uc.mem_write(dst, chunk)
            if self.vskip:
                self.vskip -= 1
            elif self.wstr == 2:                  # length prefix inside ReadWString
                self.addrs[len(self.log)] = self.wstr_dst
                self.log.append((self.cur, 'wn', chunk))
                self.wstr = 1 if struct.unpack('<I', chunk)[0] else 0
            else:
                self.addrs[len(self.log)] = dst
                self.log.append((self.cur, 'n', chunk))
            self.pos += 4
            self._ret(1, 4)
        elif slot == 0x38 // 4:                   # readObject(&out)
            ra, out = self._u32(sp), self._u32(sp + 4)
            chunk = self.data[self.pos:self.pos + 4]
            self.pos += 4
            h = struct.unpack('<I', chunk)[0]
            if h not in self.classes:
                raise RuntimeError('unknown class hash 0x%x' % h)
            name, factory = self.classes[h]
            if not factory:
                raise RuntimeError('abstract class ' + name)
            self.cidx.append(len(self.log))
            self.log.append((self.cur, 'c', name))
            saved = {r: uc.reg_read(r) for r in CALLEE_SAVED}
            self.pending.append((ra, out, sp, saved))
            # call factory() (cdecl, no args) returning to OBJ_TRAMP
            uc.reg_write(UC_X86_REG_ESP, sp + 4)
            uc.mem_write(sp + 4, struct.pack('<I', OBJ_TRAMP))
            uc.reg_write(UC_X86_REG_EIP, factory)
        elif addr == DUMMY_TRAP:                  # method on a dummy looked-up object
            self._ret(0, 0)
        elif addr == OBJ_TRAMP:                   # factory returned: obj->vtable[+0xc](reader)
            obj = uc.reg_read(UC_X86_REG_EAX)
            self.addrs[self.cidx.pop()] = obj      # object base of this 'c' entry
            ra, out, sp0, saved = self.pending.pop()
            uc.mem_write(out, struct.pack('<I', obj))
            # stack now: [sp] = junk slot of the original arg -> reuse as (ret, reader)
            uc.mem_write(sp - 4, struct.pack('<II', END_TRAMP, self.reader))
            uc.reg_write(UC_X86_REG_ESP, sp - 4)
            uc.reg_write(UC_X86_REG_ECX, obj)
            self.pending.append((ra, None, sp0, saved))
            uc.reg_write(UC_X86_REG_EIP, self._u32(self._u32(obj) + 0xc))
        elif addr == END_TRAMP:                   # obj deserialized
            ra, _, sp0, saved = self.pending.pop()
            # factories / object deserializers use whole-program-optimised conventions and
            # may clobber ebx/esi/edi/ebp; the original readObject preserves them
            for r, v in saved.items():
                uc.reg_write(r, v)
            self.log.append((self.cur, 'c', None))
            # the original readObject ends with `mov esp, ebp ... ret 4`, so the callee's own
            # stack cleanup does not matter there; restore the caller's esp explicitly
            uc.reg_write(UC_X86_REG_ESP, sp0 + 8)
            uc.reg_write(UC_X86_REG_EIP, ra)
        else:
            raise RuntimeError('reader vtable slot +0x%x called' % (slot * 4))

    def setup(self, deser, loc, K, stride, resize=None, conv=({'ecx': 'reader'}, ['rec'])):
        """map `test byte ptr [ebp+loc+i], 1<<b` addresses inside deser -> global bit."""
        md = Cs(CS_ARCH_X86, CS_MODE_32)
        base = ds._loc_base(loc)
        code = bytes(self.uc.mem_read(deser, 0x6000))
        self.bitmap = {}
        for ins in md.disasm(code, deser):
            m = re.match(r'byte ptr \[ebp (- |\+ )(0x[0-9a-f]+|\d+)\], (0x[0-9a-f]+|\d+)$', ins.op_str)
            if ins.mnemonic == 'test' and m:
                bi = ds._loc_base(m.group(1) + m.group(2)) - base
                imm = int(m.group(3), 0)
                if 0 <= bi < K and imm and not imm & (imm - 1):
                    self.bitmap[ins.address] = bi * 8 + imm.bit_length() - 1
        self.deser, self.stride, self.resize, self.conv = deser, stride, resize, conv
        if self.bithook is not None:
            self.uc.hook_del(self.bithook)
        self.bithook = self.uc.hook_add(UC_HOOK_CODE, self._bit,
                                        begin=min(self.bitmap), end=max(self.bitmap))

    def run(self, body):
        uc = self.uc
        self.data, self.pos, self.log, self.cur, self.wstr, self.addrs, self.cidx = body, 0, [], 'head', 0, {}, []
        self.vskip = 0
        self.heap_top = self.heap_base
        if self.resize:
            # vector<Record>::resize(1) from the loader -> element built by the real ctor
            fn, vreg = self.resize
            vec = self.heap_top; self.heap_top += 0x20
            uc.mem_write(vec, b'\0' * 16)
            sp = STACK + 0xf0000
            uc.mem_write(sp, struct.pack('<I', STOP))
            uc.reg_write(UC_X86_REG_ESP, sp)
            uc.reg_write(UC_X86_REG_EBP, STACK + 0xf8000)
            uc.reg_write(UC_X86_REG_EAX, 1)
            uc.reg_write(vreg, vec)
            uc.emu_start(fn, STOP, count=2_000_000)
            rec = self._u32(vec)
        else:
            rec = self.heap_top; self.heap_top += (self.stride + 0x1f) & ~0xf
            uc.mem_write(rec, b'\0' * self.stride)
        val = {'rec': rec, 'reader': self.reader}
        regs, pushes = self.conv
        args = [val[r] for r in reversed(pushes)]      # last pushed = first arg
        sp = STACK + 0xf0000 - 4 * len(args)
        uc.mem_write(sp, struct.pack('<I', STOP) + b''.join(struct.pack('<I', a) for a in args))
        uc.reg_write(UC_X86_REG_ESP, sp)
        uc.reg_write(UC_X86_REG_EBP, STACK + 0xf8000)
        for r, role in regs.items():
            uc.reg_write(REGS[r], val[role])
        uc.emu_start(self.deser, STOP, count=2_000_000)
        return self.log, self.pos

    def run_sub(self, fn, data, regs):
        """run one field reader `fn` on `data`; regs: {reg: 'reader' | 'buf'} (buf = zeroed 0x100)."""
        uc = self.uc
        self.data, self.pos, self.log, self.cur, self.wstr, self.addrs, self.cidx = data, 0, [], 'sub', 0, {}, []
        self.vskip = 0
        self.heap_top = self.heap_base
        val = {'reader': self.reader, 'buf': self._alloc(0x100)}
        sp = STACK + 0xf0000
        uc.mem_write(sp, struct.pack('<I', STOP))
        uc.reg_write(UC_X86_REG_ESP, sp)
        uc.reg_write(UC_X86_REG_EBP, STACK + 0xf8000)
        for r, role in regs.items():
            uc.reg_write(REGS[r], val[role])
        uc.emu_start(fn, STOP, count=2_000_000)
        return self.log, self.pos

    def _call(self, fn, regs=None, stack_args=()):
        uc = self.uc
        sp = STACK + 0xf0000 - 4 * len(stack_args)
        uc.mem_write(sp, struct.pack('<I', STOP) + b''.join(struct.pack('<I', a) for a in stack_args))
        uc.reg_write(UC_X86_REG_ESP, sp)
        uc.reg_write(UC_X86_REG_EBP, STACK + 0xf8000)
        for r, v in (regs or {}).items():
            uc.reg_write(REGS[r], v)
        uc.emu_start(fn, STOP, count=2_000_000)
        return uc.reg_read(UC_X86_REG_EAX)

    def serialize_default(self, name):
        """factory() a default-constructed object of class `name`, then serialize it with the
        client's own memory writer (vtable 0xd8dbec, as TcpCom send) + writeObject 0xae2ab0.
        -> wire bytes (u32 class hash + fields)."""
        self.data, self.pos, self.log, self.cur, self.wstr, self.addrs, self.cidx = b'', 0, [], 'w', 0, {}, []
        self.heap_top = self.heap_base
        obj = self._call(self.classinfo[name]['factory'])
        buf = self._alloc(0x10000)
        w = self._alloc(0x20)
        self.uc.mem_write(w, struct.pack('<5I', MEM_WRITER_VT, 0, buf, buf, buf + 0x10000))
        self._call(WRITE_OBJECT, {'ecx': w}, (obj,))
        cur = self._u32(w + 0xc)
        return bytes(self.uc.mem_read(buf, cur - buf))

    def run_object(self, data):
        """decode one serialized object (network message payload: u32 class hash + fields)
        through the client's own readObject wrapper 0xbe83b0 (esi=reader, edi=&out)."""
        return self.run_sub(READ_OBJECT_WRAP, data, {'esi': 'reader', 'edi': 'buf'})

def group(log):
    """-> ordered {bit: [(kind, bytes)]}; 'head' holds mask + id."""
    out = {}
    for bit, k, chunk in log:
        out.setdefault(bit, []).append((k, chunk))
    return out

def _tokens(c):
    """reads -> values.  'wn'(u32 n) + 'ws'(2n bytes) = wstr read by ReadWString 0xadc820;
    'n' = readU32 (count or u32);
    'r' of 1/2/4/8 bytes = int; other 'r' = ascii/utf16 text or hex;
    ('c', Class) ... ('c', None) = polymorphic object -> {'@': Class, 'v': [...]}."""
    out, stack, i = [], [], 0
    while i < len(c):
        k, b = c[i]
        if k == 'ref':                              # previous value is an id looked up in global b
            prev = out.pop() if out else None
            out.append({'ref': '0x%x' % b, 'id': prev})
            i += 1; continue
        if k == 'c':
            if b is not None:
                stack.append(out); obj = {'@': b, 'v': []}; out.append(obj); out = obj['v']
            else:
                out = stack.pop()
            i += 1; continue
        if k == 'v':                                # varint (already decoded)
            out.append(b); i += 1; continue
        if k == 'wn':                               # ReadWString: u32 chars (+ 'ws' body)
            if i + 1 < len(c) and c[i + 1][0] == 'ws':
                out.append(c[i + 1][1].decode('utf-16-le', 'replace')); i += 2; continue
            out.append(''); i += 1; continue
        if k == 'n':
            out.append(struct.unpack('<I', b)[0]); i += 1; continue
        t = b.rstrip(b'\0')
        # fixed char[8] keys ("start\0\0\0") are text; any other 8-byte read is a u64
        is_key = (len(b) == 8 and len(t) >= 2 and t.isascii() and t.decode().isalnum()
                  and b[len(t):] == b'\0' * (len(b) - len(t)))
        if len(b) in (1, 2, 4, 8) and not is_key:
            out.append(int.from_bytes(b, 'little', signed=len(b) != 1))
        elif (len(t) >= 4 and t.isascii() and t.decode().replace(' ', '').replace('_', '').isalnum()
              and b[len(t):] == b'\0' * (len(b) - len(t))):
            out.append(b.rstrip(b'\0').decode())
        else:
            out.append(b.hex())
        i += 1
    return out

def _val(kind_chunks):
    v = _tokens(kind_chunks)
    return v[0] if len(v) == 1 else v

def find_resize(loaddttb, deser):
    """loader pattern before the record loop:
         mov eax, [count]; mov edi|esi, [vector]; call <vector<Record>::resize>
    returns (fn, unicorn_reg) or None."""
    ins = ds.dis(loaddttb, 6000)
    for i, x in enumerate(ins):
        if x.mnemonic == 'call' and x.op_str == hex(deser):
            for j in range(i - 1, max(0, i - 40), -1):
                if ins[j].mnemonic == 'call' and ins[j].op_str.startswith('0x'):
                    m = re.match(r'(edi|esi), dword ptr \[ebp', ins[j - 1].op_str)
                    if ins[j - 1].mnemonic == 'mov' and m and ins[j - 2].op_str.startswith('eax, '):
                        return int(ins[j].op_str, 16), {'edi': UC_X86_REG_EDI, 'esi': UC_X86_REG_ESI}[m.group(1)]
            return None
    return None

def find_conv(loaddttb, deser):
    """argument passing of the deserializer call differs per table (whole-program optimised):
         push rec; ecx=reader | eax=rec, esi=reader | edi=rec, esi=reader | push reader; push rec
    Replay the instructions between the reader's readU32(count) `call eax` and the deserializer
    call: `lea R, [ebp - N]` -> R = reader (the loader's on-stack reader), `add R, x` -> R = rec.
    returns ({reg: role}, [roles in push order])."""
    ins = ds.dis(loaddttb, 6000)
    for i, x in enumerate(ins):
        if x.mnemonic == 'call' and x.op_str == hex(deser):
            j = i - 1
            while j > i - 12 and not (ins[j].mnemonic == 'call' and not ins[j].op_str.startswith('0x')):
                j -= 1
            role, pushes = {}, []
            for y in ins[j + 1:i]:
                m = re.match(r'(e[a-z]{2}), ', y.op_str)
                if y.mnemonic == 'lea' and m and 'ebp - ' in y.op_str:
                    role[m.group(1)] = 'reader'
                elif y.mnemonic == 'add' and m:
                    role[m.group(1)] = 'rec'
                elif y.mnemonic == 'mov' and m:
                    role.pop(m.group(1), None)
                elif y.mnemonic == 'push':
                    pushes.append(role.get(y.op_str))
            if None in pushes:
                return None
            return role, pushes
    return None

def decode_general_script(emu, limit=None):
    """GeneralScriptTable: the record deserializer is inlined in the loader (0x4334c0 loop):
         u8 mask; u32 id; bit0 -> wstr @+4 (0xadc820); bit1 -> sub 0x99f470(eax=reader, ecx=rec+8)"""
    rows, bad = [], 0
    for i, (rid, K, body) in enumerate(dp.records('GeneralScriptTable')):
        if limit is not None and i >= limit:
            break
        mask, pos, row = body[0], 5, {'id': rid}
        try:
            if mask & 1:
                n = struct.unpack_from('<I', body, pos)[0]
                row['b0'] = body[pos + 4:pos + 4 + 2 * n].decode('utf-16-le'); pos += 4 + 2 * n
            if mask & 2:
                log, used = emu.run_sub(0x99f470, body[pos:], {'eax': 'reader', 'ecx': 'buf'})
                row['b1'] = _val([(k, c) for _, k, c in log]); pos += used
        except (UcError, RuntimeError) as e:
            row['_error'] = str(e); bad += 1
        else:
            if pos != len(body):
                row['_consumed'] = '%d/%d' % (pos, len(body)); bad += 1
        rows.append(row)
    return rows, bad

def decode_table(name, limit=None, emu=None):
    emu = emu or DeserEmu()
    if name == 'GeneralScriptTable':
        return decode_general_script(emu, limit)
    s = ds.schema(name)
    rs = find_resize(s['loaddttb'], s['deser']) if s['loaddttb'] else None
    conv = find_conv(s['loaddttb'], s['deser'])
    if conv is None:
        raise RuntimeError('%s: deserializer call convention not recognised' % name)
    emu.setup(s['deser'], s['loc'], s['K'], s['stride'], rs, conv)
    rows, bad = [], 0
    for i, (rid, K, body) in enumerate(dp.records(name)):
        if limit is not None and i >= limit:
            break
        try:
            log, used = emu.run(body)
        except (UcError, RuntimeError) as e:
            bad += 1
            rows.append({'id': rid, '_error': str(e)})
            continue
        g = group(log)
        row = {'id': rid}
        if used != len(body):
            row['_consumed'] = '%d/%d' % (used, len(body)); bad += 1
        for bit, kc in g.items():
            if bit == 'head':
                continue
            row['b%d' % bit] = _val(kc)
        rows.append(row)
    return rows, bad

def write_json(name, outdir, emu):
    rows, bad = decode_table(name, emu=emu)
    os.makedirs(outdir, exist_ok=True)
    p = os.path.join(outdir, name + '.json')
    with open(p, 'w', encoding='utf-8') as f:
        json.dump(rows, f, ensure_ascii=False)
    print('%-20s %6d records, %d not clean -> %s' % (name, len(rows), bad, p))
    return bad

if __name__ == '__main__':
    name = sys.argv[1]
    if name == '--all':
        outdir = sys.argv[2] if len(sys.argv) > 2 else 'analysis/dttb-json'
        emu = DeserEmu()
        bad = sum(write_json(n, outdir, emu) for n in ds.TABLES
                  if os.path.exists(os.path.join(dp.DIR, n + '.dttb')))
        print('total not clean:', bad)
    elif len(sys.argv) > 3 and sys.argv[2] == '--json':
        write_json(name, sys.argv[3], None)
    else:
        n = int(sys.argv[2]) if len(sys.argv) > 2 else 5
        rows, bad = decode_table(name, n)
        for r in rows:
            print(json.dumps(r, ensure_ascii=False))
        print('not clean:', bad)
