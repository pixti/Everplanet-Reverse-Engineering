"""Monster 'teleport' probe for the K client (Frida, read only) - analysis/world/features/monster-teleport.md.

K CzIntel::setMoveTo 0x6ffb90 (= T1 0x5172a0): every new monster move (PdIntelIdlePathMove / PcIntelMoveTo /
PcIntelMoveApproach) computes dist^2 between the monster as the client draws it and the new path; at 0x6ffeb7
`comiss xmm0, [64.0]`: dist^2 > 64 (8 packet units = 2 world) -> the path restarts at its start = the visible TELEPORT.
This probe logs every check: wall time (ms), CzIntel pointer, dist (packet units), TELEPORT yes/no, and the monster
instance id found near the CzIntel object (first dword 0x40xxxxxx / 0x50xxxxxx / 0x70xxxxxx within +-0x400, cached).
Compare the times with the server log (ep-*.log, --ai-log) to see which server move caused each teleport.

usage: python tools/k_teleport_probe.py --attach <PID|GameClient.exe> [--duration 300]
       -> analysis/world/teleport-probe-*.jsonl + a summary per monster
"""
import argparse, collections, json, os, time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
AGENT = r"""
'use strict';
const main = Process.enumerateModules()[0];
const delta = main.base.sub(ptr(0x400000));
const A = (x) => ptr(x).add(delta);
const ids = {};
function instOf(p) {
  const k = p.toString();
  if (k in ids) return ids[k];
  let found = null;
  for (let o = -0x400; o <= 0x400 && found === null; o += 4) {
    try { const v = p.add(o).readU32(); const hi = v >>> 24; if ((hi === 0x70 || hi === 0x50 || hi === 0x40) && (v & 0xffffff) !== 0) found = [o, v]; } catch (e) {}
  }
  ids[k] = found; return found;
}
function hook(a, expect, cb) {
  const addr = A(a);
  let cur = '';
  try { cur = Array.from(new Uint8Array(addr.readByteArray(expect.length / 2))).map(b => ('0' + b.toString(16)).slice(-2)).join(''); } catch (e) {}
  if (cur !== expect) { setTimeout(() => hook(a, expect, cb), 300); return; }
  Interceptor.attach(addr, cb); send({ev: 'hooked', va: a});
}
hook(0x6ffeb7, '0f2f05', {
  onEnter(args) {
    const c = this.context;
    let d2 = null; try { d2 = c.esp.add(0x10).readFloat(); } catch (e) {}
    const io = instOf(c.ebx);
    send({ev: 'move', t: Date.now(), intel: c.ebx.toString(), d: d2 === null ? null : Math.sqrt(Math.max(0, d2)),
          teleport: d2 !== null && d2 > 64, inst: io ? ('0x' + (io[1] >>> 0).toString(16).toUpperCase()) : null});
  }
});
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--attach', required=True)
    ap.add_argument('--duration', type=float, default=300)
    a = ap.parse_args()
    import frida
    out = os.path.join(ROOT, 'analysis', 'world', 'teleport-probe-%s.jsonl' % time.strftime('%Y%m%d-%H%M%S'))
    f = open(out, 'w', encoding='utf-8')
    stat = collections.defaultdict(lambda: [0, 0])

    def on(msg, data):
        p = msg.get('payload') if msg.get('type') == 'send' else {'ev': 'error', 'msg': msg}
        f.write(json.dumps(p) + '\n'); f.flush()
        if p.get('ev') == 'move':
            s = stat[p.get('inst')]; s[0] += 1; s[1] += 1 if p['teleport'] else 0
            if p['teleport']:
                print('%s TELEPORT %s dist %.1f packet (%.2f world)' % (time.strftime('%H:%M:%S'), p.get('inst'), p['d'], p['d'] / 4))
        else:
            print(p)
    ses = frida.attach(int(a.attach) if a.attach.isdigit() else a.attach)
    sc = ses.create_script(AGENT); sc.on('message', on); sc.load()
    print('teleport probe attached for %.0f s -> %s' % (a.duration, out))
    try:
        time.sleep(a.duration)
    finally:
        print('per monster: moves / teleports')
        for k, (n, tp) in sorted(stat.items(), key=lambda kv: -kv[1][1]):
            print('  %s %d / %d' % (k, n, tp))
        ses.detach()


if __name__ == '__main__':
    main()
