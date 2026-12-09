package dev.hardscan.radio;

import android.content.Context;
import android.os.Build;
import android.telephony.CellIdentity;
import android.telephony.CellIdentityGsm;
import android.telephony.CellInfo;
import android.telephony.CellInfoGsm;
import android.telephony.CellSignalStrengthGsm;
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
 * GSM serving cells from Android, for both SIMs: the modem log carries no GSM cell identity in the stock filter,
 * so during a CSFB call or on a 2G-only network ARFCN, BSIC, LAC and CID come from here.
 * Registration of the CS domain (ServiceState) gives the identity; CellInfoGsm gives RSSI, BER and timing advance.
 */
final class AndroidGsmCell {
    private static final long REFRESH_MS = 2000;
    private final TelephonyManager telephony;
    private final SubscriptionManager subscriptions;
    private long nextMs;
    private final String[] last = new String[2], text = new String[2];

    AndroidGsmCell(Context context) {
        telephony = context.getSystemService(TelephonyManager.class);
        subscriptions = context.getSystemService(SubscriptionManager.class);
    }

    String update(long nowMs, Writer log) throws IOException {
        if (nowMs < nextMs) return summary();
        nextMs = nowMs + REFRESH_MS;
        if (telephony == null || subscriptions == null) return "";
        List<SubscriptionInfo> subs;
        try {
            subs = subscriptions.getActiveSubscriptionInfoList();
        } catch (RuntimeException e) {
            return "";
        }
        boolean[] seen = new boolean[2];
        if (subs != null) for (SubscriptionInfo info : subs) {
            int slot = info.getSimSlotIndex();
            if (slot < 0 || slot > 1) continue;
            seen[slot] = true;
            try {
                TelephonyManager tm = telephony.createForSubscriptionId(info.getSubscriptionId());
                CellIdentityGsm id = registered(tm);
                if (id == null) { text[slot] = null; continue; }
                CellSignalStrengthGsm sig = signal(tm, id);
                StringBuilder row = new StringBuilder("{\"source\":\"android.live.gsm_cell\",\"sim\":").append(slot + 1);
                StringBuilder t = new StringBuilder("SIM").append(slot + 1).append(" GSM");
                if (ok(id.getArfcn())) { row.append(",\"arfcn\":").append(id.getArfcn()); t.append(" ARFCN ").append(id.getArfcn()); }
                if (ok(id.getBsic())) { row.append(",\"bsic\":").append(id.getBsic()); t.append(String.format(Locale.ROOT, " BSIC %d%d", id.getBsic() >> 3, id.getBsic() & 7)); }
                if (id.getMccString() != null) row.append(",\"mcc\":\"").append(id.getMccString()).append("\",\"mnc\":\"").append(id.getMncString()).append('"');
                if (ok(id.getLac())) { row.append(",\"lac\":").append(id.getLac()); t.append(" LAC ").append(id.getLac()); }
                if (ok(id.getCid())) { row.append(",\"cid\":").append(id.getCid()); t.append(" CID ").append(id.getCid()); }
                String ident = row.toString();
                if (sig != null) {
                    if (ok(sig.getDbm()) && sig.getDbm() < 0) { row.append(",\"rssiDbm\":").append(sig.getDbm()); t.append(" · RSSI ").append(sig.getDbm()).append(" дБм"); }
                    if (ok(sig.getBitErrorRate()) && sig.getBitErrorRate() <= 7) { row.append(",\"ber\":").append(sig.getBitErrorRate()); t.append(" BER ").append(sig.getBitErrorRate()); }
                    if (ok(sig.getTimingAdvance())) { row.append(",\"ta\":").append(sig.getTimingAdvance()); t.append(" TA ").append(sig.getTimingAdvance()); }
                }
                text[slot] = t.toString();
                String s = row.toString();
                if (s.equals(last[slot])) continue;
                last[slot] = s;
                log.write(s + ",\"identityChanged\":" + !ident.equals(lastIdent[slot]) + ",\"elapsedMs\":" + nowMs + "}\n");
                lastIdent[slot] = ident;
            } catch (RuntimeException e) {
                text[slot] = null;
            }
        }
        for (int i = 0; i < 2; i++) if (!seen[i]) text[i] = null;
        return summary();
    }

    private final String[] lastIdent = new String[2];

    private String summary() {
        StringBuilder s = new StringBuilder();
        for (String t : text) if (t != null) s.append(t).append('\n');
        return s.length() == 0 ? "" : "2G · Android\n" + s + "\n";
    }

    private static CellIdentityGsm registered(TelephonyManager tm) {
        ServiceState ss = Build.VERSION.SDK_INT >= 33 ? tm.getServiceState(2) : tm.getServiceState();
        if (ss == null) return null;
        for (NetworkRegistrationInfo n : ss.getNetworkRegistrationInfoList()) {
            if (n.getTransportType() != 1) continue;
            CellIdentity c = n.getCellIdentity();
            if (c instanceof CellIdentityGsm) return (CellIdentityGsm) c;
        }
        return null;
    }

    private static CellSignalStrengthGsm signal(TelephonyManager tm, CellIdentityGsm id) {
        List<CellInfo> all = tm.getAllCellInfo();
        if (all == null) return null;
        for (CellInfo c : all) {
            if (!(c instanceof CellInfoGsm) || !c.isRegistered()) continue;
            CellInfoGsm g = (CellInfoGsm) c;
            CellIdentityGsm gi = g.getCellIdentity();
            if (!ok(id.getArfcn()) || gi.getArfcn() == id.getArfcn()) return g.getCellSignalStrength();
        }
        return null;
    }

    private static boolean ok(int v) {
        return v != Integer.MAX_VALUE && v > -200;
    }
}
