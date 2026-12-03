package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.Arrays;

/** Counts verified short NSG envelopes and byte signatures from diagnostic captures. */
final class ShortEnvelopeProbe {
    private static final int RING_MASK = 511;
    private static final long NO_CANDIDATE = -1;
    private static final int[] CANDIDATE_04AD_HEADER = {
        0, 0xf8, 0xf8, 0xad, 4, 0xc3, 2, 0x3b, 2, 0x4c, 0xb1, 0x14
    };
    private static final int CANDIDATE_04AD_NSG_PAYLOAD_BYTES = 47;
    private final byte[] window = new byte[RING_MASK + 1];
    private final long[] pending = new long[RING_MASK + 1];
    private long position;
    private long shortEnvelopes, lePairs, bePairs, leAtCandidateOffset, beAtCandidateOffset;
    private long leElsewhereInPayload, beElsewhereInPayload;
    private long candidate04adHeaders, candidate04adShortFrames;
    private long lastIntervalPosition, lastIntervalHeaders;
    private long intervalStartNs = System.nanoTime();

    ShortEnvelopeProbe() {
        Arrays.fill(pending, NO_CANDIDATE);
    }

    void accept(int value) {
        long end = position++;
        int slot = (int) end & RING_MASK;
        window[slot] = (byte) value;

        if (end > 0) {
            int previous = get(end - 1);
            if (previous == 0x14 && value == 0x70) lePairs++;
            if (previous == 0x70 && value == 0x14) bePairs++;
            if (previous == 0xb1 && value == 0x14 && end >= CANDIDATE_04AD_HEADER.length - 1 &&
                matchesCandidateHeader(end - CANDIDATE_04AD_HEADER.length + 1)) candidate04adHeaders++;
        }

        long start = pending[slot];
        if (start != NO_CANDIDATE) {
            pending[slot] = NO_CANDIDATE;
            if (hasEnvelopePrefix(end - 7)) countEnvelope(start, end - 7);
        }

        // 01 00 [timestamp:4] 19 00 len 15 len 00 00 00 [source] F8 [F8..FD].
        if (end < 16 || value < 0xf8 || value > 0xfd || get(end - 1) != 0xf8) return;
        start = end - 16;
        if (!hasEnvelopePrefix(start) || get(start + 9) != 0x15 ||
            get(start + 11) != 0 || get(start + 12) != 0 || get(start + 13) != 0) return;
        int length = get(start + 8);
        if (length < 8 || get(start + 10) != length) return;
        int checkSlot = (int) (start + 9 + length + 7) & RING_MASK;
        if (pending[checkSlot] == NO_CANDIDATE) pending[checkSlot] = start;
    }

    private boolean hasEnvelopePrefix(long start) {
        return get(start) == 1 && get(start + 1) == 0 &&
            get(start + 6) == 0x19 && get(start + 7) == 0;
    }

    private int get(long offset) {
        return window[(int) offset & RING_MASK] & 255;
    }

    private boolean matchesCandidateHeader(long start) {
        for (int i = 0; i < CANDIDATE_04AD_HEADER.length; i++) {
            if (get(start + i) != CANDIDATE_04AD_HEADER[i]) return false;
        }
        return true;
    }

    private void countEnvelope(long start, long nextStart) {
        shortEnvelopes++;
        if (nextStart - start - 14 == CANDIDATE_04AD_NSG_PAYLOAD_BYTES &&
            matchesCandidateHeader(start + 14)) candidate04adShortFrames++;
        int previous = get(start + 14);
        for (long offset = start + 15; offset < nextStart; offset++) {
            int value = get(offset);
            // This is a candidate position in the envelope, not a decoded field.
            boolean atCandidateOffset = offset == start + 18;
            if (previous == 0x14 && value == 0x70) {
                if (atCandidateOffset) leAtCandidateOffset++;
                else leElsewhereInPayload++;
            } else if (previous == 0x70 && value == 0x14) {
                if (atCandidateOffset) beAtCandidateOffset++;
                else beElsewhereInPayload++;
            }
            previous = value;
        }
    }

    void writeLiveInterval(Writer output) throws IOException {
        if (lastIntervalPosition == position) return;
        long nowNs = System.nanoTime();
        output.write("{\"source\":\"mtk.live.ul_frame_probe\",\"timeMs\":" + System.currentTimeMillis() +
            ",\"intervalMs\":" + (nowNs - intervalStartNs) / 1000000 +
            ",\"byteOffsetStart\":" + lastIntervalPosition + ",\"byteOffsetEnd\":" + position +
            ",\"candidate_04ad_headers\":" + (candidate04adHeaders - lastIntervalHeaders) + "}\n");
        lastIntervalPosition = position;
        lastIntervalHeaders = candidate04adHeaders;
        intervalStartNs = nowNs;
    }

    void writeSummary(Writer output, boolean live, int part) throws IOException {
        output.write((live ? "{\"source\":\"mtk.live.frame_probe\",\"timeMs\":" + System.currentTimeMillis()
            : "{\"source\":\"nsg.frame_probe\"") +
            ",\"part\":" + part + ",\"bytes\":" + position +
            ",\"short_envelopes\":" + shortEnvelopes +
            ",\"candidate_04ad_headers\":" + candidate04adHeaders +
            ",\"candidate_04ad_short_frames\":" + candidate04adShortFrames +
            ",\"le7014_byte_pairs\":" + lePairs + ",\"be7014_byte_pairs\":" + bePairs +
            ",\"le7014_at_payload_offset_3\":" + leAtCandidateOffset +
            ",\"be7014_at_payload_offset_3\":" + beAtCandidateOffset +
            ",\"le7014_elsewhere_in_payload\":" + leElsewhereInPayload +
            ",\"be7014_elsewhere_in_payload\":" + beElsewhereInPayload + "}\n");
    }
}
