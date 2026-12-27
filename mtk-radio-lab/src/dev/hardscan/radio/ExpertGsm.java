package dev.hardscan.radio;

import java.util.Locale;

/** Pages of a SIM in 2G, laid out as the GSM pages of NSG. A dash stands for what the modem did not tell. */
final class ExpertGsm {
    private static final String NA=ExpertLte.NA;
    static final String[] TITLES={"GSM Cell Graphing","GPRS PDP Context Info","GPRS Data Metrics","GSM RACH Analysis",
        "GSM Cell Table","GSM Cell Configurations","GSM Dedicated Mode","GSM Signaling","Events","Signaling Analysis","Failure Analysis",LinkCheck.TITLE,Heat.TITLE};
    static final String[] KEYS={"graph","pdp","data","rach","cells","config","dedicated","signaling","events","flow","faults",LinkCheck.KEY,Heat.KEY};
    /** The pages Android has something for. */
    static final int[] ANDROID={0,4,11,12};
    private static final int DIM=ExpertLte.DIM,TEXT=ExpertLte.TEXT,GRID=ExpertLte.GRID;
    private static final int STRONG=Quality.STRONG,GOOD=ExpertLte.GOOD,FAIR=ExpertLte.FAIR,WEAK=ExpertLte.WEAK,BAD=ExpertLte.BAD;
    private static final int[] LINES={0xffab6cd0,0xffff9c32,0xff88b324,0xffe34d51};
    private final GraphPainter p;
    private final float w,d,screen;
    private final RadioState.Snap snap;
    private final RadioState.Sim s;
    private final GsmView g;
    private final int slot;
    private final long now;
    private float y;

    static float draw(GraphPainter p,RadioState.Snap snap,int slot,int page,float width,float density,float screen) {
        return new ExpertGsm(p,snap,slot,width,density,screen).draw(page);
    }
    private ExpertGsm(GraphPainter p,RadioState.Snap snap,int slot,float w,float d,float screen) {
        this.p=p;this.snap=snap;this.slot=slot;this.w=w;this.d=d;this.screen=screen;now=snap==null?0:snap.nowMs;
        RadioState.Sim m=snap==null?null:snap.sims[slot];
        s=m!=null&&m.gsm()?m:new RadioState.Sim();
        g=s.gsm==null?new GsmView():s.gsm;
    }
    private float draw(int page) {
        p.rect(0,0,w,Math.max(screen,720*d),0,ExpertLte.BG);
        y=3*d;
        Relief.card(p,d,3*d,y,w-3*d,y+82*d,8*d,ExpertLte.CARD);
        double level=!Double.isNaN(g.rxlev)?g.rxlev:s.rxlev==RadioState.NONE?Double.NaN:s.rxlev;
        String rx=Double.isNaN(level)?NA:Math.round(level)+" dBm",ci=Double.isNaN(g.ci)?NA:one(g.ci)+" dB";
        int arfcn=g.arfcn>=0?g.arfcn:s.earfcn,bsic=g.bsic>=0?g.bsic:s.pci;
        float c=w/4;
        if(!Double.isNaN(level))bar(2*c+4*d,y+17*d,c-8*d,18*d,levelPart(level),levelColor(level));
        if(!Double.isNaN(g.ci))bar(3*c+4*d,y+17*d,c-8*d,18*d,ciPart(g.ci),ciColor(g.ci));
        // C/I is measured on a channel only, of speech or of data: in idle mode the quality of the modem stands in its place.
        boolean idle=Double.isNaN(g.ci)&&g.quality>0;
        if(idle)bar(3*c+4*d,y+17*d,c-8*d,18*d,g.quality/31f,0xff3b78b4);
        grid(38,"ARFCN",number(arfcn),"BSIC",bsic(bsic),"RxLev",rx,idle?"Quality":"C/I",idle?g.quality+" / 31":ci);
        ExpertLte.trends(p,snap==null?null:snap.history[slot],now,w,d,y-38*d,(z,k)->z.gsm[k]);
        p.observation("rxlev",rx,y-9*d);p.observation("ci",ci,y-9*d);
        String network=g.mcc>=0?g.mcc+" / "+String.format(Locale.ROOT,"%02d",g.mnc):s.networkCode==null?NA:s.networkCode.replace(" "," / ");
        String lac=number(g.lac),cid=number(g.cid);
        if(snap!=null&&snap.androidOnly) {
            if(NA.equals(network)&&s.plmn!=null)network=s.plmn;
            java.util.regex.Matcher m=java.util.regex.Pattern.compile("LAC (\\d+) · CID (\\d+)").matcher(s.cell==null?"":s.cell);
            if(m.find()) { lac=m.group(1);cid=m.group(2); }
        }
        grid(40,"PLMN",network,"Band",arfcn>=0?band(arfcn):NA,"LAC",lac,"CellID",cid);
        y+=10*d;
        if(page!=4)title(TITLES[page]);
        switch(page) {
            case 0: chart();break;
            case 1: pdp();break;
            case 2: data();break;
            case 3: rach();break;
            case 4: cells();break;
            case 5: config();break;
            case 6: dedicated();break;
            case 7: signaling();break;
            case 8: y=ExpertLte.events(p,snap,slot,w,d,screen,y);break;
            case 9: y=ExpertLte.flow(p,snap,slot,w,d,y);break;
            case 10: y=ExpertLte.faults(p,snap,slot,w,d,y);break;
            case 11: y=LinkCheck.draw(p,snap,slot,w,d,y);break;
            case 12: y=Heat.draw(p,snap,slot,w,d,screen,y);break;
            default: throw new IllegalArgumentException("page");
        }
        return y+14*d;
    }

    private void chart() {
        y=LinkCheck.strip(p,snap,slot,false,w,d,y);
        // RxQual and the power grow downwards, as in NSG: the power is drawn with the opposite sign.
        double[][] scale={{-120,20},{-22.5,30},{0,7},{-59.6,14.6}};
        y=ExpertLte.plot(p,snap,slot,w,d,screen,y,new String[]{"RxLev","Carrier C/I","RxQual","TxPower"},LINES,scale,new double[]{0,-20,-40,-60,-80,-100},
            (q,k)->k==3?-q.gsm[3]:q.gsm[k]);
    }

    private void pdp() {
        EmGsmScan.Pdp c=g.pdp;
        String[] names={"Delay Class","Reliability Class","Precedence Class","Peak Throughput","Mean Throughput","Radio Priority","Traffic Class","Delivery Order","Transfer Delay"};
        String[] v=new String[9];java.util.Arrays.fill(v,NA);
        if(c!=null) {
            int[] q=c.qos;
            v[0]=known(q[0]);v[1]=known(q[1]);v[2]=known(q[3]);
            if(q[2]>=1&&q[2]<=9)v[3]=(1<<(q[2]-1))+" kB/s";
            v[4]=q[4]==31?"Best Effort":known(q[4]);
            v[6]=pick(q[5],"Conversational","Streaming","Interactive","Background");
            v[7]=pick(q[6],"Yes","No");
            v[8]=delay(q[7]);
        }
        line("APN",c==null?null:c.apn);line("IP Address",c==null?null:c.ip);
        for(int i=0;i<names.length;i++)line(names[i],v[i]);
        note(c==null?g.access.slots[0]!=null||g.access.slots[1]!=null?"Контекст открыт до начала замера: сеть сообщает его параметры один раз"
            :"Пакетный контекст 2G не открыт: во время звонка и в LTE его нет":"Согласованные с сетью параметры NSAPI 5");
    }
    private static String known(int v) { return v>0?Integer.toString(v):NA; }
    private static String pick(int v,String... names) { return v>=1&&v<=names.length?names[v-1]:NA; }
    /** TS 24.008 10.5.6.5, transfer delay. */
    private static String delay(int v) { return v<1||v>62?NA:(v<16?v*10:v<32?200+50*(v-16):1000+100*(v-32))+" ms"; }

    private void data() {
        GsmAccess.Shown a=g.access;
        columns("","Downlink","Uplink");
        columns("RLC Thpt",kbps(a.rlcDlKbps),kbps(a.rlcUlKbps));
        columns("RLC Errors",percent(a.errors[0]),percent(a.errors[1]));
        columns("LLC Thpt",kbps(a.llcKbps[0]),kbps(a.llcKbps[1]));
        p.observation("gprs_llc_dl",kbps(a.llcKbps[0]),y-8*d);p.observation("gprs_llc_ul",kbps(a.llcKbps[1]),y-8*d);
        columns("LLC Errors",percent(a.llcLost),NA);
        columns("CS Used",text(a.dlCoding),text(a.ulCoding));
        columns("TS Used",text(a.slots[0]),text(a.slots[1]));
        columns("EDGE Wnd",number(a.window[0]),number(a.window[1]));
        columns("TFI",number(a.tfi[0]),number(a.tfi[1]));
        p.observation("gprs_tfi_dl",number(a.tfi[0]),y-8*d);p.observation("gprs_tfi_ul",number(a.tfi[1]),y-8*d);
        y+=10*d;
        columns("","Mean","CV");
        columns("8PSK_BEP",number(a.pskBep),number(a.pskCv));
        columns("GMSK_BEP",number(a.gmskBep),number(a.gmskCv));
    }
    private static String kbps(double v) { return Double.isNaN(v)?NA:one(v)+" Kbps"; }
    private static String percent(double v) { return Double.isNaN(v)?NA:one(v)+" %"; }
    private void columns(String name,String a,String b) { y=p.place("table",name.isEmpty()?a:name,y);
        boolean head=name.isEmpty();
        text(name,.38f*w,y+15*d,12,DIM,GraphPainter.RIGHT,.36f*w);
        text(a,.55f*w,y+15*d,head?12:14,head?DIM:TEXT,GraphPainter.CENTER,.24f*w);
        text(b,.83f*w,y+15*d,head?12:14,head?DIM:TEXT,GraphPainter.CENTER,.24f*w);
        y+=22*d;
    }

    private void rach() {
        GsmAccess.Shown a=g.access;
        GsmIdleScan.Cell c=g.cell;
        grid(44,"Establish Cause",cause(a.cause));
        String mode=a.assignment==null?"":a.assignment;
        String page=mode.contains("\"pageMode\":\"обычный\"")?"Normal Paging":mode.contains("\"pageMode\":\"расширенный\"")?"Extended Paging"
            :mode.contains("\"pageMode\":\"перегруппировка\"")?"Paging Reorganization":mode.contains("\"pageMode\":\"как прежде\"")?"Same as before":NA;
        int level=c!=null?c.txMax:g.select!=null?g.select.txLevel:-1;
        grid(44,"Page Mode",page,"Max TxPower",level<0?NA:"Level "+level+" / "+GsmIdleScan.txDbm(g.bcch,level)+" dBm");
        grid(44,"Max Retransm",c==null?NA:number(c.maxRetrans),"Reestablish",c==null?NA:c.reNotAllowed?"Not allowed":"Allowed");
        grid(44,"Tx Integer",c==null||c.txInteger<0?NA:c.txInteger+" slots","CCCH Config",c==null?NA:number(c.ccchConf));
        grid(44,"CCH_BS_AG_BLKS_RES",c==null?NA:number(c.bsAgBlksRes),"BS_PA_MFRMS",c==null?NA:number(c.bsPaMfrms));
        grid(44,"Channel Requests",a.requests>0?Integer.toString(a.requests):NA,"Assignment Delay",a.delayMs<0?NA:a.delayMs+" ms");
        if(a.unanswered>0||g.moves>0)grid(44,"Без ответа подряд",number(a.unanswered),"Смен соты за минуту",number(g.moves));
        if(g.last!=null) { note("Последний выделенный канал");grid(44,"RxQual",g.last.quality(),"RxLev",g.last.level()); }
        if(g.mobility!=null&&g.mobility.length>2&&g.mobility[2]>0)line("Попыток GPRS Attach",g.mobility[2]+" из 5");
        if(g.located!=null)line("LU: всего / удачно / сбой",counts(g.located));
        if(g.routed!=null)line("RAU: всего / удачно / сбой",counts(g.routed));
    }
    private static String counts(int[] n) { return n[0]+" / "+n[1]+" / "+n[2]; }
    private static String cause(String v) {
        if(v==null)return NA;
        if(v.startsWith("исходящий голосовой вызов"))return "Originating Speech call";
        if(v.startsWith("исходящий вызов данных"))return "Originating Data call";
        if(v.startsWith("исходящий вызов"))return "Originating call";
        if(v.startsWith("ответ на пейджинг"))return "Answer to Paging";
        if(v.startsWith("обновление местоположения"))return "Location Updating";
        if(v.startsWith("экстренный"))return "Emergency call";
        if(v.startsWith("восстановление вызова"))return "Call re-establishment";
        return v;
    }

    /** What Android gives in 2G: no C1/C2, bursts or dedicated channel. */
    private void androidCells() {
        grid(44,"Band Class",s.earfcn>=0?bandClass(s.earfcn):NA);
        grid(44,"Timing Advance",s.ta==null?NA:s.ta,"RxQual",s.rxqual==RadioState.NONE?NA:Integer.toString(s.rxqual));
        title(TITLES[4]);
        cell(DIM,"","ARFCN","BSIC","Rxlev","","",Double.NaN);
        cell(TEXT,"S",number(s.earfcn),bsic(s.pci),s.rxlev==RadioState.NONE?NA:Integer.toString(s.rxlev),"","",s.rxlev==RadioState.NONE?Double.NaN:s.rxlev);
        for(RadioState.Neighbour n:s.neighbours) {
            String[] id=n.label==null?new String[0]:n.label.split("/");
            cell(TEXT,"N",id.length>0?id[0]:NA,id.length>1&&id[1].matches("\\d+")?bsic(Integer.parseInt(id[1])):NA,n.level==RadioState.NONE?NA:Integer.toString(n.level),"","",n.level==RadioState.NONE?Double.NaN:n.level);
            if(id.length>1&&id[0].matches("\\d{1,4}")&&id[1].matches("\\d+"))y+=Nearby.line(p,snap,"2G",Integer.parseInt(id[0]),Integer.parseInt(id[1]),-1,w,d,y);
        }
    }
    private void cells() {
        if(snap!=null&&snap.androidOnly) { androidCells();return; }
        text("Band Class",.30f*w,y+15*d,12,DIM,GraphPainter.RIGHT,.28f*w);
        text(g.bcch>=0?bandClass(g.bcch):NA,.65f*w,y+15*d,15,TEXT,GraphPainter.CENTER,.6f*w);y+=22*d;
        String tx=metric(g.txDbm," dBm"),ta=number(g.ta);
        bars("MS TxPower",new String[]{tx},new float[]{(g.txDbm+4)/39f},new int[]{g.txDbm>=30?BAD:g.txDbm>=22?WEAK:g.txDbm>=10?FAIR:GOOD});
        p.observation("tx_dbm",tx,y-8*d);
        if(g.txCut!=RadioState.NONE&&g.txCut>0)bars("TxPower Reduction",new String[]{g.txCut+" dB"},new float[]{g.txCut/10f},new int[]{WEAK});
        bars("Timing Advance",new String[]{g.ta<0?NA:g.ta+(g.ta==0?" · до 550 м":String.format(Locale.ROOT," · ≈%.1f км",g.ta*.5535))},new float[]{-1},new int[]{0});
        p.observation("ta_2g",ta,y-8*d);
        String full=level(g.full),sub=level(g.sub);
        bars("RxLev Full/Sub",new String[]{full,sub},new float[]{levelPart(g.full),levelPart(g.sub)},new int[]{levelColor(g.full),levelColor(g.sub)});
        p.observation("rxlev_full",full,y-8*d);
        bars("RxQual Full/Sub",new String[]{number(g.qFull),number(g.qSub)},new float[]{g.qFull/7f,g.qSub/7f},new int[]{quality(g.qFull),quality(g.qSub)});
        p.observation("rxqual_full",number(g.qFull),y-8*d);p.observation("rxqual",number(g.qSub),y-8*d);
        boolean wait=g.rlt<0&&g.paging>=0;
        bars(wait?"DSC Current/Max":"RLT Current/Max",new String[]{number(wait?g.paging:g.rlt),number(wait?g.pagingMax:g.rltMax)},new float[]{-1,-1},new int[]{0,0});
        p.observation("rlt",number(g.rlt),y-8*d);
        if(g.lost!=null) {
            int share=Math.round(100f*g.lost[0]/g.lost[1]);
            bars(wait?"Paging Lost":"SACCH Lost",new String[]{g.lost[0]+" из "+g.lost[1]+" · "+share+" %"},new float[]{share/100f},new int[]{share>=20?BAD:share>=5?WEAK:GOOD});
        }
        title(TITLES[4]);
        cell(DIM,"","ARFCN","BSIC","Rxlev","C1","C2",Double.NaN);
        for(int i=0;i<8;i++) {
            EmGsmScan.Cell c=i<g.cells.size()?g.cells.get(i):null;
            if(c==null)cell(TEXT,i==0?"S":"N",NA,NA,NA,NA,NA,Double.NaN);
            else cell(TEXT,i==0?"S":"N",number(c.arfcn),bsic(c.bsic),Long.toString(Math.round(c.dbm)),metric(c.c1,""),metric(c.c2,""),c.dbm);
            if(c!=null&&i>0)y+=Nearby.line(p,snap,"2G",c.arfcn,c.bsic,c.ci,w,d,y);
        }
        neighbours();
        title("GSM Dedicated Channels");
        channel(DIM,"ARFCN","Band","Antenna","Rxlev","C/I",Double.NaN,Double.NaN);
        EmGsmScan.Burst b=g.burst;
        for(int i=0;i<2;i++) {
            boolean on=b!=null&&b.rx[i]!=RadioState.NONE;
            String rx=on?Integer.toString(b.rx[i]):NA,ci=on&&!Double.isNaN(b.ci[i])?one(b.ci[i]):NA;
            channel(TEXT,on?number(b.arfcn):NA,on?band(b.arfcn):NA,"Rx"+i,rx,ci,on?b.rx[i]:Double.NaN,on?b.ci[i]:Double.NaN);
            if(i==1) { p.observation("rx1_level",rx,y-8*d);p.observation("rx1_ci",ci,y-8*d); }
        }
        if(!g.call)note("Выделенный канал есть только во время звонка");
    }
    /** Identity of the neighbours and their frames against the serving cell; only of those whose BSIC the phone has read. */
    private void neighbours() {
        boolean head=false;
        if(!g.pair.isEmpty())note("Две соты на одном ARFCN "+g.pair.get(0).arfcn);
        for(GsmWatch.Cell c:g.pair)line(GsmWatch.text(c),level(c.dbm));
        for(int i=1;i<Math.min(8,g.cells.size());i++) {
            EmGsmScan.Cell c=g.cells.get(i);
            if(c.ci<0&&c.shift<0)continue;
            if(!head) { note("Соседи: ARFCN · Cell ID · сдвиг кадра от своей соты");head=true; }
            line(c.arfcn+(c.ci<0?"":" · "+c.ci),c.shift<0?NA:EmGsmScan.shift(c.shift));
        }
    }
    private void bars(String name,String[] v,float[] part,int[] color) { y=p.place("table",name,y);
        float left=.32f*w,col=(w-left-4*d)/v.length;
        text(name,left-6*d,y+15*d,12,DIM,GraphPainter.RIGHT,left-10*d);
        for(int i=0;i<v.length;i++) {
            if(part[i]>=0&&!NA.equals(v[i]))bar(left+i*col+2*d,y+1*d,col-4*d,18*d,Math.min(1,part[i]),color[i]);
            text(v[i],left+(i+.5f)*col,y+15*d,14,TEXT,GraphPainter.CENTER,col-6*d);
        }
        y+=21*d;
    }
    private void cell(int color,String mark,String arfcn,String bsic,String level,String c1,String c2,double dbm) { y=p.place("cell",mark,y);
        float size=color==DIM?12:14;
        text(mark,.05f*w,y+16*d,11,DIM,GraphPainter.CENTER,.08f*w);
        text(arfcn,.18f*w,y+16*d,size,color,GraphPainter.CENTER,.16f*w);
        text(bsic,.35f*w,y+16*d,size,color,GraphPainter.CENTER,.14f*w);
        if(!Double.isNaN(dbm))bar(.46f*w,y+2*d,.28f*w,18*d,levelPart(dbm),levelColor(dbm));
        text(level,.60f*w,y+16*d,size,color,GraphPainter.CENTER,.26f*w);
        text(c1,.81f*w,y+16*d,size,color,GraphPainter.CENTER,.11f*w);
        text(c2,.93f*w,y+16*d,size,color,GraphPainter.CENTER,.11f*w);
        y+=22*d;
    }
    private void channel(int color,String arfcn,String band,String rx,String level,String ci,double dbm,double db) { y=p.place("cell",color==DIM?"head":rx,y);
        float size=color==DIM?12:14;
        text(arfcn,.09f*w,y+16*d,size,color,GraphPainter.CENTER,.15f*w);
        text(band,.24f*w,y+16*d,size,color,GraphPainter.CENTER,.14f*w);
        text(rx,.40f*w,y+16*d,size,color,GraphPainter.CENTER,.17f*w);
        if(!Double.isNaN(dbm))bar(.50f*w,y+2*d,.23f*w,18*d,levelPart(dbm),levelColor(dbm));
        if(!Double.isNaN(db))bar(.75f*w,y+2*d,.23f*w,18*d,ciPart(db),ciColor(db));
        text(level,.615f*w,y+16*d,size,color,GraphPainter.CENTER,.21f*w);
        text(ci,.865f*w,y+16*d,size,color,GraphPainter.CENTER,.21f*w);
        y+=24*d;
    }

    private void config() {
        GsmIdleScan.Cell c=g.cell;EmGsmScan.Select e=g.select;
        int crh=c!=null&&c.crh>=0?2*c.crh:e!=null?e.crh:-1,min=c!=null&&c.accessMin>=0?c.accessMin:e!=null?e.accessMin:-1;
        grid(44,"Band Class",g.bcch>=0?bandClass(g.bcch):NA);
        grid(44,"QSearch_I",text(g.qSearch),"QOffset",text(g.qOffset));
        grid(44,"CRH",crh<0?NA:crh+" dB","RxLev Access Min",min<0?NA:min-110+" dBm");
        boolean minus=c!=null&&c.penaltyTime==31;
        grid(44,"Penalty Time",c==null||c.cro<0?NA:minus?"CRO negative":20*c.penaltyTime+20+" s","CRO",c==null||c.cro<0?NA:(minus?"-":"")+2*c.cro+" dB");
        grid(44,"Cell Access (CBA)",c==null||c.rlt<0?NA:c.barred?"Barred":"Not barred","NECI",c!=null&&c.accessMin>=0?c.neci?"True":"False":e!=null?e.neci?"True":"False":NA);
        grid(44,"T3212",c==null||c.t3212<0?NA:c.t3212==0?"Off":c.t3212+" decihours","T3168",g.t3168==null?NA:g.t3168+" ms","T3192",g.t3192==null?NA:g.t3192+" ms");
        grid(44,"READY Timer",EmGsmScan.timer(g.mobility,0),"RAU Timer",EmGsmScan.timer(g.mobility,1));
        String emm=s.icdRadio==null?null:IcdNative.emm(s.icdRadio.emm,s.icdRadio.emmSub);
        if(emm!=null)grid(44,"EMM State (4G)",emm);
        if(c==null)note("Системная информация этой соты ещё не прочитана");
    }

    private void dedicated() {
        GsmAccess.Shown a=g.access;
        grid(44,"Channel Mode",text(g.mode));
        grid(44,"TCH ARFCN",text(g.tch),"RLT",number(g.rlt),"RxQual",number(g.call?g.qSub:-1));
        grid(44,"Timeslot",number(g.tn),"Timing Advance",number(g.call?g.ta:-1),"MS TxPower",g.call?metric(g.txDbm," dBm"):NA);
        String type=g.channel==null?NA:g.channel,part=NA;
        int dot=type.indexOf('.');
        if(dot>0) { part=type.substring(dot+1);type=type.substring(0,dot); }
        else if(type.matches("TCH/H[01]")) { part=type.substring(5);type="TCH/H"; }
        grid(44,"Channel Type",type,"Sub Channel",part,"Ciphering",g.call&&a.cipher!=null?a.cipher.split(" · ")[0]:NA);
        grid(44,"Hopping",g.hopping==null?NA:g.hopping?"On":"Off","HSN",number(g.hsn),"MAIO",number(g.maio));
        grid(44,"Speech Codec DL",g.speech==null?NA:EmGsmScan.codec(g.speech.dl),"Speech Codec UL",g.speech==null?NA:EmGsmScan.codec(g.speech.ul));
        grid(44,"TSC",number(g.tsc),"DTX DL",g.dtx==null?NA:g.dtx?"On":"Off");
        if(!g.call)note("Сейчас нет выделенного канала 2G");
    }

    private void signaling() {
        note(g.signals.isEmpty()?"Сообщений ещё не было":"Новые сверху · нажмите на сообщение, чтобы увидеть подробности");
        for(LteSignal m:g.signals) {
            Relief.plate(p,7*d,y+4*d,40*d,y+33*d,5*d,0xff7b5a50);
            text(m.layer(),23*d,y+23*d,12,TEXT,GraphPainter.CENTER,30*d);
            text(m.uplink?"↑":"↓",50*d,y+24*d,18,m.uplink?0xfff28c28:0xff2f8fe4,GraphPainter.CENTER,14*d);
            text(m.name,62*d,y+16*d,14,TEXT,GraphPainter.LEFT,w-82*d);
            text(m.clock+(m.detail==null||m.detail.isEmpty()?"":"  ·  "+cut(m.detail)),62*d,y+31*d,11,DIM,GraphPainter.LEFT,w-82*d);
            text("›",w-12*d,y+24*d,18,DIM,GraphPainter.CENTER,14*d);
            p.touch(m,y,y+37*d);
            Relief.rule(p,6*d,w-6*d,y+37*d,.7f*d,GRID);y+=38*d;
        }
    }
    private static String cut(String v) { String t=v.replace('\n',' ');return t.length()>38?t.substring(0,37)+"…":t; }

    private void title(String name) { y=p.place("title",name,y); y+=24*d;Relief.title(p,d,name,w,y,19*d);text(name,w/2,y,19,TEXT,GraphPainter.CENTER,w-12*d);y+=13*d; }
    private void note(String t) { y=p.place("note","",y); y+=6*d;text(t,w/2,y+12*d,11,DIM,GraphPainter.CENTER,w-16*d);y+=20*d; }
    private void line(String name,String v) { y=p.place("line",name,y);
        text(name,.46f*w,y+16*d,13,DIM,GraphPainter.RIGHT,.44f*w);
        text(text(v),.50f*w,y+16*d,14,TEXT,GraphPainter.LEFT,.48f*w);
        y+=25*d;
    }
    /** Names and values by turns, in equal columns. */
    private void grid(int height,String... cells) {
        if(snap!=null&&snap.androidOnly) {
            java.util.List<String> have=new java.util.ArrayList<>();
            // The card on top keeps its columns: its bars are drawn apart.
            if(y<85*d) { cells=cells.clone();for(int i=0;i+1<cells.length;i+=2)if(NA.equals(cells[i+1]))cells[i]=cells[i+1]="";have=java.util.Arrays.asList(cells); }
            else for(int i=0;i+1<cells.length;i+=2)if(p.keep(cells[i],!NA.equals(cells[i+1])&&!cells[i+1].isEmpty())) { have.add(cells[i]);have.add(cells[i+1]); }
            if(have.isEmpty())return;
            cells=have.toArray(new String[0]);
        }
        y=p.place("grid",cells[0],y);
        int n=cells.length/2;float c=w/n;
        for(int i=0;i<n;i++) {
            text(cells[2*i],(i+.5f)*c,y+13*d,12,DIM,GraphPainter.CENTER,c-8*d);
            text(cells[2*i+1],(i+.5f)*c,y+31*d,14,TEXT,GraphPainter.CENTER,c-10*d);
        }
        y+=height*d;
    }
    private void text(String t,float x,float at,float size,int color,int align,float available) { ExpertLte.text(p,d,t==null||t.isEmpty()?" ":t,x,at,size,false,color,align,available); }
    private void bar(float x,float at,float width,float height,float part,int color) { ExpertLte.bar(p,d,x,at,width,height,part,color); }

    private static String text(String v) { return v==null||v.isEmpty()?NA:v; }
    private static String number(int v) { return v<0?NA:Integer.toString(v); }
    private static String metric(int v,String unit) { return v==RadioState.NONE?NA:v+unit; }
    private static String level(double v) { return Double.isNaN(v)?NA:Math.round(v)+" dBm"; }
    private static String one(double v) { return String.format(Locale.ROOT,"%.1f",v); }
    /** NCC and BCC, as the operators and NSG write it: 20 is "24". */
    static String bsic(int v) { return v<0||v>63?NA:""+(v>>3)+(v&7); }
    static String band(int arfcn) { return arfcn>=512&&arfcn<=885?"DCS":arfcn>=0&&arfcn<=124||arfcn>=955&&arfcn<=1023?"GSM":NA; }
    static String bandClass(int arfcn) { return "DCS".equals(band(arfcn))?"1800M":"GSM".equals(band(arfcn))?"900M":NA; }
    // Lengths and colours are read off the NSG recording of 23.12.2026.
    private static float levelPart(double v) { return Double.isNaN(v)?-1:(float)Math.max(0,Math.min(1,(v+130)/88)); }
    private static int levelColor(double v) { return Quality.color("2G",Quality.LEVEL,v); }
    private static float ciPart(double v) { return (float)Math.max(0,Math.min(1,(v+8)/41)); }
    private static int ciColor(double v) { return Quality.color("2G",Quality.NOISE,v); }
    private static int quality(int v) { return v<=2?STRONG:v<=4?FAIR:v<=5?WEAK:BAD; }
}
