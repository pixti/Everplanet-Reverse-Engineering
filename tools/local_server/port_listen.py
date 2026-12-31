"""Log-only TCP listener (e.g. on the not-yet-implemented world port 13393): records every
connection attempt and the first bytes the client sends.  Sends nothing back.
usage:  python tools/local_server/port_listen.py [--host 127.0.0.1] [--port 13393]
"""
import argparse, os, socket, threading, time

LOGDIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'logs')

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--host', default='127.0.0.1'); ap.add_argument('--port', type=int, default=13393)
    a = ap.parse_args()
    os.makedirs(LOGDIR, exist_ok=True)
    f = open(os.path.join(LOGDIR, time.strftime('listen%d-%%Y%%m%%d-%%H%%M%%S.log' % a.port)), 'w', encoding='utf-8')
    t0 = time.time(); lock = threading.Lock()
    def log(*x):
        line = '%8.3f  %s' % (time.time() - t0, ' '.join(str(v) for v in x))
        with lock:
            f.write(line + '\n'); f.flush(); print(line, flush=True)
    def handle(c, addr):
        log('CONNECT from', addr); c.settimeout(30)
        try:
            while True:
                d = c.recv(4096)
                if not d: log('closed by client', addr); break
                log('  C->S %d B' % len(d), d[:64].hex(' '))
        except socket.timeout:
            log('  timeout (client sent nothing more)', addr)
        except OSError as e:
            log('  error', e)
        finally:
            c.close()
    s = socket.socket(); s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    s.bind((a.host, a.port)); s.listen(4)
    log('listening on %s:%d (log only, no replies)' % (a.host, a.port))
    try:
        while True:
            c, addr = s.accept(); threading.Thread(target=handle, args=(c, addr), daemon=True).start()
    except KeyboardInterrupt:
        log('stopped')

if __name__ == '__main__':
    main()
