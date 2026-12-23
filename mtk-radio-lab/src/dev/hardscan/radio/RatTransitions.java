package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.Locale;

/**
 * Idle-mode moves between GSM and LTE, one row {@code rat_transition} each, with the network parameters that
 * govern them.
 *
 * <p>The RAT comes from MIPC registration (act 1..4 GSM family, 0x1000/0x2000 LTE). The levels on both sides
 * come from the scanners: last GSM serving cell and RxLev ({@link GsmIdleScan}), last LTE PCell ({@link IcdScan}).
 *
 * <p>2G → LTE is checked against SI2quater of the 2G cell the SIM left (TS 45.008 6.6.6: a higher-priority
 * E-UTRAN cell is chosen when RSRP − E-UTRAN_QRXLEVMIN &gt; THRESH_E-UTRAN_high). The LTE side is written when the
 * first PCell measurement arrives. LTE → 2G parameters (SIB3/SIB7 of the LTE cell) are not in the stock modem
 * log, so for that direction the row carries the last LTE levels and the RRC cause only.
 */
final class RatTransitions {
    private final RadioEvents events;
    private final StringBuilder pending = new StringBuilder();
    private final int[] rat = {-1, -1};                     // 0 GSM, 1 LTE
    private final int[] gArfcn = {-1, -1}, gCid = {-1, -1};
    private final double[] gDbm = {Double.NaN, Double.NaN};
    private final int[] lEarfcn = {-1, -1}, lPci = {-1, -1}, lRsrp = {0, 0}, lRsrq = {0, 0}, lSinr = {0, 0};
    private final boolean[] waitLte = new boolean[2];
    private final int[] b2 = {Integer.MIN_VALUE, Integer.MIN_VALUE}, waitCount = new int[2];
    private final IcdScan.Cc[] staleCc = new IcdScan.Cc[2];
    /** Modem records to wait for the first LTE PCell measurement (about 10 s of the stream). */
    private static final int WAIT_UPDATES = 20000;
    private final int[] regSeen = {-2, -2}, campSeen = new int[2], lteSeen = new int[2], lteRegSeen = new int[2];
    private final String[] fromPlmn = {"", ""};
    int transitions;

    RatTransitions(RadioEvents events) { this.events = events; }

    /** Current RAT of a SIM as followed here: 0 = 2G, 1 = LTE, -1 = unknown. */
    int rat(int slot) { return rat[slot]; }
    private final long[] since = new long[2];
    /** When the SIM moved to its present RAT, 0 when it was there from the start. */
    long since(int slot) { return since[slot]; }

    void update(MipcScan mipc, GsmIdleScan gsm, IcdScan icd, OtaScan ota, long nowMs) {
        this.ota = ota;
        for (int slot = 0; slot < 2; slot++) {
            int a = mipc.registeredAct(slot);
            int reg = a >= 1 && a <= 4 ? 0 : a == 0x1000 || a == 0x2000 ? 1 : -1;
            // MIPC may keep the old RAT while the SIM is elsewhere (SIM2 in 1796847398830: 2G camp on 585 for 37 s,
            // MIPC LTE "searching"). A new 2G camp or new LTE RRC activity is the RAT too.
            int now = reg;
            if (reg != regSeen[slot]) regSeen[slot] = reg;
            else now = rat[slot];
            boolean gsmNow = false;
            if (gsm.camps[slot] != campSeen[slot]) { campSeen[slot] = gsm.camps[slot]; if (rat[slot] >= 0) { now = 0; gsmNow = true; } }
            if (icd.lteActivity[slot] != lteSeen[slot]) { lteSeen[slot] = icd.lteActivity[slot]; if (rat[slot] >= 0 && !gsmNow) now = 1; }
            if (rat[slot] < 0) now = reg;
            // MIPC tells the RAT only on a change: a SIM idle in 2G from the start is known by its camped cell
            if (rat[slot] < 0 && now != 0 && gsm.servingArfcn(slot) >= 0) { rat[slot] = 0; fromPlmn[slot] = ""; }
            else if (rat[slot] < 0 && now < 0 && icd.lteActivity[slot] > 0) { rat[slot] = 1; fromPlmn[slot] = ""; }
            // remember the last cell on each side while the SIM is there
            if (rat[slot] == 0 && gsm.servingArfcn(slot) >= 0) {
                gArfcn[slot] = gsm.servingArfcn(slot);
                int ci = gsm.servingCid(slot);
                if (ci >= 0) gCid[slot] = ci;
                double d = gsm.servingDbm(slot);
                if (!Double.isNaN(d)) gDbm[slot] = d;
            }
            IcdScan.Cc pc = icd.pcell(slot);
            if (rat[slot] == 1) b2[slot] = icd.b2Rsrp[slot];
            if (rat[slot] == 1 && pc != null) {
                lEarfcn[slot] = pc.earfcn; lPci[slot] = pc.pci; lRsrp[slot] = pc.rsrp; lRsrq[slot] = pc.rsrq; lSinr[slot] = pc.sinr;
            }
            boolean mipcLte = reg == 1 || waitCount[slot] > WAIT_UPDATES / 2;
            if (waitLte[slot] && pc != null && pc != staleCc[slot] && rat[slot] == 1 && mipcLte) { waitLte[slot] = false; toLte(slot, gsm, mipc, icd, pc, nowMs); }
            // no PCell measurement (the SIM lost LTE again at once: SIM2 in 1796847398830): write with the RRC cell
            else if (waitLte[slot] && rat[slot] == 1 && ++waitCount[slot] > WAIT_UPDATES) {
                waitLte[slot] = false;
                int[] id = icd.cellId(slot);
                IcdScan.Cc c = new IcdScan.Cc();
                c.earfcn = id != null ? id[0] : -1; c.pci = id != null ? id[1] : -1; c.rsrp = Integer.MIN_VALUE;
                toLte(slot, gsm, mipc, icd, c, nowMs);
            }
            if (now >= 0 && now == rat[slot] && !waitLte[slot] && !mipc.registeredPlmn(slot).isEmpty()) fromPlmn[slot] = mipc.registeredPlmn(slot);
            if (now < 0 || now == rat[slot]) continue;
            int was = rat[slot];
            rat[slot] = now;
            since[slot] = nowMs;
            if (was < 0) { fromPlmn[slot] = mipc.registeredPlmn(slot); continue; }
            transitions++;
            if (now == 1) {
                waitLte[slot] = true;   // LTE levels follow with the first PCell measurement
                waitCount[slot] = 0;
                staleCc[slot] = icd.pcell(slot);   // a measurement from before the move is not the new cell's
                lEarfcn[slot] = -1;
            } else {
                waitLte[slot] = false;
                toGsm(slot, mipc, gsm, reg == 0, nowMs);
                gArfcn[slot] = -1; gCid[slot] = -1; gDbm[slot] = Double.NaN;
            }
        }
    }

    private void toLte(int slot, GsmIdleScan gsm, MipcScan mipc, IcdScan icd, IcdScan.Cc pc, long nowMs) {
        StringBuilder b = new StringBuilder(",\"direction\":\"2G->LTE\"");
        b.append(",\"fromArfcn\":").append(gArfcn[slot]);
        if (gCid[slot] >= 0) b.append(",\"fromCid\":").append(gCid[slot]);
        if (!Double.isNaN(gDbm[slot])) b.append(",\"fromRxlevDbm\":").append(fmt(gDbm[slot]));
        b.append(",\"fromPlmn\":\"").append(fromPlmn[slot]).append('"');
        // registered PLMN from MIPC (the row waits for MIPC to report LTE). 0x5c401 gives the cell's first PLMN
        // only: the shared LTE cells of eNB 509675 say 25001 (МТС) while SIM1 registers there as 25099 (Билайн).
        String plmn = mipc.registeredPlmn(slot), cellPlmn = icd.cellPlmn(slot);
        boolean meas = pc.rsrp != Integer.MIN_VALUE;
        b.append(",\"toEarfcn\":").append(pc.earfcn).append(",\"toPci\":").append(pc.pci).append(",\"toPlmn\":\"").append(plmn).append('"');
        if (!cellPlmn.isEmpty() && !cellPlmn.equals(plmn)) b.append(",\"cellPlmn\":\"").append(cellPlmn).append('"');
        if (meas) b.append(",\"rsrp\":").append(pc.rsrp).append(",\"rsrq\":").append(pc.rsrq).append(",\"sinr\":").append(pc.sinr);
        else b.append(",\"measured\":false");
        String verdict;
        GsmSysInfo.Eutran e = gArfcn[slot] >= 0 ? gsm.eutran(slot, gArfcn[slot], pc.earfcn) : null;
        if (!meas) {
            b.append(",\"criterion\":\"no_lte_measurement\"");
            verdict = "LTE не измерено (сота сразу потеряна)";
        } else if (!fromPlmn[slot].isEmpty() && !plmn.isEmpty() && !plmn.equals(fromPlmn[slot])) {
            verdict = "другая сеть: " + MipcScan.operator(fromPlmn[slot]) + " → " + MipcScan.operator(plmn) + ", не перевыбор по SI2quater";
            b.append(",\"criterion\":\"plmn_change\"");
        } else if (e != null) {
            int qmin = e.qrxlevmin == Integer.MIN_VALUE ? -140 : e.qrxlevmin, need = qmin + e.threshHigh;
            boolean ok = pc.rsrp > need;
            if (gsm.eutranFromCache) b.append(",\"si2quaterFrom\":\"cache\"");
            b.append(",\"si2quater\":{\"priority\":").append(e.priority).append(",\"threshHighDb\":").append(e.threshHigh)
                .append(",\"qrxlevminDbm\":").append(qmin).append("},\"needRsrp\":").append(need)
                .append(",\"criterion\":\"").append(ok ? "met" : "not_met").append('"');
            verdict = "SI2quater" + (gsm.eutranFromCache ? " (из прошлой записи)" : "") + ": P" + e.priority + ", нужно RSRP > " + need + " → " + (ok ? "выполнено" : "не выполнено");
        } else if (gArfcn[slot] >= 0 && gsm.si2quaterParts(slot, gArfcn[slot]) != null) {
            String parts = gsm.si2quaterParts(slot, gArfcn[slot]);
            String[] pr = parts.replace("cache:", "").split("/");
            boolean all = pr[0].equals(pr[1]);
            b.append(",\"criterion\":\"").append(all ? "not_listed" : "partial").append("\",\"si2quaterParts\":\"").append(parts).append('"');
            verdict = all ? "частоты " + pc.earfcn + " нет в SI2quater соты " + gArfcn[slot]
                : "SI2quater соты " + gArfcn[slot] + " прочитан не полностью (" + parts + ")";
        } else {
            b.append(",\"criterion\":\"unknown\"");
            verdict = "SI2quater соты не прочитан";
        }
        row(slot, b, nowMs);
        events.add(nowMs, slot, String.format(Locale.ROOT, "2G %s → LTE %d/%d%s · %s",
            gArfcn[slot] >= 0 ? String.valueOf(gArfcn[slot]) : "?", pc.earfcn, pc.pci, meas ? " RSRP " + pc.rsrp : "", verdict));
        fromPlmn[slot] = plmn;
    }

    private OtaScan ota;

    private void toGsm(int slot, MipcScan mipc, GsmIdleScan gsm, boolean mipcGsm, long nowMs) {
        StringBuilder b = new StringBuilder(",\"direction\":\"LTE->2G\"");
        // Idle reselection rule of the cell left, from its SIB1 (q-RxLevMin), SIB3 (priority, threshServingLow) and SIB7
        int[] sib = ota != null && lEarfcn[slot] >= 0 ? ota.lteToGeran(slot, lEarfcn[slot], lPci[slot]) : null;
        String sibText = "";
        // A release just before the move: redirection by the network rather than an idle reselection
        LteRrc.Release rel = ota != null ? ota.lastRelease[slot] : null;
        if (rel != null && nowMs - ota.lastReleaseMs[slot] < 5000 && nowMs >= ota.lastReleaseMs[slot]) {
            b.append(",\"releaseCause\":\"").append(rel.cause).append('"');
            if (rel.redirect != null) b.append(",\"redirect\":\"").append(rel.redirect).append('"');
            sibText += rel.redirect != null ? " · по перенаправлению сети (RRC Release → " + rel.redirect + ")" : " · после RRC Release (" + rel.cause + ")";
        }
        if (sib != null && sib[0] != Integer.MIN_VALUE) {
            b.append(",\"sibLeaveRsrpBelow\":").append(sib[0]).append(",\"sibGeranAbove\":").append(sib[1]).append(",\"sibMet\":").append(lRsrp[slot] < sib[0]);
            sibText = " · SIB3/7: нужно RSRP < " + sib[0] + (lRsrp[slot] < sib[0] ? " → выполнено" : " → не выполнено");
        } else if (sib != null) {
            b.append(",\"sibGeranHigherPriority\":true");
            sibText = " · SIB7: у 2G приоритет выше";
        }
        if (lEarfcn[slot] >= 0)
            b.append(",\"fromEarfcn\":").append(lEarfcn[slot]).append(",\"fromPci\":").append(lPci[slot])
                .append(",\"rsrp\":").append(lRsrp[slot]).append(",\"rsrq\":").append(lRsrq[slot]).append(",\"sinr\":").append(lSinr[slot]);
        if (b2[slot] != Integer.MIN_VALUE && lEarfcn[slot] >= 0)
            b.append(",\"b2RsrpDbm\":").append(b2[slot]).append(",\"b2Met\":").append(lRsrp[slot] < b2[slot]);
        b.append(",\"fromPlmn\":\"").append(fromPlmn[slot]).append('"');
        // MIPC names the 2G cell only when it reported GSM; otherwise the modem's own 2G camp does
        String plmn = mipcGsm ? mipc.registeredPlmn(slot) : "";
        long lac = mipcGsm ? mipc.registeredLac(slot) : -1, cid = mipcGsm ? mipc.registeredCid(slot) : gsm.servingCid(slot);
        if (gsm.servingArfcn(slot) >= 0) b.append(",\"toArfcn\":").append(gsm.servingArfcn(slot));
        if (!plmn.isEmpty()) b.append(",\"toPlmn\":\"").append(plmn).append('"');
        if (lac >= 0) b.append(",\"toLac\":").append(lac);
        if (cid >= 0) b.append(",\"toCid\":").append(cid);
        row(slot, b, nowMs);
        events.add(nowMs, slot, (lEarfcn[slot] >= 0 ? String.format(Locale.ROOT, "LTE %d/%d RSRP %d RSRQ %d", lEarfcn[slot], lPci[slot], lRsrp[slot], lRsrq[slot]) : "LTE")
            + " → 2G " + (plmn.isEmpty() ? "" : MipcScan.operator(plmn) + " ") + (gsm.servingArfcn(slot) >= 0 ? "ARFCN " + gsm.servingArfcn(slot) : "") + (cid >= 0 ? " CID " + cid : "")
            + (b2[slot] != Integer.MIN_VALUE && lEarfcn[slot] >= 0 ? " · порог B2 " + b2[slot] + (lRsrp[slot] < b2[slot] ? " достигнут" : " не достигнут") : "") + sibText);
        fromPlmn[slot] = plmn;
    }

    private void row(int slot, StringBuilder body, long nowMs) {
        pending.append("{\"source\":\"%SRC%.rat_transition\",\"sim\":").append(slot + 1).append(body)
            .append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    void flush(Writer out, String prefix) throws IOException {
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", prefix));
        pending.setLength(0);
    }

    private static String fmt(double v) { return String.format(Locale.ROOT, "%.1f", v); }
}
