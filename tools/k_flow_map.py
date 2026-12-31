"""Static login -> game-entry flow map between K (GameClient_DP.exe) and T1 (GameClient.exe). Nothing is executed.

For every function already identified in earlier T1 analyses (docs/chi-format.md, analysis/reports/chi-live-trace.md,
net-protocol.md, net-message-schema.md, pin2-gate.md) the counterpart in the K dump is searched by instruction signature
(first 24 normalised instructions, unique match) and then compared in full (callees depth 1).
The K start-up functions found earlier in the CT analysis (ct-analysis.md, K addresses) are searched the other way (K -> T1).
Also collects anti-cheat / login related strings from both images.

Evidence labels used in the output: K_STATIC (from the K dump), T1_STATIC (from the T1 exe), T1_CAPTURE (observed at run
time in T1 - cited from earlier reports, not re-derived), INFERENCE (reasoning from the above).

Output: analysis/catalog/korean-client-flow.json
usage:  python tools/k_flow_map.py
"""
import json, os, re, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from k_message_compare import Image, compare, J

T1_FUNCS = [  # (step, label, T1 VA, source of the T1 identification)
    ('pin_load', 'File_OpenForRead (CreateFileW wrapper; GameClient.pin, aaa.pk)', 0xae4c80, 'chi-live-trace.md (T1 run trace)'),
    ('pin_load', 'SmartInStream', 0xae5a50, 'chi-live-trace.md'),
    ('pin_load', 'SContainer_Parse (aaa.pk / GameClient.pin)', 0xae5af0, 'chi-live-trace.md'),
    ('pin_load', 'Chi_Checksum', 0xaf34f0, 'chi-live-trace.md'),
    ('pin_load', 'Chi_Decrypt', 0xaf38e0, 'chi-live-trace.md'),
    ('pin_load', 'Qlz_Decompress', 0xaf3000, 'chi-live-trace.md'),
    ('pin_load', 'ChiFs_OpenArchive', 0xaffc10, 'chi-live-trace.md'),
    ('net_core', 'TcpCom connect (WSASocketW/connect)', 0xbe7750, 'net-protocol.md'),
    ('net_core', 'TcpCom event loop (WSAEventSelect)', 0xbe9200, 'net-protocol.md'),
    ('net_core', 'SendPacket', 0x657680, 'net-protocol.md'),
    ('net_core', 'TcpCom::Send (queue)', 0xbe7880, 'net-protocol.md'),
    ('net_core', 'TcpCom send / frame', 0xbe7f90, 'net-protocol.md'),
    ('net_core', 'TcpCom recv / frame', 0xbe7cb0, 'net-protocol.md'),
    ('net_core', 'writeObject', 0xae2ab0, 'net-protocol.md'),
    ('net_core', 'readObject wrapper', 0xbe83b0, 'net-protocol.md'),
    ('net_core', 'cipher encrypt', 0xaf3610, 'net-message-schema.md'),
    ('net_core', 'cipher decrypt', 0xaf3700, 'net-message-schema.md'),
    ('login', 'login server connect', 0x43ca00, 'net-message-schema.md 3.1'),
    ('login', 'login routine (PqLogin / PrLogin / PcKeyAuthRequest)', 0x43d060, 'net-message-schema.md 3.1'),
    ('login', 'PcFirstMessage wait + key set', 0x657aa0, 'net-message-schema.md'),
    ('login', 'doSyncTick', 0x657d40, 'net-message-schema.md'),
    ('login', 'PcKeyAuthRequest dialog', 0x929070, 'net-message-schema.md'),
    ('login', 'session write (PrLogin fields -> session, PIN2 flag)', 0x6570c0, 'pin2-gate.md'),
    ('world', 'world server connect (PrWorldSelect / zero-address path)', 0x7af310, 'net-message-schema.md 3.2'),
    ('world', 'PrAuthLogin +c=1 path', 0x5839e0, 't1-server-state-machine.md'),
    ('world', 'PrAuthLogin +c=0 path', 0x58ada0, 'net-message-schema.md'),
    ('chars', 'character list (chaSelectButton)', 0x583bc0, 'net-message-schema.md'),
    ('chars', 'PrChaSelect handling -> GameStage', 0x584090, 'net-message-schema.md'),
    ('pin2', 'game start / PIN2 gate', 0x583340, 'pin2-gate.md'),
    ('pin2', 'PqChaSelect helper', 0x5834f0, 'pin2-gate.md'),
    ('pin2', 'PIN2 input window', 0x587940, 'pin2-gate.md'),
    ('pin2', 'PIN2 input callback -> PqUserPin2Check', 0x587a50, 'pin2-gate.md'),
    ('pin2', 'PIN2 flag read (session +0x20)', 0x659500, 'pin2-gate.md'),
    ('pin2', 'PrUserPin2Register handling', 0x586d60, 'pin2-gate.md'),
    ('game', 'game server connect', 0xaa6b90, 'net-message-schema.md'),
]
K_FUNCS = [  # K VAs from ct-analysis.md (CT addresses matched byte-for-byte to the K build)
    ('startup', 'MainAppShell::[2]', 0x750300),
    ('startup', 'StartupChecks', 0x755280),
    ('startup', 'LaunchArgs_Profile (-profile:, -passport:, -login, Nmco::login-passport, GameErr.webLaunching)', 0x7554e0),
    ('startup', 'ServerConnect_PatchCheck (Connect..., Patch..., GameErr.connectionErr, invalidCountryCode)', 0x7564a0),
    ('startup', 'Login step (Login..., GameErr.loginErr, blockedUser, serverFull, Gsxs.dat)', 0x756b00),
    ('startup', 'NexonLoginUserDlg (ID/password dialog)', 0x75b920),
]
STRINGS = [r'HShield', r'EhSvc', r'AhnHS', r'AhnLab', r'HackShield', r'passport', r'NexonLogin', r'Nmco', r'nmcogame',
           r'webLaunching', r'EP_LAUNCH', r'GameClient\.pin', r'Gsxs', r'invalidCountryCode', r'-profile:', r'-login']


def strings(img, pats):
    out = {}
    for p in pats:
        a = sorted({m.decode('latin1') for m in re.findall(rb'[\x20-\x7e]{4,120}', img.d) if re.search(p.encode(), m)})
        u = sorted({m.decode('utf-16-le') for m in re.findall(rb'(?:[\x20-\x7e]\x00){4,120}', img.d)
                    if re.search(p, m.decode('utf-16-le'))})
        out[p] = dict(ascii=a[:12], utf16=u[:12], ascii_n=len(a), utf16_n=len(u))
    return out


def main():
    t1 = Image(J('EverPlanet_Free_Server', 'GameClient.exe'))
    k = Image(J('GameClient_DP.exe'))
    rows = []
    for step, label, va, src in T1_FUNCS:
        seq, _ = t1.func(va)
        hits = k.find_function(seq) if seq else []
        r = dict(step=step, label=label, t1_va=hex(va), t1_source=src, t1_len=len(seq or []), k_candidates=[hex(h) for h in hits])
        if len(hits) == 1:
            same, det = compare(t1, k, va, hits[0], depth=1)
            r.update(k_va=hex(hits[0]), status='K_STATIC: same code' if same else 'K_STATIC: prefix matches, body differs', detail=det)
        else:
            r.update(status='K_STATIC: not uniquely located (%d candidates)' % len(hits))
        rows.append(r)
        print('%-9s %-55s T1 %s -> K %s  %s' % (step, label[:55], hex(va), r.get('k_va', r['k_candidates'][:3]), r['status']))
    krows = []
    for step, label, va in K_FUNCS:
        seq, _ = k.func(va)
        hits = t1.find_function(seq) if seq else []
        r = dict(step=step, label=label, k_va=hex(va), k_len=len(seq or []), t1_candidates=[hex(h) for h in hits])
        if len(hits) == 1:
            same, det = compare(t1, k, hits[0], va, depth=1)
            r.update(t1_va=hex(hits[0]), status='same code' if same else 'prefix matches, body differs', detail=det)
        else:
            r.update(status='T1 counterpart not uniquely located (%d candidates)' % len(hits))
        krows.append(r)
        print('%-9s %-55s K %s -> T1 %s  %s' % (step, label[:55], hex(va), r.get('t1_va', r['t1_candidates'][:3]), r['status']))
    out = dict(generated_by='tools/k_flow_map.py', t1_exe_sha256=t1.sha256, k_dump_sha256=k.sha256,
               t1_to_k=rows, k_startup_to_t1=krows, strings=dict(K=strings(k, STRINGS), T1=strings(t1, STRINGS)))
    json.dump(out, open(J('analysis', 'catalog', 'korean-client-flow.json'), 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
    for p in STRINGS:
        a, b = out['strings']['K'][p], out['strings']['T1'][p]
        print('%-20s K %d/%d  T1 %d/%d' % (p, a['ascii_n'], a['utf16_n'], b['ascii_n'], b['utf16_n']))


if __name__ == '__main__':
    main()
