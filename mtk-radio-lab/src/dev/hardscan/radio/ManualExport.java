package dev.hardscan.radio;

import java.io.*;
import java.nio.file.Files;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

/** A one-shot selection, independent of automatic upload preferences. */
final class ManualExport {
    final File log;
    final boolean original, raw;
    ManualExport(File log,boolean original,boolean raw) {
        this.log=log;this.original=original;this.raw=raw;
    }
    String[] kinds() {
        if(original && raw)return new String[]{"original","raw"};
        return new String[]{original?"original":raw?"raw":"lte"};
    }
    String description() {
        if(!original && !raw)return "Очищенный LTE-отчёт";
        return (original?log.getName():"")+(original && raw?"\n":"")+
               (raw?RawTee.forLog(log).getName():"");
    }
    static void gzip(File data) throws IOException {
        try(InputStream in=new GZIPInputStream(new FileInputStream(data))) {
            byte[] b=new byte[65536]; long total=0;
            for(int n;(n=in.read(b))!=-1;) if((total+=n)>300L*1024*1024)throw new IOException();
            if(total==0)throw new IOException();
        }
    }
    void validate(File home) throws Exception {
        if(!home.getCanonicalFile().equals(log.getCanonicalFile().getParentFile())
           || Files.isSymbolicLink(log.toPath())) throw new IOException();
        UploadQueue.closed(log);
        if(raw) {
            File f=RawTee.forLog(log);
            if(!f.isFile() || Files.isSymbolicLink(f.toPath()))throw new IOException();
            gzip(f);
        }
    }
    static boolean permitted(String id,String name) {
        return id!=null && id.matches("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")
            && name!=null && (name.equals("RadioLab2-"+id+".jsonl")
            || name.matches("live-[0-9]+\\.jsonl|raw-[0-9]+\\.bin\\.gz"));
    }
    static void discard(File dir) {
        File[] files=dir.listFiles();
        if(files!=null)for(File f:files)f.delete();
        dir.delete();
    }
    File[] prepare(File home,File cache) throws Exception {
        validate(home);
        File root=new File(cache,"manual-reports");
        File[] old=root.listFiles();
        if(old!=null)for(File dir:old)
            if(System.currentTimeMillis()-dir.lastModified()>86400000L)discard(dir);
        String id=UUID.randomUUID().toString();
        File dir=new File(root,id);
        if(!dir.mkdirs())throw new IOException();
        try {
            String[] types=kinds();
            File[] result=new File[types.length];
            for(int i=0;i<types.length;i++) {
                if("lte".equals(types[i])) {
                    result[i]=new File(dir,"RadioLab2-"+id+".jsonl");
                    LteReport.write(log,result[i]);
                } else {
                    File f="raw".equals(types[i])?RawTee.forLog(log):log;
                    result[i]=new File(dir,f.getName());
                    Files.copy(f.toPath(),result[i].toPath());
                    if(result[i].length()!=f.length())throw new IOException();
                }
            }
            return result;
        } catch(Exception e){discard(dir);throw e;}
    }
}
