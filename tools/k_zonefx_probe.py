"""PdZoneEffect probe for the K client (Frida, read only) - analysis/world/features/myplanet.md 'spring effect'.

K PdZoneEffect handler 0x7ad4b0 (= T1 0xab3dd0, same code path):
  0x7ad4f9 call 0x7155f0 = zone entity lookup by the packet's entity id -> [ebp-0x10] (0 = not found)
  0x7ad572 effect string starts with '@' ; '@effect:' branch / preset branch 0x7ad841
  0x7ad8da call 0x45a930 = ZoneFxPresetDb lookup -> eax (0 = unknown preset name)
  0x7ad9cc call 0x67e600 = play the preset sound (volume by distance to the local player)
  0x7ad9e0 test al (0x45a590: preset has no visual) -> skip
  0x7ada34 call 0x710f90 = attach the visual (Fx) to the entity
Every PdZoneEffect logs: entity id, text / effect strings, entity found?, preset found?, sound played?, visual attached?

usage: python tools/k_zonefx_probe.py --attach <PID|GameClient.exe> [--duration 600]
       -> analysis/world/zonefx-probe-*.jsonl
Test: GameConsole > 마이 플래닛 > '내 캐릭터에 보내기' (any time) or '샘물 오늘 기록 초기화' then fill the spring.
"""
import argparse, json, os, time

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
AGENT = r"""
'use strict';
const main = Process.enumerateModules()[0];
const delta = main.base.sub(ptr(0x400000));
const A = (x) => ptr(x).add(delta);
let cur = null;
function wstr(p) { try { return p.isNull() ? '' : p.readUtf16String(200); } catch (e) { return '?'; } }
function hook(a, expect, cb) {
  const addr = A(a);
  let b = '';
  try { b = Array.from(new Uint8Array(addr.readByteArray(expect.length / 2))).map(x => ('0' + x.toString(16)).slice(-2)).join(''); } catch (e) {}
  if (b !== expect) { setTimeout(() => hook(a, expect, cb), 300); return; }
  Interceptor.attach(addr, cb); send({ev: 'hooked', va: '0x' + a.toString(16)});
}
function flush() { if (cur) { send(cur); cur = null; } }
hook(0x7ad4b0, '558bec', {             // handler entry: [esp+4] = message
  onEnter(args) {
    flush();
    const m = this.context.esp.add(4).readPointer();
    cur = {ev: 'fx', t: Date.now(), entity: m.add(0xc).readU32(), text: wstr(m.add(0x10).readPointer()),
           effect: wstr(m.add(0x14).readPointer()), found: null, preset: null, sound: false, visual: false, novisual: null};
  },
  onLeave() { flush(); }
});
hook(0x7ad4fe, 'c645fc03', { onEnter() { if (cur) cur.found = !this.context.ebp.sub(0x10).readPointer().isNull(); } });
hook(0x7ad8df, '8bf085f6', { onEnter() { if (cur) cur.preset = !this.context.eax.isNull(); } });
hook(0x7ad9cc, 'e82f0cedff', { onEnter() { if (cur) cur.sound = true; } });
hook(0x7ad9e0, '84c0755f', { onEnter() { if (cur) cur.novisual = (this.context.eax.toUInt32() & 0xff) !== 0; } });
hook(0x7ada34, 'e85735f6ff', { onEnter() { if (cur) cur.visual = true; } });
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--attach', required=True)
    ap.add_argument('--duration', type=float, default=600)
    a = ap.parse_args()
    import frida
    out = os.path.join(ROOT, 'analysis', 'world', 'zonefx-probe-%s.jsonl' % time.strftime('%Y%m%d-%H%M%S'))
    f = open(out, 'w', encoding='utf-8')

    def on(msg, data):
        p = msg.get('payload') if msg.get('type') == 'send' else {'ev': 'error', 'msg': msg}
        f.write(json.dumps(p, ensure_ascii=False) + '\n'); f.flush()
        if p.get('ev') == 'fx':
            print('%s entity %d text %r effect %r -> entity found %s, preset %s, sound %s, visual %s%s' % (
                time.strftime('%H:%M:%S'), p['entity'], p['text'][:30], p['effect'], p['found'], p['preset'],
                p['sound'], p['visual'], ' (preset has no visual)' if p.get('novisual') else ''))
        else:
            print(p)
    ses = frida.attach(int(a.attach) if a.attach.isdigit() else a.attach)
    sc = ses.create_script(AGENT); sc.on('message', on); sc.load()
    print('zone effect probe attached for %.0f s -> %s' % (a.duration, out))
    try:
        time.sleep(a.duration)
    finally:
        ses.detach()


if __name__ == '__main__':
    main()
