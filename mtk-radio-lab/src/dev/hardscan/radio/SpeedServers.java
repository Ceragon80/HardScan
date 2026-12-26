package dev.hardscan.radio;

import java.util.*;

/** Public servers in Russia for the speed test: files over HTTPS (download only) and iperf3 (both ways). docs/speed-329.md. */
final class SpeedServers {
    /** Files to choose by hand: name, address. */
    static final String[][] BIG={{"Selectel · 10 ГБ","https://speedtest.selectel.ru/10GB"},{"serv.host, Москва · 10 ГБ","https://msk.lg.serv.host/files/10GB"},
        {"Зеркало Яндекса · 1,3 ГБ","https://mirror.yandex.ru/archlinux/iso/latest/archlinux-x86_64.iso"}};
    static final class Server {
        final String name, host;
        final int from, to;
        Server(String name, String host, int from, int to) { this.name=name;this.host=host;this.from=from;this.to=to; }
    }
    static final String YANDEX="https://yandex.ru/internet/api/v0/get-probes";
    /** Beside Yandex, all at once. */
    static final String[] FILES={"https://speedtest.selectel.ru/1GB","https://msk.lg.serv.host/files/1GB",
        "https://mirror.yandex.ru/archlinux/iso/latest/archlinux-x86_64.iso"};
    static final List<Server> IPERF;
    static {
        List<Server> l=new ArrayList<>();
        l.add(new Server("Москва · Hostkey","spd-rudp.hostkey.ru",5201,5209));
        l.add(new Server("Москва · МТС","mskst.st.mtsws.net",3333,3333));
        // The ports 5201–5209 of «Дом.ru» (ER-Telecom), one server in a city.
        String[] er={"Санкт-Петербург","spb","Барнаул","barnaul","Брянск","bryansk","Волгоград","volgograd","Воронеж","voronezh","Екатеринбург","ekat",
            "Ижевск","izhevsk","Иркутск","irkutsk","Йошкар-Ола","yola","Казань","kzn","Киров","kirov","Красноярск","krsk","Курган","kurgan","Курск","kursk",
            "Липецк","lipetsk","Магнитогорск","mgn","Набережные Челны","chelny","Нижний Новгород","nn","Новокузнецк","nk","Новосибирск","nsk","Омск","omsk",
            "Оренбург","oren","Пенза","penza","Пермь","perm","Ростов-на-Дону","rostov","Рязань","ryazan","Самара","samara","Саратов","saratov","Тверь","tver",
            "Томск","tomsk","Тула","tula","Тюмень","tmn","Ульяновск","ulsk","Уфа","ufa","Чебоксары","cheb","Челябинск","chel","Ярославль","yar"};
        for(int i=0;i<er.length;i+=2)l.add(new Server(er[i]+" · Дом.ru","st."+er[i+1]+".ertelecom.ru",5201,5209));
        l.add(new Server("Астрахань · Билайн","astrakhan1.speedtest.corbina.net",5201,5201));
        l.add(new Server("Краснодар · МТС","kndst.st.mtsws.net",3333,3333));
        l.add(new Server("Якутск · МТС","yktst.st.mtsws.net",3333,3333));
        l.add(new Server("Владимир · ТТК","speed-vld.vtt.net",5201,5201));
        l.add(new Server("Саранск · ТТК","speed-sar.vtt.net",5201,5201));
        IPERF=Collections.unmodifiableList(l);
    }
    static Server find(String host) { for(Server s:IPERF)if(s.host.equals(host))return s;return null; }
    private SpeedServers() {}
}
