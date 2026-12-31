"""KShim shim verifier - run this yourself and paste the output.
Checks the built shim DLL:
  1. 32-bit (IMAGE_FILE_MACHINE_I386) and is a DLL
  2. exports exactly the 10 NMCO names the client resolves, undecorated
  3. no network / process-creation imports (socket, wininet, http, CreateProcess, ShellExecute, URLDownload)
Also prints its SHA256 and the SHA256 of the current KShim nmcogame.dll (the copy that would be backed up).
usage: python tools/kshim/verify_shim.py
"""
import hashlib, os, sys
import pefile

SHIM = r'F:\dev\EverPlanet\tools\kshim\nmco_shim\nmcogame.dll'
KSHIM_CUR = r'F:\dev\EverPlanet_KShim\nmcogame.dll'
EXPECTED = [
    'NMCO_CallNMFunc', 'NMCO_MemoryFree', 'NMCO_SetLocale', 'NMCO_SetLocaleAndRegion',
    'NMCO_SetPatchOption', 'NMCO_SetUseFriendModuleOption', 'NMCO_SetUseNGMOption',
    'NMCO_SetVersionFileUrl', 'NMCO_SetVersionFileUrlA', 'NMCO_SetVersionFileUrlW',
]
NET_KEYS = ('socket', 'connect', 'wsa', 'internet', 'http', 'urldownload', 'urlopen',
            'createprocess', 'winexec', 'shellexec', 'wininet', 'ws2_32', 'wsock')


def sha256(p):
    h = hashlib.sha256()
    with open(p, 'rb') as f:
        for b in iter(lambda: f.read(1 << 16), b''):
            h.update(b)
    return h.hexdigest()


def main():
    if not os.path.exists(SHIM):
        print('MISSING:', SHIM); sys.exit(2)
    pe = pefile.PE(SHIM)
    ok = True

    mach = pe.FILE_HEADER.Machine
    is_dll = bool(pe.FILE_HEADER.Characteristics & 0x2000)
    c1 = (mach == 0x14c) and is_dll
    print('[1] arch  : Machine=0x%x (want 0x14c x86), isDLL=%s  -> %s' % (mach, is_dll, 'PASS' if c1 else 'FAIL'))
    ok &= c1

    names = []
    if hasattr(pe, 'DIRECTORY_ENTRY_EXPORT'):
        for e in pe.DIRECTORY_ENTRY_EXPORT.symbols:
            names.append((e.ordinal, e.name.decode() if e.name else None))
    got = sorted(n for _, n in names if n)
    c2 = got == sorted(EXPECTED)
    print('[2] exports: %s' % ('PASS' if c2 else 'FAIL'))
    for o, n in sorted(names):
        print('        ord %-3s %s' % (o, n))
    missing = set(EXPECTED) - set(got)
    extra = set(got) - set(EXPECTED)
    if missing: print('        MISSING:', sorted(missing))
    if extra: print('        UNEXPECTED:', sorted(extra))
    ok &= c2

    imps = {}
    net_hits = []
    for d in getattr(pe, 'DIRECTORY_ENTRY_IMPORT', []):
        dll = d.dll.decode()
        fns = [(i.name or b'').decode() for i in d.imports]
        imps[dll] = fns
        for fn in fns:
            hay = (dll + '!' + fn).lower()
            if any(k in hay for k in NET_KEYS):
                net_hits.append(dll + '!' + fn)
    c3 = not net_hits
    print('[3] imports: no network/process -> %s' % ('PASS' if c3 else 'FAIL'))
    for dll in sorted(imps):
        print('        %s (%d)' % (dll, len(imps[dll])))
    if net_hits:
        print('        NETWORK/PROCESS IMPORTS FOUND:', net_hits)
    ok &= c3

    print()
    print('SHA256 shim        :', sha256(SHIM))
    if os.path.exists(KSHIM_CUR):
        print('SHA256 KShim current:', sha256(KSHIM_CUR), '(this is what gets backed up)')
    else:
        print('KShim current nmcogame.dll not found at', KSHIM_CUR)

    print()
    print('OVERALL:', 'PASS - safe to deploy into KShim' if ok else 'FAIL - do NOT deploy')
    sys.exit(0 if ok else 1)


if __name__ == '__main__':
    main()
