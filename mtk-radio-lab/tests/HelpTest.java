package dev.hardscan.radio;

import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;

/** Explanations of the parameters: the file, the search by name and by the place of the finger. */
public final class HelpTest {
    private static void check(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
    private static Help.Word word(String s,float left,float base) { return new Help.Word(s,left,left+7*s.length(),base-12,base+4); }
    private static String title(Help.Entry e) { return e==null?null:e.title; }

    /** Every name of the pages has its explanation; the pages without a modem draw them all with dashes. */
    private static void pages() {
        List<String> missing=new ArrayList<>();
        String[] net={"4G","2G","5G","3G"};
        String[][] must={{"Категория DL / UL","4×4 MIMO: диапазоны","256QAM UL: диапазоны","Агрегация DL / UL, до","CA с этим Band, до","CA с этим Band","5G при LTE (EN-DC)","CQI по полосе","PCell: полос хуже / лучше","RSRP · dBm","RS SINR","PUSCH TxPower · -","Rank 2 Usage","T300 · ответ на запрос RRC","T300 / T301","ECellID","Signaling Analysis","64QAM DL(%)","RB PCell · EM","Две SIM",
                "A3 · 1300","Заполнение пустыми битами DL","Размер блока DL, средний · SCell 1","Соседи 2G, измерены из LTE: ARFCN / BSIC · RSSI","LTE_RACH_Attempt_Failed","4G · Handover (RRC)","EPS · TAU"},
            {"BSIC","RxLev Full/Sub","C/I","T3212","2G · Assignment"},{"SS-RSRP","t-Reordering","Closed Loop","PA Supply","Freq Error · 1 kHz","Split Threshold","L3 SINR","SCG Release Cause","A2 · 5G 640000","NCI (hex)","5GS · Registration"},{"PSC","Ec/N0","Happy Rate","1a · добавить соту","6g · Rx-Tx ниже","3a · уход в 2G","Своя частота · Ec/N0","Соседи 3G, своя частота · PSC (28)","Соседи 3G, UARFCN 10700 · PSC (14)","Соседи 2G · ARFCN / BSIC (24)","ΔACK / ΔNACK / ΔCQI","BLER Target","3G · Cell Update","MM · Authentication"}};
        for(int i=0;i<4;i++)for(String s:must[i])if(Help.find(net[i],s)==null)missing.add(net[i]+" "+s);
        for(String s:new String[]{"Антенна 2 · Tx","Антенна 4","Звонок с уходом из 5G в 2G (CSFB)","Команда базовой станции","Ход звонка VoLTE","INVITE → сеть приняла","Поиск абонента","Согласование речи → гудки","Всего до гудков","Разговор","Потеряно пакетов DL","Джиттер прихода, сейчас / макс.","Самая большая задержка пакета","Кадры тишины DL / UL","Обмен SIP","Поиск соты","Location Update","Сеть → гудки","Отбой → 5G","Всего без 5G","Антенны 5G","Антенны 3G","Антенны 2G","Приём LTE · PCell","Приём 5G","Rx3","Отчёт сети о перегреве","Разница антенн","Смен антенны передачи","Мощность, антенна 4","Процессор","Радиочасть LTE","Радиочасть 5G",
            "Графика","Модем (чип)","Усилители","Плата / корпус","Батарея","Замедление от нагрева","Максимум процессора","Максимум радиочасти","Все датчики"})for(String n:net)if(Help.find(n,s)==null)missing.add(n+" "+s);
        for(String s:SignalFlow.names())if(Help.find("4G",s)==null)missing.add(s);
        check(missing.isEmpty(),"no explanation: "+missing);
        for(String s:new String[]{"-93 dBm","12","B03","—","SIM1","1300 / 301","100 %",""})check(Help.find("4G",s)==null,"a value is no parameter: "+s);
        check(!Help.find("2G","State").text.isEmpty()&&Help.find("5G","TxPower")!=null,"common names in every network");
        check(!Help.find("4G","RSRQ").text.equals(Help.find("4G","RSRP").text),"RSRQ is not RSRP");
        check(Help.find("4G","T301 · x").text.equals(Help.find("4G","T301").text)&&!Help.find("4G","T301").text.equals(Help.find("4G","T300").text),"timers");
        check(Help.find("4G","4G · Handover (RRC)").text.contains("удачные из всех"),"columns of a procedure");
    }
    private static void finger() {
        List<Help.Word> w=new ArrayList<>();
        // A box: names above the values. Then lines: names on the left. Then a table.
        w.add(word("RSRP",40,20));w.add(word("RSRQ",240,20));w.add(word("-93 dBm",35,40));w.add(word("-11 dB",235,40));
        w.add(word("Path Loss",8,70));w.add(word("101 dB",300,70));w.add(word("PHR",8,95));w.add(word("12 dB",300,95));
        w.add(word("EARFCN",100,130));w.add(word("PCI",200,130));w.add(word("SINR",300,130));
        for(int i=0;i<6;i++) { w.add(word("1300",105,155+24*i));w.add(word("301",200,155+24*i));w.add(word("7",310,155+24*i)); }
        check("RSRP".equals(title(Help.at("4G",w,55,36,1)))&&"RSRQ".equals(title(Help.at("4G",w,250,36,1))),"box");
        check("Path Loss".equals(title(Help.at("4G",w,315,66,1)))&&"PHR".equals(title(Help.at("4G",w,315,92,1))),"line "+title(Help.at("4G",w,315,92,1)));
        check("PCI".equals(title(Help.at("4G",w,208,270,1)))&&"SINR".equals(title(Help.at("4G",w,312,150,1))),"table "+title(Help.at("4G",w,208,270,1)));
        check("EARFCN".equals(title(Help.at("4G",w,120,126,1))),"the head itself");
        check(Help.at("4G",w,120,900,1)==null,"nothing far below the page");
        check(Help.at("4G",new ArrayList<>(),1,1,1)==null,"an empty page");
    }
    public static void main(String[] args) throws Exception {
        check(!Help.loaded()&&Help.find("4G","RSRP")==null,"before loading");
        Help.load(new FileInputStream("assets/help.txt"));
        pages();finger();
        System.out.println("HelpTest OK");
    }
}
