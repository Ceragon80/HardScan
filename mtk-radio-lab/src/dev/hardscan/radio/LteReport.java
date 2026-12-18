package dev.hardscan.radio;

import java.io.*;
import org.json.*;

/** Rebuild every object. Never copy arbitrary JSON, strings, identifiers or session metadata. */
final class LteReport {
    private static JSONObject fields(JSONObject src, String keys) throws JSONException {
        JSONObject dst = new JSONObject();
        for (String key : keys.split(" ")) {
            Object value = src.opt(key);
            if (value instanceof Number && Math.abs(((Number)value).doubleValue()) <= 4294967295L)
                dst.put(key, value);
            if ("measured".equals(key) && value instanceof Boolean) dst.put(key, value);
        }
        return dst;
    }

    // Four physical receiver positions. Never compact gaps or copy arbitrary JSON.
    static JSONArray antennas(JSONArray input) throws JSONException {
        JSONArray result = new JSONArray();
        for (int i = 0; i < Math.min(4, input.length()); i++) {
            Object v = input.opt(i);
            result.put(v instanceof Number && Math.abs(((Number)v).doubleValue()) <= 254
                    && ((Number)v).doubleValue() == ((Number)v).intValue() ? v : JSONObject.NULL);
        }
        return result;
    }

    static void write(File input, File output) throws IOException, JSONException {
        boolean ended = false;
        int rows = 0;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(input), "UTF-8"));
             Writer out = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(output), "UTF-8"))) {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                if (ended) throw new IOException("Данные после конца записи");
                JSONObject src = new JSONObject(line);
                String tag = src.optString("source");
                if ("mtk.session".equals(tag)) {
                    ended = src.has("result") && src.opt("timeMs") instanceof Number;
                    continue;
                }
                String keys;
                switch (tag) {
                    case "mtk.live.lte_cell_identity": keys = "cc band earfcn pci dlBwKHz ulBwKHz"; break;
                    case "mtk.live.lte_bsr": keys = "bsrType triggerMask extended lcg0Index lcg1Index lcg2Index lcg3Index"; break;
                    case "mtk.live.lte_tx_power": keys = "dspTraceId puschDbm pucchDbm"; break;
                    case "mtk.live.lte_pdsch_stats": keys = "cellIndex codeword bps tb blerPct iblerPct"; break;
                    case "mtk.live.lte_ca_config":
                    case "mtk.live.lte_cc_meas": keys = ""; break;
                    default: continue;
                }
                JSONObject dst = fields(src, ("sim elapsedMs " + keys).trim());
                if (!Integer.valueOf(1).equals(dst.opt("sim")) && !Integer.valueOf(2).equals(dst.opt("sim"))) continue;
                dst.put("source", tag);
                boolean ca = tag.endsWith("ca_config");
                if (ca || tag.endsWith("cc_meas")) {
                    if (ca) dst.put("pcell", fields(src.getJSONObject("pcell"), "band earfcn pci"));
                    String name = ca ? "scells" : "carriers";
                    JSONArray items = src.getJSONArray(name), clean = new JSONArray();
                    for (int i = 0; i < items.length(); i++) {
                        JSONObject item = items.getJSONObject(i);
                        JSONObject safe = fields(item, ca ? "index band earfcn pci" :
                            "cc earfcn pci measured rsrp rsrq sinr rank tm");
                        if (!ca) for (String key : new String[]{"rssiRx","rsrpRx","sinrRx"}) {
                            JSONArray a = item.optJSONArray(key);
                            if (a != null) safe.put(key, antennas(a));
                        }
                        clean.put(safe);
                    }
                    dst.put(name, clean);
                }
                out.write(dst.toString());
                out.write('\n');
                rows++;
            }
            if (!ended || rows == 0) throw new IOException("Нет завершённого LTE-отчёта");
        }
    }
}
