"""Detailed runtime probe of the client's movement sweep (Frida, read only) - collision-analysis.md 23~26장,
collision-k-vs-t1.md.

collision_probe.py showed: sweeps run, prop nodes are gathered, hits = exactly 1/3 of the sweeps (except near MoPath
block walls). The ground step 0x889940 (K 0x5c2190) sweeps 3 times per slice: 1 step-up, 2 horizontal, 3 down.
This probe splits every stage of the PROP part of the horizontal sweep and what the step does with the result:

  sweep    T1 0x6cfca0 / K 0x5bc0a0  per call site (return address): calls, hits, result type (+0x74: 1 terrain,
           2 MoPath block cat0, 3 MoPath block cat1, 4 liquid, 5 prop mesh),
           motion struct: start +0x00, move +0x0c, radius +0x24, height +0x28, flag +0x2c; result t +0x70, pos +0x58
  prop     T1 0x6d0460 / K 0x5bc860  calls, nodes in ctx+0x28, AL
  bvtree   T1 0xb54240 / K 0xb3b6b0  (only from the prop sweep) = nodes whose bbox overlapped the move; triangles
           returned into the ctx+0x68 list (36 B each)
  tri      T1 0x6d0f40 / K 0x5bd340  (only from the prop sweep) triangle sweeps and their hits
  step     groundStep T1 0x889940 / K 0x5c2190 (eax = Physics): AL 0 = blocked slice; Physics position before / after
  slide    slideStep  T1 0x88a010 / K 0x5c2860: calls / succeeded
  walk     walkGround T1 0x889390 / K 0x5c1be0 (esi = Physics): remaining time +0x30 == 0 after the call = stopped
  gather   MapEntity filter T1 0x725ab0 / K 0x592e10 (eax = entity): bbox +0x98 (min xyz, max xyz), node list +0x6c,
           collision-off byte +0x7c, bbox-unset marker +0x80 == 0x7e967699
One JSON line per interval + up to --samples horizontal sweeps with prop nodes (start, move, nodes, tris, hit, type,
the gather box ctx+0x10..0x24, each gathered node's world matrix node+0x8c (12 floats; the translation shows WHICH
prop) and the enclosing groundStep result + Physics position before / after).
The attached exe path is checked against --build (K = F:\\dev\\EverPlanet\\GameClient.exe, T1 = EverPlanet_Free_Server).

Reading (walk INTO the weapon shop wall for a few seconds):
  prop.calls 0                      -> 0x6cfca0 never reaches the prop test (ctx list empty at that point)
  bvtree.calls 0 while prop.nodes>0 -> every node failed the bbox test (0xaed420: node bbox vs move box)
  bvtree.tris 0                     -> CmMesh BvTree returns no triangles (mesh empty / wrong space)
  tri.calls > 0, tri.hits 0         -> the triangle sweep misses (geometry / winding / flag +0x2c)
  tri.hits > 0 but no sweep type 5 -> the prop hit loses against the world result (t comparison)

usage (admin): python tools/collision/collision_probe_detail.py --list
               python tools/collision/collision_probe_detail.py --attach <PID> --build K|T1 [--duration 90]
compare:       python tools/collision/probe_compare.py --k <k-detail.jsonl> --t1 <t1-detail.jsonl>
"""
import argparse, json, os, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, 'tools'))

B = {
    'T1': dict(ref='EverPlanet_Free_Server/GameClient.exe', sweep=0x6cfca0, prop=0x6d0460, bvtree=0xb54240, tri=0x6d0f40,
               sites={0x889a79: 'ground.stepup', 0x889b7f: 'ground.horizontal', 0x889d0e: 'ground.down',
                      0x88a15d: 'ground2.1', 0x88a3d8: 'ground2.2', 0x88aa51: 'air.1', 0x88af26: 'air2.1',
                      0x88b577: 'air2.2', 0x88be5a: 'mode2.1', 0x88bf6a: 'mode2.2', 0x88c5b9: 'c490.1'},
               prop_bvt=[0x6d0861], prop_tri=[0x6d0b88, 0x6d0cdd, 0x6d0df9],
               step=0x889940, slide=0x88a010, walk=0x889390, gather=0x725ab0, path_has='everplanet_free_server'),
    'K': dict(ref='GameClient_DP.exe', sweep=0x5bc0a0, prop=0x5bc860, bvtree=0xb3b6b0, tri=0x5bd340,
              sites={0x5c22c9: 'ground.stepup', 0x5c23cf: 'ground.horizontal', 0x5c255e: 'ground.down',
                     0x5c29ad: 'ground2.1', 0x5c2c28: 'ground2.2', 0x5c32a1: 'air.1', 0x5c3776: 'air2.1',
                     0x5c3dc7: 'air2.2', 0x5c46aa: 'mode2.1', 0x5c47ba: 'mode2.2', 0x5c4e09: 'c490.1'},
              prop_bvt=[0x5bcc61], prop_tri=[0x5bcf88, 0x5bd0dd, 0x5bd1f9],
              step=0x5c2190, slide=0x5c2860, walk=0x5c1be0, gather=0x592e10, path_has=None),
}
HOOKS = ('sweep', 'prop', 'bvtree', 'tri', 'step', 'slide', 'walk', 'gather')

AGENT = r"""
'use strict';
const cfg = %CFG%;
const main = Process.enumerateModules()[0];
const delta = main.base.sub(ptr(0x400000));
function va(p) { return p.sub(delta).toUInt32(); }
const sites = {}; for (const k in cfg.sites) sites[k] = cfg.sites[k];
const bvtSites = new Set(cfg.prop_bvt), triSites = new Set(cfg.prop_tri);
let S, curStep = null;
function reset() {
  S = {sweep: {}, prop: {calls: 0, hits: 0, nodes: 0}, bvtree: {calls: 0, tris: 0, zero: 0}, tri: {calls: 0, hits: 0},
       step: {calls: 0, blocked: 0, moved: 0, dist: 0}, slide: {calls: 0, ok: 0}, walk: {calls: 0, stopped: 0},
       gather: {calls: 0, off: 0}, entities: {}, samples: [], pos: null};
}
reset();
function vc(p, size) { try { const b = p.readPointer(), e = p.add(4).readPointer(); return e.sub(b).toInt32() / size; } catch (x) { return -1; } }
function v3(p) { try { return [p.readFloat(), p.add(4).readFloat(), p.add(8).readFloat()].map(x => Math.round(x * 1000) / 1000); } catch (x) { return null; } }
function ppos(ph) { try { const m = ph.add(0x10).readPointer(); return m.isNull() ? null : v3(m.add(4)); } catch (e) { return null; } }
function hook(name, a, expect, cb) {
  const addr = ptr(a).add(delta);
  let cur = '';
  try { cur = Array.from(new Uint8Array(addr.readByteArray(expect.length / 2))).map(b => ('0' + b.toString(16)).slice(-2)).join(''); } catch (e) {}
  if (cur !== expect) { setTimeout(() => hook(name, a, expect, cb), 200); return; }
  Interceptor.attach(addr, cb); send({ev: 'hooked', name: name, va: a});
}
send({ev: 'module', path: main.path, base: main.base.toString(), size: main.size});
hook('sweep', cfg.sweep, cfg.expect.sweep, {
  onEnter(args) {
    this.site = sites[va(this.returnAddress)] || ('0x' + va(this.returnAddress).toString(16));
    this.ctx = args[0]; this.m = args[1];
    this.nodes = vc(this.ctx.add(0x28), 4);
    if (this.site === 'ground.horizontal' && this.nodes > 0 && S.samples.length < cfg.samples) {
      this.sample = {start: v3(this.m), move: v3(this.m.add(0xc)), r: this.m.add(0x24).readFloat(), h: this.m.add(0x28).readFloat(),
                     flag: this.m.add(0x2c).readU8(), nodes: this.nodes, prop0: S.prop.calls, bvt0: S.bvtree.tris, tri0: S.tri.calls, trih0: S.tri.hits,
                     gather_box: [v3(this.ctx.add(0x10)), v3(this.ctx.add(0x1c))], node_tf: [], node_ptr: []};
      try {
        const b = this.ctx.add(0x28).readPointer();
        for (let i = 0; i < Math.min(this.nodes, 8); i++) {
          const n = b.add(4 * i).readPointer(), m = [];
          for (let k = 0; k < 12; k++) m.push(Math.round(n.add(0x8c + 4 * k).readFloat() * 100) / 100);
          this.sample.node_tf.push(m); this.sample.node_ptr.push(n.toString());
        }
      } catch (e) { this.sample.node_err = '' + e; }
      if (curStep) curStep.sample = this.sample;
    }
  },
  onLeave(ret) {
    const s = S.sweep[this.site] || (S.sweep[this.site] = {calls: 0, hit: 0, types: {}, with_nodes: 0});
    s.calls++; if (this.nodes > 0) s.with_nodes++;
    if ((ret.toInt32() & 0xff) !== 0) {
      s.hit++;
      const t = this.m.add(0x74).readU32();
      s.types[t] = (s.types[t] || 0) + 1;
    }
    if (this.sample) {
      const x = this.sample;
      x.hit = (ret.toInt32() & 0xff) !== 0; x.type = this.m.add(0x74).readU32(); x.t = this.m.add(0x70).readFloat(); x.out = v3(this.m.add(0x58));
      x.prop_calls = S.prop.calls - x.prop0; x.bvt_tris = S.bvtree.tris - x.bvt0; x.tri_calls = S.tri.calls - x.tri0; x.tri_hits = S.tri.hits - x.trih0;
      delete x.prop0; delete x.bvt0; delete x.tri0; delete x.trih0;
      S.samples.push(x);
    }
  }
});
hook('prop', cfg.prop, cfg.expect.prop, {
  onEnter(args) { S.prop.calls++; const n = vc(args[0].add(0x28), 4); if (n > 0) S.prop.nodes += n; },
  onLeave(ret) { if ((ret.toInt32() & 0xff) !== 0) S.prop.hits++; }
});
hook('bvtree', cfg.bvtree, cfg.expect.bvtree, {
  onEnter(args) { this.mine = bvtSites.has(va(this.returnAddress)); this.list = args[1]; },
  onLeave(ret) { if (!this.mine) return; S.bvtree.calls++; const n = vc(this.list, 36); if (n > 0) S.bvtree.tris += n; else S.bvtree.zero++; }
});
hook('tri', cfg.tri, cfg.expect.tri, {
  onEnter(args) { this.mine = triSites.has(va(this.returnAddress)); },
  onLeave(ret) { if (!this.mine) return; S.tri.calls++; if ((ret.toInt32() & 0xff) !== 0) S.tri.hits++; }
});
// groundStep (eax = Physics): AL 1 = moved this slice, 0 = blocked (t x dist < 0.1) -> walkGround tries slideStep
hook('step', cfg.step, cfg.expect.step, {
  onEnter(args) { this.ph = this.context.eax; this.p0 = ppos(this.ph); curStep = this; },
  onLeave(ret) {
    const ok = (ret.toInt32() & 0xff) !== 0, p1 = ppos(this.ph);
    S.step.calls++; if (ok) S.step.moved++; else S.step.blocked++;
    if (this.p0 && p1) S.step.dist += Math.hypot(p1[0] - this.p0[0], p1[1] - this.p0[1]);
    S.pos = p1;
    if (this.sample) { this.sample.step_ret = ok; this.sample.phys_before = this.p0; this.sample.phys_after = p1; }
    curStep = null;
  }
});
hook('slide', cfg.slide, cfg.expect.slide, {
  onLeave(ret) { S.slide.calls++; if ((ret.toInt32() & 0xff) !== 0) S.slide.ok++; }
});
// walkGround (esi = Physics): remaining time +0x30 == 0 after the call = stopped this step
hook('walk', cfg.walk, cfg.expect.walk, {
  onEnter(args) { this.ph = this.context.esi; },
  onLeave(ret) { S.walk.calls++; try { if (this.ph.add(0x30).readFloat() === 0) S.walk.stopped++; } catch (e) {} }
});
// MapEntity filter (eax = entity)
hook('gather', cfg.gather, cfg.expect.gather, {
  onEnter(args) {
    const e = this.context.eax; S.gather.calls++;
    let off = 0; try { off = e.add(0x7c).readU8(); } catch (x) {}
    if (off) S.gather.off++;
    const k = e.toString();
    if (!S.entities[k] && Object.keys(S.entities).length < cfg.max_entities) {
      try {
        const bb = []; for (let i = 0; i < 6; i++) bb.push(Math.round(e.add(0x98 + 4 * i).readFloat() * 100) / 100);
        const nodes = vc(e.add(0x6c), 4), np = [];
        try { const b = e.add(0x6c).readPointer(); for (let i = 0; i < Math.min(nodes, 8); i++) np.push(b.add(4 * i).readPointer().toString()); } catch (x) {}
        S.entities[k] = {bbox: bb, nodes: nodes, node_ptr: np, off: off, bbox_unset: e.add(0x80).readU32() === 0x7e967699};
      } catch (x) {}
    }
  }
});
setInterval(function () { send({ev: 'stats', s: S}); reset(); }, cfg.interval * 1000);
"""


def path_ok(build, path):
    pl = (path or '').replace('/', '\\').lower()
    if B[build]['path_has']:
        return B[build]['path_has'] in pl
    # K = the Korean client F:\dev\EverPlanet\GameClient.exe or its shim copy F:\dev\EverPlanet_KShim\GameClient.exe
    return (pl.endswith('\\everplanet\\gameclient.exe') or pl.endswith('\\everplanet_kshim\\gameclient.exe')) and 'free_server' not in pl


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--attach', help='process name or PID (use the PID whenever K and T1 might both run)')
    ap.add_argument('--list', action='store_true', help='list running GameClient processes with their exe paths and exit')
    ap.add_argument('--build', choices=sorted(B), default='K')
    ap.add_argument('--force', action='store_true', help='keep going when the attached exe path does not match --build')
    ap.add_argument('--interval', type=float, default=2.0)
    ap.add_argument('--duration', type=float, default=90.0)
    ap.add_argument('--samples', type=int, default=4)
    ap.add_argument('--max-entities', type=int, default=60, help='distinct MapEntity records per interval')
    ap.add_argument('--out')
    a = ap.parse_args()
    import frida
    if a.list or not a.attach:
        for p in frida.get_local_device().enumerate_processes(scope='full'):
            if 'gameclient' in p.name.lower():
                path = p.parameters.get('path')
                print(p.pid, p.name, path, '-> build', 'T1' if path_ok('T1', path) else 'K' if path_ok('K', path) else '?')
        return
    from disasm import Image
    b = B[a.build]
    ref = Image(os.path.join(ROOT, b['ref']))
    cfg = dict(interval=a.interval, samples=a.samples, max_entities=a.max_entities,
               sites={str(k): v for k, v in b['sites'].items()}, prop_bvt=b['prop_bvt'], prop_tri=b['prop_tri'],
               expect={k: ref.read(b[k], 8).hex() for k in HOOKS}, **{k: b[k] for k in HOOKS})
    out = a.out or os.path.join(ROOT, 'analysis', 'trace', '%s-collision-detail-%s.jsonl' % (a.build.lower(), time.strftime('%Y%m%d-%H%M%S')))
    if os.path.exists(out):
        sys.exit('refusing to overwrite %s' % out)
    os.makedirs(os.path.dirname(out), exist_ok=True)
    f = open(out, 'w', encoding='utf-8')
    f.write(json.dumps({'ev': 'probe', 'build': a.build, 'attach': a.attach, 'ref': b['ref'], 'cfg_hooks': {k: hex(b[k]) for k in HOOKS},
                        'started': time.strftime('%Y-%m-%d %H:%M:%S')}) + '\n')
    ses = frida.attach(int(a.attach) if a.attach.isdigit() else a.attach)
    sc = ses.create_script(AGENT.replace('%CFG%', json.dumps(cfg)))
    state = {'ok': True, 'hooked': set(), 'module': None}

    def on_msg(m, data):
        p = m.get('payload') if m.get('type') == 'send' else m
        if isinstance(p, dict):
            if p.get('ev') == 'module':
                state['module'] = p.get('path')
                if not path_ok(a.build, p.get('path')):
                    state['ok'] = False
                    print('!! attached exe %s does not belong to build %s (see --list, attach by PID; --force overrides)' % (p.get('path'), a.build))
            elif p.get('ev') == 'hooked':
                state['hooked'].add(p.get('name'))
            p = dict(p, wall=round(time.time(), 3))
        f.write(json.dumps(p, ensure_ascii=False) + '\n'); f.flush()
        if not (isinstance(p, dict) and p.get('ev') == 'stats'):
            print(json.dumps(p, ensure_ascii=False))
        else:
            s = p['s']
            h = s['sweep'].get('ground.horizontal', {})
            print('stats: horiz %s hit %s types %s | prop %d/%d | bvt %d tris %d | tri %d/%d | step %d blocked %d | slide %d/%d | stop %d | pos %s' % (
                h.get('calls', 0), h.get('hit', 0), h.get('types', {}), s['prop']['calls'], s['prop']['hits'], s['bvtree']['calls'],
                s['bvtree']['tris'], s['tri']['calls'], s['tri']['hits'], s['step']['calls'], s['step']['blocked'],
                s['slide']['calls'], s['slide']['ok'], s['walk']['stopped'], s['pos']))
    sc.on('message', on_msg)
    sc.load()
    time.sleep(0.5)
    if not state['ok'] and not a.force:
        ses.detach(); f.close(); sys.exit(2)
    print('detail probe %s attached to %s (%s) for %.0f s -> %s' % (a.build, a.attach, state['module'], a.duration, out))
    print('  walk straight INTO the weapon shop west wall (x ~ 117.7) towards the east and keep pushing')
    try:
        t0 = time.time()
        while time.time() - t0 < a.duration:
            time.sleep(1)
            if time.time() - t0 > 15 and len(state['hooked']) < len(HOOKS) and not state.get('warned'):
                state['warned'] = True
                print('!! only %s hooked after 15 s - code bytes differ from %s (wrong exe / not unpacked yet)' % (sorted(state['hooked']), b['ref']))
    except KeyboardInterrupt:
        pass
    ses.detach(); f.close()


if __name__ == '__main__':
    main()
