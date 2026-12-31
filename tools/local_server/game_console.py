"""GameConsole - developer GUI of the localhost EverPlanet server (TEST ONLY).

python tools/local_server/game_console.py [--port 3399] [--csv devdata/csv]

Left menu + right work area: search -> filter -> table -> details of the selection -> action buttons.
Data   : devdata/csv/*.csv made by tools/export_data_csv.py (button '데이터 다시 생성' re-runs it).
Actions: the server's admin channel (admin_server.py, 127.0.0.1:3399) -> admin_service.GameAdmin = the SAME functions
         the old '!' chat commands called (removed 2026-10-06; in-game '!콘솔' opens this window). Server answers
         show in the log box (no longer in the game chat).
Live   : '위치 · 지역' page + left panel, polled every 0.5 s (admin op 'live'): map, X/Y/Z, reported regions.
Status words (never upgraded by the GUI): 구현됨 / 부분 구현 / 미구현 / 데이터만 / UNKNOWN, plus 'K 실기 확인/미확인'.
"""
import argparse, csv, json, os, socket, subprocess, sys, threading, time
import tkinter as tk
from tkinter import ttk, messagebox

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.normpath(os.path.join(HERE, '..', '..'))
FONT = ('Malgun Gothic', 10)
MAX_ROWS = 800                      # rows shown at once (narrow the search for more)

MENU = ['위치 · 지역', '맵 이동', '던전 이동', '몬스터 만들기', '아이템 만들기', '끼인 위치', '직업 변경', '마이 플래닛',
        '전투 시뮬', '이벤트', '데이터/패킷', 'ETC']


# ---- admin channel client ------------------------------------------------------------------------------------------
class Admin:
    def __init__(self, port):
        self.port = port

    def call(self, op, **args):
        try:
            with socket.create_connection(('127.0.0.1', self.port), timeout=6) as s:
                s.sendall((json.dumps(dict(op=op, args=args), ensure_ascii=False) + '\n').encode('utf-8'))
                buf = b''
                while not buf.endswith(b'\n'):
                    chunk = s.recv(65536)
                    if not chunk:
                        break
                    buf += chunk
            return json.loads(buf.decode('utf-8'))
        except (OSError, ValueError) as e:
            return dict(ok=False, error='서버 연결 실패 (%s) - ep_server 실행 / --admin-port %d 확인' % (e, self.port))


def load_csv(csv_dir, name):
    p = os.path.join(csv_dir, name)
    if not os.path.exists(p):
        return []
    with open(p, encoding='utf-8-sig') as f:
        return list(csv.DictReader(f))


# ---- reusable table page -------------------------------------------------------------------------------------------
class Table(ttk.Frame):
    """search box + optional filter + sortable Treeview (MAX_ROWS shown) + selection callback."""

    def __init__(self, master, columns, rows, search_keys, on_select=None, height=14, filters=None, filter_key=None):
        super().__init__(master)
        self.columns, self.rows, self.search_keys = columns, rows, search_keys
        self.on_select, self.filter_key = on_select, filter_key
        self.filter = tk.StringVar(value='전체')
        top = ttk.Frame(self); top.pack(fill='x')
        ttk.Label(top, text='검색:').pack(side='left')
        self.q = tk.StringVar()
        e = ttk.Entry(top, textvariable=self.q, width=36); e.pack(side='left', padx=4)
        e.bind('<Return>', lambda _e: self.refresh())
        ttk.Button(top, text='🔍', width=3, command=self.refresh).pack(side='left')
        if filters:
            ttk.Label(top, text='  분류:').pack(side='left')
            cb = ttk.Combobox(top, textvariable=self.filter, values=['전체'] + filters, state='readonly', width=16)
            cb.pack(side='left'); cb.bind('<<ComboboxSelected>>', lambda _e: self.refresh())
        self.info = ttk.Label(top, text=''); self.info.pack(side='right')
        box = ttk.Frame(self); box.pack(fill='both', expand=True, pady=4)
        self.tv = ttk.Treeview(box, columns=[c[0] for c in columns], show='headings', height=height)
        for key, title, width in columns:
            self.tv.heading(key, text=title, command=lambda k=key: self.sort(k))
            self.tv.column(key, width=width, anchor='w', stretch=True)
        sb = ttk.Scrollbar(box, orient='vertical', command=self.tv.yview)
        self.tv.configure(yscrollcommand=sb.set)
        self.tv.pack(side='left', fill='both', expand=True); sb.pack(side='right', fill='y')
        self.tv.bind('<<TreeviewSelect>>', self._sel)
        self.view, self.sort_key, self.sort_rev = [], None, False
        self.refresh()

    def set_filter(self, value):
        self.filter.set(value); self.refresh()

    def matches(self, r):
        f = self.filter.get()
        if f != '전체' and self.filter_key and r.get(self.filter_key, '') != f:
            return False
        q = self.q.get().strip().lower()
        if not q:
            return True
        return all(any(t in str(r.get(k, '')).lower() for k in self.search_keys) for t in q.split())

    def refresh(self):
        self.view = [r for r in self.rows if self.matches(r)]
        if self.sort_key:
            def k(r):
                v = r.get(self.sort_key, '')
                try:
                    return (0, float(v), '')
                except ValueError:
                    return (1, 0, str(v))
            self.view.sort(key=k, reverse=self.sort_rev)
        self.tv.delete(*self.tv.get_children())
        for i, r in enumerate(self.view[:MAX_ROWS]):
            self.tv.insert('', 'end', iid=str(i), values=[r.get(c[0], '') for c in self.columns])
        more = len(self.view) - MAX_ROWS
        self.info.config(text='%d개%s' % (len(self.view), ' (앞 %d개 표시 - 검색어를 좁히세요)' % MAX_ROWS if more > 0 else ''))

    def sort(self, key):
        self.sort_rev = not self.sort_rev if self.sort_key == key else False
        self.sort_key = key
        self.refresh()

    def selected(self):
        s = self.tv.selection()
        return self.view[int(s[0])] if s else None

    def _sel(self, _e):
        if self.on_select:
            self.on_select(self.selected())


def detail(master, height=7):
    t = tk.Text(master, height=height, font=FONT, wrap='word', relief='solid', borderwidth=1)
    t.configure(state='disabled')
    return t


def show(text_widget, lines):
    text_widget.configure(state='normal'); text_widget.delete('1.0', 'end')
    text_widget.insert('end', '\n'.join(lines)); text_widget.configure(state='disabled')


# ---- the console ---------------------------------------------------------------------------------------------------
class Console(tk.Tk):
    def __init__(self, port, csv_dir):
        super().__init__()
        self.title('GameConsole - EverPlanet localhost (TEST ONLY)')
        self.geometry('1180x820')
        self.option_add('*Font', FONT)
        st = ttk.Style(self)
        try:
            st.theme_use('clam')
        except tk.TclError:
            pass
        st.configure('Treeview', rowheight=22, font=FONT); st.configure('Treeview.Heading', font=('Malgun Gothic', 10, 'bold'))
        st.configure('Menu.TButton', anchor='w', padding=(10, 6)); st.configure('Off.TButton', foreground='#888')
        self.admin, self.csv_dir = Admin(port), csv_dir
        self.data = {}
        self.load_data()
        left = ttk.Frame(self, padding=6); left.pack(side='left', fill='y')
        self.body = ttk.Frame(self, padding=8); self.body.pack(side='left', fill='both', expand=True)
        self.menu_buttons = {}
        for m in MENU:
            b = ttk.Button(left, text=m, style='Menu.TButton', width=16, command=lambda m=m: self.open(m))
            b.pack(fill='x', pady=1); self.menu_buttons[m] = b
        ttk.Separator(left).pack(fill='x', pady=8)
        self.online = ttk.Label(left, text='서버: 확인 중', foreground='#888'); self.online.pack(anchor='w')
        self.where = ttk.Label(left, text='', wraplength=150); self.where.pack(anchor='w', pady=4)
        self.live_lbl = ttk.Label(left, text='', wraplength=160, font=('Consolas', 9), justify='left')
        self.live_lbl.pack(anchor='w', pady=2)
        self.lv = None                       # widgets of the '위치 · 지역' page (built on first open)
        ttk.Button(left, text='데이터 다시 생성', command=self.regen).pack(fill='x', pady=(20, 2))
        ttk.Label(left, text='로그 (서버 응답)').pack(anchor='w', pady=(14, 0))
        self.log = tk.Text(left, width=24, height=18, font=('Malgun Gothic', 9), wrap='word')
        self.log.pack(fill='both', expand=True)
        self.pages = {}
        self.open(MENU[0])
        self.after(300, self.ping)
        self.after(500, self.live_poll)

    # data / admin helpers
    def load_data(self):
        for n in ('maps', 'dungeons', 'items', 'monsters', 'npcs', 'skills', 'quests', 'buffs', 'titles', 'achievements',
                  'reactors', 'portals', 'jobs', 'events', 'professions'):
            self.data[n] = load_csv(self.csv_dir, n + '.csv')
        self.data['requests'] = load_csv(os.path.join(self.csv_dir, 'network'), 'request_audit.csv')
        self.data['responses'] = load_csv(os.path.join(self.csv_dir, 'network'), 'response_packets.csv')
        if not self.data['maps']:
            messagebox.showwarning('GameConsole', 'devdata/csv 가 없습니다. "데이터 다시 생성" 을 누르세요 '
                                   '(python tools/export_data_csv.py).')

    def regen(self):
        def run():
            self.say('CSV 생성 중 ...')
            r = subprocess.run([sys.executable, os.path.join(ROOT, 'tools', 'export_data_csv.py'), '--out', self.csv_dir],
                               capture_output=True, text=True, encoding='utf-8', errors='replace')
            self.after(0, lambda: (self.load_data(), self.pages.clear(), self.open(self.current),
                                   self.say('CSV 생성 %s' % ('완료' if r.returncode == 0 else '실패: ' + r.stderr[-300:]))))
        threading.Thread(target=run, daemon=True).start()

    def say(self, line):
        self.log.insert('end', time.strftime('%H:%M:%S ') + line + '\n'); self.log.see('end')

    def run(self, op, done=None, **args):
        """call the admin channel in a thread; log '[서버]' lines; done(resp) on the UI thread."""
        def work():
            resp = self.admin.call(op, **args)
            def ui():
                if resp.get('ok'):
                    for l in resp.get('lines') or []:
                        self.say(l)
                    if not resp.get('lines') and op not in ('status', 'ping', 'log_tail', 'combat_sim'):
                        self.say('%s 완료' % op)
                else:
                    self.say('실패: %s' % resp.get('error'))
                if done:
                    done(resp)
            self.after(0, ui)
        threading.Thread(target=work, daemon=True).start()

    def ping(self):
        def done(resp):
            if resp.get('ok'):
                d = resp['data']
                self.online.config(text='서버: ● ONLINE' + ('' if d.get('game_connected') else ' (게임 접속 없음)'),
                                   foreground='#0a0' if d.get('game_connected') else '#c80')
                self.where.config(text='맵 %s\nuncaptured-maps %s' % (d.get('map'), 'ON' if d.get('uncaptured_maps') else 'off'))
                self.server_info = d
            else:
                self.online.config(text='서버: ● OFFLINE', foreground='#c00'); self.where.config(text='')
            self.after(3000, self.ping)
        def work():
            resp = self.admin.call('ping')
            self.after(0, lambda: done(resp))
        threading.Thread(target=work, daemon=True).start()

    def live_poll(self):
        """every 0.5 s: admin op 'live' -> left panel + the '위치 · 지역' page."""
        def work():
            resp = self.admin.call('live')
            self.after(0, lambda: self.live_show(resp))
        threading.Thread(target=work, daemon=True).start()

    def live_show(self, resp):
        try:
            if not resp.get('ok'):
                self.live_lbl.config(text='')
                if self.lv:
                    self.lv['pos'].config(text='게임 접속 없음')
                return
            d = self.live = resp['data']
            xyz = '-' if d['x'] is None else '%.2f, %.2f, %.2f' % (d['x'], d['y'], d['z'])
            ins = ', '.join(str(r['region']) for r in d['inside']) or '없음'
            self.live_lbl.config(text='X, Y, Z\n%s\n지역 %s' % (xyz, ins))
            if self.lv:
                self.live_page_update(d, xyz)
        finally:
            self.after(500, self.live_poll)

    def open(self, name):
        self.current = name
        for m, b in self.menu_buttons.items():
            b.configure(text=('▶ ' if m == name else '') + m)
        for w in self.body.winfo_children():
            w.pack_forget()
        if name not in self.pages:
            f = ttk.Frame(self.body)
            getattr(self, 'page_' + {'위치 · 지역': 'live', '맵 이동': 'maps', '던전 이동': 'dungeons', '몬스터 만들기': 'monsters',
                                     '아이템 만들기': 'items', '끼인 위치': 'stuck', '직업 변경': 'jobs',
                                     '마이 플래닛': 'planet', '전투 시뮬': 'combat', '이벤트': 'events',
                                     '데이터/패킷': 'search', 'ETC': 'etc'}[name])(f)
            self.pages[name] = f
        self.pages[name].pack(fill='both', expand=True)

    def header(self, f, title, note=''):
        ttk.Label(f, text=title, font=('Malgun Gothic', 14, 'bold')).pack(anchor='w')
        if note:
            ttk.Label(f, text=note, foreground='#666', wraplength=900).pack(anchor='w', pady=(0, 6))

    def hpmp_panel(self, master):
        """HP / MP test controls (potion tests): set values, % of max (live panel max), damage, full heal."""
        box = ttk.LabelFrame(master, text='HP / MP 조절 (포션 테스트용, 서버 HP/MP 를 바꾸고 클라에 HP/MP 패킷 전송)', padding=6)
        hv, mv, dv = tk.StringVar(), tk.StringVar(), tk.StringVar(value='100')
        def pct(stat, p):
            d = getattr(self, 'live', None)
            mx = d and d.get('max_hp' if stat == 'hp' else 'max_mp')
            if not mx:
                return self.say('최대치를 아직 모릅니다 (게임 접속 후 잠시 뒤)')
            v = int(mx * p / 100)
            self.run('set_hp_mp', **({'hp': max(1, v)} if stat == 'hp' else {'mp': v}))
        def num(v):
            v = v.get().strip().replace(',', '')
            return int(v) if v.lstrip('-').isdigit() else None
        r1 = ttk.Frame(box); r1.pack(fill='x')
        ttk.Label(r1, text='HP').pack(side='left'); ttk.Entry(r1, textvariable=hv, width=8).pack(side='left', padx=2)
        ttk.Label(r1, text='MP').pack(side='left'); ttk.Entry(r1, textvariable=mv, width=8).pack(side='left', padx=2)
        ttk.Button(r1, text='값으로 설정', command=lambda: self.run('set_hp_mp', hp=num(hv), mp=num(mv))).pack(side='left', padx=4)
        ttk.Label(r1, text='   피해').pack(side='left'); ttk.Entry(r1, textvariable=dv, width=7).pack(side='left', padx=2)
        ttk.Button(r1, text='HP 피해 주기', command=lambda: self.run('damage', n=num(dv) or 0)).pack(side='left', padx=2)
        ttk.Button(r1, text='전체 회복', command=lambda: self.run('heal')).pack(side='left', padx=8)
        r2 = ttk.Frame(box); r2.pack(fill='x', pady=(4, 0))
        for lab, st, p in (('HP 10%', 'hp', 10), ('HP 30%', 'hp', 30), ('HP 50%', 'hp', 50),
                           ('MP 0', 'mp', 0), ('MP 10%', 'mp', 10), ('MP 30%', 'mp', 30), ('MP 50%', 'mp', 50)):
            ttk.Button(r2, text=lab, width=8, command=lambda st=st, p=p: pct(st, p)).pack(side='left', padx=1)
        return box

    # ---- 위치 · 지역 (live) ----------------------------------------------------------------------------------------
    def page_live(self, f):
        self.header(f, '위치 · 지역 (실시간 0.5초)',
                    '좌표 = 클라가 보낸 마지막 위치 (PuChaPosNotify, 월드 단위). 지역 = 클라가 보고한 지역 (PuChaEsNotify) - '
                    '진입 판정은 클라가 맵 파일 원 (MoRegion 중심·반경) 으로 함. 거리 = 원 중심까지 2D 거리 (참고용).')
        lv = {}
        top = ttk.Frame(f); top.pack(fill='x', pady=4)
        lv['pos'] = ttk.Label(top, text='-', font=('Consolas', 18, 'bold')); lv['pos'].pack(side='left')
        def copy():
            d = getattr(self, 'live', None)
            if d and d.get('x') is not None:
                self.clipboard_clear(); self.clipboard_append('%.2f %.2f %.2f' % (d['x'], d['y'], d['z']))
                self.say('좌표 복사: %.2f %.2f %.2f' % (d['x'], d['y'], d['z']))
        ttk.Button(top, text='좌표 복사', command=copy).pack(side='left', padx=10)
        lv['map'] = ttk.Label(f, text='', font=FONT); lv['map'].pack(anchor='w')
        self.hpmp_panel(f).pack(fill='x', pady=4)
        cur = ttk.LabelFrame(f, text='지금 들어가 있는 지역 (클라 보고)', padding=4); cur.pack(fill='x', pady=4)
        lv['in'] = detail(cur, 3); lv['in'].pack(fill='x')
        lst = ttk.LabelFrame(f, text='이 맵의 지역 (맵 파일 MoRegion) - 선택하면 중심 좌표가 아래 칸에 들어감', padding=4)
        lst.pack(fill='both', expand=True, pady=4)
        cols = [('region', '지역 ID', 80), ('name', '이름', 170), ('inside', '안', 40), ('dist', '거리', 60), ('radius', '반경', 55),
                ('center', '중심 X, Y, Z', 170), ('space', 'EventSpace', 230), ('buff', '버프 · 효과', 260)]
        box = ttk.Frame(lst); box.pack(fill='both', expand=True)
        tv = ttk.Treeview(box, columns=[c[0] for c in cols], show='headings', height=10)
        for k, t, w in cols:
            tv.heading(k, text=t); tv.column(k, width=w, anchor='w', stretch=True)
        sb = ttk.Scrollbar(box, orient='vertical', command=tv.yview); tv.configure(yscrollcommand=sb.set)
        tv.pack(side='left', fill='both', expand=True); sb.pack(side='right', fill='y')
        tv.tag_configure('in', background='#ffe0e0'); tv.tag_configure('fx', foreground='#a00')
        lv['tv'], lv['rows'], lv['map_id'] = tv, [], None
        act = ttk.Frame(f); act.pack(fill='x', pady=4)
        xyz = [tk.StringVar() for _ in range(3)]
        for lab, v in zip('XYZ', xyz):
            ttk.Label(act, text=lab).pack(side='left'); ttk.Entry(act, textvariable=v, width=9).pack(side='left', padx=2)
        def fill_here():
            d = getattr(self, 'live', None)
            if d and d.get('x') is not None:
                for v, k in zip(xyz, 'xyz'):
                    v.set('%.2f' % d[k])
        def sel_row():
            s = tv.selection()
            return lv['rows'][int(s[0])] if s else None
        def on_sel(_e):
            r = sel_row()
            if r:
                xyz[0].set('%.2f' % r['pos'][0]); xyz[1].set('%.2f' % r['pos'][1]); xyz[2].set('')
        tv.bind('<<TreeviewSelect>>', on_sel)
        def go(x, y, z=''):
            d = getattr(self, 'live', None)
            if not d or d.get('map') is None:
                return self.say('게임 접속 / 맵 없음')
            if not str(d['map']).isdigit():
                return self.say('이 맵 (%s) 은 좌표 이동 불가' % d['map'])
            self.run('warp', map=int(d['map']), x=x, y=y, z=z or 0)
        def go_entry():
            if not xyz[0].get() or not xyz[1].get():
                return self.say('X / Y 를 입력하세요 (월드 좌표, Z 비우면 0)')
            go(xyz[0].get(), xyz[1].get(), xyz[2].get())
        def go_out():
            r = sel_row()
            if not r:
                return self.say('지역을 선택하세요')
            go('%.2f' % (r['pos'][0] + r['radius'] + 2.0), '%.2f' % r['pos'][1])
        ttk.Button(act, text='현재 위치 넣기', command=fill_here).pack(side='left', padx=4)
        ttk.Button(act, text='좌표로 이동 (현재 맵)', command=go_entry).pack(side='left', padx=4)
        ttk.Button(act, text='선택 지역 바로 밖으로 (반경+2)', command=go_out).pack(side='left', padx=4)
        ttk.Label(f, text='좌표 이동 = 맵 이동과 같은 서버 함수 (PdChaMoveZone 재진입). 재진입하면 지역 상태는 초기화되고, '
                          '클라가 새 위치에서 다시 지역을 보고합니다. 다른 맵은 [맵 이동] 메뉴의 좌표 지정 이동.',
                  foreground='#666', wraplength=900).pack(anchor='w')
        self.lv = lv
        if getattr(self, 'live', None):
            d = self.live
            self.live_page_update(d, '-' if d['x'] is None else '%.2f, %.2f, %.2f' % (d['x'], d['y'], d['z']))

    @staticmethod
    def _buff_text(info):
        out = []
        for b in info.get('buffs') or []:
            t = b.get('tick')
            out.append('%s %s%s' % (b['buff'], b.get('name') or '',
                                    ' (%s %+d / %.1f초)' % (t['stat'].upper(), t['per_tick'], t['tick_ms'] / 1000.0) if t else ''))
        return ', '.join(out)

    def live_page_update(self, d, xyz):
        lv = self.lv
        lv['pos'].config(text='X, Y, Z  =  %s' % xyz)
        bl = ', '.join('%s#%s%s' % (b['buff'], b['serial'], ' (지역 %s)' % b['region'] if b.get('region') else '') for b in d['buffs'])
        lv['map'].config(text='맵 %s %s   HP %s / %s   MP %s / %s%s   버프 %s' % (
            d['map'], d['map_name'] or '', d['hp'], d['max_hp'], d['mp'], d['max_mp'], '   [사망]' if d['death'] else '', bl or '없음'))
        show(lv['in'], ['%s  %s   EventSpace %s %s   %s' % (r['region'], r['name'] or '', r['space'] or '-', r['space_name'] or '',
                                                           self._buff_text(r) or '(버프 없음)') for r in d['inside']] or ['없음'])
        tv = lv['tv']
        if lv['map_id'] != d['map'] or len(lv['rows']) != len(d['regions']):
            lv['map_id'], lv['rows'] = d['map'], list(d['regions'])
            tv.delete(*tv.get_children())
            for i in range(len(lv['rows'])):
                tv.insert('', 'end', iid=str(i))
        for i, r in enumerate(d['regions']):
            lv['rows'][i] = r
            vals = dict(region=r['region'], name=r['name'] or '', inside='●' if r['inside'] else '',
                        dist='' if r['dist'] is None else '%.1f' % r['dist'], radius='%.2f' % r['radius'],
                        center='%.2f, %.2f, %.2f' % tuple(r['pos']),
                        space='%s %s' % (r['space'], r['space_name'] or '') if r['space'] else '-',
                        buff=self._buff_text(r) or ('%s / %s' % ('+'.join(r['enter']) or '-', '+'.join(r['leave']) or '-') if r['space'] else ''))
            tv.item(str(i), values=[vals[c] for c in tv['columns']],
                    tags=('in',) if r['inside'] else (('fx',) if r['buffs'] else ()))

    # ---- 맵 이동 -------------------------------------------------------------------------------------------------
    def page_maps(self, f):
        self.header(f, '맵 이동', '서버 맵 이동 함수 (GameAdmin.warp). 캡처 없는 맵은 서버를 --uncaptured-maps 로 실행해야 합니다.')
        rows = [r for r in self.data['maps'] if r['key'][:1] == 'n']
        for r in rows:
            r['code_key'] = '%s / %s' % (r['code'], r['key'])
        regions = []
        for r in rows:
            if r['region'] not in regions:
                regions.append(r['region'])
        rb = ttk.Frame(f); rb.pack(fill='x', pady=4)
        ttk.Label(rb, text='지역').pack(side='left')
        tab = Table(f, [('code_key', '코드', 120), ('map_id', 'ID', 70), ('name_kr', '이름', 180), ('kind', '종류', 60),
                        ('level_range', '레벨', 60), ('server_move', '상태', 230)],
                    rows, ['code_key', 'map_id', 'name_kr', 'name_en_t1', 'region', 'key', 'path'],
                    filter_key='region', height=13)
        for g in regions + ['전체']:
            ttk.Button(rb, text=g, command=lambda g=g: tab.set_filter(g)).pack(side='left', padx=1)
        tab.pack(fill='both', expand=True)
        d = detail(f, 6); d.pack(fill='x', pady=4)
        act = ttk.Frame(f); act.pack(fill='x')
        xyz = [tk.StringVar() for _ in range(3)]
        def sel(r):
            if r:
                show(d, ['%s  (%s)' % (r['name_kr'], r['region']), 'Map ID : %s   Key : %s   Code : %s   파일 : %s' % (
                    r['map_id'], r['key'], r['code'], r['path']), '종류 : %s   레벨 : %s   마을 부활 : %s   지도 : %s' % (
                    r['kind'], r['level_range'], r['rebirth_map'], r['open_map_type']),
                    'NPC %s · 몬스터 지점 %s · 포탈 %s · 리액터 %s   T1 방문 %s' % (r['npcs'], r['monster_points'], r['portals'],
                                                                         r['reactors'], r['t1_visits']),
                    '상태 : %s   증거 : %s   출처 : %s' % (r['server_move'], r['evidence'], r['source'])])
        tab.on_select = sel
        def go(with_pos):
            r = tab.selected()
            if not r or not r['map_id']:
                return self.say('맵을 선택하세요 (ID 없는 맵은 이동 불가)')
            a = dict(map=int(r['map_id']))
            if with_pos:
                if not xyz[0].get() or not xyz[1].get():
                    return self.say('X / Y 를 입력하세요 (월드 좌표)')
                a.update(x=xyz[0].get(), y=xyz[1].get(), z=xyz[2].get() or 0)
            self.run('warp', **a)
        ttk.Button(act, text='이동', command=lambda: go(False)).pack(side='left', padx=4)
        for lab, v in zip('XYZ', xyz):
            ttk.Label(act, text=lab).pack(side='left'); ttk.Entry(act, textvariable=v, width=8).pack(side='left', padx=2)
        ttk.Button(act, text='좌표 지정 이동', command=lambda: go(True)).pack(side='left', padx=4)

    # ---- 던전 이동 -----------------------------------------------------------------------------------------------
    def page_dungeons(self, f):
        self.header(f, '던전 이동', '입장 = 포탈 입장과 같은 서버 함수 (Conn._dungeon_enter). 상태는 구현 정도를 그대로 표시합니다.')
        rows = list(self.data['dungeons'])
        for r in self.data['maps']:
            if r['kind'] in ('이벤트맵', '아레나'):
                rows.append(dict(group_no='', group=r['key'], name_kr='%s (%s)' % (r['name_kr'], r['region']), first_map_id='',
                                 first_map_hex='', maps='1', rule_table='', layers='', status=r['server_move'],
                                 evidence=r['evidence'], source=r['source'], map_keys=r['key']))
        tab = Table(f, [('group', '그룹', 90), ('name_kr', '이름', 220), ('first_map_hex', '맵', 90), ('maps', '맵 수', 50),
                        ('rule_table', '규칙표', 110), ('status', '상태', 330)], rows,
                    ['group', 'name_kr', 'first_map_id', 'first_map_hex', 'map_keys', 'status'], height=16,
                    filters=sorted({r['status'] for r in rows}), filter_key='status')
        tab.pack(fill='both', expand=True)
        d = detail(f, 5); d.pack(fill='x', pady=4)
        tab.on_select = lambda r: r and show(d, ['%s %s' % (r['group'], r['name_kr']), '맵: %s' % r['map_keys'],
                                                 '첫 맵 ID %s (%s)  층 %s' % (r['first_map_id'], r['first_map_hex'], r['layers']),
                                                 '상태 : %s   증거 : %s' % (r['status'], r['evidence'])])
        def go():
            r = tab.selected()
            if not r or not r['group_no']:
                return self.say('입장 가능한 던전(i 그룹)을 선택하세요 - 이벤트맵/아레나는 미구현')
            self.run('dungeon_enter', group=int(r['group_no']))
        ttk.Button(f, text='입장', command=go).pack(anchor='w')

    # ---- 몬스터 만들기 -------------------------------------------------------------------------------------------
    def page_monsters(self, f):
        self.header(f, '몬스터 만들기', '테스트 생성 (GameAdmin.spawn_monster): 기존 몬스터 등장 패킷·HP 공식·AI 를 재사용, 리스폰 없음. '
                    '실서버에 서버측 생성 명령은 관측되지 않음 (테스트 도구).')
        tab = Table(f, [('monster_id', 'ID', 90), ('name_kr', '이름', 200), ('base_level', 'Lv', 50), ('hp_at_base_level', 'HP', 70),
                        ('preset', '등급/프리셋', 120), ('aggressive', '선공', 120), ('k_spawn_maps', '등장 맵', 220)],
                    self.data['monsters'], ['monster_id', 'name_kr', 'preset'], height=14)
        tab.pack(fill='both', expand=True)
        d = detail(f, 4); d.pack(fill='x', pady=4)
        tab.on_select = lambda r: r and show(d, ['%s %s  기본 레벨 %s  HP %s  걷기 %s / 달리기 %s (월드/초)' % (
            r['monster_id'], r['name_kr'], r['base_level'], r['hp_at_base_level'], r['walk_speed'], r['run_speed']),
            '스킬 %s' % r['skills'], '증거 : %s' % r['evidence']])
        act = ttk.Frame(f); act.pack(fill='x')
        n, lv, x, y = tk.StringVar(value='1'), tk.StringVar(), tk.StringVar(), tk.StringVar()
        for lab, v, w in (('수량', n, 4), ('레벨(빈칸=기본)', lv, 5), ('X', x, 7), ('Y', y, 7)):
            ttk.Label(act, text=lab).pack(side='left'); ttk.Entry(act, textvariable=v, width=w).pack(side='left', padx=3)
        def go(here):
            r = tab.selected()
            if not r:
                return self.say('몬스터를 선택하세요')
            a = dict(id=int(r['monster_id']), count=int(n.get() or 1), level=lv.get() or None)
            if not here:
                if not x.get() or not y.get():
                    return self.say('X / Y 를 입력하세요 (월드 좌표)')
                a.update(x=x.get(), y=y.get())
            self.run('spawn_monster', **a)
        ttk.Button(act, text='현재 위치에 생성', command=lambda: go(True)).pack(side='left', padx=6)
        ttk.Button(act, text='생성 (X/Y)', command=lambda: go(False)).pack(side='left')
        ttk.Button(act, text='가장 가까운 몬스터 어그로', command=lambda: self.run('aggro_nearest')).pack(side='left', padx=12)

    # ---- 아이템 만들기 -------------------------------------------------------------------------------------------
    def page_items(self, f):
        self.header(f, '아이템 만들기', '기존 !아이템 <id> <개수> 와 같은 서버 함수 (GameAdmin.give_item).')
        tab = Table(f, [('item_id', 'ID', 90), ('name_kr', '이름', 230), ('kind', '종류', 60), ('grade', '등급', 70),
                        ('category', '분류', 100), ('usable', '사용', 50), ('max_stack', '최대', 50)],
                    self.data['items'], ['item_id', 'name_kr', 'category', 'item_class'], height=15,
                    filters=['장비', '소비', '재료', '퀘스트', '탈것', '기타'], filter_key='kind')
        tab.pack(fill='both', expand=True)
        sel = ttk.LabelFrame(f, text='선택', padding=6); sel.pack(fill='x', pady=4)
        iid, name, cnt = tk.StringVar(), tk.StringVar(), tk.StringVar(value='1')
        ttk.Label(sel, text='ID').grid(row=0, column=0, sticky='w'); ttk.Entry(sel, textvariable=iid, width=14).grid(row=0, column=1, sticky='w')
        ttk.Label(sel, text='이름').grid(row=1, column=0, sticky='w'); ttk.Label(sel, textvariable=name).grid(row=1, column=1, sticky='w')
        ttk.Label(sel, text='수량').grid(row=2, column=0, sticky='w'); ttk.Entry(sel, textvariable=cnt, width=6).grid(row=2, column=1, sticky='w')
        extra = tk.StringVar(); ttk.Label(sel, textvariable=extra, foreground='#555').grid(row=0, column=2, rowspan=3, padx=20, sticky='w')
        def on(r):
            if r:
                iid.set(r['item_id']); name.set(r['name_kr'])
                extra.set('가방 %s · 사용 스킬 %s · 내구도 %s · 판매 단가 %s%s\n증거: %s' % (
                    r['bag'], r['use_skill'] or '-', r['max_durability'] or '-', r['shop_price_unit'] or '-',
                    (' · 탈것 %s' % r['vehicle_id']) if r['vehicle_id'] else '', r['evidence']))
        tab.on_select = on
        def go():
            try:
                self.run('item', id=int(iid.get()), count=int(cnt.get() or 1))
            except ValueError:
                self.say('ID / 수량은 숫자')
        ttk.Button(sel, text='아이템 생성', command=go).grid(row=3, column=1, sticky='w', pady=4)

    # ---- 끼인 위치 -----------------------------------------------------------------------------------------------
    def page_stuck(self, f):
        self.header(f, '끼인 위치', '현재 맵 안에서 다시 배치 (GameAdmin.unstuck = 맵 이동과 같은 함수). '
                    '원본의 끼임 탈출 요청 PuStuckOut 은 미관측 (서버 응답 UNKNOWN) - 이것은 테스트 대체 기능입니다.')
        pos = ttk.Label(f, text=''); pos.pack(anchor='w', pady=6)
        b = ttk.Frame(f); b.pack(anchor='w')
        ttk.Button(b, text='현재 위치 확인', command=lambda: self.run('position', lambda r: r.get('ok') and pos.config(
            text='맵 %(map)s  (%(x).1f, %(y).1f)' % r['data']))).pack(side='left', padx=2)
        ttk.Button(b, text='맵 입구로', command=lambda: self.run('unstuck', where='entry')).pack(side='left', padx=2)
        ttk.Button(b, text='#start 더미로 (마을 부활 규칙)', command=lambda: self.run('unstuck', where='start')).pack(side='left', padx=2)

    # ---- 직업 변경 -----------------------------------------------------------------------------------------------
    def page_jobs(self, f):
        self.header(f, '직업 변경', '[미구현] 정식 전직: PqChangeJobClass 미관측, PrChangeJobClass 의미 UNKNOWN. '
                    '[미구현] 테스트 강제 변경: 직업 값은 세이브에만 있고 클라로 가는 PrChaSelect 는 캡처 템플릿 값을 그대로 씀 '
                    '(char_store) → 바꿔도 클라에 반영되지 않아 버튼을 막아 둠. 직업 숫자 ID 는 17/18/31 만 관측 (나머지 UNKNOWN).')
        cur = ttk.Label(f, text='현재 직업: (ETC 상태 새로고침)'); cur.pack(anchor='w')
        tab = Table(f, [('job_class', '직업 키', 150), ('name_kr', '이름', 150), ('weapons', '무기', 260),
                        ('job_byte', '직업 ID', 220), ('job_byte_evidence', '증거', 90)], self.data['jobs'],
                    ['job_class', 'name_kr', 'weapons'], height=16)
        tab.pack(fill='both', expand=True)
        b = ttk.Frame(f); b.pack(anchor='w', pady=4)
        ttk.Button(b, text='정식 전직 [미구현]', state='disabled').pack(side='left', padx=2)
        # Java 서버 전용 (op 'job'): 같은 계열은 즉시 PrChangeJobClass, 다른 계열은 캐릭터 선택 후 적용.
        # 직업 번호: 전사 1/5/9 용사/10 기사, 마법사 2/6/11 흑마/12 백마, 궁수 3/7/13 사냥꾼/14 저격수,
        # 도적 4/8/15 의적/16 자객, 뱀파이어 17/18/19/20, 나린 31~36, 에리프 37~42, 아론 43~48, 타니 49~54
        ttk.Label(b, text='  직업 번호').pack(side='left')
        jv = tk.StringVar(value='13'); ttk.Entry(b, textvariable=jv, width=5).pack(side='left', padx=2)
        ttk.Button(b, text='테스트 강제 변경 (Java 서버)', command=lambda: self.run('job', job=int(jv.get() or 0))).pack(side='left', padx=2)
        self.run('status', lambda r: r.get('ok') and cur.config(text='현재 직업 값: %s (L%s)' % (r['data']['job'], r['data']['level'])))

    # ---- 마이 플래닛 ---------------------------------------------------------------------------------------------
    def page_planet(self, f):
        self.header(f, '마이 플래닛', '입장 = 클라의 PuPlanetEnter 와 같은 서버 함수. 나머지는 클라 UI 요청에 서버가 응답하는 구조라 '
                    '여기서는 상태만 보여 줍니다.')
        info = detail(f, 6); info.pack(fill='x', pady=4)
        items = [('마이플래닛 입장', 'planet_enter', '구현 완료 / K 실기 확인 (H 키), GUI 경유는 K 실기 미확인'),
                 ('창고 마블 입금·출금', None, '구현 완료 (클라 금고 UI에서) / K 실기 미확인'),
                 ('창고 아이템 보관·회수', None, '미구현'), ('방문 (다른 플래닛)', None, '미구현 (다른 플레이어 없음)'),
                 ('방명록 읽기·쓰기', None, '구현 완료 / K 실기 확인'), ('랭킹', None, '부분 구현 (빈 목록)'),
                 ('샘물 일일 선물', None, '구현 완료 / K 실기 확인 (리액터)'), ('이슬·별의 축복', None, '부분 구현 (T1 형식, 규칙 일부 UNKNOWN)'),
                 ('가구 배치·플래닛 레벨업', None, '미구현 (PqPlanetFurni* / PqPlanetLevelUp 미관측)')]
        g = ttk.Frame(f); g.pack(fill='x')
        for i, (lab, op, st) in enumerate(items):
            ttk.Button(g, text=lab if op else lab + ' ' + ('[미구현]' if st.startswith('미구현') else '[클라 UI]'),
                       state='normal' if op else 'disabled', width=30,
                       command=(lambda op=op: self.run(op)) if op else None).grid(row=i, column=0, sticky='w', pady=1)
            ttk.Label(g, text=st, foreground='#555').grid(row=i, column=1, sticky='w', padx=8)
        def upd(r):
            if r.get('ok'):
                d = r['data']
                show(info, ['플래닛: %s' % (d.get('planet') or '없음 (그레이시아스 대화로 생성)'), '금고 마블: %s' % d.get('bank_money'),
                            '가방 마블: %s' % d.get('money')])
        ttk.Button(f, text='상태 새로고침', command=lambda: self.run('status', upd)).pack(anchor='w', pady=6)
        fx = ttk.LabelFrame(f, text='샘물 이펙트 테스트 (원본 = 샘물 담기 성공 때 [내 캐릭터][@ShineB]: Halo02 빛 + BlessB 소리)', padding=6)
        fx.pack(fill='x', pady=4)
        fv = tk.StringVar(value='@ShineB')
        ttk.Button(fx, text='샘물 오늘 기록 초기화', command=lambda: self.run('planet_well_reset')).pack(side='left', padx=2)
        ttk.Label(fx, text='   효과').pack(side='left')
        ttk.Combobox(fx, textvariable=fv, width=14, values=('@ShineB', '@ShineBMute', '@smoke', '@cameraShock3',
                                                             '@fireWorkH001', '@effect:Fx/Etc/Halo01::body')).pack(side='left', padx=2)
        ttk.Button(fx, text='내 캐릭터에 보내기', command=lambda: self.run('zone_effect', fx=fv.get(), target='self')).pack(side='left', padx=2)
        ttk.Button(fx, text='엔티티 0 으로 보내기', command=lambda: self.run('zone_effect', fx=fv.get(), target='zero')).pack(side='left', padx=2)
        self.run('status', upd)

    # ---- 전투 시뮬 -----------------------------------------------------------------------------------------------
    def page_combat(self, f):
        self.header(f, '전투 시뮬')
        calc = ttk.LabelFrame(f, text='계산만 (게임 상태 변경 없음): 몬스터 → 플레이어 피해 (피팅 모델, 공식 UNKNOWN)', padding=6)
        calc.pack(fill='x')
        vs = dict(monster=tk.StringVar(value='3010009'), level=tk.StringVar(value='6'), rank=tk.StringVar(value='0'),
                  pdef=tk.StringVar(value='300'), n=tk.StringVar(value='500'))
        for i, (k, lab) in enumerate((('monster', '몬스터 ID'), ('level', '레벨'), ('rank', '등급 0/2/4'), ('pdef', '플레이어 방어'), ('n', '반복'))):
            ttk.Label(calc, text=lab).grid(row=0, column=2 * i); ttk.Entry(calc, textvariable=vs[k], width=10).grid(row=0, column=2 * i + 1, padx=3)
        out = detail(f, 9)
        def sim():
            def done(r):
                if not r.get('ok'):
                    return
                d = r['data']
                if d.get('error'):
                    return show(out, [d['error']])
                show(out, ['몬스터 %s L%s 등급 %s  최대 HP %s  공격 %s' % (d['monster'], d['level'], d['rank'], d['max_hp'], d['attack'])] +
                     ['  스킬 %s  쿨다운 %s ms  회피 %d/%d  피해 최소 %s / 중앙 %s / 최대 %s' % (
                         s['skill'], s['cooldown_ms'], s['dodge'], s['n'], s['min'], s['median'], s['max']) for s in d['skills']] +
                     ['증거: ' + d['evidence']])
            self.run('combat_sim', done, **{k: v.get() for k, v in vs.items()})
        ttk.Button(calc, text='계산', command=sim).grid(row=0, column=10, padx=8)
        out.pack(fill='x', pady=4)
        live = ttk.LabelFrame(f, text='실제 게임 상태 변경 (현재 접속 캐릭터)', padding=6); live.pack(fill='x', pady=6)
        dmg = tk.StringVar(value='100')
        ttk.Label(live, text='피해').pack(side='left'); ttk.Entry(live, textvariable=dmg, width=8).pack(side='left')
        ttk.Button(live, text='피해 주기', command=lambda: self.run('damage', n=int(dmg.get() or 0))).pack(side='left', padx=3)
        ttk.Button(live, text='사망', command=lambda: self.run('die')).pack(side='left', padx=3)
        ttk.Button(live, text='전체 회복', command=lambda: self.run('heal')).pack(side='left', padx=3)
        ttk.Button(live, text='가까운 몬스터 어그로', command=lambda: self.run('aggro_nearest')).pack(side='left', padx=3)
        ttk.Button(live, text='부활 [클라 부활 창에서]', state='disabled').pack(side='left', padx=3)
        self.hpmp_panel(f).pack(fill='x', pady=4)
        ttk.Label(f, text='일반·스킬·범위 공격의 플레이어 → 몬스터 피해는 클라가 계산해 보냄 (공식 UNKNOWN) → 실제 게임에서 공격하세요.',
                  foreground='#666').pack(anchor='w')

    # ---- 이벤트 --------------------------------------------------------------------------------------------------
    def page_events(self, f):
        self.header(f, '이벤트 설정 확인', '데이터 존재 + 미구현 상태를 그대로 보여 줍니다 (서버 구현 0, K 실기 확인 0). 출처: K GameDb @kr.')
        rows = self.data['events']
        tab = Table(f, [('source_table', '테이블', 170), ('event_id', 'ID', 60), ('name', '이름', 240), ('type', '종류', 110),
                        ('period', '기간', 200), ('server_impl', '서버', 60), ('k_client', 'K 실기', 80)],
                    rows, ['name', 'type', 'related_items', 'related_maps', 'notes', 'event_id'], height=16,
                    filters=sorted({r['source_table'] for r in rows}), filter_key='source_table')
        tab.pack(fill='both', expand=True)
        d = detail(f, 6); d.pack(fill='x', pady=4)
        tab.on_select = lambda r: r and show(d, ['%s #%s %s (%s)' % (r['source_table'], r['event_id'], r['name'], r['type']),
                                                 '기간: %s' % r['period'], '관련 아이템: %s' % r['related_items'],
                                                 '관련 맵: %s' % r['related_maps'], '비고: %s' % r['notes'],
                                                 '데이터 %s · 서버 %s · K %s' % (r['data'], r['server_impl'], r['k_client'])])

    # ---- 데이터/패킷 (통합 검색) ---------------------------------------------------------------------------------
    def page_search(self, f):
        self.header(f, '데이터 / 패킷 감사', '통합 검색: ID · 이름 · 코드 · 패킷 이름. 표를 바꾸려면 위 버튼.')
        kinds = [('패킷(요청)', 'requests', [('index', '번호', 50), ('packet_name', '요청 패킷', 230), ('t1_count', 'T1', 50),
                                            ('k_localhost_log', 'K로그', 50), ('handler_kind', '처리', 80),
                                            ('implementation_status', '상태', 200), ('importance', '중요도', 60)],
                  ['packet_name', 'implementation_status', 'notes']),
                 ('패킷(응답)', 'responses', [('index', '번호', 50), ('packet_name', '패킷', 250), ('direction', '방향', 120),
                                            ('t1_count', 'T1', 60), ('t2_count', 'T2', 60), ('status', '상태', 200)],
                  ['packet_name', 'status']),
                 ('맵', 'maps', [('map_id', 'ID', 70), ('key', '키', 90), ('code', '코드', 70), ('name_kr', '이름', 200),
                                ('region', '지역', 110), ('server_move', '상태', 220)], ['map_id', 'key', 'code', 'name_kr', 'name_en_t1', 'region']),
                 ('아이템', 'items', [('item_id', 'ID', 90), ('name_kr', '이름', 240), ('kind', '종류', 60), ('category', '분류', 100),
                                    ('vehicle_id', '탈것', 80)], ['item_id', 'name_kr', 'category', 'vehicle_id']),
                 ('NPC', 'npcs', [('npc_id', 'ID', 90), ('name_kr', '이름', 160), ('title_kr', '직함', 160), ('services', '서비스', 120),
                                  ('k_maps', '맵', 160)], ['npc_id', 'name_kr', 'title_kr', 'k_maps']),
                 ('몬스터', 'monsters', [('monster_id', 'ID', 90), ('name_kr', '이름', 180), ('base_level', 'Lv', 50),
                                       ('hp_at_base_level', 'HP', 70), ('preset', '프리셋', 110), ('k_spawn_maps', '맵', 200)],
                  ['monster_id', 'name_kr', 'preset']),
                 ('스킬', 'skills', [('skill_id', 'ID', 90), ('name_kr', '이름', 200), ('levels', '레벨', 50),
                                    ('result_classes', '결과', 200), ('mp_cost_l1', 'MP', 50)], ['skill_id', 'name_kr', 'result_classes']),
                 ('퀘스트', 'quests', [('quest_id', 'ID', 70), ('title_kr', '제목', 240), ('start_npc_name', '수락 NPC', 130),
                                     ('level', '레벨', 50), ('observed', '관측', 80)], ['quest_id', 'title_kr', 'start_npc_name', 'report_npc_name']),
                 ('버프', 'buffs', [('buff_id', 'ID', 90), ('name', '이름', 200), ('duration_ms', '지속', 80), ('periodic', '주기 효과', 160)],
                  ['buff_id', 'name', 'desc']),
                 ('칭호', 'titles', [('title_id', 'ID', 90), ('name', '이름', 200), ('desc', '설명', 300)], ['title_id', 'name']),
                 ('업적', 'achievements', [('achv_id', 'ID', 90), ('name', '이름', 220), ('condition_types', '조건', 200)], ['achv_id', 'name', 'desc']),
                 ('리액터', 'reactors', [('reactor_id', 'ID', 90), ('name', '이름', 240), ('map_placements', '배치', 60),
                                       ('script_classes', '스크립트', 280)], ['reactor_id', 'name', 'script_classes'])]
        top = ttk.Frame(f); top.pack(fill='x')
        q = tk.StringVar()
        ttk.Label(top, text='통합 검색').pack(side='left')
        e = ttk.Entry(top, textvariable=q, width=30); e.pack(side='left', padx=4)
        res = ttk.Label(top, text='', foreground='#333'); res.pack(side='left', padx=8)
        bar = ttk.Frame(f); bar.pack(fill='x', pady=4)
        holder = ttk.Frame(f); holder.pack(fill='both', expand=True)
        d = detail(f, 7); d.pack(fill='x', pady=4)
        tables = {}
        state = dict(cur=None)
        def show_kind(label):
            for w in holder.winfo_children():
                w.pack_forget()
            if label not in tables:
                _, key, cols, sk = next(k for k in kinds if k[0] == label)
                tables[label] = Table(holder, cols, self.data[key], sk, height=12,
                                      on_select=lambda r: r and show(d, ['%s: %s' % kv for kv in r.items() if kv[1]]))
            t = tables[label]; t.q.set(q.get()); t.refresh(); t.pack(fill='both', expand=True)
            state['cur'] = label
        for label, *_ in kinds:
            ttk.Button(bar, text=label, command=lambda l=label: show_kind(l)).pack(side='left', padx=1)
        def search(_e=None):
            s = q.get().strip().lower()
            if not s:
                return
            counts = []
            for label, key, cols, sk in kinds:
                n = sum(1 for r in self.data[key] if all(any(t in str(r.get(k, '')).lower() for k in sk) for t in s.split()))
                if n:
                    counts.append('%s %d' % (label, n))
            res.config(text='결과: ' + (' · '.join(counts) or '없음'))
            show_kind(state['cur'] or kinds[0][0])
        e.bind('<Return>', search)
        ttk.Button(top, text='🔍', width=3, command=search).pack(side='left')
        btn = ttk.Frame(f); btn.pack(anchor='w')
        def code_loc():
            t = tables.get(state['cur'])
            r = t.selected() if t else None
            if r and r.get('handler_line'):
                show(d, ['%s: tools/local_server/ep_server.py:%s (%s)' % (r['packet_name'], r['handler_line'], r['handler_kind'])])
            elif r and r.get('packet_name'):
                show(d, ['%s: ep_server 에 핸들러 없음' % r['packet_name']])
        def related():
            t = tables.get(state['cur'])
            r = t.selected() if t else None
            if r:
                key = next((v for k, v in r.items() if k.endswith('_id') or k == 'packet_name'), '')
                q.set(str(key)); search()
        def doc():
            p = os.path.join(ROOT, 'analysis', 'world', 'k-client-request-audit.md')
            try:
                os.startfile(p)
            except (OSError, AttributeError):
                self.say(p)
        ttk.Button(btn, text='코드 위치', command=code_loc).pack(side='left', padx=2)
        ttk.Button(btn, text='관련 데이터', command=related).pack(side='left', padx=2)
        ttk.Button(btn, text='분석 문서', command=doc).pack(side='left', padx=2)
        show_kind(kinds[0][0])

    # ---- ETC -----------------------------------------------------------------------------------------------------
    def page_etc(self, f):
        self.header(f, 'ETC / 개발자 도구')
        cols = ttk.Frame(f); cols.pack(fill='both', expand=True)
        left = ttk.Frame(cols); left.pack(side='left', fill='y')
        st = detail(left, 22); st.configure(width=52); st.pack(fill='y')
        def upd(r):
            if not r.get('ok'):
                return show(st, [r.get('error', '')])
            d = r['data']
            show(st, ['%s (id %s)  직업 값 %s' % (d['name'], d['char_id'], d['job']),
                      '레벨       %s' % d['level'], 'EXP        %s / %s' % (format(d['exp'], ','), d['need_exp']),
                      '사용 SP    %s' % d['used_sp'], '마블       %s  (금고 %s)' % (format(d['money'], ','), d['bank_money']),
                      'HP         %s / %s' % (d['hp'], d['max_hp']), 'MP         %s / %s   (최대치 출처: %s)' % (d['mp'], d['max_mp'], d['max_src']),
                      '상태       %s%s' % ('사망' if d['death'] else '생존', ' · 전투 중' if d['combat'] else ''),
                      '', '현재 위치  Map %s %s' % (d['map'], d['map_name'] or ''),
                      '           X %s  Y %s  Z %s  자세 %s' % (d['x'], d['y'], d['z'], d['posture']),
                      '', '버프       %s' % (', '.join('%s(#%s)' % (b['buff'], b['serial']) for b in d['buffs']) or '없음'),
                      '탈것       %s (탑승 %s)' % (d['vehicles'], d['riding']),
                      '여행 거점  %s (남은 %s)' % (d['waypoint'], d['waypoint_uses']),
                      '스킬       %d개   진행 퀘스트 %d · 완료 %d' % (len(d['skills']), len(d['quests']), d['completed_quests']),
                      '인벤토리   %d칸   맵 몬스터 %d' % (len(d['inventory']), d['monsters']),
                      '서버 시간  %s  tick %s' % (d['server_time'], d['server_tick'])])
        b = ttk.Frame(left); b.pack(anchor='w', pady=4)
        ttk.Button(b, text='상태 새로고침', command=lambda: self.run('status', upd)).pack(side='left', padx=1)
        ttk.Button(b, text='회복', command=lambda: self.run('heal')).pack(side='left', padx=1)
        ttk.Button(b, text='저장', command=lambda: self.run('save')).pack(side='left', padx=1)
        ttk.Button(b, text='위치', command=lambda: self.run('position')).pack(side='left', padx=1)
        right = ttk.Frame(cols, padding=(12, 0)); right.pack(side='left', fill='both', expand=True)
        tc = ttk.LabelFrame(right, text='테스트 명령 (같은 서버 함수)', padding=6); tc.pack(fill='x')
        mv, ev = tk.StringVar(value='100000'), tk.StringVar(value='100%')
        ttk.Entry(tc, textvariable=mv, width=10).grid(row=0, column=0)
        ttk.Button(tc, text='마블 추가', command=lambda: self.run('marble', n=int(mv.get().replace(',', '') or 0))).grid(row=0, column=1, padx=3)
        ttk.Entry(tc, textvariable=ev, width=10).grid(row=1, column=0)
        def exp():
            v = ev.get().strip()
            self.run('exp', **(dict(percent=v[:-1]) if v.endswith('%') else dict(amount=v)))
        ttk.Button(tc, text='경험치 추가', command=exp).grid(row=1, column=1, padx=3)
        ttk.Button(tc, text='상태 (HP·내구도)', command=lambda: self.run('state')).grid(row=2, column=1, padx=3, pady=2)
        ttk.Label(tc, text='게임 채팅 명령은 없앴습니다 (2026-10-06). 게임 안에서 !콘솔 = 이 창 열기.', foreground='#555',
                  justify='left').grid(row=3, column=0, columnspan=2, sticky='w', pady=4)
        lg = ttk.LabelFrame(right, text='서버 로그 (마지막 200줄)', padding=4); lg.pack(fill='both', expand=True, pady=6)
        lt = tk.Text(lg, height=14, font=('Consolas', 9), wrap='none'); lt.pack(fill='both', expand=True)
        def logs(r):
            if r.get('ok'):
                lt.delete('1.0', 'end'); lt.insert('end', '\n'.join(r['data'])); lt.see('end')
        ttk.Button(lg, text='로그 새로고침', command=lambda: self.run('log_tail', logs, n=200)).pack(anchor='w')
        self.run('status', upd)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument('--port', type=int, default=3399)
    ap.add_argument('--csv', default=os.path.join(ROOT, 'devdata', 'csv'))
    a = ap.parse_args()
    Console(a.port, a.csv).mainloop()


if __name__ == '__main__':
    main()
