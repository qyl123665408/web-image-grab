package com.doubao.imagegrab;

import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.util.Base64;
import android.util.Base64InputStream;
import android.webkit.CookieManager;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * ZIP 打包控制器（v1.5.0 支持软件内存放）。
 * - 下载阶段：把每张原图按原始字节下载到应用私有暂存目录 files/zip_stage/batch_<id>/，
 *   支持 http(s)（手动跟随重定向，每一跳按新 URL 取 Cookie，不跨域沿用）与 data:/blob: 内嵌图片（分块 Base64 解码）；
 *   临时网络错误自动重试（2 秒 → 8 秒，最多额外 2 次）；失败保留原有序号，可重试或经用户确认后跳过；
 * - 打包阶段：所有图片就绪后用 ZipWriter 按 seq 顺序流式写入目标：
 *   默认写入应用私有目录 files/exports/<名称>.zip（destUri 以 local: 开头，先写 .part 再改名，避免残留半个包）；
 *   用户也可以在命名弹窗里选择“直接保存到相册/系统”，继续走系统文件选择器 SAF 的 content:// URI；
 * - 存储空间不足时暂停整个批次，用户清理空间后点“继续导出”恢复；
 * - 取消任务会清理暂存文件、数据 payload 和未完成的压缩包；
 * - 应用重启后恢复批次状态：暂存完的原图仍在，被打断的下载标记失败可重试，打包中断则重新打包。
 */
public class ZipExportController {

    /** 软件内压缩包存放前缀（dest_uri 形如 local:xxx.zip）。 */
    static final String LOCAL_PREFIX = "local:";
    /** 提交时表示“由控制器分配一个软件内唯一文件名”。 */
    static final String LOCAL_NEW = "local:*";

    public interface Host {
        void onZipChanged();

        void message(String msg);

        String userAgent();
    }

    private static class Failure extends Exception {
        final boolean retryable;

        Failure(boolean retryable, String msg) {
            super(msg);
            this.retryable = retryable;
        }
    }

    private static final long MIN_FREE_BYTES = 8L * 1024 * 1024;

    private final Context ctx;
    private final DownloadStore store;
    private final Host host;
    private final ExecutorService control = Executors.newSingleThreadExecutor();
    private final ExecutorService workers = Executors.newFixedThreadPool(2);
    private final ExecutorService packer = Executors.newSingleThreadExecutor();
    private final Set<Long> runningTasks = Collections.synchronizedSet(new HashSet<Long>());
    private final Set<Long> packingBatches = Collections.synchronizedSet(new HashSet<Long>());

    public ZipExportController(Context ctx, DownloadStore store, Host host) {
        this.ctx = ctx.getApplicationContext();
        this.store = store;
        this.host = host;
    }

    // ==================== 对外入口（任意线程调用） ====================

    public void startBatch(final long batchId) {
        post(new Runnable() {
            @Override
            public void run() {
                try {
                    dispatchQueuedLocked(batchId);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public void recover() {
        post(new Runnable() {
            @Override
            public void run() {
                try {
                    recoverLocked();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public void retryFailed(final long batchId) {
        post(new Runnable() {
            @Override
            public void run() {
                retryFailedLocked(batchId);
            }
        });
    }

    public void resume(final long batchId) {
        post(new Runnable() {
            @Override
            public void run() {
                resumeLocked(batchId);
            }
        });
    }

    public void skipFailedAndPack(final long batchId) {
        post(new Runnable() {
            @Override
            public void run() {
                skipAndPackLocked(batchId);
            }
        });
    }

    public void retryPack(final long batchId) {
        post(new Runnable() {
            @Override
            public void run() {
                retryPackLocked(batchId);
            }
        });
    }

    public void cancel(final long batchId) {
        post(new Runnable() {
            @Override
            public void run() {
                cancelLocked(batchId);
            }
        });
    }

    public void shutdown() {
        try {
            control.shutdownNow();
        } catch (Throwable ignored) {
        }
        try {
            workers.shutdownNow();
        } catch (Throwable ignored) {
        }
        try {
            packer.shutdownNow();
        } catch (Throwable ignored) {
        }
    }

    // ==================== 路径工具 ====================

    static File stageDir(Context ctx, long batchId) {
        return new File(new File(ctx.getFilesDir(), "zip_stage"), "batch_" + batchId);
    }

    /** 软件内压缩包目录：应用私有 files/exports/，不占相册、不新增权限。 */
    static File archiveDir(Context ctx) {
        return new File(ctx.getFilesDir(), "exports");
    }

    static boolean isLocalPending(String destUri) {
        return LOCAL_NEW.equals(destUri);
    }

    static boolean isLocalDest(String destUri) {
        return destUri != null && destUri.startsWith(LOCAL_PREFIX)
                && destUri.length() > LOCAL_PREFIX.length() && !LOCAL_NEW.equals(destUri);
    }

    static String localName(String destUri) {
        if (!isLocalDest(destUri)) return "";
        return destUri.substring(LOCAL_PREFIX.length());
    }

    /** 把 local: 文件名解析为软件内文件；非法名称（目录穿越等）返回 null。 */
    static File localFile(Context ctx, String destUri) {
        String name = localName(destUri);
        if (name.isEmpty() || name.contains("/") || name.contains("\\") || name.contains("..")
                || name.startsWith(".")) return null;
        return new File(archiveDir(ctx), name);
    }

    /** 为软件内 ZIP 分配不重名的目标（同名文件或历史批次已占用时自动追加 _2、_3…）。 */
    static synchronized String allocateLocalDest(Context ctx, DownloadStore store, String base) {
        String b = base == null || base.trim().isEmpty() ? "图片" : base.trim();
        File dir = archiveDir(ctx);
        if (!dir.exists()) //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        for (int k = 1; k <= 999; k++) {
            String name = b + (k == 1 ? "" : "_" + k) + ".zip";
            String dest = LOCAL_PREFIX + name;
            File f = new File(dir, name);
            File part = new File(dir, name + ".part");
            if (!f.exists() && !part.exists() && (store == null || !store.hasDestUri(dest))) {
                return dest;
            }
        }
        return LOCAL_PREFIX + b + "_" + System.currentTimeMillis() + ".zip";
    }

    static boolean deleteLocalFile(Context ctx, String destUri) {
        File f = localFile(ctx, destUri);
        if (f == null) return false;
        boolean ok = true;
        if (f.exists()) ok = f.delete();
        File part = new File(f.getAbsolutePath() + ".part");
        if (part.exists()) //noinspection ResultOfMethodCallIgnored
            part.delete();
        return ok;
    }

    static File stageFile(Context ctx, long batchId, int seq, String url) {
        String h = Util.sha256Hex((url == null ? "" : url).getBytes());
        if (h.length() > 8) h = h.substring(0, 8);
        return new File(stageDir(ctx, batchId), "s" + seq + "_" + h + ".tmp");
    }

    private void post(Runnable r) {
        try {
            control.execute(r);
        } catch (Throwable ignored) {
        }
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

    private void checkFree() throws ImageSaver.StorageFullException {
        if (ctx.getFilesDir().getUsableSpace() < MIN_FREE_BYTES) {
            throw new ImageSaver.StorageFullException("存储空间不足，请清理空间后重试");
        }
    }

    // ==================== 下载阶段 ====================

    private void dispatchQueuedLocked(long batchId) {
        DownloadStore.Batch b = store.getBatch(batchId);
        if (b == null || b.type != DownloadStore.TYPE_ZIP || b.state != DownloadStore.ZS_DOWNLOADING) return;
        List<DownloadStore.Task> tasks = store.getTasks(batchId);
        for (final DownloadStore.Task t : tasks) {
            if (t.status != DownloadStore.ST_QUEUED) continue;
            if (!runningTasks.add(t.id)) continue;
            try {
                workers.submit(new Runnable() {
                    @Override
                    public void run() {
                        runDownload(t.id);
                    }
                });
            } catch (Throwable e) {
                runningTasks.remove(t.id);
                store.updateStatusRetries(t.id, DownloadStore.ST_FAILED, "无法启动下载线程", t.retries);
            }
        }
    }

    private void runDownload(long taskId) {
        try {
            DownloadStore.Task t = store.getTask(taskId);
            if (t == null) return;
            final long batchId = t.batchId;
            int retries = t.retries;
            while (true) {
                DownloadStore.Batch bb = store.getBatch(batchId);
                if (bb == null || bb.type != DownloadStore.TYPE_ZIP) return;
                if (bb.state != DownloadStore.ZS_DOWNLOADING) {
                    DownloadStore.Task cur = store.getTask(taskId);
                    if (cur != null && cur.status == DownloadStore.ST_WAITING) {
                        store.updateStatusRetries(taskId, DownloadStore.ST_FAILED, "任务已暂停，点“继续导出”恢复", cur.retries);
                        host.onZipChanged();
                    }
                    return;
                }
                store.updateStatus(taskId, DownloadStore.ST_RUNNING, "");
                host.onZipChanged();
                try {
                    long size = downloadOne(t);
                    store.updateProgress(taskId, size, size);
                    store.markSuccess(taskId, size, size);
                    if (t.kind == DownloadStore.KIND_DATA && t.payload != null && !t.payload.isEmpty()) {
                        //noinspection ResultOfMethodCallIgnored
                        new File(t.payload).delete();
                    }
                    host.onZipChanged();
                    break;
                } catch (ImageSaver.StorageFullException sf) {
                    store.updateStatusRetries(taskId, DownloadStore.ST_FAILED, "存储空间不足，已暂停", retries);
                    host.onZipChanged();
                    post(new Runnable() {
                        @Override
                        public void run() {
                            pauseForStorageLocked(batchId);
                        }
                    });
                    return;
                } catch (Failure f) {
                    if (f.retryable && retries < 2) {
                        int nr = retries + 1;
                        long delay = nr == 1 ? 2000 : 8000;
                        store.updateStatusRetries(taskId, DownloadStore.ST_WAITING, "等待重试（第 " + nr + " 次）", nr);
                        host.onZipChanged();
                        if (!sleepQuietly(delay)) {
                            store.updateStatusRetries(taskId, DownloadStore.ST_FAILED, "应用退出导致下载中断，可重试", nr);
                            host.onZipChanged();
                            break;
                        }
                        retries = nr;
                        continue;
                    }
                    if (f.retryable) {
                        store.updateStatusRetries(taskId, DownloadStore.ST_FAILED, "网络失败（已重试 2 次）", retries);
                    } else {
                        store.updateStatus(taskId, DownloadStore.ST_FAILED, f.getMessage());
                    }
                    host.onZipChanged();
                    break;
                } catch (Throwable e) {
                    store.updateStatus(taskId, DownloadStore.ST_FAILED, "下载失败：" + brief(e));
                    host.onZipChanged();
                    break;
                }
            }
            post(new Runnable() {
                @Override
                public void run() {
                    onSettledLocked(batchId);
                }
            });
        } finally {
            runningTasks.remove(taskId);
        }
    }

    /** 把一张图片原样下载/解码到暂存文件，返回字节数。 */
    private long downloadOne(DownloadStore.Task t) throws Failure, ImageSaver.StorageFullException, IOException {
        File dst = t.staging == null || t.staging.isEmpty()
                ? stageFile(ctx, t.batchId, t.seq, t.url) : new File(t.staging);
        File dir = dst.getParentFile();
        if (dir != null && !dir.exists() && !dir.mkdirs()) {
            throw new Failure(false, "无法创建暂存目录");
        }
        File tmp = new File(dst.getAbsolutePath() + ".part");
        //noinspection ResultOfMethodCallIgnored
        tmp.delete();
        try {
            long size;
            if (t.kind == DownloadStore.KIND_DATA) {
                size = decodeDataToFile(t, tmp);
            } else {
                size = httpToFile(t, tmp);
            }
            //noinspection ResultOfMethodCallIgnored
            dst.delete();
            if (!tmp.renameTo(dst)) throw new IOException("无法写入暂存文件");
            return size;
        } finally {
            if (tmp.exists()) //noinspection ResultOfMethodCallIgnored
                tmp.delete();
        }
    }

    private long decodeDataToFile(DownloadStore.Task t, File tmp) throws Failure, ImageSaver.StorageFullException {
        File payload = t.payload == null || t.payload.isEmpty() ? null : new File(t.payload);
        if (payload == null || !payload.isFile()) throw new Failure(false, "内嵌数据已失效，请重新抓取");
        checkFree();
        long lastReport = 0;
        try (InputStream fin = new BufferedInputStream(new FileInputStream(payload))) {
            int b;
            int cnt = 0;
            while ((b = fin.read()) >= 0 && b != ',') {
                cnt++;
                if (cnt > 4096) throw new Failure(false, "内嵌图片头部过长");
            }
            if (b != ',') throw new Failure(false, "内嵌图片格式无效");
            try (Base64InputStream bin = new Base64InputStream(fin, Base64.DEFAULT);
                 OutputStream os = new BufferedOutputStream(new FileOutputStream(tmp), 32768)) {
                byte[] buf = new byte[32768];
                long total = 0;
                int n;
                while ((n = bin.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    total += n;
                    checkInterrupted(t.batchId);
                    long now = System.currentTimeMillis();
                    if (now - lastReport >= 500) {
                        lastReport = now;
                        if (ctx.getFilesDir().getUsableSpace() < MIN_FREE_BYTES) {
                            throw new ImageSaver.StorageFullException("存储空间不足");
                        }
                        store.updateProgress(t.id, total, 0);
                    }
                }
                os.flush();
                return total;
            }
        } catch (ImageSaver.StorageFullException | Failure e) {
            throw e;
        } catch (IOException e) {
            throw new Failure(false, "内嵌图片保存失败：" + brief(e));
        }
    }

    private void checkInterrupted(long batchId) throws Failure {
        int st = store.getBatchState(batchId);
        if (st == DownloadStore.ZS_CANCELLED) throw new Failure(false, "任务已取消");
        if (st == DownloadStore.ZS_PAUSED_STORAGE) throw new Failure(false, "任务已暂停，点“继续导出”恢复");
    }

    private long httpToFile(DownloadStore.Task t, File tmp) throws Failure, ImageSaver.StorageFullException {
        String url = t.url;
        int hops = 0;
        while (true) {
            checkInterrupted(t.batchId);
            HttpURLConnection c = null;
            boolean writing = false;
            try {
                URLConnection raw = new URL(url).openConnection();
                if (!(raw instanceof HttpURLConnection)) throw new Failure(false, "不支持的地址");
                c = (HttpURLConnection) raw;
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                String ua = host.userAgent();
                if (ua != null && !ua.isEmpty()) c.setRequestProperty("User-Agent", ua);
                c.setRequestProperty("Accept", "image/avif,image/webp,image/*,*/*;q=0.8");
                DownloadStore.Batch b = store.getBatch(t.batchId);
                String ref = b == null ? "" : b.pageUrl;
                if (ref != null && (ref.startsWith("http://") || ref.startsWith("https://"))) {
                    c.setRequestProperty("Referer", ref);
                }
                // 每一跳都按当前地址重新取 Cookie，不把上一跳的 Cookie 带给其他域名
                String ck = CookieManager.getInstance().getCookie(url);
                if (ck != null && !ck.isEmpty()) c.setRequestProperty("Cookie", ck);
                int code = c.getResponseCode();
                if (code == HttpURLConnection.HTTP_OK) {
                    long len = -1;
                    try {
                        len = c.getContentLengthLong();
                    } catch (Throwable ignored) {
                    }
                    checkFree();
                    writing = true;
                    final long hint = len;
                    long lastReport = 0;
                    long total = 0;
                    try (InputStream in = c.getInputStream();
                         OutputStream os = new BufferedOutputStream(new FileOutputStream(tmp), 32768)) {
                        byte[] buf = new byte[32768];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            os.write(buf, 0, n);
                            total += n;
                            long now = System.currentTimeMillis();
                            if (now - lastReport >= 400) {
                                lastReport = now;
                                if (ctx.getFilesDir().getUsableSpace() < MIN_FREE_BYTES) {
                                    throw new ImageSaver.StorageFullException("存储空间不足");
                                }
                                checkInterrupted(t.batchId);
                                store.updateProgress(t.id, total, hint > 0 ? hint : total);
                            }
                        }
                        os.flush();
                    }
                    if (total <= 0) throw new Failure(false, "下载内容为空");
                    return total;
                } else if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    if (loc == null || loc.isEmpty()) throw new Failure(false, "重定向地址缺失");
                    if (++hops > 5) throw new Failure(false, "重定向次数过多");
                    url = new URL(new URL(url), loc).toString();
                    continue;
                } else if (code == 401 || code == 403) {
                    throw new Failure(false, "需要重新登录或无访问权限（HTTP " + code + "）");
                } else if (code == 404 || code == 410) {
                    throw new Failure(false, "地址已失效（HTTP " + code + "），请重新抓取");
                } else if (code >= 500 || code == 408 || code == 429) {
                    throw new Failure(true, "服务器暂时不可用（HTTP " + code + "）");
                } else {
                    throw new Failure(false, "下载失败（HTTP " + code + "）");
                }
            } catch (ImageSaver.StorageFullException | Failure e) {
                throw e;
            } catch (SocketTimeoutException se) {
                if (writing) throw new Failure(false, "下载超时");
                throw new Failure(true, "网络超时");
            } catch (IOException io) {
                if (writing) throw new Failure(true, "网络中断");
                throw new Failure(true, "网络中断");
            } finally {
                if (c != null) c.disconnect();
            }
        }
    }

    private void pauseForStorageLocked(long batchId) {
        DownloadStore.Batch b = store.getBatch(batchId);
        if (b == null || b.type != DownloadStore.TYPE_ZIP) return;
        if (b.state != DownloadStore.ZS_DOWNLOADING) return;
        store.setBatchState(batchId, DownloadStore.ZS_PAUSED_STORAGE, "存储空间不足，任务已暂停，请清理空间后继续");
        host.onZipChanged();
        host.message("存储空间不足，ZIP 导出已暂停，清理空间后点“继续导出”");
    }

    /** 一次下载结算（控制线程）：还有待下载就继续；有失败项等用户决定；都成功就开始打包。 */
    private void onSettledLocked(long batchId) {
        DownloadStore.Batch b = store.getBatch(batchId);
        if (b == null || b.type != DownloadStore.TYPE_ZIP || b.state != DownloadStore.ZS_DOWNLOADING) return;
        List<DownloadStore.Task> tasks = store.getTasks(batchId);
        int pending = 0, failed = 0, success = 0;
        for (DownloadStore.Task t : tasks) {
            if (t.status == DownloadStore.ST_QUEUED || t.status == DownloadStore.ST_RUNNING || t.status == DownloadStore.ST_WAITING) pending++;
            else if (t.status == DownloadStore.ST_FAILED) failed++;
            else if (t.status == DownloadStore.ST_SUCCESS) success++;
        }
        if (pending > 0) {
            dispatchQueuedLocked(batchId);
            return;
        }
        if (failed > 0) {
            boolean storagePaused = false;
            for (DownloadStore.Task t : tasks) {
                if (t.status == DownloadStore.ST_FAILED && t.error != null
                        && (t.error.startsWith("存储空间不足") || t.error.contains("任务已暂停"))) {
                    storagePaused = true;
                    break;
                }
            }
            if (storagePaused) {
                store.setBatchState(batchId, DownloadStore.ZS_PAUSED_STORAGE, "存储空间不足，任务已暂停，请清理空间后继续");
                host.onZipChanged();
                host.message("存储空间不足，ZIP 导出已暂停，清理空间后点“继续导出”");
            } else {
                store.setBatchState(batchId, DownloadStore.ZS_NEED_DECISION, failed + " 张图片下载失败，请选择重试或跳过");
                host.onZipChanged();
            }
            return;
        }
        if (success == 0) {
            store.setBatchState(batchId, DownloadStore.ZS_PACK_FAILED, "没有可打包的图片");
            host.onZipChanged();
            return;
        }
        startPackingLocked(batchId);
    }

    // ==================== 打包阶段 ====================

    private void startPackingLocked(final long batchId) {
        DownloadStore.Batch b = store.getBatch(batchId);
        if (b == null || b.type != DownloadStore.TYPE_ZIP) return;
        if (packingBatches.contains(batchId)) return;
        packingBatches.add(batchId);
        store.setBatchState(batchId, DownloadStore.ZS_PACKING, "");
        store.setPacked(batchId, 0);
        host.onZipChanged();
        try {
            packer.submit(new Runnable() {
                @Override
                public void run() {
                    packBatch(batchId);
                }
            });
        } catch (Throwable e) {
            packingBatches.remove(batchId);
            store.setBatchState(batchId, DownloadStore.ZS_PACK_FAILED, "无法启动打包线程");
            host.onZipChanged();
        }
    }

    private void packBatch(long batchId) {
        File localPart = null;
        try {
            DownloadStore.Batch b = store.getBatch(batchId);
            if (b == null || b.state != DownloadStore.ZS_PACKING) return;
            List<DownloadStore.Task> tasks = store.getTasks(batchId);
            final List<ZipWriter.Entry> entries = new ArrayList<>();
            for (DownloadStore.Task t : tasks) {
                if (t.status != DownloadStore.ST_SUCCESS) continue;
                File sf = t.staging == null || t.staging.isEmpty() ? null : new File(t.staging);
                if (sf == null || !sf.isFile() || sf.length() <= 0) {
                    throw new IOException("原图暂存文件丢失：" + t.name);
                }
                entries.add(new ZipWriter.Entry(t.name, sf, b.createdAt));
            }
            if (entries.isEmpty()) throw new IOException("没有可打包的图片");

            boolean local = isLocalDest(b.destUri);
            File localOut = null;
            if (local) {
                localOut = localFile(ctx, b.destUri);
                if (localOut == null) throw new IOException("无效的软件内压缩包路径");
                File dir = localOut.getParentFile();
                if (dir != null && !dir.exists() && !dir.mkdirs()) {
                    throw new IOException("无法创建软件内压缩包目录");
                }
                if (localOut.exists()) //noinspection ResultOfMethodCallIgnored
                    localOut.delete();
                localPart = new File(localOut.getAbsolutePath() + ".part");
                if (localPart.exists()) //noinspection ResultOfMethodCallIgnored
                    localPart.delete();
            }

            OutputStream raw = null;
            try {
                if (local) {
                    raw = new BufferedOutputStream(new FileOutputStream(localPart), 32768);
                } else {
                    Uri uri = Uri.parse(b.destUri);
                    raw = ctx.getContentResolver().openOutputStream(uri, "w");
                    if (raw == null) throw new IOException("无法打开导出位置");
                }
                ZipWriter.write(raw, entries, new ZipWriter.Progress() {
                    @Override
                    public void onEntry(int done, int total, String name) {
                        store.setPacked(batchId, done);
                        host.onZipChanged();
                    }
                }, new ZipWriter.CancelCheck() {
                    @Override
                    public boolean isCancelled() {
                        return store.getBatchState(batchId) != DownloadStore.ZS_PACKING;
                    }
                });
            } finally {
                if (raw != null) {
                    try {
                        raw.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
            if (store.getBatchState(batchId) != DownloadStore.ZS_PACKING) {
                // 打包过程中被取消
                if (localPart != null && localPart.exists()) //noinspection ResultOfMethodCallIgnored
                    localPart.delete();
                deleteOutput(b.destUri);
                cleanupStaging(batchId);
                cleanupPayloads(batchId);
                host.onZipChanged();
                return;
            }
            if (local) {
                if (localOut.exists()) //noinspection ResultOfMethodCallIgnored
                    localOut.delete();
                if (!localPart.renameTo(localOut)) {
                    throw new IOException("无法保存软件内压缩包");
                }
            }
            store.setPacked(batchId, entries.size());
            store.setBatchState(batchId, DownloadStore.ZS_DONE, "");
            cleanupStaging(batchId);
            cleanupPayloads(batchId);
            host.onZipChanged();
            if (local) {
                host.message("ZIP 已保存到软件内：" + localName(b.destUri) + "（共 " + entries.size() + " 张）");
            } else {
                host.message("ZIP 导出完成：" + b.baseName + ".zip（共 " + entries.size() + " 张）");
            }
        } catch (ZipWriter.CancelledException ce) {
            if (localPart != null && localPart.exists()) //noinspection ResultOfMethodCallIgnored
                localPart.delete();
            DownloadStore.Batch b = store.getBatch(batchId);
            if (b != null) deleteOutput(b.destUri);
            cleanupStaging(batchId);
            cleanupPayloads(batchId);
            host.onZipChanged();
        } catch (Throwable e) {
            if (localPart != null && localPart.exists()) //noinspection ResultOfMethodCallIgnored
                localPart.delete();
            int st = store.getBatchState(batchId);
            if (st == DownloadStore.ZS_PACKING) {
                String msg = brief(e);
                store.setBatchState(batchId, DownloadStore.ZS_PACK_FAILED, msg);
                host.onZipChanged();
                host.message("打包 ZIP 失败：" + brief(e));
            } else if (st == DownloadStore.ZS_CANCELLED) {
                DownloadStore.Batch b = store.getBatch(batchId);
                if (b != null) deleteOutput(b.destUri);
                cleanupStaging(batchId);
                cleanupPayloads(batchId);
                host.onZipChanged();
            }
        } finally {
            packingBatches.remove(batchId);
        }
    }

    // ==================== 用户操作 ====================

    private void retryFailedLocked(long batchId) {
        DownloadStore.Batch b = store.getBatch(batchId);
        if (b == null || b.type != DownloadStore.TYPE_ZIP) return;
        if (b.state == DownloadStore.ZS_PACK_FAILED) {
            retryPackLocked(batchId);
            return;
        }
        if (b.state == DownloadStore.ZS_DONE || b.state == DownloadStore.ZS_CANCELLED) {
            host.message("任务已结束，无需重试");
            return;
        }
        List<DownloadStore.Task> failed = store.getFailedTasks(batchId);
        if (failed.isEmpty()) {
            host.message("没有失败的任务需要重试");
            return;
        }
        for (DownloadStore.Task t : failed) {
            // 保留原始序号与文件名，只重置状态
            store.resetForRetry(t.id);
        }
        store.setBatchState(batchId, DownloadStore.ZS_DOWNLOADING, "");
        host.onZipChanged();
        dispatchQueuedLocked(batchId);
        onSettledLocked(batchId);
        host.message("已重新提交 " + failed.size() + " 个失败任务（保留原有序号）");
    }

    private void resumeLocked(long batchId) {
        DownloadStore.Batch b = store.getBatch(batchId);
        if (b == null || b.type != DownloadStore.TYPE_ZIP) return;
        if (b.state == DownloadStore.ZS_DONE || b.state == DownloadStore.ZS_CANCELLED) return;
        List<DownloadStore.Task> tasks = store.getTasks(batchId);
        int reset = 0;
        for (DownloadStore.Task t : tasks) {
            if (t.status == DownloadStore.ST_FAILED && t.error != null
                    && (t.error.startsWith("存储空间不足") || t.error.contains("任务已暂停"))) {
                store.resetForRetry(t.id);
                reset++;
            }
        }
        store.setBatchState(batchId, DownloadStore.ZS_DOWNLOADING, "");
        host.onZipChanged();
        dispatchQueuedLocked(batchId);
        onSettledLocked(batchId);
        if (reset > 0) host.message("已继续导出，重新提交 " + reset + " 个暂停任务");
        else host.message("已继续导出");
    }

    private void skipAndPackLocked(long batchId) {
        DownloadStore.Batch b = store.getBatch(batchId);
        if (b == null || b.type != DownloadStore.TYPE_ZIP) return;
        if (b.state != DownloadStore.ZS_NEED_DECISION) return;
        List<DownloadStore.Task> tasks = store.getTasks(batchId);
        List<DownloadStore.Task> success = new ArrayList<>();
        int skipped = 0;
        for (DownloadStore.Task t : tasks) {
            if (t.status == DownloadStore.ST_FAILED) {
                store.updateStatusRetries(t.id, DownloadStore.ST_SKIPPED, "已跳过", t.retries);
                skipped++;
            } else if (t.status == DownloadStore.ST_SUCCESS) {
                success.add(t);
            }
        }
        if (success.isEmpty()) {
            host.message("没有成功的图片，无法打包，请重试失败项或取消任务");
            host.onZipChanged();
            return;
        }
        // 跳过失败项后，仅打包成功项并重新连续编号（保留起始编号）
        int width = FileNameGenerator.numberWidth(b.startNum, success.size());
        int i = 0;
        for (DownloadStore.Task t : success) {
            i++;
            String ext = FileNameGenerator.extOfName(t.name);
            if (ext.isEmpty()) ext = ".jpg";
            String newName = FileNameGenerator.fileName(b.baseName, b.startNum + i - 1, width, ext);
            store.updateSeqAndName(t.id, i, newName);
        }
        store.setBatchState(batchId, DownloadStore.ZS_DOWNLOADING, "");
        host.message("已跳过 " + skipped + " 张失败图片，剩余 " + success.size() + " 张重新连续编号并开始打包");
        startPackingLocked(batchId);
    }

    private void retryPackLocked(long batchId) {
        DownloadStore.Batch b = store.getBatch(batchId);
        if (b == null || b.type != DownloadStore.TYPE_ZIP) return;
        if (b.state != DownloadStore.ZS_PACK_FAILED) return;
        store.setPacked(batchId, 0);
        startPackingLocked(batchId);
    }

    private void cancelLocked(long batchId) {
        DownloadStore.Batch b = store.getBatch(batchId);
        if (b == null || b.type != DownloadStore.TYPE_ZIP) return;
        if (b.state == DownloadStore.ZS_DONE || b.state == DownloadStore.ZS_CANCELLED) {
            host.message("任务已结束");
            return;
        }
        store.setBatchState(batchId, DownloadStore.ZS_CANCELLED, "已取消");
        for (DownloadStore.Task t : store.getTasks(batchId)) {
            if (t.status == DownloadStore.ST_QUEUED || t.status == DownloadStore.ST_RUNNING || t.status == DownloadStore.ST_WAITING) {
                store.updateStatusRetries(t.id, DownloadStore.ST_FAILED, "任务已取消", t.retries);
            }
        }
        if (!packingBatches.contains(batchId)) {
            // 正在打包时由打包线程关闭输出流后清理，避免并发写已删除的文档
            deleteOutput(b.destUri);
            cleanupStaging(batchId);
            cleanupPayloads(batchId);
        }
        host.onZipChanged();
        host.message("已取消 ZIP 导出" + (packingBatches.contains(batchId) ? "，正在清理未完成的压缩包…" : "，临时文件已清理"));
    }

    // ==================== 恢复 ====================

    private void recoverLocked() {
        try {
            List<DownloadStore.Task> active = store.getActiveZipTasks();
            Set<Long> touched = new HashSet<Long>();
            for (DownloadStore.Task t : active) {
                touched.add(t.batchId);
                if (t.status == DownloadStore.ST_RUNNING || t.status == DownloadStore.ST_WAITING) {
                    store.updateStatusRetries(t.id, DownloadStore.ST_FAILED, "应用退出导致下载中断，可重试", t.retries);
                }
                // ST_QUEUED 保持原样，交给 onSettledLocked 继续提交
            }
            List<DownloadStore.Batch> batches = store.getRecentBatches(200);
            for (DownloadStore.Batch b : batches) {
                if (b.type != DownloadStore.TYPE_ZIP) continue;
                if (b.state == DownloadStore.ZS_DONE) {
                    cleanupStaging(b.id);
                    continue;
                }
                if (b.state == DownloadStore.ZS_CANCELLED) {
                    cleanupStaging(b.id);
                    cleanupPayloads(b.id);
                    continue;
                }
                if (b.state == DownloadStore.ZS_PACKING) {
                    // 打包中途进程退出：输出可能不完整，重置后按原顺序重新打包（openOutputStream "w" 会覆盖）
                    store.setBatchState(b.id, DownloadStore.ZS_DOWNLOADING, "");
                    store.setPacked(b.id, 0);
                    touched.add(b.id);
                }
                if (b.state == DownloadStore.ZS_DOWNLOADING) {
                    touched.add(b.id);
                }
            }
            for (Long id : touched) {
                DownloadStore.Batch b = store.getBatch(id);
                if (b != null && b.type == DownloadStore.TYPE_ZIP && b.state == DownloadStore.ZS_DOWNLOADING) {
                    dispatchQueuedLocked(id);
                    onSettledLocked(id);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    // ==================== 清理 ====================

    private void cleanupStaging(long batchId) {
        deleteRecursive(stageDir(ctx, batchId));
    }

    private void cleanupPayloads(long batchId) {
        try {
            for (DownloadStore.Task t : store.getTasks(batchId)) {
                if (t.kind == DownloadStore.KIND_DATA && t.payload != null && !t.payload.isEmpty()) {
                    //noinspection ResultOfMethodCallIgnored
                    new File(t.payload).delete();
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void deleteOutput(String destUri) {
        if (destUri == null || destUri.isEmpty()) return;
        if (isLocalDest(destUri)) {
            deleteLocalFile(ctx, destUri);
            return;
        }
        try {
            Uri uri = Uri.parse(destUri);
            if ("content".equals(uri.getScheme())) {
                try {
                    DocumentsContract.deleteDocument(ctx.getContentResolver(), uri);
                    return;
                } catch (Throwable ignored) {
                }
            }
            ctx.getContentResolver().delete(uri, null, null);
        } catch (Throwable ignored) {
        }
    }

    private static void deleteRecursive(File f) {
        try {
            if (f == null || !f.exists()) return;
            if (f.isDirectory()) {
                File[] children = f.listFiles();
                if (children != null) {
                    for (File c : children) deleteRecursive(c);
                }
            }
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        } catch (Throwable ignored) {
        }
    }
}