"""Server-owned character state: PrChaSelect serialization + JSON persistence (analysis/reports/server-character-state.md).

Before: PrChaSelect = the captured T1-1 bytes, replayed; every relog put the character back to the capture.
Now:    character state (saves/character-<id>.json) -> serialize_chaselect() -> PrChaSelect.

PrChaSelect layout (payload after the class hash), walked here and checked against the ORIGINAL reader (Unicorn) by
ep_selftest part 11. Field meanings and their status:
  [u32 result][15 B mask][u8]                                                     header
  StatArchive (reader 0x975ab0, T1 mask 0f00000000000000007cacf1020000), in reader order:
    bit 82  [u8 sub][u8] (T1: 01 01)                                              UNKNOWN (kept from the template)
    bit 83  u8 job (31 = the replayed character; ItemTable b40 job ids)           LIKELY
    bit 0   u8 level                                                              CONFIRMED (T1 6 / T2 9..10 match play)
    bit 1   vint current HP     bit 2  vint current MP                            LIKELY (same character / level, different
                                                                                  values per session: 417 / 482 at L6)
    bit 3   u16, bits 74..78 u16 x5                                               UNKNOWN (template)
    bit 85  skill list [u32 n] n x [u32 skill][u8 level]                          CONFIRMED (2160001..4 L1)
    bit 87  u32 EXP within the level                                              CONFIRMED (335, PdChangeLevel same bit)
    bit 88  [u32][u32 used skill points]                                          CONFIRMED (PdChangeLevel same bit)
    bit 92  u32;  bit 93 [u16][u32 x3][wstr][wstr][u32 x8]                        UNKNOWN (template)
    bit 94  u32 vitality (4000000 = GameConstDb baseVitality)                     CONFIRMED
    bit 95  u8, bit 97 u8                                                         UNKNOWN (template)
  tail: [u16][wstr name][u32][u8][u32 x4]                                         name CONFIRMED, others UNKNOWN (template)
  inventory (reader 0x450fe0): [u32 money][u32][6 x (u32 bag size, u32)][4 x (u32, u32)][u16 n] n item records
                                money = inventory +0 = the field kind 1 entries add to (0x44f479)          CONFIRMED (static)
                                records: 30 worn + 6 bags x 24 + 24 bank, record = reader 0xa24f30         CONFIRMED
  [2048 B] completed-quest bitmap, bit q = quest q (T1-1: 17, 93 set; 18 active)  LIKELY
  [u32 n] n x [u32 quest][5 x u32 mission counts]                                 CONFIRMED (18: [3,0,0,0,0])
  [u32][u32][u8][u8][u32][u32]                                                    UNKNOWN (template)
  [u32 n = 18] n x [u8 type][u32 id] quick slots (1 skill, 2 item, 7 vehicle =     CONFIRMED (same pairs as
               PqChangeQuickSlot [u32 slot][u8 type][u32 id])                     PqChangeQuickSlot)
  rest: achievements (7 x AchvTable ref + 20 B), friend list (12 names), ...      UNKNOWN (template, kept as is)
Vehicles are not in PrChaSelect: T2 sends PdVehicleAcquired after every login (5/5) -> the server does the same.
"""
import copy, json, os, struct, threading, time
import messages as M

HERE = os.path.dirname(os.path.abspath(__file__))
TEMPLATE = os.path.join(HERE, 'fixtures', 'T1-char-template.json')
SAVE_DIR = os.path.join(HERE, 'saves')
WORN, BAG, NBAGS, TOTAL = 30, 24, 6, 198
BANK = 24


def set_bag_size(n):
    """slots per bag tab (T1 template 24). The K bag window scrolls (Stage/Game/Bag ScrollPanel, 6 per row); the original
    grew tabs with the cash item '가방 늘리기' (max UNKNOWN). Bank stays 24."""
    global BAG, TOTAL
    BAG, TOTAL = int(n), WORN + NBAGS * int(n) + BANK


def inv_layout():
    """PrChaSelect inventory layout (T1 template [0][6 x (24, end)][0,0][30,30][144,174][24,198]) for the bag size"""
    v = [0]
    for k in range(NBAGS):
        v += [BAG, WORN + BAG * (k + 1)]
    v += [0, 0, WORN, WORN, NBAGS * BAG, WORN + NBAGS * BAG, BANK, TOTAL]
    return struct.pack('<%dI' % len(v), *v)
QUICK_SLOTS = 18


def slot_of(idx):
    return idx if idx < WORN else 200 * (1 + (idx - WORN) // BAG) + (idx - WORN) % BAG


def _wstr(s):
    return struct.pack('<I', len(s)) + s.encode('utf-16le')


class _R:
    def __init__(self, b, p=0):
        self.b, self.p = b, p

    def take(self, n):
        v = self.b[self.p:self.p + n]; self.p += n; return v

    def u8(self):
        return self.take(1)[0]

    def u16(self):
        return struct.unpack('<H', self.take(2))[0]

    def u32(self):
        return struct.unpack('<I', self.take(4))[0]

    def vint(self):
        v, self.p = M.read_vint(self.b, self.p); return v

    def wstr(self):
        n = self.u32(); return self.take(2 * n).decode('utf-16le')


def walk(payload, record_lens):
    """PrChaSelect payload (after the class hash) -> [(name, start, end, value)] covering every byte.
    record_lens = lengths of the 198 item records (segmented by the original reader at extract time)."""
    r, out = _R(payload), []

    def mark(name, st, val=None):
        out.append((name, st, r.p, val))
    st = r.p; r.take(4 + 15 + 1); mask = payload[4:19]
    if mask.hex() != '0f00000000000000007cacf1020000':
        raise ValueError('PrChaSelect mask %s is not the T1 mask this layout was made for' % mask.hex())
    sub = r.u8()
    if sub:
        r.u8()
    r.u8()                                                       # bit 83 job
    mark('raw_head', st)
    st = r.p; v = r.u8(); mark('level', st, v)
    st = r.p; v = r.vint(); mark('hp', st, v)
    st = r.p; v = r.vint(); mark('mp', st, v)
    st = r.p; r.take(2 + 10); mark('raw_a', st)
    st = r.p; n = r.u32(); v = [(r.u32(), r.u8()) for _ in range(n)]; mark('skills', st, v)
    st = r.p; v = r.u32(); mark('exp', st, v)
    st = r.p; a = r.u32(); v = r.u32(); mark('sp_pair', st, (a, v))
    st = r.p; r.u32(); r.u16(); r.take(12); r.wstr(); r.wstr(); r.take(32); mark('raw_b', st)
    st = r.p; v = r.u32(); mark('vitality', st, v)
    st = r.p; r.u8(); r.u8(); r.u16(); mark('raw_c', st)
    st = r.p; v = r.wstr(); mark('name', st, v)
    st = r.p; r.u32(); r.u8(); r.take(16); mark('raw_d', st)
    st = r.p; v = r.u32(); mark('money', st, v)
    st = r.p; r.take(4 + 48 + 32); mark('raw_inv_layout', st)
    st = r.p; n = r.u16()
    if n != TOTAL:
        raise ValueError('record count %d != %d' % (n, TOTAL))
    recs = [r.take(n) for n in record_lens]
    mark('records', st, recs)
    st = r.p; bm = r.take(2048)
    v = sorted(8 * i + k for i, x in enumerate(bm) for k in range(8) if x >> k & 1); mark('completed_quests', st, v)
    st = r.p; n = r.u32(); v = [(r.u32(), list(struct.unpack('<5I', r.take(20)))) for _ in range(n)]
    mark('active_quests', st, v)
    st = r.p; r.take(4 + 4 + 1 + 1 + 4 + 4); mark('raw_e', st)
    st = r.p; n = r.u32(); v = [(r.u8(), r.u32()) for _ in range(n)]; mark('quickslots', st, v)
    st = r.p; r.p = len(payload); mark('raw_tail', st)
    return out


def build_template(payload, record_lens):
    """-> template dict: segments (raw hex / field name) + default state parsed from the captured packet."""
    segs, state = [], {}
    for name, st, en, val in walk(payload, record_lens):
        if name.startswith('raw'):
            segs.append({'raw': payload[st:en].hex(), 'name': name})
        else:
            segs.append({'field': name})
            state[name] = [x.hex() for x in val] if name == 'records' else val
    return segs, state


# ---- state <-> bytes ----------------------------------------------------------------------------------------------
def _ser_field(name, s):
    if name == 'level':
        return bytes([s['level']])
    if name in ('hp', 'mp'):
        return M.vint(s[name])
    if name == 'skills':
        return struct.pack('<I', len(s['skills'])) + b''.join(struct.pack('<IB', k, v) for k, v in s['skills'])
    if name == 'exp':
        return struct.pack('<I', s['exp'])
    if name == 'sp_pair':
        return struct.pack('<II', s['sp_pair'][0], s['used_sp'])
    if name == 'vitality':
        return struct.pack('<I', s['vitality'])
    if name == 'name':
        return _wstr(s['name'])
    if name == 'money':
        return struct.pack('<I', s['money'] & 0xffffffff)
    if name == 'records':
        return struct.pack('<H', TOTAL) + b''.join(s['records'])
    if name == 'completed_quests':
        bm = bytearray(2048)
        for q in s['completed_quests']:
            if 0 <= q < 2048 * 8:
                bm[q // 8] |= 1 << (q % 8)
        return bytes(bm)
    if name == 'active_quests':
        out = struct.pack('<I', len(s['active_quests']))
        for q, c in s['active_quests']:
            out += struct.pack('<I', q) + struct.pack('<5I', *(list(c) + [0] * 5)[:5])
        return out
    if name == 'quickslots':
        return struct.pack('<I', len(s['quickslots'])) + b''.join(struct.pack('<BI', t, i) for t, i in s['quickslots'])
    raise KeyError(name)


def serialize_chaselect(segs, s, result=0):
    out = b''
    for i, g in enumerate(segs):
        if 'raw' in g:
            raw = bytes.fromhex(g['raw'])
            if i == 0 and s.get('job') is not None:      # raw_head ends with the bit 83 job byte (walk)
                raw = raw[:-1] + bytes([s['job'] & 0xff])
            if g.get('name') == 'raw_inv_layout':
                raw = inv_layout()
            if g.get('name') == 'raw_d' and s.get('char_id') is not None:
                # reader T1 0xa12a60: [u8][ws name][u32 id +0x2f0] -> handler 0xaa4ef0 = own character id (+0x1ac, the
                # ground item owner check 0x6a2830). S-box encoded like PqChaSelect (template = 899; K 2026-10-08: a new
                # character 901 saw its own drops as someone else's)
                import account_store as AS
                raw = AS.enc_u32(s['char_id']) + raw[4:]
            out += raw
        else:
            out += _ser_field(g['field'], s)
    out = struct.pack('<I', result) + out[4:]
    return struct.pack('<I', 0x7d385136) + out          # class hash PrChaSelect


# ---- template / saves -----------------------------------------------------------------------------------------------
_tpl = None


def template():
    global _tpl
    if _tpl is None:
        _tpl = json.load(open(TEMPLATE, encoding='utf-8'))
    return _tpl


def default_state():
    """state of the template character (= the captured T1-1 PrChaSelect values), as a save dict."""
    t = template()
    d = copy.deepcopy(t['state'])
    return dict(version=1, char_id=t['char_id'], name=d['name'], level=d['level'], exp=d['exp'], hp=d['hp'], mp=d['mp'],
                used_sp=d['sp_pair'][1], vitality=d['vitality'], skills={str(k): v for k, v in d['skills']},
                money=d['money'], records={str(slot_of(i)): h for i, h in enumerate(d['records']) if h != '00'},
                completed_quests=d['completed_quests'], active_quests={str(q): c for q, c in d['active_quests']},
                quickslots=d['quickslots'], vehicles=[], map=None, pos=None)


def chaselect_state(save):
    """save dict -> the value dict serialize_chaselect expects."""
    t = template()['state']
    recs = [bytes.fromhex(save['records'].get(str(slot_of(i)), '00')) for i in range(TOTAL)]
    return dict(char_id=save.get('char_id'), job=save.get('job'), level=save['level'], hp=save['hp'], mp=save['mp'],
                skills=sorted((int(k), v) for k, v in save['skills'].items()), exp=save['exp'],
                sp_pair=t['sp_pair'], used_sp=save['used_sp'], vitality=save['vitality'], name=save['name'],
                money=save['money'], records=recs, completed_quests=save['completed_quests'],
                active_quests=[(int(q), c) for q, c in save['active_quests'].items()],
                quickslots=[tuple(x) for x in save['quickslots']])


class Store:
    """JSON save of one character: saves/character-<id>.json, written atomically (tmp + os.replace)."""
    def __init__(self, save_dir=SAVE_DIR, enabled=True, log=None):
        self.dir, self.enabled, self.log = save_dir, enabled, log or (lambda m: None)
        self.lock = threading.Lock()
        self._last = None

    def path(self, char_id):
        return os.path.join(self.dir, 'character-%d.json' % char_id)

    def read(self, char_id):
        """save dict of a character file without logging / tracking (character list), or None"""
        p = self.path(char_id)
        if os.path.exists(p):
            try:
                return json.load(open(p, encoding='utf-8'))
            except (OSError, ValueError):
                return None
        return None

    def load(self, char_id):
        p = self.path(char_id)
        if self.enabled and os.path.exists(p):
            d = json.load(open(p, encoding='utf-8'))
            self._last = json.dumps(d, sort_keys=True)
            self.log('SAVE load %s: L%d exp %d money %d, %d records, quests active %s done %d, map %s'
                     % (p, d['level'], d['exp'], d['money'], len(d['records']), sorted(d['active_quests']),
                        len(d['completed_quests']), d.get('map')))
            return d, p
        d = default_state()
        self.log('SAVE none at %s -> template character (captured T1-1 PrChaSelect values)%s'
                 % (p, '' if self.enabled else ' [saving disabled]'))
        return d, None

    def save(self, d, why):
        if not self.enabled:
            return False
        txt = json.dumps(d, sort_keys=True)
        with self.lock:
            if txt == self._last:
                return False
            os.makedirs(self.dir, exist_ok=True)
            p = self.path(d['char_id']); tmp = p + '.tmp'
            with open(tmp, 'w', encoding='utf-8') as f:
                json.dump(d, f, ensure_ascii=False, indent=1, sort_keys=True)
            os.replace(tmp, p)
            self._last = txt
        self.log('SAVE write %s (%s): L%d exp %d money %d, %d records, quests active %s done %d, map %s'
                 % (p, why, d['level'], d['exp'], d['money'], len(d['records']), sorted(d['active_quests']),
                    len(d['completed_quests']), d.get('map')))
        return True


# ---- PrChaList (character select screen) -----------------------------------------------------------------------------
# T1-1 PrChaList (157 B, original reader): [u32 0][u32 n=1] then per character [u32 id][u16][wstr name][u16][u16][u8]
# [u16][u16][u8 job][u8][u32][16 B] + 30 worn records (the select-screen look). The worn records are the PrChaSelect
# records reduced: avatar parts with sub 0x0002 keep [05][item][0200][u8 colour]; every other item -> [01][item]
# (13/13 worn records of the template). Fields other than id / name / worn records: UNKNOWN (template).
def _chalist_worn(rec):
    import inventory as INV
    if not rec or rec[0] == 0:
        return b'\x00'
    r = INV.parse_record(rec)
    if r['sub'] == 2:
        return b'\x05' + struct.pack('<IH', r['item'], 2) + rec[7:8]
    return b'\x01' + struct.pack('<I', r['item'])


def serialize_chalist(template_bytes, save):
    import inventory as INV
    b = template_bytes
    n = struct.unpack_from('<I', b, 18)[0]
    name_end = 22 + 2 * n
    head, mid_end = b[4:12], name_end + 31
    mid = b[name_end:mid_end]
    p = mid_end
    for _ in range(WORN):                                        # template worn records (to find the tail)
        r = INV.parse_record(b[p:])
        p += r['end'] if r['item'] else 1
    tail = b[p:]
    worn = b''.join(_chalist_worn(bytes.fromhex(save['records'][str(s)]) if str(s) in save['records'] else None)
                    for s in range(WORN))
    return b[:4] + head + struct.pack('<I', save['char_id']) + b[16:18] + _wstr(save['name']) + mid + worn + tail


def template_job():
    """job byte = bit 83 of the template archive (last byte of the head segment): 31 for the T1-1 character."""
    return bytes.fromhex(template()['segments'][0]['raw'])[-1]
