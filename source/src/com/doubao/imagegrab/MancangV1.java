package com.doubao.imagegrab;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * 漫藏 V1 单话导入协议（v1.7.0）。
 * 通过显式 Intent 把软件内的单话 ZIP 以 content:// Uri 提供给漫藏，用户在漫藏内确认后回传实际导入张数。
 * 协议要求：不设置 Intent.data 与 Intent.type，只通过 ClipData 传递一个可读 Uri，并附带读权限标志。
 */
final class MancangV1 {

    static final String PACKAGE = "com.mancang.shelf";
    static final String DEBUG_PACKAGE = "com.mancang.shelf.debug";
    static final String RECEIVER = "com.mancang.shelf.ExternalImportActivity";
    static final String ACTION = "com.mancang.shelf.action.IMPORT_CHAPTER_V1";

    private static final String PREFIX = "com.mancang.shelf.extra.";
    static final String EXTRA_REQUEST_ID = PREFIX + "REQUEST_ID";
    static final String EXTRA_BOOK_TITLE = PREFIX + "BOOK_TITLE";
    static final String EXTRA_CHAPTER_TITLE = PREFIX + "CHAPTER_TITLE";
    static final String EXTRA_STATUS = PREFIX + "STATUS";
    static final String EXTRA_IMAGE_COUNT = PREFIX + "IMAGE_COUNT";

    private static final Set<String> FAILURE_STATUSES = new HashSet<String>(Arrays.asList(
            "duplicate", "invalid_input", "permission_denied",
            "insufficient_space", "busy", "failed"
    ));

    private MancangV1() {
    }

    /** 构造发给漫藏 V1 的请求 Intent；book / chapter 为空时不附带。 */
    static Intent request(String targetPackage, Uri uri, String requestId,
                          String bookTitle, String chapterTitle) {
        if (targetPackage == null || targetPackage.trim().isEmpty()) {
            throw new IllegalArgumentException("target package is empty");
        }
        if (uri == null || !"content".equals(uri.getScheme())
                || uri.getAuthority() == null || uri.getAuthority().isEmpty()) {
            throw new IllegalArgumentException("需要可读的 content:// 文件");
        }
        if (requestId == null || !requestId.matches("[A-Za-z0-9_-]{1,64}")) {
            throw new IllegalArgumentException("无效的请求编号");
        }
        ClipData files = ClipData.newRawUri("chapter", uri);
        // 显式 Action 构造，data 与 type 均保持为空（V1 协议硬性要求）。
        Intent intent = new Intent(ACTION);
        intent.setClassName(targetPackage, RECEIVER);
        intent.setClipData(files);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.putExtra(EXTRA_REQUEST_ID, requestId);
        if (bookTitle != null && !bookTitle.trim().isEmpty()) {
            intent.putExtra(EXTRA_BOOK_TITLE, bookTitle.trim());
        }
        if (chapterTitle != null && !chapterTitle.trim().isEmpty()) {
            intent.putExtra(EXTRA_CHAPTER_TITLE, chapterTitle.trim());
        }
        return intent;
    }

    static final class Reply {
        final String status;
        final int imageCount;

        Reply(String status, int imageCount) {
            this.status = status;
            this.imageCount = imageCount;
        }
    }

    /**
     * 校验并读取漫藏回执；数据为空、请求编号不匹配、状态与结果码不符时返回 null（结果未确认）。
     */
    static Reply readReply(int resultCode, Intent data, String expectedId) {
        if (data == null || expectedId == null) return null;
        String replyId = data.getStringExtra(EXTRA_REQUEST_ID);
        if (!expectedId.equals(replyId)) return null;
        String status = data.getStringExtra(EXTRA_STATUS);
        if (status == null) return null;
        int count = data.getIntExtra(EXTRA_IMAGE_COUNT, -1);
        boolean valid;
        if (resultCode == Activity.RESULT_OK) {
            valid = "imported".equals(status) && count > 0;
        } else if (resultCode == Activity.RESULT_CANCELED) {
            valid = "cancelled".equals(status) && count == 0;
        } else if (resultCode == Activity.RESULT_FIRST_USER) {
            valid = count == 0 && FAILURE_STATUSES.contains(status);
        } else {
            valid = false;
        }
        return valid ? new Reply(status, count) : null;
    }
}