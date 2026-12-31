"""Dump the K client's monster movement grids per map (read only, Frida) -> analysis/world/grids/<mapId>.bin

K CzIntel path moves (PdIntelIdlePathMove 0x7b14a0 -> 0x6ffb30 -> 0x48c9b0) run the grid path finder 0x475b10; a path whose
start or end cell is not 0 fails and the client ignores the move (2026-11-02: 311/311 ok paths had both cells 0, 101/101
failures had a cell 1 or 255). The grid of a monster = world(+0x38)+0x24 [template(+0x2e8)+0x44] (selector 0x70a240);
the world holds 3 grids (0 ground: BMK1 + water/void 255, 1 water, 2 BMK1 only), 1 byte per 1x1 world cell, row major,
origin (0, 0). Grid object: [vt][1][W][H][data begin][data end].
File: b'EPG1' [u32 W][u32 H][u32 3] then 3 x W*H bytes. Plus monster -> grid index lines in grids/monster-grid.json.

usage: py -3.13 tools/k_grid_dump.py [--maps all|<id,id>] [--wait 20]   (client in game, server admin port 3399)
"""
import argparse, json, os, socket, struct, sys, time
import frida

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, 'analysis', 'world', 'grids')
JS = r"""
const base = Process.enumerateModules()[0].base.sub(ptr(0x400000));
const seen = {};
Interceptor.attach(base.add(0x70a240), { onEnter(args) {
  const m = this.context.ecx;
  try {
    const w = m.add(0x38).readPointer(); const t = m.add(0x2e8).readPointer(); const idx = t.add(0x44).readU32();
    let mid = null;
    for (let o = 0; o < 0x40 && mid === null; o += 4) { const v = t.add(o).readU32(); if (v >= 3000000 && v < 5000000) mid = v; }
    const key = w.toString() + ':' + mid;
    if (seen[key]) return; seen[key] = 1;
    const grids = [];
    for (let i = 0; i < 3; i++) {
      const g = w.add(0x24 + 4 * i).readPointer();
      const W = g.add(8).readU32(), H = g.add(12).readU32(), b = g.add(16).readPointer(), e = g.add(20).readPointer();
      grids.push({W: W, H: H, n: e.sub(b).toInt32(), b: b});
    }
    const blobs = grids.map(g => g.b.readByteArray(g.n));
    send({world: w.toString(), mid: mid, idx: idx, W: grids[0].W, H: grids[0].H}, concat(blobs));
  } catch (e) { send({err: '' + e}); }
}});
function concat(bs) { let n = 0; bs.forEach(b => n += b.byteLength); const u = new Uint8Array(n); let p = 0; bs.forEach(b => { u.set(new Uint8Array(b), p); p += b.byteLength; }); return u.buffer; }
"""


def admin(op, args):
    s = socket.create_connection(('127.0.0.1', 3399), timeout=10)
    f = s.makefile('rw', encoding='utf-8')
    f.write(json.dumps({'op': op, 'args': args}) + '\n'); f.flush()
    r = json.loads(f.readline()); s.close(); return r


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--maps', default='all')
    ap.add_argument('--wait', type=float, default=20)
    a = ap.parse_args()
    os.makedirs(OUT, exist_ok=True)
    cat = json.load(open(os.path.join(ROOT, 'analysis', 'catalog', 'map-catalog.json'), encoding='utf-8'))['maps']
    if a.maps == 'all':
        ids = [r['map_id_numeric'] for r in cat if r.get('map_id_numeric') and (r.get('object_counts') or {}).get('MoMonster', 0) > 0
               and r['key'].startswith('n')]
    else:
        ids = [int(x) for x in a.maps.split(',')]
    mg_path = os.path.join(OUT, 'monster-grid.json')
    mg = json.load(open(mg_path)) if os.path.exists(mg_path) else {}
    got = {}

    def on(msg, data):
        if msg.get('type') != 'send':
            print(msg); return
        p = msg['payload']
        if 'err' in p:
            return
        got.setdefault(p['world'], (p, data))
        if p['mid']:
            mg[str(p['mid'])] = p['idx']
    ses = frida.attach('GameClient.exe')
    sc = ses.create_script(JS); sc.on('message', on); sc.load()
    done = 0
    for mid in ids:
        if os.path.exists(os.path.join(OUT, '%d.bin' % mid)):
            continue
        cur = admin('live', {}).get('data', {}).get('map')
        before = set(got)
        if cur != mid:
            r = admin('warp', {'map': mid})
            if not r.get('ok'):
                print(mid, 'warp failed', r); continue
        t0 = time.time(); hit = None
        while time.time() - t0 < a.wait:
            time.sleep(0.5)
            new = [w for w in got if w not in before]
            if new and admin('live', {}).get('data', {}).get('map') == mid:
                hit = got[new[0]]; break
        if not hit:
            print(mid, 'no monster move seen'); continue
        p, data = hit
        n = p['W'] * p['H']
        if len(data) != 3 * n:
            print(mid, 'size mismatch', len(data), n); continue
        open(os.path.join(OUT, '%d.bin' % mid), 'wb').write(b'EPG1' + struct.pack('<III', p['W'], p['H'], 3) + data)
        json.dump(mg, open(mg_path, 'w'), indent=0, sort_keys=True)
        done += 1
        print(mid, 'saved', p['W'], p['H'], flush=True)
    ses.detach()
    print('done', done, 'of', len(ids))


if __name__ == '__main__':
    main()
