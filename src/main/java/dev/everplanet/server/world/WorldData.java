package dev.everplanet.server.world;

import com.fasterxml.jackson.databind.JsonNode;
import dev.everplanet.server.combat.CombatData;
import dev.everplanet.server.data.DataRoot;
import dev.everplanet.server.data.DttbTable;
import dev.everplanet.server.data.Json;
import dev.everplanet.server.data.Lazy;

/**
 * Game data the world state needs: the map catalog, monster combat data, Korean NpcTable names, ReactorTable,
 * RegionTable / EventSpaceTable / BreakableTable (Python reference world_state.py table helpers).
 */
public final class WorldData {

    private final MapCatalog catalog;
    private final CombatData combat;
    private final Lazy<DttbTable> npcTable;
    private final Lazy<DttbTable> reactorTable;
    private final Lazy<DttbTable> regionTable;
    private final Lazy<DttbTable> eventSpaceTable;
    private final Lazy<DttbTable> breakableTable;
    private final boolean spawnRanks;
    private final Lazy<FunEventData> funEvents;

    public WorldData(DataRoot root, CombatData combat, boolean spawnRanks) {
        this.catalog = new MapCatalog(root);
        this.combat = combat;
        this.spawnRanks = spawnRanks;
        this.npcTable = Lazy.of(() -> root.kTable("NpcTable"));
        this.reactorTable = Lazy.of(() -> root.kTable("ReactorTable"));
        this.regionTable = Lazy.of(() -> root.kTable("RegionTable"));
        this.eventSpaceTable = Lazy.of(() -> root.kTable("EventSpaceTable"));
        this.breakableTable = Lazy.of(() -> root.kTable("BreakableTable"));
        this.funEvents = Lazy.of(() -> FunEventData.load(root));
    }

    /** the always-on fun events (FunEventTableLocal, WORK.md 4.106). */
    public FunEventData funEvents() {
        return funEvents.get();
    }

    public MapCatalog catalog() {
        return catalog;
    }

    public CombatData combat() {
        return combat;
    }

    /** world-rolled monsters roll veteran / chief ranks (--monster-ranks). */
    public boolean spawnRanks() {
        return spawnRanks;
    }

    /** NpcTable b0 name (Korean), or null. */
    public String npcName(long npcId) {
        JsonNode v = npcTable.get().field(npcId, "b0");
        return v == null ? null : v.asText();
    }

    public DttbTable npcTable() {
        return npcTable.get();
    }

    public DttbTable reactorTable() {
        return reactorTable.get();
    }

    /** ReactorTable b3 = isStationary (the PdReactorAppear ordinal counts these). */
    boolean reactorStationary(long reactorId) {
        return Json.intOr(reactorTable.get().field(reactorId, "b3"), 0) == 1;
    }

    public String reactorName(long reactorId) {
        JsonNode v = reactorTable.get().field(reactorId, "b0");
        return v == null ? null : v.asText();
    }

    public JsonNode regionRow(long regionId) {
        return regionTable.get().row(regionId);
    }

    public JsonNode eventSpaceRow(long spaceId) {
        return eventSpaceTable.get().row(spaceId);
    }

    public JsonNode breakableRow(long id) {
        return breakableTable.get().row(id);
    }
}
