"""Initial inventory of the replayed T1-1 character (899) -> fixtures/T1-inventory.json.

Source: the PrChaSelect the server replays (fixtures/T1-1.json), decoded by running the ORIGINAL client reader under
Unicorn (tools/dttb_emu.py) and segmenting its reads into slot records:
  [u16 198] then 198 records = 30 worn slots (0..29, EquipSlotType) + 6 bags x 24 (200, 400, .. 1200) + 24 (1400..)
  record = [u8 flags] (0 = empty) [u32 item (ItemTable ref)] + item-dependent fields (count vint when flags & 2,
  durability / stat preset / random stats / serial ... - their byte layout depends on the item, so records are kept as
  the raw bytes the reader consumed). Record boundary = a 1-byte read that is 0 or is followed by an ItemTable ref.
Checks: 198 records exactly; 400 bag = 203010101 x10 .. 405, 1000 = 206010001, 1001 = 202010004 x1 (as before);
worn = body/hair/skin/expression/upper/lower/foot/mainHand/capOv/gloveOv/upperOv/lowerOv/footOv by ItemClass.
Also the active quests ([n][Quest ref][mission count blob]) from the capture decode.
"""
import json, os, struct, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.join(HERE, '..', '..')
CAPTURE = os.path.join(ROOT, 'analysis', 'net', 'T1-20260929-030325')
OUT = os.path.join(HERE, 'fixtures', 'T1-inventory.json')
WORN, BAG, NBAGS, TOTAL = 30, 24, 6, 198


def slot_of(idx):
    return idx if idx < WORN else 200 * (1 + (idx - WORN) // BAG) + (idx - WORN) % BAG


def records(b):
    sys.path.insert(0, os.path.join(ROOT, 'tools')); sys.path.insert(0, HERE)
    global M
    import messages as M
    cwd = os.getcwd(); os.chdir(ROOT)
    import dttb_emu as de
    log, used = de.DeserEmu().run_object(b)
    os.chdir(cwd)
    reads, off = [], 0
    for bit, k, c in log:
        if k in ('r', 'n', 'wn', 'ws'):
            n = len(c) if isinstance(c, bytes) else 4
            reads.append([off, k, c, None]); off += n
        elif k == 'v':
            v, p = M.read_vint(b, off); reads.append([off, 'v', v, None]); off = p
        elif k == 'ref':
            reads[-1][3] = c
    shift = b.find(b'\x01' + struct.pack('<I', 251110001))      # reader offsets -> body offsets (first worn record)
    i = next(j for j, r in enumerate(reads) if r[1] == 'r' and r[2] == struct.pack('<H', TOTAL) and r[0] > 250) + 1
    shift -= reads[i][0]

    def is_start(j):
        r = reads[j]
        if not (r[1] == 'r' and isinstance(r[2], bytes) and len(r[2]) == 1):
            return False
        return r[2] == b'\x00' or (j + 1 < len(reads) and reads[j + 1][1] == 'n' and reads[j + 1][3] == 0xea46cc)
    out = []
    for idx in range(TOTAL):
        assert is_start(i), (idx, reads[i])
        st, f = reads[i][0], reads[i][2][0]; i += 1
        item = cnt = None
        if f:
            item = struct.unpack('<I', reads[i][2])[0]; i += 1
            while i < len(reads) and not is_start(i):
                i += 1
        end = reads[i][0]
        rec = b[st + shift:end + shift]
        if f:
            cnt = M.read_vint(rec, 5)[0] if f & 2 else 1          # [flags][u32 item][vint count]
        out.append(dict(slot=slot_of(idx), flags=f, item=item, count=cnt, record_hex=rec.hex()))
    return out


def main():
    sys.path.insert(0, HERE)
    from profile_t1 import ProfileT1
    fx = ProfileT1().reply('PrChaSelect')
    recs = records(fx)
    slots = {r['slot']: dict(item=r['item'], count=r['count'], flags=r['flags'], record=r['record_hex'])
             for r in recs if r['flags']}
    assert slots[400]['item'] == 203010101 and slots[400]['count'] == 10 and slots[1000]['item'] == 206010001 \
        and slots[1001]['item'] == 202010004, slots
    assert slots[9]['item'] == 201016001 and slots[16]['item'] == 201526001, slots
    # active quests from the capture decode of the same packet
    v = None
    for line in open(os.path.join(CAPTURE, 'decoded.jsonl'), encoding='utf-8'):
        r = json.loads(line)
        if r.get('ev') == 'pkt' and r.get('cls') == 'PrChaSelect':
            v = r['fields']['v']; break
    quests = {}
    for k, x in enumerate(v):
        if isinstance(x, dict) and x.get('ref') == '0xea470c' and isinstance(v[k + 1], str):
            bb = bytes.fromhex(v[k + 1])
            quests[str(x['id'])] = [int.from_bytes(bb[j:j + 4], 'little') for j in range(0, len(bb), 4)]
    json.dump({'source': 'fixtures/T1-1.json PrChaSelect, records segmented from the original reader (Unicorn)',
               'player_id': 899, 'job': v[5], 'worn_slots': WORN, 'bag_size': BAG, 'bags': [200 * (k + 1) for k in range(NBAGS)],
               'bank': [1400, BAG], 'quests': quests, 'slots': {str(k): e for k, e in sorted(slots.items())}},
              open(OUT, 'w', encoding='utf-8'), indent=1)
    print('wrote', OUT, 'job', v[5], quests, {k: (e['item'], e['count']) for k, e in sorted(slots.items())})


if __name__ == '__main__':
    main()
