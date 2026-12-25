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
    public static void main(String[] a) {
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
        List<String> back = ModemLock.free(kept, held);
        check(back.toString().equals("[AT+EMMCHLCK=0, AT+ERAT=22,128, AT+EPBSEH=" + HW + ", AT+ECASW=1]"), "back " + back);
        check(ModemLock.free(null, held).get(2).equals("AT+EPBSEH=" + HW), "every band when the first state is unknown");
        check(ModemLock.kept(null) == null && ModemLock.keep(new ModemLock.State()).equals(";;"), "nothing kept");

        String[] e = new String[1];
        check(ModemLock.replies("error=other_sim\n", e).isEmpty() && e[0].contains("не за эту SIM"), "other SIM " + e[0]);
        check(ModemLock.title(ModemLock.LTE, 7).equals("B7 / 2600") && ModemLock.title(ModemLock.NR, 78).equals("n78 / 3500") && ModemLock.title(ModemLock.LTE, 14).equals("B14") && ModemLock.title(0, 900).equals("900 МГц"), "titles");
        check(ModemLock.spied("x AT> AT+EMMCHLCK=1,7,0,1300,77,3 [y]\nAT+CIMI\n[AT+ERAT=3,0]\nAT+ERAT=3,0").equals("AT+EMMCHLCK=1,7,0,1300,77,3\nAT+ERAT=3,0"), "spied");
        System.out.println("ModemLockTest OK");
    }
}
