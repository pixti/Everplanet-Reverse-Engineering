"""Read-only access to a captured-connection fixture file (e.g. fixtures/T1-1.json made by
extract_t1_fixtures.py).  Protocol-agnostic: it only knows connections, roles, classes and bytes.
"""
import json


class FixtureSet:
    def __init__(self, path):
        d = json.load(open(path, encoding='utf-8'))
        self.path = path
        self.source = d.get('source')
        self.events_sha256 = d.get('events_sha256')
        self.conns = d['connections']

    def conn(self, idx):
        return self.conns[idx]

    def packets(self, idx, cls=None, direction='S2C'):
        return [p for p in self.conns[idx]['packets']
                if (cls is None or p['cls'] == cls) and (direction is None or p['dir'] == direction)]

    def get(self, idx, cls, n=0, direction='S2C'):
        """original bytes of the n-th `cls` packet (direction) on connection idx."""
        ps = self.packets(idx, cls, direction)
        if n >= len(ps):
            raise KeyError('fixture %s: connection c%d has no %s #%d (%s)' % (self.path, idx, cls, n, direction))
        return bytes.fromhex(ps[n]['hex'])

    def c2s_sequence(self, idx):
        """(cls, bytes) of every C2S packet on connection idx, in capture order (for loopback replay)."""
        return [(p['cls'], bytes.fromhex(p['hex'])) for p in self.conns[idx]['packets'] if p['dir'] == 'C2S']
