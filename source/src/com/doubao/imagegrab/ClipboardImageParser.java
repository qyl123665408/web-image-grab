package com.doubao.imagegrab;

import android.content.ClipData;
import android.net.Uri;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 读取一次剪贴板并解析图片地址（v1.10.0 悬浮收图）。
 * 只接受绝对 http/https 地址：
 *  - text/plain：按空白分隔提取多条 http(s) 地址；
 *  - text/html：只提取 &lt;img src&gt;，实体反转义后再校验绝对地址；
 *  - 相对地址、blob:/data:/file:/javascript:、网页地址、只有位图/文件 Uri 一律不接收。
 * 地址只去掉首尾空白（含末尾换行），除协议与主机名转小写外不改写路径、查询参数与签名。
 */
public class ClipboardImageParser {

    public static final int MAX_URLS_PER_READ = 50;

    public static class Candidate {
        public final String url;
        public final String normUrl;

        Candidate(String url, String normUrl) {
            this.url = url;
            this.normUrl = normUrl;
        }
    }

    public static class ParseResult {
        public final List<Candidate> candidates = new ArrayList<>();
        public int totalFound = 0;
        public boolean truncated = false;
        public boolean hadClipContent = false;
        public boolean hadOnlyUriOrBitmap = false;
    }

    private static final Pattern IMG_SRC = Pattern.compile(
            "(?i)<img\\b[^>]*?\\bsrc\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))");
    private static final Pattern PLAIN_URL = Pattern.compile("(?i)https?://[^\\s<>\"']+");

    public static ParseResult parse(ClipData clip) {
        ParseResult result = new ParseResult();
        if (clip == null || clip.getItemCount() <= 0) return result;
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (int i = 0; i < clip.getItemCount(); i++) {
            ClipData.Item item = clip.getItemAt(i);
            if (item == null) continue;
            result.hadClipContent = true;
            boolean usedHtml = false;
            String html = null;
            try {
                html = item.getHtmlText();
            } catch (Throwable ignored) {
            }
            if (html != null && !html.isEmpty()) {
                List<String> srcs = extractImgSrc(html);
                for (String s : srcs) addCandidate(s, seen, result);
                if (!srcs.isEmpty()) usedHtml = true;
            }
            CharSequence textCs = null;
            try {
                textCs = item.getText();
            } catch (Throwable ignored) {
            }
            String text = textCs == null ? null : textCs.toString();
            if (!usedHtml && text != null && !text.isEmpty()) {
                if (text.toLowerCase(Locale.ROOT).contains("<img")) {
                    for (String s : extractImgSrc(text)) addCandidate(s, seen, result);
                }
                // 纯文本：可能是一行或多行 http(s) 地址
                Matcher m = PLAIN_URL.matcher(text);
                while (m.find()) addCandidate(m.group(), seen, result);
            } else if (!usedHtml && text == null && item.getUri() != null) {
                result.hadOnlyUriOrBitmap = true;
            } else if (!usedHtml && text == null && item.getIntent() != null) {
                try {
                    IntentText it = readIntentText(item);
                    if (it.text != null && !it.text.isEmpty()) {
                        Matcher m = PLAIN_URL.matcher(it.text);
                        while (m.find()) addCandidate(m.group(), seen, result);
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        result.totalFound = seen.size();
        if (seen.size() > MAX_URLS_PER_READ) result.truncated = true;
        return result;
    }

    private static class IntentText {
        String text;
    }

    private static IntentText readIntentText(ClipData.Item item) {
        IntentText out = new IntentText();
        android.content.Intent intent = item.getIntent();
        if (intent == null) return out;
        try {
            CharSequence cs = intent.getCharSequenceExtra(android.content.Intent.EXTRA_TEXT);
            if (cs != null) out.text = cs.toString();
        } catch (Throwable ignored) {
        }
        return out;
    }

    private static void addCandidate(String raw, LinkedHashSet<String> seen, ParseResult result) {
        String norm = normalizeHttpUrl(raw);
        if (norm == null) return;
        if (seen.add(norm)) {
            if (result.candidates.size() < MAX_URLS_PER_READ) {
                result.candidates.add(new Candidate(norm, norm));
            }
        }
    }

    private static List<String> extractImgSrc(String html) {
        List<String> out = new ArrayList<>();
        if (html == null) return out;
        Matcher m = IMG_SRC.matcher(html);
        while (m.find()) {
            String s = m.group(1);
            if (s == null) s = m.group(2);
            if (s == null) s = m.group(3);
            if (s != null) out.add(unescapeHtml(s.trim()));
        }
        return out;
    }

    private static String unescapeHtml(String s) {
        return s.replace("&amp;", "&")
                .replace("&AMP;", "&")
                .replace("&#38;", "&")
                .replace("&#x26;", "&")
                .replace("&quot;", "\"")
                .replace("&#34;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">");
    }

    /** 去除首尾空白/换行及常见中文句末标点；不删除 URL 内部的任何字符。 */
    public static String trimUrlText(String raw) {
        if (raw == null) return "";
        int s = 0, e = raw.length();
        while (s < e) {
            char c = raw.charAt(s);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\uFEFF') s++;
            else break;
        }
        while (e > s) {
            char c = raw.charAt(e - 1);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\uFEFF') e--;
            else if (c == '。' || c == '，' || c == '；' || c == '、' || c == '）' || c == '】' || c == '」' || c == '』') e--;
            else break;
        }
        return raw.substring(s, e);
    }

    /**
     * 校验并规范化绝对 http/https 地址：
     *  - 只允许 http/https，必须有主机名；
     *  - 协议、主机名转小写；端口、用户信息、路径、查询参数、片段保持原样；
     *  - 不改写编码或签名参数。
     */
    public static String normalizeHttpUrl(String raw) {
        String s = trimUrlText(raw);
        if (s.isEmpty()) return null;
        if (s.length() > 16384) return null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\n' || c == '\r' || c == '\t' || c == ' ') return null;
        }
        int schemeSep = s.indexOf("://");
        if (schemeSep <= 0) return null;
        String scheme = s.substring(0, schemeSep).toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) return null;
        int authStart = schemeSep + 3;
        int authEnd = s.length();
        for (int i = authStart; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                authEnd = i;
                break;
            }
        }
        String authority = s.substring(authStart, authEnd);
        if (authority.isEmpty()) return null;
        if (authority.indexOf('\\') >= 0) return null;
        String userInfo = "";
        String hostPort = authority;
        int at = authority.lastIndexOf('@');
        if (at >= 0) {
            userInfo = authority.substring(0, at + 1);
            hostPort = authority.substring(at + 1);
        }
        if (hostPort.isEmpty()) return null;
        String host;
        String port = "";
        if (hostPort.startsWith("[")) {
            int close = hostPort.indexOf(']');
            if (close <= 1) return null;
            host = hostPort.substring(0, close + 1).toLowerCase(Locale.ROOT);
            String tail = hostPort.substring(close + 1);
            if (!tail.isEmpty()) {
                if (!tail.startsWith(":") || !allDigits(tail.substring(1))) return null;
                port = tail;
            }
        } else {
            int colon = hostPort.lastIndexOf(':');
            if (colon >= 0) {
                String maybePort = hostPort.substring(colon + 1);
                if (maybePort.isEmpty() || allDigits(maybePort)) {
                    host = hostPort.substring(0, colon).toLowerCase(Locale.ROOT);
                    if (!maybePort.isEmpty()) port = ":" + maybePort;
                } else {
                    host = hostPort.toLowerCase(Locale.ROOT);
                }
            } else {
                host = hostPort.toLowerCase(Locale.ROOT);
            }
        }
        if (host.isEmpty() || ".".equals(host)) return null;
        String normalized = scheme + "://" + userInfo + host + port + s.substring(authEnd);
        try {
            Uri u = Uri.parse(normalized);
            String h = u.getHost();
            if (h == null || h.trim().isEmpty()) return null;
            String sc = u.getScheme();
            if (!"http".equals(sc) && !"https".equals(sc)) return null;
        } catch (Throwable t) {
            return null;
        }
        return normalized;
    }

    private static boolean allDigits(String s) {
        if (s == null || s.isEmpty()) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }
}