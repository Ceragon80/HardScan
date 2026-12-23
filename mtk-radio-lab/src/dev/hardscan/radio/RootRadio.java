package dev.hardscan.radio;

import java.io.*;
import java.util.regex.*;
import java.util.concurrent.*;
import org.json.*;

final class RootRadio {
    private static final Pattern RECORD = Pattern.compile("\\{([^{}]*mConnectionStatus=[^{}]*)\\}");
    private static final Pattern FIELD = Pattern.compile("\\b(mConnectionStatus|mNetworkType|mBand|mDownlinkChannelNumber|mUplinkChannelNumber|mCellBandwidthDownlinkKhz|mCellBandwidthUplinkKhz|mPhysicalCellId)=([^,}]+)");
    private static final Pattern PHONE = Pattern.compile("Phone Id[=: ]+(\\d+)", Pattern.CASE_INSENSITIVE);
    /** True when su gives uid 0. Waits while the root manager asks the user; not for the UI thread. */
    static boolean available() {
        Process p=null;
        try {
            p=new ProcessBuilder("su","-c","id -u").redirectErrorStream(true).start();
            if(!p.waitFor(40,TimeUnit.SECONDS))return false;
            try(BufferedReader r=new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                for(String l;(l=r.readLine())!=null;)if(l.trim().equals("0"))return true;
            }
        } catch(IOException e) { /* No su in the system. */
        } catch(InterruptedException e) { Thread.currentThread().interrupt();
        } finally { if(p!=null)p.destroyForcibly(); }
        return false;
    }
    // Filter on the device. Never persist the full registry dump.
    static JSONObject snapshot(boolean inventory) throws Exception {
        String command = "id -u; " + (inventory ?
            "getprop ro.board.platform; getprop gsm.version.baseband; for n in ttyC0 ccci_md_log_ctrl ccci_raw_mdm ccci_ccb_md_monitor ccci_ccb_dhl; do [ ! -e /dev/$n ] || echo node=$n; done; " : "") +
            "dumpsys -t 5 telephony.registry | grep -Ei '^[[:space:]]*(Phone Id[=: ]|mPhysicalChannelConfigs?[[:space:]]*=)'";
        Process process = new ProcessBuilder("su","-c",command).redirectErrorStream(true).start();
        FutureTask<String> read = new FutureTask<>(() -> {
            StringBuilder text = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line=reader.readLine())!=null) if(text.length()<131072) text.append(line).append('\n');
            }
            return text.toString();
        });
        Thread drain = new Thread(read); drain.setDaemon(true); drain.start();
        try {
            if(!process.waitFor(18,TimeUnit.SECONDS)) throw new IOException("Истекло время ожидания su");
            String[] lines=read.get(2,TimeUnit.SECONDS).split("\n");
            if(lines.length==0 || !lines[0].trim().equals("0")) throw new IOException("Root не предоставлен");
            JSONObject result=new JSONObject(); JSONArray carriers=new JSONArray(), nodes=new JSONArray();
            result.put("source","root.telephony.registry").put("root",true).put("carriers",carriers);
            int slot=-1, configLines=0;
            for(int i=1;i<lines.length;i++){
                String line=lines[i].trim();
                if(inventory && i==1) result.put("platform",line);
                if(inventory && i==2) result.put("baseband",line);
                if(line.startsWith("node=")) nodes.put(line.substring(5));
                Matcher phone=PHONE.matcher(line);
                if(phone.find()) slot=Integer.parseInt(phone.group(1));
                if(!line.startsWith("mPhysicalChannelConfig")) continue;
                configLines++;
                Matcher records=RECORD.matcher(line);
                while(records.find()){
                    JSONObject cell=new JSONObject(); cell.put("slot",slot>=0?slot:JSONObject.NULL);
                    Matcher fields=FIELD.matcher(records.group(1));
                    while(fields.find()){
                        String value=fields.group(2).trim();
                        cell.put(fields.group(1),value.equals("2147483647")||value.equals("-1")?JSONObject.NULL:value);
                    }
                    carriers.put(cell);
                }
            }
            if(inventory) result.put("nodes",nodes);
            result.put("configLines",configLines).put("exit",process.exitValue());
            return result;
        } finally {process.destroyForcibly(); read.cancel(true);}
    }
}
