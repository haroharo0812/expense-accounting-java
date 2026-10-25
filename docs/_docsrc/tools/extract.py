# Java ソースから画面の要素 (見出し・ボタン・列・入力欄・タブ・チェック) を抜き出して JSON にする
import re, json, os, sys, glob
SRC = r"C:\Users\HideoA\Desktop\Calude\expense-accounting-java\src\main\java\kikan"
S = r'"((?:[^"\\]|\\.)*)"'
pats = {
 'header': re.compile(r'pageHeader\(\s*' + S + r'(?:\s*,\s*' + S + r')?'),
 'title': re.compile(r'setText\(\s*([^;]*?"[^;]*?)\);'),
 'button': re.compile(r'(?:primary|normal|danger)Button\(\s*' + S),
 'flat': re.compile(r'new FlatButton\(\s*' + S),
 'jbutton': re.compile(r'new JButton\(\s*' + S),
 'col': re.compile(r'(?:col|moneyCol|checkCol|comboCol|textCol|numCol|intCol)\(\s*' + S + r'\s*,\s*' + S),
 'caption': re.compile(r'(?:caption|row|labeled|field|LabelText\(|group)\(\s*' + S),
 'tab': re.compile(r'addTab\(\s*' + S),
 'check': re.compile(r'(?:checkBox|JCheckBox|check|JRadioButton|radio)\(\s*' + S),
 'items': re.compile(r'addItems\(([^;]*)\);'),
 'card': re.compile(r'card\(\s*' + S),
 'heading': re.compile(r'heading\(\s*' + S),
 'msg': re.compile(r'Ui\.(?:warn|info|error|confirm|ask)\(\s*[^,]+,\s*' + S),
 'placeholder': re.compile(r'setPlaceholderText\(\s*' + S),
 'tip': re.compile(r'tip\(\s*[^,]+,\s*' + S),
 'menu': re.compile(r'new JMenuItem\(\s*' + S),
}
out = {}
for f in sorted(glob.glob(os.path.join(SRC, 'app', '**', '*.java'), recursive=True)):
    t = open(f, encoding='utf-8').read()
    name = os.path.basename(f)[:-5]
    m = re.search(r'/\*\*((?:(?!\*/).)*)\*/\s*(?:@\w+\s*)*public\s+(?:final\s+|abstract\s+)*class', t, re.S)
    doc = re.sub(r'\s*\*\s?', ' ', m.group(1)).strip() if m else ''
    ext = re.search(r'class\s+\w+\s+extends\s+(\w+)', t)
    d = {'doc': doc, 'extends': ext.group(1) if ext else '', 'lines': t.count('\n')}
    for k, p in pats.items():
        vals = []
        for mm in p.finditer(t):
            if k == 'header': v = [mm.group(1), mm.group(2) or '']
            elif k == 'col': v = mm.group(2)
            elif k in ('title', 'items'): v = ' '.join(re.findall(S, mm.group(1)))
            else: v = mm.group(1)
            if v and v not in vals: vals.append(v)
        if vals: d[k] = vals
    out[name] = d
json.dump(out, open(sys.argv[1], 'w', encoding='utf-8'), ensure_ascii=False, indent=1)
print(len(out))
