package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.character.QuestLog;
import dev.everplanet.server.character.Progression;
import dev.everplanet.server.fixture.CapturedPairs;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.network.ClientConnection;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.npc.NpcData;
import dev.everplanet.server.npc.NpcDialog;
import dev.everplanet.server.npc.NpcScript;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.quest.QuestData;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;

/**
 * NPC dialogs and services, quests, chat and the client notifications the T1 server never answered
 * (Python reference ep_server.Conn: on_PuNpcInteract*, on_PqQuestAccept / Report, on_PuChaSay, on_PuChaEmotion,
 * on_PuChangeTitle, _replay of captured pairs).
 */
public final class NpcHandlers {


    /** PrChangeJobClass 22 B (T1 3557 1/1): [u8 1][mask byte 11 0x08][u8 0][u8 0][u8 new job]. */
    private static final byte[] CHANGE_JOB_HEAD = HexFormat.of().parseHex("4df4fa0f010000000000000000000008000000000012");

    /** PrChangeJobClass with the new job byte (T1 3557 form). */
    static byte[] changeJobClass(int job) {
        byte[] msg = CHANGE_JOB_HEAD.clone();
        msg[msg.length - 1] = (byte) job;
        return msg;
    }

    public void register(MessageDispatcher d) {
        d.register("PuNpcInteractHello", (c, b) -> hello(c.game(), b))
                .register("PuNpcInteractSelect", (c, b) -> select(c.game(), b))
                .register("PuNpcInteractAction", (c, b) -> action(c.game(), b))
                .register("PuNpcInteractService", (c, b) -> service(c.game(), b))
                .register("PqQuestAccept", (c, b) -> questAccept(c.game(), b))
                .register("PqQuestReport", (c, b) -> questReport(c.game(), b))
                .register("PqQuestCancel", (c, b) -> questCancel(c.game(), b))
                .register("PuChaSay", (c, b) -> say(c.game(), b))
                .register("PuChaEmotion", (c, b) -> {
                    if (b.length >= 8) {
                        long e = new PacketReader(b, 4).u32();
                        c.game().send("PdChaEmotion", GameMessages.emotion(e, c.game().playerId()), "gen(emotion " + e + ", T1-2 form)");
                        c.game().mark("EMOTION");
                        AchievementHandlers.count(c.game(), AchievementHandlers.EMOTION, e, 1, false);
                    }
                })
                .register("PuChangeTitle", (c, b) -> {
                    if (b.length >= 8) {
                        long t = new PacketReader(b, 4).u32();
                        c.game().send("PdChangeLevel", StatArchive.changeLevelField(11, 0x08, new PacketWriter(4).u32(t).toBytes()), "gen(title " + t + ", T1 form)");
                        c.game().player().setTitle(t);
                    }
                })
                .register("PuDevLog", (c, b) -> {
                    String text;
                    try {
                        text = PacketReader.afterHash(b).wstr();
                    } catch (RuntimeException e) {
                        text = HexFormat.ofDelimiter(" ").formatHex(b, 4, Math.min(80, b.length));
                    }
                    c.game().log("CLIENT DEVLOG: " + text);
                })
                .register("PuRoomRecordScore", (c, b) -> c.game().send("PdRoomRecordScore", PacketWriter.message("PdRoomRecordScore").zeros(36).toBytes(),
                        "fixture form(T1 10/10 all zero)"))
                .register("PuLeaveLog_LevelInfo", (c, b) -> c.game().vitals().onLevelInfo(b));
        // client logs / notifications the T1 server never answered (no S2C class follows them in any T1 capture)
        for (String n : List.of("PuLeaveLog_Position", "PuLeaveLog_Stat", "PuLeaveLog_Login", "PuLeaveLog_SkillStat", "PuLeaveLog_UserCustom",
                "PuNpcMapPosNotify", "PuCharActivity_Directing", "PuCharActivity_Cancel", "PuCharActivity_SkillPrecast",
                "PuCharActivity_UseItem", "PuChangeAutoTargetFix")) {
            d.register(n, (c, b) -> { });
        }
        // PuMapOpen [u32 map] (T3 3/3, K 0x8b1ed0 after setting the open-map bit itself): stored for the next PrChaSelect
        d.register("PuMapOpen", (c, b) -> {
            if (b.length < 8) {
                return;
            }
            GameSession s = c.game();
            long map = new PacketReader(b, 4).u32();
            var row = s.data().worldData().catalog().row(map);
            String idx = row == null ? null : row.path("raw_attrs").path("openMapFlagIdx").asText(null);
            if (idx == null || !idx.chars().allMatch(Character::isDigit)) {
                s.log("PuMapOpen map " + map + ": no openMapFlagIdx - nothing stored");
            } else if (s.player().openMap(Integer.parseInt(idx))) {
                s.log("PuMapOpen map " + map + ": open-map flag " + idx + " stored");
                s.save("map open");
            }
        });
        // client settings (no answer, T3 3/3 · 5/5 · 1/1): stored and handed back in the next PrChaSelect (WORK.md 4.58)
        d.register("PuSaveKeyActionMap", (c, b) -> {
            if (b.length >= 5 && b[4] == 0) {
                c.game().player().setKeyActionMap(null);
            } else if (b.length >= 9) {
                int n = (int) Math.min(new PacketReader(b, 5).u32(), b.length - 9L);
                c.game().player().setKeyActionMap(HexFormat.of().formatHex(b, 9, 9 + n));
            }
            c.game().log("PuSaveKeyActionMap " + HexFormat.ofDelimiter(" ").formatHex(b, 4, Math.min(b.length, 40)) + " (stored for PrChaSelect)");
        });
        d.register("PuChangeChaOption", (c, b) -> {
            if (b.length >= 12) {
                c.game().player().setChaOption(HexFormat.of().formatHex(b, 4, 12));
            }
            c.game().log("PuChangeChaOption " + HexFormat.ofDelimiter(" ").formatHex(b, 4, Math.min(b.length, 12)) + " (stored for PrChaSelect)");
        });
        d.register("PuChangeAutoSortInBag", (c, b) -> {
            if (b.length >= 5) {
                c.game().player().setChaFlags(b[4] & 0xff);
            }
            c.game().log("PuChangeAutoSortInBag " + HexFormat.ofDelimiter(" ").formatHex(b, 4, Math.min(b.length, 8)) + " (flags byte stored for PrChaSelect)");
        });
        // requests without a generator: the captured T1 answer of the same request (fixtures/T1-pairs.json)
        String[][] replays = {{"PqMonsterCardBookOpen", "cardbook", "PrMonsterCardBookOpen", "CARDBOOK"},
                {"PqChannelInfo", "channel_info", "PrChannelInfo", "CHANNEL_INFO"}, {"PuTransferChannel", "channel_move", "PdTransferChannelError", "CHANNEL_MOVE"},
                {"PqWhoIs", "whois", "PrWhoIs", "WHOIS"}};
        for (String[] r : replays) {
            d.register(r[0], (c, b) -> {
                if (replay(c, r[1], b, r[2], r[3]) && r[0].equals("PqMonsterCardBookOpen") && !c.game().player().cardBook().opened()) {
                    c.game().player().cardBook().setOpened(true);
                    c.game().save("card book opened");
                }
            });
        }
    }

    /** the captured answer of a request without a generator; not answered when the request was never captured. */
    static boolean replay(ClientConnection c, String kind, byte[] body, String cls, String milestone) {
        GameSession s = c.game();
        String[] why = new String[1];
        CapturedPairs.Match m = s.services().pairs().answer(kind, body, s.dialogNpc(), s.playerId(), why);
        if (m == null) {
            s.log(cls.replaceFirst("Pr", "Pq") + " " + HexFormat.ofDelimiter(" ").formatHex(body, 4, Math.min(24, body.length)) + ": " + why[0] + " - not answered");
            return false;
        }
        s.send(cls, m.response().body(), "fixture(" + m.session() + " " + kind + ", capture " + m.occurrence() + "/" + m.occurrences() + ")");
        s.mark(milestone);
        return true;
    }

    /** all captured answer packets of a request (skill buffs, function items). */
    static boolean replayAll(GameSession s, String kind, byte[] body, String milestone) {
        String[] why = new String[1];
        CapturedPairs.Match m = s.services().pairs().answer(kind, body, s.dialogNpc(), s.playerId(), why);
        if (m == null) {
            s.log(kind + " " + HexFormat.ofDelimiter(" ").formatHex(body, 4, Math.min(24, body.length)) + ": " + why[0] + " - not answered");
            return false;
        }
        for (CapturedPairs.Answer a : m.answers()) {
            s.send(a.cls(), a.body(), "fixture(" + m.session() + " " + kind + ", T1 +" + a.dtMs() + " ms)");
        }
        s.mark(milestone);
        return true;
    }

    // ---- dialog --------------------------------------------------------------------------------------------------------

    /**
     * PuNpcInteractHello [npc]: the NpcTable b11 state machine (Korean text, real choices, script selections), else the
     * captured answer / the 'start' text. Every later PuNpcInteractAction is echoed (T1 71/71).
     */
    void hello(GameSession s, byte[] body) {
        long inst = body.length >= 8 ? new PacketReader(body, 4).u32() : 0;
        NpcData npcs = s.services().npcs();
        NpcData.Response r = npcs.response(inst);
        if (r == null) {
            s.log(String.format("PuNpcInteractHello 0x%08X: not an NPC of the world - not answered", inst));
            return;
        }
        s.setDialogNpc(inst);
        s.setDialog(null);
        AchievementHandlers.count(s, AchievementHandlers.NPC_HELLO, r.npcId(), 1, true);
        NpcData.Dialog dl = npcs.dialog(r.npcId());
        NpcDialog.State st = dl == null || dl.states() == null ? null : dl.state("start");
        if (st != null && (!st.choices().isEmpty() || st.script() != null) && s.options().npcDialog()) {
            dialogSend(s, inst, r.npcId(), st, "Hello");
            return;
        }
        s.send("PdNpcInteractResponse", r.body(), String.format("%s npc 0x%08X = %d services %s", r.source(), inst, r.npcId(), npcs.services(inst)));
        s.mark("NPC_DIALOG");
    }

    private NpcScript.Context context(GameSession s) {
        PlayerCharacter pc = s.player();
        return new NpcScript.Context(pc.planet() != null, q -> pc.quests().isActive(q), pc.level(), item -> pc.inventory().countOf(item), pc.job(), s.rng());
    }

    private void dialogSend(GameSession s, long inst, long npcId, NpcDialog.State st, String why) {
        NpcDialog.Rendered r = NpcDialog.render(st, context(s));
        NpcData.Dialog dl = s.services().npcs().dialog(npcId);
        List<String> labels = new ArrayList<>();
        r.selections().forEach(c -> labels.add(NpcDialog.stringBag(dl.stringBag(), c.label())));
        s.setDialog(new GameSession.Dialog(inst, npcId, st.name(), r.selections(), r.query()));
        s.send("PdNpcInteractResponse", NpcDialog.response(inst, r.text(), labels, st.name(), r.query() == null ? "" : r.query().cmd()),
                String.format("gen(npc %d dialog %s state '%s': %d choices%s%s)", npcId, why, st.name(), r.selections().size(),
                        r.query() == null ? "" : ", query " + r.query().cmd(), r.unknown().isEmpty() ? "" : ", script functions UNKNOWN " + r.unknown()));
        s.mark("NPC_DIALOG");
    }

    /**
     * PuNpcInteractSelect [npc][index] -> the next state of the index-th selection, or the pending query's ok / fail
     * branch ($PlanetCreate ok = a planet now exists). The new state's actions run first.
     */
    void select(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        long npc = r.u32();
        int idx = (int) r.u32();
        GameSession.Dialog d = s.dialog();
        if (d == null || d.inst() != npc) {
            s.log(String.format("PuNpcInteractSelect 0x%08X [%d]: no generated dialog open - not answered", npc, idx));
            return;
        }
        String next;
        if (d.query() != null) {
            boolean ok = !d.query().cmd().equals("$PlanetCreate") || s.player().planet() != null;
            next = ok ? d.query().ok() : d.query().fail();
        } else if (idx < d.selections().size()) {
            next = d.selections().get(idx).next();
        } else {
            s.log(String.format("PuNpcInteractSelect 0x%08X [%d]: only %d selections - not answered", npc, idx, d.selections().size()));
            return;
        }
        NpcData.Dialog dl = s.services().npcs().dialog(d.npcId());
        NpcDialog.State st = dl == null || next == null ? null : dl.state(next);
        if (st == null) {
            s.log("npc " + d.npcId() + " dialog: state '" + next + "' not in NpcTable (end / client-side) - not answered");
            s.setDialog(null);
            return;
        }
        for (JsonNode a : st.actions()) {
            try {
                s.reactors().action(null, a);
            } catch (RuntimeException e) {
                s.log("npc dialog action " + a.path("@").asText() + " failed: " + e);
            }
        }
        dialogSend(s, npc, d.npcId(), st, "select " + idx);
    }

    /** PuNpcInteractAction [npc][4 code bytes] -> PdNpcInteractAction echo while a dialog NPC is active. */
    void action(GameSession s, byte[] body) {
        if (body.length < 12) {
            s.log("PuNpcInteractAction short (" + body.length + " B)");
            return;
        }
        long lo = new PacketReader(body, 4).u32();
        byte[] code = Arrays.copyOfRange(body, 8, 12);
        Long npc = s.dialogNpc();
        if (npc == null) {
            s.log("PuNpcInteractAction: no active dialog NPC - not echoed");
            return;
        }
        if (lo != 0 && lo != npc) {
            s.log(String.format("action names another NPC (0x%08X) than the dialog NPC - echoed with the dialog NPC", lo));
        }
        s.send("PdNpcInteractAction", GameMessages.npcInteractAction(npc, s.playerId(), code), "gen(echo)");
    }

    /**
     * PuNpcInteractService [npc][service] -> PdInvokeGameService [service][npc][16 B 0] (T1 26/26) for a service in the
     * NPC's NpcTable b8; mailbox (14) also PdOnOpenPostBox (T1 3/3 empty, generated from the mailbox: {@link MailHandlers}).
     */
    void service(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        long npc = r.u32();
        long svc = r.u32();
        List<Long> allowed = s.services().npcs().services(npc);
        if (!allowed.contains(svc)) {
            s.log(String.format("PuNpcInteractService npc 0x%08X service %d: not in NpcTable b8 %s - not answered", npc, svc, allowed));
            return;
        }
        s.send("PdInvokeGameService", GameMessages.invokeGameService(svc, npc), String.format("gen(service %d npc 0x%08X)", svc, npc));
        if (svc == 14) {
            MailHandlers.openPostBox(s);
        }
        s.mark("NPC_SERVICE");
    }

    // ---- quests ---------------------------------------------------------------------------------------------------------

    /** PqQuestAccept [quest] -> PrQuestAccept (+ QuestTable b26 items); the dialog NPC must be the giver (b15). */
    void questAccept(GameSession s, byte[] body) {
        Long q = body.length >= 8 ? new PacketReader(body, 4).u32() : null;
        QuestData.Rule rule = q == null ? null : s.services().quests().rule(q);
        if (rule == null) {
            s.log("PqQuestAccept quest " + q + ": not in QuestTable - not answered");
            return;
        }
        if (s.data().contentKr().quests().contains(q)) {     // ContentDb kr hiddenQuest (T3 Q-9: 12 quests refused)
            s.log("PqQuestAccept quest " + q + ": hidden in Korea (ContentDb kr hiddenQuest) - not answered");
            return;
        }
        Long talk = s.dialogNpc() == null ? null : s.services().npcs().tableId(s.dialogNpc());
        if (rule.giver() != 0 && (talk == null || talk != rule.giver())) {
            s.log("PqQuestAccept quest " + q + ": dialog NPC " + talk + " is not the giver " + rule.giver() + " (QuestTable b15) - not answered");
            return;
        }
        PlayerCharacter pc = s.player();
        Long full = pc.inventory().noRoomFor(rule.acceptItems().stream().map(ic -> new long[] {ic.item(), ic.count()}).toList());
        if (full != null) {
            s.send("PrQuestAccept", GameMessages.questAcceptRefused(q, ResultCodes.QUEST_CANNOT_ACCEPT_INVEN_FULL, full),
                    "gen(quest " + q + " accept refused 246: no bag room for " + full + ")");
            return;
        }
        List<byte[]> ents = new ArrayList<>();
        for (QuestData.ItemCount ic : rule.acceptItems()) {
            ents.addAll(pc.inventory().add(ic.item(), ic.count()).entries());
        }
        pc.quests().accept(q);
        s.send("PrQuestAccept", GameMessages.questAccept(q, ents), "gen(quest " + q + " accepted, items " + rule.acceptItems() + ")");
        rule.acceptItems().forEach(ic -> s.loot().acquired(ic.item()));
        s.mark("QUEST_ACCEPT");
    }

    /**
     * the quest-tab items a finished / abandoned quest leaves behind (T3 #302): its accept items (b26), the items of its
     * collect missions and its monster quest drops - only withdrawable quest items (ItemData.questWithdrawable), not the
     * ones another active quest or the follow-up quest (b14) uses. Every piece in the bags goes (entries for the block).
     */
    static List<byte[]> withdrawQuestItems(GameSession s, long q) {
        QuestData qd = s.services().quests();
        QuestData.Rule rule = qd.rule(q);
        java.util.Set<Long> items = new java.util.TreeSet<>();
        if (rule != null) {
            rule.acceptItems().forEach(ic -> items.add(ic.item()));
        }
        qd.missions(q).stream().filter(m -> m.kind() == 2).forEach(m -> items.add(m.target()));
        items.addAll(s.data().monsters().questDropItems(q));
        java.util.Set<Long> keep = new java.util.HashSet<>();
        List<Long> others = new ArrayList<>(s.player().quests().activeIds());
        if (rule != null && rule.next() != 0) {
            others.add(rule.next());
        }
        for (long o : others) {
            if (o == q) {
                continue;
            }
            QuestData.Rule or = qd.rule(o);
            if (or != null) {
                or.acceptItems().forEach(ic -> keep.add(ic.item()));
            }
            qd.missions(o).stream().filter(m -> m.kind() == 2).forEach(m -> keep.add(m.target()));
            keep.addAll(s.data().monsters().questDropItems(o));
        }
        List<byte[]> ents = new ArrayList<>();
        var inv = s.player().inventory();
        for (long item : items) {
            int have = inv.countOf(item);
            if (have > 0 && !keep.contains(item) && s.data().items().questWithdrawable(item)) {
                ents.addAll(inv.removeItem(item, have));
                s.log("quest " + q + " ended: quest item " + item + " x" + have + " taken back (T3 #302 rule)");
            }
        }
        return ents;
    }

    /**
     * PqQuestCancel [quest] -> PrQuestCancel [quest][1][inventory block] (T3 2/2, quests 21 / 35, empty blocks): the
     * quest's leftover quest items are taken back (withdrawQuestItems, T3 #302 - entries in the PrQuestAccept layout).
     */
    void questCancel(GameSession s, byte[] body) {
        if (body.length < 8) {
            return;
        }
        long q = new PacketReader(body, 4).u32();
        PlayerCharacter pc = s.player();
        if (!pc.quests().cancel(q)) {
            s.log("PqQuestCancel quest " + q + ": not active - not answered");
            return;
        }
        List<byte[]> ents = withdrawQuestItems(s, q);
        s.send("PrQuestCancel", GameMessages.questCancel(q, ents), "gen(quest " + q + " cancelled, T3 form" + (ents.isEmpty() ? "" : ", quest items taken back (T3 #302)") + ")");
    }

    /**
     * PqQuestReport [npc][quest][i32 reward choice] -> PrQuestReport: money b35, b37 items (one of them when b36 = 1),
     * b38 items, removal of item-mission items, EXP = 2 x b34 x mobs(level, level), level-up fields; a job change quest
     * sends PrChangeJobClass (T1 3557).
     */
    void questReport(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        long npc = r.u32();
        long q = r.u32();
        PlayerCharacter pc = s.player();
        QuestData.Rule rule = s.services().quests().rule(q);
        if (rule == null || !pc.quests().isActive(q)) {
            s.log("PqQuestReport quest " + q + ": not active / unknown - not answered");
            return;
        }
        Long talk = s.services().npcs().tableId(npc);
        if (rule.reporter() != 0 && (talk == null || talk != rule.reporter())) {
            s.log("PqQuestReport quest " + q + ": NPC " + talk + " is not the reporter " + rule.reporter() + " (QuestTable b32) - not answered");
            return;
        }
        List<QuestData.Mission> ms = s.services().quests().missions(q);
        List<String> missing = new ArrayList<>();
        for (int i = 0; i < ms.size(); i++) {
            QuestData.Mission m = ms.get(i);
            int have = m.kind() == 2 ? pc.inventory().countOf(m.target()) : Math.max(0, pc.quests().count(q, i));
            if (have < m.count()) {
                missing.add(i + ":" + m.kind() + "/" + m.target() + " " + have + "/" + m.count());
            }
        }
        if (!missing.isEmpty()) {
            s.log("PqQuestReport quest " + q + ": missions not complete " + missing + " - not answered");
            return;
        }
        int choice = body.length >= 16 ? new PacketReader(body, 12).i32() : -1;
        List<QuestData.ItemCount> reward = new ArrayList<>(rule.reward());
        if (rule.chooseOne()) {
            reward = choice >= 0 && choice < rule.reward().size() ? new ArrayList<>(List.of(rule.reward().get(choice))) : new ArrayList<>();
            if (reward.isEmpty()) {
                s.log("PqQuestReport quest " + q + ": reward choice " + choice + " outside " + rule.reward().size() + " records - no item given");
            }
        }
        reward.addAll(rule.fixed());
        List<QuestData.ItemCount> unknown = reward.stream().filter(ic -> !s.data().items().known(ic.item())).toList();
        if (!unknown.isEmpty()) {     // an id outside the Item Catalog would reach the client as a bag slot
            s.log("PqQuestReport quest " + q + ": reward items not in the Item Catalog " + unknown + " - skipped");
            reward.removeAll(unknown);
        }
        Inventory inv = pc.inventory();
        Long full = inv.noRoomFor(reward.stream().map(ic -> new long[] {ic.item(), ic.count()}).toList());
        if (full != null) {
            s.send("PrQuestReport", GameMessages.questReportRefused(npc, q, ResultCodes.QUEST_CANNOT_REPORT_INVEN_FULL, full),
                    "gen(quest " + q + " report refused 267: no bag room for " + full + ")");
            return;
        }
        List<byte[]> ents = new ArrayList<>();
        if (rule.money() != 0) {
            ents.add(inv.moneyDelta(rule.money()));
        }
        for (QuestData.ItemCount ic : reward) {
            ents.addAll(inv.add(ic.item(), ic.count()).entries());
        }
        for (QuestData.Mission m : ms) {
            if (m.kind() == 2) {
                ents.addAll(inv.removeItem(m.target(), m.count()));
            }
        }
        if (rule.repeatType() == QuestLog.DAILY || rule.repeatType() == QuestLog.WEEKLY) {
            pc.quests().completeRepeat(q, rule.repeatType(), java.time.LocalDate.now().toEpochDay());
        } else {
            pc.quests().complete(q);
        }
        ents.addAll(withdrawQuestItems(s, q));
        long base = rule.expUnits() * Progression.mobs(rule.level(), rule.level());
        long gained = Progression.XP_RATE * base;
        if (pc.vitality() <= 0) {
            gained = base;
            base = 0;
        }
        Progression.XpResult xr;
        int used;
        synchronized (pc) {
            if (s.buffs().ratio(dev.everplanet.server.skill.BuffData.STAT_VITALITY_FREE) <= 0) {
                pc.useVitality(Progression.vitalityCost(gained, pc.level()));
            }
            xr = s.data().progression().addXp(pc.level(), pc.exp(), gained);
            pc.setProgress(xr.level(), xr.exp());
            used = pc.usedSkillPoints();
        }
        boolean up = xr.levelsGained() > 0;
        s.send("PrQuestReport", StatArchive.questReport(npc, q, xr.exp(), pc.vitality(), gained, base, ents, up ? xr.level() : null, up ? used : null),
                String.format("gen(quest %d reported: +%d EXP (base %d), money %d, items %s (choice %d)%s)", q, gained, base, rule.money(), reward, choice,
                        up ? ", LEVEL UP L" + xr.level() : ""));
        s.mark("QUEST_REPORT");
        AchievementHandlers.count(s, AchievementHandlers.QUEST_COMPLETE_COUNT, 0, pc.quests().completedIds().size(), true);
        AchievementHandlers.count(s, AchievementHandlers.QUEST_COMPLETE, q, 1, false);
        reward.forEach(ic -> s.loot().acquired(ic.item()));
        if (rule.repeatType() == QuestLog.DAILY) {     // the '(반복)' quests with b10 repeatCount 1 a day (197 rows, LIKELY)
            AchievementHandlers.count(s, AchievementHandlers.DAILY_QUEST, 0, 1, false);
        }
        for (long t : s.services().quests().titles(q)) {
            if (pc.acquireTitle(t)) {
                s.send("PdTitleAcquired", GameMessages.titleAcquired(t), "gen(title " + t + " from quest " + q + ", T1 form)");
            }
        }
        if (up) {
            s.vitals().levelUpRefill("quest report");
        }
        Integer nj = s.data().progression().questJobChange(q);
        if (nj != null && Objects.equals(Progression.jobClass(nj), Progression.jobClass(pc.job())) && nj != pc.job()) {
            int old = pc.job();
            pc.setJob(nj);
            s.send("PrChangeJobClass", changeJobClass(nj), "gen(job change " + old + " -> " + nj + " (quest " + q + "), T1 form)");
            s.log("[JOB] " + old + " -> " + nj + " (" + Progression.jobClass(nj) + " quest " + q + ")");
            s.save("job change");
        }
    }

    // ---- chat -------------------------------------------------------------------------------------------------------------

    /**
     * PuChaSay [u32 channel][wstr whisper target][wstr text] -> PdChaSay [speaker id][0][name][channel][text] (T1 6/6,
     * channel 0). T3 2nd capture: channels 0 normal 1 room 2 party 3 guild 4 whisper 5 world, each echoed with the
     * request's channel (T3 0/1/2/3/5). Whisper: T3 only answered whispers to its GM bot; localhost has no other player -
     * GUESS: a whisper to the own name is echoed on channel 4, any other target is not answered.
     */
    void say(GameSession s, byte[] body) {
        PacketReader r = PacketReader.afterHash(body);
        long channel;
        String target;
        String text;
        try {
            channel = r.u32();
            target = r.wstr();
            text = r.wstr();
        } catch (RuntimeException e) {
            s.log("PuChaSay unparsable: " + e.getMessage());
            return;
        }
        PlayerCharacter pc = s.player();
        boolean whisper = channel == 4;
        if (channel > 5 || (whisper && !target.equals(pc.name())) || (!whisper && !target.isEmpty())) {
            s.log("PuChaSay channel " + channel + " (target length " + target.length() + "): no receiver on localhost - not answered");
            return;
        }
        s.log("PuChaSay channel " + channel + " text '" + text + "'");
        if (channel == 0 && ConsoleLauncher.isCommand(text)) {
            ConsoleLauncher.open(s);                          // '!콘솔' opens the GameConsole GUI, not echoed (reference)
            return;
        }
        if (channel == 0 && GmHandlers.isCommand(text)) {
            GmHandlers.run(s, text.substring(1));               // '!이동 2049' etc. (WORK.md 4.104), not echoed
            return;
        }
        s.send("PdChaSay", GameMessages.chaSay(pc.charId(), pc.name(), channel, text), "gen(chat echo channel " + channel + ", " + text.length() + " chars)");
        s.mark("CHAT");
    }
}
