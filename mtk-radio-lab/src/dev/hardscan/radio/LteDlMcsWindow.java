package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;

final class LteDlMcsWindow {
    private static final long MAX_WINDOW_BYTES = 4096;

    private final Writer output;
    private long firstOffset, sampleOffset;
    private int sample = -1;
    private int count, sum;
    long exported;

    LteDlMcsWindow(Writer output) {
        this.output = output;
    }

    boolean accept(String key, int value, long offset, long timeMs, long elapsedMs, int part, boolean live)
            throws IOException {
        switch (key) {
            case "mcs":
                if (sample >= 0 || (count > 0 && offset - firstOffset > MAX_WINDOW_BYTES)) reset();
                sample = value >= 0 && value <= 31 ? value : -1;
                sampleOffset = offset;
                if (sample < 0) reset();
                break;
            case "temp_total_dl_mcs":
                acceptTotal(value, offset);
                break;
            case "lte_dl_mcs":
                boolean complete = count > 0 && sample < 0 && offset - firstOffset <= MAX_WINDOW_BYTES;
                boolean matches = complete && sum / count == value;
                if (complete) write(value, offset, timeMs, elapsedMs, part, live);
                reset();
                return matches;
            default:
                reset();
        }
        return false;
    }

    private void acceptTotal(int total, long offset) {
        if (sample < 0 || offset != sampleOffset) {
            reset();
            return;
        }
        if (count > 0 && total == sum + sample) {
            count++;
            sum = total;
        } else if (total == sample) {
            firstOffset = offset;
            count = 1;
            sum = total;
        } else {
            reset();
        }
        sample = -1;
    }

    private void write(int reported, long offset, long timeMs, long elapsedMs, int part, boolean live)
            throws IOException {
        int floorMean = sum / count;
        output.write((live
            ? "{\"source\":\"mtk.live.lte_dl_mcs_window\",\"timeMs\":" + timeMs + ",\"receivedElapsedMs\":" + elapsedMs
            : "{\"source\":\"nsg.dmf.lte_dl_mcs_window\"") +
            ",\"part\":" + part + ",\"byteOffset\":" + offset + ",\"firstByteOffset\":" + firstOffset +
            ",\"sampleCount\":" + count + ",\"sampleSum\":" + sum + ",\"floorMean\":" + floorMean +
            ",\"lteDlMcsRaw\":" + reported + ",\"meanMatches\":" + (floorMean == reported) + "}\n");
        exported++;
    }

    void reset() {
        sample = -1;
        count = 0;
        sum = 0;
    }
}
