package com.doubao.imagegrab;

import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;

/**
 * 漫藏一键定位导入接口 V3（v1.13.0 新增）。
 *
 * 对应《漫藏一键定位导入接口 V3 对接说明》：一次把 1～200 个 ZIP / CBZ 发送到同一本已有作品，
 * 漫藏按压缩包文件名里的话号找空位插入，不新建作品、不覆盖已有章节、不顺延已有章节序号。
 * 目标作品采用 v3.51（versionCode 13）新增的总选书模式：只发送 Boolean SELECT_BOOK=true，
 * 不发送 BOOK_TITLE，由用户在漫藏「选择一键定位导入的作品」页点选已有作品后进入预览确认。
 * 协议要求：Intent.data 与 Intent.type 为空，文件只放 ClipData，不添加 FLAG_ACTIVITY_NEW_TASK；
 * V3 不接受 CHAPTER_TITLES / CHAPTER_NUMBERS。
 */
final class MancangV3 {

    static final String PACKAGE = "com.mancang.shelf";
    static final String DEBUG_PACKAGE = "com.mancang.shelf.debug";
    static final String RECEIVER = "com.mancang.shelf.ExternalOneClickImportActivity";
    static final String ACTION = "com.mancang.shelf.action.ONE_CLICK_IMPORT_V3";
    static final int MAX_ARCHIVES = 200;
    /** 漫藏 V3 支持 SELECT_BOOK 总选书模式的最低 versionCode（v3.51 = 13）。 */
    static final int MIN_SELECT_BOOK_VERSION = 13;

    private static final String PREFIX = "com.mancang.shelf.extra.";
    static final String EXTRA_SELECT_BOOK = PREFIX + "SELECT_BOOK";
    static final String EXTRA_REQUEST_ID = PREFIX + "REQUEST_ID";
    static final String EXTRA_STATUS = PREFIX + "STATUS";
    static final String EXTRA_CHAPTER_COUNT = PREFIX + "CHAPTER_COUNT";
    static final String EXTRA_IMAGE_COUNT = PREFIX + "IMAGE_COUNT";
    static final String EXTRA_SKIPPED_CHAPTERS = PREFIX + "SKIPPED_CHAPTERS";
    static final String EXTRA_MESSAGE = PREFIX + "MESSAGE";

    private MancangV3() {
    }

    static final class InstalledTarget {
        final String packageName;
        final boolean installed;
        final boolean v3Resolvable;
        final int versionCode;
        final String versionName;

        InstalledTarget(String packageName, boolean installed, boolean v3Resolvable, int versionCode, String versionName) {
            this.packageName = packageName;
            this.installed = installed;
            this.v3Resolvable = v3Resolvable;
            this.versionCode = versionCode;
            this.versionName = versionName == null ? "" : versionName;
        }

        boolean supportsSelectBook() {
            return installed && v3Resolvable && versionCode >= MIN_SELECT_BOOK_VERSION;
        }

        String label() {
            if (!installed) return "未安装";
            String v = versionName.isEmpty() ? ("versionCode " + versionCode) : versionName;
            return v + (v3Resolvable ? "" : "（未找到 V3 入口）");
        }
    }

    /** 分别探测正式版与调试版：已安装、V3 入口可解析、versionCode 是否达到 V3 总选书门槛。 */
    static final class TargetProbe {
        final InstalledTarget production;
        final InstalledTarget debug;

        TargetProbe(InstalledTarget production, InstalledTarget debug) {
            this.production = production;
            this.debug = debug;
        }

        boolean hasSelectBookTarget() {
            return production.supportsSelectBook() || debug.supportsSelectBook();
        }

        /** 正式版优先；正式版不支持而只有调试版支持时，明确使用调试版包名。 */
        String selectBookTargetPackage() {
            if (production.supportsSelectBook()) return PACKAGE;
            if (debug.supportsSelectBook()) return DEBUG_PACKAGE;
            return null;
        }

        boolean usingDebugForSelectBook() {
            return !production.supportsSelectBook() && debug.supportsSelectBook();
        }
    }

    private static InstalledTarget inspectTarget(PackageManager pm, String pkg) {
        boolean installed = false;
        int versionCode = 0;
        String versionName = "";
        boolean v3 = false;
        try {
            PackageInfo pi = pm.getPackageInfo(pkg, 0);
            installed = true;
            versionCode = Build.VERSION.SDK_INT >= 28 ? (int) pi.getLongVersionCode() : pi.versionCode;
            versionName = pi.versionName == null ? "" : pi.versionName;
        } catch (Throwable ignored) {
        }
        if (installed) {
            try {
                ComponentName cn = new ComponentName(pkg, RECEIVER);
                ActivityInfo ai = pm.getActivityInfo(cn, 0);
                boolean exported = ai != null && ai.exported;
                Intent probeIntent = new Intent(ACTION).setClassName(pkg, RECEIVER);
                boolean resolvable = pm.resolveActivity(probeIntent, 0) != null;
                v3 = exported && resolvable;
            } catch (Throwable ignored) {
                v3 = false;
            }
        }
        return new InstalledTarget(pkg, installed, v3, versionCode, versionName);
    }

    static TargetProbe probe(Context context) {
        PackageManager pm = context.getPackageManager();
        return new TargetProbe(inspectTarget(pm, PACKAGE), inspectTarget(pm, DEBUG_PACKAGE));
    }

    /**
     * 构造 V3 一键定位导入请求 Intent（总选书模式）。
     *
     * @param targetPackage 漫藏正式版或调试版包名
     * @param uris          1～200 个可读 content:// Uri；顺序即 ClipData 顺序
     * @param requestId     1～64 位 [A-Za-z0-9_-]，用于把回执与请求对应
     */
    static Intent request(String targetPackage, Uri[] uris, String requestId) {
        if (targetPackage == null || targetPackage.trim().isEmpty()) {
            throw new IllegalArgumentException("target package is empty");
        }
        if (uris == null || uris.length == 0 || uris.length > MAX_ARCHIVES) {
            throw new IllegalArgumentException("压缩包数量需为 1～200 个");
        }
        if (requestId == null || !requestId.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("无效的请求编号");
        }
        ClipData files = null;
        for (int i = 0; i < uris.length; i++) {
            Uri uri = uris[i];
            if (uri == null || !"content".equals(uri.getScheme())
                    || uri.getAuthority() == null || uri.getAuthority().isEmpty()) {
                throw new IllegalArgumentException("需要可读的 content:// 压缩包");
            }
            if (uri.getAuthority().startsWith(PACKAGE)) {
                throw new IllegalArgumentException("不能使用漫藏私有文件地址");
            }
            if (files == null) {
                files = ClipData.newRawUri("mancang-v3-archives", uri);
            } else {
                files.addItem(new ClipData.Item(uri));
            }
        }
        Intent intent = new Intent(ACTION);
        intent.setClassName(targetPackage, RECEIVER);
        intent.setClipData(files);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        // 总选书模式：只发 SELECT_BOOK=true，不带 BOOK_TITLE（漫藏 3.51+ 直接进入已有作品选择页）。
        intent.putExtra(EXTRA_SELECT_BOOK, true);
        intent.putExtra(EXTRA_REQUEST_ID, requestId);
        // 不设置 Intent.data 与 Intent.type；不发 CHAPTER_TITLES / CHAPTER_NUMBERS（V3 不接受）。
        return intent;
    }

    /** V3 回执字段、结果码与校验规则与 V2 完全一致，复用 V2 的严格解析。 */
    static MancangV2.Reply readReply(int resultCode, Intent data, String expectedId) {
        return MancangV2.readReply(resultCode, data, expectedId);
    }
}