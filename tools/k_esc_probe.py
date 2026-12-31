"""ESC (keyActionMap 'cancel', action 50) probe for the K client (Frida, read only) - analysis/world/features/esc-system-menu.md.

K static (GameClient_DP.exe): the game stage's cancel handler 0x798227 runs, in order, and stops at the first 'true':
  1. 0x74b350([0xe89a20])          global check (state +0xcc 1 / 3)                         -> consumed
  2. 0x7c5bf0(stage+0x4b0)         interface manager: close the top window of its list       -> consumed
  3. 0x6dd4b0(player, 1)           player-side cancel (cast / move state)                    -> consumed
  4. player+0x2fc target set       target cleared (0x6d96d0)                                 -> consumed
  5. 0x79d010(stage)               toggle the 'system' interface (IfSystem: 접속 종료 / 게임 종료)
K report 2026-10-07: ESC never opens the system window -> one of 1..4 always answers 'true'. This probe logs, for every
ESC, which step consumed it, and for step 2 the window list of the interface manager (RTTI class, state +0xc).

usage: python tools/k_esc_probe.py --attach <PID|GameClient.exe> [--duration 120]
       then press ESC a few times in the game (with and without a window open). Output: analysis/world/esc-probe-*.jsonl
"""
import argparse, json, os, sys, time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

AGENT = r"""
'use strict';
const main = Process.enumerateModules()[0];
const delta = main.base.sub(ptr(0x400000));
const A = (x) => ptr(x).add(delta);
function hook(name, a, expect, cb) {
  const addr = A(a);
  let cur = '';
  try { cur = Array.from(new Uint8Array(addr.readByteArray(expect.length / 2))).map(b => ('0' + b.toString(16)).slice(-2)).join(''); } catch (e) {}
  if (cur !== expect) { setTimeout(() => hook(name, a, expect, cb), 300); return; }
  Interceptor.attach(addr, cb); send({ev: 'hooked', name: name, va: a});
}
function rtti(obj) {
  try {
    const vt = obj.readPointer();
    const col = vt.sub(4).readPointer();
    const td = col.add(12).readPointer();
    return td.add(8).readCString();
  } catch (e) { return null; }
}
function windows(mgr) {
  const out = [];
  try {
    const head = mgr.add(0x28).readPointer();
    let n = head.readPointer(), k = 0;
    while (!n.equals(head) && k < 40) {
      const w = n.add(8).readPointer();
      let st = null; try { st = w.add(0xc).readU32(); } catch (e) {}
      out.push({cls: rtti(w), state: st, ptr: w.toString()});
      n = n.readPointer(); k++;
    }
  } catch (e) { out.push({err: '' + e}); }
  return out;
}
const RET = {glob: 0x798232, close: 0x798246, player: 0x79826e};
hook('global', 0x74b350, '558bec6aff68883f', {
  onEnter(a) { this.mine = this.returnAddress.equals(A(RET.glob)); },
  onLeave(r) { if (this.mine) send({ev: 'esc', step: 1, what: 'global check 0x74b350', consumed: (r.toInt32() & 0xff) !== 0}); }
});
hook('close', 0x7c5bf0, '558bec6aff68385c', {
  onEnter(a) { this.mine = this.returnAddress.equals(A(RET.close)); if (this.mine) this.list = windows(a[0]); },
  onLeave(r) { if (this.mine) send({ev: 'esc', step: 2, what: 'close top window 0x7c5bf0', consumed: (r.toInt32() & 0xff) !== 0, windows: this.list}); }
});
hook('player', 0x6dd4b0, '558bec83e4f86aff', {
  onEnter(a) { this.mine = this.returnAddress.equals(A(RET.player)); if (this.mine) { this.p = this.context.ecx; } },
  onLeave(r) {
    if (!this.mine) return;
    let tgt = null; try { tgt = this.p.add(0x2fc).readU32(); } catch (e) {}
    send({ev: 'esc', step: 3, what: 'player cancel 0x6dd4b0', consumed: (r.toInt32() & 0xff) !== 0, target_after: tgt});
  }
});
hook('system', 0x79d010, '558bec6aff68c86a', {
  onEnter(a) { send({ev: 'esc', step: 5, what: 'toggle system window 0x79d010', caller: this.returnAddress.sub(delta).toString()}); }
});
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--attach', required=True)
    ap.add_argument('--duration', type=float, default=120)
    a = ap.parse_args()
    import frida
    out = os.path.join(ROOT, 'analysis', 'world', 'esc-probe-%s.jsonl' % time.strftime('%Y%m%d-%H%M%S'))
    f = open(out, 'w', encoding='utf-8')

    def on(msg, data):
        p = msg.get('payload') if msg.get('type') == 'send' else {'ev': 'error', 'msg': msg}
        f.write(json.dumps(p, ensure_ascii=False) + '\n'); f.flush()
        if p.get('ev') == 'esc':
            print('ESC step %s %-32s consumed=%s %s' % (p['step'], p['what'], p.get('consumed'),
                                                      ['%s:%s' % (w.get('cls'), w.get('state')) for w in p.get('windows', [])][:12]))
        else:
            print(p)
    ses = frida.attach(int(a.attach) if a.attach.isdigit() else a.attach)
    sc = ses.create_script(AGENT)
    sc.on('message', on)
    sc.load()
    print('ESC probe attached for %.0f s -> %s (press ESC in the game)' % (a.duration, out))
    time.sleep(a.duration)
    ses.detach()


if __name__ == '__main__':
    main()
