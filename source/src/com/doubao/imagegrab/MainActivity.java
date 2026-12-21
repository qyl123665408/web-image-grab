package com.doubao.imagegrab;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;

    private WebView webView;
    private EditText urlInput;
    private ProgressBar progressBar;
    private LinearLayout pickerPanel;
    private GridView grid;
    private TextView countTv;
    private Button selectAllBtn;
    private Button downloadBtn;
    private Button scrollBtn;

    private final List<Img> images = new ArrayList<>();
    private ImageAdapter adapter;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final LruCache<String, Bitmap> thumbCache = new LruCache<>(300);

    private volatile String currentRef = "";
    private String ua = "";

    private boolean scrolling = false;
    private int scrollTick = 0;

    private static class Img {
        String url;
        int w;
        int h;
        boolean selected;

        Img(String url, int w, int h) {
            this.url = url;
            this.w = w;
            this.h = h;
        }
    }

    private static class Item {
        ImageView img;
        CheckBox cb;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.parseColor("#111111"));
        getWindow().setNavigationBarColor(Color.parseColor("#111111"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#111111"));
        root.setFitsSystemWindows(true);

        // ---------- 顶部地址栏 ----------
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(Color.parseColor("#1C1C1E"));
        top.setPadding(dp(8), dp(6), dp(8), dp(6));

        Button backBtn = mkBtn("◀");
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (webView.canGoBack()) webView.goBack();
            }
        });

        urlInput = new EditText(this);
        urlInput.setHint("输入网址或搜索词");
        urlInput.setHintTextColor(0xFF8E8E93);
        urlInput.setTextColor(Color.WHITE);
        urlInput.setSingleLine(true);
        urlInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        urlInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        GradientDrawable box = new GradientDrawable();
        box.setColor(0xFF2A2A2D);
        box.setCornerRadius(dp(18));
        urlInput.setBackground(box);
        urlInput.setPadding(dp(14), dp(8), dp(14), dp(8));
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        inputLp.leftMargin = dp(6);
        inputLp.rightMargin = dp(6);
        urlInput.setLayoutParams(inputLp);
        urlInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                go();
                return true;
            }
        });

        Button goBtn = mkBtn("前往");
        goBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                go();
            }
        });

        top.addView(backBtn);
        top.addView(urlInput);
        top.addView(goBtn);
        root.addView(top, new LinearLayout.LayoutParams(MATCH, WRAP));

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.GONE);
        root.addView(progressBar, new LinearLayout.LayoutParams(MATCH, dp(3)));

        // ---------- 中间区域：WebView + 图片选择面板 ----------
        FrameLayout container = new FrameLayout(this);

        webView = new WebView(this);
        container.addView(webView, new FrameLayout.LayoutParams(MATCH, MATCH));

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setUserAgentString(s.getUserAgentString().replace("; wv", ""));
        ua = s.getUserAgentString();

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.addJavascriptInterface(new Bridge(), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                if (url != null) {
                    urlInput.setText(url);
                    currentRef = url;
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (url != null) currentRef = url;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress >= 100) {
                    progressBar.setVisibility(View.GONE);
                } else {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                }
            }
        });

        webView.setDownloadListener(new android.webkit.DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimetype, long contentLength) {
                if (url == null) return;
                if (url.startsWith("blob:")) {
                    toast("这是 blob 链接，请用“抓取本页图片”来保存");
                    return;
                }
                if (url.startsWith("data:")) {
                    boolean ok = saveDataUrl(url, 0);
                    toast(ok ? "已保存到 相册/Pictures/WebImageCatcher" : "保存失败");
                    return;
                }
                if (url.startsWith("http")) {
                    String ck = CookieManager.getInstance().getCookie(url);
                    boolean ok = enqueue(url, currentRef, ck, mimetype, new HashSet<String>());
                    toast(ok ? "已开始下载，保存到 相册/Pictures/WebImageCatcher" : "下载失败");
                }
            }
        });

        // 图片选择面板
        pickerPanel = new LinearLayout(this);
        pickerPanel.setOrientation(LinearLayout.VERTICAL);
        pickerPanel.setBackgroundColor(0xF2151517);
        pickerPanel.setVisibility(View.GONE);
        pickerPanel.setClickable(true);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.parseColor("#1C1C1E"));
        header.setPadding(dp(12), dp(8), dp(8), dp(8));

        countTv = new TextView(this);
        countTv.setTextColor(Color.WHITE);
        countTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        countTv.setText("共 0 张");
        header.addView(countTv, new LinearLayout.LayoutParams(0, WRAP, 1f));

        selectAllBtn = mkBtn("全选");
        selectAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSelectAll();
            }
        });
        downloadBtn = mkBtn("下载 (0)");
        downloadBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                downloadSelected();
            }
        });
        Button closeBtn = mkBtn("关闭");
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickerPanel.setVisibility(View.GONE);
            }
        });
        addHeaderBtn(header, selectAllBtn);
        addHeaderBtn(header, downloadBtn);
        addHeaderBtn(header, closeBtn);

        grid = new GridView(this);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(dp(4));
        grid.setVerticalSpacing(dp(4));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setPadding(dp(4), dp(4), dp(4), dp(4));
        grid.setClipToPadding(false);
        grid.setBackgroundColor(0xFF151517);
        grid.setVerticalScrollBarEnabled(false);
        adapter = new ImageAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener(new android.widget.AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(android.widget.AdapterView<?> parent, View view, int position, long id) {
                Img im = images.get(position);
                im.selected = !im.selected;
                adapter.notifyDataSetChanged();
                updateHeader();
            }
        });

        pickerPanel.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));
        pickerPanel.addView(grid, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        container.addView(pickerPanel, new FrameLayout.LayoutParams(MATCH, MATCH));

        root.addView(container, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        // ---------- 底部操作栏 ----------
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setBackgroundColor(Color.parseColor("#1C1C1E"));
        bottom.setPadding(dp(8), dp(8), dp(8), dp(8));

        Button sniffBtn = mkBtn("抓取本页图片");
        sniffBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        sniffBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sniff();
            }
        });
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, dp(44), 1f);
        b1.rightMargin = dp(8);
        bottom.addView(sniffBtn, b1);

        scrollBtn = mkBtn("自动滚动");
        scrollBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        scrollBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleScroll();
            }
        });
        bottom.addView(scrollBtn, new LinearLayout.LayoutParams(0, dp(44), 1f));

        root.addView(bottom, new LinearLayout.LayoutParams(MATCH, WRAP));

        setContentView(root);

        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }

        String startUrl = "https://cn.bing.com";
        urlInput.setText(startUrl);
        webView.loadUrl(startUrl);
    }

    // ==================== 基础工具 ====================

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private Button mkBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setAllCaps(false);
        b.setPadding(dp(12), dp(6), dp(12), dp(6));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF2E2E33);
        bg.setCornerRadius(dp(16));
        b.setBackground(bg);
        b.setStateListAnimator(null);
        return b;
    }

    private void addHeaderBtn(LinearLayout header, Button b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, dp(36));
        lp.leftMargin = dp(6);
        header.addView(b, lp);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private void hideKeyboard() {
        try {
            InputMethodManager imm = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(urlInput.getWindowToken(), 0);
            urlInput.clearFocus();
        } catch (Exception ignored) {
        }
    }

    private void go() {
        String t = urlInput.getText().toString().trim();
        if (t.isEmpty()) return;
        String u;
        if (t.startsWith("http://") || t.startsWith("https://")) {
            u = t;
        } else if (!t.contains(" ") && t.contains(".")) {
            u = "https://" + t;
        } else {
            try {
                u = "https://www.bing.com/search?q=" + URLEncoder.encode(t, "UTF-8");
            } catch (Exception e) {
                u = "https://cn.bing.com";
            }
        }
        hideKeyboard();
        pickerPanel.setVisibility(View.GONE);
        stopScroll();
        webView.loadUrl(u);
    }

    // ==================== 抓取图片列表 ====================

    public class Bridge {
        @JavascriptInterface
        public void onImages(final String json) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    handleImages(json);
                }
            });
        }
    }

    private String loadAsset(String name) {
        try (InputStream in = getAssets().open(name); ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private void sniff() {
        String url = webView.getUrl();
        if (url == null || url.startsWith("about:")) {
            toast("请先打开一个网页");
            return;
        }
        String js = loadAsset("scan.js");
        if (js.isEmpty()) {
            toast("脚本资源缺失");
            return;
        }
        toast("正在分析页面图片…");
        webView.evaluateJavascript(js, null);
    }

    private void handleImages(String json) {
        try {
            JSONObject obj = new JSONObject(json);
            JSONArray arr = obj.optJSONArray("imgs");
            images.clear();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String u = o.optString("u");
                    if (u == null || u.isEmpty()) continue;
                    images.add(new Img(u, o.optInt("w"), o.optInt("h")));
                }
            }
            if (images.isEmpty()) {
                toast("没有发现可下载的图片，试试先点“自动滚动”加载图片");
                return;
            }
            adapter.notifyDataSetChanged();
            updateHeader();
            pickerPanel.setVisibility(View.VISIBLE);
            grid.setSelection(0);
        } catch (Exception e) {
            toast("解析图片列表失败");
        }
    }

    private void updateHeader() {
        int sel = 0;
        for (Img im : images) if (im.selected) sel++;
        countTv.setText("共 " + images.size() + " 张 · 已选 " + sel);
        downloadBtn.setText("下载 (" + sel + ")");
        selectAllBtn.setText(sel == images.size() ? "取消全选" : "全选");
    }

    private void toggleSelectAll() {
        int sel = 0;
        for (Img im : images) if (im.selected) sel++;
        boolean selectAll = sel < images.size();
        for (Img im : images) im.selected = selectAll;
        adapter.notifyDataSetChanged();
        updateHeader();
    }

    // ==================== 缩略图加载 ====================

    private class ImageAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return images.size();
        }

        @Override
        public Object getItem(int position) {
            return images.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Item holder;
            if (convertView == null) {
                FrameLayout fl = new FrameLayout(MainActivity.this);
                fl.setLayoutParams(new AbsListView.LayoutParams(MATCH, dp(124)));

                ImageView iv = new ImageView(MainActivity.this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setBackgroundColor(0xFF26262A);
                fl.addView(iv, new FrameLayout.LayoutParams(MATCH, MATCH));

                CheckBox cb = new CheckBox(MainActivity.this);
                cb.setClickable(false);
                cb.setFocusable(false);
                FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(30), dp(30));
                clp.gravity = Gravity.TOP | Gravity.END;
                clp.rightMargin = dp(4);
                clp.topMargin = dp(4);
                fl.addView(cb, clp);

                holder = new Item();
                holder.img = iv;
                holder.cb = cb;
                fl.setTag(holder);
                convertView = fl;
            } else {
                holder = (Item) convertView.getTag();
            }

            Img item = images.get(position);
            holder.cb.setChecked(item.selected);
            holder.img.setAlpha(item.selected ? 1f : 0.55f);
            holder.img.setTag(item.url);
            Bitmap bm = thumbCache.get(item.url);
            if (bm != null) {
                holder.img.setImageBitmap(bm);
            } else {
                holder.img.setImageDrawable(null);
                loadThumb(item.url, holder.img);
            }
            return convertView;
        }
    }

    private void loadThumb(final String url, final ImageView iv) {
        pool.submit(new Runnable() {
            @Override
            public void run() {
                final Bitmap bm = fetchThumb(url);
                if (bm != null) {
                    thumbCache.put(url, bm);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (url.equals(iv.getTag())) {
                                iv.setImageBitmap(bm);
                            }
                        }
                    });
                }
            }
        });
    }

    private Bitmap fetchThumb(String url) {
        try {
            byte[] data;
            if (url.startsWith("data:image")) {
                int comma = url.indexOf(',');
                if (comma < 0) return null;
                String meta = url.substring(5, comma);
                if (!meta.contains("base64")) return null;
                data = Base64.decode(url.substring(comma + 1), Base64.DEFAULT);
            } else {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(15000);
                c.setInstanceFollowRedirects(true);
                c.setRequestProperty("User-Agent", ua);
                c.setRequestProperty("Accept", "image/avif,image/webp,image/*,*/*;q=0.8");
                String ref = currentRef;
                if (ref != null && !ref.isEmpty()) c.setRequestProperty("Referer", ref);
                String ck = CookieManager.getInstance().getCookie(url);
                if (ck != null) c.setRequestProperty("Cookie", ck);
                int code = c.getResponseCode();
                if (code / 100 != 2) {
                    c.disconnect();
                    return null;
                }
                try (InputStream in = c.getInputStream(); ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        bo.write(buf, 0, n);
                        if (bo.size() > 8 * 1024 * 1024) break;
                    }
                    data = bo.toByteArray();
                }
                c.disconnect();
            }

            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return null;
            int sample = 1;
            int target = 360;
            while (o.outWidth / sample > target || o.outHeight / sample > target) sample *= 2;
            BitmapFactory.Options o2 = new BitmapFactory.Options();
            o2.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(data, 0, data.length, o2);
        } catch (Throwable t) {
            return null;
        }
    }

    // ==================== 下载 ====================

    private String extFromMime(String mime) {
        if (mime == null) return "";
        String m = mime.toLowerCase(Locale.ROOT);
        if (m.contains("jpeg") || m.contains("jpg")) return ".jpg";
        if (m.contains("png")) return ".png";
        if (m.contains("webp")) return ".webp";
        if (m.contains("gif")) return ".gif";
        if (m.contains("bmp")) return ".bmp";
        if (m.contains("svg")) return ".svg";
        if (m.contains("avif")) return ".avif";
        return "";
    }

    private String mimeFromName(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".bmp")) return "image/bmp";
        if (n.endsWith(".svg")) return "image/svg+xml";
        if (n.endsWith(".avif")) return "image/avif";
        return null;
    }

    private String fileNameFromUrl(String url, String mimeHint) {
        try {
            String path = Uri.parse(url).getLastPathSegment();
            if (path != null) {
                path = URLDecoder.decode(path, "UTF-8");
                path = path.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
                path = path.replaceAll("^\\.+", "");
                if (path.length() > 80) {
                    String ext = extFromMime(mimeHint);
                    if (ext.isEmpty()) ext = ".jpg";
                    path = path.substring(0, 60) + ext;
                }
                if (path.matches("(?i).*\\.(jpe?g|png|webp|gif|bmp|avif|svg)$")) return path;
                String ext = extFromMime(mimeHint);
                if (!ext.isEmpty() && !path.isEmpty() && !path.contains(".")) return path + ext;
            }
        } catch (Exception ignored) {
        }
        String ext = extFromMime(mimeHint);
        if (ext.isEmpty()) ext = ".jpg";
        return "img_" + System.currentTimeMillis() + ext;
    }

    private boolean enqueue(String url, String referer, String cookie, String mimeHint, Set<String> usedNames) {
        try {
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) return false;
            String name = fileNameFromUrl(url, mimeHint);
            if (usedNames.contains(name)) {
                int dot = name.lastIndexOf('.');
                String base = dot > 0 ? name.substring(0, dot) : name;
                String ext = dot > 0 ? name.substring(dot) : "";
                int k = 2;
                while (usedNames.contains(base + "_" + k + ext)) k++;
                name = base + "_" + k + ext;
            }
            usedNames.add(name);

            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.addRequestHeader("User-Agent", ua);
            if (referer != null && !referer.isEmpty()) req.addRequestHeader("Referer", referer);
            if (cookie != null && !cookie.isEmpty()) req.addRequestHeader("Cookie", cookie);
            req.setTitle(name);
            req.setDescription("网页抓图");
            String mime = mimeHint != null && mimeHint.startsWith("image/") ? mimeHint : mimeFromName(name);
            if (mime != null) req.setMimeType(mime);
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setAllowedOverMetered(true);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_PICTURES, "WebImageCatcher/" + name);
            dm.enqueue(req);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean saveDataUrl(String dataUrl, int index) {
        try {
            int comma = dataUrl.indexOf(',');
            if (comma < 0) return false;
            String meta = dataUrl.substring(5, comma);
            String mime = meta.split(";")[0].trim();
            if (mime.isEmpty()) mime = "image/png";
            String data = dataUrl.substring(comma + 1);
            byte[] bytes = meta.contains("base64")
                    ? Base64.decode(data, Base64.DEFAULT)
                    : data.getBytes("UTF-8");
            String ext = extFromMime(mime);
            if (ext.isEmpty()) ext = ".png";
            String name = "img_" + System.currentTimeMillis() + "_" + index + ext;

            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                cv.put(MediaStore.Images.Media.MIME_TYPE, mime);
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/WebImageCatcher");
                cv.put(MediaStore.Images.Media.IS_PENDING, 1);
                ContentResolver cr = getContentResolver();
                Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return false;
                try (OutputStream os = cr.openOutputStream(uri)) {
                    os.write(bytes);
                }
                cv.clear();
                cv.put(MediaStore.Images.Media.IS_PENDING, 0);
                cr.update(uri, cv, null, null);
                return true;
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "WebImageCatcher");
                if (!dir.exists() && !dir.mkdirs()) return false;
                File f = new File(dir, name);
                try (FileOutputStream fo = new FileOutputStream(f)) {
                    fo.write(bytes);
                }
                sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(f)));
                return true;
            }
        } catch (Throwable t) {
            return false;
        }
    }

    private void downloadSelected() {
        List<Img> sel = new ArrayList<>();
        for (Img im : images) if (im.selected) sel.add(im);
        if (sel.isEmpty()) {
            toast("请先勾选要下载的图片");
            return;
        }
        final String ref = webView.getUrl();
        String cookie = ref != null ? CookieManager.getInstance().getCookie(ref) : null;
        Set<String> usedNames = new HashSet<>();
        int enq = 0;
        int saved = 0;
        int idx = 0;
        for (Img im : sel) {
            idx++;
            if (im.url.startsWith("data:image")) {
                if (saveDataUrl(im.url, idx)) saved++;
            } else if (im.url.startsWith("http")) {
                if (enqueue(im.url, ref, cookie, null, usedNames)) enq++;
            }
        }
        toast("已提交 " + enq + " 张下载" + (saved > 0 ? "，直接保存 " + saved + " 张" : "")
                + "，保存位置：相册 / Pictures / WebImageCatcher");
        if (enq + saved > 0) updateHeader();
    }

    // ==================== 自动滚动 ====================

    private void toggleScroll() {
        if (scrolling) {
            stopScroll();
            return;
        }
        String url = webView.getUrl();
        if (url == null || url.startsWith("about:")) {
            toast("请先打开一个网页");
            return;
        }
        scrolling = true;
        scrollTick = 0;
        scrollBtn.setText("停止滚动");
        scrollStep();
    }

    private void scrollStep() {
        if (!scrolling) return;
        if (scrollTick++ > 80) {
            stopScroll();
            toast("已滚动 80 次，先停下");
            return;
        }
        String js = "(function(){var d=document.documentElement;var y=window.scrollY||d.scrollTop;"
                + "var h=Math.max(document.body?document.body.scrollHeight:0,d.scrollHeight);"
                + "window.scrollTo(0,y+window.innerHeight*0.85);"
                + "return (y+window.innerHeight)<(h-4)?'1':'0';})()";
        webView.evaluateJavascript(js, new android.webkit.ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                if (!scrolling) return;
                boolean more = value != null && value.contains("1");
                if (more) {
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            scrollStep();
                        }
                    }, 650);
                } else {
                    stopScroll();
                    toast("已滚动到底部，可以点“抓取本页图片”了");
                }
            }
        });
    }

    private void stopScroll() {
        scrolling = false;
        if (scrollBtn != null) scrollBtn.setText("自动滚动");
    }

    // ==================== 生命周期 ====================

    @Override
    public void onBackPressed() {
        if (pickerPanel.getVisibility() == View.VISIBLE) {
            pickerPanel.setVisibility(View.GONE);
            return;
        }
        if (webView.canGoBack()) {
            webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) webView.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onDestroy() {
        stopScroll();
        pool.shutdownNow();
        if (webView != null) {
            webView.removeJavascriptInterface("AndroidBridge");
            webView.destroy();
        }
        super.onDestroy();
    }
}