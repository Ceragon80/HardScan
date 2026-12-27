package dev.hardscan.radio;

import org.json.JSONException;
import org.json.JSONObject;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;
import java.util.regex.Pattern;

/** Only explicitly selected measurements formatted by the renderer; no free text or GPS. */
final class UiScreenTrace {
    private static final Set<String> METRICS=new HashSet<>(Arrays.asList(
        "mod_share_dl0","mod_share_dl1","mod_share_dl2","mod_share_dl3","mod_share_ul0","mod_share_ul1","mod_share_ul2","mod_share_ul3","ta_icd","ta_rar","ta_em","ta_unassigned","ta_android","ta_gsm",
        "rsrp","rsrq","sinr","rssi","rsrq_rx0","rsrq_rx1","rb_dl","rb_ul","pmi0","rank1_use","rank2_use","rank3_use","rank4_use","cqi","cqi0","cqi1","ri","tm","bler_dl","bler_ul",
        "mcs_dl","mod_dl","mcs_ul","mod_ul","ul_retx","mod_cw0","mod_cw1","enb_tx","pusch","pucch","ul_pusch","ul_srs","ul_phr","ul_pcmax","rlc_dl","pdcp_dl","pdcp_ul","pdcp_ul_wait","ul_antennas","two_cw","pdcch_cce","phich_nack","phich_counts","handover_ms","sr_counts","sr_tx","sr_period","sr_failed","scell_activation","scell_active","scell_count","dl","ul","rsrp_rx","sinr_rx","rssi_rx","bw",
        "cw0_bps","cw1_bps","cw0_bler","cw1_bler","channel","dl_freq",
        "unbound_cc0_cw0_bps","unbound_cc0_cw1_bps","unbound_cc0_cw0_bler","unbound_cc0_cw1_bler",
        "rlc_retx","tx_phr","path_loss","ul_grants","ul_bytes","ul_pending","bsr_counts","bsr_lcg",
        "volte_latency","volte_jitter","volte_loss",
        "rach_initial_power","rach_current_power","rach_max_preambles","rach_power_step","rach_preambles","rach_access_delay","rach_cr_timer","rach_rar_window",
        "tx_dbm","rlt","rxlev_full","rxqual_full","rx1_level","rx1_ci","ta_2g","rscp","ecno","ss_rsrp","ss_rsrq","ss_sinr","rxlev","rxqual","ci"));
    private static final Pattern VALUE=Pattern.compile(
        "(?:[0-9 .,:+/%<~—−≈↺()\u00b7-]|повтор|QPSK|(?:16|64|256)QAM|ms|dBm|dB|Mbps|MHz|дБм|дБ|Мбит/с|бит/с|МГц|м|Б|с){1,64}");

    /** numberOfPreamblesSent is 1..200 in TS 36.331. */
    private static final String PREAMBLES="(?:[1-9]|[1-9][0-9]|1[0-9][0-9]|200)";
    private static final String REPORT="[0-2][0-9]:[0-5][0-9]:[0-5][0-9] · "+PREAMBLES+" · (?:да|нет)";

    static boolean accepts(String key,String shown) {
        switch(key) {
            case "ca_configured_count": case "ca_receiving_count":
                return shown!=null&&(ExpertLte.NA.equals(shown)||shown.matches("[0-7]"));
            case "gprs_tfi_dl": case "gprs_tfi_ul":
                return shown!=null&&(ExpertLte.NA.equals(shown)||shown.matches("[0-9]{1,2}"));
            case "gprs_llc_dl": case "gprs_llc_ul":
                return shown!=null&&(ExpertLte.NA.equals(shown)||shown.matches("[0-9]{1,4}\\.[0-9] Kbps"));
            case "ambr":
                return shown!=null&&(ExpertLte.NA.equals(shown)||shown.matches("[0-9.]{1,8} [kM]bps / [0-9.]{1,8} [kM]bps( ↺ [0-3][0-9]\\.[01][0-9])?"));
            case "ue_bands":
                return shown!=null&&(ExpertLte.NA.equals(shown)||shown.matches("[0-9]{1,3}(,[0-9]{1,3}){0,63}( ↺ [0-3][0-9]\\.[01][0-9])?"));
            case "rach_ue_history":
                return shown!=null&&(ExpertLte.NA.equals(shown)||shown.matches(
                    PREAMBLES+" · (?:коллизия была|без коллизии) · [0-9]{1,12} с назад"));
            case "rach_r9_1": case "rach_r9_2": case "rach_r9_3": case "rach_r9_4":
                return shown!=null&&(ExpertLte.NA.equals(shown)||shown.matches(REPORT));
            case "rach_last_rlf":
                return shown!=null&&(ExpertLte.NA.equals(shown)||shown.matches("[0-2][0-9]:[0-5][0-9]:[0-5][0-9] · ("+String.join("|",IcdScan.RLF_CAUSE)+"|Mobility from LTE failure)"));
            case "rach_sib2_source":
                return shown!=null&&shown.matches("n/a|эта запись|команда хэндовера|сохранён [0-3][0-9]\\.[01][0-9] [0-2][0-9]:[0-5][0-9]");
            case "rach_r11_1": case "rach_r11_2":
                return shown!=null&&(ExpertLte.NA.equals(shown)||shown.matches(REPORT+" · (?:да|нет) · [0-9]{1,6} с"));
            case "cc0_bandwidth_source": return oneOf(shown,"n/a","Android","модем");
            case "cc0_ul_hopping": case "cc1_ul_hopping": case "cc2_ul_hopping": case "cc3_ul_hopping": case "cc4_ul_hopping":
                return shown!=null&&shown.matches("n/a|(?:Off|On)( ↺[0-9]{1,5}(?:с|м))?");
            case "rach_result": return oneOf(shown,"n/a","Success","Failure","Failure at MSG2","CR timer expired","CR failure","Aborted");
            case "rach_ra_rnti": return shown!=null&&shown.matches("n/a|(?:10|[1-9])(?: / (?:10|[1-9])){0,2}( ↺)?");
            case "rach_prach_config": return shown!=null&&shown.matches("n/a|[0-9]{1,2}( ↺)?");
            case "rach_preamble_index": return shown!=null&&shown.matches("n/a|[0-9]{1,2}( · выделенная)?");
            case "rach_type": return oneOf(shown,"n/a","Contention Based","Contention Free");
            case "rach_reason": return oneOf(shown,"n/a","RRC Reestablishment")||java.util.Arrays.asList(DmfRach.REASON).contains(shown);
            case "rach_mac_status": return shown!=null&&shown.matches("Последняя попытка · [0-2][0-9]:[0-5][0-9]:[0-5][0-9]")||oneOf(shown,"n/a","Shown","Кадр MAC модема","No MAC report","Report stale","Connection changed","PCell unconfirmed","Different PCell");
        }
        String base=key.matches("cc[0-7]_[a-z0-9_]+")?key.substring(4):key;
        if(key.matches("cc[0-7]_(ul_)?bandwidth"))
            return shown!=null && (ExpertLte.NA.equals(shown) || shown.matches("(B[0-9]{1,3}|n/a) / ([0-9]{1,3}(\\.[0-9])? MHz|n/a)"));
        if(key.matches("cc[0-7]_ca_(config|meas|rx)")) {
            if(ExpertLte.NA.equals(shown))return true;
            return (key.endsWith("_config") && shown!=null && shown.matches("Настроена|Включена|Выключена"))
                || (key.endsWith("_meas") && "Измерена".equals(shown))
                || (key.endsWith("_rx") && shown!=null && shown.matches("Приём PDSCH|Нет блоков"));
        }
        if(!METRICS.contains(base) || shown==null || shown.length()>64 || !ExpertLte.NA.equals(shown) && !VALUE.matcher(shown).matches()) return false;
        return !oneOf(base,"ta_em","ta_unassigned") || shown.matches("—|n/a|[0-9]{1,4}( ↺[0-9]+с)?");
    }

    static String state(String shown) {
        return shown.contains("↺") ? "last" : ("—".equals(shown)||ExpertLte.NA.equals(shown)) ? "missing" : shown.contains("—") ? "partial" : "value";
    }

    private static boolean expertPane(String pane) {
        for(String page:ExpertGsm.KEYS)if(pane.equals("gsm_"+page))return true;
        for(String page:ExpertUmts.KEYS)if(pane.equals("umts_"+page))return true;
        for(String page:ExpertNr.KEYS)if(pane.equals("nr_"+page))return true;
        for(String page:ExpertNr.NSA_KEYS)if(pane.equals("nsa_"+page))return true;
        for(String page:ExpertLte.KEYS)if(pane.equals("lte_"+page))return true;
        return false;
    }

    private static boolean oneOf(String value,String... choices) {
        for(String choice:choices) if(choice.equals(value)) return true;
        return false;
    }

    static JSONObject export(JSONObject row) throws JSONException {
        String tag=row.optString("source");
        if("mtk.live.ui_state_overflow".equals(tag)) {
            long loss=row.optLong("dropped",-1);
            long at=row.optLong("elapsedMs",-1);
            return loss>0 && loss<=Integer.MAX_VALUE && at>=0 ? new JSONObject().put("source",tag)
                .put("elapsedMs",at).put("dropped",loss) : null;
        }
        if(!"mtk.live.ui_state".equals(tag)) return null;
        JSONObject s=row.optJSONObject("screen");
        if(s==null) return null;
        long at=row.optLong("elapsedMs",-1);
        int sim=s.optInt("sim",-1);
        String pane=s.optString("pane"), source=s.optString("source"), why=s.optString("taReason");
        if(at<0 || sim<1 || sim>2 || !oneOf(pane,"overview","carriers") && !expertPane(pane)
                || !oneOf(source,"modem","android_waiting","android_stale","android_only")) return null;
        JSONObject safe=new JSONObject().put("sim",sim).put("pane",pane).put("source",source);
        if(oneOf(why,"shown","last_value","not_modem","not_lte","no_confirmed_report","connection_changed",
                "pcell_unconfirmed","ta_stopped","sim_unconfirmed")) safe.put("taReason",why);
        for(String key:new String[]{"earfcn","pci","emEarfcn","emPci"}) {
            int v=s.optInt(key,-1);
            if(v>=0 && v<=(key.endsWith("Pci")||"pci".equals(key)?1007:262143)) safe.put(key,v);
        }
        JSONObject values=s.optJSONObject("values"), kept=new JSONObject();
        if(values!=null) for(Iterator<String> it=values.keys();it.hasNext() && kept.length()<120;) {
            String key=it.next();
            JSONObject value=values.optJSONObject(key);
            String shown=value==null?null:value.optString("shown",null);
            if(accepts(key,shown)) kept.put(key,new JSONObject().put("shown",shown)
                    .put("visible",value.optBoolean("visible")).put("state",state(shown)));
        }
        return new JSONObject().put("source",tag).put("elapsedMs",at).put("screen",safe.put("values",kept));
    }

    private UiScreenTrace() {}
}
