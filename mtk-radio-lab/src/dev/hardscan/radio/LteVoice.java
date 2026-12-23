package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;
import java.util.ArrayDeque;

/**
 * Voice radio bearer of a VoLTE call, from the PDCP counters of the MAC frame 16715 (every 0.5 s, one per SIM).
 * volte_rb_idx at 1836 is the bearer: 255 without a call, else its counters stand at index 2+value (SRB1 and SRB2 come
 * first). In both calls of the recording that index had one packet per 20 ms in each direction and carried the label
 * of the bearer with QCI 1. The RTP frames of the modem do not reach the trace, so what they would tell is computed:
 * an RTP packet is its 12-byte header and the codec frame of RFC 4867; what a compressed packet has on top of PDCP and
 * that frame is the compressed IP/UDP/RTP header.
 */
final class LteVoice {
    static final long FRESH_MS=5000,WINDOW_MS=2100;
    private static final int[] AMR={95,103,118,134,148,159,204,244},WB={132,177,253,285,317,365,397,461,477};

    static final class Voice {
        long at;
        int rb=-1,snBytes=1;
        /** [0 downlink, 1 uplink]: packets and PDCP bytes of the window, and bytes per packet of the last interval in
         *  which speech did not pause; NaN before one. */
        final int[] packets=new int[2];
        final long[] bytes=new long[2];
        final double[] full={Double.NaN,Double.NaN};
        int windowMs;
        /** Downlink packets lost before PDCP and received, since the call began. */
        long lost,received;
    }
    private static final class Sample { int clock;long cell;final long[] v=new long[5]; }
    private final Voice[] voice=new Voice[2];
    private final java.util.List<ArrayDeque<Sample>> window=java.util.Arrays.asList(new ArrayDeque<>(),new ArrayDeque<>());
    private final StringBuilder pending=new StringBuilder();

    Voice voice(int slot,long now) { Voice v=voice[slot];return v==null||now<v.at||now-v.at>FRESH_MS?null:v; }

    private static int u8(byte[] f,int o) { return f[o]&255; }
    private static int u16(byte[] f,int o) { return u8(f,o)|u8(f,o+1)<<8; }
    private static long u32(byte[] f,int o) { return (u16(f,o)|(long)u16(f,o+2)<<16)&0xffffffffL; }

    void accept(int slot,byte[] f,int earfcn,int pci,long now) {
        ArrayDeque<Sample> q=window.get(slot);
        int rb=(int)Math.min(u32(f,1836),255)+2;
        if(rb>9||u16(f,3688)>1023||u8(f,3690)>9) { voice[slot]=null;q.clear();return; }
        int ul=1880+68*rb,dl=2560+68*rb;
        if(u8(f,ul)!=u8(f,dl))return;
        Voice v=voice[slot];
        if(v==null||v.rb!=u8(f,dl)||now-v.at>FRESH_MS) { v=voice[slot]=new Voice();v.rb=u8(f,dl);q.clear(); }
        Sample s=new Sample(),last=q.peekLast();
        s.clock=u16(f,3688)*10+u8(f,3690);s.cell=earfcn*1000L+pci;
        s.v[0]=u32(f,dl+44);s.v[1]=u32(f,dl+4);s.v[2]=u32(f,ul+28);s.v[3]=u32(f,ul+4);s.v[4]=u32(f,dl+24);
        // The frame number starts anew on another cell, the counters on another connection.
        boolean same=last!=null&&last.cell==s.cell&&now-v.at<5000;
        if(same)for(int i=0;i<5;i++)same&=s.v[i]>=last.v[i];
        v.at=now;
        if(!same) { q.clear();q.add(s);return; }
        int ms=ms(last,s);
        for(int way=0;way<2;way++) {
            long n=s.v[2*way]-last.v[2*way],b=s.v[2*way+1]-last.v[2*way+1];
            if(ms>=200&&n*20>=ms-20&&n>0)v.full[way]=(double)b/n;
        }
        v.received+=s.v[0]-last.v[0];v.lost+=s.v[4]-last.v[4];
        q.add(s);
        while(q.size()>2&&ms(q.peekFirst(),s)>WINDOW_MS)q.removeFirst();
        Sample first=q.peekFirst();
        v.windowMs=ms(first,s);
        for(int way=0;way<2;way++) { v.packets[way]=(int)(s.v[2*way]-first.v[2*way]);v.bytes[way]=s.v[2*way+1]-first.v[2*way+1]; }
        pending.append("{\"source\":\"%SRC%.lte_voice_pdcp\",\"sim\":").append(slot+1).append(",\"elapsedMs\":").append(now)
            .append(",\"rb\":\"DRB").append(v.rb).append("\",\"ms\":").append(ms)
            .append(",\"dlPackets\":").append(s.v[0]-last.v[0]).append(",\"dlBytes\":").append(s.v[1]-last.v[1])
            .append(",\"ulPackets\":").append(s.v[2]-last.v[2]).append(",\"ulBytes\":").append(s.v[3]-last.v[3])
            .append(",\"dlLost\":").append(s.v[4]-last.v[4]).append("}\n");
    }
    /** Frame numbers wrap in 10.24 s; the window is far shorter. */
    private static int ms(Sample a,Sample b) { return (b.clock-a.clock+10240)%10240; }

    /** Bytes of the codec frame in RTP: "AMR/12.20", "AMR-WB/12.65"; −1 for another codec. RFC 4867: 4 bits of CMR and
     *  6 of the table of contents, or whole octets of each. */
    static int frame(String codec,boolean octets) {
        if(codec==null)return -1;
        int slash=codec.indexOf('/');
        if(slash<0)return -1;
        String name=codec.substring(0,slash);
        String[] rates=name.equals("AMR")?AMR_RATES:name.equals("AMR-WB")?EmGsmScan.WB:new String[0];
        for(int i=0;i<rates.length;i++)if(codec.substring(slash+1).equals(rates[i])) {
            int bits=(name.equals("AMR")?AMR:WB)[i];
            return octets?2+(bits+7)/8:(10+bits+7)/8;
        }
        return -1;
    }
    private static final String[] AMR_RATES={"4.75","5.15","5.90","6.70","7.40","7.95","10.20","12.20"};

    /** Compressed header, percent of the IP/UDP/RTP one (40 bytes in IPv4, 60 in IPv6); NaN when not known. */
    static double rohc(Voice v,int way,int frame,int header) {
        double over=v.full[way]-v.snBytes-frame;
        return frame<=0||header<=0||!(over>=0)||over>header+2?Double.NaN:100*over/header;
    }
    /** Rate of the RTP stream, headers of RTP counted and those below not. */
    static double kbps(Voice v,int way,int frame) {
        if(v.windowMs<400||frame<=0)return Double.NaN;
        if(v.packets[way]==0)return 0;
        // Without a pause every packet is a speech frame; in a pause short SID frames are told by the bytes.
        if(v.packets[way]*20>=v.windowMs-40)return v.packets[way]*(frame+12)*8.0/v.windowMs;
        double below=v.full[way]-frame;
        if(!(below>=v.snBytes))return Double.NaN;
        return Math.max(0,(v.bytes[way]+v.packets[way]*(12-below))*8/v.windowMs);
    }

    void flush(Writer out,String prefix) throws IOException {
        if(pending.length()==0)return;
        out.write(pending.toString().replace("%SRC%",prefix));pending.setLength(0);
    }
}
