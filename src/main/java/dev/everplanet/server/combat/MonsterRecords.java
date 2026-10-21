package dev.everplanet.server.combat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.Json;

import java.util.ArrayList;
import java.util.List;

/**
 * MonsterTable b31 (record +0x64, list reader T1 0x9e72f0 -> element 0x9e1fc0, CONFIRMED: all 1,711 rows read to the
 * end): {@code [n][record x n]}, record = {@code [u8 mask][1 difficulty][2 skills][4 buffs][8 hp events][16 Lua]}.
 * <pre>
 * skills  0x96d280  [n][(u64 level << 32 | skill, i32 cooldown ms) x n]
 * buffs   0x9e7060  [n][(u8 flag, u32 buff, u32 chance / 2^20) x n]
 * events  0x9e71a0  [n][(i32 hpPercent, u32 delay ms, actions 0x99f470, u64 skId) x n]
 *                   actions = [u32 kind] 1 -> [n][Pi action x n], 2 -> [str script], else none
 * Lua     0xadc820  the makeDecision(param) script of the boss AI (38 scripts, 46 rows) or 0
 * </pre>
 * The first record has no difficulty (the default), later ones carry difficulty 1-4 (dungeon variants). XML names
 * (client loader): difficulty, hpPercent, delay, skId.
 */
public final class MonsterRecords {

    /** a skill of the record: u64 skill, cooldown ms (-1 = only when a script asks for it). */
    public record Skill(long skill64, long cooldownMs) {
        public long skill() {
            return skill64 & 0xffffffffL;
        }
    }

    /** a buff the monster carries (flag meaning UNKNOWN, 1 / 5). */
    public record Buff(int flag, long buff, long chance) {
    }

    /** a script run when the HP falls to hpPercent (0 = death, 100 = combat start, -1 = reset; LIKELY - WORK.md 4.75). */
    public record HpEvent(int hpPercent, long delayMs, List<JsonNode> actions, String script, long skill64) {
    }

    /** one record; difficulty null = the default record. */
    public record Record(Integer difficulty, List<Skill> skills, List<Buff> buffs, List<HpEvent> events, String lua) {
    }

    private MonsterRecords() {
    }

    /** all records of b31, empty when absent; an unreadable tail ends the list (none in the K data). */
    public static List<Record> parse(JsonNode b31) {
        List<Record> out = new ArrayList<>();
        if (Json.size(b31) < 1 || !Json.isInt(b31.get(0))) {
            return out;
        }
        int[] p = {1};
        long n = Json.asLong(b31.get(0));
        try {
            for (int i = 0; i < n; i++) {
                out.add(record(b31, p));
            }
        } catch (RuntimeException e) {
            // keep what was read
        }
        return out;
    }

    /** the record of a difficulty, else the default (first) one; null without records. */
    public static Record pick(List<Record> recs, int difficulty) {
        for (Record r : recs) {
            if (r.difficulty() != null && r.difficulty() == difficulty) {
                return r;
            }
        }
        return recs.isEmpty() ? null : recs.get(0);
    }

    private static long num(JsonNode b, int[] p) {
        JsonNode v = b.get(p[0]++);
        if (!Json.isInt(v)) {
            throw new IllegalStateException("number expected at " + (p[0] - 1));
        }
        return Json.asLong(v);
    }

    private static Record record(JsonNode b, int[] p) {
        int mask = (int) num(b, p);
        Integer diff = (mask & 1) != 0 ? (int) num(b, p) : null;
        List<Skill> skills = new ArrayList<>();
        if ((mask & 2) != 0) {
            long n = num(b, p);
            for (int i = 0; i < n; i++) {
                skills.add(new Skill(num(b, p), num(b, p)));
            }
        }
        List<Buff> buffs = new ArrayList<>();
        if ((mask & 4) != 0) {
            long n = num(b, p);
            for (int i = 0; i < n; i++) {
                buffs.add(new Buff((int) num(b, p), num(b, p), num(b, p)));
            }
        }
        List<HpEvent> events = new ArrayList<>();
        if ((mask & 8) != 0) {
            long n = num(b, p);
            for (int i = 0; i < n; i++) {
                int hp = (int) num(b, p);
                long delay = num(b, p);
                long kind = num(b, p);
                List<JsonNode> acts = new ArrayList<>();
                String script = null;
                if (kind == 1) {
                    long k = num(b, p);
                    for (int j = 0; j < k; j++) {
                        acts.add(b.get(p[0]++));
                    }
                } else if (kind == 2) {
                    script = b.get(p[0]++).asText();
                }
                events.add(new HpEvent(hp, delay, acts, script, num(b, p)));
            }
        }
        String lua = null;
        if ((mask & 16) != 0) {
            JsonNode v = b.get(p[0]++);
            lua = v.isTextual() && !v.asText().isEmpty() ? v.asText() : null;
        }
        return new Record(diff, skills, buffs, events, lua);
    }
}
