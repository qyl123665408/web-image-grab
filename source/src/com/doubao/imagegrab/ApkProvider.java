package com.doubao.imagegrab;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.List;

/**
 * 应用内文件只读共享：
 * - content://com.doubao.imagegrab.files/update.apk：给系统安装器读取更新包（原有能力）；
 * - content://com.doubao.imagegrab.files/exports/<文件名>：给其他软件读取软件内保存的 ZIP 压缩包（v1.5.0 新增，
 *   配合 Intent.FLAG_GRANT_READ_URI_PERMISSION 临时授权，不需要把 Provider 对外导出）。
 */
public class ApkProvider extends ContentProvider {

    private static final String AUTHORITY = "com.doubao.imagegrab.files";

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f;
        try {
            f = resolveFile(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        String[] cols = projection != null && projection.length > 0
                ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            String col = cols[i];
            if (OpenableColumns.DISPLAY_NAME.equals(col)) row[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(col)) row[i] = f.length();
            else row[i] = null;
        }
        c.addRow(row);
        return c;
    }

    @Override
    public String getType(Uri uri) {
        if (isExportUri(uri)) return "application/zip";
        return "application/vnd.android.package-archive";
    }

    private static boolean isExportUri(Uri uri) {
        List<String> segs = uri == null ? null : uri.getPathSegments();
        return segs != null && segs.size() == 2 && "exports".equals(segs.get(0));
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = resolveFile(uri);
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    private File resolveFile(Uri uri) throws FileNotFoundException {
        Context ctx = getContext();
        if (ctx == null) throw new FileNotFoundException("no context");
        List<String> segs = uri == null ? null : uri.getPathSegments();
        if (segs != null && segs.size() == 2 && "exports".equals(segs.get(0))) {
            String name = segs.get(1);
            if (name == null || name.isEmpty() || name.contains("/") || name.contains("\\")
                    || name.contains("..") || name.startsWith(".")) {
                throw new FileNotFoundException("bad name");
            }
            File dir = new File(ctx.getFilesDir(), "exports");
            File f = new File(dir, name);
            try {
                String root = dir.getCanonicalPath() + File.separator;
                if (!f.getCanonicalPath().startsWith(root)) throw new FileNotFoundException("bad name");
            } catch (IOException e) {
                throw new FileNotFoundException("bad name");
            }
            if (!f.isFile()) throw new FileNotFoundException(f.getAbsolutePath());
            return f;
        }
        String name = uri == null ? null : uri.getLastPathSegment();
        if (name == null || !name.matches("[A-Za-z0-9._-]+")) {
            throw new FileNotFoundException("bad name");
        }
        File dir = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (dir == null) throw new FileNotFoundException("no dir");
        File f = new File(dir, name);
        if (!f.isFile()) throw new FileNotFoundException(f.getAbsolutePath());
        return f;
    }
}