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
 * 图片选择面板的预览加载器。
 * - 内存缓存按「最大堆内存的 1/8、上限 32 MiB」计算容量（LruCache 以 KiB 计）；
 * - 默认 2 个线程，相同地址共享同一个进行中的请求；
 * - 大图先流式写入缓存目录临时文件，再从文件采样解码（不再把整张图读进内存，也没有 8MB 截断）；
 * - 快速滑动时可取消尚未开始且已不可见的任务；
 * - v1.3.0 起同时回传原图宽高（用于在网格里显示分辨率）。
 * 预览只影响列表显示，下载文件始终保持原始字节。
 */
public class ThumbnailLoader {

    public interface Callback {
        /**
         * @param bitmap 采样后的缩略图
         * @param width  原图宽（命中缓存时为 0）
         * @param height 原图高（命中缓存时为 0）
         */
        void onLoaded(String url, Bitmap bitmap, int width, int height);
    }

    private static class Loaded {
        Bitmap bitmap;
        int width;
        int height;
    }

    private static final int THREADS = 2;
    private static final int TARGET_PX = 360;
    private static final long MAX_BYTES = 64L * 1024 * 1024; // 预览临时文件的读取上限（仅防异常超大文件）

    private final Context ctx;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newFixedThreadPool(THREADS);
    private final LruCache<String, Bitmap> cache;
    private final Object lock = new Object();
    private final Map<String, List<Callback>> waiters = new HashMap<>();
    private final Map<String, Future<?>> futures = new HashMap<>();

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

    /** 请求缩略图；主线程调用。重复请求会共享同一个进行中的任务。 */
    public void load(final String url, final Callback cb) {
        Bitmap hit = cache.get(url);
        if (hit != null) {
            cb.onLoaded(url, hit, 0, 0);
            return;
        }
        boolean needSubmit = false;
        synchronized (lock) {
            List<Callback> list = waiters.get(url);
            if (list == null) {
                list = new ArrayList<>();
                waiters.put(url, list);
            }
            list.add(cb);
            if (!futures.containsKey(url)) {
                needSubmit = true;
            }
        }
        if (needSubmit) {
            final Future<?>[] holder = new Future<?>[1];
            holder[0] = pool.submit(new Runnable() {
                @Override
                public void run() {
                    final Loaded loaded = fetch(url);
                    try {
                        synchronized (lock) {
                            if (futures.get(url) == holder[0]) futures.remove(url);
                        }
                    } catch (Throwable ignored) {
                    }
                    List<Callback> cbs;
                    synchronized (lock) {
                        cbs = waiters.remove(url);
                    }
                    if (cbs == null || cbs.isEmpty()) return;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            Bitmap result = loaded == null ? null : loaded.bitmap;
                            if (result != null && !result.isRecycled()) cache.put(url, result);
                            int w = loaded == null ? 0 : loaded.width;
                            int h = loaded == null ? 0 : loaded.height;
                            for (Callback c : cbs) c.onLoaded(url, result, w, h);
                        }
                    });
                }
            });
            synchronized (lock) {
                if (waiters.containsKey(url)) futures.put(url, holder[0]);
            }
        }
    }

    /** 取消不在可见范围内的、尚未开始执行的任务。主线程调用。 */
    public void cancelExcept(Set<String> visibleUrls) {
        synchronized (lock) {
            List<String> toCancel = new ArrayList<>();
            for (Map.Entry<String, Future<?>> e : futures.entrySet()) {
                if (!visibleUrls.contains(e.getKey())) toCancel.add(e.getKey());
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

            File tmp = new File(ctx.getCacheDir(), "thumb_" + Util.sha256Hex(url.getBytes("UTF-8")).substring(0, 16) + ".tmp");
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(20000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", ua);
                c.setRequestProperty("Accept", "image/avif,image/webp,image/*,*/*;q=0.8");
                String ref = referer;
                if (ref != null && !ref.isEmpty()) c.setRequestProperty("Referer", ref);
                String ck = CookieManager.getInstance().getCookie(url);
                if (ck != null && !ck.isEmpty()) c.setRequestProperty("Cookie", ck);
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
            try {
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

    private static int sampleSize(int w, int h) {
        int sample = 1;
        while (w / sample > TARGET_PX || h / sample > TARGET_PX) sample *= 2;
        return sample;
    }
}