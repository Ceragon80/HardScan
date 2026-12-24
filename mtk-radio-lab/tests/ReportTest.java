package dev.hardscan.radio;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Report of a drive by cells. Invented cells, places and sites. */
public final class ReportTest {
    private static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }
    private static void has(String t,String... parts) { for(String p:parts)check(t!=null&&t.contains(p),p+" in "+t); }
    private static DriveLog.Point point(int slot,long s,int channel,int pci,long cell,double level,double lat) {
        DriveLog.Point p=new DriveLog.Point();
        p.slot=slot;p.timeMs=1700000000000L+s*1000;p.tech="LTE";p.band="B3";p.channel=channel;p.pci=pci;p.cell=cell;p.area=12;p.lat=lat;p.lon=20;
        p.v[DriveLog.LEVEL]=level;p.v[DriveLog.SINR]=5;p.v[DriveLog.DL]=s;
        return p;
    }
    private static DriveReport.Proc proc(int s,String net,String name,int result,double ms,String channel,String pci,String cell) {
        DriveReport.Proc p=new DriveReport.Proc();
        p.wallMs=1700000000000L+s*1000;p.net=net;p.name=name;p.result=result;p.ms=ms;p.tech="LTE";p.channel=channel;p.pci=pci;p.cell=cell;p.cause=result==1?"a\tb":"";
        return p;
    }
    private static FaultLog.Fault fault(int s,int kind,String cell) {
        return new FaultLog.Fault(1700000000000L+s*1000,0,kind,"Обрыв <&>","","","","","Обрыв\nСота до сбоя: "+cell+"\nОценка: слабое покрытие\nВосстановление: через 1.0 с\n");
    }

    public static void main(String[] args) throws Exception {
        List<DriveLog.Point> p=new ArrayList<>();
        // Ten seconds on 100-1, a point without the number of the cell, a stop of 10 s, a gap; then 200-2; the other SIM apart.
        for(int i=0;i<10;i++)p.add(point(0,i,1300,5,i==4?-1:25601,i<5?-90:-120,10+i*.0001));
        p.add(point(0,20,1300,5,25601,-120,10.0009));
        p.add(point(0,500,1400,6,51202,-80,10.01));p.add(point(1,501,1300,5,25601,-70,10));p.add(point(0,502,1400,6,51202,-80,10.01));
        List<DriveReport.Proc> q=Arrays.asList(proc(1,"4G","RRC Connection",0,40,"1300","5","100-1"),proc(2,"4G","RRC Connection",0,60,"1300","5",""),proc(3,"4G","RRC Connection",1,0,"1300","5","100-1"),
            proc(4,"4G","Handover (RRC)",0,20,"1300","5","100-1"),proc(5,"EPS","TAU",2,0,"","",""));
        List<FaultLog.Fault> f=Arrays.asList(fault(501,FaultLog.REJECT,"LTE · 1400 / 6 · 200-2"),fault(8,FaultLog.DROP,"LTE · 1300 / 5 · 100-1"),fault(9,FaultLog.HANDOVER,"LTE · 1300 / 5"));
        SiteBase base=new SiteBase();SiteBase.Sector s=new SiteBase.Sector();s.site="Башня & Ко";s.name="Сектор 1";s.tech="LTE";s.cell=25601;s.enb=100;s.lat=10;s.lon=20;base.set(new ArrayList<>(Arrays.asList(s)));
        DriveReport r=new DriveReport(p,q,f,base);
        check(r.cells.size()==4,"cells "+r.cells.size());
        DriveReport.Cell c=r.cells.get(0);
        check(c.name().equals("100-1")&&c.broken()==2&&c.faults[FaultLog.DROP]==1&&c.faults[FaultLog.HANDOVER]==1&&c.site.equals("Башня & Ко")&&c.sector.equals("Сектор 1"),"the worst first "+c.name()+" "+c.broken()+" "+c.site);
        // 9 s of points, 11 s of the stop, one second instead of the gap.
        check(Math.abs(c.seconds-21)<.01&&Math.abs(c.mean()-(-90*5-120*16)/21.)<.01&&c.worst==-120&&Math.abs(c.weak()-1600/21.)<.01,"time "+c.seconds+" "+c.mean()+" "+c.weak());
        check(Math.abs(c.metres-100)<1,"way "+c.metres);
        check(Arrays.equals(c.sum(),new int[]{3,1,0})&&Arrays.equals(c.handovers(),new int[]{1,0}),"procedures");
        DriveReport.Count n=c.procs.get("4G RRC Connection");check(n.ok==2&&n.fail==1&&n.sum==100&&n.longest==60,"count");
        check(r.cells.get(1).name().equals("200-2")&&r.cells.get(2).name().equals("не определена")&&r.cells.get(3).slot==1,"order");
        String t=r.text();has(t,"SIM 1: сот 2","сбоев 3 (обрыв 1, хэндовер 1, отказ сети 1)","процедур 5, успешных 60 %, отказов 1, без ответа 1","1/1","75 %","Башня & Ко · Сектор 1","SIM 2: сот 1");
        // Two cells with one channel and code: a record without a number stays apart.
        p.add(point(0,600,1300,5,76803,-90,11));
        r=new DriveReport(p,q,f,null);boolean apart=false;for(DriveReport.Cell x:r.cells)apart|=x.name().equals("1300/5");check(apart,"an ambiguous code");
        check(new DriveReport(new ArrayList<>(),new ArrayList<>(),new ArrayList<>(),null).text().equals("Данных ещё нет"),"empty");
        workbook(new DriveReport(p,q,f,base),"<v>40</v>");workbook(new DriveReport(new ArrayList<>(),q,f,null),"<v>50</v>");
        file(q);decoder();
        System.out.println("ReportTest OK");
    }

    private static void workbook(DriveReport r,String mean) throws Exception {
        ByteArrayOutputStream o=new ByteArrayOutputStream();r.xlsx(o);
        int sheets=0;StringBuilder all=new StringBuilder();
        try(ZipInputStream z=new ZipInputStream(new ByteArrayInputStream(o.toByteArray()))) {
            for(ZipEntry e;(e=z.getNextEntry())!=null;) {
                ByteArrayOutputStream b=new ByteArrayOutputStream();byte[] k=new byte[4096];for(int n;(n=z.read(k))>0;)b.write(k,0,n);
                javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new ByteArrayInputStream(b.toByteArray()));
                if(e.getName().contains("worksheets/")) { sheets++;all.append(b.toString("UTF-8")); }
            }
        }
        check(sheets==4,"sheets");has(all.toString(),"Обрыв &lt;&amp;&gt;","слабое покрытие","RRC Connection",mean);check(!all.toString().contains("NaN"),"NaN in a table");
    }
    private static void file(List<DriveReport.Proc> q) throws Exception {
        File x=File.createTempFile("procedures",".txt");
        DriveReport.append(x,q.subList(0,3));DriveReport.append(x,q.subList(3,5));
        try(Writer w=new FileWriter(x,true)) { w.write("\n1700000000000\t1\t4G\tRRC Conn"); }
        List<DriveReport.Proc> l=DriveReport.load(x);
        check(l.size()==5&&l.get(2).cause.equals("a b")&&l.get(1).cell.isEmpty()&&l.get(4).result==2,"file "+l.size());
        check(x.delete()&&DriveReport.load(x).isEmpty(),"no file");
    }
    /** A handover belongs to the cell before it; every procedure is given once. */
    private static void decoder() {
        DriveReport.take();
        DriveReport d=new DriveReport();SignalFlow f=new SignalFlow();
        for(int i=0;i<3;i++) {
            RadioState.Snap s=new RadioState.Snap();RadioState.Sim m=s.sims[0];m.tech="LTE";m.earfcn=1300;m.pci=i<1?5:6;m.eci=25600+i;m.rsrp=-90;
            if(i==1) { f.message(0,"4G","Handover",1000,null,1);f.message(0,"4G","RRC Connection Reconfiguration Complete",1020,null,1); }
            d.collect(s,f);
        }
        List<DriveReport.Proc> l=DriveReport.take();
        check(l.size()==1&&l.get(0).name.equals("Handover (RRC)")&&l.get(0).pci.equals("5")&&l.get(0).cell.equals("100-0")&&l.get(0).ms==20,"decoder "+l.size());
        check(DriveReport.take().isEmpty(),"once");
    }
}
