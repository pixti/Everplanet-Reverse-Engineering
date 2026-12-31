"""Offline self-test: every message the login server sends must decode cleanly with the
ORIGINAL T1 client readObject (Unicorn, tools/dttb_emu.py) — same code the real client runs.
No game, launcher, or network involved.

    python tools/local_server/selftest.py
"""
import os, sys, struct

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, '..'))           # tools/ for dttb_emu
import wire, messages as M
import dttb_emu as de

CASES = [
    ('PcFirstMessage', M.pc_first_message()),
    ('PrSyncTick', M.pr_sync_tick()),
    ('PrSyncDateTime', M.pr_sync_date_time()),
    ('PrLogin', M.pr_login('localtest')),
    ('PrWorldList', M.pr_world_list()),
    ('PrWorldSelect', M.pr_world_select('127.0.0.1', 13393)),
]

def main():
    e = de.DeserEmu()
    ok = True
    for name, body in CASES:
        h = struct.unpack_from('<I', body)[0]
        want = wire.class_hash(name)
        try:
            log, used = e.run_object(body)
            cls = next((c for _, k, c in log if k == 'c' and c), None)
            clean = (used == len(body)) and (cls == name) and (h == want)
            print('%-16s len=%-4d hash=%08x class=%-16s consumed=%d/%d  %s'
                  % (name, len(body), h, cls, used, len(body), 'OK' if clean else 'MISMATCH'))
            ok = ok and clean
        except Exception as ex:
            print('%-16s DECODE ERROR: %s' % (name, ex)); ok = False
    print('\nRESULT:', 'ALL OK - server messages parse with the original client reader' if ok
          else 'FAILURE - fix the messages above before running against the client')
    sys.exit(0 if ok else 1)

if __name__ == '__main__':
    main()
