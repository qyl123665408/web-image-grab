package com.doubao.imagegrab;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 按确认后的顺序把原图流式写入 ZIP。
 * - 文件名使用 UTF-8 编码（ZipOutputStream 会对非 ASCII 名称设置 UTF-8 标志位），Android / Windows 均可正常解压中文文件名；
 * - 只压缩不重编码：每个条目内容就是原始图片文件的字节；
 * - 快速无损压缩（Deflater.BEST_SPEED），边写边回调进度，可随时检查取消标记。
 */
final class ZipWriter {

    interface Progress {
        void onEntry(int done, int total, String name);
    }

    interface CancelCheck {
        boolean isCancelled();
    }

    static class CancelledException extends IOException {
        CancelledException() {
            super("已取消");
        }
    }

    static class Entry {
        String name;
        File file;
        long time;

        Entry(String name, File file, long time) {
            this.name = name;
            this.file = file;
            this.time = time;
        }
    }

    private ZipWriter() {
    }

    static void write(OutputStream rawOut, List<Entry> entries, Progress cb, CancelCheck cc)
            throws IOException, CancelledException {
        int total = entries.size();
        int done = 0;
        ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(rawOut, 32768), StandardCharsets.UTF_8);
        zos.setLevel(Deflater.BEST_SPEED);
        byte[] buf = new byte[32768];
        for (Entry e : entries) {
            if (cc != null && cc.isCancelled()) throw new CancelledException();
            if (e.file == null || !e.file.isFile() || e.file.length() <= 0) {
                throw new IOException("原图暂存文件不存在：" + e.name);
            }
            ZipEntry ze = new ZipEntry(e.name);
            ze.setTime(e.time > 0 ? e.time : System.currentTimeMillis());
            zos.putNextEntry(ze);
            try (InputStream in = new FileInputStream(e.file)) {
                int n;
                while ((n = in.read(buf)) > 0) {
                    zos.write(buf, 0, n);
                    if (cc != null && cc.isCancelled()) throw new CancelledException();
                }
            }
            zos.closeEntry();
            done++;
            if (cb != null) cb.onEntry(done, total, e.name);
        }
        zos.finish();
        zos.flush();
    }
}