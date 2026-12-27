package dev.hardscan.radio;

import java.util.Map;
import java.util.TreeMap;

/**
 * How much of the stream of this modem is the stream the application was checked on. Counts blocks, ICD records by code and
 * version and EM frames by message and length, and compares them with assets/stream_seen.txt (made by tools/offline/py/reference.py).
 * On another chip a record of an unseen version is not read at all: a gap is better than a likely number.
 * Holds codes, versions and lengths only, nothing of the cells or the subscriber.
 */
final class StreamCheck {
    static final String ASSET = "stream_seen.txt";
    /** The last report, also after the end of the session. */
    static volatile String last = "";

    private final Map<Integer, int[]> icdKnown = new TreeMap<>(), emKnown = new TreeMap<>();
    /** Key: code << 8 | version; message << 16 | length. */
    private final Map<Integer, int[]> icd = new TreeMap<>(), em = new TreeMap<>();
    private final Map<Integer, long[]> streams = new TreeMap<>();
    private final boolean foreign;
    private long blocks, dropped;
    private int same, compared;
    /** Bytes, messages and text fields of the links of this session that have ended. */
    private final long[] before = new long[3];

    /** Lines "i 7100 1 2" (code, versions) and "e 16735 640" (message, lengths). */
    StreamCheck(String known, boolean foreign) {
        this.foreign = foreign;
        for (String l : known.split("\n")) {
            String[] w = l.trim().split(" ");
            if (w.length < 3) continue;
            int[] v = new int[w.length - 2];
            for (int i = 0; i < v.length; i++) v[i] = Integer.parseInt(w[i + 2]);
            if (w[0].equals("i")) icdKnown.put(Integer.parseInt(w[1], 16), v); else emKnown.put(Integer.parseInt(w[1]), v);
        }
    }

    static String known(android.content.Context c) {
        try { return new String(ModemFilter.asset(c, ASSET), "UTF-8"); } catch (java.io.IOException | RuntimeException e) { return ""; }
    }

    synchronized void block(int stream, long length) {
        blocks++;
        long[] s = streams.computeIfAbsent(stream, k -> new long[2]);
        s[0]++; s[1] += length;
    }

    /** False: the record is not to be read. */
    synchronized boolean icd(int code, int version) {
        count(icd, code << 8 | version);
        if (!foreign || has(icdKnown.get(code), version)) return true;
        dropped++;
        return false;
    }

    // The head of an EM frame, 28 bytes: 0x13 | u16 length | 0 | … | u32 101 @16 | u32 message @20 | u32 length − 52 @24.
    private final byte[] head = new byte[32];
    private int at;
    void accept(int c) {
        head[at++ & 31] = (byte) c;
        if (b(0) != 0x13 || b(3) != 0 || b(16) != 101 || b(17) != 0 || b(18) != 0 || b(19) != 0) return;
        int length = b(1) | b(2) << 8, id = b(20) | b(21) << 8;
        if (b(22) != 0 || b(23) != 0 || length < 60 || (b(24) | b(25) << 8 | b(26) << 16) != length - 52 || b(27) != 0) return;
        synchronized (this) { count(em, id << 16 | length); }
    }
    private int b(int o) { return head[at - 28 + o & 31] & 255; }

    /** The serving LTE cell as the modem and as Android tell it; −1 is unknown. */
    synchronized void cell(int earfcn, int pci, int androidEarfcn, int androidPci) {
        if (earfcn < 0 || pci < 0 || androidEarfcn < 0 || androidPci < 0) return;
        compared++;
        if (earfcn == androidEarfcn && pci == androidPci) same++;
    }

    private static void count(Map<Integer, int[]> m, int key) {
        int[] n = m.get(key);
        // A stream of another format may match by chance now and then: the tables stay small.
        if (n == null) { if (m.size() >= 4096) return; m.put(key, n = new int[1]); }
        n[0]++;
    }
    private static boolean has(int[] l, int v) { if (l != null) for (int x : l) if (x == v) return true; return false; }

    /** One family of records: how many kinds are as on the checked phone, and the others by name. */
    private static final class Kinds {
        int same, all; long sum;
        final StringBuilder other = new StringBuilder(), strange = new StringBuilder();
        int others, stranges;
    }
    private static Kinds sort(Map<Integer, int[]> seen, Map<Integer, int[]> known, int shift, boolean hex) {
        Kinds k = new Kinds();
        for (Map.Entry<Integer, int[]> e : seen.entrySet()) {
            int id = e.getKey() >>> shift, form = e.getKey() & (1 << shift) - 1, n = e.getValue()[0];
            k.all++; k.sum += n;
            int[] ours = known.get(id);
            if (has(ours, form)) { k.same++; continue; }
            StringBuilder b = ours == null ? k.strange : k.other;
            int count = ours == null ? ++k.stranges : ++k.others;
            if (count > 60) continue;
            b.append(b.length() == 0 ? "" : ", ").append(hex ? String.format("%04x v%d", id, form) : id + "/" + form);
            if (ours != null) b.append(" (у нас ").append(hex ? "v" : "").append(ours[0]).append(')');
            b.append(" ×").append(n);
        }
        return k;
    }

    synchronized void ended(long bytes, long ota, long lines) { before[0] += bytes; before[1] += ota; before[2] += lines; }

    synchronized String report(long bytes, long ota, long lines) {
        bytes += before[0]; ota += before[1]; lines += before[2];
        Kinds i = sort(icd, icdKnown, 8, true), e = sort(em, emKnown, 16, false);
        StringBuilder b = new StringBuilder("Вывод: ").append(verdict(bytes, ota, lines, i, e)).append("\n\n");
        b.append("Получено: ").append(bytes >> 10).append(" КБ · блоков ").append(blocks);
        for (Map.Entry<Integer, long[]> s : streams.entrySet()) if (s.getValue()[0] * 1000 >= blocks)
            b.append(String.format(" · поток %02x: %d", s.getKey(), s.getValue()[0]));
        b.append("\nСигнализация RRC и NAS: ").append(ota).append(" сообщений\nТекстовые строки DSP: ").append(lines).append(" полей\n");
        kinds(b, "Записи ICD", "версия", i);
        kinds(b, "Кадры EM", "длина", e);
        if (dropped > 0) b.append("Пропущено записей незнакомой версии: ").append(dropped).append('\n');
        b.append("Сверка соты LTE с Android: ").append(compared == 0 ? "ещё не было" : "совпала " + same + " из " + compared).append('\n');
        return b.toString();
    }
    private static void kinds(StringBuilder b, String what, String form, Kinds k) {
        b.append(what).append(": видов ").append(k.all).append(", штук ").append(k.sum).append(" · как на MT6897: ").append(k.same).append('\n');
        if (k.others > 0) b.append("  другая ").append(form).append(": ").append(k.other).append(k.others > 60 ? " …" : "").append('\n');
        if (k.stranges > 0) b.append("  незнакомые: ").append(k.strange).append(k.stranges > 60 ? " …" : "").append('\n');
    }

    private String verdict(long bytes, long ota, long lines, Kinds i, Kinds e) {
        if (bytes == 0) return "модем не прислал данных.";
        if (blocks == 0) return "данные идут, но формат другой: блоков MediaTek в них нет.";
        if (ota == 0 && i.same == 0 && e.same == 0) return lines > 0 ? "читаются только текстовые строки, остальное в другом формате." : "блоки знакомые, но их содержимое прочитать не удалось.";
        String s = (ota > 0 ? "сигнализация читается, " : "сигнализации пока нет, ") + "записей и кадров знакомого вида " + (i.same + e.same) + " из " + (i.all + e.all) + ".";
        if (compared < 5) return s + " Сверить соту с Android пока не вышло.";
        if (same * 10 >= compared * 8) return s + " Сота совпадает с Android.";
        return s + " Сота с Android не совпадает: числам на экране не верьте.";
    }
}
