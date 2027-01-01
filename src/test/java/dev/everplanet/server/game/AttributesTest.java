package dev.everplanet.server.game;

import dev.everplanet.server.TestServers;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.character.Progression;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.skill.SkillData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** the attributes of server-computed damage follow the client's own report (WORK.md 4.123); values = captured reports. */
class AttributesTest {

    private static final List<String> NAMES = List.of("str", "itl", "dex", "agi", "sta");
    /** 별의 축복 1: 모든 기본 능력치 5 증가. */
    private static final long BLESSING = 1013001;

    @TempDir
    Path saves;

    private GameScenario sc;
    private GameSession s;
    private PlayerCharacter pc;

    @BeforeEach
    void enter() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.planetBuffOnEntry = false;
        sc = GameScenario.entered(b);
        s = (GameSession) sc.server.context().gameConnection();
        pc = sc.server.context().character().get();
    }

    @AfterEach
    void leave() throws IOException {
        sc.close();
    }

    private void be(String cls, int level) {
        pc.setJob(IntStream.range(0, 256).filter(j -> cls.equals(Progression.jobClass(j))).findFirst().orElseThrow());
        pc.setProgress(level, 0);
    }

    private void report(int level, int... v) throws IOException {
        String t = String.format("<LNFO l='%d' x='0.1' mhp='500' mmp='200' pmd='40' pdef='200' str='%d' itl='%d' dex='%d' agi='%d' sta='%d' ti='0' />",
                level, v[0], v[1], v[2], v[3], v[4]);
        sc.send(PacketWriter.message("PuLeaveLog_LevelInfo").bytes(t.getBytes(StandardCharsets.UTF_16LE)));
    }

    private List<Integer> now() {
        return NAMES.stream().map(n -> Attributes.value(s, n)).toList();
    }

    @Test
    @DisplayName("[T1] without a report: the level's table values, the blessing adds 5; they equal the captured reports")
    void table() {
        be("vampire", 4);
        assertEquals(List.of(57, 11, 31, 23, 24), now(), "T1 L4 report");
        s.buffs().on(BLESSING, "test");
        assertEquals(List.of(62, 16, 36, 28, 29), now(), "T1 L4 report with the blessing");
        s.buffs().off(BLESSING, "test");
        assertEquals(List.of(57, 11, 31, 23, 24), now());
    }

    @Test
    @DisplayName("[T1] a report made with the blessing on leaves nothing over when the blessing ends")
    void blessing() throws IOException {
        be("vampire", 5);
        s.buffs().on(BLESSING, "test");
        report(5, 65, 16, 38, 29, 31);
        assertEquals(List.of(65, 16, 38, 29, 31), now());
        s.buffs().off(BLESSING, "test");
        pc.setProgress(6, 0);
        assertEquals(List.of(62, 11, 34, 25, 26), now(), "T1 L6 report");
    }

    @Test
    @DisplayName("weapon attack = the worn weapon's ItemTable value (+ the sub weapon's), the level estimate without one")
    void weapon() {
        be("archer", 10);
        pc.inventory().snapshot().keySet().stream().filter(k -> k == 17).forEach(k -> pc.inventory().remove(k, 1));
        pc.inventory().put(16, 201333603, 1, null);                 // 깨달음의 단궁 L10
        assertEquals(60.48, SkillHandlers.weaponAttack(s), 0.01);
        pc.inventory().put(16, 201515001, 1, null);                 // 수습 뱀파이어 망치
        assertEquals(41.6, SkillHandlers.weaponAttack(s), 0.01);
        assertEquals(2 * 41.6 + 7, SkillHandlers.termsDamage(s, new SkillData.DamageTerms(2, 7, 0, 0)), 0.01);
        pc.inventory().put(17, 201172001, 1, null);                 // 호수 꽃 시집: subWeaponDps
        assertEquals(41.6 + Float.intBitsToFloat(1108722319), SkillHandlers.weaponAttack(s), 0.01);
        pc.inventory().put(16, 203010001, 1, null);                 // no weapon
        assertEquals(3.2 * 10 + 28.8, SkillHandlers.weaponAttack(s), 1e-9);
    }

    @Test
    @DisplayName("[T3] equipment / passives: the rest of the report stays over a level up and a save")
    void rest() throws IOException {
        be("archer", 70);
        report(70, 131, 68, 228, 134, 110);
        assertEquals(List.of(131, 68, 228, 134, 110), now());
        assertEquals(30.0, pc.toSave().cstats.get("plus_dex"));
        assertEquals(228, SkillHandlers.termsDamage(s, new SkillData.DamageTerms(0, 0, 76, 1)), 1e-9, "dex x 1.0");
        pc.setProgress(71, 0);
        assertEquals(s.data().progression().baseAttr(pc.job(), 71, "dex") + 30, Attributes.value(s, "dex"));
        be("vampire", 13);
        report(13, 82, 14, 42, 32, 33);
        assertEquals(List.of(82, 14, 42, 32, 33), now(), "T1 L13 after 힘 단련 (힘 +5)");
        sc.send(PacketWriter.message("PuLeaveLog_LevelInfo").bytes("<LNFO l='13' mhp='500' mmp='200' />".getBytes(StandardCharsets.UTF_16LE)));
        assertEquals(List.of(82, 14, 42, 32, 33), now(), "a report without attributes keeps them");
    }
}
