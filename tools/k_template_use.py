"""Static scan of the K dump: where is a field read through the monster template pointer (CzMonster+0x2e8)?
Nothing is executed (2026-10-11, analysis/reports/t3-static-verification.md).

usage: python tools/k_template_use.py <pe> <field_off,...> [--ptr 0x2e8] [--span 20]
  For every `mov REG, [X + ptr]` the next --span instructions are followed; an access `[REG + field]` (before REG is
  overwritten) is printed with its address.  Linear sweep, so data mis-decodes may appear as noise.
"""
import sys, argparse
sys.path.insert(0, __file__.rsplit('\\', 1)[0].rsplit('/', 1)[0])
from disasm import Image
from capstone import CS_OP_MEM, CS_OP_REG


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('pe'); ap.add_argument('fields')
    ap.add_argument('--ptr', default='0x2e8'); ap.add_argument('--span', type=int, default=20)
    a = ap.parse_args()
    fields = {int(x, 16) for x in a.fields.split(',')}
    ptr = int(a.ptr, 16)
    im = Image(a.pe); im.md.detail = True
    for start, size in im.code_sections():
        code = im.read(start, size)
        pos = 0; buf = []
        while pos < len(code):
            n = 0
            for ins in im.md.disasm(code[pos:], start + pos):
                buf.append(ins); n += 1
                pos = ins.address + ins.size - start
            if n == 0:
                pos += 1
        for i, ins in enumerate(buf):
            if ins.mnemonic != 'mov' or len(ins.operands) != 2:
                continue
            d, s = ins.operands
            if d.type != CS_OP_REG or s.type != CS_OP_MEM or s.mem.disp != ptr or s.mem.base == 0:
                continue
            reg = d.reg
            for nx in buf[i + 1:i + 1 + a.span]:
                hit = False
                for op in nx.operands:
                    if op.type == CS_OP_MEM and op.mem.base == reg and op.mem.disp in fields:
                        print(f'{ins.address:08x} {ins.mnemonic} {ins.op_str}  ->  {nx.address:08x} {nx.mnemonic} {nx.op_str}')
                        hit = True
                if hit:
                    continue
                w = nx.regs_access()[1]
                if reg in w or nx.mnemonic in ('ret', 'jmp', 'call'):
                    break


if __name__ == '__main__':
    main()
