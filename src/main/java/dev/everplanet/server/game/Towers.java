package dev.everplanet.server.game;

import dev.everplanet.server.dungeon.TowerData;
import dev.everplanet.server.monster.LiveMonster;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.StatArchive;
import dev.everplanet.server.world.MapFile;
import dev.everplanet.server.world.MapIds;
import dev.everplanet.server.world.MapState;
import dev.everplanet.server.world.WorldMessages;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 시련의 탑 runs (WORK.md 4.108; K static analysis + DunTowerTable, no capture - the flow is a GUESS built on the K messages).
 * <pre>
 * start         the layer 1 NPC 4081004 '검은 코어의 그림자' dialog runs PiTriggerEvent [3] (NpcTable b11 'run1')
 * each layer    PdDunTowerNotifyGetReady [] (K 0x7b5d00 'towerStart' window) - 3 s - the layer's monsters at their regions,
 *               PdDunTowerMissionProgressOnUpdate [cnt killed][cnt total] (0x7b0100 -> 'Dungeon.allMonsterHunt : %d/%d'),
 *               PdDunTowerStopWatchStart [u32 play time ms] (0x7b5b60)
 * all killed    PdDunTowerStopWatchStop [u32 ms used] (0x7b5c20), the layer rewards rolled, then after autoTransferTime (or 5 s)
 *               PdChaMoveZone to i38:L(n+1)V1; after layer 25 / at the time limit: the result
 * result        PdDunTowerResult [wstr name][u32 floors cleared][u32 total ms][u32 times fainted][u32 n][n x item record]
 *               (reader 0x616520, window 0xa349a0: 'resultHeight_d' / 'resultTime_ddd' / 'resultBeatenCount_d' / items)
 * reward        PqGetSpecialDungeonReward [] -> PrGetSpecialDungeonReward [u32 code][archive with the items] (0x7b0ae0)
 * exit          PuExitSpecialDungeon [] -> back to the entrance map (n8:1)
 * </pre>
 * Deaths in the tower cost neither EXP nor durability ('noPenaltyInTowerDungeon').
 */
public final class Towers {

    static final int TRIGGER_TOWER_START = 3;
    private static final double GET_READY_S = 3.0;
    private static final long DEFAULT_TRANSFER_MS = 5000;
    private static final long MONSTER_BASE = 0x50E00000L;

    private final GameSession s;
    private TowerData.Tower tower;
    private int layer;
    private boolean fighting;
    private final Set<Long> alive = new HashSet<>();
    private int total;
    private long runStart;
    private long layerStart;
    private int cleared;
    private int faints;
    private final List<Long> pending = new ArrayList<>();
    private boolean resultSent;
    private boolean rewarded;
    private int gen;
    private long nextInst = MONSTER_BASE;

    Towers(GameSession s) {
        this.s = s;
    }

    private TowerData.Tower towerOf(Long map) {
        if (map == null || !MapIds.isDungeon(map)) {
            return null;
        }
        return s.services().towers().tower(MapIds.dungeonParts(map)[0]);
    }

    /** true inside a tower map (death without penalty). */
    boolean inTower() {
        return towerOf(s.curMap()) != null;
    }

    /** PiTriggerEvent from a script: [3] in a tower starts the run at layer 1. */
    void trigger(long event) {
        TowerData.Tower t = towerOf(s.curMap());
        if (event != TRIGGER_TOWER_START || t == null) {
            s.log("PiTriggerEvent " + event + ": " + (t == null ? "not in a tower" : "unknown event") + " - nothing");
            return;
        }
        if (tower != null && !resultSent) {
            s.log("PiTriggerEvent 3: the tower run is already going (layer " + layer + ")");
            return;
        }
        tower = t;
        layer = MapIds.dungeonParts(s.curMap())[1];
        cleared = layer - 1;
        faints = 0;
        pending.clear();
        resultSent = false;
        rewarded = false;
        runStart = System.currentTimeMillis();
        beginLayer();
    }

    /** zone ack in a tower map: a run going on continues with this layer. */
    void zoneAck(long m) {
        TowerData.Tower t = towerOf(m);
        if (t == null) {
            if (tower != null) {
                s.log("tower run ended by leaving the tower");
            }
            tower = null;
            fighting = false;
            alive.clear();
            return;
        }
        if (tower != null && !resultSent && !fighting) {
            int l = MapIds.dungeonParts(m)[1];
            if (l == layer) {
                beginLayer();
            }
        }
    }

    private void beginLayer() {
        TowerData.Layer ld = tower.layer(layer);
        if (ld == null) {
            result();
            return;
        }
        int g = ++gen;
        int zg = s.zoneGen();
        s.send("PdDunTowerNotifyGetReady", PacketWriter.message("PdDunTowerNotifyGetReady").toBytes(), "gen(tower " + tower.id() + " layer " + layer + " get ready)");
        s.after(GET_READY_S, () -> {
            if (g != gen || !s.atZone(zg)) {
                return;
            }
            spawnLayer(ld);
            layerStart = System.currentTimeMillis();
            fighting = true;
            progress();
            s.send("PdDunTowerStopWatchStart", PacketWriter.message("PdDunTowerStopWatchStart").u32(ld.playTimeMs()).toBytes(),
                    "gen(tower layer " + layer + ": " + total + " monsters, " + ld.playTimeMs() / 1000 + " s)");
            s.after(ld.playTimeMs() / 1000.0, () -> {
                if (g == gen && fighting && s.atZone(zg)) {
                    fighting = false;
                    stopWatch();
                    s.log("tower layer " + layer + ": time over");
                    result();
                }
            });
        });
    }

    private void spawnLayer(TowerData.Layer ld) {
        alive.clear();
        MapState ms = s.services().world().map(s.curMap());
        List<MapFile.Region> regions = ms == null ? List.of() : ms.regions();
        int k = 0;
        for (TowerData.Spawn sp : ld.spawns()) {
            double[] at = null;
            for (MapFile.Region r : regions) {
                if (r.region() == sp.region()) {
                    at = new double[] {r.pos()[0] * 4, r.pos()[1] * 4};
                    break;
                }
            }
            if (at == null) {
                double[] p = s.playerPos();
                at = p == null ? new double[] {400, 400} : new double[] {p[0] + 40 * Math.cos(k), p[1] + 40 * Math.sin(k)};
            }
            int rank = sp.rankNumber();
            Integer hp = s.data().combat().monsterMaxHp(sp.monster(), sp.level(), rank);
            if (hp == null || hp <= 0) {
                s.log("tower monster " + sp.monster() + " L" + sp.level() + ": no HP formula - left out");
                continue;
            }
            long inst = nextInst++;
            int x = (int) at[0] + (k % 3) * 4 - 4;
            int y = (int) at[1] + (k / 3 % 3) * 4 - 4;
            var cat = s.data().monsters();
            LiveMonster mon = new LiveMonster(inst, sp.monster(), sp.level(), null, hp, null, new double[] {x, y}, new double[] {x, y}, null,
                    cat.walk(sp.monster()), cat.run(sp.monster()), true, false);
            s.zoneMonsters().put(inst, mon);
            s.send("PcMonsterAppear", WorldMessages.monsterAppear(inst, sp.monster(), sp.level(), hp, x, y, rank),
                    String.format("gen(tower monster 0x%08X %d L%d %s region %d)", inst, sp.monster(), sp.level(), sp.rank(), sp.region()));
            alive.add(inst);
            k++;
        }
        total = alive.size();
    }

    private void progress() {
        s.send("PdDunTowerMissionProgressOnUpdate", PacketWriter.message("PdDunTowerMissionProgressOnUpdate").u32(total - alive.size()).u32(total).toBytes(),
                "gen(tower layer " + layer + " " + (total - alive.size()) + "/" + total + ")");
    }

    private void stopWatch() {
        long used = Math.max(0, System.currentTimeMillis() - layerStart);
        s.send("PdDunTowerStopWatchStop", PacketWriter.message("PdDunTowerStopWatchStop").u32(used).toBytes(), "gen(tower layer " + layer + " stop watch " + used + " ms)");
    }

    /** a monster died (Loot.onKill). */
    void onKill(LiveMonster m) {
        if (!fighting || !alive.remove(m.inst)) {
            return;
        }
        progress();
        if (!alive.isEmpty()) {
            return;
        }
        fighting = false;
        gen++;
        stopWatch();
        cleared = layer;
        TowerData.Layer ld = tower.layer(layer);
        for (TowerData.Reward r : ld.rewards()) {
            for (TowerData.RewardItem it : r.items()) {
                if (s.rng().nextDouble() < it.pb()) {
                    pending.add(it.item());
                }
            }
        }
        if (layer >= tower.layers().size()) {
            result();
            return;
        }
        long wait = ld.autoTransferMs() > 0 ? ld.autoTransferMs() : DEFAULT_TRANSFER_MS;
        int zg = s.zoneGen();
        int nextLayer = layer + 1;
        s.after(wait / 1000.0, () -> {
            if (!s.atZone(zg) || tower == null) {
                return;
            }
            Long mid = s.services().world().mapByKey("i" + tower.id() + ":L" + nextLayer + "V1");
            if (mid == null) {
                s.log("tower layer " + nextLayer + ": no map i" + tower.id() + ":L" + nextLayer + "V1 - result");
                result();
                return;
            }
            layer = nextLayer;
            s.dungeons().enterMap(mid, tower.id(), "tower layer " + nextLayer, null, true, null);
        });
    }

    /** a death in the tower: counted for the result, no penalty. */
    void onDeath() {
        faints++;
    }

    private void result() {
        if (resultSent || tower == null) {
            return;
        }
        resultSent = true;
        fighting = false;
        long ms = Math.max(0, System.currentTimeMillis() - runStart);
        List<Long> items = owed();
        PacketWriter w = PacketWriter.message("PdDunTowerResult").wstr(s.player().name()).u32(cleared).u32(ms).u32(faints).u32(items.size());
        for (long it : items) {
            w.bytes(dev.everplanet.server.item.ItemRecord.create(it, 1, s.data().items().maxDurability(it)));
        }
        s.send("PdDunTowerResult", w.toBytes(), "gen(tower result: " + cleared + " floors, " + ms + " ms, " + faints + " faints, items " + items + ")");
    }

    /** what a reward request gives now: the items earlier full bags could not take, then those of the finished run. */
    private List<Long> owed() {
        List<Long> items = new ArrayList<>(s.player().towerRewards());
        if (resultSent && !rewarded) {
            items.addAll(pending);
        }
        return items;
    }

    /** PqGetSpecialDungeonReward: the result items into the bags (once), with what earlier requests could not give. */
    void reward() {
        List<Long> items = owed();
        if (items.isEmpty() && (!resultSent || rewarded)) {
            s.send("PrGetSpecialDungeonReward", PacketWriter.message("PrGetSpecialDungeonReward").u32(1).zeros(16).toBytes(),
                    "gen(special dungeon reward refused: " + (resultSent ? "taken already" : "no result") + ")");
            return;
        }
        List<byte[]> ents = new ArrayList<>();
        List<Long> given = new ArrayList<>();
        List<Long> kept = new ArrayList<>();
        for (long it : items) {
            var added = s.player().inventory().add(it, 1);
            ents.addAll(added.entries());
            (added.added() > 0 ? given : kept).add(it);
        }
        // an item the full bags could not take is kept in the save for a later request, also after a relog or a new run
        // (server invariant - a full bag must not lose items). The answer form is unchanged.
        if (resultSent) {
            rewarded = true;
            pending.clear();
        }
        s.player().setTowerRewards(kept);
        s.send("PrGetSpecialDungeonReward", StatArchive.inventoryBlock(PacketWriter.message("PrGetSpecialDungeonReward").u32(0), ents, null).toBytes(),
                "gen(tower reward " + given + (kept.isEmpty() ? "" : ", bags full - kept for a later request: " + kept) + ")");
        s.save("tower reward");
    }

    /** PuExitSpecialDungeon: back to the entrance map. */
    void exit() {
        TowerData.Tower t = tower != null ? tower : towerOf(s.curMap());
        Integer back = t == null ? null : MapIds.targetMapNumeric(t.entrance());
        if (back == null) {
            s.log("PuExitSpecialDungeon: not in a tower - nothing");
            return;
        }
        new GameAdmin(s).warp(back.longValue(), null, t.entrance());
    }
}
