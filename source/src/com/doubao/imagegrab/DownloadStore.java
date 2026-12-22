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
 * 下载任务持久化（Android 自带 SQLite）。
 * v2（v1.3.0）：
 * - batches 增加 type（0 相册 / 1 ZIP）、base_name（自定义名称）、start_num（起始编号）、
 *   dest_uri（ZIP 目标 SAF 地址）、state/state_msg（ZIP 任务状态）、packed（已打包数量）；
 * - tasks 增加 seq（提交时固定的保存顺序，1 起始；跳过失败项后重新连续编号）、staging（ZIP 原图暂存路径）；
 * - 采用增量升级（ALTER TABLE ADD COLUMN），保留 v1.2.0 已有下载历史。
 * 所有方法都 synchronized，调用方只需要保证不在主线程做大量操作。
 */
public class DownloadStore extends SQLiteOpenHelper {

    public static final String DB_NAME = "downloads.db";
    public static final int DB_VERSION = 2;

    // 任务状态
    public static final int ST_QUEUED = 0;   // 已入队，待提交
    public static final int ST_RUNNING = 1;  // 下载中
    public static final int ST_WAITING = 2;  // 等待系统网络 / 等待重试
    public static final int ST_SUCCESS = 3;  // 成功
    public static final int ST_FAILED = 4;   // 最终失败
    public static final int ST_SKIPPED = 5;  // 用户确认跳过的失败项（仅 ZIP）

    // 下载方式
    public static final int KIND_DM = 1;     // 系统 DownloadManager（无需登录凭据的普通 HTTP/HTTPS）
    public static final int KIND_INAPP = 2;  // 应用内流式下载（相册：目标地址带 Cookie；ZIP：直接流式写入暂存区）
    public static final int KIND_DATA = 3;   // data: / blob: 内嵌图片（已暂存为临时文件）

    // 批次类型
    public static final int TYPE_ALBUM = 0;  // 批量保存到相册（散图）
    public static final int TYPE_ZIP = 1;    // 导出 ZIP 压缩包

    // ZIP 批次状态（相册批次固定为 0）
    public static final int ZS_DOWNLOADING = 0;
    public static final int ZS_PACKING = 1;
    public static final int ZS_NEED_DECISION = 2; // 下载结束但有失败项，等待用户选择重试或跳过
    public static final int ZS_PAUSED_STORAGE = 3; // 存储空间不足，已暂停
    public static final int ZS_DONE = 4;
    public static final int ZS_CANCELLED = 5;
    public static final int ZS_PACK_FAILED = 6;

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
        public int seq = 0;
        public String staging = "";
    }

    public static class Batch {
        public long id;
        public String pageUrl = "";
        public String title = "";
        public long createdAt = 0;
        public int total = 0;
        public int success = 0;
        public int failed = 0;
        public int skipped = 0;
        public int type = TYPE_ALBUM;
        public String baseName = "";
        public int startNum = 1;
        public String destUri = "";
        public int state = 0;
        public String stateMsg = "";
        public int packed = 0;

        /** 界面展示名称：优先自定义名称，其次页面标题。 */
        public String displayName() {
            if (baseName != null && !baseName.isEmpty()) return baseName;
            if (title != null && !title.isEmpty()) return title;
            return "未命名";
        }
    }

    public static class Seed {
        public String url = "";
        public String name = "";
        public String mime = "";
        public int kind = KIND_DM;
        public String payload = "";
        public int seq = 0;
        public String staging = "";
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
                "created_at INTEGER," +
                "type INTEGER DEFAULT 0," +
                "base_name TEXT DEFAULT ''," +
                "start_num INTEGER DEFAULT 1," +
                "dest_uri TEXT DEFAULT ''," +
                "state INTEGER DEFAULT 0," +
                "state_msg TEXT DEFAULT ''," +
                "packed INTEGER DEFAULT 0)");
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
                "updated_at INTEGER," +
                "seq INTEGER DEFAULT 0," +
                "staging TEXT DEFAULT '')");
        db.execSQL("CREATE INDEX idx_tasks_batch ON tasks(batch_id)");
        db.execSQL("CREATE INDEX idx_tasks_status ON tasks(status)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            // 增量升级：保留 v1.2.0 的批次与任务记录，旧批次默认按“相册”类型展示
            db.execSQL("ALTER TABLE batches ADD COLUMN type INTEGER DEFAULT 0");
            db.execSQL("ALTER TABLE batches ADD COLUMN base_name TEXT DEFAULT ''");
            db.execSQL("ALTER TABLE batches ADD COLUMN start_num INTEGER DEFAULT 1");
            db.execSQL("ALTER TABLE batches ADD COLUMN dest_uri TEXT DEFAULT ''");
            db.execSQL("ALTER TABLE batches ADD COLUMN state INTEGER DEFAULT 0");
            db.execSQL("ALTER TABLE batches ADD COLUMN state_msg TEXT DEFAULT ''");
            db.execSQL("ALTER TABLE batches ADD COLUMN packed INTEGER DEFAULT 0");
            db.execSQL("ALTER TABLE tasks ADD COLUMN seq INTEGER DEFAULT 0");
            db.execSQL("ALTER TABLE tasks ADD COLUMN staging TEXT DEFAULT ''");
        }
    }

    public synchronized long createBatch(int type, String pageUrl, String title, String baseName,
                                         int startNum, String destUri, long now) {
        ContentValues cv = new ContentValues();
        cv.put("page_url", pageUrl == null ? "" : pageUrl);
        cv.put("title", title == null ? "" : title);
        cv.put("created_at", now);
        cv.put("type", type);
        cv.put("base_name", baseName == null ? "" : baseName);
        cv.put("start_num", startNum);
        cv.put("dest_uri", destUri == null ? "" : destUri);
        cv.put("state", ZS_DOWNLOADING);
        cv.put("state_msg", "");
        cv.put("packed", 0);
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
        cv.put("seq", s.seq);
        cv.put("staging", s.staging == null ? "" : s.staging);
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

    /** 跳过失败项重新连续编号时，同时更新顺序号与文件名（暂存路径不变）。 */
    public synchronized void updateSeqAndName(long taskId, int seq, String name) {
        ContentValues cv = new ContentValues();
        cv.put("seq", seq);
        cv.put("name", name);
        cv.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("tasks", cv, "id=?", new String[]{String.valueOf(taskId)});
    }

    public synchronized void resetForRetry(long taskId) {
        ContentValues cv = new ContentValues();
        cv.put("dm_id", -1);
        cv.put("status", ST_QUEUED);
        cv.put("error", "");
        cv.put("retries", 0);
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

    public synchronized void setBatchState(long batchId, int state, String msg) {
        ContentValues cv = new ContentValues();
        cv.put("state", state);
        cv.put("state_msg", msg == null ? "" : msg);
        getWritableDatabase().update("batches", cv, "id=?", new String[]{String.valueOf(batchId)});
    }

    public synchronized void setPacked(long batchId, int packed) {
        ContentValues cv = new ContentValues();
        cv.put("packed", packed);
        getWritableDatabase().update("batches", cv, "id=?", new String[]{String.valueOf(batchId)});
    }

    public synchronized int getBatchType(long batchId) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT type FROM batches WHERE id=?", new String[]{String.valueOf(batchId)})) {
            if (c.moveToFirst()) return c.getInt(0);
        }
        return TYPE_ALBUM;
    }

    public synchronized int getBatchState(long batchId) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT state FROM batches WHERE id=?", new String[]{String.valueOf(batchId)})) {
            if (c.moveToFirst()) return c.getInt(0);
        }
        return ZS_DOWNLOADING;
    }

    public synchronized Task getTask(long taskId) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM tasks WHERE id=?", new String[]{String.valueOf(taskId)})) {
            if (c.moveToFirst()) return readTask(c);
        }
        return null;
    }

    public synchronized List<Task> getTasks(long batchId) {
        List<Task> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM tasks WHERE batch_id=? ORDER BY seq, id", new String[]{String.valueOf(batchId)})) {
            while (c.moveToNext()) list.add(readTask(c));
        }
        return list;
    }

    /** 相册批次所有未结束的任务（跨批次），供轮询与恢复使用。 */
    public synchronized List<Task> getActiveTasks() {
        List<Task> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT t.* FROM tasks t JOIN batches b ON t.batch_id=b.id " +
                        "WHERE b.type=? AND t.status IN (0,1,2) ORDER BY t.id",
                new String[]{String.valueOf(TYPE_ALBUM)})) {
            while (c.moveToNext()) list.add(readTask(c));
        }
        return list;
    }

    /** ZIP 批次所有未结束的任务。 */
    public synchronized List<Task> getActiveZipTasks() {
        List<Task> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT t.* FROM tasks t JOIN batches b ON t.batch_id=b.id " +
                        "WHERE b.type=? AND t.status IN (0,1,2) ORDER BY t.id",
                new String[]{String.valueOf(TYPE_ZIP)})) {
            while (c.moveToNext()) list.add(readTask(c));
        }
        return list;
    }

    public synchronized List<Task> getFailedTasks(long batchId) {
        List<Task> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT * FROM tasks WHERE batch_id=? AND status=? ORDER BY seq, id",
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

    private static final String BATCH_SELECT =
            "SELECT b.id, b.page_url, b.title, b.created_at," +
                    " (SELECT COUNT(*) FROM tasks t WHERE t.batch_id=b.id) AS total," +
                    " (SELECT COUNT(*) FROM tasks t WHERE t.batch_id=b.id AND t.status=3) AS success," +
                    " (SELECT COUNT(*) FROM tasks t WHERE t.batch_id=b.id AND t.status=4) AS failed," +
                    " (SELECT COUNT(*) FROM tasks t WHERE t.batch_id=b.id AND t.status=5) AS skipped," +
                    " b.type, b.base_name, b.start_num, b.dest_uri, b.state, b.state_msg, b.packed" +
                    " FROM batches b ";

    public synchronized Batch getBatch(long batchId) {
        try (Cursor c = getReadableDatabase().rawQuery(BATCH_SELECT + "WHERE b.id=?",
                new String[]{String.valueOf(batchId)})) {
            if (c.moveToFirst()) return readBatch(c);
        }
        return null;
    }

    public synchronized List<Batch> getRecentBatches(int limit) {
        List<Batch> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(BATCH_SELECT + "ORDER BY b.id DESC LIMIT " + (limit > 0 ? limit : 20), null)) {
            while (c.moveToNext()) list.add(readBatch(c));
        }
        return list;
    }

    /** 仍在进行或有待处理失败项、尚未完成/取消的批次（下载面板顶部汇总用）。 */
    public synchronized List<Batch> getOngoingBatches(int limit) {
        List<Batch> list = new ArrayList<>();
        String sql = BATCH_SELECT +
                "WHERE b.state NOT IN (4,5) AND (" +
                " EXISTS(SELECT 1 FROM tasks t WHERE t.batch_id=b.id AND t.status IN (0,1,2))" +
                " OR EXISTS(SELECT 1 FROM tasks t WHERE t.batch_id=b.id AND t.status=4)" +
                " OR b.state IN (1,2,3,6))" +
                " ORDER BY b.id DESC LIMIT " + (limit > 0 ? limit : 10);
        try (Cursor c = getReadableDatabase().rawQuery(sql, null)) {
            while (c.moveToNext()) list.add(readBatch(c));
        }
        return list;
    }

    /** 是否已有批次使用过该目标地址（用于软件内压缩包文件重名避让）。 */
    public synchronized boolean hasDestUri(String destUri) {
        if (destUri == null || destUri.isEmpty()) return false;
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT 1 FROM batches WHERE dest_uri=? LIMIT 1", new String[]{destUri})) {
            return c.moveToFirst();
        }
    }

    /** 已完成且保存在软件内部的 ZIP 批次（dest_uri 以 local: 开头），按时间倒序。 */
    public synchronized List<Batch> getLocalArchiveBatches(int limit) {
        List<Batch> list = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                BATCH_SELECT + "WHERE b.type=? AND b.state=? AND b.dest_uri LIKE 'local:%' ORDER BY b.id DESC LIMIT "
                        + (limit > 0 ? limit : 200),
                new String[]{String.valueOf(TYPE_ZIP), String.valueOf(ZS_DONE)})) {
            while (c.moveToNext()) list.add(readBatch(c));
        }
        return list;
    }

    /** 软件内压缩包被用户删除后，清空对应批次的本地目标地址（历史批次仍保留）。 */
    public synchronized void clearDestUri(long batchId) {
        ContentValues cv = new ContentValues();
        cv.put("dest_uri", "");
        getWritableDatabase().update("batches", cv, "id=?", new String[]{String.valueOf(batchId)});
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

    private static Batch readBatch(Cursor c) {
        Batch b = new Batch();
        b.id = c.getLong(0);
        b.pageUrl = nvl(c.getString(1));
        b.title = nvl(c.getString(2));
        b.createdAt = c.getLong(3);
        b.total = c.getInt(4);
        b.success = c.getInt(5);
        b.failed = c.getInt(6);
        b.skipped = c.getInt(7);
        b.type = c.getInt(8);
        b.baseName = nvl(c.getString(9));
        b.startNum = c.getInt(10);
        b.destUri = nvl(c.getString(11));
        b.state = c.getInt(12);
        b.stateMsg = nvl(c.getString(13));
        b.packed = c.getInt(14);
        return b;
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
        int seqIdx = c.getColumnIndex("seq");
        t.seq = seqIdx >= 0 ? c.getInt(seqIdx) : 0;
        int stIdx = c.getColumnIndex("staging");
        t.staging = stIdx >= 0 ? nvl(c.getString(stIdx)) : "";
        return t;
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }
}