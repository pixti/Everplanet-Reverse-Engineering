"""EverPlanet TCP packet framing + cipher (reimplemented from T1 GameClient.exe, static analysis).

Key K (per connection, both directions start equal):
    set by 0x657aa0 right after PcFirstMessage is received:  K = msg[+0x1c] ^ msg[+0x20]
    (= PcFirstMessage wire fields 5 and 6, u32 each).  TcpCom send key +0x10080, recv key +0x44.
    Connect/close reset both to 0 (0xbe7b69/0xbe7b78, 0xbe81e8, 0xbe8294..).
    K == 0  -> plaintext framing, K never advances.
    K != 0  -> encrypted framing, K += 0x1473f19 after every packet (0 -> 1).

Frame (TcpCom send 0xbe7f90 / recv 0xbe7cb0):
    K == 0 :  u32 len | body[len]
    K != 0 :  u32 (len+4) ^ K ^ 0xf834a608 | enc_K(body) | u32 checksum(body) ^ K ^ 0xc9f84a90
Cipher 0xaf3610 (encrypt, returns checksum of plaintext) / 0xaf3700 (decrypt, same checksum):
    pad = K^0x14b307c8, K^0x8cbf12ac, K^0x240397c1, K^0xf3bd29c0  (4 LE dwords = 16 bytes)
    16-byte blocks: out_word_i = in_word_i ^ pad_i ;  checksum ^= p0 ^ p1 ^ p2 ^ p3 (plaintext words)
    tail bytes j = 0..14 : out = in ^ pad_bytes[j] ;  checksum ^= plain_byte << j
"""
import struct

PAD_C = (0x14b307c8, 0x8cbf12ac, 0x240397c1, 0xf3bd29c0)
HDR_C, TRL_C, K_STEP = 0xf834a608, 0xc9f84a90, 0x1473f19

def _pad(k):
    return struct.pack('<4I', *((k ^ c) & 0xffffffff for c in PAD_C))

def crypt(k, data, encrypt):
    """-> (output bytes, checksum over the plaintext)"""
    pad = _pad(k); out = bytearray(len(data)); cs = 0
    nb = len(data) // 16
    for b in range(nb):
        blk = data[b * 16:(b + 1) * 16]
        o = bytes(x ^ y for x, y in zip(blk, pad))
        out[b * 16:(b + 1) * 16] = o
        plain = blk if encrypt else o
        w = struct.unpack('<4I', plain)
        cs ^= w[0] ^ w[1] ^ w[2] ^ w[3]
    for j, x in enumerate(data[nb * 16:]):
        o = x ^ pad[j]
        out[nb * 16 + j] = o
        cs ^= ((x if encrypt else o) << j) & 0xffffffff
    return bytes(out), cs & 0xffffffff

def next_key(k):
    k = (k + K_STEP) & 0xffffffff
    return k or 1

class Channel:
    """one direction of one connection."""
    def __init__(self, key=0):
        self.key = key
    def frame(self, body):
        if not self.key:
            return struct.pack('<I', len(body)) + body
        k = self.key
        enc, cs = crypt(k, body, True)
        self.key = next_key(k)
        return struct.pack('<I', (len(body) + 4) ^ k ^ HDR_C) + enc + struct.pack('<I', cs ^ k ^ TRL_C)
    def unframe(self, buf):
        """-> (body, consumed) or (None, 0) if incomplete; raises on checksum error."""
        if len(buf) < 4:
            return None, 0
        k = self.key
        n = struct.unpack_from('<I', buf)[0]
        if k:
            n ^= k ^ HDR_C
        if len(buf) < 4 + n:
            return None, 0
        if not k:
            return buf[4:4 + n], 4 + n
        body, cs = crypt(k, buf[4:4 + n - 4], False)
        if cs != struct.unpack_from('<I', buf, n)[0] ^ k ^ TRL_C:
            raise ValueError('checksum mismatch')
        self.key = next_key(k)
        return body, 4 + n

def first_message_key(field5, field6):
    return (field5 ^ field6) & 0xffffffff
