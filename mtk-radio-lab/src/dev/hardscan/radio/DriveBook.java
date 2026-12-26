package dev.hardscan.radio;

import java.util.*;

/** The printed report of a drive: A4 pages in points, drawn on any painter. What is not known is left out. */
final class DriveBook {
    static final int WIDE=595,HIGH=842;
    /** A painter that can also put a map with its base into a frame. */
    interface Paper extends GraphPainter { void map(MapDraw m,float l,float t,float r,float b); }
    private interface Page { void draw(Paper p); }

    private static final int INK=0xff1d232b,DIM=0xff66707c,LINE=0xffd5dae0,HEAD=0xff16324f,BAND=0xffeef2f6;
    /** Darker than on the map: these are lines and letters on white. */
    static final int[] SIMS={0xff0a87a0,0xffcf2f74};
    private static final int[] WEIGHTS={0xff2e9e44,0xff5b6b7c,0xffe08a00,0xffd32f2f};
    private static final float L=36,R=WIDE-36,W=R-L,TOP=62,END=HIGH-44;
    private static final Locale EN=Locale.ROOT;

    private final List<Page> pages=new ArrayList<>();
    private final DriveStats s;private final DriveReport r;private final List<DriveLog.Point> points;private final SiteBase sites;
    private final GraphPainter ruler;private final String version;
    /** One view for all the maps: the base is loaded once. */
    private double cx,cy,zoom;
    private float y;

    DriveBook(DriveStats s,DriveReport r,List<DriveLog.Point> points,SiteBase sites,GraphPainter ruler,String version) {
        this.s=s;this.r=r;this.points=points;this.sites=sites;this.ruler=ruler;this.version=version;
        view();
        first();
        if(!s.empty()) { compare();bands();added();why();power();maps();if(charted())pages.add(this::charts);zones(); }
        faults();cells();
        pages.add(this::method);
    }
    int size() { return pages.size(); }
    void draw(int i,Paper p) {
        p.rect(0,0,WIDE,HIGH,0,0xffffffff);
        p.text("Радиолаб "+version+" · отчёт по заезду",L,HIGH-22,8,false,DIM,GraphPainter.LEFT);
        p.text("стр. "+(i+1)+" из "+pages.size(),R,HIGH-22,8,false,DIM,GraphPainter.RIGHT);
        pages.get(i).draw(p);
    }

    // ---------- bits ----------
    private static String num(double v,int digits,String unit) { return Double.isNaN(v)?"—":String.format(EN,"%."+digits+"f",v)+unit; }
    /** Short for the tables: 1:15, 1:02:05. */
    private static String clock(double s) { long t=Math.round(s);return t<3600?String.format(EN,"%d:%02d",t/60,t%60):String.format(EN,"%d:%02d:%02d",t/3600,t/60%60,t%60); }
    private static String date(long ms,String form) { return new java.text.SimpleDateFormat(form,EN).format(new Date(ms)); }
    private static void title(GraphPainter p,String t) { p.rect(0,0,WIDE,44,0,HEAD);p.text(t,L,28,16,true,0xffffffff,GraphPainter.LEFT); }
    private static void section(GraphPainter p,String t,float y) { p.text(t,L,y,12.5f,true,HEAD,GraphPainter.LEFT);p.line(L,y+5,R,y+5,.8f,LINE); }
    private static String fit(GraphPainter p,String t,float size,boolean bold,float wide) {
        if(p.measure(t,size,bold)<=wide)return t;
        while(t.length()>1&&p.measure(t+"…",size,bold)>wide)t=t.substring(0,t.length()-1);
        return t.trim()+"…";
    }
    static List<String> wrap(GraphPainter p,String t,float size,float wide) {
        List<String> l=new ArrayList<>();String line="";
        for(String w:t.split(" ")) {
            String next=line.isEmpty()?w:line+" "+w;
            if(!line.isEmpty()&&p.measure(next,size,false)>wide) { l.add(line);line=w; } else line=next;
        }
        l.add(line);return l;
    }
    /** A table: the first column to the left, the rest to the right when they are numbers; returns the y below. */
    private static float table(GraphPainter p,float y,float size,float step,float[] wide,String[] head,List<String[]> rows,int[] colors,int left) {
        float sum=0;for(float w:wide)sum+=w;
        float k=W/sum,x=L;
        p.rect(L,y,R,y+step+2,0,HEAD);
        for(int i=0;i<head.length;i++) { cell(p,head[i],x,y+step-3,k*wide[i],size,true,0xffffffff,i<left);x+=k*wide[i]; }
        y+=step+2;
        for(int n=0;n<rows.size();n++) {
            if(n%2==1)p.rect(L,y,R,y+step,0,BAND);
            x=L;String[] q=rows.get(n);
            for(int i=0;i<q.length;i++) { cell(p,q[i],x,y+step-3.5f,k*wide[i],size,false,i==0&&colors!=null?colors[n]:INK,i<left);x+=k*wide[i]; }
            y+=step;
        }
        p.line(L,y,R,y,.6f,LINE);
        return y;
    }
    private static void cell(GraphPainter p,String t,float x,float y,float w,float size,boolean bold,int color,boolean left) {
        t=fit(p,t==null?"":t,size,bold,w-6);
        p.text(t,left?x+3:x+w-3,y,size,bold,color,left?GraphPainter.LEFT:GraphPainter.RIGHT);
    }
    private List<DriveStats.Sim> sims() { List<DriveStats.Sim> l=new ArrayList<>();for(DriveStats.Sim x:s.sims)if(x.any)l.add(x);return l; }

    // ---------- 1: the summary ----------
    private void first() {
        List<DriveStats.Note> notes=s.notes;
        List<Object[]> lines=new ArrayList<>(); // {weight or −1 for a continuation, text}
        for(DriveStats.Note n:notes) { boolean go=false;for(String t:wrap(ruler,n.text,10,W-20)) { lines.add(new Object[]{go?-1:n.weight,t});go=true; } }
        float from=s.empty()?112:330;
        int room=(int)((END-from-14)/14.5f),here=cut(lines,0,room);
        pages.add(p->{
            title(p,"Отчёт по заезду");
            boolean known=r.from<=r.to;
            p.text(known?date(Math.min(s.from,r.from),"dd.MM.yyyy HH:mm")+" — "+date(Math.max(s.to,r.to),"dd.MM.yyyy HH:mm"):"Данных нет",R,28,11,false,0xffdfe8f0,GraphPainter.RIGHT);
            float y=TOP+4;
            if(!s.empty()) {
                double way=Math.max(s.sims[0].metres,s.sims[1].metres),time=Math.max(s.sims[0].seconds,s.sims[1].seconds);
                int broken=s.sims[0].broken()+s.sims[1].broken(),bad=s.zones.size();
                String[] a={"Путь",MapGeo.length(way),"Время измерений",DriveStats.span(time),"Средняя скорость",time<1?"—":num(way/time*3.6,0," км/ч"),"Сбоев связи",""+broken,"Плохих участков",""+bad};
                float w=W/5;
                for(int i=0;i<5;i++) { p.text(a[2*i],L+w*i+w/2,y+8,8.5f,false,DIM,GraphPainter.CENTER);p.text(a[2*i+1],L+w*i+w/2,y+26,14,true,i>2&&!a[2*i+1].equals("0")?WEIGHTS[2]:INK,GraphPainter.CENTER); }
                y+=40;
                List<DriveStats.Sim> l=sims();float gap=12,card=(W-gap*(l.size()-1))/l.size();
                for(int i=0;i<l.size();i++)card(p,l.get(i),L+i*(card+gap),y,card);
            }
            section(p,"Главное",from);
            lines(p,lines,0,here,from+22);
        });
        for(int i=here;i<lines.size();) {
            int a=i,b=cut(lines,a,(int)((END-TOP-20)/14.5f));i=b;
            pages.add(p->{ title(p,"Главное (продолжение)");lines(p,lines,a,b,TOP+18); });
        }
    }
    /** Does not part a conclusion between the pages. */
    private static int cut(List<Object[]> l,int from,int room) {
        int to=Math.min(l.size(),from+Math.max(1,room));
        if(to<l.size()) { int b=to;while(b>from+1&&(Integer)l.get(b)[0]<0)b--;if(b>from+1)to=b; }
        return to;
    }
    private static void lines(GraphPainter p,List<Object[]> l,int from,int to,float y) {
        for(int i=from;i<to;i++) {
            int k=(Integer)l.get(i)[0];
            if(k>=0)MapDraw.mark(p,k==3?MapDraw.OCTAGON:k==2?MapDraw.TRIANGLE:MapDraw.CIRCLE,L+6,y-3.5f,4,WEIGHTS[k]);
            p.text((String)l.get(i)[1],L+18,y,10,false,INK,GraphPainter.LEFT);y+=14.5f;
        }
    }
    private static final int[] NETS={0xff7e57c2,0xff1e88e5,0xff43a047,0xfffb8c00};
    private static final String[] TECHS={"NR","LTE","3G","2G"};
    private void card(GraphPainter p,DriveStats.Sim x,float l,float t,float w) {
        float h=205,b=t+h;
        p.rect(l,t,l+w,b,6,LINE);p.rect(l+.8f,t+.8f,l+w-.8f,b-.8f,5.4f,0xfffafbfc);p.rect(l,t,l+5,b,2,SIMS[x.slot]);
        p.text(fit(p,x.name(),13,true,w-24),l+14,t+19,13,true,SIMS[x.slot],GraphPainter.LEFT);
        String net=x.tech(),name=DriveStats.levelName(net);
        DriveStats.Series v=x.of(x.level),q=x.of(x.sinr);
        int h1=x.handovers+x.handoversLost,all=x.ok+x.refused+x.mute;
        String[] a={name+" средний ("+DriveStats.net(net)+")",num(v.mean(),0," дБм"),
            name+" худших 5 % времени",num(v.part(.05),0," дБм"),
            net.equals("2G")?"C/I средний":net.equals("3G")?"Ec/N0 средний":"SINR средний",num((net.equals("3G")?x.of(x.quality):q).mean(),1," дБ"),
            "Слабый сигнал",num(x.weakShare(),1," % времени"),
            "Скорость DL",x.dl.empty()?"—":num(x.dl.mean(),0,"")+", макс. "+num(x.dl.most(),0," Мбит/с"),
            "Сот / смен соты",x.cells.size()+" / "+x.changes,
            "Хэндоверы удачные",h1==0?"—":num(100.*x.handovers/h1,1," %")+" из "+h1,
            "Процедуры успешные",all==0?"—":num(100.*x.ok/all,1," %")+" из "+all,
            "Сбои связи",x.broken()+(Double.isNaN(x.perTen())?"":" · "+num(x.perTen(),1," на 10 км"))};
        float y=t+36;
        for(int i=0;i<a.length;i+=2) {
            p.text(a[i],l+14,y,9,false,DIM,GraphPainter.LEFT);
            String z=fit(p,a[i+1],9.5f,true,w-32-p.measure(a[i],9,false));
            boolean red=a[i].startsWith("Слабый")&&x.weakShare()>=10||a[i].startsWith("Сбои")&&x.broken()>0;
            p.text(z,l+w-10,y,9.5f,true,red?WEIGHTS[3]:INK,GraphPainter.RIGHT);y+=15;
        }
        float at=l+14,wide=w-24;y+=1;StringBuilder k=new StringBuilder();
        for(int i=0;i<4;i++) {
            double part=x.share(TECHS[i]);if(part<=0)continue;
            float n=(float)(wide*part/100);p.rect(at,y,at+n,y+8,0,NETS[i]);at+=n;
            k.append(k.length()==0?"":" · ").append(DriveStats.net(TECHS[i])).append(' ').append(num(part,part<10?1:0," %"));
        }
        p.text(fit(p,k.toString(),8.5f,false,wide),l+14,y+18,8.5f,false,DIM,GraphPainter.LEFT);
    }

    // ---------- 2: the two operators ----------
    private void compare() {
        pages.add(p->{
            List<DriveStats.Sim> l=sims();boolean two=l.size()==2;
            title(p,two?"Сравнение SIM 1 и SIM 2":"Показатели "+l.get(0).name());
            float y=TOP+12;
            if(!s.pairs.isEmpty()) {
                section(p,"Кто лучше по пути, % времени",y);y+=14;
                double[] v={s.win[0],s.win[2],s.win[1]};int[] c={SIMS[0],0xffc3cad2,SIMS[1]};float x=L;
                for(int i=0;i<3;i++) {
                    float n=(float)(W*v[i]/100);p.rect(x,y,x+n,y+20,0,c[i]);
                    if(n>36)p.text(num(v[i],0," %"),x+n/2,y+14,10,true,i==1?INK:0xffffffff,GraphPainter.CENTER);
                    x+=n;
                }
                y+=33;
                p.text(s.sims[0].name(),L,y,9.5f,true,SIMS[0],GraphPainter.LEFT);p.text("одинаково (до 3 дБ)",L+W/2,y,9,false,DIM,GraphPainter.CENTER);p.text(s.sims[1].name(),R,y,9.5f,true,SIMS[1],GraphPainter.RIGHT);
                y+=26;
            }
            String[] head=new String[l.size()+1];head[0]="Показатель";for(int i=0;i<l.size();i++)head[i+1]=l.get(i).name();
            List<String[]> rows=new ArrayList<>();
            for(String t:TECHS) {
                boolean have=false;for(DriveStats.Sim x:l)have|=x.techs.containsKey(t);
                if(!have)continue;
                String n=DriveStats.net(t);
                row(rows,l,n+", доля времени",x->x.techs.containsKey(t)?num(x.share(t),1," %"):"—");
                row(rows,l,n+" "+DriveStats.levelName(t)+": средний / худшие 5 %",x->{ DriveStats.Series v=x.level.get(t);return v==null||v.empty()?"—":num(v.mean(),0,"")+" / "+num(v.part(.05),0," дБм"); });
                if(!t.equals("2G"))row(rows,l,n+(t.equals("3G")?" Ec/N0":" RSRQ")+" средний",x->{ DriveStats.Series v=x.quality.get(t);return v==null?"—":num(v.mean(),1,v.empty()?"":" дБ"); });
                if(!t.equals("3G"))row(rows,l,n+(t.equals("2G")?" C/I":" SINR")+": средний / худшие 5 %",x->{ DriveStats.Series v=x.sinr.get(t);return v==null||v.empty()?"—":num(v.mean(),1,"")+" / "+num(v.part(.05),0," дБ"); });
            }
            row(rows,l,"Слабый сигнал",x->num(x.weakShare(),1," %"));
            row(rows,l,"Помехи при хорошем уровне",x->x.known==0?"—":num(100*x.noisy/x.known,1," %"));
            row(rows,l,"DL при передаче: средняя / 10 % / макс.",x->x.dl.empty()?"—":num(x.dl.mean(),1,"")+" / "+num(x.dl.part(.1),1,"")+" / "+num(x.dl.most(),1," Мбит/с"));
            row(rows,l,"UL при передаче: средняя / макс.",x->x.ul.empty()?"—":num(x.ul.mean(),1,"")+" / "+num(x.ul.most(),1," Мбит/с"));
            row(rows,l,"Смен соты (из них возврат за 10 с)",x->x.changes+" ("+x.returns+")");
            row(rows,l,"Время на одной соте в среднем",x->DriveStats.span(x.seconds/(x.changes+1)));
            row(rows,l,"Хэндоверы: удачные / неудачные",x->x.handovers+" / "+x.handoversLost);
            for(int i=0;i<FaultLog.KINDS.length;i++) { int k=i;row(rows,l,"Сбои: "+DriveStats.kind(i),x->""+x.faults[k]); }
            y=table(p,y,9,15,two?new float[]{2.4f,1.5f,1.5f}:new float[]{2.4f,3},head,rows,null,1)+24;
            for(int m:new int[]{DriveLog.LEVEL,DriveLog.SINR})for(DriveStats.Sim x:l) {
                DriveStats.Series v=x.of(m==DriveLog.LEVEL?x.level:x.sinr);
                if(v.empty()||y>END-34)continue;
                y=bar(p,x,m,v.steps(x.tech(),m),y);
            }
        });
    }
    /** Every band the phone was on, and what spoiled it. */
    private void bands() {
        List<Object[]> all=s.bandRows();
        if(all.size()<2)return;
        pages.add(p->{
            title(p,"Диапазоны");
            List<String[]> rows=new ArrayList<>();
            for(Object[] b:all.subList(1,Math.min(all.size(),36)))rows.add(new String[]{"SIM "+b[0],DriveStats.band(b),show(b[4]," %"),show(b[6],""),show(b[7],""),show(b[8],""),show(b[9],"")+" / "+show(b[10],""),show(b[12]," %"),""+b[13]});
            float y=table(p,TOP,8.5f,15,new float[]{.7f,1.25f,.85f,1,1.05f,.8f,1.4f,.9f,2.05f},new String[]{"SIM","Диапазон","Время","Уровень","Худшие","SINR","DL ср. / макс.","Слабый","Чаще всего мешает"},rows,null,2)+22;
            for(DriveStats.Sim x:sims()) {
                double sum=0;for(double k:x.link)sum+=k;
                if(sum<=0||y>END-34)continue;
                p.text("Что мешало · "+x.name()+", % времени",L,y,9.5f,true,INK,GraphPainter.LEFT);
                float at=L;y+=5;
                for(int i=0;i<x.link.length;i++) {
                    float n=(float)(W*x.link[i]/sum);if(n<=0)continue;
                    p.rect(at,y,at+n,y+15,0,LinkCheck.COLORS[i]);
                    String t=LinkCheck.SHORT[i]+" "+num(100*x.link[i]/sum,0," %");
                    if(p.measure(t,8,false)<n-4)p.text(t,at+n/2,y+10.5f,8,false,0xff101010,GraphPainter.CENTER);
                    at+=n;
                }
                y+=31;
            }
            float at=L;
            for(int i=0;i<LinkCheck.CODES;i++) { p.rect(at,y-7,at+7,y,0,LinkCheck.COLORS[i]);p.text(LinkCheck.SHORT[i],at+9,y,7.5f,false,INK,GraphPainter.LEFT);at+=p.measure(LinkCheck.SHORT[i],7.5f,false)+17; }
            p.text("Уровень, дБм: 4G и 5G — RSRP, 3G — RSCP, 2G — RxLev. SINR, дБ: 3G — Ec/N0, 2G — C/I.",L,y+16,8,false,DIM,GraphPainter.LEFT);
            p.text("«Худшие» — уровень, ниже которого 5 % времени. Причины — оценка по порогам программы.",L,y+28,8,false,DIM,GraphPainter.LEFT);
        });
    }
    /** Cells beside the main one, a page for every 36. */
    private void added() {
        List<Object[]> all=s.addedRows();
        for(int from=1;from<all.size();from+=36) {
            List<Object[]> part=all.subList(from,Math.min(all.size(),from+36));
            pages.add(p->{
                title(p,"Вторая несущая и 5G");
                List<String[]> rows=new ArrayList<>();
                for(Object[] b:part)rows.add(new String[]{"SIM "+b[0],b[1]+" "+b[3],show(b[4],"")+" / "+show(b[5],""),show(b[7]," %"),show(b[9],""),show(b[10],""),show(b[11],""),show(b[12],"")+" / "+show(b[13],""),show(b[15]," %"),""+b[16]});
                float y=table(p,TOP,8.5f,15,new float[]{.65f,1.1f,1.35f,.85f,.95f,.95f,.65f,1.4f,.85f,1.25f},new String[]{"SIM","Диапазон","Канал / PCI","Время","Уровень","Худший","SINR","DL ср. / макс.","Слабый","При соте"},rows,null,2)+18;
                p.text("Соты, добавленные к основной: другие несущие 4G и 5G в режиме NSA.",L,y,8,false,DIM,GraphPainter.LEFT);
                p.text("Время — доля времени SIM, скорость — только этой несущей.",L,y+12,8,false,DIM,GraphPainter.LEFT);
            });
        }
    }
    /** Why there was no 5G: shares of the time for each SIM and the cells. */
    private void why() {
        List<Object[]> all=r.whyRows();
        if(all.size()<2)return;
        for(int from=1;from<all.size();from+=36) {
            boolean head=from==1;List<Object[]> part=all.subList(from,Math.min(all.size(),from+36));
            pages.add(p->{
                title(p,"Почему нет 5G");
                float y=TOP+12;
                if(head) {
                    for(DriveStats.Sim x:sims()) {
                        double sum=NrCheck.connected(x.why);if(sum<=0||!x.speaks)continue;
                        p.text(x.name()+" · без 5G при соединении "+DriveStats.span(sum),L,y,9.5f,true,INK,GraphPainter.LEFT);
                        float at=L;y+=5;
                        for(int i=0;i<NrCheck.REST;i++) {
                            float n=(float)(W*x.why[i]/sum);if(n<=0)continue;
                            p.rect(at,y,at+n,y+15,0,NrCheck.CAUSE_COLORS[i]);
                            String t=NrCheck.CAUSE_SHORT[i]+" "+num(100*x.why[i]/sum,0," %");
                            if(p.measure(t,8,false)<n-4)p.text(t,at+n/2,y+10.5f,8,false,0xff101010,GraphPainter.CENTER);
                            at+=n;
                        }
                        y+=31;
                    }
                    float at=L;
                    for(int i=0;i<NrCheck.REST;i++) { p.rect(at,y-7,at+7,y,0,NrCheck.CAUSE_COLORS[i]);p.text(NrCheck.CAUSE_SHORT[i],at+9,y,8,false,INK,GraphPainter.LEFT);at+=p.measure(NrCheck.CAUSE_SHORT[i],8,false)+22; }
                    y+=12;
                }
                List<String[]> rows=new ArrayList<>();
                for(Object[] b:part)rows.add(new String[]{"SIM "+b[0],b[1]+"",b[2]+"",b[3]+"",clock((Long)b[6]),show(b[7],""),show(b[8],""),show(b[9],""),show(b[10],"")});
                y=table(p,y,8.5f,15,new float[]{.6f,1.1f,1.7f,1.05f,.85f,1.15f,1.2f,.95f,.95f},new String[]{"SIM","Сота LTE","Площадка","Диапазон","Время","Не просит","Не слышно","Слабее","Не дала"},rows,null,3)+16;
                p.text("Доли, % времени соты без 5G при соединении. Без передачи причина не видна, это время не входит.",L,y,8,false,DIM,GraphPainter.LEFT);
                p.text("«Не просит» — сеть не просила измерить 5G. «Слабее» — 5G слышно, но ниже порога сети. Правило выведено по одной сети.",L,y+12,8,false,DIM,GraphPainter.LEFT);
            });
        }
    }
    private void power() {
        List<Object[]> all=r.shortRows();
        boolean any=false;for(DriveStats.Sim x:sims())for(DriveStats.Power w:x.power)any|=w.time>=5;
        if(!any)return;
        for(int from=0;from==0||from<all.size();from+=34) {
            boolean head=from==0;List<Object[]> part=all.subList(from,Math.min(all.size(),from+34));
            pages.add(p->{
                title(p,"Хватало ли телефону мощности");
                float y=TOP+12;
                if(head) {
                    String[] names=new DriveLog.Palette(DriveLog.POWER).legend("LTE").keySet().toArray(new String[0]);
                    for(DriveStats.Sim x:sims())for(DriveStats.Power w:x.power) {
                        if(w.time<5)continue;
                        p.text(x.name()+" · "+DriveStats.net(w.tech)+" · передача "+DriveStats.span(w.time)+(w.limit==0?"":" · на пределе "+num(w.part(),0," %")+" времени, обычно не хватало "+num(w.lack.part(.5),0," дБ")),L,y,9.5f,true,INK,GraphPainter.LEFT);
                        float at=L;y+=5;
                        for(int i=0;i<5;i++) {
                            float n=(float)(W*w.steps[i]/w.time);if(n<=0)continue;
                            p.rect(at,y,at+n,y+15,0,DriveLog.COLORS[i]);
                            String t=num(100*w.steps[i]/w.time,0," %");
                            if(p.measure(t,8,false)<n-4)p.text(t,at+n/2,y+10.5f,8,false,0xff101010,GraphPainter.CENTER);
                            at+=n;
                        }
                        y+=31;
                    }
                    float at=L;
                    for(int i=0;i<5;i++) { p.rect(at,y-7,at+7,y,0,DriveLog.COLORS[i]);p.text(names[i],at+9,y,8,false,INK,GraphPainter.LEFT);at+=p.measure(names[i],8,false)+22; }
                    y+=12;
                }
                if(part.isEmpty()) { p.text("Ни на одной соте телефон не был на пределе мощности.",L,y+8,9.5f,false,INK,GraphPainter.LEFT);y+=24; }
                else {
                    List<String[]> rows=new ArrayList<>();
                    for(Object[] b:part)rows.add(new String[]{"SIM "+b[0],b[1]+"",b[2]+"",b[3]+"",b[4]+"",clock((Long)b[7]),show(b[8]," %"),show(b[10]," дБ"),show(b[11],"")});
                    y=table(p,y,8.5f,15,new float[]{.6f,.8f,1.15f,1.7f,.95f,1,1.05f,1.15f,1.2f},new String[]{"SIM","Сеть","Сота","Площадка","Диап.","Время","Предел","Не хватает","Приём"},rows,null,4)+16;
                }
                p.text("«На пределе» — от 20 % блоков за секунду не хватило мощности. «Приём» — средний уровень в это время.",L,y,8,false,DIM,GraphPainter.LEFT);
                p.text("Хороший приём при нехватке — слабое место в передаче от телефона. Для 5G NSA указана её опорная сота LTE.",L,y+12,8,false,DIM,GraphPainter.LEFT);
            });
        }
    }
    private static String show(Object v,String unit) { return v instanceof Double&&Double.isNaN((Double)v)?"—":v+unit; }
    private interface Value { String of(DriveStats.Sim x); }
    private static void row(List<String[]> rows,List<DriveStats.Sim> l,String name,Value v) {
        String[] q=new String[l.size()+1];q[0]=name;boolean any=false;
        for(int i=0;i<l.size();i++) { q[i+1]=v.of(l.get(i));any|=!q[i+1].equals("—"); }
        if(any)rows.add(q);
    }
    /** Shares of the time by the colours of the map. */
    private static float bar(GraphPainter p,DriveStats.Sim x,int metric,double[] v,float y) {
        String net=x.tech();
        p.text((metric==DriveLog.LEVEL?DriveStats.levelName(net):net.equals("2G")?"C/I":"SINR")+" · "+x.name()+" · "+DriveStats.net(net)+", % времени",L,y,9.5f,true,INK,GraphPainter.LEFT);
        String[] names=new DriveLog.Palette(metric).legend(net).keySet().toArray(new String[0]);
        float at=L;y+=5;
        for(int i=0;i<5;i++) {
            float n=(float)(W*v[i]/100);if(n<=0)continue;
            p.rect(at,y,at+n,y+15,0,DriveLog.COLORS[i]);
            String t=names[i]+": "+num(v[i],0," %");
            if(p.measure(t,8,false)<n-4)p.text(t,at+n/2,y+10.5f,8,false,0xff101010,GraphPainter.CENTER);
            else if(n>26)p.text(num(v[i],0," %"),at+n/2,y+10.5f,8,false,0xff101010,GraphPainter.CENTER);
            at+=n;
        }
        return y+31;
    }

    // ---------- maps ----------
    private static final float MAP=332,LEGEND=175;
    private void view() {
        double x0=1,x1=0,y0=1,y1=0;
        for(DriveLog.Point q:points) { double x=MapGeo.x(q.lon),v=MapGeo.y(q.lat);x0=Math.min(x0,x);x1=Math.max(x1,x);y0=Math.min(y0,v);y1=Math.max(y1,v); }
        if(x1<x0)return;
        cx=(x0+x1)/2;cy=(y0+y1)/2;
        // The legend stands at the left: the track goes beside it.
        double k=Math.max((x1-x0)/(W-LEGEND-40),(y1-y0)/(MAP-50));
        zoom=Math.max(2,Math.min(17,k<=0?17:Math.log(1/(256*k))/Math.log(2)));
        cx-=LEGEND/2/(256*Math.pow(2,zoom));
    }
    private MapDraw map(int metric,int mode) {
        MapDraw m=new MapDraw();
        m.w=W;m.h=MAP;m.d=1;m.print=true;m.bottom=0;m.cx=cx;m.cy=cy;m.zoom=zoom;m.metric=metric;m.mode=mode;m.track=points;m.sites=sites;
        m.showSectors=zoom>=12.5;m.showNames=false;m.faults=r.faults;m.showFaults=false;
        return m;
    }
    private boolean has(int slot,int metric) {
        // A map where 5G never was says nothing.
        if(metric==DriveLog.FIVE) { for(DriveLog.Point q:points)if(q.slot==slot&&q.five>0)return true;return false; }
        if(metric==DriveLog.WHY)return s.sims[slot].speaks&&NrCheck.connected(s.sims[slot].why)>0;
        for(DriveLog.Point q:points)if(q.slot==slot&&(DriveLog.named(metric)?!DriveLog.name(q,metric).isEmpty():!Double.isNaN(DriveLog.value(q,metric))))return true;
        return false;
    }
    private void maps() {
        List<Object[]> all=new ArrayList<>(); // {title, map}
        if(!s.pairs.isEmpty())all.add(new Object[]{"Кто лучше: "+s.sims[0].name()+" или "+s.sims[1].name(),map(DriveLog.BEST,MapDraw.BOTH)});
        MapDraw bad=map(DriveLog.TECH,MapDraw.BOTH);bad.showFaults=true;bad.zones=s.zones.subList(0,Math.min(s.zones.size(),ZONES));
        all.add(new Object[]{"Сбои и плохие участки (номера — из таблицы участков)",bad});
        int[][] metrics={{DriveLog.LEVEL},{DriveLog.SINR},{DriveLog.DL},{DriveLog.LIMIT_BY},{DriveLog.BAND},{DriveLog.FIVE},{DriveLog.WHY},{DriveLog.POWER},{DriveLog.FIVE_LEVEL},{DriveLog.SECOND_LEVEL}};
        String[] names={"Уровень сигнала","SINR / C/I","Скорость DL","Что мешает связи","Диапазон","5G: настоящая или нет","Почему нет 5G","Нехватка мощности телефона","Уровень 5G","Уровень второй несущей"};
        for(int i=0;i<names.length;i++) {
            if(all.size()%2==1&&has(0,metrics[i][0])&&has(1,metrics[i][0]))all.add(null); // The two SIMs stand on one page.
            for(DriveStats.Sim x:sims())if(has(x.slot,metrics[i][0]))all.add(new Object[]{names[i]+" · "+x.name(),map(metrics[i][0],x.slot)});
        }
        for(int i=0;i<all.size();i+=2) {
            Object[] a=all.get(i),b=i+1<all.size()?all.get(i+1):null;
            if(a==null)continue;
            pages.add(p->{
                title(p,"Карта заезда");
                float y=TOP+4;
                for(Object[] q:new Object[][]{a,b}) {
                    if(q==null)continue;
                    p.text(fit(p,(String)q[0],11.5f,true,W),L,y+8,11.5f,true,HEAD,GraphPainter.LEFT);
                    p.map((MapDraw)q[1],L,y+14,R,y+14+MAP);
                    y+=MAP+36;
                }
            });
        }
    }

    // ---------- charts ----------
    /** Time on the way: pauses over a minute are cut out. */
    private double[] clock;
    private boolean charted() { return points.size()>=10; }
    private void charts(Paper p) {
        title(p,"Ход заезда");
        List<DriveLog.Point> l=new ArrayList<>(points);l.sort((a,b)->Long.compare(a.timeMs,b.timeMs));
        clock=new double[l.size()];List<double[]> cuts=new ArrayList<>();
        for(int i=1;i<clock.length;i++) { double gap=(l.get(i).timeMs-l.get(i-1).timeMs)/1000.;if(gap>60) { cuts.add(new double[]{clock[i-1]});gap=5; }clock[i]=clock[i-1]+gap; }
        String[] names={"Уровень (RSRP, RSCP, RxLev), дБм","SINR / C/I, дБ","Скорость DL, Мбит/с","Движение, км/ч"};
        float y=TOP+10,h=(END-TOP-10)/4-8;
        for(int k=0;k<4;k++) { chart(p,l,cuts,names[k],k,y,h);y+=h+8; }
    }
    private static double value(DriveLog.Point q,int k) { return k==0?q.v[DriveLog.LEVEL]:k==1?q.v[DriveLog.SINR]:k==2?q.v[DriveLog.DL]:q.speed<0?Double.NaN:q.speed*3.6; }
    private void chart(Paper p,List<DriveLog.Point> l,List<double[]> cuts,String name,int k,float top,float h) {
        float x0=L+30,x1=R,y0=top+16,y1=top+h-14;double end=Math.max(1,clock[clock.length-1]);
        p.text(name,L,top+8,10.5f,true,HEAD,GraphPainter.LEFT);
        if(k<3) { float x=R;for(int i=1;i>=0;i--)if(s.sims[i].any) { String t=s.sims[i].name();p.text(t,x,top+8,9,true,SIMS[i],GraphPainter.RIGHT);x-=p.measure(t,9,true)+14; } }
        double lo=k==0?-130:k==1?-10:0,hi=k==0?-50:k==1?30:0;
        if(k>=2) { for(DriveLog.Point q:l) { double v=value(q,k);if(!Double.isNaN(v))hi=Math.max(hi,v); }double step=Math.pow(10,Math.floor(Math.log10(Math.max(1,hi))));while(hi/step>4)step*=hi/step>8?5:2;hi=Math.max(4,Math.ceil(hi/step)*step); }
        for(int i=0;i<=4;i++) { float y=y1-(y1-y0)*i/4;p.line(x0,y,x1,y,.5f,LINE);p.text(num(lo+(hi-lo)*i/4,hi-lo<8&&k>=2?1:0,""),x0-4,y+3,8,false,DIM,GraphPainter.RIGHT); }
        for(double[] c:cuts) { float x=(float)(x0+(x1-x0)*c[0]/end);p.line(x,y0,x,y1,.8f,0xff9aa4af); }
        for(int i=0;i<=4;i++)p.text(DriveStats.span(end*i/4),x0+(x1-x0)*i/4,y1+11,8,false,DIM,i==0?GraphPainter.LEFT:i==4?GraphPainter.RIGHT:GraphPainter.CENTER);
        int bins=260;
        for(int slot=k==3?0:1;slot>=0;slot--) {
            double[] sum=new double[bins+1];int[] n=new int[bins+1];
            for(int i=0;i<clock.length;i++) {
                DriveLog.Point q=l.get(i);double v=value(q,k);
                if(k<3&&q.slot!=slot||Double.isNaN(v))continue;
                int b=(int)(bins*clock[i]/end);sum[b]+=v;n[b]++;
            }
            // A second of a short drive may be wider than a bin.
            int far=(int)Math.max(1,Math.ceil(15*bins/end));float[] xy=new float[2*(bins+1)];int c=0,last=-1;int color=k==3?0xff5b6b7c:SIMS[slot];
            for(int b=0;b<=bins;b++) {
                if(n[b]==0)continue;
                if(last>=0&&b-last>far) { line(p,xy,c,color);c=0; }
                xy[2*c]=x0+(x1-x0)*b/bins;xy[2*c+1]=(float)(y1-(y1-y0)*Math.max(0,Math.min(1,(sum[b]/n[b]-lo)/(hi-lo))));c++;last=b;
            }
            line(p,xy,c,color);
        }
        if(k==0)for(FaultLog.Fault f:r.faults) {
            int at=-1;for(int i=0;i<clock.length;i++)if(Math.abs(l.get(i).timeMs-f.wallMs)<=10000&&(at<0||Math.abs(l.get(i).timeMs-f.wallMs)<Math.abs(l.get(at).timeMs-f.wallMs)))at=i;
            if(at<0)continue;
            float x=(float)(x0+(x1-x0)*clock[at]/end);
            p.line(x,y0,x,y1,.7f,FaultLog.COLORS[f.kind]);MapDraw.mark(p,MapDraw.FAULTS[f.kind],x,y0+5+f.slot*11,4.5f,FaultLog.COLORS[f.kind]);
            p.text(""+(f.slot+1),x,y0+7.6f+f.slot*11,6.5f,true,0xffffffff,GraphPainter.CENTER);
        }
    }
    private static void line(GraphPainter p,float[] xy,int n,int color) { if(n>1)p.polyline(xy,n,1.1f,color);else if(n==1)p.rect(xy[0]-1,xy[1]-1,xy[0]+1,xy[1]+1,1,color); }

    // ---------- tables ----------
    private static final int ZONES=25;
    private String site(int slot,String cell) { for(DriveReport.Cell c:r.cells)if(c.slot==slot&&c.name().equals(cell))return c.site+(c.sector.isEmpty()||c.sector.equals(c.site)?"":" · "+c.sector);return ""; }
    private void zones() {
        if(s.zones.isEmpty()&&s.odd.isEmpty())return;
        pages.add(p->{
            title(p,"Плохие участки");
            float y=TOP;
            if(!s.zones.isEmpty()) {
                List<String[]> rows=new ArrayList<>();int n=Math.min(ZONES,s.zones.size());int[] colors=new int[n];
                for(int i=0;i<n;i++) {
                    DriveStats.Zone z=s.zones.get(i);double[] q=z.middle();colors[i]=SIMS[z.slot];
                    rows.add(new String[]{"№"+z.number+" · SIM "+(z.slot+1),DriveStats.ZONES[z.kind],z.kind==DriveStats.SILENT?"":DriveStats.net(z.tech),(z.cell()+"  "+site(z.slot,z.cell())).trim(),String.format(EN,"%.5f, %.5f",q[0],q[1]),
                        MapGeo.length(z.metres),clock(z.seconds),z.kind==DriveStats.SILENT?"":num(z.worst,0,z.kind==DriveStats.WEAK?" дБм":" дБ")});
                }
                y=table(p,y,8,14,new float[]{58,108,28,116,96,40,40,46},new String[]{"Участок","Что не так","Сеть","Сота, площадка","Где (середина)","Длина","Время","Худшее"},rows,colors,5);
                if(s.zones.size()>n) { p.text("Показаны "+n+" самых долгих из "+s.zones.size(),L,y+12,8.5f,false,DIM,GraphPainter.LEFT);y+=12; }
                y+=30;
            }
            if(!s.odd.isEmpty()&&y<END-60) {
                section(p,"Сектора, к которым есть вопросы",y);y+=20;
                for(DriveStats.Odd o:s.odd) {
                    List<String> t=wrap(p,"SIM "+(o.slot+1)+" · "+o.sector+" ("+DriveStats.span(o.seconds)+"): "+o.text+".",9.5f,W-14);
                    if(y+t.size()*13>END)break;
                    p.rect(L+2,y-6,L+7,y-1,2.5f,WEIGHTS[2]);
                    for(String z:t) { p.text(z,L+14,y,9.5f,false,INK,GraphPainter.LEFT);y+=13; }
                    y+=4;
                }
            }
        });
    }
    private void faults() {
        List<FaultLog.Fault> all=r.faults;int most=42;
        for(int i=0;i<all.size()&&i<4*most;i+=most) {
            int a=i,b=Math.min(all.size(),i+most);
            pages.add(p->{
                title(p,"Сбои связи"+(all.size()>most?" "+(a+1)+"–"+b+" из "+all.size():""));
                List<String[]> rows=new ArrayList<>();int[] colors=new int[b-a];
                for(int k=a;k<b;k++) {
                    FaultLog.Fault f=all.get(k);colors[k-a]=SIMS[f.slot];
                    rows.add(new String[]{date(f.wallMs,"dd.MM HH:mm:ss")+" · SIM "+(f.slot+1),FaultLog.KINDS[f.kind],f.title,r.cellOf(k).name(),DriveReport.part(f.text,"Оценка: ")});
                }
                table(p,TOP,8,16,new float[]{118,58,125,72,160},new String[]{"Время","Вид","Сбой","Сота","Оценка (предположение)"},rows,colors,5);
            });
        }
    }
    private void cells() {
        List<DriveReport.Cell> all=r.cells;int most=44;
        for(int i=0;i<all.size()&&i<3*most;i+=most) {
            int a=i,b=Math.min(all.size(),i+most);
            pages.add(p->{
                title(p,"Соты: сначала со сбоями"+(all.size()>most?" "+(a+1)+"–"+b+" из "+all.size():""));
                List<String[]> rows=new ArrayList<>();int[] colors=new int[b-a];
                for(int k=a;k<b;k++) {
                    DriveReport.Cell c=all.get(k);int[] h=c.handovers();colors[k-a]=SIMS[c.slot];
                    rows.add(new String[]{"SIM "+(c.slot+1)+" · "+c.name(),c.site+(c.sector.isEmpty()||c.sector.equals(c.site)?"":" · "+c.sector),c.tech.isEmpty()?"":DriveStats.net(c.tech)+" "+c.band,clock(c.seconds),MapGeo.length(c.metres),
                        num(c.mean(),0,""),num(c.worst,0,""),num(c.meanSinr(),0,""),num(c.meanDl(),1,""),""+c.broken(),h[0]+h[1]==0?"":h[0]+"/"+(h[0]+h[1])});
                }
                table(p,TOP,8,15.5f,new float[]{104,118,52,38,42,32,32,30,34,32,34},new String[]{"Сота","Площадка","Сеть","Время","Путь","Уров.","Мин.","SINR","DL","Сбои","Хэнд."},rows,colors,3);
            });
        }
    }
    private void method(Paper p) {
        title(p,"Как это посчитано");
        String[] t={"Источник: точки трека с GPS (раз в секунду в движении, раз в 10 секунд на месте), сообщения сети и карточки сбоев. Без GPS точка не пишется.",
            "Все доли взвешены по времени. Разрыв трека больше 15 секунд считается за одну секунду.",
            "Слабый сигнал: RSRP ниже −115 дБм (4G, 5G), RSCP ниже −105 дБм (3G), RxLev ниже −100 дБм (2G).",
            "Почему нет 5G: только 4G и только при соединении. «Не дала» — 5G не слабее порога сети, но за 3 с не добавлена.",
            "Предел мощности: от 20 % блоков передачи за секунду требовали мощности больше разрешённой. Считается только время с передачей.",
            "Помехи: уровень на 10 дБ и больше выше границы слабого, при этом SINR ниже 0 дБ (4G, 5G), Ec/N0 ниже −14 дБ (3G), C/I ниже 9 дБ (2G).",
            "Участок: не короче 10 секунд или 100 метров; улучшение до 5 секунд его не прерывает.",
            "Кто лучше: сравниваются обе SIM в одном месте. Более новая сеть лучше старой; в одинаковой сети решает разница уровня от 3 дБ. Скорость не сравнивается: данные обычно идут через одну SIM.",
            "Скорость считается только за секунды, когда что-то передавалось (от 0,1 Мбит/с). Это нагрузка заезда, а не предел сети: для предела нужна непрерывная закачка.",
            "Нет данных от SIM: вторая SIM в это время измерялась. Причина может быть и в телефоне: радио на время занимает другая SIM.",
            "Возврат на прежнюю соту: телефон вернулся на неё не позже 10 секунд. Сота здесь — пара «канал и PCI (PSC, BSIC)».",
            "Замечания к секторам: только при загруженной базе площадок и точном номере соты, не меньше 20 секунд и 15 точек на разных местах. Со спины — от 70 % времени дальше 90° от азимута. Издалека — дальше 1,5 км, и вдвое ближе есть другая площадка из базы.",
            "Оценки сбоев и выводы — предположения программы по этим порогам, а не диагноз модема. Перед работами на площадке их нужно проверить."};
        float y=TOP+10;
        for(String z:t) { p.rect(L+2,y-6,L+7,y-1,2.5f,HEAD);for(String q:wrap(p,z,10,W-16)) { p.text(q,L+16,y,10,false,INK,GraphPainter.LEFT);y+=14; }y+=6; }
        y+=10;section(p,"Знаки на картах",y);y+=22;
        String[] net={"4G","3G","2G","5G"};
        for(int i=0;i<4;i++) { MapDraw.mark(p,i,L+10+i*70,y-4,7,HEAD);p.text(net[i],L+22+i*70,y,10,false,INK,GraphPainter.LEFT); }
        y+=24;
        for(int i=0;i<FaultLog.KINDS.length;i++) {
            float x=L+10+i*125;MapDraw.mark(p,MapDraw.FAULTS[i],x,y-4,8,FaultLog.COLORS[i]);
            p.text(FaultLog.SIGNS[i],x,y+(i==1?0:-.2f),i==1?9:11,true,0xffffffff,GraphPainter.CENTER);p.text(FaultLog.KINDS[i],x+14,y,10,false,INK,GraphPainter.LEFT);
        }
        y+=24;
        float at=L+3;for(int i=0;i<3;i++) { p.rect(at,y-8,at+14,y-2,3,DriveStats.ZONE_COLORS[i]);p.text(DriveStats.ZONES[i],at+21,y,10,false,INK,GraphPainter.LEFT);at+=39+p.measure(DriveStats.ZONES[i],10,false); }
        y+=22;p.text("Обводка номера участка и цифра у сбоя — SIM: ",L+3,y,10,false,INK,GraphPainter.LEFT);float x=L+3+p.measure("Обводка номера участка и цифра у сбоя — SIM: ",10,false);
        for(int i=0;i<2;i++) { p.rect(x+i*50,y-8,x+10+i*50,y+2,5,MapDraw.SIMS[i]);p.text("SIM "+(i+1),x+14+i*50,y,10,false,INK,GraphPainter.LEFT); }
    }
}
