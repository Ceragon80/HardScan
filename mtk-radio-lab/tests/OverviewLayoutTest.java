package dev.hardscan.radio;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class OverviewLayoutTest {
    private static RadioState.Snap sample(int slot, boolean modem, long now, int eci, int pci) {
        RadioState.Snap s=new RadioState.Snap();
        s.fromModem=modem; s.nowMs=now;
        RadioState.Sim m=s.sims[slot];
        m.tech="LTE"; m.slot=slot; m.android=!modem; m.earfcn=1724;
        m.pci=pci; m.eci=eci; m.tac=8029; m.networkCode="250 01";
        m.pcellMs=now; m.identitySince=500; m.displaySince=500;
        return s;
    }

    private static final String EM_MAC = "TA · модем (EM MAC)", UNBOUND_EM = "EM MAC · SIM не определена";
    private static final String[] FIXED = {EM_MAC,UNBOUND_EM,"Timing Advance · модем","Timing Advance · Android","TA · ответ RAR","MAC UL · последнее окно 100 мс","RSRP","Скорость",
            "Сигнал: RSRP и SINR","PUSCH, дБм","PUCCH, дБм","Очередь UL (BSR)","Несущие · Android","События · обе SIM"};
    private final Map<String,Float> rows = new HashMap<>();
    private final List<String> all = new ArrayList<>();
    private final OverviewHistory history = new OverviewHistory();
    private final GraphPainter painter=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(), new Class[]{GraphPainter.class}, (obj,m,args)->{
        if(m.getName().equals("text")) { rows.put((String)args[0],(Float)args[2]); all.add((String)args[0]); return ((String)args[0]).length()*(Float)args[3]/2; }
        if(m.getName().equals("measure")) return ((String)args[0]).length()*(Float)args[1]/2;
        return null;
    });
    private Map<String,Float> draw(RadioState.Snap s,int slot,int width) {
        rows.clear(); all.clear(); history.update(s);
        RadioGraph.draw(painter,s,width,1,"Нет свежих данных",slot,false,history);
        Map<String,Float> positions=new HashMap<>();
        for(String key:FIXED){
            if(!rows.containsKey(key)) throw new AssertionError("Missing row: "+key+" "+all);
            positions.put(key,rows.get(key));
        }
        return positions;
    }

    private void emRow(String label, String expected) {
        int row=all.indexOf(label);
        if(row < 0 || !expected.equals(all.get(row+1))) throw new AssertionError(label+" "+all);
    }

    private void checkEmMac(int width) {
        RadioState.Snap modem=sample(0,true,1200,1025,54);
        modem.sims[0].emMacTa=0;
        modem.sims[0].emMacTaAt=1100;
        modem.unassignedEmTa=new EmLteScan.Sample(1150,7,525,54);
        Map<String,Float> expected=draw(modem,0,width);
        if(!all.contains("Сота EM MAC · EARFCN / PCI 525 / 54")) throw new AssertionError(all);
        emRow(EM_MAC,"0");
        emRow(UNBOUND_EM,"7");
        if(!expected.equals(draw(modem,1,width))) throw new AssertionError("SIM layout changed");
        emRow(EM_MAC,"—");
        emRow(UNBOUND_EM,"7");
        modem.nowMs=6200;
        if(!expected.equals(draw(modem,0,width))) throw new AssertionError("Age changed layout");
        emRow(EM_MAC,"0 ↺5с");
        emRow(UNBOUND_EM,"7 ↺5с");
        modem.sims[0].emMacTaAt=6300; // clock-inconsistent reports cannot be current or historical
        draw(modem,0,width);
        emRow(EM_MAC,"—");
        RadioState.Snap next=sample(0,true,7200,2048,55);
        if(!expected.equals(draw(next,0,width))) throw new AssertionError("New cell changed layout");
        emRow(EM_MAC,"—");
        emRow(UNBOUND_EM,"—");
        RadioState.Snap android=sample(0,false,8200,2048,55);
        android.sims[0].emMacTa=3; android.sims[0].emMacTaAt=8100;
        android.unassignedEmTa=new EmLteScan.Sample(8100,7,525,54);
        if(!expected.equals(draw(android,0,width))) throw new AssertionError("Source changed layout");
        emRow(EM_MAC,"—");
        emRow(UNBOUND_EM,"—");
        if(all.contains("Сота EM MAC · EARFCN / PCI 525 / 54")) throw new AssertionError(all);
    }

    private void check(int width) {
        RadioState.Snap full=sample(0,true,1200,1025,54);
        full.sims[0].rssi=-80; full.sims[0].blerDl=0; full.sims[0].ta="7"; full.sims[0].taAt=1000;
        full.sims[0].plmn="Очень длинное название оператора"; full.sims[0].dlMbps=0;
        full.sims[0].broadcast=java.util.Arrays.asList("250-01","250-11 (зарезервирована)"); full.sims[0].broadcastUntil=2000;
        full.events.add("Первое событие"); full.events.add("Следующее событие");
        RadioState.Snap android=sample(0,false,1300,604,55);
        android.sims[0].ta="0 ≈ 0 м"; android.sims[0].taAt=1300;
        full.androidReference[0]=android.sims[0];
        full.sims[0].rlcUl="150 Б\nПовторы 0%";
        Map<String,Float> expected=draw(full,0,width);
        if(!all.contains("7") || !all.contains("0 ≈ 0 м") || !all.contains("Сота Android · EARFCN / PCI 1724 / 55")) throw new AssertionError(all);

        RadioState.Snap gap=sample(0,true,6200,1025,54);
        gap.sims[0].lastTa="7"; gap.sims[0].lastTaAt=1000;
        if(!expected.equals(draw(gap,0,width)) || !all.contains("7 ↺5с") || !all.contains("-80 ↺5с") || !all.contains("0 ↺5с"))
            throw new AssertionError(all+" positions="+rows);
        if(!expected.equals(draw(gap,1,width)) || all.contains("-80 ↺5с") || all.contains("7 ↺5с")) throw new AssertionError("SIM "+all);
        RadioState.Snap newCell=sample(0,true,7200,2048,54); // even if PCI and EARFCN are reused
        if(!expected.equals(draw(newCell,0,width)) || all.contains("-80 ↺6с")) throw new AssertionError("Cell "+all);
        newCell.sims[0].rssi=-91; draw(newCell,0,width);
        android.nowMs=8200; android.sims[0].pcellMs=8200;
        if(!expected.equals(draw(android,0,width)) || all.contains("-91 ↺1с")) throw new AssertionError("Source "+all);
        android.sims[0].rssi=-73; draw(android,0,width);
        RadioState.Snap empty = new RadioState.Snap();
        empty.nowMs=9200;
        if(!expected.equals(draw(empty,0,width)) || all.contains("-73 ↺1с")) throw new AssertionError("Empty "+all);
        android.nowMs=10200; android.sims[0].pcellMs=10200; android.sims[0].rssi=RadioState.NONE;
        if(!expected.equals(draw(android,0,width)) || all.contains("-73 ↺2с")) throw new AssertionError("Reconnect "+all);
    }

    public static void main(String[] args) {
        new OverviewLayoutTest().check(320);
        new OverviewLayoutTest().check(392);
        new OverviewLayoutTest().checkEmMac(320);
        new OverviewLayoutTest().checkEmMac(392);
        System.out.println("PASS fixed overview positions; TA, zero, aged values; SIM, cell and source boundaries");
    }
}
