"""Drive the Korean client's login dialog (dialog resource 105) from outside - UI input only, no process memory access.

Controls (GameClient.exe RT_DIALOG 105): 1002 ID edit, 1005 password edit, 1007 "Remeber Password", 1008 "Use Custom
Server" (auto checkbox), 1003 edit created DISABLED (0x58810080), 1 OK, 2 Cancel.
Steps: wait for the dialog of the client process, log the state of every control, optionally click 1008 and log the
state again (does 1003 become enabled / what text does it hold), optionally type ID / password (/ 1003 text) and press OK.

usage:  python tools/local_server/login_dialog_driver.py [--custom] [--id X --pw Y] [--server TEXT] [--ok] [--wait 60]
"""
import argparse, ctypes, ctypes.wintypes as W, os, subprocess, sys, time

user32 = ctypes.windll.user32
ENUMPROC = ctypes.WINFUNCTYPE(W.BOOL, W.HWND, W.LPARAM)
BM_CLICK, BM_GETCHECK, WM_SETTEXT, WM_GETTEXT, WM_GETTEXTLENGTH = 0x00F5, 0x00F0, 0x000C, 0x000D, 0x000E
IDS = {1002: 'ID', 1005: 'Password', 1007: 'Remember', 1008: 'UseCustomServer', 1003: 'edit1003', 1: 'OK', 2: 'Cancel'}


def client_pid(exe):
    ps = ("Get-CimInstance Win32_Process -Filter \"Name='GameClient.exe'\" | Where-Object { $_.ExecutablePath -eq '%s' } | "
          "Select-Object -First 1 -ExpandProperty ProcessId" % exe)
    s = subprocess.run(['powershell', '-NoProfile', '-Command', ps], capture_output=True, text=True).stdout.strip()
    return int(s) if s.isdigit() else None


def find_dialog(pid):
    found = []

    def cb(h, _):
        p = W.DWORD(); user32.GetWindowThreadProcessId(h, ctypes.byref(p))
        if p.value == pid and user32.IsWindowVisible(h) and user32.GetDlgItem(h, 1008):
            found.append(h)
        return True
    user32.EnumWindows(ENUMPROC(cb), 0)
    return found[0] if found else None


def text(h):
    n = user32.SendMessageW(h, WM_GETTEXTLENGTH, 0, 0)
    buf = ctypes.create_unicode_buffer(n + 1)
    user32.SendMessageW(h, WM_GETTEXT, n + 1, buf)
    return buf.value


def state(dlg, log):
    for cid, name in IDS.items():
        h = user32.GetDlgItem(dlg, cid)
        if not h:
            continue
        log('   %-16s id=%-5d enabled=%d visible=%d check=%d text=%r' % (
            name, cid, user32.IsWindowEnabled(h), user32.IsWindowVisible(h), user32.SendMessageW(h, BM_GETCHECK, 0, 0), text(h)))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--exe', default=r'F:\dev\EverPlanet\GameClient.exe')
    ap.add_argument('--custom', action='store_true')
    ap.add_argument('--id'); ap.add_argument('--pw'); ap.add_argument('--server')
    ap.add_argument('--ok', action='store_true')
    ap.add_argument('--wait', type=float, default=60)
    a = ap.parse_args()
    t0 = time.time()
    log = lambda *x: print('%7.2f  %s' % (time.time() - t0, ' '.join(str(v) for v in x)), flush=True)
    dlg = pid = None
    while time.time() - t0 < a.wait and not dlg:
        pid = pid or client_pid(a.exe)
        dlg = find_dialog(pid) if pid else None
        if not dlg:
            time.sleep(0.3)
    if not dlg:
        log('login dialog not found (pid %s)' % pid); return 1
    log('login dialog found, pid', pid)
    state(dlg, log)
    if a.custom:
        user32.SendMessageW(user32.GetDlgItem(dlg, 1008), BM_CLICK, 0, 0); time.sleep(0.5)
        log('after clicking "Use Custom Server":'); state(dlg, log)
    for cid, v in ((1002, a.id), (1005, a.pw), (1003, a.server)):
        if v is not None:
            user32.SendMessageW(user32.GetDlgItem(dlg, cid), WM_SETTEXT, 0, ctypes.c_wchar_p(v))
    if a.id or a.pw or a.server:
        time.sleep(0.2); log('after typing:'); state(dlg, log)
    if a.ok:
        user32.PostMessageW(user32.GetDlgItem(dlg, 1), BM_CLICK, 0, 0)
        log('OK pressed')
    return 0


if __name__ == '__main__':
    sys.exit(main())
