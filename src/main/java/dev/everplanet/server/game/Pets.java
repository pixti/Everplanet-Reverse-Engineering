package dev.everplanet.server.game;

import dev.everplanet.server.character.Buddymons;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.item.ItemRecord;
import dev.everplanet.server.item.PetData;
import dev.everplanet.server.protocol.GameMessages;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.StatArchive;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;

/**
 * The 버디몬 of one session (WORK.md 4.99): the summoned pet's world object, the PetDb timers and the archive blocks.
 * Never captured for the own player - T3 has PcPetAppear / PdPetSayOneself only. GUESSES (marked) follow PetDb's comments:
 * <pre>
 * PetTimer1 (257 s)  summoned pet: 포만감 -1 (GUESS), 생명력 -param3 below param1 포만감, -param4 at 0; 생명력 0 -> 기절 + 소환 해제
 * PetTimer2 (40 s)   부화기 영양도 -param3 while hatching (hatching stops at 0); pets not summoned HP +param5 %
 * PetTimer3 (72 s)   summoned 친밀도 +param1, the others +param2 (-1), 0 .. 100
 * HunterGrow         the summoned pet gets xpGainRatio (0.9) of the owner's kill EXP up to limitLevel; the level table is the
 *                    characters' (GUESS)
 * </pre>
 */
public final class Pets {

    static final int MAX_STAT = 100;

    private final GameSession s;
    private long inst;
    private final List<Long> buffs = new ArrayList<>();
    private ScheduledFuture<?> life;
    private ScheduledFuture<?> egg;
    private ScheduledFuture<?> intimacy;

    Pets(GameSession s) {
        this.s = s;
    }

    private Buddymons b() {
        return s.player().buddymons();
    }

    private PetData data() {
        return s.data().pets();
    }

    static long nowS() {
        return (long) Math.floor(GameSession.wallNow());
    }

    // ---- records ------------------------------------------------------------------------------------------------------

    int maxHp(Buddymons.Pet p) {
        PetData.Pet d = data().pet(p.petId);
        Integer hp = d == null ? null : s.data().combat().monsterMaxHp(d.monster(), Math.max(1, p.level), 0);
        return hp == null || hp <= 0 ? 1 : hp;
    }

    byte[] record(int slot, Buddymons.Pet p) {
        return StatArchive.petRecord(new StatArchive.PetFields(slot, p.petId, p.hp, p.xp, p.level, p.life, p.satiety, p.intimacy, p.name, p.grade,
                p.state, StatArchive.NO_DATE, p.abilities));
    }

    List<byte[]> bagRecords() {
        List<byte[]> out = new ArrayList<>();
        b().bag().forEach((slot, p) -> out.add(record(slot, p)));
        return out;
    }

    /** brings every hatching egg up to now (nutrition used, time counted while it had nutrition). */
    void progressEggs() {
        PetData.Timer t = data().rules().egg();
        long step = Math.max(1, t.intervalMs() / 1000);
        int per = (int) Math.max(1, t.param()[2]);
        long now = nowS();
        synchronized (s.player()) {
            for (Buddymons.Hatchery h : b().hatcheries()) {
                if (h.empty() || h.state != Buddymons.EGG_HATCHING) {
                    continue;
                }
                long dt = Math.max(0, now - h.updatedS);
                long ticks = dt / step;
                long fed = h.nutrition <= 0 ? 0 : Math.min(dt, (long) Math.ceil(h.nutrition / (double) per) * step);
                h.remainS = Math.max(0, h.remainS - fed);
                h.nutrition = (int) Math.max(0, h.nutrition - ticks * per);
                h.updatedS += ticks * step;
                if (h.remainS <= 0) {
                    h.state = Buddymons.EGG_HATCHED;
                }
            }
        }
    }

    /** the hatcheries follow the 부화기 items in the bags (their serials); true when the list changed. */
    boolean syncHatcheries() {
        List<Long> serials = new ArrayList<>();
        dev.everplanet.server.item.Inventory inv = s.player().inventory();
        synchronized (s.player()) {
            for (Map.Entry<Integer, long[]> e : inv.snapshot().entrySet()) {
                Integer c = s.data().items().itemClass(e.getValue()[0]);
                Long serial = c != null && c == dev.everplanet.server.item.Inventory.ITEM_CLASS_PET_HATCHERY
                        ? ItemRecord.serialOf(inv.recordAt(e.getKey())) : null;
                if (serial != null) {
                    serials.add(serial);
                }
            }
            return b().syncHatcheries(serials);
        }
    }

    /** a 부화기 item came or went: the hatchery list again. */
    void hatcheriesChanged(String why) {
        if (syncHatcheries()) {
            s.send("PdStatArchive", block(PacketWriter.message("PdStatArchive"), null, false, true, null, s.playerId()).toBytes(),
                    "gen(hatcheries: " + why + ")");
        }
    }

    List<byte[]> hatcheryRecords() {
        syncHatcheries();
        progressEggs();
        List<byte[]> out = new ArrayList<>();
        long now = nowS();
        for (Buddymons.Hatchery h : b().hatcheries()) {
            Integer done = null;
            if (!h.empty()) {
                done = ItemRecord.packDate(LocalDateTime.now().plusSeconds(Math.max(0, h.remainS - Math.max(0, now - h.updatedS))));
            }
            out.add(StatArchive.hatcheryRecord(h.id, h.egg, h.nutrition, h.empty() ? 0 : h.state, done));
        }
        return out;
    }

    /** a pet archive: the inventory entries, then the whole bag and / or the hatcheries (null = left out). */
    PacketWriter block(PacketWriter w, List<byte[]> inv, boolean bag, boolean hatcheries, List<byte[]> ops, Long player) {
        return StatArchive.petBlock(w, inv, bag ? b().bagSize() : null, bag ? bagRecords() : null, hatcheries ? hatcheryRecords() : null, ops, player);
    }

    /** one pet changed: pet bag op 4 (update) [4][i16 slot][record] (bit 111) - the open pet window follows it (GUESS: the
     *  whole-bag form (bit 109) did not refresh an open window in the K test 2026-10-23). */
    void sendPet(int slot, Buddymons.Pet p, String why) {
        s.send("PdStatArchive", block(PacketWriter.message("PdStatArchive"), null, false, false, List.of(StatArchive.petPut(4, slot, record(slot, p))),
                s.playerId()).toBytes(), "gen(pet slot " + slot + ": " + why + ")");
    }

    void sendBag(String why) {
        s.send("PdStatArchive", block(PacketWriter.message("PdStatArchive"), null, true, false, null, s.playerId()).toBytes(), "gen(pet bag: " + why + ")");
    }

    /** login: the bag and the hatcheries of the save (nothing for a character that never had any). */
    void resend() {
        syncHatcheries();
        startTimers();                      // the 40 s tick also picks up 부화기 items that come later
        Buddymons bm = b();
        if (bm.bag().isEmpty() && bm.hatcheries().stream().allMatch(Buddymons.Hatchery::empty) && bm.bagSize() == Buddymons.BASE_BAG
                && bm.hatcheries().size() == Buddymons.BASE_HATCHERIES) {
            return;
        }
        s.send("PdStatArchive", block(PacketWriter.message("PdStatArchive"), null, true, true, null, s.playerId()).toBytes(),
                "gen(buddymons again: " + bm.bag().size() + " pets / " + bm.bagSize() + " slots, " + bm.hatcheries().size() + " hatcheries)");
        startTimers();
    }

    // ---- summon -------------------------------------------------------------------------------------------------------

    long inst() {
        return inst;
    }

    /** puts the summoned pet into the world (summon / a new map) and turns its buffs on. */
    void appear(String why) {
        Integer slot = b().summoned();
        Buddymons.Pet p = slot == null ? null : b().at(slot);
        double[] pp = s.playerPos();
        if (p == null || pp == null) {
            return;
        }
        inst = s.minions().nextInst();
        s.send("PcPetAppear", GameMessages.petAppear(inst, p.petId, s.playerId(), (int) Math.rint(pp[0]), (int) Math.rint(pp[1]), p.level, Math.max(1, p.hp),
                p.name), String.format("gen(pet 0x%08X PetTable %d '%s' L%d slot %d: %s - T3 form)", inst, p.petId, p.name, p.level, slot, why));
        buffsOn(p);
        startTimers();
    }

    /** the summoned pet leaves the world (unsummon / faint); the slot stays summoned unless {@code release}. */
    void disappear(String why, boolean release) {
        if (inst != 0) {
            s.send("PcZoRemove", GameMessages.zoRemove(inst), String.format("gen(pet 0x%08X removed: %s)", inst, why));
            inst = 0;
        }
        buffsOff(why);
        if (release) {
            b().setSummoned(null);
        }
    }

    void zoneEntered() {
        inst = 0;
        if (b().summoned() != null) {
            appear("map " + s.curMap());
        }
    }

    /** PetBuff of the grade (passive and battle, GUESS: both while summoned) and the buffSupport 특기. */
    private void buffsOn(Buddymons.Pet p) {
        buffsOff("refresh");
        PetData.Pet d = data().pet(p.petId);
        List<Long> want = new ArrayList<>();
        if (d != null && d.buffs().get(p.grade) != null) {
            for (long v : d.buffs().get(p.grade)) {
                if (v != 0) {
                    want.add(v);
                }
            }
        }
        for (long[] a : p.abilities) {
            if (a[0] == PetData.ABILITY_BUFF && a[1] != 0) {
                want.add(a[1]);
            }
        }
        for (long buff : want) {
            if (s.data().buffs().name(buff) != null) {
                s.buffs().on(buff, "pet " + p.petId);
                buffs.add(buff);
            }
        }
    }

    private void buffsOff(String why) {
        for (long buff : buffs) {
            s.buffs().off(buff, "pet: " + why);
        }
        buffs.clear();
    }

    // ---- timers -------------------------------------------------------------------------------------------------------

    private void startTimers() {
        if (life != null) {
            return;
        }
        PetData.Rules r = data().rules();
        life = s.every(r.life().intervalMs() / 1000.0, this::lifeTick);
        egg = s.every(r.egg().intervalMs() / 1000.0, this::eggTick);
        intimacy = s.every(r.intimacy().intervalMs() / 1000.0, this::intimacyTick);
    }

    void lifeTick() {
        Integer slot = b().summoned();
        Buddymons.Pet p = slot == null ? null : b().at(slot);
        if (p == null) {
            return;
        }
        double[] q = data().rules().life().param();
        boolean faint;
        synchronized (s.player()) {
            p.satiety = Math.max(0, p.satiety - 1);
            if (p.satiety <= 0) {
                p.life = Math.max(0, p.life - (int) q[3]);
            } else if (p.satiety < q[0]) {
                p.life = Math.max(0, p.life - (int) q[2]);
            }
            faint = p.life <= 0;
            if (faint) {
                p.state = Buddymons.STATE_FAINT;
            }
        }
        if (faint) {
            disappear("life 0 - fainted", true);
        }
        sendPet(slot, p, String.format("포만감 %d 생명력 %d%s", p.satiety, p.life, faint ? " -> 기절" : ""));
    }

    void eggTick() {
        hatcheriesChanged("bag check");
        double[] q = data().rules().egg().param();
        boolean any = false;
        synchronized (s.player()) {
            Integer summoned = b().summoned();
            for (Map.Entry<Integer, Buddymons.Pet> e : b().bag().entrySet()) {
                Buddymons.Pet p = e.getValue();
                if ((summoned == null || summoned.intValue() != e.getKey()) && p.state != Buddymons.STATE_FAINT) {
                    int max = maxHp(p);
                    if (p.hp < max) {
                        p.hp = Math.min(max, p.hp + (int) Math.max(1, Math.round(max * q[4] / 100.0)));
                        any = true;
                    }
                }
            }
            any |= b().hatcheries().stream().anyMatch(h -> !h.empty() && h.state == Buddymons.EGG_HATCHING);
        }
        if (any) {
            s.send("PdStatArchive", block(PacketWriter.message("PdStatArchive"), null, true, true, null, s.playerId()).toBytes(), "gen(pet HP / eggs tick)");
        }
    }

    void intimacyTick() {
        double[] q = data().rules().intimacy().param();
        boolean any = false;
        synchronized (s.player()) {
            Integer summoned = b().summoned();
            for (Map.Entry<Integer, Buddymons.Pet> e : b().bag().entrySet()) {
                Buddymons.Pet p = e.getValue();
                int d = summoned != null && summoned.intValue() == e.getKey() ? (int) q[0] : (int) q[1];
                int v = Math.max(0, Math.min(MAX_STAT, p.intimacy + d));
                any |= v != p.intimacy;
                p.intimacy = v;
            }
        }
        if (any) {
            sendBag("친밀도 tick");
        }
    }

    // ---- growth -------------------------------------------------------------------------------------------------------

    /** the owner's kill EXP: the summoned pet gets HunterGrow xpGainRatio of it. */
    void ownerXp(long gained) {
        Integer slot = b().summoned();
        Buddymons.Pet p = slot == null ? null : b().at(slot);
        PetData.Rules r = data().rules();
        if (p == null || gained <= 0 || p.level >= Math.min(r.maxLevel(), r.hunterLimit())) {
            return;
        }
        gainXp(slot, p, (long) Math.floor(gained * r.hunterXpRatio()), "hunting");
    }

    void gainXp(int slot, Buddymons.Pet p, long xp, String why) {
        int before;
        synchronized (s.player()) {
            before = p.level;
            p.xp += xp;
            int max = data().rules().maxLevel();
            Long need = s.data().progression().needXp(p.level);
            while (need != null && need > 0 && p.xp >= need && p.level < max) {
                p.xp -= need;
                p.level++;
                need = s.data().progression().needXp(p.level);
            }
            if (p.level > before) {
                p.hp = maxHp(p);
            }
        }
        sendPet(slot, p, String.format("+%d xp (%s) -> L%d xp %d%s", xp, why, p.level, p.xp, p.level > before ? " LEVEL UP" : ""));
    }

    /** a new pet out of a hatched egg (level 1, full HP, a rolled 특기). */
    Buddymons.Pet newPet(PetData.Pet d, String name, boolean cash) {
        Buddymons.Pet p = new Buddymons.Pet();
        p.petId = d.id();
        p.name = name == null || name.isBlank() ? d.name() : name.strip();
        p.cash = cash;
        p.hp = maxHp(p);
        PetData.Ability a = data().rollAbility(cash, s.rng());
        if (a != null) {
            p.abilities.add(new long[] {PetData.abilityType(a.type()), a.param()});
        }
        return p;
    }

    static boolean isSummonable(PlayerCharacter pc, Buddymons.Pet p) {
        return p != null && p.hp > 0 && p.state != Buddymons.STATE_FAINT && !pc.isDead();
    }
}
