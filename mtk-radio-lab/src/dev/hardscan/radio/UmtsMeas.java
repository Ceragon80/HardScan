package dev.hardscan.radio;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the network has told the phone to measure in 3G: MEASUREMENT CONTROL of TS 25.331, read from the text tree of the message.
 * Rules live by their identity as in the phone: setup replaces, modify changes what it names, release removes. The cell lists are
 * common to all rules of a kind. Scales of 1a, 1b, 1e and 1f held in all 50 checked reports of the recordings (docs/umts-275.md).
 */
final class UmtsMeas {
    static final class Rule {
        String kind,quantity,every;
        final Map<String,String> events=new LinkedHashMap<>();
        Rule copy() { Rule r=new Rule();r.kind=kind;r.quantity=quantity;r.every=every;r.events.putAll(events);return r; }
    }
    /** One list of neighbours; whole is false when only changes of an unknown list were seen. */
    static final class Cells {
        final TreeMap<Integer,String> list=new TreeMap<>();
        boolean whole;
        Cells copy() { Cells c=new Cells();c.list.putAll(list);c.whole=whole;return c; }
        void clear() { list.clear();whole=false; }
    }
    final TreeMap<Integer,Rule> rules=new TreeMap<>();
    /** PSC; "UARFCN PSC"; "ARFCN·BSIC·band". */
    Cells same=new Cells(),other=new Cells(),gsm=new Cells();
    /** Same as {@link #same} from SIB11 of the camped cell. */
    Cells sib=new Cells();
    /** Compressed mode: purpose of each pattern and whether it runs (null = not told). */
    final TreeMap<Integer,String> gaps=new TreeMap<>();
    final TreeMap<Integer,Boolean> gapsOn=new TreeMap<>();

    UmtsMeas copy() {
        UmtsMeas m=new UmtsMeas();
        for(Map.Entry<Integer,Rule> e:rules.entrySet())m.rules.put(e.getKey(),e.getValue().copy());
        m.same=same.copy();m.other=other.copy();m.gsm=gsm.copy();m.sib=sib.copy();m.gaps.putAll(gaps);m.gapsOn.putAll(gapsOn);
        return m;
    }
    /** The dedicated channel is gone: the networks of the recordings order everything anew on the next one. */
    void clear() { rules.clear();same.clear();other.clear();gsm.clear();gaps.clear();gapsOn.clear(); }

    /** A measurement control message; the short line for the list, null without anything new. */
    String control(String tree) {
        gaps(tree);
        Integer id=number(tree,"measurementIdentity");
        String command=block(tree,"measurementCommand");
        if(id==null||command==null)return null;
        String verb=first(command);
        if(verb.startsWith("release")) { rules.remove(id);return "№"+id+" снято"; }
        boolean setup=verb.startsWith("setup");
        String kind=null;
        Matcher k=Pattern.compile("\\b(intraFrequency|interFrequency|interRAT|trafficVolume|quality|ue-Internal|up)Measurement\\s").matcher(command);
        if(k.find())kind=k.group(1);
        cells(same,command,"Intra","Freq");cells(other,command,"Inter","Freq");cells(gsm,command,"Inter","RAT");
        Rule r=rules.get(id);
        if(setup||r==null&&command.contains("eportingCriteria"))rules.put(id,r=new Rule());
        if(r==null)return null;               // Changes of a rule set before the recording.
        if(kind!=null)r.kind=kind;
        String q=find(command,"(?:intraFreqMeasQuantity-FDD|freqQualityEstimateQuantity-FDD): cpich-([^\\s]+)");
        if(q!=null)r.quantity=q;
        String i=find(command,"eriodicalReportingCriteria[\\s\\S]{0,200}?reportingInterval: ril([\\d\\-]+)");
        if(i!=null)r.every=i.replace('-','.');
        Map<String,String> now=events(command,r.quantity,"trafficVolume".equals(r.kind));
        if(!now.isEmpty()) { r.events.clear();r.events.putAll(now); }
        StringBuilder b=new StringBuilder("№"+id);
        for(Map.Entry<String,String> e:now.entrySet())b.append(b.length()<4?" · ":"; ").append(e.getKey()).append(' ').append(e.getValue());
        if(now.isEmpty()&&i!=null)b.append(" · каждые ").append(r.every).append(" с");
        else if(now.isEmpty())b.append(" изменено");
        return b.toString();
    }

    private static final Pattern EVENT=Pattern.compile("(?m)^( *)e(?:vent)?([1-6][a-g])(?::[^\\n]*)?$");
    private static Map<String,String> events(String t,String quantity,boolean traffic) {
        Map<String,String> all=new LinkedHashMap<>();
        if(traffic) {
            Matcher m=Pattern.compile("eventID: e(4[ab])([\\s\\S]*?)(?=eventID:|$)").matcher(t);
            while(m.find()) {
                String v=find(m.group(2),"reportingThreshold: th(\\d+k?)");
                if(v!=null)all.put(m.group(1),(m.group(1).equals("4a")?"> ":"< ")+(v.endsWith("k")?v.replace("k"," КБ"):v+" Б")+time(m.group(2)));
            }
            return all;
        }
        List<int[]> at=new ArrayList<>();List<String> name=new ArrayList<>();
        Matcher m=EVENT.matcher(t);
        while(m.find()) { at.add(new int[]{m.start(),m.end()});name.add(m.group(2)); }
        for(int i=0;i<name.size();i++) {
            // Hysteresis and time of the events 1x stand after the event, on its level: all up to the next one.
            String e=name.get(i),b=t.substring(at.get(i)[0],i+1<name.size()?at.get(i+1)[0]:t.length()),v;
            String unit="RSCP".equals(quantity)?" дБм":" дБ";
            switch(e) {
                case "1a": case "1b": v=half(b,"reportingRange");v=v==null?"":"R "+v+" дБ";break;
                case "1c": case "1d": v="";break;
                case "1e": v=sign(b,"thresholdUsedFrequency","> ",unit);break;
                case "1f": v=sign(b,"thresholdUsedFrequency","< ",unit);break;
                case "2b": case "2d": v=sign(b,"usedFreqThreshold","< ",unit);
                    if(e.equals("2b")) { String o=sign(b,"nonUsedFreqThreshold","> ",unit);if(!o.isEmpty())v+=", другая "+o; }
                    break;
                case "2c": case "2e": v=sign(b,"nonUsedFreqThreshold",e.equals("2c")?"> ":"< ",unit);break;
                case "2f": v=sign(b,"usedFreqThreshold","> ",unit);break;
                case "3a": v=sign(b,"thresholdOwnSystem","< "," дБм").replace("< ","3G < ");
                    v+=(v.isEmpty()?"":", ")+sign(b,"thresholdOtherSystem","2G > "," дБм");break;
                case "3b": v=sign(b,"thresholdOtherSystem","< "," дБм");break;
                case "3c": v=sign(b,"thresholdOtherSystem","> "," дБм");break;
                case "6a": v=sign(b,"transmittedPowerThreshold","> "," дБм");break;
                case "6b": v=sign(b,"transmittedPowerThreshold","< "," дБм");break;
                case "6f": v=sign(b,"ue-RX-TX-TimeDifferenceThreshold","> "," чип");break;
                case "6g": v=sign(b,"ue-RX-TX-TimeDifferenceThreshold","< "," чип");break;
                default: v="";
            }
            String h=half(b,"hysteresis");
            if(h!=null&&!h.equals("0"))v+=(v.isEmpty()?"":" · ")+"H "+h+" дБ";
            String ms=find(b,e.equals("6d")||e.equals("6c")||e.equals("6e")?"event6[cde]: t+(\\d+)":"timeToTrigger: t+(\\d+)");
            if(ms!=null)v+=(v.isEmpty()?"":" · ")+ms+" мс";
            all.put(e,v);
        }
        return all;
    }
    private static String time(String b) { String v=find(b,"timeToTrigger: t+(\\d+)");return v==null?"":" · "+v+" мс"; }
    private static String half(String b,String field) { Integer v=number(b,field);return v==null?null:v%2==0?""+v/2:String.format(Locale.ROOT,"%.1f",v/2.); }
    private static String sign(String b,String field,String sign,String unit) { Integer v=number(b,field);return v==null?"":sign+(""+v).replace('-','−')+unit; }

    /** Meaning of the event in a few words; the pages print it beside the number. */
    static String words(String e) {
        switch(e) {
            case "1a": return "добавить соту";
            case "1b": return "убрать соту";
            case "1c": return "заменить соту";
            case "1d": return "сменилась лучшая";
            case "1e": return "сигнал выше";
            case "1f": return "сигнал ниже";
            case "2b": return "другая частота лучше";
            case "2d": return "своя частота слаба";
            case "2f": return "своя частота в норме";
            case "3a": return "уход в 2G";
            case "4a": return "много данных UL";
            case "4b": return "мало данных UL";
            case "6a": return "мощность выше";
            case "6b": return "мощность ниже";
            case "6d": return "мощность на пределе";
            case "6f": return "Rx-Tx выше";
            case "6g": return "Rx-Tx ниже";
            default: return "";
        }
    }
    static String kind(Rule r) {
        String k=r.kind==null?"":r.kind;
        switch(k) {
            case "intraFrequency": return "Своя частота"+(r.quantity==null?"":" · "+(r.quantity.equals("Ec-N0")?"Ec/N0":r.quantity));
            case "interFrequency": return "Другие частоты"+(r.quantity==null?"":" · "+(r.quantity.equals("Ec-N0")?"Ec/N0":r.quantity));
            case "interRAT": return "Сеть 2G";
            case "trafficVolume": return "Объём данных";
            case "ue-Internal": return "Телефон";
            default: return k;
        }
    }

    /** SIB11: the neighbours of the camped cell on its own carrier. */
    void sib11(String tree) { sib.clear();cells(sib,tree,"Intra","Freq");if(!sib.list.isEmpty())sib.whole=true; }

    private static void cells(Cells c,String t,String where,String what) {
        String cut=block(t,"removed"+where+what+"CellList");
        if(cut!=null) {
            if(cut.contains("removeAll")) { c.list.clear();c.whole=true; }
            Matcher m=Pattern.compile("\\[\\d+\\]: (\\d+)").matcher(cut);
            while(cut.contains("removeSome")&&m.find())c.list.remove(Integer.parseInt(m.group(1)));
        }
        String add=block(t,"new"+where+what+"CellList");
        if(add==null)return;
        String uarfcn=null;
        for(String x:items(add)) {
            Integer id=number(x,where.toLowerCase(Locale.ROOT)+what+"CellID"),psc=number(x,"primaryScramblingCode");
            String v;
            if(what.equals("RAT")) {
                String a=find(x,"bcch-ARFCN: (\\d+)"),n=find(x,"ncc: (\\d)"),b=find(x,"bcc: (\\d)");
                if(a==null)continue;
                v=a+(n==null||b==null?"":" / "+n+b);
            } else {
                String f=find(x,"uarfcn-DL: (\\d+)");
                if(f!=null)uarfcn=f; // Left out: the carrier of the cell before.
                if(psc==null)continue;
                v=where.equals("Inter")?(uarfcn==null?"?":uarfcn)+" "+psc:""+psc;
            }
            if(id==null) { id=0;while(c.list.containsKey(id))id++; }
            c.list.put(id,v);
        }
    }

    /** Patterns of the compressed mode, in this message or in a channel configuration. */
    void gaps(String tree) {
        if(!tree.contains("tgpsi: "))return;
        String[] p=tree.split("tgpsi: ");
        for(int i=1;i<p.length;i++) {
            Matcher m=Pattern.compile("^(\\d+)").matcher(p[i]);
            if(!m.find())continue;
            int id=Integer.parseInt(m.group(1));
            String to=find(p[i],"tgmp: ([\\w\\-]+)"),s=block(p[i],"tgps-Status");
            if(to!=null)gaps.put(id,to.startsWith("fdd")?"3G":to.contains("RSSI")?"2G RSSI":to.contains("nitial")?"2G BSIC":to.contains("BSIC")?"2G BSIC повторно":to);
            if(s!=null)gapsOn.put(id,first(s).startsWith("activate"));
        }
    }
    /** "включён: 3G, 2G RSSI" and the like; null when never told. */
    String gapsText() {
        if(gaps.isEmpty()&&gapsOn.isEmpty())return null;
        List<String> on=new ArrayList<>();
        for(Map.Entry<Integer,Boolean> e:gapsOn.entrySet())if(e.getValue())on.add(gaps.containsKey(e.getKey())?gaps.get(e.getKey()):"№"+e.getKey());
        return on.isEmpty()?"настроен, выключен":"включён: "+String.join(", ",on);
    }

    // ---- The text tree: two spaces a level, "name", "name: value", "[n]".

    /** The lines below the first line of this name, together with its own value. */
    static String block(String t,String name) {
        Matcher m=Pattern.compile("(?m)^( *)"+Pattern.quote(name)+"(?::[^\\n]*)?(?:\\n|$)").matcher(t);
        if(!m.find())return null;
        int from=m.end(),o=from,deep=m.group(1).length();
        while(o<t.length()) {
            int e=t.indexOf('\n',o);if(e<0)e=t.length();
            int i=o;while(i<e&&t.charAt(i)==' ')i++;
            if(i<e&&i-o<=deep)break;
            o=Math.min(t.length(),e+1);
        }
        return t.substring(from,o);
    }
    private static List<String> items(String block) {
        List<String> all=new ArrayList<>();
        Matcher m=Pattern.compile("(?m)^( *)\\[\\d+\\]").matcher(block);
        int from=-1,deep=-1;
        while(m.find()) {
            if(deep<0)deep=m.group(1).length();
            if(m.group(1).length()!=deep)continue;
            if(from>=0)all.add(block.substring(from,m.start()));
            from=m.start();
        }
        if(from>=0)all.add(block.substring(from));
        return all;
    }
    private static String first(String block) { return block.trim(); }
    static String find(String s,String form) { Matcher m=Pattern.compile(form).matcher(s);return m.find()?m.group(1):null; }
    private static Integer number(String s,String field) {
        String v=find(s,"(?m)^\\s*"+Pattern.quote(field)+": (-?\\d{1,6})\\b");
        return v==null?null:Integer.valueOf(v);
    }
}
