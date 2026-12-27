package dev.hardscan.radio;

import java.util.*;
import org.json.*;

/**
 * Settings the LTE cell broadcasts (SIB1–SIB7) as rows of the page "LTE Cell Parameters". The values are the ones of the messages;
 * what is worked out of them (power of a port, reach of the PRACH, levels of the reselection in dBm) is marked "≈" or explained in the help.
 */
final class CellParams {
    static final String TITLE="LTE Cell Parameters",KEY="cell_params";
    private CellParams() {}

    /** Per SIB2…SIB7 and, last, SIB1: the fields of the journal as JSON text; null when the message was not it. */
    static String[] split(String json,boolean sib1) {
        String[] out=new String[7];
        if(json==null||json.isEmpty())return out;
        try {
            JSONObject o=new JSONObject("{"+json.substring(1)+"}");
            if(sib1)out[6]=o.toString();
            else for(int i=0;i<6;i++)if(o.has("sib"+(i+2)))out[i]=o.get("sib"+(i+2)).toString();
        } catch(JSONException e) { /* Nothing to show. */ }
        return out;
    }
    /** New readings over the old ones; null when there are none. */
    static String[] over(String[] now,String[] old) {
        if(now==null||old==null)return now==null?old:now;
        String[] c=old.clone();
        for(int i=0;i<c.length;i++)if(now[i]!=null)c[i]=now[i];
        return c;
    }

    private static final int[] NCS={0,13,15,18,22,26,32,38,46,59,76,93,119,167,279,419};
    /** Cell radius in km the preambles allow: the shift between them less 5.2 µs of echo, and the guard time of the format. */
    static double radius(int zone,int config) {
        double[] guard={96.9,515.6,196.9,715.6};
        int format=config>>4;
        if(zone<0||zone>15||format<0||format>3)return -1;
        double us=guard[format];
        if(zone>0)us=Math.min(us,(NCS[zone]-1)*800./839-5.2);
        return us*.15;
    }
    /** Root sequences taken by the 64 preambles of the cell. */
    static int roots(int zone) { return zone<0||zone>15?-1:zone==0?64:(63+839/NCS[zone])/(839/NCS[zone]); }

    private static String dbm(int v) { return v+" дБм"; }
    private static String yes(boolean v) { return v?"да":"нет"; }
    private static String f(String s,Object... a) { return String.format(Locale.ROOT,s,a); }
    private static String band(int earfcn) { double[] b=RadioState.lteBand(earfcn);return b==null?"":"B"+(int)b[0]+" "; }

    private final List<Object> rows=new ArrayList<>();
    private void add(String name,Object value) { rows.add(new String[]{name,""+value}); }

    /** String: a heading; String[2]: name and value. Empty when nothing was read. */
    private static int field(String[] si,int part,String name) {
        if(si!=null&&si[part]!=null)try { return new JSONObject(si[part]).optInt(name,-1); } catch(JSONException e) { /* Not read. */ }
        return -1;
    }
    static int pB(String[] si) { return field(si,0,"pB"); }
    static int eci(String[] si) { return field(si,6,"eci"); }

    static List<Object> of(String[] si,int earfcn,double mhz) { return of(si,earfcn,mhz,Double.NaN); }
    /** pA: of the last connection to this cell, NaN when unknown. */
    static List<Object> of(String[] si,int earfcn,double mhz,double pA) {
        CellParams p=new CellParams();p.pA=pA;
        if(si!=null)try { p.build(si,earfcn,mhz); } catch(JSONException e) { /* What was read stays. */ }
        return p.rows;
    }
    private double pA=Double.NaN;
    private static JSONObject object(String s) throws JSONException { return s==null?null:new JSONObject(s); }

    private void build(String[] si,int earfcn,double mhz) throws JSONException {
        JSONObject one=object(si[6]),two=object(si[0]),three=object(si[1]);
        int least=one==null?Integer.MIN_VALUE:one.getInt("qRxLevMinDbm");
        boolean tdd=earfcn>=36000&&earfcn<65536;
        if(two!=null) {
            rows.add("Мощность");
            int rs=two.getInt("referenceSignalPowerDbm");
            add("Опорный сигнал RS",dbm(rs));
            if(mhz>0) {
                add("Мощность порта",SiteCard.portText(SiteCard.port(rs,two.getInt("pB"),pA,mhz<2?6:(int)Math.round(5*mhz))));
            }
            add("P-B",two.getInt("pB"));
            add("P0 PUSCH / α",two.getInt("p0NominalPuschDbm")+" дБм / "+two.getString("alpha"));
            add("P0 PUCCH",dbm(two.getInt("p0NominalPucchDbm")));
            if(one!=null&&one.has("pMaxDbm"))add("P-Max",dbm(one.getInt("pMaxDbm")));

            rows.add("Случайный доступ (PRACH)");
            int root=two.getInt("rootSequenceIndex"),zone=two.getInt("zeroCorrelationZone"),config=two.getInt("prachConfigIndex");
            boolean fast=two.getBoolean("highSpeedFlag"),usual=!fast&&!(tdd&&config>=48);
            int n=roots(zone);
            add("RSI",usual&&n>1?root+" … "+(root+n-1)%838+" · занято "+n:""+root);
            add("Зона Ncs",usual?zone+" · Ncs "+(zone==0?"839":""+NCS[zone]):""+zone);
            double km=usual?radius(zone,config):-1;
            if(km>0)add("Радиус по PRACH",f("≈ %.1f км",km));
            String sf=LteSib.raRnti(config,earfcn);
            StringBuilder t=new StringBuilder(""+config);
            if(sf!=null) {
                int k=config&15;
                t.append(" · формат ").append(config>>4).append(" · подкадр ");
                String[] a=sf.split(" / ");
                for(int i=0;i<a.length;i++)t.append(i==0?"":", ").append(Integer.parseInt(a[i])-1);
                if(k<3||k==15)t.append(" через кадр");
            }
            add("PRACH Config",t);
            add("Сдвиг PRACH по RB",two.getInt("prachFreqOffset"));
            add("PRACH: скоростной",yes(fast));
            add("Преамбул / группа A",two.getInt("preambles")+" / "+(two.has("preamblesGroupA")?""+two.getInt("preamblesGroupA"):"все"));
            add("Старт, шаг, попыток",two.getInt("preambleInitialTargetDbm")+" дБм, "+two.getInt("powerRampingStepDb")+" дБ, "+two.getInt("preambleTransMax"));
            add("Окно RAR / Msg4",two.getInt("raResponseWindowSf")+" / "+two.getInt("macContentionResolutionSf")+" мс");

            rows.add("Каналы");
            add("64QAM UL",yes(two.getBoolean("enable64QAM")));
            add("SRS соты",two.getString("srs"));
            add("PUCCH: RB для CQI",two.getInt("nRbCqi"));
            add("n1PUCCH-AN",two.getInt("n1PucchAn"));
            add("Group / Seq. hop.",yes(two.getBoolean("groupHopping"))+" / "+yes(two.getBoolean("sequenceHopping")));
            if(two.has("ulEarfcn"))add("EARFCN UL",two.getInt("ulEarfcn"));
            int cycle=two.getInt("defaultPagingCycleRf");
            add("Пейджинг: цикл / nB",cycle*10+" мс / "+two.getString("nB"));
            add("Обновление SIB",f("%.2f с",cycle*two.getInt("modificationPeriodCoeff")/100.));

            rows.add("Запреты доступа");
            if(one!=null)add("Сота закрыта",yes(one.getBoolean("barred")));
            add("Запрет: сигнал.",two.optString("acBarringMoSignalling","нет"));
            add("Запрет: данные",two.optString("acBarringMoData","нет"));
            add("Экстренные вызовы",two.optBoolean("acBarringEmergency")?"запрещены":"разрешены");
        }
        int own=three==null?-1:three.getInt("cellReselectionPriority");
        // With this threshold the choice between frequencies goes by RSRQ (TS 36.304 5.2.4.5).
        boolean quality=three!=null&&three.has("threshServingLowQDb");
        int low=three==null||least==Integer.MIN_VALUE?Integer.MIN_VALUE:least+three.getInt("threshServingLowDb");
        if(three!=null||one!=null)rows.add("Перевыбор в простое");
        if(one!=null)add("q-RxLevMin",dbm(least));
        if(three!=null) {
            add("Приоритет частоты",own);
            int hyst=three.getInt("qHystDb");
            add("Qhyst / Treselection",hyst+" дБ / "+three.getInt("tReselectionEutraS")+" с");
            add("Искать на своей",search(three,"sIntraSearch",least));
            add("Искать на других",search(three,"sNonIntraSearch",least));
            if(!quality&&low!=Integer.MIN_VALUE)add("Уход на низкий P","ниже "+dbm(low));
            JSONArray l=si[3]==null?new JSONArray():new JSONArray(si[3]);
            if(l.length()>0)rows.add("Куда уйдёт: другие частоты 4G");
            for(int i=0;i<l.length();i++) {
                JSONObject c=l.getJSONObject(i);
                add("Частота "+band(c.getInt("earfcn"))+c.getInt("earfcn"),rule(c,own,low,quality,hyst+c.optInt("qOffsetFreqDb")));
            }
            JSONObject g=object(si[4]);
            l=g==null?new JSONArray():g.getJSONArray("carriers");
            if(l.length()>0)rows.add("Куда уйдёт: 3G, порог RSCP");
            for(int i=0;i<l.length();i++)add("Частота 3G "+l.getJSONObject(i).getInt("uarfcn"),rule(l.getJSONObject(i),own,low,quality,0));
            g=object(si[5]);
            l=g==null?new JSONArray():g.getJSONArray("groups");
            if(l.length()>0)rows.add("Куда уйдёт: 2G, порог RxLev");
            for(int i=0;i<l.length();i++) {
                JSONObject c=l.getJSONObject(i);int n=c.getString("arfcns").split(",").length;
                add("Частоты 2G · "+n+" шт.",rule(c,own,low,false,0));
            }
        }
        JSONObject four=object(si[2]);
        JSONArray a=four==null?new JSONArray():four.getJSONArray("neighbours");
        if(a.length()>0)rows.add("Соседи на своей частоте: PCI и поправка, дБ");
        for(int i=0;i<a.length();i+=4) {
            StringBuilder t=new StringBuilder();
            for(int k=i;k<a.length()&&k<i+4;k++) {
                JSONObject c=a.getJSONObject(k);int o=c.getInt("qOffsetCellDb");
                t.append(k==i?"":"   ").append(c.getInt("pci")).append(o==0?"":f(" (%+d)",o));
            }
            add(i==0?"Соседи с поправкой":"",t);
        }
    }
    private static String search(JSONObject three,String key,int least) {
        if(!three.has(key+"Db"))return "всегда";
        int v=three.optInt(key+"Db");
        String q=three.has(key+"QDb")?" или Squal ≤ "+three.optInt(key+"QDb"):"";
        return least==Integer.MIN_VALUE?"Srxlev ≤ "+v+q:"RSRP ≤ "+(least+v)+q;
    }
    /** When the phone leaves for this frequency, by the priorities of both. */
    private static String rule(JSONObject c,int own,int low,boolean quality,int better) {
        int p=c.optInt("priority",-1),least=c.optInt("qRxLevMinDbm");
        if(p<0)return "приоритета нет: не уйдёт";
        String head="P"+p+" · ";
        if(p==own)return head+"сосед лучше на "+better+" дБ";
        if(quality)return head+(p>own?"выше нашего":"ниже нашего")+", порог по RSRQ";
        if(p>own)return head+"сосед > "+(least+c.optInt("threshXHighDb"));
        return head+(low==Integer.MIN_VALUE?"":"наша < "+low+", ")+"сосед > "+(least+c.optInt("threshXLowDb"));
    }
}
