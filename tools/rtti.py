"""MSVC RTTI: class name -> vtable(s) and methods.  usage: python tools/rtti.py <pe> <regex>"""
import sys, re, struct
sys.path.insert(0, __import__('os').path.dirname(__file__))
from disasm import Image

def find_vtables(im, pattern):
    img, base = im.img, im.base
    res = []
    for m in re.finditer(rb'\.\?AV?U?[^\x00]+@@\x00', img):
        name = m.group()[:-1].decode('latin1')
        if not re.search(pattern, name): continue
        td = base + m.start() - 8
        tdp = struct.pack('<I', td)
        for c in re.finditer(re.escape(tdp), img):
            col = base + c.start() - 12
            if im.u32(col) != 0: continue
            for v in re.finditer(re.escape(struct.pack('<I', col)), img):
                vt = base + v.start() + 4
                res.append((name, col, vt))
    return res

if __name__ == '__main__':
    im = Image(sys.argv[1])
    for name, col, vt in find_vtables(im, sys.argv[2]):
        off = im.u32(col + 4)
        meths = []
        for i in range(40):
            f = im.u32(vt + 4 * i)
            if not any(s <= f < s + n for s, n in im.code_sections()): break
            meths.append(f)
        print(f"{name} vtable={vt:#x} this_off={off:#x}")
        print('   ' + ' '.join(f'[{i}]{f:x}' for i, f in enumerate(meths)))
