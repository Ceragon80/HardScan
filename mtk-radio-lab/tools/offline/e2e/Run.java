package dev.hardscan.radio;
import java.io.*;import java.util.*;import android.content.*;
public class Run{public static void main(String[] a)throws Exception{File d=new File(a[0]);
 Map<String,Object> P=new HashMap<>();Object[] self={null};
 java.lang.reflect.InvocationHandler h=(p,m,x)->{switch(m.getName()){case "edit":case "putString":case "remove":case "putBoolean":if(m.getName().equals("putString"))P.put((String)x[0],x[1]);if(m.getName().equals("remove"))P.remove(x[0]);return self[0];case "getString":return P.getOrDefault(x[0],x[1]);case "getBoolean":return ((String)x[0]).toLowerCase().contains("icd")?false:x[1];case "commit":return true;}return null;};
 self[0]=java.lang.reflect.Proxy.newProxyInstance(Run.class.getClassLoader(),new Class[]{SharedPreferences.class,SharedPreferences.Editor.class},h);
 Context c=new ContextWrapper(null){public File getFilesDir(){return d;}public SharedPreferences getSharedPreferences(String n,int m){return (SharedPreferences)self[0];}public Object getSystemService(String s){return null;}public String getSystemServiceName(Class<?> k){return "x";}public android.content.pm.PackageManager getPackageManager(){RuntimeException e=new RuntimeException("PM");e.printStackTrace();throw e;}public String getPackageName(){return "x";}public Context getApplicationContext(){return this;}public boolean stopService(Intent i){return true;}public int checkSelfPermission(String s){return -1;}
  public android.content.res.AssetManager getAssets(){RuntimeException e=new RuntimeException("AM");e.printStackTrace();throw e;}};
 LiveSession s=new LiveSession(c,android.os.SystemClock.elapsedRealtime());s.monitor=true;LiveSession.current=s;long t0=System.currentTimeMillis();boolean[] end={false};
 s.observer=new LiveSession.Observer(){public void radio(long b,long f,Map<String,Integer> l,String q,String w,String e,String r,String t,LteUplinkReport.Sample u,Integer i,LteCellConfiguration.Sample o,PeriodicLteIdentity.Sample p,RegistryLteBandwidth.Sample z,String x,String y){}
  public void link(String t){System.out.println((System.currentTimeMillis()-t0)+" LINK "+t+" rec="+s.recording()+" mark="+P.get("recording"));}
  public void done(String m){System.out.println((System.currentTimeMillis()-t0)+" DONE\n"+m.substring(0,Math.min(900,m.length())));end[0]=true;}};
 s.startRecording(new File(d,"live-1000.jsonl"),false);
 Thread q=new Thread(()->s.run(c,a[1],null));q.setUncaughtExceptionHandler((t,e)->{e.printStackTrace();System.exit(3);});q.start();
 while(s.relink.breaks<3&&!end[0])Thread.sleep(200);Thread.sleep(5000);
 System.out.println("recording "+s.recording()+" "+s.recordingMs());
 if(a.length>2)s.stopRecording();
 s.requestStop("user");while(!end[0])Thread.sleep(100);System.out.println("current="+LiveSession.current+" mark="+P.get("recording"));System.exit(0);
}}
