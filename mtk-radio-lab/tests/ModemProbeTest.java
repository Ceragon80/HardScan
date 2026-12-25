package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.List;

public final class ModemProbeTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    public static void main(String[] a) throws Exception {
        // Reading only: nothing with a value.
        for (String c : ModemProbe.COMMANDS) check(c.matches("AT\\+[A-Z0-9]+(\\?|=\\?)?"), c);
        List<String> asked = new ArrayList<>();
        String out = ModemProbe.run(part -> {
            StringBuilder b = new StringBuilder();
            for (String c : part) {
                asked.add(c);
                b.append("> ").append(c).append('\n');
                if (c.equals("AT+ENBR?")) return b.append("error=no_answer\n").toString();
                if (c.equals("AT+ECAINFO?")) b.append("+CME ERROR: 100\n= ERROR\n"); else b.append("+X: 1,310260123456789,10.1.2.3\n= OK\n");
            }
            return b.toString();
        }, (d, n) -> {});
        check(asked.size() == ModemProbe.COMMANDS.length && new java.util.HashSet<>(asked).size() == asked.size(), "each asked once");
        check(out.startsWith("Ответили: " + (asked.size() - 2) + " из " + asked.size()) && out.contains("> AT+ENBR?\n= молчит\n> AT+EEUTRACELLS?\n+X: 1,<скрыто>,<адрес>\n= OK") && out.contains("> AT+ECAINFO?\n+CME ERROR: 100\n= ERROR"), out);
        int[] calls = {0};
        out = ModemProbe.run(part -> { calls[0]++; return "> " + part.get(0) + "\nerror=no_answer\n"; }, (d, n) -> {});
        check(calls[0] == 2 && out.contains("перестал отвечать"), "a dead channel is not asked on");
        boolean told = false;
        try { ModemProbe.run(part -> "error=other_sim\n", (d, n) -> {}); } catch (java.io.IOException e) { told = e.getMessage().contains("не за эту SIM"); }
        check(told, "the channel is closed");
        check(ModemProbe.clean("+EPBSEH: \"0000009A\",\"000800D5000000A000000002\" -95.5 1.2.3").equals("+EPBSEH: \"0000009A\",\"000800D5000000A000000002\" -95.5 1.2.3"), "values stay");
        check(ModemProbe.clean("\"+70000000000\" 2001:db8:1:2::5").equals("\"<скрыто>\" <адрес>"), ModemProbe.clean("\"+70000000000\" 2001:db8:1:2::5"));
        System.out.println("ModemProbeTest OK");
    }
}
