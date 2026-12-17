package dev.hardscan.radio;

import android.content.*;
import android.net.Uri;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPOutputStream;

public final class ManualExportTest {
    static void check(boolean value){if(!value)throw new AssertionError();}
    static void rejected(ManualExport export,File dir) throws Exception {
        try {export.validate(dir);throw new AssertionError();}catch(IOException expected){}
    }
    static void intent(File[] files){
        Intent i=ReportProvider.intent(files);
        check(i.getFlags()==Intent.FLAG_GRANT_READ_URI_PERMISSION);
        boolean both=files.length==2;
        check((both?Intent.ACTION_SEND_MULTIPLE:Intent.ACTION_SEND).equals(i.getAction()));
        List<Uri> uris=both?i.getParcelableArrayListExtra(Intent.EXTRA_STREAM):
                Collections.singletonList(i.getParcelableExtra(Intent.EXTRA_STREAM));
        check(uris.size()==files.length && i.getClipData().getItemCount()==files.length);
        for(int k=0;k<uris.size();k++){
            Uri u=uris.get(k);
            check(u.equals(i.getClipData().getItemAt(k).getUri()));
            check(u.getScheme().equals("content") && ReportProvider.AUTH.equals(u.getAuthority()));
            check(u.getPathSegments().size()==2 && files[k].getName().equals(u.getLastPathSegment()));
            check(ManualExport.permitted(u.getPathSegments().get(0),u.getLastPathSegment()));
        }
    }
    public static void main(String[] args)throws Exception{
        File home=Files.createTempDirectory("manual-radio").toFile();
        File log=CloudTest.log(home,15,CloudTest.ROW);
        File raw=RawTee.forLog(log);
        File root=new File(home,"manual-reports");
        try {
            rejected(new ManualExport(log,true,false),home);
            CloudTest.log(home,15,CloudTest.ROW+CloudTest.END);
            File other=CloudTest.log(home,16,CloudTest.ROW+CloudTest.END);
            Files.write(RawTee.forLog(other).toPath(),new byte[]{1,2,3});
            rejected(new ManualExport(log,false,true),home);
            rejected(new ManualExport(other,true,true),home);
            try(GZIPOutputStream gz=new GZIPOutputStream(new FileOutputStream(raw))){
                gz.write("SYNTHETIC".getBytes("UTF-8"));
            }
            for(int mask=0;mask<4;mask++){
                boolean original=(mask&1)!=0, binary=(mask&2)!=0;
                ManualExport pick=new ManualExport(log,original,binary);
                File[] result=pick.prepare(home,home);
                check(result.length==(mask==3?2:1));
                if(mask==0)check(!new String(Files.readAllBytes(result[0].toPath()),"UTF-8").contains("PRIVATE"));
                if(original)check(result[0].getName().equals(log.getName()) &&
                        UploadQueue.hash(result[0]).equals(UploadQueue.hash(log)));
                if(binary)check(result[result.length-1].getName().equals(raw.getName()) &&
                        UploadQueue.hash(result[result.length-1]).equals(UploadQueue.hash(raw)));
                String id=result[0].getParentFile().getName();
                check(!ManualExport.permitted(id,"../live-15.jsonl"));
                check(!ManualExport.permitted(id,"track.kml"));
                check(!ManualExport.permitted("../",log.getName()));
                if(args.length>0)intent(result);
                ManualExport.discard(result[0].getParentFile());
            }
            UploadQueue q=new UploadQueue(home);
            try {q.enqueue(log,"dest","original",true);throw new AssertionError();}
            catch(UploadQueue.Permanent expected){}
            for(String kind:new ManualExport(log,true,true).kinds())q.enqueue(log,"dest",kind,false);
            check(q.files().length==2);
            for(File f:q.files()){
                CloudTest.Fake api=new CloudTest.Fake();
                check(!UploadQueue.load(f).getBoolean("auto"));
                q.transfer(f,api);
                String kind=UploadQueue.load(f).getString("kind");
                check(api.stored.getString("sha256Checksum").equals(UploadQueue.hash(kind.equals("raw")?raw:log)));
            }
            System.out.println("PASS 4 choices, exact pairing, incomplete/wrong session, invalid gzip, URI paths, manual queue"+(args.length>0?", Android Intent + ClipData":""));
        } finally {
            if(root.isDirectory())for(File f:root.listFiles())ManualExport.discard(f);
            for(File f:home.listFiles()) if(f.isDirectory())ManualExport.discard(f);else f.delete();
            home.delete();
        }
    }
}
