package com.doubao.imagegrab;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.URLDecoder;
import java.security.MessageDigest;
import java.util.Locale;

/** 通用小工具：MIME/扩展名映射、文件名生成、大小格式化、SHA-256。 */
final class Util {

    private Util() {
    }

    static String extFromMime(String mime) {
        if (mime == null) return "";
        String m = mime.toLowerCase(Locale.ROOT);
        if (m.contains("jpeg") || m.contains("jpg")) return ".jpg";
        if (m.contains("png")) return ".png";
        if (m.contains("webp")) return ".webp";
        if (m.contains("gif")) return ".gif";
        if (m.contains("bmp")) return ".bmp";
        if (m.contains("svg")) return ".svg";
        if (m.contains("avif")) return ".avif";
        return "";
    }

    static String mimeFromName(String name) {
        if (name == null) return null;
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".bmp")) return "image/bmp";
        if (n.endsWith(".svg")) return "image/svg+xml";
        if (n.endsWith(".avif")) return "image/avif";
        return null;
    }

    /** 从 URL 推导一个安全的文件名（不含重名处理）。 */
    static String fileNameFromUrl(String url, String mimeHint, long timestamp) {
        try {
            String path = android.net.Uri.parse(url).getLastPathSegment();
            if (path != null) {
                path = URLDecoder.decode(path, "UTF-8");
                path = path.replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
                path = path.replaceAll("^\\.+", "");
                if (path.length() > 80) {
                    String ext = extFromMime(mimeHint);
                    if (ext.isEmpty()) ext = ".jpg";
                    path = path.substring(0, 60) + ext;
                }
                if (path.matches("(?i).*\\.(jpe?g|png|webp|gif|bmp|avif|svg)$")) return path;
                String ext = extFromMime(mimeHint);
                if (!ext.isEmpty() && !path.isEmpty() && !path.contains(".")) return path + ext;
            }
        } catch (Exception ignored) {
        }
        String ext = extFromMime(mimeHint);
        if (ext.isEmpty()) ext = ".jpg";
        return "img_" + timestamp + ext;
    }

    /** 在已有的名字集合里找一个不冲突的名字，冲突时追加 _2、_3…… */
    static String uniqueName(String name, java.util.Set<String> used) {
        if (!used.contains(name)) {
            used.add(name);
            return name;
        }
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        int k = 2;
        while (used.contains(base + "_" + k + ext)) k++;
        String out = base + "_" + k + ext;
        used.add(out);
        return out;
    }

    static String withSuffix(String name, String suffix) {
        int dot = name.lastIndexOf('.');
        if (dot > 0) return name.substring(0, dot) + suffix + name.substring(dot);
        return name + suffix;
    }

    static String humanSize(long bytes) {
        if (bytes <= 0) return "0 B";
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb);
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }

    static String sha256Hex(File f) {
        try (InputStream in = new FileInputStream(f)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            byte[] d = md.digest();
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder(d.length * 2);
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }
}