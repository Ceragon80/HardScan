package dev.hardscan.radio;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

public final class ModemLockTest {
    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
    private static final String HW = "\"0000009A\",\"00000093\",\"000800D5000000A000000002\",\"08000045000000000000300000000000\"";
    private static ModemLock.State read(String rat, String bands, String lock, String ca) {
        String[] e = new String[1];
        ModemLock.State s = ModemLock.state(ModemLock.replies("> AT+ERAT?\n" + rat + "\n= OK\n> AT+EPBSEH=?\n+EPBSEH: " + HW + "\n= OK\n> AT+EPBSEH?\n+EPBSEH: " + bands
            + "\n= OK\n> AT+EMMCHLCK?\n" + lock + "\n= OK\n> AT+ECASW?\n" + ca, e));
        check(e[0] == null, "no error");
        return s;
    }
    private static List<String> first(List<String[]> l) { List<String> o = new java.util.ArrayList<>(); for (String[] s : l) o.add(s[0]); return o; }
    /** The calls of ITelephony as RadioTool finds them, with a parameter it does not know. */
    public static final class Phone {
        boolean on = true; int fail, lag; String said = "";
        public boolean isRadioOnForSubscriberWithFeature(int sub, String who, String feature) { check(sub == 4 && who != null, "caller"); return on || lag-- > 0; }
        boolean falls;
        public boolean rebootModem(int slot) { check(slot == 0, "slot"); if (falls) on = false; return false; }
        public boolean setRadioForSubscriber(int sub, boolean v) {
            said += v ? "on " : "off ";
            if (v && fail-- > 0) throw new IllegalStateException("busy");
            on = v; return true;
        }
        public List<android.telephony.RadioAccessSpecifier> getSystemSelectionChannels(int sub) {
            return java.util.Arrays.asList(new android.telephony.RadioAccessSpecifier(1, new int[]{3}, null), new android.telephony.RadioAccessSpecifier(3, new int[]{7}, new int[]{3250, 1300}));
        }
    }
    public static void main(String[] a) throws Exception {
        ModemLock.State open = read("+ERAT: 7,0,22,128", HW, "+EMMCHLCK: 0", "+ECASW: 1\n= OK");
        check(open.text().equals("Сеть: 2G+3G+4G+5G\n2G: все диапазоны\n3G: все диапазоны\n4G: все диапазоны\n5G: все диапазоны\nЧастота и сота: не заблокированы\nАгрегация 4G: включена"), open.text());
        Set<Integer> lte = ModemLock.bandsOf(ModemLock.LTE, open.hardware.get(2));
        check(lte.toString().equals("[1, 3, 5, 7, 8, 20, 38, 40, 66]"), "lte " + lte);
        check(ModemLock.bandsOf(0, "0000009A").toString().equals("[850, 900, 1800, 1900]"), "gsm");
        check(ModemLock.bandsOf(3, open.hardware.get(3)).toString().equals("[1, 3, 7, 28, 77, 78]"), "nr " + ModemLock.bandsOf(3, open.hardware.get(3)));
        for (int f = 0; f < 4; f++) check(ModemLock.hex(f, ModemLock.bandsOf(f, open.hardware.get(f)), open.hardware.get(f).length()).equals(open.hardware.get(f)), "round trip " + f);

        String b7 = ModemLock.bands(open.bands, ModemLock.LTE, new TreeSet<>(java.util.Arrays.asList(7)));
        check(b7.equals("AT+EPBSEH=\"0000009A\",\"00000093\",\"000000400000000000000000\",\"08000045000000000000300000000000\""), b7);
        boolean refused = false;
        try { ModemLock.bands(open.bands, 2, new TreeSet<>()); } catch (IllegalArgumentException e) { refused = true; }
        check(refused, "no bands at all is not sent");
        ModemLock.State held = read("+ERAT: 7,0,3,0", b7.substring(10), "+EMMCHLCK: 1,7,0,1300,77,3", "+CME ERROR: 100\n= ERROR");
        check(Boolean.TRUE.equals(ModemLock.holds(b7, held)) && Boolean.FALSE.equals(ModemLock.holds(b7, open)), "bands read back");
        check(held.aggregation == null && ModemLock.holds("AT+ECASW=0", held) == null, "no answer is not a no");
        check(held.brief(open).equals("только 4G · 4G B7 · 4G EARFCN 1300 PCI 77"), held.brief(open));
        check(open.brief(open).isEmpty(), "nothing held");

        String[] c = ModemLock.cell(ModemLock.LTE, 1300, 77);
        check(c[0].equals("AT+EMMCHLCK=1,7,0,1300,77,3") && c[1].equals("AT+EMMCHLCK=1,7,0,1300,77"), c[0]);
        check(Boolean.TRUE.equals(ModemLock.holds(c[0], held)) && Boolean.FALSE.equals(ModemLock.holds(c[0].replace("77", "78"), held)) && Boolean.FALSE.equals(ModemLock.holds(ModemLock.FREE_CELL, held)), "cell read back");
        c = ModemLock.cell(ModemLock.LTE, 1300, -1);
        check(c[0].equals("AT+EMMCHLCK=1,7,0,1300,-1,3") && c[1].equals("AT+EMMCHLCK=1,7,0,1300"), "channel " + c[0]);
        check(ModemLock.cell(ModemLock.NR, 627264, 5)[0].equals("AT+EMMCHLCK=1,11,0,627264,5,3") && ModemLock.cell(ModemLock.GSM, 77, -1)[0].equals("AT+EMMCHLCK=1,0,0,77")
            && ModemLock.cell(ModemLock.UMTS, 10700, 9)[0].equals("AT+EMMCHLCK=1,2,0,10700,9"), "2G 3G 5G");
        check(ModemLock.cellText(new int[]{1, 7, 0, 1300, 65535, 0}).equals("4G EARFCN 1300 (только в ожидании)"), "whole channel");
        check(ModemLock.wrong(ModemLock.LTE, 1300, 504) != null && ModemLock.wrong(ModemLock.LTE, 1300, -1) == null && ModemLock.wrong(ModemLock.GSM, 1024, -1) != null, "limits");

        ModemLock.State kept = ModemLock.kept(ModemLock.keep(open));
        List<String> back = first(ModemLock.free(kept, held));
        check(back.toString().equals("[AT+EMMCHLCK=0, AT+ERAT=22,128, AT+EPBSEH=" + HW + "]"), "back " + back);
        check(ModemLock.free(null, held).get(2)[0].equals("AT+EPBSEH=" + HW), "every band when the first state is unknown");
        List<String> locked = first(ModemLock.free(ModemLock.kept(ModemLock.keep(held)), held));
        check(locked.get(1).equals("AT+ERAT=22,128") && locked.get(2).equals("AT+EPBSEH=" + HW), "a lock that was there before the first one goes too " + locked);
        check(ModemLock.widens("AT+EPBSEH=" + HW, held) && !ModemLock.widens(b7, open) && !ModemLock.widens(b7, held) && !ModemLock.widens("AT+ERAT=22,128", held), "wider");
        check(ModemLock.kept(null) == null && ModemLock.keep(new ModemLock.State()).equals(";;"), "nothing kept");

        String[] e = new String[1];
        check(ModemLock.replies("error=other_sim\n", e).isEmpty() && e[0].contains("не за эту SIM"), "other SIM " + e[0]);
        check(ModemLock.title(ModemLock.LTE, 7).equals("B7 / 2600") && ModemLock.title(ModemLock.NR, 78).equals("n78 / 3500") && ModemLock.title(ModemLock.LTE, 14).equals("B14") && ModemLock.title(0, 900).equals("900 МГц"), "titles");
        check(ModemLock.spied("x AT> AT+EMMCHLCK=1,7,0,1300,77,3 [y]\nAT+CIMI\n[AT+ERAT=3,0]\nAT+ERAT=3,0").equals("AT+EMMCHLCK=1,7,0,1300,77,3\nAT+ERAT=3,0"), "spied");

        // Five fields of now, four of what the modem can: the fifth is only shown, a command goes with four.
        ModemLock.State nsa = read("+ERAT: 7,0,3,0", HW + ",\"08000005000000000000300000000000\"", "+EMMCHLCK: 0", "+ECASW: 1\n= OK");
        check(nsa.fields() == 4 && nsa.text().contains("5G NSA: n1, n3, n28, n77, n78 (только чтение)"), nsa.text());
        check(ModemLock.bands(nsa.bands, ModemLock.LTE, new TreeSet<>(java.util.Arrays.asList(7))).equals(b7), "four fields");
        // 3G is closed: its bands change nothing until the network is let in.
        check(Boolean.FALSE.equals(ModemLock.lets(nsa, ModemLock.UMTS)) && Boolean.TRUE.equals(ModemLock.lets(nsa, ModemLock.LTE)) && Boolean.TRUE.equals(ModemLock.lets(open, ModemLock.NR)) && ModemLock.lets(null, 0) == null, "networks let in");
        check(ModemLock.only(ModemLock.UMTS).equals("AT+ERAT=1,0") && ModemLock.only(ModemLock.NR).equals("AT+ERAT=19,128"), "only one network");
        check(ModemLock.outside(nsa, ModemLock.UMTS, 10700) && !ModemLock.outside(nsa, ModemLock.LTE, 1300) && ModemLock.outside(held, ModemLock.LTE, 1300) && !ModemLock.outside(held, ModemLock.LTE, 3250) && !ModemLock.outside(open, ModemLock.GSM, 77), "outside of what is let in");
        check(ModemLock.cellNow(ModemLock.LTE, 1300, 7, -44).equals("4G B3 · EARFCN 1300 · PCI 7"), "the top of the scale is no level");

        String two = ModemLock.channels(ModemLock.LTE, java.util.Arrays.asList(3250, 1300));
        check("3:3,7:3250,1300".equals(two) && "6:78:640000".equals(ModemLock.channels(ModemLock.NR, java.util.Arrays.asList(640000))) && ModemLock.channels(ModemLock.LTE, java.util.Arrays.asList(250000)) == null, "channels " + two);
        open.channels = two;
        check(open.brief(open).equals("4G 3250, 1300") && open.text().contains("Несколько частот: 4G 3250, 1300"), open.text());
        check(Boolean.TRUE.equals(ModemLock.allowed(open, ModemLock.LTE, 1300, 5)) && Boolean.FALSE.equals(ModemLock.allowed(open, ModemLock.LTE, 130, 5)) && ModemLock.allowed(open, ModemLock.UMTS, 10700, 5) == null, "channels hold");
        check(Boolean.TRUE.equals(ModemLock.allowed(held, ModemLock.LTE, 1300, 77)) && Boolean.FALSE.equals(ModemLock.allowed(held, ModemLock.LTE, 1300, 78)) && Boolean.FALSE.equals(ModemLock.allowed(held, ModemLock.UMTS, 10700, 77)), "cell holds");
        held.lock = new int[]{1, 7, 0, 1300, 65535, 3};
        check(Boolean.TRUE.equals(ModemLock.allowed(held, ModemLock.LTE, 1300, 78)), "any cell of the channel");
        held.lock = new int[]{1, 11, 0, 640000, 5, 3};
        check(ModemLock.allowed(held, ModemLock.LTE, 1300, 78) == null, "5G beside 4G is not told");
        check(ModemLock.cellNow(ModemLock.LTE, 3250, 20, -88).equals("4G B7 · EARFCN 3250 · PCI 20 · -88 дБм"), "now");

        RadioState.Snap s = new RadioState.Snap(); s.nowMs = 5000;
        RadioState.Sim m = s.sims[1]; m.tech = "LTE"; m.earfcn = 1300; m.pci = 77; m.rsrp = -90;
        RadioState.Carrier scell = new RadioState.Carrier(); scell.active = true; scell.channel = 3250; scell.pci = 7; scell.rsrp = -99; m.carriers.add(scell);
        for (String l : new String[]{"1300/78", "3250/7", "77", "1300/79"}) { RadioState.Neighbour n = new RadioState.Neighbour(); n.label = l; n.level = l.endsWith("79") ? -95 : -101; m.neighbours.add(n); }
        s.nr[1] = new RadioState.NrCell(); s.nr[1].arfcn = 640000; s.nr[1].pci = 11; s.nr[1].ss[0] = -85;
        List<ModemLock.Heard> phone = java.util.Arrays.asList(new ModemLock.Heard(2, 1300, 78, -100, 0), new ModemLock.Heard(1, 10700, 9, -80, 2), new ModemLock.Heard(0, 77, 12, -70, 2), new ModemLock.Heard(3, Integer.MAX_VALUE, 5, -80, 2));
        StringBuilder t = new StringBuilder();
        for (ModemLock.Heard h : ModemLock.heard(s, 1, phone, 6000)) t.append(h.text()).append('\n');
        check(t.toString().equals("● 4G B3 · EARFCN 1300 · PCI 77 · -90 дБм · рабочая\n4G B7 · EARFCN 3250 · PCI 7 · -99 дБм · вторая несущая\n5G n78 · ARFCN 640000 · PCI 11 · -85 дБм · 5G в паре с 4G\n"
            + "4G B3 · EARFCN 1300 · PCI 79 · -95 дБм\n4G B3 · EARFCN 1300 · PCI 78 · -101 дБм\n3G B1 · UARFCN 10700 · PSC 9 · -80 дБм\n2G · ARFCN 77 · -70 дБм\n"), t.toString());
        check(ModemLock.heard(s, 1, phone, 60000).size() == 3 && ModemLock.heard(s, 0, phone, 6000).size() == 3 && ModemLock.heard(null, 0, phone, 0).size() == 3, "old, of the other SIM, without the modem");
        held.lock = new int[]{1, 7, 0, 1300, 77, 3};
        check(ModemLock.heard(s, 1, phone, 6000).get(0).locked(held) && !ModemLock.heard(s, 1, phone, 6000).get(3).locked(held), "the held cell is marked");

        String near = "3,7,\"000000001\",\"0001\",1,1,77,37,27,-416,-26,11,8,,0,1300,7,\"00FFFFFFF\",\"FFFF\",,,78,46,18,-478,-44,,10,,,1300,7,\"00FFFFFFF\",\"FFFF\",,,5,29,21,-448,-38,,5,,,100";
        List<ModemLock.Heard> cells = ModemLock.cells(near);
        check(cells.size() == 3 && cells.get(0).code == 77 && cells.get(0).level == -104 && cells.get(2).channel == 100 && cells.get(2).level == -112, "ECELL " + cells.size());
        check(ModemLock.cells(near.substring(2)).isEmpty() && ModemLock.cells("0").isEmpty() && ModemLock.cells(null).isEmpty(), "ECELL of another shape");
        check(ModemLock.doubt(cells, open, ModemLock.LTE, 1300, 78).startsWith("На этой же частоте PCI 77 сильнее на 15 дБ") || ModemLock.doubt(cells, open, ModemLock.LTE, 1300, 78).startsWith("На этой же частоте PCI 77 сильнее на 16 дБ"), ModemLock.doubt(cells, open, ModemLock.LTE, 1300, 78));
        check(ModemLock.doubt(cells, open, ModemLock.LTE, 1300, 77) == null && ModemLock.doubt(cells, open, ModemLock.LTE, 1300, -1) == null && ModemLock.doubt(cells, open, ModemLock.LTE, 1300, 9).contains("не слышит PCI 9")
            && ModemLock.doubt(cells, held, ModemLock.LTE, 1300, 9) == null, "doubts");
        check(ModemLock.doubt(java.util.Arrays.asList(new ModemLock.Heard(2, 100, 5, -119, 2)), open, ModemLock.LTE, 100, 5).equals("Сота слышна слабо: -119 дБм"), "faint");
        check(ModemLock.lost(held, cells, "0,2", "0").equals("модем слышит заданную: PCI 77, -104 дБм · 4G: ищет сеть") && ModemLock.lost(held, new java.util.ArrayList<>(), "0,3", "15").equals("модем не называет заданную соту среди слышимых · 4G: сеть отказала · код последнего отказа 15")
            && ModemLock.lost(open, cells, null, null).isEmpty(), ModemLock.lost(held, cells, "0,2", "0"));

        List<ModemLock.Heard> seen = new java.util.ArrayList<>(), low = java.util.Arrays.asList(new ModemLock.Heard(1, 10700, 9, -80, 0));
        check(ModemLock.recall(cells, seen, 1000) == cells && seen.size() == 3, "4G is heard now");
        List<ModemLock.Heard> back3 = ModemLock.recall(low, seen, 61000);
        check(back3.size() == 4 && back3.get(1).code == 77 && back3.get(1).rank == 3 && back3.get(1).at == 1000, "left 4G for 3G");
        check(ModemLock.recall(low, seen, 700000).size() == 1 && seen.isEmpty(), "too old");
        List<ModemLock.Heard> gsm = java.util.Arrays.asList(new ModemLock.Heard(0, 77, -1, -70, 0));
        check(ModemLock.doubt(gsm, open, ModemLock.GSM, 77, -1) == null && ModemLock.doubt(gsm, open, ModemLock.GSM, 12, -1).contains("не слышит частоту 12") && ModemLock.doubt(low, open, ModemLock.GSM, 12, -1) == null
            && ModemLock.doubt(low, open, ModemLock.LTE, 1300, 5) == null, "2G and another network");

        Phone p = new Phone(); RadioTool.phone = p;
        java.io.PrintStream tty = System.out; java.io.ByteArrayOutputStream told = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(told));
        p.falls = true; RadioTool.reboot(0, 4); p.on = true; p.falls = false; RadioTool.offTries = 160;
        RadioTool.reboot(0, 4);
        System.setOut(tty);
        check(told.toString().trim().split("\\s+").length == 2 && told.toString().startsWith("result=true") && told.toString().trim().endsWith("result=false"), "the modem says no: " + told);
        RadioTool.restart(4);
        check(p.on && p.said.equals("off on "), "restarted " + p.said);
        java.io.PrintStream screen = System.out; java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(out));
        p.lag = 45; RadioTool.restart(4); // Over 10 s, as in 2G.
        RadioTool.offTries = 2; p.lag = 5; RadioTool.restart(4); p.lag = 0;
        System.setOut(screen);
        check(out.toString().split("\\s+")[0].equals("result=true") && out.toString().trim().endsWith("result=false") && p.on, "a slow radio is waited for: " + out);
        p.said = ""; p.fail = 2; RadioTool.restart(4);
        check(p.on && p.said.equals("off on on on "), "asked again until it is on: " + p.said);
        check(RadioTool.read(4).equals("3:7:3250,1300"), RadioTool.read(4));
        System.out.println("ModemLockTest OK");
    }
}
