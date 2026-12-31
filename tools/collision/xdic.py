"""XDIC container reader (.xs XDICSCENE001 / .smy XDICSUMMARY / .trn XDICTERN0001) - read only.
  [4 'XDIC'][8 subtype][u32 n][n x 12 B table, epcrypt.decrypt(key 0xf491a012): u32 id, u32 fourcc, u32 size][chunks]
  chunk = [u8 'R' raw | 'Z' QuickLZ | other: raw incl. first byte] + data   (client 0xaf74d0 table, 0xaf7840 BML0 'R' check)
  BML0 chunks = binary XML (epcrypt.parse_bxml).  Analysis: analysis/reports/collision-analysis.md
"""
import os, struct, sys
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
import epcrypt

XDIC_KEY = 0xf491a012


def chunks(data):
    if data[:4] != b'XDIC':
        raise ValueError('not XDIC')
    sub = data[4:12]
    n = struct.unpack_from('<I', data, 12)[0]
    t = epcrypt.decrypt(data[16:16 + n * 12], XDIC_KEY)
    p, out = 16 + n * 12, []
    for i in range(n):
        cid, typ, sz = struct.unpack_from('<III', t, i * 12)
        raw = data[p:p + sz]; p += sz
        mark = raw[:1]
        body = raw[1:] if mark == b'R' else epcrypt.qlz_decompress(raw[1:]) if mark == b'Z' else raw
        out.append(dict(id=cid, type=struct.pack('>I', typ).decode('latin1'), mark=mark, data=body))
    return sub, out


def xml_chunks(path):
    sub, cs = chunks(open(path, 'rb').read())
    res = []
    for c in cs:
        if c['type'] == 'BML0':
            try:
                res.append((c['id'], epcrypt.parse_bxml(c['data']).to_xml()))
            except Exception as e:
                res.append((c['id'], 'BML parse error %s' % e))
    return sub, cs, res


if __name__ == '__main__':
    for f in sys.argv[1:]:
        sub, cs, xs = xml_chunks(f)
        print('==', f, sub, [(c['id'], c['type'], len(c['data'])) for c in cs])
        for cid, x in xs:
            print('-- chunk', cid); print(x)


def decode_mesh(data):
    """MESH chunk (after QuickLZ) -> (vertices [(x, y, z)], triangles [(i, j, k)]) - positions + indices only.
    Layout seen in the data (LIKELY, checked by bounding boxes): [u8 0x31][u8 ?][u8 0x31][u32 nVert][u8 0x31][u8 ?]
    [u16 ?] then nVert x f32 xyz from offset 11 ... last section [u8 0x31][u16 nIndex][nIndex x u16][<= 8 B tail]."""
    nv = struct.unpack_from('<I', data, 3)[0]
    verts = [struct.unpack_from('<3f', data, 11 + 12 * i) for i in range(nv)]
    tris = []
    for i in range(len(data) - 3, 11 + 12 * nv - 1, -1):
        if data[i] == 0x31:
            n = struct.unpack_from('<H', data, i + 1)[0]
            if n and n % 3 == 0 and 0 <= len(data) - (i + 3 + 2 * n) <= 8:
                idx = struct.unpack_from('<%dH' % n, data, i + 3)
                if max(idx) < nv:
                    tris = [tuple(idx[k:k + 3]) for k in range(0, n, 3)]
                    break
    return verts, tris
