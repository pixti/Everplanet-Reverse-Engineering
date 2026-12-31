"""Static call-graph explorer for the (unprotected) Thai GameClient.exe or any 32-bit PE.

Builds (once, cached in analysis/callgraph/<exe>.pkl) an index of every direct call / jmp,
imm32 reference to strings, import calls and vtable slots, then answers:

  python tools/callgraph.py <pe> info     <va>            function summary (strings, imports, callees, callers)
  python tools/callgraph.py <pe> callers  <va> [depth]    who calls this (tree)
  python tools/callgraph.py <pe> callees  <va> [depth]    what this calls (tree)
  python tools/callgraph.py <pe> strref   <regex>         functions referencing matching strings
  python tools/callgraph.py <pe> import   <regex>         functions calling matching imports (e.g. ReadFile)
  python tools/callgraph.py <pe> vtable   <regex>         RTTI classes + method list (with names)
  python tools/callgraph.py <pe> name     <va> <name>     annotate a function (saved in tools/names.json)
  python tools/callgraph.py <pe> func     <va>            which function contains va
  python tools/callgraph.py <pe> rebuild                  force re-index

Names from tools/names.json are shown everywhere, so knowledge accumulates across sessions.
"""
import os, sys, re, json, struct, pickle, bisect
from collections import defaultdict
sys.path.insert(0, os.path.dirname(__file__))
from disasm import Image
from capstone import Cs, CS_ARCH_X86, CS_MODE_32

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
NAMES = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'names.json')

def load_names():
    try: return {int(k, 16): v for k, v in json.load(open(NAMES, encoding='utf-8')).items()}
    except FileNotFoundError: return {}

def save_names(n):
    json.dump({f'{k:08x}': v for k, v in sorted(n.items())}, open(NAMES, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)

class Graph:
    def __init__(self, path, rebuild=False):
        self.im = Image(path)
        tag = os.path.basename(os.path.dirname(os.path.abspath(path))) + '_' + os.path.basename(path)
        cache = os.path.join(ROOT, 'analysis', 'callgraph', tag + '.pkl')
        if not rebuild and os.path.exists(cache) and os.path.getmtime(cache) > os.path.getmtime(path):
            self.__dict__.update(pickle.load(open(cache, 'rb')))
        else:
            self._build()
            os.makedirs(os.path.dirname(cache), exist_ok=True)
            pickle.dump({k: v for k, v in self.__dict__.items() if k != 'im'}, open(cache, 'wb'))
        self.names = load_names()

    def _build(self):
        im = self.im
        md = Cs(CS_ARCH_X86, CS_MODE_32)
        calls = []          # (site, target)
        irefs = []          # (site, import addr)
        drefs = []          # (site, imm32 data addr)
        starts = set()
        lo = min(s for s, _ in im.code_sections()); hi = max(s + n for s, n in im.code_sections())
        img_lo, img_hi = im.base, im.base + len(im.img)
        for sva, size in im.code_sections():
            code = im.read(sva, size)
            off = 0
            print(f'indexing {sva:#x}+{size:#x} ...', file=sys.stderr)
            while off < size:
                got = False
                for ins in md.disasm_lite(code[off:off + 0x10000], sva + off):
                    addr, sz, mn, ops = ins
                    got = True
                    off = addr + sz - sva
                    if mn in ('call', 'jmp') and ops.startswith('0x'):
                        t = int(ops, 16)
                        if lo <= t < hi:
                            calls.append((addr, t, mn == 'call'))
                    elif 'dword ptr [0x' in ops and mn in ('call', 'jmp'):
                        a = int(re.search(r'\[0x([0-9a-f]+)\]', ops).group(1), 16)
                        if a in im.imports: irefs.append((addr, a))
                    for m in re.finditer(r'0x([0-9a-f]{6,8})\b', ops):
                        v = int(m.group(1), 16)
                        if img_lo <= v < img_hi and not (lo <= v < hi):
                            if v in im.imports:
                                if mn != 'call': irefs.append((addr, v))
                            else:
                                drefs.append((addr, v))
                        elif lo <= v < hi and mn in ('push', 'mov'):
                            drefs.append((addr, v))   # function pointer taken
                    if off >= size: break
                if not got:
                    off += 1
        for site, t, is_call in calls:
            if is_call: starts.add(t)
        # prologue scan: push ebp; mov ebp, esp after int3/nop padding
        for sva, size in im.code_sections():
            code = im.read(sva, size)
            for m in re.finditer(rb'(?<=[\xcc\x90\xc3])\x55\x8b\xec', code):
                starts.add(sva + m.start())
        # vtable slots
        self.vt_methods = {}
        from rtti import find_vtables
        vtabs = []
        for name, col, vt in find_vtables(im, r'.'):
            meths = []
            for i in range(512):
                try: f = im.u32(vt + 4 * i)
                except Exception: break
                if not (lo <= f < hi): break
                meths.append(f); starts.add(f)
            vtabs.append((name, vt, meths))
        self.vtabs = vtabs
        self.starts = sorted(starts)
        self.calls, self.irefs, self.drefs = calls, irefs, drefs

    # ---------- queries ----------
    def func_of(self, va):
        i = bisect.bisect_right(self.starts, va) - 1
        return self.starts[i] if i >= 0 else None

    def label(self, f):
        n = self.names.get(f)
        extra = [c + f'::[{i}]' for c, vt, ms in self.vtabs for i, m in enumerate(ms) if m == f][:2] if not n else []
        return f'{f:08x}' + (f' <{n}>' if n else '') + (f' {{{", ".join(e.replace(".?AU", "").replace(".?AV", "").replace("@@", "") for e in extra)}}}' if extra else '')

    def _idx(self):
        if hasattr(self, '_callers'): return
        self._callers = defaultdict(set); self._callees = defaultdict(set)
        for site, t, is_call in self.calls:
            f = self.func_of(site)
            if is_call or t in set():
                self._callers[t].add(f); self._callees[f].add(t)
        self._imp = defaultdict(set); self._str = defaultdict(set)
        for site, a in self.irefs: self._imp[self.func_of(site)].add(a)
        for site, a in self.drefs: self._str[self.func_of(site)].add(a)

    def callers(self, f):
        self._idx(); return sorted(self._callers.get(f, ()))
    def callees(self, f):
        self._idx(); return sorted(self._callees.get(f, ()))

    def info(self, va):
        self._idx()
        f = self.func_of(va)
        print('function', self.label(f), f'(query {va:#x})' if f != va else '')
        strs = [(a, self.im.string_at(a)) for a in sorted(self._str.get(f, ()))]
        strs = [(a, s) for a, s in strs if s]
        if strs:
            print(' strings:'); [print(f'   {a:08x} {s!r}') for a, s in strs]
        imps = sorted(self.im.imports[a] for a in self._imp.get(f, ()))
        if imps: print(' imports:', ', '.join(imps))
        print(' callees:'); [print('   ' + self.label(c)) for c in self.callees(f)]
        print(' callers:'); [print('   ' + self.label(c)) for c in self.callers(f)]
        ptr = [s for s, a in self.drefs if a == f]
        if ptr: print(' address taken at:', ' '.join(f'{s:08x}' for s in ptr[:20]))

    def tree(self, f, depth, up):
        seen = set()
        def rec(x, d, pad):
            print(pad + self.label(x) + (' ...' if x in seen and d < depth else ''))
            if x in seen or d >= depth: return
            seen.add(x)
            for y in (self.callers(x) if up else self.callees(x)):
                rec(y, d + 1, pad + '  ')
        rec(self.func_of(f), 0, '')

def main():
    pe, cmd = sys.argv[1], sys.argv[2]
    sys.stdout.reconfigure(encoding='utf-8')
    g = Graph(pe, rebuild=(cmd == 'rebuild'))
    arg = sys.argv[3] if len(sys.argv) > 3 else None
    if cmd == 'rebuild':
        print(f'{len(g.starts)} functions, {len(g.calls)} calls, {len(g.drefs)} data refs'); return
    if cmd == 'info': g.info(int(arg, 16))
    elif cmd in ('callers', 'callees'):
        g.tree(int(arg, 16), int(sys.argv[4]) if len(sys.argv) > 4 else 2, cmd == 'callers')
    elif cmd == 'func': print(g.label(g.func_of(int(arg, 16))))
    elif cmd == 'strref':
        g._idx(); pat = re.compile(arg, re.I)
        for f, addrs in sorted(g._str.items()):
            for a in sorted(addrs):
                s = g.im.string_at(a)
                if s and pat.search(s): print(f'{g.label(f)}  {a:08x} {s!r}')
    elif cmd == 'import':
        g._idx(); pat = re.compile(arg, re.I)
        for f, addrs in sorted(g._imp.items()):
            hits = [g.im.imports[a] for a in addrs if pat.search(g.im.imports[a])]
            if hits: print(g.label(f), ', '.join(sorted(hits)))
    elif cmd == 'vtable':
        pat = re.compile(arg)
        for name, vt, ms in g.vtabs:
            if pat.search(name):
                print(f'{name} vtable={vt:#x}')
                for i, m in enumerate(ms): print(f'   [{i}] {g.label(m)}')
    elif cmd == 'name':
        n = load_names(); n[int(arg, 16)] = sys.argv[4]; save_names(n); print('saved')

if __name__ == '__main__':
    main()
