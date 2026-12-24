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
        String site="",name="",tech="",band="";
        double lat,lon,azimuth=Double.NaN,beam=Double.NaN,height=Double.NaN;
        int channel=NONE,pci=NONE,area=NONE;
        /** ECI, NCI or the 2G cell number; −1 unknown. */
        long cell=-1;
        /** eNB of LTE, also when the local cell is not given; −1 unknown. */
        long enb=-1;
        String key() { return site+"|"+tech+"|"+channel+"|"+pci+"|"+cell+"|"+azimuth+"|"+lat+"|"+lon+"|"+name; }
    }
    static final class Match {
        Sector sector;
        /** Only the site is known: its sector is not in the base. */
        boolean siteOnly;
        String by;
        double metres;
    }
    static final class Import { final List<Sector> sectors=new ArrayList<>();int skipped;String columns=""; }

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
            Sector s=nearest(ids.get(tech+cell),lat,lon,Double.MAX_VALUE,x->area==NONE||x.area==NONE||x.area==area||!"2G".equals(tech));
            if(s!=null)return match(s,false,"по номеру соты",lat,lon);
        }
        // A sector with another number is another cell, however near it is.
        if(pci!=NONE&&channel!=NONE) {
            Sector s=nearest(codes.get(tech+pci),lat,lon,FAR,x->x.channel==channel&&(cell<0||x.cell<0)&&(cell<0||!"LTE".equals(tech)||x.enb<0||x.enb==cell>>8));
            if(s!=null)return match(s,false,"2G".equals(tech)?"по ARFCN и BSIC, ближайшая":"по каналу и PCI, ближайшая",lat,lon);
        }
        if(cell>=0&&"LTE".equals(tech)) {
            Sector s=nearest(nodes.get(tech+(cell>>8)),lat,lon,Double.MAX_VALUE,x->true);
            if(s!=null)return match(s,true,"по eNB; сектора нет в базе",lat,lon);
        }
        return null;
    }
    private static Match match(Sector s,boolean siteOnly,String by,double lat,double lon) {
        Match m=new Match();m.sector=s;m.siteOnly=siteOnly;m.by=by;m.metres=MapGeo.metres(lat,lon,s.lat,s.lon);return m;
    }
    private static Sector nearest(List<Sector> from,double lat,double lon,double limit,java.util.function.Predicate<Sector> fits) {
        Sector best=null;double d=limit;
        if(from!=null)for(Sector s:from)if(fits.test(s)) { double m=MapGeo.metres(lat,lon,s.lat,s.lon);if(m<=d) { d=m;best=s; } }
        return best;
    }

    // ---------- reading ----------
    static final int LIMIT=40<<20;
    static Import read(InputStream in) throws IOException {
        ByteArrayOutputStream o=new ByteArrayOutputStream();byte[] b=new byte[65536];
        for(int n;(n=in.read(b))>0;) { o.write(b,0,n);if(o.size()>LIMIT)throw new IOException("Файл больше 40 МБ"); }
        return parse(o.toByteArray());
    }
    static Import parse(byte[] b) throws IOException {
        if(b.length>3&&b[0]=='P'&&b[1]=='K')return xlsx(b);
        String text=decode(b);
        String head=text.substring(0,Math.min(text.length(),2000)).toLowerCase(Locale.ROOT);
        if(head.contains("<kml"))return kml(text);
        Import r=new Import();
        table(csv(text),r);
        if(r.sectors.isEmpty())throw new IOException(r.columns.isEmpty()?"Нет строки заголовков с широтой и долготой (lat, lon)":"Ни одной строки с координатами");
        return r;
    }
    private static String decode(byte[] b) {
        String s;
        if(b.length>1&&(b[0]&255)==0xff&&(b[1]&255)==0xfe)s=new String(b,StandardCharsets.UTF_16LE);
        else try { s=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString(); }
        catch(CharacterCodingException e) { s=new String(b,Charset.forName("windows-1251")); }
        return s.startsWith("\ufeff")?s.substring(1):s;
    }
    static List<String[]> csv(String text) {
        int[] n=new int[3];String marks=";\t,";
        for(int i=0,line=0;i<text.length()&&line<5;i++) { char c=text.charAt(i);if(c=='\n')line++;int k=marks.indexOf(c);if(k>=0)n[k]++; }
        // Semicolons mean that commas are decimal points.
        char sep=n[1]>0&&n[1]>=n[0]?'\t':n[0]>0?';':',';
        List<String[]> rows=new ArrayList<>();List<String> row=new ArrayList<>();StringBuilder cell=new StringBuilder();boolean quoted=false;
        for(int i=0;i<=text.length();i++) {
            char c=i<text.length()?text.charAt(i):'\n';
            if(quoted&&i<text.length()) {
                if(c!='"')cell.append(c);
                else if(i+1<text.length()&&text.charAt(i+1)=='"') { cell.append('"');i++; }
                else quoted=false;
            } else if(c=='"'&&cell.length()==0)quoted=true;
            else if(c==sep||c=='\n') {
                row.add(cell.toString().trim());cell.setLength(0);
                if(c=='\n') { if(row.size()>1||!row.get(0).isEmpty())rows.add(row.toArray(new String[0]));row.clear(); }
            } else if(c!='\r')cell.append(c);
        }
        return rows;
    }

    private static final String[][] NAMES={
        {"lat","latitude","широта","lattitude","sitelat","sitelatitude","latwgs84"},
        {"lon","long","lng","longitude","долгота","sitelong","sitelon","sitelongitude","lonwgs84"},
        {"coordinates","coords","координаты","latlon"},
        {"site","sitename","siteid","siteno","bts","btsname","bsname","bs","площадка","названиеплощадки","номерплощадки","сайт","бс","номербс","имябс","названиебс","объект","enodebname","enbname","gnbname"},
        {"sector","sectorname","sectorid","cell","cellname","сектор","номерсектора","имясоты","сота","название","name","имя"},
        {"azimuth","azimut","az","азимут","direction","dir","antennaazimuth"},
        {"beam","beamwidth","hbw","hbeamwidth","horizontalbeamwidth","width","ширинадн","дн","ширина"},
        {"tech","technology","rat","system","standard","стандарт","технология","сеть","network"},
        {"earfcn","earfcndl","dlearfcn","arfcn","bcch","bcchno","bccharfcn","nrarfcn","ssbarfcn","channel","канал","uarfcn"},
        {"pci","physcellid","physicalcellid","pcid"},
        {"bsic"},
        {"enb","enodeb","enbid","enodebid","gnb","gnbid","gnodebid"},
        {"cellid","ci","cid","localcellid","lcid","номерсоты"},
        {"eci","ecgi","ecellid","eutrancellid","cellidentity","nci"},
        {"tac","lac","tac/lac","lac/tac","taclac","lactac"},
        {"band","диапазон","freqband","frequencyband"},
        {"height","высота","antennaheight","высотаподвеса","hgt"}};
    private static final int LAT=0,LON=1,BOTH=2,SITE=3,SECTOR=4,AZ=5,BEAM=6,TECH=7,CHANNEL=8,PCI=9,BSIC=10,ENB=11,CELL=12,ECI=13,AREA=14,BAND=15,HEIGHT=16;
    private static String plain(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("\\(.*?\\)","").replaceAll("[^\\p{L}\\p{N}/]",""); }
    static int[] header(String[] row) {
        int[] at=new int[NAMES.length];Arrays.fill(at,-1);
        for(int k=0;k<NAMES.length;k++)for(String n:NAMES[k]) {
            for(int i=0;i<row.length&&at[k]<0;i++)if(plain(row[i]).equalsIgnoreCase(n))at[k]=i;
            if(at[k]>=0)break;
        }
        return at[LAT]>=0&&at[LON]>=0||at[BOTH]>=0?at:null;
    }
    private static void table(List<String[]> rows,Import out) {
        int[] at=null;int first=0;String[] head=null;
        for(;first<Math.min(rows.size(),30)&&at==null;first++)at=header(head=rows.get(first));
        if(at==null)return;
        StringBuilder used=new StringBuilder(out.columns);
        for(int i:at)if(i>=0)used.append(used.length()>0?", ":"").append(head[i]);
        out.columns=used.toString();
        String prefix=plain(at[CHANNEL]<0?"":head[at[CHANNEL]]),area=plain(at[AREA]<0?"":head[at[AREA]]);
        for(int r=first;r<rows.size();r++) {
            Sector s=sector(rows.get(r),at,prefix,area);
            if(s==null)out.skipped++;else out.sectors.add(s);
        }
    }
    private static String get(String[] r,int i) { return i<0||i>=r.length?"":r[i].trim(); }
    private static double number(String s) {
        s=s.replace("\u00a0","").replace(" ","").replace("°","").replace(',','.');
        if(!s.matches("[-+]?[0-9]+(\\.[0-9]*)?([eE][-+]?[0-9]+)?"))return Double.NaN;
        return Double.parseDouble(s);
    }
    private static int whole(String s) { double d=number(s);return Double.isNaN(d)||d<0||d>Integer.MAX_VALUE||d!=Math.rint(d)?NONE:(int)d; }
    private static Sector sector(String[] r,int[] at,String channelName,String areaName) {
        Sector s=new Sector();
        s.lat=number(get(r,at[LAT]));s.lon=number(get(r,at[LON]));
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
        String bsic=get(r,at[BSIC]);
        s.tech=tech(get(r,at[TECH]));
        if(s.tech.isEmpty())s.tech=tech(s.band);
        if(s.tech.isEmpty())s.tech=!bsic.isEmpty()&&s.pci==NONE||areaName.equals("lac")?"2G":channelName.contains("nr")||channelName.contains("ssb")||s.channel!=NONE&&s.channel>=100000?"NR":"LTE";
        if("2G".equals(s.tech)) {
            // BSIC is written as two octal digits, NCC and BCC.
            s.pci=bsic.matches("[0-7]{1,2}")?Integer.parseInt(bsic,8):NONE;
        }
        int enb=whole(get(r,at[ENB]));String eci=get(r,at[ECI]);double cell=number(get(r,at[CELL]));
        if(eci.contains("-"))eci=eci.substring(eci.lastIndexOf('-')+1);
        double full=number(eci);
        if(full>=0)s.cell=(long)full;
        else if("LTE".equals(s.tech)) {
            if(cell>255)s.cell=(long)cell;
            else if(cell>=0&&enb!=NONE)s.cell=enb*256L+(long)cell;
        } else if(cell>=0)s.cell=(long)cell;
        if("LTE".equals(s.tech))s.enb=enb!=NONE?enb:s.cell>=0?s.cell>>8:-1;
        if(s.site.isEmpty())s.site=s.enb>=0?"eNB "+s.enb:String.format(Locale.ROOT,"%.5f, %.5f",s.lat,s.lon);
        return s;
    }
    static String tech(String v) {
        String t=v.toUpperCase(Locale.ROOT);
        if(t.contains("LTE")||t.contains("4G")||t.contains("EUTRA"))return "LTE";
        if(t.contains("5G")||t.matches(".*\\bNR.*"))return "NR";
        if(t.contains("GSM")||t.contains("2G")||t.contains("DCS"))return "2G";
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
    private static Import xlsx(byte[] b) throws IOException {
        TreeMap<String,byte[]> parts=new TreeMap<>();long total=0;
        try(ZipInputStream z=new ZipInputStream(new ByteArrayInputStream(b))) {
            byte[] buf=new byte[65536];
            for(ZipEntry e;(e=z.getNextEntry())!=null;) {
                if(!e.getName().matches("xl/(sharedStrings|worksheets/sheet\\d+)\\.xml"))continue;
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
        Import out=new Import();
        for(byte[] sheet:parts.values()) {
            List<String[]> rows=new ArrayList<>();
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
                    if(q.equals("row")) { if(!row.isEmpty())rows.add(row.toArray(new String[0])); }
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
            table(rows,out);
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
    static final String HEADER="site,sector,tech,band,lat,lon,azimuth,beamwidth,height,channel,pci,bsic,enb,eci,tac";
    /** Two invented sites as a sample of the format. */
    static final String SAMPLE="\ufeffsite;sector;tech;band;lat;lon;azimuth;beamwidth;height;earfcn;pci;bsic;enb;cellid;tac\n"
        +"Пример-1;1;LTE;B3;55.000000;37.000000;0;65;30;1300;101;;1001;1;100\nПример-1;2;LTE;B3;55.000000;37.000000;120;65;30;1300;102;;1001;2;100\n"
        +"Пример-1;3;LTE;B3;55.000000;37.000000;240;65;30;1300;103;;1001;3;100\nПример-2;1;GSM;900;55.010000;37.010000;60;65;25;77;;14;;345;12\n";
    void save(File f) throws IOException {
        File t=new File(f.getPath()+".tmp");
        try(Writer w=new BufferedWriter(new OutputStreamWriter(new FileOutputStream(t),StandardCharsets.UTF_8))) {
            w.write(HEADER+"\n");
            for(Sector s:all)w.write(quote(s.site)+","+quote(s.name)+","+(s.tech.isEmpty()?"":s.tech)+","+quote(s.band)+","+s.lat+","+s.lon+","+num(s.azimuth)+","+num(s.beam)+","+num(s.height)
                +","+num(s.channel)+","+("2G".equals(s.tech)?"":num(s.pci))+","+("2G".equals(s.tech)&&s.pci!=NONE?Integer.toString(s.pci,8):"")
                +","+(s.enb<0?"":""+s.enb)+","+(s.cell<0?"":""+s.cell)+","+num(s.area)+"\n");
        }
        if(!t.renameTo(f))throw new IOException("База не сохранена");
    }
    static String quote(String s) { return s.matches("[^\",;\\r\\n]*")?s:"\""+s.replace("\"","\"\"")+"\""; }
    private static String num(double v) { return Double.isNaN(v)?"":String.valueOf(v); }
    private static String num(int v) { return v==NONE?"":String.valueOf(v); }
}
