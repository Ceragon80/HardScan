package dev.hardscan.radio;

import android.content.*;
import android.os.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Asks one root shell for the thermal zones every three seconds. The shell ends when its input is closed, also with the app. */
final class HeatReader extends Thread {
    private static final String COMMAND="while read -r x; do for z in /sys/class/thermal/thermal_zone*; do t=; v=; read -r t <$z/type; read -r v <$z/temp; echo \"$t $v\"; done; echo .; done 2>/dev/null";
    private static long phoneAt=-1;
    private final Context context;
    private final StringBuilder journal=new StringBuilder();
    private volatile boolean over;
    private volatile java.lang.Process shell;
    HeatReader(Context context) { super("heat");this.context=context;setDaemon(true); }

    /** Battery and throttling need no root. */
    static void phone(Context context) {
        long now=SystemClock.elapsedRealtime();
        synchronized(HeatReader.class) { if(phoneAt>=0&&now-phoneAt<2900)return;phoneAt=now; }
        try {
            Intent i=context.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            int t=i==null?0:i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,0);
            PowerManager power=context.getSystemService(PowerManager.class);
            Heat.phone(t==0?Double.NaN:t/10.,power==null?-1:power.getCurrentThermalStatus(),now);
        } catch(RuntimeException e) { /* The page goes without them. */ }
    }

    @Override public void run() {
        int lines=0;
        try {
            shell=new ProcessBuilder("su","-c",COMMAND).start();
            if(over)return;
            BufferedReader in=new BufferedReader(new InputStreamReader(shell.getInputStream(),StandardCharsets.UTF_8));
            while(!over) {
                shell.getOutputStream().write('\n');shell.getOutputStream().flush();
                List<Heat.Zone> all=new ArrayList<>();
                String line;
                while((line=in.readLine())!=null&&!line.equals(".")) { Heat.Zone z=Heat.zone(line);if(z!=null&&all.size()<200)all.add(z); }
                if(line==null)break;
                long now=SystemClock.elapsedRealtime();
                Heat.zones(all,now);phone(context);
                synchronized(journal) { if(journal.length()<65536)journal.append(Heat.json(Heat.view(now),lines++%10==0)); }
                sleep(3000);
            }
        } catch(IOException|InterruptedException e) { /* No zones: the page shows the rest. */
        } finally { close(); }
    }
    void drain(Writer log) throws IOException {
        String text;
        synchronized(journal) { text=journal.toString();journal.setLength(0); }
        if(!text.isEmpty())log.write(text);
    }
    void finish() { over=true;close();interrupt(); }
    private void close() {
        java.lang.Process p=shell;
        if(p==null)return;
        try { p.getOutputStream().close(); } catch(IOException e) { /* Already closed. */ }
        p.destroy();
    }
}
