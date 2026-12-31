"""Drive the running Korean client window for localhost tests (UI input only: screenshots, chat lines, clicks, keys).
No process memory access. Needs the 'EverPlanet Client' window; input goes to the foreground window, so do not use it
while a person is playing.

usage:
  python tools/local_server/k_drive.py shot OUT.png [x y w h] [--scale N]   client-area screenshot (crop in client px)
  python tools/local_server/k_drive.py chat "!상태"                          Enter, text (unicode), Enter
  python tools/local_server/k_drive.py click X Y [right]                     click at client coordinates
  python tools/local_server/k_drive.py key VK [VK ...]                       press keys (hex or decimal virtual-key codes)
  python tools/local_server/k_drive.py info                                  window rect / foreground
"""
import ctypes, ctypes.wintypes as W, struct, sys, time, zlib

u32, g32 = ctypes.windll.user32, ctypes.windll.gdi32
u32.SetProcessDPIAware()
CLASS = 'EverPlanet Client'


def hwnd():
    h = u32.FindWindowW(CLASS, None)
    if not h:
        raise SystemExit('EverPlanet Client window not found')
    return h


def client_rect(h):
    r = W.RECT(); u32.GetClientRect(h, ctypes.byref(r))
    p = W.POINT(0, 0); u32.ClientToScreen(h, ctypes.byref(p))
    return p.x, p.y, r.right, r.bottom


def focus(h):
    if u32.GetForegroundWindow() == h:
        return
    fg = u32.GetForegroundWindow()
    t1 = u32.GetWindowThreadProcessId(fg, None); t2 = u32.GetWindowThreadProcessId(h, None)
    u32.AttachThreadInput(t1, t2, True)
    u32.ShowWindow(h, 9); u32.SetForegroundWindow(h); u32.BringWindowToTop(h)
    u32.AttachThreadInput(t1, t2, False)
    time.sleep(0.15)


# ---- SendInput --------------------------------------------------------------------------------------------------
class KI(ctypes.Structure):
    _fields_ = [('wVk', W.WORD), ('wScan', W.WORD), ('dwFlags', W.DWORD), ('time', W.DWORD), ('dwExtraInfo', ctypes.c_size_t)]

class MI(ctypes.Structure):
    _fields_ = [('dx', W.LONG), ('dy', W.LONG), ('mouseData', W.DWORD), ('dwFlags', W.DWORD), ('time', W.DWORD),
                ('dwExtraInfo', ctypes.c_size_t)]

class _U(ctypes.Union):
    _fields_ = [('ki', KI), ('mi', MI), ('pad', ctypes.c_byte * 32)]

class INPUT(ctypes.Structure):
    _fields_ = [('type', W.DWORD), ('u', _U)]

KEYUP, UNICODE, SCANCODE = 0x2, 0x4, 0x8


def _send(*inps):
    arr = (INPUT * len(inps))(*inps)
    u32.SendInput(len(inps), arr, ctypes.sizeof(INPUT))


EXTENDED = {0x21, 0x22, 0x23, 0x24, 0x25, 0x26, 0x27, 0x28, 0x2D, 0x2E}     # PgUp PgDn End Home arrows Ins Del


def _key(vk, up=False):
    sc = u32.MapVirtualKeyW(vk, 0)
    fl = (KEYUP if up else 0) | (0x1 if vk in EXTENDED else 0)
    i = INPUT(type=1); i.u.ki = KI(vk, sc, fl, 0, 0)
    return i


def press(vk, hold=0.05):
    _send(_key(vk)); time.sleep(hold); _send(_key(vk, True)); time.sleep(0.05)


def type_text(text):
    for ch in text:
        c = ord(ch)
        a = INPUT(type=1); a.u.ki = KI(0, c, UNICODE, 0, 0)
        b = INPUT(type=1); b.u.ki = KI(0, c, UNICODE | KEYUP, 0, 0)
        _send(a, b); time.sleep(0.03)


def chat(text):
    h = hwnd(); focus(h)
    press(0x0D); time.sleep(0.25)
    type_text(text); time.sleep(0.15)
    press(0x0D); time.sleep(0.2)


def click(x, y, right=False):
    h = hwnd(); focus(h)
    cx, cy, _, _ = client_rect(h)
    u32.SetCursorPos(cx + int(x), cy + int(y)); time.sleep(0.05)
    for dx in (2, -2):            # the game only updates its cursor on mouse-move input (SetCursorPos alone is ignored)
        i = INPUT(type=0); i.u.mi = MI(dx, 0, 0, 0x1, 0, 0); _send(i); time.sleep(0.05)
    time.sleep(0.15)
    down, up = (0x8, 0x10) if right else (0x2, 0x4)
    for f in (down, up):
        i = INPUT(type=0); i.u.mi = MI(0, 0, 0, f, 0, 0); _send(i); time.sleep(0.06)


# ---- screenshot (GDI BitBlt -> PNG, no PIL) ------------------------------------------------------------------------
class BIH(ctypes.Structure):
    _fields_ = [('biSize', W.DWORD), ('biWidth', W.LONG), ('biHeight', W.LONG), ('biPlanes', W.WORD), ('biBitCount', W.WORD),
                ('biCompression', W.DWORD), ('biSizeImage', W.DWORD), ('biXPelsPerMeter', W.LONG),
                ('biYPelsPerMeter', W.LONG), ('biClrUsed', W.DWORD), ('biClrImportant', W.DWORD)]


def grab(x, y, w, h):
    sdc = u32.GetDC(0); mdc = g32.CreateCompatibleDC(sdc); bmp = g32.CreateCompatibleBitmap(sdc, w, h)
    g32.SelectObject(mdc, bmp); g32.BitBlt(mdc, 0, 0, w, h, sdc, x, y, 0x00CC0020)
    bi = BIH(ctypes.sizeof(BIH), w, -h, 1, 32, 0, 0, 0, 0, 0, 0)
    buf = ctypes.create_string_buffer(w * h * 4)
    g32.GetDIBits(mdc, bmp, 0, h, buf, ctypes.byref(bi), 0)
    g32.DeleteObject(bmp); g32.DeleteDC(mdc); u32.ReleaseDC(0, sdc)
    return buf.raw


def png(path, raw, w, h, scale=1):
    rows = []
    for yy in range(0, h, scale):
        row = raw[yy * w * 4:(yy + 1) * w * 4]
        px = bytearray()
        for xx in range(0, w, scale):
            b, g, r = row[xx * 4], row[xx * 4 + 1], row[xx * 4 + 2]
            px += bytes((r, g, b))
        rows.append(b'\0' + bytes(px))
    ow, oh = (w + scale - 1) // scale, (h + scale - 1) // scale
    chunk = lambda t, d: struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
    data = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB', ow, oh, 8, 2, 0, 0, 0)) + \
        chunk(b'IDAT', zlib.compress(b''.join(rows), 6)) + chunk(b'IEND', b'')
    open(path, 'wb').write(data)


def shot(path, crop=None, scale=2):
    h = hwnd()
    cx, cy, cw, ch = client_rect(h)
    x, y, w, hh = crop if crop else (0, 0, cw, ch)
    png(path, grab(cx + x, cy + y, w, hh), w, hh, scale)
    return cx, cy, cw, ch


if __name__ == '__main__':
    a = sys.argv[1:]
    sc = 2
    if '--scale' in a:
        i = a.index('--scale'); sc = int(a[i + 1]); del a[i:i + 2]
    if a[0] == 'shot':
        print(shot(a[1], tuple(int(v) for v in a[2:6]) if len(a) >= 6 else None, sc))
    elif a[0] == 'chat':
        chat(a[1])
    elif a[0] == 'click':
        click(a[1], a[2], len(a) > 3 and a[3] == 'right')
    elif a[0] == 'key':
        h = hwnd(); focus(h)
        for k in a[1:]:
            press(int(k, 16) if k.lower().startswith('0x') else int(k))
    elif a[0] == 'info':
        h = hwnd(); print('client', client_rect(h), 'fg', u32.GetForegroundWindow() == h)
