"""Loopback integration test WITHOUT the game: start the login server on a spare port and
drive it with a Python client that replays the exact C2S message sequence T1 sent
(PqSyncTick*, PqSyncDateTime, PqLogin, PqWorldList, PqWorldSelect), verifying each S2C reply
parses with the original client reader.  Confirms the server's framing + sequencing before
the real GameClient.exe is ever used.

    python tools/local_server/loopback_test.py
"""
import os, socket, struct, sys, threading, time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE); sys.path.insert(0, os.path.join(HERE, '..'))
import wire, messages as M
import dttb_emu as de
from login_server import recv_frame

PORT = 33920

def server_thread():
    import login_server
    sys.argv = ['login_server.py', '--port', str(PORT)]
    login_server.main()

def expect(sock, buf, emu, want):
    body, buf = recv_frame(sock, buf)
    assert body is not None, 'server closed before ' + want
    log, used = emu.run_object(body)
    cls = next((c for _, k, c in log if k == 'c' and c), None)
    ok = used == len(body) and cls == want
    print('  S->C %-16s len=%-4d %s' % (cls, len(body), 'OK' if ok else 'BAD(want %s)' % want))
    assert ok
    return buf

def main():
    t = threading.Thread(target=server_thread, daemon=True); t.start()
    time.sleep(0.8)
    emu = de.DeserEmu()
    s = socket.socket(); s.connect(('127.0.0.1', PORT)); s.settimeout(10)
    buf = b''
    buf = expect(s, buf, emu, 'PcFirstMessage')
    for _ in range(3):
        s.sendall(wire.frame(wire.msg('PqSyncTick', wire.u32(1234)))); print('  C->S PqSyncTick')
        buf = expect(s, buf, emu, 'PrSyncTick')
    s.sendall(wire.frame(wire.msg('PqSyncDateTime'))); print('  C->S PqSyncDateTime')
    buf = expect(s, buf, emu, 'PrSyncDateTime')
    s.sendall(wire.frame(wire.msg('PqLogin', wire.u32(2), wire.wstr(''), wire.wstr('localtest'),
                                  wire.u64(0), wire.u32(0), wire.u32(0)))); print('  C->S PqLogin')
    buf = expect(s, buf, emu, 'PrLogin')
    s.sendall(wire.frame(wire.msg('PqWorldList'))); print('  C->S PqWorldList')
    buf = expect(s, buf, emu, 'PrWorldList')
    s.sendall(wire.frame(wire.msg('PqWorldSelect', wire.u32(1)))); print('  C->S PqWorldSelect')
    buf = expect(s, buf, emu, 'PrWorldSelect')
    s.close()
    print('\nRESULT: OK - full login sequence round-tripped through the server on loopback')

if __name__ == '__main__':
    main()
