import re,glob,os,json
T=r"C:\Users\HideoA\Desktop\Calude\expense-accounting-java\src\test\java\kikan\app\forms"
SH=r"C:\Users\HideoA\Desktop\Calude\expense-accounting-java\verification\ui-shots"
shots={os.path.basename(f)[:-4] for f in glob.glob(SH+r"\*.png")}
res={}
for f in glob.glob(T+r"\G*UiTest.java"):
    L=open(f,encoding='utf-8').read().split('\n')
    for i,l in enumerate(L):
        for m in re.finditer(r'"(G[0-9][ab]?_[^"]*)"',l):
            nm=m.group(1)
            cls=None
            for j in range(i,max(-1,i-25),-1):
                c=re.findall(r'new ([A-Z]\w*(?:Form|View|Preview))\(',L[j])
                if c: cls=c[-1];break
            res.setdefault(nm,cls)
missing=[s for s in shots if s.startswith('G') and not any(s==k or s.startswith(k) for k in res)]
json.dump(res,open('../shotmap.json','w',encoding='utf-8'),ensure_ascii=False,indent=0)
print(len(res),'missing',missing)
