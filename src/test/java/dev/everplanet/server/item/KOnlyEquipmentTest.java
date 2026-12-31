package dev.everplanet.server.item;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Json;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** items of the K ItemTable that the T1 table lacks are read from their K row (WORK.md 4.118). */
class KOnlyEquipmentTest {

    /** 기세의 불사 갑옷: K b52 110, b44 90, b46 3, b45 40, b38 90, b40 [6, 09152d2e2f30]; not in the T1 table. */
    private static final long ARMOR = 201011675;

    private final DataRoot root = new DataRoot(ReferenceData.root());
    private final ItemData data = new ItemData(root);

    private static Map<String, String> save(String rec) {
        return Map.of("230", rec);
    }

    private String load(String rec) {
        return HexFormat.of().formatHex(Inventory.fromSave(data, 24, save(rec), 0, null).recordAt(230));
    }

    @Test
    @DisplayName("[K ItemTable] all 146 K-only equipment items have their durability, level, grade, class and jobs")
    void fields() {
        DttbTable k = root.kTable("ItemTable");
        DttbTable t1 = root.t1Table("ItemTable");
        int n = 0;
        for (JsonNode r : k.rows()) {
            long id = Json.asLong(r.get("id"));
            if (t1.row(id) != null || !Json.truthy(r.get("b52"))) {
                continue;
            }
            n++;
            assertEquals(Json.asLong(r.get("b52")), data.maxDurability(id), "durability of " + id);
            assertEquals(Json.intOr(r.get("b44"), 0), data.itemLevel(id), "level of " + id);
            assertEquals(Math.max(1, Json.intOr(r.get("b46"), 1)), data.grade(id), "grade of " + id);
            assertEquals((int) Json.asLong(r.get("b45")), data.equipInfo(id).itemClass(), "class of " + id);
            assertTrue(data.known(id));
        }
        assertEquals(146, n);
        ItemData.EquipInfo info = data.equipInfo(ARMOR);
        assertEquals(90, info.minLevel());
        assertArrayEquals(HexFormat.of().parseHex("09152d2e2f30"), info.jobs());
        assertTrue(new RepairCost(data).itemValue(ARMOR).value() > 0);
    }

    @Test
    @DisplayName("the fallback changes no item of the T1 table: both tables agree in the fields it reads")
    void sharedRows() {
        DttbTable k = root.kTable("ItemTable");
        List<String> differ = new ArrayList<>();
        for (JsonNode r : root.t1Table("ItemTable").rows()) {
            JsonNode kr = k.row(Json.asLong(r.get("id")));
            for (String f : kr == null ? List.<String>of() : List.of("b15", "b16", "b18", "b19", "b38", "b39", "b40", "b41", "b44", "b45", "b46", "b52")) {
                if (!Objects.equals(r.get(f), kr.get(f))) {
                    differ.add(r.get("id") + " " + f);
                }
            }
        }
        assertEquals(List.of(), differ);
    }

    @Test
    @DisplayName("K-only equipment is given with an equipment object; one saved without it gets full durability, its other fields kept")
    void records() {
        Inventory inv = Inventory.fromSave(data, 24, Map.of(), 0, null);
        assertEquals(1, inv.add(ARMOR, 1).added());
        assertEquals("05db31fb0b04006e00", HexFormat.of().formatHex(inv.recordAt(200)));

        assertEquals("05db31fb0b04006e00", load("01db31fb0b"));
        assertEquals("55db31fb0b04006e00" + "10b00102" + "01000000", load("51db31fb0b" + "10b00102" + "01000000"));
        assertEquals("05db31fb0b04000500", load("05db31fb0b04000500"), "a worn one stays as it is");
        assertEquals("0101000000", load("0101000000"), "other items stay as they are");
    }
}
