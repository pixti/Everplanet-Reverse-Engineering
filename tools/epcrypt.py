"""EverPlanet stream cipher + 'S' container + QuickLZ.
Reversed from Thai GameClient.exe (the::ChiFs):
  decrypt   = 0xaf38e0   checksum = 0xaf34f0
  S-container parser = 0xae5af0, QuickLZ decompress = 0xaf3000/0xaf2ac0
"""
import os, struct
import numpy as np

_TAB = np.frombuffer(open(os.path.join(os.path.dirname(__file__), 'chi_keytab.bin'), 'rb').read(), '<u4').reshape(4, 256)

def keystream(key, n):
    k = (np.arange(n, dtype=np.uint64) + key) & 0xffffffff
    k = k.astype(np.uint32)
    return _TAB[0][k & 0xff] ^ _TAB[1][(k >> 8) & 0xff] ^ _TAB[2][(k >> 16) & 0xff] ^ _TAB[3][k >> 24]

def _ks1(key):
    key &= 0xffffffff
    return int(_TAB[0][key & 0xff] ^ _TAB[1][(key >> 8) & 0xff] ^ _TAB[2][(key >> 16) & 0xff] ^ _TAB[3][key >> 24])

def decrypt(src: bytes, key: int) -> bytes:
    """plain[i] = c[i] ^ ks(key+i) ^ acc ; acc += plain[i]  (dword-wise, then tail bytes)."""
    n = len(src) // 4
    c = np.frombuffer(src[:n * 4], '<u4')
    x = c ^ keystream(key, n)
    # acc feedback: p[i] = x[i] ^ acc_i, acc_{i+1} = acc_i + p[i]  (sequential; do it in python over uint32)
    out = np.empty(n, np.uint32)
    acc = 0
    xl = x.tolist()
    for i in range(n):
        p = xl[i] ^ acc
        out[i] = p
        acc = (acc + p) & 0xffffffff
    res = out.tobytes()
    if len(src) % 4:
        k = _ks1(key + n)
        kb, ab = struct.pack('<I', k), struct.pack('<I', acc)
        res += bytes(b ^ kb[i] ^ ab[i] for i, b in enumerate(src[n * 4:]))
    return res

def encrypt(plain: bytes, key: int) -> bytes:
    n = len(plain) // 4
    p = np.frombuffer(plain[:n * 4], '<u4')
    ks = keystream(key, n)
    acc = 0; out = np.empty(n, np.uint32)
    pl, kl = p.tolist(), ks.tolist()
    for i in range(n):
        out[i] = pl[i] ^ kl[i] ^ acc
        acc = (acc + pl[i]) & 0xffffffff
    res = out.tobytes()
    if len(plain) % 4:
        kb, ab = struct.pack('<I', _ks1(key + n)), struct.pack('<I', acc)
        res += bytes(b ^ kb[i] ^ ab[i] for i, b in enumerate(plain[n * 4:]))
    return res

def checksum(buf: bytes) -> int:
    """0xaf34f0 re-implementation."""
    n = len(buf); M = 0xffffffff
    d = lambda i: struct.unpack_from('<I', buf, i)[0]
    h = 0; pos = 0
    blocks = n // 64
    for _ in range(blocks):
        s = sum(d(pos + 4 * j) for j in range(16)) & M
        h = s ^ h; pos += 64
    rem = n // 4 - blocks * 16
    a = b = 0
    for _ in range(rem // 2):
        a = (a + d(pos)) & M; b = (b + d(pos + 4)) & M; pos += 8
    if rem & 1:
        h = (h + d(pos)) & M; pos += 4
    h = (h + a + b) & M
    c1 = c2 = 0; tail = n & 3; i = 0
    while i + 1 < tail:
        c1 += buf[pos + i] << (8 * i); c2 += buf[pos + i + 1] << (8 * i + 8); i += 2
    if i < tail:
        h += buf[pos + i] << (8 * i)
    return (h + c1 + c2) & M

# ---------------- QuickLZ ----------------
def qlz_sizes(src: bytes, off=0):
    flags = src[off]
    hl = 9 if flags & 2 else 3
    if hl == 9:
        comp, decomp = struct.unpack_from('<II', src, off + 1)
    else:
        comp, decomp = src[off + 1], src[off + 2]
    return flags, hl, comp, decomp

_LITN = [4, 0, 1, 0, 2, 0, 1, 0, 3, 0, 1, 0, 2, 0, 1, 0]

def qlz_decompress(src: bytes) -> bytes:
    """Port of 0xaf3000 / 0xaf2ac0 (QuickLZ 1.4-style, level-3 opcodes + RLE)."""
    flags, hl, comp, size = qlz_sizes(src)
    if not flags & 1:
        return bytes(src[hl:hl + size])
    src = bytes(src) + b'\xff' * 16         # out-of-range fetch reads as 0xffffffff in original
    u32 = lambda o: struct.unpack_from('<I', src, o)[0]
    dst = bytearray()
    s = hl
    if size < 4:
        return src[s + 4:s + 4 + size]
    cword = 1
    while len(dst) < size - 4:
        if cword == 1:
            cword = u32(s) | 0x80000000; s += 4
        fetch = u32(s)
        if cword & 1:
            cword >>= 1
            if fetch & 3 == 0:
                off = (fetch >> 2) & 0x3f; ml = 3; s += 1
            elif fetch & 2 == 0:
                off = (fetch >> 2) & 0x3fff; ml = 3; s += 2
            elif fetch & 1 == 0:
                ml = ((fetch >> 2) & 0xf) + 3; off = (fetch >> 6) & 0x3ff; s += 2
            elif fetch & 4 == 0:
                ml = ((fetch >> 3) & 0x1f) + 3; off = (fetch >> 8) & 0xffff; s += 3
            elif fetch & 8 == 0:
                off = fetch >> 15
                if off:
                    ml = ((fetch >> 4) & 0x7ff) + 3; s += 4
                else:
                    ml = u32(s + 4); off = u32(s + 8); s += 12
            else:
                ml = (fetch >> 4) & 0xfff; b = (fetch >> 16) & 0xff
                if ml: s += 3
                else: ml = u32(s + 3); s += 7
                dst += bytes([b]) * ml
                continue
            if off == 0 or off > len(dst):
                raise ValueError(f'bad match offset {off} at dst={len(dst)}')
            st = len(dst) - off
            if off >= ml:
                dst += dst[st:st + ml]
            else:
                for i in range(ml): dst.append(dst[st + i])
        else:
            n = _LITN[cword & 0xf]
            dst += src[s:s + n]; s += n; cword >>= n
    while len(dst) < size:
        if cword == 1:
            cword = 0x80000000; s += 4
        dst.append(src[s]); s += 1; cword >>= 1
    return bytes(dst[:size])

# ---------------- binary XML (aaa.pk, GameClient.pin, ...) ----------------
class BNode:
    __slots__ = ('tag', 'attrs', 'children')
    def __init__(self, tag, attrs, children): self.tag, self.attrs, self.children = tag, attrs, children
    def iter(self, tag=None):
        if tag is None or self.tag == tag: yield self
        for c in self.children: yield from c.iter(tag)
    def to_xml(self, ind=0):
        from xml.sax.saxutils import quoteattr, escape
        if self.tag == '#text': return '  ' * ind + escape(self.attrs[0][1]) + '\n'
        if self.tag == '#comment': return '  ' * ind + '<!--' + self.attrs[0][1].replace('--', '- -') + '-->\n'
        a = ''.join(f' {k}={quoteattr(v)}' for k, v in self.attrs)
        pad = '  ' * ind
        if not self.children: return f'{pad}<{self.tag}{a}/>\n'
        return f'{pad}<{self.tag}{a}>\n' + ''.join(c.to_xml(ind + 1) for c in self.children) + f'{pad}</{self.tag}>\n'

def parse_bxml(buf: bytes) -> BNode:
    """Element: u8 type(=1) str tag, u32 nattr, (str,str)*, u32 nchild, child*.
    str: i32 n; n>0 -> n UTF-16 chars (interned), 0 -> '', n<0 -> table[-n-1]."""
    table = []; pos = 0
    def rd_i32():
        nonlocal pos
        v = struct.unpack_from('<i', buf, pos)[0]; pos += 4; return v
    def rd_str():
        nonlocal pos
        n = rd_i32()
        if n > 0:
            s = buf[pos:pos + 2 * n].decode('utf-16le'); pos += 2 * n; table.append(s); return s
        if n == 0: return ''
        return table[-n - 1]
    def rd_node():
        nonlocal pos
        t = buf[pos]; pos += 1
        if t == 8:                                   # text node
            return BNode('#text', [('value', rd_str())], [])
        if t == 3:                                   # comment node
            return BNode('#comment', [('value', rd_str())], [])
        if t != 1: raise ValueError(f'unknown node type {t} at {pos - 1:#x}')
        tag = rd_str()
        attrs = [(rd_str(), rd_str()) for _ in range(rd_i32())]
        kids = [rd_node() for _ in range(rd_i32())]
        return BNode(tag, attrs, kids)
    root = rd_node()
    if pos != len(buf): raise ValueError(f'trailing {len(buf) - pos} bytes')
    return root

def unwrap_s(buf: bytes) -> bytes:
    """'S' container (0xae5af0): 'S', u8 flags(bit0=qlz, bit1=encrypted), u32 hash, [u32 key], payload."""
    if buf[0] != 0x53: raise ValueError('not an S container')
    fl = buf[1]; pos = 6
    body = buf[pos:]
    if fl & 2:
        key = struct.unpack_from('<I', buf, 6)[0]; body = decrypt(buf[10:], key)
    return qlz_decompress(body) if fl & 1 else body

def xor_pad(src: bytes, key: int) -> bytes:
    """0xaf33f0: 64-byte pad, K0 = key ^ 0x8473fbc1, Ki = K(i-1) - 0x7b8c043f."""
    k = [(key ^ 0x8473fbc1) & 0xffffffff]
    for _ in range(15): k.append((k[-1] - 0x7b8c043f) & 0xffffffff)
    pad = struct.pack('<16I', *k)
    n = len(src) // 64 * 64
    out = bytes(b ^ pad[i & 63] for i, b in enumerate(src[:n]))
    return out + bytes(b ^ pad[i] for i, b in enumerate(src[n:]))
