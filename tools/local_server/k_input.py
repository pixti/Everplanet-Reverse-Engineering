"""K client input helpers for live tests (complements k_drive.py; client coordinates like k_drive).
usage: python tools/local_server/k_input.py key VK [SEC]      hold 0.25 s (or SEC) (e.g. 0xdb '[' 버디몬, 0xdc '\\', 0x42 B 도감, 0x49 I 가방)
       python tools/local_server/k_input.py dbl X Y           double click
       python tools/local_server/k_input.py drag X1 Y1 X2 Y2  drag with the left button (item onto a slot)
       python tools/local_server/k_input.py hover X Y         move the cursor only (tooltips)
       python tools/local_server/k_input.py type TEXT         type text into the focused box
       python tools/local_server/k_input.py admin OP [JSON]   server admin channel 127.0.0.1:3399
"""
import ctypes, json, os, socket, sys, time
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import k_drive as K

u = ctypes.windll.user32


def to_screen(x, y):
    cx, cy, _, _ = K.client_rect(K.hwnd())
    return cx + int(x), cy + int(y)


def main(a):
    if a[0] == 'key':
        K.focus(K.hwnd()); time.sleep(0.2)
        K.press(int(a[1], 16) if a[1].lower().startswith('0x') else int(a[1]), hold=float(a[2]) if len(a) > 2 else 0.25)
    elif a[0] == 'dbl':
        K.click(a[1], a[2]); time.sleep(0.08); K.click(a[1], a[2])
    elif a[0] == 'drag':
        x1, y1 = to_screen(a[1], a[2]); x2, y2 = to_screen(a[3], a[4])
        u.SetCursorPos(x1, y1); time.sleep(0.2)
        u.mouse_event(2, 0, 0, 0, 0); time.sleep(0.25)
        for i in range(1, 11):
            u.SetCursorPos(x1 + (x2 - x1) * i // 10, y1 + (y2 - y1) * i // 10); time.sleep(0.04)
        time.sleep(0.2); u.mouse_event(4, 0, 0, 0, 0)
    elif a[0] == 'hover':
        u.SetCursorPos(*to_screen(a[1], a[2]))
    elif a[0] == 'type':
        K.type_text(a[1])
    elif a[0] == 'admin':
        s = socket.create_connection(('127.0.0.1', 3399))
        s.sendall((json.dumps({'op': a[1], 'args': json.loads(a[2]) if len(a) > 2 else {}}) + '\n').encode())
        print(s.makefile(encoding='utf-8').readline().strip())
    else:
        print(__doc__)


if __name__ == '__main__':
    main(sys.argv[1:] or ['help'])
