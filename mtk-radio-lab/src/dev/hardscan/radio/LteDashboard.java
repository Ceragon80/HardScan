package dev.hardscan.radio;

import java.util.Map;

final class LteDashboard {
    private LteDashboard() {}

    static String render(Map<String,Integer> fields,String changes,String carriers,String averageMcs,String carrierMcs,String mobileRate,LteUplinkReport.Sample ulReport,Integer androidBandwidthKHz,LteCellConfiguration.Sample cellConfig,PeriodicLteIdentity.Sample servingIdentity,RegistryLteBandwidth.Sample registryBandwidth,String dataCell,String dataCellHistory) {
        LteCellConfiguration.NetworkIdentity network=servingIdentity!=null?servingIdentity.network:
            cellConfig==null?null:cellConfig.network;
        Integer eci=network==null?fields.get("cell_id"):Integer.valueOf(network.eci);
        Integer mcc=network==null?fields.get("mcc"):Integer.valueOf(network.mcc);
        Integer mnc=network==null?fields.get("mnc"):Integer.valueOf(network.mnc);
        Integer tac=network==null?fields.get("tracking_area_code"):Integer.valueOf(network.tac);
        StringBuilder text=new StringBuilder(dataCell).append("Несущие LTE · поток MTK\n");
        text.append(carriers.isEmpty()?"Ожидание EARFCN и PCI":carriers).append("\n\n");
        text.append("Сота из текущего контекста MTK\n");
        Integer band=servingIdentity!=null?Integer.valueOf(servingIdentity.band):
            cellConfig==null?fields.get("freq_band_indicator"):Integer.valueOf(cellConfig.band);
        text.append("Band   ").append(value(band,"")).append('\n');
        text.append("MCC / MNC ").append(value(mcc,"")).append(" / ")
            .append(value(mnc,"")).append("   ·   TAC ").append(value(tac,"")).append('\n');
        if(cellConfig!=null || registryBandwidth==null){
            text.append("Полоса DL / UL · MTK ").append(width(cellConfig==null?null:cellConfig.dlCode))
                .append(" / ").append(width(cellConfig==null?null:cellConfig.ulCode)).append('\n');
        }else{
            text.append("Полоса DL / UL · Android (основная несущая) ")
                .append(widthKHz(registryBandwidth.downlinkKHz)).append(" / ")
                .append(widthKHz(registryBandwidth.uplinkKHz)).append('\n');
        }
        if(cellConfig!=null && cellConfig.ulEarfcn!=null){
            text.append("EARFCN DL / UL ").append(cellConfig.primary.earfcn)
                .append(" / ").append(cellConfig.ulEarfcn).append('\n');
        }
        if(androidBandwidthKHz!=null || registryBandwidth==null)
            text.append("Полоса LTE · Android CellInfo ").append(widthKHz(androidBandwidthKHz==null?0:androidBandwidthKHz))
                .append('\n');
        text.append("ECI ").append(value(eci,""));
        if(eci!=null && eci>=0 && eci<0x0fffffff)
            text.append("   ·   eNB / Cell ").append(eci>>>8).append(" / ").append(eci&255);
        text.append("\n\n");

        text.append("Скорость мобильного трафика\n")
            .append("Android   ").append(mobileRate).append('\n')
            .append("IP SDAP ≈   DL ").append(estimatedMbps(fields.get("ip_sdap_dl_tput"))).append("\n\n");
        text.append("Приём LTE · DL\n");
        text.append("MCS DL · среднее за 5 с   ").append(averageMcs).append('\n');
        line(text,fields,"Последний MCS DL","lte_dl_mcs");
        line(text,fields,"CQI · CW0","cqi_codeword_0");
        line(text,fields,"RI · код модема","rank_indicator");
        line(text,fields,"BLER DL · код","dl_bler");
        line(text,fields,"BLER DL CW0 · код","dl_bler0");
        line(text,fields,"L1 DL · сводка IP SDAP · исходное","l1_dl_ip_sdap_summary");
        line(text,fields,"L1 DL · запись BLER · исходное","l1_dl_bler_report");
        text.append(carrierMcs);
        if(fields.containsKey("l1_dl_unclassified"))
            line(text,fields,"L1 DL · без контекста · исходное","l1_dl_unclassified");

        text.append("\nПередача LTE · UL");
        if(ulReport!=null)text.append(" · одна сводка MTK");
        text.append('\n');
        Integer l1=ulReport==null?fields.get("l1_ul_ip_sdap_summary"):Integer.valueOf(ulReport.l1Raw);
        Integer ip=ulReport==null?fields.get("ip_sdap_ul_tput"):Integer.valueOf(ulReport.ipSdapRaw);
        Integer bler=ulReport==null?fields.get("ul_bler"):Integer.valueOf(ulReport.blerCode);
        Integer grant=ulReport==null?fields.get("ul_grant"):Integer.valueOf(ulReport.grantRaw);
        text.append("Скорость L1 UL · MTK ≈   ").append(estimatedMbps(l1)).append('\n');
        text.append("IP SDAP UL · MTK ≈   ").append(estimatedMbps(ip)).append('\n');
        text.append("BLER UL · код MTK   ").append(value(bler,"")).append('\n');
        text.append("Грант UL · код MTK   ").append(value(grant,"")).append('\n');
        line(text,fields,"Мощность LTE · средний код MTK","lte_window_power_code");
        line(text,fields,"Потери LTE · средний код MTK","lte_window_path_loss_code");
        line(text,fields,"Мощность LTE · отсчёт [0]","lte_power[0]");
        line(text,fields,"Потери LTE · отсчёт [0]","lte_pathloss[0]");

        text.append("\nРадиоизмерения MTK · без привязки к несущей\n");
        metric(text,fields,"RSRP","rsrp"," дБм");
        metric(text,fields,"RSRQ","rsrq"," дБ");
        metric(text,fields,"RSSI","rssi"," дБм");
        metric(text,fields,"SINR","sinr"," дБ");

        text.append("\nДополнительные поля MTK · исходные значения\n");
        line(text,fields,"EARFCN DL","dl_frequency");
        line(text,fields,"EARFCN UL","ul_frequency");
        line(text,fields,"Ширина измерения","cell_measurement_bw");
        line(text,fields,"SDAP DL","sdap_throughput_dl");
        line(text,fields,"SDAP UL","sdap_throughput_ul");
        line(text,fields,"Признак RRC idle","is_rrc_idle_mode");
        line(text,fields,"RACH · причина","rach_reason_temp_lte");
        line(text,fields,"RACH · результат","rach_result");
        line(text,fields,"RACH · попытки","rach_attempt_counter");
        line(text,fields,"RACH · результат / попытки (последний)","rach_result_last");
        line(text,fields,"RACH · счётчик (последний)","rach_counter_last");

        text.append("\nRRC и регистрация · SIM данных\n");
        line(text,fields,"RRC · состояние (код)","temp_rrc_state");
        line(text,fields,"Кемпинг · статус","camped_status");
        line(text,fields,"Кемпинг · причина (код)","cause");
        line(text,fields,"Кемпинг · частота","freq");
        text.append("RPLMN ").append(value(fields,"rplmn_mcc","")).append(" / ").append(value(fields,"rplmn_mnc",""))
            .append("   ·   HPLMN ").append(value(fields,"hplmn_mcc","")).append(" / ").append(value(fields,"hplmn_mnc","")).append('\n');
        line(text,fields,"Роуминг · статус","roaming_status");
        line(text,fields,"EMM · состояние (код)","emm_state");
        text.append("EMM · тип / подсостояние   ").append(value(fields,"emm_state_type","")).append(" / ").append(value(fields,"emm_substate_type","")).append('\n');
        text.append("NAS · attach / успешно   ").append(value(fields,"lte_attach_total_counter","")).append(" / ").append(value(fields,"lte_attach_success","")).append('\n');
        text.append("NAS · аутентификация / успешно   ").append(value(fields,"lte_authentication_total_counter","")).append(" / ").append(value(fields,"lte_authentication_success","")).append('\n');
        text.append("NAS · TAU / успешно   ").append(value(fields,"lte_tau_total_counter","")).append(" / ").append(value(fields,"lte_tau_success","")).append('\n');
        line(text,fields,"Потери сети · LTE","lte_oos_counter");
        line(text,fields,"Потери сети · NR","nr_oos_counter");

        text.append("\nСоседние соты · MTK\n");
        line(text,fields,"Внутричастотных соседей","num_of_intra_cell");
        line(text,fields,"Разница RSRP (temp_rsrp_gap)","temp_rsrp_gap");
        text.append("Измерение EARFCN / PCI   ").append(value(fields,"earfcn","")).append(" / ").append(value(fields,"pci","")).append('\n');

        text.append("\nАнтенны\n");
        line(text,fields,"TX антенна","tx_antenna");
        text.append("Маска RX 0 / 1   ").append(value(fields,"ant_mask_0","")).append(" / ").append(value(fields,"ant_mask_1","")).append('\n');
        line(text,fields,"Приоритет соты","priority_cell");

        text.append("\nBearer и RLC\n");
        line(text,fields,"QCI","qci");
        line(text,fields,"EPS bearer","eps_bearer_id");
        line(text,fields,"Объём UL, байт","uplink_data_volume_bytes");
        line(text,fields,"Сумма грантов UL","total_ul_grant_lte");
        line(text,fields,"RLC NACK при переустановке","rx_complete_nack_cnt_reest");
        line(text,fields,"RLC NACK сегментов","rx_seg_nack_cnt_reest");
        line(text,fields,"Потеряно SDU","miss_sdu_from_ll_reest");

        text.append("\n5G · возможности\n");
        text.append("N1 (SA) · статус / причина   ").append(value(fields,"n1_capability_status","")).append(" / ").append(value(fields,"n1_disable_reason","")).append('\n');
        text.append("S1 (LTE) · статус / причина   ").append(value(fields,"s1_capability_status","")).append(" / ").append(value(fields,"s1_disable_reason","")).append('\n');
        line(text,fields,"TDD/FDD доля (ratio_tfdd_440)","ratio_tfdd_440");
        text.append("\nИстория соты SIM для данных · Android\n").append(dataCellHistory.isEmpty()?"Ожидание LTE-соты":dataCellHistory).append('\n');
        text.append("\nНаблюдения LTE · поток MTK (servindex=0)\n");
        text.append(changes.isEmpty()?"Ожидание EARFCN и PCI":changes);
        return text.toString();
    }

    private static void metric(StringBuilder text,Map<String,Integer> fields,String title,String key,String unit) {
        text.append(title).append("   ").append(value(fields,key,unit)).append('\n')
            .append("RX0 ").append(value(fields,key+"_rx0",unit)).append("   ·   RX1 ")
            .append(value(fields,key+"_rx1",unit)).append('\n');
        for(int rx=2;rx<=3;rx++){
            String antenna=key+"_rx"+rx;
            if(fields.containsKey(antenna))
                text.append("RX").append(rx).append(' ').append(value(fields,antenna,unit)).append('\n');
        }
    }

    private static void line(StringBuilder text,Map<String,Integer> fields,String label,String key) {
        text.append(label).append("   ").append(value(fields,key,"")).append('\n');
    }

    private static String estimatedMbps(Integer raw) {
        return raw==null || raw<0 ? "—" :
            String.format(java.util.Locale.ROOT,"%.3f Мбит/с",raw/1_000_000.0);
    }

    private static String width(Integer code) {
        if(code==null)return "—";
        if(code==100 || code==150 || code==200)return code/10+" МГц";
        return "код "+code;
    }

    private static String widthKHz(int khz) {
        return khz==0?"—":java.math.BigDecimal.valueOf(khz,3).stripTrailingZeros().toPlainString()+" МГц";
    }

    private static String value(Map<String,Integer> fields,String key,String unit) {
        return value(fields.get(key),unit);
    }

    private static String value(Integer number,String unit) {
        return number==null?"—":number+unit;
    }
}
