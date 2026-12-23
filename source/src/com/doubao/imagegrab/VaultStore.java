package com.doubao.imagegrab;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;

import java.net.IDN;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 账号管家本地库（v1.11.0）：独立 vault.db，不改动 download.db / browser.db / collect.db。
 * - sites：站点名、规范化主机（唯一）、主页 URL、创建/修改时间
 * - accounts：所属站点（外键级联）、备注名、账号密文、密码密文、密文版本、创建/修改时间
 * 账号与密码都用 Keystore AES-GCM 加密保存；列表只解密账号，密码只在切换账号填写表单时按需解密。
 */
public class VaultStore extends SQLiteOpenHelper {

    private static final String DB_NAME = "vault.db";
    private static final int DB_VERSION = 1;

    public static final int MAX_SITE_NAME = 60;
    public static final int MAX_LABEL = 40;
    public static final int MAX_ACCOUNT = 120;
    public static final int MAX_PASSWORD = 256;
    public static final String UNDECRYPTABLE_ACCOUNT = "（无法解密，请删除后重新添加）";

    public static class VaultException extends Exception {
        public VaultException(String message) {
            super(message);
        }
    }

    public static class DuplicateSiteException extends VaultException {
        public final long existingId;

        public DuplicateSiteException(long existingId, String host) {
            super("主机 " + host + " 已收录，请在现有网站中编辑或添加账号");
            this.existingId = existingId;
        }
    }

    public static class Site {
        public long id;
        public String name;
        public String host;
        public String homepageUrl;
        public long createdAt;
        public long updatedAt;
        public int accountCount;
    }

    public static class Account {
        public long id;
        public String uid;
        public long siteId;
        public String label;
        public String account;
        public boolean decryptFailed;
        public long updatedAt;
    }

    public static class Credential {
        public final long accountId;
        public final long siteId;
        public final String label;
        public final String account;
        public final char[] password;

        Credential(long accountId, long siteId, String label, String account, char[] password) {
            this.accountId = accountId;
            this.siteId = siteId;
            this.label = label;
            this.account = account;
            this.password = password;
        }

        public void clear() {
            if (password != null) Arrays.fill(password, '\0');
        }
    }

    public VaultStore(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE sites ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "name TEXT NOT NULL,"
                + "host TEXT NOT NULL UNIQUE,"
                + "homepage_url TEXT NOT NULL,"
                + "created_at INTEGER NOT NULL,"
                + "updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE accounts ("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "uid TEXT NOT NULL UNIQUE,"
                + "site_id INTEGER NOT NULL REFERENCES sites(id) ON DELETE CASCADE,"
                + "label TEXT NOT NULL,"
                + "account_enc TEXT NOT NULL,"
                + "password_enc TEXT NOT NULL,"
                + "cipher_version INTEGER NOT NULL,"
                + "created_at INTEGER NOT NULL,"
                + "updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX idx_accounts_site ON accounts(site_id)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // 首版只有 v1；后续版本在这里按 oldVersion 逐级迁移。
    }

    // ==================== 规范化与校验 ====================

    /** 将用户输入的网址规范成可保存的主页 URL（缺少协议时补 https://，去掉账号信息/查询/片段）。 */
    public static String normalizeHomepageUrl(String raw) throws VaultException {
        if (raw == null) throw new VaultException("请输入网址");
        String s = raw.trim();
        if (s.isEmpty()) throw new VaultException("请输入网址");
        if (s.length() > 500) throw new VaultException("网址过长");
        if (!s.contains("://")) s = "https://" + s;
        Uri u = Uri.parse(s);
        String scheme = u.getScheme();
        if (scheme == null) throw new VaultException("网址格式不正确，请输入 http:// 或 https:// 开头的网址");
        scheme = scheme.toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new VaultException("只支持 http:// 或 https:// 网址");
        }
        String host = normalizeHost(u.getHost());
        if (host == null) throw new VaultException("网址里没有有效的网站主机名");
        if (u.getUserInfo() != null) throw new VaultException("网址不能包含用户名或密码");
        String path = u.getEncodedPath();
        if (path == null) path = "";
        if (!path.startsWith("/")) path = "/" + path;
        if ("/".equals(path)) path = "";
        if (path.length() > 200) throw new VaultException("网址路径过长");
        return scheme + "://" + host + path;
    }

    public static String hostFromWebUrl(String url) {
        if (url == null) return null;
        String s = url.trim();
        if (s.isEmpty()) return null;
        Uri u = Uri.parse(s);
        String scheme = u.getScheme();
        if (scheme == null) return null;
        scheme = scheme.toLowerCase(Locale.ROOT);
        if (!"http".equals(scheme) && !"https".equals(scheme)) return null;
        return normalizeHost(u.getHost());
    }

    public static boolean isHttpsUrl(String url) {
        if (url == null) return false;
        Uri u = Uri.parse(url.trim());
        String scheme = u.getScheme();
        return scheme != null && "https".equalsIgnoreCase(scheme) && normalizeHost(u.getHost()) != null;
    }

    /** 规范化主机：忽略大小写、去掉开头的 www.，只接受合法主机名字符。 */
    public static String normalizeHost(String host) {
        if (host == null) return null;
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.isEmpty()) return null;
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        while (h.startsWith("www.")) h = h.substring(4);
        if (h.isEmpty() || h.length() > 253) return null;
        try {
            if (!h.matches("[a-z0-9.\\-]+")) {
                h = IDN.toASCII(h, IDN.USE_STD3_ASCII_RULES).toLowerCase(Locale.ROOT);
            }
        } catch (Throwable t) {
            return null;
        }
        if (!h.matches("[a-z0-9](?:[a-z0-9\\-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9\\-]{0,61}[a-z0-9])?)*")) {
            // 允许 IPv4 / 带点主机；IPv6 字面量直接拒绝
            return null;
        }
        if ("localhost".equals(h)) return null;
        return h;
    }

    public static String cleanName(String name) throws VaultException {
        if (name == null) throw new VaultException("请输入网站名称");
        String s = name.trim();
        if (s.isEmpty()) throw new VaultException("请输入网站名称");
        if (s.length() > MAX_SITE_NAME) throw new VaultException("网站名称不能超过 " + MAX_SITE_NAME + " 个字");
        return s;
    }

    // ==================== 站点 ====================

    public synchronized List<Site> listSites() throws VaultException {
        List<Site> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT s.id,s.name,s.host,s.homepage_url,s.created_at,s.updated_at,"
                        + "(SELECT COUNT(*) FROM accounts a WHERE a.site_id=s.id) AS cnt "
                        + "FROM sites s ORDER BY s.updated_at DESC, s.id DESC", null)) {
            while (c.moveToNext()) {
                Site s = new Site();
                s.id = c.getLong(0);
                s.name = c.getString(1);
                s.host = c.getString(2);
                s.homepageUrl = c.getString(3);
                s.createdAt = c.getLong(4);
                s.updatedAt = c.getLong(5);
                s.accountCount = c.getInt(6);
                out.add(s);
            }
        } catch (Throwable t) {
            throw new VaultException("读取账号库失败：" + t.getClass().getSimpleName());
        }
        return out;
    }

    public synchronized Site getSite(long id) throws VaultException {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT s.id,s.name,s.host,s.homepage_url,s.created_at,s.updated_at,"
                        + "(SELECT COUNT(*) FROM accounts a WHERE a.site_id=s.id) AS cnt "
                        + "FROM sites s WHERE s.id=?", new String[]{String.valueOf(id)})) {
            if (!c.moveToFirst()) return null;
            Site s = new Site();
            s.id = c.getLong(0);
            s.name = c.getString(1);
            s.host = c.getString(2);
            s.homepageUrl = c.getString(3);
            s.createdAt = c.getLong(4);
            s.updatedAt = c.getLong(5);
            s.accountCount = c.getInt(6);
            return s;
        } catch (Throwable t) {
            throw new VaultException("读取网站失败：" + t.getClass().getSimpleName());
        }
    }

    public synchronized Site findSiteByHost(String rawHost) throws VaultException {
        String host = normalizeHost(rawHost);
        if (host == null) return null;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id FROM sites WHERE host=?", new String[]{host})) {
            if (!c.moveToFirst()) return null;
            long id = c.getLong(0);
            return getSite(id);
        } catch (Throwable t) {
            throw new VaultException("读取账号库失败：" + t.getClass().getSimpleName());
        }
    }

    public synchronized Site addSite(String name, String rawUrl) throws VaultException {
        String n = cleanName(name);
        String url = normalizeHomepageUrl(rawUrl);
        String host = hostFromWebUrl(url);
        if (host == null) throw new VaultException("网址里没有有效的主机名");
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Long existing = findSiteIdByHost(db, host);
            if (existing != null) throw new DuplicateSiteException(existing, host);
            long now = System.currentTimeMillis();
            ContentValues cv = new ContentValues();
            cv.put("name", n);
            cv.put("host", host);
            cv.put("homepage_url", url);
            cv.put("created_at", now);
            cv.put("updated_at", now);
            long id = db.insertOrThrow("sites", null, cv);
            db.setTransactionSuccessful();
            return getSite(id);
        } catch (VaultException e) {
            throw e;
        } catch (Throwable t) {
            throw new VaultException("保存网站失败：" + t.getClass().getSimpleName());
        } finally {
            db.endTransaction();
        }
    }

    public synchronized Site updateSite(long id, String name, String rawUrl) throws VaultException {
        String n = cleanName(name);
        String url = normalizeHomepageUrl(rawUrl);
        String host = hostFromWebUrl(url);
        if (host == null) throw new VaultException("网址里没有有效的主机名");
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Long existing = findSiteIdByHost(db, host);
            if (existing != null && existing != id) throw new DuplicateSiteException(existing, host);
            ContentValues cv = new ContentValues();
            cv.put("name", n);
            cv.put("host", host);
            cv.put("homepage_url", url);
            cv.put("updated_at", System.currentTimeMillis());
            int rows = db.update("sites", cv, "id=?", new String[]{String.valueOf(id)});
            if (rows <= 0) throw new VaultException("网站不存在或已被删除");
            db.setTransactionSuccessful();
            return getSite(id);
        } catch (VaultException e) {
            throw e;
        } catch (Throwable t) {
            throw new VaultException("保存网站失败：" + t.getClass().getSimpleName());
        } finally {
            db.endTransaction();
        }
    }

    private static Long findSiteIdByHost(SQLiteDatabase db, String host) {
        try (Cursor c = db.rawQuery("SELECT id FROM sites WHERE host=?", new String[]{host})) {
            return c.moveToFirst() ? c.getLong(0) : null;
        }
    }

    public synchronized void deleteSite(long id) throws VaultException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("accounts", "site_id=?", new String[]{String.valueOf(id)});
            db.delete("sites", "id=?", new String[]{String.valueOf(id)});
            db.setTransactionSuccessful();
        } catch (Throwable t) {
            throw new VaultException("删除网站失败：" + t.getClass().getSimpleName());
        } finally {
            db.endTransaction();
        }
    }

    // ==================== 账号 ====================

    public synchronized List<Account> listAccounts(long siteId) throws VaultException {
        List<Account> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,uid,site_id,label,account_enc,cipher_version,updated_at "
                        + "FROM accounts WHERE site_id=? ORDER BY id ASC", new String[]{String.valueOf(siteId)})) {
            while (c.moveToNext()) {
                Account a = new Account();
                a.id = c.getLong(0);
                a.uid = c.getString(1);
                a.siteId = c.getLong(2);
                a.label = c.getString(3);
                int ver = c.getInt(5);
                a.updatedAt = c.getLong(6);
                try {
                    if (ver != VaultCrypto.CIPHER_VERSION) throw new VaultCrypto.CryptoException("密文版本不受支持");
                    a.account = VaultCrypto.decrypt(c.getString(4),
                            VaultCrypto.aad(a.siteId, a.uid, "account"));
                    a.decryptFailed = false;
                } catch (Throwable t) {
                    a.account = UNDECRYPTABLE_ACCOUNT;
                    a.decryptFailed = true;
                }
                out.add(a);
            }
        } catch (Throwable t) {
            throw new VaultException("读取账号失败：" + t.getClass().getSimpleName());
        }
        return out;
    }

    public synchronized Account addAccount(long siteId, String label, String account, String password)
            throws VaultException {
        String lb = checkLabel(label);
        String acc = checkAccount(account);
        checkPassword(password, true);
        if (getSite(siteId) == null) throw new VaultException("所属网站不存在");
        String uid = UUID.randomUUID().toString();
        String accEnc;
        String pwdEnc;
        try {
            accEnc = VaultCrypto.encrypt(acc, VaultCrypto.aad(siteId, uid, "account"));
            pwdEnc = VaultCrypto.encrypt(password, VaultCrypto.aad(siteId, uid, "password"));
        } catch (VaultCrypto.CryptoException e) {
            throw new VaultException(e.getMessage());
        }
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long now = System.currentTimeMillis();
            ContentValues cv = new ContentValues();
            cv.put("uid", uid);
            cv.put("site_id", siteId);
            cv.put("label", lb);
            cv.put("account_enc", accEnc);
            cv.put("password_enc", pwdEnc);
            cv.put("cipher_version", VaultCrypto.CIPHER_VERSION);
            cv.put("created_at", now);
            cv.put("updated_at", now);
            long id = db.insertOrThrow("accounts", null, cv);
            db.update("sites", touchSite(siteId), "id=?", new String[]{String.valueOf(siteId)});
            db.setTransactionSuccessful();
            Account a = new Account();
            a.id = id;
            a.uid = uid;
            a.siteId = siteId;
            a.label = lb;
            a.account = acc;
            a.updatedAt = now;
            return a;
        } catch (Throwable t) {
            throw new VaultException("保存账号失败：" + t.getClass().getSimpleName());
        } finally {
            db.endTransaction();
        }
    }

    /** newPassword 为 null 或空字符串表示不修改已保存密码；界面从不回显旧密码。 */
    public synchronized void updateAccount(long accountId, String label, String account, String newPassword)
            throws VaultException {
        String lb = checkLabel(label);
        String acc = checkAccount(account);
        if (newPassword != null && !newPassword.isEmpty()) checkPassword(newPassword, false);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long siteId;
            String uid;
            try (Cursor c = db.rawQuery("SELECT site_id,uid FROM accounts WHERE id=?",
                    new String[]{String.valueOf(accountId)})) {
                if (!c.moveToFirst()) throw new VaultException("账号不存在或已被删除");
                siteId = c.getLong(0);
                uid = c.getString(1);
            }
            String accEnc;
            String pwdEnc = null;
            try {
                accEnc = VaultCrypto.encrypt(acc, VaultCrypto.aad(siteId, uid, "account"));
                if (newPassword != null && !newPassword.isEmpty()) {
                    pwdEnc = VaultCrypto.encrypt(newPassword, VaultCrypto.aad(siteId, uid, "password"));
                }
            } catch (VaultCrypto.CryptoException e) {
                throw new VaultException(e.getMessage());
            }
            long now = System.currentTimeMillis();
            ContentValues cv = new ContentValues();
            cv.put("label", lb);
            cv.put("account_enc", accEnc);
            if (pwdEnc != null) cv.put("password_enc", pwdEnc);
            cv.put("cipher_version", VaultCrypto.CIPHER_VERSION);
            cv.put("updated_at", now);
            db.update("accounts", cv, "id=?", new String[]{String.valueOf(accountId)});
            db.update("sites", touchSite(siteId), "id=?", new String[]{String.valueOf(siteId)});
            db.setTransactionSuccessful();
        } catch (VaultException e) {
            throw e;
        } catch (Throwable t) {
            throw new VaultException("保存账号失败：" + t.getClass().getSimpleName());
        } finally {
            db.endTransaction();
        }
    }

    public synchronized void deleteAccount(long accountId) throws VaultException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long siteId = -1;
            try (Cursor c = db.rawQuery("SELECT site_id FROM accounts WHERE id=?",
                    new String[]{String.valueOf(accountId)})) {
                if (c.moveToFirst()) siteId = c.getLong(0);
            }
            db.delete("accounts", "id=?", new String[]{String.valueOf(accountId)});
            if (siteId > 0) {
                db.update("sites", touchSite(siteId), "id=?", new String[]{String.valueOf(siteId)});
            }
            db.setTransactionSuccessful();
        } catch (Throwable t) {
            throw new VaultException("删除账号失败：" + t.getClass().getSimpleName());
        } finally {
            db.endTransaction();
        }
    }

    /** 只在自动登录真正填写表单时调用；返回的 Credential 使用后必须 clear()。 */
    public synchronized Credential getCredentials(long accountId) throws VaultException {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT site_id,uid,label,account_enc,password_enc,cipher_version FROM accounts WHERE id=?",
                new String[]{String.valueOf(accountId)})) {
            if (!c.moveToFirst()) throw new VaultException("账号不存在或已被删除");
            long siteId = c.getLong(0);
            String uid = c.getString(1);
            String label = c.getString(2);
            int ver = c.getInt(5);
            if (ver != VaultCrypto.CIPHER_VERSION) {
                throw new VaultException("凭据版本不受支持，请删除该账号后重新添加");
            }
            try {
                String acc = VaultCrypto.decrypt(c.getString(3), VaultCrypto.aad(siteId, uid, "account"));
                String pwd = VaultCrypto.decrypt(c.getString(4), VaultCrypto.aad(siteId, uid, "password"));
                char[] chars = pwd.toCharArray();
                pwd = null;
                return new Credential(accountId, siteId, label, acc, chars);
            } catch (VaultCrypto.CryptoException e) {
                throw new VaultException(e.getMessage());
            }
        } catch (VaultException e) {
            throw e;
        } catch (Throwable t) {
            throw new VaultException("读取凭据失败：" + t.getClass().getSimpleName());
        }
    }

    private static ContentValues touchSite(long siteId) {
        ContentValues cv = new ContentValues();
        cv.put("updated_at", System.currentTimeMillis());
        return cv;
    }

    private static String checkLabel(String label) throws VaultException {
        String lb = label == null ? "" : label.trim();
        if (lb.length() > MAX_LABEL) throw new VaultException("备注名不能超过 " + MAX_LABEL + " 个字");
        return lb.isEmpty() ? "账号" : lb;
    }

    private static String checkAccount(String account) throws VaultException {
        if (account == null) throw new VaultException("请输入登录账号");
        String acc = account.trim();
        if (acc.isEmpty()) throw new VaultException("请输入登录账号");
        if (acc.length() > MAX_ACCOUNT) throw new VaultException("登录账号不能超过 " + MAX_ACCOUNT + " 个字符");
        return acc;
    }

    private static void checkPassword(String password, boolean required) throws VaultException {
        if (password == null || password.isEmpty()) {
            if (required) throw new VaultException("请输入密码");
            return;
        }
        if (password.length() > MAX_PASSWORD) throw new VaultException("密码不能超过 " + MAX_PASSWORD + " 个字符");
    }
}