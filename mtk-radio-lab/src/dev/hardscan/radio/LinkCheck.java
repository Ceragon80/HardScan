package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.*;

/**
 * What holds the connection back now, in every network by the same rule: each measure has fixed limits, and the answer is the
 * first bad one in the order level, interference, overlap, power, repeats. An estimate by these limits, not a word of the modem.
 */
final class LinkCheck {
    static final int NONE=RadioState.NONE;
    static final String KEY="check",TITLE="Link Check";
    static final int UNKNOWN=-1,GOOD=0,FAIR=1,LEVEL=2,NOISE=3,OVERLAP=4,POWER=5,ERRORS=6,SILENCE=7,CODES=8;
    static final String[] TEXT={"Условия хорошие","Условия средние, явной помехи нет","Слабый уровень: далеко от соты или помещение","Помехи: уровень есть, качества нет",
        "Нет главной соты: соседи почти такие же сильные","Передача на пределе мощности","Много повторов при нормальном сигнале","Базовая не отвечает на запросы канала"};
    static final String[] SHORT={"Хорошо","Средне","Слабый уровень","Помехи","Нет главной соты","Предел мощности","Много повторов","Нет ответа сети"};
    static final int[] COLORS={0xff18c418,0xff9be01e,0xfff03030,0xffff9020,0xffab47bc,0xff29b6f6,0xfff5e02a,0xff8d6e63};
    /** The mark of a row without an estimate. */
    static final int PLAIN=-1;

    /** mark: 0 good, 1 so-so, 2 bad. */
    static final class Row {
        final String name,value;final int mark;
        Row(String name,String value,int mark) { this.name=name;this.value=value;this.mark=mark; }
    }
    static final class View {
        int code=UNKNOWN;
        /** The numbers the answer rests on. */
        String why="";
        /** A String is the title of a part. */
        final List<Object> rows=new ArrayList<>();
    }
    /** One leg while it is judged. */
    private static final class Leg {
        final View v=new View();
        final int[] worst=new int[CODES];final String[] by=new String[CODES];
        boolean any;
        void info(String name,String value) { v.rows.add(new Row(name,value,PLAIN)); }
        /** What: the answer this measure speaks for. The value is good down to good and so-so down to weak; good over weak or the other way. */
        void judge(int what,String name,String value,double x,double good,double weak) {
            int m=good>weak?x>=good?0:x>=weak?1:2:x<=good?0:x<=weak?1:2;
            any=true;v.rows.add(new Row(name,value,m));
            if(by[what]==null||m>worst[what]) { worst[what]=m;by[what]=name.replaceFirst("^(Уровень|Качество) ","")+" "+value; }
        }
        View end() {
            if(!any)return v;
            v.code=GOOD;
            // Without a channel nothing else matters.
            if(worst[SILENCE]==2)v.code=SILENCE;
            else for(int i=LEVEL;i<CODES;i++)if(worst[i]==2) { v.code=i;break; }
            if(v.code==GOOD&&(worst[LEVEL]==1||worst[NOISE]==1||worst[POWER]==1||worst[ERRORS]==1))v.code=FAIR;
            StringBuilder b=new StringBuilder();
            for(int i=LEVEL;i<=NOISE;i++)if(by[i]!=null&&i!=v.code)b.append(b.length()==0?"":" · ").append(by[i]);
            if(v.code>=LEVEL)b.insert(0,by[v.code]+(b.length()==0?"":" · "));
            v.why=b.toString();
            return v;
        }
    }
    private static String f(String form,Object... a) { return String.format(Locale.ROOT,form,a); }
    private static boolean db(int v) { return v!=NONE&&v!=255&&v!=-255; }
    private static boolean fresh(long at,long now) { return at>0&&now>=at&&now-at<=5000; }

    // ---------- the networks ----------
    static View of(RadioState.Snap s,int slot) {
        RadioState.Sim m=s==null?null:s.sims[slot];
        if(m==null||m.empty())return new View();
        return m.lte()?lte(m,s.nowMs,s.expertEvents==null?null:s.expertEvents.turns(slot)):m.gsm()?gsm(m):m.umts()?umts(m,s.nowMs):new View();
    }
    /** The 5G cell of the SIM: the only one in SA, the added one in NSA. */
    static View five(RadioState.Snap s,int slot) {
        if(s==null)return new View();
        NrNative.View v=s.nrNative[slot];
        if(v!=null&&v.active&&v.primary()!=null)return nr(v);
        RadioState.NrCell c=s.nr[slot];
        Leg l=new Leg();
        if(c==null||!c.known())return l.v;
        if(db(c.ss[0]))l.judge(LEVEL,"Уровень SS-RSRP",c.ss[0]+" дБм",c.ss[0],-100,-115);
        if(db(c.ss[2]))l.judge(NOISE,"Качество SS-SINR",c.ss[2]+" дБ",c.ss[2],13,3);
        overlap(l,c.neighbours,c.arfcn,c.ss[0]);
        return l.end();
    }

    /** Channels of the serving frequency near its level. */
    private static void overlap(Leg l,double own,double best,int close) {
        if(Double.isNaN(own)||Double.isNaN(best))return;
        double by=own-best;
        l.judge(OVERLAP,"Отрыв от соседа",f("%+.0f дБ",by)+(close>1?" · рядом сот "+close:""),close>=3?Math.min(by,-.1):by,6,0);
    }
    private static void overlap(Leg l,List<NrScan.Measured> near,int arfcn,int own) {
        double best=Double.NaN;int close=0;
        for(NrScan.Measured q:near)if(q.arfcn==arfcn&&!Double.isNaN(q.rsrp)) { if(!(best>=q.rsrp))best=q.rsrp;if(q.rsrp>=own-6)close++; }
        if(db(own))overlap(l,own,best,close);
    }

    private static View lte(RadioState.Sim m,long now,String turns) {
        Leg l=new Leg();
        IcdNative.Cc c=m.icd==null||m.icd[0]==null||m.icd[0].pci!=m.pci?null:m.icd[0];
        boolean level=db(m.rsrp)&&m.rsrp>-140;
        l.v.rows.add("Приём");
        if(level)l.judge(LEVEL,"Уровень RSRP",m.rsrp+" дБм",m.rsrp,-100,-115);
        if(level&&db(m.sinr))l.judge(NOISE,"Качество SINR",m.sinr+" дБ",m.sinr,13,3);
        if(level) {
            double best=Double.NaN;int close=0;
            for(RadioState.Neighbour n:m.neighbours) {
                String[] a=n.label==null?new String[0]:n.label.split("/");
                if(a.length!=2||!a[0].equals(""+m.earfcn)||a[1].equals(""+m.pci)||!db(n.level)||n.level<=-140)continue;
                if(!(best>=n.level))best=n.level;if(n.level>=m.rsrp-6)close++;
            }
            overlap(l,m.rsrp,best,close);
        }
        if(m.cqi!=NONE&&m.cqi>0&&m.cqi<=15)l.info("CQI",m.cqi+" · "+(m.cqi>=10?"64QAM и выше":m.cqi>=7?"16QAM":"QPSK"));
        if(m.ri>=1&&m.ri<=4)l.info("Потоков MIMO",""+m.ri);
        // A share of a few blocks says nothing.
        if(db(m.blerDl)&&m.blerDl>=0&&(c==null||c.dlGrants>=20))l.judge(ERRORS,"Ошибки DL",m.blerDl+" %",m.blerDl,12,25);

        l.v.rows.add("Передача");
        // The modem sends min(needed, Pcmax): the report of the headroom goes under zero, the power itself does not.
        int spare=m.phr!=NONE?m.phr:c!=null&&fresh(c.ulAt,now)&&fresh(c.pcmaxAt,now)&&c.pusch!=NONE&&c.pcmax!=NONE?c.pcmax-c.pusch:NONE;
        if(spare!=NONE)l.judge(POWER,"Запас мощности",spare+" дБ",spare,6,1);
        if(c!=null&&c.pusch!=NONE&&fresh(c.ulAt,now))l.info("Мощность PUSCH",c.pusch+" дБм"+(c.pcmax==NONE?"":" из "+c.pcmax));
        if(c!=null&&c.need.fresh(now))l.info("Не хватает мощности",c.need.words());
        if(c!=null&&c.need.fresh(now)&&c.need.loop!=NONE)l.info("Поправка базовой",PowerNeed.loopText(c.need.loop));
        if(m.pathLoss!=NONE)l.info("Потери на трассе",m.pathLoss+" дБ");
        if(db(m.blerUl)&&m.blerUl>=0&&(c==null||c.ulBlocks>=20))l.judge(ERRORS,"Повторы UL",m.blerUl+" %",m.blerUl,15,30);

        l.v.rows.add("Ресурс и скорость");
        double wide=m.bwMHz;int n=1,on=0;boolean told=false;
        for(RadioState.Carrier q:m.carriers)if((q.active||q.configured)&&!q.primary) { n++;wide+=Math.max(0,q.bwMHz);told|=q.on>=0;if(q.on==1)on++; }
        if(m.bwMHz>0)l.info("Полоса DL",f("%.0f МГц",wide)+(n>1?" · несущих "+n+(told?", включено "+(on+1):""):""));
        if(c!=null&&m.bwMHz>0&&fresh(c.dlAt,now)&&c.dlGrants>0) {
            double part=share(c,m.bwMHz);
            l.info("Ресурс PCell нам",f("%.0f %%",100*part));
            if(part>=.05&&fresh(c.dlRateAt,now)&&c.dlRate>=1000000)l.info("При всей полосе PCell",f("около %.0f Мбит/с",c.dlRate/1e6/part));
        }
        if(c!=null&&fresh(c.cfiAt,now)) {
            int k=c.cfi[0]+c.cfi[1]+c.cfi[2];
            if(k>0)l.info("Канал управления",f("%.1f из 3 символов",(c.cfi[0]+2.*c.cfi[1]+3*c.cfi[2])/k));
        }
        if(turns!=null)l.v.rows.add(new Row("Перебор SCell базовой",turns,2));
        String idle=m.emPhy==null?null:CaShare.idle(m.emPhy.share);
        if(idle!=null)l.v.rows.add(new Row("Несущая без отдачи",idle,2));
        rates(l,m.dlMbps,m.ulMbps);
        return l.end();
    }
    /** Part of the blocks of the carrier given to the phone in the last second. */
    static double share(IcdNative.Cc c,double mhz) { return Math.min(1,c.dlGrants*(double)c.dlRb/(1000*(mhz<2?6:5*mhz))); }

    private static View nr(NrNative.View v) {
        Leg l=new Leg();NrNative.Cc c=v.primary();
        l.v.rows.add("Приём 5G");
        if(db(c.rsrp[0]))l.judge(LEVEL,"Уровень SS-RSRP",c.rsrp[0]+" дБм",c.rsrp[0],-100,-115);
        if(db(c.sinr[0]))l.judge(NOISE,"Качество SS-SINR",c.sinr[0]+" дБ",c.sinr[0],13,3);
        overlap(l,v.neighbours,c.arfcn,c.rsrp[0]);
        if(c.cqi0!=NONE&&c.cqi0>0)l.info("CQI",""+c.cqi0);
        if(c.rank!=NONE)l.info("Потоков MIMO",""+c.rank);
        if(c.dlGrants>=20&&c.dl[0]!=NONE)l.judge(ERRORS,"Ошибки DL",c.dl[0]+" %",c.dl[0],12,25);
        l.v.rows.add("Передача 5G");
        if(v.phr!=NONE)l.judge(POWER,"Запас мощности",v.phr+" дБ",v.phr,6,1);
        if(c.pusch!=NONE)l.info("Мощность PUSCH",c.pusch+" дБм"+(c.pcmax==NONE?"":" из "+c.pcmax));
        if(c.need.limited!=NONE)l.info("Не хватает мощности",c.need.words());
        if(c.sar!=NONE&&c.sar>1&&c.pcmax==22-c.sar)l.info("Мощность снижена (SAR)","предел "+(22-c.sar)+" дБм");
        if(c.pathLoss!=NONE)l.info("Потери на трассе",c.pathLoss+" дБ");
        if(v.detail!=null&&v.detail.senderLoss()!=NONE&&v.detail.senderLoss()>=6)l.info("Передающая антенна","на "+v.detail.senderLoss()+" дБ слабее лучшей");
        if(c.ulGrants>=20&&c.ul[0]!=NONE)l.judge(ERRORS,"Повторы UL",c.ul[0]+" %",c.ul[0],15,30);
        if(v.t310!=NONE&&v.t310>0)l.v.rows.add(new Row("Потеря синхронизации","идёт отсчёт T310",2));
        l.v.rows.add("Ресурс и скорость 5G");
        if(v.config!=null&&v.config.dlMhz!=NONE)l.info("Полоса DL",v.config.dlMhz+" МГц");
        if(c.dl[3]!=NONE) {
            l.info("Ресурс соты нам",c.dl[3]+" %");
            if(c.dl[3]>=5&&v.dl[1]>=1000000)l.info("При всей полосе соты",f("около %.0f Мбит/с",v.dl[1]/1e4/c.dl[3]));
        }
        if(v.dl[1]>=0||v.ul[1]>=0)rates(l,v.dl[1]<0?-1:v.dl[1]/1e6,v.ul[1]<0?-1:v.ul[1]/1e6);
        return l.end();
    }

    private static View umts(RadioState.Sim m,long now) {
        Leg l=new Leg();UmtsView u=m.umts;EmUmtsScan.Cell c=u==null?null:u.cell;
        double rscp=c!=null?c.rscp:db(m.rsrp)?m.rsrp:Double.NaN,ecno=c!=null?c.ecno:db(m.rsrq)?m.rsrq:Double.NaN;
        l.v.rows.add("Приём");
        if(!Double.isNaN(rscp))l.judge(LEVEL,"Уровень RSCP",f("%.0f дБм",rscp),rscp,-90,-105);
        if(!Double.isNaN(ecno))l.judge(NOISE,"Качество Ec/N0",f("%.1f дБ",ecno),ecno,-9,-14);
        if(c!=null) {
            int active=0,spoil=0;double best=Double.NaN,held=rscp,out=Double.NaN;
            for(EmUmtsScan.Near q:c.cells)if(q.uarfcn==c.uarfcn&&!(best>=q.rscp))best=q.rscp;
            for(EmUmtsScan.Near q:c.cells)if(q.uarfcn==c.uarfcn) {
                if(q.active) { active++;if(!(held>=q.rscp))held=q.rscp; }
                else if(q.psc!=c.psc) { if(q.rscp>=best-5)spoil++;if(!(out>=q.rscp))out=q.rscp; }
            }
            if(active>0)l.info("Активный набор",active+(active>1?" · мягкий хэндовер":""));
            // Cells of the active set help; a strong one outside of it is only a noise.
            if(!Double.isNaN(rscp)&&!Double.isNaN(out))
                l.judge(OVERLAP,"Отрыв вне набора",f("%+.0f дБ",held-out)+(spoil>1?" · рядом сот "+spoil:""),spoil>=3?Math.min(held-out,-.1):held-out,5,0);
        }
        EmUmtsScan.Broadcast b=u==null?null:u.broadcast;
        if(b!=null) {
            double spare=Math.min(b.srxlev,b.squal);
            if(c!=null&&!c.dch)l.info("Запас до потери соты",f("%.0f дБ",spare));
            if(b.cpichDbm!=NONE&&!Double.isNaN(rscp))l.info("Потери на трассе",f("%.0f дБ",b.cpichDbm-rscp));
        }
        l.v.rows.add("Передача");
        if(c!=null&&c.txDbm!=NONE)l.judge(POWER,"Мощность передачи",c.txDbm+" дБм из 24",c.txDbm,15,21);
        if(b!=null&&b.interference!=NONE)l.v.rows.add(new Row("Шум соты (UL)",b.interference+" дБм",b.interference<=-100?0:b.interference<=-95?1:2));
        l.v.rows.add("Данные");
        if(u!=null&&u.hspa.down(now)&&u.hspa.again()>=0)l.judge(ERRORS,"Повторы HSDPA",u.hspa.again()+" %",u.hspa.again(),20,35);
        if(u!=null&&u.mode!=null)l.info("Режим",u.mode+(u.rrc==null?"":" · "+u.rrc));
        rates(l,m.dlMbps,m.ulMbps);
        return l.end();
    }

    private static View gsm(RadioState.Sim m) {
        Leg l=new Leg();GsmView g=m.gsm==null?new GsmView():m.gsm;
        double level=!Double.isNaN(g.rxlev)?g.rxlev:db(m.rxlev)?m.rxlev:Double.NaN,ci=!Double.isNaN(g.ci)?g.ci:db(m.ci)?m.ci:Double.NaN;
        l.v.rows.add("Приём");
        if(!Double.isNaN(level))l.judge(LEVEL,"Уровень RxLev",f("%.0f дБм",level),level,-85,-100);
        if(!Double.isNaN(ci))l.judge(NOISE,"Качество C/I",f("%.0f дБ",ci),ci,15,9);
        // In a pause of the talk only the Sub blocks are sent.
        int q=Boolean.TRUE.equals(g.dtx)||g.qFull<0?g.qSub:g.qFull;
        if(q<0&&m.rxqual!=NONE)q=m.rxqual;
        if(q>=0&&q<=7)l.judge(NOISE,"RxQual",""+q,q,3,5);
        if(!Double.isNaN(level)) {
            double best=Double.NaN;int own=g.bcch>=0?g.bcch:m.earfcn;
            for(EmGsmScan.Cell c:g.cells)if(c.arfcn!=own&&c.dbm<0&&c.dbm>-111&&!(best>=c.dbm))best=c.dbm;
            // Another channel does not disturb: it tells that the change of the cell is late.
            if(!Double.isNaN(best))l.judge(OVERLAP,"Отрыв от соседа",f("%+.0f дБ",level-best),level-best,0,-8);
        }
        if(g.quality>0)l.info("Качество в ожидании",g.quality+" из 31");
        if(g.paging>=0&&g.pagingMax>0)l.judge(NOISE,"Счётчик пейджинга",g.paging+" из "+g.pagingMax,100.*g.paging/g.pagingMax,75,55);
        if(g.rlt>=0&&g.rltMax>0)l.v.rows.add(new Row("Счётчик обрыва",g.rlt+" из "+g.rltMax,3*g.rlt>=2*g.rltMax?0:3*g.rlt>=g.rltMax?1:2));
        if(g.lost!=null)l.judge(NOISE,g.paging>=0?"Потеряно пейджинга":"Потеряно SACCH",g.lost[0]+" из "+g.lost[1],100.*g.lost[0]/g.lost[1],5,20);
        if(g.antennas!=null)l.info("Разница антенн",Math.abs(g.antennas[0]-g.antennas[1])+" дБ");
        l.v.rows.add("Передача");
        if(!g.call&&g.access.unanswered>0)l.judge(SILENCE,"Доступ без ответа",g.access.unanswered+" подряд",g.access.unanswered,0,GsmAccess.SILENT-1);
        if(!g.call&&g.moves>=3)l.v.rows.add(new Row("Смен соты за минуту",""+g.moves,g.moves>=6?2:1));
        if(!g.pair.isEmpty())l.v.rows.add(new Row("Две соты на ARFCN "+g.pair.get(0).arfcn,"BSIC "+ExpertGsm.bsic(g.pair.get(0).bsic)+" и "+ExpertGsm.bsic(g.pair.get(1).bsic),2));
        if(g.txDbm!=NONE) {
            // Class 4 at 900 and class 1 at 1800, TS 45.005.
            int most=ExpertGsm.bandClass(own(g,m)).contains("1800")?30:33;
            // Near the station many cells leave the phone at its most: this limits nothing.
            if(level>=-85)l.info("Мощность передачи",g.txDbm+" дБм из "+most);
            else l.judge(POWER,"Мощность передачи",g.txDbm+" дБм из "+most,most-g.txDbm-(g.txCut==NONE?0:g.txCut),6,1);
            if(g.txCut!=NONE&&g.txCut>0)l.info("Телефон снизил мощность",g.txCut+" дБ");
        }
        if(g.ta>=0)l.info("Удаление по TA",f("около %.1f км",g.ta*DriveLog.GSM_TA/1000));
        if(m.codec!=null&&g.call)l.info("Кодек речи",m.codec);
        if(g.mode!=null&&!g.call)l.info("Режим данных",g.mode);
        if(!g.call&&(m.dlMbps>0||m.ulMbps>0))rates(l,m.dlMbps,m.ulMbps);
        return l.end();
    }
    private static int own(GsmView g,RadioState.Sim m) { return g.bcch>=0?g.bcch:m.earfcn; }
    private static void rates(Leg l,double dl,double ul) {
        if(dl>=0||ul>=0)l.info("Скорость сейчас",(dl<0?"":f("DL %.1f",dl))+(dl<0||ul<0?"":" · ")+(ul<0?"":f("UL %.1f",ul))+" Мбит/с");
    }

    // ---------- bands since the start ----------
    static final class Band {
        final String tech,name;long seconds,added;double level,sinr,dl,dlMost,ulMost;int levels,sinrs,busy;
        /** Seconds by the answer. */
        final int[] codes=new int[CODES];
        Band(String tech,String name) { this.tech=tech;this.name=name; }
        double meanLevel() { return levels==0?Double.NaN:level/levels; }
        double meanSinr() { return sinrs==0?Double.NaN:sinr/sinrs; }
        double meanDl() { return busy==0?Double.NaN:dl/busy; }
        void level(double v,double q) {
            if(!Double.isNaN(v)) { level+=v;levels++; }
            if(!Double.isNaN(q)) { sinr+=q;sinrs++; }
        }
        void rate(double down,double up) {
            if(down>=.1) { dl+=down;busy++; }
            dlMost=Math.max(dlMost,down);ulMost=Math.max(ulMost,up);
        }
        Band copy() {
            Band b=new Band(tech,name);b.seconds=seconds;b.added=added;b.level=level;b.sinr=sinr;b.dl=dl;b.dlMost=dlMost;b.ulMost=ulMost;b.levels=levels;b.sinrs=sinrs;b.busy=busy;
            System.arraycopy(codes,0,b.codes,0,CODES);return b;
        }
    }
    @SuppressWarnings("unchecked")
    private static final Map<String,Band>[] bands=new Map[]{new LinkedHashMap<String,Band>(),new LinkedHashMap<String,Band>()};
    private static long collected=-1;
    static synchronized void reset() { bands[0].clear();bands[1].clear();collected=-1; }
    private static Band band(int slot,String tech,String name) { return bands[slot].computeIfAbsent(tech+name,k->new Band(tech,name)); }
    private static double known(int v) { return db(v)&&v>-140?v:Double.NaN; }

    /** Gives every shown state its answers, and once a second counts the bands. */
    static synchronized void collect(RadioState.Snap s) {
        boolean second=collected<0||s.nowMs-collected>=950||s.nowMs<collected;
        if(second)collected=s.nowMs;
        for(int slot=0;slot<2;slot++) {
            RadioState.Sim m=s.sims[slot];
            View v=s.link[slot]=of(s,slot),five=s.linkFive[slot]=five(s,slot);
            if(m==null)continue;
            m.link=m.nr()?five.code:v.code;
            PowerNeed w=power(s,slot,m.nr());m.cut=w==null?NONE:w.limited;m.lack=w==null?NONE:w.lack;m.loop=w==null||m.nr()?NONE:w.loop;
            if(second&&!m.empty())count(s,slot,m,v,five);
            List<Band> l=new ArrayList<>();for(Band b:bands[slot].values())l.add(b.copy());
            l.sort((a,b)->Long.compare(b.seconds+b.added,a.seconds+a.added));
            s.bands[slot]=l;
        }
    }
    /** Of the main 4G carrier or of 5G; null when nothing was sent lately. */
    static PowerNeed power(RadioState.Snap s,int slot,boolean five) {
        RadioState.Sim m=s.sims[slot];NrNative.View n=s.nrNative[slot];
        PowerNeed w=five?n==null||!n.active?null:n.primary().need:m==null||!m.lte()||m.icd==null||m.icd[0]==null?null:m.icd[0].need;
        return w!=null&&w.fresh(s.nowMs)?w:null;
    }
    private static void count(RadioState.Snap s,int slot,RadioState.Sim m,View v,View five) {
        DriveLog.Point p=DriveLog.of(m,slot,0,0,0);
        if(!m.nr()&&!p.band.isEmpty()) {
            Band b=band(slot,m.tech,p.band);b.seconds++;b.level(p.v[DriveLog.LEVEL],p.v[m.umts()?DriveLog.QUALITY:DriveLog.SINR]);
            if(v.code>=0)b.codes[v.code]++;
            // With a 5G leg the rate of the SIM is of both; that of 4G is of all its carriers.
            boolean lte=m.lte()&&m.lteMbps[0]>=0;
            List<DriveLog.Leg> second=new ArrayList<>();for(DriveLog.Leg q:DriveLog.legs(s,slot))if(!q.five())second.add(q);
            b.rate(DriveLog.own(lte?m.lteMbps[0]:m.dlMbps,second,false),lte?m.lteMbps[1]:m.ulMbps);
            for(DriveLog.Leg q:second) { Band a=band(slot,"LTE",q.band);a.added++;a.level(q.level,q.sinr);if(q.dl>=0)a.rate(q.dl,0); }
        }
        RadioState.NrCell c=s.nr[slot];NrNative.View n=s.nrNative[slot];
        if(five.code>=0&&c!=null&&c.known()) {
            int number=c.band!=NONE?c.band:n!=null&&n.config!=null?n.config.band:NONE;
            Band b=band(slot,"NR",number==NONE?"n?":"n"+number);
            if(c.sa)b.seconds++;else b.added++;
            b.codes[five.code]++;b.level(known(c.ss[0]),db(c.ss[2])?c.ss[2]:Double.NaN);
            if(n!=null&&n.active)b.rate(n.dl[1]<0?-1:n.dl[1]/1e6,n.ul[1]<0?-1:n.ul[1]/1e6);else if(m.nr())b.rate(m.dlMbps,m.ulMbps);
        }
    }

    // ---------- events and journal ----------
    private static final long STEADY_MS=5000;
    private final int[] due={UNKNOWN,UNKNOWN},told={UNKNOWN,UNKNOWN};
    private final long[] since=new long[2];
    private final StringBuilder pending=new StringBuilder();
    private final RadioEvents events;
    LinkCheck(RadioEvents events) { this.events=events; }
    /** Once a second: a new answer that stays for five seconds is an event. Good and fair are one here. */
    synchronized void second(int slot,RadioState.Sim m,View v,long now) {
        int code=v.code==FAIR?GOOD:v.code;
        if(code!=due[slot]||now<since[slot]) { due[slot]=code;since[slot]=now; }
        if(code==UNKNOWN||code==told[slot]||now-since[slot]<STEADY_MS)return;
        boolean first=told[slot]==UNKNOWN&&code==GOOD;
        told[slot]=code;
        if(first)return;
        if(events!=null)events.lte.add(now,slot,"Link_Check",(code==GOOD?"Условия снова нормальные":SHORT[code])+" · "+v.why);
        pending.append("{\"source\":\"%SRC%.link_check\",\"sim\":").append(slot+1).append(",\"tech\":\"").append(m.tech).append("\",\"code\":").append(code).append(",\"elapsedMs\":").append(now).append("}\n");
    }
    synchronized void flush(Writer out,String prefix) throws IOException {
        if(pending.length()==0)return;
        out.write(pending.toString().replace("%SRC%",prefix));pending.setLength(0);
    }

    // ---------- the page ----------
    private static int colour(int code) { return code<0?ExpertLte.DIM:code<=FAIR?ExpertLte.GOOD:code==LEVEL||code==NOISE?ExpertLte.BAD:ExpertLte.WEAK; }
    private static float head(GraphPainter p,String name,View v,float w,float d,float y) {
        y=p.place("card",name.replaceAll(" · .*",""),y);
        int c=colour(v.code);
        y+=6*d;
        Relief.card(p,d,4*d,y,w-4*d,y+46*d,6*d,0xff2a2e34);p.rect(4*d,y,8*d,y+46*d,1*d,c);
        ExpertLte.text(p,d,name,14*d,y+12*d,11,false,ExpertLte.DIM,GraphPainter.LEFT,w-24*d);
        ExpertLte.text(p,d,v.code<0?"Измерений пока нет":TEXT[v.code],14*d,y+27*d,14,false,c==ExpertLte.DIM?ExpertLte.TEXT:c,GraphPainter.LEFT,w-24*d);
        ExpertLte.text(p,d,v.why,14*d,y+41*d,11,false,ExpertLte.DIM,GraphPainter.LEFT,w-24*d);
        return y+50*d;
    }
    private static float rows(GraphPainter p,View v,float w,float d,float y) {
        for(int i=0;i<v.rows.size();i++) {
            Object o=v.rows.get(i);
            if(o instanceof String) {
                if(i+1<v.rows.size()&&v.rows.get(i+1) instanceof Row) { y=p.place("title",(String)o,y);ExpertLte.text(p,d,(String)o,8*d,y+14*d,12,true,ExpertLte.TEXT,GraphPainter.LEFT,w-16*d);y+=18*d; }
                continue;
            }
            Row r=(Row)o;
            y=NrCheck.line(p,w,d,y,r.name,r.value,r.mark==0?ExpertLte.GOOD:r.mark==1?ExpertLte.WEAK:r.mark==2?ExpertLte.BAD:0xff4a4a4a);
        }
        return y;
    }
    private static final int[] SHARE={0xff2f8fe0,0xff35c4a0,0xffe0a030,0xffb06ae0,0xffe0607a};
    /** Who carried the data: one strip parted by the carriers and a line for each. */
    private static float share(GraphPainter p,List<CaShare.Part> l,float w,float d,float y) {
        double all=CaShare.total(l);
        if(l.isEmpty()||all<=0)return y;
        y=p.place("chart","Вклад несущих",y);
        y+=8*d;ExpertLte.text(p,d,"Вклад несущих за замер",w/2,y+16*d,17,false,ExpertLte.TEXT,GraphPainter.CENTER,w-12*d);y+=26*d;
        float x=8*d,full=w-16*d;
        for(int i=0;i<l.size();i++) {
            float n=(float)(full*l.get(i).bytes/all);if(n<1)continue;
            p.rect(x,y,x+Math.max(1,n-1.5f*d),y+12*d,3*d,SHARE[i%SHARE.length]);
            if(n>34*d)ExpertLte.text(p,d,CaShare.percent(l.get(i),all),x+n/2,y+10*d,10,true,0xffffffff,GraphPainter.CENTER,n-4*d);
            x+=n;
        }
        y+=17*d;
        String[] head={"Несущая","Данные DL","Доля","Включена"};float[] at={.20f,.48f,.68f,.87f};
        for(int i=0;i<4;i++)ExpertLte.text(p,d,head[i],w*at[i],y+11*d,11,false,ExpertLte.DIM,GraphPainter.CENTER,w*.24f);
        y+=17*d;
        for(int i=0;i<l.size()&&i<8;i++) {
            CaShare.Part q=l.get(i);
            p.rect(8*d,y+5*d,14*d,y+11*d,3*d,SHARE[i%SHARE.length]);
            String[] v={q.name(),CaShare.size(q.bytes),CaShare.percent(q,all),!q.second?"основная":q.working()<0?"—":q.working()+" % времени"};
            for(int k=0;k<4;k++)ExpertLte.text(p,d,v[k],w*at[k],y+13*d,12,false,ExpertLte.TEXT,GraphPainter.CENTER,w*.24f);
            y+=19*d;
        }
        return y;
    }
    static float draw(GraphPainter p,RadioState.Snap s,int slot,float w,float d,float y) {
        if(s==null) { y=head(p,"Что мешает сейчас",new View(),w,d,y);return y; }
        View own=s.link[slot]==null?of(s,slot):s.link[slot],five=s.linkFive[slot]==null?five(s,slot):s.linkFive[slot];
        if(five.code>=0) {
            y=head(p,"Что мешает сейчас · 5G",five,w,d,y);
            NrCheck.View c=s.nrCheck[slot];
            if(c!=null&&c.code>NrCheck.NO)y=NrCheck.line(p,w,d,y,"Проверка 5G",NrCheck.SHORT[c.code],c.works()?ExpertLte.GOOD:ExpertLte.WEAK);
            y=rows(p,five,w,d,y);
        }
        if(own.code>=0||five.code<0) {
            RadioState.Sim m=s.sims[slot];
            y=head(p,"Что мешает сейчас"+(m==null||m.empty()?"":" · "+(m.lte()?five.code>=0?"якорь LTE":"LTE":m.tech)),own,w,d,y);
            y=rows(p,own,w,d,y);
        }
        RadioState.Sim m=s.sims[slot];
        if(m!=null&&m.lte())y=MoveCheck.draw(p,s.move[slot],w,d,CaCheck.draw(p,s.ca[slot],w,d,y));
        if(m!=null&&m.lte()&&m.emPhy!=null)y=share(p,m.emPhy.share,w,d,y);
        List<Band> l=s.bands[slot];
        if(l==null||l.isEmpty())return y;
        y=p.place("chart","Диапазоны",y);
        y+=8*d;ExpertLte.text(p,d,"Диапазоны за замер",w/2,y+16*d,17,false,ExpertLte.TEXT,GraphPainter.CENTER,w-12*d);y+=24*d;
        String[] names={"Диапазон","Время","Уровень","SINR","DL ср./макс.","Хорошо"};
        float[] part={.20f,.15f,.15f,.12f,.23f,.15f};
        List<String[]> table=new ArrayList<>();
        for(Band b:l) {
            int all=0;for(int k:b.codes)all+=k;
            double a=b.meanLevel(),q=b.meanSinr();
            table.add(new String[]{DriveStats.net(b.tech)+" "+b.name,time(b.seconds+b.added),Double.isNaN(a)?null:f("%.0f",a),Double.isNaN(q)?null:""+Math.round(q),
                b.busy==0?null:f(b.meanDl()<10?"%.1f":"%.0f",b.meanDl())+" / "+f(b.dlMost<10?"%.1f":"%.0f",b.dlMost),all==0?null:Math.round(100.*(b.codes[GOOD]+b.codes[FAIR])/all)+" %"});
        }
        // A column nothing is known for is left out, as everywhere without the modem.
        float sum=0;
        for(int i=0;i<6;i++) { boolean any=false;for(String[] v:table)any|=v[i]!=null;if(!any)part[i]=0;sum+=part[i]; }
        for(int r=-1;r<table.size();r++) {
            float x=0;
            for(int i=0;i<6;i++) {
                float n=w*part[i]/sum;if(n==0)continue;
                String v=r<0?names[i]:table.get(r)[i];
                ExpertLte.text(p,d,v==null?!s.fromModem?" ":"—":v,x+n/2,y+13*d,r<0?11:12,false,r<0?ExpertLte.DIM:ExpertLte.TEXT,GraphPainter.CENTER,n-3*d);
                x+=n;
            }
            y+=19*d;
        }
        return y+4*d;
    }
    private static String time(long s) { return s<3600?s/60+":"+f("%02d",s%60):s/3600+":"+f("%02d",s/60%60)+":"+f("%02d",s%60); }

    /** One line over the first chart of every network. */
    static float strip(GraphPainter p,RadioState.Snap s,int slot,boolean leg,float w,float d,float y) {
        View v=s==null?null:leg?s.linkFive[slot]:s.link[slot];
        if(v==null||v.code<0)return y;
        y=p.place("note","strip",y);
        int c=colour(v.code);
        p.rect(8*d,y+3*d,16*d,y+11*d,4*d,c);
        ExpertLte.text(p,d,SHORT[v.code]+(v.code<=FAIR?"":" · "+v.why),21*d,y+11*d,12,false,c,GraphPainter.LEFT,w-29*d);
        return y+18*d;
    }

    // ---------- the drive ----------
    /** Seconds by the answer, for the notes; null when hardly anything was judged. */
    static String conclusion(double[] t) {
        double all=0;for(double x:t)all+=x;
        if(all<60)return null;
        StringBuilder b=new StringBuilder(f("хорошие и средние условия — %.0f %% времени",100*(t[GOOD]+t[FAIR])/all));
        List<Integer> l=new ArrayList<>();for(int i=LEVEL;i<CODES;i++)if(t[i]>=.01*all)l.add(i);
        l.sort((x,y)->Double.compare(t[y],t[x]));
        for(int i=0;i<l.size();i++)b.append(i==0?"; мешали: ":", ").append(SHORT[l.get(i)].toLowerCase(Locale.ROOT)).append(f(" — %.0f %%",100*t[l.get(i)]/all));
        return b.append('.').toString();
    }
    static int weight(double[] t) { double all=0;for(double x:t)all+=x;double ok=(t[GOOD]+t[FAIR])/all;return ok>=.95?0:ok>=.85?1:ok>=.7?2:3; }
    static float list(GraphPainter p,List<Row> rows,float w,float d,float y) {
        for(Row r:rows)y=NrCheck.line(p,w,d,y,r.name,r.value,r.mark==0?ExpertLte.GOOD:r.mark==1?ExpertLte.WEAK:r.mark==2?ExpertLte.BAD:0xff4a4a4a);
        return y;
    }
}
