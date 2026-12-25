package dev.hardscan.radio;

public final class QosAskedTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    private static ModemLock.Reply reply(boolean ok, String line) { ModemLock.Reply r = new ModemLock.Reply("AT+CGEQOSRDP=0"); r.ok = ok; if (line != null) r.lines.add(line); return r; }
    public static void main(String[] a) {
        QosAsked.Told t = QosAsked.read(java.util.Arrays.asList(reply(true, "+CGEQOSRDP: 1,5,,,,,64000,32000"), reply(true, "+CGEQOSRDP: 0,9,,,,,150000,50000"), reply(false, null)));
        check(t.data.qci == 9 && t.data.ambr[0] == 150000 && t.data.ambr[1] == 50000 && t.ims.qci == 5 && t.ims.ambr[1] == 32000, "by QCI, not by order");
        t = QosAsked.read(java.util.Arrays.asList(reply(false, null), reply(true, "+CGEQOSRDP: 1,5,,,,,64000,32000"), reply(true, "+CGEQOSRDP: 2,8,,,,,150000,50000")));
        check(t.data.qci == 8 && t.ims.qci == 5, "data opened again under another number");
        check(QosAsked.read(java.util.Arrays.asList(reply(false, null), reply(true, "+CGEQOSRDP: 0,0,,,,,0,0"), reply(true, "+CGEQOSRDP: 0,9"))) == null, "nothing told");
        t = QosAsked.read(java.util.Collections.singletonList(reply(true, "+CGEQOSRDP: 0,8")));
        check(t == null, "short");
        t = QosAsked.read(java.util.Collections.singletonList(reply(true, "+CGEQOSRDP: 0,8,,,,,,")));
        check(t.data.qci == 8 && t.data.ambr == null && "n/a".equals(QosAsked.better("n/a", t.data)), "no AMBR");
        t = QosAsked.read(java.util.Collections.singletonList(reply(true, "+CGEQOSRDP: 0,8,,,,,150000,50000")));
        String now = LteNas.ambrText(new long[]{150000, 50000});
        check(QosAsked.better(null, t.data).equals(now) && QosAsked.better("1 / 1 ↺ 01.02", t.data).equals(now) && QosAsked.better("7 / 7", t.data).equals("7 / 7") && QosAsked.better("7 / 7", null).equals("7 / 7"), "a message of this capture stays");
        String[][] rows = {{"Default", "5", "6", "Active", "x", "n/a", "n/a"}, {"n/a", "n/a", "n/a", "n/a", "n/a", "n/a", "n/a"}, {"n/a", "n/a", "n/a", "n/a", "n/a", "n/a", "n/a"}};
        QosAsked.fill(rows, t);
        check(rows[0][5].equals("n/a") && rows[1][0].equals("Default") && rows[1][1].equals("8") && rows[1][5].equals(now) && rows[2][0].equals("n/a"), "a free row for a connection not seen");
        QosAsked.fill(rows, t);
        check(rows[2][0].equals("n/a"), "once");
        String[][] other = {{"Default", "9", "5", "Active", "x", "7 / 7 ↺ 01.02", "n/a"}};
        QosAsked.fill(other, t);
        check(other[0][1].equals("8") && other[0][5].equals(now), "a saved row takes both");
        String[][] fresh = {{"Default", "9", "5", "Active", "x", "7 / 7", "n/a"}};
        QosAsked.fill(fresh, t);
        check(fresh[0][1].equals("9") && fresh[0][5].equals("7 / 7"), "a row of this capture");
        System.out.println("QosAskedTest OK");
    }
}
