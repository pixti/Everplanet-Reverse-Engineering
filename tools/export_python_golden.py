"""Export reference values from the Python server (F:/dev/EverPlanet/tools/local_server) for the Java tests.

The Java server must produce the same bytes as the Python reference implementation for the same inputs.
This script calls the Python builders with fixed inputs (no clock, no random) and writes
src/test/resources/golden/python-messages.json. Re-run it when the Python builders change:

    python tools/export_python_golden.py [--reference-root ../EverPlanet]
"""
import argparse, json, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
ap = argparse.ArgumentParser()
ap.add_argument('--reference-root', default=os.path.join(HERE, '..', '..', 'EverPlanet'))
args = ap.parse_args()
sys.path.insert(0, os.path.join(os.path.abspath(args.reference_root), 'tools', 'local_server'))
import wire, messages as M   # noqa: E402  (reference implementation)

TOKEN = bytes(range(32))
NAMES = ['PcFirstMessage', 'PqSyncTick', 'PrSyncTick', 'PqSyncDateTime', 'PrSyncDateTime', 'PqLogin', 'PrLogin',
         'PqWorldList', 'PrWorldList', 'PqWorldSelect', 'PrWorldSelect', 'PqWorldMoveIn', 'PrWorldMoveIn',
         'PqAuthLogin', 'PrAuthLogin', 'PqChaList', 'PrChaList', 'PqChaSelect', 'PrChaSelect', 'PdChaMoveServer',
         'PuChaEnterServer', 'PdChaMoveZone', 'PuChaMoveZoneAck', 'PqChaOut', 'PrChaOut', 'A', '\u00e9']
VINTS = [0, 1, 31, 32, -1, -32, -33, 8191, 8192, 2097151, 2097152, -2097152, 2147483647, -2147483648]

out = {
    'source': 'python reference: tools/local_server/wire.py + messages.py',
    'classHash': {n: '%08x' % wire.class_hash(n) for n in NAMES},
    'messages': {
        'pcFirstMessage_209': M.pc_first_message(209).hex(),
        'pcFirstMessage_118': M.pc_first_message(118).hex(),
        'prSyncTick_0d46e6fe_635ba5e1': M.pr_sync_tick(0x0d46e6fe, 0x635ba5e1).hex(),
        'prWorldSelectT1_127.0.0.1_3392_token0to31': M.pr_world_select_t1('127.0.0.1', 3392, TOKEN).hex(),
        'pdChaMoveServer_127.0.0.1_3392_token0to31': M.pd_cha_move_server('127.0.0.1', 3392, TOKEN).hex(),
        'frame_prSyncTick': wire.frame(M.pr_sync_tick(1, 2)).hex(),
    },
    'vint': {str(v): M.vint(v).hex() for v in VINTS},
}
dst = os.path.join(HERE, '..', 'src', 'test', 'resources', 'golden', 'python-messages.json')
with open(dst, 'w', encoding='utf-8', newline='\n') as f:
    json.dump(out, f, indent=2, ensure_ascii=True)
    f.write('\n')
print('wrote', os.path.normpath(dst))
