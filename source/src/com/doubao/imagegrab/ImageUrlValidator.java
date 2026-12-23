package com.doubao.imagegrab;

import android.graphics.BitmapFactory;
import android.webkit.CookieManager;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 收图地址校验（v1.10.0）：
 *  - 以实际 HTTP 响应确认是否可读取图片，不看扩展名；
 *  - 不伪造 Referer，只使用本 App 自己的 UA 与 CookieManager Cookie；
 *  - 需要登录 / 防盗链（401/403）、返回 HTML / 无法解码（非图片）、网络失败分别给出结果；
 *  - SVG 支持占位与原图保存；栅格图用 BitmapFactory 读取边界确认可解码，不在此阶段另存原图。
 */
public class ImageUrlValidator {

    public static final int RESULT_OK = 0;
    public static final int RESULT_NOT_IMAGE = 1;
    public static final int RESULT_AUTH = 2;
    public static final int RESULT_NETWORK = 3;

    public static class Result {
        public final int code;
        public final String detail;

        Result(int code, String detail) {
            this.code = code;
            this.detail = detail == null ? "" : detail;
        }
    }

    public static Result validate(String url, String ua) {
        if (url == null || url.isEmpty()) return new Result(RESULT_NOT_IMAGE, "地址为空");
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(12000);
            c.setInstanceFollowRedirects(true);
            c.setRequestMethod("GET");
            if (ua != null && !ua.isEmpty()) c.setRequestProperty("User-Agent", ua);
            c.setRequestProperty("Accept", "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8");
            // 外部图片不伪造 Referer；只使用本 App 自己的 Cookie（若此前在内置浏览器登录过同域）
            try {
                String ck = CookieManager.getInstance().getCookie(url);
                if (ck != null && !ck.isEmpty()) c.setRequestProperty("Cookie", ck);
            } catch (Throwable ignored) {
            }
            int code = c.getResponseCode();
            if (code == 401 || code == 403) {
                return new Result(RESULT_AUTH, "HTTP " + code + "（需要登录或防盗链限制）");
            }
            if (code == 408 || code == 429 || code >= 500) {
                return new Result(RESULT_NETWORK, "HTTP " + code);
            }
            if (code / 100 != 2) {
                return new Result(RESULT_NOT_IMAGE, "HTTP " + code + "（不能读取图片）");
            }
            String ct = c.getContentType();
            ct = ct == null ? "" : ct.toLowerCase(Locale.ROOT).trim();
            String baseCt = ct;
            int semi = baseCt.indexOf(';');
            if (semi >= 0) baseCt = baseCt.substring(0, semi).trim();

            InputStream raw = c.getInputStream();
            BufferedInputStream bin = new BufferedInputStream(raw);
            bin.mark(8192);
            byte[] head = new byte[2048];
            int hn = 0;
            try {
                int n;
                while (hn < head.length && (n = bin.read(head, hn, head.length - hn)) > 0) hn += n;
            } catch (Throwable ignored) {
            }
            bin.reset();
            String headText = new String(head, 0, Math.max(0, hn), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
            String trimmedHead = headText.trim();
            boolean ctHtml = baseCt.contains("html") || baseCt.contains("json") || baseCt.startsWith("text/");
            boolean looksSvg = baseCt.contains("svg") || (!ctHtml && headText.contains("<svg"));
            boolean looksHtml = ctHtml
                    || trimmedHead.startsWith("<!doctype html") || trimmedHead.startsWith("<html")
                    || trimmedHead.startsWith("<head") || trimmedHead.startsWith("<body")
                    || (headText.contains("<html") && !looksSvg);
            if (looksSvg) {
                // SVG 等矢量图允许加入，以占位图显示、保存时下载原图
                return new Result(RESULT_OK, "svg");
            }
            if (looksHtml) {
                return new Result(RESULT_NOT_IMAGE, "返回的是 HTML / 文本页面，不是图片");
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try {
                BitmapFactory.decodeStream(bin, null, o);
            } catch (Throwable ignored) {
            }
            if (o.outWidth > 0 && o.outHeight > 0) {
                return new Result(RESULT_OK, o.outWidth + "x" + o.outHeight);
            }
            if (baseCt.startsWith("image/")) {
                return new Result(RESULT_NOT_IMAGE, "响应声称是图片，但无法解码（可能已失效或被拦截）");
            }
            return new Result(RESULT_NOT_IMAGE, "响应内容不是可解码的图片");
        } catch (java.net.SocketTimeoutException e) {
            return new Result(RESULT_NETWORK, "连接超时");
        } catch (java.net.UnknownHostException e) {
            return new Result(RESULT_NETWORK, "无法解析域名");
        } catch (java.io.IOException e) {
            return new Result(RESULT_NETWORK, e.getClass().getSimpleName());
        } catch (Throwable t) {
            return new Result(RESULT_NOT_IMAGE, t.getClass().getSimpleName());
        } finally {
            if (c != null) {
                try {
                    c.disconnect();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}