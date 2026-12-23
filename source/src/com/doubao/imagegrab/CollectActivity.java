package com.doubao.imagegrab;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 可见的悬浮收图面板（v1.10.0）：
 *  - 只有本 Activity 获得焦点后（用户点悬浮球或在面板点“从剪贴板收图”）才读取一次剪贴板；
 *  - 解析 text/plain 多条 http(s) 地址与 text/html 的 img src，规范化去重、最多 50 条；
 *  - 逐条用实际 HTTP 响应校验（不伪造 Referer），通过后按剪贴板顺序追加到收图夹末尾并默认勾选；
 *  - 重复不新增不移动；达到 500 条上限拒绝并提示；结果提供“继续浏览 / 打开收图夹”。
 */
public class CollectActivity extends Activity {

    private static final int THREADS = 4;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private TextView statusTv;
    private TextView detailTv;
    private ProgressBar progressBar;
    private Button openBtn;
    private Button continueBtn;
    private CollectStore store;
    private ExecutorService pool;
    private volatile boolean cancelled = false;
    private boolean readStarted = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Color.parseColor("#111111"));
        getWindow().setNavigationBarColor(Color.parseColor("#111111"));
        store = new CollectStore(this);
        setContentView(buildContentView());
        refreshOpenButton();
        statusTv.setText("正在读取剪贴板…");
        detailTv.setText("只读取你刚复制的图片地址，不会扫描浏览器页面或截屏。");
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
    protected void onResume() {
        super.onResume();
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!cancelled && !readStarted && hasWindowFocus()) {
                    readStarted = true;
                    beginRead();
                }
            }
        }, 320);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && !cancelled && !readStarted) {
            readStarted = true;
            mainHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    beginRead();
                }
            }, 100);
        }
    }

    @Override
    protected void onDestroy() {
        cancelled = true;
        if (pool != null) {
            try {
                pool.shutdownNow();
            } catch (Throwable ignored) {
            }
        }
        if (store != null) {
            store.close();
            store = null;
        }
        super.onDestroy();
    }

    private View buildContentView() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xDD101012);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF232326);
        bg.setCornerRadius(dp(18));
        bg.setStroke(dp(1), 0xFF3A3A3E);
        card.setBackground(bg);
        card.setPadding(dp(20), dp(18), dp(20), dp(18));

        TextView title = new TextView(this);
        title.setText("悬浮收图");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(title, new LinearLayout.LayoutParams(match(), wrap()));

        TextView sub = new TextView(this);
        sub.setText("从剪贴板收集图片地址");
        sub.setTextColor(0xFF8E8E93);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(match(), wrap());
        subLp.topMargin = dp(2);
        card.addView(sub, subLp);

        statusTv = new TextView(this);
        statusTv.setTextColor(Color.WHITE);
        statusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        statusTv.setLineSpacing(0, 1.2f);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(match(), wrap());
        stLp.topMargin = dp(14);
        card.addView(statusTv, stLp);

        detailTv = new TextView(this);
        detailTv.setTextColor(0xFFB0B0B5);
        detailTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        detailTv.setLineSpacing(0, 1.25f);
        LinearLayout.LayoutParams dtLp = new LinearLayout.LayoutParams(match(), wrap());
        dtLp.topMargin = dp(8);
        card.addView(detailTv, dtLp);

        progressBar = new ProgressBar(this);
        progressBar.setIndeterminate(true);
        LinearLayout.LayoutParams prLp = new LinearLayout.LayoutParams(dp(30), dp(30));
        prLp.topMargin = dp(12);
        prLp.leftMargin = dp(2);
        card.addView(progressBar, prLp);

        openBtn = new Button(this);
        styleButton(openBtn, true);
        openBtn.setText("打开收图夹");
        openBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCollectPicker();
            }
        });
        LinearLayout.LayoutParams obLp = new LinearLayout.LayoutParams(match(), dp(48));
        obLp.topMargin = dp(16);
        card.addView(openBtn, obLp);

        continueBtn = new Button(this);
        styleButton(continueBtn, false);
        continueBtn.setText("继续浏览");
        continueBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        LinearLayout.LayoutParams cbLp = new LinearLayout.LayoutParams(match(), dp(46));
        cbLp.topMargin = dp(10);
        card.addView(continueBtn, cbLp);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(match(), wrap(), Gravity.CENTER);
        cardLp.leftMargin = dp(20);
        cardLp.rightMargin = dp(20);
        root.addView(card, cardLp);
        return root;
    }

    private void beginRead() {
        if (cancelled) return;
        ClipData clip = null;
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) clip = cm.getPrimaryClip();
        } catch (Throwable ignored) {
        }
        final ClipboardImageParser.ParseResult parsed = ClipboardImageParser.parse(clip);
        if (parsed.candidates.isEmpty()) {
            int total = store == null ? 0 : store.count();
            if (!parsed.hadClipContent) {
                showResult("剪贴板里没有内容\n请先在浏览器长按图片并复制图片地址", "收图夹共 " + total + " 张");
            } else if (parsed.hadOnlyUriOrBitmap) {
                showResult("剪贴板里是图片或文件，不是图片地址\n收图只接受以 http:// 或 https:// 开头的图片地址",
                        "收图夹共 " + total + " 张");
            } else {
                showResult("剪贴板里没有可读取的图片地址\n只接受 http:// 或 https:// 图片地址；不接收位图截图、data:、blob:、file: 或普通网页地址",
                        "收图夹共 " + total + " 张");
            }
            refreshOpenButton();
            return;
        }
        // 先按收图夹现状分出重复项与超上限项，再只校验真正可能新增的地址（保持剪贴板顺序）。
        int dupInitial = 0;
        List<ClipboardImageParser.Candidate> fresh = new ArrayList<>();
        for (ClipboardImageParser.Candidate c : parsed.candidates) {
            if (store.findByNorm(c.normUrl) != null) dupInitial++;
            else fresh.add(c);
        }
        int capacity = Math.max(0, CollectStore.MAX_ITEMS - store.count());
        int checkCount = Math.min(capacity, fresh.size());
        int cappedInitial = fresh.size() - checkCount;
        final int dupStart = dupInitial;
        final int cappedStart = cappedInitial;
        final List<ClipboardImageParser.Candidate> toCheck = new ArrayList<>(fresh.subList(0, checkCount));
        if (toCheck.isEmpty()) {
            final String primary;
            if (dupInitial > 0 && cappedInitial == 0) {
                primary = parsed.candidates.size() == 1 ? "这张图片已经在收图夹里" : "这 " + dupInitial + " 张图片已经在收图夹里";
            } else if (cappedInitial > 0) {
                primary = "收图夹已达 " + CollectStore.MAX_ITEMS + " 张上限，本次未新增\n请先保存或清空收图夹后再收图";
            } else {
                primary = "本次未新增图片";
            }
            showResult(primary, "收图夹共 " + store.count() + " / " + CollectStore.MAX_ITEMS + " 张");
            refreshOpenButton();
            return;
        }
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (cancelled) return;
                progressBar.setVisibility(View.VISIBLE);
                statusTv.setText("正在校验剪贴板中的 " + toCheck.size() + " 个图片地址…");
                detailTv.setText("只确认是否是可读取的图片；不缩放、不重新编码，原图仍由后续保存步骤下载。");
                openBtn.setEnabled(false);
                openBtn.setAlpha(0.4f);
            }
        });
        pool = Executors.newFixedThreadPool(THREADS);
        String defaultUa = "";
        try {
            defaultUa = android.webkit.WebSettings.getDefaultUserAgent(this);
        } catch (Throwable ignored) {
        }
        final String ua = defaultUa;
        final AtomicInteger done = new AtomicInteger(0);
        final List<Future<ImageUrlValidator.Result>> futures = new ArrayList<>();
        for (int i = 0; i < toCheck.size(); i++) {
            final ClipboardImageParser.Candidate cand = toCheck.get(i);
            futures.add(pool.submit(new java.util.concurrent.Callable<ImageUrlValidator.Result>() {
                @Override
                public ImageUrlValidator.Result call() {
                    ImageUrlValidator.Result r = ImageUrlValidator.validate(cand.url, ua);
                    final int d = done.incrementAndGet();
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!cancelled) {
                                statusTv.setText("正在校验剪贴板中的图片地址（" + d + "/" + toCheck.size() + "）…");
                            }
                        }
                    });
                    return r;
                }
            }));
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<ImageUrlValidator.Result> results = new ArrayList<>();
                for (Future<ImageUrlValidator.Result> f : futures) {
                    try {
                        results.add(f.get());
                    } catch (Throwable t) {
                        results.add(new ImageUrlValidator.Result(ImageUrlValidator.RESULT_NETWORK, "校验中断"));
                    }
                }
                if (cancelled) return;
                final CollectStore localStore = store;
                if (localStore == null) return;
                int added = 0, dup = dupStart, notImage = 0, auth = 0, network = 0, capped = cappedStart;
                long now = System.currentTimeMillis();
                for (int i = 0; i < toCheck.size(); i++) {
                    ClipboardImageParser.Candidate c = toCheck.get(i);
                    ImageUrlValidator.Result r = i < results.size()
                            ? results.get(i)
                            : new ImageUrlValidator.Result(ImageUrlValidator.RESULT_NETWORK, "校验中断");
                    if (r.code == ImageUrlValidator.RESULT_OK) {
                        long id = localStore.add(c.url, c.normUrl, true, now + i);
                        if (id >= 0) added++;
                        else if (id == -1) capped++;
                        else if (id == -2) dup++;
                        else network++;
                    } else if (r.code == ImageUrlValidator.RESULT_AUTH) {
                        auth++;
                    } else if (r.code == ImageUrlValidator.RESULT_NETWORK) {
                        network++;
                    } else {
                        notImage++;
                    }
                }
                final int totalAfter = localStore.count();
                final String primary;
                if (added > 0) {
                    primary = "已从剪贴板收下 " + added + " 张图片，收图夹共 " + totalAfter + " 张";
                } else if (dup > 0 && notImage == 0 && auth == 0 && network == 0 && capped == 0) {
                    primary = parsed.candidates.size() == 1 ? "这张图片已经在收图夹里" : "这 " + dup + " 张图片已经在收图夹里";
                } else if (capped > 0 && notImage == 0 && auth == 0 && network == 0 && dup == 0) {
                    primary = "收图夹已达 " + CollectStore.MAX_ITEMS + " 张上限，本次未新增\n请先保存或清空收图夹后再收图";
                } else if (auth > 0 && notImage == 0 && network == 0 && dup == 0 && capped == 0) {
                    primary = "需要登录或防盗链，无法读取这张图片\n请回到原浏览器确认图片可访问，或使用本应用内置浏览器抓取";
                } else if (network > 0 && notImage == 0 && auth == 0 && dup == 0 && capped == 0) {
                    primary = "网络失败，无法读取图片地址\n请检查网络后重试";
                } else if (notImage > 0 && auth == 0 && network == 0 && dup == 0 && capped == 0) {
                    primary = "这不是可读取的图片地址\n返回内容不是图片，可能已失效或需要登录/防盗链";
                } else {
                    primary = "本次未新增图片" + (totalAfter > 0 ? "，收图夹共 " + totalAfter + " 张" : "");
                }
                StringBuilder detail = new StringBuilder();
                if (parsed.truncated) detail.append("剪贴板地址超过 50 条，本次只处理前 50 条。\n");
                List<String> parts = new ArrayList<>();
                if (added > 0) parts.add("新增 " + added + " 张");
                if (dup > 0) parts.add("已存在 " + dup + " 张");
                if (notImage > 0) parts.add("不是图片 " + notImage + " 张");
                if (auth > 0) parts.add("需要登录/防盗链 " + auth + " 张");
                if (network > 0) parts.add("网络失败 " + network + " 张");
                if (capped > 0) parts.add("超出上限未收 " + capped + " 张");
                if (!parts.isEmpty()) {
                    for (int i = 0; i < parts.size(); i++) {
                        if (i > 0) detail.append(" · ");
                        detail.append(parts.get(i));
                    }
                    detail.append("\n");
                }
                detail.append("收图夹共 ").append(totalAfter).append(" / ").append(CollectStore.MAX_ITEMS).append(" 张");
                if (added > 0) {
                    CollectStore.notifyChanged(CollectActivity.this);
                }
                final String detailText = detail.toString();
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (cancelled) return;
                        showResult(primary, detailText);
                        refreshOpenButton();
                    }
                });
                try {
                    pool.shutdownNow();
                } catch (Throwable ignored) {
                }
            }
        }, "collect-commit").start();
    }

    private void showResult(String primary, String detail) {
        progressBar.setVisibility(View.GONE);
        statusTv.setText(primary);
        detailTv.setText(detail);
    }

    private void refreshOpenButton() {
        int count = store == null ? 0 : store.count();
        openBtn.setText("打开收图夹（" + count + "）");
        boolean enabled = count > 0;
        openBtn.setEnabled(enabled);
        openBtn.setAlpha(enabled ? 1f : 0.4f);
    }

    private void openCollectPicker() {
        int count = store == null ? 0 : store.count();
        if (count <= 0) {
            Toast.makeText(this, "收图夹还是空的", Toast.LENGTH_SHORT).show();
            return;
        }
        Intent i = new Intent(this, MainActivity.class);
        i.putExtra(MainActivity.EXTRA_OPEN_COLLECT, true);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            startActivity(i);
            finish();
        } catch (Throwable t) {
            Toast.makeText(this, "无法打开收图夹：" + t.getClass().getSimpleName(), Toast.LENGTH_SHORT).show();
        }
    }

    private void styleButton(Button b, boolean primary) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        g.setColor(primary ? 0xFF0A84FF : 0xFF2C2C30);
        if (!primary) g.setStroke(dp(1), 0xFF5A5A60);
        b.setBackground(g);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setAllCaps(false);
    }

    private int dp(int v) {
        return Math.round(getResources().getDisplayMetrics().density * v);
    }

    private static int match() {
        return LinearLayout.LayoutParams.MATCH_PARENT;
    }

    private static int wrap() {
        return LinearLayout.LayoutParams.WRAP_CONTENT;
    }
}