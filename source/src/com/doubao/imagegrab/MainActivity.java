package com.doubao.imagegrab;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Base64InputStream;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 主界面：内置浏览器 + 图片选择面板 + 下载任务面板。
 * v1.2.0 起把扫描、缩略图、下载调度、任务存储、更新管理拆到独立类：
 * ImageScanner / ThumbnailLoader / DownloadController / DownloadStore / ImageSaver / UpdateManager。
 */
public class MainActivity extends Activity implements ImageScanner.Listener,
        DownloadController.Listener, UpdateManager.Listener {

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
    private Button downloadTaskBtn;
    private Button updateBtn;

    // 下载任务面板
    private LinearLayout dlPanel;
    private TextView dlSubtitle;
    private ProgressBar dlProgressBar;
    private TextView dlCountTv;
    private TextView dlStatsTv;
    private ListView dlList;
    private TextView dlEmptyTv;
    private Button retryFailedBtn;
    private Button toggleCompletedBtn;
    private Button historyBtn;
    private TaskAdapter taskAdapter;
    private boolean showCompletedOnly = false;
    private DownloadController.BatchSnapshot lastSnapshot;

    private ImageScanner scanner;
    private ThumbnailLoader thumbs;
    private DownloadController controller;
    private UpdateManager updateManager;

    private final List<ImageItem> images = new ArrayList<>();
    private ImageAdapter adapter;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile String currentRef = "";
    private String ua = "";

    private boolean scrolling = false;
    private int scrollTick = 0;
    private boolean updateDialogShowing = false;

    private static class Item {
        ImageView img;
        CheckBox cb;
    }

    private static class TaskHolder {
        TextView icon;
        TextView name;
        TextView info;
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
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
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

        // ---------- 中间区域：WebView + 下载任务面板 + 图片选择面板 ----------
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

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                if (url != null) {
                    urlInput.setText(url);
                    currentRef = url;
                    if (thumbs != null) thumbs.setReferer(url);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (url != null) currentRef = url;
                if (thumbs != null && url != null) thumbs.setReferer(url);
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

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimetype, long contentLength) {
                if (url == null) return;
                if (url.startsWith("blob:")) {
                    toast("这是 blob 链接，请用“抓取图片”来保存");
                    return;
                }
                if (url.startsWith("data:")) {
                    saveDataDirect(url);
                    return;
                }
                if (url.startsWith("http")) {
                    directDownload(url, mimetype);
                }
            }
        });

        buildDownloadPanel(container);
        buildPickerPanel(container);

        root.addView(container, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        // ---------- 底部操作栏：抓取图片 / 自动滚动 / 下载任务 / 检查更新 ----------
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setBackgroundColor(Color.parseColor("#1C1C1E"));
        bottom.setPadding(dp(6), dp(8), dp(6), dp(8));

        Button sniffBtn = mkBottomBtn("抓取图片");
        sniffBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sniff();
            }
        });
        bottom.addView(sniffBtn, bottomLp(0));

        scrollBtn = mkBottomBtn("自动滚动");
        scrollBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleScroll();
            }
        });
        bottom.addView(scrollBtn, bottomLp(dp(5)));

        downloadTaskBtn = mkBottomBtn("下载任务");
        downloadTaskBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showDownloadPanel();
            }
        });
        bottom.addView(downloadTaskBtn, bottomLp(dp(5)));

        updateBtn = mkBottomBtn("检查更新");
        updateBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                updateManager.checkForUpdate(true);
            }
        });
        bottom.addView(updateBtn, bottomLp(0));

        root.addView(bottom, new LinearLayout.LayoutParams(MATCH, WRAP));

        setContentView(root);

        // ---------- 模块初始化 ----------
        thumbs = new ThumbnailLoader(this);
        thumbs.setUserAgent(ua);

        scanner = new ImageScanner(this, webView);
        scanner.setListener(this);

        controller = new DownloadController(this);
        controller.setUserAgent(ua);
        controller.setListener(this);

        updateManager = new UpdateManager(this, ua);
        updateManager.setListener(this);

        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }

        String startUrl = "https://cn.bing.com";
        urlInput.setText(startUrl);
        thumbs.setReferer(startUrl);
        webView.loadUrl(startUrl);

        // 启动后自动静默检查一次更新
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                updateManager.checkForUpdate(false);
            }
        }, 1800);
    }

    // ==================== 界面搭建 ====================

    private void buildPickerPanel(FrameLayout container) {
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
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                ImageItem im = images.get(position);
                im.selected = !im.selected;
                // 仅更新当前格子与计数，不刷新整个网格
                Object tag = view.getTag();
                if (tag instanceof Item) {
                    Item holder = (Item) tag;
                    holder.cb.setChecked(im.selected);
                    holder.img.setAlpha(im.selected ? 1f : 0.55f);
                }
                updateHeader();
            }
        });
        grid.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
                if (scrollState == AbsListView.OnScrollListener.SCROLL_STATE_IDLE) {
                    cancelInvisibleThumbs();
                }
            }

            @Override
            public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
            }
        });

        pickerPanel.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));
        pickerPanel.addView(grid, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        container.addView(pickerPanel, new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    private void buildDownloadPanel(FrameLayout container) {
        dlPanel = new LinearLayout(this);
        dlPanel.setOrientation(LinearLayout.VERTICAL);
        dlPanel.setBackgroundColor(0xF2151517);
        dlPanel.setVisibility(View.GONE);
        dlPanel.setClickable(true);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.parseColor("#1C1C1E"));
        header.setPadding(dp(12), dp(8), dp(8), dp(8));

        TextView title = new TextView(this);
        title.setText("下载任务");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.getPaint().setFakeBoldText(true);
        header.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));

        Button collapseBtn = mkBtn("收起");
        collapseBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlPanel.setVisibility(View.GONE);
            }
        });
        addHeaderBtn(header, collapseBtn);
        dlPanel.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), dp(10), dp(12), dp(4));

        dlSubtitle = new TextView(this);
        dlSubtitle.setTextColor(0xFF8E8E93);
        dlSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        dlSubtitle.setText("暂无下载记录");
        body.addView(dlSubtitle, new LinearLayout.LayoutParams(MATCH, WRAP));

        dlCountTv = new TextView(this);
        dlCountTv.setTextColor(Color.WHITE);
        dlCountTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        dlCountTv.getPaint().setFakeBoldText(true);
        dlCountTv.setText("已保存 0 / 0 张");
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(MATCH, WRAP);
        cLp.topMargin = dp(8);
        body.addView(dlCountTv, cLp);

        dlProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        dlProgressBar.setMax(100);
        dlProgressBar.setProgress(0);
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(MATCH, dp(8));
        pLp.topMargin = dp(6);
        body.addView(dlProgressBar, pLp);

        dlStatsTv = new TextView(this);
        dlStatsTv.setTextColor(0xFFB0B0B5);
        dlStatsTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        dlStatsTv.setText("下载中 0    等待中 0    失败 0");
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(MATCH, WRAP);
        sLp.topMargin = dp(6);
        sLp.bottomMargin = dp(4);
        body.addView(dlStatsTv, sLp);

        dlPanel.addView(body, new LinearLayout.LayoutParams(MATCH, WRAP));

        FrameLayout listWrap = new FrameLayout(this);
        dlList = new ListView(this);
        dlList.setDivider(null);
        dlList.setDividerHeight(0);
        dlList.setBackgroundColor(0xFF151517);
        dlList.setVerticalScrollBarEnabled(false);
        dlList.setClipToPadding(false);
        dlList.setPadding(dp(4), 0, dp(4), 0);
        taskAdapter = new TaskAdapter();
        dlList.setAdapter(taskAdapter);
        listWrap.addView(dlList, new FrameLayout.LayoutParams(MATCH, MATCH));

        dlEmptyTv = new TextView(this);
        dlEmptyTv.setTextColor(0xFF8E8E93);
        dlEmptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        dlEmptyTv.setGravity(Gravity.CENTER);
        dlEmptyTv.setText("还没有下载任务，抓取图片后勾选下载即可");
        listWrap.addView(dlEmptyTv, new FrameLayout.LayoutParams(MATCH, MATCH));
        dlList.setEmptyView(dlEmptyTv);

        dlPanel.addView(listWrap, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setBackgroundColor(Color.parseColor("#1C1C1E"));
        footer.setPadding(dp(6), dp(8), dp(6), dp(8));

        retryFailedBtn = mkFooterBtn("仅重试失败项");
        retryFailedBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                long id = controller.getDisplayBatchId();
                if (id >= 0) controller.retryFailed(id);
            }
        });
        footer.addView(retryFailedBtn, bottomLp(dp(4)));

        toggleCompletedBtn = mkFooterBtn("查看已完成");
        toggleCompletedBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCompletedOnly = !showCompletedOnly;
                toggleCompletedBtn.setText(showCompletedOnly ? "查看全部" : "查看已完成");
                if (lastSnapshot != null) renderDownloadPanel(lastSnapshot);
            }
        });
        footer.addView(toggleCompletedBtn, bottomLp(dp(4)));

        historyBtn = mkFooterBtn("历史批次");
        historyBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showHistoryDialog();
            }
        });
        footer.addView(historyBtn, bottomLp(0));

        dlPanel.addView(footer, new LinearLayout.LayoutParams(MATCH, WRAP));
        container.addView(dlPanel, new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    private LinearLayout.LayoutParams bottomLp(int rightMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        lp.rightMargin = rightMargin;
        return lp;
    }

    private Button mkBottomBtn(String text) {
        Button b = mkBtn(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setPadding(dp(2), dp(6), dp(2), dp(6));
        return b;
    }

    private Button mkFooterBtn(String text) {
        Button b = mkBtn(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setPadding(dp(4), dp(8), dp(4), dp(8));
        return b;
    }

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
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF2A2A2D);
        g.setCornerRadius(dp(8));
        b.setBackground(g);
        b.setStateListAnimator(null);
        return b;
    }

    private void addHeaderBtn(LinearLayout header, Button b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(WRAP, dp(34));
        lp.leftMargin = dp(6);
        header.addView(b, lp);
    }

    private void toast(String msg) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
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
                u = "https://www.bing.com/search?q=" + java.net.URLEncoder.encode(t, "UTF-8");
            } catch (Exception e) {
                u = "https://cn.bing.com";
            }
        }
        hideKeyboard();
        pickerPanel.setVisibility(View.GONE);
        stopScroll();
        webView.loadUrl(u);
    }

    // ==================== 抓取图片 ====================

    private void sniff() {
        if (scanner.isScanning()) {
            toast("正在抓取中，请稍候…");
            return;
        }
        scanner.scan();
    }

    @Override
    public void onScanStart() {
        toast("正在分析页面图片…");
    }

    @Override
    public void onScanResult(List<ImageItem> items) {
        images.clear();
        if (items != null) images.addAll(items);
        if (images.isEmpty()) {
            toast("没有发现可下载的图片，试试先点“自动滚动”加载图片");
            return;
        }
        dlPanel.setVisibility(View.GONE);
        adapter.notifyDataSetChanged();
        updateHeader();
        pickerPanel.setVisibility(View.VISIBLE);
        grid.setSelection(0);
    }

    @Override
    public void onScanError(String message) {
        toast(message);
    }

    private void updateHeader() {
        int sel = 0;
        for (ImageItem im : images) if (im.selected) sel++;
        countTv.setText("共 " + images.size() + " 张 · 已选 " + sel);
        downloadBtn.setText("下载 (" + sel + ")");
        selectAllBtn.setText(sel == images.size() ? "取消全选" : "全选");
    }

    private void toggleSelectAll() {
        int sel = 0;
        for (ImageItem im : images) if (im.selected) sel++;
        boolean selectAll = sel < images.size();
        for (ImageItem im : images) im.selected = selectAll;
        adapter.notifyDataSetChanged();
        updateHeader();
    }

    private void cancelInvisibleThumbs() {
        if (thumbs == null || grid == null) return;
        int first = grid.getFirstVisiblePosition();
        int last = grid.getLastVisiblePosition();
        Set<String> visible = new HashSet<>();
        for (int i = Math.max(0, first); i <= Math.min(images.size() - 1, last); i++) {
            visible.add(images.get(i).url);
        }
        thumbs.cancelExcept(visible);
    }

    // ==================== 图片选择网格 ====================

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

            final ImageItem item = images.get(position);
            holder.cb.setChecked(item.selected);
            holder.img.setAlpha(item.selected ? 1f : 0.55f);
            holder.img.setTag(item.url);
            Bitmap cached = thumbs.peek(item.url);
            if (cached != null && !cached.isRecycled()) {
                holder.img.setImageBitmap(cached);
            } else {
                holder.img.setImageDrawable(null);
                final ImageView iv = holder.img;
                thumbs.load(item.url, new ThumbnailLoader.Callback() {
                    @Override
                    public void onLoaded(String url, Bitmap bitmap) {
                        if (bitmap != null && !bitmap.isRecycled() && url.equals(iv.getTag())) {
                            iv.setImageBitmap(bitmap);
                        }
                    }
                });
            }
            return convertView;
        }
    }

    // ==================== 提交下载 ====================

    private void downloadSelected() {
        List<ImageItem> sel = new ArrayList<>();
        for (ImageItem im : images) if (im.selected) sel.add(im);
        if (sel.isEmpty()) {
            toast("请先勾选要下载的图片");
            return;
        }
        if (controller.isSubmitting()) {
            toast("正在创建下载任务，请稍候…");
            return;
        }
        String ref = webView.getUrl();
        String title = webView.getTitle();
        // 立即显示下载任务面板（实际建任务、提交下载都在后台线程执行）
        showDownloadPanel();
        controller.submitBatch(sel, ref, title);
        toast("已加入下载队列，共 " + sel.size() + " 张");
    }

    private void showDownloadPanel() {
        pickerPanel.setVisibility(View.GONE);
        dlPanel.setVisibility(View.VISIBLE);
        controller.refresh();
    }

    // ==================== DownloadController 回调 ====================

    @Override
    public void onBatchCreated(long batchId) {
        showCompletedOnly = false;
        if (toggleCompletedBtn != null) toggleCompletedBtn.setText("查看已完成");
    }

    @Override
    public void onBatchSnapshot(DownloadController.BatchSnapshot snap) {
        lastSnapshot = snap;
        renderDownloadPanel(snap);
    }

    private void renderDownloadPanel(DownloadController.BatchSnapshot snap) {
        int total = snap.total;
        int success = snap.success;
        int failed = snap.failed;
        int running = snap.running;
        int waiting = snap.waiting;

        if (snap.batchId < 0) {
            dlSubtitle.setText("暂无下载记录");
        } else {
            String time = new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(snap.createdAt));
            String title = snap.title == null ? "" : snap.title.trim();
            if (title.length() > 18) title = title.substring(0, 18) + "…";
            dlSubtitle.setText("批次 #" + snap.batchId + (title.isEmpty() ? "" : " · " + title) + " · " + time);
        }
        dlCountTv.setText("已保存 " + success + " / " + total + " 张");
        dlProgressBar.setProgress(total > 0 ? (success * 100 / total) : 0);
        dlStatsTv.setText("下载中 " + running + "    等待中 " + waiting + "    失败 " + failed);

        // 底部入口提示当前状态
        if (running + waiting > 0) {
            downloadTaskBtn.setText("下载中 " + (running + waiting));
        } else if (failed > 0) {
            downloadTaskBtn.setText("失败 " + failed);
        } else {
            downloadTaskBtn.setText("下载任务");
        }

        retryFailedBtn.setEnabled(failed > 0);
        retryFailedBtn.setAlpha(failed > 0 ? 1f : 0.4f);

        List<DownloadStore.Task> show = new ArrayList<>();
        if (snap.tasks != null) {
            for (DownloadStore.Task t : snap.tasks) {
                if (showCompletedOnly && t.status != DownloadStore.ST_SUCCESS) continue;
                show.add(t);
            }
        }
        dlEmptyTv.setText(showCompletedOnly ? "还没有已完成的任务" : "还没有下载任务，抓取图片后勾选下载即可");
        taskAdapter.setTasks(show);
        taskAdapter.notifyDataSetChanged();
    }

    @Override
    public void onMessage(String message) {
        toast(message);
    }

    private void showHistoryDialog() {
        controller.requestHistory(new DownloadController.HistoryCallback() {
            @Override
            public void onHistory(final List<DownloadStore.Batch> batches) {
                if (batches == null || batches.isEmpty()) {
                    toast("暂无历史批次");
                    return;
                }
                final String[] labels = new String[batches.size()];
                SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
                for (int i = 0; i < batches.size(); i++) {
                    DownloadStore.Batch b = batches.get(i);
                    String title = b.title == null ? "" : b.title.trim();
                    if (title.length() > 14) title = title.substring(0, 14) + "…";
                    labels[i] = "#" + b.id + " · " + fmt.format(new Date(b.createdAt)) + " · 成功 " + b.success + "/" + b.total
                            + (title.isEmpty() ? "" : " · " + title);
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("历史批次")
                        .setItems(labels, new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                showCompletedOnly = false;
                                toggleCompletedBtn.setText("查看已完成");
                                dlPanel.setVisibility(View.VISIBLE);
                                pickerPanel.setVisibility(View.GONE);
                                controller.showBatch(batches.get(which).id);
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
    }

    // ==================== 下载列表适配器 ====================

    private class TaskAdapter extends BaseAdapter {
        private List<DownloadStore.Task> data = new ArrayList<>();

        void setTasks(List<DownloadStore.Task> list) {
            data = list == null ? new ArrayList<DownloadStore.Task>() : list;
        }

        @Override
        public int getCount() {
            return data.size();
        }

        @Override
        public Object getItem(int position) {
            return data.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            TaskHolder h;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(9), dp(10), dp(9));

                TextView icon = new TextView(MainActivity.this);
                icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                icon.setWidth(dp(24));
                icon.setGravity(Gravity.CENTER);
                row.addView(icon);

                TextView name = new TextView(MainActivity.this);
                name.setTextColor(Color.WHITE);
                name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                name.setSingleLine(true);
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
                nlp.leftMargin = dp(6);
                row.addView(name, nlp);

                TextView info = new TextView(MainActivity.this);
                info.setTextColor(0xFF9A9AA0);
                info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                info.setSingleLine(true);
                info.setGravity(Gravity.END);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(WRAP, WRAP);
                ilp.leftMargin = dp(8);
                row.addView(info, ilp);

                h = new TaskHolder();
                h.icon = icon;
                h.name = name;
                h.info = info;
                row.setTag(h);
                convertView = row;
            } else {
                h = (TaskHolder) convertView.getTag();
            }

            DownloadStore.Task t = data.get(position);
            h.name.setText(t.name);
            if (t.status == DownloadStore.ST_SUCCESS) {
                h.icon.setText("✓");
                h.icon.setTextColor(0xFF4CD964);
                h.name.setTextColor(Color.WHITE);
                long size = t.totalBytes > 0 ? t.totalBytes : t.doneBytes;
                h.info.setText(Util.humanSize(size));
                h.info.setTextColor(0xFF9A9AA0);
            } else if (t.status == DownloadStore.ST_FAILED) {
                h.icon.setText("×");
                h.icon.setTextColor(0xFFFF5A5F);
                h.name.setTextColor(0xFFFF8A8D);
                h.info.setText(t.error == null || t.error.isEmpty() ? "失败" : t.error);
                h.info.setTextColor(0xFFFF8A8D);
            } else if (t.status == DownloadStore.ST_RUNNING) {
                h.icon.setText("↓");
                h.icon.setTextColor(0xFF64D2FF);
                h.name.setTextColor(Color.WHITE);
                if (t.totalBytes > 0) {
                    h.info.setText(Util.humanSize(t.doneBytes) + " / " + Util.humanSize(t.totalBytes));
                } else {
                    h.info.setText(Util.humanSize(t.doneBytes));
                }
                h.info.setTextColor(0xFF9A9AA0);
            } else {
                h.icon.setText("…");
                h.icon.setTextColor(0xFF8E8E93);
                h.name.setTextColor(0xFFB0B0B5);
                h.info.setText(t.error == null || t.error.isEmpty() ? "等待中" : t.error);
                h.info.setTextColor(0xFF9A9AA0);
            }
            return convertView;
        }
    }

    // ==================== UpdateManager 回调 ====================

    @Override
    public void onChecking(boolean manual) {
        if (manual && updateBtn != null) updateBtn.setText("检查中…");
    }

    @Override
    public void onCheckFinished(boolean manual) {
        if (updateBtn != null) updateBtn.setText("检查更新");
    }

    @Override
    public void onUpdateFound(final UpdateManager.UpdateInfo info) {
        if (updateBtn != null) updateBtn.setText("有新版 v" + info.versionName);
        if (isFinishing() || updateDialogShowing) return;
        updateDialogShowing = true;
        String notes = info.notes == null ? "" : info.notes.trim();
        if (notes.isEmpty()) notes = "修复问题并改进体验";
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("发现新版本 v" + info.versionName);
        b.setMessage("当前版本 v" + updateManager.getCurrentVersionName() + "\n\n更新内容：\n" + notes);
        b.setPositiveButton("立即更新", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                updateManager.startUpdateDownload(info);
            }
        });
        b.setNegativeButton("稍后", null);
        b.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                updateDialogShowing = false;
            }
        });
        b.show();
    }

    @Override
    public void onUpToDate(String currentVersionName) {
        toast("已是最新版本 v" + currentVersionName);
    }

    @Override
    public void onCheckFailed() {
        toast("检查更新失败，请检查网络后重试");
    }

    // ==================== 网页内直接下载 ====================

    private void directDownload(String url, String mimeHint) {
        try {
            DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) return;
            String name = Util.uniqueName(Util.fileNameFromUrl(url, mimeHint, System.currentTimeMillis()), new HashSet<String>());
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            req.addRequestHeader("User-Agent", ua);
            if (currentRef != null && !currentRef.isEmpty()) req.addRequestHeader("Referer", currentRef);
            String ck = CookieManager.getInstance().getCookie(url);
            if (ck != null && !ck.isEmpty()) req.addRequestHeader("Cookie", ck);
            req.setTitle(name);
            req.setDescription("网页抓图");
            String mime = mimeHint != null && mimeHint.startsWith("image/") ? mimeHint : Util.mimeFromName(name);
            if (mime != null) req.setMimeType(mime);
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_PICTURES, "WebImageCatcher/" + name);
            dm.enqueue(req);
            toast("已开始下载，保存到 相册/Pictures/WebImageCatcher");
        } catch (Exception e) {
            toast("下载失败");
        }
    }

    private void saveDataDirect(final String dataUrl) {
        toast("正在保存…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                final boolean ok;
                boolean saved = false;
                try {
                    int comma = dataUrl.indexOf(',');
                    if (comma < 0) throw new Exception("bad data url");
                    String meta = dataUrl.substring(5, comma);
                    String mime = meta.split(";")[0].trim();
                    if (mime.isEmpty()) mime = "image/png";
                    String ext = Util.extFromMime(mime);
                    if (ext.isEmpty()) ext = ".png";
                    String name = "img_" + System.currentTimeMillis() + ext;
                    byte[] raw = dataUrl.substring(comma + 1).getBytes("UTF-8");
                    try (InputStream in = new Base64InputStream(new ByteArrayInputStream(raw), Base64.DEFAULT)) {
                        ImageSaver.saveStream(MainActivity.this, in, name, mime, -1, null);
                    }
                    saved = true;
                } catch (Throwable ignored) {
                }
                ok = saved;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        toast(ok ? "已保存到 相册/Pictures/WebImageCatcher" : "保存失败");
                    }
                });
            }
        }, "data-save").start();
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
                    toast("已滚动到底部，可以点“抓取图片”了");
                }
            }
        });
    }

    private void stopScroll() {
        scrolling = false;
        if (scrollBtn != null) scrollBtn.setText("自动滚动");
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 1) {
            boolean granted = grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (!granted) {
                toast("未授予存储权限，图片无法保存到相册；请授权后点“仅重试失败项”");
            }
        }
    }

    // ==================== 生命周期 ====================

    @Override
    public void onBackPressed() {
        if (pickerPanel.getVisibility() == View.VISIBLE) {
            pickerPanel.setVisibility(View.GONE);
            return;
        }
        if (dlPanel.getVisibility() == View.VISIBLE) {
            dlPanel.setVisibility(View.GONE);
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
        if (updateManager != null) updateManager.resumePendingInstall();
        if (controller != null) controller.attach();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (controller != null) controller.detach();
        if (webView != null) webView.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onDestroy() {
        stopScroll();
        if (scanner != null) scanner.cancel();
        if (thumbs != null) thumbs.shutdown();
        if (controller != null) controller.shutdown();
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }
}