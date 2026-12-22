package com.doubao.imagegrab;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 下载任务持久化（Android 自带 SQLite）：
 * - batches：一次「点下载」创建一批；
 * - tasks：每张图片一行，记录类型、系统下载 ID、状态、失败原因、重试次数和进度字节数。
 * 所有方法都 synchronized，调用方只需要保证不在主线程做大量操作。
 */
public class DownloadStore extends SQLiteOpenHelper {

    public static final String DB_NAME = "downloads.db";
    public static final int DB_VERSION = 1;

    // 任务状态
    public static final int ST_QUEUED = 0;   // 已入队，待提交
    public static final int ST_RUNNING = 1;  // 下载中
    public static final int ST_WAITING = 2;  // 等待系统网络 / 等待重试
    public static final int ST_SUCCESS = 3;  // 成功
    public static final int ST_FAILED = 4;   // 最终失败

    // 下载方式
    public static final int KIND_DM = 1;     // 系统 DownloadManager（无需登录凭据的普通 HTTP/HTTPS）
    public static final int KIND_INAPP = 2;  // 应用内流式下载（目标地址带 Cookie / 需要登录凭据）
    public static final int KIND_DATA = 3;   // data: / blob: 内嵌图片（已暂存为临时文件）

    public static class Task {
        public long id;
        public long batchId;
        public String url = "";
        public String name = "";
        public String mime = "";
        public int kind = KIND_DM;
        public String payload = "";
        public long dmId = -1;
        public int status = ST_QUEUED;
        public String error = "";
        public int retries = 0;
        public long totalBytes = 0;
        public long doneBytes = 0;
        public long createdAt = 0;
        public long updatedAt = 0;
    }

    public static class Batch {
        public long id;
        public String pageUrl = "";
        public String title = "";
        public long createdAt = 0;
        public int total = 0;
        public int success = 0;
        public int failed = 0;
    }

    public static class Seed {
        public String url = "";
        public String name = "";
        public String mime = "";
        public int kind = KIND_DM;
        public String payload = "";
    }

    public DownloadStore(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE batches(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "page_url TEXT," +
                "title TEXT," +
                "created_at INTEGER)");
        db.execSQL("CREATE TABLE tasks(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT," +
                "batch_id INTEGER," +
                "url TEXT," +
                "name TEXT," +
                "mime TEXT," +
                "kind INTEGER," +
                "payload TEXT," +
                "dm_id INTEGER DEFAULT -1," +
                "status INTEGER DEFAULT 0," +
                "error TEXT DEFAULT ''," +
                "retries INTEGER DEFAULT 0," +
                "total_bytes INTEGER DEFAULT 0," +
                "done_bytes INTEGER DEFAULT 0," +
                "created_at INTEGER," +
                "updated_at INTEGER)");
        db.execSQL("CREATE INDEX idx_tasks_batch ON tasks(batch_id)");
        db.execSQL("CREATE INDEX idx_tasks_status ON tasks(status)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // v1：初始版本，无升级逻辑
    }

    public synchronized long createBatch(String pageUrl, String title, long now) {
        ContentValues cv = new ContentValues();
        cv.put("page_url", pageUrl == null ? "" : pageUrl);
        cv.put("title", title == null ? "" : title);
        cv.put("created_at", now);
        return getWritableDatabase().insert("batches", null, cv);
    }

    public synchronized long addTask(long batchId, Seed s, long now) {
        ContentValues cv = new ContentValues();
        cv.put("batch_id", batchId);
        cv.put("url", s.url == null ? "" : s.url);
        cv.put("name", s.name == null ? "" : s.name);
        cv.put("mime", s.mime == null ? "" : s.mime);
        cv.put("kind", s.kind);
        cv.put("payload", s.payload == null ? "" : s.payload);
        cv.put("dm_id", -1);
        cv.put("status", ST_QUEUED);
        cv.put("error", "");
        cv.put("retries", 0);
        cv.put("total_bytes", 0);
        cv.put("done_bytes", 0);
        cv.put("created_at", now);
        cv.put("updated_at", now);
        return getWritableDatabase().insert("tasks", null, cv);
    }

    public synchronized void setDmId(long taskId, long dmId) {
        ContentValues cv = new ContentValues();
        cv.put("dm_id", dmId);
        cv.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("tasks", cv, "id=?", new String[]{String.valueOf(taskId)});
    }

    public synchronized void updateStatus(long taskId, int status, String error) {
        ContentValues cv = new ContentValues();
        cv.put("status", status);
        cv.put("error", error == null ? "" : error);
        cv.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("tasks", cv, "id=?", new String[]{String.valueOf(taskId)});
    }

    public synchronized void updateStatusRetries(long taskId, int status, String error, int retries) {
        ContentValues cv = new ContentValues();
        cv.put("status", status);
        cv.put("error", error == null ? "" : error);
        cv.put("retries", retries);
        cv.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("tasks", cv, "id=?", new String[]{String.valueOf(taskId)});
    }

    public synchronized void updateDmIdAndStatus(long taskId, long dmId, int status, String error) {
        ContentValues cv = new ContentValues();
        cv.put("dm_id", dmId);
        cv.put("status", status);
        cv.put("error", error == null ? "" : error);
        cv.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("tasks", cv, "id=?", new String[]{String.valueOf(taskId)});
    }

    public synchronized void updateProgress(long taskId, long done, long total) {
        ContentValues cv = new ContentValues();
        cv.put("done_bytes", done);
        cv.put("total_bytes", total);
        cv.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("tasks", cv, "id=?", new String[]{String.valueOf(taskId)});
    }

    public synchronized void updateName(long taskId, String name) {
        ContentValues cv = new ContentValues();
        cv.put("name", name);
        cv.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("tasks", cv, "id=?", new String[]{String.valueOf(taskId)});
    }

    public synchronized void markSuccess(long taskId, long doneBytes, long totalBytes) {
        ContentValues cv = new ContentValues();
        cv.put("status", ST_SUCCESS);
        cv.put("error", "");
        cv.put("done_bytes", doneBytes);
        if (totalBytes > 0) cv.put("total_bytes", totalBytes);
        cv.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("tasks", cv, "id=?", new String[]{String.valueOf(taskId)});
    }

    public synchronized Task getTask(long taskId) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM tasks WHERE id=?", new String[]{String.valueOf(taskId)})) {
            if (c.moveToFirst()) return readTask(c);
        }
        return null;
    }

    public synchronized List<Task> getTasks(long batchId) {
        List<Task> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM tasks WHERE batch_id=? ORDER BY id", new String[]{String.valueOf(batchId)})) {
            while (c.moveToNext()) list.add(readTask(c));
        }
        return list;
    }

    /** 所有未结束的任务（跨批次），供轮询与恢复使用。 */
    public synchronized List<Task> getActiveTasks() {
        List<Task> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM tasks WHERE status IN (0,1,2) ORDER BY id", null)) {
            while (c.moveToNext()) list.add(readTask(c));
        }
        return list;
    }

    public synchronized List<Task> getFailedTasks(long batchId) {
        List<Task> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM tasks WHERE batch_id=? AND status=? ORDER BY id",
                new String[]{String.valueOf(batchId), String.valueOf(ST_FAILED)})) {
            while (c.moveToNext()) list.add(readTask(c));
        }
        return list;
    }

    public synchronized long getLatestBatchId() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id FROM batches ORDER BY id DESC LIMIT 1", null)) {
            if (c.moveToFirst()) return c.getLong(0);
        }
        return -1;
    }

    public synchronized Batch getBatch(long batchId) {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT b.id, b.page_url, b.title, b.created_at," +
                        " (SELECT COUNT(*) FROM tasks t WHERE t.batch_id=b.id) AS total," +
                        " (SELECT COUNT(*) FROM tasks t WHERE t.batch_id=b.id AND t.status=3) AS success," +
                        " (SELECT COUNT(*) FROM tasks t WHERE t.batch_id=b.id AND t.status=4) AS failed" +
                        " FROM batches b WHERE b.id=?",
                new String[]{String.valueOf(batchId)})) {
            if (c.moveToFirst()) {
                Batch b = new Batch();
                b.id = c.getLong(0);
                b.pageUrl = c.getString(1);
                b.title = c.getString(2);
                b.createdAt = c.getLong(3);
                b.total = c.getInt(4);
                b.success = c.getInt(5);
                b.failed = c.getInt(6);
                return b;
            }
        }
        return null;
    }

    public synchronized List<Batch> getRecentBatches(int limit) {
        List<Batch> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT b.id, b.page_url, b.title, b.created_at," +
                        " (SELECT COUNT(*) FROM tasks t WHERE t.batch_id=b.id) AS total," +
                        " (SELECT COUNT(*) FROM tasks t WHERE t.batch_id=b.id AND t.status=3) AS success," +
                        " (SELECT COUNT(*) FROM tasks t WHERE t.batch_id=b.id AND t.status=4) AS failed" +
                        " FROM batches b ORDER BY b.id DESC LIMIT " + (limit > 0 ? limit : 20), null)) {
            while (c.moveToNext()) {
                Batch b = new Batch();
                b.id = c.getLong(0);
                b.pageUrl = c.getString(1);
                b.title = c.getString(2);
                b.createdAt = c.getLong(3);
                b.total = c.getInt(4);
                b.success = c.getInt(5);
                b.failed = c.getInt(6);
                list.add(b);
            }
        }
        return list;
    }

    public synchronized Set<String> getBatchNames(long batchId) {
        Set<String> set = new HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT name FROM tasks WHERE batch_id=?", new String[]{String.valueOf(batchId)})) {
            while (c.moveToNext()) {
                String n = c.getString(0);
                if (n != null && !n.isEmpty()) set.add(n);
            }
        }
        return set;
    }

    private static Task readTask(Cursor c) {
        Task t = new Task();
        t.id = c.getLong(c.getColumnIndexOrThrow("id"));
        t.batchId = c.getLong(c.getColumnIndexOrThrow("batch_id"));
        t.url = nvl(c.getString(c.getColumnIndexOrThrow("url")));
        t.name = nvl(c.getString(c.getColumnIndexOrThrow("name")));
        t.mime = nvl(c.getString(c.getColumnIndexOrThrow("mime")));
        t.kind = c.getInt(c.getColumnIndexOrThrow("kind"));
        t.payload = nvl(c.getString(c.getColumnIndexOrThrow("payload")));
        t.dmId = c.getLong(c.getColumnIndexOrThrow("dm_id"));
        t.status = c.getInt(c.getColumnIndexOrThrow("status"));
        t.error = nvl(c.getString(c.getColumnIndexOrThrow("error")));
        t.retries = c.getInt(c.getColumnIndexOrThrow("retries"));
        t.totalBytes = c.getLong(c.getColumnIndexOrThrow("total_bytes"));
        t.doneBytes = c.getLong(c.getColumnIndexOrThrow("done_bytes"));
        t.createdAt = c.getLong(c.getColumnIndexOrThrow("created_at"));
        t.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"));
        return t;
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }
}