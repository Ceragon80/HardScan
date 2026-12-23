#!/usr/bin/env python3
"""Messages of 5G for tests/NrTest.java, written by the encoder of pycrate from invented values (needs pycrate)."""
from pycrate_asn1dir import RRCNR
D=RRCNR.NR_RRC_Definitions
def put(name,o,v):
    o.set_val(v);print('%s="%s"'%(name,o.to_uper().hex()))
bits=lambda v,n:(v,n)
put('MIB',D.BCCH_BCH_Message,{'message':('mib',{'systemFrameNumber':bits(5,6),'subCarrierSpacingCommon':'scs30or120','ssb-SubcarrierOffset':3,
    'dmrs-TypeA-Position':'pos2','pdcch-ConfigSIB1':{'controlResourceSetZero':4,'searchSpaceZero':2},'cellBarred':'notBarred','intraFreqReselection':'allowed','spare':bits(0,1)})})
scs={'offsetToCarrier':0,'subcarrierSpacing':'kHz30','carrierBandwidth':273}
tdd={'referenceSubcarrierSpacing':'kHz30','pattern1':{'dl-UL-TransmissionPeriodicity':'ms5','nrofDownlinkSlots':7,'nrofDownlinkSymbols':6,'nrofUplinkSlots':2,'nrofUplinkSymbols':4}}
bwp={'locationAndBandwidth':1099,'subcarrierSpacing':'kHz30'}
rachgen={'prach-ConfigurationIndex':159,'msg1-FDM':'one','msg1-FrequencyStart':0,'zeroCorrelationZoneConfig':12,'preambleReceivedTargetPower':-100,'preambleTransMax':'n10','powerRampingStep':'dB4','ra-ResponseWindow':'sl20'}
sib1={'cellSelectionInfo':{'q-RxLevMin':-62,'q-QualMin':-20},
 'cellAccessRelatedInfo':{'plmn-IdentityInfoList':[{'plmn-IdentityList':[{'mcc':[0,0,1],'mnc':[0,2]}],'trackingAreaCode':bits(0x000123,24),'cellIdentity':bits(0x012345678,36),'cellReservedForOperatorUse':'notReserved'}]},
 'servingCellConfigCommon':{
  'downlinkConfigCommon':{'frequencyInfoDL':{'frequencyBandList':[{'freqBandIndicatorNR':78}],'offsetToPointA':86,'scs-SpecificCarrierList':[scs]},
    'initialDownlinkBWP':{'genericParameters':bwp},'bcch-Config':{'modificationPeriodCoeff':'n4'},'pcch-Config':{'defaultPagingCycle':'rf128','nAndPagingFrameOffset':('oneT',0),'ns':'one'}},
  'uplinkConfigCommon':{'frequencyInfoUL':{'scs-SpecificCarrierList':[scs]},'initialUplinkBWP':{'genericParameters':bwp,
     'rach-ConfigCommon':('setup',{'rach-ConfigGeneric':rachgen,'ra-ContentionResolutionTimer':'sf64','prach-RootSequenceIndex':('l139',7),'restrictedSetConfig':'unrestrictedSet'})},'timeAlignmentTimerCommon':'infinity'},
  'ssb-PositionsInBurst':{'inOneGroup':bits(0x80,8)},'ssb-PeriodicityServingCell':'ms20','tdd-UL-DL-ConfigurationCommon':tdd,'ss-PBCH-BlockPower':17}}
put('SIB1',D.BCCH_DL_SCH_Message,{'message':('c1',('systemInformationBlockType1',sib1))})
put('SETUP_REQUEST',D.UL_CCCH_Message,{'message':('c1',('rrcSetupRequest',{'rrcSetupRequest':{'ue-Identity':('randomValue',bits(12345,39)),'establishmentCause':'mo-Data','spare':bits(0,1)}}))})
put('SETUP_COMPLETE',D.UL_DCCH_Message,{'message':('c1',('rrcSetupComplete',{'rrc-TransactionIdentifier':0,'criticalExtensions':('rrcSetupComplete',{'selectedPLMN-Identity':1,'dedicatedNAS-Message':b'\x7e\x00\x4c'})}))})
def release(v): return {'message':('c1',('rrcRelease',{'rrc-TransactionIdentifier':1,'criticalExtensions':('rrcRelease',v)}))}
put('RELEASE_LTE',D.DL_DCCH_Message,release({'redirectedCarrierInfo':('eutra',{'eutraFrequency':1300})}))
put('RELEASE_INACTIVE',D.DL_DCCH_Message,release({'suspendConfig':{'fullI-RNTI':bits(1,40),'shortI-RNTI':bits(1,24),'ran-PagingCycle':'rf128','nextHopChainingCount':1}}))
common={'physCellId':321,'downlinkConfigCommon':{'frequencyInfoDL':{'absoluteFrequencySSB':640000,'frequencyBandList':[78],'absoluteFrequencyPointA':638000,'scs-SpecificCarrierList':[scs]}},
 'ssb-PositionsInBurst':('mediumBitmap',bits(0x80,8)),'ssb-periodicityServingCell':'ms20','dmrs-TypeA-Position':'pos2','ssbSubcarrierSpacing':'kHz30','tdd-UL-DL-ConfigurationCommon':tdd,'ss-PBCH-BlockPower':18}
group={'cellGroupId':1,'spCellConfig':{'servCellIndex':1,'reconfigurationWithSync':{'spCellConfigCommon':common,'newUE-Identity':4660,'t304':'ms1000'}}}
G=D.CellGroupConfig;G.set_val(group);group=G.to_uper()
event={'eventId':('eventA3',{'a3-Offset':('rsrp',6),'reportOnLeave':False,'hysteresis':2,'timeToTrigger':'ms160','useWhiteCellList':False}),'rsType':'ssb','reportInterval':'ms240','reportAmount':'r8',
 'reportQuantityCell':{'rsrp':True,'rsrq':True,'sinr':True},'maxReportCells':4,'includeBeamMeasurements':False}
def fit(o,v):
    """The name of one flag changed between releases."""
    try: o.set_val(v)
    except Exception:
        e=v['eventId'][1];e['useAllowedCellList']=e.pop('useWhiteCellList')
fit(D.EventTriggerConfig,event)
meas={'measObjectToAddModList':[{'measObjectId':3,'measObject':('measObjectNR',{'ssbFrequency':640000,'ssbSubcarrierSpacing':'kHz30','smtc1':{'periodicityAndOffset':('sf20',0),'duration':'sf2'},
  'referenceSignalConfig':{},'quantityConfigIndex':1,'offsetMO':{}})}],
 'reportConfigToAddModList':[{'reportConfigId':2,'reportConfig':('reportConfigNR',{'reportType':('eventTriggered',event)})}],'measIdToAddModList':[{'measId':5,'measObjectId':3,'reportConfigId':2}]}
put('NSA',D.RRCReconfiguration,{'rrc-TransactionIdentifier':0,'criticalExtensions':('rrcReconfiguration',{'secondaryCellGroup':group,'measConfig':meas})})
res=lambda p,q,s:{'cellResults':{'resultsSSB-Cell':{'rsrp':p,'rsrq':q,'sinr':s}}}
put('REPORT',D.UL_DCCH_Message,{'message':('c1',('measurementReport',{'criticalExtensions':('measurementReport',{'measResults':{'measId':5,
 'measResultServingMOList':[{'servCellId':0,'measResultServingCell':{'physCellId':321,'measResult':res(66,64,80)}}],
 'measResultNeighCells':('measResultListNR',[{'physCellId':322,'measResult':res(71,65,90)}])}})}))})
