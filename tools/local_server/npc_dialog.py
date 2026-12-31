"""NPC dialog state machines (NpcTable b11 + b12 string bag + small Lua scripts), K GameDb. Decoded 2026-10-05 from the
1,164 NpcTable rows and the T1 Gracias (4020090) planet-creation dialog (T1-20261003-201302 t 6444 ~ 6514).

  b11 = [n states, state x n]
  state = [flags][0x01 name][0x02 text][0x08 n choices, (choice flags, 0x01 next state, 0x02 label) x n]
          [0x10 1, n actions, action x n][0x20 Lua 'function npcScript(param) .. end'][0x40 int]
  b12 = [n, (key, text) x n]  - '#sb(key)' in texts / labels
  script API used (43 scripts): isPlanetExists, isQuestActive, getLevel, getItemCountInBag, getJobClass, random,
          npcResAddSelection(ctx, state, label), npcResSay(ctx, text), npcResSetQuery(ctx, '$Cmd', onOk, onFail),
          npcResClearSelection(ctx), questMissionCheck, ...  - interpreted by Script below (if / elseif / else / end)

PdNpcInteractResponse [u32 1][u32 npc][i32 -1][u32 0][u8 1][u8 1][wstr query][wstr text][u32 0][u32 n][wstr label x n]
                      [u8 0][u8 0][u8 1][state name, 9 B zero padded]       (T1 50 / 102 / 338 / 408 / 530 B answers)
C PuNpcInteractSelect [u32 npc][u32 index] -> the index-th selection of the current state -> its next state.
A query ($PlanetCreate) makes the client open a window; its next PuNpcInteractSelect goes to onOk / onFail.
"""
import json, os, re, struct

HERE = os.path.dirname(os.path.abspath(__file__))
NPC_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'NpcTable.json')


class ParseError(Exception):
    pass


def parse(b11):
    v, p = b11 or [], [0]

    def take(t=None):
        if p[0] >= len(v):
            raise ParseError('end')
        x = v[p[0]]; p[0] += 1
        if t is not None and not isinstance(x, t):
            raise ParseError('expected %s at %d got %r' % (t.__name__, p[0] - 1, x))
        return x
    def name():
        x = take()
        if isinstance(x, int):         # numeric state names ('49', hashed ids) come out of the extractor as ints
            return str(x)
        if not isinstance(x, str):
            raise ParseError('expected name at %d got %r' % (p[0] - 1, x))
        return x
    if not v:
        return []
    n = take(int)
    states = []
    for _ in range(n):
        f = take(int)
        st = dict(flags=f, name=None, text='', choices=[], actions=[], script=None, value=None)
        if f & 0x01:
            st['name'] = name()
        if f & 0x02:
            st['text'] = take(str)
        if f & 0x04:
            st['value4'] = take(int)
        if f & 0x08:
            for _ in range(take(int)):
                cf = take(int); c = dict(next=None, label='')
                if cf & 0x01:
                    c['next'] = name()
                if cf & 0x02:
                    c['label'] = take(str)
                for bit, key in ((0x04, 'quest'), (0x08, 'v8'), (0x10, 'item'), (0x20, 'count'), (0x40, 'v40')):
                    if cf & bit:
                        c[key] = take(int)
                if cf & ~0x7f:
                    raise ParseError('choice flags 0x%x' % cf)
                st['choices'].append(c)
        if f & 0x10:
            take(int)
            st['actions'] = [take(dict) for _ in range(take(int))]
        if f & 0x20:
            st['script'] = take(str)
        if f & 0x40:
            st['value'] = take(int)
        if f & ~0x7f:
            raise ParseError('state flags 0x%x' % f)
        states.append(st)
    if p[0] != len(v):
        raise ParseError('%d trailing' % (len(v) - p[0]))
    return states


_table = None


def table():
    global _table
    if _table is None:
        _table = {}
        if os.path.exists(NPC_TABLE):
            for r in json.load(open(NPC_TABLE, encoding='utf-8')):
                try:
                    st, err = parse(r.get('b11')), None
                except (ParseError, TypeError) as e:
                    st, err = None, str(e)
                b12 = r.get('b12') or []
                sb = dict(zip(b12[1::2], b12[2::2])) if b12 else {}
                _table[r['id']] = dict(states=st, error=err, sb=sb, name=r.get('b0'))
    return _table


def state(npc_id, name):
    t = table().get(npc_id)
    return next((s for s in (t or {}).get('states') or [] if s['name'] == name), None)


# ---- Lua subset -------------------------------------------------------------------------------------------------------
class Script:
    """Runs one npcScript body for a context: conditions with the functions below, statements npcRes*."""

    def __init__(self, ctx):
        self.ctx = ctx                     # dict: planet, quests(set), level, items(fn), job, rng, selections, say, query

    def _value(self, expr):
        e = expr.strip()
        m = re.match(r'^(\w+)\s*\((.*)\)$', e)
        c = self.ctx
        if e in ('true', 'false'):
            return e == 'true'
        if re.match(r'^-?\d+$', e):
            return int(e)
        if m:
            fn, args = m.group(1), [a.strip() for a in m.group(2).split(',')]
            if fn == 'isPlanetExists':
                return bool(c.get('planet'))
            if fn == 'isQuestActive':
                return int(args[1]) in c.get('quests', ())
            if fn == 'getLevel':
                return c.get('level', 1)
            if fn == 'getItemCountInBag':
                return c['items'](int(args[1])) if 'items' in c else 0
            if fn == 'getJobClass':
                return c.get('job', 0)
            if fn == 'random':
                lo, hi = (int(args[0]), int(args[1])) if len(args) > 1 else (1, int(args[0]))
                return c['rng'].randint(lo, hi) if 'rng' in c else lo
            c.setdefault('unknown', set()).add(fn)
            return False
        return False

    def cond(self, s):
        s = s.strip()
        if s.startswith('(') and s.endswith(')') and s.count('(') == s.count(')'):
            inner = s[1:-1]
            if inner.count('(') == inner.count(')'):
                s = inner
        for op in (' and ', ' or '):
            if op in s:
                parts = s.split(op)
                vals = [self.cond(x) for x in parts]
                return all(vals) if op == ' and ' else any(vals)
        if s.startswith('not '):
            return not self.cond(s[4:])
        m = re.match(r'^(.*?)\s*(==|~=|>=|<=|>|<)\s*(.*)$', s)
        if m:
            a, op, b = self._value(m.group(1)), m.group(2), self._value(m.group(3))
            return {'==': a == b, '~=': a != b, '>=': a >= b, '<=': a <= b, '>': a > b, '<': a < b}[op]
        return bool(self._value(s))

    def stmt(self, s):
        c = self.ctx
        m = re.match(r'^(\w+)\s*\((.*)\)\s*;?$', s.strip())
        if not m:
            return
        fn = m.group(1)
        args = [a.strip().strip('"') for a in re.findall(r'"[^"]*"|[^,]+', m.group(2))]
        if fn == 'npcResAddSelection' and len(args) >= 3:
            c.setdefault('selections', []).append(dict(next=args[1], label=args[2]))
        elif fn == 'npcResSay' and len(args) >= 2:
            c['say'] = args[1]
        elif fn == 'npcResSetQuery' and len(args) >= 4:
            c['query'] = dict(cmd=args[1], ok=args[2], fail=args[3])
        elif fn == 'npcResClearSelection':
            c['selections'], c['clear'] = [], True
        elif fn == 'npcResHideServiceSelection':
            c['hide_service'] = True
        else:
            c.setdefault('unknown', set()).add(fn)

    def run(self, src):
        lines = [l.strip() for l in src.replace('\r', '').split('\n')]
        lines = [l for l in lines if l and not l.startswith('function') and not l.startswith('--')]
        if lines and lines[-1] == 'end':
            lines = lines[:-1]
        stack = []                         # (taking, done)
        active = lambda: all(t for t, _ in stack)
        for l in lines:
            m = re.match(r'^if\s+(.*)\s+then$', l)
            if m:
                ok = active() and self.cond(m.group(1))
                stack.append((ok, ok)); continue
            m = re.match(r'^elseif\s+(.*)\s+then$', l)
            if m and stack:
                t, done = stack.pop()
                ok = (not done) and all(x for x, _ in stack) and self.cond(m.group(1))
                stack.append((ok, done or ok)); continue
            if l == 'else' and stack:
                t, done = stack.pop()
                stack.append((not done, True)); continue
            if l == 'end' and stack:
                stack.pop(); continue
            if active():
                self.stmt(l)
        return self.ctx


def sb(npc_id, text):
    """'#sb(key)' in a selection LABEL -> the NPC's b12 text. T1: labels arrive resolved (408 B 'MyPlanet' answer: the
    label text, no marker), while npcResSay texts keep the '#sb(..)' marker (102 B 'Create' answer) and the client
    resolves those itself (K 2026-10-05: an unresolved label showed as '!sb(makePlanet)')."""
    m = re.match(r'^#sb\((\w+)\)$', text or '')
    if not m:
        return text
    return (table().get(npc_id) or {}).get('sb', {}).get(m.group(1), text)


def name_field(name):
    b = (name or '').encode('ascii', 'replace')[:8]
    return b + b'\0' * (9 - len(b))


def response(npc_inst, text, labels, state_name, query=''):
    from wire import msg, u8, u32, i32, wstr
    return msg('PdNpcInteractResponse', u32(1), u32(npc_inst), i32(-1), u32(0), u8(1), u8(1), wstr(query), wstr(text),
               u32(0), u32(len(labels)), b''.join(wstr(l) for l in labels), u8(0), u8(0), u8(1), name_field(state_name))


def render(npc_id, st, ctx):
    """state -> (text, selections [(next, label)], query or None) after its script."""
    ctx = dict(ctx, selections=[], say=None, query=None)
    if st.get('script'):
        Script(ctx).run(st['script'])
    sels = [dict(next=c['next'], label=c['label']) for c in st['choices']] if not ctx.get('clear') else []
    sels += ctx['selections']
    text = ctx['say'] or st['text']
    return text, sels, ctx['query'], ctx.get('unknown')


if __name__ == '__main__':
    import collections
    t = table()
    ok = sum(1 for v in t.values() if v['states'] is not None)
    print('parsed %d / %d' % (ok, len(t)), collections.Counter((v['error'] or '')[:25] for v in t.values() if v['error']).most_common(5))
