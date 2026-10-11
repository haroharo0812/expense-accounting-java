import re, os, io, glob
CS = r'C:/Users/HideoA/Desktop/Calude/expense-accounting-system/src'
JAVA = 'src/main/java/kikan'
typemap = {'string':'String','int':'int','bool':'boolean','decimal':'java.math.BigDecimal','long':'long',
           'Database':'kikan.core.data.Database','AppSettings':'kikan.core.data.AppSettings'}
def jtype(t):
    t=t.strip().rstrip('?')
    return typemap.get(t, t)
made=[]
# services
for f in glob.glob(CS+'/ExpenseAccounting.Core/Services/*.cs'):
    src=io.open(f,encoding='utf-8-sig').read()
    for m in re.finditer(r'public sealed class (\w+)|public class (\w+)', src):
        name=m.group(1) or m.group(2)
        if name=='BusinessException': continue
        out=f'{JAVA}/core/services/{name}.java'
        if os.path.exists(out): continue
        ctors=re.findall(r'public '+name+r'\(([^)]*)\)', src)
        body=''
        for c in ctors:
            params=[]
            for p in [x.strip() for x in c.split(',') if x.strip()]:
                p=p.split('=')[0].strip()
                parts=p.rsplit(' ',1)
                params.append(f'{jtype(parts[0])} {parts[1]}')
            body+=f'    public {name}({", ".join(params)}) {{ }}\n'
        io.open(out,'w',encoding='utf-8').write(f'''package kikan.core.services;

import kikan.core.models.*;

/** STUB: 移植待ち ({os.path.basename(f)})。担当者が本物で上書きする。 */
public class {name} {{
{body}}}
''')
        made.append(out)
# views referenced in MainForm.CreateView
mf=io.open(CS+'/ExpenseAccounting.App/Forms/MainForm.cs',encoding='utf-8-sig').read()
for v in sorted(set(re.findall(r'=> new (\w+)\(session\)', mf))):
    out=f'{JAVA}/app/forms/{v}.java'
    if os.path.exists(out): continue
    io.open(out,'w',encoding='utf-8').write(f'''package kikan.app.forms;

import kikan.app.Session;

/** STUB: 移植待ち。担当者が本物で上書きする。 */
public class {v} extends ViewBase {{
    public {v}(Session session) {{
        super(session);
    }}
}}
''')
    made.append(out)
print(len(made)); print('\n'.join(made))
