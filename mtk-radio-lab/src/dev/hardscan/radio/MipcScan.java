package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * MIPC traffic between the modem and Android, as the modem logs it in stream 0x00.
 *
 * Internal message record (type 0): 32-byte header 15 | u32 length | 00 F8 F8 | u16 src | u16 dst |
 * u16 sap | u16 msg | u32 local length | u32 peer length | ..., then the local structure and the peer
 * buffer. The MIPC port messages carry "/dev/ttyCMIPC…" in the local structure; the peer buffer is
 * 8 bytes, then the MIPC message: 84 19 54 24 | u32 | u8 SIM (1 = SIM1, 2 = SIM2) | u8 | u16 msg id |
 * u16 transaction | u16 payload length | TLVs u16 type | u16 length | value, each padded to 8 bytes.
 * Arrays are nested TLVs numbered 0x7fff, 0x7ffe … (or 0xffff …).
 *
 * The modem zeroes cell identities in the logged copies (cell lists, CGI), but not signal values and
 * physical channel configurations, which are decoded here.
 */
final class MipcScan {
    static final int SIGNAL_IND = 0x4402, GET_SIGNAL_CNF = 0x412, PCC_IND = 0x4419, PCC_CNF = 0x4c8;
    private static final long FRESH_MS = 60000;

    long messages, decoded;

    static final class Signal {
        long ms;
        int rsrp, rsrq, rssnr, cqi, ta;          // LTE_SIGNAL_V1: -dBm, -dB, 0.1 dB, index, Ts units
        boolean lte;
        int rssiQ = Integer.MIN_VALUE, rsrqQ, rsrpQ, sinrQ, act; // raw report, quarter dB
    }

    static final class Carrier {
        int rat, status, dlBwKHz, ulBwKHz, dlChannel, ulChannel, pci, band;
    }

    private final Signal[] signal = {new Signal(), new Signal()};
    @SuppressWarnings("unchecked")
    private final List<Carrier>[] carriers = new List[]{new ArrayList<Carrier>(), new ArrayList<Carrier>()};
    private final long[] carriersMs = new long[2];
    private final StringBuilder pending = new StringBuilder();

    /** One complete record of stream 0x00 (r[0..len)); records of other kinds are ignored. */
    void record(byte[] r, int len, long nowMs) {
        if (len < 32 || (r[5] & 255) != 0) return;
        long ll = u32(r, 16), pl = u32(r, 20);
        if (ll > len || 32 + ll + pl > len || pl < 24 || !contains(r, 32, (int) (32 + ll), TTY)) return;
        int m = (int) (32 + ll + 8);
        if ((r[m] & 255) != 0x84 || (r[m + 1] & 255) != 0x19 || (r[m + 2] & 255) != 0x54 || (r[m + 3] & 255) != 0x24) return;
        messages++;
        int simBits = r[m + 8] & 255;
        int slot = simBits == 1 ? 0 : simBits == 2 ? 1 : -1;
        int msg = u16(r, m + 10);
        int end = (int) Math.min(len, m + 16L + u16(r, m + 14));
        if (slot < 0) return;
        if (msg == SIGNAL_IND || msg == GET_SIGNAL_CNF) signal(r, m, end, slot, msg, nowMs);
        else if (msg == PCC_IND || msg == PCC_CNF) carriers(r, m, end, slot, msg, nowMs);
    }

    private void signal(byte[] r, int m, int end, int slot, int msg, long nowMs) {
        int o = m + 16;
        int lteTag = msg == SIGNAL_IND ? 0x111 : 0x112;
        int rawTag = msg == SIGNAL_IND ? 0x10e : 0x10f;
        Signal s = new Signal();
        boolean any = false;
        while (o + 4 <= end) {
            int t = u16(r, o), l = u16(r, o + 2), v = o + 4;
            if (v + l > end) break;
            if (t == lteTag && l >= 24) {
                s.lte = true;
                s.rsrp = s32(r, v + 4);
                s.rsrq = s32(r, v + 8);
                s.rssnr = s32(r, v + 12);
                s.cqi = s32(r, v + 16);
                s.ta = s32(r, v + 20);
                any = true;
            } else if (t == rawTag && l >= 36) {
                s.rssiQ = s32(r, v + 8);
                s.rsrqQ = s32(r, v + 20);
                s.rsrpQ = s32(r, v + 24);
                s.act = s32(r, v + 28);
                s.sinrQ = s32(r, v + 32);
                any = true;
            }
            o = m + ((v + l - m + 7) & ~7);
        }
        if (!any) return;
        s.ms = nowMs;
        Signal p = signal[slot];
        boolean same = p.ms == nowMs && p.lte == s.lte && p.rsrp == s.rsrp && p.rsrq == s.rsrq && p.rssnr == s.rssnr
            && p.rsrpQ == s.rsrpQ && p.rsrqQ == s.rsrqQ && p.sinrQ == s.sinrQ;
        signal[slot] = s;
        if (same) return;
        decoded++;
        pending.append("{\"source\":\"%SRC%.mipc_signal\",\"sim\":").append(slot + 1)
            .append(",\"msg\":\"").append(msg == SIGNAL_IND ? "MIPC_NW_SIGNAL_IND" : "MIPC_NW_GET_SIGNAL_CNF").append('"');
        if (s.lte) pending.append(",\"rsrp\":").append(-s.rsrp).append(",\"rsrq\":").append(-s.rsrq)
            .append(",\"rssnr10\":").append(s.rssnr).append(",\"cqi\":").append(s.cqi).append(",\"ta\":").append(s.ta);
        if (s.rssiQ != Integer.MIN_VALUE) pending.append(",\"rssiQdBm\":").append(s.rssiQ).append(",\"rsrqQdB\":").append(s.rsrqQ)
            .append(",\"rsrpQdBm\":").append(s.rsrpQ).append(",\"sinrQdB\":").append(s.sinrQ).append(",\"act\":").append(s.act);
        pending.append(",\"elapsedMs\":").append(nowMs).append("}\n");
    }

    private void carriers(byte[] r, int m, int end, int slot, int msg, long nowMs) {
        int o = m + 16;
        List<Carrier> v1 = new ArrayList<>(), v0 = new ArrayList<>();
        boolean empty = false;
        while (o + 4 <= end) {
            int t = u16(r, o), l = u16(r, o + 2), v = o + 4;
            if (v + l > end) break;
            boolean element = (t & 0x7fff) >= 0x7fe0;
            if (msg == PCC_IND && t == 0x100 && l == 1 && r[v] == 0) empty = true;
            if (element && (l == 37 || l == 21)) {
                Carrier c = carrier(r, v, l == 37);
                if (c.dlChannel != 0 || c.dlBwKHz != 0) (l == 37 ? v1 : v0).add(c);
            }
            o = m + ((v + l - m + 7) & ~7);
        }
        List<Carrier> list = !v1.isEmpty() ? v1 : v0;
        if (list.isEmpty() && !empty) return;
        // While the cell's system information is still being read the modem reports a provisional
        // config (UL bandwidth 0, DL bandwidth from the MIB default, UL channel unknown). The row keeps
        // what the modem said; the summary keeps the full values known for the same cell.
        List<Carrier> shown = new ArrayList<>();
        for (Carrier c : list) {
            Carrier keep = c;
            if (c.ulBwKHz == 0) for (Carrier p : carriers[slot])
                if (p.dlChannel == c.dlChannel && p.pci == c.pci && p.ulBwKHz > 0) keep = p;
            shown.add(keep);
        }
        carriers[slot] = shown;
        carriersMs[slot] = nowMs;
        decoded++;
        pending.append("{\"source\":\"%SRC%.mipc_pcc\",\"sim\":").append(slot + 1).append(",\"msg\":\"")
            .append(msg == PCC_IND ? "MIPC_NW_PHYSICAL_CHANNEL_CONFIGS_IND" : "MIPC_NW_GET_PHYSICAL_CHANNEL_CONFIGS_CNF")
            .append("\",\"carriers\":[");
        for (int i = 0; i < list.size(); i++) {
            Carrier c = list.get(i);
            if (i > 0) pending.append(',');
            pending.append("{\"rat\":").append(c.rat).append(",\"status\":").append(c.status)
                .append(",\"dlBwKHz\":").append(c.dlBwKHz).append(",\"ulBwKHz\":").append(c.ulBwKHz)
                .append(",\"dlChannel\":").append(c.dlChannel).append(",\"ulChannel\":").append(c.ulChannel)
                .append(",\"pci\":").append(c.pci).append(",\"band\":").append(c.band).append('}');
        }
        pending.append("],\"elapsedMs\":").append(nowMs).append("}\n");
    }

    /** V1 (37 bytes): u32 rat | u8 status | u32 DL bw kHz | u32 UL bw kHz | u32 DL ch | u32 UL ch | u32 | u32 PCI | u32 band | u32.
     *  V0 (21 bytes): u32 rat | u8 status | u32 DL bw kHz | u32 DL ch | u32 | u32 PCI. */
    private static Carrier carrier(byte[] r, int v, boolean v1) {
        Carrier c = new Carrier();
        c.rat = s32(r, v);
        c.status = r[v + 4] & 255;
        c.dlBwKHz = s32(r, v + 5);
        if (v1) {
            c.ulBwKHz = s32(r, v + 9);
            c.dlChannel = s32(r, v + 13);
            c.ulChannel = s32(r, v + 17);
            c.pci = s32(r, v + 25);
            c.band = s32(r, v + 29);
        } else {
            c.ulBwKHz = -1;
            c.dlChannel = s32(r, v + 9);
            c.ulChannel = -1;
            c.pci = s32(r, v + 17);
            c.band = -1;
        }
        return c;
    }

    /** DL EARFCN and PCI of the LTE PCell last reported for this slot (fresh), or null. */
    int[] lteServing(int slot) {
        for (Carrier c : carriers[slot])
            if (c.rat == 0x1000 && c.status == 1 && c.dlChannel > 0 && c.pci >= 0 && c.pci <= 1007) return new int[]{c.dlChannel, c.pci};
        return null;
    }

    /** Time of the last carrier report for this slot (0 = none). */
    long carriersMs(int slot) {
        return carriersMs[slot];
    }

    /** Write decoded rows; source prefix "mtk.live" or "nsg". */
    void flush(Writer out, String prefix) throws IOException {
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", prefix));
        pending.setLength(0);
    }

    static String rat(int rat) {
        switch (rat) {
            case 0x1000: return "LTE";
            case 0: return "UMTS";
            default: return "RAT" + rat;
        }
    }

    String summary(long nowMs, int dataSlot) {
        StringBuilder t = new StringBuilder();
        for (int slot = 0; slot < 2; slot++) {
            Signal s = signal[slot];
            boolean sig = s.ms > 0 && nowMs - s.ms <= FRESH_MS;
            boolean cc = carriersMs[slot] > 0 && nowMs - carriersMs[slot] <= FRESH_MS * 5 && !carriers[slot].isEmpty();
            if (!sig && !cc) continue;
            t.append("SIM").append(slot + 1).append(slot == dataSlot ? " (данные)" : "").append(":\n");
            if (sig && s.lte) t.append(String.format(Locale.ROOT, "  RSRP %d  RSRQ %d  SNR %.1f  CQI %d  TA %d\n",
                -s.rsrp, -s.rsrq, s.rssnr / 10.0, s.cqi, s.ta));
            else if (sig && s.rssiQ != Integer.MIN_VALUE) t.append(String.format(Locale.ROOT, "  RSRP %.1f  RSRQ %.1f  RSSI %.1f\n",
                s.rsrpQ / 4.0, s.rsrqQ / 4.0, s.rssiQ / 4.0));
            if (cc) for (Carrier c : carriers[slot]) {
                t.append("  ").append(c.status == 1 ? "PCell" : c.status == 2 ? "SCell" : "CC?" + c.status).append(' ')
                    .append(rat(c.rat));
                if (c.band > 0) t.append(" B").append(c.band);
                t.append(" ch ").append(c.dlChannel).append(" PCI ").append(c.pci)
                    .append(String.format(Locale.ROOT, " %.1f МГц", c.dlBwKHz / 1000.0));
                if (c.ulBwKHz > 0 && c.ulBwKHz != c.dlBwKHz) t.append(String.format(Locale.ROOT, " (UL %.1f)", c.ulBwKHz / 1000.0));
                t.append('\n');
            }
        }
        if (t.length() == 0) return messages == 0 ? "" : "\nMIPC · модем → Android\nНет свежих данных о сигнале и несущих\n";
        return "\nMIPC · модем → Android\n" + t;
    }

    private static final byte[] TTY = "ttyCMIPC".getBytes();

    private static boolean contains(byte[] r, int from, int to, byte[] p) {
        outer:
        for (int i = from; i + p.length <= to; i++) {
            for (int j = 0; j < p.length; j++) if (r[i + j] != p[j]) continue outer;
            return true;
        }
        return false;
    }

    private static int u16(byte[] r, int o) {
        return (r[o] & 255) | (r[o + 1] & 255) << 8;
    }

    private static int s32(byte[] r, int o) {
        return u16(r, o) | u16(r, o + 2) << 16;
    }

    private static long u32(byte[] r, int o) {
        return s32(r, o) & 0xffffffffL;
    }
}
