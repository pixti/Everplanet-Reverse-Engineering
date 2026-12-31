"""Collision DIAGNOSTICS for the localhost server (log only - never changes or corrects a position).

Data: the game's own '$block' meshes of the map's props (tools/collision/prop_collision.py: K map file MoProp ->
Prop .xs scene graph -> '$block' SiMesh bounding box -> world AABB). Analysis: analysis/reports/collision-analysis.md.

Why log only: in every T1/T2 capture the server never answered the client's own PuChaPosNotify with a position
(S2C PdChaPosNotify 809 = other players only) -> collision is resolved by the client (A, LIKELY); which packet the
server could use to correct a position is UNKNOWN. This module records what the client reports so a test can show
whether the client lets the player into a '$block' (and which one).
"""
import os, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, '..', 'collision'))


class CollisionDiag:
    def __init__(self, log, interval_s=1.0, margin=0.0):
        self.log, self.interval, self.margin = log, interval_s, margin
        self._maps, self._last_t, self._inside = {}, 0.0, None

    def blocks(self, map_id):
        m = int(map_id)
        if m not in self._maps:
            try:
                import prop_collision
                d = prop_collision.map_blocks(m)
                self._maps[m] = d['blocks']
                self.log('COLLISION map %d: %d $block footprints from %d props (%s)' % (m, len(d['blocks']), d['stats']['props'], d['map_file']))
            except Exception as e:
                self._maps[m] = []
                self.log('COLLISION map %d: no footprints (%s: %s)' % (m, type(e).__name__, e))
        return self._maps[m]

    def inside(self, map_id, x, y, z=None):
        """the '$block' AABBs (2D; z ignored unless given) that contain (x, y) world units."""
        g = self.margin
        out = []
        for b in self.blocks(map_id):
            (x0, y0, z0), (x1, y1, z1) = b['aabb']
            if x0 - g <= x <= x1 + g and y0 - g <= y <= y1 + g and (z is None or z0 - 1.0 <= z <= z1 + 0.5):
                out.append(b)
        return out

    def on_pos(self, cid, map_id, x, y, z):
        """called for every PuChaPosNotify (world units). Logs at most once per interval, plus every change of
        'inside a $block' state."""
        now = time.time()
        hit = self.inside(map_id, x, y, z) if map_id is not None else []
        key = tuple(sorted(b['prop'] + str(b['aabb']) for b in hit)) or None
        if key != self._inside:
            if hit:
                self.log('c%d    COLLISION INSIDE $block map %s at (%.2f, %.2f, %.2f): %s' % (
                    cid, map_id, x, y, z, '; '.join('%s aabb %s' % (b['prop'], b['aabb']) for b in hit[:3])))
            elif self._inside:
                self.log('c%d    COLLISION left $block at (%.2f, %.2f, %.2f)' % (cid, x, y, z))
            self._inside = key
        if now - self._last_t >= self.interval:
            self._last_t = now
            self.log('c%d    POS map %s (%.2f, %.2f, %.2f)%s' % (cid, map_id, x, y, z, ' [inside $block]' if hit else ''))
