"""Live protocol / game-state tracer for GameClient.exe (Frida).  Observation only:
no game file is modified, packets are never altered or injected.

What is captured (addresses = Thai T1 GameClient.exe, ImageBase 0x400000; static analysis
in WORK.md 39 / analysis/reports/net-protocol.md):
  pkt     plaintext game messages, both directions, with the message class name
          C2S: TcpCom send 0xbe7f90 serialises the queued message with
               writer.writeObject 0xae2ab0 (called from 0xbe8060) -> bytes = writer[+8 .. +0xc]
          S2C: TcpCom recv 0xbe7cb0 decrypts, then readObject wrapper 0xbe83b0 (esi=reader,
               edi=&out, called from 0xbe7dec) -> bytes = reader[+8 .. +0x10]
          payload = u32 class hash + fields (same serializer as the DTTB tables)
  sock    ws2_32 connect / closesocket / gethostbyname,  wininet InternetConnectA / HttpOpenRequestA
  file    kernel32 CreateFileW (path, access)
  chi     ChiFroup_FindFile 0xafe470 (resource name inside the .chi archives)
  lookup  hash_map<int,T>::find 0x667590 on the runtime id->record maps (table singletons),
          first use of each (map, id) per marked segment
  mark    action markers written by `nettrace.py mark "..."` from another terminal

GameClient.exe (and the T1/T2 launchers) require administrator rights, so the tracer must run
from an ELEVATED terminal.  Sessions are kept per client set (T1 / T2 never mixed):
    analysis/net/<SET>-<time>/events.jsonl   (+ decoded.jsonl after `decode`)

usage (elevated PowerShell, in F:\\dev\\EverPlanet):
  python tools/nettrace.py run --set T1 --launcher EverPlanet_Free_Server\\PlayEverPlanet.exe
  python tools/nettrace.py run --set T1 --wait GameClient.exe      # attach when it appears
  python tools/nettrace.py mark "NPC 대화 시작"                      # any terminal, any time
  python tools/nettrace.py decode analysis/net/T1-...               # offline, no game needed
"""
import argparse, json, os, re, struct, sys, threading, time
sys.path.insert(0, os.path.dirname(__file__))

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
NETDIR = os.path.join(ROOT, 'analysis', 'net')
CURRENT = os.path.join(NETDIR, 'CURRENT')

# T1 (unpacked Thai GameClient.exe) addresses.  T2's exe is packed: same build date,
# addresses UNVERIFIED -> run with --expect-check before trusting a T2 capture.
ADDR = dict(writeObject=0xae2ab0, sendRet=0xbe8066, readObjWrap=0xbe83b0, recvRet=0xbe7df1,
            chiFind=0xafe470, mapFind=0x667590)

AGENT = r"""
'use strict';
const cfg = %CFG%;
const main = Process.enumerateModules()[0];
const delta = main.base.sub(ptr(cfg.imageBase));
const A = {}; for (const k in cfg.addr) A[k] = ptr(cfg.addr[k]).add(delta);
const t0 = Date.now();
function now() { return Date.now() - t0; }
function va(p) { return p.sub(delta).toString(); }
function emit(o) { o.t = now(); send(o); }
function hexOf(p, n) {
  const b = new Uint8Array(p.readByteArray(n)); let s = '';
  for (let i = 0; i < b.length; i++) s += ('0' + b[i].toString(16)).slice(-2);
  return s;
}
function clsName(obj) {                     // MSVC RTTI: [vt-4] COL -> +0xc TypeDescriptor -> +8 name
  try {
    const vt = obj.readPointer(); const col = vt.sub(4).readPointer();
    const n = col.add(12).readPointer().add(8).readCString();
    return n.replace(/^\.\?A[UV]/, '').replace(/@@$/, '');
  } catch (e) { return null; }
}
function wstr(p, n) { try { if (p.isNull()) return null; return p.readUtf16String(n || 260); } catch (e) { return null; } }
function astr(p, n) { try { if (p.isNull()) return null; return p.readCString(n || 260); } catch (e) { return null; } }

try { emit({ev: 'cmdline', s: new NativeFunction(Process.getModuleByName('kernel32.dll').getExportByName('GetCommandLineW'), 'pointer', [])().readUtf16String()}); }
catch (e) { send({ev: 'err', where: 'GetCommandLineW', msg: e.message, t: 0}); }
emit({ev: 'ready', base: main.base.toString(), module: main.name, path: main.path});

// ---- game-module hooks: installed only once the code at every hook address equals the
// reference (T1) bytes.  T2's GameClient.exe is packed; hooking before it is unpacked would
// corrupt the unpacker, so we poll instead.  A mismatch that never resolves = no game hooks.
function curBytes(p, n) { try { return hexOf(p, n); } catch (e) { return null; } }
function waitUnpacked(done, t) {
  t = t || 0;
  const bad = Object.keys(cfg.expect).filter(k => curBytes(A[k], cfg.expect[k].length / 2) !== cfg.expect[k]);
  if (bad.length === 0) { emit({ev: 'code-match', waitedMs: t, keys: Object.keys(cfg.expect)}); done(); return; }
  if (t % 5000 === 0) emit({ev: 'code-wait', waitedMs: t, mismatch: bad.map(k => [k, curBytes(A[k], 8)])});
  if (t >= cfg.expectTimeoutMs) { emit({ev: 'code-mismatch', mismatch: bad.map(k => [k, curBytes(A[k], 16), cfg.expect[k]])}); return; }
  setTimeout(() => waitUnpacked(done, t + 100), 100);
}
function installGameHooks() {
// ---- plaintext messages ----
Interceptor.attach(A.writeObject, {
  onEnter(args) {
    if (!this.returnAddress.equals(A.sendRet)) return;
    this.w = this.context.ecx; this.obj = args[0];
  },
  onLeave() {
    if (!this.w) return;
    try {
      const s = this.w.add(8).readPointer(), c = this.w.add(12).readPointer();
      const n = c.sub(s).toInt32();
      emit({ev: 'pkt', dir: 'C2S', cls: clsName(this.obj), len: n, hex: hexOf(s, Math.min(n, cfg.maxPkt))});
    } catch (e) { emit({ev: 'err', where: 'send', msg: e.message}); }
  }
});
Interceptor.attach(A.readObjWrap, {
  onEnter() {
    if (!this.returnAddress.equals(A.recvRet)) return;
    const r = this.context.esi; this.out = this.context.edi;
    try {
      const s = r.add(8).readPointer(), e = r.add(16).readPointer();
      this.n = e.sub(s).toInt32(); this.hex = hexOf(s, Math.min(this.n, cfg.maxPkt));
    } catch (e) { this.err = e.message; }
  },
  onLeave() {
    if (!this.out) return;
    let cls = null; try { cls = clsName(this.out.readPointer()); } catch (e) {}
    emit({ev: 'pkt', dir: 'S2C', cls: cls, len: this.n, hex: this.hex, err: this.err});
  }
});
if (cfg.files)
  Interceptor.attach(A.chiFind, { onEnter(a) { emit({ev: 'chi', name: wstr(a[0], 200), type: a[1].toString()}); } });
if (cfg.lookups) {
  refreshMaps(); setInterval(refreshMaps, 2000);
  Interceptor.attach(A.mapFind, {
    onEnter(a) {
      const g = maps[this.context.eax.toString()]; if (!g) return;
      let key; try { key = a[1].readS32(); } catch (e) { return; }
      const k = seg + ':' + g + ':' + key; if (seen.has(k)) return; seen.add(k);
      emit({ev: 'lookup', map: g, id: key, from: va(this.returnAddress)});
    }
  });
}
emit({ev: 'game-hooks', ok: true});
}

// ---- sockets / http ----
function exportOf(mod, name) {        // Frida 17: exports via the Module object
  return Process.getModuleByName(mod).getExportByName(name);
}
function hookExp(mod, name, cb, tries) {
  let p;
  try { p = exportOf(mod, name); }
  catch (e) {                           // module not loaded yet -> retry for ~60 s
    tries = (tries || 0) + 1;
    if (tries < 600) setTimeout(() => hookExp(mod, name, cb, tries), 100);
    else emit({ev: 'err', where: mod + '!' + name, msg: e.message});
    return;
  }
  try { Interceptor.attach(p, cb); } catch (e) { emit({ev: 'err', where: mod + '!' + name, msg: e.message}); }
}
hookExp('ws2_32.dll', 'connect', {
  onEnter(a) {
    try {
      const sa = a[1]; const fam = sa.readU16();
      if (fam === 2) { const b = new Uint8Array(sa.add(2).readByteArray(6));
        this.dst = b[2] + '.' + b[3] + '.' + b[4] + '.' + b[5] + ':' + ((b[0] << 8) | b[1]); }
      this.s = a[0].toString();
    } catch (e) {}
  },
  onLeave(r) { emit({ev: 'sock', fn: 'connect', sock: this.s, dst: this.dst, rv: r.toInt32()}); }
});
hookExp('ws2_32.dll', 'closesocket', { onEnter(a) { emit({ev: 'sock', fn: 'closesocket', sock: a[0].toString()}); } });
hookExp('ws2_32.dll', 'gethostbyname', { onEnter(a) { emit({ev: 'sock', fn: 'gethostbyname', name: astr(a[0])}); } });
hookExp('wininet.dll', 'InternetConnectA', { onEnter(a) { emit({ev: 'http', fn: 'InternetConnectA', server: astr(a[1]), port: a[2].toInt32()}); } });
hookExp('wininet.dll', 'HttpOpenRequestA', { onEnter(a) { emit({ev: 'http', fn: 'HttpOpenRequestA', verb: astr(a[1]), path: astr(a[2], 1024)}); } });

// ---- files / chi resources ----
if (cfg.files) {
  hookExp('kernel32.dll', 'CreateFileW', {
    onEnter(a) { this.p = wstr(a[0]); this.acc = a[1].toUInt32(); },
    onLeave(r) { if (this.p) emit({ev: 'file', path: this.p, acc: '0x' + this.acc.toString(16), ok: r.toInt32() !== -1}); }
  });
}

// ---- runtime id lookups in table singletons ----
let seg = 0; const seen = new Set();
const maps = {};                                // map this-pointer -> global VA
function refreshMaps() {
  for (const g of cfg.tableGlobals) {
    try { const o = ptr(g).add(delta).readPointer(); if (!o.isNull()) maps[o.add(8).toString()] = '0x' + g.toString(16); } catch (e) {}
  }
}
waitUnpacked(installGameHooks);
recv('mark', function onMark(m) { seg++; emit({ev: 'mark', text: m.text}); recv('mark', onMark); });
"""


def table_globals(pe):
    """globals G used as `mov r, [G]` right before `call 0x667590` (hash_map::find)."""
    from disasm import Image
    from capstone import Cs, CS_ARCH_X86, CS_MODE_32
    im = Image(pe); md = Cs(CS_ARCH_X86, CS_MODE_32)
    img = bytes(im.img); base = im.base; out = set()
    i = img.find(b'\xe8')
    while i >= 0:
        if (base + i + 5 + struct.unpack_from('<i', img, i + 1)[0]) & 0xffffffff == ADDR['mapFind']:
            for back in range(48, 8, -1):
                ins = list(md.disasm(img[i - back:i + 5], base + i - back))
                if ins and ins[-1].address == base + i:
                    break
            for x in ins[-10:]:
                m = re.match(r'e[a-z]{2}, dword ptr \[(0x[0-9a-f]+)\]$', x.op_str)
                if x.mnemonic == 'mov' and m:
                    out.add(int(m.group(1), 16))
        i = img.find(b'\xe8', i + 1, len(img) - 5)
    return sorted(out)


def snapshot():
    """[(pid, ppid, exe name)] via kernel32 Toolhelp32 (read-only)."""
    import ctypes
    from ctypes import wintypes
    class PE32(ctypes.Structure):
        _fields_ = [('dwSize', wintypes.DWORD), ('cntUsage', wintypes.DWORD), ('th32ProcessID', wintypes.DWORD),
                    ('th32DefaultHeapID', ctypes.c_size_t), ('th32ModuleID', wintypes.DWORD),
                    ('cntThreads', wintypes.DWORD), ('th32ParentProcessID', wintypes.DWORD),
                    ('pcPriClassBase', ctypes.c_long), ('dwFlags', wintypes.DWORD), ('szExeFile', ctypes.c_wchar * 260)]
    k = ctypes.windll.kernel32
    k.CreateToolhelp32Snapshot.restype = wintypes.HANDLE
    h = k.CreateToolhelp32Snapshot(2, 0)
    e = PE32(); e.dwSize = ctypes.sizeof(PE32); out = []
    ok = k.Process32FirstW(h, ctypes.byref(e))
    while ok:
        out.append((e.th32ProcessID, e.th32ParentProcessID, e.szExeFile))
        ok = k.Process32NextW(h, ctypes.byref(e))
    k.CloseHandle(h)
    return out


def cmd_run(a):
    import frida
    sys.stdout.reconfigure(encoding='utf-8')
    sess_dir = os.path.join(NETDIR, '%s-%s' % (a.set, time.strftime('%Y%m%d-%H%M%S')))
    os.makedirs(sess_dir, exist_ok=True)
    open(CURRENT, 'w', encoding='utf-8').write(sess_dir)
    marks = os.path.join(sess_dir, 'marks.txt'); open(marks, 'a').close()
    log = open(os.path.join(sess_dir, 'events.jsonl'), 'w', encoding='utf-8')
    lock = threading.Lock()
    t_start = time.time()

    def write(rec):
        rec.setdefault('wall', round(time.time() - t_start, 3))
        with lock:
            log.write(json.dumps(rec, ensure_ascii=False) + '\n'); log.flush()

    from disasm import Image
    ref = Image(a.pe)
    expect = {k: ref.read(v, 16).hex() for k, v in ADDR.items()}
    meta = dict(ev='session', set=a.set, launcher=a.launcher, wait=a.wait, ref_pe=a.pe,
                note='hook addresses/bytes come from ref_pe (T1 unpacked exe); a T2 capture is only '
                     'valid if the agent reports code-match',
                started=time.strftime('%Y-%m-%d %H:%M:%S'))
    write(meta)
    cfg = dict(imageBase='0x400000', addr={k: hex(v) for k, v in ADDR.items()}, maxPkt=a.max_pkt,
               files=not a.no_files, lookups=not a.no_lookups, tableGlobals=table_globals(a.pe),
               expect=expect, expectTimeoutMs=int(a.expect_timeout * 1000))
    src = AGENT.replace('%CFG%', json.dumps(cfg))
    dev = frida.get_local_device()
    scripts, sessions = [], []
    done = threading.Event()
    stats = {'C2S': 0, 'S2C': 0}

    def on_msg(msg, data):
        if msg['type'] != 'send':
            write(dict(ev='agent-error', msg=msg.get('description') or str(msg))); return
        p = msg['payload']; write(p)
        if p['ev'] == 'pkt':
            stats[p['dir']] += 1
            if not a.quiet:
                print('%8d %s %-40s %5d' % (p['t'], p['dir'], p.get('cls'), p.get('len') or 0))
        elif p['ev'] in ('sock', 'http', 'mark', 'ready', 'cmdline', 'err', 'code-match',
                         'code-wait', 'code-mismatch', 'game-hooks'):
            print('[%s] %s' % (p['ev'], {k: v for k, v in p.items() if k not in ('ev', 'wall')}))

    def inject(pid, tag):
        ses = dev.attach(pid)
        sc = ses.create_script(src); sc.on('message', on_msg); sc.load()
        scripts.append(sc); sessions.append(ses)
        ses.on('detached', lambda *x: (write(dict(ev='detached', pid=pid, reason=str(x[0]) if x else '')), done.set()))
        write(dict(ev='attached', pid=pid, tag=tag)); print('[*] attached', tag, pid)

    child = a.child.lower()
    if a.launcher:
        import queue
        q = queue.Queue()

        def worker():
            while True:
                pid, path = q.get()
                try:
                    if child in os.path.basename(path).lower():
                        inject(pid, path)
                    else:
                        s = dev.attach(pid); s.enable_child_gating(); sessions.append(s)
                except Exception as ex:
                    write(dict(ev='host-error', msg='attach %d: %s' % (pid, ex)))
                try: dev.resume(pid)
                except Exception as ex: write(dict(ev='host-error', msg='resume %d: %s' % (pid, ex)))
        threading.Thread(target=worker, daemon=True).start()

        def on_child(c):
            write(dict(ev='child', pid=c.pid, ppid=c.parent_pid, path=c.path, argv=list(c.argv or [])))
            print('[child]', c.pid, c.path)
            q.put((c.pid, c.path or ''))
        dev.on('child-added', on_child)
        exe = os.path.abspath(a.launcher)
        pid = dev.spawn([exe], cwd=os.path.dirname(exe))
        s = dev.attach(pid); s.enable_child_gating(); sessions.append(s)
        write(dict(ev='spawned', pid=pid, path=exe))
        dev.resume(pid)
    # fallback / --wait: attach to the first matching process that is not yet instrumented
    def poller():
        known = set()
        while not done.is_set():
            try:
                for p in dev.enumerate_processes():
                    if p.name.lower() == child and p.pid not in known:
                        known.add(p.pid)
                        if not any(getattr(s, '_pid', None) == p.pid for s in sessions):
                            time.sleep(0.3)
                            if not scripts:
                                try: inject(p.pid, 'poll ' + p.name)
                                except Exception as ex: write(dict(ev='host-error', msg='poll attach: %s' % ex))
            except Exception:
                pass
            time.sleep(0.2)
    if a.wait or a.launcher:
        threading.Thread(target=poller, daemon=True).start()

    def proc_watch():
        # process tree without touching any process: Toolhelp32 snapshot every 0.5 s
        known = {p[0] for p in snapshot()}
        while not done.is_set():
            for pid, ppid, name in snapshot():
                if pid not in known:
                    known.add(pid)
                    write(dict(ev='proc', pid=pid, ppid=ppid, name=name))
            time.sleep(0.5)
    threading.Thread(target=proc_watch, daemon=True).start()

    def mark_watch():
        pos = 0
        while not done.is_set():
            with open(marks, encoding='utf-8') as f:
                f.seek(pos); lines = f.readlines(); pos = f.tell()
            for ln in lines:
                ln = ln.strip()
                if ln:
                    for sc in scripts:
                        try: sc.post({'type': 'mark', 'text': ln})
                        except Exception: pass
                    if not scripts:
                        write(dict(ev='mark', text=ln, note='before attach'))
            time.sleep(0.2)
    threading.Thread(target=mark_watch, daemon=True).start()

    print('[*] session', sess_dir, '(Ctrl+C to stop)')
    try:
        while not done.is_set():
            done.wait(0.5)
    except KeyboardInterrupt:
        pass
    for s in sessions:
        try: s.detach()
        except Exception: pass
    write(dict(ev='end', packets=stats))
    log.close()
    print('[*] done', stats, '->', sess_dir)


def cmd_mark(a):
    sess = open(CURRENT, encoding='utf-8').read().strip()
    with open(os.path.join(sess, 'marks.txt'), 'a', encoding='utf-8') as f:
        f.write(' '.join(a.text) + '\n')
    print('marked in', sess)


def cmd_decode(a):
    """offline: decode every captured payload with the ORIGINAL deserializers (dttb_emu)."""
    import dttb_emu as de
    emu = de.DeserEmu(a.pe)
    src = os.path.join(a.session, 'events.jsonl')
    out = open(os.path.join(a.session, 'decoded.jsonl'), 'w', encoding='utf-8')
    n = bad = 0
    for line in open(src, encoding='utf-8'):
        e = json.loads(line)
        if e.get('ev') == 'pkt' and e.get('hex'):
            n += 1
            data = bytes.fromhex(e['hex'])
            try:
                log, used = emu.run_object(data)
                e['fields'] = de._val([(k, c) for _, k, c in log])
                if used != len(data):
                    e['consumed'] = '%d/%d' % (used, len(data)); bad += 1
            except Exception as ex:
                e['decode_error'] = str(ex); bad += 1
            del e['hex']
            e['hash'] = '%08x' % struct.unpack_from('<I', data)[0] if len(data) >= 4 else None
        out.write(json.dumps(e, ensure_ascii=False) + '\n')
    out.close()
    print('%d packets, %d not cleanly decoded -> %s' % (n, bad, os.path.join(a.session, 'decoded.jsonl')))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sp = ap.add_subparsers(dest='cmd', required=True)
    r = sp.add_parser('run')
    r.add_argument('--set', required=True, choices=['T1', 'T2'])
    g = r.add_mutually_exclusive_group(required=True)
    g.add_argument('--launcher'); g.add_argument('--wait', metavar='EXE')
    r.add_argument('--child', default='GameClient.exe')
    r.add_argument('--pe', default=os.path.join(ROOT, 'EverPlanet_Free_Server', 'GameClient.exe'),
                   help='reference PE for hook addresses/expected bytes (default: T1 unpacked exe)')
    r.add_argument('--expect-timeout', type=float, default=300,
                   help='seconds to wait for the in-memory code to match the reference bytes')
    r.add_argument('--max-pkt', type=int, default=65536)
    r.add_argument('--no-files', action='store_true'); r.add_argument('--no-lookups', action='store_true')
    r.add_argument('--quiet', action='store_true')
    m = sp.add_parser('mark'); m.add_argument('text', nargs='+')
    d = sp.add_parser('decode'); d.add_argument('session')
    d.add_argument('--pe', default=os.path.join(ROOT, 'EverPlanet_Free_Server', 'GameClient.exe'))
    a = ap.parse_args()
    if a.cmd == 'run':
        if a.wait: a.child = a.wait
        cmd_run(a)
    elif a.cmd == 'mark':
        cmd_mark(a)
    else:
        cmd_decode(a)

if __name__ == '__main__':
    main()
