package com.venombanchecker.app;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * App-private SQLite storage for check history.
 *
 * History is append-only by owner rule: this class deliberately
 * has no delete or update API, and database triggers abort any
 * DELETE/UPDATE on the history table, so no code path (including
 * a future one) can quietly remove or rewrite a saved check.
 * Rows are ordered by an autoincrement id: the newest check has
 * the highest id and reads come back newest first, exactly like
 * the old SharedPreferences JSON list.
 *
 * Migration from that JSON list is a single transaction: the
 * legacy entries (newest first) are inserted oldest first so ids
 * preserve the original order, and a meta row records that the
 * migration committed. Store only removes the legacy JSON after
 * this transaction succeeds, so a crash mid-migration can neither
 * lose nor duplicate history.
 */
final class HistoryDb extends SQLiteOpenHelper {
    private static final String DB_NAME = "venom_history.db";
    private static final int DB_VERSION = 1;

    private static final String COLUMNS =
            "phone, iso, country, status, official, checked_at,"
                    + " source, entry_id, ban_info";

    HistoryDb(Context ctx) {
        super(ctx.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        try { setWriteAheadLoggingEnabled(true); }
        catch (Exception ignored) {}
    }

    @Override public void onCreate(SQLiteDatabase db) {
        createSchema(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db,
                                     int oldVersion, int newVersion) {
        // Never drop history on upgrade. Version 1 is the first
        // schema; future versions must add, not replace.
        createSchema(db);
    }

    private static void createSchema(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS history ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "phone TEXT NOT NULL, "
                + "iso TEXT, "
                + "country TEXT, "
                + "status TEXT NOT NULL, "
                + "official INTEGER NOT NULL DEFAULT 0, "
                + "checked_at INTEGER NOT NULL DEFAULT 0, "
                + "source TEXT NOT NULL DEFAULT 'app', "
                + "entry_id TEXT, "
                + "ban_info TEXT NOT NULL DEFAULT '{}')");
        db.execSQL("CREATE TABLE IF NOT EXISTS history_meta ("
                + "key TEXT PRIMARY KEY, value TEXT)");
        db.execSQL("CREATE INDEX IF NOT EXISTS history_checked_at"
                + " ON history(checked_at DESC)");
        db.execSQL("CREATE INDEX IF NOT EXISTS history_phone"
                + " ON history(phone)");
        db.execSQL("CREATE TRIGGER IF NOT EXISTS history_no_delete"
                + " BEFORE DELETE ON history BEGIN"
                + " SELECT RAISE(ABORT, 'history is append-only'); END");
        db.execSQL("CREATE TRIGGER IF NOT EXISTS history_no_update"
                + " BEFORE UPDATE ON history BEGIN"
                + " SELECT RAISE(ABORT, 'history is append-only'); END");
    }

    private String meta(SQLiteDatabase db, String key) {
        Cursor c = db.query("history_meta", new String[]{"value"},
                "key=?", new String[]{key}, null, null, null);
        try {
            return c.moveToFirst() ? c.getString(0) : null;
        } finally {
            c.close();
        }
    }

    boolean isMigrated() {
        return "1".equals(meta(getReadableDatabase(), "migrated"));
    }

    int migratedCount() {
        String v = meta(getReadableDatabase(), "migrated_count");
        try { return v == null ? -1 : Integer.parseInt(v); }
        catch (Exception e) { return -1; }
    }

    /**
     * One-time migration of the legacy list (newest first).
     * Atomic: either every entry and the migrated marker land,
     * or nothing does and the legacy JSON stays authoritative.
     */
    void migrate(List<Store.Entry> newestFirst) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            if ("1".equals(meta(db, "migrated"))) {
                db.setTransactionSuccessful();
                return;
            }
            if (size(db) > 0) {
                // Rows without a migration marker cannot be told
                // apart from a partial copy; refuse rather than
                // duplicate history. The legacy JSON is untouched.
                throw new IllegalStateException(
                        "history rows without migration marker");
            }
            for (int i = newestFirst.size() - 1; i >= 0; i--) {
                insert(db, newestFirst.get(i));
            }
            ContentValues marker = new ContentValues();
            marker.put("key", "migrated");
            marker.put("value", "1");
            db.insertOrThrow("history_meta", null, marker);
            ContentValues count = new ContentValues();
            count.put("key", "migrated_count");
            count.put("value", String.valueOf(newestFirst.size()));
            db.insertOrThrow("history_meta", null, count);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    private static long insert(SQLiteDatabase db, Store.Entry e) {
        ContentValues v = new ContentValues();
        v.put("phone", e.phone);
        v.put("iso", e.countryIso);
        v.put("country", e.countryName);
        v.put("status", e.status == null ? "unknown" : e.status);
        v.put("official", e.needOfficialWa ? 1 : 0);
        v.put("checked_at", e.checkedAt);
        v.put("source", e.source == null ? "app" : e.source);
        v.put("entry_id", e.id);
        v.put("ban_info", Json.write(Checker.sanitizeBanInfo(e.banInfo)));
        return db.insertOrThrow("history", null, v);
    }

    /** Append one check. There is no delete/update counterpart. */
    void add(Store.Entry e) {
        insert(getWritableDatabase(), e);
    }

    private static Store.Entry fromCursor(Cursor c) {
        Store.Entry e = new Store.Entry();
        e.phone = c.getString(0);
        e.countryIso = c.getString(1);
        e.countryName = c.getString(2);
        e.status = c.getString(3);
        if (!"active".equals(e.status) && !"banned".equals(e.status)
                && !"blocked".equals(e.status)) e.status = "unknown";
        e.needOfficialWa = c.getInt(4) != 0;
        e.checkedAt = c.getLong(5);
        e.source = Store.cleanSource(c.getString(6));
        e.id = c.getString(7);
        String banInfo = c.getString(8);
        try {
            e.banInfo = Checker.sanitizeBanInfo(
                    Json.obj(Json.parse(banInfo == null ? "{}" : banInfo)));
        } catch (Exception corrupt) {
            e.banInfo = new LinkedHashMap<>();
        }
        return e;
    }

    /** Newest first. A negative limit reads everything. */
    List<Store.Entry> page(int offset, int limit) {
        List<Store.Entry> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT " + COLUMNS + " FROM history"
                        + " ORDER BY id DESC LIMIT ? OFFSET ?",
                new String[]{String.valueOf(limit),
                        String.valueOf(Math.max(0, offset))});
        try {
            while (c.moveToNext()) {
                Store.Entry e = fromCursor(c);
                if (e.phone != null) out.add(e);
            }
        } finally {
            c.close();
        }
        return out;
    }

    private static int size(SQLiteDatabase db) {
        Cursor c = db.rawQuery("SELECT COUNT(*) FROM history", null);
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    int size() {
        return size(getReadableDatabase());
    }

    // counts: [total, banned, notBanned, officialRequired,
    //          today, thisWeek, unknown] — same shape as Store.
    int[] counts(long dayStart, long weekStart) {
        int[] out = new int[7];
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT COUNT(*),"
                        + " COALESCE(SUM(status='banned'),0),"
                        + " COALESCE(SUM(status='active'),0),"
                        + " COALESCE(SUM(status='blocked'),0),"
                        + " COALESCE(SUM(checked_at>=?),0),"
                        + " COALESCE(SUM(checked_at>=?),0),"
                        + " COALESCE(SUM(status NOT IN"
                        + " ('banned','active','blocked')),0)"
                        + " FROM history",
                new String[]{String.valueOf(dayStart),
                        String.valueOf(weekStart)});
        try {
            if (c.moveToFirst()) {
                for (int i = 0; i < out.length; i++) out[i] = c.getInt(i);
            }
        } finally {
            c.close();
        }
        return out;
    }
}
