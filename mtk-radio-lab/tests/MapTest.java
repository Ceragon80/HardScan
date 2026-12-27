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

    /** The header of the operator's own report; all rows are invented. */
    private static final String[] REPORT={"Регион","Имя соты","Номер площадки PL","Дата вкл. по статистике","Дата вкл. (NIOSS официальная)","Дата вкл. ручной ввод","Вендор","Имя БС","Диапазон","№ сектора","Номер несущей","CellID","CGI","eNodeB_ID","Тип антенны","Тип поляризации","Азимут","Высота подвеса","С. Ш. WGS84","В. Д. WGS84","Адрес","Мех. угол","Эл. угол","Суммарный угол","Massive MIMO","Длина(м)","ТипКаб","Затухание кабеля(dB)","Тип шаринга","Ведущий оператор","Операторы в шаринге","Тип шаринга (пояснение)","TRX","ARFCN/BCCH","TCH","Ширина полосы(LTE)","LAC/TAC","NCC","BCC","SC/PCI","HSN","RAC","URA","Стат CellAvl","Высота сооружения","Населенный пункт","Вых-я мощность, Вт"};
    private static String row(String... v) {
        String[] r=new String[REPORT.length];Arrays.fill(r,"");
        for(int i=0;i<v.length;i+=2) { int k=Arrays.asList(REPORT).indexOf(v[i]);check(k>=0,v[i]);r[k]=v[i+1]; }
        return String.join(";",r)+"\r\n";
    }
    private static void report() throws IOException {
        String[] place={"Имя БС","BS_Test","Номер площадки PL","PL1","С. Ш. WGS84","55,1","В. Д. WGS84","37,2","Адрес","\"Примерный край; г. Город, ул. Новая, 5\"","Населенный пункт","г. Город","Высота подвеса","30","Высота сооружения","70"};
        java.util.function.Function<String[],String> with=x->{ List<String> l=new ArrayList<>(Arrays.asList(place));l.addAll(Arrays.asList(x));return row(l.toArray(new String[0])); };
        for(int bare=0;bare<2;bare++) {
            boolean b=bare==1;
            String t=String.join(";",REPORT)+"\r\n"
                +with.apply(new String[]{"Диапазон",b?"900":"GSM900","№ сектора","1","CellID","501","CGI","250-99-12-501","Азимут","0","ARFCN/BCCH","60","TCH","61,62","LAC/TAC","12","NCC","2","BCC","5","eNodeB_ID","0"})
                +with.apply(new String[]{"Диапазон",b?"2100":"UMTS2100","№ сектора","2","CellID","12346","CGI","250991212346","Азимут","120","ARFCN/BCCH","10700","LAC/TAC","12","SC/PCI","205"})
                +with.apply(new String[]{"Диапазон",b?"1800":"LTE1800","№ сектора","3","CellID","3","CGI","250-99-1001-3","eNodeB_ID","1001","Азимут","240","ARFCN/BCCH","1300","LAC/TAC","100","SC/PCI","303","Ширина полосы(LTE)","20"})
                +with.apply(new String[]{"Диапазон",b?"2600":"LTE2600","№ сектора","1","CellID","77001","eNodeB_ID","1001","ARFCN/BCCH","3100","LAC/TAC","100","SC/PCI","304"});
            SiteBase.Sector five=SiteBase.parse((String.join(";",REPORT)+"\r\n"+with.apply(new String[]{"Диапазон",b?"2100":"NR2100","№ сектора","1","CellID","9","eNodeB_ID","1001","ARFCN/BCCH","428000","SC/PCI","77"})).getBytes("windows-1251")).sectors.get(0);
            check(five.tech.equals("NR")&&five.channel==428000&&five.pci==77,"report 5G "+five.tech);
            SiteBase.Import in=SiteBase.parse(t.getBytes("windows-1251"));List<SiteBase.Sector> l=in.sectors;
            check(l.size()==4&&in.skipped==0&&in.columns.contains("№ сектора")&&!in.columns.contains("Имя соты"),"report "+in.columns);
            SiteBase.Sector g=l.get(0),u=l.get(1),e=l.get(2);
            check(g.tech.equals("2G")&&g.cell==501&&g.channel==60&&g.pci==21&&g.area==12&&g.height==30,"report 2G");
            check(u.tech.equals("3G")&&u.cell==12346&&u.channel==10700&&u.pci==205&&u.azimuth==120,"report 3G");
            check(e.tech.equals("LTE")&&e.cell==1001*256+3&&e.channel==1300&&e.pci==303&&e.area==100&&e.lat==55.1&&e.lon==37.2,"report 4G");
            check(l.get(3).cell<0&&l.get(3).enb==1001,"a number of another eNodeB");
            SiteBase base=new SiteBase();base.set(l);
            check(station(base,at("LTE",1001*256+3,100,1300,303),55,37).equals("BS_Test · сектор 3 · Город, ул. Новая, 5"),"report line "+station(base,at("LTE",1001*256+3,100,1300,303),55,37));
            check(station(base,at("3G",(9L<<16)+12346,12,10700,205),55,37).startsWith("BS_Test · сектор 2"),"report 3G line");
            check(station(base,at("2G",501,12,60,21),Double.NaN,Double.NaN).startsWith("BS_Test · сектор 1"),"report 2G line");
        }
        String t=String.join(";",REPORT)+";Статус\r\n";String[] base={"№ сектора","1","CellID","3","eNodeB_ID","1001","Диапазон","LTE1800","ARFCN/BCCH","1300","SC/PCI","303"};
        for(String status:new String[]{"Работает","Демонтирован","выключен","ДЕМОНТИРОВАНА","Сектор демонтирован 01.02.2020","не демонтирован"}) {
            List<String> l=new ArrayList<>(Arrays.asList(place));l.addAll(Arrays.asList(base));l.set(1,"BS "+status.length());
            t+=row(l.toArray(new String[0])).trim()+";"+status+"\r\n";
        }
        SiteBase.Import in=SiteBase.parse(utf(t));
        check(in.removed==3&&in.sectors.size()==3&&in.skipped==0,"dismantled "+in.removed+" "+in.sectors.size());
        check(!in.sectors.get(0).off&&in.sectors.get(1).off&&!in.sectors.get(2).off,"switched off");
        // A status column decides alone; without one any cell of the row may say it.
        String[][] rows={{"Работает","Демонтаж старой опоры"},{"Выключен (авария)",""},{"","выключен"},{"Демонтирована",""},{"не выключена",""}};
        t="Имя БС;Широта;Долгота;Статус соты;Примечание\r\n";for(String[] r:rows)t+="A;55,1;37,2;"+r[0]+";"+r[1]+"\r\n";
        SiteBase.Import own=SiteBase.parse(utf(t)),any=SiteBase.parse(utf(t.replace("Статус соты","Поле")));
        check(own.removed==1&&own.sectors.size()==4&&own.columns.contains("Статус соты"),"status column "+own.removed);
        check(!own.sectors.get(0).off&&own.sectors.get(1).off&&!own.sectors.get(2).off&&!own.sectors.get(3).off,"status column: off");
        check(any.removed==2&&any.sectors.get(1).off,"no status column "+any.removed);
        SiteBase off=new SiteBase();off.set(in.sectors.subList(1,2));
        check(off.find("LTE",-1,SiteBase.NONE,1300,303,55,37)!=null&&off.find("LTE",1001*256+3,SiteBase.NONE,1300,303,55,37)!=null,"a switched off sector is found as any other");
        File f=File.createTempFile("sites",".csv");off.save(f);check(SiteBase.parse(java.nio.file.Files.readAllBytes(f.toPath())).sectors.get(0).off,"status is kept");f.delete();
        near(SiteBase.degrees("55°30'36\""),55.51,1e-9,"degrees");near(SiteBase.degrees("37° 15,0' в.д."),37.25,1e-9,"минуты");
        check(Double.isNaN(SiteBase.degrees("нет")),"no degrees");
    }

    /** Tables of 2G and 3G, their cells with and without a place, and the line under the pages. */
    private static DriveLog.Point at(String tech,long cell,int area,int channel,int pci) { DriveLog.Point p=new DriveLog.Point();p.tech=tech;p.cell=cell;p.area=area;p.channel=channel;p.pci=pci;return p; }
    private static String station(SiteBase b,DriveLog.Point p,double lat,double lon) { return SiteBase.line(b.find(p.tech,p.cell,p.area,p.channel,p.pci,lat,lon),p); }
    private static void stations() throws IOException {
        int no=SiteBase.NONE;double nan=Double.NaN;
        SiteBase b=base();
        check(station(b,at("LTE",1001*256+2,100,1300,102),nan,nan).equals("Пример-1 · сектор 2 · Город, ул. Примерная, 1"),"LTE without a place");
        check(station(b,at("LTE",1001*256+9,100,1300,99),nan,nan).equals("Пример-1 · сектора нет в базе · Город, ул. Примерная, 1"),"site only");
        check(station(b,at("LTE",5*256+1,100,1300,99),55,37).equals("LTE · сота 5-1 · станции нет в базе"),"unknown");
        check(station(b,at("LTE",-1,no,1300,101),55,37).startsWith("≈ Пример-1 · сектор 1"),"by code");
        check(b.find("LTE",-1,no,1300,101,nan,nan)==null,"a code needs a place");
        check(station(b,at("3G",(77L<<16)+12346,12,10700,205),55,37).equals("Пример-2 · сектор 2 · пос. Примерный, башня"),"3G cell without the RNC in the table");
        check(b.find("3G",(77L<<16)+12346,13,10700,1,55,37)==null,"another area");
        check(SiteBase.line(null,null).equals("Соты нет"),"no cell");

        List<SiteBase.Sector> l=SiteBase.parse(utf("Адрес;БС;Cell Name;Широта;Долгота;RNC;Cell ID;LAC;PSC;UARFCN\n\"100000, Россия, Примерный край, г. Город, улица Новая, д. 5\";AB12;AB12_3;55,2;37,3;77;500;12;301;10650\n")).sectors;
        SiteBase.Sector s=l.get(0);
        check(s.tech.equals("3G")&&s.cell==(77L<<16)+500&&s.pci==301&&s.channel==10650&&s.area==12,"3G table");
        b.set(l);
        check(station(b,at("3G",(77L<<16)+500,12,10650,301),nan,nan).equals("AB12 · сектор 3 · Город, ул. Новая, 5"),"short address");
        File f=File.createTempFile("sites",".csv");b.save(f);s=SiteBase.parse(java.nio.file.Files.readAllBytes(f.toPath())).sectors.get(0);f.delete();
        check(s.tech.equals("3G")&&s.cell==(77L<<16)+500&&s.pci==301&&s.address.contains("Новая"),"saved base");

        l=SiteBase.parse(utf("site,tech,lat,lon,earfcn,uarfcn,arfcn,pci,psc,bsic,tac,lac,cellid,rnc,enb\nA,L1800,55,37,1300,,,7,,,100,,1,,9\nA,U2100,55,37,,10700,,,8,,,12,3,4,\nA,G900,55,37,,,60,,,2-5,,13,44,,\n")).sectors;
        check(l.get(0).tech.equals("LTE")&&l.get(0).cell==9*256+1&&l.get(0).channel==1300&&l.get(0).area==100,"mixed 4G");
        check(l.get(1).tech.equals("3G")&&l.get(1).cell==(4<<16)+3&&l.get(1).channel==10700&&l.get(1).pci==8&&l.get(1).area==12,"mixed 3G");
        check(l.get(2).tech.equals("2G")&&l.get(2).cell==44&&l.get(2).channel==60&&l.get(2).pci==21&&l.get(2).area==13,"mixed 2G");

        java.io.ByteArrayOutputStream o=new java.io.ByteArrayOutputStream();
        try(java.util.zip.ZipOutputStream z=new java.util.zip.ZipOutputStream(o)) {
            String[] x={"xl/workbook.xml","<workbook xmlns:r=\"x\"><sheets><sheet name=\"Соты 3G\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>",
                "xl/_rels/workbook.xml.rels","<Relationships><Relationship Id=\"rId1\" Target=\"worksheets/sheet1.xml\"/></Relationships>",
                "xl/worksheets/sheet1.xml","<worksheet><sheetData><row><c r=\"A1\" t=\"str\"><v>lat</v></c><c r=\"B1\" t=\"str\"><v>lon</v></c><c r=\"C1\" t=\"str\"><v>ci</v></c></row><row><c r=\"A2\"><v>55</v></c><c r=\"B2\"><v>37</v></c><c r=\"C2\"><v>9</v></c></row></sheetData></worksheet>"};
            for(int i=0;i<x.length;i+=2) { z.putNextEntry(new java.util.zip.ZipEntry(x[i]));z.write(utf(x[i+1]));z.closeEntry(); }
        }
        s=SiteBase.parse(o.toByteArray()).sectors.get(0);
        check(s.tech.equals("3G")&&s.cell==9,"sheet named after the standard");
    }

    public static void main(String[] args) throws Exception {stations();report(); geo();files();matching();carriers();turned();drive();text();sources();fingers();cards();around();System.out.println("MapTest OK"); }
    private static SiteBase.Sector sector(String site,String tech,String band,int channel,double azimuth) {
        SiteBase.Sector s=new SiteBase.Sector();s.site=s.name=site;s.tech=tech;s.band=band;s.channel=channel;s.lat=55;s.lon=37;s.azimuth=azimuth;s.beam=60;return s;
    }
    /** Whose the cells of the tables are. */
    private static void around() {
        SiteBase b=new SiteBase();List<SiteBase.Sector> l=new ArrayList<>();
        String[][] x={{"BS_1","1","55","37","100","г. Город, ул. Новая, 1"},{"BS_1","2","55","37","101","г. Город, ул. Новая, 1"},{"BS_2","3","55.01","37","102","г. Город, ул. Очень длинная улица имени кого-то ещё, 25 корпус 3"},
            {"BS_3","1","55.3","37","102",""},{"BS_4","1","55.02","37","103","г. Другой, ул. Старая, 7"},{"BS_5","1","54.985","37","103",""}};
        for(String[] v:x) { SiteBase.Sector s=sector(v[0],"LTE","B3",1300,0);s.name=v[1];s.lat=Double.parseDouble(v[2]);s.lon=Double.parseDouble(v[3]);s.pci=Integer.parseInt(v[4]);s.address=v[5];l.add(s); }
        b.set(l);
        SiteBase.Match own=b.find("LTE",-1,SiteBase.NONE,1300,100,55,37);
        Nearby n=new Nearby(b,55.002,37,own);
        check(String.join("|",n.of("LTE",1300,101,-1)).equals("BS_1 · 2|ул. Новая, 1|222 м"),String.join("|",n.of("LTE",1300,101,-1)));
        check(n.of("LTE",1300,102,-1)[1].startsWith("ул. Очень")&&Nearby.brief("BTS_00_00123_X").equals("00123")&&Nearby.brief("Башня 7").equals("Башня 7"),"the town once, the number of the station");
        check(n.of("LTE",1300,103,-1)[0].equals("≈ BS_5 · 1"),"two sites with one PCI, no address "+n.of("LTE",1300,103,-1)[0]);
        check(Nearby.gone(1000,300,1)==0&&Nearby.gone(2500,300,1)==30&&Nearby.gone(11499,300,1)>299&&Nearby.gone(11600,300,1)==0,"a running line");
        check(n.of("LTE",1301,102,-1)==null&&n.of("LTE",1300,SiteBase.NONE,-1)==null&&n.of("2G",70,-1,-1)==null,"not in the base");
        check(new Nearby(b,Double.NaN,Double.NaN,own).of("LTE",1300,102,-1)!=null&&new Nearby(b,Double.NaN,Double.NaN,null).of("LTE",1300,102,-1)==null,"from our own station, or not at all");
    }
    /** All the columns of a table, one row of them by a tap, and the power against the broadcast one. */
    private static void cards() throws Exception {
        File rows=File.createTempFile("sites",".rows"),base=File.createTempFile("sites",".csv");
        String place="С. Ш. WGS84;55,1;В. Д. WGS84;37,2;Имя БС;T_1;Диапазон;LTE1800;eNodeB_ID;1001;ARFCN/BCCH;1300;Высота подвеса;30;Суммарный угол;5;Ширина полосы(LTE);10;Вых-я мощность, Вт;";
        String a=row((place+"40;№ сектора;1;CellID;1;SC/PCI;11;Азимут;0;Вендор;Первый").split(";")),b=row((place+"20;№ сектора;2;CellID;2;SC/PCI;12;Азимут;120;Адрес;\"ул. Новая\"").split(";"));
        SiteBase.Import r;
        try(SiteBase.Rows keep=new SiteBase.Rows(rows,false)) { r=SiteBase.parse(utf(String.join(";",REPORT)+"\r\n"+a+b),keep); }
        try(SiteBase.Rows keep=new SiteBase.Rows(rows,true)) { r.sectors.addAll(SiteBase.parse(utf("Сайт;lat;lon;PCI;EARFCN;Свой столбец\nX;55,3;37;5;300;да\n"),keep).sectors); }
        SiteBase all=new SiteBase();all.set(r.sectors);all.save(base);
        all.set(SiteBase.parse(java.nio.file.Files.readAllBytes(base.toPath())).sectors);
        SiteBase.Sector one=null,two=null,x=null;
        for(SiteBase.Sector s:all.all())if(s.pci==11)one=s;else if(s.pci==12)two=s;else x=s;
        Map<String,String> t=SiteBase.columns(rows,one),u=SiteBase.columns(rows,two);
        check("Первый".equals(t.get("Вендор"))&&"40".equals(t.get("Вых-я мощность, Вт"))&&!t.containsKey("HSN")&&u.get("Вендор")==null&&"ул. Новая".equals(u.get("Адрес")),"columns "+t+u);
        check(SiteBase.columns(rows,x).toString().equals("{Сайт=X, lat=55,3, lon=37, PCI=5, EARFCN=300, Свой столбец=да}"),"a second table "+SiteBase.columns(rows,x));
        long at=one.more;one.more=two.more;check(SiteBase.columns(rows,one).isEmpty(),"never the row of another sector");one.more=at;
        near(SiteCard.power(t),46.02,.01,"watts");near(SiteCard.power(Collections.singletonMap("Power, dBm","43")),43,0,"dBm");
        check(Double.isNaN(SiteCard.power(Collections.singletonMap("Мощность","20"))),"no unit, no power");
        // RS 15.2 dBm and 50 blocks: 43 dBm at P-A 0, 40 dBm at −3.
        near(SiteCard.port(15,1,0,50)[0],42.78,.01,"port");near(SiteCard.port(15,1,Double.NaN,50)[0],39.77,.01,"the usual P-A of P-B 1");
        SiteCard.Air air=new SiteCard.Air();air.si=new OtaScan.CellSi();air.si.rsPower=15;air.si.ulRb=50;air.si.pa=5;
        air.si.config=CellParams.over(CellParams.split(",\"sib2\":{\"pB\":1}",false),CellParams.split(",\"eci\":"+one.cell,true));air.level=-100;air.metres=1000;
        String card=SiteCard.text(one,t,air);
        check(card.contains("P-B 1 · P-A 0 дБ")&&card.contains("≈ 42.8 дБм · 19 Вт")&&card.contains("40 Вт · 46.0 дБм")&&card.contains("суммой двух портов")&&card.contains("теряется 115 дБ")&&card.contains("≈ 343 м")&&card.contains("Вендор: Первый"),card);
        check(SiteCard.text(two,u,air).contains("Сходится с одним портом"),"one port");
        check(SiteCard.verdict(new double[]{42,42},30).contains("меньше одного порта на 12.0 дБ"),SiteCard.verdict(new double[]{42,42},30));
        air.si.pa=0;check(SiteCard.text(two,u,air).contains("39.8…42.8"),"P-A unknown: both bounds");
        SibCache.put("1300/11",air.si,null,new String[6]);
        check(SibCache.of(1300,11,one.cell)!=null&&SibCache.of(1300,11,one.cell+1)==null&&SibCache.of(1300,11,-1)==null,"another cell with the same PCI");
        SibCache.pa("1300/11",3);check(SiteCard.pA(SibCache.of(1300,11,one.cell))==-3,"P-A joins the SIBs");SibCache.LTE.clear();
        check(SiteCard.text(one,Collections.emptyMap(),new SiteCard.Air()).contains("Загрузите её ещё раз"),"a base of an older version");
        MapDraw m=new MapDraw();m.d=1;m.w=400;m.h=600;m.zoom=17;m.centre(one.lat,one.lon);m.sites=all;
        List<String[]> l=m.at(m.px(one.lat,one.lon),m.py(one.lat,one.lon));
        check(l.size()==2&&m.touched.get(l.get(0))==one&&m.touched.get(l.get(1))==two,"the sectors of the site");
        rows.delete();base.delete();
    }
    /** Networks of one place under other names, one over another. */
    private static void fingers() {
        MapDraw m=new MapDraw();m.d=1;m.w=400;m.h=600;m.zoom=17;m.centre(55,37);m.sites=new SiteBase();
        m.sites.set(new ArrayList<>(Arrays.asList(sector("A_G","2G","GSM900",70,60),sector("A_G","2G","GSM900",71,180),sector("A_L","LTE","B3",1300,60),sector("A_L","LTE","B7",2900,60),sector("A_N","NR","n78",640000,300))));
        float x=m.px(55,37),y=m.py(55,37);
        List<String[]> l=m.at(x,y);
        check(l.size()==5&&l.get(0)[0].startsWith("5G · n78")&&l.get(4)[0].startsWith("2G"),"all the networks of the place "+l.size());
        for(double up:new double[]{0,90}) {
            m.up=up;double t=Math.toRadians(60-up);
            l=m.at(x+(float)Math.sin(t)*30,y-(float)Math.cos(t)*30);
            check(l.size()==3&&l.get(0)[0].contains("B3")&&l.get(1)[0].contains("B7")&&l.get(2)[1].contains("ARFCN 70"),"one beam over another, turned by "+up+": "+l.size());
        }
        m.up=0;check(m.at(x+150,y).isEmpty(),"beyond the beams");
        double[] me=MapGeo.away(55,37,90,250);m.lat=me[0];m.lon=me[1];
        SiteBase.Match n=new SiteBase.Match();n.sector=m.sites.within(54,56,36,38).get(0);n.by="по номеру соты";n.metres=250;m.now[0].serving=n;m.now[0].point=DriveLog.of(lte(),0,1000,m.lat,m.lon);
        l=m.at((x+m.px(m.lat,m.lon))/2,(y+m.py(m.lat,m.lon))/2+8);
        check(l.size()==1&&l.get(0)[0].startsWith("Наша сота · SIM 1")&&l.get(0)[1].contains("Замер"),"the line to the serving cell");
        check(m.at(x,y).size()==5,"told once");m.lat=Double.NaN;m.showSites=false;check(m.at(x,y).isEmpty(),"hidden sites");
    }

    private static void geo() {
        near(MapGeo.lat(MapGeo.y(55.5)),55.5,1e-9,"mercator");near(MapGeo.y(0),.5,1e-12,"equator");
        near(MapGeo.metres(55,37,56,37),111195,50,"degree");near(MapGeo.bearing(55,37,55,38),90,1,"east");
        double[] q=MapGeo.away(55,37,120,1500);
        near(MapGeo.metres(55,37,q[0],q[1]),1500,.5,"away");near(MapGeo.bearing(55,37,q[0],q[1]),120,.05,"direction");
        check(!MapGeo.apart(520,546,78)&&!MapGeo.apart(5000,6200,78)&&MapGeo.apart(500,3000,78)&&MapGeo.apart(5000,1000,78)&&!MapGeo.apart(300,1107,553.5),"GPS and TA");
        near(MapGeo.turn(350,10),20,1e-9,"turn over north");near(MapGeo.turn(10,350),-20,1e-9,"turn back");
    }

    private static void files() throws Exception {
        List<SiteBase.Sector> a=SiteBase.parse(utf(SiteBase.SAMPLE)).sectors;
        check(a.size()==5,"sample rows "+a.size());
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
        check(c.size()==5&&c.sites()==2,"saved "+c.size());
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
        MapDraw d=new MapDraw();d.w=720;d.h=1280;d.d=2;d.sites=base();d.lat=54.9915;d.lon=37.009;d.now[0].point=DriveLog.of(lte(),0,1000,d.lat,d.lon);
        d.centre(d.lat,d.lon);d.zoom=14;
        return d;
    }
    /** Names of sites, sectors and dots of the sites on the map. */
    private static int[] marks(MapDraw d) {
        int[] n=new int[3];
        d.draw(new GraphPainter() {
            public void rect(float l,float t,float r,float b,float radius,int color) { if(color==0xff4aa8ff&&r-l<=6*d.d+.01f)n[2]++; }
            public void line(float x,float y,float x1,float y1,float width,int color) {}
            public void polyline(float[] xy,int k,float w,int c) {}
            public void polygon(float[] xy,int k,int c) { if(c>>>24==0x50)n[1]++; }
            public float measure(String s,float size,boolean bold) { return s.length()*size*.53f; }
            public float text(String s,float x,float y,float size,boolean bold,int color,int align) { if(s.startsWith("Пример"))n[0]++;return measure(s,size,bold); }
            public void observation(String key,String value,float y) {}
        });
        return n;
    }
    private static void carriers() throws Exception {
        MapDraw d=map();d.locate(0,lte());
        check(d.now[0].serving!=null&&d.now[0].serving.sector.pci==102,"serving");check(d.now[0].others.size()==1&&d.now[0].others.get(0).sector.pci==103,"added carrier");
        String s=String.join("\n",d.lines());
        check(s.contains("Пример-1 · 2 · азимут 120°")&&s.contains("от оси")&&s.contains("· GPS ")&&s.contains(" · TA 1.09 км"),s);
        check(!s.contains("—")&&!s.contains("-2147"),"no empty fields: "+s);
        // Without a transmission the last TA of the cell stays with its age, until the phone has gone or the cell is another.
        MapDraw.Now q=d.now[0];DriveLog.Point t=DriveLog.of(lte(),0,1000,d.lat,d.lon);q.set(t,1000);check(q.ta().equals(" · TA 1.09 км"),q.ta());
        RadioState.Sim idle=lte();idle.ta=null;
        q.set(DriveLog.of(idle,0,41000,d.lat+.0009,d.lon),41000);check(q.ta().equals(" · TA 1.09 км ↺40с")&&Double.isNaN(q.point.v[DriveLog.DISTANCE]),q.ta());
        q.set(DriveLog.of(idle,0,200000,d.lat,d.lon),200000);check(q.ta().endsWith("↺3мин"),q.ta());
        q.set(DriveLog.of(idle,0,201000,d.lat+.002,d.lon),201000);check(q.ta().equals(" · TA —"),"gone: "+q.ta());
        q.set(t,1000);RadioState.Sim next=lte();next.ta=null;next.pci=7;q.set(DriveLog.of(next,0,2000,d.lat,d.lon),2000);check(q.ta().equals(" · TA —"),"another cell");
        q.set(DriveLog.of(idle,0,3000,d.lat,d.lon),3000);check(q.ta().equals(" · TA —"),"and back");
        idle.emMacTa=20;near(DriveLog.of(idle,0,4000,d.lat,d.lon).v[DriveLog.DISTANCE],1562,1,"TA of the MAC frame");
        idle.emMacTa=RadioState.NONE;idle.accessTa="5 (≈ 391 м)";idle.accessTaAt=1000;idle.pcellMs=3000;near(DriveLog.of(idle,0,4000,d.lat,d.lon).v[DriveLog.DISTANCE],391,1,"TA of the access");
        idle.pcellMs=30000;check(Double.isNaN(DriveLog.of(idle,0,31000,d.lat,d.lon).v[DriveLog.DISTANCE]),"an old access");
        double x=d.cx+(100-360)/d.world();d.zoom(1.5,100,200);near(d.cx+(100-360)/d.world(),x,1e-12,"place under the fingers");
        // Names and sectors are switched off apart from each other; the dots of the sites stay.
        d=map();
        int[] all=marks(d);check(all[0]>0&&all[1]>0&&all[2]>0,"names, sectors, dots");
        d.showNames=false;int[] a=marks(d);check(a[0]==0&&a[1]==all[1]&&a[2]==all[2],"without the names");
        d.showSectors=false;a=marks(d);check(a[0]==0&&a[1]==0&&a[2]==all[2],"dots only");
        d.showNames=true;a=marks(d);check(a[0]==all[0]&&a[1]==0&&a[2]==all[2],"names and dots");
        d.showSites=false;a=marks(d);check(a[0]+a[1]+a[2]==0,"no sites");
        d=new MapDraw();d.w=720;d.h=1280;d.d=2;
        check(String.join("\n",d.lines()).equals("SIM 1 · нет сети\nЖдём координаты GPS"),"empty map");d.locate(0,null);
    }

    /** The map along the way: what is ahead is up, fingers move it as they see it. */
    private static void turned() throws Exception {
        MapDraw d=map();float x=d.px(d.lat,d.lon),y=d.py(d.lat,d.lon);near(x,360,.01,"centre");near(y,640,.01,"centre");
        double[] east=MapGeo.away(d.lat,d.lon,90,500);float before=d.px(east[0],east[1])-360;
        d.up(90);near(d.px(east[0],east[1]),360,1,"the east is up");near(640-d.py(east[0],east[1]),before,1,"as far as before");
        d.down=.66;near(d.py(d.lat,d.lon),1280*.66,.01,"the place stands lower");
        d.up(37);d.centre(d.lat,d.lon);double[] q=MapGeo.away(d.lat,d.lon,200,300);x=d.px(q[0],q[1]);y=d.py(q[0],q[1]);
        d.zoom(1,x,y);near(d.px(q[0],q[1]),x,.1,"under the fingers");near(d.py(q[0],q[1]),y,.1,"under the fingers");
        d.move(40,-25);near(d.px(q[0],q[1]),x+40,.1,"follows the finger");near(d.py(q[0],q[1]),y-25,.1,"follows the finger");
        d=map();d.up(45);check(marks(d)[1]>0,"sectors of the turned map");
        for(int i=0;i<360;i+=30) { d.up(i);double[] r=d.reach();check(r[0]>=360&&r[1]>=640,"the corners are covered"); }

        near(MapHeading.way(350,10),20,1e-9,"over the north");near(MapHeading.way(10,350),-20,1e-9,"and back");
        // Lies with its top to the east; stands with its back to the east.
        near(MapHeading.azimuth(new float[]{0,1,0,-1,0,0,0,0,1},0),90,1e-3,"flat");
        near(MapHeading.azimuth(new float[]{0,0,-1,-1,0,0,0,1,0},0),90,1e-3,"in a holder");
        near(MapHeading.azimuth(new float[]{1,0,0,0,1,0,0,0,1},1),90,1e-3,"on its side");
        MapHeading h=new MapHeading();check(Double.isNaN(h.get(0)),"nothing known");
        h.course(80,.5,1000);check(Double.isNaN(h.get(1000)),"too slow for a course");
        h.compass(40);near(h.get(1000),40,1e-9,"standing: the compass");
        h.course(90,12,2000);near(h.get(2000),90,1e-9,"moving: the course");near(h.get(20000),90,1e-9,"at the lights it stays");
        for(int i=0;i<60;i++)h.compass(60);near(h.get(20000),110,.01,"and turns with the phone");
        near(h.get(2000+MapHeading.STOPPED+1),60,.01,"long after: the compass alone");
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
        StringWriter w=new StringWriter();DriveLog.kml(w,big.points(),base().all(),java.util.Collections.emptyList(),DriveLog.LEVEL,DriveLog.MY_MAPS);
        check(w.toString().split("<Placemark>",-1).length-1==DriveLog.MY_MAPS,"limit of My Maps");
        for(int m=0;m<DriveLog.TITLES.length;m++) {
            w=new StringWriter();DriveLog.kml(w,l.points(),base().all(),java.util.Collections.emptyList(),m,0);
            javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new org.xml.sax.InputSource(new StringReader(w.toString())));
            check(w.toString().split("<Placemark>",-1).length-1==l.points().size()+5,"kml "+m);
        }
        check(base().near(l.points(),5000).size()==5&&base().near(l.points(),500).size()==3,"sites by the track");
    }

    private static void text() {
        double[] v={-84,-85,-95,-105,-115,-116};int[] want={0,0,1,2,3,4};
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
