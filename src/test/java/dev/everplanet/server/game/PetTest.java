package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.item.ItemData;
import dev.everplanet.server.item.PetData;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.StatArchive;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 버디몬 (WORK.md 4.99): hatchery record form, egg data, egg -> hatchery -> pet -> summon / unsummon / delete. */
class PetTest {

    private static final long TOTO_EGG = 206110001L;

    @TempDir
    Path saves;
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void forms() {
        // mask 2 (id) | 4 (egg) | 8 (date) | 0x10 (state), the nutrition always (K writer 0x4e3c30 order)
        assertEquals("1e" + "0100000000000000" + "31fd480c" + "44332211" + "64000000" + "01000000",
                HexFormat.of().formatHex(StatArchive.hatcheryRecord(1, TOTO_EGG, 100, 1, 0x11223344)));
        assertEquals("02" + "0100000000000000" + "00000000", HexFormat.of().formatHex(StatArchive.hatcheryRecord(1, 0, 0, 0, null)), "an empty hatchery keeps its id");
    }

    @Test
    void eggData() {
        ReferenceData.require("extracted/official/GameDb/@kr/PetTable.bml.xml");
        DataRoot root = new DataRoot(ReferenceData.root());
        PetData d = new PetData(root, new ItemData(root));
        assertTrue(d.isEgg(TOTO_EGG));
        assertEquals(120, d.eggMinutes(TOTO_EGG));
        List<long[]> pets = d.eggPets(TOTO_EGG);
        assertEquals(7, pets.size());
        assertEquals(1, pets.get(0)[0]);
        assertEquals(524288, pets.get(0)[1]);
        assertEquals(20, d.eggFoodNutrition(206130001L));
        assertEquals("토토군", d.pet(1).name());
        assertEquals("produce", d.pet(1).type());
        assertTrue(d.pet(1).produce().size() >= 7, "토토군 produce lines in table order");
        assertEquals(1, d.pet(1).produce().get(0).grade());
        assertEquals(203056001L, d.rules().reviveItem());
        assertEquals(8, d.rules().playRewards().get(0).intimacy());
        assertEquals(PetData.ABILITY_BUFF, PetData.abilityType("buffSupport"));
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    private JsonNode call(BufferedReader in, OutputStream out, String request) throws IOException {
        out.write((request + "\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
        return json.readTree(in.readLine());
    }

    private static int slotOf(List<byte[]> got, long item) {
        String it = HexFormat.of().formatHex(new PacketWriter(4).u32(item).toBytes());
        for (byte[] f : got) {
            Matcher m = Pattern.compile("03([0-9a-f]{4})[0-9a-f]{2}" + it).matcher(HexFormat.of().formatHex(f));
            if (m.find()) {
                return new PacketReader(HexFormat.of().parseHex(m.group(1)), 0).u16();
            }
        }
        throw new AssertionError("no entry for " + item);
    }

    private static byte[] answer(List<byte[]> got, String cls) {
        return got.stream().filter(f -> ClassHash.ofBody(f) == ClassHash.of(cls)).findFirst().orElseThrow(() -> new AssertionError("no " + cls));
    }

    private static long code(byte[] a) {
        return new PacketReader(a, 4).u32();
    }

    @Test
    void eggToSummon() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            game.barrier();
            // the 부화기 item: [09][item][u64 serial] -> the hatchery list names it by that serial
            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": 206120001}}");
            String got0 = String.join(" ", game.barrier().stream().map(HexFormat.of()::formatHex).toList());
            Matcher sm = Pattern.compile("09" + "4124490c" + "([0-9a-f]{16})").matcher(got0);
            assertTrue(sm.find(), "hatchery item with a serial: " + got0);
            long id = new PacketReader(HexFormat.of().parseHex(sm.group(1)), 0).u64();
            assertTrue(got0.contains("02" + sm.group(1) + "00000000"), "an empty hatchery with the item serial as its id");
            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": " + TOTO_EGG + "}}");
            int eggSlot = slotOf(game.barrier(), TOTO_EGG);
            assertTrue(eggSlot >= 1000 && eggSlot < 1200, "an egg (ItemClass 121) goes to the etc tab (K 0x494ba0): " + eggSlot);

            byte[] a = answer(game.exchange(PacketWriter.message("PqPetEggToHatchery").u32(0).u64(id).u32(eggSlot).u32(0).toBytes()), "PrPetEggToHatchery");
            assertEquals(0, code(a));
            String hex = HexFormat.of().formatHex(a);
            assertTrue(hex.contains("1e" + sm.group(1) + "31fd480c"), "hatchery 1 holds the egg: " + hex);
            assertEquals(1, code(answer(game.exchange(PacketWriter.message("PqPetEggToHatchery").u32(0).u64(id).u32(eggSlot).u32(0).toBytes()),
                    "PrPetEggToHatchery")), "the egg is gone and the hatchery busy");
            assertEquals(1, code(answer(game.exchange(PacketWriter.message("PqHatcheryGetPet").u64(id).wstr("냥").toBytes()), "PrHatcheryGetPet")),
                    "not hatched yet");

            call(in, out, "{\"op\": \"pet_hatch_now\", \"args\": {}}");
            game.barrier();
            a = answer(game.exchange(PacketWriter.message("PqHatcheryGetPet").u64(id).wstr("냥").toBytes()), "PrHatcheryGetPet");
            assertEquals(0, code(a));
            hex = HexFormat.of().formatHex(a);
            // bag: [u32 4 slots][i16 1][record: mask 1, slot 0, PetTable 1..7]
            Matcher m = Pattern.compile("04000000" + "0100" + "01" + "00000000" + "0([1-7])000000").matcher(hex);
            assertTrue(m.find(), "pet bag with the new pet in slot 0: " + hex);
            assertTrue(hex.contains(HexFormat.of().formatHex("냥".getBytes(StandardCharsets.UTF_16LE))), "the given name");
            assertTrue(hex.contains("02" + sm.group(1) + "00000000"), "the hatchery is empty again");

            List<byte[]> got = game.exchange(PacketWriter.message("PqPetSummon").u32(0).toBytes());
            assertEquals(0, code(answer(got, "PrPetSummon")));
            byte[] appear = answer(got, "PcPetAppear");
            assertNotNull(appear);
            String name = HexFormat.of().formatHex("냥".getBytes(StandardCharsets.UTF_16LE));
            assertTrue(HexFormat.of().formatHex(answer(got, "PrPetSummon")).contains(name + "01000000" + "02000000"), "grade 1, state 2 = summoned");
            got = game.exchange(PacketWriter.message("PqPetUnsummon").u32(0).toBytes());
            assertEquals(0, code(answer(got, "PrPetUnsummon")));
            answer(got, "PcZoRemove");
            assertTrue(HexFormat.of().formatHex(answer(got, "PrPetUnsummon")).contains(name + "01000000" + "00000000"), "state 0 again");
            assertEquals(1, code(answer(game.exchange(PacketWriter.message("PqPetUnsummon").u32(0).toBytes()), "PrPetUnsummon")));
            assertEquals(0, code(answer(game.exchange(PacketWriter.message("PqPetRepresentativeSet").u32(0).toBytes()), "PrPetRepresentativeSet")));
            assertEquals(1, code(answer(game.exchange(PacketWriter.message("PqPetSummon").u32(3).toBytes()), "PrPetSummon")), "empty slot");

            a = answer(game.exchange(PacketWriter.message("PqPetDelete").u32(0).toBytes()), "PrPetDelete");
            assertEquals(0, code(a));
            assertTrue(HexFormat.of().formatHex(a).endsWith("01000000" + "02" + "0000"), "pet bag op 2 (remove) slot 0");
        }
    }

    @Test
    void composeData() {
        ReferenceData.require("extracted/official/GameDb/@kr/PetTable.bml.xml");
        DataRoot root = new DataRoot(ReferenceData.root());
        PetData.Compose c = new PetData(root, new ItemData(root)).compose();
        // K test 2026-11-01: grade 3 L12 shows 900 / 13,000, grade 4 L12 1,050 / 18,000 (level key = the first >= the level)
        assertEquals(900, c.starDust(3, 12));
        assertEquals(13000, c.marble(3, 12));
        assertEquals(1050, c.starDust(4, 12));
        assertEquals(18000, c.marble(4, 12));
        assertEquals(100 + 100, c.starDust(1, 1));
        assertEquals(1400 + 4500, c.starDust(9, 99), "past the last level key: the last line");
        assertEquals(0.7 + 0.0, c.gradeUpPb(1, 1), 1e-9);
        assertEquals(0.4 + 0.15, c.gradeUpPb(3, 4), 1e-9);
        assertEquals(0, c.gradeUpPb(9, 9), 1e-9, "grade 9 has no chancePb");
        assertEquals(0.525, c.xpRatio(2), 1e-9);
    }

    @Test
    void compose() throws IOException {
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            game.barrier();
            call(in, out, "{\"op\": \"pet_add\", \"args\": {\"pet\": 1, \"level\": 12, \"grade\": 3, \"name\": \"A\"}}");
            call(in, out, "{\"op\": \"pet_add\", \"args\": {\"pet\": 1, \"level\": 5, \"grade\": 1, \"name\": \"B\"}}");
            game.barrier();
            assertEquals(1, code(answer(game.exchange(PacketWriter.message("PqPetCompose").u32(0).u32(1).toBytes()), "PrPetCompose")),
                    "no 별가루");
            call(in, out, "{\"op\": \"item\", \"args\": {\"id\": 204890001, \"count\": 1000}}");
            call(in, out, "{\"op\": \"marble\", \"args\": {\"n\": 100000}}");
            game.barrier();
            assertEquals(1, code(answer(game.exchange(PacketWriter.message("PqPetCompose").u32(0).u32(0).toBytes()), "PrPetCompose")),
                    "the same pet twice");
            List<byte[]> got = game.exchange(PacketWriter.message("PqPetCompose").u32(0).u32(1).toBytes());
            byte[] a = answer(got, "PrPetCompose");
            assertEquals(0, code(a));
            PacketReader r = new PacketReader(a, a.length - 9);
            int big = r.u8();
            long xp = r.u32();
            long up = r.u32();
            assertTrue(big == 0 || big == 1);
            assertTrue(up == 0 || up == 1);
            // (10000 + the material's xp: L5 = needXp(1..4)) x 0.5 (grade 1), x 2 on a big success
            assertTrue(xp > 5000, "xp gained " + xp);
            String hex = HexFormat.of().formatHex(a);
            assertTrue(hex.contains("01000000" + "02" + "0100"), "the material (slot 1) removed: " + hex);
            assertEquals(1, code(answer(game.exchange(PacketWriter.message("PqPetCompose").u32(0).u32(1).toBytes()), "PrPetCompose")),
                    "the material is gone");
        }
    }
}
