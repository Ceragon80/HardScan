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
        check(now(w,55,36).equals("RSRP [-93 dBm]")&&now(w,45,16).equals("RSRP [-93 dBm]"),"the value of a box "+now(w,45,16));
        check(now(w,12,66).equals("Path Loss [101 dB]")&&now(w,310,92).equals("PHR [12 dB]"),"the value of a line "+now(w,12,66));
        check(now(w,208,270).equals("PCI [301]")&&now(w,305,126).equals("SINR [7]"),"the value of a table "+now(w,305,126));
        Help.Now z=Help.now("4G",w,java.util.Collections.singletonList(new Help.Neighbour(158,173,java.util.Arrays.asList("00001 · 2","ул. Новая, 1","890 м"))),40,166,1);
        check(z.entry.title.equals("Адрес соседней соты")&&z.values.size()==3,"an address "+z.values);
        List<Help.Word> a=new ArrayList<>();a.add(word("RSRQ",8,20));a.add(word("-",300,20));check(now(a,12,16).equals("RSRQ ["+Help.NONE+"]"),"a dash "+now(a,12,16));
        check(Help.at("4G",w,120,900,1)==null,"nothing far below the page");
        check(Help.at("4G",new ArrayList<>(),1,1,1)==null,"an empty page");
    }
    private static String now(List<Help.Word> w,float x,float y) { Help.Now n=Help.now("4G",w,x,y,1);return n==null?null:n.entry.title+" "+n.values; }
    /** The window: the scale, the words, and nothing beyond its edges. */
    private static void card() {
        check(HelpCard.number("-102 dBm")==-102&&HelpCard.number("−12,5 ↺6с")==-12.5&&HelpCard.number("7 %")==7&&Double.isNaN(HelpCard.number("471 / 0"))&&Double.isNaN(HelpCard.number("модем")),"numbers");
        String[][] x={{"4G","RSRP","-102","нормально"},{"2G","Rxlev","-85","нормально"},{"5G","SS-RSRP","-84","отлично"},{"3G","Ec/N0","-17","плохо"},{"4G","SINR S1","7","слабо"},{"4G","PHR","0","передаёт на пределе"},
            {"4G","PUSCH/PUCCH TxPower","23","почти на пределе"},{"4G","BLER DL, %","10","норма сети — около 10 %"},{"4G","CQI CW0","13","хорошо"}};
        for(String[] v:x) { HelpCard.Scale s=HelpCard.scale(v[0],v[1]);check(s!=null&&s.words[s.part(Double.parseDouble(v[2]))].equals(v[3]),v[1]+" "+v[2]); }
        for(String s:new String[]{"PCI","RSRP/RSSI","TxPower Reduction","EARFCN","Difference","Path Loss"})check(HelpCard.scale("4G",s)==null,"no scale of "+s);
        check(HelpCard.split("Один. Два, до −95. Три.")[1].equals("Два, до −95. Три.")&&HelpCard.split("Одно.")[1].isEmpty(),"sentences");
        for(float w:new float[]{320,392,800})for(String name:new String[]{"RSRP","PLMN","Timing Advance · RAR"}) {
            float[] low={0};
            GraphPainter p=new GraphPainter() {
                public void rect(float l,float t,float r,float b,float q,int c) { check(l>=0&&r<=w,"rect "+l+" "+r); }
                public void line(float a,float b,float c,float e,float f,int k) {}
                public void polyline(float[] a,int n,float f,int c) {}
                public void polygon(float[] a,int n,int c) {}
                public float measure(String s,float size,boolean bold) { return s.length()*size*.56f; }
                public float text(String s,float a,float y,float size,boolean bold,int c,int align) { float n=measure(s,size,bold),l=align==CENTER?a-n/2:a;check(l>=20&&l+n<=w-20,"cut: "+s);low[0]=Math.max(low[0],y);return n; }
            };
            Help.Now n=new Help.Now("4G",Help.find("4G",name),java.util.Arrays.asList("-102.5 dBm"));
            float h=HelpCard.draw(p,n,w,1,0);check(h>low[0]&&h==HelpCard.draw(p,n,w,1,h),"height");
        }
    }
    public static void main(String[] args) throws Exception {
        check(!Help.loaded()&&Help.find("4G","RSRP")==null,"before loading");
        Help.load(new FileInputStream("assets/help.txt"));
        pages();finger();card();
        System.out.println("HelpTest OK");
    }
}
