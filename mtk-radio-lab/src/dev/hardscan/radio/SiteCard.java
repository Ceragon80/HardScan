package dev.hardscan.radio;

import java.util.*;

/** What is told of one sector: its power in the table against the one the station itself broadcasts, the reach of the beam, and all the columns of the table. */
final class SiteCard {
    private static final int NONE=RadioState.NONE;
    private SiteCard() {}
    /** What the phone knows of the cell; every part may be absent. */
    static final class Air {
        /** SIB2 of this very cell (by the number in its SIB1), with P-A as last set. */
        OtaScan.CellSi si;
        /** 3G, 5G: broadcast power of the pilot, dBm; 5G resource blocks and their spacing. */
        int pilot=NONE,rb=NONE;
        double level=Double.NaN,metres=Double.NaN;
    }

    /** P-A that keeps the power of all symbols the same (36.213, table 5.2-1): the usual setting of each P-B. */
    private static final double[] USUAL={0,-3.01,-4.77,-6.02};
    /** dBm of one antenna port: least and most. The same twice when P-A is known, or P-B leaves no choice. */
    static double[] port(int rs,int pB,double pA,int rb) {
        double all=rs+10*Math.log10(12*rb);
        return Double.isNaN(pA)?new double[]{all+USUAL[pB&3],all}:new double[]{all+pA,all+pA};
    }
    static double watts(double dbm) { return Math.pow(10,dbm/10-3); }
    static String w(double watts) { return f(watts<9.95?"%.1f":"%.0f",watts); }
    static String portText(double[] p) {
        return p[1]-p[0]<.1?f("≈ %.1f дБм · %s Вт",p[1],w(watts(p[1]))):f("≈ %.1f…%.1f дБм · %s…%s Вт",p[0],p[1],w(watts(p[0])),w(watts(p[1])));
    }

    static String text(SiteBase.Sector s,Map<String,String> table,Air a) {
        StringBuilder b=new StringBuilder();
        double given=power(table);
        List<String> l=new ArrayList<>();
        if(s.tech.equals("LTE"))lte(l,s,table,a,given);
        else if(a.pilot!=NONE&&s.tech.equals("3G")) {
            l.add("CPICH от станции: "+a.pilot+" дБм · "+w(watts(a.pilot))+" Вт");
            if(!Double.isNaN(given))l.add(f("В таблице: %s Вт · CPICH — %.0f %% от неё, обычно около 10 %%",w(watts(given)),100*watts(a.pilot-given+30)));
        } else if(a.pilot!=NONE&&s.tech.equals("NR")) {
            l.add("SSB от станции: "+a.pilot+" дБм на поднесущую");
            if(a.rb!=NONE&&a.rb>0) { double all=a.pilot+10*Math.log10(12*a.rb);l.add(f("Вся полоса ≈ %.1f дБм · %s Вт, если данные идут с той же мощностью",all,w(watts(all)))); }
            if(!Double.isNaN(given))l.add("В таблице: "+table(given));
        } else {
            if(!Double.isNaN(given))l.add("В таблице: "+table(given));
            if(!Double.isNaN(given)&&s.tech.equals("2G"))l.add("Сравнить не с чем: в 2G станция свою мощность не объявляет");
        }
        String loss=loss(s,a);if(loss!=null)l.add(loss);
        if(!l.isEmpty())b.append("\n\nМОЩНОСТЬ\n").append(String.join("\n",l));
        String beam=beam(s,table,a);if(beam!=null)b.append("\n\nЛУЧ\n").append(beam);
        if(table!=null&&!table.isEmpty()) {
            b.append("\n\nИЗ ТАБЛИЦЫ");
            for(Map.Entry<String,String> e:table.entrySet())b.append("\n").append(e.getKey()).append(": ").append(e.getValue());
        } else b.append("\n\nОстальных столбцов таблицы в базе нет. Загрузите её ещё раз: ☰ → «Импорт сот 2G/3G/4G» → «Заменить базу».");
        return b.toString();
    }

    private static void lte(List<String> l,SiteBase.Sector s,Map<String,String> table,Air a,double given) {
        boolean heard=a.si!=null&&a.si.rsPower!=Integer.MIN_VALUE;
        double[] port=null;
        if(heard) {
            int pB=CellParams.pB(a.si.config),rb=blocks(a.si.ulRb,table);
            l.add("От станции (SIB2): RS "+a.si.rsPower+" дБм"+(pB<0?"":" · P-B "+pB)+(a.si.pa==0?"":f(" · P-A %s дБ",text(pA(a.si)))));
            if(rb>0&&(pB>=0||a.si.pa!=0)) { port=port(a.si.rsPower,Math.max(0,pB),pA(a.si),rb);l.add("Один порт антенны "+portText(port)); }
        }
        if(!Double.isNaN(given))l.add("В таблице: "+table(given));
        if(port!=null&&!Double.isNaN(given))l.add(verdict(port,given));
        double cable=column(table,"затуханиекабеля","cableloss","feederloss");
        if(port!=null&&!Double.isNaN(given)&&cable>=.5)l.add(f("Затухание кабеля %.1f дБ в расчёт не входит",cable));
        if(!heard&&!Double.isNaN(given))l.add("Станцию ещё не слышали: её мощность (SIB2) появится, когда телефон с подключённым модемом побывает на этой соте");
    }
    /** The table may give the power of one port or of all: each is a sum the engineer knows. */
    static String verdict(double[] port,double given) {
        List<String> fit=new ArrayList<>();
        for(int n=1;n<=4;n*=2) {
            double add=10*Math.log10(n);
            if(given>=port[0]+add-1&&given<=port[1]+add+1)fit.add(n==1?"одним портом":"суммой "+(n==2?"двух":"четырёх")+" портов");
        }
        if(!fit.isEmpty())return "Сходится с "+String.join(" или с ",fit)+(fit.size()>1?": точнее станет после подключения к этой соте":"");
        double off=given<port[0]?given-port[0]:given-port[1]-10*Math.log10(4);
        return f("Не сходится: таблица %s на %.1f дБ. Проверьте настройку станции или таблицу",given<port[0]?"меньше одного порта":"больше четырёх портов",Math.abs(off));
    }
    static double pA(OtaScan.CellSi si) { return si==null||si.pa==0?Double.NaN:Double.parseDouble(LteMeas.P_A[si.pa-1]); }
    private static String text(double v) { return v==Math.rint(v)?""+(int)v:""+v; }
    /** Resource blocks: of the uplink, broadcast with the power, or of the width in the table. FDD cells have both alike. */
    private static int blocks(int ul,Map<String,String> table) {
        if(ul>=6)return ul;
        double mhz=column(table,"ширинаполосы","bandwidth","bw","полоса");
        return !(mhz>0)||mhz>20?-1:mhz<2?6:(int)Math.round(5*mhz);
    }
    private static String loss(SiteBase.Sector s,Air a) {
        int from=s.tech.equals("LTE")?a.si==null||a.si.rsPower==Integer.MIN_VALUE?NONE:a.si.rsPower:s.tech.equals("3G")||s.tech.equals("NR")?a.pilot:NONE;
        if(from==NONE||Double.isNaN(a.level))return null;
        String t=f("До телефона теряется %.0f дБ (%d − %.0f)",from-a.level,from,a.level);
        double mhz=RadioState.dlMHz(s.tech,s.channel);
        return a.metres>30&&mhz>0?t+f("; в чистом поле на %s было бы %.0f дБ без усиления антенны",MapGeo.length(a.metres),32.45+20*Math.log10(mhz)+20*Math.log10(a.metres/1000)):t;
    }
    private static String beam(SiteBase.Sector s,Map<String,String> table,Air a) {
        double tilt=column(table,"суммарныйугол","totaltilt","tilt");
        if(Double.isNaN(tilt)) {
            double e=column(table,"элугол","электрическийугол","etilt","electricaltilt"),m=column(table,"мехугол","механическийугол","mtilt","mechanicaltilt");
            if(!Double.isNaN(e)||!Double.isNaN(m))tilt=(Double.isNaN(e)?0:e)+(Double.isNaN(m)?0:m);
        }
        if(!(tilt>0&&tilt<45)||!(s.height>0))return null;
        double hit=s.height/Math.tan(Math.toRadians(tilt));
        return f("Наклон %s°, высота %.0f м: ось луча касается земли в ≈ %s от станции, без учёта рельефа",text(tilt),s.height,MapGeo.length(hit))+(a.metres>30?". Мы в "+MapGeo.length(a.metres):"");
    }

    /** Output power of the table in dBm; only from a column that names its unit. */
    static double power(Map<String,String> table) {
        if(table!=null)for(Map.Entry<String,String> e:table.entrySet()) {
            String n=e.getKey().toLowerCase(Locale.ROOT);
            if(!n.contains("мощност")&&!n.contains("power"))continue;
            double v=SiteBase.number(e.getValue());
            if(Double.isNaN(v))continue;
            if(n.contains("дбм")||n.contains("dbm"))return v;
            if(v>0&&n.matches("(.*[^\\p{L}])?(вт|ватт|w|watts?)([^\\p{L}].*)?"))return 10*Math.log10(v)+30;
        }
        return Double.NaN;
    }
    private static String table(double dbm) { return f("%s Вт · %.1f дБм",w(watts(dbm)),dbm); }
    private static double column(Map<String,String> table,String... names) {
        if(table!=null)for(String n:names)for(Map.Entry<String,String> e:table.entrySet())if(SiteBase.plain(e.getKey()).equals(n)) {
            double v=SiteBase.number(e.getValue());if(!Double.isNaN(v))return v;
        }
        return Double.NaN;
    }
    private static String f(String s,Object... a) { return String.format(Locale.ROOT,s,a); }
}
