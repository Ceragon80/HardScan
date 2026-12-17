package dev.hardscan.radio;

import android.accounts.Account;
import android.app.job.*;
import android.content.*;
import com.google.android.gms.auth.api.identity.*;
import com.google.android.gms.common.api.Scope;
import com.google.android.gms.tasks.Tasks;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.*;

public final class CloudJob extends JobService {
    static final int ID=16503;
    static final String SCOPE="https://www.googleapis.com/auth/drive.file";
    static final AtomicInteger recording=new AtomicInteger();
    static final Object LOCK=new Object();
    static SharedPreferences prefs(Context c){return c.getSharedPreferences("cloud165",0);}
    static AuthorizationRequest request(String name) {
        return AuthorizationRequest.builder().setAccount(new Account(name,"com.google"))
                .setRequestedScopes(Collections.singletonList(new Scope(SCOPE))).build();
    }
    static void status(Context c,String s){prefs(c).edit().putString("status",s).apply();}
    static void schedule(Context c) {
        JobScheduler js=c.getSystemService(JobScheduler.class);
        if(js.getPendingJob(ID)!=null) return;
        JobInfo job=new JobInfo.Builder(ID,new ComponentName(c,CloudJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                .setBackoffCriteria(30000,JobInfo.BACKOFF_POLICY_EXPONENTIAL).build();
        if(js.schedule(job)!=JobScheduler.RESULT_SUCCESS) status(c,"Ошибка планировщика");
    }
    static boolean enabled(SharedPreferences p,String kind,boolean auto,String folder) {
        return (!auto || p.getBoolean("auto",false)) && p.getString("folder","").equals(folder)
                && !folder.isEmpty() && (!auto || "lte".equals(kind) || p.getBoolean(kind,false));
    }
    static void manual(Context c,ManualExport pick) throws Exception {
        SharedPreferences p=prefs(c);
        String folder=p.getString("folder","");
        if(folder.isEmpty())throw new IOException();
        UploadQueue q=new UploadQueue(c.getFilesDir());
        boolean failed=false;
        synchronized(LOCK) {
            if(recording.get()!=0 || !folder.equals(p.getString("folder","")))throw new IOException();
            synchronized(UploadQueue.class) { for(String kind:pick.kinds()) {
                try {q.enqueue(pick.log,folder,kind,false);}
                catch(Exception e){failed=true;}
            }}
        }
        status(c,failed?"Ошибка подготовки одного или нескольких файлов. Проверьте очередь.":UploadQueue.WAIT);
        schedule(c);
    }
    static void enqueue(Context c,File log,boolean auto) {
        if(!auto)return; // Manual sends require an explicit ManualExport selection.
        SharedPreferences p=prefs(c);
        String folder=p.getString("folder","");
        if(folder.isEmpty() || (auto && !p.getBoolean("auto",false))) return;
        UploadQueue q=new UploadQueue(c.getFilesDir());
        boolean error=false;
        synchronized(LOCK) {
            synchronized(UploadQueue.class) { for(String k:new String[]{"lte","live","raw"}) if(enabled(p,k,auto,folder)) {
                try { q.enqueue(log,folder,k,auto); }
                catch(Exception e) {error=true;}
            }}
        }
        status(c,error?"Ошибка подготовки одного из файлов":UploadQueue.WAIT);
        schedule(c);
    }
    static void retry(Context c) {
        new Thread(()->{
            synchronized(LOCK) {
                synchronized(UploadQueue.class) { for(File file:new UploadQueue(c.getFilesDir()).files()) try {
                    JSONObject t=UploadQueue.load(file);
                    if(!UploadQueue.OK.equals(t.getString("state")) &&
                            enabled(prefs(c),t.getString("kind"),t.getBoolean("auto"),t.getString("folder")))
                        UploadQueue.save(file,t.put("state",UploadQueue.WAIT));
                } catch(Exception e){status(c,UploadQueue.ERROR);}}
            }
            schedule(c);
        },"Drive retry").start();
    }
    static String summary(Context c) {
        StringBuilder b=new StringBuilder(prefs(c).getString("status",""));
        File[] files=new UploadQueue(c.getFilesDir()).files();
        for(int i=files.length-1;i>=0 && i>=files.length-9;i--) try {
            JSONObject t=UploadQueue.load(files[i]);
            b.append("\n").append(t.getString("base")).append(" · ").append(t.getString("kind").replace("original","исходный JSONL"))
             .append(" · ").append(t.getString("state"));
        } catch(Exception e){b.append("\nОшибка очереди");}
        return b.toString();
    }
    volatile JobParameters running;
    public boolean onStartJob(JobParameters params) {
        running=params;
        new Thread(()->{
            boolean again;
            synchronized(LOCK) {again=drain(params);}
            if(running==params) jobFinished(params,again);
        },"Drive upload").start();
        return true;
    }
    public boolean onStopJob(JobParameters params){if(running==params)running=null;return true;}

    private boolean drain(JobParameters params) {
        SharedPreferences p=prefs(this);
        UploadQueue q=new UploadQueue(getFilesDir());
        boolean again=false;
        for(File file:q.files()) {
            if(running!=params || recording.get()!=0) return true;
            if(!UploadQueue.claim(file))continue;
            try {
                JSONObject t=UploadQueue.load(file);
                if(!UploadQueue.WAIT.equals(t.getString("state"))) continue;
                String kind=t.getString("kind"), folder=t.getString("folder"), name=p.getString("account","");
                boolean auto=t.getBoolean("auto");
                if(!enabled(p,kind,auto,folder)) continue;
                AuthorizationResult grant;
                try {
                    grant=Tasks.await(Identity.getAuthorizationClient(getApplicationContext()).authorize(request(name)),30,TimeUnit.SECONDS);
                } catch(ExecutionException e) {
                    if(e.getCause() instanceof com.google.android.gms.common.api.ApiException &&
                       ((com.google.android.gms.common.api.ApiException)e.getCause()).getStatusCode()==7)
                        throw new IOException();
                    throw new UploadQueue.Login();
                }
                if(grant.hasResolution() || grant.getAccessToken()==null) throw new UploadQueue.Login();
                q.transfer(file,new DriveRest(grant.getAccessToken(),()->{
                    if(recording.get()!=0 || running!=params || !enabled(p,kind,auto,folder)
                       || !name.equals(p.getString("account",""))) throw new IOException();
                }));
                status(this,UploadQueue.load(file).getString("state"));
            } catch(UploadQueue.Login e) {
                try {UploadQueue.save(file,UploadQueue.load(file).put("state",UploadQueue.LOGIN));}
                catch(Exception ignored){}
                status(this,UploadQueue.LOGIN);
            } catch(IOException | TimeoutException e) {
                status(this,"В очереди · повтор при доступной сети"); again=true;
            } catch(Exception e) {
                try {UploadQueue.save(file,UploadQueue.load(file).put("state",UploadQueue.ERROR));}
                catch(Exception ignored){}
                status(this,UploadQueue.ERROR);
            } finally {UploadQueue.release(file);}
        }
        return again;
    }
}
