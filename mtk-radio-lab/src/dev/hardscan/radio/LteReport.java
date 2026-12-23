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
            if (value instanceof Boolean) dst.put(key, value);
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

    private static final String RAW_DSP = "mtk.live.raw_dsp_status";

    static void writeRawDspStatus(Writer out, RawTee raw) throws IOException, JSONException {
        RawTee.DspStatus value = raw == null ? null : raw.dspStatus();
        JSONObject row = new JSONObject().put("source", RAW_DSP)
            .put("status", value == null ? "not_created" : value.status)
            .put("retainedFrames", value == null ? 0 : value.retainedFrames);
        if (value != null && value.reason != null)
            row.put("reason", value.reason).put("firstOmittedAtMs", value.atMs)
                .put("firstOmittedArchiveOffsetBytes", value.archiveOffset);
        writeRow(out, row);
    }

    static JSONObject cleanRawDspStatus(JSONObject src) throws JSONException {
        String status = src.optString("status");
        if (!"retained".equals(status) && !"absent".equals(status)
                && !"cutoff".equals(status) && !"not_created".equals(status)) return null;
        JSONObject row = boundedCounters(src, "retainedFrames");
        if (!row.has("retainedFrames")) return null;
        if ("cutoff".equals(status)) {
            String reason = src.optString("reason");
            if (!"dsp_budget".equals(reason) && !"frame_size".equals(reason)
                    && !"archive_limit".equals(reason) && !"incomplete_frame".equals(reason)) return null;
            JSONObject cutoff = boundedCounters(src, "firstOmittedAtMs firstOmittedArchiveOffsetBytes");
            if (cutoff.length() != 2) return null;
            row.put("reason", reason).put("firstOmittedAtMs", cutoff.get("firstOmittedAtMs"))
                .put("firstOmittedArchiveOffsetBytes", cutoff.get("firstOmittedArchiveOffsetBytes"));
        }
        return row.put("source", RAW_DSP).put("status", status);
    }

    private static JSONObject boundedCounters(JSONObject src, String keys) throws JSONException {
        JSONObject row = new JSONObject();
        for (String key : keys.split(" ")) {
            Object value = src.opt(key);
            if (value instanceof Integer || value instanceof Long) {
                long n = ((Number)value).longValue();
                if (n >= 0 && n <= 0xffffffffL) row.put(key, n);
            }
        }
        return row;
    }

    /** Extract only typed, non-identifying diagnostics, never the original OTA object. */
    static JSONObject radioOta(JSONObject src) throws JSONException {
        int sim=src.optInt("sim",-1);
        String module=src.optString("module");
        if ((sim!=1 && sim!=2) || !module.matches(sim==1?"0x2d[68ae]":"0x2d[79bf]")) return null;
        JSONObject row=boundedCounters(src,"elapsedMs");
        if (!row.has("elapsedMs")) return null;
        JSONObject sib=src.optJSONObject("sib2");
        if (sib!=null && "0x2bd".equals(src.optString("type"))) {
            int earfcn=src.optInt("earfcn",-1), pci=src.optInt("pci",-1);
            if (earfcn<0 || earfcn>=65535 || pci<0 || pci>503) return null;
            JSONObject safe=fields(sib,"preambles preamblesGroupA powerRampingStepDb preambleInitialTargetDbm preambleTransMax "
                +"raResponseWindowSf macContentionResolutionSf maxHarqMsg3Tx modificationPeriodCoeff defaultPagingCycleRf "
                +"rootSequenceIndex prachConfigIndex highSpeedFlag zeroCorrelationZone prachFreqOffset referenceSignalPowerDbm pB nSB "
                +"puschHoppingOffset enable64QAM groupHopping groupAssignmentPusch sequenceHopping cyclicShift deltaPucchShift "
                +"nRbCqi nCsAn n1PucchAn p0NominalPuschDbm p0NominalPucchDbm deltaPreambleMsg3Db extendedCp "
                +"t300 t301 t310 n310 t311 n311 ulEarfcn ulBandwidthRb additionalSpectrumEmission timeAlignmentTimerSf");
            return safe.length()>0 ? row.put("source","mtk.live.lte_sib2_config").put("sim",sim)
                .put("earfcn",earfcn).put("pci",pci).put("sib2",safe) : null;
        }
        JSONObject common=src.optJSONObject("targetRach");
        if (common!=null && "0x2bf".equals(src.optString("type"))) {
            int earfcn=src.optInt("targetEarfcn",-1), pci=src.optInt("targetPci",-1);
            if (earfcn<0 || earfcn>=65535 || pci<0 || pci>503) return null;
            return row.put("source","mtk.live.lte_handover_rach_config").put("sim",sim).put("earfcn",earfcn).put("pci",pci)
                .put("targetRach",fields(common,"powerRampingStepDb preambleInitialTargetDbm preambleTransMax raResponseWindowSf "
                    +"macContentionResolutionSf rootSequenceIndex prachConfigIndex referenceSignalPowerDbm extendedCp dedicatedPreamble"));
        }
        if ("0x2c2".equals(src.optString("type")) && "UE Information Response".equals(src.optString("msg"))) {
            int n=src.optInt("rachPreambles",-1);
            Object contention=src.opt("rachContention");
            boolean r9=n>=1 && n<=200 && contention instanceof Boolean;
            if (r9) row.put("preambleTxCount",n).put("contentionDetected",contention);
            // R11 connEstFailReport stays apart from the R9 counters; its cell and neighbours are not exported.
            int cef=src.optInt("cefPreambles",-1), since=src.optInt("cefSinceS",-1);
            Object cefContention=src.opt("cefContention"), maxTx=src.opt("cefMaxTxPower");
            boolean r11=cef>=1 && cef<=200 && since>=0 && since<=172800
                && cefContention instanceof Boolean && maxTx instanceof Boolean;
            if (r11) row.put("connEstFail",new JSONObject().put("preambleTxCount",cef).put("contentionDetected",cefContention)
                .put("maxTxPowerReached",maxTx).put("sinceFailureS",since));
            if (r9 || r11) return row.put("source",r9?"mtk.live.lte_rach_ue_history":"mtk.live.lte_conn_est_fail_history").put("sim",sim);
        }
        return null;
    }

    static JSONObject rrcState(JSONObject src) throws JSONException {
        JSONObject row=fields(src,"sim elapsedMs sincePrevMs setupMs setupFailed series attempt afterFailures reestablishMs reselection earfcn pci");
        if (!Integer.valueOf(1).equals(row.opt("sim")) && !Integer.valueOf(2).equals(row.opt("sim"))) return null;
        for (String key : new String[]{"state","from"}) {
            String state=src.optString(key);
            if ("?1".equals(state) || state.matches("INACTIVE|IDLE|CONNECTING|CONNECTED|RELEASING")) row.put(key,state);
        }
        String cause=src.optString("cause"), purpose=src.optString("purpose");
        if (cause.matches("0x[0-9a-f]{2}")) row.put("cause",cause);
        if (purpose.matches("ответ на вызов из сети|данные|сигнализация|голос|0x[0-9a-f]{2}")) row.put("purpose",purpose);
        return row.has("state") ? row.put("source","mtk.live.lte_rrc_state") : null;
    }

    private static void writeRow(Writer out, JSONObject row) throws IOException {
        out.write(row.toString());
        out.write('\n');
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
                if ("mtk.live.ota".equals(tag)) {
                    JSONObject safe=radioOta(src);
                    if (safe!=null) { writeRow(out,safe); rows++; }
                    continue;
                }
                if ("mtk.live.lte_rrc_state".equals(tag)) {
                    JSONObject safe=rrcState(src);
                    if (safe!=null) { writeRow(out,safe); rows++; }
                    continue;
                }
                if (RAW_DSP.equals(tag)) {
                    JSONObject diagnostic = cleanRawDspStatus(src);
                    if (diagnostic != null) writeRow(out, diagnostic);
                    continue;
                }
                if ("mtk.live.lte_em_mac_ta".equals(tag)) {
                    JSONObject em=boundedCounters(src,"elapsedMs earfcn pci ta");
                    if (em.length()==4 && em.getLong("earfcn")<65535 && em.getLong("pci")<=503 && em.getLong("ta")<=1282) {
                        int sim=src.optInt("sim",-1);
                        if (sim==1 || sim==2) em.put("sim",sim);
                        writeRow(out,em.put("source",tag));
                        rows++;
                    }
                    continue;
                }
                if (tag.startsWith("mtk.live.ui_state")) {
                    JSONObject screen=UiScreenTrace.export(src);
                    if (screen!=null) { writeRow(out,screen); if ("mtk.live.ui_state".equals(tag)) rows++; }
                    continue;
                }
                String keys;
                switch (tag) {
                    case "mtk.live.lte_cell_identity": keys = "cc band earfcn pci dlBwKHz ulBwKHz"; break;
                    case "mtk.live.lte_em_phy": keys = "earfcn pci dlRb ulRb pmi0 modCw0Code modCw1Code ulMcs ulModCode ulBlocks ulRetxBlocks enbTxPorts puschDbm pucchDbm srsDbm prachDbm phrDb"; break;
                    case "mtk.live.ims_em_sip": keys = "uplink response method status"; break;
                    case "mtk.live.ims_em_report": keys = "periodMs lossRate jitter roundTrip"; break;
                    case "mtk.live.ims_em_codec": keys = "type rate payloadType"; break;
                    case "mtk.live.ims_em_sent": case "mtk.live.ims_em_received": keys = "durationMs packets lost bytes meanJitter maxDelta"; break;
                    case "mtk.live.lte_serving_meas": keys = "earfcn pci rsrp rsrq rssi sinr"; break;
                    case "mtk.live.lte_throughput": keys = "dlBps ulBps"; break;
                    case "mtk.live.lte_ul_stats": keys = "bps blerPct iblerPct"; break;
                    case "mtk.live.lte_power_headroom": keys = "reports phDb minDb maxDb meanDb"; break;
                    case "mtk.live.lte_rlc_ul": keys = "periodMs unrecoverable rbs grants grantBytes sentBytes bufferMaxBytes retxPct"; break;
                    case "mtk.live.lte_bsr": keys = "bsrType triggerMask extended lcg0Index lcg1Index lcg2Index lcg3Index"; break;
                    case "mtk.live.lte_mac_ul_grant": keys = "version periodMs grants grantBytes sentBytes pendingBytes paddingBsr normalBsr periodicBsr cancelledBsr"; break;
                    case "mtk.live.lte_rach_outcome": keys = "earfcn pci preambleTxCount resultCode contentionBased rarReceived"; break;
                    case "mtk.live.lte_rach_attempt": keys = "reasonCode resultCode preambleTxCount"; break;
                    case "mtk.live.lte_rlf": keys = "count causeCode otherCode"; break;
                    case "mtk.live.lte_handover_failure": keys = "fromEarfcn toEarfcn toPci causeCode"; break;
                    case "mtk.live.lte_rar_ta": keys = "earfcn pci ta taMeters"; break;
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
                        if (!ca) {
                            for (String key : new String[]{"rssiRx","rsrpRx","sinrRx"}) {
                                JSONArray a = item.optJSONArray(key);
                                if (a != null) safe.put(key, antennas(a));
                            }
                            Object ul=item.opt("ulEarfcn");
                            if (ul instanceof Integer && (int)ul>=18000 && (int)ul<65535)
                                safe.put("ulEarfcn",ul);
                            JSONArray cqi=item.optJSONArray("cqi");
                            if(cqi!=null) {
                                JSONArray cw=new JSONArray();
                                for(int k=0;k<Math.min(2,cqi.length());k++) {
                                    Object q=cqi.opt(k);
                                    cw.put(q instanceof Integer&&(int)q>=0&&(int)q<=15?q:JSONObject.NULL);
                                }
                                safe.put("cqi",cw);
                            }
                        }
                        clean.put(safe);
                    }
                    dst.put(name, clean);
                }
                writeRow(out, dst);
                rows++;
            }
            if (!ended || rows == 0) throw new IOException("Нет завершённого LTE-отчёта");
        }
    }
}
