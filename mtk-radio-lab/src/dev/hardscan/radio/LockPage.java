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
    private String channel = "", cell = "", said = "";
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
    }

    // ---------- the exchange with the modem ----------
    private interface Plan { List<String[]> of(ModemLock.State now); }

    private void send() { run(null, null); }

    /** Reads the state, sends the commands of the plan (each in its forms, until one is taken) and reads the state again. */
    private void run(String what, Plan plan) {
        if (busy) return;
        busy = true;
        said = plan == null ? "Читаю состояние модема…" : what + "…";
        draw();
        int sim = slot;
        String operator = operator(sim);
        new Thread(() -> {
            String result;
            ModemLock.State s = null;
            try {
                if (operator == null) throw new java.io.IOException("SIM " + (sim + 1) + " не найдена или нет разрешения «Телефон»");
                s = read(sim, operator);
                if (s.error != null) throw new java.io.IOException(s.error);
                if (plan == null) result = "";
                else {
                    String key = "before" + sim;
                    boolean free = FREE_ALL.equals(what);
                    // Without it "free all" would not know the way back, so it is kept before the first command.
                    if (!free && !prefs.contains(key)) prefs.edit().putString(key, ModemLock.keep(s)).commit();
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
                            if (one.ok) { taken.add(command); answer = null; break; }
                            answer = "Модем отказал: " + command + (one.lines.isEmpty() ? "" : " → " + String.join(" ", one.lines));
                        }
                        if (answer != null) { refused = true; b.append(b.length() == 0 ? "" : "\n").append(answer); }
                    }
                    Thread.sleep(700);
                    s = read(sim, operator);
                    for (String command : taken) {
                        Boolean held = s.error != null ? null : ModemLock.holds(command, s);
                        b.append(b.length() == 0 ? "" : "\n").append(held == null ? "Модем принял, но не сообщает состояние: " : held ? "Готово, модем подтвердил: " : "Модем принял, но держит другое: ").append(command);
                    }
                    if (free && !refused && s.error == null) prefs.edit().remove(key).apply();
                    result = b.toString();
                }
                if (s.error == null) prefs.edit().putString("active" + sim, prefs.contains("before" + sim) ? s.brief(ModemLock.kept(prefs.getString("before" + sim, null))) : s.cell() ? ModemLock.cellText(s.lock) : "").apply();
            } catch (Exception e) { result = e.getMessage() == null ? e.toString() : e.getMessage(); }
            ModemLock.State last = s;
            String text = result;
            activity.runOnUiThread(() -> {
                busy = false;
                if (last != null && last.error == null) state = last; else if (last != null && state == null) state = last;
                said = text;
                pickNow();
                if (dialog.isShowing()) draw();
            });
        }, "modem-lock").start();
    }

    private ModemLock.State read(int sim, String operator) throws java.io.IOException {
        String[] error = new String[1];
        ModemLock.State s = ModemLock.state(exchange(sim, operator, error, ModemLock.READ));
        s.error = error[0];
        return s;
    }

    private List<ModemLock.Reply> exchange(int sim, String operator, String[] error, String... commands) throws java.io.IOException {
        StringBuilder c = new StringBuilder("exec '").append(activity.getApplicationInfo().nativeLibraryDir).append("/libmtkcapture.so' at ").append(sim).append(' ').append(operator);
        for (String s : commands) c.append(" '").append(s).append('\'');
        return ModemLock.replies(ModemFilter.su(c.toString(), 75, 16384), error);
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
    private void change(String what, Plan plan) {
        if (busy) return;
        if (prefs.getBoolean("warned", false)) { run(what, plan); return; }
        new AlertDialog.Builder(activity).setTitle("Блокировка модема")
            .setMessage("Телефон будет искать сеть только там, где вы разрешили. Если её там нет, связи не будет совсем, в том числе входящих и экстренных вызовов. "
                + "Во время разговора не переключайте: звонок может оборваться.\n\nБлокировка держится и после закрытия программы, а блокировка сети и диапазонов может пережить перезагрузку. "
                + "Вернуть всё как было: «Снять все блокировки».\n\nНа вашем телефоне эти команды ещё не проверены.")
            .setPositiveButton("Понятно, выполнить", (d, w) -> { prefs.edit().putBoolean("warned", true).apply(); run(what, plan); })
            .setNegativeButton("Отмена", null).show();
    }

    private static List<String[]> one(String... forms) { List<String[]> l = new ArrayList<>(); l.add(forms); return l; }

    // ---------- the screen ----------
    private void pickNow() {
        picked.clear();
        if (state != null && network < state.fields()) picked.addAll(ModemLock.bandsOf(network, state.bands.get(network)));
    }

    private void draw() {
        // What was typed outlives the redraw.
        if (channelField != null) channel = channelField.getText().toString().trim();
        if (cellField != null) cell = cellField.getText().toString().trim();
        channelField = cellField = null;
        box.removeAllViews();
        text("Блокировки модема", 20, RadioGraph.TEXT);
        TextView[] sims = new TextView[2];
        for (int i = 0; i < 2; i++) {
            int n = i;
            sims[i] = chip("SIM " + (i + 1), slot == i, v -> { if (busy || slot == n) return; slot = n; state = null; send(); });
        }
        row(2, sims);
        if (!said.isEmpty()) text(said, 14, HOT);
        if (state != null) text(state.text(), 14, RadioGraph.TEXT);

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
            nets[i] = chip(ModemLock.NETWORK[i], network == i, v -> { if (network == n) return; network = n; channelField = cellField = null; channel = cell = ""; pickNow(); draw(); });
        }
        row(tabs, nets);
        if (state != null && network < state.fields()) {
            Set<Integer> all = ModemLock.bandsOf(network, state.hardware.get(network));
            List<TextView> bands = new ArrayList<>();
            for (int b : all) bands.add(chip(ModemLock.title(network, b), picked.contains(b), v -> { if (!picked.remove(b)) picked.add(b); draw(); }));
            row(3, bands.toArray(new TextView[0]));
            int field = network;
            row(3, chip("Выбрать все", false, v -> { picked.addAll(all); draw(); }), chip("Очистить", false, v -> { picked.clear(); draw(); }),
                chip("Применить", false, v -> {
                    if (picked.isEmpty()) { said = "Выберите хотя бы один диапазон. Чтобы убрать сеть целиком, используйте раздел «Сеть»"; draw(); return; }
                    Set<Integer> wanted = new TreeSet<>(picked);
                    change("Диапазоны " + ModemLock.NETWORK[field], now -> {
                        if (now.bands == null || field >= now.bands.size()) throw new IllegalStateException("Модем не сообщил текущие диапазоны: команда не отправлена");
                        return one(ModemLock.bands(now.bands, field, wanted));
                    });
                }));
        }
        if (network != ModemLock.NSA) cellLock();

        head("Агрегация 4G");
        row(2, chip("Включена", state != null && Boolean.TRUE.equals(state.aggregation), v -> change("Агрегация", now -> one(ModemLock.aggregation(true)))),
            chip("Выключена", state != null && Boolean.FALSE.equals(state.aggregation), v -> change("Агрегация", now -> one(ModemLock.aggregation(false)))));

        head("");
        row(1, chip("Снять все блокировки", false, v -> change(FREE_ALL, now -> {
            List<String[]> l = new ArrayList<>();
            for (String c : ModemLock.free(ModemLock.kept(prefs.getString("before" + slot, null)), now)) l.add(new String[]{c});
            return l;
        })));
        row(2, chip("Обновить", false, v -> send()), chip("Команды других программ", false, v -> spy()));
        row(1, chip("Закрыть", false, v -> dialog.dismiss()));
    }

    private void cellLock() {
        int net = network;
        EditText f = field(net == ModemLock.GSM ? "ARFCN" : net == ModemLock.UMTS ? "UARFCN" : net == ModemLock.LTE ? "EARFCN" : "NR-ARFCN", channel);
        EditText c = net == ModemLock.GSM ? null : field(net == ModemLock.UMTS ? "PSC (можно пусто)" : "PCI (можно пусто)", cell);
        channelField = f; cellField = c;
        row(2, f, c);
        row(3, chip("Список сот", false, v -> cells(net)), chip("Заблокировать", false, v -> {
            channel = f.getText().toString().trim();
            cell = c == null ? "" : c.getText().toString().trim();
            int ch = channel.isEmpty() || channel.length() > 7 ? -1 : Integer.parseInt(channel), code = cell.isEmpty() ? -1 : cell.length() > 4 ? 9999 : Integer.parseInt(cell);
            String wrong = ModemLock.wrong(net, ch, code);
            if (wrong != null) { said = wrong; draw(); return; }
            change("Частота и сота " + ModemLock.NETWORK[net], now -> one(ModemLock.cell(net, ch, code)));
        }), chip("Снять", false, v -> change("Снимаю частоту и соту", now -> one(ModemLock.FREE_CELL))));
    }

    /** Cells Android reports now, the serving one first. */
    private void cells(int net) {
        List<int[]> found = new ArrayList<>();
        List<String> names = new ArrayList<>();
        try {
            TelephonyManager tm = telephony(slot);
            List<CellInfo> all = tm == null ? null : tm.getAllCellInfo();
            if (all != null) for (int pass = 0; pass < 2; pass++) for (CellInfo i : all) {
                if (i.isRegistered() != (pass == 0)) continue;
                int[] id = identity(net, i);
                if (id == null || id[0] < 0 || id[0] == CellInfo.UNAVAILABLE) continue;
                if (id[1] == CellInfo.UNAVAILABLE) id[1] = -1;
                boolean known = false;
                for (int[] o : found) known |= o[0] == id[0] && o[1] == id[1];
                if (known) continue;
                found.add(id);
                names.add((pass == 0 ? "● " : "") + id[0] + (net == ModemLock.GSM || id[1] < 0 ? "" : (net == ModemLock.UMTS ? " · PSC " : " · PCI ") + id[1]) + " · " + id[2] + " дБм");
            }
        } catch (RuntimeException e) { /* Without the permission the list is empty. */ }
        if (found.isEmpty()) { said = "Android сейчас не показывает сот " + ModemLock.NETWORK[net]; draw(); return; }
        new AlertDialog.Builder(activity).setTitle("Соты " + ModemLock.NETWORK[net] + " · ● рабочая").setItems(names.toArray(new String[0]), (d, w) -> {
            channelField = cellField = null;
            channel = String.valueOf(found.get(w)[0]);
            cell = net == ModemLock.GSM || found.get(w)[1] < 0 ? "" : String.valueOf(found.get(w)[1]);
            draw();
        }).setNegativeButton("Отмена", null).show();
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
