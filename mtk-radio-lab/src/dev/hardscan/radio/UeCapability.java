package dev.hardscan.radio;

import java.util.*;

/**
 * What the phone tells the network about itself in UE-EUTRA-Capability (TS 36.331, 36.306): categories, carrier
 * aggregation, MIMO layers and modulations by band, 5G bands for EN-DC. Read from the text of the message (RrcTree);
 * pack() is one line for storage.
 */
final class UeCapability {
    /** Highest category told, 0 unknown. */
    int dl, ul;
    /** Bands with 4 layers DL, 256QAM DL, 64QAM UL and 256QAM UL; bands of 5G in EN-DC. */
    final TreeSet<Integer> four=new TreeSet<>(),dl256=new TreeSet<>(),ul64=new TreeSet<>(),ul256=new TreeSet<>(),nr=new TreeSet<>();
    /** Each combination: bands of its carriers as "3A 3A 7C", with "u" after a band that also transmits. */
    final List<String> combos=new ArrayList<>();

    /** Carriers of a bandwidth class, TS 36.101 table 5.6A-1. */
    static int carriers(char c) {
        switch(c) { case 'a':return 1;case 'b':case 'c':return 2;case 'd':return 3;case 'e':return 4;case 'f':return 5;default:return 1; }
    }

    static UeCapability read(String text) {
        if(text==null||text.contains("дальше не разобрано"))return null;
        UeCapability c=new UeCapability();
        List<Integer> bands=new ArrayList<>();
        Map<Integer,Integer> above=new HashMap<>();
        Set<Integer> low=new HashSet<>(),up=new HashSet<>();                     // places in the band list
        TreeMap<Integer,TreeMap<Integer,Part>> parts=new TreeMap<>();
        ArrayDeque<Integer> indents=new ArrayDeque<>();ArrayDeque<String> names=new ArrayDeque<>();
        for(String line:text.split("\n")) {
            int indent=0;while(indent<line.length()&&line.charAt(indent)==' ')indent++;
            String s=line.substring(indent);if(s.isEmpty())continue;
            while(!indents.isEmpty()&&indents.peek()>=indent) { indents.pop();names.pop(); }
            int cut=s.indexOf(": ");String name=cut<0?s:s.substring(0,cut),value=cut<0?"":s.substring(cut+2);
            if(name.matches("ue-Category(-v\\w+)?")) { int n=number(value);c.dl=Math.max(c.dl,n);c.ul=Math.max(c.ul,n<=8?n:0); }
            else if(name.startsWith("ue-CategoryDL-r")||name.startsWith("ue-CategoryDL-v"))c.dl=Math.max(c.dl,number(value));
            else if(name.startsWith("ue-CategoryUL-r")||name.startsWith("ue-CategoryUL-v"))c.ul=Math.max(c.ul,number(value));
            else if(name.equals("bandNR-r15")&&within(names,"supportedBandListEN-DC-r15")!=null)c.nr.add(number(value));
            else if(name.equals("bandEUTRA"))bands.add(number(value));
            else if(name.equals("bandEUTRA-v9e0")) { int[] at=within(names,"supportedBandListEUTRA-v9e0");if(at!=null&&at[0]>=0)above.put(at[0],number(value)); }
            else if(name.equals("dl-256QAM-r12")||name.equals("ul-64QAM-r12")) {
                int[] at=within(names,"supportedBandListEUTRA-v1250");if(at!=null&&at[0]>=0)(name.startsWith("dl")?low:up).add(at[0]);
            } else {
                int[] at=null;
                switch(name) {
                    case "bandEUTRA-r10":case "ca-BandwidthClassDL-r10":case "ca-BandwidthClassUL-r10":case "supportedMIMO-CapabilityDL-r10":at=within(names,"supportedBandCombination-r10");break;
                    case "bandEUTRA-v1090":at=within(names,"supportedBandCombination-v1090");break;
                    case "fourLayerTM3-TM4-r10":at=within(names,"supportedBandCombination-v10i0");break;
                    case "ul-256QAM-r14":at=within(names,"supportedBandCombination-v1430");break;
                    default:
                }
                if(at!=null&&at[1]>=0) {
                    Part p=parts.computeIfAbsent(at[0],k->new TreeMap<>()).computeIfAbsent(at[1],k->new Part());
                    if(name.equals("bandEUTRA-r10"))p.band=p.band>64?p.band:number(value);
                    else if(name.equals("bandEUTRA-v1090"))p.band=number(value);
                    else if(name.equals("ca-BandwidthClassDL-r10"))p.dl=value.charAt(0);
                    else if(name.equals("ca-BandwidthClassUL-r10"))p.ul=true;
                    else if(name.startsWith("ul-256"))p.ul256=true;
                    else if(name.startsWith("four")||value.startsWith("four")||value.startsWith("eight"))p.four=true;
                }
            }
            indents.push(indent);names.push(name);
        }
        for(int i=0;i<bands.size();i++) {
            int b=bands.get(i)==64&&above.containsKey(i)?above.get(i):bands.get(i);
            if(low.contains(i))c.dl256.add(b);
            if(up.contains(i))c.ul64.add(b);
        }
        for(TreeMap<Integer,Part> m:parts.values()) {
            StringBuilder t=new StringBuilder();
            for(Part p:m.values()) {
                if(p.band<=0)continue;
                if(p.four)c.four.add(p.band);
                if(p.ul256)c.ul256.add(p.band);
                if(p.dl!=0)t.append(t.length()>0?" ":"").append(p.band).append(Character.toUpperCase(p.dl)).append(p.ul?"u":"");
            }
            if(t.length()>0)c.combos.add(t.toString());
        }
        return c.dl==0?null:c;
    }
    private static final class Part { int band;char dl;boolean ul,four,ul256; }
    private static int number(String s) { String t=s.replaceAll("^\\D*(\\d+).*$","$1");return t.matches("\\d{1,4}")?Integer.parseInt(t):0; }
    /** The first two indexes under the innermost line with this name, −1 where there is none; null outside it. */
    private static int[] within(ArrayDeque<String> names,String list) {
        List<Integer> at=new ArrayList<>();
        for(String n:names) { // the innermost first
            if(n.equals(list))return new int[]{at.size()>0?at.get(at.size()-1):-1,at.size()>1?at.get(at.size()-2):-1};
            if(n.startsWith("[")&&n.endsWith("]"))at.add(Integer.parseInt(n.substring(1,n.length()-1)));
        }
        return null;
    }

    static int size(String combo) { int n=0;for(String s:combo.split(" "))n+=carriers(Character.toLowerCase(s.replace("u","").charAt(s.replace("u","").length()-1)));return n; }
    static boolean has(String combo,int band) { for(String s:combo.split(" "))if(s.replaceAll("\\D","").equals(""+band))return true;return false; }
    /** Bands that may be added to this one; itself too when two carriers of it may work together. */
    TreeSet<Integer> partners(int band) {
        TreeSet<Integer> out=new TreeSet<>();
        for(String s:combos)if(has(s,band)) {
            int own=0;
            for(String x:s.split(" ")) {
                String b=x.replace("u","");int n=Integer.parseInt(b.replaceAll("\\D",""));
                if(n!=band)out.add(n);else own+=carriers(Character.toLowerCase(b.charAt(b.length()-1)));
            }
            if(own>1)out.add(band);
        }
        return out;
    }
    /** Most carriers DL in one combination, with this band in it when band is above 0. */
    int most(int band) { int n=0;for(String s:combos)if(band<=0||has(s,band))n=Math.max(n,size(s));return n; }
    /** Bands that may transmit at once in one combination. */
    int mostUl() { int n=0;for(String s:combos) { int k=0;for(String x:s.split(" "))if(x.endsWith("u"))k++;n=Math.max(n,k); }return n; }
    /** Largest combinations with the band: "1A+3A+7A", without repeats. */
    List<String> best(int band) {
        int n=most(band);Set<String> out=new LinkedHashSet<>();
        for(String s:combos)if(n>1&&has(s,band)&&size(s)==n)out.add(s.replace("u","").replace(' ','+'));
        return new ArrayList<>(out);
    }
    static String list(Collection<Integer> c) { return c.isEmpty()?null:c.toString().replaceAll("[\\[\\]]",""); }

    String pack() {
        return dl+"|"+ul+"|"+flat(four)+"|"+flat(dl256)+"|"+flat(ul64)+"|"+flat(ul256)+"|"+flat(nr)+"|"+String.join(";",combos);
    }
    private static String flat(Set<Integer> s) { return s.toString().replaceAll("[\\[\\] ]",""); }
    static UeCapability unpack(String s) {
        String[] p=s==null?new String[0]:s.split("\\|",-1);
        if(p.length!=8)return null;
        try {
            UeCapability c=new UeCapability();c.dl=Integer.parseInt(p[0]);c.ul=Integer.parseInt(p[1]);
            List<TreeSet<Integer>> l=Arrays.asList(c.four,c.dl256,c.ul64,c.ul256,c.nr);
            for(int i=0;i<5;i++)if(!p[i+2].isEmpty())for(String b:p[i+2].split(","))l.get(i).add(Integer.parseInt(b));
            if(!p[7].isEmpty())c.combos.addAll(Arrays.asList(p[7].split(";")));
            return c;
        } catch(NumberFormatException e) { return null; }
    }
}
