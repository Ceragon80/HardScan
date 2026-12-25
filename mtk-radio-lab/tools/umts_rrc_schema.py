#!/usr/bin/env python3
"""Writes assets/umts_rrc.bin: the RRC messages of 3GPP TS 25.331 for RrcTree.java, in the format of rrc_schema.py.

The roots are the message types of the modem's trace: 0x386 … 0x38d found by decoding a recording in 3G (all 55 messages
without a rest), 0x3e8 is the master information block 0x3f2 the paging channel and 0x3f6 SIB11 (one message, the same bytes when written again).
"""
import gzip,sys
import rrc_schema as S
from pycrate_asn1dir import RRC3G
C=RRC3G.Class_definitions
ROOTS={0x386:C.DL_CCCH_Message,0x387:C.DL_DCCH_Message,0x38c:C.UL_CCCH_Message,0x38d:C.UL_DCCH_Message,
       0x3e8:RRC3G.InformationElements.MasterInformationBlock,0x3f2:C.PCCH_Message,0x3f6:RRC3G.InformationElements.SysInfoType11}
plain=S.node
def node(o):
    # The time of a warning message: RrcTree has no such type and stops there with its usual note.
    return S.put('X') if o.TYPE=='UTCTime' else plain(o)
S.node=node
if __name__=='__main__':
    roots=['%x=%d'%(k,S.node(o)) for k,o in ROOTS.items()]
    data=('R\t'+'\t'.join(roots)+'\n'+'\n'.join(S.nodes)+'\n').encode()
    with open(sys.argv[1],'wb') as f: f.write(gzip.compress(data,9,mtime=0))
    print(len(S.nodes),'nodes',len(data),'bytes')
