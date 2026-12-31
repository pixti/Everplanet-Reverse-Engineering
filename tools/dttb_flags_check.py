"""Check the community report "DTTBs whose index-entry flags are 0 are only compressed (no body encryption,
no checksum)" against the real archives.  Read-only: the .chi files are opened, nothing is written into Data/.

For every .chi of K (Data/), T1 (EverPlanet_Free_Server/Data) and T2 (EverPlanet_Free_Server_2/Data):
  * directory entry: type fourcc, kind; index entry: flags, storedSize, rawSize, checksum field
  * the kind x entry-flags matrix for all file types (is flags=0 DTTB-specific?)
For every DTTB ('bttd'):
  * raw payload (bytes exactly as stored at sector*256, no xor / no QuickLZ / no checksum applied)
  * DTTB header magic + u32 rawSize, QuickLZ header byte (bit0 compressed, bit1 9-byte header)
  * QuickLZ decompression -> length == rawSize, record walk (u32 count + u32 len records) ends exactly at the end
  * raw payload == chi.py read_file() result, and == the file previously extracted to extracted/<src> (sha256)

Output: analysis/catalog/dttb-flags-check.json
usage:  python tools/dttb_flags_check.py
"""
import sys, os, struct, json, hashlib, collections
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import chi
from epcrypt import qlz_decompress

SOURCES = [('K', 'Data', 'extracted/official'), ('T1', 'EverPlanet_Free_Server/Data', 'extracted/T1'),
           ('T2', 'EverPlanet_Free_Server_2/Data', 'extracted/T2')]


def walk_records(buf):
    count = struct.unpack_from('<I', buf, 0)[0]
    pos = 4
    for _ in range(count):
        if pos + 4 > len(buf):
            return count, False
        pos += 4 + struct.unpack_from('<I', buf, pos)[0]
    return count, pos == len(buf)


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    out = dict(generated_by='tools/dttb_flags_check.py', sources={})
    for label, data_dir, ext_dir in SOURCES:
        _, idx = chi.load_index(data_dir)
        matrix = collections.Counter()
        dttbs = []
        for fn, info in sorted(idx.items()):
            p = os.path.join(data_dir, fn)
            if not os.path.exists(p):
                continue
            c = chi.Chi(p, info['key'])
            for fe in c.files:
                e = c.entries.get(fe['id'])
                matrix[(fe['type'], fe['kind'], e['flags'] if e else None)] += 1
                if fe['type'] != 'bttd':
                    continue
                c.f.seek(e['sector'] * 256)
                raw = c.f.read(e['stored'])
                via_tool = c.read_file(fe)
                r = dict(archive=fn, archive_path=info['path'], internal=fe['path'], dir_kind=fe['kind'],
                         entry_flags=e['flags'], stored=e['stored'], size=e['size'], dir_size=fe['size'],
                         entry_checksum_field=e['sum'], magic=raw[:4].decode('latin1'),
                         dttb_raw_size=struct.unpack_from('<I', raw, 4)[0], qlz_header_byte=raw[8],
                         raw_equals_chi_py=raw == via_tool, raw_sha256=hashlib.sha256(raw).hexdigest())
                try:
                    dec = qlz_decompress(raw[8:])
                    cnt, exact = walk_records(dec)
                    r.update(decompress_ok=True, decompressed_len=len(dec),
                             len_matches_header=len(dec) == r['dttb_raw_size'], record_count=cnt, record_walk_exact=exact)
                except Exception as ex:
                    r.update(decompress_ok=False, error=str(ex))
                ext = os.path.join(ext_dir, info['path'] or fn[:-4], *fe['path'].split('/')) + '.dttb'
                if os.path.exists(ext):
                    r['extracted_file'] = ext.replace('\\', '/')
                    r['extracted_sha256_equal'] = hashlib.sha256(open(ext, 'rb').read()).hexdigest() == r['raw_sha256']
                dttbs.append(r)
        s = dict(
            dttb_count=len(dttbs),
            dttb_entry_flags=dict(collections.Counter(str(d['entry_flags']) for d in dttbs)),
            dttb_dir_kind=dict(collections.Counter(str(d['dir_kind']) for d in dttbs)),
            dttb_stored_eq_size=sum(d['stored'] == d['size'] for d in dttbs),
            dttb_checksum_field_zero=sum(d['entry_checksum_field'] == 0 for d in dttbs),
            dttb_magic_ok=sum(d['magic'] == 'DTTB' for d in dttbs),
            dttb_qlz_header_bytes=dict(collections.Counter(hex(d['qlz_header_byte']) for d in dttbs)),
            dttb_decompress_ok=sum(bool(d.get('decompress_ok')) for d in dttbs),
            dttb_len_matches_header=sum(bool(d.get('len_matches_header')) for d in dttbs),
            dttb_record_walk_exact=sum(bool(d.get('record_walk_exact')) for d in dttbs),
            dttb_raw_equals_chi_py=sum(d['raw_equals_chi_py'] for d in dttbs),
            dttb_extracted_compared=sum('extracted_sha256_equal' in d for d in dttbs),
            dttb_extracted_equal=sum(bool(d.get('extracted_sha256_equal')) for d in dttbs),
            kind_flags_matrix=sorted(([t, k, f, n] for (t, k, f), n in matrix.items()), key=lambda x: (str(x[1]), str(x[2]), -x[3])),
            kind_to_flags=sorted(([k, f, n] for (k, f), n in collections.Counter(
                {(k, f): 0 for (_, k, f) in matrix}).items()), key=str),
            dttbs=dttbs)
        kf = collections.Counter()
        for (t, k, f), n in matrix.items():
            kf[(k, f)] += n
        s['kind_to_flags'] = sorted([k, f, n] for (k, f), n in kf.items())
        s['flags0_types'] = sorted({t for (t, k, f) in matrix if f == 0})
        out['sources'][label] = s
        print(label, {k: v for k, v in s.items() if k not in ('dttbs', 'kind_flags_matrix')})
    json.dump(out, open(os.path.join('analysis', 'catalog', 'dttb-flags-check.json'), 'w', encoding='utf-8'),
              ensure_ascii=False, indent=1)


if __name__ == '__main__':
    main()
