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
        Files.delete(in.toPath()); Files.delete(out.toPath()); Files.delete(dir);
        System.out.println("PASS GateWriter, two SIMs, whitelist and five invalid inputs");
    }
}
