package dev.hardscan.radio;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * System information kept between recordings and app restarts: LTE SIB1–SIB7 by cell "earfcn/pci" and GSM SI2quater
 * by "mcc-mnc/lac/ci". In connection the phone does not re-read the SIBs of its cell, so the power check
 * (PL = RS − RSRP) and the LTE→2G rule need SIBs read earlier on that cell.
 */
final class SibCache {
    private SibCache() {}

    static final class Lte implements Serializable {
        private static final long serialVersionUID = 1L;
        OtaScan.CellSi si;
        String sib1;
        String[] sibs = new String[6];
        long wallMs;
    }

    static final Map<String, Lte> LTE = new ConcurrentHashMap<>();
    private static final String FILE = "radiolab_sib_cache.bin";
    /** Copy outside the app's data: a CI build signed with a new key cannot update the app, it is removed and
     *  reinstalled, which deletes getFilesDir(). Copied with root, as the app already uses it for the modem log. */
    static final String SHARED = "/sdcard/Download/RadioLab/radiolab_sib_cache.bin";
    /** Identities stay in the private directory: no shared copy. */
    private static final String PRIVATE = "radiolab_nas_ids.bin";
    private static boolean loaded;
    /** Result of the last load and save, for the session log. */
    static volatile String loadStatus = "не загружался", saveStatus = "не сохранялся";
    private static volatile long changedMs, savedMs;

    static void put(String cell, OtaScan.CellSi si, String sib1, String[] sibs) {
        Lte e = LTE.get(cell);
        if (e == null) LTE.put(cell, e = new Lte());
        e.si = si.over(e.si);
        if (sib1 != null) e.sib1 = sib1;
        for (int i = 0; i < sibs.length; i++) if (sibs[i] != null) e.sibs[i] = sibs[i];
        e.wallMs = System.currentTimeMillis();
        changedMs = e.wallMs;
    }

    /** P-A comes with the connection, not with the SIBs: it joins a cell whose SIBs are known. */
    static void pa(String cell, int pa) {
        Lte e = LTE.get(cell);
        if (e == null || e.si == null || e.si.pa == pa) return;
        e.si.pa = pa;
        changed();
    }

    /** For the map, which needs no modem: only the file of the app, never root. */
    static void loadOwn(File dir) { if (new File(dir, FILE).isFile()) load(dir); }

    /** What this very cell has broadcast: the pair of channel and PCI is not unique, the number in its SIB1 is. */
    static OtaScan.CellSi of(int earfcn, int pci, long eci) {
        Lte e = eci < 0 ? null : LTE.get(earfcn + "/" + pci);
        return e == null || e.si == null || CellParams.eci(e.si.config) != eci ? null : e.si;
    }

    static void changed() { changedMs = System.currentTimeMillis(); }

    /** Saves at most every 30 s while recording when something changed, so a killed app loses little. */
    static void saveIfDue(File dir) {
        if (NasIds.changed) saveIds(dir);
        if (changedMs > savedMs && System.currentTimeMillis() - savedMs >= 30000) save(dir);
    }

    static Lte get(String cell) { return LTE.get(cell); }

    @SuppressWarnings("unchecked")
    static synchronized void load(File dir) {
        if (loaded) { loadStatus = "в памяти с прошлой записи: " + LTE.size() + " LTE, " + GsmIdleScan.SI2Q_CACHE.size() + " 2G"; return; }
        loaded = true;
        File ids = new File(dir, PRIVATE);
        if (ids.isFile()) try (ObjectInputStream in = new ObjectInputStream(new FileInputStream(ids))) {
            for (Map.Entry<Integer, NasIds.Saved> e : ((Map<Integer, NasIds.Saved>) in.readObject()).entrySet()) NasIds.SAVED.putIfAbsent(e.getKey(), e.getValue());
        } catch (Exception | LinkageError e) { /* Damaged: they are read again at the next attach. */ }
        File f = new File(dir, FILE);
        String restored = "";
        if (!f.isFile()) {
            try {
                ModemFilter.su("[ -f " + SHARED + " ] && cp " + SHARED + " '" + f + "' && chmod 644 '" + f + "'", 10, 512);
            } catch (Exception ignored) { }
            if (!f.isFile()) { loadStatus = "файла нет ни в приложении, ни в " + SHARED; return; }
            restored = " (восстановлен из " + SHARED + ")";
        }
        try (ObjectInputStream in = new ObjectInputStream(new FileInputStream(f))) {
            Map<String, Lte> lte = (Map<String, Lte>) in.readObject();
            Map<String, TreeMap<Integer, GsmSysInfo.Si2quater>> si2q = (Map<String, TreeMap<Integer, GsmSysInfo.Si2quater>>) in.readObject();
            for (Map.Entry<String, Lte> e : lte.entrySet()) LTE.putIfAbsent(e.getKey(), e.getValue());
            for (Map.Entry<String, TreeMap<Integer, GsmSysInfo.Si2quater>> e : si2q.entrySet()) GsmIdleScan.SI2Q_CACHE.putIfAbsent(e.getKey(), e.getValue());
            try {
                for (Map.Entry<Integer, UeProfile> e : ((Map<Integer, UeProfile>) in.readObject()).entrySet()) UeProfile.SAVED.putIfAbsent(e.getKey(), e.getValue());
            } catch (java.io.EOFException e) { /* Written before 2.22. */ }
            loadStatus = "загружен " + f.length() + " байт" + restored;
        } catch (Exception | LinkageError e) {
            loadStatus = "ошибка чтения: " + e;            // an old or damaged file: start afresh
        }
    }

    private static synchronized void saveIds(File dir) {
        NasIds.changed = false;
        File f = new File(dir, PRIVATE), tmp = new File(dir, PRIVATE + ".tmp");
        try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(tmp))) { out.writeObject(new HashMap<>(NasIds.SAVED)); }
        catch (Exception | LinkageError e) { tmp.delete(); return; }
        if (!tmp.renameTo(f)) tmp.delete();
    }

    static synchronized void save(File dir) {
        if (NasIds.changed) saveIds(dir);
        File f = new File(dir, FILE), tmp = new File(dir, FILE + ".tmp");
        try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(tmp))) {
            out.writeObject(new HashMap<>(LTE));
            Map<String, TreeMap<Integer, GsmSysInfo.Si2quater>> si2q = new HashMap<>();
            for (Map.Entry<String, TreeMap<Integer, GsmSysInfo.Si2quater>> e : GsmIdleScan.SI2Q_CACHE.entrySet()) si2q.put(e.getKey(), new TreeMap<>(e.getValue()));
            out.writeObject(si2q);
            out.writeObject(new HashMap<>(UeProfile.SAVED));
        } catch (Exception | LinkageError e) {
            tmp.delete();
            saveStatus = "ошибка записи: " + e;
            return;
        }
        if (!tmp.renameTo(f)) { tmp.delete(); saveStatus = "не переименован: " + f; return; }
        savedMs = System.currentTimeMillis();
        String copy;
        try {
            String out = ModemFilter.su("mkdir -p /sdcard/Download/RadioLab && cp '" + f + "' " + SHARED + " && echo ok", 10, 512);
            copy = out.contains("ok") ? ", копия в Download/RadioLab" : ", копия не записана: " + out.trim();
        } catch (Exception e) { copy = ", копия не записана: " + e; }
        saveStatus = "сохранено " + LTE.size() + " LTE, " + GsmIdleScan.SI2Q_CACHE.size() + " 2G, " + f.length() + " байт" + copy;
    }

    static int lteCells() { return LTE.size(); }
    static int gsmCells() { return GsmIdleScan.SI2Q_CACHE.size(); }
}
