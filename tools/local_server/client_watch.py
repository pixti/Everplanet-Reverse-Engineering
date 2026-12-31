"""Watch an already started client process (e.g. the Korean client started by RunEverPlanet.bat) - observation only.

Finds the process whose executable is --exe (default F:\\dev\\EverPlanet\\GameClient.exe), then logs every --interval
seconds: new TCP sockets / states (netstat), new top-level windows (class, title, dialog texts), process exit, and
files in the client folder / HShield folder whose mtime changed. Nothing is started, injected or modified.

Log: tools/local_server/logs/watch-<time>.log
usage:  python tools/local_server/client_watch.py [--exe PATH] [--timeout 1800] [--wait 120]
"""
import argparse, os, subprocess, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from client_probe import windows_of, tcp_of, mtimes, LOGDIR


def find_pid(exe):
    ps = ("Get-CimInstance Win32_Process -Filter \"Name='%s'\" | Where-Object { $_.ExecutablePath -eq '%s' } | "
          "Select-Object -First 1 -ExpandProperty ProcessId" % (os.path.basename(exe), exe))
    r = subprocess.run(['powershell', '-NoProfile', '-Command', ps], capture_output=True, text=True)
    s = r.stdout.strip()
    return int(s) if s.isdigit() else None


def alive(pid):
    r = subprocess.run(['tasklist', '/FI', 'PID eq %d' % pid, '/NH'], capture_output=True, text=True)
    return str(pid) in r.stdout


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--exe', default=r'F:\dev\EverPlanet\GameClient.exe')
    ap.add_argument('--timeout', type=float, default=1800)
    ap.add_argument('--wait', type=float, default=120, help='seconds to wait for the process to appear')
    ap.add_argument('--interval', type=float, default=0.5)
    a = ap.parse_args()
    os.makedirs(LOGDIR, exist_ok=True)
    f = open(os.path.join(LOGDIR, time.strftime('watch-%Y%m%d-%H%M%S.log')), 'w', encoding='utf-8')
    t0 = time.time()

    def log(*x):
        line = '%8.3f  %s' % (time.time() - t0, ' '.join(str(v) for v in x))
        f.write(line + '\n'); f.flush(); print(line, flush=True)
    d = os.path.dirname(a.exe)
    dirs = [d, os.path.join(d, 'HShield')]
    before = {x: mtimes(x) for x in dirs if os.path.isdir(x)}
    pid = None
    while pid is None and time.time() - t0 < a.wait:
        pid = find_pid(a.exe)
        if pid is None:
            time.sleep(1)
    if pid is None:
        log('process not found:', a.exe); return
    log('watching pid', pid, a.exe)
    seen_tcp, seen_win = {}, set()
    while True:
        for loc, rem, st in tcp_of(pid):
            if seen_tcp.get((loc, rem)) != st:
                seen_tcp[(loc, rem)] = st
                log('  TCP', loc, '->', rem, st)
        for w in windows_of(pid):
            key = (w[0], w[1], tuple(w[2]))
            if key not in seen_win:
                seen_win.add(key)
                log('  WINDOW class=%r title=%r' % (w[0], w[1]), ('text=%r' % w[2]) if w[2] else '')
        if not alive(pid):
            log('process exited'); break
        if time.time() - t0 > a.timeout:
            log('timeout, still running'); break
        time.sleep(a.interval)
    for x, b in before.items():
        after = mtimes(x)
        for n in sorted(after):
            if b.get(n) != after[n]:
                log('  changed file:', os.path.join(x, n))


if __name__ == '__main__':
    main()
