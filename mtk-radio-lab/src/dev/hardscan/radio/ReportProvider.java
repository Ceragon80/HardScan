package dev.hardscan.radio;

import android.app.Activity;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.widget.Toast;
import java.io.*;

public final class ReportProvider extends ContentProvider {
    static final String AUTH = "dev.hardscan.radio.lab2.reports";
    private static final String MIME = "application/x-ndjson";

    static void choose(Activity a,File log,boolean direct) {
        if(log==null || !log.isFile() || !log.getName().matches("live-[0-9]+\\.jsonl")
                || CloudJob.recording.get()!=0) {
            Toast.makeText(a,"Сначала завершите запись",Toast.LENGTH_LONG).show();return;
        }
        android.widget.LinearLayout box=new android.widget.LinearLayout(a);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad=(int)(20*a.getResources().getDisplayMetrics().density);
        box.setPadding(pad,0,pad,0);
        android.widget.TextView help=new android.widget.TextView(a);
        help.setText(log.getName()+"\nБез галочек отправляется только очищенный LTE-отчёт. "+
                "Чтобы отправить исходные файлы вместо него, отметьте один или оба. Автоматические настройки сохранятся.");
        box.addView(help);
        android.widget.CheckBox json=new android.widget.CheckBox(a), raw=new android.widget.CheckBox(a);
        json.setText("Исходный журнал JSONL");
        boolean exists=RawTee.forLog(log).isFile();
        raw.setEnabled(exists);
        raw.setText(exists?"Сырой поток модема (.bin.gz)":"Сырой поток недоступен для этой записи");
        box.addView(json);box.addView(raw);
        new android.app.AlertDialog.Builder(a).setTitle("Ручная отправка").setView(box)
          .setNegativeButton("Отмена",null).setPositiveButton("Далее",(d,w)->{
            ManualExport pick=new ManualExport(log,json.isChecked(),raw.isChecked());
            String destination=direct?"В очередь Google Диска · "+CloudJob.prefs(a).getString("label",""):
                "Выберите папку и подтвердите сохранение в Диске. Если Диск недоступен, выберите приложение.";
            String warning=pick.original || pick.raw?
                "\n\nИсходники без очистки могут содержать GPS, идентификаторы абонента, параметры сети и сигнализацию. "+
                "Передавайте только доверенному получателю.":"";
            new android.app.AlertDialog.Builder(a).setTitle("Передать выбранные файлы?")
              .setMessage(pick.description()+warning+"\n\n"+destination)
              .setNegativeButton("Отмена",null)
              .setPositiveButton("Передать",(dialog,which)->share(a,pick,direct)).show();
          }).show();
    }
    static void share(Activity a,ManualExport pick,boolean direct) {
        new Thread(()->{
            try {
                if(CloudJob.recording.get()!=0) throw new IOException();
                if(direct) {
                    pick.validate(a.getFilesDir());
                    CloudJob.manual(a.getApplicationContext(),pick);
                    a.runOnUiThread(()->Toast.makeText(a,CloudJob.summary(a),Toast.LENGTH_LONG).show());
                    return;
                }
                File[] files=pick.prepare(a.getFilesDir(),a.getCacheDir());
                a.runOnUiThread(()->{
                    if(a.isFinishing() || a.isDestroyed() || CloudJob.recording.get()!=0) {
                        ManualExport.discard(files[0].getParentFile());
                        if(!a.isDestroyed())Toast.makeText(a,"Передача отменена",Toast.LENGTH_LONG).show();
                        return;
                    }
                    launch(a,files);
                });
            } catch(Exception e) {
                a.runOnUiThread(()->Toast.makeText(a,"Передача отменена. Проверьте завершение записи, наличие выбранных файлов и свободное место.",Toast.LENGTH_LONG).show());
            }
        },"Manual export").start();
    }
    static Intent intent(File[] files) {
        java.util.ArrayList<Uri> uris=new java.util.ArrayList<>();
        for(File f:files)uris.add(new Uri.Builder().scheme("content").authority(AUTH)
                .appendPath(f.getParentFile().getName()).appendPath(f.getName()).build());
        boolean multi=files.length>1;
        Intent send=new Intent(multi?Intent.ACTION_SEND_MULTIPLE:Intent.ACTION_SEND)
                .setType(multi?"application/*":mime(files[0]))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if(multi)send.putParcelableArrayListExtra(Intent.EXTRA_STREAM,uris);
        else send.putExtra(Intent.EXTRA_STREAM,uris.get(0));
        ClipData clip=ClipData.newRawUri("Radio Lab",uris.get(0));
        for(int i=1;i<uris.size();i++)clip.addItem(new ClipData.Item(uris.get(i)));
        send.setClipData(clip);
        return send;
    }
    static String mime(File f){return f.getName().endsWith(".gz")?"application/gzip":MIME;}
    private static void launch(Activity a,File[] files) {
        if(CloudJob.recording.get()!=0){Toast.makeText(a,"Завершите запись",Toast.LENGTH_LONG).show();return;}
        Intent send=intent(files);
        try {
            a.startActivity(new Intent(send).setPackage("com.google.android.apps.docs"));
        } catch(ActivityNotFoundException | SecurityException unavailable) {
            if(files.length>1) {
                android.app.AlertDialog singles=new android.app.AlertDialog.Builder(a).setTitle("Диск не принял два файла")
                    .setMessage("Отправьте их по одному. После возврата выберите второй файл.")
                    .setPositiveButton("JSONL",null).setNeutralButton("Raw",null)
                    .setNegativeButton("Закрыть",null).show();
                singles.getButton(-1).setOnClickListener(v->launch(a,new File[]{files[0]}));
                singles.getButton(-3).setOnClickListener(v->launch(a,new File[]{files[1]}));
                return;
            }
            try {a.startActivity(Intent.createChooser(send,"Передать файл Radio Lab"));}
            catch(ActivityNotFoundException | SecurityException failed){
                Toast.makeText(a,"Нет приложения для отправки",Toast.LENGTH_LONG).show();
            }
        }
    }

    @Override public boolean onCreate() { return true; }

    private File file(Uri uri) {
        if(!"content".equals(uri.getScheme()) || !AUTH.equals(uri.getAuthority())
                || uri.getPathSegments().size()!=2) return null;
        String id=uri.getPathSegments().get(0), name=uri.getLastPathSegment();
        if(!ManualExport.permitted(id,name))return null;
        File f=new File(new File(new File(getContext().getCacheDir(),"manual-reports"),id),name);
        return f.isFile()?f:null;
    }

    @Override public String getType(Uri u) { File f=file(u);return f==null?null:mime(f); }

    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        File f = file(u);
        if (f == null || !"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri u, String[] columns, String selection, String[] args, String order) {
        File f = file(u);
        if (f == null) return null;
        if (columns == null) columns = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String key : columns) {
            if (OpenableColumns.DISPLAY_NAME.equals(key)) row.add(f.getName());
            else if (OpenableColumns.SIZE.equals(key)) row.add(f.length());
            else row.add(null);
        }
        return cursor;
    }
    @Override public Uri insert(Uri u, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri u, String s, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri u, ContentValues v, String s, String[] args) { throw new UnsupportedOperationException(); }
}
