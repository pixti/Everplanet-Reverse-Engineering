"""EverPlanet wire primitives for the localhost test server (T1 GameClient.exe, static analysis).

Everything here is derived from analysis/reports/net-message-schema.md:
  message body = u32 class hash + fields (little endian)
  wstr         = u32 char count + UTF-16LE
  frame (key 0, plaintext) = u32 body length + body     (TcpCom 0xbe7f90 / 0xbe7cb0)
The test server always sends PcFirstMessage with key fields equal, so the connection key
K = f5 ^ f6 = 0 and both directions stay plaintext (0x657aa0 + TcpCom branches).
"""
import struct, time

# Server tick (ms since this server process started, u32 wrap) - the one server clock of the protocol:
#   PrSyncTick high dword, PdChaMoveZone field2 (zone creation tick), PdReactorAppear clock (+56).
# Original servers: T2 ticks are small (server just started, field2 = 0), T1 ~1.7e9 (long uptime); field2 is always
# <= the tick (T1 6/6 sessions -0.8..-15.7 h). The client turns field2 into its own clock with the PrSyncTick offset
# (T1 0x6582e3 / 0x658458 -> [g+0xf8]) and stamps the map props with it (K 0x790a3f -> world+0x502c4 -> 0x599e92);
# a field2 ahead of the tick puts every static map prop in the future (analysis/reports/collision-k-vs-t1.md 15장).
_SERVER_T0 = time.monotonic()

def server_tick_ms():
    return int((time.monotonic() - _SERVER_T0) * 1000) & 0xffffffff

def class_hash(name):
    """h = h*0x1003f + ch over the ASCII class name, & 0x7fffffff, 0 -> 1 (Register 0xae8739)."""
    h = 0
    for c in name.encode('latin-1'):
        h = (h * 0x1003f + (c - 256 if c > 127 else c)) & 0xffffffff
    return (h & 0x7fffffff) or 1

def u8(v): return struct.pack('<B', v & 0xff)
def u16(v): return struct.pack('<H', v & 0xffff)
def u32(v): return struct.pack('<I', v & 0xffffffff)
def i32(v): return struct.pack('<i', v)
def u64(v): return struct.pack('<Q', v & 0xffffffffffffffff)

def wstr(s):
    b = s.encode('utf-16-le')
    return u32(len(b) // 2) + b

def msg(name, *fields):
    return u32(class_hash(name)) + b''.join(fields)

def frame(body):
    """plaintext frame (key 0)."""
    return u32(len(body)) + body

class Reader:
    """minimal parser for client requests (only what the login server needs)."""
    def __init__(self, data):
        self.d, self.p = data, 0
    def take(self, n):
        b = self.d[self.p:self.p + n]
        if len(b) < n:
            raise ValueError('short read')
        self.p += n
        return b
    def u8(self): return self.take(1)[0]
    def u16(self): return struct.unpack('<H', self.take(2))[0]
    def u32(self): return struct.unpack('<I', self.take(4))[0]
    def u64(self): return struct.unpack('<Q', self.take(8))[0]
    def wstr(self):
        n = self.u32()
        return self.take(2 * n).decode('utf-16-le', 'replace')
    def rest(self): return self.d[self.p:]
