package dev.everplanet.server.game;

import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.config.GameOptions;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.network.ClientConnection;
import dev.everplanet.server.network.ConnectionRole;
import dev.everplanet.server.npc.NpcDialog;
import dev.everplanet.server.npc.NpcScript;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.MoveZone;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.session.ServerContext;
import dev.everplanet.server.world.Spawns;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledFuture;
import java.util.logging.Logger;
import java.util.random.RandomGenerator;

/**
 * The game state of one connection while the character is in a zone (Python reference: the per-connection fields of
 * ep_server.Conn) and the helpers the feature components share.
 *
 * <p>Everything here runs on the connection's single scheduler thread (see {@link ClientConnection}), so the fields
 * are plain. The zone generation counter invalidates timers of a previous map: a timer created in zone {@code g}
 * checks {@link #atZone(int)} before acting.
 */
public final class GameSession {

    private static final Logger LOG = Logger.getLogger(GameSession.class.getName());

    private final ClientConnection conn;
    private final ServerContext ctx;

    // feature components (each owns the state of its feature for this session)
    private final MonsterAi monsters;
    private final Buffs buffs;
    private final Regions regions;
    private final Reactors reactors;
    private final Vitals vitals;
    private final Loot loot;
    private final Dungeons dungeons;
    private final Towers towers;
    private final Invasions invasions;
    private final Planets planets;
    private final Rooms rooms;
    private final Minions minions;
    private final Guardians guardians;
    private final Pets pets;
    private final LinkedBuffs linkedBuffs;
    private final NpcWalkers npcWalkers;
    private final MonsterScripts monsterScripts;
    private final MonsterBrains brains;

    // zone
    private int zoneGen;
    private Long curMap;
    private boolean inPlanet;
    private byte[] moveZone;
    private boolean viaPortal;
    private double[] revivePos;
    private boolean planetPending;
    private final Map<Long, LiveMonster> zoneMonsters = new LinkedHashMap<>();
    private final Map<Long, Breakable> breakables = new LinkedHashMap<>();
    private final Map<Long, GroundItem> ground = new LinkedHashMap<>();
    private final Set<Long> areaEvents = new HashSet<>();

    // player as last reported by the client
    private double[] playerPos;          // packet units (world x 4)
    private int playerDir = -1;
    private double[] playerTrack;
    private double playerMovedAt;
    private int[] posture;

    // dialog / misc
    private Long dialogNpc;
    private Dialog dialog;
    private boolean zoneBuffsInMoveZone;
    private boolean regenStarted;
    private boolean rebirthUsesSent;
    /** owned vehicles still to be announced on this game connection (T2: after every login, 5/5). */
    private boolean vehicleSync = true;
    private Transport transport;
    private int healSeq;
    private final List<Double> ddCalibration = new ArrayList<>();
    private double desyncAt;

    /** a barrel / box of the zone. */
    public static final class Breakable {
        public final Spawns.Breakable spawn;
        public boolean alive = true;

        public Breakable(Spawns.Breakable spawn) {
            this.spawn = spawn;
        }
    }

    /** an item / money on the ground; record = the full item record to put into the bag (world drop presets), or null. */
    public record GroundItem(long item, int count, long money, byte[] record) {

        public GroundItem(long item, int count, long money) {
            this(item, count, money, null);
        }
    }

    /** the open generated NPC dialog: NPC instance, NpcTable id, state name, selections, pending query. */
    public record Dialog(long inst, long npcId, String state, List<NpcDialog.Choice> selections,
                         NpcScript.Query query) {
    }

    /** a scene ride inside the map (monorail, boat, flume): lands at {@code end} when the client reports progress 1. */
    record SceneRide(String path, double[] end) {
    }

    private SceneRide sceneRide;

    SceneRide sceneRide() {
        return sceneRide;
    }

    void setSceneRide(SceneRide r) {
        sceneRide = r;
    }

    /** a balloon / airship ride in progress. */
    public static final class Transport {
        final long from;
        final long to;
        final int dir;
        final long map;
        final double[] pos;
        final double[] stopPos;
        int stage = 1;

        Transport(long from, long to, int dir, long map, double[] pos, double[] stopPos) {
            this.from = from;
            this.to = to;
            this.dir = dir;
            this.map = map;
            this.pos = pos;
            this.stopPos = stopPos;
        }
    }

    public GameSession(ClientConnection conn, ServerContext ctx) {
        this.conn = conn;
        this.ctx = ctx;
        this.monsters = new MonsterAi(this);
        this.monsters.setCollision(ctx.services().collision());
        this.buffs = new Buffs(this);
        this.regions = new Regions(this);
        this.reactors = new Reactors(this);
        this.vitals = new Vitals(this);
        this.loot = new Loot(this);
        this.dungeons = new Dungeons(this);
        this.towers = new Towers(this);
        this.invasions = new Invasions(this);
        this.planets = new Planets(this);
        this.rooms = new Rooms(this);
        this.minions = new Minions(this);
        this.guardians = new Guardians(this);
        this.pets = new Pets(this);
        this.linkedBuffs = new LinkedBuffs(this);
        this.npcWalkers = new NpcWalkers(this);
        this.monsterScripts = new MonsterScripts(this);
        this.brains = new MonsterBrains(this);
    }

    // ---- infrastructure -------------------------------------------------------------------------------------------------

    public void send(String cls, byte[] body, String source) {
        if (cls.equals("PdChaMoveZone")) {
            body = withBuffs(body);
        }
        try {
            conn.send(cls, body, source);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** EP_MOVE_LOG=1: log every quiet message (monster moves) as hex, to match k_teleport_probe.py times. */
    private static final boolean MOVE_LOG = System.getenv("EP_MOVE_LOG") != null;

    /** send without a log line (high-volume movement / ticks). */
    public void quiet(String cls, byte[] body) {
        if (MOVE_LOG) {
            log("MOVE " + cls + " " + java.util.HexFormat.of().formatHex(body));
        }
        try {
            conn.sendQuiet(cls, body);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public ScheduledFuture<?> after(double seconds, Runnable task) {
        return conn.schedule(seconds, task);
    }

    public ScheduledFuture<?> every(double seconds, Runnable task) {
        return conn.every(seconds, task);
    }

    public void log(String line) {
        LOG.info("c" + conn.id() + "    " + line);
    }

    /** seconds on a monotonic clock (movement interpolation). */
    public static double now() {
        return System.nanoTime() / 1e9;
    }

    /** wall clock seconds (buff start times saved over a relog). */
    public static double wallNow() {
        return System.currentTimeMillis() / 1000.0;
    }

    public ClientConnection connection() {
        return conn;
    }

    public int id() {
        return conn.id();
    }

    public boolean closed() {
        return conn.isClosed();
    }

    public ServerContext ctx() {
        return ctx;
    }

    public GameServices services() {
        return ctx.services();
    }

    public GameData data() {
        return ctx.services().data();
    }

    public GameOptions options() {
        return ctx.config().game();
    }

    public RandomGenerator rng() {
        return ctx.rng();
    }

    public PlayerCharacter player() {
        return ctx.character().get();
    }

    /** the entity id in every player packet = the selected character's id. */
    public long playerId() {
        return player().charId();
    }

    public void mark(String milestone) {
        ctx.mark(milestone, conn.id());
    }

    public void save(String why) {
        ctx.character().save(why);
    }

    // ---- zone ---------------------------------------------------------------------------------------------------------

    public int zoneGen() {
        return zoneGen;
    }

    /** true while the zone of generation {@code gen} is still the current one and the connection is open. */
    public boolean atZone(int gen) {
        return !closed() && gen == zoneGen;
    }

    int nextZone() {
        return ++zoneGen;
    }

    public Long curMap() {
        return curMap;
    }

    void setCurMap(Long m) {
        curMap = m;
    }

    public boolean inPlanet() {
        return inPlanet;
    }

    void setInPlanet(boolean b) {
        inPlanet = b;
    }

    public byte[] moveZone() {
        return moveZone;
    }

    public boolean viaPortal() {
        return viaPortal;
    }

    /** sends a PdChaMoveZone and remembers it for the coming PuChaMoveZoneAck. field2 = the destination zone tick. */
    public void sendMoveZone(byte[] mz, boolean portal, String source) {
        long map = MoveZone.mapId(mz);
        byte[] b = map == 0 && mz[4] == 3 ? mz : MoveZone.withField2(mz, ctx.clock().zoneTick(map));
        moveZone = b;
        viaPortal = portal;
        nextZone();                      // the old map's timers (monster moves, ticks) stop now, not at the client's ack
        for (long inst : Set.copyOf(areaEvents)) {
            removeAreaEvent(inst, "map change");
        }
        send("PdChaMoveZone", b, source);
    }

    void setRevivePos(double[] p) {
        revivePos = p;
    }

    double[] takeRevivePos() {
        double[] p = revivePos;
        revivePos = null;
        return p;
    }

    public boolean planetPending() {
        return planetPending;
    }

    void setPlanetPending(boolean b) {
        planetPending = b;
    }

    public Map<Long, LiveMonster> zoneMonsters() {
        return zoneMonsters;
    }

    public Map<Long, Breakable> breakables() {
        return breakables;
    }

    void resetBreakables(List<Spawns.Breakable> list) {
        breakables.clear();
        list.forEach(b -> breakables.put(b.inst(), new Breakable(b)));
    }

    public Map<Long, GroundItem> ground() {
        return ground;
    }

    public Set<Long> areaEvents() {
        return areaEvents;
    }

    /** PcZoRemove of an area-skill instance, once (also after a map change: the client kept a hammer otherwise). */
    public void removeAreaEvent(long inst, String why) {
        if (areaEvents.remove(inst) && !closed()) {
            send("PcZoRemove", GameMessages.zoRemove(inst), String.format("gen(area skill remove 0x%08X, %s)", inst, why));
        }
    }

    // ---- player position ------------------------------------------------------------------------------------------------

    public double[] playerPos() {
        return playerPos == null ? null : playerPos.clone();
    }

    public void setPlayerPos(double[] p) {
        if (p != null && (playerPos == null || p[0] != playerPos[0] || p[1] != playerPos[1])) {
            playerMovedAt = now();
        }
        playerPos = p == null ? null : p.clone();
    }

    public double playerMovedAt() {
        return playerMovedAt;
    }

    public int playerDir() {
        return playerDir;
    }

    void setPlayerDir(int d) {
        playerDir = d;
    }

    double[] playerTrack() {
        return playerTrack;
    }

    void setPlayerTrack(double[] t) {
        playerTrack = t;
    }

    int[] posture() {
        return posture;
    }

    void setPosture(int[] p) {
        posture = p;
    }

    // ---- dialog / misc state -------------------------------------------------------------------------------------------

    public Long dialogNpc() {
        return dialogNpc;
    }

    void setDialogNpc(Long npc) {
        dialogNpc = npc;
    }

    Dialog dialog() {
        return dialog;
    }

    void setDialog(Dialog d) {
        dialog = d;
    }

    Transport transport() {
        return transport;
    }

    void setTransport(Transport t) {
        transport = t;
    }

    /** observed / model ratios of the client's own Dd hits (server area damage calibration). */
    List<Double> ddCalibration() {
        return ddCalibration;
    }

    private boolean postBoxOpened;

    /** the post box window exists on the client once PdOnOpenPostBox went out in this connection. */
    void setPostBoxOpened() {
        postBoxOpened = true;
    }

    boolean postBoxOpened() {
        return postBoxOpened;
    }

    int nextHealSeq() {
        healSeq = healSeq % 250 + 1;
        return healSeq;
    }

    boolean regenStarted() {
        return regenStarted;
    }

    void setRegenStarted() {
        regenStarted = true;
    }

    boolean rebirthUsesSent() {
        return rebirthUsesSent;
    }

    void setRebirthUsesSent() {
        rebirthUsesSent = true;
    }

    boolean vehicleSync() {
        return vehicleSync;
    }

    void setVehicleSync(boolean b) {
        vehicleSync = b;
    }

    double desyncAt() {
        return desyncAt;
    }

    void setDesyncAt(double t) {
        desyncAt = t;
    }

    boolean zoneBuffsInMoveZone() {
        return zoneBuffsInMoveZone;
    }

    // ---- components -------------------------------------------------------------------------------------------------------

    NpcWalkers npcWalkers() {
        return npcWalkers;
    }

    MonsterScripts monsterScripts() {
        return monsterScripts;
    }

    MonsterBrains brains() {
        return brains;
    }

    public Minions minions() {
        return minions;
    }

    Guardians guardians() {
        return guardians;
    }

    Pets pets() {
        return pets;
    }

    LinkedBuffs linkedBuffs() {
        return linkedBuffs;
    }

    public MonsterAi monsters() {
        return monsters;
    }

    public Buffs buffs() {
        return buffs;
    }

    public Regions regions() {
        return regions;
    }

    public Reactors reactors() {
        return reactors;
    }

    public Vitals vitals() {
        return vitals;
    }

    public Loot loot() {
        return loot;
    }

    public Dungeons dungeons() {
        return dungeons;
    }

    /** 시련의 탑 runs (WORK.md 4.108). */
    public Towers towers() {
        return towers;
    }

    public Invasions invasions() {
        return invasions;
    }

    public Rooms rooms() {
        return rooms;
    }

    public Planets planets() {
        return planets;
    }

    /**
     * T3 (K exe, 132 B PdChaMoveZone): the active buffs ride inside the zone change, after the player id -
     * [u32 n][n x (serial, buff, 9 B 0, u8 stacks, u32 tick = field2, vint elapsed ms, 5 B 0)] instead of u32 0, so the client
     * creates the character with them (no OFF / ON flicker). The ride element in this list is a localhost extension
     * (T3 had none). --zone-buffs ack = T1 form (sent after the ack instead).
     */
    private byte[] withBuffs(byte[] body) {
        zoneBuffsInMoveZone = false;
        if (!options().zoneBuffsInMoveZone() || body.length < 48 || body[32] != 0 || body[33] != 0 || body[34] != 0 || body[35] != 0
                || player().isDead()) {
            return body;
        }
        var els = buffs.zoneElements();
        if (els.isEmpty()) {
            return body;
        }
        PacketWriter w = new PacketWriter(body.length + 32 * els.size()).bytes(Arrays.copyOfRange(body, 0, 32)).u32(els.size());
        byte[] tick = Arrays.copyOfRange(body, 24, 28);
        for (long[] e : els) {
            w.u32(e[0]).u32(e[1]).zeros(9).u8((int) Math.min(e[3], 0xff)).bytes(tick).vint((int) e[2]).zeros(5);
        }
        w.bytes(Arrays.copyOfRange(body, 36, body.length));
        zoneBuffsInMoveZone = true;
        log("PdChaMoveZone +" + els.size() + " buff/ride entries (T3 132 B form)");
        return w.toBytes();
    }

    /** the connection ended: the character is saved when it was in the game. */
    public void closed(ConnectionRole role) {
        ctx.clearGameConnection(this);
        if (role == ConnectionRole.GAME) {
            save("game connection closed");
        }
    }
}
