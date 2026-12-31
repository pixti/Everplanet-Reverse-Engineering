"""ItemTable bN -> client item record struct offset, for every presence bit (DTTB reader run under Unicorn).

Used for the equipment rules (analysis: WORK.md "장비 이동"): the client's equip check 0x99ad40 reads item record
+0x90 (min level), +0x94 (max level), +0x98..+0x9c (job list), +0xa8 (gender); the equip slot function 0x521bb0 takes
+0xc4 (ItemClass) and +0x44 (isOverlayEquip); bag checks use +0x134. This tool tells which bN is stored there.
Output: analysis/catalog/item-struct-offsets.json      usage: python tools/item_struct_offsets.py
"""
import sys, os, json
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import dttb_emu as de, dttb_parse as dp, dttb_scan as ds

WANT = {0x44: 'isOverlayEquip', 0x90: 'equip min level', 0x94: 'equip max level', 0x98: 'job list (vector begin)',
        0x9c: 'job list (vector end)', 0xa8: 'gender', 0xc4: 'ItemClass', 0x134: 'bag type'}


def main():
    emu = de.DeserEmu()
    s = ds.schema('ItemTable')
    rs = de.find_resize(s['loaddttb'], s['deser']) if s['loaddttb'] else None
    conv = de.find_conv(s['loaddttb'], s['deser'])
    emu.setup(s['deser'], s['loc'], s['K'], s['stride'], rs, conv)
    found = {}
    n = 0
    for rid, K, body in dp.records('ItemTable'):
        log, used = emu.run(body)
        rec = emu._u32(emu.heap_base) if rs else emu.heap_base
        for i, (bit, kind, chunk) in enumerate(log):
            if isinstance(bit, int) and i in emu.addrs:
                off = emu.addrs[i] - rec
                if 0 <= off < 0x400:
                    found.setdefault(bit, {}).setdefault(off, [len(chunk) if isinstance(chunk, bytes) else None, rid])
        n += 1
        if n >= 4000:
            break
    rows = {}
    for bit, offs in sorted(found.items()):
        rows['b%d' % bit] = {hex(o): dict(size=v[0], sample=v[1], meaning=WANT.get(o)) for o, v in sorted(offs.items())}
    json.dump(dict(generated_by='tools/item_struct_offsets.py', records_scanned=n, fields=rows),
              open(os.path.join('analysis', 'catalog', 'item-struct-offsets.json'), 'w', encoding='utf-8'), indent=1)
    for b, offs in rows.items():
        hit = {o: v['meaning'] for o, v in offs.items() if v['meaning']}
        print(b, list(offs)[:4], hit or '')


if __name__ == '__main__':
    main()
