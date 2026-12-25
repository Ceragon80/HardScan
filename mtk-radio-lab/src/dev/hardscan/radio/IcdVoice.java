package dev.hardscan.radio;

import java.util.HashMap;
import java.util.Map;

/**
 * The voice call in the native ICD events 0x2200-0x2229. They are in the set of the ICD+ commands and come only during
 * an IMS call. Layouts are those of the ICD document, proven on a call: the packets of 0x2224 are as many as 0x2225
 * counts at its end. 0x2223 and version 1 of 0x2222 have not been seen. See docs/lte-251-voice-pdcp.md.
 * Neither SSRC, addresses, ports nor the call id go to the journal.
 */
final class IcdVoice {
    static final int NONE = RadioState.NONE;
    private static final String[] TYPE = {"AMR", "AMR-WB", "AMR-WB", "EVS-NB", "EVS-WB", "EVS-SWB", "EVS-FB"};
    private static final String[] AMR = {"4.75", "5.15", "5.90", "6.70", "7.40", "7.95", "10.20", "12.20"};
    private static final String[] WB = {"6.60", "8.85", "12.65", "14.25", "15.85", "18.25", "19.85", "23.05", "23.85"};
    private static final String[] EVS = {"5.90", "7.20", "8.00", "9.60", "13.20", "16.40", "24.40", "32.00", "48.00", "64.00", "96.00", "128.00"};
    private static final String[] REASON = {"нет", "сеть", "удержание", "звук выключен", "заголовок RTP", "тип payload", "кодек", "битый пакет", "версия RTP"};

    /** What the page has no other source for. */
    static final class Call {
        String technology, type, codec, reason, cause;
        long technologyAt, codecAt, reasonAt, causeAt;
        /** Codec type of the packets themselves: [0 downlink, 1 uplink]. */
        final int[] kind = {NONE, NONE};
        final long[] kindAt = new long[2];
        /** Delay of the jitter buffer over the last second, ms. */
        int bufferMean = NONE, bufferMin = NONE, bufferMax = NONE;
        long bufferAt;
        /** Jitter buffer: target and present depth, ms; packets it threw away and moments it ran empty, since the start. */
        int target = NONE, depth = NONE, discarded, underrun;
        long depthAt;
        /** Downlink packets of the last second and those that came late or were dropped. */
        int late, dropped, packets;
        long packetsAt;
        /** Fallbacks for what the EM frames give first: [0 downlink, 1 uplink] where there are two. */
        final double[] kbps = {-1, -1};
        final String[] ssrc = new String[2];
        final long[] rateAt = new long[2];
        final int[] speech = new int[2];
        int jitter = NONE, payload = NONE;
        double loss = Double.NaN;
        long jitterAt, lossAt;
        /** Summary at the end of the call. */
        int durationMs = NONE, roundTripMs = NONE, lossPct = NONE;
        long endAt;
    }

    private static final class Flow {
        long from = -1;
        int packets, bytes, late, dropped, bufferSum, bufferCount, bufferMin, bufferMax;
        final Map<Long, Integer> sources = new HashMap<>();
    }

    ImsCall ims;
    private final Call[] call = {new Call(), new Call()};
    private final Flow[][] flow = {{new Flow(), new Flow()}, {new Flow(), new Flow()}};
    private final Flow[] buffer = {new Flow(), new Flow()};

    Call call(int slot) { return call[slot]; }

    private static int u16(byte[] r, int o) { return (r[o] & 255) | (r[o + 1] & 255) << 8; }
    private static long u32(byte[] r, int o) { return (u16(r, o) | (long) u16(r, o + 2) << 16) & 0xffffffffL; }

    /** Offset of the first field: the document packs it behind the version, the modem aligns a leading u32 to four bytes. */
    private static int start(int body, int n, int size) { return n == 1 + size ? body + 1 : n == 4 + size ? body + 4 : -1; }

    void record(int code, int slot, byte[] r, int body, int n, long ms, long nowMs, StringBuilder log) {
        int v = r[body] & 255, b = body + 1, o;
        Call c = call[slot];
        switch (code) {
            case 0x2200: {
                if (v < 1 || v > 2 || n < 8) return;
                int status = r[b] & 255, type = r[b + 1] & 255, rat = r[b + 2] & 255, cause = r[b + 4] & 255;
                if (status > 4 || rat > 3 || cause > 3) return;
                c.technology = rat == 0 ? "VoLTE" : rat == 1 ? "VoNR" : rat == 2 ? "VoWiFi" : null;
                c.type = (type & 8) != 0 ? "Emergency" : (type & 2) != 0 ? "Video" : (type & 1) != 0 ? "Voice" : null;
                c.technologyAt = status == 0 ? 0 : nowMs;
                if (status == 0 && cause > 0) { c.cause = cause == 1 ? "обычное завершение" : cause == 2 ? "не установлен" : "обрыв"; c.causeAt = nowMs; }
                log.append("{\"source\":\"%SRC%.ims_call\",\"sim\":").append(slot + 1).append(",\"status\":").append(status).append(",\"rat\":").append(rat)
                    .append(",\"cause\":").append(cause).append(",\"elapsedMs\":").append(nowMs).append("}\n");
                break;
            }
            case 0x2220: {
                if (v != 1 || n < 3) return;
                int kind = r[b] & 255, rate = r[b + 1] & 255;
                String[] rates = kind == 0 ? AMR : kind <= 2 ? WB : EVS;
                if (kind >= TYPE.length || rate > rates.length) return;
                // One more than the last rate is the silence frame, not a codec change.
                if (rate == rates.length) return;
                c.codec = TYPE[kind] + "/" + rates[rate];
                c.codecAt = nowMs;
                log.append("{\"source\":\"%SRC%.ims_codec\",\"sim\":").append(slot + 1).append(",\"codec\":\"").append(c.codec).append("\",\"elapsedMs\":").append(nowMs).append("}\n");
                break;
            }
            case 0x2222: {
                // Version 2 (seen in calls) names no units: its average follows the milliseconds of the modem text,
                // the target and the depth of the buffer are whole speech frames of 20 ms.
                if (v < 1 || v > 2 || (o = start(body, n, v == 1 ? 8 : 40)) < 0) return;
                long jitter = u32(r, o + (v == 1 ? 4 : 20));
                if (v == 1) { if (jitter <= 10_000) { c.jitter = (int) jitter; c.jitterAt = nowMs; } return; }
                long target = u32(r, o + 24), depth = u32(r, o + 28), discarded = u32(r, o + 12), late = u32(r, o + 32);
                // Before the first packet the modem sends zeros.
                if (target == 0 || jitter > 10_000 || target > 5_000 || depth > 5_000 || discarded > 10_000_000 || late > 10_000_000) return;
                c.jitter = (int) jitter; c.jitterAt = nowMs;
                c.target = (int) target; c.depth = (int) depth; c.discarded = (int) discarded; c.underrun = (int) late; c.depthAt = nowMs;
                log.append("{\"source\":\"%SRC%.ims_jitter\",\"sim\":").append(slot + 1).append(",\"jitterMs\":").append(jitter).append(",\"targetMs\":").append(target)
                    .append(",\"depthMs\":").append(depth).append(",\"discarded\":").append(discarded).append(",\"underrun\":").append(late)
                    .append(",\"elapsedMs\":").append(nowMs).append("}\n");
                break;
            }
            case 0x2223: {
                // u16 number, u32 source, u32 delay: 11 bytes packed, 12 aligned.
                if (v != 1 || n != 11 && n != 12) return;
                long delay = u32(r, body + n - 4);
                if (delay > 5_000) return;
                Flow f = buffer[slot];
                if (f.from < 0 || ms < f.from || ms - f.from > 3000) { f.from = ms; f.bufferCount = 0; }
                if (f.bufferCount == 0) { f.bufferSum = 0; f.bufferMin = f.bufferMax = (int) delay; }
                f.bufferCount++; f.bufferSum += (int) delay;
                f.bufferMin = Math.min(f.bufferMin, (int) delay); f.bufferMax = Math.max(f.bufferMax, (int) delay);
                if (ms - f.from < 1000) return;
                c.bufferMean = Math.round((float) f.bufferSum / f.bufferCount); c.bufferMin = f.bufferMin; c.bufferMax = f.bufferMax; c.bufferAt = nowMs;
                f.from = ms; f.bufferCount = 0;
                break;
            }
            case 0x2224: if (v == 1 && n >= 24) packet(slot, r, b, ms, nowMs, log); break;
            case 0x2225: {
                int size = v == 1 || v == 2 ? 68 : v == 3 ? 72 : -1;
                if (size < 0 || (o = start(body, n, size)) < 0) return;
                long duration = u32(r, o + 36), trip = u32(r, o + 60);
                int loss = r[o + 64] & 255;
                if (duration > 86_400_000 || loss > 100) return;
                c.durationMs = (int) duration; c.lossPct = loss; c.endAt = nowMs;
                // Without a report of the far end the modem has no round trip: 0 is not a delay.
                c.roundTripMs = trip > 0 && trip <= 60_000 ? (int) trip : NONE;
                log.append("{\"source\":\"%SRC%.ims_call_statistic\",\"sim\":").append(slot + 1).append(",\"durationMs\":").append(duration)
                    .append(",\"sent\":").append(u32(r, o + 40)).append(",\"received\":").append(u32(r, o + 44)).append(",\"jitterMs\":").append(u32(r, o + 56))
                    .append(",\"roundTripMs\":").append(trip).append(",\"lossPct\":").append(loss).append(",\"elapsedMs\":").append(nowMs).append("}\n");
                break;
            }
            case 0x2226: {
                if (v < 1 || v > 2 || (o = start(body, n, 12)) < 0) return;
                long got = u32(r, o), lost = u32(r, o + 4);
                int reason = r[o + 8] & 255;
                if (got + lost <= 0 || got > 10_000_000 || lost > 10_000_000) return;
                c.loss = 100.0 * lost / (got + lost);
                c.lossAt = nowMs;
                // Version 1 has no "hold" and no 0.
                if (v == 1 && reason > 1) reason++;
                c.reason = lost == 0 || reason >= REASON.length ? null : REASON[reason];
                c.reasonAt = nowMs;
                break;
            }
            default:
        }
    }

    /** One RTP packet; the first octet of its header must say version 2. */
    private void packet(int slot, byte[] r, int b, long ms, long nowMs, StringBuilder log) {
        int way = (r[b] & 255) == 1 ? 1 : (r[b] & 255) == 2 ? 0 : -1, status = r[b + 5] & 255, kind = r[b + 6] & 255, length = u16(r, b + 7);
        if (way < 0 || (r[b + 1] & 255) != 1 || (r[b + 9] & 255) >> 6 != 2 || length > 1500) return;
        Call c = call[slot];
        Flow f = flow[slot][way];
        if (f.from < 0 || ms < f.from || ms - f.from > 3000) { f.from = ms; f.packets = f.bytes = f.late = f.dropped = 0; f.sources.clear(); }
        long source = u32(r, b + 19);
        if (ims != null) ims.packet(slot, way, u16(r, b + 11), u32(r, b + 15), kind, length, ms);
        f.packets++;
        f.bytes += length + 12;
        if (length > 8) c.speech[way] = length;
        f.sources.merge(source, 1, Integer::sum);
        if (way == 0) { if (status == 1) f.late++; else if (status == 2) f.dropped++; }
        if (kind < TYPE.length) { c.kind[way] = kind; c.kindAt[way] = nowMs; }
        if (ms - f.from < 1000) return;
        c.kbps[way] = f.bytes * 8.0 / (ms - f.from);
        c.rateAt[way] = nowMs;
        long most = source;
        for (Map.Entry<Long, Integer> e : f.sources.entrySet()) if (e.getValue() > f.sources.get(most)) most = e.getKey();
        // Bytes of a u32 field: the modem may keep the header in network order, so the hex is not proven against NSG.
        c.ssrc[way] = String.format("%08x", most);
        if (way == 0) { c.payload = length; c.packets = f.packets; c.late = f.late; c.dropped = f.dropped; c.packetsAt = nowMs; }
        log.append("{\"source\":\"%SRC%.ims_rtp\",\"sim\":").append(slot + 1).append(",\"uplink\":").append(way == 1).append(",\"packets\":").append(f.packets)
            .append(",\"bytes\":").append(f.bytes).append(",\"late\":").append(f.late).append(",\"dropped\":").append(f.dropped)
            .append(",\"elapsedMs\":").append(nowMs).append("}\n");
        f.from = ms; f.packets = f.bytes = f.late = f.dropped = 0; f.sources.clear();
    }

    /** Bytes of a speech frame in the packets of this direction, −1 when there were none lately. */
    int speech(int slot, int way, long now) { return EmVolteScan.fresh(call[slot].rateAt[way], now) && call[slot].speech[way] > 0 ? call[slot].speech[way] : -1; }

    /** "AMR-WB/23.85" when the codec event agrees with the packets of this direction, else the type alone. */
    String codec(int slot, int way, long now) {
        Call c = call[slot];
        String kind = EmVolteScan.fresh(c.kindAt[way], now) ? TYPE[c.kind[way]] : null;
        // The event tells no direction; it is sent on a change only, so its age is that of the call.
        boolean same = c.codec != null && EmVolteScan.fresh(Math.max(c.kindAt[0], c.kindAt[1]), now) && now - c.codecAt < 7_200_000;
        return kind == null ? null : same && c.codec.startsWith(kind + "/") ? c.codec : kind;
    }
}
