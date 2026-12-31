"""Catalog baseline v2 (update layer).  The v1 file analysis/catalog/catalog-baseline.json is NOT modified; this writes
analysis/catalog/catalog-baseline-v2.json which references v1 by sha256 and adds what v1 lacked:

  * source provenance: T1 / T2 (build 1828) and K (build 1842) as separate entries - exe sha256, Data file sha256s,
    GameClient.pin, T1 patch.applied.json snapshot
  * T1 drift: every file of EverPlanet_Free_Server compared with analysis/hashes/T1-before-capture-20260928.sha256
    (the snapshot taken before the first capture), plus the GameDb content difference (BuffTable 1018502 b5)
  * which analysis / capture used which T1 exe (from file times and capture times, see t1-launcher-patch-timeline.md)
  * the K/T1 static comparison facts accepted as the current reference point (korean-client-message-compare.json)
  * facts added in the 2026-09-30 drop/community step (drop-table-analysis.json, dttb-flags-check.json)
Nothing is regenerated: catalogs, fixtures and captures are only hashed.

usage:  python tools/catalog_baseline_update.py
"""
import hashlib, json, os, time, collections

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
J = lambda *p: os.path.join(ROOT, *p)
CAT = J('analysis', 'catalog')


def sha(p):
    h = hashlib.sha256()
    with open(p, 'rb') as f:
        for b in iter(lambda: f.read(1 << 20), b''):
            h.update(b)
    return h.hexdigest()


def mtime(p):
    return time.strftime('%Y-%m-%d %H:%M:%S', time.localtime(os.path.getmtime(p)))


def dir_hashes(d):
    out = {}
    for root, _, files in os.walk(d):
        for fn in files:
            p = os.path.join(root, fn)
            out[os.path.relpath(p, d).replace('\\', '/')] = sha(p)
    return out


def load_snapshot(p):
    out = {}
    for line in open(p, encoding='utf-8', errors='replace'):
        line = line.strip()
        if ' *' in line:
            h, f = line.split(' *', 1)
            out[f[2:] if f.startswith('./') else f] = h
    return out


def fileinfo(p):
    return dict(path=os.path.relpath(p, ROOT).replace('\\', '/'), sha256=sha(p), size=os.path.getsize(p), mtime=mtime(p)) \
        if os.path.exists(p) else dict(path=os.path.relpath(p, ROOT).replace('\\', '/'), missing=True)


def main():
    v1 = J('analysis', 'catalog', 'catalog-baseline.json')
    out = dict(version=2, generated=time.strftime('%Y-%m-%d %H:%M:%S'), generated_by='tools/catalog_baseline_update.py',
               rule='update layer: v1 preserved unchanged; nothing regenerated; K never merged into T1/T2',
               base=dict(v1=fileinfo(v1), v1_generated=json.load(open(v1, encoding='utf-8'))['generated']))

    # ---- sources -------------------------------------------------------------------------------------------------
    t1dir, t2dir = J('EverPlanet_Free_Server'), J('EverPlanet_Free_Server_2')
    t1_now = dir_hashes(t1dir)
    snap = load_snapshot(J('analysis', 'hashes', 'T1-before-capture-20260928.sha256'))
    changed = sorted(f for f in snap if f in t1_now and t1_now[f] != snap[f])
    added = sorted(f for f in t1_now if f not in snap)
    removed = sorted(f for f in snap if f not in t1_now)
    t1_data = {f[5:]: h for f, h in t1_now.items() if f.startswith('Data/')}
    pa = J('EverPlanet_Free_Server', 'patch.applied.json')
    out['sources'] = {
        'T1': dict(build=1828, folder='EverPlanet_Free_Server',
                   exe_current=fileinfo(J('EverPlanet_Free_Server', 'GameClient.exe')),
                   exe_previous=dict(sha256=snap.get('GameClient.exe'), source='analysis/hashes/T1-before-capture-20260928.sha256'),
                   data_files=len(t1_data), data_sha256=t1_data,
                   gamedb_archive=dict(file='Data/pk_24460834.chi', sha256_now=t1_data.get('pk_24460834.chi'),
                                       sha256_20260928=snap.get('Data/pk_24460834.chi')),
                   aaa_pk=dict(sha256_now=t1_data.get('aaa.pk'), sha256_20260928=snap.get('Data/aaa.pk')),
                   patch_applied_snapshot=dict(sha256=sha(pa), mtime=mtime(pa), content=json.load(open(pa, encoding='utf-8'))),
                   extracted_gamedb=dict(dir='extracted/T1/GameDb', extracted='2026-09-29 02:07 (before the 22:43 patch)')),
        'T2': dict(build=1828, folder='EverPlanet_Free_Server_2', exe=fileinfo(J('EverPlanet_Free_Server_2', 'GameClient.exe')),
                   data_sha256={f[5:]: h for f, h in dir_hashes(t2dir).items() if f.startswith('Data/')}),
        'K': dict(build=1842, note='reference only - never merged into T1/T2 catalogs',
                  exe_packed=fileinfo(J('GameClient.exe')), exe_dump=fileinfo(J('GameClient_DP.exe')),
                  pin=fileinfo(J('GameClient.pin')), data_sha256=dir_hashes(J('Data')))}
    for s in ('T2', 'K'):
        out['sources'][s]['data_files'] = len(out['sources'][s]['data_sha256'])

    # ---- T1 drift ------------------------------------------------------------------------------------------------
    out['t1_drift'] = dict(
        compared_with='analysis/hashes/T1-before-capture-20260928.sha256',
        changed=[dict(file=f, before=snap[f][:16], now=t1_now[f][:16], mtime=mtime(os.path.join(t1dir, f))) for f in changed],
        added=[dict(file=f, mtime=mtime(os.path.join(t1dir, f))) for f in added], removed=removed,
        gamedb_content=dict(files_compared=115, identical=114, changed=['@th/BuffTable.dttb'],
                            record_change=dict(table='BuffTable', id=1018502, field='b5',
                                               before='{statMod:0:type} {statMod:0:x100}% เพิ่มขึ้น',
                                               after='{statMod:0:type} {statMod:0:x1}% เพิ่มขึ้น'),
                            note='extracted/T1 (catalog source) = pre-patch; Item/NPC/Quest/Monster/Skill/Map sources identical to current T1'),
        catalogs_affected='none of the 7 catalogs; Skill->Buff id links unaffected; BuffTable text b5 of 1018502 differs from current T1 Data',
        t1_extra_locale_gamedb=dict(archives={'pk_3318347a.chi': 'GameDb/@jp', 'pk_4bd8da3a.chi': 'GameDb/@kr', 'pk_5d92567a.chi': 'GameDb/@us'},
                                    mtime='2026-09-23 14:55 (before analysis start)',
                                    note='T1-only; same row counts as @th, content differs in most tables; which locale the T1 client '
                                         'loads at runtime = UNKNOWN; catalogs use @th (see dttb-flags-check.json)'))

    # ---- provenance -----------------------------------------------------------------------------------------------
    out['t1_exe_provenance'] = {
        '62e567f8 (before 2026-09-29 22:43:29)': ['proto-catalog / net-message-schema (2026-09-28)', 'DTTB emulator development',
                                                  'T1-1 capture 2026-09-29 03:03', 'T1-2 capture 2026-09-29 22:12',
                                                  'localhost runs up to 2026-09-29 22:39'],
        '7ce14cdb (current)': ['T1-3 capture 2026-09-29 22:44', 'T1-4 capture 2026-09-30', 'localhost runs from 2026-09-29 23:00',
                               'all 2026-09-30 DTTB decodes and catalogs (dttb_emu runs the current exe)', 'K/T1 comparisons'],
        'no copy of 62e567f8 exists': 'code difference between the two T1 exes = UNKNOWN; 859/862 proto-catalog vtables and all '
                                      'decode addresses still valid on 7ce14cdb (INFERENCE: message/deserializer code unchanged)'}

    # ---- K/T1 static reference point ------------------------------------------------------------------------------
    mc = json.load(open(os.path.join(CAT, 'korean-client-message-compare.json'), encoding='utf-8'))
    out['k_t1_static_reference'] = dict(
        accepted='2026-09-30 (user accepted as the current analysis reference point)',
        message_compare=dict(file='analysis/catalog/korean-client-message-compare.json',
                             sha256=sha(os.path.join(CAT, 'korean-client-message-compare.json')),
                             classes=mc['classes'], status_counts=mc['status_counts'],
                             k_only=len(mc['k_only_registered_classes']), t1_only=len(mc['t1_only_registered_classes']),
                             unknown_tool_limit=['PdDunFightResult', 'PhysicsProperty', 'PqGuildSearch']),
        confirmed_static=['859 message read/write functions instruction-identical (callees depth 2)', 'object sizes identical',
                          'network core, framing, encryption identical', 'message structures identical'],
        differences=['K country-code check active (cmp al,[0xe97a78]) / T1 patched out (cmp al,al + nop)',
                     'K world/game connection helper enters code-virtualizer (push imm; jmp 0xeac236) / T1 simplified',
                     'K MainAppShell startup shell virtualized (6 VM entries) / T1 has plain startup code'],
        unknown=['K country-code expected value', 'role of the virtualized connection helper', 'K HShield init location/behaviour',
                 'K launch / web-launch mode code source', 'K PqChaSelect helper', 'old vs new T1 exe code difference'])

    # ---- new facts of this step -----------------------------------------------------------------------------------
    out['facts_20260930_drop_step'] = dict(
        files={f: sha(os.path.join(CAT, f)) for f in ('drop-table-analysis.json', 'dttb-flags-check.json', 'community-evidence.json')
               if os.path.exists(os.path.join(CAT, f))},
        itemtable_b21='isWorldDrop (STATIC_CONFIRMED: DTTB reader writes b15..b27 to record +0x40..+0x4c, XML loader writes '
                      'isShownAsQuestItem..isPoloItem to the same offsets; b21 = +0x46 = isWorldDrop)',
        note='catalogs not regenerated; item-field-definitions.json still lists b16-b27 as UNKNOWN -> catalog update required later')

    # ---- catalogs / fixtures unchanged check -------------------------------------------------------------------------
    v1d = json.load(open(v1, encoding='utf-8'))
    same = {}
    for name, c in v1d['catalogs'].items():
        files = {f: (h['sha256'] if isinstance(h, dict) else h) for f, h in (c.get('catalog_files') or {}).items()}
        same[name] = all(os.path.exists(os.path.join(CAT, f)) and sha(os.path.join(CAT, f)) == h for f, h in files.items()) if files else None
    out['v1_catalog_files_unchanged'] = same
    json.dump(out, open(os.path.join(CAT, 'catalog-baseline-v2.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('T1 changed', len(changed), changed[:20]); print('T1 added', len(added), added[:20]); print('removed', removed[:10])
    print('v1 catalog files unchanged', same)
    print({s: out['sources'][s].get('data_files') for s in out['sources']})


if __name__ == '__main__':
    main()
