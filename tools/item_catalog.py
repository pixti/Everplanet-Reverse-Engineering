"""Item Catalog (Data Catalog stage 2) - builds the full catalog of the T1 ItemTable. Read-only on all inputs.

Chain kept for every value:  raw field (bN, original value)  ->  interpretation (field definition / enum)
                              ->  status (CONFIRMED / LIKELY / UNKNOWN)  ->  evidence (rule id, capture)
Raw values are never replaced: `raw` holds b0..b68 exactly as decoded; every derived value names its source field.

Inputs
  analysis/dttb-json/T1/*.json         T1 tables decoded by the original deserializer (ItemTable = T2 byte-identical)
  analysis/dttb-json/T2/ItemTable.json  T2 ItemTable (existence check)
  analysis/dttb-json/ItemTable.json     K ItemTable (Korean reference names only)
  analysis/catalog/item-enums.json      exe enum arrays (tools/item_structure.py)
  analysis/catalog/item-flag-name-evidence.json  b15..b27 names from client structure (tools/item_flag_names.py)
  analysis/net/*/decoded.jsonl          T1 / T2 real-server captures (observed usage)
  extracted/official/Avatar             K avatar resources (icon existence)
Outputs
  analysis/catalog/item-field-definitions.json   b0..b68 interpretation, status, evidence, enum, captures, stats
  analysis/catalog/item-category-tree.json       ItemCategory 83 values: value/name/source + hierarchy (LIKELY)
  analysis/catalog/item-catalog.json             22943 items, structured (raw / classification / properties / xref / observed)
  analysis/catalog/item-catalog.csv              22943 rows, flat (derived columns + raw b0..b68 as JSON text)
  analysis/catalog/item-catalog-verify.json      verification results (round-trip etc.)

usage:  python tools/item_structure.py && python tools/item_catalog.py
"""
import collections, csv, glob, hashlib, json, os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
J = lambda *p: os.path.join(ROOT, *p)
CAT = J('analysis', 'catalog')
T1DIR = J('analysis', 'dttb-json', 'T1')
ITEM_REF = '0xea46cc'          # runtime id->record map of ItemTable (dttb-schema.md 8, 16861/16861)

# ------------------------------------------------------------------------------------------------------
# field definitions (b-number is the ONLY field identifier in the data; `interp` is a human label)
# status: CONFIRMED = verified by capture / client structure; LIKELY = strong pattern, not verified; UNKNOWN
# ------------------------------------------------------------------------------------------------------
E = {  # evidence rules (referenced by id)
    'enum_rule': 'exe enum name arrays: array position = numeric value (none=0); verified 7/7 on GameServiceType vs captured '
                 'PuNpcInteractService codes 02/09/0x0e/0x10/0x16/0x21/0x33 (item-table-structure.md 1)',
    'folder_rule': 'ID digits 4-5 (groups 201/251) = exe avatar folder list 01Upper..53FireGauntlet; path Equip/%s/E%06d, '
                   'Overlay/%s/V%06d exists in resources (201526001 -> Equip/52ThunderHammer/6/E526001.ava)',
    'cap_price_buy': 'T1-1 PqShopBuy [0x70102001, 203010001, 0, 5, 200] -> PrShopBuy money -200; b53(203010001)=40; '
                     'T2-C same request; localhost request [.., 203020001, 2, 1, 120], b53(203020001)=120',
    'cap_price_sell': 'T1-1 PqShopSell [406,5] (203010001) -> PrShopSell +50 = 5*40/4; T1-4 PqShopSell [1001,5] (202010004) '
                      '-> +75 = 5*60/4 (x2), PrShopRebuy -75',
    'cap_use_time': 'T1-1 PuCharActivity_UseItem 231002000 -> PqInvenUse +2000 ms (b30=2000); T1-4 203065173 -> +2500 ms (b30=2500)',
    'cap_use_skill': 'T1-4 PuCharUseSkill_Buff skill 2119009 lv1 from inventory slot; only 203031003 has b28=2119009,b29=1. '
                     'T2 PuCharUseSkill_Buff/Heal 2111101/2111102/2111103 from slots 400-402',
    'cap_use_script': 'T1-1 231002000 b32 PiQuestAchieve(quest 20) -> PdQuestUpdateMission(20) after PrInvenUse; '
                      'T1-4 203065173 b32 PiRandomItemGive lists 203080710 -> PrInvenUse grants 203080710',
    'b2_resource': 'equipment/overlay items without their own icon in K resources: 5076 have b2, and the b2 item icon exists for '
                   '5076/5076; items with their own icon carry b2 only 31/5112 times; b2 item has the same equip type 5101/5107 '
                   '-> b2 = item whose model/icon is reused (client code not traced)',
    'cap_repair': 'T1-4 PrRepair 201526001 carries 30 = b52(201526001)',
    'name_material': 'K names: b43=1 -> 갑옷 158/흉갑 101, b43=2 -> 로브 86, b43=3/4 -> 가죽 43 (item-table-structure.md 3)',
    'name_gender': 'K names: b41=1 -> 남자/남성 15, 여자 0; b41=2 -> 여자/여성 28, 남자 0',
    'name_grade': 'value range 2..6 = ItemGrade uncommon..relic, value 1 (common) never stored; b46=5 names carry "(유물)" (artifact)',
    'class_consistency': 'b45 = ItemClass: range 2..125 within enum 0..125; agrees with ID folder code (33/37 sub-codes 100 %); '
                         '208=monsterCard 202/202, 207=furni 396/399; captures: 203080710 vehicleCapsule -> PdVehicleAcquired',
    'flag_struct_offset': 'client structure (tools/item_flag_names.py -> item-flag-name-evidence.json): the original DTTB record '
                          'reader writes b15..b27 as 1-byte values to item record +0x40..+0x4c, and the XML attribute loader of the '
                          'same exe (0x997ac0..0x9984e3) writes isShownAsQuestItem..isPoloItem to the same offsets (13/13)',
    'world_drop_pool': 'b21=1 on 1,120 items = 1,072 equipment (armor 855, weapon 197, ornament 20) + food 30 + potion 18; these '
                       'families equal the selector rows of GameConstDbLocal WorldItemDropTable (weaponGrade/armorGrade/'
                       'ornamentGrade/itemClass potion,food); overlap with MonsterTable b31 normal drops 0, quest drops 0 '
                       '(world-drop-catalog.json)',
}
# b15..b27: names confirmed from the client structure; what the flag does at runtime is a separate status (behaviour)
FLAG_NAMES = ['isShownAsQuestItem', 'isWithdrawableQuestItem', 'isInalienable', 'isReusable', 'isOverlayEquip', 'isNoRndStat',
              'isWorldDrop', 'isForceIssuedSn', 'isCashItem', 'isOverlayDecomposable', 'isNotExtenderble', 'isActiveInQuickSlot',
              'isPoloItem']
FLAG_BEHAVIOUR = {  # field -> (behaviour status, basis); everything else UNKNOWN
    'b15': ('LIKELY', '1805/1815 of group 231 (quest items); row-level is_quest_item keeps its previous LIKELY basis'),
    'b21': ('LIKELY', 'world_drop_pool'),
}
F = {  # field: (interp, status, evidence ids / text, enum)
    'b0': ('name', 'LIKELY', ['string on every record; K ItemTable same id = Korean item name'], None),
    'b1': ('description', 'LIKELY', ['sentence text'], None),
    'b2': ('resource_source_item', 'LIKELY', ['values are ItemTable ids (reference CONFIRMED)', 'b2_resource'], None),
    'b3': ('effect_path', 'UNKNOWN', ['Fx/Etc/StarBox* paths, usage UNKNOWN'], None),
    'b7': (None, 'UNKNOWN', ['1..10000, mostly group 231'], None),
    'b8': ('max_stack', 'LIKELY', ['absent on all equipment (201), present on consumables/materials; captures: stacks of 5 within b8'], None),
    'b9': ('bind_type', 'LIKELY', ['value range {2,3} = ItemBindType bindWhenGet/bindWhenUse (enum_rule); noBind(1) never stored'], 'ItemBindType'),
    'b12': (None, 'UNKNOWN', ['float bit patterns'], None),
    **{'b%d' % (15 + i): (n, 'CONFIRMED', ['flag_struct_offset'] + (['1805/1815 of group 231; exe tooltip key "questItem"'] if i == 0 else [])
                          + (['world_drop_pool'] if n == 'isWorldDrop' else []), None) for i, n in enumerate(FLAG_NAMES)},
    'b28': ('use_skill_id', 'CONFIRMED', ['cap_use_skill'], None),
    'b29': ('use_skill_level', 'LIKELY', ['captured skill u64 high dword = level = b29 (203031003)'], None),
    'b30': ('use_cast_time_ms', 'CONFIRMED', ['cap_use_time'], None),
    'b31': ('use_action_label', 'LIKELY', ['present on the same records as b30'], None),
    'b32': ('use_effect_script', 'CONFIRMED', ['cap_use_script'], None),
    'b33': ('equip_buff_attach', 'LIKELY', ['PiBuffAttach objects, group 201 only; trigger UNKNOWN'], None),
    'b34': ('equip_buff_detach', 'LIKELY', ['PiBuffDetach objects, group 201 only; trigger UNKNOWN'], None),
    'b35': ('use_description', 'LIKELY', ['text present with use data'], None),
    'b36': ('sound_path', 'UNKNOWN', ['Sound/... paths, usage UNKNOWN'], None),
    'b38': ('level_a', 'LIKELY', ['1..100, mostly group 201; equals b44 on 4715/5945 records; which level (required/item) UNKNOWN'], None),
    'b40': (None, 'UNKNOWN', ['[n, bytes] small integer list; decoding with exe JobClass order gives mixed classes'], None),
    'b41': ('gender_restriction', 'LIKELY', ['exe enum none/male/female', 'name_gender'], 'Gender(none,male,female)'),
    'b43': ('armor_material', 'CONFIRMED', ['enum_rule', 'only on armor ItemClasses', 'name_material'], 'ArmorMaterial'),
    'b44': ('level_b', 'LIKELY', ['exe enum has itemLv; equals b38 mostly; exact meaning UNKNOWN'], None),
    'b45': ('item_class', 'CONFIRMED', ['enum_rule', 'class_consistency'], 'ItemClass'),
    'b46': ('grade', 'LIKELY', ['enum_rule', 'name_grade'], 'ItemGrade'),
    'b48': ('enum_e7b828_12', 'LIKELY', ['value <-> item kind agreement CONFIRMED (shield=5 165/165, book=12 21/21, ring=10, necklace=11, '
                                        'food=14, potion=9, herb=15, armor material metal->4); purpose (sound/material family) UNKNOWN; '
                                        'enum has no name in client'], 'enum@e7b828+12'),
    'b49': ('stat_list_a', 'LIKELY', ['[n, statType, 0, float...] lists'], None),
    'b50': ('stat_list_b', 'LIKELY', ['[n, statType, 0, float...] lists'], None),
    'b51': ('skill_u64', 'LIKELY', ['(level<<32)|skill id, same form as captured skill u64'], None),
    'b52': ('max_durability', 'LIKELY', ['group 201 only, rises with level', 'cap_repair'], None),
    'b53': ('shop_price_unit', 'CONFIRMED', ['cap_price_buy', 'cap_price_sell (sell = b53/4 verified on 2 items only)',
                                             'values <= 1 and negative: meaning UNKNOWN'], None),
}
# fields present in the data but without an interpretation
for _b in ('b5', 'b6', 'b11', 'b13', 'b16', 'b17', 'b18', 'b19', 'b20', 'b21', 'b22', 'b23', 'b24', 'b25', 'b26', 'b27',
           'b37', 'b39', 'b42', 'b47', 'b54', 'b55', 'b56', 'b57', 'b58', 'b59', 'b60', 'b61', 'b62', 'b63', 'b64', 'b65',
           'b67', 'b68'):
    F.setdefault(_b, (None, 'UNKNOWN', ['no evidence'], None))

GROUP = {  # ID group -> label (LIKELY; basis = dominant ItemClass / resource path)
    201: ('equipment', 'ItemClass weapons/armor/accessories; resources Avatar/Equip (folder_rule)'),
    202: ('misc_material', 'no ItemClass on 268/272; K names = drops (조약돌, 뿌리); T1 drops 202010004/202010005'),
    203: ('consumable_use', 'ItemClass itemCapsule/potion/food/scrolls/vehicleCapsule'),
    204: ('ingredient', 'ItemClass herbs/ore/…Ingredient'),
    205: ('recipe', 'ItemClass *Recipe 495/495'),
    206: ('gem_stone_coin', 'ItemClass gem/magicStone/coin'),
    207: ('furniture', 'ItemClass furni 396/399'),
    208: ('monster_card', 'ItemClass monsterCard 202/202'),
    231: ('quest_item', 'b15 quest flag 1805/1815, ItemClass mostly absent'),
    251: ('overlay_avatar', 'resources Avatar/Overlay V%06d (folder_rule); includes hair/body/expression'),
    252: ('pet', 'ItemClass petEgg/expandMyPets/petAbilityReset'),
    253: ('utility_cash', 'ItemClass beauty*/itemCapsule/expand*; K names 확성기, 슬롯 확장권'),
    301: ('event', 'mixed ItemClass; K names gifts/event'), 302: ('event', 'mixed ItemClass'),
    304: ('event', 'mixed ItemClass'), 307: ('event', 'mixed ItemClass; K names [이벤트]'),
    399: ('dev_test', 'K names #개발용 / 테스트'),
}
# capture message -> observed usage (S2C messages carry ItemTable references decoded as {"ref": 0xea46cc})
USAGE_REF = {'PrShopBuy': 'shop_buy', 'PrShopSell': 'shop_sell', 'PrShopRebuy': 'shop_rebuy', 'PrQuestReport': 'quest_reward',
             'PrQuestAccept': 'quest_accept_grant', 'PrInvenUse': 'inventory_use_result', 'PrItemGet': 'pickup',
             'PdItemGet': 'pickup_notify', 'PrRepair': 'repair', 'PrChaSelect': 'character_snapshot',
             'PrChaList': 'character_snapshot', 'PrChaCreate': 'character_snapshot', 'PdChaAppear': 'other_character_appearance',
             'PdStatArchive': 'inventory_update', 'PdSkillCast': 'skill_cast_notify'}
# raw item ids at fixed positions (C2S requests / spawn messages)
USAGE_RAW = {'PuCharActivity_UseItem': (0, 'inventory_use_request'), 'PuInvenUseFuncItem': (1, 'func_item_use'),
             'PdItemSpawn': (1, 'drop_spawn'), 'PdItemAppear': (1, 'ground_item_appear')}
XREF_MEANING = {  # (table, field) -> (meaning, status, evidence)
    ('NpcTable', 'b9'): ('npc_shop_list', 'CONFIRMED', 'NPC 4010003 b9 contains 203010001 (T1-1 bought there) and 203020001 (localhost buy request there)'),
    ('QuestTable', 'b26'): ('quest_accept_item', 'CONFIRMED', 'quest 20 b26 = 231002000 = PrQuestAccept(20) grant (T1-1)'),
    ('QuestTable', 'b37'): ('quest_reward_item', 'CONFIRMED', 'quest 18 b37 = 203021101 = PrQuestReport(18) item (T1-1)'),
    ('QuestTable', 'b38'): ('quest_item_ref_b38', 'UNKNOWN', 'not observed'),
    ('RecipeTable', 'b8'): ('recipe_result', 'LIKELY', 'dttb-schema.md 8 (value pattern)'),
    ('RecipeTable', 'b9'): ('recipe_material', 'LIKELY', 'dttb-schema.md 8'),
    ('RecipeTable', 'b10'): ('recipe_material', 'LIKELY', 'dttb-schema.md 8'),
    ('AchvTable', 'b10'): ('achv_item_ref', 'UNKNOWN', 'not observed'),
    ('BingoTable', 'b2'): ('bingo_item_ref', 'UNKNOWN', 'not observed'),
    ('BingoTable', 'b3'): ('bingo_item_ref', 'UNKNOWN', 'not observed'),
}


def load(p):
    return json.load(open(p, encoding='utf-8'))


def walk_refs(v):
    if isinstance(v, dict):
        if v.get('ref') == ITEM_REF:
            yield v['id']
        for x in v.values():
            yield from walk_refs(x)
    elif isinstance(v, list):
        for x in v:
            yield from walk_refs(x)


def walk_ints(v):
    if isinstance(v, bool):
        return
    if isinstance(v, int):
        yield v
    elif isinstance(v, dict):
        for x in v.values():
            yield from walk_ints(x)
    elif isinstance(v, list):
        for x in v:
            yield from walk_ints(x)


def en(enums, name, raw, status, field):
    """decoded enum value with its provenance - raw value always kept."""
    if raw is None:
        return None
    vals = enums[name]['values']
    ok = isinstance(raw, int) and 0 <= raw < len(vals)
    return dict(raw_field=field, raw_value=raw, decoded=vals[raw] if ok else None, enum=name,
                enum_source='GameClient.exe(T1) %s idx %d' % (enums[name].get('table_va', ''), enums[name].get('start', 0)),
                status=status if ok else 'UNKNOWN')


# ---------------------------------------------------------------- category tree (ItemCategory, 83)
def category_tree(enums):
    names = enums['ItemCategory']['values']
    top = {'weapon', 'armor', 'accessory', 'consume', 'recipe', 'ingredient'}
    mats = ('metal', 'cloth', 'softLeather', 'hardLeather')
    nodes, sec, sub = [], None, None
    for v, n in enumerate(names):
        if n == 'none':
            parent = None
        elif n == 'all':
            parent = None
        elif n in top:
            parent, sec, sub = 'all', n, None
        elif sec == 'weapon' and n.startswith('weapon'):
            parent, sub = 'weapon', n
        elif sec == 'armor' and n.endswith('Armor') and n[:-5] in mats:
            parent, sub = 'armor', n
        elif sec == 'armor' and any(n.startswith(m) for m in mats):
            parent = sub
        elif sec == 'armor':
            parent = 'armor'
        elif sec == 'accessory' and n in ('ring', 'necklace', 'ear'):
            parent = 'accessory'
        elif sec in ('consume', 'recipe', 'ingredient') and n not in ('furni', 'overlay', 'misc'):
            parent = sec
        elif sec == 'weapon' and sub:
            parent = sub
        else:
            parent, sec, sub = 'all', None, None
        nodes.append(dict(value=v, name=n, value_status='CONFIRMED',
                          enum_source='GameClient.exe(T1) ItemCategory table 0x%s idx %d' % (
                              enums['ItemCategory']['table_va'][2:], enums['ItemCategory']['start'] + v),
                          parent=parent, hierarchy_status='LIKELY' if parent else ('ROOT' if n == 'all' else 'n/a'),
                          hierarchy_basis='position in the exe array (header entries weapon/armor/... precede their members); '
                                          'no client code computing parents was traced'))
    # a member right after two consecutive headers (weaponMagician, weaponBomby, staff) cannot be placed by order alone
    for i, x in enumerate(nodes):
        if i >= 2 and x['parent'] == nodes[i - 1]['name'] and nodes[i - 1]['parent'] == nodes[i - 2]['parent']                 and nodes[i - 2]['name'].startswith('weapon') and nodes[i - 2]['name'] != 'weapon':
            x['hierarchy_status'] = 'AMBIGUOUS'
            x['alt_parent'] = nodes[i - 2]['name']
            x['hierarchy_basis'] += '; follows two consecutive headers (%s, %s)' % (nodes[i - 2]['name'], nodes[i - 1]['name'])
    byname = {x['name']: x for x in nodes}
    for x in nodes:
        path, p = [x['name']], x['parent']
        while p:
            path.insert(0, p); p = byname[p]['parent']
        x['path'] = '/'.join(path)
    return nodes


def class_to_category(cls_name, material_name, tree_by_name):
    """ItemClass (+ ArmorMaterial) -> ItemCategory leaf. Only exact name matches / material+Part; else None."""
    parts = {'cap': 'Cap', 'upper': 'Upper', 'lower': 'Lower', 'glove': 'Glove', 'foot': 'Foot'}
    if cls_name in parts:
        if material_name in ('metal', 'cloth', 'softLeather', 'hardLeather'):
            return material_name + parts[cls_name], 'ItemClass + b43 ArmorMaterial -> <material><Part> name match'
        return None, 'armor part without b43 material: category leaf UNKNOWN'
    if cls_name in tree_by_name and cls_name not in ('none', 'all'):
        return cls_name, 'ItemClass name == ItemCategory name'
    return None, 'ItemClass has no ItemCategory with the same name'


# ---------------------------------------------------------------- captures
def captures(item_ids, item_by_id):
    obs = collections.defaultdict(lambda: collections.defaultdict(lambda: dict(count=0, sessions=set(), first=None)))
    skill_uses = []                              # (set, session, t, skill, level, slot)
    for f in sorted(glob.glob(J('analysis', 'net', '*', 'decoded.jsonl'))):
        sess = os.path.basename(os.path.dirname(f)); cset = sess[:2]
        last_func = None
        for line in open(f, encoding='utf-8'):
            e = json.loads(line)
            if e.get('ev') != 'pkt' or not e.get('fields'):
                continue
            cls, v = e['cls'], e['fields'].get('v')

            def add(iid, usage, extra=None):
                if iid not in item_ids:
                    return
                o = obs[iid][(usage, cset)]
                o['count'] += 1; o['sessions'].add(sess)
                if o['first'] is None:
                    o['first'] = dict(session=sess, t=e['t'], cls=cls, **(extra or {}))
            if cls in USAGE_REF:
                for iid in walk_refs(v):
                    add(iid, USAGE_REF[cls])
            if cls in USAGE_RAW and isinstance(v, list) and len(v) > USAGE_RAW[cls][0]:
                x = v[USAGE_RAW[cls][0]]
                if isinstance(x, int) and x:
                    add(x, USAGE_RAW[cls][1])
                    if cls == 'PuInvenUseFuncItem':
                        last_func = x
            if cls == 'PqShopBuy' and isinstance(v, list) and v and isinstance(v[0], str) and len(v[0]) >= 16:
                b = bytes.fromhex(v[0]); iid = int.from_bytes(b[4:8], 'little')
                add(iid, 'shop_buy_request', dict(npc_inst='0x%08X' % int.from_bytes(b[0:4], 'little'),
                                                  qty=int.from_bytes(b[12:16], 'little'), total=int.from_bytes(b[16:20], 'little')))
            if cls == 'PdVehicleAcquired' and last_func and isinstance(v, list) and len(v) > 1:
                add(last_func, 'mount_acquired', dict(vehicle_id=v[1]))
                last_func = None
            if cls.startswith('PuCharUseSkill') and isinstance(v, list) and len(v) > 2 and isinstance(v[0], int) \
                    and isinstance(v[2], int) and v[2] != -1:
                skill_uses.append((cset, sess, e['t'], v[0] & 0xffffffff, v[0] >> 32, v[2], cls))
    # item-sourced skill activations -> items with (b28, b29) == (skill, level)
    by_skill = collections.defaultdict(list)
    for iid, r in item_by_id.items():
        if 'b28' in r:
            by_skill[(r['b28'], r.get('b29'))].append(iid)
    for cset, sess, t, sk, lv, slot, cls in skill_uses:
        cands = by_skill.get((sk, lv), [])
        for iid in cands:
            o = obs[iid][('skill_activation', cset)]
            o['count'] += 1; o['sessions'].add(sess)
            o.setdefault('candidates', len(cands))
            if o['first'] is None:
                o['first'] = dict(session=sess, t=t, cls=cls, skill=sk, level=lv, slot=slot)
    out = {}
    for iid, d in obs.items():
        out[iid] = []
        for (usage, cset), o in sorted(d.items()):
            st = 'CONFIRMED'
            if usage == 'skill_activation':
                st = 'CONFIRMED' if o.get('candidates') == 1 else 'LIKELY'
            out[iid].append(dict(usage=usage, set=cset, count=o['count'], sessions=sorted(o['sessions']), first=o['first'],
                                 status=st, **({'candidate_items': o['candidates']} if 'candidates' in o else {})))
    return out, skill_uses


# ---------------------------------------------------------------- main
PROVENANCE = dict(
    source='T1 Thai GameDb: EverPlanet_Free_Server/Data/pk_24460834.chi -> GameDb/@th/ItemTable.dttb (extracted/T1, 2026-09-29 02:07; '
           'unchanged by the 2026-09-29 22:43 launcher patch, which changed only BuffTable)',
    t2='T2 Thai GameDb ItemTable (equality / existence check)',
    k_reference='K build 1842 ItemTable: Korean names only, reference; K-only = rows that exist only in K (not interpreted as service content)',
    available_but_unused=['T1 GameDb/@jp (pk_3318347a.chi)', 'T1 GameDb/@kr (pk_4bd8da3a.chi)', 'T1 GameDb/@us (pk_5d92567a.chi)'],
    note='the T1 @kr locale set is a T1 file; it is not asserted to equal the Korean service data. This catalog is NOT Korean service data.')


def main():
    flag_ev = load(J('analysis', 'catalog', 'item-flag-name-evidence.json'))
    enums = load(J('analysis', 'catalog', 'item-enums.json'))
    profile = load(J('analysis', 'catalog', 'item-field-profile.json'))
    t1 = load(J(T1DIR, 'ItemTable.json')); t2 = load(J('analysis', 'dttb-json', 'T2', 'ItemTable.json'))
    kitems = {r['id']: r for r in load(J('analysis', 'dttb-json', 'ItemTable.json'))}
    t2ids = {r['id'] for r in t2}
    by_id = {r['id']: r for r in t1}
    ic = enums['ItemClass']['values']
    folders = {int(f[:2]): f for f in enums['AvatarFolder(ID sub-code)']['values']}
    tree = category_tree(enums)
    tree_by_name = {}
    for x in tree:
        tree_by_name.setdefault(x['name'], x)       # first occurrence (e.g. 'bow', 'subWeapon' appear once)
    weapon_leaves = {x['name'] for x in tree if x['path'].startswith('all/weapon/') and not x['name'].startswith('weapon')}
    armor_parts = {'cap', 'upper', 'lower', 'glove', 'foot', 'subArmor', 'back'}
    acc = {'ring', 'necklace', 'ear'}
    consume = {x['name'] for x in tree if x['path'].startswith('all/consume/')}

    # static cross references to items
    xref = collections.defaultdict(list)
    for f in sorted(glob.glob(J(T1DIR, '*.json'))):
        t = os.path.basename(f)[:-5]
        if t == 'ItemTable':
            continue
        for r in load(f):
            for k, v in r.items():
                if k == 'id':
                    continue
                for iid in walk_refs(v):
                    m = XREF_MEANING.get((t, k), ('ref', 'UNKNOWN', ''))
                    xref[iid].append(dict(table=t, record=r['id'], field=k, meaning=m[0], status=m[1]))
    item_ids = set(by_id)
    # item ids mentioned as plain integers inside the item's own b32 use script (e.g. PiRandomItemGive candidates)
    script_items = {iid: sorted({x for x in walk_ints(r.get('b32')) if x in item_ids and x != iid}) for iid, r in by_id.items() if 'b32' in r}
    observed, skill_uses = captures(item_ids, by_id)

    items, rows = [], []
    for r in t1:
        iid = r['id']; g, ss = iid // 1000000, (iid // 10000) % 100
        raw = {k: v for k, v in r.items() if k != 'id'}
        cls = en(enums, 'ItemClass', r.get('b45'), 'CONFIRMED', 'b45')
        mat = en(enums, 'ArmorMaterial', r.get('b43'), 'CONFIRMED', 'b43')
        grade = en(enums, 'ItemGrade', r.get('b46'), 'LIKELY', 'b46')
        bind = en(enums, 'ItemBindType', r.get('b9'), 'LIKELY', 'b9')
        snd = en(enums, 'enum@e7b828+12', r.get('b48'), 'LIKELY', 'b48')
        gender = None
        if 'b41' in r:
            gname = {1: 'male', 2: 'female'}.get(r['b41'])
            gender = dict(raw_field='b41', raw_value=r['b41'], decoded=gname, enum='Gender(none,male,female)',
                          enum_source='GameClient.exe(T1) string array none/male/female', status='LIKELY' if gname else 'UNKNOWN')
        cname = cls['decoded'] if cls else None
        leaf, leaf_basis = class_to_category(cname, mat['decoded'] if mat else None, tree_by_name) if cname else (None, 'no b45')
        node = tree_by_name.get(leaf) if leaf else None
        equip = None
        if g in (201, 251) and ss in folders:
            kind = 'Equip' if g == 201 else 'Overlay'
            icon = 'Avatar/%s/%s/%d/%s%06d_Icon.png' % (kind, folders[ss], (iid // 1000) % 10, 'E' if g == 201 else 'V', iid % 1000000)
            equip = dict(raw_source='id digits 4-5', raw_value=ss, decoded=folders[ss], status='CONFIRMED', evidence='folder_rule',
                         icon_path=icon, icon_exists_in_K_resources=os.path.exists(J('extracted', 'official', icon)))
            src = r.get('b2')
            if src and src // 1000000 == g and (src // 10000) % 100 in folders:
                sss = (src // 10000) % 100
                sicon = 'Avatar/%s/%s/%d/%s%06d_Icon.png' % (kind, folders[sss], (src // 1000) % 10, 'E' if g == 201 else 'V', src % 1000000)
                equip['resource_via_b2'] = dict(raw_field='b2', raw_value=src, icon_path=sicon, status='LIKELY', evidence='b2_resource',
                                                icon_exists_in_K_resources=os.path.exists(J('extracted', 'official', sicon)))

        def flag(cond_set, name):
            if not cname:
                return None
            if cname in cond_set:
                return dict(value=True, status='LIKELY', basis='ItemClass %s under ItemCategory "%s" (hierarchy LIKELY)' % (cname, name))
            return None                               # not in the set: no evidence it is NOT one -> left empty
        klass = dict(
            id_group=dict(raw_value=g, label=GROUP.get(g, (None,))[0], status='LIKELY' if g in GROUP else 'UNKNOWN',
                          basis=GROUP.get(g, (None, ''))[1]),
            item_class=cls, equip_type=equip, armor_material=mat,
            category=dict(leaf=leaf, value=node['value'] if node else None, path=node['path'] if node else None,
                          status=('LIKELY' if leaf else 'UNKNOWN'), basis=leaf_basis,
                          hierarchy_status=node['hierarchy_status'] if node else None),
            is_weapon=flag(weapon_leaves, 'weapon'), is_armor=flag(armor_parts, 'armor'),
            is_accessory=flag(acc, 'accessory'), is_consumable=flag(consume, 'consume'),
            is_quest_item=(dict(value=True, status='LIKELY', basis='b15=1 (quest_item_flag LIKELY)') if r.get('b15') == 1 else None),
            grade=grade, bind_type=bind, gender=gender, enum_e7b828_12=snd)
        props = dict(
            shop_price_unit=(dict(raw_field='b53', raw_value=r['b53'],
                                  status='CONFIRMED' if r['b53'] > 1 else 'UNKNOWN',
                                  note=None if r['b53'] > 1 else 'value <= 1 / negative: meaning UNKNOWN') if 'b53' in r else None),
            sell_price_estimate=(dict(value=r['b53'] // 4, rule='b53/4', status='LIKELY',
                                      basis='verified on 203010001, 202010004 only') if r.get('b53', 0) > 1 else None),
            max_stack=dict(raw_field='b8', raw_value=r['b8'], status='LIKELY') if 'b8' in r else None,
            level_b38=dict(raw_field='b38', raw_value=r['b38'], status='LIKELY') if 'b38' in r else None,
            level_b44=dict(raw_field='b44', raw_value=r['b44'], status='LIKELY') if 'b44' in r else None,
            max_durability=dict(raw_field='b52', raw_value=r['b52'], status='LIKELY') if 'b52' in r else None,
            use=(dict(skill=dict(raw_field='b28', raw_value=r.get('b28'), status='CONFIRMED') if 'b28' in r else None,
                      skill_level=dict(raw_field='b29', raw_value=r.get('b29'), status='LIKELY') if 'b29' in r else None,
                      cast_time_ms=dict(raw_field='b30', raw_value=r.get('b30'), status='CONFIRMED') if 'b30' in r else None,
                      script_classes=sorted({o.get('@') for o in (r.get('b32') or []) if isinstance(o, dict)}) or None,
                      script_item_mentions=script_items.get(iid) or None,
                      script_status='CONFIRMED (field meaning); mentions = plain ints matching item ids (LIKELY)' if 'b32' in r else None)
                 if any(k in r for k in ('b28', 'b30', 'b32')) else None),
            usable=dict(value=True, status='CONFIRMED', basis='has use data b28/b30/b32') if any(k in r for k in ('b28', 'b30', 'b32')) else None)
        obs = observed.get(iid, [])
        item = dict(item_id=iid, names=dict(t1_b0=r.get('b0'), korean_name=kitems.get(iid, {}).get('b0'),
                                            name_source='K ItemTable b0 (Korean official client, reference only)' if iid in kitems else None),
                    t1_exists=True, t2_exists=iid in t2ids, k_exists=iid in kitems,
                    raw=raw, classification=klass, properties=props,
                    xref=xref.get(iid, []), observed=obs,
                    observed_status='OBSERVED' if obs else 'NOT_OBSERVED')
        items.append(item)
        v = lambda d, k='decoded': (d or {}).get(k)
        rows.append({
            'item_id': iid, 'korean_name': item['names']['korean_name'], 'name_source': 'K' if iid in kitems else '',
            't1_exists': 1, 't2_exists': int(iid in t2ids),
            'id_group': g, 'id_group_label': klass['id_group']['label'], 'id_group_status': klass['id_group']['status'],
            'id_subcode': ss, 'equip_type': v(equip), 'equip_type_status': v(equip, 'status'),
            'b45_item_class_raw': r.get('b45'), 'item_class': v(cls), 'item_class_status': v(cls, 'status'),
            'category_value': klass['category']['value'], 'category': leaf, 'category_path': klass['category']['path'],
            'category_status': klass['category']['status'],
            'is_weapon': v(klass['is_weapon'], 'value'), 'is_armor': v(klass['is_armor'], 'value'),
            'is_accessory': v(klass['is_accessory'], 'value'), 'is_consumable': v(klass['is_consumable'], 'value'),
            'flags_status': 'LIKELY (empty = no evidence)',
            'is_quest_item': v(klass['is_quest_item'], 'value'), 'usable': v(props['usable'], 'value'),
            'b43_material_raw': r.get('b43'), 'armor_material': v(mat), 'armor_material_status': v(mat, 'status'),
            'b46_grade_raw': r.get('b46'), 'grade': v(grade), 'grade_status': v(grade, 'status'),
            'b9_bind_raw': r.get('b9'), 'bind_type': v(bind), 'b41_gender_raw': r.get('b41'), 'gender': v(gender),
            'b8_max_stack': r.get('b8'), 'b38_level_a': r.get('b38'), 'b44_level_b': r.get('b44'),
            'b53_shop_price_unit': r.get('b53'), 'b53_status': v(props['shop_price_unit'], 'status'),
            'sell_price_estimate_b53_div4': v(props['sell_price_estimate'], 'value'),
            'b52_max_durability': r.get('b52'), 'b28_use_skill': r.get('b28'), 'b29_use_skill_level': r.get('b29'),
            'b30_use_cast_ms': r.get('b30'),
            'b48_enum_raw': r.get('b48'), 'b48_enum_decoded': v(snd),
            'icon_path': v(equip, 'icon_path'), 'icon_exists_K': v(equip, 'icon_exists_in_K_resources'),
            'icon_path_via_b2': v((equip or {}).get('resource_via_b2'), 'icon_path'),
            'xref': ';'.join(sorted({'%s.%s:%s' % (x['table'], x['field'], x['meaning']) for x in item['xref']})),
            'observed_usage': ';'.join('%s(%s)x%d' % (o['usage'], o['set'], o['count']) for o in obs),
            'observed_status': item['observed_status'],
            **{b: (json.dumps(raw[b], ensure_ascii=False) if b in raw else '') for b in ['b%d' % i for i in range(69)]}})

    os.makedirs(CAT, exist_ok=True)
    # field definitions
    fields = {}
    for i in range(69):
        b = 'b%d' % i
        interp, st, ev, enum = F.get(b, (None, 'UNKNOWN', [], None))
        fields[b] = dict(raw_field=b, interpreted_field=interp, status=st if b in profile else 'ABSENT',
                         evidence=[E.get(x, x) for x in ev] if b in profile else ['field never present in T1 ItemTable'],
                         enum=enum, stats=profile.get(b))
        if 15 <= i <= 27:
            fe = flag_ev['fields'][b]
            bs, bb = FLAG_BEHAVIOUR.get(b, ('UNKNOWN', 'no runtime observation'))
            fields[b].update(name_status=fe['status'], name_source='client structure (DTTB reader offset == XML loader offset)',
                             struct_offset=fe['dttb_reader']['struct_offset'],
                             xml_loader_compare_at=[x['compare_at'] for x in fe['xml_loader']],
                             behaviour_status=bs, behaviour_basis=E.get(bb, bb))
    fields['_note'] = ('b-numbers are the only field identifiers (positional presence-mask bits; DTTB has no field names). '
                       'interpreted_field is a human label. Request-side facts: PqShopBuy [3]=quantity, [4]=quantity*b53 '
                       '(T1-1, T2-C, localhost; CONFIRMED on 3 requests), [2] UNKNOWN.')
    fields['_evidence_rules'] = E
    fields['_status_note'] = ('for b15..b27 `status` / `name_status` = the field NAME is CONFIRMED from the client structure; '
                              '`behaviour_status` = what the flag does in the game (runtime) - separate and mostly UNKNOWN')
    fields['_provenance'] = PROVENANCE
    dump = lambda fn, o: json.dump(o, open(os.path.join(CAT, fn), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    dump('item-field-definitions.json', fields)
    dump('item-category-tree.json', dict(source='ItemCategory enum, GameClient.exe(T1)', rule=E['enum_rule'], nodes=tree))
    sha = lambda p: hashlib.sha256(open(p, 'rb').read()).hexdigest()
    meta = dict(generated_by='tools/item_catalog.py', records=len(items),
                sources=dict(t1_itemtable_dttb_sha256=sha(J('extracted', 'T1', 'GameDb', '@th', 'ItemTable.dttb')),
                             t2_itemtable_dttb_sha256=sha(J('extracted', 'T2', 'GameDb', '@th', 'ItemTable.dttb'))),
                statuses='CONFIRMED / LIKELY / UNKNOWN; observed_status OBSERVED / NOT_OBSERVED (NOT_OBSERVED != unusable)',
                skill_uses_from_item_slots=[list(x) for x in skill_uses])
    json.dump(dict(meta=meta, items=items), open(os.path.join(CAT, 'item-catalog.json'), 'w', encoding='utf-8'),
              ensure_ascii=False)
    with open(os.path.join(CAT, 'item-catalog.csv'), 'w', encoding='utf-8-sig', newline='') as f:
        w = csv.DictWriter(f, fieldnames=list(rows[0].keys()))
        w.writeheader(); w.writerows(rows)
    print('items', len(items), '-> analysis/catalog/item-catalog.{json,csv}, item-field-definitions.json, item-category-tree.json')
    verify(t1, t2, enums)


def verify(t1, t2, enums):
    res = {}
    cat = load(os.path.join(CAT, 'item-catalog.json'))['items']
    ids = [x['item_id'] for x in cat]
    res['rows'] = dict(catalog=len(cat), itemtable=len(t1), ok=len(cat) == len(t1))
    res['duplicate_ids'] = len(ids) - len(set(ids))
    orig = {r['id']: {k: v for k, v in r.items() if k != 'id'} for r in t1}
    res['json_roundtrip_mismatch'] = sum(1 for x in cat if x['raw'] != orig[x['item_id']])
    bad_csv = 0
    with open(os.path.join(CAT, 'item-catalog.csv'), encoding='utf-8-sig') as f:
        n = 0
        for row in csv.DictReader(f):
            n += 1
            back = {b: json.loads(row[b]) for b in ['b%d' % i for i in range(69)] if row[b] != ''}
            bad_csv += back != orig[int(row['item_id'])]
    res['csv_rows'] = n
    res['csv_roundtrip_mismatch'] = bad_csv
    res['t1_equals_t2'] = sorted((r['id'], json.dumps(r, sort_keys=True)) for r in t1) == \
        sorted((r['id'], json.dumps(r, sort_keys=True)) for r in t2)
    bad_enum = 0
    for x in cat:
        for k in ('item_class', 'armor_material', 'grade', 'bind_type', 'enum_e7b828_12'):
            d = x['classification'].get(k)
            if d and d['decoded'] is not None and enums[d['enum']]['values'][d['raw_value']] != d['decoded']:
                bad_enum += 1
            if d and d['raw_value'] != x['raw'].get(d['raw_field']):
                bad_enum += 1
    res['enum_decode_errors'] = bad_enum
    # UNKNOWN fields must never produce derived values
    unknown = {b for b, (_, st, _, _) in F.items() if st == 'UNKNOWN'}
    used = set()
    for x in cat:
        for sec in (x['classification'], x['properties']):
            for d in sec.values():
                if isinstance(d, dict) and d.get('raw_field'):
                    used.add(d['raw_field'])
    res['derived_from_unknown_fields'] = sorted(used & unknown)
    res['ok'] = (res['rows']['ok'] and not res['duplicate_ids'] and not res['json_roundtrip_mismatch']
                 and not res['csv_roundtrip_mismatch'] and res['csv_rows'] == len(t1) and res['t1_equals_t2']
                 and not bad_enum and not res['derived_from_unknown_fields'])
    json.dump(res, open(os.path.join(CAT, 'item-catalog-verify.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('verify:', json.dumps(res, ensure_ascii=False))


if __name__ == '__main__':
    main()
