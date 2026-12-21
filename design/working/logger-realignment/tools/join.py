import re,json,collections
LP='/Volumes/Development/worktrees/hibernate/hibernate-orm/wip-9.0/design/working/logger-realignment/ledger.adoc'
L=open(LP).read().split('\n')
def tables(hdr):
    out=[]
    for i,l in enumerate(L):
        if l.strip()==hdr:
            for m in L[i+1:]:
                if m.startswith('|==='): break
                if m.startswith('|'): out.append([c.strip().strip('`') for c in m.split('|')[1:]])
    return out
ranges=tables('|Proposed ID |Source |Level |Category |Method')+tables('|Proposed ID |Current code |Level |Category |Method')
names=tables('|Reference |Category |Baseline name |Proposed name')
ev=json.load(open('events.json')); src=json.load(open('src.json'))
byid=collections.defaultdict(list); byname=collections.defaultdict(list)
for o in src:
    if isinstance(o['id'],int) and o['id']>0: byid[o['id']].append(o)
    byname[o['method']].append(o)
Rd={}; Rcm=collections.defaultdict(list)
for r in ranges:
    if r[0].isdigit(): 
        if r[0] in Rd: print('dup draft in ranges',r[0])
        Rd[r[0]]=r
    Rcm[(r[3],r[4])].append(r)
ren=collections.defaultdict(list)  # (cat, proposed)->baseline
renref={}
for n in names:
    ren[(n[1],n[3])].append(n[2]); 
    if n[0].isdigit(): renref[n[0]]=n
res=[]; probs=[]
for e in ev:
    cat,meth,lvl,pid,_,_,draft=e
    row=dict(cat=cat,method=meth,level=lvl,id=pid,draft=draft,src=[],note='')
    if draft!='-':
        r=Rd.get(draft)
        if not r: probs.append(('no ranges row',e)); res.append(row); continue
        row['baseline']=r[4]; row['srctext']=r[1]
        if r[3]!=cat: row['note']+=f'ranges cat {r[3]}; '
        codes=[int(x) for x in re.findall(r'HHH(\d+)',r[1])]
        for c in codes:
            ds=byid.get(c,[])
            if not ds: probs.append(('code not in source',c,e))
            row['src']+=ds
        if 'nnumbered' in r[1] or r[1].startswith('Plain'):
            cands=[o for o in byname.get(r[4],[]) if not (isinstance(o['id'],int) and o['id']>0)]
            row['src']+=cands
            if not cands and not r[1].startswith('Plain'): probs.append(('unnumbered twin not found',r[4],e))
        if r[1]=='New': row['new']=True
        elif not row['src']: probs.append(('no source',e,r))
        n=renref.get(draft)
        exp=n[3] if n else r[4]
        if exp!=meth: row['note']+=f'names table says {exp}; '
    else:
        bases=ren.get((cat,meth),[]) or [meth]
        found=[]
        for b in bases:
            rr=[r for r in Rcm.get((cat,b),[]) if not r[0].isdigit()]
            if rr:
                row['baseline']=b; row['srctext']=rr[0][1]
                found=[o for o in byname.get(b,[]) if not (isinstance(o['id'],int) and o['id']>0)]
        row['src']=found
        if not found: probs.append(('unnumbered unresolved',e,bases))
    res.append(row)
print(len(res),'rows; problems',len(probs))
for p in probs[:60]: print(p)
print('multi-src rows',sum(1 for r in res if len(r['src'])>1),'new',sum(1 for r in res if r.get('new')),'notes',sum(1 for r in res if r['note']))
for r in res:
    if r['note']: print('NOTE',r['cat'],r['method'],r['draft'],r['note'])
lv=[(r['cat'],r['method'],r['level'],[s['level'] for s in r['src']]) for r in res if r['src'] and any(s['level']!=r['level'] for s in r['src'])]
print('level diffs',len(lv)); [print('  ',x) for x in lv]
json.dump(res,open('joined.json','w'))
used={(s['iface'],s['method'],s['params']) for r in res for s in r['src']}
print('source decls used',len(used))
