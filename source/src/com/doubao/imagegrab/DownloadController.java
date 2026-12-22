package com.doubao.imagegrab;

import android.app.DownloadManager;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Base64InputStream;
import android.webkit.CookieManager;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 下载调度中心（v1.2.0）。
 * - 普通 HTTP/HTTPS（无 Cookie）交给系统 DownloadManager，App 退出后仍可后台继续；
 * - 目标地址带 Cookie 的（需要登录凭据）走应用内流式下载，每一跳重定向都按新地址重新取 Cookie，
 *   不把页面 Cookie 批量发给其他域名；
 * - data:/blob: 内嵌图片先在后台把 payload 暂存到私有目录，再在后台线程分块解码写相册；
 * - 所有任务与进度写入 SQLite（DownloadStore），前台每秒批量查询一次状态；
 * - 临时性失败（超时/断网/5xx）自动重试：首次等 2 秒，再失败等 8 秒，最多额外重试 2 次；
 * - 重新打开应用时核对未完成任务，已完成的不重复下载。
 */
public class DownloadController {

    public interface Listener {
        void onBatchSnapshot(BatchSnapshot snapshot);
        void onMessage(String message);
        void onBatchCreated(long batchId);
    }

    public static class BatchSnapshot {
        public long batchId = -1;
        public String pageUrl = "";
        public String title = "";
        public long createdAt = 0;
        public int total = 0;
        public int success = 0;
        public int failed = 0;
        public int running = 0;
        public int waiting = 0;
        // v1.3.0：批次类型（相册 / ZIP）、自定义名称、ZIP 状态与打包进度
        public int type = DownloadStore.TYPE_ALBUM;
        public String baseName = "";
        public int startNum = 1;
        public String destUri = "";
        public int state = 0;
        public String stateMsg = "";
        public int packed = 0;
        public int skipped = 0;
        public List<DownloadStore.Task> tasks = new ArrayList<>();
        /** 仍在进行或有待处理失败项的批次（下载面板顶部汇总） */
        public List<DownloadStore.Batch> ongoing = new ArrayList<>();
    }

    public interface HistoryCallback {
        void onHistory(List<DownloadStore.Batch> batches);
    }

    public interface ArchiveCallback {
        void onArchives(List<DownloadStore.Batch> batches);
    }

    private enum Category {TRANSIENT, AUTH, NOT_FOUND, STORAGE, OTHER}

    private static class Failure extends Exception {
        final Category category;

        Failure(Category c, String msg) {
            super(msg);
            this.category = c;
        }
    }

    private final Context app;
    private final DownloadStore store;
    private final DownloadManager dm;
    private final ZipExportController zip;
    private final Handler main = new Handler(Looper.getMainLooper());
    /** 控制线程：建批次、提交、轮询、重试调度都在这条线程里串行执行 */
    private final ExecutorService control = Executors.newSingleThreadExecutor();
    /** 应用内流式下载 / 内嵌图片解码，默认 2 个线程 */
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final AtomicBoolean submitting = new AtomicBoolean(false);
    private final Set<Long> inAppRunning = Collections.synchronizedSet(new HashSet<Long>());
    private final Set<Long> retryScheduled = Collections.synchronizedSet(new HashSet<Long>());

    private volatile Listener listener;
    private volatile String ua = "";
    private volatile long displayBatchId = -1;
    private volatile boolean polling = false;
    private boolean recovered = false;

    private final Runnable pollTask = new Runnable() {
        @Override
        public void run() {
            if (!polling) return;
            control.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        pollOnceLocked();
                    } catch (Throwable ignored) {
                    } finally {
                        if (polling) main.postDelayed(pollTask, 1000);
                    }
                }
            });
        }
    };

    public DownloadController(Context context) {
        this.app = context.getApplicationContext();
        this.store = new DownloadStore(app);
        this.dm = (DownloadManager) app.getSystemService(Context.DOWNLOAD_SERVICE);
        this.zip = new ZipExportController(app, store, new ZipExportController.Host() {
            @Override
            public void onZipChanged() {
                requestSnapshot();
            }

            @Override
            public void message(String msg) {
                postMessage(msg);
            }

            @Override
            public String userAgent() {
                return ua;
            }
        });
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public void setUserAgent(String ua) {
        this.ua = ua == null ? "" : ua;
    }

    public long getDisplayBatchId() {
        return displayBatchId;
    }

    public boolean isSubmitting() {
        return submitting.get();
    }

    /** 回到前台：恢复未完成任务并开始每秒轮询。 */
    public void attach() {
        polling = true;
        control.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!recovered) {
                        recovered = true;
                        recoverLocked();
                    }
                    if (displayBatchId < 0) displayBatchId = store.getLatestBatchId();
                    pollOnceLocked();
                } catch (Throwable ignored) {
                }
            }
        });
        main.removeCallbacks(pollTask);
        main.postDelayed(pollTask, 500);
    }

    /** 退到后台：停止轮询（下载本身不中断）。 */
    public void detach() {
        polling = false;
        main.removeCallbacks(pollTask);
    }

    public void shutdown() {
        polling = false;
        main.removeCallbacks(pollTask);
        control.shutdownNow();
        workers.shutdownNow();
        zip.shutdown();
        try {
            store.close();
        } catch (Throwable ignored) {
        }
    }

    /** 切换下载面板当前展示的批次。 */
    public void showBatch(final long batchId) {
        displayBatchId = batchId;
        control.execute(new Runnable() {
            @Override
            public void run() {
                postSnapshotLocked(batchId);
            }
        });
    }

    /** 读取最近的历史批次（结果回调到主线程）。 */
    public void requestHistory(final HistoryCallback cb) {
        control.execute(new Runnable() {
            @Override
            public void run() {
                final List<DownloadStore.Batch> list;
                try {
                    list = store.getRecentBatches(20);
                } catch (Throwable t) {
                    postMessage("读取历史批次失败");
                    return;
                }
                postMain(new Runnable() {
                    @Override
                    public void run() {
                        if (cb != null) cb.onHistory(list);
                    }
                });
            }
        });
    }

    public void refresh() {
        control.execute(new Runnable() {
            @Override
            public void run() {
                long id = displayBatchId >= 0 ? displayBatchId : store.getLatestBatchId();
                displayBatchId = id;
                postSnapshotLocked(id);
            }
        });
    }

    /** 读取已完成且保存在软件内部的 ZIP 压缩包（结果回调到主线程）。 */
    public void requestLocalArchives(final ArchiveCallback cb) {
        control.execute(new Runnable() {
            @Override
            public void run() {
                final List<DownloadStore.Batch> list;
                try {
                    list = store.getLocalArchiveBatches(200);
                } catch (Throwable t) {
                    postMessage("读取软件内压缩包失败");
                    return;
                }
                postMain(new Runnable() {
                    @Override
                    public void run() {
                        if (cb != null) cb.onArchives(list);
                    }
                });
            }
        });
    }

    /** 删除一个软件内压缩包文件并清空批次的目标地址（历史批次仍保留）。 */
    public void deleteLocalArchive(final long batchId, final Runnable done) {
        control.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    DownloadStore.Batch b = store.getBatch(batchId);
                    if (b != null && ZipExportController.isLocalDest(b.destUri)) {
                        ZipExportController.deleteLocalFile(app, b.destUri);
                        store.clearDestUri(batchId);
                        if (displayBatchId == batchId) postSnapshotLocked(batchId);
                    }
                } catch (Throwable t) {
                    postMessage("删除压缩包失败：" + brief(t));
                }
                postMain(done);
            }
        });
    }

    /**
     * 提交一批「批量保存到相册」任务。点击后立即返回（不阻塞主线程），
     * 建批次、按确认后的顺序生成文件名、暂存内嵌数据、分发下载都在控制线程完成。
     */
    public void submitAlbum(final List<ImageItem> items, final String baseName, final int startNum,
                            final String pageUrl, final String title) {
        if (items == null || items.isEmpty()) return;
        if (!submitting.compareAndSet(false, true)) {
            postMessage("正在创建保存任务，请稍候…");
            return;
        }
        final List<ImageItem> copy = new ArrayList<>(items);
        control.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    createAlbumBatchLocked(copy, baseName, startNum, pageUrl, title);
                } catch (Throwable t) {
                    postMessage("创建保存任务失败：" + brief(t));
                } finally {
                    submitting.set(false);
                }
            }
        });
    }

    /**
     * 提交一批「导出 ZIP」任务：每张图先由 ZipExportController 下载/解码到私有暂存区，
     * 全部就绪后按 seq 顺序流式写入 destUri（系统文件选择器指定的目标文件）。
     */
    public void submitZip(final List<ImageItem> items, final String baseName, final int startNum,
                          final String destUri, final String pageUrl, final String title) {
        if (items == null || items.isEmpty()) return;
        if (!submitting.compareAndSet(false, true)) {
            postMessage("正在创建导出任务，请稍候…");
            return;
        }
        final List<ImageItem> copy = new ArrayList<>(items);
        control.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    createZipBatchLocked(copy, baseName, startNum, destUri, pageUrl, title);
                } catch (Throwable t) {
                    postMessage("创建导出任务失败：" + brief(t));
                } finally {
                    submitting.set(false);
                }
            }
        });
    }

    private void createAlbumBatchLocked(List<ImageItem> items, String baseName, int startNum,
                                        String pageUrl, String title) {
        long now = System.currentTimeMillis();
        long batchId = store.createBatch(DownloadStore.TYPE_ALBUM, pageUrl, title, baseName, startNum, "", now);
        if (batchId < 0) {
            postMessage("创建下载批次失败");
            return;
        }
        File pendingDir = new File(app.getFilesDir(), "pending");
        if (!pendingDir.exists()) //noinspection ResultOfMethodCallIgnored
            pendingDir.mkdirs();
        int width = FileNameGenerator.numberWidth(startNum, items.size());
        int idx = 0;
        List<Long> ids = new ArrayList<>();
        for (ImageItem it : items) {
            idx++;
            int number = startNum + idx - 1;
            String url = it.url == null ? "" : it.url;
            String ext = FileNameGenerator.extFor(it);
            DownloadStore.Seed seed = new DownloadStore.Seed();
            seed.seq = idx;
            seed.name = FileNameGenerator.fileName(baseName, number, width, ext);
            if (url.startsWith("data:")) {
                seed.kind = DownloadStore.KIND_DATA;
                String mime = "image/png";
                try {
                    int comma = url.indexOf(',');
                    if (comma > 5) {
                        String meta = url.substring(5, comma);
                        String m = meta.split(";")[0].trim();
                        if (!m.isEmpty()) mime = m;
                    }
                } catch (Throwable ignored) {
                }
                seed.mime = mime;
                seed.url = "data:" + mime + "…(内嵌图片)";
                File pf = new File(pendingDir, "payload_" + batchId + "_" + idx + ".dat");
                try {
                    writeText(pf, url);
                    seed.payload = pf.getAbsolutePath();
                } catch (Throwable t) {
                    seed.payload = "";
                }
            } else if (url.startsWith("http://") || url.startsWith("https://")) {
                String ck = null;
                try {
                    ck = CookieManager.getInstance().getCookie(url);
                } catch (Throwable ignored) {
                }
                boolean needCred = ck != null && !ck.isEmpty();
                // 目标地址自身域名的 Cookie 非空 → 视为需要登录凭据，走应用内流式下载；
                // 否则走系统 DownloadManager（不附带任何页面 Cookie）。
                seed.kind = needCred ? DownloadStore.KIND_INAPP : DownloadStore.KIND_DM;
                seed.mime = Util.mimeFromName(seed.name);
                if (seed.mime == null) seed.mime = "image/jpeg";
                seed.url = url;
            } else {
                continue;
            }
            long id = store.addTask(batchId, seed, now);
            if (id > 0) ids.add(id);
        }
        if (ids.isEmpty()) {
            postMessage("没有可保存的图片");
            return;
        }
        displayBatchId = batchId;
        postBatchCreated(batchId);
        postSnapshotLocked(batchId);
        for (Long id : ids) {
            dispatchLocked(id);
        }
        postSnapshotLocked(batchId);
    }

    private void createZipBatchLocked(List<ImageItem> items, String baseName, int startNum,
                                      String destUri, String pageUrl, String title) {
        long now = System.currentTimeMillis();
        String useDest = destUri == null ? "" : destUri;
        if (ZipExportController.isLocalPending(useDest)) {
            // 默认存到软件内：自动分配唯一文件名（重名时追加 _2、_3…）
            useDest = ZipExportController.allocateLocalDest(app, store, baseName);
        }
        long batchId = store.createBatch(DownloadStore.TYPE_ZIP, pageUrl, title, baseName, startNum,
                useDest, now);
        if (batchId < 0) {
            postMessage("创建 ZIP 打包批次失败");
            return;
        }
        File pendingDir = new File(app.getFilesDir(), "pending");
        if (!pendingDir.exists()) //noinspection ResultOfMethodCallIgnored
            pendingDir.mkdirs();
        int width = FileNameGenerator.numberWidth(startNum, items.size());
        int idx = 0;
        List<Long> ids = new ArrayList<>();
        for (ImageItem it : items) {
            idx++;
            int number = startNum + idx - 1;
            String url = it.url == null ? "" : it.url;
            String ext = FileNameGenerator.extFor(it);
            DownloadStore.Seed seed = new DownloadStore.Seed();
            seed.seq = idx;
            seed.name = FileNameGenerator.fileName(baseName, number, width, ext);
            seed.staging = ZipExportController.stageFile(app, batchId, idx, url).getAbsolutePath();
            if (url.startsWith("data:")) {
                seed.kind = DownloadStore.KIND_DATA;
                String mime = "image/png";
                try {
                    int comma = url.indexOf(',');
                    if (comma > 5) {
                        String meta = url.substring(5, comma);
                        String m = meta.split(";")[0].trim();
                        if (!m.isEmpty()) mime = m;
                    }
                } catch (Throwable ignored) {
                }
                seed.mime = mime;
                seed.url = "data:" + mime + "…(内嵌图片)";
                File pf = new File(pendingDir, "payload_" + batchId + "_" + idx + ".dat");
                try {
                    writeText(pf, url);
                    seed.payload = pf.getAbsolutePath();
                } catch (Throwable t) {
                    seed.payload = "";
                }
            } else if (url.startsWith("http://") || url.startsWith("https://")) {
                // ZIP 全部由应用内流式下载到私有暂存区（普通地址与带登录凭据地址统一处理）
                seed.kind = DownloadStore.KIND_INAPP;
                seed.mime = Util.mimeFromName(seed.name);
                if (seed.mime == null) seed.mime = "image/jpeg";
                seed.url = url;
            } else {
                continue;
            }
            long id = store.addTask(batchId, seed, now);
            if (id > 0) ids.add(id);
        }
        if (ids.isEmpty()) {
            postMessage("没有可导出的图片");
            return;
        }
        displayBatchId = batchId;
        postBatchCreated(batchId);
        postSnapshotLocked(batchId);
        zip.startBatch(batchId);
        postSnapshotLocked(batchId);
    }

    private static void writeText(File f, String text) throws IOException {
        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(f), "UTF-8")) {
            w.write(text);
        }
    }

    /** 分发单个已入队任务（控制线程调用）。 */
    private void dispatchLocked(long taskId) {
        DownloadStore.Task t = store.getTask(taskId);
        if (t == null || t.status != DownloadStore.ST_QUEUED) return;
        if (t.kind == DownloadStore.KIND_DM) {
            dispatchDmLocked(t);
        } else {
            submitWorker(t);
        }
    }

    private void dispatchDmLocked(DownloadStore.Task t) {
        try {
            if (dm == null) {
                store.updateStatusRetries(t.id, DownloadStore.ST_FAILED, "系统下载服务不可用", t.retries);
                return;
            }
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(t.url));
            if (!ua.isEmpty()) req.addRequestHeader("User-Agent", ua);
            DownloadStore.Batch b = store.getBatch(t.batchId);
            String ref = b == null ? "" : b.pageUrl;
            if (ref != null && (ref.startsWith("http://") || ref.startsWith("https://"))) {
                req.addRequestHeader("Referer", ref);
            }
            // 注意：这里不设置 Cookie 请求头（走系统下载的任务本身就是目标域名无 Cookie 的）
            req.setTitle(t.name);
            req.setDescription("网页抓图");
            String mime = t.mime;
            if (mime == null || !mime.startsWith("image/")) mime = Util.mimeFromName(t.name);
            if (mime != null) req.setMimeType(mime);
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setAllowedOverMetered(true);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_PICTURES, "WebImageCatcher/" + t.name);
            long dmId = dm.enqueue(req);
            store.setDmId(t.id, dmId);
            store.updateStatus(t.id, DownloadStore.ST_RUNNING, "");
        } catch (Throwable e) {
            handleFailureLocked(t, Category.OTHER, "无法提交下载：" + brief(e));
        }
    }

    private void submitWorker(final DownloadStore.Task t) {
        if (!inAppRunning.add(t.id)) return;
        try {
            workers.submit(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (t.kind == DownloadStore.KIND_DATA) runDataTask(t);
                        else runInAppTask(t);
                    } catch (Throwable ignored) {
                    } finally {
                        inAppRunning.remove(t.id);
                    }
                }
            });
        } catch (Throwable e) {
            inAppRunning.remove(t.id);
            store.updateStatusRetries(t.id, DownloadStore.ST_FAILED, "无法启动下载线程", t.retries);
            requestSnapshot();
        }
    }

    // ==================== 应用内流式下载（需要登录凭据的图片） ====================

    private void runInAppTask(final DownloadStore.Task seed) {
        while (true) {
            DownloadStore.Task cur = store.getTask(seed.id);
            if (cur == null || cur.status == DownloadStore.ST_SUCCESS) return;
            store.updateStatus(cur.id, DownloadStore.ST_RUNNING, "");
            requestSnapshot();
            try {
                long[] res = inAppStream(cur);
                store.updateProgress(cur.id, res[0], res[1]);
                store.markSuccess(cur.id, res[0], res[1]);
                requestSnapshot();
                return;
            } catch (Failure f) {
                if (f.category == Category.TRANSIENT && cur.retries < 2) {
                    int nr = cur.retries + 1;
                    long delay = nr == 1 ? 2000 : 8000;
                    store.updateStatusRetries(cur.id, DownloadStore.ST_WAITING, "等待重试（第 " + nr + " 次）", nr);
                    requestSnapshot();
                    if (!sleepQuietly(delay)) {
                        store.updateStatusRetries(cur.id, DownloadStore.ST_FAILED, "应用退出导致下载中断，可重试", nr);
                        requestSnapshot();
                        return;
                    }
                    continue;
                }
                if (f.category == Category.TRANSIENT) {
                    store.updateStatusRetries(cur.id, DownloadStore.ST_FAILED, "网络失败（已重试 2 次）", cur.retries);
                } else {
                    store.updateStatus(cur.id, DownloadStore.ST_FAILED, f.getMessage());
                }
                requestSnapshot();
                if (f.category == Category.STORAGE) postMessage("存储空间不足，请清理空间后重试");
                return;
            } catch (Throwable e) {
                store.updateStatus(cur.id, DownloadStore.ST_FAILED, "下载失败：" + brief(e));
                requestSnapshot();
                return;
            }
        }
    }

    /**
     * 应用内流式下载：手动跟随重定向，每一跳都按「新地址」向 CookieManager 取 Cookie，
     * 绝不把上一跳的 Cookie 带给其他域名；边下载边写入相册，完不成会清理残留。
     *
     * @return {实际写入字节数, 声明总大小}
     */
    private long[] inAppStream(DownloadStore.Task t) throws Failure {
        String url = t.url;
        int hops = 0;
        while (true) {
            HttpURLConnection c = null;
            boolean saving = false;
            try {
                URLConnection raw = new URL(url).openConnection();
                if (!(raw instanceof HttpURLConnection)) throw new Failure(Category.OTHER, "不支持的地址");
                c = (HttpURLConnection) raw;
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                if (!ua.isEmpty()) c.setRequestProperty("User-Agent", ua);
                c.setRequestProperty("Accept", "image/avif,image/webp,image/*,*/*;q=0.8");
                DownloadStore.Batch b = store.getBatch(t.batchId);
                String ref = b == null ? "" : b.pageUrl;
                if (ref != null && (ref.startsWith("http://") || ref.startsWith("https://"))) {
                    c.setRequestProperty("Referer", ref);
                }
                // 只附带目标地址自身域名的 Cookie
                String ck = CookieManager.getInstance().getCookie(url);
                if (ck != null && !ck.isEmpty()) c.setRequestProperty("Cookie", ck);
                int code = c.getResponseCode();
                if (code == HttpURLConnection.HTTP_OK) {
                    long len = -1;
                    try {
                        len = c.getContentLengthLong();
                    } catch (Throwable ignored) {
                    }
                    String respMime = c.getContentType();
                    String useMime = t.mime;
                    if (respMime != null && respMime.toLowerCase().startsWith("image/")) {
                        useMime = respMime.split(";")[0].trim();
                    }
                    if (useMime == null || !useMime.startsWith("image/")) {
                        String m2 = Util.mimeFromName(t.name);
                        useMime = m2 != null ? m2 : "application/octet-stream";
                    }
                    saving = true;
                    final long hint = len;
                    final long[] lastReport = new long[]{0L};
                    try (InputStream in = c.getInputStream()) {
                        long written = ImageSaver.saveStream(app, in, t.name, useMime, hint, new ImageSaver.Progress() {
                            @Override
                            public void onProgress(long done, long totalHint) {
                                long now = System.currentTimeMillis();
                                if (now - lastReport[0] >= 500) {
                                    lastReport[0] = now;
                                    store.updateProgress(t.id, done, totalHint > 0 ? totalHint : done);
                                }
                            }
                        });
                        return new long[]{written, hint > 0 ? hint : written};
                    }
                } else if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) throw new Failure(Category.OTHER, "重定向地址缺失");
                    if (++hops > 5) throw new Failure(Category.OTHER, "重定向次数过多");
                    URL next = new URL(new URL(url), loc);
                    url = next.toString();
                    continue;
                } else if (code == 401 || code == 403) {
                    throw new Failure(Category.AUTH, "需要重新登录或无访问权限（HTTP " + code + "）");
                } else if (code == 404 || code == 410) {
                    throw new Failure(Category.NOT_FOUND, "地址已失效（HTTP " + code + "），请重新抓取");
                } else if (code >= 500 || code == 408 || code == 429) {
                    throw new Failure(Category.TRANSIENT, "服务器暂时不可用（HTTP " + code + "）");
                } else {
                    throw new Failure(Category.OTHER, "下载失败（HTTP " + code + "）");
                }
            } catch (Failure f) {
                throw f;
            } catch (ImageSaver.StorageFullException s) {
                throw new Failure(Category.STORAGE, s.getMessage());
            } catch (java.net.SocketTimeoutException se) {
                if (saving) throw new Failure(Category.OTHER, "保存超时");
                throw new Failure(Category.TRANSIENT, "网络超时");
            } catch (IOException io) {
                if (saving) throw new Failure(Category.OTHER, "保存失败：" + brief(io));
                throw new Failure(Category.TRANSIENT, "网络中断");
            } finally {
                if (c != null) c.disconnect();
            }
        }
    }

    // ==================== 内嵌图片（data: / blob: 暂存文件分块解码） ====================

    private void runDataTask(DownloadStore.Task seed) {
        DownloadStore.Task t = store.getTask(seed.id);
        if (t == null) return;
        store.updateStatus(t.id, DownloadStore.ST_RUNNING, "");
        requestSnapshot();
        File f = t.payload == null || t.payload.isEmpty() ? null : new File(t.payload);
        if (f == null || !f.exists()) {
            store.updateStatus(t.id, DownloadStore.ST_FAILED, "内嵌数据已失效，请重新抓取");
            requestSnapshot();
            return;
        }
        try (InputStream fin = new BufferedInputStream(new FileInputStream(f))) {
            // 跳过 "data:image/xxx;base64," 头部
            int b;
            int cnt = 0;
            while ((b = fin.read()) >= 0 && b != ',') {
                cnt++;
                if (cnt > 4096) throw new IOException("内嵌图片头部过长");
            }
            if (b != ',') throw new IOException("内嵌图片格式无效");
            final long[] lastReport = new long[]{0L};
            long written;
            try (InputStream bin = new Base64InputStream(fin, Base64.DEFAULT)) {
                written = ImageSaver.saveStream(app, bin, t.name, t.mime, -1, new ImageSaver.Progress() {
                    @Override
                    public void onProgress(long done, long totalHint) {
                        long now = System.currentTimeMillis();
                        if (now - lastReport[0] >= 500) {
                            lastReport[0] = now;
                            store.updateProgress(t.id, done, totalHint > 0 ? totalHint : done);
                        }
                    }
                });
            }
            store.updateProgress(t.id, written, written);
            store.markSuccess(t.id, written, written);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        } catch (ImageSaver.StorageFullException s) {
            store.updateStatus(t.id, DownloadStore.ST_FAILED, s.getMessage());
            postMessage("存储空间不足，请清理空间后重试");
        } catch (Throwable e) {
            store.updateStatus(t.id, DownloadStore.ST_FAILED, "内嵌图片保存失败：" + brief(e));
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
        requestSnapshot();
    }

    // ==================== 失败处理与重试 ====================

    private void markFailedLocked(DownloadStore.Task t, String msg) {
        store.updateStatusRetries(t.id, DownloadStore.ST_FAILED, msg, t.retries);
        requestSnapshot();
    }

    /** 仅用于控制线程（系统下载失败/提交失败/任务丢失）。 */
    private void handleFailureLocked(final DownloadStore.Task t, Category cat, String msg) {
        switch (cat) {
            case TRANSIENT:
                if (t.retries < 2) {
                    final int nr = t.retries + 1;
                    long delay = nr == 1 ? 2000 : 8000;
                    // v1.3.0：重试时保留原始文件名与顺序号（失败的半成品已清理，不再追加 _rN）
                    store.setDmId(t.id, -1);
                    store.updateStatusRetries(t.id, DownloadStore.ST_WAITING, "等待重试（第 " + nr + " 次）", nr);
                    requestSnapshot();
                    if (!retryScheduled.add(t.id)) return;
                    main.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            control.execute(new Runnable() {
                                @Override
                                public void run() {
                                    retryScheduled.remove(t.id);
                                    DownloadStore.Task cur = store.getTask(t.id);
                                    if (cur == null || cur.status != DownloadStore.ST_WAITING) return;
                                    if (cur.kind == DownloadStore.KIND_DM) {
                                        store.updateStatus(cur.id, DownloadStore.ST_QUEUED, "");
                                        dispatchLocked(cur.id);
                                    } else {
                                        submitWorker(cur);
                                    }
                                    postSnapshotLocked(displayBatchId);
                                }
                            });
                        }
                    }, delay);
                } else {
                    store.updateStatusRetries(t.id, DownloadStore.ST_FAILED, "网络失败（已重试 2 次）：" + msg, t.retries);
                    requestSnapshot();
                }
                break;
            case AUTH:
                markFailedLocked(t, msg);
                postMessage("有图片下载失败：需要重新登录或没有访问权限");
                break;
            case NOT_FOUND:
                markFailedLocked(t, msg);
                break;
            case STORAGE:
                markFailedLocked(t, msg);
                postMessage("存储空间不足，请清理空间后重试");
                break;
            default:
                markFailedLocked(t, msg);
                break;
        }
    }

    /** 一键重试某批次的失败项（已成功的不会重新下载）；ZIP 批次交给 ZipExportController。 */
    public void retryFailed(final long batchId) {
        control.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (store.getBatchType(batchId) == DownloadStore.TYPE_ZIP) {
                        zip.retryFailed(batchId);
                        return;
                    }
                    List<DownloadStore.Task> failed = store.getFailedTasks(batchId);
                    if (failed.isEmpty()) {
                        postMessage("没有失败的任务需要重试");
                        return;
                    }
                    for (DownloadStore.Task t : failed) {
                        // 保留原始序号与文件名（v1.3.0 统一命名后不再追加 _retry 后缀）
                        store.resetForRetry(t.id);
                        dispatchLocked(t.id);
                    }
                    postMessage("已重新提交 " + failed.size() + " 个失败任务（保留原有序号）");
                    postSnapshotLocked(batchId);
                } catch (Throwable e) {
                    postMessage("重试失败：" + brief(e));
                }
            }
        });
    }

    /** ZIP：存储空间不足暂停后，清理空间再继续。 */
    public void resumeZip(long batchId) {
        zip.resume(batchId);
    }

    /** ZIP：用户确认跳过失败图片，仅打包成功项并重新连续编号。 */
    public void skipFailedAndPack(long batchId) {
        zip.skipFailedAndPack(batchId);
    }

    /** ZIP：取消导出任务并清理暂存文件与未完成的压缩包。 */
    public void cancelZip(long batchId) {
        zip.cancel(batchId);
    }

    /** ZIP：打包失败后重试打包。 */
    public void retryZipPack(long batchId) {
        zip.retryPack(batchId);
    }

    // ==================== 轮询与恢复 ====================

    /** 首次 attach 时核对上次留下的任务记录。 */
    private void recoverLocked() {
        try {
            List<DownloadStore.Task> active = store.getActiveTasks();
            for (DownloadStore.Task t : active) {
                if (t.kind == DownloadStore.KIND_DM) {
                    if (t.status == DownloadStore.ST_WAITING && t.dmId <= 0) {
                        // 进程被杀时正处于等待重试，重新入队交给下一轮轮询提交
                        store.updateStatusRetries(t.id, DownloadStore.ST_QUEUED, "", t.retries);
                    }
                    // 其余状态交给 pollOnceLocked 向 DownloadManager 核对真实状态
                } else {
                    if (t.status == DownloadStore.ST_QUEUED) {
                        // 尚未开始的任务，交给下一轮轮询提交
                    } else if (!inAppRunning.contains(t.id)) {
                        // 应用内任务在进程退出时被中断，标记失败，用户可一键重试
                        store.updateStatusRetries(t.id, DownloadStore.ST_FAILED, "应用退出导致下载中断，可点“仅重试失败项”", t.retries);
                    }
                }
            }
            // ZIP 批次：恢复批次状态、名称、顺序与已完成暂存
            zip.recover();
        } catch (Throwable ignored) {
        }
    }

    private void pollOnceLocked() {
        List<DownloadStore.Task> active = store.getActiveTasks();
        if (!active.isEmpty()) {
            List<DownloadStore.Task> dmTasks = new ArrayList<>();
            for (DownloadStore.Task t : active) {
                if (t.kind == DownloadStore.KIND_DM) {
                    if (t.dmId > 0 && (t.status == DownloadStore.ST_RUNNING || t.status == DownloadStore.ST_WAITING)) {
                        dmTasks.add(t);
                    } else if (t.status == DownloadStore.ST_QUEUED) {
                        dispatchLocked(t.id);
                    }
                } else {
                    if (t.status == DownloadStore.ST_QUEUED && !inAppRunning.contains(t.id)) {
                        submitWorker(t);
                    }
                }
            }
            if (!dmTasks.isEmpty()) queryDm(dmTasks);
        }
        long id = displayBatchId >= 0 ? displayBatchId : store.getLatestBatchId();
        displayBatchId = id;
        postSnapshotLocked(id);
    }

    private static class DmState {
        int status;
        int reason;
        long done;
        long total;
    }

    private void queryDm(List<DownloadStore.Task> tasks) {
        if (dm == null) return;
        Map<Long, DownloadStore.Task> byDmId = new LinkedHashMap<>();
        for (DownloadStore.Task t : tasks) byDmId.put(t.dmId, t);
        Map<Long, DmState> states = new HashMap<>();
        List<Long> all = new ArrayList<>(byDmId.keySet());
        int chunk = 200;
        for (int start = 0; start < all.size(); start += chunk) {
            int end = Math.min(all.size(), start + chunk);
            long[] ids = new long[end - start];
            for (int i = start; i < end; i++) ids[i - start] = all.get(i);
            Cursor c = null;
            try {
                DownloadManager.Query q = new DownloadManager.Query();
                q.setFilterById(ids);
                c = dm.query(q);
                if (c != null) {
                    int iId = c.getColumnIndex(DownloadManager.COLUMN_ID);
                    int iStatus = c.getColumnIndex(DownloadManager.COLUMN_STATUS);
                    int iReason = c.getColumnIndex(DownloadManager.COLUMN_REASON);
                    int iDone = c.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR);
                    int iTotal = c.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES);
                    while (c.moveToNext()) {
                        long id = iId >= 0 ? c.getLong(iId) : -1;
                        DmState s = new DmState();
                        s.status = iStatus >= 0 ? c.getInt(iStatus) : -1;
                        s.reason = iReason >= 0 ? c.getInt(iReason) : 0;
                        s.done = iDone >= 0 ? c.getLong(iDone) : -1;
                        s.total = iTotal >= 0 ? c.getLong(iTotal) : -1;
                        states.put(id, s);
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) c.close();
            }
        }
        for (Map.Entry<Long, DownloadStore.Task> e : byDmId.entrySet()) {
            long dmId = e.getKey();
            DownloadStore.Task t = e.getValue();
            DownloadStore.Task cur = store.getTask(t.id);
            if (cur == null || cur.status == DownloadStore.ST_SUCCESS || cur.status == DownloadStore.ST_FAILED) continue;
            DmState s = states.get(dmId);
            if (s == null) {
                // 系统下载记录不存在：按临时失败处理（重试会换新文件名，即使旧文件已在相册也不会重复占名）
                if (!retryScheduled.contains(cur.id)) {
                    handleFailureLocked(cur, Category.TRANSIENT, "系统下载记录丢失");
                }
                continue;
            }
            int st = s.status;
            int rsn = s.reason;
            long done = s.done < 0 ? 0 : s.done;
            long total = s.total < 0 ? -1 : s.total;

            if (st == DownloadManager.STATUS_SUCCESSFUL) {
                store.markSuccess(cur.id, done > 0 ? done : Math.max(0, total), total > 0 ? total : done);
            } else if (st == DownloadManager.STATUS_RUNNING) {
                if (cur.status != DownloadStore.ST_RUNNING || cur.doneBytes != done || cur.totalBytes != total) {
                    store.updateProgress(cur.id, done, total);
                    if (cur.status != DownloadStore.ST_RUNNING) store.updateStatus(cur.id, DownloadStore.ST_RUNNING, "");
                }
            } else if (st == DownloadManager.STATUS_PENDING || st == DownloadManager.STATUS_PAUSED) {
                String waitingMsg = waitingText(rsn);
                if (cur.status != DownloadStore.ST_WAITING || !waitingMsg.equals(cur.error)) {
                    store.updateStatus(cur.id, DownloadStore.ST_WAITING, waitingMsg);
                }
            } else if (st == DownloadManager.STATUS_FAILED) {
                if (rsn == DownloadManager.ERROR_FILE_ALREADY_EXISTS) {
                    File exist = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "WebImageCatcher/" + cur.name);
                    if (exist.exists() && exist.length() > 0) {
                        if (exist.lastModified() + 2000 < cur.createdAt) {
                            // 目标位置本来就存在同名文件：禁止覆盖，直接失败并提示
                            markFailedLocked(cur, "目标位置已存在同名文件，未覆盖");
                        } else {
                            // 本次任务上一次失败残留的文件：删掉后按原文件名重试
                            //noinspection ResultOfMethodCallIgnored
                            exist.delete();
                            if (!retryScheduled.contains(cur.id)) {
                                store.setDmId(cur.id, -1);
                                handleFailureLocked(cur, Category.TRANSIENT, "文件重名冲突");
                            }
                        }
                    } else {
                        // 上次失败残留的空文件：删掉后按原文件名重试
                        if (exist.exists()) //noinspection ResultOfMethodCallIgnored
                            exist.delete();
                        if (!retryScheduled.contains(cur.id)) {
                            store.setDmId(cur.id, -1);
                            handleFailureLocked(cur, Category.TRANSIENT, "文件重名冲突");
                        }
                    }
                } else {
                    Category cat = classifyDmReason(rsn);
                    handleFailureLocked(cur, cat, dmReasonText(rsn));
                }
            }
        }
    }

    private static String waitingText(int reason) {
        if (reason == DownloadManager.PAUSED_WAITING_FOR_NETWORK) return "等待网络恢复";
        if (reason == DownloadManager.PAUSED_WAITING_TO_RETRY) return "等待系统重试";
        if (reason == DownloadManager.PAUSED_QUEUED_FOR_WIFI) return "等待 Wi-Fi";
        return "等待中";
    }

    private static Category classifyDmReason(int reason) {
        if (reason >= 400 && reason < 600) {
            if (reason == 401 || reason == 403) return Category.AUTH;
            if (reason == 404 || reason == 410) return Category.NOT_FOUND;
            if (reason >= 500 || reason == 408 || reason == 429) return Category.TRANSIENT;
            return Category.OTHER;
        }
        if (reason == DownloadManager.ERROR_INSUFFICIENT_SPACE) return Category.STORAGE;
        if (reason == DownloadManager.ERROR_HTTP_DATA_ERROR
                || reason == DownloadManager.ERROR_CANNOT_RESUME
                || reason == DownloadManager.ERROR_FILE_ERROR) return Category.TRANSIENT;
        return Category.OTHER;
    }

    private static String dmReasonText(int reason) {
        if (reason >= 400 && reason < 600) {
            if (reason == 401 || reason == 403) return "需要重新登录或无访问权限（HTTP " + reason + "）";
            if (reason == 404 || reason == 410) return "地址已失效（HTTP " + reason + "），请重新抓取";
            if (reason >= 500) return "服务器暂时错误（HTTP " + reason + "）";
            return "下载失败（HTTP " + reason + "）";
        }
        if (reason == DownloadManager.ERROR_INSUFFICIENT_SPACE) return "存储空间不足，请清理空间后重试";
        if (reason == DownloadManager.ERROR_HTTP_DATA_ERROR) return "网络中断";
        if (reason == DownloadManager.ERROR_CANNOT_RESUME) return "无法续传";
        if (reason == DownloadManager.ERROR_FILE_ERROR) return "文件写入失败";
        if (reason == DownloadManager.ERROR_TOO_MANY_REDIRECTS) return "重定向次数过多";
        if (reason == DownloadManager.ERROR_UNHANDLED_HTTP_CODE) return "服务器返回异常状态";
        return "下载失败（原因码 " + reason + "）";
    }

    // ==================== 快照与回调 ====================

    private void requestSnapshot() {
        final long id = displayBatchId;
        if (id < 0) return;
        control.execute(new Runnable() {
            @Override
            public void run() {
                postSnapshotLocked(id);
            }
        });
    }

    private void postSnapshotLocked(long batchId) {
        Listener l = this.listener;
        if (l == null) return;
        final BatchSnapshot snap = new BatchSnapshot();
        snap.batchId = batchId;
        if (batchId >= 0) {
            DownloadStore.Batch meta = store.getBatch(batchId);
            if (meta != null) {
                snap.pageUrl = meta.pageUrl;
                snap.title = meta.title;
                snap.createdAt = meta.createdAt;
                snap.type = meta.type;
                snap.baseName = meta.baseName;
                snap.startNum = meta.startNum;
                snap.destUri = meta.destUri;
                snap.state = meta.state;
                snap.stateMsg = meta.stateMsg;
                snap.packed = meta.packed;
                snap.skipped = meta.skipped;
            }
            List<DownloadStore.Task> list = store.getTasks(batchId);
            snap.tasks = list;
            snap.total = list.size();
            for (DownloadStore.Task t : list) {
                if (t.status == DownloadStore.ST_SUCCESS) snap.success++;
                else if (t.status == DownloadStore.ST_FAILED) snap.failed++;
                else if (t.status == DownloadStore.ST_RUNNING) snap.running++;
                else if (t.status == DownloadStore.ST_SKIPPED) {
                    // 已跳过项不计入等待/失败
                } else snap.waiting++;
            }
        }
        try {
            snap.ongoing = store.getOngoingBatches(8);
        } catch (Throwable ignored) {
        }
        postMain(new Runnable() {
            @Override
            public void run() {
                Listener cur = DownloadController.this.listener;
                if (cur != null) cur.onBatchSnapshot(snap);
            }
        });
    }

    private void postBatchCreated(final long batchId) {
        postMain(new Runnable() {
            @Override
            public void run() {
                Listener cur = DownloadController.this.listener;
                if (cur != null) cur.onBatchCreated(batchId);
            }
        });
    }

    private void postMessage(final String msg) {
        postMain(new Runnable() {
            @Override
            public void run() {
                Listener cur = DownloadController.this.listener;
                if (cur != null) cur.onMessage(msg);
            }
        });
    }

    private void postMain(Runnable r) {
        main.post(r);
    }

    private static boolean sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static String brief(Throwable t) {
        String m = t.getMessage();
        if (m == null || m.isEmpty()) m = t.getClass().getSimpleName();
        return m.length() > 60 ? m.substring(0, 60) : m;
    }
}