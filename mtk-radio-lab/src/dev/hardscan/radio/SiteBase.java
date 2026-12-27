package dev.hardscan.radio;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.util.*;
import java.util.zip.*;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Sites and sectors the user imported: CSV (comma, semicolon or tab), XLSX or KML points. Columns are found by their
 * names in Russian or English. Kept only in the files of the app; a sector is named serving by its cell identity
 * first, and only without one by channel and PCI (BSIC).
 */
final class SiteBase {
    static final int NONE=RadioState.NONE;
    static final class Sector {
        String site="",name="",tech="",band="",address="";
        double lat,lon,azimuth=Double.NaN,beam=Double.NaN,height=Double.NaN;
        int channel=NONE,pci=NONE,area=NONE;
        /** ECI, NCI, the 2G cell number or RNC and cell of 3G (the cell alone when the table has no RNC); −1 unknown. */
        long cell=-1;
        /** eNB of LTE, also when the local cell is not given; −1 unknown. */
        long enb=-1;
        /** Switched off by the word of the table: a passing fault, so it is only marked and otherwise treated as any other. */
        boolean off;
        /** Where its row stands in the file with all the columns; −1 none. */
        long more=-1;
        String key() { return site+"|"+tech+"|"+channel+"|"+pci+"|"+cell+"|"+azimuth+"|"+lat+"|"+lon+"|"+name; }
    }
    static final class Match {
        Sector sector;
        /** Only the site is known: its sector is not in the base. */
        boolean siteOnly;
        String by;
        double metres;
    }
    static final class Import { final List<Sector> sectors=new ArrayList<>();int skipped,removed;String columns="";
        /** Takes the rows as they are; null when only the base is read. */
        Rows rows;
    }
    private static final char CUT='\u001f';
    /**
     * All the columns of the table, a line for a row, beside the base: they are read one at a time by a tap, so that a table of a
     * region does not lie in memory. A line of cells begins with the hash of its sector and the place of the line of names.
     */
    static final class Rows implements Closeable {
        private final OutputStream out;private long at;
        Rows(File f,boolean append) throws IOException { at=append?f.length():0;out=new BufferedOutputStream(new FileOutputStream(f,append),1<<16); }
        private long line(String s) throws IOException {
            byte[] b=(s.replace('\n',' ').replace('\r',' ')+"\n").getBytes(StandardCharsets.UTF_8);
            long from=at;out.write(b);at+=b.length;return from;
        }
        @Override public void close() throws IOException { out.close(); }
    }
    private static String join(String[] r) {
        StringBuilder b=new StringBuilder();
        for(int i=0;i<r.length;i++) { if(i>0)b.append(CUT);b.append(r[i].replace(CUT,' ').trim()); }
        return b.toString();
    }
    /** Names and values of the filled columns of this sector in the order of the table; empty when the file does not have it. */
    static Map<String,String> columns(File f,Sector s) {
        Map<String,String> out=new LinkedHashMap<>();
        if(s.more<0||s.more>=f.length())return out;
        try(RandomAccessFile in=new RandomAccessFile(f,"r")) {
            String[] v=line(in,s.more).split(String.valueOf(CUT),-1);
            // A file of another import: nothing rather than the columns of another cell.
            if(v.length<2||!v[0].equals(hash(s)))return out;
            String[] n=line(in,Long.parseLong(v[1])).split(String.valueOf(CUT),-1);
            for(int i=0;i<n.length&&i+2<v.length;i++)if(!v[i+2].isEmpty())out.put(out.containsKey(n[i])||n[i].isEmpty()?n[i]+" ("+(i+1)+")":n[i],v[i+2]);
        } catch(IOException|NumberFormatException e) { out.clear(); }
        return out;
    }
    private static String line(RandomAccessFile in,long at) throws IOException {
        in.seek(at);ByteArrayOutputStream o=new ByteArrayOutputStream();byte[] b=new byte[2048];
        for(int n;(n=in.read(b))>0&&o.size()<1<<20;) {
            int k=0;while(k<n&&b[k]!='\n')k++;
            o.write(b,0,k);if(k<n)break;
        }
        return new String(o.toByteArray(),StandardCharsets.UTF_8);
    }
    private static String hash(Sector s) { return Integer.toHexString(s.key().hashCode()); }

    /** By latitude, so that the ones on the screen are found at once. */
    private List<Sector> all=new ArrayList<>();
    private Map<String,List<Sector>> ids=new HashMap<>(),codes=new HashMap<>(),nodes=new HashMap<>();

    int size() { return all.size(); }
    List<Sector> all() { return all; }
    int sites() { Set<String> s=new HashSet<>();for(Sector x:all)s.add(x.site+"|"+x.lat+"|"+x.lon);return s.size(); }

    void set(Collection<Sector> next) {
        LinkedHashMap<String,Sector> once=new LinkedHashMap<>();
        for(Sector s:next)once.put(s.key(),s);
        List<Sector> a=new ArrayList<>(once.values());
        a.sort((x,y)->Double.compare(x.lat,y.lat));
        Map<String,List<Sector>> i=new HashMap<>(),c=new HashMap<>(),n=new HashMap<>();
        for(Sector s:a) {
            if(s.cell>=0)i.computeIfAbsent(s.tech+s.cell,k->new ArrayList<>()).add(s);
            if(s.cell>=0&&"3G".equals(s.tech))i.computeIfAbsent("short"+(s.cell&0xffff),k->new ArrayList<>()).add(s);
            if(s.pci!=NONE)c.computeIfAbsent(s.tech+s.pci,k->new ArrayList<>()).add(s);
            if(s.enb>=0)n.computeIfAbsent(s.tech+s.enb,k->new ArrayList<>()).add(s);
        }
        all=a;ids=i;codes=c;nodes=n;
    }

    List<Sector> within(double south,double north,double west,double east) {
        int lo=0,hi=all.size();
        while(lo<hi) { int m=(lo+hi)/2;if(all.get(m).lat<south)lo=m+1;else hi=m; }
        List<Sector> out=new ArrayList<>();
        for(;lo<all.size()&&all.get(lo).lat<=north;lo++) { Sector s=all.get(lo);if(s.lon>=west&&s.lon<=east)out.add(s); }
        return out;
    }

    /** The sectors not farther than this from the track. */
    List<Sector> near(List<DriveLog.Point> track,double metres) {
        Set<Sector> out=new LinkedHashSet<>();DriveLog.Point last=null;
        for(DriveLog.Point p:track) {
            if(last!=null&&MapGeo.metres(last.lat,last.lon,p.lat,p.lon)<metres/10)continue;
            last=p;
            double a=metres/111000,b=a/Math.max(.05,Math.cos(Math.toRadians(p.lat)));
            for(Sector s:within(p.lat-a,p.lat+a,p.lon-b,p.lon+b))if(MapGeo.metres(p.lat,p.lon,s.lat,s.lon)<=metres)out.add(s);
        }
        return new ArrayList<>(out);
    }

    static final double FAR=40000;
    /** The sector of this cell as seen from the place; null when the base does not have it. */
    Match find(String tech,long cell,int area,int channel,int pci,double lat,double lon) {
        if(cell>=0) {
            java.util.function.Predicate<Sector> here=x->area==NONE||x.area==NONE||x.area==area||!"2G".equals(tech),same=x->channel==NONE||x.channel==NONE||x.channel==channel;
            // Two operators may use one number: the channel tells them apart.
            Sector s=nearest(ids.get(tech+cell),lat,lon,Double.MAX_VALUE,here.and(same));
            if(s==null)s=nearest(ids.get(tech+cell),lat,lon,Double.MAX_VALUE,here);
            // Without the RNC the 3G number is unique only in its area.
            if(s==null&&"3G".equals(tech))s=nearest(ids.get("short"+(cell&0xffff)),lat,lon,FAR,
                x->(x.cell<65536||cell<65536)&&(area==NONE||x.area==NONE||x.area==area)&&same.test(x));
            if(s!=null)return match(s,false,"по номеру соты",lat,lon);
        }
        // The table may name the centre of the 5G channel, the phone names the SSB inside of it: up to 50 MHz apart.
        if("NR".equals(tech)&&pci!=NONE&&channel!=NONE&&!Double.isNaN(lat)) {
            double f=NrScan.mhz(channel);
            Sector s=nearest(codes.get(tech+pci),lat,lon,FAR,x->x.channel!=NONE&&Math.abs(NrScan.mhz(x.channel)-f)<=50&&(cell<0||x.cell<0));
            if(s!=null)return match(s,false,"по каналу и PCI, ближайшая",lat,lon);
        }
        // A sector with another number is another cell, however near it is.
        if(pci!=NONE&&channel!=NONE&&!Double.isNaN(lat)) {
            Sector s=nearest(codes.get(tech+pci),lat,lon,FAR,x->x.channel==channel&&(cell<0||x.cell<0)&&(cell<0||!"LTE".equals(tech)||x.enb<0||x.enb==cell>>8));
            if(s!=null)return match(s,false,"2G".equals(tech)?"по ARFCN и BSIC, ближайшая":"3G".equals(tech)?"по UARFCN и PSC, ближайшая":"по каналу и PCI, ближайшая",lat,lon);
        }
        if(cell>=0&&"LTE".equals(tech)) {
            Sector s=nearest(nodes.get(tech+(cell>>8)),lat,lon,Double.MAX_VALUE,x->true);
            if(s!=null)return match(s,true,"по eNB; сектора нет в базе",lat,lon);
        }
        return null;
    }
    /** Another site with the same channel and code is not much farther: the nearest one is only a guess. */
    boolean twin(Match m,double lat,double lon) {
        List<Sector> l=codes.get(m.sector.tech+m.sector.pci);
        if(l!=null)for(Sector s:l)if(s.channel==m.sector.channel&&MapGeo.metres(s.lat,s.lon,m.sector.lat,m.sector.lon)>200&&MapGeo.metres(lat,lon,s.lat,s.lon)<1.7*m.metres+300)return true;
        return false;
    }
    private static Match match(Sector s,boolean siteOnly,String by,double lat,double lon) {
        Match m=new Match();m.sector=s;m.siteOnly=siteOnly;m.by=by;m.metres=MapGeo.metres(lat,lon,s.lat,s.lon);return m;
    }
    private static Sector nearest(List<Sector> from,double lat,double lon,double limit,java.util.function.Predicate<Sector> fits) {
        Sector best=null;double d=limit;
        if(Double.isNaN(lat)) {
            // No place known: only when there is nothing to choose from.
            if(from!=null)for(Sector s:from)if(fits.test(s)) { if(best!=null&&(best.lat!=s.lat||best.lon!=s.lon))return null;best=s; }
            return best;
        }
        if(from!=null)for(Sector s:from)if(fits.test(s)) { double m=MapGeo.metres(lat,lon,s.lat,s.lon);if(m<=d) { d=m;best=s; } }
        return best;
    }

    // ---------- the line under every page ----------
    /** Site, number of the sector and a short address; ≈ when the sector is only the likely one. */
    static String line(Match m,DriveLog.Point now) {
        if(now==null)return "Соты нет";
        String id=now.cell<0?"":"LTE".equals(now.tech)?(now.cell>>8)+"-"+(now.cell&255):"3G".equals(now.tech)&&now.cell>65535?(now.cell>>16)+"-"+(now.cell&0xffff):""+now.cell;
        if(m==null)return now.tech+(id.isEmpty()?"":" · сота "+id)+" · станции нет в базе";
        Sector s=m.sector;String number=m.siteOnly?"":sectorNumber(s),where=shortAddress(s.address);
        return (m.by.contains("ближайшая")?"≈ ":"")+s.site+(m.siteOnly?" · сектора нет в базе":number.isEmpty()?id.isEmpty()?"":" · сота "+id:" · сектор "+number)+(where.isEmpty()?"":" · "+where);
    }
    /** Often the name of the sector is that of the site with a number after it. */
    static String sectorNumber(Sector s) {
        String n=s.name;
        if(n.equals(s.site))return "";
        if(!s.site.isEmpty()&&n.startsWith(s.site)) { String rest=n.substring(s.site.length()).replaceFirst("^[\\s_./-]+","");if(!rest.isEmpty())n=rest; }
        return n.replaceFirst("(?iu)^(сектор|sector|сек\\.?)\\s*","");
    }
    /** Without the postcode, the country and the region. */
    static String shortAddress(String a) {
        StringBuilder b=new StringBuilder();
        for(String p:a.trim().split("\\s*[,;]\\s*")) {
            if(p.isEmpty()||p.matches("(?iu)\\d{6}|россия|рф|российская федерация|(.*\\s)?(область|обл\\.?|край|республика|респ\\.?|район|р-н|округ)(\\s.*)?"))continue;
            p=p.replaceAll("(?iu)(^|\\s)улица(?=\\s|$)","$1ул.").replaceAll("(?iu)(^|\\s)проспект(?=\\s|$)","$1пр-т").replaceAll("(?iu)(^|\\s)(дом|д\\.)\\s*(?=\\d)","$1").replaceFirst("(?iu)^(город\\s+|г\\.\\s*)","");
            b.append(b.length()>0?", ":"").append(p);
        }
        return b.length()==0?a.trim():b.toString();
    }

    // ---------- reading ----------
    static final int LIMIT=40<<20;
    static Import read(InputStream in) throws IOException { return read(in,null); }
    static Import read(InputStream in,Rows rows) throws IOException {
        ByteArrayOutputStream o=new ByteArrayOutputStream();byte[] b=new byte[65536];
        for(int n;(n=in.read(b))>0;) { o.write(b,0,n);if(o.size()>LIMIT)throw new IOException("Файл больше 40 МБ"); }
        return parse(o.toByteArray(),rows);
    }
    static Import parse(byte[] b) throws IOException { return parse(b,null); }
    static Import parse(byte[] b,Rows rows) throws IOException {
        if(b.length>3&&b[0]=='P'&&b[1]=='K')return xlsx(b,rows);
        String text=decode(b);
        String head=text.substring(0,Math.min(text.length(),2000)).toLowerCase(Locale.ROOT);
        if(head.contains("<kml"))return kml(text);
        Import r=new Import();r.rows=rows;
        csv(text,new Table(r,""));
        if(r.sectors.isEmpty())throw new IOException(r.columns.isEmpty()?"Нет строки заголовков с широтой и долготой (lat, lon)":r.removed>0?"Все строки со статусом «демонтирован»":"Ни одной строки с координатами");
        return r;
    }
    private static String decode(byte[] b) {
        String s;
        if(b.length>1&&(b[0]&255)==0xff&&(b[1]&255)==0xfe)s=new String(b,StandardCharsets.UTF_16LE);
        else try { s=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString(); }
        catch(CharacterCodingException e) { s=new String(b,Charset.forName("windows-1251")); }
        return s.startsWith("\ufeff")?s.substring(1):s;
    }
    /** Row by row: all cells of a table of a whole region would not fit into the memory of the app. */
    private static void csv(String text,Table to) {
        int[] n=new int[3];String marks=";\t,";
        boolean inside=false;
        // Marks within quotes belong to an address.
        for(int i=0,line=0;i<text.length()&&line<5;i++) { char c=text.charAt(i);if(c=='"')inside=!inside;if(c=='\n')line++;int k=inside?-1:marks.indexOf(c);if(k>=0)n[k]++; }
        // Semicolons mean that commas are decimal points.
        char sep=n[1]>0&&n[1]>=n[0]?'\t':n[0]>0?';':',';
        List<String> row=new ArrayList<>();StringBuilder cell=new StringBuilder();boolean quoted=false;
        for(int i=0;i<=text.length();i++) {
            char c=i<text.length()?text.charAt(i):'\n';
            if(quoted&&i<text.length()) {
                if(c!='"')cell.append(c);
                else if(i+1<text.length()&&text.charAt(i+1)=='"') { cell.append('"');i++; }
                else quoted=false;
            } else if(c=='"'&&cell.length()==0)quoted=true;
            else if(c==sep||c=='\n') {
                row.add(cell.toString().trim());cell.setLength(0);
                if(c=='\n') { if(row.size()>1||!row.get(0).isEmpty())to.row(row.toArray(new String[0]));row.clear(); }
            } else if(c!='\r')cell.append(c);
        }
    }

    private static final String[][] NAMES={
        {"lat","latitude","широта","lattitude","сш","сшwgs84","широтаwgs84","sitelat","sitelatitude","latwgs84"},
        {"lon","long","lng","longitude","долгота","вд","вдwgs84","долготаwgs84","sitelong","sitelon","sitelongitude","lonwgs84"},
        {"coordinates","coords","координаты","latlon"},
        {"site","sitename","siteid","siteno","bts","btsname","bsname","bs","площадка","названиеплощадки","номерплощадки","сайт","бс","номербс","имябс","названиебс","объект","enodebname","enbname","gnbname","номерплощадкиpl"},
        {"sector","sectorname","sectorid","сектор","сектора","номерсектора","cell","cellname","имясоты","сота","название","name","имя"},
        {"azimuth","azimut","az","азимут","direction","dir","antennaazimuth"},
        {"beam","beamwidth","hbw","hbeamwidth","horizontalbeamwidth","width","ширинадн","дн","ширина"},
        {"tech","technology","rat","system","standard","стандарт","технология","сеть","network"},
        {"earfcn","earfcndl","dlearfcn","nrarfcn","ssbarfcn","channel","канал","номерканала","частотныйканал","arfcn/bcch","bcch/arfcn","bcch/uarfcn/earfcn"},
        {"pci","physcellid","physicalcellid","pcid","sc/pci","psc/pci","pci/psc","pci/sc"},
        {"bsic"},
        {"enb","enodeb","enbid","enodebid","gnb","gnbid","gnodebid"},
        {"cellid","ci","cid","localcellid","lcid","номерсоты"},
        {"eci","ecgi","ecellid","eutrancellid","cellidentity","nci","ucid","utrancellid","cgi"},
        {"tac","lac","tac/lac","lac/tac","taclac","lactac","lac/rac"},
        {"band","диапазон","freqband","frequencyband"},
        {"height","высота","antennaheight","высотаподвеса","hgt"},
        {"psc","primaryscramblingcode","scramblingcode","dlprimaryscramblingcode","scrcode","sc","скремблкод","скремблинговыйкод","скремблирующийкод"},
        {"rnc","rncid"},
        {"uarfcn","uarfcndl","dluarfcn","uarfcndownlink"},
        {"arfcn","bcch","bcchno","bccharfcn"},
        {"lac"},
        {"address","адрес","siteaddress","адресплощадки","адресбс","адресобъекта","addr","улица","street","описание","описаниеплощадки","description","местоположение"},
        {"ncc"},{"bcc"},
        {"населенныйпункт","населённыйпункт","нп","город","city","town","settlement"},
        {"статуссоты","статуссектора","статус","состояниесоты","состояниесектора","состояние","статусбс","cellstatus","sectorstatus","status","sitestatus"},{"radiolabrow"}};
    private static final int LAT=0,LON=1,BOTH=2,SITE=3,SECTOR=4,AZ=5,BEAM=6,TECH=7,CHANNEL=8,PCI=9,BSIC=10,ENB=11,CELL=12,ECI=13,AREA=14,BAND=15,HEIGHT=16,PSC=17,RNC=18,UARFCN=19,ARFCN=20,LAC=21,ADDRESS=22,NCC=23,BCC=24,TOWN=25,STATUS=26,ROW=27;
    static String plain(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("\\(.*?\\)","").replaceAll("[^\\p{L}\\p{N}/]",""); }
    static int[] header(String[] row) {
        int[] at=new int[NAMES.length];Arrays.fill(at,-1);
        for(int k=0;k<NAMES.length;k++)for(String n:NAMES[k]) {
            for(int i=0;i<row.length&&at[k]<0;i++)if(plain(row[i]).equalsIgnoreCase(n))at[k]=i;
            if(at[k]>=0)break;
        }
        return at[LAT]>=0&&at[LON]>=0||at[BOTH]>=0?at:null;
    }
    private static final java.util.regex.Pattern
        REMOVED=java.util.regex.Pattern.compile("(?iu)(^|.*[^\\p{L}])(?<!не )(демонтирован[аоы]?|демонтаж|dismantled|demounted)([^\\p{L}].*|$)"),
        OFF=java.util.regex.Pattern.compile("(?iu)(выключен[аоы]?|отключен[аоы]?|отключён|выкл\\.?|off|switched off)"),
        OFF_PHRASE=java.util.regex.Pattern.compile("(?iu)(^|.*[^\\p{L}])(?<!не )(выключен[аоы]?|отключен[аоы]?|отключён|выкл|off)([^\\p{L}].*|$)");
    /** A status column decides alone; without one, a cell of the row that says so is enough. */
    private static boolean says(String[] r,int[] at,java.util.regex.Pattern p) {
        return at[STATUS]<0?says(r,p):(p==OFF?OFF_PHRASE:p).matcher(get(r,at[STATUS]).replaceAll("\\s+"," ")).matches();
    }
    private static boolean says(String[] r,java.util.regex.Pattern p) {
        for(String c:r) {
            int n=c.length();
            if(n<3||n>200||c.charAt(0)<'A')continue;
            if(p==OFF?n<13&&p.matcher(c).matches():(c.contains("емонт")||c.contains("ЕМОНТ")||c.contains("mount")||c.contains("mantled"))&&p.matcher(c).matches())return true;
        }
        return false;
    }
    /** Rows of one table; the header is looked for in the first 30. */
    private static final class Table {
        final Import out;
        /** The standard the sheet is named after. */
        final String hint;
        private int[] at;
        private int seen;
        private String prefix,area,names;
        private long head=-1;
        private void keep(Sector s,String[] r) {
            if(out.rows==null)return;
            try {
                if(head<0)head=out.rows.line(names);
                s.more=out.rows.line(hash(s)+CUT+head+CUT+join(r));
            } catch(IOException e) { s.more=-1; }
        }
        Table(Import out,String hint) { this.out=out;this.hint=hint; }
        void row(String[] r) {
            if(at!=null&&says(r,at,REMOVED)) { out.removed++;return; }
            if(at!=null) { Sector s=sector(r,at,prefix,area,hint);if(s==null)out.skipped++;else { out.sectors.add(s);keep(s,r); }return; }
            if(seen++>=30||(at=header(r))==null)return;
            StringBuilder used=new StringBuilder(out.columns);
            for(int i:new TreeSet<>(ints(at)))if(i>=0)used.append(used.length()>0?", ":"").append(r[i].replaceAll("\\s+"," "));
            out.columns=used.toString();names=join(r);
            prefix=plain(at[CHANNEL]<0?"":r[at[CHANNEL]]);area=plain(at[AREA]<0?"":r[at[AREA]]);
        }
    }
    private static List<Integer> ints(int[] a) { List<Integer> l=new ArrayList<>();for(int i:a)l.add(i);return l; }
    private static String get(String[] r,int i) { return i<0||i>=r.length?"":r[i].trim(); }
    static double number(String s) {
        s=s.replace("\u00a0","").replace(" ","").replace("°","").replace(',','.');
        if(!s.matches("[-+]?[0-9]+(\\.[0-9]*)?([eE][-+]?[0-9]+)?"))return Double.NaN;
        return Double.parseDouble(s);
    }
    /** 55.5 as well as 55°30'00" N. */
    static double degrees(String s) {
        double d=number(s);
        if(!Double.isNaN(d))return d;
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("[^0-9-]*(-?\\d{1,3})[^0-9]+(\\d{1,2})(?:[^0-9]+(\\d{1,2}(?:[.,]\\d+)?))?[^0-9]*").matcher(s.trim());
        if(!m.matches()||!s.contains("°")&&!s.contains("'"))return Double.NaN;
        double v=Math.abs(Double.parseDouble(m.group(1)))+Double.parseDouble(m.group(2))/60+(m.group(3)==null?0:Double.parseDouble(m.group(3).replace(',','.'))/3600);
        return m.group(1).startsWith("-")||s.matches("(?iu).*([SWЗ]|Ю\\.?\\s*Ш).*")?-v:v;
    }
    private static int whole(String s) { double d=number(s);return Double.isNaN(d)||d<0||d>Integer.MAX_VALUE||d!=Math.rint(d)?NONE:(int)d; }
    private static Sector sector(String[] r,int[] at,String channelName,String areaName,String hint) {
        Sector s=new Sector();
        s.off=says(r,at,OFF);
        s.lat=degrees(get(r,at[LAT]));s.lon=degrees(get(r,at[LON]));
        if(at[LAT]<0||at[LON]<0) {
            String[] c=get(r,at[BOTH]).split("[;\\s]+|,(?=\\s*-?\\d+\\.)");
            if(c.length<2)return null;
            s.lat=number(c[0].replaceAll(",$",""));s.lon=number(c[c.length-1]);
        }
        if(!(Math.abs(s.lat)<=85&&Math.abs(s.lon)<=180)||s.lat==0&&s.lon==0)return null;
        s.site=get(r,at[SITE]);s.name=get(r,at[SECTOR]);
        if(at[SITE]<0) { s.site=s.name;s.name=""; }
        double az=number(get(r,at[AZ]));if(az>=0&&az<=360)s.azimuth=az%360;
        double beam=number(get(r,at[BEAM]));if(beam>0&&beam<=360)s.beam=beam;
        s.height=number(get(r,at[HEIGHT]));
        s.channel=whole(get(r,at[CHANNEL]));s.pci=whole(get(r,at[PCI]));s.area=whole(get(r,at[AREA]));s.band=get(r,at[BAND]);
        s.address=get(r,at[ADDRESS]).replaceAll("\\s+"," ");
        String town=get(r,at[TOWN]).replaceAll("\\s+"," ");
        if(!town.isEmpty()&&!s.address.toLowerCase(Locale.ROOT).contains(town.toLowerCase(Locale.ROOT).replaceFirst("^\\p{L}{1,4}\\.\\s*","")))s.address=town+(s.address.isEmpty()?"":", "+s.address);
        int uarfcn=whole(get(r,at[UARFCN])),arfcn=whole(get(r,at[ARFCN])),psc=whole(get(r,at[PSC])),rnc=whole(get(r,at[RNC])),lac=whole(get(r,at[LAC]));
        String bsic=get(r,at[BSIC]);
        if(bsic.isEmpty()&&get(r,at[NCC]).matches("[0-7]")&&get(r,at[BCC]).matches("[0-7]"))bsic=get(r,at[NCC])+get(r,at[BCC]);
        int enb=whole(get(r,at[ENB]));
        if(enb==0)enb=NONE;
        String named=get(r,at[TECH]);
        s.tech=tech(named.matches("[2-5]")?named+"G":named);
        if(s.tech.isEmpty())s.tech=tech(s.band);
        if(s.tech.isEmpty())s.tech=hint;
        // No other standard has channel numbers as large as these.
        if(s.channel!=NONE&&s.channel>=100000||arfcn!=NONE&&arfcn>=100000)s.tech="NR";
        // One table for all standards with a bare "1800" for the band: only LTE has an eNodeB.
        if(s.tech.isEmpty()&&at[ENB]>=0&&enb!=NONE)s.tech="LTE";
        if(s.tech.isEmpty()&&at[ENB]>=0&&at[NCC]>=0)s.tech=bsic.isEmpty()?s.pci==NONE?"":"3G":"2G";
        if(s.tech.isEmpty()&&s.pci==NONE&&(psc!=NONE||rnc!=NONE||uarfcn!=NONE))s.tech="3G";
        // The only channel is an UTRA one, or the number has an RNC in it.
        if(s.tech.isEmpty()&&bsic.isEmpty()&&s.pci==NONE&&areaName.equals("lac")
            &&(s.channel>=10562&&s.channel<=10838||s.channel>=2937&&s.channel<=3088||number(get(r,at[CELL]))>65535))s.tech="3G";
        if(s.tech.isEmpty()&&s.channel==NONE&&s.pci==NONE&&arfcn!=NONE)s.tech="2G";
        if(s.tech.isEmpty())s.tech=!bsic.isEmpty()&&s.pci==NONE||areaName.equals("lac")?"2G":channelName.contains("nr")||channelName.contains("ssb")||s.channel!=NONE&&s.channel>=100000?"NR":"LTE";
        boolean old="2G".equals(s.tech)||"3G".equals(s.tech);
        if(s.channel==NONE||old)s.channel="3G".equals(s.tech)&&uarfcn!=NONE?uarfcn:!"LTE".equals(s.tech)&&arfcn!=NONE?arfcn:s.channel;
        if(old&&lac!=NONE)s.area=lac;
        if("3G".equals(s.tech)&&psc!=NONE)s.pci=psc;
        if("2G".equals(s.tech)) {
            // BSIC is written as two octal digits, NCC and BCC.
            s.pci=bsic.matches("[0-7]-?[0-7]?")?Integer.parseInt(bsic.replace("-",""),8):NONE;
        }
        double cell=number(get(r,at[CELL]));if(!(cell>=0))cell=-1;
        // MCC-MNC-area-cell gives its last part; the same digits without a separator are too long for a cell number.
        String[] parts=get(r,at[ECI]).split("\\D+");
        double full=parts.length>1?number(parts[parts.length-1]):number(get(r,at[ECI]));
        if(!(full>=0&&full<("NR".equals(s.tech)?1L<<36:1<<28)))full=-1;
        if("LTE".equals(s.tech)) {
            if(enb==NONE&&parts.length==4&&full<256)enb=whole(parts[2]);
            if(enb==NONE)s.cell=(long)(full>255?full:cell>255?cell:-1);
            // A number of another eNodeB is some number of the operator: better none than a wrong one.
            else for(double v:new double[]{full,cell})if(s.cell<0&&v>=0)s.cell=v<256?enb*256L+(long)v:(long)v>>8==enb?(long)v:-1;
        } else s.cell=(long)Math.max(full,cell);
        if("3G".equals(s.tech)&&rnc!=NONE&&s.cell>=0&&s.cell<65536)s.cell|=(long)rnc<<16;
        if("LTE".equals(s.tech))s.enb=enb!=NONE?enb:s.cell>=0?s.cell>>8:-1;
        double row=number(get(r,at[ROW]));if(row>=0)s.more=(long)row;
        if(s.site.isEmpty())s.site=s.enb>=0?"eNB "+s.enb:String.format(Locale.ROOT,"%.5f, %.5f",s.lat,s.lon);
        return s;
    }
    static String tech(String v) {
        String t=v.toUpperCase(Locale.ROOT);
        if(t.contains("LTE")||t.contains("4G")||t.contains("EUTRA"))return "LTE";
        if(t.contains("5G")||t.matches(".*\\bNR.*"))return "NR";
        if(t.contains("GSM")||t.contains("2G")||t.contains("DCS"))return "2G";
        if(t.matches("[GULN]\\d{3,4}(\\D.*)?"))return t.charAt(0)=='G'?"2G":t.charAt(0)=='U'?"3G":t.charAt(0)=='L'?"LTE":"NR";
        if(t.contains("UMTS")||t.contains("3G")||t.contains("WCDMA"))return "3G";
        return "";
    }

    // ---------- XLSX and KML ----------
    private static void sax(byte[] xml,DefaultHandler h) throws IOException {
        try {
            org.xml.sax.XMLReader x=javax.xml.parsers.SAXParserFactory.newInstance().newSAXParser().getXMLReader();
            x.setContentHandler(h);x.setErrorHandler(h);
            x.setEntityResolver((p,s)->new InputSource(new StringReader("")));
            try { x.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true); } catch(org.xml.sax.SAXException e) { /* Android's parser has no such switch and expands no external entities. */ }
            x.parse(new InputSource(new ByteArrayInputStream(xml)));
        } catch(org.xml.sax.SAXException|javax.xml.parsers.ParserConfigurationException e) { throw new IOException("Файл повреждён: "+e.getMessage()); }
    }
    private static Import xlsx(byte[] b,Rows keep) throws IOException {
        TreeMap<String,byte[]> parts=new TreeMap<>();long total=0;
        try(ZipInputStream z=new ZipInputStream(new ByteArrayInputStream(b))) {
            byte[] buf=new byte[65536];
            for(ZipEntry e;(e=z.getNextEntry())!=null;) {
                if(!e.getName().matches("xl/(sharedStrings|workbook|worksheets/[^/]+)\\.xml|xl/_rels/workbook\\.xml\\.rels"))continue;
                ByteArrayOutputStream o=new ByteArrayOutputStream();
                for(int n;(n=z.read(buf))>0;) { o.write(buf,0,n);if((total+=n)>4L*LIMIT)throw new IOException("Таблица слишком большая"); }
                parts.put(e.getName(),o.toByteArray());
            }
        }
        List<String> shared=new ArrayList<>();
        byte[] strings=parts.remove("xl/sharedStrings.xml");
        if(strings!=null)sax(strings,new DefaultHandler() {
            StringBuilder t;boolean in;
            @Override public void startElement(String u,String l,String q,Attributes a) { if(q.equals("si"))t=new StringBuilder();in=q.equals("t"); }
            @Override public void characters(char[] c,int s,int n) { if(in&&t!=null)t.append(c,s,n); }
            @Override public void endElement(String u,String l,String q) { in=false;if(q.equals("si")) { shared.add(t.toString());t=null; } }
        });
        // Sheets are often named after the standard: their names lead to the parts by the relations of the book.
        Map<String,String> names=new HashMap<>(),hints=new HashMap<>();
        byte[] book=parts.remove("xl/workbook.xml"),links=parts.remove("xl/_rels/workbook.xml.rels");
        if(book!=null&&links!=null) {
            sax(book,new DefaultHandler() { @Override public void startElement(String u,String l,String q,Attributes a) { if(q.equals("sheet")&&a.getValue("name")!=null)names.put(a.getValue("r:id"),a.getValue("name")); } });
            sax(links,new DefaultHandler() { @Override public void startElement(String u,String l,String q,Attributes a) {
                String to=a.getValue("Target");
                if(to!=null&&names.containsKey(a.getValue("Id")))hints.put(to.startsWith("/")?to.substring(1):"xl/"+to,tech(names.get(a.getValue("Id"))));
            } });
        }
        Import out=new Import();out.rows=keep;
        for(Map.Entry<String,byte[]> part:parts.entrySet()) {
            byte[] sheet=part.getValue();String hint=hints.getOrDefault(part.getKey(),"");
            Table rows=new Table(out,hint);
            sax(sheet,new DefaultHandler() {
                final List<String> row=new ArrayList<>();final StringBuilder v=new StringBuilder();boolean in;String type;int col;
                @Override public void startElement(String u,String l,String q,Attributes a) {
                    if(q.equals("row"))row.clear();
                    else if(q.equals("c")) {
                        type=a.getValue("t");v.setLength(0);col=0;String r=a.getValue("r");
                        if(r==null)col=row.size()+1;
                        else for(int i=0;i<r.length()&&Character.isLetter(r.charAt(i));i++)col=col*26+Character.toUpperCase(r.charAt(i))-'A'+1;
                    } else in=q.equals("v")||q.equals("t");
                }
                @Override public void characters(char[] c,int s,int n) { if(in)v.append(c,s,n); }
                @Override public void endElement(String u,String l,String q) {
                    in=false;
                    if(q.equals("row")) { if(!row.isEmpty())rows.row(row.toArray(new String[0])); }
                    else if(q.equals("c")&&col>0&&col<=1000) {
                        while(row.size()<col)row.add("");
                        String t=v.toString();
                        if("s".equals(type)&&t.matches("\\d{1,8}")) { int i=Integer.parseInt(t);t=i<shared.size()?shared.get(i):""; }
                        // Whole numbers may be kept as 1300.0.
                        else if(t.matches("-?\\d+\\.0+"))t=t.substring(0,t.indexOf('.'));
                        row.set(col-1,t.trim());
                    }
                }
            });
        }
        if(out.sectors.isEmpty())throw new IOException("В таблице нет листа с колонками широты и долготы (lat, lon)");
        return out;
    }
    private static Import kml(String text) throws IOException {
        Import out=new Import();out.columns="KML: название и координаты";
        sax(text.replaceFirst("^\\s*<\\?xml[^>]*\\?>","").getBytes(StandardCharsets.UTF_8),new DefaultHandler() {
            final StringBuilder t=new StringBuilder();String name="",at;boolean mark,point;
            @Override public void startElement(String u,String l,String q,Attributes a) {
                t.setLength(0);
                if(q.equals("Placemark")) { mark=true;name="";at=null; } else if(q.equals("Point"))point=true;
            }
            @Override public void characters(char[] c,int s,int n) { t.append(c,s,n); }
            @Override public void endElement(String u,String l,String q) {
                if(mark&&q.equals("name"))name=t.toString().trim();
                else if(point&&q.equals("coordinates"))at=t.toString().trim();
                else if(q.equals("Point"))point=false;
                else if(q.equals("Placemark")) {
                    mark=false;String[] c=at==null?new String[0]:at.split(",");
                    double lat=c.length>1?number(c[1]):Double.NaN,lon=c.length>1?number(c[0]):Double.NaN;
                    if(Math.abs(lat)<=85&&Math.abs(lon)<=180) { Sector s=new Sector();s.site=name;s.lat=lat;s.lon=lon;out.sectors.add(s); }
                    else out.skipped++;
                }
            }
        });
        if(out.sectors.isEmpty())throw new IOException("В KML нет точек");
        return out;
    }

    // ---------- the file of the app ----------
    static final String HEADER="site,sector,tech,band,lat,lon,azimuth,beamwidth,height,channel,pci,bsic,enb,eci,tac,address,status";
    /** Two invented sites as a sample of the format. */
    static final String SAMPLE="\ufeffsite;sector;tech;band;lat;lon;azimuth;beamwidth;height;earfcn;pci;bsic;enb;cellid;tac;address\n"
        +"Пример-1;1;LTE;B3;55.000000;37.000000;0;65;30;1300;101;;1001;1;100;г. Город, ул. Примерная, 1\nПример-1;2;LTE;B3;55.000000;37.000000;120;65;30;1300;102;;1001;2;100;г. Город, ул. Примерная, 1\n"
        +"Пример-1;3;LTE;B3;55.000000;37.000000;240;65;30;1300;103;;1001;3;100;г. Город, ул. Примерная, 1\nПример-2;1;GSM;900;55.010000;37.010000;60;65;25;77;;14;;345;12;пос. Примерный, башня\n"
        +"Пример-2;2;UMTS;2100;55.010000;37.010000;180;65;25;10700;205;;;12346;12;пос. Примерный, башня\n";
    void save(File f) throws IOException {
        File t=new File(f.getPath()+".tmp");
        try(Writer w=new BufferedWriter(new OutputStreamWriter(new FileOutputStream(t),StandardCharsets.UTF_8))) {
            w.write(HEADER+",radiolab_row\n");
            for(Sector s:all)w.write(quote(s.site)+","+quote(s.name)+","+(s.tech.isEmpty()?"":s.tech)+","+quote(s.band)+","+s.lat+","+s.lon+","+num(s.azimuth)+","+num(s.beam)+","+num(s.height)
                +","+num(s.channel)+","+("2G".equals(s.tech)?"":num(s.pci))+","+("2G".equals(s.tech)&&s.pci!=NONE?Integer.toString(s.pci,8):"")
                +","+(s.enb<0?"":""+s.enb)+","+(s.cell<0?"":""+s.cell)+","+num(s.area)+","+quote(s.address)+","+(s.off?"выключен":"")+","+(s.more<0?"":""+s.more)+"\n");
        }
        if(!t.renameTo(f))throw new IOException("База не сохранена");
    }
    static String quote(String s) { return s.matches("[^\",;\\r\\n]*")?s:"\""+s.replace("\"","\"\"")+"\""; }
    private static String num(double v) { return Double.isNaN(v)?"":String.valueOf(v); }
    private static String num(int v) { return v==NONE?"":String.valueOf(v); }
}
