"""xlsx -> sheet-per-file TSV without openpyxl (zip + XML only). Used for T3_패치노트.xlsx (2026-10-11).
usage: python tools/xlsx_to_tsv.py <book.xlsx> <out_dir>    (out_dir must exist; writes NN_<sheet>.tsv + _sheets.txt)
"""
import zipfile, sys, re, os, xml.etree.ElementTree as ET
src, out = sys.argv[1], sys.argv[2]
N = '{http://schemas.openxmlformats.org/spreadsheetml/2006/main}'
R = '{http://schemas.openxmlformats.org/officeDocument/2006/relationships}'
z = zipfile.ZipFile(src)
ss = []
for si in ET.fromstring(z.read('xl/sharedStrings.xml')).iter(N+'si'):
    ss.append(''.join(t.text or '' for t in si.iter(N+'t')))
rels = {r.get('Id'): r.get('Target') for r in ET.fromstring(z.read('xl/_rels/workbook.xml.rels'))}
wb = ET.fromstring(z.read('xl/workbook.xml'))
def col(ref):
    c = re.match(r'[A-Z]+', ref).group(); n = 0
    for ch in c: n = n*26 + ord(ch)-64
    return n-1
summary = []
for i, sh in enumerate(wb.iter(N+'sheet'), 1):
    name = sh.get('name'); tgt = rels[sh.get(R+'id')].lstrip('/')
    if not tgt.startswith('xl/'): tgt = 'xl/' + tgt
    rows = []
    for row in ET.fromstring(z.read(tgt)).iter(N+'row'):
        cells = {}
        for c in row.iter(N+'c'):
            v = c.find(N+'v'); t = c.get('t')
            if t == 's' and v is not None: val = ss[int(v.text)]
            elif t == 'inlineStr': val = ''.join(x.text or '' for x in c.iter(N+'t'))
            else: val = v.text if v is not None else ''
            if val: cells[col(c.get('r'))] = val.replace('\t',' ').replace('\r','').replace('\n',' / ')
        if cells:
            rows.append('\t'.join(cells.get(k,'') for k in range(max(cells)+1)))
    fn = os.path.join(out, f'{i:02d}_{name}.tsv')
    open(fn, 'w', encoding='utf-8').write('\n'.join(rows))
    summary.append(f'{i:02d}\t{name}\t{len(rows)} rows')
open(os.path.join(out, '_sheets.txt'), 'w', encoding='utf-8').write('\n'.join(summary))
