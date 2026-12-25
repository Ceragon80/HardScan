package dev.hardscan.radio;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

/** Loads the tiles that are on the screen: memory, then the cache folder, then the network. Never loads ahead. */
final class MapTiles {
    private static final long FRESH=14L*24*3600*1000,LIMIT=200L<<20;
    private final File dir;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Runnable changed;
    private final String agent;
    /** The last asked first: that is what is on the screen now. */
    private final ThreadPoolExecutor pool=new ThreadPoolExecutor(2,2,30,TimeUnit.SECONDS,new LinkedBlockingDeque<Runnable>() {
        @Override public boolean offer(Runnable r) { return offerFirst(r); }
    });
    private final LruCache<String,Bitmap> memory=new LruCache<String,Bitmap>((int)Math.min(96<<20,Runtime.getRuntime().maxMemory()/6)) {
        @Override protected int sizeOf(String k,Bitmap b) { return b.getByteCount(); }
    };
    private final Map<String,Long> failed=new ConcurrentHashMap<>();
    private final Set<String> asked=ConcurrentHashMap.newKeySet();
    private volatile Set<String> wanted=Collections.emptySet();
    private volatile MapSource source=MapSource.OSM;
    private volatile String key="",session,folder="OSM";
    private long sessionFailed;
    /** Why the base map is empty; null when it is not. */
    volatile String problem;

    MapTiles(Context c,String version,Runnable changed) {
        dir=new File(c.getCacheDir(),"tiles");this.changed=changed;agent="MTKRadioLab/"+version+" (Android)";
        pool.execute(this::trim);
    }
    void use(MapSource s,String key) {
        source=s;this.key=key==null?"":key;session=null;sessionFailed=0;problem=null;
        folder=s==MapSource.OWN?"OWN"+Integer.toHexString(this.key.hashCode()):s.name();
        memory.evictAll();failed.clear();
    }
    private String id(int z,int x,int y) { return folder+"/"+z+"_"+x+"_"+y; }
    Bitmap ready(int z,int x,int y) { return memory.get(id(z,x,y)); }
    void want(List<int[]> tiles) {
        Set<String> w=new HashSet<>();
        for(int[] t:tiles)w.add(id(t[0],t[1],t[2]));
        wanted=w;
        // Backwards: the first of the list is the centre and has to be the last put on the pile.
        for(int i=tiles.size()-1;i>=0;i--) {
            int[] t=tiles.get(i);String k=id(t[0],t[1],t[2]);
            if(memory.get(k)!=null)continue;
            Long bad=failed.get(k);
            if(bad!=null&&System.currentTimeMillis()-bad<20000)continue;
            if(!asked.add(k))continue;
            MapSource s=source;String own=key;
            try { pool.execute(()->load(s,own,k,t[0],t[1],t[2])); } catch(RejectedExecutionException e) { asked.remove(k); }
        }
    }
    private void load(MapSource s,String key,String k,int z,int x,int y) {
        try {
            if(s!=source||!key.equals(this.key)||!wanted.contains(k))return;
            File f=new File(dir,k);
            boolean kept=s.keep&&f.isFile();
            Bitmap b=kept?BitmapFactory.decodeFile(f.getPath()):null;
            if(b!=null)show(s,k,b);
            if(b!=null&&System.currentTimeMillis()-f.lastModified()<FRESH)return;
            byte[] data=null;
            try {
                if(s==MapSource.GOOGLE&&session==null)session(key);
                data=get(s.address(z,x,y,key,session));
                Bitmap n=BitmapFactory.decodeByteArray(data,0,data.length);
                if(n==null)throw new IOException("ответ не картинка");
                problem=null;b=n;
            } catch(IOException e) {
                // The text of the exception may hold the address with the key.
                String m=e instanceof Refused?e.getMessage():e instanceof java.net.UnknownHostException||e instanceof java.net.ConnectException?"нет связи с сервером":e instanceof java.net.SocketTimeoutException?"сервер не отвечает":"ошибка загрузки";
                failed.put(k,System.currentTimeMillis());
                if(b==null&&s==source) { problem="Подложка: "+m;ui.post(changed); }
                return;
            }
            show(s,k,b);
            if(s.keep) {
                f.getParentFile().mkdirs();
                File t=new File(f.getPath()+".tmp");
                try(FileOutputStream o=new FileOutputStream(t)) { o.write(data); }
                if(!t.renameTo(f))t.delete();
            }
        } catch(IOException|OutOfMemoryError e) { /* The tile is on the screen; only the copy is missing. */ }
        finally { asked.remove(k); }
    }
    /** For the report: waits for one tile, from the memory, the folder or the network; null when there is none. Not on the main thread. */
    Bitmap fetch(int z,int x,int y) {
        MapSource s=source;String own=key,k=id(z,x,y);
        Bitmap b=memory.get(k);
        if(b!=null)return b;
        File f=new File(dir,k);
        if(s.keep&&f.isFile()&&(b=BitmapFactory.decodeFile(f.getPath()))!=null)return b;
        try {
            if(s==MapSource.GOOGLE&&session==null)session(own);
            byte[] data=get(s.address(z,x,y,own,session));
            return BitmapFactory.decodeByteArray(data,0,data.length);
        } catch(IOException|OutOfMemoryError e) { return null; }
    }
    private void show(MapSource s,String k,Bitmap b) { if(s!=source)return;memory.put(k,b);ui.post(changed); }

    private static final class Refused extends IOException { Refused(String m) { super(m); } }
    private byte[] get(String url) throws IOException { return request(url,null); }
    private byte[] request(String url,byte[] body) throws IOException {
        HttpURLConnection c=(HttpURLConnection)new URL(url).openConnection();
        try {
            c.setConnectTimeout(8000);c.setReadTimeout(12000);
            c.setRequestProperty("User-Agent",agent);
            if(body!=null) {
                c.setDoOutput(true);c.setRequestProperty("Content-Type","application/json");
                try(OutputStream o=c.getOutputStream()) { o.write(body); }
            }
            int code=c.getResponseCode();
            if(code!=200)throw new Refused("ответ сервера "+code+(code==401||code==403?" · ключ не принят или доступ закрыт":code==429?" · превышен лимит запросов":""));
            try(InputStream in=c.getInputStream()) {
                ByteArrayOutputStream o=new ByteArrayOutputStream();byte[] b=new byte[16384];
                for(int n;(n=in.read(b))>0;) { o.write(b,0,n);if(o.size()>4<<20)throw new Refused("слишком большой ответ"); }
                return o.toByteArray();
            }
        } finally { c.disconnect(); }
    }
    private synchronized void session(String key) throws IOException {
        if(session!=null)return;
        if(System.currentTimeMillis()-sessionFailed<20000)throw new Refused("Google не открыл сеанс карты");
        try {
            String r=new String(request("https://tile.googleapis.com/v1/createSession?key="+key,
                "{\"mapType\":\"satellite\",\"language\":\"ru-RU\",\"region\":\"RU\",\"layerTypes\":[\"layerRoadmap\"]}".getBytes(StandardCharsets.UTF_8)),StandardCharsets.UTF_8);
            session=new org.json.JSONObject(r).getString("session");
        } catch(org.json.JSONException e) { sessionFailed=System.currentTimeMillis();throw new Refused("Google не открыл сеанс карты"); }
        catch(IOException e) { sessionFailed=System.currentTimeMillis();throw e; }
    }

    private void trim() {
        List<File> all=new ArrayList<>();long sum=0;
        File[] sets=dir.listFiles();
        if(sets!=null)for(File s:sets) { File[] f=s.listFiles();if(f!=null)for(File x:f) { all.add(x);sum+=x.length(); } }
        if(sum<=LIMIT)return;
        Map<File,Long> age=new HashMap<>();for(File f:all)age.put(f,f.lastModified());
        all.sort(Comparator.comparing(age::get));
        for(File f:all) { if(sum<=LIMIT*3/4)break;sum-=f.length();f.delete(); }
    }
    void close() { pool.shutdownNow();memory.evictAll(); }
}
