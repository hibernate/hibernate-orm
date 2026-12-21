import json,re,os,collections,sys
W='/Volumes/Development/worktrees/hibernate/hibernate-orm/wip-9.0/'
src=json.load(open('src.json'))
ifaces=collections.defaultdict(set)
for d in src: ifaces[d['iface']].add(d['method'])
# find instance constants: fields of type Iface initialised in the interface or elsewhere
files=[]
for root,ds,fs in os.walk(W):
    ds[:]=[d for d in ds if d not in('build','target','.git','.gradle','node_modules')]
    if '/src/main/java' not in root and not root.endswith('src/main') and '/src/' not in root+'/': pass
    for f in fs:
        if f.endswith('.java') and '/src/main/java' in root: files.append(os.path.join(root,f))
text={f:open(f,encoding='utf-8',errors='replace').read() for f in files}
consts=collections.defaultdict(set)
for f,t in text.items():
    for m in re.finditer(r'\b(\w+)\s+([A-Z][A-Z0-9_]*)\s*=\s*(?:Logger\s*\.\s*)?getMessageLogger\(',t):
        if m.group(1) in ifaces: consts[m.group(1)].add(m.group(2))
plain=('tracef','tracev','trace','debugf','debugv','debug','infof','infov','info','warnf','warnv','warn','errorf','errorv','error','fatal','fatalf','logf','log','logv')
guards=('isTraceEnabled','isDebugEnabled','isInfoEnabled','isEnabled')
rep=[]
tot=collections.Counter()
for i in sorted(ifaces):
    cs=consts.get(i,set())
    typed=pl=gd=0; fset=set()
    for c in cs:
        pat=re.compile(r'\b'+c+r'\s*\.\s*(\w+)\s*\(')
        for f,t in text.items():
            for m in pat.finditer(t):
                n=m.group(1); fset.add(f)
                if n in ifaces[i]: typed+=1
                elif n in plain: pl+=1
                elif n in guards: gd+=1
                else: tot['other:'+n]+=1
    rep.append((i,','.join(sorted(cs)) or '?',len(ifaces[i]),typed,pl,gd,len(fset)))
    tot['typed']+=typed; tot['plain']+=pl; tot['guards']+=gd
print('%-38s %-34s %4s %5s %5s %5s %5s'%('interface','constant','decl','typed','plain','guard','files'))
for r in rep: print('%-38s %-34s %4d %5d %5d %5d %5d'%r)
print(tot.most_common(12))
json.dump({k:sorted(v) for k,v in consts.items()},open('consts.json','w'))
