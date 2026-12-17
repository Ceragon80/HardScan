package dev.hardscan.radio;

import android.accounts.AccountManager;
import android.app.*;
import android.content.*;
import android.widget.*;
import com.google.android.gms.auth.api.identity.*;
import java.io.*;

final class CloudPanel {
    static final int ACCOUNT=712, CONSENT=713;
    final RadioActivity a;
    final SharedPreferences p;
    String pending;
    CloudPanel(RadioActivity a) {this.a=a;p=CloudJob.prefs(a);}
    void toast(String s){Toast.makeText(a,s,Toast.LENGTH_LONG).show();}
    void open(File selected) {
        boolean linked=p.contains("folder"), auto=p.getBoolean("auto",false);
        String[] items={
            linked?"Подключить заново / выбрать папку":"Подключить Google Диск",
            "Режим · "+(auto?"Автоматически":"Вручную"),
            "LTE-отчёт · всегда включён",
            "Журнал live-*.jsonl без GPS · "+flag("live"),
            "Сырой поток raw-*.bin.gz · "+flag("raw"),
            "Отправить последнюю запись",
            "Повторить незавершённые",
            "Состояние очереди",
            "Отключить и очистить очередь"
        };
        new AlertDialog.Builder(a).setTitle(linked?"Диск · "+p.getString("label",""):"Google Диск")
            .setItems(items,(dialog,i)->{
                if(i==7){new AlertDialog.Builder(a).setTitle("Очередь · последние 9 файлов")
                        .setMessage(CloudJob.summary(a)).setPositiveButton("OK",null).show();return;}
                if(CloudJob.recording.get()!=0){toast("Сначала завершите запись");return;}
                if(i==0) {
                    try { a.startActivityForResult(AccountManager.newChooseAccountIntent(null,null,
                        new String[]{"com.google"},null,null,null,null),ACCOUNT); }
                    catch(RuntimeException ex){toast("Недоступен выбор аккаунта Google");}
                } else if(i==8) clear();
                else if(!linked){toast("Подключите аккаунт и выберите папку");}
                else if(i==1) {
                    new AlertDialog.Builder(a).setTitle("Отправка после завершения записи")
                      .setSingleChoiceItems(new String[]{"Вручную","Автоматически"},auto?1:0,(d,w)->{
                        p.edit().putBoolean("auto",w==1).apply();d.dismiss();
                        toast(w==1?"После завершения новых записей":"Автоматические задания приостановлены");
                      }).show();
                } else if(i==2) toast("Очищенные метрики LTE обеих SIM");
                else if(i==3 || i==4) consent(i==3?"live":"raw");
                else if(i==5) {
                    if(selected==null || !selected.getName().matches("live-[0-9]+\\.jsonl")) {
                        toast("Нет журнала записи");return;
                    }
                    new AlertDialog.Builder(a).setTitle("Отправить на Диск?")
                      .setMessage(selected.getName()+"\n"+p.getString("label","")+
                              "\nLTE-отчёт\nЖурнал без GPS · "+flag("live")+"\nRaw · "+flag("raw"))
                      .setPositiveButton("Отправить",(d,w)->new Thread(()->{
                          CloudJob.enqueue(a.getApplicationContext(),selected,false);
                          a.runOnUiThread(()->toast(CloudJob.summary(a)));
                      },"Drive manual").start()).setNegativeButton("Отмена",null).show();
                } else if(i==6) CloudJob.retry(a.getApplicationContext());
            }).show();
    }
    String flag(String key){return p.getBoolean(key,false)?"вкл":"выкл";}
    void consent(String key){
        if(p.getBoolean(key,false)){p.edit().putBoolean(key,false).apply();toast("Выключено");return;}
        new AlertDialog.Builder(a).setTitle(key.equals("live")?"Журнал радиометрик без GPS и текста":"Сырой поток модема")
            .setMessage("Это не очищенный LTE-отчёт. Файл может содержать идентификаторы, параметры сети и сигнализацию. "+
                    "При автоматическом режиме этот файл каждой завершённой записи попадёт в выбранную папку. "+
                    "Используйте только свой закрытый Диск.")
            .setPositiveButton("Включить",(d,w)->p.edit().putBoolean(key,true).apply())
            .setNegativeButton("Отмена",null).show();
    }
    void clear(){
        new AlertDialog.Builder(a).setTitle("Отключить Диск?")
          .setMessage("Удалить местные задания и копии очереди? Исходные журналы и файлы Диска останутся. "+
                    "Отозвать разрешение можно в аккаунте Google.")
          .setPositiveButton("Отключить",(d,w)->{
              p.edit().clear().apply();
              a.getSystemService(android.app.job.JobScheduler.class).cancel(CloudJob.ID);
              new Thread(()->{synchronized(CloudJob.LOCK){
                  File[] files=new UploadQueue(a.getFilesDir()).dir.listFiles();
                  if(files!=null)for(File f:files)f.delete();
              }}).start();
          }).setNegativeButton("Отмена",null).show();
    }
    boolean result(int code,int status,Intent data) {
        if(code!=ACCOUNT && code!=CONSENT) return false;
        if(status!=Activity.RESULT_OK || data==null) return true;
        try {
            AuthorizationClient client=Identity.getAuthorizationClient(a);
            if(code==ACCOUNT) {
                pending=data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
                if(pending==null)throw new IllegalArgumentException();
                if(p.contains("account") && !pending.equals(p.getString("account",""))) {
                    toast("Сначала отключите предыдущий аккаунт");return true;
                }
                client.authorize(CloudJob.request(pending)).addOnSuccessListener(a,this::grant)
                  .addOnFailureListener(a,e->toast("Нужен вход. Проверьте OAuth Android, SHA-1 и Google Play services"));
            } else if(pending!=null) grant(client.getAuthorizationResultFromIntent(data));
            else toast("Повторите подключение");
        } catch(Exception e){toast("Нужен вход в Google");}
        return true;
    }
    void grant(AuthorizationResult g){
        if(g.hasResolution()){
            try {a.startIntentSenderForResult(g.getPendingIntent().getIntentSender(),CONSENT,null,0,0,0);}
            catch(Exception e){toast("Не удалось запросить согласие");}
            return;
        }
        String token=g.getAccessToken(), account=pending;
        if(token==null || account==null){toast("Нужен вход");return;}
        EditText name=new EditText(a);name.setSingleLine(true);
        name.setText(p.getString("label","Radio Lab 2 — Отчёты"));
        new AlertDialog.Builder(a).setTitle("Папка на вашем Диске").setView(name)
          .setMessage("Доступны папки, созданные приложением. Если папка с таким именем создана вручную, "+
                    "новая папка будет отдельной. Для повторного входа выберите «Найти».")
          .setPositiveButton("Найти",(d,w)->folder(token,account,name.getText().toString().trim(),false))
          .setNeutralButton("Создать",(d,w)->folder(token,account,name.getText().toString().trim(),true))
          .setNegativeButton("Отмена",null).show();
    }
    void folder(String token,String account,String label,boolean create) {
        if(label.isEmpty() || label.length()>100){toast("Проверьте имя папки");return;}
        if(create && p.contains("folder")){toast("Для новой папки сначала отключите Диск");return;}
        new Thread(()->{
            try {
                DriveRest api=new DriveRest(token,()->{if(CloudJob.recording.get()!=0)throw new IOException();});
                String id=api.folder(label,create);
                a.runOnUiThread(()->{
                    if(a.isDestroyed()) return;
                    if(id==null){toast("Нет единственной доступной папки. Выберите уникальное имя.");return;}
                    if(p.contains("folder") && !id.equals(p.getString("folder",""))){
                        toast("Сначала отключите предыдущую папку");return;}
                    p.edit().putString("folder",id).putString("label",label).putString("account",account).apply();
                    toast("Папка подключена · "+label);
                    CloudJob.retry(a.getApplicationContext());
                });
            } catch(Exception e){a.runOnUiThread(()->toast("Нет доступа к папке. Проверьте сеть и Drive API"));}
        },"Drive folder").start();
    }
}
