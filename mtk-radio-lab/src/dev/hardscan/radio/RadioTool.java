package dev.hardscan.radio;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.telephony.RadioAccessSpecifier;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * What Android itself can do with the radio and does not offer to an application: run as root by app_process, with the APK as
 * its class path. "restart SUB", "reboot SLOT SUB", "channels SUB TEXT" (ModemLock.channels), "get SUB". See docs/modem-lock-279.md.
 */
public final class RadioTool {
    private static final String CONSUMER = "com.android.internal.telephony.IBooleanConsumer";
    static Object phone;

    public static void main(String[] a) {
        int rc = 1;
        try {
            IBinder b = (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, "phone");
            phone = Class.forName("com.android.internal.telephony.ITelephony$Stub").getMethod("asInterface", IBinder.class).invoke(null, b);
            int id = Integer.parseInt(a[1]);
            switch (a[0]) {
                case "restart": restart(id); break;
                case "reboot": reboot(id, a.length > 2 ? Integer.parseInt(a[2]) : -1); break;
                case "channels": set(id, a.length > 2 ? a[2] : ""); break;
                case "get": System.out.println("channels=" + read(id)); break;
                default: throw new IllegalArgumentException(a[0]);
            }
            rc = 0;
        } catch (Throwable e) {
            Throwable t = e instanceof InvocationTargetException && e.getCause() != null ? e.getCause() : e;
            System.out.println("error=" + t.getClass().getSimpleName() + " " + t.getMessage());
        }
        System.out.flush();
        // The threads of the binder would keep the process.
        Runtime.getRuntime().halt(rc);
    }

    /** Parameters that later versions of Android added are left empty; a text there is the name of the caller. */
    private static Object call(String name, Object... args) throws Exception {
        Method m = null;
        for (Method x : phone.getClass().getMethods())
            if (x.getName().equals(name) && x.getParameterCount() >= args.length && (m == null || x.getParameterCount() < m.getParameterCount())) m = x;
        if (m == null) throw new NoSuchMethodException(name);
        Class<?>[] types = m.getParameterTypes();
        Object[] full = new Object[types.length];
        for (int i = 0; i < full.length; i++)
            full[i] = i < args.length ? args[i] : types[i] == String.class ? "root" : types[i] == int.class ? (Object) 0 : types[i] == boolean.class ? (Object) false : null;
        m.setAccessible(true); // The class of the proxy itself is not public.
        return m.invoke(phone, full);
    }

    private static boolean on(int sub) throws Exception {
        try { return Boolean.TRUE.equals(call("isRadioOnForSubscriberWithFeature", sub)); }
        catch (NoSuchMethodException e) { return Boolean.TRUE.equals(call("isRadioOnForSubscriber", sub)); }
    }
    /** Android first lets the data and the voice over IMS go and only then turns the radio off: in 2G that takes over 10 s. */
    static int offTries = 160;
    private static boolean await(int sub, boolean want, int tries) throws Exception {
        for (int i = 0; i < tries; i++) { if (on(sub) == want) return true; Thread.sleep(250); }
        return false;
    }

    /** The modem may say no and start anew all the same (seen on the phone of the owner): the radio going off tells the truth. */
    static void reboot(int slot, int sub) throws Exception {
        boolean was = sub >= 0 && on(sub), done = Boolean.TRUE.equals(call("rebootModem", slot));
        System.out.println("result=" + (done || was && await(sub, false, 24)));
    }

    /** The radio of one SIM off and on. Whatever happens in between, it is asked to be on at the end. */
    static void restart(int sub) throws Exception {
        if (!on(sub)) throw new IllegalStateException("radio is off");
        boolean off = false, back = false;
        try {
            call("setRadioForSubscriber", sub, false);
            off = await(sub, false, offTries);
            Thread.sleep(2000);
        } finally {
            for (int i = 0; i < 3 && !back; i++) {
                try { call("setRadioForSubscriber", sub, true); back = await(sub, true, 40); }
                catch (Exception e) { Thread.sleep(500); }
            }
        }
        if (!back) throw new IllegalStateException("radio stays off");
        System.out.println("result=" + off);
    }

    private static void set(int sub, String text) throws Exception {
        List<RadioAccessSpecifier> l = new ArrayList<>(), bare = new ArrayList<>();
        for (String part : text.isEmpty() ? new String[0] : text.split(";")) {
            String[] p = part.split(":", -1);
            int[] channels = numbers(p[2]);
            l.add(new RadioAccessSpecifier(Integer.parseInt(p[0]), numbers(p[1]), channels));
            bare.add(new RadioAccessSpecifier(Integer.parseInt(p[0]), new int[0], channels));
        }
        Boolean r = request(sub, l);
        // Some radios take the channels without their bands only.
        if (Boolean.FALSE.equals(r) && !l.isEmpty()) r = request(sub, bare);
        System.out.println("result=" + (r == null ? "none" : r));
    }

    private static Boolean request(int sub, List<RadioAccessSpecifier> l) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        Boolean[] answer = new Boolean[1];
        Binder b = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws android.os.RemoteException {
                if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
                data.enforceInterface(CONSUMER);
                answer[0] = data.readInt() != 0;
                done.countDown();
                return true;
            }
        };
        Class<?> type = Class.forName(CONSUMER);
        Object consumer = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, args) ->
            m.getName().equals("asBinder") ? b : m.getName().equals("hashCode") ? (Object) 1 : m.getName().equals("equals") ? (Object) (p == args[0]) : m.getName().equals("toString") ? "consumer" : null);
        call("setSystemSelectionChannels", l, sub, consumer);
        return done.await(12, TimeUnit.SECONDS) ? answer[0] : null;
    }

    /** As in the command; the radio may never answer, main() ends the process then through the caller's time limit. */
    static String read(int sub) throws Exception {
        Object[] got = new Object[1];
        Thread t = new Thread(() -> { try { got[0] = call("getSystemSelectionChannels", sub); } catch (Exception e) { got[0] = e; } });
        t.setDaemon(true); t.start(); t.join(5000);
        if (got[0] instanceof Exception) throw (Exception) got[0];
        if (got[0] == null) throw new IllegalStateException("no answer");
        StringBuilder s = new StringBuilder();
        for (Object o : (List<?>) got[0]) {
            RadioAccessSpecifier r = (RadioAccessSpecifier) o;
            if (r.getChannels() == null || r.getChannels().length == 0) continue;
            s.append(s.length() == 0 ? "" : ";").append(r.getRadioAccessNetwork()).append(':').append(text(r.getBands())).append(':').append(text(r.getChannels()));
        }
        return s.toString();
    }

    private static int[] numbers(String s) {
        if (s.isEmpty()) return new int[0];
        String[] p = s.split(",");
        int[] n = new int[p.length];
        for (int i = 0; i < n.length; i++) n[i] = Integer.parseInt(p[i]);
        return n;
    }
    private static String text(int[] n) {
        StringBuilder s = new StringBuilder();
        if (n != null) for (int v : n) s.append(s.length() == 0 ? "" : ",").append(v);
        return s.toString();
    }
    private RadioTool() {}
}
