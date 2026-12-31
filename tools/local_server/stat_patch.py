"""stat_patch.py - test-only value overrides for captured S2C packets (localhost server).

The server replays fixed T1-1 capture bytes. This rewrites a few numeric fields in those bytes before
they are sent, so a tester can raise EXP / marble / move-speed etc. It does NOT change game logic; it
only edits fixed replay bytes for the one replayed character (id 899).

Method = value-match (robust, no struct-offset math): each rule says "the field currently holds VALUE
(size bytes / type); replace it with NEW". The packet is scanned for VALUE and, when the match is
unambiguous (exactly `expect` occurrences, default 1), replaced. Because the replayed character is
fixed, its current on-screen numbers ARE the capture values, so a tester reads a number off the screen
and puts it in the config as `find`.

Known field (decoded, CONFIRMED): accumulated EXP of T1-1 char 899 = 335 (u32) -> archive +0x80.
Marble (money) and move-speed offsets are not known statically; find their current value on screen and
add a rule with that `find` value (move-speed as type 'f32').

Config (tools/local_server/stat_override.json or CLI): {"rules": [
  {"name":"exp",       "find":335,  "size":4, "set":50000000, "classes":["PrChaSelect","PdChangeLevel"]},
  {"name":"marble",    "find":<cur>,"size":4, "set":999999999},
  {"name":"movespeed", "find":<cur>,"type":"f32","set":2.5}
]}  -- a rule with find=None is skipped (not yet located).
"""
import json, os, struct

def _pack(value, size, type_):
    if type_ == 'f32':
        return struct.pack('<f', float(value))
    return int(value).to_bytes(size, 'little', signed=False)

def find_value(blob, value, size=4, type_='int'):
    """all offsets where value (int of `size` bytes, or f32) appears in blob.
    Returns [] if the value does not fit the given size (never raises)."""
    try:
        tgt = struct.pack('<f', float(value)) if type_ == 'f32' else int(value).to_bytes(size, 'little')
    except (OverflowError, ValueError):
        return None                                   # signal "value does not fit `size`"
    n = len(tgt)
    return [i for i in range(len(blob) - n + 1) if blob[i:i+n] == tgt]

def apply(blob, cls, cfg, log=None):
    """Return blob with configured value-match overrides applied for message class `cls`."""
    if not cfg:
        return blob
    out = bytearray(blob)
    for r in cfg.get('rules', []):
        if r.get('find') is None:
            continue
        classes = r.get('classes')
        if classes and cls not in classes:
            continue
        t = r.get('type', 'int')
        size = 4 if t == 'f32' else int(r.get('size', 4))
        name = r.get('name', '?')
        offs = find_value(bytes(out), r['find'], size, t)
        if offs is None:
            if log:
                log('  [stat_patch %s] %s: find=%s does not fit %d bytes - SKIPPED' % (cls, name, r['find'], size))
            continue
        expect = r.get('expect', 1)
        if not offs:
            continue                                   # value not in this packet (normal for most classes)
        try:
            _pack(r['set'], size, t)
        except (OverflowError, ValueError):
            if log:
                log('  [stat_patch %s] %s: set=%s does not fit %d bytes - SKIPPED' % (cls, name, r['set'], size))
            continue
        if expect is not None and len(offs) != expect:
            if log:
                log('  [stat_patch %s] %s: found %d matches for %s (expected %d) - SKIPPED'
                    % (cls, name, len(offs), r['find'], expect))
            continue
        repl = _pack(r['set'], size, t)
        for o in offs:
            out[o:o+size] = repl
        if log:
            log('  [stat_patch %s] %s: %s -> %s at %s' % (cls, name, r['find'], r['set'], offs))
    return bytes(out)

def load_config(path=None, cli=None):
    """merge a JSON file (optional) with CLI overrides (dict of name->{find,set,...})."""
    cfg = {'rules': []}
    if path and os.path.exists(path):
        cfg = json.load(open(path, encoding='utf-8'))
        cfg.setdefault('rules', [])
    if cli:
        byname = {r.get('name'): r for r in cfg['rules']}
        for name, r in cli.items():
            r = dict(r, name=name)
            if name in byname:
                byname[name].update(r)
            else:
                cfg['rules'].append(r)
    return cfg
