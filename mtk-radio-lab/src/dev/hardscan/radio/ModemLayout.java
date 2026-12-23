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
 * u32 length, name[32]; with u32 0x58891689 at 48 also the header size at 52.
 */
final class ModemLayout {
    static final String NAME="md1_mdmlayout";
    private static final int MAGIC=0x58881688, EXTENDED=0x58891689, HEADER=512;

    private ModemLayout() {}

    /**
     * Copies the first image whose name contains the given one; false when the stream ends without it. The next header
     * is searched for, not computed: padding between images differs between builds. seen gets every name and length.
     */
    static boolean extract(InputStream source,String name,OutputStream out,StringBuilder seen) throws IOException {
        BufferedInputStream in=new BufferedInputStream(source,1<<20);
        byte[] head=new byte[HEADER];
        long at=0;
        int last=0,c;
        while((c=in.read())>=0) {
            at++;
            last=last>>>8|c<<24;
            if(last!=MAGIC||at<4)continue;
            in.mark(HEADER);
            int size=HEADER,n=0;
            boolean whole=fill(in,head,HEADER-4);
            in.reset();
            if(!whole)continue;
            if(u32(head,44)==EXTENDED)size=u32(head,48);
            while(n<32&&head[4+n]>32&&head[4+n]<127)n++;
            // The magic number may also occur inside data.
            if(n==0||n<32&&head[4+n]!=0||size<80||size>4096)continue;
            long length=u32(head,0)&0xffffffffL;
            String found=new String(head,4,n,"ISO-8859-1");
            seen.append(at-4).append(' ').append(found).append(' ').append(length).append('\n');
            skip(in,size-4);
            if(found.contains(name)&&length>0) {
                byte[] block=new byte[65536];
                for(long left=length;left>0;) {
                    int k=in.read(block,0,(int)Math.min(left,block.length));
                    if(k<0)throw new IOException("раздел модема оборвался");
                    out.write(block,0,k);left-=k;
                }
                return true;
            }
            skip(in,length);
            at+=size-4+length;last=0;
        }
        seen.append("прочитано байт: ").append(at).append('\n');
        return false;
    }

    /** The partition is md1img on most phones, modem on the P34 of the owner. */
    static final String PARTITION="s=$(getprop ro.boot.slot_suffix); f=; for d in /dev/block/by-name /dev/block/bootdevice/by-name "
        +"/dev/block/platform/bootdevice/by-name /dev/block/mapper; do for n in md1img$s modem$s md1img modem; do "
        +"[ -z \"$f\" ] && [ -e $d/$n ] && f=$d/$n; done; done; ";
    /** Where the system's own modem tools leave a copy of the table. */
    private static final String COPIES="timeout 25 find /data/md_mon /data/mdlog /data/debuglogger /data/vendor /data/local/tmp /vendor/etc /vendor/firmware "
        +"/system/etc /system_ext/etc /product/etc -type f \\( -iname '*mdm*layout*' -o -iname '*mdmlayout*' \\) 2>/dev/null";

    /** Saves the table, compressed, to Download; without it, a report of what was looked at. Needs root. */
    static String save(Context context) throws IOException {
        File file=new File(context.getCacheDir(),NAME+".txt.gz");
        StringBuilder seen=new StringBuilder();
        String stamp=NAME+"_"+System.currentTimeMillis();
        try {
            boolean found=false;
            try { found=copy(PARTITION+"exec cat \"$f\"",file,seen); } catch(IOException e) { seen.append("ошибка: ").append(e.getMessage()).append('\n'); }
            if(found)return store(file,stamp+".txt.gz","Раскладка кадров модема сохранена");
            String copies=ModemFilter.su(COPIES,30,4000).trim();
            for(String path:copies.split("\n"))if(path.startsWith("/")&&!path.contains("'")) {
                String target="/sdcard/Download/"+stamp+".txt.gz";
                if(ModemFilter.su("gzip -c '"+path+"' > "+target+" && [ -s "+target+" ] && echo saved",30,2000).contains("saved"))
                    return "Раскладка кадров модема сохранена: "+target.substring(8);
            }
            String report="## образы\n"+seen+"## копии\n"+copies+"\n"
                +ModemFilter.su("id; "+PARTITION+"echo \"slot=$s partition=$f\"; ls -lL \"$f\"; blockdev --getsize64 \"$f\"; "
                    +"dd if=\"$f\" bs=512 count=1 2>/dev/null | od -A d -t x1 | head -8; "
                    +"ls -l /dev/block/by-name | grep -i -e md1 -e modem; ls -l /dev/block/mapper | grep -i -e md1 -e modem; "
                    +"ls -la /data/md_mon /data/mdlog; ls /vendor/etc/mddb /vendor/firmware | grep -i -e md -e modem",20,20000);
            try(OutputStream out=new FileOutputStream(file)) { out.write(report.getBytes("UTF-8")); }
            return store(file,stamp+"_report.txt","Раскладка кадров модема не найдена. Пришлите отчёт");
        } finally { file.delete(); }
    }

    /** Prints the size and the path of the copy: the newest modem dictionary under the given directories. */
    static String dictionary(String dirs,String target) {
        return "f=$(find -L "+dirs+" -type f -name 'MDDB*.EDB' -exec ls -t {} + 2>/dev/null | head -n 1); [ -n \"$f\" ] || { echo none; exit 0; }; "
            +"echo \"from $f\"; gzip -c \"$f\" > '"+target+"' && gzip -t '"+target+"' && echo \"saved $(($(wc -c < '"+target+"')/1024))\"";
    }

    /** The modem's own dictionary of trace names and fields, left by the system's logger; copied, never changed. */
    static String saveDictionary() throws IOException {
        String name="MDDB_"+System.currentTimeMillis()+".EDB.gz";
        String said=ModemFilter.su(dictionary("/data/debuglogger /data/mdlog","/sdcard/Download/"+name),60,2000).trim();
        int at=said.lastIndexOf("saved ");
        if(at>=0)return "Словарь модема сохранён: Download/"+name+" · "+said.substring(at+6).trim()+" КБ";
        return said.endsWith("none")?"Словарь модема не найден в /data/debuglogger. Сделайте один замер и повторите.":"Не удалось сохранить словарь модема: "+said;
    }

    private static String store(File file,String name,String message) throws IOException {
        String said=ModemFilter.su("cp '"+file.getAbsolutePath()+"' /sdcard/Download/"+name+" && echo saved",20,2000);
        if(!said.contains("saved"))throw new IOException("не удалось сохранить: "+said.trim());
        return message+": Download/"+name+" · "+(file.length()+1023)/1024+" КБ";
    }

    private static boolean copy(String command,File file,StringBuilder seen) throws IOException {
        Process p=new ProcessBuilder("su","-c",command).start();
        java.util.concurrent.atomic.AtomicBoolean late=new java.util.concurrent.atomic.AtomicBoolean();
        Thread guard=new Thread(()->{
            // A read of a hung su cannot be interrupted; ending the process ends the read.
            try { TimeUnit.SECONDS.sleep(120);late.set(true);p.destroyForcibly(); } catch(InterruptedException ignored) {}
        });
        guard.start();
        try(InputStream in=p.getInputStream();OutputStream out=new GZIPOutputStream(new FileOutputStream(file),65536)) {
            return extract(in,NAME,out,seen);
        } finally {
            guard.interrupt();p.destroy();
            if(late.get())seen.append("чтение остановлено через 120 с\n");
        }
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
