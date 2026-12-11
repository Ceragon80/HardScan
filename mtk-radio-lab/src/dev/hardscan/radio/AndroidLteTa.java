package dev.hardscan.radio;

import android.content.Context;
import android.os.Build;
import android.telephony.CellIdentity;
import android.telephony.CellIdentityLte;
import android.telephony.CellInfo;
import android.telephony.CellInfoLte;
import android.telephony.CellSignalStrengthLte;
import android.telephony.NetworkRegistrationInfo;
import android.telephony.ServiceState;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;

import java.io.IOException;
import java.io.Writer;
import java.util.List;
import java.util.Locale;

/**
 * LTE timing advance of the serving cell from Android (CellSignalStrengthLte.getTimingAdvance), per SIM: the modem
 * does not emit ICD TA/RACH on this firmware whatever the filter (1.35), while NSG and non-root apps show TA from the
 * RIL. The SIM's own serving cell (EARFCN/PCI) comes from its PS registration, because getAllCellInfo of one SIM can
 * list the registered cells of both. One TA unit is 16 Ts, about 78 m one way.
 */
final class AndroidLteTa {
    private static final long REFRESH_MS = 2000;
    static final double METERS_PER_UNIT = 78.12;
    private final TelephonyManager telephony;
    private final SubscriptionManager subscriptions;
    private long nextMs;
    private static final String[] text = new String[2];
    private static final long[] atMs = new long[2];
    private final String[] last = new String[2];

    AndroidLteTa(Context context) {
        telephony = context.getSystemService(TelephonyManager.class);
        subscriptions = context.getSystemService(SubscriptionManager.class);
    }

    void update(long nowMs, Writer log) throws IOException {
        if (nowMs < nextMs || telephony == null || subscriptions == null) return;
        nextMs = nowMs + REFRESH_MS;
        List<SubscriptionInfo> subs;
        try { subs = subscriptions.getActiveSubscriptionInfoList(); } catch (RuntimeException e) { return; }
        if (subs == null) return;
        for (SubscriptionInfo info : subs) {
            int slot = info.getSimSlotIndex();
            if (slot < 0 || slot > 1) continue;
            try {
                TelephonyManager tm = telephony.createForSubscriptionId(info.getSubscriptionId());
                int[] own = servingLte(tm);
                List<CellInfo> all = tm.getAllCellInfo();
                CellInfoLte pick = null; int registered = 0;
                if (all != null) for (CellInfo c : all) {
                    if (!(c instanceof CellInfoLte) || !c.isRegistered()) continue;
                    registered++;
                    CellIdentityLte id = ((CellInfoLte) c).getCellIdentity();
                    if (own != null && id.getEarfcn() == own[0] && id.getPci() == own[1]) { pick = (CellInfoLte) c; break; }
                }
                // without the SIM's own PS cell, a single registered LTE cell is only taken when the list has one
                if (pick == null && own == null && registered == 1 && all != null)
                    for (CellInfo c : all) if (c instanceof CellInfoLte && c.isRegistered()) pick = (CellInfoLte) c;
                if (pick == null) continue;
                CellIdentityLte id = pick.getCellIdentity();
                CellSignalStrengthLte s = pick.getCellSignalStrength();
                int ta = s.getTimingAdvance();
                // 1282 (the top of the range) is what the RIL reports for a SIM without a connection: no real TA
                if (!ok(ta) || ta < 0 || ta >= 1282) continue;
                text[slot] = String.format(Locale.ROOT, "TA %d ≈ %.0f м · %d/%d", ta, ta * METERS_PER_UNIT, id.getEarfcn(), id.getPci());
                atMs[slot] = nowMs;
                String row = "{\"source\":\"android.live.lte_ta\",\"sim\":" + (slot + 1) + ",\"earfcn\":" + id.getEarfcn() + ",\"pci\":" + id.getPci()
                    + ",\"ta\":" + ta + ",\"meters\":" + Math.round(ta * METERS_PER_UNIT) + (ok(s.getRsrp()) ? ",\"rsrp\":" + s.getRsrp() : "");
                if (row.equals(last[slot])) continue;
                last[slot] = row;
                log.write(row + ",\"elapsedMs\":" + nowMs + "}\n");
            } catch (RuntimeException e) {
                // permissions or a SIM going away: keep the last value until it ages out
            }
        }
    }

    /** The SIM's LTE serving cell from its PS registration: {earfcn, pci}, or null. */
    private static int[] servingLte(TelephonyManager tm) {
        ServiceState ss;
        try { ss = Build.VERSION.SDK_INT >= 33 ? tm.getServiceState(2) : tm.getServiceState(); } catch (RuntimeException e) { return null; }
        if (ss == null) return null;
        for (NetworkRegistrationInfo n : ss.getNetworkRegistrationInfoList()) {
            if (n.getTransportType() != 1 || n.getDomain() != 2) continue;
            CellIdentity c = n.getCellIdentity();
            if (c instanceof CellIdentityLte) return new int[]{((CellIdentityLte) c).getEarfcn(), ((CellIdentityLte) c).getPci()};
        }
        return null;
    }

    /** "TA 8 ≈ 625 м · 1724/52" of the SIM, while fresher than 10 s, else null. */
    static String line(int slot, long nowMs) {
        return slot < 0 || slot > 1 || text[slot] == null || nowMs - atMs[slot] > 10000 ? null : text[slot];
    }

    private static boolean ok(int v) { return v != Integer.MAX_VALUE; }
}
