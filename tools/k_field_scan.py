"""Static scan of the K dump (GameClient_DP.exe): find functions whose code reads given struct offsets close together.
Nothing is executed. Used for T3 static verification (2026-10-11, analysis/reports/t3-static-verification.md).

usage: python tools/k_field_scan.py <pe> <off1,off2,...> [--window N] [--need K] [--byte off,...]
  Linear-sweeps every executable section with capstone, records each instruction whose memory operand has a
  displacement in the list, then prints clusters (within --window instructions) that contain at least --need
  distinct offsets.  --byte restricts those offsets to byte-sized operands (cmp/mov byte ptr).
"""
import sys, re, argparse
sys.path.insert(0, __file__.rsplit('\\', 1)[0].rsplit('/', 1)[0])
from disasm import Image
from capstone import CS_OP_MEM


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('pe'); ap.add_argument('offs')
    ap.add_argument('--window', type=int, default=40); ap.add_argument('--need', type=int, default=2)
    ap.add_argument('--byte', default='')
    a = ap.parse_args()
    offs = {int(x, 16) for x in a.offs.split(',')}
    byte_offs = {int(x, 16) for x in a.byte.split(',') if x}
    im = Image(a.pe); im.md.detail = True
    for start, size in im.code_sections():
        code = im.read(start, size)
        hits = []; idx = 0; pos = 0
        while pos < len(code):
            ins = None
            for ins in im.md.disasm(code[pos:], start + pos):
                idx += 1
                for op in ins.operands:
                    if op.type == CS_OP_MEM and op.mem.disp in offs and op.mem.base != 0:
                        d = op.mem.disp
                        if d in byte_offs and op.size != 1:
                            continue
                        hits.append((idx, ins.address, d, f'{ins.mnemonic} {ins.op_str}'))
                pos = ins.address + ins.size - start
            if ins is None or pos < len(code) and (ins.address + ins.size - start) == pos and False:
                pass
            if ins is None:
                pos += 1
        # cluster
        i = 0
        while i < len(hits):
            j = i
            while j + 1 < len(hits) and hits[j + 1][0] - hits[i][0] <= a.window:
                j += 1
            grp = hits[i:j + 1]
            if len({h[2] for h in grp}) >= a.need:
                print(f'--- cluster @ {grp[0][1]:08x}')
                for h in grp:
                    print(f'  {h[1]:08x}  +{h[2]:#x}  {h[3]}')
                i = j + 1
            else:
                i += 1


if __name__ == '__main__':
    main()
