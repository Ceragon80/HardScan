package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;

/**
 * IMS and RTP frames of the modem's engineering mode (EM); offsets from the layout of the phone's own firmware.
 * 16817 (SIP event) is checked against the SIP text of two IMS registrations: direction, method, status and SIM agree.
 * The RTP frames 16823-16838 have not been met in a recording yet: their size, id and module word must all match, and every
 * one is journaled as numbers so that the first recorded call can confirm them. Addresses, ports, SSRC, the call id
 * and phone numbers never go to the journal; numbers and addresses are not read at all.
 */
final class EmVolteScan {
    private static final int SIP=16817,CALL=16810,CODEC=16823,LOSS=16824,ONE_WAY=16825,JITTER=16826,BUFFER=16827,OTA=16828,
        XMIT=16832,RECV=16833,REPORT=16837,REPORT_CUSTOMER=16838;
    private static final int[][] FRAMES={{SIP,96},{CALL,560},{CODEC,68},{LOSS,68},{ONE_WAY,68},{JITTER,68},{BUFFER,68},
        {OTA,72},{XMIT,100},{RECV,148},{REPORT,72},{REPORT_CUSTOMER,72}};
    static final long FRESH_MS=10000;
    /** SIP methods of ICD 0x2000; 0 and 200/401 confirmed by registrations. */
    static final String[] METHODS={"REGISTER","INVITE","REFER","UPDATE","CANCEL","MESSAGE","ACK","BYE","OPTIONS","SUBSCRIBE",
        "NOTIFY","PUBLISH","INFO","PRACK"};

    /** One SIM's view; a number is Integer.MIN_VALUE and a rate −1 until the modem reports it. */
    static final class Voice {
        String callId,request,response;
        long callAt,sipAt;
        int latency=RadioState.NONE,jitter=RadioState.NONE,payload=RadioState.NONE;
        double loss=Double.NaN;
        long latencyAt,jitterAt,payloadAt,lossAt;
        /** [0 downlink, 1 uplink]. */
        final String[] ssrc=new String[2];
        final long[] ssrcAt=new long[2],rateAt=new long[2];
        final double[] kbps={-1,-1};
        long last() { return Math.max(Math.max(callAt,latencyAt),Math.max(Math.max(jitterAt,payloadAt),Math.max(lossAt,Math.max(rateAt[0],rateAt[1])))); }
    }
    private final Voice[] voice={new Voice(),new Voice()};
    Voice voice(int slot) { return voice[slot]; }
    static boolean fresh(long at,long now) { return at>0&&now>=at&&now-at<=FRESH_MS; }
    /** SIM of the last SIP event; RTP frames do not name one. */
    int slot=-1;

    private final RadioEvents events;
    private final byte[] frame=new byte[560];
    private int pos,length;
    private final long[][] before=new long[2][];
    private final StringBuilder pending=new StringBuilder();

    EmVolteScan(RadioEvents events) { this.events=events; }
    void breakFrame() { pos=0; }

    /** call: SIM with a VoLTE call by MIPC, −1 unknown. */
    void accept(int c,long now,int call) {
        if(pos==0&&c!=0x13)return;
        if(pos==2) {
            length=(frame[1]&255)|c<<8;
            boolean known=false;
            for(int[] f:FRAMES)known|=f[1]==length;
            if(!known) { frame[pos++]=(byte)c;resync(now,call);return; }
        }
        if(pos==3&&c!=0) { frame[pos++]=(byte)c;resync(now,call);return; }
        frame[pos++]=(byte)c;
        if(pos==32) {
            boolean known=false;
            for(int[] f:FRAMES)known|=f[0]==u32(20)&&f[1]==length;
            if(!known||u32(16)!=101||u32(24)!=length-52||u32(28)!=0) { resync(now,call);return; }
        }
        if(pos==60&&u32(56)!=u16(6)) { resync(now,call);return; }
        if(pos<32||pos!=length)return;
        pos=0;
        int id=u32(20),module=u32(8);
        int sim=module==747||module==748?module-747:call>=0?call:slot;
        if(sim<0)return;
        if(module==747||module==748)slot=sim;
        decode(id,sim,now);
    }
    /**
     * "([IWLAN][INFO] Quality update, CID: 1, RAN: 1, PLR: 0, JIT: 3, …": the IMS stack of the modem reports the RTP
     * stream of a call every five seconds; it arms this by "RTP monitoring cfg RAN:(1), Duration:(5)" at the answer.
     * RAN 1 is the cellular leg. Only a zero PLR was ever seen, so its unit is not known and any other stays unshown.
     */
    private static final byte[] QUALITY="[IWLAN][INFO] Quality update,".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    private int matched;
    private StringBuilder text;
    void text(int c,long now,int call) {
        if(text==null) {
            matched=c==QUALITY[matched]?matched+1:c=='['?1:0;
            if(matched==QUALITY.length) { matched=0;text=new StringBuilder(); }
            return;
        }
        if(c>=32&&c<127&&text.length()<120) { text.append((char)c);return; }
        java.util.regex.Matcher m=java.util.regex.Pattern.compile("RAN: 1, PLR: ([0-9]{1,5}), JIT: ([0-9]{1,5}),").matcher(text);
        text=null;
        if(!m.find()||call<0)return;
        int lost=Integer.parseInt(m.group(1)),jitter=Integer.parseInt(m.group(2));
        Voice v=voice[call];v.jitter=jitter;v.jitterAt=now;
        if(lost==0) { v.loss=0;v.lossAt=now; }
        row("ims_quality",call,now,"plr",lost,"jitter",jitter);
    }

    /** The true head may begin inside a false one: the bytes after it are read again. */
    private void resync(long now,int call) {
        byte[] rest=java.util.Arrays.copyOfRange(frame,1,pos);
        pos=0;
        for(byte b:rest)accept(b&255,now,call);
    }
    private int u8(int o) { return frame[o]&255; }
    private int u16(int o) { return u8(o)|u8(o+1)<<8; }
    private int u32(int o) { return u16(o)|u16(o+2)<<16; }

    private void decode(int id,int sim,long now) {
        Voice v=voice[sim];
        switch(id) {
            case SIP: sip(v,sim,now);return;
            case CALL:
                if(u8(90)==1) {
                    StringBuilder t=new StringBuilder();
                    for(int i=91;i<111&&u8(i)>32&&u8(i)<127;i++)t.append((char)u8(i));
                    if(t.length()>0)v.callId=t.toString();
                }
                v.callAt=now;
                row("ims_em_call",sim,now,"state",u8(84)==1?u16(86):-1,"incoming",u8(88)==1?u8(89):-1,"type",u8(111)==1?u32(112):-1);
                return;
            case CODEC: row("ims_em_codec",sim,now,"type",u8(64),"rate",u8(65),"payloadType",u8(66));return;
            case LOSS: row("ims_em_loss",sim,now,"lost",u16(64));return;
            case ONE_WAY: row("ims_em_delay",sim,now,"oneWay",u16(64));return;
            case JITTER:
                if(u16(64)<=10000) { v.jitter=u16(64);v.jitterAt=now; }
                row("ims_em_jitter",sim,now,"jitter",u16(64));return;
            case BUFFER: row("ims_em_buffer",sim,now,"delay",u16(66));return;
            case OTA:
                v.payload=u16(62);v.payloadAt=now;
                row("ims_em_rtp",sim,now,"dir",u8(60),"payload",u16(62),"total",u16(64));return;
            case XMIT: stream(v,1,sim,now,u32(60),u32(64)&0xffffffffL,u32(72)&0xffffffffL);
                row("ims_em_sent",sim,now,"durationMs",u32(64),"packets",u32(68),"bytes",u32(72),"meanJitter",u16(78));return;
            case RECV: stream(v,0,sim,now,u32(60),u32(64)&0xffffffffL,u32(76)&0xffffffffL);
                row("ims_em_received",sim,now,"durationMs",u32(64),"packets",u32(68),"lost",u32(72),"bytes",u32(76),"meanJitter",u16(82),"maxDelta",u16(86));
                long got=u32(68)&0xffffffffL,lost=u32(72)&0xffffffffL;
                if(got>0&&lost<=got+lost) { v.loss=100.0*lost/(got+lost);v.lossAt=now; }
                return;
            case REPORT: case REPORT_CUSTOMER:
                if(u32(68)>=0&&u32(68)<=60000) { v.latency=u32(68);v.latencyAt=now; }
                if(u32(64)>=0&&u32(64)<=10000) { v.jitter=u32(64);v.jitterAt=now; }
                row("ims_em_report",sim,now,"periodMs",u16(60),"lossRate",u16(62),"jitter",u32(64),"roundTrip",u32(68));
                return;
            default:
        }
    }

    /** Rate between two reports of the same stream. */
    private void stream(Voice v,int way,int sim,long now,int ssrc,long ms,long bytes) {
        long[] old=before[way];
        if(old!=null&&old[0]==ssrc&&ms>old[1]&&bytes>=old[2]) { v.kbps[way]=(bytes-old[2])*8.0/(ms-old[1]);v.rateAt[way]=now; }
        else if(ms>0) { v.kbps[way]=bytes*8.0/ms;v.rateAt[way]=now; }
        before[way]=new long[]{ssrc,ms,bytes};
        v.ssrc[way]=String.format("%08x",ssrc);v.ssrcAt[way]=now;
    }

    private void sip(Voice v,int sim,long now) {
        boolean response=u8(64)==1&&u8(65)==1;
        int method=u8(66)==1?u16(68):-1,status=u8(70)==1?u32(72):-1;
        if(method>=METHODS.length||response&&(status<100||status>699)||u8(62)==1&&u8(63)>1)return;
        String name=method<0?null:METHODS[method];
        if(!response&&name!=null)v.request=name;
        if(response)v.response=Integer.toString(status);
        v.sipAt=now;
        if(name!=null&&method==0&&events!=null) {
            if(!response)events.lte.add(now,sim,"IMS_Registration_Attempt",null);
            else if(status==200)events.lte.add(now,sim,"IMS_Registration_OK",null);
            else if(status!=401&&status>=300)events.lte.add(now,sim,"IMS_Registration_Failure","code: "+status);
        }
        row("ims_em_sip",sim,now,"uplink",u8(62)==1?1-u8(63):-1,"response",response?1:0,"method",method,"status",response?status:-1);
    }

    private void row(String name,int sim,long now,Object... fields) {
        pending.append("{\"source\":\"%SRC%.").append(name).append("\",\"sim\":").append(sim+1).append(",\"elapsedMs\":").append(now);
        for(int i=0;i<fields.length;i+=2)if((Integer)fields[i+1]!=-1)pending.append(",\"").append(fields[i]).append("\":").append(fields[i+1]);
        pending.append("}\n");
    }
    void flush(Writer out,String prefix) throws IOException {
        if(pending.length()==0)return;
        out.write(pending.toString().replace("%SRC%",prefix));pending.setLength(0);
    }
}
