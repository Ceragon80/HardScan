package dev.hardscan.radio;

import android.app.Activity;
import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.widget.Toast;
import java.io.*;
import java.util.UUID;

public final class ReportProvider extends ContentProvider {
    static final String AUTH = "dev.hardscan.radio.lab2.reports";
    private static final String MIME = "application/x-ndjson";

    static void share(Activity a, File input) {
        new Thread(() -> {
            File dir = new File(a.getCacheDir(), "lte-reports");
            dir.mkdirs();
            File[] old = dir.listFiles();
            if (old != null) for (File f : old)
                if (System.currentTimeMillis() - f.lastModified() > 86400000L) f.delete();
            File report = new File(dir, "RadioLab2-" + UUID.randomUUID() + ".jsonl");
            try {
                LteReport.write(input, report);
            } catch (Exception e) {
                report.delete();
                a.runOnUiThread(() -> Toast.makeText(a, "Проверьте завершение записи, наличие LTE-метрик и свободное место", Toast.LENGTH_LONG).show());
                return;
            }
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed()) return;
                Uri uri = new Uri.Builder().scheme("content").authority(AUTH).appendPath(report.getName()).build();
                Intent send = new Intent(Intent.ACTION_SEND).setType(MIME)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                send.setClipData(ClipData.newRawUri(report.getName(), uri));
                try {
                    a.startActivity(new Intent(send).setPackage("com.google.android.apps.docs"));
                } catch (ActivityNotFoundException | SecurityException unavailable) {
                    try {
                        a.startActivity(Intent.createChooser(send, "Передать LTE-отчёт"));
                    } catch (ActivityNotFoundException | SecurityException failed) {
                        Toast.makeText(a, "Нет приложения для отправки отчёта", Toast.LENGTH_LONG).show();
                    }
                }
            });
        }, "LTE report").start();
    }

    @Override public boolean onCreate() { return true; }

    private File file(Uri uri) {
        String name = uri.getLastPathSegment();
        if (!AUTH.equals(uri.getAuthority()) || uri.getPathSegments().size() != 1 ||
                name == null || !name.matches("RadioLab2-[a-f0-9-]{36}\\.jsonl")) return null;
        File f = new File(new File(getContext().getCacheDir(), "lte-reports"), name);
        return f.isFile() ? f : null;
    }

    @Override public String getType(Uri u) { return file(u) == null ? null : MIME; }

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
