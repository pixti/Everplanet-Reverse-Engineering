"""EverPlanet .chi archive reader / extractor.

  python tools/chi.py list    <Data dir> [chi-file ...]   # directory only (fast)
  python tools/chi.py verify  <Data dir> [chi-file ...]   # decode everything, check checksums/sizes
  python tools/chi.py extract <Data dir> <out dir> [chi-file ...]
  python tools/chi.py index   <Data dir>                 # dump aaa.pk as XML

Format (reversed from Thai GameClient.exe, the::ChiFs / the::ChiFroup / the::ChiFile(5)):
  0x000  wchar[32] "Ch layer spec 1.2"
  0x040  wchar[32] "Andromeda Express!"
  0x080  128B header, decrypt(key=ChiFroup.key):
           u32 checksum(hdr[4:0x80]), u32 version=0x10002, u32 nEntries, u32 entKeyXor, u32 fileId, ...
  0x100  nEntries * 32B, entry i decrypt(key=(entKeyXor^fileKey)+i):
           u32 id, u32 sector(*256), u32 storedSize, u32 rawSize, u32 flags, u32 checksum, 0, 0
         flags: 4 = xor_pad(key), 2 = QuickLZ, 1 = checksum(plain)==entry.checksum
  entry id 0xffffffff = directory, xor key = fileKey + 0x2593a9f1:
           u32 0, u32 n, n * { wstr name\0, char[4] type, u32 kind, u32 id, u32 size }
  file key (kind 3..6) = (strhash(name) ^ type) + fileKey - 0x756de654,  strhash: h = h*0x1003f + wc
  kind 5 (ChiFile5): bytes[0:0x100] come from entry id, bytes[0x100:] from entry id+1 (key 0)
"""
import os, sys, struct, json
sys.path.insert(0, os.path.dirname(__file__))
from epcrypt import decrypt, checksum, xor_pad, qlz_decompress, unwrap_s, parse_bxml

M = 0xffffffff
MAGIC = 'Ch layer spec 1.2'.encode('utf-16le')

def strhash(name: str, typ: bytes) -> int:
    h = 0
    for ch in name:
        h = (h * 0x1003f + ord(ch)) & M
    if h == 0: h = 1
    return h ^ struct.unpack('<I', typ)[0]

def load_index(data_dir):
    raw = open(os.path.join(data_dir, 'aaa.pk'), 'rb').read()
    root = parse_bxml(unwrap_s(raw[4:]))
    out = {}
    def walk(n, path):
        a = dict(n.attrs)
        if n.tag == 'ChiFroup':
            out[a['fileName'].lower()] = dict(path='/'.join(p for p in path + [a.get('name', '')] if p),
                                              key=int(a['key']), dataHash=int(a['dataHash']),
                                              mediaSize=int(a['mediaSize']))
        sub = path + [a['name']] if n.tag == 'PackFroup' and a.get('name') and n is not root else path
        for c in n.children: walk(c, sub)
    walk(root, [])
    return root, out

class ChiError(Exception): pass

class Chi:
    def __init__(self, path, key):
        self.path, self.key = path, key
        self.f = open(path, 'rb')
        head = self.f.read(0x100)
        if head[:len(MAGIC)] != MAGIC: raise ChiError('bad magic')
        hdr = decrypt(head[0x80:0x100], key)
        self.hdr = struct.unpack('<32I', hdr)
        if self.hdr[0] and self.hdr[0] != (checksum(hdr[4:]) or 1): raise ChiError('header checksum mismatch (wrong key?)')
        if self.hdr[1] != 0x10002: raise ChiError(f'unknown version {self.hdr[1]:#x}')
        n, ek = self.hdr[2], (self.hdr[3] ^ key) & M
        tab = self.f.read(32 * n)
        self.entries = {}
        for i in range(n):
            e = tab[32 * i:32 * i + 32]
            if ek: e = decrypt(e, (ek + i) & M)
            v = struct.unpack('<8I', e)
            self.entries[v[0]] = dict(id=v[0], sector=v[1], stored=v[2], size=v[3], flags=v[4], sum=v[5])
        self.files = self._read_dir()

    def read_entry(self, eid, xkey=0):
        e = self.entries.get(eid)
        if e is None: raise ChiError(f'entry {eid:#x} missing')
        self.f.seek(e['sector'] * 256)
        buf = self.f.read(e['stored'])
        if e['flags'] & 4: buf = xor_pad(buf, xkey)
        if e['flags'] & 2: buf = qlz_decompress(buf)
        if e['flags'] & 1 and checksum(buf) != e['sum']: raise ChiError(f'entry {eid:#x} checksum mismatch')
        return buf

    def _read_dir(self, eid=M, prefix='', depth=0):
        """dir := u32 nSub, nSub*{wstr name, u32 subdirEntryId}, u32 nFiles, nFiles*file  (sub dirs: same key)"""
        if depth > 32: raise ChiError('directory nesting too deep')
        d = self.read_entry(eid, (self.key + 0x2593a9f1) & M)
        p = 0
        def wstr():
            nonlocal p
            end = d.find(b'\0\0', p)
            while end >= 0 and (end - p) % 2: end = d.find(b'\0\0', end + 1)
            if end < 0: raise ChiError('unterminated name in directory')
            s = d[p:end].decode('utf-16le'); p = end + 2; return s
        nsub = struct.unpack_from('<I', d, p)[0]; p += 4
        subs = []
        for _ in range(nsub):
            name = wstr(); subs.append((name, struct.unpack_from('<I', d, p)[0])); p += 4
        n = struct.unpack_from('<I', d, p)[0]; p += 4
        files = []
        for _ in range(n):
            name = wstr()
            typ = d[p:p + 4]; kind, fid, size = struct.unpack_from('<III', d, p + 4); p += 16
            files.append(dict(name=name, path=prefix + name, type=typ.rstrip(b'\0').decode('latin1'),
                              rawtype=typ, kind=kind, id=fid, size=size))
        if p != len(d): raise ChiError(f'directory trailing bytes {len(d) - p}')
        for name, sid in subs:
            files += self._read_dir(sid, prefix + name + '/', depth + 1)
        return files

    def read_file(self, fe):
        k = fe['kind']
        key = (strhash(fe['name'], fe['rawtype']) + self.key - 0x756de654) & M if k in (3, 4, 5, 6) else 0
        if k == 5:
            return self.read_entry(fe['id'], key) + self.read_entry((fe['id'] + 1) & M, 0)
        return self.read_entry(fe['id'], key)

def main():
    sys.stdout.reconfigure(encoding='utf-8')
    cmd, data_dir = sys.argv[1], sys.argv[2]
    root, idx = load_index(data_dir)
    if cmd == 'index':
        sys.stdout.reconfigure(encoding='utf-8'); print(root.to_xml()); return
    out_dir = sys.argv[3] if cmd == 'extract' else None
    names = [a.lower() for a in sys.argv[(4 if out_dir else 3):]] or sorted(idx)
    stats = dict(ok=0, fail=0, files=0, bad=[])
    for fn in names:
        info = idx.get(fn)
        if not info or not os.path.exists(os.path.join(data_dir, fn)):
            continue
        try:
            c = Chi(os.path.join(data_dir, fn), info['key'])
        except Exception as ex:
            stats['fail'] += 1; stats['bad'].append((fn, str(ex))); continue
        for fe in c.files:
            if cmd == 'list':
                print(f"{fn}\t{info['path']}\t{fe['path']}.{fe['type']}\tkind={fe['kind']}\t{fe['size']}")
                stats['files'] += 1; continue
            try:
                data = c.read_file(fe)
                if len(data) != fe['size']: raise ChiError(f'size {len(data)} != {fe["size"]}')
            except Exception as ex:
                stats['bad'].append((fn, fe['name'], str(ex))); continue
            stats['files'] += 1
            if cmd == 'extract':
                safe = [''.join(ch if ch not in '<>:"\\|?*' else '_' for ch in part)
                        for part in fe['path'].split('/')]
                d = os.path.join(out_dir, info['path'] or fn[:-4], *safe[:-1])
                os.makedirs(d, exist_ok=True)
                ext = fe['type'][::-1] or 'bin'          # fourcc is stored reversed: gnp->png, bttd->dttb
                out = os.path.join(d, f"{safe[-1]}.{ext}")
                open(out, 'wb').write(data)
                if ext == 'bml':                         # binary XML (same codec as aaa.pk) -> .xml
                    try:
                        open(out + '.xml', 'w', encoding='utf-8').write(parse_bxml(data).to_xml())
                    except Exception as ex:
                        stats['bad'].append((fn, fe['path'], 'bml->xml: ' + str(ex)))
        stats['ok'] += 1
    print(json.dumps({k: v if k != 'bad' else v[:30] for k, v in stats.items()}, ensure_ascii=False, indent=1), file=sys.stderr)
    print('errors:', len(stats['bad']), file=sys.stderr)

if __name__ == '__main__':
    main()
