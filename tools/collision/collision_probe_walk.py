"""Runtime census of the per-tick entity animate walk (Frida, read only) - analysis/reports/collision-k-vs-t1.md 14장.

Caller probe: the prop nodes' RenderItem::animate is driven from one loop, identical in both builds
(T1 0x610060+0x376 / K 0x5a0ea0+0x376). For each list entry (esi, list [world+?] .. [world+0x50594]):
    entry+0x34 != 0                      -> skipped
    model = entry+0x2c; model+0x54 == 0  -> skipped
    now - model+0x50 < 0                 -> skipped
    model+0x8 (root node) -> vtable[10] animate(dt)        (RenderItem::animate -> PhysicsProperty animate)
This probe hooks the per-entry check (T1 0x610386 / K 0x5a11c6) and counts, per interval, entries by outcome
(distinct entries, total visits), plus the root node world translation (+0x94 matrix) so entries near WeaponShop00
(122.4, 56.4) can be listed with their flags and the first bytes of entry / model.

usage: python tools/collision/collision_probe_walk.py --attach <PID> --build K|T1 [--duration 30]
"""
import argparse, json, os, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, 'tools')); sys.path.insert(0, HERE)
from collision_probe_detail import path_ok

B = {'T1': dict(ref='EverPlanet_Free_Server/GameClient.exe', walk=0x610060, check=0x610386),
     'K': dict(ref='GameClient_DP.exe', walk=0x5a0ea0, check=0x5a11c6)}
HOOKS = ('walk', 'check')
SHOP = (122.4, 56.4)

AGENT = r"""
'use strict';
const cfg = %CFG%;
const main = Process.enumerateModules()[0];
const delta = main.base.sub(ptr(0x400000));
let S;
function reset() { S = {walks: 0, visits: 0, out: {skip34: {}, skip54: {}, skipTime: {}, noRoot: {}, pass: {}}, n: {}, near: {}}; }
reset();
function hex(p, n) { try { return Array.from(new Uint8Array(p.readByteArray(n))).map(b => ('0' + b.toString(16)).slice(-2)).join(''); } catch (e) { return null; } }
function tr(p) { try { return [p.add(12).readFloat(), p.add(28).readFloat(), p.add(44).readFloat()].map(x => Math.round(x * 100) / 100); } catch (e) { return null; } }
function hook(name, a, expect, cb) {
  const addr = ptr(a).add(delta);
  let c = '';
  try { c = Array.from(new Uint8Array(addr.readByteArray(expect.length / 2))).map(b => ('0' + b.toString(16)).slice(-2)).join(''); } catch (e) {}
  if (c !== expect) { setTimeout(() => hook(name, a, expect, cb), 200); return; }
  Interceptor.attach(addr, cb); send({ev: 'hooked', name: name, va: a});
}
send({ev: 'module', path: main.path});
hook('walk', cfg.walk, cfg.expect.walk, {onEnter() { S.walks++; }});
hook('check', cfg.check, cfg.expect.check, function () {
  S.visits++;
  const e = this.context.esi, ks = e.toString();
  let o, model = null, root = null, f34 = null, f54 = null, m50 = null, now = null;
  try {
    f34 = e.add(0x34).readU8(); model = e.add(0x2c).readPointer();
    f54 = model.add(0x54).readU8(); m50 = model.add(0x50).readS32(); root = model.add(8).readPointer();
    now = this.context.ebp.add(0xc).readS32();
  } catch (err) {}
  if (f34) o = 'skip34'; else if (!f54) o = 'skip54'; else if (now - m50 < 0) o = 'skipTime'; else if (root === null || root.isNull()) o = 'noRoot'; else o = 'pass';
  S.out[o][ks] = 1;
  S.n[o] = (S.n[o] || 0) + 1;
  if (root && !root.isNull() && !S.near[ks]) {
    const t = tr(root.add(0x94));
    if (t && Math.abs(t[0] - cfg.shop[0]) < cfg.shopR && Math.abs(t[1] - cfg.shop[1]) < cfg.shopR)
      S.near[ks] = {entry: ks, out: o, f34: f34, f54: f54, m50: m50, now: now, pos: t, model: model.toString(), root: root.toString(),
                    entry_hex: hex(e, 0x40), model_hex: hex(model, 0x60)};
  }
});
setInterval(function () {
  const o = {walks: S.walks, visits: S.visits, n: S.n, distinct: {}, near: Object.keys(S.near).map(k => S.near[k])};
  for (const k in S.out) o.distinct[k] = Object.keys(S.out[k]).length;
  send({ev: 'walk', s: o}); reset();
}, cfg.interval * 1000);
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--attach', required=True)
    ap.add_argument('--build', choices=sorted(B), default='K')
    ap.add_argument('--force', action='store_true')
    ap.add_argument('--interval', type=float, default=5.0)
    ap.add_argument('--duration', type=float, default=30.0)
    ap.add_argument('--shop-r', type=float, default=10.0)
    ap.add_argument('--out')
    a = ap.parse_args()
    import frida
    from disasm import Image
    b = B[a.build]
    ref = Image(os.path.join(ROOT, b['ref']))
    cfg = dict(interval=a.interval, shop=SHOP, shopR=a.shop_r, expect={k: ref.read(b[k], 8).hex() for k in HOOKS}, **{k: b[k] for k in HOOKS})
    out = a.out or os.path.join(ROOT, 'analysis', 'trace', '%s-collision-walk-%s.jsonl' % (a.build.lower(), time.strftime('%Y%m%d-%H%M%S')))
    if os.path.exists(out):
        sys.exit('refusing to overwrite %s' % out)
    f = open(out, 'w', encoding='utf-8')
    f.write(json.dumps({'ev': 'probe', 'kind': 'walk', 'build': a.build, 'attach': a.attach, 'hooks': {k: hex(b[k]) for k in HOOKS}}) + '\n')
    ses = frida.attach(int(a.attach) if a.attach.isdigit() else a.attach)
    sc = ses.create_script(AGENT.replace('%CFG%', json.dumps(cfg)))
    st = {'ok': True}

    def on_msg(m, data):
        p = m.get('payload') if m.get('type') == 'send' else m
        if isinstance(p, dict):
            if p.get('ev') == 'module' and not path_ok(a.build, p.get('path')):
                st['ok'] = False
                print('!! attached exe %s does not belong to build %s' % (p.get('path'), a.build))
            p = dict(p, wall=round(time.time(), 3))
        f.write(json.dumps(p, ensure_ascii=False) + '\n'); f.flush()
        if isinstance(p, dict) and p.get('ev') == 'walk':
            s = p['s']
            print('walks %d visits %d | distinct %s | n %s | near shop %s' % (s['walks'], s['visits'], s['distinct'], s['n'],
                  [(x['out'], x['pos'][:2]) for x in s['near'][:6]]))
        else:
            print(json.dumps(p, ensure_ascii=False)[:300])
    sc.on('message', on_msg)
    sc.load()
    time.sleep(0.5)
    if not st['ok'] and not a.force:
        ses.detach(); f.close(); sys.exit(2)
    print('walk probe %s attached for %.0f s -> %s' % (a.build, a.duration, out))
    try:
        time.sleep(a.duration)
    except KeyboardInterrupt:
        pass
    ses.detach(); f.close()


if __name__ == '__main__':
    main()
