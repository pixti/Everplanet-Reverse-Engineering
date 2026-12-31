"""Runtime caller census of RenderItem::animate [10] / SiNode::animate [9] (Frida, read only) -
analysis/reports/collision-k-vs-t1.md 14장.

Anim probe (13장): K animates ~20 PhysicsProperty per tick, T1 ~440 -> the map prop nodes are not in K's animate walk.
RenderItem::animate is a virtual (vtable slot 10), so static xrefs do not show who walks the props. This probe records,
per return address (converted back to the static VA of the build):
  calls, calls whose node has the Animatable flag +0xd8, distinct nodes (capped), PhysicsProperty animates made
  under it and how many of those landed near WeaponShop00 (122.4, 56.4), plus up to --bt backtraces (static VAs).
A node whose PhysicsProperty is placed near the weapon shop gets its own backtraces ('shop' records), so the T1 chain
load -> walk -> RenderItem::animate -> PhysicsProperty animate can be read off directly.

usage: python tools/collision/collision_probe_caller.py --attach <PID> --build K|T1 [--duration 40]
"""
import argparse, json, os, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, 'tools')); sys.path.insert(0, HERE)
from collision_probe_detail import path_ok

B = {'T1': dict(ref='EverPlanet_Free_Server/GameClient.exe', animate=0xb50c70, node9=0xb40600, node10=0xb40730),
     'K': dict(ref='GameClient_DP.exe', animate=0xb3b2d0, node9=0xb31fe0, node10=0xb32110)}
HOOKS = ('animate', 'node9', 'node10')
SHOP = (122.4, 56.4)

AGENT = r"""
'use strict';
const cfg = %CFG%;
const main = Process.enumerateModules()[0];
const lo = main.base, hi = main.base.add(main.size);
const delta = main.base.sub(ptr(0x400000));
function sva(p) { p = ptr(p); return (p.compare(lo) >= 0 && p.compare(hi) < 0) ? '0x' + p.sub(delta).toString(16).replace('0x', '') : 'ext:' + p; }
let C = {}, cur = null, shop = {}, total = {node9: 0, node10: 0, phys: 0};
function rec(kind, ret) {
  const k = kind + '@' + sva(ret);
  let r = C[k];
  if (!r) r = C[k] = {kind: kind, ret: sva(ret), calls: 0, flag: 0, nodes: {}, nn: 0, phys: 0, shop: 0, bt: []};
  return r;
}
function bt(ctx) { try { return Thread.backtrace(ctx, Backtracer.ACCURATE).slice(0, cfg.depth).map(sva); } catch (e) { return []; } }
function hook(name, a, expect, cb) {
  const addr = ptr(a).add(delta);
  let c = '';
  try { c = Array.from(new Uint8Array(addr.readByteArray(expect.length / 2))).map(b => ('0' + b.toString(16)).slice(-2)).join(''); } catch (e) {}
  if (c !== expect) { setTimeout(() => hook(name, a, expect, cb), 200); return; }
  Interceptor.attach(addr, cb); send({ev: 'hooked', name: name, va: a});
}
send({ev: 'module', path: main.path});
function nodeHook(kind) {
  return {
    onEnter(args) {
      total[kind]++;
      const r = rec(kind, this.returnAddress), n = this.context.ecx;
      r.calls++;
      try { if (n.add(0xd8).readU8()) r.flag++; } catch (e) {}
      const ns = n.toString();
      if (r.nn < cfg.maxNodes && !r.nodes[ns]) { r.nodes[ns] = 1; r.nn++; }
      if (r.bt.length < cfg.bt && (r.calls % 97) === 1) r.bt.push(bt(this.context));
      this.prev = cur; cur = {r: r, node: ns, ctx: this.context};
    },
    onLeave() { cur = this.prev; }
  };
}
hook('node9', cfg.node9, cfg.expect.node9, nodeHook('node9'));
hook('node10', cfg.node10, cfg.expect.node10, nodeHook('node10'));
hook('animate', cfg.animate, cfg.expect.animate, {
  onEnter(args) { this.pp = this.context.ecx.sub(0xc); this.ctx = this.context; },
  onLeave() {
    total.phys++;
    if (!cur) return;
    cur.r.phys++;
    let x, y;
    try { x = this.pp.add(0x24 + 12).readFloat(); y = this.pp.add(0x24 + 28).readFloat(); } catch (e) { return; }
    if (Math.abs(x - cfg.shop[0]) < cfg.shopR && Math.abs(y - cfg.shop[1]) < cfg.shopR) {
      cur.r.shop++;
      const k = this.pp.toString();
      if (!shop[k]) shop[k] = {pp: k, node: cur.node, pos: [x, y].map(v => Math.round(v * 100) / 100), caller: cur.r.ret, bt: bt(this.ctx), node_bt: bt(cur.ctx)};
    }
  }
});
setInterval(function () {
  const out = Object.keys(C).map(k => { const r = C[k]; return {kind: r.kind, ret: r.ret, calls: r.calls, flag: r.flag, nodes: r.nn, phys: r.phys, shop: r.shop, bt: r.bt}; });
  send({ev: 'callers', total: total, callers: out, shop: Object.keys(shop).map(k => shop[k])});
  C = {}; shop = {}; total = {node9: 0, node10: 0, phys: 0};
}, cfg.interval * 1000);
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--attach', required=True, help='PID (see collision_probe_detail.py --list)')
    ap.add_argument('--build', choices=sorted(B), default='K')
    ap.add_argument('--force', action='store_true')
    ap.add_argument('--interval', type=float, default=5.0)
    ap.add_argument('--duration', type=float, default=40.0)
    ap.add_argument('--bt', type=int, default=3, help='backtraces kept per caller per interval')
    ap.add_argument('--depth', type=int, default=10)
    ap.add_argument('--max-nodes', type=int, default=5000)
    ap.add_argument('--shop-r', type=float, default=8.0)
    ap.add_argument('--out')
    a = ap.parse_args()
    import frida
    from disasm import Image
    b = B[a.build]
    ref = Image(os.path.join(ROOT, b['ref']))
    cfg = dict(interval=a.interval, bt=a.bt, depth=a.depth, maxNodes=a.max_nodes, shop=SHOP, shopR=a.shop_r,
               expect={k: ref.read(b[k], 8).hex() for k in HOOKS}, **{k: b[k] for k in HOOKS})
    out = a.out or os.path.join(ROOT, 'analysis', 'trace', '%s-collision-caller-%s.jsonl' % (a.build.lower(), time.strftime('%Y%m%d-%H%M%S')))
    if os.path.exists(out):
        sys.exit('refusing to overwrite %s' % out)
    f = open(out, 'w', encoding='utf-8')
    f.write(json.dumps({'ev': 'probe', 'kind': 'caller', 'build': a.build, 'attach': a.attach, 'hooks': {k: hex(b[k]) for k in HOOKS}}) + '\n')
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
        if isinstance(p, dict) and p.get('ev') == 'callers':
            top = sorted(p['callers'], key=lambda r: -r['calls'])[:6]
            print('total %s | shop pp %d | top %s' % (p['total'], len(p['shop']),
                  ', '.join('%s %s:%d/f%d/n%d/p%d' % (r['kind'], r['ret'], r['calls'], r['flag'], r['nodes'], r['phys']) for r in top)))
        else:
            print(json.dumps(p, ensure_ascii=False)[:300])
    sc.on('message', on_msg)
    sc.load()
    time.sleep(0.5)
    if not st['ok'] and not a.force:
        ses.detach(); f.close(); sys.exit(2)
    print('caller probe %s attached for %.0f s -> %s' % (a.build, a.duration, out))
    try:
        time.sleep(a.duration)
    except KeyboardInterrupt:
        pass
    ses.detach(); f.close()


if __name__ == '__main__':
    main()
