"""Admin channel of the localhost server for the GameConsole GUI (TEST ONLY).

127.0.0.1:<--admin-port, default 3399>, one JSON object per line each way:
  -> {"op": "warp", "args": {"map": 260}}
  <- {"ok": true, "lines": ["맵 260 늘 푸른 강가 로 이동합니다"], "data": ...}
Every game op calls admin_service.GameAdmin on the current game connection (Shared.game_conn). 'lines' = the answer
lines that call produced (also in the server log; not sent to the game chat since 2026-10-06). 'live' = position /
region snapshot polled by the GUI (not logged).
Bound to 127.0.0.1 only; no authentication (local developer tool).
"""
import json, os, socket, threading, traceback

import world_state as W
import messages as M

EP = None                              # the running ep_server module (set by start(); __main__ when run as a script)

ADMIN_LOCK = threading.Lock()          # one admin op at a time


def _conn(sh):
    c = getattr(sh, 'game_conn', None)
    if c is None or c.closed:
        raise RuntimeError('게임 접속 없음 (클라가 맵에 들어온 뒤 사용하세요)')
    return c


def _num(a, k, cast=float, default=None):
    v = a.get(k, default)
    if v is None or v == '':
        return default
    return cast(v)


def server_info(sh):
    c = getattr(sh, 'game_conn', None)
    a = sh.args
    return dict(online=True, game_connected=bool(c is not None and not c.closed),
                map=getattr(c, 'cur_map', None) if c else None, log=getattr(sh.log, 'f', None) and sh.log.f.name,
                uncaptured_maps=bool(getattr(a, 'uncaptured_maps', False)), chase_model=getattr(a, 'chase_model', None),
                save_dir=getattr(a, 'save_dir', None), milestones=list(sh.reached[-12:]))


def combat_sim(args):
    """calculation only (no game state): the monster's attack profile (MonsterTable b31 skills / cooldowns) and the
    FITTED hit model world_state.monster_hit (formula UNKNOWN, analysis/world/features/monster-attack.md)."""
    import random
    mid, lvl = int(args['monster']), int(args.get('level') or 1)
    rank, pdef, n = int(args.get('rank') or 0), int(args.get('pdef') or 0), max(1, min(int(args.get('n') or 200), 5000))
    prof = W.monster_attack_profile(mid, lvl, rank)
    if not prof:
        return dict(error='공격 프로필 없음 (MonsterTable b31 / 레벨)', monster=mid, level=lvl)
    rng = random.Random(1)
    out = []
    for sk in prof['skills']:
        dmg, dodge = [], 0
        for _ in range(n):
            kind, d = W.monster_hit(prof['attack'], sk, lvl, pdef, rng)
            if d is None or kind == M.HIT_DODGE:
                dodge += 1
            else:
                dmg.append(d)
        dmg.sort()
        out.append(dict(skill=sk['skill'], cooldown_ms=sk['cooldown_ms'], hit_ms=sk.get('hit_ms'), n=n, dodge=dodge,
                        min=dmg[0] if dmg else None, median=dmg[len(dmg) // 2] if dmg else None, max=dmg[-1] if dmg else None))
    return dict(monster=mid, level=lvl, rank=rank, pdef=pdef, attack=prof['attack'], skills=out,
                max_hp=W.monster_max_hp(mid, lvl, rank), evidence='피해량 = 피팅 모델 (공식 UNKNOWN); 플레이어→몬스터 피해 = 클라 계산 (UNKNOWN)')


def log_tail(sh, n=200):
    path = getattr(getattr(sh.log, 'f', None), 'name', None)
    if not path or not os.path.exists(path):
        return []
    with open(path, encoding='utf-8', errors='replace') as f:
        return f.read().splitlines()[-max(1, min(int(n), 2000)):]


def dispatch(sh, req):
    """one request dict -> response dict (also used directly by ep_selftest)."""
    global EP
    if EP is None:
        import ep_server as EP_mod
        EP = EP_mod
    op, a = req.get('op'), req.get('args') or {}
    if op == 'ping':
        return dict(ok=True, data=server_info(sh))
    if op == 'combat_sim':
        return dict(ok=True, data=combat_sim(a))
    if op == 'log_tail':
        return dict(ok=True, data=log_tail(sh, a.get('n', 200)))
    c = _conn(sh)
    g = c.admin
    if op == 'live':                     # polled every 0.5 s by the GUI: read-only, not logged
        return dict(ok=True, lines=[], data=g.live())
    calls = {
        'status': lambda: g.status(),
        'position': lambda: g.position(),
        'warp': lambda: g.warp(int(a['map']), (float(a['x']), float(a['y']), float(a.get('z') or 0.0))
                               if a.get('x') not in (None, '') and a.get('y') not in (None, '') else None, label=str(a['map'])),
        'unstuck': lambda: g.unstuck(a.get('where') or 'entry'),
        'exp': lambda: g.add_exp(amount=_num(a, 'amount', int), percent=_num(a, 'percent', float)),
        'marble': lambda: g.add_marble(_num(a, 'n', int)),
        'damage': lambda: g.damage(int(a['n'])),
        'die': lambda: g.die(),
        'heal': lambda: g.heal(),
        'set_hp_mp': lambda: g.set_hp_mp(_num(a, 'hp', int), _num(a, 'mp', int)),
        'state': lambda: g.state(),
        'item': lambda: g.give_item(int(a['id']), int(a.get('count') or 1)),
        'spawn_monster': lambda: g.spawn_monster(int(a['id']), _num(a, 'level', int), int(a.get('count') or 1),
                                                 (float(a['x']), float(a['y'])) if a.get('x') not in (None, '') and a.get('y') not in (None, '') else None),
        'aggro_nearest': lambda: g.aggro_nearest(),
        'dungeon_enter': lambda: g.dungeon_enter(int(a['group'])),
        'planet_enter': lambda: g.planet_enter(),
        'planet_well_reset': lambda: g.planet_well_reset(),
        'zone_effect': lambda: g.zone_effect(a.get('fx') or '@ShineB', str(a.get('target') or 'self'), a.get('text') or ''),
        'save': lambda: g.save(),
    }
    if op not in calls:
        return dict(ok=False, error='알 수 없는 op %r' % op)
    with ADMIN_LOCK:
        EP._ADMIN_CAPTURE.lines = []
        try:
            data = calls[op]()
            lines = EP._ADMIN_CAPTURE.lines
        finally:
            EP._ADMIN_CAPTURE.lines = None
    c.log('c%d    ADMIN %s %s -> %s' % (c.id, op, json.dumps(a, ensure_ascii=False), ' / '.join(lines) or '-'))
    return dict(ok=True, lines=lines, data=data)


def _client(sock, sh):
    f = sock.makefile('rwb')
    try:
        for raw in f:
            try:
                req = json.loads(raw.decode('utf-8'))
                resp = dispatch(sh, req)
            except Exception as e:
                resp = dict(ok=False, error='%s: %s' % (type(e).__name__, e))
                if not isinstance(e, (RuntimeError, KeyError, ValueError)):
                    sh.log('ADMIN error %s' % traceback.format_exc(limit=3))
            f.write((json.dumps(resp, ensure_ascii=False, default=str) + '\n').encode('utf-8'))
            f.flush()
    except (OSError, ValueError):
        pass
    finally:
        try:
            sock.close()
        except OSError:
            pass


def start(sh, port, host='127.0.0.1', ep_module=None):
    global EP
    if ep_module is not None:
        EP = ep_module
    srv = socket.socket()
    if hasattr(socket, 'SO_EXCLUSIVEADDRUSE'):
        srv.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
    srv.bind((host, port)); srv.listen(4)

    def loop():
        while True:
            try:
                s, _ = srv.accept()
            except OSError:                    # closed
                return
            threading.Thread(target=_client, args=(s, sh), daemon=True).start()
    threading.Thread(target=loop, daemon=True).start()
    sh.log('admin channel (GameConsole) listening on %s:%d' % (host, srv.getsockname()[1]))
    return srv
