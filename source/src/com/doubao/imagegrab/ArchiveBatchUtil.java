package com.doubao.imagegrab;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 软件内压缩包批量导出工具（v1.8.0）：纯 Java 逻辑，便于单测。
 * 负责文件夹导出时的安全 / 唯一文件名（同名自动追加 _2、_3，不覆盖已有文件）。
 */
final class ArchiveBatchUtil {

    private ArchiveBatchUtil() {
    }

    /**
     * 生成唯一文件名（保留扩展名，同名自动追加 _2、_3），usedLower 会记录本次结果。
     * 用于 SAF 文件夹导出时避免覆盖已有 ZIP。
     */
    static String uniqueName(String desiredName, Set<String> usedLower) {
        String baseName = sanitizeSegment(desiredName, "未命名.zip");
        if (baseName.isEmpty()) baseName = "未命名.zip";
        if (usedLower == null) usedLower = new HashSet<String>();
        if (usedLower.add(baseName.toLowerCase(Locale.ROOT))) return baseName;
        int dot = baseName.lastIndexOf('.');
        String stem = dot > 0 ? baseName.substring(0, dot) : baseName;
        String ext = dot > 0 ? baseName.substring(dot) : "";
        for (int n = 2; n < 100000; n++) {
            String cand = stem + "_" + n + ext;
            if (usedLower.add(cand.toLowerCase(Locale.ROOT))) return cand;
        }
        String fallback = stem + "_" + System.currentTimeMillis() + ext;
        usedLower.add(fallback.toLowerCase(Locale.ROOT));
        return fallback;
    }

    private static String sanitizeSegment(String s, String fallback) {
        if (s == null) return fallback;
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F) continue;
            if (c == '/' || c == '\\' || c == ':' || c == '*' || c == '?'
                    || c == '"' || c == '<' || c == '>' || c == '|') {
                sb.append('_');
            } else {
                sb.append(c);
            }
        }
        String out = sb.toString().trim();
        while (out.startsWith(".")) out = out.substring(1).trim();
        while (out.endsWith(".")) out = out.substring(0, out.length() - 1).trim();
        return out.isEmpty() ? fallback : out;
    }
}