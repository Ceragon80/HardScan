package dev.hardscan.radio;

import java.util.Map;

final class LteDashboard {
    private LteDashboard() {}

    static String render(Map<String,Integer> fields,String changes) {
        Integer eci=fields.get("cell_id");
        StringBuilder text=new StringBuilder("Обслуживающая LTE-сота\n");
        text.append("EARFCN ").append(value(fields,"serv_earfcn",""))
            .append("   ·   PCI ").append(value(fields,"physical_cell_id",""))
            .append("   ·   Band ").append(value(fields,"freq_band_indicator","")).append('\n');
        text.append("MCC / MNC ").append(value(fields,"mcc","")).append(" / ")
            .append(value(fields,"mnc","")).append("   ·   TAC ").append(value(fields,"tracking_area_code","")).append('\n');
        text.append("Полоса DL / UL ").append(width(fields,"dl_bandwidth")).append(" / ")
            .append(width(fields,"ul_bandwidth")).append('\n');
        text.append("ECI ").append(value(fields,"cell_id",""));
        if(eci!=null && eci>=0 && eci<0x0fffffff)
            text.append("   ·   eNB / Cell ").append(eci>>>8).append(" / ").append(eci&255);
        text.append("\nИндекс несущей ").append(value(fields,"servindex","")).append("\n\n");

        text.append("Радиоизмерения MTK\n");
        metric(text,fields,"RSRP","rsrp"," дБм");
        metric(text,fields,"RSRQ","rsrq"," дБ");
        metric(text,fields,"RSSI","rssi"," дБм");
        metric(text,fields,"SINR","sinr"," дБ");

        text.append("\nПланирование LTE\n");
        line(text,fields,"MCS DL","lte_dl_mcs");
        line(text,fields,"BLER DL · код","dl_bler");
        line(text,fields,"BLER DL CW0 · код","dl_bler0");
        line(text,fields,"BLER UL · код","ul_bler");

        text.append("\nДополнительные поля MTK · исходные значения\n");
        line(text,fields,"Частота DL","dl_frequency");
        line(text,fields,"Частота UL","ul_frequency");
        line(text,fields,"Скорость L1 DL","l1_dl_tput");
        line(text,fields,"Скорость L1 UL","l1_ul_tput");
        line(text,fields,"IP SDAP DL","ip_sdap_dl_tput");
        line(text,fields,"IP SDAP UL","ip_sdap_ul_tput");
        line(text,fields,"Грант UL","ul_grant");
        line(text,fields,"Ширина измерения","cell_measurement_bw");
        line(text,fields,"SDAP DL","sdap_throughput_dl");
        line(text,fields,"SDAP UL","sdap_throughput_ul");
        line(text,fields,"Признак RRC idle","is_rrc_idle_mode");
        line(text,fields,"RACH · причина","rach_reason_temp_lte");
        line(text,fields,"RACH · результат","rach_result");
        line(text,fields,"RACH · попытки","rach_attempt_counter");
        text.append("\nИстория обслуживающей LTE-соты\n");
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

    private static String width(Map<String,Integer> fields,String key) {
        Integer code=fields.get(key);
        if(code==null)return "—";
        if(code==100 || code==150 || code==200)return code/10+" МГц";
        return "код "+code;
    }

    private static String value(Map<String,Integer> fields,String key,String unit) {
        Integer number=fields.get(key);
        return number==null?"—":number+unit;
    }
}
