"""Minimal localhost WORLD server for EverPlanet (T1 GameClient.exe) — built stage by stage
(analysis/reports/world-server-plan.md, analysis/localtest/world-offline-check.md).

Implemented so far:
  W1  handshake: PcFirstMessage (generated, keyA == keyB -> plaintext) -> PqSyncTick/PrSyncTick
      (generated, server epoch ms) -> PqSyncDateTime/PrSyncDateTime (captured bytes)
  W1 success criterion: after the sync exchange the client sends its next request
  (T2 capture: PqWorldMoveIn).
  W2  PqWorldMoveIn -> PrWorldMoveIn: captured bytes verbatim (result 0; layout +c u32 CONFIRMED,
      fixture == schema serialization, world_selftest.py). Requests after that are logged only
      (W3+ not implemented at that stage).
  W3  PqAuthLogin -> PrAuthLogin: captured bytes verbatim (12 B: +c=1, +d=0, +e=0, then the T2
      client's own IP/port). NOT an echo of the T1 request: T1 sends first byte 0 and the T1
      handler 0x5839e0 takes another path (call 0x58ada0) when +c == 0 or +e != 0; the T2
      success path had +c=1, +e=0. Whether +0x10.. (IP/port, stored to conn+0x110) must match
      the T1 client is UNKNOWN. Requests after PrAuthLogin are logged only (W4+ not implemented
      at that stage).
  W4  PqChaList -> PrChaList: captured 133 B verbatim (1 character of the T2 capture; element
      internals only LIKELY, so nothing is rebuilt or renamed). Requests after PrChaList are
      logged only (W5+ not implemented).

Reference data: fixtures/T2-world.json (read only; ORIGINAL captured plaintext bytes of the T2
world segment).  A captured packet is sent verbatim whenever possible; only values that must be
dynamic are generated, and every send is labelled gen / fixture in the log.

usage:  python tools/local_server/world_server.py [--host 127.0.0.1] [--port 13393]
"""
import argparse, json, os, socket, struct, sys, threading, time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import wire
import messages as M
from login_server import Log, recv_frame

FIX = os.path.join(HERE, 'fixtures', 'T2-world.json')
LOGDIR = os.path.join(HERE, 'logs')

class Fixtures:
    """read-only access to the captured S2C bytes, in capture order per class."""
    def __init__(self, path=FIX):
        fx = json.load(open(path, encoding='utf-8'))
        self.by_cls = {}
        for p in fx['packets']:
            if p['dir'] == 'S2C':
                self.by_cls.setdefault(p['cls'], []).append(bytes.fromhex(p['hex']))
        self.names = {wire.class_hash(p['cls']): p['cls'] for p in fx['packets']}
        # logging only: name classes that are not in the capture from the 862-class catalog
        cat = os.path.join(HERE, '..', '..', 'analysis', 'net', 'proto-catalog.json')
        if os.path.exists(cat):
            for e in json.load(open(cat, encoding='utf-8')):
                self.names.setdefault(int(e['hash'], 16), e['name'])

    def first(self, cls):
        return self.by_cls[cls][0]

# connection states
CONNECTED, FIRST_SENT, SYNCING, SYNCED = 'CONNECTED', 'FIRST_SENT', 'SYNCING', 'SYNCED'   # W1
MOVED_IN = 'MOVED_IN'                                                                     # W2
AUTHED = 'AUTHED'                                                                         # W3
LISTED = 'LISTED'                                                                         # W4

class WorldConn:
    def __init__(self, conn, addr, fx, log):
        self.conn, self.addr, self.fx, self.log = conn, addr, fx, log
        self.state = CONNECTED
        self.ticks = 0
        self.synced_dt = False
        self.after_sync = []           # requests seen after the handshake (W1 success evidence)
        self.moved_in = False          # W2: PrWorldMoveIn sent
        self.after_w2 = []             # requests seen after PrWorldMoveIn (W2 success evidence)
        self.authed = False            # W3: PrAuthLogin sent
        self.after_w3 = []             # requests seen after PrAuthLogin (W3 success evidence)
        self.listed = False            # W4: PrChaList sent
        self.after_w4 = []             # requests seen after PrChaList (W4 success evidence)

    def send(self, label, name, body):
        self.conn.sendall(wire.frame(body))
        self.log('  S->C %-18s %5d B  %-7s state=%s' % (name, len(body), label, self.state))

    def run(self):
        self.log('CONNECT from %s' % (self.addr,))
        self.conn.settimeout(120)
        # W1: server speaks first. Captured PcFirstMessage has keyA != keyB (-> encryption),
        # so it MUST be generated (keyA == keyB == 0 -> K = 0, plaintext).
        self.send('gen', 'PcFirstMessage', M.pc_first_message())
        self.state = FIRST_SENT
        buf = b''
        try:
            while True:
                body, buf = recv_frame(self.conn, buf)
                if body is None:
                    self.log('CLIENT closed connection%s' % (
                        ' (unparsed tail %d B: %s)' % (len(buf), buf[:64].hex(' ')) if buf else ''))
                    break
                if len(body) < 4:
                    self.log('  C->S <short %d B> %s' % (len(body), body.hex(' '))); continue
                name = self.fx.names.get(struct.unpack_from('<I', body)[0],
                                         'unknown(%08x)' % struct.unpack_from('<I', body)[0])
                self.log('  C->S %-18s %5d B          state=%s' % (name, len(body), self.state))
                self.dispatch(name, body)
        except socket.timeout:
            self.log('TIMEOUT (no client traffic for 120 s) state=%s' % self.state)
        except Exception as e:
            self.log('ERROR %s %s state=%s' % (type(e).__name__, e, self.state))
        finally:
            self.conn.close()
            self.summary()

    def dispatch(self, name, body):
        if name == 'PqSyncTick':
            self.state = SYNCING; self.ticks += 1
            self.send('gen', 'PrSyncTick', M.pr_sync_tick(M.pq_sync_client_tick(body)))   # [echo][server tick]
        elif name == 'PqSyncDateTime':
            self.send('fixture', 'PrSyncDateTime', self.fx.first('PrSyncDateTime'))   # captured [1]
            self.synced_dt = True; self.state = SYNCED
            self.log('  >> W1 handshake answered (%d SyncTick + SyncDateTime); waiting for next request' % self.ticks)
        elif name == 'PqWorldMoveIn' and self.state == SYNCED:
            # W1 evidence (unchanged meaning): the client continued after the handshake
            self.after_sync.append(name)
            self.log('  >> W1 OK: client continued with %s after the handshake. payload: %s'
                     % (name, body[4:68].hex(' ')))
            # W2: answer with the captured PrWorldMoveIn, byte for byte (result 0)
            self.send('fixture', 'PrWorldMoveIn', self.fx.first('PrWorldMoveIn'))
            self.moved_in = True; self.state = MOVED_IN
            self.log('  >> W2 PrWorldMoveIn sent; waiting for the next request')
        elif name == 'PqAuthLogin' and self.state == MOVED_IN:
            self.after_w2.append(name)
            self.log('  >> W2 OK: client continued with %s after PrWorldMoveIn' % name)
            rsp = self.fx.first('PrAuthLogin')
            req = body[4:]
            diff = [i for i in range(min(len(req), len(rsp) - 4)) if req[i] != rsp[4 + i]]
            self.log('     T1 PqAuthLogin payload : %s' % req.hex(' '))
            self.log('     PrAuthLogin (fixture)  : %s  -> +c=%d +d=%d +e=%d' % (
                rsp[4:].hex(' '), rsp[4], rsp[5], rsp[6]))
            self.log('     differing payload bytes vs request: %s (fixture sent verbatim, not an echo)' % diff)
            self.send('fixture', 'PrAuthLogin', rsp)
            self.authed = True; self.state = AUTHED
            self.log('  >> W3 PrAuthLogin sent; waiting for the next request')
        elif name == 'PqChaList' and self.state == AUTHED:
            self.after_w3.append(name)
            self.log('  >> W3 OK: client continued with %s after PrAuthLogin' % name)
            self.send('fixture', 'PrChaList', self.fx.first('PrChaList'))   # captured, verbatim
            self.listed = True; self.state = LISTED
            self.log('  >> W4 PrChaList sent (1 captured character); waiting for the next request')
        elif self.state == LISTED:
            self.after_w4.append(name)
            self.log('  >> W4 OK: client continued with %s after PrChaList — not answered yet '
                     '(W5+ not implemented). %d B payload: %s' % (name, len(body), body[4:68].hex(' ')))
        elif self.state == AUTHED:
            self.after_w3.append(name)
            self.log('  >> W3 OK: client continued with %s after PrAuthLogin — not answered yet '
                     '(W4+ not implemented). %d B payload: %s' % (name, len(body), body[4:68].hex(' ')))
        elif self.state == MOVED_IN:
            self.after_w2.append(name)
            self.log('  >> W2 OK: client continued with %s after PrWorldMoveIn — not answered yet '
                     '(W3+ not implemented). %d B payload: %s' % (name, len(body), body[4:68].hex(' ')))
        elif self.state == SYNCED:
            self.after_sync.append(name)
            self.log('  >> W1 OK: client continued with %s after the handshake — not answered yet '
                     '(W2+ not implemented). payload: %s' % (name, body[4:68].hex(' ')))
        else:
            self.log('  ?? unexpected %s in state %s: %s' % (name, self.state, body[:64].hex(' ')))

    def summary(self):
        self.log('--- world session summary ---')
        self.log('  PcFirstMessage sent      : %s' % (self.state != CONNECTED))
        self.log('  SyncTick round-trips     : %d' % self.ticks)
        self.log('  SyncDateTime answered    : %s' % self.synced_dt)
        self.log('  requests after handshake : %s' % (self.after_sync or '-'))
        self.log('  PrWorldMoveIn sent       : %s' % self.moved_in)
        self.log('  requests after W2        : %s' % (self.after_w2 or '-'))
        self.log('  PrAuthLogin sent         : %s' % self.authed)
        self.log('  requests after W3        : %s' % (self.after_w3 or '-'))
        self.log('  PrChaList sent           : %s' % self.listed)
        self.log('  requests after W4        : %s' % (self.after_w4 or '-'))
        if self.after_sync:
            self.log('  RESULT W1: SUCCESS — client accepted the handshake and sent %s' % self.after_sync[0])
        elif self.synced_dt:
            self.log('  RESULT W1: PARTIAL — handshake answered but no further request seen')
        elif self.ticks:
            self.log('  RESULT W1: FAIL — sync started but PqSyncDateTime never arrived')
        else:
            self.log('  RESULT W1: FAIL — no request after PcFirstMessage')
        if self.after_w2:
            self.log('  RESULT W2: SUCCESS — client accepted PrWorldMoveIn and sent %s' % self.after_w2[0])
        elif self.moved_in:
            self.log('  RESULT W2: PARTIAL — PrWorldMoveIn sent but no further request seen')
        else:
            self.log('  RESULT W2: not reached')
        if self.after_w3:
            self.log('  RESULT W3: SUCCESS — client accepted PrAuthLogin and sent %s' % self.after_w3[0])
        elif self.authed:
            self.log('  RESULT W3: PARTIAL — PrAuthLogin sent but no further request seen '
                     '(check the screen: UI state is reported by the user)')
        else:
            self.log('  RESULT W3: not reached')
        if self.after_w4:
            self.log('  RESULT W4: SUCCESS — client accepted PrChaList and sent %s' % self.after_w4[0])
        elif self.listed:
            self.log('  RESULT W4: PARTIAL — PrChaList sent but no further request seen '
                     '(screen/UI state is reported by the user)')
        else:
            self.log('  RESULT W4: not reached')

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--host', default='127.0.0.1')
    ap.add_argument('--port', type=int, default=13393)
    a = ap.parse_args()
    fx = Fixtures()
    os.makedirs(LOGDIR, exist_ok=True)
    log = Log(os.path.join(LOGDIR, time.strftime('world-%Y%m%d-%H%M%S.log')))
    srv = socket.socket(); srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind((a.host, a.port)); srv.listen(4)
    log('WORLD server listening on %s:%d (plaintext, key 0) — stages implemented: W1, W2, W3, W4' % (a.host, a.port))
    try:
        while True:
            c, addr = srv.accept()
            threading.Thread(target=lambda: WorldConn(c, addr, fx, log).run(), daemon=True).start()
    except KeyboardInterrupt:
        log('server stopped by user')
    finally:
        srv.close()

if __name__ == '__main__':
    main()
