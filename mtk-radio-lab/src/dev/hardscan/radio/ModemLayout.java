package dev.hardscan.radio;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;

/**
 * md1_mdmlayout, the modem's own table of its EM frames (message, field name, offset, size), read out of the modem
 * partition. The partition is only read. It holds images one after another, each behind a header: u32 0x58881688,
 * u32 length, name[32]; with u32 0x58891689 at 48 also the header size at 52 and the alignment of the data at 68.
 */
final class ModemLayout {
    static final String NAME="md1_mdmlayout";
    private static final int MAGIC=0x58881688, EXTENDED=0x58891689, HEADER=512, LIMIT=64<<20;

    private ModemLayout() {}

    /** Copies the named image to out; false when the partition ends without it. */
    static boolean extract(InputStream in,String name,OutputStream out) throws IOException {
        byte[] head=new byte[HEADER];
        for(int images=0;images<64;images++) {
            if(!fill(in,head,HEADER)||u32(head,0)!=MAGIC)return false;
            long length=u32(head,4)&0xffffffffL;
            int size=HEADER,align=16;
            if(u32(head,48)==EXTENDED) {
                size=u32(head,52);align=u32(head,68);
                if(size<HEADER||size>4096||align<1||align>65536)return false;
            }
            skip(in,size-HEADER);
            int n=0;
            while(n<32&&head[8+n]!=0)n++;
            if(name.equals(new String(head,8,n,"ISO-8859-1"))) {
                if(length==0||length>LIMIT)return false;
                byte[] block=new byte[65536];
                for(long left=length;left>0;) {
                    int k=in.read(block,0,(int)Math.min(left,block.length));
                    if(k<0)throw new IOException("раздел модема оборвался");
                    out.write(block,0,k);left-=k;
                }
                return true;
            }
            skip(in,(length+align-1)/align*align);
        }
        return false;
    }

    /** Saves the image, compressed, to Download; needs root. */
    static String save(Context context) throws IOException {
        File file=new File(context.getCacheDir(),NAME+".txt.gz");
        Process p=new ProcessBuilder("su","-c","s=$(getprop ro.boot.slot_suffix); f=/dev/block/by-name/md1img$s; "
            +"[ -e $f ] || f=/dev/block/by-name/md1img; exec cat $f 2>/dev/null").start();
        java.util.concurrent.atomic.AtomicBoolean done=new java.util.concurrent.atomic.AtomicBoolean();
        Thread guard=new Thread(()->{
            // A read of a hung su cannot be interrupted; ending the process ends the read.
            try { for(int i=0;i<60&&!done.get();i++)TimeUnit.SECONDS.sleep(1); } catch(InterruptedException ignored) {}
            if(!done.get())p.destroyForcibly();
        });
        guard.start();
        boolean found;
        try(InputStream in=new BufferedInputStream(p.getInputStream(),1<<20);
            OutputStream out=new GZIPOutputStream(new FileOutputStream(file),65536)) {
            found=extract(in,NAME,out);
        } finally { done.set(true);guard.interrupt();p.destroy(); }
        try {
            if(!found)return "Раскладка кадров модема не найдена: нет root или раздел устроен иначе.";
            String target="/sdcard/Download/"+NAME+"_"+System.currentTimeMillis()+".txt.gz";
            String said=ModemFilter.su("cp '"+file.getAbsolutePath()+"' "+target+" && echo saved",20,2000);
            if(!said.contains("saved"))throw new IOException(said.trim());
            return "Раскладка кадров модема сохранена: "+target.substring(8)+" · "+(file.length()+1023)/1024+" КБ";
        } finally { file.delete(); }
    }

    private static boolean fill(InputStream in,byte[] to,int n) throws IOException {
        for(int at=0;at<n;) { int k=in.read(to,at,n-at);if(k<0)return false;at+=k; }
        return true;
    }
    private static void skip(InputStream in,long n) throws IOException {
        while(n>0) {
            long k=in.skip(n);
            if(k<=0) { if(in.read()<0)return;k=1; }
            n-=k;
        }
    }
    private static int u32(byte[] b,int at) { return b[at]&255|(b[at+1]&255)<<8|(b[at+2]&255)<<16|(b[at+3]&255)<<24; }
}
