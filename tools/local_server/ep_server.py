"""Localhost EverPlanet server following the T1-1 REAL-SERVER flow — test harness.

Scope (analysis/reports/t1-server-state-machine.md, Phases 1-5 minimal):
  Login -> World List -> Character List -> Character Select -> PdChaMoveServer
  -> new Game Server connection -> PuChaEnterServer -> PdChaMoveZone -> PuChaMoveZoneAck
Phase 5.1: --entry-batch zone replays the T1-1 map-entry snapshot (NPC / portal / reactor / monster
appear packets, original bytes, fixtures/T1-1-zones.json) after PuChaMoveZoneAck — display only.
Portal move: PuEnterPortal[inst] -> captured PdChaMoveZone of the destination -> Ack -> destination snapshot.
Phase 6: PqChaOut -> PrChaOut, then the existing character list / select handlers on the game connection.
Chat: PuChaSay [0, "", text] -> PdChaSay [character id, 0, name, 0, text] (T1 real-server form).
NPC dialog: PuNpcInteractHello -> captured PdNpcInteractResponse, PuNpcInteractAction -> PdNpcInteractAction echo.
Quest accept: PqQuestAccept -> original T1-1 PrQuestAccept (quests 19, 20, 21 only; fixtures/T1-quest.json).
Quest report: PqQuestReport -> original T1-1 PrQuestReport (quest 18 only; achievement/stat packets not sent).
NPC service: PuNpcInteractService [0x70102001, 02] -> original T1-1 PdInvokeGameService (shop window of 4010003).
Shop / item use (T1-1 exact requests only): PqInvenUse[406] -> PrInvenUse, PqShopBuy[0x70102001, 203010001, 0, 5, 200]
-> PrShopBuy, PqShopSell[406, 5] -> PrShopSell (original bytes; other items / slots / counts are not answered).
NOT implemented: NPC choices / other NPC services, other shop items, monster behaviour, combat, skills, shop, /commands, GM packets
(requests are logged and ignored).

Layering
  ep_server.py   protocol FLOW of the T1 real server (states, which request is answered by which
                 message, generated values: PcFirstMessage keys, SyncTick, addresses, tokens)
  profile_*.py   DATA: the original S2C bytes used as answers (profile_t1.py = T1-1 capture)
  wire.py / messages.py   framing and message builders (shared with login_server/world_server)

One endpoint, like the T1 real server (all T1-1 game connections went to the login IP:3392): every
connection starts the same way (server-first PcFirstMessage, SyncTick x8, SyncDateTime); its role is
decided by the first other request: PqLogin = login, PqWorldMoveIn = world, PuChaEnterServer = game.
--world-port / --game-port may point the client at separate listeners instead (same logic).

Plaintext: PcFirstMessage keyA == keyB -> K = 0 (CONFIRMED on login + world connections with the
real T1 client; game connection LIKELY, same class/reader).

usage:
  python tools/local_server/ep_server.py [--host 127.0.0.1] [--port 3392] [--public-host 127.0.0.1]
         [--world-port N] [--game-port N] [--pin2 registered|unregistered] [--entry-batch none|state|zone]
"""
import argparse, json, os, random, secrets, socket, struct, sys, threading, time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import wire
import messages as M
import world_state as W
import stat_patch
from login_server import Log, recv_frame
from profile_t1 import ProfileT1
import progression as PG
import inventory as INV
import char_store as CS
import account_store as ACC
from reactor_engine import ReactorEngine
import admin_service as AS
_ADMIN_CAPTURE = threading.local()      # admin channel: collects the '[서버]' chat lines of one call

LOGDIR = os.path.join(HERE, 'logs')
CATALOG = os.path.join(HERE, '..', '..', 'analysis', 'net', 'proto-catalog.json')
SYNC = {'PqSyncTick', 'PqSyncDateTime'}
# character state: char_store.py (template = the T1-1 PrChaSelect values: L1, EXP 335, SP 0, skills 2160001..4 L1,
# vitality 4000000, money 82; afterwards saves/character-<id>.json)
REBIRTH_USES_MAX = 5                      # GameConstDb baseMaxRebirthCount
ITEM_INST_BASE = 0x60100000               # ground item instances (T1 server: 0x6000xxxx)
ROLE_BY_FIRST = {'PqLogin': 'login', 'PqWorldMoveIn': 'world', 'PuChaEnterServer': 'game'}

# milestones, in flow order (a run reports how far the client got)
MILESTONES = ['LOGIN', 'WORLD_LIST', 'WORLD_SELECT', 'WORLD_CONNECT', 'WORLD_MOVEIN', 'AUTH',
              'CHA_LIST', 'CHA_SELECT', 'MOVE_SERVER', 'GAME_CONNECT', 'ENTER_SERVER', 'MOVE_ZONE',
              'ZONE_ACK']
# after the first entry: portal move (Phase 5.1+) and return to character select (Phase 6)
EXTRA_MILESTONES = ['PORTAL_MOVE', 'PORTAL_ZONE_ACK', 'CHA_OUT', 'REENTER_SERVER', 'REENTER_ZONE_ACK']
OTHER_MILESTONES = ['CHAT', 'NPC_DIALOG', 'QUEST_ACCEPT', 'QUEST_REPORT', 'NPC_SERVICE', 'ITEM_USE', 'SHOP_BUY', 'SHOP_SELL',
                    'SHOP_REBUY', 'REPAIR', 'SKILL_LEARN', 'QUICKSLOT', 'CARDBOOK', 'TRANSPORT', 'CHANNEL_INFO',
                    'CHANNEL_MOVE', 'ROOM_LIST', 'PARTY_WANTED', 'WHOIS', 'CASH_SHOP', 'COMBAT', 'MONSTER_DEATH',
                    'MONSTER_RESPAWN', 'SKILL_BUFF', 'FUNC_ITEM', 'EMOTION', 'PLAYER_DEATH', 'REVIVE']        # independent features (not part of the ordered entry/return path)


_MON_NAMES = None


def ServerConn_names():
    """MonsterTable id -> Korean name (analysis/dttb-csv/ids.tsv), for logs"""
    global _MON_NAMES
    if _MON_NAMES is None:
        _MON_NAMES = {}
        f = os.path.join(HERE, '..', '..', 'analysis', 'dttb-csv', 'ids.tsv')
        if os.path.exists(f):
            for line in open(f, encoding='utf-8'):
                q = line.rstrip('\n').split('\t')
                if len(q) >= 3 and q[1] == 'MonsterTable' and q[0].isdigit():
                    _MON_NAMES[int(q[0])] = q[2]
    return _MON_NAMES


def pair_src(info):
    """log label of a captured pair: session, character, dialog NPC, capture delay, occurrence."""
    if 'session' not in info:                                   # T1-1-only fixture (fixtures/T1-quest.json)
        return 'T1-1, npc 0x%08X, T1 +%d ms' % (info['dialog_npc'] or 0, info['response']['dt_ms'])
    npc = ', npc 0x%08X' % info['dialog_npc'] if info.get('dialog_npc') else ''
    occ = ', capture %d/%d' % (info['occurrence'], info['occurrences']) if info.get('occurrences', 1) > 1 else ''
    return '%s char %s%s, T1 +%d ms%s' % (info['session'], info['player_id'], npc, info['response']['dt_ms'], occ)


def class_names():
    names = {}
    if os.path.exists(CATALOG):
        for e in json.load(open(CATALOG, encoding='utf-8')):
            names[int(e['hash'], 16)] = e['name']
    return names


class Shared:
    """state shared by all connections of one server process."""
    def __init__(self, args, profile, log):
        self.args, self.profile, self.log = args, profile, log
        self.names = class_names()
        self.stat_cfg = getattr(args, 'stat_cfg', None)      # test-only value overrides (stat_patch)
        self.lock = threading.Lock()
        self.tokens = {}                      # 32-byte token -> ('world'|'game', issuing conn id)
        self.reached = []                     # milestones in the order reached
        self.next_id = 0
        self.next_item = ITEM_INST_BASE
        self.rng = random.Random()
        CS.set_bag_size(getattr(args, 'bag_size', None) or 24)
        INV.BAG_SIZE = CS.BAG
        self.store = CS.Store(getattr(args, 'save_dir', None) or CS.SAVE_DIR, enabled=not getattr(args, 'no_save', False), log=log)
        self.account = ACC.Account(self.store, log=log)      # roster of this (single, local) account: account_store.py
        if getattr(args, 'damage_model', 'original') == 'original' and getattr(args, 'monster_attack', True):
            try:
                W.combat_emu_init()                              # client hit function in Unicorn (world_state)
            except Exception as e:
                log('COMBAT client hit function unavailable (%s: %s) - fitted model used' % (type(e).__name__, e))
                args.damage_model = 't1fit'
        self.load_character()
        self.account.ensure(self.char_id)
        if getattr(args, 'autosave_s', 0) and self.store.enabled:
            threading.Thread(target=self._autosave, daemon=True).start()

    # ---- server-owned character state (char_store.py; analysis/reports/server-character-state.md) -----------------
    # The character lives in this process (fields below + inv) and in saves/character-<id>.json. PrChaSelect /
    # PrChaList are serialized from it (char_store), so a relog shows the current state instead of the capture.
    def load_character(self, char_id=None):
        if char_id is not None:
            self.profile.player_id = char_id      # entity id in built / patched packets (single active character)
        save, save_path = self.store.load(self.profile.player_id)
        self.char_id, self.char_name = save['char_id'], save['name']
        self.player_exp = save['exp']              # EXP within the current level
        if getattr(self.args, 'exp_set', None) is not None:
            self.player_exp = self.args.exp_set
        self.level, self.skill_points, self.vitality = save['level'], save['used_sp'], save['vitality']
        self.hp, self.mp = save['hp'], save['mp']  # current HP / MP (changed by _player_damage / revive; no regen model)
        # maximum HP / MP = the client's own calculation, reported in PuLeaveLog_LevelInfo 'mhp' / 'mmp' (the server has no
        # stat formula). T1 revive HP/MP = exactly those values (M-K 527 / 200 = LevelInfo t 6928). None = not reported yet.
        self.max_hp, self.max_mp = save.get('max_hp'), save.get('max_mp')
        self.max_level = save.get('max_level')     # level of that LevelInfo report (a level-up makes it stale)
        self.pdef = save.get('pdef')               # physical defense from the same LevelInfo (monster hit model input)
        self.cstats = dict(save.get('cstats') or {})   # LevelInfo pdod / pbc / pdcb (client hit function inputs)
        # death state (field death -> PdOpenRebirthDlg -> PuCharRebirth): None or dict(map, pos, cause, t)
        self.death = save.get('death')
        # my planet (planet.py): dict(name) once created, the map/position left for it, vault money, board, spring day
        self.planet = save.get('planet')
        self.planet_origin = save.get('planet_origin')
        self.bank_money = save.get('bank_money', 0)
        self.planet_board = save.get('planet_board', [])
        self.planet_well_day = save.get('planet_well_day')
        self.skills = {int(k): v for k, v in save['skills'].items()}
        self.vehicles = set(save.get('vehicles', []))   # owned (PdVehicleAcquired); riding = vehicle id or None
        self.riding = None
        # active timed buffs survive a relog (T3 132 B PdChaMoveZone carries them; T1 re-sends them after every zone
        # ack): saved with their start wall time, restored if not expired; timers restart at the first zone ack.
        now = time.time()
        self.buffs = {}
        for b in save.get('buffs') or []:
            if b.get('dur') and b['t'] + b['dur'] / 1000.0 > now + 1:
                self.buffs[b['group']] = dict(serial=b['serial'], buff=b['buff'], t=b['t'], dur=b['dur'], tick=None, timer=False)
        self.buff_serial = max([b['serial'] for b in self.buffs.values()] + [0x3000])
        self.job = save.get('job', CS.template_job())
        for q in sorted(save.get('completed_quests') or []):   # job change quests reported before 2026-10-07 (no
            nj = PG.quest_job_change(q)                        # PrChangeJobClass was sent then): apply them now
            if nj is not None and PG.JOB_CLASS.get(nj) == PG.JOB_CLASS.get(self.job) and \
                    PG.CLASS_JOBS[PG.JOB_CLASS[nj]].index(nj) > PG.CLASS_JOBS[PG.JOB_CLASS[self.job]].index(self.job):
                self.log('STATE job %s -> %s from completed job change quest %d' % (self.job, nj, q))
                self.job = nj
        self.gender = save.get('gender', 2)          # PrChaList entry byte (2 on every captured character)
        self.list_look = save.get('list_look')       # PrChaList [u8][u8] after [u32 1] (UNKNOWN; 1 1 when created)
        self.look = save.get('look')                 # PqChaCreate face / skin / hair choices
        self.created = save.get('created')
        self.inv = INV.Inventory.from_save(save, self.job)
        fhp, fmp, how = PG.player_max_hp_mp(self.job, self.level)
        if save_path and not save.get('hp_model') and fhp:     # (no save = the captured template: keep its values)
            # saves from before the HP model carry the template HP / MP (T1-1 L1 275 / 43) whatever the level ->
            # start full, like a fresh login of a rested character (2026-10-04: L48 client max 3308, server had 275)
            self.log('STATE hp/mp %d/%d of an old save -> full %d/%d (%s)' % (self.hp, self.mp, fhp, fmp, how))
            self.hp, self.mp = fhp, fmp
        mhp, mmp, _ = self.stat_max()
        self.hp, self.mp = min(self.hp, mhp or self.hp), min(self.mp, mmp or self.mp)
        self.login_hp, self.login_mp = self.hp, self.mp
        self.quests = {int(q): list(c) for q, c in save['active_quests'].items()}
        self.completed = set(save['completed_quests'])
        self.quickslots = [list(x) for x in save['quickslots']]
        self.saved_map = save.get('map')
        self.saved_pos = tuple(save['pos']) if save.get('pos') else None
        self.hub_origin = save.get('hub_origin')   # map left through a hubSave portal (hubLoad returns there, LIKELY)
        self.waypoint = save.get('waypoint')       # PqWayPoint map (travel receiver destination)
        self.waypoint_uses = save.get('waypoint_uses', 5)
        # 'revive nearby' uses (K revive window: closeRebirthMsg_d '하루에 %d번만 가까운 곳에서 부활'; the client refuses the
        # button itself at 0 - player +0xe74, K 0x9e9b3e). Wire: stat archive bit 97 (mask byte 12 0x02) u8 (T1 reader
        # 0x975d29, K apply 0x5760b1). GameConstDb baseMaxRebirthCount 5 / refilledRebirthCount 2 (refill timing UNKNOWN:
        # localhost = back to 5 each day). Never sent before 2026-10-07 -> the K client had 0 and blocked 'here'.
        self.rebirth_uses = save.get('rebirth_uses', REBIRTH_USES_MAX)
        self.rebirth_day = save.get('rebirth_day')
        self.coll_diag = None                      # collision diagnostics log (collision_diag.py), never corrects
        # collision prototype (collision_move.py / tools/collision/world.py): monsters are kept out of walls by the
        # server (the client has no monster collision), player moves are checked and logged (the client collides;
        # no correction packet is known) - analysis/reports/collision-analysis.md 16~19
        import collision_move
        self.collision = collision_move.ServerCollision(
            self.log, monster=getattr(self.args, 'monster_collision', True), player=getattr(self.args, 'player_collision', 'log'))
        if getattr(self.args, 'collision_log', True):
            import collision_diag
            self.coll_diag = collision_diag.CollisionDiag(self.log, getattr(self.args, 'pos_log_interval', 1.0))
        self.vehicle_sync = bool(self.vehicles)
        self.ground = {}                      # item inst -> dict(item, count, money)
        self.dur_sync = []                    # test-only --dur-set slots, announced at the next zone entry
        for sl, v in (getattr(self.args, 'dur_set', None) or {}).items():
            if self.inv.set_durability(sl, v):
                self.dur_sync.append(sl)

    def switch_character(self, char_id):
        """character select of another roster character: the current one is saved, the other one loaded"""
        self.save('character switch')
        self.load_character(char_id)
        self.log('ACCOUNT active character -> %d %s (L%d job %s)' % (self.char_id, self.char_name, self.level, self.job))

    def to_save(self):
        return dict(version=1, char_id=self.char_id, name=self.char_name, job=self.job, level=self.level,
                    exp=self.player_exp, hp=self.hp, mp=self.mp, used_sp=self.skill_points, vitality=self.vitality,
                    skills={str(k): v for k, v in sorted(self.skills.items())}, money=self.inv.money,
                    records=self.inv.save_records(), completed_quests=sorted(self.completed),
                    active_quests={str(q): list(c) for q, c in sorted(self.quests.items())},
                    quickslots=[list(x) for x in self.quickslots], vehicles=sorted(self.vehicles), map=self.saved_map,
                    pos=list(self.saved_pos) if self.saved_pos else None, hub_origin=self.hub_origin,
                    max_hp=self.max_hp, max_mp=self.max_mp, max_level=self.max_level, pdef=self.pdef, cstats=self.cstats,
                    death=self.death,
                    hp_model=1, planet=self.planet, planet_origin=self.planet_origin, bank_money=self.bank_money,
                    planet_board=self.planet_board, planet_well_day=self.planet_well_day,
                    waypoint=self.waypoint, waypoint_uses=self.waypoint_uses, gender=self.gender,
                    rebirth_uses=self.rebirth_uses, rebirth_day=self.rebirth_day,
                    list_look=self.list_look, look=self.look, created=self.created,               # hp / mp written by the HP model (older saves: template values)
                    buffs=[dict(group=g, serial=b['serial'], buff=b['buff'], t=b['t'], dur=b['dur'])
                           for g, b in sorted(getattr(self, 'buffs', {}).items()) if b.get('dur') and not b.get('region')])

    def combat_stats(self):
        """defender inputs of the client hit function: the client's LevelInfo report, else rough defaults
        (pdef 210 = T1 L9-13; pdod 6 x level + 40 ~ T1 vampire L7 107 / L8 82 - LIKELY scale only)"""
        return dict(pdef=self.pdef if self.pdef is not None else 210,
                    pdod=self.cstats.get('pdod', 6 * self.level + 40), pbc=self.cstats.get('pbc', 0.0),
                    pdcb=self.cstats.get('pdcb', 0.0))

    def stat_max(self):
        """-> (max HP, max MP, how): the client's own LevelInfo report at the current level (exact, incl. equipment and
        buffs), else the server formula (progression.player_max_hp_mp: base attributes only)."""
        if self.max_hp and self.max_mp and self.max_level == self.level:
            return self.max_hp, self.max_mp, 'client LevelInfo L%d' % self.level
        return PG.player_max_hp_mp(self.job, self.level)

    def save(self, why):
        try:
            return self.store.save(self.to_save(), why)
        except Exception as e:                # never let a save failure take the session down
            self.log('SAVE FAILED (%s): %s: %s' % (why, type(e).__name__, e))
            return False

    def _autosave(self):
        while True:
            time.sleep(self.args.autosave_s)
            self.save('autosave')

    def chaselect(self):
        return CS.serialize_chaselect(CS.template()['segments'], CS.chaselect_state(self.to_save()))

    def new_item_inst(self):
        with self.lock:
            self.next_item += 1
            return self.next_item

    def conn_id(self):
        with self.lock:
            self.next_id += 1
            return self.next_id

    def issue(self, kind, cid):
        tok = secrets.token_bytes(32)
        with self.lock:
            self.tokens[tok] = (kind, cid)
        return tok

    def check(self, tok, kind):
        with self.lock:
            return self.tokens.get(tok, (None, None))[0] == kind

    def mark(self, m, cid):
        with self.lock:
            if m not in self.reached:
                self.reached.append(m)
        self.log('  ** MILESTONE %-13s (conn %d)' % (m, cid))


class Conn(ReactorEngine):
    def __init__(self, sock, addr, sh):
        self.sock, self.addr, self.sh = sock, addr, sh
        self.p, self.log, self.args = sh.profile, sh.log, sh.args
        self.id = sh.conn_id()
        self.role = None
        self.ticks = 0
        self.after_zone = []
        self.move_zone = None          # last PdChaMoveZone sent on this connection (its zoneKey / map)
        self.dialog_npc = None         # NPC instance of the open dialog (last answered PuNpcInteractHello)
        self.ai_log = getattr(sh.args, 'ai_log', False)   # monster AI diagnostics (--ai-log)
        self.monsters, self.zone_gen = {}, 0   # combat: monsters of the current map snapshot (HP, regen, appear bytes)
        self.reactors = {}                     # reactors of the current map snapshot (id, appear bytes)
        self.ai_lock = threading.Lock()
        self.player_pos = None                 # last PuChaPosNotify position (packet units)
        self.dungeon, self.dungeon_exit = None, None     # current instance dungeon run (dungeon.py)
        self.player_dir = None                 # last PuChaPosNotify direction byte (+10)
        self.player_track = None               # last PuChaPosNotify position (world x, y, z) of this map (collision check)
        self.combat_on = False                 # PdCombatCondition state sent to the client
        self.send_lock = threading.Lock()
        self.closed = False
        self.via_portal = False
        self.area_events = set()               # area-skill instances created and not yet removed (PcZoRemove)
        self.revive_pos = None                 # revive PdChaMoveZone position, until its PuChaMoveZoneAck
        # aggro distances (analysis/world/aggro/distance-report.md): command line in WORLD units, packet units inside
        # (x 4). detection (unprovoked sight) and release (leash) are separate values.
        self.AGGRO_RANGE = 4.0 * float(getattr(sh.args, 'aggro_range', None) or self.AGGRO_RANGE / 4.0)
        self.LEASH = 4.0 * float(getattr(sh.args, 'leash_range', None) or self.LEASH / 4.0)
        self.player_moved_t = 0.0              # last PuChaPosNotify with a new x, y (stationary check of the aggro log)
        self.SIGHT_MAX = int(getattr(sh.args, 'aggro_max', None) or self.SIGHT_MAX)
        g = getattr(sh.args, 'aggro_level_gap', None)
        self.AGGRO_LEVEL_GAP = self.AGGRO_LEVEL_GAP if g is None else int(g)
        self.AGGRO_LOW_RANGE = 4.0 * float(getattr(sh.args, 'aggro_low_range', None) or self.AGGRO_LOW_RANGE / 4.0)

    # ---- io ----------------------------------------------------------------------------------
    def send(self, name, body, src, quiet=False):
        if name == 'PdChaMoveZone' and getattr(self.args, 'zone_buffs', 'movezone') == 'movezone':
            body, n = self._move_zone_with_buffs(body)
            if n:
                src += ' +%d buff/ride entries (T3 132 B form)' % n
        if self.sh.stat_cfg:                    # test-only: rewrite EXP/marble/move-speed in replay bytes
            new = stat_patch.apply(body, name, self.sh.stat_cfg, log=self.log)
            if new != body:
                body, src = new, src + '+patch'
        with self.send_lock:                   # combat timers send from other threads
            self.sock.sendall(wire.frame(body))
        if not quiet:                          # idle-move replay is high-volume -> logged as a summary instead
            self.log('c%d S->C %-20s %5d B  %-8s role=%s' % (self.id, name, len(body), src, self.role))

    def run(self):
        self.log('c%d CONNECT from %s:%d' % (self.id, self.addr[0], self.addr[1]))
        self.sock.settimeout(self.args.timeout)
        self.send('PcFirstMessage', M.pc_first_message(self.args.country), 'gen')   # keyA == keyB -> plaintext
        buf = b''
        try:
            while True:
                body, buf = recv_frame(self.sock, buf)
                if body is None:
                    self.log('c%d CLIENT closed connection (role=%s)' % (self.id, self.role)); break
                if len(body) < 4:
                    self.log('c%d C->S <short %d B> %s' % (self.id, len(body), body.hex(' '))); continue
                h = struct.unpack_from('<I', body)[0]
                name = self.sh.names.get(h, 'unknown(%08x)' % h)
                self.log('c%d C->S %-20s %5d B           role=%s' % (self.id, name, len(body), self.role))
                try:
                    self.dispatch(name, body)
                except (ConnectionError, OSError):
                    raise
                except Exception as e:           # one bad request/answer must not drop the client's connection
                    import traceback
                    self.log('c%d ERROR in %s handler: %s %s (connection kept) %s' % (
                        self.id, name, type(e).__name__, e, traceback.format_exc(limit=3)))
        except socket.timeout:
            self.log('c%d TIMEOUT (%d s without client traffic) role=%s' % (self.id, self.args.timeout, self.role))
        except (ConnectionError, OSError) as e:
            self.log('c%d socket %s: %s (role=%s)' % (self.id, type(e).__name__, e, self.role))
        except Exception as e:
            self.log('c%d ERROR %s %s (role=%s)' % (self.id, type(e).__name__, e, self.role))
        finally:
            self.closed = True
            self.sock.close()
            if getattr(self.sh, 'game_conn', None) is self:
                self.sh.game_conn = None
            if self.role == 'game':
                self.sh.save('game connection closed')

    # ---- flow --------------------------------------------------------------------------------
    def dispatch(self, name, body):
        if name == 'PqSyncTick':
            self.ticks += 1
            return self.send('PrSyncTick', M.pr_sync_tick(M.pq_sync_client_tick(body)), 'gen')
        if name == 'PqSyncDateTime':
            return self.send('PrSyncDateTime', self.p.reply('PrSyncDateTime'), 'fixture')
        if self.role is None:
            self.role = ROLE_BY_FIRST.get(name, 'unknown')
            self.log('c%d role = %s (first request %s, after %d SyncTick)' % (self.id, self.role, name, self.ticks))
            if self.role == 'world':
                self.sh.mark('WORLD_CONNECT', self.id)
            elif self.role == 'game':
                self.sh.mark('GAME_CONNECT', self.id)
        h = getattr(self, 'on_' + name, None)
        if h is None:
            self.log('c%d    (not handled: %s, payload %s)' % (self.id, name, body[4:36].hex(' ')))
            if self.role == 'game' and 'ZONE_ACK' in self.sh.reached:
                self.after_zone.append(name)
            return
        h(body)

    def reply(self, cls):
        self.send(cls, self.p.reply(cls), 'fixture')

    # login connection (the world connection also accepts the world-list requests: T1-1 users go
    # back from character select with PqWorldLeave and reselect the world on the same connection)
    def on_PqLogin(self, body):
        self.reply('PrLogin'); self.sh.mark('LOGIN', self.id)

    def on_PqWorldList(self, body):
        self.reply('PrWorldList'); self.sh.mark('WORLD_LIST', self.id)

    def on_PqWorldSelect(self, body):
        wid = struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else None
        tok = self.sh.issue('world', self.id)
        port = self.args.world_port or self.args.port
        self.send('PrWorldSelect', M.pr_world_select_t1(self.args.public_host, port, tok), 'gen')
        self.log('c%d    world %s -> %s:%d, tokenA issued' % (self.id, wid, self.args.public_host, port))
        self.sh.mark('WORLD_SELECT', self.id)

    # world connection
    def on_PqWorldMoveIn(self, body):
        # T1-1: [u32 acct][u8 1][u32 32][32 B tokenA]  (45 B)
        tok = body[4 + 4 + 1 + 4:4 + 4 + 1 + 4 + 32] if len(body) >= 45 else b''
        ok = self.sh.check(tok, 'world')
        self.log('c%d    PqWorldMoveIn %d B, tokenA %s' % (self.id, len(body), 'MATCH' if ok else
                                                           'MISMATCH/absent (answered anyway)'))
        self.reply('PrWorldMoveIn'); self.sh.mark('WORLD_MOVEIN', self.id)

    def on_PqAuthLogin(self, body):
        self.reply('PrAuthLogin')
        self.send('PrUserPin2Check', self.p.pin2_presend, 'fixture(presend %s)' % self.p.pin2)
        self.sh.mark('AUTH', self.id)

    def on_PqChaList(self, body):
        sh = self.sh
        entries, names = [], []
        for c in sh.account.characters():
            save = sh.to_save() if c['char_id'] == sh.char_id else sh.store.read(c['char_id'])
            if not save:
                self.log('c%d    roster character %d: no save file - not listed' % (self.id, c['char_id'])); continue
            entries.append(ACC.list_entry(save, c['slot'], deleting=bool(c.get('delete'))))
            names.append('%d %s L%d%s' % (save['char_id'], save['name'], save['level'], ' (deleting)' if c.get('delete') else ''))
        self.send('PrChaList', ACC.pr_cha_list(entries), 'gen(character list: %s)' % ', '.join(names))
        sh.mark('CHA_LIST', self.id)

    # character create / delete (account_store.py, analysis/world/features/character-create.md)
    def on_PqChaCheckName(self, body):
        name = ACC.parse_check_name(body)
        taken = self.sh.account.name_taken(name) or not name.strip()
        self.send('PrChaCheckName', ACC.pr_cha_check_name(ACC.NAME_TAKEN if taken else 0),
                  'gen(name %r %s)' % (name, 'in use' if taken else 'available'))

    def on_PqChaCreate(self, body):
        sh = self.sh
        try:
            req = ACC.parse_create(body)
            res, save, why = sh.account.create(req)
        except (ValueError, KeyError, IndexError) as e:
            req, res, save, why = None, 1, None, '%s %s' % (type(e).__name__, e)
        if save is None:
            self.send('PrChaCreate', ACC.pr_cha_create(res), 'gen(create refused: %s)' % why); return
        c = sh.account.find(save['char_id'])
        self.send('PrChaCreate', ACC.pr_cha_create(0, ACC.list_entry(save, c['slot'])),
                  'gen(character created: %d %s job %d, class choice %d, %d items, skills %s)' % (
                      save['char_id'], save['name'], save['job'], req['cls'], len(save['records']), sorted(save['skills'])))

    def on_PqChaDelete(self, body):
        cid = ACC.parse_char_ref(body)
        if cid == self.sh.char_id and getattr(self.sh, 'game_conn', None) is not None:
            self.log('c%d    PqChaDelete %s: character in play' % (self.id, cid))
        ok = self.sh.account.mark_delete(cid)
        self.send('PrChaDelete', ACC.pr_cha_delete(0 if ok else 1),
                  'gen(character %s %s)' % (cid, 'deletion pending' if ok else 'not on the roster'))

    def on_PqChaRestore(self, body):
        cid = ACC.parse_char_ref(body)
        ok = self.sh.account.restore(cid)
        self.send('PrChaRestore', ACC.pr_cha_restore(0 if ok else 1), 'gen(character %s deletion %s)' % (
            cid, 'cancelled' if ok else 'not pending'))

    def on_PuChaDeleteComplete(self, body):
        cid = ACC.parse_char_ref(body)
        self.log('c%d    PuChaDeleteComplete %s -> %s' % (self.id, cid, 'removed (file kept in saves/deleted)'
                                                          if self.sh.account.finalize_delete(cid) else 'not pending'))

    def on_PuChaDeleteCompleteError(self, body):
        # the client's messenger cleanup failed (0x582810); the server deletion is the same (localhost: no messenger)
        cid = ACC.parse_char_ref(body)
        self.log('c%d    PuChaDeleteCompleteError %s -> %s' % (self.id, cid, 'removed (file kept in saves/deleted)'
                                                               if self.sh.account.finalize_delete(cid) else 'not pending'))

    def on_PqUserPin2Check(self, body):
        self.reply('PrUserPin2Check')

    def on_PqUserPin2Register(self, body):
        self.reply('PrUserPin2Register')

    def on_PqWorldLeave(self, body):
        self.reply('PrWorldLeave')

    def on_PqChaSelect(self, body):
        sh = self.sh
        cid = ACC.parse_char_ref(body)
        c = sh.account.find(cid) if cid is not None else None
        if c and cid != sh.char_id and not c.get('delete') and sh.store.read(cid):
            sh.switch_character(cid)
        elif cid != sh.char_id:
            self.log('c%d    PqChaSelect character %s: %s - keeping %d' % (
                self.id, cid, 'deletion pending' if c else 'not on the roster', sh.char_id))
        sh.save('character select')
        sh.riding, sh.ground = None, {}
        sh.vehicle_sync = bool(sh.vehicles)
        self.send('PrChaSelect', sh.chaselect(), 'gen(character state: L%d exp %d money %d, %d items, quests %s, map %s)'
                  % (sh.level, sh.player_exp, sh.inv.money, len(sh.inv.slots), sorted(sh.quests), sh.saved_map))
        self.log('c%d    CHARSTATE select: L%d exp %d SP %d HP %d MP %d money %d | worn %s | bags %d items | active quests %s '
                 '| done %d | quickslots %d set | vehicles %s' % (
                     self.id, sh.level, sh.player_exp, sh.skill_points, sh.hp, sh.mp, sh.inv.money,
                     {k: v[0] for k, v in sorted(sh.inv.slots.items()) if k < 30 and v[0] // 1000000 == 201},
                     len([k for k in sh.inv.slots if k >= 200]), {q: c for q, c in sorted(sh.quests.items())},
                     len(sh.completed), sum(1 for t, i in sh.quickslots if t), sorted(sh.vehicles)))
        sh.mark('CHA_SELECT', self.id)
        tok = self.sh.issue('game', self.id)
        port = self.args.game_port or self.args.port
        self.send('PdChaMoveServer', M.pd_cha_move_server(self.args.public_host, port, tok), 'gen')
        self.log('c%d    game server -> %s:%d, tokenB issued' % (self.id, self.args.public_host, port))
        self.sh.mark('MOVE_SERVER', self.id)

    def on_PqEsaleSearch(self, body):
        self.log('c%d    PqEsaleSearch: no answer (T1-1: the client moves to the game server without one)' % self.id)

    # game connection
    def on_PuChaEnterServer(self, body):
        # T1-1: [u8 1][u32 32][32 B tokenB]  (41 B)
        tok = body[4 + 1 + 4:4 + 1 + 4 + 32] if len(body) >= 41 else b''
        ok = self.sh.check(tok, 'game')
        self.log('c%d    PuChaEnterServer %d B, tokenB %s' % (self.id, len(body), 'MATCH' if ok else
                                                            'MISMATCH/absent (answered anyway)'))
        reenter = 'CHA_OUT' in self.sh.reached
        self.sh.mark('REENTER_SERVER' if reenter else 'ENTER_SERVER', self.id)
        mz, src = self._entry_move_zone()
        mz = self._zone_field2(mz)
        self.move_zone, self.via_portal = mz, False
        self.send('PdChaMoveZone', mz, src); self.sh.mark('MOVE_ZONE', self.id)

    def _zone_field2(self, mz):
        """every PdChaMoveZone sent (built or captured bytes): field2 = the destination zone's creation server tick
        (World.zone_tick, same clock as the PrSyncTick high dword), never a captured T1 value."""
        return W.set_move_zone_field2(mz, self.p.world.zone_tick(int(self.p.zone_map(mz))))

    def _entry_move_zone(self):
        """PdChaMoveZone on game-server entry, serialized from state (profile.build_move_zone, 62 B entry form = T1 6/6
        entries): the saved map (char_store 'map', or the test option --start-map) at the last PuChaPosNotify position,
        else a captured arrival into that map, else the world entry rule (uncaptured maps). z of the saved position:
        see char_store (LIKELY 1/2). Map not enterable (no snapshot, --uncaptured-maps off) -> the default entry
        PdChaMoveZone (captured, map 257)."""
        m = getattr(self.args, 'start_map', None) or self.sh.saved_map
        if getattr(self.args, 'start_map', None):
            self.args.start_map = None             # once: later entries use the saved map again
            self.sh.saved_pos = None
            self.log('c%d    --start-map %s (test option) instead of the saved map %s' % (self.id, m, self.sh.saved_map))
        default = self.p.reply('PdChaMoveZone')
        if m is not None and W.is_dungeon(m):
            # left the game inside a dungeon: the instance is gone -> its MapDb rebirthMapId town (localhost choice,
            # T1 relog inside a dungeon not observed)
            ms = self.p.world.map(int(m))
            town = self.p.world.map_by_key(ms.rebirth_key) if ms and ms.rebirth_key else None
            self.log('c%d    saved map 0x%X is a dungeon -> rebirthMapId %s (%s)' % (self.id, int(m), ms and ms.rebirth_key, town))
            m, self.sh.saved_pos = town, None
        if m is None:
            return default, 'fixture(entry map %s, no saved map)' % self.p.zone_map(default)
        if str(m) == self.p.zone_map(default) and not self.sh.saved_pos:
            return default, 'fixture(entry map %s)' % self.p.zone_map(default)
        if not self.p.enterable(int(m)):
            self.log('c%d    saved map %s: no snapshot (--uncaptured-maps off) - entering the default map instead' % (self.id, m))
            return default, 'fixture(entry map %s; saved map %s not enterable)' % (self.p.zone_map(default), m)
        arr = self.sh.saved_pos or next((pos for (f, t), pos in self.p.arrivals.items() if t == int(m)), None)
        mz, how = self.p.build_move_zone(int(m), entry=True, pos=arr)
        if mz is None:
            self.log('c%d    saved map %s: %s - entering the default map instead' % (self.id, m, how))
            return default, 'fixture(entry map %s; saved map %s not enterable)' % (self.p.zone_map(default), m)
        x, y, z = struct.unpack_from('<3f', mz, 36)
        what = 'last position' if self.sh.saved_pos else ('captured arrival' if arr else how)
        return mz, 'built(saved map %s at %s %.2f,%.2f,%.2f)' % (m, what, x, y, z)

    def on_PuChaMoveZoneAck(self, body):
        self._regions_clear('map change')
        if getattr(self, 'planet_pending', False) and body[4:8] == wire.u32(3):
            return self._planet_ack()              # my planet zone (zoneKey type 3)
        self.in_planet = False
        mz = self.move_zone or self.p.reply('PdChaMoveZone')
        same = body[4:20] == self.p.zone_key(mz)
        m = self.p.zone_map(mz)
        self.log('c%d    PuChaMoveZoneAck zoneKey %s (map %s)' % (self.id, 'MATCH' if same else 'DIFFERENT ' + body[4:20].hex(), m))
        if self.via_portal:
            self.sh.mark('PORTAL_ZONE_ACK', self.id)
        elif 'CHA_OUT' in self.sh.reached:
            self.sh.mark('REENTER_ZONE_ACK', self.id)
        else:
            self.sh.mark('ZONE_ACK', self.id)
        batch = self.p.entry_batch_src(m)
        for cls, b, src in batch:
            self.send(cls, b, 'entry-batch map %s: %s' % (m, src))
        if not self.p.has_zone(m) and self.p.entry_batch_mode == 'zone':
            self.log('c%d    map %s has no captured snapshot: sent %d generated appears (%s); monsters in the world state: %d '
                     '(%s); NOT sent: PdChangeLevel x2 (captured player packets)' % (self.id, m, len(batch), ', '.join(sorted(self.p.appear_gen)) or 'none',
                        len(self.p.world.map(int(m)).monsters) if self.p.world.map(int(m)) else 0,
                        self.p.world.map(int(m)).monster_slots_src if self.p.world.map(int(m)) else '-'))
        self.zone_gen += 1
        self.sh.game_conn = self               # GameConsole admin channel target (admin_server.py)
        self.monsters = self.p.zone_monsters(m) if self.p.entry_batch_mode == 'zone' else {}
        self.reactors = self.p.zone_reactors(m) if self.p.entry_batch_mode == 'zone' else {}
        wm = self.p.world.map(int(m)) if str(m).isdigit() else None
        self.breakables = {i: dict(world=st, alive=True) for i, st in W.map_breakables(wm).items()} if wm and not self.p.has_zone(m) else {}
        self.sh.ground.clear()                # the client drops the previous map's ground items
        self.cur_map = m
        self.player_track = None              # a new map: the next position is not a walk from the old one
        self.sh.collision.world(m)            # load the map's collision world now (cached) - not inside an AI thread
        if str(m).isdigit():                  # reactor gates / bars: walls of their current state model
            self.sh.collision.reset_entities(int(m))
            nw = sum(self.reactor_walls(i, r) for i, r in self.reactors.items())
            if nw:
                self.log('c%d    COLLISION map %s: %d reactor walls (state models)' % (self.id, m, nw))
            self.reactor_autostart()           # geysers / eruptions / traps cycle by themselves (reactor_engine)
        if self.sh.saved_map != int(m) or self.via_portal:
            self.sh.saved_pos = None
        self.sh.saved_map = int(m)
        if getattr(self, 'revive_pos', None) is not None:
            # revive arrival = the relog position until the client's first PuChaPosNotify here
            self.sh.saved_pos, self.revive_pos = self.revive_pos, None
            self.sh.mark('REVIVE_ZONE_ACK', self.id)
        elif self.sh.death is not None:
            # entered while dead (left the game with the revive window open). T1 behaviour UNKNOWN (not observed):
            # localhost keeps the character dead and opens the revive window again (penalty is not applied twice).
            self.log('c%d    [DEATH] entered map %s while dead (died %s) - T1 relog-while-dead UNKNOWN: revive window '
                     're-opened (localhost choice)' % (self.id, m, self.sh.death))
            self.send('PdOpenRebirthDlg', M.pd_open_rebirth_dlg(0), 'gen(revive window again after relog, localhost choice)')
        self._dungeon_zone_ack(m)
        self._resync_ride_buffs('zone ack map %s' % m)
        if getattr(self.sh, 'fp', 0) and getattr(self.args, 'fp', 'on') == 'on':
            self.send('PdStatArchive', M.pd_stat_archive_hp_mp(self.p.player_id, fp=self.sh.fp),
                      'gen(bubbles again after zone ack: FP %d)' % self.sh.fp)
        if not getattr(self, 'regen_started', False):
            self.regen_started = True
            threading.Thread(target=self._regen_loop, daemon=True).start()
            threading.Thread(target=self._sight_loop, daemon=True).start()
        if self.sh.dur_sync:
            self._dur_sync()
        if not getattr(self, 'rebirth_uses_sent', False):
            self.rebirth_uses_sent = True
            self._send_rebirth_uses('login')
        if self.sh.vehicle_sync:
            # T2: PdVehicleAcquired for the owned vehicle after every login (5/5 sessions), the vehicle window needs it
            self.sh.vehicle_sync = False
            for v in sorted(self.sh.vehicles):
                self.send('PdVehicleAcquired', M.pd_vehicle_acquired(v), 'gen(owned vehicle %d, T2 login form)' % v)
        if getattr(self.args, 'monster_move', False) and self.monsters:
            self._ai_start(self.zone_gen)

    # ---- monster AI (analysis: WORK.md 2026-10-01 "몬스터 AI"; extract_t1_wander.py) -----------------------------
    # The server owns every monster's position: pos + current segment (x0,y0 -> x1,y1 from t0 at speed). Its position
    # at any moment is the interpolation along the segment - the same thing the client draws - so drops, the next
    # segment's start and Approach starts always equal where the client shows the monster (no snapping).
    # idle  : wait (measured wait list) -> PdIntelIdlePathMove to home + measured offset at walk speed (b21 x 4)
    # chase : on being hit -> PdIntelChangeState(5, player) + PcIntelMoveApproach(pos -> player pos, run = b22 x 4),
    #         re-sent on PuChaPosNotify at most every CHASE_RESEND_S (T1: ~1.8 s)
    # dead  : position frozen at the death position; respawn = snapshot appear bytes (state idle at that position)
    # NOT generated (UNKNOWN): monster attacks (PdSkillCast + player damage), giving up the chase (PcIntelMoveStop
    # + state 2 was only seen when the player left), group aggro, 'path' idle type (MoPath) - wanders like 'random'.
    CHASE_RESEND_S = 1.8            # --chase-model segment (old); homing: CHASE_RESEND_HOMING_S
    CHASE_RESEND_HOMING_S = 1.0     # T1 2,424 consecutive Approaches: gap p25 0.99 / p50 1.01 s (tools/aggro_cases.py)

    def _homing_on(self):
        return getattr(self.args, 'chase_model', 'homing') == 'homing'

    def _chase_resend_s(self):
        return self.CHASE_RESEND_HOMING_S if self._homing_on() else self.CHASE_RESEND_S

    def _homing_block(self, x0, y0, x1, y1):
        """homing step through the server collision world: stop at the end of the first collide-and-slide leg."""
        legs, hit = self.sh.collision.monster_legs(getattr(self, 'cur_map', None), int(round(x0)), int(round(y0)),
                                                   int(round(x1)), int(round(y1)))
        if hit:
            return (legs[0][2], legs[0][3]) if legs else (x0, y0)
        return (x1, y1)

    def _ai_start(self, gen):
        w = self.p.wander or {}
        offs, waits, first = w.get('offsets_from_spawn'), w.get('waits_after_arrival_s'), w.get('first_move_after_appear_s')
        if not offs or not waits:
            self.log('c%d    monster AI: no wander model (fixtures/T1-monster-wander.json) - monsters stand' % self.id); return
        self._walls_crossed(0, 0, 0, 0)          # load the map's wall geometry before the AI threads (only with the AI options)
        movers = [(i, m) for i, m in self.monsters.items() if m.get('walk') and m.get('pos') and m.get('idle_type') != 'stand']
        for i, m in self.monsters.items():
            m.update(state='idle', seg=None)
        self.log('c%d    monster AI: %d/%d monsters wander (walk speed b21 x 4, measured offsets/waits)' % (self.id, len(movers), len(self.monsters)))
        for inst, mon in movers:
            threading.Thread(target=self._ai_wander, args=(inst, mon, gen, offs, waits, first or [0.0]), daemon=True).start()

    @staticmethod
    def _mon_pos(mon, now=None):
        """current position: interpolation along the active segment (packet units); a chasing monster = the homing
        model (_homing_pos)."""
        if mon.get('homing'):
            return Conn._homing_pos(mon, now)
        seg = mon.get('seg')
        if not seg:
            return mon['pos']
        x0, y0, x1, y1, t0, sp = seg
        d = ((x1 - x0) ** 2 + (y1 - y0) ** 2) ** 0.5
        f = 1.0 if d == 0 or sp <= 0 else min(1.0, ((now or time.time()) - t0) * sp / d)
        return (x0 + (x1 - x0) * f, y0 + (y1 - y0) * f)

    def _mon_settle(self, mon):
        """freeze the monster where it is now (end the segment / the homing chase)."""
        x, y = self._mon_pos(mon)
        mon['pos'], mon['seg'], mon['homing'] = (int(round(x)), int(round(y))), None, None
        return mon['pos']

    # chase = the ORIGINAL CLIENT's homing (K 0x6ffb90 = T1 0x5172a0 CzIntel::setMoveTo, 405 instructions identical;
    # T1 Approach handler 0xab8010 -> 0x517860, per-frame update 0x518cc0; analysis/world/aggro/README.md):
    #   - PcIntelMoveApproach goal = the TARGET ENTITY's current client position (+ offset), not the packet x1, y1;
    #     every frame the client moves the monster towards the target's live position at the run speed and stops
    #     when distance x 4 < range (range in PACKET units: 3.0 = 0.75 world)
    #   - a new move whose path is farther than sqrt(64) = 8 packet units (2 world) from where the client shows the
    #     monster restarts it at the path start = the visible TELEPORT; closer -> joins the path (catch-up <= 1.2x)
    # The server therefore keeps the same homing model (target = the player's last PuChaPosNotify) so the next
    # Approach starts where the client shows the monster. Before 2026-10-05: a fixed segment to the player position at
    # send time, re-sent every 1.8 s -> the client homed on the moving player in between and the next start was
    # several units off -> snap (user report 'aggro teleport').
    CHASE_RANGE = 3.0           # PcIntelMoveApproach range (T1 2296 x 3.0, 682 x 5.0 - per-monster rule UNKNOWN)

    @staticmethod
    def _homing_pos(mon, now=None):
        h = mon['homing']
        now = now or time.time()
        tgt = h['target']() if h.get('target') else None
        x, y = h['x'], h['y']
        if tgt is not None and now > h['t']:
            dx, dy = tgt[0] - x, tgt[1] - y
            d = (dx * dx + dy * dy) ** 0.5
            step = min(h['sp'] * (now - h['t']), max(0.0, d - h['rng']))
            if d > 0 and step > 0:
                x, y = x + dx / d * step, y + dy / d * step
                block = h.get('block')
                if block is not None and step > 0.5:
                    x, y = block(h['x'], h['y'], x, y)
            if d - step <= h['rng'] + 0.01 and h.get('arrive_t') is None:
                h['arrive_t'] = now
            elif d - step > h['rng'] + 4.0:          # the player got > 1 world unit away again (jitter tolerated)
                h['arrive_t'] = None
        h['x'], h['y'], h['t'] = x, y, now
        return (x, y)

    def _ai_wander(self, inst, mon, gen, offs, waits, first):
        rng = self.sh.rng
        time.sleep(rng.choice(first))
        while self._alive_here(gen):
            if mon['state'] != 'idle' or (mon.get('hp') is not None and mon['hp'] <= 0):
                time.sleep(0.5); continue
            with self.ai_lock:
                if mon['state'] != 'idle':
                    continue
                x0, y0 = self._mon_settle(mon)
                dx, dy = rng.choice(offs)
                x1, y1 = int(round(mon['home'][0] + dx)), int(round(mon['home'][1] + dy))
                walls = self._walls_crossed(x0, y0, x1, y1)
                if walls and getattr(self.args, 'wander_avoid_walls', False):
                    # EXPERIMENT (default off): another measured offset whose straight path crosses no collision wall
                    for _ in range(12):
                        dx, dy = rng.choice(offs)
                        x1, y1 = int(round(mon['home'][0] + dx)), int(round(mon['home'][1] + dy))
                        walls = self._walls_crossed(x0, y0, x1, y1)
                        if not walls:
                            break
                    else:
                        x1, y1, walls = x0, y0, []
                # collision (default on, --no-monster-collision): the straight move becomes the collide-and-slide path
                # (one PdIntelIdlePathMove per leg); a move blocked at the start is skipped
                legs, hit = self.sh.collision.monster_legs(getattr(self, 'cur_map', None), x0, y0, x1, y1)
                sp = mon['walk']
            if self.ai_log:
                self.log('c%d    AI idle 0x%08X (%d,%d) -> (%d,%d) %.1f units%s%s' % (
                    self.id, inst, x0, y0, x1, y1, ((x1 - x0) ** 2 + (y1 - y0) ** 2) ** 0.5,
                    ' CROSSES collision walls of %s' % sorted(set(w.src.split('/')[-1] for w in walls))[:4] if walls else '',
                    ' -> collision: %d leg(s) %s, hit %s' % (len(legs), ['(%d,%d)' % (l[2], l[3]) for l in legs],
                                                             sorted(set(w.name() for w in hit))[:3]) if hit else ''))
            for ax, ay, bx, by in legs:
                with self.ai_lock:
                    if mon['state'] != 'idle' or not self._alive_here(gen):
                        break
                    mon['seg'] = (ax, ay, bx, by, time.time(), sp)
                try:
                    self.send('PdIntelIdlePathMove', M.pd_intel_idle_path_move(inst, ax, ay, bx, by, sp), 'gen(idle move)', quiet=True)
                except OSError:
                    return
                end = time.time() + ((bx - ax) ** 2 + (by - ay) ** 2) ** 0.5 / sp
                while time.time() < end and self._alive_here(gen) and mon['state'] == 'idle':
                    time.sleep(0.25)
            end = time.time() + rng.choice(waits)
            while time.time() < end and self._alive_here(gen) and mon['state'] == 'idle':
                time.sleep(0.25)

    # combat sequence (T1 CONFIRMED): hit / sight -> PdIntelChangeState(4, player) + PdCombatCondition(player, 1);
    # ~1.0 s later state 5 + PcIntelMoveApproach (run = b22 x 4), re-sent on PuChaPosNotify every ~1.8 s;
    # leash: player farther than LEASH -> state 6 + PcIntelMoveTo(home, walk) (T1 3/3 to the K spawn point);
    # no engaged monster for COMBAT_OFF_S -> PdCombatCondition(player, 0).
    # Thresholds (LIKELY, few samples): AGGRO_RANGE 44 (T1-4 3010009 alerted unhit at 44 / 39), LEASH 80 (chase seen
    # up to 39, leash at 85 / 100 / 107), APPROACH_DELAY 1.0 s (5/5: 0.99-1.0), COMBAT_OFF_S 3.0.
    # NOT generated (UNKNOWN): monster attacks (PdSkillCast + player damage: 7 samples, formula unknown).
    AGGRO_RANGE, LEASH, APPROACH_DELAY, COMBAT_OFF_S = 20.0, 80.0, 1.0, 3.0   # packet units. 20 = 5 world: user A/B choice
    # 2026-10-07 (felt 8 too wide; evidence range 7.5-9 world, analysis/world/aggro/distance-report.md). Before: 44 -> 40 (2026-10-05: T1 unprovoked
    # alerts of b11 monsters 3010031 / 3010041 up to ~40, user: range felt too wide)

    def _ai_alert(self, inst, mon):
        """hit or sight: state 4 now, chase after APPROACH_DELAY."""
        if mon.get('hp') is None or mon['hp'] <= 0 or mon.get('state') in ('alert', 'chase'):
            return
        with self.ai_lock:
            self._mon_settle(mon)
            mon['state'], mon['alert_t'] = 'alert', time.time()
        pid = self.p.player_id
        self.send('PdIntelChangeState', M.pd_intel_change_state(inst, 4, pid), 'gen(monster 0x%08X alert state 4)' % inst)
        self._state_log(inst, mon, 4, 'alert (hit / sight)')
        self._combat(True)
        threading.Timer(self.APPROACH_DELAY, self._ai_chase_start, (inst, mon, self.zone_gen)).start()

    def _ai_chase_start(self, inst, mon, gen):
        if self._alive_here(gen) and mon.get('state') == 'alert' and mon.get('hp', 0) > 0:
            self._ai_aggro(inst, mon, self.player_pos, first=True)

    def _ai_aggro(self, inst, mon, ppos, first=False):
        if not mon.get('run') or ppos is None or mon.get('hp') is None or mon['hp'] <= 0:
            return
        with self.ai_lock:
            x0, y0 = self._mon_settle(mon)
            x1, y1 = int(round(ppos[0])), int(round(ppos[1]))
            # collision: approach target = end of the first collide-and-slide leg (re-sent every CHASE_RESEND_S, so
            # the monster keeps sliding along the wall towards the player); fully blocked -> stays
            hit = None
            if getattr(self.args, 'chase_collision', 'off') == 'on':
                legs, hit = self.sh.collision.monster_legs(getattr(self, 'cur_map', None), x0, y0, x1, y1)
                if hit:
                    x1, y1 = (legs[0][2], legs[0][3]) if legs else (x0, y0)
            mon['state'], mon['chase_t'] = 'chase', time.time()
            if self._homing_on():
                mon['homing'] = dict(x=float(x0), y=float(y0), t=time.time(), sp=mon['run'], rng=self.CHASE_RANGE,
                                     target=lambda: self.player_pos, arrive_t=None,
                                     # server collision while homing: OFF by default (2026-10-07). The original client
                                     # homes straight at the target every frame without monster collision, so a server
                                     # blocked at a prop/wall started the next Approach > 2 world behind the drawn
                                     # monster -> K setMoveTo teleport (user: 'stiff teleports while chasing').
                                     block=self._homing_block if getattr(self.args, 'chase_collision', 'off') == 'on' else None)
            else:
                mon['seg'] = (x0, y0, x1, y1, time.time(), mon['run'])
        pid = self.p.player_id
        if first:
            self.send('PdIntelChangeState', M.pd_intel_change_state(inst, 5, pid), 'gen(monster 0x%08X combat state 5)' % inst)
            self._state_log(inst, mon, 5, 'chase start')
            self._ai_attack_start(inst, mon)
        self.send('PcIntelMoveApproach', M.pc_intel_move_approach(inst, x0, y0, pid, x1, y1, mon['run'], self.CHASE_RANGE),
                  'gen(chase 0x%08X %d,%d -> %d,%d run %.1f)' % (inst, x0, y0, x1, y1, mon['run']), quiet=not first)
        if self.ai_log:
            px, py = int(round(ppos[0])), int(round(ppos[1]))
            walls = self._walls_crossed(x0, y0, px, py)
            self.log('c%d    AI chase 0x%08X server pos (%d,%d) player (%d,%d) dist %.1f (leash %.0f)%s%s' % (
                self.id, inst, x0, y0, px, py, ((px - x0) ** 2 + (py - y0) ** 2) ** 0.5, self.LEASH,
                ' CROSSES walls %s' % sorted(set(w.src.split('/')[-1] for w in walls))[:4] if walls else '',
                ' -> collision: approach (%d,%d), hit %s' % (x1, y1, sorted(set(w.name() for w in hit))[:3]) if hit else ''))

    # ---- monster attacks (analysis/world/features/monster-attack.md) -----------------------------------------------
    # T1 (400 hits on 2303): server-side, no client request. Per hit: PdSkillCast(monster, skill, seq 0xff) + the
    # player's PdStatArchive [HP + damage record] at the same moment (M.pd_stat_archive_hit_taken). Skills + cooldowns =
    # MonsterTable b31 (basic 2000 ms = T1 gaps 1.9-2.0 s; special e.g. 독니 10000 ms). Damage / dodge = the FITTED model
    # world_state.monster_hit (formula UNKNOWN). Range ATTACK_RANGE (packet units, LIKELY: the chase stops at 3.0 world
    # units = PcIntelMoveApproach range). NOT generated: knockback-form records (f103 615, SrDamage 012000), debuffs a
    # skill applies (독니 -> 흘기기 뱀의 독 ticks), ranged / area skills (all skills are treated as melee).
    # T1 (0x7010401B, t 6484.41 approach 10.8 units at run 9.9/s -> arrival ~6485.5, first cast 6485.90): the monster
    # attacks only after it has ARRIVED. The K client plays a monster's skill (and applies the hit record queued on it,
    # 0x8be880 -> 0x8bf820 delay = record hit ms) on its own screen - casts sent while the monster is still running were
    # not applied (2026-10-04 localhost: 2 of 12 hits applied, client HP 223 vs server 0). ATTACK_SETTLE = after arrival.
    ATTACK_RANGE, ATTACK_FIRST_DELAY, ATTACK_SETTLE = 16.0, 0.5, 0.4
    HP_SYNC_S = 0.3

    def _hp_sync(self, why):
        if self.closed or self.sh.death is not None:
            return
        try:
            self.send('PdStatArchive', M.pd_stat_archive_hp_mp(self.p.player_id, hp=self.sh.hp), 'gen(HP sync %d, %s)' % (self.sh.hp, why), quiet=True)
        except OSError:
            pass

    def _ai_attack_start(self, inst, mon):
        if mon.get('attacking') or not getattr(self.args, 'monster_attack', True):
            return
        w = mon.get('world')
        prof = W.monster_attack_profile(mon.get('monster'), mon.get('level'), getattr(w, 'rank', 0) if w else 0)
        if not prof:
            self.log('c%d    AI 0x%08X monster %s L%s: no attack profile (MonsterTable b31 / level) - does not attack'
                     % (self.id, inst, mon.get('monster'), mon.get('level'))); return
        mon['attacking'] = True
        threading.Thread(target=self._ai_attack_loop, args=(inst, mon, prof, self.zone_gen), daemon=True).start()

    def _ai_attack_loop(self, inst, mon, prof, gen):
        rng, pid = self.sh.rng, self.p.player_id
        basic = min(prof['skills'], key=lambda s: s['cooldown_ms'])
        ready = {s['skill']: time.time() + self.ATTACK_FIRST_DELAY for s in prof['skills']}
        next_any = time.time() + self.ATTACK_FIRST_DELAY
        try:
            while self._alive_here(gen) and not self.closed and mon.get('hp', 0) > 0 and mon.get('state') in ('alert', 'chase'):
                if self.sh.death is not None:
                    break                          # T1: the attackers are leashed home 0.5 s after the death
                if self.player_pos is None:
                    time.sleep(0.2); continue
                now = time.time()
                with self.ai_lock:
                    x, y = self._mon_pos(mon)
                    seg = mon.get('seg')
                    hm = mon.get('homing')
                    if hm:
                        # homing: arrived = within range of the player (same rule as the client's per-frame stop)
                        arrive = hm['arrive_t'] if hm.get('arrive_t') is not None else now + 1e9
                    elif seg:
                        x0, y0, x1, y1, t0, sp = seg
                        arrive = t0 + (((x1 - x0) ** 2 + (y1 - y0) ** 2) ** 0.5 / sp if sp > 0 else 0)
                    else:
                        arrive = 0.0
                px, py = self.player_pos
                dist = ((px - x) ** 2 + (py - y) ** 2) ** 0.5
                if now < next_any or now < arrive + self.ATTACK_SETTLE or dist > self.ATTACK_RANGE:
                    time.sleep(0.1); continue
                # special skills (longer cooldown) first when ready, else the basic attack
                sk = next((s for s in sorted(prof['skills'], key=lambda s: -s['cooldown_ms']) if s is not basic and ready[s['skill']] <= now), basic)
                ready[sk['skill']] = now + sk['cooldown_ms'] / 1000.0
                next_any = now + basic['cooldown_ms'] / 1000.0
                outcome = None
                if getattr(self.args, 'damage_model', 'original') == 'original':
                    st = self.sh.combat_stats()
                    kind, dmg, outcome = W.monster_hit_client(mon['level'], prof['attack'] / max(1, prof['melee']),
                                                              sk, self.sh.level, st, rng)
                else:
                    kind, dmg = W.monster_hit(prof['attack'], sk, mon['level'], self.sh.pdef, rng, model='t1fit')
                self.send('PdSkillCast', M.pd_skill_cast(inst, sk['skill64'], 0xff), 'gen(monster 0x%08X skill %d)' % (inst, sk['skill']), quiet=True)
                lvl = sk['skill64'] >> 32
                if kind == M.HIT_DODGE:
                    hp = self.sh.hp
                    self.send('PdStatArchive', M.pd_stat_archive_hit_taken(pid, hp, sk['hit_ms'], 0, kind, inst, sk['skill'], a=W.HIT_DODGE_A, level=lvl),
                              'gen(monster 0x%08X %d dodged, HP %d)' % (inst, sk['skill'], hp))
                    continue
                self._player_damage(dmg, 'monster 0x%08X %d L%s skill %d dmg %d (%s), server dist %.1f' % (
                                        inst, mon['monster'], mon['level'], sk['skill'], dmg,
                                        {1: 'client formula hit', 2: 'client formula CRIT', 3: 'client formula BLOCK'}.get(outcome, 'model'), dist),
                                    archive=lambda hp, d=dmg, s=sk: M.pd_stat_archive_hit_taken(pid, hp, s['hit_ms'], -d, kind, inst, s['skill'], b=d, level=lvl))
                # the K client applies a hit record only when it plays the monster's attack on its own screen (0x8be880);
                # a record it drops leaves its HP above the server's (2026-10-04: client 223 alive vs server 0). An HP-only
                # archive is applied at once -> send the server HP again after the record's hit time (localhost addition,
                # T1 never needed it: its monster positions agreed with the client).
                threading.Timer(sk['hit_ms'] / 1000.0 + self.HP_SYNC_S, self._hp_sync, ('after monster hit',)).start()
        except OSError:
            pass
        finally:
            mon['attacking'] = False

    def _ai_leash(self, inst, mon):
        with self.ai_lock:
            x0, y0 = self._mon_settle(mon)
            hx, hy = int(round(mon['home'][0])), int(round(mon['home'][1]))
            # collision: the return walk follows the collide-and-slide legs (first leg now, the rest chained); fully
            # blocked -> the straight move (never leave a monster in state 6 away from home)
            legs, hit = self.sh.collision.monster_legs(getattr(self, 'cur_map', None), x0, y0, hx, hy)
            if not legs:
                legs = [(x0, y0, hx, hy)]
            mon['state'] = 'return'
            mon['seg'] = legs[0] + (time.time(), mon['walk'])
            back = sum(((l[2] - l[0]) ** 2 + (l[3] - l[1]) ** 2) ** 0.5 for l in legs) / mon['walk']
        px, py = self.player_pos or (0, 0)
        self.log('c%d    AI LEASH 0x%08X (aggro release, NOT respawn): server pos (%d,%d) player (%d,%d) dist %.1f > leash %.0f '
                 '-> return to spawn (%d,%d) %.1f units; PcIntelMoveTo starts at the server pos - the client snaps the '
                 'monster there if it shows it elsewhere' % (self.id, inst, x0, y0, px, py, ((px - x0) ** 2 + (py - y0) ** 2) ** 0.5,
                                                            self.LEASH, hx, hy, back * mon['walk']))
        self.send('PdIntelChangeState', M.pd_intel_change_state(inst, 6), 'gen(monster 0x%08X leash state 6)' % inst)
        self._state_log(inst, mon, 6, 'aggro release -> return to spawn')
        if hit:
            self.log('c%d    AI 0x%08X return path: %d collision leg(s) %s, hit %s' % (
                self.id, inst, len(legs), ['(%d,%d)' % (l[2], l[3]) for l in legs], sorted(set(w.name() for w in hit))[:3]))
        a = legs[0]
        self.send('PcIntelMoveTo', M.pc_intel_move_to(inst, a[0], a[1], a[2], a[3], mon['walk']), 'gen(return home %d,%d)' % (hx, hy))
        threading.Thread(target=self._ai_return_legs, args=(inst, mon, legs, self.zone_gen), daemon=True).start()

    def _ai_return_legs(self, inst, mon, legs, gen):
        """walk the remaining return legs (one PcIntelMoveTo each), then the return is finished (_ai_home)."""
        for n, (ax, ay, bx, by) in enumerate(legs):
            if n:
                with self.ai_lock:
                    if mon.get('state') != 'return' or not self._alive_here(gen):
                        return
                    mon['seg'] = (ax, ay, bx, by, time.time(), mon['walk'])
                try:
                    self.send('PcIntelMoveTo', M.pc_intel_move_to(inst, ax, ay, bx, by, mon['walk']), 'gen(return leg %d)' % n, quiet=True)
                except OSError:
                    return
            end = time.time() + ((bx - ax) ** 2 + (by - ay) ** 2) ** 0.5 / mon['walk']
            while time.time() < end:
                if mon.get('state') != 'return' or not self._alive_here(gen):
                    return
                time.sleep(0.1)
        self._ai_home(mon, gen, inst)

    HIT_DIVERGENCE = 24.0      # packet units (6 world units): farther than any melee reach -> the client shows it elsewhere

    def _ai_hit_check(self, inst, mon):
        """the client attacked the monster from player_pos: if the server's position of it is far from there, the server
        and the client disagree on where the monster is (log). EXPERIMENT --ai-resync-on-hit (default off): move the
        server position next to the attacker (UNKNOWN exact client position; avoids a long leash snap)."""
        if self.player_pos is None or not mon.get('pos'):
            return
        with self.ai_lock:
            x, y = self._mon_pos(mon)
        px, py = self.player_pos
        d = ((px - x) ** 2 + (py - y) ** 2) ** 0.5
        if d > self.HIT_DIVERGENCE:
            self.log('c%d    AI DIVERGENCE 0x%08X hit by the player at (%d,%d) but server pos (%d,%d) dist %.1f%s' % (
                self.id, inst, px, py, x, y, d, ' -> resync next to the attacker' if getattr(self.args, 'ai_resync_on_hit', False) else ''))
            if getattr(self.args, 'ai_resync_on_hit', False):
                with self.ai_lock:
                    f = 8.0 / d
                    mon['pos'], mon['seg'] = (int(round(px + (x - px) * f)), int(round(py + (y - py) * f))), None

    def _walls_crossed(self, x0, y0, x1, y1):
        """collision walls (tools/collision/world.py Wall) crossed by a straight move in packet units (no radius) -
        diagnostics for --ai-log and the --wander-avoid-walls experiment; [] otherwise or without geometry."""
        if not (self.ai_log or getattr(self.args, 'wander_avoid_walls', False)):
            return []
        cw = self.sh.collision.world(getattr(self, 'cur_map', None))
        return cw.crossing(x0 / 4.0, y0 / 4.0, x1 / 4.0, y1 / 4.0) if cw else []

    # state values (captures): 2 idle (T2 4/4 after a return move, T1 1/1 after MoveStop), 4 alert, 5 combat (T1 chase),
    # 6 leash/return (T1 3/3, no packet seen after it while the player stayed), 7 chase (T2 only), 8 death.
    STATE_NAMES = {2: 'idle', 4: 'alert', 5: 'combat', 6: 'return', 7: 'chase(T2)', 8: 'dead'}

    def _state_log(self, inst, mon, state, why):
        """one line per PdIntelChangeState: what the client was told and where the server thinks things are.
        The client never reports monster positions (only the attacker position in Dd), so 'client pos' = UNKNOWN."""
        try:
            x, y = self._mon_pos(mon)
        except Exception:
            x, y = (mon.get('pos') or (0, 0))
        px, py = self.player_pos or (0, 0)
        hx, hy = mon.get('home') or (0, 0)
        self.log('c%d    AI STATE 0x%08X -> %d %s (%s): server pos (%d,%d) player (%d,%d) dist %.1f home dist %.1f '
                 'leash %.0f hp %s/%s targetable %s' % (
                     self.id, inst, state, self.STATE_NAMES.get(state, '?'), why, x, y, px, py,
                     ((px - x) ** 2 + (py - y) ** 2) ** 0.5, ((hx - x) ** 2 + (hy - y) ** 2) ** 0.5, self.LEASH,
                     mon.get('hp'), mon.get('max_hp'), 'UNKNOWN (client)' if state == 6 else ('no' if state == 8 else 'yes')))

    def _ai_home(self, mon, gen, inst=None):
        if self._alive_here(gen) and mon.get('state') == 'return':
            with self.ai_lock:
                self._mon_settle(mon); mon['state'] = 'idle'
            if inst is not None and getattr(self.args, 'idle_state_on_return', False):
                # EXPERIMENT (default off): state 2 like the T2 server after a finished return move (4/4)
                self.send('PdIntelChangeState', M.pd_intel_change_state(inst, 2), 'gen(monster 0x%08X back home, idle state 2)' % inst)
                self._state_log(inst, mon, 2, 'return finished')
            elif inst is not None:
                self.log('c%d    AI 0x%08X return finished at spawn: no state packet sent (client keeps state 6; '
                         '--idle-state-on-return sends state 2)' % (self.id, inst))

    def _combat(self, on):
        if on and not self.combat_on:
            self.combat_on = True
            self.send('PdCombatCondition', M.pd_combat_condition(self.p.player_id, True), 'gen(combat on)')
            threading.Thread(target=self._combat_watch, args=(self.zone_gen,), daemon=True).start()

    def _combat_watch(self, gen):
        quiet_since = None
        while self._alive_here(gen) and self.combat_on:
            busy = any(m.get('state') in ('alert', 'chase') for m in self.monsters.values())
            if busy:
                quiet_since = None
            elif quiet_since is None:
                quiet_since = time.time()
            elif time.time() - quiet_since >= self.COMBAT_OFF_S:
                self.combat_on = False
                try:
                    self.send('PdCombatCondition', M.pd_combat_condition(self.p.player_id, False), 'gen(combat off)')
                except OSError:
                    pass
                return
            time.sleep(0.5)
        self.combat_on = False

    # projectile / area skill (hammer throw): visual only - PdAreaEventCreate + PdAreaEventMove at the target point,
    # removed after AREA_EVENT_LIFE_S. NOT generated (UNKNOWN): server hit detection + damage (T1 hit the monster with
    # a server-made archive, -17), the cooldown archive (0204: 937 / 1297 ms), PdSkillCast, MP cost. The per-cast byte n
    # = the player's facing direction = last PuChaPosNotify byte +10 (CONFIRMED 2/2: 7 and 3).
    AREA_EVENT_LIFE_S, AREA_EVENT_N = 1.66, 3

    def on_PuCharUseSkill_AreaEvent(self, body):
        if len(body) < 24:
            return
        self._auto_dismount('area skill')
        skill64 = struct.unpack_from('<Q', body, 4)[0]
        x, y = struct.unpack_from('<HH', body, 20)
        with self.sh.lock:
            self.sh.next_area = getattr(self.sh, 'next_area', 0x7fff0000) + 1
            inst = self.sh.next_area
        pid = self.p.player_id
        n = self.player_dir if self.player_dir is not None else self.AREA_EVENT_N
        # T1 2/2 (2160003): cooldown archive [mask byte 10 0x02, 11 0x04][player][1][skill][remaining ms] + PdSkillCast
        # (seq = the throw direction, = the Move n) BEFORE the area event. Not sent before 2026-10-07 -> the K client kept
        # waiting for the cast and refused every following skill (user: 'after hammer throw the next skill is dead').
        cd = W.skill_cooldown_ms(skill64 & 0xffffffff)
        self.send('PdStatArchive', wire.msg('PdStatArchive', bytes.fromhex('000000000000000000000204000000'), wire.u8(0),
                                            wire.u32(pid), wire.u32(1), wire.u32(skill64 & 0xffffffff), wire.u32(cd)),
                  'gen(skill %d cooldown %d ms, T1 form)' % (skill64 & 0xffffffff, cd))
        self.send('PdSkillCast', M.pd_skill_cast(pid, skill64, n & 0xff), 'gen(area skill cast %d seq %d)' % (skill64 & 0xffffffff, n))
        self.send('PdAreaEventCreate', M.pd_area_event_create(inst, pid, skill64, x, y), 'gen(area skill %d at %d,%d)' % (skill64 & 0xffffffff, x, y))
        self.send('PdAreaEventMove', M.pd_area_event_move(inst, n, x, y), 'gen(area move, direction %d)' % n)
        self.area_events.add(inst)
        threading.Timer(self.AREA_EVENT_LIFE_S, self._area_remove, (inst, 'life %.2f s' % self.AREA_EVENT_LIFE_S)).start()
        self._skill_mp(body, 'area')
        if self.sh.death is None:
            self._area_hits(skill64 & 0xffffffff, max(1, skill64 >> 32), x, y)

    # ---- server-judged area skill hits (analysis/world/features/area-skills.md) ------------------------------------
    # T1 2/2 hammer throws: the hit record came +32 ms after PdAreaEventCreate (one target, killed). Localhost rules
    # (SUSPECTED, from SkillTable SrAreaEvent): projectile (range > 0) = targets within `radius` of the line player ->
    # target point, once; around-the-caster (range 0, spin) = `ticks` hits every `interval_ms` around the player's
    # current position. At most skill_max_targets per pass, nearest first. Damage = world_state.player_skill_base x
    # calibration (the client's own Dd hits) x defence_factor x (1 +- 0.15).
    AREA_VAR = 0.15
    DD_CALIB_DEFAULT = 0.35         # used until the first client Dd hit (L48 hammer swing 2160002 L15: 292..433 obs)

    def _dd_calib_add(self, body, mon, dmg):
        """record observed / model for a client-computed Dd hit (calibration of server area damage)."""
        try:
            sk = struct.unpack_from('<Q', body, 4)[0]
            base = W.player_skill_base(sk & 0xffffffff, max(1, sk >> 32), self.sh.level, self.sh.cstats.get('pmd'))
            if not base or dmg <= 0:
                return
            if mon is not None:
                d, a = W.monster_defense(mon.get('level') or 1)
                base *= W.defence_factor(self.sh.level, mon.get('level') or 1, d, a)
            cal = self.__dict__.setdefault('dd_calib', [])
            cal.append(dmg / base)
            del cal[:-40]
        except (struct.error, TypeError, ValueError):
            pass

    def _dd_calib(self):
        cal = sorted(getattr(self, 'dd_calib', []))
        return cal[len(cal) // 2] if cal else self.DD_CALIB_DEFAULT

    def _area_hits(self, sid, lvl, tx, ty):
        ap = W.skill_area(sid)
        if not ap:
            self.log('c%d    area skill %d: no SrAreaEvent - no hit judged' % (self.id, sid)); return
        gen = self.zone_gen
        sx, sy = self.player_pos or (tx, ty)
        if ap['range']:
            self._area_pass(sid, lvl, ap, (sx, sy), (tx, ty), set(), gen, 1)
            return
        hit = set()
        for k in range(ap['ticks']):
            threading.Timer(k * ap['interval_ms'] / 1000.0, self._area_pass,
                            (sid, lvl, ap, None, None, hit, gen, k + 1)).start()

    @staticmethod
    def _seg_dist(px, py, ax, ay, bx, by):
        dx, dy = bx - ax, by - ay
        l2 = dx * dx + dy * dy
        f = 0.0 if l2 == 0 else max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / l2))
        return ((px - ax - f * dx) ** 2 + (py - ay - f * dy) ** 2) ** 0.5

    def _area_pass(self, sid, lvl, ap, a, b, once, gen, tick):
        try:
            if self.closed or gen != self.zone_gen or self.sh.death is not None:
                return
            if a is None:                                   # around the caster: the player's position now
                a = b = self.player_pos
                if a is None:
                    return
            rad = ap['radius'] * 4                          # packet units
            cand = []
            for tgt, mon in list(self.monsters.items()):
                if mon.get('hp') and mon['hp'] > 0 and mon.get('pos') and tgt not in once:
                    mx, my = self._mon_pos(mon)
                    dd = self._seg_dist(mx, my, a[0], a[1], b[0], b[1])
                    if dd <= rad:
                        cand.append((dd, tgt, mon))
            for binst, br in list(getattr(self, 'breakables', {}).items()):
                if br.get('alive') and binst not in once:
                    p = br['world'].pos
                    dd = self._seg_dist(p[0] * 4, p[1] * 4, a[0], a[1], b[0], b[1])
                    if dd <= rad:
                        cand.append((dd, binst, None))
            cand.sort(key=lambda c: c[0])
            cand = cand[:W.skill_max_targets(sid)]
            if not cand:
                self.log('c%d    area skill %d tick %d: no target within %.1f world' % (self.id, sid, tick, ap['radius']))
            elif tick == 1:
                self._fp_gain(sid, lvl, 'area skill')
            pid, k = self.p.player_id, self._dd_calib()
            base = W.player_skill_base(sid, lvl, self.sh.level, self.sh.cstats.get('pmd')) or 1.0
            for dd, tgt, mon in cand:
                if ap['range']:
                    once.add(tgt)
                var = random.uniform(1 - self.AREA_VAR, 1 + self.AREA_VAR)
                if mon is None:                             # breakable: sandbag shows the number, barrels break
                    row = W.breakable_row(self.breakables[tgt]['world'].breakable_id) or {}
                    dmg = max(1, int(base * k * var))
                    if row.get('b2') == 'hardBreakable':
                        if row.get('b3'):
                            self.send('PdStatArchive', M.pd_stat_archive_area_hit(tgt, self.SANDBAG_HP, dmg, pid, sid, lvl),
                                      'gen(area skill %d sandbag 0x%08X -%d)' % (sid, tgt, dmg))
                    else:
                        self._break(tgt)
                    continue
                ml = mon.get('level') or 1
                d, ab = W.monster_defense(ml)
                dmg = max(1, int(base * k * W.defence_factor(self.sh.level, ml, d, ab) * var))
                with self.ai_lock:
                    if mon['hp'] <= 0:
                        continue
                    mon['hp'] = max(0, mon['hp'] - dmg)
                self.send('PdStatArchive', M.pd_stat_archive_area_hit(tgt, mon['hp'], dmg, pid, sid, lvl),
                          'gen(area skill %d tick %d hit 0x%08X %s -%d -> HP %d/%d, calib %.3f)' % (
                              sid, tick, tgt, mon['monster'], dmg, mon['hp'], mon['max_hp'], k))
                self._monster_hit_after(tgt, mon)
        except OSError:
            pass

    # 미끄러지기 2160010 (SrTeleport): never captured (T1/T2/T3 0). K request (2026-10-07 log, 34 B after the hash):
    #   [u64 level<<32 | skill][u32 counter][i32 -1][u8 6][u16 x][u16 y (packet, start)][u8 1][f32 x][f32 y][f32 z (world, end)]
    # No answer before 2026-10-07 -> the client kept waiting and refused every following skill (user report, same
    # symptom as the hammer throw before its PdSkillCast). Answer = the T1 pattern of the other non-Dd skills (Buff /
    # Warp / AreaEvent: cooldown archive + PdSkillCast echoing the request byte) - LIKELY; the end position is kept
    # as the player's position.
    def on_PuCharUseSkill_Teleport(self, body):
        if len(body) < 21 or self.sh.death is not None:
            return
        self._auto_dismount('teleport skill')
        skill64 = struct.unpack_from('<Q', body, 4)[0]
        sk, lvl = skill64 & 0xffffffff, max(1, skill64 >> 32)
        pid = self.p.player_id
        cd = W.skill_level_cooldown_ms(sk, lvl)
        if cd:
            self._cooldown_archive(sk, cd)
        self.send('PdSkillCast', M.pd_skill_cast(pid, skill64, body[20]), 'gen(teleport skill %d L%d seq %d)' % (sk, lvl, body[20]))
        if len(body) >= 38:
            x, y, z = struct.unpack_from('<3f', body, 26)
            self.player_pos = (int(round(x * 4)), int(round(y * 4)))
            if str(self.cur_map).isdigit():
                self.sh.saved_pos = (x, y, z)
            self.log('c%d    teleport skill %d: end (%.2f, %.2f, %.2f)' % (self.id, sk, x, y, z))
        self._skill_mp(body, 'teleport')

    def _cooldown_archive(self, sk, ms):
        """T1 cooldown archive [mask byte 10 0x02, 11 0x04][player][1][skill][remaining ms] (2160003 937 / 1297)."""
        self.send('PdStatArchive', wire.msg('PdStatArchive', bytes.fromhex('000000000000000000000204000000'), wire.u8(0),
                                            wire.u32(self.p.player_id), wire.u32(1), wire.u32(sk), wire.u32(ms)),
                  'gen(skill %d cooldown %d ms, T1 form)' % (sk, ms))

    def _area_remove(self, inst, why):
        """PcZoRemove of an area-skill instance, also after a map change: the zone-bound _remove skipped it when the
        player took a portal during the ~1.66 s life, and the client kept that hammer on screen for good (2026-10-02
        K client test). Sent once per instance."""
        with self.sh.lock:
            if inst not in self.area_events:
                return
            self.area_events.discard(inst)
        if not self.closed:
            try:
                self.send('PcZoRemove', M.pc_zo_remove(inst), 'gen(area skill remove 0x%08X, %s)' % (inst, why))
            except OSError:
                pass

    def _homing_tick(self):
        """advance every homing chase to now towards the player position valid until now (call BEFORE taking a new
        player position: the client homed on the old one during that interval)."""
        for mon in list(getattr(self, 'monsters', {}).values()):
            if mon.get('homing'):
                self._mon_pos(mon)

    def on_PuChaPosNotify(self, body):
        if len(body) < 21:
            return
        self._homing_tick()
        np_ = M.pu_cha_pos(body)
        if np_ != self.player_pos:
            self.player_moved_t = time.time()
        self.player_pos = np_
        self.player_dir = body[10]
        # posture: the client's avatar animation states (T1 0x4fcbd0 / RiAvatar: 1 move, 2 swim, 3 swimMove, 4-5 sit,
        # 34-35 jumpUp, 36 jumpDown, else stop / idle) - WHICH PuChaPosNotify byte carries it is UNKNOWN (T1 has no
        # sitting sample: +15 values 4 / 5 also occur while moving). Logged on change to identify 'sit' on the K client.
        post = (body[15], body[16]) if len(body) >= 17 else None
        if post != getattr(self, 'posture', None):
            self.log('c%d    POSTURE bytes +15 %s +16 %s (was %s)' % (self.id, post[0] if post else None,
                                                                    post[1] if post else None, getattr(self, 'posture', None)))
            self.posture = post
        if len(body) >= 23 and str(getattr(self, 'cur_map', None)).isdigit():
            # (my planet: cur_map 'planet' - its coordinates are not a field position: no relog position / collision;
            # before 2026-10-07 coll_diag raised on int('planet') for every PuChaPosNotify inside the planet)
            # relog position = the last PuChaPosNotify x, y (+17 / +19, world x 100): T1-1 899 258 (56.73, 61.33) ->
            # relog PdChaMoveZone 258 (56.73, 61.33); T2 (74.75, 116.67) -> next session (74.75, 116.67)  [CONFIRMED 2/2]
            # z = (u16 +21 - 0x8000) / 100: T2 -0.70 vs entry -0.69, T1 +0.18 vs entry -0.81  [LIKELY 1/2]
            x, y, z = struct.unpack_from('<HHH', body, 17)
            self.sh.saved_pos = (x / 100.0, y / 100.0, (z - 0x8000) / 100.0)
            if self.sh.coll_diag is not None:          # log only (collision_diag.py), never corrects the position
                self.sh.coll_diag.on_pos(self.id, self.cur_map, *self.sh.saved_pos)
            # collision check of the client's own move (--player-collision log, default): the original client blocks
            # it itself; a move through a wall means the client did not collide. Log only - no correction packet known.
            passed, r = self.sh.collision.player_step(self.cur_map, self.player_track, self.sh.saved_pos)
            if passed:
                p0, p1 = self.player_track, self.sh.saved_pos
                self.log('c%d    COLLISION PLAYER passed through %s: client (%.2f,%.2f)->(%.2f,%.2f) z %.2f, server '
                         'collide-and-slide stops at (%.2f,%.2f)' % (self.id, sorted(set(w.name() for w in r.hits))[:3],
                                                                     p0[0], p0[1], p1[0], p1[1], p0[2], r.x, r.y))
            self.player_track = self.sh.saved_pos
        if not getattr(self.args, 'monster_move', False):
            return
        now, (px, py) = time.time(), self.player_pos
        for inst, mon in list(self.monsters.items()):
            st = mon.get('state')
            if st == 'chase':
                x, y = self._mon_pos(mon)
                if ((x - px) ** 2 + (y - py) ** 2) ** 0.5 > self.LEASH:
                    self._ai_leash(inst, mon)
                elif now - mon.get('chase_t', 0) >= self._chase_resend_s():
                    self._ai_aggro(inst, mon, self.player_pos)
        self._sight_scan('position report')

    # periodic sight check: the unprovoked aggro test above runs only on PuChaPosNotify, and a client that stands still
    # sends none -> a wandering aggressive monster could walk next to an idle player without reacting (K 2026-10-05,
    # 261: 3010009 at 22 packet units, no alert until the player moved). The server checks every SIGHT_CHECK_S as well.
    # Interval UNKNOWN (T1: 21 unprovoked alerts came 2-6 s after the player was within 12.5 world units - a periodic
    # check is LIKELY, its period is not measured); range / level / height rules unchanged (analysis/world/aggro).
    SIGHT_CHECK_S = 1.0
    SIGHT_MAX = 2                 # sight-aggroed monsters chasing at once (localhost cap, --aggro-max)
    # unprovoked aggro needs player L - monster L < gap (localhost rule, --aggro-level-gap, 0 = off): T1 saw monsters
    # react up to 9 levels below the player (aggro/README), none farther apart was observed.
    AGGRO_LEVEL_GAP = 10
    AGGRO_LOW_RANGE = 1.0 * 4          # packet units: detection radius for those monsters (1 world)

    _mon_names = None

    def _sight_scan(self, how):
        """unprovoked detection (localhost rule set, 2026-10-07, user: 'everything around turns at once'): of the idle
        aggressive monsters within the detection radius only the NEAREST turns per check, and not while SIGHT_MAX
        sight-aggroed monsters already chase. Hit aggro is not limited. Original rules UNKNOWN (no data): the free
        servers turned 7-9 world away (analysis/world/aggro/distance-report.md); radius / cap are A/B options."""
        if self.player_pos is None or self.sh.death is not None:
            return
        px, py = self.player_pos
        busy = sum(1 for m in self.monsters.values() if m.get('sight_aggro') and m.get('state') in ('alert', 'chase')
                   and m.get('hp', 0) > 0)
        if busy >= self.SIGHT_MAX:
            return
        best = None
        gap = self.AGGRO_LEVEL_GAP
        for inst, mon in list(self.monsters.items()):
            # much weaker monsters notice the player only when almost touching (user: '비비는 수준', 2026-10-07; localhost,
            # --aggro-level-gap / --aggro-low-range)
            rng = self.AGGRO_LOW_RANGE if gap and self.sh.level - (mon.get('level') or 0) >= gap else self.AGGRO_RANGE
            if mon.get('state') == 'idle' and mon.get('aggressive') and mon.get('hp', 0) and mon['hp'] > 0:
                x, y = self._mon_pos(mon)
                d = ((x - px) ** 2 + (y - py) ** 2) ** 0.5
                if d <= rng and (best is None or d < best[0]) and not self._gate_between(x, y, px, py):
                    best = (d, inst, mon, x, y)
        if best:
            d, inst, mon, x, y = best
            self._aggro_detect_log(inst, mon, x, y, px, py, '%s, %d already chasing' % (how, busy))
            mon['sight_aggro'] = True
            self._ai_alert(inst, mon)
            self._pack_alert(inst, mon, 'pack member noticed the player')

    # pack aggro: the monsters one map file point spawned together (spawnNumber1..4Pb) are one pack - when one is hit
    # or notices the player, the idle others of the pack within PACK_RANGE turn too. Evidence: T3 2/2 (one non-aggressive
    # Toto hit -> 2 nearby turned at once), T1 'group?' 5 cases (another monster hit within 6). Pack = same spawn point
    # (localhost rule; the original grouping UNKNOWN). Captured-snapshot monsters (no point) fall back to the same monster
    # id within PACK_RANGE. --pack-aggro off disables it.
    PACK_RANGE = 6.0 * 4                     # packet units (T1 'group?' threshold 6 world)

    def _pack_alert(self, inst, mon, why):
        if getattr(self.args, 'pack_aggro', 'on') != 'on' or not getattr(self.args, 'monster_move', False):
            return
        w = mon.get('world')
        pt = id(w.point) if w is not None and getattr(w, 'point', None) is not None else None
        x0, y0 = self._mon_pos(mon)
        for i2, m2 in list(self.monsters.items()):
            if i2 == inst or m2.get('state') != 'idle' or not m2.get('hp') or m2['hp'] <= 0:
                continue
            w2 = m2.get('world')
            same = (pt is not None and w2 is not None and id(getattr(w2, 'point', None)) == pt) or \
                   (pt is None and m2.get('monster') == mon.get('monster'))
            if not same:
                continue
            x, y = self._mon_pos(m2)
            if ((x - x0) ** 2 + (y - y0) ** 2) ** 0.5 <= self.PACK_RANGE:
                self.log('c%d    AGGRO PACK 0x%08X joins 0x%08X (%s)' % (self.id, i2, inst, why))
                self._ai_alert(i2, m2)

    def _aggro_detect_log(self, inst, mon, x, y, px, py, how):
        """one line per unprovoked detection, WORLD units (packet / 4): the A/B measurement of the detection distance
        (analysis/world/aggro/distance-report.md). z: player = PuChaPosNotify, monster = UNKNOWN (server has x, y only)."""
        nm = ServerConn_names().get(mon.get('monster'), '?')
        pz = self.sh.saved_pos[2] if self.sh.saved_pos else float('nan')
        still = time.time() - self.player_moved_t
        self.log('c%d    AGGRO DETECT monster 0x%08X %s %s L%s | player L%s (%.2f, %.2f, z %.2f) %s | monster (%.2f, %.2f) | '
                 'distance %.2f world (detection radius %.2f, leash %.2f) | via %s' % (
                     self.id, inst, mon.get('monster'), nm, mon.get('level'), self.sh.level, px / 4.0, py / 4.0, pz,
                     'stationary %.1f s' % still if still >= 1.0 else 'moving', x / 4.0, y / 4.0,
                     ((x - px) ** 2 + (y - py) ** 2) ** 0.5 / 4.0, self.AGGRO_RANGE / 4.0, self.LEASH / 4.0, how))

    def _gate_between(self, x, y, px, py):
        """unprovoked aggro is not started through a closed reactor gate / bar (its '$' walls, packet units). Localhost
        rule (2026-10-06, user: Tira jail monsters must not notice the player before the bars open); ordinary walls and
        terrain still do not block sight (original sight rule UNKNOWN, analysis/world/aggro)."""
        try:
            return self.sh.collision.sight_blocked(getattr(self, 'cur_map', None), x, y, px, py)
        except Exception:
            return False

    def _sight_loop(self):
        while not self.closed:
            time.sleep(self.SIGHT_CHECK_S)
            if not getattr(self.args, 'monster_move', False) or self.player_pos is None or self.sh.death is not None:
                continue
            try:
                self._sight_scan('periodic check %.1f s' % self.SIGHT_CHECK_S)
            except OSError:
                return
            except Exception as e:              # never let the checker die silently
                self.log('c%d    sight check error %s: %s' % (self.id, type(e).__name__, e))

    def on_PuEnterPortal(self, body):
        # T1: [u32 portal instance] -> PdChaMoveZone of the destination map.
        # appear_gen portal (default): destination = world state (map file MoPortal targetMapId, 13/13 captured moves),
        #   PdChaMoveZone serialized (captured arrival position if any, else the back-portal rule; field2 = captured value
        #   of that destination) -> equal to the captured answers for the captured portals.
        # otherwise: captured PdChaMoveZone bytes, then the snapshot portal table / map-portal-links.
        inst = struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else None
        if self._dungeon_portal(inst):
            return
        mz, src = None, None
        srcm = getattr(self, 'cur_map', None) or self.p.portal_src(inst)
        wp = self.p.world.portal(inst) if 'portal' in self.p.appear_gen else None
        hub_pos, hub_how = None, ''
        if wp is not None:
            dest = wp.target_map
            # hub portals (no capture; LIKELY from the attribute names + layout): every town's invisible 'hubSave' portal
            # leads to the Rhodon hub n8:1, whose single invisible 'hubLoad' portal has targetMapId n3:1. hubSave stores
            # the town left, hubLoad returns there (default targetMapId). Arrival = near() the other side's hub portal
            # (there is no back-portal between a town and the hub). Real server behaviour UNKNOWN.
            if wp.portal_type == 'hubSave':
                self.sh.hub_origin = int(srcm)
                hp = self.p.world.map(dest).hub_portal('hubLoad') if dest is not None and self.p.world.map(dest) else None
                if hp is not None:
                    hub_pos, hub_how = self.p.world.map(dest).near(hp.pos), 'hub rule(near hubLoad portal, LIKELY)'
            elif wp.portal_type == 'hubLoad':
                if self.sh.hub_origin:
                    dest = int(self.sh.hub_origin)
                om = self.p.world.map(dest) if dest is not None else None
                hp = om.hub_portal('hubSave') if om else None
                if hp is not None:
                    hub_pos, hub_how = om.near(hp.pos), 'hub rule(back to %s near its hubSave portal, LIKELY)' % (
                        'saved origin' if self.sh.hub_origin else 'default targetMapId')
            if dest is None:
                self.log('c%d    PuEnterPortal 0x%08X: target %s is not a field map (instance dungeon / other: UNKNOWN) - not answered'
                         % (self.id, inst, wp.target_raw)); return
            if not self.p.enterable(dest):
                self.log('c%d    PuEnterPortal 0x%08X -> map %s: no snapshot for that map (--uncaptured-maps off) - not answered' % (self.id, inst, dest)); return
            if hub_pos is not None and (int(srcm), int(dest)) not in self.p.arrivals:
                mz, how = self.p.build_move_zone(dest, srcm, pos=hub_pos)
                how = hub_how
            else:
                mz, how = self.p.build_move_zone(dest, srcm)
            if mz is not None:
                x, y, z = struct.unpack_from('<3f', mz, 36)
                cap = self.p.portal_move(inst)
                src = 'world(portal 0x%08X map %s -> %d %s, arrive %.3f,%.3f,%.3f %s%s)' % (
                    inst, srcm, dest, wp.target_raw, x, y, z, how,
                    '' if cap is None else ('; = capture' if cap == mz else '; capture differs'))
        else:
            mz = self.p.portal_move(inst)
            if mz is not None:
                fx, pid, f2 = self.p.portal_info(inst)
                src = 'fixture(portal 0x%08X -> map %s, %s)' % (inst, self.p.zone_map(mz), fx)
                if pid is not None and pid != self.p.player_id:
                    self.log('c%d    captured player id %d -> %d (+28); field [2] kept as captured (%s)' % (self.id, pid, self.p.player_id, f2))
            elif getattr(self.args, 'portal_general', True):     # uncaptured portal: snapshot portal table / map-portal-links
                dest = self.p.portal_dest(inst)
                if dest is not None and self.p.enterable(dest):
                    mz, how = self.p.build_move_zone(dest, srcm)
                    if mz is not None:
                        x, y, z = struct.unpack_from('<3f', mz, 36)
                        src = 'built(portal 0x%08X map %s -> %d, arrive %.3f,%.3f,%.3f %s)' % (inst, srcm, dest, x, y, z, how)
                elif dest is not None:
                    self.log('c%d    PuEnterPortal 0x%08X -> map %s: no snapshot for that map (--uncaptured-maps off) - not answered' % (self.id, inst or 0, dest))
        if mz is None:
            self.log('c%d    PuEnterPortal 0x%08X: no captured/known destination for this portal - not answered' % (self.id, inst or 0))
            return
        mz = self._zone_field2(mz)
        self.move_zone, self.via_portal = mz, True
        for inst in list(self.area_events):
            self._area_remove(inst, 'map change')
        self.send('PdChaMoveZone', mz, src)
        self.sh.mark('PORTAL_MOVE', self.id)

    # NPC dialog (T1 real server): PuNpcInteractHello[npc] -> captured PdNpcInteractResponse of that NPC;
    # every PuNpcInteractAction while a dialog NPC is active -> PdNpcInteractAction [npc, player, action bytes 4..7]
    # (echo, in order). No echo without an active dialog NPC (T1-2: actions before the first Hello were not echoed).
    # Choices / quest windows / services are NOT implemented: their requests are only logged.
    def on_PuNpcInteractHello(self, body):
        inst = struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else None
        r = self.p.npc_response(inst)
        if r is None:
            self.log('c%d    PuNpcInteractHello 0x%08X: not an NPC of the map snapshots - not answered' % (self.id, inst or 0))
            return
        resp, src, npc_id = r
        self.dialog_npc = inst
        self.dialog = None
        import npc_dialog as ND
        st = ND.state(npc_id, 'start')
        if st and (st['choices'] or st['script']) and getattr(self.args, 'npc_dialog', True):
            # NpcTable b11 dialog state machine (npc_dialog.py): K text, real choices, script selections
            return self._dialog_send(inst, npc_id, st, 'Hello')
        self.send('PdNpcInteractResponse', resp, '%s npc 0x%08X = %s services %s' % (src, inst, npc_id, self.p.npc_services(inst)))
        self.sh.mark('NPC_DIALOG', self.id)

    def _dialog_ctx(self):
        sh = self.sh
        return dict(planet=sh.planet, quests=set(sh.quests), level=sh.level, items=sh.inv.count_of, job=sh.job, rng=sh.rng)

    def _dialog_send(self, inst, npc_id, st, why):
        import npc_dialog as ND
        text, sels, query, unknown = ND.render(npc_id, st, self._dialog_ctx())
        sels = [c for c in sels if 'quest' not in c or c['quest'] in self.sh.quests]     # choice 0x04 = quest filter (LIKELY)
        self.dialog = dict(inst=inst, npc=npc_id, state=st['name'], sels=sels, query=query)
        self.send('PdNpcInteractResponse', ND.response(inst, text, [ND.sb(npc_id, c['label']) for c in sels], st['name'],
                                                       query['cmd'] if query else ''),
                  'gen(npc %d dialog %s state %r: %d choices%s%s)' % (npc_id, why, st['name'], len(sels),
                                                                     ', query %s' % query['cmd'] if query else '',
                                                                     ', script functions UNKNOWN %s' % sorted(unknown) if unknown else ''))
        self.sh.mark('NPC_DIALOG', self.id)

    def on_PuNpcInteractSelect(self, body):
        """PuNpcInteractSelect [u32 npc][u32 index] -> next state of the index-th selection (or the pending query's ok / fail
        branch: $PlanetCreate ok = a planet now exists). Actions of the new state run first (PiQuestAchieve ...)."""
        import npc_dialog as ND
        if len(body) < 12:
            return
        npc, idx = struct.unpack_from('<II', body, 4)
        d = getattr(self, 'dialog', None)
        if not d or d['inst'] != npc:
            self.log('c%d    PuNpcInteractSelect 0x%08X [%d]: no generated dialog open - not answered' % (self.id, npc, idx)); return
        if d['query']:
            q = d['query']
            ok = bool(self.sh.planet) if q['cmd'] == '$PlanetCreate' else True
            nxt = q['ok'] if ok else q['fail']
        elif idx < len(d['sels']):
            nxt = d['sels'][idx]['next']
        else:
            self.log('c%d    PuNpcInteractSelect 0x%08X [%d]: only %d selections - not answered' % (self.id, npc, idx, len(d['sels']))); return
        st = ND.state(d['npc'], nxt)
        if st is None:
            self.log('c%d    npc %d dialog: state %r not in NpcTable (end / client-side) - not answered' % (self.id, d['npc'], nxt))
            self.dialog = None; return
        for a in st['actions']:
            try:
                self._action(npc, {}, a)
            except (IndexError, TypeError, KeyError) as e:
                self.log('c%d    npc dialog action %s failed: %s' % (self.id, a.get('@'), e))
        self._dialog_send(npc, d['npc'], st, 'select %d' % idx)

    def on_PuNpcInteractAction(self, body):
        if len(body) < 12:
            self.log('c%d    PuNpcInteractAction short (%d B)' % (self.id, len(body))); return
        lo, code4 = struct.unpack_from('<I', body, 4)[0], body[8:12]
        self.log('c%d    PuNpcInteractAction npc 0x%08X code %s' % (self.id, lo, code4.hex()))
        if self.dialog_npc is None:
            self.log('c%d    no active dialog NPC - not echoed' % self.id); return
        if lo not in (0, self.dialog_npc):
            self.log('c%d    action names another NPC (0x%08X) than the dialog NPC - echoed with the dialog NPC' % (self.id, lo))
        self.send('PdNpcInteractAction', M.pd_npc_interact_action(self.dialog_npc, self.p.player_id, code4), 'gen(echo)')

    # quest accept (T1-1): PqQuestAccept [quest, ""] -> original PrQuestAccept of that quest, replayed byte for
    # byte (field meanings beyond [0] = quest id are UNKNOWN; quest 20's 52 B form carries an item grant).
    # Only when character / request bytes / dialog NPC are those of the T1-1 capture (profile.quest_answer).
    # quest accept / report (generic, QuestTable T1; rules CONFIRMED on the captured answers, selftest part6):
    #   accept: PrQuestAccept (+ b26 items into the bags); report: missions complete -> PrQuestReport with
    #   money b35, b37 items, removal of item-mission items, EXP = 2 x b34 x mobs(b7[1], b7[1]) (+ level-up fields).
    def on_PqQuestAccept(self, body):
        q = struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else None
        rule = self.p.quest_rules.get(q)
        if rule is None:
            self.log('c%d    PqQuestAccept quest %s: not in QuestTable - not answered' % (self.id, q)); return
        talk = self.p.npc_table_id(self.dialog_npc) if self.dialog_npc else None
        if rule['giver'] and talk != rule['giver']:
            self.log('c%d    PqQuestAccept quest %d: dialog NPC %s is not the giver %d (QuestTable b15) - not answered' % (self.id, q, talk, rule['giver'])); return
        ents = []
        for it, c in rule['accept_items']:
            ents += self.sh.inv.add(it, c)[0]
        self.sh.quests[q] = [0] * 5
        self.send('PrQuestAccept', M.pr_quest_accept(q, ents), 'gen(quest %d accepted, items %s)' % (q, rule['accept_items']))
        for it, _ in rule['accept_items']:
            self._item_missions(it)
        self.sh.mark('QUEST_ACCEPT', self.id)

    def on_PqQuestReport(self, body):
        if len(body) < 12:
            return
        npc, q = struct.unpack_from('<II', body, 4)
        rule = self.p.quest_rules.get(q)
        counts = self.sh.quests.get(q)
        if rule is None or counts is None:
            self.log('c%d    PqQuestReport quest %s: not active / unknown - not answered' % (self.id, q)); return
        talk = self.p.npc_table_id(npc)
        if rule['reporter'] and talk != rule['reporter']:
            self.log('c%d    PqQuestReport quest %d: NPC %s is not the reporter %d (QuestTable b32) - not answered' % (self.id, q, talk, rule['reporter'])); return
        missing = [(i, k, t, n) for i, (k, t, n) in enumerate(self.p.missions.get(q, []))
                   if (self.sh.inv.count_of(t) if k == 2 else counts[i] if i < len(counts) else 0) < (n or 0)]
        if missing:
            self.log('c%d    PqQuestReport quest %d: missions not complete %s - not answered' % (self.id, q, missing)); return
        # PqQuestReport [npc][quest][i32 reward choice]: -1 = no choice; QuestTable b36 = 1 -> one of the b37 records
        # (T2 quest 39: b36 1, 7 records, choice 1). Without b36 every record is given.
        choice = struct.unpack_from('<i', body, 12)[0] if len(body) >= 16 else -1
        reward = rule['reward']
        if rule.get('choose_one'):
            reward = [reward[choice]] if 0 <= choice < len(reward) else []
            if not reward:
                self.log('c%d    PqQuestReport quest %d: reward choice %d outside %d records - no item given' % (self.id, q, choice, len(rule['reward'])))
        # QuestTable b38 = rewards given on top of the chosen one (T1 2026-10-03 quest 23: choice 4 = vampire gloves +
        # b38 203054003 x5, 204890001 x5 in the same PrQuestReport)
        reward = reward + list(rule.get('fixed') or [])
        unknown = [it for it, _ in reward if it not in INV.item_info()]
        if unknown:                      # an id missing from the Item Catalog would reach the client as a bag slot
            self.log('c%d    PqQuestReport quest %d: reward items not in the Item Catalog %s - skipped' % (self.id, q, unknown))
            reward = [(it, c) for it, c in reward if it not in unknown]
        ents = [self.sh.inv.money_delta(rule['money'])] if rule['money'] else []
        for it, c in reward:
            ents += self.sh.inv.add(it, c)[0]
        for k, t, n in self.p.missions.get(q, []):
            if k == 2:
                left = n or 0
                for slot, e in sorted(self.sh.inv.slots.items()):
                    if left and e[0] == t:
                        _, got, rem = self.sh.inv.remove(slot, left)
                        ents += rem; left -= got
        base = rule['exp_units'] * PG.mobs(rule['level'], rule['level'])
        gained = PG.XP_RATE * base
        with self.sh.lock:
            level, exp, up = PG.add_xp(self.sh.level, self.sh.player_exp, gained)
            self.sh.level, self.sh.player_exp = level, exp
            used = self.sh.skill_points
        self.sh.quests.pop(q, None)
        self.sh.completed.add(q)
        self.send('PrQuestReport', M.pr_quest_report(npc, q, exp, self.sh.vitality, gained, base, ents,
                                                      level if up else None, used if up else None),
                  'gen(quest %d reported: +%d EXP (base %d), money %d, items %s (choice %d)%s)' % (q, gained, base, rule['money'], reward, choice,
                                                                                 ', LEVEL UP L%d' % level if up else ''))
        self.sh.mark('QUEST_REPORT', self.id)
        if up:
            self._level_up_refill('quest report')
        nj = PG.quest_job_change(q)
        if nj is not None and PG.JOB_CLASS.get(nj) == PG.JOB_CLASS.get(self.sh.job) and nj != self.sh.job:
            self._change_job(nj, 'quest %d' % q)

    # job change (features/job-change.md): T1 3557 report -> PrChangeJobClass 22 B
    # [u8 1][mask 15 B, byte 11 0x08][u8 0][u8 0][u8 new job] (1/1); the client then shows the new job / skill school
    PR_CHANGE_JOB_T1 = bytes.fromhex('4df4fa0f010000000000000000000008000000000012')[:-1]

    def _change_job(self, job, why):
        old = self.sh.job
        self.sh.job = job
        self.send('PrChangeJobClass', self.PR_CHANGE_JOB_T1 + bytes([job & 0xff]),
                  'gen(job change %s -> %s (%s), T1 form)' % (old, job, why))
        self.log('c%d    [JOB] %s -> %s (%s %s)' % (self.id, old, job, PG.JOB_CLASS.get(job), why))
        self.sh.save('job change')

    def _sync_progress(self, b, at, what):
        """a replayed answer carries the T1 session's level / EXP / skill points (PdChangeLevel field layout at
        offset at) -> the server follows it, so later kills continue from what the client now shows."""
        try:
            m = b[at:at + 15]
            if not m[10] & 0x80:
                return
            p = at + 16
            lvl = None
            if m[0] & 1:
                lvl = b[p]; p += 1
            exp = struct.unpack_from('<I', b, p)[0]; p += 4
            sp = struct.unpack_from('<I', b, p + 4)[0] if m[11] & 1 else None
            with self.sh.lock:
                self.sh.player_exp = exp
                if lvl is not None:
                    self.sh.level = lvl
                if sp is not None:
                    self.sh.skill_points = sp
            self.log('c%d    %s: progress now L%d exp %d SP %d (from the replayed answer)' % (self.id, what, self.sh.level, exp, self.sh.skill_points))
        except (IndexError, struct.error) as e:
            self.log('c%d    %s: progress fields not parsed (%s)' % (self.id, what, e))

    # NPC service (T1-1): PuNpcInteractService [npc, service] -> original PdInvokeGameService, byte for byte
    # (T1-1: service 02 of 0x70102001 = shop). The PdNpcInteractAction echo rule is NOT changed for the service
    # window (T1-1 echoed 1 of 3 actions there; which one is UNKNOWN) -> localhost echoes more than T1 here.
    # NPC service (generic): PuNpcInteractService [npc, service] -> PdInvokeGameService [service][npc][16 B 0] (T1 26/26),
    # for a service listed in the NPC's NpcTable b8. Extra packets with a confirmed form: service 14 (mailbox) ->
    # PdOnOpenPostBox [8 B 0] (3/3). Not generated (content UNKNOWN): service 22 PdGuildInfo, 16 PrGuildSearch.
    SERVICE_EXTRA = {14: ('PdOnOpenPostBox', b'\0' * 8)}

    def on_PuNpcInteractService(self, body):
        if len(body) < 12:
            return
        npc, svc = struct.unpack_from('<II', body, 4)
        allowed = self.p.npc_services(npc)
        if svc not in allowed:
            self.log('c%d    PuNpcInteractService npc 0x%08X service %d: not in NpcTable b8 %s - not answered' % (self.id, npc, svc, allowed)); return
        self.send('PdInvokeGameService', wire.msg('PdInvokeGameService', struct.pack('<II', svc, npc), b'\0' * 16),
                  'gen(service %d npc 0x%08X)' % (svc, npc))
        ex = self.SERVICE_EXTRA.get(svc)
        if ex:
            self.send(ex[0], wire.msg(ex[0], ex[1]), 'gen(service %d)' % svc)
        self.sh.mark('NPC_SERVICE', self.id)

    # T1-1 item use / shop: only the exact T1-1 requests are answered with the original answer. The answers carry
    # inventory slot / count / money values of the T1-1 session (e.g. PrShopBuy puts 203010001 x5 into slot 406,
    # which T1-1 had freed by using the quest item of slot 406 first) - nothing is recomputed.
    # Packets T1-1 sent next to PrInvenUse (PdQuestUpdateMission(20), PdStatArchive) are NOT sent.
    def _replay(self, kind, body, cls, milestone):
        resp, info = self.p.quest_answer(kind, body, self.dialog_npc)
        if resp is None:
            self.log('c%d    %s %s: %s - not answered' % (self.id, cls.replace('Pr', 'Pq', 1), body[4:24].hex(' '), info)); return None
        self.send(cls, resp, 'fixture(%s %s)' % (pair_src(info), kind))
        self.sh.mark(milestone, self.id)
        return resp

    # ---- item use (generic): the item in the slot + its T1 ItemTable use script (inventory.item_use) ----------------
    # PqInvenUse [slot] -> PrInvenUse (slot -1, given items) + PdQuestUpdateMission for PiQuestAchieve.
    # T1-1 quest 20 (blue slime juice): PrInvenUse + PdQuestUpdateMission(20, 0, 0, 1) - rebuilt byte-identical.
    def on_PqInvenUse(self, body):
        slot = struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else None
        e = self.sh.inv.slots.get(slot)
        if not e:
            self.log('c%d    PqInvenUse slot %s: empty in the session bags - not answered' % (self.id, slot)); return
        item = e[0]
        use = INV.item_use(item) or {}
        ents, missions, skipped = [], [], []
        for name, v in use.get('actions', []):
            if name == 'PiQuestAchieve' and len(v) > 5:
                q, idx = v[4], v[5]
                if q in self.sh.quests:
                    missions.append((q, idx))
                else:
                    skipped.append('%s(quest %s not active)' % (name, q))
            elif name == 'PiRandomItemGive':
                for g in INV.random_item_gives(v, self.sh.rng):
                    ents += self.sh.inv.add(*g)[0]
            elif name == 'PiItemGive' and len(v) > 4 and v[3]:
                ents += self.sh.inv.add(v[3], v[4] or 1)[0]
            elif name not in ('PiRegionCheck', 'PiQuestFilter'):
                skipped.append(name)
        _, _, rem = self.sh.inv.remove(slot, 1)
        self.send('PrInvenUse', M.pr_inven_use(slot, rem + ents), 'gen(item use slot %d item %d)' % (slot, item))
        for q, idx in missions:
            counts = self.sh.quests[q]
            need = (self.p.missions.get(q) or [(None, None, 1)] * (idx + 1))[idx][2] or 1
            if idx < len(counts) and counts[idx] < need:
                counts[idx] += 1
                self.send('PdQuestUpdateMission', M.pd_quest_update_mission(q, idx, counts[idx] - 1, counts[idx]),
                          'gen(quest %d mission %d %d/%d by item %d)' % (q, idx, counts[idx], need, item))
        if skipped:
            self.log('c%d    item %d use actions not generated (packets UNKNOWN / not applicable): %s' % (self.id, item, skipped))
        for _, _, it, _ in [x for x in M.parse_inv_entries(M.pr_inven_use(slot, ents)) if x[0] == 3]:
            self._item_missions(it)
        self.sh.mark('ITEM_USE', self.id)

    # ---- shop (generic, inventory.py): T1-1/T1-4 formats, state = this session's bags --------------------------
    # buy price = the total the client sends; sell / rebuy price = ItemTable b53 / 4 per item (LIKELY, 2/2 captured)
    def on_PqShopBuy(self, body):
        if len(body) < 24:
            return
        npc, item, _, count, total = struct.unpack_from('<IIIII', body, 4)
        ents, added = self.sh.inv.add(item, count)
        if not added:
            self.send('PrShopBuy', wire.msg('PrShopBuy', bytes(21)), 'gen(shop buy %d x%d: bags full -> T2 failure form)' % (item, count))
            return
        price = total * added // count if count else total
        self.send('PrShopBuy', M.pr_shop_buy(item, added, ents + [self.sh.inv.money_delta(-price)]),
                  'gen(shop buy %d x%d -%d, npc 0x%08X)' % (item, added, price, npc))
        self._item_missions(item)
        self.sh.mark('SHOP_BUY', self.id)

    def on_PqShopSell(self, body):
        if len(body) < 12:
            return
        slot, count = struct.unpack_from('<II', body, 4)
        item, n, ents = self.sh.inv.remove(slot, count)
        if item is None:
            self.send('PrShopSell', wire.msg('PrShopSell', bytes(25)), 'gen(shop sell slot %d empty -> T2 failure form)' % slot)
            return
        money = self.sh.inv.price(item) // 4 * n
        # client list order (T1 0xa252b0): appended at the end, 12 max, the oldest (index 0) dropped -> PqShopRebuy index
        self.sh.inv.rebuy.append((item, n))
        del self.sh.inv.rebuy[:-12]
        self.send('PrShopSell', M.pr_shop_sell(ents + [self.sh.inv.money_delta(money)], item, n, money),
                  'gen(shop sell slot %d %d x%d +%d)' % (slot, item, n, money))
        self._item_missions(item)
        self.sh.mark('SHOP_SELL', self.id)

    def on_PqShopRebuy(self, body):
        idx = struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else 0
        if idx >= len(self.sh.inv.rebuy):
            self.log('c%d    PqShopRebuy index %d: nothing sold - not answered' % (self.id, idx))
            return
        item, n = self.sh.inv.rebuy.pop(idx)
        ents, added = self.sh.inv.add(item, n)
        money = self.sh.inv.price(item) // 4 * added
        self.send('PrShopRebuy', M.pr_shop_rebuy(item, added, ents + [self.sh.inv.money_delta(-money)]),
                  'gen(shop rebuy %d x%d -%d)' % (item, added, money))
        self._item_missions(item)
        self.sh.mark('SHOP_REBUY', self.id)

    # ---- durability / repair (analysis/reports/durability-repair.md; inventory.parse_record / repair_cost) ------------
    # PqRepair [u32 type][u32 slot]: 4 = one slot (T1-4 [4][16]); 5 = all worn slots (LIKELY: IfRepairEquip sends 5 after
    # summing the 30 worn slots); 6 = IfRepairList slotIdx -2 (UNKNOWN -> not answered).
    # PrRepair [u32 0][inventory block: kind 7 per repaired slot (full record, durability = max) + kind 1 -cost]
    # (T1-4 rebuilt byte-identical). Cost = the client's own formula (0x9933a0). Money is not tracked by this server
    # (the client checks 'notEnoughMoneyForRepair' itself). NOT answered (error result codes UNKNOWN): nothing to repair,
    # refused records (gems / +0x3c / unknown rates).
    def on_PqRepair(self, body):
        if len(body) < 12:
            return
        kind, slot = struct.unpack_from('<II', body, 4)
        if kind == 4:
            slots = [slot]
        elif kind == 5:
            slots = list(range(30))
        else:
            self.log('c%d    PqRepair type %d slot %d: request type UNKNOWN - not answered' % (self.id, kind, slot)); return
        before = {s: self.sh.inv.durability(s) for s in slots}
        ents, total, skipped = self.sh.inv.repair(slots)
        for s, why in skipped:
            self.log('c%d    PqRepair slot %d not repaired: %s' % (self.id, s, why))
        if not ents:
            self.log('c%d    PqRepair type %d slot %d: nothing to repair - not answered (PrRepair error form UNKNOWN)'
                     % (self.id, kind, slot)); return
        done = ['%d %s->%s' % (s, before[s][0], self.sh.inv.durability(s)[0]) for s in slots
                if before.get(s) and before[s] != self.sh.inv.durability(s)]
        self.send('PrRepair', M.pr_repair(ents), 'gen(repair type %d: %s, cost %d%s)'
                  % (kind, ', '.join(done), total, ' (type 5 = all worn: LIKELY)' if kind == 5 else ''))
        self.sh.mark('REPAIR', self.id)

    # durability loss. T2 (1 event): PdStatArchive [player] kind 7 for upper + lower 30 -> 29, 45 s after the last hit taken
    # (14 hits taken / ~10 hits dealt before it). Server rule UNKNOWN; GameConstDb durabilityLossChanceAtk 0.005 /
    # Def 0.01 are only loaded by the client. Applied here (--durability-loss gameconst, LIKELY by name, item choice
    # UNKNOWN): each answered player hit rolls ChanceAtk -> mainHand -1; each hit TAKEN would roll ChanceDef per worn
    # armor piece (player_hit_taken, no caller: monster attacks are not implemented). LvlPenalty / DeathPenalty: UNKNOWN.
    DUR_ARMOR_SLOTS = (7, 8, 9, 10, 11, 12, 17)

    def _durability_loss(self, chance_key, slots, why):
        if getattr(self.args, 'durability_loss', 'off') == 'off':
            return
        p = INV.game_const().get(chance_key, 0.0) * getattr(self.args, 'durability_loss_scale', 1.0)
        ents = [e for e in (self.sh.inv.wear(s) for s in slots if self.sh.rng.random() < p) if e]
        if ents:
            desc = ['%d %s' % (s, self.sh.inv.durability(s)) for s in slots if any(e[1:3] == struct.pack('<H', s) for e in ents)]
            self.send('PdStatArchive', M.pd_stat_archive_inv(self.p.player_id, ents),
                      'gen(durability -1 %s: %s, p=%.4f, rule LIKELY / item choice UNKNOWN)' % (why, ', '.join(desc), p))

    def player_hit_taken(self):
        self._durability_loss('durabilityLossChanceDef', self.DUR_ARMOR_SLOTS, 'hit taken')

    def _dur_sync(self):
        """test-only --dur-set: tell the client the durabilities changed at session start (kind 7, T2 form)."""
        slots, self.sh.dur_sync = self.sh.dur_sync, []
        ents = [self.sh.inv.set_durability(s, self.sh.inv.durability(s)[0]) for s in slots if self.sh.inv.durability(s)]
        if ents:
            self.send('PdStatArchive', M.pd_stat_archive_inv(self.p.player_id, ents),
                      'gen(test-only --dur-set: %s)' % ', '.join('%d=%s' % (s, self.sh.inv.durability(s)) for s in slots))

    # ---- player HP, field death, revive (analysis/world/features/field-death.md; T1 M-K / M-K2) ---------------------
    # damage -> HP 0 -> death:  PdStatArchive durability event [3][-20] -> PdStatArchive HP 0 -> PdOpenRebirthDlg [0]
    #   -> 0.5 s later every engaged monster: PdIntelChangeState 6 + PcIntelMoveTo home (T1 10/10 = _ai_leash).
    #   Durability: the client takes 20 % itself on the [3] event; the server mirrors the same arithmetic in its records
    #   (Inventory.death_penalty). EXP: field deaths change nothing (T1 2/2 no EXP packet, dialog value 0).
    # dead: the client sends nothing but PuLeaveLog_Position (T1 42 s / 22 s); the server ignores damage / attacks.
    # PuCharRebirth [1 town | 2 here] -> PdStatArchive HP=max MP=max -> PdChaMoveZone (73 B portal form) -> the same
    #   PdStatArchive again (T1 2/2). town = MapDb rebirthMapId '#start'; here = death x, y with z 0.0 (T1 1/1).
    #   [5] dungeon start: separate feature (EXP penalty rules UNKNOWN) - not answered here.
    REVIVE_LEASH_DELAY = 0.5

    def on_PuLeaveLog_LevelInfo(self, body):
        """the client's stat report (UTF-16 '<LNFO l=.. mhp=.. mmp=.. .../>', T1: level-up, quest report, relog; K
        localhost: also after kills). Only mhp / mmp are kept: the revive HP / MP. No answer (T1 sends none)."""
        import re
        m = re.search(r"<LNFO ([^/]*)/>", body[4:].decode('utf-16le', errors='ignore'))
        d = dict(re.findall(r"(\w+)='([^']*)'", m.group(1))) if m else {}
        try:
            mhp, mmp = int(d['mhp']), int(d['mmp'])
        except (KeyError, ValueError):
            self.log('c%d    PuLeaveLog_LevelInfo without mhp / mmp: %s' % (self.id, body[4:60].hex(' '))); return
        sh = self.sh
        if (mhp, mmp) != (sh.max_hp, sh.max_mp):
            self.log('c%d    [STATE] client LevelInfo L%s: max HP %s -> %d, max MP %s -> %d (current HP %d MP %d)' % (
                self.id, d.get('l'), sh.max_hp, mhp, sh.max_mp, mmp, sh.hp, sh.mp))
        sh.max_hp, sh.max_mp = mhp, mmp
        try:
            sh.max_level = int(d['l'])
        except (KeyError, ValueError):
            sh.max_level = sh.level
        if sh.death is None and (sh.hp > mhp or sh.mp > mmp):
            # the server's HP / MP may exceed the client's own maximum (server formula has no equipment / buffs): clip
            # and tell the client, else it shows e.g. 3306/3283 (K 2026-10-04). T1: max drop -> current HP clipped (M-002)
            before = (sh.hp, sh.mp)
            sh.hp, sh.mp = min(sh.hp, mhp), min(sh.mp, mmp)
            self.send('PdStatArchive', M.pd_stat_archive_hp_mp(self.p.player_id, hp=sh.hp, mp=sh.mp),
                      'gen(HP/MP %d/%d clipped to the client max %d/%d)' % (before[0], before[1], mhp, mmp))
        try:
            sh.pdef = int(d['pdef'])              # monster hit damage model input (world_state.monster_hit)
        except (KeyError, ValueError):
            pass
        for k in ('pdod', 'pbc', 'pdcb', 'pmd'):   # client hit function inputs (monster_hit_client); pmd = area skill damage
            try:
                sh.cstats[k] = float(d[k])
            except (KeyError, ValueError):
                pass

    def _revive_hp_mp(self):
        """-> (hp, mp, how): the last client-reported maximum (T1 revive = 100 %), else the login values (UNKNOWN max)."""
        sh = self.sh
        hp, mp, how = sh.stat_max()
        if hp and mp:
            return hp, mp, 'max = ' + how
        return (max(sh.login_hp, sh.hp), max(sh.login_mp, sh.mp), 'max UNKNOWN (%s) -> login HP / MP' % how)

    def _player_damage(self, amount, cause, archive=None):
        """the one place the player's HP goes down (monster hits, test command). archive(new_hp) -> the PdStatArchive to
        send (monster hit: HP + damage record), default the HP-only form. HP 0 -> field death."""
        sh = self.sh
        with sh.lock:
            if sh.death is not None:
                dead = True
            else:
                dead, before = False, sh.hp
                sh.hp = max(0, sh.hp - max(0, int(amount)))
                now = sh.hp
        if dead:
            self.log('c%d    damage %d (%s) ignored: player is dead' % (self.id, amount, cause)); return False
        build = archive or (lambda hp: M.pd_stat_archive_hp_mp(self.p.player_id, hp=hp))
        if now > 0:
            self.send('PdStatArchive', build(now), 'gen(player HP %d -> %d, %s)' % (before, now, cause))
            return True
        self._player_death(cause, before, archive(0) if archive else None)
        return True

    def _player_death(self, cause, hp_before, hp0_archive=None):
        sh, pid = self.sh, self.p.player_id
        m = getattr(self, 'cur_map', None) or sh.saved_map
        pos = tuple(sh.saved_pos) if sh.saved_pos else None
        exp_before = (sh.level, sh.player_exp)
        pct = int(INV.game_const().get('durabilityLossDeathPenalty', 20))
        changes = sh.inv.death_penalty(pct)
        sh.death = dict(map=int(m) if m is not None else None, pos=list(pos) if pos else None, cause=cause, t=time.time())
        # T1 order (2/2): durability event, HP 0 archive, revive window
        self.send('PdStatArchive', M.pd_stat_archive_durability_event(pid, M.DUR_EVENT_DEATH, -pct),
                  'gen(death durability event [3][-%d]: the client takes %d %% itself)' % (pct, pct))
        self.send('PdStatArchive', hp0_archive or M.pd_stat_archive_hp_mp(pid, hp=0), 'gen(player HP %d -> 0, %s)' % (hp_before, cause))
        if hp0_archive is not None:   # a hit record may be queued by the client (see _hp_sync): make HP 0 immediate
            self.send('PdStatArchive', M.pd_stat_archive_hp_mp(pid, hp=0), 'gen(HP 0 sync, localhost addition)')
        self.send('PdOpenRebirthDlg', M.pd_open_rebirth_dlg(0), 'gen(revive window, field death: EXP lost 0)')
        self.log('c%d    [DEATH]\n'
                 '        kind=field cause=%s\n'
                 '        map=%s position=%s\n'
                 '        hp_before=%d hp_after=0 (max %s) mp=%d\n'
                 '        exp_before=L%d %d exp_after=L%d %d (field: no EXP penalty, T1 2/2)\n'
                 '        durability_changes=%s' % (
                     self.id, cause, m, '(%.2f, %.2f, %.2f)' % pos if pos else 'UNKNOWN (no PuChaPosNotify yet)',
                     hp_before, sh.max_hp, sh.mp, exp_before[0], exp_before[1], sh.level, sh.player_exp,
                     ', '.join('slot %d %s %d->%d/%d' % c for c in changes) or 'none (no worn item with durability > 0)'))
        engaged = [(i, mon) for i, mon in self.monsters.items() if mon.get('state') in ('alert', 'chase')]
        if engaged:
            threading.Timer(self.REVIVE_LEASH_DELAY, self._death_leash, (engaged, self.zone_gen)).start()
        sh.mark('PLAYER_DEATH', self.id)
        sh.save('player death')

    def _dead_desync(self, what):
        """the server holds the player dead but the client still acts (T1: a dead client sends only PuLeaveLog_Position):
        the client missed the death -> tell it again (HP 0 + revive window), at most every 5 s. 2026-10-04: without this
        the client walked around 'alive' and the revive window only came at the next map entry."""
        now = time.time()
        if now - getattr(self, '_desync_t', 0) < 5.0:
            return
        self._desync_t = now
        self.log('c%d    [DEATH] DESYNC: server dead, client sent %s -> HP 0 + revive window again' % (self.id, what))
        self.send('PdStatArchive', M.pd_stat_archive_hp_mp(self.p.player_id, hp=0), 'gen(death resync HP 0)')
        self.send('PdOpenRebirthDlg', M.pd_open_rebirth_dlg(0), 'gen(death resync revive window)')

    def _death_leash(self, engaged, gen):
        """T1: 0.5 s after the death every monster fighting the player got state 6 + PcIntelMoveTo home (10/10)."""
        if not self._alive_here(gen):
            return
        for inst, mon in engaged:
            if mon.get('state') in ('alert', 'chase') and mon.get('hp', 0) > 0:
                self._ai_leash(inst, mon)

    def _map_waypoint(self, map_id, near=None):
        """-> ((x, y, z), how) of the map's travel point region nearest to near (world), or None"""
        ms = self.p.world.map(map_id)
        if ms is None:
            return None
        cands = [r for r in W.map_regions(ms) if '여행 거점' in str((W.region_row(r['region']) or {}).get('b1') or '')]
        if not cands:
            return None
        nx, ny = (near[0], near[1]) if near else cands[0]['pos'][:2]
        r = min(cands, key=lambda r: (r['pos'][0] - nx) ** 2 + (r['pos'][1] - ny) ** 2)
        return r['pos'], 'travel point region %d %s' % (r['region'], (W.region_row(r['region']) or {}).get('b1'))

    def _rebirth_refresh(self):
        sh, today = self.sh, time.strftime('%Y-%m-%d')
        if sh.rebirth_day != today:
            sh.rebirth_day, sh.rebirth_uses = today, REBIRTH_USES_MAX

    def _send_rebirth_uses(self, why):
        sh = self.sh
        self._rebirth_refresh()
        m = bytearray(15); m[12] = 0x02
        self.send('PdChangeLevel', wire.msg('PdChangeLevel', bytes(m), wire.u8(0), wire.u8(max(0, sh.rebirth_uses))),
                  'gen(revive-nearby uses %d, bit 97, %s)' % (sh.rebirth_uses, why))

    def on_PuCharRebirth(self, body):
        sh, pid = self.sh, self.p.player_id
        kind = M.parse_pu_char_rebirth(body) if len(body) >= 8 else None
        d = sh.death
        if d is None:
            self.log('c%d    PuCharRebirth %s while alive - not answered (never observed on T1)' % (self.id, kind)); return
        in_dungeon = d['map'] is not None and W.is_dungeon(d['map'])
        if kind in (M.REBIRTH_DUNGEON, M.REBIRTH_LAYER) and in_dungeon:
            # T1 [5] 1/1: the same instance, '#start' dummy; afterwards buff 1023003 '기절 후유증' (60 s).
            # [4] current layer entrance: the same rule on the current layer map (no capture, LIKELY)
            dest, what = int(d['map']), 'dungeon start' if kind == M.REBIRTH_DUNGEON else 'dungeon layer start'
            pos, how = self.p.world.map(dest).start_pos()
            self.dungeon_revive = True
        elif kind == M.REBIRTH_ENTRANCE and in_dungeon:
            # [6] dungeon entrance: the field map outside (rebirthMapId), next to the entrance portal = the dungeon
            # exit rule (no capture, LIKELY)
            ms = self.p.world.map(int(d['map']))
            dest = self.p.world.map_by_key(ms.rebirth_key) if ms and ms.rebirth_key else None
            dm = self.p.world.map(dest) if dest is not None else None
            back = [pt for pt in dm.portals.values() if W.target_dungeon(pt.target_raw) == W.dungeon_parts(d['map'])[0]] if dm else []
            pos, how = (dm.near(back[0].pos), 'next to the dungeon entrance portal') if back else (dm.entry_pos() if dm else (None, 'no map'))
            what = 'dungeon entrance'
            self.dungeon, self.dungeon_exit = None, None
        elif kind == M.REBIRTH_HERE:
            dest, what = d['map'], 'here'
            pos = (d['pos'][0], d['pos'][1], 0.0) if d.get('pos') else None      # T1: x, y kept, z 0.0 (1/1)
            how = 'death position (z 0.0 like T1)' if pos else 'death position UNKNOWN (no PuChaPosNotify) -> map entry rule'
        elif kind == M.REBIRTH_START and d['map'] is not None:
            # [7] start of the current map: its map file '#start' dummy, else the map entry rule (K 2026-10-07; no capture)
            dest, what = int(d['map']), 'map start'
            ms = self.p.world.map(dest)
            pos, how = ms.start_pos() if ms else (None, 'unknown map')
            if pos is None and ms:
                pos, how = ms.entry_pos()
        elif kind == M.REBIRTH_WAYPOINT and d['map'] is not None and self._map_waypoint(int(d['map']), d.get('pos')):
            # [3] '이 지역의 여행 거점에서 시작': the travel point region (MoRegion whose RegionTable name has '여행 거점') of
            # the death map nearest to the death position (2026-10-07; no capture, LIKELY)
            dest, what = int(d['map']), 'travel point of this map'
            pos, how = self._map_waypoint(dest, d.get('pos'))
        elif kind == M.REBIRTH_WAYPOINT and self.sh.waypoint is not None:
            # [3] no travel point on this map: the saved PqWayPoint map's '#start' (= the travel receiver warp rule)
            dest, what = int(self.sh.waypoint), 'saved travel point'
            ms = self.p.world.map(dest)
            pos, how = ms.start_pos() if ms else (None, 'unknown map')
        else:
            dest, what = None, None
        if kind == M.REBIRTH_TOWN or dest is None:
            # [1] town; also the fallback of every choice this server cannot place (premium item [8], exit room [9],
            # travel point not saved, dungeon choices outside a dungeon): answering keeps the client out of the
            # dead-and-hidden state an unanswered PuCharRebirth leaves (K 2026-10-07)
            if kind != M.REBIRTH_TOWN:
                self.log('c%d    PuCharRebirth [%s]: not placeable here (death map %s) -> town revive (localhost fallback)' % (
                    self.id, kind, d['map']))
            dest, pos, how = self.p.world.town_rebirth(d['map']) if d['map'] is not None else (None, None, 'death map UNKNOWN')
            what = 'town' if kind == M.REBIRTH_TOWN else 'town (fallback of [%s])' % kind
            if dest is None and d['map'] is not None and not W.is_dungeon(d['map']):
                dest = int(d['map'])                          # no rebirthMapId: the death map's start / entry
                ms = self.p.world.map(dest)
                pos, how = ms.start_pos() if ms else (None, how)
                if pos is None and ms:
                    pos, how = ms.entry_pos()
        if dest is None or not self.p.enterable(dest):
            self.log('c%d    PuCharRebirth [%s] %s: no target (%s) - not answered' % (self.id, kind, what, how)); return
        mz, how2 = self.p.build_move_zone(dest, pos=pos) if pos else self.p.build_move_zone(dest)
        if mz is None:
            self.log('c%d    PuCharRebirth [%s] -> map %s: %s - not answered' % (self.id, kind, dest, how2)); return
        hp, mp, hmax = self._revive_hp_mp()
        before = dict(map=getattr(self, 'cur_map', None), pos=d.get('pos'), hp=sh.hp, mp=sh.mp)
        sh.hp, sh.mp, sh.death = hp, mp, None
        mz = self._zone_field2(mz)
        x, y, z = struct.unpack_from('<3f', mz, 36)
        self.move_zone, self.via_portal, self.revive_pos = mz, True, (x, y, z)
        for inst in list(self.area_events):
            self._area_remove(inst, 'map change')
        hpmp = M.pd_stat_archive_hp_mp(pid, hp=hp, mp=mp)
        self.send('PdStatArchive', hpmp, 'gen(revive HP %d MP %d, %s)' % (hp, mp, hmax))
        self.send('PdChaMoveZone', mz, 'gen(revive %s -> map %s at %.2f,%.2f,%.2f, %s)' % (what, dest, x, y, z, how))
        self.send('PdStatArchive', hpmp, 'gen(revive HP/MP again after PdChaMoveZone, T1 2/2)')
        self.log('c%d    [REVIVE]\n'
                 '        type=%s (%s)\n'
                 '        map_before=%s map_after=%s\n'
                 '        position_before=%s position_after=(%.2f, %.2f, %.2f) [%s]\n'
                 '        hp=%d max_hp=%s mp=%d max_mp=%s [%s] (before: HP %d MP %d)' % (
                     self.id, kind, what, before['map'], dest,
                     '(%.2f, %.2f, %.2f)' % tuple(before['pos']) if before['pos'] else 'UNKNOWN', x, y, z, how,
                     hp, sh.max_hp, mp, sh.max_mp, hmax, before['hp'], before['mp']))
        sh.mark('REVIVE', self.id)
        if kind == M.REBIRTH_HERE:
            self._rebirth_refresh()
            sh.rebirth_uses = max(0, sh.rebirth_uses - 1)
            self._send_rebirth_uses('revive here used')
        sh.save('revive')

    # ---- my planet (planet.py; analysis/world/features/myplanet.md) ------------------------------------------------
    def _own_planet(self):
        sh = self.sh
        if not sh.planet:
            sh.planet = dict(name=(sh.char_name + '플래닛')[:12], auto=True)
            self.log('c%d    planet: none created yet -> default %r (localhost: the creation dialog was skipped)' % (self.id, sh.planet['name']))
        return sh.planet

    def on_PuPlanetEnter(self, body):
        import planet as PL
        owner = struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else 0
        sh, pid = self.sh, self.p.player_id
        if owner not in (pid, sh.char_id):
            self.log('c%d    PuPlanetEnter owner %d: other players planets do not exist on localhost - not answered' % (self.id, owner)); return
        if sh.death is not None:
            return
        pl = self._own_planet()
        if not getattr(self, 'in_planet', False):       # T1: back to the place left first, even after other planets
            cm = getattr(self, 'cur_map', None) or sh.saved_map
            sh.planet_origin = dict(map=int(cm) if cm is not None and str(cm).isdigit() else sh.saved_map,
                                    pos=list(sh.saved_pos) if sh.saved_pos else None)
        mz = PL.enter_move_zone(pid, sh.char_name, pl['name'], pid, self.p.world.zone_tick(0))
        self.move_zone, self.via_portal, self.planet_pending = mz, True, True
        for i in list(self.area_events):
            self._area_remove(i, 'map change')
        self.send('PdChaMoveZone', mz, 'gen(my planet %r, owner %d, T1 157 B form)' % (pl['name'], pid))
        self.sh.mark('PLANET_ENTER', self.id)

    def _planet_ack(self):
        import planet as PL
        sh, pid = self.sh, self.p.player_id
        self.planet_pending, self.in_planet = False, True
        self.zone_gen += 1
        self.cur_map, self.monsters, self.player_track = 'planet', {}, None
        self.p._npc_tables()
        for slot, nid, x4, y4 in PL.NPCS:
            self.p._npc_inst[PL.inst(slot)] = nid
            self.send('PdNpcAppear', W.pd_npc_appear(PL.inst(slot), nid, x4, y4), 'gen(planet npc %d)' % nid)
        app = PL.spring_appear()
        self.reactors = {PL.SPRING_INST: dict(reactor=PL.SPRING_ID, appear=app, world=None)}
        self.send('PdReactorAppear', app, 'gen(planet spring 15000007)')
        level = PL.db()['initial_level']
        buff = PL.db()['buffs'].get(level)
        # star blessing (PlanetDb level bonusBuffId): T1 gave it on entry (free server); the user (original player) got it
        # when filling the spring -> default 'spring' (reactor_engine PiPlanetDailyGift), --planet-buff entry = T1
        if buff and getattr(self.args, 'planet_buff', 'spring') == 'entry':
            self.send('PdStatArchive', M.pd_stat_archive_buff(pid, 0x0D1F2A, buff), 'gen(planet entry buff %d, PlanetDb level %d)' % (buff, level))
        self._resync_ride_buffs('planet ack')
        self.log('c%d    planet entered: 7 NPCs + spring, buff %s' % (self.id, buff))

    def on_PqPlanetLeave(self, body):
        sh = self.sh
        self.send('PrPlanetLeave', wire.msg('PrPlanetLeave', wire.u32(0)), 'gen(planet leave)')
        o = sh.planet_origin or {}
        dest = o.get('map') or 259
        pos = tuple(o['pos']) if o.get('pos') else None
        mz, how = self.p.build_move_zone(int(dest), pos=pos) if pos else self.p.build_move_zone(int(dest))
        if mz is None:
            self.log('c%d    planet leave -> %s: %s' % (self.id, dest, how)); return
        mz = self._zone_field2(mz)
        self.move_zone, self.via_portal, self.in_planet = mz, True, False
        self.send('PdChaMoveZone', mz, 'gen(planet leave -> map %s %s)' % (dest, pos))

    def on_PqPlanetCreate(self, body):
        r = wire.Reader(body[4:])
        name = r.wstr()
        rest = r.rest()
        self.sh.planet = dict(name=name, sky=rest[0] if rest else 0, floor=rest[1] if len(rest) > 1 else 0,
                              house=rest[2] if len(rest) > 2 else 0)
        self.send('PrPlanetCreate', wire.msg('PrPlanetCreate', wire.u32(0), wire.u8(0), wire.u16(0)), 'gen(planet %r created)' % name)
        self.sh.save('planet created')

    def _vault(self, body, cls, deposit):
        if len(body) < 8:
            return
        a = struct.unpack_from('<I', body, 4)[0]
        sh = self.sh
        have = sh.inv.money if deposit else sh.bank_money
        if a <= 0 or a > have:
            self.log('c%d    %s %d: only %d - not answered (refusal form UNKNOWN)' % (self.id, cls, a, have)); return
        sh.bank_money += a if deposit else -a
        ents = [sh.inv.money_delta(-a if deposit else a), M.inv_bank(a if deposit else -a)]
        self.send(cls, wire.msg(cls, wire.u32(0), M.inv_block(ents)), 'gen(vault %s %d: bag %d vault %d)' % (
            'in' if deposit else 'out', a, sh.inv.money, sh.bank_money))

    def on_PqInvenDeposit(self, body):
        self._vault(body, 'PrInvenDeposit', True)

    def on_PqInvenWithdraw(self, body):
        self._vault(body, 'PrInvenWithdraw', False)

    def on_PqPlanetBoardLoad(self, body):
        import planet as PL
        owner = struct.unpack_from('<I', body, 4)[0]
        posts = self.sh.planet_board if owner in (self.p.player_id, self.sh.char_id) else []
        self.send('PrPlanetBoardLoad', wire.msg('PrPlanetBoardLoad', wire.u32(0), wire.u32(owner), wire.u32(len(posts)),
                                                b''.join(PL.board_record(p) for p in posts)), 'gen(board %d posts)' % len(posts))

    def on_PqPlanetBoardPost(self, body):
        r = wire.Reader(body[4:])
        owner, kind = r.u32(), r.u32()
        text = r.wstr()
        rest = r.rest()
        secret = struct.unpack_from('<H', rest)[0] if len(rest) >= 2 else 0
        sh = self.sh
        if kind == 1:
            sh.planet_board = [p for p in sh.planet_board if p['kind'] != 1]
            no = 1
        else:
            no = max([p['no'] for p in sh.planet_board] + [1]) + 1
        sh.planet_board.append(dict(no=no, kind=kind, body=text, author=self.p.player_id, author_name=sh.char_name,
                                    time=int(time.time()), secret=secret))
        sh.planet_board.sort(key=lambda p: p['no'])
        self.send('PrPlanetBoardPost', wire.msg('PrPlanetBoardPost', wire.u32(0), wire.u32(owner), wire.u32(no)),
                  'gen(board post %d kind %d)' % (no, kind))

    def on_PqPlanetGetRanking(self, body):
        tab = struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else 0
        self.send('PrPlanetGetRanking', wire.msg('PrPlanetGetRanking', wire.u32(0), wire.u8(tab), wire.u32(0), wire.u8(0)),
                  'gen(planet ranking tab %d: empty, no other planets on localhost)' % tab)

    # skill learn (generic): next level of the skill, bounded by SkillTable b17 (max level, required character level);
    # used skill points +cost. The client checks the available points itself (its rule is UNKNOWN to the server).
    def on_PqSchoolSkillLearn(self, body):
        skill = struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else None
        rule = PG.skill_rule(skill) if skill else None
        if not rule:
            self.log('c%d    PqSchoolSkillLearn %s: not in SkillTable - not answered' % (self.id, skill)); return
        cur = self.sh.skills.get(skill, 0)
        new = cur + 1
        req = rule['req_levels'][new - 1] if new - 1 < len(rule['req_levels']) else None
        if new > rule['max_level']:
            self.log('c%d    PqSchoolSkillLearn %d already at max level %d - not answered' % (self.id, skill, rule['max_level'])); return
        if req and self.sh.level < req:      # b17 v[2] = required level is LIKELY only -> logged, not enforced
            self.log('c%d    PqSchoolSkillLearn %d L%d: SkillTable b17 v[2]=%d > character L%d (LIKELY req level; not enforced)'
                     % (self.id, skill, new, req, self.sh.level))
        with self.sh.lock:
            self.sh.skills[skill] = new
            self.sh.skill_points += rule['cost']
            used = self.sh.skill_points
        self.send('PrSchoolSkillLearn', M.pr_school_skill_learn(skill, new, used),
                  'gen(skill %d L%d -> L%d / max %d, used SP %d)' % (skill, cur, new, rule['max_level'], used))
        self.sh.mark('SKILL_LEARN', self.id)

    # equipment / inventory move (client static analysis; no T1 capture of PqInvenMove / PrInvenMove exists):
    #   PqInvenMove [u32 from][u32 to][i32 n] -> PrInvenMove [u32 0][inventory block: kind 6 move entry]
    #   (bag -> worn = equip, worn -> bag = unequip, bag -> bag = move / swap / split; inventory.Inventory.move).
    # Rejected moves are logged and NOT answered (the PrInvenMove error codes are UNKNOWN). NOT generated (UNKNOWN):
    # stat / appearance packets after an equipment change (the client recomputes its own stats; T1 shows nothing).
    def on_PqInvenMove(self, body):
        if len(body) < 16:
            return
        frm, to, n = struct.unpack_from('<IIi', body, 4)
        ent, ia, ib, why = self.sh.inv.move(frm, to, n, self.sh.level)
        if why:
            self.log('c%d    PqInvenMove %d -> %d (n %d): %s - not answered' % (self.id, frm, to, n, why)); return
        kind = '%s -> %s' % (INV.slot_kind(frm), INV.slot_kind(to))
        name = lambda sl: INV.EQUIP_SLOT[sl] if INV.slot_kind(sl) == 'worn' else str(sl)
        self.send('PrInvenMove', M.pr_inven_move([ent]), 'gen(move %s: %s %d -> %s%s, n %d)'
                  % (kind, ia, frm, name(to), (' (swap with %d)' % ib) if ib else '', n))
        self.sh.mark('INVEN_MOVE', self.id)

    # quick slots: PqChangeQuickSlot [u32 slot][u8 type][u32 id] (1 skill, 2 item, 7 vehicle, 0 clear) -> stored in the
    # character state (PrChaSelect list of 18 [u8 type][u32 id]) + PrChangeQuickSlot [1] + request (T1 2/2).
    # PqSwapQuickSlot [u32 a][u8][u32][u32 b][u8][u32] = both slots' new contents: stored; no answer (none captured).
    def _set_quick(self, slot, t, i):
        if 0 <= slot < len(self.sh.quickslots):
            self.sh.quickslots[slot] = [t, i]

    def on_PqChangeQuickSlot(self, body):
        if len(body) >= 13:
            slot, t, i = struct.unpack_from('<IBI', body, 4)
            self._set_quick(slot, t, i)
        self.send('PrChangeQuickSlot', M.pr_change_quick_slot(body), 'gen(quickslot %s)' % body[4:].hex(' '))
        self.sh.mark('QUICKSLOT', self.id)

    def on_PqSwapQuickSlot(self, body):
        if len(body) >= 22:
            a, ta, ia, b, tb, ib = struct.unpack_from('<IBIIBI', body, 4)
            self._set_quick(a, ta, ia); self._set_quick(b, tb, ib)
            self.log('c%d    PqSwapQuickSlot slot %d <- (%d, %d), slot %d <- (%d, %d): stored; no answer (PrSwapQuickSlot never captured)'
                     % (self.id, a, ta, ia, b, tb, ib))

    def on_PqMonsterCardBookOpen(self, body):
        self._replay('cardbook', body, 'PrMonsterCardBookOpen', 'CARDBOOK')

    # balloon / airship (NPC service 9 route window; transport.py, analysis/world/features/balloon.md)
    def on_PqChaTransport(self, body):
        import transport as TR
        if len(body) < 12:
            return
        frm, to = struct.unpack_from('<II', body, 4)
        sh, pid = self.sh, self.p.player_id
        rt = TR.route(frm, to)
        dm, dpos = TR.stop_target(self.p.world, to)
        sm, spos = TR.stop_target(self.p.world, frm)
        if not rt or dm is None or dpos is None or spos is None:
            self.log('c%d    PqChaTransport %d -> %d: no AtlasDb line / stop position - not answered' % (self.id, frm, to)); return
        if sh.death is not None:
            self.log('c%d    PqChaTransport while dead - not answered' % self.id); return
        if not self.p.enterable(dm):
            self.log('c%d    PqChaTransport -> map %d not enterable (--uncaptured-maps) - not answered' % (self.id, dm)); return
        if sh.inv.money < rt['cost']:
            self.log('c%d    PqChaTransport %d -> %d: money %d < fare %d - not answered (refusal form UNKNOWN)' % (
                self.id, frm, to, sh.inv.money, rt['cost'])); return
        self.send('PrChaTransport', wire.msg('PrChaTransport', b'\0' * 20), 'gen(route %d -> %d accepted)' % (frm, to))
        self.send('PdChangeLevel', wire.msg('PdChangeLevel', M.inv_block([sh.inv.money_delta(-rt['cost'])])),
                  'gen(fare -%d, money %d)' % (rt['cost'], sh.inv.money))
        self.send('PdChaMoveScene', wire.msg('PdChaMoveScene', wire.u32(pid), bytes([frm, to, rt['dir']])),
                  'gen(route scene %d -> %d dir %d)' % (frm, to, rt['dir']))
        self.transport = dict(frm=frm, to=to, dir=rt['dir'], map=dm, pos=dpos, spos=spos, stage=1)
        self.sh.mark('TRANSPORT', self.id)

    # travel point (analysis/world/features/travel-receiver.md; T1-20261004 t 5062.7 / 5079.8 / 5095.9):
    #   PqWayPoint [u32 map] (record board 'save') -> PrWayPoint [u32 0][u32 map]                       T1 1/1
    #   PuCharUseSkill_Warp [u64 skill][u32 tick][u32 1000][u32 0]  (after PuCharActivity_SkillPrecast, 3 s cast)
    #     -> PdSkillCast(player, skill, 0xff) + PdChangeLevel [mask byte11 0x80][u8 0][u8 uses left] (5 -> 4 -> 3)
    #        + PdChaMoveZone (73 B portal form) to the saved map's '#start' dummy (260: 87.20779, 106.4615 = T1)  T1 2/2
    #   SrWarp [3, 2, map] skills (붙박이 야영지로 순간 이동 ...) -> that map's '#start' (no capture: LIKELY), no use count.
    # NOT modelled (UNKNOWN): the 30 min refill of the 5 uses, the refusal answers (no point / no use left).
    def on_PqWayPoint(self, body):
        if len(body) < 8:
            return
        m = struct.unpack_from('<I', body, 4)[0]
        if self.p.world.map(m) is None:
            self.log('c%d    PqWayPoint map %d: unknown map - not answered' % (self.id, m)); return
        self.sh.waypoint = m
        self.send('PrWayPoint', wire.msg('PrWayPoint', wire.u32(0), wire.u32(m)), 'gen(travel point saved: map %d, T1 form)' % m)
        self.sh.save('travel point')

    def on_PuCharUseSkill_Warp(self, body):
        if len(body) < 12:
            return
        sh, pid = self.sh, self.p.player_id
        skill64 = struct.unpack_from('<Q', body, 4)[0]
        sk, lvl = skill64 & 0xffffffff, skill64 >> 32
        wv = W.skill_srwarp(sk, lvl)
        if sh.death is not None or not wv:
            self.log('c%d    PuCharUseSkill_Warp %d: %s - not answered' % (self.id, sk, 'dead' if sh.death is not None else 'no SrWarp')); return
        counted = wv[0] == 1
        if counted:
            dest = sh.waypoint
            if dest is None:
                self.log('c%d    PuCharUseSkill_Warp %d: no travel point saved (PqWayPoint) - not answered (refusal UNKNOWN)' % (self.id, sk)); return
            if sh.waypoint_uses <= 0:
                self.log('c%d    PuCharUseSkill_Warp %d: 0 uses left - not answered (30 min refill / refusal UNKNOWN)' % (self.id, sk)); return
        elif wv[0] == 3 and len(wv) >= 3:
            dest = wv[2]
        else:
            self.log('c%d    PuCharUseSkill_Warp %d: SrWarp form %s UNKNOWN - not answered' % (self.id, sk, wv)); return
        ms = self.p.world.map(dest)
        pos, how = ms.start_pos() if ms else (None, 'unknown map')
        if pos is None or not self.p.enterable(dest):
            self.log('c%d    PuCharUseSkill_Warp %d -> map %s: %s - not answered' % (self.id, sk, dest, how if pos is None else 'not enterable')); return
        mz, how2 = self.p.build_move_zone(dest, getattr(self, 'cur_map', None), pos=pos)
        if mz is None:
            self.log('c%d    PuCharUseSkill_Warp -> map %s: %s - not answered' % (self.id, dest, how2)); return
        mz = self._zone_field2(mz)
        self.send('PdSkillCast', M.pd_skill_cast(pid, skill64, 0xff, self._cast_pos()), 'gen(warp skill %d)' % sk)
        if counted:
            sh.waypoint_uses -= 1
            m = bytearray(15); m[11] = 0x80
            self.send('PdChangeLevel', wire.msg('PdChangeLevel', bytes(m), wire.u8(0), wire.u8(sh.waypoint_uses)),
                      'gen(travel receiver uses left %d, T1 form)' % sh.waypoint_uses)
        for inst in list(self.area_events):
            self._area_remove(inst, 'map change')
        self.move_zone, self.via_portal = mz, True
        self.send('PdChaMoveZone', mz, 'gen(warp skill %d -> map %s %s, %s)' % (sk, dest, pos, how))
        sh.mark('WARP', self.id)
        sh.save('warp')

    def on_PuChaMoveSceneProgress(self, body):
        tr = getattr(self, 'transport', None)
        if not tr or len(body) < 20:
            return
        prog = struct.unpack_from('<f', body, 16)[0]
        if prog < 0.999:
            return
        pid = self.p.player_id
        if tr['stage'] == 1:
            tr['stage'] = 2
            self.send('PdChaMoveSceneEnd', wire.msg('PdChaMoveSceneEnd', wire.u32(pid), struct.pack('<3f', *tr['spos'])),
                      'gen(route leaves stop %d)' % tr['frm'])
            mz = W.pd_cha_move_zone(tr['map'], pid, tr['pos'], 0, entry=True,
                                    tail=bytes([tr['frm'], tr['to'], tr['dir'] + 1, 0, 0, 0]))
            mz = self._zone_field2(mz)
            self.move_zone, self.via_portal = mz, True
            self.send('PdChaMoveZone', mz, 'gen(route arrives map %d stop %d %s)' % (tr['map'], tr['to'], tr['pos']))
        elif tr['stage'] == 2 and getattr(self, 'cur_map', None) is not None and int(self.cur_map) == tr['map']:
            self.transport = None
            self.send('PdChaMoveSceneEnd', wire.msg('PdChaMoveSceneEnd', wire.u32(pid), struct.pack('<3f', *tr['pos'])),
                      'gen(route landed stop %d)' % tr['to'])

    def on_PqChannelInfo(self, body):
        self._replay('channel_info', body, 'PrChannelInfo', 'CHANNEL_INFO')

    def on_PuTransferChannel(self, body):
        self._replay('channel_move', body, 'PdTransferChannelError', 'CHANNEL_MOVE')

    def on_PqQueryRoomList(self, body):
        self._replay('room_list', body, 'PrQueryRoomList', 'ROOM_LIST')

    def on_PqPartyWantedGetItems(self, body):
        self._replay('party_wanted', body, 'PrPartyWantedGetItems', 'PARTY_WANTED')

    def on_PqWhoIs(self, body):
        self._replay('whois', body, 'PrWhoIs', 'WHOIS')

    def on_PqCsCheckProducts(self, body):
        self._replay('cs_products', body, 'PrCsCheckProducts', 'CASH_SHOP')

    def on_PqCsGetBalance(self, body):
        self._replay('cs_balance', body, 'PrCsGetBalance', 'CASH_SHOP')

    # skill buff / buff detach / function item (T1-4, character 899): the captured answer packets (buff archive,
    # PdSkillCast, slot archive, PdVehicleAcquired) of the same request - only the client tick field may differ.
    def _replay_multi(self, kind, body, milestone):
        resp, info = self.p.pair_answer(kind, body, self.dialog_npc)
        if resp is None:
            self.log('c%d    %s %s: %s - not answered' % (self.id, kind, body[4:24].hex(' '), info)); return
        for r in info['responses']:
            self.send(r['cls'], bytes.fromhex(r['hex']), 'fixture(%s %s, T1 +%d ms)' % (pair_src(info), kind, r['dt_ms']))
        self.sh.mark(milestone, self.id)

    # heal potion: PuCharUseSkill_Heal [u64 skill][u32 tick][u32 slot][u32 1][u32 target][u8 0] (T2 x1). Answered as a
    # consumable (cast + slot -1). HP/MP restore NOT generated (player HP/MP not modelled; T2 answer classes uncertain).
    def on_PuCharUseSkill_Heal(self, body):
        """potion / planet water (T1 2/2): PdSkillCast(player, skill, 0xff) + ONE PdStatArchive [new HP][new MP][slot -1]
        (messages.pd_stat_archive_hp_mp_inv, rebuilt byte-identical). Amounts = SkillTable SrHeal of the skill level
        (world_state.heal_skill / heal_amounts); over-time heals: first tick now, the rest every HOT_TICK_S (UNKNOWN interval,
        T1 sample capped at max). Before 2026-10-05 only the slot -1 was sent -> no HP/MP change, no effect on the K client."""
        slot = struct.unpack_from('<i', body, 16)[0] if len(body) >= 20 else -1
        if slot < 0:
            self.log('c%d    PuCharUseSkill_Heal without item slot - not answered (skill heal UNKNOWN)' % self.id); return
        sh, pid = self.sh, self.p.player_id
        skill64 = struct.unpack_from('<Q', body, 4)[0]
        e = sh.inv.slots.get(slot)
        use = INV.item_use(e[0]) if e else None
        h = W.heal_skill(skill64 & 0xffffffff, skill64 >> 32)
        if sh.death is not None:
            self.log('c%d    PuCharUseSkill_Heal while dead - not answered' % self.id); return
        if not e or not use or use.get('skill') != skill64 & 0xffffffff or not h:
            return self._use_consumable(body, slot, seq=0xff)
        mhp, mmp, _ = sh.stat_max()
        hp, mp, hot, hot_t, mot, mot_t = W.heal_amounts(h, mhp, mmp)
        hp += min(hot, hot_t) if hot else 0
        mp += min(mot, mot_t) if mot else 0
        before = (sh.hp, sh.mp)
        nhp, nmp = self._restore(hp, mp)
        item, n, rem = sh.inv.remove(slot, 1)
        if getattr(self.args, 'heal_t2_cast', False):
            # EXPERIMENT: the T2 potion answer's extra item-form PdSkillCast (mask byte12 0x04; T2-20260929-031832
            # t 110.58, raw bytes, player id + position replaced). T1 never sent it. Fields UNKNOWN.
            t2 = bytearray.fromhex('9c8aee2600000000000000000000020004000000010000100100000004920120000000000100000000'
                                   'ebd18142aec7aa423333333f00')
            struct.pack_into('<I', t2, 20, pid)
            if self.sh.saved_pos:
                struct.pack_into('<3f', t2, len(t2) - 13, *self.sh.saved_pos)
            self.send('PdSkillCast', bytes(t2), 'experiment(T2 item-form cast, --heal-t2-cast)')
        seq = 0xff
        if getattr(self.args, 'heal_record', 'on') == 'on':
            # heal result record per healed stat (T3 3/3, messages.pd_stat_archive_heal_record): value = the stat BEFORE
            # this heal, amount = the SrHeal amount (per tick for over-time heals). T3 used the same small seq in the
            # record and the PdSkillCast (4 / 6) -> a per-connection counter here (T1's heal cast used 0xff, 1/1).
            self.heal_seq = getattr(self, 'heal_seq', 0) % 250 + 1
            seq = self.heal_seq
            for stat, val, amt in (('hp', before[0], hot_t if hot else hp), ('mp', before[1], mot_t if mot else mp)):
                if amt:
                    self.send('PdStatArchive', M.pd_stat_archive_heal_record(pid, val, stat, amt, pid, seq, skill64),
                              'gen(heal record %s %+d seq %d, T3 form)' % (stat.upper(), amt, seq))
        self.send('PdSkillCast', M.pd_skill_cast(pid, skill64, seq, self._cast_pos()), 'gen(heal item %d skill %d L%d)' % (item, skill64 & 0xffffffff, skill64 >> 32))
        self.send('PdStatArchive', M.pd_stat_archive_hp_mp_inv(pid, rem, hp=nhp if (hp or hot) else None, mp=nmp if (mp or mot) else None),
                  'gen(heal flags %d: HP %d->%d MP %d->%d, slot %d -1)' % (h['flags'], before[0], sh.hp, before[1], sh.mp, slot))
        if hot > hot_t:
            self._start_ticks('hp', hot_t, (hot - hot_t + hot_t - 1) // hot_t, self.HOT_TICK_S, 'heal %d over time' % item)
        if mot > mot_t:
            self._start_ticks('mp', mot_t, (mot - mot_t + mot_t - 1) // mot_t, self.HOT_TICK_S, 'heal %d over time' % item)
        sh.mark('ITEM_USE', self.id)

    HOT_TICK_S = 1.0

    def _cast_pos(self):
        """PdSkillCast position field for the player's own casts: --skillcast-pos caster = the last PuChaPosNotify
        position (T2 form 34/34), zero = T1 form (672/675 zero). K 2026-10-05: with zero, a potion (SrHeal, no buff)
        showed no effect at all while a food buff did - testing whether the cast effect is placed at this position."""
        if getattr(self.args, 'skillcast_pos', 'zero') != 'caster' or not self.sh.saved_pos:
            return None
        return tuple(self.sh.saved_pos)

    def _restore(self, hp=0, mp=0):
        """add HP / MP up to the maximum (Shared.stat_max) -> the new (hp, mp)."""
        sh = self.sh
        mhp, mmp, _ = sh.stat_max()
        with sh.lock:
            if hp:
                sh.hp = max(0, min(mhp or sh.hp + hp, sh.hp + hp))
            if mp:
                sh.mp = max(0, min(mmp or sh.mp + mp, sh.mp + mp))
            return sh.hp, sh.mp

    def _start_ticks(self, stat, per_tick, ticks, interval, why, alive=None):
        """periodic HP / MP change (heal over time, food buff 3 s ticks): HP / MP-only PdStatArchive per tick (absolute
        value). Stops on death or when alive() turns false (the buff was replaced / ended), map change does NOT stop it
        (buffs stay), a negative HP tick goes through _player_damage."""
        gen_conn = self.id
        def run():
            for k in range(int(ticks)):
                time.sleep(interval)
                if self.closed or self.sh.death is not None or (alive is not None and not alive()):
                    return
                try:
                    if stat == 'hp' and per_tick < 0:
                        self._player_damage(-per_tick, why); continue
                    nhp, nmp = self._restore(per_tick if stat == 'hp' else 0, per_tick if stat == 'mp' else 0)
                    self.send('PdStatArchive', M.pd_stat_archive_hp_mp(self.p.player_id, hp=nhp if stat == 'hp' else None,
                                                                      mp=nmp if stat == 'mp' else None),
                              'gen(%s tick %d/%d %s %+d -> %d)' % (why, k + 1, ticks, stat.upper(), per_tick, nhp if stat == 'hp' else nmp), quiet=True)
                except OSError:
                    return
        threading.Thread(target=run, daemon=True).start()

    def on_PuCharUseSkill_Buff(self, body):
        slot = struct.unpack_from('<i', body, 16)[0] if len(body) >= 20 else -1
        if slot >= 0:
            return self._use_consumable(body, slot)
        if not self._ride(body, True):
            self._auto_dismount('buff skill')
            self._replay_multi('skill_buff', body, 'SKILL_BUFF')
        self._skill_mp(body, 'buff')

    # vehicles: ride skill of an acquired vehicle -> ride buff archive (vehicle id as serial, SrBuff of the skill) +
    # PdSkillCast(0xff); dismount (BuffDetach) -> the same archive with the on flag 0. Other buff skills: captured replay.
    def _ride(self, body, on):
        skill64 = struct.unpack_from('<Q', body, 4)[0] if len(body) >= 12 else None
        veh = [v for v, sk in INV.vehicles().items() if sk == skill64 and v in self.sh.vehicles]
        if not veh:
            other = [v for v, sk in INV.vehicles().items() if sk == skill64]
            if other:
                self.log('c%d    ride skill %d = vehicle %s, not owned on the server (owned %s) - not answered' % (
                    self.id, skill64 & 0xffffffff, other, sorted(self.sh.vehicles)))
            return False
        buffs = INV.skill_buffs(skill64 & 0xffffffff)
        if not buffs:
            self.log('c%d    ride skill %d: no SrBuff in the skill catalog - not answered' % (self.id, skill64 & 0xffffffff)); return True
        pid = self.p.player_id
        if not on and self.sh.riding and self.sh.riding != veh[0]:
            # K 2026-10-08 (ep-20261008-180144 t 109.3 / 165.3): riding A, B's ride key -> the client sends BuffDetach
            # with B's skill (key = toggle). Answering 'dismount B' left A's ride element ON (speed kept, icon stuck,
            # right click refused). Treated as a swap: A OFF, B ON. Original server answer UNKNOWN (no capture).
            self.log('c%d    BuffDetach skill %d = vehicle %d while riding %d -> swap' % (
                self.id, skill64 & 0xffffffff, veh[0], self.sh.riding))
            on = True
        if on and self.sh.riding and self.sh.riding != veh[0]:
            # swap: riding A, ride B requested -> dismount A first (same archive, flag 0; T1/T2 never captured a swap)
            old = self.sh.riding
            ob = INV.skill_buffs(INV.vehicles().get(old, 0) & 0xffffffff)
            if ob:
                self.send('PdStatArchive', M.pd_stat_archive_ride(pid, old, ob[0], False), 'gen(swap: dismount vehicle %d first)' % old)
        self.send('PdStatArchive', M.pd_stat_archive_ride(pid, veh[0], buffs[0], on),
                  'gen(%s vehicle %d buff %d)' % ('ride' if on else 'dismount', veh[0], buffs[0]))
        self.send('PdSkillCast', M.pd_skill_cast(pid, skill64, 0xff, self._cast_pos()), 'gen(ride skill %d)' % (skill64 & 0xffffffff))
        self.sh.riding = veh[0] if on else None
        self.sh.ride_t = time.time() if on else None
        self.sh.mark('VEHICLE_RIDE', self.id)
        return True

    # consumable (food / potion / buff item): PuCharUseSkill_Buff with the item's slot (T1-2, T1-4: skill = ItemTable b28
    # of the slot item). Answer: PdSkillCast (request's seq echoed) + slot -1 - both rebuilt byte-identical from T1-4.
    # NOT generated (UNKNOWN fields): the buff archive (serial, u32 after the 01 flag) and the 0x40 archive; HP/MP
    # change (player HP is not modelled - monsters do not attack yet).
    def _use_consumable(self, body, slot, seq=None):
        skill64 = struct.unpack_from('<Q', body, 4)[0]
        e = self.sh.inv.slots.get(slot)
        use = INV.item_use(e[0]) if e else None
        if not e or not use or use.get('skill') != skill64 & 0xffffffff:
            self.log('c%d    PuCharUseSkill_Buff skill %d slot %d: slot item %s does not use this skill - not answered'
                     % (self.id, skill64 & 0xffffffff, slot, e and e[0])); return
        if seq is None:
            seq = body[-8] if len(body) >= 8 else 0
        pid = self.p.player_id
        sk, lvl = skill64 & 0xffffffff, skill64 >> 32
        buff = W.skill_srbuff(sk, lvl)
        # T1 answer of a SrBuff consumable (T1-20260929-221218 t 186.6, 신속 물약 III 2119009 -> buff 1118006, raw bytes):
        #   1 buff element ON  [mask 0202][0][player][1][serial][buff][9 B 0][01][server tick][6 B 0]
        #   2 cast record      [mask byte12 0x40][0][player][u32 0x40][u32 player][u8 seq][u32 skill][u8 level][ff]
        #   3 PdSkillCast (request seq)   4 slot -1
        # The buff element is what makes the client attach the buff: icon, BuffTable b24 effect / sound / motion
        # (food 1111000: Fx/Buff/food, Sound/Fx/FoodBuff, 'eat'). Before 2026-10-05 only 3 + 4 were sent -> HP ticks
        # without any visible buff (user report). Food itself was never captured on T1 -> the food answer = LIKELY.
        serial = None
        if buff:
            serial = self._buff_on(buff, 'consumable %d skill %d' % (e[0], sk))
            self.send('PdStatArchive', M.pd_stat_archive_cast_record(pid, seq, skill64), 'gen(cast record 0x40, T1 form)')
        self.send('PdSkillCast', M.pd_skill_cast(pid, skill64, seq, self._cast_pos()), 'gen(consumable %d skill %d seq %d)' % (e[0], sk, seq))
        item, n, rem = self.sh.inv.remove(slot, 1)
        self.send('PdStatArchive', M.pd_stat_archive_inv(pid, rem), 'gen(item %d slot %d -1)' % (item, slot))
        self.sh.mark('ITEM_USE', self.id)
        # food / drink: the skill's SrBuff is a periodic HP / MP buff (BuffTable b21/b13/b12: 1111000 = HP 31 every 3 s
        # for 30 s) -> server HP / MP follow it while the buff is on (a newer buff of the same group replaces it).
        bt = W.buff_tick(buff or 0)
        if bt and bt['per_tick'] > 0:
            self._start_ticks(bt['stat'], bt['per_tick'], bt['duration_ms'] // bt['tick_ms'], bt['tick_ms'] / 1000.0,
                              'food %d' % item, alive=(lambda s=serial: self._buff_alive(s)) if serial else None)
            self.log('c%d    food %d: %s %+d every %.1f s for %.0f s (BuffTable)' % (
                self.id, item, bt['stat'].upper(), bt['per_tick'], bt['tick_ms'] / 1000.0, bt['duration_ms'] / 1000.0))

    # ---- player buffs (server serials; T1 serials are server-wide counters, e.g. 4526, 0x0D1F2A) -----------------
    # group = BuffTable b1 (food 1111000..1111039 share b1 1111000) else the id. Re-using a buff of the same group:
    # the old element OFF, the new one ON (T1 신속 물약 at t 232.9: OFF + ON of the same group). Duration = b12 ms;
    # expiry -> OFF (T1 poison 1040006 ON 8018.91 -> OFF 8028.90 = 10 s). Death clears nothing here yet (T1: buffs
    # with a death flag end at death - per-buff rule UNKNOWN).
    def _buff_on(self, buff, why):
        sh, pid = self.sh, self.p.player_id
        row = W.buff_row(buff) or {}
        group = row.get('b1') or buff
        with sh.lock:
            sh.buff_serial = getattr(sh, 'buff_serial', 0x3000) + 1
            serial = sh.buff_serial
            if not hasattr(sh, 'buffs'):
                sh.buffs = {}
            old = sh.buffs.get(group)
            sh.buffs[group] = dict(serial=serial, buff=buff, t=time.time(), dur=row.get('b12') or 0,
                                   tick=wire.server_tick_ms(), timer=True)
        if old:
            self.send('PdStatArchive', M.pd_stat_archive_buff(pid, old['serial'], old['buff'], on=False),
                      'gen(buff %d serial %d OFF: replaced)' % (old['buff'], old['serial']))
        self.send('PdStatArchive', M.pd_stat_archive_buff(pid, serial, buff),
                  'gen(buff %d %s serial %d ON, %s, duration %s ms)' % (buff, row.get('b4'), serial, why, row.get('b12')))
        if row.get('b12'):
            tm = threading.Timer(row['b12'] / 1000.0, self._buff_expire, (group, serial))
            tm.daemon = True
            tm.start()
        # next buff (BuffTable b18 nextBuffId / b19 nextBuffAttachAfter, analysis/reports/t3-static-verification.md 4-5):
        # b19 > 0 -> attached that many ms after the start while this buff is still on (food 1112072 '음식 먹기' ->
        # 1114072 '음식 효과' after 15 s, skill text '음식을 15초 이상 먹으면 30분 동안 …'); b19 = 0 -> attached when this
        # buff runs out by itself (not when removed early). Row of the b18 group with the same level (W.next_buff).
        nxt, after = W.next_buff(buff)
        if nxt and getattr(self.args, 'next_buff', 'on') == 'on':
            if after > 0:
                tm = threading.Timer(after / 1000.0, self._buff_next, (serial, buff, nxt, 'after %d ms' % after))
                tm.daemon = True
                tm.start()
            else:
                with sh.lock:
                    if sh.buffs.get(group, {}).get('serial') == serial:
                        sh.buffs[group]['next'] = nxt
        return serial

    def _buff_next(self, serial, prev, nxt, why):
        if self.closed or self.sh.death is not None or not self._buff_alive(serial):
            self.log('c%d    next buff %d of %d (%s): not attached (%s)' % (
                self.id, nxt, prev, why, 'closed' if self.closed else 'dead' if self.sh.death is not None else 'ended'))
            return
        try:
            self._buff_on(nxt, 'next buff of %d (%s)' % (prev, why))
        except OSError:
            pass

    def _zone_buff_elems(self):
        """[(serial, buff, elapsed ms)] to carry into the next zone: the ride (serial = vehicle id, no expiry) and the
        timed / permanent non-region buffs still running (elapsed = since the buff started)."""
        sh, now, out = self.sh, time.time(), []
        if sh.riding and sh.death is None:
            rb = INV.skill_buffs(INV.vehicles().get(sh.riding, 0) & 0xffffffff)
            if rb:
                out.append((sh.riding, rb[0], max(0, int((now - (getattr(sh, 'ride_t', None) or now)) * 1000))))
        with sh.lock:
            for b in list(getattr(sh, 'buffs', {}).values()):
                if b.get('region'):
                    continue
                left = int(b['dur'] - (now - b['t']) * 1000) if b.get('dur') else 0
                if b.get('dur') and left <= 500:
                    continue
                out.append((b['serial'], b['buff'], max(0, int((now - b['t']) * 1000))))
        return out

    def _move_zone_with_buffs(self, body):
        """T3 (K exe, 132 / 162 B PdChaMoveZone): the active buffs ride inside the zone change, after the player id:
        [u32 n][n x (u32 serial, u32 buff, 9 B 0, u8 1, u32 tick = field2, vint ELAPSED ms, 5 B 0)] instead of u32 0
        (T3: 1118006 elapsed 166186 -> 409953 ms 244 s later; the same tail as the PdStatArchive buff element, whose
        6 zero bytes = vint 0 + 5 B) - the client creates the character with them, no OFF/ON flicker (T1 re-sent them after the ack: the user
        saw the vehicle drop and come back). The ride element in this list is a localhost extension (T3 had none);
        --zone-buffs ack = T1 form. Original reader: selftest part39."""
        self.zone_buffs_in_mz = False
        if len(body) < 48 or body[32:36] != b'\0\0\0\0' or self.sh.death is not None:
            return body, 0
        els = self._zone_buff_elems()
        if not els:
            return body, 0
        tick = body[24:28]
        ent = b''.join(wire.u32(s) + wire.u32(bf) + b'\0' * 9 + wire.u8(1) + tick + M.vint(el) + b'\0' * 5
                       for s, bf, el in els)
        self.zone_buffs_in_mz = True
        return body[:32] + wire.u32(len(els)) + ent + body[36:], len(els)

    def _auto_dismount(self, why):
        """T1 (T1-20261004-013539 t 6822.36, self 3/3): an attack while riding -> ride element OFF + PdZoneEffect
        [player][''][@smoke] BEFORE the skill's own answer."""
        sh, pid = self.sh, self.p.player_id
        if not sh.riding:
            return
        rb = INV.skill_buffs(INV.vehicles().get(sh.riding, 0) & 0xffffffff)
        if rb:
            self.send('PdStatArchive', M.pd_stat_archive_ride(pid, sh.riding, rb[0], False),
                      'gen(auto dismount vehicle %d: %s, T1 form)' % (sh.riding, why))
            self.send('PdZoneEffect', M.pd_zone_effect(pid, '', '@smoke'), 'gen(dismount smoke, T1 form)')
        sh.riding = None

    def _resync_ride_buffs(self, why):
        """T1 after every zone ack (T1-20260930-125822: 7/7 portal moves while riding with 신속 물약 III active):
        1 ride element ON of the vehicle being ridden (56 B), 2 one archive with every active buff OFF then ON with
        its start tick (84 B for one buff) - the client drops both on a zone change otherwise (K 2026-10-07 user
        report: vehicle and buffs gone after a map move / relog). Restored buffs (relog) get their expiry timers here;
        their tick = now - elapsed (LIKELY: the client's remaining time = BuffTable duration - (tick now - start tick))."""
        sh, pid = self.sh, self.p.player_id
        if sh.death is not None:
            return
        in_mz = getattr(self, 'zone_buffs_in_mz', False)      # already inside the PdChaMoveZone: timers only
        if sh.riding and not in_mz:
            buffs = INV.skill_buffs(INV.vehicles().get(sh.riding, 0) & 0xffffffff)
            if buffs:
                self.send('PdStatArchive', M.pd_stat_archive_ride(pid, sh.riding, buffs[0], True),
                          'gen(ride vehicle %d again after %s, T1 form)' % (sh.riding, why))
        now, tick_now, elems, start = time.time(), wire.server_tick_ms(), [], []
        with sh.lock:
            for g, b in list(getattr(sh, 'buffs', {}).items()):
                if b.get('region'):
                    continue
                left = b['dur'] / 1000.0 - (now - b['t']) if b.get('dur') else None
                if left is not None and left <= 0.5:
                    continue
                if b.get('tick') is None:
                    b['tick'] = (tick_now - int((now - b['t']) * 1000)) & 0xffffffff
                elems += [(b['serial'], b['buff'], False, 0), (b['serial'], b['buff'], True, b['tick'])]
                if not b.get('timer') and left is not None:
                    b['timer'] = True
                    start.append((left, g, b['serial']))
        for left, g, serial in start:
            tm = threading.Timer(left, self._buff_expire, (g, serial))
            tm.daemon = True
            tm.start()
        if elems and not in_mz:
            self.send('PdStatArchive', M.pd_stat_archive_buffs(pid, elems),
                      'gen(%d active buffs again after %s, T1 OFF+ON form)' % (len(elems) // 2, why))

    def _buff_alive(self, serial):
        return any(b['serial'] == serial for b in getattr(self.sh, 'buffs', {}).values())

    def _buff_expire(self, group, serial):
        sh = self.sh
        with sh.lock:
            b = getattr(sh, 'buffs', {}).get(group)
            if not b or b['serial'] != serial:
                return
            del sh.buffs[group]
        if not self.closed:
            try:
                self.send('PdStatArchive', M.pd_stat_archive_buff(self.p.player_id, serial, b['buff'], on=False),
                          'gen(buff %d serial %d OFF: duration %d ms over)' % (b['buff'], serial, b['dur']))
                if b.get('next') and sh.death is None:
                    self._buff_on(b['next'], 'next buff of %d (at expiry)' % b['buff'])
            except OSError:
                pass

    # right click on a buff icon (K 2026-10-06/07, no capture): PuCharDetachBuff [u32 id]; the id seen was the riding
    # vehicle 24000001 (VehicleTable) -> dismount like BuffDetach; any other id = a buff id -> buff OFF (T1 expiry form).
    # Server refusal rules (undetachable debuffs) UNKNOWN: BuffTable flags are not checked.
    # inventory sort (K 2026-10-07): PqInvenSort [u8 mode + 3 B][i32 tab][u32] (T1 [1][1][0] / [0][-1][0]; K [01..][3][0])
    # -> PrInvenSort [u32 0][inventory archive: remove all + set sorted][u32 n = 0][n x (u32, u32)][u32 0][u32 0] (original reader). T1 answered all 4 sorts with an
    # empty PrInvenSort (36 B, nothing moved) - the sorted form is localhost (checked by the original reader, selftest).
    # tab -1 = every tab.
    # item delete (bag drag to the trash / '버리기'): PqInvenRemove [u32 slot][i32 n] (K 2026-10-07: [223][-1] = the whole
    # slot). Never captured. PrInvenRemove reader (T1 0x6f6e80) = [u8 +0xc][inventory block 0x975ab0] (the original
    # reader consumes exactly that, selftest part39); answer = [u8 1][remove entry]: the T1 handler 0xaabb80 shows
    # 'invenRemoveFailed' when +0xc == 0 (K 2026-10-08: [0] -> '해당 아이템은 삭제할 수 없습니다', item kept on the
    # client while the server had removed it). Worn slots refused.
    def on_PqInvenRemove(self, body):
        if len(body) < 12:
            return
        slot, n = struct.unpack_from('<Ii', body, 4)
        if INV.slot_kind(slot) == 'worn':
            self.log('c%d    PqInvenRemove slot %d: worn slot - not answered' % (self.id, slot)); return
        e = self.sh.inv.slots.get(slot)
        if not e:
            self.log('c%d    PqInvenRemove slot %d: empty - not answered' % (self.id, slot)); return
        item, got, ents = self.sh.inv.remove(slot, e[1] if n < 0 else n)
        self.send('PrInvenRemove', wire.msg('PrInvenRemove', wire.u8(1), M.inv_block(ents)),
                  'gen(delete slot %d item %s x%d)' % (slot, item, got))
        self.sh.save('item delete')

    def on_PqInvenSort(self, body):
        tab = struct.unpack_from('<i', body, 8)[0] if len(body) >= 12 else -1
        tabs = range(6) if tab < 0 or tab >= 6 else [tab]
        ents = []
        for k in tabs:
            ents += self.sh.inv.sort_bag(200 * (k + 1))
        body_out = wire.u32(0) + M.inv_block(ents) + wire.u32(0) + wire.u32(0) + wire.u32(0)   # [n pairs = 0][u32][u32] (reader)
        self.send('PrInvenSort', wire.msg('PrInvenSort', body_out), 'gen(inventory sort tab %s: %d entries)' % (tab, len(ents)))
        self.sh.save('inventory sort')

    def on_PuCharDetachBuff(self, body):
        if len(body) < 8:
            return
        bid = struct.unpack_from('<I', body, 4)[0]
        sh, pid = self.sh, self.p.player_id
        if sh.riding is not None and bid == sh.riding:
            ob = INV.skill_buffs(INV.vehicles().get(bid, 0) & 0xffffffff)
            if ob:
                self.send('PdStatArchive', M.pd_stat_archive_ride(pid, bid, ob[0], False), 'gen(dismount vehicle %d: buff icon right click)' % bid)
            sh.riding = None
            return
        if bid in sh.vehicles and bid in INV.vehicles():
            # a ride element the server no longer tracks (client / server out of sync): turn it OFF anyway
            ob = INV.skill_buffs(INV.vehicles()[bid] & 0xffffffff)
            if ob:
                self.send('PdStatArchive', M.pd_stat_archive_ride(pid, bid, ob[0], False),
                          'gen(dismount vehicle %d: right click, not the tracked ride %s)' % (bid, sh.riding))
                return
        if not self._buff_off(bid, 'right click (PuCharDetachBuff)'):
            self.log('c%d    PuCharDetachBuff %d: not an active buff / riding vehicle - not answered' % (self.id, bid))

    def on_PuCharUseSkill_BuffDetach(self, body):
        if not self._ride(body, False):
            self._replay_multi('skill_buff_detach', body, 'SKILL_BUFF')

    # function item: vehicle capsule (b45 93) -> slot -1 + PdVehicleAcquired (vehicle id by the client's own rule);
    # other function items: captured replay.
    def on_PuInvenUseFuncItem(self, body):
        slot, item = struct.unpack_from('<II', body, 4) if len(body) >= 12 else (None, None)
        e = self.sh.inv.slots.get(slot)
        vid = INV.vehicle_for_capsule(item) if e and e[0] == item else None
        if vid is None or vid not in INV.vehicles():
            return self._replay_multi('func_item', body, 'FUNC_ITEM')
        pid = self.p.player_id
        _, _, rem = self.sh.inv.remove(slot, 1)
        self.send('PdStatArchive', M.pd_stat_archive_inv(pid, rem), 'gen(capsule %d slot %d -1)' % (item, slot))
        self.send('PdVehicleAcquired', M.pd_vehicle_acquired(vid), 'gen(vehicle %d from capsule %d, ride skill %d)'
                  % (vid, item, INV.vehicles()[vid] & 0xffffffff))
        self.sh.vehicles.add(vid)
        self.sh.mark('FUNC_ITEM', self.id)

    def on_PqCsGetInventory(self, body):
        self._replay('cs_inventory', body, 'PrCsGetInventory', 'CASH_SHOP')

    # combat (T1 real server, messages.py 'combat'): PuCharUseSkill_Dd carries per target the client's HP delta;
    # the server answers each target with PdStatArchive [new HP = max(0, HP + delta)], at 0 PdIntelChangeState(dead),
    # ~2 s later PcZoRemove, and after the map's regenTime the same instance appears again (here: its captured appear
    # packet of the snapshot = captured spawn position; the real server picks a new position).
    # At death: drops / quest kill missions / EXP + level-up (_on_kill). NOT generated (UNKNOWN): the player's MP/skill
    # archives, PdCombatCondition. Archive field [10] is echoed (the server changed it in 12/32 captured hits - UNKNOWN).
    # Swings without a target (43 B) are not answered (T1: no direct answer either).
    REMOVE_AFTER_DEATH_S = 2.0            # observed 1.5-2.8 s (33 kills)

    # MP cost (T1 13 skills: MP archive [mask 0x04][vint MP] after the hit archives, also for swings without a target;
    # amount = SkillTable b17 level entry 'Skill' [flags 0x100: type 4, cost] - 2150004 L1 1 (370/396), 2150003
    # L1..3 1/2/3, 2150007 5..11). Regeneration of MP is not generated (UNKNOWN).
    def _skill_mp(self, body, what):
        sh = self.sh
        if len(body) < 8 or sh.death is not None:
            return
        skill = struct.unpack_from('<I', body, 4)[0]
        lvl = sh.skills.get(skill) or 1
        fcost = W.skill_fp_cost(skill, lvl) if getattr(self.args, 'fp', 'on') == 'on' else 0
        if fcost:
            before = getattr(sh, 'fp', 0)
            sh.fp = max(0, before - fcost)
            self.send('PdStatArchive', M.pd_stat_archive_hp_mp(self.p.player_id, fp=sh.fp),
                      'gen(%s skill %d L%d bubble -%d: FP %d -> %d)' % (what, skill, lvl, fcost, before, sh.fp))
        cost = W.skill_mp_cost(skill, lvl)
        if not cost:
            return
        before = sh.mp
        sh.mp = max(0, sh.mp - cost)
        self.send('PdStatArchive', M.pd_stat_archive_hp_mp(self.p.player_id, mp=sh.mp),
                  'gen(%s skill %d L%d MP -%d: %d -> %d)' % (what, skill, lvl, cost, before, sh.mp))

    # rogue bubble (FP), analysis/reports/t3-static-verification.md 6: the client only shows what the server sends
    # (StatArchive bit 3 -> unit +0x38, bubbles = FP / 100, 8 bubbles). Gain = SrDamage field 14 (main weapon, plus the
    # sub weapon value when worn slot 17 holds a weapon class 16-38 / 57) once per skill use that hit something - the
    # per-use (not per-target) rule is UNKNOWN; cap 800 (UI, LIKELY). Not saved: a relog starts at 0 (UNKNOWN).
    SUB_WEAPON_SLOT = 17

    def _fp_gain(self, skill, lvl, what):
        sh = self.sh
        if getattr(self.args, 'fp', 'on') != 'on':
            return
        main, sub = W.skill_fp_gain(skill, lvl)
        if not main and not sub:
            return
        e = sh.inv.slots.get(self.SUB_WEAPON_SLOT)
        cls = INV.item_class(e[0])[0] if e else None
        add = main + (sub if cls is not None and (16 <= cls <= 38 or cls == 57) else 0)
        before = getattr(sh, 'fp', 0)
        sh.fp = min(W.FP_MAX, before + add)
        if sh.fp == before:
            return
        self.send('PdStatArchive', M.pd_stat_archive_hp_mp(self.p.player_id, fp=sh.fp),
                  'gen(%s skill %d L%d bubble +%d: FP %d -> %d)' % (what, skill, lvl, add, before, sh.fp))

    # natural recovery (T1 2026-10-04, 40 ticks): every 30 s (30.0-30.2), out of combat, one PdStatArchive [HP][MP]
    # with HP + round(max HP x hpRecoverRate 0.035) and MP + round(max MP x mpRecoverRate 0.025) (CombatStatPresetDb),
    # capped at the maximum (max 697 -> +24, 652 -> +23, 567 cap after +19).
    REGEN_S, HP_RECOVER, MP_RECOVER = 30.0, 0.035, 0.025

    def _regen_loop(self):
        while not getattr(self, 'closed', False):
            time.sleep(self.REGEN_S)
            sh = self.sh
            if getattr(self, 'closed', False):
                return
            if sh.death is not None or self.combat_on:
                continue
            mhp, mmp, _ = sh.stat_max()
            if not mhp or (sh.hp >= mhp and sh.mp >= (mmp or 0)):
                continue
            before = (sh.hp, sh.mp)
            sh.hp = min(mhp, sh.hp + int(round(mhp * self.HP_RECOVER)))
            if mmp:
                sh.mp = min(mmp, sh.mp + int(round(mmp * self.MP_RECOVER)))
            try:
                self.send('PdStatArchive', M.pd_stat_archive_hp_mp(self.p.player_id, hp=sh.hp, mp=sh.mp),
                          'gen(recovery tick HP %d->%d/%d MP %d->%d/%s)' % (before[0], sh.hp, mhp, before[1], sh.mp, mmp))
            except OSError:
                return

    def on_PuCharUseSkill_Dd(self, body):
        self._auto_dismount('attack (PuCharUseSkill_Dd)')
        self._dd_hits(body)
        self._skill_mp(body, 'Dd')
        if M.dd_archives(body) and self.sh.death is None and len(body) >= 8:
            sk = struct.unpack_from('<I', body, 4)[0]
            self._fp_gain(sk, self.sh.skills.get(sk) or 1, 'Dd hit')

    def _dd_hits(self, body):
        arcs = M.dd_archives(body)
        if not arcs:
            return
        if self.sh.death is not None:     # T1: a dead player's client sent no attack (2/2) - never answered while dead
            self._dead_desync('attack')
            return
        for arc in arcs:
            tgt = M.dd_target(arc)
            if tgt in getattr(self, 'breakables', {}):
                self._dd_calib_add(body, None, -M.dd_delta(arc))      # sandbag: defence UNKNOWN, taken as none
                self._break_hit(tgt, arc); continue
            mon = self.monsters.get(tgt)
            if mon is None or mon['hp'] is None:
                self.log('c%d    Dd target 0x%08X: not a monster of the current snapshot / HP unknown - not answered' % (self.id, tgt)); continue
            if mon['hp'] <= 0:
                self.log('c%d    Dd target 0x%08X already dead - not answered' % (self.id, tgt)); continue
            delta = M.dd_delta(arc)
            self._dd_calib_add(body, mon, -delta)
            mon['hp'] = max(0, mon['hp'] + delta)
            self.send('PdStatArchive', M.pd_stat_archive_hit(arc, mon['hp']),
                      'gen(combat hit 0x%08X %s delta %d -> HP %d/%d, field[10] echoed)' % (tgt, mon['monster'], delta, mon['hp'], mon['max_hp']))
            if mon['hp'] > 0 and getattr(self.args, 'monster_move', False) and len(body) >= 26:
                self.player_pos = struct.unpack_from('<HH', body, 22)     # Dd: attacker position at the hit
            self._monster_hit_after(tgt, mon)

    def _monster_hit_after(self, tgt, mon):
        """after a monster's HP went down (client Dd hit or server-judged area hit): combat mark, durability, AI
        reaction, death (PdIntelChangeState 8, drops / quests / EXP, removal, respawn timer)."""
        if True:
            self.sh.mark('COMBAT', self.id)
            self._durability_loss('durabilityLossChanceAtk', (16,), 'hit dealt')
            if mon['hp'] > 0 and getattr(self.args, 'monster_move', False):
                self._ai_hit_check(tgt, mon)
                self._ai_alert(tgt, mon)
                self._pack_alert(tgt, mon, 'pack member hit')
            if mon['hp'] == 0:
                with self.ai_lock:
                    self._mon_settle(mon)                  # death position = where the client shows it (drops land here)
                    mon['state'] = 'dead'
                self.send('PdIntelChangeState', M.pd_intel_change_state_dead(tgt), 'gen(combat death 0x%08X)' % tgt)
                self._state_log(tgt, mon, 8, 'death')
                self.sh.mark('MONSTER_DEATH', self.id)
                self._on_kill(tgt, mon)
                gen = self.zone_gen
                threading.Timer(self.REMOVE_AFTER_DEATH_S, self._remove, (tgt, gen)).start()
                if mon['regen_ms']:
                    threading.Timer(mon['regen_ms'] / 1000.0, self._respawn, (tgt, gen)).start()
                else:
                    self.log('c%d    monster 0x%08X: regen time UNKNOWN (no instance rule for this map) - no respawn' % (self.id, tgt))

    # ---- kill: drops, quest kill missions, EXP / level-up -------------------------------------------------------
    # order as captured: PdIntelChangeState, PdItemSpawn(s), PdQuestUpdateMission, PdChangeLevel
    def _level_up_refill(self, why):
        """T1: a level-up fills HP / MP to the new maximum with a PdStatArchive [HP][MP] right after the level-up
        PdChangeLevel (L9 t 6365.4: 567 / 225 = that level's LevelInfo; character-stats.md). Max = Shared.stat_max()."""
        sh = self.sh
        hp, mp, how = sh.stat_max()
        if not hp or sh.death is not None:
            return
        sh.hp, sh.mp = hp, mp
        self.send('PdStatArchive', M.pd_stat_archive_hp_mp(self.p.player_id, hp=hp, mp=mp),
                  'gen(level-up refill L%d HP %d MP %d, %s; %s)' % (sh.level, hp, mp, how, why))

    # breakables (barrels): T1 (i1 dungeon 2/2, 513 appears 100/100) one hit -> PcZoRemove ~0.2 s later + the result of
    # BreakableTable b9 (pb /1,048,576: nothing / PiZoMoneyDrop / PiMonsterSpawn / PiItemDrop / PiItemWorldDrop); the barrel
    # comes back after its map file regenTime. Money = round(LevelDb ev x moneyDropEvMultiply 0.4) x moneyModRate_Breakable
    # 0.5, truncated (L1: 3 = T1 2/2).
    SANDBAG_HP = 999999

    def _break_hit(self, inst, arc):
        """a Dd hit on a breakable. BreakableTable b2 'breakable' = one hit; 'hardBreakable' with b3 (damage-measuring
        sandbags 14000077/78) = never breaks, shows the damage (K live: users saw numbers + hit sound on T1, not
        captured); other 'hardBreakable' (rock gates 14000037) do not break by attacks (opening rule UNKNOWN).
        Localhost: a damage record (as for monsters) is sent for every hit - T1 sent none for barrels (6/6), but the
        K client showed no hit / break effect without it (2026-10-05 user report)."""
        b = self.breakables.get(inst)
        if not b or not b['alive']:
            return
        row = W.breakable_row(b['world'].breakable_id) or {}
        if row.get('b2') == 'hardBreakable':
            if row.get('b3'):
                self.send('PdStatArchive', M.pd_stat_archive_hit(arc, self.SANDBAG_HP),
                          'gen(sandbag 0x%08X %d hit %d, never breaks)' % (inst, b['world'].breakable_id, M.dd_delta(arc)))
            else:
                self.log('c%d    hardBreakable 0x%08X %d %s: not broken by attacks' % (self.id, inst, b['world'].breakable_id, row.get('b0')))
            return
        # break effect / sound on the K client: missing with the T1 answer (PcZoRemove only) and also with an added
        # HP-0 damage record (K live 2026-10-05) -> on hold, T1 form kept
        self._break(inst)

    def _break(self, inst):
        b = self.breakables.get(inst)
        if not b or not b['alive']:
            return
        b['alive'] = False
        st, pid, gen = b['world'], self.p.player_id, self.zone_gen
        threading.Timer(0.2, self._break_done, (inst, st, gen)).start()

    def _break_done(self, inst, st, gen):
        if not self._alive_here(gen):
            return
        self.send('PcZoRemove', M.pc_zo_remove(inst), 'gen(breakable 0x%08X %d broken)' % (inst, st.breakable_id))
        outs = W.breakable_outcomes(st.breakable_id)
        x = self.sh.rng.random() * 1048576
        acts = []
        for pb, a in outs:
            x -= pb
            if x < 0:
                acts = a; break
        r = dict(world=st, reactor=st.breakable_id)
        for a in acts:
            if a.get('@') == 'PiZoMoneyDrop':
                money = int(PG.money_amount(1) * 0.5) if hasattr(PG, 'money_amount') else 3
                gi = self.sh.new_item_inst()
                self.sh.ground[gi] = dict(item=0, count=0, money=money)
                self.send('PdItemSpawn', M.pd_item_spawn(gi, 0, money, self.p.player_id, int(st.pos[0] * 4), int(st.pos[1] * 4), 0),
                          'gen(breakable money %d)' % money)
                self._ground_timers(gi)
            else:
                try:
                    self._action(inst, r, a)
                except (IndexError, TypeError, KeyError) as e:
                    self.log('c%d    breakable action %s failed: %s' % (self.id, a.get('@'), e))
        self.log('c%d    breakable 0x%08X %d: %s' % (self.id, inst, st.breakable_id, [a.get('@') for a in acts] or 'nothing'))
        if st.regen_ms:
            threading.Timer(st.regen_ms / 1000.0, self._break_back, (inst, st, gen)).start()

    def _break_back(self, inst, st, gen):
        b = getattr(self, 'breakables', {}).get(inst)
        if b and self._alive_here(gen):
            b['alive'] = True
            try:
                self.send('PdBreakableAppear', st.appear(), 'world(breakable 0x%08X back)' % inst)
            except OSError:
                pass

    # ---- instance dungeons (dungeon.py; analysis/world/features/dungeon.md) -------------------------------------
    def on_PqQueryDungeonStatus(self, body):
        import dungeon as D
        dun = struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else 0
        self.send('PrQueryDungeonStatus', D.pr_query_dungeon_status(dun), 'gen(dungeon %d status [N][0][0], T1 first-visit form)' % dun)

    def on_PuEnterDungeon(self, body):
        import dungeon as D
        portal, dun, flag = D.parse_enter(body)
        sh = self.sh
        if sh.death is not None:
            return
        wp = self.p.world.portal(portal)
        n = W.target_dungeon(wp.target_raw) if wp is not None else None
        if n is None:
            n = dun                                   # DunNormal id == MapDb group iN (i1 / i2: 2/2)
        mid = self.p.world.dungeon_by_group(n)
        if mid is None:
            self.log('c%d    PuEnterDungeon portal 0x%08X dungeon %s: no map for group i%s - not answered' % (self.id, portal or 0, dun, n)); return
        self._dungeon_enter(mid, dun, 'PuEnterDungeon portal 0x%08X dungeon %d flag %d' % (portal or 0, dun, flag or 0),
                            origin=int(getattr(self, 'cur_map', None) or sh.saved_map or 0))

    def _dungeon_enter(self, mid, dun, why, origin=None, fresh=True, pos=None):
        ms = self.p.world.new_dungeon(mid) if fresh else self.p.world.map(mid)
        if ms is None:
            return
        if fresh:
            self.dungeon = dict(map=mid, id=dun, layer=W.dungeon_parts(mid)[1], counts={}, cleared=False,
                                origin=origin if origin is not None else (self.dungeon or {}).get('origin'))
        if pos is None:
            pos, how = ms.start_pos()
            if pos is None:
                pos, how = ms.entry_pos()
        else:
            how = 'given'
        mz, how2 = self.p.build_move_zone(mid, pos=pos)
        if mz is None:
            self.log('c%d    %s -> map 0x%X: %s - not answered' % (self.id, why, mid, how2)); return
        mz = self._zone_field2(mz)
        self.move_zone, self.via_portal = mz, True
        for i in list(self.area_events):
            self._area_remove(i, 'map change')
        self.send('PdChaMoveZone', mz, 'gen(%s -> dungeon map 0x%X %s at %s %s)' % (why, mid, ms.key, [round(v, 2) for v in pos], how))
        self.sh.mark('DUNGEON_ENTER', self.id)

    def _dungeon_zone_ack(self, m):
        import dungeon as D
        dg = getattr(self, 'dungeon', None)
        if not W.is_dungeon(m):
            if dg is not None:
                self.dungeon = None
            return
        sh, pid = self.sh, self.p.player_id
        ms = self.p.world.map(int(m))
        row = self.p.world._rows.get(int(m)) or {}
        buff = (row.get('raw_attrs') or {}).get('mapBuffId')
        if buff and buff.isdigit():
            self.send('PdStatArchive', M.pd_stat_archive_buff(pid, 0x0E18AC, int(buff)), 'gen(map buff %s, MapDb mapBuffId)' % buff)
        if getattr(self, 'dungeon_revive', False):
            self.dungeon_revive = False
            self.send('PdStatArchive', M.pd_stat_archive_buff(pid, 0x0E1EA5, D.REVIVE_BUFF), 'gen(dungeon revive debuff 1023003, 60 s)')
            gen = self.zone_gen
            threading.Timer(60.0, lambda: self._alive_here(gen) and self.send(
                'PdStatArchive', M.pd_stat_archive_buff(pid, 0x0E1EA5, D.REVIVE_BUFF, on=False), 'gen(debuff 1023003 ends)')).start()
        if dg is None:                    # entered by relog / test warp: a fresh run
            self.dungeon = dg = dict(map=int(m), id=W.dungeon_parts(m)[0], layer=W.dungeon_parts(m)[1], counts={}, cleared=False, origin=None)
        ms_ = D.missions(dg['id'], dg['layer'])
        if ms_ and not dg['cleared']:
            self.send('PdDunNormalMissionProgressOnEnter', D.mission_enter([(dg['counts'].get(i, 0), g) for i, (_, _, g, _) in enumerate(ms_)]),
                      'gen(dungeon %d layer %d missions %s)' % (dg['id'], dg['layer'], [(t, i, g) for t, i, g, _ in ms_]))

    def _dungeon_kill(self, mid):
        import dungeon as D
        dg = getattr(self, 'dungeon', None)
        if not dg or dg['cleared'] or not W.is_dungeon(getattr(self, 'cur_map', None)):
            return
        ms_ = D.missions(dg['id'], dg['layer'])
        upd = []
        for idx, (t, target, goal, desc) in enumerate(ms_):
            if t == 'killMonster' and target == mid and dg['counts'].get(idx, 0) < goal:
                dg['counts'][idx] = dg['counts'].get(idx, 0) + 1
                upd.append((idx, dg['counts'][idx], goal, desc))
        if not upd:
            return
        done = ms_ and all(dg['counts'].get(i, 0) >= g for i, (t, _, g, _) in enumerate(ms_) if t == 'killMonster') and \
            all(t == 'killMonster' for t, _, _, _ in ms_)
        if done:
            self.send('PdDunNormalMissionProgressOnEnter', D.mission_enter([(dg['counts'].get(i, 0) - any(u[0] == i for u in upd), g) for i, (_, _, g, _) in enumerate(ms_)]),
                      'gen(dungeon mission state before the update, T1 order)')
        for idx, c, g, desc in upd:
            self.send('PdDunNormalMissionProgressOnUpdate', D.mission_update(idx, c, g), 'gen(dungeon mission %d %s %d/%d)' % (idx, desc, c, g))
        if done:
            self._dungeon_clear()

    def _dungeon_clear(self):
        import dungeon as D
        dg = self.dungeon
        dg['cleared'] = True
        diff = 1
        self.send('PdDungeonClear', D.dungeon_clear(dg['id'], dg['layer'], diff, 1), 'gen(dungeon %d clear)' % dg['id'])
        self.send('PdDungeonClear', D.dungeon_clear(dg['id'], dg['layer'], diff, 0), 'gen(dungeon %d clear, second form)' % dg['id'])
        self.send('PdDunNormalResult', D.dun_normal_result(), 'gen(dungeon result, T1 values - meaning UNKNOWN)')
        self.send('PdDungeonRankUpdate', D.dungeon_rank_update(), 'gen(dungeon rank, T1 value - meaning UNKNOWN)')
        # 'clear' goes to the map's reactors with a 'clear' trigger, except those another reactor of the map calls by
        # PiReactorCall (i1: the guide arrows 5010035 wait for the reward chest 15000039) - T1 9/9 at the clear,
        # arrows 5/5 only after the chest (LIKELY)
        called = set()
        for r in self.reactors.values():
            for v in (W.reactor_table().get(r['reactor']) or {}).get('b7') or []:
                if isinstance(v, dict) and v.get('@') == 'PiReactorCall' and len(v.get('v', [])) > 4:
                    called.add(v['v'][3])
        for rid in sorted({r['reactor'] for r in self.reactors.values()} - called):
            self.reactor_signal(rid, 'clear', 0)
        ms = self.p.world.map(dg['map'])
        # exit position: the reactor whose 'clear' state shows the exit-gate model (i1 '지붕 없는 동굴 출구' 5010037 =
        # T1 1/1). Other dungeons have no such reactor: position UNKNOWN -> next to the player (localhost choice).
        def gate_model(rid):
            b7 = (W.reactor_table().get(rid) or {}).get('b7') or []
            return 'clear' in b7 and any(isinstance(v, str) and 'outpotal' in v.lower() for v in b7)
        gate = next((r for r in ms.reactors.values() if gate_model(r.reactor_id)), None)
        if gate is not None:
            x, y, where = gate.pos[0], gate.pos[1], 'exit gate reactor %d' % gate.reactor_id
        else:
            px, py = self.player_pos or (0, 0)
            x, y, where = px / 4.0 + 1.5, py / 4.0, 'player position + 1.5 (exit position UNKNOWN)'
        self.dungeon_exit = D.EXIT_INST
        self.send('PdPortalAppear', D.exit_portal_appear(D.EXIT_INST, x, y), 'gen(dungeon exit portal at %.2f,%.2f, %s)' % (x, y, where))
        self.sh.mark('DUNGEON_CLEAR', self.id)

    def _dungeon_portal(self, inst):
        """exit portal of a cleared dungeon / map file portal to another dungeon layer ('iN:L'). True = handled."""
        dg = getattr(self, 'dungeon', None)
        cm = getattr(self, 'cur_map', None)
        if dg and inst == getattr(self, 'dungeon_exit', None):
            ms = self.p.world.map(dg['map'])
            dest = self.p.world.map_by_key(ms.rebirth_key) if ms and ms.rebirth_key else None
            if dest is None or not self.p.enterable(dest):
                self.log('c%d    dungeon exit: rebirthMapId %s not enterable - not answered' % (self.id, ms and ms.rebirth_key)); return True
            dm = self.p.world.map(dest)
            back = [pt for pt in dm.portals.values() if W.target_dungeon(pt.target_raw) == W.dungeon_parts(dg['map'])[0]]
            pos, how = (dm.near(back[0].pos), 'rule(near the dungeon entrance portal)') if back else dm.entry_pos()
            mz, _ = self.p.build_move_zone(dest, pos=pos)
            mz = self._zone_field2(mz)
            self.move_zone, self.via_portal = mz, True
            self.dungeon, self.dungeon_exit = None, None
            self.send('PdChaMoveZone', mz, 'gen(dungeon exit -> map %d %s at %s %s)' % (dest, ms.rebirth_key, [round(v, 2) for v in pos], how))
            self.sh.mark('DUNGEON_EXIT', self.id)
            return True
        wp = self.p.world.portal(inst)
        if wp is not None and W.target_dungeon(wp.target_raw) is not None and W.is_dungeon(cm):
            t = wp.target_raw.replace(' ', '')
            n = W.target_dungeon(t)
            layer = int(t.split(':')[1]) if ':' in t and t.split(':')[1].isdigit() else 1
            cands = [m for m in self.p.world._rows if W.is_dungeon(m) and W.dungeon_parts(m)[:2] == (n, layer)]
            if not cands:
                return False
            mid = self.sh.rng.choice(sorted(cands))       # variant: random among the MapDb variants (UNKNOWN rule)
            dm = self.p.world.new_dungeon(mid)
            prev = W.dungeon_parts(cm)[1]
            back = [pt for pt in dm.portals.values() if (pt.target_raw or '').replace(' ', '') == 'i%d:%d' % (n, prev)]
            pos = dm.near(back[0].pos) if back else None
            dg = getattr(self, 'dungeon', None) or dict(id=n, origin=None)
            self.dungeon = dict(map=mid, id=dg['id'], layer=layer, counts={}, cleared=False, origin=dg.get('origin'))
            self._dungeon_enter(mid, dg['id'], 'portal 0x%08X -> %s' % (inst, t), fresh=False, pos=pos)
            return True
        return False

    def _on_kill(self, tgt, mon):
        sh, pid = self.sh, self.p.player_id
        mid, lvl = mon['monster'], mon.get('level') or 1
        x, y = mon.get('pos') or (0, 0)            # settled at death (_mon_settle): interpolated position
        if getattr(self.args, 'drops', True):
            items = [it for it, q, rate in self.p.normal_drops.get(mid, []) if sh.rng.random() < rate]
            for q, it, rate in self.p.quest_drops.get(mid, []):
                if q in sh.quests and not self._mission_full(q, it) and sh.rng.random() < rate:
                    items.append(it)
            for it in items:
                inst = sh.new_item_inst()
                sh.ground[inst] = dict(item=it, count=1, money=0)
                self.send('PdItemSpawn', M.pd_item_spawn(inst, it, 0, pid, x, y), 'gen(drop %d at %d,%d from 0x%08X)' % (it, x, y, tgt))
                self._ground_timers(inst)
            rank = getattr(mon.get('world'), 'rank', 0) or 0
            # GameConstDb moneyDropProb_Veteran / _Chief 1.0 (always drops), moneyModRate 2 / 4
            money = PG.money_amount(lvl) if W.RANKS.get(rank) else PG.money_drop(lvl, sh.rng)
            money = int(money * W.rank_mod('money', rank))
            if money:
                inst = sh.new_item_inst()
                sh.ground[inst] = dict(item=0, count=0, money=money)
                self.send('PdItemSpawn', M.pd_item_spawn(inst, 0, money, pid, x, y), 'gen(drop money %d, monster L%d)' % (money, lvl))
                self._ground_timers(inst)
        for q, counts in list(sh.quests.items()):
            for idx, (kind, target, need) in enumerate(self.p.missions.get(q, [])):
                # kind 0 = kill this monster; kind 1 = kill any monster inside map <target> (T1 quest 3556: 20 kills in the
                # job training ground, one PdQuestUpdateMission per kill, 2026-10-04)
                hit = (kind == 0 and target == mid) or (kind == 1 and str(target) == str(getattr(self, 'cur_map', None)))
                if hit and idx < len(counts) and counts[idx] < (need or 0):
                    counts[idx] += 1
                    self.send('PdQuestUpdateMission', M.pd_quest_update_mission(q, idx, counts[idx] - 1, counts[idx]),
                              'gen(quest %d %s mission %d/%d)' % (q, 'kill' if kind == 0 else 'map-kill', counts[idx], need))
        self._dungeon_kill(mid)
        if not getattr(self.args, 'kill_exp', True):
            self.log('c%d    monster 0x%08X (%s) dead (EXP off)' % (self.id, tgt, mid))
            return
        gained, base = PG.mob_xp(lvl, sh.level)
        xm = W.rank_mod('xp', getattr(mon.get('world'), 'rank', 0) or 0)     # xpModRate_Veteran 2 / Chief 4
        gained, base = int(gained * xm), int(base * xm)
        with sh.lock:
            level, exp, up = PG.add_xp(sh.level, sh.player_exp, gained)
            sh.level, sh.player_exp = level, exp
            sp = sh.skill_points
        if up:
            self.send('PdChangeLevel', M.pd_change_level(exp, sh.vitality, gained, base, level=level, skill_points=sp),
                      'gen(kill EXP +%d (base %d, monster L%d) -> LEVEL UP L%d, exp %d/%s, SP %d)' % (gained, base, lvl, level, exp, PG.need_xp(level), sp))
            sh.mark('LEVEL_UP', self.id)
            self._level_up_refill('kill')
        else:
            self.send('PdChangeLevel', M.pd_change_level(exp, sh.vitality, gained, base),
                      'gen(kill EXP +%d (base %d, monster L%d vs L%d) -> %d/%s)' % (gained, base, lvl, level, exp, PG.need_xp(level)))

    def _mission_full(self, quest, item):
        """True when the quest's item mission for item already has enough IN THE BAGS. Ground items do not count:
        T1-1 quest 21 dropped 4 x 231002100 - the 2nd (inst 0x60009ce3) was never picked up and the real server kept
        dropping until 3 were in the bag (the earlier "bags + ground" rule stopped drops with one left on the ground)."""
        need = max([n or 0 for k, t, n in self.p.missions.get(quest, []) if k == 2 and t == item] or [0])
        return need and self.sh.inv.count_of(item) >= need

    def _item_missions(self, item):
        for q, counts in list(self.sh.quests.items()):
            for idx, (kind, target, need) in enumerate(self.p.missions.get(q, [])):
                if kind == 2 and target == item and idx < len(counts):
                    new = min(need or 0, self.sh.inv.count_of(item))
                    if new != counts[idx]:
                        self.send('PdQuestUpdateMission', M.pd_quest_update_mission(q, idx, counts[idx], new),
                                  'gen(quest %d item mission %d/%d)' % (q, new, need))
                        counts[idx] = new

    def _mirror_inventory(self, resp, what):
        """apply slot entries of a replayed answer (e.g. PrQuestAccept 20 -> 231002000 in 406) to the session bags."""
        try:
            for kind, slot, item, count in M.parse_inv_entries(resp):
                if kind == 3:
                    self.sh.inv.slots[slot] = [item, count]
                    self.log('c%d    %s: slot %d = %d x%d (mirrored into the session bags)' % (self.id, what, slot, item, count))
                elif kind == 5:
                    self.sh.inv.remove(slot, count)
                    self.log('c%d    %s: slot %d -%d (mirrored into the session bags)' % (self.id, what, slot, count))
        except Exception as e:
            self.log('c%d    %s: inventory entries not parsed (%s)' % (self.id, what, e))

    # ground item timers (T1-20261004-013539 / T1-20260929-221218, items nobody picked up): owner -> anyone
    # (PdItemOwnershipChange [inst][0][0][0]) after 111-156 s (13/13, batched - a periodic server sweep, LIKELY) and
    # PcZoRemove after 180.1-180.9 s (17/17). GameConstDb has no such constant. T3 server: 30 s / 60 s (not followed).
    GROUND_OWNER_S, GROUND_LIFE_S = 120.0, 180.0

    def _ground_timers(self, inst):
        gen = getattr(self, 'zone_gen', None)
        def free():
            if self._alive_here(gen) and inst in self.sh.ground:
                self.send('PdItemOwnershipChange', M.pd_item_ownership_change(inst), 'gen(ground 0x%08X: anyone may pick it up)' % inst)
        def expire():
            if self._alive_here(gen) and self.sh.ground.pop(inst, None) is not None:
                self.send('PcZoRemove', M.pc_zo_remove(inst), 'gen(ground 0x%08X expired after %d s)' % (inst, self.GROUND_LIFE_S))
        for delay, fn in ((self.GROUND_OWNER_S, free), (self.GROUND_LIFE_S, expire)):
            tm = threading.Timer(delay, fn)
            tm.daemon = True
            tm.start()

    # pickup (T1-1 x13): PqItemGet [u32 inst] -> PcZoRemove, PdStatArchive (slot / money entry), PrItemGet
    def on_PqItemGet(self, body):
        inst = struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else None
        g = self.sh.ground.pop(inst, None)
        if g is None:
            self.log('c%d    PqItemGet 0x%08X: no such item on the ground - not answered' % (self.id, inst or 0))
            return
        pid = self.p.player_id
        if g['money']:
            self.send('PcZoRemove', M.pc_zo_remove(inst), 'gen(pickup 0x%08X)' % inst)
            self.send('PdStatArchive', M.pd_stat_archive_inv(pid, [self.sh.inv.money_delta(g['money'])]), 'gen(money +%d)' % g['money'])
            self.send('PrItemGet', M.pr_item_get(pid, money=g['money']), 'gen(pickup money %d)' % g['money'])
        else:
            ents, added = self.sh.inv.add(g['item'], g['count'])
            if not added:
                self.sh.ground[inst] = g
                self.log('c%d    PqItemGet 0x%08X: bag for %d full - not answered' % (self.id, inst, g['item']))
                return
            self.send('PcZoRemove', M.pc_zo_remove(inst), 'gen(pickup 0x%08X)' % inst)
            self.send('PdStatArchive', M.pd_stat_archive_inv(pid, ents), 'gen(item %d -> bag)' % g['item'])
            self.send('PrItemGet', M.pr_item_get(pid, item=g['item']), 'gen(pickup item %d)' % g['item'])
            self._item_missions(g['item'])
        self.sh.mark('ITEM_GET', self.id)

    # reactors (T2 x6 gather): PuCharActivity_InteractWithReactor (cast, no answer) -> PqReactorTrigger [inst]
    # -> PrReactorTrigger, PdReactorRemovedNotify (reactors with a Death/Dying state), PdItemGet + slot entry for
    # PiItemGive (only while its PiQuestFilter quest is active), respawn after ReactorTable b1 ms (snapshot bytes).
    # NOT generated (packets UNKNOWN): PiBuffAttach / PiBuffAttachToZone buffs, PiZoneEffect, monster spawn / awake,
    # reactor state changes (Worked / Open ...), PiItemDrop.
    def on_PuCharActivity_InteractWithReactor(self, body):
        inst = struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else 0
        r = self.reactors.get(inst)
        self.log('c%d    InteractWithReactor 0x%08X (reactor %s) - cast, answered at PqReactorTrigger' % (self.id, inst, r and r['reactor']))

    def on_PqReactorTrigger(self, body):
        inst = struct.unpack_from('<I', body, 4)[0] if len(body) >= 8 else 0
        arg = struct.unpack_from('<I', body, 8)[0] if len(body) >= 12 else 0
        if getattr(self.args, 'reactor_engine', True) and self.reactor_interact(inst, arg):
            return                                # ReactorTable state machine (reactor_engine.py)
        r = self.reactors.get(inst)
        info = self.p.reactors.get(r['reactor']) if r else None
        pid = self.p.player_id
        self.send('PrReactorTrigger', M.pr_reactor_trigger(pid, inst),
                  'gen(reactor 0x%08X %s %s)' % (inst, r and r['reactor'], info and info['actions']))
        self.sh.mark('REACTOR', self.id)
        if not info:
            return
        if info['dies']:
            self.send('PdReactorRemovedNotify', M.pd_reactor_removed(inst), 'gen(reactor 0x%08X used)' % inst)
            if info['regen_ms']:
                threading.Timer(info['regen_ms'] / 1000.0, self._reactor_respawn, (inst, self.zone_gen)).start()
        for qf, item in info['gives']:
            if qf is not None and (qf not in self.sh.quests or self._mission_full(qf, item)):
                self.log('c%d    reactor 0x%08X gives %d only during quest %d - not active / mission complete' % (self.id, inst, item, qf))
                continue
            ents, added = self.sh.inv.add(item, 1)
            if not added:
                continue
            self.send('PdItemGet', M.pd_item_get(item), 'gen(reactor give %d)' % item)
            self.send('PdStatArchive', M.pd_stat_archive_inv(pid, ents), 'gen(item %d -> bag)' % item)
            self._item_missions(item)
        other = [a for a in info['actions'] if a not in ('PiQuestFilter', 'PiItemGive')]
        if other:
            self.log('c%d    reactor 0x%08X: actions %s not generated (packets UNKNOWN)' % (self.id, inst, other))

    def _reactor_respawn(self, inst, gen):
        r = self.reactors.get(inst)
        if r and self._alive_here(gen):
            try:
                if r.get('world') is not None:
                    self.send('PdReactorAppear', r['world'].appear(), 'world(reactor respawn 0x%08X, clock now)' % inst)
                else:
                    self.send('PdReactorAppear', r['appear'], 'fixture(reactor respawn 0x%08X, snapshot bytes)' % inst)
            except OSError:
                pass

    def _alive_here(self, gen):
        return not self.closed and gen == self.zone_gen

    def _remove(self, tgt, gen):
        if self._alive_here(gen):
            try:
                self.send('PcZoRemove', M.pc_zo_remove(tgt), 'gen(combat remove 0x%08X)' % tgt)
            except OSError:
                pass

    def _respawn(self, tgt, gen):
        mon = self.monsters.get(tgt)
        if mon and self._alive_here(gen):
            w = mon.get('world')
            if w is not None and W.SPAWN_RANKS and w.source.startswith('world'):
                # a respawn rolls its rank again (map file spawnVeteranPb / spawnChiefPb; localhost rule)
                w.rank = W.roll_rank(w.point, getattr(self.sh, 'rng', None) or random)
                w.max_hp = W.monster_max_hp(w.monster_id, w.level, w.rank) or w.max_hp
                mon['max_hp'] = w.max_hp
            mon['hp'] = mon['max_hp']
            with self.ai_lock:
                mon['pos'], mon['seg'], mon['state'] = mon.get('appear_pos'), None, 'idle'   # snapshot appear = position
            try:
                if mon.get('world') is not None:
                    self.send('PcMonsterAppear', mon['world'].appear(), 'world(RESPAWN after death 0x%08X after %d ms at its spawn position, full HP)' % (tgt, mon['regen_ms']))
                else:
                    self.send('PcMonsterAppear', mon['appear'], 'fixture(respawn 0x%08X after %d ms, snapshot appear bytes)' % (tgt, mon['regen_ms']))
                self.sh.mark('MONSTER_RESPAWN', self.id)
            except OSError:
                pass

    # emotion (T1-2, 1/1): PuChaEmotion [u32 e] -> PdChaEmotion [u64 (e << 32) | character id] (6, 1509 -> 0x6000005E5);
    # every field of the answer is explained by the request and the character id.
    # event space enter / leave (T1 72/72): PuChaEsNotify [f32 x, y, z][u8][u32 -1][u32 n][n x u32 space id] ->
    # PdChaEsNotify = the same tail [u32 -1][u32 n][ids] (e.g. 6010034 '[이벤트]에리프 레벨 이벤트 알림', in 1 / out 0).
    # NOT generated: what a space triggers on the server (T1: PdReactorChangeState 42 / PrReactorTrigger 22 right after
    # some notifications - EventSpaceTable rules UNKNOWN).
    def on_PuChaEsNotify(self, body):
        if len(body) < 29:
            return
        tail = body[17:]
        n = struct.unpack_from('<I', tail, 4)[0] if len(tail) >= 8 else 0
        ids = list(struct.unpack_from('<%dI' % n, tail, 8)) if n and len(tail) >= 8 + 4 * n else []
        self.send('PdChaEsNotify', wire.msg('PdChaEsNotify', tail), 'gen(event space %s: %s, T1 echo form)' % (
            'enter' if ids else 'leave', ids))
        self._regions_update(ids)

    # ---- event regions -> EventSpace scripts (analysis/world/features/region-debuff.md) ---------------------------------
    # PuChaEsNotify carries the full set the client is inside (enter n=1, leave n=0) -> diff with the last set; a new
    # region runs its EventSpaceTable enter script (b3), a left one its leave script (b4). Executed: PiBuffAttach /
    # PiBuffDetach on the character (v[3] = 2, the only target seen in damage areas). Scripts with a condition
    # (Pi*Check / Pi*Filter) and other actions are logged, not run (their server rules are not known).
    # T3 (1/1): enter -> echo + buff element ON in the same ms; leave -> echo, OFF 1.7 s later (T3 delay UNKNOWN, here
    # at once). Map change / revive: every region counts as left (the client reports again inside the new map;
    # original behaviour UNKNOWN). Death: the debuff stays, its ticks stop while dead.
    REGION_FIRST_TICK_S = 0.1     # T1 1040005: first tick 94 ms after the buff ON (5/5 attaches 26..100 ms), then b13

    def _regions_update(self, ids):
        old = getattr(self, 'regions_in', set())
        new = set(ids) | {k for k in old if isinstance(k, tuple)}          # reactor areas: server-decided, kept
        self.regions_in = new
        for rid in sorted(k for k in old - new if not isinstance(k, tuple)):
            self._region_script(rid, 'leave')
        for rid in sorted(k for k in new - old if not isinstance(k, tuple)):
            self._region_script(rid, 'enter')

    def _regions_clear(self, why):
        old = getattr(self, 'regions_in', set())
        self.regions_in = set()
        for rid in sorted(k for k in old if not isinstance(k, tuple)):
            self._region_script(rid, 'leave', why)
        for key in [k for k in old if isinstance(k, tuple)]:
            sc, name = getattr(self, 'space_keys', {}).get(key, (None, None))
            if sc:
                self._space_actions(key, sc, 'leave', name, why)

    def _region_buffs(self, rid):
        sc = (getattr(self, 'space_keys', {}).get(rid, (None,))[0] if isinstance(rid, tuple) else W.region_scripts(rid)) or {}
        return {a['v'][4] for a in sc.get('enter', []) if a.get('@') == 'PiBuffAttach' and len(a.get('v') or []) > 4}

    # reactor areas (reactor_engine.reactor_area) use the same EventSpace scripts with a key ('reactor', inst)
    def space_enter(self, key, sc, name):
        self.regions_in = getattr(self, 'regions_in', set()) | {key}
        self.space_keys = getattr(self, 'space_keys', {})
        self.space_keys[key] = (sc, name)
        self._space_actions(key, sc, 'enter', name)

    def space_leave(self, key, sc, name, why):
        self.regions_in = getattr(self, 'regions_in', set()) - {key}
        self._space_actions(key, sc, 'leave', name, why)

    def _region_script(self, rid, which, why=None):
        sc = W.region_scripts(rid)
        name = (W.region_row(rid) or {}).get('b1')
        if not sc:
            self.log('c%d    region %d %s: no EventSpace (RegionTable b4) - nothing to run' % (self.id, rid, which)); return
        self._space_actions(rid, sc, which, name, why)

    def _space_actions(self, rid, sc, which, name, why=None):
        acts = sc[which]
        cond = [a['@'] for a in acts if a['@'].endswith(('Check', 'Filter'))]
        if cond:
            self.log('c%d    region %s %s: EventSpace %d script has conditions %s - NOT run (rules UNKNOWN)' % (
                self.id, rid, which, sc['space'], cond)); return
        for a in acts:
            n, v = a['@'], a.get('v') or []
            if n == 'PiBuffAttach' and len(v) > 4 and v[3] == 2:
                self._region_buff_on(rid, v[4], name)
            elif n == 'PiBuffDetach' and len(v) > 4 and v[3] == 2:
                still = [r for r in self.regions_in if v[4] in self._region_buffs(r)]
                if still:
                    self.log('c%d    region %s %s: buff %d kept (still inside region %s)' % (self.id, rid, which, v[4], still)); continue
                self._buff_off(v[4], 'region %s %s (%s)' % (rid, why or which, name))
            else:
                self.log('c%d    region %s %s: EventSpace %d action %s %s not generated' % (self.id, rid, which, sc['space'], n, str(v)[:60]))

    def _region_buff_on(self, rid, buff, name):
        sh = self.sh
        group = (W.buff_row(buff) or {}).get('b1') or buff
        cur = getattr(sh, 'buffs', {}).get(group)
        if cur and cur['buff'] == buff and cur.get('region') in self.regions_in and cur.get('region') != rid:
            self.log('c%d    region %s: buff %d already on from region %s - not attached again' % (self.id, rid, buff, cur['region'])); return
        serial = self._buff_on(buff, 'region %s enter (%s)' % (rid, name))
        with sh.lock:
            if sh.buffs.get(group, {}).get('serial') == serial:
                sh.buffs[group]['region'] = rid
        bt = W.buff_tick(buff)
        if not bt:
            self.log('c%d    region %s buff %d: no flat HP/MP tick (BuffTable b21 %s) - icon only' % (
                self.id, rid, buff, (W.buff_row(buff) or {}).get('b21'))); return
        self.sh.mark('REGION_BUFF', self.id)
        self.log('c%d    region %s buff %d: %s %+d every %.1f s while inside' % (self.id, rid, buff, bt['stat'].upper(), bt['per_tick'], bt['tick_ms'] / 1000.0))
        self._region_ticks(rid, buff, serial, bt)

    def _region_ticks(self, rid, buff, serial, bt):
        pid, iv = self.p.player_id, bt['tick_ms'] / 1000.0
        rec = getattr(self.args, 'region_dot_record', 'on') == 'on'
        def run():
            delay = self.REGION_FIRST_TICK_S
            while True:
                time.sleep(delay)
                delay = iv
                if self.closed or not self._buff_alive(serial):
                    return
                if self.sh.death is not None:
                    continue
                amt, why = bt['per_tick'], 'region %s buff %d tick' % (rid, buff)
                try:
                    if bt['stat'] == 'hp' and amt < 0:
                        self._player_damage(-amt, why, (lambda hp, a=-amt: M.pd_stat_archive_dot_tick(pid, hp, a)) if rec else None)
                        continue
                    nhp, nmp = self._restore(amt if bt['stat'] == 'hp' else 0, amt if bt['stat'] == 'mp' else 0)
                    self.send('PdStatArchive', M.pd_stat_archive_hp_mp(pid, hp=nhp if bt['stat'] == 'hp' else None,
                                                                      mp=nmp if bt['stat'] == 'mp' else None), 'gen(%s)' % why, quiet=True)
                except OSError:
                    return
        threading.Thread(target=run, daemon=True).start()

    def _buff_off(self, buff, why):
        """end an active buff by id (PiBuffDetach): element OFF (T1 form, the expiry archive), forget it."""
        sh = self.sh
        with sh.lock:
            # by buff id (PiBuffDetach) or by the element serial (PuCharDetachBuff: the K client sends the serial of the
            # clicked element - the ride case sends the vehicle id, which is the ride element's serial)
            g = next((g for g, b in getattr(sh, 'buffs', {}).items() if b['buff'] == buff), None)
            if g is None:
                g = next((g for g, b in getattr(sh, 'buffs', {}).items() if b['serial'] == buff), None)
            b = sh.buffs.pop(g) if g is not None else None
        if not b:
            self.log('c%d    buff %d OFF (%s): not active' % (self.id, buff, why)); return False
        self.send('PdStatArchive', M.pd_stat_archive_buff(self.p.player_id, b['serial'], b['buff'], on=False),
                  'gen(buff %d serial %d OFF: %s)' % (b['buff'], b['serial'], why))
        return True

    # T1 10/10: PuRoomRecordScore [wstr ""] -> PdRoomRecordScore of 36 zero bytes (meaning UNKNOWN, constant)
    def on_PuRoomRecordScore(self, body):
        self.send('PdRoomRecordScore', wire.msg('PdRoomRecordScore', b'\0' * 36), 'fixture form(T1 10/10 all zero)')

    # title (훈장) change (T1 1/1): PuChangeTitle [u32 title] -> PdChangeLevel [mask byte11 0x08][u8 0][u32 title].
    # Title ownership / effects (BuffTable-like stat bonus, e.g. max MP +6) are NOT modelled - the client only offers
    # owned titles; the choice is kept in memory (not saved: the PrChaSelect field is UNKNOWN).
    def on_PuChangeTitle(self, body):
        if len(body) < 8:
            return
        title = struct.unpack_from('<I', body, 4)[0]
        m = bytearray(15); m[11] = 0x08
        self.send('PdChangeLevel', wire.msg('PdChangeLevel', bytes(m), wire.u8(0), wire.u32(title)), 'gen(title %d, T1 form)' % title)
        self.sh.title = title

    # client-side diagnostics: the original client reports its own errors as text (T1 e.g. 'Cannot find removing zo
    # (id=..)') - logged in full, never answered (T1 22/22 no answer)
    def on_PuDevLog(self, body):
        try:
            text = wire.Reader(body[4:]).wstr()
        except Exception:
            text = body[4:80].hex(' ')
        self.log('c%d    CLIENT DEVLOG: %s' % (self.id, text))

    # client logs / notifications the T1 server never answered (no S2C class follows them in any T1 capture)
    def _no_answer(self, body):
        pass
    on_PuLeaveLog_Position = on_PuLeaveLog_Stat = on_PuLeaveLog_Login = on_PuLeaveLog_SkillStat = _no_answer
    on_PuLeaveLog_UserCustom = on_PuNpcMapPosNotify = on_PuMapOpen = _no_answer
    on_PuCharActivity_Directing = on_PuCharActivity_Cancel = _no_answer
    # PuCharActivity_SkillPrecast [u64 skill][u32 n] (3 s cast bar of the travel receiver etc.; others see it as
    # PdUnitActivity_SkillPrecast - no other players on localhost) / PuCharActivity_UseItem [item] (T1 14/14 no answer)
    on_PuCharActivity_SkillPrecast = on_PuCharActivity_UseItem = _no_answer

    def on_PuChaEmotion(self, body):
        if len(body) < 8:
            return
        e = struct.unpack_from('<I', body, 4)[0]
        self.send('PdChaEmotion', wire.msg('PdChaEmotion', wire.u64((e << 32) | self.p.player_id)), 'gen(emotion %d, T1-2 form)' % e)
        self.sh.mark('EMOTION', self.id)

    # chat: T1 real server answers every PuChaSay [0, "", text] with PdChaSay [speaker id, 0, name, 0, text]
    # (6/6 captures). Other PuChaSay forms were never observed -> logged, not answered.
    # '/' commands never reach the server (T1-3: the client handles them locally or sends dedicated packets).
    def on_PuChaSay(self, body):
        try:
            f0, f1, text = M.parse_pu_cha_say(body)
        except ValueError as e:
            self.log('c%d    PuChaSay unparsable (%s): %s' % (self.id, e, body[4:40].hex(' '))); return
        if f0 != 0 or f1 != '':
            self.log('c%d    PuChaSay form not observed on the T1 server (f0=%d, f1 len %d) - not answered'
                     % (self.id, f0, len(f1))); return
        self.log('c%d    PuChaSay text %r' % (self.id, text))
        # '/...' is handled inside the client and never reaches the server -> '!콘솔' opens the GameConsole GUI
        if text.startswith('!') and self._chat_command(text):
            return
        cid, name = self.p.character()
        self.send('PdChaSay', M.pd_cha_say(cid, name, text), 'gen(chat echo, %d chars)' % len(text))
        self.sh.mark('CHAT', self.id)

    # ---- TEST tools (not real-server features) ---------------------------------------------------------------------
    # 2026-10-06 (user request): every '!' chat command was removed - test actions live in the GameConsole GUI only
    # (admin_server.py -> admin_service.GameAdmin). The one chat command left is '!콘솔' = open the GUI ('/' never
    # reaches the server). Answer lines are no longer sent to the game chat as '[서버]' (PdChaSay): they go to the
    # server log and back to the admin caller.
    WARP_TOWNS = AS.WARP_TOWNS          # kept for callers of the old attribute
    CONSOLE_COMMANDS = ('콘솔', 'console')

    def _say_server(self, line):
        cap = getattr(_ADMIN_CAPTURE, 'lines', None)
        if cap is not None:                  # admin channel call (GameConsole): return the line to the caller
            cap.append(line)
        self.log('c%d    ADMIN> %s' % (self.id, line))

    @property
    def admin(self):
        """GameAdmin (admin_service.py): the implementation behind the GameConsole GUI (admin_server.py)."""
        a = self.__dict__.get('_admin')
        if a is None:
            a = self.__dict__['_admin'] = AS.GameAdmin(self)
        return a

    def _chat_command(self, text):
        """'!콘솔' -> start the GameConsole GUI (one window; the server's admin port). Anything else -> False (the
        caller echoes it as ordinary chat)."""
        parts = text[1:].split(None, 1)
        if not parts or parts[0].lower() not in self.CONSOLE_COMMANDS:
            return False
        self._open_console()
        return True

    def _open_console(self):
        import subprocess
        sh = self.sh
        old = getattr(sh, 'console_proc', None)
        if old is not None and old.poll() is None:
            self.log('c%d    !콘솔: GameConsole already running (pid %d)' % (self.id, old.pid)); return
        port = getattr(self.args, 'admin_port', 3399)
        if not port:
            self.log('c%d    !콘솔: admin channel off (--admin-port 0) - GameConsole not started' % self.id); return
        root = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))
        cmd = [sys.executable, os.path.join(root, 'tools', 'local_server', 'game_console.py'), '--port', str(port)]
        try:
            sh.console_proc = subprocess.Popen(cmd, cwd=root)
            self.log('c%d    !콘솔: GameConsole started (pid %d, admin port %d)' % (self.id, sh.console_proc.pid, port))
        except OSError as e:
            self.log('c%d    !콘솔: GameConsole start failed: %s' % (self.id, e))

    # return to character select (Phase 6): T1-1 answers PqChaOut with PrChaOut [0]; the client then sends
    # PqChaList / PqUserPin2Check / PqChaSelect on the SAME game connection (handlers above are role-agnostic)
    # and moves to a new game connection after PdChaMoveServer.
    def on_PqChaOut(self, body):
        self.sh.save('return to character select')
        self.reply('PrChaOut'); self.sh.mark('CHA_OUT', self.id)

    def on_PqAchvInit(self, body):
        self.reply(self.p.entry_answers['PqAchvInit'])

    def on_PqEsaleQueryMySales(self, body):
        self.reply(self.p.entry_answers['PqEsaleQueryMySales'])


def accept_loop(srv, sh):
    while True:
        c, addr = srv.accept()
        threading.Thread(target=lambda c=c, addr=addr: Conn(c, addr, sh).run(), daemon=True).start()


def summary(sh):
    sh.log('--- milestones reached: %s' % (' -> '.join(sh.reached) or 'none'))
    extra = [m for m in EXTRA_MILESTONES if m in sh.reached]
    if extra:
        sh.log('    after entry: %s' % ' -> '.join(extra))
    base = [m for m in sh.reached if m in MILESTONES]
    last = base[-1] if base else None
    nxt = MILESTONES[MILESTONES.index(last) + 1] if last and last != MILESTONES[-1] else None
    if 'ZONE_ACK' in sh.reached:
        sh.log('RESULT: client acknowledged PdChaMoveZone (confirm the map on screen)')
    else:
        sh.log('RESULT: stopped after %s; next expected: %s' % (last, nxt or MILESTONES[0]))


def start(argv=None):
    """build the server and start one listener thread per port; returns the Shared state."""
    ap = argparse.ArgumentParser()
    ap.add_argument('--host', default='127.0.0.1')
    ap.add_argument('--port', type=int, default=3392)
    ap.add_argument('--public-host', default='127.0.0.1', help='address put into PrWorldSelect / PdChaMoveServer')
    ap.add_argument('--world-port', type=int, default=None, help='default: same as --port (T1 real-server layout)')
    ap.add_argument('--game-port', type=int, default=None, help='default: same as --port (T1 real-server layout)')
    ap.add_argument('--pin2', default='registered', choices=['registered', 'unregistered'])
    ap.add_argument('--entry-batch', default='none', choices=['none', 'state', 'zone'],
                    help="after PuChaMoveZoneAck: none | state (PdChangeLevel x2) | zone (T1-1 map snapshot)")
    ap.add_argument('--fixture', default=None)
    ap.add_argument('--appear-gen', default='npc,portal,reactor,monster',
                    help="comma list of appear kinds serialized from the world state (game data) instead of replayed "
                         "from the capture: npc, portal, reactor, monster | none (default: all four)")
    ap.add_argument('--uncaptured-maps', action='store_true',
                    help='test: allow entering maps without a captured snapshot (only the generated appears are sent)')
    ap.add_argument('--no-collision-log', dest='collision_log', action='store_false', default=True,
                    help='disable the collision diagnostics log (PuChaPosNotify positions + entering a prop $block)')
    ap.add_argument('--pos-log-interval', type=float, default=1.0, help='seconds between POS log lines')
    ap.add_argument('--idle-state-on-return', action='store_true',
                    help='send PdIntelChangeState 2 (idle) when a leashed monster reaches its spawn (T2 4/4, T1 1/1 use '
                         'state 2 before idle moves; no capture of the T1 server after a finished return)')
    ap.add_argument('--spawn-rule', default='roll', choices=['roll', 'one'],
                    help='monster count of maps WITHOUT a capture: roll = T1 server (spawnNumberNPb per point), '
                         'one = T2 server (one per point)')
    ap.add_argument('--ai-log', action='store_true',
                    help='monster AI diagnostics: every idle move / chase with positions, distance and collision walls crossed')
    ap.add_argument('--no-monster-collision', dest='monster_collision', action='store_false', default=True,
                    help='do not keep monsters out of collision walls (default: every monster move follows the '
                         'collide-and-slide path of tools/collision/world.py; the client has no monster collision)')
    ap.add_argument('--player-collision', default='log', choices=['log', 'off'],
                    help="check the client's own moves against the collision world and log moves through walls "
                         "(default log; never corrects - the original client collides itself)")
    ap.add_argument('--wander-avoid-walls', action='store_true',
                    help='EXPERIMENT: idle wander picks measured offsets whose straight path crosses no collision wall')
    ap.add_argument('--admin-port', type=int, default=3399,
                    help='GameConsole GUI admin channel on 127.0.0.1 (tools/local_server/game_console.py); 0 = off')
    ap.add_argument('--heal-record', default='on', choices=['on', 'off'],
                    help='potions: heal result record 0x43/0x45 before the cast (T3 form, LIKELY the effect trigger); off = T1 form')
    ap.add_argument('--aggro-range', type=float, default=None,
                    help='unprovoked detection radius in WORLD units (default 5 = user choice 2026-10-07; free-server medians 7-9, see analysis/world/aggro/distance-report.md)')
    ap.add_argument('--aggro-max', type=int, default=None,
                    help='sight-aggroed monsters chasing at once (default 2; one new monster per check, the nearest). Hit aggro is not limited')
    ap.add_argument('--pack-aggro', choices=['on', 'off'], default='on',
                    help='monsters of one spawn point turn together when one is hit / notices the player (T3 2/2)')
    ap.add_argument('--aggro-level-gap', type=int, default=None,
                    help='monsters this many levels below the player notice only within --aggro-low-range (default 10; 0 = off)')
    ap.add_argument('--aggro-low-range', type=float, default=None,
                    help='detection radius in WORLD units for monsters --aggro-level-gap below the player (default 1.0)')
    ap.add_argument('--leash-range', type=float, default=None,
                    help='chase release distance player-monster in WORLD units (default 20 = 80 packet units; T1 non-death releases 17.6-26.5)')
    ap.add_argument('--zone-buffs', choices=['movezone', 'ack'], default='movezone',
                    help='active buffs / ride on a zone change: movezone = inside PdChaMoveZone (T3 form, no flicker), '
                         'ack = re-sent after the zone ack (T1 form, visible dismount / remount)')
    ap.add_argument('--monster-ranks', choices=['on', 'off'], default='on',
                    help='world-rolled monsters roll veteran (rank 2) / chief (rank 3) from the map file spawnVeteranPb / '
                         'spawnChiefPb; HP / damage / EXP / money x GameConstDb rates')
    ap.add_argument('--bag-size', type=int, default=48,
                    help='slots per bag tab (T1 template 24; the K bag window scrolls, 6 per row). 48 = scrollable')
    ap.add_argument('--planet-buff', choices=['spring', 'entry'], default='spring',
                    help="my-planet star blessing (PlanetDb bonusBuffId): spring = when filling the spring (user's original "
                         "memory), entry = on entering (T1 free server)")
    ap.add_argument('--chase-collision', choices=['off', 'on'], default='off',
                    help='server collision of chasing monsters (off = like the client: straight homing, no teleport-back)')
    ap.add_argument('--next-buff', choices=['on', 'off'], default='on',
                    help='BuffTable b18/b19 follow-up buffs (food 15 s -> 30 min effect, 절대 보호 after-effect at the same '
                         'level): off = none (before 2026-10-11)')
    ap.add_argument('--fp', choices=['on', 'off'], default='on',
                    help='rogue bubbles: on = SrDamage fpGain on hits, cost type 16 on use, StatArchive bit 3 (K static; '
                         'analysis/reports/t3-static-verification.md 6), off = never sent (before 2026-10-11)')
    ap.add_argument('--damage-model', choices=['original', 't1fit'], default='original',
                    help='monster -> player damage: original = the client hit function 0xa030f0 (level difference 5 %% per level, '
                         'defence / (27 L + 150)); t1fit = the T1 free-server fit used before 2026-10-07')
    ap.add_argument('--reactor-auto', choices=['safe', 'all', 'off'], default='safe',
                    help='reactors with a state-0 timer run by themselves: safe = chains without world / player actions (geysers, traps), all = every chain (spawners: rules UNKNOWN), off = only after an interaction (before 2026-10-07)')
    ap.add_argument('--region-dot-record', default='on', choices=['on', 'off'],
                    help='area debuff ticks (EventSpace PiBuffAttach): on = HP + T1 no-source tick record (41 B), off = HP only (A/B test)')
    ap.add_argument('--heal-t2-cast', action='store_true',
                    help='EXPERIMENT: potions also get the T2 item-form PdSkillCast (byte12 0x04) - effect test')
    ap.add_argument('--skillcast-pos', default='zero', choices=['zero', 'caster'],
                    help='PdSkillCast position field of the player own casts: zero = T1 form, caster = T2 form (player position)')
    ap.add_argument('--chase-model', default='homing', choices=['homing', 'segment'],
                    help='monster chase position model: homing = the original client (target live position, stop at '
                         'range, Approach re-sent every 1.0 s; K/T1 CzIntel::setMoveTo); segment = before 2026-10-05 '
                         '(fixed segment to the player position, re-sent every 1.8 s)')
    ap.add_argument('--ai-resync-on-hit', action='store_true',
                    help='EXPERIMENT: when the player hits a monster the server places far away, move it next to the attacker')
    ap.add_argument('--start-map', type=int, default=None,
                    help='test: enter this map on the next game-server entry instead of the saved map '
                         '(an uncaptured map needs --uncaptured-maps)')
    ap.add_argument('--timeout', type=int, default=300)
    ap.add_argument('--log-name', default=None)
    # monster AI: server-owned positions, measured idle wander, chase on hit
    ap.add_argument('--no-monster-attack', dest='monster_attack', action='store_false', default=True,
                    help='monsters chase but never attack (monster attacks: fitted damage model, analysis/world/features/monster-attack.md)')
    ap.add_argument('--no-monster-move', dest='monster_move', action='store_false',
                    help='disable monster AI (idle wander + chase) (default: enabled)')
    ap.add_argument('--monster-move', dest='monster_move', action='store_true', default=True, help=argparse.SUPPRESS)
    ap.add_argument('--no-drops', dest='drops', action='store_false', default=True,
                    help='disable generated monster drops (Monster Catalog b31 / quest drops, money)')
    ap.add_argument('--no-kill-exp', dest='kill_exp', action='store_false',
                    help='disable EXP gain on monster kill (default: enabled)')
    ap.add_argument('--kill-exp', dest='kill_exp', action='store_true', default=True, help=argparse.SUPPRESS)
    ap.add_argument('--no-portal-general', dest='portal_general', action='store_false',
                    help='disable generalized (uncaptured) portal routing via map-portal-links (default: enabled)')
    ap.add_argument('--portal-general', dest='portal_general', action='store_true', default=True, help=argparse.SUPPRESS)
    ap.add_argument('--country', type=int, default=209,
                    help='PcFirstMessage +0x12 country byte. 209 (0xd1) = T1/T2 value (T1 exe ignores it, T2 capture). '
                         'The Korean client compares it with its own country byte (korean-client-static-flow.md §5-2): '
                         'candidate 118 (0x76, Korean code page 949) is LIKELY, not confirmed')
    # test-only stat overrides (value-match; see stat_patch.py). CLI values plus optional JSON file.
    ap.add_argument('--stat-config', default=os.path.join(HERE, 'stat_override.json'),
                    help='JSON with {"rules":[...]} value overrides (used if it exists)')
    ap.add_argument('--exp-set', type=int, default=None, help='new accumulated EXP (find defaults to --exp-find)')
    ap.add_argument('--exp-find', type=int, default=335, help='current accumulated EXP in the replay (T1-1 char 899 = 335)')
    ap.add_argument('--marble-set', type=int, default=None, help='new marble; requires --marble-find (current on-screen marble)')
    ap.add_argument('--marble-find', type=int, default=None, help='current marble value to locate (read off screen)')
    ap.add_argument('--movespeed-set', type=float, default=None, help='new move-speed (float); requires --movespeed-find')
    ap.add_argument('--movespeed-find', type=float, default=None, help='current move-speed value to locate (float)')
    ap.add_argument('--durability-loss', default='gameconst', choices=['gameconst', 'off'],
                    help='gameconst: each answered hit rolls GameConstDb durabilityLossChanceAtk -> mainHand -1 '
                         '(rule LIKELY by name, item choice UNKNOWN); off: never')
    ap.add_argument('--durability-loss-scale', type=float, default=1.0, help='test-only multiplier of the loss chances')
    ap.add_argument('--dur-set', default=None, help='test-only start durabilities, e.g. 16=20,9=25 (announced at zone entry)')
    ap.add_argument('--save-dir', default=None, help='character saves (default tools/local_server/saves)')
    ap.add_argument('--no-save', action='store_true', help='do not read or write character saves (template character)')
    ap.add_argument('--autosave-s', type=float, default=5.0, help='autosave period in seconds (written only if changed)')
    args = ap.parse_args(argv)
    W.SPAWN_RANKS = args.monster_ranks == 'on'
    args.dur_set ={int(k): int(v) for k, v in (x.split('=') for x in args.dur_set.split(','))} if args.dur_set else {}
    cli = {}
    if args.exp_set is not None:
        cli['exp'] = {'find': args.exp_find, 'size': 4, 'set': args.exp_set,
                      'classes': ['PrChaSelect', 'PdChangeLevel', 'PdStatArchive']}
    if args.marble_set is not None and args.marble_find is not None:
        cli['marble'] = {'find': args.marble_find, 'size': 4, 'set': args.marble_set}
    if args.movespeed_set is not None and args.movespeed_find is not None:
        cli['movespeed'] = {'find': args.movespeed_find, 'type': 'f32', 'set': args.movespeed_set}
    cfg = stat_patch.load_config(args.stat_config, cli)
    args.stat_cfg = cfg if cfg.get('rules') else None
    os.makedirs(LOGDIR, exist_ok=True)
    log = Log(os.path.join(LOGDIR, args.log_name or time.strftime('ep-%Y%m%d-%H%M%S.log')))
    gen = tuple(x for x in args.appear_gen.split(',') if x and x != 'none')
    prof = ProfileT1(**({'path': args.fixture} if args.fixture else {}), pin2=args.pin2, entry_batch=args.entry_batch,
                     appear_gen=gen, uncaptured_maps=args.uncaptured_maps, spawn_rule=args.spawn_rule)
    sh = Shared(args, prof, log)
    log('EP server (T1 real-server flow), profile %s (%s, events sha256 %s...), pin2=%s, entry-batch=%s'
        % (prof.name, prof.fx.source, (prof.fx.events_sha256 or '')[:12], args.pin2, args.entry_batch))
    log('WORLD: appear generated from game data: %s; uncaptured maps %s; start map %s'
        % (', '.join(gen) or 'none', 'ENABLED (test)' if args.uncaptured_maps else 'off', args.start_map))
    if args.stat_cfg:
        log('STAT OVERRIDE (test-only): ' + ', '.join(
            '%s %s->%s' % (r.get('name'), r.get('find'), r.get('set')) for r in args.stat_cfg['rules'] if r.get('find') is not None))
    try:            # A-0: read-only Catalog validation of the fixtures - log only, never changes answers or fixtures
        import catalog_source
        catalog_source.startup_check(log, prof)
    except Exception as e:
        log('CATALOG VALIDATION not run: %s: %s (server behaviour unaffected)' % (type(e).__name__, e))
    for p in sorted({args.port, args.world_port or args.port, args.game_port or args.port}):
        srv = socket.socket()
        if hasattr(socket, 'SO_EXCLUSIVEADDRUSE'):   # Windows: a second server on the same port must fail, not share it
            srv.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        else:
            srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        srv.bind((args.host, p)); srv.listen(8)
        log('listening on %s:%d' % (args.host, p))
        threading.Thread(target=accept_loop, args=(srv, sh), daemon=True).start()
    return sh


def main(argv=None):
    sh = start(argv)
    if getattr(sh.args, 'admin_port', 0):         # GameConsole GUI channel (admin_server.py, TEST ONLY, 127.0.0.1);
        try:                                      # only for a real server run (not the selftest's start() calls)
            import admin_server
            admin_server.start(sh, sh.args.admin_port, ep_module=sys.modules[__name__])
        except OSError as e:
            sh.log('admin channel NOT started on port %d: %s (game server unaffected)' % (sh.args.admin_port, e))
    sh.log('waiting for GameClient.exe ... (Ctrl+C to stop)')
    try:
        while True:
            time.sleep(0.5)
    except KeyboardInterrupt:
        sh.log('server stopped by user')
    finally:
        sh.save('server stop')
        summary(sh)


if __name__ == '__main__':
    main()
