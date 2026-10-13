package dev.everplanet.server.skill;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.data.Numbers;

/**
 * Korean BuffTable rules (Python reference world_state.buff_row / next_buff / buff_tick).
 * <pre>
 * b1  group (same-group buffs replace each other)   b4 name   b5 text   b8 level
 * b12 duration ms (absent = while the source lasts)  b13 tick ms
 * b18 nextBuffId / b19 nextBuffAttachAfter ms (CONFIRMED field names)   b21 periodic effect [?, 17 flat, stat, f32 value]
 * </pre>
 */
public final class BuffData {

    /** periodic HP / MP effect of a buff. */
    public record Tick(String stat, int perTick, long tickMs, long durationMs) {
    }

    /** follow-up buff and its delay (0 = attached when the buff runs out by itself). */
    public record Next(long buff, long afterMs) {
    }

    /** what a debuff does to a monster: no move, no action (stun / sleep), move speed factor. */
    public record Control(boolean noMove, boolean noAct, double moveFactor) {
        public boolean any() {
            return noMove || noAct || moveFactor < 1.0;
        }
    }

    private static final int STAT_MOVE_SPEED = 36;

    private final Lazy<DttbTable> table;

    public BuffData(DataRoot root) {
        this.table = Lazy.of(() -> root.kTable("BuffTable"));
    }

    public JsonNode row(long buff) {
        return table.get().row(buff);
    }

    /** group of a buff: b1 or the id itself. */
    public long group(long buff) {
        JsonNode r = row(buff);
        long g = r == null ? 0 : Json.intOr(r.get("b1"), 0);
        return g != 0 ? g : buff;
    }

    public long durationMs(long buff) {
        JsonNode r = row(buff);
        return r == null ? 0 : Json.intOr(r.get("b12"), 0);
    }

    public String name(long buff) {
        JsonNode r = row(buff);
        return r != null && r.has("b4") ? r.get("b4").asText() : null;
    }

    /**
     * b17 control kind and the b20 move speed stat (LIKELY from the texts: b17 1 = '기절' / '수면' 18 rows, 2 / 16 =
     * '이동불가' 102 rows; b20 [n, 25, 36, 1, f32 %] = '이동속도 {statMod}%' - 1021001 빙결 -40 %, 1011001 +25 %).
     */
    public Control control(long buff) {
        JsonNode r = row(buff);
        if (r == null) {
            return new Control(false, false, 1.0);
        }
        long kind = Json.intOr(r.get("b17"), 0);
        double factor = 1.0;
        JsonNode b20 = r.get("b20");
        if (Json.size(b20) >= 5 && Json.intOr(b20.get(2), 0) == STAT_MOVE_SPEED && Json.isInt(b20.get(4))) {
            double pct = Numbers.f32Bits(Json.asLong(b20.get(4)) & 0xffffffffL);
            if (pct < 0) {
                factor = Math.max(0.1, 1.0 + pct / 100.0);
            }
        }
        return new Control(kind == 1 || kind == 2 || kind == 16, kind == 1, factor);
    }

    private int level(JsonNode r) {
        long l = r == null ? 0 : Json.intOr(r.get("b8"), 0);
        return l == 0 ? 1 : (int) l;
    }

    /**
     * b18 points at the FIRST row of the next group; the row of that group with the current buff's b8 level is used,
     * else the b18 row itself (LIKELY - data structure; the client has no code choosing it).
     */
    public Next next(long buff) {
        JsonNode r = row(buff);
        if (r == null) {
            return null;
        }
        long nxt = Json.intOr(r.get("b18"), 0);
        JsonNode nr = nxt == 0 ? null : row(nxt);
        if (nr == null) {
            return null;
        }
        int lvl = level(r);
        long grp = Json.intOr(nr.get("b1"), 0) != 0 ? Json.asLong(nr.get("b1")) : nxt;
        if (lvl != level(nr)) {
            long best = Long.MAX_VALUE;
            for (JsonNode x : table.get().rows()) {
                long id = Json.asLong(x.get("id"));
                long g = Json.intOr(x.get("b1"), 0) != 0 ? Json.asLong(x.get("b1")) : id;
                if (g == grp && level(x) == lvl) {
                    best = Math.min(best, id);
                }
            }
            if (best != Long.MAX_VALUE) {
                nxt = best;
            }
        }
        return new Next(nxt, Json.intOr(r.get("b19"), 0));
    }

    /**
     * periodic HP / MP effect: b21 = [?, 17 flat, stat (1 HP, 2 MP), f32 per tick], b13 tick ms, b12 duration
     * (1111000 food: 31 x 10 ticks of 3 s = '체력 310' CONFIRMED by text; 1040005 poison -3 / 2 s = T1 ticks).
     */
    public Tick tick(long buff) {
        JsonNode r = row(buff);
        JsonNode b21 = r == null ? null : r.get("b21");
        if (Json.size(b21) < 4 || Json.intOr(b21.get(1), -1) != 17) {
            return null;
        }
        long stat = Json.intOr(b21.get(2), 0);
        if ((stat != 1 && stat != 2) || !Json.truthy(r.get("b13")) || !Json.isInt(b21.get(3))) {
            return null;
        }
        int per = (int) Numbers.pyRound(Numbers.f32Bits(Json.asLong(b21.get(3))));
        return new Tick(stat == 1 ? "hp" : "mp", per, Json.asLong(r.get("b13")), Json.intOr(r.get("b12"), 0));
    }
}
