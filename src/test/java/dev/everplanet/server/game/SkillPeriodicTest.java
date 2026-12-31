package dev.everplanet.server.game;

import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** periodic buffs end to end (WORK.md 4.71 / 4.72): an attack's linked bleed ticks on the hit monster. */
class SkillPeriodicTest {

    @TempDir
    Path saves;

    /** T1-20261004 PuCharUseSkill_Dd (98 B) with one archive; the skill, target and delta are patched. */
    private static final String DD = "9a130e7274ce2000010000005f580d27ffffffff030af7000d010000000000000000000000000100000000000000000000000000020060000000"
            + "264010704a010000670000000168010002220d00dc0023021c004a01ff0800000374ce200001ff00";

    private static byte[] dd(long skill, int level, long target) {
        byte[] b = HexFormat.of().parseHex(DD);
        byte[] sk = new PacketWriter(8).u32(skill).u32(level).toBytes();
        System.arraycopy(sk, 0, b, 4, 8);
        byte[] t = new PacketWriter(4).u32(target).toBytes();
        System.arraycopy(t, 0, b, 42 + 16, 4);
        // the captured delta is the 2-byte vint 68 01 (-41): replace it by the 1-byte vint 20 (-1, one HP off: the monster
        // lives through the bleed), so the request is one byte shorter. Leaving a 00 behind would shift every later field.
        byte[] out = new byte[b.length - 1];
        System.arraycopy(b, 0, out, 0, 42 + 29);
        out[42 + 29] = 0x20;
        System.arraycopy(b, 42 + 31, out, 42 + 30, b.length - (42 + 31));
        return out;
    }

    private static boolean hasSkill(byte[] f, long skill) {
        byte[] p = new PacketWriter(4).u32(skill).toBytes();
        outer:
        for (int i = 0; i + 4 <= f.length; i++) {
            for (int j = 0; j < 4; j++) {
                if (f[i + j] != p[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }

    @Test
    void attackBleedTicks() throws IOException, InterruptedException {
        ReferenceData.require("analysis/dttb-json/BuffTable.json");
        try (GameServer server = TestServers.start(saves); TestClient c = new TestClient(server.port())) {
            c.read();
            c.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            List<Long> monsters = new ArrayList<>();
            for (byte[] f : c.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes())) {
                if (ClassHash.ofBody(f) == ClassHash.of("PcMonsterAppear")) {
                    monsters.add(new PacketReader(f, 4).u32());
                }
            }
            assertTrue(!monsters.isEmpty(), "monsters on the entry map");
            long target = monsters.get(0);
            List<byte[]> hit = c.exchange(dd(2150005, 1, target));          // 달려들기 L1 -> 출혈 1071301 (always)
            assertTrue(hit.stream().anyMatch(f -> hasSkill(f, 1071301)), "bleed element ON on the monster");
            Thread.sleep(2600);                                              // 1071301: 2000 ms, a tick every 500 ms
            long ticks = c.barrier().stream().filter(f -> ClassHash.ofBody(f) == ClassHash.of("PdStatArchive") && hasSkill(f, 2070013)).count();
            assertEquals(4, ticks, "linked skill 2070013 hit 4 times");
        }
    }

    @Test
    void attackHpDeltaDot() throws IOException, InterruptedException {
        ReferenceData.require("analysis/dttb-json/BuffTable.json");
        try (GameServer server = TestServers.start(saves); TestClient c = new TestClient(server.port())) {
            c.read();
            c.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            long target = 0;
            for (byte[] f : c.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes())) {
                if (target == 0 && ClassHash.ofBody(f) == ClassHash.of("PcMonsterAppear")) {
                    target = new PacketReader(f, 4).u32();
                }
            }
            c.exchange(dd(2020107, 1, target));                              // 대지의 속박 L1 -> 1071173 HpDelta -75 / 1 s
            Thread.sleep(1200);
            byte[] flags = new PacketWriter(5).u32(0x127).u8(9).toBytes();    // T1 DoT record: [0x127][9]
            assertTrue(c.barrier().stream().anyMatch(f -> ClassHash.ofBody(f) == ClassHash.of("PdStatArchive") && contains(f, flags)),
                    "a 0x127 DoT tick on the monster");
        }
    }

    private static boolean contains(byte[] f, byte[] p) {
        outer:
        for (int i = 0; i + p.length <= f.length; i++) {
            for (int j = 0; j < p.length; j++) {
                if (f[i + j] != p[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}
