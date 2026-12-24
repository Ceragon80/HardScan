package dev.hardscan.radio;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

/**
 * Text tree of one LTE or NR RRC message (3GPP TS 36.331, unaligned PER) for the details of a signalling message.
 * The definitions come from assets/lte_rrc.bin (format and generator: tools/rrc_schema.py).
 * The text is for the screen and holds TMSI, RNTI and IMSI; it must not go to the journal. The place of the phone, its IMEI
 * and names of networks around are never put into it.
 */
final class RrcTree {
    static final String HIDDEN="скрыто";
    private static final Pattern PRIVATE=Pattern.compile("^imei|^(coarse|waypoint)?location(info|coordinates|report|-r)|ellipsoid|velocity|^heightue|gnss-tod"
        +"|ssid|^bt-(addr|name)|^w(lan|t)-(mac|name|id)|ike-identity|ip-address|callerid",Pattern.CASE_INSENSITIVE);
    private static final int LINES=4000, ALL_LINES=60000, DEPTH=80;

    private static final class Node {
        char kind;
        boolean ext;
        long lb,ub;
        boolean bounded,floor;
        int content=-1;
        String[] names=new String[0];
        int[] refs;
        boolean[] optional;
        /** Number of root entries; the rest are extension additions. */
        int root;
    }
    private final Node[] nodes;
    private final Map<Integer,Integer> roots=new HashMap<>();

    RrcTree(InputStream gz) throws IOException {
        List<Node> all=new ArrayList<>();
        try(BufferedReader in=new BufferedReader(new InputStreamReader(new GZIPInputStream(gz),StandardCharsets.UTF_8))) {
            for(String line;(line=in.readLine())!=null;) {
                String[] f=line.split("\t",-1);
                if(f[0].equals("R")) {
                    for(int i=1;i<f.length;i++) {
                        String[] r=f[i].split("=");
                        roots.put(Integer.parseInt(r[0],16),Integer.parseInt(r[1]));
                    }
                } else all.add(node(f));
            }
        }
        nodes=all.toArray(new Node[0]);
    }

    private static Node node(String[] f) {
        Node n=new Node();
        n.kind=f[0].charAt(0);
        if(f.length<2)return n;
        n.ext=f[1].equals("1");
        if("SCE".indexOf(n.kind)<0) {
            n.floor=!f[2].equals("-");n.bounded=n.floor&&!f[3].equals("-");
            if(n.floor)n.lb=Long.parseLong(f[2]);
            if(n.bounded)n.ub=Long.parseLong(f[3]);
            if(f.length>4&&!f[4].equals("-"))n.content=Integer.parseInt(f[4]);
            return n;
        }
        List<String> items=new ArrayList<>(Arrays.asList(f).subList(2,f.length));
        n.root=items.indexOf("|");
        if(n.root<0)n.root=items.size(); else items.remove(n.root);
        n.names=new String[items.size()];n.refs=new int[items.size()];n.optional=new boolean[items.size()];
        for(int i=0;i<n.names.length;i++) {
            String[] p=items.get(i).split(":");
            n.names[i]=p[0];
            if(n.kind=='E')continue;
            n.refs[i]=Integer.parseInt(p[1]);n.optional[i]=p[2].equals("1");
        }
        return n;
    }

    /** null when the channel has no definition; a message that ends early keeps the part read before the error. */
    String text(int type,byte[] data) { return text(type,data,LINES); }

    /** Of a capability every combination matters: with several bands it takes more lines than a screen should hold. */
    String whole(int type,byte[] data) { return text(type,data,ALL_LINES); }

    private String text(int type,byte[] data,int limit) {
        Integer root=roots.get(type);
        if(root==null)return null;
        StringBuilder out=new StringBuilder();
        Reader r=new Reader(data,out);
        r.limit=limit;
        try { r.value(root,"",0,false); }
        catch(RuntimeException e) { out.append(out.length()>0&&out.charAt(out.length()-1)!='\n'?"\n":"").append("… дальше не разобрано\n"); }
        return out.toString();
    }

    /** Set when a recording starts: the decoder has no access to the assets. */
    static volatile RrcTree shared;
    /** The same for the messages of 5G (TS 38.331): assets/nr_rrc.bin, tools/nr_rrc_schema.py. */
    static volatile RrcTree nr;
    /** The same for the messages of 3G (TS 25.331): assets/umts_rrc.bin, tools/umts_rrc_schema.py. */
    static volatile RrcTree umts;

    /** "1,3,7,…,66" of UE-EUTRA-Capability, or null. A band above 64 is written as 64 with its number in the v9e0 list. */
    String bands(byte[] capability) { return bandsOf(whole(0x2c4,capability)); }

    /**
     * PUSCH ports the phone can use: 1 without supportedMIMO-CapabilityUL in any band combination (TS 36.306),
     * 2 when it is there (the network then decides), 0 when the message does not tell or was not read to its end.
     */
    static int ulPorts(String capability) {
        if(capability==null||capability.contains("дальше не разобрано")||!capability.contains("supportedBandCombination-r10: ")
            ||!capability.contains("bandParametersUL-r10"))return 0;
        return capability.contains("supportedMIMO-CapabilityUL")?2:1;
    }

    static String bandsOf(String text) {
        if(text==null)return null;
        List<Integer> bands=new ArrayList<>();
        Map<Integer,Integer> above=new HashMap<>();
        int part=0,index=-1,announced=-1;
        for(String line:text.split("\n")) {
            String s=line.trim();
            if(s.startsWith("supportedBandListEUTRA: ")&&announced<0) {
                part=1;announced=Integer.parseInt(s.substring(24).split(" ")[0]);
            } else if(s.startsWith("supportedBandListEUTRA-v9e0: "))part=2;
            else if(s.startsWith("[")&&s.endsWith("]"))index=Integer.parseInt(s.substring(1,s.length()-1));
            else if(part==1&&s.startsWith("bandEUTRA: "))bands.add(Integer.parseInt(s.substring(11)));
            else if(part==2&&s.startsWith("bandEUTRA-v9e0: "))above.put(index,Integer.parseInt(s.substring(16)));
            else if(!s.startsWith("halfDuplex"))part=0;
        }
        if(bands.isEmpty()||bands.size()!=announced)return null;
        java.util.TreeSet<Integer> all=new java.util.TreeSet<>();
        for(int i=0;i<bands.size();i++) {
            Integer band=bands.get(i)==64?above.get(i):bands.get(i);
            if(band==null)return null;
            all.add(band);
        }
        return all.toString().replaceAll("[\\[\\] ]","");
    }

    static boolean hidden(String name) { return PRIVATE.matcher(name).find(); }

    private final class Reader {
        private final byte[] data;
        private final StringBuilder out;
        private int pos,lines,limit=LINES;
        Reader(byte[] data,StringBuilder out) { this.data=data;this.out=out; }

        private long bits(int n) {
            if(n<0||n>63||pos+n>data.length*8)throw new IndexOutOfBoundsException();
            long v=0;
            for(int i=0;i<n;i++,pos++)v=v<<1|(data[pos>>3]>>7-(pos&7)&1);
            return v;
        }
        private boolean bit() { return bits(1)!=0; }
        private long range(long lb,long ub) { return lb+bits(64-Long.numberOfLeadingZeros(ub-lb)); }
        private int length() {
            if(!bit())return (int)bits(7);
            if(bit())throw new IllegalArgumentException("fragments"); // 16 K and more: no RRC message is that long
            return (int)bits(14);
        }
        /** Normally small number (X.691 11.6). */
        private int small() {
            if(!bit())return (int)bits(6);
            int n=length();
            if(n>3)throw new IllegalArgumentException();
            return (int)bits(8*n);
        }
        private int size(Node n) {
            boolean more=n.ext&&bit();
            if(more||!n.bounded||n.ub>=65536)return length();
            return (int)range(n.lb,n.ub);
        }
        private byte[] octets(int count) {
            if(count<0||pos+8L*count>8L*data.length)throw new IndexOutOfBoundsException();
            byte[] b=new byte[count];
            for(int i=0;i<count;i++)b[i]=(byte)bits(8);
            return b;
        }
        private void line(int depth,String s) {
            if(++lines>limit)throw new IllegalStateException("too long");
            for(int i=0;i<depth;i++)out.append("  ");
            out.append(s).append('\n');
        }
        private void leaf(int depth,String name,String v,boolean hide) { line(depth,(name.isEmpty()?"":name+": ")+(hide?HIDDEN:v)); }

        private void value(int ref,String name,int depth,boolean hide) {
            if(depth>DEPTH)throw new IllegalStateException("too deep");
            hide|=hidden(name);
            Node n=nodes[ref];
            switch(n.kind) {
                case 'N': leaf(depth,name,"NULL",hide);return;
                case 'Z': { boolean v=bit();leaf(depth,name,v?"true":"false",hide);return; }
                case 'I':
                    // Every INTEGER of the module has both bounds and no extension (checked by the generator).
                    leaf(depth,name,Long.toString(range(n.lb,n.ub)),hide);
                    return;
                case 'E': {
                    int i=n.ext&&bit()?n.root+small():(int)range(0,n.root-1);
                    if(i<n.root||n.names.length>i)leaf(depth,name,n.names[i],hide);
                    else leaf(depth,name,"новое значение "+(i-n.root),hide);
                    return;
                }
                case 'B': {
                    int size=size(n);
                    StringBuilder v=new StringBuilder();
                    boolean hex=size>=8&&size%4==0;
                    if(hex)for(int i=0;i<size;i+=4)v.append(Character.toUpperCase(Character.forDigit((int)bits(4),16)));
                    else for(int i=0;i<size;i++)v.append(bit()?'1':'0');
                    leaf(depth,name,"'"+v+(hex?"'H":"'B"),hide);
                    return;
                }
                case 'O': {
                    byte[] b=octets(size(n));
                    if(n.content<0||hide) { leaf(depth,name,"<"+b.length+" байт>",hide);return; }
                    line(depth,name);
                    nested(b,n.content,"",depth+1,false);
                    return;
                }
                case 'L': {
                    int size=size(n);
                    line(depth,name+": "+size+(size==1?" элемент":" элем."));
                    for(int i=0;i<size;i++) value(n.content,"["+i+"]",depth+1,hide);
                    return;
                }
                case 'C': choice(n,name,depth,hide);return;
                case 'S': {
                    int inner=depth;
                    if(!name.isEmpty()) { line(depth,name);inner++; }
                    sequence(n,inner,hide);
                    return;
                }
                default: throw new IllegalArgumentException();
            }
        }

        private void choice(Node n,String name,int depth,boolean hide) {
            boolean more=n.ext&&bit();
            int i=more?n.root+small():(int)range(0,n.root-1);
            if(!name.isEmpty()) { line(depth,name);depth++; }
            if(!more) { value(n.refs[i],n.names[i],depth,hide);return; }
            byte[] b=octets(length());
            if(i<n.names.length)nested(b,n.refs[i],n.names[i],depth,hide);
            else leaf(depth,"новое поле","<"+b.length+" байт>",hide);
        }

        private void sequence(Node n,int depth,boolean hide) {
            boolean more=n.ext&&bit();
            boolean[] present=new boolean[n.root];
            for(int i=0;i<n.root;i++)present[i]=!n.optional[i]||bit();
            for(int i=0;i<n.root;i++)if(present[i])value(n.refs[i],n.names[i],depth,hide);
            if(!more)return;
            int count=bit()?length():(int)bits(6)+1;
            boolean[] added=new boolean[count];
            for(int i=0;i<count;i++)added[i]=bit();
            for(int i=0;i<count;i++) {
                if(!added[i])continue;
                byte[] b=octets(length());
                int k=n.root+i;
                if(k>=n.names.length)leaf(depth,"новое поле","<"+b.length+" байт>",hide);
                else nested(b,n.refs[k],n.names[k].equals("[[")?"":n.names[k],depth,hide);
            }
        }

        private void nested(byte[] b,int ref,String name,int depth,boolean hide) {
            Reader r=new Reader(b,out);
            r.lines=lines;r.limit=limit;
            r.value(ref,name,depth,hide);
            lines=r.lines;
        }
    }
}
