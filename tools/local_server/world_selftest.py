"""Offline check of the messages world_server.py sends, per implemented stage (no game, no network).

For every message:
  - class hash of the bytes == hash of the expected class name
  - the ORIGINAL T1 client readObject (Unicorn, tools/dttb_emu.py) consumes it exactly
  - for fixture-based messages: byte-level diff against an independent serialization built from
    the documented field layout (analysis/reports/net-message-schema.md §4) — only when the layout
    is fully CONFIRMED; otherwise the fixture bytes stand alone.

usage:  python tools/local_server/world_selftest.py
"""
import os, struct, sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE); sys.path.insert(0, os.path.join(HERE, '..'))
import wire, messages as M
import dttb_emu as de
from world_server import Fixtures

def diff(a, b):
    if a == b:
        return 'identical (%d B)' % len(a)
    n = max(len(a), len(b))
    pos = [i for i in range(n) if (a[i:i + 1] != b[i:i + 1])]
    return 'DIFFERENT: len %d vs %d, differing offsets %s' % (len(a), len(b), pos[:16])

def main():
    fx = Fixtures()
    # (stage, class, bytes the server sends, source, independent serialization or None)
    cases = [
        ('W1', 'PcFirstMessage', M.pc_first_message(), 'gen', None),
        ('W1', 'PrSyncTick', M.pr_sync_tick(), 'gen', None),
        ('W1', 'PrSyncDateTime', fx.first('PrSyncDateTime'), 'fixture',
         wire.msg('PrSyncDateTime', wire.u32(1))),
        # W2: PrWorldMoveIn layout = +c u32 result (CONFIRMED, net-message-schema §3.2/§4)
        ('W2', 'PrWorldMoveIn', fx.first('PrWorldMoveIn'), 'fixture',
         wire.msg('PrWorldMoveIn', wire.u32(0))),
        # W3: PrAuthLogin = b12 (reader copies 12 raw bytes). No independent layout to compare
        # against (field meanings only partly known) -> fixture bytes stand alone.
        ('W3', 'PrAuthLogin', fx.first('PrAuthLogin'), 'fixture', None),
        # W4: PrChaList — captured 133 B verbatim (character element internals only LIKELY ->
        # no independent serialization; contains the T2 character name -> output is local only)
        ('W4', 'PrChaList', fx.first('PrChaList'), 'fixture', None),
    ]
    emu = de.DeserEmu(); ok = True
    for stage, name, body, src, ref in cases:
        h = struct.unpack_from('<I', body)[0]
        log, used = emu.run_object(body)
        cls = next((c for _, k, c in log if k == 'c' and c), None)
        vals = de._val([(k, c) for _, k, c in log])
        clean = h == wire.class_hash(name) and cls == name and used == len(body)
        ok = ok and clean
        print('%s %-15s %-7s len=%-3d hash=%08x class=%-15s consumed=%d/%d fields=%s  %s'
              % (stage, name, src, len(body), h, cls, used, len(body),
                 vals.get('v') if isinstance(vals, dict) else vals, 'OK' if clean else 'MISMATCH'))
        print('      hex      :', body.hex(' '))
        if ref is not None:
            print('      vs schema:', ref.hex(' '), '->', diff(body, ref))
    print('\nRESULT:', 'ALL OK' if ok else 'FAILURE')
    sys.exit(0 if ok else 1)

if __name__ == '__main__':
    main()
