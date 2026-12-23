package com.doubao.imagegrab;

import java.util.Collections;
import java.util.Set;

/** 站点适配器注册表（v1.11.0）。首版注册通用文字型「我的」个人中心页适配器。 */
public final class SiteAdapters {

    public interface Adapter {
        String id();
        String displayName();
        boolean supportsHost(String normalizedHost);
        /** 适配器显式声明的额外登录域名（精确主机，不支持通配符）；通用适配器返回空集合。 */
        Set<String> extraLoginHosts(String siteHost);
    }

    private static final Adapter PROFILE_ADAPTER = new ProfileTabAdapter();

    private SiteAdapters() {
    }

    public static Adapter findAdapter(String normalizedHost) {
        if (normalizedHost == null || normalizedHost.isEmpty()) return null;
        if (PROFILE_ADAPTER.supportsHost(normalizedHost)) return PROFILE_ADAPTER;
        return null;
    }

    public static boolean isSupported(String normalizedHost) {
        return findAdapter(normalizedHost) != null;
    }

    /** 自动填写/点击只允许 HTTPS，且顶层主机必须与收录站点一致（或适配器显式声明的主机）。 */
    public static boolean isAllowedPage(String siteHost, String url) {
        String host = VaultStore.normalizeHost(siteHost);
        if (host == null) return false;
        if (!VaultStore.isHttpsUrl(url)) return false;
        String pageHost = VaultStore.hostFromWebUrl(url);
        if (pageHost == null) return false;
        if (host.equals(pageHost)) return true;
        Adapter a = findAdapter(host);
        if (a == null) return false;
        Set<String> extra = a.extraLoginHosts(host);
        return extra != null && extra.contains(pageHost);
    }
}

/** 通用「我的」个人中心页文字识别适配器：所有合法站点都支持，但页面结构不符/候选不唯一时会停下提示。 */
final class ProfileTabAdapter implements SiteAdapters.Adapter {
    @Override
    public String id() {
        return "profile_tab_text_v1";
    }

    @Override
    public String displayName() {
        return "通用「我的」页文字识别";
    }

    @Override
    public boolean supportsHost(String normalizedHost) {
        return VaultStore.normalizeHost(normalizedHost) != null;
    }

    @Override
    public Set<String> extraLoginHosts(String siteHost) {
        return Collections.emptySet();
    }
}