package dev.hardscan.radio;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.telephony.CellIdentityGsm;
import android.telephony.CellIdentityLte;
import android.telephony.CellIdentityNr;
import android.telephony.CellIdentityWcdma;
import android.telephony.CellInfo;
import android.telephony.CellInfoGsm;
import android.telephony.CellInfoLte;
import android.telephony.CellInfoNr;
import android.telephony.CellInfoWcdma;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Locks of the modem (ModemLock) over the measuring screen. The controls act at once; the state is read back after each. */
final class LockPage {
    static final String PREFS = "locks";
    private static final int ON = 0xff13c5dd, LINE = 0xff3a424e, HOT = 0xffffb74d;

    private final Activity activity;
    private final SharedPreferences prefs;
    private final float dp;
    private final Dialog dialog;
    private final LinearLayout box;
    private int slot, network = ModemLock.LTE;
    private ModemLock.State state;
    private final Set<Integer> picked = new TreeSet<>();
    private String channel = "", cell = "", said = "", now = "";
    /** The network the phone is on, −1 when not known. */
    private int at = -1;
    private final String[] many = {"", "", "", ""};
    private final EditText[] manyFields = new EditText[4];
    private boolean busy;
    private EditText channelField, cellField;
    private static final String FREE_ALL = "Снимаю все блокировки";

    LockPage(Activity activity, int slot) {
        this.activity = activity;
        this.slot = slot;
        prefs = activity.getSharedPreferences(PREFS, 0);
        dp = activity.getResources().getDisplayMetrics().density;
        dialog = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
        box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int side = (int) (14 * dp);
        box.setPadding(side, side, side, side);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(box);
        scroll.setOnApplyWindowInsetsListener((v, in) -> { v.setPadding(0, in.getSystemWindowInsetTop(), 0, in.getSystemWindowInsetBottom()); return in; });
        dialog.setContentView(scroll);
        dialog.getWindow().setBackgroundDrawable(new ColorDrawable(RadioGraph.BG));
        dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    /** What is locked now, for the menu; empty when nothing. */
    static String active(Context c) {
        SharedPreferences p = c.getSharedPreferences(PREFS, 0);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 2; i++) {
            String s = p.getString("active" + i, "");
            if (!s.isEmpty()) b.append(b.length() == 0 ? "" : "; ").append("SIM").append(i + 1).append(' ').append(s);
        }
        return b.toString();
    }

    void show() {
        draw();
        dialog.show();
        send();
        listen();
    }

    // ---------- the exchange with the modem ----------
    private interface Plan { List<String[]> of(ModemLock.State now); }

    private void send() { run(null, null, null); }
    private void run(String what, Plan plan) { run(what, plan, null); }

    /**
     * Reads the state, sends the commands of the plan (each in its forms, until one is taken), restarts the radio where the
     * modem needs it to obey, reads the state again and looks at the cell the phone is on. channels: several channels for
     * Android's own request, "" to free them, null to leave them.
     */
    private void run(String what, Plan plan, String channels) {
        if (busy) return;
        if (plan != null && talking()) { said = "Идёт разговор: блокировку можно менять после него"; draw(); return; }
        busy = true;
        said = plan == null ? "Читаю состояние модема…" : what + "…";
        draw();
        int sim = slot;
        String operator = operator(sim);
        new Thread(() -> {
            String result;
            ModemLock.State s = null;
            String cellText = null;
            int place = -1;
            List<ModemLock.Heard> near = null;
            boolean lost = false;
            try {
                if (operator == null) throw new java.io.IOException("SIM " + (sim + 1) + " не найдена или нет разрешения «Телефон»");
                s = read(sim, operator);
                if (s.error != null) throw new java.io.IOException(s.error);
                if (plan == null) { result = ""; int[] on = serving(sim, false); cellText = where(on); place = on == null ? -1 : on[0]; }
                else {
                    String key = "before" + sim;
                    boolean free = FREE_ALL.equals(what);
                    // Without it "free all" would not know the way back, so it is kept before the first command.
                    if (!free && !prefs.contains(key)) prefs.edit().putString(key, ModemLock.keep(s)).commit();
                    boolean wasCell = s.cell(), wasMany = s.channels != null && !s.channels.isEmpty(), restart = false, reboot = false;
                    StringBuilder b = new StringBuilder();
                    List<String> taken = new ArrayList<>();
                    boolean refused = false;
                    for (String[] forms : plan.of(s)) {
                        String answer = null;
                        for (String command : forms) {
                            String[] error = new String[1];
                            List<ModemLock.Reply> r = exchange(sim, operator, error, command);
                            if (error[0] != null) throw new java.io.IOException(error[0]);
                            ModemLock.Reply one = r.get(0);
                            if (one.ok) {
                                taken.add(command); answer = null;
                                restart |= command.equals(ModemLock.FREE_CELL) ? wasCell : command.startsWith("AT+EMMCHLCK=");
                                restart |= ModemLock.widens(command, s);
                                reboot |= command.startsWith("AT+ECASW=");
                                break;
                            }
                            answer = "Модем отказал: " + command + (one.lines.isEmpty() ? "" : " → " + String.join(" ", one.lines));
                        }
                        if (answer != null) { refused = true; b.append(b.length() == 0 ? "" : "\n").append(answer); }
                    }
                    if (channels != null && (free || !refused) && !(channels.isEmpty() && !wasMany)) {
                        String answer = tool("channels", sim, channels);
                        if (answer.equals("result=true")) { prefs.edit().putString("channels" + sim, channels).commit(); restart = true; }
                        else { refused = true; b.append(b.length() == 0 ? "" : "\n").append("Android не поставил частоты: ").append(answer); }
                    }
                    // Without it the phone stays on the band it was held on.
                    reboot |= free;
                    if (reboot) {
                        tell("Перезапускаю модем…");
                        String answer = tool("reboot", sim, null);
                        if (answer.equals("result=true")) { restart = false; Thread.sleep(12000); }
                        else { restart = true; b.append(b.length() == 0 ? "" : "\n").append("Модем не перезапустился (").append(answer).append("): перезапускаю только радио. Если старая блокировка ещё действует, перезагрузите телефон"); }
                    }
                    if (restart) {
                        tell("Перезапускаю радио SIM " + (sim + 1) + "…");
                        String answer = tool("restart", sim, null);
                        if (!answer.equals("result=true")) {
                            // Without a restart the lock is only written down: the modem as a whole is the next step.
                            tell("Радио не выключилось: перезапускаю модем, сеть пропадёт у обеих SIM…");
                            String second = reboot ? "" : tool("reboot", sim, null);
                            if (second.equals("result=true")) { reboot = true; Thread.sleep(12000); b.append(b.length() == 0 ? "" : "\n").append("Радио SIM не выключилось, поэтому перезапущен весь модем"); }
                            else b.append(b.length() == 0 ? "" : "\n").append("Радио не перезапустилось (").append(answer).append("): включите и выключите режим полёта, без этого блокировка может не действовать");
                        }
                    }
                    int[] on = null;
                    if (restart || reboot) { tell("Жду сеть…"); on = serving(sim, true); }
                    else { Thread.sleep(700); on = serving(sim, false); }
                    s = read(sim, operator);
                    if (!restart && !reboot && s.error == null && on != null && ModemLock.outside(s, on[0], on[1])) {
                        tell("Телефон ещё на старом диапазоне: перезапускаю радио SIM " + (sim + 1) + "…");
                        tool("restart", sim, null);
                        on = serving(sim, true);
                        s = read(sim, operator);
                    }
                    cellText = where(on);
                    place = on == null ? -1 : on[0];
                    if (s.error == null && on != null && ModemLock.outside(s, on[0], on[1])) b.append(b.length() == 0 ? "" : "\n").append("Внимание: телефон остался вне разрешённого, блокировка не действует");
                    lost = s.error == null && on == null && !free;
                    if (lost) {
                        near = cells(sim, operator);
                        String why = why(sim, operator, s, near);
                        b.append(b.length() == 0 ? "" : "\n").append("Сети нет: в заданных пределах телефон не смог в неё войти").append(why.isEmpty() ? "" : "\n" + why);
                    }
                    // The channel of commands opens some seconds after the modem has started.
                    for (int i = 0; reboot && s.error != null && i < 5; i++) { Thread.sleep(4000); s = read(sim, operator); }
                    boolean open = free && !refused && s.error == null;
                    for (String command : taken) open &= !Boolean.FALSE.equals(ModemLock.holds(command, s));
                    if (open) b.append(b.length() == 0 ? "" : "\n").append("Все блокировки сняты: модем подтвердил после перезапуска");
                    else for (String command : taken) {
                        Boolean held = s.error != null ? null : ModemLock.holds(command, s);
                        b.append(b.length() == 0 ? "" : "\n").append(held == null ? "Модем принял, но не сообщает состояние: " : held ? "Готово, модем подтвердил: " : "Модем принял, но держит другое: ").append(command);
                    }
                    if (s.error == null && !free && (s.cell() || s.channels != null && !s.channels.isEmpty())) {
                        Boolean there = on == null ? null : ModemLock.allowed(s, on[0], on[1], on[2]);
                        if (there != null) b.append(b.length() == 0 ? "" : "\n").append(there ? "Проверено: телефон на заданной частоте или соте" : "Внимание: телефон на другой соте, блокировка не действует");
                    }
                    if (open) prefs.edit().remove(key).apply();
                    result = b.toString();
                }
                if (near == null && s.error == null) near = cells(sim, operator);
                if (s.error == null) prefs.edit().putString("active" + sim, prefs.contains("before" + sim) ? s.brief(ModemLock.kept(prefs.getString("before" + sim, null))) : s.cell() ? ModemLock.cellText(s.lock) : "").apply();
            } catch (Exception e) { result = e.getMessage() == null ? e.toString() : e.getMessage(); }
            ModemLock.State last = s;
            String text = result, cellLine = cellText;
            int placed = place;
            List<ModemLock.Heard> about = near;
            boolean stuck = lost && s != null && s.cell();
            activity.runOnUiThread(() -> {
                busy = false;
                if (last != null && last.error == null) state = last; else if (last != null && state == null) state = last;
                said = text;
                if (cellLine != null) { now = cellLine; at = placed; }
                if (about != null) asked = about;
                pickNow();
                if (!dialog.isShowing()) return;
                draw();
                ask();
                if (stuck) stuck();
            });
        }, "modem-lock").start();
    }

    /** Not kept in the history: the answer has the numbers of the cell. */
    private List<ModemLock.Heard> cells(int sim, String operator) {
        try {
            for (ModemLock.Reply r : ModemLock.replies(ModemFilter.su(command(sim, operator, "AT+ECELL"), 30, 16384), new String[1])) return ModemLock.cells(r.line("+ECELL:"));
        } catch (java.io.IOException e) { /* The list is only a help. */ }
        return new ArrayList<>();
    }
    private String why(int sim, String operator, ModemLock.State s, List<ModemLock.Heard> cells) {
        String registration = null, refusal = null;
        try {
            for (ModemLock.Reply r : exchange(sim, operator, new String[1], "AT+CEREG?", "AT+EREJINFO?")) {
                if (r.line("+CEREG:") != null) registration = r.line("+CEREG:");
                if (r.line("+EREJINFO:") != null) refusal = r.line("+EREJINFO:");
            }
        } catch (java.io.IOException e) { /* Then only the cells. */ }
        return ModemLock.lost(s, cells, registration, refusal);
    }

    /** The phone is without a network: the ways out are one tap away. */
    private void stuck() {
        int[] lock = state.lock;
        int net = lock.length < 4 ? -1 : lock[1] == 7 ? ModemLock.LTE : lock[1] == 11 ? ModemLock.NR : -1;
        boolean one = net >= 0 && lock.length > 4 && lock[4] >= 0 && lock[4] <= 1007;
        AlertDialog.Builder d = new AlertDialog.Builder(activity).setTitle("SIM " + (slot + 1) + " осталась без сети")
            .setMessage(said + (one ? "\n\nМожно держать только частоту " + lock[3] + ": телефон сам выберет на ней лучшую соту." : ""))
            .setPositiveButton("Снять блокировку", (x, w) -> change("Снимаю частоту и соту", now -> one(ModemLock.FREE_CELL))).setNegativeButton("Оставить", null);
        if (one) d.setNeutralButton("Только частота", (x, w) -> change("Частота " + ModemLock.NETWORK[net], now -> one(ModemLock.cell(net, lock[3], -1)), ""));
        d.show();
    }

    /** Before a lock that is likely to leave the phone without a network. */
    private void sure(int net, int channel, int code, Runnable go) {
        String doubt = ModemLock.doubt(hearing(), state, net, channel, code);
        if (doubt == null) { go.run(); return; }
        new AlertDialog.Builder(activity).setTitle("Телефон может остаться без сети").setMessage(doubt + ".\n\nПод блокировкой телефон не уйдёт на другую соту, даже если эта не подходит.")
            .setPositiveButton("Всё равно", (d, w) -> go.run()).setNegativeButton("Отмена", null).show();
    }

    private ModemLock.State read(int sim, String operator) throws java.io.IOException {
        String[] error = new String[1];
        ModemLock.State s = ModemLock.state(exchange(sim, operator, error, ModemLock.READ));
        s.error = error[0];
        String kept = prefs.getString("channels" + sim, "");
        if (s.error == null && !kept.isEmpty()) {
            // The radio forgets them with a restart of the phone; when it does not tell, what was set last is shown.
            String answer = tool("get", sim, null);
            s.channels = answer.startsWith("channels=") ? answer.substring(9) : kept;
            if (s.channels.isEmpty()) prefs.edit().remove("channels" + sim).apply();
        }
        return s;
    }

    /** RadioTool as root: its last line. */
    private String tool(String what, int sim, String text) throws java.io.IOException {
        SubscriptionInfo info;
        try { info = activity.getSystemService(SubscriptionManager.class).getActiveSubscriptionInfoForSimSlotIndex(sim); } catch (RuntimeException e) { info = null; }
        if (info == null) return "SIM не найдена";
        String out = ModemFilter.su("export CLASSPATH='" + activity.getPackageCodePath() + "'; exec app_process /system/bin " + RadioTool.class.getName() + " " + what + " "
            + (what.equals("reboot") ? sim + " " + info.getSubscriptionId() : "" + info.getSubscriptionId()) + (text == null ? "" : " '" + text + "'"), 120, 8192); // Longer than a restart takes: cut short, it would leave the radio off.
        String last = "нет ответа";
        for (String l : out.split("\n")) if (l.startsWith("result=") || l.startsWith("channels=") || l.startsWith("error=")) last = l.trim();
        note("SIM" + (sim + 1) + " " + what + (text == null ? "" : " " + text) + ": " + last);
        return last;
    }

    /** The commands and the answers, the latest 6000 characters: for the screen and for the log of the next measurement. */
    private void note(String s) {
        String all = prefs.getString("history", "") + new java.text.SimpleDateFormat("dd.MM HH:mm:ss ", java.util.Locale.US).format(new java.util.Date()) + s.trim() + "\n";
        prefs.edit().putString("history", all.length() > 6000 ? all.substring(all.length() - 6000) : all).apply();
    }
    static String history(Context c) { return c.getSharedPreferences(PREFS, 0).getString("history", ""); }
    private void history() {
        String s = history(activity);
        AlertDialog d = new AlertDialog.Builder(activity).setTitle("Журнал команд").setMessage(s.isEmpty() ? "Пока пусто" : s).setPositiveButton("Закрыть", null).show();
        TextView m = d.findViewById(android.R.id.message);
        if (m != null) { m.setTextIsSelectable(true); m.setTextSize(12); }
    }

    private void tell(String s) { activity.runOnUiThread(() -> { said = s; if (dialog.isShowing()) draw(); }); }

    private boolean talking() {
        try { return activity.getSystemService(android.telecom.TelecomManager.class).isInCall(); } catch (RuntimeException e) { return false; }
    }

    /** Network, channel, code and level of the cell the SIM is on; asked anew, for up to 60 s when the radio is starting. */
    private int[] serving(int sim, boolean wait) throws InterruptedException {
        for (long until = System.currentTimeMillis() + (wait ? 60000 : 1); ; Thread.sleep(1500)) {
            TelephonyManager tm = null;
            try { tm = telephony(sim); } catch (RuntimeException e) { /* No permission. */ }
            if (tm != null) {
                List<CellInfo> fresh = new ArrayList<>();
                java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
                try {
                    tm.requestCellInfoUpdate(Runnable::run, new TelephonyManager.CellInfoCallback() {
                        @Override public void onCellInfo(List<CellInfo> l) { fresh.addAll(l); done.countDown(); }
                        @Override public void onError(int code, Throwable e) { done.countDown(); }
                    });
                    if (done.await(5, java.util.concurrent.TimeUnit.SECONDS)) for (CellInfo i : fresh) if (i.isRegistered()) for (int net = 0; net < 4; net++) {
                        int[] id = identity(net, i);
                        if (id != null && id[0] >= 0 && id[0] != CellInfo.UNAVAILABLE) return new int[]{net, id[0], id[1] == CellInfo.UNAVAILABLE ? -1 : id[1], id[2]};
                    }
                } catch (RuntimeException e) { /* Without the permission there are no cells. */ }
            }
            if (System.currentTimeMillis() >= until) return null;
        }
    }
    private static String where(int[] c) { return c == null ? "" : ModemLock.cellNow(c[0], c[1], c[2], c[3]); }

    /** All the reading commands of ModemProbe on this SIM; the answers to the screen and to Download. */
    private void probe() {
        if (busy) return;
        busy = true; said = "Опрашиваю модем…"; draw();
        int sim = slot;
        String operator = operator(sim), place = now;
        new Thread(() -> {
            String text, where;
            try {
                if (operator == null) throw new java.io.IOException("SIM " + (sim + 1) + " не найдена или нет разрешения «Телефон»");
                String got = ModemProbe.run(part -> ModemFilter.su(command(sim, operator, part.toArray(new String[0])), 110, 200000),
                    (done, all) -> tell("Опрашиваю модем: " + done + " из " + all + ". Блокировки и настройки не меняются"));
                String android;
                try { android = String.join("\n", AndroidTold.raw(AndroidTold.dump(), sim)); } catch (java.io.IOException e) { android = e.getMessage(); }
                text = "SIM " + (sim + 1) + " · " + place + "\n" + got + "\nAndroid:\n" + android + "\n";
                String name = "modem-probe-" + System.currentTimeMillis() + "-sim" + (sim + 1) + ".txt";
                java.io.File file = new java.io.File(activity.getCacheDir(), name);
                try (java.io.Writer w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(file), java.nio.charset.StandardCharsets.UTF_8)) { w.write(text); }
                where = ModemFilter.su("cp '" + file.getAbsolutePath() + "' /sdcard/Download/" + name + " && echo saved", 20, 2000).contains("saved") ? "Сохранено: Download/" + name : "Файл не сохранён, скопируйте текст";
                file.delete();
            } catch (Exception e) { text = null; where = "Опрос модема: " + e.getMessage(); }
            String shown = text, line = where;
            activity.runOnUiThread(() -> {
                busy = false; said = line;
                if (!dialog.isShowing()) return;
                draw();
                if (shown == null) return;
                AlertDialog d = new AlertDialog.Builder(activity).setTitle("Ответы модема").setMessage(line + "\n\n" + shown).setPositiveButton("Закрыть", null).show();
                TextView m = d.findViewById(android.R.id.message);
                if (m != null) { m.setTextIsSelectable(true); m.setTextSize(12); }
            });
        }, "modem-probe").start();
    }

    private String command(int sim, String operator, String... commands) {
        StringBuilder c = new StringBuilder("exec '").append(activity.getApplicationInfo().nativeLibraryDir).append("/libmtkcapture.so' at ").append(sim).append(' ').append(operator);
        for (String s : commands) c.append(" '").append(s).append('\'');
        return c.toString();
    }

    private List<ModemLock.Reply> exchange(int sim, String operator, String[] error, String... commands) throws java.io.IOException {
        String out = ModemFilter.su(command(sim, operator, commands), 75, 16384);
        note("SIM" + (sim + 1) + "\n" + out);
        return ModemLock.replies(out, error);
    }

    /** MCC and MNC of the SIM itself: the helper checks by them that the right SIM answers. */
    private String operator(int sim) {
        try {
            TelephonyManager tm = telephony(sim);
            String o = tm == null ? null : tm.getSimOperator();
            return o != null && o.matches("\\d{5,6}") ? o : null;
        } catch (RuntimeException e) { return null; }
    }

    private TelephonyManager telephony(int sim) {
        SubscriptionInfo info = activity.getSystemService(SubscriptionManager.class).getActiveSubscriptionInfoForSimSlotIndex(sim);
        return info == null ? null : activity.getSystemService(TelephonyManager.class).createForSubscriptionId(info.getSubscriptionId());
    }

    /** A change of the modem; the first one explains itself. */
    private void change(String what, Plan plan) { change(what, plan, null); }
    private void change(String what, Plan plan, String channels) {
        if (busy) return;
        if (prefs.getBoolean("warned2", false)) { run(what, plan, channels); return; }
        new AlertDialog.Builder(activity).setTitle("Блокировка модема")
            .setMessage("Телефон будет искать сеть только там, где вы разрешили. Если её там нет, связи не будет совсем, в том числе входящих и экстренных вызовов. "
                + "После блокировки частоты или соты программа на несколько секунд выключит и включит радио этой SIM, а при смене агрегации перезапустит модем: иначе он не послушается. Связь и замер в это время прервутся.\n\nБлокировка держится и после закрытия программы, а блокировка сети и диапазонов может пережить перезагрузку. "
                + "Вернуть всё: «Снять все блокировки» — откроются все сети и диапазоны, модем перезапустится.\n\nНа вашем телефоне эти команды ещё не проверены.")
            .setPositiveButton("Понятно, выполнить", (d, w) -> { prefs.edit().putBoolean("warned2", true).apply(); run(what, plan, channels); })
            .setNegativeButton("Отмена", null).show();
    }

    private static List<String[]> with(String rat, String... forms) { List<String[]> l = one(forms); if (rat != null) l.add(new String[]{rat}); return l; }

    /** A lock of a network the phone is not on changes nothing one could see: offers to move there with the same tap. */
    private void on(int net, java.util.function.Consumer<String> go) {
        if (busy) return;
        boolean closed = Boolean.FALSE.equals(ModemLock.lets(state, net)), five = net == ModemLock.NR;
        if (!closed && (at < 0 || at == net || five)) { go.accept(null); return; }
        String name = five ? "4G+5G" : ModemLock.NETWORK[net];
        new AlertDialog.Builder(activity).setTitle("Телефон сейчас не в " + ModemLock.NETWORK[net])
            .setMessage(closed ? "В разделе «Сеть» разрешено: " + ModemLock.ratText(state.rat[0]) + ". Блокировка " + ModemLock.NETWORK[net] + " не подействует, пока эта сеть закрыта."
                : "Телефон в " + ModemLock.NETWORK[at] + " и может там остаться: блокировка " + ModemLock.NETWORK[net] + " действует только внутри своей сети.")
            .setPositiveButton("Перейти в " + name, (d, w) -> go.accept(ModemLock.only(net)))
            .setNeutralButton("Только записать", (d, w) -> go.accept(null)).setNegativeButton("Отмена", null).show();
    }

    private static List<String[]> one(String... forms) { List<String[]> l = new ArrayList<>(); l.add(forms); return l; }

    // ---------- the screen ----------
    private void pickNow() {
        picked.clear();
        if (state != null && network < state.fields()) picked.addAll(ModemLock.bandsOf(network, state.bands.get(network)));
    }

    private void open(int net) {
        network = net;
        channelField = cellField = null; channel = cell = "";
        java.util.Arrays.fill(manyFields, null); java.util.Arrays.fill(many, "");
        pickNow(); draw();
    }

    private void draw() {
        // What was typed outlives the redraw.
        if (channelField != null) channel = channelField.getText().toString().trim();
        if (cellField != null) cell = cellField.getText().toString().trim();
        channelField = cellField = null;
        for (int i = 0; i < many.length; i++) if (manyFields[i] != null) { many[i] = manyFields[i].getText().toString().trim(); manyFields[i] = null; }
        box.removeAllViews();
        text("Блокировки модема", 20, RadioGraph.TEXT);
        TextView[] sims = new TextView[2];
        for (int i = 0; i < 2; i++) {
            int n = i;
            sims[i] = chip("SIM " + (i + 1), slot == i, v -> { if (busy || slot == n) return; slot = n; state = null; now = ""; at = -1; told = new ArrayList<>(); asked = new ArrayList<>(); send(); });
        }
        row(2, sims);
        if (!said.isEmpty()) text(said, 14, HOT);
        if (!now.isEmpty()) text("Сейчас: " + now, 15, ON);
        if (state != null) text(state.text(), 14, RadioGraph.TEXT);

        head("Соты, которые слышит SIM " + (slot + 1));
        if (heardBox == null) { heardBox = new LinearLayout(activity); heardBox.setOrientation(LinearLayout.VERTICAL); }
        box.addView(heardBox);
        if (busy) for (int i = 0; i < heardBox.getChildCount(); i++) { heardBox.getChildAt(i).setEnabled(false); heardBox.getChildAt(i).setAlpha(.45f); }
        else heard();

        head("Сеть");
        TextView[] rats = new TextView[ModemLock.RATS.length];
        for (int i = 0; i < rats.length; i++) {
            Object[] r = ModemLock.RATS[i];
            rats[i] = chip((String) r[0], state != null && state.rat != null && state.rat[0] == (Integer) r[1],
                v -> change("Сеть: " + r[0], now -> one(ModemLock.rat((Integer) r[1], (Integer) r[2]))));
        }
        row(3, rats);

        head("Диапазоны, частота и сота");
        int tabs = state != null && state.fields() > ModemLock.NSA && !state.hardware.get(ModemLock.NSA).isEmpty() ? 5 : 4;
        TextView[] nets = new TextView[tabs];
        for (int i = 0; i < tabs; i++) {
            int n = i;
            nets[i] = chip(ModemLock.NETWORK[i], network == i, v -> { if (network != n) open(n); });
        }
        row(tabs, nets);
        if (state != null && network < state.fields()) {
            Set<Integer> all = ModemLock.bandsOf(network, state.hardware.get(network));
            List<TextView> bands = new ArrayList<>();
            for (int b : all) bands.add(chip(ModemLock.title(network, b), picked.contains(b), v -> { if (!picked.remove(b)) picked.add(b); draw(); }));
            row(3, bands.toArray(new TextView[0]));
            int field = network;
            row(3, chip("Все", false, v -> { picked.addAll(all); draw(); }), chip("Наоборот", false, v -> { Set<Integer> r = new TreeSet<>(all); r.removeAll(picked); picked.clear(); picked.addAll(r); draw(); }),
                chip("Применить", false, v -> {
                    if (picked.isEmpty()) { said = "Выберите хотя бы один диапазон. Чтобы убрать сеть целиком, используйте раздел «Сеть»"; draw(); return; }
                    Set<Integer> wanted = new TreeSet<>(picked);
                    if (wanted.containsAll(all) && picked.equals(ModemLock.bandsOf(field, state.bands.get(field)))) {
                        said = "Открыты все диапазоны " + ModemLock.NETWORK[field] + ": это не блокировка. Оставьте отмеченными только нужные"; draw(); return;
                    }
                    on(field, rat -> change("Диапазоны " + ModemLock.NETWORK[field], now -> {
                        if (now.bands == null || field >= now.bands.size()) throw new IllegalStateException("Модем не сообщил текущие диапазоны: команда не отправлена");
                        return with(rat, ModemLock.bands(now.bands, field, wanted));
                    }));
                }));
        }
        if (network != ModemLock.NSA) cellLock();
        if (network == ModemLock.LTE || network == ModemLock.NR) manyLock();

        head("Агрегация 4G");
        row(2, chip("Включена", state != null && Boolean.TRUE.equals(state.aggregation), v -> change("Агрегация", now -> one(ModemLock.aggregation(true)))),
            chip("Выключена", state != null && Boolean.FALSE.equals(state.aggregation), v -> change("Агрегация", now -> one(ModemLock.aggregation(false)))));

        head("");
        row(1, chip("Снять все блокировки", false, v -> change(FREE_ALL, now -> {
            return ModemLock.free(ModemLock.kept(prefs.getString("before" + slot, null)), now);
        }, "")));
        row(3, chip("Обновить", false, v -> send()), chip("Журнал команд", false, v -> history()), chip("Команды других программ", false, v -> spy()));
        row(1, chip("Опрос модема: только чтение, ответы в файл", false, v -> probe()));
        row(1, chip("Закрыть", false, v -> dialog.dismiss()));
    }

    private void cellLock() {
        int net = network;
        EditText f = field(net == ModemLock.GSM ? "ARFCN" : net == ModemLock.UMTS ? "UARFCN" : net == ModemLock.LTE ? "EARFCN" : "NR-ARFCN", channel);
        EditText c = net == ModemLock.GSM ? null : field(net == ModemLock.UMTS ? "PSC (можно пусто)" : "PCI (можно пусто)", cell);
        channelField = f; cellField = c;
        row(2, f, c);
        row(2, chip("Заблокировать", false, v -> {
            channel = f.getText().toString().trim();
            cell = c == null ? "" : c.getText().toString().trim();
            int ch = channel.isEmpty() || channel.length() > 7 ? -1 : Integer.parseInt(channel), code = cell.isEmpty() ? -1 : cell.length() > 4 ? 9999 : Integer.parseInt(cell);
            String wrong = ModemLock.wrong(net, ch, code);
            if (wrong != null) { said = wrong; draw(); return; }
            sure(net, ch, code, () -> on(net, rat -> change("Частота и сота " + ModemLock.NETWORK[net], now -> with(rat, ModemLock.cell(net, ch, code)), "")));
        }), chip("Снять", false, v -> change("Снимаю частоту и соту", now -> one(ModemLock.FREE_CELL))));
    }

    /** Up to four channels the phone may choose from. */
    private void manyLock() {
        int net = network;
        String name = net == ModemLock.LTE ? "EARFCN " : "NR-ARFCN ";
        head("Несколько частот " + ModemLock.NETWORK[net] + " сразу");
        for (int i = 0; i < many.length; i++) manyFields[i] = field(name + (i + 1), many[i]);
        row(2, manyFields[0], manyFields[1], manyFields[2], manyFields[3]);
        row(2, chip("Заблокировать", false, v -> {
            List<Integer> l = new ArrayList<>();
            for (int i = 0; i < many.length; i++) {
                many[i] = manyFields[i] == null ? many[i] : manyFields[i].getText().toString().trim();
                if (many[i].isEmpty()) continue;
                int n = many[i].length() > 7 ? -1 : Integer.parseInt(many[i]);
                String wrong = ModemLock.wrong(net, n, -1);
                if (wrong != null) { said = wrong; draw(); return; }
                if (!l.contains(n)) l.add(n);
            }
            if (l.isEmpty()) { said = "Введите хотя бы одну частоту"; draw(); return; }
            String text = ModemLock.channels(net, l);
            if (text == null) { said = "Диапазон одной из частот неизвестен: проверьте номер"; draw(); return; }
            // One lock at a time: a cell held by the modem would win over the channels.
            on(net, rat -> change("Частоты " + ModemLock.NETWORK[net], now -> {
                List<String[]> c = now.cell() ? one(ModemLock.FREE_CELL) : new ArrayList<>();
                if (rat != null) c.add(new String[]{rat});
                return c;
            }, text));
        }), chip("Снять", false, v -> change("Снимаю частоты", now -> new ArrayList<>(), "")));
    }

    // ---------- the cells this SIM hears ----------
    private final android.os.Handler clock = new android.os.Handler(android.os.Looper.getMainLooper());
    /** By Android, and by the modem at the last exchange. */
    private List<ModemLock.Heard> told = new ArrayList<>(), asked = new ArrayList<>();
    private LinearLayout heardBox;
    /** Of each SIM; outlives the page. */
    private static final List<List<ModemLock.Heard>> SEEN = java.util.Arrays.asList(new ArrayList<>(), new ArrayList<>());

    /** Every four seconds while the page is open; only the list is drawn anew, what is being typed stays. */
    private void listen() {
        if (!dialog.isShowing()) return;
        ask();
        heard();
        clock.postDelayed(this::listen, 4000);
    }
    private List<ModemLock.Heard> hearing() {
        List<ModemLock.Heard> all = new ArrayList<>(told);
        all.addAll(asked);
        long time = android.os.SystemClock.elapsedRealtime();
        return ModemLock.recall(ModemLock.heard(RadioState.latest, slot, all, time), SEEN.get(slot), time);
    }
    private void ask() {
        int sim = slot;
        try {
            TelephonyManager tm = telephony(sim);
            if (tm != null && !busy) tm.requestCellInfoUpdate(activity.getMainExecutor(), new TelephonyManager.CellInfoCallback() {
                @Override public void onCellInfo(List<CellInfo> l) {
                    if (slot != sim || !dialog.isShowing()) return;
                    told = new ArrayList<>();
                    for (CellInfo i : l) for (int net = 0; net < 4; net++) {
                        int[] id = identity(net, i);
                        if (id != null && id[0] != CellInfo.UNAVAILABLE) told.add(new ModemLock.Heard(net, id[0], id[1] == CellInfo.UNAVAILABLE ? -1 : id[1], id[2],
                            i.isRegistered() ? 0 : i.getCellConnectionStatus() == CellInfo.CONNECTION_SECONDARY_SERVING ? 1 : 2));
                    }
                    heard();
                }
            });
        } catch (RuntimeException e) { /* Without the permission there is only what the modem tells. */ }
    }

    private void heard() {
        if (heardBox == null || busy) return;
        heardBox.removeAllViews();
        List<ModemLock.Heard> all = hearing();
        TextView t = new TextView(activity);
        t.setText(all.isEmpty() ? "Пока не слышно ни одной" : "Нажмите на соту, чтобы заблокировать"
            + (prefs.getString("active" + slot, "").isEmpty() ? "" : ". При блокировке видно не всё: для полного списка снимите её"));
        t.setTextSize(12); t.setTextColor(RadioGraph.DIM);
        heardBox.addView(t);
        for (ModemLock.Heard h : all.subList(0, Math.min(24, all.size()))) {
            TextView c = chip((h.locked(state) ? "Держим: " : "") + h.text() + (h.rank == 3 ? " · слышна " + ago(h.at) : ""), h.locked(state), v -> choose(h));
            c.setGravity(Gravity.CENTER_VERTICAL); c.setPadding((int) (10 * dp), 0, (int) (6 * dp), 0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, (int) (40 * dp));
            lp.topMargin = (int) (5 * dp);
            heardBox.addView(c, lp);
        }
    }

    private static String ago(long at) {
        long min = (android.os.SystemClock.elapsedRealtime() - at) / 60000;
        return min < 1 ? "только что" : min + " мин назад";
    }

    private void choose(ModemLock.Heard h) {
        if (busy) return;
        List<String> names = new ArrayList<>(); List<Runnable> acts = new ArrayList<>();
        String net = ModemLock.NETWORK[h.network];
        if (h.code >= 0) { names.add("Заблокировать эту соту"); acts.add(() -> sure(h.network, h.channel, h.code, () -> on(h.network, rat -> change("Сота " + net, now -> with(rat, ModemLock.cell(h.network, h.channel, h.code)), "")))); }
        names.add("Заблокировать частоту " + h.channel + ", любая сота"); acts.add(() -> on(h.network, rat -> change("Частота " + net, now -> with(rat, ModemLock.cell(h.network, h.channel, -1)), "")));
        if (h.network == ModemLock.LTE || h.network == ModemLock.NR) { names.add("Добавить в «Несколько частот»"); acts.add(() -> collect(h)); }
        new AlertDialog.Builder(activity).setTitle("SIM " + (slot + 1) + " · " + ModemLock.cellNow(h.network, h.channel, h.code, h.level))
            .setItems(names.toArray(new String[0]), (d, w) -> acts.get(w).run()).setNegativeButton("Отмена", null).show();
    }

    private void collect(ModemLock.Heard h) {
        if (network != h.network) open(h.network); else draw(); // draw() keeps what is typed in the fields
        String text = String.valueOf(h.channel);
        int free = java.util.Arrays.asList(many).indexOf("");
        if (java.util.Arrays.asList(many).contains(text)) said = "Частота " + text + " уже в списке";
        else if (free < 0) said = "Все четыре места заняты";
        else { many[free] = text; said = "Частота " + text + " добавлена: раздел «Несколько частот» ниже"; }
        java.util.Arrays.fill(manyFields, null);
        draw();
    }

    private static int[] identity(int net, CellInfo i) {
        int level = i.getCellSignalStrength().getDbm();
        if (net == ModemLock.LTE && i instanceof CellInfoLte) { CellIdentityLte c = ((CellInfoLte) i).getCellIdentity(); return new int[]{c.getEarfcn(), c.getPci(), level}; }
        if (net == ModemLock.UMTS && i instanceof CellInfoWcdma) { CellIdentityWcdma c = ((CellInfoWcdma) i).getCellIdentity(); return new int[]{c.getUarfcn(), c.getPsc(), level}; }
        if (net == ModemLock.GSM && i instanceof CellInfoGsm) { CellIdentityGsm c = ((CellInfoGsm) i).getCellIdentity(); return new int[]{c.getArfcn(), -1, level}; }
        if (net == ModemLock.NR && i instanceof CellInfoNr) { CellIdentityNr c = (CellIdentityNr) ((CellInfoNr) i).getCellIdentity(); return new int[]{c.getNrarfcn(), c.getPci(), level}; }
        return null;
    }

    /** Lock commands other programs left in the system log: shows how they do what is not known here yet. */
    private void spy() {
        if (busy) return;
        busy = true; said = "Ищу команды в системном журнале…"; draw();
        new Thread(() -> {
            String found;
            try { found = ModemLock.spied(ModemFilter.su("logcat -d -b radio,main,system 2>/dev/null | grep -aE 'AT\\+(" + ModemLock.SPY_NAMES + ")[=?]' | tail -n 400", 30, 200000)); }
            catch (java.io.IOException e) { found = null; }
            String text = found;
            activity.runOnUiThread(() -> {
                busy = false; said = ""; if (!dialog.isShowing()) return;
                draw();
                AlertDialog d = new AlertDialog.Builder(activity).setTitle("Команды блокировок в журнале Android")
                    .setMessage(text == null ? "Журнал не прочитан: проверьте root." : text.isEmpty() ? "Команд нет. Поставьте блокировку в другой программе, сразу вернитесь сюда и нажмите ещё раз." : text)
                    .setPositiveButton("Закрыть", null).show();
                TextView m = d.findViewById(android.R.id.message);
                if (m != null) m.setTextIsSelectable(true);
            });
        }, "lock-spy").start();
    }

    // ---------- pieces ----------
    private void text(String s, int size, int color) {
        TextView t = new TextView(activity);
        t.setText(s); t.setTextSize(size); t.setTextColor(color); t.setPadding(0, 0, 0, (int) (6 * dp)); t.setTextIsSelectable(true);
        box.addView(t);
    }
    private void head(String s) {
        TextView t = new TextView(activity);
        t.setText(s); t.setTextSize(12); t.setTextColor(RadioGraph.DIM); t.setPadding((int) (2 * dp), (int) (12 * dp), 0, 0);
        box.addView(t);
    }
    private GradientDrawable outline(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(0); d.setCornerRadius(8 * dp); d.setStroke(Math.max(1, (int) dp), color);
        return d;
    }
    private TextView chip(String s, boolean on, View.OnClickListener tap) {
        TextView t = new TextView(activity);
        t.setText(s); t.setTextColor(on ? ON : RadioGraph.TEXT); t.setGravity(Gravity.CENTER); t.setMaxLines(2);
        t.setPadding((int) (4 * dp), 0, (int) (4 * dp), 0);
        t.setAutoSizeTextTypeUniformWithConfiguration(9, 14, 1, android.util.TypedValue.COMPLEX_UNIT_SP);
        t.setBackground(outline(on ? ON : LINE));
        t.setEnabled(!busy); t.setAlpha(busy ? 0.45f : 1f);
        t.setOnClickListener(tap);
        return t;
    }
    private EditText field(String hint, String value) {
        EditText e = new EditText(activity);
        e.setHint(hint); e.setText(value); e.setInputType(InputType.TYPE_CLASS_NUMBER); e.setTextSize(15); e.setSingleLine();
        e.setTextColor(RadioGraph.TEXT); e.setHintTextColor(RadioGraph.DIM); e.setBackground(outline(LINE)); e.setGravity(Gravity.CENTER);
        e.setPadding(0, 0, 0, 0);
        return e;
    }
    private void row(int columns, TextView... items) {
        int gap = (int) (6 * dp);
        for (int i = 0; i < items.length; i += columns) {
            LinearLayout row = new LinearLayout(activity);
            row.setBaselineAligned(false);
            for (int k = 0; k < columns; k++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, (int) (40 * dp), 1);
                if (k > 0) lp.leftMargin = gap;
                row.addView(i + k < items.length && items[i + k] != null ? items[i + k] : new View(activity), lp);
            }
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = gap;
            box.addView(row, lp);
        }
    }
}
