"""Localhost test helper: (re)start the KShim client and walk it to the 2nd-password dialog.
Steps: kill a running client (optional), start EverPlanet_KShim\\GameClient.exe, fill the login dialog, pick the world,
press 'game start', then save a crop of the PIN keypad (its digit layout is random) to OUT for reading.
After that: python k_drive.py click X Y for one digit x4 and the OK button (see k_login.pin_click).

usage: python tools/local_server/k_login.py OUT_PIN.png [--restart]
       python tools/local_server/k_login.py --pin X Y      (click the digit at keypad-crop coords x4 + OK)
Client coordinates assume the window moved to the top of the screen (done here) and a 2021x1137 client area.
"""
import os, subprocess, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import k_drive as K

KSHIM = os.path.normpath(os.path.join(HERE, '..', '..', '..', 'EverPlanet_KShim'))
PY = sys.executable
WORLD, START = (795, 870), (741, 769)               # client coordinates (independent of the window position)
PIN_CROP = (880, 400, 270, 330)
PIN_OK = (130, 302)


def client_running():
    return b'GameClient.exe' in subprocess.run(['tasklist'], capture_output=True).stdout


def move_top():
    import ctypes, ctypes.wintypes as W
    h = K.hwnd(); r = W.RECT(); K.u32.GetWindowRect(h, ctypes.byref(r))
    K.u32.SetWindowPos(h, 0, r.left, 0, 0, 0, 0x0001 | 0x0004)
    time.sleep(0.5)


def login(out, restart=False):
    if restart and client_running():
        subprocess.run(['taskkill', '/F', '/IM', 'GameClient.exe'], capture_output=True); time.sleep(2)
    if not client_running():
        env = dict(os.environ, __COMPAT_LAYER='RunAsInvoker')
        subprocess.Popen([os.path.join(KSHIM, 'GameClient.exe'), '-login', '-loginserveraddr:127.0.0.1:3392'], cwd=KSHIM, env=env)
        time.sleep(12)
    subprocess.run([PY, os.path.join(HERE, 'login_dialog_driver.py'), '--exe', os.path.join(KSHIM, 'GameClient.exe'),
                    '--id', 'localtest', '--pw', 'localtest', '--ok', '--wait', '30'], capture_output=True)
    time.sleep(8)
    move_top()
    K.click(*WORLD); time.sleep(0.3); K.click(*WORLD); time.sleep(5)
    K.click(*START); time.sleep(3)
    K.shot(out, PIN_CROP, 1)
    print('PIN keypad saved to', out)


def pin(x, y):
    for _ in range(4):
        K.click(PIN_CROP[0] + x, PIN_CROP[1] + y); time.sleep(0.3)
    K.click(PIN_CROP[0] + PIN_OK[0], PIN_CROP[1] + PIN_OK[1])


if __name__ == '__main__':
    a = sys.argv[1:]
    if a and a[0] == '--pin':
        pin(int(a[1]), int(a[2]))
    else:
        login(a[0], '--restart' in a)
