"""Extract every captured T1 request -> answer pair of the request kinds below from ALL T1 real-server captures
into fixtures/T1-pairs.json (generalises extract_t1_quest.py; fixtures/T1-quest.json is left as it is).

Read-only on the captures (events.jsonl opened for reading, sha256 recorded).
Per pair: session, connection, capturing character (player id = +28 of the last PdChaMoveZone on that connection,
or of the session's next PdChaMoveZone when none yet), dialog NPC (last PuNpcInteractHello on that connection),
ORIGINAL request bytes, ORIGINAL answer bytes, other S2C until the next request of these kinds (reference only),
and whether the answer / request bytes contain the capturing character's id (u32).

Kinds and how the server may use them (profile_t1.pair_answer):
  state = answer depends on the character's state (quest / inventory / money / skill points ...) -> answered only for
          the SAME character as the capture (localhost plays 899: T1-1 and the second part of T1-4)
  free  = answer carries no character state and does not contain the capture character's id -> any character
  npc   = the request is made inside an NPC dialog -> the open dialog NPC must be the captured one
Field meanings of the answers are NOT interpreted: the server replays the bytes.
LOCAL ONLY (derived from real-server captures).

usage:  python tools/local_server/extract_t1_pairs.py
"""
import hashlib, json, os, struct

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
# chronological order of the captures (the replayed character 899 appears in T1-1 and later in T1-4)
SESSIONS = [('T1-1', 'analysis/net/T1-20260929-030325'), ('T1-2', 'analysis/net/T1-20260929-221218'),
            ('T1-3', 'analysis/net/T1-20260929-224433'), ('T1-4', 'analysis/net/T1-20260930-125822')]
OUT = os.path.join(HERE, 'fixtures', 'T1-pairs.json')
# request class -> (kind, answer class, character binding, NPC dialog context)
REQ = {
    'PqQuestAccept': ('accept', 'PrQuestAccept', 'state', True),
    'PqQuestReport': ('report', 'PrQuestReport', 'state', True),
    'PuNpcInteractService': ('service', 'PdInvokeGameService', 'free', True),
    'PqInvenUse': ('invenuse', 'PrInvenUse', 'state', False),
    'PqShopBuy': ('buy', 'PrShopBuy', 'state', True),
    'PqShopSell': ('sell', 'PrShopSell', 'state', True),
    'PqShopRebuy': ('rebuy', 'PrShopRebuy', 'state', True),
    'PqRepair': ('repair', 'PrRepair', 'state', True),
    'PqSchoolSkillLearn': ('skill_learn', 'PrSchoolSkillLearn', 'state', False),
    'PqChangeQuickSlot': ('quickslot', 'PrChangeQuickSlot', 'state', False),
    'PqMonsterCardBookOpen': ('cardbook', 'PrMonsterCardBookOpen', 'state', False),
    'PqChaTransport': ('transport', 'PrChaTransport', 'state', True),
    'PqChannelInfo': ('channel_info', 'PrChannelInfo', 'free', False),
    'PuTransferChannel': ('channel_move', 'PdTransferChannelError', 'free', False),
    'PqQueryRoomList': ('room_list', 'PrQueryRoomList', 'free', False),
    'PqPartyWantedGetItems': ('party_wanted', 'PrPartyWantedGetItems', 'free', False),
    'PqWhoIs': ('whois', 'PrWhoIs', 'free', False),
    'PqCsCheckProducts': ('cs_products', 'PrCsCheckProducts', 'state', False),
    'PqCsGetBalance': ('cs_balance', 'PrCsGetBalance', 'state', False),
    'PqCsGetInventory': ('cs_inventory', 'PrCsGetInventory', 'state', False),
}
NOISE = {'PqSyncTick', 'PrSyncTick', 'PdIntelIdlePathMove'}
# requests answered by SEVERAL S2C packets about the requesting character; the request carries a client tick that
# differs on every use (bytes [12:16] after the u64 skill), which is ignored for matching (the captured answers of
# repeated uses are byte-identical, e.g. T1-4 mount buff 2110323 x3). answers = S2C of the listed classes within
# window_ms that name the capture character at offset 20 (archive / skill-cast target).
MULTI = {
    'PuCharUseSkill_Buff': ('skill_buff', ('PdStatArchive', 'PdSkillCast'), (12, 16), 600),
    'PuCharUseSkill_BuffDetach': ('skill_buff_detach', ('PdStatArchive', 'PdSkillCast'), (12, 16), 600),
    'PuInvenUseFuncItem': ('func_item', ('PdStatArchive', 'PdVehicleAcquired'), None, 600),
}


def u32(b, off):
    return struct.unpack_from('<I', b, off)[0]


def matches(kind, req, resp):
    if kind == 'accept':
        return u32(resp, 4) == u32(req, 4)                   # PrQuestAccept [0] = quest id
    if kind == 'report':
        return u32(resp, 8) == u32(req, 8)                   # PrQuestReport [1] = quest id
    return True


def has_u32(b, v):
    return [i for i in range(4, len(b) - 3) if u32(b, i) == v]


def main():
    pairs, sources = [], {}
    for order, (tag, rel) in enumerate(SESSIONS):
        src = os.path.join(ROOT, rel, 'events.jsonl')
        sources[tag] = dict(session=rel, events_sha256=hashlib.sha256(open(src, 'rb').read()).hexdigest(), order=order)
        pk = [e for e in map(json.loads, open(src, encoding='utf-8')) if e.get('ev') == 'pkt']
        conn, player, npc = -1, {}, {}
        # player per connection: the PdChaMoveZone seen on it (game connections); default = next one in the session
        conn_of = []
        c = -1
        for e in pk:
            if e['dir'] == 'S2C' and e['cls'] == 'PcFirstMessage':
                c += 1
            conn_of.append(c)
            if e['cls'] == 'PdChaMoveZone':
                player.setdefault(c, u32(bytes.fromhex(e['hex']), 28))
        for i, e in enumerate(pk):
            c = conn_of[i]
            if e['dir'] == 'C2S' and e['cls'] == 'PuNpcInteractHello':
                npc[c] = u32(bytes.fromhex(e['hex']), 4)
            if e['dir'] == 'C2S' and e['cls'] in MULTI:
                kind, classes, mask, win = MULTI[e['cls']]
                req = bytes.fromhex(e['hex'])
                pid = player.get(c) or next((player[k] for k in sorted(player) if k > c), None)
                ans = []
                for j in range(i + 1, len(pk)):
                    x = pk[j]
                    if x['t'] - e['t'] > win:
                        break
                    if conn_of[j] != c or x['dir'] != 'S2C' or x['cls'] not in classes:
                        continue
                    b = bytes.fromhex(x['hex'])
                    if len(b) >= 24 and (u32(b, 20) == pid or x['cls'] == 'PdVehicleAcquired'):
                        ans.append(dict(cls=x['cls'], hex=x['hex'], dt_ms=x['t'] - e['t']))
                pairs.append(dict(session=tag, order=order, conn=c, t=e['t'], player_id=pid, kind=kind, request_cls=e['cls'],
                                  request_hex=e['hex'], request_ignore=list(mask) if mask else None, binding='state',
                                  npc_context=False, dialog_npc=None,
                                  response=dict(cls=ans[0]['cls'], hex=ans[0]['hex'], dt_ms=ans[0]['dt_ms'], t=None) if ans else None,
                                  responses=ans, response_player_id_at=[], request_player_id_at=[], other_s2c_until_next_request=[]))
                continue
            if e['dir'] != 'C2S' or e['cls'] not in REQ:
                continue
            kind, rcls, binding, in_npc = REQ[e['cls']]
            req = bytes.fromhex(e['hex'])
            resp, after = None, []
            for j in range(i + 1, len(pk)):
                x = pk[j]
                if conn_of[j] != c:
                    continue
                if x['dir'] == 'C2S' and x['cls'] in REQ:
                    break
                if x['dir'] != 'S2C' or x['cls'] in NOISE:
                    continue
                b = bytes.fromhex(x['hex'])
                if resp is None and x['cls'] == rcls and matches(kind, req, b):
                    resp = dict(cls=x['cls'], hex=x['hex'], t=x['t'], dt_ms=x['t'] - e['t'])
                elif len(after) < 12:
                    after.append(dict(cls=x['cls'], len=len(b), dt_ms=x['t'] - e['t'], hex=x['hex']))
            pid = player.get(c) or next((player[k] for k in sorted(player) if k > c), None)
            rb = bytes.fromhex(resp['hex']) if resp else b''
            pairs.append(dict(session=tag, order=order, conn=c, t=e['t'], player_id=pid, kind=kind, request_cls=e['cls'],
                              request_hex=e['hex'], binding=binding, npc_context=in_npc,
                              dialog_npc=npc.get(c) if in_npc else None, response=resp,
                              response_player_id_at=has_u32(rb, pid) if pid else [],
                              request_player_id_at=has_u32(req, pid) if pid else [],
                              other_s2c_until_next_request=after))
    json.dump(dict(sources=sources, note='T1 real-server request -> answer pairs, ORIGINAL bytes. LOCAL ONLY.',
                   kinds={k: dict(request=r, answer=v[1], binding=v[2], npc_context=v[3]) for r, v in REQ.items() for k in [v[0]]},
                   pairs=pairs), open(OUT, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    import collections
    cnt = collections.Counter((p['kind'], p['session'], p['player_id'], p['response'] is not None) for p in pairs)
    for (k, s, pid, ok), n in sorted(cnt.items(), key=str):
        print('%-13s %s player %-5s answered=%s x%d' % (k, s, pid, ok, n))
    free_bad = [(p['kind'], p['session'], p['response_player_id_at']) for p in pairs if p['binding'] == 'free' and p['response_player_id_at']]
    print('free kinds whose answer contains the capture player id:', free_bad)
    print('->', OUT)


if __name__ == '__main__':
    main()
