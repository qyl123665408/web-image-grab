package com.doubao.imagegrab;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * 统一处理散图和 ZIP 的命名、编号及重名冲突：
 * 命名规则「自定义名称_连续序号.实际扩展名」，默认从 001 开始，超过 999 自动增加编号位数。
 */
final class FileNameGenerator {

    private FileNameGenerator() {
    }

    /** 清洗自定义名称：替换非法字符、去掉首尾点和空格、限制长度。全是非法字符时返回空串。 */
    static String sanitizeBase(String raw) {
        if (raw == null) return "";
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (int i = 0; i < raw.length() && count < 80; i++) {
            char c = raw.charAt(i);
            if (c < 0x20 || c == 0x7f) continue;
            if ("\\/:*?\"<>|".indexOf(c) >= 0) {
                sb.append('_');
            } else {
                sb.append(c);
            }
            count++;
        }
        String s = sb.toString().replaceAll("\\s+", " ").trim();
        // 去掉首尾的点和空格（Windows 不允许以点或空格结尾）
        int start = 0, end = s.length();
        while (start < end && (s.charAt(start) == '.' || s.charAt(start) == ' ')) start++;
        while (end > start && (s.charAt(end - 1) == '.' || s.charAt(end - 1) == ' ')) end--;
        s = s.substring(start, end);
        if (s.length() > 60) s = s.substring(0, 60).trim();
        // 保留字（Windows）加后缀避免无法解压
        String upper = s.toUpperCase(Locale.ROOT);
        if (upper.equals("CON") || upper.equals("PRN") || upper.equals("AUX") || upper.equals("NUL")
                || upper.matches("COM[1-9]") || upper.matches("LPT[1-9]")) {
            s = s + "_";
        }
        return s;
    }

    /** 编号位数：至少 3 位，起始编号 + 数量 - 1 超过 999 时自动加宽。 */
    static int numberWidth(int startNumber, int count) {
        int max = Math.max(startNumber, startNumber + Math.max(1, count) - 1);
        return Math.max(3, String.valueOf(max).length());
    }

    static String formatNumber(int number, int width) {
        return String.format(Locale.US, "%0" + width + "d", Math.max(0, number));
    }

    static String fileName(String base, int number, int width, String ext) {
        String e = ext == null ? "" : ext;
        if (!e.isEmpty() && !e.startsWith(".")) e = "." + e;
        return base + "_" + formatNumber(number, width) + e;
    }

    /** 从一个已有文件名里取扩展名（含点，小写）；没有则返回空串。 */
    static String extOfName(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) return "";
        return name.substring(dot).toLowerCase(Locale.ROOT);
    }

    /** 根据图片地址推导“实际扩展名”。 */
    static String extFor(ImageItem item) {
        if (item == null || item.url == null) return ".jpg";
        String url = item.url;
        if (url.startsWith("data:")) {
            String mime = "image/png";
            int comma = url.indexOf(',');
            if (comma > 5) {
                String meta = url.substring(5, comma);
                String m = meta.split(";")[0].trim();
                if (!m.isEmpty()) mime = m;
            }
            String ext = Util.extFromMime(mime);
            return ext.isEmpty() ? ".png" : ext;
        }
        String path = url;
        int q = path.indexOf('?');
        if (q >= 0) path = path.substring(0, q);
        int h = path.indexOf('#');
        if (h >= 0) path = path.substring(0, h);
        int slash = path.lastIndexOf('/');
        String last = slash >= 0 ? path.substring(slash + 1) : path;
        int dot = last.lastIndexOf('.');
        if (dot > 0) {
            String e = last.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (e.equals("jpeg") || e.equals("jpg")) return ".jpg";
            if (e.equals("png") || e.equals("webp") || e.equals("gif") || e.equals("bmp")
                    || e.equals("avif") || e.equals("svg")) return "." + e;
        }
        return ".jpg";
    }
}