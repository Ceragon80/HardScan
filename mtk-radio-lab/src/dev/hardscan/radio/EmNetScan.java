package dev.hardscan.radio;

import java.io.IOException;
import java.io.Writer;

/**
 * Network frames of the modem's engineering mode (EM), sent when something changes; offsets from the layout of the
 * phone's own firmware. 16529 (network selection) and 16806 (IMS information) are checked against the Tracking Area
 * Update Accept of both SIMs: the equivalent networks and the network features agree. 16672 (success of the RRC
 * procedures) repeats the ICD record 0x7626 number for number and also comes where that one does not.
 */
final class EmNetScan {
    private static final int PLMN=16529,PROCEDURE=16672,IMS=16806;
    /** Id, length, group word at 56. */
    private static final int[][] FRAMES={{PLMN,192,54},{PROCEDURE,92,225},{IMS,80,603}};

    /** One SIM's view; a list is empty when the modem has none, null before the first frame. */
    static final class Net {
        String home,registered,equivalent,forbidden;
        /** Voice over LTE and emergency calls over LTE in the registered network; null out of LTE or unregistered. */
        Boolean voice,emergency;
        Net copy() {
            Net n=new Net();
            n.home=home;n.registered=registered;n.equivalent=equivalent;n.forbidden=forbidden;n.voice=voice;n.emergency=emergency;
            return n;
        }
    }
    private final Net[] net={new Net(),new Net()};
    synchronized Net net(int slot) { return net[slot].copy(); }

    private final IcdNative counters;
    private final byte[] frame=new byte[192];
    private int pos,length;
    private final String[] last=new String[4];
    private final StringBuilder pending=new StringBuilder();

    EmNetScan(IcdNative counters) { this.counters=counters; }
    void breakFrame() { pos=0; }

    void accept(int c,long now) {
        if(pos==0&&c!=0x13)return;
        if(pos==1) { length=c;if(c!=192&&c!=92&&c!=80) { frame[pos++]=(byte)c;resync(now);return; } }
        if((pos==2||pos==3)&&c!=0) { frame[pos++]=(byte)c;resync(now);return; }
        frame[pos++]=(byte)c;
        if(pos==32) {
            boolean known=false;
            for(int[] f:FRAMES)known|=f[0]==u32(20)&&f[1]==length;
            if(!known||u32(16)!=101||u32(24)!=length-52||u32(28)!=0) { resync(now);return; }
        }
        if(pos<32||pos!=length)return;
        pos=0;
        int id=u32(20),module=u32(8);
        for(int[] f:FRAMES)if(f[0]==id&&f[2]!=u32(56))return;
        if(id==PROCEDURE) {
            // 722/723 the idle and 726/727 the connected part of RRC, SIM1/SIM2.
            if(module!=722&&module!=723&&module!=726&&module!=727)return;
            counters.mobility(module&1,u8(60),u8(61),u32(64),u32(68),now);
        } else if(id==PLMN) { if(module==295||module==296)networks(module-295,now); }
        else if(module==747||module==748)ims(module-747,now);
    }
    /** The true head may begin inside a false one: the bytes after it are read again. */
    private void resync(long now) {
        byte[] rest=java.util.Arrays.copyOfRange(frame,1,pos);
        pos=0;
        for(byte b:rest)accept(b&255,now);
    }

    private void networks(int slot,long now) {
        String registered=list(63,1),equivalent=list(69,5),forbidden=list(99,4),home=list(172,1);
        if(registered==null||equivalent==null||forbidden==null||home==null)return;
        synchronized(this) { Net n=net[slot];n.registered=registered;n.equivalent=equivalent;n.forbidden=forbidden;n.home=home; }
        String t="\"home\":\""+home+"\",\"registered\":\""+registered+"\",\"equivalent\":\""+equivalent+"\",\"forbidden\":\""+forbidden+"\"";
        journal(slot,"em_networks",slot,t,now);
    }
    /** Six digits a network, 15 = no digit; null when a byte is not a digit at all. */
    private String list(int at,int n) {
        StringBuilder t=new StringBuilder();
        for(int i=0;i<n;i++) {
            int o=at+6*i;
            boolean zero=true;
            for(int k=0;k<6;k++) { int d=u8(o+k);if(d>9&&d!=15)return null;zero&=d==0; }
            if(zero||u8(o)==15)continue;
            for(int k=0;k<5;k++)if(u8(o+k)>9)return null;
            if(t.length()>0)t.append(", ");
            for(int k=0;k<6;k++) { if(k==3)t.append(' ');if(u8(o+k)<=9)t.append(u8(o+k)); }
        }
        return t.toString();
    }
    /** Does the network of this SIM let it speak over LTE? null = not told. */
    synchronized Boolean voice(int slot) { return net[slot].voice; }
    private void ims(int slot,long now) {
        int voice=u8(66),emergency=u8(69),state=u8(70),rat=u8(71);
        if(voice>1||emergency>1)return;
        // Registered at home or in roaming; 3 and 4 were seen on LTE only, 0 on 2G.
        boolean lte=(state==1||state==5)&&(rat==3||rat==4);
        synchronized(this) { net[slot].voice=lte?voice==1:null;net[slot].emergency=lte?emergency==1:null; }
        journal(2+slot,"em_ims_network",slot,"\"psState\":"+state+",\"psRat\":"+rat+",\"imsVoPs\":"+voice+",\"emergencyBearer\":"+emergency,now);
    }
    private void journal(int key,String source,int slot,String text,long now) {
        if(text.equals(last[key]))return;
        last[key]=text;
        pending.append("{\"source\":\"%SRC%.").append(source).append("\",\"sim\":").append(slot+1).append(",\"elapsedMs\":").append(now)
            .append(',').append(text).append("}\n");
    }
    void flush(Writer output,String source) throws IOException {
        if(pending.length()==0)return;
        output.write(pending.toString().replace("%SRC%",source));
        pending.setLength(0);
    }
    private int u8(int o) { return frame[o]&255; }
    private int u32(int o) { return u8(o)|u8(o+1)<<8|u8(o+2)<<16|u8(o+3)<<24; }
}
