import json,re,sys,collections
sys.path.insert(0,'.')
from overrides import OV
D='/Volumes/Development/worktrees/hibernate/hibernate-orm/wip-9.0/design/working/logger-realignment/'
text=open(D+'ledger.adoc').read(); L=text.split('\n')
res=json.load(open('joined.json'))
# inventory: iface -> declared category constants
inv={}
i=[k for k,l in enumerate(L) if l.startswith('[[inventory]]')][0]
for l in L[i:i+90]:
    if l.startswith('|`'):
        c=[x.strip() for x in l.split('|')[1:]]
        inv[c[0].strip('`')]=c[1].strip('`')
# allocation matrix
blocks=[]
i=[k for k,l in enumerate(L) if l.startswith('[[contract-blocks]]')][0]
for l in L[i:]:
    if l.startswith('[[contract-events]]'): break
    if l.startswith('|`') and l.count('|')==7:
        c=[x.strip() for x in l.split('|')[1:]]; blocks.append((c[0],c[1],c[2]))
def code(n): return 'HHH%06d'%n
def q(t):
    t=t.replace('\t','\\t').replace('|','\\|')
    return '"'+t+'"'
rows=[]; stat=collections.Counter()
for r in res:
    key=(r['cat'],r['method']); ov=OV.get(key)
    src=r['src']
    if r['method'] in('sessionAlreadyClosed','sessionFactoryAlreadyClosed'):
        want='SessionLogging' if r['cat']=='session' else 'SessionFactoryLogging'
        src=[s for s in src if s['iface']==want]
    tsrc=src
    if key==('deprecation','deprecatedHint'): tsrc=[s for s in src if s['method']=='deprecatedHint']
    # distinct templates among sources of the family
    forms=[]
    for s in tsrc:
        if s['template'] not in [f[1] for f in forms]: forms.append((s['params'].strip(),s['template']))
    # numeric source first: fewest parameters
    forms.sort(key=lambda f: len([p for p in f[0].split(',') if p.strip()]))
    if key==('sql.static','entityDeleteSql'): forms=[f for f in forms if 'Delete' in f[1]]
    if ov and ov['t'] is not None:
        lines=[q(ov['t'])]; status=ov['s']
        if len(forms)>1: raise Exception('override on overload family '+str(key))
    elif forms:
        lines=[q(forms[0][1])]+[f'overload ({f[0]}): {q(f[1])}' for f in forms[1:]]
        status='same'
    else: raise Exception('no text '+str(key))
    if ov and ov['t'] is None: status='same'
    # former
    cats=[]; ids=[]
    for s in src:
        c=inv.get(s['iface'],s['iface'])
        if c not in cats: cats.append(c)
        if isinstance(s['id'],int) and s['id']>0 and code(s['id']) not in ids: ids.append(code(s['id']))
    st=r.get('srctext','')
    if r.get('new'): former='new'
    elif st.startswith('Plain'): former='plain call in `H2LegacyDialect`'
    else:
        former=', '.join(f'`{c}`' for c in cats)+' '+(', '.join(ids) if ids else 'unnumbered')
        if ids and any(not(isinstance(s['id'],int) and s['id']>0) for s in src): former+=' and unnumbered'
    if ov and ov['n']: former+='; '+ov['n']
    stat[status]+=1
    rows.append((r['cat'],r['method'],r['level'],r['id'],lines,status,former))
print(stat, len(rows))
out=[]
out.append('''[[contract-tables]]
== Working specification appendix

This is the implementation lookup for link:specification.adoc[the working specification].
These two tables state the final contract. They supersede every earlier table,
number and count in this ledger and in the proposal. Paths are relative to
`org.hibernate.orm` except `org.hibernate.session.metrics`. Bounds are inclusive
decimal integers. Numbers render with project code `ORM` and six digits.

The tables for the dropped selective and restricted layouts, and the draft
numbers that joined the earlier reviews, were removed from this appendix on
2026-12-18. The review sections above keep them as history.

[[contract-blocks]]
=== Allocation matrix

One row per reserved category. Each row is one Java type carrying
`@SubSystemLogging` and `@MessageIdBlock`. A row with a direct range is a
typed logger that also carries `@ValidIdRange`. A dash marks a grouping
holder with no message methods and no direct range. The two direct ranges
for `dialect` are core first and community second. The seventeen unnumbered
typed owners retain direct ranges. Plain channels outside these blocks
remain part of the logging hierarchy.

[cols="3,2,3",options="header"]
|===
|Category |MessageIdBlock |ValidIdRange''')
for b in blocks: out.append(f'|{b[0]} |{b[1]} |{b[2]}')
out.append('''|===

[[contract-events]]
=== Event catalog

Each row is one final method family in its final category.

ID:: The decimal `@Message` ID, or `NONE` for explicit `Message.NONE`.
Template:: The final message text as the body of a Java string literal, between the outer quotes.
Leading spaces and escapes such as `\\n` are significant. Where a family has overloads, the
first line is the numeric source, or either form for an unnumbered family, and each further line gives an
overload's parameters and its own template. See link:specification.adoc#overloads[Overload rules].
Text:: `same` keeps the text of the former declaration. `agreed` is wording Steve accepted during review.
`derived` applies an agreed change whose exact text was not written down. `open` is a suggestion for
an event whose content was agreed without a text. Rows marked `derived` or `open` need confirmation.
Former and notes:: The category constant and code of the declaration this event continues, as declared at
`07ff8e23a589`, for migration evidence and test updates. A few former declarations were emitted through
other logger instances. See <<_runtime_category_audit>>. Several former codes mean a consolidation.
A former code listed on two rows was split by context. Notes record changes to arguments or emission.

Arguments keep the former declaration's order and meaning unless a note says otherwise.
Only `legacyH2TemporaryTableCommit` belongs to the community dialect block.
''')
groups=collections.OrderedDict()
def gkey(r,first={}):
    return None
order=[]; cur=None
# keep original matrix grouping: rows came in matrix order grouped by leading digit sections
import itertools
secs=[]; 
L2=L
j=[k for k,l in enumerate(L) if l.startswith('[[contract-events]]')][0]
sec=None; idx=0
for l in L[j:]:
    m=re.match(r'\[\[contract-(\d)\]\]',l)
    if m: sec=m.group(1); secs.append([sec,[]])
    if l.startswith('|`') and l.count('|')==7:
        secs[-1][1].append(rows[idx]); idx+=1
assert idx==len(rows)
for sec,rs in secs:
    out.append(f'[[contract-{sec}]]\n==== {sec}xxxxx\n')
    out.append('[cols="3,4,1,1,8l,1,5",options="header"]\n|===\n|Category |Method |Level |ID |Template |Text |Former and notes')
    for c,m,lv,i_,lines,s,f in rs:
        out.append(f'|`{c}` |`{m}` |{lv} |{i_} |'+'\n'.join(lines)+f' |{s} |{f}')
    out.append('|===\n')
k=text.index('[[contract-tables]]')
new=text[:k]+'\n'.join(out)
open(D+'ledger.adoc','w').write(new)
json.dump([list(r[:4])+[r[4],r[5],r[6]] for r in rows],open('catalog.json','w'))
for r in rows:
    if r[5] in('derived','open'): print(r[5],r[0],r[1],r[4][0])
