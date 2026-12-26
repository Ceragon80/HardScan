package dev.hardscan.radio;

import java.util.List;
import java.util.Locale;

/**
 * Graphic screen in the style of NSG: one card per SIM with level scales (RSRP/RSRQ/SINR or RxLev/RxQual/C-I),
 * throughput and signal charts over the last three minutes, carriers and neighbours as bars, then recent events.
 * Pure drawing on a GraphPainter, so the same code runs on the phone and in the offline preview.
 */
final class RadioGraph {
    static final int BG = 0xff0e1116, CARD = 0xff171b22, LINE = 0xff2a303a, TEXT = 0xffe8ecf1, DIM = 0xff8a94a3;
    static final int GREEN = 0xff2ecc71, LIME = 0xffa3d94b, YELLOW = 0xfff4d03f, ORANGE = 0xfff39c12, RED = 0xffe74c3c, GRAY = 0xff4a5260;
    static final int BLUE = 0xff4da3ff, PINK = 0xffff7ab6, CYAN = 0xff3dd6d0;
    private static final int[] ZONES = {RED, ORANGE, YELLOW, LIME, GREEN};

    private final GraphPainter p;
    private final float d, width;
    private String carrierPrefix = "";
    private float y;
    private OverviewHistory overview;
    private OverviewHistory.Cell previous;

    private RadioGraph(GraphPainter p, float width, float density) {
        this.p = p;
        this.width = width;
        this.d = density;
    }

    /** Draws the snapshot from the top; returns the height used. A null snap draws the waiting hint. */
    static float draw(GraphPainter p, RadioState.Snap s, float width, float density, String hint) {
        return draw(p, s, width, density, hint, -1);
    }

    static float draw(GraphPainter p, RadioState.Snap s, float width, float density, String hint, int selected) {
        return draw(p, s, width, density, hint, selected, false);
    }

    static float draw(GraphPainter p, RadioState.Snap s, float width, float density, String hint, int selected, boolean carriers) {
        return draw(p,s,width,density,hint,selected,carriers,null);
    }

    static float draw(GraphPainter p, RadioState.Snap s, float width, float density, String hint, int selected, boolean carriers,
                      OverviewHistory overview) {
        RadioGraph g = new RadioGraph(p, width, density);
        g.overview = overview;
        if (carriers && selected >= 0) return g.carrierPage(s, selected);
        return g.all(s, hint, selected);
    }

    private float carrierPage(RadioState.Snap s, int slot) {
        RadioState.Sim sim = s == null ? new RadioState.Sim() : s.sims[slot];
        boolean modem = s != null && s.fromModem;
        frameMs = s == null ? 0 : s.nowMs;
        float x = 22*d;
        y = 8*d;
        section("SIM " + (slot+1) + " · LTE · " + (modem ? "модем" : "Android"), x);
        y += 14*d;
        p.text(!modem ? "Для детализации нужен поток модема" :
                !sim.empty() && !sim.lte() ? "Нет данных LTE для этой SIM" : "↺ последнее · * диапазон по EARFCN",
                x,y,12*d,false,DIM,GraphPainter.LEFT);

        RadioState.Carrier[] cards = new RadioState.Carrier[8];
        if (modem && (sim.empty() || sim.lte())) {
            for (RadioState.Carrier k : sim.carriers)
                if (k.index >= 0 && k.index < cards.length && cards[k.index] == null) cards[k.index]=k;
            if (cards[0] == null) cards[0]=sim.lastCard;
        }
        double[] band = RadioState.lteBand(sim.earfcn);
        for (int i=0; i<cards.length; i++) {
            carrierPrefix = "cc"+i+"_";
            RadioState.Carrier k = cards[i];
            if (k == null) {
                k = new RadioState.Carrier();
                k.label = i == 0 ? "PCell" : "SCell" + i;
                if (i == 0 && modem && sim.lte() && sim.earfcn != RadioState.NONE && sim.pci != RadioState.NONE) {
                    k.label += " " + sim.earfcn + "/" + sim.pci;
                    k.primary=true;
                    k.bwMHz=sim.bwMHz;
                }
            }
            boolean fresh = k.measuredUntil > 0 && frameMs <= k.measuredUntil;
            boolean rx = k.rxUntil > 0 && frameMs <= k.rxUntil;
            float top = y+12*d;
            float bottom = top + 326*d;
            p.rect(10*d,top,width-10*d,bottom,14*d,CARD);
            y = top+23*d;
            p.text(k.label,x,y,14*d,true,TEXT,GraphPainter.LEFT);
            String widthShown=(k.bwMHz>0 ? RadioState.mhz(k.bwMHz) : "—")+" МГц";
            p.text(widthShown,width-x,y,13*d,false,BLUE,GraphPainter.RIGHT);
            observed("bw",widthShown,y);
            y += 22*d;
            p.text(rx ? "DL · Приём PDSCH" : "DL · Нет свежего подтверждения PDSCH",
                    x,y,12*d,false,rx?GREEN:DIM,GraphPainter.LEFT);
            for (int cw=0; cw<2; cw++) {
                RadioState.DlRow row = k.dl[cw];
                boolean valid = row != null && frameMs >= row.at && frameMs-row.at <= 3000 && frameMs <= k.configUntil;
                y += 18*d;
                RadioState.DlRow err=k.errors[cw];
                boolean current=valid && err==row;
                String bps=row==null?"—":row.bps+" бит/с"+(valid?"":age(row.at));
                String bler=err==null?"—":err.bler+" %"+(current?"":age(err.at));
                p.text("CW"+cw+" · "+bps,x,y,11*d,false,valid?TEXT:DIM,GraphPainter.LEFT);
                p.text("BLER "+bler,width-x,y,11*d,false,current?TEXT:DIM,GraphPainter.RIGHT);
                observed("cw"+cw+"_bps",bps,y);
                observed("cw"+cw+"_bler",bler,y);
            }
            y += 18*d;
            String ul="—";
            if (k.primary && band != null && band[4] >= 0) {
                if (sim.freshUl(frameMs)) ul = sim.reportedUl + " · модем";
                else if (k.ulReportedAt > 0 && k.ulReportedAt <= frameMs && k.reportedUl == RadioState.expectedUl(sim.earfcn))
                    ul = k.reportedUl + " · модем" + (frameMs-k.ulReportedAt > RadioState.STREAM_TIMEOUT ? age(k.ulReportedAt) : "");
                else ul = RadioState.expectedUl(sim.earfcn) + (band[4] == 0 ? " · расчёт TDD" : " · расчёт FDD");
            }
            p.text("UL EARFCN "+ul,x,y,12*d,false,BLUE,GraphPainter.LEFT);
            y += 24*d;
            p.text("Сигнал",x,y,13*d,true,BLUE,GraphPainter.LEFT);
            history=k; start=0;
            metricRow(fresh, new String[]{"RSRP, дБм","RSRQ, дБ","SINR, дБ"}, k.rsrp,k.rsrq,k.sinr);
            y += 21*d;
            p.text("MIMO · DL",x,y,13*d,true,BLUE,GraphPainter.LEFT);
            start=3;
            metricRow(fresh, new String[]{"CQI CW0","CQI CW1","RI","TM"}, k.cqi0,k.cqi1,k.ri,k.tm);
            y += 20*d;
            history=null;
            p.text("Rx0–3",x,y,13*d,true,BLUE,GraphPainter.LEFT);
            String[] rows = {k.rxPower,k.rxSinr,k.rxRssi};
            String[] names = {"RSRP, дБм","SINR, дБ","RSSI, дБм"};
            for (int n=0;n<3;n++) {
                y += 17*d;
                p.text(names[n],x,y,12*d,false,DIM,GraphPainter.LEFT);
                boolean current=fresh && rows[n]!=null;
                String line=current ? rows[n] : k.lastRx[n]!=null ? k.lastRx[n]+age(k.rxTime[n]) : "— / — / — / —";
                p.text(line,width-x,y,12*d,false,current?TEXT:DIM,GraphPainter.RIGHT);
                observed(n==0?"rsrp_rx":n==1?"sinr_rx":"rssi_rx",line,y);
            }
            y = bottom;
            // Keep the unbound rows reachable without scrolling past every empty SCell.
            if (i==1) unassigned(sim, modem, slot, x);
        }
        y+=22*d;
        p.text("RI — индикатор ранга из отчёта",x,y,12*d,false,DIM,GraphPainter.LEFT);
        return y+20*d;
    }

    private void unassigned(RadioState.Sim sim, boolean modem, int slot, float x) {
        y+=24*d;
        p.text("PDSCH · Сота не определена",x,y,14*d,true,TEXT,GraphPainter.LEFT);
        float right=x+(width-2*x)/2;
        for (int i=0;i<sim.unassignedDl.length;i+=2) {
            for (int cw=0;cw<2;cw++) {
                RadioState.DlRow row=modem ? sim.unassignedDl[i+cw] : null;
                boolean fresh=row!=null && frameMs>=row.at && frameMs-row.at<=3000;
                float col=cw==0 ? x : right;
                String channel="SIM "+(slot+1)+" · CC"+(i/2)+" · CW"+cw+(row!=null && !fresh ? age(row.at) : "");
                String stats=(row==null ? "—" : row.bps)+" бит/с · BLER "+(row!=null && row.tb>0 ? row.bler+" %" : "—");
                carrierColumn(channel,col,y+19*d,right-x-4*d,fresh?BLUE:DIM);
                carrierColumn(stats,col,y+35*d,right-x-4*d,fresh?TEXT:DIM);
            }
            y+=35*d;
        }
    }

    private void carrierColumn(String value, float x, float y, float maxWidth, int color) {
        float size=11*d;
        float w=p.measure(value,size,false);
        if (w>maxWidth) size*=Math.max(1,maxWidth)/w;
        p.text(value,x,y,size,false,color,GraphPainter.LEFT);
    }

    private RadioState.Carrier history;
    private int start;
    private String age(long at) { return " ↺"+Math.max(0,(frameMs-at)/1000)+"с"; }

    private void metricRow(boolean fresh, String[] labels, int... values) {
        if (bare) {
            // Android has no history of these fields by carrier.
            int n=0;String[] l=new String[labels.length];int[] v=new int[labels.length];
            for (int j=0;j<labels.length;j++) if (values[j]!=RadioState.NONE && values[j]!=-255 && values[j]!=255) { l[n]=labels[j];v[n++]=values[j]; }
            if (n==0) return;
            labels=java.util.Arrays.copyOf(l,n);values=java.util.Arrays.copyOf(v,n);
        }
        for (int j=0;j<labels.length;j++) {
            float x=22*d+j*(width-44*d)/labels.length;
            int v=values[j];
            boolean ok=fresh && v!=RadioState.NONE && v!=-255 && v!=255;
            p.text(labels[j],x,y+21*d,12*d,false,DIM,GraphPainter.LEFT);
            int field=start==2 ? (j==0?-1:j==1?3:5) : start+j;
            boolean old=!ok && history!=null && field>=0 && history.time[field]>0;
            String key = labels[j].equals("RSSI, дБм") ? "RSSI" : labels[j].equals("BLER DL, %") ? "BLER DL"
                    : labels[j].equals("BLER UL, %") ? "BLER UL" : labels[j];
            OverviewHistory.Reading prior=ok || old ? null : old(key);
            String val=ok?String.valueOf(v):old?history.shown[field]+age(history.time[field])
                    :prior==null?"—":prior.value+age(prior.at);
            p.text(val,x,y+43*d,(old || prior!=null ? 11 : 18)*d,true,ok?TEXT:DIM,GraphPainter.LEFT);
            observed(metricKey(labels[j]),val,y+43*d);
        }
        y += 48*d;
    }

    private long frameMs;
    private boolean sourceModem;
    /** Without the modem: a field that Android does not give takes no place. */
    private boolean bare;
    private EmLteScan.Sample unassignedEmTa;
    private float all(RadioState.Snap s, String hint, int selected) {
        frameMs = s == null ? 0 : s.nowMs;
        sourceModem = s != null && s.fromModem;
        bare = s != null && s.androidOnly;
        unassignedEmTa = sourceModem ? s.unassignedEmTa : null;
        float m = 10 * d;
        y = m;
        // The selected SIM keeps its overview grid even before the first LTE sample.
        if (selected >= 0) {
            y += 12*d;
            if (!bare || s.gps != null) p.text(s != null && s.gps != null ? s.gps : "GPS: нет свежих координат", width-m,y,12*d,false,DIM,GraphPainter.RIGHT);
            y += 12*d;
            RadioState.Sim sim = s == null ? null : s.sims[selected];
            List<RadioState.Point> hist = s == null ? java.util.Collections.emptyList() : recent(s.history[selected]);
            boolean empty = sim == null || sim.empty();
            if (empty) {
                sim = new RadioState.Sim();
                sim.slot=selected; sim.tech="LTE"; sim.android=s==null || !s.fromModem;
            }
            if (empty && hint!=null) fit(hint,m,width-m,y,11*d,DIM);
            y+=10*d;
            simCard(sim,empty ? java.util.Collections.emptyList() : hist,m,s==null ? null : s.metadata[selected],
                    s==null ? null : s.androidReference[selected],empty,s==null ? java.util.Collections.emptyList() : s.events);
            return y+m;
        }
        boolean any = false;
        if (s != null) for (RadioState.Sim sim : s.sims) any |= !sim.empty();
        if (!any) {
            float top = y;
            float h = 120 * d;
            p.rect(m, top, width - m, top + h, 14 * d, CARD);
            p.text(selected < 0 ? "Нет данных сети" : "SIM " + (selected + 1) + " · нет данных", width / 2, top + 50 * d, 18 * d, true, TEXT, GraphPainter.CENTER);
            if (selected < 0 || s == null || s.sims[1 - selected].empty()) p.text(hint == null ? "Нажмите ☰ внизу → «Подключиться к модему», чтобы получать данные модема" : hint, width / 2, top + 80 * d, 13 * d, false, DIM, GraphPainter.CENTER);
            y = top + h + m;
        }
        if (s != null) { y += 12 * d; if (s.gps != null) p.text(s.gps, width - m, y, 12 * d, false, DIM, GraphPainter.RIGHT); y += 6 * d; }
        if (s != null) {
            int[] order = selected >= 0 ? new int[]{selected} : s.dataSlot == 1 ? new int[]{1, 0} : new int[]{0, 1};
            for (int slot : order) {
                RadioState.Sim sim = s.sims[slot];
                if (sim.empty()) continue;
                simCard(sim, recent(s.history[slot]), m, s.metadata[slot],s.androidReference[slot],false,null);
                y += m;
            }
            if (!s.events.isEmpty()) {
                eventsCard(s.events, m);
                y += m;
            }
        }
        return y;
    }

    // ---------- SIM card ----------

    /** The small charts here show five minutes. */
    private static List<RadioState.Point> recent(List<RadioState.Point> h) { return h.subList(Math.max(0, h.size() - 300), h.size()); }
    private void simCard(RadioState.Sim sim, List<RadioState.Point> hist, float m, RadioState.Sim meta, RadioState.Sim reference, boolean empty,List<String> events) {
        float top = y, l = m, r = width - m, pad = 12 * d;
        float x0 = l + pad, x1 = r - pad;
        // Background is drawn after the height is known: draw content into the painter first would hide it, so
        // measure in a first pass with a recording painter.
        Recorder rec = new Recorder(p);
        RadioGraph inner = new RadioGraph(rec, width, d);
        inner.frameMs = frameMs;
        inner.sourceModem = sourceModem;
        inner.bare = bare;
        inner.unassignedEmTa = unassignedEmTa;
        inner.y = top + pad;
        inner.previous = overview == null || empty ? null : overview.cell(sim.slot);
        inner.simContent(sim, hist, x0, x1, meta,reference,empty,events);
        float bottom = inner.y + pad * 0.5f;
        p.rect(l, top, r, bottom, 14 * d, CARD);
        if (sim.data) p.rect(l, top, l + 4 * d, bottom, 2 * d, BLUE);
        rec.replay();
        y = bottom;
    }

    private void simContent(RadioState.Sim sim, List<RadioState.Point> hist, float x0, float x1, RadioState.Sim meta, RadioState.Sim reference, boolean empty,List<String> events) {
        boolean lte = sim.rsrpLike();
        boolean nr = "NR".equals(sim.tech), g3 = "3G".equals(sim.tech);
        float base = y + 18 * d;
        p.text(empty?"SIM "+(sim.slot+1)+" · нет данных":"SIM"+(sim.slot+1),x0,base,18*d,true,TEXT,GraphPainter.LEFT);
        double[] channel = sim.lte() ? RadioState.lteBand(sim.earfcn) : null;
        int band = channel == null ? sim.band : (int) channel[0];
        String tech = nr ? (sim.band != RadioState.NONE ? "5G n" + sim.band : "5G NR") : g3 ? (sim.umts != null && sim.umts.mode != null ? sim.umts.mode : "3G")
            : lte ? (band != RadioState.NONE ? "LTE B" + band : "LTE") : "2G";
        float x=x1-84*d;
        if(!empty) chip(tech,x,base,nr ? CYAN : g3 ? YELLOW : lte ? GREEN : ORANGE,0xff0e1116);
        fit(sim.plmn,x0+54*d,x-4*d,base,16*d,TEXT);
        y=base+22*d;
        if (bare && empty) return;
        if (!bare || sim.rrc != null) fit("RRC · "+value(sim.rrc),x0,x0+(x1-x0)*0.63f,y,12*d,DIM);
        String badge = (sim.icon == null ? "" : sim.icon+" · ")+(sim.data ? "данные · " : "")+(sim.android?"Android":"модем");
        float badgeW=p.measure(badge,11*d,false);
        p.text(badge,x1,y,badgeW > (x1-x0)*0.44f ? 9*d : 11*d,false,DIM,GraphPainter.RIGHT);
        // Cell line.
        StringBuilder c = new StringBuilder();
        c.append(nr ? "NR-ARFCN " : g3 ? "UARFCN " : lte ? "EARFCN " : "ARFCN ").append(value(sim.earfcn));
        c.append(g3 ? " · PSC " : lte ? " · PCI " : " · BSIC ").append(value(sim.pci));
        OverviewHistory.Reading widthReading = old("Ширина");
        if (!bare || sim.bwMHz > 0) c.append(" · ").append(sim.bwMHz > 0 ? num(sim.bwMHz) : widthReading == null ? "—"
                : num((Double)widthReading.value)+age(widthReading.at)).append(" МГц");
        double f = RadioState.dlMHz(sim.tech, sim.earfcn);
        if (!sim.lte() && !Double.isNaN(f)) c.append(" · ").append(String.format(Locale.ROOT, "%.1f", f)).append(" МГц↓");
        y += 16*d;
        fit(c.toString(),x0,x1,y,13*d,DIM);
        if (sim.lte()) {
            String freq = RadioState.frequencies(sim.earfcn, !sim.android && sim.freshUl(frameMs));
            if (freq == null) freq = "DL — · UL —";
            y += 16 * d;
            p.text(freq, x0, y, 12 * d, false, TEXT, GraphPainter.LEFT);
            y += 16 * d;
            p.text((sim.android ? "MCC MNC" : "MCC MNC соты") + " · " + (sim.networkCode == null ? "нет данных" : sim.networkCode), x0, y, 13 * d, false, TEXT, GraphPainter.LEFT);
            // The second line would repeat the first: without the modem both come from Android.
            if (!bare) {
            y += 16*d;
            String reg = sim.android ? (sim.networkCode == null ? "нет данных" : sim.networkCode + " (Android)")
                    : sim.registration != null && frameMs <= sim.registrationUntil ? sim.registration + " (MIPC)"
                    : meta != null ? meta.networkCode + " (Android)" : "нет данных";
            p.text("Регистрация · " + reg, x0, y, 13 * d, false, TEXT, GraphPainter.LEFT);
            }
            boolean historical = !sim.android && meta == null && sim.lastIdentityAt > 0 && frameMs >= sim.lastIdentityAt
                    && sim.pcellMs > 0 && frameMs >= sim.pcellMs
                    && frameMs - sim.pcellMs <= RadioState.STREAM_TIMEOUT;
            int eci = sim.eci > 0 ? sim.eci : meta != null ? meta.eci : historical ? sim.lastEci : RadioState.NONE;
            int tac = sim.tac > 0 ? sim.tac : meta != null ? meta.tac : historical ? sim.lastTac : RadioState.NONE;
            String source = meta != null ? " (Android)" : "";
            if (!bare || eci > 0 || tac > 0) {
            y += 16 * d;
            p.text("ECI " + (eci > 0 ? eci : "—") + (eci > 0 && eci != sim.eci ? source : "")
                + " · TAC " + (tac > 0 ? tac : "—") + (tac > 0 && tac != sim.tac ? source : ""),
                x0, y, 12 * d, false, DIM, GraphPainter.LEFT);
            y += 16 * d;
            p.text("eNB " + (eci > 0 ? (eci >> 8) + "-" + (eci & 255) : "—")
                    + (eci > 0 && eci != sim.eci ? source : ""), x0, y, 13 * d, false, DIM, GraphPainter.LEFT);
            }
            if (!bare) y += 16*d;
            if (historical && (eci > 0 || tac > 0))
                p.text("Последние ECI/TAC · модем" + age(sim.lastIdentityAt), x0, y, 12 * d, false, DIM, GraphPainter.LEFT);
        }
        if (sim.lte() && bare) {
            boolean kept=sim.ta==null;
            long at=kept?sim.lastTaAt:sim.taAt;
            row("Timing Advance",kept?sim.lastTa:sim.ta,at>0 && (kept || frameMs-at>3000),at,"",x0,x1);
        } else if (sim.lte()) {
            String modemTa=sim.android ? null : sim.ta!=null ? sim.ta : sim.lastTa;
            row("Timing Advance · модем",modemTa,sim.ta==null,sim.lastTaAt,"",x0,x1);
            row("TA · ответ RAR",sim.android?null:sim.accessTa,sim.accessTaAt>0 && frameMs-sim.accessTaAt>3000,sim.accessTaAt,"",x0,x1);
            y+=16*d;
            boolean validEm = sourceModem && !sim.android && validEmTa(sim.emMacTa,sim.emMacTaAt);
            if (!sim.android && modemTa==null && sim.accessTa==null && !validEm)
                fit(sim.taDiagnostic,x0,x1,y,12*d,DIM);
            row("TA · модем (EM MAC)",validEm?String.valueOf(sim.emMacTa):null,
                    validEm && frameMs-sim.emMacTaAt>3000,sim.emMacTaAt,"",x0,x1);
            EmLteScan.Sample unassigned=unassignedEmTa;
            boolean unbound=unassigned!=null && validEmTa(unassigned.ta,unassigned.at);
            row("EM MAC · SIM не определена",unbound?String.valueOf(unassigned.ta):null,
                    unbound && frameMs-unassigned.at>3000,unbound?unassigned.at:0,"",x0,x1);
            y+=16*d;
            p.text("Сота EM MAC · EARFCN / PCI "+(unbound?unassigned.earfcn+" / "+unassigned.pci:"— / —"),
                    x0,y,12*d,false,DIM,GraphPainter.LEFT);
            RadioState.Sim a=reference!=null?reference:sim.android&&!empty?sim:null;
            if (a != null && !a.lte()) a = null;
            String androidTa=a==null?null:a.ta!=null?a.ta:a.lastTa;
            long androidAt=a==null?0:a.ta!=null?a.taAt:a.lastTaAt;
            row("Timing Advance · Android",androidTa,androidAt>0 && (a.ta==null || frameMs-androidAt>3000),
                    androidAt,"",x0,x1);
            y+=16*d;
            p.text("Сота Android · EARFCN / PCI "+(a==null?"— / —":value(a.earfcn)+" / "+value(a.pci)),
                    x0,y,12*d,false,DIM,GraphPainter.LEFT);
        } else row("Timing Advance (TA)",sim.ta,false,0,"",x0,x1);
        y += 10 * d;
        // Level scales.
        if (g3) {
            gauge("RSCP", sim.rsrp, "дБм", -120, -25, new int[]{-105, -95, -85, -75}, false, x0, x1);
            gauge("Ec/No", sim.rsrq, "дБ", -24, 0, new int[]{-18, -14, -10, -6}, false, x0, x1);
        } else if (nr) {
            gauge("SS-RSRP", sim.rsrp, "дБм", -140, -44, new int[]{-110, -100, -90, -80}, false, x0, x1);
            gauge("SS-RSRQ", sim.rsrq, "дБ", -20, -3, new int[]{-18, -15, -12, -10}, false, x0, x1);
            gauge("SS-SINR", sim.sinr, "дБ", -10, 30, new int[]{0, 5, 13, 20}, false, x0, x1);
        } else if (lte) {
            history=sim.primaryCard; start=0;
            gauge("RSRP", sim.rsrp, "дБм", -140, -44, new int[]{-110, -100, -90, -80}, false, x0, x1);
            gauge("RSRQ", sim.rsrq, "дБ", -20, -3, new int[]{-18, -15, -12, -10}, false, x0, x1);
            gauge("SINR", sim.sinr, "дБ", -10, 30, new int[]{0, 5, 13, 20}, false, x0, x1);
            history=null;
        } else {
            gauge("RxLev", sim.rxlev, "дБм", -110, -48, new int[]{-100, -90, -80, -70}, false, x0, x1);
            gauge("RxQual", sim.rxqual, "", 0, 7, new int[]{6, 5, 4, 2}, true, x0, x1);
            gauge("C/I", sim.ci, "дБ", 0, 25, new int[]{6, 9, 12, 15}, false, x0, x1);
        }
        // Small values.
        java.util.List<String> chips = new java.util.ArrayList<>();
        if (sim.lte()) {
            history=sim.primaryCard; start=2;
            metricRow(true,new String[]{"RSSI, дБм","CQI","RI"},sim.rssi,sim.cqi,sim.ri);
            history=null;
            metricRow(true,new String[]{"BLER DL, %","BLER UL, %"},sim.blerDl,sim.blerUl);
            if (!bare) {
            boolean mcs = !sim.android && !sim.mcsMissing && sim.mcsDl != RadioState.NONE && frameMs <= sim.mcsUntil;
            y += 18*d;
            p.text("MCS DL · максимум в отчёте",x0,y,13*d,false,TEXT,GraphPainter.LEFT);
            boolean past=!mcs && !sim.android && sim.mcsDl!=RadioState.NONE;
            String mcsShown=mcs ? String.valueOf(sim.mcsDl) : past ? sim.mcsDl+age(sim.mcsUntil-5000) : "—";
            p.text(mcsShown,x1,y,(past?11:14)*d,true,mcs?TEXT:DIM,GraphPainter.RIGHT);
            observed("mcs_dl",mcsShown,y);
            y += 18*d;
            String modShown=sim.modDl==null || !mcs && !past?"—":sim.modDl+(past?age(sim.mcsUntil-5000):"");
            p.text("Модуляция DL · оценка "+modShown,x0,y,13*d,false,TEXT,GraphPainter.LEFT);
            observed("mod_dl",modShown,y);
            y += 18*d;
            {
                p.text("Передача UL · SIM "+(sim.slot+1)+"    ↺ последнее",x0,y,12*d,true,BLUE,GraphPainter.LEFT);
                LteL1Stream.Tx tx = sim.android ? null : sim.tx;
                for(int j=0;j<2;j++){
                    x=x0+j*(x1-x0)/2;
                    long at=tx==null?0:j==0?tx.puschAt:tx.pucchAt;
                    int v=tx==null?RadioState.NONE:j==0?tx.pusch:tx.pucch;
                    boolean ok=v!=RadioState.NONE && at>=sim.displaySince && frameMs>=at;
                    boolean old=ok && (frameMs-at>3000 || at<tx.at);
                    p.text(j==0?"PUSCH, дБм":"PUCCH, дБм",x,y+21*d,12*d,false,DIM,GraphPainter.LEFT);
                    String power=ok?v+(old?age(at):""):"—";
                    p.text(power,x,y+43*d,(old?13:18)*d,true,ok&&!old?TEXT:DIM,GraphPainter.LEFT);
                    observed(j==0?"pusch":"pucch",power,y+43*d);
                }
                y += 62*d;
                IcdScan.Bsr bsr = sim.android ? null : sim.bsr;
                boolean validBsr = bsr != null && frameMs >= bsr.at;
                boolean oldBsr = validBsr && frameMs - bsr.at > 3000;
                p.text("Очередь UL (BSR)",x0,y,12*d,true,BLUE,GraphPainter.LEFT);
                p.text(validBsr ? bsr.label() + (bsr.extended ? " · расш." : "") + (oldBsr ? age(bsr.at) : "") : "нет данных",
                       x1,y,12*d,false,DIM,GraphPainter.RIGHT);
                y += 18*d;
                if (validBsr) {
                    StringBuilder indices = new StringBuilder("Индекс LCG  ");
                    for (int g=0;g<4;g++) if (bsr.type == 0 || bsr.lcg == g) {
                        if (g > 0 && bsr.type == 0) indices.append("   ");
                        indices.append(g).append(": ").append(bsr.index(g));
                    }
                    p.text(indices.toString(),x0,y,12*d,true,oldBsr ? DIM : TEXT,GraphPainter.LEFT);
                    observed("bsr_lcg",indices.substring("Индекс LCG  ".length())+(oldBsr?age(bsr.at):""),y);
                } else {
                    p.text("Индекс LCG  —",x0,y,12*d,false,DIM,GraphPainter.LEFT);
                    observed("bsr_lcg","—",y);
                }
                y += 18*d;
            }
            p.text(sim.android ? "HO — · освобождений —" : "HO "+sim.handovers+" · освобождений "+sim.releases,x0,y,12*d,false,DIM,GraphPainter.LEFT);
            }
        }
        if (!sim.lte()) {
            if (sim.rssi != RadioState.NONE) chips.add("RSSI " + sim.rssi);
            if (sim.cqi != RadioState.NONE) chips.add("CQI " + sim.cqi);
            if (sim.ri != RadioState.NONE) chips.add("RI " + sim.ri);
            if (sim.blerDl != RadioState.NONE) chips.add("BLER↓ " + sim.blerDl + "%");
            if (sim.blerUl != RadioState.NONE) chips.add("BLER↑ " + sim.blerUl + "%");
        }
        if (sim.service != null) chips.add(sim.service);
        if (sim.roam != null) chips.add(sim.roam);
        if (sim.homeNetwork != null) chips.add(sim.homeNetwork);
        if (!sim.lte() && sim.txDbm != RadioState.NONE) chips.add("Tx по PHR ≈" + sim.txDbm + " дБм");
        if (!sim.lte() && sim.pathLoss != RadioState.NONE) chips.add("PL " + sim.pathLoss + " дБ");
        if (sim.c1 != RadioState.NONE) chips.add("C1 " + sim.c1);
        if (sim.extra != null) chips.add(sim.extra);
        if (sim.codec != null) chips.add("кодек " + sim.codec);
        if (!sim.lte() && sim.handovers>0) chips.add("HO "+sim.handovers);

        // Throughput.
        boolean rates=sim.dlMbps>=0||sim.ulMbps>=0;
        for(RadioState.Point q:hist)rates|=q.dl>=0||q.ul>=0;
        if (!bare || rates) throughput(sim, hist, x0, x1);
        // Signal chart.
        signalChart(hist, lte && !g3, x0, x1, g3);
        // Fixed detail rows, then variable lists. The charts never move when a list changes.
        if (sim.lte() && bare) {
            String carriers=androidCarriers(sim);
            if (sim.service!=null || sim.roam!=null || sim.homeNetwork!=null || carriers!=null || sim.extra!=null) {
                section("Сведения о соте",x0);
                row("Статус сети",sim.service,false,0,"",x0,x1);
                row("Роуминг",sim.roam,false,0,"",x0,x1);
                row("Домашняя сеть",sim.homeNetwork,false,0,"",x0,x1);
                row("Несущие",carriers,false,0,"",x0,x1);
                if (sim.carriers.size()>1) for (RadioState.Carrier k:sim.carriers) {
                    int dot=k.label.indexOf(" · ");
                    row(dot<0?k.label:k.label.substring(0,dot),dot<0?null:k.label.substring(dot+3),false,0,"",x0,x1);
                }
                if (sim.extra!=null) { y+=16*d; fit(sim.extra,x0,x1,y,12*d,DIM); }
            }
        } else if (sim.lte()) {
            section("Сведения о соте",x0);
            cachedRow("Tx по PHR",sim.txDbm," дБм",true,x0,x1);
            cachedRow("Path Loss",sim.pathLoss," дБ",false,x0,x1);
            row("Сота",sim.cell,false,0,"",x0,x1);
            row("Статус сети",sim.service,false,0,"",x0,x1);
            row("Роуминг",sim.roam,false,0,"",x0,x1);
            row("Домашняя сеть",sim.homeNetwork,false,0,"",x0,x1);
            row("Кодек",sim.codec,false,0,"",x0,x1);
            row("Несущие · Android",androidCarriers(reference!=null ? reference : sim.android ? sim : null),
                    false,0,"",x0,x1);
            y += 16*d;
            fit(sim.extra,x0,x1,y,12*d,DIM);
            boolean broadcast = sim.broadcast != null && !sim.android && frameMs <= sim.broadcastUntil;
            OverviewHistory.Reading sib=old("SIB1");
            section("PLMN, которые вещает сота · SIB1",x0);
            List<?> codes = broadcast ? sim.broadcast : sib == null ? java.util.Collections.emptyList() : (List<?>)sib.value;
            for (int i=0;i<Math.max(6,codes.size());i++) {
                y += 16*d;
                String code=i<codes.size()?codes.get(i).toString().replace('-',' '):i==0?"—":"";
                fit(code+(!broadcast && sib!=null && i<codes.size()?age(sib.at):""),x0,x1,y,12*d,DIM);
            }
            section("RLC UL · SIM " + (sim.slot + 1),x0);
            OverviewHistory.Reading previousRlc=old("RLC UL");
            String[] lines=(sim.rlcUl!=null?sim.rlcUl:previousRlc==null?"—":previousRlc.value.toString()).split("\n");
            for(int i=0;i<Math.max(2,lines.length);i++){
                y +=17*d;
                if(i<lines.length) fit(lines[i]+(sim.rlcUl==null && previousRlc!=null?age(previousRlc.at):""),x0,x1,y,13*d,TEXT);
            }
            section("MAC UL · последнее окно 100 мс",x0);
            IcdScan.UlGrant grant=sim.android ? null : sim.ulGrant;
            if (grant!=null && frameMs<grant.at) grant=null;
            boolean aged=grant!=null && frameMs-grant.at>3000;
            long at=grant==null?0:grant.at;
            row("Грантов UL",grant==null?null:Long.toString(grant.grants),aged,at,"",x0,x1);
            row("Выдано / использовано",grant==null?null:grant.granted+" / "+grant.used,aged,at," Б",x0,x1);
            row("Ожидает передачи UL",grant==null||grant.pending<0?null:Long.toString(grant.pending),aged,at," Б",x0,x1);
            row("BSR доп. / об. / пер. / отм.",grant==null?null:grant.paddingBsr+" / "+grant.normalBsr
                +" / "+grant.periodicBsr+" / "+grant.cancelledBsr,aged,at,"",x0,x1);
            RadioState.Carrier primary=sim.primaryCard;
            if(primary==null) for(RadioState.Carrier k:sim.carriers) if(k.primary || k.label.startsWith("PCell")) { primary=k; break; }
            section(primary!=null ? primary.label : "Ветви приёма PCell",x0);
            float rxTop=y;
            if(primary!=null && primary.rxPower!=null) rxRows(primary,x0);
            y=rxTop+36*d;
        } else {
            if (sim.cell != null) { y += 16*d; fit(sim.cell,x0,x1,y,13*d,DIM); }
            if (!chips.isEmpty()) chipRows(chips,x0,x1);
        }
        if(events!=null && bare) { if(!events.isEmpty())events(events,x0,x1); }
        else if(events!=null) {
            float eventTop=y;
            events(events,x0,x1);
            y=eventTop+16*d+20*d*Math.max(8,events.size());
        }
        if (sim.lte() && !bare || !sim.neighbours.isEmpty()) neighbours(sim,x0,x1,lte);
        if (sim.lte() && !bare) caOverview(sim,x0,x1);
    }

    private void caOverview(RadioState.Sim sim, float x0, float x1) {
        double total=0; boolean all=!sim.carriers.isEmpty();
        RadioState.Carrier[] grid=new RadioState.Carrier[8];
        for(int i=0;i<sim.carriers.size();i++) {
            RadioState.Carrier k=sim.carriers.get(i);
            total+=k.bwMHz; all &= k.bwMHz>0;
            int index=sim.android ? i : k.index;
            if(index>=0 && index<grid.length && grid[index]==null) grid[index]=k;
        }
        section("Агрегация несущих (CA) · "+(sim.carriers.isEmpty() ? "—" : sim.carriers.size())
                +(all ? " · всего "+RadioState.mhz(total)+" МГц" : ""),x0);
        y+=17*d;
        if (sim.android && sim.carriers.size()<=1 && sim.icon!=null && sim.icon.startsWith("4G+"))
            fit("Android: 4G+ · состав CA не подтверждён",x0,x1,y,12*d,DIM);
        for(int i=0;i<grid.length;i++) {
            float top=y;
            RadioState.Carrier k=grid[i];
            if (k==null || i==0 && sim.carriers.size()<=1) {
                bar(i==0 ? "PCell" : "SCell"+i,RadioState.NONE,"—",-140,-44,new int[]{-110,-100,-90,-80},x0,x1);
            } else if (k.androidOnly) {
                bar(k.label,RadioState.NONE,"уровень — только с root",-140,-44,new int[]{-110,-100,-90,-80},x0,x1);
            } else {
                int level=k.active?k.rsrp:RadioState.NONE;
                String strength=level!=RadioState.NONE ? "RSRP "+level+" дБм"
                    : k.time[0]>0 ? k.shown[0]+" дБм"+age(k.time[0]) : "нет замера";
                bar(k.label+(k.bwMHz>0 ? " · "+RadioState.mhz(k.bwMHz)+" МГц" : ""),
                    level,strength,-140,-44,new int[]{-110,-100,-90,-80},x0,x1);
                boolean rx=k.rxUntil>0 && frameMs<=k.rxUntil;
                String status=k.active ? "Сигнал виден" : k.configUntil>0 && frameMs<=k.configUntil ? "Настроена" : "Статус не уточнён";
                y+=15*d;
                fit(status+(rx?" · Приём по PDSCH":" · Приём не подтверждён"),x0,x1,y,12*d,rx?TEXT:DIM);
                y+=16*d;
                fit("RSRQ "+caQuality(k,1,k.rsrq)+" · SINR "+caQuality(k,2,k.sinr),x0,x1,y,12*d,DIM);
                rxRows(k,x0);
            }
            y=top+102*d;
        }
    }

    private String caQuality(RadioState.Carrier k,int field,int value) {
        if (k.active && !quality(value).equals("—")) return quality(value);
        return k.time[field]>0 ? quality(k.shown[field])+age(k.time[field]) : "—";
    }

    private void neighbours(RadioState.Sim sim, float x0, float x1, boolean lte) {
        OverviewHistory.Reading cached=old("Соседи");
        List<?> list = !sim.neighbours.isEmpty() ? sim.neighbours : cached==null ? java.util.Collections.emptyList() : (List<?>)cached.value;
        boolean oldList=sim.neighbours.isEmpty() && cached!=null;
        section("Соседи (" + list.size() + ")" + (oldList ? age(cached.at) : ""),x0);
        float top=y;
        for (int i=0;i<list.size();i++) {
            RadioState.Neighbour n=(RadioState.Neighbour)list.get(i);
            String stats=lte ? value(n.level)+" / "+value(n.quality)+" дБ" : value(n.level)+" дБм";
            bar(n.label,oldList?RadioState.NONE:n.level,stats,lte?-140:-110,lte?-44:-48,
                    lte?new int[]{-110,-100,-90,-80}:new int[]{-100,-90,-80,-70},x0,x1);
        }
        if(list.isEmpty()) { y+=16*d; p.text("—",x0,y,12*d,false,DIM,GraphPainter.LEFT); }
        if(lte && !bare) y=Math.max(y,top+10*30*d); // Android can report ten neighbours; LTE modem up to eight.
    }

    private static String androidCarriers(RadioState.Sim sim) {
        if(sim==null || !sim.lte()) return null;
        if(sim.carriers.isEmpty()) return sim.icon!=null && sim.icon.startsWith("4G+") ? "4G+ · состав неизвестен" : null;
        double sum=0;
        for(RadioState.Carrier k:sim.carriers) { if(k.bwMHz<=0) return sim.carriers.size()+" · полоса неизвестна"; sum+=k.bwMHz; }
        return sim.carriers.size()+" · "+RadioState.mhz(sum)+" МГц";
    }

    private OverviewHistory.Reading old(String key) { return previous == null ? null : previous.get(key); }
    private static String value(int v) { return v == RadioState.NONE ? "—" : String.valueOf(v); }
    private static String value(String v) { return v == null ? "—" : v; }
    private void fit(String text, float x0, float x1, float base, float size, int color) {
        if(text==null) return;
        float allowed=x1-x0;
        if(p.measure(text,size,false)>allowed) {
            String trimmed=text;
            while(!trimmed.isEmpty() && p.measure(trimmed+"…",size,false)>allowed) trimmed=trimmed.substring(0,trimmed.length()-1);
            text=trimmed+"…";
        }
        p.text(text,x0,base,size,false,color,GraphPainter.LEFT);
    }
    private void row(String label, String raw, boolean historical, long from, String suffix, float x0, float x1) {
        if(bare && raw==null)return;
        y+=18*d;
        p.text(label,x0,y,12*d,false,DIM,GraphPainter.LEFT);
        String shown=raw==null?"—":raw+suffix+(historical?age(from):"");
        float free=x1-x0-p.measure(label,12*d,false)-8*d;
        float size=12*d;
        while(size>9*d && p.measure(shown,size,false)>free) size-=d;
        p.text(shown,x1,y,size,false,raw==null||historical?DIM:TEXT,GraphPainter.RIGHT);
        observed(metricKey(label),shown,y);
    }
    private void observed(String key,String shown,float y) {
        if(key!=null) p.observation(carrierPrefix+key,shown,y);
    }

    private static String metricKey(String label) {
        switch(label) {
            case "Timing Advance · модем": return "ta_icd";
            case "TA · ответ RAR": return "ta_rar";
            case "TA · модем (EM MAC)": return "ta_em";
            case "EM MAC · SIM не определена": return "ta_unassigned";
            case "Timing Advance · Android": return "ta_android";
            case "Timing Advance (TA)": return "ta_gsm";
            case "RSRP": case "RSRP, дБм": return "rsrp";
            case "RSRQ": case "RSRQ, дБ": return "rsrq";
            case "SINR": case "SINR, дБ": return "sinr";
            case "RSSI, дБм": return "rssi";
            case "CQI": return "cqi";
            case "CQI CW0": return "cqi0";
            case "CQI CW1": return "cqi1";
            case "RI": return "ri";
            case "TM": return "tm";
            case "BLER DL, %": return "bler_dl";
            case "BLER UL, %": return "bler_ul";
            case "Tx по PHR": return "tx_phr";
            case "Path Loss": return "path_loss";
            case "Грантов UL": return "ul_grants";
            case "Выдано / использовано": return "ul_bytes";
            case "Ожидает передачи UL": return "ul_pending";
            case "BSR доп. / об. / пер. / отм.": return "bsr_counts";
            case "RSCP": return "rscp";
            case "Ec/No": return "ecno";
            case "SS-RSRP": return "ss_rsrp";
            case "SS-RSRQ": return "ss_rsrq";
            case "SS-SINR": return "ss_sinr";
            case "RxLev": return "rxlev";
            case "RxQual": return "rxqual";
            case "C/I": return "ci";
            default: return null;
        }
    }

    private boolean validEmTa(int ta, long at) {
        return ta >= 0 && ta != RadioState.NONE && at > 0 && at <= frameMs;
    }
    private void cachedRow(String name,int raw,String unit,boolean estimate,float x0,float x1){
        OverviewHistory.Reading last=old(name);
        boolean historical=raw==RadioState.NONE && last!=null;
        String t=raw!=RadioState.NONE?String.valueOf(raw):historical?last.value.toString():null;
        row(name,t==null?null:(estimate?"≈ ":"")+t,historical,historical?last.at:0,unit,x0,x1);
    }

    // ---------- pieces ----------

    /** Label, big value and a five-zone scale with the value filled in its zone colour. */
    private void gauge(String name, int v, String unit, int lo, int hi, int[] th, boolean inverted, float x0, float x1) {
        if (bare && v == RadioState.NONE && old(name) == null) return;
        float base = y + 20 * d;
        p.text(name, x0, base, 14 * d, false, DIM, GraphPainter.LEFT);
        int col = v == RadioState.NONE ? GRAY : zoneColor(v, th, inverted);
        String val = v == RadioState.NONE ? "—" : String.valueOf(v);
        if(history!=null && start<3){
            if(v==RadioState.NONE && history.time[start]>0)val=history.shown[start]+age(history.time[start]);
            start++;
        }
        OverviewHistory.Reading older = v==RadioState.NONE && val.equals("—") ? old(name) : null;
        if(older!=null) val=older.value+age(older.at);
        float uw = unit.isEmpty() ? 0 : p.measure(" " + unit, 13 * d, false);
        if (uw > 0) p.text(" " + unit, x1, base, 13 * d, false, DIM, GraphPainter.RIGHT);
        p.text(val, x1 - uw, base, (v==RadioState.NONE && !val.equals("—") ? 16 : 22)*d, true, col, GraphPainter.RIGHT);
        observed(metricKey(name),val,base);
        float bt = base + 7 * d, bb = bt + 10 * d;
        float w = x1 - x0;
        // Zones (dim), from the bad end on the left.
        float prev = x0;
        for (int i = 0; i < 5; i++) {
            float edge = i < 4 ? x0 + w * frac(th[i], lo, hi, inverted) : x1;
            p.rect(prev, bt, Math.max(prev, edge), bb, 0, (ZONES[i] & 0x00ffffff) | 0x40000000);
            prev = edge;
        }
        if (v != RadioState.NONE) {
            float fx = x0 + w * frac(v, lo, hi, inverted);
            p.rect(x0, bt, Math.max(x0 + 3 * d, fx), bb, 5 * d, col);
            p.rect(fx - 1.5f * d, bt - 3 * d, fx + 1.5f * d, bb + 3 * d, 1.5f * d, TEXT);
        }
        p.text(inverted ? String.valueOf(hi) : String.valueOf(lo), x0, bb + 12 * d, 10 * d, false, DIM, GraphPainter.LEFT);
        p.text(inverted ? String.valueOf(lo) : String.valueOf(hi), x1, bb + 12 * d, 10 * d, false, DIM, GraphPainter.RIGHT);
        y = bb + 14 * d;
    }

    /** A thin labelled bar for a carrier or neighbour. */
    private void rxRows(RadioState.Carrier k, float x0) {
        if (k.rxPower == null) return;
        y += 16 * d;
        p.text("Rx0–3 · RSRP, дБм   " + k.rxPower, x0, y, 12 * d, false, TEXT, GraphPainter.LEFT);
        if (k.rxSinr != null) {
            y += 16 * d;
            p.text("Rx0–3 · SINR, дБ   " + k.rxSinr, x0, y, 12 * d, false, TEXT, GraphPainter.LEFT);
        }
        y += 4 * d;
    }

    private static String quality(int value) {
        return value == RadioState.NONE || value == -255 || value == 255 ? "—" : value + " дБ";
    }

    private void bar(String label, int v, String value, int lo, int hi, int[] th, float x0, float x1) {
        float base = y + 16 * d;
        p.text(label, x0, base, 13 * d, false, TEXT, GraphPainter.LEFT);
        p.text(value, x1, base, 13 * d, false, v == RadioState.NONE ? DIM : zoneColor(v, th, false), GraphPainter.RIGHT);
        float bt = base + 5 * d, bb = bt + 5 * d;
        p.rect(x0, bt, x1, bb, 2.5f * d, LINE);
        if (v != RadioState.NONE) p.rect(x0, bt, Math.max(x0 + 3 * d, x0 + (x1 - x0) * frac(v, lo, hi, false)), bb, 2.5f * d, zoneColor(v, th, false));
        y = bb + 4 * d;
    }

    private void section(String title, float x0) {
        y += 22 * d;
        p.text(title, x0, y, 14 * d, true, TEXT, GraphPainter.LEFT);
        y += 2 * d;
    }

    private void chipRows(List<String> chips, float x0, float x1) {
        float size = 12 * d, h = 22 * d, gap = 6 * d;
        float x = x0;
        y += 6 * d;
        for (String c : chips) {
            float w = p.measure(c, size, false) + 16 * d;
            if (x + w > x1 && x > x0) { x = x0; y += h + gap; }
            p.rect(x, y, x + w, y + h, h / 2, LINE);
            p.text(c, x + 8 * d, y + h / 2 + size * 0.36f, size, false, TEXT, GraphPainter.LEFT);
            x += w + gap;
        }
        y += h;
    }

    private float chip(String s, float x, float base, int bg, int fg) {
        float size = 12 * d, w = p.measure(s, size, true) + 14 * d, h = 20 * d;
        float t = base - h + 4 * d;
        p.rect(x, t, x + w, t + h, h / 2, bg);
        p.text(s, x + 7 * d, t + h / 2 + size * 0.36f, size, true, fg, GraphPainter.LEFT);
        return w;
    }

    private void throughput(RadioState.Sim sim, List<RadioState.Point> hist, float x0, float x1) {
        section("Скорость", x0);
        float base = y + 26 * d;
        float mid = (x0 + x1) / 2;
        p.text("↓", x0, base, 18 * d, true, BLUE, GraphPainter.LEFT);
        rateValue("DL",sim.dlMbps,x0,mid,base);
        p.text("↑", mid, base, 18 * d, true, PINK, GraphPainter.LEFT);
        rateValue("UL",sim.ulMbps,mid,x1,base);
        y = base + 16 * d;
        double max = 1;
        for (RadioState.Point q : hist) max = Math.max(max, Math.max(q.dl, q.ul));
        max = nice(max);
        float ct = y + 4 * d, cb = ct + 90 * d;
        axes(x0, x1, ct, cb, 0, max, "", hist);
        series(hist, x0, x1, ct, cb, 0, max, 0, BLUE, true);
        series(hist, x0, x1, ct, cb, 0, max, 1, PINK, false);
        y = cb + 16 * d;
    }

    private void rateValue(String key,double rate,float left,float right,float base){
        OverviewHistory.Reading last=rate<0?old(key):null;
        String val=rate(last==null?rate:(Double)last.value);
        p.text(val,left+16*d,base,24*d,true,last==null&&rate>=0?TEXT:DIM,GraphPainter.LEFT);
        p.text(last==null?"Мбит/с":"Мбит/с"+age(last.at),right-4*d,base+12*d,10*d,false,DIM,GraphPainter.RIGHT);
        observed("DL".equals(key)?"dl":"ul",val+(last==null?"":age(last.at)),base);
    }

    private void signalChart(List<RadioState.Point> hist, boolean lte, float x0, float x1, boolean g3) {
        section(lte ? "Сигнал: RSRP и SINR" : g3 ? "Сигнал: RSCP" : "Сигнал: RxLev", x0);
        y += 4 * d;
        float ct = y + 4 * d, cb = ct + 100 * d;
        int lo = lte ? -140 : -120, hi = lte ? -60 : -40;
        axes(x0, x1, ct, cb, lo, hi, "", hist);
        if (lte) {
            // SINR on its own scale (-10..30) drawn in cyan behind RSRP.
            series(hist, x0, x1, ct, cb, -10, 30, 3, CYAN, false);
            series(hist, x0, x1, ct, cb, lo, hi, 2, GREEN, false);
        } else series(hist, x0, x1, ct, cb, lo, hi, g3 ? 2 : 4, GREEN, false);
        float ly = cb + 26 * d;
        float x = x0;
        p.rect(x, ly - 8 * d, x + 14 * d, ly - 5 * d, 1.5f * d, GREEN);
        x += 18 * d + p.text(lte ? "RSRP, дБм (шкала слева)" : g3 ? "RSCP, дБм" : "RxLev, дБм", x + 18 * d, ly, 11 * d, false, DIM, GraphPainter.LEFT) + 12 * d;
        if (lte) {
            p.rect(x, ly - 8 * d, x + 14 * d, ly - 5 * d, 1.5f * d, CYAN);
            p.text("SINR −10…30 дБ", x + 18 * d, ly, 11 * d, false, DIM, GraphPainter.LEFT);
        }
        y = ly + 2 * d;
    }

    /** Grid with four value lines and the time span along the bottom. */
    private void axes(float x0, float x1, float t, float b, double lo, double hi, String unit, List<RadioState.Point> hist) {
        float lw = 30 * d;
        for (int i = 0; i <= 4; i++) {
            float gy = b - (b - t) * i / 4f;
            p.line(x0 + lw, gy, x1, gy, 1 * d, LINE);
            double v = lo + (hi - lo) * i / 4.0;
            p.text(num(v), x0 + lw - 4 * d, gy + 4 * d, 10 * d, false, DIM, GraphPainter.RIGHT);
        }
        long span = hist.size() >= 2 ? (hist.get(hist.size() - 1).ms - hist.get(0).ms) / 1000 : 0;
        p.text(span > 0 ? "−" + span + " с" : "", x0 + lw, b + 13 * d, 10 * d, false, DIM, GraphPainter.LEFT);
        p.text("сейчас", x1, b + 13 * d, 10 * d, false, DIM, GraphPainter.RIGHT);
    }

    /** One value series: 0 dl, 1 ul, 2 rsrp, 3 sinr, 4 rxlev; gaps break the line. */
    private void series(List<RadioState.Point> hist, float x0, float x1, float t, float b, double lo, double hi, int which, int col, boolean area) {
        int n = hist.size();
        if (n < 2) return;
        float lw = 30 * d, cx0 = x0 + lw;
        long first = hist.get(0).ms, last = hist.get(n - 1).ms;
        double span = Math.max(1, last - first);
        float[] xy = new float[2 * n + 4];
        int k = 0;
        long lastMs = Long.MIN_VALUE;
        for (int i = 0; i <= n; i++) {
            double v = Double.NaN;
            float px = 0;
            long at = 0;
            if (i < n) {
                RadioState.Point q = hist.get(i);
                v = value(q, which);
                at = q.ms;
                px = (float) (cx0 + (x1 - cx0) * (q.ms - first) / span);
            }
            // Missing samples are skipped; the line breaks only after a gap of more than 5 s (or at the end).
            if (i == n || !Double.isNaN(v) && lastMs != Long.MIN_VALUE && at - lastMs > 5000) {
                if (k >= 2) flush(xy, k, b, col, area);
                k = 0;
                if (i == n) continue;
            }
            if (Double.isNaN(v)) continue;
            lastMs = at;
            double c = Math.max(lo, Math.min(hi, v));
            xy[2 * k] = px;
            xy[2 * k + 1] = (float) (b - (b - t) * (c - lo) / (hi - lo));
            k++;
        }
    }

    private void flush(float[] xy, int k, float b, int col, boolean area) {
        if (area) {
            float[] poly = new float[2 * k + 4];
            System.arraycopy(xy, 0, poly, 0, 2 * k);
            poly[2 * k] = xy[2 * k - 2];
            poly[2 * k + 1] = b;
            poly[2 * k + 2] = xy[0];
            poly[2 * k + 3] = b;
            p.polygon(poly, k + 2, (col & 0x00ffffff) | 0x55000000);
        }
        p.polyline(xy, k, 2 * d, col);
    }

    private static double value(RadioState.Point q, int which) {
        int i;
        switch (which) {
            case 0: return q.dl < 0 ? Double.NaN : q.dl;
            case 1: return q.ul < 0 ? Double.NaN : q.ul;
            case 2: i = q.rsrp; break;
            case 3: i = q.sinr; break;
            default: i = q.rxlev; break;
        }
        return i == RadioState.NONE ? Double.NaN : i;
    }

    private void eventsCard(List<String> events, float m) {
        float top = y, l = m, r = width - m, pad = 12 * d;
        Recorder rec = new Recorder(p);
        RadioGraph inner = new RadioGraph(rec, width, d);
        inner.y = top + pad;
        inner.events(events, l + pad, r - pad);
        float bottom = inner.y + pad;
        p.rect(l, top, r, bottom, 14 * d, CARD);
        rec.replay();
        y = bottom;
    }

    private void events(List<String> events, float x0, float x1) {
        y += 16 * d;
        p.text("События · обе SIM", x0, y, 16 * d, true, TEXT, GraphPainter.LEFT);
        if (events.isEmpty()) {
            y += 20*d;
            p.text("—",x0,y,12*d,false,DIM,GraphPainter.LEFT);
        }
        for (String e : events) {
            y += 20 * d;
            String s = e;
            while (s.length() > 4 && p.measure(s, 12 * d, false) > x1 - x0) s = s.substring(0, s.length() - 2);
            if (s.length() < e.length()) s = s.trim() + "…";
            p.text(s, x0, y, 12 * d, false, DIM, GraphPainter.LEFT);
        }
    }

    // ---------- helpers ----------

    private static int zoneColor(int v, int[] th, boolean inverted) {
        if (inverted) {
            for (int i = 3; i >= 0; i--) if (v <= th[i]) return ZONES[i + 1];
            return ZONES[0];
        }
        for (int i = 3; i >= 0; i--) if (v >= th[i]) return ZONES[i + 1];
        return ZONES[0];
    }

    private static float frac(double v, double lo, double hi, boolean inverted) {
        double f = (v - lo) / (hi - lo);
        if (inverted) f = 1 - f;
        return (float) Math.max(0, Math.min(1, f));
    }

    private static double nice(double v) {
        double[] steps = {1, 2, 4, 8, 20, 40, 80, 100, 200, 400, 800, 1000, 2000};
        for (double s : steps) if (v <= s) return s;
        return Math.ceil(v / 1000) * 1000;
    }

    private static String rate(double v) {
        if (v < 0) return "—";
        return v >= 100 ? String.format(Locale.ROOT, "%.0f", v) : v >= 10 ? String.format(Locale.ROOT, "%.1f", v) : String.format(Locale.ROOT, "%.2f", v);
    }

    private static String num(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        String t = String.format(Locale.ROOT, "%.2f", v);
        return t.endsWith("0") ? t.substring(0, t.length() - 1) : t;
    }

    /** Records the drawing of a card's content so the card background can be painted first. */
    private static final class Recorder implements GraphPainter {
        private final GraphPainter to;
        private final java.util.List<Runnable> ops = new java.util.ArrayList<>();

        Recorder(GraphPainter to) { this.to = to; }

        void replay() { for (Runnable r : ops) r.run(); }

        public void rect(float l, float t, float r, float b, float radius, int argb) { ops.add(() -> to.rect(l, t, r, b, radius, argb)); }
        public void line(float x1, float y1, float x2, float y2, float w, int argb) { ops.add(() -> to.line(x1, y1, x2, y2, w, argb)); }
        public void polyline(float[] xy, int n, float w, int argb) { float[] c = xy.clone(); ops.add(() -> to.polyline(c, n, w, argb)); }
        public void polygon(float[] xy, int n, int argb) { float[] c = xy.clone(); ops.add(() -> to.polygon(c, n, argb)); }
        public float text(String s, float x, float y, float size, boolean bold, int argb, int align) {
            ops.add(() -> to.text(s, x, y, size, bold, argb, align));
            return to.measure(s, size, bold);
        }
        public void observation(String key,String shown,float baseline) {
            ops.add(() -> to.observation(key,shown,baseline));
        }
        public float measure(String s, float size, boolean bold) { return to.measure(s, size, bold); }
    }
}
