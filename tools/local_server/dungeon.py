"""Instance dungeons (analysis/world/features/dungeon.md).

T1 2026-10-04 (i1 '지붕 없는 동굴' entry / death / clear / exit, i2 '직업 훈련장' entry x2):
  C PqQueryDungeonStatus [u32 dungeon]            -> S PrQueryDungeonStatus [u32 dungeon][u32 a][u32 b]
       first visit [N][0][0] (3/3); i2 after a stay [2][73,088][120,550] (meaning SUSPECTED: times) -> always [N][0][0]
  C PuEnterDungeon [u32 portal][u32 dungeon][u32 flag 1/0] -> S PdChaMoveZone (73 B portal form, zoneKey type 2,
       map 0x400000|N<<10|L<<3|V) at the map file '#start' dummy (i1 1/1, i2 (80.01, 80.27) 2/2)
  zone ack -> map objects (field rules, i1 38/38 identical) + mapBuffId buff + PdDunNormalMissionProgressOnEnter
  mission kill -> PdDunNormalMissionProgressOnEnter + OnUpdate [idx][count][goal]; all done -> PdDungeonClear x2,
       PdDunNormalResult, PdDungeonRankUpdate, signal 'clear' to the map's reactors (exit gate, reward arrows),
       exit PdPortalAppear (43 B position form) at the '... 출구' reactor -> PuEnterPortal -> MapDb rebirthMapId map
  death -> PdOpenRebirthDlg [0][EXP lost 142][0], PuCharRebirth [5] -> same instance '#start' + buff 1023003 60 s
"""
import os, re, struct, threading
from wire import msg, u8, u16, u32

HERE = os.path.dirname(os.path.abspath(__file__))
DUN_TABLE = os.path.join(HERE, '..', '..', 'extracted', 'official', 'GameDb', '@kr', 'DunNormalTable.bml.xml')
EXIT_INST = 0x70000E38          # T1 exit portal instance (1/1); further ones count up
REVIVE_BUFF = 1023003           # '기절 후유증' 60 s (BuffTable b12), T1 dungeon revive 1/1
_tab = None


def table():
    """DunNormalTable -> {id: dict(name, entrance, layers=[[(type, id, goal, desc)]], money=(min, max))}"""
    global _tab
    if _tab is None:
        _tab = {}
        if os.path.exists(DUN_TABLE):
            s = open(DUN_TABLE, encoding='utf-8').read()
            for m in re.finditer(r'<DunNormal ([^>]*?)/?>(.*?)(?=<DunNormal |</DunNormalTable>)', s, re.S):
                a = dict(re.findall(r'(\w+)="([^"]*)"', m.group(1)))
                body = m.group(2)
                layers = []
                for lm in re.finditer(r'<EachLayerMission>(.*?)</EachLayerMission>', body, re.S):
                    ms = []
                    for x in re.finditer(r'<DunNormalMission ([^>]*)/>', lm.group(1)):
                        b = dict(re.findall(r'(\w+)="([^"]*)"', x.group(1)))
                        ms.append((b.get('type'), int(b.get('id') or 0), int(b.get('goalCount') or 1), b.get('desc', '')))
                    layers.append(ms)
                rw = re.search(r'<DungeonRewardTable ([^>]*)>', body)
                r = dict(re.findall(r'(\w+)="([^"]*)"', rw.group(1))) if rw else {}
                _tab[int(a['id'])] = dict(name=a.get('name'), entrance=a.get('entranceMapId'), layers=layers,
                                          money=(int(r.get('moneyMin', 0)), int(r.get('moneyMax', 0))))
    return _tab


def missions(dun, layer=1):
    d = table().get(dun) or {}
    ls = d.get('layers') or []
    return ls[layer - 1] if 0 < layer <= len(ls) else []


# ---- messages ----------------------------------------------------------------------------------------------------
def pr_query_dungeon_status(dun, a=0, b=0):
    return msg('PrQueryDungeonStatus', u32(dun), u32(a), u32(b))


def parse_enter(body):
    """PuEnterDungeon [u32 portal][u32 dungeon][u32 flag]"""
    return struct.unpack_from('<III', body, 4) if len(body) >= 16 else (None, None, None)


def mission_enter(pairs):
    """PdDunNormalMissionProgressOnEnter [u32 n][(u32 progress, u32 goal) x n]: T1 [1][0][1] (i1, one kill mission
    goal 1) at entry and again right before the clear. The original reader reads n pairs (2026-10-06: [2][0][11] for
    i5's two missions -> reader consumed 24 of 16 B = K client exit on entering 뜨거운 수렁; [2][0][11][0][1] 24/24)."""
    return msg('PdDunNormalMissionProgressOnEnter', u32(len(pairs)), b''.join(u32(p) + u32(g) for p, g in pairs))


def mission_update(idx, count, goal):
    """PdDunNormalMissionProgressOnUpdate [u32 mission index][u32 count][u32 goal]  (T1 [0][1][1])"""
    return msg('PdDunNormalMissionProgressOnUpdate', u32(idx), u32(count), u32(goal))


def dungeon_clear(dun, layer, difficulty, last):
    """PdDungeonClear 16 B: T1 [1][1][1][1] then [1][1][1][0] (i1). SUSPECTED [dungeon][layer][difficulty][flag]."""
    return msg('PdDungeonClear', u32(dun), u32(layer), u32(difficulty), u32(last))


def dun_normal_result(a=15, b=16, c=0):
    """PdDunNormalResult 12 B: T1 [15][16][0] (meaning UNKNOWN) - sent as captured."""
    return msg('PdDunNormalResult', u32(a), u32(b), u32(c))


def dungeon_rank_update(rank=5):
    """PdDungeonRankUpdate [u32]: T1 5 (meaning UNKNOWN) - sent as captured."""
    return msg('PdDungeonRankUpdate', u32(rank))


def exit_portal_appear(inst, x, y):
    """PdPortalAppear 43 B position form (T1 1/1): [inst][u16 x*4][u16 y*4][u8 0][f32 x4 orient 1,0,0,0][u32 target 0]
    [u32 0][u8 0][u8 1][wstr ''] - x, y truncated (T1 495, 228 = reactor (123.83, 57.21) x4)."""
    return msg('PdPortalAppear', u32(inst), u16(int(x * 4)), u16(int(y * 4)), u8(0), struct.pack('<4f', 1.0, 0.0, 0.0, 0.0),
               u32(0), u32(0), u8(0), u8(1), u32(0))


def reward_table(dun):
    """DungeonRewardTable of difficulty 1 -> dict(money=(min, max), items=[(pb, item)], seed=item id)"""
    if not os.path.exists(DUN_TABLE):
        return None
    s = open(DUN_TABLE, encoding='utf-8').read()
    m = re.search(r'<DunNormal id="%d"[ >].*?(?=<DunNormal |</DunNormalTable>)' % dun, s, re.S)
    rw = m and re.search(r'<DungeonRewardTable ([^>]*)>(.*?)</DungeonRewardTable>', m.group(0), re.S)
    if not rw:
        return None
    a = dict(re.findall(r'(\w+)="([^"]*)"', rw.group(1)))
    items = [(float(pb), int(it)) for pb, it in
             re.findall(r'<DungeonRewardItem pb="F([\d.]+)">\s*<ItemDelta itemId="(\d+)"', rw.group(2))]
    return dict(money=(int(a.get('moneyMin', 0)), int(a.get('moneyMax', 0))), items=items,
                seed=int(a['starSeedItemId']) if a.get('starSeedItemId', '').isdigit() else None)


def reward(dun, sh, rng):
    """PiGiveDungeonReward -> (inventory entries, description)"""
    t = reward_table(dun) if dun else None
    if not t:
        return [], 'no DungeonRewardTable for dungeon %s' % dun
    ents, got = [], []
    lo, hi = t['money']
    if hi:
        money = rng.randint(lo, hi)
        ents.append(sh.inv.money_delta(money)); got.append('money %d' % money)
    for pb, item in t['items']:
        if rng.random() < pb:
            e, n = sh.inv.add(item, 1)
            if n:
                ents += e; got.append('item %d' % item)
            break                                    # one equipment item at most (T1 1/1)
    if t['seed']:
        e, n = sh.inv.add(t['seed'], 1)
        if n:
            ents += e; got.append('star seed %d' % t['seed'])
    return ents, ', '.join(got)
