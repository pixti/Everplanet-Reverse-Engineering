package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.combat.MonsterRecords;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.luaj.vm2.lib.jse.JsePlatform;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** MonsterTable b31 records, HP events and the boss Lua AI (WORK.md 4.75 / 4.76). */
class MonsterScriptsTest {

    @TempDir
    Path saves;
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void everyRecordReadsAndEveryScriptCompiles() {
        ReferenceData.require("analysis/dttb-json/MonsterTable.json");
        var rows = new DataRoot(ReferenceData.root()).kTable("MonsterTable").rows();
        int withLua = 0;
        int events = 0;
        Set<String> scripts = new HashSet<>();
        for (JsonNode r : rows) {
            JsonNode b31 = r.get("b31");
            if (b31 == null) {
                continue;
            }
            List<MonsterRecords.Record> recs = MonsterRecords.parse(b31);
            assertEquals(b31.get(0).asLong(), recs.size(), "all records of " + r.path("id"));
            assertTrue(recs.get(0).difficulty() == null, "the first record is the default one");
            for (MonsterRecords.Record x : recs) {
                if (x.lua() != null) {
                    withLua++;
                    scripts.add(x.lua());
                }
            }
            events += recs.get(0).events().size();
        }
        assertEquals(46, withLua, "records (all difficulties) with a boss script");
        assertEquals(38, scripts.size(), "distinct scripts");
        assertTrue(events > 600, "HP events of the default records: " + events);
        for (String s : scripts) {
            var g = JsePlatform.standardGlobals();
            g.load(s).call();
            assertTrue(g.get("makeDecision").isfunction());
        }
        MonsterRecords.Record crow = MonsterRecords.pick(MonsterRecords.parse(rowOf(rows, 3000110).get("b31")), 0);
        assertEquals(7, crow.skills().size());
        assertEquals(2064351, crow.skills().get(6).skill());
        assertEquals(List.of(0, -1), crow.events().stream().map(MonsterRecords.HpEvent::hpPercent).toList());
        List<MonsterRecords.Record> big = MonsterRecords.parse(rowOf(rows, 3050026).get("b31"));
        assertEquals(java.util.Arrays.asList(null, 3, 4), big.stream().map(MonsterRecords.Record::difficulty).toList());
        assertEquals(3, MonsterRecords.pick(big, 3).difficulty());
    }

    private static JsonNode rowOf(java.util.Collection<JsonNode> rows, long id) {
        return rows.stream().filter(r -> r.path("id").asLong() == id).findFirst().orElseThrow();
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

    /** frames of a class: {inst, second u32} (PcMonsterAppear: monster id; PdZoSay: -). */
    private static List<long[]> of(List<byte[]> frames, String cls) {
        List<long[]> out = new ArrayList<>();
        for (byte[] f : frames) {
            if (ClassHash.ofBody(f) == ClassHash.of(cls)) {
                PacketReader r = new PacketReader(f, 4);
                out.add(new long[] {r.u32(), f.length >= 12 ? r.u32() : 0});
            }
        }
        return out;
    }

    private interface Scenario {
        void run(TestClient game, BufferedReader in, OutputStream out) throws IOException, InterruptedException;
    }

    private void withConsole(Scenario sc) throws IOException, InterruptedException {
        ReferenceData.require("analysis/dttb-json/MonsterTable.json");
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.adminPort = freePort();
        try (GameServer server = GameServer.start(b.build()); TestClient game = new TestClient(server.port());
             Socket admin = new Socket(InetAddress.getLoopbackAddress(), server.admin().port());
             BufferedReader in = new BufferedReader(new InputStreamReader(admin.getInputStream(), StandardCharsets.UTF_8));
             OutputStream out = admin.getOutputStream()) {
            game.read();
            game.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            sc.run(game, in, out);
        }
    }

    @Test
    void trumpKingScriptSummonsSoldiers() throws IOException, InterruptedException {
        withConsole((game, in, out) -> {
            JsonNode made = call(in, out, "{\"op\": \"spawn_monster\", \"args\": {\"id\": 3030204, \"level\": 30}}");
            assertTrue(made.path("ok").asBoolean(), made.toString());
            long king = made.path("data").get(0).asLong();
            game.barrier();
            assertTrue(call(in, out, "{\"op\": \"aggro_nearest\"}").path("ok").asBoolean());
            Thread.sleep(5000);       // alert 1.0 s, first attack +0.5 s, 병사 소환 precast ~1 s, then the summon
            List<byte[]> got = game.barrier();
            List<long[]> casts = new ArrayList<>();
            for (byte[] f : got) {
                if (ClassHash.ofBody(f) == ClassHash.of("PdSkillCast") || ClassHash.ofBody(f) == ClassHash.of("PdUnitActivity_SkillPrecast")) {
                    casts.add(new long[] {ClassHash.ofBody(f)});
                }
            }
            assertTrue(!casts.isEmpty(), "the king casts");
            long soldiers = of(got, "PcMonsterAppear").stream().filter(x -> x[1] == 3030221).count();
            assertTrue(soldiers >= 1, "makeDecision picked 병사 소환 (2062623) and its PiMonsterSpawn made 트럼프 병사 3030221 (king 0x"
                    + Long.toHexString(king) + ")");
        });
    }

    /** every boss with a default-record script fights for a few seconds: no script stops with a runtime error. */
    @Test
    void everyBossScriptRuns() throws IOException, InterruptedException {
        ReferenceData.require("analysis/dttb-json/MonsterTable.json");
        List<Long> bosses = new ArrayList<>();
        for (JsonNode r : new DataRoot(ReferenceData.root()).kTable("MonsterTable").rows()) {
            List<MonsterRecords.Record> recs = MonsterRecords.parse(r.get("b31"));
            if (!recs.isEmpty() && recs.get(0).lua() != null) {
                bosses.add(r.path("id").asLong());
            }
        }
        assertEquals(28, bosses.size());
        withConsole((game, in, out) -> {
            // four at a time at level 1 (28 level 30 bosses kill the level 1 test character at once: death = reset),
            // a fresh zone for every batch
            for (int b = 0; b < bosses.size(); b += 4) {
                assertTrue(call(in, out, "{\"op\": \"warp\", \"args\": {\"map\": \"257\"}}").path("data").asBoolean());
                game.barrier();
                game.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
                List<Long> batch = bosses.subList(b, Math.min(bosses.size(), b + 4));
                for (long id : batch) {
                    JsonNode made = call(in, out, "{\"op\": \"spawn_monster\", \"args\": {\"id\": " + id + ", \"level\": 1}}");
                    assertEquals(1, made.path("data").size(), "spawned " + id);
                }
                for (int i = 0; i < batch.size(); i++) {
                    call(in, out, "{\"op\": \"aggro_nearest\"}");
                }
                for (int i = 0; i < 3; i++) {
                    Thread.sleep(1000);
                    call(in, out, "{\"op\": \"heal\"}");
                    game.barrier();
                }
            }
            JsonNode st = call(in, out, "{\"op\": \"status\"}").path("data");
            assertEquals(0, st.path("lua_ai_failed").size(), "scripts that failed: " + st.path("lua_ai_failed"));
            List<Long> decided = new ArrayList<>();
            st.path("lua_ai_monsters").forEach(n -> decided.add(n.asLong()));
            List<Long> silent = bosses.stream().filter(id -> !decided.contains(id)).toList();
            assertTrue(silent.isEmpty(), "bosses whose makeDecision never ran: " + silent + " " + st.path("lua_ai_decisions"));
        });
    }

    /** T1 PuCharUseSkill_Dd (98 B, SkillPeriodicTest) on one target with a 2-byte vint HP delta of -damage (< 8192). */
    private static byte[] dd(long target, int damage) {
        byte[] b = java.util.HexFormat.of().parseHex("9a130e7274ce2000010000005f580d27ffffffff030af7000d010000000000000000000000000100000000000000000000000000020060000000"
                + "264010704a010000670000000168010002220d00dc0023021c004a01ff0800000374ce200001ff00");
        System.arraycopy(new PacketWriter(4).u32(target).toBytes(), 0, b, 42 + 16, 4);
        int w = damage - 1;
        b[42 + 29] = (byte) (0x40 | 0x20 | (w & 31));
        b[42 + 30] = (byte) (w >>> 5);
        return b;
    }

    /** the HP of a PcMonsterAppear: [inst][monster][rank][15 B mask][0][1][2][level][vint hp]. */
    private static int appearHp(List<byte[]> frames, long inst) {
        for (byte[] f : frames) {
            PacketReader r = new PacketReader(f, 4);
            if (ClassHash.ofBody(f) == ClassHash.of("PcMonsterAppear") && r.u32() == inst) {
                return new PacketReader(f, 32).vint();
            }
        }
        throw new AssertionError("no appear of " + inst);
    }

    @Test
    void hpThresholdAndDeathEventsSay() throws IOException, InterruptedException {
        withConsole((game, in, out) -> {
            JsonNode made = call(in, out, "{\"op\": \"spawn_monster\", \"args\": {\"id\": 3001001, \"level\": 6}}");
            long inst = made.path("data").get(0).asLong();
            int hp = appearHp(game.barrier(), inst);
            List<byte[]> first = game.exchange(dd(inst, (int) Math.ceil(hp * 0.3)));
            assertEquals(0, of(first, "PdZoSay").stream().filter(x -> x[0] == inst).count(), "70 % left: not yet");
            List<byte[]> second = game.exchange(dd(inst, (int) Math.ceil(hp * 0.3)));
            assertEquals(1, of(second, "PdZoSay").stream().filter(x -> x[0] == inst).count(), "40 % left: the 50 % event '으아 죽을꺼같아.'");
            assertEquals(0, of(game.exchange(dd(inst, 1)), "PdZoSay").size(), "the 50 % event runs once");

            JsonNode guard = call(in, out, "{\"op\": \"spawn_monster\", \"args\": {\"id\": 3040152, \"level\": 1}}");
            long g = guard.path("data").get(0).asLong();
            int ghp = appearHp(game.barrier(), g);
            List<byte[]> kill = game.exchange(dd(g, ghp));
            assertTrue(of(kill, "PdZoSay").stream().anyMatch(x -> x[0] == g), "the death event's line (hpPercent 0)");
            assertTrue(of(kill, "PdIntelChangeState").stream().anyMatch(x -> x[0] == g), "and the death itself");
        });
    }

    @Test
    void combatStartEventSays() throws IOException, InterruptedException {
        withConsole((game, in, out) -> {
            JsonNode made = call(in, out, "{\"op\": \"spawn_monster\", \"args\": {\"id\": 3020100, \"level\": 10}}");
            long inst = made.path("data").get(0).asLong();
            game.barrier();
            call(in, out, "{\"op\": \"aggro_nearest\"}");
            List<byte[]> got = game.barrier();
            long says = of(got, "PdZoSay").stream().filter(x -> x[0] == inst).count();
            assertEquals(1, says, "the hpPercent 100 event PiSay '뿌릉! 뿌릉!' when the fight starts");
        });
    }
}
