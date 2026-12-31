"""Dynamic function tracer (Frida) for GameClient.exe.

Hooks functions of the running client and logs every call: this(ecx), args, return value,
the *calling function* (resolved with the static call graph), optional string decoding and
backtraces.  Observed caller->callee edges (including virtual / indirect calls that static
analysis cannot see) are merged into analysis/trace/edges.json.

Examples
  # attach to a running client, trace the chi decrypt + every named function matching Chi
  python tools/ftrace.py --attach GameClient.exe --func af38e0:4 --name "^Chi"
  # spawn (client dir is used as cwd) and trace file opens with string args
  python tools/ftrace.py --spawn EverPlanet_Free_Server/GameClient.exe --import "kernel32.dll!CreateFileW:1" --strings
  # everything reached from a function (static callees, depth 2)
  python tools/ftrace.py --attach GameClient.exe --tree 8c45f0:2

Targets
  --func VA[:nargs]            function inside the main module (VA from IDA/disasm, rebased automatically)
  --name REGEX                 all functions in tools/names.json whose name matches
  --import MOD!EXPORT[:nargs]  exported function of any module
  --tree VA:depth              VA plus its static callees up to depth
Options
  --strings        try to show pointer args as UTF-16 / ASCII strings
  --hexdump N      dump N bytes at each pointer arg
  --backtrace      log caller chain (return addresses resolved to functions)
  --max N          stop logging a target after N calls (default 200, 0 = unlimited)
  --out FILE       JSONL log (default analysis/trace/trace-<time>.jsonl)
  --duration S     detach after S seconds (default: until Ctrl+C / process exit)
  --as-invoker     spawn without UAC elevation (GameClient.exe manifest requires admin)
  --image-base     module base the VAs refer to (default 0x400000)
"""
import argparse, json, os, re, sys, time, threading
sys.path.insert(0, os.path.dirname(__file__))
import frida

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

AGENT = r"""
'use strict';
const cfg = %CFG%;
const main = Process.enumerateModules()[0];
const delta = main.base.sub(ptr(cfg.imageBase));
const counts = {};
function toVa(p) {           // runtime address -> static VA (main module only)
  if (p.compare(main.base) >= 0 && p.compare(main.base.add(main.size)) < 0) return p.sub(delta).toString();
  const m = Process.findModuleByAddress(p);
  return m ? (m.name + '+0x' + p.sub(m.base).toString(16)) : p.toString();
}
function readStr(p) {
  try { if (p.isNull() || p.compare(ptr(0x10000)) < 0) return null; } catch (e) { return null; }
  try { const w = p.readUtf16String(128); if (w && w.length >= 2 && /^[\x20-\x7eㄱ-ㆎ가-힣\n\r\t]+$/.test(w)) return 'L"' + w + '"'; } catch (e) {}
  try { const a = p.readCString(128); if (a && a.length >= 2 && /^[\x20-\x7e\n\r\t]+$/.test(a)) return '"' + a + '"'; } catch (e) {}
  return null;
}
function hex(p, n) { try { return hexdump(p, {length: n, header: false, ansi: false}); } catch (e) { return null; } }
function hookAll(t) {
  let addr;
  try {
    if (t.module) addr = Process.getModuleByName(t.module).getExportByName(t.export);
    else addr = ptr(t.va).add(delta);
  } catch (e) {                      // module not loaded yet -> retry later
    setTimeout(() => hookAll(t), 200); return;
  }
  if (t.expect) {                    // packed exe: wait until the code is unpacked
    let cur = null;
    try { cur = Array.from(new Uint8Array(addr.readByteArray(t.expect.length / 2))).map(b => ('0' + b.toString(16)).slice(-2)).join(''); } catch (e) {}
    if (cur !== t.expect) { t.waits = (t.waits || 0) + 1; if (t.waits % 100 === 1) send({ev: 'waiting', id: t.id, cur: cur}); setTimeout(() => hookAll(t), 50); return; }
    send({ev: 'unpacked', id: t.id, waits: t.waits || 0});
  }
  counts[t.id] = 0;
  try {
    Interceptor.attach(addr, {
      onEnter(args) {
        if (cfg.max && counts[t.id] >= cfg.max) { this.skip = true; return; }
        counts[t.id]++;
        const rec = {ev: 'call', id: t.id, name: t.name, tid: this.threadId, depth: this.depth,
                     ret: toVa(this.returnAddress), ecx: (this.context.ecx || this.context.rcx).toString(), args: []};
        for (let i = 0; i < t.nargs; i++) {
          const a = args[i]; const e = {v: a.toString()};
          if (cfg.strings) { const s = readStr(a); if (s) e.s = s; }
          if (cfg.hexdump) { const h = hex(a, cfg.hexdump); if (h) e.hex = h; }
          rec.args.push(e);
        }
        if (cfg.strings) { const s = readStr(this.context.ecx || this.context.rcx); if (s) rec.ecxs = s; }
        if (cfg.backtrace) rec.bt = Thread.backtrace(this.context, Backtracer.ACCURATE).slice(0, 12).map(toVa);
        this.rec = rec;
      },
      onLeave(retval) {
        if (this.skip || !this.rec) return;
        this.rec.rv = retval.toString();
        send(this.rec);
      }
    });
    send({ev: 'hooked', id: t.id, name: t.name, addr: addr.toString()});
  } catch (e) { send({ev: 'error', id: t.id, msg: e.message}); }
}
for (const t of cfg.targets) hookAll(t);
send({ev: 'ready', base: main.base.toString(), module: main.name});
"""

def build_targets(a):
    names = {}
    try:
        names = {int(k, 16): v for k, v in json.load(open(os.path.join(ROOT, 'tools', 'names.json'), encoding='utf-8')).items()}
    except FileNotFoundError:
        pass
    T = []
    def add_va(va, n=4):
        T.append(dict(id=f'{va:08x}', va=va, nargs=n, name=names.get(va, '')))
    for f in a.func or []:
        va, _, n = f.partition(':'); add_va(int(va, 16), int(n or 4))
    for pat in a.name or []:
        for va, nm in names.items():
            if re.search(pat, nm): add_va(va, 4)
    for spec in a.imp or []:
        s, _, n = spec.partition(':'); mod, _, exp = s.partition('!')
        T.append(dict(id=s, module=mod, export=exp, nargs=int(n or 4), name=s))
    if a.tree:
        from callgraph import Graph
        va, _, d = a.tree.partition(':')
        g = Graph(a.pe)
        seen, todo = set(), [(g.func_of(int(va, 16)), 0)]
        while todo:
            f, dep = todo.pop()
            if f in seen: continue
            seen.add(f); add_va(f, 4)
            if dep < int(d or 1): todo += [(c, dep + 1) for c in g.callees(f)]
    uniq = {}
    for t in T: uniq[t['id']] = t
    return list(uniq.values())

def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    g = ap.add_mutually_exclusive_group(required=True)
    g.add_argument('--attach', help='process name or pid')
    g.add_argument('--spawn', help='exe path to start suspended')
    g.add_argument('--launcher', help='spawn this launcher, log every child process it creates, and attach the agent to any child whose exe matches --child')
    ap.add_argument('--child', default='GameClient.exe', help='child exe basename to instrument in --launcher mode (default GameClient.exe)')
    ap.add_argument('--expect-from', help='PE whose 8 bytes at each VA target must be present before hooking; use for a packed exe so hooks wait until code is unpacked')
    ap.add_argument('--args', default='', help='command line args for --spawn/--launcher')
    ap.add_argument('--pe', default=os.path.join(ROOT, 'EverPlanet_Free_Server', 'GameClient.exe'), help='PE for static call graph')
    ap.add_argument('--func', action='append'); ap.add_argument('--name', action='append')
    ap.add_argument('--import', dest='imp', action='append'); ap.add_argument('--tree')
    ap.add_argument('--strings', action='store_true'); ap.add_argument('--hexdump', type=int, default=0)
    ap.add_argument('--backtrace', action='store_true'); ap.add_argument('--max', type=int, default=200)
    ap.add_argument('--out'); ap.add_argument('--duration', type=float)
    ap.add_argument('--as-invoker', action='store_true', help='spawn without elevation (__COMPAT_LAYER=RunAsInvoker)')
    ap.add_argument('--image-base', default='0x400000'); ap.add_argument('--quiet', action='store_true')
    a = ap.parse_args()
    sys.stdout.reconfigure(encoding='utf-8')

    targets = build_targets(a)
    if not targets: ap.error('no targets')
    if a.expect_from:
        from disasm import Image
        ref = Image(a.expect_from)
        for t in targets:
            if 'va' in t:
                t['expect'] = ref.read(t['va'], 8).hex()
    cfg = dict(targets=targets, imageBase=a.image_base, strings=a.strings, hexdump=a.hexdump,
               backtrace=a.backtrace, max=a.max)

    graph = None
    try:
        from callgraph import Graph
        graph = Graph(a.pe)
    except Exception as ex:
        print('[!] call graph unavailable:', ex, file=sys.stderr)
    def fn_of(v):
        if graph and isinstance(v, str) and v.startswith('0x'):
            f = graph.func_of(int(v, 16)); return graph.label(f) if f else v
        return v

    out = a.out or os.path.join(ROOT, 'analysis', 'trace', time.strftime('trace-%Y%m%d-%H%M%S.jsonl'))
    os.makedirs(os.path.dirname(out), exist_ok=True)
    log = open(out, 'w', encoding='utf-8')
    edges = {}
    done = threading.Event()

    def on_msg(msg, data):
        if msg['type'] != 'send':
            print('[agent]', msg.get('stack') or msg, file=sys.stderr); return
        p = msg['payload']
        if p['ev'] == 'call':
            p['caller'] = fn_of(p['ret'])
            if 'bt' in p: p['bt'] = [fn_of(x) for x in p['bt']]
            key = f"{p['caller'].split()[0]}->{p['id']}"
            edges[key] = edges.get(key, 0) + 1
            log.write(json.dumps(p, ensure_ascii=False) + '\n'); log.flush()
            if not a.quiet:
                args = ' '.join(x.get('s') or x['v'] for x in p['args'])
                print(f"[{p['tid']}] {p['id']} {p['name']}(ecx={p['ecx']} {args}) = {p['rv']}   <- {p['caller']}")
        else:
            print('[*]', p, file=sys.stderr)

    dev = frida.get_local_device()
    agent_src = AGENT.replace('%CFG%', json.dumps(cfg))
    sessions = []
    scripts = []

    def instrument(pid, tag, end_on_detach=False, gate=False, load_agent=True):
        ses = dev.attach(pid)
        if gate:
            ses.enable_child_gating()   # hold this process's children suspended for logging
        if load_agent:
            sc = ses.create_script(agent_src)
            sc.on('message', on_msg)
            sc.load()
            scripts.append(sc)
        sessions.append(ses)
        if end_on_detach:
            ses.on('detached', lambda *x: done.set())
        print(f'[*] instrumented {tag} pid={pid}'
              f'{" (gating, no agent)" if not load_agent else ""}', file=sys.stderr)
        return ses

    pid = None
    if a.launcher:
        # Observe only: each spawned child is held suspended by Frida's child-gating.
        # We log its identity, optionally attach the agent to a --child match, then resume
        # it unchanged. attach/create_script/load MUST NOT run inside the child-added signal
        # (that callback is on Frida's reactor thread and blocking it deadlocks) -> a worker
        # thread does the heavy work and the resume.
        import queue
        child_re = a.child.lower()
        cq = queue.Queue()

        def child_worker():
            while True:
                item = cq.get()
                if item is None: return
                cpid, path, argv = item
                name = os.path.basename(path).lower()
                match = child_re in name
                # gate every child so the whole process tree is observed; inject the agent
                # only into the --child match (e.g. GameClient.exe).
                try: instrument(cpid, f'child {name}', gate=True, load_agent=match)
                except Exception as ex: print('[!] child attach failed:', ex, file=sys.stderr)
                try: dev.resume(cpid)
                except Exception as ex: print('[!] child resume failed:', ex, file=sys.stderr)

        threading.Thread(target=child_worker, daemon=True).start()

        def on_child(child):
            path = child.path or ''
            rec = dict(ev='child', pid=child.pid, ppid=child.parent_pid,
                       path=path, argv=list(child.argv or []),
                       env=[e for e in (child.envp or []) if e[:3] == 'EP_' or e[:6] == 'NEXON_'])
            log.write(json.dumps(rec, ensure_ascii=False) + '\n'); log.flush()
            print(f"[child] pid={child.pid} ppid={child.parent_pid} {path}\n"
                  f"        argv={rec['argv']}", file=sys.stderr)
            cq.put((child.pid, path, rec['argv']))

        dev.on('child-added', on_child)
        exe = os.path.abspath(a.launcher)
        env = dict(os.environ)
        if a.as_invoker: env['__COMPAT_LAYER'] = 'RunAsInvoker'
        pid = dev.spawn([exe] + (a.args.split() if a.args else []), cwd=os.path.dirname(exe), env=env)
        # the launcher itself may be x64 and is not our x86 GameClient; only gate its
        # children and log them -- do not inject the x86 chi hooks into it.
        instrument(pid, f'launcher {os.path.basename(exe)}', gate=True, load_agent=False)
        dev.resume(pid)
    elif a.spawn:
        exe = os.path.abspath(a.spawn)
        env = dict(os.environ)
        if a.as_invoker: env['__COMPAT_LAYER'] = 'RunAsInvoker'   # skip requireAdministrator manifest
        pid = dev.spawn([exe] + (a.args.split() if a.args else []), cwd=os.path.dirname(exe), env=env)
        instrument(pid, os.path.basename(exe), end_on_detach=True)
        dev.resume(pid)
    else:
        instrument(int(a.attach) if a.attach.isdigit() else a.attach, str(a.attach), end_on_detach=True)
    print(f'[*] logging to {out}  (Ctrl+C to stop)', file=sys.stderr)
    try:
        done.wait(a.duration) if a.duration else done.wait()
    except KeyboardInterrupt:
        pass
    for ses in sessions:
        try: ses.detach()
        except Exception: pass
    log.close()
    ef = os.path.join(ROOT, 'analysis', 'trace', 'edges.json')
    os.makedirs(os.path.dirname(ef), exist_ok=True)
    allv = json.load(open(ef, encoding='utf-8')) if os.path.exists(ef) else {}
    for k, v in edges.items(): allv[k] = allv.get(k, 0) + v
    json.dump(allv, open(ef, 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    print(f'[*] {sum(edges.values())} calls, {len(edges)} distinct edges (merged into {ef})', file=sys.stderr)

if __name__ == '__main__':
    main()
