"""Static protocol catalog: every serializable message class of GameClient.exe (T1).

For each class registered through ClassRegistry::Register (1378 static initializers) whose
name starts with P (network messages / script actions):
  factory() -> default object -> client's own writer.writeObject (0xae2ab0) -> wire bytes
  -> decode back with the client's own readObject (tools/dttb_emu.py run_object)
and record: hash, object size, factory, vtable, read (vt+0xc) / write (vt+0x14) functions,
default wire size, round-trip result and the field skeleton of the default object.

Skeleton tokens: u8/u16/u32/u64 (fixed reads), n (readU32: count or u32), ws (wide string), vint (ReadVarInt 0xadcae0),
b<N> (other raw read), {Class ...} (nested polymorphic object).  Containers are empty in a
default object, so repeated/optional parts are NOT visible here; live captures fill that in.

    python tools/proto_catalog.py      -> analysis/net/proto-catalog.json, analysis/reports/net-messages.md
"""
import json, os, sys, collections
sys.path.insert(0, os.path.dirname(__file__))
import dttb_emu as de

OUTJ = 'analysis/net/proto-catalog.json'
OUTM = 'analysis/reports/net-messages.md'
SIZES = {1: 'u8', 2: 'u16', 4: 'u32', 8: 'u64'}
PREFIX = {'Pq': 'request (C2S, LIKELY)', 'Pr': 'response (S2C, LIKELY)', 'Pd': 'data/notify (S2C, LIKELY)',
          'Pu': 'user action (C2S, LIKELY)', 'Pi': 'script action/condition (in DTTB, CONFIRMED)',
          'Pc': '?', 'Pt': '?', 'Pa': '?', 'Ph': '?', 'Po': '?'}

def skeleton(log):
    out = []
    for _, k, c in log:
        if k == 'c':
            out.append('{%s' % c if c else '}')
        elif k == 'wn':
            out.append('ws')
        elif k == 'ws':
            continue
        elif k == 'n':
            out.append('n')
        elif k == 'v':
            out.append('vint')
        elif k == 'r':
            out.append(SIZES.get(len(c), 'b%d' % len(c)))
    s = ' '.join(out)
    return s.replace('{ ', '{')

def main():
    e = de.DeserEmu()
    rows = []
    for name, ci in sorted(e.classinfo.items()):
        if not name.startswith('P') or not ci['factory']:
            continue
        r = dict(name=name, hash='%08x' % ci['hash'], size=ci['size'], factory='%08x' % ci['factory'])
        try:
            wire = e.serialize_default(name)
            obj_vt = None
            r['wire_len'] = len(wire)
            log, used = e.run_object(wire)
            r['roundtrip'] = 'ok' if used == len(wire) else '%d/%d' % (used, len(wire))
            r['skeleton'] = skeleton(log)
            # vtable of a fresh object -> read/write functions
            e.heap_top = e.heap_base
            obj = e._call(ci['factory'])
            obj_vt = e._u32(obj)
            r['vtable'] = '%08x' % obj_vt
            r['read_fn'] = '%08x' % e._u32(obj_vt + 0xc)
            r['write_fn'] = '%08x' % e._u32(obj_vt + 0x14)
        except Exception as ex:
            r['error'] = str(ex)[:120]
        rows.append(r)
    os.makedirs(os.path.dirname(OUTJ), exist_ok=True)
    json.dump(rows, open(OUTJ, 'w', encoding='utf-8'), indent=1)
    c = collections.Counter(r['name'][:2] for r in rows)
    ok = sum(1 for r in rows if r.get('roundtrip') == 'ok')
    lines = ['# 네트워크 메시지 카탈로그 (정적, T1 GameClient.exe)', '',
             '생성: `python tools/proto_catalog.py` (원본 팩토리 → 원본 writeObject 직렬화 → 원본 readObject 역직렬화 왕복).',
             '와이어 형식: `u32 클래스해시` + 필드 (DTTB와 동일 직렬화기). 해시 = `h*0x1003f+ch & 0x7fffffff` (클래스명 ASCII).',
             '접두사 의미는 이름 관찰 기반 추정 — 방향은 라이브 캡처(`tools/nettrace.py`)로 확정해야 함.', '',
             '왕복 성공: %d / %d' % (ok, len(rows)), '',
             '| 접두사 | 개수 | 추정 의미 |', '|---|---|---|']
    for p, n in c.most_common():
        lines.append('| %s | %d | %s |' % (p, n, PREFIX.get(p, '?')))
    lines += ['', '| class | hash | obj size | default wire | roundtrip | read fn | write fn | default skeleton |',
              '|---|---|---|---|---|---|---|---|']
    for r in rows:
        lines.append('| %s | %s | %s | %s | %s | %s | %s | %s |' % (
            r['name'], r['hash'], r['size'], r.get('wire_len', ''), r.get('roundtrip', r.get('error', '')),
            r.get('read_fn', ''), r.get('write_fn', ''), (r.get('skeleton') or '').replace('|', '/')[:160]))
    open(OUTM, 'w', encoding='utf-8').write('\n'.join(lines) + '\n')
    print('%d classes, %d round-trip ok -> %s, %s' % (len(rows), ok, OUTJ, OUTM))
    for r in rows:
        if r.get('roundtrip') != 'ok':
            print('  not ok:', r['name'], r.get('roundtrip') or r.get('error'))

if __name__ == '__main__':
    main()
