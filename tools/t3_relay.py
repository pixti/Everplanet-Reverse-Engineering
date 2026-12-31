"""T3 capture relay: record the traffic between the T3 client (EverPlanet_Free_Server_3, Korean 1842 build with a
login / anti-hack patch) and the community T3 server, in the same events.jsonl form as tools/nettrace.py.

Why a relay: T3 = a remote server (address: --server or EP_T3_SERVER, login 3411). The client binary is a patched K build, so the
frida hooks of nettrace (T1 addresses) do not apply. The relay sits on 127.0.0.1 and forwards every TCP stream:
  client -> 127.0.0.1:<port> -> relay -> <server>:<port>
  * frames are parsed with netcrypto.Channel (plaintext or the original cipher after PcFirstMessage, key = f5 ^ f6)
  * server addresses inside PrWorldSelect (+4 after the i32 result) / PdChaMoveServer (+0) are rewritten to
    127.0.0.1 and a listener for that port is opened, so the client keeps talking through the relay
  * nothing else is changed; the NMCO messenger login (nmconew.ini, port 47611) goes directly to the server.

usage:
  python tools/t3_relay.py run [--server <T3 IP>] [--login-port 3411]   (then start the client, see 'client')
  python tools/t3_relay.py client [--server ...]   writes nmconew.ini (server) and starts the T3 client at 127.0.0.1
  python tools/t3_relay.py mark "포션 사용"          bookmark into the current session
  python tools/nettrace.py decode --session analysis/net/T3-<time> --pe EverPlanet_Free_Server/GameClient.exe
Output: analysis/net/T3-<time>/events.jsonl (+ marks.txt), analysis/net/CURRENT_T3
"""
import argparse, json, os, socket, struct, subprocess, sys, threading, time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, 'tools'))
import netcrypto as NC

T3_DIR = os.path.join(ROOT, 'EverPlanet_Free_Server_3')
T3_EXE = 'EverPlanet_KR_v1842_L_CONNECT_SEND.exe'
CUR = os.path.join(ROOT, 'analysis', 'net', 'CURRENT_T3')


def class_names():
    cat = json.load(open(os.path.join(ROOT, 'analysis', 'net', 'proto-catalog.json')))
    return {int(e['hash'], 16): e['name'] for e in cat}


def h(name):
    v = 0
    for ch in name.encode():
        v = (v * 0x1003f + ch) & 0xffffffff
    v &= 0x7fffffff
    return v or 1


class Session:
    def __init__(self, server):
        self.server = server
        self.dir = os.path.join(ROOT, 'analysis', 'net', time.strftime('T3-%Y%m%d-%H%M%S'))
        os.makedirs(self.dir, exist_ok=True)
        open(CUR, 'w').write(self.dir)
        self.f = open(os.path.join(self.dir, 'events.jsonl'), 'w', encoding='utf-8')
        self.lock = threading.Lock()
        self.t0 = time.time()
        self.names = class_names()
        self.listeners = {}
        self.conn_no = 0
        self.write(dict(ev='session', set='T3', server=server,
                        note='relay capture (tools/t3_relay.py); client = T3 patched K 1842 build; decode with the T1 exe readers'))
        threading.Thread(target=self.mark_watch, daemon=True).start()

    def write(self, rec):
        rec['wall'] = round(time.time() - self.t0, 3)
        with self.lock:
            self.f.write(json.dumps(rec, ensure_ascii=False) + '\n'); self.f.flush()

    def mark_watch(self):
        p = os.path.join(self.dir, 'marks.txt')
        seen = 0
        while True:
            time.sleep(0.5)
            if os.path.exists(p):
                lines = open(p, encoding='utf-8').read().splitlines()
                for ln in lines[seen:]:
                    self.write(dict(ev='mark', text=ln)); print('[mark]', ln)
                seen = len(lines)

    def listen(self, port):
        if port in self.listeners:
            return
        srv = socket.socket()
        if hasattr(socket, 'SO_EXCLUSIVEADDRUSE'):
            srv.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        srv.bind(('127.0.0.1', port)); srv.listen(8)
        self.listeners[port] = srv
        self.write(dict(ev='listen', port=port)); print('[*] relay 127.0.0.1:%d -> %s:%d' % (port, self.server, port))

        def loop():
            while True:
                c, _ = srv.accept()
                threading.Thread(target=self.pipe, args=(c, port), daemon=True).start()
        threading.Thread(target=loop, daemon=True).start()

    def pipe(self, cli, port):
        with self.lock:
            self.conn_no += 1
            no = self.conn_no
        try:
            srv = socket.create_connection((self.server, port), timeout=15)
            srv.settimeout(None)
        except OSError as e:
            self.write(dict(ev='connect-error', conn=no, port=port, msg=str(e))); cli.close(); return
        self.write(dict(ev='conn', conn=no, port=port))
        st = dict(c2s=NC.Channel(0), s2c=NC.Channel(0), s2c_out=NC.Channel(0))
        threading.Thread(target=self.flow, args=(no, cli, srv, 'C2S', st), daemon=True).start()
        self.flow(no, srv, cli, 'S2C', st)

    def flow(self, no, src, dst, direction, st):
        buf = b''
        ch = st['c2s'] if direction == 'C2S' else st['s2c']
        try:
            while True:
                data = src.recv(65536)
                if not data:
                    break
                buf += data
                out = b''
                while True:
                    k_before = ch.key
                    try:
                        body, used = ch.unframe(buf)
                    except ValueError as e:
                        self.write(dict(ev='frame-error', conn=no, dir=direction, msg=str(e)))
                        out += buf; buf = b''; break
                    if body is None:
                        break
                    raw, buf = buf[:used], buf[used:]
                    cls = self.names.get(struct.unpack_from('<I', body)[0], '?') if len(body) >= 4 else '?'
                    new = self.rewrite(cls, body) if direction == 'S2C' else None
                    self.write(dict(ev='pkt', conn=no, dir=direction, cls=cls, len=len(body), hex=body.hex(),
                                    t=int((time.time() - self.t0) * 1000), **({'rewritten': True} if new else {})))
                    if direction == 'S2C':
                        if cls == 'PcFirstMessage':
                            k = self.first_key(body)
                            if k:
                                st['c2s'].key = st['s2c'].key = st['s2c_out'].key = k
                                self.write(dict(ev='key', conn=no, key='0x%08x' % k))
                            out += raw
                            continue
                        enc = st['s2c_out']
                        if new is not None:
                            out += enc.frame(new)
                        else:
                            out += raw
                            enc.key = ch.key            # same evolution as the server's channel
                    else:
                        out += raw
                if out:
                    dst.sendall(out)
        except OSError:
            pass
        finally:
            self.write(dict(ev='closed', conn=no, dir=direction))
            for s in (src, dst):
                try:
                    s.close()
                except OSError:
                    pass

    @staticmethod
    def first_key(body):
        try:
            p = 4 + 4 + 2 + 1 + 2
            n = struct.unpack_from('<I', body, p)[0]; p += 4 + 2 * n
            f5, f6 = struct.unpack_from('<II', body, p)
            return NC.first_message_key(f5, f6)
        except struct.error:
            return 0

    def rewrite(self, cls, body):
        off = {'PrWorldSelect': 8, 'PdChaMoveServer': 4}.get(cls)
        if off is None or len(body) < off + 8:
            return None
        ip = '.'.join(str(b) for b in body[off:off + 4])
        port = struct.unpack_from('<H', body, off + 4)[0]
        if ip == '127.0.0.1':
            return None
        if ip != self.server:
            self.write(dict(ev='note', msg='%s address %s:%d differs from the relay server %s - relayed to it anyway' % (cls, ip, port, self.server)))
        self.listen(port)
        b = bytearray(body)
        b[off:off + 4] = bytes([127, 0, 0, 1])
        self.write(dict(ev='rewrite', cls=cls, original='%s:%d' % (ip, port)))
        return bytes(b)


def cmd_run(a):
    s = Session(a.server)
    s.listen(a.login_port)
    print('[*] session', s.dir)
    print('[*] start the client:  python tools/t3_relay.py client --server %s' % a.server)
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        print('stopped')


def cmd_client(a):
    ini = os.path.join(T3_DIR, 'nmconew.ini')
    with open(ini, 'w', encoding='ascii', newline='\r\n') as f:       # same content run-public-client.bat writes
        f.write('[Settings]\nServerIp=%s\nServerPort=47611\n' % a.server)
    subprocess.Popen([os.path.join(T3_DIR, T3_EXE), '-login', '-loginserveraddr:127.0.0.1:%d' % a.login_port], cwd=T3_DIR)
    print('[*] client started (login via the relay 127.0.0.1:%d, NMCO direct %s:47611)' % (a.login_port, a.server))


def cmd_mark(a):
    d = open(CUR).read().strip()
    with open(os.path.join(d, 'marks.txt'), 'a', encoding='utf-8') as f:
        f.write(time.strftime('%H:%M:%S ') + a.text + '\n')


def main():
    ap = argparse.ArgumentParser()
    sp = ap.add_subparsers(dest='cmd', required=True)
    for n in ('run', 'client'):
        p = sp.add_parser(n)
        p.add_argument('--server', default=os.environ.get('EP_T3_SERVER'), required='EP_T3_SERVER' not in os.environ)
        p.add_argument('--login-port', type=int, default=3411)
    p = sp.add_parser('mark'); p.add_argument('text')
    a = ap.parse_args()
    dict(run=cmd_run, client=cmd_client, mark=cmd_mark)[a.cmd](a)


if __name__ == '__main__':
    main()
