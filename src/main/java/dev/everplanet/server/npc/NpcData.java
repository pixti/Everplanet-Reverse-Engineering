package dev.everplanet.server.npc;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.fixture.ZoneSnapshots;
import dev.everplanet.server.protocol.ClassHash;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.world.Spawns;
import dev.everplanet.server.world.World;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * NPC tables and dialog answers (Python reference profile_t1 NPC part + npc_dialog.table).
 *
 * <ul>
 *   <li>dialog states: Korean NpcTable b11, string bag b12</li>
 *   <li>services: NpcTable b8 = [n, packed u32 pairs as u64] (4010018: [2, 0x21_00000003] -> [3, 33])</li>
 *   <li>captured answers (fixtures/T1-npc*.json): the T1 PdNpcInteractResponse with the Thai b11 strings replaced by
 *       the Korean ones at the same b11 position (the K client has no Thai glyphs) and use count -1 (T1-1's 0 showed
 *       "(사용 가능 횟수 만료)")</li>
 * </ul>
 */
public final class NpcData {

    private static final Logger LOG = Logger.getLogger(NpcData.class.getName());
    private static final byte[] NPC_TAIL = HexFormat.of().parseHex("0000000000000000000001737461727400000000");

    /** an NPC's dialog: states, string bag, name. */
    public record Dialog(List<NpcDialog.State> states, Map<String, String> stringBag, String name) {

        public NpcDialog.State state(String stateName) {
            return states.stream().filter(s -> stateName.equals(s.name())).findFirst().orElse(null);
        }
    }

    private record Strings(Map<String, String> translation, String start, List<Long> services) {
    }

    /** a dialog answer: bytes, where it came from, NpcTable id. */
    public record Response(byte[] body, String source, long npcId) {
    }

    private record Captured(byte[] body, String source, long npcId) {
    }

    private final Lazy<Map<Long, Dialog>> dialogs;
    private final Lazy<Map<Long, Strings>> strings;
    private final Lazy<Map<Long, Captured>> captured;
    private final Lazy<Map<Long, Long>> snapshotNpcs;
    private final Map<Long, Long> extraInstances = new ConcurrentHashMap<>();
    private final World world;

    public NpcData(DataRoot root, World world, ZoneSnapshots snapshots) {
        this.world = world;
        this.dialogs = Lazy.of(() -> loadDialogs(root.kTable("NpcTable")));
        this.strings = Lazy.of(() -> loadStrings(root.t1Table("NpcTable"), root.kTable("NpcTable")));
        this.captured = Lazy.of(() -> loadCaptured(root));
        this.snapshotNpcs = Lazy.of(() -> {
            Map<Long, Long> m = new HashMap<>();
            snapshots.zones().values().forEach(z -> z.entities().forEach(e -> {
                if ("npc".equals(e.kind()) && e.tableId() != null) {
                    m.put(e.inst(), e.tableId());
                }
            }));
            return m;
        });
    }

    private static Map<Long, Dialog> loadDialogs(DttbTable t) {
        Map<Long, Dialog> out = new HashMap<>();
        int failed = 0;
        for (JsonNode r : t.rows()) {
            List<NpcDialog.State> st;
            try {
                st = NpcDialog.parse(r.get("b11"));
            } catch (NpcDialog.ParseError e) {
                failed++;
                st = null;
            }
            Map<String, String> sb = new HashMap<>();
            JsonNode b12 = r.get("b12");
            for (int i = 1; i + 1 < Json.size(b12); i += 2) {
                sb.put(b12.get(i).asText(), b12.get(i + 1).asText());
            }
            out.put(Json.asLong(r.get("id")), new Dialog(st, sb, r.has("b0") ? r.get("b0").asText() : null));
        }
        if (failed > 0) {
            LOG.info("NpcTable b11: " + failed + " rows not parsed (their NPCs answer with the start text only)");
        }
        return out;
    }

    private static List<String> textValues(JsonNode v) {
        List<String> out = new ArrayList<>();
        Json.list(v).forEach(x -> {
            if (x.isTextual()) {
                out.add(x.asText());
            }
        });
        return out;
    }

    private static Map<Long, Strings> loadStrings(DttbTable t1, DttbTable k) {
        Map<Long, Strings> out = new HashMap<>();
        Set<Long> ids = new HashSet<>();
        t1.rows().forEach(r -> ids.add(Json.asLong(r.get("id"))));
        k.rows().forEach(r -> ids.add(Json.asLong(r.get("id"))));
        for (long id : ids) {
            JsonNode tr = t1.row(id);
            JsonNode kr = k.row(id);
            List<String> a = textValues(tr == null ? null : tr.get("b11"));
            List<String> b = textValues(kr == null ? null : kr.get("b11"));
            Map<String, String> tl = new LinkedHashMap<>();     // b11 order, like the reference dict
            if (a.size() == b.size()) {
                for (int i = 0; i < a.size(); i++) {
                    if (!a.get(i).equals(b.get(i))) {
                        tl.put(a.get(i), b.get(i));
                    }
                }
            }
            String start = "";
            int si = b.indexOf("start");
            if (si >= 0 && si + 1 < b.size()) {
                start = b.get(si + 1);
            }
            if (start.startsWith("function ") || start.equals("start")) {
                start = "";
            }
            JsonNode src = tr != null ? tr : kr;
            out.put(id, new Strings(tl, start, services(src == null ? null : src.get("b8"))));
        }
        return out;
    }

    /**
     * NpcTable b8 = [n, packed u32 pairs as u64] -> n service ids; an odd count comes as one hex string of n LE u32
     * (K 4081072 마호: [5, '020000001a0000001d0000002000000019000000'] = 2, 26, 29, 32, 25).
     */
    static List<Long> services(JsonNode b8) {
        List<Long> out = new ArrayList<>();
        if (Json.size(b8) == 0 || !Json.isInt(b8.get(0))) {
            return out;
        }
        for (int i = 1; i < b8.size(); i++) {
            if (Json.isInt(b8.get(i))) {
                long v = Json.asLong(b8.get(i));
                out.add(v & 0xffffffffL);
                out.add(v >>> 32);
            } else if (b8.get(i).isTextual() && b8.get(i).asText().matches("([0-9a-fA-F]{8})+")) {
                byte[] raw = java.util.HexFormat.of().parseHex(b8.get(i).asText());
                for (int p = 0; p + 4 <= raw.length; p += 4) {
                    out.add(new dev.everplanet.server.protocol.PacketReader(raw, p).u32());
                }
            }
        }
        return out.subList(0, (int) Math.min(out.size(), Json.asLong(b8.get(0))));
    }

    private static Map<Long, Captured> loadCaptured(DataRoot root) {
        Map<Long, Captured> out = new HashMap<>();
        for (String f : List.of("T1-npc.json", "T1-npc-extra.json")) {
            Path p = root.resolve(DataRoot.FIXTURES + f);
            if (!Files.isRegularFile(p)) {
                continue;
            }
            for (JsonNode r : Json.read(p).path("npcs")) {
                long inst = r.path("inst").asLong();
                out.putIfAbsent(inst, new Captured(HexFormat.of().parseHex(r.path("response_hex").asText()), r.path("source").asText(),
                        r.path("npc_id").asLong()));
            }
        }
        return out;
    }

    public Dialog dialog(long npcId) {
        return dialogs.get().get(npcId);
    }

    /** NpcTable id of an NPC instance: captured snapshots, else the world state, else instances registered at runtime. */
    public Long tableId(long inst) {
        Long id = snapshotNpcs.get().get(inst);
        if (id == null) {
            id = extraInstances.get(inst);
        }
        if (id == null) {
            Spawns.Npc n = world.npc(inst);
            id = n == null ? null : n.npcId();
        }
        return id;
    }

    /** NPCs placed by the server outside the map files (my planet). */
    public void registerInstance(long inst, long npcId) {
        extraInstances.put(inst, npcId);
    }

    public List<Long> services(long inst) {
        Long id = tableId(inst);
        Strings s = id == null ? null : strings.get().get(id);
        return s == null ? List.of() : s.services();
    }

    /**
     * the dialog answer of an NPC instance: the captured answer with Korean b11 strings and use count -1, else one built
     * from the Korean NpcTable 'start' text without choices.
     */
    public Response response(long inst) {
        Captured c = captured.get().get(inst);
        if (c != null) {
            byte[] b = c.body().clone();
            byte[] m1 = new PacketWriter(4).i32(-1).toBytes();
            System.arraycopy(m1, 0, b, 12, 4);
            Strings s = strings.get().get(c.npcId());
            if (s != null) {
                for (Map.Entry<String, String> e : s.translation().entrySet()) {
                    b = replace(b, wstr(e.getKey()), wstr(e.getValue()));
                }
            }
            return new Response(b, c.source() + " + K b11 text, use count -1", c.npcId());
        }
        Long id = tableId(inst);
        if (id == null) {
            return null;
        }
        Strings s = strings.get().get(id);
        String txt = s == null ? "" : s.start();
        byte[] body = new PacketWriter(64).u32(ClassHash.of("PdNpcInteractResponse")).u32(1).u32(inst).i32(-1).u32(0).u8(1).u8(1).u32(0)
                .wstr(txt).bytes(NPC_TAIL).toBytes();
        return new Response(body, "gen(K NpcTable b11 start, no choices)", id);
    }

    private static byte[] wstr(String s) {
        return new PacketWriter().wstr(s).toBytes();
    }

    /** Python bytes.replace: every non-overlapping occurrence, left to right. */
    static byte[] replace(byte[] data, byte[] from, byte[] to) {
        if (from.length == 0) {
            return data;
        }
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(data.length);
        int i = 0;
        while (i <= data.length - from.length) {
            if (Arrays.equals(data, i, i + from.length, from, 0, from.length)) {
                out.writeBytes(to);
                i += from.length;
            } else {
                out.write(data[i++]);
            }
        }
        out.write(data, i, data.length - i);
        return out.toByteArray();
    }
}
