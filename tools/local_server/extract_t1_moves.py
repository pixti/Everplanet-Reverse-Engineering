"""extract_t1_moves.py - collect the T1-1 real-server monster idle-move packets, grouped by monster
instance, so the localhost server can replay each monster's captured wandering path.

PdIntelIdlePathMove (24 B) = [hash][u32 inst][u16 x0][u16 y0][u16 x1][u16 y1][u32 ms][f32 speed].
The segments of one instance chain (end of one ~= start of the next), so replaying them in order and
looping reproduces the captured wander. Original bytes only; nothing is recomputed.

Each move also gets `dt` = seconds since the previous move of the SAME instance (the real cadence,
median ~18 s; analysis/reports/monster-move-analysis.md). The mover waits dt between segments so the
client walks each segment fully instead of being snapped forward (the old fixed-interval teleporting).

out: tools/local_server/fixtures/T1-1-moves.json
     {"source":..., "moves": {"0x........": [{"hex":..., "dt": <seconds>}, ...]}}
usage: python tools/local_server/extract_t1_moves.py [analysis/net/T1-20260929-030325]
"""
import json, os, struct, sys

HERE = os.path.dirname(os.path.abspath(__file__))
SESS = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, '..', '..', 'analysis', 'net', 'T1-20260929-030325')
OUT = os.path.join(HERE, 'fixtures', 'T1-1-moves.json')

def main():
    raw = {}          # inst hex -> [(wall, hex), ...] in capture order
    n = 0
    for line in open(os.path.join(SESS, 'events.jsonl'), encoding='utf-8'):
        e = json.loads(line)
        if e.get('ev') != 'pkt' or e.get('dir') != 'S2C' or e.get('cls') != 'PdIntelIdlePathMove':
            continue
        h = e.get('hex')
        if not h:
            continue
        b = bytes.fromhex(h)
        if len(b) < 8:
            continue
        inst = struct.unpack_from('<I', b, 4)[0]
        raw.setdefault('0x%08X' % inst, []).append((e.get('wall', 0.0), h))
        n += 1
    moves = {}
    for k, lst in raw.items():
        seq = []
        prev = None
        for wall, h in lst:
            dt = round(wall - prev, 2) if prev is not None else None    # first move: no previous
            seq.append({'hex': h, 'dt': dt})
            prev = wall
        moves[k] = seq
    json.dump({'source': os.path.basename(SESS.rstrip('/\\')), 'moves': moves},
              open(OUT, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print('%d idle-move packets, %d instances -> %s' % (n, len(moves), OUT))

if __name__ == '__main__':
    main()
