package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.regex.Pattern;

final class LteUplinkReport {
    private static final String[] FIELDS = {
        "ul_bler", "dl_bler", "ul_grant", "dl_mcs", "rsrp_gap",
        "ip_sdap_dl_tput", "ip_sdap_ul_tput", "l1_dl_tput", "l1_ul_tput"
    };
    private static final Pattern NAMED_CANDIDATE = Pattern.compile(
        "(?:lte_)?(?:ul_(?:mcs|prb|num_rbs|rb_count)|(?:mcs|prb)_ul|pusch_(?:mcs|prb|num_rbs|rb_count))"
    );

    private final Writer output;
    private final int[] values = new int[FIELDS.length];
    private int position;
    private long firstOffset;

    LteUplinkReport(Writer output) {
        this.output = output;
    }

    void reset() {
        position = 0;
    }

    void accept(String key, int value, long offset, long timeMs, int part, boolean live)
        throws IOException {
        if (!key.equals(FIELDS[position])) reset();
        if (key.equals(FIELDS[position])) {
            if (position == 0) firstOffset = offset;
            values[position++] = value;
            if (position == FIELDS.length) {
                output.write(record(live, timeMs, part, offset, "lte_ul_report") +
                    ",\"firstByteOffset\":" + firstOffset +
                    ",\"ulBlerCode\":" + values[0] + ",\"ulGrantRaw\":" + values[2] +
                    ",\"ipSdapUlRaw\":" + values[6] + ",\"l1UlRaw\":" + values[8] + "}\n");
                reset();
            }
        }
        // Send explicitly named candidates to the journal for validation before assigning units.
        if (NAMED_CANDIDATE.matcher(key).matches()) {
            output.write(record(live, timeMs, part, offset, "lte_ul_candidate") +
                ",\"field\":\"" + key + "\",\"rawValue\":" + value + "}\n");
        }
    }

    private static String record(boolean live, long timeMs, int part, long offset, String type) {
        return (live ? "{\"timeMs\":" + timeMs + ",\"source\":\"mtk.live." : "{\"source\":\"nsg.dmf.") +
            type + "\",\"part\":" + part + ",\"byteOffset\":" + offset;
    }
}
