package dev.everplanet.server.game;

import dev.everplanet.server.TestServers;
import dev.everplanet.server.item.CraftData;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;

import static dev.everplanet.server.game.GameScenario.EMPTY_INVENTORY;
import static dev.everplanet.server.game.GameScenario.answer;
import static dev.everplanet.server.game.GameScenario.hash;
import static dev.everplanet.server.game.GameScenario.hex;
import static dev.everplanet.server.game.GameScenario.u32;
import static dev.everplanet.server.game.GameScenario.unhex;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** a full bag refuses a gem detach (564) and a decomposition (489) before anything is taken (WORK.md 4.118). */
class FullBagTest {

    @TempDir
    Path saves;

    private static final long SWORD = 201311001;
    private static final long GEM = 204000001;
    private static final int SLOT = 230;

    /** fills every free slot of the bag of {@code item} with full stacks of {@code filler}; returns one filled slot. */
    private static int fill(Inventory inv, long item, long filler) {
        int bag = inv.bagFor(item);
        int last = -1;
        for (int s = bag; s < bag + inv.bagSize(bag); s++) {
            if (inv.itemAt(s) == null) {
                inv.put(s, filler, 1, null);
                last = s;
            }
        }
        return last;
    }

    private static String detach(GameScenario sc) throws IOException {
        return hex(answer(sc.send(PacketWriter.message("PqGemDetach").u32(SLOT).u8(0)), "PrGemDetach"));
    }

    @Test
    @DisplayName("[K codes 564 LgemSocket_NoEmptySlotInBag] gem detach with a full gem bag: refused, gem and star dust kept; works after a slot is freed")
    void gemDetach() throws IOException {
        try (GameScenario sc = GameScenario.entered(TestServers.config(saves))) {
            Inventory inv = sc.server.context().character().get().inventory();
            sc.give(CraftData.STAR_DUST, 100);
            byte[] rec = unhex("05" + u32(SWORD) + "4400" + "1e00" + "8201" + "00" + u32(GEM));
            inv.put(SLOT, SWORD, 1, rec);
            int slot = fill(inv, GEM, 1);
            int dust = inv.countOf(CraftData.STAR_DUST);
            assertEquals(hash("PrGemDetach") + u32(564) + "00".repeat(16), detach(sc));
            assertEquals(hex(rec), hex(inv.recordAt(SLOT)));
            assertEquals(dust, inv.countOf(CraftData.STAR_DUST));

            inv.remove(slot, 1);
            assertTrue(detach(sc).startsWith(hash("PrGemDetach") + u32(0)));
            assertEquals(1, inv.countOf(GEM));
            assertEquals("05" + u32(SWORD) + "4400" + "1e00" + "8200", hex(inv.recordAt(SLOT)));
            assertTrue(inv.countOf(CraftData.STAR_DUST) < dust);
        }
    }

    @Test
    @DisplayName("[K code 489 Ldecompose_InvenFull] decomposition without room for the star dust: refused, the item stays")
    void decompose() throws IOException {
        try (GameScenario sc = GameScenario.entered(TestServers.config(saves))) {
            Inventory inv = sc.server.context().character().get().inventory();
            inv.removeItem(CraftData.STAR_DUST, inv.countOf(CraftData.STAR_DUST));
            inv.put(SLOT, SWORD, 1, unhex("05" + u32(SWORD) + "0400" + "1e00"));
            int slot = fill(inv, CraftData.STAR_DUST, 1);
            PacketWriter req = PacketWriter.message("PqDecomposeItem").u32(SLOT);
            assertEquals(hash("PrDecomposeItem") + u32(489) + EMPTY_INVENTORY, hex(answer(sc.send(req), "PrDecomposeItem")));
            assertEquals(SWORD, inv.itemAt(SLOT));

            inv.remove(slot, 1);
            assertTrue(hex(answer(sc.send(PacketWriter.message("PqDecomposeItem").u32(SLOT)), "PrDecomposeItem")).startsWith(hash("PrDecomposeItem") + u32(482)));
            assertTrue(inv.countOf(CraftData.STAR_DUST) > 0);
            assertNull(inv.itemAt(SLOT));
        }
    }
}
