"""Runtime probe of the client's OWN movement collision (Frida, read only) - analysis/reports/collision-analysis.md 19장.

Decides why the player walks through props on localhost. Hooks (addresses CONFIRMED static, Thai / K signature match):
  sweep    Thai 0x6cfca0 / K 0x5bc0a0  movement sweep of a Physics step: [esp+4] = contact context
           ctx+0x28..0x2c  MapEntity collision nodes gathered for this step (4 B each)
           ctx+0x58/5c/60/64 -> vectors of triangles (36 B): terrain / MoPath block walls (2 lists) / liquid planes
           return AL = hit
  gather   Thai 0x725ab0 / K 0x592e10  per MapEntity in the query box: eax = entity
           entity+0x6c..0x70 collision node list (4 B each), entity+0x7c 'collision off' byte
  register Thai 0x725a50 / K 0x592db0  anti-stuck at entity registration: esi = entity -> +0x7c after the call
Every --interval seconds one JSON line: calls, prop nodes per sweep, triangles per list, hits, entities with/without
nodes, entities switched off. Interpretation:
  sweep calls 0 while walking          -> the self character does not run Physics collision at all
  sweeps > 0 but prop nodes always 0   -> props are not registered / have no collision nodes (gather: no_nodes high)
  gather off > 0 for the props walked into -> the anti-stuck switch disabled them
  prop nodes > 0 and hits > 0 but still walking through -> the response, not the data (UNKNOWN, next step)

usage (admin terminal, client running and logged in to a map):
  python tools/collision/collision_probe.py --attach GameClient.exe --build K   [--duration 120] [--out analysis/trace/k-collision-probe.jsonl]
  python tools/collision/collision_probe.py --attach GameClient.exe --build T1
Packed K exe: the hooks wait until the code bytes equal GameClient_DP.exe (the unpacked dump).
"""
import argparse, json, os, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, 'tools'))

ADDR = {'T1': dict(sweep=0x6cfca0, gather=0x725ab0, register=0x725a50, ref='EverPlanet_Free_Server/GameClient.exe'),
        'K': dict(sweep=0x5bc0a0, gather=0x592e10, register=0x592db0, ref='GameClient_DP.exe')}

AGENT = r"""
'use strict';
const cfg = %CFG%;
const main = Process.enumerateModules()[0];
const delta = main.base.sub(ptr(0x400000));
const S = {sweep: 0, sweep_hit: 0, nodes: 0, nodes_max: 0, sweeps_with_nodes: 0, tri: [0, 0, 0, 0],
           gather: 0, gather_nodes: 0, gather_no_nodes: 0, gather_off: 0, register: 0, register_off: 0, off_entities: {}};
function vecCount(p, size) { try { const b = p.readPointer(), e = p.add(4).readPointer(); return e.sub(b).toInt32() / size; } catch (x) { return -1; } }
function hook(name, va, expect, onEnter, onLeave) {
  const addr = ptr(va).add(delta);
  let cur = '';
  try { cur = Array.from(new Uint8Array(addr.readByteArray(expect.length / 2))).map(b => ('0' + b.toString(16)).slice(-2)).join(''); } catch (e) {}
  if (cur !== expect) { setTimeout(() => hook(name, va, expect, onEnter, onLeave), 200); return; }
  const cb = {};
  if (onEnter) cb.onEnter = onEnter;
  if (onLeave) cb.onLeave = onLeave;
  Interceptor.attach(addr, cb);
  send({ev: 'hooked', name: name, va: va});
}
hook('sweep', cfg.sweep, cfg.expect.sweep,
  function (args) { this.ctx = args[0]; },
  function (ret) {
    S.sweep++;
    if ((ret.toInt32() & 0xff) !== 0) S.sweep_hit++;
    const n = vecCount(this.ctx.add(0x28), 4);
    if (n > 0) { S.nodes += n; S.sweeps_with_nodes++; if (n > S.nodes_max) S.nodes_max = n; }
    for (let i = 0; i < 4; i++) { try { const v = this.ctx.add(0x58 + 4 * i).readPointer(); const c = vecCount(v, 36); if (c > 0) S.tri[i] += c; } catch (e) {} }
  });
hook('gather', cfg.gather, cfg.expect.gather,
  function (args) {
    const e = this.context.eax; S.gather++;
    const n = vecCount(e.add(0x6c), 4);
    if (n > 0) S.gather_nodes++; else S.gather_no_nodes++;
    try { if (e.add(0x7c).readU8() !== 0) { S.gather_off++; S.off_entities[e.toString()] = 1; } } catch (x) {}
  }, null);
hook('register', cfg.register, cfg.expect.register,
  function (args) { this.e = this.context.esi; },
  function (ret) { S.register++; try { if (this.e.add(0x7c).readU8() !== 0) S.register_off++; } catch (x) {} });
setInterval(function () {
  const o = Object.assign({}, S); o.off_entities = Object.keys(S.off_entities).length;
  o.nodes_avg = S.sweeps_with_nodes ? S.nodes / S.sweeps_with_nodes : 0;
  send({ev: 'stats', s: o});
  S.sweep = S.sweep_hit = S.nodes = S.nodes_max = S.sweeps_with_nodes = 0; S.tri = [0, 0, 0, 0];
  S.gather = S.gather_nodes = S.gather_no_nodes = S.gather_off = 0; S.register = S.register_off = 0;
}, cfg.interval * 1000);
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--attach', required=True, help='process name or pid')
    ap.add_argument('--build', choices=sorted(ADDR), default='K')
    ap.add_argument('--interval', type=float, default=2.0)
    ap.add_argument('--duration', type=float, default=120.0)
    ap.add_argument('--out', default=None)
    a = ap.parse_args()
    import frida
    from disasm import Image
    ad = ADDR[a.build]
    ref = Image(os.path.join(ROOT, ad['ref']))
    cfg = dict(interval=a.interval, sweep=ad['sweep'], gather=ad['gather'], register=ad['register'],
               expect={k: ref.read(ad[k], 8).hex() for k in ('sweep', 'gather', 'register')})
    out = a.out or os.path.join(ROOT, 'analysis', 'trace', '%s-collision-probe-%s.jsonl' % (a.build.lower(), time.strftime('%Y%m%d-%H%M%S')))
    os.makedirs(os.path.dirname(out), exist_ok=True)
    f = open(out, 'w', encoding='utf-8')
    target = int(a.attach) if a.attach.isdigit() else a.attach
    ses = frida.attach(target)
    sc = ses.create_script(AGENT.replace('%CFG%', json.dumps(cfg)))

    def on_msg(m, data):
        p = m.get('payload') if m.get('type') == 'send' else m
        p = dict(p, wall=round(time.time(), 3)) if isinstance(p, dict) else p
        f.write(json.dumps(p, ensure_ascii=False) + '\n'); f.flush()
        print(json.dumps(p, ensure_ascii=False))
    sc.on('message', on_msg)
    sc.load()
    print('probe %s attached to %s for %.0f s -> %s (walk into a building / fence now)' % (a.build, a.attach, a.duration, out))
    try:
        time.sleep(a.duration)
    except KeyboardInterrupt:
        pass
    ses.detach()
    f.close()


if __name__ == '__main__':
    main()
