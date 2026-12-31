"""Run the ORIGINAL client's physical hit / damage function in Unicorn (T1 GameClient.exe 0xa030f0, unprotected build;
the K dump has the same module) to read the damage formula off the real code instead of fitting captures.
analysis/world/features/damage-formula.md.

0xa030f0(out, attacker, defender, capLevelA, capLevelD, skill, intAdd, fAdd, fExtra, fMul, seed)  cdecl, 11 args
  entity +0x2c level, +0x19c level override, +0x3c.. = CombatStat block (preset order: maxHp, maxMp, physMeleeDamage,
  physRangeDamage, mainWeaponDps, mainWeaponVar, mainWeaponSlowness, subWeaponDps, physHit, physCrit, physDodge,
  physBlockChance, physDefense, physHitChanceBonus, physCritChanceBonus, physDodgeChanceBonus, physResileChanceBonus,
  physMeleeAbsorbBonus, physRangeAbsorbBonus, physCritDamageBonus, physBlockAbsorbBonus, ...)
  skill +0x50 kind (0 melee, 1 range, 2 spell), +0x90 f32, +0x114 -> SrDamage values (+8 / +0xc / +0x10 / +0x14 ..)
  out: +0 u8 result (1 hit, 2 crit?, 3 block?, 4 miss), +0x10 damage before defence, +0x14 final damage
Hooks: 0xa04190 (post adjustments) returns its damage argument; 0xaefef0 (RNG) returns a fixed value; 0xc69000 = CRT
float->int (run natively).

python tools/combat_emu.py            prints probe tables
"""
import os, struct, sys
import pefile
from unicorn import Uc, UC_ARCH_X86, UC_MODE_32, UC_HOOK_CODE
from unicorn.x86_const import UC_X86_REG_ESP, UC_X86_REG_EAX, UC_X86_REG_EIP, UC_X86_REG_ECX

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
EXE = os.path.join(ROOT, 'EverPlanet_Free_Server', 'GameClient.exe')
FUNC, POST, RNG = 0xa030f0, 0xa04190, 0xaefef0
G_BATTLE, G_CONST, G_FLAG = 0xea45d0, 0xea4608, 0xea46c1
HEAP, STACK, STOP = 0x20000000, 0x30000000, 0x3ff00000

FIELDS = ['maxHp', 'maxMp', 'physMeleeDamage', 'physRangeDamage', 'mainWeaponDps', 'mainWeaponVar', 'mainWeaponSlowness',
          'subWeaponDps', 'physHit', 'physCrit', 'physDodge', 'physBlockChance', 'physDefense', 'physHitChanceBonus',
          'physCritChanceBonus', 'physDodgeChanceBonus', 'physResileChanceBonus', 'physMeleeAbsorbBonus',
          'physRangeAbsorbBonus', 'physCritDamageBonus', 'physBlockAbsorbBonus']
FLOATS = {'mainWeaponVar', 'mainWeaponSlowness', 'physBlockChance', 'physHitChanceBonus', 'physCritChanceBonus',
          'physDodgeChanceBonus', 'physResileChanceBonus', 'physMeleeAbsorbBonus', 'physRangeAbsorbBonus',
          'physCritDamageBonus', 'physBlockAbsorbBonus'}


class Emu:
    def __init__(self):
        pe = pefile.PE(EXE, fast_load=True)
        self.base = pe.OPTIONAL_HEADER.ImageBase
        img = pe.get_memory_mapped_image()
        size = (len(img) + 0xfff) & ~0xfff
        self.uc = uc = Uc(UC_ARCH_X86, UC_MODE_32)
        uc.mem_map(self.base, size)
        uc.mem_write(self.base, img)
        uc.mem_map(HEAP, 0x100000)
        uc.mem_map(STACK, 0x100000)
        uc.mem_map(STOP, 0x1000)
        self.rng = 0x7ffff
        uc.hook_add(UC_HOOK_CODE, self._hook)

    def _hook(self, uc, addr, size, _):
        if addr == POST:                       # cdecl: return the damage argument (1st)
            esp = uc.reg_read(UC_X86_REG_ESP)
            ret, dmg = struct.unpack('<Ii', uc.mem_read(esp, 8))
            uc.reg_write(UC_X86_REG_EAX, dmg & 0xffffffff)
            uc.reg_write(UC_X86_REG_ESP, esp + 4)
            uc.reg_write(UC_X86_REG_EIP, ret)
        elif addr == RNG:
            esp = uc.reg_read(UC_X86_REG_ESP)
            ret = struct.unpack('<I', uc.mem_read(esp, 4))[0]
            uc.reg_write(UC_X86_REG_EAX, self.rng)
            uc.reg_write(UC_X86_REG_ESP, esp + 4)
            uc.reg_write(UC_X86_REG_EIP, ret)

    def w32(self, a, v): self.uc.mem_write(a, struct.pack('<I', v & 0xffffffff))
    def wf(self, a, v): self.uc.mem_write(a, struct.pack('<f', v))

    def entity(self, a, level, stats):
        self.uc.mem_write(a, bytes(0x400))
        self.w32(a + 0x2c, level)
        for i, k in enumerate(FIELDS):
            v = stats.get(k, 0)
            (self.wf if k in FLOATS else self.w32)(a + 0x3c + 4 * i, v)

    def run(self, att_level, att, def_level, dfn, kind=0, sr=None, seed=1, skill_f90=0.0, int_add=0, f_add=0.0,
            f_extra=0.0, f_mul=1.0, max_battle=85, cap_a=0, cap_d=0):
        uc, H = self.uc, HEAP
        A, D, SK, SR, OUT, GB, GC = H, H + 0x1000, H + 0x2000, H + 0x3000, H + 0x4000, H + 0x5000, H + 0x6000
        self.entity(A, att_level, att)
        self.entity(D, def_level, dfn)
        uc.mem_write(SK, bytes(0x400)); uc.mem_write(SR, bytes(0x100)); uc.mem_write(OUT, bytes(0x40))
        self.w32(SK + 0x50, kind); self.wf(SK + 0x90, skill_f90); self.w32(SK + 0x114, SR)
        for off, v in (sr or {}).items():
            (self.wf if isinstance(v, float) else self.w32)(SR + off, v)
        uc.mem_write(GB, bytes(0x100)); self.w32(GB + 0x48, max_battle); self.w32(G_BATTLE, GB)
        uc.mem_write(GC, bytes(0x700)); self.wf(GC + 0x618, 1.0); self.wf(GC + 0x61c, 1.0); self.w32(G_CONST, GC)
        uc.mem_write(G_FLAG, b'\x00')
        args = [OUT, A, D, cap_a, cap_d, SK, int_add]
        sp = STACK + 0xff000
        body = struct.pack('<I', STOP) + b''.join(struct.pack('<I', x & 0xffffffff) for x in args) + \
            struct.pack('<fff', f_add, f_extra, f_mul) + struct.pack('<I', seed)
        uc.mem_write(sp, body)
        uc.reg_write(UC_X86_REG_ESP, sp)
        uc.emu_start(FUNC, STOP, count=200000)
        o = bytes(uc.mem_read(OUT, 0x1c))
        return dict(result=o[0], pre=struct.unpack_from('<i', o, 0x10)[0], dmg=struct.unpack_from('<i', o, 0x14)[0])


def main():
    e = Emu()
    base_att = dict(physMeleeDamage=100, mainWeaponDps=100, physHit=100000)          # always hit
    print('probe: physMeleeDamage 100, mainWeaponDps 100 (+ subWeaponDps), defender stats vary; result 1 = hit')
    for dl, al, d in [(10, 10, {}), (10, 10, dict(physDefense=200)), (10, 10, dict(physDefense=400)),
                      (10, 30, dict(physDefense=400)), (30, 10, dict(physDefense=400)), (10, 10, dict(physMeleeAbsorbBonus=0.25)),
                      (20, 10, {}), (12, 10, {}), (8, 10, {}), (5, 10, {}), (10, 20, {})]:
        res = [e.run(al, base_att, dl, d, seed=s) for s in range(1, 30)]
        hits = [r for r in res if r['result'] == 1]
        print('  att L%-3d def L%-3d %-34s -> results %s pre %s dmg %s' % (
            al, dl, d, sorted(set(r['result'] for r in res)), sorted(set(r['pre'] for r in hits))[:4],
            sorted(set(r['dmg'] for r in hits))[:6]))


if __name__ == '__main__':
    main()
