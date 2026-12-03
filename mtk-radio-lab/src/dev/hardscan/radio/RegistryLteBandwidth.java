package dev.hardscan.radio;

import android.os.SystemClock;
import android.telephony.SubscriptionManager;
import java.io.IOException;
import java.io.Writer;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.json.JSONArray;
import org.json.JSONObject;

final class RegistryLteBandwidth implements AutoCloseable {
    private static final long REFRESH_MS = 3000;
    private static final long MAX_AGE_MS = 5000;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Future<Snapshot> pending;
    private ServingCellHistory.Identity requestedPrimary;
    private int requestedSub;
    private long requestedAt, nextRefresh, lastQueryAt;
    private Sample last;

    private static final class Snapshot {
        final int slot;
        final JSONObject registry;

        Snapshot(int slot, JSONObject registry) {
            this.slot = slot;
            this.registry = registry;
        }
    }

    static final class Sample {
        final int downlinkKHz, uplinkKHz;

        Sample(int downlinkKHz, int uplinkKHz) {
            this.downlinkKHz = downlinkKHz;
            this.uplinkKHz = uplinkKHz;
        }
    }

    Sample update(ServingCellHistory.Identity primary, boolean needBandwidth, Writer log)
            throws IOException, InterruptedException {
        long now = SystemClock.elapsedRealtime();
        int sub = SubscriptionManager.getDefaultDataSubscriptionId();
        boolean sameCell = primary == requestedPrimary && sub == requestedSub;
        if (!sameCell || now - lastQueryAt > MAX_AGE_MS) last = null;

        if (pending != null && pending.isDone()) {
            try {
                Snapshot snapshot = pending.get();
                if (needBandwidth && sameCell && now - requestedAt <= MAX_AGE_MS) {
                    JSONObject registry = snapshot.registry;
                    boolean available = registry != null && registry.optInt("exit", -1) == 0;
                    last = available ? match(registry.optJSONArray("carriers"), snapshot.slot, primary) : null;
                    lastQueryAt = requestedAt;
                    String status = snapshot.slot < 0 ? "no_data_slot" :
                        !available ? "registry_unavailable" : last == null ? "no_unique_primary_width" : "matched";
                    write(log, status, snapshot.slot, registry == null ? 0 : registry.optInt("configLines"), last);
                }
            } catch (ExecutionException unavailable) {
                if (needBandwidth && sameCell) {
                    last = null;
                    write(log, "registry_unavailable", -1, 0, null);
                }
            } finally {
                pending = null;
            }
        }
        Sample current = last;
        if (needBandwidth && primary != null && SubscriptionManager.isValidSubscriptionId(sub) && pending == null &&
                (!sameCell || now >= nextRefresh)) {
            requestedPrimary = primary;
            requestedSub = sub;
            requestedAt = now;
            nextRefresh = now + REFRESH_MS;
            pending = worker.submit(() -> {
                int slot = SubscriptionManager.getSlotIndex(sub);
                return new Snapshot(slot, slot < 0 ? null : RootRadio.snapshot(false));
            });
        }
        return needBandwidth ? current : null;
    }

    static Sample match(JSONArray carriers, int slot, ServingCellHistory.Identity primary) {
        if (carriers == null || slot < 0 || primary == null) return null;
        Sample found = null;
        for (int i = 0; i < carriers.length(); i++) {
            JSONObject cell = carriers.optJSONObject(i);
            if (cell == null || cell.optInt("slot", -1) != slot ||
                !cell.optString("mConnectionStatus").equals("PrimaryServing") ||
                !cell.optString("mNetworkType").equals("LTE") ||
                cell.optInt("mDownlinkChannelNumber", -1) != primary.earfcn ||
                cell.optInt("mPhysicalCellId", -1) != primary.pci) continue;
            int dl = width(cell.optInt("mCellBandwidthDownlinkKhz", 0));
            int ul = width(cell.optInt("mCellBandwidthUplinkKhz", 0));
            if (dl == 0 && ul == 0) continue;
            if (found != null && (found.downlinkKHz != dl || found.uplinkKHz != ul)) return null;
            found = new Sample(dl, ul);
        }
        return found;
    }

    private static int width(int khz) {
        switch (khz) {
            case 1400: case 3000: case 5000: case 10000: case 15000: case 20000:
                return khz;
            default:
                return 0;
        }
    }

    private void write(Writer log, String status, int slot, int lines, Sample sample) throws IOException {
        log.write("{\"source\":\"android.live.lte_channel_config\",\"timeMs\":" + System.currentTimeMillis() +
            ",\"queryElapsedMs\":" + requestedAt + ",\"slot\":" + slot +
            ",\"earfcn\":" + requestedPrimary.earfcn + ",\"pci\":" + requestedPrimary.pci +
            ",\"status\":\"" + status + "\",\"configLines\":" + lines +
            ",\"dlBandwidthKHz\":" + jsonWidth(sample == null ? 0 : sample.downlinkKHz) +
            ",\"ulBandwidthKHz\":" + jsonWidth(sample == null ? 0 : sample.uplinkKHz) + "}\n");
    }

    private static String jsonWidth(int width) {
        return width == 0 ? "null" : Integer.toString(width);
    }

    @Override public void close() {
        worker.shutdownNow();
    }
}
