package com.doubao.imagegrab;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 把输入流原样写入相册（Pictures/WebImageCatcher）。
 * - Android 10+ 走 MediaStore（IS_PENDING 流程），失败时删除未完成的临时记录；
 * - Android 8/9 写公共目录文件后发媒体扫描广播，失败时删除残留文件；
 * - 写入前和写入中都检查剩余空间，不足时抛 StorageFullException。
 */
public final class ImageSaver {

    public interface Progress {
        void onProgress(long done, long totalHint);
    }

    public static class StorageFullException extends IOException {
        public StorageFullException(String msg) {
            super(msg);
        }
    }

    private static final long MIN_FREE_BYTES = 8L * 1024 * 1024;
    private static final String ALBUM = "WebImageCatcher";

    private ImageSaver() {
    }

    private static long freeBytes() {
        try {
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
            StatFs fs = new StatFs(dir.getAbsolutePath());
            return fs.getAvailableBytes();
        } catch (Throwable t) {
            return Long.MAX_VALUE;
        }
    }

    public static long saveStream(Context ctx, InputStream in, String name, String mime, long totalHint, Progress cb)
            throws IOException {
        if (freeBytes() < MIN_FREE_BYTES) {
            throw new StorageFullException("存储空间不足，请清理空间后重试");
        }
        String useMime = mime;
        if (useMime == null || useMime.isEmpty() || !useMime.startsWith("image/")) {
            String m = Util.mimeFromName(name);
            useMime = m != null ? m : "image/jpeg";
        }
        if (Build.VERSION.SDK_INT >= 29) {
            return saveToMediaStore(ctx, in, name, useMime, totalHint, cb);
        }
        return saveToFile(ctx, in, name, totalHint, cb);
    }

    private static long saveToMediaStore(Context ctx, InputStream in, String name, String mime, long totalHint, Progress cb)
            throws IOException {
        ContentResolver cr = ctx.getContentResolver();
        ContentValues cv = new ContentValues();
        cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        cv.put(MediaStore.Images.Media.MIME_TYPE, mime);
        cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + ALBUM);
        cv.put(MediaStore.Images.Media.IS_PENDING, 1);
        Uri uri = null;
        try {
            uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new IOException("无法创建相册文件");
            long total;
            try (OutputStream os = cr.openOutputStream(uri)) {
                if (os == null) throw new IOException("无法打开相册文件写入流");
                total = copy(in, os, totalHint, cb);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Images.Media.IS_PENDING, 0);
            cr.update(uri, done, null, null);
            return total;
        } catch (IOException e) {
            if (uri != null) {
                try {
                    cr.delete(uri, null, null);
                } catch (Throwable ignored) {
                }
            }
            throw e;
        }
    }

    @SuppressWarnings("deprecation")
    private static long saveToFile(Context ctx, InputStream in, String name, long totalHint, Progress cb) throws IOException {
        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), ALBUM);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("无法创建保存目录，请检查存储权限");
        }
        File f = new File(dir, name);
        if (f.exists() && f.length() > 0) {
            // 禁止覆盖已有文件（调用方已做同名检测，这里兜底）
            throw new IOException("目标位置已存在同名文件，未覆盖");
        }
        boolean ok = false;
        try (OutputStream os = new FileOutputStream(f)) {
            long total = copy(in, os, totalHint, cb);
            ok = true;
            try {
                ctx.sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(f)));
            } catch (Throwable ignored) {
            }
            return total;
        } finally {
            if (!ok) {
                //noinspection ResultOfMethodCallIgnored
                f.delete();
            }
        }
    }

    private static long copy(InputStream in, OutputStream os, long totalHint, Progress cb) throws IOException {
        byte[] buf = new byte[32768];
        long total = 0;
        long lastReportAt = 0;
        long lastReportBytes = 0;
        int n;
        while ((n = in.read(buf)) > 0) {
            os.write(buf, 0, n);
            total += n;
            long now = System.currentTimeMillis();
            if (total - lastReportBytes >= 256 * 1024 || now - lastReportAt >= 400) {
                if (freeBytes() < MIN_FREE_BYTES) {
                    throw new StorageFullException("存储空间不足，请清理空间后重试");
                }
                lastReportAt = now;
                lastReportBytes = total;
                if (cb != null) cb.onProgress(total, totalHint);
            }
        }
        os.flush();
        if (cb != null) cb.onProgress(total, totalHint);
        return total;
    }
}