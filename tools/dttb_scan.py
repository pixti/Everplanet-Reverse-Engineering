"""Static locator + schema extractor for EverPlanet DTTB game-data tables.
Nothing is executed. Model documented in analysis/reports/dttb-schema.md.

Per-record deserializer pattern (reversed from NpcTable/SkillTable/BuffTable, unpacked Thai
GameClient.exe):
  reader.read(&mask, K)                         ; K presence-mask bytes (2 or 3) via vtable[+0x24]
  for each set bit i (byte0 bit0..7, byte1 bit0..7, ...), in serialization order:
      wstr : Reader_ReadWString(reader, &rec[off])   ; 0xadc820  = u32 charCount + 2*charCount bytes
      intN : reader.read(&rec[off], N)               ; N in {1,2,4}
      sub  : call <other>(...)                       ; nested struct / vector (size not modelled)
Field NAMES are NOT in the binary (positional bitmask); recover only stride, offsets, kinds.
"""
import sys, re
sys.path.insert(0, 'tools')
from capstone import Cs, CS_ARCH_X86, CS_MODE_32
from callgraph import Graph

E = sys.argv[1] if (len(sys.argv) > 1 and sys.argv[1].lower().endswith('.exe')) else 'EverPlanet_Free_Server/GameClient.exe'
g = Graph(E); im = g.im
md = Cs(CS_ARCH_X86, CS_MODE_32)
WSTR = 0xadc820   # Reader_ReadWString

def dis(va, count=1800):
    out = []
    for ins in md.disasm(im.read(va, count * 8), va):
        out.append(ins)
        if len(out) >= count:
            break
    return out

def _loc_base(loc):
    sign = -1 if loc.startswith('- ') else 1
    v = loc[2:]
    return sign * (int(v, 16) if v.startswith('0x') else int(v))

def deser_score(va):
    """count single-bit `test byte ptr [ebp +- N], pow2`, grouped by base byte."""
    locals_ = {}
    for ins in dis(va, 300):
        if ins.mnemonic == 'test':
            m = re.match(r'byte ptr \[ebp (- |\+ )(0x[0-9a-f]+|\d+)\], (0x[0-9a-f]+|\d+)', ins.op_str)
            if m:
                imm = int(m.group(3), 16) if m.group(3).startswith('0x') else int(m.group(3))
                if imm and not (imm & (imm - 1)):
                    locals_.setdefault(m.group(1) + m.group(2), 0)
                    locals_[m.group(1) + m.group(2)] += 1
        if ins.mnemonic == 'ret' and locals_:
            break
    if not locals_:
        return (0, None)
    # the mask "base" byte is the lowest-addressed local among a run; pick the one with the
    # most tests, then treat consecutive bytes as the following mask bytes.
    loc = max(locals_, key=locals_.get)
    return (sum(locals_.values()), loc)

def find_loaddttb(outer):
    g._idx()
    for c in g.callees(outer):
        if any((im.string_at(a) or '').find('dttb') >= 0 for a in g._str.get(c, ())):
            return c
    return None

def find_deser(ld):
    g._idx()
    best = (0, None, None)
    for t in g.callees(ld):
        sc, loc = deser_score(t)
        if sc > best[0]:
            best = (sc, t, loc)
    return best  # (score, deser, mask_local)

def stride_of(ld, deser):
    ins = dis(ld, 6000)
    for idx, i in enumerate(ins):
        if i.mnemonic == 'call' and i.op_str == hex(deser):
            for j in range(idx + 1, min(idx + 45, len(ins))):
                m = re.match(r'(e[a-z]{2}), (0x[0-9a-f]+)$', ins[j].op_str) if ins[j].mnemonic == 'add' else None
                if m and 0x10 <= int(m.group(2), 16) <= 0x8000:
                    return int(m.group(2), 16)
    return None

def mask_width(deser):
    """K = the count pushed for the first reader read at the top of the deserializer."""
    ins = dis(deser, 60)
    for idx, i in enumerate(ins):
        if i.mnemonic == 'call':
            for j in range(idx - 1, max(0, idx - 6), -1):
                m = re.match(r'(0x[0-9a-f]+|\d+)$', ins[j].op_str) if ins[j].mnemonic == 'push' else None
                if m:
                    return int(m.group(1), 16) if m.group(1).startswith('0x') else int(m.group(1))
            return None
    return None

def fields_of(deser, loc, K):
    """collect fields for tests on mask bytes loc..loc+K-1, in code (=bit) order.
    returns list of (bit_index_global, rec_offset, kind)."""
    ins = dis(deser, 1800)
    base = _loc_base(loc) if loc else None
    out = []
    for idx, i in enumerate(ins):
        if i.mnemonic != 'test':
            continue
        m = re.match(r'byte ptr \[ebp (- |\+ )(0x[0-9a-f]+|\d+)\], (0x[0-9a-f]+|\d+)', i.op_str)
        if not m:
            continue
        lb = _loc_base(m.group(1) + m.group(2))
        bytei = lb - base if base is not None else 0
        if not (0 <= bytei < (K or 3)):
            continue
        imm = int(m.group(3), 16) if m.group(3).startswith('0x') else int(m.group(3))
        if imm == 0 or (imm & (imm - 1)):
            continue
        bit = bytei * 8 + (imm.bit_length() - 1)
        off = None; kind = '?'; cnt = None
        for j in range(idx + 1, min(idx + 22, len(ins))):
            o = ins[j].op_str
            mm = re.search(r'\[e[a-z]{2} \+ (0x[0-9a-f]+)\]', o)
            if mm and off is None and 'ebp' not in o:
                off = int(mm.group(1), 16)
            if off is None and re.search(r'lea e[a-z]{2}, \[e(bx|di|si)\]$', o):
                off = 0
            pm = re.match(r'(0x[0-9a-f]+|\d+)$', o) if ins[j].mnemonic == 'push' else None
            if pm:
                v = int(pm.group(1), 16) if pm.group(1).startswith('0x') else int(pm.group(1))
                if v in (1, 2, 4):
                    cnt = v
            if ins[j].mnemonic == 'call':
                if o == hex(WSTR):
                    kind = 'wstr'
                elif '+ 0x24]' in o or '+ 0x28]' in o:
                    kind = 'int%d' % (cnt or 4)
                elif o.startswith('0x'):
                    kind = 'sub:' + o
                else:
                    kind = 'vcall'
                break
        out.append((bit, off, kind))
    out.sort(key=lambda t: t[0])
    return out

def schema(name):
    outer = TABLES[name]
    ld = find_loaddttb(outer)
    sc, deser, loc = find_deser(ld) if ld else (0, None, None)
    stride = stride_of(ld, deser) if (ld and deser) else None
    K = mask_width(deser) if deser else None
    fields = fields_of(deser, loc, K) if (deser and loc) else []
    return dict(outer=outer, loaddttb=ld, deser=deser, loc=loc, stride=stride, K=K, fields=fields)

TABLES = {
    'NpcTable': 0x8c3a40, 'SkillTable': 0x8f6910, 'GuardianTable': 0x96c500, 'CoupleTable': 0x97eed0,
    'ItemTable': 0x99b140, 'MonsterTable': 0x9e5070, 'VehicleTable': 0xa45280, 'QuestTable': 0xa5bbf0,
    'QuestGroupTable': 0xa5cb00, 'GeneralScriptTable': 0x432c20, 'BuffTable': 0x437500, 'AchvTable': 0x4db320,
    'ItemStatPresetTable': 0x527250, 'ReactorTable': 0x540590, 'MapRegenRateTable': 0x590430,
    'TitleTable': 0x5f6810, 'BingoTable': 0x684910, 'RegionTable': 0x6e1400, 'ItemSetTable': 0x78f200,
    'RecipeTable': 0x7a01c0, 'EventSpaceTable': 0x822990, 'BreakableTable': 0x82d7e0,
}

if __name__ == '__main__':
    which = sys.argv[2] if len(sys.argv) > 2 else None
    for name, outer in TABLES.items():
        if which and which != name:
            continue
        s = schema(name)
        print("%-20s deser=%s K=%s stride=%s nfields=%d" % (
            name, s['deser'] and hex(s['deser']), s['K'],
            s['stride'] and hex(s['stride']), len(s['fields'])))
        if which:
            for bit, off, kind in s['fields']:
                print("    bit%-3d off=%-6s %s" % (bit, hex(off) if off is not None else '?', kind))
