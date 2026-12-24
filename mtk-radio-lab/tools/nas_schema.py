#!/usr/bin/env python3
"""assets/nas.txt: the elements of every NAS message (TS 24.301, TS 24.008) for NasTree, from the definitions of pycrate.

  python3 tools/nas_schema.py assets/nas.txt

A line: layer direction type name | element ...; an element: kind,tag,octets,name.
Kinds: h half octet, H half octet with a tag, f flag, v fixed, t fixed with a tag, l LV, L TLV, e LV-E, E TLV-E.
"""
import re, sys
import pycrate_mobile.TS24301_EMM as E, pycrate_mobile.TS24301_ESM as S, pycrate_mobile.TS24008_GMM as G, pycrate_mobile.TS24008_MM as M, pycrate_mobile.TS24008_SM as P

KIND = {'Type1V': 'h', 'Type1TV': 'H', 'Type2': 'f', 'Type3V': 'v', 'Type3TV': 't', 'Type4LV': 'l', 'Type4TLV': 'L', 'Type6LVE': 'e', 'Type6TLVE': 'E'}


NAMES = {'EPSID': 'EPS Mobile Identity', 'ID': 'Mobile Identity', 'MSID': 'Mobile Identity', 'ID Type': 'Identity Type', 'Prot Config': 'Protocol Configuration Options',
         'Ext Prot Config': 'Extended Protocol Configuration Options', 'CLI': 'Calling Number', 'PDN Addr': 'PDN Address', 'PDP Addr': 'PDP Address',
         'EPS Qo S': 'EPS QoS', 'Ext EPS Qo S': 'Extended EPS QoS', 'Qo S': 'QoS', 'Voice Dom Pref': 'Voice Domain Preference', 'EPS Net Feat': 'EPS Network Feature Support',
         'Add Update Res': 'Additional Update Result', 'Add Update Type': 'Additional Update Type', 'Univ Time And Time Zone': 'Universal Time And Time Zone',
         'Net Full Name': 'Full Network Name', 'Net Short Name': 'Short Network Name', 'T3412 Ext': 'T3412 Extended', 'T3312 Ext': 'T3312 Extended',
         'TF Aggregate': 'Traffic Flow Aggregate', 'TFT': 'Traffic Flow Template', 'Add GUTI': 'Additional GUTI', 'ESM Container': 'ESM Message Container',
         'NAS Container': 'NAS Message Container', 'NAS Sec Algo': 'NAS Security Algorithms', 'Old PTMSI Sign': 'Old P-TMSI Signature', 'PTMSI Sign': 'P-TMSI Signature'}
SHORT = {'Cap': 'Capability', 'Net': 'Network', 'Sec': 'Security', 'Ctxt': 'Context', 'Stat': 'Status', 'Req': 'Request', 'Add': 'Additional', 'Ext': 'Extended',
         'Emerg': 'Emergency', 'Num': 'Number', 'Equiv': 'Equivalent', 'Ind': 'Indication', 'Supp': 'Supported', 'Feat': 'Feature', 'Loc': 'Location', 'Param': 'Parameter',
         'Params': 'Parameters', 'Config': 'Configuration', 'Con': 'Connection', 'Hdr': 'Header', 'Comp': 'Compression', 'Prop': 'Properties', 'Serv': 'Service', 'Ident': 'Identity',
         'Alloc': 'Allocated', 'Nego': 'Negotiated', 'Pol': 'Policy', 'Ctrl': 'Control', 'Cont': 'Container', 'Info': 'Information', 'Ref': 'Reference', 'Notif': 'Notification',
         'Dom': 'Domain', 'Pref': 'Preference', 'Rel': 'Release', 'Ciph': 'Ciphering', 'Algo': 'Algorithm', 'Integ': 'Integrity', 'Id': 'Id', 'Cm1': 'Classmark 1', 'Cm2': 'Classmark 2',
         'Cm3': 'Classmark 3', 'Del': 'Deletion', 'Avail': 'Available', 'Res': 'Result', 'Stdby': 'Standby', 'PTMSI': 'P-TMSI', 'MSRA': 'MS Radio Access', 'NASKSI': 'NAS KSI'}


def words(s):
    s = re.sub(r'(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])', ' ', s).replace('_', ' ')
    return NAMES.get(s) or ' '.join(SHORT.get(w, w) for w in s.split(' '))


def element(i):
    c = type(i).__name__
    if c == 'Uint': return 'h,0,0,-' if i.get_bl() == 4 else None
    k = KIND[c]
    tag = i['T'].get_val() if k in 'HftLE' else 0
    n = 0
    if k in 'vt':
        n = i['V'].get_bl() // 8
        if not n: raise SystemExit('no length: ' + i._name)
    return '%s,%x,%d,%s' % (k, tag, n, words(i._name))


out = []
for layer, way, table in (('EMM', 'ul', E.EMMTypeMOClasses), ('EMM', 'dl', E.EMMTypeMTClasses), ('ESM', '*', S.ESMTypeClasses),
                          ('GMM', 'ul', G.GMMTypeMOClasses), ('GMM', 'dl', G.GMMTypeMTClasses), ('MM', '*', M.MMTypeClasses), ('SM', '*', P.SMTypeClasses)):
    for t, c in sorted(table.items()):
        m = c()
        ies = []
        for i in m._content[1:]:
            e = element(i)
            if e is None: raise SystemExit('%s: %s' % (m._name, i._name))
            ies.append(e)
        out.append('%s %s %x %s|%s' % (layer, way, t, m._name, '|'.join(ies)))
open(sys.argv[1], 'w').write('\n'.join(out) + '\n')
print(len(out), 'messages,', len({e.split(',')[3] for l in out for e in l.split('|')[1:] if e}), 'elements')
