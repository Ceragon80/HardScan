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
    private final int[] b2 = {Integer.MIN_VALUE, Integer.MIN_VALUE};
    private final String[] fromPlmn = {"", ""};
    int transitions;

    RatTransitions(RadioEvents events) { this.events = events; }

    void update(MipcScan mipc, GsmIdleScan gsm, IcdScan icd, long nowMs) {
        for (int slot = 0; slot < 2; slot++) {
            int a = mipc.registeredAct(slot);
            int now = a >= 1 && a <= 4 ? 0 : a == 0x1000 || a == 0x2000 ? 1 : -1;
            // MIPC tells the RAT only on a change: a SIM idle in 2G from the start is known by its camped cell
            if (rat[slot] < 0 && now != 0 && gsm.servingArfcn(slot) >= 0) { rat[slot] = 0; fromPlmn[slot] = ""; }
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
            if (waitLte[slot] && pc != null && rat[slot] == 1) { waitLte[slot] = false; toLte(slot, gsm, mipc, pc, nowMs); }
            if (now >= 0 && now == rat[slot] && !mipc.registeredPlmn(slot).isEmpty()) fromPlmn[slot] = mipc.registeredPlmn(slot);
            if (now < 0 || now == rat[slot]) continue;
            int was = rat[slot];
            rat[slot] = now;
            if (was < 0) { fromPlmn[slot] = mipc.registeredPlmn(slot); continue; }
            transitions++;
            if (now == 1) {
                waitLte[slot] = true;   // LTE levels follow with the first PCell measurement
                lEarfcn[slot] = -1;
            } else {
                waitLte[slot] = false;
                toGsm(slot, mipc, nowMs);
                gArfcn[slot] = -1; gCid[slot] = -1; gDbm[slot] = Double.NaN;
            }
        }
    }

    private void toLte(int slot, GsmIdleScan gsm, MipcScan mipc, IcdScan.Cc pc, long nowMs) {
        StringBuilder b = new StringBuilder(",\"direction\":\"2G->LTE\"");
        b.append(",\"fromArfcn\":").append(gArfcn[slot]);
        if (gCid[slot] >= 0) b.append(",\"fromCid\":").append(gCid[slot]);
        if (!Double.isNaN(gDbm[slot])) b.append(",\"fromRxlevDbm\":").append(fmt(gDbm[slot]));
        b.append(",\"fromPlmn\":\"").append(fromPlmn[slot]).append('"');
        String plmn = mipc.registeredPlmn(slot);
        b.append(",\"toEarfcn\":").append(pc.earfcn).append(",\"toPci\":").append(pc.pci).append(",\"toPlmn\":\"").append(plmn).append('"')
            .append(",\"rsrp\":").append(pc.rsrp).append(",\"rsrq\":").append(pc.rsrq).append(",\"sinr\":").append(pc.sinr);
        String verdict;
        GsmSysInfo.Eutran e = gArfcn[slot] >= 0 ? gsm.eutran(slot, gArfcn[slot], pc.earfcn) : null;
        if (!fromPlmn[slot].isEmpty() && !plmn.isEmpty() && !plmn.equals(fromPlmn[slot])) {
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
        events.add(nowMs, slot, String.format(Locale.ROOT, "2G %s → LTE %d/%d RSRP %d · %s",
            gArfcn[slot] >= 0 ? String.valueOf(gArfcn[slot]) : "?", pc.earfcn, pc.pci, pc.rsrp, verdict));
        fromPlmn[slot] = plmn;
    }

    private void toGsm(int slot, MipcScan mipc, long nowMs) {
        StringBuilder b = new StringBuilder(",\"direction\":\"LTE->2G\"");
        if (lEarfcn[slot] >= 0)
            b.append(",\"fromEarfcn\":").append(lEarfcn[slot]).append(",\"fromPci\":").append(lPci[slot])
                .append(",\"rsrp\":").append(lRsrp[slot]).append(",\"rsrq\":").append(lRsrq[slot]).append(",\"sinr\":").append(lSinr[slot]);
        if (b2[slot] != Integer.MIN_VALUE && lEarfcn[slot] >= 0)
            b.append(",\"b2RsrpDbm\":").append(b2[slot]).append(",\"b2Met\":").append(lRsrp[slot] < b2[slot]);
        b.append(",\"fromPlmn\":\"").append(fromPlmn[slot]).append('"');
        String plmn = mipc.registeredPlmn(slot);
        long lac = mipc.registeredLac(slot), cid = mipc.registeredCid(slot);
        b.append(",\"toPlmn\":\"").append(plmn).append('"');
        if (lac >= 0) b.append(",\"toLac\":").append(lac);
        if (cid >= 0) b.append(",\"toCid\":").append(cid);
        row(slot, b, nowMs);
        events.add(nowMs, slot, (lEarfcn[slot] >= 0 ? String.format(Locale.ROOT, "LTE %d/%d RSRP %d RSRQ %d", lEarfcn[slot], lPci[slot], lRsrp[slot], lRsrq[slot]) : "LTE")
            + " → 2G " + MipcScan.operator(plmn) + (cid >= 0 ? " CID " + cid : "")
            + (b2[slot] != Integer.MIN_VALUE && lEarfcn[slot] >= 0 ? " · порог B2 " + b2[slot] + (lRsrp[slot] < b2[slot] ? " достигнут" : " не достигнут") : ""));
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
