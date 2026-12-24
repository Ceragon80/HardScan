package dev.hardscan.radio;

import java.io.*;
import java.nio.charset.*;
import java.util.*;
import java.util.zip.*;

/** Import of sites, the choice of the serving sector, the drive log and its export. All cells here are invented. */
public final class MapTest {
    private static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }
    private static void near(double a,double b,double by,String what) { check(Math.abs(a-b)<=by,what+": "+a+" != "+b); }
    private static byte[] utf(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    public static void main(String[] args) throws Exception { geo();files();matching();carriers();drive();text();sources();System.out.println("MapTest OK"); }

    private static void geo() {
        near(MapGeo.lat(MapGeo.y(55.5)),55.5,1e-9,"mercator");near(MapGeo.y(0),.5,1e-12,"equator");
        near(MapGeo.metres(55,37,56,37),111195,50,"degree");near(MapGeo.bearing(55,37,55,38),90,1,"east");
        double[] q=MapGeo.away(55,37,120,1500);
        near(MapGeo.metres(55,37,q[0],q[1]),1500,.5,"away");near(MapGeo.bearing(55,37,q[0],q[1]),120,.05,"direction");
        near(MapGeo.turn(350,10),20,1e-9,"turn over north");near(MapGeo.turn(10,350),-20,1e-9,"turn back");
    }

    private static void files() throws Exception {
        List<SiteBase.Sector> a=SiteBase.parse(utf(SiteBase.SAMPLE)).sectors;
        check(a.size()==4,"sample rows "+a.size());
        check(a.get(1).cell==1001*256+2&&a.get(1).pci==102&&a.get(1).channel==1300&&a.get(1).area==100,"LTE sector");
        check(a.get(3).tech.equals("2G")&&a.get(3).pci==12&&a.get(3).cell==345,"2G sector, octal BSIC");
        // Excel in Russian: windows-1251, semicolons, decimal commas, a title above the header.
        SiteBase.Import r=SiteBase.parse("Список БС;;;\r\nПлощадка;Широта;Долгота;Азимут;EARFCN;PCI;eNodeB ID;Cell ID\r\nТест;55,1;37,2;240;1300;7;1002;3\r\nПлохая;;;1;1;1;1;1\r\n".getBytes(Charset.forName("windows-1251")));
        SiteBase.Sector s=r.sectors.get(0);
        check(r.sectors.size()==1&&r.skipped==1&&s.site.equals("Тест")&&s.lat==55.1&&s.lon==37.2&&s.azimuth==240&&s.cell==1002*256+3,"windows-1251");
        s=SiteBase.parse(utf("name,lat,lon,eci\n\"A, \"\"b\"\"\",55.1,37.2,250-02-256513\n")).sectors.get(0);
        check(s.site.equals("A, \"b\"")&&s.cell==256513&&s.enb==1002,"quotes and a full number: "+s.site+" "+s.cell);
        s=SiteBase.parse(utf("site\ttech\tcoordinates\tnrarfcn\tpci\nx\t\t55.1, 37.2\t640000\t321\n")).sectors.get(0);
        check(s.tech.equals("NR")&&s.lat==55.1&&s.lon==37.2,"NR, one column of coordinates");
        s=SiteBase.parse(utf("<?xml version=\"1.0\"?><kml><Document><Placemark><name>K &amp; 1</name><Point><coordinates>37.2,55.1,0</coordinates></Point></Placemark></Document></kml>")).sectors.get(0);
        check(s.site.equals("K & 1")&&s.lat==55.1,"kml");
        ByteArrayOutputStream o=new ByteArrayOutputStream();
        try(ZipOutputStream z=new ZipOutputStream(o)) {
            z.putNextEntry(new ZipEntry("xl/sharedStrings.xml"));
            z.write(utf("<sst><si><t>Сайт</t></si><si><t>lat</t></si><si><r><t>l</t></r><r><t>on</t></r></si><si><t>PCI</t></si><si><t>EARFCN</t></si></sst>"));z.closeEntry();
            z.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            z.write(utf("<worksheet><sheetData><row><c r=\"A1\" t=\"s\"><v>0</v></c><c r=\"B1\" t=\"s\"><v>1</v></c><c r=\"C1\" t=\"s\"><v>2</v></c><c r=\"D1\" t=\"s\"><v>3</v></c><c r=\"F1\" t=\"s\"><v>4</v></c></row>"
                +"<row><c r=\"A2\" t=\"inlineStr\"><is><t>Икс</t></is></c><c r=\"B2\"><v>55.1</v></c><c r=\"C2\"><v>37.2</v></c><c r=\"D2\"><v>5.0</v></c><c r=\"F2\"><v>1300</v></c></row></sheetData></worksheet>"));z.closeEntry();
        }
        s=SiteBase.parse(o.toByteArray()).sectors.get(0);
        check(s.site.equals("Икс")&&s.pci==5&&s.channel==1300&&s.lon==37.2,"xlsx");
        for(String bad:new String[]{"","a;b\n1;2\n","lat;lon\nx;y\n"})try { SiteBase.parse(utf(bad));check(false,"accepted: "+bad); } catch(IOException e) { /* right */ }
        SiteBase b=new SiteBase();b.set(a);b.set(new ArrayList<>(b.all()));
        File f=File.createTempFile("sites",".csv");b.save(f);
        SiteBase c=new SiteBase();try(InputStream in=new FileInputStream(f)) { c.set(SiteBase.read(in).sectors); }
        f.delete();
        check(c.size()==4&&c.sites()==2,"saved "+c.size());
        for(int i=0;i<4;i++)check(c.all().get(i).key().equals(b.all().get(i).key()),"round trip "+c.all().get(i).key());
    }

    private static SiteBase base() throws IOException { SiteBase b=new SiteBase();b.set(SiteBase.parse(utf(SiteBase.SAMPLE)).sectors);return b; }
    private static void matching() throws Exception {
        SiteBase b=base();int no=RadioState.NONE;
        SiteBase.Match m=b.find("LTE",1001*256+2,100,1300,102,55.01,37);
        check(m!=null&&!m.siteOnly&&m.sector.azimuth==120&&m.by.contains("номеру"),"by number");near(m.metres,1112,2,"distance");
        m=b.find("LTE",1001*256+77,100,1300,102,55.01,37);
        check(m!=null&&m.siteOnly,"another sector of a known eNB is not named by PCI");
        check(b.find("LTE",2002*256+2,100,1300,102,55.01,37)==null,"a foreign cell with the same PCI is not this sector");
        m=b.find("LTE",-1,no,1300,103,55.01,37);
        check(m!=null&&m.sector.azimuth==240&&m.by.contains("PCI"),"by PCI without a number");
        check(b.find("LTE",-1,no,1300,103,57,37)==null,"PCI too far away");
        check(b.find("LTE",-1,no,1301,103,55.01,37)==null,"another channel");
        check(b.find("2G",345,12,77,12,55,37)!=null,"2G by number");check(b.find("2G",345,13,77,12,55,37)==null,"2G, another LAC");
        check(b.find("2G",-1,no,77,12,55,37)!=null,"2G by BSIC");
    }

    private static RadioState.Sim lte() {
        RadioState.Sim s=new RadioState.Sim();s.tech="LTE";s.band=3;s.earfcn=1300;s.pci=102;s.eci=1001*256+2;s.tac=100;s.rsrp=-87;s.rsrq=-11;s.sinr=14;s.dlMbps=42.5;s.ulMbps=3;s.ta="14 ≈ 1094 м";
        RadioState.Carrier c=new RadioState.Carrier();c.active=c.primary=true;c.channel=1300;c.pci=102;s.carriers.add(c);
        c=new RadioState.Carrier();c.active=true;c.index=1;c.channel=1300;c.pci=103;s.carriers.add(c);
        return s;
    }
    private static MapDraw map() throws IOException {
        MapDraw d=new MapDraw();d.w=720;d.h=1280;d.d=2;d.sites=base();d.lat=54.9915;d.lon=37.009;d.now=DriveLog.of(lte(),0,1000,d.lat,d.lon);
        d.centre(d.lat,d.lon);d.zoom=14;
        return d;
    }
    private static void carriers() throws Exception {
        MapDraw d=map();d.locate(lte());
        check(d.serving!=null&&d.serving.sector.pci==102,"serving");check(d.others.size()==1&&d.others.get(0).sector.pci==103,"added carrier");
        String s=String.join("\n",d.lines());
        check(s.contains("Пример-1 · 2 · азимут 120°")&&s.contains("от оси")&&s.contains("по TA ≈ 1.09 км"),s);
        check(!s.contains("—")&&!s.contains("-2147"),"no empty fields: "+s);
        double x=d.cx+(100-360)/d.world();d.zoom(1.5,100,200);near(d.cx+(100-360)/d.world(),x,1e-12,"place under the fingers");
        d=new MapDraw();d.w=720;d.h=1280;d.d=2;
        check(String.join("\n",d.lines()).equals("SIM 1 · нет сети\nЖдём координаты GPS"),"empty map");d.locate(null);
    }

    private static void drive() throws Exception {
        DriveLog l=new DriveLog();
        DriveLog.Point p=DriveLog.of(lte(),0,1000,55,37);
        check(p.v[DriveLog.CARRIERS]==2&&p.cellName().equals("1001-2")&&p.band.equals("B3"),"point");near(p.v[DriveLog.DISTANCE],1094,1,"TA");
        check(l.add(p),"first");
        check(!l.add(DriveLog.of(lte(),0,2000,55,37)),"standing still");check(l.add(DriveLog.of(lte(),0,11500,55,37)),"every ten seconds");
        check(l.add(DriveLog.of(lte(),0,12500,55.001,37)),"moved");
        check(l.add(DriveLog.of(lte(),1,12600,55.001,37)),"the other SIM");
        check(DriveLog.of(new RadioState.Sim(),0,1,1,1)==null,"no network");
        RadioState.Sim g=new RadioState.Sim();g.tech="2G";g.earfcn=77;g.pci=12;g.cell="LAC 12 · CID 345";g.rxlev=-71;g.ta="2";
        DriveLog.Point q=DriveLog.of(g,1,13000,55,37);
        check(q.cell==345&&q.area==12&&q.band.equals("GSM900")&&q.v[DriveLog.LEVEL]==-71&&q.v[DriveLog.DISTANCE]==1107,"2G point");
        check(DriveLog.name(q,DriveLog.PCI).equals("BSIC 14"),"BSIC in octal");
        RadioState.Sim floor=lte();floor.rsrp=-140;check(Double.isNaN(DriveLog.of(floor,0,1,55,37).v[DriveLog.LEVEL]),"floor of the scale");
        l.add(q);
        File f=File.createTempFile("drive",".csv");f.delete();
        DriveLog.append(f,l.points().subList(0,2));
        try(FileOutputStream o=new FileOutputStream(f,true)) { o.write(utf("\n123,1,LTE,B")); } // cut by the end of the process
        DriveLog.append(f,l.points().subList(2,l.points().size()));
        List<DriveLog.Point> back=DriveLog.load(f);f.delete();
        check(back.size()==l.points().size(),"loaded "+back.size());
        for(int i=0;i<back.size();i++)check(DriveLog.line(back.get(i)).equals(DriveLog.line(l.points().get(i))),"line "+i);

        DriveLog big=new DriveLog();
        for(int i=0;i<5000;i++) { RadioState.Sim s=lte();s.rsrp=-70-i%50;big.add(DriveLog.of(s,0,i*1000L,55+i*1e-4,37)); }
        check(big.points().size()==5000,"long drive");
        StringWriter w=new StringWriter();DriveLog.kml(w,big.points(),base().all(),DriveLog.LEVEL,DriveLog.MY_MAPS);
        check(w.toString().split("<Placemark>",-1).length-1==DriveLog.MY_MAPS,"limit of My Maps");
        for(int m=0;m<DriveLog.TITLES.length;m++) {
            w=new StringWriter();DriveLog.kml(w,l.points(),base().all(),m,0);
            javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new org.xml.sax.InputSource(new StringReader(w.toString())));
            check(w.toString().split("<Placemark>",-1).length-1==l.points().size()+4,"kml "+m);
        }
        check(base().near(l.points(),5000).size()==4&&base().near(l.points(),500).size()==3,"sites by the track");
    }

    private static void text() {
        double[] v={-79,-80,-85,-95,-105,-111};int[] want={0,0,1,2,3,4};
        for(int i=0;i<v.length;i++)check(DriveLog.step(v[i],DriveLog.LEVEL)==want[i],"colour "+v[i]);
        DriveLog.Palette p=new DriveLog.Palette(DriveLog.BAND);DriveLog.Point a=DriveLog.of(lte(),0,1,1,1),b=DriveLog.of(lte(),0,1,1,1);b.band="B7";
        check(p.color(a)!=p.color(b)&&p.color(a)==p.color(a)&&p.legend().size()==2,"names have colours");
    }

    private static void sources() {
        check(MapSource.OSM.address(3,1,2,"","").equals("https://tile.openstreetmap.org/3/1/2.png"),"osm");
        check(MapSource.YANDEX.address(3,1,2,"k{x}","").endsWith("&apikey=k{x}"),"key is not a pattern");
        check(MapSource.OWN.address(3,1,2,"https://a.example/{z}/{y}/{x}","").equals("https://a.example/3/2/1"),"own");
        check(MapSource.template("https://a.example/{z}/{y}/{x}.png?v=1")&&!MapSource.template("http://a.example/{z}/{y}/{x}")&&!MapSource.template("https://a.example/{z}/{z}/{x}"),"template");
        for(MapSource s:MapSource.values())for(double z=2;z<=20;z+=.5) { int l=s.level(z,2.75f);check(l>=1&&l<=s.most,"level"); }
    }
}
