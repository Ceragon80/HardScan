package dev.hardscan.radio;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Small decoder-owned snapshot for the expert LTE procedure pages; never mixes modem stacks. */
final class ExpertLteEvents {
    private static final String NA = "n/a";
    static final ExpertLteEvents EMPTY = new ExpertLteEvents(null,0);
    private final String[][] rach = new String[2][];
    private final String[][][] sessions = new String[2][3][7];
    private final List<List<String>> signaling;

    private ExpertLteEvents(L1CellScan cells,long now) {
        signaling = cells==null ? java.util.Arrays.asList(Collections.emptyList(), Collections.emptyList())
            : java.util.Arrays.asList(Collections.unmodifiableList(cells.ota.expertSignal(0)),
            Collections.unmodifiableList(cells.ota.expertSignal(1)));
        for (int slot=0;slot<2;slot++) {
            rach[slot] = cells==null ? new String[13] : cells.icd.expertRach(slot,now,cells.ota);
            for (int i=0;i<rach[slot].length;i++) if(rach[slot][i]==null) rach[slot][i]=NA;
            for (String[] session:sessions[slot]) java.util.Arrays.fill(session,NA);
            if(cells==null) continue;
            int i=0;
            for (Map.Entry<Integer,Integer> bearer:cells.ota.expertBearers(slot).entrySet()) {
                if (i==sessions[slot].length) break;
                String[] row=sessions[slot][i++];
                row[1]=Integer.toString(bearer.getValue());
                row[2]=Integer.toString(bearer.getKey());
                // Activation/modify requests do not prove the context is active, nor its APN, AMBR or IP.
            }
        }
    }

    static ExpertLteEvents capture(L1CellScan cells,long now) {
        return new ExpertLteEvents(cells,now);
    }

    String[] rach(int slot) { return rach[slot].clone(); }

    String[][] sessions(int slot) {
        String[][] rows=sessions[slot].clone();
        for(int i=0;i<rows.length;i++) rows[i]=rows[i].clone();
        return rows;
    }

    List<String> signaling(int slot) { return signaling.get(slot); }
}
