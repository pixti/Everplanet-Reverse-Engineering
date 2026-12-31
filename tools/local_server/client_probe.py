"""Launch T1 GameClient.exe directly (no launcher) against the local login server and log
what happens on the CLIENT side, so a failed run can be classified.  Observation only: no
game file is modified; the client is started with an environment variable and arguments.

Logged every --interval seconds (tools/local_server/logs/client-<time>.log):
  - process alive / exit code
  - TCP sockets owned by the client PID (netstat -ano), e.g. SYN_SENT / ESTABLISHED to :3392
  - top-level windows of the PID (class, title) + text of dialog (#32770) children
    -> the nmcogame.dll EP_LAUNCH check shows a MessageBox mentioning PlayEverPlanet.exe
  - files in the client folder whose mtime changed during the run (e.g. GameClient.dmp)

Verdict at the end (compare with the login_server.py log for the handshake stage):
  EP_LAUNCH_FAIL   dialog mentioning PlayEverPlanet.exe, no TCP to the login port
  EARLY_EXIT       process ended without any TCP to the login port (no such dialog seen)
  TCP_FAIL         only SYN_SENT seen / never ESTABLISHED to the login port
  TCP_OK           ESTABLISHED to the login port -> handshake result is in the server log
  NO_CONNECT_YET   still running, no TCP to the login port within --timeout

GameClient.exe requires administrator rights -> run from an ELEVATED terminal.
usage:
  python tools/local_server/client_probe.py [--port 3392] [--timeout 120] [--no-env]
    --no-env   do NOT set EP_LAUNCH (control run: expect EP_LAUNCH_FAIL)
"""
import argparse, ctypes, ctypes.wintypes as W, os, subprocess, sys, time

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
T1DIR = os.path.join(ROOT, 'EverPlanet_Free_Server')
LOGDIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'logs')
EP_LAUNCH = 'EPX1-9f3a7c21-7b4e-launch-ok'

user32 = ctypes.windll.user32
ENUMPROC = ctypes.WINFUNCTYPE(W.BOOL, W.HWND, W.LPARAM)

def _text(h):
    b = ctypes.create_unicode_buffer(512); user32.GetWindowTextW(h, b, 512); return b.value

def _cls(h):
    b = ctypes.create_unicode_buffer(256); user32.GetClassNameW(h, b, 256); return b.value

def windows_of(pid):
    out = []
    def cb(h, _):
        p = W.DWORD(); user32.GetWindowThreadProcessId(h, ctypes.byref(p))
        if p.value == pid and user32.IsWindowVisible(h):
            kids = []
            if _cls(h) == '#32770':                        # dialog / MessageBox
                def kcb(k, _):
                    t = _text(k)
                    if t: kids.append(t)
                    return True
                user32.EnumChildWindows(h, ENUMPROC(kcb), 0)
            out.append((_cls(h), _text(h), kids))
        return True
    user32.EnumWindows(ENUMPROC(cb), 0)
    return out

def tcp_of(pid):
    r = subprocess.run(['netstat', '-ano', '-p', 'TCP'], capture_output=True, text=True)
    rows = []
    for line in r.stdout.splitlines():
        f = line.split()
        if len(f) == 5 and f[0] == 'TCP' and f[4] == str(pid):
            rows.append((f[1], f[2], f[3]))
    return rows

def mtimes(d):
    return {n: os.path.getmtime(os.path.join(d, n)) for n in os.listdir(d)
            if os.path.isfile(os.path.join(d, n))}

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--host', default='127.0.0.1')
    ap.add_argument('--port', type=int, default=3392)
    ap.add_argument('--timeout', type=float, default=120)
    ap.add_argument('--interval', type=float, default=0.25)
    ap.add_argument('--no-env', action='store_true')
    ap.add_argument('--kill', action='store_true', help='terminate the client at --timeout')
    ap.add_argument('--dir', default=T1DIR, help='client folder (default: T1)')
    ap.add_argument('--argline', help='client arguments replacing the T1 default '
                    '("-noshield 1 -login -profile:ep -loginserveraddr:HOST:PORT")')
    a = ap.parse_args()

    os.makedirs(LOGDIR, exist_ok=True)
    f = open(os.path.join(LOGDIR, time.strftime('client-%Y%m%d-%H%M%S.log')), 'w', encoding='utf-8')
    t0 = time.time()
    def log(*x):
        line = '%8.3f  %s' % (time.time() - t0, ' '.join(str(v) for v in x))
        f.write(line + '\n'); f.flush(); print(line, flush=True)

    exe = os.path.join(a.dir, 'GameClient.exe')
    if a.argline: args = [exe] + a.argline.split()
    else: args = [exe, '-noshield', '1', '-login', '-profile:ep',
                  '-loginserveraddr:%s:%d' % (a.host, a.port)]
    env = dict(os.environ)
    if a.no_env: env.pop('EP_LAUNCH', None)
    else: env['EP_LAUNCH'] = EP_LAUNCH
    log('cmd :', ' '.join(args[1:]))
    log('cwd :', a.dir)
    log('EP_LAUNCH :', env.get('EP_LAUNCH', '<unset>'))

    before = mtimes(a.dir)
    try:
        p = subprocess.Popen(args, cwd=a.dir, env=env)
    except OSError as e:
        log('SPAWN FAILED', e, '(winerror 740 = not elevated: use an administrator terminal)')
        return
    log('spawned pid', p.pid)

    target = '%s:%d' % (a.host, a.port)
    seen_tcp, seen_win, ep_dialog = {}, set(), False
    established = syn_only = False
    while True:
        rc = p.poll()
        for loc, rem, st in tcp_of(p.pid):
            if seen_tcp.get((loc, rem)) != st:
                seen_tcp[(loc, rem)] = st
                log('  TCP', loc, '->', rem, st)
            if rem == target:
                if st == 'ESTABLISHED': established = True
                elif st == 'SYN_SENT': syn_only = True
        for w in windows_of(p.pid):
            key = (w[0], w[1], tuple(w[2]))
            if key not in seen_win:
                seen_win.add(key)
                log('  WINDOW class=%r title=%r' % (w[0], w[1]), ('text=%r' % w[2]) if w[2] else '')
                if any('PlayEverPlanet' in t for t in w[2]): ep_dialog = True
        if rc is not None:
            log('process exited, code %d (0x%08x)' % (rc, rc & 0xffffffff)); break
        if time.time() - t0 > a.timeout:
            if a.kill:
                p.terminate(); p.wait(10)
                log('timeout %.0fs reached, client terminated (--kill)' % a.timeout)
            else:
                log('timeout %.0fs reached, client still running (left running)' % a.timeout)
            break
        time.sleep(a.interval)

    after = mtimes(a.dir)
    for n in sorted(after):
        if before.get(n) != after[n]:
            log('  FILE %s in client folder:' % ('new' if n not in before else 'changed'), n)

    if established: v = 'TCP_OK (handshake stage -> see login_server log)'
    elif ep_dialog: v = 'EP_LAUNCH_FAIL'
    elif syn_only: v = 'TCP_FAIL (SYN_SENT only — is login_server.py listening on %s?)' % target
    elif p.poll() is not None: v = 'EARLY_EXIT (no TCP to %s)' % target
    else: v = 'NO_CONNECT_YET'
    log('VERDICT:', v)

if __name__ == '__main__':
    main()
