package dev.everplanet.server.game;

import dev.everplanet.server.character.CardBook;
import dev.everplanet.server.character.PlayerCharacter;
import dev.everplanet.server.item.Inventory;
import dev.everplanet.server.item.MonsterCardData;
import dev.everplanet.server.network.MessageDispatcher;
import dev.everplanet.server.protocol.PacketReader;
import dev.everplanet.server.protocol.PacketWriter;
import dev.everplanet.server.protocol.ResultCodes;
import dev.everplanet.server.protocol.StatArchive;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The monster card book (WORK.md 4.98; no capture of any of it - K static analysis + GameDb data, GUESS where marked):
 * <pre>
 * PuRequestMonsterCard [u32 bag slot][u32 item] (K 0xa7dbc8, the card item's '몬스터 도감에 등록' confirm)
 *        -> PdRequestMonsterCard [u32 code][archive: inventory (the card -1) + card book element 1 (the new slot)];
 *           670 monsterCard_NotEnoughCardInven when the book is full
 * PqEnhanceMonsterCard [u32 target card slot][u32 n][n x u32 material card slots] (K writer 0x61ba90)
 *        -> PrEnhanceMonsterCard [u32 code][u8 big success][archive: money + materials removed (2) + target updated (4)]
 * login: the saved cards again (element 1 each) + the card slot count (element 5 kind 0) in one PdStatArchive
 * </pre>
 */
public final class MonsterCardHandlers {

    public void register(MessageDispatcher d) {
        d.register("PuRequestMonsterCard", (c, b) -> register(c.game(), b))
                .register("PqEnhanceMonsterCard", (c, b) -> enhance(c.game(), b));
    }

    static byte[] requestAnswer(int code, List<byte[]> inventory, List<byte[]> ops) {
        PacketWriter w = PacketWriter.message("PdRequestMonsterCard").u32(code);
        return (code != 0 ? w.zeros(16) : StatArchive.cardBookBlock(w, inventory, ops, null)).toBytes();
    }

    void register(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int slot = (int) r.u32();
        long item = r.u32();
        PlayerCharacter pc = s.player();
        Inventory inv = pc.inventory();
        Long inSlot = inv.itemAt(slot);
        Integer cls = s.data().items().itemClass(item);
        Integer cardId = inSlot == null || inSlot != item ? null : s.data().items().monsterCardId(item);
        MonsterCardData.Card card = cardId == null ? null : s.data().monsterCards().cardById(cardId);
        if (card == null) {
            s.send("PdRequestMonsterCard", requestAnswer(ResultCodes.FAIL, null, List.of()),
                    "gen(card register slot " + slot + " item " + item + " (class " + cls + ", in slot " + inSlot + ") refused 1)");
            return;
        }
        boolean gold = card.goldItem() != null && card.goldItem() == item;
        CardBook book = pc.cardBook();
        int at = book.add(new CardBook.Card(card.id(), gold, 0));
        if (at < 0) {
            s.send("PdRequestMonsterCard", requestAnswer(ResultCodes.MONSTER_CARD_NOT_ENOUGH_CARD_INVEN, null, List.of()),
                    "gen(card register refused 670: book full " + book.capacity() + ")");
            return;
        }
        List<byte[]> ents = new ArrayList<>(inv.remove(slot, 1).entries());
        s.send("PdRequestMonsterCard", requestAnswer(0, ents, List.of(StatArchive.cardPut(1, at, card.id(), gold, 0))),
                "gen(card " + card.id() + (gold ? " gold" : "") + " from item " + item + " @" + slot + " -> book slot " + at + ")");
        AchievementHandlers.itemConsumed(s, item);
        s.save("card register");
    }

    void enhance(GameSession s, byte[] body) {
        if (body.length < 12) {
            return;
        }
        PacketReader r = new PacketReader(body, 4);
        int target = (int) r.u32();
        int n = (int) r.u32();
        Set<Integer> mats = new LinkedHashSet<>();
        for (int i = 0; i < n && r.remaining() >= 4; i++) {
            mats.add((int) r.u32());
        }
        PlayerCharacter pc = s.player();
        CardBook book = pc.cardBook();
        MonsterCardData data = s.data().monsterCards();
        CardBook.Card t = book.at(target);
        MonsterCardData.Card tc = t == null ? null : data.cardById(t.cardId());
        mats.remove(target);
        boolean ok = tc != null && !mats.isEmpty() && mats.stream().allMatch(m -> book.at(m) != null && data.cardById(book.at(m).cardId()) != null);
        if (!ok) {
            s.send("PrEnhanceMonsterCard", PacketWriter.message("PrEnhanceMonsterCard").u32(ResultCodes.FAIL).u8(0).zeros(16).toBytes(),
                    "gen(card enhance target " + target + " materials " + mats + " refused 1)");
            return;
        }
        int level = data.level(tc, t.gold(), t.xp());
        long cost = data.enhanceCost(tc, level);
        if (pc.inventory().money() < cost) {
            s.send("PrEnhanceMonsterCard", PacketWriter.message("PrEnhanceMonsterCard").u32(ResultCodes.NOT_ENOUGH_MONEY).u8(0).zeros(16).toBytes(),
                    "gen(card enhance refused 18: cost " + cost + ")");
            return;
        }
        double gain = 0;
        for (int m : mats) {
            CardBook.Card mc = book.at(m);
            gain += data.materialXp(data.cardById(mc.cardId()), mc.xp(), mc.cardId() == t.cardId());
        }
        MonsterCardData.Enhance e = data.enhance();
        boolean big = s.rng().nextDouble() < e.bigPb();
        if (big) {
            gain *= e.bigRatio();
        }
        long xp = t.xp() + Math.round(gain);
        List<byte[]> ops = new ArrayList<>();
        for (int m : mats) {
            book.remove(m);
            ops.add(StatArchive.cardRemove(m));
        }
        CardBook.Card after = new CardBook.Card(t.cardId(), t.gold(), xp);
        book.put(target, after);
        ops.add(StatArchive.cardPut(4, target, after.cardId(), after.gold(), after.xp()));
        List<byte[]> inv = List.of(pc.inventory().moneyDelta(-cost));
        s.send("PrEnhanceMonsterCard", StatArchive.cardBookBlock(PacketWriter.message("PrEnhanceMonsterCard").u32(0).u8(big ? 1 : 0), inv, ops, null).toBytes(),
                String.format("gen(card %d slot %d +%d xp%s -> xp %d L%d -> L%d, cost %d, materials %s)", t.cardId(), target, Math.round(gain), big ? " (big success)" : "",
                        xp, level, data.level(tc, t.gold(), xp), cost, mats));
        s.save("card enhance");
    }

    /** login: the saved cards and the slot count, one PdStatArchive (nothing when the book is empty and default sized). */
    static void resend(GameSession s) {
        CardBook book = s.player().cardBook();
        Map<Integer, CardBook.Card> all = book.all();
        if (!book.opened() && all.isEmpty() && book.capacity() == CardBook.BASE_SLOTS) {
            return;
        }
        List<byte[]> ops = new ArrayList<>();
        // the slot count first: cards put before it were dropped by the K client (K 2026-10-23: 0 / 25 after a relog).
        // Element 5 kind 0 sets the count (a relog stays 25, not 50) and makes the book 'acquired'; the client says
        // '보유 카드 슬롯이 25개 늘어났습니다' / '행성 카드 장착 슬롯이 열렸습니다' each time (the original login form UNKNOWN).
        ops.add(StatArchive.cardSetting(1, 1));                 // deck slot 1 open (T1 PrMonsterCardBookOpen [05 01 01])
        ops.add(StatArchive.cardSetting(0, book.capacity()));
        all.forEach((slot, c) -> ops.add(StatArchive.cardPut(1, slot, c.cardId(), c.gold(), c.xp())));
        s.send("PdStatArchive", StatArchive.cardBookBlock(PacketWriter.message("PdStatArchive"), null, ops, s.playerId()).toBytes(),
                "gen(card book again: " + all.size() + " cards, " + book.capacity() + " slots)");
    }
}
