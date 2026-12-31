package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.InventoryEntry;
import dev.everplanet.server.item.ItemExpiry;
import dev.everplanet.server.planet.PlanetData;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.world.Navigation;
import dev.everplanet.server.world.WorldMessages;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * My planet - own planet only (Python reference ep_server.Conn planet part + planet.py;
 * analysis/world/features/myplanet.md). Other players' planets do not exist on localhost.
 */
public final class Planets {

    private final GameSession s;
    /** the furniture number picked up with PuPlanetFurniLift (being placed again), or null. */
    private Integer lifted;

    Planets(GameSession s) {
        this.s = s;
    }

    private PlayerCharacter pc() {
        return s.player();
    }

    private PlanetData data() {
        return s.services().planets();
    }

    /** the planet; a default one when the creation dialog was skipped (localhost). */
    private Map<String, Object> own() {
        Map<String, Object> p = pc().planet();
        if (p == null) {
            p = new LinkedHashMap<>();
            String name = pc().name() + "플래닛";
            p.put("name", name.length() > 12 ? name.substring(0, 12) : name);
            p.put("auto", true);
            pc().setPlanet(p);
            s.log("planet: none created yet -> default '" + p.get("name") + "' (localhost: the creation dialog was skipped)");
        }
        return p;
    }

    /**
     * PuPlanetEnter [owner][0] -> PdChaMoveZone 157 B (T1 form). Refused: PdPlanetEnter [u32 code][u32 owner] (T3 form: 274 / 280,
     * success [0][owner] before the move) - the K handler 0x7a7f60 clears the client's 'moving' flag and shows the code's
     * message when the code is not 0 (CONFIRMED); without it the client keeps waiting.
     */
    public void enter(long owner) {
        long pid = s.playerId();
        int code = owner != pid && owner != pc().charId() ? ResultCodes.PLANET_CHAR_NOT_FOUND
                : pc().isDead() ? ResultCodes.PLANET_CANNOT_MOVE_WHEN_DEAD : ResultCodes.SUCCESS;
        if (code != ResultCodes.SUCCESS) {
            s.send("PdPlanetEnter", PacketWriter.message("PdPlanetEnter").u32(code).u32(owner).toBytes(),
                    "gen(planet entry refused " + code + (code == ResultCodes.PLANET_CHAR_NOT_FOUND ? ": other players do not exist on localhost" : ": dead") + ")");
            return;
        }
        Map<String, Object> pl = own();
        if (!s.inPlanet()) {          // T1: back to the place left first, even after other planets
            Long cm = s.curMap() != null ? s.curMap() : (pc().savedMap() == null ? null : pc().savedMap().longValue());
            Map<String, Object> origin = new LinkedHashMap<>();
            origin.put("map", cm);
            double[] sp = pc().savedPos();
            origin.put("pos", sp == null ? null : Arrays.stream(sp).boxed().toList());
            pc().setPlanetOrigin(origin);
        }
        int flag = pl.get("flag") instanceof Number n ? n.intValue() : 0;
        byte[] mz = PlanetData.enterMoveZone(pid, pc().name(), String.valueOf(pl.get("name")), pid, s.ctx().clock().zoneTick(0), flag, level(), grade(),
                pl.get("bgm") instanceof Number b ? b.longValue() : null, areaPos(1), areaPos(2), addedAreas());
        s.setPlanetPending(true);
        s.sendMoveZone(mz, true, "gen(my planet '" + pl.get("name") + "', owner " + pid + ", T1 157 B form)");
        s.mark("PLANET_ENTER");
    }

    /** the planet zone ack: 7 NPCs + the spring (T1 6604.37). */
    void ack() {
        long pid = s.playerId();
        s.setPlanetPending(false);
        s.setInPlanet(true);
        s.nextZone();
        s.setCurMap(null);
        s.zoneMonsters().clear();
        s.setPlayerTrack(null);
        for (long[] n : PlanetData.NPCS) {
            long inst = PlanetData.inst((int) n[0]);
            s.services().npcs().registerInstance(inst, n[1]);
            int[] at = PlanetData.npcPos(n, areaPos(PlanetData.npcArea((int) n[0])));
            s.send("PdNpcAppear", WorldMessages.npcAppear(inst, n[1], at[0], at[1], null), "gen(planet npc " + n[1] + ")");
        }
        byte[] app = PlanetData.springAppear(s.ctx().clock().tickMs(), areaPos(1));
        s.reactors().all().clear();
        s.reactors().put(PlanetData.SPRING_INST, PlanetData.SPRING_ID, app);
        s.send("PdReactorAppear", app, "gen(planet spring 15000007)");
        Long buff = data().levelBuff(level());
        // star blessing: T1 gave it on entry (free server); the original player remembers it from filling the spring
        if (buff != null && s.options().planetBuffOnEntry()) {
            s.send("PdStatArchive", StatArchive.buff(pid, PlanetData.ENTRY_BUFF_SERIAL, buff, true, s.ctx().clock().tickMs()),
                    "gen(planet entry buff " + buff + ")");
        }
        s.buffs().resyncAfterZone("planet ack");
        s.guardians().zoneEntered();
        Map<String, Object> fd = field();
        if (num(fd, "crop") != 0 || num(fd, "soil") != PlanetData.FIELD_SOIL) {
            sendField("again after the entry - GUESS: the field's place in the entry block is UNKNOWN");
        }
        List<Map<String, Object>> furni = furniture();
        lifted = null;
        for (int i = 0; i < furni.size(); i++) {
            Map<String, Object> f = furni.get(i);
            f.put("no", i + 1);         // numbered 1.. again on every entry (the client list starts empty)
            s.send("PdPlanetOp", PlanetData.furnitureOp(s.playerId(), i + 1, num(f, "item"), (int) num(f, "x"), (int) num(f, "y"), (int) num(f, "dir")),
                    "gen(planet furniture " + num(f, "item") + " again after the entry - GUESS: the entry block form of furniture is UNKNOWN)");
        }
        for (Map<String, Object> f : furni) {
            if (f.get("act") instanceof Number v) {
                s.send("PdPlanetFurniAction", furnitureAction((int) num(f, "no"), v.longValue(), 0), "gen(furniture " + num(f, "no") + " state " + v + " again)");
            }
        }
        s.log("planet entered: 7 NPCs + spring, buff " + buff + ", " + furni.size() + " furniture");
    }

    /** the saved chunk {x, y} of area 1 (house) / 2 (hill), else the default. */
    int[] areaPos(int area) {
        if (own().get("areas") instanceof Map<?, ?> m && m.get(String.valueOf(area)) instanceof List<?> l && l.size() == 2
                && l.get(0) instanceof Number x && l.get(1) instanceof Number y) {
            return new int[] {x.intValue(), y.intValue()};
        }
        return PlanetData.AREA_HOME[area].clone();
    }

    /**
     * PuPlanetAreaChange ('플래닛 개발하기 > 적용', K 2026-10-21: [u32 n][(u32 mask 0x20000, area record [no][type][0][x][y][L][L B]) x n],
     * the PdPlanetOp element form - 0x20000 = 'area x / y'): the chunks are saved, the same elements go back as a PdPlanetOp
     * of the owner and the area's NPCs (and the house's well) appear again at their moved places. No answer class (Pu).
     */
    @SuppressWarnings("unchecked")
    public void areaChange(byte[] body) {
        if (!s.inPlanet() || body.length < 8) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        long n = r.u32();
        Map<String, Object> areas = own().get("areas") instanceof Map<?, ?> m ? (Map<String, Object>) m : new LinkedHashMap<>();
        own().put("areas", areas);
        for (int i = 0; i < n && r.remaining() >= 10; i++) {
            long mask = r.u32();
            int start = r.position();
            int no = r.u8();
            r.u8();
            r.u8();
            int x = r.u8();
            int y = r.u8();
            int len = r.u8();
            for (int k = 0; k < len; k++) {
                r.u8();
            }
            byte[] rec = java.util.Arrays.copyOfRange(body, start, r.position());
            if ((mask & 0x10000) != 0) {
                addArea(no, rec[1] & 0xff, x, y, mask, rec);
                continue;
            }
            if ((mask & 0x20000) != 0 && no > 2) {
                for (Map<String, Object> a : addedList()) {
                    if (num(a, "no") == no) {
                        a.put("x", x);
                        a.put("y", y);
                    }
                }
                s.send("PdPlanetOp", PlanetData.planetOp(s.playerId(), mask).bytes(rec).toBytes(), String.format("gen(planet area %d -> chunk %d,%d)", no, x, y));
                continue;
            }
            if ((mask & 0x20000) == 0 || (no != 1 && no != 2)) {
                s.log(String.format("PuPlanetAreaChange element mask 0x%X area %d: not generated", mask, no));
                continue;
            }
            areas.put(String.valueOf(no), List.of(x, y));
            s.send("PdPlanetOp", PlanetData.planetOp(s.playerId(), mask).bytes(rec).toBytes(),
                    String.format("gen(planet area %d -> chunk %d,%d)", no, x, y));
            moveAreaObjects(no);
        }
        s.save("planet areas");
        // the K client redraws only fields on an area op (0x746ed0): the planet is entered again so the moved house / hill
        // terrain shows (GUESS - how the original server refreshed it is not known)
        enter(s.playerId());
    }

    /** areas added in 플래닛 개발하기 (밭 · 용암 · 호수): saved maps {no, type, x, y}. */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> addedList() {
        Object a = own().get("added_areas");
        if (!(a instanceof List<?>)) {
            a = new java.util.ArrayList<Map<String, Object>>();
            own().put("added_areas", a);
        }
        return (List<Map<String, Object>>) a;
    }

    /** the next free area number of an added area (house 1, hill 2). */
    private int nextAreaNo() {
        return 1 + (int) addedList().stream().mapToLong(e -> num(e, "no")).filter(v -> v >= 3 && v < 255).max().orElse(2);
    }

    private List<int[]> addedAreas() {
        return addedList().stream().map(a -> new int[] {(int) num(a, "no"), (int) num(a, "type"), (int) num(a, "x"), (int) num(a, "y")}).toList();
    }

    /**
     * an area added in 플래닛 개발하기 (PuPlanetAreaChange mask 0x10000 = insert, the PdPlanetOp element form): the cost is the
     * PlanetAreaAcquire Param of the type's next area (field 1st / 2nd: 5 star seeds at planet level 10 ..). The new area is
     * saved, echoed as a PdPlanetOp, the seeds go. K 2026-10-21 (user's drag): the field shows after 적용 - WORK.md 4.81.
     */
    private void addArea(int no, int type, int x, int y, long mask, byte[] rec) {
        long nth = addedList().stream().filter(a -> num(a, "type") == type).count();
        int[] cost = data().acquireCost(type, (int) nth);
        long seed = 206061001L;
        String refusal = cost == null ? "no more areas of type " + type : level() < cost[1] ? "planet level " + level() + " < " + cost[1]
                : pc().inventory().countOf(seed) < cost[0] ? "star seeds " + pc().inventory().countOf(seed) + " < " + cost[0] : null;
        if (refusal != null) {
            s.log("PuPlanetAreaChange add area " + no + " type " + type + ": refused (" + refusal + ")");
            return;
        }
        List<byte[]> ents = pc().inventory().removeItem(seed, cost[0]);
        // K sends a new area as number 255 (2026-10-21 capture: 밭 추가 -> [ff][03][0][3][3][0]); the saved area gets the next
        // free number from 3 (house 1, hill 2), the planet is entered again after the change so the client learns it
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("no", no >= 3 && no < 255 ? no : nextAreaNo());
        a.put("type", type);
        a.put("x", x);
        a.put("y", y);
        addedList().add(a);
        s.send("PdStatArchive", StatArchive.inventory(s.playerId(), ents), "gen(planet area " + PlanetData.AREA_TYPES.get(Math.min(type, 5)) + " added: star seeds -" + cost[0] + ")");
        s.send("PdPlanetOp", PlanetData.planetOp(s.playerId(), mask).bytes(rec).toBytes(), String.format("gen(planet area %d type %d added at %d,%d)", no, type, x, y));
    }

    /** the NPCs (and for the house the well) of an area again at their places for its saved chunk. */
    private void moveAreaObjects(int area) {
        for (long[] n : PlanetData.NPCS) {
            if (PlanetData.npcArea((int) n[0]) != area) {
                continue;
            }
            long inst = PlanetData.inst((int) n[0]);
            int[] at = PlanetData.npcPos(n, areaPos(area));
            s.send("PcZoRemove", GameMessages.zoRemove(inst), "gen(planet npc " + n[1] + " moves with area " + area + ")");
            s.send("PdNpcAppear", WorldMessages.npcAppear(inst, n[1], at[0], at[1], null), "gen(planet npc " + n[1] + " at " + at[0] + "," + at[1] + ")");
        }
        if (area == 1) {
            byte[] app = PlanetData.springAppear(s.ctx().clock().tickMs(), areaPos(1));
            s.send("PcZoRemove", GameMessages.zoRemove(PlanetData.SPRING_INST), "gen(planet spring moves with the house)");
            s.reactors().put(PlanetData.SPRING_INST, PlanetData.SPRING_ID, app);
            s.send("PdReactorAppear", app, "gen(planet spring 15000007 again)");
        }
    }

    /** the own planet's level (saved in the planet map; a new planet = PlanetDb initialLevel 5). */
    int level() {
        Object l = own().get("level");
        return l instanceof Number n ? n.intValue() : data().initialLevel();
    }

    /**
     * PqPlanetLevelUp (empty, '플래닛 메뉴 > 플래닛 레벨 올리기', K 2026-10-21) -> star seeds off, level + 1: PdStatArchive
     * inventory + PdPlanetOp 0x4 [u8 level] + PrPlanetLevelUp [u32 0]. The menu shows 'character level L, star seeds n'
     * for a level L planet (K: L5 5 / 1, L6 6 / 1 while the xp rows are 5: 1, 6: 1, 7: 2): the character must be at least
     * the planet's level and the seeds are the PlanetDb xp row of the CURRENT level (WORK.md 4.80). Refusal = [u32 result code]
     * (K code table: 289 character level, 291 star seeds, 304 max level - LIKELY, the K Pr handler was not traced).
     */
    public void levelUp() {
        if (!s.inPlanet()) {
            return;
        }
        int lv = level();
        PlanetData.Level row = data().level(lv);
        long seeds = row == null ? 0 : row.seedItem();
        int code = row == null || lv >= data().maxLevel() ? ResultCodes.PLANET_INVALID_COMMAND
                : pc().level() < lv ? ResultCodes.PLANET_NOT_ENOUGH_LEVEL
                : pc().inventory().countOf(seeds) < row.seeds() ? ResultCodes.PLANET_NOT_ENOUGH_STAR_SEED : ResultCodes.SUCCESS;
        if (code != ResultCodes.SUCCESS) {
            s.send("PrPlanetLevelUp", PacketWriter.message("PrPlanetLevelUp").u32(code).toBytes(),
                    "gen(planet level " + lv + " up refused " + code + ": character L" + pc().level() + ", star seeds " + pc().inventory().countOf(seeds) + ")");
            return;
        }
        List<byte[]> ents = pc().inventory().removeItem(seeds, row.seeds());
        own().put("level", lv + 1);
        s.send("PdStatArchive", StatArchive.inventory(s.playerId(), ents), "gen(planet level up: star seeds " + seeds + " -" + row.seeds() + ")");
        s.send("PdPlanetOp", PlanetData.levelOp(s.playerId(), lv + 1), "gen(planet level " + lv + " -> " + (lv + 1) + ")");
        s.send("PrPlanetLevelUp", PacketWriter.message("PrPlanetLevelUp").u32(0).toBytes(), "gen(planet level up ok)");
        Long oldBuff = data().levelBuff(lv);
        Long buff = data().levelBuff(lv + 1);
        if (buff != null && !buff.equals(oldBuff) && s.options().planetBuffOnEntry()) {
            // the old blessing shares the serial: OFF in the same message, else the client keeps both icons (T1 0x56dbd2)
            List<StatArchive.BuffElement> els = new ArrayList<>();
            if (oldBuff != null) {
                els.add(new StatArchive.BuffElement(PlanetData.ENTRY_BUFF_SERIAL, oldBuff, false, 0));
            }
            els.add(new StatArchive.BuffElement(PlanetData.ENTRY_BUFF_SERIAL, buff, true, s.ctx().clock().tickMs()));
            s.send("PdStatArchive", StatArchive.buffs(s.playerId(), els), "gen(planet star blessing " + oldBuff + " -> " + buff + ")");
        }
        s.save("planet level up");
    }

    private static long num(Map<String, Object> m, String k) {
        return m.get(k) instanceof Number n ? n.longValue() : 0;
    }

    /** placed furniture of the own planet (saved in the planet map). */
    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> furniture() {
        Map<String, Object> pl = own();
        Object f = pl.get("furniture");
        if (!(f instanceof List<?>)) {
            f = new java.util.ArrayList<Map<String, Object>>();
            pl.put("furniture", f);
        }
        return (List<Map<String, Object>>) f;
    }

    // ---- field (경작, T3 2nd capture 8967 / 9020 / 10816) ------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private Map<String, Object> field() {
        Map<String, Object> pl = own();
        Object f = pl.get("field");
        if (!(f instanceof Map<?, ?>)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("crop", 0L);
            m.put("time", 0L);
            m.put("watered", 0L);
            m.put("waters", 0);
            m.put("soil", PlanetData.FIELD_SOIL);
            m.put("planted_ms", 0L);
            pl.put("field", m);
            f = m;
        }
        return (Map<String, Object>) f;
    }

    private void sendField(String why) {
        Map<String, Object> f = field();
        s.send("PdPlanetOp", PlanetData.fieldOp(s.playerId(), num(f, "crop"), num(f, "time"), num(f, "watered"), (int) num(f, "soil")), "gen(field: " + why + ", T3 form)");
    }

    /**
     * an item's PiPlanetCommand on the own planet: seed (an empty field with soil left: crop, planted time, soil -
     * consumeResSoil), water (a planted field: watered time), stuff (soil +250, GUESS), killBug (no bugs modelled).
     * PdPlanetOp goes before the PrInvenUse (T3). Null = done, else the refusal.
     */
    public String itemCommand(String cmd, long seed) {
        if (!s.inPlanet()) {
            return "not on the own planet";
        }
        Map<String, Object> f = field();
        long now = dev.everplanet.server.character.Mailbox.wireTime(java.time.LocalDateTime.now());
        switch (cmd) {
            case "seed" -> {
                var crop = s.data().crops().bySeed(seed);
                if (crop == null) {
                    return "seed " + seed + " not in CropTable";
                }
                if (num(f, "crop") != 0) {
                    return "the field is planted";
                }
                if (num(f, "soil") < crop.soil()) {
                    return "soil " + num(f, "soil") + " < " + crop.soil();
                }
                f.put("crop", crop.id());
                f.put("time", now);
                f.put("watered", 0L);
                f.put("waters", 0);
                f.put("soil", num(f, "soil") - crop.soil());
                f.put("planted_ms", System.currentTimeMillis());
                sendField("planted " + crop.id() + " " + crop.name());
            }
            case "water" -> {
                if (num(f, "crop") == 0) {
                    return "nothing planted";
                }
                f.put("watered", now);
                f.put("waters", num(f, "waters") + 1);
                sendField("watered");
            }
            case "stuff" -> {
                f.put("soil", Math.min(PlanetData.FIELD_SOIL, num(f, "soil") + 250));
                sendField("soil +250 (GUESS)");
            }
            case "killBug" -> {
                if (num(f, "crop") == 0) {
                    return "nothing planted";
                }
            }
            default -> {
                return "planet command '" + cmd + "' UNKNOWN";
            }
        }
        s.save("planet field");
        return null;
    }

    /**
     * PqPlanetAreaCommand [u32 area][char16 'harvest'] on a grown field (planted + the crop's steps): the quality's
     * CropResultItem lines, PdPracticeProfession of 경작 (9), the field cleared (T3 order: achievement, practice, field,
     * answer); true when it was answered (also the full bag refusal). Quality GUESS: watered at least once -> Superb (T3 1 water -> Superb 3 / 4 / 3), else Fair.
     */
    private boolean harvest() {
        Map<String, Object> f = field();
        var crop = num(f, "crop") == 0 ? null : s.data().crops().byId(num(f, "crop"));
        if (crop == null || System.currentTimeMillis() - num(f, "planted_ms") < crop.growMs()) {
            s.log("harvest: " + (crop == null ? "nothing planted" : "not grown yet (" + crop.growMs() / 60000 + " min)"));
            return false;
        }
        var lines = num(f, "waters") > 0 ? crop.superb() : crop.fair();
        List<long[]> give = new java.util.ArrayList<>();
        for (var r : lines) {
            if (s.rng().nextDouble() < r.chance()) {
                give.add(new long[] {r.item(), r.min() + s.rng().nextInt(r.max() - r.min() + 1)});
            }
        }
        Long full = pc().inventory().noRoomFor(give);
        if (full != null) {                       // the crop stays; K 0x7a86f0 shows the code's message
            int code = ResultCodes.invenFull(pc().inventory().bagFor(full));
            s.send("PrPlanetAreaCommand", PacketWriter.message("PrPlanetAreaCommand").u32(code).zeros(16).toBytes(),
                    "gen(harvest " + crop.name() + " refused " + code + ": no bag room for " + full + ")");
            return true;
        }
        List<byte[]> ents = new java.util.ArrayList<>();
        for (long[] g : give) {
            ents.addAll(pc().inventory().add(g[0], (int) g[1]).entries());
        }
        AchievementHandlers.count(s, 36, 0, 1, false);
        s.reactors().practice(9);
        f.put("crop", 0L);
        f.put("time", dev.everplanet.server.character.Mailbox.wireTime(java.time.LocalDateTime.now()));
        f.put("watered", 0L);
        f.put("waters", 0);
        sendField("harvested " + crop.name());
        s.send("PrPlanetAreaCommand", StatArchive.inventoryBlock(PacketWriter.message("PrPlanetAreaCommand").u32(0), ents, null).toBytes(),
                "gen(harvest " + crop.name() + ": " + ents.size() + " entries, T3 form)");
        s.save("planet harvest");
        return true;
    }

    /** PqPlanetChangeFlag [u32 flag] -> PdPlanetOp 16 [u8 flag] + PrPlanetChangeFlag [0] (T3 6/6; T3 kept the low byte). */
    public void changeFlag(byte[] body) {
        int flag = body.length >= 8 ? body[4] & 0xff : 0;
        own().put("flag", flag);
        s.send("PdPlanetOp", PlanetData.planetOp(s.playerId(), 16).u8(flag).toBytes(), "gen(planet flag " + flag + ", T3 form)");
        s.send("PrPlanetChangeFlag", PacketWriter.message("PrPlanetChangeFlag").u32(0).toBytes(), "gen(planet flag answer)");
        s.save("planet flag");
    }

    /** PqPlanetMemberAdd [wstr name] -> PrPlanetMemberAdd [u32 283][u32 0][wstr name]: no such player (T3 2/2). */
    public void memberAdd(byte[] body) {
        String name = PacketReader.afterHash(body).wstr();
        s.send("PrPlanetMemberAdd", PacketWriter.message("PrPlanetMemberAdd").u32(283).u32(0).wstr(name).toBytes(),
                "gen(planet member '" + name + "': no other players, 283 = T3 refusal)");
    }

    /**
     * 'bgmPlay' (K 2026-10-21 / T3: [u8 2 = the hill][00 63 00]["bgmPlay\0"][u64 PlanetBgm id]; '배경음악을 변경하려면 별씨앗 1개가
     * 필요합니다'): one star seed off, the id saved, answered like a harvest [u32 0][inventory block] (GUESS - T3 refused it
     * with 305, which the K client shows as '아이템이 부족합니다').
     */
    private boolean bgmPlay(long bgm) {
        long seed = 206061001L;
        if (pc().inventory().countOf(seed) < 1) {
            return false;
        }
        List<byte[]> ents = pc().inventory().removeItem(seed, 1);
        own().put("bgm", bgm);
        s.send("PdPlanetOp", PlanetData.hillOp(s.playerId(), bgm, areaPos(2)), "gen(planet BGM " + bgm + " in the hill area payload)");
        s.send("PrPlanetAreaCommand", StatArchive.inventoryBlock(PacketWriter.message("PrPlanetAreaCommand").u32(0), ents, null).toBytes(),
                "gen(planet BGM -> " + bgm + ", star seed -1, answer form GUESS)");
        s.save("planet bgm");
        return true;
    }

    /** PqPlanetAreaCommand [u32 kind][command] -> PrPlanetAreaCommand [u32 305][15 B 0][u8 0]: refused (T3 bgmPlay 1/1). */
    public void areaCommand(byte[] body) {
        // a body without the command text (fuzz: 5 / 6 B bodies threw StringIndexOutOfBounds)
        String cmd = body.length <= 8 ? "" : new String(body, 8, Math.min(16, body.length - 8), java.nio.charset.StandardCharsets.US_ASCII)
                .replace("\u0000", "").trim();
        if ("harvest".equals(cmd) && s.inPlanet() && harvest()) {
            return;
        }
        if (cmd.startsWith("bgmPlay") && s.inPlanet() && body.length >= 20 && bgmPlay(new PacketReader(body, 16).u32())) {
            return;
        }
        s.send("PrPlanetAreaCommand", PacketWriter.message("PrPlanetAreaCommand").u32(305).zeros(16).toBytes(),
                "gen(planet area command '" + cmd + "' refused 305, T3 form - BGM / unready harvest)");
    }

    /**
     * PqPlanetFurniAdd [u32 slot][u32 item][u32 x][u32 y][u32 0][u16 dir][u16 ?] -> PdPlanetOp 0x0800 (index 1, 2, ..)
     * + PrPlanetFurniAdd [u32 0][block: kind 5 slot 1] (T3 2/2).
     */
    public void furnitureAdd(byte[] body) {
        if (body.length < 26) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        long item = r.u32();
        int x = (int) r.u32();
        int y = (int) r.u32();
        r.u32();
        int dir = r.u16();
        Long have = pc().inventory().itemAt(slot);
        if (have == null || have != item || !s.inPlanet()) {
            s.log("PqPlanetFurniAdd slot " + slot + " item " + item + ": not in the slot or not on the planet - not answered");
            return;
        }
        List<Map<String, Object>> furni = furniture();
        PlanetData.Level row = data().level(level());
        if (row != null && row.maxFurniture() > 0 && furni.size() >= row.maxFurniture()) {
            s.send("PrPlanetFurniAdd", StatArchive.inventoryBlock(PacketWriter.message("PrPlanetFurniAdd").u32(ResultCodes.PLANET_FURNI_FULL), List.of(), null).toBytes(),
                    "gen(furniture refused 307: " + furni.size() + " placed, planet level " + level() + " allows " + row.maxFurniture() + ")");
            return;
        }
        int no = 1 + (int) furni.stream().mapToLong(e -> num(e, "no")).max().orElse(0);
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("no", no);
        f.put("item", item);
        f.put("x", x);
        f.put("y", y);
        f.put("dir", dir);
        furni.add(f);
        List<byte[]> ents = pc().inventory().remove(slot, 1).entries();
        s.send("PdPlanetOp", PlanetData.furnitureOp(s.playerId(), no, item, x, y, dir), "gen(furniture " + no + ": " + item + " at " + x + "," + y + ", T3 form)");
        s.send("PrPlanetFurniAdd", StatArchive.inventoryBlock(PacketWriter.message("PrPlanetFurniAdd").u32(0), ents, null).toBytes(), "gen(furniture slot " + slot + " -1)");
        s.save("planet furniture");
    }

    private Map<String, Object> furnitureNo(int no) {
        return furniture().stream().filter(f -> num(f, "no") == no).findFirst().orElse(null);
    }

    private void sendFurniture(int mask, Map<String, Object> f, String why) {
        s.send("PdPlanetOp", PlanetData.furnitureOp(s.playerId(), mask, (int) num(f, "no"), num(f, "item"), (int) num(f, "x"), (int) num(f, "y"),
                (int) num(f, "dir")), "gen(furniture " + num(f, "no") + " " + why + ")");
    }

    /**
     * PuPlanetFurniLift [u16 furniture number][2 B] (K 0x74e250, the 4 B struct copied as is): the furniture is picked up to be
     * placed again - hidden with PdPlanetOp 0x1000 (the client list keeps it). No answer class (Pu). GUESS: whether the
     * original server hid it or the client did by itself is not known.
     */
    public void furnitureLift(byte[] body) {
        if (!s.inPlanet() || body.length < 6) {
            return;
        }
        int no = new PacketReader(body, 4).u16();
        Map<String, Object> f = furnitureNo(no);
        if (f == null) {
            s.log("PuPlanetFurniLift " + no + ": no such furniture");
            return;
        }
        lifted = no;
        sendFurniture(PlanetData.FURNI_HIDE, f, "lifted");
    }

    /**
     * PuPlanetFurniChange (K 0x74e3d0 / 0x74e320, a 20 B struct copied as is): [u8 1][3 B][i32 x][i32 y][i32 z][u8 rotation][u8 size][2 B]
     * = the lifted furniture put down (world position x 4 rounded, 0x586be0 = the PqPlanetFurniAdd units), [u8 0][19 B] = put
     * back (the deploy mode left). Answer PdPlanetOp 0x4000 (update + show) with the new / the old place (GUESS).
     */
    public void furnitureChange(byte[] body) {
        if (!s.inPlanet() || body.length < 24 || lifted == null) {
            return;
        }
        Map<String, Object> f = furnitureNo(lifted);
        lifted = null;
        if (f == null) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int kind = r.u8();
        r.u8();
        r.u16();
        int x = (int) r.u32();
        int y = (int) r.u32();
        r.u32();
        int rot = r.u8();
        int size = r.u8();
        if (kind == 1) {
            f.put("x", x);
            f.put("y", y);
            f.put("dir", rot | size << 8);
            s.save("planet furniture moved");
        }
        sendFurniture(PlanetData.FURNI_UPDATE, f, kind == 1 ? "moved to " + x + "," + y : "put back");
    }

    /**
     * PqPlanetDeployingFurniRecall [u16 furniture number][2 B] (K 0x74e550: the furniture being placed goes to the bag) and
     * PqPlanetFurniBatchRecall [u32 n][u16 number x n] (K 0x74e690, writer 0x625e10): PdPlanetOp 0x2000 (delete) each +
     * Pr [u32 code][inventory block] (both readers are the PrPlanetFurniAdd one, 0x2e8 B objects). Bag full: 149, the rest stays.
     */
    public void furnitureRecall(byte[] body, boolean batch) {
        String cls = batch ? "PrPlanetFurniBatchRecall" : "PrPlanetDeployingFurniRecall";
        if (!s.inPlanet() || body.length < 6) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        List<Integer> nos = new java.util.ArrayList<>();
        if (batch) {
            long n = r.u32();
            for (int i = 0; i < n && r.remaining() >= 2; i++) {
                nos.add(r.u16());
            }
        } else {
            nos.add(r.u16());
        }
        List<byte[]> ents = new java.util.ArrayList<>();
        int code = ResultCodes.SUCCESS;
        for (int no : nos) {
            Map<String, Object> f = furnitureNo(no);
            if (f == null) {
                continue;
            }
            Inventory.AddResult ar = pc().inventory().add(num(f, "item"), 1);
            if (ar.added() == 0) {
                code = ResultCodes.INVEN_FULL;
                break;
            }
            ents.addAll(ar.entries());
            furniture().remove(f);
            if (lifted != null && lifted == no) {
                lifted = null;
            }
            sendFurniture(PlanetData.FURNI_DELETE, f, "recalled to the bag");
        }
        s.send(cls, StatArchive.inventoryBlock(PacketWriter.message(cls).u32(code), ents, null).toBytes(),
                "gen(furniture " + nos + " recalled, code " + code + ")");
        s.save("planet furniture recalled");
    }

    /** the own planet's grade (info b5, PlanetDb initialGrade 1). */
    int grade() {
        return own().get("grade") instanceof Number n ? n.intValue() : 1;
    }

    /**
     * PuPlanetGradeUp (empty, '플래닛 메뉴 > 플래닛 키우기'): the PlanetGrade row of the current grade - planet level >= gradeUpLevel
     * and gradeUpSeedCount star seeds (1 -> 2: 40, 400). Grown: seeds off (PdStatArchive), grade + 1 (PdPlanetOp 0x8), the
     * row's bonus area (1 -> 2: a lake at chunk (9, 3)) added, PdPlanetGradeUp [u32 0] and the planet entered again (its size
     * and the new area are entry-block things). Refused: PdPlanetGradeUp [u32 code] - the K handler 0x7a8620 shows the code's
     * message when it is not 0 (CONFIRMED); the codes (290 planet level, 291 star seeds, 304 max grade) LIKELY.
     */
    public void gradeUp() {
        if (!s.inPlanet()) {
            return;
        }
        int g = grade();
        PlanetData.Grade row = data().grade(g);
        long seed = row == null ? 0 : row.seedItem();
        int code = row == null || g >= data().maxGrade() || row.upLevel() == 0 ? ResultCodes.PLANET_INVALID_COMMAND
                : level() < row.upLevel() ? ResultCodes.PLANET_NOT_ENOUGH_PLANET_LEVEL
                : pc().inventory().countOf(seed) < row.upSeeds() ? ResultCodes.PLANET_NOT_ENOUGH_STAR_SEED : ResultCodes.SUCCESS;
        if (code != ResultCodes.SUCCESS) {
            s.send("PdPlanetGradeUp", PacketWriter.message("PdPlanetGradeUp").u32(code).toBytes(),
                    "gen(planet grade " + g + " up refused " + code + ": planet level " + level() + ", star seeds " + pc().inventory().countOf(seed) + ")");
            return;
        }
        List<byte[]> ents = pc().inventory().removeItem(seed, row.upSeeds());
        own().put("grade", g + 1);
        s.send("PdStatArchive", StatArchive.inventory(s.playerId(), ents), "gen(planet grade up: star seeds -" + row.upSeeds() + ")");
        s.send("PdPlanetOp", PlanetData.gradeOp(s.playerId(), g + 1), "gen(planet grade " + g + " -> " + (g + 1) + ")");
        if (row.bonusArea() != null && row.bonusArea()[0] > 0) {
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("no", nextAreaNo());
            a.put("type", row.bonusArea()[0]);
            a.put("x", row.bonusArea()[1]);
            a.put("y", row.bonusArea()[2]);
            addedList().add(a);
        }
        s.send("PdPlanetGradeUp", PacketWriter.message("PdPlanetGradeUp").u32(ResultCodes.SUCCESS).toBytes(), "gen(planet grade up ok)");
        s.save("planet grade up");
        enter(s.playerId());
    }

    /** PqPlanetLeave -> PrPlanetLeave [0] + PdChaMoveZone back to the place left. */
    public void leave() {
        s.send("PrPlanetLeave", PacketWriter.message("PrPlanetLeave").u32(0).toBytes(), "gen(planet leave)");
        Map<String, Object> o = pc().planetOrigin() == null ? Map.of() : pc().planetOrigin();
        long dest = o.get("map") instanceof Number n ? n.longValue() : 259;
        double[] pos = null;
        if (o.get("pos") instanceof List<?> l && l.size() >= 3) {
            pos = new double[] {((Number) l.get(0)).doubleValue(), ((Number) l.get(1)).doubleValue(), ((Number) l.get(2)).doubleValue()};
        }
        Navigation.Move mv = s.services().navigation().buildMoveZone(dest, null, false, pos, s.playerId(), 0);
        if (mv.moveZone() == null) {
            s.log("planet leave -> " + dest + ": " + mv.how());
            return;
        }
        s.setInPlanet(false);
        s.sendMoveZone(mv.moveZone(), true, "gen(planet leave -> map " + dest + ")");
    }

    /** PqPlanetCreate [wstr name][u8 sky][u8 floor][u8 house] -> PrPlanetCreate [u32 0][u8 0][u16 0]. */
    public void create(byte[] body) {
        PacketReader r = PacketReader.afterHash(body);
        String name = r.wstr();
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("name", name);
        p.put("sky", r.remaining() > 0 ? r.u8() : 0);
        p.put("floor", r.remaining() > 0 ? r.u8() : 0);
        p.put("house", r.remaining() > 0 ? r.u8() : 0);
        pc().setPlanet(p);
        s.send("PrPlanetCreate", PacketWriter.message("PrPlanetCreate").u32(0).u8(0).u16(0).toBytes(), "gen(planet '" + name + "' created)");
        AchievementHandlers.count(s, AchievementHandlers.PLANET_CREATE, 0, 1, false);
        s.save("planet created");
    }

    /** vault (my planet safe): kind 1 bag money + kind 2 vault money (T1 10/10). */
    public void vault(byte[] body, String cls, boolean deposit) {
        if (body.length < 8) {
            return;
        }
        long a = new PacketReader(body, 4).u32();
        long have = deposit ? pc().inventory().money() : pc().bankMoney();
        if (a <= 0 || a > have) {
            s.log(cls + " " + a + ": only " + have + " - not answered (refusal form UNKNOWN)");
            return;
        }
        pc().addBankMoney(deposit ? a : -a);
        List<byte[]> ents = List.of(pc().inventory().moneyDelta(deposit ? -a : a), InventoryEntry.bank(deposit ? a : -a));
        s.send(cls, StatArchive.inventoryBlock(PacketWriter.message(cls).u32(0), ents, null).toBytes(),
                String.format("gen(vault %s %d: bag %d vault %d)", deposit ? "in" : "out", a, pc().inventory().money(), pc().bankMoney()));
    }

    public void boardLoad(long owner) {
        List<Map<String, Object>> posts = owner == s.playerId() || owner == pc().charId() ? pc().planetBoard() : List.of();
        PacketWriter w = PacketWriter.message("PrPlanetBoardLoad").u32(0).u32(owner).u32(posts.size());
        posts.forEach(p -> w.bytes(PlanetData.boardRecord(p)));
        s.send("PrPlanetBoardLoad", w.toBytes(), "gen(board " + posts.size() + " posts)");
    }

    /** kind 1 = the owner's welcome (number 1, overwritten); kind 0 = a visitor post (next number). */
    public void boardPost(byte[] body) {
        PacketReader r = PacketReader.afterHash(body);
        long owner = r.u32();
        long kind = r.u32();
        String text = r.wstr();
        int secret = r.remaining() >= 2 ? r.u16() : 0;
        List<Map<String, Object>> board = pc().planetBoard();
        long no;
        synchronized (pc()) {
            if (kind == 1) {
                board.removeIf(p -> ((Number) p.get("kind")).longValue() == 1);
                no = 1;
            } else {
                no = Math.max(1, board.stream().mapToLong(p -> ((Number) p.get("no")).longValue()).max().orElse(1)) + 1;
            }
            Map<String, Object> post = new LinkedHashMap<>();
            post.put("no", no);
            post.put("kind", kind);
            post.put("body", text);
            post.put("author", s.playerId());
            post.put("author_name", pc().name());
            post.put("time", System.currentTimeMillis() / 1000);
            post.put("secret", secret);
            board.add(post);
            board.sort(Comparator.comparingLong(p -> ((Number) p.get("no")).longValue()));
        }
        s.send("PrPlanetBoardPost", PacketWriter.message("PrPlanetBoardPost").u32(0).u32(owner).u32(no).toBytes(), "gen(board post " + no + " kind " + kind + ")");
    }

    /**
     * PqPlanetBoardDelete [u32 board owner][u32 post key] (K 0x98dd80: window +0x44, the list row's 'key' = the post number
     * of PrPlanetBoardLoad) -> the post goes, PrPlanetBoardDelete [u32 0][u32 owner][u32 key] (b12, the PrPlanetBoardPost
     * form - LIKELY). Not the own board / no such post: [u32 304].
     */
    public void boardDelete(byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        long owner = r.u32();
        long key = r.u32();
        boolean own = owner == s.playerId() || owner == pc().charId();
        boolean gone;
        synchronized (pc()) {
            gone = own && pc().planetBoard().removeIf(p -> ((Number) p.get("no")).longValue() == key);
        }
        int code = gone ? ResultCodes.SUCCESS : ResultCodes.PLANET_INVALID_COMMAND;
        s.send("PrPlanetBoardDelete", PacketWriter.message("PrPlanetBoardDelete").u32(code).u32(owner).u32(key).toBytes(),
                "gen(board post " + key + (gone ? " deleted" : " not deleted: " + (own ? "no such post" : "another planet's board")) + ")");
        if (gone) {
            s.save("planet board delete");
        }
    }

    /** PuPlanetEnterByCname [wstr name] ('이름으로 플래닛 방문'): the own name enters the own planet; another name gets PdPlanetEnter [283][0]. */
    public void enterByName(byte[] body) {
        String name = body.length >= 8 ? PacketReader.afterHash(body).wstr() : "";
        if (name.equals(pc().name())) {
            enter(s.playerId());
        } else {
            s.send("PdPlanetEnter", PacketWriter.message("PdPlanetEnter").u32(ResultCodes.PLANET_CHAR_NOT_FOUND).u32(0).toBytes(),
                    "gen(planet of '" + name + "' refused 283: other players do not exist on localhost)");
        }
    }

    /**
     * PuPlanetFurniAction [u16 furniture number][2 B][u32 value] (K 0x8b9300: the furniture's +0x44 number, the chosen action)
     * -> PdPlanetFurniAction [u32 code][u16 number][2 B][u32 value][u32 time] - the K handler 0x7a8d70 gives code 0 to
     * 0x74bc50 (number, value, {1, zone base tick + time}) = the furniture state list of the entry block (CONFIRMED form),
     * a code != 0 shows its message (311 cannot act). time = ms since the planet zone's tick (GUESS). The state is saved and
     * sent again after the next entry with time 0 (GUESS).
     */
    public void furnitureAction(byte[] body) {
        if (!s.inPlanet() || body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int no = r.u16();
        r.u16();
        long value = r.u32();
        Map<String, Object> f = furnitureNo(no);
        if (f == null || (lifted != null && lifted == no)) {
            s.send("PdPlanetFurniAction", PacketWriter.message("PdPlanetFurniAction").u32(ResultCodes.PLANET_CANNOT_ACT_FURNI).u16(no).u16(0).u32(value).u32(0).toBytes(),
                    "gen(furniture " + no + " action refused 311: " + (f == null ? "no such furniture" : "lifted") + ")");
            return;
        }
        f.put("act", value);
        long time = Math.max(0, s.ctx().clock().tickMs() - s.ctx().clock().zoneTick(0));
        s.send("PdPlanetFurniAction", furnitureAction(no, value, time), "gen(furniture " + no + " action " + value + ")");
        s.save("planet furniture action");
    }

    private static byte[] furnitureAction(int no, long value, long time) {
        return PacketWriter.message("PdPlanetFurniAction").u32(ResultCodes.SUCCESS).u16(no).u16(0).u32(value).u32(time).toBytes();
    }

    /** an empty ranking list (no other planets on localhost); form checked with the original reader. */
    public void ranking(int tab) {
        s.send("PrPlanetGetRanking", PacketWriter.message("PrPlanetGetRanking").u32(0).u8(tab).u32(0).u8(0).toBytes(),
                "gen(planet ranking tab " + tab + ": empty)");
    }

    /**
     * PiPlanetDailyGift of the spring: once a day; idx -1 = the WellList item of the planet level (+ star blessing in
     * 'spring' mode), idx 0.. = WellAdditionalList by pb. All gifts of one use travel in one archive (T1).
     */
    void dailyGift(Reactors.Live r, JsonNode v) {
        PlayerCharacter c = pc();
        c.setPlanetWellDay(PlanetData.today());
        int idx = v.size() > 0 && Json.isInt(v.get(v.size() - 1)) ? (int) Json.asLong(v.get(v.size() - 1)) : -1;
        long[] g = data().dailyGift(idx, data().initialLevel(), s.rng());
        if (idx == -1 && !s.options().planetBuffOnEntry()) {
            Long b = data().levelBuff(data().initialLevel());
            if (b != null) {
                s.buffs().on(b, "my-planet spring filled (star blessing)");
            }
        }
        if (g != null) {
            Inventory.AddResult ar = c.inventory().add(g[0], (int) g[1], ItemExpiry.packed(data().dailyGiftExpire(idx), LocalDateTime.now()));
            Integer until = ItemExpiry.packed(data().dailyGiftExpire(idx), LocalDateTime.now());
            MailHandlers.postRest(s, g[0], (int) g[1] - ar.added(), until, null);
            if (ar.added() > 0 && r != null) {
                r.pendingInv.addAll(ar.entries());
                r.pendingWhy = (r.pendingWhy + " daily gift " + g[0] + " x" + ar.added()).strip();
            }
        }
    }

    /** test helper of the admin channel: the spring can be used again today. */
    public void resetWell() {
        pc().setPlanetWellDay(null);
    }
}
