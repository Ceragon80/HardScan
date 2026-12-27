package dev.hardscan.radio;

import static dev.hardscan.radio.MenuCard.*;

/** What stands in the menu and under which name; the application tells the state and does the work. */
final class SettingsMenu {
    interface Host {
        String version();String status();int lamp();
        boolean running();boolean canStart();String recordText();boolean recording();
        int sim();void sim(int slot);
        boolean on(String key,boolean otherwise);void flip(String key,boolean on);
        boolean map();boolean wide();String locks();
        /** Name of the trial mode while it is on, else empty. */
        String trial();
        /** One of the names below. */
        void go(String what);
    }
    static final String START="start",RECORD="record",MAP_PAGE="map",DRIVE="drive",SPEED="speed",LOCKS="locks",SITES="sites",JOURNAL="journal",RAW="raw",TRACK="track",SEND="send",QUEUE="queue",
        DICTIONARY="dictionary",DSP="dsp",DEVELOPER="developer",TRIAL="trial",PAGES="pages",ABOUT="about",EXIT="exit";
    /** The keys of the settings, as they are kept. */
    static final String AUTO="auto",TAKEN="take",BACK="background",ONLY="only",NEAR="near",LIGHT="light",LARGE="large",LOUD="loud",VIBRATE="vibrate",ALL="all_data";

    static Model of(Host h) {
        Model m=new Model();
        m.version=h.version();m.status=h.status();m.lamp=h.lamp();
        m.start=new Item(GO,PLUG,h.running()?RED:GREEN,h.running()?"Отключиться":"Подключить модем","",()->h.go(START)).enabled(h.canStart());
        m.record=new Item(GO,PAGE,h.recording()?RED:GREY,h.recordText(),"",()->h.go(RECORD)).enabled(h.running());
        m.sims=new Item(PICK,CHIP,CYAN,"","",()->h.sim(0),()->h.sim(1)).pick(h.sim(),"SIM 1","SIM 2");
        String locks=h.locks();
        m.quick=new Item[]{go(h,MAP,GREEN,h.wide()?"Карта слева":h.map()?"Закрыть карту":"Карта","",MAP_PAGE).on(h.map()),go(h,CAR,BLUE,"За рулём","",DRIVE),
            go(h,GAUGE,VIOLET,"Скорость","",SPEED),go(h,LOCK,AMBER,"Блокировки","",LOCKS).on(!locks.isEmpty())};
        if(!locks.isEmpty())m.groups.add(new Group("Сейчас включена блокировка",go(h,LOCK,AMBER,locks,"Нажмите, чтобы изменить или снять",LOCKS)));
        if(!h.trial().isEmpty())m.groups.add(new Group("Проверка чужого модема",go(h,PULSE,AMBER,h.trial(),"Нажмите: что удалось прочитать",TRIAL)));
        boolean only=h.on(ONLY,false);
        m.groups.add(new Group("Подключение",
            flip(h,PLUG,GREEN,"Подключаться при запуске","Модем подключится сам",AUTO,true),
            flip(h,WAVE,CYAN,"Все данные (как NSG)",h.on(ALL,true)?"Модем отдаёт полный набор":"Включите: часть данных 4G и 5G не придёт",ALL,true),
            flip(h,TAKE,AMBER,"Забирать занятый модем","Запись в другой программе прервётся",TAKEN,true),
            flip(h,NIGHT,BLUE,"Сбор при закрытом экране","Графики не обрываются, расход батареи выше",BACK,true)));
        m.groups.add(new Group("Экран",
            new Item(PICK,ROWS,CYAN,"Показатели без данных",only?"Их не видно, строки сдвигаются":"Прочерк на своём месте, экран не прыгает",()->h.flip(ONLY,false),()->h.flip(ONLY,true)).pick(only?1:0,"С прочерком","Скрывать"),
            go(h,ROWS,VIOLET,"Порядок страниц","Или держите палец на странице 5 секунд",PAGES),
            flip(h,PIN,GREEN,"Адреса соседних сот","Площадка и адрес под каждым соседом",NEAR,true),
            flip(h,SUN,AMBER,"Светлая тема","Удобнее на солнце",LIGHT,false),
            flip(h,LETTER,VIOLET,"Крупный шрифт","",LARGE,false)));
        m.groups.add(new Group("Сигнал при обрыве, потере 5G, уходе в 2G",
            flip(h,SOUND,RED,"Звук","",LOUD,false),
            flip(h,SHAKE,RED,"Вибрация","",VIBRATE,false)));
        m.groups.add(new Group("Площадки и сектора",go(h,IMPORT,GREEN,"Импорт сот 2G/3G/4G","Таблица CSV: адреса, сектора, мощность",SITES)));
        m.groups.add(new Group("Сохранить и отправить",
            go(h,PAGE,BLUE,"Сохранить журнал","Файл .jsonl",JOURNAL),
            go(h,WAVE,BLUE,"Сохранить сырой поток","Файл .bin.gz, всё с модема",RAW),
            go(h,ROUTE,BLUE,"Сохранить трек GPS","Файл .kml или .csv",TRACK),
            go(h,UPLOAD,GREEN,"Google Диск","Отправить вручную",SEND),
            go(h,CLOUD,GREEN,"Облако","Режим и очередь отправки",QUEUE)));
        m.groups.add(new Group("Сервис",
            go(h,CHIP,GREY,"Словарь модема","Файл MDDB",DICTIONARY),
            go(h,PULSE,GREY,"Диагностика DSP","Запись на 20 секунд",DSP),
            go(h,TOOL,GREY,"Режим разработчика","",DEVELOPER),
            go(h,INFO,GREY,"О приложении","",ABOUT)));
        m.exit=new Item(GO,PLUG,RED,"Выйти и остановить модем","",()->h.go(EXIT));
        return m;
    }
    private static Item go(Host h,int icon,int color,String title,String hint,String what) { return new Item(GO,icon,color,title,hint,()->h.go(what)); }
    private static Item flip(Host h,int icon,int color,String title,String hint,String key,boolean otherwise) {
        boolean on=h.on(key,otherwise);
        return new Item(SWITCH,icon,color,title,hint,()->h.flip(key,!on)).on(on);
    }
}
