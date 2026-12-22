package com.doubao.imagegrab;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 漫藏批量追加章节接口 V2（v1.9.0 新增）。
 * 适用于漫藏 v3.2.0+：一次把 1～200 个 ZIP / CBZ 追加到同一本已有作品末尾，并返回汇总回执。
 * 协议要求：Intent.data 与 Intent.type 必须为空；所有文件只放在 ClipData；不添加 FLAG_ACTIVITY_NEW_TASK；
 * BOOK_TITLE 必填且不会用于新建作品；CHAPTER_TITLES 若提供必须与文件数量一致。
 */
final class MancangV2 {

    static final String PACKAGE = "com.mancang.shelf";
    static final String DEBUG_PACKAGE = "com.mancang.shelf.debug";
    static final String RECEIVER = "com.mancang.shelf.ExternalBatchAppendActivity";
    static final String ACTION = "com.mancang.shelf.action.APPEND_CHAPTERS_V2";
    static final int MAX_ARCHIVES = 200;
    static final int MAX_TITLE_CHARS = 200;

    private static final String PREFIX = "com.mancang.shelf.extra.";
    static final String EXTRA_BOOK_TITLE = PREFIX + "BOOK_TITLE";
    static final String EXTRA_CHAPTER_TITLES = PREFIX + "CHAPTER_TITLES";
    static final String EXTRA_REQUEST_ID = PREFIX + "REQUEST_ID";
    static final String EXTRA_STATUS = PREFIX + "STATUS";
    static final String EXTRA_CHAPTER_COUNT = PREFIX + "CHAPTER_COUNT";
    static final String EXTRA_IMAGE_COUNT = PREFIX + "IMAGE_COUNT";
    static final String EXTRA_SKIPPED_CHAPTERS = PREFIX + "SKIPPED_CHAPTERS";
    static final String EXTRA_MESSAGE = PREFIX + "MESSAGE";

    private static final Set<String> FAILURE_STATUSES = new HashSet<String>(Arrays.asList(
            "invalid_input", "busy", "permission_denied", "insufficient_space", "failed"
    ));

    private MancangV2() {
    }

    /** 去掉控制字符（不裁剪、不截断）。 */
    static String stripControl(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isISOControl(c)) sb.append(c);
        }
        return sb.toString();
    }

    /** 去掉控制字符并去首尾空白；空内容返回 null，超过 200 字符截断。 */
    static String cleanText(String text) {
        String s = stripControl(text).trim();
        if (s.isEmpty()) return null;
        if (s.length() > MAX_TITLE_CHARS) s = s.substring(0, MAX_TITLE_CHARS).trim();
        return s.isEmpty() ? null : s;
    }

    /**
     * 构造 V2 批量追加请求 Intent。
     *
     * @param bookTitle 必填：目标已有作品的标题 / 搜索词
     * @param uris 1～200 个可读 content:// Uri（顺序即预览初始顺序）
     * @param chapterTitles 可选；提供时必须与 uris 等长，null 或空白表示使用包内默认话名
     */
    static Intent request(String targetPackage, String bookTitle, Uri[] uris,
                          String[] chapterTitles, String requestId) {
        if (targetPackage == null || targetPackage.trim().isEmpty()) {
            throw new IllegalArgumentException("target package is empty");
        }
        String book = cleanText(bookTitle);
        if (book == null) {
            throw new IllegalArgumentException("请输入目标漫画书名");
        }
        if (uris == null || uris.length == 0 || uris.length > MAX_ARCHIVES) {
            throw new IllegalArgumentException("压缩包数量需为 1～200 个");
        }
        if (chapterTitles != null && chapterTitles.length != uris.length) {
            throw new IllegalArgumentException("章节标题数量必须与压缩包数量一致");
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
                files = ClipData.newRawUri("mancang-v2-archives", uri);
            } else {
                files.addItem(new ClipData.Item(uri));
            }
        }
        Intent intent = new Intent(ACTION);
        intent.setClassName(targetPackage, RECEIVER);
        intent.setClipData(files);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.putExtra(EXTRA_BOOK_TITLE, book);
        intent.putExtra(EXTRA_REQUEST_ID, requestId);
        if (chapterTitles != null) {
            String[] titles = new String[chapterTitles.length];
            for (int i = 0; i < chapterTitles.length; i++) {
                titles[i] = cleanText(chapterTitles[i]);
            }
            intent.putExtra(EXTRA_CHAPTER_TITLES, titles);
        }
        // 不设置 Intent.data 与 Intent.type（V2 协议硬性要求，文件只放 ClipData）。
        return intent;
    }

    static final class Reply {
        final String status;
        final int chapterCount;
        final int imageCount;
        final int skippedChapters;
        final String message;

        Reply(String status, int chapterCount, int imageCount, int skippedChapters, String message) {
            this.status = status;
            this.chapterCount = chapterCount;
            this.imageCount = imageCount;
            this.skippedChapters = skippedChapters;
            this.message = message;
        }
    }

    /**
     * 校验并读取 V2 回执；数据为空、请求编号不匹配、状态与结果码 / 计数字段不符时返回 null（结果未确认）。
     */
    static Reply readReply(int resultCode, Intent data, String expectedId) {
        if (data == null || expectedId == null) return null;
        String replyId = data.getStringExtra(EXTRA_REQUEST_ID);
        if (!expectedId.equals(replyId)) return null;
        String status = data.getStringExtra(EXTRA_STATUS);
        if (status == null) return null;
        int chapters = data.getIntExtra(EXTRA_CHAPTER_COUNT, -1);
        int images = data.getIntExtra(EXTRA_IMAGE_COUNT, -1);
        int skipped = data.getIntExtra(EXTRA_SKIPPED_CHAPTERS, -1);
        String message = data.getStringExtra(EXTRA_MESSAGE);
        boolean valid;
        if (resultCode == Activity.RESULT_OK) {
            valid = "imported".equals(status) && chapters >= 1 && images >= 0 && skipped >= 0;
        } else if (resultCode == Activity.RESULT_CANCELED) {
            valid = "cancelled".equals(status) && chapters == 0 && images == 0 && skipped == 0;
        } else if (resultCode == Activity.RESULT_FIRST_USER) {
            if ("duplicate".equals(status)) {
                valid = chapters == 0 && images == 0 && skipped >= 1;
            } else if (FAILURE_STATUSES.contains(status)) {
                valid = chapters == 0 && images == 0 && skipped == 0;
            } else {
                valid = false;
            }
        } else {
            valid = false;
        }
        return valid ? new Reply(status, chapters, images, skipped, message) : null;
    }
}