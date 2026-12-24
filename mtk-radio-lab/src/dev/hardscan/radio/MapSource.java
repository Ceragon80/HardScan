package dev.hardscan.radio;

import java.util.Locale;

/** Base maps. Those with a key are asked for through the official interface of their owner only. */
enum MapSource {
    OSM("OpenStreetMap · подробная, без ключа","https://tile.openstreetmap.org/{z}/{x}/{y}.png","© участники OpenStreetMap",19,null,true),
    TOPO("OpenTopoMap · рельеф, без ключа","https://{s}.tile.opentopomap.org/{z}/{x}/{y}.png","© OpenStreetMap, SRTM · © OpenTopoMap (CC-BY-SA)",17,null,true),
    YANDEX("Яндекс Карты · схема, нужен ключ","https://tiles.api-maps.yandex.ru/v1/tiles/?projection=web_mercator&x={x}&y={y}&z={z}&lang=ru_RU&l=map&scale=2&apikey={key}","© Яндекс Карты",19,
        "Бесплатный ключ «Tiles API»: developer.tech.yandex.ru → Подключить API → Tiles API. Начинает работать минут через 15.",false),
    DGIS("2ГИС · дома и заезды, нужен ключ","https://tile{n}.maps.2gis.com/v2/tiles/online_hd/{z}/{x}/{y}.png?key={key}","© 2ГИС",18,
        "Ключ «Raster Tiles API»: platform.2gis.ru, без привязки к App ID.",false),
    GOOGLE("Google · спутник с подписями, нужен ключ","https://tile.googleapis.com/v1/2dtiles/{z}/{x}/{y}?session={session}&key={key}","© Google",20,
        "Ключ «Map Tiles API» из Google Cloud Console; там нужен платёжный аккаунт.",false),
    OWN("Своя подложка · адрес тайлов","{own}","",20,"Адрес https:// с {z}, {x} и {y}, проекция Web Mercator, тайлы 256×256.",true),
    NONE("Без подложки","","",20,null,false);

    final String title,url,credit,help;
    final int most;
    /** Whether the tiles may be kept on the phone. */
    final boolean keep;
    MapSource(String title,String url,String credit,int most,String help,boolean keep) {
        this.title=title;this.url=url;this.credit=credit;this.most=most;this.help=help;this.keep=keep;
    }
    static MapSource named(String name) { for(MapSource s:values())if(s.name().equals(name))return s;return OSM; }
    static boolean template(String s) { return s.matches("https://[^\\s\\{\\}]+(\\{[zxy]\\}[^\\s\\{\\}]*){3}")&&s.contains("{z}")&&s.contains("{x}")&&s.contains("{y}"); }

    String address(int z,int x,int y,String key,String session) {
        String u=this==OWN?key:url;
        // The key goes in last: it must not be read as a part of the pattern.
        return u.replace("{z}",""+z).replace("{x}",""+x).replace("{y}",""+y).replace("{s}",""+(char)('a'+(x+y)%3)).replace("{n}",""+(x+y)%5)
            .replace("{session}",session==null?"":session).replace("{key}",key==null?"":key);
    }
    /** The level whose tiles are drawn at 0.75 to 1.5 of the pixels they have times the density. */
    int level(double zoom,float density) {
        double up=Math.log(density)/Math.log(2);
        int z=(int)Math.round(zoom+up-(this==YANDEX||this==DGIS?1:.6));
        return Math.max(1,Math.min(most,z));
    }
}
