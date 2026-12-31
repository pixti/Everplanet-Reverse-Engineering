"""Run individual functions of a 32-bit PE under Unicorn (no OS).  Useful to verify
re-implementations against the original code.

    from emu import Emu
    e = Emu('EverPlanet_Free_Server/GameClient.exe')
    buf = e.alloc(data)
    ret = e.call(0xaf33f0, [dst, src, n], regs={'eax': key})
"""
import struct, sys, os
sys.path.insert(0, os.path.dirname(__file__))
import pefile
from unicorn import Uc, UC_ARCH_X86, UC_MODE_32, UC_HOOK_CODE, UC_HOOK_MEM_UNMAPPED
from unicorn.x86_const import *

REG = {'eax': UC_X86_REG_EAX, 'ebx': UC_X86_REG_EBX, 'ecx': UC_X86_REG_ECX, 'edx': UC_X86_REG_EDX,
       'esi': UC_X86_REG_ESI, 'edi': UC_X86_REG_EDI, 'ebp': UC_X86_REG_EBP, 'esp': UC_X86_REG_ESP}
STOP = 0x0dead000

class Emu:
    def __init__(self, path, trace=False):
        pe = pefile.PE(path)
        self.base = pe.OPTIONAL_HEADER.ImageBase
        img = pe.get_memory_mapped_image()
        self.uc = Uc(UC_ARCH_X86, UC_MODE_32)
        size = (len(img) + 0xfff) & ~0xfff
        self.uc.mem_map(self.base, size)
        self.uc.mem_write(self.base, img)
        self.uc.mem_map(0x100000, 0x100000)          # stack
        self.uc.mem_map(STOP, 0x1000)
        self.uc.mem_write(STOP, b'\xf4')              # hlt
        self.heap = 0x20000000; self.heap_top = self.heap
        self.uc.mem_map(self.heap, 0x10000000)
        self.uc.mem_map(0x7ffd0000, 0x10000)          # fake TEB for fs:[0]

        if trace:
            self.uc.hook_add(UC_HOOK_CODE, lambda uc, a, s, u: print(f'  {a:08x}'))
    def alloc(self, data_or_size):
        data = bytes(data_or_size) if not isinstance(data_or_size, int) else b'\0' * data_or_size
        p = self.heap_top; self.heap_top += (len(data) + 0x10f) & ~0xf
        self.uc.mem_write(p, data); return p
    def read(self, addr, n): return bytes(self.uc.mem_read(addr, n))
    def call(self, fn, args=(), regs=None, cdecl=True, max_ins=50_000_000):
        sp = 0x1f0000
        stack = struct.pack('<I', STOP) + b''.join(struct.pack('<I', a & 0xffffffff) for a in args)
        sp -= len(stack); self.uc.mem_write(sp, stack)
        self.uc.reg_write(UC_X86_REG_ESP, sp); self.uc.reg_write(UC_X86_REG_EBP, 0x1f8000)
        for k, v in (regs or {}).items(): self.uc.reg_write(REG[k], v & 0xffffffff)
        self.uc.emu_start(fn, STOP, count=max_ins)
        return self.uc.reg_read(UC_X86_REG_EAX)
