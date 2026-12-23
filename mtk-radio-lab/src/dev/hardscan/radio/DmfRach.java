package dev.hardscan.radio;

import java.util.Locale;

/**
 * RACH attempts of the modem's DMF text: reason, result and attempt number, codes as in ICD 0x7582 / 0x7581.
 * Checked on live-1797966872748: results 2,2,0 against UE report R9 "3, contention" and 1,1,1,0 against "4, none".
 * The ps_id text near a record is not proof of its SIM (8 of 343 records carried the idle SIM), so a procedure is
 * shown only for the SIM whose RRC state allows an access and which its ps_id records support.
 */
final class DmfRach {
    static final String[] REASON = {"Connection Request", "RLF", "UL Data", "PDCCH Order", "Handover"};
    static final String[] RESULT = {"Success", "Failure at MSG2", "CR timer expired", "CR failure", "Aborted"};
    private static final long GAP_MS = 1000;

    static final class Shown {
        final int reason, result, tries;
        final long at;
        final String clock;
        Shown(int reason, int result, int tries, long at, String clock) {
            this.reason = reason; this.result = result; this.tries = tries; this.at = at; this.clock = clock;
        }
    }

    private final Shown[] shown = new Shown[2];
    private final int[] votes = new int[2];
    private int reason = -1, result = -1, runReason = -1, runTries;
    private int reasonPs = -1, resultPs = -1;
    private long runAt;
    /** Last attempt whose SIM the text left open. */
    private Shown open;

    /** The EM frame came at most 603 ms after its attempt in six captures. */
    void resolve(int slot, int reason, long now) {
        Shown a = open;
        if (a == null || a.reason != reason || now - a.at > 1000 || a.at - now > 150) return;
        open = null;
        if (shown[slot] == null || shown[slot].at < a.at) shown[slot] = a;
    }

    Shown shown(int slot, long since) { return shown[slot] != null && shown[slot].at >= since ? shown[slot] : null; }

    /** ps: 0 = SIM1, 1 = SIM2, −1 = not known; rrc: last RRC state of each SIM, −1 = not seen. */
    void accept(String field, int value, int ps, long now, int[] rrc, StringBuilder journal) {
        switch (field) {
            case "rach_reason_temp_lte":
                reason = value >= 0 && value < REASON.length ? value : -1; reasonPs = ps; result = -1; return;
            case "rach_result":
                result = value >= 0 && value < RESULT.length ? value : -1; resultPs = ps; return;
            case "rach_attempt_counter": break;
            default: return;
        }
        if (reason < 0 || result < 0 || value < 1 || value > 1000) { result = -1; return; }
        if (reason != runReason || value != runTries + 1 || now - runAt > GAP_MS) votes[0] = votes[1] = 0;
        runReason = reason; runTries = value; runAt = now;
        vote(reasonPs); vote(resultPs); vote(ps);
        int slot = slot(rrc);
        Shown attempt = new Shown(reason, result, value, now,
            new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new java.util.Date()));
        if (slot >= 0) shown[slot] = attempt;
        open = slot >= 0 ? null : attempt;
        journal.append("{\"source\":\"%SRC%.lte_rach_attempt\"");
        if (slot >= 0) journal.append(",\"sim\":").append(slot + 1);
        journal.append(",\"elapsedMs\":").append(now).append(",\"reasonCode\":").append(reason)
            .append(",\"resultCode\":").append(result).append(",\"preambleTxCount\":").append(value).append("}\n");
        result = -1;
        reasonPs = -1;
    }

    private void vote(int ps) { if (ps == 0 || ps == 1) votes[ps]++; }

    private int slot(int[] rrc) {
        for (int s = 0; s < 2; s++) {
            int other = 1 - s;
            // Connection request while connecting; every other reason while connected.
            if (!allows(rrc[s])) continue;
            if (allows(rrc[other])) { if (votes[s] > 0 && votes[other] == 0) return s; }
            else if (rrc[other] >= 0 || votes[s] > votes[other]) return s;
        }
        return -1;
    }

    private boolean allows(int state) { return state == (runReason == 0 ? 3 : 4); }
}
