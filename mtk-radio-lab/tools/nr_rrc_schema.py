#!/usr/bin/env python3
"""Writes assets/nr_rrc.bin: the NR-RRC-Definitions of 3GPP TS 38.331 for RrcTree.java, in the format of rrc_schema.py.

The channels are the general section numbers of the modem's trace (1300 BCCH-BCH … 1321), the same in every firmware.
"""
import gzip,sys
import rrc_schema as S
from pycrate_asn1dir import RRCNR
D=RRCNR.NR_RRC_Definitions
ROOTS={1300:D.BCCH_BCH_Message,1301:D.DL_DCCH_Message,1302:D.UL_DCCH_Message,1303:D.RRCReconfiguration,1304:D.RRCReconfigurationComplete,
       1305:D.MeasurementReport,1306:D.RadioBearerConfig,1307:D.UE_MRDC_Capability,1308:D.UE_NR_Capability,1309:D.MeasResultSCG_Failure,
       1310:D.BCCH_DL_SCH_Message,1311:D.PCCH_Message,1312:D.DL_CCCH_Message,1313:D.UL_CCCH_Message,1314:D.UL_CCCH1_Message,1315:D.FreqBandList,
       1316:D.UE_CapabilityRequestFilterNR,1317:D.SIB1,1318:D.SystemInformation,1319:D.UE_CapabilityRequestFilterCommon,1321:D.OverheatingAssistance}
if __name__=='__main__':
    roots=['%x=%d'%(k,S.node(o)) for k,o in ROOTS.items()]
    data=('R\t'+'\t'.join(roots)+'\n'+'\n'.join(S.nodes)+'\n').encode()
    with open(sys.argv[1],'wb') as f: f.write(gzip.compress(data,9,mtime=0))
    print(len(S.nodes),'nodes',len(data),'bytes')
