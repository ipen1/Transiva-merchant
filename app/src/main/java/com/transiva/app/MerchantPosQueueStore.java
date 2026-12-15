package com.transiva.app;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.HashSet;
import java.util.Set;

/** Persists queue entries separately from the outlet snapshot under one SQLite transaction. */
final class MerchantPosQueueStore {
    private final MerchantPosPending legacy;
    private final File file;

    MerchantPosQueueStore(MerchantPosPending legacy) {
        this.legacy = legacy;
        this.file = new File(legacy.path().getPath() + ".sqlite");
    }

    JSONObject load() throws Exception {
        try (SQLiteDatabase db = open();
             Cursor state = db.rawQuery("SELECT json FROM snapshot WHERE id=1", null)) {
            if (state.moveToFirst()) {
                JSONObject result = new JSONObject(state.getString(0));
                try (Cursor queue = db.rawQuery("SELECT json FROM queue ORDER BY position", null)) {
                    JSONArray entries = new JSONArray();
                    while (queue.moveToNext()) entries.put(new JSONObject(queue.getString(0)));
                    result.put("queue", entries);
                }
                return result;
            }
        }
        JSONObject previous = legacy.read();
        if (previous != null) write(previous);
        return previous;
    }

    void write(JSONObject state) throws Exception {
        JSONArray entries = state.optJSONArray("queue");
        JSONObject snapshot = new JSONObject();
        java.util.Iterator<String> names = state.keys();
        while (names.hasNext()) {
            String name = names.next();
            if (!"queue".equals(name)) snapshot.put(name, state.get(name));
        }
        try (SQLiteDatabase db = open()) {
            db.beginTransaction();
            try {
                ContentValues values = new ContentValues();
                values.put("id", 1);
                values.put("json", snapshot.toString());
                db.replaceOrThrow("snapshot", null, values);
                java.util.Map<String,Integer> previous = new java.util.HashMap<>();
                try (Cursor rows = db.rawQuery("SELECT request, position FROM queue", null)) {
                    while (rows.moveToNext()) previous.put(rows.getString(0),rows.getInt(1));
                }
                Set<String> kept = new HashSet<>();
                for (int index = 0; entries != null && index < entries.length(); index++) {
                    JSONObject item = entries.getJSONObject(index);
                    String key = item.getString("request");
                    if (!kept.add(key)) throw new IllegalStateException("Referensi antrean ganda");
                    Integer oldPosition = previous.remove(key);
                    if (oldPosition == null) {
                        ContentValues entry = new ContentValues();
                        entry.put("request", key);
                        entry.put("position", index);
                        entry.put("json", item.toString());
                        db.insertOrThrow("queue", null, entry);
                    } else if (oldPosition != index) {
                        db.execSQL("UPDATE queue SET position=? WHERE request=?", new Object[]{index, key});
                    }
                }
                for (String key : previous.keySet()) db.delete("queue", "request=?", new String[]{key});
                db.setTransactionSuccessful();
            } finally {
                db.endTransaction();
            }
        }
    }

    private SQLiteDatabase open() {
        SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file, null);
        db.execSQL("CREATE TABLE IF NOT EXISTS snapshot (id INTEGER PRIMARY KEY, json TEXT NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS queue (request TEXT PRIMARY KEY, position INTEGER NOT NULL, json TEXT NOT NULL)");
        return db;
    }
}
