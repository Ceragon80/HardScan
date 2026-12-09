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
                probe(tm, slot, nowMs, log);
                // getAllCellInfo lists the cells of both SIMs: take a GSM cell from it only for a SIM whose
                // CS registration is GSM, and only when it is the one registered GSM cell (fresher than ServiceState
                // after a handover in the call: 1796832728635 showed 743/32 in CellInfo while ServiceState kept 740/58).
                if (!csGsm(tm)) { text[slot] = null; continue; }
                CellIdentityGsm id = fromCellInfo(tm);
                String from = "cellinfo";
                if (id == null) { id = registered(tm); from = "servicestate"; }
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
                row.append(",\"from\":\"").append(from).append('"');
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

    /** The GSM line of one SIM without the SIM prefix, or null. */
    String line(int slot) {
        String t = text[slot];
        return t == null ? null : "Android: " + t.substring(t.indexOf(' ') + 1);
    }

    String summaryText() {
        return summary();
    }

    private String summary() {
        StringBuilder s = new StringBuilder();
        for (String t : text) if (t != null) s.append(t).append('\n');
        return s.length() == 0 ? "" : "2G · Android\n" + s + "\n";
    }

    private final String[] lastProbe = new String[2];

    /** Why a GSM cell is or is not shown: Android's voice and data network types, the cell identity class of each
     *  registration domain (CS/PS) and the cell info types it lists. Written when it changes. */
    private void probe(TelephonyManager tm, int slot, long nowMs, Writer log) throws IOException {
        StringBuilder row = new StringBuilder("{\"source\":\"android.live.gsm_probe\",\"sim\":").append(slot + 1);
        try {
            row.append(",\"voiceType\":").append(tm.getVoiceNetworkType()).append(",\"dataType\":").append(tm.getDataNetworkType());
        } catch (RuntimeException e) {
            row.append(",\"typeError\":\"").append(e.getClass().getSimpleName()).append('"');
        }
        ServiceState ss = null;
        try {
            ss = Build.VERSION.SDK_INT >= 33 ? tm.getServiceState(2) : tm.getServiceState();
        } catch (RuntimeException e) {
            row.append(",\"serviceStateError\":\"").append(e.getClass().getSimpleName()).append('"');
        }
        if (ss != null) {
            row.append(",\"state\":").append(ss.getState()).append(",\"domains\":[");
            boolean first = true;
            for (NetworkRegistrationInfo n : ss.getNetworkRegistrationInfoList()) {
                if (n.getTransportType() != 1) continue;
                CellIdentity c = n.getCellIdentity();
                row.append(first ? "" : ",").append("{\"domain\":").append(n.getDomain()).append(",\"tech\":").append(n.getAccessNetworkTechnology())
                    .append(",\"registered\":").append(n.isRegistered()).append(",\"cell\":\"").append(c == null ? "null" : c.getClass().getSimpleName()).append("\"}");
                first = false;
            }
            row.append(']');
        }
        try {
            List<CellInfo> all = tm.getAllCellInfo();
            row.append(",\"cellInfo\":[");
            if (all != null) for (int i = 0; i < all.size(); i++) {
                CellInfo c = all.get(i);
                row.append(i == 0 ? "\"" : ",\"").append(c.getClass().getSimpleName().replace("CellInfo", "")).append(c.isRegistered() ? "*" : "").append('"');
            }
            row.append(']');
        } catch (RuntimeException e) {
            row.append(",\"cellInfoError\":\"").append(e.getClass().getSimpleName()).append('"');
        }
        String s = row.toString();
        if (s.equals(lastProbe[slot])) return;
        lastProbe[slot] = s;
        log.write(s + ",\"elapsedMs\":" + nowMs + "}\n");
    }

    /** The only registered GSM cell of the cell info list (null when there is none or more than one). */
    private static CellIdentityGsm fromCellInfo(TelephonyManager tm) {
        List<CellInfo> all = tm.getAllCellInfo();
        if (all == null) return null;
        CellIdentityGsm found = null;
        for (CellInfo c : all) if (c instanceof CellInfoGsm && c.isRegistered()) {
            if (found != null) return null;
            found = ((CellInfoGsm) c).getCellIdentity();
        }
        return found;
    }

    /** The CS (voice) registration of this SIM is on GSM / GPRS / EDGE. */
    private static boolean csGsm(TelephonyManager tm) {
        ServiceState ss = Build.VERSION.SDK_INT >= 33 ? tm.getServiceState(2) : tm.getServiceState();
        if (ss == null) return false;
        for (NetworkRegistrationInfo n : ss.getNetworkRegistrationInfoList()) {
            if (n.getTransportType() != 1 || n.getDomain() != NetworkRegistrationInfo.DOMAIN_CS) continue;
            int t = n.getAccessNetworkTechnology();
            return t == TelephonyManager.NETWORK_TYPE_GSM || t == TelephonyManager.NETWORK_TYPE_GPRS || t == TelephonyManager.NETWORK_TYPE_EDGE;
        }
        return false;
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
            if (!ok(id.getArfcn()) || gi.getArfcn() == id.getArfcn() && gi.getBsic() == id.getBsic()) return g.getCellSignalStrength();
        }
        return null;
    }

    private static boolean ok(int v) {
        return v != Integer.MAX_VALUE && v > -200;
    }
}
