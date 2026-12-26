package dev.hardscan.radio;

import java.util.*;

/**
 * 5G signalling of the modem's trace: NR RRC (TS 38.331) and 5GS NAS (TS 24.501). The channel numbers are the general
 * section numbers of the trace, not those of one firmware. No recording of a real 5G network was available: the decoder
 * is checked on messages of an independent encoder. The journal gets names, causes and radio values, never identities.
 */
final class NrScan {
    static final int NAS=802, NAS_SM=803, NAS_PLAIN=804, FIRST=1300, LAST=1321;
    private static final int SIGNALS=200;
    private static final String[] CHANNELS={"BCCH_BCH","DL_DCCH","UL_DCCH","RRC_RECONFIGURATION","RRC_RECONFIGURATION_COMPLETE","MEASUREMENT_REPORT",
        "RADIO_BEARER_CONFIG","UE_MRDC_CAPABILITY","UE_NR_CAPABILITY","SCG_FAILURE","BCCH_DL_SCH","PCCH","DL_CCCH","UL_CCCH","UL_CCCH1","FREQ_BAND_LIST",
        "CAPABILITY_FILTER_NR","SIB1","SYSTEM_INFORMATION","CAPABILITY_FILTER_COMMON","CAPABILITY_ENQUIRY_EXT","OVERHEATING_ASSISTANCE"};

    static boolean accepts(int type) { return nas(type)||type>=FIRST&&type<=LAST; }
    static boolean nas(int type) { return type>=NAS&&type<=NAS_PLAIN; }
    static String channel(int type) { return nas(type)?type==NAS_SM?"NAS-5GSM":"NAS-5GS":"NR-"+CHANNELS[type-FIRST].replace('_','-'); }
    static String identifier(int type) { return nas(type)?"NAS_5GS":"NR_RRC_"+CHANNELS[type-FIRST]; }

    /** One line of the text tree with the lines below it. */
    static final class Item {
        final String name,value;
        final List<Item> below=new ArrayList<>();
        private Item(String name,String value) { this.name=name;this.value=value; }

        static Item of(String text) {
            Item root=new Item("",null);
            if(text==null)return root;
            List<Item> open=new ArrayList<>();
            open.add(root);
            for(String line:text.split("\n")) {
                int depth=0;
                while(depth<line.length()&&line.charAt(depth)==' ')depth++;
                String s=line.substring(depth);
                int colon=s.indexOf(": ");
                Item i=new Item(colon<0?s:s.substring(0,colon),colon<0?null:s.substring(colon+2));
                depth=Math.min(depth/2,open.size()-1);
                open.get(depth).below.add(i);
                while(open.size()>depth+1)open.remove(open.size()-1);
                open.add(i);
            }
            return root;
        }
        /** The first field of this name in the order of the message, then the next name inside it. */
        Item at(String... names) {
            Item i=this;
            for(String n:names) { i=i.first(n);if(i==null)return null; }
            return i;
        }
        private Item first(String n) {
            for(Item i:below) {
                if(i.name.equals(n))return i;
                Item in=i.first(n);
                if(in!=null)return in;
            }
            return null;
        }
        String text(String... names) { Item i=at(names);return i==null?null:i.value; }
        int number(String... names) {
            String v=text(names);
            return v!=null&&v.matches("-?[0-9]{1,9}")?Integer.parseInt(v):RadioState.NONE;
        }
        List<Item> list(String... names) { Item i=at(names);return i==null?Collections.emptyList():i.below; }
    }

    /** Broadcast or dedicated settings of a cell. Numbers are NONE when the message did not tell. */
    static final class Cell {
        String mcc,mnc,tdd,ssbPeriod,scs;
        long nci=-1,at;
        int tac=RadioState.NONE,pci=RadioState.NONE,ssb=RadioState.NONE,band=RadioState.NONE,rb=RadioState.NONE,rbUl=RadioState.NONE,
            pointA=RadioState.NONE,offsetA=RadioState.NONE,power=RadioState.NONE,crs=-1,rxLevMin=RadioState.NONE,prach=RadioState.NONE;
        double mhz() { return bandwidth(scs,rb); }
        double ulMhz() { return bandwidth(scs,rbUl); }
    }

    static final class Measured {
        int pci=RadioState.NONE,arfcn=RadioState.NONE,beam=RadioState.NONE;
        double rsrp=Double.NaN,rsrq=Double.NaN,sinr=Double.NaN;
        boolean serving;
        String text() {
            StringBuilder t=new StringBuilder(serving?"S ":"N ").append(pci==RadioState.NONE?"-":""+pci);
            if(!Double.isNaN(rsrp))t.append(" RSRP ").append(Math.round(rsrp));
            if(!Double.isNaN(rsrq))t.append(" RSRQ ").append(rsrq);
            if(!Double.isNaN(sinr))t.append(" SINR ").append(sinr);
            return t.toString();
        }
    }

    static final class Session {
        int id,qi=RadioState.NONE;
        String type,ambr,slice,dnn,ip;
        boolean active;
    }

    /** What the pages show of one SIM; made anew for every snapshot. */
    static final class View {
        String rrc,registration,guti,barred,scsCommon;
        /** Where the bearer of 5G sends the uplink, from Radio Bearer Config. */
        String path;
        long rrcAt,barredAt;
        Cell sib,scg,target;
        List<Measured> report=Collections.emptyList();
        String reportEvent;
        long reportAt;
        List<Session> sessions=Collections.emptyList();
        List<LteSignal> signals=Collections.emptyList();
        boolean empty() { return rrc==null&&registration==null&&sib==null&&scg==null&&signals.isEmpty(); }
    }

    private static final class State {
        final View v=new View();
        final ArrayDeque<LteSignal> signals=new ArrayDeque<>();
        final Map<Integer,Session> sessions=new TreeMap<>();
        /** Measurement configuration: reportConfigId -> event, measObjectId -> SSB frequency, measId -> both. */
        final Map<Integer,String> events=new HashMap<>();
        final Map<Integer,Integer> objects=new HashMap<>();
        final Map<Integer,int[]> ids=new HashMap<>();
    }
    private final State[] sims={new State(),new State()};
    private final java.text.SimpleDateFormat clock=new java.text.SimpleDateFormat("HH:mm:ss.SSS",Locale.ROOT);
    private RadioEvents events;

    void events(RadioEvents e) { events=e; }

    synchronized View view(int slot) {
        State s=sims[slot];
        View v=new View(),o=s.v;
        v.rrc=o.rrc;v.rrcAt=o.rrcAt;v.registration=o.registration;v.guti=o.guti;v.barred=o.barred;v.barredAt=o.barredAt;v.scsCommon=o.scsCommon;v.path=o.path;
        v.sib=o.sib;v.scg=o.scg;v.target=o.target;v.report=o.report;v.reportEvent=o.reportEvent;v.reportAt=o.reportAt;
        v.sessions=new ArrayList<>(s.sessions.values());v.signals=new ArrayList<>(s.signals);
        return v;
    }

    /** Name and detail of the newest message. */
    synchronized String[] last(int slot) { LteSignal m=sims[slot].signals.peekFirst();return m==null?null:new String[]{m.name,m.detail}; }

    /** The LTE anchor is gone: so is the 5G leg it carried. */
    synchronized void lteRelease(int slot) { sims[slot].v.scg=null; }

    /** One message; returns its journal row without the source. */
    synchronized String message(int type,byte[] data,int slot,int module,long nowMs) {
        State s=sims[slot];
        Decoded m=nas(type)?nas(type,data,s):rrc(type,data,s,nowMs);
        LteSignal shown=new LteSignal(m.name,clock.format(new Date()),m.up,type,-1,-1,m.detail,data);
        shown.own=m.own;
        s.signals.addFirst(shown);
        while(s.signals.size()>SIGNALS)s.signals.removeLast();
        if(events!=null&&m.event!=null)events.lte.add(nowMs,slot,m.event,m.detail==null?"":m.detail);
        StringBuilder j=new StringBuilder("\"sim\":").append(slot+1).append(",\"ch\":\"").append(channel(type)).append("\",\"dir\":\"").append(m.up?"ul":"dl")
            .append("\",\"msg\":\"").append(m.name).append("\",\"type\":\"0x").append(Integer.toHexString(type)).append("\",\"module\":\"0x").append(Integer.toHexString(module))
            .append("\",\"len\":").append(data.length);
        if(m.detail!=null)j.append(",\"detail\":\"").append(m.detail.replace("\\","").replace("\"","")).append('"');
        return j.append(m.json).append(",\"elapsedMs\":").append(nowMs).toString();
    }

    private static final class Decoded {
        String name,detail,event,own;
        boolean up;
        final StringBuilder json=new StringBuilder();
        Decoded(String name) { this.name=name; }
        void add(String key,int v) { if(v!=RadioState.NONE)json.append(",\"").append(key).append("\":").append(v); }
        void add(String key,String v) { if(v!=null)json.append(",\"").append(key).append("\":\"").append(v).append('"'); }
    }

    // ---------------------------------------------------------------- RRC

    private static Decoded rrc(int type,byte[] data,State s,long now) {
        RrcTree tree=RrcTree.nr;
        // A capability has thousands of lines and nothing here needs them.
        Item root=type==1307||type==1308||tree==null?Item.of(null):Item.of(tree.text(type,data));
        Decoded m=new Decoded(rrcName(type,root));
        m.up=type==1302||type==1304||type==1305||type==1307||type==1308||type==1309||type==1313||type==1314||type==1321;
        View v=s.v;
        String n=m.name;
        if(n.equals("MIB")) {
            v.barred=root.text("cellBarred");v.barredAt=now;v.scsCommon=root.text("subCarrierSpacingCommon");
            m.add("cellBarred",v.barred);m.add("scsCommon",v.scsCommon);
        } else if(n.equals("SIB1")) {
            Cell c=broadcast(root);
            c.at=now;
            if(c.nci>=0) {
                v.sib=c;
                m.add("mcc",c.mcc);m.add("mnc",c.mnc);m.add("tac",c.tac);m.json.append(",\"nci\":").append(c.nci);
                settings(m,c);
                m.detail=(c.band==RadioState.NONE?"":"n"+c.band+" · ")+"TAC "+(c.tac==RadioState.NONE?"-":""+c.tac)+" · NCI "+c.nci;
            }
        } else if(n.equals("RRC Setup Request")||n.startsWith("RRC Resume Request")) {
            state(v,"CONNECTING",now);
            m.detail=root.text(n.startsWith("RRC Setup")?"establishmentCause":"resumeCause");
            m.event=n.startsWith("RRC Setup")?"NR_RRC_Setup_Request":"NR_RRC_Resume_Request";
            m.add("cause",m.detail);
        } else if(n.equals("RRC Reestablishment Request")) {
            m.detail=root.text("reestablishmentCause");m.event="NR_RRC_Reestablishment";m.add("cause",m.detail);
        } else if(n.equals("RRC Setup Complete")||n.equals("RRC Resume Complete")||n.equals("RRC Reestablishment Complete")) {
            state(v,"CONNECTED",now);m.event="NR_"+n.replace(' ','_');
        } else if(n.equals("RRC Reject")) {
            state(v,"IDLE",now);
            int w=root.number("waitTime");
            m.detail=w==RadioState.NONE?null:"ожидание "+w+" с";m.event="NR_RRC_Reject";m.add("waitTimeS",w);
        } else if(n.equals("RRC Release")) {
            boolean inactive=root.at("suspendConfig")!=null;
            state(v,inactive?"INACTIVE":"IDLE",now);
            clear(s);
            String to=root.at("redirectedCarrierInfo")==null?null:root.at("redirectedCarrierInfo","eutra")!=null?"LTE EARFCN "+root.text("redirectedCarrierInfo","eutra","eutraFrequency")
                :"NR "+root.text("redirectedCarrierInfo","nr","carrierFreq");
            m.detail=(inactive?"в INACTIVE":"в IDLE")+(to==null?"":" · перевод на "+to);m.event="NR_RRC_Release";
            m.add("to",inactive?"INACTIVE":"IDLE");m.add("redirect",to);
        } else if(n.equals("RRC Reconfiguration")) reconfiguration(root,s,m,now);
        else if(n.equals("Radio Bearer Config")) {
            Item two=root.at("moreThanOneRLC");
            String group=two==null?null:two.text("primaryPath","cellGroup"),limit=two==null?null:two.text("ul-DataSplitThreshold");
            if(group!=null) {
                boolean five=group.equals("1");
                v.path=(five?"5G":"LTE")+(limit!=null&&limit.matches("b[0-9]+")?"; от "+(Integer.parseInt(limit.substring(1))/1024.>=1?Math.round(Integer.parseInt(limit.substring(1))/1024.)+" КБ — оба":limit.substring(1)+" Б — оба"):"");
                m.detail="UL: "+v.path;m.add("path",five?"SCG":"MCG");m.add("split",limit);
            } else if(root.at("pdcp-Config")!=null)v.path=null;
        }
        else if(n.equals("Measurement Report")) report(root,s,m,now);
        else if(n.equals("Mobility From NR Command")) {
            m.detail=root.text("targetRAT-Type");m.event="NR_Mobility_From_NR";m.add("target",m.detail);
        } else if(n.equals("SCG Failure Information")||n.equals("MCG Failure Information")) {
            m.detail=root.text("failureType");m.event="NR_"+n.replace(' ','_');m.add("cause",m.detail);
        }
        return m;
    }

    private static void state(View v,String to,long now) { v.rrc=to;v.rrcAt=now; }
    private static void clear(State s) {
        s.events.clear();s.objects.clear();s.ids.clear();
        s.v.report=Collections.emptyList();s.v.reportEvent=null;s.v.target=null;s.v.scg=null;
    }

    private static final String[][] FIXED={{"MIB"},null,null,{"RRC Reconfiguration"},{"RRC Reconfiguration Complete"},{"Measurement Report"},{"Radio Bearer Config"},
        {"UE MRDC Capability"},{"UE NR Capability"},{"SCG Failure Information"},null,{"Paging"},null,null,null,{"Frequency Band List"},{"UE Capability Filter NR"},{"SIB1"},
        {"System Information"},{"UE Capability Filter Common"},{"UE Capability Enquiry"},{"Overheating Assistance"}};

    private static String rrcName(int type,Item root) {
        String[] fixed=FIXED[type-FIRST];
        if(fixed!=null)return fixed[0].equals("System Information")?blocks(root):fixed[0];
        // message / c1 / <the message>, or messageClassExtension
        Item c=root.at("c1");
        if(c==null)c=root.at("c2");
        if(c==null||c.below.isEmpty())return "NR RRC "+CHANNELS[type-FIRST];
        String n=c.below.get(0).name;
        if(n.equals("systemInformationBlockType1"))return "SIB1";
        if(n.equals("systemInformation"))return blocks(root);
        return words(n);
    }

    private static String blocks(Item root) {
        StringBuilder t=new StringBuilder();
        for(Item i:root.list("sib-TypeAndInfo"))for(Item b:i.below)t.append(t.length()==0?"":",").append(b.name.replaceFirst("-v[0-9]+$",""));
        return t.length()==0?"System Information":"System Information: "+t;
    }

    /** rrcSetupRequest -> RRC Setup Request. */
    static String words(String field) {
        String t=field.replaceFirst("-r[0-9]+$","").replaceAll("([a-z0-9])([A-Z])","$1 $2");
        StringBuilder out=new StringBuilder();
        for(String w:t.split(" ")) {
            if(out.length()>0)out.append(' ');
            out.append(w.matches("(?i)rrc|ue|scg|mcg|nr|dl|ul|sidelink")&&!w.equalsIgnoreCase("sidelink")?w.toUpperCase(Locale.ROOT):Character.toUpperCase(w.charAt(0))+w.substring(1));
        }
        return out.toString().replaceFirst("From NRCommand","From NR Command").replaceFirst("(DL|UL)(Dedicated|Information)","$1 $2");
    }

    private static Cell broadcast(Item root) {
        Cell c=new Cell();
        Item own=root.at("cellAccessRelatedInfo","plmn-IdentityInfoList","[0]");
        if(own!=null) {
            Item p=own.at("plmn-IdentityList","[0]");
            c.mcc=digits(p,"mcc");c.mnc=digits(p,"mnc");
            c.tac=(int)hex(own.text("trackingAreaCode"),RadioState.NONE);
            c.nci=hex(own.text("cellIdentity"),-1);
        }
        int q=root.number("cellSelectionInfo","q-RxLevMin");
        if(q!=RadioState.NONE)c.rxLevMin=2*q;
        Item common=root.at("servingCellConfigCommon");
        if(common!=null)common(common,c);
        return c;
    }

    private static String digits(Item p,String name) {
        if(p==null||p.at(name)==null)return null;
        StringBuilder t=new StringBuilder();
        for(Item i:p.list(name))t.append(i.value);
        return t.toString();
    }

    /** 'ABC'H or '0101'B. */
    private static long hex(String v,long none) {
        if(v==null)return none;
        if(v.matches("'[0-9A-F]{1,15}'H"))return Long.parseLong(v.substring(1,v.length()-2),16);
        if(v.matches("'[01]{1,60}'B"))return Long.parseLong(v.substring(1,v.length()-2),2);
        return none;
    }

    private static void common(Item common,Cell c) {
        Item dl=common.at("frequencyInfoDL");
        if(dl!=null) {
            c.ssb=dl.number("absoluteFrequencySSB");
            c.pointA=dl.number("absoluteFrequencyPointA");
            c.offsetA=dl.number("offsetToPointA");
            List<Item> bands=dl.list("frequencyBandList");
            if(!bands.isEmpty())c.band=bands.get(0).value!=null?parse(bands.get(0).value):bands.get(0).number("freqBandIndicatorNR");
            Item carrier=dl.at("scs-SpecificCarrierList","[0]");
            if(carrier!=null) { c.scs=carrier.text("subcarrierSpacing");c.rb=carrier.number("carrierBandwidth"); }
        }
        Item ul=common.at("frequencyInfoUL");
        if(ul!=null)c.rbUl=ul.number("scs-SpecificCarrierList","[0]","carrierBandwidth");
        c.prach=common.number("prach-ConfigurationIndex");
        c.power=common.number("ss-PBCH-BlockPower");
        String p=common.text("ssb-PeriodicityServingCell");
        if(p==null)p=common.text("ssb-periodicityServingCell");
        c.ssbPeriod=p==null?null:p.replace("ms","")+" ms";
        Item tdd=common.at("tdd-UL-DL-ConfigurationCommon");
        if(tdd!=null)c.tdd=pattern(tdd.at("pattern1"))+(tdd.at("pattern2")==null?"":" + "+pattern(tdd.at("pattern2")));
    }

    private static int parse(String v) { return v.matches("[0-9]{1,5}")?Integer.parseInt(v):RadioState.NONE; }

    /** "5 ms · DL 7+6 · UL 2+4": whole slots and the symbols of the slot between. */
    private static String pattern(Item p) {
        String longer=p.text("dl-UL-TransmissionPeriodicity-v1530"),period=longer!=null?longer:p.text("dl-UL-TransmissionPeriodicity");
        return (period==null?"-":period.replace("ms","").replace('p','.'))+" ms · DL "+p.number("nrofDownlinkSlots")+"+"+p.number("nrofDownlinkSymbols")
            +" · UL "+p.number("nrofUplinkSlots")+"+"+p.number("nrofUplinkSymbols");
    }

    private static void settings(Decoded m,Cell c) {
        m.add("pci",c.pci);m.add("ssbArfcn",c.ssb);m.add("pointA",c.pointA);m.add("band",c.band);m.add("scs",c.scs);m.add("rb",c.rb);m.add("rbUl",c.rbUl);
        m.add("tdd",c.tdd);m.add("ssbPeriod",c.ssbPeriod);m.add("ssPbchPower",c.power);m.add("qRxLevMin",c.rxLevMin);
    }

    private static void reconfiguration(Item root,State s,Decoded m,long now) {
        for(Item i:root.list("measObjectToAddModList")) {
            int id=i.number("measObjectId"),f=i.number("ssbFrequency");
            if(id!=RadioState.NONE&&f!=RadioState.NONE)s.objects.put(id,f);
        }
        for(Item i:root.list("reportConfigToAddModList")) {
            Item e=i.at("eventId");
            int id=i.number("reportConfigId");
            if(id==RadioState.NONE)continue;
            if(e!=null&&!e.below.isEmpty())s.events.put(id,e.below.get(0).name.replaceFirst("^event","").replaceFirst("-.*$",""));
            else if(i.at("periodical")!=null)s.events.put(id,"периодический");
            else if(i.at("reportCGI")!=null)s.events.put(id,"CGI");
        }
        for(Item i:root.list("measIdToAddModList")) {
            int id=i.number("measId");
            if(id!=RadioState.NONE)s.ids.put(id,new int[]{i.number("measObjectId"),i.number("reportConfigId")});
        }
        for(Item i:root.list("measIdToRemoveList"))if(i.value!=null)s.ids.remove(parse(i.value));
        Item second=root.at("secondaryCellGroup"),main=root.at("masterCellGroup");
        Cell leg=target(second),next=target(main);
        StringBuilder t=new StringBuilder();
        if(leg!=null) {
            // The base station blanks 5G around the reference signals of an LTE cell only where both share the frequency.
            leg.crs=root.at("lte-CRS-ToMatchAround")!=null||root.at("lte-CRS-PatternList1-r16")!=null?1:0;
            leg.at=now;s.v.scg=leg;settings(m,leg);m.add("group","SCG");
            t.append("PSCell ").append(cell(leg));m.event="NR_PSCell_Change";
        } else if(next!=null) {
            next.at=now;s.v.target=next;settings(m,next);m.add("group","MCG");
            t.append("хэндовер → ").append(cell(next));m.event="NR_Handover";
        }
        int added=0;
        for(Item g:new Item[]{second,main})if(g!=null)added+=g.list("sCellToAddModList").size();
        if(added>0) { t.append(t.length()==0?"":" · ").append("SCell +").append(added);m.add("scells",added); }
        if(!s.ids.isEmpty()&&root.at("measConfig")!=null) {
            TreeSet<String> names=new TreeSet<>();
            for(int[] i:s.ids.values())if(s.events.get(i[1])!=null)names.add(s.events.get(i[1]));
            if(!names.isEmpty()) { t.append(t.length()==0?"":" · ").append("измерения: ").append(String.join(", ",names));m.add("events",String.join(",",names)); }
        }
        if(t.length()>0)m.detail=t.toString();
    }

    private static Cell target(Item group) {
        Item sync=group==null?null:group.at("reconfigurationWithSync","spCellConfigCommon");
        if(sync==null)return null;
        Cell c=new Cell();
        c.pci=sync.number("physCellId");
        common(sync,c);
        return c;
    }
    private static String cell(Cell c) { return (c.ssb==RadioState.NONE?"-":""+c.ssb)+"/"+(c.pci==RadioState.NONE?"-":""+c.pci); }

    /** Range to value by the notes of RSRP-Range, RSRQ-Range and SINR-Range in TS 38.331. */
    private static Measured measured(Item i,boolean serving) {
        Measured x=new Measured();
        x.serving=serving;
        if(i==null)return x;
        x.pci=i.number("physCellId");
        Item v=i.at("resultsSSB-Cell");
        if(v==null)v=i.at("resultsCSI-RS-Cell");
        if(v==null)return x;
        int p=v.number("rsrp"),q=v.number("rsrq"),r=v.number("sinr");
        if(p!=RadioState.NONE&&p<127)x.rsrp=p-156;
        if(q!=RadioState.NONE)x.rsrq=(q-87)/2.0;
        if(r!=RadioState.NONE)x.sinr=(r-46)/2.0;
        return x;
    }

    private static void report(Item root,State s,Decoded m,long now) {
        List<Measured> out=new ArrayList<>();
        for(Item i:root.list("measResultServingMOList"))out.add(measured(i.at("measResultServingCell"),true));
        int id=root.number("measId");
        int[] c=s.ids.get(id);
        for(Item i:root.list("measResultListNR")) {
            Measured x=measured(i,false);
            if(c!=null&&s.objects.get(c[0])!=null)x.arfcn=s.objects.get(c[0]);
            out.add(x);
        }
        String event=c==null?null:s.events.get(c[1]);
        s.v.report=out;s.v.reportEvent=event;s.v.reportAt=now;
        StringBuilder t=new StringBuilder(event==null?"measId "+id:event);
        for(Measured x:out)t.append(" · ").append(x.text());
        m.detail=t.toString();m.add("measId",id);m.add("event",event);
        m.event=event==null||!event.matches("[A-Z][0-9].*")?null:"NR_Meas_Event_"+event;
    }

    /** Channel bandwidth in MHz of a number of resource blocks (TS 38.101-1 and -2, table 5.3.2-1), NaN when there is none. */
    static double bandwidth(String scs,int rb) {
        int[] t="kHz15".equals(scs)?new int[]{25,5,52,10,79,15,106,20,133,25,160,30,188,35,216,40,242,45,270,50}
            :"kHz30".equals(scs)?new int[]{11,5,24,10,38,15,51,20,65,25,78,30,92,35,106,40,119,45,133,50,162,60,189,70,217,80,245,90,273,100}
            :"kHz60".equals(scs)?new int[]{11,10,18,15,24,20,31,25,38,30,44,35,51,40,58,45,65,50,79,60,93,70,107,80,121,90,135,100,66,50,132,100,264,200}
            :"kHz120".equals(scs)?new int[]{32,50,66,100,132,200,264,400}:new int[0];
        for(int i=0;i<t.length;i+=2)if(t[i]==rb)return t[i+1];
        return Double.NaN;
    }

    /** Frequency of an NR-ARFCN in MHz (TS 38.104, table 5.4.2.1-1). */
    static double mhz(int arfcn) {
        if(arfcn<0||arfcn>3279165)return Double.NaN;
        return arfcn<600000?arfcn*.005:arfcn<2016667?3000+(arfcn-600000)*.015:24250.08+(arfcn-2016667)*.06;
    }

    /** Duplex mode of an operating band (TS 38.101-1 and -2, table 5.2-1). */
    static String duplex(int band) {
        if(band<=0||band==RadioState.NONE)return null;
        if(",29,67,75,76,".contains(","+band+","))return "SDL";
        if(",80,81,82,83,84,86,89,95,97,98,99,".contains(","+band+","))return "SUL";
        return ",34,38,39,40,41,46,47,48,50,51,53,54,77,78,79,90,96,101,102,104,".contains(","+band+",")||band>=257&&band<=263?"TDD":"FDD";
    }

    // ---------------------------------------------------------------- NAS

    private static final Map<Integer,String> GMM=new HashMap<>(),GSM=new HashMap<>(),CAUSES=new HashMap<>(),SM_CAUSES=new HashMap<>();
    private static void fill(Map<Integer,String> m,Object... a) { for(int i=0;i<a.length;i+=2)m.put((Integer)a[i],(String)a[i+1]); }
    static {
        fill(GMM,0x41,"Registration Request",0x42,"Registration Accept",0x43,"Registration Complete",0x44,"Registration Reject",0x45,"Deregistration Request (UE)",
            0x46,"Deregistration Accept (UE)",0x47,"Deregistration Request (NW)",0x48,"Deregistration Accept (NW)",0x4c,"Service Request",0x4d,"Service Reject",0x4e,"Service Accept",
            0x4f,"Control Plane Service Request",0x50,"Slice Authentication Command",0x51,"Slice Authentication Complete",0x52,"Slice Authentication Result",
            0x54,"Configuration Update Command",0x55,"Configuration Update Complete",0x56,"Authentication Request",0x57,"Authentication Response",0x58,"Authentication Reject",
            0x59,"Authentication Failure",0x5a,"Authentication Result",0x5b,"Identity Request",0x5c,"Identity Response",0x5d,"Security Mode Command",0x5e,"Security Mode Complete",
            0x5f,"Security Mode Reject",0x64,"5GMM Status",0x65,"Notification",0x66,"Notification Response",0x67,"UL NAS Transport",0x68,"DL NAS Transport");
        fill(GSM,0xc1,"PDU Session Establishment Request",0xc2,"PDU Session Establishment Accept",0xc3,"PDU Session Establishment Reject",0xc5,"PDU Session Authentication Command",
            0xc6,"PDU Session Authentication Complete",0xc7,"PDU Session Authentication Result",0xc9,"PDU Session Modification Request",0xca,"PDU Session Modification Reject",
            0xcb,"PDU Session Modification Command",0xcc,"PDU Session Modification Complete",0xcd,"PDU Session Modification Command Reject",0xd1,"PDU Session Release Request",
            0xd2,"PDU Session Release Reject",0xd3,"PDU Session Release Command",0xd4,"PDU Session Release Complete",0xd6,"5GSM Status");
        fill(CAUSES,3,"illegal UE",5,"PEI not accepted",6,"illegal ME",7,"5GS services not allowed",9,"UE identity cannot be derived",10,"implicitly deregistered",11,"PLMN not allowed",
            12,"tracking area not allowed",13,"roaming not allowed in this tracking area",15,"no suitable cells in tracking area",20,"MAC failure",21,"synch failure",22,"congestion",
            23,"UE security capabilities mismatch",24,"security mode rejected",26,"non-5G authentication unacceptable",27,"N1 mode not allowed",28,"restricted service area",
            31,"redirection to EPC required",43,"LADN not available",62,"no network slices available",65,"maximum number of PDU sessions reached",67,"insufficient resources for slice and DNN",
            69,"insufficient resources for slice",71,"ngKSI already in use",72,"non-3GPP access to 5GCN not allowed",73,"serving network not authorized",
            74,"temporarily not authorized for this SNPN",75,"permanently not authorized for this SNPN",76,"not authorized for this CAG",36,"IAB-node operation not authorized",77,"wireline access area not allowed",78,"PLMN not allowed at the present location",79,"UAS services not allowed",80,"disaster roaming not allowed",
            81,"selected N3IWF not compatible with the allowed NSSAI",82,"selected TNGF not compatible with the allowed NSSAI",93,"onboarding services terminated",94,"user plane positioning not authorized",90,"payload was not forwarded",
            91,"DNN not supported in the slice",92,"insufficient user-plane resources",95,"semantically incorrect message",96,"invalid mandatory information",
            97,"message type non-existent",98,"message not compatible with state",99,"information element non-existent",100,"conditional IE error",101,"message not compatible with state",111,"protocol error");
        fill(SM_CAUSES,8,"operator determined barring",26,"insufficient resources",27,"missing or unknown DNN",28,"unknown PDU session type",29,"user authentication failed",
            31,"request rejected, unspecified",32,"service option not supported",33,"service option not subscribed",35,"PTI already in use",36,"regular deactivation",38,"network failure",
            39,"reactivation requested",41,"semantic error in TFT",42,"syntactical error in TFT",43,"invalid PDU session identity",46,"out of LADN service area",
            50,"PDU session type IPv4 only allowed",51,"PDU session type IPv6 only allowed",54,"PDU session does not exist",67,"insufficient resources for slice and DNN",68,"not supported SSC mode",
            69,"insufficient resources for slice",70,"missing or unknown DNN in a slice",34,"service option temporarily out of order",37,"5GS QoS not accepted",44,"semantic error in packet filters",45,"syntactical error in packet filters",
            47,"PTI mismatch",57,"PDU session type IPv4v6 only allowed",58,"PDU session type Unstructured only allowed",59,"unsupported 5QI",61,"PDU session type Ethernet only allowed",81,"invalid PTI",
            82,"maximum integrity protected data rate too low",83,"semantic error in the QoS operation",84,"syntactical error in the QoS operation",85,"invalid mapped EPS bearer identity",86,"UAS services not allowed",
            95,"semantically incorrect message",96,"invalid mandatory information",97,"message type non-existent",98,"message not compatible with state",99,"information element non-existent",
            100,"conditional IE error",101,"message not compatible with state",111,"protocol error");
    }

    private static int u(byte[] b,int i) { return b[i]&255; }
    private static int u16(byte[] b,int i) { return u(b,i)<<8|u(b,i+1); }

    private static Decoded nas(int type,byte[] b,State s) {
        try {
            int o=0;
            // Security header: type, 4 bytes of MAC, sequence number; the message inside is readable only when the trace has it in clear.
            if(b.length>9&&u(b,0)==0x7e&&(u(b,1)&15)!=0)o=7;
            if(u(b,o)==0x2e)return session(Arrays.copyOfRange(b,o,b.length),s);
            if(u(b,o)!=0x7e||(u(b,o+1)&15)!=0) {
                if(o==0)return new Decoded("5GS NAS");
                Decoded m=new Decoded("5GS NAS (зашифровано)");
                return m;
            }
            return mobility(o==0?b:Arrays.copyOfRange(b,o,b.length),s);
        } catch(IndexOutOfBoundsException e) { return new Decoded("5GS NAS"); }
    }

    private static final String UPLINK=",65,67,69,72,76,79,81,85,87,89,92,94,95,102,103,";

    private static Decoded mobility(byte[] b,State s) {
        int t=u(b,2);
        String name=GMM.get(t);
        Decoded m=new Decoded(name==null?String.format("5GMM 0x%02x",t):name);
        m.up=UPLINK.contains(","+t+",");
        int cause=-1;
        if((t==0x44||t==0x4d||t==0x59||t==0x5f||t==0x64)&&b.length>3)cause=u(b,3);
        if(t==0x47)for(int i=4;i+1<b.length;i++)if(u(b,i)==0x58) { cause=u(b,i+1);break; }
        if(cause>=0) { m.detail=cause(CAUSES,cause);m.add("cause",m.detail); }
        switch(t) {
            case 0x41: s.v.registration="REGISTERING";m.event="NR_Registration_Request";
                m.detail=pick(u(b,3)&7,"initial","mobility updating","periodic updating","emergency");m.add("registrationType",m.detail);break;
            case 0x42: s.v.registration="REGISTERED";m.event="NR_Registration_Accept";
                try { s.v.guti=guti(b,4+u(b,3));if(s.v.guti!=null)m.own="5G-GUTI: "+s.v.guti+"\n"; } catch(IndexOutOfBoundsException e) { /* No identity in a short message. */ }
                break;
            case 0x44: s.v.registration="NOT REGISTERED";m.event="NR_Registration_Reject";break;
            case 0x45: case 0x47: s.v.registration="NOT REGISTERED";s.sessions.clear();m.event="NR_Deregistration";break;
            case 0x4c: m.event="NR_Service_Request";
                m.detail=pick((u(b,3)>>4)+1,"signalling","data","mobile terminated services","emergency services");m.add("serviceType",m.detail);break;
            case 0x4d: m.event="NR_Service_Reject";break;
            case 0x58: m.event="NR_Authentication_Reject";break;
            case 0x59: m.event="NR_Authentication_Failure";break;
            case 0x5f: m.event="NR_Security_Mode_Reject";break;
            default:
        }
        return m;
    }

    private static String cause(Map<Integer,String> names,int c) { String n=names.get(c);return "#"+c+(n==null?"":" "+n); }
    private static String pick(int i,String... names) { return i>=1&&i<=names.length?names[i-1]:null; }

    /** 5G-GUTI of Registration Accept (IEI 0x77, TS 24.501 9.11.3.4): "MCC MNC region set pointer TMSI". For the screen only. */
    private static String guti(byte[] b,int i) {
        if(i+14>b.length||u(b,i)!=0x77||u16(b,i+1)!=11||(u(b,i+3)&7)!=2)return null;
        i+=4;
        String mcc=""+(u(b,i)&15)+(u(b,i)>>4)+(u(b,i+1)&15),mnc=""+(u(b,i+2)&15)+(u(b,i+2)>>4)+(u(b,i+1)>>4==15?"":""+(u(b,i+1)>>4));
        return String.format(Locale.ROOT,"%s %s · AMF %d/%d/%d · TMSI %02X%02X%02X%02X",mcc,mnc,u(b,i+3),u16(b,i+4)>>6,u(b,i+5)&63,u(b,i+6),u(b,i+7),u(b,i+8),u(b,i+9));
    }

    private static Decoded session(byte[] b,State s) {
        int id=u(b,1),t=u(b,3);
        String name=GSM.get(t);
        Decoded m=new Decoded(name==null?String.format("5GSM 0x%02x",t):name);
        m.up=t==0xc1||t==0xc6||t==0xc9||t==0xcc||t==0xcd||t==0xd1||t==0xd4;
        m.add("pduSession",id);
        if((t==0xc3||t==0xca||t==0xcd||t==0xd2||t==0xd3||t==0xd6)&&b.length>4) { m.detail=cause(SM_CAUSES,u(b,4));m.add("cause",m.detail); }
        if(t==0xc3) { s.sessions.remove(id);m.event="NR_PDU_Session_Reject"; }
        else if(t==0xd4) s.sessions.remove(id);
        else if(t==0xd3)m.event="NR_PDU_Session_Release";
        else if(t==0xca||t==0xcd)m.event="NR_PDU_Session_Modification_Reject";
        else if(t==0xc2) {
            Session x=accept(b);
            x.id=id;x.active=true;s.sessions.put(id,x);
            m.event="NR_PDU_Session_Accept";
            m.detail="PDU "+id+(x.qi==RadioState.NONE?"":" · 5QI "+x.qi)+(x.ambr==null?"":" · AMBR "+x.ambr);
            m.add("5qi",x.qi);m.add("ambr",x.ambr);m.add("pduType",x.type);m.add("slice",x.slice);
            m.own=(x.dnn==null?"":"DNN: "+x.dnn+"\n")+(x.ip==null?"":"IP: "+x.ip+"\n");
        }
        return m;
    }

    /** TS 24.501 8.3.2. A message cut short keeps what was read before the cut. */
    private static Session accept(byte[] b) {
        Session x=new Session();
        try {
            x.type=pick(u(b,4)&7,"IPv4","IPv6","IPv4v6","Unstructured","Ethernet");
            int i=5+2+u16(b,5);
            if(u(b,i)>=6)x.ambr=rate(u(b,i+1),u16(b,i+2))+" / "+rate(u(b,i+4),u16(b,i+5));
            i+=1+u(b,i);
            while(i<b.length) {
                int iei=u(b,i);
                if(iei>=0x80) { i++;continue; }                        // half-octet elements
                if(iei==0x59||iei==0x56) { i+=2;continue; }
                boolean wide=iei>=0x70;
                int n=wide?u16(b,i+1):u(b,i+1),v=i+(wide?3:2);
                if(v+n>b.length)break;
                if(iei==0x29&&n>=5&&(u(b,v)&7)==1)x.ip=u(b,v+1)+"."+u(b,v+2)+"."+u(b,v+3)+"."+u(b,v+4);
                else if(iei==0x22&&n>=1)x.slice="SST "+u(b,v)+(n>=4?String.format(" SD %02X%02X%02X",u(b,v+1),u(b,v+2),u(b,v+3)):"");
                else if(iei==0x25)x.dnn=dnn(b,v,n);
                else if(iei==0x79)x.qi=qi(b,v,n);
                i=v+n;
            }
        } catch(IndexOutOfBoundsException e) { /* Keep what was read. */ }
        return x;
    }

    private static String dnn(byte[] b,int v,int n) {
        StringBuilder t=new StringBuilder();
        for(int i=v;i<v+n;) {
            int l=u(b,i++);
            if(l==0||i+l>v+n)return null;
            if(t.length()>0)t.append('.');
            for(int k=0;k<l;k++) { char c=(char)u(b,i++);if(c<33||c>126)return null;t.append(c); }
        }
        return t.length()==0?null:t.toString();
    }

    /** 5QI of the first QoS flow description (9.11.4.12): QFI, operation, number of parameters, then id, length, value. */
    private static int qi(byte[] b,int v,int n) {
        if(n<3)return RadioState.NONE;
        int count=u(b,v+2)&63,i=v+3;
        for(int k=0;k<count&&i+2<=v+n;k++) {
            if(u(b,i)==1&&u(b,i+1)==1)return u(b,i+2);
            i+=2+u(b,i+1);
        }
        return RadioState.NONE;
    }

    /** Session-AMBR (9.11.4.14): the unit is 1 Kbps times a power of four, from 1 Mbps on times a power of four of that. */
    static String rate(int unit,int value) {
        if(unit<1||unit>25)return "-";
        // 1, 4, 16, 64, 256 of Kbps, Mbps, Gbps, Tbps, Pbps
        double kbps=value*Math.pow(4,(unit-1)%5)*Math.pow(1000,(unit-1)/5);
        return kbps>=1e6?number(kbps/1e6)+" Gbps":kbps>=1000?number(kbps/1000)+" Mbps":number(kbps)+" Kbps";
    }
    private static String number(double v) { return v==Math.rint(v)?String.valueOf((long)v):String.format(Locale.ROOT,"%.1f",v); }
}
