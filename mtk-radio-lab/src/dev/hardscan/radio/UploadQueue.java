package dev.hardscan.radio;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.json.*;

/** One private ticket per closed session, artifact and destination. No credentials. */
final class UploadQueue {
    static final String WAIT="в очереди", OK="загружено", LOGIN="нужен вход", ERROR="ошибка";
    static final class Login extends IOException {}
    static final class Permanent extends IOException {}
    interface Remote {
        String allocate() throws Exception;
        boolean confirmed(JSONObject ticket) throws Exception;
        void send(JSONObject ticket, File data, Save save) throws Exception;
    }
    interface Save { void now() throws Exception; }

    final File dir;
    UploadQueue(File home) {
        dir = new File(home,"cloud-v1");
        dir.mkdirs();
    }
    static String hash(File f) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        try(InputStream in = new FileInputStream(f)) {
            byte[] b = new byte[65536];
            for(int n; (n=in.read(b))!=-1;) d.update(b,0,n);
        }
        StringBuilder s = new StringBuilder();
        for(byte b:d.digest()) s.append(String.format(Locale.ROOT,"%02x",b&255));
        return s.toString();
    }
    static void save(File dest, JSONObject obj) throws Exception {
        File tmp = new File(dest.getPath()+".tmp");
        try(FileOutputStream out=new FileOutputStream(tmp)) {
            out.write(obj.toString().getBytes("UTF-8"));
            out.getFD().sync();
        }
        Files.move(tmp.toPath(),dest.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }
    static JSONObject load(File f) throws Exception {
        return new JSONObject(new String(Files.readAllBytes(f.toPath()),"UTF-8"));
    }
    File[] files() {
        File[] files=dir.listFiles((d,n)->n.endsWith(".ticket"));
        if(files==null) return new File[0];
        Arrays.sort(files);
        return files;
    }
    // The worker holds CloudJob.LOCK during network I/O. Only local operations
    // use this second monitor so another ticket can be removed during a transfer.
    private static File active;
    static synchronized boolean claim(File f) {
        if(active!=null || !f.isFile())return false;
        active=f;return true;
    }
    static synchronized void release(File f){if(f.equals(active))active=null;}
    static final class Row {
        final File file;
        final String id,label;
        final boolean pending;
        Row(File f,JSONObject t) {
            file=f;
            id=t.optString("ticketId","legacy");
            String state=t.optString("state","");
            boolean busy=f.equals(active);
            pending=!busy && (WAIT.equals(state)||LOGIN.equals(state)||ERROR.equals(state));
            label=t.optString("base")+" · "+t.optString("kind").replace("original","исходный JSONL")
                    +"\n"+(busy?"Выполняется · отмена недоступна":state);
        }
    }
    List<Row> rows() throws Exception {
        synchronized(UploadQueue.class) {
            List<Row> result=new ArrayList<>();
            for(File f:files())result.add(new Row(f,load(f)));
            Collections.reverse(result);
            return result;
        }
    }
    static final class Result {int removed,skipped,errors;}
    Result cancel(List<Row> selection) {
        Result result=new Result();
        synchronized(UploadQueue.class) {
            for(Row row:selection) {
                File f=row.file;
                if(!row.pending || !dir.equals(f.getParentFile()) || !f.getName().endsWith(".ticket")
                        || !f.isFile() || f.equals(active)){result.skipped++;continue;}
                try {
                    Row latest=new Row(f,load(f));
                    if(!latest.pending || !row.id.equals(latest.id)){result.skipped++;continue;}
                    // Remove the scheduling record first. Never follow an input path from JSON.
                    Files.delete(f.toPath());
                    result.removed++;
                    File copy=payload(f);
                    for(String suffix:new String[]{"",".lte",".next"})
                        Files.deleteIfExists(new File(copy.getPath()+suffix).toPath());
                    Files.deleteIfExists(new File(f.getPath()+".tmp").toPath());
                } catch(Exception e){result.errors++;}
            }
        }
        return result;
    }

    // Validate the footer even for a manual send after process restart.
    static void closed(File f) throws Exception {
        if(!f.getName().matches("live-[0-9]+\\.jsonl") || !f.isFile()) throw new Permanent();
        try(RandomAccessFile r=new RandomAccessFile(f,"r")) {
            long end=r.length(), p=end-2;
            if(p<0) throw new Permanent();
            r.seek(end-1);
            if(r.read()!=10) throw new Permanent();
            for(;p>=0 && end-p<4194304;p--) { r.seek(p); if(r.read()==10) break; }
            if(p<0 || end-p>=4194304) throw new Permanent();
            byte[] tail=new byte[(int)(end-p-1)];
            r.seek(p+1); r.readFully(tail);
            JSONObject last=new JSONObject(new String(tail,"UTF-8"));
            if(!"mtk.session".equals(last.optString("source")) || !last.has("result")
                    || !(last.opt("timeMs") instanceof Number)) throw new Permanent();
        }
    }
    void enqueue(File log,String folder,String kind,boolean auto) throws Exception {
        closed(log);
        if(!folder.matches("[a-zA-Z0-9_-]+") || !kind.matches("lte|live|raw|original") || (auto && kind.equals("original"))) throw new Permanent();
        String key=log.getName()+"."+kind+"."+folder;
        File ticket=new File(dir,key+".ticket"), data=new File(dir,key+".data");
        File source=kind.equals("raw")?RawTee.forLog(log):log;
        if(!source.isFile() || source.length()==0) throw new Permanent();
        JSONObject t=ticket.exists()?load(ticket):new JSONObject();
        if(t.optLong("length",-1)==source.length() && t.optLong("mtime",-1)==source.lastModified()
                && OK.equals(t.optString("state")) && hash(source).equals(t.optString("sourceHash"))) return;
        if(!OK.equals(t.optString("state")) && ticket.exists() && data.isFile()) {
            t.put("state",WAIT).put("auto",auto); save(ticket,t); return;
        }
        // Link only closed, unique app files. The recorder unlinks raw on the next start.
        File tmp=new File(data.getPath()+".next");
        Files.deleteIfExists(tmp.toPath());
        try { Files.createLink(tmp.toPath(), source.toPath()); }
        catch(IOException | UnsupportedOperationException e) { Files.copy(source.toPath(),tmp.toPath()); }
        Files.move(tmp.toPath(),data.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        t.put("ticketId",UUID.randomUUID().toString());
        t.put("length",source.length()).put("mtime",source.lastModified()).put("kind",kind)
         .put("folder",folder).put("auto",auto).put("state",WAIT).put("base",log.getName());
        save(ticket,t);
    }
    static File payload(File f) { return new File(f.getPath().replaceFirst("\\.ticket$",".data")); }
    // Extended recording: retain numeric radio observations, never forward free text,
    // GPS records, the diagnostic summary, signalling payloads, APNs or third party logs.
    static void journal(File source,File data) throws Exception {
        try(BufferedReader in=new BufferedReader(new InputStreamReader(new FileInputStream(source),"UTF-8"));
            Writer out=new BufferedWriter(new OutputStreamWriter(new FileOutputStream(data),"UTF-8"))) {
            String line; boolean end=false;
            while((line=in.readLine())!=null) {
                if(end) throw new Permanent();
                JSONObject row=new JSONObject(line);
                String tag=row.optString("source");
                if("mtk.live.ota".equals(tag)||"mtk.live.raw_dsp_status".equals(tag)||"mtk.live.lte_rrc_state".equals(tag)) {
                    JSONObject safe="mtk.live.ota".equals(tag)?LteReport.radioOta(row):
                        "mtk.live.lte_rrc_state".equals(tag)?LteReport.rrcState(row):LteReport.cleanRawDspStatus(row);
                    if(safe!=null) { out.write(safe.toString()); out.write('\n'); }
                    continue;
                }
                if(tag.startsWith("mtk.live.ui_state")) {
                    JSONObject screen=UiScreenTrace.export(row);
                    if(screen!=null) { out.write(screen.toString()); out.write('\n'); }
                    continue;
                }
                JSONObject copy=new JSONObject().put("source",tag);
                if("mtk.session".equals(tag)) {
                    copy.put("timeMs",row.getLong("timeMs")).put("result",""); end=true;
                } else if(tag.matches("mtk\\.live\\.(lte_[a-z0-9_]+|record_start)|android\\.live\\.lte_bandwidth")
                        && !tag.contains("pdn") && !tag.contains("packet")) {
                    metrics(row,copy,0);
                } else continue;
                out.write(copy.toString()); out.write('\n');
            }
            if(!end) throw new Permanent();
        }
    }
    static void metrics(JSONObject obj,JSONObject out,int depth) throws Exception {
        if(depth>4) return;
        for(Iterator<String> it=obj.keys();it.hasNext();) {
            String k=it.next(); Object v=obj.get(k);
            if(!k.matches("[a-zA-Z][a-zA-Z0-9_]{0,40}") ||
                k.toLowerCase(Locale.ROOT).matches(".*(lat|lon|gps|secret|password|token|imsi|imei|iccid|msisdn|auth|key|payload|dump|hex|apn|tmsi).*")) continue;
            if(k.matches("rsrpRx|rssiRx|sinrRx")) {
                if(v instanceof JSONArray) out.put(k,LteReport.antennas((JSONArray)v));
                continue;
            }
            if(v instanceof Number || v instanceof Boolean) out.put(k,v);
            if(v instanceof JSONObject) {
                JSONObject j=new JSONObject(); metrics((JSONObject)v,j,depth+1); out.put(k,j);
            }
            if(v instanceof JSONArray && k.matches("pcell|scells|carriers|cqi|cells|neighbors|events|bands")) {
                JSONArray a=(JSONArray)v,clean=new JSONArray();
                for(int i=0;i<a.length();i++) {
                    Object x=a.get(i);
                    if(x instanceof Number || x instanceof Boolean) clean.put(x);
                    if(x instanceof JSONObject) {
                        JSONObject j=new JSONObject(); metrics((JSONObject)x,j,depth+1); clean.put(j);
                    }
                }
                out.put(k,clean);
            }
        }
    }
    void transfer(File f,Remote remote) throws Exception {
        JSONObject t=load(f);
        if(!WAIT.equals(t.getString("state"))) return;
        File source=payload(f), data=source;
        Save save=()->save(f,t);
        try {
            if(!source.isFile() || source.length()!=t.getLong("length")) throw new Permanent();
            String kind=t.getString("kind"), base=t.getString("base");
            t.put("sourceHash",hash(source));
            if(kind.equals("lte") || kind.equals("live")) {
                data=new File(source.getPath()+".lte");
                try { if(kind.equals("lte")) LteReport.write(source,data); else journal(source,data); }
                catch(JSONException | IOException e) { throw new Permanent(); }
            } else if(kind.equals("raw")) {
                try { ManualExport.gzip(data); } catch(IOException e) { throw new Permanent(); }
            }
            String digest=hash(data);
            if(!digest.equals(t.optString("sha"))) {
                t.remove("url"); t.remove("id");
                String name=kind.equals("lte")?"RadioLab2-"+UUID.randomUUID()+".jsonl":
                        kind.equals("raw")?base.replace("live-","raw-").replace(".jsonl",".bin.gz"):base;
                t.put("sha",digest).put("name",name).put("bytes",data.length());
            }
            if(!t.has("id")) { t.put("id",remote.allocate()); save.now(); }
            if(!remote.confirmed(t)) {
                remote.send(t,data,save);
                if(!remote.confirmed(t)) throw new IOException();
            }
            t.remove("url"); t.put("state",OK); save.now();
            source.delete();
        } catch(Login e) { t.put("state",LOGIN); save.now(); throw e; }
        catch(Permanent e) { t.put("state",ERROR); save.now(); }
        finally { if(!data.equals(source)) data.delete(); }
    }
}
