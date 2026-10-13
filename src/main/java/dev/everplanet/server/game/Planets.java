package dev.everplanet.server.game;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.InventoryEntry;
import dev.everplanet.server.planet.PlanetData;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.world.Navigation;
import dev.everplanet.server.world.WorldMessages;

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

    /** PuPlanetEnter [owner][0] -> PdChaMoveZone 157 B (T1 form). */
    public void enter(long owner) {
        long pid = s.playerId();
        if (owner != pid && owner != pc().charId()) {
            s.log("PuPlanetEnter owner " + owner + ": other players planets do not exist on localhost - not answered");
            return;
        }
        if (pc().isDead()) {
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
        byte[] mz = PlanetData.enterMoveZone(pid, pc().name(), String.valueOf(pl.get("name")), pid, s.ctx().clock().zoneTick(0));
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
            s.send("PdNpcAppear", WorldMessages.npcAppear(inst, n[1], (int) n[2], (int) n[3], null), "gen(planet npc " + n[1] + ")");
        }
        byte[] app = PlanetData.springAppear(s.ctx().clock().tickMs());
        s.reactors().all().clear();
        s.reactors().put(PlanetData.SPRING_INST, PlanetData.SPRING_ID, app);
        s.send("PdReactorAppear", app, "gen(planet spring 15000007)");
        Long buff = data().levelBuff(data().initialLevel());
        // star blessing: T1 gave it on entry (free server); the original player remembers it from filling the spring
        if (buff != null && s.options().planetBuffOnEntry()) {
            s.send("PdStatArchive", StatArchive.buff(pid, PlanetData.ENTRY_BUFF_SERIAL, buff, true, s.ctx().clock().tickMs()),
                    "gen(planet entry buff " + buff + ")");
        }
        s.buffs().resyncAfterZone("planet ack");
        s.log("planet entered: 7 NPCs + spring, buff " + buff);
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
            Inventory.AddResult ar = c.inventory().add(g[0], (int) g[1]);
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
