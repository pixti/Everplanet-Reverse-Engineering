"""Minimal localhost LOGIN server for EverPlanet — test harness only.

Goal: verify (from analysis, no original server) that T1 GameClient.exe reaches the WORLD
SELECT screen when talking to this server.  It implements ONLY the login phase:
    PcFirstMessage -> (PqSyncTick/PrSyncTick)* -> PqSyncDateTime/PrSyncDateTime
    -> PqLogin/PrLogin -> PqWorldList/PrWorldList -> PqWorldSelect/PrWorldSelect
The world-server address in PrWorldSelect points at localhost, but the world server is NOT
implemented yet — this run stops at "world list / world select" and logs the outcome.

Plaintext only (key 0): PcFirstMessage carries keyA == keyB, so the client keeps K = 0 and
never encrypts (analysis/reports/net-message-schema.md §2).  No original file is read or
written; the process only listens on a local TCP port.

usage:  python tools/local_server/login_server.py [--host 127.0.0.1] [--port 3392]
                 [--world-host 127.0.0.1] [--world-port 13393] [--account localtest]
"""
import argparse, os, socket, struct, sys, threading, time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import wire
import messages as M

HASHES = {wire.class_hash(n): n for n in (
    'PqSyncTick', 'PqSyncDateTime', 'PqLogin', 'PqWorldList', 'PqWorldSelect',
    'PqKeyAuthRequest', 'PqAuthLogin', 'PqChaList')}

LOGDIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'logs')

class Log:
    def __init__(self, path):
        self.f = open(path, 'w', encoding='utf-8')
        self.lock = threading.Lock()
        self.t0 = time.time()
    def __call__(self, *a):
        line = '%8.3f  %s' % (time.time() - self.t0, ' '.join(str(x) for x in a))
        try:
            with self.lock:
                self.f.write(line + '\n'); self.f.flush()
            print(line, flush=True)
        except (ValueError, OSError):
            pass                      # interpreter/stream shutdown — ignore

def recv_frame(sock, buf):
    """plaintext framing: u32 len + body. returns (body, buf_rest) or (None, buf)."""
    while len(buf) < 4:
        chunk = sock.recv(4096)
        if not chunk:
            return None, buf
        buf += chunk
    n = struct.unpack_from('<I', buf)[0]
    if n > 0x100000:
        raise ValueError('frame too big (%d) — client not in plaintext mode?' % n)
    while len(buf) < 4 + n:
        chunk = sock.recv(4096)
        if not chunk:
            return None, buf
        buf += chunk
    return buf[4:4 + n], buf[4 + n:]

def handle(conn, addr, args, log):
    log('CONNECT from', addr)
    conn.settimeout(120)
    state = dict(synced=0, logged_in=False, world_listed=False, reached_world_select=False)

    def send(name, body):
        conn.sendall(wire.frame(body))
        log('  S->C', name, '(%d B)' % len(body))

    send('PcFirstMessage', M.pc_first_message())
    buf = b''
    try:
        while True:
            body, buf = recv_frame(conn, buf)
            if body is None:
                log('CLIENT closed connection', ('(unparsed tail %d B: %s)' % (len(buf), buf[:64].hex(' ')))
                    if buf else ''); break
            if len(body) < 4:
                log('  C->S <short %d B>' % len(body), body.hex(' ')); continue
            h = struct.unpack_from('<I', body)[0]
            name = HASHES.get(h, 'unknown(%08x)' % h)
            r = wire.Reader(body[4:])
            log('  C->S', name, '(%d B)' % len(body))

            if name == 'PqSyncTick':
                send('PrSyncTick', M.pr_sync_tick(M.pq_sync_client_tick(body))); state['synced'] += 1
            elif name == 'PqSyncDateTime':
                send('PrSyncDateTime', M.pr_sync_date_time())
            elif name == 'PqLogin':
                send('PrLogin', M.pr_login(args.account, args.prlogin_f28)); state['logged_in'] = True
                log('  >> login accepted for test account')
            elif name == 'PqWorldList':
                send('PrWorldList', M.pr_world_list()); state['world_listed'] = True
                log('  >> world list sent (client should now show the world select screen)')
            elif name == 'PqWorldSelect':
                wid = r.u32()
                send('PrWorldSelect', M.pr_world_select(args.world_host, args.world_port, result=0))
                state['reached_world_select'] = True
                log('  >> PqWorldSelect(%d) received -> the client DID reach world select and '
                    'tried to enter; pointed at %s:%d (world server not implemented)'
                    % (wid, args.world_host, args.world_port))
            elif name == 'PqKeyAuthRequest':
                log('  !! client asked for security-key auth — unexpected in this flow')
            else:
                log('  ?? no handler for', name, '- ignoring', body[:64].hex(' '))
    except socket.timeout:
        log('TIMEOUT (no further client traffic)')
    except Exception as e:
        log('ERROR', type(e).__name__, e, ('| raw head: %s' % buf[:64].hex(' ')) if buf else '')
    finally:
        conn.close()
        verdict('PARTIAL', state, log)

def verdict(_tag, s, log):
    log('--- session summary ---')
    log('  time synced round-trips :', s['synced'])
    log('  PrLogin sent            :', s['logged_in'])
    log('  PrWorldList sent        :', s['world_listed'])
    log('  reached WORLD SELECT    :', s['reached_world_select'])
    if s['reached_world_select']:
        log('  RESULT: SUCCESS — client logged in and reached the world-select stage')
    elif s['world_listed']:
        log('  RESULT: LIKELY SUCCESS — world list delivered; confirm the world-select screen visually')
    elif s['logged_in']:
        log('  RESULT: PARTIAL — logged in but no world list request observed')
    else:
        log('  RESULT: FAIL — login not completed')

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--host', default='127.0.0.1')
    ap.add_argument('--port', type=int, default=3392)
    ap.add_argument('--world-host', default='127.0.0.1')
    ap.add_argument('--world-port', type=int, default=13393)
    ap.add_argument('--account', default='localtest')
    ap.add_argument('--prlogin-f28', type=int, default=None,
                    help='EXPERIMENT: override PrLogin object +0x28 u8 (T2 capture value 186); '
                         'default keeps the client default object (0)')
    args = ap.parse_args()
    os.makedirs(LOGDIR, exist_ok=True)
    log = Log(os.path.join(LOGDIR, time.strftime('login-%Y%m%d-%H%M%S.log')))
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind((args.host, args.port))
    srv.listen(4)
    log('LOGIN server listening on %s:%d (plaintext, key 0)' % (args.host, args.port))
    log('world-select will point clients at %s:%d' % (args.world_host, args.world_port))
    off = M.prlogin_f28_offset(args.account)
    orig = M.pr_login(args.account)[off]
    if args.prlogin_f28 is None:
        log('PrLogin +0x28 (wire offset %d): %d (client default object, unchanged)' % (off, orig))
    else:
        log('EXPERIMENT PrLogin +0x28 (wire offset %d): original %d -> sent %d '
            '(T2 capture value; hypothesis: PIN2 flag 0 -> PqChaSelect path). No other field changed.'
            % (off, orig, args.prlogin_f28))
    log('waiting for GameClient.exe ... (Ctrl+C to stop)')
    try:
        while True:
            conn, addr = srv.accept()
            threading.Thread(target=handle, args=(conn, addr, args, log), daemon=True).start()
    except KeyboardInterrupt:
        log('server stopped by user')
    finally:
        srv.close()

if __name__ == '__main__':
    main()
