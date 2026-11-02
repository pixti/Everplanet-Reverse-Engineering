package dev.everplanet.server.game;

import dev.everplanet.server.collision.ChiFormats;
import dev.everplanet.server.collision.ModelLibrary;
import dev.everplanet.server.collision.ServerCollision;
import dev.everplanet.server.collision.WallBuilder;
import dev.everplanet.server.combat.ClientHitFunction;
import dev.everplanet.server.config.ServerConfig;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.Lazy;
import dev.everplanet.server.dungeon.DungeonData;
import dev.everplanet.server.fixture.CapturedPairs;
import dev.everplanet.server.fixture.CaptureFixture;
import dev.everplanet.server.fixture.T1LoginProfile;
import dev.everplanet.server.npc.NpcData;
import dev.everplanet.server.planet.PlanetData;
import dev.everplanet.server.quest.QuestData;
import dev.everplanet.server.reactor.ReactorMachine;
import dev.everplanet.server.world.AtlasData;
import dev.everplanet.server.world.Collision;
import dev.everplanet.server.world.MapEntry;
import dev.everplanet.server.world.Navigation;
import dev.everplanet.server.world.NpcPaths;
import dev.everplanet.server.world.SpawnRule;
import dev.everplanet.server.world.World;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import java.util.random.RandomGenerator;

/**
 * The long-lived services of one server process: game data, the world, capture fixtures and the rule objects built on
 * them. Created once at start-up and shared read-mostly by every connection.
 */
public final class GameServices {

    private static final Logger LOG = Logger.getLogger(GameServices.class.getName());

    private final GameData data;
    private final T1LoginProfile loginProfile;
    private final World world;
    private final Navigation navigation;
    private final MapEntry mapEntry;
    private final NpcData npcs;
    private final QuestData quests;
    private final CapturedPairs pairs;
    private final DungeonData dungeons;
    private final dev.everplanet.server.dungeon.TowerData towers;
    private final PlanetData planets;
    private final AtlasData atlas;
    private final Lazy<Map<Long, List<ReactorMachine.State>>> reactorMachines;
    private final Lazy<WanderModel> wander;
    private final Collision collision;
    private final ClientHitFunction clientHit;
    private final NpcPaths npcPaths;
    private final dev.everplanet.server.world.MoveGrids moveGrids;

    public GameServices(ServerConfig config, RandomGenerator rng) throws IOException {
        DataRoot root = new DataRoot(config.referenceRoot());
        this.data = new GameData(root, config.game().bagSize(), config.game().monsterRanks());
        this.loginProfile = new T1LoginProfile(CaptureFixture.load(config.loginFixture()), config.pin2());
        var snaps = data.snapshots();
        this.world = new World(data.worldData(), rng, config.game().spawnRoll() ? SpawnRule.ROLL : SpawnRule.ONE, snaps.monsterSlots(),
                snaps.capturedMonsters());
        this.navigation = new Navigation(root, world, snaps, config.game().uncapturedMaps());
        this.mapEntry = new MapEntry(world, snaps, data.monsters(), config.game().uncapturedMaps());
        this.mapEntry.hideNpcs(() -> data.contentKr().npcs());
        this.npcs = new NpcData(root, world, snaps);
        this.quests = new QuestData(root);
        this.pairs = CapturedPairs.load(root);
        this.dungeons = new DungeonData(root);
        this.towers = new dev.everplanet.server.dungeon.TowerData(root);
        this.planets = new PlanetData(root);
        this.atlas = new AtlasData(root);
        this.reactorMachines = Lazy.of(() -> {
            int[] failed = {0};
            Map<Long, List<ReactorMachine.State>> m = ReactorMachine.parseAll(data.worldData().reactorTable(), failed);
            LOG.info("ReactorTable b7: " + m.size() + " machines parsed, " + failed[0] + " rows not parsed");
            return m;
        });
        this.wander = Lazy.of(() -> WanderModel.load(root));
        this.npcPaths = new NpcPaths(m -> mapFile(root, m));
        this.moveGrids = new dev.everplanet.server.world.MoveGrids(root);
        ChiFormats chi = chiFormats(root);
        this.collision = chi == null ? Collision.NONE : collision(root, chi, config.game().monsterCollision());
        this.clientHit = chi == null ? null : new ClientHitFunction(chi::keystream);
    }

    /** the client's file cipher / roll tables (tools/chi_keytab.bin of the reference), or null when absent. */
    private static ChiFormats chiFormats(DataRoot root) {
        Path keys = root.resolve("tools/chi_keytab.bin");
        if (!Files.isRegularFile(keys)) {
            LOG.warning("client key table " + keys + " not found: collision off, monster hits by the formula model");
            return null;
        }
        try {
            return ChiFormats.load(keys);
        } catch (IOException e) {
            LOG.warning("client key table: " + e.getMessage() + " - collision off, monster hits by the formula model");
            return null;
        }
    }

    /**
     * the server collision world (Python reference --no-monster-collision); without the client key table or the models
     * the server runs without collision, like the reference without numpy.
     */
    private Collision collision(DataRoot root, ChiFormats formats, boolean monsters) {
        WallBuilder builder = new WallBuilder(new ModelLibrary(root.resolve("extracted/official"), formats));
        return new ServerCollision(m -> mapFile(root, m), builder, monsters);
    }

    /** the K map file of a map (map catalog sources.K_map_file), or null. */
    private Path mapFile(DataRoot root, long mapId) {
        var row = data.worldData().catalog().row(mapId);
        String f = row == null ? null : row.path("sources").path("K_map_file").asText(null);
        return f == null ? null : root.resolve(f);
    }

    /** patrol routes of path NPCs. */
    public NpcPaths npcPaths() {
        return npcPaths;
    }

    /** the K client monster movement grids (WORK.md 4.109). */
    public dev.everplanet.server.world.MoveGrids moveGrids() {
        return moveGrids;
    }

    /** the original client hit function (null without the client tables: the formula model is used). */
    public ClientHitFunction clientHit() {
        return clientHit;
    }

    /** the shared collision world of every map (monster moves, reactor gates, player step checks). */
    public Collision collision() {
        return collision;
    }

    public GameData data() {
        return data;
    }

    public T1LoginProfile loginProfile() {
        return loginProfile;
    }

    public World world() {
        return world;
    }

    public Navigation navigation() {
        return navigation;
    }

    public MapEntry mapEntry() {
        return mapEntry;
    }

    public NpcData npcs() {
        return npcs;
    }

    public QuestData quests() {
        return quests;
    }

    public CapturedPairs pairs() {
        return pairs;
    }

    /** 시련의 탑 (DunTowerTable, WORK.md 4.108). */
    public dev.everplanet.server.dungeon.TowerData towers() {
        return towers;
    }

    public DungeonData dungeons() {
        return dungeons;
    }

    public PlanetData planets() {
        return planets;
    }

    public AtlasData atlas() {
        return atlas;
    }

    /** the state machine of a reactor, or null (row not parsed / unknown). */
    public List<ReactorMachine.State> reactorMachine(long reactorId) {
        return reactorMachines.get().get(reactorId);
    }

    public WanderModel wander() {
        return wander.get();
    }
}
