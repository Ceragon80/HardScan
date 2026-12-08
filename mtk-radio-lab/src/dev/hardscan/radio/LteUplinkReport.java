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

    static final class Sample {
        final int blerCode, grantRaw, ipSdapRaw, l1Raw;

        Sample(int blerCode, int grantRaw, int ipSdapRaw, int l1Raw) {
            this.blerCode = blerCode;
            this.grantRaw = grantRaw;
            this.ipSdapRaw = ipSdapRaw;
            this.l1Raw = l1Raw;
        }
    }

    LteUplinkReport(Writer output) {
        this.output = output;
    }

    void reset() {
        position = 0;
    }

    Sample accept(String key, int value, long offset, long timeMs, long elapsedMs, int part, boolean live)
        throws IOException {
        if (!key.equals(FIELDS[position])) reset();
        if (key.equals(FIELDS[position])) {
            if (position == 0) firstOffset = offset;
            values[position++] = value;
            if (position == FIELDS.length) {
                output.write(record(live, timeMs, part, offset, "lte_ul_report") +
                    (live ? ",\"receivedElapsedMs\":" + elapsedMs : "") +
                    ",\"firstByteOffset\":" + firstOffset +
                    ",\"ulBlerCode\":" + values[0] + ",\"ulGrantRaw\":" + values[2] +
                    ",\"ipSdapUlRaw\":" + values[6] + ",\"l1UlRaw\":" + values[8] +
                    ",\"dlBlerCode\":" + values[1] + ",\"dlMcsRaw\":" + values[3] +
                    ",\"rsrpGapRaw\":" + values[4] + ",\"ipSdapDlRaw\":" + values[5] +
                    ",\"l1DlRaw\":" + values[7] + "}\n");
                Sample sample = new Sample(values[0], values[2], values[6], values[8]);
                reset();
                return sample;
            }
        }
        // Send explicitly named candidates to the journal for validation before assigning units.
        if (NAMED_CANDIDATE.matcher(key).matches()) {
            output.write(record(live, timeMs, part, offset, "lte_ul_candidate") +
                ",\"field\":\"" + key + "\",\"rawValue\":" + value + "}\n");
        }
        return null;
    }

    private static String record(boolean live, long timeMs, int part, long offset, String type) {
        return (live ? "{\"timeMs\":" + timeMs + ",\"source\":\"mtk.live." : "{\"source\":\"nsg.dmf.") +
            type + "\",\"part\":" + part + ",\"byteOffset\":" + offset;
    }
}
