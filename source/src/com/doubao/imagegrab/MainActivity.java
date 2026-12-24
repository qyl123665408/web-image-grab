package com.doubao.imagegrab;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Base64;
import android.util.Base64InputStream;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JsResult;
import android.webkit.ValueCallback;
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
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 主界面（v1.11.0）：内置浏览器（浏览记录/书签收藏/账号登录助手）+ 悬浮收图（跨浏览器剪贴板收图夹）+ 图片选择/首尾连选/按宽度分组 + 下载任务面板 + 软件内压缩包面板
 * （顶部「多选 / 导入漫藏 / 追加章节 / 定位导入 / 导入相册」五个入口，默认单选；导入漫藏保持 V1 单话导入/新建/插入；
 * 追加章节调用漫藏 V2 批量追加接口，支持单章或按勾选顺序批量追加到已有作品末尾；v1.10.0 起优先走 SELECT_BOOK 总选书模式；
 * 定位导入调用漫藏 V3 一键定位导入接口，v1.13.0 起在 3.51+ 使用 SELECT_BOOK 总选书，按包名话号找空位插入）。
 * 模块：ImageScanner / ThumbnailLoader / WidthGroupController / SelectionManager / FileNameGenerator /
 * DownloadController（相册下载 + 重试恢复）/ ZipExportController + ZipWriter（ZIP 打包：默认存软件内，可选系统另存）/
 * DownloadStore（SQLite 持久化）/ BrowserStore（浏览记录与书签）/ CollectStore（收图夹）/ FloatingBallService /
 * CollectActivity / ClipboardImageParser / ImageUrlValidator / ImageSaver / UpdateManager / MancangV1 / MancangV2 / ArchiveBatchUtil /
 * VaultStore / VaultCrypto / VaultActivity / SiteAdapters / LoginAssistantController（账号管家与登录助手）。
 */
public class MainActivity extends Activity implements ImageScanner.Listener,
        DownloadController.Listener, UpdateManager.Listener, LoginAssistantController.Listener {

    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    private static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private static final int REQ_ZIP = 1001;
    private static final int REQ_ARCHIVE_SAVE = 1002;
    private static final int REQ_MANCANG_IMPORT = 1003;
    private static final int REQ_MANCANG_APPEND = 1005;
    private static final int REQ_MANCANG_V3 = 1006;
    private static final int REQ_ARCHIVE_TREE = 1004;
    private static final int ARCHIVE_ACTION_NONE = 0;
    private static final int ARCHIVE_ACTION_MANCANG = 1;
    private static final int ARCHIVE_ACTION_SAVE = 2;
    private static final int ARCHIVE_ACTION_MANCANG_V2 = 3;
    private static final int ARCHIVE_ACTION_MANCANG_V3 = 4;
    private static final int MANCANG_KIND_NONE = 0;
    private static final int MANCANG_KIND_V1 = 1;
    private static final int MANCANG_KIND_V2 = 2;
    private static final int MANCANG_KIND_V3 = 3;
    private static final String STATE_MANCANG_REQ = "mancang.pending.requestId";
    private static final String STATE_MANCANG_NAME = "mancang.pending.archiveName";
    private static final String STATE_MANCANG_KIND = "mancang.pending.kind";
    private static final String SEL_PREFS = "wig_selection";
    private static final String COLLECT_UI_PREFS = "wig_collect_ui";
    private static final String COLLECT_UI_SELECTION = "selection";
    public static final String EXTRA_OPEN_COLLECT = "com.doubao.imagegrab.extra.OPEN_COLLECT";
    private static final int REQ_NOTIFY_PERM = 1010;
    private static final int REQ_OVERLAY_PERM = 1011;

    private WebView webView;
    private EditText urlInput;
    private ProgressBar progressBar;

    // 图片选择面板
    private LinearLayout pickerPanel;
    private GridView grid;
    private TextView countTv;
    private TextView selectedTv;
    private FlowLayout mainTools;
    private FlowLayout groupTools;
    private Button sortBtn;
    private Button selectAllBtn;
    private Button invertBtn;
    private Button rangeSelectBtn;
    private Button widthGroupBtn;
    private Button filterBtn;
    private Button reorderBtn;
    private Button saveAlbumBtn;
    private Button saveZipBtn;
    private Button backGroupBtn;
    private Button groupSelectAllBtn;
    private Button groupRangeBtn;
    private LinearLayout selectionHintBar;
    private TextView selectionHintTv;
    private Button selectionHintActionBtn;
    private TextView groupInfoTv;
    private TextView pickerStatusTv;

    // 首尾连选状态（只属于当前选图面板，关闭/换序/重新抓取时清除）
    private boolean rangeSelecting = false;
    private ImageItem rangeStart = null;

    // 按宽度分组面板（v1.6.0）
    private LinearLayout widthPanel;
    private TextView widthTitleTv;
    private TextView widthStatsTv;
    private TextView widthProgressTv;
    private ListView widthList;
    private TextView widthEmptyTv;
    private TextView widthGlobalSelTv;
    private Button widthUndoBtn;
    private WidthGroupAdapter widthAdapter;
    private final List<WidthGroupController.Group> widthGroups = new ArrayList<>();
    private WidthGroupController widthController;

    // 宽度组内视图：快照列表在进入时固定，返回分组面板后再合并新识别结果
    private boolean inGroupView = false;
    private boolean activeGroupUnknown = false;
    private int activeGroupWidth = 0;
    private List<ImageItem> groupViewItems = new ArrayList<>();

    // 下载任务面板
    private LinearLayout dlPanel;
    private LinearLayout dlOngoingBox;
    private TextView dlSubtitle;
    private ProgressBar dlProgressBar;
    private TextView dlCountTv;
    private TextView dlStatsTv;
    private ListView dlList;
    private TextView dlEmptyTv;
    private Button retryFailedBtn;
    private Button zipCancelBtn;
    private Button toggleCompletedBtn;
    private Button historyBtn;
    private TaskAdapter taskAdapter;
    private boolean showCompletedOnly = false;
    private DownloadController.BatchSnapshot lastSnapshot;

    private ImageScanner scanner;
    private ThumbnailLoader thumbs;
    private DownloadController controller;
    private UpdateManager updateManager;
    private BrowserStore browserStore;

    // 内置浏览器：历史记录与书签面板
    private LinearLayout bookmarksPanel;
    private LinearLayout historyPanel;
    private TextView bookmarksTitleTv;
    private TextView historyTitleTv;
    private ListView bookmarksList;
    private ListView historyList;
    private TextView bookmarksEmptyTv;
    private TextView historyEmptyTv;
    private BrowserEntryAdapter bookmarksAdapter;
    private BrowserEntryAdapter historyAdapter;
    private boolean historyListBusy = false;
    private boolean bookmarkListBusy = false;
    private boolean historyReloadPending = false;
    private boolean bookmarkReloadPending = false;
    private Button bookmarkToggleBtn;
    private Button browserBookmarksBtn;
    private Button browserHistoryBtn;
    private Button browserCollectBtn;
    private Button browserAccountBtn;

    // 账号管家与浏览器「账号」插件（v1.11.0；v1.11.1 起不再要求系统锁屏验证）
    private VaultStore vaultStore;
    private LoginAssistantController loginAssistant;
    private LinearLayout loginPanel;
    private TextView loginPanelHostTv;
    private TextView loginPanelStateTv;
    private TextView loginPanelHintTv;
    private LinearLayout loginAccountList;
    private Button loginCollectBtn;
    private LinearLayout loginStatusBar;
    private TextView loginStatusTv;
    private Button loginStatusActionBtn;
    private String loginPanelHost = "";

    // 悬浮收图面板与收图选择页（v1.10.0）
    private LinearLayout collectPanel;
    private TextView collectCountTv;
    private TextView collectRecentTv;
    private Button collectToggleBtn;
    private Button collectOpenBtn;
    private Button collectClearBtn;
    private CollectStore collectStore;
    private boolean pickerCollectMode = false;
    private boolean awaitingOverlayGrant = false;

    // 软件内压缩包面板（v1.5.0；v1.7.0 增加导入漫藏；v1.8.0 顶部三个入口：多选 / 导入漫藏 / 导入相册，默认单选）
    private LinearLayout archivePanel;
    private TextView archiveTitleTv;
    private ListView archiveList;
    private TextView archiveEmptyTv;
    private ArchiveAdapter archiveAdapter;
    private LinearLayout archiveActionBar;
    private Button archiveMultiToggleBtn;
    private Button archiveImportMancangBtn;
    private Button archiveAppendMancangBtn;
    private Button archiveOneClickMancangBtn;
    private Button archiveImportAlbumBtn;
    private LinearLayout archiveSelectBar;
    private TextView archiveSelectInfoTv;
    private LinearLayout archiveSelectFooter;
    private TextView archiveSelectCountTv;
    private Button archiveSelectConfirmBtn;
    private boolean archiveMultiEnabled = false;
    private boolean archiveListBusy = false;
    private boolean archiveReloadPending = false;
    private String lastArchiveSnapKey = "";
    private boolean archiveSelecting = false;
    private boolean archiveSelectionMulti = false;
    private int archiveActionMode = ARCHIVE_ACTION_NONE;
    private final LinkedHashSet<Long> archiveSelectedIds = new LinkedHashSet<>();
    private File pendingArchiveSaveFile;
    private List<File> pendingArchiveTreeFiles;
    private String pendingMancangRequestId;
    private String pendingMancangArchiveName;
    private int pendingMancangKind = MANCANG_KIND_NONE;

    private final SelectionManager selection = new SelectionManager();
    private List<ImageItem> viewItems = new ArrayList<>();
    private ImageAdapter adapter;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private volatile String currentRef = "";
    private String pageTitle = "";
    private String currentTitle = "";
    private String ua = "";

    private boolean scrolling = false;
    private int scrollTick = 0;
    private boolean updateDialogShowing = false;

    // ZIP 决策弹窗去重
    private long zipDlgBatch = -1;
    private int zipDlgState = -1;
    private boolean zipDlgShown = false;

    // 等待系统文件选择器返回的 ZIP 导出请求
    private List<ImageItem> pendingZipItems;
    private String pendingZipBase;
    private int pendingZipStart;
    private String pendingZipRef;
    private String pendingZipTitle;

    private static class Item {
        ImageView img;
        CheckBox cb;
        TextView badge;
        TextView dimTv;
        View startBorder;
        TextView startLabel;
    }

    private static class TaskHolder {
        TextView icon;
        TextView name;
        TextView info;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            pendingMancangRequestId = savedInstanceState.getString(STATE_MANCANG_REQ);
            pendingMancangArchiveName = savedInstanceState.getString(STATE_MANCANG_NAME);
            pendingMancangKind = savedInstanceState.getInt(STATE_MANCANG_KIND, MANCANG_KIND_NONE);
        }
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

        // ---------- 浏览器工具栏：收藏本页 / 书签 / 浏览记录 / 悬浮收图 / 账号（v1.11.0 五键紧凑布局） ----------
        LinearLayout browserNav = new LinearLayout(this);
        browserNav.setOrientation(LinearLayout.HORIZONTAL);
        browserNav.setGravity(Gravity.CENTER_VERTICAL);
        browserNav.setBackgroundColor(Color.parseColor("#1C1C1E"));
        browserNav.setPadding(dp(6), dp(2), dp(6), dp(6));

        bookmarkToggleBtn = mkBtn("☆ 收藏本页");
        bookmarkToggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        bookmarkToggleBtn.setPadding(dp(1), dp(4), dp(1), dp(4));
        bookmarkToggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleBookmarkCurrentPage();
            }
        });
        LinearLayout.LayoutParams toggleLp = new LinearLayout.LayoutParams(0, dp(34), 1.3f);
        toggleLp.rightMargin = dp(4);
        browserNav.addView(bookmarkToggleBtn, toggleLp);

        browserBookmarksBtn = mkBtn("书签");
        browserBookmarksBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        browserBookmarksBtn.setPadding(dp(1), dp(4), dp(1), dp(4));
        browserBookmarksBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showBookmarksPanel();
            }
        });
        LinearLayout.LayoutParams bmLp = new LinearLayout.LayoutParams(0, dp(34), 0.9f);
        bmLp.rightMargin = dp(4);
        browserNav.addView(browserBookmarksBtn, bmLp);

        browserHistoryBtn = mkBtn("浏览记录");
        browserHistoryBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        browserHistoryBtn.setPadding(dp(1), dp(4), dp(1), dp(4));
        browserHistoryBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showHistoryPanel();
            }
        });
        LinearLayout.LayoutParams hiLp = new LinearLayout.LayoutParams(0, dp(34), 0.9f);
        hiLp.rightMargin = dp(4);
        browserNav.addView(browserHistoryBtn, hiLp);

        browserCollectBtn = mkBtn("悬浮收图");
        browserCollectBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        browserCollectBtn.setPadding(dp(1), dp(4), dp(1), dp(4));
        browserCollectBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCollectPanel();
            }
        });
        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, dp(34), 1.05f);
        colLp.rightMargin = dp(4);
        browserNav.addView(browserCollectBtn, colLp);

        browserAccountBtn = mkBtn("账号");
        browserAccountBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        browserAccountBtn.setPadding(dp(1), dp(4), dp(1), dp(4));
        browserAccountBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onAccountToolbarClick();
            }
        });
        LinearLayout.LayoutParams accLp = new LinearLayout.LayoutParams(0, dp(34), 0.72f);
        browserNav.addView(browserAccountBtn, accLp);
        root.addView(browserNav, new LinearLayout.LayoutParams(MATCH, WRAP));

        // ---------- 账号切换状态条（页面顶部，带取消/关闭） ----------
        loginStatusBar = new LinearLayout(this);
        loginStatusBar.setOrientation(LinearLayout.HORIZONTAL);
        loginStatusBar.setGravity(Gravity.CENTER_VERTICAL);
        loginStatusBar.setBackgroundColor(0xFF161B22);
        loginStatusBar.setPadding(dp(10), dp(5), dp(6), dp(5));
        loginStatusBar.setVisibility(View.GONE);
        loginStatusTv = new TextView(this);
        loginStatusTv.setTextColor(0xFFEAEAEA);
        loginStatusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        loginStatusTv.setLineSpacing(0, 1.1f);
        loginStatusBar.addView(loginStatusTv, new LinearLayout.LayoutParams(0, WRAP, 1f));
        loginStatusActionBtn = mkBtn("取消");
        loginStatusActionBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        loginStatusActionBtn.setPadding(dp(6), 0, dp(6), 0);
        loginStatusActionBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (loginAssistant != null && loginAssistant.isRunning()) {
                    loginAssistant.cancel();
                } else {
                    loginStatusBar.setVisibility(View.GONE);
                }
            }
        });
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(WRAP, dp(28));
        actLp.leftMargin = dp(6);
        loginStatusBar.addView(loginStatusActionBtn, actLp);
        root.addView(loginStatusBar, new LinearLayout.LayoutParams(MATCH, WRAP));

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
                    currentTitle = "";
                    if (thumbs != null) thumbs.setReferer(url);
                    updateBookmarkUi();
                }
                if (loginAssistant != null) loginAssistant.onPageStarted(url);
                if (loginPanel != null && loginPanel.getVisibility() == View.VISIBLE
                        && loginAssistant != null && !loginAssistant.isRunning()) {
                    String newHost = VaultStore.hostFromWebUrl(url);
                    if (newHost == null || !newHost.equals(loginPanelHost)) {
                        loginPanelHost = newHost == null ? "" : newHost;
                    }
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (loginPanel != null && loginPanel.getVisibility() == View.VISIBLE) refreshLoginPanelUi();
                        }
                    }, 250);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (url != null) {
                    currentRef = url;
                    String wt = view.getTitle();
                    if (wt != null && !wt.trim().isEmpty()) {
                        currentTitle = wt.trim();
                        pageTitle = currentTitle;
                    }
                    if (thumbs != null) thumbs.setReferer(url);
                    recordBrowserVisit(url);
                    updateBookmarkUi();
                }
                if (loginAssistant != null) loginAssistant.onPageFinished(url);
                if (loginPanel != null && loginPanel.getVisibility() == View.VISIBLE
                        && loginAssistant != null && !loginAssistant.isRunning()) {
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (loginPanel != null && loginPanel.getVisibility() == View.VISIBLE) refreshLoginPanelUi();
                        }
                    }, 250);
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsConfirm(WebView view, String url, String message, JsResult result) {
                if (loginAssistant != null && loginAssistant.onJsConfirm(message)) {
                    result.confirm();
                    return true;
                }
                return super.onJsConfirm(view, url, message, result);
            }
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress >= 100) {
                    progressBar.setVisibility(View.GONE);
                } else {
                    progressBar.setVisibility(View.VISIBLE);
                    progressBar.setProgress(newProgress);
                }
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                super.onReceivedTitle(view, title);
                if (title == null) return;
                String t = title.trim();
                if (t.isEmpty()) return;
                currentTitle = t;
                pageTitle = t;
                if (browserStore != null && BrowserStore.isWebUrl(currentRef)) {
                    browserStore.updateTitle(currentRef, t);
                }
                if (historyPanel != null && historyPanel.getVisibility() == View.VISIBLE) reloadHistory();
                if (bookmarksPanel != null && bookmarksPanel.getVisibility() == View.VISIBLE) reloadBookmarks();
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
        buildBrowserPanels(container);
        buildLoginPanel(container);
        buildArchivePanel(container);
        buildCollectPanel(container);
        buildWidthPanel(container);

        root.addView(container, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        // ---------- 底部操作栏：抓取图片 / 自动滚动 / 下载任务 / 压缩包 / 检查更新 ----------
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
        bottom.addView(sniffBtn, bottomLp(dp(4)));

        Button scrollBtn = mkBottomBtn("自动滚动");
        scrollBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleScroll();
            }
        });
        bottom.addView(scrollBtn, bottomLp(dp(4)));

        Button downloadTaskBtn = mkBottomBtn("下载任务");
        downloadTaskBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showDownloadPanel();
            }
        });
        bottom.addView(downloadTaskBtn, bottomLp(dp(4)));

        Button archiveBtn = mkBottomBtn("压缩包");
        archiveBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showArchivePanel();
            }
        });
        bottom.addView(archiveBtn, bottomLp(dp(4)));

        Button updateBtn = mkBottomBtn("检查更新");
        updateBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                updateManager.checkForUpdate(true);
            }
        });
        bottom.addView(updateBtn, bottomLp(0));

        root.addView(bottom, new LinearLayout.LayoutParams(MATCH, WRAP));

        setContentView(root);

        // 底部按钮需要被回调更新文字，查找引用改为保存字段
        this.scrollBtn = scrollBtn;
        this.downloadTaskBtn = downloadTaskBtn;
        this.updateBtn = updateBtn;

        // ---------- 模块初始化 ----------
        thumbs = new ThumbnailLoader(this);
        thumbs.setUserAgent(ua);
        widthController = new WidthGroupController(thumbs);
        widthController.setListener(new WidthGroupController.Listener() {
            @Override
            public void onWidthGroupsChanged() {
                if (isFinishing()) return;
                if (widthPanel != null && widthPanel.getVisibility() == View.VISIBLE) {
                    refreshWidthPanel();
                } else {
                    updatePickerProgressStatus();
                }
            }
        });

        scanner = new ImageScanner(this, webView);
        scanner.setListener(this);

        controller = new DownloadController(this);
        controller.setUserAgent(ua);
        controller.setListener(this);

        updateManager = new UpdateManager(this, ua);
        updateManager.setListener(this);

        browserStore = new BrowserStore(this);
        collectStore = new CollectStore(this);
        vaultStore = new VaultStore(this);
        loginAssistant = new LoginAssistantController(this, webView, vaultStore);
        loginAssistant.setListener(this);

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

        // v1.9.0 起「导入漫藏 / 追加章节」都走显式组件，不需要读取应用列表授权或自动续开。
        // v1.10.0：从悬浮收图通知/收图面板打开时，直接进入收图夹选择页；并同步悬浮窗期望状态。
        if (getIntent() != null && getIntent().getBooleanExtra(EXTRA_OPEN_COLLECT, false)) {
            getIntent().removeExtra(EXTRA_OPEN_COLLECT);
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    openCollectPicker();
                }
            });
        }
    }

    private Button scrollBtn;
    private Button downloadTaskBtn;
    private Button updateBtn;

    // ==================== 界面搭建 ====================

    private void buildPickerPanel(FrameLayout container) {
        pickerPanel = new LinearLayout(this);
        pickerPanel.setOrientation(LinearLayout.VERTICAL);
        pickerPanel.setBackgroundColor(0xF2151517);
        pickerPanel.setVisibility(View.GONE);
        pickerPanel.setClickable(true);

        // 第 1 行：共 N 张 / 已选择 M 张 / 关闭
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.parseColor("#1C1C1E"));
        header.setPadding(dp(12), dp(8), dp(8), dp(4));

        countTv = new TextView(this);
        countTv.setTextColor(Color.WHITE);
        countTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        countTv.setText("共 0 张");
        header.addView(countTv, new LinearLayout.LayoutParams(0, WRAP, 1f));

        selectedTv = new TextView(this);
        selectedTv.setTextColor(0xFF64D2FF);
        selectedTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        selectedTv.setText("已选择 0 张");
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(WRAP, WRAP);
        stLp.rightMargin = dp(8);
        header.addView(selectedTv, stLp);

        Button closeBtn = mkBtn("关闭");
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closePicker();
            }
        });
        addHeaderBtn(header, closeBtn);

        // 第 2 行：[排序▼] [全选] [反选] [首尾连选] [按宽度] [筛选▼]（窄屏自动换行）
        mainTools = new FlowLayout(this);
        mainTools.setSpacing(0, dp(3));
        mainTools.setBackgroundColor(Color.parseColor("#1C1C1E"));
        mainTools.setPadding(dp(8), dp(4), dp(8), dp(6));

        sortBtn = mkBtn("网页顺序 ▼");
        sortBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSortMenu();
            }
        });
        addToolBtn(mainTools, sortBtn, dp(4));

        selectAllBtn = mkBtn("全选");
        selectAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSelectAll();
            }
        });
        addToolBtn(mainTools, selectAllBtn, dp(4));

        invertBtn = mkBtn("反选");
        invertBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clearRangeInteraction();
                selection.invert();
                afterSelectionChanged();
                toast("已反选，当前已选 " + selection.selectedCount() + " 张");
            }
        });
        addToolBtn(mainTools, invertBtn, dp(4));

        rangeSelectBtn = mkBtn("首尾连选");
        rangeSelectBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onRangeSelectButton();
            }
        });
        addToolBtn(mainTools, rangeSelectBtn, dp(4));

        widthGroupBtn = mkBtn("按宽度");
        widthGroupBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openWidthPanel();
            }
        });
        addToolBtn(mainTools, widthGroupBtn, dp(4));

        filterBtn = mkBtn("筛选 ▼");
        filterBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showFilterMenu();
            }
        });
        addToolBtn(mainTools, filterBtn, 0);

        // 宽度组内工具区：只保留返回分组 / 全选本组(取消本组) / 首尾连选
        groupTools = new FlowLayout(this);
        groupTools.setSpacing(0, dp(3));
        groupTools.setBackgroundColor(Color.parseColor("#1C1C1E"));
        groupTools.setPadding(dp(8), dp(4), dp(8), dp(6));
        groupTools.setVisibility(View.GONE);

        backGroupBtn = mkBtn("返回分组");
        backGroupBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                returnToWidthPanel();
            }
        });
        addToolBtn(groupTools, backGroupBtn, dp(4));

        groupSelectAllBtn = mkBtn("全选本组");
        groupSelectAllBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onGroupSelectAllClicked();
            }
        });
        addToolBtn(groupTools, groupSelectAllBtn, dp(4));

        groupRangeBtn = mkBtn("首尾连选");
        groupRangeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onRangeSelectButton();
            }
        });
        addToolBtn(groupTools, groupRangeBtn, 0);

        // 连选/操作提示条（请点第一张、起点提示、本段结果 + 撤销/取消）
        selectionHintBar = new LinearLayout(this);
        selectionHintBar.setOrientation(LinearLayout.HORIZONTAL);
        selectionHintBar.setGravity(Gravity.CENTER_VERTICAL);
        selectionHintBar.setBackgroundColor(0xFF232326);
        selectionHintBar.setPadding(dp(12), dp(4), dp(8), dp(4));
        selectionHintBar.setVisibility(View.GONE);

        selectionHintTv = new TextView(this);
        selectionHintTv.setTextColor(Color.WHITE);
        selectionHintTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        selectionHintTv.setLineSpacing(0, 1.1f);
        selectionHintBar.addView(selectionHintTv, new LinearLayout.LayoutParams(0, WRAP, 1f));

        selectionHintActionBtn = mkBtn("取消");
        selectionHintActionBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        selectionHintActionBtn.setPadding(dp(10), dp(3), dp(10), dp(3));
        LinearLayout.LayoutParams hlpHint = new LinearLayout.LayoutParams(WRAP, dp(32));
        hlpHint.leftMargin = dp(8);
        selectionHintBar.addView(selectionHintActionBtn, hlpHint);

        groupInfoTv = new TextView(this);
        groupInfoTv.setTextColor(0xFF64D2FF);
        groupInfoTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        groupInfoTv.setBackgroundColor(0xFF18181A);
        groupInfoTv.setPadding(dp(12), dp(4), dp(12), dp(4));
        groupInfoTv.setVisibility(View.GONE);

        pickerStatusTv = new TextView(this);
        pickerStatusTv.setTextColor(0xFFFFD60A);
        pickerStatusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        pickerStatusTv.setBackgroundColor(0xFF18181A);
        pickerStatusTv.setPadding(dp(12), dp(4), dp(12), dp(4));
        pickerStatusTv.setVisibility(View.GONE);

        // 图片网格：3 列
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
                if (position < 0 || position >= viewItems.size()) return;
                ImageItem im = viewItems.get(position);
                if (rangeSelecting) {
                    handleRangePick(position, im);
                    return;
                }
                if (selectionHintBar != null && selectionHintBar.getVisibility() == View.VISIBLE) {
                    hideSelectionHint();
                }
                selection.toggle(im);
                saveSelectionState();
                if (inGroupView) {
                    refreshGroupView(true);
                } else if (selection.isShowSelectedOnly()) {
                    refreshView();
                } else {
                    // 仅更新可见格子的勾选状态、透明度和实时编号，不重建整个网格
                    refreshVisibleItems();
                    updateHeader();
                }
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

        // 底部操作：已选排序 / 保存到相册 / 导出 ZIP
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setBackgroundColor(Color.parseColor("#1C1C1E"));
        footer.setPadding(dp(6), dp(8), dp(6), dp(8));

        reorderBtn = mkFooterBtn("已选排序");
        reorderBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openReorderDialog();
            }
        });
        footer.addView(reorderBtn, bottomLp(dp(4)));

        saveAlbumBtn = mkFooterBtn("保存到相册");
        saveAlbumBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showNamingDialog(false, null, 1);
            }
        });
        footer.addView(saveAlbumBtn, bottomLp(dp(4)));

        saveZipBtn = mkFooterBtn("打包 ZIP");
        saveZipBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showNamingDialog(true, null, 1);
            }
        });
        footer.addView(saveZipBtn, bottomLp(0));

        pickerPanel.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));
        pickerPanel.addView(mainTools, new LinearLayout.LayoutParams(MATCH, WRAP));
        pickerPanel.addView(groupTools, new LinearLayout.LayoutParams(MATCH, WRAP));
        pickerPanel.addView(selectionHintBar, new LinearLayout.LayoutParams(MATCH, WRAP));
        pickerPanel.addView(groupInfoTv, new LinearLayout.LayoutParams(MATCH, WRAP));
        pickerPanel.addView(pickerStatusTv, new LinearLayout.LayoutParams(MATCH, WRAP));
        pickerPanel.addView(grid, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        pickerPanel.addView(footer, new LinearLayout.LayoutParams(MATCH, WRAP));
        container.addView(pickerPanel, new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    /** 关闭选图面板时清理临时连选/组内状态；勾选与排序保持不变。 */
    private void closePicker() {
        clearRangeInteraction();
        if (widthPanel != null) widthPanel.setVisibility(View.GONE);
        if (inGroupView) {
            inGroupView = false;
            activeGroupUnknown = false;
            activeGroupWidth = 0;
            groupViewItems.clear();
            mainTools.setVisibility(View.VISIBLE);
            groupTools.setVisibility(View.GONE);
            groupInfoTv.setVisibility(View.GONE);
        }
        pickerPanel.setVisibility(View.GONE);
        if (pickerCollectMode) {
            pickerCollectMode = false;
            if (thumbs != null) thumbs.setReferer(currentRef);
        }
        updatePickerProgressStatus();
    }

    private void buildWidthPanel(FrameLayout container) {
        widthPanel = new LinearLayout(this);
        widthPanel.setOrientation(LinearLayout.VERTICAL);
        widthPanel.setBackgroundColor(0xF2151517);
        widthPanel.setVisibility(View.GONE);
        widthPanel.setClickable(true);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.parseColor("#1C1C1E"));
        header.setPadding(dp(12), dp(8), dp(8), dp(8));

        widthTitleTv = new TextView(this);
        widthTitleTv.setText("按宽度选择 · 全部抓取结果");
        widthTitleTv.setTextColor(Color.WHITE);
        widthTitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        widthTitleTv.getPaint().setFakeBoldText(true);
        header.addView(widthTitleTv, new LinearLayout.LayoutParams(0, WRAP, 1f));

        Button doneBtn = mkBtn("完成");
        doneBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideWidthPanel();
            }
        });
        addHeaderBtn(header, doneBtn);
        widthPanel.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));

        LinearLayout infoBox = new LinearLayout(this);
        infoBox.setOrientation(LinearLayout.VERTICAL);
        infoBox.setBackgroundColor(0xFF18181A);
        infoBox.setPadding(dp(12), dp(8), dp(12), dp(6));

        widthStatsTv = new TextView(this);
        widthStatsTv.setTextColor(Color.WHITE);
        widthStatsTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        widthStatsTv.setText("共 0 张    已识别 0 张    宽度未知 0 张");
        infoBox.addView(widthStatsTv, new LinearLayout.LayoutParams(MATCH, WRAP));

        widthProgressTv = new TextView(this);
        widthProgressTv.setTextColor(0xFFFFD60A);
        widthProgressTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, WRAP);
        plp.topMargin = dp(3);
        widthProgressTv.setVisibility(View.GONE);
        infoBox.addView(widthProgressTv, plp);
        widthPanel.addView(infoBox, new LinearLayout.LayoutParams(MATCH, WRAP));

        FrameLayout listWrap = new FrameLayout(this);
        widthList = new ListView(this);
        widthList.setBackgroundColor(0xFF151517);
        widthList.setDivider(null);
        widthList.setDividerHeight(0);
        widthList.setVerticalScrollBarEnabled(false);
        widthAdapter = new WidthGroupAdapter();
        widthList.setAdapter(widthAdapter);
        listWrap.addView(widthList, new FrameLayout.LayoutParams(MATCH, MATCH));

        widthEmptyTv = new TextView(this);
        widthEmptyTv.setTextColor(0xFF8E8E93);
        widthEmptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        widthEmptyTv.setGravity(Gravity.CENTER);
        widthEmptyTv.setPadding(dp(20), dp(30), dp(20), dp(30));
        widthEmptyTv.setText("正在读取原图宽度…");
        widthEmptyTv.setVisibility(View.GONE);
        listWrap.addView(widthEmptyTv, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));
        widthPanel.addView(listWrap, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setBackgroundColor(Color.parseColor("#1C1C1E"));
        footer.setPadding(dp(12), dp(8), dp(8), dp(8));

        widthGlobalSelTv = new TextView(this);
        widthGlobalSelTv.setTextColor(0xFF64D2FF);
        widthGlobalSelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        widthGlobalSelTv.setText("全局已选 0 张");
        footer.addView(widthGlobalSelTv, new LinearLayout.LayoutParams(0, WRAP, 1f));

        widthUndoBtn = mkBtn("撤销");
        widthUndoBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (selection.undo()) {
                    afterSelectionChanged();
                    refreshWidthPanel();
                    toast("已撤销");
                } else {
                    toast("没有可撤销的操作");
                }
            }
        });
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(WRAP, dp(38));
        ulp.leftMargin = dp(8);
        footer.addView(widthUndoBtn, ulp);
        widthPanel.addView(footer, new LinearLayout.LayoutParams(MATCH, WRAP));

        container.addView(widthPanel, new FrameLayout.LayoutParams(MATCH, MATCH));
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

        // 其他进行中 / 待处理任务汇总（[相册]/[ZIP] 标识）
        dlOngoingBox = new LinearLayout(this);
        dlOngoingBox.setOrientation(LinearLayout.VERTICAL);
        dlOngoingBox.setBackgroundColor(0xFF18181A);
        dlOngoingBox.setPadding(dp(10), dp(6), dp(10), dp(6));
        dlOngoingBox.setVisibility(View.GONE);
        dlPanel.addView(dlOngoingBox, new LinearLayout.LayoutParams(MATCH, WRAP));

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
        dlEmptyTv.setText("还没有下载任务，抓取图片后勾选保存即可");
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
                if (id < 0) return;
                DownloadController.BatchSnapshot snap = lastSnapshot;
                if (snap != null && snap.batchId == id && snap.type == DownloadStore.TYPE_ZIP) {
                    if (snap.state == DownloadStore.ZS_PAUSED_STORAGE) {
                        controller.resumeZip(id);
                    } else if (snap.state == DownloadStore.ZS_PACK_FAILED) {
                        controller.retryZipPack(id);
                    } else {
                        controller.retryFailed(id);
                    }
                } else {
                    controller.retryFailed(id);
                }
            }
        });
        footer.addView(retryFailedBtn, bottomLp(dp(4)));

        zipCancelBtn = mkFooterBtn("取消任务");
        zipCancelBtn.setVisibility(View.GONE);
        zipCancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                long id = controller.getDisplayBatchId();
                if (id >= 0) confirmCancelZip(id);
            }
        });
        footer.addView(zipCancelBtn, bottomLp(dp(4)));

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

    // ==================== 软件内压缩包面板（v1.5.0；v1.7.0 导入漫藏 V1；v1.8.0 统一入口 + 单选/多选；v1.9.0 顶部四入口：多选开关 / 导入漫藏 / 追加章节 / 导入相册） ====================

    private static class ArchiveHolder {
        TextView title;
        TextView meta;
        TextView mark;
        TextView more;
    }

    private void buildArchivePanel(FrameLayout container) {
        archivePanel = new LinearLayout(this);
        archivePanel.setOrientation(LinearLayout.VERTICAL);
        archivePanel.setBackgroundColor(0xF2151517);
        archivePanel.setVisibility(View.GONE);
        archivePanel.setClickable(true);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.parseColor("#1C1C1E"));
        header.setPadding(dp(12), dp(8), dp(8), dp(8));

        archiveTitleTv = new TextView(this);
        archiveTitleTv.setText("我的压缩包");
        archiveTitleTv.setTextColor(Color.WHITE);
        archiveTitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        archiveTitleTv.getPaint().setFakeBoldText(true);
        header.addView(archiveTitleTv, new LinearLayout.LayoutParams(0, WRAP, 1f));

        Button closeBtn = mkBtn("关闭");
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideArchivePanel();
            }
        });
        addHeaderBtn(header, closeBtn);
        archivePanel.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));

        TextView hint = mkLabel("选压缩包后可进入漫藏挑选已有作品：「追加章节」追加到末尾；「定位导入」按包名话号找空位插入（需 ZIP 文件名带话号，如 第05话.zip / 008.zip，不移动已有章节）；两者均免在抓图里输入书名，旧版漫藏才回退输入书名。「导入漫藏」仍为 V1 单话导入 / 新建 / 任意插入；「导入相册」另存 ZIP；点条目可分享或删除。", 0xFF8E8E93, 11);
        hint.setPadding(dp(12), dp(6), dp(12), dp(6));
        hint.setBackgroundColor(0xFF18181A);
        archivePanel.addView(hint, new LinearLayout.LayoutParams(MATCH, WRAP));

        // 顶部五个入口（v1.8.0 三入口；v1.9.0 增加「追加章节」V2；v1.13.0 增加「定位导入」V3）：多选开关（默认关=单选）+ 导入漫藏(V1) + 追加章节(V2) + 定位导入(V3) + 导入相册
        archiveActionBar = new LinearLayout(this);
        archiveActionBar.setOrientation(LinearLayout.HORIZONTAL);
        archiveActionBar.setPadding(dp(8), dp(6), dp(8), dp(4));

        archiveMultiToggleBtn = mkBtn("☐ 多选");
        archiveMultiToggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        archiveMultiToggleBtn.setPadding(dp(2), dp(9), dp(2), dp(9));
        archiveMultiToggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                archiveMultiEnabled = !archiveMultiEnabled;
                refreshArchiveActionBar();
            }
        });
        LinearLayout.LayoutParams mtLp = new LinearLayout.LayoutParams(0, WRAP, 0.92f);
        mtLp.leftMargin = dp(1);
        mtLp.rightMargin = dp(2);
        archiveActionBar.addView(archiveMultiToggleBtn, mtLp);

        archiveImportMancangBtn = mkBtn("导入漫藏");
        archiveImportMancangBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        archiveImportMancangBtn.setPadding(dp(2), dp(9), dp(2), dp(9));
        GradientDrawable mancangBg = new GradientDrawable();
        mancangBg.setColor(0xFF2D5B8C);
        mancangBg.setCornerRadius(dp(8));
        archiveImportMancangBtn.setBackground(mancangBg);
        archiveImportMancangBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (archiveMultiEnabled) {
                    toast("「导入漫藏」仅支持单个压缩包；批量请点「追加章节」或「定位导入」");
                    return;
                }
                startArchiveSelectionMode(ARCHIVE_ACTION_MANCANG);
            }
        });
        LinearLayout.LayoutParams mcLp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        mcLp.leftMargin = dp(2);
        mcLp.rightMargin = dp(2);
        archiveActionBar.addView(archiveImportMancangBtn, mcLp);

        archiveAppendMancangBtn = mkBtn("追加章节");
        archiveAppendMancangBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        archiveAppendMancangBtn.setPadding(dp(2), dp(9), dp(2), dp(9));
        GradientDrawable appendBg = new GradientDrawable();
        appendBg.setColor(0xFF2D5B8C);
        appendBg.setCornerRadius(dp(8));
        archiveAppendMancangBtn.setBackground(appendBg);
        archiveAppendMancangBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startArchiveSelectionMode(ARCHIVE_ACTION_MANCANG_V2);
            }
        });
        LinearLayout.LayoutParams acLp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        acLp.leftMargin = dp(2);
        acLp.rightMargin = dp(2);
        archiveActionBar.addView(archiveAppendMancangBtn, acLp);

        archiveOneClickMancangBtn = mkBtn("定位导入");
        archiveOneClickMancangBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        archiveOneClickMancangBtn.setPadding(dp(2), dp(9), dp(2), dp(9));
        GradientDrawable oneClickBg = new GradientDrawable();
        oneClickBg.setColor(0xFF2D5B8C);
        oneClickBg.setCornerRadius(dp(8));
        archiveOneClickMancangBtn.setBackground(oneClickBg);
        archiveOneClickMancangBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startArchiveSelectionMode(ARCHIVE_ACTION_MANCANG_V3);
            }
        });
        LinearLayout.LayoutParams ocLp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        ocLp.leftMargin = dp(2);
        ocLp.rightMargin = dp(2);
        archiveActionBar.addView(archiveOneClickMancangBtn, ocLp);

        archiveImportAlbumBtn = mkBtn("导入相册");
        archiveImportAlbumBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        archiveImportAlbumBtn.setPadding(dp(2), dp(9), dp(2), dp(9));
        GradientDrawable albumBg = new GradientDrawable();
        albumBg.setColor(0xFF2D5B8C);
        albumBg.setCornerRadius(dp(8));
        archiveImportAlbumBtn.setBackground(albumBg);
        archiveImportAlbumBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startArchiveSelectionMode(ARCHIVE_ACTION_SAVE);
            }
        });
        LinearLayout.LayoutParams alLp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        alLp.leftMargin = dp(2);
        alLp.rightMargin = dp(1);
        archiveActionBar.addView(archiveImportAlbumBtn, alLp);

        archivePanel.addView(archiveActionBar, new LinearLayout.LayoutParams(MATCH, WRAP));
        refreshArchiveActionBar();

        // 选择模式提示栏（v1.8.0）
        archiveSelectBar = new LinearLayout(this);
        archiveSelectBar.setOrientation(LinearLayout.HORIZONTAL);
        archiveSelectBar.setGravity(Gravity.CENTER_VERTICAL);
        archiveSelectBar.setBackgroundColor(0xFF1F2733);
        archiveSelectBar.setPadding(dp(12), dp(6), dp(8), dp(6));
        archiveSelectBar.setVisibility(View.GONE);

        archiveSelectInfoTv = mkLabel("", 0xFFE5E5EA, 12);
        archiveSelectBar.addView(archiveSelectInfoTv, new LinearLayout.LayoutParams(0, WRAP, 1f));

        Button selectCancelBtn = mkBtn("取消选择");
        selectCancelBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        selectCancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                exitArchiveSelectionMode();
            }
        });
        LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(WRAP, WRAP);
        sclp.leftMargin = dp(8);
        archiveSelectBar.addView(selectCancelBtn, sclp);
        archivePanel.addView(archiveSelectBar, new LinearLayout.LayoutParams(MATCH, WRAP));

        FrameLayout listWrap = new FrameLayout(this);
        archiveList = new ListView(this);
        archiveList.setDivider(null);
        archiveList.setDividerHeight(0);
        archiveList.setBackgroundColor(0xFF151517);
        archiveList.setVerticalScrollBarEnabled(false);
        archiveList.setClipToPadding(false);
        archiveList.setPadding(dp(4), dp(4), dp(4), dp(4));
        archiveAdapter = new ArchiveAdapter();
        archiveList.setAdapter(archiveAdapter);
        archiveList.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
                archiveListBusy = scrollState != SCROLL_STATE_IDLE;
                if (!archiveListBusy && archiveReloadPending) {
                    archiveReloadPending = false;
                    reloadArchives();
                }
            }

            @Override
            public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
            }
        });
        listWrap.addView(archiveList, new FrameLayout.LayoutParams(MATCH, MATCH));

        archiveEmptyTv = new TextView(this);
        archiveEmptyTv.setTextColor(0xFF8E8E93);
        archiveEmptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        archiveEmptyTv.setGravity(Gravity.CENTER);
        archiveEmptyTv.setPadding(dp(24), dp(24), dp(24), dp(24));
        archiveEmptyTv.setText("还没有软件内压缩包\n抓图后勾选图片，点下方“打包 ZIP”即可保存到软件内");
        listWrap.addView(archiveEmptyTv, new FrameLayout.LayoutParams(MATCH, MATCH));
        archiveList.setEmptyView(archiveEmptyTv);
        archivePanel.addView(listWrap, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        // 选择模式底部确认栏（v1.8.0）
        archiveSelectFooter = new LinearLayout(this);
        archiveSelectFooter.setOrientation(LinearLayout.HORIZONTAL);
        archiveSelectFooter.setGravity(Gravity.CENTER_VERTICAL);
        archiveSelectFooter.setBackgroundColor(0xFF1C1C1E);
        archiveSelectFooter.setPadding(dp(12), dp(8), dp(10), dp(8));
        archiveSelectFooter.setVisibility(View.GONE);

        archiveSelectCountTv = mkLabel("", Color.WHITE, 13);
        archiveSelectFooter.addView(archiveSelectCountTv, new LinearLayout.LayoutParams(0, WRAP, 1f));

        archiveSelectConfirmBtn = mkBtn("确认");
        archiveSelectConfirmBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        archiveSelectConfirmBtn.setPadding(dp(14), dp(8), dp(14), dp(8));
        archiveSelectConfirmBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmArchiveSelection();
            }
        });
        LinearLayout.LayoutParams confLp = new LinearLayout.LayoutParams(WRAP, WRAP);
        confLp.leftMargin = dp(8);
        archiveSelectFooter.addView(archiveSelectConfirmBtn, confLp);
        archivePanel.addView(archiveSelectFooter, new LinearLayout.LayoutParams(MATCH, WRAP));

        container.addView(archivePanel, new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    // ==================== 悬浮收图面板（v1.10.0） ====================

    private void buildCollectPanel(FrameLayout container) {
        collectPanel = new LinearLayout(this);
        collectPanel.setOrientation(LinearLayout.VERTICAL);
        collectPanel.setBackgroundColor(0xF2151517);
        collectPanel.setVisibility(View.GONE);
        collectPanel.setClickable(true);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.parseColor("#1C1C1E"));
        header.setPadding(dp(12), dp(8), dp(8), dp(8));

        TextView title = new TextView(this);
        title.setText("悬浮收图");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.getPaint().setFakeBoldText(true);
        header.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));

        Button closeBtn = mkBtn("关闭");
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideCollectPanel();
            }
        });
        addHeaderBtn(header, closeBtn);
        collectPanel.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(14), dp(16), dp(16));

        collectCountTv = mkLabel("收图夹：0 / " + CollectStore.MAX_ITEMS + " 张", Color.WHITE, 18);
        collectCountTv.getPaint().setFakeBoldText(true);
        body.addView(collectCountTv, new LinearLayout.LayoutParams(MATCH, WRAP));

        collectRecentTv = mkLabel("最近收集：暂无", 0xFFB0B0B5, 13);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        rlp.topMargin = dp(4);
        body.addView(collectRecentTv, rlp);

        TextView hint = mkLabel(
                "在其他浏览器里长按图片并复制图片地址，点悬浮球即可收进「收图夹」。\n\n"
                        + "· 只有你点悬浮球（或点下方“从剪贴板收图”）时，才打开可见面板读取一次剪贴板地址；不自动扫描网页、不截屏/录屏、不使用无障碍。\n"
                        + "· 只接收 http:// 或 https:// 图片地址；单次最多处理 50 条，收图夹最多保存 500 条；同一地址只收一次，不移动原位置。\n"
                        + "· 校验图片时不伪造 Referer，只使用本应用自己的 Cookie / UA；需要登录或防盗链的图片请用内置浏览器抓取。\n"
                        + "· 收图夹中的图片可以复用选图页的筛选、首尾连选、按宽度、排序、保存相册与打包 ZIP，默认名称为“图片”。",
                0xFFAEAEB2, 12);
        hint.setLineSpacing(0, 1.15f);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        hlp.topMargin = dp(12);
        body.addView(hint, hlp);

        collectToggleBtn = mkBtn("开启悬浮窗");
        collectToggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        collectToggleBtn.setAllCaps(false);
        collectToggleBtn.setPadding(dp(10), dp(11), dp(10), dp(11));
        collectToggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (FloatingBallService.isServiceAlive() || FloatingBallService.isRunning()) {
                    stopFloatingWindow();
                } else {
                    requestEnableFloating();
                }
            }
        });
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        tlp.topMargin = dp(16);
        body.addView(collectToggleBtn, tlp);

        Button fromClip = mkBtn("从剪贴板收图");
        fromClip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        fromClip.setAllCaps(false);
        fromClip.setPadding(dp(10), dp(11), dp(10), dp(11));
        fromClip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(MainActivity.this, CollectActivity.class));
                } catch (Throwable t) {
                    toast("无法打开剪贴板收图面板：" + t.getClass().getSimpleName());
                }
            }
        });
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(MATCH, WRAP);
        flp.topMargin = dp(10);
        body.addView(fromClip, flp);

        collectOpenBtn = mkBtn("打开收图夹（0）");
        collectOpenBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        collectOpenBtn.setAllCaps(false);
        collectOpenBtn.setPadding(dp(10), dp(11), dp(10), dp(11));
        collectOpenBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCollectPicker();
            }
        });
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(MATCH, WRAP);
        olp.topMargin = dp(10);
        body.addView(collectOpenBtn, olp);

        collectClearBtn = mkBtn("清空收图夹");
        collectClearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        collectClearBtn.setAllCaps(false);
        collectClearBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        collectClearBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClearCollect();
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, WRAP);
        clp.topMargin = dp(10);
        body.addView(collectClearBtn, clp);

        sv.addView(body, new ScrollView.LayoutParams(MATCH, WRAP));
        collectPanel.addView(sv, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        container.addView(collectPanel, new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    private void styleCollectActionButton(Button b, boolean primary) {
        if (b == null) return;
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        if (primary) {
            g.setColor(0xFF0A84FF);
            b.setTextColor(Color.WHITE);
        } else {
            g.setColor(0xFF2C2C30);
            g.setStroke(dp(1), 0xFF5A5A60);
            b.setTextColor(Color.WHITE);
        }
        b.setBackground(g);
    }

    private void refreshCollectPanelUi() {
        if (collectPanel == null || collectStore == null) return;
        int count = collectStore.count();
        long recent = collectStore.lastCreatedAt();
        if (collectCountTv != null) collectCountTv.setText("收图夹：" + count + " / " + CollectStore.MAX_ITEMS + " 张");
        if (collectRecentTv != null) {
            if (recent > 0) {
                String ts = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(recent));
                collectRecentTv.setText("最近收集：" + ts);
            } else {
                collectRecentTv.setText("最近收集：暂无");
            }
        }
        boolean running = FloatingBallService.isServiceAlive() || FloatingBallService.isRunning();
        if (collectToggleBtn != null) {
            collectToggleBtn.setText(running ? "关闭悬浮窗" : "开启悬浮窗");
            styleCollectActionButton(collectToggleBtn, !running);
        }
        if (collectOpenBtn != null) {
            collectOpenBtn.setText("打开收图夹（" + count + "）");
            collectOpenBtn.setEnabled(count > 0);
            collectOpenBtn.setAlpha(count > 0 ? 1f : 0.4f);
            styleCollectActionButton(collectOpenBtn, count > 0);
        }
        if (collectClearBtn != null) {
            collectClearBtn.setEnabled(count > 0);
            collectClearBtn.setAlpha(count > 0 ? 1f : 0.4f);
            styleCollectActionButton(collectClearBtn, false);
        }
    }

    private void syncFloatingState() {
        boolean want = FloatingBallService.isEnabledPref(this);
        boolean can = Settings.canDrawOverlays(this);
        if (want && can) {
            if (!FloatingBallService.isServiceAlive()) {
                FloatingBallService.start(this);
                mainHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        refreshCollectPanelUi();
                    }
                }, 500);
            }
        } else if (want && !can) {
            FloatingBallService.setEnabledPref(this, false);
            try {
                stopService(new Intent(this, FloatingBallService.class));
            } catch (Throwable ignored) {
            }
        } else if (!want && FloatingBallService.isServiceAlive()) {
            FloatingBallService.stop(this);
        }
    }

    private void showCollectPanel() {
        hideKeyboard();
        closePicker();
        dlPanel.setVisibility(View.GONE);
        hideBrowserPanels();
        hideArchivePanel();
        syncFloatingState();
        collectPanel.setVisibility(View.VISIBLE);
        refreshCollectPanelUi();
    }

    private void hideCollectPanel() {
        if (collectPanel != null) collectPanel.setVisibility(View.GONE);
    }

    private void requestEnableFloating() {
        if (!Settings.canDrawOverlays(this)) {
            // 还没有权限：先说明用途，再去系统设置授权
        }
        new AlertDialog.Builder(this)
                .setTitle("开启悬浮收图")
                .setMessage("开启后会在其他浏览器上方显示一个悬浮球，并在通知栏保留“悬浮收图”常驻通知。\n\n"
                        + "· 只有你点悬浮球时，才会短暂打开可见面板并读取一次剪贴板里的图片地址。\n"
                        + "· 不会自动扫描其他浏览器页面，不截屏/录屏，不使用无障碍，不读取其他浏览器 Cookie 或登录态，不伪造 Referer。\n"
                        + "· 悬浮球可拖动并吸附左右边缘；回到本应用时自动隐藏。\n\n"
                        + "需要授予“显示在其他应用上层”（悬浮窗）权限；Android 13 及以上还会请求通知权限，用于显示常驻通知与“关闭悬浮窗”入口。")
                .setPositiveButton("继续", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        continueEnableAfterIntro();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void continueEnableAfterIntro() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY_PERM);
            return;
        }
        guideOverlayPermission();
    }

    private void guideOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            startFloatingNow();
            return;
        }
        awaitingOverlayGrant = true;
        try {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
            startActivityForResult(i, REQ_OVERLAY_PERM);
        } catch (Throwable t) {
            awaitingOverlayGrant = false;
            toast("无法打开悬浮窗权限设置：" + t.getClass().getSimpleName());
            refreshCollectPanelUi();
        }
    }

    private void startFloatingNow() {
        if (!Settings.canDrawOverlays(this)) {
            toast("未授予悬浮窗权限，悬浮窗未开启");
            refreshCollectPanelUi();
            return;
        }
        boolean already = FloatingBallService.isServiceAlive() || FloatingBallService.isEnabledPref(this);
        FloatingBallService.start(this);
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                refreshCollectPanelUi();
            }
        }, 500);
        boolean notifyDenied = Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED;
        if (!already) {
            if (notifyDenied) {
                toast("悬浮窗已开启；通知权限未授予，通知栏入口不可见，但悬浮球仍可用");
            } else {
                toast("悬浮窗已开启，切到其他浏览器后点悬浮球收图");
            }
        }
        refreshCollectPanelUi();
    }

    private void stopFloatingWindow() {
        FloatingBallService.stop(this);
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                refreshCollectPanelUi();
            }
        }, 300);
        toast("悬浮窗已关闭");
        refreshCollectPanelUi();
    }

    private void confirmClearCollect() {
        if (collectStore == null) return;
        final int n = collectStore.count();
        if (n <= 0) {
            toast("收图夹已经是空的");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("清空收图夹？")
                .setMessage("将删除收图夹里的 " + n + " 条收集记录和私有缩略图缓存；已保存到相册、已打包的 ZIP 或已发起的下载任务都不受影响。")
                .setPositiveButton("清空", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (collectStore != null) collectStore.clear();
                        try {
                            getSharedPreferences(COLLECT_UI_PREFS, MODE_PRIVATE).edit().remove(COLLECT_UI_SELECTION).apply();
                        } catch (Throwable ignored) {
                        }
                        if (thumbs != null) thumbs.clearCache();
                        CollectStore.notifyChanged(MainActivity.this);
                        refreshCollectPanelUi();
                        toast("收图夹已清空");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private String loadCollectSelectionState(List<CollectStore.Entry> entries) {
        JSONObject out = new JSONObject();
        try {
            String savedStr = getSharedPreferences(COLLECT_UI_PREFS, MODE_PRIVATE).getString(COLLECT_UI_SELECTION, "");
            JSONObject saved = null;
            if (savedStr != null && !savedStr.isEmpty()) {
                try {
                    saved = new JSONObject(savedStr);
                } catch (Throwable ignored) {
                }
            }
            int mode = saved == null ? 0 : saved.optInt("mode", 0);
            if (mode < SelectionManager.MODE_WEB || mode > SelectionManager.MODE_CUSTOM) mode = SelectionManager.MODE_WEB;
            out.put("mode", mode);
            if (saved != null) {
                JSONArray ord = saved.optJSONArray("ord");
                if (ord != null) out.put("ord", ord);
            }
            JSONArray sel = new JSONArray();
            for (CollectStore.Entry e : entries) {
                if (e.selected) sel.put(e.url);
            }
            out.put("sel", sel);
            return out.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private void persistCollectSelection() {
        if (collectStore == null) return;
        try {
            java.util.Map<String, Boolean> map = new java.util.HashMap<>();
            for (ImageItem it : selection.all()) {
                if (it != null && it.url != null) map.put(it.url, it.selected);
            }
            collectStore.updateSelected(map);
            String data = selection.serialize();
            if (data.isEmpty()) {
                getSharedPreferences(COLLECT_UI_PREFS, MODE_PRIVATE).edit().remove(COLLECT_UI_SELECTION).apply();
            } else {
                getSharedPreferences(COLLECT_UI_PREFS, MODE_PRIVATE).edit().putString(COLLECT_UI_SELECTION, data).apply();
            }
        } catch (Throwable ignored) {
        }
    }

    private void openCollectPicker() {
        if (collectStore == null) return;
        List<CollectStore.Entry> entries = collectStore.list();
        if (entries.isEmpty()) {
            toast("收图夹还是空的：先在悬浮收图面板点“从剪贴板收图”，或开启悬浮窗跨浏览器收图");
            if (collectPanel != null && collectPanel.getVisibility() == View.VISIBLE) refreshCollectPanelUi();
            return;
        }
        if (!pickerCollectMode) saveSelectionState();
        List<ImageItem> items = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            CollectStore.Entry e = entries.get(i);
            ImageItem it = new ImageItem(e.url, 0, 0, i);
            items.add(it);
        }
        String saved = loadCollectSelectionState(entries);
        selection.load(items, saved);
        pickerCollectMode = true;
        resetPickerTransientState();
        if (widthController != null) widthController.reset(selection.all());
        dlPanel.setVisibility(View.GONE);
        hideBrowserPanels();
        hideArchivePanel();
        hideCollectPanel();
        if (thumbs != null) thumbs.setReferer("");
        refreshView();
        pickerPanel.setVisibility(View.VISIBLE);
        grid.setSelection(0);
        updatePickerProgressStatus();
    }

    private String activeSelectionRef() {
        return pickerCollectMode ? "" : currentRef;
    }

    private String activeSelectionTitle() {
        return pickerCollectMode ? "图片" : pageTitle;
    }

    private String activeOrderLabel() {
        if (pickerCollectMode && selection.getMode() == SelectionManager.MODE_WEB) return "收集顺序";
        return selection.modeLabel();
    }

    private void hideArchivePanel() {
        exitArchiveSelectionMode();
        archiveMultiEnabled = false;
        archiveListBusy = false;
        archiveReloadPending = false;
        refreshArchiveActionBar();
        if (archivePanel != null) archivePanel.setVisibility(View.GONE);
    }

    private void showArchivePanel() {
        hideKeyboard();
        closePicker();
        dlPanel.setVisibility(View.GONE);
        hideBrowserPanels();
        hideCollectPanel();
        archiveMultiEnabled = false;
        archiveListBusy = false;
        archiveReloadPending = false;
        exitArchiveSelectionMode();
        refreshArchiveActionBar();
        archivePanel.setVisibility(View.VISIBLE);
        if (archiveList != null && archiveAdapter != null && archiveAdapter.getCount() > 0) {
            archiveList.setSelection(0);
        }
        reloadArchives();
    }

    private void reloadArchives() {
        if (controller == null || archiveAdapter == null) return;
        if (archiveListBusy) {
            archiveReloadPending = true;
            return;
        }
        controller.requestLocalArchives(new DownloadController.ArchiveCallback() {
            @Override
            public void onArchives(List<DownloadStore.Batch> batches) {
                if (isFinishing() || archiveAdapter == null) return;
                if (archiveListBusy) {
                    archiveReloadPending = true;
                    return;
                }
                List<DownloadStore.Batch> out = new ArrayList<>();
                if (batches != null) {
                    for (DownloadStore.Batch b : batches) {
                        File f = ZipExportController.localFile(MainActivity.this, b.destUri);
                        if (f != null && f.isFile() && f.length() > 0) out.add(b);
                    }
                }
                int anchorPos = 0;
                int anchorTop = 0;
                boolean hasAnchor = false;
                if (archiveList != null && archivePanel != null
                        && archivePanel.getVisibility() == View.VISIBLE && archiveList.getChildCount() > 0) {
                    anchorPos = archiveList.getFirstVisiblePosition();
                    anchorTop = archiveList.getChildAt(0).getTop();
                    hasAnchor = anchorPos > 0 || anchorTop != 0;
                }
                boolean changed = archiveAdapter.setData(out);
                if (archiveSelecting) pruneArchiveSelection(out);
                if (archiveTitleTv != null) archiveTitleTv.setText("我的压缩包（" + out.size() + "）");
                // 不再在刷新时 setSelection(0)：保留用户当前滚动位置，避免每秒轮询把列表弹回顶部
                if (changed && hasAnchor && archiveList != null) {
                    archiveList.setSelectionFromTop(anchorPos, anchorTop);
                }
            }
        });
    }

    private void showArchiveActions(final DownloadStore.Batch b) {
        final File f = ZipExportController.localFile(this, b.destUri);
        if (f == null || !f.isFile()) {
            toast("压缩包已不存在");
            reloadArchives();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(f.getName())
                .setItems(new String[]{"分享给其他应用", "删除软件内压缩包"},
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                if (which == 0) shareArchive(b);
                                else if (which == 1) confirmDeleteArchive(b);
                            }
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    // ---------- v1.8.0 顶部三个入口：多选开关（默认关=单选）/ 导入漫藏 / 导入相册 ----------

    private void refreshArchiveActionBar() {
        if (archiveMultiToggleBtn == null) return;
        archiveMultiToggleBtn.setText(archiveMultiEnabled ? "☑ 多选" : "☐ 多选");
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(8));
        if (archiveMultiEnabled) {
            g.setColor(0xFF2D5B8C);
            archiveMultiToggleBtn.setTextColor(Color.WHITE);
        } else {
            g.setColor(0xFF2A2A2D);
            g.setStroke(dp(1), 0xFF6E7F94);
            archiveMultiToggleBtn.setTextColor(0xFFE5E5EA);
        }
        archiveMultiToggleBtn.setBackground(g);
    }

    private void startArchiveSelectionMode(int action) {
        if (archiveAdapter == null || archiveAdapter.getCount() == 0) {
            toast("还没有软件内压缩包");
            return;
        }
        if (action == ARCHIVE_ACTION_MANCANG && archiveMultiEnabled) {
            toast("「导入漫藏」仅支持单个压缩包；批量请点「追加章节」或「定位导入」");
            return;
        }
        enterArchiveSelectionMode(action, archiveMultiEnabled);
    }

    private void enterArchiveSelectionMode(int action, boolean multi) {
        archiveActionMode = action;
        archiveSelectionMulti = multi;
        archiveSelecting = true;
        archiveSelectedIds.clear();
        if (archiveActionBar != null) archiveActionBar.setVisibility(View.GONE);
        if (archiveSelectBar != null) archiveSelectBar.setVisibility(View.VISIBLE);
        if (archiveSelectFooter != null) archiveSelectFooter.setVisibility(View.VISIBLE);
        updateArchiveSelectionUi();
        if (archiveAdapter != null) archiveAdapter.notifyDataSetChanged();
    }

    private void exitArchiveSelectionMode() {
        boolean was = archiveSelecting;
        archiveSelecting = false;
        archiveSelectionMulti = false;
        archiveActionMode = ARCHIVE_ACTION_NONE;
        archiveSelectedIds.clear();
        if (archiveActionBar != null) archiveActionBar.setVisibility(View.VISIBLE);
        if (archiveSelectBar != null) archiveSelectBar.setVisibility(View.GONE);
        if (archiveSelectFooter != null) archiveSelectFooter.setVisibility(View.GONE);
        if (archiveSelectConfirmBtn != null) archiveSelectConfirmBtn.setEnabled(false);
        if (was && archiveAdapter != null) archiveAdapter.notifyDataSetChanged();
    }

    private void pruneArchiveSelection(List<DownloadStore.Batch> data) {
        if (!archiveSelecting || data == null) return;
        Set<Long> alive = new HashSet<>();
        for (DownloadStore.Batch b : data) alive.add(b.id);
        archiveSelectedIds.retainAll(alive);
        updateArchiveSelectionUi();
    }

    private void toggleArchiveSelection(long batchId) {
        if (!archiveSelecting) return;
        if (!archiveSelectionMulti) {
            archiveSelectedIds.clear();
            archiveSelectedIds.add(batchId);
        } else if (!archiveSelectedIds.remove(batchId)) {
            archiveSelectedIds.add(batchId);
        }
        updateArchiveSelectionUi();
        if (archiveAdapter != null) archiveAdapter.notifyDataSetChanged();
    }

    private void updateArchiveSelectionUi() {
        if (archiveSelectInfoTv == null || archiveSelectCountTv == null || archiveSelectConfirmBtn == null) return;
        int n = archiveSelectedIds.size();
        boolean append = archiveActionMode == ARCHIVE_ACTION_MANCANG_V2;
        boolean oneClick = archiveActionMode == ARCHIVE_ACTION_MANCANG_V3;
        boolean mancang = archiveActionMode == ARCHIVE_ACTION_MANCANG;
        boolean batchSend = append || oneClick;
        if (archiveSelectionMulti) {
            archiveSelectInfoTv.setText(batchSend
                    ? "多选模式：点条目勾选 / 取消（按勾选顺序发送）"
                    : "多选模式：点条目勾选 / 取消");
        } else {
            archiveSelectInfoTv.setText("单选模式：点条目选中 1 个压缩包");
        }
        if (append) {
            archiveSelectCountTv.setText("追加章节 · 已选 " + n + " 个");
            archiveSelectConfirmBtn.setText("确认追加章节");
        } else if (oneClick) {
            archiveSelectCountTv.setText("定位导入 · 已选 " + n + " 个");
            archiveSelectConfirmBtn.setText("确认定位导入");
        } else {
            archiveSelectCountTv.setText((mancang ? "导入漫藏" : "导入相册") + " · 已选 " + n + " 个");
            archiveSelectConfirmBtn.setText(mancang ? "确认导入漫藏" : "确认导入相册");
        }
        boolean enabled = n > 0;
        archiveSelectConfirmBtn.setEnabled(enabled);
        archiveSelectConfirmBtn.setAlpha(enabled ? 1f : 0.4f);
    }

    private void confirmArchiveSelection() {
        if (!archiveSelecting || archiveAdapter == null) return;
        // 按勾选顺序收集：批量追加到漫藏时，ClipData 顺序即预览初始章节顺序。
        List<DownloadStore.Batch> chosen = new ArrayList<>();
        for (Long id : archiveSelectedIds) {
            for (int i = 0; i < archiveAdapter.getCount(); i++) {
                DownloadStore.Batch b = archiveAdapter.getItem(i);
                if (b != null && b.id == id.longValue()) {
                    chosen.add(b);
                    break;
                }
            }
        }
        if (chosen.isEmpty()) {
            toast("请先选择压缩包");
            return;
        }
        List<File> files = new ArrayList<>();
        String missingName = null;
        for (DownloadStore.Batch b : chosen) {
            File f = ZipExportController.localFile(this, b.destUri);
            if (f != null && f.isFile() && f.length() > 0) {
                files.add(f);
            } else {
                missingName = (b.baseName != null && !b.baseName.trim().isEmpty())
                        ? b.baseName + ".zip" : "某个压缩包";
                break;
            }
        }
        if (missingName != null) {
            toast(missingName + " 已不存在，请重新选择");
            reloadArchives();
            return;
        }
        if (files.isEmpty()) {
            toast("压缩包已不存在");
            exitArchiveSelectionMode();
            reloadArchives();
            return;
        }
        int action = archiveActionMode;
        boolean multi = archiveSelectionMulti;
        if (action == ARCHIVE_ACTION_MANCANG && files.size() > 1) {
            toast("「导入漫藏」仅支持单个压缩包；批量请点「追加章节」或「定位导入」");
            return;
        }
        if (action == ARCHIVE_ACTION_MANCANG_V2 && files.size() > MancangV2.MAX_ARCHIVES) {
            toast("一次最多追加 " + MancangV2.MAX_ARCHIVES + " 个压缩包，请减少选择后重试");
            return;
        }
        if (action == ARCHIVE_ACTION_MANCANG_V3 && files.size() > MancangV3.MAX_ARCHIVES) {
            toast("一次最多定位导入 " + MancangV3.MAX_ARCHIVES + " 个压缩包，请减少选择后重试");
            return;
        }
        exitArchiveSelectionMode();
        if (action == ARCHIVE_ACTION_MANCANG) {
            sendArchiveToMancang(chosen.get(0));
            return;
        }
        if (action == ARCHIVE_ACTION_MANCANG_V2) {
            handleMancangAppendRequest(files);
            return;
        }
        if (action == ARCHIVE_ACTION_MANCANG_V3) {
            handleMancangOneClickRequest(files);
            return;
        }
        if (!multi) {
            saveArchiveToSystem(chosen.get(0));
            return;
        }
        startArchiveTreePicker(files);
    }

    // ==================== 漫藏 V2 批量追加章节（v1.9.0；v1.10.0 总选书模式） ====================

    /**
     * 追加章节入口：优先检测漫藏 3.6.0+ 的 SELECT_BOOK 总选书模式（正式版/调试版分别探测版本与 V2 入口）。
     * - 支持时不再弹书名，直接拉起漫藏选书页；
     * - 只有旧版时提示升级，仅在用户明确选择“仍用旧版方式”后才进入输入书名兼容流程；
     * - 未安装/版本过旧明确提示；启动失败不自动重试发送。
     */
    private void handleMancangAppendRequest(final List<File> files) {
        if (isFinishing() || files == null || files.isEmpty()) return;
        final MancangV2.TargetProbe probe = MancangV2.probe(this);
        if (probe.hasSelectBookTarget()) {
            final String targetPkg = probe.selectBookTargetPackage();
            if (MancangV2.DEBUG_PACKAGE.equals(targetPkg)) {
                new AlertDialog.Builder(this)
                        .setTitle("将使用调试版漫藏")
                        .setMessage("未检测到支持总选书模式的正式版漫藏，仅调试版可用（" + probe.debug.label() + "）。\n\n"
                                + "接下来会打开调试版漫藏，由你在其中选择要追加的已有作品；只追加到所选作品末尾，不会新建漫画。")
                        .setPositiveButton("继续", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                sendArchiveAppendToMancang(files, null, targetPkg, true);
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            } else {
                sendArchiveAppendToMancang(files, null, targetPkg, true);
            }
            return;
        }
        final String legacyPkg = probe.legacyTargetPackage();
        if (legacyPkg != null) {
            StringBuilder msg = new StringBuilder();
            msg.append("当前漫藏版本：\n· 正式版：").append(probe.production.label())
                    .append("\n· 调试版：").append(probe.debug.label()).append("\n\n")
                    .append("总选书模式（不用输入书名，直接在漫藏内选已有作品）需要漫藏 3.6.0 / versionCode ")
                    .append(MancangV2.MIN_SELECT_BOOK_VERSION).append(" 或更新版本。\n\n")
                    .append("请升级漫藏后重试；也可以明确选择旧版方式：输入书名后仍通过 V2 接口追加到已有作品末尾，不会新建漫画。");
            if (probe.usingDebugForLegacy() && !MancangV2.DEBUG_PACKAGE.equals(legacyPkg)) {
                msg.append("\n\n将使用调试版漫藏进行旧版追加。");
            } else if (MancangV2.DEBUG_PACKAGE.equals(legacyPkg)) {
                msg.append("\n\n未找到正式版 V2 入口，将使用调试版漫藏进行旧版追加。");
            }
            new AlertDialog.Builder(this)
                    .setTitle("漫藏不支持自动选书")
                    .setMessage(msg.toString())
                    .setPositiveButton("仍用旧版方式（输入书名）", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            showMancangAppendBookDialog(files, legacyPkg);
                        }
                    })
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("未找到可用的漫藏追加入口")
                .setMessage("未安装漫藏，或已安装版本过旧。\n\n总选书模式需要漫藏 3.6.0 或更新版本；旧版批量追加最低要求 3.2.0，且必须存在可用的 V2 入口。\n请先安装或升级漫藏后再试。")
                .setPositiveButton("知道了", null)
                .show();
    }

    /** 旧版兼容路径：追加前输入目标已有作品书名（BOOK_TITLE 必填，仅搜索已有作品，不会新建）；只在用户明确选择后进入。 */
    private void showMancangAppendBookDialog(final List<File> files, final String legacyPackage) {
        if (isFinishing() || files == null || files.isEmpty()) return;
        final int n = files.size();
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(0xFF8E8E93);
        input.setHint("例如：星空之下");
        input.setInputType(InputType.TYPE_CLASS_TEXT);
        input.setPadding(dp(20), dp(12), dp(20), dp(12));

        String msg = "旧版方式（不自动选书）：将把选中的 " + n + " 个压缩包追加到漫藏中一本已有作品的末尾。\n"
                + "请输入目标漫画书名（与漫藏书库里的书名一致；找不到完全同名时会进入漫藏选书页，不会新建作品）。\n"
                + "在漫藏预览页确认并点「开始导入」后才会写入书库。";
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("追加 " + n + " 章到已有作品（旧版方式）")
                .setMessage(msg)
                .setView(input)
                .setPositiveButton("打开漫藏追加", null)
                .setNegativeButton("取消", null)
                .create();
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String book = MancangV2.stripControl(input.getText() == null ? "" : input.getText().toString()).trim();
                        if (book.isEmpty()) {
                            toast("请输入目标漫画书名");
                            return;
                        }
                        if (book.length() > MancangV2.MAX_TITLE_CHARS) {
                            toast("书名最多 " + MancangV2.MAX_TITLE_CHARS + " 个字符");
                            return;
                        }
                        hideKeyboard();
                        dialog.dismiss();
                        sendArchiveAppendToMancang(files, book, legacyPackage, false);
                    }
                });
            }
        });
        dialog.show();
    }

    /**
     * 调用漫藏 V2 批量追加接口 APPEND_CHAPTERS_V2（显式组件 + ClipData + CHAPTER_TITLES + 临时读授权）。
     * - selectBookMode=true：只发 SELECT_BOOK=true，不带 BOOK_TITLE，由用户在漫藏内选已有作品；
     * - selectBookMode=false：旧版兼容，发 BOOK_TITLE 搜索词。
     * 支持 1 个（单章）到 200 个（批量）软件内 ZIP；Intent.data / Intent.type 必须为空；启动失败不自动重试发送。
     */
    private void sendArchiveAppendToMancang(List<File> files, String bookTitle, String targetPackage, boolean selectBookMode) {
        if (pendingMancangRequestId != null) {
            toast("正在等待漫藏返回上一次导入结果");
            return;
        }
        if (files == null || files.isEmpty()) return;
        if (files.size() > MancangV2.MAX_ARCHIVES) {
            toast("一次最多追加 " + MancangV2.MAX_ARCHIVES + " 个压缩包");
            return;
        }
        Uri[] uris = new Uri[files.size()];
        String[] titles = new String[files.size()];
        for (int i = 0; i < files.size(); i++) {
            File f = files.get(i);
            uris[i] = archiveExportUri(f.getName());
            titles[i] = chapterTitleFromZip(f.getName());
        }
        String requestId = UUID.randomUUID().toString();
        String summaryName = files.size() == 1 ? files.get(0).getName() : "共 " + files.size() + " 个压缩包";
        try {
            Intent request = MancangV2.request(targetPackage, selectBookMode ? null : bookTitle, uris, titles, requestId, selectBookMode);
            pendingMancangRequestId = requestId;
            pendingMancangKind = MANCANG_KIND_V2;
            pendingMancangArchiveName = summaryName;
            startActivityForResult(request, REQ_MANCANG_APPEND);
        } catch (ActivityNotFoundException e) {
            clearPendingMancang();
            toast(selectBookMode
                    ? "无法打开漫藏总选书入口，请确认已安装并升级到 3.6.0 或更新版本"
                    : "未找到漫藏批量追加入口，请将漫藏升级到 3.2.0 或更新版本");
        } catch (SecurityException e) {
            clearPendingMancang();
            toast("无法授权漫藏读取压缩包或打开入口，请重试");
        } catch (IllegalArgumentException e) {
            clearPendingMancang();
            toast(e.getMessage() == null ? "无法追加：参数无效" : "无法追加：" + e.getMessage());
        } catch (Throwable e) {
            clearPendingMancang();
            toast("无法打开漫藏：" + e.getClass().getSimpleName());
        }
    }

    private void clearPendingMancang() {
        pendingMancangRequestId = null;
        pendingMancangArchiveName = null;
        pendingMancangKind = MANCANG_KIND_NONE;
    }

    // ==================== 漫藏 V3 一键定位导入（v1.13.0 新增；3.51+ SELECT_BOOK 总选书） ====================

    /**
     * 定位导入入口：检测漫藏 3.51 的 V3 SELECT_BOOK 总选书模式（正式版/调试版分别探测版本与 V3 入口）。
     * - 支持时不再弹书名，直接拉起漫藏「选择一键定位导入的作品」页；
     * - 不支持时说明最低版本，并在漫藏支持 V2 时提供「改用追加章节」入口；
     * - 不向旧版漫藏发送缺少 BOOK_TITLE 的 V3 请求。
     */
    private void handleMancangOneClickRequest(final List<File> files) {
        if (isFinishing() || files == null || files.isEmpty()) return;
        final MancangV3.TargetProbe probe = MancangV3.probe(this);
        if (probe.hasSelectBookTarget()) {
            final String targetPkg = probe.selectBookTargetPackage();
            if (MancangV3.DEBUG_PACKAGE.equals(targetPkg)) {
                new AlertDialog.Builder(this)
                        .setTitle("将使用调试版漫藏")
                        .setMessage("未检测到支持定位导入选书的正式版漫藏，仅调试版可用（" + probe.debug.label() + "）。\n\n"
                                + "接下来会打开调试版漫藏，由你在其中选择要定位导入的已有作品；只按 ZIP 文件名里的话号找空位插入，不会新建作品、不移动已有章节。")
                        .setPositiveButton("继续", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                sendArchiveOneClickToMancang(files, targetPkg);
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            } else {
                sendArchiveOneClickToMancang(files, targetPkg);
            }
            return;
        }
        final MancangV2.TargetProbe v2 = MancangV2.probe(this);
        final boolean fallbackV2 = v2.anyV2();
        StringBuilder msg = new StringBuilder();
        msg.append("当前漫藏版本：\n· 正式版：").append(probe.production.label())
                .append("\n· 调试版：").append(probe.debug.label()).append("\n\n")
                .append("定位导入的「免输书名、在漫藏内选书」需要漫藏 3.51 / versionCode ")
                .append(MancangV3.MIN_SELECT_BOOK_VERSION).append(" 或更新版本。\n")
                .append("漫藏会按 ZIP 文件名里的话号找空位插入（不移动已有章节），只定位已有作品、不新建作品。\n\n")
                .append(fallbackV2
                        ? "请升级漫藏后重试；也可以点下方「改用追加章节」，把压缩包追加到已有作品末尾（同样在漫藏内选书）。"
                        : "请先安装或升级漫藏后再试。");
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("漫藏不支持定位导入选书")
                .setMessage(msg.toString())
                .setNegativeButton("取消", null);
        if (fallbackV2) {
            builder.setPositiveButton("改用追加章节", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    handleMancangAppendRequest(files);
                }
            });
        } else {
            builder.setPositiveButton("知道了", null);
        }
        builder.show();
    }

    /**
     * 调用漫藏 V3 一键定位导入接口 ONE_CLICK_IMPORT_V3（显式组件 + ClipData + SELECT_BOOK=true + 临时读授权）。
     * 不发送 BOOK_TITLE / CHAPTER_TITLES / CHAPTER_NUMBERS；Intent.data / Intent.type 必须为空；启动失败不自动重试。
     */
    private void sendArchiveOneClickToMancang(List<File> files, String targetPackage) {
        if (pendingMancangRequestId != null) {
            toast("正在等待漫藏返回上一次导入结果");
            return;
        }
        if (files == null || files.isEmpty()) return;
        if (files.size() > MancangV3.MAX_ARCHIVES) {
            toast("一次最多定位导入 " + MancangV3.MAX_ARCHIVES + " 个压缩包");
            return;
        }
        Uri[] uris = new Uri[files.size()];
        for (int i = 0; i < files.size(); i++) {
            File f = files.get(i);
            uris[i] = archiveExportUri(f.getName());
        }
        String requestId = UUID.randomUUID().toString();
        String summaryName = files.size() == 1 ? files.get(0).getName() : "共 " + files.size() + " 个压缩包";
        try {
            Intent request = MancangV3.request(targetPackage, uris, requestId);
            pendingMancangRequestId = requestId;
            pendingMancangKind = MANCANG_KIND_V3;
            pendingMancangArchiveName = summaryName;
            startActivityForResult(request, REQ_MANCANG_V3);
        } catch (ActivityNotFoundException e) {
            clearPendingMancang();
            toast("无法打开漫藏定位导入口，请确认已安装并升级到 3.51 或更新版本");
        } catch (SecurityException e) {
            clearPendingMancang();
            toast("无法授权漫藏读取压缩包或打开入口，请重试");
        } catch (IllegalArgumentException e) {
            clearPendingMancang();
            toast(e.getMessage() == null ? "无法定位导入：参数无效" : "无法定位导入：" + e.getMessage());
        } catch (Throwable e) {
            clearPendingMancang();
            toast("无法打开漫藏：" + e.getClass().getSimpleName());
        }
    }

    private void startArchiveTreePicker(List<File> files) {
        pendingArchiveTreeFiles = new ArrayList<>(files);
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(i, REQ_ARCHIVE_TREE);
        } catch (Throwable e) {
            pendingArchiveTreeFiles = null;
            toast("无法打开系统文件夹选择器：" + e.getClass().getSimpleName());
        }
    }

    private void handleArchiveTreeResult(int resultCode, Intent data) {
        final List<File> files = pendingArchiveTreeFiles;
        pendingArchiveTreeFiles = null;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            toast("已取消");
            return;
        }
        if (files == null || files.isEmpty()) {
            toast("没有可导出的压缩包");
            return;
        }
        final Uri treeUri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Throwable ignored) {
        }
        toast("正在保存 " + files.size() + " 个压缩包…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                int ok = 0;
                final List<String> failed = new ArrayList<>();
                String folderName = queryTreeDisplayName(treeUri);
                Set<String> used = queryTreeChildNames(treeUri);
                Uri parent = null;
                try {
                    parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri));
                } catch (Throwable ignored) {
                }
                for (int i = 0; i < files.size(); i++) {
                    File src = files.get(i);
                    Uri doc = null;
                    try {
                        if (src == null || !src.isFile() || src.length() <= 0) throw new Exception("压缩包已不存在");
                        if (parent == null) throw new Exception("无法访问所选文件夹");
                        String display = ArchiveBatchUtil.uniqueName(src.getName(), used);
                        doc = DocumentsContract.createDocument(getContentResolver(), parent, "application/zip", display);
                        if (doc == null) throw new Exception("无法创建目标文件");
                        InputStream in = null;
                        OutputStream out = null;
                        try {
                            in = new FileInputStream(src);
                            out = getContentResolver().openOutputStream(doc, "w");
                            if (out == null) throw new Exception("无法打开目标文件");
                            byte[] buf = new byte[32768];
                            int n;
                            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                            out.flush();
                        } finally {
                            if (in != null) try { in.close(); } catch (Throwable ignored) { }
                            if (out != null) try { out.close(); } catch (Throwable ignored) { }
                        }
                        ok++;
                    } catch (Throwable t) {
                        if (doc != null) {
                            try {
                                DocumentsContract.deleteDocument(getContentResolver(), doc);
                            } catch (Throwable ignored) {
                                try { getContentResolver().delete(doc, null, null); } catch (Throwable ignored2) { }
                            }
                        }
                        failed.add(src != null ? src.getName() : "(未知)");
                    }
                }
                final int okF = ok;
                final String folderF = folderName;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing()) return;
                        handleArchiveTreeExportFinished(okF, files.size(), failed, folderF);
                    }
                });
            }
        }, "archive-tree-copy").start();
    }

    private Set<String> queryTreeChildNames(Uri treeUri) {
        Set<String> names = new HashSet<>();
        Cursor c = null;
        try {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
            c = getContentResolver().query(children,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null);
            if (c != null) {
                while (c.moveToNext()) {
                    String n = c.getString(0);
                    if (n != null) names.add(n.toLowerCase(Locale.ROOT));
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) { }
        }
        return names;
    }

    private String queryTreeDisplayName(Uri treeUri) {
        Cursor c = null;
        try {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
            c = getContentResolver().query(docUri,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                String n = c.getString(0);
                if (n != null && !n.trim().isEmpty()) return n.trim();
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Throwable ignored) { }
        }
        try {
            String id = DocumentsContract.getTreeDocumentId(treeUri);
            int slash = id.lastIndexOf('/');
            int colon = id.indexOf(':');
            String s = slash >= 0 ? id.substring(slash + 1) : (colon >= 0 ? id.substring(colon + 1) : id);
            if (s != null && !s.trim().isEmpty()) return s.trim();
        } catch (Throwable ignored) {
        }
        return "";
    }

    /** 多选「导入相册」：把多个独立单话 ZIP 原样另存到 SAF 文件夹（不合并）。 */
    private void handleArchiveTreeExportFinished(int ok, int total, List<String> failed, String folderName) {
        String where = folderName == null || folderName.isEmpty() ? "所选文件夹" : "「" + folderName + "」";
        if (failed == null || failed.isEmpty()) {
            toast("已保存 " + ok + " 个压缩包到" + where);
            return;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("已保存 ").append(ok).append(" 个，").append(failed.size()).append(" 个失败。");
        sb.append("\n\n失败列表：\n");
        for (int i = 0; i < failed.size() && i < 12; i++) sb.append("• ").append(failed.get(i)).append("\n");
        if (failed.size() > 12) sb.append("…\n");
        showSimpleAlert("保存完成（" + ok + " / " + total + "）", sb.toString().trim());
    }

    private void showSimpleAlert(String title, String message) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .show();
    }

    private void saveArchiveToSystem(DownloadStore.Batch b) {
        File f = ZipExportController.localFile(this, b.destUri);
        if (f == null || !f.isFile()) {
            toast("压缩包已不存在");
            reloadArchives();
            return;
        }
        pendingArchiveSaveFile = f;
        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/zip");
            i.putExtra(Intent.EXTRA_TITLE, f.getName());
            startActivityForResult(i, REQ_ARCHIVE_SAVE);
        } catch (Throwable e) {
            pendingArchiveSaveFile = null;
            toast("无法打开系统文件选择器：" + e.getClass().getSimpleName());
        }
    }

    private void handleArchiveSaveResult(int resultCode, Intent data) {
        final File src = pendingArchiveSaveFile;
        pendingArchiveSaveFile = null;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            toast("已取消保存");
            return;
        }
        if (src == null || !src.isFile()) {
            toast("压缩包已不存在");
            reloadArchives();
            return;
        }
        final Uri dst = data.getData();
        toast("正在保存压缩包…");
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                try (InputStream in = new FileInputStream(src);
                     OutputStream out = getContentResolver().openOutputStream(dst, "w")) {
                    if (out == null) throw new Exception("无法打开目标位置");
                    byte[] buf = new byte[32768];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    out.flush();
                    ok = true;
                } catch (Throwable t) {
                    try {
                        DocumentsContract.deleteDocument(getContentResolver(), dst);
                    } catch (Throwable ignored) {
                        try {
                            getContentResolver().delete(dst, null, null);
                        } catch (Throwable ignored2) {
                        }
                    }
                }
                final boolean result = ok;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        toast(result ? "已保存压缩包到所选位置" : "保存压缩包失败");
                    }
                });
            }
        }, "archive-copy").start();
    }

    private void shareArchive(DownloadStore.Batch b) {
        File f = ZipExportController.localFile(this, b.destUri);
        if (f == null || !f.isFile()) {
            toast("压缩包已不存在");
            reloadArchives();
            return;
        }
        Uri uri = archiveExportUri(f.getName());
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("application/zip");
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, f.getName());
        send.setClipData(ClipData.newRawUri(f.getName(), uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(Intent.createChooser(send, "分享压缩包"));
        } catch (ActivityNotFoundException e) {
            toast("没有可用于接收压缩包的应用");
        } catch (Throwable e) {
            toast("分享失败");
        }
    }

    private Uri archiveExportUri(String fileName) {
        return new Uri.Builder()
                .scheme("content")
                .authority("com.doubao.imagegrab.files")
                .appendPath("exports")
                .appendPath(fileName)
                .build();
    }

    /**
     * 调用漫藏 V1（显式 Intent + ClipData + 临时读授权）把软件内单话 ZIP 送入漫藏。
     * 规范：Intent.data / Intent.type 必须为空；不使用 FLAG_ACTIVITY_NEW_TASK；等待 Activity Result 回执。
     */
    private void sendArchiveToMancang(DownloadStore.Batch b) {
        if (pendingMancangRequestId != null) {
            toast("正在等待漫藏返回上一次导入结果");
            return;
        }
        File f = ZipExportController.localFile(this, b.destUri);
        if (f == null || !f.isFile() || f.length() <= 0) {
            toast("压缩包已不存在");
            reloadArchives();
            return;
        }
        Uri uri = archiveExportUri(f.getName());
        String requestId = UUID.randomUUID().toString();
        String chapter = chapterTitleFromZip(f.getName());
        try {
            Intent request = MancangV1.request(MancangV1.PACKAGE, uri, requestId, null, chapter);
            pendingMancangRequestId = requestId;
            pendingMancangArchiveName = f.getName();
            pendingMancangKind = MANCANG_KIND_V1;
            try {
                startActivityForResult(request, REQ_MANCANG_IMPORT);
            } catch (ActivityNotFoundException productionMissing) {
                // 仅安装漫藏调试版时按文档切换到 com.mancang.shelf.debug（其余类名、Action、字段不变）。
                Intent debugRequest = MancangV1.request(MancangV1.DEBUG_PACKAGE, uri, requestId, null, chapter);
                startActivityForResult(debugRequest, REQ_MANCANG_IMPORT);
            }
        } catch (ActivityNotFoundException e) {
            clearPendingMancang();
            toast("未找到漫藏 3.0 导入入口，请安装或升级漫藏");
        } catch (SecurityException e) {
            clearPendingMancang();
            toast("无法授权漫藏读取压缩包，请重试");
        } catch (IllegalArgumentException e) {
            clearPendingMancang();
            toast("压缩包地址无效，无法导入漫藏");
        } catch (Throwable e) {
            clearPendingMancang();
            toast("无法打开漫藏：" + e.getClass().getSimpleName());
        }
    }

    private static String chapterTitleFromZip(String fileName) {
        if (fileName == null) return null;
        String s = fileName.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".zip")) s = s.substring(0, s.length() - 4).trim();
        else if (lower.endsWith(".cbz")) s = s.substring(0, s.length() - 4).trim();
        return s.isEmpty() ? null : s;
    }

    private void handleMancangImportResult(int resultCode, Intent data) {
        String expectedId = pendingMancangRequestId;
        String archiveName = pendingMancangArchiveName;
        clearPendingMancang();
        MancangV1.Reply reply = MancangV1.readReply(resultCode, data, expectedId);
        if (reply == null) {
            toast("漫藏导入结果未确认，请在漫藏中核对" + (archiveName == null ? "" : "：" + archiveName));
            return;
        }
        String status = reply.status;
        if ("imported".equals(status)) {
            toast("已导入漫藏 " + reply.imageCount + " 张图片");
        } else if ("cancelled".equals(status)) {
            toast("已取消导入漫藏");
        } else if ("duplicate".equals(status)) {
            toast("漫藏中已有相同内容，未新增章节");
        } else if ("invalid_input".equals(status)) {
            toast("漫藏无法接收该文件：仅支持单话 ZIP / CBZ");
        } else if ("permission_denied".equals(status)) {
            toast("漫藏没有读取压缩包的权限，请重新导入");
        } else if ("insufficient_space".equals(status)) {
            toast("设备存储空间不足，请清理空间后在漫藏重试");
        } else if ("busy".equals(status)) {
            toast("漫藏正在处理上一次导入，请稍后再试");
        } else if ("failed".equals(status)) {
            toast("漫藏导入失败，请检查压缩包内容");
        } else {
            toast("漫藏导入结果未确认，请在漫藏中核对");
        }
    }

    /** 处理漫藏 V2 批量追加回执（v1.9.0）：严格校验结果码、状态、计数与 REQUEST_ID，未确认时不自动重试。 */
    private void handleMancangAppendResult(int resultCode, Intent data) {
        String expectedId = pendingMancangRequestId;
        String summary = pendingMancangArchiveName;
        clearPendingMancang();
        MancangV2.Reply reply = MancangV2.readReply(resultCode, data, expectedId);
        if (reply == null) {
            String msg = "没有收到漫藏返回的可信追加结果（请求可能被系统中断，或在漫藏预览 / 结果页未正常返回）。\n\n";
            if (summary != null && !summary.isEmpty()) msg += "本次压缩包：" + summary + "\n\n";
            msg += "请先回到漫藏核对目标作品末尾是否出现了本次章节；确认没有写入后再手动重试，不要直接重复发送同一批文件。";
            showSimpleAlert("追加结果未确认", msg);
            return;
        }
        String status = reply.status;
        String message = reply.message == null ? "" : reply.message.trim();
        String tail = message.isEmpty() ? "" : "\n\n漫藏提示：" + message;
        if ("imported".equals(status)) {
            StringBuilder sb = new StringBuilder();
            sb.append("新增 ").append(reply.chapterCount).append(" 话 · ").append(reply.imageCount).append(" 张图片");
            if (reply.skippedChapters > 0) {
                sb.append("\n跳过与现有章节内容完全相同的章节 ").append(reply.skippedChapters).append(" 话");
            }
            sb.append(tail);
            showSimpleAlert("已追加到漫藏", sb.toString());
        } else if ("duplicate".equals(status)) {
            String msg = "所选章节均与目标作品现有章节内容完全相同，全部跳过，未新增章节。\n\n跳过重复章节 "
                    + reply.skippedChapters + " 话。" + tail;
            showSimpleAlert("章节已存在，未重复追加", msg);
        } else if ("cancelled".equals(status)) {
            toast("已取消追加章节");
        } else if ("invalid_input".equals(status)) {
            showSimpleAlert("漫藏无法追加这些压缩包",
                    message.isEmpty() ? "请确认压缩包是有效的单话 ZIP / CBZ，且目标书名无误；一次最多 200 个。" : message);
        } else if ("busy".equals(status)) {
            showSimpleAlert("漫藏正忙",
                    message.isEmpty() ? "已有另一份外部导入正在处理，请等它完成后再重新发起追加。" : message);
        } else if ("permission_denied".equals(status)) {
            showSimpleAlert("漫藏没有读取权限",
                    message.isEmpty() ? "请回到本应用重新发起追加，以重新授权读取压缩包。" : message);
        } else if ("insufficient_space".equals(status)) {
            showSimpleAlert("存储空间不足",
                    message.isEmpty() ? "请清理设备存储空间后在漫藏重试。" : message);
        } else if ("failed".equals(status)) {
            showSimpleAlert("漫藏追加失败",
                    message.isEmpty() ? "压缩包未写入，请检查文件后在漫藏重试。" : message);
        } else {
            showSimpleAlert("追加结果未确认", "没有收到可识别的漫藏回执，请回到漫藏核对书库后再决定是否重试。");
        }
    }

    /** 处理漫藏 V3 一键定位导入回执（v1.13.0）：回执字段与 V2 一致，严格校验结果码、状态、计数与 REQUEST_ID。 */
    private void handleMancangOneClickResult(int resultCode, Intent data) {
        String expectedId = pendingMancangRequestId;
        String summary = pendingMancangArchiveName;
        clearPendingMancang();
        MancangV2.Reply reply = MancangV3.readReply(resultCode, data, expectedId);
        if (reply == null) {
            String msg = "没有收到漫藏返回的可信定位导入结果（请求可能被系统中断，或在漫藏预览 / 结果页未正常返回）。\n\n";
            if (summary != null && !summary.isEmpty()) msg += "本次压缩包：" + summary + "\n\n";
            msg += "请先回到漫藏核对目标作品的空位与章节顺序；确认没有写入后再手动重试，不要直接重复发送同一批文件。";
            showSimpleAlert("定位导入结果未确认", msg);
            return;
        }
        String status = reply.status;
        String message = reply.message == null ? "" : reply.message.trim();
        String tail = message.isEmpty() ? "" : "\n\n漫藏提示：" + message;
        if ("imported".equals(status)) {
            StringBuilder sb = new StringBuilder();
            sb.append("新增 ").append(reply.chapterCount).append(" 话 · ").append(reply.imageCount).append(" 张图片");
            if (reply.skippedChapters > 0) {
                sb.append("\n跳过与现有章节内容完全相同的章节 ").append(reply.skippedChapters).append(" 话");
            }
            sb.append(tail);
            showSimpleAlert("已定位导入到漫藏", sb.toString());
        } else if ("duplicate".equals(status)) {
            String msg = "所选章节均与目标作品现有章节内容完全相同，全部跳过，未新增章节。\n\n跳过重复章节 "
                    + reply.skippedChapters + " 话。" + tail;
            showSimpleAlert("章节已存在，未重复导入", msg);
        } else if ("cancelled".equals(status)) {
            toast("已取消定位导入");
        } else if ("invalid_input".equals(status)) {
            showSimpleAlert("漫藏无法定位导入这些压缩包",
                    message.isEmpty() ? "请确认压缩包是有效的单话 ZIP / CBZ，且文件名带有明确话号（如 第05话.zip / 008.zip）；一次最多 200 个。" : message);
        } else if ("busy".equals(status)) {
            showSimpleAlert("漫藏正忙",
                    message.isEmpty() ? "已有另一份外部导入正在处理，请等它完成后再重新发起定位导入。" : message);
        } else if ("permission_denied".equals(status)) {
            showSimpleAlert("漫藏没有读取权限",
                    message.isEmpty() ? "请回到本应用重新发起定位导入，以重新授权读取压缩包。" : message);
        } else if ("insufficient_space".equals(status)) {
            showSimpleAlert("存储空间不足",
                    message.isEmpty() ? "请清理设备存储空间后在漫藏重试。" : message);
        } else if ("failed".equals(status)) {
            showSimpleAlert("漫藏定位导入失败",
                    message.isEmpty() ? "压缩包未写入，请检查压缩包与目标作品后在漫藏重试。" : message);
        } else {
            showSimpleAlert("定位结果未确认", "没有收到可识别的漫藏回执，请回到漫藏核对书库后再决定是否重试。");
        }
    }

    private void confirmDeleteArchive(final DownloadStore.Batch b) {
        final File f = ZipExportController.localFile(this, b.destUri);
        if (f == null || !f.isFile()) {
            toast("压缩包已不存在");
            reloadArchives();
            return;
        }
        final String name = f.getName();
        final long size = f.length();
        new AlertDialog.Builder(this)
                .setTitle("删除软件内压缩包？")
                .setMessage("将删除 " + name + "（" + Util.humanSize(size) + "）。\n不会影响你已另外保存到相册/系统的文件。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (controller == null) return;
                        controller.deleteLocalArchive(b.id, new Runnable() {
                            @Override
                            public void run() {
                                toast("已删除软件内压缩包");
                                reloadArchives();
                            }
                        });
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private class ArchiveAdapter extends BaseAdapter {
        private List<DownloadStore.Batch> data = new ArrayList<>();

        boolean setData(List<DownloadStore.Batch> list) {
            List<DownloadStore.Batch> next = list == null ? new ArrayList<DownloadStore.Batch>() : list;
            if (data.size() == next.size()) {
                boolean same = true;
                for (int i = 0; i < data.size(); i++) {
                    DownloadStore.Batch a = data.get(i);
                    DownloadStore.Batch b = next.get(i);
                    if (a == b) continue;
                    if (a == null || b == null || a.id != b.id || a.total != b.total || a.success != b.success
                            || a.createdAt != b.createdAt || !TextUtils.equals(a.destUri, b.destUri)
                            || !TextUtils.equals(a.baseName, b.baseName)) {
                        same = false;
                        break;
                    }
                }
                if (same) return false;
            }
            data = next;
            notifyDataSetChanged();
            return true;
        }

        @Override
        public int getCount() {
            return data.size();
        }

        @Override
        public DownloadStore.Batch getItem(int position) {
            return data.get(position);
        }

        @Override
        public long getItemId(int position) {
            return data.get(position).id;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            ArchiveHolder h;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(8), dp(9), dp(10), dp(9));

                TextView mark = new TextView(MainActivity.this);
                mark.setGravity(Gravity.CENTER);
                mark.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
                mark.setTextColor(0xFF8E8E93);
                mark.setVisibility(View.GONE);
                row.addView(mark, new LinearLayout.LayoutParams(dp(30), WRAP));

                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                row.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1f));

                TextView title = new TextView(MainActivity.this);
                title.setTextColor(Color.WHITE);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                col.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));

                TextView meta = new TextView(MainActivity.this);
                meta.setTextColor(0xFF9A9AA0);
                meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                meta.setSingleLine(true);
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(MATCH, WRAP);
                mlp.topMargin = dp(2);
                col.addView(meta, mlp);

                TextView more = new TextView(MainActivity.this);
                more.setText("⋮");
                more.setTextColor(0xFF8E8E93);
                more.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
                more.setPadding(dp(10), 0, dp(2), 0);
                row.addView(more, new LinearLayout.LayoutParams(WRAP, WRAP));

                h = new ArchiveHolder();
                h.title = title;
                h.meta = meta;
                h.mark = mark;
                h.more = more;
                row.setTag(h);
                convertView = row;
            } else {
                h = (ArchiveHolder) convertView.getTag();
            }

            final DownloadStore.Batch b = data.get(position);
            final File f = ZipExportController.localFile(MainActivity.this, b.destUri);
            String name = f != null ? f.getName() : ZipExportController.localName(b.destUri);
            long size = f != null && f.isFile() ? f.length() : 0;
            h.title.setText(name.isEmpty() ? "未命名.zip" : name);
            SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
            h.meta.setText(b.success + " 张 · " + Util.humanSize(size) + " · " + fmt.format(new Date(b.createdAt)));
            final boolean exists = f != null && f.isFile() && f.length() > 0;
            boolean selected = archiveSelecting && archiveSelectedIds.contains(b.id);
            if (archiveSelecting) {
                h.mark.setVisibility(View.VISIBLE);
                h.more.setVisibility(View.GONE);
                if (archiveSelectionMulti) {
                    h.mark.setText(selected ? "☑" : "☐");
                } else {
                    h.mark.setText(selected ? "●" : "○");
                }
                h.mark.setTextColor(selected ? 0xFF4DA3FF : 0xFF8E8E93);
                convertView.setBackgroundColor(selected ? 0xFF202A3B : Color.TRANSPARENT);
                convertView.setAlpha((exists || !selected) ? 1f : 0.5f);
            } else {
                h.mark.setVisibility(View.GONE);
                h.more.setVisibility(View.VISIBLE);
                convertView.setBackgroundColor(Color.TRANSPARENT);
                convertView.setAlpha(1f);
            }
            convertView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (archiveSelecting) {
                        if (!exists) {
                            toast("压缩包已不存在");
                            reloadArchives();
                            return;
                        }
                        toggleArchiveSelection(b.id);
                    } else {
                        showArchiveActions(b);
                    }
                }
            });
            return convertView;
        }
    }

    // ==================== 内置浏览器：书签收藏与浏览记录 ====================

    private static class BrowserEntryHolder {
        TextView title;
        TextView url;
        TextView meta;
        Button del;
    }

    private void buildBrowserPanels(FrameLayout container) {
        bookmarksPanel = buildBrowserEntryPanel(container, false);
        historyPanel = buildBrowserEntryPanel(container, true);
    }

    private LinearLayout buildBrowserEntryPanel(FrameLayout container, final boolean historyMode) {
        final LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(0xF2151517);
        panel.setVisibility(View.GONE);
        panel.setClickable(true);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.parseColor("#1C1C1E"));
        header.setPadding(dp(12), dp(8), dp(8), dp(8));

        TextView title = new TextView(this);
        title.setText(historyMode ? "浏览记录" : "书签收藏");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.getPaint().setFakeBoldText(true);
        header.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));

        Button clearBtn = mkBtn("清空");
        clearBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClearBrowser(historyMode);
            }
        });
        addHeaderBtn(header, clearBtn);

        Button closeBtn = mkBtn("关闭");
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (historyMode) {
                    historyListBusy = false;
                    historyReloadPending = false;
                } else {
                    bookmarkListBusy = false;
                    bookmarkReloadPending = false;
                }
                panel.setVisibility(View.GONE);
                updateBookmarkUi();
            }
        });
        addHeaderBtn(header, closeBtn);
        panel.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));

        FrameLayout listWrap = new FrameLayout(this);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setBackgroundColor(0xFF151517);
        list.setVerticalScrollBarEnabled(false);
        list.setClipToPadding(false);
        list.setPadding(dp(4), dp(4), dp(4), dp(4));
        BrowserEntryAdapter adapter = new BrowserEntryAdapter(historyMode);
        list.setAdapter(adapter);
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {
                boolean busy = scrollState != SCROLL_STATE_IDLE;
                if (historyMode) {
                    historyListBusy = busy;
                    if (!busy && historyReloadPending) {
                        historyReloadPending = false;
                        reloadHistory();
                    }
                } else {
                    bookmarkListBusy = busy;
                    if (!busy && bookmarkReloadPending) {
                        bookmarkReloadPending = false;
                        reloadBookmarks();
                    }
                }
            }

            @Override
            public void onScroll(AbsListView view, int firstVisibleItem, int visibleItemCount, int totalItemCount) {
            }
        });
        listWrap.addView(list, new FrameLayout.LayoutParams(MATCH, MATCH));

        TextView emptyTv = new TextView(this);
        emptyTv.setTextColor(0xFF8E8E93);
        emptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        emptyTv.setGravity(Gravity.CENTER);
        emptyTv.setPadding(dp(24), dp(24), dp(24), dp(24));
        emptyTv.setText(historyMode ? "还没有浏览记录\n打开网页后会自动记录"
                : "还没有书签\n打开网页后点上方“☆ 收藏本页”即可收藏");
        listWrap.addView(emptyTv, new FrameLayout.LayoutParams(MATCH, MATCH));
        list.setEmptyView(emptyTv);
        panel.addView(listWrap, new LinearLayout.LayoutParams(MATCH, 0, 1f));

        if (historyMode) {
            historyTitleTv = title;
            historyList = list;
            historyEmptyTv = emptyTv;
            historyAdapter = adapter;
        } else {
            bookmarksTitleTv = title;
            bookmarksList = list;
            bookmarksEmptyTv = emptyTv;
            bookmarksAdapter = adapter;
        }
        container.addView(panel, new FrameLayout.LayoutParams(MATCH, MATCH));
        return panel;
    }

    private void hideBrowserPanels() {
        if (bookmarksPanel != null) bookmarksPanel.setVisibility(View.GONE);
        if (historyPanel != null) historyPanel.setVisibility(View.GONE);
        historyListBusy = false;
        bookmarkListBusy = false;
        historyReloadPending = false;
        bookmarkReloadPending = false;
        hideLoginPanelInternal();
    }

    // ==================== 登录助手面板与账号插件（v1.11.0） ====================

    private void buildLoginPanel(FrameLayout container) {
        loginPanel = new LinearLayout(this);
        loginPanel.setOrientation(LinearLayout.VERTICAL);
        loginPanel.setBackgroundColor(0xF2151517);
        loginPanel.setVisibility(View.GONE);
        loginPanel.setClickable(true);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(Color.parseColor("#1C1C1E"));
        header.setPadding(dp(12), dp(8), dp(8), dp(8));

        TextView title = new TextView(this);
        title.setText("登录助手");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        title.getPaint().setFakeBoldText(true);
        header.addView(title, new LinearLayout.LayoutParams(0, WRAP, 1f));

        Button manageBtn = mkBtn("管理账号");
        manageBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        manageBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openVaultManager(false);
            }
        });
        addHeaderBtn(header, manageBtn);

        Button closeBtn = mkBtn("关闭");
        closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideLoginPanelInternal();
            }
        });
        addHeaderBtn(header, closeBtn);
        loginPanel.addView(header, new LinearLayout.LayoutParams(MATCH, WRAP));

        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(14), dp(16), dp(18));

        loginPanelHostTv = new TextView(this);
        loginPanelHostTv.setTextColor(Color.WHITE);
        loginPanelHostTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        loginPanelHostTv.getPaint().setFakeBoldText(true);
        body.addView(loginPanelHostTv, new LinearLayout.LayoutParams(MATCH, WRAP));

        loginPanelStateTv = new TextView(this);
        loginPanelStateTv.setTextColor(0xFFB8B8BD);
        loginPanelStateTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        loginPanelStateTv.setLineSpacing(0, 1.2f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(MATCH, WRAP);
        slp.topMargin = dp(8);
        body.addView(loginPanelStateTv, slp);

        loginCollectBtn = mkBtn("收录当前网站");
        loginCollectBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        loginCollectBtn.setAllCaps(false);
        loginCollectBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        styleCollectActionButton(loginCollectBtn, true);
        loginCollectBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openVaultManager(true);
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, WRAP);
        clp.topMargin = dp(12);
        body.addView(loginCollectBtn, clp);

        loginAccountList = new LinearLayout(this);
        loginAccountList.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams allp = new LinearLayout.LayoutParams(MATCH, WRAP);
        allp.topMargin = dp(10);
        body.addView(loginAccountList, allp);

        loginPanelHintTv = new TextView(this);
        loginPanelHintTv.setTextColor(0xFF9A9AA0);
        loginPanelHintTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        loginPanelHintTv.setLineSpacing(0, 1.2f);
        loginPanelHintTv.setText("提示：若当前已登录，会先退出并切换到你点的账号。\n"
                + "· 账号插件只在内置浏览器中生效，只对 HTTPS 且主机一致的页面自动填写；不会读取或导出 Cookie。\n"
                + "· 采用通用文字识别（底部「我 / 我的」、顶部「登录 / 立即登录」、「退出登录」、密码登录表单）；找不到或候选不唯一、出现验证码/协议确认时会停下并提示，需要你手动完成。\n"
                + "· 自动切换只执行一次，不自动重试；已保存图片、ZIP、下载任务不受影响。");
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(MATCH, WRAP);
        hlp.topMargin = dp(14);
        body.addView(loginPanelHintTv, hlp);

        sv.addView(body, new ScrollView.LayoutParams(MATCH, WRAP));
        loginPanel.addView(sv, new LinearLayout.LayoutParams(MATCH, 0, 1f));
        container.addView(loginPanel, new FrameLayout.LayoutParams(MATCH, MATCH));
    }

    private void hideLoginPanelInternal() {
        if (loginPanel != null) loginPanel.setVisibility(View.GONE);
    }

    private String currentPageUrl() {
        String u = webView == null ? null : webView.getUrl();
        if (u == null || u.isEmpty() || "about:blank".equals(u)) u = currentRef;
        return u == null ? "" : u;
    }

    private void onAccountToolbarClick() {
        if (loginAssistant != null && loginAssistant.isRunning()) {
            toast("账号切换正在进行中，请稍候");
            return;
        }
        hideKeyboard();
        showLoginPanel();
    }

    /** 直接打开登录助手面板；未收录 / HTTP / 已收录状态由 refreshLoginPanelUi 按当前页面判断。 */
    private void showLoginPanel() {
        hideKeyboard();
        closePicker();
        dlPanel.setVisibility(View.GONE);
        hideBrowserPanels();
        hideArchivePanel();
        hideCollectPanel();
        if (loginPanel == null) return;
        // 打开登录助手时收掉上一次切换留下的状态条，避免旧提示占位/误导
        if (loginAssistant != null && !loginAssistant.isRunning() && loginStatusBar != null) {
            loginStatusBar.setVisibility(View.GONE);
        }
        loginPanel.setVisibility(View.VISIBLE);
        refreshLoginPanelUi();
    }

    private void refreshLoginPanelUi() {
        if (loginPanel == null || loginPanel.getVisibility() != View.VISIBLE) return;
        if (loginAccountList == null || loginPanelStateTv == null || loginPanelHostTv == null) return;
        loginAccountList.removeAllViews();
        loginCollectBtn.setVisibility(View.GONE);
        String url = currentPageUrl();
        String host = VaultStore.hostFromWebUrl(url);
        loginPanelHost = host == null ? "" : host;
        if (host == null) {
            loginPanelHostTv.setText("当前页面不是网页");
            loginPanelStateTv.setText("请先在内置浏览器打开一个网页（http / https），再使用「账号」。");
            return;
        }
        VaultStore.Site site;
        try {
            site = vaultStore.findSiteByHost(host);
        } catch (VaultStore.VaultException e) {
            loginPanelHostTv.setText("当前网站：" + host);
            loginPanelStateTv.setText(e.getMessage());
            return;
        }
        boolean https = VaultStore.isHttpsUrl(url);
        if (!https) {
            loginPanelHostTv.setText("当前网站：" + host);
            if (site != null) {
                loginPanelStateTv.setText("当前是 HTTP 页面，不能自动填写账号。\n请先在地址栏打开该网站的 HTTPS 页面（https://" + host + "），再选择账号。");
            } else {
                loginPanelStateTv.setText("当前是 HTTP 页面，尚未收录这个网站。\n自动登录只支持 HTTPS 页面；可先收录网站并到账号管家录入账号。");
                loginCollectBtn.setVisibility(View.VISIBLE);
            }
            return;
        }
        if (site == null) {
            loginPanelHostTv.setText("当前网站：" + host);
            loginPanelStateTv.setText("未收录这个网站。\n可先「收录当前网站」并到账号管家添加账号；未收录时不会读取页面账号信息，也不会自动填表。");
            loginCollectBtn.setVisibility(View.VISIBLE);
            return;
        }
        loginPanelHostTv.setText("当前网站：" + host + "（" + site.name + "）");
        if (!SiteAdapters.isSupported(site.host)) {
            loginPanelStateTv.setText("已收录，本版本暂不支持自动登录。\n仍可点右上角「管理账号」管理这个网站的账号。");
            return;
        }
        List<VaultStore.Account> accounts;
        try {
            accounts = vaultStore.listAccounts(site.id);
        } catch (VaultStore.VaultException e) {
            loginPanelStateTv.setText(e.getMessage());
            return;
        }
        final VaultStore.Site fSite = site;
        if (accounts.isEmpty()) {
            loginPanelStateTv.setText("这个网站还没有账号。\n请点右上角「管理账号」添加账号和密码。");
            return;
        }
        loginPanelStateTv.setText("选择一个账号：\n若当前已登录，会先退出并切换到你点的账号。");
        for (final VaultStore.Account a : accounts) {
            Button row = mkBtn((a.label == null || a.label.isEmpty() ? "账号" : a.label)
                    + "    " + (a.decryptFailed ? "无法解密，请到账号管家重录" : a.account));
            row.setAllCaps(false);
            row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
            row.setPadding(dp(12), dp(10), dp(12), dp(10));
            row.setEnabled(!a.decryptFailed);
            row.setAlpha(a.decryptFailed ? 0.55f : 1f);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startAccountSwitch(fSite, a);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
            lp.topMargin = dp(8);
            loginAccountList.addView(row, lp);
        }
    }

    private void openVaultManager(boolean prefill) {
        Intent i = new Intent(this, VaultActivity.class);
        if (prefill) {
            String url = currentPageUrl();
            if (!VaultStore.isHttpsUrl(url) && VaultStore.hostFromWebUrl(url) == null) {
                toast("请先打开一个 http / https 网页");
                return;
            }
            String title = "";
            try {
                title = webView != null && webView.getTitle() != null ? webView.getTitle().trim() : "";
            } catch (Throwable ignored) {
            }
            if (title.isEmpty()) title = VaultStore.hostFromWebUrl(url);
            if (title != null && title.length() > VaultStore.MAX_SITE_NAME) {
                title = title.substring(0, VaultStore.MAX_SITE_NAME);
            }
            i.putExtra(VaultActivity.EXTRA_PREFILL_URL, url);
            i.putExtra(VaultActivity.EXTRA_PREFILL_NAME, title == null ? "" : title);
        }
        hideLoginPanelInternal();
        try {
            startActivity(i);
        } catch (Throwable t) {
            toast("无法打开账号管家：" + t.getClass().getSimpleName());
        }
    }

    private void startAccountSwitch(VaultStore.Site site, VaultStore.Account account) {
        if (loginAssistant == null) return;
        if (loginAssistant.isRunning()) {
            toast("账号切换正在进行中，请稍候");
            return;
        }
        hideKeyboard();
        hideLoginPanelInternal();
        hideBrowserPanels();
        closePicker();
        dlPanel.setVisibility(View.GONE);
        hideArchivePanel();
        hideCollectPanel();
        stopScroll();
        if (scanner != null && scanner.isScanning()) scanner.cancel();
        if (loginStatusBar != null) {
            loginStatusBar.setVisibility(View.VISIBLE);
            loginStatusTv.setText("正在准备切换账号…");
            loginStatusActionBtn.setText("取消");
        }
        loginAssistant.start(site, account);
    }

    @Override
    public void onLoginStatusChanged(String message, boolean running) {
        if (loginStatusBar == null) return;
        loginStatusBar.setVisibility(View.VISIBLE);
        loginStatusTv.setText(message);
        loginStatusActionBtn.setText(running ? "取消" : "关闭");
    }

    @Override
    public void onLoginFinished(boolean success, String message) {
        if (loginStatusBar == null) return;
        loginStatusBar.setVisibility(View.VISIBLE);
        loginStatusTv.setText(message);
        loginStatusActionBtn.setText("关闭");
    }

    private void showBookmarksPanel() {
        hideKeyboard();
        closePicker();
        dlPanel.setVisibility(View.GONE);
        hideArchivePanel();
        hideCollectPanel();
        boolean wasVisible = bookmarksPanel != null && bookmarksPanel.getVisibility() == View.VISIBLE;
        hideBrowserPanels();
        reloadBookmarks();
        bookmarksPanel.setVisibility(View.VISIBLE);
        if (!wasVisible && bookmarksList != null && bookmarksAdapter != null && bookmarksAdapter.getCount() > 0) {
            bookmarksList.setSelection(0);
        }
    }

    private void showHistoryPanel() {
        hideKeyboard();
        closePicker();
        dlPanel.setVisibility(View.GONE);
        hideArchivePanel();
        hideCollectPanel();
        boolean wasVisible = historyPanel != null && historyPanel.getVisibility() == View.VISIBLE;
        hideBrowserPanels();
        reloadHistory();
        historyPanel.setVisibility(View.VISIBLE);
        if (!wasVisible && historyList != null && historyAdapter != null && historyAdapter.getCount() > 0) {
            historyList.setSelection(0);
        }
    }

    private void reloadBookmarks() {
        if (browserStore == null || bookmarksAdapter == null) return;
        if (bookmarkListBusy) {
            bookmarkReloadPending = true;
            return;
        }
        List<BrowserStore.Entry> list = browserStore.listBookmarks();
        int anchorPos = 0;
        int anchorTop = 0;
        boolean hasAnchor = false;
        if (bookmarksList != null && bookmarksPanel != null
                && bookmarksPanel.getVisibility() == View.VISIBLE && bookmarksList.getChildCount() > 0) {
            anchorPos = bookmarksList.getFirstVisiblePosition();
            anchorTop = bookmarksList.getChildAt(0).getTop();
            hasAnchor = anchorPos > 0 || anchorTop != 0;
        }
        boolean changed = bookmarksAdapter.setData(list);
        bookmarksTitleTv.setText("书签收藏（" + list.size() + "）");
        if (changed && hasAnchor && bookmarksList != null) {
            bookmarksList.setSelectionFromTop(anchorPos, anchorTop);
        }
    }

    private void reloadHistory() {
        if (browserStore == null || historyAdapter == null) return;
        if (historyListBusy) {
            historyReloadPending = true;
            return;
        }
        List<BrowserStore.Entry> list = browserStore.listHistory(1000);
        int anchorPos = 0;
        int anchorTop = 0;
        boolean hasAnchor = false;
        if (historyList != null && historyPanel != null
                && historyPanel.getVisibility() == View.VISIBLE && historyList.getChildCount() > 0) {
            anchorPos = historyList.getFirstVisiblePosition();
            anchorTop = historyList.getChildAt(0).getTop();
            hasAnchor = anchorPos > 0 || anchorTop != 0;
        }
        boolean changed = historyAdapter.setData(list);
        historyTitleTv.setText("浏览记录（" + list.size() + "）");
        if (changed && hasAnchor && historyList != null) {
            historyList.setSelectionFromTop(anchorPos, anchorTop);
        }
    }

    private void toggleBookmarkCurrentPage() {
        if (browserStore == null) return;
        String url = currentRef;
        if (!BrowserStore.isWebUrl(url)) {
            String wu = webView.getUrl();
            if (BrowserStore.isWebUrl(wu)) url = wu;
        }
        if (!BrowserStore.isWebUrl(url)) {
            toast("请先打开一个网页");
            return;
        }
        if (browserStore.isBookmarked(url)) {
            browserStore.removeBookmark(url);
            toast("已取消收藏");
        } else {
            String title = currentTitle;
            if (title == null || title.trim().isEmpty()) {
                String wt = webView.getTitle();
                title = wt == null ? "" : wt.trim();
            }
            browserStore.addBookmark(url, title);
            toast("已收藏本页");
        }
        updateBookmarkUi();
        if (bookmarksPanel != null && bookmarksPanel.getVisibility() == View.VISIBLE) reloadBookmarks();
    }

    private void updateBookmarkUi() {
        if (bookmarkToggleBtn == null) return;
        boolean marked = browserStore != null && BrowserStore.isWebUrl(currentRef)
                && browserStore.isBookmarked(currentRef);
        bookmarkToggleBtn.setText(marked ? "★ 已收藏" : "☆ 收藏本页");
        bookmarkToggleBtn.setTextColor(marked ? 0xFFFFD60A : Color.WHITE);
    }

    private void recordBrowserVisit(String url) {
        if (browserStore == null || !BrowserStore.isWebUrl(url)) return;
        String title = currentTitle;
        if (title == null || title.trim().isEmpty()) {
            String wt = webView.getTitle();
            title = wt == null ? "" : wt.trim();
        }
        browserStore.recordVisit(url, title);
        if (historyPanel != null && historyPanel.getVisibility() == View.VISIBLE) reloadHistory();
    }

    private void openBrowserUrl(String url) {
        if (!BrowserStore.isWebUrl(url)) {
            toast("链接无效");
            return;
        }
        hideKeyboard();
        hideBrowserPanels();
        hideArchivePanel();
        closePicker();
        dlPanel.setVisibility(View.GONE);
        stopScroll();
        urlInput.setText(url);
        webView.loadUrl(url);
    }

    private void deleteBrowserEntry(boolean historyMode, BrowserStore.Entry e) {
        if (browserStore == null || e == null) return;
        if (historyMode) {
            browserStore.deleteHistory(e.id);
            toast("已删除该条浏览记录");
            reloadHistory();
        } else {
            browserStore.removeBookmark(e.url);
            toast("已删除书签");
            updateBookmarkUi();
            reloadBookmarks();
        }
    }

    private void confirmClearBrowser(final boolean historyMode) {
        if (browserStore == null) return;
        final int n = historyMode ? browserStore.historyCount() : browserStore.bookmarkCount();
        if (n == 0) {
            toast(historyMode ? "还没有浏览记录" : "还没有书签");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(historyMode ? "清空浏览记录？" : "清空全部书签？")
                .setMessage(historyMode
                        ? "将删除全部 " + n + " 条浏览记录，操作不可撤销。"
                        : "将删除全部 " + n + " 个书签，操作不可撤销。")
                .setPositiveButton("确认清空", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (historyMode) {
                            browserStore.clearHistory();
                            reloadHistory();
                            toast("已清空浏览记录");
                        } else {
                            browserStore.clearBookmarks();
                            reloadBookmarks();
                            updateBookmarkUi();
                            toast("已清空书签");
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private String formatBrowserTime(long ts) {
        if (ts <= 0) return "";
        Calendar now = Calendar.getInstance();
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ts);
        boolean sameDay = now.get(Calendar.YEAR) == c.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == c.get(Calendar.DAY_OF_YEAR);
        boolean sameYear = now.get(Calendar.YEAR) == c.get(Calendar.YEAR);
        String pattern = sameDay ? "'今天' HH:mm" : (sameYear ? "MM-dd HH:mm" : "yyyy-MM-dd HH:mm");
        return new SimpleDateFormat(pattern, Locale.US).format(new Date(ts));
    }

    private class BrowserEntryAdapter extends BaseAdapter {
        private final boolean historyMode;
        private List<BrowserStore.Entry> data = new ArrayList<>();

        BrowserEntryAdapter(boolean historyMode) {
            this.historyMode = historyMode;
        }

        boolean setData(List<BrowserStore.Entry> list) {
            List<BrowserStore.Entry> next = list == null ? new ArrayList<BrowserStore.Entry>() : list;
            if (data.size() == next.size()) {
                boolean same = true;
                for (int i = 0; i < data.size(); i++) {
                    BrowserStore.Entry a = data.get(i);
                    BrowserStore.Entry b = next.get(i);
                    if (a == b) continue;
                    if (a == null || b == null || a.id != b.id || a.time != b.time || a.visits != b.visits
                            || !TextUtils.equals(a.url, b.url) || !TextUtils.equals(a.title, b.title)) {
                        same = false;
                        break;
                    }
                }
                if (same) return false;
            }
            data = next;
            notifyDataSetChanged();
            return true;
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
            return data.get(position).id;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            BrowserEntryHolder h;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(10), dp(9), dp(8), dp(9));

                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                row.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1f));

                TextView title = new TextView(MainActivity.this);
                title.setTextColor(Color.WHITE);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                title.setSingleLine(true);
                title.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));

                TextView url = new TextView(MainActivity.this);
                url.setTextColor(0xFF8E8E93);
                url.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                url.setSingleLine(true);
                url.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(MATCH, WRAP);
                ulp.topMargin = dp(2);
                col.addView(url, ulp);

                TextView meta = new TextView(MainActivity.this);
                meta.setTextColor(0xFF9A9AA0);
                meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                meta.setSingleLine(true);
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(MATCH, WRAP);
                mlp.topMargin = dp(2);
                col.addView(meta, mlp);

                Button del = mkBtn("删除");
                del.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                del.setPadding(dp(8), dp(4), dp(8), dp(4));
                del.setFocusable(false);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(WRAP, WRAP);
                dlp.leftMargin = dp(8);
                row.addView(del, dlp);

                h = new BrowserEntryHolder();
                h.title = title;
                h.url = url;
                h.meta = meta;
                h.del = del;
                row.setTag(h);
                convertView = row;
            } else {
                h = (BrowserEntryHolder) convertView.getTag();
            }

            final BrowserStore.Entry e = data.get(position);
            String titleText = e.title == null || e.title.trim().isEmpty() ? e.url : e.title;
            h.title.setText(titleText);
            h.url.setText(e.url);
            if (historyMode) {
                h.meta.setText(formatBrowserTime(e.time) + (e.visits > 1 ? " · 访问 " + e.visits + " 次" : ""));
            } else {
                h.meta.setText("收藏于 " + formatBrowserTime(e.time));
            }
            convertView.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openBrowserUrl(e.url);
                }
            });
            h.del.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    deleteBrowserEntry(historyMode, e);
                }
            });
            return convertView;
        }
    }

    private void addToolBtn(FlowLayout row, Button b, int rightMargin) {
        ViewGroup.MarginLayoutParams lp = new ViewGroup.MarginLayoutParams(WRAP, dp(34));
        lp.rightMargin = rightMargin;
        lp.topMargin = dp(1);
        lp.bottomMargin = dp(1);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setPadding(dp(9), dp(3), dp(9), dp(3));
        row.addView(b, lp);
    }

    private void addToolBtn(LinearLayout row, Button b, int rightMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        lp.rightMargin = rightMargin;
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setPadding(dp(4), dp(4), dp(4), dp(4));
        row.addView(b, lp);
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
        closePicker();
        hideBrowserPanels();
        hideArchivePanel();
        hideCollectPanel();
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
    public void onScanResult(List<ImageItem> items, String ref, String title) {
        if (ref != null && !ref.isEmpty()) currentRef = ref;
        String t = title;
        if (t == null || t.trim().isEmpty()) {
            String wt = webView.getTitle();
            t = wt == null ? "" : wt;
        }
        pageTitle = t;
        if (t != null && !t.trim().isEmpty() && (currentTitle == null || currentTitle.isEmpty())) {
            currentTitle = t.trim();
        }
        String saved = loadSelectionState(ref != null && !ref.isEmpty() ? ref : currentRef);
        pickerCollectMode = false;
        if (thumbs != null) thumbs.setReferer(currentRef);
        int restored = selection.load(items, saved);
        if (selection.size() == 0) {
            if (widthController != null) widthController.reset(null);
            toast("没有发现可下载的图片，试试先点“自动滚动”加载图片");
            return;
        }
        resetPickerTransientState();
        if (widthController != null) widthController.reset(selection.all());
        dlPanel.setVisibility(View.GONE);
        hideBrowserPanels();
        hideArchivePanel();
        hideCollectPanel();
        refreshView();
        pickerPanel.setVisibility(View.VISIBLE);
        grid.setSelection(0);
        updatePickerProgressStatus();
        if (restored > 0) toast("已恢复上次的选择（" + restored + " 张）并保留自定义顺序");
    }

    @Override
    public void onScanError(String message) {
        toast(message);
    }

    private void updateHeader() {
        int sel = selection.selectedCount();
        int total = selection.size();
        countTv.setText("共 " + total + " 张");
        selectedTv.setText("已选择 " + sel + " 张");
        sortBtn.setText(activeOrderLabel() + " ▼");
        selectAllBtn.setText(sel == total && total > 0 ? "取消全选" : "全选");
        filterBtn.setText(selection.isShowSelectedOnly() ? "仅看已选 ▼" : "筛选 ▼");
        boolean hasTotal = total > 0;
        setEnabledAlpha(selectAllBtn, hasTotal);
        setEnabledAlpha(invertBtn, hasTotal);
        setEnabledAlpha(sortBtn, hasTotal);
        setEnabledAlpha(filterBtn, hasTotal);
        setEnabledAlpha(rangeSelectBtn, hasTotal);
        setEnabledAlpha(widthGroupBtn, hasTotal);
        styleToggleButton(rangeSelectBtn, rangeSelecting);
        styleToggleButton(groupRangeBtn, rangeSelecting);
        boolean has = sel > 0;
        setEnabledAlpha(reorderBtn, has);
        setEnabledAlpha(saveAlbumBtn, has);
        setEnabledAlpha(saveZipBtn, has);
        if (inGroupView) updateGroupInfo();
    }

    private void styleToggleButton(Button b, boolean active) {
        if (b == null) return;
        GradientDrawable g = new GradientDrawable();
        g.setColor(active ? 0xFF0A84FF : 0xFF2A2A2D);
        g.setCornerRadius(dp(8));
        b.setBackground(g);
        b.setTextColor(Color.WHITE);
    }

    private void updateRangeButtons() {
        styleToggleButton(rangeSelectBtn, rangeSelecting);
        styleToggleButton(groupRangeBtn, rangeSelecting);
    }

    private void setEnabledAlpha(Button b, boolean enabled) {
        if (b == null) return;
        b.setEnabled(enabled);
        b.setAlpha(enabled ? 1f : 0.4f);
    }

    private void toggleSelectAll() {
        clearRangeInteraction();
        int sel = selection.selectedCount();
        if (sel == selection.size() && selection.size() > 0) {
            selection.selectNone();
        } else {
            selection.selectAll();
        }
        afterSelectionChanged();
    }

    private void afterSelectionChanged() {
        refreshView();
        saveSelectionState();
        if (widthPanel != null && widthPanel.getVisibility() == View.VISIBLE) refreshWidthPanel();
        updatePickerProgressStatus();
    }

    private void refreshView() {
        if (inGroupView) {
            refreshGroupView(true);
            return;
        }
        viewItems = selection.viewList();
        adapter.notifyDataSetChanged();
        updateHeader();
    }

    private void refreshVisibleItems() {
        int first = grid.getFirstVisiblePosition();
        int childCount = grid.getChildCount();
        for (int i = 0; i < childCount; i++) {
            View child = grid.getChildAt(i);
            int pos = first + i;
            if (pos < 0 || pos >= viewItems.size()) continue;
            Object tag = child.getTag();
            if (tag instanceof Item) {
                bindBasic((Item) tag, viewItems.get(pos));
            }
        }
    }

    private void cancelInvisibleThumbs() {
        if (thumbs == null || grid == null) return;
        int first = grid.getFirstVisiblePosition();
        int last = grid.getLastVisiblePosition();
        Set<String> visible = new HashSet<>();
        for (int i = Math.max(0, first); i <= Math.min(viewItems.size() - 1, last); i++) {
            visible.add(viewItems.get(i).url);
        }
        thumbs.cancelExcept(visible);
    }

    // ==================== 首尾连选（v1.6.0） ====================

    private void resetPickerTransientState() {
        rangeSelecting = false;
        rangeStart = null;
        updateRangeButtons();
        hideSelectionHint();
        if (widthPanel != null) widthPanel.setVisibility(View.GONE);
        inGroupView = false;
        activeGroupUnknown = false;
        activeGroupWidth = 0;
        groupViewItems.clear();
        if (mainTools != null) {
            mainTools.setVisibility(View.VISIBLE);
            groupTools.setVisibility(View.GONE);
            groupInfoTv.setVisibility(View.GONE);
        }
        if (pickerStatusTv != null) pickerStatusTv.setVisibility(View.GONE);
    }

    private void hideSelectionHint() {
        if (selectionHintBar == null) return;
        selectionHintBar.setVisibility(View.GONE);
        if (selectionHintActionBtn != null) {
            selectionHintActionBtn.setOnClickListener(null);
            selectionHintActionBtn.setVisibility(View.GONE);
        }
    }

    private void showSelectionHint(String text, String actionText, View.OnClickListener action) {
        if (selectionHintBar == null) return;
        selectionHintTv.setText(text);
        if (actionText == null || action == null) {
            selectionHintActionBtn.setOnClickListener(null);
            selectionHintActionBtn.setVisibility(View.GONE);
        } else {
            selectionHintActionBtn.setText(actionText);
            selectionHintActionBtn.setVisibility(View.VISIBLE);
            selectionHintActionBtn.setOnClickListener(action);
        }
        selectionHintBar.setVisibility(View.VISIBLE);
    }

    private void showUndoableResult(String message) {
        showSelectionHint(message, "撤销", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (selection.undo()) {
                    afterSelectionChanged();
                    hideSelectionHint();
                    toast("已撤销");
                } else {
                    toast("没有可撤销的操作");
                }
            }
        });
    }

    /** 退出连选并清掉提示，不影响原有勾选；切换排序/筛选/批量操作/关闭面板前调用。 */
    private void clearRangeInteraction() {
        boolean wasActive = rangeSelecting;
        rangeSelecting = false;
        rangeStart = null;
        updateRangeButtons();
        hideSelectionHint();
        if (wasActive) refreshVisibleItems();
    }

    private void onRangeSelectButton() {
        if (selection.size() == 0) return;
        if (rangeSelecting) {
            cancelRangeMode();
            return;
        }
        if (!inGroupView && selection.isShowSelectedOnly()) {
            toast("切回全部图片后连选");
            return;
        }
        if (inGroupView && activeGroupUnknown) {
            toast("宽度未知组不支持连选");
            return;
        }
        startRangeMode();
    }

    private void startRangeMode() {
        rangeSelecting = true;
        rangeStart = null;
        updateRangeButtons();
        showSelectionHint("请点第一张图片", "取消", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cancelRangeMode();
            }
        });
        refreshVisibleItems();
    }

    private void cancelRangeMode() {
        rangeSelecting = false;
        rangeStart = null;
        updateRangeButtons();
        hideSelectionHint();
        refreshVisibleItems();
    }

    private int findViewIndex(ImageItem target) {
        if (target == null) return -1;
        for (int i = 0; i < viewItems.size(); i++) {
            if (viewItems.get(i) == target) return i;
        }
        for (int i = 0; i < viewItems.size(); i++) {
            ImageItem it = viewItems.get(i);
            if (it != null && target.url != null && target.url.equals(it.url)) return i;
        }
        return -1;
    }

    private void handleRangePick(int position, ImageItem im) {
        if (im == null) return;
        if (rangeStart == null) {
            rangeStart = im;
            showSelectionHint("起点为第 " + (position + 1) + " 张，请点最后一张", "取消", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    cancelRangeMode();
                }
            });
            refreshVisibleItems();
            return;
        }
        int startPos = findViewIndex(rangeStart);
        if (startPos < 0) {
            // 起点已不在当前网格（例如范围被切换），按取消处理
            cancelRangeMode();
            return;
        }
        int a = Math.min(startPos, position);
        int b = Math.max(startPos, position);
        List<ImageItem> slice = new ArrayList<>(viewItems.subList(a, b + 1));
        int rangeSize = slice.size();
        int added = selection.selectItems(slice);
        rangeSelecting = false;
        rangeStart = null;
        updateRangeButtons();
        if (inGroupView) {
            refreshGroupView(true);
        } else {
            refreshView();
        }
        saveSelectionState();
        if (added == 0) {
            showSelectionHint("本段已全部选中", null, null);
        } else {
            showUndoableResult("本段 " + rangeSize + " 张，新增 " + added + " 张，共选 " + selection.selectedCount() + " 张");
        }
        updatePickerProgressStatus();
    }

    // ==================== 按宽度分组全选（v1.6.0） ====================

    private void openWidthPanel() {
        if (selection.size() == 0) {
            toast("还没有可用的图片");
            return;
        }
        if (widthPanel == null || widthPanel.getVisibility() == View.VISIBLE) return;
        if (inGroupView) return;
        clearRangeInteraction();
        widthPanel.setVisibility(View.VISIBLE);
        refreshWidthPanel();
        if (widthController != null) widthController.ensureStarted();
        refreshWidthPanel();
        updatePickerProgressStatus();
    }

    private void hideWidthPanel() {
        if (widthPanel == null) return;
        widthPanel.setVisibility(View.GONE);
        if (!inGroupView) refreshView();
        updatePickerProgressStatus();
    }

    private void refreshWidthPanel() {
        if (widthPanel == null || widthController == null) return;
        List<WidthGroupController.Group> groups = widthController.groups(selection.all());
        widthGroups.clear();
        widthGroups.addAll(groups);
        if (widthAdapter != null) widthAdapter.notifyDataSetChanged();
        int total = widthController.total();
        int known = widthController.knownCount();
        int unknown = widthController.unknownCount();
        int processed = known + unknown;
        int pending = Math.max(0, total - processed);
        if (widthStatsTv != null) {
            widthStatsTv.setText("共 " + total + " 张    已识别 " + known + " 张    宽度未知 " + unknown + " 张");
        }
        if (widthProgressTv != null) {
            if (widthController.isBusy()) {
                widthProgressTv.setVisibility(View.VISIBLE);
                widthProgressTv.setText("已处理 " + processed + " / " + total + "，剩余 " + pending + " 张");
            } else {
                widthProgressTv.setVisibility(View.GONE);
            }
        }
        if (widthGlobalSelTv != null) {
            widthGlobalSelTv.setText("全局已选 " + selection.selectedCount() + " 张");
        }
        setEnabledAlpha(widthUndoBtn, selection.canUndo());
        if (widthEmptyTv != null) {
            if (groups.isEmpty()) {
                widthEmptyTv.setVisibility(View.VISIBLE);
                widthEmptyTv.setText(widthController.isBusy() ? "正在读取原图宽度…" : "暂无宽度分组");
            } else {
                widthEmptyTv.setVisibility(View.GONE);
            }
        }
        updatePickerProgressStatus();
    }

    private void updatePickerProgressStatus() {
        if (pickerStatusTv == null) return;
        boolean panelVisible = widthPanel != null && widthPanel.getVisibility() == View.VISIBLE;
        boolean pickerVisible = pickerPanel != null && pickerPanel.getVisibility() == View.VISIBLE;
        if (widthController != null && widthController.isBusy() && !panelVisible && pickerVisible) {
            int total = widthController.total();
            int processed = widthController.processedCount();
            int pending = Math.max(0, total - processed);
            pickerStatusTv.setText("原图宽度识别中：已处理 " + processed + " / " + total + "，剩余 " + pending + " 张");
            pickerStatusTv.setVisibility(View.VISIBLE);
        } else {
            pickerStatusTv.setVisibility(View.GONE);
        }
    }

    private void onWidthGroupAction(WidthGroupController.Group group) {
        if (group == null || widthController == null) return;
        if (widthController.isBusy()) {
            toast("正在识别原图宽度，请稍候…");
            return;
        }
        clearRangeInteraction();
        if (group.unknown) {
            int n = group.items.size();
            widthController.retryUnknown();
            refreshWidthPanel();
            toast("正在重试识别 " + n + " 张宽度未知图片…");
            return;
        }
        int total = group.items.size();
        int selected = selection.selectedCountOf(group.items);
        if (total > 0 && selected == total) {
            int removed = selection.deselectItems(group.items);
            toast("已取消 " + group.label() + " 组" + (removed > 0 ? " " + removed + " 张" : "") + "，当前已选 " + selection.selectedCount() + " 张");
        } else {
            int added = selection.selectItems(group.items);
            toast("已全选 " + group.label() + " 组，新增 " + added + " 张，当前已选 " + selection.selectedCount() + " 张");
        }
        afterSelectionChanged();
        refreshWidthPanel();
    }

    private void onWidthGroupView(WidthGroupController.Group group) {
        if (group == null || group.items.isEmpty()) return;
        enterGroupView(group);
    }

    private void enterGroupView(WidthGroupController.Group group) {
        clearRangeInteraction();
        if (widthPanel != null) widthPanel.setVisibility(View.GONE);
        inGroupView = true;
        activeGroupUnknown = group.unknown;
        activeGroupWidth = group.width;
        groupViewItems = new ArrayList<>(group.items);
        viewItems = groupViewItems;
        mainTools.setVisibility(View.GONE);
        groupTools.setVisibility(View.VISIBLE);
        groupSelectAllBtn.setVisibility(group.unknown ? View.GONE : View.VISIBLE);
        groupRangeBtn.setVisibility(group.unknown ? View.GONE : View.VISIBLE);
        updateRangeButtons();
        groupInfoTv.setVisibility(View.VISIBLE);
        adapter.notifyDataSetChanged();
        grid.setSelection(0);
        updateHeader();
        updateGroupInfo();
        updatePickerProgressStatus();
    }

    private void returnToWidthPanel() {
        if (!inGroupView) return;
        clearRangeInteraction();
        inGroupView = false;
        activeGroupUnknown = false;
        activeGroupWidth = 0;
        groupViewItems.clear();
        mainTools.setVisibility(View.VISIBLE);
        groupTools.setVisibility(View.GONE);
        groupInfoTv.setVisibility(View.GONE);
        updateRangeButtons();
        refreshView();
        if (widthPanel != null) widthPanel.setVisibility(View.VISIBLE);
        refreshWidthPanel();
        updatePickerProgressStatus();
    }

    private void refreshGroupView(boolean notify) {
        if (!inGroupView) return;
        viewItems = groupViewItems;
        if (notify) adapter.notifyDataSetChanged();
        else refreshVisibleItems();
        updateHeader();
        updateGroupInfo();
    }

    private void updateGroupInfo() {
        if (!inGroupView || groupInfoTv == null) return;
        int total = groupViewItems.size();
        int sel = selection.selectedCountOf(groupViewItems);
        String label = activeGroupUnknown ? "宽度未知" : activeGroupWidth + " px";
        groupInfoTv.setText("本组 " + label + " · 共 " + total + " 张 · 已选 " + sel + " 张");
        if (!activeGroupUnknown) {
            boolean all = total > 0 && sel == total;
            groupSelectAllBtn.setText(all ? "取消本组" : "全选本组");
            setEnabledAlpha(groupSelectAllBtn, total > 0);
        }
    }

    private void onGroupSelectAllClicked() {
        if (!inGroupView || activeGroupUnknown || groupViewItems.isEmpty()) return;
        clearRangeInteraction();
        int total = groupViewItems.size();
        int sel = selection.selectedCountOf(groupViewItems);
        if (sel == total) {
            int removed = selection.deselectItems(groupViewItems);
            afterSelectionChanged();
            if (removed > 0) {
                showUndoableResult("已取消本组 " + removed + " 张，共选 " + selection.selectedCount() + " 张");
            } else {
                showSelectionHint("本组已全部取消选中", null, null);
            }
        } else {
            int added = selection.selectItems(groupViewItems);
            afterSelectionChanged();
            if (added == 0) {
                showSelectionHint("本组已全部选中", null, null);
            } else {
                showUndoableResult("本组新增 " + added + " 张，共选 " + selection.selectedCount() + " 张");
            }
        }
    }

    // ==================== 选择状态持久化（同一页面再次抓取恢复） ====================

    private String selKey(String ref) {
        if (ref == null) return null;
        try {
            return "p_" + Util.sha256Hex(ref.getBytes("UTF-8")).substring(0, 24);
        } catch (Throwable t) {
            return null;
        }
    }

    private String loadSelectionState(String ref) {
        String key = selKey(ref);
        if (key == null) return "";
        try {
            SharedPreferences sp = getSharedPreferences(SEL_PREFS, MODE_PRIVATE);
            return sp.getString(key, "");
        } catch (Throwable t) {
            return "";
        }
    }

    private void saveSelectionState() {
        if (pickerCollectMode) {
            persistCollectSelection();
            return;
        }
        String key = selKey(currentRef);
        if (key == null) return;
        try {
            SharedPreferences sp = getSharedPreferences(SEL_PREFS, MODE_PRIVATE);
            String data = selection.serialize();
            if (data.isEmpty()) sp.edit().remove(key).apply();
            else sp.edit().putString(key, data).apply();
        } catch (Throwable ignored) {
        }
    }

    // ==================== 排序与筛选菜单 ====================

    private void showSortMenu() {
        PopupMenu pm = new PopupMenu(this, sortBtn);
        Menu m = pm.getMenu();
        int mode = selection.getMode();
        String webLabel = pickerCollectMode ? "收集顺序" : "网页顺序";
        m.add(0, 1, 0, (mode == SelectionManager.MODE_WEB ? "● " : "") + webLabel);
        m.add(0, 2, 1, (mode == SelectionManager.MODE_CLICK ? "● " : "") + "点选顺序（按点击先后编号）");
        m.add(0, 3, 2, (mode == SelectionManager.MODE_CUSTOM ? "● " : "") + "自定义顺序");
        m.add(0, 4, 3, "整体倒序");
        m.add(0, 5, 4, "已选置顶");
        m.add(0, 6, 5, "已选置底");
        m.add(0, 7, 6, "已选移动到指定位置…");
        m.add(0, 8, 7, (selection.canUndo() ? "" : "") + "撤销上一步");
        m.add(0, 9, 8, "恢复原始顺序");
        pm.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(MenuItem item) {
                clearRangeInteraction();
                int id = item.getItemId();
                if (id >= 1 && id <= 3) {
                    selection.setMode(id - 1);
                    refreshView();
                    saveSelectionState();
                    toast("排序方式：" + activeOrderLabel());
                    return true;
                }
                if (id == 4) {
                    selection.reverseAll();
                    refreshView();
                    saveSelectionState();
                    toast("已整体倒序");
                    return true;
                }
                if (id == 5 || id == 6) {
                    if (selection.selectedCount() == 0) {
                        toast("请先勾选图片");
                        return true;
                    }
                    if (id == 5) selection.moveSelectedTop();
                    else selection.moveSelectedBottom();
                    refreshView();
                    saveSelectionState();
                    toast(id == 5 ? "已选图片已置顶（保持组内顺序）" : "已选图片已置底（保持组内顺序）");
                    return true;
                }
                if (id == 7) {
                    showMoveSelectedDialog();
                    return true;
                }
                if (id == 8) {
                    if (selection.undo()) {
                        refreshView();
                        saveSelectionState();
                        toast("已撤销");
                    } else {
                        toast("没有可撤销的操作");
                    }
                    return true;
                }
                if (id == 9) {
                    selection.resetOriginal();
                    refreshView();
                    saveSelectionState();
                    toast(pickerCollectMode ? "已恢复收集顺序" : "已恢复网页原始顺序");
                    return true;
                }
                return false;
            }
        });
        pm.show();
    }

    private void showMoveSelectedDialog() {
        if (selection.selectedCount() == 0) {
            toast("请先勾选图片");
            return;
        }
        final EditText et = new EditText(this);
        et.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        et.setHint("目标位置（1–" + selection.size() + "）");
        et.setSingleLine(true);
        int pad = dp(16);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(pad, dp(8), pad, 0);
        wrap.addView(et, new FrameLayout.LayoutParams(MATCH, WRAP));
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("移动已选图片到指定位置")
                .setMessage("已选图片作为一个整体移动，组内相对顺序不变。")
                .setView(wrap)
                .setPositiveButton("移动", null)
                .setNegativeButton("取消", null)
                .create();
        dlg.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface dialog) {
                dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        int pos = parseIntSafe(et.getText().toString(), -1);
                        if (pos < 1 || pos > selection.size()) {
                            toast("请输入 1–" + selection.size() + " 的位置");
                            return;
                        }
                        selection.moveSelectedTo(pos);
                        dlg.dismiss();
                        refreshView();
                        saveSelectionState();
                        toast("已移动到第 " + pos + " 位");
                    }
                });
            }
        });
        dlg.show();
    }

    private void showFilterMenu() {
        PopupMenu pm = new PopupMenu(this, filterBtn);
        Menu m = pm.getMenu();
        m.add(0, 1, 0, selection.isShowSelectedOnly() ? "显示全部图片" : "仅显示已选图片");
        m.add(0, 2, 1, "输入起止序号（如第 10～50 张）…");
        m.add(0, 3, 2, "按序号选择（如 1-10,15,20-35）…");
        m.add(0, 4, 3, "清空选择");
        pm.setOnMenuItemClickListener(new PopupMenu.OnMenuItemClickListener() {
            @Override
            public boolean onMenuItemClick(MenuItem item) {
                clearRangeInteraction();
                switch (item.getItemId()) {
                    case 1:
                        if (!selection.isShowSelectedOnly() && selection.selectedCount() == 0) {
                            toast("还没有勾选图片");
                            return true;
                        }
                        selection.setShowSelectedOnly(!selection.isShowSelectedOnly());
                        refreshView();
                        toast(selection.isShowSelectedOnly() ? "仅显示已选图片" : "显示全部图片");
                        return true;
                    case 2:
                        showRangeSelectDialog();
                        return true;
                    case 3:
                        showExprSelectDialog();
                        return true;
                    case 4:
                        if (selection.selectedCount() == 0) {
                            toast("当前没有已选图片");
                            return true;
                        }
                        selection.selectNone();
                        afterSelectionChanged();
                        toast("已清空选择");
                        return true;
                }
                return false;
            }
        });
        pm.show();
    }

    private void showRangeSelectDialog() {
        int n = selection.size();
        if (n == 0) return;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, dp(8), pad, 0);
        final EditText fromEt = new EditText(this);
        fromEt.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        fromEt.setHint("起始序号（1–" + n + "）");
        fromEt.setSingleLine(true);
        final EditText toEt = new EditText(this);
        toEt.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        toEt.setHint("结束序号（1–" + n + "）");
        toEt.setSingleLine(true);
        box.addView(fromEt, new LinearLayout.LayoutParams(MATCH, WRAP));
        box.addView(toEt, new LinearLayout.LayoutParams(MATCH, WRAP));
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("输入起止序号（按当前列表序号，含首尾）")
                .setView(box)
                .setPositiveButton("选择", null)
                .setNegativeButton("取消", null)
                .create();
        dlg.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface dialog) {
                dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        int a = parseIntSafe(fromEt.getText().toString(), -1);
                        int b = parseIntSafe(toEt.getText().toString(), -1);
                        if (a < 1 || b < 1 || a > selection.size() || b > selection.size()) {
                            toast("请输入 1–" + selection.size() + " 之间的序号");
                            return;
                        }
                        int added = selection.selectRange(a, b);
                        if (added < 0) {
                            toast("序号超出范围（共 " + selection.size() + " 张）");
                            return;
                        }
                        dlg.dismiss();
                        afterSelectionChanged();
                        toast("已选中第 " + Math.min(a, b) + "～" + Math.max(a, b) + " 张，新增 " + added + " 张");
                    }
                });
            }
        });
        dlg.show();
    }

    private void showExprSelectDialog() {
        final int n = selection.size();
        if (n == 0) return;
        final EditText et = new EditText(this);
        et.setHint("例如：1-10,15,20-35");
        et.setSingleLine(true);
        int pad = dp(16);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(pad, dp(8), pad, 0);
        wrap.addView(et, new FrameLayout.LayoutParams(MATCH, WRAP));
        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("按序号选择（共 " + n + " 张）")
                .setMessage("支持区间和单个序号，用逗号或空格分隔，例如 1-10,15,20-35。")
                .setView(wrap)
                .setPositiveButton("选择", null)
                .setNegativeButton("取消", null)
                .create();
        dlg.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface dialog) {
                dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        try {
                            int added = selection.selectByExpression(et.getText().toString());
                            dlg.dismiss();
                            afterSelectionChanged();
                            toast("已按序号选择，新增 " + added + " 张，当前已选 " + selection.selectedCount() + " 张");
                        } catch (IllegalArgumentException e) {
                            toast(e.getMessage());
                        }
                    }
                });
            }
        });
        dlg.show();
    }

    // ==================== 已选排序（拖动 / 置顶 / 置底 / 倒序 / 撤销） ====================

    private static class SelHolder {
        TextView num;
        ImageView img;
        TextView name;
        TextView dim;
    }

    private class SelectedAdapter extends BaseAdapter {
        List<ImageItem> items = new ArrayList<>();
        int dragPos = -1;
        int focusPos = -1;

        void setItems(List<ImageItem> list) {
            items = list == null ? new ArrayList<ImageItem>() : list;
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public Object getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            SelHolder h;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setLayoutParams(new AbsListView.LayoutParams(MATCH, dp(58)));
                row.setPadding(dp(8), dp(4), dp(4), dp(4));

                TextView num = new TextView(MainActivity.this);
                num.setTextColor(0xFF64D2FF);
                num.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                num.getPaint().setFakeBoldText(true);
                num.setGravity(Gravity.CENTER);
                row.addView(num, new LinearLayout.LayoutParams(dp(42), MATCH));

                ImageView iv = new ImageView(MainActivity.this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setBackgroundColor(0xFF26262A);
                row.addView(iv, new LinearLayout.LayoutParams(dp(44), dp(44)));

                TextView name = new TextView(MainActivity.this);
                name.setTextColor(Color.WHITE);
                name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                name.setSingleLine(true);
                name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(0, WRAP, 1f);
                nlp.leftMargin = dp(8);
                row.addView(name, nlp);

                TextView dim = new TextView(MainActivity.this);
                dim.setTextColor(0xFF9A9AA0);
                dim.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                dim.setSingleLine(true);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(WRAP, WRAP);
                dlp.leftMargin = dp(6);
                row.addView(dim, dlp);

                TextView handle = new TextView(MainActivity.this);
                handle.setText("≡");
                handle.setTextColor(0xFFB0B0B5);
                handle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
                handle.setGravity(Gravity.CENTER);
                row.addView(handle, new LinearLayout.LayoutParams(dp(52), MATCH));

                h = new SelHolder();
                h.num = num;
                h.img = iv;
                h.name = name;
                h.dim = dim;
                row.setTag(h);
                convertView = row;
            } else {
                h = (SelHolder) convertView.getTag();
            }
            ImageItem it = items.get(position);
            h.num.setText(String.format(Locale.US, "%03d", position + 1));
            if (position == dragPos) {
                convertView.setBackgroundColor(0xFF3A3A40);
            } else if (position == focusPos) {
                convertView.setBackgroundColor(0xFF2A2A2D);
            } else {
                convertView.setBackgroundColor(Color.TRANSPARENT);
            }
            int dw = it.displayWidth();
            int dh = it.displayHeight();
            if (dw > 0 && dh > 0) h.dim.setText(dw + "×" + dh);
            else h.dim.setText("");
            h.name.setText(displayNameOf(it));
            h.img.setTag(it.url);
            int[] known = thumbs.getCachedSize(it.url);
            if (known != null && known[0] > 0 && known[1] > 0) {
                it.setConfirmedSize(known[0], known[1]);
                if (widthController != null) widthController.onItemSizeConfirmed(it);
                h.dim.setText(known[0] + "×" + known[1]);
            }
            Bitmap cached = thumbs.peek(it.url);
            if (cached != null && !cached.isRecycled()) {
                h.img.setImageBitmap(cached);
            } else {
                h.img.setImageDrawable(null);
                final ImageView iv = h.img;
                final SelHolder fh = h;
                final ImageItem fi = it;
                thumbs.load(it.url, new ThumbnailLoader.Callback() {
                    @Override
                    public void onLoaded(String url, Bitmap bitmap, int width, int height) {
                        if (width > 0 && height > 0) {
                            fi.setConfirmedSize(width, height);
                            if (widthController != null) widthController.onItemSizeConfirmed(fi);
                        }
                        if (!url.equals(iv.getTag())) return;
                        if (bitmap != null && !bitmap.isRecycled()) iv.setImageBitmap(bitmap);
                        if (width > 0 && height > 0) fh.dim.setText(width + "×" + height);
                    }
                });
            }
            return convertView;
        }
    }

    private static String displayNameOf(ImageItem it) {
        if (it == null || it.url == null) return "图片";
        String u = it.url;
        if (u.startsWith("data:")) return "内嵌图片（" + FileNameGenerator.extFor(it).replace(".", "").toUpperCase(Locale.ROOT) + "）";
        String path = u;
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        int slash = path.lastIndexOf('/');
        String last = slash >= 0 ? path.substring(slash + 1) : path;
        if (last.isEmpty()) last = u;
        return last.length() > 32 ? last.substring(0, 30) + "…" : last;
    }

    private void openReorderDialog() {
        clearRangeInteraction();
        if (selection.selectedCount() == 0) {
            toast("请先勾选要排序的图片");
            return;
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(10), dp(6), dp(10), 0);

        LinearLayout quick = new LinearLayout(this);
        quick.setOrientation(LinearLayout.HORIZONTAL);
        final Button revBtn = mkBtn("倒序");
        final Button topBtn = mkBtn("置顶");
        final Button bottomBtn = mkBtn("置底");
        final Button undoBtn = mkBtn("撤销");
        final Button resetBtn = mkBtn("恢复原始");
        addToolBtn(quick, revBtn, dp(4));
        addToolBtn(quick, topBtn, dp(4));
        addToolBtn(quick, bottomBtn, dp(4));
        addToolBtn(quick, undoBtn, dp(4));
        addToolBtn(quick, resetBtn, 0);
        box.addView(quick, new LinearLayout.LayoutParams(MATCH, WRAP));

        TextView hint = new TextView(this);
        hint.setText("按住右侧 ≡ 上下拖动；点击一行后再用“置顶 / 置底”。编号即最终保存顺序。");
        hint.setTextColor(0xFF8E8E93);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        hint.setPadding(dp(2), dp(6), dp(2), dp(6));
        box.addView(hint, new LinearLayout.LayoutParams(MATCH, WRAP));

        final ListView list = new ListView(this);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setBackgroundColor(0xFF151517);
        list.setVerticalScrollBarEnabled(false);
        list.setPadding(0, 0, 0, 0);
        list.setClipToPadding(false);
        final SelectedAdapter sa = new SelectedAdapter();
        sa.setItems(selection.selectedInSaveOrder());
        sa.focusPos = sa.getCount() > 0 ? 0 : -1;
        list.setAdapter(sa);
        box.addView(list, new LinearLayout.LayoutParams(MATCH, dp(340)));

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("已选排序（共 " + selection.selectedCount() + " 张）")
                .setView(box)
                .setNegativeButton("完成", null)
                .create();

        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                sa.focusPos = position;
                sa.notifyDataSetChanged();
            }
        });
        list.setOnTouchListener(new View.OnTouchListener() {
            int dragPos = -1;
            boolean dragging = false;

            @Override
            public boolean onTouch(View v, MotionEvent ev) {
                ListView lv = (ListView) v;
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN: {
                        int pos = lv.pointToPosition((int) ev.getX(), (int) ev.getY());
                        float handleStart = lv.getWidth() - dp(64);
                        if (pos != AdapterView.INVALID_POSITION && pos < sa.getCount() && ev.getX() >= handleStart) {
                            dragPos = pos;
                            dragging = true;
                            sa.dragPos = pos;
                            sa.focusPos = pos;
                            sa.notifyDataSetChanged();
                            lv.requestDisallowInterceptTouchEvent(true);
                            return true;
                        }
                        return false;
                    }
                    case MotionEvent.ACTION_MOVE: {
                        if (!dragging) return false;
                        int p = lv.pointToPosition((int) ev.getX(), (int) ev.getY());
                        if (p != AdapterView.INVALID_POSITION && p != dragPos && p < sa.getCount()) {
                            if (selection.moveSelected(dragPos, p)) {
                                dragPos = p;
                                sa.dragPos = p;
                                sa.focusPos = p;
                                sa.setItems(selection.selectedInSaveOrder());
                                sa.notifyDataSetChanged();
                                refreshView();
                                saveSelectionState();
                            }
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL: {
                        if (dragging) {
                            dragging = false;
                            dragPos = -1;
                            sa.dragPos = -1;
                            sa.notifyDataSetChanged();
                        }
                        return true;
                    }
                }
                return false;
            }
        });

        final Runnable reload = new Runnable() {
            @Override
            public void run() {
                List<ImageItem> now = selection.selectedInSaveOrder();
                if (now.isEmpty()) {
                    dlg.dismiss();
                    toast("当前没有已选图片");
                    return;
                }
                sa.setItems(now);
                if (sa.focusPos >= now.size()) sa.focusPos = now.size() - 1;
                if (sa.focusPos < 0) sa.focusPos = 0;
                sa.dragPos = -1;
                sa.notifyDataSetChanged();
                refreshView();
                saveSelectionState();
            }
        };

        revBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (selection.reverseSelected()) reload.run();
                else toast("已选不足 2 张，无法倒序");
            }
        });
        topBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (selection.moveSelectedItemToEdge(sa.focusPos, true)) reload.run();
                else toast("当前图片已在最前");
            }
        });
        bottomBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (selection.moveSelectedItemToEdge(sa.focusPos, false)) reload.run();
                else toast("当前图片已在最后");
            }
        });
        undoBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (selection.undo()) reload.run();
                else toast("没有可撤销的操作");
            }
        });
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selection.resetOriginal();
                reload.run();
                toast(pickerCollectMode ? "已恢复收集顺序" : "已恢复网页原始顺序");
            }
        });
        dlg.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface dialog) {
                refreshView();
                saveSelectionState();
            }
        });
        dlg.show();
    }

    // ==================== 按宽度分组面板适配器 ====================

    private static class WidthGroupHolder {
        TextView title;
        TextView count;
        Button viewBtn;
        Button actionBtn;
    }

    private class WidthGroupAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return widthGroups.size();
        }

        @Override
        public Object getItem(int position) {
            return widthGroups.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            WidthGroupHolder h;
            if (convertView == null) {
                LinearLayout row = new LinearLayout(MainActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackgroundColor(0xFF1C1C1E);
                row.setPadding(dp(12), dp(9), dp(8), dp(9));
                row.setLayoutParams(new AbsListView.LayoutParams(MATCH, WRAP));

                LinearLayout col = new LinearLayout(MainActivity.this);
                col.setOrientation(LinearLayout.VERTICAL);
                row.addView(col, new LinearLayout.LayoutParams(0, WRAP, 1f));

                TextView title = new TextView(MainActivity.this);
                title.setTextColor(Color.WHITE);
                title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
                title.getPaint().setFakeBoldText(true);
                col.addView(title, new LinearLayout.LayoutParams(MATCH, WRAP));

                TextView count = new TextView(MainActivity.this);
                count.setTextColor(0xFF8E8E93);
                count.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(MATCH, WRAP);
                clp.topMargin = dp(3);
                col.addView(count, clp);

                Button viewBtn = mkBtn("查看");
                viewBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                viewBtn.setPadding(dp(4), dp(3), dp(4), dp(3));
                LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(dp(52), dp(34));
                row.addView(viewBtn, vlp);

                Button actionBtn = mkBtn("全选本组");
                actionBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                actionBtn.setPadding(dp(4), dp(3), dp(4), dp(3));
                LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(dp(88), dp(34));
                alp.leftMargin = dp(6);
                row.addView(actionBtn, alp);

                h = new WidthGroupHolder();
                h.title = title;
                h.count = count;
                h.viewBtn = viewBtn;
                h.actionBtn = actionBtn;
                row.setTag(h);
                convertView = row;
            } else {
                h = (WidthGroupHolder) convertView.getTag();
            }
            final WidthGroupController.Group g = widthGroups.get(position);
            boolean busy = widthController != null && widthController.isBusy();
            int selected = selection.selectedCountOf(g.items);
            h.title.setText(g.label());
            h.count.setText("已选 " + selected + " / " + g.items.size());
            boolean allSelected = g.items.size() > 0 && selected == g.items.size();
            if (busy) {
                h.actionBtn.setText("识别中");
                h.actionBtn.setEnabled(false);
                h.actionBtn.setAlpha(0.4f);
            } else if (g.unknown) {
                h.actionBtn.setText("重试识别");
                h.actionBtn.setEnabled(true);
                h.actionBtn.setAlpha(1f);
            } else {
                h.actionBtn.setText(allSelected ? "取消本组" : "全选本组");
                h.actionBtn.setEnabled(true);
                h.actionBtn.setAlpha(1f);
            }
            h.viewBtn.setEnabled(true);
            h.viewBtn.setTextColor(Color.WHITE);
            h.viewBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onWidthGroupView(g);
                }
            });
            h.actionBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onWidthGroupAction(g);
                }
            });
            return convertView;
        }
    }

    // ==================== 图片选择网格 ====================

    private class ImageAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return viewItems.size();
        }

        @Override
        public Object getItem(int position) {
            return viewItems.get(position);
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

                View startBorder = new View(MainActivity.this);
                GradientDrawable sbg = new GradientDrawable();
                sbg.setColor(Color.TRANSPARENT);
                sbg.setStroke(dp(3), 0xFFFFD60A);
                sbg.setCornerRadius(dp(4));
                startBorder.setBackground(sbg);
                startBorder.setVisibility(View.GONE);
                fl.addView(startBorder, new FrameLayout.LayoutParams(MATCH, MATCH));

                TextView badge = new TextView(MainActivity.this);
                badge.setTextColor(Color.WHITE);
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                badge.getPaint().setFakeBoldText(true);
                badge.setGravity(Gravity.CENTER);
                badge.setPadding(dp(5), dp(1), dp(5), dp(1));
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xB3000000);
                bg.setCornerRadius(dp(4));
                badge.setBackground(bg);
                FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(WRAP, WRAP);
                blp.gravity = Gravity.TOP | Gravity.START;
                blp.leftMargin = dp(4);
                blp.topMargin = dp(4);
                fl.addView(badge, blp);

                CheckBox cb = new CheckBox(MainActivity.this);
                cb.setClickable(false);
                cb.setFocusable(false);
                FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(30), dp(30));
                clp.gravity = Gravity.TOP | Gravity.END;
                clp.rightMargin = dp(4);
                clp.topMargin = dp(4);
                fl.addView(cb, clp);

                TextView dim = new TextView(MainActivity.this);
                dim.setTextColor(Color.WHITE);
                dim.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
                dim.setPadding(dp(4), dp(1), dp(4), dp(1));
                GradientDrawable dbg = new GradientDrawable();
                dbg.setColor(0xB3000000);
                dbg.setCornerRadius(dp(3));
                dim.setBackground(dbg);
                FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(WRAP, WRAP);
                dlp.gravity = Gravity.BOTTOM | Gravity.START;
                dlp.leftMargin = dp(4);
                dlp.bottomMargin = dp(4);
                fl.addView(dim, dlp);

                TextView startLabel = new TextView(MainActivity.this);
                startLabel.setText("起点");
                startLabel.setTextColor(0xFF151517);
                startLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                startLabel.getPaint().setFakeBoldText(true);
                startLabel.setGravity(Gravity.CENTER);
                startLabel.setPadding(dp(5), dp(1), dp(5), dp(1));
                GradientDrawable slbg = new GradientDrawable();
                slbg.setColor(0xFFFFD60A);
                slbg.setCornerRadius(dp(4));
                startLabel.setBackground(slbg);
                startLabel.setVisibility(View.GONE);
                FrameLayout.LayoutParams sllp = new FrameLayout.LayoutParams(WRAP, WRAP);
                sllp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                sllp.topMargin = dp(4);
                fl.addView(startLabel, sllp);

                holder = new Item();
                holder.img = iv;
                holder.cb = cb;
                holder.badge = badge;
                holder.dimTv = dim;
                holder.startBorder = startBorder;
                holder.startLabel = startLabel;
                fl.setTag(holder);
                convertView = fl;
            } else {
                holder = (Item) convertView.getTag();
            }

            final ImageItem item = viewItems.get(position);
            bindBasic(holder, item);
            holder.img.setTag(item.url);
            int[] known = thumbs.getCachedSize(item.url);
            if (known != null && known[0] > 0 && known[1] > 0) {
                item.setConfirmedSize(known[0], known[1]);
                if (widthController != null) widthController.onItemSizeConfirmed(item);
                bindBasic(holder, item);
            }
            Bitmap cached = thumbs.peek(item.url);
            if (cached != null && !cached.isRecycled()) {
                holder.img.setImageBitmap(cached);
            } else {
                holder.img.setImageDrawable(null);
                final ImageView iv = holder.img;
                final Item fh = holder;
                final ImageItem fi = item;
                thumbs.load(item.url, new ThumbnailLoader.Callback() {
                    @Override
                    public void onLoaded(String url, Bitmap bitmap, int width, int height) {
                        if (width > 0 && height > 0) {
                            fi.setConfirmedSize(width, height);
                            if (widthController != null) widthController.onItemSizeConfirmed(fi);
                        }
                        if (!url.equals(iv.getTag())) return;
                        if (bitmap != null && !bitmap.isRecycled()) iv.setImageBitmap(bitmap);
                        if (width > 0 && height > 0) {
                            fh.dimTv.setVisibility(View.VISIBLE);
                            fh.dimTv.setText(width + "×" + height);
                        }
                    }
                });
            }
            return convertView;
        }
    }

    private void bindBasic(Item holder, ImageItem item) {
        holder.cb.setChecked(item.selected);
        holder.img.setAlpha(item.selected ? 1f : 0.55f);
        int num = selection.numberOf(item);
        if (num > 0) {
            holder.badge.setVisibility(View.VISIBLE);
            holder.badge.setText(String.format(Locale.US, "%03d", num));
        } else {
            holder.badge.setVisibility(View.INVISIBLE);
        }
        int dw = item.displayWidth();
        int dh = item.displayHeight();
        if (dw > 0 && dh > 0) {
            holder.dimTv.setVisibility(View.VISIBLE);
            holder.dimTv.setText(dw + "×" + dh);
        } else {
            holder.dimTv.setVisibility(View.GONE);
        }
        boolean isStart = rangeStart != null && (item == rangeStart
                || (item.url != null && item.url.equals(rangeStart.url)));
        if (holder.startBorder != null) {
            holder.startBorder.setVisibility(isStart ? View.VISIBLE : View.GONE);
            holder.startLabel.setVisibility(isStart ? View.VISIBLE : View.GONE);
        }
    }

    // ==================== 命名弹窗与保存 ====================

    private static int parseIntSafe(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Throwable t) {
            return def;
        }
    }

    private TextView mkLabel(String text, int color, float sp) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        return tv;
    }

    /**
     * 两种保存方式共用的命名窗口。
     * @param zip true=导出 ZIP；false=批量保存到相册
     */
    private void showNamingDialog(final boolean zip, final String presetBase, final int presetStart) {
        clearRangeInteraction();
        final List<ImageItem> ordered = selection.selectedInSaveOrder();
        if (ordered.isEmpty()) {
            toast("请先勾选要保存的图片");
            return;
        }
        if (controller.isSubmitting()) {
            toast("正在创建任务，请稍候…");
            return;
        }
        final List<ImageItem> itemsCopy = new ArrayList<>(ordered);
        String defBase = presetBase;
        if (defBase == null || defBase.trim().isEmpty()) {
            if (pickerCollectMode) {
                defBase = "图片";
            } else {
                defBase = FileNameGenerator.sanitizeBase(pageTitle);
                if (defBase.isEmpty()) defBase = "图片";
            }
        }
        int defStart = presetStart > 0 ? presetStart : 1;

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        box.setPadding(pad, dp(10), pad, dp(4));

        box.addView(mkLabel(zip ? "压缩包名称" : "自定义名称", 0xFF8E8E93, 12), new LinearLayout.LayoutParams(MATCH, WRAP));

        final EditText nameEt = new EditText(this);
        nameEt.setText(defBase);
        nameEt.setSelection(nameEt.getText().length());
        nameEt.setSingleLine(true);
        nameEt.setTextColor(Color.WHITE);
        nameEt.setHintTextColor(0xFF8E8E93);
        nameEt.setHint("支持中文、英文、数字和空格");
        nameEt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        box.addView(nameEt, new LinearLayout.LayoutParams(MATCH, WRAP));

        TextView info = mkLabel("图片数量    " + itemsCopy.size() + " 张\n"
                + "图片顺序    " + activeOrderLabel() + "\n"
                + "图片质量    原图（不缩放、不重新编码）", 0xFFB0B0B5, 13);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(MATCH, WRAP);
        ilp.topMargin = dp(8);
        box.addView(info, ilp);

        final RadioGroup destGroup = new RadioGroup(this);
        destGroup.setOrientation(RadioGroup.VERTICAL);
        final RadioButton localRb = new RadioButton(this);
        final RadioButton systemRb = new RadioButton(this);
        final TextView destHint = mkLabel("", 0xFF8E8E93, 11);
        if (zip) {
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            dlp.topMargin = dp(8);
            box.addView(mkLabel("保存位置", 0xFF8E8E93, 12), dlp);
            ColorStateList tint = new ColorStateList(
                    new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}},
                    new int[]{0xFF64D2FF, 0xFF8E8E93});
            localRb.setText("存到软件内（推荐）");
            systemRb.setText("直接保存到相册/系统…");
            localRb.setTextColor(Color.WHITE);
            systemRb.setTextColor(Color.WHITE);
            localRb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            systemRb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            localRb.setButtonTintList(tint);
            systemRb.setButtonTintList(tint);
            destGroup.addView(localRb);
            destGroup.addView(systemRb);
            localRb.setChecked(true);
            box.addView(destGroup, new LinearLayout.LayoutParams(MATCH, WRAP));
            box.addView(destHint, new LinearLayout.LayoutParams(MATCH, WRAP));
        }

        LinearLayout startRow = new LinearLayout(this);
        startRow.setOrientation(LinearLayout.HORIZONTAL);
        startRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srLp = new LinearLayout.LayoutParams(MATCH, WRAP);
        srLp.topMargin = dp(6);
        TextView startLabel = mkLabel("起始编号", 0xFFB0B0B5, 13);
        startRow.addView(startLabel, new LinearLayout.LayoutParams(dp(76), WRAP));
        final EditText startEt = new EditText(this);
        startEt.setText(String.valueOf(defStart));
        startEt.setSelection(startEt.getText().length());
        startEt.setSingleLine(true);
        startEt.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        startEt.setTextColor(Color.WHITE);
        startEt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        startRow.addView(startEt, new LinearLayout.LayoutParams(dp(84), WRAP));
        TextView startHint = mkLabel("默认 001，超过 999 自动增加位数", 0xFF8E8E93, 11);
        LinearLayout.LayoutParams shLp = new LinearLayout.LayoutParams(0, WRAP, 1f);
        shLp.leftMargin = dp(8);
        startRow.addView(startHint, shLp);
        box.addView(startRow, srLp);

        box.addView(mkLabel(zip ? "压缩包内文件名预览" : "文件名预览", 0xFF8E8E93, 12), new LinearLayout.LayoutParams(MATCH, WRAP));
        final TextView previewTv = mkLabel("", 0xFFE0E0E5, 13);
        previewTv.setTypeface(Typeface.MONOSPACE);
        previewTv.setPadding(0, dp(2), 0, dp(4));
        box.addView(previewTv, new LinearLayout.LayoutParams(MATCH, WRAP));

        final Runnable updatePreview = new Runnable() {
            @Override
            public void run() {
                String base = FileNameGenerator.sanitizeBase(nameEt.getText().toString());
                int st = parseIntSafe(startEt.getText().toString(), 1);
                if (st < 1) st = 1;
                int n = itemsCopy.size();
                if (base.isEmpty()) {
                    previewTv.setText("（请输入有效名称）");
                    return;
                }
                int width = FileNameGenerator.numberWidth(st, n);
                StringBuilder sb = new StringBuilder();
                if (zip) {
                    sb.append(FileNameGenerator.fileName(base, st, width, FileNameGenerator.extFor(itemsCopy.get(0))));
                    if (n > 1) {
                        sb.append("\n……\n");
                        sb.append(FileNameGenerator.fileName(base, st + n - 1, width, FileNameGenerator.extFor(itemsCopy.get(n - 1))));
                    }
                    sb.append("\n压缩包：").append(base).append(".zip");
                } else {
                    int show = Math.min(3, n);
                    for (int i = 0; i < show; i++) {
                        sb.append(FileNameGenerator.fileName(base, st + i, width, FileNameGenerator.extFor(itemsCopy.get(i)))).append("\n");
                    }
                    if (n > 4) sb.append("……\n");
                    if (n > 3) {
                        sb.append(FileNameGenerator.fileName(base, st + n - 1, width, FileNameGenerator.extFor(itemsCopy.get(n - 1))));
                    } else {
                        if (sb.length() > 0 && sb.charAt(sb.length() - 1) == '\n') sb.setLength(sb.length() - 1);
                    }
                }
                previewTv.setText(sb.toString());
            }
        };
        TextWatcher tw = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updatePreview.run();
            }
        };
        nameEt.addTextChangedListener(tw);
        startEt.addTextChangedListener(tw);
        updatePreview.run();

        ScrollView sv = new ScrollView(this);
        sv.addView(box, new ScrollView.LayoutParams(MATCH, WRAP));

        final AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle(zip ? "打包 ZIP" : "批量保存到相册")
                .setView(sv)
                .setPositiveButton(zip ? "开始打包" : "开始保存", null)
                .setNegativeButton("取消", null)
                .create();
        dlg.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface dialog) {
                final Button positive = dlg.getButton(AlertDialog.BUTTON_POSITIVE);
                if (zip) {
                    final Runnable refreshDest = new Runnable() {
                        @Override
                        public void run() {
                            boolean local = localRb.isChecked();
                            destHint.setText(local
                                    ? "打包后保存在软件内，可在底部「压缩包」查看，再选择存到相册/系统或分享给其他应用"
                                    : "将打开系统文件选择器，由你选择相册或下载位置");
                            if (positive != null) {
                                positive.setText(local ? "存到软件内并打包" : "选择位置并保存");
                            }
                        }
                    };
                    destGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(RadioGroup group, int checkedId) {
                            refreshDest.run();
                        }
                    });
                    refreshDest.run();
                }
                positive.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String base = FileNameGenerator.sanitizeBase(nameEt.getText().toString());
                        int start = parseIntSafe(startEt.getText().toString(), -1);
                        if (base.isEmpty()) {
                            toast("请输入有效的名称（支持中文、英文、数字和空格）");
                            return;
                        }
                        if (start < 1 || start > 999999) {
                            toast("起始编号需为 1–999999 的数字");
                            return;
                        }
                        if (zip) {
                            dlg.dismiss();
                            if (localRb.isChecked()) {
                                String selRef = activeSelectionRef();
                                String selTitle = activeSelectionTitle();
                                openDownloadPanelForSubmit();
                                controller.submitZip(itemsCopy, base, start,
                                        ZipExportController.LOCAL_NEW, selRef, selTitle);
                                toast("已开始打包 ZIP 并保存到软件内（" + itemsCopy.size() + " 张）");
                            } else {
                                pendingZipItems = itemsCopy;
                                pendingZipBase = base;
                                pendingZipStart = start;
                                pendingZipRef = activeSelectionRef();
                                pendingZipTitle = activeSelectionTitle();
                                launchZipPicker(base);
                            }
                        } else {
                            dlg.dismiss();
                            startAlbumSave(itemsCopy, base, start);
                        }
                    }
                });
            }
        });
        dlg.show();
    }

    // ---------- 方式 A：批量保存散图到相册 ----------

    private void startAlbumSave(final List<ImageItem> items, final String base, final int start) {
        List<String> conflicts = findAlbumConflicts(base, start, items);
        if (conflicts.isEmpty()) {
            proceedAlbumSave(items, base, start);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("存在同名文件")
                .setMessage("相册中已存在 " + conflicts.size() + " 个同名文件，例如：" + conflicts.get(0)
                        + "\n\n为避免覆盖已有文件，请更改名称，或让整批名称自动追加编号。")
                .setPositiveButton("自动追加编号", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String nb = autoNumberedBase(base, start, items);
                        if (nb == null) {
                            toast("无法生成不冲突的名称，请更改名称");
                            showNamingDialog(false, base, start);
                            return;
                        }
                        proceedAlbumSave(items, nb, start);
                        toast("已使用新名称：" + nb);
                    }
                })
                .setNeutralButton("更改名称", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        showNamingDialog(false, base, start);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private List<String> findAlbumConflicts(String base, int start, List<ImageItem> items) {
        int width = FileNameGenerator.numberWidth(start, items.size());
        Set<String> existing = queryAlbumNames();
        List<String> conflicts = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            String name = FileNameGenerator.fileName(base, start + i, width, FileNameGenerator.extFor(items.get(i)));
            if (existing.contains(name)) conflicts.add(name);
        }
        return conflicts;
    }

    private Set<String> queryAlbumNames() {
        Set<String> out = new HashSet<>();
        if (Build.VERSION.SDK_INT >= 29) {
            Cursor c = null;
            try {
                ContentResolver cr = getContentResolver();
                String col = MediaStore.Images.Media.DISPLAY_NAME;
                String rel = MediaStore.Images.Media.RELATIVE_PATH;
                c = cr.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, new String[]{col},
                        rel + "=? OR " + rel + "=?",
                        new String[]{Environment.DIRECTORY_PICTURES + "/WebImageCatcher/", Environment.DIRECTORY_PICTURES + "/WebImageCatcher"},
                        null);
                if (c != null) {
                    while (c.moveToNext()) {
                        String n = c.getString(0);
                        if (n != null) out.add(n);
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (c != null) {
                    try {
                        c.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "WebImageCatcher");
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile()) out.add(f.getName());
                }
            }
        }
        return out;
    }

    private String autoNumberedBase(String base, int start, List<ImageItem> items) {
        for (int k = 2; k <= 999; k++) {
            String candidate = FileNameGenerator.sanitizeBase(base + "_" + k);
            if (candidate.isEmpty()) continue;
            if (findAlbumConflicts(candidate, start, items).isEmpty()) return candidate;
        }
        return null;
    }

    private void openDownloadPanelForSubmit() {
        closePicker();
        hideArchivePanel();
        dlPanel.setVisibility(View.VISIBLE);
        resetZipDialogState();
    }

    private void proceedAlbumSave(List<ImageItem> items, String base, int start) {
        if (controller.isSubmitting()) {
            toast("正在创建任务，请稍候…");
            return;
        }
        String selRef = activeSelectionRef();
        String selTitle = activeSelectionTitle();
        openDownloadPanelForSubmit();
        controller.submitAlbum(items, base, start, selRef, selTitle);
        toast("已加入保存队列：" + base + "_001 起，共 " + items.size() + " 张");
    }

    // ---------- 方式 B：导出 ZIP 压缩包 ----------

    private void launchZipPicker(String base) {
        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/zip");
            i.putExtra(Intent.EXTRA_TITLE, base + ".zip");
            startActivityForResult(i, REQ_ZIP);
        } catch (Throwable e) {
            pendingZipItems = null;
            toast("无法打开系统文件选择器：" + e.getClass().getSimpleName());
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (pendingMancangRequestId != null) {
            outState.putString(STATE_MANCANG_REQ, pendingMancangRequestId);
            outState.putString(STATE_MANCANG_NAME, pendingMancangArchiveName);
            outState.putInt(STATE_MANCANG_KIND, pendingMancangKind);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OVERLAY_PERM) {
            awaitingOverlayGrant = false;
            if (Settings.canDrawOverlays(this)) {
                if (!FloatingBallService.isEnabledPref(this)) startFloatingNow();
                else refreshCollectPanelUi();
            } else {
                toast("未授予悬浮窗权限，悬浮窗未开启");
                refreshCollectPanelUi();
            }
            return;
        }
        if (requestCode == REQ_MANCANG_IMPORT) {
            handleMancangImportResult(resultCode, data);
            return;
        }
        if (requestCode == REQ_MANCANG_APPEND) {
            handleMancangAppendResult(resultCode, data);
            return;
        }
        if (requestCode == REQ_MANCANG_V3) {
            handleMancangOneClickResult(resultCode, data);
            return;
        }
        if (requestCode == REQ_ARCHIVE_SAVE) {
            handleArchiveSaveResult(resultCode, data);
            return;
        }
        if (requestCode == REQ_ARCHIVE_TREE) {
            handleArchiveTreeResult(resultCode, data);
            return;
        }
        if (requestCode != REQ_ZIP) return;
        final List<ImageItem> items = pendingZipItems;
        final String base = pendingZipBase;
        final int start = pendingZipStart;
        final String ref = pendingZipRef;
        final String title = pendingZipTitle;
        pendingZipItems = null;
        pendingZipBase = null;
        pendingZipRef = null;
        pendingZipTitle = null;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            toast("已取消导出");
            return;
        }
        if (items == null || items.isEmpty() || base == null) return;
        Uri uri = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Throwable ignored) {
        }
        if (controller.isSubmitting()) {
            toast("正在创建任务，请稍候…");
            return;
        }
        openDownloadPanelForSubmit();
        controller.submitZip(items, base, start, uri.toString(), ref, title);
        toast("已开始导出 ZIP：" + base + ".zip（" + items.size() + " 张）");
    }

    // ==================== 下载任务面板 ====================

    private void showDownloadPanel() {
        closePicker();
        hideBrowserPanels();
        hideArchivePanel();
        hideCollectPanel();
        dlPanel.setVisibility(View.VISIBLE);
        resetZipDialogState();
        controller.refresh();
        if (lastSnapshot != null) maybeShowZipDialog(lastSnapshot);
    }

    private void resetZipDialogState() {
        zipDlgBatch = -1;
        zipDlgState = -1;
        zipDlgShown = false;
    }

    @Override
    public void onBatchCreated(long batchId) {
        showCompletedOnly = false;
        if (toggleCompletedBtn != null) toggleCompletedBtn.setText("查看已完成");
        resetZipDialogState();
    }

    @Override
    public void onBatchSnapshot(DownloadController.BatchSnapshot snap) {
        lastSnapshot = snap;
        renderDownloadPanel(snap);
        maybeShowZipDialog(snap);
        if (archivePanel != null && archivePanel.getVisibility() == View.VISIBLE
                && snap.type == DownloadStore.TYPE_ZIP) {
            if (snap.state == DownloadStore.ZS_DONE) {
                // 轮询每秒都会回调同一个 DONE 快照，只在快照真正变化时刷新压缩包列表
                String key = snap.batchId + ":" + snap.state + ":" + snap.packed + ":"
                        + snap.success + ":" + snap.failed + ":" + snap.destUri;
                if (!key.equals(lastArchiveSnapKey)) {
                    lastArchiveSnapKey = key;
                    reloadArchives();
                }
            } else {
                lastArchiveSnapKey = "";
            }
        }
    }

    private void renderDownloadPanel(DownloadController.BatchSnapshot snap) {
        int total = snap.total;
        int success = snap.success;
        int failed = snap.failed;
        int running = snap.running;
        int waiting = snap.waiting;
        int skipped = snap.skipped;
        boolean isZip = snap.batchId >= 0 && snap.type == DownloadStore.TYPE_ZIP;
        int effectiveTotal = Math.max(0, total - skipped);

        if (snap.batchId < 0) {
            dlSubtitle.setText("暂无下载记录");
        } else {
            String time = new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(snap.createdAt));
            String name = snap.baseName != null && !snap.baseName.isEmpty() ? snap.baseName
                    : (snap.title == null ? "" : snap.title.trim());
            if (name.length() > 18) name = name.substring(0, 18) + "…";
            dlSubtitle.setText((isZip ? "[ZIP] " : "[相册] ") + (name.isEmpty() ? "未命名" : name)
                    + " · #" + snap.batchId + " · " + time);
        }

        String countText;
        int progress;
        if (isZip) {
            switch (snap.state) {
                case DownloadStore.ZS_PACKING:
                    countText = "正在打包 " + snap.packed + " / " + effectiveTotal + " 张";
                    progress = effectiveTotal > 0 ? snap.packed * 100 / effectiveTotal : 0;
                    break;
                case DownloadStore.ZS_NEED_DECISION:
                    countText = "已下载 " + success + " / " + total + " 张，有 " + failed + " 张失败";
                    progress = total > 0 ? success * 100 / total : 0;
                    break;
                case DownloadStore.ZS_PAUSED_STORAGE:
                    countText = "已暂停（存储空间不足）  已下载 " + success + " / " + total + " 张";
                    progress = total > 0 ? success * 100 / total : 0;
                    break;
                case DownloadStore.ZS_PACK_FAILED:
                    countText = "打包失败：" + (snap.stateMsg == null ? "" : snap.stateMsg);
                    progress = 0;
                    break;
                case DownloadStore.ZS_DONE:
                    countText = (ZipExportController.isLocalDest(snap.destUri) ? "已保存到软件内 " : "已导出 ")
                            + success + " / " + effectiveTotal + " 张";
                    progress = 100;
                    break;
                case DownloadStore.ZS_CANCELLED:
                    countText = "已取消导出";
                    progress = total > 0 ? success * 100 / total : 0;
                    break;
                default:
                    countText = "已下载 " + success + " / " + total + " 张";
                    progress = total > 0 ? success * 100 / total : 0;
                    break;
            }
        } else {
            countText = "已保存 " + success + " / " + total + " 张";
            progress = total > 0 ? success * 100 / total : 0;
        }
        dlCountTv.setText(countText);
        dlProgressBar.setProgress(Math.max(0, Math.min(100, progress)));
        dlStatsTv.setText("下载中 " + running + "    等待中 " + waiting + "    失败 " + failed
                + (skipped > 0 ? "    已跳过 " + skipped : ""));

        // 底部入口提示当前状态
        if (running + waiting > 0) {
            downloadTaskBtn.setText("下载中 " + (running + waiting));
        } else if (failed > 0) {
            downloadTaskBtn.setText("失败 " + failed);
        } else {
            downloadTaskBtn.setText("下载任务");
        }

        // 重试 / 继续导出 按钮
        boolean canRetry;
        String retryLabel;
        if (isZip) {
            if (snap.state == DownloadStore.ZS_PAUSED_STORAGE) {
                canRetry = true;
                retryLabel = "继续导出";
            } else if (snap.state == DownloadStore.ZS_PACK_FAILED) {
                canRetry = true;
                retryLabel = "重试打包";
            } else {
                canRetry = failed > 0 && snap.state != DownloadStore.ZS_CANCELLED && snap.state != DownloadStore.ZS_DONE;
                retryLabel = "仅重试失败项";
            }
        } else {
            canRetry = failed > 0;
            retryLabel = "仅重试失败项";
        }
        retryFailedBtn.setText(retryLabel);
        retryFailedBtn.setEnabled(canRetry);
        retryFailedBtn.setAlpha(canRetry ? 1f : 0.4f);

        boolean canCancel = isZip && snap.state != DownloadStore.ZS_DONE && snap.state != DownloadStore.ZS_CANCELLED;
        zipCancelBtn.setVisibility(canCancel ? View.VISIBLE : View.GONE);

        renderOngoing(snap.ongoing, snap.batchId);

        List<DownloadStore.Task> show = new ArrayList<>();
        if (snap.tasks != null) {
            for (DownloadStore.Task t : snap.tasks) {
                if (showCompletedOnly && t.status != DownloadStore.ST_SUCCESS) continue;
                show.add(t);
            }
        }
        dlEmptyTv.setText(showCompletedOnly ? "还没有已完成的任务" : "还没有下载任务，抓取图片后勾选保存即可");
        taskAdapter.setTasks(show);
        taskAdapter.notifyDataSetChanged();
    }

    private void renderOngoing(List<DownloadStore.Batch> list, long currentId) {
        dlOngoingBox.removeAllViews();
        if (list == null) {
            dlOngoingBox.setVisibility(View.GONE);
            return;
        }
        List<DownloadStore.Batch> others = new ArrayList<>();
        for (DownloadStore.Batch b : list) {
            if (b.id == currentId) continue;
            if (b.state == DownloadStore.ZS_DONE || b.state == DownloadStore.ZS_CANCELLED) continue;
            others.add(b);
        }
        if (others.isEmpty()) {
            dlOngoingBox.setVisibility(View.GONE);
            return;
        }
        dlOngoingBox.setVisibility(View.VISIBLE);
        TextView head = mkLabel("其他进行中 / 待处理任务", 0xFF8E8E93, 11);
        dlOngoingBox.addView(head, new LinearLayout.LayoutParams(MATCH, WRAP));
        for (final DownloadStore.Batch b : others) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(8), dp(6), dp(8), dp(6));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFF222226);
            bg.setCornerRadius(dp(6));
            row.setBackground(bg);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(MATCH, WRAP);
            rlp.topMargin = dp(4);
            boolean zip = b.type == DownloadStore.TYPE_ZIP;
            String name = b.displayName();
            if (name.length() > 16) name = name.substring(0, 16) + "…";
            String line1 = (zip ? "[ZIP] " : "[相册] ") + name + "    " + ongoingText(b);
            TextView t1 = mkLabel(line1, 0xFFE5E5EA, 13);
            t1.setSingleLine(true);
            t1.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(t1, new LinearLayout.LayoutParams(MATCH, WRAP));
            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100);
            pb.setProgress(ongoingPercent(b));
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(MATCH, dp(4));
            plp.topMargin = dp(4);
            row.addView(pb, plp);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showCompletedOnly = false;
                    toggleCompletedBtn.setText("查看已完成");
                    resetZipDialogState();
                    controller.showBatch(b.id);
                }
            });
            dlOngoingBox.addView(row, rlp);
        }
    }

    private static String ongoingText(DownloadStore.Batch b) {
        if (b.type == DownloadStore.TYPE_ZIP) {
            int eff = Math.max(0, b.total - b.skipped);
            switch (b.state) {
                case DownloadStore.ZS_PACKING:
                    return "正在打包 " + b.packed + " / " + eff + " 张";
                case DownloadStore.ZS_DONE:
                    return (ZipExportController.isLocalDest(b.destUri) ? "已保存到软件内 " : "已导出 ")
                            + b.success + " / " + eff + " 张";
                case DownloadStore.ZS_NEED_DECISION:
                    return "待处理：" + b.failed + " 张下载失败";
                case DownloadStore.ZS_PAUSED_STORAGE:
                    return "已暂停：存储空间不足";
                case DownloadStore.ZS_PACK_FAILED:
                    return "打包失败";
                case DownloadStore.ZS_CANCELLED:
                    return "已取消";
                default:
                    return "已下载 " + b.success + " / " + b.total + " 张";
            }
        }
        return "已保存 " + b.success + " / " + b.total + " 张" + (b.failed > 0 ? "（失败 " + b.failed + "）" : "");
    }

    private static int ongoingPercent(DownloadStore.Batch b) {
        if (b.type == DownloadStore.TYPE_ZIP && b.state == DownloadStore.ZS_PACKING) {
            int eff = Math.max(0, b.total - b.skipped);
            return eff > 0 ? b.packed * 100 / eff : 0;
        }
        if (b.type == DownloadStore.TYPE_ZIP && b.state == DownloadStore.ZS_DONE) return 100;
        return b.total > 0 ? b.success * 100 / b.total : 0;
    }

    // ---------- ZIP 状态弹窗（失败决策 / 空间不足 / 打包失败） ----------

    private void maybeShowZipDialog(final DownloadController.BatchSnapshot snap) {
        if (snap == null || snap.batchId < 0 || snap.type != DownloadStore.TYPE_ZIP) return;
        if (isFinishing()) return;
        int st = snap.state;
        boolean need = st == DownloadStore.ZS_NEED_DECISION || st == DownloadStore.ZS_PAUSED_STORAGE
                || st == DownloadStore.ZS_PACK_FAILED;
        if (!need) {
            if (zipDlgBatch != snap.batchId || zipDlgState != st) {
                zipDlgBatch = snap.batchId;
                zipDlgState = st;
                zipDlgShown = false;
            }
            return;
        }
        if (zipDlgBatch == snap.batchId && zipDlgState == st && zipDlgShown) return;
        zipDlgBatch = snap.batchId;
        zipDlgState = st;
        zipDlgShown = true;
        final long id = snap.batchId;
        final int failed = snap.failed;
        final int success = snap.success;
        if (st == DownloadStore.ZS_NEED_DECISION && failed > 0) {
            new AlertDialog.Builder(this)
                    .setTitle("有 " + failed + " 张图片下载失败")
                    .setMessage("已成功下载 " + success + " 张。\n\n可以重试失败项（保留原有序号），或跳过失败图片，仅打包成功项并重新从起始编号连续编号。")
                    .setPositiveButton("重试失败项", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            controller.retryFailed(id);
                        }
                    })
                    .setNeutralButton("跳过并打包", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            confirmSkipFailed(id, failed, success);
                        }
                    })
                    .setNegativeButton("取消任务", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            confirmCancelZip(id);
                        }
                    })
                    .show();
        } else if (st == DownloadStore.ZS_PAUSED_STORAGE) {
            new AlertDialog.Builder(this)
                    .setTitle("存储空间不足，任务已暂停")
                    .setMessage("已下载 " + success + " / " + snap.total + " 张。请清理设备空间后点“继续导出”。")
                    .setPositiveButton("继续导出", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            controller.resumeZip(id);
                        }
                    })
                    .setNeutralButton("取消导出", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            confirmCancelZip(id);
                        }
                    })
                    .setNegativeButton("稍后", null)
                    .show();
        } else if (st == DownloadStore.ZS_PACK_FAILED) {
            String msg = snap.stateMsg == null || snap.stateMsg.isEmpty() ? "写入压缩包失败" : snap.stateMsg;
            new AlertDialog.Builder(this)
                    .setTitle("打包 ZIP 失败")
                    .setMessage(msg + "\n\n原图暂存仍然保留，可直接重试打包，或取消任务清理临时文件。")
                    .setPositiveButton("重试打包", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            controller.retryZipPack(id);
                        }
                    })
                    .setNeutralButton("取消任务", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            confirmCancelZip(id);
                        }
                    })
                    .setNegativeButton("稍后", null)
                    .show();
        }
    }

    private void confirmSkipFailed(final long id, int failed, int success) {
        new AlertDialog.Builder(this)
                .setTitle("跳过失败图片并继续打包？")
                .setMessage("将跳过 " + failed + " 张失败图片，仅打包 " + success + " 张成功图片，并按起始编号重新从 001 样式连续编号。\n\n失败图片不会写入压缩包。")
                .setPositiveButton("确认跳过并打包", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        controller.skipFailedAndPack(id);
                    }
                })
                .setNegativeButton("返回", null)
                .show();
    }

    private void confirmCancelZip(final long id) {
        new AlertDialog.Builder(this)
                .setTitle("取消 ZIP 打包？")
                .setMessage("将删除已下载的暂存文件和未完成的压缩包（已保存的记录保留在历史批次中）。")
                .setPositiveButton("确认取消", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        controller.cancelZip(id);
                    }
                })
                .setNegativeButton("继续导出", null)
                .show();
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
                    String title = b.displayName().trim();
                    if (title.length() > 14) title = title.substring(0, 14) + "…";
                    String tag = b.type == DownloadStore.TYPE_ZIP ? "[ZIP] " : "[相册] ";
                    String state = b.type == DownloadStore.TYPE_ZIP && b.state == DownloadStore.ZS_CANCELLED ? " · 已取消"
                            : (b.type == DownloadStore.TYPE_ZIP && b.state == DownloadStore.ZS_DONE ? " · 已完成" : "");
                    labels[i] = tag + "#" + b.id + " · " + fmt.format(new Date(b.createdAt)) + " · 成功 " + b.success + "/" + b.total
                            + state + (title.isEmpty() ? "" : " · " + title);
                }
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("历史批次")
                        .setItems(labels, new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                showCompletedOnly = false;
                                toggleCompletedBtn.setText("查看已完成");
                                resetZipDialogState();
                                dlPanel.setVisibility(View.VISIBLE);
                                closePicker();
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
                name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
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
            h.name.setPaintFlags(h.name.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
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
            } else if (t.status == DownloadStore.ST_SKIPPED) {
                h.icon.setText("—");
                h.icon.setTextColor(0xFF8E8E93);
                h.name.setTextColor(0xFF8E8E93);
                h.name.setPaintFlags(h.name.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
                h.info.setText("已跳过");
                h.info.setTextColor(0xFF8E8E93);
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
        if (requestCode == REQ_NOTIFY_PERM) {
            // 通知权限无论是否授予，都继续申请悬浮窗；未授予通知时 startFloatingNow 会明确说明通知栏入口不可见
            guideOverlayPermission();
        }
    }

    // ==================== 生命周期 ====================

    @Override
    public void onBackPressed() {
        // v1.11.0 返回键优先级：切换中先取消切换 → 登录助手面板 → 选图/下载/书签/记录/收图/压缩包
        if (loginAssistant != null && loginAssistant.isRunning()) {
            loginAssistant.cancel();
            return;
        }
        if (loginPanel != null && loginPanel.getVisibility() == View.VISIBLE) {
            hideLoginPanelInternal();
            return;
        }
        if (pickerPanel.getVisibility() == View.VISIBLE) {
            if (widthPanel != null && widthPanel.getVisibility() == View.VISIBLE) {
                hideWidthPanel();
                return;
            }
            if (rangeSelecting) {
                cancelRangeMode();
                return;
            }
            if (inGroupView) {
                returnToWidthPanel();
                return;
            }
            closePicker();
            return;
        }
        if (dlPanel.getVisibility() == View.VISIBLE) {
            dlPanel.setVisibility(View.GONE);
            return;
        }
        if ((bookmarksPanel != null && bookmarksPanel.getVisibility() == View.VISIBLE)
                || (historyPanel != null && historyPanel.getVisibility() == View.VISIBLE)) {
            hideBrowserPanels();
            updateBookmarkUi();
            return;
        }
        if (collectPanel != null && collectPanel.getVisibility() == View.VISIBLE) {
            hideCollectPanel();
            return;
        }
        if (archivePanel != null && archivePanel.getVisibility() == View.VISIBLE) {
            if (archiveSelecting) {
                exitArchiveSelectionMode();
            } else {
                archivePanel.setVisibility(View.GONE);
            }
            return;
        }
        if (webView.canGoBack()) {
            webView.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onStart() {
        super.onStart();
        FloatingBallService.activityStarted(this);
    }

    @Override
    protected void onStop() {
        FloatingBallService.activityStopped(this);
        super.onStop();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra(EXTRA_OPEN_COLLECT, false)) {
            intent.removeExtra(EXTRA_OPEN_COLLECT);
            mainHandler.post(new Runnable() {
                @Override
                public void run() {
                    openCollectPicker();
                }
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
        if (updateManager != null) updateManager.resumePendingInstall();
        if (controller != null) controller.attach();
        if (awaitingOverlayGrant) {
            if (Settings.canDrawOverlays(this)) {
                awaitingOverlayGrant = false;
                startFloatingNow();
            }
        } else {
            syncFloatingState();
        }
        if (collectPanel != null && collectPanel.getVisibility() == View.VISIBLE) refreshCollectPanelUi();
        if (loginPanel != null && loginPanel.getVisibility() == View.VISIBLE
                && loginAssistant != null && !loginAssistant.isRunning()) {
            refreshLoginPanelUi();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 离开前台即停止进行中的自动切换（账号列表不再因锁屏验证而失效）
        if (loginAssistant != null && loginAssistant.isRunning()) {
            loginAssistant.cancel();
        }
        saveSelectionState();
        if (controller != null) controller.detach();
        if (webView != null) webView.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onDestroy() {
        stopScroll();
        saveSelectionState();
        if (widthController != null) {
            widthController.setListener(null);
            widthController.reset(null);
        }
        if (scanner != null) scanner.cancel();
        if (loginAssistant != null) loginAssistant.cancel();
        if (vaultStore != null) {
            vaultStore.close();
            vaultStore = null;
        }
        if (thumbs != null) thumbs.shutdown();
        if (controller != null) controller.shutdown();
        if (browserStore != null) browserStore.close();
        if (collectStore != null) {
            collectStore.close();
            collectStore = null;
        }
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }
}