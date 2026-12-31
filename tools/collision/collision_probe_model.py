"""Where are the skipped prop models created? (Frida, read only) - analysis/reports/collision-k-vs-t1.md 14장.

Walk probe: in K the map prop models (vtable K 0xd739b8 / T1 0xd8ef84) have start/last time +0x48/+0x50 ~1.43e9 ms
ahead of the walk clock (timeGetTime) and are skipped. play() (K 0xb3ada0) and the clone copy (K 0xb3afda) never got
such a value, so the value is written somewhere else.
Attach BEFORE map entry. This probe hooks every store of the model vtable ('mov [reg], vtable' = the inlined model constructors) and keeps model -> {site, backtrace}. It also hooks the walk check (K 0x5a11c6 / T1 0x610386) and, for
entries whose root node sits near WeaponShop00 or that are skipped by the time test, reports the creation site,
backtrace and the current +0x48/+0x50 of the model. 

usage: python tools/collision/collision_probe_model.py --attach <PID> --build K|T1 [--duration 90]
"""
import argparse, json, os, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, 'tools')); sys.path.insert(0, HERE)
from collision_probe_detail import path_ok

B = {'K': dict(ref='GameClient_DP.exe', vt=0xd739b8, check=0x5a11c6,
               sites=[0x64e101, 0x6f2b85, 0x6fde97, 0x6fe53f, 0x74a7a7, 0x7704fd, 0x8d1773, 0xac9ed4, 0xb3a7cd, 0xb3a80f, 0xb3a881, 0xb3b02b]),
     'T1': dict(ref='EverPlanet_Free_Server/GameClient.exe', vt=0xd8ef84, check=0x610386,
                sites=[0x4cacd3, 0x58063d, 0x5aab44, 0x5fc8a7, 0x6e799f, 0x79e4e1, 0x7a2327, 0x8b4ec5, 0xb34e8d, 0xb34ecf, 0xb34f41, 0xb356eb])}
SHOP = (122.4, 56.4)

AGENT = r"""
'use strict';
const cfg = %CFG%;
const main = Process.enumerateModules()[0];
const lo = main.base, hi = main.base.add(main.size);
const delta = main.base.sub(ptr(0x400000));
function sva(p) { p = ptr(p); return (p.compare(lo) >= 0 && p.compare(hi) < 0) ? '0x' + p.sub(delta).toString(16).replace('0x', '') : String(DebugSymbol.fromAddress(p)); }
function bt(ctx) { try { return Thread.backtrace(ctx, Backtracer.ACCURATE).slice(0, 12).map(sva); } catch (e) { return []; } }
function tr(p) { try { return [p.add(12).readFloat(), p.add(28).readFloat(), p.add(44).readFloat()].map(x => Math.round(x * 100) / 100); } catch (e) { return null; } }
send({ev: 'module', path: main.path});
const M = new Map();             // model ptr -> {site, bt}
const siteN = {};
const reported = {};
cfg.sites.forEach(function (a) {
  const at = ptr(a).add(delta);
  let ins = null;
  try { ins = Instruction.parse(at); } catch (e) {}
  // the site is the instruction holding the vtable imm32: 'mov dword ptr [reg], imm' (reg = model) or 'mov reg, imm'
  let reg = null;
  if (ins && ins.operands && ins.operands[0] && ins.operands[0].type === 'mem') reg = ins.operands[0].value.base;
  send({ev: 'site', va: '0x' + a.toString(16), ins: ins ? ins.toString() : null, reg: reg});
  if (!reg) return;
  Interceptor.attach(at, function () {
    const m = this.context[reg];
    const k = '0x' + a.toString(16);
    siteN[k] = (siteN[k] || 0) + 1;
    M.set(m.toString(), {site: k, bt: siteN[k] <= 3 ? bt(this.context) : null, n: siteN[k]});
  });
});
Interceptor.attach(ptr(cfg.check).add(delta), function () {
  const e = this.context.esi;
  let model, root, m48, m50, now, f34;
  try { f34 = e.add(0x34).readU8(); model = e.add(0x2c).readPointer(); root = model.add(8).readPointer();
        m48 = model.add(0x48).readU32(); m50 = model.add(0x50).readS32(); now = this.context.ebp.add(0xc).readS32(); } catch (err) { return; }
  const k = model.toString();
  if (reported[k]) return;
  const skip = (now - m50) < 0;
  const t = tr(root.add(0x94));
  const near = t && Math.abs(t[0] - cfg.shop[0]) < cfg.shopR && Math.abs(t[1] - cfg.shop[1]) < cfg.shopR;
  reported[k] = 1;
  const c = M.get(k) || null;
  send({ev: 'entry', model: k, skip: skip, near: !!near, pos: t, m48: m48, m50: m50, now: now, created: c ? c.site : null, created_n: c ? c.n : null, created_bt: c ? c.bt : null});
});
setInterval(function () { send({ev: 'sites', n: siteN, models: M.size}); }, cfg.interval * 1000);
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--attach', required=True)
    ap.add_argument('--build', choices=sorted(B), default='K')
    ap.add_argument('--force', action='store_true')
    ap.add_argument('--interval', type=float, default=10.0)
    ap.add_argument('--duration', type=float, default=90.0)
    ap.add_argument('--shop-r', type=float, default=10.0)
    ap.add_argument('--out')
    a = ap.parse_args()
    import frida
    b = B[a.build]
    cfg = dict(interval=a.interval, shop=SHOP, shopR=a.shop_r, check=b['check'], sites=b['sites'])
    out = a.out or os.path.join(ROOT, 'analysis', 'trace', '%s-collision-model-%s.jsonl' % (a.build.lower(), time.strftime('%Y%m%d-%H%M%S')))
    if os.path.exists(out):
        sys.exit('refusing to overwrite %s' % out)
    f = open(out, 'w', encoding='utf-8')
    f.write(json.dumps({'ev': 'probe', 'kind': 'model', 'build': a.build, 'attach': a.attach}) + '\n')
    ses = frida.attach(int(a.attach) if a.attach.isdigit() else a.attach)
    sc = ses.create_script(AGENT.replace('%CFG%', json.dumps(cfg)))
    st = {'ok': True, 'entries': 0}

    def on_msg(m, data):
        p = m.get('payload') if m.get('type') == 'send' else m
        if isinstance(p, dict):
            if p.get('ev') == 'module' and not path_ok(a.build, p.get('path')):
                st['ok'] = False
                print('!! attached exe %s does not belong to build %s' % (p.get('path'), a.build))
            p = dict(p, wall=round(time.time(), 3))
        f.write(json.dumps(p, ensure_ascii=False) + '\n'); f.flush()
        if isinstance(p, dict) and p.get('ev') == 'entry':
            st['entries'] += 1
            if p['near'] or st['entries'] <= 5:
                print('entry skip=%s near=%s pos=%s m48=%d now=%d created=%s' % (p['skip'], p['near'], p['pos'], p['m48'], p['now'], p['created']))
        else:
            print(json.dumps(p, ensure_ascii=False)[:300])
    sc.on('message', on_msg)
    sc.load()
    time.sleep(0.5)
    if not st['ok'] and not a.force:
        ses.detach(); f.close(); sys.exit(2)
    print('model probe %s attached for %.0f s -> %s' % (a.build, a.duration, out))
    try:
        time.sleep(a.duration)
    except KeyboardInterrupt:
        pass
    ses.detach(); f.close()


if __name__ == '__main__':
    main()
