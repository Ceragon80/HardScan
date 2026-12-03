package dev.hardscan.radio;

import android.os.SystemClock;
import android.telephony.SubscriptionManager;
import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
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
    private Map<Integer, ServingCellHistory.Identity> requestedSecondary = Collections.emptyMap();
    private Map<Integer, ServingCellHistory.Identity> lastSecondaryIdentities = Collections.emptyMap();
    private final Map<Integer, Sample> lastSecondaryWidths = new TreeMap<>();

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

    Sample update(ServingCellHistory.Identity primary, boolean needBandwidth,
                  Map<Integer, ServingCellHistory.Identity> secondary, Writer log)
            throws IOException, InterruptedException {
        long now = SystemClock.elapsedRealtime();
        int sub = SubscriptionManager.getDefaultDataSubscriptionId();
        boolean sameCell = primary == requestedPrimary && sub == requestedSub;
        if (!sameCell || now - lastQueryAt > MAX_AGE_MS) clearSamples();

        if (pending != null && pending.isDone()) {
            try {
                Snapshot snapshot = pending.get();
                if (sameCell && now - requestedAt <= MAX_AGE_MS) {
                    JSONObject registry = snapshot.registry;
                    boolean available = registry != null && registry.optInt("exit", -1) == 0;
                    JSONArray cells = available ? registry.optJSONArray("carriers") : null;
                    int lines = registry == null ? 0 : registry.optInt("configLines");
                    last = needBandwidth ? match(cells, snapshot.slot, primary, "PrimaryServing") : null;
                    lastQueryAt = requestedAt;
                    String unavailable = snapshot.slot < 0 ? "no_data_slot" :
                        !available ? "registry_unavailable" : null;
                    if (needBandwidth)
                        write(log, unavailable != null ? unavailable :
                            last == null ? "no_unique_primary_width" : "matched", snapshot.slot, lines, last);
                    saveSecondary(cells, snapshot.slot, lines, unavailable, secondary, log);
                }
            } catch (ExecutionException unavailable) {
                if (sameCell) {
                    clearSamples();
                    if (needBandwidth) write(log, "registry_unavailable", -1, 0, null);
                    saveSecondary(null, -1, 0, "registry_unavailable", secondary, log);
                }
            } finally {
                pending = null;
            }
        }
        Sample current = last;
        if ((needBandwidth || !secondary.isEmpty()) && primary != null &&
                SubscriptionManager.isValidSubscriptionId(sub) && pending == null &&
                (!sameCell || now >= nextRefresh)) {
            requestedPrimary = primary;
            requestedSecondary = secondary;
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

    private void clearSamples() {
        last = null;
        lastSecondaryWidths.clear();
    }

    private void saveSecondary(JSONArray cells, int slot, int lines, String unavailable,
                               Map<Integer, ServingCellHistory.Identity> current, Writer log) throws IOException {
        lastSecondaryWidths.clear();
        lastSecondaryIdentities = requestedSecondary;
        if (requestedSecondary.isEmpty()) return;
        Map<Integer, Sample> matches = matchSecondary(cells, slot, requestedPrimary, current);
        if (unavailable == null && !hasPrimary(cells, slot, requestedPrimary))
            unavailable = "primary_not_matched";
        for (Map.Entry<Integer, ServingCellHistory.Identity> item : requestedSecondary.entrySet()) {
            int index = item.getKey();
            ServingCellHistory.Identity carrier = item.getValue();
            if (current.get(index) != carrier) continue;
            Sample sample = matches.get(index);
            if (sample != null) lastSecondaryWidths.put(index, sample);
            String status = unavailable != null ? unavailable :
                sample == null ? "no_unique_secondary_width" : "matched";
            log.write("{\"source\":\"android.live.lte_secondary_channel_config\",\"timeMs\":" +
                System.currentTimeMillis() + ",\"queryElapsedMs\":" + requestedAt + ",\"slot\":" + slot +
                ",\"servindex\":" + index + ",\"earfcn\":" + carrier.earfcn + ",\"pci\":" + carrier.pci +
                ",\"primaryEarfcn\":" + requestedPrimary.earfcn + ",\"primaryPci\":" + requestedPrimary.pci +
                ",\"status\":\"" + status + "\",\"configLines\":" + lines +
                ",\"dlBandwidthKHz\":" + jsonWidth(sample == null ? 0 : sample.downlinkKHz) +
                ",\"ulBandwidthKHz\":" + jsonWidth(sample == null ? 0 : sample.uplinkKHz) + "}\n");
        }
    }

    String secondarySummary(Map<Integer, ServingCellHistory.Identity> current) {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<Integer, Sample> item : lastSecondaryWidths.entrySet()) {
            int index = item.getKey();
            if (current.get(index) != lastSecondaryIdentities.get(index)) continue;
            Sample sample = item.getValue();
            text.append("\nSCC ").append(index).append(" · полоса Android DL / UL ")
                .append(mhz(sample.downlinkKHz)).append(" / ").append(mhz(sample.uplinkKHz));
        }
        return text.toString();
    }

    static Map<Integer, Sample> matchSecondary(JSONArray cells, int slot, ServingCellHistory.Identity primary,
                                               Map<Integer, ServingCellHistory.Identity> secondary) {
        Map<Integer, Sample> widths = new TreeMap<>();
        if (!hasPrimary(cells, slot, primary)) return widths;
        for (Map.Entry<Integer, ServingCellHistory.Identity> entry : secondary.entrySet()) {
            ServingCellHistory.Identity carrier = entry.getValue();
            int matchingIndices = 0;
            for (ServingCellHistory.Identity other : secondary.values())
                if (sameChannel(carrier, other)) matchingIndices++;
            if (matchingIndices != 1 || sameChannel(carrier, primary)) continue;
            Sample sample = match(cells, slot, carrier, "SecondaryServing");
            if (sample != null) widths.put(entry.getKey(), sample);
        }
        return widths;
    }

    private static boolean sameChannel(ServingCellHistory.Identity a, ServingCellHistory.Identity b) {
        return b != null && a.earfcn == b.earfcn && a.pci == b.pci;
    }

    private static boolean hasPrimary(JSONArray cells, int slot, ServingCellHistory.Identity primary) {
        if (cells == null || slot < 0 || primary == null) return false;
        boolean found = false;
        for (int i = 0; i < cells.length(); i++) {
            JSONObject cell = cells.optJSONObject(i);
            if (isLteRole(cell, slot, "PrimaryServing")) {
                if (!isChannel(cell, primary)) return false;
                found = true;
            }
        }
        return found;
    }

    private static Sample match(JSONArray carriers, int slot, ServingCellHistory.Identity carrier, String role) {
        if (carriers == null || slot < 0 || carrier == null) return null;
        Sample found = null;
        for (int i = 0; i < carriers.length(); i++) {
            JSONObject cell = carriers.optJSONObject(i);
            if (!isLteRole(cell, slot, role) || !isChannel(cell, carrier)) continue;
            int dl = width(cell.optInt("mCellBandwidthDownlinkKhz", 0));
            int ul = width(cell.optInt("mCellBandwidthUplinkKhz", 0));
            if (dl == 0 && ul == 0) continue;
            if (found != null && (found.downlinkKHz != dl || found.uplinkKHz != ul)) return null;
            found = new Sample(dl, ul);
        }
        return found;
    }

    private static boolean isLteRole(JSONObject cell, int slot, String role) {
        return cell != null && cell.optInt("slot", -1) == slot &&
            cell.optString("mConnectionStatus").equals(role) && cell.optString("mNetworkType").equals("LTE");
    }

    private static boolean isChannel(JSONObject cell, ServingCellHistory.Identity carrier) {
        return cell.optInt("mDownlinkChannelNumber", -1) == carrier.earfcn &&
            cell.optInt("mPhysicalCellId", -1) == carrier.pci;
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

    private static String mhz(int khz) {
        return khz == 0 ? "—" : BigDecimal.valueOf(khz, 3).stripTrailingZeros().toPlainString() + " МГц";
    }

    @Override public void close() {
        worker.shutdownNow();
    }
}
