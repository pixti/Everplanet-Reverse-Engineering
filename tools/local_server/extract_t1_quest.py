"""Extract the T1-1 quest accept / quest report / NPC service request-response pairs into
fixtures/T1-quest.json.

Read-only on the capture (events.jsonl opened for reading, sha256 recorded).
For every C2S PqQuestAccept / PqQuestReport / PuNpcInteractService of T1-1 the ORIGINAL request bytes and
the ORIGINAL answer bytes are stored, together with the dialog NPC (last PuNpcInteractHello before the
request) and the other S2C packets the server sent until the client's next request of these kinds
(reference only - not replayed).
  PqQuestAccept [quest, ""]          -> first following S2C PrQuestAccept whose [0] (quest id) matches
  PqQuestReport [npc, quest, -1]     -> first following S2C PrQuestReport whose [1] (quest id) matches
  PuNpcInteractService [npc, service] -> first following S2C PdInvokeGameService
Field meanings of the answers are NOT interpreted: the server replays the bytes.

'enabled' marks the pairs localhost answers in this stage (analysis/reports/t1-quest-shop.md):
accept 19, 20, 21 / report 18 / service 02 of 0x70102001 (4010003). Other observed pairs are recorded only.
(accept 19 enabled 2026-09-30: the real T1 client sent the T1-1 byte-identical PqQuestAccept[19] right after report 18.)

LOCAL ONLY (derived from a real-server capture).

usage:  python tools/local_server/extract_t1_quest.py
"""
import hashlib, json, os, struct

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
SESSION = ('T1-1', 'analysis/net/T1-20260929-030325')
OUT = os.path.join(HERE, 'fixtures', 'T1-quest.json')
ENABLED = {('accept', 19), ('accept', 20), ('accept', 21), ('report', 18), ('service', 0x70102001),
           ('invenuse', 406), ('buy', 203010001), ('sell', 406)}
NOISE = {'PqSyncTick', 'PrSyncTick', 'PdIntelIdlePathMove'}
REQ = {'PqQuestAccept': ('accept', 'PrQuestAccept'), 'PqQuestReport': ('report', 'PrQuestReport'),
       'PuNpcInteractService': ('service', 'PdInvokeGameService'),
       # T1-1 shop sequence at 0x70102001: quest item use frees slot 406, buy 203010001 x5 -> 406, sell 406 x5
       'PqInvenUse': ('invenuse', 'PrInvenUse'), 'PqShopBuy': ('buy', 'PrShopBuy'), 'PqShopSell': ('sell', 'PrShopSell')}


def u32(b, off):
    return struct.unpack_from('<I', b, off)[0]


def key_of(kind, req):
    # accept: [+4 u32 quest] / report: [+4 u32 npc][+8 u32 quest] / service: [+4 u32 npc][+8 u32 service]
    # buy: [+4 npc][+8 item][..] / sell: [+4 slot][+8 count] / invenuse: [+4 slot]   (key = label only)
    return u32(req, 8) if kind in ('report', 'buy') else u32(req, 4)


def matches(kind, req, resp):
    if kind == 'accept':
        return u32(resp, 4) == u32(req, 4)                   # PrQuestAccept [0] = quest id
    if kind == 'report':
        return u32(resp, 8) == u32(req, 8)                   # PrQuestReport [1] = quest id
    return True


def main():
    tag, rel = SESSION
    src = os.path.join(ROOT, rel, 'events.jsonl')
    sha = hashlib.sha256(open(src, 'rb').read()).hexdigest()
    pk = [e for e in map(json.loads, open(src, encoding='utf-8')) if e.get('ev') == 'pkt']
    # the capturing character = player id (+28) of the first PdChaMoveZone (T1-1: 899)
    player = next(u32(bytes.fromhex(e['hex']), 28) for e in pk if e['cls'] == 'PdChaMoveZone')
    pairs, npc = [], None
    for i, e in enumerate(pk):
        if e['dir'] == 'C2S' and e['cls'] == 'PuNpcInteractHello':
            npc = u32(bytes.fromhex(e['hex']), 4)
        if e['dir'] != 'C2S' or e['cls'] not in REQ:
            continue
        kind, rcls = REQ[e['cls']]
        req = bytes.fromhex(e['hex'])
        resp, after = None, []
        for x in pk[i + 1:]:
            if x['dir'] == 'C2S' and x['cls'] in REQ:
                break
            if x['dir'] != 'S2C' or x['cls'] in NOISE:
                continue
            b = bytes.fromhex(x['hex'])
            if resp is None and x['cls'] == rcls and matches(kind, req, b):
                resp = dict(cls=x['cls'], hex=x['hex'], t=x['t'], dt_ms=x['t'] - e['t'])
            else:
                after.append(dict(cls=x['cls'], len=len(b), dt_ms=x['t'] - e['t'], hex=x['hex']))
        k = key_of(kind, req)
        pairs.append(dict(kind=kind, key=k, request_cls=e['cls'], request_hex=e['hex'], t=e['t'],
                          dialog_npc=npc, response=resp, other_s2c_until_next_request=after,
                          enabled=(kind, k) in ENABLED))
    json.dump(dict(source=dict(tag=tag, session=rel, events_sha256=sha), player_id=player,
                   note='T1-1 real-server quest/service request -> answer, ORIGINAL bytes. LOCAL ONLY.',
                   pairs=pairs), open(OUT, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    for p in pairs:
        r = p['response']
        print('%-7s %-10s npc 0x%08X req %s -> %s%s' % (
            p['kind'], ('0x%08X' % p['key']) if p['kind'] == 'service' else p['key'], p['dialog_npc'] or 0,
            p['request_hex'], ('%s %d B +%d ms' % (r['cls'], len(r['hex']) // 2, r['dt_ms'])) if r else 'NO ANSWER',
            '  [enabled]' if p['enabled'] else ''))
    print('capture player id', player, '| events sha256', sha)
    print('->', OUT)


if __name__ == '__main__':
    main()
