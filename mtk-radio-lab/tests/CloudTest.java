package dev.hardscan.radio;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.json.*;

/** Offline only. No account, connection, real captures or Android runtime. */
public class CloudTest {
    static void check(boolean b){if(!b) throw new AssertionError();}
    static class Fake extends DriveRest {
        int ids, creates, puts, probes;
        boolean login, fail, lost, expired;
        String id;
        ByteArrayOutputStream received=new ByteArrayOutputStream();
        JSONObject stored;
        Fake(){super("",()->{});}
        @Override Reply request(String method,String url,byte[] b,String range,long size) throws Exception {
            if(login) throw new UploadQueue.Login();
            Reply r=new Reply(); r.code=200;
            if(url.contains("generateIds")) {
                id="obj"+(++ids); r.body.put("ids",new JSONArray().put(id));
            } else if(method.equals("GET")){
                if(stored==null || !url.contains("/"+stored.getString("id")+"?")) r.code=404;
                else r.body=stored;
            } else if(method.equals("POST")){
                check(id.equals(new JSONObject(new String(b,"UTF-8")).getString("id")));
                creates++;received.reset();r.location=UP+"&upload_id=synthetic";
            } else if(b.length==0) {
                probes++;
                if(expired) {r.code=404; expired=false;}
                else {r.code=308; r.range="bytes=0-"+(received.size()-1);}
            } else {
                check(range.startsWith("bytes "+received.size()+"-"));
                puts++; received.write(b);
                if(received.size()==Long.parseLong(range.split("/")[1])) {
                    byte[] sha=java.security.MessageDigest.getInstance("SHA-256").digest(received.toByteArray());
                    StringBuilder s=new StringBuilder();
                    for(byte v:sha)s.append(String.format(Locale.ROOT,"%02x",v&255));
                    stored=new JSONObject().put("id",id).put("parents",new JSONArray().put("dest"))
                            .put("size",received.size()).put("sha256Checksum",s.toString());
                    if(lost){lost=false;throw new IOException();}
                } else {
                    check(b.length%262144==0);
                    if(fail){fail=false;throw new IOException();}
                    r.code=308;r.range="bytes=0-"+(received.size()-1);
                }
            }
            return r;
        }
    }
    static final String ROW="{\"source\":\"mtk.live.lte_cell_identity\",\"sim\":1,\"earfcn\":3250,\"apn\":\"PRIVATE\"}\n";
    static final String END="{\"source\":\"mtk.session\",\"timeMs\":123,\"result\":\"PRIVATE\"}\n";
    static File log(File dir,int n,String body) throws Exception {
        File f=new File(dir,"live-"+n+".jsonl"); Files.write(f.toPath(),body.getBytes("UTF-8"));return f;
    }
    static void interrupted(UploadQueue q,File f,Fake api) throws Exception {
        try {q.transfer(f,api);throw new AssertionError();}catch(IOException expected){}
    }
    public static void main(String[] args) throws Exception {
        File dir=Files.createTempDirectory("radio-cloud").toFile();
        UploadQueue q=new UploadQueue(dir);
        try {
            try {q.enqueue(log(dir,1,ROW),"dest","lte",true);throw new AssertionError();}
            catch(UploadQueue.Permanent expected){}
            check(q.files().length==0);
            File first=log(dir,1,ROW+END);
            q.enqueue(first,"dest","lte",true);q.enqueue(first,"dest","lte",true);
            check(q.files().length==1);
            File f=q.files()[0];
            Fake api=new Fake();api.login=true;interrupted(q,f,api);
            check(UploadQueue.LOGIN.equals(UploadQueue.load(f).getString("state")));
            q.enqueue(first,"dest","lte",false);api.login=false;
            api.lost=true;interrupted(q,f,api);
            new UploadQueue(dir).transfer(f,api);
            check(api.ids==1 && api.creates==1 && api.puts==1);
            check(UploadQueue.OK.equals(UploadQueue.load(f).getString("state")));
            check(!api.received.toString("UTF-8").contains("PRIVATE"));
            q.enqueue(first,"dest","lte",false);q.transfer(f,api);check(api.ids==1);
            Files.delete(first.toPath());
            first=log(dir,1,ROW.replace("3250","1425")+END);
            q.enqueue(first,"dest","lte",false);q.transfer(f,api);check(api.ids==2);
            check(api.received.toString("UTF-8").contains("1425"));
            File second=log(dir,2,ROW+"{\"source\":\"android.live.gps\",\"lat\":42}\n"+END);
            q.enqueue(second,"dest","live",false);
            q.transfer(q.files()[1],api);
            String text=api.received.toString("UTF-8");
            check(!text.contains("PRIVATE") && !text.contains("gps") && text.contains("mtk.session"));
            for(int n=3;n<=4;n++) {
                File log=log(dir,n,ROW+END), raw=RawTee.forLog(log);
                byte[] noise=new byte[2200000];new Random(n).nextBytes(noise);
                try(GZIPOutputStream gz=new GZIPOutputStream(new FileOutputStream(raw))){gz.write(noise);}
                String hash=UploadQueue.hash(raw);
                q.enqueue(log,"dest","raw",true);Files.delete(raw.toPath());
                File job=q.files()[n-1];Fake cloud=new Fake();cloud.fail=true;
                interrupted(q,job,cloud);
                check(cloud.received.size()==DriveRest.CHUNK);
                cloud.expired=n==4;
                new UploadQueue(dir).transfer(job,cloud);
                check(cloud.probes==1 && cloud.ids==1 && cloud.creates==(n==4?2:1));
                check(cloud.stored.getString("sha256Checksum").equals(hash));
                check(!UploadQueue.payload(job).exists());
            }
            File bad=log(dir,5,ROW+END);
            Files.write(RawTee.forLog(bad).toPath(),new byte[]{1,2,3});
            q.enqueue(bad,"dest","raw",true);q.transfer(q.files()[4],api);
            check(UploadQueue.ERROR.equals(UploadQueue.load(q.files()[4]).getString("state")));
            // The worker may already have enumerated a ticket when the user taps ×.
            File active=q.files()[4];
            UploadQueue.save(active,UploadQueue.load(active).put("state",UploadQueue.WAIT));
            File sixth=log(dir,6,ROW+END);
            q.enqueue(sixth,"dest","lte",true);
            UploadQueue.Row stale=q.rows().get(0);
            check(q.cancel(Collections.singletonList(stale)).removed==1);
            check(!UploadQueue.claim(stale.file) && !UploadQueue.payload(stale.file).exists() && sixth.isFile());
            q.enqueue(sixth,"dest","lte",true);
            check(q.cancel(Collections.singletonList(stale)).removed==0);
            File seventh=log(dir,7,ROW+END);
            q.enqueue(seventh,"dest","lte",true);
            File login=q.files()[6];
            UploadQueue.save(login,UploadQueue.load(login).put("state",UploadQueue.LOGIN));
            java.util.List<UploadQueue.Row> batch=q.rows();
            check(UploadQueue.claim(active));
            try {
                check(!q.rows().get(2).pending);
                File next=log(dir,8,ROW+END);
                q.enqueue(next,"dest","lte",true);
                UploadQueue.Result result=q.cancel(batch);
                check(result.removed==2 && result.errors==0 && active.exists());
                check(q.files().length==6 && q.rows().get(0).label.contains("live-8."));
                check(sixth.exists() && seventh.exists() && !login.exists());
                check(UploadQueue.OK.equals(UploadQueue.load(q.files()[0]).getString("state")));
            } finally {UploadQueue.release(active);}
            check(q.cancel(Collections.singletonList(q.rows().get(1))).removed==1);
            check(RawTee.forLog(bad).isFile());
            System.out.println("PASS queue cancel: single, stale ID, batch, in-flight, completed, originals and new job");
            try{DriveRest.endpoint("https://example.org/upload/drive/v3/files");throw new AssertionError();}
            catch(UploadQueue.Permanent expected){}
            System.out.println("PASS closed-only, dedup/change, login, lost response, GPS exclusion, raw retention, 308 resume, expiry, CRC/error, host check");
        } finally {
            for(File f:q.dir.listFiles()) Files.delete(f.toPath());
            for(File f:dir.listFiles()) Files.delete(f.toPath());
            Files.delete(dir.toPath());
        }
    }
}
