package dev.hardscan.radio;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.telephony.CellIdentityLte;
import android.telephony.CellInfo;
import android.telephony.CellInfoLte;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import java.util.List;

final class AndroidLteBandwidth {
    private static final long REFRESH_MS = 2000;
    private static final long MAX_AGE_MS = 10000;

    private final Context context;
    private ServingCellHistory.Identity lastPrimary;
    private long nextRefreshMs;
    private Sample last;

    static final class Sample {
        final int earfcn, pci, bandwidthKHz;
        final long measurementElapsedMs;

        Sample(int earfcn, int pci, int bandwidthKHz, long measurementElapsedMs) {
            this.earfcn = earfcn;
            this.pci = pci;
            this.bandwidthKHz = bandwidthKHz;
            this.measurementElapsedMs = measurementElapsedMs;
        }
    }

    AndroidLteBandwidth(Context context) {
        this.context = context;
    }

    Sample get(ServingCellHistory.Identity primary, long elapsedMs) {
        if (primary == null) {
            lastPrimary = null;
            last = null;
            return null;
        }
        if (lastPrimary != primary || elapsedMs >= nextRefreshMs) {
            lastPrimary = primary;
            nextRefreshMs = elapsedMs + REFRESH_MS;
            last = query(primary, elapsedMs);
        }
        return last != null && fresh(last.measurementElapsedMs, elapsedMs) ? last : null;
    }

    private Sample query(ServingCellHistory.Identity primary, long elapsedMs) {
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            return null;
        try {
            TelephonyManager manager = context.getSystemService(TelephonyManager.class);
            int sub = SubscriptionManager.getDefaultDataSubscriptionId();
            if (manager == null || !SubscriptionManager.isValidSubscriptionId(sub)) return null;
            List<CellInfo> cells = manager.createForSubscriptionId(sub).getAllCellInfo();
            if (cells == null) return null;
            Sample match = null;
            for (CellInfo info : cells) {
                if (!(info instanceof CellInfoLte) || !info.isRegistered() ||
                    !fresh(info.getTimestampMillis(), elapsedMs)) continue;
                CellIdentityLte id = ((CellInfoLte) info).getCellIdentity();
                int width = id.getBandwidth();
                if (id.getEarfcn() != primary.earfcn || id.getPci() != primary.pci ||
                    width == CellInfo.UNAVAILABLE || width <= 0) continue;
                if (match != null && match.bandwidthKHz != width) return null;
                if (match == null || match.measurementElapsedMs < info.getTimestampMillis())
                    match = new Sample(primary.earfcn, primary.pci, width, info.getTimestampMillis());
            }
            return match;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private static boolean fresh(long measurementElapsedMs, long elapsedMs) {
        return measurementElapsedMs > 0 && measurementElapsedMs <= elapsedMs &&
            elapsedMs - measurementElapsedMs <= MAX_AGE_MS;
    }
}
