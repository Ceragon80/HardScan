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
    static final String PREFS = "radiolab", ICD_PLUS = "icdPlus";

    /**
     * ICD+ command file: the ICD range blocks (payload 0x12 ... 07 00 03 00 kind 00 lo16 hi16 bitmap, bit = code - lo) of
     * the Default preset from the full filter asset, the same commands NSG builds in DialogMediatek::setFilterRange and
     * writes into the emdlogger PTY. Returns null when the asset has none.
     */
    /** ICD filter ranges the MT6897 modem reports (answers to command 5 in capture 1796942236231); -1 when unknown. */
    private static int modemHi(int kind, int lo) {
        int[] r = kind == 0 ? new int[]{0x2200, 0x2260, 0x7500, 0x7712, 0x9500, 0x9694, 0xf500, 0xf700}
                            : new int[]{0x2000, 0x2001, 0x2300, 0x2302, 0x7000, 0x7202, 0x9000, 0x9180, 0xf000, 0xf200};
        for (int i = 0; i < r.length; i += 2) if (r[i] == lo) return r[i + 1];
        return -1;
    }

    static File icdPlusFile(android.content.Context c) throws IOException {
        byte[] a;
        try (java.io.InputStream in = c.getAssets().open(ASSET)) {
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream(); byte[] b = new byte[8192]; int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n); a = o.toByteArray();
        }
        byte[] cmds = icdPlusBytes(a);
        if (cmds == null) return null;
        File f = new File(c.getFilesDir(), "icd_plus.bin");
        try (FileOutputStream w = new FileOutputStream(f)) { w.write(cmds); }
        f.setReadable(true, false);
        return f;
    }

    /** Host commands built from the ICD blocks of a filter file; null when it has none. */
    static byte[] icdPlusBytes(byte[] a) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        int seq = 1, lastKind = -1;
        // Order of libqtrun_arch_jni.so (NSG, 0x234ae20): command 1 (version strings), then per kind (0 ICD events,
        // 1 ICD records) command 5 "01 kind 00" (queryFilterRange: the modem answers with its u16 lo/hi ranges) and
        // command 7 per range "0f 00 kind lo16 hi16 bitmap" (setFilterRange, first byte 0x0f where the filter file has 0x03).
        // Ranges with an empty bitmap are not sent: they would switch the whole range off.
        out.write(frame(new byte[0], 1, seq++));
        // NSG also switches kind 3 off as a whole ("set filter 3") and sets kind 4 (OTA); here only ask the modem
        // which ranges those kinds have, so the next step knows what they are.
        for (int k : new int[]{2, 4}) out.write(frame(new byte[]{1, (byte) k, 0}, 5, seq++));
        // 1.31: like NSG (0x2349088 -> 0x237f800, flag 0), switch kind 3 (range 0000-0400 on MT6897) off as a whole
        // first. In 1.30 range commands for kinds 0/1 were answered but not applied (0x7593 kept coming).
        out.write(frame(new byte[]{1, 3, 0}, 5, seq++));
        byte[] off3 = new byte[7 + (0x400 + 8) / 8];
        off3[0] = 0x0f; off3[2] = 3; off3[5] = 0x00; off3[6] = 0x04;
        out.write(frame(off3, 7, seq++));
        for (int i = 0; i + 16 <= a.length; ) {
            if ((a[i] & 0xff) != 0xac || (a[i + 1] & 0xff) != 0xca || (a[i + 2] & 0xff) != 0xef || a[i + 3] != 0x10) { i++; continue; }
            int len = (a[i + 4] & 0xff) | (a[i + 5] & 0xff) << 8 | (a[i + 6] & 0xff) << 16;
            if (len < 0 || i + 16 + len > a.length) break;
            int c0 = i + 16 + 8;
            if (len >= 28 && a[c0] == 0x12 && a[c0 + 6] == 7 && a[c0 + 7] == 0) {
                byte[] pl = java.util.Arrays.copyOfRange(a, c0 + 12, i + 16 + len);
                boolean any = false;
                for (int k = 7; k < pl.length; k++) any |= pl[k] != 0;
                int kind = pl[2] & 0xff;
                if (any && (kind == 0 || kind == 1)) {
                    if (kind != lastKind) { out.write(frame(new byte[]{1, (byte) kind, 0}, 5, seq++)); lastKind = kind; }
                    pl[0] = 0x0f;
                    // upper bound as the modem reports it (code 9 answer on MT6897), not rounded up to the bitmap byte
                    int lo = (pl[3] & 0xff) | (pl[4] & 0xff) << 8, hi = modemHi(kind, lo);
                    if (hi >= lo && 7 + (hi - lo) / 8 + 1 <= pl.length) {
                        pl[5] = (byte) hi; pl[6] = (byte) (hi >> 8);
                        int bits = hi - lo + 1, bytes = (bits + 7) / 8;
                        pl = java.util.Arrays.copyOf(pl, 7 + bytes);
                        if (bits % 8 != 0) pl[7 + bytes - 1] &= (byte) ((1 << (bits % 8)) - 1);
                    }
                    // Test (1.30): drop event 0x7593 (about 20 a second in every capture). If it stops after the
                    // commands, the modem applies them; if it keeps coming, range commands change nothing.
                    if (kind == 0 && lo == 0x7500) pl[7 + (0x7593 - 0x7500) / 8] &= (byte) ~(1 << ((0x7593 - 0x7500) % 8));
                    out.write(frame(pl, 7, seq++));
                }
            }
            i += 16 + len;
        }
        if (out.size() == 0) return null;
        // NSG ends its set-up (0x234ae64) with command 3, one byte 0, before the logging runs: without it the modem
        // answers every range command (code 8) but keeps its ICD set (1.27).
        out.write(frame(new byte[]{0}, 3, seq++));
        return out.toByteArray();
    }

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
