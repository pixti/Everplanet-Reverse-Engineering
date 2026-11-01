package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.combat.CombatData;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.item.ItemData;
import dev.everplanet.server.monster.MonsterCatalog;
import dev.everplanet.server.npc.NpcData;
import dev.everplanet.server.npc.NpcDialog;
import dev.everplanet.server.quest.QuestData;
import dev.everplanet.server.reactor.ReactorMachine;
import dev.everplanet.server.skill.BuffData;
import dev.everplanet.server.skill.SkillData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Data rules against the Python reference over (samples of) the whole tables: skills, buffs, reactor state machines,
 * NPC dialog machines, quest rules, monster data, NPC dialog answers, random item lists (golden/python-rules.json).
 */
class RulesGoldenTest {

    private static final ObjectMapper M = new ObjectMapper();
    private static JsonNode golden;
    private static GameServices services;

    @TempDir
    static Path saves;

    @BeforeAll
    static void load() throws Exception {
        golden = ReferenceData.goldenFile("python-rules.json");
        services = new GameServices(TestServers.config(saves).build(), new Random(1));
    }

    private static JsonNode tree(Object o) {
        return M.valueToTree(o);
    }

    /** numbers compared as doubles (Python floats / ints vs Java longs). */
    private static void same(JsonNode want, JsonNode got, String what) {
        if (want == null || want.isNull()) {
            assertEquals(true, got == null || got.isNull(), what + ": expected null, got " + got);
            return;
        }
        if (want.isNumber()) {
            assertNotNull(got, what);
            assertEquals(want.asDouble(), got.asDouble(), Math.abs(want.asDouble()) * 1e-9 + 1e-9, what);
            return;
        }
        if (want.isArray()) {
            assertEquals(want.size(), got.size(), what + " size: " + want + " vs " + got);
            for (int i = 0; i < want.size(); i++) {
                same(want.get(i), got.get(i), what + "[" + i + "]");
            }
            return;
        }
        assertEquals(want.asText(), got.asText(), what);
    }

    @Test
    void skills() {
        SkillData sd = services.data().skills();
        golden.path("skills").properties().forEach(e -> {
            long sid = Long.parseLong(e.getKey());
            JsonNode w = e.getValue();
            String k = "skill " + sid;
            assertEquals(w.path("mp1").asLong(), sd.mpCost(sid, 1), k + " mp1");
            assertEquals(w.path("mp3").asLong(), sd.mpCost(sid, 3), k + " mp3");
            assertEquals(w.path("fp").asLong(), sd.fpCost(sid, 1), k + " fp");
            same(w.path("gain"), tree(sd.fpGain(sid, 1)), k + " gain");
            assertEquals(w.path("cd").asLong(), sd.cooldownMs(sid), k + " cd");
            assertEquals(w.path("lcd").asLong(), sd.levelCooldownMs(sid, 2), k + " lcd");
            same(w.path("warp"), tree(sd.srWarp(sid, 1)), k + " warp");
            same(w.path("buff"), tree(sd.srBuff(sid, 1)), k + " buff");
            SkillData.Heal h = sd.heal(sid, 1);
            same(w.path("heal"), h == null ? null : tree(List.of(h.flags(), h.a(), h.b())), k + " heal");
            SkillData.MonsterSkill ms = sd.monsterSkill(sid);
            same(w.path("hit"), ms == null ? null : tree(java.util.Arrays.asList(ms.hitMs(), ms.mult())), k + " hit");
            SkillData.DamageCoef dc = sd.damageCoef(sid, 1);
            same(w.path("coef"), dc == null ? null : tree(List.of(dc.d(), dc.base(), dc.r())), k + " coef");
            // SrAreaEvent: Java reads the flag-bit layout (areaEvents below); the reference only knew two records
            assertEquals(w.path("targets").asInt(), sd.maxTargets(sid), k + " targets");
        });
    }

    /** SrAreaEvent flag-bit layout: values match the skill texts (5 / 6 hits, 4 m circles, 9 m projectile). */
    @Test
    void areaEvents() {
        SkillData sd = services.data().skills();
        assertEquals(new SkillData.Area(128, 1, (float) 2.2, 9.0), sd.area(2160003));
        assertEquals(new SkillData.Area(128, 2, 3.0, 0.0), sd.area(2160007));
        assertEquals(new SkillData.Area(1000, 12, 4.0, 0.0, true), sd.area(2010114));
        assertEquals(new SkillData.Area(1000, 6, 4.0, 0.0, true), sd.area(2020004));
        assertEquals(new SkillData.Area(400, 5, 3.0, 0.0), sd.area(2160011));
    }

    /** pets and decoys: T3 2030125 L7 -> PcMinionAppear 3000001 with buffs 1051586 / 1051561, speed 18.48; 2040004 L1 -> decoy L4 HP 76. */
    @Test
    void minions() {
        SkillData sd = services.data().skills();
        assertEquals(new SkillData.MinionSpawn(3000001, 43, -1), sd.minionSpawn(2030125, 7));
        assertEquals(new SkillData.MinionCommand(5, 2072001L | 3L << 32), sd.minionCommand(2030103, 3));
        assertEquals(new SkillData.MinionCommand(2, 0), sd.minionCommand(2050005, 1));
        assertEquals(4, sd.decoyLevel(2040004, 1));
        assertEquals(20.0, sd.castRadius(2072001, 3), 1e-6);
        var cd = services.data().combat();
        assertEquals(List.of(1051586L, 1051561L), cd.innateBuffs(3000001));
        assertEquals(Float.intBitsToFloat(0x4193d70a), cd.runSpeed(3000001, 0), 1e-4);
        assertEquals("76", cd.presetRow(4).get("maxHp"));
    }

    /** guardian orbs: buff 1060070 (2020108 L1) -> GuardianTable 23000001 attacking with 2071001 L1 '180' every 2 s. */
    @Test
    void guardians() {
        var bd = services.data().buffs();
        assertEquals(new dev.everplanet.server.skill.BuffData.Guardian(23000001, 2071001L | 1L << 32, 2000), bd.guardian(1060070));
        assertEquals(new dev.everplanet.server.skill.BuffData.Guardian(23000110, 2071002L | 10L << 32, 2000), bd.guardian(1060089));
        assertEquals(null, bd.guardian(1011001));
        SkillData sd = services.data().skills();
        assertEquals(List.of(0.0, 180.0), java.util.Arrays.stream(sd.damageAndBonus(2071001, 1)).boxed().toList());
        assertEquals(List.of(1.0, 507.0), java.util.Arrays.stream(sd.damageAndBonus(2071002, 1)).boxed().toList());
    }

    /** pull skills (PuCharUseSkill_ForceMove): SrForceMove [12, stop, ?] and their own SrBuff lists. */
    @Test
    void pullSkills() {
        SkillData sd = services.data().skills();
        assertEquals(List.of(1.0, 30.0), java.util.Arrays.stream(sd.pull(2010134, 1)).boxed().toList());
        assertEquals(List.of(2.0, 10.0), java.util.Arrays.stream(sd.pull(2160005, 3)).boxed().toList());
        assertEquals(null, sd.pull(2030010, 1));
        assertEquals(List.of(new SkillData.HitBuff(1021012, 1.0), new SkillData.HitBuff(1071171, 1.0), new SkillData.HitBuff(1071172, 1.0)),
                sd.skillBuffs(2010134, 1));
        assertEquals(List.of(new SkillData.HitBuff(1071219, 1.0)), sd.skillBuffs(2020119, 5));
    }

    /** on-hit buffs: 염화 L1 20 % -> linked buff 1071531 -> skill 2070005 L1 (damage); 정의 100 % -> 2070020 -> caster buff 1060225. */
    @Test
    void onHitBuffs() {
        var bd = services.data().buffs();
        SkillData sd = services.data().skills();
        assertEquals(new dev.everplanet.server.skill.BuffData.OnHit(209715 / 1048576.0, 1071531), bd.onHit(1071501));
        assertEquals(2070005L | 1L << 32, bd.linkedSkill(1071531));
        assertEquals(2070005L | 30L << 32, bd.linkedSkill(bd.onHit(1071530).linkedBuff()));
        assertEquals(null, sd.casterBuff(2070005, 1));
        assertEquals(1060225L, sd.casterBuff(bd.linkedSkill(bd.onHit(1060223).linkedBuff()) & 0xffffffffL, 1));
        assertEquals(null, bd.onHit(1011001));
        assertEquals(64, java.util.stream.LongStream.rangeClosed(1000000, 1200000).filter(b -> bd.row(b) != null && bd.onHit(b) != null).count());
    }

    /** taken-hit buffs: 번개 방패 1061161 reflects 힘 x 0.86 (source skill 2160110 L1), 극기 1060478 puts 1060479 on the holder. */
    @Test
    void takenHitBuffs() {
        var bd = services.data().buffs();
        var t = bd.taken(1061161);
        assertEquals(0.86, t.reflect(), 1e-6);
        assertEquals(74, t.attr());
        assertEquals(1060479, bd.taken(1060478).buff());
        assertEquals(1.0, bd.taken(1060478).chance(), 1e-9);
        assertEquals(1.0, bd.taken(1019113).reflect(), 1e-6);
        // 쇼크 (b22 mask 3): 5 hits, each 'deHp' extra (reader 0x434bd0 [count][HpDelta])
        var shock = bd.taken(1040076);
        assertEquals(5, shock.count());
        assertEquals(-100.0, shock.hit().amount(), 1e-6);
        assertEquals(2160110L | 1L << 32, services.data().skills().sourceSkill(1061161));
    }

    /** airship intro: the T1 entry tail 01 00 00 00 00 00 becomes the new-character tail 01 01 00 00 00 01 (T1 1/1). */
    @Test
    void introTail() {
        java.util.HexFormat hx = java.util.HexFormat.of();
        assertEquals("ffffffff00000000010100000001", hx.formatHex(EntryHandlers.withIntro(hx.parseHex("ffffffff00000000010000000000"))));
        assertEquals("ffffffff00000000030203000000", hx.formatHex(EntryHandlers.withIntro(hx.parseHex("ffffffff00000000030203000000"))));
    }

    /** BuffTable b16 type flags: the counts T3 #287 gives (brokenByDamage 353, brokenByMove 55, brokenByLogout 1,305). */
    @Test
    void buffTypeFlags() {
        var bd = services.data().buffs();
        assertEquals(4 | 8 | 32 | 64, bd.flags(1011064));
        assertEquals(4096, bd.flags(1060223));
        assertEquals(4096 | 2048, bd.flags(1071501));
        long[] counts = new long[3];
        for (long b = 1011001; b <= 1999999; b++) {
            if (bd.row(b) == null) {
                continue;
            }
            int f = bd.flags(b);
            counts[0] += (f & dev.everplanet.server.skill.BuffData.BROKEN_BY_DAMAGE) != 0 ? 1 : 0;
            counts[1] += (f & dev.everplanet.server.skill.BuffData.BROKEN_BY_MOVE) != 0 ? 1 : 0;
            counts[2] += (f & dev.everplanet.server.skill.BuffData.BROKEN_BY_LOGOUT) != 0 ? 1 : 0;
        }
        assertEquals(List.of(353L, 55L, 1305L), java.util.Arrays.stream(counts).boxed().toList());
    }

    /** quest items taken back when a quest ends (T3 #302): quest-tab items unless b16 isWithdrawableQuestItem = 0. */
    @Test
    void questWithdrawableItems() {
        var it = services.data().items();
        assertEquals(true, it.questWithdrawable(231000100));
        assertEquals(false, it.questWithdrawable(231028000));
        assertEquals(false, it.questWithdrawable(203010101));
    }

    /** profession practice: XP to the next level = vec[level - 1] of the client's expanded XpTable; recipe gap max 5. */
    @Test
    void professionXpAndGap() {
        var pd = services.data().professions();
        assertEquals(List.of(100, 100, 300, 300, 300, 400, 400, 500, 1400),
                java.util.stream.IntStream.of(1, 2, 3, 4, 5, 6, 20, 21, 200).map(pd::xpToNext).boxed().toList());
        assertEquals(true, pd.withinGap(1, 6, 1));
        assertEquals(false, pd.withinGap(1, 7, 1));
    }

    /** StringBag: script lines' #sb(Group.Key) become the Korean sentence (T3 #320). */
    @Test
    void stringBag() {
        var sb = services.data().stringBag();
        assertEquals("거기 서라, 좀!", sb.resolve("#sb(TextInRes.Tiger1)"));
        assertEquals("[에버플래닛] #sb(No.Such)", sb.resolve("[#sb(GameName)] #sb(No.Such)"));
        assertEquals("plain", sb.resolve("plain"));
    }

    /** SrBuff lists (client reader 0x8df9a0): attach / detach / caster; linked damage terms. */
    @Test
    void srBuffLists() {
        SkillData sd = services.data().skills();
        // 검기: caster 빛의 기운 inside the SrDamage, nothing on the target
        var g = sd.hitBuffSet(2010214, 1);
        assertEquals(List.of(), g.attach());
        assertEquals(List.of(new SkillData.HitBuff(1060226, 1.0)), g.caster());
        // 휘둘러 치기: target stun (flags 5 + value) and caster 숨 고르기
        var w = sd.hitBuffSet(2030010, 1);
        assertEquals(1021013L, w.attach().get(0).buff());
        assertEquals(List.of(new SkillData.HitBuff(1071207, 1.0)), w.caster());
        // 얼음 망치: a detach list
        assertEquals(6, sd.hitBuffSet(2020135, 1).detach().size());
        // 괴성 (own SrBuff): shock + taunt on the targets, defence on the caster
        var r = sd.skillBuffSet(2010112, 1);
        assertEquals(List.of(1070023L, 1070003L), r.attach().stream().map(SkillData.HitBuff::buff).toList());
        assertEquals(1, r.caster().size());
        // bleed tick skill: attribute 74 x 0.05
        var t = sd.damageTerms(2070013, 1);
        assertEquals(74, t.attr());
        assertEquals(0.05, t.attrRatio(), 1e-6);
        assertEquals(0.0, sd.shapeRadius(2070013));
        assertEquals(12.0, sd.shapeRadius(2070015), 1e-6);
        assertEquals(2070013L | 1L << 32, services.data().buffs().linkedSkill(1071301));      // 출혈 L1 -> bleed tick L1
    }

    /** job heal 2020122 평온 L1: SrHeal [193, 240, 75, 0.3] = HP 240 + 지능 x 30 %. */
    @Test
    void jobHeal() {
        SkillData sd = services.data().skills();
        SkillData.Heal h = sd.heal(2020122, 1);
        assertEquals(240, SkillData.healAmounts(h, 1000, 1000).hp());
        assertEquals(Float.intBitsToFloat(1050253722), sd.healAttrRatio(2020122, 1), 1e-7);
        assertEquals(0.0, sd.healAttrRatio(2111105, 1));
        assertEquals(9, services.data().progression().baseAttr(5, 1, "itl"));
    }

    /** RecipeTable decoding: 10152001 힘 증가 보약 I (2 kinds of materials, 5 % great success x2), 10136012 five materials. */
    @Test
    void recipes() {
        var pd = services.data().professions();
        var r = pd.recipe(10152001);
        assertEquals(5, r.profession());
        assertEquals(5, r.level());
        assertEquals(203030001, r.product());
        assertEquals(1, r.count());
        assertEquals(2, r.greatCount());
        assertEquals(0.05, r.greatChance(), 1e-3);
        assertEquals(List.of("204321001x2", "204710001x1"), r.materials().stream().map(m -> m[0] + "x" + m[1]).toList());
        assertEquals(5, pd.recipe(10136012).materials().size());
    }

    /** monster skill ranges: [10, n, flags, min?, max?] - bomb 2064410 3..8 m, melee 2064409 2 m. */
    @Test
    void monsterSkillRanges() {
        SkillData sd = services.data().skills();
        assertEquals(3.0, sd.monsterSkill(2064410).minRange());
        assertEquals(8.0, sd.monsterSkill(2064410).maxRange());
        assertEquals(0.0, sd.monsterSkill(2064409).minRange());
        assertEquals(2.0, sd.monsterSkill(2064409).maxRange());
    }

    /** SrBuff inside SrDamage: 2030004 L1 puts 1021011 on the target 25 % of the time (T3: element on the hit monster). */
    @Test
    void attackDebuffs() {
        SkillData sd = services.data().skills();
        assertEquals(List.of(new SkillData.HitBuff(1021011, 0.25)), sd.hitBuffs(2030004, 1));
        assertEquals(1.0, sd.hitBuffs(2160008, 1).get(0).chance());
        var bd = services.data().buffs();
        assertEquals(new BuffData.Control(true, true, 1.0), bd.control(1021011));     // 기절
        assertEquals(new BuffData.Control(true, false, 1.0), bd.control(1040094));    // 얼어붙음: 이동불가
        assertEquals(0.6, bd.control(1021001).moveFactor(), 1e-6);                    // 빙결: 이동속도 40 % 감소
        assertEquals(1.0, bd.control(1011001).moveFactor());                          // +25 % is not a debuff
    }

    @Test
    void buffs() {
        BuffData bd = services.data().buffs();
        golden.path("buffs").properties().forEach(e -> {
            long id = Long.parseLong(e.getKey());
            BuffData.Next n = bd.next(id);
            same(e.getValue().path("next"), n == null ? null : tree(List.of(n.buff(), n.afterMs())), "buff " + id + " next");
            BuffData.Tick t = bd.tick(id);
            same(e.getValue().path("tick"), t == null ? null : tree(List.of(t.stat(), t.perTick(), t.tickMs(), t.durationMs())), "buff " + id + " tick");
        });
    }

    @Test
    void reactorMachines() {
        golden.path("reactors").properties().forEach(e -> {
            long rid = Long.parseLong(e.getKey());
            List<ReactorMachine.State> st = services.reactorMachine(rid);
            if (e.getValue().isNull()) {
                assertNull(st, "reactor " + rid + " does not parse in the reference");
                return;
            }
            assertNotNull(st, "reactor " + rid);
            ArrayNode got = M.createArrayNode();
            for (ReactorMachine.State s : st) {
                ArrayNode trs = M.createArrayNode();
                for (ReactorMachine.Trigger t : s.triggers()) {
                    ArrayNode tt = M.createArrayNode();
                    for (ReactorMachine.Transition x : t.transitions()) {
                        tt.add(tree(java.util.Arrays.asList(x.kind(), x.next(), x.probability(), x.actions().stream().map(Json::action).toList())));
                    }
                    trs.add(tree(java.util.Arrays.asList(t.type().name().toLowerCase(), t.ms(), t.signal(), tt)));
                }
                got.add(tree(java.util.Arrays.asList(s.name(), s.model(), s.spaceId(), s.radiusBits(), trs)));
            }
            same(e.getValue(), got, "reactor " + rid);
        });
    }

    @Test
    void npcDialogs() {
        NpcData nd = services.npcs();
        golden.path("npcs").properties().forEach(e -> {
            long id = Long.parseLong(e.getKey());
            NpcData.Dialog d = nd.dialog(id);
            if (e.getValue().isNull()) {
                assertNull(d == null ? null : d.states(), "npc " + id + " does not parse in the reference");
                return;
            }
            ArrayNode got = M.createArrayNode();
            for (NpcDialog.State s : d.states()) {
                got.add(tree(java.util.Arrays.asList(s.name(), s.text().length(), s.choices().stream().map(c -> java.util.Arrays.asList(c.next(), c.label())).toList(),
                        s.actions().stream().map(Json::action).toList(), s.script() != null && !s.script().isEmpty())));
            }
            same(e.getValue(), got, "npc " + id);
        });
    }

    @Test
    void quests() {
        QuestData qd = services.quests();
        golden.path("quests").properties().forEach(e -> {
            long q = Long.parseLong(e.getKey());
            QuestData.Rule r = qd.rule(q);
            JsonNode w = e.getValue();
            String k = "quest " + q;
            assertEquals(w.path("level").asInt(), r.level(), k);
            assertEquals(w.path("exp").asLong(), r.expUnits(), k);
            assertEquals(w.path("money").asLong(), r.money(), k);
            assertEquals(w.path("one").asBoolean(), r.chooseOne(), k);
            assertEquals(w.path("giver").asLong(), r.giver(), k);
            assertEquals(w.path("reporter").asLong(), r.reporter(), k);
            same(w.path("reward"), tree(r.reward().stream().map(x -> List.of(x.item(), x.count())).toList()), k + " reward");
            same(w.path("fixed"), tree(r.fixed().stream().map(x -> List.of(x.item(), x.count())).toList()), k + " fixed");
            same(w.path("accept"), tree(r.acceptItems().stream().map(x -> List.of(x.item(), x.count())).toList()), k + " accept");
            List<QuestData.Mission> ms = qd.missions(q);
            assertEquals(w.path("missions").size(), ms.size(), k + " missions");
            for (int i = 0; i < ms.size(); i++) {
                JsonNode wm = w.path("missions").get(i);
                assertEquals(wm.get(0).isNull() ? -1 : wm.get(0).asInt(), ms.get(i).kind(), k + " mission kind");
                assertEquals(wm.get(1).isNull() ? 0 : wm.get(1).asLong(), ms.get(i).target(), k + " mission target");
                assertEquals(wm.get(2).isNull() ? 0 : wm.get(2).asInt(), ms.get(i).count(), k + " mission count");
            }
        });
    }

    @Test
    void monsters() {
        MonsterCatalog mc = services.data().monsters();
        CombatData cd = services.data().combat();
        golden.path("monsters").properties().forEach(e -> {
            long mid = Long.parseLong(e.getKey());
            JsonNode w = e.getValue();
            String k = "monster " + mid;
            same(w.path("speed"), tree(java.util.Arrays.asList(mc.walk(mid), mc.run(mid))), k + " speed");
            assertEquals(w.path("aggressive").asBoolean(), mc.aggressive(mid), k);
            same(w.path("drops"), tree(mc.drops(mid).stream().map(d -> List.of(d.item(), d.quantity(), d.rate())).toList()), k + " drops");
            same(w.path("quest"), tree(mc.questDrops(mid).stream().map(d -> List.of(d.quest(), d.item(), d.rate())).toList()), k + " quest drops");
            JsonNode wa = w.path("attack");
            if (wa.isTextual()) {
                return;            // the reference raises (b31 layout) - Java skips that skill record instead (EverPlanet docs/java-server/WORK.md)
            }
            CombatData.AttackProfile ap = cd.attackProfile(mid, 10, 0);
            same(wa, ap == null ? null : tree(java.util.Arrays.asList(ap.attack(), ap.dps(), ap.melee(), ap.skills().stream()
                    .map(s -> java.util.Arrays.asList(s.skill(), s.skill64(), s.cooldownMs(), s.hitMs(), s.mult())).toList())), k + " attack");
        });
    }

    /** T1 monster forms: precast (11 monster precasts) and move stop (53). */
    @Test
    void monsterPrecastAndStop() {
        var sd = services.data().skills();
        assertEquals(1550, sd.precastMs(2061088));
        assertEquals(1550, sd.precastMs(2061453));
        assertEquals(3000, sd.precastMs(2061112));
        for (long plain : new long[] {2061022, 2061023, 2061010, 2061345, 2061309, 2061468}) {
            assertEquals(0, sd.precastMs(plain), "no precast " + plain);
        }
        assertEquals("89b234631460107020731f0001000000ff00000000",
                java.util.HexFormat.of().formatHex(dev.everplanet.server.protocol.GameMessages.skillPrecast(0x70106014L, 2061088L | 1L << 32)));
        assertEquals("e0958b270000000000000000000020010000000001000000f2201f00010000000000000000",
                java.util.HexFormat.of().formatHex(dev.everplanet.server.protocol.GameMessages.skillLearned(2040050, 1)));
        assertEquals("aa33ce28f2201f00", java.util.HexFormat.of().formatHex(dev.everplanet.server.protocol.GameMessages.haveLearnedSkill(2040050)));
        org.junit.jupiter.api.Assertions.assertTrue(services.data().jobSkills().freeUpTo(4, 3).contains(2040050L), "cadetRogue L3");
        org.junit.jupiter.api.Assertions.assertFalse(services.data().jobSkills().freeUpTo(4, 2).contains(2040050L));
        assertEquals("1244226a0600000063006f00750070006c00650000000000", java.util.HexFormat.of().formatHex(WorldScripts.uiOpen("couple", "")));
        assertEquals("0402083c1775f17f3e303d0058022801", java.util.HexFormat.of().formatHex(WorldScripts.npcCreated(0x7ff17517L, 4010046, 600, 296)));
        assertEquals("b2bdf56801d1112201ffff0000", java.util.HexFormat.of().formatHex(dev.everplanet.server.protocol.GameMessages.titleAcquired(19010001)));
        assertEquals(List.of(19010001L), services.quests().titles(44));
        assertEquals(List.of(19010002L), services.quests().titles(59));
        assertEquals("56e46205010c0000000000000000070000000175ce2000",
                java.util.HexFormat.of().formatHex(dev.everplanet.server.protocol.GameMessages.swapQuickSlot(12, 0, 0, 7, 1, 0x20ce75)));
        assertEquals("b6c5da3a0c201070000000002301fc0000",
                java.util.HexFormat.of().formatHex(dev.everplanet.server.protocol.GameMessages.moveStop(0x7010200cL, 0x123, 0xfc)));
    }

    /** CropTable: the T3 rose (seed 304009005, soil 250, 3 x 10 min, Superb 3..6 x 3 items). */
    @Test
    void crops() {
        var c = services.data().crops().bySeed(304009005);
        assertEquals(10015014, c.id());
        assertEquals(250, c.soil());
        assertEquals(30 * 60_000, c.growMs());
        assertEquals(3, c.superb().size());
        assertEquals(new dev.everplanet.server.planet.CropData.Result(304009003, 3, 6, 1.0), c.superb().get(1));
    }

    /** MonsterTable b5 -> fixed rank (T1 2/2 and T3 10/10 captured appears) with the GameConstDb HP rates 9 / 12. */
    @Test
    void fieldBossRanks() {
        CombatData cd = services.data().combat();
        assertEquals(4, cd.fixedRank(3070007));          // 미호, T3 rank 4
        assertEquals(4, cd.fixedRank(3010024));          // T1 rank 4 appear
        assertEquals(5, cd.fixedRank(3081534));          // T3 rank 5 appear
        assertNull(cd.fixedRank(3010001));
        assertEquals(9.0, cd.rankMod("hp", 4));
        assertEquals(12.0, cd.rankMod("hp", 5));
        // T3 2nd capture rank 4 appears, 7/7: 미호 at map A1 (spawn levels 85 / 90) and 3010045 L4
        assertEquals(291618, cd.monsterMaxHp(3070007, 85, 4));
        assertEquals(326016, cd.monsterMaxHp(3070007, 90, 4));
        assertEquals(684, cd.monsterMaxHp(3010045, 4, 4));
    }

    @Test
    void npcAnswers() {
        NpcData nd = services.npcs();
        golden.path("npcResponses").properties().forEach(e -> {
            long inst = Long.parseLong(e.getKey());
            NpcData.Response r = nd.response(inst);
            JsonNode w = e.getValue();
            if (w.isNull()) {
                assertNull(r, "npc instance " + inst);
                return;
            }
            assertEquals(w.path("body").asText(), HexFormat.of().formatHex(r.body()), String.format("npc 0x%08X answer", inst));
            assertEquals(w.path("npc").asLong(), r.npcId());
            if (w.path("services").isEmpty() && !nd.services(inst).isEmpty()) {
                // NpcTable b8 as one hex string of u32s (an odd count, 11 NPCs: 마호 4081072, ...) - the Python reference
                // reads no services there, Java does (WORK.md 4.101: K 마호 offers 마석 장착 = service 29)
                return;
            }
            same(w.path("services"), tree(nd.services(inst)), String.format("npc 0x%08X services", inst));
        });
    }

    @Test
    void randomItemLists() {
        ItemData items = services.data().items();
        golden.path("randomGives").properties().forEach(e -> {
            long item = Long.parseLong(e.getKey());
            JsonNode v = null;
            for (JsonNode a : items.use(item).actions()) {
                if ("PiRandomItemGive".equals(Json.action(a))) {
                    v = Json.values(a);           // the exporter keeps the last list of an item
                }
            }
            RandomItems.Parsed p = RandomItems.parse(v);
            same(e.getValue().path("ents"), tree(p.entries()), "item " + item + " entries");
            same(e.getValue().path("dist"), tree(p.draws()), "item " + item + " draws");
        });
    }
}
