package com.doubao.imagegrab;

import android.app.ActivityManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.LruCache;
import android.webkit.CookieManager;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * 图片选择面板的预览加载器与原图尺寸探测（v1.6.0）。
 * - 内存缓存按「最大堆内存的 1/8、上限 32 MiB」计算容量（LruCache 以 KiB 计）；
 * - 默认 2 个线程加载缩略图，相同地址共享同一个进行中的请求；
 * - 大图先流式写入缓存目录临时文件，再从文件采样解码（不把整张图读进内存）；
 * - 缩略图采样前先用 inJustDecodeBounds 读取原图宽高，按图片地址缓存已确认尺寸；
 * - v1.6.0 起提供 probeSize：后台单独最多 2 个线程探测原图尺寸，若缩略图请求已在加载则复用该请求；
 *   尺寸任务与网格控件分离，滚动时不被 cancelExcept 取消；重新抓取时可整体取消并丢弃旧回调。
 * 预览只影响列表显示，下载文件始终保持原始字节。
 */
public class ThumbnailLoader {

    public interface Callback {
        /**
         * @param bitmap 采样后的缩略图
         * @param width  已确认的原图宽（没有确认值时返回 0，命中缓存时也会尽量返回缓存中的确认值）
         * @param height 已确认的原图高
         */
        void onLoaded(String url, Bitmap bitmap, int width, int height);
    }

    public interface SizeCallback {
        /** width/height 为原图文件的原始像素尺寸；识别失败或无法解码时返回 0。 */
        void onSize(String url, int width, int height);
    }

    private static class Loaded {
        Bitmap bitmap;
        int width;
        int height;
    }

    private static final int THREADS = 2;
    private static final int SIZE_THREADS = 2;
    private static final int TARGET_PX = 360;
    private static final long MAX_BYTES = 64L * 1024 * 1024; // 预览/尺寸临时文件的读取上限（仅防异常超大文件）
    private static final int SIZE_CACHE_ENTRIES = 4096;

    private final Context ctx;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
    private ExecutorService sizePool = Executors.newFixedThreadPool(SIZE_THREADS);
    private final LruCache<String, Bitmap> cache;
    private final LruCache<String, int[]> sizeCache;
    private final Object lock = new Object();
    private final Map<String, List<Callback>> waiters = new HashMap<>();
    private final Map<String, Future<?>> futures = new HashMap<>();
    private final Map<String, List<SizeCallback>> sizeWaiters = new HashMap<>();
    private final Map<String, Future<?>> sizeFutures = new HashMap<>();
    private int sizeEpoch = 0;

    private volatile String ua = "";
    private volatile String referer = "";

    public ThumbnailLoader(Context context) {
        this.ctx = context.getApplicationContext();
        int memClassMb = 128;
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) memClassMb = am.getMemoryClass();
        } catch (Throwable ignored) {
        }
        final int maxKb = Math.min(memClassMb * 1024 / 8, 32 * 1024);
        this.cache = new LruCache<String, Bitmap>(maxKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
        this.sizeCache = new LruCache<String, int[]>(SIZE_CACHE_ENTRIES) {
            @Override
            protected int sizeOf(String key, int[] value) {
                return 1;
            }
        };
    }

    public void setUserAgent(String ua) {
        if (ua != null) this.ua = ua;
    }

    public void setReferer(String url) {
        if (url != null) this.referer = url;
    }

    public Bitmap peek(String url) {
        return cache.get(url);
    }

    /** 清空内存缩略图/尺寸缓存（清空收图夹时调用；私有缓存目录中的临时文件本就随取随删）。 */
    public void clearCache() {
        try {
            cache.evictAll();
        } catch (Throwable ignored) {
        }
        synchronized (lock) {
            try {
                sizeCache.evictAll();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 返回已确认的原图尺寸副本 [宽, 高]；尚未确认返回 null。 */
    public int[] getCachedSize(String url) {
        synchronized (lock) {
            int[] sz = sizeCache.get(url);
            return sz == null ? null : new int[]{sz[0], sz[1]};
        }
    }

    /** 请求缩略图；主线程调用。重复请求会共享同一个进行中的任务。 */
    public void load(final String url, final Callback cb) {
        Bitmap hit = cache.get(url);
        if (hit != null) {
            int[] sz;
            synchronized (lock) {
                sz = sizeCache.get(url);
            }
            cb.onLoaded(url, hit, sz == null ? 0 : sz[0], sz == null ? 0 : sz[1]);
            return;
        }
        synchronized (lock) {
            List<Callback> list = waiters.get(url);
            if (list == null) {
                list = new ArrayList<>();
                waiters.put(url, list);
            }
            list.add(cb);
            if (!futures.containsKey(url)) {
                final Future<?>[] holder = new Future<?>[1];
                holder[0] = pool.submit(new Runnable() {
                    @Override
                    public void run() {
                        final Loaded loaded = fetch(url);
                        List<Callback> cbs;
                        List<SizeCallback> scbs = null;
                        int fw = loaded == null ? 0 : loaded.width;
                        int fh = loaded == null ? 0 : loaded.height;
                        boolean validSize = fw > 0 && fh > 0;
                        synchronized (lock) {
                            if (futures.get(url) == holder[0]) futures.remove(url);
                            if (validSize) {
                                sizeCache.put(url, new int[]{fw, fh});
                                // 缩略图请求成功时，顺便唤醒复用该请求的尺寸探测
                                scbs = sizeWaiters.remove(url);
                            } else if (!sizeFutures.containsKey(url)) {
                                // 没有单独的尺寸探测任务时，复用缩略图请求的失败结果
                                scbs = sizeWaiters.remove(url);
                            }
                        }
                        final List<Callback> finalCbs = cbs = waiters.remove(url);
                        final List<SizeCallback> finalScbs = scbs;
                        final Bitmap finalBitmap = loaded == null ? null : loaded.bitmap;
                        if ((finalCbs == null || finalCbs.isEmpty())
                                && (finalScbs == null || finalScbs.isEmpty())) return;
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (finalBitmap != null && !finalBitmap.isRecycled()) cache.put(url, finalBitmap);
                                if (finalCbs != null) {
                                    for (Callback c : finalCbs) c.onLoaded(url, finalBitmap, fw, fh);
                                }
                                if (finalScbs != null) {
                                    for (SizeCallback sc : finalScbs) sc.onSize(url, validSize ? fw : 0, validSize ? fh : 0);
                                }
                            }
                        });
                    }
                });
                futures.put(url, holder[0]);
            }
        }
    }

    /**
     * 后台探测原图尺寸（inJustDecodeBounds，不解码完整大图）。
     * - 已确认尺寸直接同步回调；
     * - 同地址已有缩略图或尺寸请求时复用该请求，不重复下载；
     * - 最多 2 个后台尺寸任务并行，独立于缩略图线程，滚动不会取消它们。
     */
    public void probeSize(final String url, final SizeCallback cb) {
        if (cb == null) return;
        if (url == null || url.isEmpty()) {
            cb.onSize(url, 0, 0);
            return;
        }
        int[] cached;
        synchronized (lock) {
            cached = sizeCache.get(url);
        }
        if (cached != null) {
            cb.onSize(url, cached[0], cached[1]);
            return;
        }
        synchronized (lock) {
            cached = sizeCache.get(url);
            if (cached != null) {
                final int cw = cached[0];
                final int ch = cached[1];
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onSize(url, cw, ch);
                    }
                });
                return;
            }
            List<SizeCallback> list = sizeWaiters.get(url);
            if (list == null) {
                list = new ArrayList<>();
                sizeWaiters.put(url, list);
            }
            list.add(cb);
            if (futures.containsKey(url) || sizeFutures.containsKey(url)) return;
            final int epoch = sizeEpoch;
            final Future<?>[] holder = new Future<?>[1];
            holder[0] = sizePool.submit(new Runnable() {
                @Override
                public void run() {
                    final int[] dims = fetchSize(url);
                    List<SizeCallback> scbs = null;
                    boolean valid = dims != null && dims[0] > 0 && dims[1] > 0;
                    synchronized (lock) {
                        if (epoch != sizeEpoch) return; // 旧抓取会话的任务，丢弃回调
                        if (sizeFutures.get(url) == holder[0]) sizeFutures.remove(url);
                        if (valid) sizeCache.put(url, new int[]{dims[0], dims[1]});
                        scbs = sizeWaiters.remove(url);
                    }
                    if (scbs == null || scbs.isEmpty()) return;
                    final List<SizeCallback> target = scbs;
                    final int fw = valid ? dims[0] : 0;
                    final int fh = valid ? dims[1] : 0;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            for (SizeCallback sc : target) sc.onSize(url, fw, fh);
                        }
                    });
                }
            });
            sizeFutures.put(url, holder[0]);
        }
    }

    /** 取消本轮所有尺寸探测并丢弃旧回调（重新抓取/离开选图页时调用）。 */
    public void cancelSizeProbes() {
        synchronized (lock) {
            sizeEpoch++;
            sizeWaiters.clear();
            for (Future<?> f : sizeFutures.values()) {
                if (f != null) {
                    try {
                        f.cancel(true);
                    } catch (Throwable ignored) {
                    }
                }
            }
            sizeFutures.clear();
            try {
                sizePool.shutdownNow();
            } catch (Throwable ignored) {
            }
            sizePool = Executors.newFixedThreadPool(SIZE_THREADS);
        }
    }

    /** 取消不在可见范围内的、尚未开始执行的缩略图任务；带有尺寸探测等待者的任务保留。主线程调用。 */
    public void cancelExcept(Set<String> visibleUrls) {
        synchronized (lock) {
            List<String> toCancel = new ArrayList<>();
            for (Map.Entry<String, Future<?>> e : futures.entrySet()) {
                if (visibleUrls.contains(e.getKey())) continue;
                if (sizeWaiters.containsKey(e.getKey())) continue; // 分组识别仍需要复用它
                toCancel.add(e.getKey());
            }
            for (String u : toCancel) {
                Future<?> f = futures.get(u);
                if (f != null && f.cancel(false)) {
                    futures.remove(u);
                    waiters.remove(u);
                }
            }
        }
    }

    public void shutdown() {
        try {
            pool.shutdownNow();
        } catch (Throwable ignored) {
        }
        cancelSizeProbes();
        try {
            synchronized (lock) {
                sizePool.shutdownNow();
            }
        } catch (Throwable ignored) {
        }
    }

    private HttpURLConnection open(String url, int connectTimeout, int readTimeout) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(connectTimeout);
        c.setReadTimeout(readTimeout);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", ua);
        c.setRequestProperty("Accept", "image/avif,image/webp,image/*,*/*;q=0.8");
        String ref = referer;
        if (ref != null && !ref.isEmpty()) c.setRequestProperty("Referer", ref);
        try {
            String ck = CookieManager.getInstance().getCookie(url);
            if (ck != null && !ck.isEmpty()) c.setRequestProperty("Cookie", ck);
        } catch (Throwable ignored) {
        }
        return c;
    }

    private Loaded fetch(String url) {
        try {
            if (url == null || url.isEmpty()) return null;
            if (url.startsWith("data:image")) {
                int comma = url.indexOf(',');
                if (comma < 0) return null;
                String meta = url.substring(5, comma);
                if (!meta.contains("base64")) return null;
                byte[] data = Base64.decode(url.substring(comma + 1), Base64.DEFAULT);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, o);
                if (o.outWidth <= 0 || o.outHeight <= 0) return null;
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = sampleSize(o.outWidth, o.outHeight);
                Loaded l = new Loaded();
                l.bitmap = BitmapFactory.decodeByteArray(data, 0, data.length, o2);
                l.width = o.outWidth;
                l.height = o.outHeight;
                return l;
            }
            if (!url.startsWith("http")) return null;

            File tmp = File.createTempFile("thumb_", ".tmp", ctx.getCacheDir());
            HttpURLConnection c = null;
            try {
                try {
                    c = open(url, 10000, 20000);
                    int code = c.getResponseCode();
                    if (code / 100 != 2) return null;
                    long total = 0;
                    try (InputStream in = c.getInputStream(); OutputStream os = new BufferedOutputStream(new FileOutputStream(tmp))) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            total += n;
                            if (total > MAX_BYTES) return null;
                            os.write(buf, 0, n);
                        }
                    }
                } finally {
                    if (c != null) c.disconnect();
                }
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(tmp.getAbsolutePath(), o);
                if (o.outWidth <= 0 || o.outHeight <= 0) return null;
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = sampleSize(o.outWidth, o.outHeight);
                Loaded l = new Loaded();
                l.bitmap = BitmapFactory.decodeFile(tmp.getAbsolutePath(), o2);
                l.width = o.outWidth;
                l.height = o.outHeight;
                return l;
            } finally {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Throwable t) {
            return null;
        }
    }

    /** 只读取原图文件边界，不采样/不解码完整位图。 */
    private int[] fetchSize(String url) {
        File tmp = null;
        try {
            if (url == null || url.isEmpty()) return null;
            if (url.startsWith("data:image")) {
                int comma = url.indexOf(',');
                if (comma < 0) return null;
                String meta = url.substring(5, comma);
                if (!meta.contains("base64")) return null;
                byte[] data = Base64.decode(url.substring(comma + 1), Base64.DEFAULT);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, o);
                if (o.outWidth <= 0 || o.outHeight <= 0) return null;
                return new int[]{o.outWidth, o.outHeight};
            }
            if (!url.startsWith("http")) return null;

            tmp = File.createTempFile("size_", ".tmp", ctx.getCacheDir());
            HttpURLConnection c = null;
            try {
                c = open(url, 8000, 12000);
                int code = c.getResponseCode();
                if (code / 100 != 2) return null;
                long total = 0;
                try (InputStream in = c.getInputStream(); OutputStream os = new BufferedOutputStream(new FileOutputStream(tmp))) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > MAX_BYTES) return null;
                        os.write(buf, 0, n);
                    }
                }
            } finally {
                if (c != null) c.disconnect();
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(tmp.getAbsolutePath(), o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            return new int[]{o.outWidth, o.outHeight};
        } catch (Throwable t) {
            return null;
        } finally {
            if (tmp != null) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        }
    }

    private static int sampleSize(int w, int h) {
        int sample = 1;
        while (w / sample > TARGET_PX || h / sample > TARGET_PX) sample *= 2;
        return sample;
    }
}