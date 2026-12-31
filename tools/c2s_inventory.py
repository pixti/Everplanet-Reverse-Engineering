"""C2S (Pq/Pu) class inventory: K exe presence, T1/T2 capture counts, K localhost log counts, ep_server handler.

python tools/c2s_inventory.py  -> analysis/net/c2s-inventory.json + stdout summary
"""
import json, os, re, glob, collections, ast

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
cat = json.load(open(os.path.join(ROOT, 'analysis/net/proto-catalog.json')))
names = sorted(c['name'] for c in cat if c['name'][:2] in ('Pq', 'Pu'))

def exe_names(path):
    data = open(path, 'rb').read()
    found = set()
    for n in names:
        if n.encode() + b'\0' in data or n.encode('utf-16-le') in data:
            found.add(n)
    return found

k_exe = exe_names(os.path.join(ROOT, 'GameClient_DP.exe'))
t1_exe = exe_names(os.path.join(ROOT, 'EverPlanet_Free_Server/GameClient.exe'))

cap = {'T1': collections.Counter(), 'T2': collections.Counter()}
first_seen = {}
for d in sorted(glob.glob(os.path.join(ROOT, 'analysis/net/T[12]-*'))):
    f = os.path.join(d, 'decoded.jsonl')
    if not os.path.exists(f):
        continue
    s = os.path.basename(d)[:2]
    with open(f, encoding='utf-8', errors='replace') as fh:
        for line in fh:
            if '"C2S"' not in line:
                continue
            m = re.search(r'"cls": "([A-Za-z_0-9]+)"', line)
            if m:
                cap[s][m.group(1)] += 1
                first_seen.setdefault((s, m.group(1)), os.path.basename(d))

# K localhost: every request class the server logged (handled ones are logged as "c<id> <- Cls" or similar)
klog = collections.Counter()
for f in glob.glob(os.path.join(ROOT, 'tools/local_server/logs/*')):
    if os.path.isdir(f):
        continue
    with open(f, encoding='utf-8', errors='replace') as fh:
        for line in fh:
            for n in re.findall(r'\b(P[qu][A-Z][A-Za-z_0-9]+)\b', line):
                klog[n] += 1

src = open(os.path.join(ROOT, 'tools/local_server/ep_server.py'), encoding='utf-8').read()
tree = ast.parse(src)
handlers = {}
for node in ast.walk(tree):
    if isinstance(node, ast.FunctionDef) and node.name.startswith('on_P'):
        body_lines = node.end_lineno - node.lineno
        seg = ast.get_source_segment(src, node) or ''
        kind = 'impl'
        if body_lines <= 3 and ('self.reply(' in seg or 'entry_answers' in seg):
            kind = 'fixture'
        elif body_lines <= 3:
            kind = 'stub'
        handlers[node.name[3:]] = {'line': node.lineno, 'lines': body_lines, 'kind': kind}
    elif isinstance(node, ast.Assign):          # on_A = on_B = _no_answer  (T1: no answer)
        for t in node.targets:
            if isinstance(t, ast.Name) and t.id.startswith('on_P'):
                handlers[t.id[3:]] = {'line': node.lineno, 'lines': 0, 'kind': 'no-answer'}
sync = {'PqSyncTick', 'PqSyncDateTime'}

rows = []
for n in names:
    h = handlers.get(n)
    rows.append({
        'name': n, 'k_exe': n in k_exe, 't1_exe': n in t1_exe,
        't1_cap': cap['T1'][n], 't2_cap': cap['T2'][n], 'k_log': klog[n],
        'handler': ('sync' if n in sync else (h['kind'] if h else None)),
        'handler_line': h['line'] if h else None, 'handler_lines': h['lines'] if h else None,
    })
out = os.path.join(ROOT, 'analysis/net/c2s-inventory.json')
json.dump(rows, open(out, 'w', encoding='utf-8'), indent=1, ensure_ascii=False)
print('classes', len(names), 'K exe', len(k_exe), 'T1 exe', len(t1_exe))
print('only K', sorted(k_exe - t1_exe)); print('only T1', sorted(t1_exe - k_exe))
seen = [r for r in rows if r['t1_cap'] or r['t2_cap'] or r['k_log']]
print('observed anywhere', len(seen))
for r in sorted(seen, key=lambda r: (r['handler'] is not None, r['handler'] or '', -r['t1_cap'])):
    print('%-40s T1 %6d T2 %6d Klog %6d  %s' % (r['name'], r['t1_cap'], r['t2_cap'], r['k_log'], r['handler']))
