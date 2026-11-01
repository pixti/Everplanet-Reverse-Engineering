package dev.everplanet.server.game;

import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.character.Progression;
import dev.everplanet.server.item.Equipment;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.world.MapFile;
import dev.everplanet.server.world.MapState;
import dev.everplanet.server.world.Navigation;
import dev.everplanet.server.world.WorldMessages;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The localhost test / developer commands (TEST ONLY, not real-server features) - Java port of the Python reference
 * admin_service.GameAdmin, driven by the GameConsole GUI over the admin channel ({@code AdminServer}). Every command
 * runs on the session's own thread and answers with text lines (also written to the server log).
 */
public final class GameAdmin {

    private static final Map<String, Long> WARP_TOWNS = new LinkedHashMap<>();

    static {
        WARP_TOWNS.put("에버그린", 259L);
        WARP_TOWNS.put("이타카", 513L);
        WARP_TOWNS.put("리버런", 769L);
        WARP_TOWNS.put("아스마라", 1025L);
        WARP_TOWNS.put("노바루나", 1298L);
        WARP_TOWNS.put("라비네", 1554L);
        WARP_TOWNS.put("아리온", 1796L);
        WARP_TOWNS.put("로돈", 2049L);
    }

    /** test-spawned monsters (T1 summoned monsters used 0x50xxxxxx: LIKELY safe range). */
    private static final long TEST_MONSTER_BASE = 0x50F00000L;
    private static long testMonsters;

    private final GameSession s;
    private final List<String> lines = new ArrayList<>();

    public GameAdmin(GameSession s) {
        this.s = s;
    }

    /** the answer lines of the last command. */
    public List<String> lines() {
        return List.copyOf(lines);
    }

    private void say(String line) {
        lines.add(line);
    }

    /**
     * runs one admin op (the reference's op names and arguments); null op data = not a game op.
     *
     * @throws IllegalArgumentException unknown op or bad arguments
     */
    public Object run(String op, Map<String, Object> a) {
        lines.clear();
        return switch (op) {
            case "status" -> status();
            case "live" -> live();
            case "position" -> position();
            case "warp" -> warp(resolveMap(str(a, "map")), pos(a), str(a, "map"));
            case "unstuck" -> unstuck(a.getOrDefault("where", "entry").toString());
            case "exp" -> addExp(longOrNull(a, "amount"), doubleOrNull(a, "percent"));
            case "marble" -> addMarble(longOrNull(a, "n"));
            case "damage" -> damage(intArg(a, "n"));
            case "die" -> damage(s.player().hp() > 0 ? s.player().hp() : 1);
            case "heal" -> heal();
            case "set_hp_mp" -> setHpMp(longOrNull(a, "hp"), longOrNull(a, "mp"));
            case "state" -> state();
            case "item" -> giveItem(intArg(a, "id"), a.get("count") == null ? 1 : intArg(a, "count"),
                    a.get("expire") == null ? null : a.get("expire").toString());
            case "spawn_monster" -> spawnMonster(intArg(a, "id"), longOrNull(a, "level"), a.get("count") == null ? 1 : intArg(a, "count"), pos2(a));
            case "aggro_nearest" -> aggroNearest();
            case "dungeon_enter" -> dungeonEnter(intArg(a, "group"));
            case "planet_enter" -> planetEnter();
            case "planet_well_reset" -> planetWellReset();
            case "invasion" -> {
                var inv = s.invasions().start(a.get("id") == null ? null : (long) intArg(a, "id"));
                say(inv == null ? "침공 데이터 없음" : "몬스터 침공 시작: " + inv.name() + " (" + inv.mapKey() + ")");
                yield inv == null ? null : inv.mapKey();
            }
            case "zone_effect" -> zoneEffect(a.getOrDefault("fx", "@ShineB").toString(), a.getOrDefault("target", "self").toString(),
                    a.getOrDefault("text", "").toString());
            case "save" -> save();
            case "job" -> changeJob(intArg(a, "job"));
            case "cash" -> setCash(longOrNull(a, "cash"), longOrNull(a, "ep"));
            case "vehicle_expire" -> {
                // TEST: an owned vehicle gets an end N minutes from now (PdVehicleAcquired again = the K 'extended' text)
                long v = intArg(a, "id");
                if (!s.player().ownsVehicle(v)) {
                    say("탈것 " + v + " 없음");
                    yield null;
                }
                LocalDateTime until = LocalDateTime.now().plusMinutes(intArg(a, "minutes"));
                int packed = dev.everplanet.server.item.ItemRecord.packDate(until);
                s.player().setVehicleExpire(v, packed);
                s.send("PdVehicleAcquired", GameMessages.vehicleAcquired(v, packed), "gen(test command vehicle " + v + " until " + until.withNano(0) + ")");
                say("탈것 " + v + " 만료 " + until.withNano(0));
                yield until.toString();
            }
            case "card_book_open" -> {
                // TEST: the monster card book as if opened at its NPC (saved), sent again like at login
                s.player().cardBook().setOpened(true);
                MonsterCardHandlers.resend(s);
                say("몬스터 도감 획득");
                yield true;
            }
            case "pet_add" -> {
                // TEST: a pet straight into the pet bag (PetTable id, default 1), with level / grade / xp
                var d = s.data().pets().pet(a.get("pet") == null ? 1 : intArg(a, "pet"));
                if (d == null) {
                    say("PetTable 에 없는 펫");
                    yield null;
                }
                int slot;
                synchronized (s.player()) {
                    var p = s.pets().newPet(d, a.get("name") == null ? null : a.get("name").toString(), false);
                    p.level = a.get("level") == null ? 1 : intArg(a, "level");
                    p.grade = a.get("grade") == null ? 1 : intArg(a, "grade");
                    p.xp = a.get("xp") == null ? 0 : intArg(a, "xp");
                    p.hp = s.pets().maxHp(p);
                    slot = s.player().buddymons().add(p);
                }
                if (slot < 0) {
                    say("펫 가방 가득");
                    yield null;
                }
                s.pets().sendBag("test command pet_add slot " + slot);
                s.save("test pet_add");
                say("펫 추가 칸 " + slot);
                yield slot;
            }
            case "pet_hatch_now" -> {
                // TEST: every egg in a hatchery is done now (the hatchery window shows 부화 완료 after the archive)
                int n = 0;
                synchronized (s.player()) {
                    for (var h : s.player().buddymons().hatcheries()) {
                        if (!h.empty() && h.state == dev.everplanet.server.character.Buddymons.EGG_HATCHING) {
                            h.remainS = 0;
                            h.state = dev.everplanet.server.character.Buddymons.EGG_HATCHED;
                            n++;
                        }
                    }
                }
                s.send("PdStatArchive", s.pets().block(dev.everplanet.server.protocol.PacketWriter.message("PdStatArchive"), null, false, true, null,
                        s.playerId()).toBytes(), "gen(test command: " + n + " eggs hatched)");
                say("부화 완료 " + n + "개");
                yield n;
            }
            case "buff" -> {
                long id = intArg(a, "id");
                s.buffs().on(id, "admin");
                var b = s.player().buffs().get(s.data().buffs().group(id));
                say("버프 " + id + " " + s.data().buffs().name(id) + (b == null ? " 안 붙음" : " 중첩 " + b.stacks + " / " + s.data().buffs().maxStack(id)));
                yield b == null ? null : b.stacks;
            }
            default -> throw new IllegalArgumentException("알 수 없는 op '" + op + "'");
        };
    }

    /** TEST: sets the cash shop balance / EP (null = unchanged) and refreshes an open cash shop window. */
    private Object setCash(Long cash, Long ep) {
        var w = s.player().wallet();
        if (cash != null) {
            w.setCash(cash);
        }
        if (ep != null) {
            w.setEp(ep);
        }
        s.send("PrCsGetBalance", CashShopHandlers.balanceAnswer(w.cash()), "gen(console cash " + w.cash() + ")");
        s.send("PdCsEpRefresh", CashShopHandlers.epRefresh(w.ep()), "gen(console EP " + w.ep() + ")");
        s.save("console cash");
        say("캐시 " + w.cash() + " / EP " + w.ep());
        return Map.of("cash", w.cash(), "ep", w.ep());
    }

    /**
     * TEST: forced job change (no PqChangeJobClass was ever captured). Inside the class ladder the T1 job change answer
     * PrChangeJobClass shows it at once; another class (weapons, look, skill tree) takes effect after the character
     * select (PrChaSelect carries the saved job).
     */
    private Object changeJob(int job) {
        PlayerCharacter pc = s.player();
        String cls = Progression.jobClass(job);
        if (cls == null) {
            throw new IllegalArgumentException("직업 번호 " + job + " 없음 (1~54, 예: 사냥꾼 13, 저격수 14)");
        }
        int old = pc.job();
        boolean same = cls.equals(Progression.jobClass(old));
        pc.setJob(job);
        if (same) {
            s.send("PrChangeJobClass", NpcHandlers.changeJobClass(job), "gen(console job change " + old + " -> " + job + ", T1 form)");
        }
        s.save("console job change");
        say("직업 " + old + " -> " + job + " (" + cls + ")" + (same ? "" : " - 다른 계열: 캐릭터 선택으로 나갔다 들어오면 적용"));
        return Map.of("job", job, "old", old, "class", cls, "live", same);
    }

    // ---- argument helpers -----------------------------------------------------------------------------------------------

    private static String str(Map<String, Object> a, String k) {
        Object v = a.get(k);
        return v == null ? "" : v.toString().trim();
    }

    private static boolean blank(Object v) {
        return v == null || v.toString().isBlank();
    }

    private static int intArg(Map<String, Object> a, String k) {
        if (blank(a.get(k))) {
            throw new IllegalArgumentException("'" + k + "' 값이 필요합니다");
        }
        return (int) Double.parseDouble(a.get(k).toString());
    }

    private static Long longOrNull(Map<String, Object> a, String k) {
        return blank(a.get(k)) ? null : (long) Double.parseDouble(a.get(k).toString());
    }

    private static Double doubleOrNull(Map<String, Object> a, String k) {
        return blank(a.get(k)) ? null : Double.parseDouble(a.get(k).toString());
    }

    private static double[] pos(Map<String, Object> a) {
        if (blank(a.get("x")) || blank(a.get("y"))) {
            return null;
        }
        return new double[] {Double.parseDouble(a.get("x").toString()), Double.parseDouble(a.get("y").toString()),
                blank(a.get("z")) ? 0.0 : Double.parseDouble(a.get("z").toString())};
    }

    private static double[] pos2(Map<String, Object> a) {
        double[] p = pos(a);
        return p == null ? null : new double[] {p[0], p[1]};
    }

    /** town name or map number -> map id or null. */
    static Long resolveMap(String arg) {
        if (WARP_TOWNS.containsKey(arg)) {
            return WARP_TOWNS.get(arg);
        }
        return !arg.isEmpty() && arg.chars().allMatch(Character::isDigit) ? Long.parseLong(arg) : null;
    }

    private MapState map(Long m) {
        return m == null || !s.services().world().hasMap(m) ? null : s.services().world().map(m);
    }

    // ---- moves --------------------------------------------------------------------------------------------------------

    /** the server-built PdChaMoveZone of a portal move to the map's entry position (or {@code pos}, world units). */
    public boolean warp(Long dest, double[] pos, String label) {
        Navigation nav = s.services().navigation();
        if (s.player().isDead()) {
            say("사망 상태에서는 이동할 수 없습니다 (부활 창에서 선택하세요)");
            return false;
        }
        if (dest == null || !s.services().world().hasMap(dest) || !nav.enterable(dest)) {
            say(label.isEmpty() ? "이동할 마을 이름이나 맵 번호를 입력하세요" : "이동할 수 없는 맵 '" + label + "'");
            StringBuilder b = new StringBuilder("마을:");
            WARP_TOWNS.forEach((k, v) -> b.append(' ').append(k).append('(').append(v).append(')'));
            say(b.toString());
            return false;
        }
        MapState ms = map(dest);
        double[] p = pos;
        String how = "given position";
        if (p == null && ms != null) {
            MapState.Placement e = ms.entryPos();
            p = e.pos();
            how = e.how();
        }
        Navigation.Move mv = nav.buildMoveZone(dest, null, false, p, s.playerId(), 0);
        if (mv.moveZone() == null) {
            say("맵 " + dest + " 로 이동할 수 없습니다 (" + mv.how() + ")");
            return false;
        }
        PacketReader r = new PacketReader(mv.moveZone(), 36);
        double[] at = {r.f32(), r.f32(), r.f32()};
        say("맵 " + dest + " " + (ms == null ? "" : ms.name()) + " 로 이동합니다");
        s.sendMoveZone(mv.moveZone(), true, String.format("warp(test command, map %s -> %d %s, arrive %.2f,%.2f,%.2f %s)", s.curMap(), dest,
                ms == null ? "" : ms.name(), at[0], at[1], at[2], p != null ? how : mv.how()));
        s.mark("PORTAL_MOVE");
        return true;
    }

    /** warp inside the current map to its entry position ('entry') or to the map file '#start' dummy ('start'). */
    public boolean unstuck(String where) {
        Long m = s.curMap();
        if (m == null || s.inPlanet()) {
            say("현재 맵을 모릅니다 (맵 진입 전)");
            return false;
        }
        if (where.equals("start")) {
            MapState ms = map(m);
            MapState.Placement p = ms == null ? null : ms.startPos();
            if (p == null || p.pos() == null) {
                say("맵 " + m + ": #start 없음 (" + (p == null ? "no map" : p.how()) + ")");
                return false;
            }
            return warp(m, p.pos(), m.toString());
        }
        return warp(m, null, m.toString());
    }

    public Map<String, Object> position() {
        double[] p = s.player().savedPos();
        double x = p == null ? 0 : p[0];
        double y = p == null ? 0 : p[1];
        MapState ms = map(s.curMap());
        say(String.format("맵 %s %s  위치 (%.1f, %.1f)", s.curMap(), ms == null ? "" : ms.name(), x, y));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("map", s.curMap());
        out.put("x", x);
        out.put("y", y);
        return out;
    }

    // ---- character values ---------------------------------------------------------------------------------------------

    /** amount EXP or percent of this level's requirement; the same PdChangeLevel a kill sends. Neither: shows the EXP. */
    public Long addExp(Long amount, Double percent) {
        PlayerCharacter c = s.player();
        Progression pg = s.data().progression();
        Long need = pg.needXp(c.level());
        if (amount == null && percent == null) {
            say("L" + c.level() + " 경험치 " + c.exp() + " / " + need);
            return null;
        }
        long gained = percent != null && need != null ? Math.round(percent * need / 100.0) : amount == null ? 0 : amount;
        if (gained <= 0 || need == null) {
            say("줄 수 있는 경험치가 아닙니다 (" + (percent != null ? percent + "%" : amount) + ")");
            return null;
        }
        if (gained > 0x7fffffffL) {
            say("경험치는 한 번에 " + 0x7fffffff + " 까지 줄 수 있습니다");
            return null;
        }
        Progression.XpResult r = pg.addXp(c.level(), c.exp(), gained);
        boolean up = r.levelsGained() > 0;
        byte[] pkt = up ? StatArchive.changeLevel(r.exp(), c.vitality(), gained, gained, r.level(), c.usedSkillPoints())
                : StatArchive.changeLevel(r.exp(), c.vitality(), gained, gained, null, null);
        c.setProgress(r.level(), r.exp());
        s.send("PdChangeLevel", pkt, String.format("gen(test command EXP +%d -> %sL%d, exp %d/%s)", gained, up ? "LEVEL UP " : "", r.level(), r.exp(),
                pg.needXp(r.level())));
        if (up) {
            s.mark("LEVEL_UP");
            s.vitals().levelUpRefill("test command");
        }
        say("경험치 +" + gained + " -> L" + r.level() + " " + r.exp() + " / " + pg.needXp(r.level()) + (up ? " (레벨업 " + r.levelsGained() + ")" : ""));
        return gained;
    }

    /** n marble (negative = take): the money entry of the pickup PdStatArchive. */
    public long addMarble(Long n) {
        var inv = s.player().inventory();
        if (n == null || n == 0) {
            say("마블 " + inv.money());
            return inv.money();
        }
        s.send("PdStatArchive", StatArchive.inventory(s.playerId(), List.of(inv.moneyDelta(n))), "gen(test command money " + n + ")");
        say(String.format("마블 %+d -> %d", n, inv.money()));
        return inv.money();
    }

    /** n HP of damage; HP 0 = a field death exactly like a monster kill. */
    public boolean damage(int n) {
        PlayerCharacter c = s.player();
        if (n <= 0) {
            say("피해량은 1 이상이어야 합니다");
            return false;
        }
        if (c.isDead()) {
            say("이미 사망 상태입니다 (부활 창에서 선택하세요)");
            return false;
        }
        s.vitals().damage(n, "test command damage " + n, null);
        say("HP -" + n + " -> " + c.hp() + " / " + s.vitals().statMax().hp() + (c.isDead() ? " (사망)" : ""));
        return true;
    }

    /** the maximum HP / MP, or the current values when the maximum is unknown. */
    private int[] max() {
        var m = s.vitals().statMax();
        PlayerCharacter c = s.player();
        return new int[] {m.hp() == null || m.hp() <= 0 ? c.hp() : m.hp(), m.mp() == null || m.mp() <= 0 ? c.mp() : m.mp()};
    }

    public boolean heal() {
        PlayerCharacter c = s.player();
        if (c.isDead()) {
            say("사망 상태입니다");
            return false;
        }
        int[] m = max();
        c.setHpMp(m[0], m[1]);
        s.send("PdStatArchive", StatArchive.hpMp(s.playerId(), m[0], m[1], null), "gen(test command full HP/MP)");
        say("HP/MP " + m[0] + "/" + m[1]);
        return true;
    }

    /** HP 1..max and / or MP 0..max (potion tests). */
    public Map<String, Object> setHpMp(Long hp, Long mp) {
        PlayerCharacter c = s.player();
        if (c.isDead()) {
            say("사망 상태입니다 (부활 창에서 선택하세요)");
            return null;
        }
        if (hp == null && mp == null) {
            say("HP 또는 MP 값을 입력하세요");
            return null;
        }
        var m = s.vitals().statMax();
        boolean known = m.hp() != null && m.mp() != null && m.hp() > 0 && m.mp() > 0;
        if (hp != null) {
            c.setHp((int) Math.max(1, known ? Math.min(hp, m.hp()) : hp));
        }
        if (mp != null) {
            c.setMp((int) Math.max(0, known ? Math.min(mp, m.mp()) : mp));
        }
        s.send("PdStatArchive", StatArchive.hpMp(s.playerId(), hp != null ? c.hp() : null, mp != null ? c.mp() : null, null), "gen(test set HP/MP)");
        say("HP " + c.hp() + " / " + (known ? m.hp() : "?") + "  MP " + c.mp() + " / " + (known ? m.mp() : "?"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("hp", c.hp());
        out.put("mp", c.mp());
        out.put("max_hp", m.hp());
        out.put("max_mp", m.mp());
        return out;
    }

    /** items into the bags (the same entries as a pickup). */
    public int giveItem(long item, int n) {
        return giveItem(item, n, null);
    }

    /** the same with an expireDateDelta (d+0T00:05:00, nw0:5:0:0:0 .. - ItemExpiry), null = none. */
    public int giveItem(long item, int n, String expire) {
        if (!s.data().items().known(item) || n <= 0) {
            say("아이템 " + item + " 없음 (Item Catalog 밖)");
            return 0;
        }
        Integer exp = dev.everplanet.server.item.ItemExpiry.packed(expire, LocalDateTime.now());
        var r = s.player().inventory().add(item, n, exp);
        if (r.entries().isEmpty()) {
            say("가방에 자리가 없습니다");
            return 0;
        }
        if (exp != null) {
            say("만료 " + dev.everplanet.server.item.ItemRecord.unpackDate(exp));
        }
        s.send("PdStatArchive", StatArchive.inventory(s.playerId(), r.entries()), "gen(test command item " + item + " x" + r.added() + ")");
        say("아이템 " + item + " x" + r.added());
        s.pets().hatcheriesChanged("test command item " + item);
        return r.added();
    }

    public Object state() {
        PlayerCharacter c = s.player();
        var m = s.vitals().statMax();
        say(String.format("HP %d / %d  MP %d / %d  L%d EXP %d%s", c.hp(), m.hp(), c.mp(), m.mp(), c.level(), c.exp(), c.isDead() ? "  [사망]" : ""));
        say("최대치 출처: " + (m.how().startsWith("client") ? "클라 보고" : "서버 공식 (장비·버프 미반영)"));
        List<String> dur = new ArrayList<>();
        for (int slot = 0; slot < Equipment.WORN_SLOTS; slot++) {
            int[] d = c.inventory().durability(slot);
            if (d != null) {
                dur.add(slot + ":" + d[0] + "/" + d[1]);
            }
        }
        say("내구도 " + (dur.isEmpty() ? "없음" : String.join(" ", dur)));
        return null;
    }

    public boolean save() {
        s.save("game console");
        say("저장했습니다");
        return true;
    }

    // ---- monsters -----------------------------------------------------------------------------------------------------

    /** TEST spawn (no respawn): PcMonsterAppear + a zone monster with AI, at {@code pos} (world units) or the player. */
    public List<Long> spawnMonster(long monsterId, Long level, int count, double[] pos) {
        List<Long> made = new ArrayList<>();
        if (s.curMap() == null) {
            say("맵 진입 후 사용하세요");
            return made;
        }
        var row = s.data().combat().monsterRow(monsterId);
        if (row == null) {
            say("몬스터 " + monsterId + " 없음 (MonsterTable 밖)");
            return made;
        }
        int lvl = level != null ? level.intValue() : Math.max(1, row.path("b27").asInt(1));
        double[] at;
        if (pos == null) {
            if (s.playerPos() == null) {
                say("플레이어 위치를 아직 모릅니다 (한 번 움직이세요)");
                return made;
            }
            at = s.playerPos();
        } else {
            at = new double[] {pos[0] * 4, pos[1] * 4};
        }
        var cat = s.data().monsters();
        for (int k = 0; k < Math.max(1, Math.min(count, 30)); k++) {
            long inst;
            synchronized (GameAdmin.class) {
                inst = TEST_MONSTER_BASE + ++testMonsters;
            }
            int x = (int) (at[0] + (k % 5) * 6 - 12);
            int y = (int) (at[1] + (k / 5) * 6);
            Integer hp = s.data().combat().monsterMaxHp(monsterId, lvl, 0);
            if (hp == null || hp <= 0) {
                say("몬스터 " + monsterId + " L" + lvl + ": 최대 HP 공식 밖 (레벨 범위)");
                break;
            }
            LiveMonster mon = new LiveMonster(inst, monsterId, lvl, null, hp, null, new double[] {x, y}, new double[] {x, y}, null,
                    cat.walk(monsterId), cat.run(monsterId), cat.aggressive(monsterId), false);
            s.zoneMonsters().put(inst, mon);
            s.send("PcMonsterAppear", WorldMessages.monsterAppear(inst, monsterId, lvl, hp, x, y, 0),
                    String.format("gen(test spawn 0x%08X monster %d L%d HP %d at %d,%d)", inst, monsterId, lvl, hp, x, y));
            made.add(inst);
        }
        if (!made.isEmpty()) {
            say("몬스터 " + monsterId + " L" + lvl + " x" + made.size() + " 생성");
        }
        return made;
    }

    /** the nearest living idle / returning monster turns on the player. */
    public Long aggroNearest() {
        double[] pp = s.playerPos();
        if (pp == null) {
            say("플레이어 위치를 아직 모릅니다");
            return null;
        }
        LiveMonster best = null;
        double bestD = 0;
        double now = GameSession.now();
        for (LiveMonster m : s.zoneMonsters().values()) {
            if (m.hp > 0 && (m.state == null || m.state == LiveMonster.State.IDLE || m.state == LiveMonster.State.RETURN)) {
                double[] p = m.position(now);
                double d = Math.hypot(p[0] - pp[0], p[1] - pp[1]);
                if (best == null || d < bestD) {
                    best = m;
                    bestD = d;
                }
            }
        }
        if (best == null) {
            say("대상 몬스터 없음");
            return null;
        }
        s.monsters().alert(best);
        say(String.format("몬스터 0x%08X (%d) 어그로, 거리 %.1f", best.inst, best.monsterId, bestD / 4.0));
        return best.inst;
    }

    // ---- dungeons / planet / effects ------------------------------------------------------------------------------------

    public boolean dungeonEnter(int group) {
        if (s.player().isDead()) {
            say("사망 상태에서는 이동할 수 없습니다");
            return false;
        }
        Long mid = s.services().world().dungeonByGroup(group);
        if (mid == null) {
            say("던전 i" + group + ": 맵 없음");
            return false;
        }
        Long origin = s.curMap() != null && !s.inPlanet() ? s.curMap() : s.player().savedMap() == null ? null : (long) s.player().savedMap();
        s.dungeons().enterMap(mid, group, "game console dungeon i" + group, origin, true, null);
        say(String.format("던전 i%d 입장 (맵 0x%X)", group, mid));
        return true;
    }

    public boolean planetEnter() {
        s.planets().enter(s.playerId());
        say("마이플래닛 입장 요청");
        return true;
    }

    /** PdZoneEffect [entity][text][effect]; target 'self' = the player, 'zero' = 0, or an entity number. */
    public Map<String, Object> zoneEffect(String fx, String target, String text) {
        long ent = target.equals("self") ? s.playerId() : target.equals("zero") ? 0 : Long.parseLong(target);
        s.send("PdZoneEffect", GameMessages.zoneEffect(ent, text, fx), "gen(test zone effect " + fx + " on " + ent + ")");
        say("효과 " + (fx.isEmpty() ? "-" : fx) + " → 엔티티 " + ent + " (" + (ent == s.playerId() ? "내 캐릭터" : target) + ")");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("entity", ent);
        out.put("fx", fx);
        return out;
    }

    public boolean planetWellReset() {
        boolean inside = s.inPlanet();
        s.planets().resetWell();
        say("샘물 오늘 기록 초기화" + (inside ? " (샘물 다시 참)" : " (플래닛 밖: 다음 입장 때 반영)"));
        return true;
    }

    // ---- read-only snapshots for the GUI --------------------------------------------------------------------------------

    /** the live panel (polled every 0.5 s, not logged): map, position, regions and their distances, HP / MP, buffs. */
    public Map<String, Object> live() {
        PlayerCharacter c = s.player();
        Long m = s.inPlanet() ? null : s.curMap();
        MapState ms = map(m);
        double[] pos = c.savedPos();
        List<Long> inside = s.regions().insideRegions();
        List<Map<String, Object>> regions = new ArrayList<>();
        if (ms != null) {
            for (MapFile.Region r : ms.regions()) {
                Map<String, Object> e = regionInfo(r.region());
                e.put("pos", r.pos());
                e.put("radius", r.radius());
                e.put("dist", pos == null ? null : Math.hypot(pos[0] - r.pos()[0], pos[1] - r.pos()[1]));
                e.put("inside", inside.contains(r.region()));
                regions.add(e);
            }
        }
        var max = s.vitals().statMax();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("map", s.inPlanet() ? "planet" : m);
        out.put("map_name", ms == null ? null : ms.name());
        out.put("x", pos == null ? null : pos[0]);
        out.put("y", pos == null ? null : pos[1]);
        out.put("z", pos == null ? null : pos[2]);
        out.put("inside", inside.stream().map(this::regionInfo).toList());
        out.put("regions", regions);
        out.put("hp", c.hp());
        out.put("max_hp", max.hp());
        out.put("mp", c.mp());
        out.put("max_mp", max.mp());
        out.put("death", c.isDead());
        out.put("buffs", c.buffs().values().stream().map(b -> {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("buff", b.buff);
            e.put("serial", b.serial);
            e.put("region", b.region == null ? null : b.region.toString());
            return e;
        }).toList());
        return out;
    }

    private Map<String, Object> regionInfo(long region) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("region", region);
        e.put("name", s.regions().regionName(region));
        var sp = s.regions().regionSpace(region);
        e.put("space", sp == null ? null : sp.id());
        e.put("space_name", sp == null ? null : sp.name());
        return e;
    }

    public Map<String, Object> status() {
        PlayerCharacter c = s.player();
        var max = s.vitals().statMax();
        Long m = s.inPlanet() ? null : s.curMap();
        MapState ms = map(m);
        double[] pos = c.savedPos();
        List<long[]> inv = new ArrayList<>();
        new TreeMap<>(c.inventory().snapshot()).forEach((slot, e) -> inv.add(new long[] {slot, e[0], e[1]}));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", c.name());
        out.put("char_id", c.charId());
        out.put("job", c.job());
        out.put("level", c.level());
        out.put("exp", c.exp());
        out.put("need_exp", s.data().progression().needXp(c.level()));
        out.put("used_sp", c.usedSkillPoints());
        out.put("money", c.inventory().money());
        out.put("bank_money", c.bankMoney());
        out.put("hp", c.hp());
        out.put("mp", c.mp());
        out.put("max_hp", max.hp());
        out.put("max_mp", max.mp());
        out.put("max_src", max.how());
        out.put("death", c.death());
        out.put("map", s.inPlanet() ? "planet" : m);
        out.put("map_name", ms == null ? null : ms.name());
        out.put("x", pos == null ? null : pos[0]);
        out.put("y", pos == null ? null : pos[1]);
        out.put("z", pos == null ? null : pos[2]);
        out.put("riding", c.riding());
        out.put("vehicles", c.vehicles());
        out.put("skills", c.skills().entrySet().stream().map(e -> List.of(e.getKey(), (long) e.getValue())).toList());
        out.put("quests", c.quests().activeIds().stream().sorted().toList());
        out.put("completed_quests", c.quests().completedIds().size());
        out.put("waypoint", c.waypoint());
        out.put("waypoint_uses", c.waypointUses());
        out.put("planet", c.planet());
        out.put("inventory", inv);
        out.put("monsters", s.zoneMonsters().size());
        out.put("lua_ai_failed", s.brains().failedMonsters());
        out.put("lua_ai_decisions", s.brains().decisions());
        out.put("lua_ai_monsters", s.brains().decidedMonsters());
        out.put("server_time", LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        out.put("server_tick", s.ctx().clock().tickMs());
        return out;
    }
}
