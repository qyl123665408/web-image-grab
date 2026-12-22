package com.doubao.imagegrab;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * 内置浏览器历史记录与书签收藏的 SQLite 持久化（v1.4.0）。
 * 数据库独立于下载任务库（browser.db），不会影响已有下载历史。
 */
final class BrowserStore {

    static class Entry {
        long id;
        String url = "";
        String title = "";
        long time;
        int visits;
    }

    private static final String DB_NAME = "browser.db";
    private static final int DB_VERSION = 1;
    private static final int MAX_HISTORY = 1000;

    private final Helper helper;

    BrowserStore(Context ctx) {
        helper = new Helper(ctx.getApplicationContext());
    }

    void close() {
        try {
            helper.close();
        } catch (Exception ignored) {
        }
    }

    // ==================== 历史记录 ====================

    /** 记录一次访问：同一 URL 去重并更新最近访问时间与访问次数；只保留最近 MAX_HISTORY 条。 */
    synchronized void recordVisit(String url, String title) {
        if (!isWebUrl(url)) return;
        long now = System.currentTimeMillis();
        String t = cleanTitle(title, url);
        SQLiteDatabase db = null;
        try {
            db = helper.getWritableDatabase();
            db.beginTransaction();
            Cursor c = db.rawQuery("SELECT id, visit_count FROM history WHERE url = ? LIMIT 1", new String[]{url});
            try {
                if (c.moveToFirst()) {
                    long id = c.getLong(0);
                    int visits = c.getInt(1) + 1;
                    ContentValues cv = new ContentValues();
                    cv.put("visited_at", now);
                    cv.put("visit_count", visits);
                    if (title != null && !title.trim().isEmpty()) cv.put("title", t);
                    db.update("history", cv, "id = ?", new String[]{String.valueOf(id)});
                } else {
                    ContentValues cv = new ContentValues();
                    cv.put("url", url);
                    cv.put("title", t);
                    cv.put("visited_at", now);
                    cv.put("visit_count", 1);
                    db.insert("history", null, cv);
                }
            } finally {
                c.close();
            }
            db.execSQL("DELETE FROM history WHERE id NOT IN "
                    + "(SELECT id FROM history ORDER BY visited_at DESC LIMIT " + MAX_HISTORY + ")");
            db.setTransactionSuccessful();
        } catch (Exception ignored) {
        } finally {
            if (db != null) {
                try {
                    db.endTransaction();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** 页面标题异步到达后更新历史记录与书签中的标题。 */
    synchronized void updateTitle(String url, String title) {
        if (!isWebUrl(url) || title == null || title.trim().isEmpty()) return;
        String t = cleanTitle(title, url);
        try {
            SQLiteDatabase db = helper.getWritableDatabase();
            ContentValues cv = new ContentValues();
            cv.put("title", t);
            db.update("history", cv, "url = ?", new String[]{url});
            db.update("bookmarks", cv, "url = ?", new String[]{url});
        } catch (Exception ignored) {
        }
    }

    synchronized List<Entry> listHistory(int limit) {
        List<Entry> out = new ArrayList<>();
        int safeLimit = Math.max(1, Math.min(limit, MAX_HISTORY));
        Cursor c = null;
        try {
            SQLiteDatabase db = helper.getReadableDatabase();
            c = db.rawQuery("SELECT id, url, title, visited_at, visit_count FROM history "
                    + "ORDER BY visited_at DESC LIMIT " + safeLimit, null);
            while (c.moveToNext()) {
                Entry e = new Entry();
                e.id = c.getLong(0);
                e.url = safe(c.getString(1));
                e.title = safe(c.getString(2));
                e.time = c.getLong(3);
                e.visits = c.getInt(4);
                out.add(e);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    synchronized int historyCount() {
        return count("history");
    }

    synchronized void deleteHistory(long id) {
        try {
            helper.getWritableDatabase().delete("history", "id = ?", new String[]{String.valueOf(id)});
        } catch (Exception ignored) {
        }
    }

    synchronized void clearHistory() {
        try {
            helper.getWritableDatabase().delete("history", null, null);
        } catch (Exception ignored) {
        }
    }

    // ==================== 书签 ====================

    synchronized boolean isBookmarked(String url) {
        if (!isWebUrl(url)) return false;
        Cursor c = null;
        try {
            c = helper.getReadableDatabase().rawQuery(
                    "SELECT 1 FROM bookmarks WHERE url = ? LIMIT 1", new String[]{url});
            return c.moveToFirst();
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.close();
        }
    }

    synchronized void addBookmark(String url, String title) {
        if (!isWebUrl(url)) return;
        String t = cleanTitle(title, url);
        try {
            SQLiteDatabase db = helper.getWritableDatabase();
            ContentValues cv = new ContentValues();
            cv.put("url", url);
            cv.put("title", t);
            cv.put("created_at", System.currentTimeMillis());
            Cursor c = db.rawQuery("SELECT id FROM bookmarks WHERE url = ? LIMIT 1", new String[]{url});
            try {
                if (c.moveToFirst()) {
                    cv.remove("created_at");
                    db.update("bookmarks", cv, "id = ?", new String[]{String.valueOf(c.getLong(0))});
                } else {
                    db.insert("bookmarks", null, cv);
                }
            } finally {
                c.close();
            }
        } catch (Exception ignored) {
        }
    }

    synchronized void removeBookmark(String url) {
        if (!isWebUrl(url)) return;
        try {
            helper.getWritableDatabase().delete("bookmarks", "url = ?", new String[]{url});
        } catch (Exception ignored) {
        }
    }

    synchronized List<Entry> listBookmarks() {
        List<Entry> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = helper.getReadableDatabase().rawQuery(
                    "SELECT id, url, title, created_at FROM bookmarks ORDER BY created_at DESC", null);
            while (c.moveToNext()) {
                Entry e = new Entry();
                e.id = c.getLong(0);
                e.url = safe(c.getString(1));
                e.title = safe(c.getString(2));
                e.time = c.getLong(3);
                out.add(e);
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    synchronized int bookmarkCount() {
        return count("bookmarks");
    }

    synchronized void clearBookmarks() {
        try {
            helper.getWritableDatabase().delete("bookmarks", null, null);
        } catch (Exception ignored) {
        }
    }

    // ==================== 工具 ====================

    private int count(String table) {
        Cursor c = null;
        try {
            c = helper.getReadableDatabase().rawQuery("SELECT COUNT(*) FROM " + table, null);
            return c.moveToFirst() ? c.getInt(0) : 0;
        } catch (Exception e) {
            return 0;
        } finally {
            if (c != null) c.close();
        }
    }

    static boolean isWebUrl(String url) {
        return url != null && (url.startsWith("http://") || url.startsWith("https://"));
    }

    private static String cleanTitle(String title, String url) {
        String t = title == null ? "" : title.replace('\n', ' ').replace('\r', ' ').trim();
        if (t.length() > 300) t = t.substring(0, 300);
        return t.isEmpty() ? safe(url) : t;
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static class Helper extends SQLiteOpenHelper {
        Helper(Context ctx) {
            super(ctx, DB_NAME, null, DB_VERSION);
        }

        @Override
        public void onCreate(SQLiteDatabase db) {
            db.execSQL("CREATE TABLE IF NOT EXISTS history ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "url TEXT NOT NULL UNIQUE, "
                    + "title TEXT NOT NULL DEFAULT '', "
                    + "visited_at INTEGER NOT NULL, "
                    + "visit_count INTEGER NOT NULL DEFAULT 1)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_history_time ON history(visited_at DESC)");
            db.execSQL("CREATE TABLE IF NOT EXISTS bookmarks ("
                    + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                    + "url TEXT NOT NULL UNIQUE, "
                    + "title TEXT NOT NULL DEFAULT '', "
                    + "created_at INTEGER NOT NULL)");
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_bookmarks_time ON bookmarks(created_at DESC)");
        }

        @Override
        public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
            // v1：首版，无历史升级路径
        }
    }
}