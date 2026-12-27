package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 5G pages in the look of NSG: of a 5G network of its own (SA) and of the 5G leg of an LTE anchor (NSA). Levels, grants, power
 * and rates come from the records of the modem (NrNative), without a modem the levels from Android; settings and sessions from
 * the messages. A dash stands for what nobody told.
 */
final class ExpertNr {
    private static final String NA=ExpertLte.NA;
    static final String[] TITLES={"NR Cell Graphing","NR Access Channel","NR Sessions","NR Dedicated Mode","NR CA Matrix DL","NR CA Matrix UL","NR Cell Table","NR Data Metrics","NR Link Details",
        "NR Cell Configurations","NR Signaling","Events","Signaling Analysis","Failure Analysis",LinkCheck.TITLE,Heat.TITLE};
    static final String[] KEYS={"graph","rach","sessions","dedicated","ca_dl","ca_ul","cells","data","details","config","signaling","events","flow","faults",LinkCheck.KEY,Heat.KEY};
    static final String[] NSA_TITLES={"NSA Cell Graphing","NSA Access Channel","NSA Sessions","NSA Dedicated Mode","EUTRA CA Matrix","NSA CA Matrix DL","NSA CA Matrix UL","NSA Dual Connectivity",
        "NSA Cell Table","NSA Data Metrics","NSA Link Details","NSA Cell Configurations","Signaling","Events","Signaling Analysis","Failure Analysis","VxLTE Analysis",LinkCheck.TITLE,Heat.TITLE};
    static final String[] NSA_KEYS={"graph","rach","sessions","dedicated","eutra","ca_dl","ca_ul","dual","cells","data","details","config","signaling","events","flow","faults","volte",LinkCheck.KEY,Heat.KEY};
    /** The pages Android has something for. */
    static final int[] ANDROID={0,6,9,14,15},NSA_ANDROID={0,8,11,17,18};
    private static final int DIM=ExpertLte.DIM,TEXT=ExpertLte.TEXT,GRID=ExpertLte.GRID,NONE=RadioState.NONE;
    private static final int[] LINES={0xff249dcc,0xffab6cd0,0xffffbc41};
    private static final RadioState.NrCell NO_CELL=new RadioState.NrCell();
    private final GraphPainter p;
    private final float w,d,screen;
    private final RadioState.Snap snap;
    private final RadioState.NrCell c;
    private final NrScan.View m;
    private final int slot;
    private final boolean nsa;
    private final OverviewHistory history;
    /** What the modem measures now; empty without it. */
    private final NrNative.View v;
    private final NrNative.Cc one;
    private final ExpertLte.Anchor lte;
    private final long now;
    private float y;

    static float draw(GraphPainter p,RadioState.Snap snap,OverviewHistory history,int slot,boolean nsa,int page,float width,float density,float screen) {
        return new ExpertNr(p,snap,history,slot,nsa,width,density,screen).draw(page);
    }
    private ExpertNr(GraphPainter p,RadioState.Snap snap,OverviewHistory history,int slot,boolean nsa,float w,float d,float screen) {
        this.p=p;this.snap=snap;this.history=history;this.slot=slot;this.nsa=nsa;this.w=w;this.d=d;this.screen=screen;
        now=snap==null?0:snap.nowMs;
        c=snap==null||snap.nr[slot]==null?NO_CELL:snap.nr[slot];
        m=snap==null||snap.nrModem[slot]==null?new NrScan.View():snap.nrModem[slot];
        v=snap==null||snap.nrNative[slot]==null?new NrNative.View():snap.nrNative[slot];
        one=v.primary()==null?new NrNative.Cc():v.primary();
        lte=nsa?ExpertLte.anchor(p,snap,history,slot,w,d):null;
    }

    /** Settings of the serving cell: of the 5G leg in NSA; in SA the SIB1 only while it is of the cell Android names. */
    private NrScan.Cell settings() {
        if(c.known()&&!c.sa)return m.scg!=null&&(m.scg.pci==NONE||c.pci==NONE||m.scg.pci==c.pci)?m.scg:null;
        if(m.sib!=null&&(c.nci<0||c.nci==m.sib.nci))return m.sib;
        return c.known()?null:m.scg;
    }

    private float draw(int page) {
        p.rect(0,0,w,Math.max(screen,720*d),0,ExpertLte.BG);
        y=3*d;
        Relief.card(p,d,3*d,y,w-3*d,y+82*d,8*d,ExpertLte.CARD);
        NrScan.Cell s=settings();
        int arfcn=c.arfcn!=NONE?c.arfcn:s!=null?s.ssb:NONE,pci=c.pci!=NONE?c.pci:s!=null?s.pci:NONE,band=band(s);
        String title=(nsa?NSA_TITLES:TITLES)[page],key=(nsa?NSA_KEYS:KEYS)[page];
        float q=w/4;
        if(c.ss[0]!=NONE)bar(2*q+4*d,y+17*d,q-8*d,18*d,power(c.ss[0]),powerColor(c.ss[0]));
        if(c.ss[2]!=NONE)bar(3*q+4*d,y+17*d,q-8*d,18*d,noise(c.ss[2]),noiseColor(c.ss[2]));
        String rsrp=metric(c.ss[0]," dBm"),sinr=metric(c.ss[2]," dB");
        grid(38,nsa?"SSB-ARFCN":"NR-ARFCN",number(arfcn),"PCI",number(pci),"SS-RSRP",rsrp,"SS-SINR",sinr);
        ExpertLte.trends(p,snap==null?null:snap.nrHistory[slot],now,w,d,y-38*d,(z,k)->z.nr[k==0?0:2]);
        p.observation("ss_rsrp",rsrp,y-9*d);p.observation("ss_sinr",sinr,y-9*d);
        String network=c.networkCode!=null?c.networkCode.replace(" "," / "):s!=null&&s.mcc!=null&&s.mnc!=null?s.mcc+" / "+s.mnc:NA;
        String name=band==NONE?NA:"n"+band;
        if(nsa)grid(40,"PLMN",lte.plmn,"Band",name,"TAC",lte.tac,"ECellID",lte.cellId);
        else grid(40,"PLMN",network,"Band",name,"TAC",number(c.tac!=NONE?c.tac:s==null?NONE:s.tac),"NCI",nci(s));
        y+=10*d;
        title(title);
        if(nsa?!v.active&&!c.known():!c.known()&&m.empty()&&page<TITLES.length-6)
            note(nsa?"Сейчас сота 5G снята: телефон только в LTE":"Сейчас SIM не в сети 5G");
        switch(key) {
            case "graph": chart();break;
            case "rach": access();break;
            case "sessions": if(nsa)y=ExpertLte.anchorSessions(p,snap,history,slot,w,d,y);else sessions();break;
            case "dedicated": dedicated();break;
            case "eutra": y=ExpertLte.anchorMatrix(p,snap,history,slot,w,d,y);break;
            case "ca_dl": matrix(false);break;
            case "ca_ul": matrix(true);break;
            case "dual": dual();break;
            case "cells": cells(s,arfcn,band);break;
            case "data": data();break;
            case "details": details();break;
            case "config": config(s,arfcn,band);break;
            case "signaling": signaling();break;
            case "events": y=ExpertLte.events(p,snap,slot,w,d,screen,y);break;
            case "flow": y=ExpertLte.flow(p,snap,slot,w,d,y);break;
            case "faults": y=ExpertLte.faults(p,snap,slot,w,d,y);break;
            // The voice of NSA goes through LTE.
            case "volte": y=ExpertLte.anchorVoice(p,snap,history,slot,w,d,screen,y);break;
            case LinkCheck.KEY: y=LinkCheck.draw(p,snap,slot,w,d,y);break;
            case Heat.KEY: y=Heat.draw(p,snap,slot,w,d,screen,y);break;
            default: throw new IllegalArgumentException("page");
        }
        return y+14*d;
    }

    private int band(NrScan.Cell s) { return c.band!=NONE?c.band:s==null?NONE:s.band; }
    private String nci(NrScan.Cell s) { long v=c.nci>=0?c.nci:s==null?-1:s.nci;return v<0?NA:Long.toString(v); }

    private static final int CYAN=0xff53bfe3,ROSE=0xfff0857c,YELLOW=0xffe6cf3f,ORANGE=0xffef8f2e,RED=0xffe34d51,VIOLET=0xffab6cd0;
    private RadioState.Snap points() {
        RadioState.Snap own=new RadioState.Snap();
        if(snap!=null) { own.nowMs=snap.nowMs;own.androidOnly=snap.androidOnly;own.near=snap.near;own.history[slot]=snap.nrHistory[slot];own.line=snap.history[slot];own.expertEvents=snap.expertEvents; }
        return own;
    }
    private void chart() {
        y=LinkCheck.strip(p,snap,slot,true,w,d,y);
        if(snap==null||!v.known) {
            y=ExpertLte.plot(p,points(),slot,w,d,screen,y,new String[]{"SS-RSRP","SS-RSRQ","SS-SINR"},LINES,new double[][]{{-140,-40},{-43,20},{-23,40}},
                new double[]{-60,-80,-100,-120},(q,k)->q.nr[k]);
            return;
        }
        // Scales of NSG: 0 to −150 dBm on the left goes with 60 to −40 dB, the power on the right.
        double[] level={-140,-40},noise={-20,35};
        y=ExpertLte.plot(p,points(),slot,w,d,screen,y,new String[]{"SS-RSRP","CSI-RSRP","SS-SINR","CSI-SINR","PUSCH TxPower"},new int[]{0xff249dcc,RED,0xffffbc41,0xffff8f20,VIOLET},
            new double[][]{level,level,noise,noise,{-30,26}},new double[]{-60,-80,-100,-120},(q,k)->k==0?q.nr[0]:k==1?q.leg[0]:k==2?q.nr[2]:k==3?q.leg[1]:q.leg[2]);
    }

    private void access() {
        NrNative.Rach a=v.rach==null?new NrNative.Rach():v.rach;
        String state=v.state!=null?v.state:text(m.rrc),reason=text(v.cause);
        grid(41,"RRC State",state,"Reason",reason);
        grid(41,"RACH SSB ID",number(a.ssb),"PRACH Tx Power",metric(a.power," dBm"));
        grid(41,"PRACH Config",number(a.config),"Preamble Format",text(a.format));
        grid(41,"Retry Counter",a.attempts==NONE?NA:Math.max(0,a.attempts-1)+(a.maxAttempts==NONE?"":" / "+a.maxAttempts),"Access Delay",metric(a.delay," ms"));
        grid(41,"Type",a.type!=null?a.type:text(a.event));
        grid(41,"Result",text(a.result));
        grid(41,"Timing Advance · RAR",number(a.ta),"Msg3 Tx Power",metric(a.msg3," dBm"));
        grid(41,"Preamble Index",number(a.preamble),"Target Power",metric(a.target," dBm"));
        int failed=v.ranOut[1]+v.ranOut[2];
        if(failed+v.ranOut[0]+v.beamFailures>0)grid(41,"Без RAR / без Msg4",v.ranOut[1]+" / "+v.ranOut[2],"Потеря луча",number(v.beamFailures),"Потеря синхр. UL",number(v.ranOut[0]));
        if(a.at>0)note("Доступ был "+Math.max(0,now-a.at)/1000+" с назад");
        if(!nsa)return;
        title("SCG");
        grid(41,"Added",v.known?""+v.added:NA,"Released",v.known?""+v.released:NA,"Failed",v.known?""+v.failed:NA,"Age",v.active?Math.max(0,now-v.since)/1000+" s":NA);
    }

    private static String percent(int v) { return v==NONE?NA:v+" %"; }
    private static String share(int[] a,int i) { double v=NrNative.share(a,i);return Double.isNaN(v)?NA:v>0&&v<1?"<1 %":Math.round(v)+" %"; }
    private static String rate(double mbps) { return mbps<0?NA:String.format(Locale.ROOT,"%.2f Mbps",mbps); }
    private static double mega(long bits) { return bits<0?-1:bits/1e6; }
    /** The first sound layer counts whole KB a second. */
    private static double phy(long kb,long second) { return kb<0?-1:(kb+Math.max(0,second))*8/1000.; }
    private static double sum(double a,double b) { return a<0&&b<0?-1:Math.max(0,a)+Math.max(0,b); }

    /** Pairs with bars under some of the values: name, value, the reading the bar belongs to or "". */
    private void meters(String... a) { y=p.place("meters",a[0],y);
        int n=a.length/3;float q=w/n;
        String[] cells=new String[2*n];
        for(int i=0;i<n;i++) {
            cells[2*i]=a[3*i];cells[2*i+1]=a[3*i+1];
            meterBar(a[3*i+2],a[3*i+1],i*q+4*d,y+17*d,q-8*d);
        }
        grid(42,cells);
    }
    private void meterBar(String kind,String value,float x,float at,float width) {
        if(kind.isEmpty())return;
        float part=kind.equals("CQI")?cqi(value):ExpertLte.meter(kind,value);
        if(part>=0)bar(x,at,width,18*d,part,kind.equals("CQI")?ExpertLte.CQI:ExpertLte.level(kind,value));
    }
    private static float cqi(String v) { try { return Math.min(1,Integer.parseInt(v.split(" ")[0])/15f); } catch(NumberFormatException e) { return -1; } }

    private void dedicated() {
        grid(42,"Grants DL/RBs",one.dlGrants==NONE?NA:one.dlGrants+" / "+number(one.dlRb),"Grants UL/RBs",one.ulGrants==NONE?NA:one.ulGrants+" / "+number(one.ulRb));
        meters("CSI RSRP",metric(one.csiRsrp," dBm"),"RSRP","CSI SINR",metric(one.csiSinr," dB"),"SINR","PUSCH TxPower",metric(one.pusch," dBm"),"TxPower","PUCCH TxPower",metric(one.pucch," dBm"),"TxPower");
        for(int k=0;k<2;k++) {
            int[] a=k==0?one.dlShare:one.ulShare;String way=k==0?" DL":" UL";
            meters("QPSK"+way,share(a,0),"16Q Usage","16QAM"+way,share(a,1),"16Q Usage","64QAM"+way,share(a,2),"16Q Usage","256QAM"+way,share(a,3),"16Q Usage");
        }
        meters("CQI",number(one.cqi0)+(one.cqi1==NONE?"":" / "+one.cqi1),"CQI","Rank",one.rank==NONE?NA:"Rank "+one.rank,"","Path Loss",metric(one.pathLoss," dB"),"","Pcmax",metric(one.pcmax," dBm"),"");
        double[] scale={0,100};
        y=ExpertLte.plot(p,points(),slot,w,d,screen,y,new String[]{"64QAM DL(%)","256QAM DL(%)","64QAM UL(%)","256QAM UL(%)"},new int[]{CYAN,ROSE,YELLOW,ORANGE},
            new double[][]{scale,scale,scale,scale},new double[]{80,60,40,20},(q,k)->q.leg[3+k]);
    }

    /** The primary cell and the secondary 5G carriers the modem writes of; columns of the second kind only with aggregation. */
    private NrNative.Cc[] carriers() {
        int n=0;NrNative.Cc[] all=new NrNative.Cc[NrNative.CARRIERS];
        all[n++]=one;
        for(int i=1;i<NrNative.CARRIERS;i++)if(v.cc[i]!=null)all[n++]=v.cc[i];
        return java.util.Arrays.copyOf(all,n);
    }
    private interface Of { String of(NrNative.Cc c); }
    private void carrierRow(NrNative.Cc[] all,String name,String kind,Of f) {
        String[] out=new String[all.length];
        for(int i=0;i<out.length;i++)out[i]=f.of(all[i]);
        table(name,kind,out);
    }
    private String widthOf(NrNative.Cc c,boolean ul) {
        NrNative.Config f=v.config;
        // The settings record is of the primary cell only.
        if(f==null||c!=one)return NA;
        int mhz=ul?f.ulMhz:f.dlMhz;
        return "n"+(ul&&f.ulBand>0?f.ulBand:f.band)+(mhz==NONE?"":" / "+mhz+" MHz");
    }
    private void matrix(boolean ul) {
        NrNative.Cc[] all=carriers();
        head("",all.length>1?all.length+" carrier(s)":"","Downlink","Uplink");
        double dl=nsa&&snap!=null?sum(lte.dl,mega(v.dl[1])):mega(v.dl[0]),up=nsa&&snap!=null?sum(lte.ul,mega(v.ul[1])):mega(v.ul[0]);
        table(nsa?"DC Thput":"Throughput","",rate(dl),rate(up));
        table("RB","RB",number(one.dlRb),number(one.ulRb));
        String[] names=new String[all.length];
        for(int i=0;i<names.length;i++)names[i]=i==0?nsa?"PSCell":"PCell":names.length==2?"SCell":"SCell "+i;
        head("","",names);
        if(ul) {
            carrierRow(all,"ARFCN","",x->x==one&&v.config!=null&&v.config.ulCentre!=NONE?""+v.config.ulCentre:NA);
            carrierRow(all,"Band/Width","",x->widthOf(x,true));
            carrierRow(all,"TxPower","TxPower",x->metric(x.pusch," dBm"));
            carrierRow(all,"PUCCH TxPower","TxPower",x->metric(x.pucch," dBm"));
            carrierRow(all,"Pcmax","",x->metric(x.pcmax," dBm"));
            if(one.sar!=NONE)carrierRow(all,"SAR Backoff","",x->metric(x.sar," dB"));
            if(one.need.limited!=NONE)carrierRow(all,"Power Limited","",x->x.need.limited==NONE?NA:x.need.text());
            carrierRow(all,"BLER","BLER",x->percent(x.ul[0]));
            carrierRow(all,"iBLER / rBLER","",x->x.ul[1]==NONE?NA:x.ul[1]+" / "+number(x.ul[2])+" %");
            carrierRow(all,"RB","RB",x->number(x.ulRb));
            carrierRow(all,"PRB Usage","16Q Usage",x->percent(x.ul[3]));
            carrierRow(all,"Hopping","",x->x!=one||v.config==null||v.config.hopping==NONE?NA:v.config.hopping==0?"Off":v.config.hopping==1?"Intra-slot":"Inter-slot");
            carrierRow(all,"Rank","",x->x.ulLayers==NONE?NA:"Rank "+x.ulLayers);
            carrierRow(all,"Grants","",x->number(x.ulGrants));
            carrierRow(all,"Modulation","",x->mod(x.ulMod));
            carrierRow(all,"MCS","MCS",x->number(x.ulMcs));
            usage(all,true);
            carrierRow(all,"MAC Thput","",x->x==one&&all.length==1?rate(mega(v.ul[0])):NA);
            carrierRow(all,"Phy. Thput","",x->rate(phy(x.ulKb,0)));
        } else {
            carrierRow(all,"ARFCN/PCI","",x->number(x.arfcn)+" / "+number(x.pci));
            carrierRow(all,"Band/Width","",x->widthOf(x,false));
            carrierRow(all,"SS-SINR","SINR",x->metric(x.sinr[0]," dB"));
            carrierRow(all,"CSI-SINR","SINR",x->metric(x.csiSinr," dB"));
            carrierRow(all,"BLER","BLER",x->percent(x.dl[0]));
            carrierRow(all,"iBLER / rBLER","",x->x.dl[1]==NONE?NA:x.dl[1]+" / "+number(x.dl[2])+" %");
            carrierRow(all,"RB","RB",x->number(x.dlRb));
            carrierRow(all,"PRB Usage","16Q Usage",x->percent(x.dl[3]));
            carrierRow(all,"Rank","",x->x.rank==NONE?NA:"Rank "+x.rank);
            carrierRow(all,"Layers","",x->number(x.dlLayers));
            carrierRow(all,"CQI Cwd0/1",all.length==1?"CQI":"",x->number(x.cqi0)+(x.cqi1==NONE?"":" / "+x.cqi1));
            carrierRow(all,"Grants","",x->number(x.dlGrants));
            carrierRow(all,"Modulation","",x->mod(x.dlMod));
            carrierRow(all,"MCS","MCS",x->number(x.dlMcs));
            usage(all,false);
            carrierRow(all,"MAC Thput","",x->x==one&&all.length==1?rate(mega(v.dl[0])):NA);
            carrierRow(all,"Phy. Thput","",x->rate(phy(x.dlKb,x.dlKb1)));
        }
    }
    private void usage(NrNative.Cc[] all,boolean ul) {
        String[] names={"QPSK Usage","16Q Usage","64Q Usage","256Q Usage"};
        for(int i=0;i<4;i++) { final int k=i;carrierRow(all,names[i],"16Q Usage",x->share(ul?x.ulShare:x.dlShare,k)); }
    }
    private static String mod(int i) { return i<0||i>3?NA:NrNative.MOD[i]; }

    private void dual() {
        head("","","Master","Secondary");
        table("Technology","","LTE","NR");
        table("B/W","",lte.width,widthOf(one,false));
        table("Cell","",lte.cell,number(one.arfcn)+" / "+number(one.pci));
        table("SINR","SINR",lte.sinr,metric(one.sinr[0]," dB"));
        table("RSRP","RSRP",lte.rsrp,metric(one.rsrp[0]," dBm"));
        table("BLER","BLER",lte.bler,percent(one.dl[0]));
        table("MIMO","",lte.mimo,v.config==null?NA:"max "+v.config.maxLayers+" layers");
        table("Rank","",lte.rank,one.rank==NONE?NA:"Rank "+one.rank);
        table("RBs","",lte.rb,number(one.dlRb));
        table("MCS","MCS",lte.mcs,number(one.dlMcs));
        table("CQI","CQI",lte.cqi,number(one.cqi0));
        table("Modulation","",lte.mod,mod(one.dlMod));
        table("Layers","",lte.rank.replace("Rank ",""),number(one.dlLayers));
        table("Phy. Thput","",lte.phy,rate(phy(one.dlKb,one.dlKb1)));
        table("MAC Thput","",lte.mac,rate(mega(v.dl[0])));
        table("RLC Thput","",NA,rate(mega(v.dl[1])));
        pdcp(v.dl[2]);
        table("256Q Util.","16Q Usage",lte.use256,share(one.dlShare,3));
        table("64Q Util.","16Q Usage",lte.use64,share(one.dlShare,2));
        title("Uplink");
        table("MAC Thput","",lte.macUl,rate(mega(v.ul[0])));
        table("RLC Thput","",NA,rate(mega(v.ul[1])));
        pdcp(v.ul[2]);
        table("BLER","BLER",lte.blerUl,percent(one.ul[0]));
    }

    /** The PDCP gathers what came by both ways, so it belongs to neither column. */
    private void pdcp(long bits) { if(nsa)table("PDCP LTE+NR","",rate(mega(bits)));else table("PDCP Thput","",NA,rate(mega(bits))); }

    private void data() {
        // RLC: the MAC of 5G counts the padding too, and the sum with LTE would not be the speed of the phone.
        double nd=mega(v.dl[1]),nu=mega(v.ul[1]);
        if(nsa) {
            four(DIM,"U: Mbps","LTE","NR","Total");
            four(TEXT,"Downlink",tenth(lte.dl),tenth(nd),tenth(sum(lte.dl,nd)));
            four(TEXT,"Uplink",tenth(lte.ul),tenth(nu),tenth(sum(lte.ul,nu)));
        } else grid(40,"Thput DL",rate(nd),"Thput UL",rate(nu));
        y+=6*d;
        metrics("",DIM,"Downlink Cell","B/W","Thput","BLER");
        for(NrNative.Cc x:carriers())metrics("N",CYAN,number(x.arfcn)+"/"+number(x.pci),widthOf(x,false).replace(" MHz","M"),tenth(phy(x.dlKb,x.dlKb1)),percent(x.dl[0]));
        if(nsa)metrics("E",0xff2f8fc4,lte.cell.replace(" ",""),lte.width.replace(" MHz","M"),tenth(lte.dl),lte.bler);
        y+=6*d;
        metrics("",DIM,"Uplink Cell","B/W","Thput","BLER");
        for(NrNative.Cc x:carriers())metrics("N",YELLOW,x==one&&v.config!=null?number(v.config.ulCentre):NA,widthOf(x,true).replace(" MHz","M"),tenth(phy(x.ulKb,0)),percent(x.ul[0]));
        if(nsa)metrics("E",ORANGE,lte.cell.replace(" ",""),lte.width.replace(" MHz","M"),tenth(lte.ul),lte.blerUl);
        y+=6*d;
        grid(41,"RLC DL/UL",pairRate(v.dl[1],v.ul[1]),"PDCP DL/UL",pairRate(v.dl[2],v.ul[2]),"Beam",number(one.beam));
        if(v.known)grid(41,"RLC ReTx UL",part(v.rlcUl[1],v.rlcUl[0]+v.rlcUl[1]),"PDCP Lost DL",part(v.pdcpDl[1],v.pdcpDl[0]+v.pdcpDl[1]));
        double max=.1;
        if(snap!=null)for(RadioState.Point q:snap.nrHistory[slot])if(q.ms>now-ExpertLte.KEPT*1000L)for(int k=7;k<11;k++)if(q.leg[k]>max)max=q.leg[k];
        double[] fit=ExpertLte.speedScale(max),scale={0,fit[1]};double step=fit[0];double[] digits={step,2*step,3*step,4*step};
        if(nsa)y=ExpertLte.plot(p,points(),slot,w,d,screen,y,new String[]{"DC Thput DL","DC Thput UL","NR Thput DL","NR Thput UL"},new int[]{RED,CYAN,ORANGE,0xff249dcc},
            new double[][]{scale,scale,scale,scale},digits,(q,k)->q.leg[7+k]);
        else y=ExpertLte.plot(p,points(),slot,w,d,screen,y,new String[]{"NR Thput DL","NR Thput UL"},new int[]{RED,0xff249dcc},new double[][]{scale,scale},digits,(q,k)->q.leg[9+k]);
    }
    private static String pairRate(long a,long b) { return a<0&&b<0?NA:tenth(mega(a))+" / "+tenth(mega(b)); }
    private static String tenth(double v) { return v<0?NA:String.format(Locale.ROOT,v<10?"%.2f":"%.1f",v); }
    private static String ms(int v) { return v<0||v==NONE?NA:v+" ms"; }
    private void details() {
        NrDetail t=v.detail;
        title("Scheduling");
        grid(42,"K0 / K1 / K2",t.k0==NONE&&t.k2==NONE?NA:number(t.k0)+" / "+number(t.k1)+" / "+number(t.k2),"Symbols DL/UL",t.symDl==NONE&&t.symUl==NONE?NA:number(t.symDl)+" / "+number(t.symUl),
            "UL ReTx",t.grants==NONE?NA:part(t.again,t.grants),"UL Grant Use",t.grants==NONE||t.given<=0?NA:Math.round(100.*t.used/t.given)+" %");
        grid(42,"SR / s",number(t.requests),"SR Repeats",number(t.requestsAgain),"UL Buffer",t.grants==NONE?NA:t.buffer<1024?t.buffer+" B":String.format(Locale.ROOT,"%.1f KB",t.buffer/1024.));
        title("Uplink Delay");
        long sent=t.legs[0]+t.legs[1]+t.legs[2];
        grid(42,"PDCP Wait",ms(t.waitMean),"PDCP Wait Max",ms(t.waitMost),"Max / Session",t.sent==0?NA:ms(t.waitTop),"Discarded",part(t.thrown,t.sent+t.thrown));
        grid(42,"UL Packets 5G",sent==0?NA:part(t.legs[1],sent),"UL Packets LTE",sent==0?NA:part(t.legs[0],sent),"Both",sent==0?NA:part(t.legs[2],sent));
        title("Downlink Delivery");
        grid(42,"RLC ReTx DL",part(t.rlcDl[1],t.rlcDl[0]),"RLC NACK Sent",t.rlcDl[0]==0?NA:""+t.rlcDl[2],"Reordering Waits",t.rlcDl[0]==0?NA:""+t.order[0],"Reordering Expired",t.rlcDl[0]==0?NA:""+t.order[1]);
        title("L3 Measurement");
        double mhz=NrScan.mhz(one.arfcn);
        grid(42,"L3 RSRP",filtered(t,0," dBm"),"L3 RSRQ",filtered(t,1," dB"),"L3 SINR",filtered(t,2," dB"));
        grid(42,"Freq Error",t.clock==NONE?NA:String.format(Locale.ROOT,"%.1f kHz",t.clock/1000.)+(mhz>0?String.format(Locale.ROOT," · %.1f ppm",t.clock/mhz):""));
        title("Transmitter");
        grid(42,"Closed Loop",t.loop==NONE?NA:String.format(Locale.ROOT,"%+.1f dB",Math.round(t.loop/3.2)/10.),"Waveform",t.wave==NONE?NA:t.wave==0?"CP-OFDM":"DFT-S-OFDM",
            "PA Gain",t.gain==NONE||t.gain>2?NA:new String[]{"High","Medium","Low"}[t.gain],"PA Supply",t.supply==NONE||t.supply==0?NA:new String[]{"","APT","DPD","ET"}[t.supply]);
        title("Connected DRX");
        if(t.drxKnown&&!t.drx)grid(42,"DRX","Off");
        else grid(42,"Long Cycle",ms(t.cycle),"On Duration",t.on().equals("-")?NA:t.on(),"Inactivity",ms(t.inactivity),"Short Cycle",t.drx&&t.shortCycle<0?"Off":ms(t.shortCycle));
        title("Antennas");
        four(DIM,"Antenna","RSRP","Tx Power","");
        for(NrDetail.Ant a:t.antennas)four(TEXT,"Ant "+a.index,a.rsrp+" dBm",a.power==NONE?NA:a.power<=-50?"Tx · off":a.power+" dBm",a.power==NONE?"":"Tx");
        if(t.antennas.length==0)four(TEXT,"Ant",NA,NA,"");
        if(t.senderLoss()!=NONE) { y+=4*d;grid(42,"Tx Antenna",""+t.sender().index,"Tx vs Best Ant",t.senderLoss()==0?"best":"-"+t.senderLoss()+" dB"); }
        y+=4*d;
        grid(42,"RF Temperature",metric(t.temperature," °C"),"MPR",half(t.mpr),"A-MPR",half(t.ampr));
        title("SSB Beams");
        four(DIM,"SSB Index","RSRP","SINR","");
        int shown=0;
        for(NrDetail.Beam b:t.beams(one.pci))if(shown++<8)four(TEXT,"SSB "+b.index,b.rsrp+" dBm",b.sinr+" dB","");
        if(shown==0)four(TEXT,"SSB",NA,NA,"");
        title("Link Failure");
        grid(42,"N310 / T310 / N311",t.n310==NONE?NA:t.n310+" / "+t.t310+" ms / "+t.n311,"SCG Add Time",ms(t.addMs),"Expired Timer",text(t.expired));
        if(t.released!=null)grid(42,"SCG Release Cause",t.released);
        title("Bearer Settings");
        int[] r=t.rlc,q=t.pdcp,m=t.mac;
        if(r==null&&m==null)note("Настройки RLC и MAC придут при следующем подключении соты 5G");
        if(r!=null)grid(42,"RLC Mode",r==null?NA:r[0]==0?"AM":"UM","RLC SN DL/UL",r==null?NA:r[1]+" / "+r[2]+" bit","Max RLC ReTx",r==null||r[0]!=0?NA:""+r[7],"Priority",r==null?NA:number(r[8]));
        if(r!=null)grid(42,"t-Reassembly",r==null?NA:ms(r[3]),"t-StatusProhibit",r==null||r[0]!=0?NA:ms(r[4]),"t-PollRetransmit",r==null||r[0]!=0?NA:ms(r[5]),"pollPDU",r==null||r[0]!=0?NA:r[6]==0?"∞":""+r[6]);
        grid(42,"t-Reordering",q==null?NA:ms(q[0]),"discardTimer",q==null?NA:q[7]==65535?"∞":ms(q[7]),"UL Path",q==null?NA:q[1]==0?"LTE":q[1]==1?"NR":q[2]==1?"NR + LTE":"LTE + NR",
            "Split Threshold",q==null||q[1]!=2?NA:q[3]>=1000000000?"∞":q[3]/1024+" KB");
        grid(42,"Ciphering / Integrity",q==null?NA:"NEA"+q[5]+" / NIA"+q[6],"SR Prohibit / Max",m==null||m[0]==NONE?NA:m[0]+" ms / "+m[1],"TA Timer",m==null||m[7]==NONE?NA:timer(m[7]));
        if(m!=null)grid(42,"BSR Periodic / ReTx",m==null||m[2]==NONE?NA:timer(m[2])+" / "+timer(m[3]),"PHR Periodic / Prohibit",m==null||m[4]==NONE?NA:timer(m[4])+" / "+timer(m[5]),"PHR Change",m==null||m[6]==NONE?NA:m[6]==255?"∞":m[6]+" dB");
        if(t.path!=NONE)grid(42,"Data Path DL",route(t.path&15),"Data Path UL",route(t.path>>4));
        if(t.rules!=null&&t.rules.length>0) {
            title("Measurement Events");
            for(IcdNative.Event e:t.rules)line(e.name()+" · "+(e.rat==4?"5G ":"4G ")+e.channel,e.text());
        }
    }
    private static String route(int v) { return v==0?"LTE":v==1?"NR":"NR + LTE"; }
    private static String timer(int v) { return v==65535?"∞":v+" ms"; }
    private static String filtered(NrDetail t,int i,String unit) { return t.filtered==null||Double.isNaN(t.filtered[i])?NA:RadioState.mhz(t.filtered[i])+unit; }
    private void four(int color,String a,String b,String c,String e) { y=p.place("table",a.isEmpty()?b:a,y);
        text(a,.14f*w,y+15*d,12,DIM,GraphPainter.CENTER,.25f*w);
        text(b,.40f*w,y+15*d,14,color,GraphPainter.CENTER,.24f*w);text(c,.64f*w,y+15*d,14,color,GraphPainter.CENTER,.22f*w);
        text(e,.87f*w,y+15*d,14,color==DIM?DIM:VIOLET,GraphPainter.CENTER,.22f*w);
        y+=20*d;
    }
    private void metrics(String mark,int color,String cell,String width,String speed,String loss) { y=p.place("data",mark+(mark.isEmpty()?cell:""),y);
        boolean top=mark.isEmpty();float size=top?12:13;
        if(!top) { text(mark,5*d,y+15*d,11,color,GraphPainter.LEFT,10*d);meterBar("BLER",loss,.79f*w,y+1*d,.20f*w); }
        text(cell,.20f*w,y+15*d,size,color,GraphPainter.CENTER,.30f*w);text(width,.47f*w,y+15*d,size,color,GraphPainter.CENTER,.22f*w);
        text(speed,.68f*w,y+15*d,size,color,GraphPainter.CENTER,.19f*w);text(loss,.89f*w,y+15*d,size,top?DIM:TEXT,GraphPainter.CENTER,.19f*w);
        y+=20*d;
    }

    /** Row of a matrix: grey name on the right edge of its column, then equal columns; kind: the reading a bar belongs to. */
    /** Repeated or lost of all since the start of the recording. */
    private static String part(long bad,long all) { return all<=0?NA:bad+" ("+String.format(Locale.ROOT,"%.1f",100.*bad/all)+" %)"; }
    private void table(String name,String kind,String... vals) { y=p.place("table",name,y);
        float left=.30f*w,col=(w-left-3*d)/vals.length;
        text(name,left-7*d,y+15*d,12,DIM,GraphPainter.RIGHT,left-10*d);
        for(int i=0;i<vals.length;i++) {
            float x=left+i*col;
            meterBar(kind,vals[i],x+2*d,y+1*d,col-4*d);
            text(vals[i],x+col/2,y+15*d,kind.isEmpty()?15:13,kind.isEmpty()&&i>0&&nsa?VIOLET:TEXT,GraphPainter.CENTER,col-6*d);
        }
        y+=20*d;
    }
    private void head(String none,String mark,String... names) { y=p.place("head",names[0],y);
        float left=.30f*w,col=(w-left-3*d)/names.length;
        if(!mark.isEmpty())text(mark,left-7*d,y+15*d,14,0xff88b324,GraphPainter.RIGHT,left-10*d);
        for(int i=0;i<names.length;i++)text(names[i],left+(i+.5f)*col,y+15*d,12,DIM,GraphPainter.CENTER,col-6*d);
        y+=20*d;
    }

    /** Global synchronisation channel number of an SSB, TS 38.104 5.4.3.1; NONE where the frequency is not on the raster. */
    static int gscn(double mhz) {
        long k=Math.round(mhz*1000);
        if(k<3000000) { for(int i=1;i<=5;i+=2)if(k>=1200&&(k-50*i)%1200==0)return (int)(3*((k-50*i)/1200)+(i-3)/2); }
        else if(k<24250080) { if((k-3000000)%1440==0)return (int)(7499+(k-3000000)/1440); }
        else if((k-24250080)%17280==0)return (int)(22256+(k-24250080)/17280);
        return NONE;
    }

    private void cells(NrScan.Cell s,int arfcn,int band) {
        double f=NrScan.mhz(arfcn);
        NrNative.Config g=v.config;
        double mhz=g!=null&&g.dlMhz!=NONE?g.dlMhz:s==null?Double.NaN:s.mhz();
        grid(42,"Band",band==NONE?NA:"n"+band,"Freq.",Double.isNaN(f)?NA:String.format(Locale.ROOT,"%.2f MHz",f),"CBW",Double.isNaN(mhz)?NA:RadioState.mhz(mhz)+" MHz","GSCN",Double.isNaN(f)?NA:number(gscn(f)));
        if(v.known)meters("PUCCH Tx",metric(one.pucch," dBm"),"TxPower","PUSCH Tx",metric(one.pusch," dBm"),"TxPower","BLER",percent(one.dl[0]),"BLER","TA",number(v.ta),"","Beam",number(one.beam),"");
        if(v.known&&v.active)grid(42,"PHR",metric(v.phr," dB"),"TA Distance",Double.isNaN(v.metres)?NA:MapGeo.length(v.metres),"Tx / Rx Time",v.txTime==NONE?NA:v.txTime+" / "+v.rxTime+" %",
            "RLM",v.t310==NONE?NA:v.t310==1?"T310 started":v.t310==3?"T310 expired":v.outSync>0?"Out-of-sync "+v.outSync:"In-sync");
        grid(42,"Mode",!c.known()?NA:c.sa?"SA":"NSA (EN-DC)","RRC State",v.state!=null?v.state:text(m.rrc),nsa?"Duplex":"5GMM",nsa?text(NrScan.duplex(band)):text(m.registration));
        boolean bare=snap!=null&&snap.androidOnly;
        title("NR Cell Table");
        row(DIM,"","NR-ARFCN","PCI","SS-RSRP","SS-RSRQ","SINR",NONE);
        row(TEXT,"P",number(arfcn),number(c.pci),metric(c.ss[0],""),metric(c.ss[1],""),metric(c.ss[2],""),c.ss[0]);
        p.observation("ss_rsrq",metric(c.ss[1]," dB"),y-8*d);
        int least=bare||v.known?0:3;
        for(int i=0;i<Math.max(least,Math.min(12,c.neighbours.size()));i++) {
            NrScan.Measured x=i<c.neighbours.size()?c.neighbours.get(i):null;
            if(x==null)row(TEXT,"N",NA,NA,NA,NA,NA,NONE);
            else {
                row(TEXT,"N",number(x.arfcn),number(x.pci),level(x.rsrp),level(x.rsrq),level(x.sinr),Double.isNaN(x.rsrp)?NONE:(int)Math.round(x.rsrp));
                y+=Nearby.line(p,snap,"NR",x.arfcn,x.pci,-1,w,d,y);
            }
        }
        if(one.rsrp[1]!=NONE||one.rsrp[2]!=NONE) {
            y+=5*d;
            grid(42,"RSRP Rx0/Rx1",number2(one.rsrp[1])+" / "+number2(one.rsrp[2]),"SINR Rx0/Rx1",number2(one.sinr[1])+" / "+number2(one.sinr[2]),"RSSI",metric(one.rssi," dBm"));
        }
        if(one.csiRsrp!=NONE||c.csi[0]!=NONE)grid(42,"CSI RSRP",metric(c.csi[0]," dBm"),"CSI RSRQ",metric(c.csi[1]," dB"),"CSI SINR",metric(c.csi[2]," dB"));
        if(nsa)y=ExpertLte.anchorCells(p,snap,history,slot,w,d,y);
        if(bare||m.report.isEmpty()&&nsa)return;
        title("Measurement Report");
        if(m.report.isEmpty())note("Телефон ещё не отправлял отчёт об измерениях 5G");
        else {
            long age=snap==null?0:Math.max(0,snap.nowMs-m.reportAt)/1000;
            grid(44,"Event",text(m.reportEvent),"Age",age+" s");
            row(DIM,"","NR-ARFCN","PCI","RSRP","RSRQ","SINR",NONE);
            for(NrScan.Measured x:m.report)row(TEXT,x.serving?"S":"N",number(x.arfcn),number(x.pci),level(x.rsrp),level(x.rsrq),level(x.sinr),Double.isNaN(x.rsrp)?NONE:(int)Math.round(x.rsrp));
        }
    }
    private static String number2(int v) { return v==NONE?"-":""+v; }

    private void config(NrScan.Cell s,int arfcn,int band) {
        if(s==null)s=new NrScan.Cell();
        NrNative.Config g=v.config==null?new NrNative.Config():v.config;
        double f=NrScan.mhz(arfcn);
        grid(44,"Duplex Mode",text(NrScan.duplex(band)),"3GPP Band Number",band==NONE?NA:"n"+band);
        grid(44,"NR-ARFCN / Frequency",number(arfcn)+(Double.isNaN(f)?"":String.format(Locale.ROOT," / %.2f MHz",f)),"Subcarrier Spacing",s.scs!=null?s.scs.replace("kHz","")+" kHz":metric(g.scs," kHz"));
        grid(44,"Bandwidth DL",s.rb!=NONE?width(s.mhz(),s.rb):width(g.dlMhz,g.dlRb),"Bandwidth UL",s.rbUl!=NONE?width(s.ulMhz(),s.rbUl):width(g.ulMhz,g.ulRb));
        grid(44,"Channel Centre DL",centre(g.dlCentre),"Channel Centre UL",centre(g.ulCentre));
        grid(44,"TDD Pattern",s.tdd!=null?s.tdd:text(g.tdd));
        if(g.tdd!=null)grid(44,"TD Slots DL/UL",text(g.tddSlots),"TD Symbols DL/UL",text(g.tddSymbols));
        grid(44,"SSB Period",text(s.ssbPeriod),"SS/PBCH Power",metric(s.power," dBm"),"PRACH Config",number(s.prach!=NONE?s.prach:g.prach));
        grid(44,s.pointA!=NONE||s.offsetA==NONE?"Point A (ARFCN)":"Offset to Point A",number(s.pointA!=NONE?s.pointA:s.offsetA!=NONE?s.offsetA:g.pointA),"q-RxLevMin",metric(s.rxLevMin," dBm"));
        if(v.known) {
            grid(44,"Phy Cell ID",number(c.pci),"SSB Index",number(one.beam),"ServCell Index",number(g.cell));
            grid(44,"Max MIMO Layers DL",number(g.maxLayers),"Max QAM DL",v.config==null?NA:g.dl256?"256QAM":"64QAM","Max QAM UL",v.config==null?NA:g.ul256?"256QAM":"64QAM");
            grid(44,"P-Max",metric(g.pMax," dBm"),"UE Power Class",number(g.powerClass),"Cyclic Prefix",text(g.cp));
            grid(44,"PUSCH Hopping",g.hopping==NONE?NA:g.hopping==0?"Off":g.hopping==1?"Intra-slot":"Inter-slot","CQI Table",number(one.table));
        }
        NrNative.Mib b=v.mib;
        if(b!=null)grid(44,"SIB1 Broadcast",b.sib1()==null?NA:b.sib1()?"Yes":"No · only NSA","MIB Cell Barred",b.barred?"Barred":"Not barred");
        if(nsa) {
            title("LTE Anchor");
            grid(44,"Cell",lte.cell,"Band/Width",lte.width);
            grid(44,"PLMN",lte.plmn,"TAC",lte.tac,"eNB / Cell",lte.enb);
            outages();
            return;
        }
        grid(44,"Cell Barred",m.barred==null?NA:m.barred.equals("barred")?"Barred":"Not barred","NCI",nci(s));
        long id=c.nci>=0?c.nci:s.nci;
        grid(44,"gNB / Cell · gNB 24 бита",id<0?NA:(id>>12)+" / "+(id&4095),"NCI (hex)",id<0?NA:String.format(Locale.ROOT,"%09X",id));
        if(snap==null||!snap.androidOnly)note("Параметры — из SIB1 и RRC Reconfiguration модема");
    }
    private static String centre(int arfcn) { return arfcn==NONE?NA:arfcn+String.format(Locale.ROOT," / %.2f MHz",NrScan.mhz(arfcn)); }
    private static String width(double mhz,int rb) { return mhz==NONE?NA: rb==NONE?NA:Double.isNaN(mhz)?rb+" RB":RadioState.mhz(mhz)+" MHz / "+rb+" RB"; }

    private void sessions() {
        line("5G-GUTI",m.guti);line("5GMM State",m.registration);line("RRC State",m.rrc);
        int n=Math.max(2,m.sessions.size());
        for(int i=0;i<n;i++) {
            NrScan.Session s=i<m.sessions.size()?m.sessions.get(i):new NrScan.Session();
            title("PDU Session #"+(i+1));
            grid(44,"Session ID",s.id>0?""+s.id:NA,"5QI",number(s.qi),"Type",text(s.type),"State",s.active?"Active":NA);
            grid(44,"DNN",text(s.dnn),"AMBR DL/UL",text(s.ambr));
            grid(44,"IP",text(s.ip),"S-NSSAI",text(s.slice));
        }
        AndroidTold.Told told=AndroidTold.of(slot);
        if(told!=null)for(String[] r:told.network)line(r[0],r[1]);
    }

    private void signaling() {
        List<LteSignal> all=m.signals;
        if(nsa) { // Both networks speak in turn: one list, as in NSG.
            all=new ArrayList<>(all);all.addAll(ExpertLte.anchorSignals(snap,slot));
            all.sort((a,b)->b.clock.compareTo(a.clock));
            if(all.size()>200)all=all.subList(0,200);
        }
        note(all.isEmpty()?"Сообщений 5G ещё не было":"Новые сверху · нажмите на сообщение, чтобы увидеть его поля");
        for(LteSignal x:all) {
            String tag=x.tag();
            Relief.plate(p,7*d,y+4*d,40*d,y+33*d,5*d,tag.equals("NR")?0xff3f8f6b:tag.equals("LTE")?0xff8d9daa:0xffd9553f);
            text(tag,23.5f*d,y+23*d,11,0xffffffff,GraphPainter.CENTER,30*d);
            text(x.uplink?"↑":"↓",50*d,y+24*d,18,x.uplink?0xfff28c28:0xff2f8fe4,GraphPainter.CENTER,14*d);
            text(x.name,62*d,y+16*d,14,TEXT,GraphPainter.LEFT,w-82*d);
            String t=x.detail==null?"":x.detail;
            text(x.clock+(t.isEmpty()?"":"  ·  "+(t.length()>38?t.substring(0,37)+"…":t)),62*d,y+31*d,11,DIM,GraphPainter.LEFT,w-82*d);
            text("›",w-12*d,y+24*d,18,DIM,GraphPainter.CENTER,14*d);
            p.touch(x,y,y+37*d);
            Relief.rule(p,6*d,w-6*d,y+37*d,.7f*d,GRID);y+=38*d;
        }
    }

    private static String blank(String v) { return NA.equals(v)?"":v; }
    private void row(int color,String mark,String arfcn,String pci,String rsrp,String rsrq,String sinr,int dbm) { y=p.place("cell",mark,y);
        if(snap!=null&&snap.androidOnly) { rsrp=blank(rsrp);rsrq=blank(rsrq);sinr=blank(sinr);arfcn=blank(arfcn); }
        float size=color==DIM?12:14;
        text(mark,.05f*w,y+16*d,11,DIM,GraphPainter.CENTER,.08f*w);
        text(arfcn,.20f*w,y+16*d,size,color,GraphPainter.CENTER,.20f*w);
        text(pci,.38f*w,y+16*d,size,color,GraphPainter.CENTER,.13f*w);
        if(dbm!=NONE)bar(.46f*w,y+2*d,.20f*w,18*d,power(dbm),powerColor(dbm));
        text(rsrp,.56f*w,y+16*d,size,color,GraphPainter.CENTER,.18f*w);
        text(rsrq,.76f*w,y+16*d,size,color,GraphPainter.CENTER,.17f*w);
        text(sinr,.92f*w,y+16*d,size,color,GraphPainter.CENTER,.14f*w);
        y+=22*d;
    }
    private void title(String name) { y=p.place("title",name,y); y+=24*d;Relief.title(p,d,name,w,y,19*d);text(name,w/2,y,19,TEXT,GraphPainter.CENTER,w-12*d);y+=13*d; }
    private void note(String t) { y=p.place("note","",y); y+=6*d;text(t,w/2,y+12*d,11,DIM,GraphPainter.CENTER,w-16*d);y+=20*d; }
    private void outages() {
        for(int i=0;i<2;i++)if(snap!=null&&snap.sims[i].icdRadio!=null) {
            String t=snap.sims[i].icdRadio.outage(snap.nowMs);
            if(t!=null)grid(44,"Без сети · SIM "+(i+1),t);
        }
    }
    private void line(String name,String v) { y=p.place("line",name,y);
        text(name,.30f*w,y+16*d,13,DIM,GraphPainter.RIGHT,.28f*w);
        text(text(v),.33f*w,y+16*d,14,TEXT,GraphPainter.LEFT,.65f*w);
        y+=25*d;
    }
    /** Names and values by turns, in equal columns. */
    private void grid(int height,String... cells) {
        if(snap!=null&&snap.androidOnly) {
            java.util.List<String> have=new java.util.ArrayList<>();
            // The card on top keeps its columns: its bars are drawn apart.
            if(y<85*d) { cells=cells.clone();for(int i=0;i+1<cells.length;i+=2)if(NA.equals(cells[i+1]))cells[i]=cells[i+1]="";have=java.util.Arrays.asList(cells); }
            else for(int i=0;i+1<cells.length;i+=2)if(p.keep(cells[i],!NA.equals(cells[i+1])&&!cells[i+1].isEmpty())) { have.add(cells[i]);have.add(cells[i+1]); }
            if(have.isEmpty())return;
            cells=have.toArray(new String[0]);
        }
        y=p.place("grid",cells[0],y);
        int n=cells.length/2;float q=w/n;
        for(int i=0;i<n;i++) {
            text(cells[2*i],(i+.5f)*q,y+13*d,12,DIM,GraphPainter.CENTER,q-8*d);
            text(cells[2*i+1],(i+.5f)*q,y+31*d,14,TEXT,GraphPainter.CENTER,q-10*d);
        }
        y+=height*d;
    }
    private void text(String t,float x,float at,float size,int color,int align,float available) { ExpertLte.text(p,d,t==null||t.isEmpty()?" ":t,x,at,size,false,color,align,available); }
    private void bar(float x,float at,float width,float height,float part,int color) { ExpertLte.bar(p,d,x,at,width,height,part,color); }

    private static String text(String v) { return v==null||v.isEmpty()?NA:v; }
    private static String number(int v) { return v==NONE||v<0?NA:Integer.toString(v); }
    static String half(int v) { return v==NONE?NA:(v%2==0?""+v/2:v/2+".5")+" dB"; }
    private static String metric(int v,String unit) { return v==NONE?NA:v+unit; }
    private static String level(double v) { return Double.isNaN(v)?NA:RadioState.mhz(v); }
    private static float part(double v,double low,double high) { return (float)Math.max(0,Math.min(1,(v-low)/(high-low))); }
    private static float power(int v) { return part(v,-140,-44); }
    private static int powerColor(int v) { return Quality.color("5G",Quality.LEVEL,v); }
    private static float noise(int v) { return part(v,-20,40); }
    private static int noiseColor(int v) { return Quality.color("5G",Quality.NOISE,v); }
}
