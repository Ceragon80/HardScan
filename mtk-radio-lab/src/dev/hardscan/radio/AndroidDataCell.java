package dev.hardscan.radio;

import android.content.Context;
import android.os.Build;
import android.telephony.CellIdentity;
import android.telephony.CellIdentityLte;
import android.telephony.NetworkRegistrationInfo;
import android.telephony.ServiceState;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import java.io.IOException;
import java.io.Writer;
import java.util.StringJoiner;
import org.json.JSONException;
import org.json.JSONObject;

final class AndroidDataCell {
    private static final long REFRESH_MS = 2000;
    private long nextRefreshMs;
    private final TelephonyManager telephony;
    private final DataCellHistory history = new DataCellHistory();
    private int subscription = -1;
    /** EARFCN and PCI of the data SIM, −1 out of LTE. */
    volatile int[] lte = {-1, -1};
    private String summary = "";

    AndroidDataCell(Context context) {
        this.telephony = (TelephonyManager) context.getSystemService(TelephonyManager.class);
    }

    String update(long j, Writer writer) throws IOException {
        this.history.start(j);
        int defaultDataSubscriptionId = SubscriptionManager.getDefaultDataSubscriptionId();
        if (defaultDataSubscriptionId == this.subscription && j < this.nextRefreshMs) {
            return this.summary;
        }
        this.subscription = defaultDataSubscriptionId;
        this.nextRefreshMs = REFRESH_MS + j;
        int slotIndex = SubscriptionManager.isValidSubscriptionId(defaultDataSubscriptionId) ? SubscriptionManager.getSlotIndex(defaultDataSubscriptionId) : -1;
        CellIdentityLte cellIdentityLteQuery = slotIndex < 0 ? null : query(defaultDataSubscriptionId);
        if (SubscriptionManager.getDefaultDataSubscriptionId() != defaultDataSubscriptionId) {
            this.nextRefreshMs = j;
            this.summary = "";
            return this.summary;
        }
        this.lte = cellIdentityLteQuery == null ? new int[]{-1, -1} : new int[]{cellIdentityLteQuery.getEarfcn(), cellIdentityLteQuery.getPci()};
        String str = slotIndex < 0 ? "no_data_slot" : cellIdentityLteQuery == null ? "lte_cell_unavailable" : "matched";
        this.summary = "SIM для данных · Android   " + (slotIndex < 0 ? "—" : "SIM " + (slotIndex + 1)) + "\n" + (cellIdentityLteQuery == null ? "Параметры LTE-соты пока недоступны" : describe(cellIdentityLteQuery)) + "\n\n";
        if (cellIdentityLteQuery != null) {
            this.history.observe(j, defaultDataSubscriptionId, slotIndex, cellIdentityLteQuery.getEarfcn(), cellIdentityLteQuery.getPci(), available(cellIdentityLteQuery.getCi()) ? Integer.valueOf(cellIdentityLteQuery.getCi()) : null);
        }
        write(writer, j, defaultDataSubscriptionId, slotIndex, str, cellIdentityLteQuery);
        return this.summary;
    }

    String historySummary() {
        return this.history.display();
    }

    private CellIdentityLte query(int i) {
        ServiceState serviceState;
        if (this.telephony == null) {
            return null;
        }
        try {
            TelephonyManager telephonyManagerCreateForSubscriptionId = this.telephony.createForSubscriptionId(i);
            if (Build.VERSION.SDK_INT >= 33) {
                serviceState = telephonyManagerCreateForSubscriptionId.getServiceState(2);
            } else {
                serviceState = telephonyManagerCreateForSubscriptionId.getServiceState();
            }
            if (serviceState == null) {
                return null;
            }
            for (NetworkRegistrationInfo networkRegistrationInfo : serviceState.getNetworkRegistrationInfoList()) {
                if (networkRegistrationInfo.getTransportType() == 1 && (networkRegistrationInfo.getDomain() & 2) != 0) {
                    CellIdentity cellIdentity = (Build.VERSION.SDK_INT >= 34 ? networkRegistrationInfo.isNetworkRegistered() : networkRegistrationInfo.isRegistered()) ? networkRegistrationInfo.getCellIdentity() : null;
                    if (cellIdentity instanceof CellIdentityLte) {
                        CellIdentityLte cellIdentityLte = (CellIdentityLte) cellIdentity;
                        if (available(cellIdentityLte.getEarfcn()) && available(cellIdentityLte.getPci())) {
                            return cellIdentityLte;
                        }
                    }
                }
            }
            return null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String describe(CellIdentityLte cellIdentityLte) {
        StringJoiner stringJoiner = new StringJoiner(" / ");
        for (int i : cellIdentityLte.getBands()) {
            stringJoiner.add("B" + i);
        }
        String str = "LTE" + (stringJoiner.length() == 0 ? "" : " " + stringJoiner) + " · EARFCN " + cellIdentityLte.getEarfcn() + " · PCI " + cellIdentityLte.getPci();
        int bandwidth = cellIdentityLte.getBandwidth();
        if (available(bandwidth) && bandwidth > 0) {
            str = str + " · DL " + (bandwidth / 1000.0d) + " МГц";
        }
        if (available(cellIdentityLte.getCi())) {
            str = str + "\nECI " + cellIdentityLte.getCi();
        }
        return available(cellIdentityLte.getTac()) ? str + " · TAC " + cellIdentityLte.getTac() : str;
    }

    private static void write(Writer writer, long j, int i, int i2, String str, CellIdentityLte cellIdentityLte) throws IOException {
        try {
            JSONObject jSONObjectPut = new JSONObject().put("source", "android.live.data_sim").put("timeMs", System.currentTimeMillis()).put("elapsedMs", j).put("subId", i).put("slot", i2).put("status", str);
            if (cellIdentityLte != null) {
                jSONObjectPut.put("earfcn", cellIdentityLte.getEarfcn()).put("pci", cellIdentityLte.getPci()).put("mcc", cellIdentityLte.getMccString()).put("mnc", cellIdentityLte.getMncString());
                if (available(cellIdentityLte.getCi())) {
                    jSONObjectPut.put("eci", cellIdentityLte.getCi());
                }
                if (available(cellIdentityLte.getTac())) {
                    jSONObjectPut.put("tac", cellIdentityLte.getTac());
                }
                if (available(cellIdentityLte.getBandwidth()) && cellIdentityLte.getBandwidth() > 0) {
                    jSONObjectPut.put("dlBandwidthKHz", cellIdentityLte.getBandwidth());
                }
            }
            writer.write(jSONObjectPut.toString() + "\n");
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    private static boolean available(int i) {
        return i >= 0 && i != Integer.MAX_VALUE;
    }
}
