package dev.hardscan.radio;
import android.content.*; import java.io.File;
final class CloudJob {
 static final java.util.concurrent.atomic.AtomicInteger recording=new java.util.concurrent.atomic.AtomicInteger();
 static void schedule(Context c){} static void enqueue(Context c,File f,boolean b){} static void status(Context c,String s){}
 static SharedPreferences prefs(Context c){return null;} static String summary(Context c){return "";} static void manual(Context c,Object f){}
}
