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
    private float y;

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
        RadioGraph g = new RadioGraph(p, width, density);
        if (carriers && selected >= 0 && s != null) return g.carrierPage(s, selected);
        return g.all(s, hint, selected);
    }

    private float carrierPage(RadioState.Snap s, int slot) {
        RadioState.Sim sim = s.sims[slot];
        frameMs=s.nowMs;
        float x = 22*d;
        y = 8*d;
        section("SIM " + (slot+1) + " · LTE · " + (s.fromModem ? "модем" : "Android"), x);
        if (!s.fromModem || (!sim.empty() && !sim.lte())) {
            p.text(s.fromModem ? "Нет данных о несущих этой SIM" : "Для детализации нужен поток модема",
                    x, y+28*d, 14*d, false, DIM, GraphPainter.LEFT);
            return y+60*d;
        }
        List<RadioState.Carrier> cards = sim.carriers;
        if(cards.isEmpty() && sim.lastCard!=null) cards=java.util.Collections.singletonList(sim.lastCard);
        if (cards.isEmpty()) {
            RadioState.Carrier blank = new RadioState.Carrier();
            blank.primary = sim.modemUlUntil>0 && sim.earfcn != RadioState.NONE && sim.pci != RadioState.NONE;
            blank.label = blank.primary ? "PCell "+sim.earfcn+"/"+sim.pci : "Нет данных о несущих";
            blank.bwMHz = sim.bwMHz;
            cards = java.util.Collections.singletonList(blank);
        }
        double[] band = RadioState.lteBand(sim.earfcn);
        for (RadioState.Carrier k : cards) {
            boolean fresh = k.measuredUntil > 0 && s.nowMs <= k.measuredUntil;
            boolean rx = k.rxUntil > 0 && s.nowMs <= k.rxUntil;
            float top = y+12*d;
            float bottom = top + 326*d;
            p.rect(10*d,top,width-10*d,bottom,14*d,CARD);
            y = top+23*d;
            p.text(k.label,x,y,14*d,true,TEXT,GraphPainter.LEFT);
            p.text((k.bwMHz>0 ? RadioState.mhz(k.bwMHz) : "—")+" МГц",width-x,y,13*d,false,BLUE,GraphPainter.RIGHT);
            y += 22*d;
            p.text(rx ? "DL · Приём PDSCH" : "DL · Нет свежего подтверждения PDSCH",
                    x,y,12*d,false,rx?GREEN:DIM,GraphPainter.LEFT);
            for (int cw=0; cw<2; cw++) {
                RadioState.DlRow row = k.dl[cw];
                boolean valid = row != null && s.nowMs >= row.at && s.nowMs-row.at <= 3000 && s.nowMs <= k.configUntil;
                y += 18*d;
                RadioState.DlRow err=k.errors[cw];
                boolean current=valid && err==row;
                p.text("CW"+cw+" · "+(row==null?"—":row.bps+" бит/с"+(valid?"":age(row.at))),
                    x,y,11*d,false,valid?TEXT:DIM,GraphPainter.LEFT);
                p.text("BLER "+(err==null?"—":err.bler+" %"+(current?"":age(err.at))),
                    width-x,y,11*d,false,current?TEXT:DIM,GraphPainter.RIGHT);
            }
            y += 18*d;
            p.text(k.primary && (fresh || sim.modemUlUntil>0 && s.nowMs<=sim.modemUlUntil) && band!=null && band[4]>0 ? "UL EARFCN "+(sim.earfcn+18000)+(s.nowMs<=sim.modemUlUntil && sim.modemUlUntil>0
                    ? " · модем" : " · расчёт FDD") : "UL EARFCN —",x,y,12*d,false,BLUE,GraphPainter.LEFT);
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
                String line=current ? rows[n] : k.lastRx[n]!=null ? "↺ "+k.lastRx[n] : "— / — / — / —";
                p.text(line,width-x,y,12*d,false,current?TEXT:DIM,GraphPainter.RIGHT);
            }
            y = bottom;
        }
        boolean heading = false;
        for (int i = 0; i < sim.unassignedDl.length; i++) {
            RadioState.DlRow row = sim.unassignedDl[i];
            if (row == null) continue;
            if (!heading) {
                y += 24*d;
                p.text("PDSCH · Сота не определена", x,y,14*d,true,TEXT,GraphPainter.LEFT);
                heading = true;
            }
            boolean fresh = s.nowMs >= row.at && s.nowMs-row.at <= 3000;
            y += 20*d;
            p.text("SIM "+(slot+1)+" · CC"+(i/2)+" · CW"+(i%2)+(fresh ? "" : age(row.at)),
                    x,y,12*d,false,fresh ? BLUE : DIM,GraphPainter.LEFT);
            y += 17*d;
            p.text(row.bps+" бит/с · BLER "+(row.tb > 0 ? row.bler+" %" : "—"),
                    x,y,12*d,false,fresh ? TEXT : DIM,GraphPainter.LEFT);
        }
        y += 22*d;
        p.text("↺ последнее · * диапазон по EARFCN",x,y,12*d,false,DIM,GraphPainter.LEFT);
        y+=18*d;
        p.text("RI — индикатор ранга из отчёта",x,y,12*d,false,DIM,GraphPainter.LEFT);
        return y+20*d;
    }

    private RadioState.Carrier history;
    private int start;
    private String age(long at) { return " ↺"+Math.max(0,(frameMs-at)/1000)+"с"; }

    private void metricRow(boolean fresh, String[] labels, int... values) {
        for (int j=0;j<labels.length;j++) {
            float x=22*d+j*(width-44*d)/labels.length;
            int v=values[j];
            boolean ok=fresh && v!=RadioState.NONE && v!=-255 && v!=255;
            p.text(labels[j],x,y+21*d,12*d,false,DIM,GraphPainter.LEFT);
            int field=start==2 ? (j==0?-1:j==1?3:5) : start+j;
            boolean old=!ok && history!=null && field>=0 && history.time[field]>0;
            String val=ok?String.valueOf(v):old?history.shown[field]+age(history.time[field]):"—";
            p.text(val,x,y+43*d,(old?11:18)*d,true,ok?TEXT:DIM,GraphPainter.LEFT);
        }
        y += 48*d;
    }

    private long frameMs;
    private float all(RadioState.Snap s, String hint, int selected) {
        frameMs = s == null ? 0 : s.nowMs;
        float m = 10 * d;
        y = m;
        boolean any = false;
        if (selected >= 0) any = s != null && !s.sims[selected].empty();
        else if (s != null) for (RadioState.Sim sim : s.sims) any |= !sim.empty();
        if (!any) {
            float top = y;
            float h = 120 * d;
            p.rect(m, top, width - m, top + h, 14 * d, CARD);
            p.text(selected < 0 ? "Нет данных сети" : "SIM " + (selected + 1) + " · нет данных", width / 2, top + 50 * d, 18 * d, true, TEXT, GraphPainter.CENTER);
            if (selected < 0 || s == null || s.sims[1 - selected].empty()) p.text(hint == null ? "Нажмите «Подключиться к модему», чтобы получать данные модема" : hint, width / 2, top + 80 * d, 13 * d, false, DIM, GraphPainter.CENTER);
            y = top + h + m;
        }
        if (s != null) { y += 12 * d; if (s.gps != null) p.text(s.gps, width - m, y, 12 * d, false, DIM, GraphPainter.RIGHT); y += 6 * d; }
        if (s != null) {
            int[] order = selected >= 0 ? new int[]{selected} : s.dataSlot == 1 ? new int[]{1, 0} : new int[]{0, 1};
            for (int slot : order) {
                RadioState.Sim sim = s.sims[slot];
                if (sim.empty()) continue;
                simCard(sim, s.history[slot], m, s.metadata[slot]);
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

    private void simCard(RadioState.Sim sim, List<RadioState.Point> hist, float m, RadioState.Sim meta) {
        float top = y, l = m, r = width - m, pad = 12 * d;
        float x0 = l + pad, x1 = r - pad;
        // Background is drawn after the height is known: draw content into the painter first would hide it, so
        // measure in a first pass with a recording painter.
        Recorder rec = new Recorder(p);
        RadioGraph inner = new RadioGraph(rec, width, d);
        inner.frameMs = frameMs;
        inner.y = top + pad;
        inner.simContent(sim, hist, x0, x1, meta);
        float bottom = inner.y + pad * 0.5f;
        p.rect(l, top, r, bottom, 14 * d, CARD);
        if (sim.data) p.rect(l, top, l + 4 * d, bottom, 2 * d, BLUE);
        rec.replay();
        y = bottom;
    }

    private void simContent(RadioState.Sim sim, List<RadioState.Point> hist, float x0, float x1, RadioState.Sim meta) {
        boolean lte = sim.rsrpLike();
        boolean nr = "NR".equals(sim.tech), g3 = "3G".equals(sim.tech);
        // Header: SIM, operator, technology chip, data chip, state.
        float base = y + 18 * d;
        float x = x0;
        x += p.text("SIM" + (sim.slot + 1), x, base, 18 * d, true, TEXT, GraphPainter.LEFT) + 8 * d;
        if (sim.plmn != null && x+p.measure(sim.plmn,16*d,false)+96*d<=x1) x += p.text(sim.plmn, x, base, 16 * d, false, TEXT, GraphPainter.LEFT) + 8 * d;
        double[] channel = sim.lte() ? RadioState.lteBand(sim.earfcn) : null;
        int band = channel == null ? sim.band : (int) channel[0];
        String tech = nr ? (sim.band != RadioState.NONE ? "5G n" + sim.band : "5G NR") : g3 ? "3G"
            : lte ? (band != RadioState.NONE ? "LTE B" + band : "LTE") : "2G";
        x += chip(tech, x, base, nr ? CYAN : g3 ? YELLOW : lte ? GREEN : ORANGE, 0xff0e1116) + 6 * d;
        if (sim.icon != null && x+p.measure(sim.icon,12*d,true)+16*d<=x1) x += chip(sim.icon, x, base, LINE, TEXT) + 6 * d;
        if (sim.data && x+70*d<=x1) x += chip("данные", x, base, BLUE, 0xff0e1116) + 6 * d;
        if (sim.android && x+70*d<=x1) x += chip("Android", x, base, LINE, DIM) + 6 * d;
        boolean rrcBelow = false;
        if (sim.lte()) {
            p.text("RRC · "+(sim.rrc==null?"—":sim.rrc),x0,base+24*d,12*d,false,DIM,GraphPainter.LEFT);
        } else if (sim.rrc != null) {
            float rw = p.measure(sim.rrc, 12 * d, false) + 14 * d;
            if (x + rw <= x1) chipRight(sim.rrc, x1, base, LINE, TEXT);
            else rrcBelow = true;
        }
        y = base + 8 * d;
        // Cell line.
        StringBuilder c = new StringBuilder();
        if (sim.earfcn != RadioState.NONE) c.append(nr ? "NR-ARFCN " : g3 ? "UARFCN " : lte ? "EARFCN " : "ARFCN ").append(sim.earfcn);
        if (sim.pci != RadioState.NONE) c.append(g3 ? " · PSC " : lte ? " · PCI " : " · BSIC ").append(sim.pci);
        if (sim.bwMHz > 0) c.append(" · ").append(num(sim.bwMHz)).append(" МГц");
        double f = RadioState.dlMHz(sim.tech, sim.earfcn);
        if (!sim.lte() && !Double.isNaN(f)) c.append(" · ").append(String.format(java.util.Locale.ROOT, "%.1f", f)).append(" МГц↓");
        if (rrcBelow) chipRight(sim.rrc, x1, y + 18 * d, LINE, TEXT);
        if (sim.lte() || rrcBelow) y += 22 * d;
        if (sim.lte() && c.length() == 0) c.append("EARFCN — · PCI —");
        if (c.length() > 0) { y += 16 * d; p.text(c.toString(), x0, y, 13 * d, false, DIM, GraphPainter.LEFT); }
        if (sim.lte()) {
            String freq = RadioState.frequencies(sim.earfcn, !sim.android && sim.modemUlUntil>0 && frameMs<=sim.modemUlUntil);
            if (freq == null) freq = "DL — · UL —";
            y += 16 * d;
            p.text(freq, x0, y, 12 * d, false, TEXT, GraphPainter.LEFT);
            y += 16 * d;
            p.text((sim.android ? "MCC MNC" : "MCC MNC соты") + " · " + (sim.networkCode == null ? "нет данных" : sim.networkCode), x0, y, 13 * d, false, TEXT, GraphPainter.LEFT);
            if (!sim.android) {
                y += 16 * d;
                String reg = sim.registration != null && frameMs <= sim.registrationUntil ? sim.registration + " (MIPC)"
                    : meta != null ? meta.networkCode + " (Android)" : "нет данных";
                p.text("Регистрация · " + reg, x0, y, 13 * d, false, TEXT, GraphPainter.LEFT);
            }
            boolean historical = !sim.android && meta == null && sim.lastIdentityAt > 0 && frameMs >= sim.lastIdentityAt
                    && frameMs - sim.lastIdentityAt <= RadioState.LAST_IDENTITY_MS;
            int eci = sim.eci > 0 ? sim.eci : meta != null ? meta.eci : historical ? sim.lastEci : RadioState.NONE;
            int tac = sim.tac > 0 ? sim.tac : meta != null ? meta.tac : historical ? sim.lastTac : RadioState.NONE;
            String source = meta != null ? " (Android)" : "";
            y += 16 * d;
            p.text("ECI " + (eci > 0 ? eci : "—") + (eci > 0 && eci != sim.eci ? source : "")
                + " · TAC " + (tac > 0 ? tac : "—") + (tac > 0 && tac != sim.tac ? source : ""),
                x0, y, 12 * d, false, DIM, GraphPainter.LEFT);
            y += 16 * d;
            p.text("eNB " + (eci > 0 ? (eci >> 8) + "-" + (eci & 255) : "—")
                    + (eci > 0 && eci != sim.eci ? source : ""), x0, y, 13 * d, false, DIM, GraphPainter.LEFT);
            if (historical && (eci > 0 || tac > 0)) {
                y += 16 * d;
                p.text("Последние ECI/TAC · модем" + age(sim.lastIdentityAt), x0, y, 12 * d, false, DIM, GraphPainter.LEFT);
            }
        }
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
            if (sim.rxqual != RadioState.NONE) gauge("RxQual", sim.rxqual, "", 0, 7, new int[]{6, 5, 4, 2}, true, x0, x1);
            if (sim.ci != RadioState.NONE) gauge("C/I", sim.ci, "дБ", 0, 25, new int[]{6, 9, 12, 15}, false, x0, x1);
        }
        // Small values.
        java.util.List<String> chips = new java.util.ArrayList<>();
        if (sim.lte()) {
            history=sim.primaryCard; start=2;
            metricRow(true,new String[]{"RSSI, дБм","CQI","RI"},sim.rssi,sim.cqi,sim.ri);
            history=null;
            metricRow(true,new String[]{"BLER DL, %","BLER UL, %"},sim.blerDl,sim.blerUl);
            boolean mcs = !sim.android && !sim.mcsMissing && sim.mcsDl != RadioState.NONE && frameMs <= sim.mcsUntil;
            y += 18*d;
            p.text("MCS DL · максимум в отчёте",x0,y,13*d,false,TEXT,GraphPainter.LEFT);
            boolean past=!mcs && !sim.android && sim.mcsDl!=RadioState.NONE;
            p.text(mcs ? String.valueOf(sim.mcsDl) : past ? sim.mcsDl+age(sim.mcsUntil-5000) : "—",x1,y,(past?11:14)*d,true,mcs?TEXT:DIM,GraphPainter.RIGHT);
            y += 18*d;
            p.text("Модуляция DL · оценка "+(sim.modDl==null || !mcs && !past?"—":sim.modDl+(past?age(sim.mcsUntil-5000):"")),x0,y,13*d,false,TEXT,GraphPainter.LEFT);
            y += 18*d;
            if (!sim.android) {
                p.text("Передача UL · SIM "+(sim.slot+1)+"    ↺ последнее",x0,y,12*d,true,BLUE,GraphPainter.LEFT);
                LteL1Stream.Tx tx = sim.tx;
                for(int j=0;j<2;j++){
                    x=x0+j*(x1-x0)/2;
                    long at=tx==null?0:j==0?tx.puschAt:tx.pucchAt;
                    int v=tx==null?RadioState.NONE:j==0?tx.pusch:tx.pucch;
                    boolean ok=v!=RadioState.NONE && at>=sim.displaySince && frameMs>=at;
                    boolean old=ok && (frameMs-at>3000 || at<tx.at);
                    p.text(j==0?"PUSCH, дБм":"PUCCH, дБм",x,y+21*d,12*d,false,DIM,GraphPainter.LEFT);
                    p.text(ok?v+(old?age(at):""):"—",x,y+43*d,(old?13:18)*d,true,ok&&!old?TEXT:DIM,GraphPainter.LEFT);
                }
                y += 62*d;
                IcdScan.Bsr bsr = sim.bsr;
                boolean validBsr = bsr != null && frameMs >= bsr.at;
                boolean oldBsr = validBsr && frameMs - bsr.at > 3000;
                p.text("Очередь UL (BSR)",x0,y,12*d,true,BLUE,GraphPainter.LEFT);
                p.text(validBsr ? bsr.label() + (bsr.extended ? " · расш." : "") + (oldBsr ? age(bsr.at) : "") : "нет данных",
                       x1,y,12*d,false,DIM,GraphPainter.RIGHT);
                if (validBsr) {
                    y += 18*d;
                    StringBuilder indices = new StringBuilder("Индекс LCG  ");
                    for (int g=0;g<4;g++) if (bsr.type == 0 || bsr.lcg == g) {
                        if (g > 0 && bsr.type == 0) indices.append("   ");
                        indices.append(g).append(": ").append(bsr.index(g));
                    }
                    p.text(indices.toString(),x0,y,12*d,true,oldBsr ? DIM : TEXT,GraphPainter.LEFT);
                }
                y += 18*d;
            }
            p.text(sim.android ? "HO — · освобождений —" : "HO "+sim.handovers+" · освобождений "+sim.releases,x0,y,12*d,false,DIM,GraphPainter.LEFT);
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
        if (sim.ta != null) chips.add("TA " + sim.ta);
        if (sim.txDbm != RadioState.NONE) chips.add("Tx по PHR ≈" + sim.txDbm + " дБм");
        if (sim.pathLoss != RadioState.NONE) chips.add("PL " + sim.pathLoss + " дБ");
        if (sim.c1 != RadioState.NONE) chips.add("C1 " + sim.c1);
        if (sim.extra != null) chips.add(sim.extra);
        if (sim.codec != null) chips.add("кодек " + sim.codec);
        if (!sim.lte() && sim.handovers>0) chips.add("HO "+sim.handovers);

        // Throughput.
        if (sim.lte() || sim.data || sim.dlMbps > 0.01 || sim.ulMbps > 0.01 || hasRate(hist)) throughput(sim, hist, x0, x1);
        // Signal chart.
        if (sim.lte() || hist.size() >= 2) signalChart(hist, lte && !g3, x0, x1, g3);
        // Carriers.
        if (sim.broadcast != null && !sim.android && frameMs <= sim.broadcastUntil) {
            y += 18 * d;
            p.text("PLMN, которые вещает сота · SIB1", x0, y, 13 * d, true, TEXT, GraphPainter.LEFT);
            for (String code : sim.broadcast) {
                y += 16 * d;
                p.text(code.replace('-', ' '), x0, y, 13 * d, false, DIM, GraphPainter.LEFT);
            }
        }
        else if (sim.lte() && !sim.android) {
            y += 16 * d;
            p.text("SIB1 · нет свежего списка PLMN этой соты", x0, y, 12 * d, false, DIM, GraphPainter.LEFT);
        }
        if (sim.cell != null) { y += 16 * d; p.text(sim.cell, x0, y, 13 * d, false, DIM, GraphPainter.LEFT); }
        if (!chips.isEmpty()) chipRows(chips, x0, x1);
        if (sim.carriers.size() > 1) {
            double total = 0;
            boolean all = true;
            for (RadioState.Carrier k : sim.carriers) { total += k.bwMHz; all &= k.bwMHz > 0; }
            section("Агрегация несущих (CA) · " + sim.carriers.size() + (all ? " · всего " + RadioState.mhz(total) + " МГц" : ""), x0);
            for (RadioState.Carrier k : sim.carriers)
                if (k.androidOnly) bar(k.label, RadioState.NONE, "уровень — только с root", -140, -44, new int[]{-110, -100, -90, -80}, x0, x1);
                else {
                    bar(k.label + (k.bwMHz > 0 ? " · " + RadioState.mhz(k.bwMHz) + " МГц" : ""), k.active ? k.rsrp : RadioState.NONE, k.active ? "RSRP " + k.rsrp + " дБм" : "нет замера", -140, -44, new int[]{-110, -100, -90, -80}, x0, x1);
                    if (k.active) {
                        y += 13 * d;
                        p.text("RSRQ " + quality(k.rsrq) + " · SINR " + quality(k.sinr),
                                x0, y, 13 * d, false, TEXT, GraphPainter.LEFT);
                        y += 4 * d;
                    }
                    rxRows(k, x0);
                    boolean rx = k.rxUntil > 0 && frameMs <= k.rxUntil;
                    String status = k.active ? "Сигнал виден" :
                            k.configUntil > 0 && frameMs <= k.configUntil ? "Настроена" : "Статус не уточнён";
                    y += 13 * d;
                    p.text(status + (rx ? " · Приём по PDSCH" : " · Приём не подтверждён"),
                            x0, y, 12 * d, false, rx ? TEXT : DIM, GraphPainter.LEFT);
                    y += 4 * d;
                }
        }
        else if (sim.android && sim.lte() && sim.carriers.size() <= 1 && sim.icon != null && sim.icon.startsWith("4G+")) {
            section("Агрегация несущих (CA)", x0);
            y += 18 * d;
            p.text("Android: 4G+ · состав CA не подтверждён.", x0, y, 13 * d, false, TEXT, GraphPainter.LEFT);
            y += 18 * d;
            p.text("Состав несущих — по данным модема при замере с root.", x0, y, 13 * d, false, DIM, GraphPainter.LEFT);
            y += 4 * d;
        }
        if (!sim.android && sim.lte()) {
            if (sim.carriers.size() == 1 && sim.carriers.get(0).rxPower != null) {
                RadioState.Carrier k = sim.carriers.get(0);
                section(k.label, x0);
                rxRows(k, x0);
            }
            if (sim.rlcUl != null) {
                section("RLC UL · SIM " + (sim.slot + 1), x0);
                for (String line : sim.rlcUl.split("\n")) {
                    y += 17 * d;
                    p.text(line, x0, y, 13 * d, false, TEXT, GraphPainter.LEFT);
                }
            }
        }
        // Neighbours.
        if (!sim.neighbours.isEmpty()) {
            section("Соседи (" + sim.neighbours.size() + ")", x0);
            for (RadioState.Neighbour n : sim.neighbours) {
                if (lte) bar(n.label, n.level, n.level + " / " + n.quality + " дБ", -140, -44, new int[]{-110, -100, -90, -80}, x0, x1);
                else bar(n.label, n.level, n.level + " дБм", -110, -48, new int[]{-100, -90, -80, -70}, x0, x1);
            }
        }
    }

    // ---------- pieces ----------

    /** Label, big value and a five-zone scale with the value filled in its zone colour. */
    private void gauge(String name, int v, String unit, int lo, int hi, int[] th, boolean inverted, float x0, float x1) {
        float base = y + 20 * d;
        p.text(name, x0, base, 14 * d, false, DIM, GraphPainter.LEFT);
        int col = v == RadioState.NONE ? GRAY : zoneColor(v, th, inverted);
        String val = v == RadioState.NONE ? "—" : String.valueOf(v);
        if(history!=null && start<3){
            if(v==RadioState.NONE && history.time[start]>0)val=history.shown[start]+age(history.time[start]);
            start++;
        }
        float uw = unit.isEmpty() ? 0 : p.measure(" " + unit, 13 * d, false);
        if (uw > 0) p.text(" " + unit, x1, base, 13 * d, false, DIM, GraphPainter.RIGHT);
        p.text(val, x1 - uw, base, 22 * d, true, col, GraphPainter.RIGHT);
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

    private void chipRight(String s, float right, float base, int bg, int fg) {
        float size = 12 * d, w = p.measure(s, size, false) + 14 * d, h = 20 * d;
        float t = base - h + 4 * d;
        p.rect(right - w, t, right, t + h, h / 2, bg);
        p.text(s, right - w + 7 * d, t + h / 2 + size * 0.36f, size, false, fg, GraphPainter.LEFT);
    }

    private void throughput(RadioState.Sim sim, List<RadioState.Point> hist, float x0, float x1) {
        section("Скорость", x0);
        float base = y + 26 * d;
        float mid = (x0 + x1) / 2;
        p.text("↓", x0, base, 18 * d, true, BLUE, GraphPainter.LEFT);
        float w = p.text(rate(sim.dlMbps), x0 + 16 * d, base, 24 * d, true, TEXT, GraphPainter.LEFT);
        p.text("Мбит/с", x0 + 20 * d + w, base, 12 * d, false, DIM, GraphPainter.LEFT);
        p.text("↑", mid, base, 18 * d, true, PINK, GraphPainter.LEFT);
        w = p.text(rate(sim.ulMbps), mid + 16 * d, base, 24 * d, true, TEXT, GraphPainter.LEFT);
        p.text("Мбит/с", mid + 20 * d + w, base, 12 * d, false, DIM, GraphPainter.LEFT);
        y = base + 8 * d;
        double max = 1;
        for (RadioState.Point q : hist) max = Math.max(max, Math.max(q.dl, q.ul));
        max = nice(max);
        float ct = y + 4 * d, cb = ct + 90 * d;
        axes(x0, x1, ct, cb, 0, max, "", hist);
        series(hist, x0, x1, ct, cb, 0, max, 0, BLUE, true);
        series(hist, x0, x1, ct, cb, 0, max, 1, PINK, false);
        y = cb + 16 * d;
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

    private static boolean hasRate(List<RadioState.Point> h) {
        for (RadioState.Point q : h) if (q.dl > 0.01 || q.ul > 0.01) return true;
        return false;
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
        public float measure(String s, float size, boolean bold) { return to.measure(s, size, bold); }
    }
}
