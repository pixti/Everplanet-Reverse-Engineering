"""Runtime probe of the step that places a prop's collision mesh in the world (Frida, read only) -
analysis/reports/collision-k-vs-t1.md 9~10장.

Detail-probe result (K vs T1, map 259): in K 351 of 379 gathered collision nodes had an IDENTITY world matrix
(PhysicsProperty+0x8c) -> the node bbox sits at the origin -> no BvTree query -> no prop hit; in T1 all were placed.
Static chain (identical in both builds):
  PhysicsProperty ctor        T1 0xb509f0 / K 0xb3b060   +0x24 / +0x54 / +0x8c / +0xbc = identity (0xe7f254)
  Animatable::rewind          T1 0xb50bb0 / K 0xb3b210   (ecx = PhysicsProperty+0xc) owner SiNode world (+0x94, lazy
  Animatable::animate(time)   T1 0xb50c70 / K 0xb3b2d0    0xb3fde0) -> PhysicsProperty+0x24 (and +0x54)
  contact ctx dtor            T1 0x6ce850 / K 0x5bac50   PhysicsProperty+0x24 -> +0x8c (what the prop sweep reads)
  SiNode/RenderItem::animate  T1 0xb40600 [9], 0xb40730 [10] / K 0xb31fe0, 0xb32110: if node+0xd8 (has Animatable
                              property) -> every property dynamic_cast<Animatable> -> its animate
So the prop's collision mesh is only moved to its world place when the prop node is animated.

This probe counts, per interval: rewind / animate calls on PhysicsProperty, how many distinct PhysicsProperty got a
non-identity +0x24, node animate [9]/[10] calls and how many had the property flag +0xd8; plus up to --samples
translations written into PhysicsProperty+0x24 (to see whether WeaponShop00 ~ (122.4, 56.4) is among them).
  phys.animate 0 in K but > 0 in T1  -> the prop nodes are not animated in K (find who calls RenderItem::animate)
  node.animate > 0 but flag 0          -> the property flag +0xd8 is not set in K

usage (admin): python tools/collision/collision_probe_anim.py --attach <PID> --build K|T1 [--duration 60]
"""
import argparse, json, os, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, 'tools')); sys.path.insert(0, HERE)
from collision_probe_detail import path_ok

B = {'T1': dict(ref='EverPlanet_Free_Server/GameClient.exe', rewind=0xb50bb0, animate=0xb50c70, node9=0xb40600, node10=0xb40730),
     'K': dict(ref='GameClient_DP.exe', rewind=0xb3b210, animate=0xb3b2d0, node9=0xb31fe0, node10=0xb32110)}
HOOKS = ('rewind', 'animate', 'node9', 'node10')

AGENT = r"""
'use strict';
const cfg = %CFG%;
const main = Process.enumerateModules()[0];
const delta = main.base.sub(ptr(0x400000));
let S;
function reset() { S = {rewind: 0, animate: 0, placed: {}, identity: {}, node9: 0, node9_flag: 0, node10: 0, node10_flag: 0, samples: []}; }
reset();
function tr(p) { try { return [p.add(12).readFloat(), p.add(28).readFloat(), p.add(44).readFloat()].map(x => Math.round(x * 100) / 100); } catch (e) { return null; } }
function hook(name, a, expect, cb) {
  const addr = ptr(a).add(delta);
  let cur = '';
  try { cur = Array.from(new Uint8Array(addr.readByteArray(expect.length / 2))).map(b => ('0' + b.toString(16)).slice(-2)).join(''); } catch (e) {}
  if (cur !== expect) { setTimeout(() => hook(name, a, expect, cb), 200); return; }
  Interceptor.attach(addr, cb); send({ev: 'hooked', name: name, va: a});
}
send({ev: 'module', path: main.path});
function physLeave(kind) {
  return {
    onEnter(args) { this.pp = this.context.ecx.sub(0xc); },          // ecx = Animatable sub-object at PhysicsProperty+0xc
    onLeave(ret) {
      S[kind]++;
      const t = tr(this.pp.add(0x24)), k = this.pp.toString();
      if (!t) return;
      if (t[0] === 0 && t[1] === 0 && t[2] === 0) S.identity[k] = 1; else S.placed[k] = 1;
      if (S.samples.length < cfg.samples && !(t[0] === 0 && t[1] === 0 && t[2] === 0)) S.samples.push({kind: kind, pp: k, pos: t});
    }
  };
}
hook('rewind', cfg.rewind, cfg.expect.rewind, physLeave('rewind'));
hook('animate', cfg.animate, cfg.expect.animate, physLeave('animate'));
hook('node9', cfg.node9, cfg.expect.node9, {onEnter(args) { S.node9++; try { if (this.context.ecx.add(0xd8).readU8()) S.node9_flag++; } catch (e) {} }});
hook('node10', cfg.node10, cfg.expect.node10, {onEnter(args) { S.node10++; try { if (this.context.ecx.add(0xd8).readU8()) S.node10_flag++; } catch (e) {} }});
setInterval(function () {
  const o = Object.assign({}, S); o.placed = Object.keys(S.placed).length; o.identity = Object.keys(S.identity).length;
  send({ev: 'stats', s: o}); reset();
}, cfg.interval * 1000);
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--attach', required=True, help='PID (see collision_probe_detail.py --list)')
    ap.add_argument('--build', choices=sorted(B), default='K')
    ap.add_argument('--force', action='store_true')
    ap.add_argument('--interval', type=float, default=2.0)
    ap.add_argument('--duration', type=float, default=60.0)
    ap.add_argument('--samples', type=int, default=12)
    ap.add_argument('--out')
    a = ap.parse_args()
    import frida
    from disasm import Image
    b = B[a.build]
    ref = Image(os.path.join(ROOT, b['ref']))
    cfg = dict(interval=a.interval, samples=a.samples, expect={k: ref.read(b[k], 8).hex() for k in HOOKS}, **{k: b[k] for k in HOOKS})
    out = a.out or os.path.join(ROOT, 'analysis', 'trace', '%s-collision-anim-%s.jsonl' % (a.build.lower(), time.strftime('%Y%m%d-%H%M%S')))
    if os.path.exists(out):
        sys.exit('refusing to overwrite %s' % out)
    f = open(out, 'w', encoding='utf-8')
    f.write(json.dumps({'ev': 'probe', 'kind': 'anim', 'build': a.build, 'attach': a.attach, 'hooks': {k: hex(b[k]) for k in HOOKS}}) + '\n')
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
        if isinstance(p, dict) and p.get('ev') == 'stats':
            s = p['s']
            print('stats: phys rewind %d animate %d | placed %d identity %d | node[9] %d flag %d | node[10] %d flag %d | sample %s' % (
                s['rewind'], s['animate'], s['placed'], s['identity'], s['node9'], s['node9_flag'], s['node10'], s['node10_flag'],
                [x['pos'] for x in s['samples'][:4]]))
        else:
            print(json.dumps(p, ensure_ascii=False))
    sc.on('message', on_msg)
    sc.load()
    time.sleep(0.5)
    if not st['ok'] and not a.force:
        ses.detach(); f.close(); sys.exit(2)
    print('anim probe %s attached for %.0f s -> %s  (stand near / walk around the weapon shop)' % (a.build, a.duration, out))
    try:
        time.sleep(a.duration)
    except KeyboardInterrupt:
        pass
    ses.detach(); f.close()


if __name__ == '__main__':
    main()
