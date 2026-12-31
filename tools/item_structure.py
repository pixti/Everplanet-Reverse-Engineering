"""ItemTable structure analysis (Data Catalog stage 1) - read-only.

Inputs (never modified):
  analysis/dttb-json/T1/ItemTable.json   T1 ItemTable decoded by the original deserializer
                                          (tools/dttb_emu.py with dttb_parse.DIR = extracted/T1/GameDb/@th;
                                          T2 ItemTable.dttb is byte-identical to T1)
  analysis/dttb-json/ItemTable.json      K (Korean official) ItemTable - only for Korean reference names
  EverPlanet_Free_Server/GameClient.exe  enum name arrays (UTF-16 string pointer tables in .rdata)
Outputs:
  analysis/catalog/item-enums.json          enum arrays read from the exe (index = numeric value)
  analysis/catalog/item-field-profile.json  per-field statistics (fill, types, distinct, range, top, per ID group)
  analysis/catalog/item-crosstab.json       ID sub-code x avatar folder x b45, b43 x b48, per-group b45

The enum index rule (array position = value, 'none' = 0) is verified on GameServiceType against captured
PuNpcInteractService codes (T1-4: 0x09, 0x0e, 0x10(T2), 0x16, 0x21, 0x33 all match) - see
analysis/reports/item-table-structure.md.

usage:  python tools/item_structure.py
"""
import collections, json, os, re, struct, sys
import pefile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
EXE = os.path.join(ROOT, 'EverPlanet_Free_Server', 'GameClient.exe')
T1 = os.path.join(ROOT, 'analysis', 'dttb-json', 'T1', 'ItemTable.json')
K = os.path.join(ROOT, 'analysis', 'dttb-json', 'ItemTable.json')
OUT = os.path.join(ROOT, 'analysis', 'catalog')

# enum arrays: (name, table VA, start index, length). Names = StringBag group of the same values where one
# exists; None = no StringBag group / no name found in the client (the values are still exact).
ENUMS = [
    ('ArmorMaterial', 0xe7b828, 0, 5),
    ('ItemGrade', 0xe7b828, 5, 7),
    (None, 0xe7b828, 12, 19),                 # none public cloth leather metal shield ... soft hard (name UNKNOWN)
    ('ItemBindType', 0xe7b828, 31, 4),
    ('BagCategory', 0xe7b828, 35, 7),
    ('EnchantableType', 0xe7b828, 47, 11),
    ('ItemCategory', 0xe7b828, 58, 83),     # followed by grow/harvest/old/fair/good/superb (other enums, no 'none' separator),
    ('ItemClass', 0xe7cad0, 798, 126),
    ('GameServiceType', 0xe7cad0, 0, 52),
    ('EquipSlotType', 0xe7e5b4, 97, 31),
]


class Exe:
    def __init__(self, path):
        self.d = open(path, 'rb').read()
        self.pe = pefile.PE(path, fast_load=True)
        self.base = self.pe.OPTIONAL_HEADER.ImageBase

    def off(self, va):
        return self.pe.get_offset_from_rva(va - self.base)

    def wstr(self, va):
        try:
            o = self.off(va)
        except Exception:
            return None
        e = o
        while e < len(self.d) - 1 and self.d[e:e + 2] != b'\0\0':
            e += 2
        try:
            s = self.d[o:e].decode('utf-16-le')
        except UnicodeDecodeError:
            return None
        return s if s and all(32 <= ord(c) < 127 for c in s) else None

    def names(self, table_va, start, n):
        o = self.off(table_va)
        return [self.wstr(struct.unpack_from('<I', self.d, o + 4 * (start + i))[0]) for i in range(n)]

    def avatar_folders(self):
        o = self.d.find('01Upper'.encode('utf-16-le'))
        seg = self.d[o:o + 1400]
        return [x.decode('utf-16-le') for x in re.findall(rb'(?:[\x20-\x7e]\x00){2,}', seg)
                if x.decode('utf-16-le')[:2].isdigit()]


def profile(rows):
    keys = sorted({k for r in rows for k in r if k != 'id'}, key=lambda k: int(k[1:]))
    out = {}
    for k in keys:
        vals = [r[k] for r in rows if k in r]
        sv = collections.Counter(json.dumps(v, ensure_ascii=False) for v in vals)
        ints = [v for v in vals if isinstance(v, int)]
        grp = collections.Counter(r['id'] // 1000000 for r in rows if k in r)
        out[k] = dict(filled=len(vals), fill_pct=round(100 * len(vals) / len(rows), 2),
                      types=dict(collections.Counter(type(v).__name__ for v in vals)),
                      distinct=len(sv), min=min(ints) if ints else None, max=max(ints) if ints else None,
                      top=[[json.loads(x) if len(x) < 200 else x[:200], n] for x, n in sv.most_common(8)],
                      by_group={str(g): n for g, n in sorted(grp.items())})
    return out


def main():
    exe = Exe(EXE)
    enums = {}
    for name, va, start, n in ENUMS:
        vals = exe.names(va, start, n)
        assert vals[0] == 'none' and None not in vals, (name, vals)
        enums[name or 'enum@%x+%d' % (va, start)] = dict(table_va='0x%x' % va, start=start, values=vals)
    folders = exe.avatar_folders()
    enums['AvatarFolder(ID sub-code)'] = dict(source='UTF-16 list next to "Equip/%s/E%06d"', values=folders)

    rows = json.load(open(T1, encoding='utf-8'))
    kname = {r['id']: r.get('b0') for r in json.load(open(K, encoding='utf-8'))}
    ic = enums['ItemClass']['values']
    fold = {int(f[:2]): f for f in folders}
    sub = collections.defaultdict(collections.Counter)
    grp = collections.defaultdict(collections.Counter)
    mat = collections.Counter()
    for r in rows:
        g, s = r['id'] // 1000000, (r['id'] // 10000) % 100
        grp[g][r.get('b45')] += 1
        if g in (201, 251):
            sub['%d-%02d' % (g, s)][r.get('b45')] += 1
        if 'b43' in r:
            mat[(r['b43'], r.get('b48'))] += 1
    cross = dict(
        subcode_vs_class={k: dict(folder=fold.get(int(k[-2:])),
                                  classes={(ic[c] if c is not None else '-'): n for c, n in v.most_common()})
                          for k, v in sorted(sub.items())},
        group_vs_class={str(g): {(ic[c] if c is not None else '-'): n for c, n in v.most_common()}
                        for g, v in sorted(grp.items())},
        b43_vs_b48=[[a, b, n] for (a, b), n in mat.most_common()],
        k_name_coverage=sum(1 for r in rows if r['id'] in kname))
    os.makedirs(OUT, exist_ok=True)
    for fn, obj in (('item-enums.json', enums), ('item-field-profile.json', profile(rows)),
                    ('item-crosstab.json', cross)):
        json.dump(obj, open(os.path.join(OUT, fn), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
        print('->', os.path.join(OUT, fn))
    print('records', len(rows), '| K-name coverage', cross['k_name_coverage'])


if __name__ == '__main__':
    main()
