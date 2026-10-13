package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.everplanet.server.ReferenceData;
import dev.everplanet.server.TestClient;
import dev.everplanet.server.TestServers;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.network.GameServer;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Every distinct game request the clients sent in the T1 captures and the T3 captures (K based client, analysis/net/T1-*,
 * T3-*), replayed on a session of a
 * real saved character (Python reference saves, L48) with monster AI on. Answers are not compared - the requests come
 * from other zones and characters - but no handler or timer may fail and the connection must stay healthy.
 */
class CapturedRequestsSoakTest {

    /** connection / character switching requests: they would end the game session under test. */
    private static final Set<String> SKIP = Set.of("PqChaOut", "PqChaSelect", "PqChaDelete", "PqChaCreate", "PqChaRestore",
            "PuChaEnterServer", "PqLogin", "PqWorldList", "PqWorldSelect", "PqWorldMoveIn", "PqAuthLogin", "PqUserPin2Check",
            "PqUserPin2Register", "PqSyncTick", "PqSyncDateTime");
    private static final int PER_CLASS = 40;

    @TempDir
    Path saves;

    @Test
    void capturedRequestsNeverFailAHandler() throws IOException {
        Path net = ReferenceData.require("analysis/net");
        Map<String, List<byte[]>> requests = collect(net);
        assertTrue(requests.size() > 50, "captured request classes: " + requests.size());

        List<LogRecord> problems = new ArrayList<>();
        Handler h = new Handler() {
            @Override
            public void publish(LogRecord r) {
                if (r.getLevel().intValue() >= Level.WARNING.intValue()) {
                    synchronized (problems) {
                        problems.add(r);
                    }
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        Logger root = Logger.getLogger("dev.everplanet");
        root.addHandler(h);
        ServerConfig.Builder b = TestServers.config(saves);
        b.game.importSaves = ReferenceData.require("tools/local_server/saves");
        b.game.save = true;                // reads the copied saves (writes go to the temp folder)
        b.game.bagSize = 48;
        b.game.monsterMove = true;
        int sent = 0;
        try (GameServer server = GameServer.start(b.build()); TestClient c = new TestClient(server.port())) {
            c.read();
            c.exchange(PacketWriter.message("PuChaEnterServer").u8(1).toBytes());
            c.exchange(PacketWriter.message("PuChaMoveZoneAck").u32(0).toBytes());
            for (Map.Entry<String, List<byte[]>> e : requests.entrySet()) {
                for (byte[] req : e.getValue()) {
                    c.exchange(req);
                    sent++;
                }
            }
            assertEquals(0, c.exchange(new byte[] {1, 2}).size(), "connection still answers");
        } finally {
            root.removeHandler(h);
        }
        List<String> msgs = new ArrayList<>();
        for (LogRecord r : problems) {
            msgs.add(r.getMessage() + (r.getThrown() == null ? "" : " " + r.getThrown()));
        }
        assertEquals(List.of(), msgs, sent + " requests replayed");
    }

    private static Map<String, List<byte[]>> collect(Path net) throws IOException {
        ObjectMapper om = new ObjectMapper();
        Map<String, List<byte[]>> out = new HashMap<>();
        Set<String> seen = new HashSet<>();
        List<Path> files;
        try (Stream<Path> s = Files.list(net)) {
            files = s.filter(p -> p.getFileName().toString().matches("T[13]-.*")).map(p -> p.resolve("events.jsonl"))
                    .filter(Files::isRegularFile).sorted().toList();
        }
        for (Path f : files) {
            try (BufferedReader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                String line;
                while ((line = r.readLine()) != null) {
                    if (!line.contains("\"C2S\"")) {
                        continue;
                    }
                    JsonNode e = om.readTree(line);
                    String cls = e.path("cls").asText();
                    if (!"pkt".equals(e.path("ev").asText()) || SKIP.contains(cls) || !e.has("hex")) {
                        continue;
                    }
                    List<byte[]> l = out.computeIfAbsent(cls, k -> new ArrayList<>());
                    if (l.size() < PER_CLASS && seen.add(e.path("hex").asText())) {
                        byte[] body = HexFormat.of().parseHex(e.path("hex").asText());
                        if (body.length >= 4 && ClassHash.ofBody(body) == ClassHash.of(cls)) {
                            l.add(body);
                        }
                    }
                }
            }
        }
        return out;
    }
}
