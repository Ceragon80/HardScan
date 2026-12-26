package dev.hardscan.radio;

import java.util.*;

/** What the serving cells of 2G tell over a minute: how often the phone changes them, and two cells with one BCCH channel. */
final class GsmWatch {
    private static final long MINUTE=60000;
    static final class Cell { final int arfcn,bsic;int cid=-1,lac=-1;long at;double dbm=Double.NaN;Cell(int arfcn,int bsic) { this.arfcn=arfcn;this.bsic=bsic; } }
    private final Map<Integer,Cell> cells=new LinkedHashMap<>();
    private final ArrayDeque<Long> moves=new ArrayDeque<>();
    private Cell now;
    private long since=-1;
    private String toldPair="";
    private boolean toldSilence;

    synchronized void serving(int arfcn,int bsic,double dbm,long at) {
        if(now!=null&&at<now.at) { cells.clear();moves.clear();now=null; } // The clock of a new recording.
        Cell c=cells.computeIfAbsent(arfcn<<6|bsic,k->new Cell(arfcn,bsic));
        if(now!=null&&now!=c)moves.addLast(at);
        if(now!=c)since=at;
        now=c;c.at=at;if(!Double.isNaN(dbm))c.dbm=dbm;
        for(Iterator<Cell> i=cells.values().iterator();i.hasNext();)if(at-i.next().at>MINUTE)i.remove();
        while(!moves.isEmpty()&&at-moves.peekFirst()>MINUTE)moves.removeFirst();
    }
    /** When the phone came to its serving cell, −1 when it is another one. */
    synchronized long since(int arfcn,int bsic) { return now!=null&&now.arfcn==arfcn&&now.bsic==bsic?since:-1; }
    /** The identity counts only when it was read under the same channel and colour. */
    synchronized void identity(int arfcn,int bsic,int cid,int lac) { Cell c=cells.get(arfcn<<6|bsic);if(c!=null&&cid>0) { c.cid=cid;c.lac=lac; } }
    synchronized int moves(long at) { int n=0;for(long x:moves)if(at-x<=MINUTE)n++;return n; }
    /** Serving cells of the last minute that share a channel; empty when there are none. */
    synchronized List<Cell> pair(long at) {
        for(Cell a:cells.values())if(at-a.at<=MINUTE) {
            List<Cell> l=new ArrayList<>();
            for(Cell b:cells.values())if(b.arfcn==a.arfcn&&at-b.at<=MINUTE)l.add(b);
            if(l.size()>1)return l;
        }
        return Collections.emptyList();
    }
    static String text(Cell c) { return "BSIC "+ExpertGsm.bsic(c.bsic)+(c.cid>0?" · CID "+c.cid+" · LAC "+c.lac:""); }

    private long toldEmpty=-1;
    /** The counter at zero: the phone gives up its channel, or in idle its cell. */
    synchronized void emptied(LteEvents events,int slot,EmGsmScan.Loss l,long at) {
        if(l==null||l.emptied<0||l.emptied==toldEmpty)return;
        toldEmpty=l.emptied;
        if(at-l.emptied<=5000)events.add(at,slot,l.dedicated?"GSM_Radio_Link_Timeout":"GSM_Downlink_Signalling_Failure",l.dedicated?"RLT = 0":"DSC = 0"+(now==null?"":" · ARFCN "+now.arfcn));
    }
    /** Events, once for every case. */
    synchronized void events(LteEvents events,int slot,int unanswered,int arfcn,long at) {
        List<Cell> l=pair(at);
        String key="";
        for(Cell c:l)key+=(key.isEmpty()?"ARFCN "+c.arfcn+": ":" / ")+"BSIC "+ExpertGsm.bsic(c.bsic);
        if(!key.isEmpty()&&!key.equals(toldPair)) { events.add(at,slot,"GSM_Two_Cells_One_ARFCN",key);toldPair=key; }
        if(unanswered>=GsmAccess.SILENT&&!toldSilence)events.add(at,slot,"GSM_Random_Access_Failure","без ответа "+unanswered+" подряд · ARFCN "+arfcn);
        toldSilence=unanswered>=GsmAccess.SILENT;
    }
}
