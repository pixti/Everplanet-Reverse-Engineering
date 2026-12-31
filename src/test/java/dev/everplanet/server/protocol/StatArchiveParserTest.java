package dev.everplanet.server.protocol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.item.InventoryEntry;
import dev.everplanet.server.protocol.StatArchiveParser.FormatException;
import dev.everplanet.server.protocol.StatArchiveParser.Hit;
import dev.everplanet.server.protocol.StatArchiveParser.Parsed;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * StatArchiveParser against the K reader grammar (0x57ce80, WORK.md 4.114): captured multi-target requests, every variable-length
 * field, every rejection rule, the S2C builders, the knockback position fix and (with the reference project) every
 * captured archive.
 */
class StatArchiveParserTest {

    private static byte[] h(String s) {
        return HexFormat.of().parseHex(s);
    }

    private static String hex(byte[] b) {
        return HexFormat.of().formatHex(b);
    }

    // ---- captured requests (analysis/net/<session>/events.jsonl "hex") ----------------------------------------------------

    /** T1-20260929-030325 t=352731: Dd, 2 targets of 48 B and 49 B (different DMG element counts). */
    static final String T1_DD2 = "9a130e7282f520000200000035464c0dffffffff040b1b01010100000000000000000000000002000000000000000000000000000200600000000c2010700701000067000000013400012215000701830300000482f5200002ff0000000000000000000002006000000007201070430100006700000001270001230308004301830300000482f52000020000";
    /** T3-20261005-190924 t=4207093: Dd, 2 x 47 B. */
    static final String T3_DD2 = "9a130e72931c210001000000be6d9601ffffffff030784018000000000000000000000000000020000000000000000000000000002006000000031010040160400006700000001000001210416042f00000003931c210001ff000000000000000000000200600000002f010040bd03000067000000010000012104bd032f00000003931c2100010000";
    /** T3-20261005-190924 t=4181410: Dd, 3 targets (47 / 49 / 47 B). */
    static final String T3_DD3 = "9a130e72931c2100010000006b099601ffffffff030723017800000000000000000000000000030000000000000000000000000002006000000031010040370200006700000001000001210437022f00000003931c210001ff000000000000000000000200600000002d0100402103000067000000012000012303010021032f00000003931c21000100000000000000000000000200600000002f010040630200006700000001000001210463022f00000003931c2100010100";
    /** T3-20261008-232823 t=4343802: Dd, 4 targets (54 / 55 / 54 / 54 B). */
    static final String T3_DD4 = "9a130e721ffa1e0002000000f37b3910ffffffff04257f0019010000000000000000000000000400000000000000000000000000020060000000d4010040fb01000067000000017d20000222b6014c01226802fb0142000000041ffa1e0002ff00000000000000000000020060000000dd0100403e0300006700000001691b00022233028f02230337013e0342000000041ffa1e00020000000000000000000000020060000000d50100401702000067000000016a200002221302680122f801170242000000041ffa1e00020100000000000000000000020060000000d60100403b02000067000000016021000222b8018c012269023b0242000000041ffa1e00020200";
    /** T1-20261003-201302 t=1775341: Dd with hit flags 0x867 (the 0x800 block [i8 0][i8 0][u8 1]). */
    static final String T1_DD867 = "9a130e7272ce2000010000000daea925ffffffff042b1c01a7050000000000000000000000000100000000000000000000000000020060000000061010705500000067080000013400012215005500ff0800000472ce200001ff00000100";
    /** T1-20260929-221218 t=178779: Buff, 1 target, hit flags 0x41 (no HP change). */
    static final String T1_BUFF = "2d66c11d615520000100000075346511950100000100000000000000000000000000020060000000e5050000000000004100000005e5050000066155200001ff00";
    /** T1-20260929-030325 t=249996: Dd swing without a target (n = 0, 43 B). */
    static final String T1_DD0 = "9a130e7281f5200001000000c8b44a0dffffffff030bbb00c0050000000000000000000000000000000000";

    private static List<Parsed> dd(String hex) {
        return StatArchiveParser.parseList(h(hex), 38, 1);
    }

    @Test
    void t1TwoTargetsOfDifferentLengths() {
        byte[] b = h(T1_DD2);
        List<Parsed> l = StatArchiveParser.parseList(b, 38, 1);
        assertEquals(2, l.size());
        assertEquals(42, l.get(0).start());
        assertEquals(90, l.get(0).end());
        assertEquals(90, l.get(1).start());
        assertEquals(139, l.get(1).end());
        assertEquals(b.length - 1, l.get(1).end(), "one trailing byte");
        assertEquals(48, l.get(0).length());
        assertEquals(49, l.get(1).length());
        assertEquals(0x7010200CL, l.get(0).entityId());
        assertEquals(0x70102007L, l.get(1).entityId());
        assertEquals(263L, l.get(0).hitMs());
        assertEquals(323L, l.get(1).hitMs());
        for (Parsed p : l) {
            assertEquals(0x67, p.hit().flags());
            assertNull(p.hp());
            assertEquals(p.start() + 20, p.hpAt(), "HP goes after [mask][X][u32 id]");
            assertEquals(p.hpAt(), p.hpEnd());
            assertEquals(p.start() + 24, p.hit().at());
            assertEquals(p.end(), p.hit().end());
            assertEquals(p.end(), p.hit().knockbackAt(), "no 0x400 / 0x800 data: the knockback goes at the end");
        }
        assertEquals(-21, l.get(0).hit().v2());
        assertEquals(-8, l.get(1).hit().v2());
        assertEquals(0, l.get(0).hit().v4());
        assertEquals(48, StatArchiveParser.length(b, 42));
    }

    @Test
    void t3TwoThreeFourTargets() {
        List<Parsed> two = dd(T3_DD2);
        assertEquals(List.of(0x40000131L, 0x4000012fL), two.stream().map(Parsed::entityId).toList());
        assertEquals(List.of(47, 47), two.stream().map(Parsed::length).toList());
        assertEquals(List.of(1046L, 957L), two.stream().map(Parsed::hitMs).toList());

        List<Parsed> three = dd(T3_DD3);
        assertEquals(List.of(0x40000131L, 0x4000012dL, 0x4000012fL), three.stream().map(Parsed::entityId).toList());
        assertEquals(List.of(47, 49, 47), three.stream().map(Parsed::length).toList());
        assertEquals(List.of(0, -1, 0), three.stream().map(p -> p.hit().v2()).toList());

        List<Parsed> four = dd(T3_DD4);
        assertEquals(List.of(0x400001d4L, 0x400001ddL, 0x400001d5L, 0x400001d6L), four.stream().map(Parsed::entityId).toList());
        assertEquals(List.of(-1054, -874, -1035, -1057), four.stream().map(p -> p.hit().v2()).toList());
        assertEquals(List.of(54, 55, 54, 54), four.stream().map(Parsed::length).toList());
        assertEquals(259, four.get(3).end());
    }

    @Test
    void flags867ConsumesThe800Block() {
        byte[] b = h(T1_DD867);
        List<Parsed> l = StatArchiveParser.parseList(b, 38, 1);
        assertEquals(1, l.size());
        Hit hit = l.get(0).hit();
        assertEquals(0x867, hit.flags());
        assertEquals(-21, hit.v2());
        assertEquals(0x70101006L, l.get(0).entityId());
        assertEquals(93, l.get(0).end());
        assertEquals(90, hit.knockbackAt(), "the 0x800 block [00][00][01] is after the knockback position");
        assertEquals("000001", hex(Arrays.copyOfRange(b, hit.knockbackAt(), hit.end())));
    }

    @Test
    void buffRequestWithoutHpChange() {
        byte[] b = h(T1_BUFF);
        List<Parsed> l = StatArchiveParser.parseList(b, 20, 1);
        assertEquals(1, l.size());
        assertEquals(1509L, l.get(0).entityId());
        assertEquals(0x41, l.get(0).hit().flags());
        assertNull(l.get(0).hit().v2(), "flags 0x41: no vint 2, the old fixed offset +29 read the attacker id");
        assertEquals(24, l.get(0).start());
        assertEquals(b.length - 1, l.get(0).end());
    }

    @Test
    void swingWithoutTarget() {
        byte[] b = h(T1_DD0);
        assertEquals(43, b.length);
        assertEquals(List.of(), StatArchiveParser.parseList(b, 38, 1));
    }

    /** two targets with different masks: the old 14-byte mask search could not find the second one. */
    @Test
    void targetsWithDifferentMasks() {
        byte[] a1 = new PacketWriter().bytes(mask(81, 1, 101, 102)).u8(0).u32(0x70102001L).vint(-5000).u32(100).u32(0x67).u8(1).vint(-30).vint(0)
                .u8(1).u8(0x22).u16(30).u16(1).u32(899).u8(4).u32(2160003).u8(1).u8(0xff).toBytes();
        byte[] a2 = new PacketWriter().bytes(mask(81, 82, 101, 102)).u8(0).u32(0x70102002L).u8(3).u8(9).u32(7).u32(120).u32(0x67).u8(1).vint(-9000)
                .vint(0).u8(0).u32(899).u8(4).u32(2160003).u8(1).u8(0xff).toBytes();
        byte[] req = new PacketWriter().zeros(38).u32(2).bytes(a1).bytes(a2).u8(0).toBytes();
        List<Parsed> l = StatArchiveParser.parseList(req, 38, 1);
        assertEquals(2, l.size());
        assertEquals(42 + a1.length, l.get(1).start());
        assertEquals(-5000, l.get(0).hp());
        assertEquals(62, l.get(0).hpAt());
        assertEquals(0x70102002L, l.get(1).entityId());
        assertEquals(-9000, l.get(1).hit().v2());
        assertEquals(l.get(1).start() + 26, l.get(1).hpAt(), "after the id and the bit 82 field [u8 3][1 B][4 B]");
        assertArrayEquals(a2, l.get(1).slice(req));
    }

    // ---- every field (K code order, WORK.md 4.114) -------------------------------------------------------------------------

    /** the 44 bits in K reader code order. */
    private static final int[] ORDER = {81, 82, 83, 0, 1, 2, 3, 74, 75, 76, 77, 78, 84, 85, 86, 87, 88, 89, 90, 91, 92, 93, 94, 95, 97, 98, 99,
        100, 101, 102, 103, 104, 105, 79, 106, 107, 108, 64, 65, 66, 109, 110, 111, 112};

    private static byte[] mask(int... bits) {
        byte[] m = new byte[15];
        for (int b : bits) {
            m[b >>> 3] |= (byte) (1 << (b & 7));
        }
        return m;
    }

    private static final byte[] KNOCKBACK = h("05" + "00004040" + "07000000");

    private static byte[] itemExtFull() {
        PacketWriter w = new PacketWriter().u16(0x7ff).u32(11).u8(1).u16(2).u8(3).u8(4);
        w.u32(2).zeros(9).bytes(h("010203040506070809"));                 // 0x20: list of 9 B
        w.u8(7).u8(2).u8(1).u32(5).u8(2).u32(6);                          // 0x40: [u8][i8 n][n x (i8, u32)]
        w.u32(0x80);                                                      // 0x80
        w.u8(0x3f).u8(1).u8(9).u8(0).u8(1).u8(8).u8(0).u8(0).u8(1).u8(7); // 0x100: six slots, a != 0 -> one more byte
        w.u8(0x0f).u8(0).u8(1).u8(5).u8(0).u8(1).u32(2).u8(3).u32(4);     // 0x200: three slots + s & 8 -> 10 B
        w.u8(0x0f).u8(0).u8(0).u8(2).u8(6).u8(0);                         // 0x400: four slots
        return w.toBytes();
    }

    private static byte[] itemFull() {
        return new PacketWriter().u8(0xff).u32(203010001).vint(9000).bytes(itemExtFull()).u64(0x1122334455L).u16(1).u16(2).u32(0x7fff0000L)
                .u32(0x40).vint(-1).toBytes();
    }

    private static byte[] pet() {
        return StatArchive.petRecord(new StatArchive.PetFields(1, 25000001, 144, 30, 1, 100, 50, 10, "toto", 1, 2, 0xffff,
                List.of(new long[] {1, 7}, new long[] {2, 9})));
    }

    private static Map<Integer, Consumer<PacketWriter>> fields() {
        Map<Integer, Consumer<PacketWriter>> f = new LinkedHashMap<>();
        f.put(81, w -> w.u32(0x70102007L));
        f.put(82, w -> w.u8(3).u8(1).u32(2));
        f.put(83, w -> w.u8(5));
        f.put(0, w -> w.u8(48));
        f.put(1, w -> w.vint(8192));
        f.put(2, w -> w.vint(-33));
        f.put(3, w -> w.u16(800));
        for (int b = 74; b <= 78; b++) {
            int v = b;
            f.put(b, w -> w.u16(v));
        }
        f.put(84, w -> w.u32(2).u8(0x7f).u32(1).u8(2).u32(3).u8(4).f32(5).f32(6).u8(7).u32(8).u32(9).u32(10).u8(0));
        f.put(85, w -> w.u32(2).u32(2160003).u8(3).u32(2160002).u8(1));
        f.put(86, w -> w.u32(0));
        f.put(87, w -> w.u32(765));
        f.put(88, w -> w.u32(0).u32(12));
        f.put(89, w -> w.u32(2).u32(1).u32(1013001).zeros(9).u8(1).u32(777).zeros(6)
                .u32(2).u32(1013002).u8(1).u8(0x41).u32(5).u8(2).u32(6).zeros(13).vint(-9000).zeros(5));
        f.put(90, w -> w.u32(1).u32(2160003).u32(937));
        f.put(91, w -> w.u32(91));
        f.put(92, w -> w.u32(92));
        f.put(93, w -> {
            w.u16(0x1fff);
            for (int b = 1; b <= 0x1000; b <<= 1) {
                if (b == 8) {
                    w.wstr("");
                } else if (b == 0x10) {
                    w.wstr("칭호 title");
                } else {
                    w.u32(b);
                }
            }
        });
        f.put(94, w -> w.u32(4000000));
        f.put(95, w -> w.u8(3));
        f.put(97, w -> w.u8(1));
        f.put(98, w -> w.u32(10).u8(1).vint(-200).u8(2).vint(1 << 21).u8(3).u16(406).u8(0).u8(7).u16(16).bytes(itemFull())
                .u8(4).u16(406).vint(-1).u8(5).u16(200).vint(31).u8(6).u16(200).u16(16).vint(32).u32(1).u32(2).u8(8).u8(1).u8(2).u8(3).u8(9).u8(1)
                .bytes(InventoryEntry.set(406, 203010001, 5)));
        f.put(99, w -> w.u32(6).bytes(StatArchive.cardPut(1, 3, 300101, true, 9000)).u8(4).u16(4).u16(0x10f).u32(1).u8(1).u16(2).vint(3).u32(4).u32(5)
                .bytes(StatArchive.cardRemove(3)).u8(3).u16(1).u16(2).bytes(StatArchive.cardSetting(1, 1)).u8(6).u8(25));
        f.put(100, w -> w.u16(3).u16(-20 & 0xffff));
        f.put(101, w -> w.u32(420));
        f.put(102, w -> w.u32(0xfff).u8(1).vint(-31).vint(8191).vint(-8192).vint(Integer.MIN_VALUE)
                .u8(2).u8(0x7f).u8(1).u16(2).u32(3).u16(4).u32(5).u16(6).u32(7).u8(0)
                .u32(0x70101003L).u8(0).u32(2061022).u8(1).u8(0xff).u32(0x80).u32(0x100).bytes(KNOCKBACK).u16(1).u16(2).u32(3).u32(4)
                .u8(2).u32(1).u32(2).u8(2).vint(-1).vint(100000).u8(1));
        f.put(103, w -> w.vint(440));
        f.put(104, w -> w.vint(0).vint(-32).vint(8192).vint(1 << 21).vint(220));
        f.put(105, w -> w.u32(105));
        f.put(79, w -> w.u32(79).u8(1));
        f.put(106, w -> w.f32(1.5f));
        f.put(107, w -> w.u8(107));
        f.put(108, w -> w.u32(108).u8(1).u8(2).u8(3).u8(4).u8(5).wstr("abc"));
        f.put(64, w -> w.u32(64));
        f.put(65, w -> w.u32(3).u32(1).u32(2).u32(3));
        f.put(66, w -> w.u8(66));
        f.put(109, w -> w.u32(4).u16(2).bytes(pet()).u8(0));
        f.put(110, w -> w.u32(2).bytes(StatArchive.hatcheryRecord(7, 203010001, 30, 1, 0x12345678)).u8(0x1f).u32(1).u64(2).u32(3).u32(4).u32(5).u32(6));
        f.put(111, w -> w.u32(5).bytes(StatArchive.petPut(1, 0, pet())).u8(4).u16(1).u8(0).bytes(StatArchive.petRemove(2)).bytes(StatArchive.petSummoned(-1))
                .u8(3).u16(0).u16(1));
        f.put(112, w -> w.u32(112));
        return f;
    }

    /** an archive with the given bits set, fields written in K code order. */
    private static byte[] archive(int... bits) {
        Map<Integer, Consumer<PacketWriter>> f = fields();
        PacketWriter w = new PacketWriter().bytes(mask(bits)).u8(0);
        for (int b : ORDER) {
            if (Arrays.stream(bits).anyMatch(x -> x == b)) {
                f.get(b).accept(w);
            }
        }
        return w.toBytes();
    }

    @Test
    void orderCoversTheFortyFourBits() {
        assertEquals(44, ORDER.length);
        assertEquals(44, fields().size());
        assertEquals(Arrays.stream(ORDER).boxed().sorted().toList(), fields().keySet().stream().sorted().toList());
    }

    @Test
    void everyBitAloneParsesToItsLength() {
        for (int b : ORDER) {
            byte[] a = archive(b);
            byte[] padded = new PacketWriter().zeros(3).bytes(a).bytes(h("eeee")).toBytes();
            Parsed p = StatArchiveParser.parse(padded, 3);
            assertEquals(3 + a.length, p.end(), "bit " + b);
        }
    }

    @Test
    void allBitsTogether() {
        byte[] a = archive(ORDER);
        Parsed p = StatArchiveParser.parse(a, 0);
        assertEquals(a.length, p.end());
        assertEquals(0x70102007L, p.entityId());
        assertEquals(8192, p.hp());
        assertEquals(16 + 4 + 6 + 1 + 1, p.hpAt(), "after bits 81, 82, 83, 0");
        assertEquals(p.hpAt() + 3, p.hpEnd());
        assertEquals(420L, p.hitMs());
        assertEquals(0xfff, p.hit().flags());
        assertEquals(-31, p.hit().v2());
        assertEquals(8191, p.hit().v4());
        assertArrayEquals(KNOCKBACK, Arrays.copyOfRange(a, p.hit().knockbackAt(), p.hit().knockbackAt() + 9));
        for (int b : ORDER) {
            assertTrue(p.has(b), "bit " + b);
        }
        // the reader does not depend on what follows
        byte[] more = new PacketWriter().bytes(a).bytes(a).toBytes();
        assertEquals(a.length, StatArchiveParser.parse(more, a.length).length());
    }

    @Test
    void vintBoundaries() {
        int[] values = {0, 31, 32, 8191, 8192, (1 << 21) - 1, 1 << 21, Integer.MAX_VALUE, -1, -32, -33, -8192, -8193, -(1 << 21), -(1 << 21) - 1,
            Integer.MIN_VALUE};
        int[] sizes = {1, 1, 2, 2, 3, 3, 5, 5, 1, 1, 2, 2, 3, 3, 5, 5};
        for (int i = 0; i < values.length; i++) {
            byte[] b = StatArchive.hpMp(899, values[i], values[i], null);
            Parsed p = StatArchiveParser.parse(b, 4);
            assertEquals(b.length, p.end(), "value " + values[i]);
            assertEquals(values[i], p.hp());
            assertEquals(sizes[i], p.hpEnd() - p.hpAt(), "value " + values[i]);
        }
    }

    // ---- rejections ------------------------------------------------------------------------------------------------------

    private static void truncatedEverywhere(byte[] a, int off) {
        for (int k = off; k < a.length; k++) {
            byte[] cut = Arrays.copyOf(a, k);
            FormatException e = assertThrows(FormatException.class, () -> StatArchiveParser.parse(cut, off), "cut at " + k);
            assertTrue(e.offset() >= off && e.offset() <= k, "offset " + e.offset() + " cut at " + k);
        }
    }

    @Test
    void truncationAtEveryByte() {
        truncatedEverywhere(archive(ORDER), 0);
        for (int b : ORDER) {
            truncatedEverywhere(archive(b), 0);
        }
        for (String req : List.of(T1_DD2, T3_DD2, T3_DD3, T3_DD4, T1_DD867, T1_DD0)) {
            byte[] b = h(req);
            for (int k = 0; k < b.length; k++) {
                byte[] cut = Arrays.copyOf(b, k);
                assertThrows(FormatException.class, () -> StatArchiveParser.parseList(cut, 38, 1), "cut at " + k);
            }
        }
        byte[] buff = h(T1_BUFF);
        for (int k = 0; k < buff.length; k++) {
            byte[] cut = Arrays.copyOf(buff, k);
            assertThrows(FormatException.class, () -> StatArchiveParser.parseList(cut, 20, 1), "cut at " + k);
        }
    }

    @Test
    void bitsKDoesNotReadAreRejected() {
        int[][] unknown = {{1, 0x01}, {0, 0x10}, {7, 0x80}, {8, 0x08}, {9, 0x01}, {9, 0x02}, {10, 0x01}, {12, 0x01}, {14, 0x02}, {14, 0x80}};
        for (int[] u : unknown) {
            byte[] a = new PacketWriter().zeros(5).bytes(new byte[15]).u8(0).zeros(64).toBytes();
            a[5 + u[0]] = (byte) u[1];
            FormatException e = assertThrows(FormatException.class, () -> StatArchiveParser.parse(a, 5), "byte " + u[0] + " " + u[1]);
            assertEquals(5 + u[0], e.offset());
        }
        byte[] hit = new PacketWriter().bytes(mask(81, 102)).u8(0).u32(1).u32(0x1067).zeros(40).toBytes();
        assertEquals(20, assertThrows(FormatException.class, () -> StatArchiveParser.parse(hit, 0)).offset());
        byte[] inv0 = new PacketWriter().bytes(mask(98)).u8(0).u32(1).u8(0).toBytes();
        assertEquals(20, assertThrows(FormatException.class, () -> StatArchiveParser.parse(inv0, 0)).offset());
        byte[] inv10 = new PacketWriter().bytes(mask(98)).u8(0).u32(1).u8(10).toBytes();
        assertThrows(FormatException.class, () -> StatArchiveParser.parse(inv10, 0));
        byte[] card7 = new PacketWriter().bytes(mask(99)).u8(0).u32(1).u8(7).toBytes();
        assertThrows(FormatException.class, () -> StatArchiveParser.parse(card7, 0));
        byte[] petOp6 = new PacketWriter().bytes(mask(111)).u8(0).u32(1).u8(6).toBytes();
        assertThrows(FormatException.class, () -> StatArchiveParser.parse(petOp6, 0));
    }

    @Test
    void negativeCountsAreRejected() {
        byte[] list = new PacketWriter().bytes(mask(85)).u8(0).i32(-1).zeros(20).toBytes();
        assertEquals(16, assertThrows(FormatException.class, () -> StatArchiveParser.parse(list, 0)).offset());
        byte[] str = new PacketWriter().bytes(mask(108)).u8(0).zeros(9).i32(-1).zeros(20).toBytes();
        assertEquals(25, assertThrows(FormatException.class, () -> StatArchiveParser.parse(str, 0)).offset());
        byte[] huge = new PacketWriter().bytes(mask(108)).u8(0).zeros(9).i32(0x40000001).zeros(20).toBytes();
        assertThrows(FormatException.class, () -> StatArchiveParser.parse(huge, 0));
        byte[] req = h(T1_DD2);
        req[38] = (byte) 0xff;
        req[39] = (byte) 0xff;
        req[40] = (byte) 0xff;
        req[41] = (byte) 0xff;
        assertEquals(38, assertThrows(FormatException.class, () -> StatArchiveParser.parseList(req, 38, 1)).offset());
    }

    @Test
    void countAndTrailerMustMatch() {
        byte[] three = h(T1_DD2);
        three[38] = 3;                                          // 3 announced, 2 present: the 3rd starts at the trailer
        assertThrows(FormatException.class, () -> StatArchiveParser.parseList(three, 38, 1));
        byte[] one = h(T1_DD2);
        one[38] = 1;                                            // 1 announced: 50 bytes left over
        assertEquals(90, assertThrows(FormatException.class, () -> StatArchiveParser.parseList(one, 38, 1)).offset());
        byte[] b = h(T1_DD2);
        assertThrows(FormatException.class, () -> StatArchiveParser.parseList(Arrays.copyOf(b, b.length - 1), 38, 1));
        assertThrows(FormatException.class, () -> StatArchiveParser.parseList(Arrays.copyOf(b, b.length + 1), 38, 1));
        assertEquals(2, StatArchiveParser.parseList(Arrays.copyOf(b, b.length + 1), 38, 2).size());
        byte[] big = h(T1_DD2);
        big[41] = 0x01;                                         // 2^24 + 2 announced
        assertEquals(38, assertThrows(FormatException.class, () -> StatArchiveParser.parseList(big, 38, 1)).offset());
        assertThrows(FormatException.class, () -> StatArchiveParser.parseList(h("9a130e72"), 38, 1));
    }

    // ---- the server's own archives ---------------------------------------------------------------------------------------

    @Test
    void everyBuilderParsesToItsExactLength() {
        List<byte[]> ents = List.of(InventoryEntry.money(-200), InventoryEntry.set(406, 203010001, 5), InventoryEntry.set(200, 201526001, 1),
                InventoryEntry.remove(406, 1), InventoryEntry.bank(50), InventoryEntry.move(200, 16, -1, 201526001, 0),
                InventoryEntry.update(16, h("05f10a030c04001e00")));
        Map<String, byte[]> at4 = new LinkedHashMap<>();
        at4.put("hitTaken", StatArchive.hitTaken(899, 500, 420, -31, 0x22, 0x70101003L, 2061022, null, 31, 1, -1));
        at4.put("hitTakenKnockback", StatArchive.hitTaken(2303, 540, 92, -27, 0x22, 0x70105010L, 2061085, null, 27, 1, -1, 3.0));
        at4.put("hitDodge", StatArchive.hitTaken(899, 500, 420, 0, 0x21, 0x70101003L, 2061022, 4, null, 1, -1));
        at4.put("areaHit", StatArchive.areaHit(0x70101003L, 12, 17, 899, 2160003, 1));
        at4.put("hitT3", StatArchive.hitT3(0x400001d5L, 9586, 1, false, 0x2000000aL, 0x1f79de, 1));
        at4.put("dotTickBy", StatArchive.dotTickBy(0x70101003L, 40, 7, 899));
        at4.put("dotTick", StatArchive.dotTick(899, 470, 30));
        at4.put("healRecord", StatArchive.healRecord(899, 126, true, 40, 899, 4, 2111103L | 1L << 32));
        at4.put("castRecord", StatArchive.castRecord(1509, 6, 2119009L | 1L << 32));
        at4.put("cooldown", StatArchive.cooldown(899, 2160003, 937));
        at4.put("buffs", StatArchive.buffs(899, List.of(new StatArchive.BuffElement(0x3001, 1118006, false, 0),
                new StatArchive.BuffElement(0x3002, 1118006, 3, 555))));
        at4.put("ride", StatArchive.ride(899, 24000710, 1011103, true));
        at4.put("inventory", StatArchive.inventory(899, ents));
        at4.put("hpMp", StatArchive.hpMp(899, 527, 200, 300));
        at4.put("hpMpInventory", StatArchive.hpMpInventory(899, ents.subList(3, 4), 600, 7));
        at4.put("durability", StatArchive.durabilityEvent(899, 3, -20));
        at4.put("changeLevel", StatArchive.changeLevel(765, 4000000, 160, 80, null, null));
        at4.put("changeLevelUp", StatArchive.changeLevel(12, 4000000, 214, 107, 4, 1));
        at4.put("changeLevelField", StatArchive.changeLevelField(12, 0x02, new byte[] {3}));
        at4.put("changeLevelInventory", StatArchive.changeLevelInventory(ents));
        at4.put("cardBook", StatArchive.cardBookBlock(PacketWriter.message("PdStatArchive"), ents.subList(0, 1),
                List.of(StatArchive.cardPut(1, 0, 300101, true, 40), StatArchive.cardRemove(1), StatArchive.cardSetting(0, 25)), 899L).toBytes());
        at4.put("petBlock", StatArchive.petBlock(PacketWriter.message("PdStatArchive"), ents.subList(0, 1), 4, List.of(pet()),
                List.of(StatArchive.hatcheryRecord(7, 0, 0, 0, null)), List.of(StatArchive.petSummoned(0)), 899L).toBytes());
        for (Map.Entry<String, byte[]> e : at4.entrySet()) {
            assertEquals(e.getValue().length, StatArchiveParser.parse(e.getValue(), 4).end(), e.getKey());
        }
        byte[] block = StatArchive.inventoryBlock(ents);
        assertEquals(block.length, StatArchiveParser.length(block, 0));
        byte[] quest = StatArchive.questReport(0x70102001L, 18, 50, 4000000, 440, 220, ents.subList(0, 1), 3, 2);
        assertEquals(quest.length, StatArchiveParser.parse(quest, 20).end());
    }

    @Test
    void pythonGoldenArchivesParseToTheirLength() throws IOException {
        JsonNode golden;
        try (InputStream in = StatArchiveParserTest.class.getResourceAsStream("/golden/python-builders.json")) {
            golden = new ObjectMapper().readTree(in).path("builders");
        }
        Map<String, Integer> at = new LinkedHashMap<>();
        for (String k : List.of("hitTaken", "hitDodge", "areaHit", "dotTick", "healRecord", "castRecord", "buffOn", "buffOff", "buffs", "ride",
                "inventory", "hpMp", "hpOnly", "mpOnly", "fp", "hpMpInv", "durability", "changeLevel", "changeLevelUp")) {
            at.put(k, 4);
        }
        at.put("inventoryBlock", 0);
        at.put("questReport", 20);
        at.put("questReportLevel", 20);
        for (Map.Entry<String, Integer> e : at.entrySet()) {
            byte[] b = h(golden.path(e.getKey()).asText());
            assertTrue(b.length > 0, e.getKey());
            assertEquals(b.length, StatArchiveParser.parse(b, e.getValue()).end(), e.getKey());
        }
    }

    // ---- ddHit -----------------------------------------------------------------------------------------------------------

    /** WORK.md 4.114: the knockback tail goes before the 0x800 block, where K 0x578750 reads 0x200 (0x57893d < 0x5789e7). */
    @Test
    void knockbackGoesBeforeThe800Block() {
        byte[] req = h(T1_DD867);
        Parsed p = StatArchiveParser.parseList(req, 38, 1).get(0);
        byte[] arc = p.slice(req);
        byte[] out = StatArchive.ddHit(arc, 51, 2, 2.0, 1);
        Parsed q = StatArchiveParser.parse(out, 4);
        assertEquals(out.length, q.end());
        assertEquals(0xa67, q.hit().flags());
        assertEquals(51, q.hp());
        assertEquals(0x70101006L, q.entityId());
        assertEquals(-21, q.hit().v2());
        assertEquals("02" + "00000040" + "01000000", hex(Arrays.copyOfRange(out, q.hit().knockbackAt(), q.hit().knockbackAt() + 9)));
        assertEquals("000001", hex(Arrays.copyOfRange(out, q.hit().knockbackAt() + 9, out.length)), "the 0x800 block stays last");
        // without a knockback: only HP
        byte[] plain = StatArchive.ddHit(arc, 51);
        Parsed r = StatArchiveParser.parse(plain, 4);
        assertEquals(plain.length, r.end());
        assertEquals(0x867, r.hit().flags());
        assertEquals(arc.length + 4 + 2, plain.length, "hash + the 2-byte vint 51");
        // a knockback tail already there is replaced, not doubled
        byte[] again = StatArchive.ddHit(Arrays.copyOfRange(out, 4, out.length), 40, 3, 1.0, 2);
        Parsed s = StatArchiveParser.parse(again, 4);
        assertEquals(again.length, s.end());
        assertEquals(out.length, again.length);
        assertEquals(40, s.hp());
        assertEquals("03" + "0000803f" + "02000000", hex(Arrays.copyOfRange(again, s.hit().knockbackAt(), s.hit().knockbackAt() + 9)));
    }

    @Test
    void ddHitOnCapturedTargets() {
        for (String reqHex : List.of(T1_DD2, T3_DD3, T3_DD4)) {
            byte[] req = h(reqHex);
            for (Parsed p : StatArchiveParser.parseList(req, 38, 1)) {
                byte[] arc = p.slice(req);
                for (byte[] out : List.of(StatArchive.ddHit(arc, 1234), StatArchive.ddHit(arc, 0, 4, 3.0, 1))) {
                    Parsed q = StatArchiveParser.parse(out, 4);
                    assertEquals(out.length, q.end());
                    assertEquals(p.entityId(), q.entityId());
                    assertEquals(p.hit().v2(), q.hit().v2());
                    assertNotNull(q.hp());
                }
            }
        }
        byte[] noHit = new PacketWriter().bytes(mask(81)).u8(0).u32(7).toBytes();
        byte[] out = StatArchive.ddHit(noHit, 9, 1, 3.0, 1);
        assertEquals("5a72f0280200000000000000000002000000000007000000" + "09", hex(out), "no hit element: HP only");
    }

    // ---- every captured archive (reference project) ------------------------------------------------------------------

    /**
     * WORK.md 4.114 with the Java parser: every S2C PdStatArchive (at 4) and PdChangeLevel (at 4) is consumed exactly, every
     * C2S Dd / ForceMove / Buff request splits into its archives with exactly one byte left (sa.py: 12,880 + 1,564).
     */
    @Test
    void everyCapturedArchiveParsesExactly() throws IOException {
        Path net = ReferenceData.require("analysis/net");
        Map<String, Integer> countAt = Map.of("PuCharUseSkill_Dd", 38, "PuCharUseSkill_ForceMove", 21, "PuCharUseSkill_Buff", 20);
        ObjectMapper om = new ObjectMapper();
        int s2c = 0;
        int changeLevel = 0;
        int c2s = 0;
        int targets = 0;
        List<String> bad = new ArrayList<>();
        List<Path> files;
        try (Stream<Path> s = Files.list(net)) {
            files = s.map(p -> p.resolve("events.jsonl")).filter(Files::isRegularFile).sorted().toList();
        }
        for (Path f : files) {
            try (BufferedReader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                String line;
                while ((line = r.readLine()) != null) {
                    boolean stat = line.contains("\"PdStatArchive\"") || line.contains("\"PdChangeLevel\"");
                    if (!(stat && line.contains("\"S2C\"")) && !(line.contains("PuCharUseSkill_") && line.contains("\"C2S\""))) {
                        continue;
                    }
                    JsonNode e = om.readTree(line);
                    String cls = e.path("cls").asText();
                    if (!e.has("hex") || !"pkt".equals(e.path("ev").asText())) {
                        continue;
                    }
                    byte[] b = h(e.path("hex").asText());
                    String where = f.getParent().getFileName() + " t=" + e.path("t").asText() + " " + cls;
                    try {
                        if ("S2C".equals(e.path("dir").asText()) && ("PdStatArchive".equals(cls) || "PdChangeLevel".equals(cls))) {
                            int end = StatArchiveParser.parse(b, 4).end();
                            if (end != b.length) {
                                bad.add(where + ": " + (b.length - end) + " bytes left");
                            }
                            if ("PdStatArchive".equals(cls)) {
                                s2c++;
                            } else {
                                changeLevel++;
                            }
                        } else if ("C2S".equals(e.path("dir").asText()) && countAt.containsKey(cls)) {
                            targets += StatArchiveParser.parseList(b, countAt.get(cls), 1).size();
                            c2s++;
                        }
                    } catch (FormatException x) {
                        bad.add(where + ": " + x.getMessage());
                    }
                }
            }
        }
        if (!bad.isEmpty()) {
            fail(bad.size() + " archives not parsed exactly, first: " + bad.subList(0, Math.min(10, bad.size())));
        }
        assertEquals(12880, s2c, "S2C PdStatArchive");
        assertEquals(1564, c2s, "C2S Dd / ForceMove / Buff");
        assertEquals(1574, changeLevel, "S2C PdChangeLevel");
        assertEquals(1065 + 82 + 2 * 71 + 3 * 30 + 4 * 4, targets, "WORK.md 4.114: n = 1 x 1,065 (+ Buff 82), 2 x 71, 3 x 30, 4 x 4");
    }
}
