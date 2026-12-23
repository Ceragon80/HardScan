package dev.hardscan.radio;

import java.util.Locale;

/**
 * One LTE RRC or NAS message of the signalling page. The bytes stay in memory for the details of the message only:
 * the journal and the files never get them, and RrcTree leaves identities out of the text.
 */
final class LteSignal {
    static final int NAS=0x321;
    final String name,clock,detail;
    final boolean uplink;
    final int type,earfcn,pci;
    private final byte[] data;

    LteSignal(String name,String clock,boolean uplink,int type,int earfcn,int pci,String detail,byte[] data) {
        this.name=name;this.clock=clock;this.uplink=uplink;this.type=type;this.earfcn=earfcn;this.pci=pci;
        this.detail=detail;this.data=type==NAS?new byte[0]:data;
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

    String details(RrcTree tree) {
        StringBuilder t=new StringBuilder(name).append('\n').append(clock).append(uplink?"  ↑ UL":"  ↓ DL").append('\n');
        if(earfcn>=0)t.append("arfcn: ").append(earfcn).append("\npci: ").append(pci).append('\n');
        String channel=channel();
        t.append(String.format(Locale.ROOT,"Message Identifier: OTA_LTE_%s\nlength: %d\n\n",type==NAS?"NAS":channel.isEmpty()?"RRC":"RRC_"+channel,length));
        if(type==NAS) {
            // NAS carries identities, addresses and APN next to the harmless fields: only the decoded ones are shown.
            return t.append(detail==null||detail.isEmpty()?"Поля этого сообщения NAS не разбираются":detail).append('\n').toString();
        }
        String body=tree==null?null:tree.text(type,data);
        return t.append(body==null?"Нет описания этого канала\n":body).toString();
    }
}
