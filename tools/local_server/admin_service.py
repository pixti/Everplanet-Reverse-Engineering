"""GameAdmin - the ONE implementation of the localhost test / developer commands (TEST ONLY, not real-server features).

Callers:
  console  GameConsole GUI      admin_server (127.0.0.1:3399 JSON lines) -> GameAdmin.warp(260)
  selftest ep_selftest part31
The '!' chat commands were removed 2026-10-06 (user request); the only chat command left is '!콘솔' (opens the GUI).

Every method answers with text lines (Conn._say_server): returned to the admin caller and written to the server log -
no longer sent to the game chat as '[서버]' lines (2026-10-06, user request).
Moved here unchanged from ep_server.Conn (2026-10-05): warp, position, exp, marble, damage / die, heal, item, state.
New (2026-10-05, reuse of existing server functions only): spawn_monster (world_state.MonsterState + the zone monster
record + AI), aggro_nearest (Conn._ai_alert), unstuck (= warp to the current map), planet_enter (Conn.on_PuPlanetEnter),
status (read-only snapshot for the GUI).
"""
import struct, threading, time
import messages as M
import world_state as W
import progression as PG
import inventory as INV
import wire

WARP_TOWNS = {'에버그린': 259, '이타카': 513, '리버런': 769, '아스마라': 1025, '노바루나': 1298, '라비네': 1554,
              '아리온': 1796, '로돈': 2049}
TEST_MONSTER_BASE = 0x50F00000        # test-spawned monsters (T1 summoned monsters used 0x50xxxxxx: LIKELY safe range)


class GameAdmin:
    def __init__(self, conn):
        self.c = conn

    # ---- helpers ------------------------------------------------------------------------------------------------
    @property
    def sh(self):
        return self.c.sh

    def say(self, line):
        self.c._say_server(line)

    @staticmethod
    def resolve_map(arg):
        """town name or map number -> map id or None (the '!이동' rule)."""
        arg = (arg or '').strip()
        if arg in WARP_TOWNS:
            return WARP_TOWNS[arg]
        return int(arg) if arg.isdigit() else None

    # ---- moves --------------------------------------------------------------------------------------------------
    def warp(self, dest, pos=None, label=None):
        """the same server-built PdChaMoveZone a portal move gets (portal form, field2 = zone tick), arriving at the
        map's world entry position (MapState.entry_pos) or at pos (x, y, z world units). Uncaptured maps need
        --uncaptured-maps. -> True if the move was sent."""
        c = self.c
        label = label if label is not None else str(dest if dest is not None else '')
        if self.sh.death is not None:
            self.say('사망 상태에서는 이동할 수 없습니다 (부활 창에서 선택하세요)'); return False
        if dest is not None and c.p.world.has_map(dest) and not c.p.enterable(dest):
            c.log('c%d    warp %r: map %d has no snapshot (--uncaptured-maps off)' % (c.id, label, dest))
            self.say('맵 %d 은(는) 캡처가 없어 서버를 --uncaptured-maps 로 실행해야 이동할 수 있습니다' % dest); return False
        if dest is None or not c.p.world.has_map(dest) or not c.p.enterable(dest):
            c.log('c%d    warp %r: unknown or not enterable map (uncaptured maps need --uncaptured-maps)' % (c.id, label))
            self.say("이동할 수 없는 맵 '%s'" % label if label else '이동할 마을 이름이나 맵 번호를 입력하세요')
            self.say('마을: ' + ' '.join('%s(%d)' % kv for kv in WARP_TOWNS.items())); return False
        ms = c.p.world.map(dest)
        p, how = ms.entry_pos() if ms else (None, 'no map state')
        if pos:
            p, how = tuple(pos), 'given position'
        mz, how2 = c.p.build_move_zone(dest, pos=p) if p else c.p.build_move_zone(dest)
        if mz is None:
            c.log('c%d    warp -> %d: %s' % (c.id, dest, how2))
            self.say('맵 %d 로 이동할 수 없습니다 (%s)' % (dest, how2)); return False
        mz = c._zone_field2(mz)
        c.move_zone, c.via_portal = mz, True
        for inst in list(c.area_events):
            c._area_remove(inst, 'map change')
        x, y, z = struct.unpack_from('<3f', mz, 36)
        self.say('맵 %d %s 로 이동합니다' % (dest, ms.name if ms else ''))
        c.send('PdChaMoveZone', mz, 'warp(test command, map %s -> %d %s, arrive %.2f,%.2f,%.2f %s)' % (
            getattr(c, 'cur_map', None), dest, ms.name if ms else '', x, y, z, how if p else how2))
        self.sh.mark('PORTAL_MOVE', c.id)
        return True

    def unstuck(self, where='entry'):
        """'끼인 위치': warp inside the current map to its entry position ('entry', the !이동 rule) or to the map file
        '#start' dummy ('start', the town revive rule)."""
        m = getattr(self.c, 'cur_map', None)
        if m is None:
            self.say('현재 맵을 모릅니다 (맵 진입 전)'); return False
        m = int(m)
        if where == 'start':
            ms = self.c.p.world.map(m)
            pos, how = ms.start_pos() if ms else (None, 'no map')
            if pos is None:
                self.say('맵 %d: #start 없음 (%s)' % (m, how)); return False
            return self.warp(m, pos)
        return self.warp(m)

    def position(self):
        c = self.c
        m, (x, y) = getattr(c, 'cur_map', None), (self.sh.saved_pos or (0.0, 0.0))[:2]    # world units
        ms = c.p.world.map(int(m)) if m else None
        self.say('맵 %s %s  위치 (%.1f, %.1f)' % (m, ms.name if ms else '', x, y))
        return dict(map=m, x=x, y=y)

    # ---- character values ---------------------------------------------------------------------------------------
    def add_exp(self, amount=None, percent=None):
        """amount EXP, or percent % of this level's requirement (100 % = one level up); the same PdChangeLevel a kill
        sends (levels carried over by progression.add_xp). Neither -> show the current EXP."""
        c, sh = self.c, self.sh
        need = PG.need_xp(sh.level)
        if amount is None and percent is None:
            self.say('L%d 경험치 %d / %s' % (sh.level, sh.player_exp, need)); return None
        gained = int(round(float(percent) * need / 100.0)) if percent is not None and need else int(amount or 0)
        if gained <= 0 or not need:
            self.say('줄 수 있는 경험치가 아닙니다 (%s)' % (('%g%%' % percent) if percent is not None else amount)); return None
        if gained > 0x7fffffff:          # PdChangeLevel granted / base = vint of an i32 (2026-10-03: 24,444,444,444 broke it)
            self.say('경험치는 한 번에 %d 까지 줄 수 있습니다' % 0x7fffffff); return None
        with sh.lock:
            level, exp, up = PG.add_xp(sh.level, sh.player_exp, gained)
            sp = sh.skill_points
            # build first, commit after: a packet that cannot be built leaves the character unchanged
            pkt = (M.pd_change_level(exp, sh.vitality, gained, gained, level=level, skill_points=sp) if up
                   else M.pd_change_level(exp, sh.vitality, gained, gained))
            sh.level, sh.player_exp = level, exp
        c.send('PdChangeLevel', pkt, 'gen(test command EXP +%d -> %s L%d, exp %d/%s)' % (
            gained, 'LEVEL UP' if up else '', level, exp, PG.need_xp(level)))
        if up:
            sh.mark('LEVEL_UP', c.id)
            c._level_up_refill('test command')
        self.say('경험치 +%d -> L%d %d / %s%s' % (gained, level, exp, PG.need_xp(level), ' (레벨업 %d)' % up if up else ''))
        return gained

    def add_marble(self, n=None):
        """n marble (negative = take): the money entry of the pickup PdStatArchive (inventory kind 1)."""
        inv = self.sh.inv
        if not n:
            self.say('마블 %d' % inv.money); return inv.money
        self.c.send('PdStatArchive', M.pd_stat_archive_inv(self.c.p.player_id, [inv.money_delta(n)]), 'gen(test command money %+d)' % n)
        self.say('마블 %+d -> %d' % (n, inv.money))
        return inv.money

    def damage(self, n):
        """n HP (test stand-in for monster attacks, whose damage formula is UNKNOWN); HP 0 = field death exactly like a
        real one (_player_damage)."""
        if n <= 0:
            self.say('피해량은 1 이상이어야 합니다'); return False
        if self.sh.death is not None:
            self.say('이미 사망 상태입니다 (부활 창에서 선택하세요)'); return False
        self.c._player_damage(n, 'test command !피해 %d' % n)
        self.say('HP -%d -> %d / %s%s' % (n, self.sh.hp, self.sh.stat_max()[0] or '?', ' (사망)' if self.sh.death else ''))
        return True

    def die(self):
        return self.damage(self.sh.hp if self.sh.hp > 0 else 1)

    def heal(self):
        mhp, mmp, _ = self.sh.stat_max()
        if self.sh.death is not None:
            self.say('사망 상태입니다'); return False
        self.sh.hp, self.sh.mp = mhp, mmp
        self.c.send('PdStatArchive', M.pd_stat_archive_hp_mp(self.c.p.player_id, hp=mhp, mp=mmp), 'gen(test command full HP/MP)')
        self.say('HP/MP %d/%d' % (mhp, mmp))
        return True

    def set_hp_mp(self, hp=None, mp=None):
        """TEST: set HP and/or MP to a value (potion tests). HP 1..max (0 -> use die()), MP 0..max; the same HP/MP-only
        PdStatArchive a heal / regen tick sends (T1 form). Max = Shared.stat_max (client LevelInfo when reported)."""
        sh, c = self.sh, self.c
        if sh.death is not None:
            self.say('사망 상태입니다 (부활 창에서 선택하세요)'); return False
        mhp, mmp, _ = sh.stat_max()
        if hp is None and mp is None:
            self.say('HP 또는 MP 값을 입력하세요'); return False
        with sh.lock:
            if hp is not None:
                sh.hp = max(1, min(int(hp), mhp or int(hp)))
            if mp is not None:
                sh.mp = max(0, min(int(mp), mmp or int(mp)))
            nhp, nmp = sh.hp, sh.mp
        c.send('PdStatArchive', M.pd_stat_archive_hp_mp(c.p.player_id, hp=nhp if hp is not None else None,
                                                        mp=nmp if mp is not None else None), 'gen(test set HP/MP)')
        self.say('HP %d / %s  MP %d / %s' % (nhp, mhp or '?', nmp, mmp or '?'))
        return dict(hp=nhp, mp=nmp, max_hp=mhp, max_mp=mmp)

    def give_item(self, item, n=1):
        """put items into the bags (same inventory entries as a pickup)."""
        if item not in INV.item_info() or n <= 0:
            self.say('아이템 %s 없음 (Item Catalog 밖)' % item); return 0
        ents, got = self.sh.inv.add(item, n)
        if not ents:
            self.say('가방에 자리가 없습니다'); return 0
        self.c.send('PdStatArchive', M.pd_stat_archive_inv(self.c.p.player_id, ents), 'gen(test command item %d x%d)' % (item, got))
        self.say('아이템 %d x%d' % (item, got))
        return got

    def state(self):
        sh = self.sh
        mhp, mmp, how = sh.stat_max()
        self.say('HP %d / %s  MP %d / %s  L%d EXP %d%s' % (
            sh.hp, mhp or '?', sh.mp, mmp or '?', sh.level, sh.player_exp, '  [사망]' if sh.death else ''))
        self.say('최대치 출처: %s' % ('클라 보고' if how.startswith('client') else '서버 공식 (장비·버프 미반영)'))
        dur = ['%d:%d/%d' % ((s,) + sh.inv.durability(s)) for s in range(30) if sh.inv.durability(s)]
        self.say('내구도 ' + (' '.join(dur) if dur else '없음'))

    def save(self):
        self.sh.save('game console')
        self.say('저장했습니다')
        return True

    # ---- monsters (new 2026-10-05: existing builders only) -----------------------------------------------------
    def spawn_monster(self, monster_id, level=None, count=1, pos=None):
        """TEST spawn: world_state.MonsterState (max HP = the CombatStatPresetDb formula) -> PcMonsterAppear + a zone
        monster record like zone_monsters() builds, so combat / drops / EXP / AI treat it as any other monster. No
        respawn (regen None). pos = (x, y) world units, default the player position. Instance ids TEST_MONSTER_BASE+.
        T1 has no server-side spawn command: the appear form is the CONFIRMED one, the spawn itself is a test tool."""
        c, sh = self.c, self.sh
        if getattr(c, 'cur_map', None) is None:
            self.say('맵 진입 후 사용하세요'); return []
        mt = W.combat_tables()[3]
        if monster_id not in mt:
            self.say('몬스터 %s 없음 (MonsterTable 밖)' % monster_id); return []
        if level is None:
            b27 = (mt.get(monster_id) or {}).get('b27')
            level = int(b27) if isinstance(b27, int) and b27 > 0 else 1
        if pos is None:
            if c.player_pos is None:
                self.say('플레이어 위치를 아직 모릅니다 (한 번 움직이세요)'); return []
            x4, y4 = c.player_pos
        else:
            x4, y4 = pos[0] * 4.0, pos[1] * 4.0
        walk, run = c.p.monster_speed.get(monster_id, (None, None))
        made = []
        for k in range(max(1, min(int(count), 30))):
            with sh.lock:
                sh.test_monster = getattr(sh, 'test_monster', 0) + 1
                inst = TEST_MONSTER_BASE + sh.test_monster
            ox, oy = (k % 5) * 6 - 12, (k // 5) * 6        # small grid around the spot (packet units)
            st = W.MonsterState(inst, monster_id, level, x4 + ox, y4 + oy)
            if not st.max_hp:
                self.say('몬스터 %d L%d: 최대 HP 공식 밖 (레벨 범위)' % (monster_id, level)); break
            mon = dict(monster=monster_id, hp=st.max_hp, max_hp=st.max_hp, regen_ms=None, appear=st.appear(), world=st,
                       level=level, appear_pos=(st.x4, st.y4), pos=(st.x4, st.y4), home=(st.x4, st.y4),
                       home_src='test spawn', idle_type=None, walk=walk, run=run,
                       aggressive=monster_id in c.p.monster_aggressive, state='idle', seg=None)
            c.monsters[inst] = mon
            c.send('PcMonsterAppear', mon['appear'], 'gen(test spawn 0x%08X monster %d L%d HP %d at %d,%d)' % (
                inst, monster_id, level, st.max_hp, st.x4, st.y4))
            made.append(inst)
        if made:
            self.say('몬스터 %d L%d x%d 생성' % (monster_id, level, len(made)))
        return made

    def aggro_nearest(self):
        """turn the nearest living monster on the player (the hit / sight path Conn._ai_alert)."""
        c = self.c
        if c.player_pos is None:
            self.say('플레이어 위치를 아직 모릅니다'); return None
        px, py = c.player_pos
        best = None
        for inst, mon in c.monsters.items():
            if mon.get('hp') and mon['hp'] > 0 and mon.get('state') in (None, 'idle', 'return'):
                x, y = c._mon_pos(mon)
                d = ((x - px) ** 2 + (y - py) ** 2) ** 0.5
                if best is None or d < best[0]:
                    best = (d, inst, mon)
        if best is None:
            self.say('대상 몬스터 없음'); return None
        mon = best[2]
        mon.setdefault('state', 'idle')
        c._ai_alert(best[1], mon)
        self.say('몬스터 0x%08X (%s) 어그로, 거리 %.1f' % (best[1], mon.get('monster'), best[0] / 4.0))
        return best[1]

    # ---- dungeons (existing path) -------------------------------------------------------------------------------
    def dungeon_enter(self, group):
        """instance dungeon iN: the same Conn._dungeon_enter a PuEnterDungeon portal uses (fresh instance, '#start').
        Mission / clear rules exist only for DunNormalTable dungeons (dungeon.py); other groups just move."""
        c = self.c
        if self.sh.death is not None:
            self.say('사망 상태에서는 이동할 수 없습니다'); return False
        mid = c.p.world.dungeon_by_group(int(group))
        if mid is None:
            self.say('던전 i%s: 맵 없음' % group); return False
        c._dungeon_enter(mid, int(group), 'game console dungeon i%s' % group,
                         origin=int(getattr(c, 'cur_map', None) or self.sh.saved_map or 0))
        self.say('던전 i%s 입장 (맵 0x%X)' % (group, mid))
        return True

    # ---- my planet (existing handler) ---------------------------------------------------------------------------
    def planet_enter(self):
        """the same path as the client's PuPlanetEnter [own id] (Conn.on_PuPlanetEnter)."""
        c = self.c
        c.on_PuPlanetEnter(wire.msg('PuPlanetEnter', wire.u32(c.p.player_id)))
        self.say('마이플래닛 입장 요청')
        return True

    def zone_effect(self, fx='@ShineB', target='self', text=''):
        """TEST: PdZoneEffect [entity][text][effect] (T1 form, the spring's 2nd effect = [player]['']['@ShineB']).
        The client (T1 0xab3dd0 = K 0x7ad4b0) draws a '@<ZoneFxPresetDb name>' effect only on an entity it finds in the
        zone (entity 0 -> nothing drawn, text only). target 'self' = player id, 'zero' = 0, or a number."""
        c = self.c
        ent = c.p.player_id if target == 'self' else 0 if target == 'zero' else int(target)
        c.send('PdZoneEffect', M.pd_zone_effect(ent, text or '', fx or ''), 'gen(test zone effect %s on %d)' % (fx, ent))
        self.say('효과 %s → 엔티티 %d (%s)' % (fx or '-', ent, '내 캐릭터' if ent == c.p.player_id else target))
        return dict(entity=ent, fx=fx)

    def planet_well_reset(self):
        """TEST: forget today's spring use (PiPlanetDailyGift) and, inside the planet, show the spring full again
        (PdReactorChangeState state 0 'Birth' - the state re-entering the planet shows, T1 4062 s)."""
        import planet as PL
        c, sh = self.c, self.sh
        sh.planet_well_day = None
        r = getattr(c, 'reactors', {}).get(PL.SPRING_INST) if c.cur_map == 'planet' else None
        if r is not None:
            r['state'] = 0
            c.send('PdReactorChangeState', M.pd_reactor_change_state(PL.SPRING_INST, 0), 'gen(test spring reset -> state 0)')
        self.say('샘물 오늘 기록 초기화%s' % (' (샘물 다시 참)' if r is not None else ' (플래닛 밖: 다음 입장 때 반영)'))
        return True

    # ---- read-only snapshot for the GUI -------------------------------------------------------------------------
    def live(self):
        """GameConsole live panel (polled): map, last client position (PuChaPosNotify), regions the client reported
        it is inside (PuChaEsNotify) and every MoRegion circle of the map with its 2D distance (display only - the
        client decides region entry)."""
        c, sh = self.c, self.sh
        m = getattr(c, 'cur_map', None)
        ms = c.p.world.map(int(m)) if m is not None and str(m).isdigit() else None
        pos = sh.saved_pos
        inside = sorted(getattr(c, 'regions_in', set()))
        regions = []
        for r in (W.map_regions(ms) if ms else []):
            info = W.region_info(r['region'])
            d = ((pos[0] - r['pos'][0]) ** 2 + (pos[1] - r['pos'][1]) ** 2) ** 0.5 if pos else None
            regions.append(dict(info, pos=r['pos'], radius=r['radius'], dist=d, inside=r['region'] in inside))
        mhp, mmp, _ = sh.stat_max()
        return dict(map=m, map_name=ms.name if ms else None, x=pos and pos[0], y=pos and pos[1], z=pos and pos[2],
                    inside=[W.region_info(i) for i in inside], regions=regions, hp=sh.hp, max_hp=mhp, mp=sh.mp, max_mp=mmp,
                    death=sh.death is not None,
                    buffs=[dict(buff=b['buff'], serial=b['serial'], region=b.get('region')) for b in getattr(sh, 'buffs', {}).values()])

    def status(self):
        c, sh = self.c, self.sh
        mhp, mmp, how = sh.stat_max()
        m = getattr(c, 'cur_map', None)
        ms = c.p.world.map(int(m)) if m is not None and str(m).isdigit() else None
        pos = sh.saved_pos or (None, None, None)
        inv = []
        for slot, e in sorted(sh.inv.slots.items()):
            if e and e[0]:
                inv.append([slot, e[0], e[1] if len(e) > 1 else 1])
        return dict(
            name=sh.char_name, char_id=sh.char_id, job=sh.job, level=sh.level, exp=sh.player_exp, need_exp=PG.need_xp(sh.level),
            used_sp=sh.skill_points, money=sh.inv.money, bank_money=sh.bank_money, hp=sh.hp, mp=sh.mp, max_hp=mhp, max_mp=mmp,
            max_src=how, death=sh.death, map=m, map_name=ms.name if ms else None,
            x=pos[0], y=pos[1], z=pos[2], posture=getattr(c, 'posture', None),
            buffs=[dict(group=g, **b) for g, b in sorted(getattr(sh, 'buffs', {}).items())],
            riding=sh.riding, vehicles=sorted(sh.vehicles), skills=sorted([k, v] for k, v in sh.skills.items()),
            quests=sorted([q, list(v)] for q, v in sh.quests.items()), completed_quests=len(sh.completed),
            waypoint=getattr(sh, 'waypoint', None), waypoint_uses=getattr(sh, 'waypoint_uses', None),
            planet=sh.planet, inventory=inv, monsters=len(c.monsters),
            combat=c.combat_on, server_time=time.strftime('%Y-%m-%d %H:%M:%S'), server_tick=wire.server_tick_ms())
