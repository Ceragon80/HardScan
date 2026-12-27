package dev.hardscan.radio;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;

/**
 * The emdlogger filter file. On this firmware emdlogger sends /data/mdlog/catcher_filter_PLS_PS_ONLY.bin to the modem
 * when it starts. The stock file (about 300 bytes) only names the modem's built-in preset. The full file bundled in
 * the APK (assets/catcher_filter_PLS_ICD.bin, 40025 bytes: PLS_PS_ONLY plus the ICD blocks of the Default preset)
 * sends every block explicitly; with it the log carries about 17 times more MIPC messages.
 * Install: the current file is kept once as catcher_filter_PLS_PS_ONLY.radiolab-orig in the same folder, the content is
 * replaced with cat (owner, mode and SELinux label stay), emdlogger is not restarted: when it starts it extracts md1_filter_PLS_PS_ONLY from the modem image over this file. Restore writes the copy back.
 */
final class ModemFilter {
    static final String DIR = "/data/mdlog/", TARGET = DIR + "catcher_filter_PLS_PS_ONLY.bin",
        BACKUP = DIR + "catcher_filter_PLS_PS_ONLY.radiolab-orig", ASSET = "catcher_filter_PLS_ICD.bin";
    /** Copies made by hand during the first filter test, used when the app has no copy of its own. */
    private static final String[] OLD_BACKUPS = {"/sdcard/Download/catcher_filter_PLS_PS_ONLY.orig", "/sdcard/Download/plsps_backup.bin"};
    static final String FULL_MD5 = "9dcf237c2af3571c3b10d80861272fb5";
    private static final int STOCK_MAX = 4096;

    static final class State {
        long size = -1, backupSize = -1;
        String md5 = "", error;
        String mode() {
            if (error != null) return "unknown";
            if (size < 0) return "missing";
            if (FULL_MD5.equals(md5)) return "full";
            return size <= STOCK_MAX ? "stock" : "other";
        }
        String text() {
            if (error != null) return "Фильтр модема: " + error;
            String m = mode();
            String s = m.equals("full") ? "полный (PLS + ICD, " + size + " Б)" : m.equals("stock") ? "штатный (" + size + " Б)"
                : m.equals("missing") ? "файла нет" : "другой (" + size + " Б)";
            return "Фильтр модема: " + s + (backupSize > 0 ? " · копия штатного есть" : " · копии штатного нет");
        }
        String json() {
            return "{\"source\":\"mtk.live.modem_filter\",\"mode\":\"" + mode() + "\",\"size\":" + size + ",\"md5\":\"" + md5
                + "\",\"backupSize\":" + backupSize + (error != null ? ",\"error\":\"" + error.replace("\"", "'") + "\"" : "") + "}";
        }
    }

    static State status() {
        State st = new State();
        try {
            // Every value on its own tagged line: a missing file must not shift the others.
            String out = su("echo uid=$(id -u); "
                + "if [ -f " + TARGET + " ]; then echo size=$(wc -c < " + TARGET + "); echo md5=$(md5sum " + TARGET + " | cut -d' ' -f1); fi; "
                + "if [ -f " + BACKUP + " ]; then echo backup=$(wc -c < " + BACKUP + "); fi", 15);
            boolean root = false;
            for (String line : out.split("\n")) {
                line = line.trim();
                int eq = line.indexOf('=');
                if (eq < 0) continue;
                String k = line.substring(0, eq), v = line.substring(eq + 1).trim();
                try {
                    if (k.equals("uid")) root = v.equals("0");
                    else if (k.equals("size")) st.size = Long.parseLong(v);
                    else if (k.equals("md5")) st.md5 = v;
                    else if (k.equals("backup")) st.backupSize = Long.parseLong(v);
                } catch (NumberFormatException ignored) {}
            }
            if (!root) throw new IOException("нет root");
        } catch (Exception e) {
            st.error = e.getMessage() == null ? e.toString() : e.getMessage();
        }
        return st;
    }

    /** Installs the full filter without restarting emdlogger. Returns a one-line result for the screen. */
    static String installFull(Context context) throws IOException {
        File tmp = new File(context.getCacheDir(), ASSET);
        try (InputStream in = context.getAssets().open(ASSET); OutputStream out = new FileOutputStream(tmp)) {
            byte[] b = new byte[8192];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        }
        tmp.setReadable(true, false);
        String src = tmp.getAbsolutePath();
        // Keep the stock file once; never overwrite an existing copy and never keep our own file as the copy.
        String out = su("set -e; [ \"$(md5sum " + src + " | cut -d' ' -f1)\" = " + FULL_MD5 + " ] || { echo badasset; exit 3; }; "
            + "for f in " + TARGET + " " + String.join(" ", OLD_BACKUPS) + "; do if [ ! -s " + BACKUP + " ] && [ -s $f ] && [ $(wc -c < $f) -le " + STOCK_MAX + " ]; then cat $f > " + BACKUP + "; fi; done; "
            + "[ -s " + BACKUP + " ] || { echo nobackup; exit 4; }; "
            + "cat " + src + " > " + TARGET + "; sync; echo before=$(md5sum " + TARGET + " | cut -d' ' -f1); "
            // No restart: at start emdlogger extracts md1_filter_PLS_PS_ONLY from the modem image over this file (seen in 0.97).
            // The file is read again when a capture starts or resumes logging ("pass initial filter").
            + "sleep 5; echo after=$(md5sum " + TARGET + " | cut -d' ' -f1); "
            + "echo props=$(getprop | grep -iE 'mdlog|emdlog|catcher' | tr '\\n' ' ' | cut -c1-600); echo ok", 50);
        tmp.delete();
        if (!out.contains("ok")) lastInstall = "{\"source\":\"mtk.live.modem_filter_install\",\"error\":\"" + out.trim().replace("\\", "/").replace("\"", "'").replace("\n", " ") + "\"}";
        if (out.contains("badasset")) throw new IOException("файл фильтра в APK повреждён");
        if (out.contains("nobackup")) throw new IOException("нет копии штатного фильтра: установка отменена");
        if (!out.contains("ok")) throw new IOException("не удалось: " + out.trim());
        String before = tag(out, "before"), after = tag(out, "after");
        lastInstall = "{\"source\":\"mtk.live.modem_filter_install\",\"before\":\"" + before + "\",\"after\":\"" + after
            + "\",\"props\":\"" + tag(out, "props").replace("\\", "/").replace("\"", "'") + "\"}";
        if (!FULL_MD5.equals(before)) throw new IOException("файл не записался (md5 " + before + ")");
        // emdlogger may put its own filter back when it starts: say so instead of reporting success.
        if (!FULL_MD5.equals(after)) throw new IOException("emdlogger сразу вернул штатный фильтр (md5 " + after + ")");
        return "Полный фильтр записан без перезапуска emdlogger. Не перезагружайте телефон до замера: при старте emdlogger ставит штатный";
    }

    /**
     * Collects what other diagnostic apps (NSG) change in the modem logging set-up: filter files, emdlogger and debuglogger
     * properties, logger processes and the device nodes they hold open. Run it while NSG is logging. Saved to Download.
     */
    static final String PREFS = "radiolab";
    /** On unless switched off since 2.49; the older key "icdPlus" was off by default and may hold that. */
    static final String ICD_PLUS = "icdNative";

    /** The one switch of the menu: the set of NSG is asked for and the experiment that empties the 3G pages is off. */
    static boolean all(android.content.SharedPreferences p) { return p.getBoolean(ICD_PLUS, true) && !p.getBoolean(EmAsked.PREF, false); }
    static void all(android.content.SharedPreferences p, boolean on) {
        android.content.SharedPreferences.Editor e = p.edit().putBoolean(ICD_PLUS, on);
        if (on) e.putBoolean(EmAsked.PREF, false);
        e.apply();
    }

    static final String NSG_ASSET = "icd_plus_nsg.bin";

    static byte[] asset(android.content.Context c, String name) throws IOException {
        try (java.io.InputStream in = c.getAssets().open(name)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); byte[] b = new byte[8192]; int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n); return o.toByteArray();
        }
    }

    /** Writes the ICD+ command file for the helper: chunks [u16 LE length][bytes], one PTY write each, 50 ms apart. */
    static File icdPlusFile(android.content.Context c) throws IOException {
        byte[] cmds = icdPlusBytes(asset(c, NSG_ASSET), asset(c, ASSET));
        if (cmds == null) return null;
        File f = new File(c.getFilesDir(), "icd_plus.bin");
        try (FileOutputStream w = new FileOutputStream(f)) { w.write(cmds); }
        f.setReadable(true, false);
        return f;
    }

    /**
     * 1.35: the host writes NSG makes, as emdlogger's debug log dumped them ("ccb READ ELT data", diag 1796967585918):
     * first one write of ac db cf e5 + a type 0x16 frame naming the filter "Default" + an empty frame, then one command
     * frame per write about 50 ms apart, seq from 0: version, kind 3 off, kind 4 (OTA) bitmap, kind 0 (ICD events) and
     * kind 1 (ICD records) bitmaps per modem range, command 3. NSG's ICD sets hold TA 0x7588 and RACH 0x7006; the stock
     * filter's ICD bits are OR-ed in so nothing the app decodes now is lost. 1.27-1.31 sent the same command frames
     * (byte-identical builder) but without the 0x16 frame, seq from 1, all in one write: answered, never applied.
     * Returns chunks [u16 LE length][bytes]; null when the NSG file is not usable.
     */
    static byte[] icdPlusBytes(byte[] nsg, byte[] stock) throws IOException {
        java.util.Map<Integer, java.util.BitSet> add = new java.util.HashMap<>();
        if (stock != null) for (int i = 0; i + 16 <= stock.length; ) {
            if (!hdr(stock, i)) { i++; continue; }
            int len = u32(stock, i + 4);
            if (len < 0 || i + 16 + len > stock.length) break;
            int c0 = i + 24;
            if (len >= 28 && stock[c0] == 0x12 && stock[c0 + 6] == 7) {
                int p = c0 + 12, kind = stock[p + 2] & 0xff, lo = u16(stock, p + 3);
                java.util.BitSet b = add.computeIfAbsent(kind, k -> new java.util.BitSet());
                for (int k = 0; p + 7 + k / 8 < i + 16 + len; k++) if ((stock[p + 7 + k / 8] >> (k % 8) & 1) != 0) b.set(lo + k);
            }
            i += 16 + len;
        }
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int i = 0, chunk = 0;
        // first chunk: everything up to the first 0x12 command frame (prefix, 0x16 "Default" frame, empty frame)
        while (i + 16 <= nsg.length) {
            if (!hdr(nsg, i)) { i++; continue; }
            int len = u32(nsg, i + 4);
            if (len < 0 || i + 16 + len > nsg.length) return null;
            if (len >= 12 && nsg[i + 24] == 0x12) break;
            i += 16 + len;
        }
        if (i == 0 || i + 16 > nsg.length) return null;
        chunk(out, java.util.Arrays.copyOf(nsg, i)); chunk++;
        while (i + 16 <= nsg.length) {
            if (!hdr(nsg, i)) return null;
            int len = u32(nsg, i + 4);
            if (len < 20 || i + 16 + len > nsg.length) return null;
            int c0 = i + 24, w1 = u32(nsg, c0 + 4), cmd = w1 >>> 16, seq = w1 >> 8 & 0xff;
            byte[] pl = java.util.Arrays.copyOfRange(nsg, c0 + 12, i + 16 + len);
            if (cmd == 7 && pl.length > 7) {
                int kind = pl[2] & 0xff, lo = u16(pl, 3), hi = u16(pl, 5);
                java.util.BitSet b = add.get(kind);
                if (b != null && (kind == 0 || kind == 1)) for (int c = b.nextSetBit(lo); c >= 0 && c <= hi; c = b.nextSetBit(c + 1)) {
                    int k = c - lo; if (7 + k / 8 < pl.length) pl[7 + k / 8] |= (byte) (1 << (k % 8));
                }
            }
            chunk(out, frame(pl, cmd, seq)); chunk++;
            i += 16 + len;
        }
        return chunk > 1 ? out.toByteArray() : null;
    }

    private static boolean hdr(byte[] a, int i) {
        return (a[i] & 0xff) == 0xac && (a[i + 1] & 0xff) == 0xca && (a[i + 2] & 0xff) == 0xef && a[i + 3] == 0x10;
    }
    private static int u16(byte[] a, int i) { return (a[i] & 0xff) | (a[i + 1] & 0xff) << 8; }
    private static int u32(byte[] a, int i) { return u16(a, i) | u16(a, i + 2) << 16; }
    private static void chunk(java.io.ByteArrayOutputStream o, byte[] b) { o.write(b.length & 0xff); o.write(b.length >> 8 & 0xff); o.write(b, 0, b.length); }

    /**
     * Host command frame as NSG builds it (0x237ef64 in libqtrun_arch_jni.so): words 0x12 | len << 8, cmd << 16 | seq << 8
     * and their sum, then the payload; outer frame ac ca ef 10 | len | 10 a0 00 00 | 0x10ef6abc ^ len | 17 08 00 00 ac db cf e5.
     */
    static byte[] frame(byte[] payload, int cmd, int seq) {
        int inner = 12 + payload.length, outer = 8 + inner;
        java.nio.ByteBuffer f = java.nio.ByteBuffer.allocate(16 + outer).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int w0 = 0x12 | inner << 8, w1 = cmd << 16 | (seq & 0xff) << 8;
        f.putInt(0x10efcaac).putInt(outer).putInt(0xa010).putInt(0x10ef6abc ^ outer)
            .putInt(0x817).putInt(0xe5cfdbac).putInt(w0).putInt(w1).putInt(w0 + w1).put(payload);
        return f.array();
    }

    static final String EMD_VERBOSE = "emdVerbose";

    /**
     * emdlogger's verbose log: debug lines are on when ro.build.type is eng or persist.vendor.mdlog1.logmuch is "false"
     * (0x3ce40 compares the value with "false", default "true"; seen on the phone: "true" gives PROP_ENABLE_DEBUG_LOG 0),
     * read once when emdlogger starts. With it the host reader logs "MAL_ccb_WriteToLogPort: write N bytes" and dumps
     * the host data it reads ("ccb READ ELT data"), so a capture shows whether ICD+ commands reach the modem.
     * Restarting emdlogger puts the stock filter back, which is what it is anyway.
     */
    static String setVerbose(boolean on) throws IOException {
        // "stop emdlogger" and plain kill did nothing in 1.25-1.32 (same PID): stop, then kill -9; init restarts the service.
        String out = su("old=$(pidof emdlogger); setprop persist.vendor.mdlog1.logmuch " + (on ? "false" : "true")
            + "; svc=$(getprop | grep -o 'init.svc.[A-Za-z0-9_]*mdlog[A-Za-z0-9_]*\\]: \\[[a-z]*' | tr '\\n' ' '); "
            + "e1=$(stop emdlogger 2>&1); sleep 1; [ \"$(pidof emdlogger)\" = \"$old\" ] && e2=$(kill -9 $old 2>&1); for i in 1 2 3 4 5 6 7 8; do sleep 1; new=$(pidof emdlogger); [ -n \"$new\" ] && [ \"$new\" != \"$old\" ] && break; done; "
            + "[ -z \"$(pidof emdlogger)\" ] && start emdlogger && sleep 2; "
            + "echo prop=$(getprop persist.vendor.mdlog1.logmuch) pid=$old→$(pidof emdlogger) svc=$svc stop:$e1 kill:$e2 $(id -Z 2>/dev/null) $(getenforce 2>/dev/null); "
            + "logcat -d -s EMDLOGGER1 2>/dev/null | grep -e PROP_ENABLE -e logmuch | tail -2", 30, 4000);
        return (on ? "Подробный журнал emdlogger включён" : "Подробный журнал emdlogger выключен")
            + " (emdlogger перезапущен: " + out.trim() + ")";
    }

    static String pid(String name) {
        try { return su("pidof " + name, 5, 200).trim(); } catch (Exception e) { return "?"; }
    }

    /** A system property read as root, "?" when it cannot be read. */
    static String prop(String name) {
        try { return su("getprop " + name, 5, 400).trim(); } catch (Exception e) { return "?"; }
    }

    /** emdlogger's own log (tag EMDLOGGER1) since epochMs: all host and filter lines, then the last 300 others. */
    static java.util.List<String> emdloggerLog(long epochMs) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            String t = String.format(java.util.Locale.ROOT, "%d.%03d", epochMs / 1000, epochMs % 1000);
            String log = "logcat -d -s EMDLOGGER1 -T " + t + " 2>/dev/null";
            String host = "-e ccb -e TMC -e HOST -e WriteToLogPort -e ELT -e ilter -e SendFilter -e dhl -e Compare";
            String text = su(log + " | grep " + host + " | head -800; echo '-- other'; "
                + log + " | grep -v " + host + " -e 'MDL rate' -e 'Call count' -e 'max latency' | tail -300", 25, 200000);
            for (String l : text.split("\n")) if (!l.trim().isEmpty()) out.add(l);
        } catch (Exception e) { out.add("logcat: " + e.getMessage()); }
        return out;
    }

    static String diagnose() throws IOException {
        long t = System.currentTimeMillis();
        String dir = "/sdcard/Download/radiolab_diag_" + t;
        String nsg = "/data/data/com.qtrun.QuickTest";
        String out = su("mkdir -p " + dir + "; ( "
            + "echo '## time'; date; "
            + "echo '## props'; getprop | grep -iE 'mdlog|emdlog|debuglog|catcher|mtklog|md_log|mdlogger'; "
            + "echo '## processes'; ps -A -o PID,USER,NAME | grep -iE 'mdlog|emdlog|debuglog|qtrun|logger|catcher|muxreport'; "
            + "echo '## /data/mdlog'; ls -la /data/mdlog; find /data/mdlog -maxdepth 1 -type f -exec md5sum {} \\; ; "
            + "for f in /data/mdlog/mdlog1_*config* /data/mdlog/mdlog1_custom_autostart; do echo \"-- $f\"; od -A d -t x1 $f | head -8; done; "
            + "echo '## /data/debuglogger'; ls -laR /data/debuglogger/mdlog1_config; "
            + "echo '## copies'; cp /data/mdlog/filter_history " + dir + "/mdlog_filter_history.bin; "
            + "cp /data/debuglogger/mdlog1_config/filter_history " + dir + "/debuglogger_filter_history.bin; "
            + "cp /data/mdlog/catcher_filter_*.bin " + dir + "/ ; "
            + "echo '## filter_history (od)'; od -A d -c /data/mdlog/filter_history | tail -150; "
            + "echo '## NSG data'; ls -laR " + nsg + " 2>&1 | grep -vE 'code_cache|app_webview|/cache' | head -300; "
            + "ls -laR /sdcard/Android/data/com.qtrun.QuickTest 2>&1 | head -100; "
            + "echo '## NSG filter-like files'; mkdir -p " + dir + "/nsg; "
            + "timeout 20 find " + nsg + " /sdcard/Android/data/com.qtrun.QuickTest -type f \\( -iname '*filter*' -o -iname '*.bin' -o -iname '*.flt' -o -iname '*.cfg' -o -iname '*.xml' \\) -size -2M 2>/dev/null | while read f; do "
            + "ls -la \"$f\"; md5sum \"$f\"; cp \"$f\" " + dir + "/nsg/$(echo $f | tr '/' '_'); done; "
            + "echo '## NSG bridge'; ps -A -o PID,PPID,USER,ARGS 2>/dev/null | grep -i qtrun | grep -v grep; "
            + "for d in /data/user/0/com.qtrun.QuickTest /data_mirror/data_ce/null/0/com.qtrun.QuickTest; do ls -laR $d 2>&1 | grep -vE 'osmdroid|code_cache|app_webview' | head -150; "
            + "for f in $d/files/*.log $d/files/*.txt $d/files/*.json $d/files/*.cfg $d/files/*.bin $d/files/*.xml $d/files/*.sh $d/shared_prefs/*.xml; do [ -f \"$f\" ] && cp \"$f\" " + dir + "/nsg/ ; done; done; "
            + "cp /sdcard/Android/data/com.qtrun.QuickTest/files/debug/trace.log " + dir + "/nsg/ 2>/dev/null; "
            + "apk=$(pm path com.qtrun.QuickTest 2>/dev/null | head -1 | cut -d: -f2); echo apk $apk; "
            + "if [ -n \"$apk\" ]; then cp \"$apk\" " + dir + "/nsg/nsg_base.apk; ls -laR $(dirname $apk)/lib 2>&1 | head -40; "
            + "for f in $(dirname $apk)/lib/*/*.so; do [ -f \"$f\" ] && cp \"$f\" " + dir + "/nsg/ ; done; fi; "
            + "echo '## sockets of emdlogger and NSG'; for p in $(ps -A -o PID,NAME | grep -iE 'emdlog|qtrun' | awk '{print $1}'); do "
            + "echo \"-- pid $p $(cat /proc/$p/cmdline | tr '\\0' ' ')\"; for i in $(ls -l /proc/$p/fd 2>/dev/null | grep -o 'socket:\\[[0-9]*' | cut -d[ -f2); do "
            + "grep \" $i \" /proc/net/unix; done | head -20; ls -l /proc/$p/fd 2>/dev/null | grep -E 'dev/|data/' | grep -vE 'ashmem|binder|mali|pmsg|null|resource-cache'; done; "
            + "echo '## /dev/socket'; ls -la /dev/socket; "
            + "echo '## logcat EMDLOGGER1 host data'; timeout 20 logcat -d -s EMDLOGGER1 2>/dev/null | grep -e ELT -e WriteToLogPort -e Compare -e TMC -e PROP_ENABLE -e receive -e 'open dev' | tail -4000; "
            + "echo '## logcat EMDLOGGER1'; timeout 20 logcat -d -s EMDLOGGER1 2>/dev/null | tail -1500; "
            + "echo '## logcat emdlogger'; timeout 20 logcat -d -b all 2>/dev/null | grep -iE 'emdlogger|mdlogger|catcher|filter|qtrun' | tail -400; "
            + "true ) > " + dir + "/report.txt 2>&1; echo done", 90, 2000);
        return "Диагностика сохранена: Download/radiolab_diag_" + t + "/ (report.txt и копии файлов)" + (out.contains("done") ? "" : " · " + out.trim());
    }

    /** JSON row describing the last install attempt (null if none in this process); written at the next session start. */
    static volatile String lastInstall;

    private static String tag(String out, String key) {
        for (String line : out.split("\n")) if (line.trim().startsWith(key + "=")) return line.trim().substring(key.length() + 1).trim();
        return "";
    }

    /** Puts the stock filter back from the app's copy, or from the copies made by hand during the first test. */
    static String restore() throws IOException {
        StringBuilder from = new StringBuilder("for f in " + BACKUP);
        for (String s : OLD_BACKUPS) from.append(' ').append(s);
        String out = su(from + "; do if [ -s $f ] && [ $(wc -c < $f) -le " + STOCK_MAX + " ]; then cat $f > " + TARGET
            + "; sync; echo ok $f; exit 0; fi; done; echo nocopy", 40);
        if (out.contains("nocopy")) throw new IOException("копия штатного фильтра не найдена");
        if (!out.contains("ok")) throw new IOException("не удалось: " + out.trim());
        return "Штатный фильтр возвращён (" + out.substring(out.indexOf("ok") + 3).trim() + ")";
    }

    private static String su(String command, int seconds) throws IOException { return su(command, seconds, 8192); }

    static String su(String command, int seconds, int maxChars) throws IOException {
        Process p = new ProcessBuilder("su", "-c", command).redirectErrorStream(true).start();
        StringBuilder text = new StringBuilder();
        // Read on a side thread: a command that blocks without printing must still time out.
        Thread reader = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) synchronized (text) { if (text.length() < maxChars) text.append(line).append('\n'); }
            } catch (IOException ignored) {}
        });
        reader.start();
        try {
            if (!p.waitFor(seconds, TimeUnit.SECONDS)) { p.destroyForcibly(); throw new IOException("истекло время ожидания su"); }
            reader.join(2000);
        } catch (InterruptedException e) {
            throw new IOException("прервано");
        } finally {
            p.destroy();
        }
        synchronized (text) { return text.toString(); }
    }
}
