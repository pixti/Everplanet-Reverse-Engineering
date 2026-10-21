package dev.everplanet.server.item;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.data.DataRoot;
import org.junit.jupiter.api.Test;

import java.util.SplittableRandom;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** the world drop tables (WORK.md 4.89): counts, picks around the monster level, presets of the rolled grade. */
class WorldDropDataTest {

    @Test
    void tables() {
        DataRoot root = new DataRoot(ReferenceData.root());
        WorldDropData wd = new WorldDropData(root);
        ItemData items = new ItemData(root);
        assertTrue(wd.poolSize() > 1000, "ItemTable b21 pool");
        SplittableRandom rng = new SplittableRandom(7);
        int drops = 0;
        for (int i = 0; i < 100_000; i++) {
            drops += wd.count(0, "normal", rng);
        }
        // field normal: 0 .. 5 items with 0.964 / 0.036 (difficulty 0 n0 table)
        assertTrue(drops > 3_000 && drops < 4_200, "about 3.6 % of normal kills: " + drops);
        assertEquals(1, wd.count(0, "veteran", rng) >= 1 ? 1 : 0, "a veteran always drops");
        int presets = 0;
        int none = 0;
        for (int i = 0; i < 2_000; i++) {
            WorldDropData.Drop d = wd.pick("n1", "rankNormal", 20, rng);
            if (d == null) {          // a kind without items around L20 (ornaments: 20 in the pool)
                none++;
                continue;
            }
            int lv = items.itemLevel(d.item());
            assertTrue(lv >= 15 && lv <= 25, "item level " + lv + " of " + d.item());
            if (d.preset() != null) {
                presets++;
                assertTrue(items.presetGrade(d.preset()) >= 2, "a preset of an uncommon or better grade");
            }
        }
        assertTrue(none < 400, "most picks find an item: " + none + " empty");
        assertTrue(presets > 400, "uncommon .. epic rolls carry presets: " + presets);
    }

    @Test
    void starDrops() {
        StarDropData sd = new StarDropData(new DataRoot(ReferenceData.root()));
        assertTrue(sd.rowCount() > 20, "kr rows of GameConstDb_StarDrop");
        assertEquals(0.004, StarDropData.chance(10, 0.004, 80, 0.006, 10), 1e-12);
        assertEquals(0.005, StarDropData.chance(10, 0.004, 80, 0.006, 45), 1e-12, "linear between the two ends");
        assertEquals(0.0, StarDropData.chance(10, 0.004, 80, 0.006, 81));
    }
}
