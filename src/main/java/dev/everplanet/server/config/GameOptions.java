package dev.everplanet.server.config;

import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Game behaviour options - the same names and defaults as the Python reference's command line (ep_server.py), with the
 * defaults of its run script (RunEverPlanetServer.bat: map snapshots, uncaptured maps on). Options that choose between
 * an observed original form and a localhost guess are documented where they are used (A/B tests on the client).
 *
 * <p>Immutable; {@link Builder} fills it while parsing.
 */
public record GameOptions(
        boolean entryBatch, boolean uncapturedMaps, int bagSize, Path saveDir, boolean save, double autosaveSeconds,
        boolean spawnRoll, boolean monsterRanks, boolean monsterMove, boolean monsterAttack, boolean drops, boolean killExp,
        boolean durabilityLoss, double durabilityLossScale, Double aggroRange, Integer aggroMax, boolean packAggro,
        Integer aggroLevelGap, Double aggroLowRange, Double leashRange, boolean zoneBuffsInMoveZone, boolean planetBuffOnEntry,
        boolean nextBuff, boolean fp, boolean originalDamageModel, String reactorAuto, boolean regionDotRecord, boolean healRecord,
        boolean skillCastAtCaster, boolean homingChase, boolean chaseCollision, Integer startMap, boolean npcDialog,
        boolean reactorEngine, boolean portalGeneral, Long seed, Path importSaves, boolean monsterCollision, boolean playerCollisionLog, int adminPort, boolean idleMoveTo, String logDir,
        boolean luaAi) {

    public static GameOptions defaults() {
        return new Builder().build();
    }

    /** mutable companion; field defaults = the reference's defaults. */
    public static final class Builder {
        public boolean entryBatch = true;
        public boolean uncapturedMaps = true;
        public int bagSize = 48;
        public Path saveDir = Path.of("saves");
        public boolean save = true;
        public double autosaveSeconds = 5.0;
        public boolean spawnRoll = true;
        public boolean monsterRanks = true;
        public boolean monsterMove = true;
        public boolean monsterAttack = true;
        public boolean drops = true;
        public boolean killExp = true;
        public boolean durabilityLoss = true;
        public double durabilityLossScale = 1.0;
        public Double aggroRange;
        public Integer aggroMax;
        public boolean packAggro = true;
        public Integer aggroLevelGap;
        public Double aggroLowRange;
        public Double leashRange;
        public boolean zoneBuffsInMoveZone = true;
        public boolean planetBuffOnEntry;
        public boolean nextBuff = true;
        public boolean fp = true;
        public boolean originalDamageModel = true;
        public String reactorAuto = "safe";
        public boolean regionDotRecord = true;
        public boolean healRecord = true;
        public boolean skillCastAtCaster;
        public boolean homingChase = true;
        public boolean chaseCollision;
        public Integer startMap;
        public boolean npcDialog = true;
        public boolean reactorEngine = true;
        public boolean portalGeneral = true;
        public Long seed;
        public Path importSaves;
        public boolean monsterCollision = true;
        public boolean playerCollisionLog = true;
        public int adminPort = 3399;
        public boolean idleMoveTo = false;
        /** server log folder; null = {@code <reference root>/logs/java-server}, "off" = console only. */
        public String logDir;
        /** boss AI scripts (MonsterTable b31 makeDecision) - off = the plain attack rotation for every monster. */
        public boolean luaAi = true;

        public GameOptions build() {
            return new GameOptions(entryBatch, uncapturedMaps, bagSize, saveDir, save, autosaveSeconds, spawnRoll, monsterRanks,
                    monsterMove, monsterAttack, drops, killExp, durabilityLoss, durabilityLossScale, aggroRange, aggroMax, packAggro,
                    aggroLevelGap, aggroLowRange, leashRange, zoneBuffsInMoveZone, planetBuffOnEntry, nextBuff, fp, originalDamageModel,
                    reactorAuto, regionDotRecord, healRecord, skillCastAtCaster, homingChase, chaseCollision, startMap, npcDialog,
                    reactorEngine, portalGeneral, seed, importSaves, monsterCollision, playerCollisionLog, adminPort, idleMoveTo, logDir,
                    luaAi);
        }

        private static boolean onOff(String v, String on, String off) {
            String s = v.toLowerCase(Locale.ROOT);
            if (s.equals(on)) {
                return true;
            }
            if (s.equals(off)) {
                return false;
            }
            throw new IllegalArgumentException("expected " + on + " or " + off + ", got " + v);
        }

        /** options with a value: {@code --name value}. */
        private static final Map<String, BiConsumer<Builder, String>> VALUED = Map.ofEntries(
                Map.entry("--entry-batch", (b, v) -> b.entryBatch = onOff(v, "zone", "none")),
                Map.entry("--bag-size", (b, v) -> b.bagSize = Integer.parseInt(v)),
                Map.entry("--save-dir", (b, v) -> b.saveDir = Path.of(v)),
                Map.entry("--autosave-s", (b, v) -> b.autosaveSeconds = Double.parseDouble(v)),
                Map.entry("--spawn-rule", (b, v) -> b.spawnRoll = onOff(v, "roll", "one")),
                Map.entry("--monster-ranks", (b, v) -> b.monsterRanks = onOff(v, "on", "off")),
                Map.entry("--durability-loss", (b, v) -> b.durabilityLoss = onOff(v, "gameconst", "off")),
                Map.entry("--durability-loss-scale", (b, v) -> b.durabilityLossScale = Double.parseDouble(v)),
                Map.entry("--aggro-range", (b, v) -> b.aggroRange = Double.parseDouble(v)),
                Map.entry("--aggro-max", (b, v) -> b.aggroMax = Integer.parseInt(v)),
                Map.entry("--pack-aggro", (b, v) -> b.packAggro = onOff(v, "on", "off")),
                Map.entry("--lua-ai", (b, v) -> b.luaAi = onOff(v, "on", "off")),
                Map.entry("--aggro-level-gap", (b, v) -> b.aggroLevelGap = Integer.parseInt(v)),
                Map.entry("--aggro-low-range", (b, v) -> b.aggroLowRange = Double.parseDouble(v)),
                Map.entry("--leash-range", (b, v) -> b.leashRange = Double.parseDouble(v)),
                Map.entry("--zone-buffs", (b, v) -> b.zoneBuffsInMoveZone = onOff(v, "movezone", "ack")),
                Map.entry("--planet-buff", (b, v) -> b.planetBuffOnEntry = onOff(v, "entry", "spring")),
                Map.entry("--next-buff", (b, v) -> b.nextBuff = onOff(v, "on", "off")),
                Map.entry("--fp", (b, v) -> b.fp = onOff(v, "on", "off")),
                Map.entry("--damage-model", (b, v) -> b.originalDamageModel = onOff(v, "original", "t1fit")),
                Map.entry("--reactor-auto", (b, v) -> {
                    if (!v.equals("safe") && !v.equals("all") && !v.equals("off")) {
                        throw new IllegalArgumentException("--reactor-auto safe|all|off");
                    }
                    b.reactorAuto = v;
                }),
                Map.entry("--region-dot-record", (b, v) -> b.regionDotRecord = onOff(v, "on", "off")),
                Map.entry("--heal-record", (b, v) -> b.healRecord = onOff(v, "on", "off")),
                Map.entry("--skillcast-pos", (b, v) -> b.skillCastAtCaster = onOff(v, "caster", "zero")),
                Map.entry("--chase-model", (b, v) -> b.homingChase = onOff(v, "homing", "segment")),
                Map.entry("--chase-collision", (b, v) -> b.chaseCollision = onOff(v, "on", "off")),
                Map.entry("--player-collision", (b, v) -> b.playerCollisionLog = onOff(v, "log", "off")),
                Map.entry("--admin-port", (b, v) -> b.adminPort = Integer.parseInt(v)),
                Map.entry("--idle-move", (b, v) -> b.idleMoveTo = onOff(v, "moveto", "idlepath")),
                Map.entry("--log-dir", (b, v) -> b.logDir = v),
                Map.entry("--start-map", (b, v) -> b.startMap = Integer.parseInt(v)),
                Map.entry("--seed", (b, v) -> b.seed = Long.parseLong(v)),
                Map.entry("--import-saves", (b, v) -> b.importSaves = Path.of(v)));

        /** flag options without a value. */
        private static final Map<String, Consumer<Builder>> FLAGS = Map.ofEntries(
                Map.entry("--uncaptured-maps", b -> b.uncapturedMaps = true),
                Map.entry("--captured-maps-only", b -> b.uncapturedMaps = false),
                Map.entry("--no-save", b -> b.save = false),
                Map.entry("--no-monster-move", b -> b.monsterMove = false),
                Map.entry("--no-monster-attack", b -> b.monsterAttack = false),
                Map.entry("--no-monster-collision", b -> b.monsterCollision = false),
                Map.entry("--no-drops", b -> b.drops = false),
                Map.entry("--no-kill-exp", b -> b.killExp = false),
                Map.entry("--no-npc-dialog", b -> b.npcDialog = false),
                Map.entry("--no-reactor-engine", b -> b.reactorEngine = false),
                Map.entry("--no-portal-general", b -> b.portalGeneral = false));

        /** the game options for the usage text: valued options with "V", flags alone, sorted. */
        public static String optionList() {
            TreeSet<String> all = new TreeSet<>();
            VALUED.keySet().forEach(k -> all.add(k + " V"));
            all.addAll(FLAGS.keySet());
            return String.join(" ", all);
        }

        /** applies one option; returns how many arguments it used (0 = not a game option). */
        public int apply(String[] args, int i) {
            String key = args[i];
            if (FLAGS.containsKey(key)) {
                FLAGS.get(key).accept(this);
                return 1;
            }
            BiConsumer<Builder, String> v = VALUED.get(key);
            if (v == null) {
                return 0;
            }
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException("missing value for " + key);
            }
            v.accept(this, args[i + 1]);
            return 2;
        }
    }
}
