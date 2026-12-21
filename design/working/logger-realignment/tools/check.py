import re,sys,collections
L=open('/Volumes/Development/worktrees/hibernate/hibernate-orm/wip-9.0/design/working/logger-realignment/ledger.adoc').read().split('\n')
blocks={} ; events=[]
i=[k for k,l in enumerate(L) if l.startswith('[[contract-blocks]]')][0]
for l in L[i:]:
    if l.startswith('|`') and l.count('|')==7:
        c=[x.strip() for x in l.split('|')[1:]]
        cat=c[0].strip('`')
        def rng(s):
            if s=='-': return []
            return [tuple(int(v) for v in p.strip().split('-')) for p in s.split(',')]
        blocks[cat]={'12':(rng(c[1]),rng(c[2])),'3':(rng(c[3]),rng(c[4])),'4':(rng(c[5]),rng(c[6]))}
    if l.startswith('[[contract-events]]'): break
j=[k for k,l in enumerate(L) if l.startswith('[[contract-events]]')][0]
for l in L[j:]:
    if l.startswith('|`') and l.count('|')==7:
        c=[x.strip() for x in l.split('|')[1:]]
        events.append((c[0].strip('`'),c[1].strip('`'),c[2],c[3],c[4],c[5],c[6]))
print('blocks',len(blocks),'events',len(events))
direct=sum(len(b['12'][1]) for b in blocks.values()); print('direct ranges',direct,'typed cats',sum(1 for b in blocks.values() if b['12'][1]))
num=[e for e in events if e[3]!='NONE']; print('numbered',len(num),'none',len(events)-len(num))
print('dup cat/method',[k for k,v in collections.Counter((e[0],e[1]) for e in events).items() if v>1])
print('levels',collections.Counter(e[2] for e in events), 'numbered levels',collections.Counter(e[2] for e in num))
# consistency of NONE
for e in events:
    n=[e[3]=='NONE',e[4]=='NONE',e[5]=='NONE']
    if len(set(n))>1: print('mixed NONE',e)
    if e[0] not in blocks: print('event cat without block',e)
    elif not blocks[e[0]]['12'][1]: print('event on grouping cat',e)
def parent(cat):
    if cat.startswith('org.'): return None
    p=cat
    while '.' in p:
        p=p.rsplit('.',1)[0]
        if p in blocks: return p
    return None
for lay,col in (('12',3),('3',4),('4',5)):
    print('== layout',lay)
    B={c:b[lay] for c,b in blocks.items()}
    for c,(blk,dr) in B.items():
        if len(blk)!=1: print('bad block',c,blk); continue
        lo,hi=blk[0]
        if lo>hi: print('order',c)
        for (a,b) in dr:
            if a<lo or b>hi or a>b: print('direct outside block',c,(a,b),blk)
        p=parent(c)
        if p:
            plo,phi=B[p][0][0]
            if lo<plo or hi>phi: print('child escapes parent',c,blk,p,B[p][0])
            for (a,b) in B[p][1]:
                if not (hi<a or lo>b): print('parent direct intersects child block',p,(a,b),c,blk)
        # missing intermediate
        if not c.startswith('org.') and '.' in c and c.rsplit('.',1)[0] not in blocks: print('missing intermediate',c)
    cats=list(B)
    for x in range(len(cats)):
        for y in range(x+1,len(cats)):
            a,b=cats[x],cats[y]
            anc = b.startswith(a+'.') or a.startswith(b+'.')
            (alo,ahi),(blo,bhi)=B[a][0][0],B[b][0][0]
            if not anc and not (ahi<blo or bhi<alo): print('unrelated overlap',a,B[a][0],b,B[b][0])
    drs=[(a,b,c) for c,(blk,dr) in B.items() for (a,b) in dr]
    drs.sort()
    for k in range(len(drs)-1):
        if drs[k][1]>=drs[k+1][0]: print('direct overlap',drs[k],drs[k+1])
    ids=collections.Counter()
    percat=collections.defaultdict(list)
    for e in events:
        v=e[col]
        if v=='NONE': continue
        v=int(v); ids[v]+=1
        dr=B[e[0]][1]
        inr=[r for r in dr if r[0]<=v<=r[1]]
        if not inr: print('id outside direct',e,dr)
        percat[(e[0],inr[0] if inr else None)].append(v)
        if v%100==0: print('ends 00',e)
        if lay=='4' and not 200000<=v<=799999: print('pr4 out',e)
    print('dups',[k for k,v in ids.items() if v>1], 'count',len(ids))
    if lay=='4':
        for c,(blk,dr) in B.items():
            for (a,b) in blk+dr:
                if a<200000 or b>799999: print('pr4 range out',c,(a,b))
    if lay in('12','4'):
        for (c,r),vs in percat.items():
            if sorted(vs)!=list(range(r[0],r[0]+len(vs))): print('not compact',c,r,sorted(vs))
        # order check: rows in increasing order
    if lay=='3':
        for c,(blk,dr) in B.items():
            for r in dr:
                used=set(percat.get((c,r),[]))
                spare=[v for v in range(r[0],r[1]+1) if v not in used and v%100!=0]
                if len(spare)<3: print('spare<3',c,r,len(spare))
    empty=[c for c,(blk,dr) in B.items() if dr and not any(k[0]==c for k in percat)]
    print('empty typed',len(empty))
# PR4 mapping
m={'81':'45','82':'35','83':'56','84':'57','85':'67','86':'68','87':'69'}
moved=0
for e in events:
    if e[3]=='NONE': continue
    exp=m.get(e[3][:2],e[3][:2])+e[3][2:]
    if exp!=e[5]: print('pr4 mismatch',e)
    if e[3]!=e[5]: moved+=1
print('pr4 moved',moved)
for c,b in blocks.items():
    for k in (0,1):
        for (r2,r4) in zip(b['12'][k],b['4'][k]):
            for v2,v4 in zip(r2,r4):
                s=str(v2); exp=m.get(s[:2],s[:2])+s[2:]
                if exp!=str(v4): print('pr4 block mismatch',c,r2,r4)
# units
roots=[c for c in blocks if parent(c) is None]
print('roots',len(roots), 'units', sum((blocks[c]['12'][0][0][1]+1-blocks[c]['12'][0][0][0])//5000 for c in roots))
import json; json.dump(events,open('events.json','w'))
