package dev.hardscan.radio;

import java.util.Locale;

/**
 * One LTE RRC or NAS message of the signalling page. The bytes stay in memory for the details of the message only:
 * the journal and the files never get them. The details show identities too: the owner asked for them on the screen.
 */
final class LteSignal {
    static final int NAS=0x321;
    /** Call control of a 2G call; not a trace type of the modem. */
    static final int CALL=0x10000;
    /** A SIP message of IMS; its fields are ready in own. */
    static final int SIP=0x10001;
    final String name,clock,detail;
    final boolean uplink;
    final int type,earfcn,pci;
    private final byte[] data;
    /** Identities of a NAS message, for the details on the screen only. */
    String own;
    /** Session management; the other NAS messages are mobility management. */
    boolean esm;

    LteSignal(String name,String clock,boolean uplink,int type,int earfcn,int pci,String detail,byte[] data) {
        this.name=name;this.clock=clock;this.uplink=uplink;this.type=type;this.earfcn=earfcn;this.pci=pci;
        this.detail=detail;this.data=NrScan.nas(type)?new byte[0]:data;
        length=data.length;
    }
    final int length;

    private String channel() {
        switch(type) {
            case 0x2bc: return "BCCH_BCH";
            case 0x2bd: return "BCCH_DL_SCH";
            case 0x2be: return "DL_CCCH";
            case 0x2bf: return "DL_DCCH";
            case 0x2c0: return "PCCH";
            case 0x2c1: return "UL_CCCH";
            case 0x2c2: return "UL_DCCH";
            default: return "";
        }
    }

    private boolean nr() { return NrScan.accepts(type); }

    /** Tag of an LTE or 5G message as in NSG. */
    String tag() { if(type==SIP)return "SIP";if(UmtsRrc.accepts(type))return "UMTS";if(layer()!=null)return layer();return nr()?!NrScan.nas(type)?"NR":type==NrScan.NAS_SM||name.startsWith("PDU")||name.startsWith("5GSM")?"5GSM":"5GMM":type!=NAS?"LTE":esm?"ESM":"EMM"; }

    /** Layer of a GSM message, null for LTE. */
    String layer() {
        if(type==0xc8||type==0xc9)return "RMAC";
        if(type==0x1f4||type==0x1f5||type==0x1f7)return "RR";
        return type>=0x191&&type<=0x194?"MM":type==0x1a2?"SM":type==CALL?"CC":null;
    }

    String details(RrcTree tree) {
        StringBuilder t=new StringBuilder(name).append('\n').append(clock).append(uplink?"  ↑ UL":"  ↓ DL").append('\n');
        if(earfcn>=0)t.append("arfcn: ").append(earfcn).append("\npci: ").append(pci).append('\n');
        if(type==SIP)return t.append("Message Identifier: IMS_SIP\n\n").append(own).toString();
        if(UmtsRrc.accepts(type)) {
            t.append("Message Identifier: OTA_UMTS_").append(UmtsRrc.channel(type).replace('-','_')).append("\nlength: ").append(length).append("\n\n");
            String fields=RrcTree.umts==null?null:RrcTree.umts.text(type,data);
            return t.append(fields==null?"Нет описания этого канала\n":fields).toString();
        }
        if(layer()!=null) {
            t.append("Message Identifier: OTA_GSM_").append(layer()).append('\n');
            if(detail!=null&&!detail.isEmpty())t.append(detail).append('\n');
            if(data.length>0)t.append("length: ").append(length).append("\n\n");
            String fields=NasTree.shared==null||type<0x191||type>0x1a2?null:NasTree.shared.text(uplink,data);
            if(fields!=null)return t.append(fields.isEmpty()?"В этом сообщении полей нет\n":fields).toString();
            fields=GsmTree.text(type,data);
            if(fields!=null)t.append(fields).append('\n');
            if(name.equals("Ciphering Mode Complete"))return t.toString(); // its bytes hold the IMEISV
            for(int i=0;i<data.length;i++)t.append(String.format("%02X",data[i]&255)).append(i%8==7?'\n':' ');
            return t.toString();
        }
        if(nr()) {
            t.append("Message Identifier: OTA_").append(NrScan.identifier(type)).append("\nlength: ").append(length).append("\n\n");
            if(own!=null)t.append(own);
            if(detail!=null)t.append(detail).append('\n');
            if(NrScan.nas(type))return own==null&&detail==null?t.append("Поля этого сообщения NAS не разбираются\n").toString():t.toString();
            String fields=RrcTree.nr==null?null:RrcTree.nr.text(type,data);
            return t.append('\n').append(fields==null?"Нет описания этого канала\n":fields).toString();
        }
        String channel=channel();
        t.append(String.format(Locale.ROOT,"Message Identifier: OTA_LTE_%s\nlength: %d\n\n",type==NAS?"NAS":channel.isEmpty()?"RRC":"RRC_"+channel,length));
        if(type==NAS) {
            String fields=NasTree.shared==null?null:NasTree.shared.text(uplink,data);
            if(fields!=null)return t.append(fields.isEmpty()?"В этом сообщении полей нет\n":fields).toString();
            boolean none=detail==null||detail.isEmpty();
            if(own!=null)t.append(own);
            return t.append(none?own==null?"Поля этого сообщения NAS не разбираются\n":"":detail+"\n").toString();
        }
        String body=tree==null?null:tree.text(type,data);
        return t.append(body==null?"Нет описания этого канала\n":body).toString();
    }
}
