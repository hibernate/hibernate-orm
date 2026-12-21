import re,os,json,textwrap
ROOT='/Volumes/Development/worktrees/hibernate/hibernate-orm/wip-9.0'
TOK=re.compile(r'"""(?:.|\n)*?"""|"(?:\\.|[^"\\\n])*"|/\*(?:.|\n)*?\*/|//[^\n]*')
def strip_comments(s):
    return TOK.sub(lambda m: m.group(0) if m.group(0).startswith('"') else ' ', s)
def balanced(s,i):  # s[i]=='('; return index after matching ')'
    d=0; j=i
    while j<len(s):
        m=TOK.match(s,j)
        if m and m.group(0).startswith('"'): j=m.end(); continue
        c=s[j]
        if c=='(': d+=1
        elif c==')':
            d-=1
            if d==0: return j+1
        j+=1
    raise Exception('unbalanced')
def strval(expr):
    parts=[]
    for m in re.finditer(r'"""((?:.|\n)*?)"""|"((?:\\.|[^"\\\n])*)"',expr):
        if m.group(1) is not None:
            t=m.group(1)
            t=t[t.index('\n')+1:] if '\n' in t else t
            t=textwrap.dedent(t)
            t=re.sub(r'\\\n','',t)
            t=t.replace('\n','\\n')
            parts.append(t)
        else: parts.append(m.group(2))
    return ''.join(parts)
out=[]
for root,d,fs in os.walk(ROOT):
    if '/build' in root or '/src/test' in root or '/.git' in root or '/design' in root: continue
    for f in fs:
        if not f.endswith('.java'): continue
        raw=open(os.path.join(root,f),errors='ignore').read()
        if '@MessageLogger' not in raw and '@MessageBundle' not in raw: continue
        s=strip_comments(raw)
        consts={m.group(1):int(m.group(2)) for m in re.finditer(r'int\s+(\w+)\s*=\s*(\d+)\s*;',s)}
        names=dict(re.findall(r'String\s+(\w*NAME\w*)\s*=\s*([^;]+);',s))
        for m in re.finditer(r'@Message\s*\(',s):
            e=balanced(s,m.end()-1); body=s[m.end():e-1]
            # preceding annotations back to previous ; { }
            k=max(s.rfind(';',0,m.start()),s.rfind('{',0,m.start()),s.rfind('}',0,m.start()))
            pre=s[k+1:m.start()]
            # following up to method ';'
            j=e; post=''
            while True:
                mm=re.match(r'\s*@\w+(?:\.\w+)*\s*',s[j:])
                if not mm: break
                j+=mm.end()
                if s[j:j+1]=='(':
                    j2=balanced(s,j); j=j2
            anns=pre+s[e:j]
            sig_end=s.index(';',j)
            sig=' '.join(s[j:sig_end].split())
            sm=re.match(r'(?:public\s+)?([\w.<>\[\], ?]+?)\s+(\w+)\s*\((.*)\)\s*$',sig)
            lv=re.search(r'@LogMessage\s*\(\s*(?:level\s*=\s*)?(?:[\w.]*\.)?(\w+)\s*\)',anns)
            level=lv.group(1) if lv else ('INFO' if '@LogMessage' in anns else 'FACTORY')
            im=re.search(r'\bid\s*=\s*([^,]+?)\s*(?:,|$)',TOK.sub(lambda x:'""' if x.group(0).startswith('"') else ' ',body).replace('\n',' '))
            mid=None
            if im:
                try: mid=eval(im.group(1),{},dict(consts,**{'Message':type('M',(),{'NONE':0,'INHERIT':-1})}))
                except Exception as ex: mid='?'+im.group(1)
            vm=re.search(r'value\s*=',body)
            tpl=strval(body[vm.end():] if vm else body)
            params=re.sub(r'@Cause\s+','@Cause ',sm.group(3)) if sm else '?'
            out.append(dict(iface=f[:-5],method=sm.group(2) if sm else '?',ret=sm.group(1) if sm else '?',id=mid,level=level,template=tpl,params=params,module=os.path.relpath(root,ROOT).split('/')[0]))
json.dump(out,open('src.json','w'),indent=0)
import collections
print(len(out),'decls; ids',len({o['id'] for o in out if isinstance(o['id'],int) and o['id']>0}),'no id',sum(1 for o in out if o['id'] is None), 'bad',[o for o in out if o['method']=='?' or isinstance(o['id'],str)][:3])
print(collections.Counter(o['level'] for o in out))
for o in out[:3]+[o for o in out if '\\n' in o['template']][:2]+[o for o in out if o['iface']=='SessionMetricsLogger']: print(o)
