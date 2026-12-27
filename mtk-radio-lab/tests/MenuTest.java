package dev.hardscan.radio;
import java.util.*;

/** The menu: everything in it can be reached with a finger and does what it says. */
public class MenuTest {
    static final Map<String,Boolean> kept=new HashMap<>();static final List<String> done=new ArrayList<>();
    static boolean running,recording;static String locks="",trial="";static int sim;
    static final SettingsMenu.Host host=new SettingsMenu.Host() {
        public String version() { return "версия 1"; }public String status() { return "Режим"; }public int lamp() { return MenuCard.GREY; }
        public boolean running() { return running; }public boolean canStart() { return true; }public String recordText() { return "● Запись"; }public boolean recording() { return recording; }
        public int sim() { return sim; }public void sim(int s) { sim=s; }
        public boolean on(String k,boolean o) { return kept.getOrDefault(k,o); }public void flip(String k,boolean on) { kept.put(k,on); }
        public boolean map() { return false; }public boolean wide() { return false; }public String locks() { return locks; }public String trial() { return trial; }public void go(String w) { done.add(w); }
    };
    static final Map<String,float[]> words=new HashMap<>();
    static List<MenuCard.Zone> draw(float w,float d) {
        words.clear();List<MenuCard.Zone> z=new ArrayList<>();
        float high=MenuCard.draw(new GraphPainter() {
            public void rect(float l,float t,float r,float b,float radius,int c) {}public void line(float a,float b,float c,float e,float f,int g) {}
            public void polyline(float[] xy,int n,float f,int c) { for(int i=0;i<2*n;i+=2)check(xy[i]>=0&&xy[i]<=w,"icon outside"); }public void polygon(float[] xy,int n,int c) {}
            public float text(String s,float x,float y,float size,boolean bold,int c,int align) {
                float n=measure(s,size,bold),l=align==CENTER?x-n/2:align==RIGHT?x-n:x;check(l>=0&&l+n<=w+.5f,"text outside: "+s);words.putIfAbsent(s,new float[]{l+n/2,y});return n; }
            public float measure(String s,float size,boolean bold) { return s.length()*size*.56f; }
        },SettingsMenu.of(host),w,d,z,null);
        for(MenuCard.Zone q:z) { check(q.l>=0&&q.r<=w&&q.b<=high&&q.b-q.t>=36*d-1,"zone");for(MenuCard.Zone o:z)check(o==q||o.r<=q.l||o.l>=q.r||o.b<=q.t||o.t>=q.b,"zones over each other"); }
        return z;
    }
    static void check(boolean ok,String what) { if(!ok)throw new AssertionError(what); }
    static void tap(String word) {
        List<MenuCard.Zone> z=draw(392,1);float[] at=words.get(word);check(at!=null,"no "+word);
        MenuCard.Zone q=MenuCard.find(z,at[0],at[1]-3);check(q!=null,"dead "+word);q.act.run();
    }
    public static void main(String[] a) {
        for(float w:new float[]{320,392,800})for(int k=0;k<4;k++) { running=k>0;recording=k>1;locks=k>2?"4G · B3 · очень длинное название блокировки на обе карты":"";draw(w,1);draw(w*2.75f,2.75f); }
        running=recording=false;locks="";
        // Recording needs the modem.
        check(MenuCard.find(draw(392,1),words.get("● Запись")[0],words.get("● Запись")[1])==null,"record without the modem");
        String[][] go={{"Подключить модем",SettingsMenu.START},{"Карта",SettingsMenu.MAP_PAGE},{"За рулём",SettingsMenu.DRIVE},{"Скорость",SettingsMenu.SPEED},{"Блокировки",SettingsMenu.LOCKS},
            {"Порядок страниц",SettingsMenu.PAGES},{"Импорт сот 2G/3G/4G",SettingsMenu.SITES},{"Сохранить журнал",SettingsMenu.JOURNAL},{"Сохранить сырой поток",SettingsMenu.RAW},{"Сохранить трек GPS",SettingsMenu.TRACK},
            {"Google Диск",SettingsMenu.SEND},{"Облако",SettingsMenu.QUEUE},{"Словарь модема",SettingsMenu.DICTIONARY},{"Диагностика DSP",SettingsMenu.DSP},{"Режим разработчика",SettingsMenu.DEVELOPER},
            {"О приложении",SettingsMenu.ABOUT},{"Выйти и остановить модем",SettingsMenu.EXIT}};
        for(String[] g:go) { done.clear();tap(g[0]);check(done.equals(Collections.singletonList(g[1])),g[0]+" "+done); }
        String[][] flip={{"Подключаться при запуске",SettingsMenu.AUTO,"1"},{"Все данные (как NSG)",SettingsMenu.ALL,"1"},{"Забирать занятый модем",SettingsMenu.TAKEN,"1"},{"Сбор при закрытом экране",SettingsMenu.BACK,"1"},{"Адреса соседних сот",SettingsMenu.NEAR,"1"},
            {"Светлая тема",SettingsMenu.LIGHT,"0"},{"Крупный шрифт",SettingsMenu.LARGE,"0"},{"Звук",SettingsMenu.LOUD,"0"},{"Вибрация",SettingsMenu.VIBRATE,"0"}};
        for(String[] f:flip) { boolean was=f[2].equals("1");tap(f[0]);check(kept.get(f[1])==!was,f[0]);tap(f[0]);check(kept.get(f[1])==was,f[0]+" back"); }
        check(!words.containsKey("Любой процессор MediaTek"),"trial off");trial="Любой процессор MediaTek";done.clear();tap(trial);check(done.equals(Collections.singletonList(SettingsMenu.TRIAL)),"trial");trial="";
        tap("Скрывать");check(kept.get(SettingsMenu.ONLY),"only");tap("С прочерком");check(!kept.get(SettingsMenu.ONLY),"fixed");
        tap("SIM 2");check(sim==1,"sim");
        System.out.println("MenuTest OK");
    }
}
