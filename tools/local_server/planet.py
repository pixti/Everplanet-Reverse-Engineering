"""My planet (analysis/world/features/myplanet.md) - own planet only. Packet forms from T1-20261003-201302 /
T1-20261004-013539, data from the K PlanetDb.

  enter    PuPlanetEnter [u32 owner][0] -> PdChaMoveZone 157 B: zoneKey [u32 3][u32 owner][8 B 0], map 0, position
           (34, 39, 0), tail = the T1 bytes with the planet block [u32 owner][wstr owner name][wstr planet name][50 B
           settings] spliced in (block length u32 in front). After the ack: PdNpcAppear x7 (0x701FE000.., fixed NPC ids /
           positions) + PdReactorAppear 0x701FE006 (spring 15000007) + buff 'star blessing' (PlanetDb level 5 bonusBuffId
           1013001, StatArchive buff element).
  leave    PqPlanetLeave -> PrPlanetLeave [0] + PdChaMoveZone back to the position before the first entry
  create   PqPlanetCreate [wstr name][u8][u8][u8] -> PrPlanetCreate [u32 0][u8 0][u16 0]
  vault    PqInvenDeposit / PqInvenWithdraw [u32 amount][u32 vault][u32 bag] -> Pr* [u32 0][inventory: kind 1 bag money,
           kind 2 vault money]
  board    PqPlanetBoardLoad [owner] -> PrPlanetBoardLoad [0][owner][n] + n x [kind][wstr body][author][wstr name][u32 unix
           time][u16 secret]   (record form checked with the original reader)
           PqPlanetBoardPost [owner][kind][wstr body][u16 secret] -> PrPlanetBoardPost [0][owner][post no] (kind 1 = the
           owner's welcome, number 1, overwritten; kind 0 = visitor post, next number)
  ranking  PqPlanetGetRanking [tab][0] -> PrPlanetGetRanking [0][tab][0][0] (empty list, form checked with the reader)
  spring   reactor 15000007 PiPlanetDailyGift: once a day (else refused, message 437 = T1); idx -1 = PlanetDb WellList item
           of the planet level, idx 0.. = WellAdditionalList (pb roll)
"""
import os, re, struct, time
from wire import msg, u8, u16, u32, wstr, server_tick_ms

HERE = os.path.dirname(os.path.abspath(__file__))
PLANETDB = os.path.join(HERE, '..', '..', 'extracted', 'official', 'GameDb', '@kr', 'PlanetDb.bml.xml')

T1_ENTER = bytes.fromhex(
    '057a6e6b03000000ff08000000000000000000000000000000000000ff080000000000000000084200001c4200000000ffffffff0000000000'
    '000000000000000000000000000150000000ff0800000300000088d798b0e5b00600000088d798b0e5b00cd598b7dbb20501000000000000'
    '0000000000000000000000000200000001010003040002020001010000000000000000000000000000000000')
BLOCK_AT = T1_ENTER.index(bytes.fromhex('50000000ff08000003000000')) + 4      # planet block (after its u32 length)
BLOCK_LEN = 80
SETTINGS = T1_ENTER[BLOCK_AT + 4 + 4 + 6 + 4 + 12:BLOCK_AT + BLOCK_LEN]   # after owner, '히나냥', '히나냥플래닛'
ENTER_POS = (34.0, 39.0, 0.0)

# planet objects (T1 6604.37, identical on every entry): (slot, NPC id, x4, y4)
NPCS = [(0, 4000029, 157, 143), (1, 4000001, 152, 149), (2, 4000002, 137, 176), (3, 4000008, 127, 154),
        (4, 4000012, 111, 173), (5, 4000013, 169, 146), (7, 4000004, 65, 64)]
SPRING_INST, SPRING_ID = 0x701FE006, 15000007
T1_SPRING_APPEAR = bytes.fromhex('c3039c3d06e01f70c7e1e40000000000ffffffffd252e141d4c41c42000000000000803f0000000000000000000000'
                                 '000000803f000000005977087c00000000000000000000')
SPRING_CLOCK_AT = 56
DAILY_REFUSED = 437


def inst(slot):
    return 0x701FE000 | slot


def zone_key(owner):
    return u32(3) + u32(owner) + b'\0' * 8


def enter_move_zone(owner, owner_name, planet_name, player, field2):
    block = u32(owner) + wstr(owner_name) + wstr(planet_name) + SETTINGS
    head = msg('PdChaMoveZone', zone_key(owner), u32(0), u32(field2), u32(player), u32(0), struct.pack('<3f', *ENTER_POS))
    return head + T1_ENTER[48:BLOCK_AT - 4] + u32(len(block)) + block + T1_ENTER[BLOCK_AT + BLOCK_LEN:]


def spring_appear():
    b = bytearray(T1_SPRING_APPEAR)
    struct.pack_into('<I', b, SPRING_CLOCK_AT, server_tick_ms())
    return bytes(b)


_db = None


def db():
    global _db
    if _db is None:
        s = open(PLANETDB, encoding='utf-8').read() if os.path.exists(PLANETDB) else ''
        wells = [(int(a), int(b)) for a, b in re.findall(r'<WellLevel level="(\d+)" wellItemId="(\d+)"', s)]
        extra = []
        for m in re.finditer(r'<WellItem ([^/]*)/>', s):
            a = dict(re.findall(r'(\w+)="([^"]*)"', m.group(1)))
            extra.append((float(a.get('pb', 'F1').lstrip('F')), int(a['itemId']), int(a.get('count', 1))))
        lv = re.search(r'<PlanetLevel initialLevel="(\d+)"', s)
        buffs = {int(a): int(b) for a, b in re.findall(r'<xp level="(\d+)"[^>]*bonusBuffId="(\d+)"', s)}
        _db = dict(wells=wells, extra=extra, initial_level=int(lv.group(1)) if lv else 1, buffs=buffs)
    return _db


def well_item(level):
    it = None
    for lv, item in db()['wells']:
        if level >= lv:
            it = item
    return it


def daily_gift(idx, level, rng):
    """-> (item, count) or None for one PiPlanetDailyGift index."""
    if idx < 0:
        it = well_item(level)
        return (it, 1) if it else None
    ex = db()['extra']
    if idx >= len(ex):
        return None
    pb, item, cnt = ex[idx]
    return (item, cnt) if rng.random() < pb else None


def today():
    return time.strftime('%Y-%m-%d')        # PlanetDb resetHour 0 (local day)


def board_record(p):
    return u32(p['kind']) + wstr(p['body']) + u32(p['author']) + wstr(p['author_name']) + u32(p['time']) + u16(p.get('secret', 0))
