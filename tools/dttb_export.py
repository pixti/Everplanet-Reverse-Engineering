"""Export decoded DTTB tables (analysis/dttb-json, from tools/dttb_emu.py) for packet analysis.

  analysis/dttb-csv/<Table>.csv   id + one column per mask bit (lists/objects as JSON)
  analysis/dttb-csv/ids.tsv       every id of every table: id, table, name, extra
                                  (lookup dictionary: "which thing is id N?")

Name/description bits are LIKELY (chosen from observed values: Korean display text);
the binary has no field names.  Monster names are not in MonsterTable; the only named
source found so far is MonsterCardTable.bml (card monsters only, attribute monsterId).

    python tools/dttb_export.py
"""
import csv, json, os, glob, re, sys

D = 'analysis/dttb-json'
OUT = 'analysis/dttb-csv'
GAMEDB = 'extracted/official/GameDb/@kr'

# table -> (name bit, description/extra bit)   [LIKELY, from values]
NAMES = {
    'ItemTable': ('b0', 'b1'), 'NpcTable': ('b0', 'b1'), 'QuestTable': ('b0', 'b6'),
    'SkillTable': ('b1', None), 'BuffTable': ('b4', 'b5'), 'ReactorTable': ('b0', None),
    'RecipeTable': ('b1', 'b5'), 'RegionTable': ('b1', None), 'TitleTable': ('b0', 'b4'),
    'ItemSetTable': ('b0', None), 'AchvTable': ('b0', 'b1'), 'VehicleTable': ('b0', 'b1'),
    'EventSpaceTable': ('b0', None), 'BreakableTable': ('b0', None), 'GuardianTable': ('b0', None),
    'QuestGroupTable': ('b0', 'b2'), 'ItemStatPresetTable': ('b0', None), 'CoupleTable': ('b0', None),
    'GeneralScriptTable': ('b0', None), 'MonsterTable': (None, 'b7'), 'BingoTable': (None, None),
}

def cell(v):
    if v is None:
        return ''
    if isinstance(v, (str, int)):
        return v
    return json.dumps(v, ensure_ascii=False)

def monster_card_names():
    p = os.path.join(GAMEDB, 'MonsterCardTable.bml.xml')
    names = {}
    if os.path.exists(p):
        for m in re.finditer(r'<MonsterCard [^>]*?name="([^"]*)" monsterId="(\d+)"',
                             open(p, encoding='utf-8').read()):
            names.setdefault(int(m.group(2)), m.group(1))
    return names

def main():
    os.makedirs(OUT, exist_ok=True)
    cards = monster_card_names()
    index = []
    for p in sorted(glob.glob(os.path.join(D, '*.json'))):
        t = os.path.basename(p)[:-5]
        rows = json.load(open(p, encoding='utf-8'))
        bits = sorted({k for r in rows for k in r if re.match(r'b\d+$', k)}, key=lambda k: int(k[1:]))
        with open(os.path.join(OUT, t + '.csv'), 'w', encoding='utf-8-sig', newline='') as f:
            w = csv.writer(f)
            w.writerow(['id'] + bits)
            for r in rows:
                w.writerow([r['id']] + [cell(r.get(b)) for b in bits])
        nb, xb = NAMES.get(t, (None, None))
        for r in rows:
            name = r.get(nb, '') if nb else ''
            if t == 'MonsterTable' and not name:
                name = cards.get(r['id'], '')
            extra = r.get(xb, '') if xb else ''
            index.append((r['id'], t, cell(name), cell(extra)))
        print('%-20s %6d rows, %d bit columns' % (t, len(rows), len(bits)))
    index.sort()
    with open(os.path.join(OUT, 'ids.tsv'), 'w', encoding='utf-8', newline='') as f:
        f.write('id\ttable\tname\textra\n')
        for i, t, n, x in index:
            f.write('%d\t%s\t%s\t%s\n' % (i, t, str(n).replace('\t', ' ').replace('\n', ' '),
                                          str(x).replace('\t', ' ').replace('\n', ' ')[:200]))
    print('ids.tsv: %d ids, %d monster names from MonsterCardTable' % (
        len(index), sum(1 for i, t, n, _ in index if t == 'MonsterTable' and n)))

if __name__ == '__main__':
    main()
