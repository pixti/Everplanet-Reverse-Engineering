"""Account roster: several characters per account, character create / delete / restore (analysis/world/features/
character-create.md). Storage: saves/account-<name>.json (roster) + saves/character-<id>.json (one per character, char_store).

Multiplayer direction: the roster and every character file are per account / per character already; a later multi-session
server keeps one Account per login and one loaded character per game connection (today: one account 'local', the selected
character is loaded into ep_server.Shared).

Wire formats (T1 captures 221218 / 181707 / 201302 + T3 190924 with the K exe; T1 static 0x939300 / 0x582810 / 0x58a680 /
0x9332a0; tools: scratchpad chalist_parse.py):
  character id on the wire (PqChaSelect / PqChaDelete / PqChaRestore / PuChaDeleteComplete): 4 bytes
      out[i] = SBOX[(id_byte[i] + i) & 0xff] (T1 0x939300, table T1 0xe7b080 = K 0xe614c0)            CONFIRMED 7/7 pairs
  PqChaCheckName [wstr name] -> PrChaCheckName [u32 0 = available / else 'notAvailableAlreadyUsed']   CONFIRMED (static)
  PqChaCreate [32 B pin token][wstr name][u32 class][u8 gender][u32 face][u32 skin][u8 skin colour][u32 hair]
      [u8 hair colour]; u32 / u8 encoded like the id (u8 = SBOX[v])                                 CONFIRMED 5/5
      class 1..9 = fighter .. bomby (progression.CLASSES), gender 2 (5/5 captures; = 'female' column of InitInven LIKELY)
  PrChaCreate [u32 result][list entry]; result -2 / -3 = 'failedSameName' (static 0x9332e0)            CONFIRMED
  PrChaList [u32 0][u32 n] n x entry:
      [u32 id][u16 slot][wstr name][u32 0][u8 state][u32 stamp][u8 job][u8 gender][u32 level]
      [u32 1][u8 a][u8 b][10 x 0] + 30 worn records (select-screen look, char_store._chalist_worn)
      state 2 = deletion pending (stamp 0x20cbb4d8, T1 1/1); T1 0 / T2,T3 1 otherwise (meaning UNKNOWN)
      a, b: 1 1 on every new character (5/5), later 2..7 / 1..2 (meaning UNKNOWN, kept per character)
  PqChaDelete [enc id][32 B token] -> PrChaDelete [u32 0][u32 stamp]   (T1 1/1)
  next PqChaList: the entry with state 2 -> the client sends PuChaDeleteComplete [enc id] (T1 1/1, after its messenger
      cleanup 0x582810; PuChaDeleteCompleteError when that cleanup fails) -> the character is removed.
  PqChaRestore [enc id][32 B token] -> PrChaRestore [u32 0]             (format: proto catalog; not captured)
New character (JobClassDb @kr, client data): InitInven equipment (male / female column) + bag items, InitialQuickSlot,
level-1 skills (LearnSkillClass reqJobClass cadet<Class>, first SkillLearnReq skillPoint 0 level 1), start = the default
entry PdChaMoveZone (map 257, T1 2/2 + T3 3/3 new characters arrive there).
"""
import glob, json, os, re, struct, threading, time

import char_store as CS
import inventory as INV
import progression as PG

HERE = os.path.dirname(os.path.abspath(__file__))
JOBDB_K = os.path.join(HERE, '..', '..', 'extracted', 'official', 'GameDb', '@kr', 'JobClassDb.bml.xml')

SBOX = bytes.fromhex(
    'ba7c70892116b0bdb541a257ff20f5efac7fd454293c82aada4e9847cb5b5134'
    '5c92f0ed563f77536a1e1805021f08fb94c161714bcdc48445375e27eab74af1'
    'c909b386b14d69d7cec07e493aa435005932a86de2af6fa1eb9e1d10bcfae5ad'
    '6c68d62d48d365abc675e04c06df2aca6644ddc8138e76fd0d39ee5011a70e93'
    '5862f6f7e8259dd2960b4381a030903da35dd564d9b22b6742c50ce78db8f388'
    '319c8fde83b4bb196b9b3bd074040ae9607228be2438037b8a85e3a6f9126ef8'
    'ae5299334f55dc9a017ac72ef21b790f265f78978b95911cfc73f42c15d840e6'
    'b91aec9f36075a23cfccdb8cc387e4173ea9c22f632280a57de1fe14d1b646bf')
_INV_SBOX = {v: i for i, v in enumerate(SBOX)}

H_PR_CHA_LIST, H_PR_CHA_CREATE, H_PR_CHA_CHECK_NAME = 0x65ede578, 0x45dc2136, 0x7ce95b39
H_PR_CHA_DELETE, H_PR_CHA_RESTORE = 0x30afa2a5, 0x672a9bf4
DELETE_STAMP = 0x20cbb4d8          # T1 PrChaDelete / pending list entry (1/1); the client treated it as due
CREATE_SAME_NAME = 0xfffffffe      # -2 -> 'ChaStage.failedSameName'
NAME_TAKEN = 1                     # PrChaCheckName != 0 -> 'ChaStage.notAvailableAlreadyUsed'
MAX_CHARACTERS = 8                 # localhost limit (the account slot count is not in the client data; T1 used 3)


# ---- wire --------------------------------------------------------------------------------------------------------------
def enc_u32(v):
    return bytes(SBOX[(b + i) & 0xff] for i, b in enumerate(struct.pack('<I', v & 0xffffffff)))


def dec_u32(b4):
    return struct.unpack('<I', bytes((_INV_SBOX[b] - i) & 0xff for i, b in enumerate(b4[:4])))[0]


def dec_u8(b):
    return _INV_SBOX[b]


def _wstr(s):
    return struct.pack('<I', len(s)) + s.encode('utf-16le')


def _rd_wstr(b, p):
    n = struct.unpack_from('<I', b, p)[0]
    return b[p + 4:p + 4 + 2 * n].decode('utf-16le', 'replace'), p + 4 + 2 * n


def parse_char_ref(body):
    """PqChaSelect / PqChaDelete / PqChaRestore / PuChaDeleteComplete(Error): character id at +4 (encoded)."""
    return dec_u32(body[4:8]) if len(body) >= 8 else None


def parse_check_name(body):
    return _rd_wstr(body, 4)[0] if len(body) >= 8 else ''


def parse_create(body):
    name, p = _rd_wstr(body, 36)
    f = body[p:p + 19]
    if len(f) < 19:
        raise ValueError('PqChaCreate too short (%d B)' % len(body))
    return dict(name=name, cls=dec_u32(f[0:4]), gender=dec_u8(f[4]), face=dec_u32(f[5:9]), skin=dec_u32(f[9:13]),
                skin_colour=dec_u8(f[13]), hair=dec_u32(f[14:18]), hair_colour=dec_u8(f[18]))


def list_entry(save, slot, deleting=False):
    look = save.get('list_look') or [1, 1]
    rec = save.get('records', {})
    worn = b''.join(CS._chalist_worn(bytes.fromhex(rec[str(s)]) if str(s) in rec else None) for s in range(CS.WORN))
    return (struct.pack('<IH', save['char_id'], slot) + _wstr(save['name'])
            + struct.pack('<IBI', 0, 2 if deleting else 0, DELETE_STAMP if deleting else 0)
            + struct.pack('<BBI', save.get('job', CS.template_job()) & 0xff, save.get('gender', 2) & 0xff, save['level'])
            + struct.pack('<IBB', 1, look[0] & 0xff, look[1] & 0xff) + bytes(10) + worn)


def pr_cha_list(entries):
    return struct.pack('<III', H_PR_CHA_LIST, 0, len(entries)) + b''.join(entries)


def pr_cha_create(result, entry=b''):
    return struct.pack('<II', H_PR_CHA_CREATE, result & 0xffffffff) + entry


def pr_cha_check_name(result):
    return struct.pack('<II', H_PR_CHA_CHECK_NAME, result & 0xffffffff)


def pr_cha_delete(result, stamp=DELETE_STAMP):
    return struct.pack('<III', H_PR_CHA_DELETE, result & 0xffffffff, stamp)


def pr_cha_restore(result):
    return struct.pack('<II', H_PR_CHA_RESTORE, result & 0xffffffff)


# ---- new character from the client's JobClassDb -------------------------------------------------------------------------
_jobdb = None


def jobdb():
    """{class: dict(equip=[(male, female)], bag=[(item, n)], quick=[(slot, type, id)], skills=[skill])}"""
    global _jobdb
    if _jobdb is None:
        t = open(JOBDB_K, encoding='utf-8').read()
        inv = t[t.find('<InitInven'):t.find('</InitInven>')]
        qs = t[t.find('<InitialQuickSlot'):t.find('</InitialQuickSlot>')]
        out = {}
        for c in PG.CLASSES:
            m = re.search(r'<Inven_%s>(.*?)</Inven_%s>' % (c, c), inv, re.S)
            q = re.search(r'<QuickSlotList_%s>(.*?)</QuickSlotList_%s>' % (c, c), qs, re.S)
            skills = []
            jname, job, level = start_job(c)
            for lm in re.finditer(r'<LearnSkillClass reqJobClass="%s" sclass="(\d+)"[^>]*>\s*<SkillLearnReq skillPoint="0" '
                                  r'level="(\d+)"/>' % jname, t):
                if int(lm.group(2)) <= level:
                    skills.append(int(lm.group(1)))
            out[c] = dict(
                equip=[(int(a), int(b)) for a, b in re.findall(r'<Equip male="(\d+)" female="(\d+)"/>', m.group(1))] if m else [],
                bag=[(int(a), int(b)) for a, b in re.findall(r'<Bag itemId="(\d+)" count="(\d+)"/>', m.group(1))] if m else [],
                quick=[(int(a), b, int(i)) for a, b, i in re.findall(
                    r'<QuickSlot slotIdx="(\d+)" type="(\w+)" cmdId="(\d+)"/>', q.group(1))] if q else [],
                skills=skills)
        _jobdb = out
    return _jobdb


# start job of a new character: cadet<Class> at level 1, except Aron / Bomby (타니): ContentDb (kr) hides cadetAron /
# regularAron / cadetBomby / regularBomby and their JobClassDb skill schools start at roseAron / blastBomby level 30 (every
# first SkillLearnReq level 30) -> those two start as that 2nd job at level 30 (K 2026-10-07: a level-1 Tani had no skills
# and 'learnable after job change'). Job bytes 45 / 51 = 2nd-job slot of the 6-id class blocks (ItemTable: '멸망한 용병
# 갑옷' 9 warrior + 45..48, '멸망한 마법 로브' 11 sorcerer + 51..54; LIKELY).
SPECIAL_START = {'aron': ('roseAron', 45, 30), 'bomby': ('blastBomby', 51, 30)}
# start position of a new character: map 257 (65.107, 285.907, -3.32) - T1 2/2 new characters (T3 3/3: 257 (63, 282))
START_MAP, START_POS = 257, [65.10698699951172, 285.9067077636719, -3.3205599784851074]


def start_job(cls):
    """-> (JobClassDb job name, job byte, level) of a new character of class cls"""
    if cls in SPECIAL_START:
        return SPECIAL_START[cls]
    return 'cadet' + cls[0].upper() + cls[1:], PG.CLASS_JOBS[cls][0], 1


QUICK_TYPE = {'skill': 1, 'item': 2}     # PrChaSelect quick slot types (char_store: 1 skill, 2 item, 7 vehicle)


def _look_record(item, colour=None):
    """avatar part record: face [01][item]; skin / hair [05][item][u16 sub 0002][u8 colour] (PrChaCreate 5/5)"""
    if colour is None:
        return b'\x01' + struct.pack('<I', item)
    return b'\x05' + struct.pack('<IHB', item, 2, colour & 0xff)


def new_character(char_id, req):
    """save dict of a new level-1 character (char_store save format) from a parsed PqChaCreate."""
    if not 1 <= req['cls'] <= len(PG.CLASSES):
        raise ValueError('class choice %s outside 1..%d' % (req['cls'], len(PG.CLASSES)))
    cls = PG.CLASSES[req['cls'] - 1]
    _, job, level = start_job(cls)
    db = jobdb()[cls]
    inv = INV.Inventory.from_save({'records': {}, 'money': 0}, job)
    worn = {}
    for item, colour in ((req['face'], None), (req['skin'], req['skin_colour']), (req['hair'], req['hair_colour'])):
        sl = INV.equip_slots(item)
        if not sl:
            raise ValueError('look item %d has no worn slot' % item)
        worn[sl[0]] = _look_record(item, colour)
    for male, female in db['equip']:
        item = female if req['gender'] == 2 else male
        sl = INV.equip_slots(item)
        if sl:
            worn[sl[0]] = INV.new_record(item)
    for s, rec in worn.items():
        r = INV.parse_record(rec)
        inv.slots[s], inv.records[s] = [r['item'], 1], rec
    for item, n in db['bag']:
        inv.add(item, n)
    quick = [[0, 0] for _ in range(CS.QUICK_SLOTS)]
    for idx, typ, cmd in db['quick']:
        if 0 <= idx < CS.QUICK_SLOTS:
            quick[idx] = [QUICK_TYPE.get(typ, 0), cmd]
    hp, mp, _ = PG.player_max_hp_mp(job, level)
    return dict(version=1, char_id=char_id, name=req['name'], job=job, gender=req['gender'], level=level, exp=0,
                hp=hp, mp=mp, used_sp=0, vitality=4000000, skills={str(s): 1 for s in db['skills']}, money=0,
                records=inv.save_records(), completed_quests=[], active_quests={}, quickslots=quick, vehicles=[],
                map=START_MAP, pos=list(START_POS), hp_model=1, list_look=[1, 1],
                look=dict(face=req['face'], skin=req['skin'], skin_colour=req['skin_colour'], hair=req['hair'],
                          hair_colour=req['hair_colour']), created=time.strftime('%Y-%m-%d %H:%M:%S'))


# ---- account roster ------------------------------------------------------------------------------------------------------
class Account:
    """saves/account-<name>.json: {version, name, characters: [{char_id, slot, delete: null | {t, stamp}}]}.
    Character state stays in saves/character-<id>.json (char_store.Store). Deleted characters move to saves/deleted/."""

    def __init__(self, store, name='local', log=None):
        self.store, self.name, self.log = store, name, log or (lambda m: None)
        self.lock = threading.Lock()
        self.path = os.path.join(store.dir, 'account-%s.json' % name)
        self.data = self._load()

    def _load(self):
        if os.path.exists(self.path):
            return json.load(open(self.path, encoding='utf-8'))
        ids = sorted(int(m.group(1)) for f in glob.glob(os.path.join(self.store.dir, 'character-*.json'))
                     for m in [re.match(r'character-(\d+)\.json$', os.path.basename(f))] if m)
        d = dict(version=1, name=self.name, characters=[dict(char_id=c, slot=i, delete=None) for i, c in enumerate(ids)])
        self.log('ACCOUNT %s: new roster from the existing saves %s' % (self.name, ids))
        return d

    def _write(self):
        if not self.store.enabled:
            return
        os.makedirs(self.store.dir, exist_ok=True)
        tmp = self.path + '.tmp'
        with open(tmp, 'w', encoding='utf-8') as f:
            json.dump(self.data, f, ensure_ascii=False, indent=1)
        os.replace(tmp, self.path)

    def characters(self):
        return sorted(self.data['characters'], key=lambda c: c['slot'])

    def find(self, char_id):
        return next((c for c in self.data['characters'] if c['char_id'] == char_id), None)

    def ensure(self, char_id):
        """the character loaded at start-up (profile id / template) is always on the roster"""
        with self.lock:
            if not self.find(char_id):
                self.data['characters'].append(dict(char_id=char_id, slot=self._free_slot(), delete=None))
                self._write()

    def _free_slot(self):
        used = {c['slot'] for c in self.data['characters']}
        return next(i for i in range(64) if i not in used)

    def all_names(self):
        """names of every character file on this server (names are unique per world, not per account)"""
        out = {}
        for f in glob.glob(os.path.join(self.store.dir, 'character-*.json')):
            try:
                d = json.load(open(f, encoding='utf-8'))
                out[d['name'].lower()] = d['char_id']
            except (OSError, ValueError, KeyError):
                pass
        return out

    def name_taken(self, name):
        return name.lower() in self.all_names()

    def next_id(self):
        ids = [c['char_id'] for c in self.data['characters']] + list(self.all_names().values())
        for f in glob.glob(os.path.join(self.store.dir, 'deleted', 'character-*.json')):
            m = re.search(r'character-(\d+)', f)
            if m:
                ids.append(int(m.group(1)))
        return max(ids + [0]) + 1

    def create(self, req):
        """-> (result, save | None, reason)"""
        with self.lock:
            name = req['name'].strip()
            if not name or len(name) > 12:
                return CREATE_SAME_NAME, None, 'name length %d' % len(name)
            if self.name_taken(name):
                return CREATE_SAME_NAME, None, 'name %r in use' % name
            if len([c for c in self.data['characters'] if not c.get('delete')]) >= MAX_CHARACTERS:
                return 1, None, 'roster full (%d, localhost limit)' % MAX_CHARACTERS
            cid = self.next_id()
            save = new_character(cid, dict(req, name=name))
            self.store.save(save, 'character created')
            self.data['characters'].append(dict(char_id=cid, slot=self._free_slot(), delete=None))
            self._write()
            return 0, save, 'created'

    def mark_delete(self, char_id):
        with self.lock:
            c = self.find(char_id)
            if not c:
                return False
            c['delete'] = dict(t=time.time(), stamp=DELETE_STAMP)
            self._write()
            return True

    def restore(self, char_id):
        with self.lock:
            c = self.find(char_id)
            if not c or not c.get('delete'):
                return False
            c['delete'] = None
            self._write()
            return True

    def finalize_delete(self, char_id):
        """remove a pending-deletion character from the roster; its file moves to saves/deleted/ (kept, not erased)"""
        with self.lock:
            c = self.find(char_id)
            if not c or not c.get('delete'):
                return False
            self.data['characters'].remove(c)
            self._write()
            src = self.store.path(char_id)
            if os.path.exists(src) and self.store.enabled:
                dst_dir = os.path.join(self.store.dir, 'deleted')
                os.makedirs(dst_dir, exist_ok=True)
                os.replace(src, os.path.join(dst_dir, 'character-%d.%s.json' % (char_id, time.strftime('%Y%m%d-%H%M%S'))))
            return True
