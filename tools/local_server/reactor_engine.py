"""Reactor state-machine engine (mixin for ep_server.Conn). Data = ReactorTable b7 (reactor_machine.py); packet forms and
order = T1-20261004-013539 (analysis/world/features/reactors.md):

  interact  PqReactorTrigger [inst][arg] -> conditions (PiQuestFilter / PiItemCheck / PiItemTake / PiBuffCheck) ->
            fail: PrReactorTrigger fail [msg id] (+ the action's text as PdZoneEffect, localhost)
            ok:   PrReactorTrigger ok [inst][reactor][arg] -> PdReactorChangeState [new state] -> actions
                  -> next state 'Death': PcZoRemove + PdReactorRemovedNotify, reappear after ReactorTable b1 ms
  timer     state with a 1280 trigger: after its ms -> its transition (actions + next state), same as above
  signal    PiReactorCall [target reactor id][signal] -> that reactor's trigger with the same signal name

T1 checks (orders): cow 5010011 ok, state 1, inventory (take + give), mission; +3.5 s state 0. Fern 5010009 ok, inventory,
mission, PcZoRemove, RemovedNotify. Brazier 5010014 ok, state 1, PdZoneEffect; +1.0 s state 2, PcMonsterAppear x2
(0x50xxxxxx) + PdZoSay + PdZoneEffect '@smoke'; +4 s state 0. Sapling 5010012 ok, state 1, mission (no item); +8 s state 0.
"""
import collections, struct, threading, time

import messages as M
import world_state as W
import inventory as INV
import reactor_machine as RM

SUMMON_BASE = 0x500B0000          # T1 summoned monsters 0x500B2B9A, 0x500B4746 (0x50xxxxxx band)


def _f32(i):
    return struct.unpack('<f', struct.pack('<I', int(i) & 0xffffffff))[0]


def _item_n(v):
    """(item, count) of PiItemGive / Take / Check / Drop: [text, 0, 0, item, n, ..] or [text, 1, msg, '*', 0, item, n, ..]."""
    if len(v) > 6 and isinstance(v[3], str):
        return v[5], v[6]
    return v[3], (v[4] if len(v) > 4 and isinstance(v[4], int) and v[4] > 0 else 1)


def _msg(v):
    """(message id, text) of a condition action: [text, flag, msg id, ...] (flag 1/2 = message id present)."""
    mid = v[2] if len(v) > 2 and isinstance(v[1], int) and v[1] and isinstance(v[2], int) else 0
    return mid, (v[0] if v and isinstance(v[0], str) else '')


class ReactorEngine:
    REACTOR_LOG = True

    # ---- entry point ------------------------------------------------------------------------------------------------
    def reactor_interact(self, inst, arg=0):
        r = self.reactors.get(inst)
        rid = r and r['reactor']
        states = RM.machine(rid) if rid else None
        if not r or states is None:
            return False                      # caller falls back to the old path
        cur = r.get('state', 0)
        st = states[cur] if cur < len(states) else None
        trig = next((t for t in (st or {}).get('triggers', []) if t['type'] == 'interact'), None)
        if trig is None:
            self.log('c%d    reactor 0x%08X %d state %s has no interact trigger - not answered' % (self.id, inst, rid, st and st['name']))
            return True
        tr = self._pick(trig['transitions'])
        if tr is None:
            return True
        why = self._check(tr['actions'])
        if why:
            mid, text = why
            self.send('PrReactorTrigger', M.pr_reactor_trigger_fail(inst, rid, mid),
                      'gen(reactor 0x%08X %d refused: msg %d %s)' % (inst, rid, mid, text[:30]))
            if text and not mid:
                self.send('PdZoneEffect', M.pd_zone_effect(0, text), 'gen(reactor refusal text, localhost)')
            return True
        self.send('PrReactorTrigger', M.pr_reactor_trigger_t1(inst, rid, arg),
                  'gen(reactor 0x%08X %d %s: %s -> %s)' % (inst, rid, st['name'], trig.get('text') or '', tr['next']))
        self.sh.mark('REACTOR', self.id)
        self._apply(inst, r, states, tr, 'interact')
        return True

    def _pick(self, transitions):
        if not transitions:
            return None
        if all(t['prob'] is None for t in transitions):
            return transitions[0]
        x = self.sh.rng.random() * 1048576
        for t in transitions:
            x -= t['prob'] or 0
            if x < 0:
                return t
        return None                           # remaining probability: nothing happens

    # ---- conditions -------------------------------------------------------------------------------------------------
    def _check(self, actions):
        sh = self.sh
        for a in actions:
            n, v = a.get('@'), a.get('v') or []
            if n == 'PiQuestFilter' and len(v) > 5:
                q, mi = v[4], v[5]
                cnt = sh.quests.get(q)
                ms = self.p.missions.get(q, [])
                if cnt is None:
                    return _msg(v)[0], 'quest %d not active' % q
                if mi < len(ms) and mi < len(cnt) and ms[mi][2] and cnt[mi] >= ms[mi][2]:
                    return _msg(v)[0], 'quest %d mission %d already complete' % (q, mi)
            elif n == 'PiPlanetDailyGift':
                import planet as PL
                if sh.planet_well_day == PL.today():
                    return PL.DAILY_REFUSED, 'planet spring already used today'
            elif n in ('PiItemCheck', 'PiItemTake'):
                item, k = _item_n(v)
                if sh.inv.count_of(item) < k:
                    return _msg(v)[0], _msg(v)[1] or 'item %d x%d needed' % (item, k)
        return None

    # ---- transition -------------------------------------------------------------------------------------------------
    def _apply(self, inst, r, states, tr, cause):
        nxt = tr['next']
        gen = self.zone_gen
        # T1 spring (10-04 t 3218.259): PrReactorTrigger, PdStatArchive (gifts), PdReactorChangeState, PdZoneEffect x2 -
        # with daily gifts the state change waits for the gift archive (sent at the first PiZoneEffect / the end).
        state_after_gift = any(a.get('@') == 'PiPlanetDailyGift' for a in tr['actions'])

        def change_state():
            if nxt and nxt != 'Death':
                idx = RM.state_index(states, nxt)
                if idx is not None and idx != r.get('state', 0):
                    r['state'] = idx
                    self.send('PdReactorChangeState', M.pd_reactor_change_state(inst, idx), 'gen(reactor 0x%08X -> state %d %s)' % (inst, idx, nxt))
                    self.reactor_walls(inst, r)
                    self.reactor_area(inst, r, states)
        if not state_after_gift:
            change_state()
        for a in tr['actions']:
            if a.get('@') == 'PiZoneEffect' and state_after_gift:
                if r.get('pending_inv'):
                    self.send('PdStatArchive', M.pd_stat_archive_inv(self.p.player_id, r.pop('pending_inv')),
                              'gen(reactor %s)' % r.pop('pending_why', ''))
                change_state()
                state_after_gift = False
            elif a.get('@') == 'PiZoneEffect' and r.get('pending_inv'):     # the gift archive before the texts
                self.send('PdStatArchive', M.pd_stat_archive_inv(self.p.player_id, r.pop('pending_inv')),
                          'gen(reactor %s)' % r.pop('pending_why', ''))
            try:
                self._action(inst, r, a)
            except (IndexError, TypeError, KeyError) as e:
                self.log('c%d    reactor 0x%08X action %s failed: %s %s' % (self.id, inst, a.get('@'), type(e).__name__, e))
        pend = r.pop('pending_inv', None)
        if pend:
            self.send('PdStatArchive', M.pd_stat_archive_inv(self.p.player_id, pend), 'gen(reactor %s)' % r.pop('pending_why', ''))
        if state_after_gift:                # gift transition without a zone effect
            change_state()
        if nxt == 'Death':
            self.send('PcZoRemove', M.pc_zo_remove(inst), 'gen(reactor 0x%08X gone)' % inst)
            self.send('PdReactorRemovedNotify', M.pd_reactor_removed(inst), 'gen(reactor 0x%08X removed)' % inst)
            r['state'], r['gone'] = 0, True
            self.reactor_walls(inst, r)
            self.reactor_area(inst, r, states)
            regen = (RM.table().get(r['reactor']) or {}).get('row', {}).get('b1')
            if regen:
                threading.Timer(regen / 1000.0, self._reactor_back, (inst, gen)).start()
            return
        # timer trigger of the new state
        cur = r.get('state', 0)
        st = states[cur] if cur < len(states) else None
        tt = next((t for t in (st or {}).get('triggers', []) if t['type'] == 'timer'), None)
        if tt and tt['ms'] is not None:
            token = r['token'] = r.get('token', 0) + 1
            threading.Timer(tt['ms'] / 1000.0, self._reactor_timer, (inst, gen, token, tt)).start()

    def _reactor_timer(self, inst, gen, token, tt):
        r = self.reactors.get(inst)
        if not r or not self._alive_here(gen) or r.get('token') != token:
            return
        tr = self._pick(tt['transitions'])
        if tr:
            try:
                self._apply(inst, r, RM.machine(r['reactor']), tr, 'timer')
            except OSError:
                pass

    def _reactor_back(self, inst, gen):
        r = self.reactors.get(inst)
        if r and self._alive_here(gen):
            r['gone'] = False
            self.reactor_walls(inst, r)
            try:
                if r.get('world') is not None:
                    self.send('PdReactorAppear', r['world'].appear(), 'world(reactor back 0x%08X)' % inst)
                elif r.get('appear'):
                    self.send('PdReactorAppear', r['appear'], 'fixture(reactor back 0x%08X)' % inst)
            except OSError:
                pass
            self.reactor_autostart({inst: r}, first_bonus=False)

    # ---- autonomous timers (2026-10-07; analysis/world/features/reactor-areas.md) ------------------------------------
    # A reactor whose current state has a timer trigger runs by itself (geyser 5020050: Birth 8 s -> 3.3 s -> active
    # 7 s -> down 3.3 s -> Birth). Before 2026-10-07 timers started only after an interaction, so these reactors stood
    # still in state 0 (K report: 516 geyser never erupted). First timer + the map file's firstTimeoutBonus ms (the
    # staggering of neighbouring geysers, LIKELY). Only chains whose timer transitions carry no actions, or display
    # actions only (AUTO_SAFE), start by themselves: 322 reactors have a state-0 timer, many chains summon monsters /
    # achieve quests / take items (spawners, event scripts) - those wait for --reactor-auto all (their server rules are
    # UNKNOWN). Captured-appear reactors (no world state) are not started.
    AUTO_SAFE = frozenset(('PiZoneEffect', 'PiSay', 'PiComment'))

    @staticmethod
    def _auto_chain(states, cur):
        """action names along the timer-only chain from state cur (until a state without a timer / a repeat)"""
        names, seen = set(), set()
        while cur is not None and cur not in seen and cur < len(states):
            seen.add(cur)
            tt = next((t for t in states[cur].get('triggers', []) if t['type'] == 'timer'), None)
            if not tt:
                break
            for tr in tt['transitions']:
                names.update(a.get('@') for a in tr['actions'])
            nxt = tt['transitions'][0]['next'] if tt['transitions'] else None
            cur = RM.state_index(states, nxt) if nxt and nxt != 'Death' else None
        return names

    def reactor_autostart(self, reactors=None, first_bonus=True):
        mode = getattr(self.args, 'reactor_auto', 'safe')
        if mode == 'off':
            return
        gen, started, skipped = self.zone_gen, [], collections.Counter()
        for inst, r in list((reactors if reactors is not None else self.reactors).items()):
            if r.get('world') is None or r.get('gone'):
                continue
            states = RM.machine(r['reactor']) or []
            cur = r.get('state', 0)
            if cur >= len(states):
                continue
            self.reactor_area(inst, r, states)
            tt = next((t for t in states[cur].get('triggers', []) if t['type'] == 'timer'), None)
            if not tt or tt['ms'] is None:
                continue
            names = self._auto_chain(states, cur)
            if names - self.AUTO_SAFE and mode != 'all':
                skipped[r['reactor']] += 1
                continue
            bonus = float(r['world'].attrs.get('firstTimeoutBonus') or 0) / 1000.0 if first_bonus else 0.0
            token = r['token'] = r.get('token', 0) + 1
            threading.Timer(tt['ms'] / 1000.0 + bonus, self._reactor_timer, (inst, gen, token, tt)).start()
            started.append('%d@%.1fs' % (r['reactor'], tt['ms'] / 1000.0 + bonus))
        if started or skipped:
            self.log('c%d    REACTOR auto timers: started %d %s%s' % (
                self.id, len(started), started[:12], '; not started (chain has world / player actions, --reactor-auto all) %s'
                % dict(skipped) if skipped else ''))

    # ---- reactor areas: EventSpace of a state (b7 v80 = space id, v100 = f32 radius) ----------------------------------
    # 30 states of 24 reactors (geysers, eruptions, bomb holes, traps, fires). No capture has a reactor EventSpace (the
    # clients reported region ids 60xxxxx only in PuChaEsNotify) -> the server decides: while the reactor is in that
    # state and the player (last PuChaPosNotify, world units) is within the radius in x/y (|dz| <= AREA_DZ), the space's
    # enter script runs (PiBuffAttach: buff + its b21 ticks, the region-debuff machinery); leaving / the state ending
    # runs the leave script. Radius / height rule / check period: LIKELY (data), no original reference.
    AREA_PERIOD_S, AREA_DZ = 0.2, 3.0

    def reactor_area(self, inst, r, states):
        old = r.pop('area', None)
        if old and old['inside']:
            self._reactor_area_leave(inst, old, 'reactor state change')
        cur = r.get('state', 0)
        st = states[cur] if states and cur < len(states) else None
        if r.get('gone') or not st or not st.get('v80') or r.get('world') is None:
            return
        sc = W.space_scripts(st['v80'])
        if not sc:
            self.log('c%d    reactor 0x%08X state %s: EventSpace %s has no row' % (self.id, inst, st['name'], st['v80'])); return
        rad = _f32(st['v100']) if st.get('v100') else 2.0
        area = r['area'] = dict(space=st['v80'], radius=rad, inside=False, scripts=sc, key=('reactor', inst),
                                name='%s (reactor %d %s)' % (sc.get('name'), r['reactor'], st['name']))
        threading.Thread(target=self._reactor_area_loop, args=(inst, r, area, self.zone_gen), daemon=True).start()

    def _reactor_area_loop(self, inst, r, area, gen):
        wx, wy, wz = r['world'].pos[:3]
        while True:
            time.sleep(self.AREA_PERIOD_S)
            if r.get('area') is not area or not self._alive_here(gen):
                if area['inside'] and self._alive_here(gen):
                    self._reactor_area_leave(inst, area, 'state ended')
                return
            p = self.sh.saved_pos
            inside = bool(p) and self.sh.death is None and (p[0] - wx) ** 2 + (p[1] - wy) ** 2 <= area['radius'] ** 2                 and abs(p[2] - wz) <= self.AREA_DZ
            try:
                if inside and not area['inside']:
                    area['inside'] = True
                    self.log('c%d    reactor 0x%08X area %d %s: player inside (%.2f from centre, radius %.2f)' % (
                        self.id, inst, area['space'], area['name'], ((p[0] - wx) ** 2 + (p[1] - wy) ** 2) ** 0.5, area['radius']))
                    self.space_enter(area['key'], area['scripts'], area['name'])
                elif not inside and area['inside']:
                    self._reactor_area_leave(inst, area, 'player left' if self.sh.death is None else 'player dead')
            except OSError:
                return

    def _reactor_area_leave(self, inst, area, why):
        area['inside'] = False
        try:
            self.space_leave(area['key'], area['scripts'], area['name'], why)
        except OSError:
            pass

    def reactor_walls(self, inst, r):
        """server collision of a reactor's current state model ('$' meshes: gates / bars) for monster moves and sight;
        removed while the reactor is gone (ReactorTable b7 state model, world reactors only)."""
        w, m = r.get('world'), getattr(self, 'cur_map', None)
        if w is None or m is None or not str(m).isdigit():
            return 0
        states = RM.machine(r['reactor']) or []
        cur = r.get('state', 0)
        model = None if r.get('gone') or cur >= len(states) else states[cur].get('model')
        try:
            return self.sh.collision.set_entity(int(m), inst, w.index, model, w.pos, w.orient, w.scale)
        except Exception as e:
            self.log('c%d    reactor 0x%08X walls failed: %s %s' % (self.id, inst, type(e).__name__, e))
            return 0

    def zone_signal(self, signal, src_inst):
        """a zone-wide signal (dungeon 'clear': every reactor of the map with that signal trigger, T1 i1 9/9)"""
        for rid in sorted({r['reactor'] for r in self.reactors.values()}):
            self.reactor_signal(rid, signal, src_inst)

    def reactor_signal(self, rid, signal, src_inst, radius=None):
        """radius (world units, PiReactorCall f32 after the signal): only target reactors within it of the caller
        (K 2026-10-08: Rhodon bee trap 15080124 -> 15080125 'spawn' radius 4.0 was sent to all 635 of the map).
        None / 0 = every reactor of that id in the map (meaning of 0 UNKNOWN; 818 'on' calls use it)."""
        sx = sy = None
        if radius and src_inst in self.reactors:
            sx, sy = self._rpos(self.reactors[src_inst])
        for inst, r in list(self.reactors.items()):
            if r['reactor'] != rid or r.get('gone'):
                continue
            if sx is not None:
                x, y = self._rpos(r)
                if ((x - sx) ** 2 + (y - sy) ** 2) ** 0.5 > radius * 4:
                    continue
            states = RM.machine(rid)
            st = states[r.get('state', 0)] if states else None
            t = next((t for t in (st or {}).get('triggers', []) if t['type'] == 'signal' and t['signal'] == signal), None)
            if t:
                tr = self._pick(t['transitions'])
                if tr:
                    self.log('c%d    reactor 0x%08X signal %r -> 0x%08X' % (self.id, src_inst, signal, inst))
                    self._apply(inst, r, states, tr, 'signal')

    def _rpos(self, r):
        w = r.get('world')
        if w is not None:
            return w.pos[0] * 4, w.pos[1] * 4
        b = r.get('appear') or b''
        if len(b) >= 36:
            x, y = struct.unpack_from('<ff', b, 24)
            return x * 4, y * 4
        return self.player_pos or (0, 0)

    # ---- actions ----------------------------------------------------------------------------------------------------
    def _action(self, inst, r, a):
        sh, pid = self.sh, self.p.player_id
        n, v = a.get('@'), a.get('v') or []
        if n in ('PiQuestFilter', 'PiItemCheck', 'PiBuffCheck', 'PiPlanetCheck', 'PiEquipCheck', 'PiDungeonCheck', 'PiRegionCheck',
                 'PiComment'):
            return
        if n == 'PiItemTake':
            item, k = _item_n(v)
            ents, left = [], k
            for slot, e in sorted(sh.inv.slots.items()):
                if left and e[0] == item:
                    _, got, rem = sh.inv.remove(slot, left)
                    ents += rem; left -= got
            if ents:      # T1 cow: the take and the following give travel in ONE inventory archive
                r['pending_inv'] = r.get('pending_inv', []) + ents
                r['pending_why'] = 'takes %d x%d' % (item, k)
        elif n == 'PiPlanetDailyGift':
            # PlanetDb WellList / WellAdditionalList (planet.py); all gifts of one use travel in one inventory archive
            # (T1: planet water 1 + starlight dew 2 together)
            import planet as PL
            sh.planet_well_day = PL.today()
            idx = v[-1] if v and isinstance(v[-1], int) else -1
            g = PL.daily_gift(idx, PL.db()['initial_level'], sh.rng)
            if idx == -1 and getattr(self.args, 'planet_buff', 'spring') == 'spring':
                b = PL.db()['buffs'].get(PL.db()['initial_level'])
                if b:
                    self._buff_on(b, 'my-planet spring filled (star blessing)')
            if g:
                ents, got = sh.inv.add(g[0], g[1])
                if got:
                    r['pending_inv'] = r.get('pending_inv', []) + ents
                    r['pending_why'] = (r.get('pending_why', '') + ' daily gift %d x%d' % (g[0], got)).strip()
        elif n == 'PiItemGive':
            item, k = _item_n(v)
            ents, got = sh.inv.add(item, k)
            if got:
                pend = r.pop('pending_inv', [])
                why = r.pop('pending_why', '')
                self.send('PdStatArchive', M.pd_stat_archive_inv(pid, pend + ents),
                          'gen(reactor %sgives %d x%d)' % (why + ', ' if why else '', item, got))
                self._item_missions(item)
        elif n == 'PiGiveDungeonReward':
            # T1 i1 chest 15000039 (1/1): ONE inventory archive = money (16, DungeonRewardTable moneyMin 16 .. max 24)
            # + an equipment item + 1 starSeedItemId 206061001. Item choice: DungeonRewardItem pb rolls (T1's item
            # 201031003 is not in i1's list -> the world-drop part 'treasureHighClass' is UNKNOWN, not reproduced).
            import dungeon as D
            dg = getattr(self, 'dungeon', None) or {}
            ents, what = D.reward(dg.get('id'), sh, sh.rng)
            if ents:
                self.send('PdStatArchive', M.pd_stat_archive_inv(pid, ents), 'gen(dungeon reward %s)' % what)
        elif n == 'PiRandomItemGive':
            for item, k in INV.random_item_gives(v, sh.rng):
                ents, got = sh.inv.add(item, k)
                if got:
                    self.send('PdStatArchive', M.pd_stat_archive_inv(pid, ents), 'gen(reactor random give %d x%d)' % (item, got))
                    self._item_missions(item)
        elif n == 'PiItemDrop':
            item, k = _item_n(v)
            x, y = self._rpos(r)
            for i in range(k):
                gi = sh.new_item_inst()
                sh.ground[gi] = dict(item=item, count=1, money=0)
                self.send('PdItemSpawn', M.pd_item_spawn(gi, item, 0, pid, int(x) + 2 * i, int(y), 0), 'gen(reactor drop %d)' % item)
                self._ground_timers(gi)
        elif n == 'PiQuestAchieve' and len(v) > 5:
            q, mi = v[4], v[5]
            cnt = sh.quests.get(q)
            ms = self.p.missions.get(q, [])
            if cnt is not None and mi < len(cnt):
                need = ms[mi][2] if mi < len(ms) else None
                if not need or cnt[mi] < need:
                    cnt[mi] += 1
                    self.send('PdQuestUpdateMission', M.pd_quest_update_mission(q, mi, cnt[mi] - 1, cnt[mi]),
                              'gen(reactor quest %d mission %d -> %d)' % (q, mi, cnt[mi]))
        elif n == 'PiZoneEffect':
            text = v[3] if len(v) > 3 and isinstance(v[3], str) else ''
            fx = v[4] if len(v) > 4 and isinstance(v[4], str) else ''
            if text or fx:
                self.send('PdZoneEffect', M.pd_zone_effect(0 if text else pid, text, fx), 'gen(reactor zone effect %s)' % (fx or text[:20]))
        elif n == 'PiMonsterSpawn':
            self._summon(inst, r, v)
        elif n == 'PiMonsterAwake':
            mid, rad = v[3], _f32(v[4]) * 4 if len(v) > 4 else 40.0
            x, y = self._rpos(r)
            for mi, mon in list(self.monsters.items()):
                if mon.get('monster') == mid and mon.get('hp', 0) > 0 and mon.get('pos') and \
                        ((mon['pos'][0] - x) ** 2 + (mon['pos'][1] - y) ** 2) ** 0.5 <= rad:
                    self._ai_alert(mi, mon)
        elif n == 'PiReactorCall' and len(v) > 4:
            # [.., 0, 0, target, signal, 0, radius f32, ..] (v[1] = 0 form; 1/2/3 = conditional forms, not parsed)
            rad = _f32(v[6]) if v[1] == 0 and len(v) > 6 and isinstance(v[6], int) else None
            self.reactor_signal(v[3], v[4], inst, rad)
        elif n in ('PiWarpZone', 'PiWarpPos'):
            self._reactor_warp(n, v)
        elif n == 'PiBuffAttach' and len(v) > 4:
            bt = W.buff_tick(v[4])
            if bt and bt['per_tick'] > 0:
                self._start_ticks(bt['stat'], bt['per_tick'], bt['duration_ms'] // bt['tick_ms'], bt['tick_ms'] / 1000.0, 'buff %d' % v[4])
            self.log('c%d    reactor 0x%08X buff %d: %s' % (self.id, inst, v[4], 'HP/MP ticks' if bt else 'buff icon / stats NOT generated'))
        else:
            self.log('c%d    reactor 0x%08X action %s not generated (UNKNOWN packets) %s' % (self.id, inst, n, str(v)[:80]))

    def _summon(self, inst, r, v):
        """PiMonsterSpawn [.., monster, 2, level, count, ttl ms, 1, 1, 0, offset, 2, 0, 0, say, effect, ..]:
        T1 brazier: PcMonsterAppear (inst 0x50xxxxxx, rank 0) + PdZoSay(monster, say) + PdZoneEffect(?, '', '@smoke'),
        the summoned monsters chase at once (state 4 -> 5)."""
        mid, level, cnt = v[3], v[5], max(1, v[6] if isinstance(v[6], int) else 1)
        say = v[15] if len(v) > 15 and isinstance(v[15], str) else ''
        fx = v[16] if len(v) > 16 and isinstance(v[16], str) else ''
        x, y = self._rpos(r)
        walk, run = self.p.monster_speed.get(mid, (None, None))
        for k in range(cnt):
            with self.sh.lock:
                self.sh.next_summon = getattr(self.sh, 'next_summon', SUMMON_BASE) + 1
                mi = self.sh.next_summon
            hp = W.monster_max_hp(mid, level) or 10
            px, py = int(x + 6 * (k - (cnt - 1) / 2.0)), int(y + 6)
            app = W.pd_monster_appear(mi, mid, level, hp, px, py)
            mon = dict(monster=mid, hp=hp, max_hp=hp, regen_ms=None, appear=app, world=None, level=level, appear_pos=(px, py),
                       pos=(px, py), home=(px, py), home_src='summon', idle_type='stand', walk=walk, run=run,
                       aggressive=True, summoned=True, state='idle', seg=None)
            self.monsters[mi] = mon
            self.send('PcMonsterAppear', app, 'gen(summon %d L%d 0x%08X by reactor 0x%08X)' % (mid, level, mi, inst))
            if say:
                self.send('PdZoSay', M.pd_zo_say(mi, say), 'gen(summon says)')
            if fx:
                self.send('PdZoneEffect', M.pd_zone_effect(mi, '', fx), 'gen(summon effect %s)' % fx)
            if getattr(self.args, 'monster_move', False):
                self._ai_alert(mi, mon)

    def _reactor_warp(self, n, v):
        """PiWarpZone [.., map, '#dummy', ..] / PiWarpPos [.., '#dummy', ..] -> PdChaMoveZone to the map file dummy."""
        if n == 'PiWarpZone':
            dest, dummy = v[3], v[4] if len(v) > 4 else '#start'
        else:
            dest, dummy = getattr(self, 'cur_map', None), v[3]
        ms = self.p.world.map(int(dest)) if dest is not None else None
        pos = ms.dummy_pos(dummy) if ms else None
        if pos is None or not self.p.enterable(int(dest)):
            self.log('c%d    reactor warp %s %s %s: no target / not enterable - not done' % (self.id, n, dest, dummy)); return
        mz, how = self.p.build_move_zone(int(dest), pos=pos)
        if mz is None:
            return
        mz = self._zone_field2(mz)
        self.move_zone, self.via_portal = mz, True
        self.send('PdChaMoveZone', mz, 'gen(reactor warp -> map %s %s %s)' % (dest, dummy, pos))
