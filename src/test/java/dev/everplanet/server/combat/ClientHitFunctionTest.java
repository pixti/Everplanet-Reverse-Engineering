package dev.everplanet.server.combat;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.collision.ChiFormats;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.skill.SkillData;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.HashMap;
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
}
