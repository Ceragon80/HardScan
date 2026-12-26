package dev.hardscan.radio;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** The speed test against a small server of files and a small iperf3 server in this process. */
public final class SpeedTestTest {
    private static void check(boolean ok,String message) { if(!ok)throw new AssertionError(message); }
    static final SpeedTest.Net HERE=new SpeedTest.Net() {
        public Socket socket() { return new Socket(); }
        public InetAddress find(String host) throws IOException { return InetAddress.getByName(host); }
        public HttpURLConnection open(URL url) throws IOException { return (HttpURLConnection)url.openConnection(Proxy.NO_PROXY); }
    };
    interface Talk { void with(Socket s) throws Exception; }
    private static int serve(Talk talk) throws IOException {
        ServerSocket l=new ServerSocket(0,50,InetAddress.getByName("127.0.0.1"));
        thread(()->{ for(;;) { Socket s=l.accept();thread(()->{ try(Socket x=s) { talk.with(x); } }); } });
        return l.getLocalPort();
    }
    interface Job { void run() throws Exception; }
    private static void thread(Job j) { Thread t=new Thread(()->{ try { j.run(); } catch(Exception e) { /* the end of a connection */ } });t.setDaemon(true);t.start(); }
    /** 1 MB/s for each connection. */
    private static void slow(OutputStream out) throws Exception { byte[] b=new byte[20000];for(;;) { out.write(b);Thread.sleep(20); } }
    private static int files(int length) throws IOException {
        return serve(s->{
            BufferedReader r=new BufferedReader(new InputStreamReader(s.getInputStream()));while(!r.readLine().isEmpty());
            s.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: "+length+"\r\n\r\n").getBytes());slow(s.getOutputStream());
        });
    }
    static final String PROBES="{\"latency\":{\"probes\":[{\"url\":\"http://@/ping?mid=1\"}]},\"download\":{\"probes\":[{\"url\":\"http://@/probes/50mb?lid=1&mid=1\",\"fallbackUrl\":\"http://f.c/probes/50mb?mid=1\"},"
        +"{\"url\":\"http://@/probes/100kb?mid=1&timeout=100\"},{\"url\":\"http://@/probes/50mb?lid=2&mid=1\"}]},\"upload\":{\"probes\":[{\"size\":30720,\"url\":\"http://@/upload?mid=1&size=30720\"},{\"size\":1,\"url\":\"http://@/upload?mid=1&size=1&timeout=100\"}]}}";
    private static volatile String posted="";
    private static int yandex() throws IOException {
        int[] me={0};
        return me[0]=serve(s->{
            StringBuilder b=new StringBuilder();InputStream in=s.getInputStream();while(b.indexOf("\r\n\r\n")<0)b.append((char)in.read());
            String q=b.substring(0,b.indexOf("\r"));OutputStream out=s.getOutputStream();
            if(q.contains("/get-probes")) { byte[] j=PROBES.replace("@","127.0.0.1:"+me[0]).getBytes();out.write(("HTTP/1.1 200 OK\r\nContent-Length: "+j.length+"\r\n\r\n").getBytes());out.write(j); }
            else if(q.startsWith("POST")) { posted=q;byte[] x=new byte[20000];while(in.read(x)>0)Thread.sleep(20); }
            else { out.write("HTTP/1.1 200 OK\r\nContent-Length: 52428800\r\n\r\n".getBytes());slow(out); }
        });
    }
    private static String params;
    private static int iperf(boolean refuse) throws IOException {
        List<Socket> data=Collections.synchronizedList(new ArrayList<>());String[] cookie={null};
        return serve(s->{
            DataInputStream in=new DataInputStream(s.getInputStream());DataOutputStream out=new DataOutputStream(s.getOutputStream());
            byte[] c=new byte[37];in.readFully(c);
            if(refuse) { out.write(-1);return; }
            boolean stream;synchronized(cookie) { stream=new String(c).equals(cookie[0]);if(!stream) { cookie[0]=new String(c);data.clear(); } }
            if(stream) { synchronized(s) { data.add(s);s.wait(20000); }return; }
            out.write(9);byte[] j=new byte[in.readInt()];in.readFully(j);params=new String(j);boolean back=params.contains("\"reverse\":true");
            out.write(10);while(data.size()<4)Thread.sleep(5);
            out.write(1);out.write(2);
            for(Socket d:new ArrayList<>(data))thread(()->{ if(back)slow(d.getOutputStream());else { byte[] b=new byte[20000];while(d.getInputStream().read(b)>0)Thread.sleep(20); } });
            check(in.readByte()==4,"end");
            out.write(13);j=new byte[in.readInt()];in.readFully(j);check(new String(j).contains("\"id\":3,"),"ids of iperf3: 1, 3, 4, 5");
            byte[] r="{\"streams\":[{\"id\":1,\"bytes\": 70},{\"id\":3,\"bytes\":5}]}".getBytes();out.writeInt(r.length);out.write(r);
            out.write(14);check(in.readByte()==16,"done");cookie[0]=null;
            for(Socket d:data)synchronized(d) { d.notifyAll(); }
        });
    }
    private static SpeedTest run(SpeedTest t) throws InterruptedException {
        t.start();long end=System.nanoTime()+30000000000L;
        while(t.phase!=SpeedTest.DONE) { check(System.nanoTime()<end,"the test never ends");Thread.sleep(10); }
        return t;
    }

    public static void main(String[] args) throws Exception {
        List<long[]> marks=new ArrayList<>();
        for(int i=0;i<=40;i++)marks.add(new long[]{i*250000000L,i<4?0:(i-4)*2500000L}); // a second of nothing, then 80 Mbit/s
        check(Math.abs(SpeedTest.steady(marks)-80)<.01,"the start is left out");
        check(Double.isNaN(SpeedTest.steady(marks.subList(0,1))),"one mark is no rate");
        check(SpeedServers.IPERF.size()>40&&SpeedServers.find("st.spb.ertelecom.ru").name.startsWith("Санкт"),"servers");
        Set<String> hosts=new HashSet<>();for(SpeedServers.Server s:SpeedServers.IPERF)check(hosts.add(s.host)&&s.from<=s.to&&!s.name.isEmpty(),s.host);
        for(String f:SpeedServers.FILES)check(f.startsWith("https://"),"Android refuses open HTTP");

        int page=files(4000),good=files(1<<30),iperf=iperf(false),busy=iperf(true);
        String[] two={"http://127.0.0.1:"+page+"/x","http://127.0.0.1:"+good+"/1GB"};
        List<SpeedServers.Server> l=Arrays.asList(new SpeedServers.Server("занят","127.0.0.1",busy,busy),new SpeedServers.Server("свободен","127.0.0.1",iperf,iperf));
        AtomicInteger calls=new AtomicInteger();
        SpeedTest t=run(new SpeedTest(HERE,null,3,SpeedTest.BOTH,calls::incrementAndGet,two,l,null));
        check(t.result.error==null&&!t.result.stopped,"both ways: "+t.result.error);
        check(Math.abs(t.result.down-62)<12&&t.result.downPeak>=t.result.down,"file, not the page of a portal: "+t.result.down);
        check(t.result.up>10&&t.result.up<60&&"свободен".equals(t.result.upServer),"upload past the busy server: "+t.result.up);
        check(t.result.ping<50&&t.result.downPing<100&&calls.get()>10&&t.received==75,"ping, calls, results of the server");
        check(t.result.bytes>=20000000&&t.result.bytes<90000000,"traffic "+t.result.bytes);

        t=run(new SpeedTest(HERE,l.get(1),2,SpeedTest.ONLY_DOWN,()->{},two,l,null));
        check(Math.abs(t.result.down-31)<6&&"свободен".equals(t.result.downServer)&&Double.isNaN(t.result.up)&&params.contains("\"parallel\":4"),"a chosen server: "+t.result.down);
        t=run(new SpeedTest(HERE,l.get(0),2,SpeedTest.ONLY_UP,()->{},two,l.subList(0,1),null));
        check("передача: серверы заняты".equals(t.result.error)&&!t.result.any(),t.result.error);
        t=run(new SpeedTest(HERE,l.get(0),2,SpeedTest.ONLY_UP,()->{},two,l,null));
        check("свободен".equals(t.result.upServer)&&"занят не отвечает, взят свободен".equals(t.result.note)&&SpeedLog.line(t.result).endsWith(t.result.note),"past a silent chosen server: "+t.result.note);

        int stuck=serve(s->Thread.sleep(20000)); // takes what fits into the queues and says nothing
        String cfg=PROBES.replace("@","127.0.0.1:"+stuck).replace("f.c/","127.0.0.1:"+iperf+"/");int answer=serve(s->{ StringBuilder b=new StringBuilder();while(b.indexOf("\r\n\r\n")<0)b.append((char)s.getInputStream().read());s.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: "+cfg.length()+"\r\n\r\n"+cfg).getBytes()); });
        t=run(new SpeedTest(HERE,null,3,SpeedTest.ONLY_UP,()->{},two,l,"http://127.0.0.1:"+answer+"/get-probes"));
        check("свободен".equals(t.result.upServer)&&t.result.up>10,"a stalled upload is no result: "+t.result.upServer+" "+t.result.up);
        int near=yandex();
        t=run(new SpeedTest(HERE,null,2,SpeedTest.BOTH,()->{},two,l,"http://127.0.0.1:"+near+"/get-probes"));
        check(t.result.downServer.contains("Яндекс")&&"Яндекс".equals(t.result.upServer)&&Math.abs(t.result.down-62)<12&&t.result.up>10&&t.result.up<120&&t.result.error==null,"Yandex both ways: "+t.result.down+" "+t.result.up+" "+t.result.error);
        check(posted.contains("size="+(32<<20))&&posted.contains("mid=1"),"the length is named to the server: "+posted);
        List<String> d=new ArrayList<>(),u=new ArrayList<>();SpeedTest.probes(PROBES.replace("@","a.b").replace("&","\\u0026"),d,u);
        check(d.size()==2&&d.get(1).startsWith("http://f.")&&u.size()==1&&u.get(0).endsWith("&size=30720"),"addresses: "+d+u);
        SpeedTest.probes("<html>",d,u);check(d.size()==2,"a page instead of the answer");
        t=run(new SpeedTest(HERE,null,2,SpeedTest.ONLY_DOWN,()->{},new String[]{"http://127.0.0.1:"+page+"/x"},Collections.emptyList(),null));
        check("приём: серверы не отвечают".equals(t.result.error),t.result.error);

        // By volume, from an address of one's own; then with a server that breaks off for two seconds.
        t=new SpeedTest(HERE,null,10,SpeedTest.ONLY_DOWN,()->{},new String[0],Collections.emptyList(),null);t.own=two[1];t.volume=12000000;run(t);
        check(t.result.bytes>=12000000&&t.result.bytes<17000000&&Math.abs(t.result.down-62)<14&&t.result.note==null&&t.result.idleMs==0,"by volume: "+t.result.bytes+" "+t.result.down+" "+t.result.note);
        long[] born={0};int holes=serve(z->{
            BufferedReader q=new BufferedReader(new InputStreamReader(z.getInputStream()));while(!q.readLine().isEmpty());
            synchronized(born) { if(born[0]==0)born[0]=System.nanoTime(); }
            z.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 1000000000\r\n\r\n".getBytes());
            for(byte[] b=new byte[20000];;) { double at=(System.nanoTime()-born[0])/1e9;if(at>2&&at<4)return;z.getOutputStream().write(b);Thread.sleep(20); }
        });
        t=new SpeedTest(HERE,null,21,SpeedTest.ONLY_DOWN,()->{},new String[0],Collections.emptyList(),null);t.own="http://127.0.0.1:"+holes+"/x";t.start();
        long till=System.nanoTime()+7000000000L;while(System.nanoTime()<till)Thread.sleep(20);t.stop();while(t.phase!=SpeedTest.DONE)Thread.sleep(5);
        check(t.result.gaps>=1&&t.result.idleMs>1000&&t.result.idleMs<4000&&t.live>=0&&t.result.down>20,"a long test goes on after a break: "+t.result.gaps+" "+t.result.idleMs+" "+t.result.down);
        SpeedTest s=new SpeedTest(HERE,null,30,SpeedTest.BOTH,()->{},two,l,null);s.start();
        while(s.phase!=SpeedTest.DOWN||s.live==0)Thread.sleep(10);
        Thread.sleep(700);long at=System.nanoTime();s.stop();while(s.phase!=SpeedTest.DONE)Thread.sleep(5);
        check(System.nanoTime()-at<1500000000L&&s.result.stopped&&s.result.down>10&&s.result.error==null,"stopped at once with what was measured");
        long b=s.bytes();Thread.sleep(300);check(s.bytes()==b,"no traffic after the stop");
        SpeedTest.Result r=new SpeedTest.Result();r.timeMs=0;r.down=87.42;r.up=7.416;r.ping=34.4;r.bytes=96000000;r.net="4G+5G";r.cell="1/2";r.rsrp=-90;r.sinr=12;r.downServer="a;b";r.lat=1.5;
        check("▼ 87,4  ▲ 7,42 Мбит/с · пинг 34 мс · 96 МБ".equals(SpeedLog.line(r)),SpeedLog.line(r));
        check(SpeedLog.row(r).split(";",-1).length==SpeedLog.HEAD.split(";").length&&SpeedLog.row(r).contains(";a b;"),"columns: "+SpeedLog.row(r));
        check(SpeedLog.shown(SpeedLog.row(r)).endsWith("▼ 87,4  ▲ 7,42 Мбит/с · пинг 34 мс\nRSRP -90 · SINR 12"),SpeedLog.shown(SpeedLog.row(r)));
        String j=SpeedLog.json(r,5);check(j.contains("\"dlMbps\":87.42,\"ulMbps\":7.42")&&!j.contains("1/2")&&!j.contains("1.5")&&!j.contains("NaN"),"no cell and no place: "+j);
        check(SpeedTest.cause(new SocketException("Binding socket to network 101 failed: EPERM (Operation not permitted)")).startsWith("Android не пускает")
            &&SpeedTest.cause(new SocketTimeoutException()).equals("нет ответа")&&SpeedTest.cause(new UnknownHostException("x")).equals("адрес сервера не найден"),"causes");
        r.down=r.up=Double.NaN;r.error="нет мобильного интернета";check(SpeedLog.line(r).equals("Скорость не измерена: нет мобильного интернета"),"a failure");
        File f=File.createTempFile("speed",".csv");f.delete();
        for(int i=0;i<SpeedLog.KEEP+3;i++)if(i<2||i>SpeedLog.KEEP) { r.bytes=i;SpeedLog.add(f,r); }
        check(SpeedLog.read(f).size()==4&&SpeedLog.read(new File("/nowhere")).isEmpty(),"table");f.delete();
        SpeedTestEvents e=new SpeedTestEvents();e.add(j);StringWriter w=new StringWriter();e.writeTo(w);e.writeTo(w);check(w.toString().equals(j+"\n"),"one line in the journal");
        check(SpeedPanel.own("7,5",0)==450&&SpeedPanel.own("2",2)==2000&&SpeedPanel.own("3",1)==-1&&SpeedPanel.own("x",0)==-1&&SpeedPanel.own("121",0)==-1,"one's own amount");
        check(SpeedPanel.clock(75).equals("1:15")&&SpeedPanel.clock(9).equals("9 с"),"clock");
        for(String[] big:SpeedServers.BIG)check(big.length==2&&big[1].startsWith("https://"),big[0]);
        System.out.println("Speed test: all checks passed");
        System.exit(0);
    }
}
