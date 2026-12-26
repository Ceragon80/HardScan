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
        ModemLock.Reply tai = new ModemLock.Reply("AT+CRSM=176,28643,0,0,18"), bar = new ModemLock.Reply("AT+CRSM=176,28539,0,0,12");
        tai.ok = bar.ok = true;
        tai.lines.add("+CRSM: 144,0,\"0BF600F11012340A1122334400F110000100\"");
        bar.lines.add("+CRSM: 144,0,\"00F11000F220FFFFFFFFFFFF\"");
        ModemLock.Reply net = reply(true, "+CGCONTRDP: 0,5,\"net.example.mnc001.mcc001.gprs\",\"192.0.2.7.255.0.0.0\",\"192.0.2.8\",\"198.51.100.1\",\"198.51.100.2\",\"\",\"\",0,0,1400");
        net.lines.add("+CGCONTRDP: 0,5,\"net.example\",\"32.1.13.184.0.0.0.0.0.0.0.0.0.0.0.9.255.255.255.255.255.255.255.255.0.0.0.0.0.0.0.0\",\"\",\"198.51.100.1\"");
        net.lines.add("+CGCONTRDP: 1,6,\"ims\",\"\",\"\",\"\",\"\",\"203.0.113.4\",\"0.0.0.0\",1");
        t = QosAsked.read(java.util.Arrays.asList(reply(true, "+CGEQOSRDP: 0,9,,,,,150000,50000"), reply(true, "+CGEQOSRDP: 1,5,,,,,64000,32000"), net, reply(true, "+CIREP: 1,1"), tai, bar));
        check("net.example".equals(t.data.apn) && t.data.ebi == 5 && t.data.mtu == 1400 && t.data.dns.size() == 2 && t.data.ip.startsWith("192.0.2.7 · 2001:db8:"), "connection " + t.data.ip);
        check(t.ims.pcscf.toString().equals("[203.0.113.4]") && t.ims.ip == null && t.voice, "IMS");
        check(t.guti.group == 0x1234 && t.guti.code == 10 && t.guti.tmsi == 0x11223344L && t.forbidden.equals("001 01, 002 02"), "SIM " + t.forbidden);
        OtaScan.Ids own = new OtaScan.Ids();
        QosAsked.ids(own, t);
        check(own.guti == t.guti && own.gutiDate.equals(" · SIM") && own.pdns.get(5).apn.equals("net.example") && own.ims.pcscf.size() == 1, "nothing known");
        own = new OtaScan.Ids(); own.guti = new NasIds.Guti(); own.guti.code = 10; own.guti.tmsi = 0x11223344L;
        QosAsked.ids(own, t);
        check(own.guti.group == 0x1234 && own.gutiDate.isEmpty(), "the same number on the air");
        own = new OtaScan.Ids(); own.guti = new NasIds.Guti(); own.guti.code = 11;
        QosAsked.ids(own, t);
        check(own.guti.code == 11, "another number on the air");
        String[][] saved = {{"Default", "9", "7", "24.12", "x ↺ 24.12", "n/a", "n/a"}, {"n/a", "n/a", "n/a", "n/a", "n/a", "n/a", "n/a"}};
        QosAsked.fill(saved, t);
        check(saved[0][2].equals("5") && saved[0][3].equals("Active") && saved[0][4].equals("net.example") && saved[1][1].equals("5"), java.util.Arrays.deepToString(saved));
        QosAsked.antenna(t, 0, java.util.Collections.singletonList(reply(true, "+ERFTASAR: \"MML1_SIM1\",\"TA_SAR_LTE\",\"MMRF_UNI_BAND7\",\"MMRFD_ANT_INDEX_4\",1,2,3")), 5);
        check(t.antenna == 4 && t.antennaBand == 7 && t.antennaMs == 5, "antenna");
        QosAsked.antenna(t, 0, java.util.Collections.singletonList(reply(true, "+ERFTASAR: 1,1,1,3,80")), 6);
        QosAsked.antenna(t, 1, java.util.Collections.singletonList(reply(true, "+ERFTASAR: \"MML1_SIM1\",\"TA_SAR_LTE\",\"MMRF_UNI_BAND3\",\"MMRFD_ANT_INDEX_1\",1,2,3")), 7);
        check(t.antennaMs == 5, "no antenna, of the other SIM");
        check(IcdNative.bundled(620, 480, true) && IcdNative.bundled(620, 480, false) && !IcdNative.bundled(621, 480, false) && !IcdNative.bundled(620, 60, true) && !IcdNative.bundled(8, 7, false), "bundles");
        check(Math.abs(IcdNative.repeats(620, 480, true) - 9.68) < .01 && IcdNative.repeats(400, 300, true) == 0 && IcdNative.repeats(50, 5, false) == 10, "repeats");
        tai.lines.set(0, "+CRSM: 144,0,\"0BF600F11012340A1122334400F110000101\"");
        bar.lines.set(0, "+CRSM: 106,130");
        check(QosAsked.read(java.util.Arrays.asList(tai, bar, reply(true, "+CIREP: 1"))) == null, "not in use, no file");
        ModemLock.Reply hard = new ModemLock.Reply("AT+EPBSEH=?"); hard.ok = true; hard.lines.add("+EPBSEH: \"0000009a\",\"000400bb\",\"0000004500000001\",\"00000001\"");
        check(QosAsked.read(java.util.Collections.singletonList(hard)).bands.equals("1,3,7,33"), "bands");
        check(QosAsked.read(java.util.Arrays.asList(net, hard)).shape.equals("111111100111 111101 1110000111"), QosAsked.read(java.util.Arrays.asList(net, hard)).shape);
        for (String c : QosAsked.ASK) check(c.matches("AT\\+EPBSEH=\\?|AT\\+CGEQOSRDP=[0-7]|AT\\+CGCONTRDP|AT\\+CIREP\\?|AT\\+CRSM=176,\\d+,0,0,\\d+"), c);
        System.out.println("QosAskedTest OK");
    }
}
