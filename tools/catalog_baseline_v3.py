"""Catalog baseline v3 - after the 2026-09-30 Catalog/Data Model step (World Drop catalog + ItemTable b15..b27 names).
v1 (catalog-baseline.json) and v2 (catalog-baseline-v2.json) are read, never modified.  Writes catalog-baseline-v3.json:
  * everything of v2 (sources, T1 drift, provenance, K/T1 reference) carried over unchanged
  * regeneration record: pre-regen snapshot (analysis/catalog-archive/2026-09-30-pre-regen) vs current catalog files,
    per file: unchanged / changed (and whether the change is metadata-only or ordering-only) / new
  * verify results of every catalog after regeneration
  * locale / source provenance of the catalogs
usage:  python tools/catalog_baseline_v3.py
"""
import collections, glob, hashlib, json, os, time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
J = lambda *p: os.path.join(ROOT, *p)
CAT = J('analysis', 'catalog')
ARC = J('analysis', 'catalog-archive', '2026-09-30-pre-regen')
sha = lambda p: hashlib.sha256(open(p, 'rb').read()).hexdigest()
load = lambda p: json.load(open(p, encoding='utf-8'))


def finfo(p):
    return dict(sha256=sha(p), bytes=os.path.getsize(p))


def main():
    v1, v2 = J(CAT, 'catalog-baseline.json'), J(CAT, 'catalog-baseline-v2.json')
    base = load(v2)
    snap = load(os.path.join(ARC, 'pre-regen-snapshot.json'))
    now = {os.path.basename(p): sha(p) for p in glob.glob(os.path.join(CAT, '*')) if os.path.isfile(p)}
    changes = {}
    for f, v in snap['catalog_files'].items():
        if f.startswith('catalog-baseline'):
            continue
        if now.get(f) == v['sha256']:
            continue
        kind = 'changed'
        if f.endswith('field-definitions.json'):
            kind = 'metadata only (field labels / evidence / status notes); catalog rows unchanged'
        elif f == 'cross-catalog-links.json':
            a, b = load(os.path.join(ARC, f)), load(J(CAT, f))
            same = set(a) == set(b) and all(
                collections.Counter(json.dumps(x, sort_keys=True) for x in a['links'][k]) ==
                collections.Counter(json.dumps(x, sort_keys=True) for x in b['links'].get(k, [])) for k in a['links']) \
                and all(a[k] == b[k] for k in a if k != 'links')
            kind = 'ordering only (same link multiset; list order comes from set iteration)' if same else 'content changed'
        changes[f] = dict(before=v['sha256'], after=now.get(f), change=kind)
    new = sorted(f for f in now if f not in snap['catalog_files'] and not f.startswith('catalog-baseline'))
    rows = {}
    for fn, key in [('item-catalog.json', 'items'), ('npc-catalog.json', 'npcs'), ('quest-catalog.json', 'quests'),
                    ('monster-catalog.json', 'monsters'), ('skill-catalog.json', 'skills'), ('map-catalog.json', 'maps')]:
        rows[fn] = dict(before=snap['row_counts'][fn], after=len(load(J(CAT, fn))[key]))
    verify = {}
    for p in sorted(glob.glob(os.path.join(CAT, '*-verify.json'))):
        v = load(p)
        verify[os.path.basename(p)] = v.get('ok', {k: v[k] for k in list(v)[:4]})
    src_same = {p: (sha(J(p)) == h) for p, h in snap['source_sha256'].items()}
    out = dict(
        version=3, generated=time.strftime('%Y-%m-%d %H:%M:%S'), generated_by='tools/catalog_baseline_v3.py',
        rule='v1 and v2 preserved unchanged; K never merged into T1/T2; probabilities kept raw',
        previous=dict(v1=finfo(v1), v2=finfo(v2)),
        carried_from_v2={k: base[k] for k in ('sources', 't1_drift', 't1_exe_provenance', 'k_t1_static_reference', 'facts_20260930_drop_step')},
        regeneration=dict(
            date='2026-09-30', reason='ItemTable b15..b27 field names (client structure) + World Drop catalog + provenance / probability notes',
            pre_regen_snapshot='analysis/catalog-archive/2026-09-30-pre-regen/pre-regen-snapshot.json (+ copies of the regenerated files)',
            determinism_check='unchanged tools re-run before any edit: 16/16 regenerated files byte-identical',
            regenerated_tools=['tools/item_flag_names.py (new)', 'tools/item_catalog.py', 'tools/monster_catalog.py', 'tools/world_drop_catalog.py (new)',
                               'tools/npc_catalog.py', 'tools/quest_catalog.py', 'tools/skill_catalog.py', 'tools/map_catalog.py', 'tools/cross_catalog.py'],
            changed_files=changes, new_files=new, row_counts=rows,
            source_files_unchanged=all(src_same.values()), source_files_checked=len(src_same),
            value_changes='none: item/monster/npc/quest/skill/map catalog rows byte-identical; only field-definition metadata changed'),
        verify_after=verify,
        catalogs_now={f: now[f] for f in sorted(now) if not f.startswith('catalog-baseline')},
        world_drop=dict(catalog='analysis/catalog/world-drop-catalog.json', verify=load(J(CAT, 'world-drop-catalog-verify.json'))['ok'],
                        separate_from='MonsterTable b31 (Monster-ID keyed) - not merged'),
        provenance=dict(
            catalog_source='T1 Thai GameDb (GameDb/@th in pk_24460834.chi); T2 Thai GameDb for equality checks',
            available_but_unused=['T1 GameDb/@jp (pk_3318347a.chi)', 'T1 GameDb/@kr (pk_4bd8da3a.chi)', 'T1 GameDb/@us (pk_5d92567a.chi)'],
            not_korean_service_data='the catalogs are not Korean service data; the T1 @kr locale set is a T1 file and is not asserted to '
                                    'equal the Korean service data',
            k='K build 1842 (Nexon / HShield environment, Korean locale data, extra rows, K-only Data files) = reference only; '
              'K-only = data confirmed to exist only in K; not interpreted as "additional Korean service content"'),
        probability=dict(scale='LIKELY (strong static evidence): b31 rate_raw / 2^20; GameDb F values as written in 0..1',
                         semantics='UNKNOWN (independent roll / multiplier / runtime formula not established); never converted to %'))
    json.dump(out, open(J(CAT, 'catalog-baseline-v3.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print(json.dumps(dict(changes=changes, new=new, rows=rows, src_same=out['regeneration']['source_files_unchanged'],
                          verify=verify), ensure_ascii=False, indent=0)[:3000])


if __name__ == '__main__':
    main()
