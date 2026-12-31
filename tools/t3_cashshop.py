"""Extract the cash shop product list from a T3 capture (PdCsSendProductsInfo fragments).

Fragment = [u32 class][u32 index][u32 total][u8 1][u32 data len][data]; data of all fragments joined = product list.
Inside: length-prefixed UTF-16 strings (u32 chars) followed by a u8 0. Digit-only strings = item ids of the product contents, others =
product names. After a name: [u32 price][u32 price2][u8 flags]... (field meaning beyond price LIKELY/UNKNOWN).
usage: python tools/t3_cashshop.py [session dir]  -> analysis/cashshop/t3-products.csv + .json
"""
import json, os, struct, sys, csv, re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
sess = sys.argv[1] if len(sys.argv) > 1 else open(os.path.join(ROOT, 'analysis/net/CURRENT_T3')).read().strip()
ev = [json.loads(l) for l in open(os.path.join(sess, 'events.jsonl'), encoding='utf-8')]
frags = {}
for e in ev:
    if e['ev'] == 'pkt' and e['cls'] == 'PdCsSendProductsInfo':
        b = bytes.fromhex(e['hex'])
        idx, total = struct.unpack_from('<II', b, 4)
        n = struct.unpack_from('<I', b, 13)[0]
        frags[idx] = b[17:17 + n]
data = b''.join(frags[i] for i in sorted(frags))

names = {}
for l in open(os.path.join(ROOT, 'analysis/dttb-csv/ids.tsv'), encoding='utf-8'):
    p = l.rstrip('\n').split('\t')
    if len(p) >= 3 and p[1] == 'ItemTable':
        names[p[0]] = p[2]


def strings(buf):
    """all plausible u32-length-prefixed UTF-16 strings, as (start, end, text)."""
    out, i = [], 0
    while i + 4 < len(buf):
        n = struct.unpack_from('<I', buf, i)[0]
        if 1 <= n <= 80 and i + 4 + 2 * n <= len(buf):
            raw = buf[i + 4:i + 4 + 2 * n]
            try:
                s = raw.decode('utf-16le')
            except UnicodeDecodeError:
                s = None
            if s and all(ch.isprintable() for ch in s) and (s.isdigit() or re.search(r'[가-힣A-Za-z\[]', s)):
                out.append((i, i + 4 + 2 * n, s)); i += 4 + 2 * n; continue
        i += 1
    return out


prods, cur = [], None
for st, en, s in strings(data):
    if s.isdigit() and len(s) == 9:
        if cur is not None:
            cnt = struct.unpack_from("<I", data, en + 2)[0] if en + 6 <= len(data) else None
            cur['items'].append(dict(item_id=int(s), item_name=names.get(s, ''), count=cnt))
    elif not s.isdigit():
        p1, p2 = struct.unpack_from("<II", data, en + 1)
        cur = dict(name=s, price=p1, price2=p2, flags=data[en + 9], head=data[max(0, st - 6):st].hex(), items=[])
        prods.append(cur)

out = os.path.join(ROOT, 'analysis/cashshop')
os.makedirs(out, exist_ok=True)
json.dump(dict(source=sess, bytes=len(data), fragments=len(frags), products=prods),
          open(os.path.join(out, 't3-products.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
with open(os.path.join(out, 't3-products.csv'), 'w', encoding='utf-8-sig', newline='') as f:
    w = csv.writer(f)
    w.writerow(['name', 'price', 'price2', 'flags', 'items'])
    for p in prods:
        w.writerow([p['name'], p['price'], p['price2'], hex(p['flags']),
                    ' + '.join('%d %s x%s' % (it['item_id'], it['item_name'], it['count']) for it in p['items'])])
print('fragments', len(frags), 'bytes', len(data), 'products', len(prods),
      'with items', sum(1 for p in prods if p['items']))
