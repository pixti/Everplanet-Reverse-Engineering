"""Offline checks for ep_server.py (no game, no real server).

1. messages: every S2C the server can send (profile fixtures + generated ones) is decoded by the
   ORIGINAL T1 client readObject (Unicorn, tools/dttb_emu.py, EverPlanet_Free_Server/GameClient.exe):
   right class, exact consumption.
2. builders: messages.pr_world_select_t1 / pd_cha_move_server rebuilt from the address + token found
   in the T1-1 fixture packets reproduce those packets byte for byte.
3. loopback: ep_server runs on a spare port; a Python client replays the T1-1 client's C2S packets
   (login c0, world c3, game c4 up to the two entry requests after PuChaMoveZoneAck) in capture
   order, replacing only tokenA / tokenB with the ones this server issued. Every S2C reply must
   decode with the original reader, and all milestones must be reached.

This shows the SERVER answers the captured T1 CLIENT consistently. It does not show how the real
client behaves (that needs a real run).

usage:  python tools/local_server/ep_selftest.py
"""
import collections, glob, json, os, re, socket, struct, sys, time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE); sys.path.insert(0, os.path.join(HERE, '..'))
import wire, messages as M
import dttb_emu as de
import ep_server
from profile_t1 import ProfileT1, LOGIN, WORLD_SELECT, GAME
from login_server import recv_frame

PORT = 33392
T12_RAW = os.path.join(HERE, '..', '..', 'analysis', 'net', 'T1-2-portal-chat-raw.json')
T11_EVENTS = os.path.join(HERE, '..', '..', 'analysis', 'net', 'T1-20260929-030325', 'events.jsonl')
T12_EVENTS = os.path.join(HERE, '..', '..', 'analysis', 'net', 'T1-20260929-221218', 'events.jsonl')
T13_EVENTS = os.path.join(HERE, '..', '..', 'analysis', 'net', 'T1-20260929-224433', 'events.jsonl')
OK = True


# classes whose ORIGINAL reader cannot be run under the emulator for some captured payloads (the capture decode of the
# same real-server bytes fails the same way: analysis/net/*/decoded.jsonl decode_error). Checked by class hash only.
EMU_LIMITED = {'PrChangeQuickSlot': 'UC_ERR_READ_UNMAPPED also in the capture decode of the same T1 server bytes'}


def check(emu, want, body, label=None):
    global OK
    try:
        log, used = emu.run_object(body)
        cls = next((c for _, k, c in log if k == 'c' and c), None)
        good = used == len(body) and cls == want and struct.unpack_from('<I', body)[0] == wire.class_hash(want)
    except Exception as e:
        cls, used, good = 'ERROR %s' % e, 0, False
        if want in EMU_LIMITED and 'UC_ERR_READ_UNMAPPED' in str(e) and struct.unpack_from('<I', body)[0] == wire.class_hash(want):
            print('  %-28s len=%-5d SKIP (emulator: %s)' % (label or want, len(body), EMU_LIMITED[want]))
            return True
    OK = OK and good
    print('  %-28s len=%-5d class=%-20s consumed=%d/%d  %s' % (label or want, len(body), cls, used, len(body),
                                                              'OK' if good else 'MISMATCH'))
    return good


def part1(emu, prof):
    print('[1] messages vs original T1 reader')
    tok = os.urandom(32)
    gen = [('PcFirstMessage', M.pc_first_message()), ('PrSyncTick', M.pr_sync_tick()),
           ('PrWorldSelect', M.pr_world_select_t1('127.0.0.1', 3392, tok)),
           ('PdChaMoveServer', M.pd_cha_move_server('127.0.0.1', 3392, tok))]
    for name, b in gen:
        check(emu, name, b, name + ' (gen)')
    cid, cname = prof.character()
    check(emu, 'PdChaSay', M.pd_cha_say(cid, cname, 'hello'), 'PdChaSay (gen)')
    for label, b in prof.all_s2c():
        check(emu, label.split('(')[0], b, label)
    for label, b in ProfileT1(pin2='unregistered', entry_batch='state').all_s2c():
        if 'presend' in label or label == 'PdChangeLevel':
            check(emu, label.split('(')[0], b, label + ' [alt modes]')
    zone = ProfileT1(entry_batch='zone')
    batch = zone.entry_batch()
    print('  zone snapshot map %s: %d packets' % (zone.zone_map(), len(batch)))
    for cls, b in batch:
        check(emu, cls, b, cls + ' [zone]')


def chat_pairs():
    """(PuChaSay bytes, PdChaSay bytes) captured on the T1 real server: T1-2 (raw copy file) + T1-3 events."""
    pu, pd = [], []
    for x in json.load(open(T12_RAW, encoding='utf-8'))['packets']:
        (pu if x['cls'] == 'PuChaSay' else pd if x['cls'] == 'PdChaSay' else []).append(bytes.fromhex(x['hex']))
    for l in open(T13_EVENTS, encoding='utf-8'):
        e = json.loads(l)
        if e.get('ev') == 'pkt' and e['cls'] in ('PuChaSay', 'PdChaSay'):
            (pu if e['cls'] == 'PuChaSay' else pd).append(bytes.fromhex(e['hex']))
    return list(zip(pu, pd))


def npc_echo_check(events_path, me):
    """rebuild every own PdNpcInteractAction of a capture from the aligned PuNpcInteractAction bytes,
    the last greeted NPC and the player id; returns (rebuilt equal, total)."""
    import difflib
    acts, echoes, npc = [], [], None
    for l in open(events_path, encoding='utf-8'):
        e = json.loads(l)
        if e.get('ev') != 'pkt':
            continue
        b = bytes.fromhex(e['hex'])
        if e['cls'] == 'PuNpcInteractHello':
            npc = struct.unpack_from('<I', b, 4)[0]
        elif e['cls'] == 'PuNpcInteractAction':
            acts.append((b[8:12], npc))
        elif e['cls'] == 'PdNpcInteractAction' and struct.unpack_from('<I', b, 8)[0] == me:
            echoes.append(b)
    sm = difflib.SequenceMatcher(None, [a[0] for a in acts], [x[12:16] for x in echoes], autojunk=False)
    good = 0
    for blk in sm.get_matching_blocks():
        for k in range(blk.size):
            code, n = acts[blk.a + k]
            good += M.pd_npc_interact_action(n, me, code) == echoes[blk.b + k]
    return good, len(echoes)


def part2(prof):
    global OK
    print('[2] T1 builders vs T1 real-server bytes')
    for tag, path, me in (('T1-1', T11_EVENTS, 899), ('T1-2', T12_EVENTS, 1509)):
        good, total = npc_echo_check(path, me)
        ok = good == total and total > 0; OK = OK and ok
        print('  %s own PdNpcInteractAction rebuilt == captured: %d/%d -> %s' % (tag, good, total, ok))
    for n, (pu, pd) in enumerate(chat_pairs()):
        f0, f1, text = M.parse_pu_cha_say(pu)
        r = wire.Reader(pd[4:]); speaker, g1, name, g3, echo = r.u32(), r.u32(), r.wstr(), r.u32(), r.wstr()
        same = M.pd_cha_say(speaker, name, text) == pd and (f0, f1) == (0, '') and echo == text and (g1, g3) == (0, 0)
        OK = OK and same
        print('  chat pair %d: PuChaSay %d B -> rebuilt PdChaSay == captured %d B: %s' % (n, len(pu), len(pd), same))
    for cls, conn, build in (('PrWorldSelect', LOGIN, lambda a, t: M.pr_world_select_t1(*a, t)),
                             ('PdChaMoveServer', WORLD_SELECT, lambda a, t: M.pd_cha_move_server(*a, t))):
        fx = prof.fx.get(conn, cls)
        at = 8 if cls == 'PrWorldSelect' else 4           # after hash (+ i32 result)
        raw = fx[at:at + 8]
        ip = '.'.join(str(x) for x in raw[:4]); port = struct.unpack_from('<H', raw, 4)[0]
        tail = struct.unpack_from('<H', raw, 6)[0]
        tok = fx[at + 8 + 5:at + 8 + 5 + 32]
        same = build((ip, port), tok) == fx and tail == 0
        OK = OK and same
        print('  %-16s rebuilt from fixture addr(port %d, tail %d) + token -> %s' % (
            cls, port, tail, 'IDENTICAL' if same else 'DIFFERENT'))


class Client:
    def __init__(self, emu, port, names):
        self.emu, self.names = emu, names
        self.s, self.buf = socket.create_connection(('127.0.0.1', port), timeout=5), b''
        self.got = []

    def read_all(self, first_wait=2.0, quiet=0.3):
        self.s.settimeout(first_wait)
        out = []
        while True:
            try:
                body, self.buf = recv_frame(self.s, self.buf)
            except socket.timeout:
                break
            if body is None:
                break
            name = self.names.get(struct.unpack_from('<I', body)[0], '?')
            out.append((name, body)); self.s.settimeout(quiet)
        for name, body in out:
            check(self.emu, name, body, '   S->C ' + name)
        self.got += out
        return out

    def send(self, cls, body):
        self.s.sendall(wire.frame(body))
        print('   C->S %-22s %d B' % (cls, len(body)))


def part3(emu, prof):
    global OK
    print('[3] loopback replay of the T1-1 client (tokens replaced)')
    sh = ep_server.start(['--port', str(PORT), '--timeout', '20', '--log-name', 'ep-selftest.log',
                          '--entry-batch', 'zone', '--durability-loss', 'off', '--no-save', '--bag-size', '24'])
    names = sh.names
    time.sleep(0.3)

    def run(conn_idx, subst=None, stop_after=None, keep_open=False):
        c = Client(emu, PORT, names)
        c.read_all()                                   # PcFirstMessage
        seq = prof.fx.c2s_sequence(conn_idx)
        n_after = None
        for cls, body in seq:
            if subst and cls in subst:
                body = subst[cls](body)
            c.send(cls, body); c.read_all(first_wait=1.0)
            if stop_after and cls == stop_after:
                n_after = 0
            elif n_after is not None:
                n_after += 1
                if n_after >= 2:
                    break
        if keep_open:
            return c
        c.s.close()
        return c.got

    def c2s(conn_idx, cls, n=0):
        """n-th captured C2S packet of class cls on T1-1 connection conn_idx (original bytes)."""
        return [b for k, b in prof.fx.c2s_sequence(conn_idx) if k == cls][n]

    def step(c, cls, body):
        c.send(cls, body)
        return c.read_all(first_wait=1.0)

    def counts(got, want_batch):
        want = collections.Counter(k for k, _ in want_batch)
        # the revive-nearby uses PdChangeLevel (mask byte 12 0x02, 21 B) sent once per login is not a map snapshot packet
        return collections.Counter(n for n, b in got if n in want and not (n == 'PdChangeLevel' and len(b) == 21
                                                                            and b[16] == 0x02)), want

    print(' login connection (c0 requests)')
    got = run(LOGIN)
    ws = [b for n, b in got if n == 'PrWorldSelect'][0]
    tok_a = ws[8 + 8 + 5:8 + 8 + 5 + 32]
    print(' world connection (c3 requests, tokenA replaced)')
    got = run(WORLD_SELECT, {'PqWorldMoveIn': lambda b: b[:13] + tok_a + b[45:]})
    ms = [b for n, b in got if n == 'PdChaMoveServer'][0]
    tok_b = ms[4 + 8 + 5:4 + 8 + 5 + 32]
    print(' game connection (c4 requests up to 2 after PuChaMoveZoneAck, tokenB replaced)')
    g = run(GAME, {'PuChaEnterServer': lambda b: b[:9] + tok_b + b[41:]}, stop_after='PuChaMoveZoneAck',
            keep_open=True)
    zprof = ProfileT1(entry_batch='zone')
    have, want = counts(g.got, zprof.entry_batch('257'))
    ok = have == want; OK = OK and ok
    print('  map 257 snapshot received after Ack: %s -> %s' % (dict(have), ok))

    print(' portal move (T1-1 c4 PuEnterPortal, then its 2nd PuChaMoveZoneAck)')
    got = step(g, 'PuEnterPortal', c2s(GAME, 'PuEnterPortal'))
    mz = [b for n, b in got if n == 'PdChaMoveZone']
    ok = len(mz) == 1 and zprof.zone_map(mz[0]) == '258'; OK = OK and ok
    print('  PdChaMoveZone to map 258: %s' % ok)
    got = step(g, 'PuChaMoveZoneAck', c2s(GAME, 'PuChaMoveZoneAck', 1))
    have, want = counts(got, zprof.entry_batch('258'))
    ok = have == want; OK = OK and ok
    print('  map 258 snapshot received after Ack: %s -> %s' % (dict(have), ok))

    print(' portal back 258 -> 257 (T1-2 real-server requests: PuEnterPortal[0x70102020] + its Ack)')
    t12 = json.load(open(T12_RAW, encoding='utf-8'))['packets']
    req = [bytes.fromhex(x['hex']) for x in t12 if x['cls'] == 'PuEnterPortal' and x['hex'][8:16] == '20201070'][0]
    cap = [bytes.fromhex(x['hex']) for x in t12 if x['cls'] == 'PdChaMoveZone' and x['t'] > 243720][0]
    ack = [bytes.fromhex(x['hex']) for x in t12 if x['cls'] == 'PuChaMoveZoneAck' and x['t'] > 243720][0]
    got = step(g, 'PuEnterPortal', req)
    mz = [b for n, b in got if n == 'PdChaMoveZone']
    # only field2 (+24..27, this server's zone tick instead of the T1 server's) and the player id (+28..29) differ
    same = len(mz) == 1 and set(i for i in range(len(cap)) if mz[0][i] != cap[i]) <= {24, 25, 26, 27, 28, 29}
    pid = struct.unpack_from('<I', mz[0], 28)[0] if mz else None
    f2 = struct.unpack_from('<I', mz[0], 24)[0] if mz else None
    f2_ok = mz and f2 <= wire.server_tick_ms() and f2 != struct.unpack_from('<I', cap, 24)[0]   # the test server's zone tick
    ok = same and f2_ok and zprof.zone_map(mz[0]) == '257' and pid == zprof.player_id; OK = OK and ok
    print('  PdChaMoveZone map %s, player id %s, field2 %s (zone tick <= server tick: %s), bytes == T1-2 capture except '
          '+24..29: %s -> %s' % (zprof.zone_map(mz[0]) if mz else None, pid, f2, bool(f2_ok), same, ok))
    got = step(g, 'PuChaMoveZoneAck', ack)
    have, want = counts(got, zprof.entry_batch('257'))
    ok = have == want; OK = OK and ok
    print('  map 257 snapshot received after Ack: %s -> %s' % (dict(have), ok))
    print(' portal 257 -> 258 again (T1-1 request)')
    got = step(g, 'PuEnterPortal', c2s(GAME, 'PuEnterPortal'))
    ok = [zprof.zone_map(b) for n, b in got if n == 'PdChaMoveZone'] == ['258']; OK = OK and ok
    got = step(g, 'PuChaMoveZoneAck', c2s(GAME, 'PuChaMoveZoneAck', 1))
    have, want = counts(got, zprof.entry_batch('258'))
    ok = ok and have == want; OK = OK and ok
    print('  map 258 again: %s' % ok)

    print(' NPC dialog (T1-1 real requests: action before Hello, Hello 0x70101002, following actions)')
    t11 = [json.loads(l) for l in open(T11_EVENTS, encoding='utf-8')]
    t11 = [x for x in t11 if x.get('ev') == 'pkt']
    ih = next(i for i, x in enumerate(t11) if x['cls'] == 'PuNpcInteractHello')
    hello = bytes.fromhex(t11[ih]['hex'])
    acts = []
    for x in t11[ih + 1:]:
        if x['cls'] in ('PqQuestReport', 'PuNpcInteractHello'):
            break
        if x['cls'] == 'PuNpcInteractAction':
            acts.append(bytes.fromhex(x['hex']))
    got = step(g, 'PuNpcInteractAction', acts[0])          # no dialog yet
    ok = not any(n == 'PdNpcInteractAction' for n, _ in got); OK = OK and ok
    print('  action before Hello not echoed -> %s' % ok)
    got = step(g, 'PuNpcInteractHello', hello)
    want = zprof.npc_response(struct.unpack_from('<I', hello, 4)[0])[0]
    ok = [b for n, b in got if n == 'PdNpcInteractResponse'] == [want]; OK = OK and ok
    print('  PdNpcInteractResponse == captured T1-1 bytes (%d B) -> %s' % (len(want), ok))
    echoes = []
    for a_ in acts:
        echoes += [b for n, b in step(g, 'PuNpcInteractAction', a_) if n == 'PdNpcInteractAction']
    exp = [M.pd_npc_interact_action(0x70101002, zprof.player_id, a_[8:12]) for a_ in acts]
    ok = echoes == exp; OK = OK and ok
    print('  %d actions -> %d echoes [npc 0x70101002, player %d, code] -> %s' % (len(acts), len(echoes), zprof.player_id, ok))

    print(' quest report (T1-1 real request; answer = original T1-1 PrQuestReport)')
    rep18 = next(bytes.fromhex(x['hex']) for x in t11 if x['cls'] == 'PqQuestReport')
    got = step(g, 'PqQuestReport(18)', rep18)             # dialog NPC = 0x70101002 (as in T1-1)
    want = bytes.fromhex(next(p_ for p_ in zprof.quest_pairs if p_['kind'] == 'report' and p_['key'] == 18)['response']['hex'])
    # generic report (QuestTable rules) from the same character state: identical to T1-1 except the vitality field
    # (T1 server's per-report vitality cost UNKNOWN -> the server keeps the PrChaSelect value 4000000)
    want = want[:49] + struct.pack('<I', 4000000) + want[53:]
    ok = [b for n, b in got if n == 'PrQuestReport'] == [want]; OK = OK and ok
    print('  quest 18 -> generic PrQuestReport == T1-1 original except vitality (L3, 605 EXP, 120 money, 203021101 x5): %s' % ok)
    rep19 = next(bytes.fromhex(x['hex']) for x in t11 if x['cls'] == 'PqQuestReport' and x['hex'][16:24] == '13000000')
    got = step(g, 'PqQuestReport(19)', rep19)             # observed in T1-1, not enabled
    ok = not any(n == 'PrQuestReport' for n, _ in got); OK = OK and ok
    print('  quest 19 report (observed, not enabled) -> not answered: %s' % ok)

    print(' quest accept (T1-1 real requests; answer = original T1-1 PrQuestAccept)')
    qpairs = {(p_['kind'], p_['key']): p_ for p_ in zprof.quest_pairs}
    def t11_req(cls, pred):
        return next(bytes.fromhex(x['hex']) for x in t11 if x['cls'] == cls and pred(bytes.fromhex(x['hex'])))
    acc = {q: t11_req('PqQuestAccept', lambda b, q=q: struct.unpack_from('<I', b, 4)[0] == q) for q in (19, 20, 21)}
    got = step(g, 'PqQuestAccept(20)', acc[20])         # dialog NPC is still 0x70101002 (T1-1: 0x70102000)
    ok = not any(n == 'PrQuestAccept' for n, _ in got); OK = OK and ok
    print('  quest 20 while talking to another NPC -> not answered: %s' % ok)
    for q, npc in ((20, 0x70102000), (21, 0x70102001)):
        step(g, 'PuNpcInteractHello', t11_req('PuNpcInteractHello', lambda b, n=npc: struct.unpack_from('<I', b, 4)[0] == n))
        got = step(g, 'PqQuestAccept(%d)' % q, acc[q])
        want = bytes.fromhex(qpairs[('accept', q)]['response']['hex'])
        if q == 20:      # QuestTable b26 item: same slot / item; the item serial (T1 184831, generation UNKNOWN) is not sent
            want = M.pr_quest_accept(20, [M.inv_set(406, 231002000, 1)])
        ok = [b for n, b in got if n == 'PrQuestAccept'] == [want]; OK = OK and ok
        print('  Hello 0x%08X + quest %d -> generic PrQuestAccept == T1-1 original%s: %s' % (npc, q, ' (without serial)' if q == 20 else '', ok))
    got = step(g, 'PqQuestAccept(19)', acc[19])         # enabled, but dialog NPC is 0x70102001 (T1-1: 0x70101002)
    ok = not any(n == 'PrQuestAccept' for n, _ in got); OK = OK and ok
    print('  quest 19 while talking to 0x70102001 -> not answered: %s' % ok)

    print(' NPC service (T1-1 real request; answer = original T1-1 PdInvokeGameService, echo rule unchanged)')
    svc = t11_req('PuNpcInteractService', lambda b: True)
    got = step(g, 'PuNpcInteractService', svc)          # dialog NPC is 0x70102001 (as in T1-1)
    want = bytes.fromhex(qpairs[('service', 0x70102001)]['response']['hex'])
    ok = [b for n, b in got if n == 'PdInvokeGameService'] == [want]; OK = OK and ok
    print('  service [0x70102001, 02] -> PdInvokeGameService == T1-1 original (%d B): %s' % (len(want), ok))
    step(g, 'PuNpcInteractHello', t11_req('PuNpcInteractHello', lambda b: struct.unpack_from('<I', b, 4)[0] == 0x70101002))
    got = step(g, 'PqQuestAccept(19)', acc[19])
    want = bytes.fromhex(qpairs[('accept', 19)]['response']['hex'])
    ok = [b for n, b in got if n == 'PrQuestAccept'] == [want]; OK = OK and ok
    print('  Hello 0x70101002 + quest 19 -> PrQuestAccept == T1-1 original (%d B): %s' % (len(want), ok))
    got = step(g, 'PuNpcInteractService(0x70102001 shop, b8 [2])', svc)
    ok = [b for n, b in got if n == 'PdInvokeGameService'] == [bytes.fromhex(qpairs[('service', 0x70102001)]['response']['hex'])]         if ('service', 0x70102001) in qpairs else any(n == 'PdInvokeGameService' for n, _ in got)
    OK = OK and ok
    print('  service 2 of 0x70102001 (NpcTable b8) -> generic PdInvokeGameService == T1-1 original: %s' % ok)
    bad = wire.msg('PuNpcInteractService', wire.u32(0x70102001), wire.u32(14))
    got = step(g, 'PuNpcInteractService(0x70102001, 14 not in b8)', bad)
    ok = not any(n == 'PdInvokeGameService' for n, _ in got); OK = OK and ok
    print('  service 14 not offered by 0x70102001 -> not answered: %s' % ok)

    print(' item use (T1-1 exact request, original bytes) / shop (generic, session bags)')
    def want_of(kind, key):
        return bytes.fromhex(qpairs[(kind, key)]['response']['hex'])
    got = step(g, 'PqInvenUse(406)', t11_req('PqInvenUse', lambda b: True))   # not tied to the dialog NPC
    t11_mission = bytes.fromhex('d51755141400000000000000010000000000000001000000')    # T1-1 310910, quest 20 0 -> 1
    ok = [b for n, b in got if n == 'PrInvenUse'] == [want_of('invenuse', 406)] and         [b for n, b in got if n == 'PdQuestUpdateMission'] == [t11_mission]; OK = OK and ok
    print('  PqInvenUse[406] (blue slime juice, ItemTable PiQuestAchieve) -> PrInvenUse + PdQuestUpdateMission == T1-1 originals: %s' % ok)
    buy, sell = t11_req('PqShopBuy', lambda b: True), t11_req('PqShopSell', lambda b: True)
    step(g, 'PuNpcInteractHello', t11_req('PuNpcInteractHello', lambda b: struct.unpack_from('<I', b, 4)[0] == 0x70102001))
    step(g, 'PuNpcInteractService', svc)
    # same bag state as T1-1 at that moment (406 freed by the item use) -> the generic answers equal the originals
    for label, req, cls, kind, key in (('PqShopBuy', buy, 'PrShopBuy', 'buy', 203010001),
                                       ('PqShopSell', sell, 'PrShopSell', 'sell', 406)):
        got = step(g, label, req)
        want = want_of(kind, key)
        if cls == 'PrShopSell':       # rebuy price: T1 server 0, T3 (K client) = the sell money (+50 here)
            want = want[:-10] + struct.pack('<I', 50) + want[-6:]
        ok = [b for n, b in got if n == cls] == [want]; OK = OK and ok
        print('  %s (T1-1 bytes) -> generic %s == T1-1 original: %s' % (label, cls, ok))
    odd_buy = buy[:8] + struct.pack('<I', 203020001) + struct.pack('<III', 2, 1, 120)   # localhost 12:09 request
    odd_sell = wire.msg('PqShopSell', wire.u32(1001), wire.u32(1))
    for label, req, cls in (('PqShopBuy(203020001)', odd_buy, 'PrShopBuy'), ('PqShopSell(1001)', odd_sell, 'PrShopSell')):
        got = step(g, label, req)
        ok = sum(n == cls for n, _ in got) == 1; OK = OK and ok
        print('  %s (not in T1-1) -> answered from the session bags: %s' % (label, ok))

    print(' chat (T1-3 real PuChaSay "hello" + one unobserved form)')
    hello = [pu for pu, pd in chat_pairs() if M.parse_pu_cha_say(pu)[2] == 'hello'][0]
    got = step(g, 'PuChaSay', hello)
    say = [b for n, b in got if n == 'PdChaSay']
    cid, cname = zprof.character()
    ok = len(say) == 1 and say[0] == M.pd_cha_say(cid, cname, 'hello'); OK = OK and ok
    print('  PdChaSay [character %d, 0, <name %d chars>, 0, "hello"] -> %s' % (cid, len(cname), ok))
    odd = wire.msg('PuChaSay', wire.u32(1), wire.wstr(''), wire.wstr('x'))
    got = step(g, 'PuChaSay(f0=1)', odd)
    ok = not any(n == 'PdChaSay' for n, _ in got); OK = OK and ok
    print('  unobserved form (f0=1) not answered -> %s' % ok)

    print(' return to character select on the same game connection (T1-1 c4 requests)')
    for cls, want_cls in (('PqChaOut', 'PrChaOut'), ('PqChaList', 'PrChaList'),
                          ('PqUserPin2Check', 'PrUserPin2Check'), ('PqChaSelect', 'PdChaMoveServer')):
        got = step(g, cls, c2s(GAME, cls))
        ok = any(n == want_cls for n, _ in got); OK = OK and ok
        print('  %-16s -> %s %s' % (cls, want_cls, 'OK' if ok else 'MISSING'))
    ms2 = [b for n, b in got if n == 'PdChaMoveServer'][0]
    tok_b2 = ms2[4 + 8 + 5:4 + 8 + 5 + 32]
    g.s.close()
    print(' new game connection (T1-1 c5 requests; new tokenB replaced). Server-owned state: the character re-enters')
    print('   the map it left (258, last PuChaPosNotify position) - as the captured T1-1 c5 client did')
    k258 = bytes.fromhex(zprof.zones['258']['zone_key'])
    got = run(5, {'PuChaEnterServer': lambda b: b[:9] + tok_b2 + b[41:],
                  'PuChaMoveZoneAck': lambda b: b[:4] + k258 + b[20:]}, stop_after='PuChaMoveZoneAck')
    mz5 = [b for n, b in got if n == 'PdChaMoveZone']
    have, want = counts(got, zprof.entry_batch('258'))
    ok = have == want and tok_b2 != tok_b and mz5 and zprof.zone_map(mz5[0]) == '258'; OK = OK and ok
    print('  re-entry map %s snapshot: %s, new token: %s -> %s' % (mz5 and zprof.zone_map(mz5[0]), dict(have), tok_b2 != tok_b, ok))

    time.sleep(0.3)
    ep_server.summary(sh)
    base = [m for m in sh.reached if m in ep_server.MILESTONES]
    extra = [m for m in sh.reached if m in ep_server.EXTRA_MILESTONES]
    ok = base == ep_server.MILESTONES and extra == ep_server.EXTRA_MILESTONES; OK = OK and ok
    print('  milestones:', ' -> '.join(sh.reached))
    print('  entry path + portal + return/re-entry milestones in order:', ok)
    log = open(os.path.join(ep_server.LOGDIR, 'ep-selftest.log'), encoding='utf-8').read()
    for key in ('tokenA MATCH', 'tokenB MATCH', 'zoneKey MATCH'):
        hit = any(key.split()[0] in ln and 'MATCH' in ln and 'MISMATCH' not in ln and 'DIFFERENT' not in ln
                  for ln in log.splitlines())
        OK = OK and hit
        print('  %-14s %s' % (key, 'yes' if hit else 'NO'))
    bad = [ln for ln in log.splitlines() if 'MISMATCH' in ln or 'DIFFERENT' in ln]
    OK = OK and not bad
    print('  token/zoneKey mismatches in log:', bad or 'none')


def prof_zone_batch():
    return ProfileT1(entry_batch='zone').entry_batch()


def part4():
    """A-0: the read-only Catalog validation that ep_server.start() ran during part 3 (logs/catalog-validation.json).
    Catalog mismatches / errors fail the selftest; UNKNOWN / SKIPPED rows do not."""
    global OK
    print('\n== 4. catalog validation of the fixtures (read-only, log only)')
    p = os.path.join(ep_server.LOGDIR, 'catalog-validation.json')
    if not os.path.exists(p):
        OK = False; print('  catalog-validation.json missing'); return
    v = json.load(open(p, encoding='utf-8'))
    t = v['totals']
    cats = {k: s['result'] for k, s in v['catalogs'].items()}
    bad_cat = {k: r for k, r in cats.items() if not (r == 'OK' or r == 'LOADED')}
    ok = not t['MISMATCH'] and not t['ERROR'] and not bad_cat
    OK = OK and ok
    print('  catalogs:', cats)
    print('  rows OK %d, unknown %d, mismatch %d, error %d -> %s' % (t['OK'], t['UNKNOWN'], t['MISMATCH'], t['ERROR'], 'OK' if ok else 'FAIL'))


def part5(emu):
    """combat builders vs every captured T1 hit: PuCharUseSkill_Dd -> PdStatArchive(target) rebuilt from the request
    archive + the HP the server stated. Allowed differences: archive field [10] only (UNKNOWN, echoed), or a capture
    where the server answered with another hit's delta (late answer)."""
    global OK
    print('\n== 5. combat answers rebuilt from captured requests (T1-1, T1-2, T1-4)')
    root = os.path.join(HERE, '..', '..', 'analysis', 'net')
    exact = field10 = late = bad = 0
    for sess in ('T1-20260929-030325', 'T1-20260929-221218', 'T1-20260930-125822'):
        raw = [json.loads(l) for l in open(os.path.join(root, sess, 'events.jsonl'), encoding='utf-8')]
        raw = [e for e in raw if e.get('ev') == 'pkt']
        for i, e in enumerate(raw):
            if e['cls'] != 'PuCharUseSkill_Dd':
                continue
            req = bytes.fromhex(e['hex'])
            for arc in M.dd_archives(req):
                tgt = M.dd_target(arc)
                cap = None
                for x in raw[i + 1:i + 80]:
                    if x['dir'] == 'C2S' and x['cls'] == 'PuCharUseSkill_Dd':
                        break
                    b = bytes.fromhex(x['hex'])
                    if x['cls'] == 'PdStatArchive' and len(b) > 24 and b[4] & 2 and struct.unpack_from('<I', b, 20)[0] == tgt:
                        cap = b; break
                if cap is None:
                    continue
                hp = M.read_vint(cap, 24)[0]
                pred = M.pd_stat_archive_hit(arc, hp)
                if pred == cap:
                    exact += 1
                elif len(pred) == len(cap) and sum(a != b for a, b in zip(pred, cap)) == 1:
                    field10 += 1
                elif M.read_vint(cap, 24 + len(M.vint(hp)) + 13)[0] != M.dd_delta(arc):
                    late += 1
                else:
                    bad += 1
                    print('  DIFF', sess, e['t'], hex(tgt), pred.hex(), cap.hex())
                check(emu, 'PdStatArchive', pred, 'PdStatArchive(hit %s)' % hex(tgt)) if exact + field10 + late + bad <= 3 else None
    check(emu, 'PdIntelChangeState', M.pd_intel_change_state_dead(0x70101010), 'PdIntelChangeState(dead)')
    check(emu, 'PcZoRemove', M.pc_zo_remove(0x70101010), 'PcZoRemove')
    ok = bad == 0 and exact >= 18
    OK = OK and ok
    print('  hits: exact %d, field[10] only %d, late-answer capture %d, other %d -> %s' % (exact, field10, late, bad, 'OK' if ok else 'FAIL'))


def part6(emu):
    """progression / items: every builder rebuilds the captured T1 bytes exactly (kill EXP, drops, pickup, shop,
    quest missions); level-up and reactor answers (no T1 capture of that exact form) must decode with the original
    reader; EXP curve / monster EXP formulas vs the captured values."""
    global OK
    import progression as PG
    prof = ProfileT1()
    print('\n== 6. progression / drops / pickup / shop / reactor builders')
    root = os.path.join(HERE, '..', '..', 'analysis', 'net')
    same = diff = 0
    def cmp(label, pred, cap):
        nonlocal same, diff
        if pred == cap:
            same += 1
        else:
            diff += 1
            print('  DIFF %-16s %s\n                   cap %s' % (label, pred.hex(), cap.hex()))
    for sess in ('T1-20260929-030325', 'T1-20260929-221218', 'T1-20260930-125822'):
        for l in open(os.path.join(root, sess, 'events.jsonl'), encoding='utf-8'):
            e = json.loads(l)
            if e.get('ev') != 'pkt':
                continue
            b = bytes.fromhex(e['hex']); c = e['cls']
            if c == 'PdChangeLevel' and len(b) == 36:
                exp, vit = struct.unpack_from('<II', b, 20)
                g, q = M.read_vint(b, 28)
                cmp(c, M.pd_change_level(exp, vit, g, M.read_vint(b, q + 4)[0]), b)
            elif c == 'PdItemSpawn':
                inst, item, _, _, money, owner = struct.unpack_from('<IIIBII', b, 4)
                x, y = struct.unpack_from('<HH', b, 27); t = struct.unpack_from('<I', b, 35)[0]
                cmp(c, M.pd_item_spawn(inst, item, money, owner, x, y, t), b)
            elif c == 'PrItemGet':
                pid = struct.unpack_from('<I', b, 12)[0]
                if b[20] == 1:
                    cmp(c, M.pr_item_get(pid, item=struct.unpack_from('<I', b, 21)[0]), b)
                else:
                    cmp(c, M.pr_item_get(pid, money=struct.unpack_from('<I', b, 21)[0]), b)
            elif c == 'PdStatArchive' and b[4:19] == M.INV_MASK_PD and struct.unpack_from('<I', b, 24)[0] == 1 and b[28] in (1, 3):
                pid = struct.unpack_from('<I', b, 20)[0]
                if b[28] == 1:
                    ent = M.inv_money(M.read_vint(b, 29)[0])
                else:
                    slot, f, item = struct.unpack_from('<HBI', b, 29)
                    if f & ~3:
                        continue
                    ent = M.inv_set(slot, item, M.read_vint(b, 36)[0] if f & 2 else 1)
                cmp('PdStatArchive', M.pd_stat_archive_inv(pid, [ent]), b)
            elif c == 'PdStatArchive' and b[4:19] == M.BUFF_MASK and len(b) == 56 and struct.unpack_from('<I', b, 24)[0] == 1                     and 24000000 <= struct.unpack_from('<I', b, 28)[0] < 24020000:
                pid, _, veh, buff = struct.unpack_from('<IIII', b, 20)
                cmp('ride archive', M.pd_stat_archive_ride(pid, veh, buff, b[45] == 1), b)
            elif c == 'PrChangeQuickSlot':
                cmp(c, M.pr_change_quick_slot(b'\0' * 4 + b[5:]), b)
            elif c == 'PrQuestReport' and len(b) > 40:
                npc, q = struct.unpack_from('<II', b, 4); m = b[20:35]; p = 36
                lv = None
                if m[0] & 1:
                    lv = b[p]; p += 1
                exp = struct.unpack_from('<I', b, p)[0]; p += 4
                sp = None
                if m[11] & 1:
                    sp = struct.unpack_from('<I', b, p + 4)[0]; p += 8
                vit, n = struct.unpack_from('<II', b, p); p += 8
                ents, serial = [], False
                for _ in range(n):          # 01 money / 03 slot / 05 removal (flags 1/3 only)
                    k = b[p]
                    if k == 1:
                        v, p2 = M.read_vint(b, p + 1); ents.append(b[p:p2]); p = p2
                    elif k == 5:
                        v, p2 = M.read_vint(b, p + 3); ents.append(b[p:p2]); p = p2
                    else:
                        f = b[p + 3]; p2 = p + 8
                        serial = serial or bool(f & ~3)
                        if f & 2:
                            p2 = M.read_vint(b, p2)[1]
                        ents.append(b[p:p2]); p = p2
                if serial:                  # reward item with a serial (flags 9; generation UNKNOWN, not sent)
                    print('  (PrQuestReport quest %d: reward item carries a serial - not compared)' % q); continue
                rule = prof.quest_rules[q]; base = rule['exp_units'] * PG.mobs(rule['level'], rule['level'])
                cmp('PrQuestReport', M.pr_quest_report(npc, q, exp, vit, PG.XP_RATE * base, base, ents, lv, sp), b)
            elif c == 'PdAreaEventCreate':
                inst, own, sk, _, x, y = struct.unpack_from('<IIQIHH', b, 4)
                cmp(c, M.pd_area_event_create(inst, own, sk, x, y), b)
            elif c == 'PdAreaEventMove':
                inst, _, n, x, y = struct.unpack_from('<IIIII', b, 4)
                cmp(c, M.pd_area_event_move(inst, n, x, y), b)
            elif c == 'PdVehicleAcquired':
                cmp(c, M.pd_vehicle_acquired(*struct.unpack_from('<II', b, 5)), b)
            elif c == 'PrSchoolSkillLearn':
                sk, lv = struct.unpack_from('<IB', b, 28); used = struct.unpack_from('<I', b, 37)[0]
                cmp(c, M.pr_school_skill_learn(sk, lv, used), b)
            elif c == 'PdQuestUpdateMission':
                cmp(c, M.pd_quest_update_mission(*struct.unpack_from('<IIxxxxII', b, 4)), b)
            elif c == 'PrShopBuy' and len(b) > 25:
                item = struct.unpack_from('<I', b, 9)[0]; cnt = M.read_vint(b, 13)[0]
                slot = struct.unpack_from('<H', b, 35)[0]
                cmp(c, M.pr_shop_buy(item, cnt, [M.inv_set(slot, item, cnt), M.inv_money(-200)]), b)
            elif c == 'PrShopSell' and len(b) > 29:
                slot = struct.unpack_from('<H', b, 29)[0]; n, q = M.read_vint(b, 31)
                money = M.read_vint(b, q + 1)[0]; item = struct.unpack_from('<I', b, -5)[0]
                cmp(c, M.pr_shop_sell([M.inv_remove(slot, n), M.inv_money(money)], item, n), b)
            elif c == 'PrShopRebuy':
                item = struct.unpack_from('<I', b, 9)[0]; cnt = M.read_vint(b, 13)[0]
                slot = struct.unpack_from('<H', b, 35)[0]
                cmp(c, M.pr_shop_rebuy(item, cnt, [M.inv_set(slot, item, cnt), M.inv_money(-75)]), b)
    print('  rebuilt captured packets: same %d, different %d' % (same, diff))
    ok = diff == 0 and same >= 60
    gen = [('PdChangeLevel', M.pd_change_level(205, 4000000, 480, 240, level=4, skill_points=1), 'level-up'),
           ('PdChangeLevel', M.pd_change_level(100, 4000000, 160, 80), 'kill'),
           ('PdItemSpawn', M.pd_item_spawn(0x60100001, 202010004, 0, 899, 300, 1400), 'item'),
           ('PdItemSpawn', M.pd_item_spawn(0x60100002, 0, 7, 899, 300, 1400), 'money'),
           ('PdStatArchive', M.pd_stat_archive_inv(899, [M.inv_set(1001, 202010004, 2)]), 'inv set'),
           ('PdStatArchive', M.pd_stat_archive_inv(899, [M.inv_money(9)]), 'inv money'),
           ('PrItemGet', M.pr_item_get(899, item=202010004), 'item'),
           ('PrItemGet', M.pr_item_get(899, money=9), 'money'),
           ('PrShopBuy', M.pr_shop_buy(203010001, 5, [M.inv_set(406, 203010001, 5), M.inv_money(-200)]), 'buy'),
           ('PrShopBuy', wire.msg('PrShopBuy', bytes(21)), 'buy failure'),
           ('PrShopSell', M.pr_shop_sell([M.inv_remove(406, 5), M.inv_money(50)], 203010001, 5), 'sell'),
           ('PrShopSell', wire.msg('PrShopSell', bytes(25)), 'sell failure'),
           ('PrShopRebuy', M.pr_shop_rebuy(203010001, 5, [M.inv_set(406, 203010001, 5), M.inv_money(-50)]), 'rebuy'),
           ('PdQuestUpdateMission', M.pd_quest_update_mission(18, 0, 0, 1), 'kill mission'),
           ('PrReactorTrigger', M.pr_reactor_trigger(899, 0x70105054), 'reactor'),
           ('PdReactorRemovedNotify', M.pd_reactor_removed(0x70105054), 'reactor'),
           ('PdItemGet', M.pd_item_get(231003900), 'reactor give')]
    for cls, b, label in gen:
        ok = check(emu, cls, b, '%s(%s)' % (cls, label)) and ok
    xp = [PG.need_xp(l) for l in (2, 3, 4, 5, 6)]
    adds = [PG.add_xp(3, 1525, 480), PG.add_xp(4, 1931, 3360)]
    kills = [PG.mob_xp(1, 3), PG.mob_xp(3, 4), PG.mob_xp(1, 2), PG.mob_xp(3, 6)]
    fok = xp[1] == 1800 and xp[2] + xp[3] == 4870 and adds == [(4, 205, 1), (6, 421, 2)] and \
        kills == [(160, 80), (214, 107), (178, 89), (166, 83)]
    print('  need_xp L2-6 %s, level-ups %s, kill EXP %s -> %s' % (xp, adds, kills, 'OK' if fok else 'FAIL'))
    OK = OK and ok and fok


def part7(emu):
    """monster AI builders vs every captured T1 packet: idle moves, approach, state; approach target == the player's
    last PuChaPosNotify position; idle speed == b21 x 4 and run speed == b22 x 4 of the monster type."""
    global OK
    print('\n== 7. monster AI packets vs T1 captures')
    prof = ProfileT1()
    root = os.path.join(HERE, '..', '..', 'analysis', 'net')
    same = diff = tgt_ok = tgt_n = spd_ok = spd_n = 0
    import appear_gen_check as AG
    for f in [os.path.join(d, 'events.jsonl') for d in AG.baseline_sessions()]:      # baseline captures only
        mid, ppos = {}, None
        for l in open(f, encoding='utf-8'):
            e = json.loads(l)
            if e.get('ev') != 'pkt':
                continue
            b = bytes.fromhex(e['hex']); c = e['cls']
            if c == 'PcMonsterAppear' and len(b) > 12:
                mid[struct.unpack_from('<I', b, 4)[0]] = struct.unpack_from('<I', b, 8)[0]
            elif c == 'PuChaPosNotify' and len(b) >= 21:
                ppos = M.pu_cha_pos(b)
            elif c == 'PdIntelIdlePathMove':
                inst, x0, y0, x1, y1, _, sp = struct.unpack_from('<IHHHHIf', b, 4)
                pred = M.pd_intel_idle_path_move(inst, x0, y0, x1, y1, sp)
                same, diff = (same + 1, diff) if pred == b else (same, diff + 1)
                w = prof.monster_speed.get(mid.get(inst), (None, None))[0]
                if w:
                    spd_n += 1; spd_ok += abs(w - sp) < 1e-3
            elif c == 'PcIntelMoveApproach':
                inst, _, x0, y0, t, _, _, x1, y1, rg, sp = struct.unpack_from('<IIHHIIIHHff', b, 4)
                pred = M.pc_intel_move_approach(inst, x0, y0, t, x1, y1, sp, rg)
                same, diff = (same + 1, diff) if pred == b else (same, diff + 1)
                r = prof.monster_speed.get(mid.get(inst), (None, None))[1]
                if r:
                    spd_n += 1; spd_ok += abs(r - sp) < 1e-3
                if ppos and t == 899 or ppos and t == 1509:
                    tgt_n += 1; tgt_ok += abs(ppos[0] - x1) <= 1 and abs(ppos[1] - y1) <= 1
            elif c == 'PdIntelChangeState':
                inst, st, z, t, z2 = struct.unpack_from('<IIIII', b, 4)
                if z == 0 and z2 == 0:
                    pred = M.pd_intel_change_state(inst, st, t)
                    same, diff = (same + 1, diff) if pred == b else (same, diff + 1)
    print('  rebuilt AI packets: same %d, different %d; speeds match monster table %d/%d; approach target == player pos %d/%d'
          % (same, diff, spd_ok, spd_n, tgt_ok, tgt_n))
    ok = diff == 0 and same > 2000 and spd_ok == spd_n
    for cls, b in (('PdIntelIdlePathMove', M.pd_intel_idle_path_move(0x70104001, 100, 200, 120, 210, 3.3)),
                   ('PcIntelMoveApproach', M.pc_intel_move_approach(0x70104001, 100, 200, 899, 110, 205, 6.6)),
                   ('PdIntelChangeState', M.pd_intel_change_state(0x70104001, 5, 899))):
        ok = check(emu, cls, b, cls + ' (gen)') and ok
    OK = OK and ok


def part8(emu):
    """NPC dialog for every NPC of every map snapshot (captured -> Korean text + use count -1, else built from the Korean
    NpcTable b11 'start'): original reader decode, no Thai characters left, use count -1."""
    global OK
    print('\n== 8. NPC dialog responses (all snapshot NPCs)')
    prof = ProfileT1(entry_batch='zone')
    n = gen = thai = cnt = 0
    for m, z in sorted(prof.zones.items()):
        for e in z['entities']:
            if e['kind'] != 'npc':
                continue
            b, src, nid = prof.npc_response(e['inst'])
            n += 1; gen += src.startswith('gen')
            L = struct.unpack_from('<I', b, 26)[0]
            thai += any(0x0e00 <= (b[k] | b[k + 1] << 8) <= 0x0e7f for k in range(30, 30 + 2 * L, 2))
            cnt += struct.unpack_from('<i', b, 12)[0] != -1
            log, used = emu.run_object(b)
            ok = used == len(b)
            if not ok:
                print('  BAD 0x%08X %s %s used %d/%d' % (e['inst'], nid, src, used, len(b)))
            OK = OK and ok
    ok = thai == 0 and cnt == 0
    OK = OK and ok
    for svc, cls, b in ((14, 'PdOnOpenPostBox', wire.msg('PdOnOpenPostBox', b'\0' * 8)),
                        (2, 'PdInvokeGameService', wire.msg('PdInvokeGameService', struct.pack('<II', 2, 0x70102001), b'\0' * 16))):
        check(emu, cls, b, '%s (service %d, gen)' % (cls, svc))
    print('  NPC responses %d (built %d): decode OK, Thai main text %d, use count != -1 %d -> %s' % (n, gen, thai, cnt, 'OK' if ok else 'FAIL'))


def part9(emu):
    """equipment / inventory move (client static analysis): inventory fixture invariants, ItemClass -> worn slot rule vs
    the replayed character's worn items, move scenarios, and PrInvenMove decoded by the original reader."""
    global OK
    import inventory as INV
    print('\n== 9. equipment / inventory move')
    inv = INV.Inventory()
    ok = inv.job == 31 and len([k for k in inv.slots if k < 30]) == 13
    worn_ok = sum(1 for k, e in inv.slots.items() if k < 30 and k in INV.equip_slots(e[0]))
    print('  worn items %d, ItemClass/overlay -> EquipSlotType rule matches %d' % (len([k for k in inv.slots if k < 30]), worn_ok))
    ok = ok and worn_ok == 13
    cases = [((9, 200, -1), True, 'unequip upper armor -> empty bag slot'),
             ((200, 9, -1), True, 'equip it back'),
             ((16, 201, -1), True, 'unequip weapon'),
             ((201, 9, -1), False, 'weapon into the upper slot'),
             ((201, 16, -1), True, 'weapon back to mainHand'),
             ((16, 201, -1), True, 'unequip weapon again'),
             ((16, 201, -1), True, 'equip, client form [empty worn][bag]'),
             ((401, 9, -1), False, 'potion into a worn slot'),
             ((9, 400, -1), False, 'armor into the consume bag'),
             ((401, 406, 4), True, 'split 4 potions'),
             ((406, 401, -1), True, 'stack them back (swap of the two stacks)'),
             ((20, 9, -1), False, 'overlay upper into the real upper slot'),
             ((500, 9, -1), False, 'empty / invalid source')]
    for (f, t, n), want, label in cases:
        ent, ia, ib, why = inv.move(f, t, n, 1)
        good = (ent is not None) == want
        ok = ok and good
        print('  %-40s %3d -> %3d n %2d : %s%s' % (label, f, t, n, 'applied' if ent else 'rejected', '' if good else '  <-- UNEXPECTED'))
        if ent:
            b = M.pr_inven_move([ent])
            ok = check(emu, 'PrInvenMove', b, 'PrInvenMove(%d->%d)' % (f, t)) and ok
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def _capture_records(sessions):
    """every [u8 kind 3|7][u16 slot][equipment record with durability] in the S2C packets of the sessions
    -> list of (session, t, cls, kind, slot, record bytes, packet bytes)."""
    import inventory as INV
    out = []
    for sess in sessions:
        for l in open(os.path.join(HERE, '..', '..', 'analysis', 'net', sess, 'events.jsonl'), encoding='utf-8'):
            if '"pkt"' not in l:
                continue
            e = json.loads(l)
            if e['dir'] != 'S2C':
                continue
            b = bytes.fromhex(e['hex'])
            for p in range(4, len(b) - 9):
                if b[p] not in (3, 7) or not b[p + 3] & 5 == 5:
                    continue
                if struct.unpack_from('<I', b, p + 4)[0] // 1000000 != 201:
                    continue
                r = INV.parse_record(b[p + 3:])
                if r['dur'] is None or r['end'] is None:
                    continue
                out.append((sess, e['t'], e['cls'], b[p], struct.unpack_from('<H', b, p + 1)[0], b[p + 3:p + 3 + r['end']], b))
    return out


def part10(emu):
    """durability / repair (analysis/reports/durability-repair.md): record parser on every captured equipment record,
    T1-4 PrRepair and T2 kind 7 rebuilt byte for byte from the records they changed, the client repair cost formula vs
    the captured cost, server handlers (PqRepair types, loss roll, --dur-set) answers decoded by the original reader."""
    global OK
    import types
    import inventory as INV
    print('\n== 10. durability / repair')
    ok = True
    T14, T2D = 'T1-20260930-125822', 'T2-20260929-031832'
    recs = _capture_records(['T1-20260929-221218', T14, 'T2-20260928-205605', T2D, 'T2-20260929-191400', 'T2-20260929-200603'])
    bad = [(s, t, it) for s, t, c, k, sl, rec, _ in recs for it in [INV.parse_record(rec)['item']]
           if not 0 <= INV.parse_record(rec)['dur'] <= INV.max_durability(it)]
    print('  captured equipment records with durability: %d (kind 7: %d), durability <= ItemTable b52 max: %d/%d'
          % (len(recs), sum(1 for r in recs if r[3] == 7), len(recs) - len(bad), len(recs)))
    ok = ok and recs and not bad
    # T1-4 repair: the PrChaSelect record of slot 16 (durability 29) -> repair -> the captured PrRepair, byte for byte
    ev = [json.loads(l) for l in open(os.path.join(HERE, '..', '..', 'analysis', 'net', T14, 'events.jsonl'), encoding='utf-8')
          if '"PrChaSelect"' in l or '"PqRepair"' in l or '"PrRepair"' in l]
    sel = bytes.fromhex([e for e in ev if e['cls'] == 'PrChaSelect' and e['t'] < 629066][-1]['hex'])
    i = sel.find(struct.pack('<I', 201526001)) - 1
    rec16 = sel[i:i + INV.parse_record(sel[i:])['end']]
    preq = bytes.fromhex(next(e['hex'] for e in ev if e['cls'] == 'PqRepair'))
    pcap = bytes.fromhex(next(e['hex'] for e in ev if e['cls'] == 'PrRepair'))
    inv = INV.Inventory()
    inv.records[16] = rec16
    cost, why = INV.repair_cost(rec16)
    ents, total, skipped = inv.repair([16])
    same = M.pr_repair(ents) == pcap
    print('  T1-4 slot 16 %d durability %s -> cost %s (captured -9), PrRepair rebuilt %s'
          % (INV.parse_record(rec16)['item'], INV.parse_record(rec16)['dur'], cost, 'IDENTICAL' if same else 'DIFFERENT'))
    ok = ok and same and cost == 9 and preq[4:12] == struct.pack('<II', 4, 16)
    # T2 loss: the login kind 3 records of slots 9 / 10 (durability 30) -> wear 1 each -> the captured kind 7 packet
    t2 = [r for r in recs if r[0] == T2D]
    k7 = [r for r in t2 if r[3] == 7]
    inv2 = INV.Inventory()
    for s, t, c, k, sl, rec, _ in t2:
        if k == 3 and t < k7[0][1]:
            inv2.records[sl] = rec
    pd = M.pd_stat_archive_inv(0x10000001, [inv2.wear(r[4]) for r in k7])
    same = pd == k7[0][6]
    print('  T2 %s t=%d kind 7 slots %s 30 -> 29: PdStatArchive rebuilt %s' % (T2D, k7[0][1], [r[4] for r in k7],
                                                                           'IDENTICAL' if same else 'DIFFERENT'))
    ok = ok and same
    # cost formula over the replayed character's worn items and the client's float behaviour
    inv3 = INV.Inventory()
    for s in sorted(x for x in inv3.records if inv3.durability(x)):
        it = inv3.slots[s][0]
        costs = [INV.repair_cost(INV.with_durability(inv3.records[s], d)) for d in (0, 15, 29, 30)]
        print('  slot %2d %d value %s grade %s: cost at dur 0/15/29/30 = %s' % (
            s, it, INV.item_value(it)[0], INV.preset_grade(INV.parse_record(inv3.records[s])['preset']) or 1,
            [c for c, _ in costs]))
        ok = ok and all(w is None for _, w in costs) and costs[3][0] == 0 and costs[0][0] >= costs[1][0] >= costs[2][0] >= 1
    # server handlers on a stub connection (no socket)
    args = types.SimpleNamespace(durability_loss='gameconst', durability_loss_scale=1000.0, dur_set={16: 20, 9: 25},
                                 stat_cfg=None, exp_set=None, game_port=None, port=PORT, public_host='127.0.0.1',
                                 no_save=True, autosave_s=0)
    sh = ep_server.Shared(args, ProfileT1(), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent = sh, sh.profile, args, 0, []
    conn.log = lambda m: sent.append(('LOG', None, m))
    conn.send = lambda n, b, src, quiet=False: sent.append((n, b, src))
    conn._dur_sync()
    conn.on_PqRepair(wire.msg('PqRepair', struct.pack('<II', 4, 16)))
    conn.on_PqRepair(wire.msg('PqRepair', struct.pack('<II', 4, 16)))            # already repaired -> no answer
    conn._durability_loss('durabilityLossChanceAtk', (16,), 'hit dealt')          # p = 5 (scaled) -> always
    conn.player_hit_taken()
    conn.on_PqRepair(wire.msg('PqRepair', struct.pack('<II', 5, 0)))
    conn.on_PqRepair(wire.msg('PqRepair', struct.pack('<II', 6, 0)))             # UNKNOWN type -> no answer
    pkts = [(n, b, s) for n, b, s in sent if n != 'LOG']
    for n, b, s in pkts:
        ok = check(emu, n, b, '%s %s' % (n, s[:60])) and ok
    want = ['PdStatArchive', 'PrRepair', 'PdStatArchive', 'PdStatArchive', 'PrRepair']
    got = [n for n, _, _ in pkts]
    print('  stub sequence %s (want %s); armor/weapon after repair-all: %s' % (
        got, want, {s: sh.inv.durability(s) for s in (9, 10, 12, 16)}))
    ok = ok and got == want and all(sh.inv.durability(s)[0] == sh.inv.durability(s)[1] for s in (9, 10, 12, 16))
    logs = [m for n, _, m in sent if n == 'LOG']
    ok = ok and any('nothing to repair' in m for m in logs) and any('type 6' in m and 'UNKNOWN' in m for m in logs)
    # area skill instance removed even after a map change (zone generation moved on), exactly once
    conn.closed, conn.area_events, conn.zone_gen, sent[:] = False, {0x7fff00aa}, 7, []
    conn._area_remove(0x7fff00aa, 'map change'); conn._area_remove(0x7fff00aa, 'life 1.66 s')
    rm = [b for n, b, _ in sent if n == 'PcZoRemove']
    ok = check(emu, 'PcZoRemove', rm[0], 'PcZoRemove(area, after map change)') and len(rm) == 1 and ok
    # quest item drops count the bags only (T1-1 quest 21: 4 drops, one never picked up)
    conn.sh.quests = {21: [0]}
    conn.sh.ground = {1: dict(item=231002100, count=1, money=0), 2: dict(item=231002100, count=1, money=0)}
    conn.sh.inv.add(231002100, 2)
    full_with_ground = conn._mission_full(21, 231002100)
    conn.sh.inv.add(231002100, 1)
    print('  area remove after map change: %d PcZoRemove; quest 21 mission full with 2 in bag + 2 on ground: %s, with 3 in bag: %s'
          % (len(rm), full_with_ground, conn._mission_full(21, 231002100)))
    ok = ok and not full_with_ground and conn._mission_full(21, 231002100)
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part11(emu):
    """server-owned character state (char_store.py): PrChaSelect / PrChaList serialized from the state - the template
    state rebuilds the captured packets byte for byte; a changed state (level, EXP, money, items incl. new equipment,
    quests, quick slots, skills) is decoded by the ORIGINAL reader and walks back to the same values; save -> load
    round trip in a temporary directory; relog through the server handlers keeps the state."""
    global OK
    import tempfile, types, shutil
    import char_store as CS, inventory as INV
    print('\n== 11. server-owned character state / persistence')
    ok = True
    prof = ProfileT1(entry_batch='zone')
    cap_sel, cap_list = prof.reply('PrChaSelect'), prof.reply('PrChaList')
    d0 = CS.default_state()
    same_sel = CS.serialize_chaselect(CS.template()['segments'], CS.chaselect_state(d0)) == cap_sel
    same_list = CS.serialize_chalist(cap_list, d0) == cap_list
    print('  template state -> PrChaSelect %s, PrChaList %s (captured T1-1 bytes)' % (
        'IDENTICAL' if same_sel else 'DIFFERENT', 'IDENTICAL' if same_list else 'DIFFERENT'))
    ok = ok and same_sel and same_list
    tmp = tempfile.mkdtemp(prefix='ep-save-')
    try:
        args = types.SimpleNamespace(save_dir=tmp, no_save=False, autosave_s=0, exp_set=None, dur_set={}, stat_cfg=None,
                                     durability_loss='off', game_port=None, port=PORT, public_host='127.0.0.1')
        sh = ep_server.Shared(args, prof, lambda m: None)
        sh.level, sh.player_exp, sh.skill_points, sh.hp, sh.mp = 4, 77, 2, 300, 50
        sh.skills[2160003] = 3
        sh.inv.money_delta(1234)
        sh.inv.add(201012001, 1)                    # new equipment -> generated record with durability
        sh.inv.add(203010101, 5)                    # stack onto the potions
        sh.inv.move(16, 205, -1, 4)                 # unequip the weapon
        sh.quests[19] = [2, 0, 0, 0, 0]; sh.quests.pop(18, None); sh.completed.add(18)
        sh.quickslots[3] = [2, 203010101]; sh.vehicles.add(24000710); sh.saved_map = 258
        b = sh.chaselect()
        ok = check(emu, 'PrChaSelect', b, 'PrChaSelect(changed state)') and ok
        st = CS.chaselect_state(sh.to_save())
        vals = {n: v for n, _, _, v in CS.walk(b[4:], [len(r) for r in st['records']])}
        want = dict(level=4, exp=77, hp=300, mp=50, money=82 + 1234, name='HINAnyan')
        got = {k: vals[k] for k in want}
        recs = {CS.slot_of(i): r for i, r in enumerate(vals['records'])}
        new_eq = [s2 for s2, r in recs.items() if len(r) > 1 and INV.parse_record(r)['item'] == 201012001]
        good = (got == want and vals['sp_pair'][1] == 2 and (2160003, 3) in vals['skills']
                and dict(vals['active_quests']).get(19) == [2, 0, 0, 0, 0] and 18 in vals['completed_quests']
                and vals['quickslots'][3] == (2, 203010101) and recs[16] == b'\x00'
                and new_eq and INV.parse_record(recs[new_eq[0]])['dur'] == 30)
        print('  changed state read back from the serialized bytes: %s, sp %s, quest 19 %s, 18 done %s, quickslot 3 %s, '
              'weapon slot empty %s, new equipment slot %s dur %s -> %s' % (
                  got, vals['sp_pair'][1], dict(vals['active_quests']).get(19), 18 in vals['completed_quests'],
                  vals['quickslots'][3], recs[16] == b'\x00', new_eq, new_eq and INV.parse_record(recs[new_eq[0]])['dur'],
                  'OK' if good else 'MISMATCH'))
        ok = ok and good
        lst = CS.serialize_chalist(cap_list, sh.to_save())
        ok = check(emu, 'PrChaList', lst, 'PrChaList(changed state)') and ok
        sh.save('selftest')
        sh2 = ep_server.Shared(args, prof, lambda m: None)
        same = sh2.chaselect() == b and sh2.saved_map == 258 and sh2.vehicles == {24000710}
        print('  save -> new server process state -> PrChaSelect %s, map %s, vehicles %s' % (
            'IDENTICAL' if same else 'DIFFERENT', sh2.saved_map, sorted(sh2.vehicles)))
        ok = ok and same
        # relog through the handlers: PqChaSelect answer = the state; zone entry -> saved map + PdVehicleAcquired
        conn = ep_server.Conn.__new__(ep_server.Conn)
        conn.sh, conn.p, conn.args, conn.id, sent = sh2, prof, args, 0, []
        conn.log = lambda m: sent.append(('LOG', None, m))
        conn.send = lambda n, bb, src, quiet=False: sent.append((n, bb, src))
        conn.sh.issue = lambda kind, cid: b'\0' * 32
        sh2.saved_pos = (56.73, 61.33, -0.81)        # T1-1 relog: last PuChaPosNotify -> relog position
        conn.on_PqChaSelect(wire.msg('PqChaSelect', b'\0' * 4))
        sel = [bb for n, bb, _ in sent if n == 'PrChaSelect']
        mz, src = conn._entry_move_zone()
        good = sel and sel[0] == b and prof.zone_map(mz) == '258' and \
            [round(v, 2) for v in struct.unpack_from('<3f', mz, 36)] == [56.73, 61.33, -0.81]
        print('  relog: PrChaSelect from the saved state %s, entry PdChaMoveZone map %s (%s)' % (
            'IDENTICAL' if sel and sel[0] == b else 'DIFFERENT', prof.zone_map(mz), src))
        ok = check(emu, 'PdChaMoveZone', mz, 'PdChaMoveZone(saved map)') and good and ok
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part12(emu):
    """world state -> packets (analysis/reports/appear-generation.md): PdChaMoveZone and PdNpcAppear serialized from
    game data, byte-compared with every T1 capture and read by the original reader."""
    global OK
    import world_state as W, appear_gen_check as AG
    print('\n== 12. world state -> PdChaMoveZone / PdNpcAppear (game data, not replay)')
    ok = True
    mz, bad = AG.check_move_zone()
    known = [r for r in mz if not r['identical'] and r['kind'] == 'entry' and [d['off'] for d in r['diff']] == [57, 61]]
    print('  PdChaMoveZone: %d T1 captures, %d byte-identical, %d differ (known: T1-2 entry tail 01..01 UNKNOWN: %d)'
          % (len(mz), len(mz) - bad, bad, len(known)))
    ok = ok and bad == len(known) == 1
    npc, sm = AG.check_npcs(W.World(monster_slots=AG.captured_monster_counts()))
    print('  PdNpcAppear (7 captured maps, 4 snapshot files): %s' % sm)
    ok = ok and sm == dict(identical=88, differ=3, capture_only=1, generated_only=0) and         all(r.get('path_id') == 'JeffPatrol' for r in npc if r['result'] == 'differ')
    # the server's whole entry batch with generated NPCs == the pure capture replay, byte for byte (7 maps)
    gen, cap = ProfileT1(entry_batch='zone', appear_gen=('npc',)), ProfileT1(entry_batch='zone', appear_gen=())
    for m in sorted(gen.zones):
        a, b = gen.entry_batch(m), cap.entry_batch(m)
        srcs = collections.Counter(src.split('(')[0] for c, _, src in gen.entry_batch_src(m) if c == 'PdNpcAppear')
        same = a == b
        ok = ok and same
        print('  map %s entry batch (%d packets, NPC sources %s) %s the capture replay' % (m, len(a), dict(srcs), 'IDENTICAL to' if same else 'DIFFERENT from'))
    # PdChaMoveZone built from state == captured (T1-1 relog c5: map 258, 62 B entry form)
    rel = gen.build_move_zone(258, entry=True, pos=(56.73, 61.33, -0.81))[0]
    cap5 = bytes.fromhex(gen.fx.packets(5, 'PdChaMoveZone')[0]['hex'])
    same = struct.unpack_from('<3f', cap5, 36) == struct.unpack_from('<3f', rel, 36) and rel == cap5
    print('  relog entry PdChaMoveZone (map 258, 62 B) vs T1-1 c5 capture: %s' % ('IDENTICAL' if same else 'pos-rounded / DIFFERENT'))
    for m in sorted(gen.zones):
        for entry in (False, True):
            ok = check(emu, 'PdChaMoveZone', gen.build_move_zone(int(m), entry=entry)[0], 'PdChaMoveZone(map %s %s)' % (m, 'entry' if entry else 'portal')) and ok
    # uncaptured map (off by default, test option): 513 Skylight Harbor
    off = gen.enterable(513)
    un = ProfileT1(entry_batch='zone', uncaptured_maps=True, appear_gen=('npc',))
    batch = un.entry_batch_src(513)
    mz513, how = un.build_move_zone(513, entry=True)
    print('  uncaptured map 513: enterable default %s / --uncaptured-maps %s, %d generated PdNpcAppear, entry %s %s' % (
        off, un.enterable(513), len(batch), [round(v, 2) for v in struct.unpack_from('<3f', mz513, 36)], how))
    ok = ok and not off and un.enterable(513) and len(batch) == 29 and all(c == 'PdNpcAppear' for c, _, _ in batch)
    ok = check(emu, 'PdChaMoveZone', mz513, 'PdChaMoveZone(map 513 entry)') and ok
    for c, b, src in batch[:3] + batch[-1:]:
        ok = check(emu, 'PdNpcAppear', b, 'PdNpcAppear(513 %s)' % src.split('(')[1].split(',')[0]) and ok
    for c, b, src in batch:
        inst = struct.unpack_from('<I', b, 4)[0]
        r = un.npc_response(inst)
        if not r or un.npc_table_id(inst) != struct.unpack_from('<I', b, 8)[0]:
            print('  513 NPC 0x%08X: no dialog / table id' % inst); ok = False
    r = un.npc_response(struct.unpack_from('<I', batch[0][1], 4)[0])
    ok = check(emu, 'PdNpcInteractResponse', r[0], 'PdNpcInteractResponse(513 %d)' % r[2]) and ok
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part13(emu):
    """Portal Appear from the world state (analysis/reports/appear-generation.md 4): byte comparison with every captured
    PdPortalAppear, captured portal moves rebuilt from the world state, original reader, uncaptured map 513 routing."""
    global OK
    import world_state as W, appear_gen_check as AG
    print('\n== 13. world state -> PdPortalAppear / portal routing (game data, not replay)')
    ok = True
    world = W.World(monster_slots=AG.captured_monster_counts())
    rows, sm, dest = AG.check_portals(world)
    print('  PdPortalAppear (7 captured maps, 4 snapshot files): %s' % sm)
    print('  captured portal moves: %d/%d destinations = map file targetMapId' % (sum(d['match'] for d in dest), len(dest)))
    ok = ok and sm == dict(identical=27, differ=0, capture_only=0, generated_only=0) and all(d['match'] for d in dest)
    gen, cap = ProfileT1(entry_batch='zone', appear_gen=('npc', 'portal')), ProfileT1(entry_batch='zone', appear_gen=())
    for m in sorted(gen.zones):
        a, b = gen.entry_batch(m), cap.entry_batch(m)
        srcs = collections.Counter('%s:%s' % (c[2:-6], src.split('(')[0]) for c, _, src in gen.entry_batch_src(m) if c in ('PdNpcAppear', 'PdPortalAppear'))
        ok = ok and a == b
        print('  map %s entry batch (%d packets, %s) %s the capture replay' % (m, len(a), dict(srcs), 'IDENTICAL to' if a == b else 'DIFFERENT from'))
    # every captured portal move rebuilt from the world state (destination, captured arrival); field2 = this server's
    # zone creation tick of the destination (World.zone_tick, <= the server tick), not the captured T1 value
    same = f2 = 0
    f2_ok = True
    for inst, pr in gen.portals.items():
        wp = gen.world.portal(inst)
        built = gen.build_move_zone(wp.target_map, (inst >> 12) & 0xffff)[0] if wp else None
        capb = gen.portal_move(inst)
        if built is not None and built == capb:
            same += 1
        elif built is not None and len(built) == len(capb) and built[:24] + built[28:] == capb[:24] + capb[28:]:
            f2 += 1
            sent = struct.unpack_from('<I', built, 24)[0]
            f2_ok = f2_ok and sent == gen.world.zone_tick(wp.target_map) and sent <= wire.server_tick_ms()
            print('  portal 0x%08X: only field2 (+24) differs: capture %d (T1 server tick), sent %d (zone tick of map %d)' % (
                inst, struct.unpack_from('<I', capb, 24)[0], sent, wp.target_map))
        else:
            print('  portal 0x%08X: built PdChaMoveZone differs from the capture' % inst)
    print('  captured portal moves rebuilt from the world state: %d/%d IDENTICAL, %d field2 only (= zone tick <= server tick: %s)' % (
        same, len(gen.portals), f2, f2_ok))
    ok = ok and same + f2 == len(gen.portals) and f2_ok
    for m in (257, 263):
        for c, b, src in gen.world.map(m).portal_appears():
            ok = check(emu, 'PdPortalAppear', b, 'PdPortalAppear(%d %s)' % (m, src.split('-> ')[1].split(',')[0])) and ok
    # uncaptured map 513: 29 NPCs + 5 portals; portal 0 -> 518 (uncaptured) routed only with --uncaptured-maps
    un = ProfileT1(entry_batch='zone', uncaptured_maps=True, appear_gen=('npc', 'portal'))
    batch = un.entry_batch_src(513)
    kinds = collections.Counter(c for c, _, _ in batch)
    print('  uncaptured map 513: %s' % dict(kinds))
    ok = ok and kinds == {'PdNpcAppear': 29, 'PdPortalAppear': 5}       # breakables come with the reactor kind
    for c, b, src in batch:
        if c == 'PdPortalAppear':
            ok = check(emu, c, b, 'PdPortalAppear(513 %s)' % src.split('-> ')[1].split(',')[0]) and ok
    for prof, label in ((gen, 'default'), (un, '--uncaptured-maps')):
        conn = ep_server.Conn.__new__(ep_server.Conn)
        sent = []
        conn.p, conn.args, conn.id, conn.area_events, conn.cur_map = prof, type('A', (), {'portal_general': True})(), 0, {}, '513'
        conn.sh = type('S', (), {'mark': lambda *a: None})()
        conn.log = lambda m: sent.append(('LOG', None, m))
        conn.send = lambda n, bb, src, quiet=False: sent.append((n, bb, src))
        conn.on_PuEnterPortal(wire.msg('PuEnterPortal', struct.pack('<I', 0x7020101D)))
        mz = [bb for n, bb, _ in sent if n == 'PdChaMoveZone']
        print('  513 portal 0x7020101D (n2:6) %s: %s' % (label, ('PdChaMoveZone map %s %s' % (prof.zone_map(mz[0]), [x for n, _, x in sent if n == 'PdChaMoveZone'][0])) if mz else sent[-1][2]))
        if label == 'default':
            ok = ok and not mz
        else:
            ok = ok and bool(mz) and prof.zone_map(mz[0]) == '518' and check(emu, 'PdChaMoveZone', mz[0], 'PdChaMoveZone(513 -> 518)')
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part14(emu):
    """Reactor Appear from the world state (analysis/reports/appear-generation.md 7): byte comparison with every captured
    PdReactorAppear (clock = input), clock relation to PrSyncTick, entry batches, original reader, world reactors in the
    trigger / respawn path, uncaptured map 513."""
    global OK
    import world_state as W, appear_gen_check as AG
    print('\n== 14. world state -> PdReactorAppear (game data, not replay)')
    ok = True
    world = W.World(monster_slots=AG.captured_monster_counts())
    rows, sm = AG.check_reactors(world)
    print('  PdReactorAppear (clock given as input): %s' % sm)
    ok = ok and sm == dict(identical=164, differ=0, capture_only=0, generated_only=0)
    for c in AG.check_reactor_clock():
        print('  %s: reactor clock vs PrSyncTick high dword: max gap %d ms over %d appears' % (c['session'], c['max_gap_ms'], c['reactors']))
        ok = ok and c['max_gap_ms'] < 100
    ours = struct.unpack_from('<II', M.pr_sync_tick(), 4)[1]
    rc = W.server_clock_hi()
    print('  this server: PrSyncTick high dword %d, generated reactor clock %d (same server tick)' % (ours, rc))
    ok = ok and 0 <= rc - ours < 100
    # server clock as the client reads it (collision-k-vs-t1.md 15장): PrSyncTick [echo][server tick], field2 = zone
    # creation tick, client world time (K 0x790a3f) = field2 + (now - tick - rtt/2) must not lie in the future
    pq = struct.pack('<II', wire.class_hash('PqSyncTick'), 609586568)
    r1 = M.pr_sync_tick(M.pq_sync_client_tick(pq)); time.sleep(0.02); r2 = M.pr_sync_tick(M.pq_sync_client_tick(pq))
    lo1, hi1 = struct.unpack_from('<II', r1, 4); lo2, hi2 = struct.unpack_from('<II', r2, 4)
    zw = W.World()
    f2 = zw.zone_tick(259); time.sleep(0.02); f2b = zw.zone_tick(259); tick = wire.server_tick_ms()
    client_now, rtt = 609586568 + 30, 30                      # the client's frame clock when the answer arrives
    off = (client_now - hi1 - rtt // 2) & 0xffffffff
    world = (f2 + off) & 0xffffffff
    frame = (client_now + (tick - hi1)) & 0xffffffff          # the client frame clock when the zone is entered
    ahead = ((world - frame + 2 ** 31) & 0xffffffff) - 2 ** 31
    c_ok = lo1 == 609586568 and hi2 >= hi1 and f2 == f2b and f2 <= tick and ahead <= 0
    print('  clock: PrSyncTick low %d (echo %s) high %d -> %d (monotonic %s); zone 259 field2 %d (stable %s) <= tick %d; '
          'client world time - frame clock = %d ms (not in the future: %s)' % (lo1, lo1 == 609586568, hi1, hi2, hi2 >= hi1,
          f2, f2 == f2b, tick, ahead, ahead <= 0))
    ok = ok and c_ok
    gen, cap = ProfileT1(entry_batch='zone', appear_gen=('npc', 'portal', 'reactor')), ProfileT1(entry_batch='zone', appear_gen=())
    mask = lambda bt: [(c, b[:56] + b[60:] if c == 'PdReactorAppear' else b) for c, b in bt]
    for m in sorted(gen.zones):
        a, b = gen.entry_batch(m), cap.entry_batch(m)
        n = sum(1 for c, _, src in gen.entry_batch_src(m) if c == 'PdReactorAppear' and src.startswith('world'))
        same = mask(a) == mask(b)
        ok = ok and same
        print('  map %s entry batch: %d world reactors, %s the capture replay apart from the reactor clock' % (m, n, 'IDENTICAL to' if same else 'DIFFERENT from'))
    for m, picks in ((258, (0, 1)), (261, (54, 55, 57)), (263, (1,))):
        rs = [r for r in gen.world.map(m).reactors.values() if r.index in picks]
        for r in rs:
            ok = check(emu, 'PdReactorAppear', r.appear(), 'PdReactorAppear(%d #%d %d ord %d)' % (m, r.index, r.reactor_id, r.ordinal)) and ok
    zr = gen.zone_reactors(261)
    ok = ok and len(zr) == 58 and all(v['world'] is not None for v in zr.values())
    un = ProfileT1(entry_batch='zone', uncaptured_maps=True, appear_gen=('npc', 'portal', 'reactor'))
    batch = un.entry_batch_src(513)
    kinds = collections.Counter(c for c, _, _ in batch)
    print('  uncaptured map 513: %s; zone_reactors %d (world)' % (dict(kinds), len(un.zone_reactors(513))))
    ok = ok and kinds == {'PdNpcAppear': 29, 'PdPortalAppear': 5, 'PdReactorAppear': 21, 'PdBreakableAppear': 97} and len(un.zone_reactors(513)) == 21
    for c, b, src in [x for x in batch if x[0] == 'PdReactorAppear'][:3]:
        ok = check(emu, c, b, 'PdReactorAppear(513 %s)' % src.split('(reactor ')[1].split(',')[0]) and ok
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part15(emu):
    """Monster Appear from the world state (analysis/reports/appear-generation.md 9) + Rhodon fixes (8): captured
    PcMonsterAppear vs serializer (captured roll as input, HP formula), entry batches, original reader (u8 level >= 32,
    veteran, 92 B), world rolls (determinism, monster-free map), respawn path, 2049 stacked NPCs, hub portals."""
    global OK
    import world_state as W, appear_gen_check as AG
    print('\n== 15. world state -> PcMonsterAppear + Rhodon NPC / hub portals')
    ok = True
    rows, sm = AG.check_monsters()
    print('  PcMonsterAppear (captured roll as input, HP formula): %s' % sm)
    ok = ok and sm == {'identical': 355, 'current HP below max (damaged), else identical': 1, 'short 73 B form (state 6, not generated)': 3,
                       'last u8 = 1 (UNKNOWN), else identical': 1, 'f6 = 1 (UNKNOWN), else identical': 6}
    gen, cap = ProfileT1(entry_batch='zone'), ProfileT1(entry_batch='zone', appear_gen=())
    for m in sorted(gen.zones):
        a = [x for x in gen.entry_batch_src(m)]
        b = cap.entry_batch(m)
        z = gen.zones[m]
        caps = {e['inst']: bytes.fromhex(e['hex']) for e in z['entities'] if e['kind'] == 'monster'}
        gm = [(struct.unpack_from('<I', bb, 4)[0], bb) for c, bb, _ in a if c == 'PcMonsterAppear']
        same = sum(1 for i, bb in gm if caps.get(i) == bb)
        nonmon_same = [(c, bb) for c, bb, _ in a if c not in ('PcMonsterAppear', 'PdReactorAppear')] == \
                      [(c, bb) for c, bb in b if c not in ('PcMonsterAppear', 'PdReactorAppear')]
        zm = gen.zone_monsters(m)
        extra = [i for i, _ in gm if i not in caps]
        npts = len(gen.world._rows[int(m)]['objects']['monster_points'])
        want = npts if gen.world.map(int(m)).single_spawn else len(caps)
        ok = ok and nonmon_same and len(gm) == len(zm) == want and all(v['regen_ms'] and v['max_hp'] for v in zm.values())             and all(zm[i]['world'].source.startswith('world (slot absent') for i in extra)
        print('  map %s: spawn points %d, captured snapshot %d, generated %d (%d byte-identical, %d absent-slot fill), zone_monsters %d, other packets %s'
              % (m, npts, len(caps), len(gm), same, len(extra), len(zm), 'identical' if nonmon_same else 'DIFFERENT'))
    # original reader: veteran, level >= 32 (u8), 92 B (HP < 32), a world-rolled uncaptured monster
    tests = [('veteran 3010007 L9', W.pd_monster_appear(0x70106014, 3010007, 9, W.monster_max_hp(3010007, 9, 2), 175, 197, 2)),
             ('L62 3080026', W.pd_monster_appear(0x70803002, 3080026, 62, W.monster_max_hp(3080026, 62), 400, 400)),
             ('HP 28 (92 B)', W.pd_monster_appear(0x70101004, 3010001, 1, 28, 336, 1455))]
    w1, w2 = W.World(seed=7), W.World(seed=7)
    m515 = w1.map(515)
    tests.append(('515 world roll', list(m515.monsters.values())[0].appear()))
    for lab, bb in tests:
        ok = check(emu, 'PcMonsterAppear', bb, 'PcMonsterAppear(%s)' % lab) and ok
    det = [(x.inst, x.monster_id, x.level) for x in m515.monsters.values()] == [(x.inst, x.monster_id, x.level) for x in w2.map(515).monsters.values()]
    lv_ok = all(W.monster_level_range(x.monster_id, next(c['raw_attrs'] for c in x.point['candidates'] if c['monster_id'] == x.monster_id))[0]
                <= x.level <= W.monster_level_range(x.monster_id, next(c['raw_attrs'] for c in x.point['candidates'] if c['monster_id'] == x.monster_id))[1]
                for x in m515.monsters.values())
    print('  515 (Vacation Beach, uncaptured): %d monsters from %d points, same roll for the same seed %s, levels in point range %s'
          % (len(m515.monsters), len(w1._rows[515]['objects']['monster_points']), det, lv_ok))
    ok = ok and det and lv_ok and len(m515.monsters) >= 63
    un = ProfileT1(entry_batch='zone', uncaptured_maps=True)
    k513 = collections.Counter(c for c, _, _ in un.entry_batch_src(513))
    r1, r2 = W.World(seed=3), W.World(seed=3, spawn_rule='one')
    n_roll, n_one = len(r1.map(515).monsters), len(r2.map(515).monsters)
    print('  515 spawn rule: roll (T1) %d, one per point (T2) %d of %d points' % (n_roll, n_one, len(r1._rows[515]['objects']['monster_points'])))
    ok = ok and n_one == 63 and 63 < n_roll <= 122
    print('  513 (no monster points): %s, zone_monsters %d -> monster-free map is a normal world state' % (dict(k513), len(un.zone_monsters(513))))
    ok = ok and 'PcMonsterAppear' not in k513 and un.zone_monsters(513) == {}
    # respawn path uses the world state
    conn = ep_server.Conn.__new__(ep_server.Conn)
    sent = []
    conn.p, conn.id, conn.closed, conn.zone_gen = un, 0, False, 1
    conn.sh = type('S', (), {'mark': lambda *a: None})()
    conn.ai_lock = __import__('threading').Lock()
    conn.send = lambda n, bb, src, quiet=False: sent.append((n, bb, src))
    conn.monsters = un.zone_monsters(515)
    i0 = next(iter(conn.monsters))
    conn.monsters[i0]['hp'] = 0
    conn._respawn(i0, 1)
    good = sent and sent[0][0] == 'PcMonsterAppear' and sent[0][2].lower().startswith('world(respawn') and conn.monsters[i0]['hp'] == conn.monsters[i0]['max_hp']
    print('  respawn 0x%08X: %s' % (i0, sent[0][2] if sent else 'nothing sent'))
    ok = ok and good and check(emu, 'PcMonsterAppear', sent[0][1], 'PcMonsterAppear(515 respawn)')
    # Rhodon 2049: stacked same-character NPC versions, hub portals
    r = W.World().map(2049)
    hidden = sorted(r.npcs[i].npc_id for i in r.npc_hidden)
    print('  2049 stacked NPC versions not sent (SUSPECTED rule): %s; NPC appears %d of %d; captured maps hidden: %d'
          % (hidden, len(r.npc_appears()), len(r.npcs), sum(len(W.World().map(mm).npc_hidden) for mm in range(257, 264))))
    ok = ok and hidden == [4080035, 4081011, 4081071, 4081092] and len(r.npc_appears()) == 44
    for prof, (src_map, inst), want, label in ((un, (513, 0x7020101E), 2049, 'hubSave 513 -> hub'),
                                               (un, (2049, 0x70801039), 513, 'hubLoad -> saved origin 513')):
        c2 = ep_server.Conn.__new__(ep_server.Conn)
        s2 = []
        c2.p, c2.args, c2.id, c2.area_events, c2.cur_map = prof, type('A', (), {'portal_general': True})(), 0, {}, str(src_map)
        c2.sh = shub if label.startswith('hubLoad') else type('S', (), {'mark': lambda *a: None, 'hub_origin': None})()
        shub = c2.sh
        c2.log = lambda m_: s2.append(('LOG', None, m_))
        c2.send = lambda n, bb, src, quiet=False: s2.append((n, bb, src))
        c2.on_PuEnterPortal(wire.msg('PuEnterPortal', struct.pack('<I', inst)))
        mz = [(bb, src) for n, bb, src in s2 if n == 'PdChaMoveZone']
        got = prof.zone_map(mz[0][0]) if mz else None
        print('  %s: map %s (%s)' % (label, got, mz[0][1] if mz else s2[-1][2]))
        ok = ok and got == str(want)
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part16(emu):
    """collision analysis tooling (analysis/reports/collision-analysis.md): XDIC model decode, '$block' footprints,
    diagnostics log (log only - the server never corrects a position)."""
    global OK
    sys.path.insert(0, os.path.join(HERE, '..', 'collision'))
    import xdic, prop_collision as PC, collision_diag as CD
    print('\n== 16. collision data / diagnostics (no position correction)')
    ok = True
    root = os.path.join(HERE, '..', '..', 'extracted', 'official')
    sub, cs, xs = xdic.xml_chunks(os.path.join(root, 'Prop', 'Evergreen', 'T1', 'WeaponShop00.xs'))
    has_block = any('name="$block"' in x for _, x in xs)
    sub2, cs2, xs2 = xdic.xml_chunks(os.path.join(root, 'Gadget', 'Reactor', 'Ore', '12310001Grass02.xs'))
    print('  XDIC decode: WeaponShop00 %s %d chunks, $block %s; ore 12310001Grass02 %d chunks, $ nodes %s'
          % (sub, len(cs), has_block, len(cs2), sorted(set(re.findall(r'name="(\$[^"]*)"', xs2[1][1])))))
    ok = ok and has_block and sub == b'SCENE001'
    d = PC.map_blocks(259)
    print('  map 259 $block footprints: %s' % d['stats'])
    ok = ok and d['stats']['blocks'] >= 100
    lines = []
    diag = CD.CollisionDiag(lines.append, interval_s=0)
    shop = diag.inside(259, 121.9, 55.8)
    open_ground = diag.inside(259, 110.0, 62.0)
    diag.on_pos(0, 259, 121.9, 55.8, 1.7)
    diag.on_pos(0, 259, 110.0, 62.0, 0.7)
    print('  inside(259, weapon shop centre) %s, inside(259, open ground 110,62) %s; log: %s'
          % ([b['prop'].split('/')[-1] for b in shop], len(open_ground), [l.split('    ')[-1][:60] for l in lines]))
    ok = ok and any('WeaponShop00' in b['prop'] for b in shop) and not open_ground and any('INSIDE $block' in l for l in lines)
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part17(emu):
    """collision prototype (tools/collision/world.py + collision_move.py; collision-analysis.md 16~19):
    A open ground unchanged, B building wall, C fence, D diagonal slide, E decoration without collision meshes,
    F monster packets unchanged in the open / NPC-portal-reactor untouched, G map change / respawn, MoPath block walls."""
    global OK
    import math, threading
    sys.path.insert(0, os.path.join(HERE, '..', 'collision'))
    import world as W, geometry, collision_move as CM
    print('\n== 17. collision world: player / monster collide-and-slide')
    ok = True
    cw = W.world(259)
    st = cw.stats()
    print('  map 259 walls %s' % st)
    ok = ok and st.get('mesh', 0) > 1000 and st.get('block', 0) > 100 and st.get('mopath', 0) > 100 and st.get('border') == 4
    shop = (122.36, 56.4)                                   # WeaponShop00 MoProp pos (map 259), floor z 0.7

    # A. open ground: exactly the requested end, nothing hit
    r = cw.move(110.0, 62.0, 112.0, 62.5, z=0.7)
    a_ok = (r.x, r.y) == (112.0, 62.5) and not r.hits and len(r.path) == 2
    print('  A open ground (110,62)->(112,62.5): end (%.2f,%.2f) hits %d -> %s' % (r.x, r.y, len(r.hits), 'OK' if a_ok else 'FAIL'))

    # B. building: walking at the weapon shop from the W / SW / S / NW stops at WeaponShop00, outside its walls
    b_ok = True
    for ang in (135, 180, 225, 270):
        t = math.radians(ang)
        sx, sy = shop[0] + 9 * math.cos(t), shop[1] + 9 * math.sin(t)
        r = cw.move(sx, sy, shop[0], shop[1], z=0.7)
        names = set(w.src.split('/')[-1] for w in r.hits)
        d = math.hypot(r.x - shop[0], r.y - shop[1])
        good = 'WeaponShop00' in names and d > 3.0 and not cw.crossing(sx, sy, r.x, r.y, z=0.7)
        b_ok = b_ok and good
        print('  B shop from %3d deg (%.1f,%.1f) -> stop (%.2f,%.2f) %.2f from the centre, hit %s %s' % (
            ang, sx, sy, r.x, r.y, d, sorted(names), 'OK' if good else 'FAIL'))

    # C. fence: a move straight across a T1Fence01 wall (no '$block'; its unnamed mesh under '$Object02' collides)
    fw = [w for w in cw.walls if w.src.endswith('T1Fence01')]
    e = sorted(set(w.ent for w in fw))[0]
    w = max((w for w in fw if w.ent == e), key=lambda w: math.hypot(w.x1 - w.x0, w.y1 - w.y0))
    L = math.hypot(w.x1 - w.x0, w.y1 - w.y0)
    nx, ny = -(w.y1 - w.y0) / L, (w.x1 - w.x0) / L
    mx, my = (w.x0 + w.x1) / 2, (w.y0 + w.y1) / 2
    r = cw.move(mx - nx * 1.5, my - ny * 1.5, mx + nx * 1.5, my + ny * 1.5, z=w.base_z)
    side0 = (mx - nx * 1.5 - w.x0) * nx + (my - ny * 1.5 - w.y0) * ny
    side1 = (r.x - w.x0) * nx + (r.y - w.y0) * ny
    c_ok = any(h.src.endswith('T1Fence01') for h in r.hits) and (side0 > 0) == (side1 > 0)
    print('  C fence T1Fence01 #%d across (%.2f,%.2f): end (%.2f,%.2f) same side %s, hit %s -> %s' % (
        e, mx, my, r.x, r.y, (side0 > 0) == (side1 > 0), sorted(set(h.name() for h in r.hits)), 'OK' if c_ok else 'FAIL'))

    # D. diagonal: synthetic wall x = 0 (slide keeps the tangential part), real building (slides along WeaponShop00)
    syn = W.CollisionWorld(0, walls=[W.Wall(0, -10, 0, 10, -30, 30, 0, 'mopath', 'test', -1)])
    r = syn.move(1.0, 0.0, -1.0, 1.0)
    d1 = r.slid and abs(r.x - (W.RADIUS + W.SKIN)) < 0.03 and abs(r.y - 1.0) < 0.03
    r2 = cw.move(shop[0] - 9, shop[1], shop[0], shop[1], z=0.7)
    d2 = r2.slid and abs(r2.y - shop[1]) > 0.5 and not cw.crossing(shop[0] - 9, shop[1], r2.x, r2.y, z=0.7)
    syn2 = W.CollisionWorld(0, walls=[W.Wall(0, -10, 0, 10, -30, 30, 0, 'mopath', 'test', -1)])
    r3 = syn2.move(1.0, 0.0, -1.0, 0.0)                    # head-on: no tangential part -> stops at the wall
    d3 = r3.blocked and abs(r3.x - (W.RADIUS + W.SKIN)) < 0.03 and abs(r3.y) < 1e-6
    d_ok = d1 and d2 and d3
    print('  D diagonal: synthetic (1,0)->(-1,1) end (%.3f,%.3f) slid %s; head-on end (%.3f,%.3f); shop from W end (%.2f,%.2f) '
          'slid %s -> %s' % (r.x, r.y, r.slid, r3.x, r3.y, r2.x, r2.y, r2.slid, 'OK' if d_ok else 'FAIL'))

    # E. a decoration whose model has no collision node (EverHouseGate01_1: no '$' name) is walked through
    gate = 'Prop/Evergreen/T1/EverHouseGate01_1'
    ms = geometry.model_meshes(gate)
    r = cw.move(77.4, 39.8, 83.4, 39.8, z=0.7)
    e_ok = bool(ms) and not any(c for _, _, c, _, _ in ms) and not any(h.src == gate for h in r.hits) \
        and not any(w.src == gate for w in cw.walls)
    print('  E %s: %d meshes, none flagged; move through (80.4,39.8) hits %s -> %s' % (
        gate.split('/')[-1], len(ms), sorted(set(h.name() for h in r.hits)) or 'nothing', 'OK' if e_ok else 'FAIL'))

    # F. server adapter: open-ground monster move = the same single straight leg (packets unchanged); collision off
    #    = always straight; a move into the shop becomes legs that never cross a wall
    logs = []
    sc = CM.ServerCollision(logs.append)
    off = CM.ServerCollision(logs.append, monster=False)
    open_legs, h0 = sc.monster_legs(259, 440, 248, 448, 250)
    sx4, sy4, tx4, ty4 = int((shop[0] - 9) * 4), int(shop[1] * 4), int(shop[0] * 4), int(shop[1] * 4)
    legs, h1 = sc.monster_legs(259, sx4, sy4, tx4, ty4)
    straight, h2 = off.monster_legs(259, sx4, sy4, tx4, ty4)
    chained = all(a[2:] == b[:2] for a, b in zip(legs, legs[1:])) and legs and legs[0][:2] == (sx4, sy4)
    no_cross = all(not cw.crossing(l[0] / 4.0, l[1] / 4.0, l[2] / 4.0, l[3] / 4.0) for l in legs)
    f_ok = open_legs == [(440, 248, 448, 250)] and not h0 and straight == [(sx4, sy4, tx4, ty4)] and not h2 \
        and bool(h1) and chained and no_cross
    print('  F monster legs: open %s; into the shop %s (chained %s, crosses no wall %s); --no-monster-collision %s -> %s' % (
        open_legs, legs, bool(chained), no_cross, straight, 'OK' if f_ok else 'FAIL'))

    # player check (log only): through the shop = passed, open ground / teleport / no previous point = not
    p_in, _ = sc.player_step(259, (shop[0] - 6, shop[1], 0.7), (shop[0], shop[1], 0.7))
    p_open, _ = sc.player_step(259, (110.0, 62.0, 0.7), (111.0, 62.0, 0.7))
    p_tele, _ = sc.player_step(259, (20.0, 20.0, 0.7), (shop[0], shop[1], 0.7))
    p_none, _ = sc.player_step(259, None, (shop[0], shop[1], 0.7))
    p_off, _ = CM.ServerCollision(logs.append, player='off').player_step(259, (shop[0] - 6, shop[1], 0.7), (shop[0], shop[1], 0.7))
    pl_ok = p_in and not p_open and not p_tele and not p_none and not p_off
    print('  player check: through the shop %s, open %s, teleport %s, first point %s, off %s -> %s' % (
        p_in, p_open, p_tele, p_none, p_off, 'OK' if pl_ok else 'FAIL'))

    # G. map change / respawn: worlds per map, cached, independent; every monster spawn point of the captured maps
    #    + 515 / 518 can move (not trapped by walls) - respawn puts monsters there
    w258, w259b = sc.world(258), sc.world(259)
    prof = ProfileT1(entry_batch='zone')
    trapped, pts = [], 0
    for m in (257, 258, 260, 261, 262, 263, 515, 518):
        wm = prof.world.map(m)
        if not wm:
            continue
        for mo in (wm.monsters.values() if isinstance(wm.monsters, dict) else wm.monsters):
            pts += 1
            hx, hy = mo.home
            free = sum(1 for k in range(8) if sc.monster_legs(m, hx, hy, hx + 12 * math.cos(k * math.pi / 4),
                                                              hy + 12 * math.sin(k * math.pi / 4))[0])
            if not free:
                trapped.append((m, mo.inst))
    g_ok = w258 is not None and w259b is sc.world(259) and w258 is not w259b and w259b.stats() == st \
        and not trapped and pts > 300
    print('  G worlds 258/259 cached + independent %s; spawn points %d, trapped %s -> %s' % (
        w258 is not w259b and w259b is sc.world(259), pts, trapped or 'none', 'OK' if g_ok else 'FAIL'))

    # MoPath id="block*" walls (client 0x609b1a): map 259 block01 (west edge x ~ 28-31) is a wall
    paths = W.mopath_blocks(open(os.path.join(W.PC.ROOT, W._map_row(259)['sources']['K_map_file']), encoding='utf-8').read())
    b01 = next((p for p in paths if p[0] == 'block01'), None)
    r = cw.move(35.0, 16.0, 20.0, 16.0)
    mp_ok = b01 is not None and len(b01[1]) > 10 and any(h.kind == 'mopath' for h in r.hits) and r.x > 25
    print('  MoPath block walls: %d paths (category 1: %d), block01 %d points; walking west at y 16 stops at x %.2f by %s -> %s' % (
        len(paths), sum(1 for p in paths if p[2]), len(b01[1]) if b01 else 0, r.x, sorted(set(h.name() for h in r.hits)),
        'OK' if mp_ok else 'FAIL'))

    # F2. the server's own AI thread (ep_server.Conn._ai_wander) on map 515: the logged teleport case
    #     (184509 log: spawn (149,199) -> (106,244) through Restaurant01) - with collision every PdIntelIdlePathMove
    #     leg avoids the walls and the legs chain; --no-monster-collision sends the old straight move
    def wander_packets(monster_collision):
        import argparse as _ap
        args = _ap.Namespace(no_save=True, autosave_s=0, collision_log=False, monster_collision=monster_collision,
                             player_collision='log', monster_move=True, save_dir=None)
        sent, logs2 = [], []
        sh = ep_server.Shared(args, ProfileT1(entry_batch='zone'), logs2.append)
        c = ep_server.Conn.__new__(ep_server.Conn)
        c.sh, c.p, c.log, c.args, c.id = sh, sh.profile, logs2.append, args, 99
        c.ai_log, c.ai_lock, c.closed, c.zone_gen, c.cur_map, c.monsters = False, threading.Lock(), False, 1, 515, {}
        c.send = lambda name, body, src, quiet=False: sent.append((name, body))
        mon = dict(state='idle', hp=10, walk=400.0, run=600.0, pos=(149, 199), home=(149, 199), seg=None)
        th = threading.Thread(target=c._ai_wander, args=(0x7020302D, mon, 1, [(-43, 45)], [0.0], [0.0]), daemon=True)
        th.start(); time.sleep(0.6); c.closed = True; th.join(2)
        legs = [struct.unpack_from('<4H', b, 8) for n, b in sent if n == 'PdIntelIdlePathMove']
        return legs, logs2
    w515 = W.world(515)
    legs_on, _ = wander_packets(True)
    legs_off, _ = wander_packets(False)
    first_on = [l for l in legs_on if l[:2] == (149, 199)]
    cross_on = [l for l in legs_on if w515.crossing(l[0] / 4.0, l[1] / 4.0, l[2] / 4.0, l[3] / 4.0)]
    chain = all(a[2:] == b[:2] or b[:2] == (149, 199) for a, b in zip(legs_on, legs_on[1:]))
    cross_off = [sorted(set(w.src.split('/')[-1] for w in w515.crossing(l[0] / 4.0, l[1] / 4.0, l[2] / 4.0, l[3] / 4.0)))
                 for l in legs_off[:1]]
    f2_ok = bool(first_on) and not cross_on and chain and legs_off[:1] == [(149, 199, 106, 244)] and cross_off and cross_off[0]
    print('  F2 server AI wander 515 (149,199)->(106,244): collision legs %s crosses %d; off %s crosses %s -> %s' % (
        legs_on[:4], len(cross_on), legs_off[:1], cross_off, 'OK' if f2_ok else 'FAIL'))

    ok = ok and a_ok and b_ok and c_ok and d_ok and e_ok and f_ok and pl_ok and g_ok and mp_ok and f2_ok
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part18(emu):
    """field death -> revive (analysis/world/features/field-death.md): the T1 M-K / M-K2 death and revive packets rebuilt
    byte for byte (player id / field2 / position taken from the capture), town revive target = MapDb rebirthMapId '#start',
    the client's durability arithmetic, and the server handlers on a stub connection (HP down -> death -> revive here /
    town; refusals: alive, dungeon type, damage while dead) decoded by the ORIGINAL reader."""
    global OK
    import types
    import inventory as INV, world_state as W
    print('\n== 18. field death / revive')
    ok = True
    ev = os.path.join(HERE, '..', '..', 'analysis', 'net', 'T1-20261004-013539', 'events.jsonl')
    cap = []
    if os.path.exists(ev):
        want = {'PdOpenRebirthDlg', 'PuCharRebirth', 'PdChaMoveZone', 'PdStatArchive'}
        for l in open(ev, encoding='utf-8'):
            if '"pkt"' in l and any('"%s"' % c in l for c in want):
                e = json.loads(l)
                if 6488000 <= e['t'] <= 6531000 or 6645000 <= e['t'] <= 6669000:
                    cap.append((e['t'], e['cls'], bytes.fromhex(e['hex'])))
    if not cap:
        print('  capture T1-20261004-013539 not found - byte checks skipped')
    else:
        pid = 0x8ff
        dur_ev = [b for t, c, b in cap if c == 'PdStatArchive' and b[4 + 12] == 0x10]
        dlg = [b for t, c, b in cap if c == 'PdOpenRebirthDlg']
        hpmp = [b for t, c, b in cap if c == 'PdStatArchive' and b[4] == 0x06]
        reb = [M.parse_pu_char_rebirth(b) for t, c, b in cap if c == 'PuCharRebirth']
        mz = [b for t, c, b in cap if c == 'PdChaMoveZone']
        same_dur = [b == M.pd_stat_archive_durability_event(pid, *struct.unpack_from('<Hh', b, 24)) for b in dur_ev]
        print('  durability events %s rebuilt %s; revive windows %d rebuilt %s; revive HP/MP %d rebuilt %s; PuCharRebirth %s'
              % ([struct.unpack_from('<Hh', b, 24) for b in dur_ev], same_dur, len(dlg), all(b == M.pd_open_rebirth_dlg(0) for b in dlg),
                 len(hpmp), all(b == M.pd_stat_archive_hp_mp(pid, 527, 200) for b in hpmp), reb))
        ok = ok and all(same_dur) and (3, -20) in [struct.unpack_from('<Hh', b, 24) for b in dur_ev] and len(dlg) == 2 \
            and all(b == M.pd_open_rebirth_dlg(0) for b in dlg) and len(hpmp) == 4 \
            and all(b == M.pd_stat_archive_hp_mp(pid, 527, 200) for b in hpmp) and reb == [2, 1]
        w = W.World()
        here = struct.unpack_from('<3f', mz[0], 36)
        dest, pos, how = w.town_rebirth(260)
        f2 = [struct.unpack_from('<I', b, 24)[0] for b in mz]
        r_here = W.pd_cha_move_zone(260, pid, here, f2[0])
        r_town = W.pd_cha_move_zone(dest, pid, pos, f2[1])
        print('  revive here: map 260 at the death x, y, z 0 -> rebuilt %s; revive town: 260 -> %s %s (%s) -> rebuilt %s'
              % ('IDENTICAL' if r_here == mz[0] else 'DIFFERENT', dest, pos, how, 'IDENTICAL' if r_town == mz[1] else 'DIFFERENT'))
        ok = ok and r_here == mz[0] and r_town == mz[1] and here[2] == 0.0
        for c, b in (('PdStatArchive', dur_ev[-1]), ('PdStatArchive', hpmp[0]), ('PdOpenRebirthDlg', dlg[0]), ('PdChaMoveZone', r_town)):
            ok = check(emu, c, b, '%s (T1 rebuilt)' % c) and ok
    # durability arithmetic = client 0x56fa50 percent mode
    inv = INV.Inventory()
    worn = sorted(s for s in range(30) if inv.durability(s) and inv.durability(s)[1] > 0)
    plan = {worn[0]: 23, worn[1]: 3, worn[2]: 0} if len(worn) >= 3 else {}
    for s, v in plan.items():
        inv.set_durability(s, v)
    before = {s: inv.durability(s) for s in worn}
    ch = inv.death_penalty(20)
    after = {s: inv.durability(s) for s in worn}
    exp = {s: (d - min(d, max(1, min(m, m * 20 // 100))) if d > 0 else 0) for s, (d, m) in before.items()}
    print('  death penalty 20 %%: %s' % ', '.join('slot %d %d->%d/%d' % (s, before[s][0], after[s][0], before[s][1]) for s in worn))
    ok = ok and plan and all(after[s][0] == exp[s] for s in worn) and after[worn[2]][0] == 0 and after[worn[1]][0] == 0 \
        and len(ch) == len([s for s in worn if before[s][0] > 0])
    # handlers on a stub connection
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)   # server mode; 260 / 259 not in T1-1
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent = sh, sh.profile, args, 0, []
    conn.log = lambda m: sent.append(('LOG', None, m))
    conn.send = lambda n, b, src, quiet=False: sent.append((n, b, src))
    conn.monsters, conn.zone_gen, conn.area_events, conn.closed, conn.revive_pos = {}, 1, set(), False, None
    conn.cur_map, sh.saved_map, sh.saved_pos, sh.hp, sh.mp = 260, 260, (115.19, 56.66, 0.4), 400, 150
    lvinfo = wire.msg('PuLeaveLog_LevelInfo', struct.pack('<I', 0x1b3), ("<LNFO l='%d' mhp='527' mmp='200' />" % sh.level).encode('utf-16le'))
    conn.on_PuLeaveLog_LevelInfo(lvinfo)
    dur0 = {s: sh.inv.durability(s) for s in range(30) if sh.inv.durability(s)}
    conn.on_PuCharRebirth(wire.msg('PuCharRebirth', struct.pack('<I', 2)))        # alive -> no answer
    conn.admin.damage(100)
    conn.admin.damage(1000)                                                  # -> death
    conn.admin.damage(5)                                                          # dead -> refused (answer line)
    conn._player_damage(5, 'monster hit while dead')                              # dead -> ignored (log)
    dead_state = dict(sh.death or {})
    dur1 = {s: sh.inv.durability(s) for s in dur0}
    conn.on_PuCharRebirth(wire.msg('PuCharRebirth', struct.pack('<I', 2)))        # here
    here_state = (sh.hp, sh.mp, sh.death, conn.revive_pos)
    conn.cur_map = 260
    conn.admin.damage(sh.hp)                                              # second death
    conn.on_PuCharRebirth(wire.msg('PuCharRebirth', struct.pack('<I', 1)))        # town
    conn.cur_map, sh.saved_map = 260, 260
    conn.admin.damage(sh.hp)                                              # third death
    conn.on_PuCharRebirth(wire.msg('PuCharRebirth', struct.pack('<I', 7)))        # K [7] start of the current map
    pkts = [(n, b, s) for n, b, s in sent if n not in ('LOG', 'PdChaSay')]
    for n, b, s in pkts:
        ok = check(emu, n, b, '%s %s' % (n, s[:50])) and ok
    got = [n for n, _, _ in pkts]
    want = ['PdStatArchive',                                                      # HP 400 -> 300
            'PdStatArchive', 'PdStatArchive', 'PdOpenRebirthDlg',                 # death
            'PdStatArchive', 'PdChaMoveZone', 'PdStatArchive',                    # revive here
            'PdChangeLevel',                                                      # revive-nearby uses left (bit 97)
            'PdStatArchive', 'PdStatArchive', 'PdOpenRebirthDlg',                 # death 2
            'PdStatArchive', 'PdChaMoveZone', 'PdStatArchive',                    # revive town
            'PdStatArchive', 'PdStatArchive', 'PdOpenRebirthDlg',                 # death 3
            'PdStatArchive', 'PdChaMoveZone', 'PdStatArchive']                    # revive [7] map start
    mzs = [b for n, b, _ in pkts if n == 'PdChaMoveZone']
    pos_here = struct.unpack_from('<3f', mzs[0], 36) if mzs else None
    map_town = struct.unpack_from('<I', mzs[1], 20)[0] if len(mzs) > 1 else None
    print('  stub sequence %s\n  dead state %s; after revive here HP/MP/death %s at %s; town revive map %s %s; durability %s -> %s'
          % (got, dead_state.get('pos'), here_state[:3], pos_here, map_town,
             struct.unpack_from('<3f', mzs[1], 36) if len(mzs) > 1 else None,
             {s: v[0] for s, v in dur0.items()}, {s: v[0] for s, v in dur1.items()}))
    logs = [m for n, _, m in sent if n == 'LOG']
    ok = ok and got == want and here_state[:3] == (527, 200, None) and pos_here is not None \
        and abs(pos_here[0] - 115.19) < 1e-3 and pos_here[2] == 0.0 and map_town == 259 and sh.death is None \
        and any('while alive' in m for m in logs) and len(mzs) == 3 and struct.unpack_from('<I', mzs[2], 20)[0] == 260 \
        and any('ignored: player is dead' in m for m in logs) and any('[DEATH]' in m for m in logs) \
        and any('[REVIVE]' in m for m in logs) and dur1 != dur0
    sv = sh.to_save()
    if not ok:
        print('  part18 checks: seq %s here %s pos %s town %s dead %s alive-log %s [7] map %s dead-log %s dur %s' % (
            got == want, here_state[:3], pos_here, map_town, sh.death, any('while alive' in m for m in logs),
            len(mzs) > 2 and struct.unpack_from('<I', mzs[2], 20)[0], any('ignored: player is dead' in m for m in logs), dur1 != dur0))
    ok = ok and sv['max_hp'] == 527 and sv['death'] is None and sv['hp'] == 527
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part19(emu):
    """monster -> player attacks (analysis/world/features/monster-attack.md): every captured T1 hit record rebuilt byte for
    byte (except the 6 known special forms), attack profile from MonsterTable / SkillTable / CombatStatPresetDb, the fitted
    damage model against the T1 means, and the attack loop on a stub connection (hits -> death sequence)."""
    global OK
    import types, random, threading
    import world_state as W, hit_check
    print('\n== 19. monster attacks')
    ok = True
    same, bad, kinds = hit_check.check()
    special = [b for b in bad if b[2][5] == 615 or b[2][6] == 2]
    print('  T1 hit records rebuilt: %d identical, %d different (%d = knockback f103 615 / trap form, not generated); kinds %s'
          % (same, len(bad), len(special), dict(kinds)))
    if same + len(bad):
        ok = ok and same >= 454 and len(bad) == len(special)
    prof = W.monster_attack_profile(3010002, 4)
    sk = [(s['skill'], s['hit_ms'], s['cooldown_ms'], s['mult']) for s in prof['skills']]
    print('  3010002 L4 profile: attack %s, skills %s' % (prof['attack'], sk))
    ok = ok and prof['attack'] == 24.0 and sk == [(2061010, 1550, 10000, 2.0), (2061023, 460, 2000, 1.0)]
    rng = random.Random(1)
    for mid, lv, skill, pdef, t1 in ((3010004, 5, 2061022, 215, 5.39), (3010002, 4, 2061023, 242, 3.70), (3010002, 4, 2061010, 242, 8.61)):
        pr = W.monster_attack_profile(mid, lv)
        s1 = next(x for x in pr['skills'] if x['skill'] == skill)
        hits = [W.monster_hit(pr['attack'], s1, lv, pdef, rng) for _ in range(3000)]
        dm = [d for k, d in hits if k == 0x22]
        mean, dodge = sum(dm) / len(dm), 1 - len(dm) / len(hits)
        print('  model %d L%d %d vs pdef %d: mean %.2f (T1 %.2f), range %d-%d, dodge %.3f' % (mid, lv, skill, pdef, mean, t1, min(dm), max(dm), dodge))
        ok = ok and abs(mean - t1) / t1 < 0.2 and 0.12 < dodge < 0.22
    # stub connection: one monster next to the player attacks until the player dies
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_attack=True)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent = sh, sh.profile, args, 0, []
    lock = threading.Lock()
    conn.log = lambda m: sent.append(('LOG', None, m))
    def snd(n, b, src, quiet=False):
        with lock:
            sent.append((n, b, src))
    conn.send = snd
    conn.monsters, conn.zone_gen, conn.area_events, conn.closed, conn.revive_pos = {}, 1, set(), False, None
    conn.ai_lock, conn.ai_log = threading.Lock(), False
    conn.cur_map, sh.saved_map, sh.saved_pos, sh.hp, sh.pdef = 260, 260, (100.0, 50.0, 0.0), 40, 215
    conn.player_pos = (400.0, 200.0)
    conn._alive_here = lambda gen: gen == conn.zone_gen
    inst = 0x70104010
    mon = dict(monster=3010002, level=4, hp=76, state='chase', pos=(404, 200), seg=None, home=(420, 210), walk=4.0, run=8.0)
    conn.monsters[inst] = mon
    conn.ATTACK_FIRST_DELAY = 0.0
    pr = W.monster_attack_profile(3010002, 4)
    for s1 in pr['skills']:
        s1['cooldown_ms'] = 20 if s1['skill'] == 2061023 else 200          # fast cycle for the test
    conn._ai_attack_loop(inst, mon, pr, 1)
    pkts = [(n, b, src) for n, b, src in sent if n != 'LOG']
    casts = [b for n, b, _ in pkts if n == 'PdSkillCast']
    for n, b, src in pkts[:4] + pkts[-3:]:
        ok = check(emu, n, b, '%s %s' % (n, src[:50])) and ok
    names = [n for n, _, _ in pkts]
    print('  stub: %d casts, %d packets, last 3 %s, HP %d, dead %s, loop stopped %s' % (
        len(casts), len(pkts), names[-3:], sh.hp, sh.death is not None, not mon.get('attacking')))
    ok = ok and casts and sh.hp == 0 and sh.death is not None and names[-3:] == ['PdStatArchive', 'PdStatArchive', 'PdOpenRebirthDlg']
    # projectile skills (flag bit 0x4): [f32 speed][cast ms]; SrDamage 64-bit = [f32][f32 mult] (2026-10-06 fix;
    # T1 hit ms 2061570 1229 / 1246, 2061309 525..551)
    proj = [(s, W.monster_skill(s)['hit_ms'], W.monster_skill(s)['mult']) for s in (2061570, 2061309, 2061017)]
    print('  projectile skills (skill, hit ms, mult): %s' % proj)
    ok = ok and proj == [(2061570, 1180, 2.0), (2061309, 500, 1.0), (2061017, 250, 1.0)]
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part20(emu):
    """player max HP / MP (progression.player_max_hp_mp) against every T1 2303 LevelInfo (base attributes: samples whose
    reported sta / itl equal the AttrTable value), old-save HP fix, level-up refill, monster attacks wait for arrival."""
    global OK
    import types, re, threading, progression as PG, world_state as W
    print('\n== 20. player HP / MP')
    ok = True
    rows = []
    for sess in ('T1-20261003-201302', 'T1-20261004-013539'):
        ep = os.path.join(HERE, '..', '..', 'analysis', 'net', sess, 'events.jsonl')
        if not os.path.exists(ep):
            continue
        for l in open(ep, encoding='utf-8'):
            if '"PuLeaveLog_LevelInfo"' in l:
                t = bytes.fromhex(json.loads(l)['hex']).decode('utf-16le', 'ignore')
                d = dict(re.findall(r"(\w+)='([^']*)'", t))
                rows.append(tuple(int(d[k]) for k in ('l', 'mhp', 'mmp', 'sta', 'itl')))
    fac, tab = PG.attr_tables()['vampire']
    base = [r for r in set(rows) if r[3] == tab[r[0] - 1]['sta'] and r[4] == tab[r[0] - 1]['itl']]
    err = [(r[0], r[1] - PG.player_max_hp_mp(17, r[0])[0], r[2] - PG.player_max_hp_mp(17, r[0])[1]) for r in sorted(base)]
    print('  T1 vampire LevelInfo at base attributes: %d levels, (level, HP diff, MP diff) %s' % (len(err), err))
    ok = ok and len(err) >= 8 and all(h == 0 and m in (0, 6) for _, h, m in err)      # MP +6 = title (B-143)
    hp48 = PG.player_max_hp_mp(31, 48)
    print('  K L48 guarder: formula %s / %s (client 3283 / 865)' % hp48[:2])
    ok = ok and hp48 [1] == 865 and hp48[0] == 3283
    # old save (no max_hp key) at L48: HP / MP start full instead of the template 275 / 43
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_attack=True)
    prof = ProfileT1(entry_batch='zone', uncaptured_maps=True)
    import char_store as CS
    orig = CS.Store.load
    def fake_load(self, cid):
        d, p = orig(self, cid); d = dict(d); d['level'] = 48; d.pop('hp_model', None); return d, 'saves/character-old.json'
    CS.Store.load = fake_load
    try:
        sh = ep_server.Shared(args, prof, lambda m: None)
    finally:
        CS.Store.load = orig
    print('  old save L48 job %s: HP/MP %d/%d (template 275/43)' % (sh.job, sh.hp, sh.mp))
    ok = ok and (sh.hp, sh.mp) == PG.player_max_hp_mp(sh.job, 48)[:2]
    # level-up refill packet (T1 form 060000.. [HP][MP])
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent = sh, prof, args, 0, []
    conn.log = lambda m: None
    conn.send = lambda n, b, src, quiet=False: sent.append((n, b, src))
    sh.hp = 10
    conn._level_up_refill('test')
    ok = check(emu, 'PdStatArchive', sent[-1][1], 'level-up refill') and ok and sh.hp == sh.stat_max()[0]
    # server HP above the client's reported max is clipped and resent (K: 3306/3283 shown before the fix)
    sh.hp, sh.mp, n0 = 3306, 865, len(sent)
    conn.on_PuLeaveLog_LevelInfo(wire.msg('PuLeaveLog_LevelInfo', struct.pack('<I', 0x1b3),
                                          ("<LNFO l='%d' mhp='3283' mmp='865' pdef='300' />" % sh.level).encode('utf-16le')))
    clip = sent[n0:]
    print('  LevelInfo max 3283 with server HP 3306 -> HP %d, %d packet(s), stat_max %s' % (sh.hp, len(clip), sh.stat_max()[:2]))
    ok = ok and sh.hp == 3283 and len(clip) == 1 and check(emu, 'PdStatArchive', clip[0][1], 'HP clip') and sh.stat_max()[:2] == (3283, 865)
    # a monster still running towards the player does not attack; it attacks after arriving + ATTACK_SETTLE
    conn.monsters, conn.zone_gen, conn.area_events, conn.closed, conn.revive_pos = {}, 1, set(), False, None
    conn.ai_lock, conn.player_pos, sh.pdef = threading.Lock(), (400.0, 200.0), 215
    conn._alive_here = lambda gen: gen == conn.zone_gen
    mon = dict(monster=3010004, level=5, hp=88, state='chase', pos=(380, 200), home=(380, 200), walk=4.0, run=10.0)
    mon['seg'] = (380, 200, 400, 200, time.time(), 10.0)           # 20 units at 10/s: arrives in 2.0 s
    sent[:] = []
    t0 = time.time()
    th = threading.Thread(target=conn._ai_attack_loop, args=(0x70104099, mon, W.monster_attack_profile(3010004, 5), 1), daemon=True)
    th.start(); time.sleep(3.2); mon['state'] = 'idle'; th.join(2)
    casts = [b for n, b, _ in sent if n == 'PdSkillCast']
    first = next((i for i, (n, _, _) in enumerate(sent) if n == 'PdSkillCast'), None)
    print('  attack while running: %d casts in 3.2 s (arrival at 2.0 s + settle %.1f s)' % (len(casts), conn.ATTACK_SETTLE))
    ok = ok and 1 <= len(casts) <= 1
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part21(emu):
    """potions / food / death resync / vehicle swap on a stub connection: the T1 planet-water answer form, SrHeal amounts,
    food buff ticks, a client acting while the server holds it dead, riding B while riding A."""
    global OK
    import types, threading, world_state as W, inventory as INV
    print('\n== 21. potions / food / resync / vehicle swap')
    ok = True
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_attack=True)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent, logs = sh, sh.profile, args, 0, [], []
    lock = threading.Lock()
    conn.log = logs.append
    def snd(n, b, src, quiet=False):
        with lock:
            sent.append((n, b, src))
    conn.send = snd
    conn.monsters, conn.zone_gen, conn.area_events, conn.closed, conn.revive_pos = {}, 1, set(), False, None
    conn.HOT_TICK_S = 0.05
    pid = sh.profile.player_id
    mhp, mmp, _ = sh.stat_max()
    # planet water 231000xx? -> any item whose ItemTable b28 is 2111107; mana potion b28 2111104
    def item_for(skill):
        import json
        for r in json.load(open(INV.ITEM_TABLE, encoding='utf-8')):
            if r.get('b28') == skill:
                return r['id']
    water, mana = item_for(2111107), item_for(2111104)
    sh.inv.slots[409], sh.inv.slots[403] = [water, 3], [mana, 3]
    sh.hp, sh.mp = mhp - 100, 0
    heal = lambda skill, slot: wire.msg('PuCharUseSkill_Heal', struct.pack('<QIiII', skill | 1 << 32, 0, slot, 1, pid), b'\0')
    sent[:] = []
    conn.on_PuCharUseSkill_Heal(heal(2111107, 409))
    want = M.pd_stat_archive_hp_mp_inv(pid, [M.inv_remove(409, 1)], hp=mhp, mp=min(mmp, 150))
    recs = [s for n, _, s in sent if 'heal record' in s]          # T3 heal records (2026-10-05) before the T1 answer
    print('  heal records: %s' % recs)
    ok = ok and len(recs) == 2
    sent[:] = [x for x in sent if 'heal record' not in x[2]]
    names = [n for n, _, _ in sent]
    print('  planet water (item %s): %s, HP %d MP %d, archive == T1 form %s' % (water, names, sh.hp, sh.mp, sent[-1][1] == want))
    ok = ok and names == ['PdSkillCast', 'PdStatArchive'] and sent[-1][1] == want and sh.hp == mhp and sh.mp == min(mmp, 150)
    for n, b, s in sent:
        ok = check(emu, n, b, '%s %s' % (n, s[:40])) and ok
    sh.mp, sent[:] = 0, []
    conn.on_PuCharUseSkill_Heal(heal(2111104, 403))
    time.sleep(0.5)
    mps = [M.read_vint(b, 24)[0] for n, b, src in sent if n == 'PdStatArchive' and 'heal record' not in src]
    print('  mana potion over time (110 = 28 + ticks): MP values %s -> %d' % (mps, sh.mp))
    ok = ok and mps[0] == 28 and sh.mp == min(mmp, 110)
    # food buff ticks (2111101 -> BuffTable 1111000, HP 31 every 3 s): check the schedule only
    bt = W.buff_tick(W.skill_srbuff(2111101, 1))
    ok = ok and bt == dict(stat='hp', per_tick=31, tick_ms=3000, duration_ms=30000)
    # death resync: server dead, client attacks -> HP 0 + revive window, once per 5 s
    sh.death, sent[:] = dict(map=260, pos=None, cause='test', t=0), []
    conn._dead_desync('attack'); conn._dead_desync('attack')
    print('  resync while dead: %s' % [n for n, _, _ in sent])
    ok = ok and [n for n, _, _ in sent] == ['PdStatArchive', 'PdOpenRebirthDlg']
    sh.death = None
    # vehicle swap: own 2 vehicles, ride A then B -> dismount A + ride B
    vs = list(INV.vehicles().items())[:2]
    sh.vehicles = {v for v, _ in vs}
    sent[:] = []
    for v, sk in vs:
        conn.on_PuCharUseSkill_Buff(wire.msg('PuCharUseSkill_Buff', struct.pack('<QIi', sk, 0, -1), b'\0' * 20))
    srcs = [s for n, b, s in sent if n == 'PdStatArchive']
    print('  swap %s -> %s: %s, riding %s' % (vs[0][0], vs[1][0], srcs, sh.riding))
    ok = ok and len(srcs) == 3 and 'swap' in srcs[1] and sh.riding == vs[1][0]
    # K form (2026-10-08): riding B, A's key -> BuffDetach with A's skill = swap (B OFF, A ON), not 'dismount A'
    sent[:] = []
    conn.on_PuCharUseSkill_BuffDetach(wire.msg('PuCharUseSkill_BuffDetach', struct.pack('<Q', vs[0][1]), b'\0' * 8))
    srcs = [s for n, b, s in sent if n == 'PdStatArchive']
    print('  K swap (BuffDetach) %s -> %s: %s, riding %s' % (vs[1][0], vs[0][0], srcs, sh.riding))
    ok = ok and len(srcs) == 2 and 'swap' in srcs[0] and ('vehicle %d' % vs[1][0]) in srcs[0] \
        and srcs[1].startswith('gen(ride vehicle %d' % vs[0][0]) and sh.riding == vs[0][0]
    # untracked ride element (server riding None) -> right click still turns it OFF
    sh.riding, sent[:] = None, []
    conn.on_PuCharDetachBuff(b'\0' * 4 + struct.pack('<I', vs[1][0]))
    ok = ok and len(sent) == 1 and 'not the tracked ride' in sent[0][2]
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part22(emu):
    """reactor engine (reactor_engine.py / reactor_machine.py): ReactorTable b7 parse coverage, and the T1 reactor
    scenarios on a stub connection - cow 5010011 (take + give, state 1 then 0), fern 5010009 (give, removed), brazier
    5010014 (state 1 + text, timer -> state 2 + 2 summoned monsters), sapling 5010012 (mission only) - with the T1
    PrReactorTrigger bytes and packet order."""
    global OK
    import types, threading, reactor_machine as RM
    print('\n== 22. reactor engine')
    ok = True
    t = RM.table()
    parsed = sum(1 for v in t.values() if v['states'] is not None)
    print('  ReactorTable b7 parsed %d / %d' % (parsed, len(t)))
    ok = ok and parsed >= 2600
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_attack=False, monster_move=False)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent, logs = sh, sh.profile, args, 0, [], []
    lock = threading.Lock()
    conn.log = logs.append
    def snd(n, b, src, quiet=False):
        with lock:
            sent.append((n, b, src))
    conn.send = snd
    conn.zone_gen, conn.area_events, conn.closed, conn.revive_pos, conn.player_pos = 1, set(), False, None, (400.0, 200.0)
    conn._alive_here = lambda gen: gen == conn.zone_gen and not conn.closed
    def enter(m):
        conn.cur_map, conn.monsters, conn.reactors = m, {}, sh.profile.zone_reactors(m)
        return {r['reactor']: i for i, r in conn.reactors.items()}
    def trig(inst):
        sent[:] = []
        conn.on_PqReactorTrigger(wire.msg('PqReactorTrigger', struct.pack('<III', inst, 0, 0)))
        return [n for n, _, _ in sent]
    # cow (T1 t 5246.8: inst 0x7010403A)
    ids = enter(260)
    cow = ids.get(5010011)
    sh.quests[35] = [0]
    sh.inv.add(231003500, 1)
    names = trig(cow)
    pr = sent[0][1] if sent else b''
    want_pr = bytes.fromhex('d8341a2e013a4010705b724c0000000000000000000000000001')
    print('  cow 0x%08X: %s, PrReactorTrigger == T1 %s, milk %d, empty bottle %d, quest 35 %s' % (
        cow or 0, names, pr == want_pr, sh.inv.count_of(231003501), sh.inv.count_of(231003500), sh.quests.get(35)))
    ok = ok and cow == 0x7010403A and pr == want_pr and names == ['PrReactorTrigger', 'PdReactorChangeState', 'PdStatArchive', 'PdQuestUpdateMission'] \
        and 'PdQuestUpdateMission' in names and sh.inv.count_of(231003501) == 1 and sh.inv.count_of(231003500) == 0
    for n, b, s in sent:
        ok = check(emu, n, b, '%s %s' % (n, s[:40])) and ok
    names2 = trig(cow)                                   # state 1 (Worked) has no interact trigger -> nothing
    time.sleep(3.7)
    back = [s for n, b, s in sent if n == 'PdReactorChangeState']
    print('  cow again while Worked: %s; after 3.5 s timer: %s' % (names2, back))
    ok = ok and names2 == [] and any('state 0' in s for s in back)
    # fern (5010009, quest 39 mission 0) -> removed
    ids = enter(261)
    fern = ids.get(5010009)
    sh.quests[39] = [0, 0]
    names = trig(fern)
    print('  fern 0x%08X: %s' % (fern or 0, names))
    ok = ok and fern and names[0] == 'PrReactorTrigger' and names[-2:] == ['PcZoRemove', 'PdReactorRemovedNotify'] \
        and 'PdQuestUpdateMission' in names
    names = trig(fern)                                   # quest 39 mission 0 needs 5 -> still allowed? -> gone anyway
    # brazier (5010014, quest 49 mission 1, needs 231004900? no: PiItemCheck 231004900)
    ids = enter(262)
    br = ids.get(5010014)
    sh.quests[49] = [0, 0]
    names = trig(br)
    print('  brazier 0x%08X without the lantern: %s %s' % (br or 0, names, [s[:60] for n, b, s in sent]))
    ok = ok and names and sent[0][1][4] == 0          # refused (PiItemCheck)
    sh.inv.add(231004900, 1)
    names = trig(br)
    time.sleep(1.3)
    after = [n for n, _, _ in sent]
    summ = [b for n, b, _ in sent if n == 'PcMonsterAppear']
    print('  brazier with the lantern: %s ... after 1 s: %d summons %s' % (names, len(summ),
          ['0x%08X %d' % struct.unpack_from('<II', b, 4) for b in summ]))
    ok = ok and after[:3] == ['PrReactorTrigger', 'PdReactorChangeState', 'PdZoneEffect'] and len(summ) == 2 \
        and all(struct.unpack_from('<I', b, 4)[0] >> 24 == 0x50 for b in summ) and 'PdZoSay' in after
    for n, b, s in sent:
        ok = check(emu, n, b, '%s %s' % (n, s[:40])) and ok
    # sapling (5010012 quest 47 mission 0, PiItemCheck flask 231004700, mission direct, no item change)
    sh.quests[47] = [0]
    sh.inv.add(231004700, 1)
    sap = ids.get(5010012)
    names = trig(sap)
    print('  sapling 0x%08X: %s, quest 47 %s, flask kept %d' % (sap or 0, names, sh.quests[47], sh.inv.count_of(231004700)))
    ok = ok and names[:2] == ['PrReactorTrigger', 'PdReactorChangeState'] and sh.quests[47] == [1] and sh.inv.count_of(231004700) == 1
    # PiReactorCall radius (K 2026-10-08): Rhodon 시작하는 숲 bee trap 15080124 -> 15080125 'spawn' r 4.0 = only the
    # 5 bee spawners around that trap, not all 635 of the map
    enter(2053)
    hits = []
    conn._apply = lambda inst, r, states, tr, why: hits.append(inst)
    conn.reactor_signal(15080125, 'spawn', 0x70805428, 4.0)
    near = len(hits); hits[:] = []
    conn.reactor_signal(15080125, 'spawn', 0x70805428, None)
    print('  bee trap 0x70805428 spawn signal: radius 4 -> %d reactors, no radius -> %d' % (near, len(hits)))
    ok = ok and near == 5 and len(hits) > 600
    del conn._apply
    conn.closed = True
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part23(emu):
    """balloon / airship routes (transport.py): the T1 rides 3 -> 2 (fare 82) and 8 -> 9 (fare 540) rebuilt - PrChaTransport,
    the fare PdChangeLevel, PdChaMoveScene, the two PdChaMoveSceneEnd and the 62 B PdChaMoveZone (player id / field2 of
    the capture substituted)."""
    global OK
    import types, threading, world_state as W
    print('\n== 23. balloon / airship routes')
    ok = True
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent = sh, sh.profile, args, 0, []
    conn.log = lambda m: None
    conn.send = lambda n, b, src, quiet=False: sent.append((n, b, src))
    conn.area_events, conn.closed, conn.revive_pos = set(), False, None
    pid = sh.profile.player_id
    sh.inv.money = 1000
    ev = os.path.join(HERE, '..', '..', 'analysis', 'net', 'T1-20261004-013539', 'events.jsonl')
    cap = {}
    if os.path.exists(ev):
        for l in open(ev, encoding='utf-8'):
            if '"pkt"' in l and ('Transport' in l or 'MoveScene' in l or 'PdChaMoveZone' in l or 'PdChangeLevel' in l):
                e = json.loads(l)
                for lo, hi, key in ((8133000, 8153000, '3-2'), (9506000, 9570000, '8-9')):
                    if lo <= e['t'] <= hi and e['dir'] == 'S2C':
                        b = bytes.fromhex(e['hex'])
                        if e['cls'] in ('PdChaMoveScene', 'PdChaMoveSceneEnd') and b[4:8] != struct.pack('<I', 0x8ff):
                            continue
                        if e['cls'] == 'PdChangeLevel' and len(b) != 27:
                            continue
                        cap.setdefault(key, []).append((e['cls'], b))
    sub = lambda b: b.replace(struct.pack('<I', pid), struct.pack('<I', 0x8ff))
    for key, frm, to, src_map, dst_map in (('3-2', 3, 2, 263, 259), ('8-9', 8, 9, 263, 513)):
        sent[:] = []
        conn.cur_map = src_map
        money0 = sh.inv.money
        conn.on_PqChaTransport(wire.msg('PqChaTransport', struct.pack('<II', frm, to)))
        conn.on_PuChaMoveSceneProgress(wire.msg('PuChaMoveSceneProgress', struct.pack('<4f', 0, 0, 0, 0.5)))
        conn.on_PuChaMoveSceneProgress(wire.msg('PuChaMoveSceneProgress', struct.pack('<4f', 0, 0, 0, 1.0)))
        conn.cur_map = dst_map
        conn.on_PuChaMoveSceneProgress(wire.msg('PuChaMoveSceneProgress', struct.pack('<4f', 0, 0, 0, 1.0)))
        mine = [(n, sub(b)) for n, b, _ in sent]
        c = cap.get(key, [])
        same = []
        for (n1, b1), (n2, b2) in zip(mine, c):
            if n1 == 'PdChaMoveZone':          # field2 (+24) = this server's zone tick
                b1, b2 = b1[:24] + b1[28:], b2[:24] + b2[28:]
            same.append(n1 == n2 and b1 == b2)
        print('  %s: %s, money %d -> %d, T1 rebuilt %s' % (key, [n for n, _ in mine], money0, sh.inv.money, same))
        ok = ok and len(mine) == 6 and len(c) >= 6 and all(same[:6]) and money0 - sh.inv.money == (82 if key == '3-2' else 540)
        for n, b, s in sent:
            ok = check(emu, n, b, '%s %s' % (n, s[:40])) and ok
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part24(emu):
    """my planet (planet.py): entry PdChaMoveZone == T1 157 B (ids substituted), the 7 NPC appears == T1, spring appear
    (clock aside), entry buff, spring daily gift + refusal 437 == T1, vault deposit / withdraw == T1, board post == T1,
    board load / ranking decoded by the original reader, leave back to the origin."""
    global OK
    import types, threading, planet as PL
    print('\n== 24. my planet')
    ok = True
    args = types.SimpleNamespace(planet_buff='entry', durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_move=False)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent = sh, sh.profile, args, 0, []
    conn.log = lambda m: None
    conn.send = lambda n, b, src, quiet=False: sent.append((n, b, src))
    conn.area_events, conn.closed, conn.revive_pos, conn.zone_gen, conn.monsters = set(), False, None, 1, {}
    conn.cur_map, sh.saved_map, sh.saved_pos = 259, 259, (105.19, 54.44, 0.6)
    pid = sh.profile.player_id
    sub = lambda b: b.replace(struct.pack('<I', pid), struct.pack('<I', 0x8ff))
    sh.char_name, sh.planet = '히나냥', dict(name='히나냥플래닛')
    conn.on_PuPlanetEnter(wire.msg('PuPlanetEnter', struct.pack('<II', pid, 0)))
    mz = sub(sent[-1][1])
    same_mz = mz[:24] + mz[28:] == PL.T1_ENTER[:24] + PL.T1_ENTER[28:]
    sent[:] = []
    conn.on_PuChaMoveZoneAck(wire.msg('PuChaMoveZoneAck', struct.pack('<II', 3, pid), b'\0' * 8))
    t1_npcs = ['e2c79a37%02xe01f70' % s for s, _, _, _ in PL.NPCS]
    npcs = [b for n, b, _ in sent if n == 'PdNpcAppear']
    same_npc = all(b.hex().startswith(h) and len(b) == 45 for b, h in zip(npcs, t1_npcs)) and len(npcs) == 7
    spring = [b for n, b, _ in sent if n == 'PdReactorAppear'][0]
    same_spring = spring[:56] + spring[60:] == PL.T1_SPRING_APPEAR[:56] + PL.T1_SPRING_APPEAR[60:]
    print('  enter: PdChaMoveZone == T1 %s; after ack %s; NPC appears == T1 %s; spring == T1 (clock aside) %s' % (
        same_mz, [n for n, _, _ in sent], same_npc, same_spring))
    ok = ok and same_mz and same_npc and same_spring and 'PdStatArchive' in [n for n, _, _ in sent]
    for n, b, s in sent:
        ok = check(emu, n, b, '%s %s' % (n, s[:40])) and ok
    # spring: gift today (T1 order: trigger, gifts, state, effects), then refused with 437 (T1 bytes)
    sh.planet_well_day, sent[:] = None, []
    conn.on_PqReactorTrigger(wire.msg('PqReactorTrigger', struct.pack('<III', PL.SPRING_INST, 0, 0)))
    first = [n for n, _, _ in sent]
    water = sh.inv.count_of(203024001)
    conn.planet_pending = True                       # re-enter the planet: the spring is shown full again (T1 4062 s)
    conn.on_PuChaMoveZoneAck(wire.msg('PuChaMoveZoneAck', struct.pack('<II', 3, pid), b'\0' * 8))
    sent[:] = []
    conn.on_PqReactorTrigger(wire.msg('PqReactorTrigger', struct.pack('<III', PL.SPRING_INST, 0, 0)))
    refuse = sent[0][1] if sent else b''
    t1_refuse = bytes.fromhex('d8341a2e0006e01f70c7e1e40000000000000000000000000000b5010000ff0000000000')
    print('  spring: %s, water %d; again: refusal == T1 %s' % (first, water, refuse == t1_refuse))
    ok = ok and first == ['PrReactorTrigger', 'PdStatArchive', 'PdReactorChangeState', 'PdZoneEffect', 'PdZoneEffect'] and water >= 1 and refuse == t1_refuse
    # vault (T1 691 in / out)
    sh.inv.money, sh.bank_money, sent[:] = 691, 0, []
    conn.on_PqInvenDeposit(wire.msg('PqInvenDeposit', struct.pack('<III', 691, 0, 691)))
    conn.on_PqInvenWithdraw(wire.msg('PqInvenWithdraw', struct.pack('<III', 691, 691, 0)))
    dep = sent[0][1].hex() == '26d0be07000000000000000000000000000000000400000002000000017215025315'
    wd = sent[1][1].hex() == 'a25cc772000000000000000000000000000000000400000002000000015315027215'
    print('  vault deposit == T1 %s, withdraw == T1 %s, bag %d vault %d' % (dep, wd, sh.inv.money, sh.bank_money))
    ok = ok and dep and wd and sh.inv.money == 691 and sh.bank_money == 0
    # board / ranking
    sent[:] = []
    body = struct.pack('<II', pid, 1) + wire.wstr('asdfasf') + b'\0\0'
    conn.on_PqPlanetBoardPost(wire.msg('PqPlanetBoardPost', body))
    post = sub(sent[-1][1]).hex() == 'ec1ef54800000000ff08000001000000'
    conn.on_PqPlanetBoardLoad(wire.msg('PqPlanetBoardLoad', struct.pack('<I', pid)))
    conn.on_PqPlanetGetRanking(wire.msg('PqPlanetGetRanking', struct.pack('<II', 0, 0)))
    print('  board post == T1 %s; load / ranking: %s' % (post, [n for n, _, _ in sent]))
    ok = ok and post
    for n, b, s in sent:
        ok = check(emu, n, b, '%s %s' % (n, s[:40])) and ok
    # leave -> origin 259 (105.19, 54.44)
    sent[:] = []
    conn.on_PqPlanetLeave(wire.msg('PqPlanetLeave', b''))
    mzl = [b for n, b, _ in sent if n == 'PdChaMoveZone']
    back = struct.unpack_from('<I', mzl[0], 20)[0] if mzl else None
    pos = struct.unpack_from('<3f', mzl[0], 36) if mzl else None
    print('  leave: %s -> map %s at %s' % ([n for n, _, _ in sent], back, pos))
    ok = ok and back == 259 and abs(pos[0] - 105.19) < 0.01
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part25(emu):
    """NPC dialog state machines (npc_dialog.py): NpcTable b11 parse coverage, the T1 empty answer and the Gracias planet
    creation dialog start -> MyPlanet -> Create ($PlanetCreate query, == T1 102 B) -> Success, decoded by the reader."""
    global OK
    import types, npc_dialog as ND
    print('\n== 25. NPC dialogs')
    ok = True
    t = ND.table()
    parsed = sum(1 for v in t.values() if v['states'] is not None)
    print('  NpcTable b11 parsed %d / %d' % (parsed, len(t)))
    ok = ok and parsed == len(t)
    ok = ok and ND.response(0x701fe002, '', [], 'start').hex() == ('8465c05c0100000002e01f70ffffffff000000000101000000'
                                                                   '00000000000000000000000000000001737461727400000000')
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent = sh, sh.profile, args, 0, []
    conn.log = lambda m: None
    conn.send = lambda n, b, src, quiet=False: sent.append((n, b, src))
    conn.dialog_npc = None
    sh.quests[1], sh.planet = [0], None
    states = []
    conn.on_PuNpcInteractHello(wire.msg('PuNpcInteractHello', struct.pack('<I', 0x70103003)))
    for k in range(2):
        states.append(conn.dialog['state'])
        conn.on_PuNpcInteractSelect(wire.msg('PuNpcInteractSelect', struct.pack('<II', 0x70103003, 0)))
    create = sent[-1][1]
    t1 = ('8465c05c0100000003301070ffffffff0000000001010d000000240050006c0061006e00650074004300720065006100740065000d'
          '00000023007300620028006c006500740073004d0061006b00650029000000000000000000000001437265617465000000')
    states.append(conn.dialog['state'])
    sh.planet = dict(name='x')
    conn.on_PuNpcInteractSelect(wire.msg('PuNpcInteractSelect', struct.pack('<II', 0x70103003, 0)))
    states.append(conn.dialog['state'])
    print('  Gracias states %s, Create answer == T1 %s' % (states, create.hex() == t1))
    ok = ok and states == ['start', 'MyPlanet', 'Create', 'Success'] and create.hex() == t1
    for n, b, s in sent:
        ok = check(emu, n, b, '%s %s' % (n, s[:40])) and ok
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part26(emu):
    """breakables (world_state.map_breakables / ep_server._break): the T1 513 appears rebuilt 100/100, a hit breaks the barrel
    (PcZoRemove after ~0.2 s + BreakableTable b9 outcome: money 3 at L1 = T1), the barrel comes back after regenTime."""
    global OK
    import types, random, world_state as W
    print('\n== 26. breakables')
    ok = True
    ms = W.World().map(513)
    B = W.map_breakables(ms)
    ev = os.path.join(HERE, '..', '..', 'analysis', 'net', 'T1-20261004-013539', 'events.jsonl')
    same = n = 0
    if os.path.exists(ev):
        for l in open(ev, encoding='utf-8'):
            if '"PdBreakableAppear"' in l:
                e = json.loads(l)
                if e['t'] > 9559000:
                    b = bytes.fromhex(e['hex']); n += 1
                    st = B.get(struct.unpack_from('<I', b, 4)[0])
                    same += bool(st and st.appear() == b)
    print('  513: %d barrels from the map file, T1 appears identical %d / %d' % (len(B), same, n))
    ok = ok and len(B) == 97 and n and same == n
    ok = check(emu, 'PdBreakableAppear', next(iter(B.values())).appear(), 'PdBreakableAppear') and ok
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_move=False)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent = sh, sh.profile, args, 0, []
    conn.log = lambda m: None
    conn.send = lambda n_, b, src, quiet=False: sent.append((n_, b, src))
    conn.zone_gen, conn.closed, conn.monsters, conn.player_pos = 1, False, {}, (0, 0)
    conn._alive_here = lambda gen: gen == conn.zone_gen
    inst, st = next(iter(B.items()))
    conn.breakables = {inst: dict(world=st, alive=True)}
    class Fixed:
        def __init__(self, v): self.v = v
        def random(self): return self.v
    sh.rng = Fixed(300000 / 1048576.0)            # 262143 <= 300000 < 471858 -> third outcome (after nothing 0.2, monster 0.05) = PiZoMoneyDrop
    conn._break_done(inst, st, 1)
    names = [n_ for n_, _, _ in sent]
    money = [b for n_, b, _ in sent if n_ == 'PdItemSpawn']
    amt = struct.unpack_from('<I', money[0], 4 + 4 + 4 + 4 + 1)[0] if money else None
    print('  break 0x%08X (14000079, roll -> money): %s, money %s' % (inst, names, amt))
    ok = ok and names == ['PcZoRemove', 'PdItemSpawn'] and amt == 3
    for n_, b, s in sent:
        ok = check(emu, n_, b, '%s %s' % (n_, s[:40])) and ok
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part27(emu):
    """instance dungeons (dungeon.py / ep_server._dungeon_*): i1 objects = T1 38/38, status / enter / boss kill / clear
    packets = T1 bytes and order, exit back to the rebirthMapId town, dungeon revive [5] -> '#start' + 1023003."""
    global OK
    import types, random, world_state as W, dungeon as D
    print('\n== 27. instance dungeons')
    ok = True
    d1 = W.dungeon_map_id(1)
    ok = ok and d1 == 0x00400409 and W.dungeon_map_id(2) == 0x00400809
    ev = os.path.join(HERE, '..', '..', 'analysis', 'net', 'T1-20261004-013539', 'events.jsonl')
    T = []
    if os.path.exists(ev):
        T = [json.loads(l) for l in open(ev, encoding='utf-8') if '"pkt"' in l]
    w = W.World(monster_slots={d1: 31})
    ms = w.map(d1)
    same = n = 0
    for e in T:
        if not (8321400 < e['t'] < 8330000) or e['cls'] not in ('PdNpcAppear', 'PdPortalAppear', 'PdBreakableAppear', 'PdReactorAppear'):
            continue
        b = bytes.fromhex(e['hex']); i = struct.unpack_from('<I', b, 4)[0]; n += 1
        if e['cls'] == 'PdNpcAppear': o = ms.npcs.get(i); mine = o and o.appear()
        elif e['cls'] == 'PdPortalAppear': o = ms.portals.get(i); mine = o and o.appear()
        elif e['cls'] == 'PdBreakableAppear': o = W.map_breakables(ms).get(i); mine = o and o.appear()
        else: o = ms.reactors.get(i); mine = o and o.appear(struct.unpack_from('<I', b, len(b) - 14)[0])
        same += mine == b
    print('  i1 (0x%X %s): T1 object appears rebuilt %d / %d' % (d1, ms.key, same, n))
    ok = ok and n == 38 and same == n
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_move=False)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent = sh, sh.profile, args, 0, []
    conn.log = lambda m: None
    conn.send = lambda n_, b, src, quiet=False: sent.append((n_, b, src))
    conn.zone_gen, conn.closed, conn.monsters, conn.reactors, conn.player_pos = 1, False, {}, {}, (0, 0)
    conn.area_events, conn.dungeon, conn.dungeon_exit, conn.cur_map = {}, None, None, 263
    conn._alive_here = lambda gen: gen == conn.zone_gen
    conn.on_PqQueryDungeonStatus(wire.msg('PqQueryDungeonStatus', struct.pack('<I', 1)))
    conn.on_PuEnterDungeon(bytes.fromhex('07175a42197010700100000001000000'))
    st, mz = sent[0][1], sent[-1][1]
    t1mz = bytes.fromhex('057a6e6b020000000904400000000000010000000904400016224a7dff08000000000000578b0743e84a7342000018be'
                         'ffffffff000000000000000000000000000000000000000000')
    norm = lambda b: b[:24] + b'\0' * 8 + b[32:]
    print('  PrQueryDungeonStatus == T1 %s; PuEnterDungeon -> PdChaMoveZone == T1 (field2 / player aside) %s' % (
        st.hex() == '06d26162010000000000000000000000', norm(mz) == norm(t1mz)))
    ok = ok and st.hex() == '06d26162010000000000000000000000' and norm(mz) == norm(t1mz)
    ok = check(emu, 'PdChaMoveZone', mz, 'PdChaMoveZone(dungeon i1)') and ok
    sent.clear()
    conn.cur_map = str(d1)
    conn.reactors = sh.profile.zone_reactors(str(d1))
    conn._dungeon_zone_ack(str(d1))
    names = [x[0] for x in sent]
    print('  zone ack extras: %s' % names)
    ok = ok and names == ['PdStatArchive', 'PdDunNormalMissionProgressOnEnter'] and sent[1][1].hex() == '70ef116e010000000000000001000000'
    sent.clear()
    conn.player_pos = (500, 230)
    conn._dungeon_kill(3010031)                  # not the boss: nothing
    conn._dungeon_kill(3010024)                  # 큰 발 물고기
    names = [x[0] for x in sent]
    t1 = ['PdDunNormalMissionProgressOnEnter', 'PdDunNormalMissionProgressOnUpdate', 'PdDungeonClear', 'PdDungeonClear',
          'PdDunNormalResult', 'PdDungeonRankUpdate']
    cap = [e['hex'] for e in T if 8782400 < e['t'] < 8782510 and e['cls'] in set(t1)]
    gen = [b.hex() for n_, b, _ in sent if n_ in set(t1)]
    chg = [b for n_, b, _ in sent if n_ == 'PdReactorChangeState']
    portal = [b for n_, b, _ in sent if n_ == 'PdPortalAppear']
    t1_portal = '35aaf96b380e0070ef01e400000000803f0000000000000000000000000000000000000000000100000000'
    print('  boss kill: %d clear packets == T1 %s, reactor changes %d (T1 9 at the clear), exit portal == T1 %s' % (
        len(gen), gen == cap, len(chg), bool(portal) and portal[0].hex() == t1_portal))
    ok = ok and gen == cap and len(gen) == 6 and len(chg) == 9 and portal and portal[0].hex() == t1_portal
    for n_, b, s in sent:
        if n_ != 'PdReactorChangeState':
            ok = check(emu, n_, b, '%s %s' % (n_, s[:40])) and ok
    sent.clear()
    m0 = sh.inv.money
    conn._action(0, dict(reactor=15000039), {'@': 'PiGiveDungeonReward', 'v': ['', 0, 0]})
    gain = sh.inv.money - m0
    seeds = sum(e[1] for e in sh.inv.slots.values() if e[0] == 206061001)
    print('  reward chest: %s, money +%d (16..24), star seeds %d' % ([x[2] for x in sent], gain, seeds))
    ok = ok and len(sent) == 1 and 16 <= gain <= 24 and seeds >= 1
    ok = check(emu, 'PdStatArchive', sent[0][1], 'PdStatArchive(dungeon reward)') and ok
    sent.clear()
    ok = conn._dungeon_portal(D.EXIT_INST) is True and ok
    mz = sent[-1][1] if sent else b''
    m, pos = struct.unpack_from('<I', mz, 20)[0] if mz else None, struct.unpack_from('<3f', mz, 36) if mz else None
    print('  exit portal -> map %s at %s (T1 263 at 37.76, 91.28)' % (m, [round(v, 2) for v in pos] if pos else None))
    ok = ok and m == 263 and conn.dungeon is None
    # dungeon revive
    sent.clear()
    conn.cur_map = str(d1)
    sh.death = dict(map=d1, pos=(100.0, 100.0, 0.0), cause='test', t=0)
    conn._revive_hp_mp = lambda: (100, 50, 'test')
    conn.on_PuCharRebirth(wire.msg('PuCharRebirth', struct.pack('<I', 5)))
    mz = [b for n_, b, _ in sent if n_ == 'PdChaMoveZone']
    pos = struct.unpack_from('<3f', mz[0], 36) if mz else None
    sent.clear()
    conn._dungeon_zone_ack(str(d1))
    buffs = [struct.unpack_from('<I', b, len(b) - 24)[0] for n_, b, _ in sent if n_ == 'PdStatArchive']
    print('  revive [5] -> %s, buffs after the zone ack %s' % ([round(v, 2) for v in pos] if pos else None, buffs))
    ok = ok and pos and abs(pos[0] - 135.54) < 0.01 and D.REVIVE_BUFF in buffs
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part28(emu):
    """skill MP cost (SkillTable level entry, T1 values) and the 30 s natural recovery (CombatStatPresetDb rates)."""
    global OK
    import types, world_state as W
    print('\n== 28. skill MP cost / natural recovery')
    ok = True
    want = {(2150004, 1): 1, (2150003, 1): 1, (2150003, 2): 2, (2150003, 3): 3, (2150007, 4): 9, (2150007, 5): 11,
            (2150006, 1): 3, (2160002, 1): 1, (2160003, 1): 1, (2030004, 1): 1}
    got = {k: W.skill_mp_cost(*k) for k in want}
    print('  MP cost == T1 observations %s' % (got == want))
    ok = ok and got == want
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_move=False)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent = sh, sh.profile, args, 0, []
    conn.log = lambda m: None
    conn.send = lambda n_, b, src, quiet=False: sent.append((n_, b, src))
    conn.monsters, conn.breakables = {}, {}
    sh.death, sh.mp, sh.skills = None, 100, {2150003: 3}
    swing = bytes.fromhex('9a130e7273ce200001000000d9e23f27ffffffff040a620170010000000000000000000000000000000000')
    conn.on_PuCharUseSkill_Dd(swing)                 # 2150003 L3, no target (T1: swings cost MP too)
    print('  swing 2150003 L3: %s, MP %d' % ([s for _, _, s in sent], sh.mp))
    ok = ok and sh.mp == 97 and len(sent) == 1
    ok = check(emu, 'PdStatArchive', sent[0][1], 'PdStatArchive(MP cost)') and ok
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part29(emu):
    """monster chase vs the ORIGINAL CLIENT's rule (K 0x6ffb90 = T1 0x5172a0 CzIntel::setMoveTo): a simulated client
    homes on the player every frame (stop at range, packet units) and restarts the monster at the Approach start when
    that start is more than 8 packet units (sqrt 64) from where it shows the monster = a visible teleport.
    homing model (default): 0 teleports; segment model (old): teleports. Also the stop distance = range."""
    global OK
    import types, threading
    print('\n== 29. monster chase: homing model vs the client teleport rule')
    ok = True
    clock = [1000.0]
    fake_time = types.SimpleNamespace(time=lambda: clock[0], sleep=lambda s: None)

    def run(model, path, dur=20.0, dt=1 / 30.0):
        args = types.SimpleNamespace(chase_model=model, monster_attack=False, monster_move=True)
        sh = types.SimpleNamespace(collision=types.SimpleNamespace(monster_legs=lambda m, x0, y0, x1, y1: ([(x0, y0, x1, y1)], [])),
                                   death=None, mark=lambda *a: None)
        conn = ep_server.Conn.__new__(ep_server.Conn)
        conn.sh, conn.args, conn.id, conn.p = sh, args, 0, types.SimpleNamespace(player_id=899)
        conn.log, conn.ai_log, conn.closed, conn.combat_on = (lambda m: None), False, False, True
        conn.ai_lock, conn.zone_gen, conn.cur_map = threading.Lock(), 1, None
        conn._alive_here = lambda gen: True
        sent = []
        conn.send = lambda n, b, src, quiet=False: sent.append((n, b))
        mon = dict(monster=3010004, level=5, hp=88, state='idle', pos=(400, 200), home=(400, 200), walk=3.3, run=9.9)
        conn.monsters = {0x70104001: mon}
        conn.player_pos = path(0.0)
        cpos, snaps, worst, n_app = [400.0, 200.0], 0, 0.0, 0
        crng, cgoal_on = 3.0, False
        t, last_pos_t = 0.0, -1.0
        clock[0] = 1000.0
        conn._ai_aggro(0x70104001, mon, conn.player_pos, first=True)
        while t < dur:
            clock[0] = 1000.0 + t
            pp = path(t)
            if t - last_pos_t >= 0.25:                       # the client reports its position ~4x / s
                last_pos_t = t
                conn._homing_tick()                         # = on_PuChaPosNotify order
                conn.player_pos = pp
                if mon['state'] == 'chase' and clock[0] - mon.get('chase_t', 0) >= conn._chase_resend_s():
                    conn._ai_aggro(0x70104001, mon, conn.player_pos)
            for n, b in sent:                               # the client receives the moves
                if n != 'PcIntelMoveApproach':
                    continue
                n_app += 1
                x0, y0 = struct.unpack_from('<HH', b, 12)
                crng = struct.unpack_from('<f', b, 32)[0]
                gap = ((cpos[0] - x0) ** 2 + (cpos[1] - y0) ** 2) ** 0.5
                worst = max(worst, gap)
                if gap * gap > 64.0:
                    snaps += 1
                    cpos = [float(x0), float(y0)]
                cgoal_on = True
            sent[:] = []
            if cgoal_on:                                     # client per-frame homing (0x518cc0)
                dx, dy = pp[0] - cpos[0], pp[1] - cpos[1]
                d = (dx * dx + dy * dy) ** 0.5
                step = min(mon['run'] * dt, max(0.0, d - crng))
                if d > 0:
                    cpos = [cpos[0] + dx / d * step, cpos[1] + dy / d * step]
            t += dt
        d_end = ((cpos[0] - path(dur)[0]) ** 2 + (cpos[1] - path(dur)[1]) ** 2) ** 0.5
        sx, sy = conn._mon_pos(mon)
        return snaps, worst, n_app, d_end, ((sx - cpos[0]) ** 2 + (sy - cpos[1]) ** 2) ** 0.5

    orig_time = ep_server.time
    ep_server.time = fake_time
    try:
        # player walks a zigzag at 6 packet units / s (monster runs 9.9), then stands still
        def zig(t):
            t = min(t, 14.0)
            return (420.0 + 6.0 * t, 200.0 + (25.0 if int(t / 3) % 2 else -25.0) * ((t % 3) / 3.0))
        res = {m: run(m, zig) for m in ('homing', 'segment')}
    finally:
        ep_server.time = orig_time
    for m, (snaps, worst, n_app, d_end, sdiff) in res.items():
        print('  %-7s: %d Approach, client teleports %d (worst start gap %.1f units), end distance to player %.2f, '
              'server vs client position %.2f' % (m, n_app, snaps, worst, d_end, sdiff))
    h, s = res['homing'], res['segment']
    ok = ok and h[0] == 0 and h[1] <= 8.0 and abs(h[3] - 3.0) < 0.2 and h[4] < 1.0 and h[2] >= 15 and s[0] > 0
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part30(emu):
    """2026-10-05 K-client request audit additions: food / drink buff element + cast record (T1 SrBuff consumable
    form), buff replace / expiry OFF, PuChaEsNotify echo, PuChangeTitle, PuRoomRecordScore, PuDevLog."""
    global OK
    import types, threading, json, world_state as W, inventory as INV
    print('\n== 30. consumable buff element / event space echo / title / room score')
    ok = True
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_attack=True)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent, logs = sh, sh.profile, args, 0, [], []
    conn.log = logs.append
    lock = threading.Lock()
    def snd(n, b, src, quiet=False):
        with lock:
            sent.append((n, b, src))
    conn.send = snd
    conn.monsters, conn.zone_gen, conn.area_events, conn.closed = {}, 1, set(), False
    pid = sh.profile.player_id
    food = next(r['id'] for r in json.load(open(INV.ITEM_TABLE, encoding='utf-8')) if r.get('b28') == 2111101)
    sh.inv.slots[410] = [food, 3]
    req = lambda seq: wire.msg('PuCharUseSkill_Buff', struct.pack('<QIiI', 2111101 | 1 << 32, 0, 410, 1), b'\0' * 30,
                               bytes([seq]), struct.pack('<I', 2111101), b'\x01\xff\x00')
    conn.on_PuCharUseSkill_Buff(req(4))
    names = [n for n, _, _ in sent]
    buffs = [b for n, b, s in sent if 'ON' in s]
    print('  food %d: %s' % (food, [s for _, _, s in sent]))
    ok = ok and names == ['PdStatArchive', 'PdStatArchive', 'PdSkillCast', 'PdStatArchive'] and len(buffs) == 1
    ok = ok and struct.unpack_from('<I', buffs[0], 32)[0] == 1111000 and sent[2][1][-14] == 4
    for n, b, s in sent:
        ok = check(emu, n, b, '%s %s' % (n, s[:30])) and ok
    serial1 = struct.unpack_from('<I', buffs[0], 28)[0]
    sent[:] = []
    conn.on_PuCharUseSkill_Buff(req(5))                    # same group again: old OFF, new ON
    srcs = [s for _, _, s in sent]
    print('  again: %s' % srcs[:2])
    ok = ok and 'OFF: replaced' in srcs[0] and 'ON' in srcs[1] and not conn._buff_alive(serial1)
    g = W.buff_row(1111000)['b1']
    serial2 = sh.buffs[g]['serial']
    sent[:] = []
    conn._buff_expire(g, serial2)
    ok = ok and len(sent) == 1 and 'duration' in sent[0][2] and not conn._buff_alive(serial2) and sent[0][1][-11] == 0
    # event space enter / leave (T1 PuChaEsNotify 33 / 29 B -> PdChaEsNotify 20 / 16 B)
    sent[:] = []
    pos = bytes.fromhex('df04db425a3f3742feff323f')
    conn.on_PuChaEsNotify(wire.msg('PuChaEsNotify', pos, b'\x01', struct.pack('<iIII', -1, 1, 6010034, 0)))
    conn.on_PuChaEsNotify(wire.msg('PuChaEsNotify', pos, b'\x01', struct.pack('<iII', -1, 0, 0)))
    print('  event space: %s, lengths %s' % ([s for _, _, s in sent], [len(b) for _, b, _ in sent]))
    ok = ok and [len(b) for _, b, _ in sent] == [20, 16]
    for n, b, s in sent:
        ok = check(emu, n, b, n) and ok
    sent[:] = []
    conn.on_PuChangeTitle(wire.msg('PuChangeTitle', struct.pack('<I', 19010001)))
    conn.on_PuRoomRecordScore(wire.msg('PuRoomRecordScore', wire.wstr('')))
    conn.on_PuDevLog(wire.msg('PuDevLog', wire.wstr('Cannot find removing zo (id=1)')))
    print('  title / room score: %s, devlog logged %s' % ([n for n, _, _ in sent], any('DEVLOG' in l for l in logs)))
    ok = ok and [n for n, _, _ in sent] == ['PdChangeLevel', 'PdRoomRecordScore'] and len(sent[1][1]) == 40
    ok = ok and any('Cannot find removing zo' in l for l in logs)
    for n, b, s in sent:
        ok = check(emu, n, b, n) and ok
    # travel point (T1-20261004 t 5062.7 / 5079.8): save 260, receiver warp -> uses 4, 260 '#start' (87.20779, 106.4615)
    sent[:] = []
    conn.area_events, conn.cur_map = set(), 259
    sh.death, sh.waypoint, sh.waypoint_uses = None, None, 5
    conn.on_PqWayPoint(wire.msg('PqWayPoint', struct.pack('<I', 260)))
    conn.on_PuCharUseSkill_Warp(wire.msg('PuCharUseSkill_Warp', bytes.fromhex('94322000010000009b8d0327e803000000000000')))
    names = [n for n, _, _ in sent]
    mz = next((b for n, b, _ in sent if n == 'PdChaMoveZone'), None)
    pos = struct.unpack_from('<3f', mz, 36) if mz else None
    print('  travel point: %s, uses %d, arrive %s' % (names, sh.waypoint_uses, pos and tuple(round(v, 4) for v in pos)))
    ok = ok and names == ['PrWayPoint', 'PdSkillCast', 'PdChangeLevel', 'PdChaMoveZone'] and sh.waypoint_uses == 4
    ok = ok and sent[0][1].hex()[8:] == '0000000004010000' and len(sent[2][1]) == 21
    ok = ok and pos is not None and abs(pos[0] - 87.20779) < 1e-3 and abs(pos[1] - 106.4615) < 1e-3
    for n, b, s in sent:
        ok = check(emu, n, b, n) and ok
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part31(emu):
    """GameConsole: admin channel -> GameAdmin (packets / state), no '[서버]' chat line is sent to the game, the only
    chat command is '!콘솔' (other '!' text = ordinary chat echo), live position / region snapshot, admin socket round
    trip, test monster spawn, CSV request count = proto-catalog Pq/Pu count."""
    global OK
    import types, threading, json, socket as S
    import admin_server as AD, admin_service as AS
    print('\n== 31. GameConsole: admin channel / no chat commands / live panel')
    ok = True
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_attack=False, uncaptured_maps=True,
                                 admin_port=0)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent = sh, sh.profile, args, 0, []
    conn.log = lambda m: None
    conn.send = lambda n, b, src, quiet=False: sent.append((n, b))
    conn.monsters, conn.area_events, conn.closed, conn.cur_map, conn.player_pos = {}, set(), False, 259, (400.0, 200.0)
    conn.zone_gen, conn.ai_lock, conn.combat_on = 1, threading.Lock(), False
    conn._alive_here = lambda gen: True
    sh.game_conn, sh.death = conn, None
    AD.EP = ep_server
    r = AD.dispatch(sh, dict(op='warp', args=dict(map=260)))
    names = [n for n, _ in sent]
    print('  warp 260: %s, lines %s' % (names, r.get('lines')))
    ok = ok and r['ok'] and names == ['PdChaMoveZone'] and any('260' in l for l in r['lines'])
    sent[:] = []
    r = AD.dispatch(sh, dict(op='warp', args=dict(map=260, x=100, y=50)))
    ok = ok and struct.unpack_from('<2f', sent[-1][1], 36) == (100.0, 50.0)
    sent[:] = []
    r = AD.dispatch(sh, dict(op='item', args=dict(id=203020003, count=2)))
    print('  item 203020003 x2: %s, lines %s' % ([n for n, _ in sent], r.get('lines')))
    ok = ok and r['data'] == 2 and 'PdChaSay' not in [n for n, _ in sent]
    for op, a in (('marble', dict(n=1000)), ('exp', dict(amount=10)), ('heal', {}), ('damage', dict(n=5))):
        sent[:] = []
        r = AD.dispatch(sh, dict(op=op, args=a))
        ok = ok and r['ok'] and r['lines'] and 'PdChaSay' not in [n for n, _ in sent]
    print('  marble / exp / heal / damage: answer lines returned, no PdChaSay to the game %s' % ok)
    sent[:] = []
    r = AD.dispatch(sh, dict(op='set_hp_mp', args=dict(hp=50, mp=0)))
    pid = sh.profile.player_id
    print('  set HP 50 / MP 0: %s, packet == HP/MP archive %s' % (r.get('lines'), sent == [('PdStatArchive', M.pd_stat_archive_hp_mp(pid, hp=50, mp=0))]))
    ok = ok and sh.hp == 50 and sh.mp == 0 and sent == [('PdStatArchive', M.pd_stat_archive_hp_mp(pid, hp=50, mp=0))]
    sent[:] = []
    r = AD.dispatch(sh, dict(op='set_hp_mp', args=dict(mp=7)))
    ok = ok and sh.hp == 50 and sh.mp == 7 and sent == [('PdStatArchive', M.pd_stat_archive_hp_mp(pid, mp=7))]
    # chat: old commands are ordinary chat now, '!콘솔' opens the GUI (Popen stubbed)
    started = []
    conn._open_console = lambda: started.append(1)
    sent[:] = []
    for t in ('!이동 260', '!콘솔'):
        conn.on_PuChaSay(wire.msg('PuChaSay', wire.u32(0), wire.wstr(''), wire.wstr(t)))
    names = [n for n, _ in sent]
    print('  chat "!이동 260" -> %s (echo only), "!콘솔" -> console start %d' % (names, len(started)))
    ok = ok and names == ['PdChaSay'] and len(started) == 1 and AD.dispatch(sh, dict(op='chat', args=dict(text='!이동 1')))['ok'] is False
    # live panel: map regions with distance + the regions the client reported
    conn.cur_map, sh.saved_pos = 515, (147.0, 97.0, -1.0)
    conn.regions_in = {6020901}
    r = AD.dispatch(sh, dict(op='live', args={}))
    d = r['data']
    hit = [x for x in d['regions'] if x['region'] == 6020901]
    print('  live 515: %d map regions, 6020901 dist %.2f radius %.2f inside %s, reported %s' % (
        len(d['regions']), hit[0]['dist'], hit[0]['radius'], hit[0]['inside'], [x['region'] for x in d['inside']]))
    ok = ok and hit and hit[0]['inside'] and abs(hit[0]['radius'] - 3.140005) < 1e-6 and hit[0]['dist'] < 1.0         and [x['region'] for x in d['inside']] == [6020901] and d['inside'][0]['buffs'][0]['buff'] == 1022003
    conn.regions_in = set()
    # spawn a test monster at the player position (existing appear builder) + admin socket round trip
    conn.cur_map = 259
    sent[:] = []
    r = AD.dispatch(sh, dict(op='spawn_monster', args=dict(id=3010004, count=2)))
    apps = [b for n, b in sent if n == 'PcMonsterAppear']
    print('  spawn 3010004 x2: %s, monsters in conn %d' % (r.get('lines'), len(conn.monsters)))
    ok = ok and len(apps) == 2 and len(conn.monsters) == 2 and all(i >= AS.TEST_MONSTER_BASE for i in conn.monsters)
    for b in apps:
        ok = check(emu, 'PcMonsterAppear', b, 'PcMonsterAppear(test spawn)') and ok
    srv = AD.start(sh, 0)
    port = srv.getsockname()[1]
    with S.create_connection(('127.0.0.1', port), timeout=5) as s:
        f = s.makefile('rwb')
        f.write(b'{"op": "ping"}\n{"op": "status"}\n'); f.flush()
        a1, a2 = json.loads(f.readline()), json.loads(f.readline())
    srv.close()
    print('  socket: ping %s, status level %s map %s' % (a1['ok'], a2['data']['level'], a2['data']['map']))
    ok = ok and a1['ok'] and a2['ok'] and a2['data']['level'] == sh.level
    # CSV request count = proto-catalog (never a fixed number)
    reqp = os.path.join(HERE, '..', '..', 'devdata', 'csv', 'network', 'request_packets.csv')
    cat = json.load(open(os.path.join(HERE, '..', '..', 'analysis', 'net', 'proto-catalog.json')))
    want = sum(1 for c in cat if c['name'][:2] in ('Pq', 'Pu'))
    if os.path.exists(reqp):
        have = sum(1 for _ in open(reqp, encoding='utf-8-sig')) - 1
        print('  request_packets.csv %d rows == proto-catalog Pq/Pu %d: %s' % (have, want, have == want))
        ok = ok and have == want
    else:
        print('  request_packets.csv not generated yet (python tools/export_data_csv.py) - skipped')
    sh.game_conn = None
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part32(emu):
    """potion heal result record (T3 2026-10-05, analysis/world/t3-comparison.md): rebuilt byte-identical to the
    T3 HP potion sample, read completely by the original reader; the potion answer carries it before the cast."""
    global OK
    import types, json
    import inventory as INV
    print('\n== 32. potion heal record (T3 form)')
    t3_hp = '5a72f028020000000000000000000200600000002e0000005e0300000000430000000348012e000000047f36200001ff'
    b = M.pd_stat_archive_heal_record(46, 126, 'hp', 40, 46, 4, (1 << 32) | 2111103)
    ok = b.hex() == t3_hp
    print('  HP record == T3 bytes: %s' % ok)
    ok = check(emu, 'PdStatArchive', b, 'PdStatArchive(heal record HP)') and ok
    ok = check(emu, 'PdStatArchive', M.pd_stat_archive_heal_record(47, 115, 'mp', 28, 47, 6, (1 << 32) | 2111104),
               'PdStatArchive(heal record MP)') and ok
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_attack=True)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent = sh, sh.profile, args, 0, []
    conn.log = lambda m: None
    conn.send = lambda n, b, src, quiet=False: sent.append((n, b, src))
    conn.monsters, conn.closed, conn.HOT_TICK_S = {}, True, 0.01
    pid = sh.profile.player_id
    pot = next(r['id'] for r in json.load(open(INV.ITEM_TABLE, encoding='utf-8')) if r.get('b28') == 2111103)
    sh.inv.slots[402], sh.death = [pot, 2], None
    sh.hp = 10
    conn.on_PuCharUseSkill_Heal(wire.msg('PuCharUseSkill_Heal', struct.pack('<QIiII', 2111103 | 1 << 32, 0, 402, 1, pid), b'\0'))
    names = [(n, s.split('(')[1][:12]) for n, _, s in sent]
    seq_rec = sent[0][1][-7] if sent else None
    seq_cast = sent[1][1][4 + 15 + 1 + 4 + 8] if len(sent) > 1 else None
    print('  potion answer: %s, record seq %s == cast seq %s' % (names, seq_rec, seq_cast))
    ok = ok and [n for n, _ in names] == ['PdStatArchive', 'PdSkillCast', 'PdStatArchive'] and 'heal record' in sent[0][2]
    ok = ok and seq_rec == seq_cast and M.read_vint(sent[0][1], 24)[0] == 10
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part33(emu):
    """area debuff (analysis/world/features/region-debuff.md): RegionTable -> EventSpaceTable -> BuffTable data path,
    T1 no-source tick record byte-identical, T3 buff element byte-identical, enter / tick / leave / re-enter / two
    regions / condition script / death / map change / A-B option on a fake connection."""
    global OK
    import types, time as _t, world_state as W
    print('\n== 33. area debuff (EventSpace PiBuffAttach / PiBuffDetach)')
    ok = True
    t1_tick = '5a72f028020000000000000000000200600000007c0600004409000000002700000009220001020300'
    b = M.pd_stat_archive_dot_tick(1660, 292, 3)
    print('  no-source tick == T1 318118 bytes: %s' % (b.hex() == t1_tick))
    ok = b.hex() == t1_tick and check(emu, 'PdStatArchive', b, 'PdStatArchive(area tick)') and ok
    t1_src = '5a72f02802000000000000000000020060000000ff08000046100000000067000000012200010203001d40107000d2721f0001ff'
    b = M.pd_stat_archive_hit_taken(2303, 518, 0, -3, M.HIT_DOT_TICK, 0x7010401D, 2061010, b=3)
    print('  monster-source tick == T1 6228950 bytes: %s' % (b.hex() == t1_src))
    ok = ok and b.hex() == t1_src
    t3_on = '5a72f028000000000000000000000202000000002e000000010000003c01000033980f0000000000000000000001f6281e51000000000000'
    print('  buff 1022003 ON == T3 2700096 bytes: %s' % (M.pd_stat_archive_buff(46, 316, 1022003, tick=0x511e28f6).hex() == t3_on))
    ok = ok and M.pd_stat_archive_buff(46, 316, 1022003, tick=0x511e28f6).hex() == t3_on
    sc = W.region_scripts(6020901)
    bt = W.buff_tick(1022003)
    print('  6020901 -> space %s enter %s leave %s; 1022003 tick %s' % (
        sc and sc['space'], sc and [(a['@'], a['v'][4]) for a in sc['enter']], sc and [(a['@'], a['v'][4]) for a in sc['leave']], bt))
    ok = ok and sc['space'] == 7020905 and [(a['@'], a['v'][4]) for a in sc['enter']] == [('PiBuffAttach', 1022003)] \
        and [(a['@'], a['v'][4]) for a in sc['leave']] == [('PiBuffDetach', 1022003)] \
        and bt == dict(stat='hp', per_tick=-30, tick_ms=2000, duration_ms=0)

    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_attack=True, region_dot_record='on')
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    conn = ep_server.Conn.__new__(ep_server.Conn)
    conn.sh, conn.p, conn.args, conn.id, sent = sh, sh.profile, args, 0, []
    conn.log = lambda m: None
    conn.send = lambda n, b, src, quiet=False: sent.append((n, b, src))
    conn.monsters, conn.closed, conn.REGION_FIRST_TICK_S = {}, False, 0.01
    conn.cur_map = 515
    pid = sh.profile.player_id
    sh.hp, sh.death = 500, None
    orig_tick = W.buff_tick
    W.buff_tick = lambda bid: dict(orig_tick(bid), tick_ms=40) if orig_tick(bid) else None   # 2 s -> 40 ms for the test
    es = lambda ids: wire.msg('PuChaEsNotify', struct.pack('<3f', 147.0, 97.0, -1.0), b'\x01',
                              struct.pack('<iI', -1, len(ids)) + b''.join(struct.pack('<I', i) for i in ids) + b'\0' * 4)
    is_tick = lambda x: x[0] == 'PdStatArchive' and 'region 6020901 buff 1022003 tick' in x[2]
    is_on = lambda x: 'buff 1022003' in x[2] and ' ON' in x[2]
    is_off = lambda x: 'buff 1022003' in x[2] and 'OFF' in x[2]
    try:
        conn.on_PuChaEsNotify(es([6020901]))
        _t.sleep(0.13)
        ticks = [x for x in sent if is_tick(x)]
        on1 = [x for x in sent if is_on(x)]
        r1 = [M.read_vint(x[1], 24)[0] for x in ticks]
        print('  enter: echo %s, ON %d, ticks %d HP %s, record form %s' % (sent[0][0], len(on1), len(ticks), r1,
              ticks and ticks[0][1][-15:].hex()))
        ok = ok and sent[0][0] == 'PdChaEsNotify' and len(on1) == 1 and len(ticks) >= 2 \
            and r1[:2] == [470, 440] and ticks[0][1] == M.pd_stat_archive_dot_tick(pid, 470, 30) and sh.hp == r1[-1]
        del sent[:]
        conn.on_PuChaEsNotify(es([]))
        hp_left = sh.hp
        _t.sleep(0.12)
        off = [x for x in sent if is_off(x)]
        print('  leave: OFF %d, ticks after leave %d, HP %d -> %d' % (len(off), len([x for x in sent if is_tick(x)]), hp_left, sh.hp))
        ok = ok and len(off) == 1 and not [x for x in sent if is_tick(x)] and sh.hp == hp_left and not sh.buffs.get(1022003)
        del sent[:]
        conn.on_PuChaEsNotify(es([6020901]))
        _t.sleep(0.03)
        on2 = [x for x in sent if is_on(x)]
        print('  re-enter: ON %d (new serial %s)' % (len(on2), sh.buffs.get(1022003, {}).get('serial')))
        ok = ok and len(on2) == 1 and sh.buffs[1022003]['serial'] != struct.unpack_from('<I', on1[0][1], 28)[0]
        # condition scripts are not run (OX quiz 6000301 -> 7000001 PiBuffCheck ...)
        del sent[:]
        conn.on_PuChaEsNotify(es([6020901, 6000301]))
        ok = ok and not [x for x in sent if 'buff 1014502' in x[2]]
        conn.on_PuChaEsNotify(es([6020901]))
        # death: the tick that reaches 0 = field death, then no more ticks
        del sent[:]
        sh.hp = 50
        _t.sleep(0.15)
        names = [x[0] for x in sent]
        dlg = names.count('PdOpenRebirthDlg')
        n_after = len(sent)
        _t.sleep(0.1)
        print('  death in area: HP %d, revive window %d, packets after death %d, buff kept %s' % (
            sh.hp, dlg, len(sent) - n_after, 1022003 in sh.buffs))
        ok = ok and sh.hp == 0 and sh.death is not None and dlg == 1 and len(sent) == n_after and 1022003 in sh.buffs
        # map change (revive / portal): every region counts as left
        del sent[:]
        conn._regions_clear('map change')
        print('  map change: OFF %d, regions %s' % (len([x for x in sent if is_off(x)]), conn.regions_in))
        ok = ok and len([x for x in sent if is_off(x)]) == 1 and not conn.regions_in and 1022003 not in sh.buffs
        # A/B: --region-dot-record off = HP-only archive
        sh.death, sh.hp, args.region_dot_record = None, 500, 'off'
        del sent[:]
        conn.on_PuChaEsNotify(es([6020901]))
        _t.sleep(0.03)
        conn.on_PuChaEsNotify(es([]))
        tk = [x for x in sent if is_tick(x)]
        print('  record off: tick packet %s' % (tk and tk[0][1].hex()))
        ok = ok and tk and tk[0][1] == M.pd_stat_archive_hp_mp(pid, hp=470)
    finally:
        W.buff_tick = orig_tick
        conn.closed = True
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part34(emu):
    """dungeon fixes 2026-10-06 (K feedback): mission entry packet with n missions (i5 crash), server collision of
    dungeon maps (catalog key lookup), reactor gate walls by state model + no unprovoked aggro through a closed gate
    (i6 Tira jail)."""
    global OK
    import types, world_state as W, reactor_machine as RM, dungeon as D
    print('\n== 34. dungeon fixes: mission packet / dungeon collision / reactor gates')
    ok = check(emu, 'PdDunNormalMissionProgressOnEnter', D.mission_enter([(0, 11), (0, 1)]), 'mission enter i5 (2 missions)')
    ok = ok and D.mission_enter([(0, 1)])[4:] == struct.pack('<III', 1, 0, 1)          # T1 i1 [1][0][1]
    # created equipment: the kind 3 entry carries the equipment record (T3 PrShopBuy form 05 <item> 0400 <dur>)
    import inventory as INV
    ents, _ = INV.Inventory().add(201470001, 1)
    print('  equipment entry %s (T3 shop record 053130020c04001e00)' % (ents and ents[0].hex()))
    ok = ok and ents and ents[0][3:].hex() == '053130020c04001e00' \
        and check(emu, 'PdStatArchive', M.pd_stat_archive_inv(899, ents), 'PdStatArchive(equipment entry)')
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_attack=False, uncaptured_maps=True)
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    c = ep_server.Conn.__new__(ep_server.Conn)
    c.sh, c.p, c.args, c.id = sh, sh.profile, args, 0
    c.log, c.send = (lambda m: None), (lambda *a, **k: None)
    m = 0x401809
    sh.profile.world.new_dungeon(m)
    c.cur_map, c.reactors = m, sh.profile.zone_reactors(m)
    cw = sh.collision.world(m)
    sh.collision.reset_entities(m)
    n = sum(c.reactor_walls(i, r) for i, r in c.reactors.items())
    door = min((i for i, r in c.reactors.items() if r['reactor'] == 15020012),
               key=lambda i: abs(c.reactors[i]['world'].pos[0] * 4 - 157) + abs(c.reactors[i]['world'].pos[1] * 4 - 125))
    closed_sight = c._gate_between(156, 144, 158, 107)
    legs, hits = sh.collision.monster_legs(m, 156, 144, 158, 107)
    closed_end = legs[-1][2:] if legs else None
    r = c.reactors[door]
    r['state'] = RM.state_index(RM.machine(15020012), 'Open')
    c.reactor_walls(door, r)
    open_sight = c._gate_between(156, 144, 158, 107)
    legs2, _ = sh.collision.monster_legs(m, 156, 144, 158, 107)
    print('  i6 collision %s, reactor walls %d; closed bars: sight blocked %s, monster stops at %s; open: sight blocked %s, '
          'monster reaches %s' % (cw and cw.stats(), n, closed_sight, closed_end, open_sight, legs2 and legs2[-1][2:]))
    ok = ok and cw is not None and n > 0 and closed_sight and not open_sight and closed_end and closed_end[1] > 110 \
        and legs2 and legs2[-1][3] < 112
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part35(emu):
    """character create / list / select / delete / restore (account_store.py; analysis/world/features/character-create.md):
    id encoder 7/7 capture pairs, PqChaCreate decode, PrChaCreate T1 2/2 byte-identical, original-reader checks of the
    list / create / select answers, roster flow on a fake connection in a temporary save directory."""
    global OK
    import types, tempfile, shutil, account_store as ACC
    print('\n== 35. character create / delete (multi-character account)')
    pairs = {45: 0x89707c1f, 46: 0x89707c08, 47: 0x89707cfb, 899: 0x897021f7, 1509: 0x8970b007, 2303: 0x897041bf, 4349: 0x89707fb6}
    ok = all(struct.unpack('<I', ACC.enc_u32(v))[0] == e and ACC.dec_u32(struct.pack('<I', e)) == v for v, e in pairs.items())
    print('  id encoder 7/7 capture pairs: %s' % ok)
    caps = [('f75e8514a9169b96580ea131717216eb870d360165bbef4269189d013d828cfc54566ab50600000048c555b13100320033003400897c7089'
             '7044dee17f8ee1e17f21c1e8e17f7c', 1509, 1,
             '3621dc4500000000e505000001000600000048c555b13100320033003400000000000000000000030201000000010000000101000000000000'
             '000000000171a2f70e053183f70e020001000000000575f8f70e0200040000010937fb0b01195efb0b00012985fb0b000000010919000c0000'
             '0000000000000000000000'),
            ('f75e8514a9169b96580ea131717216eb870d360165bbef4269189d013d828cfc54566ab50300000088d798b0e5b0167c70897062dee17fa0e1'
             'e17f21a1e8e17f89', 2303, 2,
             '3621dc4500000000ff08000002000300000088d798b0e5b0000000000000000000110201000000010000000101000000000000000000000181'
             'a2f70e055783f70e0200030001a4c9f70e0000058cf8f70e020004000001d93efb0b01e965fb0b0001f98cfb0b00000001f9df020c00018c91'
             'f60e014306f70e01f223f60e01d34af60e0001e471f60e000000000000')]
    for req, cid, slot, want in caps:
        r = ACC.parse_create(bytes.fromhex(req))
        s = ACC.new_character(cid, r)
        b = ACC.pr_cha_create(0, ACC.list_entry(s, slot))
        same = b.hex() == want
        print('  %s class %d -> job %d, skills %s, HP/MP %d/%d, PrChaCreate == T1: %s' % (
            r['name'], r['cls'], s['job'], sorted(s['skills']), s['hp'], s['mp'], same))
        ok = ok and same and check(emu, 'PrChaCreate', b, 'PrChaCreate(%s)' % r['name'])
    tmp = tempfile.mkdtemp(prefix='ep-acc-')
    try:
        args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                     public_host='127.0.0.1', no_save=False, autosave_s=0, monster_attack=False,
                                     uncaptured_maps=True, save_dir=tmp)
        logs, sent = [], []
        sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), logs.append)
        sh.save('selftest start')
        c = ep_server.Conn.__new__(ep_server.Conn)
        c.sh, c.p, c.args, c.id = sh, sh.profile, args, 0
        c.log, c.send = logs.append, (lambda name, body, src, quiet=False: sent.append((name, body, src)))
        first = sh.char_id
        c.on_PqChaCheckName(struct.pack('<I', 0x30613e38) + ACC._wstr(sh.char_name))
        taken = struct.unpack_from('<I', sent[-1][1], 4)[0] != 0
        c.on_PqChaCheckName(struct.pack('<I', 0x30613e38) + ACC._wstr('새캐릭'))
        free = struct.unpack_from('<I', sent[-1][1], 4)[0] == 0
        raw = bytes.fromhex(caps[0][0])
        req = raw[:36] + ACC._wstr('새캐릭') + raw[36 + 4 + 2 * 6:]
        c.on_PqChaCreate(req)
        created = sent[-1][0] == 'PrChaCreate' and struct.unpack_from('<I', sent[-1][1], 4)[0] == 0
        new_id = struct.unpack_from('<I', sent[-1][1], 8)[0]
        c.on_PqChaCreate(req)
        dup = struct.unpack_from('<I', sent[-1][1], 4)[0] == ACC.CREATE_SAME_NAME
        c.on_PqChaList(b'')
        lst = sent[-1][1]
        ok_list = struct.unpack_from('<I', lst, 8)[0] == 2 and check(emu, 'PrChaList', lst, 'PrChaList(2 characters)')
        c.on_PqChaSelect(struct.pack('<I', 0x4be18ef7) + ACC.enc_u32(new_id) + bytes(40))
        switched = sh.char_id == new_id and sh.job == 3 and sh.profile.player_id == new_id and sh.level == 1
        sel = sh.chaselect()
        sel_ok = check(emu, 'PrChaSelect', sel, 'PrChaSelect(new archer)')
        c.on_PqChaSelect(struct.pack('<I', 0x4be18ef7) + ACC.enc_u32(first) + bytes(40))
        back = sh.char_id == first and sh.profile.player_id == first
        c.on_PqChaDelete(struct.pack('<I', 0x7f58e066) + ACC.enc_u32(new_id) + bytes(32))
        c.on_PqChaList(b'')
        pending = b'\x02' + struct.pack('<I', ACC.DELETE_STAMP) in sent[-1][1]
        c.on_PqChaRestore(struct.pack('<I', 0x0091ce73) + ACC.enc_u32(new_id) + bytes(32))
        restored = not sh.account.find(new_id).get('delete')
        c.on_PqChaDelete(struct.pack('<I', 0x7f58e066) + ACC.enc_u32(new_id) + bytes(32))
        c.on_PuChaDeleteComplete(struct.pack('<I', 0x621ad7fb) + ACC.enc_u32(new_id))
        c.on_PqChaList(b'')
        gone = struct.unpack_from('<I', sent[-1][1], 8)[0] == 1 and os.path.isdir(os.path.join(tmp, 'deleted'))
        print('  name check taken %s / free %s, create %s (id %d), duplicate refused %s, list of 2 %s, select new %s, '
              'PrChaSelect reader %s, select back %s, delete pending %s, restore %s, delete complete %s' % (
                  taken, free, created, new_id, dup, ok_list, switched, sel_ok, back, pending, restored, gone))
        ok = ok and taken and free and created and dup and ok_list and switched and sel_ok and back and pending \
            and restored and gone
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part36(emu):
    """reactor autonomous timers + reactor areas (analysis/world/features/reactor-areas.md): 516 geysers 5020050 start by
    themselves (firstTimeoutBonus), spawner chains do not ('safe'), the 'active' state's EventSpace 7020902 attaches buff
    1022002 (HP -20 / 1 s) to a player within 2.5 and detaches it when the state ends; region ids keep working."""
    global OK
    import types, time as _t, reactor_machine as RM
    print('\n== 36. reactor timers / areas (geyser 516)')
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_attack=False,
                                 uncaptured_maps=True, reactor_auto='safe', region_dot_record='on')
    logs, sent = [], []
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), logs.append)
    c = ep_server.Conn.__new__(ep_server.Conn)
    c.sh, c.p, c.args, c.id, c.closed, c.zone_gen, c.monsters = sh, sh.profile, args, 0, False, 1, {}
    c.log = logs.append
    c.send = lambda name, body, src, quiet=False: sent.append((name, body, src))
    c.cur_map, c.regions_in = '516', set()
    c.reactors = sh.profile.zone_reactors(516)
    gey = sorted(i for i, r in c.reactors.items() if r['reactor'] == 5020050)
    c.reactor_autostart()
    auto = [m for m in logs if 'REACTOR auto timers' in m]
    started = auto and 'started %d' % len(gey) in auto[0]
    inst = min(gey, key=lambda i: (c.reactors[i]['world'].pos[0] - 125.88) ** 2 + (c.reactors[i]['world'].pos[1] - 143.72) ** 2)
    r = c.reactors[inst]
    states = RM.machine(5020050)
    sh.saved_pos, sh.hp = (125.88, 143.72, 0.88), 3000
    r['token'] = r.get('token', 0) + 1                                  # stop its own timer chain for the test
    r['state'] = RM.state_index(states, 'active')
    c.reactor_area(inst, r, states)
    _t.sleep(1.5)
    on = [s for n, b, s in sent if 'buff 1022002' in s and 'ON' in s]
    ticks = [s for n, b, s in sent if '1022002 tick' in s]
    r['state'] = RM.state_index(states, 'down')
    c.reactor_area(inst, r, states)
    _t.sleep(0.1)
    off = [s for n, b, s in sent if 'buff 1022002' in s and 'OFF' in s]
    c.closed = True
    for n, b, s in sent:
        if n == 'PdStatArchive' and '1022002' in s:
            check(emu, n, b, '%s %s' % (n, s[:40]))
    print('  516 geysers %d, auto log %s' % (len(gey), auto[0][:160] if auto else None))
    print('  active area: buff ON %d, ticks %d (HP %d), OFF after state change %d' % (len(on), len(ticks), sh.hp, len(off)))
    ok = bool(started) and len(on) == 1 and 1 <= len(ticks) <= 3 and sh.hp < 3000 and len(off) == 1 and not c.regions_in
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part37(emu):
    """original hit formula (analysis/world/features/damage-formula.md): the server's reduction rule == the client's
    function 0xa030f0 run in Unicorn (tools/combat_emu.py) for defence / absorb / level-difference cases; new-character
    rules (Tani / Aron start job + level 30 skills, T1 start position)."""
    global OK
    sys.path.insert(0, os.path.join(HERE, '..'))
    import combat_emu as CE, account_store as ACC
    print('\n== 37. original hit formula / new character start rules')
    e = CE.Emu()
    att = dict(physMeleeDamage=100, mainWeaponDps=100, physHit=100000, mainWeaponSlowness=1.0)
    ok = True
    for al, dl, d in ((10, 10, {}), (10, 10, dict(physDefense=400)), (30, 10, dict(physDefense=400)),
                      (10, 10, dict(physMeleeAbsorbBonus=0.25)), (10, 14, {}), (10, 20, {}), (10, 5, {})):
        r = next(x for x in (e.run(al, att, dl, d, sr={8: 1.0}, seed=s) for s in range(1, 60)) if x['result'] == 1)
        red = 0.25 * d.get('physDefense', 0) / (27 * al + 150) + d.get('physMeleeAbsorbBonus', 0) + 0.05 * (dl - al)
        red = min(max(red, -0.1), 1.0)
        mine = int(r['pre'] * (1 - red) + 1e-6)
        good = abs(mine - r['dmg']) <= 1
        print('  att L%d def L%d %s: client %d, server rule %d %s' % (al, dl, d, r['dmg'], mine, 'OK' if good else 'DIFF'))
        ok = ok and good
    for cls, job, lvl in (('bomby', 51, 30), ('aron', 45, 30), ('archer', 3, 1)):
        j = ACC.jobdb()[cls]
        print('  %s start job %s level %s skills %s' % (cls, ACC.start_job(cls)[1], ACC.start_job(cls)[2], j['skills']))
        ok = ok and ACC.start_job(cls)[1:] == (job, lvl) and len(j['skills']) >= 4
    ok = ok and ACC.START_MAP == 257 and abs(ACC.START_POS[0] - 65.107) < 0.01
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part38(emu):
    """bag size option (48 slots / tab, scrollable K bag window), inventory sort (PqInvenSort -> PrInvenSort with the
    inventory block), buff icon right click (PuCharDetachBuff: riding vehicle -> dismount, buff -> OFF), job change
    quest (QuestTable b39 -> PrChangeJobClass T1 form)."""
    global OK
    import types, char_store as CS, inventory as INV, progression as PG
    print('\n== 38. bag size / inventory sort / buff right click / job change')
    ok = True
    try:
        args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                     public_host='127.0.0.1', no_save=True, autosave_s=0, monster_attack=False,
                                     uncaptured_maps=True, bag_size=48)
        sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
        ok = check(emu, 'PrChaSelect', sh.chaselect(), 'PrChaSelect(bag 48)') and CS.TOTAL == 30 + 6 * 48 + 24 and ok
        sent = []
        c = ep_server.Conn.__new__(ep_server.Conn)
        c.sh, c.p, c.args, c.id = sh, sh.profile, args, 0
        c.log, c.send = (lambda m: None), (lambda name, body, src, quiet=False: sent.append((name, body, src)))
        inv = sh.inv
        for s in [k for k in inv.slots if 400 <= k < 400 + 48]:
            inv.slots.pop(s); inv.records.pop(s, None)
        inv.slots.update({430: [203010101, 2], 401: [203011101, 3], 445: [203010101, 4], 410: [203020101, 1]})
        c.on_PqInvenSort(bytes.fromhex('9727ab0e01542f1e0100000000000000'))
        b = sent[-1][1]
        ok = check(emu, 'PrInvenSort', b, 'PrInvenSort(sorted tab 1)') and ok
        tab = sorted((s, e) for s, e in inv.slots.items() if 400 <= s < 448)
        print('  sorted tab 1: %s' % tab)
        ok = ok and [s for s, _ in tab] == [400, 401, 402] and tab[0][1] == [203010101, 6]
        sh.riding = 24000001
        c.on_PuCharDetachBuff(bytes.fromhex('61cf6a37') + (24000001).to_bytes(4, 'little'))
        ok = ok and sh.riding is None and 'dismount' in sent[-1][2]
        c.sh.job = 31
        c._change_job(PG.quest_job_change(3355), 'quest 3355')
        jb = sent[-1][1]
        ok = ok and sh.job == 32 and jb[-1] == 32 and check(emu, 'PrChangeJobClass', jb, 'PrChangeJobClass(Narin)')
        print('  quest 3355 -> job %s, 3557 -> %s, 3374 -> %s' % (PG.quest_job_change(3355), PG.quest_job_change(3557), PG.quest_job_change(3374)))
        ok = ok and PG.quest_job_change(3557) == 18
    finally:
        CS.set_bag_size(24); INV.BAG_SIZE = 24
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part39(emu):
    """2026-10-07 (5) K feedback: server-judged area skill hits (hammer throw / spin, T1 51 B record), 미끄러지기
    (PuCharUseSkill_Teleport answer), item delete (PqInvenRemove), K random box (폴로의 낡은 장난감 644 items + draw
    count), ride / buff re-send after a zone ack (T1 84 B), veteran / chief rank rolls, pack aggro."""
    global OK
    import types, random, collections, threading, inventory as INV, world_state as W
    print('\n== 39. area skills / slide / item delete / random box / ride+buff resync / ranks / pack aggro')
    ok = True
    # T1-20260929-030325 t 265.921 hammer throw hit, rebuilt
    t1 = bytes.fromhex('5a72f028020000000000000000000200600000001010107000000000006700000002300001021100830300000083f520000100')
    b = M.pd_stat_archive_area_hit(0x70101010, 0, 17, 899, 2160003, 1)
    ok = check(emu, 'PdStatArchive', b, 'PdStatArchive(area hit)') and b == t1 and ok
    print('  area hit record == T1 51 B: %s' % (b == t1))
    t1b = bytes.fromhex('5a72f02800000000000000000000020200000000830300000200000031f30100360f1100000000000000000000000000000000'
                        '000000000031f30100360f110000000000000000000001c3faa36a000000000000')
    bb = M.pd_stat_archive_buffs(899, [(127793, 1118006, False, 0), (127793, 1118006, True, 1789131459)])
    ok = ok and bb == t1b and check(emu, 'PdStatArchive', bb, 'PdStatArchive(buff resync)')
    print('  buff resync archive == T1 84 B: %s' % (bb == t1b))
    ap3, ap7 = W.skill_area(2160003), W.skill_area(2160007)
    print('  SrAreaEvent 2160003 %s targets %d; 2160007 %s targets %d' % (ap3, W.skill_max_targets(2160003), ap7, W.skill_max_targets(2160007)))
    ok = ok and ap3['range'] == 9.0 and ap7['ticks'] == 5 and abs(ap7['radius'] - 3.0) < 1e-6
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_attack=False,
                                 uncaptured_maps=True, bag_size=24, monster_move=False, pack_aggro='on')
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    sent = []
    c = ep_server.Conn.__new__(ep_server.Conn)
    c.sh, c.p, c.args, c.id = sh, sh.profile, args, 0
    c.log, c.send = (lambda m: None), (lambda name, body, src, quiet=False: sent.append((name, body, src)))
    c.closed, c.zone_gen, c.cur_map, c.breakables, c.ai_lock = False, 1, 259, {}, threading.Lock()
    c.player_pos, c.player_dir, c.area_events = (400, 400), 3, set()
    sh.level = 48
    mk = lambda mid, x, y, pt=None: dict(hp=50000, max_hp=50000, monster=mid, level=22, pos=(x, y), seg=None, state='idle',
                                         world=types.SimpleNamespace(point=pt, rank=0) if pt is not None else None)
    near, far, path = mk(3010001, 404, 400), mk(3010001, 480, 480), mk(3010001, 420, 401)
    c.monsters = {0x70100001: near, 0x70100002: far, 0x70100003: path}
    c._area_pass(2160003, 3, ap3, (400, 400), (436, 400), set(), 1, 1)       # 9 world east
    hit = sorted(src.split(' hit ')[1][:10] for n, _, src in sent if 'area skill 2160003' in src)
    print('  hammer throw east 9 m: hits %s, far monster untouched %s' % (hit, far['hp'] == 50000))
    ok = ok and hit == ['0x70100001', '0x70100003'] and far['hp'] == 50000 and near['hp'] < 50000
    for n, bd, _ in sent:
        if n == 'PdStatArchive':
            ok = check(emu, n, bd, 'PdStatArchive(area hit gen)') and ok
    # slide: K request (2026-10-07 log) -> cooldown 5000 (L2) + PdSkillCast
    sent[:] = []
    body = wire.u32(wire.class_hash('PuCharUseSkill_Teleport')) + struct.pack('<QIiBHHB3f', (2 << 32) | 2160010, 0x0934583d, -1, 6,
                                                                                         774, 861, 1, 193.64, 211.41, -6.01)
    c.on_PuCharUseSkill_Teleport(body)
    names = [n for n, _, _ in sent]
    print('  slide answer %s, player pos %s' % (names, c.player_pos))
    ok = ok and names[:2] == ['PdStatArchive', 'PdSkillCast'] and 'cooldown 5000' in sent[0][2] and c.player_pos == (775, 846)
    ok = check(emu, 'PdSkillCast', sent[1][1], 'PdSkillCast(slide)') and ok
    # item delete
    sent[:] = []
    sh.inv.slots[205] = [203010101, 3]
    c.on_PqInvenRemove(wire.u32(wire.class_hash('PqInvenRemove')) + struct.pack('<Ii', 205, -1))
    ok = ok and 205 not in sh.inv.slots and sent and sent[-1][0] == 'PrInvenRemove'
    ok = check(emu, 'PrInvenRemove', sent[-1][1], 'PrInvenRemove(slot 205 x3)') and ok
    ok = ok and sent[-1][1][4] == 1                     # +0xc != 0 = success (T1 handler 0xaabb80)
    # shop sell: rebuy element carries the sell price (T3 form), server list in the client's order (append, 12 max)
    sh.inv.rebuy[:] = [(203010101, 1)] * 12
    sh.inv.slots[206] = [202010004, 1]
    sent[:] = []
    c.on_PqShopSell(wire.u32(wire.class_hash('PqShopSell')) + struct.pack('<II', 206, 1))
    sb = sent[-1][1]
    price = struct.unpack_from('<I', sb, len(sb) - 10)[0]
    print('  sell rebuy price %d, rebuy list %d, last %s' % (price, len(sh.inv.rebuy), sh.inv.rebuy[-1]))
    ok = ok and price == 15 and len(sh.inv.rebuy) == 12 and sh.inv.rebuy[-1] == (202010004, 1)   # T3: 202010004 -> 15
    ok = check(emu, 'PrShopSell', sb, 'PrShopSell(rebuy price)') and ok
    # own character id in PrChaSelect (T1 reader 0xa12a60 +0x2f0 -> drop owner check): a new character's own id
    import account_store as AS, char_store as CS
    d901 = dict(CS.default_state(), char_id=901)
    sel = CS.serialize_chaselect(CS.template()['segments'], CS.chaselect_state(d901))
    print('  PrChaSelect(901) carries enc(901) %s, not enc(899) %s' % (AS.enc_u32(901) in sel, AS.enc_u32(899) not in sel))
    ok = ok and AS.enc_u32(901) in sel and AS.enc_u32(899) not in sel
    ok = check(emu, 'PrChaSelect', sel, 'PrChaSelect(char 901)') and ok
    # ground item: owner -> anyone, then expiry (T1 120 s / 180 s; shortened here)
    c.GROUND_OWNER_S, c.GROUND_LIFE_S = 0.05, 0.1
    gi = sh.new_item_inst()
    sh.ground[gi] = dict(item=202010004, count=1, money=0)
    sent[:] = []
    c._ground_timers(gi)
    time.sleep(0.3)
    names = [n for n, _, _ in sent]
    print('  ground item timers: %s, still on ground %s' % (names, gi in sh.ground))
    ok = ok and names == ['PdItemOwnershipChange', 'PcZoRemove'] and gi not in sh.ground
    ok = check(emu, 'PdItemOwnershipChange', sent[0][1], 'PdItemOwnershipChange(anyone)') and ok
    ok = ok and sent[0][1][4:] == struct.pack('<I', gi) + bytes(6)      # T1 form [inst][0][0][0]
    del c.GROUND_OWNER_S, c.GROUND_LIFE_S
    # K random box
    u = INV.item_use(203069120)
    rng = random.Random(7)
    cnt = collections.Counter(len(INV.random_item_gives(u['actions'][0][1], rng)) for _ in range(4000))
    print('  폴로의 낡은 장난감 draws per use %s (K 50/36/12/2 %%)' % sorted(cnt.items()))
    ok = ok and set(cnt) == {1, 2, 3, 4} and 0.45 < cnt[1] / 4000 < 0.55
    # ride + buff re-send after a zone ack
    sent[:] = []
    sh.riding = 24000001
    sh.buffs = {1118006: dict(serial=0x3001, buff=1118006, t=time.time() - 10, dur=1800000, tick=None, timer=True)}
    c._resync_ride_buffs('selftest')
    names = [(n, src.split('(')[1][:20]) for n, _, src in sent]
    print('  zone ack resync: %s' % names)
    ok = ok and len(sent) == 2 and 'ride vehicle' in sent[0][2] and 'active buffs' in sent[1][2]
    ok = check(emu, 'PdStatArchive', sent[1][1], 'PdStatArchive(buff resync gen)') and ok
    save = sh.to_save()
    ok = ok and save['buffs'] and save['buffs'][0]['buff'] == 1118006
    # T3 form: ride + buffs inside the PdChaMoveZone (original reader), then no re-send after the ack
    mz = W.pd_cha_move_zone(259, 899, (65.1, 285.9, -3.3), 12345)
    mz2, n = c._move_zone_with_buffs(mz)
    ok = check(emu, 'PdChaMoveZone', mz2, 'PdChaMoveZone(+ride +1 buff)') and n == 2 and len(mz2) > len(mz) + 2 * 28 and ok
    sent[:] = []
    c._resync_ride_buffs('selftest after movezone')
    ok = ok and sent == []
    t3 = bytes.fromhex('057a6e6b0100000002010000010000000000000002010000f61903512e00000002000000340000004b750f000000000000000000'
                       '0001f6190351438f000000000013000000360f110000000000000000000001f61903518a4b140000000000abbb8b428c844f'
                       '414c154ac0ffffffff000000000000000000000000000000000000000100')
    ok = check(emu, 'PdChaMoveZone', t3, 'PdChaMoveZone(T3 132 B)') and ok
    # attack while riding -> ride OFF + @smoke first (T1 3/3), buff right click by element serial
    sent[:] = []
    c._auto_dismount('selftest attack')
    ok = ok and [n for n, _, _ in sent] == ['PdStatArchive', 'PdZoneEffect'] and sh.riding is None and len(sent[1][1]) == 36
    sent[:] = []
    c.on_PuCharDetachBuff(wire.u32(wire.class_hash('PuCharDetachBuff')) + wire.u32(0x3001))
    ok = ok and not sh.buffs and sent and 'OFF' in sent[-1][2]
    print('  movezone list %d entries, T3 132 B read; dismount on attack + smoke; right click serial -> OFF: %s' % (n, ok))
    sh.riding, sh.buffs = None, {}
    # ranks
    rng = random.Random(3)
    p = {'raw_attrs': {'spawnVeteranPb': 'P62914', 'spawnChiefPb': 'P10485'}}
    rc = collections.Counter(W.roll_rank(p, rng) for _ in range(20000))
    hp = [W.monster_max_hp(3070001, 80, r) for r in (0, 2, 3)]
    print('  rank rolls %s; HP normal / veteran / chief %s; xp x %s / %s' % (sorted(rc.items()), hp, W.rank_mod('xp', 2), W.rank_mod('xp', 3)))
    ok = ok and 900 < rc[2] < 1500 and 120 < rc[3] < 300 and hp[1] == 2 * hp[0] and hp[2] == 4 * hp[0]
    pd = W.pd_monster_appear(0x70100009, 3070001, 80, hp[2], 100, 100, 3)
    ok = check(emu, 'PcMonsterAppear', pd, 'PcMonsterAppear(chief)') and ok
    # pack aggro: same spawn point within 6 world joins, another point does not
    args.monster_move = True
    pt_a, pt_b = {'n': 'a'}, {'n': 'b'}
    a1, a2, b1 = mk(3010001, 400, 400, pt_a), mk(3010001, 410, 400, pt_a), mk(3010001, 405, 400, pt_b)
    c.monsters = {1: a1, 2: a2, 3: b1}
    joined = []
    c._ai_alert = lambda i, m: joined.append(i)
    c._pack_alert(1, a1, 'selftest')
    print('  pack aggro from 1: joined %s' % joined)
    ok = ok and joined == [2]
    OK = OK and ok
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def part40(emu):
    """2026-10-11 T3 static verification follow-ups (analysis/reports/t3-static-verification.md): rogue bubbles (StatArchive
    bit 3 u16, SrDamage field 14 gain, cost type 16, cap 800), BuffTable b18/b19 next buffs (food 15 s, same level),
    ApplyStatModifierList float32 truncation (0x582360), monster state 4 -> 5 for the head HP bar (0x7005F0)."""
    global OK
    import types, threading, inspect, inventory as INV, progression as PG, world_state as W
    print('\n== 40. bubbles / next buffs / stat modifier rounding / HP bar state')
    ok = True
    # 1 packet: bit 3 alone and with HP / MP, read completely by the original reader
    b = M.pd_stat_archive_hp_mp(899, fp=350)
    ok = check(emu, 'PdStatArchive', b, 'PdStatArchive(FP 350)') and ok
    ok = ok and b[4] == 0x08 and b[-2:] == struct.pack('<H', 350)
    ok = check(emu, 'PdStatArchive', M.pd_stat_archive_hp_mp(899, hp=500, mp=200, fp=800), 'PdStatArchive(HP MP FP)') and ok
    ok = ok and M.pd_stat_archive_hp_mp(899, hp=5, mp=6) == M.pd_stat_archive_hp_mp(899, hp=5, mp=6, fp=None)
    # 2 data
    g1, g2, g11 = W.skill_fp_gain(2040001), W.skill_fp_gain(2040002), W.skill_fp_gain(2040011)
    c3, c1 = W.skill_fp_cost(2040003), W.skill_fp_cost(2040001)
    print('  fpGain 2040001 %s 2040002 %s 2040011 %s; bubble cost 2040003 %s 2040001 %s; MP 2040002 L1 %s' % (
        g1, g2, g11, c3, c1, W.skill_mp_cost(2040002, 1)))
    ok = ok and g1 == (10, 5) and g2 == (18, 9) and g11 == (35, 0) and c3 == 100 and c1 == 0
    ok = ok and W.skill_fp_gain(2010002) == (0, 0) and W.skill_mp_cost(2040002, 1) == 1
    # 3 server: gain / sub weapon / cap / cost / off
    args = types.SimpleNamespace(durability_loss='off', stat_cfg=None, exp_set=None, game_port=None, port=PORT,
                                 public_host='127.0.0.1', no_save=True, autosave_s=0, monster_attack=False,
                                 uncaptured_maps=True, bag_size=24, monster_move=False, fp='on', next_buff='on')
    sh = ep_server.Shared(args, ProfileT1(entry_batch='zone', uncaptured_maps=True), lambda m: None)
    sent = []
    c = ep_server.Conn.__new__(ep_server.Conn)
    c.sh, c.p, c.args, c.id = sh, sh.profile, args, 0
    c.log, c.send = (lambda m: None), (lambda name, body, src, quiet=False: sent.append((name, body, src)))
    c.closed, c.zone_gen = False, 1
    sh.death, sh.fp = None, 0
    sh.inv.slots.pop(17, None)
    c._fp_gain(2040001, 1, 'test')
    fp_main = sh.fp
    dagger = next(r['id'] for r in json.load(open(INV.ITEM_TABLE, encoding='utf-8')) if r.get('b45') == 26)   # 단검
    sh.inv.slots[17] = [dagger, 1]
    c._fp_gain(2040001, 1, 'test')
    fp_sub = sh.fp - fp_main
    sh.fp = 795
    c._fp_gain(2040001, 1, 'test')
    capped = sh.fp
    sent[:] = []
    c._skill_mp(wire.u32(wire.class_hash('PuCharUseSkill_Dd')) + struct.pack('<I', 2040003), 'test')
    after_cost = sh.fp
    last = sent[-1][1] if sent else b''
    print('  gain main %d, +sub weapon %d, cap %d, after 코브라의 일격 %d, archive tail %s' % (
        fp_main, fp_sub, capped, after_cost, last[-2:].hex()))
    ok = ok and fp_main == 10 and fp_sub == 15 and capped == 800 and after_cost == 700 and last[-2:] == struct.pack('<H', 700)
    args.fp = 'off'
    sh.fp, n0 = 0, len(sent)
    c._fp_gain(2040001, 1, 'test')
    ok = ok and sh.fp == 0 and len(sent) == n0
    args.fp = 'on'
    sh.inv.slots.pop(17, None)
    # 4 next buffs
    nf, nl = W.next_buff(1112072), W.next_buff(1060300)
    print('  next buff food 1112072 -> %s, 절대 보호 L21 1060300 -> %s (b8 %s)' % (nf, nl, (W.buff_row(nl[0]) or {}).get('b8')))
    ok = ok and nf == (1114072, 15000) and nl == (1060328, 0) and (W.buff_row(1060328) or {}).get('b8') == 21
    ok = ok and W.next_buff(1060280) == (1060308, 0) and W.next_buff(1114072) == (None, 0)
    sent[:] = []
    sh.buffs = {}
    real_timer, timers, pend, attached, early, expiry = threading.Timer, [], [], False, True, None
    threading.Timer = lambda t, f, a=(): types.SimpleNamespace(daemon=True, start=lambda: timers.append((t, f, a)))
    try:
        c._buff_on(1112072, 'test food')
        pend = [(t, a) for t, f, a in timers if f == c._buff_next]
        c._buff_next(*pend[0][1])                                       # 15 s later, still eating
        attached = any(bf['buff'] == 1114072 for bf in sh.buffs.values())
        sh.buffs, timers[:] = {}, []                                    # ended before 15 s -> nothing
        c._buff_on(1112072, 'test food 2')
        c._buff_off(1112072, 'test early end')
        c._buff_next(*[a for t, f, a in timers if f == c._buff_next][0])
        early = any(bf['buff'] == 1114072 for bf in sh.buffs.values())
        sh.buffs, timers[:] = {}, []                                    # b19 = 0 -> at natural expiry, same level
        s3 = c._buff_on(1060300, 'test 절대 보호 L21')
        c._buff_expire((W.buff_row(1060300) or {}).get('b1'), s3)
        expiry = [bf['buff'] for bf in sh.buffs.values()]
    finally:
        threading.Timer = real_timer
    print('  food: delay %s s -> 1114072 attached %s; ended early -> attached %s; 절대 보호 L21 expiry -> %s' % (
        pend[0][0] if pend else None, attached, early, expiry))
    ok = ok and bool(pend) and abs(pend[0][0] - 15.0) < 1e-6 and attached and not early and expiry == [1060328]
    # 5 ApplyStatModifierList
    cases = [(PG.apply_stat_mod_int(10, 0, 30), 13), (PG.apply_stat_mod_int(10, 0, 30, direct=True), 12),
             (PG.apply_stat_mod_int(1000, 0, -20), 800), (PG.apply_stat_mod_int(10, 0, -15), 9),
             (PG.apply_stat_mod_int(999, 0, 10, cap=1050), 1050), (PG.apply_stat_mod_int(100, 25, 0), 125)]
    print('  stat modifier (got, want): %s' % cases)
    ok = ok and all(a == b for a, b in cases)
    # 6 HP bar: alert 4 then combat 5 (the client shows the head bar only in 5) - unchanged server flow
    src = inspect.getsource(ep_server.Conn._ai_alert) + inspect.getsource(ep_server.Conn._ai_aggro)
    ok = ok and 'pd_intel_change_state(inst, 4, pid)' in src and 'pd_intel_change_state(inst, 5, pid)' in src
    OK = OK and bool(ok)
    print('  -> %s' % ('OK' if ok else 'FAIL'))


def main():
    emu = de.DeserEmu()
    prof = ProfileT1()
    part1(emu, prof)
    part2(prof)
    part3(emu, prof)
    part4()
    part5(emu)
    part6(emu)
    part7(emu)
    part8(emu)
    part9(emu)
    part10(emu)
    part11(emu)
    part12(emu)
    part13(emu)
    part14(emu)
    part15(emu)
    part16(emu)
    part17(emu)
    part18(emu)
    part19(emu)
    part20(emu)
    part21(emu)
    part22(emu)
    part23(emu)
    part24(emu)
    part25(emu)
    part26(emu)
    part27(emu)
    part28(emu)
    part29(emu)
    part30(emu)
    part31(emu)
    part32(emu)
    part33(emu)
    part34(emu)
    part35(emu)
    part36(emu)
    part37(emu)
    part38(emu)
    part39(emu)
    part40(emu)
    print('\nRESULT:', 'ALL OK' if OK else 'FAILURE')
    sys.exit(0 if OK else 1)


if __name__ == '__main__':
    main()
