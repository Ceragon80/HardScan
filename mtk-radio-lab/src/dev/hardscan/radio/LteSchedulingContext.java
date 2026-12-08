package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayDeque;

final class LteSchedulingContext {
    private static final int NEIGHBORS = 4;
    private final Writer output;
    private final ArrayDeque<Record> pending = new ArrayDeque<>(NEIGHBORS + 1);
    private int remainingAfterAnchor;
    long exported;

    LteSchedulingContext(Writer output) {
        this.output = output;
    }

    void accept(String key, int value, long offset, long timeMs, int part, boolean live) throws IOException {
        boolean anchor = key.equals("mcs") || key.equals("lte_dl_mcs") ||
            key.equals("dl_mcs") || key.equals("ul_grant") ||
            key.equals("carrier_index") || key.equals("crc_result") || key.equals("fail_cnt") ||
            key.equals("pwr_lte") || key.equals("power") || key.startsWith("cqi_codeword_");
        Record record = new Record(key, value, offset, timeMs, part, live, anchor);
        if (anchor) {
            for (Record prior : pending) prior.selected = true;
            remainingAfterAnchor = NEIGHBORS;
        } else if (remainingAfterAnchor > 0) {
            record.selected = true;
            remainingAfterAnchor--;
        }
        pending.addLast(record);
        if (pending.size() > NEIGHBORS) write(pending.removeFirst());
    }

    void boundary() throws IOException {
        while (!pending.isEmpty()) write(pending.removeFirst());
        remainingAfterAnchor = 0;
    }

    private void write(Record record) throws IOException {
        if (!record.selected) return;
        output.write((record.live ? "{\"timeMs\":" + record.timeMs + ",\"source\":\"mtk.live.lte_scheduling" :
            "{\"source\":\"nsg.dmf.lte_scheduling") + "\",\"part\":" + record.part +
            ",\"byteOffset\":" + record.offset + ",\"anchor\":" + record.anchor +
            ",\"fieldName\":\"" + record.key + "\",\"rawValue\":" + record.value + "}\n");
        exported++;
    }

    private static final class Record {
        final String key;
        final int value, part;
        final long offset, timeMs;
        final boolean live, anchor;
        boolean selected;

        Record(String key, int value, long offset, long timeMs, int part, boolean live, boolean anchor) {
            this.key = key;
            this.value = value;
            this.offset = offset;
            this.timeMs = timeMs;
            this.part = part;
            this.live = live;
            this.anchor = anchor;
            selected = anchor;
        }
    }
}
