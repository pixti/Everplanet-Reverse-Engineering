package dev.everplanet.server.combat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.collision.ChiFormats;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.game.MonsterAi;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.skill.SkillData;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The Java port of the client hit function against the machine code run under Unicorn (golden/python-hit.json:
 * 3,000 random attacker / defender / seed cases): outcome, pre-defence damage and final damage must be identical.
 */
class ClientHitFunctionTest {

    private static Map<String, Double> map(JsonNode o) {
        Map<String, Double> m = new HashMap<>();
        o.properties().forEach(e -> m.put(e.getKey(), e.getValue().asDouble()));
        return m;
    }

    @Test
    void everyCaseMatchesTheClientCode() throws IOException {
        JsonNode cases = ReferenceData.goldenFile("python-hit.json").path("cases");
        ChiFormats chi = ChiFormats.load(ReferenceData.require("tools/chi_keytab.bin"));
        ClientHitFunction f = new ClientHitFunction(chi::keystream);
        int n = 0;
        for (JsonNode c : cases) {
            ClientHitFunction.Result r = f.hit(c.get("al").asInt(), ClientHitFunction.Stats.of(map(c.get("att"))), c.get("dl").asInt(),
                    ClientHitFunction.Stats.of(map(c.get("dfn"))), c.get("kind").asInt(),
                    ClientHitFunction.DamageRecord.multiplier((float) c.get("mult").asDouble()), 0f, 0, 0f, 0f, 1f, false, (int) c.get("seed").asLong());
            String k = "case " + n++ + " " + c;
            assertEquals(c.get("result").asInt(), r.result(), k);
            assertEquals(c.get("pre").asInt(), r.pre(), k);
            assertEquals(c.get("dmg").asInt(), r.damage(), k);
        }
        assertEquals(3000, n);
    }

    /** monster -> player as the reference wires it: DefaultPreset row x damage multiplier, player LevelInfo inputs. */
    @Test
    void monsterHitsMatchTheReference() throws IOException {
        JsonNode cases = ReferenceData.goldenFile("python-monster-hit.json").path("cases");
        ChiFormats chi = ChiFormats.load(ReferenceData.require("tools/chi_keytab.bin"));
        ClientHitFunction f = new ClientHitFunction(chi::keystream);
        CombatData combat = new CombatData(new DataRoot(ReferenceData.root()), new SkillData(new DataRoot(ReferenceData.root())));
        int n = 0;
        for (JsonNode c : cases) {
            JsonNode st = c.get("st");
            ClientHitFunction.Stats defender = ClientHitFunction.Stats.of(Map.of("physDefense", st.get("pdef").asDouble(), "physDodge",
                    st.get("pdod").asDouble(), "physBlockChance", st.get("pbc").asDouble(), "physDodgeChanceBonus", st.get("pdcb").asDouble()));
            ClientHitFunction.Result r = f.hit(c.get("ml").asInt(), combat.attackerStats(c.get("ml").asInt(), c.get("dm").asDouble()), c.get("pl").asInt(),
                    defender, 0, ClientHitFunction.DamageRecord.multiplier((float) c.get("mult").asDouble()), 0f, 0, 0f, 0f, 1f, false,
                    (int) c.get("seed").asLong());
            String k = "case " + n++ + " " + c;
            assertEquals(c.get("out").asInt(), r.result(), k);
            if (r.result() != ClientHitFunction.MISS) {
                assertEquals(c.get("dmg").asInt(), Math.max(1, r.damage()), k);
            }
        }
        assertEquals(600, n);
    }

    /**
     * knockback hits: the SkillTable SrForceMove distance and hit ms rebuild the T1 records byte for byte
     * (T1-20261004-013539 t 7346954 / 8778805, player 2303).
     */
    @Test
    void knockbackRecordsMatchT1() {
        SkillData skills = new SkillData(new DataRoot(ReferenceData.root()));
        SkillData.MonsterSkill whirl = skills.monsterSkill(2061085);
        SkillData.MonsterSkill stomp = skills.monsterSkill(2061112);
        assertEquals(3.0, whirl.knockback());
        assertEquals(2.0, stomp.knockback());
        assertEquals(0.0, skills.monsterSkill(2061022).knockback());
        assertEquals("5a72f02802000000000000000000020060000000ff0800005c104001000067020000013a0001221b00ffff10501070001d731f0001ffff0000404000000000",
                HexFormat.of().formatHex(StatArchive.hitTaken(2303, 540, whirl.hitMs(), -27, 0x22, 0x70105010L, 2061085, null, 27, 1, -1,
                        whirl.knockback())));
        assertEquals("5a72f02802000000000000000000020060000000ff0800005f0f0000000067020000012e0001220f00ffff1e0010700038731f0001ffff0000004000000000",
                HexFormat.of().formatHex(StatArchive.hitTaken(2303, 511, stomp.hitMs(), -15, 0x22, 0x7010001eL, 2061112, null, 15, 1, -1,
                        stomp.knockback())));
    }

    /**
     * player -> monster knockback (4.50): 2030010 휘둘러 치기 pushes 3.0, kind 3 (2150003, T1 0/20) does not; the echoed
     * Dd archive gets flags | 0x200 and the T3 tail [i8 dir][f32 3.0][u32 seq] (T3-20261008-232823 t 2459998:
     * player (111,131), monster 0x40000C5E at ~(128,130) -> dir 4, seq 0 -> 1).
     */
    @Test
    void playerKnockbackTailMatchesT3() {
        SkillData skills = new SkillData(new DataRoot(ReferenceData.root()));
        assertEquals(3.0, skills.hitKnockback(2030010, 1));
        assertEquals(0.0, skills.hitKnockback(2030004, 7));
        assertEquals(0.0, skills.monsterSkill(2150003).knockback());
        byte[] arc = HexFormat.of().parseHex("000000000000000000000200600000005e0c00403301000067000000016d020001224e0033014200000004baf91e0001ff");
        String out = HexFormat.of().formatHex(StatArchive.ddHit(arc, 51, MonsterAi.pushDir(111, 131, 128, 130), 3.0, 1));
        String plain = HexFormat.of().formatHex(StatArchive.ddHit(arc, 51));
        assertEquals(plain.replace("33010000670000000", "33010000670200000") + "040000404001000000", out);
        assertEquals(plain, HexFormat.of().formatHex(StatArchive.ddHit(arc, 51, 4, 0, 1)));
        // T3 directions of the same capture (attacker -> monster): 4 / 6 / 5 / 5
        assertEquals(4, MonsterAi.pushDir(111, 131, 130, 130));
        assertEquals(6, MonsterAi.pushDir(122, 171, 124, 176));
        assertEquals(5, MonsterAi.pushDir(94, 174, 87, 179));
        assertEquals(5, MonsterAi.pushDir(449, 433, 446, 437));
    }
}
