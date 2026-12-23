#!/usr/bin/env python3
"""Writes assets/lte_rrc.bin: the EUTRA-RRC-Definitions of 3GPP TS 36.331 as numbered nodes for RrcTree.java.

Needs `pip install pycrate` (0.8.1); only this generator uses it, nothing of pycrate goes into the app.
One line per node, fields separated by tabs, references are line numbers starting with 0:
  R  root...        name=node of every message type, first line
  S  ext  fields    SEQUENCE; field = name:node:optional(0/1); after "|" the additions, a group [[ ]] is a SEQUENCE node named "[["
  C  ext  fields    CHOICE in PER order; after "|" the additions
  E  ext  names     ENUMERATED; after "|" the additions
  I  ext  lb  ub    INTEGER ("-" = no bound)
  B  ext  lb  ub  node    BIT STRING, O = OCTET STRING, L = SEQUENCE OF; node = content or "-"
  N, Z              NULL, BOOLEAN
"""
import gzip,sys
from pycrate_asn1dir import RRCLTE
D=RRCLTE.EUTRA_RRC_Definitions
ROOTS={0x2bc:D.BCCH_BCH_Message,0x2bd:D.BCCH_DL_SCH_Message,0x2be:D.DL_CCCH_Message,0x2bf:D.DL_DCCH_Message,
       0x2c0:D.PCCH_Message,0x2c1:D.UL_CCCH_Message,0x2c2:D.UL_DCCH_Message,0x2c4:D.UE_EUTRA_Capability}
nodes,index,contents=[],{},{}

def put(line):
    if line not in index: index[line]=len(nodes);nodes.append(line)
    return index[line]

def bounds(c):
    if c is None: return '0','-','-'
    return str(int(c.ext is not None)),'-' if c.lb is None else str(c.lb),'-' if c.ub is None else str(c.ub)

def seq(o):
    opt=set(o._root_opt or ())
    def f(n,o1): return '%s:%d:%d'%(n,node(o._cont[n]),o1)
    out=[f(n,n in opt) for n in o._root]
    if o._ext is not None:
        out.append('|')
        for e in o._ext_nest:
            if isinstance(e,str): out.append(f(e,0))
            else: out.append('[[:%d:0'%node(o._ext_group_obj[o._ext_ident[e[0]]]))
    return out

def content(o):
    """Messages inside messages may contain themselves: their node is reserved before it is described."""
    name=o._typeref.called if o._typeref is not None else None
    if name is None: return node(o)
    if name not in contents:
        at=contents[name]=len(nodes);nodes.append(None)
        nodes[at]=nodes[node(o)]
    return contents[name]

def node(o):
    t=o.TYPE
    if t in('SEQUENCE','SET'): return put('\t'.join(['S',str(int(o._ext is not None))]+seq(o)))
    if t=='CHOICE':
        out=['%s:%d:0'%(n,node(o._cont[n])) for n in o._root]
        if o._ext is not None:
            out.append('|')
            for e in o._ext:
                for n in ([e] if isinstance(e,str) else e): out.append('%s:%d:0'%(n,node(o._cont[n])))
        return put('\t'.join(['C',str(int(o._ext is not None))]+out))
    if t=='ENUMERATED': return put('\t'.join(['E',str(int(o._ext is not None))]+list(o._root)+(['|']+list(o._ext) if o._ext is not None else [])))
    if t=='INTEGER':
        b=bounds(o._const_val)
        if b[0]!='0' or '-' in b: raise SystemExit('INTEGER without bounds')
        return put('\t'.join(('I',)+b))
    if t in('BIT STRING','OCTET STRING'):
        c=o._const_cont
        return put('\t'.join((t[0],)+bounds(o._const_sz)+(str(content(c)) if c is not None else '-',)))
    if t in('SEQUENCE OF','SET OF'): return put('\t'.join(('L',)+bounds(o._const_sz)+(str(node(o._cont)),)))
    if t=='NULL': return put('N')
    if t=='BOOLEAN': return put('Z')
    raise SystemExit('type '+t)

if __name__=='__main__':
    roots=['%x=%d'%(k,node(o)) for k,o in ROOTS.items()]
    data=('R\t'+'\t'.join(roots)+'\n'+'\n'.join(nodes)+'\n').encode()
    with open(sys.argv[1],'wb') as f: f.write(gzip.compress(data,9,mtime=0))
    print(len(nodes),'nodes',len(data),'bytes')
