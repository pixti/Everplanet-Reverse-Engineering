package dev.everplanet.server.character;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** vitality per EXP gain against the T1 captures (WORK.md 4.85). */
class VitalityTest {

    @Test
    void costMatchesT1() {
        // {gained, level before, vitality used} - kills and quest reports of T1 2026-09-29 / 10-04
        long[][] t1 = {
                {160, 3, 667}, {440, 3, 1834}, {480, 3, 2000}, {176, 4, 677}, {214, 4, 824},
                {156, 8, 459}, {168, 9, 467}, {180, 10, 474}, {322, 10, 848},
                {288, 11, 720}, {680, 11, 1700}, {576, 11, 1440}, {800, 11, 2000},
        };
        for (long[] r : t1) {
            assertEquals(r[2], Progression.vitalityCost(r[0], (int) r[1]), "gained " + r[0] + " at L" + r[1]);
        }
        assertEquals(0, Progression.vitalityCost(0, 5));
    }

    @Test
    void buffRatioStats() {
        var b = new dev.everplanet.server.skill.BuffData(new dev.everplanet.server.data.DataRoot(dev.everplanet.server.ReferenceData.root()));
        assertEquals(java.util.Map.of(40, 1.0, 43, 1.0), b.ratioStats(1013022), "사냥 경험치 2배 + 기력 보호");
        assertEquals(1.0, b.ratioStats(1301040).get(54), "행운의 부적 I: item drop x2");
        assertEquals(1.0, b.ratioStats(1118534).get(55), "card drop x2");
        assertEquals(0.5, b.ratioStats(1118014).get(41), 1e-6, "경험자의 쿠키 I: +50 % xp");
    }

    @Test
    void dailyRefill() {
        assertEquals(2_000_000, Progression.refilledVitality(0));
        assertEquals(4_000_000, Progression.refilledVitality(3_000_000));
        assertEquals(4_000_000, Progression.refilledVitality(4_000_000));
    }
}
