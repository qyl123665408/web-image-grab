package com.doubao.imagegrab;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.webkit.ValueCallback;
import android.webkit.WebBackForwardList;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.HashSet;

/**
 * 账号切换状态机（v1.11.0）：登录助手只负责编排，不直接持有界面。
 * 通过一次性随机键 + evaluateJavascript 轮询 login_helper.js 的结果，不注册常驻 addJavascriptInterface。
 * 所有步骤都检查 HTTPS 与白名单主机；任何不确定/多候选/跳外站/超时/验证码都停止，不自动重试、不续跑。
 */
public class LoginAssistantController {

    public interface Listener {
        void onLoginStatusChanged(String message, boolean running);
        void onLoginFinished(boolean success, String message);
    }

    private interface StepCallback {
        void onResult(JSONObject res);
    }

    private enum State {
        INSPECT,
        TRY_PASSWORD_TAB,
        CLICK_ME,
        AFTER_CLICK_ME,
        CLICK_LOGIN_ENTRY,
        WAIT_LOGIN_FORM,
        FORM_READY,
        AFTER_FILL,
        WAIT_RESULT,
        LOGOUT_SCROLL,
        LOGOUT_CLICK,
        WAIT_LOGOUT_CONFIRM,
        WAIT_ACCOUNT_NAV
    }

    private static final long TOTAL_TIMEOUT_MS = 120000;
    private static final long JS_STEP_TIMEOUT_MS = 3500;
    private static final long DOM_RENDER_DELAY_MS = 350;

    private final Context appContext;
    private final WebView webView;
    private final VaultStore store;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final String loginJs;
    private Listener listener;

    private boolean running = false;
    private boolean inFlight = false;
    private State state = State.INSPECT;
    private long stateDeadline = 0;
    private long stateStartedAt = 0;
    private long sessionStartedAt = 0;

    private String siteHost = "";
    private String accountLabel = "";
    private VaultStore.Credential credential;

    private String currentUrl = "";
    private boolean pageLoading = false;
    private long pageReadyAt = 0;
    private boolean scriptInjected = false;
    private long navGeneration = 0;
    private long actionSeq = 0;

    private boolean logoutAttempted = false;
    private boolean clickedLogout = false;
    private long logoutClickAt = 0;
    private boolean clickedConfirm = false;
    private long confirmClickAt = 0;
    private boolean jsConfirmAccepted = false;
    private boolean logoutSucceeded = false;

    private boolean tabClickAttempted = false;
    private boolean clickedLoginEntry = false;
    private boolean passwordFilled = false;
    private boolean loginClicked = false;
    private String submittedUrl = "";
    private long loginSubmittedAt = 0;
    private boolean verifyMeClicked = false;
    private long verifyMeClickedAt = 0;
    private int verifyMeClicks = 0;
    private int emptyInspectCount = 0;
    private int inspectBackTries = 0;
    private boolean profileScrolled = false;
    private int accountNavAttempts = 0;
    private int accountNavEmptyTries = 0;
    private final HashSet<String> accountNavSkip = new HashSet<>();

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            tick();
        }
    };

    public LoginAssistantController(Context context, WebView webView, VaultStore store) {
        this.appContext = context.getApplicationContext();
        this.webView = webView;
        this.store = store;
        this.loginJs = loadAsset("login_helper.js");
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public boolean isRunning() {
        return running;
    }

    private String loadAsset(String name) {
        InputStream is = null;
        try {
            is = appContext.getAssets().open(name);
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            return new String(bo.toByteArray(), "UTF-8");
        } catch (Exception e) {
            return "";
        } finally {
            if (is != null) try { is.close(); } catch (Throwable ignored) {
            }
        }
    }

    // ==================== 对外入口 ====================

    public void start(VaultStore.Site site, VaultStore.Account account) {
        if (running) return;
        if (site == null || account == null) return;
        if (!SiteAdapters.isSupported(site.host)) {
            notifyInstantFail("该网站暂不支持自动登录");
            return;
        }
        String url = webView.getUrl();
        if (!SiteAdapters.isAllowedPage(site.host, url)) {
            notifyInstantFail("当前页面不是该网站的 HTTPS 页面，无法自动登录");
            return;
        }
        if (loginJs == null || loginJs.isEmpty()) {
            notifyInstantFail("登录助手脚本缺失，无法自动切换");
            return;
        }
        VaultStore.Credential cred;
        try {
            cred = store.getCredentials(account.id);
        } catch (VaultStore.VaultException e) {
            notifyInstantFail(e.getMessage());
            return;
        }
        if (cred.siteId != site.id) {
            cred.clear();
            notifyInstantFail("账号与网站不匹配，已停止");
            return;
        }

        running = true;
        inFlight = false;
        actionSeq++;
        navGeneration++;
        siteHost = site.host;
        accountLabel = account.label == null || account.label.isEmpty() ? "账号" : account.label;
        credential = cred;
        currentUrl = url;
        pageLoading = false;
        pageReadyAt = 0;
        scriptInjected = false;
        logoutAttempted = false;
        clickedLogout = false;
        logoutClickAt = 0;
        clickedConfirm = false;
        confirmClickAt = 0;
        jsConfirmAccepted = false;
        logoutSucceeded = false;
        tabClickAttempted = false;
        clickedLoginEntry = false;
        passwordFilled = false;
        loginClicked = false;
        submittedUrl = "";
        loginSubmittedAt = 0;
        verifyMeClicked = false;
        verifyMeClickedAt = 0;
        verifyMeClicks = 0;
        emptyInspectCount = 0;
        inspectBackTries = 0;
        profileScrolled = false;
        accountNavAttempts = 0;
        accountNavEmptyTries = 0;
        accountNavSkip.clear();
        sessionStartedAt = SystemClock.uptimeMillis();
        state = State.INSPECT;
        stateStartedAt = sessionStartedAt;
        stateDeadline = sessionStartedAt + 30000;

        notifyStatus("正在检查登录状态…", true);
        mainHandler.removeCallbacks(tickRunnable);
        mainHandler.postDelayed(tickRunnable, 150);
    }

    private void notifyInstantFail(String msg) {
        if (listener != null) {
            listener.onLoginStatusChanged(msg, false);
            listener.onLoginFinished(false, msg);
        }
    }

    public void cancel() {
        if (!running) return;
        String msg;
        if (logoutSucceeded) {
            msg = "已取消：已退出当前账号，但自动登录未完成";
        } else if (clickedLogout) {
            msg = "已取消账号切换（已点击退出登录，请检查页面当前登录状态）";
        } else {
            msg = "已取消账号切换";
        }
        finish(false, msg);
    }

    // ==================== WebView 回调 ====================

    public void onPageStarted(String url) {
        currentUrl = url == null ? "" : url;
        pageLoading = true;
        scriptInjected = false;
        navGeneration++;
        if (!running) return;
        String reject = rejectReason(currentUrl);
        if (reject != null) {
            fail(reject);
            return;
        }
        scheduleTick(250);
    }

    public void onPageFinished(String url) {
        currentUrl = url == null ? "" : url;
        pageLoading = false;
        pageReadyAt = SystemClock.uptimeMillis() + DOM_RENDER_DELAY_MS;
        scriptInjected = false;
        if (!running) return;
        String reject = rejectReason(currentUrl);
        if (reject != null) {
            fail(reject);
            return;
        }
        scheduleTick(300);
    }

    /** MainActivity.WebChromeClient.onJsConfirm 调用；只在退出登录且文本含“退出登录”时自动确认。 */
    public boolean onJsConfirm(String message) {
        if (!running) return false;
        if ((state == State.WAIT_LOGOUT_CONFIRM || state == State.LOGOUT_CLICK
                || state == State.AFTER_CLICK_ME || state == State.WAIT_ACCOUNT_NAV)
                && message != null
                && (message.contains("退出登录") || message.contains("退出当前账号")
                || message.contains("退出账号") || message.contains("退出帐号")
                || message.contains("切换账号") || message.contains("切换帐号")
                || message.contains("更换账号") || message.contains("更换帐号"))) {
            jsConfirmAccepted = true;
            if (state == State.LOGOUT_CLICK) state = State.WAIT_LOGOUT_CONFIRM;
            if (message.contains("退出") && (state == State.AFTER_CLICK_ME || state == State.WAIT_ACCOUNT_NAV)) {
                clickedLogout = true;
                logoutClickAt = SystemClock.uptimeMillis();
            }
            stateDeadline = SystemClock.uptimeMillis() + 10000;
            return true;
        }
        return false;
    }

    // ==================== 主循环 ====================

    private void scheduleTick(long delay) {
        mainHandler.removeCallbacks(tickRunnable);
        if (running) mainHandler.postDelayed(tickRunnable, Math.max(0, delay));
    }

    private void enter(State s, long timeoutMs) {
        state = s;
        stateStartedAt = SystemClock.uptimeMillis();
        stateDeadline = stateStartedAt + timeoutMs;
        scheduleTick(0);
    }

    private void tick() {
        if (!running) return;
        if (inFlight) {
            scheduleTick(180);
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (now - sessionStartedAt > TOTAL_TIMEOUT_MS) {
            fail("操作超时，已停止自动切换");
            return;
        }
        String url = webView.getUrl();
        if (url != null && !url.isEmpty()) currentUrl = url;
        String reject = rejectReason(currentUrl);
        if (reject != null) {
            fail(reject);
            return;
        }
        if (pageLoading || now < pageReadyAt) {
            scheduleTick(220);
            return;
        }
        if (!scriptInjected) {
            injectScript();
            scheduleTick(220);
            return;
        }
        if (now > stateDeadline) {
            fail(timeoutMessageForState());
            return;
        }
        switch (state) {
            case INSPECT:
                stepInspect();
                break;
            case TRY_PASSWORD_TAB:
                stepTryPasswordTab();
                break;
            case CLICK_ME:
                stepClickMe();
                break;
            case AFTER_CLICK_ME:
                stepAfterClickMe();
                break;
            case CLICK_LOGIN_ENTRY:
                stepClickLoginEntry();
                break;
            case WAIT_LOGIN_FORM:
                stepWaitLoginForm();
                break;
            case FORM_READY:
                stepFormReady();
                break;
            case AFTER_FILL:
                stepAfterFill();
                break;
            case WAIT_RESULT:
                stepWaitResult();
                break;
            case LOGOUT_SCROLL:
                stepLogoutScroll();
                break;
            case LOGOUT_CLICK:
                stepLogoutClick();
                break;
            case WAIT_LOGOUT_CONFIRM:
                stepWaitLogoutConfirm();
                break;
            case WAIT_ACCOUNT_NAV:
                stepWaitAccountNav();
                break;
            default:
                fail("未知状态，已停止");
        }
    }

    private void injectScript() {
        try {
            webView.evaluateJavascript(loginJs + "\n;'ok';", null);
            scriptInjected = true;
        } catch (Throwable t) {
            fail("注入登录助手脚本失败，请重试");
        }
    }

    // ==================== 各状态步骤 ====================

    private void stepInspect() {
        runJsStep("inspect", null, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                if (res.optString("error", "").length() > 0) {
                    fail("页面脚本执行失败，请重试或手动完成");
                    return;
                }
                String rej = checkResultUrl(res);
                if (rej != null) {
                    fail(rej);
                    return;
                }
                int pwdCount = res.optInt("pwdCount", 0);
                if (pwdCount > 1) {
                    fail("页面上有多个密码输入框，已停止自动填写");
                    return;
                }
                if (res.optBoolean("logoutAmbiguous")) {
                    fail("页面上有多个「退出登录」入口，无法确定要点击哪一个");
                    return;
                }
                boolean hasLogout = res.optBoolean("hasLogout");
                boolean loginEntry = res.optBoolean("loginEntry");
                if (hasLogout && loginEntry) {
                    fail("页面同时出现登录入口和「退出登录」，无法判断登录状态");
                    return;
                }
                if (pwdCount == 1) {
                    String ch = res.optString("challenge", "");
                    if (!ch.isEmpty()) {
                        fail(manualReason(ch));
                        return;
                    }
                    if (res.optBoolean("loginError")) {
                        fail("页面显示账号或密码错误，请检查账号管家中的密码");
                        return;
                    }
                    enter(State.FORM_READY, 8000);
                    return;
                }
                if (hasLogout) {
                    beginLogoutFlow();
                    return;
                }
                if (loginEntry) {
                    enter(State.CLICK_LOGIN_ENTRY, 8000);
                    return;
                }
                if (res.optBoolean("loginAmbiguous")) {
                    fail("页面上有多个登录入口，无法确定要点击哪一个");
                    return;
                }
                if (res.optBoolean("hasMe")) {
                    enter(State.CLICK_ME, 8000);
                    return;
                }
                if (res.optBoolean("meAmbiguous")) {
                    fail("底部「我 / 我的」入口不唯一，无法确定要点击哪一个");
                    return;
                }
                String ch = res.optString("challenge", "");
                if (!ch.isEmpty()) {
                    fail(manualReason(ch));
                    return;
                }
                emptyInspectCount++;
                if (emptyInspectCount >= 2 && inspectBackTries < 2 && canGoBackSameSite()) {
                    // 用户可能停在「系统设置」等二级页启动切换：同站历史里返回上一页再查，
                    // 避免直接把二级页当成「没有登录入口」而失败
                    inspectBackTries++;
                    emptyInspectCount = 0;
                    notifyStatus("当前页面没有登录入口，正在返回上一页…", true);
                    webView.goBack();
                    scheduleTick(500);
                } else if (emptyInspectCount >= 2 && !tabClickAttempted) {
                    enter(State.TRY_PASSWORD_TAB, 5000);
                } else {
                    scheduleTick(550);
                }
            }
        });
    }

    private boolean canGoBackSameSite() {
        try {
            WebBackForwardList list = webView.copyBackForwardList();
            if (list == null || list.getCurrentIndex() <= 0) return false;
            String prev = list.getItemAtIndex(list.getCurrentIndex() - 1).getUrl();
            return prev != null && SiteAdapters.isAllowedPage(siteHost, prev);
        } catch (Throwable t) {
            return false;
        }
    }

    private void beginLogoutFlow() {
        logoutAttempted = true;
        clickedLogout = false;
        clickedConfirm = false;
        jsConfirmAccepted = false;
        logoutSucceeded = false;
        notifyStatus("正在退出当前账号…", true);
        enter(State.LOGOUT_SCROLL, 8000);
    }

    private void stepTryPasswordTab() {
        notifyStatus("正在查找密码登录入口…", true);
        runJsStep("click_password_tab", null, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                if (res.optString("error", "").length() > 0) {
                    fail("页面脚本执行失败，请重试或手动完成");
                    return;
                }
                if (res.optBoolean("clicked")) {
                    tabClickAttempted = true;
                    enter(State.WAIT_LOGIN_FORM, 15000);
                } else {
                    fail("没有找到登录表单、顶部登录入口或底部「我 / 我的」入口，也未找到「密码登录 / 账号登录」切换");
                }
            }
        });
    }

    private void stepClickMe() {
        notifyStatus("正在进入「我 / 我的」页面…", true);
        runJsStep("click_me", null, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                if (res.optString("error", "").length() > 0) {
                    fail("页面脚本执行失败，请重试或手动完成");
                    return;
                }
                if (res.optBoolean("clicked")) {
                    enter(State.AFTER_CLICK_ME, 30000);
                } else {
                    String reason = res.optString("reason", "");
                    if ("ambiguous".equals(reason)) {
                        fail("底部「我 / 我的」入口不唯一，无法确定要点击哪一个");
                    } else {
                        fail("没有找到底部「我 / 我的」入口");
                    }
                }
            }
        });
    }

    private void stepAfterClickMe() {
        runJsStep("probe_profile", null, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                if (res.optString("error", "").length() > 0) {
                    fail("页面脚本执行失败，请重试或手动完成");
                    return;
                }
                String rej = checkResultUrl(res);
                if (rej != null) {
                    fail(rej);
                    return;
                }
                int pwdCount = res.optInt("pwdCount", 0);
                if (pwdCount > 1) {
                    fail("页面上有多个密码输入框，已停止自动填写");
                    return;
                }
                if (res.optBoolean("logoutAmbiguous")) {
                    fail("页面上有多个「退出登录」入口，无法确定要点击哪一个");
                    return;
                }
                boolean hasLogout = res.optBoolean("hasLogout");
                boolean loginEntry = res.optBoolean("loginEntry");
                if (hasLogout && loginEntry) {
                    fail("页面同时出现登录入口和「退出登录」，无法判断登录状态");
                    return;
                }
                if (pwdCount == 1) {
                    String ch = res.optString("challenge", "");
                    if (!ch.isEmpty()) {
                        fail(manualReason(ch));
                        return;
                    }
                    enter(State.FORM_READY, 8000);
                    return;
                }
                if (hasLogout) {
                    beginLogoutFlow();
                    return;
                }
                if (loginEntry) {
                    enter(State.CLICK_LOGIN_ENTRY, 8000);
                    return;
                }
                if (res.optBoolean("loginAmbiguous")) {
                    fail("页面上有多个登录入口，无法确定要点击哪一个");
                    return;
                }
                if (res.optBoolean("meAmbiguous")) {
                    fail("底部「我 / 我的」入口不唯一，无法确定要点击哪一个");
                    return;
                }
                if (res.optBoolean("hasLogoutConfirm")) {
                    clickVisibleLogoutConfirm();
                    return;
                }
                // 先滚动一次，兼容「退出登录」在页面底部懒加载的情况
                if (!profileScrolled) {
                    profileScrolled = true;
                    runJsStep("scroll_bottom", null, new StepCallback() {
                        @Override
                        public void onResult(JSONObject scrollRes) {
                            if (!running) return;
                            scheduleTick(450);
                        }
                    });
                    return;
                }
                // 我的页没有直接显示退出登录 / 登录入口：进入设置 / 账号与安全 / 切换账号等常见入口继续查找
                stepAccountNav();
            }
        });
    }

    private void stepAccountNav() {
        notifyStatus("正在查找退出登录 / 切换账号入口…", true);
        JSONObject args = new JSONObject();
        try {
            JSONArray skip = new JSONArray();
            for (String k : accountNavSkip) skip.put(k);
            args.put("skipKinds", skip);
        } catch (Throwable ignored) {
        }
        runJsStep("click_account_action", args, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                if (res.optString("error", "").length() > 0) {
                    fail("页面脚本执行失败，请重试或手动完成");
                    return;
                }
                if (res.optBoolean("clicked")) {
                    String kind = res.optString("kind", "");
                    if (!kind.isEmpty()) accountNavSkip.add(kind);
                    long now = SystemClock.uptimeMillis();
                    if ("logout".equals(kind)) {
                        clickedLogout = true;
                        logoutClickAt = now;
                        clickedConfirm = false;
                        notifyStatus("正在退出当前账号…", true);
                        enter(State.WAIT_LOGOUT_CONFIRM, 10000);
                        scheduleTick(500);
                        return;
                    }
                    accountNavEmptyTries = 0;
                    accountNavAttempts++;
                    enter(State.WAIT_ACCOUNT_NAV, 30000);
                    scheduleTick(450);
                } else {
                    String reason = res.optString("reason", "");
                    if ("ambiguous".equals(reason)) {
                        fail("页面上有多个「退出登录 / 切换账号 / 设置」入口，无法确定要点击哪一个");
                    } else if (accountNavEmptyTries < 16) {
                        // 「我的」页或二级页常由 JS 异步渲染（接口返回后才出现系统设置 / 退出登录），
                        // 单次探测为空不代表没有入口：继续等待并重试，期间页面若出现退出 / 登录表单会立即走对应流程
                        accountNavEmptyTries++;
                        notifyStatus("正在等待页面加载退出登录 / 切换账号入口…", true);
                        scheduleTick(600);
                    } else {
                        fail("没有找到「退出登录 / 切换账号」入口，也未找到可进入的设置或账号安全入口，请手动退出或切换账号");
                    }
                }
            }
        });
    }

    private void clickVisibleLogoutConfirm() {
        runJsStep("click_logout_confirm", null, new StepCallback() {
            @Override
            public void onResult(JSONObject confRes) {
                if (!running) return;
                if (confRes.optBoolean("clicked")) {
                    clickedConfirm = true;
                    clickedLogout = true;
                    confirmClickAt = SystemClock.uptimeMillis();
                    logoutClickAt = confirmClickAt;
                    enter(State.WAIT_LOGOUT_CONFIRM, 10000);
                    scheduleTick(500);
                } else if ("ambiguous".equals(confRes.optString("reason", ""))) {
                    fail("切换账号 / 退出确认弹层有多个确认按钮，无法确定要点击哪一个");
                } else {
                    scheduleTick(500);
                }
            }
        });
    }

    private void stepWaitAccountNav() {
        runJsStep("probe_profile", null, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                if (res.optString("error", "").length() > 0) {
                    fail("页面脚本执行失败，请重试或手动完成");
                    return;
                }
                String rej = checkResultUrl(res);
                if (rej != null) {
                    fail(rej);
                    return;
                }
                int pwdCount = res.optInt("pwdCount", 0);
                if (pwdCount > 1) {
                    fail("页面上有多个密码输入框，已停止自动填写");
                    return;
                }
                if (res.optBoolean("logoutAmbiguous")) {
                    fail("页面上有多个「退出登录」入口，无法确定要点击哪一个");
                    return;
                }
                if (pwdCount == 1) {
                    String ch = res.optString("challenge", "");
                    if (!ch.isEmpty()) {
                        fail(manualReason(ch));
                        return;
                    }
                    if (res.optBoolean("loginError")) {
                        fail("页面显示账号或密码错误，请检查账号管家中的密码");
                        return;
                    }
                    enter(State.FORM_READY, 8000);
                    return;
                }
                boolean hasLogout = res.optBoolean("hasLogout");
                boolean loginEntry = res.optBoolean("loginEntry");
                if (hasLogout && loginEntry) {
                    fail("页面同时出现登录入口和「退出登录」，无法判断登录状态");
                    return;
                }
                if (hasLogout) {
                    notifyStatus("正在退出当前账号…", true);
                    enter(State.LOGOUT_CLICK, 8000);
                    scheduleTick(450);
                    return;
                }
                if (loginEntry) {
                    enter(State.CLICK_LOGIN_ENTRY, 8000);
                    return;
                }
                if (res.optBoolean("hasLogoutConfirm")) {
                    clickVisibleLogoutConfirm();
                    return;
                }
                long now = SystemClock.uptimeMillis();
                if (now - stateStartedAt < 1100) {
                    scheduleTick(450);
                    return;
                }
                if (accountNavAttempts >= 4) {
                    fail("进入设置 / 账号页后仍未找到「退出登录」或「切换账号」入口，请手动退出后重试");
                    return;
                }
                stepAccountNav();
            }
        });
    }

    private void stepClickLoginEntry() {
        notifyStatus("正在打开登录页面…", true);
        runJsStep("click_login_entry", null, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                if (res.optString("error", "").length() > 0) {
                    fail("页面脚本执行失败，请重试或手动完成");
                    return;
                }
                if (res.optBoolean("clicked")) {
                    clickedLoginEntry = true;
                    enter(State.WAIT_LOGIN_FORM, 15000);
                } else {
                    String reason = res.optString("reason", "");
                    if ("ambiguous".equals(reason)) {
                        fail("页面上有多个登录入口，无法确定要点击哪一个");
                    } else {
                        fail("没有找到顶部登录入口「登录 / 立即登录」");
                    }
                }
            }
        });
    }

    private void stepWaitLoginForm() {
        runJsStep("inspect", null, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                if (res.optString("error", "").length() > 0) {
                    fail("页面脚本执行失败，请重试或手动完成");
                    return;
                }
                String rej = checkResultUrl(res);
                if (rej != null) {
                    fail(rej);
                    return;
                }
                int pwdCount = res.optInt("pwdCount", 0);
                if (pwdCount > 1) {
                    fail("页面上有多个密码输入框，已停止自动填写");
                    return;
                }
                if (pwdCount == 1) {
                    String ch = res.optString("challenge", "");
                    if (!ch.isEmpty()) {
                        fail(manualReason(ch));
                        return;
                    }
                    if (res.optBoolean("loginError")) {
                        fail("页面显示账号或密码错误，请检查账号管家中的密码");
                        return;
                    }
                    enter(State.FORM_READY, 8000);
                    return;
                }
                long now = SystemClock.uptimeMillis();
                if (res.optBoolean("hasLogout") && !loginClicked) {
                    fail("页面仍处于已登录状态，没有打开登录表单");
                    return;
                }
                if (!tabClickAttempted && now - stateStartedAt > 900) {
                    tabClickAttempted = true;
                    notifyStatus("正在切换密码登录…", true);
                    runJsStep("click_password_tab", null, new StepCallback() {
                        @Override
                        public void onResult(JSONObject tabRes) {
                            if (!running) return;
                            if (tabRes.optBoolean("clicked")) {
                                stateDeadline = SystemClock.uptimeMillis() + 12000;
                                scheduleTick(500);
                            } else {
                                scheduleTick(500);
                            }
                        }
                    });
                    return;
                }
                scheduleTick(500);
            }
        });
    }

    private void stepFormReady() {
        runJsStep("inspect", null, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                if (res.optString("error", "").length() > 0) {
                    fail("页面脚本执行失败，请重试或手动完成");
                    return;
                }
                String rej = checkResultUrl(res);
                if (rej != null) {
                    fail(rej);
                    return;
                }
                int pwdCount = res.optInt("pwdCount", 0);
                if (pwdCount > 1) {
                    fail("页面上有多个密码输入框，已停止自动填写");
                    return;
                }
                if (pwdCount == 0) {
                    fail("登录表单已消失，请重试");
                    return;
                }
                String ch = res.optString("challenge", "");
                if (!ch.isEmpty()) {
                    fail(manualReason(ch));
                    return;
                }
                if (res.optBoolean("loginError")) {
                    fail("页面显示账号或密码错误，请检查账号管家中的密码");
                    return;
                }
                if (passwordFilled) {
                    enter(State.AFTER_FILL, 6000);
                    return;
                }
                if (credential == null) {
                    fail("凭据已清理，请重新发起切换");
                    return;
                }
                // 填写前再次核对原生侧 URL
                String liveReject = rejectReason(webView.getUrl());
                if (liveReject != null) {
                    fail(liveReject);
                    return;
                }
                notifyStatus("正在填写账号密码…", true);
                JSONObject args = new JSONObject();
                try {
                    args.put("account", credential.account);
                    args.put("password", new String(credential.password));
                } catch (Throwable t) {
                    fail("准备登录表单数据失败，请重试");
                    return;
                }
                runJsStep("fill_form", args, new StepCallback() {
                    @Override
                    public void onResult(JSONObject fillRes) {
                        if (!running) return;
                        if (fillRes.optString("error", "").length() > 0) {
                            fail("页面脚本执行失败，请重试或手动完成");
                            return;
                        }
                        if (fillRes.optBoolean("filled")) {
                            passwordFilled = true;
                            if (credential != null) credential.clear();
                            enter(State.AFTER_FILL, 6000);
                        } else {
                            String reason = fillRes.optString("reason", "");
                            fail(fillFailureMessage(reason));
                        }
                    }
                });
                // 立即清理参数对象里的密码引用（JS 调用已经构造完成）
                try { args.remove("password"); } catch (Throwable ignored) {
                }
            }
        });
    }

    private String fillFailureMessage(String reason) {
        if (reason == null) reason = "";
        if ("missing_args".equals(reason)) return "凭据不完整，请重新录入账号";
        if (reason.startsWith("pwd_count_")) return "登录表单的密码输入框数量异常，已停止自动填写";
        if ("account_none".equals(reason)) return "没有找到登录账号输入框，已停止自动填写";
        if ("account_ambiguous".equals(reason)) return "匹配到多个登录账号输入框，已停止自动填写";
        if (reason.startsWith("account_")) return "没有唯一确定登录账号输入框，已停止自动填写";
        if (reason.startsWith("button_ambiguous")) return "匹配到多个登录按钮，无法确定点击哪一个，已停止自动填写";
        if (reason.startsWith("button_none")) return "没有找到登录按钮，已停止自动填写";
        if (reason.startsWith("button_")) return "没有唯一确定登录按钮，已停止自动填写";
        if ("account_not_written".equals(reason)) return "登录账号未能写入表单，请手动完成";
        if ("password_not_written".equals(reason)) return "密码未能写入表单，请手动完成";
        return "填写登录表单失败，请手动完成";
    }

    private void stepAfterFill() {
        String liveReject = rejectReason(webView.getUrl());
        if (liveReject != null) {
            fail(liveReject);
            return;
        }
        notifyStatus("正在提交登录…", true);
        runJsStep("click_login_button", null, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                if (res.optString("error", "").length() > 0) {
                    fail("页面脚本执行失败，请重试或手动完成");
                    return;
                }
                if (!res.optBoolean("clicked")) {
                    fail("登录按钮在提交前消失或无法确定，请手动完成登录");
                    return;
                }
                loginClicked = true;
                submittedUrl = currentUrl;
                loginSubmittedAt = SystemClock.uptimeMillis();
                verifyMeClicked = false;
                verifyMeClickedAt = 0;
                verifyMeClicks = 0;
                notifyStatus("正在等待登录结果…", true);
                enter(State.WAIT_RESULT, 30000);
                scheduleTick(700);
            }
        });
    }

    private void stepWaitResult() {
        runJsStep("check_result", null, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                if (res.optString("error", "").length() > 0) {
                    fail("页面脚本执行失败，请重试或手动完成");
                    return;
                }
                String rej = checkResultUrl(res);
                if (rej != null) {
                    fail(rej);
                    return;
                }
                long now = SystemClock.uptimeMillis();
                if (res.optBoolean("loginError")) {
                    fail("页面提示账号或密码错误，请检查账号管家中的密码");
                    return;
                }
                String ch = res.optString("challenge", "");
                if (!ch.isEmpty()) {
                    fail(manualReason(ch));
                    return;
                }
                if (res.optBoolean("logoutAmbiguous")) {
                    fail("页面上有多个「退出登录」入口，无法确认登录状态");
                    return;
                }
                boolean hasLogout = res.optBoolean("hasLogout");
                boolean loginEntry = res.optBoolean("loginEntry");
                if (hasLogout && loginEntry) {
                    fail("页面同时出现登录入口和「退出登录」，无法确认登录状态");
                    return;
                }
                if (hasLogout) {
                    finishSuccess("已登录 " + accountLabel);
                    return;
                }
                int pwdCount = res.optInt("pwdCount", 0);
                if (pwdCount > 0) {
                    if (now - loginSubmittedAt > 12000) {
                        fail("登录后仍停留在登录表单，可能账号密码不正确或页面需要人工验证");
                    } else {
                        scheduleTick(700);
                    }
                    return;
                }
                long sinceSubmit = now - loginSubmittedAt;
                if (sinceSubmit < 1200) {
                    scheduleTick(600);
                    return;
                }
                if (!verifyMeClicked) {
                    if (res.optBoolean("meAmbiguous")) {
                        fail("底部「我 / 我的」入口不唯一，无法核对登录状态");
                        return;
                    }
                    if (!res.optBoolean("hasMe")) {
                        if (sinceSubmit > 20000) {
                            fail("无法确认登录状态：没有找到「我 / 我的」入口或「退出登录」标记");
                        } else {
                            scheduleTick(700);
                        }
                        return;
                    }
                    verifyMeClicked = true;
                    verifyMeClickedAt = now;
                    verifyMeClicks = 1;
                    notifyStatus("正在核对登录状态…", true);
                    runJsStep("click_me", null, new StepCallback() {
                        @Override
                        public void onResult(JSONObject clickRes) {
                            if (!running) return;
                            if (!clickRes.optBoolean("clicked")) {
                                fail("点击底部「我 / 我的」失败，无法确认登录状态");
                            } else {
                                scheduleTick(700);
                            }
                        }
                    });
                    return;
                }
                long sinceMe = now - verifyMeClickedAt;
                if (sinceMe > 2500) {
                    if (loginEntry && res.optBoolean("hasMe")) {
                        fail("登录未成功：页面仍显示未登录入口");
                        return;
                    }
                    if (loginEntry && !res.optBoolean("hasMe")) {
                        fail("登录未成功：页面仍显示登录入口");
                        return;
                    }
                    // 部分站点登录后「我的」页不直接显示「退出登录」（例如藏在系统设置里），
                    // 以「登录表单已消失 + 仍在带 我/我的 入口的页面 + 不再显示请登录」确认登录成功
                    if (!loginEntry && res.optBoolean("hasMe") && pwdCount == 0) {
                        finishSuccess("已登录 " + accountLabel);
                        return;
                    }
                    if (!loginEntry && res.optBoolean("hasMe") && verifyMeClicks < 2 && sinceMe > 3000) {
                        verifyMeClicks++;
                        verifyMeClickedAt = now;
                        runJsStep("click_me", null, new StepCallback() {
                            @Override
                            public void onResult(JSONObject clickRes) {
                                if (!running) return;
                                scheduleTick(600);
                            }
                        });
                        return;
                    }
                }
                if (sinceSubmit > 22000) {
                    fail("无法确认登录状态：没有找到「退出登录」标记");
                    return;
                }
                scheduleTick(700);
            }
        });
    }

    private void stepLogoutScroll() {
        runJsStep("scroll_bottom", null, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                enter(State.LOGOUT_CLICK, 8000);
                scheduleTick(450);
            }
        });
    }

    private void stepLogoutClick() {
        notifyStatus("正在退出当前账号…", true);
        runJsStep("click_logout", null, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                if (res.optString("error", "").length() > 0) {
                    fail("页面脚本执行失败，请重试或手动完成");
                    return;
                }
                if (res.optBoolean("clicked")) {
                    clickedLogout = true;
                    logoutClickAt = SystemClock.uptimeMillis();
                    clickedConfirm = false;
                    // 注意：JS confirm 可能在 click_logout 回包前就已触发，jsConfirmAccepted 由 onJsConfirm 置位，这里不能清掉
                    enter(State.WAIT_LOGOUT_CONFIRM, 10000);
                    scheduleTick(500);
                } else {
                    String reason = res.optString("reason", "");
                    if ("ambiguous".equals(reason)) {
                        fail("页面上有多个「退出登录」入口，无法确定要点击哪一个");
                    } else {
                        fail("没有找到「退出登录」入口");
                    }
                }
            }
        });
    }

    private void stepWaitLogoutConfirm() {
        runJsStep("probe_profile", null, new StepCallback() {
            @Override
            public void onResult(JSONObject res) {
                if (!running) return;
                if (res.optString("error", "").length() > 0) {
                    fail("页面脚本执行失败，请重试或手动完成");
                    return;
                }
                String rej = checkResultUrl(res);
                if (rej != null) {
                    fail(rej);
                    return;
                }
                long now = SystemClock.uptimeMillis();
                if (res.optBoolean("logoutAmbiguous")) {
                    fail("页面上有多个「退出登录」入口，无法确定要点击哪一个");
                    return;
                }
                boolean hasLogout = res.optBoolean("hasLogout");
                boolean loginEntry = res.optBoolean("loginEntry");
                int pwdCount = res.optInt("pwdCount", 0);

                if (!hasLogout) {
                    if (pwdCount > 1) {
                        fail("页面上有多个密码输入框，已停止自动填写");
                        return;
                    }
                    if (pwdCount == 1) {
                        logoutSucceeded = true;
                        String ch = res.optString("challenge", "");
                        if (!ch.isEmpty()) {
                            fail(manualReason(ch));
                            return;
                        }
                        if (res.optBoolean("loginError")) {
                            fail("页面显示账号或密码错误，请检查账号管家中的密码");
                            return;
                        }
                        notifyStatus("已退出当前账号，正在登录 " + accountLabel + "…", true);
                        enter(State.FORM_READY, 8000);
                        return;
                    }
                    if (loginEntry || res.optBoolean("hasMe")) {
                        logoutSucceeded = true;
                        notifyStatus("已退出当前账号，正在登录 " + accountLabel + "…", true);
                        enter(State.CLICK_LOGIN_ENTRY, 12000);
                        return;
                    }
                    if (now - stateStartedAt > 8000) {
                        fail("退出失败：页面没有回到未登录状态");
                        return;
                    }
                    scheduleTick(500);
                    return;
                }

                // 仍然处于已登录状态：处理页面确认弹层
                if (jsConfirmAccepted) {
                    scheduleTick(600);
                    return;
                }
                if (!clickedConfirm) {
                    if (now - logoutClickAt < 650) {
                        scheduleTick(300);
                        return;
                    }
                    runJsStep("click_logout_confirm", null, new StepCallback() {
                        @Override
                        public void onResult(JSONObject confRes) {
                            if (!running) return;
                            if (confRes.optBoolean("clicked")) {
                                clickedConfirm = true;
                                confirmClickAt = SystemClock.uptimeMillis();
                                stateDeadline = confirmClickAt + 10000;
                                scheduleTick(700);
                            } else if ("ambiguous".equals(confRes.optString("reason", ""))) {
                                fail("退出确认弹层有多个确认按钮，无法确定要点击哪一个");
                            } else {
                                long t = SystemClock.uptimeMillis();
                                if (t - logoutClickAt > 7000) {
                                    fail("退出失败：点击「退出登录」后没有出现可确认的弹层，页面也没有回到未登录状态");
                                } else {
                                    scheduleTick(500);
                                }
                            }
                        }
                    });
                    return;
                }
                if (now - confirmClickAt > 8500) {
                    fail("退出失败：确认退出后仍处于登录状态");
                    return;
                }
                scheduleTick(600);
            }
        });
    }

    // ==================== 结果与终止 ====================

    private String checkResultUrl(JSONObject res) {
        String jsUrl = res.optString("url", "");
        if (jsUrl != null && !jsUrl.isEmpty()) {
            return rejectReason(jsUrl);
        }
        return null;
    }

    private String rejectReason(String url) {
        if (url == null || url.trim().isEmpty() || url.startsWith("about:")) {
            return "页面已离开允许的 HTTPS 网站，已停止";
        }
        String pageHost = VaultStore.hostFromWebUrl(url);
        if (!VaultStore.isHttpsUrl(url) || pageHost == null) {
            if (pageHost != null && pageHost.equals(siteHost)) {
                return "页面切换到非 HTTPS 地址，已停止自动登录";
            }
            return "页面已离开允许的 HTTPS 网站，已停止";
        }
        if (!SiteAdapters.isAllowedPage(siteHost, url)) {
            return "页面跳转到未允许的网站，已停止";
        }
        return null;
    }

    private String manualReason(String code) {
        if ("agreement_unchecked".equals(code)) return "页面要求手动勾选用户协议，请手动完成登录";
        if ("verify_input".equals(code)) return "页面需要输入验证码，请手动完成登录";
        if ("captcha_widget".equals(code) || "challenge_text".equals(code)) {
            return "页面需要完成图形或滑块验证，请手动完成登录";
        }
        return "页面需要人工验证，请手动完成登录";
    }

    private String timeoutMessageForState() {
        switch (state) {
            case INSPECT:
                return "没有找到登录表单、顶部登录入口或底部「我 / 我的」入口，页面结构可能不匹配";
            case TRY_PASSWORD_TAB:
                return "没有找到「密码登录 / 账号登录」入口，请手动完成登录";
            case CLICK_ME:
            case AFTER_CLICK_ME:
                return "进入「我 / 我的」后没有识别到登录入口或「退出登录」，页面结构可能不匹配";
            case CLICK_LOGIN_ENTRY:
                return "点击登录入口后页面没有打开登录表单";
            case WAIT_LOGIN_FORM:
                return "没有找到密码登录表单，请手动完成登录";
            case FORM_READY:
                return "确认登录表单超时，请手动完成登录";
            case AFTER_FILL:
                return "提交登录超时，请手动完成登录";
            case WAIT_RESULT:
                return "等待登录结果超时，请检查网络或在页面上手动确认";
            case LOGOUT_SCROLL:
            case LOGOUT_CLICK:
            case WAIT_LOGOUT_CONFIRM:
                return "退出超时：页面没有回到未登录状态";
            case WAIT_ACCOUNT_NAV:
                return "进入设置 / 账号页后查找退出登录超时，请手动完成";
            default:
                return "操作超时，已停止";
        }
    }

    private void notifyStatus(String msg, boolean isRunning) {
        if (listener != null) listener.onLoginStatusChanged(msg, isRunning);
    }

    private void fail(String reason) {
        if (!running) return;
        String msg;
        if (logoutSucceeded) {
            msg = "已退出当前账号，但自动登录未完成：" + reason;
        } else {
            msg = "账号切换已停止：" + reason;
        }
        finish(false, msg);
    }

    private void finishSuccess(String msg) {
        finish(true, msg);
    }

    private void finish(boolean success, String msg) {
        running = false;
        inFlight = false;
        actionSeq++;
        mainHandler.removeCallbacks(tickRunnable);
        if (credential != null) {
            credential.clear();
            credential = null;
        }
        scriptInjected = false;
        if (listener != null) {
            listener.onLoginStatusChanged(msg, false);
            listener.onLoginFinished(success, msg);
        }
    }

    // ==================== JS 单步调用 ====================

    private static JSONObject errorResult(String code) {
        JSONObject o = new JSONObject();
        try {
            o.put("done", true);
            o.put("error", code);
        } catch (Throwable ignored) {
        }
        return o;
    }

    private void runJsStep(final String action, JSONObject args, final StepCallback cb) {
        if (!running || inFlight) return;
        inFlight = true;
        final long seq = ++actionSeq;
        final long gen = navGeneration;
        final String key = VaultCrypto.randomRequestKey();
        String argsJson;
        try {
            argsJson = args == null ? "{}" : args.toString();
        } catch (Throwable t) {
            inFlight = false;
            cb.onResult(errorResult("args_error"));
            return;
        }
        String call = "(function(){try{window.__wigLH.exec("
                + JSONObject.quote(action) + "," + argsJson + "," + JSONObject.quote(key)
                + ");}catch(e){window[" + JSONObject.quote(key) + "]={done:true,error:'script_error'};}})()";
        try {
            webView.evaluateJavascript(call, null);
        } catch (Throwable t) {
            inFlight = false;
            cb.onResult(errorResult("script_call_failed"));
            return;
        }
        final long started = SystemClock.uptimeMillis();
        final Runnable[] pollRef = new Runnable[1];
        pollRef[0] = new Runnable() {
            @Override
            public void run() {
                if (!running || seq != actionSeq) return;
                if (gen != navGeneration) {
                    inFlight = false;
                    onActionInterruptedByNavigation(action, cb);
                    return;
                }
                if (SystemClock.uptimeMillis() - started > JS_STEP_TIMEOUT_MS) {
                    inFlight = false;
                    cb.onResult(errorResult("script_timeout"));
                    return;
                }
                try {
                    webView.evaluateJavascript("(window[" + JSONObject.quote(key) + "]||null)",
                            new ValueCallback<String>() {
                                @Override
                                public void onReceiveValue(String raw) {
                                    if (!running || seq != actionSeq) return;
                                    if (gen != navGeneration) {
                                        inFlight = false;
                                        onActionInterruptedByNavigation(action, cb);
                                        return;
                                    }
                                    if (raw == null || raw.trim().isEmpty() || "null".equals(raw.trim())) {
                                        mainHandler.postDelayed(pollRef[0], 110);
                                        return;
                                    }
                                    JSONObject res;
                                    try {
                                        res = new JSONObject(raw);
                                    } catch (Throwable t) {
                                        res = errorResult("script_bad_result");
                                    }
                                    try {
                                        webView.evaluateJavascript("try{delete window[" + JSONObject.quote(key) + "]}catch(e){}", null);
                                    } catch (Throwable ignored) {
                                    }
                                    inFlight = false;
                                    cb.onResult(res);
                                }
                            });
                } catch (Throwable t) {
                    inFlight = false;
                    cb.onResult(errorResult("script_call_failed"));
                }
            }
        };
        mainHandler.postDelayed(pollRef[0], 110);
    }

    /**
     * 点击类动作常常会立刻触发页面跳转：页面已在导航，回包被丢弃。
     * 对 click_* 动作按“已点击并跳转”交付给状态机，避免停在上一个状态重复点击。
     */
    private void onActionInterruptedByNavigation(String action, StepCallback cb) {
        if (action != null && action.startsWith("click_")) {
            JSONObject r = new JSONObject();
            try {
                r.put("clicked", true);
                r.put("navigated", true);
            } catch (Throwable ignored) {
            }
            cb.onResult(r);
        } else {
            scheduleTick(200);
        }
    }
}