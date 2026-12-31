package dev.everplanet.server.protocol;

import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

/**
 * The StatArchive family: PdStatArchive / PdChangeLevel bodies and the inventory blocks inside Pr* answers
 * (Python reference messages.py; client reader T1 0x975ab0 = K 0x57ce80, writer K 0x57d2f0). A 15-byte mask says which
 * fields follow; the fields come in the K reader's CODE order, not in mask bit order (bit 81 the entity id is read first,
 * bit 79 after bit 105 ...: {@link StatArchiveParser} has the whole order).
 *
 * <pre>
 * mask byte 0: 0x01 level, 0x02 HP, 0x04 MP, 0x08 FP (u16)       byte 10: 0x02 entity id, 0x80 EXP in level
 * byte 11: 0x01 [u32 0][u32 used SP], 0x02 buff elements, 0x04 cooldown, 0x08 title, 0x40 vitality, 0x80 warp uses
 * byte 12: 0x02 revive uses, 0x04 inventory entries, 0x10 durability event, 0x20 hit time (u32, bit 101 K 0x57d166),
 *          0x40 hit / cast / heal record (bit 102, K 0x57d17c -> 0x578750; the damage / heal records set both = 0x60),
 *          0x80 granted EXP (vint, bit 103)
 * byte 13: 0x01 five vints (bit 104, a loop of 5 at K 0x57d1a3; the builders write [u32 0] = four vint 0, then the base EXP)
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

    // ---- 버디몬 (archive bits 109 / 110 / 111 = mask byte 13 0x20 / 0x40 / 0x80; K readers 0x4d04c0 / 0x57deb0 / 0x57e080) ----

    /** no date (K global 0xe97a8c): [u16 0xffff][u16 0]. */
    public static final int NO_DATE = 0xffff;

    /**
     * a pet archive in reader order: inventory entries (byte 12 0x04), the whole pet bag (bit 109: [u32 bag size][i16 n]
     * [n x pet record]), the hatcheries (bit 110: [u32 n][n x hatchery record]) and pet bag operations (bit 111: [u32 n]
     * [ops]); null parts are left out, {@code player} non-null adds the entity id (the PdStatArchive form).
     */
    public static PacketWriter petBlock(PacketWriter w, List<byte[]> inventory, Integer bagSize, List<byte[]> bag, List<byte[]> hatcheries,
                                        List<byte[]> ops, Long player) {
        byte[] m = new byte[15];
        if (player != null) {
            m[10] = ENTITY_MASK10;
        }
        if (inventory != null) {
            m[12] = 0x04;
        }
        m[13] = (byte) ((bag != null ? 0x20 : 0) | (hatcheries != null ? 0x40 : 0) | (ops != null ? 0x80 : 0));
        w.bytes(m).u8(0);
        if (player != null) {
            w.u32(player);
        }
        if (inventory != null) {
            w.u32(inventory.size());
            inventory.forEach(w::bytes);
        }
        if (bag != null) {
            w.u32(bagSize == null ? 4 : bagSize).u16(bag.size());
            bag.forEach(w::bytes);
        }
        if (hatcheries != null) {
            w.u32(hatcheries.size());
            hatcheries.forEach(w::bytes);
        }
        if (ops != null) {
            w.u32(ops.size());
            ops.forEach(w::bytes);
        }
        return w;
    }

    /** the pet fields of {@link #petRecord}. */
    public record PetFields(long slot, long petId, int hp, long xp, int level, int life, int satiety, int intimacy, String name, int grade,
                            int state, int date, List<long[]> abilities) {
    }

    /**
     * pet record (K 0x4e3da0, CONFIRMED structure): [u8 mask] 1: [u32 +8][u32 +0x10 PetTable id][u32 +0x18 HP][u32 +0x1c 생명력]
     * [u32 +0x20 level][u32 +0x24 xp][u32 +0x28 포만감][u32 +0x2c 친밀도][wstr +0xc name][u32 +0x30 등급][4 B +0x14 state]
     * [4 B date +0x34][u8 n][n x (u8, u32) 특기]. CONFIRMED on the K pet window (2026-10-23: 'toto Lv.1', 체력 144/144,
     * 생명력 / 경험치 / 포만감 / 친밀도 bars, 특기 icon): +0x1c = 생명력, +0x24 = xp (the client shows xp / its own level table),
     * state 2 = summoned (shown in the main window), 3 = 기절 (깨우기); +8 = the bag slot (the 'slotIdx' of the requests,
     * found by +8 in K 0x6bf040 / 0x6bee10); +0x18 HP > 0 needed to summon (K 0x6bee48); GUESS: the date, the 특기 pair =
     * (type: K table 0xe62b98 1 buffSupport / 2 itemPickUp, param - the buffSupport icon shows).
     */
    public static byte[] petRecord(PetFields p) {
        PacketWriter w = new PacketWriter(64).u8(1).u32(p.slot()).u32(p.petId()).u32(Math.max(0, p.hp())).u32(p.life())
                .u32(p.level()).u32(Math.min(p.xp(), 0xffffffffL)).u32(p.satiety()).u32(p.intimacy()).wstr(p.name()).u32(p.grade()).u32(p.state())
                .u32(p.date() & 0xffffffffL).u8(p.abilities().size());
        for (long[] a : p.abilities()) {
            w.u8((int) a[0]).u32(a[1]);
        }
        return w.toBytes();
    }

    /** pet bag op 1 (add) / 4 (update): [u8 op][i16 slot][pet record] (K 0x4d0220). */
    public static byte[] petPut(int op, int slot, byte[] record) {
        return new PacketWriter(4 + record.length).u8(op).u16(slot).bytes(record).toBytes();
    }

    /** pet bag op 2: [u8 2][i16 slot] - the slot empties. */
    public static byte[] petRemove(int slot) {
        return new PacketWriter(3).u8(2).u16(slot).toBytes();
    }

    /** pet bag op 5: [u8 5][i16 slot] (K +0xac; GUESS: the summoned pet's slot, -1 = none). */
    public static byte[] petSummoned(int slot) {
        return new PacketWriter(3).u8(5).u16(slot & 0xffff).toBytes();
    }

    /**
     * hatchery record (K reader 0x4e3ba0 / writer 0x4e3c30, CONFIRMED structure; 0x20 B in memory): [u8 mask]
     * 1: [u32 +0] 2: [u64 +8 hatchery id] 4: [u32 +0x10 egg item] 8: [date +0x14] always: [u32 +0x18 영양도] 0x10: [u32 +0x1c state].
     * The writer sets 2 / 4 / 0x10 for non-zero fields and 8 for a date other than 'none'. Meanings from the hatchery
     * window (K 0x6c55b0 / 0x6c52a2 / 0x6c6a81, window +0x40 = the record): +8 = the 'phId' of the requests (lookup 0x4d0020),
     * +0x10 > 0 = an egg is in, +0x18 = 0 -> 'stopHatcheryByNutrity', +0x1c 1 = hatching (the date = when it hatches,
     * the time left is shown from it), 2 = incubationFailed, 3 = hatched. +0 UNKNOWN (left out).
     */
    public static byte[] hatcheryRecord(long id, long egg, int nutrition, int state, Integer doneDate) {
        int mask = (id != 0 ? 2 : 0) | (egg != 0 ? 4 : 0) | (doneDate != null ? 8 : 0) | (state != 0 ? 0x10 : 0);
        PacketWriter w = new PacketWriter(32).u8(mask);
        if (id != 0) {
            w.u64(id);
        }
        if (egg != 0) {
            w.u32(egg);
        }
        if (doneDate != null) {
            w.u32(doneDate & 0xffffffffL);
        }
        w.u32(Math.max(0, nutrition));
        if (state != 0) {
            w.u32(state);
        }
        return w.toBytes();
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

    /**
     * a client-computed Dd hit answered: the request's archive with HP set (mask byte 0 |= 0x02, vint new HP where the K
     * reader 0x57cf2f reads it: after the bits 81 / 82 / 83 / 0 fields; an HP already there is replaced).
     */
    public static byte[] ddHit(byte[] requestArchive, int hp) {
        return ddHit(requestArchive, hp, -1, 0, 0);
    }

    /**
     * the same with a knockback (distance > 0): the hit element's flags get 0x200 and its [i8 direction 0..7][f32 world
     * distance][u32 new move sequence] (reader T1 0x57215d: +0x40 i8, +0x44 f32, +0x48 u32, absent = -1 / 0.0; T3 tail
     * 04 00004040 01000000) goes where K reads it: after the 0x80 / 0x100 data and BEFORE the 0x400 / 0x800 data (K
     * 0x578750 tests 0x200 at 0x57893d, 0x400 at 0x578987, 0x800 at 0x5789e7). Appending it at the end of the archive
     * (the old form) made the client read it as the 0x800 data of a request with flags 0x867 (T1 8 captured). Positions
     * come from {@link StatArchiveParser#parse} - a layout it rejects throws its FormatException; without a hit element
     * there is no knockback to carry and only the HP is set. Bytes after the parsed archive end are copied unchanged
     * (callers pass exact slices from {@link StatArchiveParser#parseList}).
     */
    public static byte[] ddHit(byte[] requestArchive, int hp, int dir, double knockback, int seq) {
        StatArchiveParser.Parsed a = StatArchiveParser.parse(requestArchive, 0);
        StatArchiveParser.Hit hit = a.hit();
        boolean push = knockback > 0 && hit != null;
        byte[] m = Arrays.copyOf(requestArchive, 15);
        m[0] |= 0x02;
        PacketWriter w = PacketWriter.message("PdStatArchive").bytes(m).bytes(Arrays.copyOfRange(requestArchive, 15, a.hpAt())).vint(hp);
        if (!push) {
            return w.bytes(Arrays.copyOfRange(requestArchive, a.hpEnd(), requestArchive.length)).toBytes();
        }
        int kbEnd = hit.knockbackAt() + ((hit.flags() & 0x200) != 0 ? 9 : 0);    // a tail already there is replaced
        return w.bytes(Arrays.copyOfRange(requestArchive, a.hpEnd(), hit.at())).u32(hit.flags() | 0x200)
                .bytes(Arrays.copyOfRange(requestArchive, hit.at() + 4, hit.knockbackAt()))
                .u8(dir & 0xff).f32((float) knockback).u32(seq)
                .bytes(Arrays.copyOfRange(requestArchive, kbEnd, requestArchive.length)).toBytes();
    }

    /**
     * heal result record (T3 3/3): [mask byte0 HP 0x02 / MP 0x04, byte10 0x02, byte12 0x60 = bits 101 + 102][0][player][vint value][u32 0]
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
     * [vint granted (bit 103)][bit 104: five vints (K 0x57d1a3) = the u32 0 (four vint 0) + vint base] (CONFIRMED against
     * all 36 B captures; the bytes are the same either way, only bit 104 is five values, not 'u32 0 + base').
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

    /**
     * PrQuestReport [u32 npc][u32 quest][u32 0][u32 0] + PdChangeLevel layout with the reward entries (mask byte12 0x04);
     * the trailing [vint granted][u32 0][vint base] = bit 103 + the five vints of bit 104 as in {@link #changeLevel}.
     */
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
