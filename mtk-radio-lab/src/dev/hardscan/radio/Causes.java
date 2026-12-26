package dev.hardscan.radio;

import java.util.*;
import java.util.regex.*;

/**
 * Causes the network and the phone give in signalling messages: one table per cause element of the standards, and a plain
 * explanation of what a failure means and whose side it is on. The numbers and meanings are those of TS 24.008 10.5.3.6,
 * 10.5.5.14, 10.5.6.6, 10.5.4.11; TS 24.301 9.9.3.9, 9.9.4.4; TS 24.501 9.11.3.2, 9.11.4.2; TS 24.011 8.1.4.2, 8.2.5.4;
 * TS 44.018 10.5.2.31; RFC 3261.
 */
final class Causes {
    private Causes() {}
    private static Map<Integer,String> map(Object... v) { Map<Integer,String> m=new HashMap<>();for(int i=0;i<v.length;i+=2)m.put((Integer)v[i],(String)v[i+1]);return m; }
    private static Map<Integer,String> with(Map<Integer,String> base,Object... v) { Map<Integer,String> m=new HashMap<>(base);m.putAll(map(v));return m; }
    private static String text(Map<Integer,String> m,int c) { String s=m.get(c);return "#"+c+(s==null?"":" "+s); }

    /** Errors of the message itself, the same numbers in every NAS protocol. */
    private static final Map<Integer,String> PROTOCOL=map(95,"неверное сообщение",96,"неверный обязательный элемент",97,"неизвестный тип сообщения",98,"сообщение не к месту",
        99,"неизвестный элемент",100,"ошибка условного элемента",101,"сообщение не к состоянию",111,"ошибка протокола");

    private static final Map<Integer,String> MOBILITY=with(PROTOCOL,2,"IMSI неизвестен в HLR",3,"абонент не разрешён",4,"IMSI неизвестен в VLR",5,"IMEI не принят",6,"устройство не разрешено",
        7,"пакетные услуги не разрешены",8,"пакетные и голосовые услуги не разрешены",9,"идентификатор не выводится сетью",10,"неявно отключён",11,"сеть не разрешена",12,"зона не разрешена",
        13,"роуминг в зоне не разрешён",14,"пакетные услуги не разрешены в этой сети",15,"нет подходящих сот в зоне",16,"MSC недоступен",17,"сбой сети",18,"CS-домен недоступен",19,"сбой ESM",
        20,"MAC не совпал",21,"SQN не совпал",22,"перегрузка",25,"не авторизован для CSG",31,"перенаправление в 5GC",32,"услуга не поддерживается",33,"услуга не подключена",
        34,"услуга временно недоступна",35,"запрошенная услуга не разрешена",36,"работа IAB не разрешена",38,"вызов не определён",39,"CS временно недоступен",40,"нет активного канала",
        42,"серьёзный сбой сети",78,"сеть не разрешена в этом месте",80,"аварийный роуминг не разрешён",83,"нет линии спутник — земля");
    private static final Map<Integer,String> EPS=with(MOBILITY,23,"возможности защиты не совпали",24,"защита отвергнута",26,"аутентификация не для EPS");
    private static final Map<Integer,String> CS=with(MOBILITY,23,"аутентификация GSM не принята",28,"SMS через GPRS в этой зоне",48,"повторить в другой соте");
    /** Reject cause of MM and GMM, or EMM cause. */
    static String mobility(int c,boolean eps) { return !eps&&c>=48&&c<=63?"#"+c+" повторить в другой соте":text(eps?EPS:CS,c); }

    private static final Map<Integer,String> SESSION=with(PROTOCOL,8,"запрещено оператором",24,"MBMS не хватает возможностей",25,"сбой LLC/SNDCP",26,"нехватка ресурсов",27,"APN неизвестен или отсутствует",
        28,"тип PDN неизвестен",29,"ошибка аутентификации пользователя",30,"отказ S-GW/P-GW",31,"отказ без указания причины",32,"услуга не поддерживается",33,"услуга не подключена у абонента",
        34,"услуга временно недоступна",35,"PTI уже используется",36,"обычное отключение",37,"QoS не принят",38,"сбой сети",39,"нужна повторная активация",40,"функция не поддерживается",
        41,"ошибка в TFT",42,"ошибка синтаксиса TFT",43,"неверный EPS bearer",44,"ошибка в фильтрах пакетов",45,"ошибка синтаксиса фильтров",46,"уже есть bearer без TFT",47,"PTI не совпал",
        48,"нарушение управления bearer",49,"последнее PDN отключать нельзя",50,"разрешён только IPv4",51,"разрешён только IPv6",52,"разрешён один адрес на bearer",53,"нет данных ESM",
        54,"соединения PDN нет",55,"несколько PDN на один APN нельзя",56,"коллизия с запросом сети",57,"разрешён только IPv4v6",58,"разрешён только тип non-IP",59,"QCI не поддерживается",
        60,"обработка bearer не поддерживается",61,"разрешён только тип Ethernet",65,"достигнут предел числа bearer",66,"APN недоступен в этой сети и RAT",81,"неверный PTI",
        112,"APN несовместим с контекстом",113,"несколько доступов к PDN не разрешены");
    /** ESM and SM cause. */
    static String session(int c) { return text(SESSION,c); }

    private static final Map<Integer,String> RR=map(0,"normal event",1,"abnormal release, unspecified",2,"abnormal release, channel unacceptable",3,"abnormal release, timer expired",
        4,"abnormal release, no activity on the radio path",5,"preemptive release",6,"UTRAN configuration unknown",8,"handover impossible, timing advance out of range",9,"channel mode unacceptable",
        10,"frequency not implemented",11,"talker leaving group call area",12,"lower layer failure",65,"call already cleared",95,"semantically incorrect message",96,"invalid mandatory information",
        97,"message type non-existent",98,"message not compatible with state",100,"conditional IE error",101,"no cell allocation available",111,"protocol error unspecified");
    static String radio(int c) { return text(RR,c); }

    private static final Map<Integer,String> CALL=map(1,"номер не существует",2,"нет маршрута к транзитной сети",3,"нет маршрута",4,"особый тональный сигнал",5,"неверный префикс",6,"канал недопустим",
        8,"запрет оператора",16,"нормальное завершение",17,"абонент занят",18,"абонент не отвечает",19,"нет ответа",20,"абонент отсутствует",21,"вызов отклонён",22,"номер изменён",
        25,"ошибка маршрутизации",26,"освобождение невыбранного абонента",27,"аппарат недоступен",28,"неверный формат номера",29,"услуга отклонена",30,"ответ на запрос состояния",
        31,"нормальное, без уточнения",34,"нет свободного канала",38,"сеть не работает",41,"временный отказ",42,"перегрузка",43,"данные доступа отброшены",44,"канал недоступен",46,"вытеснен приоритетным вызовом",
        47,"ресурс недоступен",49,"QoS недоступно",50,"услуга не подписана",52,"исходящие запрещены",54,"входящие запрещены",55,"входящие запрещены в группе",57,"нет права на услугу",
        58,"услуга временно недоступна",63,"услуга недоступна",65,"услуга не реализована",66,"тип канала не реализован",68,"ACM ≥ ACMmax",69,"функция не реализована",70,"только ограниченная цифровая услуга",
        79,"услуга не реализована",81,"неверный TI",87,"абонент не в закрытой группе",88,"несовместимый адресат",91,"неверная транзитная сеть",95,"неверное сообщение",96,"нет обязательного элемента",
        97,"неизвестный тип сообщения",98,"сообщение не к месту",99,"неизвестный элемент",100,"неверное содержимое элемента",101,"сообщение не к состоянию",102,"истёк таймер",111,"ошибка протокола",127,"ошибка взаимодействия");
    /** CC cause, also the Q.850 one of a SIP Reason. */
    static String call(int c) { String s=CALL.get(c);return s==null?"код "+c:s; }

    private static final Map<Integer,String> SMS=map(1,"номер не назначен",8,"запрет оператора",10,"вызовы запрещены",17,"сбой сети",21,"SMS отклонено",22,"память телефона заполнена",27,"адресат недоступен",
        28,"абонент не определён",29,"услуга отклонена",30,"абонент неизвестен",38,"сеть не работает",41,"временный сбой",42,"перегрузка",47,"нет ресурсов",50,"услуга не подключена",69,"услуга не реализована",
        81,"неверный номер транзакции",95,"неверное сообщение",96,"неверный обязательный элемент",97,"неизвестный тип сообщения",98,"сообщение не к состоянию",99,"неизвестный элемент",111,"ошибка протокола",127,"ошибка взаимодействия");
    /**
     * SMS message of the link layer, from its protocol discriminator (TS 24.011): {name, cause of an error or null}. The numbers
     * and the text of the SMS are never taken.
     */
    static String[] sms(byte[] r,int o,int end) {
        if(o+2>end||(r[o]&15)!=9)return null;
        int t=r[o+1]&255;
        if(t==4)return new String[]{"SMS CP-ACK",null};
        if(t==16)return new String[]{"SMS CP-ERROR",o+2<end?text(SMS,r[o+2]&255):null};
        if(t!=1||o+4>end)return null;
        switch(r[o+3]&7) {
            case 0: case 1: return new String[]{"SMS RP-DATA",null};
            case 2: case 3: return new String[]{"SMS RP-ACK",null};
            case 4: case 5: return new String[]{"SMS RP-ERROR",o+6<end?text(SMS,r[o+6]&127):null};
            case 6: return new String[]{"SMS RP-SMMA",null};
            default: return null;
        }
    }

    private static final Map<Integer,String> SIP=map(100,"Trying",180,"Ringing",181,"Call Is Being Forwarded",182,"Queued",183,"Session Progress",199,"Early Dialog Terminated",200,"OK",202,"Accepted",
        300,"Multiple Choices",301,"Moved Permanently",302,"Moved Temporarily",305,"Use Proxy",380,"Alternative Service",400,"Bad Request",401,"Unauthorized",402,"Payment Required",403,"Forbidden",404,"Not Found",
        405,"Method Not Allowed",406,"Not Acceptable",407,"Proxy Authentication Required",408,"Request Timeout",410,"Gone",412,"Conditional Request Failed",413,"Request Entity Too Large",414,"Request-URI Too Long",
        415,"Unsupported Media Type",416,"Unsupported URI Scheme",420,"Bad Extension",421,"Extension Required",422,"Session Interval Too Small",423,"Interval Too Brief",424,"Bad Location Information",
        433,"Anonymity Disallowed",439,"First Hop Lacks Outbound Support",480,"Temporarily Unavailable",481,"Call/Transaction Does Not Exist",482,"Loop Detected",483,"Too Many Hops",484,"Address Incomplete",
        485,"Ambiguous",486,"Busy Here",487,"Request Terminated",488,"Not Acceptable Here",489,"Bad Event",491,"Request Pending",493,"Undecipherable",494,"Security Agreement Required",500,"Server Internal Error",
        501,"Not Implemented",502,"Bad Gateway",503,"Service Unavailable",504,"Server Time-out",505,"Version Not Supported",513,"Message Too Large",580,"Precondition Failure",600,"Busy Everywhere",603,"Decline",
        604,"Does Not Exist Anywhere",606,"Not Acceptable",607,"Unwanted");
    /** Phrase of a SIP answer, null for a code the RFCs do not name. */
    static String sip(int code) { return SIP.get(code); }

    // ---------- what it means ----------
    private static final Pattern CODE=Pattern.compile("#([0-9]{1,3})\\b"),SIP_CODE=Pattern.compile("^([1-6][0-9]{2})\\b");
    private static boolean in(int c,int... l) { for(int x:l)if(c==x)return true;return false; }

    /** Whose side a failure event is on and what to look at; null when the message does not tell. */
    static String explain(String event,String detail) {
        if(detail==null)detail="";
        Matcher m=CODE.matcher(detail);int c=m.find()?Integer.parseInt(m.group(1)):-1;
        if(event.matches("(VoLTE|IMS)_.*")) { Matcher s=SIP_CODE.matcher(detail);return s.find()?sipMeaning(Integer.parseInt(s.group(1))):null; }
        if(event.equals("LTE_Radio_Link_Failure")||event.equals("LTE_Handover_Failure")||event.matches("NR_[MS]CG_Failure_Information|NR_RRC_Reestablishment"))return linkMeaning(event,detail);
        if(event.matches("(LTE|NR|UMTS)_RRC_(Connection_)?Reject"))return "Сота не приняла соединение: обычно перегрузка. Телефон ждёт названное сетью время и пробует снова.";
        if(event.equals("LTE_RRC_Reestablishment_Reject"))return "Новая сота не знает этого телефона: хэндовер на неё не готовили. Проверьте соседские связи X2.";
        if(event.equals("GSM_Random_Access_Failure"))return "Сота не ответила на запросы канала: слабый сигнал вверх, занят AGCH или нет свободных каналов.";
        if(event.equals("LTE_PDCP_UL_Discard"))return "Телефон не успел передать пакеты и выбросил их: истёк таймер PDCP discardTimer, заданный сетью. Обычно это слабая линия вверх, нехватка ресурса соты или смена соты. Для приложения — потеря данных или пауза.";
        if(event.equals("GSM_Radio_Link_Timeout"))return "Телефон перестал принимать служебные блоки SACCH и сам закрыл канал: слабый сигнал или помехи вниз.";
        if(event.equals("GSM_Downlink_Signalling_Failure"))return "Телефон перестал читать вызовы этой соты и ушёл в другую. Пока счётчик падал, звонок мог не дойти.";
        if(c<0)return null;
        if(event.matches("GSM_(Channel_Release|Handover_Failure|Assignment_Failure)"))return radioMeaning(c);
        if(event.matches("SMS_.*"))return smsMeaning(c);
        if(event.matches("(PDN|Default_Bearer|Dedicated_Bearer|Bearer|ESM|NR_PDU|(GSM|UMTS)_(Activate|Modify)_PDP)_.*"))return sessionMeaning(c);
        return mobilityMeaning(c,event.startsWith("NR_"));
    }
    private static String mobilityMeaning(int c,boolean nr) {
        if(c==21)return "Счётчик защиты SIM разошёлся с сетью. Обычно сеть тут же повторяет запрос с новым счётчиком.";
        if(in(c,20,23,24,26,71))return "Не сошлась защита между SIM и сетью. Если повторяется — SIM или центр аутентификации.";
        if(in(c,2,3,4,5,6,8))return "Сеть не принимает эту SIM или этот телефон: блокировка, неактивная SIM или запрет IMEI. Радио не виновато.";
        if(in(c,7,14))return "Пакетные услуги для SIM в этой сети закрыты: тариф или роуминг.";
        if(c==27&&nr)return "5G SA для этой SIM или зоны закрыт. Телефон вернётся в 4G.";
        if(in(c,9,10,40))return "Сеть потеряла регистрацию или каналы данных телефона. Он должен сам зарегистрироваться заново.";
        if(in(c,11,12,13,15,25,28,72,73,74,75,76,78,80))return "Запрет сети, зоны или роуминга для этой SIM. Проверьте PLMN, TAC/LAC соты и роуминговые соглашения.";
        if(in(c,16,17,18,19,39,42,83))return "Неисправность или недоступность ядра сети (MME, MSC, HLR). Радио не виновато.";
        if(c==22)return "Ядро перегружено. Телефон ждёт таймер T3346 и пробует снова.";
        if(c==31)return "Сеть переводит телефон между ядрами 4G и 5G. Это не авария.";
        if(in(c,32,33,34,35))return "Услуга не подключена или не поддерживается в этой сети.";
        if(in(c,43,62,65,67,69,90,91,92))return "Отказ по срезу сети (slice), DNN или числу сессий в 5G.";
        if(c>=48&&c<=63)return "Сеть просит повторить в другой соте.";
        return c>=95&&c<=111?"Сеть и телефон не поняли сообщение друг друга. Ищите ошибку ПО узла или телефона.":null;
    }
    private static String sessionMeaning(int c) {
        if(c==36)return "Обычное закрытие соединения. Это не авария.";
        if(in(c,27,28,50,51,52,55,57,58,61,66,70,112))return "Не тот APN (DNN) или тип IP. Проверьте настройки APN в телефоне и профиль SIM.";
        if(in(c,8,29,32,33,113))return "Услуга или APN не разрешены этой SIM: запрет оператора, тариф, логин или пароль.";
        if(in(c,24,25,26,30,31,34,38,39))return "Отказ шлюза или нехватка ресурсов в ядре. Для голоса QCI 1 — проверьте и ресурсы соты.";
        if(in(c,37,41,42,44,45,59,60,65,67,68,69,82,83,84))return "Не согласованы QoS, фильтры, срез или число каналов.";
        if(in(c,35,43,46,47,48,49,53,54,56,81,85))return "Телефон и сеть по-разному помнят открытые соединения. Обычно лечится новым подключением.";
        return c>=95&&c<=111?"Сеть и телефон не поняли сообщение друг друга. Ищите ошибку ПО узла или телефона.":null;
    }
    private static String radioMeaning(int c) {
        if(c==0||c==65)return "Обычное освобождение канала.";
        if(in(c,3,4,12))return "Связь с телефоном потеряна по радио: слабый уровень, помехи или односторонняя слышимость.";
        if(in(c,1,2))return "Канал оборвала базовая станция. Проверьте помехи и исправность TRX.";
        if(c==5)return "Канал отдан более важному вызову: не хватает каналов.";
        if(c==8)return "Новая сота слишком далеко (TA вне предела).";
        if(in(c,6,9,10,101))return "Телефон не может работать с назначенным каналом. Проверьте частоты и кодеки соты.";
        return c>=95&&c<=111?"Телефон не понял команду. Проверьте настройки назначенного канала.":null;
    }
    private static String smsMeaning(int c) {
        if(c==22)return "Память SMS заполнена или перегрузка сети.";
        if(in(c,1,28,30))return "Неверный номер адресата или центра SMS.";
        if(in(c,8,10,21,29,50,69))return "SMS запрещены или не подключены у абонента.";
        return in(c,17,27,38,41,42,47)?"Временный сбой доставки SMS в сети.":null;
    }
    private static String linkMeaning(String event,String detail) {
        String s=detail.toLowerCase(Locale.ROOT).replaceAll("[^a-zа-я0-9]","");
        if(s.contains("t310")||s.contains("t312"))return "Телефон перестал слышать соту: слабое покрытие или помехи вниз.";
        if(s.contains("rach")||s.contains("randomaccess"))return "Сота не ответила на случайный доступ: слабый сигнал вверх, помехи PRACH или неверные настройки RACH.";
        if(s.contains("rlc"))return "Данные не подтверждались предельное число раз: плохая линия, чаще вверх.";
        if(s.contains("synchreconfig")||s.contains("handoverfailure")||event.equals("LTE_Handover_Failure")&&s.contains("физический"))return "Телефон не дошёл до новой соты за T304: поздняя команда, слабая цель или нет ресурсов доступа.";
        if(s.contains("configuration")||s.contains("reconfig")||s.contains("конфигурация"))return "Модем назвал это сбоем настройки. В известных записях сигнал при этом был слабым: сначала смотрите «Оценка», затем параметры соты.";
        if(s.contains("integrity"))return "Не сошлась проверка целостности: сбой ключей защиты.";
        if(s.contains("beamfailure"))return "Потерян луч 5G, и восстановить его не удалось.";
        if(s.contains("sibreading"))return "Не читается системная информация соты: слабый уровень или помехи.";
        return s.contains("mobilityfromlte")?"Не удался переход из 4G в другую сеть.":null;
    }
    private static String sipMeaning(int c) {
        if(in(c,401,407,494))return "Обычный запрос пароля, не ошибка.";
        if(in(c,403,402))return "IMS запретила: VoLTE не подключён у SIM, нет регистрации или роуминг.";
        if(in(c,404,410,484,485,604))return "Номер не найден или набран неверно.";
        if(in(c,408,480,504))return "Адресат или узел IMS не ответил вовремя: вне сети либо сбой ядра.";
        if(in(c,486,600,603,607,487))return "Занято, отменено или отклонено человеком. Не авария.";
        if(in(c,415,488,606))return "Не согласован кодек или формат медиа.";
        if(c==580)return "Не выделен голосовой канал QCI 1. Проверьте ресурсы соты и PCRF.";
        if(c==380)return "IMS просит звонить через 2G/3G (CSFB).";
        if(c==481)return "Сеть уже забыла этот вызов: был обрыв или потеря сообщений.";
        if(c==503)return "Сервер IMS перегружен или недоступен.";
        return c>=500&&c<600?"Ошибка сервера IMS.":c>=400&&c<500?"IMS не приняла запрос телефона.":null;
    }
}
