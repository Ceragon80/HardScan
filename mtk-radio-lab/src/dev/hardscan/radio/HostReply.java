package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.Locale;

/**
 * Modem answers to host commands (ICD+), found in stream 0x00 next to the 0x15 records:
 * 12 len16 00 | a8 seq code 00 | ba ... | timestamp 8 | payload. Seen on MT6897: code 2 = version (strings MOLY…, MT…),
 * code 9 = filter ranges (u16 status?, u16 count, count × lo16/hi16), code 8 = result byte of a range command.
 */
final class HostReply {
    private final byte[] head = new byte[5];
    private int fill = -1, len;
    private byte[] msg;
    private final StringBuilder pending = new StringBuilder();
    int replies;

    void accept(int c, long nowMs) {
        if (msg != null) {
            msg[fill++] = (byte) c;
            if (fill == len) { emit(nowMs); msg = null; fill = -1; }
            return;
        }
        // rolling 5-byte window: 12 lo hi 00 a8
        System.arraycopy(head, 1, head, 0, 4);
        head[4] = (byte) c;
        if ((head[0] & 255) == 0x12 && head[3] == 0 && (head[4] & 255) == 0xa8) {
            int l = (head[1] & 255) | (head[2] & 255) << 8;
            if (l >= 21 && l <= 2048) { len = l; msg = new byte[l]; System.arraycopy(head, 0, msg, 0, 5); fill = 5; }
        }
    }

    private void emit(long nowMs) {
        replies++;
        int seq = msg[5] & 255, code = msg[6] & 255;
        StringBuilder j = new StringBuilder();
        j.append("{\"source\":\"%SRC%.host_reply\",\"seq\":").append(seq).append(",\"code\":").append(code)
            .append(",\"len\":").append(len);
        int p = 20;
        if (code == 2) {
            StringBuilder s = new StringBuilder();
            for (int i = p; i < len; i++) {
                int b = msg[i] & 255;
                if (b >= 32 && b < 127) s.append((char) b);
                else if (s.length() > 0 && s.charAt(s.length() - 1) != ' ') s.append(' ');
            }
            j.append(",\"text\":\"").append(s.toString().trim().replace("\\", "").replace("\"", "")).append('"');
        } else if (code == 9 && len >= p + 4) {
            int n = u16(p + 2);
            j.append(",\"status\":").append(u16(p)).append(",\"ranges\":[");
            for (int i = 0; i < n && p + 4 + 4 * i + 4 <= len; i++)
                j.append(i > 0 ? "," : "").append(String.format(Locale.ROOT, "\"%04x-%04x\"", u16(p + 4 + 4 * i), u16(p + 6 + 4 * i)));
            j.append(']');
        } else {
            j.append(",\"hex\":\"");
            for (int i = p; i < len && i < p + 32; i++) j.append(String.format(Locale.ROOT, "%02x", msg[i] & 255));
            j.append('"');
        }
        j.append(",\"elapsedMs\":").append(nowMs).append("}\n");
        pending.append(j);
    }

    private int u16(int o) { return (msg[o] & 255) | (msg[o + 1] & 255) << 8; }

    void flush(Writer out, String prefix) throws IOException {
        if (pending.length() == 0) return;
        out.write(pending.toString().replace("%SRC%", prefix));
        pending.setLength(0);
    }
}
