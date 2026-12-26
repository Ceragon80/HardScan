package dev.hardscan.radio;

import java.io.*;
import java.util.*;

/**
 * Plays a recording through the code of the app and prints, second by second, what one SIM shows, and all its events.
 *   java -Dstdout.encoding=UTF-8 -cp CLASSES:run.jar dev.hardscan.radio.Replay raw.bin [1|2]
 * CLASSES is the folder check.sh names. Run from mtk-radio-lab. Add to state() the field you are looking for.
 */
public class Replay {
    static String state(RadioState.Snap s, int slot) {
        RadioState.Sim m = s.sims[slot];
        NrCheck.View v = s.nrCheck[slot];
        return m.tech + " rrc " + m.rrc + (v == null ? "" : " | 5G " + (v.code < 0 ? "?" : NrCheck.SHORT[v.code]) + (v.why == null ? "" : " · " + v.why) + " · подключений " + v.legs);
    }
    public static void main(String[] a) throws Exception {
        int slot = a.length > 1 ? Integer.parseInt(a[1]) - 1 : 0;
        RrcTree.shared = new RrcTree(new FileInputStream("assets/lte_rrc.bin"));
        RrcTree.nr = new RrcTree(new FileInputStream("assets/nr_rrc.bin"));
        DmfTrace t = new DmfTrace(new StringWriter() { public void write(String s) {} public void write(char[] c, int o, int l) {} }, false);
        long[] first = {-1}, second = {-1};
        java.util.function.LongSupplier now = () -> { long k = t.cells.ota.tick; if (k < 0) return 0; if (first[0] < 0) first[0] = k; return Math.max(0, Math.round((k - first[0]) / 15.625)); };
        String[] last = {""};
        Map<String, Integer> events = new TreeMap<>();
        Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        try (InputStream in = new BufferedInputStream(new FileInputStream(a[0]), 1 << 20)) {
            t.live(in, now::getAsLong, (x, q, l, c, ca, av, cm, ul, pp, cf, id, sec) -> {
                long n = now.getAsLong();
                if (n / 1000 == second[0]) return;
                second[0] = n / 1000;
                RadioState.Snap s = RadioState.merge(RadioState.update(t.cells, null, 0, n), null, 0, n);
                for (LteEvents.Event e : t.cells.events.lte.of(slot)) if (seen.add(e)) events.merge(e.name, 1, Integer::sum);
                String z = state(s, slot);
                if (!z.equals(last[0])) { System.out.println(n / 1000 + " с  " + z); last[0] = z; }
            });
        } catch (EOFException e) { /* the end of the recording */ }
        System.out.println("События: " + events);
    }
}
