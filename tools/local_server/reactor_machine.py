"""ReactorTable b7 = a reactor's state machine (K GameDb, decoded 2026-10-05 from 2,861 rows + T1-20261004-013539).

    b7 = [n states, state x n]
    state      = [u flags, name, model, *strings (fx / sound), n triggers, trigger x n]
    trigger    = interact: [flags (1027 / 1038 / 1054 / 5134 ..., NOT 1280), 0, cast ms, kind, text, *strings,
                            n transitions, transition x n]
                 timer:    [1280, 1, ms, n transitions, transition x n]
    transition = [kind, next state name, (kind & 4: [1, n actions, action x n])]
    action     = {'@': 'PiItemGive' | 'PiItemTake' | 'PiItemCheck' | 'PiItemDrop' | 'PiQuestFilter' | 'PiQuestAchieve' |
                         'PiZoneEffect' | 'PiMonsterSpawn' | 'PiMonsterAwake' | 'PiBuffAttach' | ..., 'v': [...]}
    next state 'Death' = the reactor disappears (PcZoRemove + PdReactorRemovedNotify), back after ReactorTable b1 ms.
State index (PdReactorChangeState) = position in b7 order: T1 cow 5010011 Birth 0 / Worked 1, brazier 5010014 Birth 0 /
Ignit 1 / Worked 2 (CONFIRMED by the captured state values).
"""
import json, os

HERE = os.path.dirname(os.path.abspath(__file__))
REACTOR_TABLE = os.path.join(HERE, '..', '..', 'analysis', 'dttb-json', 'ReactorTable.json')
TIMER = 1280


class ParseError(Exception):
    pass


class _R:
    def __init__(self, v):
        self.v, self.p = v, 0

    def peek(self, k=0):
        return self.v[self.p + k] if self.p + k < len(self.v) else None

    def take(self, typ=None):
        if self.p >= len(self.v):
            raise ParseError('end of b7')
        x = self.v[self.p]; self.p += 1
        if typ is not None and not isinstance(x, typ):
            raise ParseError('expected %s at %d, got %r' % (typ.__name__, self.p - 1, x))
        return x

    def strings(self):
        out = []
        while isinstance(self.peek(), str):
            out.append(self.take())
        return out


def _transition(r):
    """[flags][next if 0x01][probability (x / 1,048,576) if 0x02][1, n, actions if 0x04]"""
    f = r.take(int)
    t = dict(kind=f, next=None, prob=None, actions=[])
    if f & 0x01:
        t['next'] = r.take(str)
    if f & 0x02:
        t['prob'] = r.take(int)
    if f & 0x04:
        r.take(int); n = r.take(int)
        t['actions'] = [r.take(dict) for _ in range(n)]
    if f & ~0x07:
        raise ParseError('transition flags 0x%x' % f)
    return t


def _trigger(r):
    """[flags][0x100: 1, ms][0x02: int][0x04: cast ms][0x08: kind, text][0x10: string][0x200: int, signal][0x400: n, transitions]"""
    f = r.take(int)
    t = dict(flags=f, type='timer' if f & 0x100 else ('signal' if f & 0x200 else 'interact'),
             ms=None, cast_ms=None, kind=None, text=None, extra=None, signal=None, transitions=[])
    if f & 0x100:
        r.take(int); t['ms'] = r.take(int)
    if f & 0x03:
        r.take(int)
    if f & 0x01:
        t['shape'] = r.take(int)
    if f & 0x04:
        t['cast_ms'] = r.take(int)
    if f & 0x08:
        t['kind'] = r.take(int); t['text'] = r.take(str)
    if f & 0x10:
        t['extra'] = r.take(str)
    if f & 0x20:
        t['extra2'] = r.take(str)
    if f & 0x40:
        t['extra3'] = r.take(str)
    if f & 0x80:
        t['radius'] = r.take(int)
    if f & 0x200:
        r.take(int); t['signal'] = r.take(str)
    if f & 0x400:
        n = r.take(int)
        t['transitions'] = [_transition(r) for _ in range(n)]
    if f & 0x800:
        t['tail8'] = r.take(int)
    if f & 0x1000:
        t['tail'] = r.take(int)
    if f & ~0x1fff:
        raise ParseError('trigger flags 0x%x' % f)
    return t


def parse(b7):
    """[n states] then per state [flags][name][0x02 model][0x10 int][0x20 fx][0x40 sound][0x400 n triggers, triggers]"""
    r = _R(b7 or [])
    n = r.take(int)
    states = []
    for _ in range(n):
        f = r.take(int); st = dict(flags=f, name=r.take(str), model=None, value=None, fx=None, sound=None, triggers=[])
        if f & 0x02:
            st['model'] = r.take(str)
        if f & 0x04:
            st['anim'] = r.take(str)
        if f & 0x08:
            st['value8'] = r.take(int)
        if f & 0x10:
            st['value'] = r.take(int)
        if f & 0x20:
            st['fx'] = r.take(str)
        if f & 0x40:
            st['sound'] = r.take(str)
        if f & 0x80:
            st['v80'] = r.take(int)
        if f & 0x100:
            st['v100'] = r.take(int)
        if f & 0x400:
            nt = r.take(int)
            st['triggers'] = [_trigger(r) for _ in range(nt)]
        if f & ~0x5ff:
            raise ParseError('state flags 0x%x' % f)
        states.append(st)
    if r.p != len(r.v):
        raise ParseError('%d trailing values' % (len(r.v) - r.p))
    return states


_table = None


def table():
    global _table
    if _table is None:
        _table = {}
        if os.path.exists(REACTOR_TABLE):
            for row in json.load(open(REACTOR_TABLE, encoding='utf-8')):
                try:
                    _table[row['id']] = dict(row=row, states=parse(row.get('b7')), error=None)
                except (ParseError, TypeError) as e:
                    _table[row['id']] = dict(row=row, states=None, error=str(e))
    return _table


def machine(reactor_id):
    t = table().get(reactor_id)
    return t['states'] if t else None


def state_index(states, name):
    return next((i for i, s in enumerate(states) if s['name'] == name), None)


def act_name(a):
    return a.get('@')


if __name__ == '__main__':
    import collections
    t = table()
    ok = [k for k, v in t.items() if v['states'] is not None]
    acts = collections.Counter(act_name(a) for v in t.values() if v['states'] for s in v['states'] for tr in s['triggers']
                               for x in tr['transitions'] for a in x['actions'])
    print('parsed %d / %d; errors %s' % (len(ok), len(t), collections.Counter(v['error'][:30] for v in t.values() if v['error']).most_common(5)))
    print('actions', acts.most_common())
