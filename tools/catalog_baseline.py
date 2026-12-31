"""Catalog baseline / snapshot - records the current state of every catalog WITHOUT regenerating or changing anything.

Reads (only): analysis/catalog/*.json (catalogs, field definitions, verify files), source dttb / MapDb files,
              analysis/net/*/events.jsonl (capture hashes)
Writes: analysis/catalog/catalog-baseline.json  (the human report is analysis/reports/catalog-baseline.md)

Later changes can be checked against this file: same catalog file sha256 + same verify results = baseline intact.

usage:  python tools/catalog_baseline.py
"""
import collections, glob, hashlib, json, os, time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
J = lambda *p: os.path.join(ROOT, *p)
CAT = J('analysis', 'catalog')
sha = lambda p: hashlib.sha256(open(p, 'rb').read()).hexdigest()
load = lambda fn: json.load(open(os.path.join(CAT, fn), encoding='utf-8'))

CATALOGS = {
    'item': dict(tool='tools/item_structure.py + tools/item_catalog.py', report='analysis/reports/item-catalog.md',
                 sources=['extracted/T1/GameDb/@th/ItemTable.dttb', 'extracted/T2/GameDb/@th/ItemTable.dttb'], k_rows=23278,
                 fields='item-field-definitions.json', rows_key=('item-catalog.json', 'items')),
    'npc': dict(tool='tools/npc_catalog.py', report='analysis/reports/npc-catalog.md',
                sources=['extracted/T1/GameDb/@th/NpcTable.dttb', 'extracted/T2/GameDb/@th/NpcTable.dttb'], k_rows=1164,
                fields='npc-field-definitions.json', rows_key=('npc-catalog.json', 'npcs')),
    'quest': dict(tool='tools/quest_catalog.py', report='analysis/reports/quest-catalog.md',
                  sources=['extracted/T1/GameDb/@th/QuestTable.dttb', 'extracted/T2/GameDb/@th/QuestTable.dttb'], k_rows=2349,
                  fields='quest-field-definitions.json', rows_key=('quest-catalog.json', 'quests')),
    'monster': dict(tool='tools/monster_catalog.py', report='analysis/reports/monster-catalog.md',
                    sources=['extracted/T1/GameDb/@th/MonsterTable.dttb', 'extracted/T2/GameDb/@th/MonsterTable.dttb'], k_rows=1711,
                    fields='monster-field-definitions.json', rows_key=('monster-catalog.json', 'monsters')),
    'skill': dict(tool='tools/skill_catalog.py', report='analysis/reports/skill-catalog.md',
                  sources=['extracted/T1/GameDb/@th/SkillTable.dttb', 'extracted/T2/GameDb/@th/SkillTable.dttb',
                           'extracted/T1/GameDb/@th/BuffTable.dttb', 'extracted/T2/GameDb/@th/BuffTable.dttb'], k_rows=4489,
                  fields='skill-field-definitions.json', rows_key=('skill-catalog.json', 'skills')),
    'map': dict(tool='tools/map_catalog.py', report='analysis/reports/map-catalog.md',
                sources=['extracted/T1/GameDb/@th/MapDb.bml.xml', 'extracted/T2/GameDb/@th/MapDb.bml.xml'], k_rows=455,
                fields='map-field-definitions.json', rows_key=('map-catalog.json', 'maps')),
    'cross': dict(tool='tools/cross_catalog.py', report='analysis/reports/cross-catalog-validation.md', sources=[], k_rows=None,
                  fields=None, rows_key=None),
}


def field_status(fn):
    if not fn or not os.path.exists(os.path.join(CAT, fn)):
        return None
    d = load(fn)
    out = collections.defaultdict(list)
    for k, v in d.items():
        if isinstance(v, dict) and 'status' in v and k.startswith('b'):
            label = k + ('=' + v['interpreted_field'] if v.get('interpreted_field') else '')
            out[v['status'].split()[0]].append(label)
    return dict(out) or None


def main():
    out = dict(generated=time.strftime('%Y-%m-%d %H:%M:%S'), generated_by='tools/catalog_baseline.py',
               rule='read-only snapshot; catalogs were not regenerated for this file', catalogs={})
    for name, c in CATALOGS.items():
        files = sorted(f for f in glob.glob(os.path.join(CAT, name + '-*')) if not f.endswith('.md'))
        if name == 'cross':
            files = sorted(glob.glob(os.path.join(CAT, 'cross-catalog-*')))
        entry = dict(tool=c['tool'], report=c['report'],
                     source_hashes={s: sha(J(s)) for s in c['sources'] if os.path.exists(J(s))},
                     catalog_files={os.path.basename(f): dict(sha256=sha(f), bytes=os.path.getsize(f)) for f in files},
                     k_rows_reference_only=c['k_rows'])
        if c['rows_key']:
            fn, key = c['rows_key']
            entry['rows'] = len(load(fn)[key])
        vfn = name + '-catalog-verify.json' if name != 'cross' else 'cross-catalog-verify.json'
        if os.path.exists(os.path.join(CAT, vfn)):
            entry['last_verify'] = load(vfn)
        entry['field_status'] = field_status(c['fields'])
        out['catalogs'][name] = entry
    # item: field definitions use a different layout for enums; add the extra item files
    for extra in ('item-enums.json', 'item-field-profile.json', 'item-crosstab.json', 'item-category-tree.json'):
        p = os.path.join(CAT, extra)
        out['catalogs']['item']['catalog_files'][extra] = dict(sha256=sha(p), bytes=os.path.getsize(p))
    out['captures'] = {os.path.basename(os.path.dirname(p)): sha(p) for p in sorted(glob.glob(J('analysis', 'net', '*', 'events.jsonl')))}
    json.dump(out, open(os.path.join(CAT, 'catalog-baseline.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1, default=str)
    for n, e in out['catalogs'].items():
        print('%-8s rows %-6s files %2d  status %s' % (n, e.get('rows'), len(e['catalog_files']),
                                                     {k: len(v) for k, v in (e['field_status'] or {}).items()}))
    print('captures', len(out['captures']))


if __name__ == '__main__':
    main()
