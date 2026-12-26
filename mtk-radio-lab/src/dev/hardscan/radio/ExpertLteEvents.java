package dev.hardscan.radio;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Small decoder-owned snapshot for the expert LTE procedure pages; never mixes modem stacks. */
final class ExpertLteEvents {
    private static final String NA = "n/a";
    static final ExpertLteEvents EMPTY = new ExpertLteEvents(null,0);
    private final String[][] rach = new String[2][];
    private final DmfRank.Usage[] rank = new DmfRank.Usage[2];
    static final int R9_ROWS=4, R11_ROWS=2;
    private final String[][][] r9=new String[2][R9_ROWS][3], r11=new String[2][R11_ROWS][5];
    private final String[][][] sessions = new String[2][3][7];
    private final List<List<LteSignal>> signaling;
    private final SignalFlow.View[] flow = new SignalFlow.View[2];
    /** Calls over IMS, newest first. */
    @SuppressWarnings("unchecked") final List<ImsCall.Call>[] ims = new List[2];
    /** Calls that left LTE, newest first. */
    @SuppressWarnings("unchecked") final List<CallPath.Call>[] fallback = new List[2];
    private final List<List<LteEvents.Event>> events;
    /** VoLTE page: see volte(). */
    private final String[][] volte=new String[2][17];
    private final String[][] profile=new String[2][2];
    /** PUSCH ports the phone can use, 0 unknown. */
    final int ulPorts;
    private final EmLteScan.Mac[] mac=new EmLteScan.Mac[2];
    private final ModemCounters.Sim[] counters={new ModemCounters.Sim(),new ModemCounters.Sim()};
    private final long since;
    private final OtaScan.Ids[] ids={new OtaScan.Ids(),new OtaScan.Ids()};

    /** Counters of the MAC frame, null before the first one; stamps older than the screen are not for it. */
    EmLteScan.Mac mac(int slot) { return mac[slot]; }
    ModemCounters.Sim counters(int slot) { return counters[slot]; }
    boolean shown(long at) { return at>0&&at>=since; }

    private ExpertLteEvents(L1CellScan cells,long now) {
        ulPorts=cells==null?0:cells.ota.expertUlPorts();
        since=cells==null?0:cells.icd.screenSince;
        for(int slot=0;slot<2&&cells!=null;slot++) { mac[slot]=cells.em.mac(slot);counters[slot]=cells.counters.sim(slot).copy(); }
        if (cells != null) for (int i = 0; i < 2; i++) { flow[i] = cells.ota.flow.view(i); fallback[i] = cells.calls.view(i); ims[i] = cells.icdNative.ims.view(i); }
        signaling = cells==null ? java.util.Arrays.asList(Collections.emptyList(), Collections.emptyList())
            : java.util.Arrays.asList(Collections.unmodifiableList(cells.ota.expertSignal(0)),
            Collections.unmodifiableList(cells.ota.expertSignal(1)));
        events = java.util.Arrays.asList(cells==null?Collections.emptyList():cells.events.lte.of(0),
            cells==null?Collections.emptyList():cells.events.lte.of(1));
        for(int slot=0;slot<2;slot++) {
            if(cells!=null)volte(volte[slot],cells,slot,now);
            buffer[slot]=cells==null?null:buffer(cells.icdNative.voice.call(slot),now);
            for(int i=0;i<volte[slot].length;i++)if(volte[slot][i]==null)volte[slot][i]=NA;
        }
        for (int slot=0;slot<2;slot++) {
            rach[slot] = cells==null ? new String[22] : cells.icd.expertRach(slot,now,cells.ota);
            EmLteScan.Access access = cells==null ? null : cells.em.access(slot,cells.icd.screenSince);
            DmfRach.Shown attempt = cells==null ? null : cells.icd.rachAttempt(slot);
            // The frame comes up to 1.5 s after the attempt: until then it still tells of the access before.
            if (access!=null && attempt!=null && attempt.at>access.at) access=null;
            if (access!=null && now>=access.at) {
                String[] r=rach[slot];
                // The other way round: an access the text gave to no SIM must not stand next to the attempt before it.
                if (attempt!=null && access.at-attempt.at>1700 && r[16]!=null && r[16].startsWith("Последняя попытка")) {
                    r[1]=r[8]=r[10]=r[11]=null;r[16]="Кадр MAC модема";
                }
                if (r[1]==null) r[1]=EmLteScan.accessReason(access.reason);
                r[2]=String.format("%d (0x%04X)",access.cRnti,access.cRnti);
                r[9]=access.delay+" мс";
                if (access.preamble!=RadioState.NONE) r[20]=access.preamble+(access.contention?"":" · выделенная");
                // The modem's own value; without it stays the one computed from prach-ConfigIndex.
                if (access.raRnti!=RadioState.NONE) r[3]=Integer.toString(access.raRnti);
                if (r[10]==null) r[10]=access.contention?"Contention Based":"Contention Free";
                if (r[11]==null) r[11]="Success";
                r[19]="Msg1 "+(access.last>access.first?access.first+"…"+access.last:""+access.first)+" · RAR "+access.rar
                    +(access.msg4==RadioState.NONE?"":" · Msg4 "+access.msg4)+" мс";
            }
            EmLteScan.Prach sent = cells==null ? null : cells.em.prach(slot,cells.icd.screenSince);
            if (sent!=null && now>=sent.at) {
                String v=sent.dbm+" dBm"+(now-sent.at<=3000 ? "" : " ↺"+(now-sent.at)/1000+"с");
                if (rach[slot][5]==null) rach[slot][5]=v;
                // Of several preambles the frame keeps the last one, each louder than the one before.
                if (rach[slot][4]==null && cells.icd.singlePreamble(slot,sent.at)) rach[slot][4]=v;
            }
            if(cells!=null)nativeAccess(slot,cells);
            for (int i=0;i<rach[slot].length;i++) if(rach[slot][i]==null) rach[slot][i]=NA;
            for (String[] session:sessions[slot]) java.util.Arrays.fill(session,NA);
            rank[slot] = cells==null ? new DmfRank.Usage() : cells.icd.rankUsage(slot,now);
            fill(r9[slot],cells,OtaScan.RACH_R9,slot,now);
            fill(r11[slot],cells,OtaScan.RACH_R11,slot,now);
            if(cells==null) continue;
            profile[slot]=cells.ota.expertProfile(slot);
            String[] can=cells.ota.expertCaps(slot);
            if(can!=null) { caps[slot]=UeCapability.unpack(can[0]);capsDate[slot]=can[1]; }
            OtaScan.Ids own=ids[slot]=cells.ota.expertIds(slot);
            int i=0;
            for (Map.Entry<Integer,OtaScan.Bearer> bearer:cells.ota.expertBearers(slot).entrySet()) {
                if (i==sessions[slot].length) break;
                String[] row=sessions[slot][i++];
                OtaScan.Bearer b=bearer.getValue();
                row[0]=b.dedicated?"Dedicated":"Default";
                row[1]=Integer.toString(b.qci);
                row[2]=Integer.toString(bearer.getKey());
                row[3]=b.active?"Active":"Active Pending"; // Active only after the phone's Accept.
                if(b.ambr!=null)row[5]=b.ambr;
                NasIds.Pdn p=own.pdns.get(bearer.getKey());
                if(p!=null) { if(p.apn!=null)row[4]=p.apn;if(p.ip!=null)row[6]=p.ip; }
            }
            // What Android has now goes before the saved values; the modem hides the addresses in its trace.
            for(boolean ims:new boolean[]{false,true}) {
                NasIds.Net live=NasIds.net(slot,ims);
                if(live==null||own.detached&&i==0)continue;
                String[] row=null;
                for(int j=0;j<i&&row==null;j++)if("Default".equals(sessions[slot][j][0])&&"5".equals(sessions[slot][j][1])==ims)row=sessions[slot][j];
                if(row==null&&i<sessions[slot].length) {
                    row=sessions[slot][i++];row[0]="Default";row[3]="Active";
                    NasIds.Pdn known=ims?own.ims:own.data;
                    // The saved bearer describes this connection only when it is the same APN.
                    if(known!=null&&known.apn!=null&&known.apn.equalsIgnoreCase(live.apn)) {
                        row[1]=Integer.toString(known.qci);row[2]=Integer.toString(known.ebi);
                        if(known.ambr!=null)row[5]=known.ambr+NasIds.date(known.wallMs);
                    }
                }
                if(row==null)continue;
                if(live.apn!=null)row[4]=live.apn;
                if(live.ip!=null)row[6]=live.ip;
            }
            // No activation in this recording: the last connections of this SIM card, with their date instead of a state.
            if(i==0&&!own.detached)for(NasIds.Pdn p:new NasIds.Pdn[]{own.data,own.ims})if(p!=null) {
                String[] row=sessions[slot][i++];
                row[0]="Default";row[1]=Integer.toString(p.qci);row[2]=Integer.toString(p.ebi);row[3]=NasIds.date(p.wallMs).trim();
                if(p.apn!=null)row[4]=p.apn;if(p.ambr!=null)row[5]=p.ambr;if(p.ip!=null)row[6]=p.ip;
            }
            textBearers(sessions[slot],i,cells.icd.textBearers(slot,cells.ota.expertClosed(slot)));
            QosAsked.Told asked=own.detached?null:QosAsked.of(slot);
            QosAsked.fill(sessions[slot],asked);
            if(asked!=null)profile[slot][0]=QosAsked.better(profile[slot][0],asked.data);
            if(asked!=null&&asked.bands!=null&&(profile[slot][1]==null||profile[slot][1].contains("↺")))profile[slot][1]=asked.bands;
            turns[slot]=cells.events.lte.turns(slot,now);
            QosAsked.ids(own,asked);
        }
    }

    /** 0 call id, 1 request, 2 response, 3 technology, 4 type, 5 latency, 6 jitter, 7 payload, 8 loss,
     *  then downlink and uplink: 9 SSRC, 11 codec, 13 rate, 15 compressed header. Only what the modem or the SIP text names. */
    private static void volte(String[] r,L1CellScan cells,int slot,long now) {
        EmVolteScan.Voice v=cells.emVolte.voice(slot);
        SipScan sip=cells.sip;
        // The registration does not tell its SIM in the text; the modem's own event frame next to it does.
        boolean mine=sip.at>0&&(sip.slot==slot||sip.slot<0&&cells.emVolte.slot==slot);
        if(mine) { r[0]=sip.callId;r[1]=sip.request;r[2]=sip.response; }
        if(v.callId!=null&&(r[0]==null||v.callAt>=sip.at))r[0]=v.callId;
        if(v.sipAt>0&&(!mine||v.sipAt>sip.at+1000)) { r[1]=v.request;r[2]=answer(v.response); }
        java.util.List<ImsCall.Call> dialogs=cells.icdNative.ims.view(slot);
        ImsCall.Call dialog=dialogs.isEmpty()?null:dialogs.get(0);
        if(dialog!=null&&(!mine||sip.callId==null||sip.callId.equals(dialog.id))) {
            r[0]=dialog.id;
            for(ImsCall.Message x:dialog.lines)if(x.code==0)r[1]=x.name();else r[2]=answer(Integer.toString(x.code));
        }
        boolean call=cells.mipc.volteCall(slot);
        if(call||EmVolteScan.fresh(v.last(),now)) { r[3]="VoLTE";r[4]="Voice"; }
        if(v.latency!=RadioState.NONE&&(!call||now-v.latencyAt<=6000))r[5]=aged(v.latency+" ms",v.latencyAt,now);
        if(v.jitter!=RadioState.NONE)r[6]=each5s(v.jitter+" ms",v.jitterAt,now);
        if(v.payload!=RadioState.NONE)r[7]=aged(Integer.toString(v.payload),v.payloadAt,now);
        if(!Double.isNaN(v.loss))r[8]=each5s(String.format(java.util.Locale.ROOT,"%.1f %%",v.loss),v.lossAt,now);
        for(int i=0;i<2;i++) {
            r[9+i]=v.ssrc[i];
            if(sip.codec!=null&&sip.slot==slot)r[11+i]=sip.codec.split(" ",2)[0];
            // The codec at work, from the frame that also serves 2G calls; the SIP text only names the agreed one.
            EmGsmScan.Speech speech=cells.emGsm.speech;
            if(call&&speech!=null&&EmVolteScan.fresh(speech.at,now)) {
                String used=EmGsmScan.codec(i==0?speech.dl:speech.ul);
                if(!NA.equals(used))r[11+i]=used.replace(" kbps","");
            }
            if(v.kbps[i]>=0)r[13+i]=aged(String.format(java.util.Locale.ROOT,"%.1f Kbps",v.kbps[i]),v.rateAt[i],now);
        }
        nativeVoice(r,cells.icdNative.voice,slot,now,call);
        LteVoice.Voice bearer=call?cells.em.voice.voice(slot,now):null;
        if(bearer==null)return;
        if(r[8]==null&&bearer.received>0)r[8]=String.format(java.util.Locale.ROOT,"%.1f %%",100.0*bearer.lost/(bearer.lost+bearer.received));
        Integer bits=cells.icd.snBits.get(slot).get("DRB"+bearer.rb);
        if(bits==null||bits!=7&&bits!=12)return;
        bearer.snBytes=bits==7?1:2;
        for(int i=0;i<2;i++) {
            int frame=LteVoice.frame(r[11+i],sip.octets);
            // The packets themselves tell the size of a speech frame of any codec.
            int seen=cells.icdNative.voice.speech(slot,i,now);
            if(frame<0)frame=seen;
            if(i==0&&r[7]==null&&frame>0)r[7]=Integer.toString(frame+12);
            double rate=LteVoice.kbps(bearer,i,frame),head=LteVoice.rohc(bearer,i,frame,sip.header>0?sip.header:cells.icdNative.ims.header(slot));
            if(r[13+i]==null&&!Double.isNaN(rate))r[13+i]=String.format(java.util.Locale.ROOT,"%.1f Kbps",rate);
            if(!Double.isNaN(head))r[15+i]=String.format(java.util.Locale.ROOT,"%.1f %%",head);
        }
    }
    /** The native ICD records of the call where EM, SIP and the modem text gave nothing. */
    private static void nativeVoice(String[] r,IcdVoice voice,int slot,long now,boolean call) {
        IcdVoice.Call c=voice.call(slot);
        if(c.technologyAt>0&&now-c.technologyAt<7200000&&(r[3]==null||"VoLTE".equals(r[3]))) {
            if(c.technology!=null)r[3]=c.technology;
            if(c.type!=null)r[4]=c.type;
        }
        // It comes with the end of a call: during the next one it would be of another call.
        if(!call&&r[5]==null&&c.roundTripMs!=RadioState.NONE&&now-c.endAt<600000)r[5]=aged(c.roundTripMs+" ms",c.endAt,now);
        if(r[6]==null&&c.jitter!=RadioState.NONE&&EmVolteScan.fresh(c.jitterAt,now))r[6]=aged(c.jitter+" ms",c.jitterAt,now);
        if(r[7]==null&&c.payload!=RadioState.NONE&&EmVolteScan.fresh(c.rateAt[0],now))r[7]=aged(Integer.toString(c.payload),c.rateAt[0],now);
        if(r[8]==null&&!Double.isNaN(c.loss)&&EmVolteScan.fresh(c.lossAt,now))r[8]=aged(String.format(java.util.Locale.ROOT,"%.1f %%",c.loss),c.lossAt,now);
        for(int i=0;i<2;i++) {
            if(r[11+i]==null)r[11+i]=voice.codec(slot,i,now);
            if(!EmVolteScan.fresh(c.rateAt[i],now))continue;
            if(r[9+i]==null)r[9+i]=c.ssrc[i];
            if(r[13+i]==null)r[13+i]=aged(String.format(java.util.Locale.ROOT,"%.1f Kbps",c.kbps[i]),c.rateAt[i],now);
        }
    }
    private final String[][] buffer=new String[2][];
    /** Buffer delay, late and dropped packets, reason of the losses; null without a call. */
    String[] buffer(int slot) { return buffer[slot]; }
    private static String[] buffer(IcdVoice.Call c,long now) {
        boolean delay=EmVolteScan.fresh(c.bufferAt,now),depth=EmVolteScan.fresh(c.depthAt,now),packets=EmVolteScan.fresh(c.packetsAt,now),reason=EmVolteScan.fresh(c.reasonAt,now);
        if(!delay&&!depth&&!packets&&!reason)return null;
        return new String[]{depth?c.depth+" / "+c.target+" мс":delay?c.bufferMean+" мс":NA,packets?c.late+" / "+c.dropped+" из "+c.packets:NA,
            reason&&c.reason!=null?c.reason:reason?"Нет":NA,depth?c.underrun+" / "+c.discarded:NA};
    }
    private final IcdNative.Access[] access=new IcdNative.Access[2];
    /** Settings of the access as the MAC of the phone holds them; null when they are not of this cell. */
    IcdNative.Access access(int slot) { return access[slot]; }
    /** SIB2 of this recording goes first; a stored one gives way to what the MAC has now. */
    private void nativeAccess(int slot,L1CellScan cells) {
        IcdScan.Cc pc=cells.icd.pcell(slot);
        IcdNative.Access a=pc==null?null:cells.icdNative.access(slot,pc.earfcn,pc.pci);
        if(a==null)return;
        access[slot]=a;
        String[] r=rach[slot];
        String[] v={Integer.toString(a.preambles),a.step+" дБ",a.contention+" мс",a.window+" мс"};int[] at={6,7,12,13};
        boolean used=false;
        for(int i=0;i<4;i++)if(r[at[i]]==null||r[at[i]].contains("↺")) { r[at[i]]=v[i];used=true; }
        if(used)r[17]="MAC модема"+(r[17]!=null&&r[17].startsWith("сохран")?" · индекс "+r[17]:"");
    }
    /** The report comes once in five seconds: until the next one it is the present value. */
    private static String each5s(String v,long at,long now) { return now-at<=6000?v:aged(v,at,now); }
    private static String aged(String v,long at,long now) { return now-at<=3000?v:v+" ↺"+(now-at)/1000+"с"; }
    private static String answer(String code) {
        if(code==null)return null;
        String s=code.matches("[1-6][0-9]{2}")?Causes.sip(Integer.parseInt(code)):null;
        return s==null?code:code+" "+s;
    }
    String[] volte(int slot) { return volte[slot].clone(); }
    /** Newest first. */
    List<LteEvents.Event> events(int slot) { return events.get(slot); }

    /** QCI and bearer number of a connection made before the recording: the modem names them in its text. */
    static void textBearers(String[][] rows,int used,Map<Integer,Integer> text) {
        int data=0;
        for(int q:text.values())if(q>5)data++;
        for(Map.Entry<Integer,Integer> t:text.entrySet()) {
            String qci=t.getValue().toString(),ebi=t.getKey().toString();
            String[] row=null;boolean known=false;
            for(int j=0;j<used;j++) {
                known|=ebi.equals(rows[j][2]);
                // Android names the APN of the data connection, not its bearer: only a single one can be meant.
                if(row==null&&data==1&&t.getValue()>5&&"Default".equals(rows[j][0])&&NA.equals(rows[j][1])&&!"ims".equalsIgnoreCase(rows[j][4]))row=rows[j];
            }
            if(known)continue;
            if(row==null) {
                if(used==rows.length)continue;
                row=rows[used++];row[3]="Active";
            }
            row[1]=qci;row[2]=ebi;
        }
    }

    /** Time of the report, preambles, contention; R11 also maximum power and the age of the failure at the report. */
    private static void fill(String[][] rows,L1CellScan cells,int kind,int slot,long now) {
        List<OtaScan.RachUe> got=cells==null?Collections.emptyList()
            :cells.ota.expertRachReports(kind,slot,now,cells.icd.screenSince);
        for(int i=0;i<rows.length;i++) {
            java.util.Arrays.fill(rows[i],NA);
            if(i>=got.size()) continue;
            OtaScan.RachUe v=got.get(i);
            rows[i][0]=v.clock; rows[i][1]=Integer.toString(v.preambles); rows[i][2]=v.contention?"да":"нет";
            if(kind==OtaScan.RACH_R11) { rows[i][3]=v.maxTxPower?"да":"нет"; rows[i][4]=v.failureAgeS+" с"; }
        }
    }

    static ExpertLteEvents capture(L1CellScan cells,long now) {
        return new ExpertLteEvents(cells,now);
    }

    /** Shares of reported RI on the current cell; the counts are not modified after the capture. */
    DmfRank.Usage rank(int slot) { return rank[slot]; }
    String[] rach(int slot) { return rach[slot].clone(); }
    String[] r9(int slot,int i) { return r9[slot][i].clone(); }
    String[] r11(int slot,int i) { return r11[slot][i].clone(); }

    String[][] sessions(int slot) {
        String[][] rows=sessions[slot].clone();
        for(int i=0;i<rows.length;i++) rows[i]=rows[i].clone();
        return rows;
    }

    /** Identities for the screen only; they are not observed by the screen trace. */
    OtaScan.Ids ids(int slot) { return ids[slot]; }
    /** AMBR of the data bearer and bands of the phone, null when unknown. */
    String ambr(int slot) { return profile[slot][0]; }
    /** With UL MIMO in the phone the network decides, and nothing here tells how: only a sure 1 is shown. */
    String ulAntennas() { return ulPorts==1?"1":null; }
    String bands(int slot) { return profile[slot][1]; }
    private final UeCapability[] caps=new UeCapability[2];
    private final String[] capsDate=new String[2];
    /** Told to the network by the phone, null when never seen. */
    UeCapability caps(int slot) { return caps[slot]; }
    String capsDate(int slot) { return capsDate[slot]; }
    private final String[] turns=new String[2];
    /** SCells added and taken back again and again, or null. */
    String turns(int slot) { return turns[slot]; }

    SignalFlow.View flow(int slot) { return flow[slot]; }
    /** Newest first. */
    List<LteSignal> signaling(int slot) { return signaling.get(slot); }
}
