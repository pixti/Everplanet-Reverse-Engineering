package dev.everplanet.server.protocol;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * The StatArchive family: PdStatArchive / PdChangeLevel bodies and the inventory blocks inside Pr* answers
 * (Python reference messages.py; client reader 0x975ab0). A 15-byte mask says which fields follow, in mask bit order.
 *
 * <pre>
 * mask byte 0: 0x01 level, 0x02 HP, 0x04 MP, 0x08 FP (u16)       byte 10: 0x02 entity id, 0x80 EXP in level
 * byte 11: 0x01 [u32 0][u32 used SP], 0x02 buff elements, 0x04 cooldown, 0x08 title, 0x40 vitality, 0x80 warp uses
 * byte 12: 0x02 revive uses, 0x04 inventory entries, 0x10 durability event, 0x40 cast record, 0x60 damage / heal record,
 *          0x80 granted EXP     byte 13: 0x01 base EXP
 * </pre>
 * Every builder below was rebuilt byte-identical from a capture by the reference selftest unless noted.
 */
public final class StatArchive {

    private static final byte[] INV_MASK_PD = hex("000000000000000000000200040000");
    private static final byte[] INV_MASK_PR = hex("000000000000000000000000040000");
    private static final byte[] CHANGE_LEVEL_MASK = hex("000000000000000000008040800100");
    private static final byte[] BUFF_MASK = hex("000000000000000000000202000000");
    private static final byte[] HIT_MASK = hex("020000000000000000000200600000");
    private static final byte[] COOLDOWN_MASK = hex("000000000000000000000204000000");
    public static final int ENTITY_MASK10 = 0x02;

    /** damage record kinds: 0x22 hit, 0x21 dodge, 0x02 tick of a debuff without a source. */
    public static final int HIT_HIT = 0x22;
    public static final int HIT_DODGE = 0x21;
    public static final int HIT_DOT_TICK = 0x02;
    /** durability event kind 3 = death penalty (the client takes GameConstDb percent itself). */
    public static final int DUR_EVENT_DEATH = 3;

    private StatArchive() {
    }

    private static byte[] hex(String h) {
        return HexFormat.of().parseHex(h);
    }

    private static PacketWriter archive(byte[] mask) {
        return PacketWriter.message("PdStatArchive").bytes(mask).u8(0);
    }

    // ---- inventory -----------------------------------------------------------------------------------------------------

    /** inventory block with the player id: [mask byte10 0x02, byte12 0x04][u8 0][u32 player][u32 n][entries]. */
    public static PacketWriter inventoryBlock(PacketWriter w, List<byte[]> entries, Long player) {
        if (player != null) {
            w.bytes(INV_MASK_PD).u8(0).u32(player);
        } else {
            w.bytes(INV_MASK_PR).u8(0);
        }
        w.u32(entries.size());
        entries.forEach(w::bytes);
        return w;
    }

    /** a standalone inventory block (inside Pr* answers): mask byte 12 0x04 only. */
    public static byte[] inventoryBlock(List<byte[]> entries) {
        return inventoryBlock(new PacketWriter(), entries, null).toBytes();
    }

    public static byte[] inventory(long player, List<byte[]> entries) {
        return inventoryBlock(PacketWriter.message("PdStatArchive"), entries, player).toBytes();
    }

    // ---- monster card book (archive bit 99, mask byte 12 0x08; element reader T1 0x7cc610) ------------------------------

    /**
     * an archive with an optional inventory list (byte 12 0x04) and the card book operations (0x08), in reader order;
     * {@code player} non-null adds the entity id (byte 10 0x02, the PdStatArchive form).
     */
    public static PacketWriter cardBookBlock(PacketWriter w, List<byte[]> inventory, List<byte[]> cardOps, Long player) {
        byte[] m = new byte[15];
        m[12] = (byte) ((inventory != null ? 0x04 : 0) | 0x08);
        if (player != null) {
            m[10] = ENTITY_MASK10;
        }
        w.bytes(m).u8(0);
        if (player != null) {
            w.u32(player);
        }
        if (inventory != null) {
            w.u32(inventory.size());
            inventory.forEach(w::bytes);
        }
        w.u32(cardOps.size());
        cardOps.forEach(w::bytes);
        return w;
    }

    /**
     * card book element 1 (add) / 4 (update) [u8 op][i16 slot][card record]. Card record (T1 0x58f2b0): [u16 mask]
     * 1: [u32 MonsterCardTable id] 2: [u8] 4: [u16, 1 when absent] 8: [vint] 0x100: [u32][u32]. Written here: 2 = the gold
     * card flag, 8 = accumulated xp (GUESS: meanings not confirmed; the 4 field left out = 1).
     */
    public static byte[] cardPut(int op, int slot, int cardId, boolean gold, long xp) {
        int mask = 1 | (gold ? 2 : 0) | (xp > 0 ? 8 : 0);
        PacketWriter w = new PacketWriter(16).u8(op).u16(slot).u16(mask).u32(cardId);
        if (gold) {
            w.u8(1);
        }
        if (xp > 0) {
            w.vint((int) Math.min(xp, Integer.MAX_VALUE));
        }
        return w.toBytes();
    }

    /** card book element 2: [u8 2][i16 slot] - the slot empties. */
    public static byte[] cardRemove(int slot) {
        return new PacketWriter(3).u8(2).u16(slot).toBytes();
    }

    /**
     * card book element 5 [u8 5][u8 kind][i8 n]: T1 PrMonsterCardBookOpen [05 01 01][05 00 19] = deck slot 1 open and 25
     * card slots, PrMonsterCardBookOpenDeckSlot [05 01 01] (kind 1 = deck slot n open, kind 0 = card slot count n).
     */
    public static byte[] cardSetting(int kind, int n) {
        return new PacketWriter(3).u8(5).u8(kind).u8(n).toBytes();
    }

    // ---- HP / MP -------------------------------------------------------------------------------------------------------

    /** [mask byte0 HP 0x02 / MP 0x04 / FP 0x08, byte10 0x02][0][player][vint HP][vint MP][u16 FP]. */
    public static byte[] hpMp(long player, Integer hp, Integer mp, Integer fp) {
        byte[] m = new byte[15];
        m[10] = ENTITY_MASK10;
        PacketWriter tail = new PacketWriter(16);
        if (hp != null) {
            m[0] |= 0x02;
            tail.vint(hp);
        }
        if (mp != null) {
            m[0] |= 0x04;
            tail.vint(mp);
        }
        if (fp != null) {
            m[0] |= 0x08;
            tail.u16(fp);
        }
        return archive(m).u32(player).bytes(tail.toBytes()).toBytes();
    }

    /** potion answer (T1 2/2): [HP][MP] + inventory entries in one archive. */
    public static byte[] hpMpInventory(long player, List<byte[]> entries, Integer hp, Integer mp) {
        byte[] m = new byte[15];
        m[10] = ENTITY_MASK10;
        m[12] = 0x04;
        PacketWriter tail = new PacketWriter(16);
        if (hp != null) {
            m[0] |= 0x02;
            tail.vint(hp);
        }
        if (mp != null) {
            m[0] |= 0x04;
            tail.vint(mp);
        }
        PacketWriter w = archive(m).u32(player).bytes(tail.toBytes()).u32(entries.size());
        entries.forEach(w::bytes);
        return w.toBytes();
    }

    /** durability event [mask byte10 0x02, byte12 0x10][0][player][u16 kind][i16 amount]. */
    public static byte[] durabilityEvent(long player, int kind, int amount) {
        byte[] m = new byte[15];
        m[10] = ENTITY_MASK10;
        m[12] = 0x10;
        return archive(m).u32(player).u16(kind).u16(amount).toBytes();
    }

    // ---- damage records ------------------------------------------------------------------------------------------------

    /**
     * monster -> player hit (T1 400 hits): [mask HIT][0][player][vint HP] + [u32 hit ms][u32 103][u8 1][vint change][u8 0]
     * [u8 1][u8 kind][u8 a if kind & 1][u16 b if kind & 2][i16 c if kind & 0x20][u32 attacker][u8 0][u32 skill][u8 level][u8 ff].
     */
    public static byte[] hitTaken(long player, int hp, long hitMs, int change, int kind, long attacker, long skill, Integer a,
                                  Integer b, int level, int c) {
        return hitTaken(player, hp, hitMs, change, kind, attacker, skill, a, b, level, c, 0);
    }

    /**
     * the same with a knockback (the skill's SrForceMove distance in metres, 0 = none): u32 103 | 0x200 and a tail
     * [u8 ff][f32 distance][u32 0] (CONFIRMED T1 5/5: 2061085 / 2061304 3.0, 2061112 2.0; the client moves itself and
     * reports the slide as PuChaPosNotify state 33 - no server position).
     */
    public static byte[] hitTaken(long player, int hp, long hitMs, int change, int kind, long attacker, long skill, Integer a,
                                  Integer b, int level, int c, double knockback) {
        boolean push = knockback > 0;
        PacketWriter w = archive(HIT_MASK).u32(player).vint(hp).u32(hitMs).u32(push ? 103 | 0x200 : 103).u8(1).vint(change).u8(0).u8(1).u8(kind);
        if ((kind & 1) != 0) {
            w.u8(a == null ? 0 : a);
        }
        if ((kind & 2) != 0) {
            w.u16(b == null ? 0 : b);
        }
        if ((kind & 0x20) != 0) {
            w.u16(c);
        }
        w.u32(attacker).u8(0).u32(skill).u8(level).u8(0xff);
        if (push) {
            w.u8(0xff).f32((float) knockback).u32(0);
        }
        return w.toBytes();
    }

    /** server-judged player area hit on a monster (T1 51 B): [target][vint HP][u32 0][u32 103][u8 2][vint -dmg]... */
    public static byte[] areaHit(long target, int hp, int dmg, long attacker, long skill, int level) {
        int d = Math.max(0, Math.min(dmg, 0xffff));
        return archive(HIT_MASK).u32(target).vint(Math.max(0, hp)).u32(0).u32(103).u8(2).vint(-d).u8(0).u8(1).u8(2).u16(d)
                .u32(attacker).u8(0).u32(skill).u8(level & 0xff).u8(0).toBytes();
    }

    /**
     * T3 hit record of fights the server runs (pet on a monster, monster on a decoy; T3 40+): [target][vint HP][u32 0]
     * [u32 0x63][u8 1][vint change][u8 1][u8 0x25][u8 1 hit / 4 miss][u32 damage][u16 0][attacker][u8 ff][u32 skill]
     * [u8 level][u8 ff].
     */
    public static byte[] hitT3(long target, int hp, int dmg, boolean miss, long attacker, long skill, int level) {
        int d = miss ? 0 : Math.max(0, dmg);
        return archive(HIT_MASK).u32(target).vint(Math.max(0, hp)).u32(0).u32(0x63).u8(1).vint(-d).u8(1).u8(0x25).u8(miss ? 4 : 1).u32(d).u16(0)
                .u32(attacker).u8(0xff).u32(skill).u8(level & 0xff).u8(0xff).toBytes();
    }

    /**
     * a damage-over-time tick on a monster from the player's debuff (45 B, T1 70 + 37: target 0x7010xxxx, attacker =
     * the player): [u32 0][u32 0x127][u8 9][vint -amount][u8 0][u8 1][u8 2][u16 amount][u32 attacker].
     */
    public static byte[] dotTickBy(long target, int hp, int amount, long attacker) {
        int d = Math.max(0, Math.min(amount, 0xffff));
        return archive(HIT_MASK).u32(target).vint(Math.max(0, hp)).u32(0).u32(0x127).u8(9).vint(-d).u8(0).u8(1).u8(2).u16(d).u32(attacker).toBytes();
    }

    /** debuff tick without a source (41 B, T1 4/4): [u32 0][u32 39][u8 9][vint -amount][u8 0][u8 1][u8 2][u16 amount]. */
    public static byte[] dotTick(long player, int hp, int amount) {
        return archive(HIT_MASK).u32(player).vint(hp).u32(0).u32(39).u8(9).vint(-amount).u8(0).u8(1).u8(HIT_DOT_TICK).u16(amount).toBytes();
    }

    /** a client-computed Dd hit answered: the request's archive with HP set (mask byte 0 |= 0x02, vint new HP). */
    public static byte[] ddHit(byte[] requestArchive, int hp) {
        return ddHit(requestArchive, hp, -1, 0, 0);
    }

    /**
     * the same with a knockback (distance > 0): the hit element's flags (archive bytes 24..28, after [u8 0][target][u32
     * hit ms]) get 0x200 and the element ends with [i8 direction 0..7][f32 world distance][u32 new move sequence]
     * (reader T1 0x57215d: +0x40 i8, +0x44 f32, +0x48 u32, absent = -1 / 0.0; T3 tail 04 00004040 01000000).
     */
    public static byte[] ddHit(byte[] requestArchive, int hp, int dir, double knockback, int seq) {
        byte[] m = Arrays.copyOf(requestArchive, 15);
        m[0] |= 0x02;
        byte[] rest = Arrays.copyOfRange(requestArchive, 20, requestArchive.length);
        boolean push = knockback > 0 && rest.length >= 8;
        if (push) {
            rest[5] |= 0x02;                                       // u32 flags at rest[4..8] |= 0x200
        }
        PacketWriter w = PacketWriter.message("PdStatArchive").bytes(m).bytes(Arrays.copyOfRange(requestArchive, 15, 20)).vint(hp).bytes(rest);
        if (push) {
            w.u8(dir & 0xff).f32((float) knockback).u32(seq);
        }
        return w.toBytes();
    }

    /**
     * heal result record (T3 3/3): [mask byte0 HP 0x02 / MP 0x04, byte10 0x02, byte12 0x60][0][player][vint value][u32 0]
     * [u32 0x41 | bit][u8 3][vint amount][u32 caster][u8 seq][u32 skill][u8 level][u8 ff].
     */
    public static byte[] healRecord(long player, int value, boolean hpStat, int amount, long caster, int seq, long skill64) {
        int bit = hpStat ? 0x02 : 0x04;
        byte[] m = new byte[15];
        m[0] = (byte) bit;
        m[10] = 0x02;
        m[12] = 0x60;
        return archive(m).u32(player).vint(value).u32(0).u32(0x41 | bit).u8(3).vint(amount).u32(caster).u8(seq)
                .u32(skill64 & 0xffffffffL).u8((int) (skill64 >>> 32)).u8(0xff).toBytes();
    }

    /** cast record (T1 신속 물약 III, seq 6): [mask byte10 0x02, byte12 0x40][0][player][u32 0x40][u32 player][u8 seq][u32 skill][u8 level][ff]. */
    public static byte[] castRecord(long player, int seq, long skill64) {
        byte[] m = new byte[15];
        m[10] = 0x02;
        m[12] = 0x40;
        return archive(m).u32(player).u32(0x40).u32(player).u8(seq).u32(skill64 & 0xffffffffL).u8((int) (skill64 >>> 32)).u8(0xff).toBytes();
    }

    /** skill cooldown (T1 2160003 937 / 1297): [mask byte10 0x02, byte11 0x04][0][player][u32 1][u32 skill][u32 ms]. */
    public static byte[] cooldown(long player, long skill, long ms) {
        return archive(COOLDOWN_MASK).u32(player).u32(1).u32(skill).u32(ms).toBytes();
    }

    // ---- buffs ---------------------------------------------------------------------------------------------------------

    /**
     * one buff element (reader T1 0x437840): [u32 serial][u32 buff][u8 k = 0][u32 +8][u32 +0xc][u8 stacks][u32 tick]
     * [vint +0x18][u8 +0x1c][u32 +0x38]. The u8 at +0x10 is the stack count, not an on flag (CONFIRMED static): the unit
     * merge T1 0x56dbd2 appends an element whose count is non-zero without looking for its serial and removes the serial
     * when it is 0; the buff icon T1 0x9d367a writes the count on the icon when it is above 1. A new count therefore goes
     * as [old serial 0] then [serial n] in one message, or the icon doubles.
     */
    public record BuffElement(long serial, long buff, int stacks, long tick) {
        public BuffElement(long serial, long buff, boolean on, long tick) {
            this(serial, buff, on ? 1 : 0, tick);
        }
    }

    public static byte[] buffs(long player, List<BuffElement> elements) {
        PacketWriter w = archive(BUFF_MASK).u32(player).u32(elements.size());
        for (BuffElement e : elements) {
            w.u32(e.serial()).u32(e.buff()).zeros(9);
            if (e.stacks() > 0) {
                w.u8(Math.min(e.stacks(), 0xff)).u32(e.tick()).zeros(6);
            } else {
                w.u8(0).zeros(10);
            }
        }
        return w.toBytes();
    }

    public static byte[] buff(long player, long serial, long buff, boolean on, long tick) {
        return buffs(player, List.of(new BuffElement(serial, buff, on, tick)));
    }

    /** ride / dismount element: [u32 1][u32 vehicle][u32 buff][9 B 0][u8 on][10 B 0] (T1-2 x3, T1-4 x5). */
    public static byte[] ride(long player, long vehicle, long buff, boolean on) {
        return archive(BUFF_MASK).u32(player).u32(1).u32(vehicle).u32(buff).zeros(9).u8(on ? 1 : 0).zeros(10).toBytes();
    }

    // ---- PdChangeLevel -------------------------------------------------------------------------------------------------

    /**
     * kill / level-up: [mask][u8 0][u8 level if levelled][u32 EXP in level][u32 0][u32 used SP if levelled][u32 vitality]
     * [vint granted][u32 0][vint base] (CONFIRMED against all 36 B captures).
     */
    public static byte[] changeLevel(long exp, long vitality, long gained, long base, Integer level, Integer usedSp) {
        byte[] m = CHANGE_LEVEL_MASK.clone();
        PacketWriter body = new PacketWriter(32);
        if (level != null) {
            m[0] |= 0x01;
            body.u8(level);
        }
        body.u32(exp);
        if (level != null) {
            m[11] |= 0x01;
            body.u32(0).u32(usedSp == null ? 0 : usedSp);
        }
        body.u32(vitality).vint((int) gained).u32(0).vint((int) base);
        return PacketWriter.message("PdChangeLevel").bytes(m).u8(0).bytes(body.toBytes()).toBytes();
    }

    /** PdChangeLevel with one mask bit and a u8 / u32 value (revive uses bit 97, warp uses, title). */
    public static byte[] changeLevelField(int maskByte, int maskBit, byte[] value) {
        byte[] m = new byte[15];
        m[maskByte] = (byte) maskBit;
        return PacketWriter.message("PdChangeLevel").bytes(m).u8(0).bytes(value).toBytes();
    }

    /** money change as a PdChangeLevel inventory block (transport fare). */
    public static byte[] changeLevelInventory(List<byte[]> entries) {
        return inventoryBlock(PacketWriter.message("PdChangeLevel"), entries, null).toBytes();
    }

    /** PrQuestReport [u32 npc][u32 quest][u32 0][u32 0] + PdChangeLevel layout with the reward entries (mask byte12 0x04). */
    public static byte[] questReport(long npc, long quest, long exp, long vitality, long gained, long base, List<byte[]> entries,
                                     Integer level, Integer usedSp) {
        byte[] m = CHANGE_LEVEL_MASK.clone();
        m[12] |= 0x04;
        PacketWriter body = new PacketWriter(64);
        if (level != null) {
            m[0] |= 0x01;
            body.u8(level);
        }
        body.u32(exp);
        if (level != null) {
            m[11] |= 0x01;
            body.u32(0).u32(usedSp == null ? 0 : usedSp);
        }
        body.u32(vitality).u32(entries.size());
        entries.forEach(body::bytes);
        body.vint((int) gained).u32(0).vint((int) base);
        return PacketWriter.message("PrQuestReport").u32(npc).u32(quest).u32(0).u32(0).bytes(m).u8(0).bytes(body.toBytes()).toBytes();
    }
}
