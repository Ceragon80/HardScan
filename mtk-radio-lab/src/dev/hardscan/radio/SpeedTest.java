package dev.hardscan.radio;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;

/**
 * One run of the speed test, in its own threads: nothing here waits for the capture or holds it. Limited by time, not by
 * the size of a file. Both ways over HTTPS with Yandex, else other files and iperf3. Rates leave out the start of TCP.
 */
final class SpeedTest implements Runnable {
    /** Sockets of the mobile network, also while Wi-Fi is on. */
    interface Net {
        Socket socket() throws IOException;
        InetAddress find(String host) throws IOException;
        HttpURLConnection open(URL url) throws IOException;
    }
    static final int SEARCH=0,PING=1,DOWN=2,UP=3,DONE=4;
    static final int BOTH=0,ONLY_DOWN=1,ONLY_UP=2;
    private static final int STREAMS=4,WEB=8,CONNECT=2500;
    /** The longest run by volume, s. */
    static final int LONGEST=3600;

    static final class Result {
        long timeMs;
        String downServer,upServer,error,note;
        /** Mbit/s and ms, NaN when not measured. */
        double down=Double.NaN,up=Double.NaN,downPeak=Double.NaN,upPeak=Double.NaN,ping=Double.NaN,jitter=Double.NaN,downPing=Double.NaN,upPing=Double.NaN;
        long bytes;
        /** Time without a single byte in the middle of the test, ms; how many such gaps of a second or more. */
        long idleMs;int gaps;
        boolean stopped;
        // Radio while the download went, filled by the screen.
        String net="",cell="";
        int sim=-1;
        double rsrp=Double.NaN,sinr=Double.NaN,modem=Double.NaN,efficiency=Double.NaN,lat=Double.NaN,lon=Double.NaN;
        boolean any() { return !Double.isNaN(down)||!Double.isNaN(up); }
    }

    volatile int phase=SEARCH;
    volatile long phaseAt=System.nanoTime();
    /** Mbit/s of the last second. */
    volatile double live;
    volatile String serverName="";
    /** Mean rate of this direction so far, Mbit/s. */
    volatile double mean;
    /** Bytes of each direction instead of a time; 0: by time. An address of a file to begin with. Set before the start. */
    long volume;String own;
    final Result result=new Result();
    final int seconds,ways;
    private final SpeedServers.Server chosen;
    private final Net net;
    /** Servers of a test: the internet is not asked. */
    private final boolean isolated;
    private final String[] files;
    /** Where Yandex names its servers; null: without them. */
    private final String config;
    private final List<SpeedServers.Server> servers;
    private final Runnable changed;
    private final AtomicLong moved=new AtomicLong(),total=new AtomicLong();
    private volatile boolean stop;
    private final Set<Closeable> open=ConcurrentHashMap.newKeySet();
    private final ExecutorService pool=Executors.newCachedThreadPool(r->{ Thread t=new Thread(r,"speed");t.setDaemon(true);return t; });
    /** host and port that answer a connection at once: the time of one round trip. */
    private int echoPort;private InetAddress echo;
    /** The order of the last search, nearest first: used for an hour. */
    private static List<SpeedServers.Server> near;private static long nearAt;

    SpeedTest(Net net,SpeedServers.Server chosen,int seconds,int ways,Runnable changed) { this(net,chosen,seconds,ways,changed,SpeedServers.FILES,SpeedServers.IPERF,SpeedServers.YANDEX); }
    SpeedTest(Net net,SpeedServers.Server chosen,int seconds,int ways,Runnable changed,String[] files,List<SpeedServers.Server> servers,String config) {
        this.config=config;isolated=servers!=SpeedServers.IPERF;this.net=net;this.chosen=chosen;this.seconds=seconds;this.ways=ways;this.changed=changed;this.files=files;this.servers=servers;result.timeMs=System.currentTimeMillis();
    }

    void start() { pool.execute(this); }
    void stop() {
        stop=true;
        try { for(Closeable c:open)pool.execute(()->{ try { c.close(); } catch(IOException e) { /* closed */ } }); }
        catch(RejectedExecutionException e) { /* it has just ended by itself */ }
    }
    long bytes() { return total.get(); }
    /** Bytes of the direction that goes now. */
    long direction() { return moved.get(); }
    private int limit() { return volume>0?LONGEST:seconds; }
    /** Somebody drives with it: a hole in the coverage belongs to the result and does not end the test. */
    private boolean lasting() { return volume>0||seconds>20; }
    private void phase(int p) { live=mean=0;phaseAt=System.nanoTime();phase=p;changed.run(); }

    @Override public void run() {
        String downWhy=null,upWhy=null;
        try {
            if(chosen==null&&own==null)yandex();
            target();
            if(!stop) { phase(PING);ping(); }
            if(!stop&&ways!=ONLY_UP)downWhy=down();
            if(!stop&&ways!=ONLY_DOWN)upWhy=up();
        } catch(RuntimeException e) { downWhy="ошибка: "+e; }
        result.stopped=stop;result.bytes=total.get();
        String why=downWhy==null?upWhy:upWhy==null||upWhy.equals(downWhy)?downWhy:downWhy+", "+upWhy;
        if(!stop&&why!=null&&!result.any()&&!isolated)why=probe();
        result.error=stop&&!result.any()?"остановлено":stop?null:why;
        String wanted=own!=null?name(own):chosen!=null?chosen.name:null;
        if(wanted!=null&&result.any()) {
            String other=result.downServer!=null&&!wanted.equals(result.downServer)?result.downServer:chosen!=null&&result.upServer!=null&&!wanted.equals(result.upServer)?result.upServer:null;
            if(other!=null)result.note=wanted+" не отвечает, взят "+other;
        }
        phase(DONE);
        pool.shutdown();
    }

    // Yandex: its page names the nearest servers for this phone. No key; the format is not documented (docs/speed-329.md).

    private static final Pattern PROBE=Pattern.compile("\"(url|fallbackUrl)\":\"(https?://[^\"]+)\"");
    private final List<String> yandexDown=new ArrayList<>(),yandexUp=new ArrayList<>();
    private boolean asked;
    /** Addresses for the download and for the upload: the direct ones first, then the common ones. */
    static void probes(String json,List<String> down,List<String> up) {
        for(String kind:new String[]{"url","fallbackUrl"}) {
            Matcher m=PROBE.matcher(json.replace("\\u0026","&").replace("\\/","/"));
            while(m.find()) {
                String u=m.group(2);
                if(!m.group(1).equals(kind)||u.contains("timeout="))continue;
                List<String> l=u.contains("/probes/50mb")?down:u.contains("/upload?")?up:null;
                // One address for a host is enough: the others differ by their number only.
                if(l!=null) { boolean known=false;for(String x:l)known|=host(x).equals(host(u));if(!known)l.add(u); }
            }
        }
    }
    private void yandex() {
        if(asked||config==null||stop)return;
        asked=true;
        for(int i=0;i<2&&!stop&&yandexDown.isEmpty();i++) {
            HttpURLConnection c=null;Closeable off=null;
            try {
                c=net.open(new URL(config));final HttpURLConnection it=c;off=it::disconnect;open.add(off);
                c.setConnectTimeout(4000);c.setReadTimeout(5000);c.setUseCaches(false);
                if(c.getResponseCode()!=200)return;
                ByteArrayOutputStream b=new ByteArrayOutputStream();byte[] x=new byte[8192];InputStream in=c.getInputStream();
                for(int n;b.size()<1<<20&&(n=in.read(x))>0;)b.write(x,0,n);
                probes(new String(b.toByteArray(),StandardCharsets.UTF_8),yandexDown,yandexUp);
            } catch(IOException|RuntimeException e) { failed(e); }
            finally { if(off!=null)open.remove(off);if(c!=null)c.disconnect(); }
        }
    }

    /** What the first refusal of each kind was: in words, without addresses. */
    private final Set<String> causes=Collections.synchronizedSet(new LinkedHashSet<>());
    static String cause(Throwable e) {
        String m=String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
        if(m.contains("eperm")||m.contains("eacces")||m.contains("not permitted"))return "Android не пускает в мобильную сеть";
        if(e instanceof UnknownHostException)return "адрес сервера не найден";
        if(e instanceof SocketTimeoutException||m.contains("timed out"))return "нет ответа";
        if(e instanceof ConnectException)return m.contains("refused")?"соединение отклонено":"нет пути к серверу";
        if(e instanceof javax.net.ssl.SSLException)return "защищённое соединение не установлено";
        return "соединение оборвано";
    }
    private void failed(Throwable e) { if(!stop)causes.add(cause(e)); }
    /** Nothing answered: does the internet work at all? */
    private String probe() {
        double t=Double.NaN;
        try { t=connect(net.find("yandex.ru"),443,3000); } catch(IOException|RuntimeException e) { failed(e); }
        String why;synchronized(causes) { why=String.join(", ",causes); }
        return (Double.isNaN(t)?"интернет через эту сеть не работает":"yandex.ru отвечает, а серверы скорости нет: их не пропускает сеть или VPN")+(why.isEmpty()?"":" ("+why+")");
    }

    // The nearest server and the round trip.

    /** ms to a free answer of the host: an accepted or a refused connection is one round trip; NaN without an answer. */
    private double connect(InetAddress a,int port,int limit) {
        try(Socket s=net.socket()) {
            open.add(s);
            long t=System.nanoTime();
            try { s.connect(new InetSocketAddress(a,port),limit); }
            catch(ConnectException e) { if(!String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT).contains("refused"))return Double.NaN; }
            finally { open.remove(s); }
            return (System.nanoTime()-t)/1e6;
        } catch(IOException e) { return Double.NaN; }
    }
    /** Not the iperf3 port itself: a connection without a test would hold it for others. */
    private List<SpeedServers.Server> nearest() {
        synchronized(SpeedTest.class) { if(near!=null&&servers==SpeedServers.IPERF&&System.nanoTime()-nearAt<3600e9)return new ArrayList<>(near); }
        Map<SpeedServers.Server,Double> time=new ConcurrentHashMap<>();
        CountDownLatch left=new CountDownLatch(servers.size());
        Semaphore few=new Semaphore(24);
        for(SpeedServers.Server s:servers)pool.execute(()->{
            try {
                few.acquire();
                try {
                    if(stop)return;
                    InetAddress a=net.find(s.host);
                    for(int port:new int[]{8080,443}) { double t=connect(a,port,900);if(!Double.isNaN(t)) { time.put(s,t);break; } }
                } finally { few.release(); }
            } catch(IOException|InterruptedException|RuntimeException e) { /* the last places */ }
            finally { left.countDown(); }
        });
        try { left.await(6,TimeUnit.SECONDS); } catch(InterruptedException e) { stop=true; }
        Map<SpeedServers.Server,Double> got=new HashMap<>(time);
        List<SpeedServers.Server> order=new ArrayList<>(servers);
        order.sort(Comparator.comparingDouble(s->got.getOrDefault(s,1e6)));
        if(!got.isEmpty()&&servers==SpeedServers.IPERF)synchronized(SpeedTest.class) { near=new ArrayList<>(order);nearAt=System.nanoTime(); }
        return order;
    }
    private void target() {
        List<String[]> l=new ArrayList<>();
        if(chosen!=null)for(String port:new String[]{"8080","443"})l.add(new String[]{chosen.host,port});
        List<String> web=new ArrayList<>();if(own!=null)web.add(own);web.addAll(yandexDown);web.addAll(Arrays.asList(files));
        for(String f:web)try { URL u=new URL(f);l.add(new String[]{u.getHost(),""+(u.getPort()>0?u.getPort():u.getDefaultPort())}); } catch(MalformedURLException e) { /* never */ }
        for(String[] x:l) {
            if(stop)return;
            try { InetAddress a=net.find(x[0]);int port=Integer.parseInt(x[1]);if(!Double.isNaN(connect(a,port,1500))) { echo=a;echoPort=port;return; } }
            catch(IOException e) { /* the next one */ }
        }
    }
    private void ping() {
        if(echo==null)return;
        List<Double> l=new ArrayList<>();
        for(int i=0;i<10&&!stop;i++) {
            double t=connect(echo,echoPort,1500);
            if(i>1&&!Double.isNaN(t))l.add(t); // the first ones wake the radio up
            pause(60);
        }
        if(l.size()<3)return;
        double j=0;for(int i=1;i<l.size();i++)j+=Math.abs(l.get(i)-l.get(i-1));
        result.jitter=j/(l.size()-1);result.ping=median(l);
        changed.run();
    }
    static double median(List<Double> l) { if(l.isEmpty())return Double.NaN;List<Double> s=new ArrayList<>(l);Collections.sort(s);return s.get(s.size()/2); }
    private static void pause(long ms) { try { Thread.sleep(ms); } catch(InterruptedException e) { Thread.currentThread().interrupt(); } }

    // Measuring: the bytes of all streams, four times a second.

    /** Waits for the first byte, then for the time of the test. {mean, peak} Mbit/s, null when nothing came. */
    private boolean phaseWeb;
    private double[] watch(boolean down,AtomicInteger working) {
        long begin=System.nanoTime();
        while(moved.get()==0&&!stop&&working.get()>0&&System.nanoTime()-begin<9e9)pause(20);
        if(moved.get()==0)return null;
        long t0=System.nanoTime(),b0=moved.get();
        List<long[]> marks=new ArrayList<>();marks.add(new long[]{t0,b0});
        List<Double> loaded=Collections.synchronizedList(new ArrayList<>());
        boolean[] over={false};
        if(echo!=null)pool.execute(()->{ while(!over[0]&&!stop) { double t=connect(echo,echoPort,2500);if(!Double.isNaN(t)&&!over[0])loaded.add(t);pause(350); } });
        double peak=0;long dead=t0;
        // Streams of iperf3 do not begin again, so a long silence there is the end.
        double patience=lasting()&&phaseWeb?120e9:6e9;
        while(!stop&&System.nanoTime()-t0<limit()*1000000000L&&(volume<=0||moved.get()<volume)) {
            pause(250);
            long[] now={System.nanoTime(),moved.get()},old=marks.get(Math.max(0,marks.size()-4));
            live=8e3*(now[1]-old[1])/(now[0]-old[0]);
            mean=8e3*(now[1]-b0)/(now[0]-t0);
            if(now[1]!=marks.get(marks.size()-1)[1]) { if(now[0]-dead>1e9) { result.gaps++;result.idleMs+=(now[0]-dead)/1000000; }dead=now[0]; }
            else if(now[0]-dead>patience)break;
            marks.add(now);
            if(marks.size()>5)peak=Math.max(peak,live);
            changed.run();
        }
        if(!stop&&System.nanoTime()-dead>3e9)causes.add("передача данных замерла");
        over[0]=true;
        if(System.nanoTime()-dead>1e9) { result.gaps++;result.idleMs+=(System.nanoTime()-dead)/1000000; }
        if(down)result.downPing=median(new ArrayList<>(loaded));else result.upPing=median(new ArrayList<>(loaded));
        double r=steady(marks);
        // Only the queue of the phone was filled and nothing went on: no measurement.
        return Double.isNaN(r)||r<.005&&!stop?null:new double[]{r,Math.max(peak,r)};
    }
    /** Mean rate without the first 30 % of the time, not more than 2 s. */
    static double steady(List<long[]> marks) {
        long[] a=marks.get(0),z=marks.get(marks.size()-1);
        if(z[0]-a[0]>0&&z[0]-a[0]<1e9)return 8e3*(z[1]-a[1])/(z[0]-a[0]);
        double skip=Math.min(2e9,.3*(z[0]-a[0]));long[] from=a;
        for(long[] m:marks)if(m[0]-a[0]>=skip) { from=m;break; }
        return z[0]-from[0]<2e8?Double.NaN:8e3*(z[1]-from[1])/(z[0]-from[0]);
    }
    private void count(int n) { moved.addAndGet(n);total.addAndGet(n); }
    private void keep(boolean down,String name,double[] r) {
        if(down) { result.down=r[0];result.downPeak=r[1];result.downServer=name; } else { result.up=r[0];result.upPeak=r[1];result.upServer=name; }
    }

    // Down.

    /** The chosen server first; a silent one is no reason to end without a result. */
    private String down() {
        if(chosen!=null&&iperf(Collections.singletonList(chosen),true)==null)return null;
        if(own!=null) { double[] r=web(Collections.singletonList(own),true);if(r!=null) { keep(true,serverName,r);return null; } }
        yandex();
        List<String> l=new ArrayList<>(yandexDown);l.addAll(Arrays.asList(files));
        if(!l.isEmpty()&&!stop) { double[] r=web(l,true);if(r!=null) { keep(true,serverName,r);return null; } }
        return stop?null:iperf(nearest(),true);
    }
    private String up() {
        if(chosen!=null&&iperf(Collections.singletonList(chosen),false)==null)return null;
        yandex();
        if(!yandexUp.isEmpty()&&!stop) { double[] r=web(yandexUp,false);if(r!=null) { keep(false,serverName,r);return null; } }
        return stop?null:iperf(nearest(),false);
    }
    private String name(String f) { return yandexDown.contains(f)||yandexUp.contains(f)||host(f).endsWith(".yandex.ru")?"Яндекс":host(f).endsWith(".selectel.ru")?"Selectel":host(f); }
    private static String host(String f) { try { return new URL(f).getHost(); } catch(MalformedURLException e) { return f; } }

    /** One request of the upload; long enough not to end often, the time ends it. */
    private static final int POST=32<<20;
    private void post(HttpURLConnection c,byte[] b,boolean[] over) throws IOException {
        if(c instanceof javax.net.ssl.HttpsURLConnection) { javax.net.ssl.HttpsURLConnection h=(javax.net.ssl.HttpsURLConnection)c;h.setSSLSocketFactory(new Short(h.getSSLSocketFactory())); }
        c.setDoOutput(true);c.setRequestMethod("POST");c.setRequestProperty("Content-Type","application/octet-stream");c.setFixedLengthStreamingMode(POST);
        new Random().nextBytes(b);
        OutputStream out=c.getOutputStream();int part=16384;
        for(int sent=0;sent<POST;sent+=part) { if(over[0]||stop)return;out.write(b,0,part);count(part); }
        out.flush();
        if(c.getResponseCode()!=200)throw new IOException("refused");
    }
    /** What waits in the phone is not sent yet: a short queue keeps the count honest. */
    private static final class Short extends javax.net.ssl.SSLSocketFactory {
        private final javax.net.ssl.SSLSocketFactory to;
        Short(javax.net.ssl.SSLSocketFactory to) { this.to=to; }
        private static Socket cut(Socket s) throws IOException { s.setSendBufferSize(1<<18);return s; }
        @Override public String[] getDefaultCipherSuites() { return to.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return to.getSupportedCipherSuites(); }
        @Override public Socket createSocket() throws IOException { return cut(to.createSocket()); }
        @Override public Socket createSocket(Socket s,String host,int port,boolean close) throws IOException { return to.createSocket(cut(s),host,port,close); }
        @Override public Socket createSocket(String host,int port) throws IOException { return cut(to.createSocket(host,port)); }
        @Override public Socket createSocket(String host,int port,InetAddress me,int mine) throws IOException { return cut(to.createSocket(host,port,me,mine)); }
        @Override public Socket createSocket(InetAddress host,int port) throws IOException { return cut(to.createSocket(host,port)); }
        @Override public Socket createSocket(InetAddress host,int port,InetAddress me,int mine) throws IOException { return cut(to.createSocket(host,port,me,mine)); }
    }

    /**
     * Several servers at once: one that is slow or closed does not hold the speed down. A stream that is refused goes to
     * the next address; one that broke off begins again until the test is over.
     */
    private double[] web(List<String> addresses,boolean down) {
        moved.set(0);serverName=name(addresses.get(0));phase(down?DOWN:UP);
        boolean[] over={false};AtomicInteger working=new AtomicInteger(WEB);
        int n=addresses.size();
        Set<String> gave=Collections.synchronizedSet(new TreeSet<>()),bad=ConcurrentHashMap.newKeySet();
        for(int i=0;i<WEB;i++) { final int first=i;pool.execute(()->{
            byte[] b=new byte[65536];int failures=0;
            try { for(int at=first%n;!over[0]&&!stop&&bad.size()<n;) {
                String f=addresses.get(at);
                if(bad.contains(f)) { at=(at+1)%n;continue; }
                HttpURLConnection c=null;Closeable off=null;
                try {
                    c=net.open(new URL(down?f:f.replaceAll("([?&]size=)\\d+","$1"+POST)));final HttpURLConnection it=c;off=it::disconnect;open.add(off);
                    c.setConnectTimeout(4000);c.setReadTimeout(5000);c.setUseCaches(false);c.setRequestProperty("Accept-Encoding","identity");
                    if(!down) { post(c,b,over);if(gave.add(name(f)))serverName=String.join(", ",gave);failures=0;continue; }
                    // A page of an operator or of a portal instead of the file is no measurement.
                    String type=String.valueOf(c.getContentType());long size=c.getContentLengthLong();
                    if(c.getResponseCode()!=200||(f.equals(own)?type.startsWith("text/html"):size<5000000)) { causes.add("вместо файла пришла страница");bad.add(f);continue; }
                    InputStream in=c.getInputStream();boolean some=false;
                    for(int k;!over[0]&&!stop&&(k=in.read(b))>0;) {
                        count(k);failures=0;
                        if(!some) { some=true;if(gave.add(name(f)))synchronized(gave) { serverName=String.join(", ",gave); } }
                    }
                } catch(IOException|RuntimeException e) {
                    if(over[0]||stop)return;
                    failed(e);at=(at+1)%n;
                    if(++failures>=2*n&&moved.get()==0)return;
                    pause(Math.min(1000,150*failures));
                } finally { if(off!=null)open.remove(off);if(c!=null)c.disconnect(); }
            } } finally { working.decrementAndGet(); }
        }); }
        phaseWeb=true;double[] r=watch(down,working);phaseWeb=false;
        over[0]=true;
        return r;
    }

    // iperf3, protocol of version 3.x over TCP.

    private static final int TEST_START=1,TEST_RUNNING=2,TEST_END=4,PARAM_EXCHANGE=9,CREATE_STREAMS=10,EXCHANGE_RESULTS=13,DISPLAY_RESULTS=14,IPERF_DONE=16;

    /** null when it was measured, else the reason. */
    private String iperf(List<SpeedServers.Server> order,boolean down) {
        int hosts=0;boolean busy=false;
        for(SpeedServers.Server s:order) {
            if(stop||hosts++==5)break;
            int n=s.to-s.from+1,first=new Random().nextInt(n);
            for(int k=0;k<Math.min(n,4)&&!stop;k++) {
                try {
                    double[] r=session(s,s.from+(first+k)%n,down);
                    if(r!=null) { keep(down,s.name,r);return null; }
                } catch(Busy e) { busy=true; }
                catch(ConnectException e) { failed(e); }
                catch(SocketTimeoutException e) { failed(e);break; }
                catch(IOException|RuntimeException e) { failed(e);if(k>=1)break; }
            }
        }
        return (down?"приём":"передача")+": "+(busy?"серверы заняты":"серверы не отвечают");
    }
    private static final class Busy extends IOException {}

    private Socket connected(InetAddress a,int port,byte[] cookie) throws IOException {
        Socket s=net.socket();open.add(s);
        try {
            if(stop)throw new IOException("stopped");
            s.setSendBufferSize(1<<18); // what waits in the phone is not sent yet
            s.connect(new InetSocketAddress(a,port),CONNECT);s.setSoTimeout(6000);
            s.getOutputStream().write(cookie);
            return s;
        } catch(IOException e) { open.remove(s);s.close();throw e; }
    }
    private double[] session(SpeedServers.Server server,int port,boolean down) throws IOException {
        InetAddress a=net.find(server.host);
        byte[] cookie=new byte[37];Random random=new Random();
        for(int i=0;i<36;i++)cookie[i]=(byte)"abcdefghijklmnopqrstuvwxyz234567".charAt(random.nextInt(32));
        moved.set(0);serverName=server.name;phase(down?DOWN:UP);
        List<Socket> streams=new ArrayList<>();boolean[] over={false};
        List<AtomicLong> each=new ArrayList<>();
        double[] rate=null;
        Socket control=connected(a,port,cookie);
        try {
            control.setTcpNoDelay(true);
            DataInputStream in=new DataInputStream(control.getInputStream());DataOutputStream out=new DataOutputStream(control.getOutputStream());
            for(;;) {
                int state=in.readByte();
                if(state==PARAM_EXCHANGE)json(out,"{\"tcp\":true,\"omit\":0,\"time\":"+(limit()+2)+",\"num\":0,\"blockcount\":0,\"parallel\":"+STREAMS+(down?",\"reverse\":true":"")
                    +",\"len\":131072,\"pacing_timer\":1000,\"client_version\":\"3.12\"}");
                else if(state==CREATE_STREAMS)for(int i=0;i<STREAMS;i++) { streams.add(connected(a,port,cookie));each.add(new AtomicLong()); }
                else if(state==TEST_START)continue;
                else if(state==TEST_RUNNING) {
                    for(int i=0;i<STREAMS;i++) { Socket s=streams.get(i);AtomicLong own=each.get(i);pool.execute(()->{ if(down)drain(s,own,over);else fill(s,own,over); }); }
                    rate=watch(down,new AtomicInteger(STREAMS));
                    over[0]=true;
                    if(rate==null||stop)return rate;
                    out.writeByte(TEST_END);out.flush();
                } else if(state==EXCHANGE_RESULTS) {
                    StringBuilder b=new StringBuilder("{\"cpu_util_total\":0,\"cpu_util_user\":0,\"cpu_util_system\":0,\"sender_has_retransmits\":0,\"streams\":[");
                    for(int i=0;i<STREAMS;i++)b.append(i>0?",":"").append("{\"id\":").append(i==0?1:i+2).append(",\"bytes\":").append(each.get(i).get())
                        .append(",\"retransmits\":-1,\"jitter\":0,\"errors\":0,\"packets\":0,\"start_time\":0,\"end_time\":").append(seconds).append('}');
                    json(out,b.append("]}").toString());
                    received=received(in);
                } else if(state==DISPLAY_RESULTS) { out.writeByte(IPERF_DONE);out.flush();return rate; }
                else if(state==-1)throw new Busy();
                else throw new IOException("state "+state);
            }
        } catch(IOException e) {
            if(rate!=null)return rate; // the measurement is over, only the farewell is lost
            throw e;
        } finally {
            over[0]=true;
            for(Socket s:streams) { open.remove(s);try { s.close(); } catch(IOException e) { /* closed */ } }
            open.remove(control);try { control.close(); } catch(IOException e) { /* closed */ }
        }
    }
    /** Bytes the server counted, −1 unknown; for tests. */
    volatile long received=-1;
    private static final Pattern BYTES=Pattern.compile("\"bytes\":\\s*(\\d{1,18})");
    private static long received(DataInputStream in) throws IOException {
        int n=in.readInt();if(n<0||n>1<<20)throw new IOException("length "+n);
        byte[] b=new byte[n];in.readFully(b);
        Matcher m=BYTES.matcher(new String(b,StandardCharsets.UTF_8));long sum=0;while(m.find())sum+=Long.parseLong(m.group(1));
        return sum;
    }
    private static void json(DataOutputStream out,String s) throws IOException { byte[] b=s.getBytes(StandardCharsets.UTF_8);out.writeInt(b.length);out.write(b);out.flush(); }
    /** After the time is over the rest is read but not counted: the server ends its side by itself. */
    private void drain(Socket s,AtomicLong own,boolean[] over) {
        byte[] b=new byte[65536];
        try { InputStream in=s.getInputStream();for(int n;!stop&&(n=in.read(b))>0;)if(!over[0]) { own.addAndGet(n);count(n); } else total.addAndGet(n); }
        catch(IOException e) { /* the end */ }
    }
    private void fill(Socket s,AtomicLong own,boolean[] over) {
        byte[] b=new byte[16384];new Random().nextBytes(b);
        try { OutputStream out=s.getOutputStream();while(!over[0]&&!stop) { out.write(b);own.addAndGet(b.length);count(b.length); } }
        catch(IOException e) { /* the end */ }
    }
}
