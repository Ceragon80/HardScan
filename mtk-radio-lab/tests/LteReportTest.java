package dev.hardscan.radio;

import java.io.*;
import java.nio.file.*;
import java.util.List;
import org.json.JSONObject;

public class LteReportTest {
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("radio-test");
        File in = dir.resolve("live-1.jsonl").toFile(), out = dir.resolve("report.jsonl").toFile();
        String end = "{\"source\":\"mtk.session\",\"result\":\"PRIVATE\",\"timeMs\":123}\n";
        GateWriter gate = new GateWriter();
        gate.write("{\"source\":\"mtk.live.app\",\"apn\":\"PRIVATE\"}\n");
        gate.endHeader();
        gate.open(in);
        gate.write("{\"source\":\"mtk.live.lte_cell_identity\",\"sim\":1,\"eci\":123456,\"dlBwKHz\":15000,\"tac\":5,\"pci\":21}\n");
        gate.write("{\"source\":\"mtk.live.lte_ca_config\",\"sim\":1,\"pcell\":{\"pci\":21,\"gps\":\"PRIVATE\"},\"scells\":[{\"index\":1,\"earfcn\":3250,\"imsi\":\"PRIVATE\"}]}\n");
        gate.write("{\"source\":\"mtk.live.lte_cc_meas\",\"sim\":2,\"carriers\":[{\"cc\":0,\"measured\":true,\"rsrp\":-99,\"pci\":\"PRIVATE\"}]}\n");
        gate.write("{\"source\":\"mtk.live.lte_pdsch_stats\",\"sim\":2,\"cellIndex\":1,\"bps\":20,\"tb\":3,\"elapsedMs\":42,\"apn\":\"PRIVATE\"}\n");
        gate.write("{\"source\":\"mtk.live.sip\",\"msg\":\"PRIVATE\"}\n");
        gate.write("{\"source\":\"mtk.live.lte_tx_power\",\"sim\":2,\"dspTraceId\":5837,\"puschDbm\":0,\"pucchDbm\":-4,\"elapsedMs\":42,\"eci\":123}\n");
        gate.write("{\"source\":\"mtk.live.lte_bsr\",\"sim\":1,\"bsrType\":1,\"lcg3Index\":0,\"extended\":1,\"elapsedMs\":43,\"imsi\":\"PRIVATE\"}\n");
        gate.write(end);
        gate.closeTarget();
        gate.write("discard during monitoring\n");
        LteReport.write(in, out);
        List<String> rows = Files.readAllLines(out.toPath());
        String data = rows.toString();
        if (rows.size()!=6 || data.contains("PRIVATE") || data.contains("eci") || data.contains("tac")
            || new JSONObject(rows.get(0)).getInt("dlBwKHz")!=15000
            || new JSONObject(rows.get(1)).getJSONArray("scells").getJSONObject(0).getInt("earfcn")!=3250
            || new JSONObject(rows.get(2)).getJSONArray("carriers").getJSONObject(0).getInt("rsrp")!=-99
            || new JSONObject(rows.get(3)).getInt("sim")!=2 || new JSONObject(rows.get(3)).getInt("tb")!=3
            || new JSONObject(rows.get(4)).getInt("puschDbm")!=0 || new JSONObject(rows.get(4)).getInt("pucchDbm")!=-4
            || new JSONObject(rows.get(5)).getInt("lcg3Index")!=0)
            throw new AssertionError(data);
        // A genuine RawTee cutoff goes through the same GateWriter and export used on device.
        in.delete();
        File rawFile = dir.resolve("raw.gz").toFile();
        byte[] dsp = {(byte)0xac,(byte)0xca,(byte)0xef,0x10,0,0,0,0,0x10,(byte)0x96,0,0,0,0,0,0};
        gate.open(in);
        gate.write(rows.get(0) + "\n");
        try (RawTee raw = new RawTee(new ByteArrayInputStream(dsp))) {
            raw.target(rawFile, 0, 40);
            while (raw.read() != -1) { }
            raw.finish();
            LteReport.writeRawDspStatus(gate, raw);
        }
        gate.write("{\"source\":\"mtk.live.raw_dsp_status\",\"status\":\"cutoff\",\"reason\":\"PRIVATE\",\"retainedFrames\":0}\n");
        gate.write(end);
        gate.closeTarget();
        LteReport.write(in, out);
        List<String> diagnostics = Files.readAllLines(out.toPath());
        JSONObject dspStatus = new JSONObject(diagnostics.get(1));
        if (diagnostics.size() != 2 || diagnostics.toString().contains("PRIVATE") || dspStatus.has("sim")
                || !"cutoff".equals(dspStatus.getString("status")) || !"dsp_budget".equals(dspStatus.getString("reason"))
                || dspStatus.getLong("retainedFrames") != 0 || dspStatus.getLong("firstOmittedArchiveOffsetBytes") != 0
                || dspStatus.getLong("firstOmittedAtMs") < 0) throw new AssertionError(diagnostics.toString());
        Files.delete(rawFile.toPath());
        for (String invalid : new String[]{"", rows.get(0), end, rows.get(0)+"\n"+end+"{}\n", "broken\n"+end}) {
            Files.write(in.toPath(), invalid.getBytes("UTF-8"));
            try { LteReport.write(in,out); throw new AssertionError("accepted invalid input"); }
            catch (IOException | org.json.JSONException expected) {}
        }
        File journal=dir.resolve("journal.jsonl").toFile();
        Files.write(in.toPath(),(
            "{\"source\":\"mtk.live.ota\",\"sim\":2,\"module\":\"0x2d7\",\"type\":\"0x2bd\",\"elapsedMs\":42,\"earfcn\":525,\"pci\":54,\"hex\":\"PRIVATE\",\"sib2\":{\"preambleTransMax\":10,\"extendedCp\":false,\"imsi\":123}}\n"
            +"{\"source\":\"mtk.live.ota\",\"sim\":2,\"module\":\"0x2d7\",\"type\":\"0x2c2\",\"msg\":\"UE Information Response\",\"elapsedMs\":44,\"rachPreambles\":2,\"rachContention\":false,\"earfcn\":525,\"hex\":\"PRIVATE\"}\n"
            +"{\"source\":\"mtk.live.ota\",\"sim\":1,\"module\":\"0x2d7\",\"type\":\"0x2c2\",\"msg\":\"UE Information Response\",\"elapsedMs\":44,\"rachPreambles\":3,\"rachContention\":true}\n"
            +"{\"source\":\"mtk.live.lte_rrc_state\",\"sim\":2,\"state\":\"CONNECTED\",\"from\":\"CONNECTING\",\"setupMs\":48,\"purpose\":\"PRIVATE\"}\n"
            +"{\"source\":\"mtk.live.lte_ul_stats\",\"sim\":2,\"bps\":0,\"blerPct\":9}\n"
            +"{\"source\":\"mtk.live.lte_em_phy\",\"sim\":2,\"pmi0\":0,\"dlRb\":3}\n"
            +"{\"source\":\"mtk.live.lte_cc_meas\",\"sim\":2,\"carriers\":[{\"cc\":0,\"ulEarfcn\":18525,\"cqi\":[255,0]}]}\n"
            +"{\"source\":\"mtk.live.lte_rach_outcome\",\"sim\":2,\"contentionBased\":true,\"rarReceived\":false}\n"+end
            ).getBytes("UTF-8"));
        LteReport.write(in,out); UploadQueue.journal(in,journal);
        for (File f : new File[]{out,journal}) {
            List<String> got=Files.readAllLines(f.toPath());
            JSONObject config=new JSONObject(got.get(0)).getJSONObject("sib2");
            JSONObject history=new JSONObject(got.get(1));
            JSONObject rrc=new JSONObject(got.get(2));
            if (got.toString().contains("PRIVATE") || got.toString().contains("imsi") || history.has("earfcn")
                    || config.getBoolean("extendedCp") || config.getInt("preambleTransMax")!=10
                    || history.getBoolean("contentionDetected") || history.getInt("preambleTxCount")!=2
                    || !"CONNECTING".equals(rrc.getString("from")) || new JSONObject(got.get(3)).getLong("bps")!=0
                    || new JSONObject(got.get(4)).getInt("pmi0")!=0
                    || !new JSONObject(got.get(6)).getBoolean("contentionBased")
                    || new JSONObject(got.get(6)).getBoolean("rarReceived"))
                throw new AssertionError(got.toString());
        }
        JSONObject cc=new JSONObject(Files.readAllLines(out.toPath()).get(5)).getJSONArray("carriers").getJSONObject(0);
        if (cc.getInt("ulEarfcn")!=18525 || !cc.getJSONArray("cqi").isNull(0) || cc.getJSONArray("cqi").getInt(1)!=0)
            throw new AssertionError(cc.toString());
        Files.delete(journal.toPath());
        Files.delete(in.toPath()); Files.delete(out.toPath()); Files.delete(dir);
        System.out.println("PASS GateWriter, two SIMs, whitelist and five invalid inputs");
    }
}
