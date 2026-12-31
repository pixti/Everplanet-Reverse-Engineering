"""Offline replay test for the PLANNED world-server state machine (analysis/reports/world-server-plan.md).
No game, no real server: a prototype state machine (test-only, NOT world_server.py) listens on an
ephemeral 127.0.0.1 port and a Python client replays the C2S requests captured from the real T2
world server (fixtures/T2-world.json), in capture order.

What the prototype sends (per plan §5):
  generated   PcFirstMessage (keyA==keyB -> plaintext; the captured one has keyA!=keyB and would
              switch the connection to encryption), PrSyncTick (current epoch ms)
  echo        PrAuthLogin = the 12 bytes the client sent in PqAuthLogin
  fixture     every other S2C packet: ORIGINAL captured bytes, unmodified

Stages: W1 handshake, W2 PrWorldMoveIn, W3 PrAuthLogin, W4 PrChaList, W5 PrChaSelect (+ side batch,
PrEsaleSearch, PdChaMoveZone), W6-minimal (after PuChaMoveZoneAck: PdStatArchive + PdEnterEield,
plus fixture answers to the client's Pq requests).

Scope of the verdict: checks that the SERVER logic answers the captured T2 CLIENT's requests
consistently and in the planned order.  It does NOT show how the T1 client behaves.

usage:  python tools/local_server/world_replay_test.py
"""
import collections, json, os, socket, struct, sys, threading, time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import wire, messages as M

FIX = os.path.join(HERE, 'fixtures', 'T2-world.json')
LOGDIR = os.path.join(HERE, 'logs')
NAME = {}                                      # hash -> class name (filled from the fixture)

SIDE_BATCH = ['PdVehicleAcquired', 'PdWorldBuffList', 'PrCsGetBalance', 'PrCsGetInventory',
              'PdCsUnreadGift']                # capture t=120237, after PrChaSelect
ANSWER = {'PqSyncDateTime': ['PrSyncDateTime'], 'PqWorldMoveIn': ['PrWorldMoveIn'],
          'PqChaList': ['PrChaList'], 'PqAchvInit': ['PrAchvInit', 'PrAchvInit'],
          'PqEsaleQueryMySales': ['PrEsaleQueryMySales'], 'PqCsGetInventory': ['PrCsGetInventory'],
          'PqCsGetBalance': ['PrCsGetBalance']}
SILENT = {'PuNpcMapPosNotify', 'PuChaPosNotify', 'PuLeaveLog_Login', 'PuLeaveLog_Position'}

def recv_frame(sock, buf):
    while len(buf) < 4:
        c = sock.recv(65536)
        if not c: return None, buf
        buf += c
    n = struct.unpack_from('<I', buf)[0]
    while len(buf) < 4 + n:
        c = sock.recv(65536)
        if not c: return None, buf
        buf += c
    return buf[4:4 + n], buf[4 + n:]

def cls_of(body):
    return NAME.get(struct.unpack_from('<I', body)[0], 'unknown')

class Proto:
    """prototype world state machine — fixture bytes are only ever sent verbatim."""
    def __init__(self, fx, log):
        self.q = collections.defaultdict(collections.deque)
        for p in fx['packets']:
            if p['dir'] == 'S2C':
                self.q[p['cls']].append(bytes.fromhex(p['hex']))
        s2c = [p for p in fx['packets'] if p['dir'] == 'S2C']
        ack_t = next(p['t'] for p in fx['packets'] if p['cls'] == 'PuChaMoveZoneAck')
        self.stat_after_ack = next(bytes.fromhex(p['hex']) for p in s2c
                                   if p['cls'] == 'PdStatArchive' and p['t'] > ack_t)
        self.enter = next(bytes.fromhex(p['hex']) for p in s2c if p['cls'] == 'PdEnterEield')
        self.zone_key = bytes.fromhex(next(p['hex'] for p in s2c if p['cls'] == 'PdChaMoveZone'))[4:20]
        self.log, self.stage = log, 'W1'

    def take(self, name):
        if not self.q[name]:
            raise RuntimeError('fixture exhausted: ' + name)
        return self.q[name].popleft()

    def handle(self, body):
        """return list of (label, body) to send."""
        c = cls_of(body); out = []
        if c == 'PqSyncTick':
            out.append(('gen', M.pr_sync_tick()))
        elif c in ANSWER:
            out += [('fix', self.take(n)) for n in ANSWER[c]]
            self.stage = {'PqWorldMoveIn': 'W2', 'PqChaList': 'W4'}.get(c, self.stage)
        elif c == 'PqAuthLogin':
            out.append(('echo', wire.u32(wire.class_hash('PrAuthLogin')) + body[4:])); self.stage = 'W3'
        elif c == 'PqChaSelect':
            out.append(('fix', self.take('PrChaSelect')))
            out += [('fix', self.take(n)) for n in SIDE_BATCH]; self.stage = 'W5'
        elif c == 'PqEsaleSearch':
            out += [('fix', self.take('PrEsaleSearch')), ('fix', self.take('PdChaMoveZone'))]
        elif c == 'PuChaMoveZoneAck':
            same = body[4:20] == self.zone_key
            self.log('    zoneKey echo matches PdChaMoveZone: %s' % same)
            out += [('fix', self.stat_after_ack), ('fix', self.enter)]; self.stage = 'W6'
        elif c in SILENT:
            pass
        else:
            self.log('    !! no handler for %s' % c)
        return out

def main():
    fx = json.load(open(FIX, encoding='utf-8'))
    for p in fx['packets']:
        NAME[wire.class_hash(p['cls'])] = p['cls']
    NAME[wire.class_hash('PcFirstMessage')] = 'PcFirstMessage'
    os.makedirs(LOGDIR, exist_ok=True)
    lf = open(os.path.join(LOGDIR, time.strftime('world-replay-%Y%m%d-%H%M%S.log')), 'w', encoding='utf-8')
    lock = threading.Lock()
    def log(s):
        with lock:
            lf.write(s + '\n'); lf.flush(); print(s, flush=True)

    # C2S to replay: everything the captured client sent up to PuLeaveLog_Login (end of W6 entry)
    c2s = []
    for p in fx['packets']:
        if p['dir'] == 'C2S':
            c2s.append(p)
            if p['cls'] == 'PuLeaveLog_Login': break
    cap_auth_req = next(bytes.fromhex(p['hex']) for p in fx['packets'] if p['cls'] == 'PqAuthLogin')
    cap_auth_rsp = next(bytes.fromhex(p['hex']) for p in fx['packets'] if p['cls'] == 'PrAuthLogin')

    srv = socket.socket(); srv.bind(('127.0.0.1', 0)); srv.listen(1)
    port = srv.getsockname()[1]
    proto = Proto(fx, log)
    sent_by_server = []

    def server():
        conn, _ = srv.accept(); buf = b''
        body = M.pc_first_message(); conn.sendall(wire.frame(body)); sent_by_server.append(('gen', body))
        while True:
            try:
                body, buf = recv_frame(conn, buf)
            except OSError:
                break
            if body is None: break
            for label, b in proto.handle(body):
                conn.sendall(wire.frame(b)); sent_by_server.append((label, b))
        conn.close()

    th = threading.Thread(target=server, daemon=True); th.start()
    cli = socket.create_connection(('127.0.0.1', port)); cli.settimeout(0.3)
    buf = b''; got = []

    def drain():
        nonlocal buf
        while True:
            try:
                body, buf = recv_frame(cli, buf)
            except socket.timeout:
                return
            if body is None: return
            got.append(body); log('  S->C %-22s %5d B' % (cls_of(body), len(body)))

    log('replay: %d captured C2S requests against the prototype (port %d)' % (len(c2s), port))
    drain()
    for p in c2s:
        b = bytes.fromhex(p['hex'])
        log('C->S %-22s %5d B   [stage %s]' % (p['cls'], len(b), proto.stage))
        cli.sendall(wire.frame(b)); drain()
    cli.close(); th.join(2)

    # ---- checks ----
    ok = True
    def check(name, cond, detail=''):
        nonlocal ok; ok = ok and cond
        log('  [%s] %s %s' % ('OK' if cond else 'FAIL', name, detail))
    log('\n--- checks ---')
    got_cls = [cls_of(b) for b in got]
    check('every server message reached the client', len(got) == len(sent_by_server),
          '%d/%d' % (len(got), len(sent_by_server)))
    check('PrAuthLogin echo == captured PrAuthLogin bytes',
          wire.u32(wire.class_hash('PrAuthLogin')) + cap_auth_req[4:] == cap_auth_rsp)
    fixture_bytes = {bytes.fromhex(p['hex']) for p in fx['packets'] if p['dir'] == 'S2C'}
    verbatim = [b for (l, b) in sent_by_server if l == 'fix']
    check('fixture packets sent verbatim (byte-identical to capture)',
          all(b in fixture_bytes for b in verbatim), '%d packets' % len(verbatim))
    # order of the stage-defining responses vs the capture
    key = ['PcFirstMessage', 'PrSyncDateTime', 'PrWorldMoveIn', 'PrAuthLogin', 'PrChaList',
           'PrChaSelect', 'PrEsaleSearch', 'PdChaMoveZone', 'PdStatArchive', 'PdEnterEield']
    cap_order = []
    for p in fx['packets']:
        if p['dir'] == 'S2C' and p['cls'] in key and p['cls'] not in cap_order: cap_order.append(p['cls'])
    our_order = []
    for c in got_cls:
        if c in key and c not in our_order: our_order.append(c)
    check('stage order == capture order', our_order == cap_order, str(our_order))
    check('PrSyncTick answered x8', got_cls.count('PrSyncTick') == 8, str(got_cls.count('PrSyncTick')))
    check('final stage W6 reached', proto.stage == 'W6', proto.stage)
    omitted = collections.Counter(p['cls'] for p in fx['packets'] if p['dir'] == 'S2C'
                                  and p['t'] <= 121112) - collections.Counter(got_cls)
    log('  [INFO] capture S2C (t<=121112) not sent by the minimal design: %s' % dict(omitted))
    log('\nRESULT: %s' % ('ALL CHECKS OK' if ok else 'FAILURE'))
    sys.exit(0 if ok else 1)

if __name__ == '__main__':
    main()
