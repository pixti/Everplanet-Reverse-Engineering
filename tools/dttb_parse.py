"""Parse EverPlanet DTTB game-data tables by replicating the loader loop
(NpcTable_LoadDttb 0x8c45f0 and siblings). Read-only; nothing from the game is executed.

Container / record framing (reversed from the loader + deserializers, unpacked Thai
GameClient.exe; validated: every table below consumes to exactly end-of-buffer with the
declared record count and monotonic sensible IDs):

  file:   "DTTB" u32 rawSize, then a QuickLZ block -> decompressed stream:
          u32 recordCount
          recordCount x record
  record: u32 recordLen                 ; byte length of the rest of the record (read by loader)
          u8[K] presenceMask            ; K from the deserializer (1..9)
          u32 id                        ; UNCONDITIONAL primary key
          <present fields...>           ; per set mask bit: wstr | intN | nested/vector

  recordLen lets us walk records and read every id WITHOUT modelling all field kinds.
  Field names are NOT in the binary (positional bitmask); leading field kinds come from
  tools/dttb_scan.py, full per-field semantics need the matching named .bml table.

  usage:
    python tools/dttb_parse.py                # summary of every table
    python tools/dttb_parse.py NpcTable ids   # print all ids of a table
    python tools/dttb_parse.py --csv analysis/reports/dttb-ids/   # id lists per table
"""
import sys, struct, os
sys.path.insert(0, 'tools')
from epcrypt import qlz_decompress
import dttb_scan as ds

DIR = 'extracted/official/GameDb/@kr'

def load(name):
    d = open(os.path.join(DIR, name + '.dttb'), 'rb').read()
    assert d[:4] == b'DTTB', name
    return qlz_decompress(d[8:])

def records(name):
    """yield (id, K, body_bytes) for each record; body excludes the recordLen prefix."""
    buf = load(name)
    K = ds.schema(name)['K'] or 2
    count = struct.unpack_from('<I', buf, 0)[0]
    pos = 4
    for _ in range(count):
        rlen = struct.unpack_from('<I', buf, pos)[0]; pos += 4
        body = buf[pos:pos + rlen]
        rid = struct.unpack_from('<I', body, K)[0] if len(body) >= K + 4 else None
        yield rid, K, body
        pos += rlen
    if pos != len(buf):
        raise ValueError('%s: consumed %d of %d' % (name, pos, len(buf)))

def summary(name):
    buf = load(name)
    s = ds.schema(name)
    count = struct.unpack_from('<I', buf, 0)[0]
    ids = []
    ok = True; consumed = None
    try:
        for rid, K, body in records(name):
            ids.append(rid)
    except ValueError as e:
        ok = False; consumed = str(e)
    return dict(name=name, count=count, got=len(ids), first=ids[:5], last=ids[-3:],
                K=s['K'], stride=s['stride'] and hex(s['stride']),
                deser=s['deser'] and hex(s['deser']), clean=ok and len(ids) == count,
                note=consumed)

if __name__ == '__main__':
    args = sys.argv[1:]
    if args and args[0] == '--csv':
        outdir = args[1]; os.makedirs(outdir, exist_ok=True)
        for name in ds.TABLES:
            if not os.path.exists(os.path.join(DIR, name + '.dttb')):
                continue
            with open(os.path.join(outdir, name + '.ids.txt'), 'w') as f:
                for rid, K, body in records(name):
                    f.write('%d\n' % rid)
            print('wrote', name)
    elif len(args) >= 2 and args[1] == 'ids':
        for rid, K, body in records(args[0]):
            print(rid)
    else:
        names = args or list(ds.TABLES)
        for n in names:
            if not os.path.exists(os.path.join(DIR, n + '.dttb')):
                continue
            r = summary(n)
            print("%-20s %-6s count=%-6d K=%-2s stride=%-6s deser=%s  ids %s..%s" % (
                n, 'CLEAN' if r['clean'] else 'PARTIAL', r['count'], r['K'], r['stride'],
                r['deser'], r['first'][:3], r['last']))
