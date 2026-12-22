package com.doubao.imagegrab;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * 应用更新管理（从 MainActivity 独立出来）。
 * 检查更新：4 条线路并发取版本号最高的一份；
 * 下载更新：DownloadManager + 失败换线；
 * 安装前校验（v1.2.0 新增）：APK 的 SHA-256（update.json 的 apkSha256 字段）、包名、版本号、
 * 签名证书指纹必须与本应用一致，任一项不符直接删除更新包并停止安装。
 */
public class UpdateManager {

    public static class UpdateInfo {
        public int versionCode;
        public String versionName = "";
        public List<String> apkUrls = new ArrayList<>();
        public String notes = "";
        public String apkSha256 = "";
    }

    public interface Listener {
        void onChecking(boolean manual);

        void onCheckFinished(boolean manual);

        void onUpdateFound(UpdateInfo info);

        void onUpToDate(String currentVersionName);

        void onCheckFailed();

        void onMessage(String message);
    }

    // 清单地址用 jsDelivr 的 @latest（解析到最新 Release 标签）而不是 @main：
    // @main 在各 CDN 节点的缓存要很久才刷新；@latest 指向不可变的标签快照，新发 Release 后很快能取到新清单。
    private static final String[] UPDATE_URLS = new String[]{
            "https://gcore.jsdelivr.net/gh/qyl123665408/web-image-grab@latest/update.json",
            "https://fastly.jsdelivr.net/gh/qyl123665408/web-image-grab@latest/update.json",
            "https://cdn.jsdelivr.net/gh/qyl123665408/web-image-grab@latest/update.json",
            "https://raw.githubusercontent.com/qyl123665408/web-image-grab/main/update.json"
    };
    private static final String UPDATE_APK_NAME = "update.apk";

    private final Activity act;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String ua;
    private Listener listener;

    private long currentVersionCode = 1;
    private String currentVersionName = "1.0";
    private boolean checkingUpdate = false;
    private long updateDownloadId = -1;
    private File pendingApk = null;
    private List<String> pendingApkUrls = new ArrayList<>();
    private int pendingApkUrlIndex = 0;
    private String pendingSha256 = "";

    public UpdateManager(Activity act, String ua) {
        this.act = act;
        this.ua = ua == null ? "" : ua;
        readVersion();
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public long getCurrentVersionCode() {
        return currentVersionCode;
    }

    public String getCurrentVersionName() {
        return currentVersionName;
    }

    private void readVersion() {
        try {
            PackageManager pm = act.getPackageManager();
            PackageInfo pi = pm.getPackageInfo(act.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) {
                currentVersionCode = pi.getLongVersionCode();
            } else {
                currentVersionCode = pi.versionCode;
            }
            currentVersionName = pi.versionName == null ? "1.0" : pi.versionName;
        } catch (Exception ignored) {
        }
    }

    private void postMessage(final String msg) {
        main.post(new Runnable() {
            @Override
            public void run() {
                if (listener != null) listener.onMessage(msg);
            }
        });
    }

    // ==================== 检查更新 ====================

    private String httpGetString(String urlStr, int timeoutMs) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(urlStr).openConnection();
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", ua);
            c.setRequestProperty("Accept", "application/json, text/plain, */*");
            if (c.getResponseCode() / 100 != 2) return null;
            try (InputStream in = c.getInputStream(); ByteArrayOutputStream bo = new ByteArrayOutputStream()) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bo.write(buf, 0, n);
                    if (bo.size() > 256 * 1024) break;
                }
                return new String(bo.toByteArray(), "UTF-8");
            }
        } catch (Throwable t) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    private UpdateInfo parseUpdate(String body) {
        if (body == null) return null;
        try {
            JSONObject o = new JSONObject(body);
            UpdateInfo info = new UpdateInfo();
            info.versionCode = o.optInt("versionCode", 0);
            info.versionName = o.optString("versionName", "");
            info.notes = o.optString("notes", "");
            info.apkSha256 = o.optString("apkSha256", o.optString("sha256", ""));
            JSONArray arr = o.optJSONArray("apkUrls");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String s = arr.optString(i, "");
                    if (!s.isEmpty()) info.apkUrls.add(s);
                }
            }
            if (info.apkUrls.isEmpty()) {
                String a = o.optString("apkUrl", "");
                if (!a.isEmpty()) info.apkUrls.add(a);
                String b = o.optString("apkUrlFallback", "");
                if (!b.isEmpty()) info.apkUrls.add(b);
            }
            if (info.versionCode > 0 && !info.versionName.isEmpty() && !info.apkUrls.isEmpty()) {
                return info;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * 同时请求所有更新源并取版本号最高的一份（jsDelivr 各节点缓存刷新时间不一致，
     * 只取第一条线路可能拿到旧清单导致漏掉新版）。
     */
    private UpdateInfo fetchLatest() {
        final int n = UPDATE_URLS.length;
        final UpdateInfo[] results = new UpdateInfo[n];
        final CountDownLatch latch = new CountDownLatch(n);
        final long[] firstHitAt = new long[]{0L};
        for (int i = 0; i < n; i++) {
            final int idx = i;
            final String u = UPDATE_URLS[i];
            Thread th = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        UpdateInfo info = parseUpdate(httpGetString(u + "?t=" + System.currentTimeMillis(), 7000));
                        results[idx] = info;
                        if (info != null) {
                            synchronized (firstHitAt) {
                                if (firstHitAt[0] == 0L) firstHitAt[0] = System.currentTimeMillis();
                            }
                        }
                    } catch (Throwable ignored) {
                    } finally {
                        latch.countDown();
                    }
                }
            }, "update-fetch-" + i);
            th.setDaemon(true);
            th.start();
        }
        long start = System.currentTimeMillis();
        try {
            while (latch.getCount() > 0 && System.currentTimeMillis() - start < 9000) {
                if (latch.await(200, TimeUnit.MILLISECONDS)) break;
                long hit = firstHitAt[0];
                if (hit != 0L && System.currentTimeMillis() - hit > 3000) break;
            }
        } catch (InterruptedException ignored) {
        }
        UpdateInfo best = null;
        for (UpdateInfo info : results) {
            if (info != null && (best == null || info.versionCode > best.versionCode)) best = info;
        }
        return best;
    }

    public void checkForUpdate(final boolean manual) {
        if (checkingUpdate) return;
        checkingUpdate = true;
        main.post(new Runnable() {
            @Override
            public void run() {
                if (listener != null) listener.onChecking(manual);
            }
        });
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                final UpdateInfo info = fetchLatest();
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        checkingUpdate = false;
                        if (listener != null) listener.onCheckFinished(manual);
                        if (info == null) {
                            if (manual && listener != null) listener.onCheckFailed();
                            return;
                        }
                        if (info.versionCode > currentVersionCode) {
                            if (listener != null) listener.onUpdateFound(info);
                        } else if (manual && listener != null) {
                            listener.onUpToDate(currentVersionName);
                        }
                    }
                });
            }
        }, "update-check");
        t.start();
    }

    // ==================== 下载更新包 ====================

    public void startUpdateDownload(final UpdateInfo info) {
        try {
            DownloadManager dm = (DownloadManager) act.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) {
                postMessage("系统下载服务不可用");
                return;
            }
            File dir = act.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir != null) {
                File old = new File(dir, UPDATE_APK_NAME);
                if (old.exists()) //noinspection ResultOfMethodCallIgnored
                    old.delete();
            }
            pendingApkUrls = new ArrayList<>(info.apkUrls);
            pendingApkUrlIndex = 0;
            pendingSha256 = info.apkSha256 == null ? "" : info.apkSha256.trim().toLowerCase(Locale.ROOT);
            enqueueUpdate(pendingApkUrls.get(0));
        } catch (Exception e) {
            postMessage("启动更新失败");
        }
    }

    private void enqueueUpdate(String url) {
        try {
            DownloadManager dm = (DownloadManager) act.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) return;
            DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
            if (!ua.isEmpty()) req.addRequestHeader("User-Agent", ua);
            req.setTitle("网页抓图更新包");
            req.setDescription("正在下载新版本");
            req.setMimeType("application/vnd.android.package-archive");
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            req.setDestinationInExternalFilesDir(act, Environment.DIRECTORY_DOWNLOADS, UPDATE_APK_NAME);
            updateDownloadId = dm.enqueue(req);
            postMessage("开始下载更新包…");
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    pollUpdateDownload();
                }
            }, 1000);
        } catch (Exception e) {
            postMessage("开始下载更新失败");
        }
    }

    private void pollUpdateDownload() {
        if (updateDownloadId < 0) return;
        try {
            DownloadManager dm = (DownloadManager) act.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) return;
            DownloadManager.Query q = new DownloadManager.Query();
            q.setFilterById(updateDownloadId);
            android.database.Cursor c = dm.query(q);
            if (c == null) return;
            try {
                if (c.moveToFirst()) {
                    int statusIdx = c.getColumnIndex(DownloadManager.COLUMN_STATUS);
                    int status = statusIdx >= 0 ? c.getInt(statusIdx) : -1;
                    if (status == DownloadManager.STATUS_SUCCESSFUL) {
                        File dir = act.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                        File apk = dir == null ? null : new File(dir, UPDATE_APK_NAME);
                        if (apk != null && apk.exists() && apk.length() > 0) {
                            verifyAndInstall(apk);
                        } else {
                            onUpdateDownloadFailed("更新包下载异常");
                        }
                        return;
                    } else if (status == DownloadManager.STATUS_FAILED) {
                        onUpdateDownloadFailed("更新包下载失败");
                        return;
                    }
                }
            } finally {
                c.close();
            }
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    pollUpdateDownload();
                }
            }, 800);
        } catch (Exception ignored) {
        }
    }

    private void onUpdateDownloadFailed(String reason) {
        if (pendingApkUrlIndex + 1 < pendingApkUrls.size()) {
            pendingApkUrlIndex++;
            enqueueUpdate(pendingApkUrls.get(pendingApkUrlIndex));
            return;
        }
        postMessage(reason + "，请稍后重试");
    }

    // ==================== 安装前校验 ====================

    private void verifyAndInstall(final File apk) {
        final String expectedSha = pendingSha256;
        new Thread(new Runnable() {
            @Override
            public void run() {
                // 1) 摘要校验（update.json 提供 apkSha256 时）
                if (expectedSha != null && !expectedSha.isEmpty()) {
                    String actual = Util.sha256Hex(apk);
                    if (!actual.equalsIgnoreCase(expectedSha)) {
                        onVerifyFailed(apk, "更新包摘要校验失败");
                        return;
                    }
                }
                // 2) 包名、版本号、签名证书校验
                String err = verifyPackage(apk);
                if (err != null) {
                    onVerifyFailed(apk, err);
                    return;
                }
                pendingApk = apk;
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        installApk(apk);
                    }
                });
            }
        }, "update-verify").start();
    }

    private void onVerifyFailed(final File apk, final String reason) {
        //noinspection ResultOfMethodCallIgnored
        if (apk.exists()) apk.delete();
        main.post(new Runnable() {
            @Override
            public void run() {
                onUpdateDownloadFailed(reason);
            }
        });
    }

    /** 校验通过返回 null，否则返回失败原因。 */
    private String verifyPackage(File apk) {
        try {
            PackageManager pm = act.getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            PackageInfo archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(), flags);
            if (archive == null) return "更新包解析失败";
            if (!act.getPackageName().equals(archive.packageName)) return "更新包包名不匹配";
            long vc = Build.VERSION.SDK_INT >= 28 ? archive.getLongVersionCode() : archive.versionCode;
            if (vc <= currentVersionCode) return "更新包版本号异常";
            List<String> archiveCerts = certDigests(archive);
            PackageInfo self = pm.getPackageInfo(act.getPackageName(), flags);
            List<String> selfCerts = certDigests(self);
            if (archiveCerts.isEmpty() || selfCerts.isEmpty()) return "无法读取签名证书";
            for (String a : archiveCerts) {
                for (String s : selfCerts) {
                    if (a.equalsIgnoreCase(s)) return null;
                }
            }
            return "更新包签名校验失败（证书不一致）";
        } catch (Throwable t) {
            return "更新包校验异常";
        }
    }

    @SuppressWarnings("deprecation")
    private static List<String> certDigests(PackageInfo pi) {
        List<String> out = new ArrayList<>();
        Signature[] sigs = null;
        if (Build.VERSION.SDK_INT >= 28) {
            SigningInfo si = pi.signingInfo;
            if (si != null) {
                sigs = si.hasMultipleSigners() ? si.getApkContentsSigners() : si.getSigningCertificateHistory();
            }
        } else {
            sigs = pi.signatures;
        }
        if (sigs == null) return out;
        for (Signature s : sigs) {
            if (s == null) continue;
            try {
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                byte[] d = md.digest(s.toByteArray());
                StringBuilder sb = new StringBuilder(d.length * 2);
                for (byte b : d) sb.append(String.format(Locale.US, "%02x", b & 0xff));
                out.add(sb.toString());
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    private void installApk(File apk) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !act.getPackageManager().canRequestPackageInstalls()) {
                pendingApk = apk;
                postMessage("请允许“网页抓图”安装应用，返回后会自动继续");
                Intent it = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + act.getPackageName()));
                act.startActivity(it);
                return;
            }
            pendingApk = null;
            Uri uri = Uri.parse("content://com.doubao.imagegrab.files/" + apk.getName());
            Intent install = new Intent(Intent.ACTION_VIEW);
            install.setDataAndType(uri, "application/vnd.android.package-archive");
            install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(install);
        } catch (Exception e) {
            postMessage("无法启动安装界面，更新包位于：" + apk.getAbsolutePath());
        }
    }

    /** 从「允许安装未知应用」设置页返回后调用：权限已给就继续安装。 */
    public void resumePendingInstall() {
        if (pendingApk == null) return;
        boolean canInstall = Build.VERSION.SDK_INT < 26 || act.getPackageManager().canRequestPackageInstalls();
        if (canInstall) {
            File f = pendingApk;
            pendingApk = null;
            installApk(f);
        }
    }
}