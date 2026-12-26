package dev.hardscan.radio;

import java.util.*;

/**
 * Fields of the 2G messages as text for the details on the screen; never for the journal: RR (TS 44.018) and the control
 * blocks of RLC/MAC (TS 44.060). What is left after the fields has to be the padding 0x2B of the standard: any other rest
 * is shown in bytes as not read. IMEI is named only.
 */
final class GsmTree {
    private final StringBuilder t=new StringBuilder();
    private final byte[] r;private final int end;
    private GsmTree(byte[] r,int end) { this.r=r;this.end=end; }

    /** null: not a message that is known here. */
    static String text(int type,byte[] b) {
        boolean packet=type==0xc8||type==0xc9,rr=type==0x1f4||type==0x1f5||type==0x1f7;
        if(!packet&&!rr||b.length==0)return null;
        GsmTree x=new GsmTree(b,b.length);
        try {
            if(packet)return x.packet(type==0xc9)?x.t.toString():null;
            if(type==0x1f7&&b.length<=2) { x.line("Establishment Cause",GsmDed.channelRequest(b[0]&255,b.length>1?b[1]&255:0)[1]);return x.t.toString(); }
            return x.rr(type!=0x1f4)?x.t.toString():null;
        } catch(IndexOutOfBoundsException e) { return x.t.length()==0?null:x.t.append("дальше не разобрано\n").toString(); }
    }

    private void line(String name,Object v) { t.append(name).append(": ").append(v).append('\n'); }
    private int u8(int o) { if(o>=end)throw new IndexOutOfBoundsException();return r[o]&255; }
    private int u16(int o) { return u8(o)<<8|u8(o+1); }
    private static String yes(int v) { return v!=0?"да":"нет"; }
    private static String yes(boolean v) { return v?"да":"нет"; }
    private String hex(int o,int e) { StringBuilder s=new StringBuilder();for(int i=o;i<e;i++)s.append(i==o?"":" ").append(String.format("%02X",u8(i)));return s.toString(); }
    private static String pick(int v,String... all) { return v<all.length?all[v]:""+v; }

    // ---------- RR ----------
    private boolean rr(boolean pseudo) {
        int o=pseudo?1:0;
        if(end<o+2||(r[o]&15)!=6)return false;
        int type=u8(o+1),p=o+2,stop=pseudo?Math.min(end,1+(u8(0)>>2)):end;
        switch(type) {
            case 0x19: line("Cell Allocation",frequencies(p,false));access(p+16);return true;
            case 0x1a: line("BA List",frequencies(p,false));ncc(p+16);access(p+17);return true;
            case 0x02: line("BA List",frequencies(p,false));access(p+16);return true;
            case 0x03: line("BA List",frequencies(p,true));return true;
            case 0x1d: case 0x05: line("BA List (SACCH)",frequencies(p,false));return true;
            case 0x06: line("BA List (SACCH)",frequencies(p,true));return true;
            case 0x07: return quater(p);
            case 0x1b:
                line("Cell Identity",u16(p));area(p+2);control(p+7);options(p+10,false);selection(p+11);access(p+13);
                rest3(new Reader(p+16,end));return true;
            case 0x1c: return four(p,stop);
            case 0x1e: line("Cell Identity",u16(p));area(p+2);options(p+7,true);ncc(p+8);return true;
            case 0x00: return thirteen(new Reader(p,end));
            case 0x15: return report(p);
            case 0x3f: case 0x39: return assigned(p,type==0x39,stop);
            case 0x3a:
                line("Page Mode",page(u8(p)));
                for(int i=0;i<4;i++) { int q=p+1+4*i;t.append('[').append(i).append("]\n");reference("  ",q);line("  T3122",u8(q+3)+" с"); }
                return true;
            case 0x2e: channel("",p);line("Power Level",u8(p+3)&31);elements(p+4);return true;
            case 0x2b: {
                int a=u8(p);line("Target BCCH ARFCN",(a&0xc0)<<2|u8(p+1));line("Target BSIC",""+(a>>3&7)+(a&7)+" (NCC "+(a>>3&7)+", BCC "+(a&7)+")");
                channel("",p+2);line("Handover Reference",u8(p+5));int c=u8(p+6);line("Power Level",c&31);line("Handover Access",(c&128)!=0?"не обязателен":"обязателен");
                elements(p+7);return true;
            }
            case 0x29: case 0x2c: case 0x2f: case 0x28: case 0x12: line("RR Cause",cause(u8(p)));elements(p+1);return true;
            case 0x0d: line("RR Cause",cause(u8(p)));elements(p+1);return true;
            case 0x2d: line("Timing Advance",advance(u8(p)));return true;
            case 0x35: { int v=u8(p);line("Cipher Algorithm",(v&1)!=0?"A5/"+((v>>1&7)+1):"без шифрования");line("IMEISV Request",yes(v&16));return true; }
            case 0x32: if(p<end&&u8(p)==0x17)line("Mobile Identity","IMEISV (скрыт)");else t.append("Полей нет\n");return true;
            case 0x16: { int n=u8(p);if(n==3)classmark(p+1);else line("Classmark 2",hex(p+1,p+1+n));elements(p+1+n);return true; }
            case 0x13: t.append("Полей нет\n");return true;
            case 0x34: {
                line("TLLI",hex(p,p+4).replace(" ",""));area(p+4);line("RAC",u8(p+9));
                line("Suspension Cause",GsmDed.suspension(r,p,end)[1].replace("GPRS приостановлен: ",""));if(end>p+12&&u8(p+11)==1)line("Service Support",u8(p+12));return true;
            }
            default: return false;
        }
    }
    private static String cause(int c) { String s=Causes.radio(c);return s.startsWith("#")?s:"#"+c+" "+s; }
    private static String advance(int v) { return v>63?""+v:v+" (≈"+Math.round(v*553.5)+" м)"; }
    private String page(int v) { return pick(v&3,"обычный","расширенный","перегруппировка","как прежде"); }
    private String frequencies(int o,boolean ext) {
        u8(o+15);
        TreeSet<Integer> s=new TreeSet<>();String f=GsmRrScan.frequencies(r,o,ext,s);
        return f==null?hex(o,o+16):s.isEmpty()?"пусто":s.size()+" · "+s.toString().replaceAll("[\\[\\]]","");
    }
    private void area(int o) { u8(o+4);line("PLMN",GsmMm.plmn(r,o));line("LAC",u16(o+3)); }
    private void ncc(int o) { StringBuilder s=new StringBuilder();for(int i=0;i<8;i++)if((u8(o)>>i&1)!=0)s.append(s.length()==0?"":", ").append(i);line("NCC Permitted",s); }
    private static final int[] SPREAD={3,4,5,6,7,8,9,10,11,12,14,16,20,25,32,50};
    private void access(int o) {
        int a=u8(o),c=u8(o+1)<<8|u8(o+2);
        line("Max Retrans",pick(a>>6,"1","2","4","7"));line("Tx-integer",SPREAD[a>>2&15]+" слотов");
        line("Cell Barred",yes(a&2));line("Call Re-establishment",(a&1)!=0?"запрещено":"разрешено");
        line("Emergency Call",(c>>10&1)==0?"всем":"только классам 11–15");
        StringBuilder s=new StringBuilder();for(int i=0;i<16;i++)if(i!=10&&(c>>i&1)!=0)s.append(s.length()==0?"":", ").append(i);
        line("Barred Access Classes",s.length()==0?"нет":s);
    }
    private void control(int o) {
        int a=u8(o),b=u8(o+1),c=u8(o+2);
        line("Attach/Detach (ATT)",yes(a&64));line("BS-AG-BLKS-RES",a>>3&7);
        line("CCCH-CONF",pick(a&7,"1 CCCH","1 CCCH + SDCCH","2 CCCH","3","3 CCCH","5","4 CCCH"));
        line("BS-PA-MFRMS",(b&7)+2);line("T3212",c==0?"выключен":c*6+" мин");
    }
    private void options(int o,boolean sacch) {
        int a=u8(o);
        line("Power Control Indicator",yes(a&64));line("DTX UL",pick(a>>4&3,"можно","нужно","нельзя","3"));line("Radio Link Timeout",4*((a&15)+1)+" блоков SACCH");
    }
    private void selection(int o) {
        int a=u8(o),b=u8(o+1);
        line("Cell Reselect Hysteresis",(a>>5)*2+" дБ");line("MS-TXPWR-MAX-CCH","уровень "+(a&31));line("NECI",yes(b&64));line("RXLEV-ACCESS-MIN",-110+(b&63)+" дБм");
    }
    private void cell2(Reader b) {
        if(b.high()) {
            line("Cell Bar Qualify",b.get(1));line("CELL_RESELECT_OFFSET",b.get(6)*2+" дБ");int v=b.get(3);
            line("TEMPORARY_OFFSET",v==7?"∞":v*10+" дБ");v=b.get(5);line("PENALTY_TIME",v==31?"минус к C2":(v+1)*20+" с");
        }
        if(b.high())line("Power Offset",b.get(2)*2+" дБ");
    }
    private void gprs(Reader b) { boolean g=b.high();line("GPRS",yes(g));if(g) { line("RA Colour",b.get(3));line("SI13 Position",b.get(1)==0?"BCCH Norm":"BCCH Ext"); } }
    private void rest3(Reader b) {
        cell2(b);
        line("SI2ter",yes(b.high()));line("Early Classmark Sending",yes(b.high()));
        if(b.high())line("Scheduling (SI9)",b.get(3));
        gprs(b);line("3G Early Classmark Sending Restriction",yes(!b.high()));
        if(b.high())line("SI2quater","BCCH "+(b.get(1)==0?"Norm":"Ext"));
    }
    private boolean four(int p,int stop) {
        area(p);selection(p+5);access(p+7);int q=p+10;
        if(q<stop&&u8(q)==0x64) { t.append("CBCH\n");channel("  ",q+1);q+=4; }
        if(q<stop&&u8(q)==0x72) { line("CBCH Mobile Allocation",allocation(q+2,u8(q+1)));q+=2+u8(q+1); }
        Reader b=new Reader(q,end);cell2(b);gprs(b);return true;
    }
    private boolean quater(int p) {
        GsmSysInfo.Si2quater q=GsmSysInfo.si2quater(r,p,end-p);
        if(q==null)return false;
        line("Index / Count",q.index+" / "+q.count);
        if(q.qsearchI>=0)line("Qsearch_I",GsmSysInfo.qsearch(q.qsearchI));
        if(q.fddQoffset>=0) { line("FDD_Qoffset",GsmSysInfo.fddQoffset(q.fddQoffset));line("FDD_Qmin",GsmSysInfo.FDD_QMIN[q.fddQmin]+" дБ"); }
        if(q.fddRscpMin>=0)line("FDD_RSCPmin",-114+2*q.fddRscpMin+" дБм");
        for(GsmSysInfo.Utran u:q.utran) {
            StringBuilder s=new StringBuilder();for(int c:u.cells)s.append(s.length()==0?"":", ").append(c&511);
            line("UARFCN "+u.uarfcn,s.length()==0?"любые соты":"PSC "+s);
        }
        if(q.geranPriority>=0) { line("GERAN Priority",q.geranPriority);line("THRESH_Priority_Search",q.threshPrioSearch);line("THRESH_GSM_low",q.threshGsmLow==15?"всегда":2*q.threshGsmLow+" дБ"); }
        if(q.utranPriority>=0) { line("UTRAN Priority",q.utranPriority);line("  THRESH_UTRAN",q.utranThresh+" дБ");line("  QRXLEVMIN",q.utranQrxlevmin+" дБм"); }
        for(GsmSysInfo.Eutran e:q.eutran) {
            line("EARFCN",e.earfcn.toString().replaceAll("[\\[\\]]",""));
            if(e.priority>=0)line("  Priority",e.priority);
            line("  THRESH_E-UTRAN_high",e.threshHigh+" дБ");if(e.threshLow>=0)line("  THRESH_E-UTRAN_low",e.threshLow+" дБ");
            if(e.qrxlevmin!=Integer.MIN_VALUE)line("  QRXLEVMIN",e.qrxlevmin+" дБм");
        }
        return true;
    }
    private boolean thirteen(Reader b) {
        if(!b.high()) { line("GPRS","нет");return true; }
        line("BCCH_CHANGE_MARK",b.get(3));line("SI_CHANGE_FIELD",b.get(4));
        if(b.opt()) {
            line("SI13_CHANGE_MARK",b.get(2));t.append("GPRS Mobile Allocation\n");line("  HSN",b.get(6));
            while(b.opt())line("  RFL",b.get(4));
            StringBuilder s=new StringBuilder();
            if(b.get(1)==0) { int n=b.get(6)+1;for(int i=0;i<n;i++)if(b.get(1)==1)s.append(s.length()==0?"":", ").append(n-i); }
            else while(b.opt())s.append(s.length()==0?"":", ").append(b.get(6));
            line("  MA Index",s);
        }
        if(b.opt()) { line("PBCCH","есть");b.rest();return true; }
        line("RAC",b.get(8));line("SPGC_CCCH_SUP",yes(b.get(1)));int v=b.get(3);line("PRIORITY_ACCESS_THR",v==0?"доступ закрыт":v>=3&&v<=6?"приоритеты 1…"+(v-2):""+v);
        line("NETWORK_CONTROL_ORDER","NC"+b.get(2));line("NMO",pick(b.get(2),"I","II","III","?"));line("T3168",(b.get(3)+1)*500+" мс");
        line("T3192",new int[]{500,1000,1500,0,80,120,160,200}[b.get(3)]+" мс");v=b.get(3);line("DRX_TIMER_MAX",(v==0?0:1<<v-1)+" с");
        line("ACCESS_BURST_TYPE",b.get(1)==0?"8 бит":"11 бит");line("CONTROL_ACK_TYPE",b.get(1)==0?"4 access burst":"блок RLC/MAC");line("BS_CV_MAX",b.get(4));
        if(b.opt())line("PAN_DEC / INC / MAX",b.get(3)+" / "+b.get(3)+" / "+4*(b.get(3)+1));
        if(b.opt()) {
            int stop=b.p+7;stop+=b.get(6);
            boolean e=b.opt();line("EGPRS",yes(e));
            if(e) { line("  EGPRS_PACKET_CHANNEL_REQUEST",b.get(1)==0?"есть на RACH":"нет");line("  BEP_PERIOD",b.get(4)); }
            line("PFC_FEATURE_MODE",yes(b.get(1)));line("DTM_SUPPORT",yes(b.get(1)));line("BSS_PAGING_COORDINATION",yes(b.get(1)));
            if(b.p<stop)line("CCN_ACTIVE",yes(b.get(1)));if(b.p<stop)line("NW_EXT_UTBF",yes(b.get(1)));
            b.p=stop;
        }
        line("ALPHA",b.get(4)/10f);line("T_AVG_W",b.get(5));line("T_AVG_T",b.get(5));line("PC_MEAS_CHAN",b.get(1)==0?"BCCH":"PDCH");line("N_AVG_I",b.get(4));
        return true;
    }
    private boolean report(int p) {
        u8(p+15);
        int a=u8(p),c=u8(p+1),d=u16(p+2);boolean ok=(c&64)==0;
        line("BA-USED",a>>7);line("DTX-USED",yes(a&64));line("MEAS-VALID",yes(ok));
        if(ok) {
            line("RXLEV-FULL",level(a&63));line("RXLEV-SUB",level(c&63));
            line("RXQUAL-FULL",quality(d>>12&7));line("RXQUAL-SUB",quality(d>>9&7));
        }
        int n=d>>6&7;line("NO-NCELL",n==7?"нет данных":n);
        if(n<7) { Reader b=new Reader(p+2,p+16);b.p=10;for(int i=0;i<n;i++) { int l=b.get(6),f=b.get(5),s=b.get(6);line("  BCCH "+f,"BSIC "+(s>>3)+(s&7)+" · "+level(l)); } }
        return true;
    }
    private static String level(int v) { return v==0?"≤ −111 дБм":(-111+v)+" дБм"; }
    private static String quality(int v) { return v+" (BER "+pick(v,"< 0,2","0,2–0,4","0,4–0,8","0,8–1,6","1,6–3,2","3,2–6,4","6,4–12,8","> 12,8")+" %)"; }
    private void reference(String pad,int o) {
        int a=u8(o),v=u16(o+1);
        line(pad+"Request Reference",(a==0x7f?"запрос 11 бит":GsmDed.channelRequest(a,0)[1])+" · T1' "+(v>>11)+", T3 "+(v>>5&63)+", T2 "+(v&31));
    }
    private boolean assigned(int p,boolean two,int stop) {
        int m=u8(p);line("Page Mode",page(m));
        if(!two) {
            boolean tbf=(m&16)!=0;line("Assignment",tbf?(m&32)!=0?"TBF вниз":"TBF вверх":"выделенный канал");channel("",p+1,tbf);
            reference("",p+4);line("Timing Advance",advance(u8(p+7)));p+=8;
        } else {
            for(int i=0;i<2;i++) { t.append('[').append(i).append("]\n");channel("  ",p+1+7*i);reference("  ",p+4+7*i);line("  Timing Advance",advance(u8(p+7+7*i))); }
            p+=15;
        }
        int n=u8(p++);if(n>0)line("Mobile Allocation",allocation(p,n));p+=n;
        if(p<stop&&u8(p)==0x7c) { start("Starting Time",u16(p+1));p+=3; }
        if(!two)offer(new Reader(p,end));
        return true;
    }
    private void start(String name,int v) { line(name,"T1' "+(v>>11)+", T3 "+(v>>5&63)+", T2 "+(v&31)); }
    /** IA Rest Octets, 10.5.2.16. */
    private void offer(Reader b) {
        boolean first=b.high(),second=b.high();int from=t.length();
        if(!first&&!second)return;
        if(!first) {
            if(b.get(2)!=0) { b.rest();return; }
            t.append("EGPRS Packet Uplink Assignment\n");line("  Extended RA",b.get(5));
            if(b.opt()) { StringBuilder s=new StringBuilder();do s.append(s.length()==0?"":", ").append(pick(b.get(4),TECH));while(b.opt());line("  Access Technologies Request",s); }
            if(b.get(1)==1) {
                line("  TFI",b.get(5));line("  Polling",yes(b.get(1)));
                if(b.get(1)==1) { b.whole(from);return; }
                line("  USF",b.get(3));line("  USF Granularity",b.get(1)==0?"1 блок":"4 блока");if(b.opt()) { line("  P0",b.get(4)*2+" дБ");b.get(1); }
                line("  Channel Coding",GsmAccess.mcs(b.get(4),true));b.get(1);if(b.opt())line("  BEP_PERIOD2",b.get(4));
                line("  Resegment",yes(b.get(1)));line("  Window Size",64+32*b.get(5));alpha("  ",b);if(b.opt())line("  Timing Advance Index",b.get(4));
                if(b.opt())start("  TBF Starting Time",b.get(16));
            } else { alpha("  ",b);start("  TBF Starting Time",b.get(16));line("  Radio Blocks",b.get(2)+1);if(b.opt()) { line("  P0",b.get(4)*2+" дБ");b.get(2); } }
        } else if(!second) { b.rest();return; }
        else if(b.get(1)==1) { b.rest();return; }
        else if(b.get(1)==0) {
            t.append("Packet Uplink Assignment\n");
            if(b.get(1)==1) {
                line("  TFI",b.get(5));line("  Polling",yes(b.get(1)));
                if(b.get(1)==1) { b.whole(from);return; }
                line("  USF",b.get(3));line("  USF Granularity",b.get(1)==0?"1 блок":"4 блока");if(b.opt()) { line("  P0",b.get(4)*2+" дБ");b.get(1); }
                line("  Channel Coding",GsmAccess.mcs(b.get(2),false));b.get(1);alpha("  ",b);if(b.opt())line("  Timing Advance Index",b.get(4));
                if(b.opt())start("  TBF Starting Time",b.get(16));
            } else { alpha("  ",b);if(b.get(2)!=1) { b.whole(from);return; }start("  TBF Starting Time",b.get(16));if(b.high()) { line("  P0",b.get(4)*2+" дБ");b.get(2); } }
            if(b.high())line("  Extended RA",b.get(5));
        } else {
            t.append("Packet Downlink Assignment\n");line("  TLLI",b.word());
            if(b.opt()) { line("  TFI",b.get(5));line("  RLC Mode",b.get(1)==0?"с подтверждением":"без подтверждения");alpha("  ",b);line("  Polling",yes(b.get(1)));b.get(1); }
            if(b.opt())line("  Timing Advance Index",b.get(4));if(b.opt())start("  TBF Starting Time",b.get(16));if(b.opt()) { line("  P0",b.get(4)*2+" дБ");b.get(2); }
            if(b.high()) { line("  Window Size",64+32*b.get(5));line("  Link Quality Measurement Mode",b.get(2));if(b.opt())line("  BEP_PERIOD2",b.get(4)); }
        }
        b.tail();
    }
    private void alpha(String pad,Reader b) { if(b.opt())line(pad+"ALPHA",b.get(4)/10f);line(pad+"GAMMA",b.get(5)*2+" дБ"); }
    private void channel(String pad,int o) { channel(pad,o,false); }
    private void channel(String pad,int o,boolean packet) { u8(o+2);line(pad+"Channel",GsmDed.channel(r,o,new StringBuilder(),packet)); }
    /** Numbers of the frequencies in the cell allocation, from 1. */
    private String allocation(int o,int n) { StringBuilder s=new StringBuilder();if(n>0)u8(o+n-1);for(int i=0;i<8*n;i++)if((r[o+n-1-i/8]>>i%8&1)!=0)s.append(s.length()==0?"":", ").append(i+1);return "частоты № "+s; }
    private void classmark(int o) {
        int a=u8(o),b=u8(o+1),c=u8(o+2);
        t.append("Classmark 2\n");line("  Revision",pick(a>>5&3,"Phase 1","Phase 2","R99+","3"));line("  Early Classmark Sending",yes(a&16));
        line("  RF Power Class",(a&7)+1);line("  Pseudo-synchronisation",yes(b&64));line("  SMS",yes(b&8));line("  CM3",yes(c&128));line("  LCS VA",yes(c&32));
        line("  A5/1",(a&8)==0?"есть":"нет");line("  A5/2",(c&1)!=0?"есть":"нет");line("  A5/3",(c&2)!=0?"есть":"нет");
    }
    private static final double[] AMR={4.75,5.15,5.9,6.7,7.4,7.95,10.2,12.2};
    private void codecs(int o,int n) {
        t.append("MultiRate Configuration\n");int a=u8(o),s=u8(o+1),k=0;StringBuilder m=new StringBuilder();
        if(a>>5!=1) { line("  ",hex(o,o+n));return; }
        for(int i=0;i<8;i++)if((s>>i&1)!=0) { m.append(m.length()==0?"":" / ").append(String.format(Locale.ROOT,"%s",AMR[i]));k++; }
        line("  AMR",m+" кбит/с");line("  Noise Suppression",(a&16)==0?"можно":"нельзя");if((a&8)!=0)line("  Start Mode",(a&3)+1);
        Reader b=new Reader(o+2,o+n);if(n>2)b.get(2);
        for(int i=1;i<k&&n>2;i++)line("  Порог "+i,String.format(Locale.ROOT,"C/I %.1f дБ, гистерезис %.1f дБ",b.get(6)/2.,b.get(4)/2.));
    }
    private static String mode(int m) {
        String s=m==0?"сигнализация":m==1?"речь FR/HR":m==0x21?"речь EFR":m==0x41?"речь AMR":m==0x82?"речь AMR-WB":m==0xc1?"речь FR/HR, VAMOS":m==0xc2?"речь EFR, VAMOS":m==0xc3?"речь AMR, VAMOS":m==0xc5?"речь AMR-WB, VAMOS":null;
        return s==null?String.format("0x%02X",m):s;
    }
    /** Optional elements of the commands of a dedicated channel. */
    private void elements(int p) {
        while(p<end) {
            int i=u8(p);
            if(i==0x2b||i==0&&blank(p))return;
            if(i>>4==9) { line("Cipher Mode",(i&1)!=0?"A5/"+((i>>1&7)+1):"без шифрования");p++;continue; }
            if(i>>4==13) { line("Synchronization",pick(i&3,"без синхронизации","синхронный","предсинхронизация","псевдосинхронный"));p++;continue; }
            if(i>>4==12) { line("GPRS Resumption",yes(i&1));p++;continue; }
            if(i>=0x80) { line(String.format("IEI 0x%X-",i>>4),i&15);p++;continue; }
            if(i==0x63) { line("Channel Mode",mode(u8(p+1)));p+=2;continue; }
            if(i==0x66) { line("Channel Mode 2",mode(u8(p+1)));p+=2;continue; }
            if(i>=0x11&&i<=0x18&&i!=0x13) { line("Channel Set "+(i-0x10)+" Mode",mode(u8(p+1)));p+=2;continue; }
            if(i==0x7d) { line("Timing Advance",advance(u8(p+1)));p+=2;continue; }
            if(i==0x7c) { start("Starting Time",u16(p+1));p+=3;continue; }
            if(i==0x1c||i==0x1d||i==0x64) { channel(i==0x64?"Второй канал · ":"До момента · ",p+1);p+=4;continue; }
            if(i==0x62) { line("Cell Channel Description",frequencies(p+1,false));p+=17;continue; }
            if(i==0x1e||i==0x69) { line(i==0x69?"Frequency Channel Sequence":"Frequency Channel Sequence (до момента)",hex(p+1,p+10));p+=10;continue; }
            int n=u8(p+1),o=p+2;if(o+n>end)throw new IndexOutOfBoundsException();
            if(i==0x72)line("Mobile Allocation",allocation(o,n));
            else if(i==0x21)line("Mobile Allocation (до момента)",allocation(o,n));
            else if(i==0x03&&n>=2)codecs(o,n);
            else if((i==0x05||i==0x19)&&n==16)line("Frequency List",frequencies(o,false));
            else if(i==0x20)line("Classmark 3",hex(o,o+n));
            else if(i==0x77&&n>=2&&(u8(o)>>5)==3) { Reader b=new Reader(o,o+n);b.get(3);line("Redirect to LTE",b.opt()?"EARFCN "+b.get(16):"да"); }
            else line(String.format("IEI 0x%02X",i),n==0?"пусто":hex(o,o+n));
            p=o+n;
        }
    }
    private boolean blank(int p) { for(int i=p;i<end;i++)if(r[i]!=0)return false;return true; }

    // ---------- RLC/MAC ----------
    private boolean packet(boolean up) {
        if(end<3||u8(0)>>6!=1)return false;
        Reader b=new Reader(1,end);int type=b.get(6),from;
        if(!up) {
            int h=u8(0);if((h&8)!=0)line("RRBP",pick(h>>4&3,"N+13","N+17 или 18","N+21 или 22","N+26")+" кадров");line("USF",h&7);
            line("Page Mode",page(b.get(2)));
        } else if((u8(0)&1)!=0)line("Retry",1);
        from=t.length();
        if(up)switch(type) {
            case 1: line("TLLI",b.word());line("CTRL_ACK",b.get(2));break;
            case 5:
                if(b.opt())line("Access Type",pick(b.get(2),"двухфазный","ответ на пейджинг","обновление соты","MM"));
                if(b.get(1)==0)flow(b);else line("TLLI",b.word());
                if(b.opt())capability(b);
                request(b);if(b.opt())b.get(2);
                line("C_VALUE",-110+b.get(6)+" дБм");if(b.opt())line("SIGN_VAR",b.get(6)/4f+" дБ²");interference(b);
                if(b.p<b.bits&&b.opt()) {
                    if(b.opt())bep(b);
                    if(b.opt())for(int i=0;i<8;i++)if(b.opt())line((b.get(1)==0?"MEAN_BEP TS":"I_LEVEL TS")+i,b.get(4));
                    if(b.opt())line("PFI",b.get(7));line("Additional MS RAC Available",yes(b.get(1)));line("Retransmission Of PRR",yes(b.get(1)));
                }
                break;
            case 8:
                line("DL TFI",b.get(5));line("MS Out Of Memory",yes(b.get(1)));
                if(b.opt()) {
                    bep(b);
                    line("C_VALUE",-110+b.get(6)+" дБм");
                    if(b.opt())interference(b);
                    if(b.opt())for(int i=0;i<8;i++)if(b.opt())line("MEAN_BEP TS"+i,b.get(4));
                }
                if(b.opt())request(b);if(b.opt())line("PFI",b.get(7));if(b.opt()) { int n=b.get(6)+1;b.skip(n); }
                blocks(b);break;
            case 11: if(b.opt())line("TLLI",b.word());else flow(b);capability(b);break;
            default: b.rest();return true;
        }
        else switch(type) {
            case 2:
                if(b.opt())line("Persistence Level",b.hexed(4));address(b);if(b.opt())return partly(b,from);
                line("MAC Mode",b.get(2));line("RLC Mode",b.get(1)==0?"с подтверждением":"без подтверждения");line("Control Ack",yes(b.get(1)));
                slots("Timeslots",b.get(8));timing(b);if(b.opt()) { line("P0",b.get(4)*2+" дБ");b.get(2); }
                if(b.opt())frequency(b);if(b.opt())line("DL TFI",b.get(5));if(b.opt())power(b);if(b.opt())begin(b);
                if(b.opt())return partly(b,-1);
                if(b.opt()) {
                    if(b.opt())line("Window Size",64+32*b.get(5));line("Link Quality Measurement Mode",b.get(2));if(b.opt())line("BEP_PERIOD2",b.get(4));
                }
                break;
            case 7:
                if(b.opt())return partly(b,from);flow(b);
                if(!b.opt()||b.get(2)!=0||b.opt())return partly(b,from);
                line("Channel Coding UL",GsmAccess.mcs(b.get(4),true));line("Resegment",yes(b.get(1)));
                if(b.opt())line("DL Window Size",64+32*b.get(5));if(b.opt())line("UL Window Size",64+32*b.get(5));
                line("Link Quality Measurement Mode",b.get(2));timing(b);if(b.opt())b.skip(7);if(b.opt())b.skip(2);
                line("RLC Mode DL",b.get(1)==0?"с подтверждением":"без подтверждения");line("Control Ack",yes(b.get(1)));
                if(b.opt())line("DL TFI",b.get(5));if(b.opt())line("UL TFI",b.get(5));slots("DL Timeslots",b.get(8));
                if(b.opt())frequency(b);if(b.opt())return partly(b,-1);dynamic(b,false);break;
            case 4:
                address(b);line("Type Of Ack",b.get(1)==0?"4 access burst":"блок RLC/MAC");break;
            case 5:
                address(b);if(b.opt()||b.opt())return partly(b,from);
                if(b.get(1)==0) { advances(b);power(b); } else if(b.get(1)==0)advances(b);else power(b);
                break;
            case 13: if(b.opt())return partly(b,from);flow(b);if(b.opt())return partly(b,from);b.get(3);line("Container Index",b.get(5));line("Container",hex(b.from+b.p/8,end));return true;
            case 8: if(b.opt())return partly(b,from);flow(b);line("UL Release",yes(b.get(1)));line("DL Release",yes(b.get(1)));line("Release Cause",pick(b.get(4),"обычная","1","ненормальная")); break;
            case 9:
                if(b.get(2)!=0)return partly(b,from);line("UL TFI",b.get(5));
                if(b.opt()) {
                    if(b.get(2)!=0)return partly(b,from);
                    line("Channel Coding UL",GsmAccess.mcs(b.get(4),true));line("Resegment",yes(b.get(1)));line("Pre-emptive",yes(b.get(1)));line("PRR Retransmission Request",yes(b.get(1)));line("ARAC Retransmission Request",yes(b.get(1)));
                    if(b.opt())line("Contention Resolution TLLI",b.word());line("TBF_EST",yes(b.get(1)));if(b.opt())timing(b);if(b.opt())line("Extended Timing Advance",b.get(2));
                    if(b.opt())power(b);if(b.opt()) { int n=b.get(6)+1;b.skip(n); }
                    blocks(b);
                } else {
                    line("Channel Coding UL",GsmAccess.mcs(b.get(2),false));line("Final Ack",yes(b.get(1)));line("SSN",b.get(7));int n=0;for(int i=0;i<64;i++)n+=b.get(1);line("Принято блоков",n+" из 64");
                    if(b.opt())line("Contention Resolution TLLI",b.word());b.rest();return true;
                }
                break;
            case 10: {
                if(b.opt())line("Persistence Level",b.hexed(4));address(b);
                if(b.opt()) {
                    if(b.get(2)!=0)return partly(b,from);
                    if(b.opt())line("Contention Resolution TLLI",b.word());if(b.opt())return partly(b,-1);
                    line("Channel Coding UL",GsmAccess.mcs(b.get(4),true));line("Resegment",yes(b.get(1)));line("Window Size",64+32*b.get(5));
                    if(b.opt())while(b.opt())b.get(4);
                    line("ARAC Retransmission Request",yes(b.get(1)));line("TLLI Block Channel Coding",b.get(1)==0?"MCS-1":"как у данных");if(b.opt())line("BEP_PERIOD2",b.get(4));timing(b);if(b.opt())b.get(2);
                } else { line("Channel Coding UL",GsmAccess.mcs(b.get(2),false));b.get(1);timing(b); }
                if(b.opt())frequency(b);
                if(b.get(2)!=1)return partly(b,-1);dynamic(b,true);break;
            }
            case 35: if(b.opt())slots("Timeslots Available",b.get(8));break;
            default: b.rest();return true;
        }
        b.tail();return true;
    }
    /** A branch without a reading: from ≥ 0 drops the fields that belong to it. */
    private boolean partly(Reader b,int from) { if(from>=0)b.whole(from);else b.rest();return true; }
    private void flow(Reader b) { boolean down=b.get(1)==1;line(down?"DL TFI":"UL TFI",b.get(5)); }
    private void address(Reader b) {
        if(b.get(1)==0) { flow(b);return; }
        if(b.get(1)==0) { line("TLLI",b.word());return; }
        if(b.get(1)==0)line("TQI",b.hexed(4));else { b.get(1);start("Packet Request Reference · "+b.get(11),b.get(16)); }
    }
    private void timing(Reader b) { if(b.opt())line("Timing Advance",advance(b.get(6)));if(b.opt()) { line("Timing Advance Index",b.get(4));line("Timing Advance Timeslot",b.get(3)); } }
    /** Of both directions. */
    private void advances(Reader b) { timing(b);if(b.opt()) { line("DL Timing Advance Index",b.get(4));line("DL Timing Advance Timeslot",b.get(3)); } }
    private void power(Reader b) { line("ALPHA",b.get(4)/10f);for(int i=0;i<8;i++)if(b.opt())line("GAMMA TS"+i,b.get(5)*2+" дБ"); }
    private void begin(Reader b) { if(b.opt())line("Starting Frame","N+"+b.get(13));else start("Starting Time",b.get(16)); }
    private void slots(String name,int v) { StringBuilder s=new StringBuilder();for(int i=0;i<8;i++)if((v>>7-i&1)!=0)s.append(s.length()==0?"":", ").append(i);line(name,s.length()==0?"нет":s); }
    private void bep(Reader b) {
        if(b.opt()) { line("GMSK_MEAN_BEP",GsmAccess.bep(b.get(5)));line("GMSK_CV_BEP",b.get(3)); }
        if(b.opt()) { line("8PSK_MEAN_BEP",GsmAccess.bep(b.get(5)));line("8PSK_CV_BEP",b.get(3)); }
    }
    private void interference(Reader b) { for(int i=0;i<8;i++)if(b.opt())line("I_LEVEL TS"+i,b.get(4)); }
    private void request(Reader b) {
        line("Peak Throughput Class",b.get(4));line("Radio Priority",b.get(2)+1);line("RLC Mode",b.get(1)==0?"с подтверждением":"без подтверждения");
        line("LLC PDU Type",b.get(1)==0?"SACK или ACK":"другой");int n=b.get(16);line("RLC Octets",n==0?"сколько угодно":n);
    }
    private static final String[] TECH={"GSM P","GSM E","GSM R","GSM 1800","GSM 1900","GSM 450","GSM 480","GSM 850","GSM 750","GSM T 380","GSM T 410","11","GSM 710","GSM T 810"};
    private void capability(Reader b) {
        StringBuilder s=new StringBuilder();
        do {
            int v=b.get(4),n=b.get(7);s.append(s.length()==0?"":", ").append(v==15?"и другие":pick(v,TECH));b.skip(n);
        } while(b.opt());
        line("MS Radio Access Capability",s);
    }
    private void frequency(Reader b) {
        line("TSC",b.get(3));
        switch(b.get(2)) {
            case 0: line("ARFCN",b.get(10));break;
            case 1: line("MAIO",b.get(6));line("MA Number",b.get(4));if(b.opt()) { line("Change Mark 1",b.get(2));if(b.opt())b.get(2); }break;
            case 2: {
                line("MAIO",b.get(6));line("HSN",b.get(6));while(b.opt())b.get(4);
                StringBuilder s=new StringBuilder();
                if(b.get(1)==0) { int n=b.get(6)+1;for(int i=0;i<n;i++)if(b.get(1)==1)s.append(s.length()==0?"":", ").append(n-i); }
                else while(b.opt())s.append(s.length()==0?"":", ").append(b.get(6));
                line("Mobile Allocation","частоты № "+s);break;
            }
            default: line("MAIO",b.get(6));line("HSN",b.get(6));b.skip(8*(b.get(4)+3));
        }
    }
    private void dynamic(Reader b,boolean assignment) {
        line("Extended Dynamic Allocation",yes(b.get(1)));if(b.opt()) { line("P0",b.get(4)*2+" дБ");b.get(1); }
        line("USF Granularity",b.get(1)==0?"1 блок":"4 блока");if(assignment&&b.opt())line("UL TFI",b.get(5));
        if(b.opt())line("RLC Data Blocks Granted",b.get(8));if(b.opt())begin(b);
        boolean power=b.opt();if(power)line("ALPHA",b.get(4)/10f);
        for(int i=0;i<8;i++)if(b.opt())line("USF TS"+i,b.get(3)+(power?", GAMMA "+b.get(5)*2+" дБ":""));
    }
    /** EGPRS Ack/Nack Description, 12.3.1: without a length it takes the rest of the block. */
    private void blocks(Reader b) {
        boolean sized=b.opt();int stop=b.bits;if(sized)stop=b.get(8)+b.p;
        if(stop>b.bits)throw new IndexOutOfBoundsException();
        line("Final Ack",yes(b.get(1)));line("Beginning Of Window",yes(b.get(1)));line("End Of Window",yes(b.get(1)));line("SSN",b.get(11));
        if(b.opt()) { int n=b.get(7);b.get(1);b.skip(n);line("Сжатая карта блоков",n+" бит"); }
        int n=stop-b.p,got=0;for(int i=0;i<n;i++)got+=b.get(1);
        if(n>0)line("Карта блоков","принято "+got+" из "+n);
    }

    private final class Reader {
        final int from,bits;int p;
        Reader(int from,int to) { this.from=from;bits=8*(Math.min(to,end)-from); }
        int get(int n) {
            if(p+n>bits)throw new IndexOutOfBoundsException();
            int v=0;for(int i=0;i<n;i++,p++)v=v<<1|r[from+p/8]>>7-p%8&1;
            return v;
        }
        void skip(int n) { if(p+n>bits)throw new IndexOutOfBoundsException();p+=n; }
        boolean opt() { return get(1)==1; }
        /** H of CSN.1: the bit differs from the padding. */
        boolean high() { return p<bits&&get(1)!=(0x2b>>8-(p%8==0?8:p%8)&1); }
        String word() { return hexed(8); }
        String hexed(int digits) { StringBuilder s=new StringBuilder();for(int i=0;i<digits;i++)s.append(Integer.toHexString(get(4)).toUpperCase(Locale.ROOT));return s.toString(); }
        /** Zeros of the extensions that are not there, then the padding. */
        private boolean padding() {
            for(int q=p;;q++) {
                int i=q;while(i<bits&&(r[from+i/8]>>7-i%8&1)==(0x2b>>7-i%8&1))i++;
                if(i==bits)return true;
                if((r[from+q/8]>>7-q%8&1)!=0)return false;
            }
        }
        /** What stays after the fields. */
        void tail() { if(!padding())rest(); }
        void rest() { if(!padding())line("Остаток, не разобран",hex(from+p/8,last())); }
        void whole(int at) { t.setLength(at);p=0;line("Вариант сообщения не разобран",hex(from,last())); }
        private int last() { int e=from+bits/8;while(e>from+p/8+1&&r[e-1]==0x2b)e--;return e; }
    }
}
