"""Compare one T1 and one T2 decoded nettrace session (read-only).

    python tools/net_compare.py analysis/net/T1-20260929-030325 analysis/net/T2-20260929-031832 [--out DIR]

Writes (default) analysis/net/compare/<T1 session>__<T2 session>/compare.md + compare.json.
Session folders are opened read-only; sha256 of events.jsonl / decoded.jsonl is taken before and
after the run and checked against analysis/net/.<session>.events.sha256 when present.

  1. connection labels   packets are split at every S2C PcFirstMessage (sock connect is only
                         supporting evidence: some sessions do not record it). Label = first C2S
                         request: PqLogin=login / PqWorldMoveIn=world / PuChaEnterServer=game.
  2. phases              anchor messages of the packet flow (not marks) start phases; marks are
                         listed as supporting info only (their time may lag the action).
  3. folding             noise classes (Sync, position, monster movement, ...) are counted per
                         phase instead of listed; other repeats are folded (period 1..3).
  4. class sets          per phase kind and overall: common / T1 only / T2 only.
  5. same class          lengths, top-level field counts, type layout diff, constant values
                         (masked); common structures (length-prefixed hex blocks, values reused
                         across messages) are reported as observed structure only (no meaning).
  6. masking             strings -> <str:N>/<hex:N>, 64-bit values -> <i64>, sensitive classes keep
                         only ints <= 255, account/character ints masked everywhere, other ints
                         > 2^24 that are not a game-data id of the session's own set -> <int>.
  7. ids                 game-data ids (ref / positional / map / runtime lookup) are checked against
                         the session's OWN set (extracted/T1 or extracted/T2); the other set is
                         shown for reference only.
This tool does not interpret token blocks or PIN2: it reports observed message flow.
"""
import argparse, collections, difflib, hashlib, json, os, re, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sys.path.insert(0, os.path.join(ROOT, 'tools'))
SCHEMA = os.path.join(ROOT, 'analysis', 'net', 'msg-schema.json')
GAMEDB = {'T1': os.path.join(ROOT, 'extracted', 'T1', 'GameDb', '@th'),
          'T2': os.path.join(ROOT, 'extracted', 'T2', 'GameDb', '@th')}

# ---- 1/2. connections and phases -------------------------------------------------------
CONN_LABEL = {'PqLogin': 'login', 'PqWorldMoveIn': 'world', 'PuChaEnterServer': 'game'}
CONN_PHASE = {'login': 'LOGIN', 'world': 'WORLD_ENTER', 'game': 'SERVER_ENTER'}
ANCHOR = {('C2S', 'PqWorldList'): 'WORLD_SELECT', ('C2S', 'PqChaList'): 'CHA_LIST',
          ('C2S', 'PqUserPin2Check'): 'PIN2', ('C2S', 'PqUserPin2Register'): 'PIN2',
          ('C2S', 'PqChaSelect'): 'CHA_SELECT', ('S2C', 'PdChaMoveServer'): 'MOVE_SERVER',
          ('S2C', 'PdChaMoveZone'): 'ZONE_ENTER', ('C2S', 'PuEnterPortal'): 'PORTAL',
          ('C2S', 'PqChaOut'): 'CHA_OUT', ('C2S', 'PqWorldLeave'): 'WORLD_LEAVE',
          ('C2S', 'PuTransferChannel'): 'CHANNEL_MOVE'}
NOMERGE = {'ZONE_ENTER', 'MOVE_SERVER', 'LOGIN', 'WORLD_ENTER', 'SERVER_ENTER'}
# C2S messages the client sends by itself right after PdChaMoveZone (observed in T1-1 and T2-A);
# the first other C2S (a user action) or ZONE_WINDOW ms ends ZONE_ENTER and starts PLAY.
ENTRY_C2S = {'PuNpcMapPosNotify', 'PuChaMoveZoneAck', 'PqAchvInit', 'PqEsaleQueryMySales',
             'PqCsGetInventory', 'PqCsGetBalance', 'PuChaPosNotify', 'PuLeaveLog_Login',
             'PuLeaveLog_Position', 'PuDevLog', 'PqSyncTick', 'PqSyncDateTime'}
ZONE_WINDOW = 5000
PHASE_DESC = {'LOGIN': '로그인 서버 연결 ~ PrLogin', 'WORLD_SELECT': 'PqWorldList ~ PrWorldSelect',
              'WORLD_ENTER': '월드 연결 ~ PqWorldMoveIn/PqAuthLogin', 'CHA_LIST': 'PqChaList ~ 다음 앵커',
              'PIN2': 'PqUserPin2Check / PqUserPin2Register (C2S) ~ 다음 앵커',
              'CHA_SELECT': 'PqChaSelect ~ PdChaMoveServer 또는 PdChaMoveZone',
              'MOVE_SERVER': 'PdChaMoveServer ~ 연결 종료 (별도 게임 서버로 이동)',
              'SERVER_ENTER': '게임 서버 연결 ~ PuChaEnterServer ~ PdChaMoveZone',
              'ZONE_ENTER': 'PdChaMoveZone ~ 첫 사용자 행동 C2S (또는 %d ms)' % ZONE_WINDOW,
              'PLAY': '맵 진입 이후 플레이', 'PORTAL': 'PuEnterPortal ~ PdChaMoveZone',
              'CHA_OUT': 'PqChaOut ~ PqChaList', 'WORLD_LEAVE': 'PqWorldLeave ~ PqWorldList',
              'CHANNEL_MOVE': 'PuTransferChannel ~ 다음 앵커', 'PRE': '첫 PcFirstMessage 이전'}

# ---- 3. folding ---------------------------------------------------------------------------
NOISE = {'PqSyncTick', 'PrSyncTick', 'PqSyncDateTime', 'PrSyncDateTime', 'PuChaPosNotify',
         'PuLeaveLog_Position', 'PdIntelIdlePathMove', 'PdIntelChangeState', 'PcIntelMoveTo',
         'PcIntelMoveApproach', 'PcIntelMoveStop', 'PdAchvUpdateMission', 'PdFunEventInit',
         'PdFunEventTimeChanged', 'PuDevLog', 'PuNpcMapPosNotify'}
LIST_MAX = 45

# ---- 6. masking ---------------------------------------------------------------------------
SENSITIVE = {'PqLogin', 'PrLogin', 'PqAuthLogin', 'PrAuthLogin', 'PcKeyAuthRequest', 'PqKeyAuthRequest',
             'PrKeyAuthRequest', 'PqChaSelect', 'PcFirstMessage', 'PuLeaveLog_Login', 'PqUserPin2Check',
             'PqUserPin2Register', 'PrUserPin2Check', 'PrUserPin2Register', 'PrChaList', 'PrChaSelect',
             'PdChaMoveServer', 'PuChaEnterServer', 'PrWorldSelect', 'PqWorldMoveIn', 'PqWorldSelect'}
# account / character ints (>= 100000) found here are masked in every message of the session
ACCOUNT_SRC = {'PqLogin', 'PrLogin', 'PqAuthLogin', 'PrAuthLogin', 'PqChaSelect', 'PrChaList',
               'PuLeaveLog_Login', 'PcKeyAuthRequest'}
HEX = re.compile(r'^[0-9a-fA-F]+$')

# ---- 7. ids (same mapping as tools/local_server/offline_check.py) --------------------------
REFMAP = {'0xea46cc': 'ItemTable', '0xea4590': 'ItemStatPresetTable', '0xea4694': 'NpcTable',
          '0xea4598': 'ReactorTable', '0xea463c': 'RegionTable', '0xea470c': 'QuestTable',
          '0xea4708': 'VehicleTable', '0xea4584': 'AchvTable', '0xea4560': 'BuffTable',
          '0xea46a0': 'SkillTable', '0xea46d0': 'MonsterTable'}
POS = {'PdNpcAppear': [(1, 'NpcTable')], 'PdNpcPosNotify': [(1, 'NpcTable')],
       'PcMonsterAppear': [(1, 'MonsterTable')], 'PdReactorAppear': [(1, 'ReactorTable')],
       'PrQuestAccept': [(0, 'QuestTable')], 'PdItemSpawn': [(1, 'ItemTable')],
       'PdVehicleAcquired': [(1, 'VehicleTable')], 'PdChaMoveZone': [(1, 'Map')],
       'PdEnterEield': [(0, 'Map')]}


def sha(p):
    h = hashlib.sha256()
    with open(p, 'rb') as f:
        for b in iter(lambda: f.read(1 << 20), b''):
            h.update(b)
    return h.hexdigest()


def top(p):
    f = p.get('fields')
    if isinstance(f, dict):
        return f.get('v')
    return f


class Session:
    def __init__(self, path):
        self.path = os.path.abspath(path)
        self.name = os.path.basename(self.path.rstrip('\\/'))
        self.files = {n: os.path.join(self.path, n) for n in ('events.jsonl', 'decoded.jsonl')}
        self.hash_before = {n: sha(p) for n, p in self.files.items()}
        with open(self.files['decoded.jsonl'], 'r', encoding='utf-8') as f:
            self.ev = [json.loads(l) for l in f]
        self.meta = next(e for e in self.ev if e['ev'] == 'session')
        self.set = self.meta['set']
        self.pk, self.marks, self.connects = [], [], []
        seen = set()
        for e in self.ev:
            if e['ev'] == 'pkt':
                self.pk.append(e)
            elif e['ev'] == 'mark':
                self.marks.append(dict(text=e.get('text'), t=e.get('t'), pkt_index=len(self.pk)))
            elif e['ev'] == 'sock' and e.get('fn') == 'connect':
                k = (e['sock'], round(e.get('wall', 0), 1))        # T1 agents log every connect twice
                if k not in seen:
                    seen.add(k); self.connects.append(e)
        self.decode_fail = sum(1 for p in self.pk if p.get('decode_error') or p.get('fields') is None)
        self.data_ids = all_data_ids(self.set)
        self.account_ints = set()
        for p in self.pk:
            if p['cls'] in ACCOUNT_SRC:
                ints_of(top(p), self.account_ints, 100000)
        self.account_ints -= self.data_ids

    def verify_unchanged(self):
        after = {n: sha(p) for n, p in self.files.items()}
        stored = os.path.join(os.path.dirname(self.path), '.%s.events.sha256' % self.name)
        ref = open(stored).read().split()[0] if os.path.exists(stored) else None
        return dict(before=self.hash_before, after=after, unchanged=after == self.hash_before,
                    stored_events_sha256=ref,
                    matches_stored=(ref == after['events.jsonl']) if ref else None)


def ints_of(v, out, lo):
    if isinstance(v, bool):
        return
    if isinstance(v, int):
        if abs(v) >= lo: out.add(v)
    elif isinstance(v, list):
        for x in v: ints_of(x, out, lo)
    elif isinstance(v, dict):
        if 'ref' in v: return
        for k, x in v.items():
            if k != '@': ints_of(x, out, lo)


# ---- masking -------------------------------------------------------------------------------
BIG = 1 << 24     # ints above this that are not a game-data id of the session's set are masked
                  # (runtime object handles, instance keys, float bits, ...)


def mask(v, cls, s):
    if isinstance(v, bool):
        return v
    if isinstance(v, str):
        if not v: return ''
        return '<hex:%d>' % len(v) if HEX.match(v) and len(v) % 2 == 0 and len(v) >= 8 else '<str:%d>' % len(v)
    if isinstance(v, int):
        if abs(v) >= 1 << 32: return '<i64>'
        if v in s.account_ints: return '<acct>'
        if cls in SENSITIVE and abs(v) > 255: return '<int>'
        if abs(v) > BIG and v not in s.data_ids: return '<int>'
        return v
    if isinstance(v, float):
        return '<float>' if cls in SENSITIVE else v
    if isinstance(v, list):
        return [mask(x, cls, s) for x in v]
    if isinstance(v, dict):
        if 'ref' in v and 'id' in v:
            return {'ref': REFMAP.get(v['ref'], v['ref']), 'id': mask(v['id'], cls, s)}
        return {k: (x if k == '@' else mask(x, cls, s)) for k, x in v.items()}
    return v


def tsig(v):
    """type token of one top-level value (no values)."""
    if isinstance(v, bool): return 'b'
    if isinstance(v, int): return 'i'
    if isinstance(v, float): return 'f'
    if isinstance(v, str): return 'x%d' % len(v) if v and HEX.match(v) and len(v) % 2 == 0 else 's'
    if isinstance(v, list): return 'L%d' % len(v)
    if isinstance(v, dict): return 'ref' if 'ref' in v else 'O'
    return '?'


# ---- 1. connections -------------------------------------------------------------------------
def connections(s):
    conns = []
    for i, p in enumerate(s.pk):
        if not conns or (p['cls'] == 'PcFirstMessage' and p['dir'] == 'S2C'):
            conns.append(dict(idx=len(conns), first=i, last=i, first_c2s=None))
        c = conns[-1]; c['last'] = i; p['_conn'] = c['idx']
        if p['dir'] == 'C2S' and c['first_c2s'] is None and p['cls'] not in NOISE:
            c['first_c2s'] = p['cls']
    for c in conns:
        c['label'] = CONN_LABEL.get(c['first_c2s'], 'unknown(%s)' % c['first_c2s'])
        f, l = s.pk[c['first']], s.pk[c['last']]
        c['t0'], c['t1'], c['n'] = f['t'], l['t'], c['last'] - c['first'] + 1
        c['starts_with_firstmessage'] = f['cls'] == 'PcFirstMessage'
        prev_t = s.pk[conns[c['idx'] - 1]['last']]['t'] if c['idx'] else -10 ** 9
        c['sock_connect_logged'] = any(prev_t <= e['t'] <= f['t'] for e in s.connects)
        # handoff: the message of the previous connection that preceded this one
        if c['idx']:
            pc = conns[c['idx'] - 1]
            ho = [s.pk[j] for j in range(pc['first'], pc['last'] + 1)
                  if s.pk[j]['cls'] in ('PrWorldSelect', 'PdChaMoveServer') and s.pk[j]['dir'] == 'S2C']
            c['entered_after'] = ho[-1]['cls'] if ho else None
        else:
            c['entered_after'] = None
    return conns


# ---- 2. phases ------------------------------------------------------------------------------
def phases(s, conns):
    ph = []

    def start(kind, i):
        ph.append(dict(kind=kind, conn=s.pk[i]['_conn'], first=i, last=i, t0=s.pk[i]['t']))

    zone_t = None
    for i, p in enumerate(s.pk):
        c = conns[p['_conn']]
        key = (p['dir'], p['cls'])
        if i == c['first']:
            start(CONN_PHASE.get(c['label'], 'CONNECT?') if c['starts_with_firstmessage'] else 'PRE', i)
            zone_t = None
        elif key in ANCHOR:
            k = ANCHOR[key]
            if not (ph[-1]['kind'] == k and k not in NOMERGE):
                start(k, i)
            zone_t = p['t'] if k == 'ZONE_ENTER' else None
        elif ph[-1]['kind'] == 'ZONE_ENTER' and zone_t is not None and (
                (p['dir'] == 'C2S' and p['cls'] not in ENTRY_C2S) or p['t'] - zone_t > ZONE_WINDOW):
            start('PLAY', i); zone_t = None
        ph[-1]['last'] = i
    occ = collections.Counter()
    for n, x in enumerate(ph):
        occ[x['kind']] += 1
        x['id'] = 'P%02d' % n
        x['occ'] = occ[x['kind']]
        x['conn_label'] = conns[x['conn']]['label']
        x['t1'] = s.pk[x['last']]['t']
        x['anchor'] = s.pk[x['first']]['cls']
    for m in s.marks:
        near = [x for x in ph if x['first'] <= m['pkt_index']]
        m['phase'] = near[-1]['id'] if near else None
    return ph


# ---- 3. folding ------------------------------------------------------------------------------
def fold(tokens):
    out, i, n = [], 0, len(tokens)
    while i < n:
        best = (1, 1)
        for per in (1, 2, 3):
            if i + per > n: break
            pat = tokens[i:i + per]; k = 1
            while tokens[i + k * per:i + (k + 1) * per] == pat:
                k += 1
            if k >= 2 and k * per > best[0] * best[1]:
                best = (per, k)
        per, k = best
        out.append((tokens[i:i + per], k))
        i += per * k
    return out


def phase_listing(s, x):
    rows, noise, lens = [], collections.Counter(), collections.defaultdict(set)
    toks = []
    for i in range(x['first'], x['last'] + 1):
        p = s.pk[i]
        if p['cls'] in NOISE:
            noise[(p['dir'], p['cls'])] += 1; continue
        k = (p['dir'], p['cls']); toks.append(k); lens[k].add(p['len'])
    for pat, k in fold(toks):
        def one(t):
            L = sorted(lens[t])
            ls = str(L[0]) if len(L) == 1 else ('%d~%d' % (L[0], L[-1]) if len(L) > 3 else '/'.join(map(str, L)))
            return '%s %s(%s)' % ('C→S' if t[0] == 'C2S' else 'S→C', t[1], ls)
        body = one(pat[0]) if len(pat) == 1 else '[' + ', '.join(one(t) for t in pat) + ']'
        rows.append(body + (' ×%d' % k if k > 1 else ''))
    return rows, noise


# ---- 5. structures -----------------------------------------------------------------------------
def len_blocks(v, path=''):
    """[.., n, hexstr(2n)] (optionally preceded by a small flag) inside a value tree."""
    out = []
    if isinstance(v, list):
        for j in range(len(v) - 1):
            a, b = v[j], v[j + 1]
            if isinstance(a, int) and not isinstance(a, bool) and a > 0 and isinstance(b, str) \
                    and len(b) == 2 * a and HEX.match(b):
                flag = v[j - 1] if j and isinstance(v[j - 1], int) and not isinstance(v[j - 1], bool) and abs(v[j - 1]) <= 255 else None
                out.append(dict(path='%s[%d]' % (path, j - (flag is not None)), flag=flag, n=a, value=b))
        for j, x in enumerate(v):
            if isinstance(x, (list, dict)):
                out += len_blocks(x, '%s[%d]' % (path, j))
    elif isinstance(v, dict):
        for k, x in v.items():
            if k != '@':
                out += len_blocks(x, path + '.' + k)
    return out


def leaves(v, path=''):
    if isinstance(v, list):
        for j, x in enumerate(v):
            yield from leaves(x, '%s[%d]' % (path, j))
    elif isinstance(v, dict):
        for k, x in v.items():
            if k not in ('@', 'ref'):
                yield from leaves(x, path + '.' + k)
    else:
        yield path, v


def structures(s):
    blocks = collections.defaultdict(lambda: dict(n=0, shapes=collections.Counter()))
    for p in s.pk:
        for b in len_blocks(top(p)):
            r = blocks[(p['cls'], b['path'])]; r['n'] += 1
            r['shapes'][('flag=%s, ' % b['flag'] if b['flag'] is not None else '') + '%d, <hex:%d>' % (b['n'], len(b['value']))] += 1
    # the same long value (hex string >= 16 chars or 64-bit int) in two different classes
    where = collections.defaultdict(list)
    for i, p in enumerate(s.pk):
        if p['cls'] == 'PcFirstMessage': continue
        for path, v in leaves(top(p)):
            if (isinstance(v, str) and len(v) >= 16) or (isinstance(v, int) and not isinstance(v, bool) and abs(v) >= 1 << 32):
                if isinstance(v, str) and set(v) == {'0'}: continue
                where[v].append((i, p['cls'], path, p['dir']))
    links = collections.Counter()
    for v, occ in where.items():
        occ.sort()
        for (i1, c1, p1, d1), (i2, c2, p2, d2) in zip(occ, occ[1:]):
            if c1 != c2:
                links[('%s %s%s' % (d1, c1, p1), '%s %s%s' % (d2, c2, p2), 'hex%d' % len(v) if isinstance(v, str) else 'i64')] += 1
    return ({'%s %s' % k: dict(n=r['n'], shapes=dict(r['shapes'])) for k, r in blocks.items()},
            [dict(first=a, then=b, kind=k, times=n) for (a, b, k), n in sorted(links.items())])


def class_profile(s, cls, idx=None):
    ps = [p for p in (s.pk if idx is None else [s.pk[i] for i in idx]) if p['cls'] == cls]
    vs = [top(p) for p in ps]
    vs = [v if isinstance(v, list) else ([] if v is None else [v]) for v in vs]
    sig = collections.Counter(tuple(tsig(x) for x in v) for v in vs)
    const, state = {}, {}
    if vs:
        width = max(len(v) for v in vs)
        for j in range(width):
            vals = {json.dumps(v[j], sort_keys=True) for v in vs if j < len(v)}
            if len(vals) == 1 and all(j < len(v) for v in vs):
                const[j] = next(v[j] for v in vs if j < len(v))
            else:
                state[j] = '(변동)' if len(vals) > 1 else '(일부 패킷에만)'
    return dict(n=len(ps), lens=collections.Counter(p['len'] for p in ps),
                nfields=collections.Counter(len(v) for v in vs), sig=sig, const=const, state=state,
                sample=vs[0] if vs else None)


def fmt_counter(c, maxn=6):
    ks = sorted(c)
    if len(ks) <= maxn:
        return ', '.join('%s' % k + ('×%d' % c[k] if c[k] > 1 else '') for k in ks)
    return '%s~%s (%d종)' % (ks[0], ks[-1], len(ks))


def compare_class(cls, a, b, s1, s2, schema):
    """a, b = class_profile of T1 / T2 -> dict of observed differences (masked)."""
    d = dict(cls=cls, n=(a['n'], b['n']), lens=(fmt_counter(a['lens']), fmt_counter(b['lens'])),
             nfields=(fmt_counter(a['nfields']), fmt_counter(b['nfields'])))
    sa, sb = a['sig'].most_common(1)[0][0], b['sig'].most_common(1)[0][0]
    d['same_layout'] = set(a['sig']) == set(b['sig'])
    if sa != sb:
        ops = []
        for op, i1, i2, j1, j2 in difflib.SequenceMatcher(None, sa, sb, autojunk=False).get_opcodes():
            if op != 'equal':
                cut = lambda t: (','.join(t[:10]) + (',…(+%d)' % (len(t) - 10) if len(t) > 10 else '')) or '-'
                ops.append('%s T1[%d:%d]=%s T2[%d:%d]=%s' % (op, i1, i2, cut(sa[i1:i2]), j1, j2, cut(sb[j1:j2])))
        d['layout_diff'] = ops
    lay = schema.get(cls, {}).get('default') or []
    cd = []
    for j in sorted(set(a['const']) | set(b['const'])):
        if j in a['const'] and j in b['const'] and a['const'][j] == b['const'][j]: continue
        ma = mask(a['const'][j], cls, s1) if j in a['const'] else a['state'].get(j, '(없음)')
        mb = mask(b['const'][j], cls, s2) if j in b['const'] else b['state'].get(j, '(없음)')
        if ma == mb:
            if j in a['const'] and j in b['const']:
                ma = mb = '(값 다름, 마스킹)'
            else:
                continue
        lab = lay[j] if len(lay) == max(len(sa), len(sb)) and j < len(lay) else ''
        cd.append(dict(pos=j, layout=lab, T1=ma, T2=mb))
    d['const_diff'] = cd
    d['identical'] = (a['lens'].keys() == b['lens'].keys() and d['same_layout'] and not cd)
    return d


# ---- 7. ids --------------------------------------------------------------------------------------
_TAB = {}


def table_ids(setname, table):
    k = (setname, table)
    if k not in _TAB:
        import dttb_parse as dp
        dp.DIR = GAMEDB[setname]
        p = os.path.join(dp.DIR, table + '.dttb')
        _TAB[k] = {rid for rid, _, _ in dp.records(table)} if os.path.exists(p) else None
    return _TAB[k]


def all_data_ids(setname):
    import dttb_scan as ds
    out = set()
    for t in ds.TABLES:
        out |= table_ids(setname, t) or set()
    return out


_MAP = {}


def mapdb(setname):
    if setname not in _MAP:
        x = open(os.path.join(GAMEDB[setname], 'MapDb.bml.xml'), encoding='utf-8').read()
        res = {}
        for g in re.finditer(r'<MapGroup id="n(\d+)"(.*?)</MapGroup>', x, re.S):
            for m in re.finditer(r'<Map id="(\d+)" name="([^"]*)" path="([^"]*)"', g.group(2)):
                res[(int(g.group(1)) << 8) | int(m.group(1))] = 'n%s:%s %s (%s)' % (g.group(1), m.group(1), m.group(2), m.group(3))
        _MAP[setname] = res
    return _MAP[setname]


def used_ids(s):
    used = collections.defaultdict(lambda: collections.defaultdict(set))    # table -> id -> {source}
    for p in s.pk:
        if p['cls'] in SENSITIVE and p['cls'] not in ('PrChaSelect', 'PrChaList'):
            continue
        v = top(p)
        refs = []

        def walk(x):
            if isinstance(x, dict):
                if 'ref' in x and 'id' in x: refs.append((x['ref'], x['id']))
                for y in x.values(): walk(y)
            elif isinstance(x, list):
                for y in x: walk(y)
        walk(v)
        for g, i in refs:
            if not isinstance(i, int) or i <= 0: continue
            used[REFMAP.get(g, 'unknown-map ' + g)][i].add(p['cls'])
        for idx, t in POS.get(p['cls'], []):
            if isinstance(v, list) and idx < len(v) and isinstance(v[idx], int) and v[idx] > 0:
                used[t][v[idx]].add(p['cls'])
    for e in s.ev:
        if e['ev'] == 'lookup' and e.get('map') in REFMAP and e['id'] > 0:
            used[REFMAP[e['map']]][e['id']].add('lookup')
    rows = {}
    other = 'T2' if s.set == 'T1' else 'T1'
    for t in sorted(used):
        ids = sorted(used[t])
        if t == 'Map':
            own, oth = mapdb(s.set), mapdb(other)
            rows[t] = dict(used=len(ids), items=[dict(id=i, own=own.get(i), other_set=bool(oth.get(i)),
                                                        src=sorted(used[t][i])) for i in ids])
            rows[t]['missing_own'] = [i for i in ids if i not in own]
            continue
        if t.startswith('unknown'):
            rows[t] = dict(used=len(ids), missing_own=None, note='테이블 미상 (REFMAP 에 없음)'); continue
        own, oth = table_ids(s.set, t), table_ids(other, t)
        rows[t] = dict(used=len(ids),
                       missing_own=None if own is None else [i for i in ids if i not in own],
                       missing_other=None if oth is None else [i for i in ids if i not in oth],
                       src=dict(collections.Counter(c for i in ids for c in used[t][i])))
    return rows


# ---- report ---------------------------------------------------------------------------------------
def main():
    ap = argparse.ArgumentParser(description=__doc__.split('\n')[0])
    ap.add_argument('t1'); ap.add_argument('t2'); ap.add_argument('--out')
    a = ap.parse_args()
    t1, t2 = os.path.abspath(a.t1), os.path.abspath(a.t2)
    out = os.path.abspath(a.out) if a.out else None
    os.chdir(ROOT)          # dttb_scan / dttb_parse resolve the exe and GameDb relative to the repo
    s1, s2 = Session(t1), Session(t2)
    if (s1.set, s2.set) != ('T1', 'T2'):
        sys.exit('세트 확인 실패: 첫 인자는 T1, 두 번째는 T2 세션이어야 함 (%s, %s)' % (s1.set, s2.set))
    schema = json.load(open(SCHEMA, encoding='utf-8')) if os.path.exists(SCHEMA) else {}
    out = out or os.path.join(ROOT, 'analysis', 'net', 'compare', '%s__%s' % (s1.name, s2.name))
    for s in (s1, s2):
        if os.path.abspath(out).startswith(s.path):
            sys.exit('출력 폴더가 세션 폴더 안에 있음 — 거부')
    os.makedirs(out, exist_ok=True)

    S = (s1, s2)
    C = [connections(s) for s in S]
    P = [phases(s, c) for s, c in zip(S, C)]
    J = dict(sessions=[dict(name=s.name, set=s.set, pkt=len(s.pk), decode_fail=s.decode_fail,
                            marks=s.marks, gamedb=os.path.relpath(GAMEDB[s.set], ROOT)) for s in S])
    L = ['# 세션 비교: %s (T1) vs %s (T2)' % (s1.name, s2.name), '',
         '도구: `tools/net_compare.py` (read-only). 값은 마스킹됨: 문자열 → `<str:N>`/`<hex:N>`, 64비트 값 → `<i64>`, '
         '민감 클래스는 255 이하 정수만, 계정/캐릭터 정수 → `<acct>`, '
         '2^24 초과 정수 중 자기 세트 게임데이터 id 가 아닌 값(런타임 핸들 등) → `<int>`.',
         '구간은 **패킷 흐름의 앵커 메시지**로 나눔 (mark 는 보조 정보). 토큰 블록·PIN2 는 의미를 추정하지 않고 관측만 적음.', '',
         '| | T1 | T2 |', '|---|---|---|',
         '| 세션 | %s | %s |' % (s1.name, s2.name),
         '| 패킷 (C2S / S2C) | %d (%d / %d) | %d (%d / %d) |' % tuple(
             x for s in S for x in (len(s.pk), sum(p['dir'] == 'C2S' for p in s.pk), sum(p['dir'] == 'S2C' for p in s.pk))),
         '| decode 실패 | %d | %d |' % (s1.decode_fail, s2.decode_fail),
         '| 클래스 수 | %d | %d |' % tuple(len({p['cls'] for p in s.pk}) for s in S),
         '| sock connect 기록 | %d (중복 제거) | %d |' % (len(s1.connects), len(s2.connects)),
         '| mark | %d | %d |' % (len(s1.marks), len(s2.marks)),
         '| ID 기준 데이터 | `%s` | `%s` |' % (os.path.relpath(GAMEDB['T1'], ROOT), os.path.relpath(GAMEDB['T2'], ROOT)), '']

    # 1. connections
    L += ['## 1. 연결 레이블', '',
          '연결 경계 = S2C `PcFirstMessage`. 레이블 = 첫 C2S 요청 (PqLogin=login, PqWorldMoveIn=world, PuChaEnterServer=game). '
          '`sock connect` 열은 보조 근거 (T2-A 처럼 기록 안 된 세션 있음). 서버 주소는 기록하지 않음.', '']
    J['connections'] = []
    for s, cs in zip(S, C):
        L += ['### %s' % s.set, '', '| 연결 | 레이블 | 첫 C2S | 직전 연결의 이동 메시지 | 패킷 | t 범위 (ms) | sock connect |', '|---|---|---|---|---|---|---|']
        for c in cs:
            L.append('| c%d | **%s** | %s | %s | %d | %d ~ %d | %s |' % (
                c['idx'], c['label'], c['first_c2s'], c['entered_after'] or '-', c['n'], c['t0'], c['t1'],
                '있음' if c['sock_connect_logged'] else '없음'))
        L.append('')
        L.append('연결 순서: ' + ' → '.join('%s(c%d)' % (c['label'], c['idx']) for c in cs))
        L.append('')
        J['connections'].append([{k: v for k, v in c.items()} for c in cs])

    # 2. phases
    L += ['## 2. 구간 (앵커 기반) 흐름', '', '| 구간 종류 | 시작 조건 |', '|---|---|']
    L += ['| %s | %s |' % kv for kv in PHASE_DESC.items()]
    L += ['', '### 2.1 구간 순서 (연결 이동은 ⇒ 로 표시)', '']
    for s, ph, cs in zip(S, P, C):
        seq, prev = [], None
        for x in ph:
            if prev is not None and x['conn'] != prev:
                seq.append('⇒ [c%d %s]' % (x['conn'], x['conn_label']))
            elif prev is None:
                seq.append('[c%d %s]' % (x['conn'], x['conn_label']))
            seq.append(x['kind']); prev = x['conn']
        L += ['**%s**: ' % s.set + ' → '.join(seq).replace('→ ⇒', '⇒'), '']
    # alignment of phase kinds
    k1, k2 = [x['kind'] for x in P[0]], [x['kind'] for x in P[1]]
    L += ['### 2.2 구간 정렬 (구간 종류 시퀀스 difflib 정렬)', '',
          '구간 종류 이름만으로 정렬하므로 같은 종류가 반복되면(예: 월드 재선택) 어느 회차끼리 짝지을지는 임의적임. '
          '짝이 아니라 "한쪽에만 있는 구간" 을 찾는 용도.', '', '| T1 구간 | T2 구간 | 비고 |', '|---|---|---|']
    align = []
    for op, i1, i2, j1, j2 in difflib.SequenceMatcher(None, k1, k2, autojunk=False).get_opcodes():
        A, B = P[0][i1:i2], P[1][j1:j2]
        for n in range(max(len(A), len(B))):
            x = A[n] if n < len(A) else None; y = B[n] if n < len(B) else None
            f = lambda z: '%s %s#%d (c%d %s, %d pkt)' % (z['id'], z['kind'], z['occ'], z['conn'], z['conn_label'],
                                                        z['last'] - z['first'] + 1) if z else '–'
            note = '' if op == 'equal' else ('T1 에만' if y is None else ('T2 에만' if x is None else '종류 다름'))
            L.append('| %s | %s | %s |' % (f(x), f(y), note))
            align.append(dict(T1=x and x['id'], T2=y and y['id'], op=op))
    J['phase_alignment'] = align
    L.append('')

    # character select -> zone entry transitions
    L += ['### 2.3 캐릭터 선택 → 맵 진입 경로', '',
          '각 CHA_SELECT 부터 다음 ZONE_ENTER 까지의 구간/연결 경로와 그 사이의 앵커 메시지 (길이 B).', '']
    J['select_to_zone'] = []
    for s, ph in zip(S, P):
        for n, x in enumerate(ph):
            if x['kind'] != 'CHA_SELECT': continue
            path = [x]
            for y in ph[n + 1:]:
                path.append(y)
                if y['kind'] in ('ZONE_ENTER', 'CHA_SELECT', 'WORLD_LEAVE'): break
            key = [s.pk[i] for z in path for i in range(z['first'], z['last'] + 1)
                   if s.pk[i]['cls'] in ('PqChaSelect', 'PrChaSelect', 'PdChaMoveServer', 'PcFirstMessage',
                                         'PuChaEnterServer', 'PdChaMoveZone', 'PqUserPin2Check', 'PrUserPin2Check')]
            txt = []
            for z in path:
                txt.append('[c%d %s] %s' % (z['conn'], z['conn_label'], z['kind']))
            L.append('- **%s** %s#%d: ' % (s.set, x['kind'], x['occ']) + ' → '.join(txt))
            L.append('  - 메시지: ' + ' → '.join('%s(%d)' % (p['cls'], p['len']) for p in key))
            same = len({z['conn'] for z in path}) == 1
            L.append('  - 연결: %s' % ('**같은 연결에서 맵 진입** (연결 이동 없음)' if same else
                                      '**연결 이동 있음**: c%d → c%d (%s → %s)' % (path[0]['conn'], path[-1]['conn'],
                                                                              path[0]['conn_label'], path[-1]['conn_label'])))
            J['select_to_zone'].append(dict(set=s.set, phases=[z['id'] for z in path], same_connection=same,
                                            messages=['%s %s %d' % (p['dir'], p['cls'], p['len']) for p in key]))
    L.append('')

    # marks
    L += ['### 2.4 mark (보조 정보)', '', 'mark 는 사용자 입력 → 기록까지 지연이 있어 행동 시점과 다를 수 있음. 구간 결정에 사용하지 않음.', '']
    for s in S:
        if not s.marks:
            L.append('- %s: mark 없음' % s.set)
        for m in s.marks:
            L.append('- %s t=%s "%s" → 기록 시점 구간 %s' % (s.set, m['t'], m['text'], m['phase']))
    L.append('')

    # 3. per phase listing (folded)
    L += ['## 3. 구간별 메시지 흐름 (반복 접기)', '',
          '잡음/반복 클래스(%s)는 목록에서 빼고 구간 끝에 개수로 요약. 나머지는 연속 반복(주기 1~3)을 ×N 으로 접음. '
          '괄호 = 길이(B). 구간당 최대 %d줄, 전체는 compare.json.' % (', '.join(sorted(NOISE)), LIST_MAX), '']
    J['phases'] = []
    for s, ph in zip(S, P):
        L += ['### %s' % s.set, '']
        jp = []
        for x in ph:
            rows, noise = phase_listing(s, x)
            n = x['last'] - x['first'] + 1
            L.append('**%s %s#%d** — c%d %s, t %d~%d, %d pkt' % (x['id'], x['kind'], x['occ'], x['conn'],
                                                                 x['conn_label'], x['t0'], x['t1'], n))
            L.append('```')
            L += rows[:LIST_MAX]
            if len(rows) > LIST_MAX:
                L.append('… %d줄 생략' % (len(rows) - LIST_MAX))
            if noise:
                L.append('(요약) ' + ', '.join('%s×%d' % (c, k) for (d, c), k in noise.most_common()))
            L += ['```', '']
            jp.append(dict(id=x['id'], kind=x['kind'], occ=x['occ'], conn=x['conn'], conn_label=x['conn_label'],
                           t0=x['t0'], t1=x['t1'], pkt=n, flow=rows,
                           noise={'%s %s' % k: v for k, v in noise.items()}))
        J['phases'].append(jp)

    # 4. class sets per phase kind
    L += ['## 4. 구간 종류별 클래스 비교', '',
          '같은 구간 종류(모든 발생 합산)에서의 (방향, 클래스) 집합. "한쪽에만" 은 사용자 행동 차이일 수 있으므로 서버 차이로 단정하지 않음.', '']
    kinds = [k for k in PHASE_DESC if any(x['kind'] == k for ph in P for x in ph)]
    J['class_by_phase'] = {}
    for k in kinds:
        cs = []
        for s, ph in zip(S, P):
            c = collections.Counter()
            for x in ph:
                if x['kind'] == k:
                    for i in range(x['first'], x['last'] + 1):
                        c['%s %s' % (s.pk[i]['dir'][0], s.pk[i]['cls'])] += 1
            cs.append(c)
        a, b = cs
        com = sorted(set(a) & set(b)); oa = sorted(set(a) - set(b)); ob = sorted(set(b) - set(a))
        L.append('### %s (T1 %d회 / T2 %d회)' % (k, sum(x['kind'] == k for x in P[0]), sum(x['kind'] == k for x in P[1])))
        L.append('- 공통 %d: %s' % (len(com), ', '.join('%s(%d/%d)' % (c, a[c], b[c]) for c in com) or '-'))
        L.append('- **T1 에만** %d: %s' % (len(oa), ', '.join('%s×%d' % (c, a[c]) for c in oa) or '-'))
        L.append('- **T2 에만** %d: %s' % (len(ob), ', '.join('%s×%d' % (c, b[c]) for c in ob) or '-'))
        L.append('')
        J['class_by_phase'][k] = dict(common=com, T1_only=oa, T2_only=ob, T1=dict(a), T2=dict(b))
    ca = {p['cls'] for p in s1.pk}; cb = {p['cls'] for p in s2.pk}
    L += ['### 전체', '- 공통 %d / T1 에만 %d / T2 에만 %d' % (len(ca & cb), len(ca - cb), len(cb - ca)), '']

    # 5. same class comparison
    L += ['## 5. 같은 클래스 비교 (길이 / 필드 / 비민감 값)', '',
          '세션 전체 기준. `layout` = 최상위 값의 타입 열 (i=정수, s=문자열, xN=N자 hex 문자열, LN=N개 목록, ref=테이블 참조). '
          '상수값 = 그 세션의 모든 패킷에서 같은 위치 값이 같을 때만 비교 (마스킹 후 표시). 필드 이름은 없음 (msg-schema 레이아웃이 필드 수와 맞을 때만 오프셋 표기).', '']
    common = sorted(ca & cb)
    diffs, same = [], []
    for cls in common:
        d = compare_class(cls, class_profile(s1, cls), class_profile(s2, cls), s1, s2, schema)
        (same if d['identical'] else diffs).append(d)
    L += ['| 클래스 | 횟수 T1/T2 | 길이 T1 | 길이 T2 | 필드수 T1 | 필드수 T2 | 레이아웃 |', '|---|---|---|---|---|---|---|']
    for d in diffs:
        L.append('| %s | %d/%d | %s | %s | %s | %s | %s |' % (d['cls'], d['n'][0], d['n'][1], d['lens'][0], d['lens'][1],
                                                           d['nfields'][0], d['nfields'][1], '같음' if d['same_layout'] else '**다름**'))
    L += ['', '길이·레이아웃·상수값이 모두 같은 공통 클래스 %d개: %s' % (len(same), ', '.join(d['cls'] for d in same)), '']
    L += ['### 5.1 차이 상세', '']
    for d in diffs:
        if not d.get('layout_diff') and not d['const_diff']:
            continue
        L.append('**%s**' % d['cls'])
        for o in d.get('layout_diff', [])[:8]:
            L.append('- layout: %s' % o)
        if len(d.get('layout_diff', [])) > 8:
            L.append('- … layout 차이 %d개 더' % (len(d['layout_diff']) - 8))
        for c in d['const_diff'][:12]:
            show = lambda x: x if isinstance(x, str) and x.startswith('(') else json.dumps(x, ensure_ascii=False)[:80]
            L.append('- [%d]%s: T1 `%s` / T2 `%s`' % (c['pos'], (' ' + c['layout']) if c['layout'] else '',
                                                      show(c['T1']), show(c['T2'])))
        if len(d['const_diff']) > 12:
            L.append('- … 상수값 차이 %d개 더' % (len(d['const_diff']) - 12))
        L.append('')
    J['same_class'] = dict(differs=diffs, identical=[d['cls'] for d in same])

    # 5.2 structures
    L += ['### 5.2 공통 구조 탐색 (관찰만, 의미 추정 없음)', '',
          '`[flag?, n, <hex:2n>]` = 길이 n 과 2n자 hex 문자열이 연속한 구조. "값 재사용" = 같은 긴 값(hex ≥16자 또는 64비트 정수)이 '
          '서로 다른 메시지/위치에 나타난 순서 (값 자체는 비공개).', '']
    J['structures'] = {}
    for s in S:
        blocks, links = structures(s)
        J['structures'][s.set] = dict(blocks=blocks, reused_values=links)
        L.append('**%s** 길이-접두 hex 블록:' % s.set)
        for k, r in sorted(blocks.items()):
            L.append('- %s: %s — 공통 구조로 관찰됨' % (k, ', '.join('[%s]×%d' % kv for kv in r['shapes'].items())))
        if not blocks:
            L.append('- 없음')
        L.append('')
        L.append('**%s** 값 재사용 (앞 → 뒤):' % s.set)
        for x in links:
            L.append('- %s → %s (%s, %d회)' % (x['first'], x['then'], x['kind'], x['times']))
        if not links:
            L.append('- 없음')
        L.append('')
    L += ['블록이 한 세트에만 있는 클래스: ' + (', '.join(sorted(
        {k.split()[0] for k in J['structures']['T1']['blocks']} ^ {k.split()[0] for k in J['structures']['T2']['blocks']})) or '없음'), '']

    # PIN2 observed flow
    L += ['### 5.3 PIN2 관련 메시지 관측 (흐름만, 원인 판단 없음)', '']
    J['pin2'] = {}
    for s, ph in zip(S, P):
        ev = [(s.pk[i], x) for x in ph for i in range(x['first'], x['last'] + 1) if 'Pin2' in s.pk[i]['cls']
              or s.pk[i]['cls'] in ('PcKeyAuthRequest',)]
        L.append('- **%s**: %s' % (s.set, ' → '.join('%s %s(%d)@%s' % (p['dir'][0], p['cls'], p['len'], x['kind']) for p, x in ev) or '관측 없음'))
        J['pin2'][s.set] = ['%s %s %d %s' % (p['dir'], p['cls'], p['len'], x['id']) for p, x in ev]
    L.append('')

    # 7. ids
    L += ['## 6. 게임 데이터 ID 대조 (세트별 기준)', '',
          '각 세션은 **자기 세트** 데이터로 판정 (T1 → extracted/T1, T2 → extracted/T2). 다른 세트 열은 참고용. '
          '출처: `ref` 필드, 위치 기반(POS), 맵 id(PdChaMoveZone/PdEnterEield), 런타임 lookup. ID 존재만 확인 (레코드 내용 동일성은 미확인).', '']
    J['ids'] = {}
    for s in S:
        rows = used_ids(s)
        J['ids'][s.set] = rows
        other = 'T2' if s.set == 'T1' else 'T1'
        L += ['### %s (기준 %s)' % (s.set, os.path.relpath(GAMEDB[s.set], ROOT)), '',
              '| 테이블 | 사용 id 수 | 자기 세트에 없음 | %s 에 없음 (참고) |' % other, '|---|---|---|---|']
        for t, r in rows.items():
            if t == 'Map':
                L.append('| Map | %d | %s | %s |' % (r['used'], r['missing_own'] or '0',
                                                   [i['id'] for i in r['items'] if not i['other_set']] or '0'))
                continue
            f = lambda m: '(테이블 없음)' if m is None else (str(len(m)) + (' ' + str(m[:8]) if m else ''))
            L.append('| %s | %d | %s | %s |' % (t, r['used'], f(r['missing_own']), f(r.get('missing_other'))))
        if 'Map' in rows:
            L.append('')
            L += ['- 맵 %d: %s' % (i['id'], i['own'] or '(MapDb 에 없음)') for i in rows['Map']['items']]
        L.append('')

    # raw safety
    L += ['## 7. 원본 로그 무결성', '']
    J['raw_check'] = {}
    for s in S:
        r = s.verify_unchanged()
        J['raw_check'][s.name] = r
        L.append('- %s: 실행 전후 sha256 %s, 저장된 events sha256 대비 %s' % (
            s.name, '동일' if r['unchanged'] else '**변경됨**',
            {True: '일치', False: '**불일치**', None: '(저장 해시 없음)'}[r['matches_stored']]))
    L.append('')

    md = os.path.join(out, 'compare.md'); js = os.path.join(out, 'compare.json')
    open(md, 'w', encoding='utf-8').write('\n'.join(L) + '\n')
    json.dump(J, open(js, 'w', encoding='utf-8'), ensure_ascii=False, indent=1, default=str)
    print('wrote', os.path.relpath(md, ROOT)); print('wrote', os.path.relpath(js, ROOT))


if __name__ == '__main__':
    main()
