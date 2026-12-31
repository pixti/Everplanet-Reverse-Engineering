"""ItemTable boolean field names (b15..b27) from the client itself.  Read-only; nothing from the game runs natively.

Two independent readers of the SAME item record struct exist in T1 GameClient.exe:
  1. the DTTB record deserializer (binary ItemTable, presence-mask bits = our bN) - run under Unicorn (tools/dttb_emu.py);
     every reader call is logged with its destination address -> struct offset per bN
  2. the XML attribute loader (0x997xxx): `mov ecx, <L"attrName">; <compare>; ... add edi, <offset>` -> struct offset per name
A field name is accepted only when both readers store to the same offset.

Output: analysis/catalog/item-flag-name-evidence.json
usage:  python tools/item_flag_names.py
"""
import sys, os, re, struct, json
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import dttb_emu as de, dttb_parse as dp, dttb_scan as ds
from capstone import Cs, CS_ARCH_X86, CS_MODE_32
import pefile

# exe name list order (UTF-16 strings next to each other in .rdata, T1 VA 0xd7d4xx)
NAMES = ['isShownAsQuestItem', 'isWithdrawableQuestItem', 'isInalienable', 'isReusable', 'isOverlayEquip', 'isNoRndStat',
         'isWorldDrop', 'isForceIssuedSn', 'isCashItem', 'isOverlayDecomposable', 'isNotExtenderble', 'isActiveInQuickSlot',
         'isPoloItem']
BITS = range(15, 28)


def xml_loader_offsets(pe, img, base):
    text = [s for s in pe.sections if s.Name.startswith(b'.text')][0]
    tva = base + text.VirtualAddress
    tcode = img[text.VirtualAddress:text.VirtualAddress + text.Misc_VirtualSize]
    md = Cs(CS_ARCH_X86, CS_MODE_32)
    out = {}
    for n in NAMES:
        b = (n + '\0').encode('utf-16-le')
        hits = []
        for m in re.finditer(re.escape(b), img):
            va = base + m.start()
            for r in re.finditer(re.escape(b'\xb9' + struct.pack('<I', va)), tcode):   # mov ecx, imm32
                hits.append((va, tva + r.start()))
        rows = []
        for sva, h in hits:
            for ins in md.disasm(img[h - base:h - base + 0x120], h):
                mm = re.match(r'edi, (0x[0-9a-f]+|\d+)$', ins.op_str)
                if ins.mnemonic == 'add' and mm:
                    rows.append(dict(string_va=hex(sva), compare_at=hex(h), store_offset=int(mm.group(1), 0), store_insn=hex(ins.address)))
                    break
        out[n] = rows
    return out


def dttb_offsets():
    emu = de.DeserEmu()
    s = ds.schema('ItemTable')
    rs = de.find_resize(s['loaddttb'], s['deser']) if s['loaddttb'] else None
    conv = de.find_conv(s['loaddttb'], s['deser'])
    emu.setup(s['deser'], s['loc'], s['K'], s['stride'], rs, conv)
    found = {}
    for rid, K, body in dp.records('ItemTable'):
        log, used = emu.run(body)
        rec = emu._u32(emu.heap_base) if rs else emu.heap_base
        for i, (bit, kind, chunk) in enumerate(log):
            if isinstance(bit, int) and bit in BITS and bit not in found and i in emu.addrs:
                found[bit] = dict(offset=emu.addrs[i] - rec, read_size=len(chunk), sample_record=rid)
        if all(b in found for b in BITS):
            break
    return found, s['deser']


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    pe = pefile.PE(de.EXE)
    base, img = pe.OPTIONAL_HEADER.ImageBase, pe.get_memory_mapped_image()
    xml = xml_loader_offsets(pe, img, base)
    dt, deser = dttb_offsets()
    fields = {}
    for bit, name in zip(BITS, NAMES):
        x = xml[name]
        d = dt.get(bit)
        ok = len(x) == 1 and d is not None and x[0]['store_offset'] == d['offset'] and d['read_size'] == 1
        fields['b%d' % bit] = dict(name=name, status='CONFIRMED' if ok else 'UNKNOWN',
                                   dttb_reader=dict(struct_offset=hex(d['offset']), read_size=d['read_size'],
                                                    sample_record=d['sample_record']) if d else None,
                                   xml_loader=[dict(r, store_offset=hex(r['store_offset'])) for r in x])
        print('b%d %-24s dttb %s xml %s %s' % (bit, name, hex(d['offset']) if d else None,
                                              [hex(r['store_offset']) for r in x], 'OK' if ok else 'MISMATCH'))
    out = dict(generated_by='tools/item_flag_names.py', exe=de.EXE, dttb_deserializer=hex(deser),
               method='same item record struct offset written by the DTTB reader (bN) and by the XML loader (attribute name)',
               fields=fields, all_confirmed=all(f['status'] == 'CONFIRMED' for f in fields.values()))
    json.dump(out, open(os.path.join('analysis', 'catalog', 'item-flag-name-evidence.json'), 'w', encoding='utf-8'),
              ensure_ascii=False, indent=1)
    print('all_confirmed', out['all_confirmed'])


if __name__ == '__main__':
    main()
