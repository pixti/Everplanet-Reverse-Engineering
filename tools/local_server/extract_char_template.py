"""PrChaSelect template for the server-side character state -> fixtures/T1-char-template.json (char_store.py).

Source: the T1-1 PrChaSelect the server used to replay (fixtures/T1-1.json). Item records are segmented by the
ORIGINAL client reader under Unicorn (extract_t1_inventory.records); the rest is walked by char_store.walk.
Check: serialize_chaselect(template state) == the captured packet, byte for byte.
usage:  python tools/local_server/extract_char_template.py
"""
import hashlib, json, os, sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)


def main():
    import char_store as CS, extract_t1_inventory as EI
    from profile_t1 import ProfileT1
    p = ProfileT1()
    b = p.reply('PrChaSelect')
    lens = [len(bytes.fromhex(r['record_hex'])) for r in EI.records(b)]
    segs, state = CS.build_template(b[4:], lens)
    tpl = dict(source='fixtures/T1-1.json PrChaSelect (T1-20260929-030325), records segmented by the original reader',
               sha256=hashlib.sha256(b).hexdigest(), char_id=p.player_id, segments=segs, state=state)
    json.dump(tpl, open(CS.TEMPLATE, 'w', encoding='utf-8'), indent=1, ensure_ascii=False)
    CS._tpl = None
    rebuilt = CS.serialize_chaselect(CS.template()['segments'], CS.chaselect_state(CS.default_state()))
    assert rebuilt == b, 'round trip differs'
    print('wrote', CS.TEMPLATE, '- round trip IDENTICAL (%d B)' % len(b))
    print({k: v for k, v in state.items() if k != 'records'})


if __name__ == '__main__':
    main()
