"""Per-message wire schema for all serializable P* classes (T1 GameClient.exe code, T2 captures).

For every class:
  default layout  : factory() -> original writeObject -> original readObject; each read is logged
                    with its type and the destination offset inside the message object
                    (tools/dttb_emu.py addrs).  = the fields read when every count/mask is 0.
  observed layouts: every captured payload of the class (analysis/net/<T2 sessions>) decoded the
                    same way; distinct layouts reveal lists / conditional (mask) fields.
Field tokens:  +OFF:TYPE   TYPE = u8 u16 u32 u64 bN (raw N bytes) cnt (readU32: count/u32)
               vint (ReadVarInt 0xadcae0) wstr (ReadWString) {Class} (nested polymorphic object)
               elem:... = read outside the object (container element / heap)
Outputs: analysis/net/msg-schema.json  (+ used by analysis/reports/net-message-schema.md)
    python tools/msg_schema.py analysis/net/T2-20260928-205605 [...more sessions]
"""
import json, os, sys, collections
sys.path.insert(0, os.path.dirname(__file__))
import dttb_emu as de

SIZES = {1: 'u8', 2: 'u16', 4: 'u32', 8: 'u64'}
OUT = 'analysis/net/msg-schema.json'

def layout(emu, log):
    """-> list of tokens with object offsets (top-level object = first 'c')."""
    base = None; toks = []; depth = 0
    for i, (_, k, c) in enumerate(log):
        a = emu.addrs.get(i)
        if k == 'c':
            if c:
                depth += 1
                if base is None:
                    base = a; continue
                toks.append('{%s' % c); continue
            depth -= 1
            if depth > 0: toks.append('}')
            continue
        if k in ('ws', 'ref'):
            continue
        t = {'v': 'vint', 'wn': 'wstr', 'n': 'cnt'}.get(k) or SIZES.get(len(c), 'b%d' % len(c))
        if base is not None and a is not None and 0 <= a - base < 0x2000 and depth == 1:
            toks.append('+%x:%s' % (a - base, t))
        else:
            toks.append('elem:%s' % t)
    return toks

def values(log):
    return de._val([(k, c) for _, k, c in log])

def main(sessions):
    emu = de.DeserEmu()
    rows = {}
    for name, ci in sorted(emu.classinfo.items()):
        if not name.startswith('P') or not ci['factory']:
            continue
        r = dict(name=name, hash='%08x' % ci['hash'], obj_size=ci['size'])
        try:
            wire = emu.serialize_default(name)
            log, used = emu.run_object(wire)
            r['default'] = layout(emu, log)
            r['default_len'] = len(wire)
        except Exception as ex:
            r['error'] = str(ex)[:100]
        r['observed'] = {}
        rows[name] = r
    for s in sessions:
        tag = os.path.basename(s.rstrip('/\\'))
        for line in open(os.path.join(s, 'events.jsonl'), encoding='utf-8'):
            e = json.loads(line)
            if e.get('ev') != 'pkt' or not e.get('hex') or e.get('cls') not in rows:
                continue
            o = rows[e['cls']]['observed'].setdefault(tag, dict(dir=set(), n=0, layouts=collections.Counter(), lens=set(), sample=None))
            o['dir'].add(e['dir']); o['n'] += 1; o['lens'].add(e.get('len'))
            try:
                log, used = emu.run_object(bytes.fromhex(e['hex']))
                lay = ' '.join(layout(emu, log))
                o['layouts'][lay] += 1
                if o['sample'] is None:
                    o['sample'] = values(log)
            except Exception as ex:
                o['layouts']['<decode error: %s>' % str(ex)[:40]] += 1
    for r in rows.values():
        for o in r['observed'].values():
            o['dir'] = sorted(o['dir']); o['lens'] = sorted(x for x in o['lens'] if x is not None)
            o['layouts'] = dict(o['layouts'].most_common(6))
    json.dump(rows, open(OUT, 'w', encoding='utf-8'), ensure_ascii=False, indent=1, default=str)
    obs = sum(1 for r in rows.values() if r['observed'])
    print('%d classes (%d observed) -> %s' % (len(rows), obs, OUT))

if __name__ == '__main__':
    main(sys.argv[1:])
