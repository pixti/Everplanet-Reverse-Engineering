"""Frame clock vs model start time (Frida, read only) - analysis/reports/collision-k-vs-t1.md 14장.

Walk probe: in K the map prop models carry start/last time (+0x48 / +0x50) ~1.43e9 ms AHEAD of the walk clock, so
the per-tick entity walk (K 0x5a0ea0) skips them forever (now - model+0x50 < 0). Model play sites (e.g. K 0x6fdef7)
read the start time from the global frame clock [0xe66084]; the clock writers (K 0xb87d2d / 0xb87fed / 0xb8862d /
0xb88a5f) store eax = the clock source.
This probe (attach BEFORE map entry) logs: the import behind [0xe8751c] (the clock source), every clock write whose
value jumps by more than --jump ms from the previous one (with backtrace), per-site write counts / min / max, and the
values given to the model play (K 0xb3ada0, time -> +0x48/+0x50) and the clone copy (K 0xb3afda) that differ from the clock by more than --jump ms (with backtraces), so the moment the map props get the wrong clock can be pinned.

usage: python tools/collision/collision_probe_clock.py --attach <PID> --build K [--duration 90]
"""
import argparse, json, os, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, 'tools')); sys.path.insert(0, HERE)
from collision_probe_detail import path_ok

B = {'K': dict(ref='GameClient_DP.exe', clock=0xe66084, iat=0xe8751c,
               writers=[0xb87d2d, 0xb87fed, 0xb8862d, 0xb88a5f],
               play=0xb3ada0, copy=0xb3afda)}

AGENT = r"""
'use strict';
const cfg = %CFG%;
const main = Process.enumerateModules()[0];
const lo = main.base, hi = main.base.add(main.size);
const delta = main.base.sub(ptr(0x400000));
function sva(p) { p = ptr(p); return (p.compare(lo) >= 0 && p.compare(hi) < 0) ? '0x' + p.sub(delta).toString(16).replace('0x', '') : String(DebugSymbol.fromAddress(p)); }
function bt(ctx) { try { return Thread.backtrace(ctx, Backtracer.ACCURATE).slice(0, 10).map(sva); } catch (e) { return []; } }
send({ev: 'module', path: main.path});
const clk = ptr(cfg.clock).add(delta);
let iatv = null; try { iatv = ptr(cfg.iat).add(delta).readPointer(); } catch (e) {}
send({ev: 'iat', va: cfg.iat, target: iatv ? String(DebugSymbol.fromAddress(iatv)) : null, clock_now: clk.readU32()});
let W = {}, P = {}, last = clk.readU32(), jumps = 0;
cfg.writers.forEach(function (a) {
  Interceptor.attach(ptr(a).add(delta), function () {
    const v = this.context.eax.toUInt32();
    const r = W[a] || (W[a] = {site: '0x' + a.toString(16), n: 0, min: v, max: v});
    r.n++; if (v < r.min) r.min = v; if (v > r.max) r.max = v;
    if (Math.abs(v - last) > cfg.jump && jumps < cfg.maxJumps) { jumps++; send({ev: 'jump', site: r.site, from: last, to: v, bt: bt(this.context)}); }
    last = v;
  });
});
function playRec(site, v, ctx) {
  const c = clk.readU32(), off = v - c;
  const r = P[site] || (P[site] = {site: site, n: 0, ok: 0, bad: 0, bad_min: null, bad_max: null, bt_bad: [], bt_ok: null});
  r.n++;
  if (Math.abs(off) > cfg.jump) {
    r.bad++; if (r.bad_min === null || v < r.bad_min) r.bad_min = v; if (r.bad_max === null || v > r.bad_max) r.bad_max = v;
    if (r.bt_bad.length < 3) r.bt_bad.push({v: v, clock: c, bt: bt(ctx)});
  } else { r.ok++; if (!r.bt_ok) r.bt_ok = {v: v, clock: c, bt: bt(ctx)}; }
}
// play(model = eax, time = [esp+4] at entry): model+0x48 = model+0x50 = time
Interceptor.attach(ptr(cfg.play).add(delta), function () { playRec('play', this.context.esp.add(4).readU32(), this.context); });
// clone: [ebx+0x48] = ecx (= source model +0x48)
Interceptor.attach(ptr(cfg.copy).add(delta), function () { playRec('copy', this.context.ecx.toUInt32(), this.context); });
setInterval(function () { send({ev: 'clock', clock: clk.readU32(), writers: Object.keys(W).map(k => W[k]), plays: Object.keys(P).map(k => P[k])}); W = {}; P = {}; }, cfg.interval * 1000);
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--attach', required=True)
    ap.add_argument('--build', choices=sorted(B), default='K')
    ap.add_argument('--force', action='store_true')
    ap.add_argument('--interval', type=float, default=5.0)
    ap.add_argument('--duration', type=float, default=90.0)
    ap.add_argument('--jump', type=int, default=100000)
    ap.add_argument('--max-jumps', type=int, default=40)
    ap.add_argument('--out')
    a = ap.parse_args()
    import frida
    b = B[a.build]
    cfg = dict(interval=a.interval, jump=a.jump, maxJumps=a.max_jumps, clock=b['clock'], iat=b['iat'], writers=b['writers'], play=b['play'], copy=b['copy'])
    out = a.out or os.path.join(ROOT, 'analysis', 'trace', '%s-collision-clock-%s.jsonl' % (a.build.lower(), time.strftime('%Y%m%d-%H%M%S')))
    if os.path.exists(out):
        sys.exit('refusing to overwrite %s' % out)
    f = open(out, 'w', encoding='utf-8')
    f.write(json.dumps({'ev': 'probe', 'kind': 'clock', 'build': a.build, 'attach': a.attach}) + '\n')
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
        print(json.dumps(p, ensure_ascii=False)[:400])
    sc.on('message', on_msg)
    sc.load()
    time.sleep(0.5)
    if not st['ok'] and not a.force:
        ses.detach(); f.close(); sys.exit(2)
    print('clock probe %s attached for %.0f s -> %s' % (a.build, a.duration, out))
    try:
        time.sleep(a.duration)
    except KeyboardInterrupt:
        pass
    ses.detach(); f.close()


if __name__ == '__main__':
    main()
