package com.doubao.imagegrab;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 悬浮收图「收图夹」持久化（v1.10.0）。
 * 独立数据库 collect.db，不向 download.db / browser.db 混入尚未开始下载的条目。
 * - 条目按 id 升序即「收集顺序」；
 * - 同一规范化 URL 只保留一条，重复时直接返回已存在，不新增也不移动；
 * - selected 列保存勾选状态，true 为默认勾选。
 */
public class CollectStore {

    public static final int MAX_ITEMS = 500;
    public static final String ACTION_CHANGED = "com.doubao.imagegrab.action.COLLECT_CHANGED";
    private static final String DB_NAME = "collect.db";

    public static class Entry {
        public long id;
        public String url;
        public String normUrl;
        public boolean selected;
        public long createdAt;
    }

    private final Context ctx;
    private SQLiteDatabase db;

    public CollectStore(Context context) {
        this.ctx = context.getApplicationContext();
        this.db = ctx.openOrCreateDatabase(DB_NAME, Context.MODE_PRIVATE, null);
        this.db.execSQL("CREATE TABLE IF NOT EXISTS collect_items ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "url TEXT NOT NULL,"
                + "norm_url TEXT NOT NULL UNIQUE,"
                + "selected INTEGER NOT NULL DEFAULT 1,"
                + "created_at INTEGER NOT NULL)");
    }

    public synchronized int count() {
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT COUNT(*) FROM collect_items", null);
            return c.moveToFirst() ? c.getInt(0) : 0;
        } catch (Throwable t) {
            return 0;
        } finally {
            if (c != null) c.close();
        }
    }

    public synchronized Entry findByNorm(String normUrl) {
        if (normUrl == null) return null;
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT id,url,norm_url,selected,created_at FROM collect_items WHERE norm_url=? LIMIT 1",
                    new String[]{normUrl});
            if (c.moveToFirst()) return readEntry(c);
            return null;
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.close();
        }
    }

    /** 返回新增条目 id；已存在返回 -2；达到 500 上限返回 -1；其他失败返回 -3。 */
    public synchronized long add(String url, String normUrl, boolean selected, long createdAt) {
        if (url == null || normUrl == null) return -3;
        if (findByNorm(normUrl) != null) return -2;
        if (count() >= MAX_ITEMS) return -1;
        ContentValues cv = new ContentValues();
        cv.put("url", url);
        cv.put("norm_url", normUrl);
        cv.put("selected", selected ? 1 : 0);
        cv.put("created_at", createdAt);
        try {
            return db.insertWithOnConflict("collect_items", null, cv, SQLiteDatabase.CONFLICT_IGNORE);
        } catch (Throwable t) {
            return -3;
        }
    }

    public synchronized List<Entry> list() {
        List<Entry> out = new ArrayList<>();
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT id,url,norm_url,selected,created_at FROM collect_items ORDER BY id ASC", null);
            while (c.moveToNext()) out.add(readEntry(c));
        } catch (Throwable ignored) {
        } finally {
            if (c != null) c.close();
        }
        return out;
    }

    public synchronized long lastCreatedAt() {
        Cursor c = null;
        try {
            c = db.rawQuery("SELECT MAX(created_at) FROM collect_items", null);
            return c.moveToFirst() && !c.isNull(0) ? c.getLong(0) : 0;
        } catch (Throwable t) {
            return 0;
        } finally {
            if (c != null) c.close();
        }
    }

    /** 批量保存勾选状态（按 url 匹配，收集顺序与收集时间不变）。 */
    public synchronized void updateSelected(Map<String, Boolean> selectedByUrl) {
        if (selectedByUrl == null || selectedByUrl.isEmpty()) return;
        try {
            db.beginTransaction();
            for (Map.Entry<String, Boolean> e : selectedByUrl.entrySet()) {
                ContentValues cv = new ContentValues();
                cv.put("selected", Boolean.TRUE.equals(e.getValue()) ? 1 : 0);
                db.update("collect_items", cv, "url=?", new String[]{e.getKey()});
            }
            db.setTransactionSuccessful();
        } catch (Throwable ignored) {
        } finally {
            try {
                db.endTransaction();
            } catch (Throwable ignored) {
            }
        }
    }

    public synchronized void clear() {
        try {
            db.delete("collect_items", null, null);
            try {
                db.execSQL("DELETE FROM sqlite_sequence WHERE name='collect_items'");
            } catch (Throwable ignored) {
            }
        } catch (Throwable ignored) {
        }
    }

    private static Entry readEntry(Cursor c) {
        Entry e = new Entry();
        e.id = c.getLong(0);
        e.url = c.getString(1);
        e.normUrl = c.getString(2);
        e.selected = c.getInt(3) != 0;
        e.createdAt = c.getLong(4);
        return e;
    }

    /** 通知悬浮球徽标与其它已注册界面刷新数量（仅本应用内广播）。 */
    public static void notifyChanged(Context context) {
        if (context == null) return;
        try {
            Intent i = new Intent(ACTION_CHANGED);
            i.setPackage(context.getPackageName());
            context.sendBroadcast(i);
        } catch (Throwable ignored) {
        }
    }

    public synchronized void close() {
        try {
            if (db != null && db.isOpen()) db.close();
        } catch (Throwable ignored) {
        }
        db = null;
    }
}