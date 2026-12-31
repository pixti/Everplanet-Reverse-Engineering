"""Session inventory of the replayed character: bag slots + money changes, producing the T1 inventory entries
(messages.inv_set / inv_remove / inv_money).

Initial content = fixtures/T1-inventory.json (the replayed PrChaSelect's bags, extract_t1_inventory.py).
Bags of 24 slots: 200 equipment, 400 consumable, 600 ingredient/recipe, 800 quest, 1000 other.
Bag by item id group (analysis/catalog/item-catalog.json id_group), CONFIRMED by every captured slot number:
  201 -> 200..  203 -> 400..  204 -> 602  231 -> 800/811/812  202 -> 1001/1003  206010001 -> 1000
  (exceptions seen: a quest-given usable 231 item and one 206 item went to the 400 bag - not modelled).
Stacking: onto the first slot with the same item below max_stack (ItemTable b8), else the first free slot -
  as in the captures (202010004: 1001 x1 -> x2 .. x5; 231002100: free 800 -> x2 -> x3).
State lives for one server process (a relog replays the same PrChaSelect, i.e. the original bags).
"""
import json, os, struct, threading
import messages as M

HERE = os.path.dirname(os.path.abspath(__file__))
FIXTURE = os.path.join(HERE, 'fixtures', 'T1-inventory.json')
ITEM_CATALOG = os.path.join(HERE, '..', '..', 'analysis', 'catalog', 'item-catalog.json')
ITEM_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'T1', 'ItemTable.json')   # T1 GameDb (b28 / b32)
ITEM_TABLE_K = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'ItemTable.json')   # K GameDb: use scripts first
BAG_SIZE = 24
GROUP_BAG = {201: 200, 203: 400, 204: 600, 205: 600, 231: 800}

_items = None


def item_info():
    """{item id: (max_stack, shop price unit)} from the Item Catalog (loaded once)."""
    global _items
    if _items is None:
        _items = {}
        if os.path.exists(ITEM_CATALOG):
            for r in json.load(open(ITEM_CATALOG, encoding='utf-8'))['items']:
                p = r.get('properties') or {}
                st = (p.get('max_stack') or {}).get('raw_value') or 1
                pr = (p.get('shop_price_unit') or {}).get('raw_value') or 0
                _items[r['item_id']] = (max(1, int(st)), int(pr))
    return _items


class Inventory:
    def __init__(self, path=FIXTURE):
        self.lock = threading.Lock()
        self.slots = {}                       # slot -> [item, count]   (worn 0..29, bags 200.., bank 1400..)
        self.records = {}                     # slot -> raw item record bytes from PrChaSelect (serial, durability, ...)
        self.job = None
        if os.path.exists(path):
            d = json.load(open(path, encoding='utf-8'))
            self.job = d.get('job')
            for k, e in d['slots'].items():
                self.slots[int(k)] = [e['item'], e.get('count', 1)]
                if e.get('record'):
                    self.records[int(k)] = bytes.fromhex(e['record'])
        self.rebuy = []                       # sold (item, count), client order: oldest first, 12 max
        self.money = 0                        # inventory +0 (reader 0x450fe0; kind 1 entries add to it, 0x44f479)

    # ---- server-owned state (char_store): slots / records / money from and to the character save ----------------------
    @classmethod
    def from_save(cls, save, job=None):
        inv = cls(path='')
        inv.job = job
        inv.money = save.get('money', 0)
        for k, h in save.get('records', {}).items():
            rec = bytes.fromhex(h)
            r = parse_record(rec)
            if r['item']:
                inv.slots[int(k)] = [r['item'], r['count']]
                inv.records[int(k)] = rec
        return inv

    def save_records(self):
        """{slot: record hex} for every occupied slot: the stored record, or one generated from (item, count):
        equipment with a max durability (ItemTable b52) -> [05][item][sub 0004][i16 durability] (the T2 record form),
        else [01][item] / [03][item][vint count] (the kind 3 entry forms)."""
        with self.lock:
            out = {}
            for s, (item, cnt) in sorted(self.slots.items()):
                rec = self.records.get(s)
                if rec is None:
                    rec = new_record(item, cnt)
                    if max_durability(item) > 0:
                        self.records[s] = rec           # keep the durability state from now on
                out[str(s)] = rec.hex()
            return out

    def money_delta(self, delta):
        """apply a money change like the client (0x44f479: a decrease below 0 -> 0, an increase overflowing -> 0x7fffffff)
        -> the kind 1 entry."""
        with self.lock:
            m = self.money + delta
            self.money = 0 if (delta < 0 and m < 0) else (0x7fffffff if m > 0x7fffffff else m)
        return M.inv_money(delta)

    @staticmethod
    def bag_for(item):
        """bag by ItemClass (b45; bag names = expandBag{Equip,Consume,Ingredient,Quest,Etc} classes 75-79):
        CONFIRMED on every captured slot: food/potion/itemCapsule/vehicleCapsule (2,3,8,93) -> 400 even for 231/206 ids
        (quest juice 231002000 -> 406), upper (40) -> 200, cookingIngredient (61) -> 600, no class: 231 -> 800, 202 -> 1000.
        LIKELY (class ranges, not all observed): 16-57 equipment -> 200, 58-67 ingredients -> 600, 11-15 recipes and
        69-73 coin/furni/gem/magicStone/ticket and 115 monsterCard -> 1000, other classes (usable) -> 400."""
        b45 = item_class(item)[0]
        if b45 is None:
            return GROUP_BAG.get(item // 1000000, 1000) if item // 1000000 != 203 else 400
        if 16 <= b45 <= 57:
            return 200
        if 58 <= b45 <= 67:
            return 600
        if 11 <= b45 <= 15 or 69 <= b45 <= 73 or b45 == 115:
            return 1000
        return 400

    @staticmethod
    def max_stack(item):
        return item_info().get(item, (1, 0))[0]

    @staticmethod
    def price(item):
        return item_info().get(item, (1, 0))[1]

    def add(self, item, count=1):
        """put count x item into the bags -> list of inv_set entries (empty list = bags full)."""
        with self.lock:
            out, left, cap = [], count, self.max_stack(item)
            bag = self.bag_for(item)
            for s in range(bag, bag + BAG_SIZE):
                e = self.slots.get(s)
                if left and e and e[0] == item and e[1] < cap:
                    n = min(cap - e[1], left)
                    e[1] += n; left -= n
                    self.records.pop(s, None)
                    out.append(M.inv_set(s, item, e[1]))
            for s in range(bag, bag + BAG_SIZE):
                if not left:
                    break
                if s not in self.slots:
                    n = min(cap, left)
                    self.slots[s] = [item, n]; left -= n
                    if max_durability(item) > 0:
                        # equipment: the kind 3 entry carries the full record (equipment object, T2 / T3 shop and
                        # reward form 05 <item> 0400 <dur>). Before 2026-10-06 only [01][item] went to the client
                        # -> no equipment object -> tooltip showed the name only (no stats / set effect, K report).
                        self.records[s] = new_record(item, n)
                        out.append(b'\x03' + M.u16(s) + self.records[s])
                        continue
                    out.append(M.inv_set(s, item, n))
            return out, count - left

    def sort_bag(self, bag):
        """sort one bag tab (slot base 200 / 400 / ...): merge stacks, order by ItemClass then item id, pack from the
        first slot. -> inventory entries: every old slot removed, then every new slot set (equipment with its record).
        Localhost rule (K 2026-10-07 PqInvenSort; T1 answered every sort with an empty PrInvenSort, no reference)."""
        with self.lock:
            old = {s: (e[0], e[1], self.records.get(s)) for s, e in self.slots.items() if bag <= s < bag + BAG_SIZE}
            if not old:
                return []
            merged = []
            for s, (item, cnt, rec) in sorted(old.items()):
                cap = self.max_stack(item)
                if rec is None and cap > 1:
                    for m in merged:
                        if m[0] == item and m[2] is None and m[1] < cap:
                            n = min(cap - m[1], cnt); m[1] += n; cnt -= n
                            if not cnt:
                                break
                    if not cnt:
                        continue
                merged.append([item, cnt, rec])
            merged.sort(key=lambda m: ((item_class(m[0])[0] or 999), m[0]))
            ents = [M.inv_remove(s, cnt) for s, (item, cnt, rec) in sorted(old.items())]
            for s in old:
                self.slots.pop(s, None); self.records.pop(s, None)
            for k, (item, cnt, rec) in enumerate(merged):
                s = bag + k
                self.slots[s] = [item, cnt]
                if rec is not None:
                    self.records[s] = rec
                    ents.append(b'\x03' + M.u16(s) + rec)
                else:
                    ents.append(M.inv_set(s, item, cnt))
            return ents

    def remove(self, slot, n):
        """-> (item, removed count, entries) ; item None if the slot is empty."""
        with self.lock:
            e = self.slots.get(slot)
            if not e:
                return None, 0, []
            n = min(n, e[1])
            item = e[0]
            e[1] -= n
            self.records.pop(slot, None)      # count changed: the PrChaSelect record bytes no longer apply
            if e[1] <= 0:
                del self.slots[slot]
            return item, n, [M.inv_remove(slot, n)]

    # ---- moves (PqInvenMove) ---------------------------------------------------------------------------------------
    def move(self, frm, to, n, char_level):
        """apply PqInvenMove [from, to, n] like the client applies inventory entry kind 6 (0x44f440): n == -1 or >= the
        stack -> the two slot records are swapped; else n items go to `to` (added to the same item or a new stack).
        Checks (client rules, see equip_check / slot_kind): valid slots, an item in `from`, equipment rules for worn slots,
        bag type for bag slots. -> (entry bytes, item_from, item_to, None) or (None, None, None, reason)"""
        with self.lock:
            if slot_kind(frm) is None or slot_kind(to) is None or frm == to:
                return None, None, None, 'invalid slot %s -> %s' % (frm, to)
            if n < 0 and frm not in self.slots and to in self.slots:
                # client 0x957d00 (0x957db6): a move between a worn slot and another slot is always sent with the worn
                # slot first, so equipping arrives as [empty worn slot][bag slot][-1]. A whole-slot move is a swap
                # (kind 6, n = -1), so it is the same move as the reverse request.
                frm, to = to, frm
            a, b = self.slots.get(frm), self.slots.get(to)
            if not a:
                return None, None, None, 'slot %d empty' % frm
            full = n < 0 or n >= a[1]
            if slot_kind(frm) == 'worn' and n >= 0 and not full:
                return None, None, None, 'worn slot moves must be whole (client sends -1)'
            # item a lands in `to`; when swapping, item b lands in `frm`
            why = self._fits(a[0], to, char_level) or (self._fits(b[0], frm, char_level) if (b and full) else None)
            if why:
                return None, None, None, why
            if not full:
                if slot_kind(to) == 'worn':
                    return None, None, None, 'split into a worn slot'
                if b and b[0] != a[0]:
                    return None, None, None, 'split onto a different item'
            ia, ib = a[0], (b[0] if b else 0)
            if full:
                ra, rb = self.records.pop(frm, None), self.records.pop(to, None)
                if b:
                    self.slots[frm] = b
                else:
                    del self.slots[frm]
                self.slots[to] = a
                if ra is not None:
                    self.records[to] = ra
                if rb is not None:
                    self.records[frm] = rb
            else:
                if b:
                    b[1] += n
                else:
                    self.slots[to] = [a[0], n]
                a[1] -= n
                self.records.pop(frm, None); self.records.pop(to, None)
            return M.inv_move(frm, to, n, ia, ib), ia, ib, None

    def _fits(self, item, slot, char_level):
        k = slot_kind(slot)
        if k == 'worn':
            return equip_check(item, slot, char_level, self.job, self.slots)
        if k == 'bag' and self.bag_for(item) != slot // 200 * 200:
            return 'item %d belongs to bag %d, not %d' % (item, self.bag_for(item), slot // 200 * 200)
        return None

    def count_of(self, item):
        with self.lock:
            return sum(c for i, c in self.slots.values() if i == item)

    # ---- durability / repair (record helpers below: parse_record, repair_cost) ---------------------------------------
    def durability(self, slot):
        """-> (durability, max) of the record in slot, or None."""
        with self.lock:
            rec = self.records.get(slot)
        if rec is None:
            return None
        r = parse_record(rec)
        return None if r['dur'] is None else (r['dur'], max_durability(r['item']))

    def set_durability(self, slot, value):
        """store a new durability (clamped to 0..max) in the slot's record -> kind 7 entry (full record), or None."""
        with self.lock:
            rec = self.records.get(slot)
            r = parse_record(rec) if rec is not None else None
            if r is None or r['dur'] is None:
                return None
            mx = max_durability(r['item'])
            value = max(0, min(int(value), mx)) if mx > 0 else max(0, int(value))
            rec = with_durability(rec, value)
            self.records[slot] = rec
            return M.inv_update(slot, rec)

    def wear(self, slot, amount=1):
        """durability -= amount (not below 0) -> kind 7 entry, or None (no durability field / already 0)."""
        d = self.durability(slot)
        if not d or d[0] <= 0:
            return None
        return self.set_durability(slot, d[0] - amount)

    WORN_SLOTS = range(30)

    def death_penalty(self, percent):
        """field-death durability penalty, the SAME arithmetic the client runs on PdStatArchive durability event kind 3
        (T1 exe 0x56fd15 -> 0x56fa50 per worn slot 0..29, percent = GameConstDb durabilityLossDeathPenalty 20):
          skip if max (ItemTable b52) <= 0 or durability <= 0
          loss = min(durability, clamp(trunc(max * percent / 100), 1, max));  durability -= loss
        T1 M-K2: hammer max 30 -> -6 (23 -> 17), coat 26 -> 20 (after a [1][1] armor -1 event) [matches].
        The server only mirrors it in its own records (no packet: the client applies it itself, T1 2/2 sent no kind 7).
        -> [(slot, item, before, after, max)] of the changed slots."""
        out = []
        for s in self.WORN_SLOTS:
            d = self.durability(s)
            if not d:
                continue
            cur, mx = d
            if mx <= 0 or cur <= 0:
                continue
            loss = min(cur, max(1, min(mx, int(mx * percent / 100))))     # int() = trunc toward 0 (idiv)
            self.set_durability(s, cur - loss)
            out.append((s, self.slots.get(s, (None,))[0], cur, cur - loss, mx))
        return out

    def repair(self, slots):
        """repair slots to max durability -> (entries + one money entry, total cost, [(slot, reason)] refused).
        Undamaged slots are skipped silently; no entries when nothing was repaired."""
        ents, total, skipped = [], 0, []
        for s in slots:
            with self.lock:
                rec = self.records.get(s)
            if rec is None:
                if s in self.slots:
                    skipped.append((s, 'record bytes of this slot not known'))
                continue
            cost, why = repair_cost(rec)
            if why:
                skipped.append((s, why)); continue
            if cost:
                ents.append(self.set_durability(s, max_durability(parse_record(rec)['item'])))
                total += cost
        if ents:
            ents.append(self.money_delta(-total))
        return ents, total, skipped


_use = None


def item_use(item):
    """use data of an item from the T1 ItemTable: dict(skill=b28 skill used by consumables, cast_ms=b30,
    actions=[(name, v)] of the b32 use script). Script actions with a confirmed server packet:
      PiQuestAchieve [.., 2, quest, mission, ..]   -> PdQuestUpdateMission (T1-1 quest 20, 1/1)
      PiRandomItemGive [11 header, n, then n x (0, item, count, 0, 0, time, 0, 0, weight)] -> item in PrInvenUse (T1-2/T1-4)
      PiItemGive [.., item, count, ..]             -> item in PrInvenUse (same entry form)
    others (PiBuffAttach, PiRegionCheck (client-side), ...) are reported as not generated."""
    global _use
    if _use is None:
        _use = {}
        # K first (the target client; e.g. 폴로의 낡은 장난감 203069120: K 644-item PiRandomItemGive, T1 an empty
        # script [1, 0] -> nothing given before 2026-10-07), T1 only for items K lacks / without use data.
        for path in (ITEM_TABLE_K, ITEM_TABLE):
            if not os.path.exists(path):
                continue
            for r in json.load(open(path, encoding='utf-8')):
                if r['id'] in _use:
                    continue
                b32 = r.get('b32') or []
                acts = [(x['@'], x['v']) for x in b32 if isinstance(x, dict)]
                if acts or r.get('b28'):
                    _use[r['id']] = dict(skill=r.get('b28'), cast_ms=r.get('b30'), actions=acts)
    return _use.get(item)


def _random_entries(v):
    """PiRandomItemGive v -> (entries, draw distribution).
    T1 (짜장 라이더 세트): ['', 0 x10, n, n x 9 values, ..]; K (폴로의 낡은 장난감 203069120, 644 entries): ['', 0, 1, 118,
    10, 77, 0, 0, 0, 0, k=4, (draws, weight /2^20) x k = 1:50 % 2:36 % 3:12 % 4:2 %, 0, n, n x 9 values, ..].
    entry = [0, item, count, 0, 0, time, 0, 0, weight]. n is found as the first index >= 10 whose 9-value entries start
    with 0 and an item id (both layouts; the field between the distribution and n UNKNOWN)."""
    for i in range(10, min(len(v), 60)):
        n = v[i]
        if isinstance(n, int) and n >= 1 and i + 1 + 9 * n <= len(v) and v[i + 1] == 0 and \
                isinstance(v[i + 2], int) and v[i + 2] >= 100000000:
            ents = [v[i + 1 + 9 * k: i + 10 + 9 * k] for k in range(n)]
            ents = [e for e in ents if len(e) == 9 and e[1] and isinstance(e[8], int)]
            dist = []
            k = v[10] if isinstance(v[10], int) else 0
            if 1 <= k <= 10 and 11 + 2 * k <= i:
                dist = [(v[11 + 2 * j], v[12 + 2 * j]) for j in range(k)]
            return ents, dist
    return [], []


def random_item_gives(v, rng):
    """PiRandomItemGive -> [(item, count), ..]: the number of draws by the K distribution (default 1), each draw an
    entry by weight."""
    ents, dist = _random_entries(v)
    tot = sum(e[8] for e in ents)
    if not tot:
        return []
    draws = 1
    if dist:
        r = rng.random() * sum(w for _, w in dist)
        for c, w in dist:
            r -= w
            if r < 0:
                draws = c
                break
    out = []
    for _ in range(max(1, draws)):
        r = rng.random() * tot
        pick = ents[-1]
        for e in ents:
            r -= e[8]
            if r < 0:
                pick = e
                break
        out.append((pick[1], pick[2] or 1))
    return out


def random_item_give(v, rng):
    """PiRandomItemGive -> (item, count) by weight, or None (first draw)."""
    g = random_item_gives(v, rng)
    return g[0] if g else None


# ---- vehicles (analysis: WORK.md 2026-10-01 "탈것") -----------------------------------------------------------------
# capsule item (ItemTable b45 = 93 vehicleCapsule) -> vehicle id = item % 10000 + (24010000 if b23 isCashItem else 24000000)
#   [CONFIRMED static: client 0xa454e0..0xa454fa (item +0x48 = b23, idiv 10000, +0x16e5d10 / +0x16e3600); 203080710 ->
#   24000710 = T1-4 PdVehicleAcquired]. VehicleTable b5[0] = ride skill (u64 level<<32 | SkillTable id): 24000710 ->
#   2110323 = the T1-4 ride request. Ride buff = that skill's SrBuff (skill catalog; 2110323 -> 1011103 captured).
VEHICLE_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'T1', 'VehicleTable.json')
SKILL_CATALOG = os.path.join(HERE, '..', '..', 'analysis', 'catalog', 'skill-catalog.json')
_cls, _veh, _srbuff = None, None, None


def item_class(item):
    """(b45 ItemClass, b23 isCashItem) from the T1 ItemTable."""
    global _cls
    if _cls is None:
        _cls = {r['id']: (r.get('b45'), r.get('b23')) for r in json.load(open(ITEM_TABLE, encoding='utf-8'))} \
            if os.path.exists(ITEM_TABLE) else {}
    return _cls.get(item, (None, None))


def vehicle_for_capsule(item):
    b45, cash = item_class(item)
    if b45 != 93:
        return None
    return item % 10000 + (24010000 if cash else 24000000)


def vehicles():
    """{vehicle id: ride skill u64} (VehicleTable b5[0])."""
    global _veh
    if _veh is None:
        _veh = {}
        if os.path.exists(VEHICLE_TABLE):
            for r in json.load(open(VEHICLE_TABLE, encoding='utf-8')):
                b5 = r.get('b5') or []
                if b5 and isinstance(b5[0], int):
                    _veh[r['id']] = b5[0]
    return _veh


def skill_buffs(skill):
    global _srbuff
    if _srbuff is None:
        _srbuff = {}
        if os.path.exists(SKILL_CATALOG):
            for r in json.load(open(SKILL_CATALOG, encoding='utf-8'))['skills']:
                ids = ((r.get('B_buffs') or {}).get('srbuff_ids')) or []
                if ids:
                    _srbuff[r['skill_id']] = ids
    return _srbuff.get(skill, [])


# ---- equipment (analysis: WORK.md 2026-10-01 "장비 이동"; all from the T1 client, static) ------------------------------
# slot numbers (0x4502f0 / 0x4503a0): 0..29 worn (EquipSlotType), 200..1399 six bags of 200 (24 used each),
#   1400.. bank (category 3).  EquipSlotType names: table 0xe7e738 (value = index - 1).
EQUIP_SLOT = ['body', 'hair', 'eye', 'skin', 'mouth', 'ear', 'expression', 'cap', 'glove', 'upper', 'lower', 'back', 'foot',
              'neck', 'finger1', 'finger2', 'mainHand', 'subHand', 'capOv', 'gloveOv', 'upperOv', 'lowerOv', 'backOv', 'footOv',
              'neckOv', 'finger1Ov', 'finger2Ov', 'mainHandOv', 'subHandOv', 'earOv']
# ItemClass -> (slot, overlay slot): 0x521bb0 (jump tables 0x521cd0 / 0x521c8c); overlay = ItemTable b19 isOverlayEquip
CLASS_SLOT = {**{c: (16, 27) for c in list(range(16, 35)) + [36, 37, 38]}, 35: (17, 28), 39: (17, 28), 57: (17, 28),
              40: (9, 20), 41: (9, 20), 42: (9, 20), 43: (10, 21), 44: (12, 23), 45: (7, 18), 46: (2, 2), 47: (5, 29),
              48: (8, 19), 49: (4, 4), 50: (11, 22), 51: (1, 1), 52: (0, 0), 53: (3, 3), 54: (6, 6), 55: (14, 25), 56: (13, 24)}
SECOND_RING = {14: 15, 25: 26}           # 0x4f7543: a ring goes to finger2(Ov) when finger1(Ov) is taken


def slot_kind(slot):
    if 0 <= slot < 30:
        return 'worn'
    if 200 <= slot < 1400 and (slot - 200) % 200 < BAG_SIZE:
        return 'bag'
    if 1400 <= slot < 1400 + 24:
        return 'bank'
    return None


_equip = None


def equip_info(item):
    """(ItemClass b45, isOverlayEquip b19, min level b38, max level b39, jobs b40, gender b41) from the T1 ItemTable.
    Struct offsets CONFIRMED by tools/item_struct_offsets.py: b38 +0x90, b41 +0xa8, b45 +0xc4, b19 +0x44; b39 (+0x94) and
    b40 (+0x98 job vector: [n, job id bytes], Narin gear 0x1f..0x24 incl. the character's job 31) LIKELY."""
    global _equip
    if _equip is None:
        _equip = {}
        if os.path.exists(ITEM_TABLE):
            for r in json.load(open(ITEM_TABLE, encoding='utf-8')):
                jobs = r.get('b40')
                jl = list(bytes.fromhex(jobs[1])) if isinstance(jobs, list) and len(jobs) > 1 and isinstance(jobs[1], str) else None
                _equip[r['id']] = (r.get('b45'), bool(r.get('b19')), r.get('b38') or 0, r.get('b39') or 0, jl, r.get('b41') or 0)
    return _equip.get(item)


def equip_slots(item):
    """worn slots this item may occupy (0x521bb0 + ring rule), [] if not equipment."""
    info = equip_info(item)
    if not info or info[0] not in CLASS_SLOT:
        return []
    s = CLASS_SLOT[info[0]][1 if info[1] else 0]
    return [s, SECOND_RING[s]] if s in SECOND_RING else [s]


def equip_check(item, slot, level, job, slots=None):
    """client equip rules 0x99ad40: gender (+0xa8, not checked here: the character's gender encoding is UNKNOWN),
    job list (+0x98) -> 0x1d, min level (+0x90) -> 0x1b, max level (+0x94) -> 0x1c; plus the slot rule.
    -> None if allowed, else the reason."""
    ok = equip_slots(item)
    if slot not in ok:
        return 'item %d (class %s) cannot go to worn slot %d %s (allowed %s)' % (
            item, (equip_info(item) or [None])[0], slot, EQUIP_SLOT[slot], [EQUIP_SLOT[x] for x in ok])
    cls, ov, lo, hi, jobs, gender = equip_info(item)
    if jobs and job is not None and job not in jobs:
        return 'job %s not in item job list %s (0x1d)' % (job, jobs)
    if lo and level is not None and level < lo:
        return 'character level %s < item min level %d (0x1b)' % (level, lo)
    if hi and level is not None and level > hi:
        return 'character level %s > item max level %d (0x1c)' % (level, hi)
    return None


# ---- durability / repair (analysis/reports/durability-repair.md; T1 client static + T1-4 / T2 captures) ---------------
# Item record (reader 0xa24f30; the same record in PrChaSelect, kind 3 and kind 7 entries):
#   [u8 flags] 1: [u32 item]  2: [vint count] (else 1)  4: equipment object (0x974e90)  8: [u64 serial]
#              0x10: [u16][u16]  0x20: [4 B]  0x40: [4 B]  0x80: [vint]
#   equipment object: [u16 sub] 1: [u32 ItemStatPreset id] (+8)  2: [u8]  4: [i16 durability] (+0xe)  8: [u8]
#              0x10: [u8]  0x20: variable (0x9751b0)  0x40: sockets [u8][u8 n] n x [u8 idx][u32 gem item] (0x973fc0)
#              0x80: [u32] (+0x3c)  0x100 / 0x200 / 0x400: variable (0x9740e0 / 0x974490 / 0x974250)
#   -> durability follows only fixed-size fields, so it can be located and patched in any record.
#   Max durability is NOT on the wire: ItemTable b52 (+0xfc, read by the cost function 0x9933a0).
GAMEDB_T1 = os.path.join(HERE, '..', '..', 'extracted', 'T1', 'GameDb', '@th')
PRESET_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'T1', 'ItemStatPresetTable.json')


def _vint_len(b, p):
    c = b[p] >> 6
    return 5 if c == 3 else c + 1


def parse_record(rec):
    """-> dict(flags, item, count, sub, dur, dur_off, preset, gems, x3c, end) of a raw item record (rec may run on past
    the record). sub / dur / dur_off are None without an equipment object (flag 4) / durability field (sub 4); gems /
    x3c are None when they cannot be located (variable-size sub field 0x20 before them); end (record length) is None
    when a variable-size sub field (0x20, 0x100, 0x200, 0x400) is present."""
    flags, p = rec[0], 1
    out = dict(flags=flags, item=None, count=1, sub=None, dur=None, dur_off=None, preset=None, gems=None, x3c=None, end=None)
    if flags & 1:
        out['item'] = struct.unpack_from('<I', rec, p)[0]; p += 4
    if flags & 2:
        out['count'] = M.read_vint(rec, p)[0]; p += _vint_len(rec, p)
    if not flags & 4:
        out['end'] = _record_tail(rec, p, flags)
        return out
    sub = struct.unpack_from('<H', rec, p)[0]; p += 2
    out['sub'] = sub
    if sub & 1:
        out['preset'] = struct.unpack_from('<I', rec, p)[0]; p += 4
    if sub & 2:
        p += 1
    if sub & 4:
        out['dur_off'] = p
        out['dur'] = struct.unpack_from('<h', rec, p)[0]; p += 2        # movsx word +0xe
    p += (1 if sub & 8 else 0) + (1 if sub & 0x10 else 0)
    if sub & 0x20:
        return out
    gems = []
    if sub & 0x40:
        n = rec[p + 1]; p += 2
        for _ in range(n):
            gems.append(struct.unpack_from('<I', rec, p + 1)[0]); p += 5
    out['gems'] = gems
    out['x3c'] = struct.unpack_from('<I', rec, p)[0] if sub & 0x80 else 0
    p += 4 if sub & 0x80 else 0
    if not sub & 0x700:
        out['end'] = _record_tail(rec, p, flags)
    return out


def _record_tail(rec, p, flags):
    """end of the record after the equipment object: serial 8, [u16][u16], 4 B, 4 B, vint (0xa24f30 flags 8..0x80)."""
    p += (8 if flags & 8 else 0) + (4 if flags & 0x10 else 0) + (4 if flags & 0x20 else 0) + (4 if flags & 0x40 else 0)
    return p + _vint_len(rec, p) if flags & 0x80 else p


def new_record(item, count=1):
    """item record for an item the server creates. Equipment (ItemTable b52 > 0): [05][u32 item][u16 sub 0004][i16
    durability = max] - the record form of the T2 login entries (05 2133fb0b 0400 1e00). Others: [01][item] or
    [03][item][vint count] (kind 3 entry forms, T1 captures). Serial (flag 8) / presets are not generated."""
    mx = max_durability(item)
    if mx > 0:
        return b'' + struct.pack('<IHh', item, 4, mx)
    return b'' + struct.pack('<I', item) if count == 1 else b'' + struct.pack('<I', item) + M.vint(count)


def with_durability(rec, dur):
    r = parse_record(rec)
    if r['dur_off'] is None:
        raise ValueError('record has no durability field')
    b = bytearray(rec)
    struct.pack_into('<h', b, r['dur_off'], dur)
    return bytes(b)


_it = None


def _item_field(item, field):
    global _it
    if _it is None:
        _it = {r['id']: r for r in json.load(open(ITEM_TABLE, encoding='utf-8'))} if os.path.exists(ITEM_TABLE) else {}
    return (_it.get(item) or {}).get(field)


def max_durability(item):
    """ItemTable b52 (+0xfc: tools/item_struct_offsets.py). Captured: 201526001 and 2010x2001 = 30 (T1-4 repair,
    T2 login records), 201047003 = 40 (T1-4 kind 3)."""
    return _item_field(item, 'b52') or 0


def _xml_attrs(name, tag):
    import re
    txt = open(os.path.join(GAMEDB_T1, name), encoding='utf-8').read()
    m = re.search(r'<%s\b([^>]*)>' % tag, txt)
    return dict(re.findall(r'(\w+)="([^"]*)"', m.group(1))) if m else {}


_calc = None


def calc_db():
    """inputs of the client item value 0x9928b0 / repair cost 0x9933a0 (struct offsets from the ItemStatCalcDb loader):
    +0x400 shopPriceInit, +0x404 shopPriceEvMultiply, +0x278 + slot*4 itemValueModRateEquipSlot_* (Cap 7, Glove 8,
    Upper 9, Lower 10, Back 11, Foot 12, SubHand 17), +0x2f4 + type*4 weapon types (1 Onehand 2 Twohand 3 Subhand
    4 Throw 5 Longbow), +0x30c + type*4 accessories (1 Ring 2 Necklace 3 Ear), +0x43c + grade*4 repairCostModRate_*
    (1 Common .. 6 Relic); LevelDb ev by level (LevelDb +0x20)."""
    global _calc
    if _calc is None:
        import re
        a, v = _xml_attrs('ItemStatCalcDb.bml.xml', 'ItemStatCalcDb'), _xml_attrs('ItemStatCalcDb.bml.xml', 'ItemValueModRate')
        f = lambda d, k: float(d[k].lstrip('F'))
        ev = {int(l): int(e) for l, e in re.findall(r'<xp level="(\d+)"[^>]*\bev="(\d+)"',
                                                    open(os.path.join(GAMEDB_T1, 'LevelDb.bml.xml'), encoding='utf-8').read())}
        _calc = dict(
            init=f(a, 'shopPriceInit'), ev_mul=f(a, 'shopPriceEvMultiply'), ev=ev, max_level=max(ev),
            slot={s: f(v, 'itemValueModRateEquipSlot_' + n) for s, n in
                  ((7, 'Cap'), (8, 'Glove'), (9, 'Upper'), (10, 'Lower'), (11, 'Back'), (12, 'Foot'), (17, 'SubHand'))},
            weapon={t: f(v, 'itemValueModRate_' + n) for t, n in
                    enumerate(['Onehand', 'Twohand', 'Subhand', 'Throw', 'Longbow'], 1)},
            acc={t: f(v, 'itemValueModRate_' + n) for t, n in enumerate(['Ring', 'Necklace', 'Ear'], 1)},
            repair={g: f(a, 'repairCostModRate_' + n) for g, n in
                    enumerate(['Common', 'Uncommon', 'Rare', 'Epic', 'Artifact', 'Relic'], 1)})
    return _calc


# weapon type by ItemClass (0x5994b0, table 0x599500); accessory type (0x599530, table 0x599578)
WEAPON_TYPE = {16: 1, 17: 2, 18: 4, 19: 4, 20: 1, 21: 2, 22: 2, 23: 1, 24: 2, 25: 2, 26: 1, 27: 1, 28: 2, 29: 4, 30: 1,
               31: 2, 32: 1, 33: 1, 34: 5, 35: 3, 36: 2, 37: 2, 38: 2, 57: 3}
ACC_TYPE = {46: 4, 47: 3, 49: 4, 51: 4, 52: 4, 53: 4, 54: 4, 55: 1, 56: 2}
SLOT_VALUE_CLASSES = set(range(39, 46)) | {48, 50}          # 0x9928b0 jump table 0x9929a4: x equip-slot rate


def _f32(x):
    return struct.unpack('<f', struct.pack('<f', x))[0]


def item_value(item):
    """client 0x9928b0(item, 0): f32(ev[b44 level] x shopPriceEvMultiply + shopPriceInit) x type rate, then
    trunc(v x 0.01 + 0.5) x 100. -> (value, None) or (None, reason) if the client's rate for that type is not known."""
    info = equip_info(item)
    if not info or info[0] not in CLASS_SLOT:
        return 0, None                                  # 0x521bb0 == -1 -> 0
    cls, ov = info[0], info[1]
    slot = CLASS_SLOT[cls][1 if ov else 0]
    c = calc_db()
    lvl = min(max(_item_field(item, 'b44') or 0, 0), c['max_level'])
    if lvl not in c['ev']:
        return None, 'LevelDb has no ev for level %d' % lvl
    v = _f32(c['ev'][lvl] * _f32(c['ev_mul']) + _f32(c['init']))
    if cls in WEAPON_TYPE:
        rate = c['weapon'][WEAPON_TYPE[cls]]
    elif cls in SLOT_VALUE_CLASSES:
        rate = c['slot'].get(slot)
        if rate is None:
            return None, 'item value rate of equip slot %d %s UNKNOWN (not loaded from ItemStatCalcDb)' % (slot, EQUIP_SLOT[slot])
    elif cls in ACC_TYPE:
        rate = c['acc'].get(ACC_TYPE[cls])
        if rate is None:
            return None, 'item value rate of accessory type %d UNKNOWN' % ACC_TYPE[cls]
    else:
        rate = None                                     # 0x9928b0 applies no rate
    if rate is not None:
        v = _f32(v * _f32(rate))
    return int(v * float(_f32(0.01)) + 0.5) * 100, None


_presets = None


def preset_grade(preset):
    """ItemStatPresetTable b3 = preset +0x10 (DTTB reader under Unicorn) = the grade 0xa24210 uses for preset items."""
    global _presets
    if _presets is None:
        _presets = {r['id']: r.get('b3') for r in json.load(open(PRESET_TABLE, encoding='utf-8'))} \
            if os.path.exists(PRESET_TABLE) else {}
    return _presets.get(preset)


def repair_cost(rec):
    """client repair cost (0xa24210 -> 0x9933a0) of one item record -> (cost, None) or (None, reason).
      0 if max (b52) <= 0 or durability >= max
      cost = max(1, ceil(f32(value x repairCostModRate[grade] x f32(1 - dur/max) x gem x mult))) x count
      grade = ItemStatPreset b3 for preset records (sub 1), else ItemTable b46 (default 1 = common; DTTB reader)
    Captured: T1-4 201526001 (class 37 twohand, L1, common) 29/30 -> 9: value 800, product 8.0000007 -> f32 8.00000095
    -> ceil 9. Refused (no capture): socket gems (x GameConstDb RepairCost[gem grade]), equipment +0x3c != 0 (x 1.05),
    records whose sockets cannot be located."""
    import math
    r = parse_record(rec)
    item, dur = r['item'], r['dur']
    mx = max_durability(item) if item else 0
    if mx <= 0 or dur is None or dur >= mx:
        return 0, None
    if r['gems'] is None:
        return None, 'equipment sub field 0x20 present: sockets / +0x3c not located (layout UNKNOWN)'
    if r['gems'] or r['x3c']:
        return None, 'socket gems %s / +0x3c=%s: those cost factors are not captured (UNKNOWN)' % (r['gems'], r['x3c'])
    grade = preset_grade(r['preset']) if r['preset'] else (_item_field(item, 'b46') or 1)
    rate = calc_db()['repair'].get(grade)
    if rate is None:
        return None, 'grade %s has no repairCostModRate' % grade
    value, why = item_value(item)
    if why:
        return None, why
    loss = _f32(1.0 - dur / mx)
    return max(1, int(math.ceil(_f32(value * _f32(rate) * loss)))) * r['count'], None


_gc = None


def game_const():
    """GameConstDb durability values (T1 = T2 = K): durabilityLossChanceAtk 0.005, ..AtkLvlPenalty 0.005, ..Def 0.01,
    ..DefLvlPenalty 0.01, durabilityLossDeathPenalty 20, ..Protected 14. The client only loads them (+0x1a4..+0x1b8)."""
    global _gc
    if _gc is None:
        _gc = {k: float(v) for k, v in _xml_attrs('GameConstDb.bml.xml', 'GameConstDb').items() if k.startswith('durabilityLoss')}
    return _gc
