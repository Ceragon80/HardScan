package io.hardscan.mobile;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

final class Inventory extends SQLiteOpenHelper {
    record Equipment(long id, String code, String format, String comment, String photo, long savedAt) {}

    Inventory(Context context) {
        super(context, "hardscan.db", null, 1);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE sites (number TEXT PRIMARY KEY NOT NULL)");
        db.execSQL("""
                CREATE TABLE equipment (
                    id INTEGER PRIMARY KEY,
                    site TEXT NOT NULL REFERENCES sites(number),
                    code TEXT NOT NULL,
                    format TEXT NOT NULL,
                    comment TEXT NOT NULL,
                    photo TEXT,
                    saved_at INTEGER NOT NULL
                )
                """);
        db.execSQL("CREATE INDEX equipment_site ON equipment(site, id)");
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        throw new IllegalStateException("Нет миграции базы " + oldVersion + " → " + newVersion);
    }

    void openSite(String number) {
        ContentValues site = new ContentValues();
        site.put("number", number);
        getWritableDatabase().insertWithOnConflict("sites", null, site, SQLiteDatabase.CONFLICT_IGNORE);
    }

    List<String> sites() {
        List<String> sites = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT number FROM sites ORDER BY rowid DESC", null)) {
            while (cursor.moveToNext()) sites.add(cursor.getString(0));
        }
        return sites;
    }

    List<Equipment> equipment(String site) {
        List<Equipment> equipment = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery("""
                SELECT id, code, format, comment, photo, saved_at
                FROM equipment WHERE site = ? ORDER BY id DESC
                """, new String[]{site})) {
            while (cursor.moveToNext()) {
                equipment.add(new Equipment(cursor.getLong(0), cursor.getString(1),
                        cursor.getString(2), cursor.getString(3), cursor.getString(4), cursor.getLong(5)));
            }
        }
        return equipment;
    }

    void save(String site, String code, String format, String comment, String photo) {
        ContentValues entry = new ContentValues();
        entry.put("site", site);
        entry.put("code", code);
        entry.put("format", format);
        entry.put("comment", comment);
        entry.put("photo", photo);
        entry.put("saved_at", System.currentTimeMillis());
        getWritableDatabase().insertOrThrow("equipment", null, entry);
    }
}
