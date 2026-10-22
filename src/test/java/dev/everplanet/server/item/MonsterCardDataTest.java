package dev.everplanet.server.item;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.data.DataRoot;
import org.junit.jupiter.api.Test;

import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** monster card drops (WORK.md 4.98): MonsterCardTable / MonsterCardSetup and the ItemClass 115 card items. */
class MonsterCardDataTest {

    @Test
    void tables() {
        ReferenceData.require("extracted/official/GameDb/@kr/MonsterCardTable.bml.xml");
        MonsterCardData d = new MonsterCardData(new DataRoot(ReferenceData.root()));
        assertTrue(d.size() >= 90, "cards with a monster: " + d.size());
        MonsterCardData.Card slime = d.card(3010001L);
        assertEquals(1, slime.id());
        assertEquals(208101001L, slime.item());
        assertEquals(208201001L, slime.goldItem());
        assertEquals(10485.0 / (1 << 20), slime.dropPb(), 1e-12);
        assertEquals(0.05, slime.goldPb(), 1e-4);
        assertTrue(d.disabled("i50:1"));
        assertTrue(d.disabled("n8:5"));
        assertFalse(d.disabled("n1:1"));
        assertNull(d.roll(3010001L, "i50:1", 0, new SplittableRandom(1)), "no cards in a disabled map");
        SplittableRandom rng = new SplittableRandom(3);
        int n = 0;
        int gold = 0;
        for (int i = 0; i < 200_000; i++) {
            Long c = d.roll(3010001L, "n1:1", 0, rng);
            if (c != null) {
                n++;
                gold += c == 208201001L ? 1 : 0;
            }
        }
        assertTrue(n > 1700 && n < 2300, "about 1 %: " + n);
        assertTrue(gold > 50 && gold < 160, "about 5 % of them gold: " + gold);
    }
}
