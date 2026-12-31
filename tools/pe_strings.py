"""Search ASCII / UTF-16LE strings in a PE file and print file offset + VA.
usage: python tools/pe_strings.py <pe> <regex> [--min N]"""
import re, sys, pefile

def va_of(pe, off):
    for s in pe.sections:
        if s.PointerToRawData <= off < s.PointerToRawData + s.SizeOfRawData:
            return pe.OPTIONAL_HEADER.ImageBase + s.VirtualAddress + off - s.PointerToRawData
    return None

def main():
    path, pat = sys.argv[1], re.compile(sys.argv[2].encode() if False else sys.argv[2], re.I)
    mn = int(sys.argv[sys.argv.index('--min')+1]) if '--min' in sys.argv else 4
    data = open(path, 'rb').read()
    pe = pefile.PE(path, fast_load=True)
    for m in re.finditer(rb'[\x20-\x7e]{%d,}' % mn, data):
        s = m.group().decode('latin1')
        if pat.search(s):
            va = va_of(pe, m.start()); print(f"A {m.start():08x} {va and hex(va)} {s}")
    for m in re.finditer(rb'(?:[\x20-\x7e]\x00){%d,}' % mn, data):
        s = m.group().decode('utf-16le')
        if pat.search(s):
            va = va_of(pe, m.start()); print(f"W {m.start():08x} {va and hex(va)} {s}")

if __name__ == '__main__':
    main()
