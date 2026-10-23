package dev.everplanet.server.game;

import dev.everplanet.server.character.Buddymons;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.PetData;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 버디몬 requests (WORK.md 4.99; K static analysis - request sites found from the message vtables, no capture). Requests are
 * the message struct copied from +0xc, so a u64 field brings 4 B of padding before it:
 * <pre>
 * PqPetEggToHatchery [pad 4][u64 phId][u32 egg bag slot][pad 4] (K 0x6c668d 'eggItemSlotIdx')  -> PrPetEggToHatchery
 * PqHatcheryFood     [pad 4][u64 phId][u32 food bag slot][pad 4] (K 0x6c7179)                   -> PrHatcheryFood
 * PqHatcheryEmpty    [pad 4][u64 phId] (K 0x6c65c6 'delete' confirm)                            -> PrHatcheryEmpty
 * PqHatcheryGetPet   [u64 phId][wstr name] (K writer 0x61be40, 0x6c645c 'open' + 'petName')      -> PrHatcheryGetPet
 * PqPetSummon / PqPetUnsummon / PqPetDelete / PqPetRepresentativeSet [u32 pet slot]
 * PqPetWake          [u32 pet slot][u32 revive item bag slot] (K 0x6c1346, 기절 = state 3 + PetDb reviveItemId)
 * PqPetFeed          [u32 bag slot][u32 item] (K 0x6c92ef, the summoned pet)
 * PqPetAbilityReset  [u32 bag slot of an ItemClass 124 item][u32 pet slot] (K 0x6bc5fe)
 * PqPetExpandMyPets  [u32 bag slot] ('itemSlotIdx', ItemClass 125 버디몬 가방 확장권)
 * PqPetPresentGet    [u32 PlayWithReward index] ('rewardIdx')
 * PqPetProduce       [u32 pet slot][u32 PetProduceItem index] (K 0x6cba03 / 0x6ccde9)
 * PqPetFeedItemSet   [u32 n][n x u32 item] (K writer 0x6175b0 -> 0x42ba80), PuPetAutoFeedSet [u8 on]
 * PuPetSayOneself    [u32][u32] -> PdPetSayOneself [u32 pet inst][u32][u32 0] (T3 2/2: inst, 5, 0)
 * </pre>
 * Answers: Pr [u32 code][pet archive] (PrPetRepresentativeSet / PrPetFeedItemSet [u32 code] only). The client refuses most
 * wrong requests itself with LPet.* texts, there are no pet result codes in K's table (0xe635b0) -> refusals answer 1 (fail).
 * PqPetCompose (합성: PetDb Compose price / XP / grade tables) and PqPetPlayWith (놀아주기 skills, no request site) are refused.
 */
public final class PetHandlers {

    static final int BAG_EXPAND_STEP = 4;   // GUESS: 4 -> 8 -> 12 (maxMyPetsSize), the item has no parameter
    static final int ITEM_CLASS_ABILITY_RESET = 124;
    static final int ITEM_CLASS_BAG_EXPAND = 125;

    public void register(MessageDispatcher d) {
        d.register("PqPetEggToHatchery", (c, b) -> eggIn(c.game(), b))
                .register("PqHatcheryFood", (c, b) -> eggFood(c.game(), b))
                .register("PqHatcheryEmpty", (c, b) -> eggOut(c.game(), b))
                .register("PqHatcheryGetPet", (c, b) -> hatch(c.game(), b))
                .register("PqPetSummon", (c, b) -> summon(c.game(), b))
                .register("PqPetUnsummon", (c, b) -> unsummon(c.game(), b))
                .register("PqPetDelete", (c, b) -> delete(c.game(), b))
                .register("PqPetRepresentativeSet", (c, b) -> representative(c.game(), b))
                .register("PqPetWake", (c, b) -> wake(c.game(), b))
                .register("PqPetFeed", (c, b) -> feed(c.game(), b))
                .register("PqPetAbilityReset", (c, b) -> abilityReset(c.game(), b))
                .register("PqPetExpandMyPets", (c, b) -> expand(c.game(), b))
                .register("PqPetPresentGet", (c, b) -> present(c.game(), b))
                .register("PqPetProduce", (c, b) -> produce(c.game(), b))
                .register("PqPetFeedItemSet", (c, b) -> feedItems(c.game(), b))
                .register("PuPetAutoFeedSet", (c, b) -> autoFeed(c.game(), b))
                .register("PuPetSayOneself", (c, b) -> say(c.game(), b))
                .register("PuPetSkill", (c, b) -> c.game().log("PuPetSkill ignored (pet skills: no data)"))
                .register("PqPetCompose", (c, b) -> refuse(c.game(), "PrPetCompose", "compose not implemented", 9))
                .register("PqPetPlayWith", (c, b) -> refuse(c.game(), "PrPetPlayWith", "play with not implemented", -1));
    }

    // ---- answers ------------------------------------------------------------------------------------------------------

    /** a refusal: [u32 1] + an empty archive (16 B), {@code extra} trailing zero bytes (-1 = PrPetPlayWith's [u64] form). */
    static void refuse(GameSession s, String cls, String why, int extra) {
        PacketWriter w = PacketWriter.message(cls).u32(ResultCodes.FAIL);
        if (extra < 0) {
            w.u32(0);
        } else {
            w.zeros(16 + extra);
        }
        s.send(cls, w.toBytes(), "gen(" + cls + " refused 1: " + why + ")");
    }

    private static void ok(GameSession s, String cls, List<byte[]> inv, boolean bag, boolean hatcheries, List<byte[]> ops, String why) {
        s.send(cls, s.pets().block(PacketWriter.message(cls).u32(0), inv, bag, hatcheries, ops, null).toBytes(), "gen(" + cls + ": " + why + ")");
    }

    private static PacketReader reader(byte[] body, int need) {
        return body.length < 4 + need ? null : new PacketReader(body, 4);
    }

    // ---- hatcheries ---------------------------------------------------------------------------------------------------

    void eggIn(GameSession s, byte[] body) {
        PacketReader r = reader(body, 16);
        if (r == null) {
            return;
        }
        r.u32();
        long id = r.u64();
        int slot = (int) r.u32();
        PlayerCharacter pc = s.player();
        PetData pd = s.data().pets();
        s.pets().progressEggs();
        List<byte[]> inv;
        long egg;
        synchronized (pc) {
            Buddymons.Hatchery h = pc.buddymons().hatchery(id);
            Long item = pc.inventory().itemAt(slot);
            if (h == null || !h.empty() || item == null || !pd.isEgg(item) || pd.eggPets(item).isEmpty()) {
                refuse(s, "PrPetEggToHatchery", "hatchery " + id + (h == null ? " unknown" : h.empty() ? "" : " busy") + ", slot " + slot + " item " + item, 0);
                return;
            }
            egg = item;
            inv = new ArrayList<>(pc.inventory().remove(slot, 1).entries());
            h.egg = egg;
            h.cashEgg = s.data().items().isCash(egg);
            h.nutrition = Buddymons.EGG_NUTRITION;
            h.state = Buddymons.EGG_HATCHING;
            h.remainS = pd.eggMinutes(egg) * 60L;
            h.updatedS = Pets.nowS();
        }
        ok(s, "PrPetEggToHatchery", inv, false, true, null, "egg " + egg + " @" + slot + " -> hatchery " + id + ", " + pd.eggMinutes(egg) + " min");
        s.save("egg to hatchery");
    }

    void eggFood(GameSession s, byte[] body) {
        PacketReader r = reader(body, 16);
        if (r == null) {
            return;
        }
        r.u32();
        long id = r.u64();
        int slot = (int) r.u32();
        PlayerCharacter pc = s.player();
        s.pets().progressEggs();
        List<byte[]> inv;
        int after;
        synchronized (pc) {
            Buddymons.Hatchery h = pc.buddymons().hatchery(id);
            Long item = pc.inventory().itemAt(slot);
            Integer add = item == null ? null : s.data().pets().eggFoodNutrition(item);
            if (h == null || h.empty() || h.state != Buddymons.EGG_HATCHING || add == null || h.nutrition >= Buddymons.EGG_NUTRITION) {
                refuse(s, "PrHatcheryFood", "hatchery " + id + " slot " + slot + " item " + item, 0);
                return;
            }
            inv = new ArrayList<>(pc.inventory().remove(slot, 1).entries());
            h.nutrition = Math.min(Buddymons.EGG_NUTRITION, h.nutrition + add);
            after = h.nutrition;
        }
        ok(s, "PrHatcheryFood", inv, false, true, null, "hatchery " + id + " 영양도 -> " + after);
        s.save("hatchery food");
    }

    void eggOut(GameSession s, byte[] body) {
        PacketReader r = reader(body, 12);
        if (r == null) {
            return;
        }
        r.u32();
        long id = r.u64();
        PlayerCharacter pc = s.player();
        long egg;
        synchronized (pc) {
            Buddymons.Hatchery h = pc.buddymons().hatchery(id);
            if (h == null || h.empty()) {
                refuse(s, "PrHatcheryEmpty", "hatchery " + id + " empty", 0);
                return;
            }
            egg = h.egg;
            h.clear();
        }
        ok(s, "PrHatcheryEmpty", null, false, true, null, "hatchery " + id + " egg " + egg + " thrown away");
        s.save("hatchery empty");
    }

    void hatch(GameSession s, byte[] body) {
        PacketReader r = reader(body, 8);
        if (r == null) {
            return;
        }
        long id = r.u64();
        String name = r.remaining() >= 2 ? r.wstr() : "";
        PlayerCharacter pc = s.player();
        s.pets().progressEggs();
        int slot;
        Buddymons.Pet p;
        synchronized (pc) {
            Buddymons.Hatchery h = pc.buddymons().hatchery(id);
            PetData.Pet d = h == null || h.empty() ? null : s.data().pets().hatch(h.egg, s.rng());
            if (h == null || h.state != Buddymons.EGG_HATCHED || d == null || pc.buddymons().freeSlot() < 0) {
                refuse(s, "PrHatcheryGetPet", "hatchery " + id + (h == null ? " unknown" : " state " + h.state + " egg " + h.egg)
                        + (pc.buddymons().freeSlot() < 0 ? " (pet bag full)" : ""), 0);
                return;
            }
            p = s.pets().newPet(d, name, h.cashEgg);
            slot = pc.buddymons().add(p);
            h.clear();
        }
        ok(s, "PrHatcheryGetPet", null, true, true, null, String.format("hatchery %d -> pet %d '%s' slot %d, 특기 %s", id, p.petId, p.name, slot,
                p.abilities.isEmpty() ? "none" : p.abilities.get(0)[0] + "/" + p.abilities.get(0)[1]));
        s.save("hatch");
    }

    // ---- pets ---------------------------------------------------------------------------------------------------------

    void summon(GameSession s, byte[] body) {
        PacketReader r = reader(body, 4);
        if (r == null) {
            return;
        }
        int slot = (int) r.u32();
        PlayerCharacter pc = s.player();
        Buddymons bm = pc.buddymons();
        Buddymons.Pet p = bm.at(slot);
        if (!Pets.isSummonable(pc, p)) {
            refuse(s, "PrPetSummon", "slot " + slot + (p == null ? " empty" : " HP " + p.hp + " state " + p.state), 0);
            return;
        }
        if (bm.summoned() != null) {
            s.pets().disappear("another pet summoned", true);
        }
        bm.setSummoned(slot);
        ok(s, "PrPetSummon", null, true, false, null, "slot " + slot + " pet " + p.petId + " (state 2)");
        s.pets().appear("summoned");
    }

    void unsummon(GameSession s, byte[] body) {
        PacketReader r = reader(body, 4);
        if (r == null) {
            return;
        }
        int slot = (int) r.u32();
        Buddymons bm = s.player().buddymons();
        if (bm.summoned() == null || bm.summoned() != slot) {
            refuse(s, "PrPetUnsummon", "slot " + slot + " is not summoned (" + bm.summoned() + ")", 0);
            return;
        }
        s.pets().disappear("unsummoned", true);
        ok(s, "PrPetUnsummon", null, true, false, null, "slot " + slot + " (state 0)");
    }

    void delete(GameSession s, byte[] body) {
        PacketReader r = reader(body, 4);
        if (r == null) {
            return;
        }
        int slot = (int) r.u32();
        PlayerCharacter pc = s.player();
        Buddymons bm = pc.buddymons();
        if (bm.summoned() != null && bm.summoned() == slot) {
            s.pets().disappear("deleted", true);
        }
        Buddymons.Pet p;
        synchronized (pc) {
            p = bm.remove(slot);
        }
        if (p == null) {
            refuse(s, "PrPetDelete", "slot " + slot + " empty", 0);
            return;
        }
        ok(s, "PrPetDelete", null, true, false, null, "slot " + slot + " pet " + p.petId + " '" + p.name + "' deleted");
        s.save("pet delete");
    }

    void representative(GameSession s, byte[] body) {
        PacketReader r = reader(body, 4);
        if (r == null) {
            return;
        }
        int slot = (int) r.u32();
        Buddymons bm = s.player().buddymons();
        boolean has = bm.at(slot) != null;
        if (has) {
            bm.setRepresentative(slot);
            s.save("pet representative");
        }
        s.send("PrPetRepresentativeSet", PacketWriter.message("PrPetRepresentativeSet").u32(has ? 0 : ResultCodes.FAIL).toBytes(),
                "gen(pet representative slot " + slot + (has ? "" : " refused 1: empty") + ")");
    }

    void wake(GameSession s, byte[] body) {
        PacketReader r = reader(body, 8);
        if (r == null) {
            return;
        }
        int slot = (int) r.u32();
        int itemSlot = (int) r.u32();
        PlayerCharacter pc = s.player();
        List<byte[]> inv;
        synchronized (pc) {
            Buddymons.Pet p = pc.buddymons().at(slot);
            Long item = pc.inventory().itemAt(itemSlot);
            if (p == null || p.state != Buddymons.STATE_FAINT || item == null || item != s.data().pets().rules().reviveItem()) {
                refuse(s, "PrPetWake", "slot " + slot + (p == null ? " empty" : " state " + p.state) + ", item " + item + " @" + itemSlot, 0);
                return;
            }
            inv = new ArrayList<>(pc.inventory().remove(itemSlot, 1).entries());
            p.state = Buddymons.STATE_NORMAL;
            p.life = Pets.MAX_STAT;                          // GUESS: woken with full life and HP
            p.hp = s.pets().maxHp(p);
        }
        ok(s, "PrPetWake", inv, true, false, null, "slot " + slot + " woken");
        s.save("pet wake");
    }

    void feed(GameSession s, byte[] body) {
        PacketReader r = reader(body, 8);
        if (r == null) {
            return;
        }
        int itemSlot = (int) r.u32();
        long item = r.u32();
        PlayerCharacter pc = s.player();
        Buddymons bm = pc.buddymons();
        Integer slot = bm.summoned();
        Buddymons.Pet p = slot == null ? null : bm.at(slot);
        List<byte[]> inv;
        long xp;
        synchronized (pc) {
            Long in = pc.inventory().itemAt(itemSlot);
            if (p == null || in == null || in != item) {
                refuse(s, "PrPetFeed", "no summoned pet or item " + item + " not @" + itemSlot + " (" + in + ")", 0);
                return;
            }
            inv = new ArrayList<>(pc.inventory().remove(itemSlot, 1).entries());
            // GUESS: one feed fills 포만감; feedXpGainRatioByItemValue x the item value as XP
            p.satiety = Pets.MAX_STAT;
            xp = (long) Math.floor(s.data().repairCost().itemValue(item).value() * s.data().pets().rules().feedXpRatio());
        }
        ok(s, "PrPetFeed", inv, false, false, List.of(StatArchive.petPut(4, slot, s.pets().record(slot, p))), "slot " + slot + " ate " + item + " -> 포만감 100");
        if (xp > 0) {
            s.pets().gainXp(slot, p, xp, "feed " + item);
        }
        s.save("pet feed");
    }

    void abilityReset(GameSession s, byte[] body) {
        PacketReader r = reader(body, 8);
        if (r == null) {
            return;
        }
        int itemSlot = (int) r.u32();
        int slot = (int) r.u32();
        PlayerCharacter pc = s.player();
        List<byte[]> inv;
        Buddymons.Pet p;
        synchronized (pc) {
            p = pc.buddymons().at(slot);
            Long item = pc.inventory().itemAt(itemSlot);
            Integer cls = item == null ? null : s.data().items().itemClass(item);
            if (p == null || cls == null || cls != ITEM_CLASS_ABILITY_RESET) {
                refuse(s, "PrPetAbilityReset", "slot " + slot + " item " + item + " (class " + cls + ")", 0);
                return;
            }
            inv = new ArrayList<>(pc.inventory().remove(itemSlot, 1).entries());
            p.abilities.clear();
            PetData.Ability a = s.data().pets().rollAbility(p.cash, s.rng());
            if (a != null) {
                p.abilities.add(new long[] {PetData.abilityType(a.type()), a.param()});
            }
        }
        ok(s, "PrPetAbilityReset", inv, true, false, null, "slot " + slot + " 특기 -> " + (p.abilities.isEmpty() ? "none" : p.abilities.get(0)[0] + "/" + p.abilities.get(0)[1]));
        s.save("pet ability reset");
    }

    void expand(GameSession s, byte[] body) {
        PacketReader r = reader(body, 4);
        if (r == null) {
            return;
        }
        int itemSlot = (int) r.u32();
        PlayerCharacter pc = s.player();
        List<byte[]> inv;
        int size;
        synchronized (pc) {
            Long item = pc.inventory().itemAt(itemSlot);
            Integer cls = item == null ? null : s.data().items().itemClass(item);
            int max = s.data().pets().rules().maxBag();
            if (cls == null || cls != ITEM_CLASS_BAG_EXPAND || pc.buddymons().bagSize() >= max) {
                refuse(s, "PrPetExpandMyPets", "item " + item + " (class " + cls + "), bag " + pc.buddymons().bagSize(), 0);
                return;
            }
            inv = new ArrayList<>(pc.inventory().remove(itemSlot, 1).entries());
            pc.buddymons().setBagSize(Math.min(max, pc.buddymons().bagSize() + BAG_EXPAND_STEP));
            size = pc.buddymons().bagSize();
        }
        ok(s, "PrPetExpandMyPets", inv, true, false, null, "pet bag -> " + size);
        s.save("pet bag expand");
    }

    void present(GameSession s, byte[] body) {
        PacketReader r = reader(body, 4);
        if (r == null) {
            return;
        }
        int idx = (int) r.u32();
        PlayerCharacter pc = s.player();
        Buddymons bm = pc.buddymons();
        Integer slot = bm.summoned() != null ? bm.summoned() : bm.representative();
        Buddymons.Pet p = slot == null ? null : bm.at(slot);
        List<PetData.PlayReward> rewards = s.data().pets().rules().playRewards();
        String today = LocalDate.now().toString();
        List<byte[]> inv;
        PetData.PlayReward w;
        synchronized (pc) {
            w = idx >= 0 && idx < rewards.size() ? rewards.get(idx) : null;
            // GUESS: one present a day per pet, 친밀도 kept
            if (p == null || w == null || p.intimacy < w.intimacy() || today.equals(p.presentDay)) {
                refuse(s, "PrPetPresentGet", "reward " + idx + (p == null ? " no pet" : " 친밀도 " + p.intimacy + " day " + p.presentDay), 0);
                return;
            }
            Inventory.AddResult a = pc.inventory().add(w.item(), w.count());
            if (a.added() <= 0) {
                refuse(s, "PrPetPresentGet", "bag full for " + w.item(), 0);
                return;
            }
            inv = new ArrayList<>(a.entries());
            p.presentDay = today;
        }
        ok(s, "PrPetPresentGet", inv, true, false, null, "reward " + idx + " item " + w.item() + " x" + w.count() + " from slot " + slot);
        s.save("pet present");
    }

    void produce(GameSession s, byte[] body) {
        PacketReader r = reader(body, 8);
        if (r == null) {
            return;
        }
        int slot = (int) r.u32();
        int idx = (int) r.u32();
        PlayerCharacter pc = s.player();
        List<byte[]> inv = new ArrayList<>();
        PetData.Produce pr;
        synchronized (pc) {
            Buddymons.Pet p = pc.buddymons().at(slot);
            PetData.Pet d = p == null ? null : s.data().pets().pet(p.petId);
            pr = d == null || idx < 0 || idx >= d.produce().size() ? null : d.produce().get(idx);
            Inventory bag = pc.inventory();
            boolean mats = pr != null && pr.materials().stream().allMatch(m -> bag.countOf(m[0]) >= m[1]);
            if (pr == null || p.grade < pr.grade() || p.intimacy < Math.max(d.produceIntimacy(), pr.intimacy()) || !mats) {
                refuse(s, "PrPetProduce", "slot " + slot + " line " + idx + (p == null ? " no pet" : " grade " + p.grade + " 친밀도 " + p.intimacy)
                        + (pr == null ? "" : " needs grade " + pr.grade() + " 친밀도 " + pr.intimacy() + (mats ? "" : " + materials")), 0);
                return;
            }
            for (long[] m : pr.materials()) {
                inv.addAll(bag.removeItem(m[0], (int) m[1]));
            }
            for (long[] it : pr.items()) {
                inv.addAll(bag.add(it[0], (int) it[1]).entries());
            }
            p.intimacy -= pr.intimacy();
        }
        ok(s, "PrPetProduce", inv, true, false, null, "slot " + slot + " line " + idx + " -> " + pr.items().stream().map(i -> i[0] + "x" + i[1]).toList());
        s.save("pet produce");
    }

    void feedItems(GameSession s, byte[] body) {
        PacketReader r = reader(body, 4);
        if (r == null) {
            return;
        }
        int n = (int) r.u32();
        List<Long> items = new ArrayList<>();
        for (int i = 0; i < n && r.remaining() >= 4; i++) {
            items.add(r.u32());
        }
        Integer slot = s.player().buddymons().summoned();
        Buddymons.Pet p = slot == null ? null : s.player().buddymons().at(slot);
        if (p != null) {
            synchronized (s.player()) {
                p.feedItems = items;
            }
            s.save("pet feed items");
        }
        s.send("PrPetFeedItemSet", PacketWriter.message("PrPetFeedItemSet").u32(p == null ? ResultCodes.FAIL : 0).toBytes(),
                "gen(pet feed items " + items + (p == null ? " refused 1: no summoned pet" : " -> slot " + slot) + ")");
    }

    void autoFeed(GameSession s, byte[] body) {
        if (body.length < 5) {
            return;
        }
        boolean on = body[4] != 0;
        Integer slot = s.player().buddymons().summoned();
        Buddymons.Pet p = slot == null ? null : s.player().buddymons().at(slot);
        if (p != null) {
            synchronized (s.player()) {
                p.autoFeed = on;
            }
        }
        s.log("pet auto feed " + on + " (slot " + slot + ")");
    }

    void say(GameSession s, byte[] body) {
        PacketReader r = reader(body, 8);
        long inst = s.pets().inst();
        if (r == null || inst == 0) {
            return;
        }
        long what = r.u32();
        long arg = r.u32();
        s.send("PdPetSayOneself", PacketWriter.message("PdPetSayOneself").u32(inst).u32(what).u32(arg).toBytes(),
                String.format("gen(pet 0x%08X says %d / %d, T3 form)", inst, what, arg));
    }
}
