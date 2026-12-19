package dev.hardscan.radio;

import java.io.*;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import org.json.JSONObject;

public final class UiScreenTraceTest {
    private static Map<String,String> draw(RadioState.Snap s,int slot,boolean carriers) {
        Map<String,String> values=new LinkedHashMap<>();
        GraphPainter p=(GraphPainter)Proxy.newProxyInstance(GraphPainter.class.getClassLoader(),
            new Class[]{GraphPainter.class},(o,m,args)->{
                if(m.getName().equals("observation")) values.put((String)args[0],(String)args[1]);
                return 0f;
            });
        RadioGraph.draw(p,s,360,1,null,slot,carriers);
        return values;
    }

    private static void expect(boolean ok,String label) {
        if(!ok) throw new AssertionError(label);
    }

    public static void main(String[] args) throws Exception {
        RadioState.Snap s=new RadioState.Snap();
        s.fromModem=true; s.nowMs=1000;
        s.gps="PRIVATE_GPS";
        for(int i=0;i<2;i++) { s.sims[i].slot=i; s.sims[i].tech="LTE"; }
        s.sims[0].emMacTa=0; s.sims[0].emMacTaAt=1000; s.sims[0].rsrp=-101;
        Map<String,String> rendered=draw(s,0,false);
        expect("0".equals(rendered.get("ta_em")) && "-101".equals(rendered.get("rsrp")),"exact shown zero and dBm");
        expect(!rendered.toString().contains("PRIVATE_GPS"),"unrelated drawing is not observed");
        s.nowMs=5100;
        expect("0 ↺4с".equals(draw(s,0,false).get("ta_em")),"shown age preserved");
        expect("—".equals(draw(s,1,false).get("ta_em")),"other SIM remains dash");
        expect("—".equals(draw(s,0,true).get("cc0_rsrp")),"carrier notebook records missing fields");
        s.fromModem=false;
        expect("—".equals(draw(s,0,false).get("ta_em")),"source switch explicitly dash");
        expect(!UiScreenTrace.accepts("ta_em","42.98, 47.43"),"untrusted direct TA cannot contain coordinates");

        JSONObject values=new JSONObject().put("ta_em",entry("0",true)).put("ta_android",entry("—",false))
            .put("cc0_rsrp",entry("-100 ↺4с",false)).put("gps",entry("42.98, 47.43",true))
            .put("bler_ul",entry("PRIVATE TEXT",true));
        JSONObject meta=new JSONObject().put("sim",1).put("pane","overview").put("source","modem").put("taReason","shown")
            .put("gps","42.98,47.43").put("values",values);
        ScreenAudit audit=new ScreenAudit(); audit.start(); audit.accept(1000,meta.toString());
        StringWriter w=new StringWriter();audit.finish(w);
        java.nio.file.Path dir=Files.createTempDirectory("ui-record");
        File raw=dir.resolve("full.jsonl").toFile(), clean=dir.resolve("lte.jsonl").toFile(), journal=dir.resolve("journal.jsonl").toFile();
        Files.write(raw.toPath(),(w+"{\"source\":\"mtk.session\",\"timeMs\":1,\"result\":\"\"}\n").getBytes("UTF-8"));
        LteReport.write(raw,clean); UploadQueue.journal(raw,journal);
        for(File safe:new File[]{clean,journal}) {
            String line=Files.readAllLines(safe.toPath()).get(0);
            JSONObject screen=new JSONObject(line).getJSONObject("screen");
            JSONObject actual=screen.getJSONObject("values");
            expect(!line.contains("42.98") && !line.contains("PRIVATE") && actual.length()==3,"privacy allowlist");
            expect("0".equals(actual.getJSONObject("ta_em").getString("shown"))
                && "missing".equals(actual.getJSONObject("ta_android").getString("state"))
                && !actual.getJSONObject("ta_android").getBoolean("visible"),"shown state and visibility arrive in both exports");
        }
        Files.delete(clean.toPath());Files.delete(journal.toPath());Files.delete(raw.toPath());Files.delete(dir);
        System.out.println("PASS rendered TA/metrics, zero and dashes, reasons, visibility and sanitized display exports");
    }

    private static JSONObject entry(String shown,boolean visible) throws Exception {
        return new JSONObject().put("shown",shown).put("visible",visible);
    }
}
