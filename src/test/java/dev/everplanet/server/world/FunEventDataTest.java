package dev.everplanet.server.world;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.data.DataRoot;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** WORK.md 4.106: the '[상시]' events of K GameDb FunEventTableLocal (data only, no server). */
class FunEventDataTest {

    private static FunEventData d;

    @BeforeAll
    static void load() {
        ReferenceData.require("extracted/official/GameDb/@kr/FunEventTableLocal.bml.xml");
        d = FunEventData.load(new DataRoot(ReferenceData.root()));
    }

    @Test
    @DisplayName("[K GameDb data] 17 spawns (16 NPCs + 1 reactor), 3 drops, quest 65")
    void counts() {
        assertEquals(17, d.spawns().size());
        assertEquals(1, d.spawns().stream().filter(FunEventData.Spawn::reactor).count());
        assertEquals(List.of(206040070L, 206040071L, 203056001L), d.drops().stream().map(FunEventData.Drop::item).toList());
        assertEquals(0.0001, d.drops().get(0).pb(), 1e-12);
        assertEquals(0.0001, d.drops().get(1).pb(), 1e-12);
        assertEquals(41.0 / (1 << 20), d.drops().get(2).pb(), 1e-15);
        assertEquals(List.of(65L), d.quests());
    }

    @Test
    @DisplayName("[K table notation] pb 'P41' = 41 / 2^20, 'F0.0001' = 0.0001, empty = 0")
    void probabilities() {
        assertEquals(41.0 / (1 << 20), FunEventData.prob("P41"), 1e-15);
        assertEquals(0.0001, FunEventData.prob("F0.0001"), 1e-12);
        assertEquals(0.0, FunEventData.prob(""));
        assertEquals(0.0, FunEventData.prob(null));
    }

    @Test
    @DisplayName("[K GameDb data] n8:1 (2049): 시튼 + 황비린내 in table order, the 스쿨플래닛 포털 reactor; n1:7 (263): 모코")
    void spawnsOnMaps() {
        List<FunEventData.Spawn> npcs = d.spawnsOn(2049, false);
        assertEquals(List.of(4081166L, 4000040L), npcs.stream().map(FunEventData.Spawn::id).toList());
        assertArrayEquals(new double[] {189, 178, 0}, npcs.get(0).pos());
        assertArrayEquals(new double[] {176, 176, 0}, npcs.get(1).pos());
        List<FunEventData.Spawn> reactors = d.spawnsOn(2049, true);
        assertEquals(1, reactors.size());
        assertEquals(15080264L, reactors.get(0).id());
        assertArrayEquals(new double[] {164.5, 198, 0}, reactors.get(0).pos());
        List<FunEventData.Spawn> n17 = d.spawnsOn(263, false);
        assertEquals(List.of(4010051L), n17.stream().map(FunEventData.Spawn::id).toList());
        assertArrayEquals(new double[] {105, 129, 0}, n17.get(0).pos());
        assertTrue(d.spawnsOn(263, true).isEmpty());
    }
}
