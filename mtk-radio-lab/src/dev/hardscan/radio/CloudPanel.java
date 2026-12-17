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
        selectedLog=selected;
        boolean linked=p.contains("folder"), auto=p.getBoolean("auto",false);
        String[] items={
            linked?"Подключить заново / выбрать папку":"Подключить Google Диск",
            "Режим · "+(auto?"Автоматически":"Вручную"),
            "LTE-отчёт · всегда в авторежиме",
            "Журнал live-*.jsonl без GPS · "+flag("live"),
            "Сырой поток raw-*.bin.gz · "+flag("raw"),
            "Отправить последнюю запись",
            "Повторить незавершённые",
            "Состояние очереди",
            "Отключить и очистить очередь"
        };
        new AlertDialog.Builder(a).setTitle(linked?"Диск · "+p.getString("label",""):"Google Диск")
            .setItems(items,(dialog,i)->{
                if(i==7){queue();return;}
                if(CloudJob.recording.get()!=0){toast("Сначала завершите запись");return;}
                if(i==0) begin(); else if(i==8) clear();
                else if(!linked){toast("Подключите аккаунт и выберите папку");}
                else if(i==1) {
                    new AlertDialog.Builder(a).setTitle("Отправка после завершения записи")
                      .setSingleChoiceItems(new String[]{"Вручную","Автоматически"},auto?1:0,(d,w)->{
                        p.edit().putBoolean("auto",w==1).apply();d.dismiss();
                        toast(w==1?"После завершения новых записей":"Автоматические задания приостановлены");
                      }).show();
                } else if(i==2) toast("Очищенные метрики LTE обеих SIM");
                else if(i==3 || i==4) consent(i==3?"live":"raw");
                else if(i==5) ReportProvider.choose(a,selected,true);
                else if(i==6) CloudJob.retry(a.getApplicationContext());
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
              new Thread(()->{synchronized(CloudJob.LOCK){synchronized(UploadQueue.class){
                  File[] files=new UploadQueue(a.getFilesDir()).dir.listFiles();
                  if(files!=null)for(File f:files)f.delete();
              }}}).start();
          }).setNegativeButton("Отмена",null).show();
    }
    private void queue(){
        UploadQueue q=new UploadQueue(a.getFilesDir());
        new Thread(()->{
            try {
                java.util.List<UploadQueue.Row> rows=q.rows();
                a.runOnUiThread(()->{if(!a.isDestroyed()&&!a.isFinishing())showQueue(q,rows);});
            } catch(Exception e){a.runOnUiThread(()->toast("Не удалось прочитать очередь"));}
        },"Queue list").start();
    }
    private void showQueue(UploadQueue q,java.util.List<UploadQueue.Row> rows){
        java.util.List<UploadQueue.Row> waiting=new java.util.ArrayList<>();
        for(UploadQueue.Row row:rows)if(row.pending)waiting.add(row);
        ListView list=new ListView(a);
        AlertDialog.Builder builder=new AlertDialog.Builder(a).setTitle("Очередь · "+rows.size())
                .setNegativeButton("Закрыть",null).setNeutralButton("Обновить",(d,w)->queue());
        if(rows.isEmpty())builder.setMessage("Очередь пуста");
        else builder.setView(list);
        if(!waiting.isEmpty())builder.setPositiveButton("Отменить все",null);
        AlertDialog dialog=builder.create();
        list.setAdapter(new BaseAdapter(){
            public int getCount(){return rows.size();}
            public UploadQueue.Row getItem(int i){return rows.get(i);}
            public long getItemId(int i){return i;}
            public android.view.View getView(int i,android.view.View recycled,android.view.ViewGroup parent){
                UploadQueue.Row item=getItem(i);
                LinearLayout line=new LinearLayout(a);
                line.setGravity(android.view.Gravity.CENTER_VERTICAL);
                int pad=(int)(12*a.getResources().getDisplayMetrics().density);
                line.setPadding(pad,pad,pad,pad);
                TextView text=new TextView(a);text.setText(item.label);
                line.addView(text,new LinearLayout.LayoutParams(0,-2,1));
                if(item.pending){
                    Button cancel=new Button(a);cancel.setText("×");cancel.setTextSize(22);
                    cancel.setContentDescription("Отменить загрузку "+item.label);
                    cancel.setOnClickListener(v->cancelRows(dialog,q,java.util.Collections.singletonList(item)));
                    line.addView(cancel,new LinearLayout.LayoutParams(4*pad,4*pad));
                }
                return line;
            }
        });
        dialog.show();
        if(!waiting.isEmpty())dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener(v->
            new AlertDialog.Builder(a).setTitle("Отменить ожидающие загрузки ("+waiting.size()+")?")
                .setMessage("Выполняющиеся и завершённые задания останутся. Исходные записи, файлы Диска и автоматическая отправка не изменятся.")
                .setNegativeButton("Назад",null)
                .setPositiveButton("Отменить загрузки",(d,w)->cancelRows(dialog,q,waiting)).show());
    }
    private void cancelRows(AlertDialog dialog,UploadQueue q,java.util.List<UploadQueue.Row> rows){
        dialog.dismiss();
        new Thread(()->{
            UploadQueue.Result result=q.cancel(rows);
            a.runOnUiThread(()->{
                if(a.isDestroyed()||a.isFinishing())return;
                toast("Отменено: "+result.removed+(result.skipped>0?" · уже изменились или выполняются: "+result.skipped:"")
                        +(result.errors>0?" · ошибки отмены или очистки: "+result.errors:""));
                queue();
            });
        },"Queue cancel").start();
    }
    private File selectedLog;
    private boolean resumed;
    private Runnable deferred;
    private int attempt;
    private boolean connecting;
    private final android.os.Handler timer=new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable timeout;
    void pause(){resumed=false;}
    void resume(){
        resumed=true;
        Runnable next=deferred;
        deferred=null;
        if(next!=null) next.run();
    }
    void destroy(){timer.removeCallbacksAndMessages(null);deferred=null;attempt++;}
    void save(android.os.Bundle b){b.putBoolean("cloudConnecting",connecting);}
    void restore(android.os.Bundle b){
        if(b!=null && b.getBoolean("cloudConnecting"))
            deferred=()->finish("FLOW_RESET · Вход прерван при восстановлении экрана.",false);
    }
    void visible(Runnable callback) {
        if(a.isFinishing() || a.isDestroyed()) return;
        if(resumed) callback.run(); else deferred=callback;
    }
    void finish(String message,boolean success) {
        connecting=false; pending=null; attempt++;
        if(timeout!=null)timer.removeCallbacks(timeout);
        visible(()->{
            AlertDialog.Builder dialog=new AlertDialog.Builder(a).setTitle("Облако · Google Диск")
                    .setMessage(message).setNeutralButton("Облако",(d,w)->open(selectedLog))
                    .setNegativeButton("Закрыть",null);
            if(!success) dialog.setPositiveButton("Повторить",(d,w)->begin());
            dialog.show();
        });
    }
    void begin() {
        if(CloudJob.recording.get()!=0){finish("RECORDING · Сначала завершите запись.",false);return;}
        pending=null;attempt++;connecting=true;
        try {
            int code=com.google.android.gms.common.GoogleApiAvailability.getInstance()
                    .isGooglePlayServicesAvailable(a);
            if(code!=0){finish(CloudAuth.services(code),false);return;}
            a.startActivityForResult(AccountManager.newChooseAccountIntent(null,null,
                    new String[]{"com.google"},null,null,null,null),ACCOUNT);
        } catch(RuntimeException ex){finish("ACCOUNT_UI · Не удалось открыть выбор аккаунта Google.",false);}
    }
    void failure(String step,Exception e) {
        if(e instanceof com.google.android.gms.common.api.ApiException)
            finish(CloudAuth.google(step,((com.google.android.gms.common.api.ApiException)e).getStatusCode()),false);
        else finish(step+" · AUTH_ERROR · Не удалось обработать ответ Google.",false);
    }
    boolean result(int code,int status,Intent data) {
        if(code!=ACCOUNT && code!=CONSENT) return false;
        deferred=null;
        CloudAuth.result(code==CONSENT,status,data!=null,new CloudAuth.Receiver(){
            public void fail(String why){finish(why,false);}
            public void account(){
                try {
                    pending=data.getStringExtra(AccountManager.KEY_ACCOUNT_NAME);
                    if(pending==null || pending.isEmpty()){
                        fail("NO_ACCOUNT · Не получен аккаунт Google.");return;
                    }
                    if(p.contains("account") && !pending.equals(p.getString("account",""))) {
                        fail("ACCOUNT_CHANGED · Сначала отключите предыдущий аккаунт.");return;
                    }
                    int id=++attempt;
                    timeout=()->{if(id==attempt)finish("AUTH_TIMEOUT · Google не ответил за 60 секунд.",false);};
                    timer.postDelayed(timeout,60000);
                    Identity.getAuthorizationClient(a).authorize(CloudJob.request(pending))
                      .addOnCompleteListener(task->{
                        if(id!=attempt || a.isFinishing() || a.isDestroyed())return;
                        timer.removeCallbacks(timeout);
                        if(task.isCanceled()) finish("TASK_CANCELLED · Задача авторизации отменена.",false);
                        else if(!task.isSuccessful()) failure("Авторизация",task.getException());
                        else visible(()->{try{grant(task.getResult(),false);}catch(Exception e){failure("Авторизация",e);}});
                      });
                } catch(Exception e){failure("Авторизация",e);}
            }
            public void consent(){
                try {
                    AuthorizationResult grant=Identity.getAuthorizationClient(a).getAuthorizationResultFromIntent(data);
                    if(!CloudAuth.accept(status,pending!=null,this)) return;
                    visible(()->grant(grant,true));
                } catch(Exception e){failure("Согласие Google · Android "+status,e);}
            }
        });
        return true;
    }
    void grant(AuthorizationResult g,boolean resolved){
        if(g==null || pending==null){finish("FLOW_RESET · Выберите аккаунт заново.",false);return;}
        String token=g.getAccessToken(), account=pending;
        String action=CloudAuth.grant(g.hasResolution(),resolved,token!=null && !token.isEmpty(),
                g.getGrantedScopes()!=null && g.getGrantedScopes().contains(CloudJob.SCOPE));
        if("RESOLVE".equals(action)){
            try {a.startIntentSenderForResult(g.getPendingIntent().getIntentSender(),CONSENT,null,0,0,0);}
            catch(Exception e){finish("CONSENT_UI · Не удалось открыть запрос согласия Google.",false);}
            return;
        }
        if(!"FOLDER".equals(action)){finish(action,false);return;}
        EditText name=new EditText(a);name.setSingleLine(true);
        name.setText(p.getString("label","Radio Lab 2 — Отчёты"));
        new AlertDialog.Builder(a).setTitle("Облако · доступ получен").setView(name)
          .setMessage("Доступны папки, созданные приложением. Если папка с таким именем создана вручную, "+
                    "новая папка будет отдельной. Для повторного входа выберите «Найти».")
          .setPositiveButton("Найти",(d,w)->folder(token,account,name.getText().toString().trim(),false))
          .setNeutralButton("Создать",(d,w)->folder(token,account,name.getText().toString().trim(),true))
          .setNegativeButton("Отмена",(d,w)->finish("Папка не выбрана · подключение не завершено.",false))
          .setOnCancelListener(d->finish("Папка не выбрана · подключение не завершено.",false)).show();
    }
    void folder(String token,String account,String label,boolean create) {
        if(label.isEmpty() || label.length()>100){finish("FOLDER_NAME · Проверьте имя папки.",false);return;}
        if(create && p.contains("folder")){finish("FOLDER_LINKED · Для новой папки сначала отключите Диск.",false);return;}
        new Thread(()->{
            try {
                DriveRest api=new DriveRest(token,()->{if(CloudJob.recording.get()!=0)throw new IOException();});
                String id=api.folder(label,create);
                a.runOnUiThread(()->{
                    if(a.isDestroyed()) return;
                    if(id==null){finish("FOLDER_MATCH · Нет единственной доступной папки. Выберите уникальное имя.",false);return;}
                    if(p.contains("folder") && !id.equals(p.getString("folder",""))){
                        finish("FOLDER_CHANGED · Сначала отключите предыдущую папку.",false);return;}
                    p.edit().putString("folder",id).putString("label",label).putString("account",account).apply();
                    finish("Диск подключён. Папка доступна.",true);
                    CloudJob.retry(a.getApplicationContext());
                });
            } catch(Exception e){a.runOnUiThread(()->finish(e instanceof UploadQueue.Login?"Drive 401 · Повторите вход.":e instanceof UploadQueue.Permanent?"DRIVE_ACCESS · Проверьте доступ к папке и Drive API.":"DRIVE_ERROR · Проверьте сеть и доступность Drive.",false));}
        },"Drive folder").start();
    }
}
