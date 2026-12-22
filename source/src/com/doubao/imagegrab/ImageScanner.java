package com.doubao.imagegrab;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 页面图片扫描器。
 * 不注册常驻的 addJavascriptInterface（避免向任意网页长期暴露原生对象）：
 * 每次扫描生成随机键写入 window.__WIG_KEY，再把 scan.js 注入页面，脚本把结果字符串写到
 * window[随机键]，这里用 evaluateJavascript 轮询读取，读完即结束本次扫描。
 */
public class ImageScanner {

    public interface Listener {
        void onScanStart();
        void onScanResult(List<ImageItem> items, String ref, String title);
        void onScanError(String message);
    }

    private static final long POLL_INTERVAL_MS = 150;
    private static final long TIMEOUT_MS = 25000;

    private final WebView webView;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final String scanJs;
    private Listener listener;

    private boolean scanning = false;
    private String token = "";
    private String startUrl = "";
    private long startedAt = 0;

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            pollOnce();
        }
    };

    public ImageScanner(Context context, WebView webView) {
        this.webView = webView;
        this.scanJs = loadAsset(context, "scan.js");
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public boolean isScanning() {
        return scanning;
    }

    private static String loadAsset(Context ctx, String name) {
        try (InputStream in = ctx.getAssets().open(name); ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    public void scan() {
        if (scanning) return;
        String url = webView.getUrl();
        if (url == null || url.startsWith("about:")) {
            notifyError("请先打开一个网页");
            return;
        }
        if (scanJs == null || scanJs.isEmpty()) {
            notifyError("扫描脚本资源缺失");
            return;
        }
        scanning = true;
        startUrl = url;
        startedAt = SystemClock.uptimeMillis();
        token = "__wig_" + Long.toHexString(SystemClock.uptimeMillis()) + "_" + Integer.toHexString(new Random().nextInt(0x7fffffff));
        if (listener != null) listener.onScanStart();
        try {
            webView.evaluateJavascript("window.__WIG_KEY=" + JSONObject.quote(token) + ";", null);
            webView.evaluateJavascript(scanJs, null);
        } catch (Throwable t) {
            finishError("注入脚本失败，请重试");
            return;
        }
        mainHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS);
    }

    public void cancel() {
        scanning = false;
        mainHandler.removeCallbacks(pollRunnable);
    }

    private void pollOnce() {
        if (!scanning) return;
        if (SystemClock.uptimeMillis() - startedAt > TIMEOUT_MS) {
            finishError("扫描超时，请重试");
            return;
        }
        String now = webView.getUrl();
        if (now == null || !now.equals(startUrl)) {
            finishError("页面已跳转，本次抓取已取消");
            return;
        }
        try {
            webView.evaluateJavascript(
                    "(function(){var v=window[" + JSONObject.quote(token) + "];return (typeof v==='string')?v:'';})()",
                    new android.webkit.ValueCallback<String>() {
                        @Override
                        public void onReceiveValue(String value) {
                            if (!scanning) return;
                            String json = decodeJsString(value);
                            if (json != null && !json.isEmpty()) {
                                handleJson(json);
                            } else {
                                mainHandler.postDelayed(pollRunnable, POLL_INTERVAL_MS);
                            }
                        }
                    });
        } catch (Throwable t) {
            finishError("读取扫描结果失败，请重试");
        }
    }

    /** evaluateJavascript 回调给的是 JSON 编码后的字符串字面量，这里还原成普通字符串。 */
    private static String decodeJsString(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        if (t.isEmpty() || "null".equals(t)) return "";
        try {
            Object v = new JSONTokener(t).nextValue();
            return v instanceof String ? (String) v : "";
        } catch (Exception e) {
            return "";
        }
    }

    private void handleJson(String json) {
        scanning = false;
        mainHandler.removeCallbacks(pollRunnable);
        try {
            JSONObject obj = new JSONObject(json);
            String err = obj.optString("error", "");
            if (err != null && !err.isEmpty()) {
                if (listener != null) listener.onScanError("抓取失败：" + err);
                return;
            }
            JSONArray arr = obj.optJSONArray("imgs");
            Map<String, ImageItem> map = new LinkedHashMap<>();
            int orig = 0;
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String u = o.optString("u", "");
                    if (u.isEmpty() || map.containsKey(u)) continue;
                    // 网页脚本返回的宽高只作为提示保存，原图确认尺寸交给 ThumbnailLoader 读取文件边界
                    map.put(u, new ImageItem(u, o.optInt("w", 0), o.optInt("h", 0), orig++));
                }
            }
            String ref = obj.optString("ref", startUrl);
            String title = obj.optString("title", "");
            if (listener != null) listener.onScanResult(new ArrayList<>(map.values()), ref, title);
        } catch (Exception e) {
            if (listener != null) listener.onScanError("解析图片列表失败");
        }
    }

    private void finishError(String msg) {
        scanning = false;
        mainHandler.removeCallbacks(pollRunnable);
        notifyError(msg);
    }

    private void notifyError(String msg) {
        if (listener != null) listener.onScanError(msg);
    }
}