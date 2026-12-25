package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.List;

public final class ModemProbeTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    private static void said(String line, String want) { check(String.join("|", ModemProbe.read(line)).equals(want), line + " → " + ModemProbe.read(line)); }
    public static void main(String[] a) throws Exception {
        // Reading only: a value is the number of a table or of a context.
        for (String c : ModemProbe.COMMANDS) check(c.matches("AT\\+[A-Z0-9]+\\??|AT\\+EDMFAPP=6,[1-7]|AT\\+C(GE|5G)QOSRDP=[0-7]"), c);
        List<String> asked = new ArrayList<>();
        String out = ModemProbe.run(part -> {
            StringBuilder b = new StringBuilder();
            for (String c : part) {
                asked.add(c);
                b.append("> ").append(c).append('\n');
                if (c.equals("AT+ERFTASAR?")) return b.append("error=no_answer\n").toString();
                if (c.equals("AT+ECAINFO?")) b.append("+CME ERROR: 100\n= ERROR\n"); else b.append("+X: 1,310260123456789,10.1.2.3\n= OK\n");
            }
            return b.toString();
        }, (d, n) -> {});
        check(asked.size() == ModemProbe.COMMANDS.length && new java.util.HashSet<>(asked).size() == asked.size(), "each asked once");
        check(out.startsWith("Ответили: " + (asked.size() - 2) + " из " + asked.size()) && out.contains("> AT+ERFTASAR?\n= молчит\n> AT+ETHERMAL?\n+X: 1,<скрыто>,<адрес>\n= OK") && out.contains("> AT+ECAINFO?\n+CME ERROR: 100\n= ERROR"), out);
        int[] calls = {0};
        out = ModemProbe.run(part -> { calls[0]++; return "> " + part.get(0) + "\nerror=no_answer\n"; }, (d, n) -> {});
        check(calls[0] == 2 && out.contains("перестал отвечать"), "a dead channel is not asked on");
        boolean told = false;
        try { ModemProbe.run(part -> "error=other_sim\n", (d, n) -> {}); } catch (java.io.IOException e) { told = e.getMessage().contains("не за эту SIM"); }
        check(told, "the channel is closed");
        check(ModemProbe.clean("+EPBSEH: \"0000009A\",\"000800D5000000A000000002\" -95.5 1.2.3").equals("+EPBSEH: \"0000009A\",\"000800D5000000A000000002\" -95.5 1.2.3"), "values stay");
        check(ModemProbe.clean("\"+70000000000\" 2001:db8:1:2::5").equals("\"<скрыто>\" <адрес>"), ModemProbe.clean("\"+70000000000\" 2001:db8:1:2::5"));
        said("+ECAINFO: 1,150,0,0,0,0", "Агрегация LTE: не настроена · 15 МГц");
        said("+ECAINFO: 2,150,200,14,0,0", "Агрегация LTE: работает · 15 + 20 + 1.4 МГц");
        said("+CGEQOSRDP: 1,9,0,0,0,0,150000,50500", "Подключение 1: QCI 9 · AMBR 150/50.5 Мбит/с");
        said("+CGEQOSRDP: 2,1,24,24,,", "Подключение 2: QCI 1 · GBR 0.024/0.024 Мбит/с");
        said("+EDMFAPP: 6,3,2,0,2,41,5,9,9,66,41040,1,1,41,5,0,0,66,40842,1,0,2,41,5,66,41040,0,0",
            "LTE DL 1: B41 · EARFCN 41040 · PCI 66|LTE DL 2: B41 · EARFCN 40842 · PCI 66|LTE UL 1: B41 · EARFCN 41040 · PCI 66");
        said("+EDMFAPP: 6,3,1,0,2,3,4,9,10,327,1725,1,0,2,3,4,327,19725,1,0,2,28,1,11,0,903,153630,1,0,2,28,1,903,141664",
            "LTE DL 1: B3 · EARFCN 1725 · PCI 327|LTE UL 1: B3 · EARFCN 19725 · PCI 327|5G DL 1: n28 · NR-ARFCN 153630 · PCI 903|5G UL 1: n28 · NR-ARFCN 141664 · PCI 903");
        said("+EDMFAPP: 6,3,2,0,2,41,5,9", "");
        said("+EDMFAPP: 6,3,99,0", "");
        said("+EDMFAPP: 6,6,7,-97,-95,-93,0", "Антенны LTE: -97 / -95 / -93 / – дБм");
        said("+ECELL: 1,7,\"000000001\"", "");
        System.out.println("ModemProbeTest OK");
    }
}
