package dev.everplanet.server.game;

import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.LongStream;

import static dev.everplanet.server.game.GameScenario.EMPTY_INVENTORY;
import static dev.everplanet.server.game.GameScenario.answer;
import static dev.everplanet.server.game.GameScenario.hash;
import static dev.everplanet.server.game.GameScenario.hex;
import static dev.everplanet.server.game.GameScenario.u32;
import static dev.everplanet.server.game.GameScenario.unhex;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 장비 주문서 5종 (WORK.md 4.102 / 4.117). The expected answers are written out here from the K readers: PrEnchantItem /
 * PrGemSocketExtend [u32 code][archive] (0x7b5730 / 0x7b5560), PrEnhanceScroll / PrIncreaseSafety [u32 code][u32 slot][archive]
 * (0x7ae320 / 0x7ae490), PrItemUnidentify [u8 ok][u32 slot][archive] (0x7b5360). Not captured, not seen in K yet.
 */
class ScrollHandlersTest {

    @TempDir
    static Path saves;
    private static GameScenario sc;

    /** 한손검 grade 1 / grade 4 (ItemTable b46), 상의 grade 1. */
    private static final long SWORD = 201311001;
    private static final long SWORD_G4 = 201311301;
    private static final long TOP = 201011001;

    private static final long ENCHANT_WEAPON = 203100007;            // 힘 강화 주문서 II(무기), 50 %, b63 192
    private static final long ENHANCE = 203140007;                   // 강화 +1 주문서 I(55%), b61 090909ffffff
    private static final long ENHANCE_ANY = 203140009;               // 강화 +1 주문서 III(15%), no b61
    private static final long SAFETY = 203052018;                    // 강화 보호 증가 주문서 I(70%), b61 040404040404
    private static final long UNIDENTIFY = 253902018;                // 장비 판별 초기화 주문서
    private static final long POTION = 203140010;                    // some other scroll class (99)

    private static final int SLOT = 230;
    private static final int MAX_TRIES = 200;

    @BeforeAll
    static void start() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.seed = 4117L;
        sc = GameScenario.entered(b);
    }

    @AfterAll
    static void stop() throws IOException {
        sc.close();
    }

    private static Inventory inv() {
        return sc.server.context().character().get().inventory();
    }

    /** [05][item][u16 sub 0x5c][i16 durability 30][level][safety][sockets 82 01 00 gem]: identified equipment with a gem. */
    private static byte[] equipment(long item, int level, int safety) {
        return unhex("05" + u32(item) + "5c00" + "1e00" + String.format("%02x%02x", level, safety) + "8201" + "00" + u32(204000001));
    }

    private static void put(long item, int level, int safety) {
        inv().put(SLOT, item, 1, equipment(item, level, safety));
    }

    private static byte[] ask(String cls, long a, long b) throws IOException {
        return answer(sc.send(PacketWriter.message(cls).u32(a).u32(b)), "Pr" + cls.substring(2));
    }

    private static String slot16(int slot) {
        return hex(new PacketWriter(2).u16(slot).toBytes());
    }

    /** the archive of an answer with entries: mask byte 12 = 04, u8 0, u32 n, the entries. */
    private static String entries(String... e) {
        return "00".repeat(12) + "04" + "0000" + "00" + u32(e.length) + String.join("", e);
    }

    private static String removed(int slot) {
        return "05" + slot16(slot) + "01";
    }

    private static String updated(byte[] rec) {
        return "07" + slot16(SLOT) + hex(rec);
    }

    /** a refusal: this answer, the equipment as it was and no scroll used. */
    private static void refused(String want, String cls, long a, long b, long scroll) throws IOException {
        byte[] before = inv().recordAt(SLOT);
        int scrolls = inv().countOf(scroll);
        assertEquals(want, hex(ask(cls, a, b)));
        assertEquals(hex(before), hex(inv().recordAt(SLOT)), "the equipment is unchanged");
        assertEquals(scrolls, inv().countOf(scroll), "no scroll used");
    }

    private interface Roll {
        /** one use with a fresh scroll in {@code scrollSlot}; true = the roll succeeded. */
        boolean use(int scrollSlot) throws IOException;
    }

    /** repeats until both a success and a failure were seen (the server's RNG is seeded). */
    private static void bothOutcomes(long scroll, Roll roll) throws IOException {
        boolean ok = false;
        boolean fail = false;
        for (int i = 0; i < MAX_TRIES && !(ok && fail); i++) {
            int before = inv().countOf(scroll);
            int s = sc.give(scroll);
            assertEquals(before + 1, inv().countOf(scroll));
            if (roll.use(s)) {
                ok = true;
            } else {
                fail = true;
            }
            assertEquals(before, inv().countOf(scroll), "the scroll is used up either way");
        }
        assertTrue(ok && fail, "success " + ok + ", failure " + fail);
    }

    @Test
    @DisplayName("PqEnchantItem [equipment slot][scroll item]: 0 / 589, refusals 588 / 590 / 591 / 592 / 148")
    void enchant() throws IOException {
        String ans = hash("PrEnchantItem");
        put(SWORD, 3, 2);
        refused(ans + u32(591) + EMPTY_INVENTORY, "PqEnchantItem", SLOT, ENCHANT_WEAPON, ENCHANT_WEAPON);    // no scroll
        bothOutcomes(ENCHANT_WEAPON, s -> {
            put(SWORD, 3, 2);
            byte[] before = inv().recordAt(SLOT);
            String got = hex(ask("PqEnchantItem", SLOT, ENCHANT_WEAPON));
            byte[] after = inv().recordAt(SLOT);
            if (got.startsWith(ans + u32(589))) {
                assertEquals(ans + u32(589) + entries(removed(s)), got);
                assertEquals(hex(before), hex(after));
                return false;
            }
            // sub 0x5c | 0x80, the scroll id after the sockets
            assertEquals("05" + u32(SWORD) + "dc00" + hex(before).substring(14) + u32(ENCHANT_WEAPON), hex(after));
            assertEquals(ans + u32(0) + entries(removed(s), updated(after)), got);
            return true;
        });
        sc.give(ENCHANT_WEAPON);
        put(TOP, 0, 0);
        refused(ans + u32(590) + EMPTY_INVENTORY, "PqEnchantItem", SLOT, ENCHANT_WEAPON, ENCHANT_WEAPON);    // a weapon scroll on a top
        refused(ans + u32(588) + EMPTY_INVENTORY, "PqEnchantItem", SLOT + 1, ENCHANT_WEAPON, ENCHANT_WEAPON); // an empty slot
        sc.give(POTION);
        refused(ans + u32(592) + EMPTY_INVENTORY, "PqEnchantItem", SLOT, POTION, POTION);                      // another class
        put(SWORD, 0, 0);
        lock();
        refused(ans + u32(148) + EMPTY_INVENTORY, "PqEnchantItem", SLOT, ENCHANT_WEAPON, ENCHANT_WEAPON);
    }

    private static void lock() {
        inv().lock(SLOT, ItemRecord.packDate(LocalDateTime.now().plusDays(2)));
    }

    @Test
    @DisplayName("PqEnhanceScroll [scroll slot][equipment slot] (reversed): 0 / 1, refusals 479 / 480 / 477 / 148")
    void enhanceScroll() throws IOException {
        String ans = hash("PrEnhanceScroll");
        bothOutcomes(ENHANCE, s -> {
            put(SWORD, 9, 2);                                          // K text: up to level 9
            byte[] before = inv().recordAt(SLOT);
            String got = hex(ask("PqEnhanceScroll", s, SLOT));
            byte[] after = inv().recordAt(SLOT);
            if (got.startsWith(ans + u32(1))) {
                assertEquals(ans + u32(1) + u32(SLOT) + entries(removed(s)), got);
                assertEquals(hex(before), hex(after), "K text: no break, no safety count lost");
                return false;
            }
            assertEquals(hex(equipment(SWORD, 10, 2)), hex(after));
            assertEquals(ans + u32(0) + u32(SLOT) + entries(removed(s), updated(after)), got);
            return true;
        });
        int scroll = sc.give(ENHANCE);
        put(SWORD, 10, 2);
        refused(ans + u32(480) + u32(SLOT) + EMPTY_INVENTORY, "PqEnhanceScroll", scroll, SLOT, ENHANCE);    // over b61 09
        put(SWORD_G4, 0, 2);
        refused(ans + u32(480) + u32(SLOT) + EMPTY_INVENTORY, "PqEnhanceScroll", scroll, SLOT, ENHANCE);    // grade 4: b61 ff
        put(SWORD, 0, 2);
        refused(ans + u32(479) + u32(scroll) + EMPTY_INVENTORY, "PqEnhanceScroll", SLOT, scroll, ENHANCE);   // slots the other way
        int any = sc.give(ENHANCE_ANY);
        put(SWORD, 20, 2);
        refused(ans + u32(477) + u32(SLOT) + EMPTY_INVENTORY, "PqEnhanceScroll", any, SLOT, ENHANCE_ANY);
        put(SWORD, 0, 2);
        lock();
        refused(ans + u32(148) + u32(SLOT) + EMPTY_INVENTORY, "PqEnhanceScroll", scroll, SLOT, ENHANCE);
        put(SWORD, 0, 2);
        inv().lock(scroll, ItemRecord.packDate(LocalDateTime.now().plusDays(2)));       // the scroll itself is locked
        refused(ans + u32(148) + u32(SLOT) + EMPTY_INVENTORY, "PqEnhanceScroll", scroll, SLOT, ENHANCE);
    }

    @Test
    @DisplayName("[K item text '강화 레벨 4 이하'] PqIncreaseSafety: b61 limits the enhancement level, not the count; 0 / 476, 475 / 474 / 148")
    void increaseSafety() throws IOException {
        String ans = hash("PrIncreaseSafety");
        bothOutcomes(SAFETY, s -> {
            put(SWORD, 4, 9);                                          // level 4 is allowed, a count above b61 too
            byte[] before = inv().recordAt(SLOT);
            String got = hex(ask("PqIncreaseSafety", SLOT, SAFETY));
            byte[] after = inv().recordAt(SLOT);
            if (got.startsWith(ans + u32(476))) {
                assertEquals(ans + u32(476) + u32(SLOT) + entries(removed(s)), got);
                assertEquals(hex(before), hex(after));
                return false;
            }
            assertEquals(hex(equipment(SWORD, 4, 10)), hex(after));
            assertEquals(ans + u32(0) + u32(SLOT) + entries(removed(s), updated(after)), got);
            return true;
        });
        sc.give(SAFETY);
        put(SWORD, 5, 0);
        refused(ans + u32(475) + u32(SLOT) + EMPTY_INVENTORY, "PqIncreaseSafety", SLOT, SAFETY, SAFETY);
        put(SWORD, 0, 127);                                            // the byte is signed in K
        refused(ans + u32(474) + u32(SLOT) + EMPTY_INVENTORY, "PqIncreaseSafety", SLOT, SAFETY, SAFETY);
        inv().put(SLOT, SWORD, 1, ItemRecord.create(SWORD, 1, 30));     // not identified: no count
        refused(ans + u32(475) + u32(SLOT) + EMPTY_INVENTORY, "PqIncreaseSafety", SLOT, SAFETY, SAFETY);
        put(SWORD, 0, 1);
        lock();
        refused(ans + u32(148) + u32(SLOT) + EMPTY_INVENTORY, "PqIncreaseSafety", SLOT, SAFETY, SAFETY);
    }

    @Test
    @DisplayName("PqGemSocketExtend: always 559 - the K item table has no ItemClass 100 scroll")
    void socketExtend() throws IOException {
        put(SWORD, 0, 1);
        sc.give(POTION);
        refused(hash("PrGemSocketExtend") + u32(559) + EMPTY_INVENTORY, "PqGemSocketExtend", SLOT, POTION, POTION);
    }

    @Test
    @DisplayName("[K item text: sockets and safety count are NOT reset] PqItemUnidentify is refused and destroys nothing")
    void unidentify() throws IOException {
        inv().put(SLOT, SWORD, 1, unhex("05" + u32(SWORD) + "5c00" + "1e00" + "0302" + "8200"));      // two empty sockets, no gem
        int scroll = sc.give(UNIDENTIFY);
        refused(hash("PrItemUnidentify") + "00" + u32(SLOT) + EMPTY_INVENTORY, "PqItemUnidentify", SLOT, scroll, UNIDENTIFY);
    }

    @Test
    @DisplayName("requests on a slot without editable equipment are answered: enhance 481, gem attach 554, gem detach 573")
    void noEquipmentIsAnswered() throws IOException {
        int empty = SLOT + 1;
        assertEquals(hash("PrEnhanceItem") + u32(481) + u32(empty) + "00".repeat(16),
                hex(answer(sc.send(PacketWriter.message("PqEnhanceItem").u32(empty).u32(0).u32(0)), "PrEnhanceItem")));
        assertEquals(hash("PrGemAttach") + u32(554) + "00".repeat(16), hex(ask("PqGemAttach", empty, 204000001)));
        assertEquals(hash("PrGemDetach") + u32(573) + "00".repeat(16),
                hex(answer(sc.send(PacketWriter.message("PqGemDetach").u32(empty).u8(0)), "PrGemDetach")));
    }

    @Test
    @DisplayName("an overlay without a stone socket (no record before the first save) takes an overlay option scroll")
    void overlayOption() throws IOException {
        var items = sc.server.context().services().data().items();
        long overlay = LongStream.range(200000000, 260000000).filter(i -> items.kRow(i) != null && Integer.valueOf(1).equals(flag(items.kRow(i), "b19"))
                && !items.takesMagicStone(i) && items.maxDurability(i) <= 0).findFirst().orElseThrow();
        long scroll = LongStream.range(200000000, 310000000).filter(i -> items.kRow(i) != null && Integer.valueOf(117).equals(items.itemClass(i))
                && items.kRow(i).get("b37") == null).findFirst().orElseThrow();
        inv().put(SLOT, overlay, 1, null);
        int s = sc.give(scroll);
        String got = hex(ask("PqEnchantItem", SLOT, scroll));
        String after = "05" + u32(overlay) + "8000" + u32(scroll);
        assertEquals(hash("PrEnchantItem") + u32(0) + entries(removed(s), updated(unhex(after))), got);
        assertEquals(after, hex(inv().recordAt(SLOT)));
    }

    private static Integer flag(com.fasterxml.jackson.databind.JsonNode row, String f) {
        return row.get(f) != null && dev.everplanet.server.data.Json.truthy(row.get(f)) ? 1 : 0;
    }

    @Test
    @DisplayName("PqEnhanceItem failure (469) with a safety count: one count less, the level stays")
    void enhanceFailureUsesSafety() throws IOException {
        for (int i = 0; i < MAX_TRIES; i++) {
            put(SWORD, 9, 2);
            byte[] got = answer(sc.send(PacketWriter.message("PqEnhanceItem").u32(SLOT).u32(0).u32(0)), "PrEnhanceItem");
            if (hex(got).startsWith(hash("PrEnhanceItem") + u32(469))) {
                assertEquals(hex(equipment(SWORD, 9, 1)), hex(inv().recordAt(SLOT)));
                assertEquals(hash("PrEnhanceItem") + u32(469) + u32(SLOT) + entries(updated(equipment(SWORD, 9, 1))), hex(got));
                return;
            }
            assertTrue(hex(got).startsWith(hash("PrEnhanceItem") + u32(468)), hex(got));
        }
        throw new AssertionError("no failure in " + MAX_TRIES + " tries");
    }
}
