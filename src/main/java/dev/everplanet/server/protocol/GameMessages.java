package dev.everplanet.server.protocol;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * Game-phase messages the server generates (Python reference messages.py). Layout comments give the captured evidence;
 * fields documented as UNKNOWN are written with the constant every capture had.
 */
public final class GameMessages {

    private static final byte[] SKILLCAST_MASK = HexFormat.of().parseHex("000000000000000000000200000000");
    private static final byte[] SKILL_LEARN_MASK = HexFormat.of().parseHex("000000000000000000002001000000");

    private GameMessages() {
    }

    // ---- chat / social -------------------------------------------------------------------------------------------------

    /** PdChaSay [u32 speaker id][u32 0][wstr name][u32 0][wstr text] (T1 6/6). */
    public static byte[] chaSay(long speaker, String name, String text) {
        return chaSay(speaker, name, 0, text);
    }

    /** PdChaSay [speaker id][0][name][u32 channel][text] (T3: the channel of the request echoed, 0..3 and 5). */
    public static byte[] chaSay(long speaker, String name, long channel, String text) {
        return PacketWriter.message("PdChaSay").u32(speaker).u32(0).wstr(name).u32(channel).wstr(text).toBytes();
    }

    /** PrQuestCancel [u32 quest][u8 1][inventory block: 15 B mask + u8 0 (+ entries)] (T3 2/2, without entries). */
    public static byte[] questCancel(long quest, List<byte[]> entries) {
        PacketWriter w = PacketWriter.message("PrQuestCancel").u32(quest).u8(1);
        return (entries.isEmpty() ? w.zeros(16) : StatArchive.inventoryBlock(w, entries, null)).toBytes();
    }

    /** PrInvenSort [u32 0][15 B zero mask][u8 0][n][(u32 from, u32 to) x n][u32 1][u32 tab] (T3 16/16). */
    public static byte[] invenSortMoves(List<int[]> moves, int tab) {
        PacketWriter w = PacketWriter.message("PrInvenSort").u32(0).zeros(16).u32(moves.size());
        moves.forEach(m -> w.u32(m[0]).u32(m[1]));
        return w.u32(1).u32(tab).toBytes();
    }

    /** PdChaMoveScene model form [player][u8 0][wstr model][wstr path][u8 direction][f32 speed] (T3 monorail 3/3). */
    public static byte[] sceneRide(long player, String model, String path, int dir, float speed) {
        return PacketWriter.message("PdChaMoveScene").u32(player).u8(0).wstr(model).wstr(path).u8(dir).f32(speed).toBytes();
    }

    /** PrResetIndun [u32 request value echoed][u32 0] (T3 3/3). */
    public static byte[] resetIndun(long value) {
        return PacketWriter.message("PrResetIndun").u32(value).u32(0).toBytes();
    }

    /** PdChaEmotion [u64 (emotion << 32) | character id] (T1-2 1/1). */
    public static byte[] emotion(long emotion, long charId) {
        return PacketWriter.message("PdChaEmotion").u64(emotion << 32 | charId).toBytes();
    }

    // ---- NPC -------------------------------------------------------------------------------------------------------------

    /** PdNpcInteractAction [u32 dialog npc][u32 player][4 raw bytes of the request] (T1 echo 71/71). */
    public static byte[] npcInteractAction(long npc, long player, byte[] code4) {
        return PacketWriter.message("PdNpcInteractAction").u32(npc).u32(player).bytes(code4).toBytes();
    }

    /** PdInvokeGameService [service][npc][16 B 0] (T1 26/26). */
    public static byte[] invokeGameService(long service, long npc) {
        return PacketWriter.message("PdInvokeGameService").u32(service).u32(npc).zeros(16).toBytes();
    }

    // ---- monster intelligence ----------------------------------------------------------------------------------------------

    /** PdIntelChangeState [u32 inst][u32 state][u32 0][u32 target][u32 0]: 2 idle, 4 alert, 5 combat, 6 return, 8 dead. */
    public static byte[] intelChangeState(long inst, int state, long target) {
        return PacketWriter.message("PdIntelChangeState").u32(inst).u32(state).u32(0).u32(target).u32(0).toBytes();
    }

    /** death form [u32 inst][u32 8][12 zero bytes] (33/33 kills). */
    public static byte[] intelDead(long inst) {
        return PacketWriter.message("PdIntelChangeState").u32(inst).u32(8).zeros(12).toBytes();
    }

    /** PdIntelIdlePathMove [inst][u16 x0][u16 y0][u16 x1][u16 y1][u32 0][f32 walk] (1,995 captured). */
    public static byte[] idlePathMove(long inst, int x0, int y0, int x1, int y1, double speed) {
        return PacketWriter.message("PdIntelIdlePathMove").u32(inst).u16(x0).u16(y0).u16(x1).u16(y1).u32(0).f32((float) speed).toBytes();
    }

    /** PcIntelMoveApproach [inst][0][x0][y0][target][0][0][x1][y1][f32 range][f32 run] (21/21). */
    public static byte[] moveApproach(long inst, int x0, int y0, long target, int x1, int y1, double run, double range) {
        return moveApproach(inst, 0, x0, y0, target, x1, y1, run, range);
    }

    /** the same with the monster's movement sequence (0 until a knockback, see LiveMonster.moveSeq). */
    public static byte[] moveApproach(long inst, int seq, int x0, int y0, long target, int x1, int y1, double run, double range) {
        return PacketWriter.message("PcIntelMoveApproach").u32(inst).u32(seq).u16(x0).u16(y0).u32(target).u32(0).u32(0)
                .u16(x1).u16(y1).f32((float) range).f32((float) run).toBytes();
    }

    /**
     * T3 approach form (pets following the owner, monsters turning on a decoy): [inst][0][x0][y0][target][x0][y0][0]
     * [x1][y1][f32 range][f32 speed] - the start is repeated where the T1 form has two zero words.
     */
    public static byte[] moveApproachT3(long inst, int x0, int y0, long target, int x1, int y1, double range, double speed) {
        return PacketWriter.message("PcIntelMoveApproach").u32(inst).u32(0).u16(x0).u16(y0).u32(target).u16(x0).u16(y0).u32(0)
                .u16(x1).u16(y1).f32((float) range).f32((float) speed).toBytes();
    }

    /**
     * the unit block of a server-run unit (StatArchive reader T1 0x975ab0, bits in reader order): byte10 0x02 [inst],
     * 0x04 [u8 1][u8 side] (decoy 6, pet 1), byte0 0x01 [u8 level] / 0x02 [vint HP] / 0x04 [vint MP], byte11 0x02 the
     * buff list count that follows. The T3 pet block "07 .. 06 02 | inst | 01 01 | 2f | 57 99 | 52 01" = level 47,
     * HP 4919, MP 50 (Java read the mask byte as a 'skill level 7' and the values as a constant tag before).
     */
    private static PacketWriter unitBlock(PacketWriter w, long inst, int side, int level, Integer hp, Integer mp, boolean buffList) {
        int b0 = 0x01 | (hp != null ? 0x02 : 0) | (mp != null ? 0x04 : 0);
        w.u8(b0).zeros(9).u8(0x06).u8(buffList ? 0x02 : 0).zeros(3).u8(0);
        w.u32(inst).u8(1).u8(side).u8(level);
        if (hp != null) {
            w.vint(hp);
        }
        if (mp != null) {
            w.vint(mp);
        }
        return w;
    }

    /**
     * PcMinionAppear (T3 41/41, 141 B): [inst][monster][1][0][unit block: level, HP, MP, buffs]
     * [n][(u32 i, u32 buff, 9 x 0, u8 1, 10 x 0) x n = the MonsterTable b31 buffs]
     * [4 x 0][x][y][u8 3][11 x 0][owner][x][y][x][y][u32 tick][1][1].
     */
    public static byte[] minionAppear(long inst, long monster, int level, int hp, int mp, List<Long> buffs, int x, int y, long owner, long tick) {
        PacketWriter w = unitBlock(PacketWriter.message("PcMinionAppear").u32(inst).u32(monster).u32(1).u32(0), inst, 1, level, hp, mp, true)
                .u32(buffs.size());
        for (int i = 0; i < buffs.size(); i++) {
            w.u32(i + 1).u32(buffs.get(i)).zeros(9).u8(1).zeros(10);
        }
        return w.zeros(4).u16(x).u16(y).u8(3).zeros(11).u32(owner).u16(x).u16(y).u16(x).u16(y).u32(tick).u8(1).u8(1).toBytes();
    }

    /**
     * PcPetAppear (T3 4/4, 76 B, a 냥이 of another player): [inst][PetTable id][owner][u32 0][u16 x][u16 y]
     * [mask 03 .. 06 + u8 0][inst][u8 1][u8 1][u8 level][vint HP][u32 3][u32 0][u32 0][wstr name][u32 0]. K handler 0x7a3800:
     * +0x14 = the owner (compared with the own player id: own pet -> player +0x13fc = inst), +0x308 goes to the pet object
     * with inst / id / owner. T3 carried level 1 HP 1 in the unit block (GUESS: the pet's own level / HP here).
     */
    public static byte[] petAppear(long inst, long petId, long owner, int x, int y, int level, int hp, String name) {
        return PacketWriter.message("PcPetAppear").u32(inst).u32(petId).u32(owner).u32(0).u16(x).u16(y).bytes(DECOY_FLAGS)
                .u32(inst).u8(1).u8(1).u8(Math.max(1, Math.min(255, level))).vint(Math.max(1, hp)).u32(3).u32(0).u32(0).wstr(name).u32(0).toBytes();
    }

    /**
     * PcGuardianAppear (T1 reader 0x6fa280, never captured): [inst][GuardianTable id][owner u32][u8 owner kind][u8 1]
     * [x][y][unit block]. Handler 0xaa9ee0 -> CzGuardian 0x6e7830: the {u32, u8, u8} triple is the owner reference
     * (kind 1 / 3 -> the id is looked up as a unit, 0x6e80c0 follows its position). Kind 1 = player (LIKELY). The unit
     * block carries the level (T3 #153: the client picks a combat preset by it, the 40 B form without it stalled).
     */
    public static byte[] guardianAppear(long inst, long guardian, long owner, int x, int y, int level) {
        return unitBlock(PacketWriter.message("PcGuardianAppear").u32(inst).u32(guardian).u32(owner).u8(1).u8(1).u16(x).u16(y), inst, 1, level,
                null, null, false).toBytes();
    }

    private static final byte[] DECOY_FLAGS = HexFormat.of().parseHex("03000000000000000000060000000000");

    /** PdDecoyAppear (T3 1/1, 37 B): [inst][16 B flags][inst][u8 1][u8 6][u8 level][vint HP][u16 x][u16 y]. */
    public static byte[] decoyAppear(long inst, int level, int hp, int x, int y) {
        return PacketWriter.message("PdDecoyAppear").u32(inst).bytes(DECOY_FLAGS).u32(inst).u8(1).u8(6).u8(level).vint(hp).u16(x).u16(y).toBytes();
    }

    /** PcIntelMoveTo [inst][0][x0][y0][x1][y1][f32 speed] (leash return). */
    public static byte[] moveTo(long inst, int x0, int y0, int x1, int y1, double speed) {
        return moveTo(inst, 0, x0, y0, x1, y1, speed);
    }

    public static byte[] moveTo(long inst, int seq, int x0, int y0, int x1, int y1, double speed) {
        return PacketWriter.message("PcIntelMoveTo").u32(inst).u32(seq).u16(x0).u16(y0).u16(x1).u16(y1).f32((float) speed).toBytes();
    }

    private static final byte[] SKILL_MASK = java.util.HexFormat.of().parseHex("000000000000000000002001000000");

    /** PdChangeLevel skill entry [mask 0x20 0x01][u8 0][n 1][u32 skill][u32 level][u32 0][u8 0] (T3 3/3 free skills). */
    public static byte[] skillLearned(long skill, int level) {
        return PacketWriter.message("PdChangeLevel").bytes(SKILL_MASK).u8(0).u32(1).u32(skill).u32(level).u32(0).u8(0).toBytes();
    }

    /** PdHaveLearnedSkill [u32 skill] (T3 3/3, after the skill entry). */
    public static byte[] haveLearnedSkill(long skill) {
        return PacketWriter.message("PdHaveLearnedSkill").u32(skill).toBytes();
    }

    /**
     * PdTitleAcquired with an end date: reader K 0x617540 = [u8 flags][u32 title] + flags 1: [u32 date] (the client date
     * type [u16 days][u16 seconds / 4]; none = 0xffff, 0 as the T1 captures sent it).
     */
    public static byte[] titleAcquired(long title, Integer packedDate) {
        PacketWriter w = PacketWriter.message("PdTitleAcquired").u8(1).u32(title);
        return (packedDate == null ? w.u16(0xffff).u16(0) : w.u32(packedDate & 0xffffffffL)).toBytes();
    }

    /** PdTitleExpired [u32 n][n x u32 title] (reader K 0x61bea0 -> u32 list 0x42b620). */
    public static byte[] titleExpired(List<Long> titles) {
        PacketWriter w = PacketWriter.message("PdTitleExpired").u32(titles.size());
        titles.forEach(w::u32);
        return w.toBytes();
    }

    /** PdTitleAcquired [u8 1][u32 title][u16 0xffff][u16 0] (T1 2/2, after the quest report that gives it). */
    public static byte[] titleAcquired(long title) {
        return PacketWriter.message("PdTitleAcquired").u8(1).u32(title).u16(0xffff).u16(0).toBytes();
    }

    /** PrSwapQuickSlot [u8 1]([u32 slot][u8 type][u32 id]) x 2 = the two slots after the swap (T1 3/3, T3 1/1). */
    public static byte[] swapQuickSlot(int a, int ta, long ia, int b, int tb, long ib) {
        return PacketWriter.message("PrSwapQuickSlot").u8(1).u32(a).u8(ta).u32(ia).u32(b).u8(tb).u32(ib).toBytes();
    }

    /** PdUnitActivity_SkillPrecast [u32 unit][u64 skill | level << 32][u8 0xff][u32 0] (T1 11 monster precasts). */
    public static byte[] skillPrecast(long unit, long skill64) {
        return PacketWriter.message("PdUnitActivity_SkillPrecast").u32(unit).u64(skill64).u8(0xff).u32(0).toBytes();
    }

    /**
     * PcIntelMoveStop [u32 inst][u32 0][u16 x][u16 y][u8 0]: a moving monster stops where it is (T1 53: before the alert
     * state of a wandering / returning monster, and when a player's skill holds it).
     */
    public static byte[] moveStop(long inst, int x, int y) {
        return moveStop(inst, 0, x, y);
    }

    public static byte[] moveStop(long inst, int seq, int x, int y) {
        return PacketWriter.message("PcIntelMoveStop").u32(inst).u32(seq).u16(x).u16(y).u8(0).toBytes();
    }

    /** PdCombatCondition [u32 player][u32 1 in combat / 0 out]. */
    public static byte[] combatCondition(long player, boolean on) {
        return PacketWriter.message("PdCombatCondition").u32(player).u32(on ? 1 : 0).toBytes();
    }

    /** PcZoRemove [u32 inst][u32 0]. */
    public static byte[] zoRemove(long inst) {
        return PacketWriter.message("PcZoRemove").u32(inst).u32(0).toBytes();
    }

    // ---- skills ----------------------------------------------------------------------------------------------------------

    /**
     * PdSkillCast [mask byte10 0x02][0][caster][u64 skill][u8 seq][f32 x, y, z or 12 zero B][u8 0]; position: T1 0
     * (672/675), T2 the caster (34/34).
     */
    public static byte[] skillCast(long caster, long skill64, int seq, double[] pos) {
        PacketWriter w = PacketWriter.message("PdSkillCast").bytes(SKILLCAST_MASK).u8(0).u32(caster).u64(skill64).u8(seq);
        if (pos != null) {
            w.f32((float) pos[0]).f32((float) pos[1]).f32((float) pos[2]);
        } else {
            w.zeros(12);
        }
        return w.u8(0).toBytes();
    }

    /** PdAreaEventCreate [area inst][owner][u64 skill][u32 0][u16 x][u16 y] (T1-1 x2). */
    public static byte[] areaEventCreate(long inst, long owner, long skill64, int x, int y) {
        return PacketWriter.message("PdAreaEventCreate").u32(inst).u32(owner).u64(skill64).u32(0).u16(x).u16(y).toBytes();
    }

    /** PdAreaEventMove [area inst][u32 0][u32 n][u32 x][u32 y] (n = the cast byte = facing direction). */
    public static byte[] areaEventMove(long inst, int n, int x, int y) {
        return PacketWriter.message("PdAreaEventMove").u32(inst).u32(0).u32(n).u32(x).u32(y).toBytes();
    }

    /** PrSchoolSkillLearn [u32 0][mask][0][u32 1][u32 skill][u8 level][u32 0][u32 used SP] (T1-1 x3, T1-4 x1). */
    public static byte[] schoolSkillLearn(long skill, int level, int usedSp) {
        return PacketWriter.message("PrSchoolSkillLearn").u32(0).bytes(SKILL_LEARN_MASK).u8(0).u32(1).u32(skill).u8(level).u32(0).u32(usedSp).toBytes();
    }

    /** PrChangeQuickSlot [u8 1] + the request payload (T1 2/2). */
    public static byte[] changeQuickSlot(byte[] request) {
        return PacketWriter.message("PrChangeQuickSlot").u8(1).bytes(Arrays.copyOfRange(request, 4, request.length)).toBytes();
    }

    // ---- items -----------------------------------------------------------------------------------------------------------

    /** PdItemSpawn (39 B, 55 captured) [inst][item][0][u8 0][money][owner][u8 1][u8 0][x][y][x][y][u32 t]. */
    public static byte[] itemSpawn(long inst, long item, long money, long owner, int x, int y, long t) {
        return PacketWriter.message("PdItemSpawn").u32(inst).u32(item).u32(0).u8(0).u32(money).u32(owner).u8(1).u8(0)
                .u16(x).u16(y).u16(x).u16(y).u32(t).toBytes();
    }

    /**
     * the K names of the types (table 0xe62804, value = index + 5 - the PiNotice texts fit: 10 '경기장 밖으로 이동할 수 없습니다'
     * error, 12 the gift box notices, 13 '첫 번째 촛불이 켜졌습니다' uiAlert, 17 smallNotice).
     */
    public static final List<String> UI_MESSAGE_TYPES = List.of("worldChat", "messengerChat", "game", "system", "systemUndertone", "error",
            "errorNoUiSound", "notice", "uiAlert", "uiAlertUpper", "megaphoneWorld", "megaphoneStar", "smallNotice");

    /** the type value of a K name ('uiAlert' -> 13), or -1. */
    public static int uiMessageType(String name) {
        int i = UI_MESSAGE_TYPES.indexOf(name);
        return i < 0 ? -1 : i + 5;
    }

    /**
     * PdUiMessage [u32 type][wstr text][wstr extra] (T3 3/3: types 11 / 12): the K handler 0x79f0d0 shows the text with the
     * style of entry {@code type} of its UI style table (the same call shows result codes with type 10, 13). The PiNotice
     * data carry the type (10 / 12 / 13 / 17).
     */
    public static byte[] uiMessage(int type, String text, String extra) {
        return PacketWriter.message("PdUiMessage").u32(type).wstr(text).wstr(extra).toBytes();
    }

    /** PrItemGet [0][0][player][player] + item [1][item][0][0] | money [0][amount][0] (13 captured). */
    public static byte[] prItemGet(long player, long item, long money) {
        return prItemGet(0, player, item, money);
    }

    /** ... with a result code (K 0x7a28d0: the player's answer clears the 'picking up' flag +0x4a4, a code != 0 shows its message). */
    public static byte[] prItemGet(int code, long player, long item, long money) {
        PacketWriter w = PacketWriter.message("PrItemGet").u32(code).u32(0).u32(player).u32(player);
        return (item != 0 ? w.u8(1).u32(item).u32(0).u8(0) : w.u8(0).u32(money).u8(0)).toBytes();
    }

    /** PdItemGet (reactor give, T2 x6) [u32 0 x4][u8 1][item][u32 0][u8 0]. */
    public static byte[] pdItemGet(long item) {
        return PacketWriter.message("PdItemGet").u32(0).u32(0).u32(0).u32(0).u8(1).u32(item).u32(0).u8(0).toBytes();
    }

    /** PdItemOwnershipChange [inst][owner][u8 kind][u8 0] (T1 13/13: owner 0 kind 0 = anyone). */
    public static byte[] itemOwnershipChange(long inst) {
        return PacketWriter.message("PdItemOwnershipChange").u32(inst).u32(0).u8(0).u8(0).toBytes();
    }

    public static byte[] shopBuy(long item, int count, List<byte[]> entries) {
        return StatArchive.inventoryBlock(PacketWriter.message("PrShopBuy").u32(0).u8(3).u32(item).vint(count), entries, null).toBytes();
    }

    /** PrShopSell [0][inventory][rebuy element [u8 1][u32 0][u32 price][u8 3][item][vint count]] (price: T3 form). */
    public static byte[] shopSell(List<byte[]> entries, long item, int count, long price) {
        return StatArchive.inventoryBlock(PacketWriter.message("PrShopSell").u32(0), entries, null)
                .u8(1).u32(0).u32(price).u8(3).u32(item).vint(count).toBytes();
    }

    public static byte[] shopRebuy(long item, int count, List<byte[]> entries) {
        return StatArchive.inventoryBlock(PacketWriter.message("PrShopRebuy").u32(0).u8(3).u32(item).vint(count), entries, null).zeros(5).toBytes();
    }

    /** a refused rebuy: [u32 code][record flags 0][empty archive][u8 0][u32 0] - K 0x7aafb0 shows the code's message. */
    public static byte[] shopRebuyRefused(int code) {
        return PacketWriter.message("PrShopRebuy").u32(code).u8(0).zeros(16).zeros(5).toBytes();
    }

    /** PrInvenUse [u8 1][u32 slot][u8 1][inventory]. */
    public static byte[] invenUse(long slot, List<byte[]> entries) {
        if (entries.isEmpty()) {
            // nothing changed (a reusable item): an empty archive, mask all zero (T1 8219)
            return PacketWriter.message("PrInvenUse").u8(1).u32(slot).u8(1).zeros(15).u8(0).toBytes();
        }
        return StatArchive.inventoryBlock(PacketWriter.message("PrInvenUse").u8(1).u32(slot).u8(1), entries, null).toBytes();
    }

    public static byte[] invenMove(List<byte[]> entries) {
        return StatArchive.inventoryBlock(PacketWriter.message("PrInvenMove").u32(0), entries, null).toBytes();
    }

    public static byte[] repair(List<byte[]> entries) {
        return StatArchive.inventoryBlock(PacketWriter.message("PrRepair").u32(0), entries, null).toBytes();
    }

    /** PdVehicleAcquired [u8 1][u32 vehicle][u32 x] (T2 login list 65535). */
    public static byte[] vehicleAcquired(long vehicle) {
        return vehicleAcquired(vehicle, null);
    }

    /**
     * PdVehicleAcquired [u8 1][u32 vehicle][u32 date]: the K list entry (unit +0xeb4, 8 B) - date = the client date type,
     * 65535 = (0xffff, 0) no end; T2 3/3 carried real dates (f2b4 9a2e = 2026-10-29 13:15). An owned vehicle again =
     * 'extendedVehicle_s' (K 0x6e65bf).
     */
    public static byte[] vehicleAcquired(long vehicle, Integer packedExpire) {
        return PacketWriter.message("PdVehicleAcquired").u8(1).u32(vehicle).u32(packedExpire == null ? 65535 : packedExpire & 0xffffffffL).toBytes();
    }

    /** PdVehicleExpired [u32 n][n x u32 vehicle] (K 0x7b3c60 -> 0x6e6770: 'expiredVehicle_s' for each owned one listed). */
    public static byte[] vehicleExpired(java.util.List<Long> vehicles) {
        PacketWriter w = PacketWriter.message("PdVehicleExpired").u32(vehicles.size());
        vehicles.forEach(w::u32);
        return w.toBytes();
    }

    // ---- quests ----------------------------------------------------------------------------------------------------------

    /** PrQuestAccept [quest][0][0] + inventory block (accept items), else 16 zero bytes. */
    public static byte[] questAccept(long quest, List<byte[]> entries) {
        PacketWriter w = PacketWriter.message("PrQuestAccept").u32(quest).u32(0).u32(0);
        return (entries.isEmpty() ? w.zeros(16) : StatArchive.inventoryBlock(w, entries, null)).toBytes();
    }

    /**
     * a refused accept: [quest][u32 code][u32 item][empty archive]. K 0x6d2350 (code != 0) does not add the quest and shows
     * the code's message; 246 names the bag tab of {@code item}. WORK.md 4.91 had this wrong (no result field).
     */
    public static byte[] questAcceptRefused(long quest, int code, long item) {
        return PacketWriter.message("PrQuestAccept").u32(quest).u32(code).u32(item).zeros(16).toBytes();
    }

    /** a refused report: [npc][quest][u32 code][u32 item][empty archive] - K 0x6d2ac0, 267 names the bag tab of {@code item}. */
    public static byte[] questReportRefused(long npc, long quest, int code, long item) {
        return PacketWriter.message("PrQuestReport").u32(npc).u32(quest).u32(code).u32(item).zeros(16).toBytes();
    }

    /** PdQuestUpdateMission (24 B) [quest][mission][u32 1][previous][new]. */
    public static byte[] questUpdateMission(long quest, int mission, int previous, int now) {
        return PacketWriter.message("PdQuestUpdateMission").u32(quest).u32(mission).u32(1).u32(previous).u32(now).toBytes();
    }

    // ---- death -------------------------------------------------------------------------------------------------------------

    /** PdOpenRebirthDlg [u32 0][u32 EXP lost][u32 0] (field deaths 0, 2/2). */
    public static byte[] openRebirthDialog(long expLost) {
        return PacketWriter.message("PdOpenRebirthDlg").u32(0).u32(expLost).u32(0).toBytes();
    }

    // ---- reactors ----------------------------------------------------------------------------------------------------------

    /** PrReactorTrigger ok (T1 26 B) [u8 1][inst][reactor][arg][0][0][u8 1]. */
    public static byte[] reactorTriggerOk(long inst, long reactor, long arg) {
        return PacketWriter.message("PrReactorTrigger").u8(1).u32(inst).u32(reactor).u32(arg).u32(0).u32(0).u8(1).toBytes();
    }

    /** PrReactorTrigger fail [u8 0][inst][reactor][0][0][0][u8 0][u32 msg][u8 ff][u32 0][u8 0] (planet water: msg 437). */
    public static byte[] reactorTriggerFail(long inst, long reactor, long msg) {
        return PacketWriter.message("PrReactorTrigger").u8(0).u32(inst).u32(reactor).u32(0).u32(0).u32(0).u8(0).u32(msg).u8(0xff).u32(0).u8(0).toBytes();
    }

    /** older T2 gather form: [u8 0][u32 player][u32 inst][23 B 0]. */
    public static byte[] reactorTriggerT2(long player, long inst) {
        return PacketWriter.message("PrReactorTrigger").u8(0).u32(player).u32(inst).zeros(23).toBytes();
    }

    /** PdReactorChangeState [inst][state index in ReactorTable b7 order][u32 server tick]. */
    public static byte[] reactorChangeState(long inst, int state, long tick) {
        return PacketWriter.message("PdReactorChangeState").u32(inst).u32(state).u32(tick).toBytes();
    }

    public static byte[] reactorRemoved(long inst) {
        return PacketWriter.message("PdReactorRemovedNotify").u32(inst).toBytes();
    }

    /** PdZoneEffect [u32 entity or 0][wstr text][wstr effect '@ShineB' / '@smoke'][8 B 0]. */
    public static byte[] zoneEffect(long entity, String text, String effect) {
        return PacketWriter.message("PdZoneEffect").u32(entity).wstr(text).wstr(effect).u32(0).u32(0).toBytes();
    }

    /** PdZoSay [u32 speaker entity][wstr ''][wstr text]. */
    public static byte[] zoSay(long entity, String text) {
        return PacketWriter.message("PdZoSay").u32(entity).wstr("").wstr(text).toBytes();
    }
}
