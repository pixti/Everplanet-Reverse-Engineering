package dev.everplanet.server.game;

import dev.everplanet.server.world.MapState;
import dev.everplanet.server.world.NpcPaths;
import dev.everplanet.server.world.Spawns;
import dev.everplanet.server.world.WorldMessages;

import java.util.List;

/**
 * Path NPCs walk their patrol route (T1 Mr.좀비 4020110 on 513: PdNpcIdlePathMove vertex to vertex, the next leg when
 * the previous one ends, the sequence counting up per NPC). The walk starts at the spawn point (the route's first
 * vertex) on every zone entry and stops with the zone.
 */
final class NpcWalkers {

    /** delay after the zone entry before the first leg (T1 entered mid-route; GUESS). */
    private static final double START_DELAY_S = 1.0;

    private final GameSession s;

    NpcWalkers(GameSession s) {
        this.s = s;
    }

    void zoneEntered(int gen) {
        Long map = s.curMap();
        MapState ms = map == null ? null : s.services().world().map(map);
        if (ms == null) {
            return;
        }
        int n = 0;
        for (Spawns.Npc npc : ms.npcs().values()) {
            if (!npc.walks()) {
                continue;
            }
            List<NpcPaths.Leg> legs = s.services().npcPaths().route(map, npc.pathId());
            if (legs.isEmpty()) {
                s.log(String.format("path NPC 0x%08X %d: route %s not in the map file - stands", npc.inst(), npc.npcId(), npc.pathId()));
                continue;
            }
            n++;
            long[] seq = {0};
            s.after(START_DELAY_S, () -> walk(npc.inst(), legs, 0, seq, gen));
        }
        if (n > 0) {
            s.log("path NPCs: " + n + " walk their MoPath routes (PdNpcIdlePathMove, T1 form)");
        }
    }

    private void walk(long inst, List<NpcPaths.Leg> legs, int i, long[] seq, int gen) {
        if (!s.atZone(gen)) {
            return;
        }
        NpcPaths.Leg l = legs.get(i);
        if (l.say() != null && !l.say().isEmpty()) {         // the vertex's PiSay (T3 #320: #sb(...) resolved)
            s.send("PdZoSay", dev.everplanet.server.protocol.GameMessages.zoSay(inst, s.data().stringBag().resolve(l.say())), "gen(path NPC says at a vertex)");
        }
        s.quiet("PdNpcIdlePathMove", WorldMessages.npcIdlePathMove(inst, l.x0(), l.y0(), l.x1(), l.y1(), ++seq[0], l.speed()));
        s.after(l.seconds(), () -> walk(inst, legs, (i + 1) % legs.size(), seq, gen));
    }
}
