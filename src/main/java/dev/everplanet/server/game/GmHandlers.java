package dev.everplanet.server.game;

import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.world.MapState;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * GM requests and in-game test commands (WORK.md 4.104). The K client sends the GM messages only for a GM account; the
 * same commands are also accepted as chat text starting with '!' (channel 0, never echoed), so they work for the local player.
 * <pre>
 * PuGmCommand [wstr text]               (K 0x795a2c ... 5 builders) -> the command line below
 * PuGmWarpZone [u32 map][u32]           (K 0x6e0d2c: sets a 'waiting for the move' flag at +0xc8) -> PdChaMoveZone to the
 *                                       map's '#start', else PdGmWarpZoneError [u32 1] (msg-schema) so the flag is cleared
 * PuGmWarpPos [f32 x][f32 y]            (K 0x6e0c4d) -> PdChaMoveZone inside the current map at (x, y, the saved z)
 * </pre>
 * Commands (Korean or English): 이동/warp &lt;map|town&gt;, 아이템/item &lt;id&gt; [n], 경험치/exp &lt;n|n%&gt;, 마블/money &lt;n&gt;,
 * 회복/heal, 위치/pos, 저장/save, 직업/job &lt;id&gt;, 몬스터/mob &lt;id&gt; [level] [n], 제자리/unstuck, 도움/help. Results are shown
 * as PdUiMessage type 12 lines (the GameAdmin output).
 */
public final class GmHandlers {

    private static final Map<String, String> ALIASES = new LinkedHashMap<>();

    static {
        String[][] a = {{"이동", "warp"}, {"warp", "warp"}, {"아이템", "item"}, {"item", "item"}, {"경험치", "exp"}, {"exp", "exp"},
                {"마블", "marble"}, {"money", "marble"}, {"marble", "marble"}, {"회복", "heal"}, {"heal", "heal"}, {"위치", "position"},
                {"pos", "position"}, {"저장", "save"}, {"save", "save"}, {"직업", "job"}, {"job", "job"}, {"몬스터", "spawn_monster"},
                {"mob", "spawn_monster"}, {"제자리", "unstuck"}, {"unstuck", "unstuck"}};
        for (String[] e : a) {
            ALIASES.put(e[0], e[1]);
        }
    }

    public void register(MessageDispatcher d) {
        d.register("PuGmCommand", (c, b) -> {
            String text;
            try {
                text = PacketReader.afterHash(b).wstr();
            } catch (RuntimeException e) {
                c.game().log("PuGmCommand unparsable: " + e.getMessage());
                return;
            }
            run(c.game(), text.startsWith("/") || text.startsWith("!") ? text.substring(1) : text);
        }).register("PuGmWarpZone", (c, b) -> gmWarpZone(c.game(), b))
                .register("PuGmWarpPos", (c, b) -> gmWarpPos(c.game(), b));
    }

    /** true when chat text is a test command ('!' + a known name); '!콘솔' stays with {@link ConsoleLauncher}. */
    static boolean isCommand(String text) {
        if (!text.startsWith("!") || text.length() < 2) {
            return false;
        }
        String head = text.substring(1).trim().split("\\s+", 2)[0].toLowerCase();
        return ALIASES.containsKey(head) || head.equals("도움") || head.equals("help");
    }

    /** runs one command line (without the prefix) through GameAdmin and shows its output lines. */
    static void run(GameSession s, String line) {
        String[] p = line.trim().split("\\s+");
        String head = p.length == 0 ? "" : p[0].toLowerCase();
        if (head.equals("도움") || head.equals("help") || !ALIASES.containsKey(head)) {
            show(s, List.of("명령: !이동 <맵|마을>, !아이템 <id> [개수], !경험치 <n|n%>, !마블 <n>, !회복, !위치, !저장, !직업 <id>, !몬스터 <id> [레벨] [수], !제자리"));
            return;
        }
        String op = ALIASES.get(head);
        Map<String, Object> a = new HashMap<>();
        try {
            switch (op) {
                case "warp" -> a.put("map", arg(p, 1, ""));
                case "item" -> {
                    a.put("id", Integer.parseInt(arg(p, 1, "0")));
                    a.put("count", Integer.parseInt(arg(p, 2, "1")));
                }
                case "exp" -> {
                    String v = arg(p, 1, "");
                    if (v.endsWith("%")) {
                        a.put("percent", Double.parseDouble(v.substring(0, v.length() - 1)));
                    } else if (!v.isEmpty()) {
                        a.put("amount", Long.parseLong(v));
                    }
                }
                case "marble" -> a.put("n", Long.parseLong(arg(p, 1, "0")));
                case "job" -> a.put("job", Integer.parseInt(arg(p, 1, "0")));
                case "spawn_monster" -> {
                    a.put("id", Integer.parseInt(arg(p, 1, "0")));
                    if (p.length > 2) {
                        a.put("level", Long.parseLong(p[2]));
                    }
                    a.put("count", Integer.parseInt(arg(p, 3, "1")));
                }
                case "unstuck" -> a.put("where", arg(p, 1, "entry"));
                default -> {
                }
            }
            GameAdmin admin = new GameAdmin(s);
            admin.run(op, a);
            show(s, admin.lines().isEmpty() ? List.of("완료: " + line) : admin.lines());
            s.log("test command '" + line + "' -> " + op + " " + a);
        } catch (RuntimeException e) {
            show(s, List.of("명령 실패: " + line + " (" + e.getMessage() + ")"));
            s.log("test command '" + line + "' failed: " + e);
        }
    }

    private static String arg(String[] p, int i, String def) {
        return p.length > i ? p[i] : def;
    }

    private static void show(GameSession s, List<String> lines) {
        for (String l : lines) {
            s.send("PdUiMessage", GameMessages.uiMessage(12, l, ""), "gen(test command output)");
        }
    }

    void gmWarpZone(GameSession s, byte[] body) {
        long map = body.length >= 8 ? new PacketReader(body, 4).u32() : -1;
        MapState ms = s.services().world().map(map);
        MapState.Placement p = ms == null ? null : ms.startPos();
        boolean ok = p != null && p.pos() != null && new GameAdmin(s).warp(map, p.pos(), Long.toString(map));
        if (!ok) {
            s.send("PdGmWarpZoneError", PacketWriter.message("PdGmWarpZoneError").u32(1).toBytes(), "gen(GM warp to map " + map + " refused)");
        }
    }

    void gmWarpPos(GameSession s, byte[] body) {
        if (body.length < 12 || s.curMap() == null) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        double x = r.f32();
        double y = r.f32();
        double[] saved = s.player().savedPos();
        new GameAdmin(s).warp(s.curMap(), new double[] {x, y, saved == null || saved.length < 3 ? 0 : saved[2]}, s.curMap().toString());
    }
}
