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
    private final String[][] profile=new String[2][2];
    /** PUSCH ports the phone can use, 0 unknown. */
    final int ulPorts;
    private final EmLteScan.Mac[] mac=new EmLteScan.Mac[2];
    private final long since;
    private final OtaScan.Ids[] ids={new OtaScan.Ids(),new OtaScan.Ids()};

    /** Counters of the MAC frame, null before the first one; stamps older than the screen are not for it. */
    EmLteScan.Mac mac(int slot) { return mac[slot]; }
    boolean shown(long at) { return at>0&&at>=since; }

    private ExpertLteEvents(L1CellScan cells,long now) {
        ulPorts=cells==null?0:cells.ota.expertUlPorts();
        since=cells==null?0:cells.icd.screenSince;
        for(int slot=0;slot<2&&cells!=null;slot++)mac[slot]=cells.em.mac(slot);
        signaling = cells==null ? java.util.Arrays.asList(Collections.emptyList(), Collections.emptyList())
            : java.util.Arrays.asList(Collections.unmodifiableList(cells.ota.expertSignal(0)),
            Collections.unmodifiableList(cells.ota.expertSignal(1)));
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
            for (int i=0;i<rach[slot].length;i++) if(rach[slot][i]==null) rach[slot][i]=NA;
            for (String[] session:sessions[slot]) java.util.Arrays.fill(session,NA);
            rank[slot] = cells==null ? new DmfRank.Usage() : cells.icd.rankUsage(slot,now);
            fill(r9[slot],cells,OtaScan.RACH_R9,slot,now);
            fill(r11[slot],cells,OtaScan.RACH_R11,slot,now);
            if(cells==null) continue;
            profile[slot]=cells.ota.expertProfile(slot);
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
        }
    }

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

    /** Newest first. */
    List<LteSignal> signaling(int slot) { return signaling.get(slot); }
}
