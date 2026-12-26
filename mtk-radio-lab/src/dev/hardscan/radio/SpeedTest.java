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
 * the size of a file. Down: a file over HTTPS, else iperf3; up: iperf3. Rates leave out the start of TCP.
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
    private static final int STREAMS=4,CONNECT=2500;

    static final class Result {
        long timeMs;
        String downServer,upServer,error;
        /** Mbit/s and ms, NaN when not measured. */
        double down=Double.NaN,up=Double.NaN,downPeak=Double.NaN,upPeak=Double.NaN,ping=Double.NaN,jitter=Double.NaN,downPing=Double.NaN,upPing=Double.NaN;
        long bytes;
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
    final Result result=new Result();
    final int seconds,ways;
    private final SpeedServers.Server chosen;
    private final Net net;
    /** Servers of a test: the internet is not asked. */
    private final boolean isolated;
    private final String[] files;
    private final List<SpeedServers.Server> servers;
    private final Runnable changed;
    private final AtomicLong moved=new AtomicLong(),total=new AtomicLong();
    private volatile boolean stop;
    private final Set<Closeable> open=ConcurrentHashMap.newKeySet();
    private final ExecutorService pool=Executors.newCachedThreadPool(r->{ Thread t=new Thread(r,"speed");t.setDaemon(true);return t; });
    /** host and port that answer a connection at once: the time of one round trip. */
    private String echoHost;private int echoPort;private InetAddress echo;
    /** The order of the last search, nearest first: used for an hour. */
    private static List<SpeedServers.Server> near;private static long nearAt;private static final Map<String,Integer> echoPorts=new ConcurrentHashMap<>();

    SpeedTest(Net net,SpeedServers.Server chosen,int seconds,int ways,Runnable changed) { this(net,chosen,seconds,ways,changed,SpeedServers.FILES,SpeedServers.IPERF); }
    SpeedTest(Net net,SpeedServers.Server chosen,int seconds,int ways,Runnable changed,String[] files,List<SpeedServers.Server> servers) {
        isolated=servers!=SpeedServers.IPERF;this.net=net;this.chosen=chosen;this.seconds=seconds;this.ways=ways;this.changed=changed;this.files=files;this.servers=servers;result.timeMs=System.currentTimeMillis();
    }

    void start() { pool.execute(this); }
    void stop() {
        stop=true;
        try { for(Closeable c:open)pool.execute(()->{ try { c.close(); } catch(IOException e) { /* closed */ } }); }
        catch(RejectedExecutionException e) { /* it has just ended by itself */ }
    }
    long bytes() { return total.get(); }
    private void phase(int p) { live=0;phaseAt=System.nanoTime();phase=p;changed.run(); }

    @Override public void run() {
        String downWhy=null,upWhy=null;
        try {
            List<SpeedServers.Server> order=chosen!=null?Collections.singletonList(chosen):ways==ONLY_DOWN&&files.length>0?new ArrayList<>():nearest();
            target(order);
            if(!stop) { phase(PING);ping(); }
            if(!stop&&ways!=ONLY_UP)downWhy=down(order);
            if(!stop&&ways!=ONLY_DOWN) {
                if(chosen==null&&order.isEmpty())order=nearest();
                upWhy=iperf(order,false);
            }
        } catch(RuntimeException e) { downWhy="ошибка: "+e; }
        result.stopped=stop;result.bytes=total.get();
        String why=downWhy==null?upWhy:upWhy==null||upWhy.equals(downWhy)?downWhy:downWhy+", "+upWhy;
        if(!stop&&why!=null&&!result.any()&&!isolated)why=probe();
        result.error=stop&&!result.any()?"остановлено":stop?null:why;
        phase(DONE);
        pool.shutdown();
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
                    for(int port:new int[]{8080,443}) { double t=connect(a,port,900);if(!Double.isNaN(t)) { time.put(s,t);echoPorts.put(s.host,port);break; } }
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
    private void target(List<SpeedServers.Server> order) {
        List<String[]> l=new ArrayList<>();
        if(!order.isEmpty()) {
            String h=order.get(0).host;Integer known=echoPorts.get(h);
            for(int port:known!=null?new int[]{known}:new int[]{8080,443})l.add(new String[]{h,""+port});
        }
        for(String f:files)try { URL u=new URL(f);l.add(new String[]{u.getHost(),""+(u.getPort()>0?u.getPort():u.getDefaultPort())}); } catch(MalformedURLException e) { /* never */ }
        for(String[] x:l) {
            if(stop)return;
            try { InetAddress a=net.find(x[0]);int port=Integer.parseInt(x[1]);if(!Double.isNaN(connect(a,port,1500))) { echo=a;echoHost=x[0];echoPort=port;return; } }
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
    private double[] watch(boolean down,AtomicInteger working) {
        long begin=System.nanoTime();
        while(moved.get()==0&&!stop&&working.get()>0&&System.nanoTime()-begin<6e9)pause(20);
        if(moved.get()==0)return null;
        long t0=System.nanoTime(),b0=moved.get();
        List<long[]> marks=new ArrayList<>();marks.add(new long[]{t0,b0});
        List<Double> loaded=Collections.synchronizedList(new ArrayList<>());
        boolean[] over={false};
        if(echo!=null)pool.execute(()->{ while(!over[0]&&!stop) { double t=connect(echo,echoPort,2500);if(!Double.isNaN(t)&&!over[0])loaded.add(t);pause(350); } });
        double peak=0;long dead=t0;
        while(!stop&&System.nanoTime()-t0<seconds*1000000000L) {
            pause(250);
            long[] now={System.nanoTime(),moved.get()},old=marks.get(Math.max(0,marks.size()-4));
            live=8e3*(now[1]-old[1])/(now[0]-old[0]);
            if(now[1]!=marks.get(marks.size()-1)[1])dead=now[0];else if(now[0]-dead>6e9)break;
            marks.add(now);
            if(marks.size()>5)peak=Math.max(peak,live);
            changed.run();
        }
        over[0]=true;
        if(down)result.downPing=median(new ArrayList<>(loaded));else result.upPing=median(new ArrayList<>(loaded));
        double r=steady(marks);
        return Double.isNaN(r)?null:new double[]{r,Math.max(peak,r)};
    }
    /** Mean rate without the first 30 % of the time, not more than 2 s. */
    static double steady(List<long[]> marks) {
        long[] a=marks.get(0),z=marks.get(marks.size()-1);
        double skip=Math.min(2e9,.3*(z[0]-a[0]));long[] from=a;
        for(long[] m:marks)if(m[0]-a[0]>=skip) { from=m;break; }
        return z[0]-from[0]<2e8?Double.NaN:8e3*(z[1]-from[1])/(z[0]-from[0]);
    }
    private void count(int n) { moved.addAndGet(n);total.addAndGet(n); }
    private void keep(boolean down,String name,double[] r) {
        if(down) { result.down=r[0];result.downPeak=r[1];result.downServer=name; } else { result.up=r[0];result.upPeak=r[1];result.upServer=name; }
    }

    // Down.

    private String down(List<SpeedServers.Server> order) {
        if(chosen==null)for(String f:files) {
            if(stop)return null;
            double[] r=file(f);
            if(r!=null) { keep(true,host(f),r);return null; }
        }
        if(chosen==null&&order.isEmpty())order.addAll(nearest());
        return iperf(order,true);
    }
    private static String host(String f) { try { return new URL(f).getHost(); } catch(MalformedURLException e) { return f; } }

    private double[] file(String address) {
        moved.set(0);serverName=host(address);phase(DOWN);
        boolean[] over={false};AtomicInteger working=new AtomicInteger(STREAMS);
        for(int i=0;i<STREAMS;i++)pool.execute(()->{
            byte[] b=new byte[65536];
            try { for(int turn=0;turn<200&&!over[0]&&!stop;turn++) {
                HttpURLConnection c=null;Closeable off=null;
                try {
                    c=net.open(new URL(address));final HttpURLConnection it=c;off=it::disconnect;open.add(off);
                    c.setConnectTimeout(4000);c.setReadTimeout(5000);c.setUseCaches(false);c.setRequestProperty("Accept-Encoding","identity");
                    // A page of an operator or of a portal instead of the file is no measurement.
                    if(c.getResponseCode()!=200||c.getContentLengthLong()<5000000) { causes.add("вместо файла пришла страница");return; }
                    InputStream in=c.getInputStream();
                    for(int n;!over[0]&&!stop&&(n=in.read(b))>0;)count(n);
                } catch(IOException|RuntimeException e) { if(!over[0])failed(e);if(turn>2)return; }
                finally { if(off!=null)open.remove(off);if(c!=null)c.disconnect(); }
            } } finally { working.decrementAndGet(); }
        });
        double[] r=watch(true,working);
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
                if(state==PARAM_EXCHANGE)json(out,"{\"tcp\":true,\"omit\":0,\"time\":"+(seconds+2)+",\"num\":0,\"blockcount\":0,\"parallel\":"+STREAMS+(down?",\"reverse\":true":"")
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
