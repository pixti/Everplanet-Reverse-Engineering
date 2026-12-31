"""Server side of the collision prototype (tools/collision/world.py) - analysis/reports/collision-analysis.md 16~19장.

Who collides in the ORIGINAL game (static trace, CONFIRMED in both Thai and K exes):
  player   : the client (Physics per CzCharacterBase: terrain + MoPath block walls + every '$' prop mesh). The captures
             contain no server packet that corrects the player's own position -> the server can only CHECK (log).
  monsters : nobody on the client (CzMonster has no Physics; floor snapping only). The server owns monster positions,
             so here the server keeps them out of walls: every move target is replaced by the collide-and-slide path.
             (T1/T2 free servers sent wall-crossing paths - their monster AI is not the original Nexon server's either.)

Units: monster packets use packet units (world x 4); CollisionWorld uses world units.
"""
import math, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, '..', 'collision'))

PU = 4.0                       # packet units per world unit
MIN_LEG = 0.25                 # world units: shorter legs are dropped
PASS_LOG_MIN = 0.25            # world units: client end farther than this from the server's slid end -> "passed through"


class ServerCollision:
    def __init__(self, log, monster=True, player='log', kinds=None):
        self.log, self.monster, self.player = log, monster, player
        self.kinds = tuple(kinds) if kinds else None
        self._worlds = {}

    def world(self, map_id):
        """CollisionWorld of the map (cached), None if it cannot be built."""
        if map_id is None:
            return None
        m = int(map_id)
        if m not in self._worlds:
            try:
                import world as W
                cw = W.world(m, self.kinds) if self.kinds else W.world(m)
                self.log('COLLISION world map %d: %s walls (kinds %s; monsters %s, player %s)' % (
                    m, cw.stats(), ','.join(cw.kinds), 'blocked by the server' if self.monster else 'not blocked', self.player))
            except Exception as e:
                cw = None
                self.log('COLLISION world map %d: not loaded (%s: %s) - no collision on this map' % (m, type(e).__name__, e))
            self._worlds[m] = cw
        return self._worlds[m]

    # ---- server-placed entities with collision (reactor gates / bars) -----------------------------------------
    # A reactor's model (ReactorTable b7 state model: 티라 감옥 창살문 Birth 1502001200 closed, Open 1502001201) has '$'
    # collision meshes the client collides the player with (reactor = entity '$' mesh, collision-analysis.md). The server
    # adds the same meshes as dynamic walls for its monsters and swaps them when the reactor changes state.
    ENT_BASE = 10000000

    def reset_entities(self, map_id):
        cw = self.world(map_id)
        if cw is not None:
            cw.clear_dynamic()

    def set_entity(self, map_id, key, index, model, pos, orient=None, scale=1.0):
        """walls of model at pos (world units) under key; model None = remove. -> number of walls."""
        cw = self.world(map_id)
        if cw is None:
            return 0
        if not model:
            cw.set_dynamic(key, None)
            return 0
        import world as W
        try:
            ws = W.model_walls(model, pos, orient, scale, ent=self.ENT_BASE + int(index))
        except Exception as e:
            self.log('COLLISION entity %s model %s: not loaded (%s: %s)' % (key, model, type(e).__name__, e))
            ws = []
        cw.set_dynamic(key, ws)
        return len(ws)

    def sight_blocked(self, map_id, x0, y0, x1, y1):
        """packet units: True if the line crosses a dynamic entity wall (closed gate)."""
        cw = self.world(map_id)
        return bool(cw and cw.dyn and cw.dynamic_crossing(x0 / PU, y0 / PU, x1 / PU, y1 / PU))

    # ---- monsters (server-owned positions) ---------------------------------------------------------------------
    def monster_legs(self, map_id, x0, y0, x1, y1):
        """packet-unit move (x0,y0) -> (x1,y1) -> (legs [(ax, ay, bx, by)] in packet units, walls hit). Without
        monster collision or geometry: one straight leg. A fully blocked move -> []."""
        cw = self.world(map_id) if self.monster else None
        if cw is None:
            return [(x0, y0, x1, y1)], []
        r = cw.move(x0 / PU, y0 / PU, x1 / PU, y1 / PU)
        legs = []
        pts = [(int(round(x * PU)), int(round(y * PU))) for x, y in r.path]
        pts[0] = (x0, y0)
        for (ax, ay), (bx, by) in zip(pts, pts[1:]):
            if math.hypot(bx - ax, by - ay) >= MIN_LEG * PU:
                legs.append((ax, ay, bx, by))
        # chain the legs exactly (rounding): each leg starts where the previous one ended
        out = []
        for ax, ay, bx, by in legs:
            if out:
                ax, ay = out[-1][2], out[-1][3]
            out.append((ax, ay, bx, by))
        return out, r.hits

    # ---- player (client-owned position) ------------------------------------------------------------------------
    def player_step(self, map_id, prev, cur):
        """check one client move prev -> cur (world x, y, z). Returns (passed_through: bool, MoveResult or None).
        Never changes the position (no correction packet is known)."""
        if self.player == 'off' or prev is None or cur is None:
            return False, None
        cw = self.world(map_id)
        if cw is None:
            return False, None
        if math.hypot(cur[0] - prev[0], cur[1] - prev[1]) > 12.0:      # teleport / respawn / map change: not a walk
            return False, None
        r = cw.move(prev[0], prev[1], cur[0], cur[1], z=prev[2])
        passed = r.blocked and math.hypot(r.x - cur[0], r.y - cur[1]) > PASS_LOG_MIN
        return passed, r
