package com.doubao.imagegrab;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.KeyStore;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 账号管家凭据加密（v1.11.0）。
 * 使用 Android Keystore 中的 AES-256-GCM 密钥，密钥不离开 Keystore，不写入 SharedPreferences 或文件。
 * 每条密文使用随机 IV，密文格式：v1:Base64(IV):Base64(ciphertext+tag)；
 * AAD 绑定站点与账号记录标识（siteId / accountUid / 字段名），防止记录之间互相替换。
 */
public final class VaultCrypto {

    public static final int CIPHER_VERSION = 1;
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "wig_vault_aes256_gcm_v1";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_BITS = 128;
    private static final String VERSION_PREFIX = "v1:";

    private VaultCrypto() {
    }

    public static class CryptoException extends Exception {
        public CryptoException(String message) {
            super(message);
        }

        public CryptoException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static String aad(long siteId, String accountUid, String field) {
        return "v1|site=" + siteId + "|account=" + accountUid + "|field=" + field;
    }

    private static SecretKey getOrCreateKey() throws CryptoException {
        try {
            KeyStore ks = KeyStore.getInstance(KEYSTORE);
            ks.load(null);
            if (ks.containsAlias(KEY_ALIAS)) {
                Key k = ks.getKey(KEY_ALIAS, null);
                if (k instanceof SecretKey) return (SecretKey) k;
                throw new CryptoException("系统密钥类型异常，无法读取已保存的账号密码");
            }
            KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
            KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(
                    KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build();
            kg.init(spec);
            return kg.generateKey();
        } catch (CryptoException e) {
            throw e;
        } catch (Throwable t) {
            throw new CryptoException("无法初始化系统加密密钥，请重试", t);
        }
    }

    public static String encrypt(String plain, String aad) throws CryptoException {
        if (plain == null) throw new CryptoException("待保存内容为空");
        try {
            SecretKey key = getOrCreateKey();
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key);
            if (aad != null) cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            byte[] iv = cipher.getIV();
            if (iv == null || iv.length < 12) throw new CryptoException("加密 IV 生成失败");
            byte[] ct = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            return VERSION_PREFIX
                    + Base64.encodeToString(iv, Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(ct, Base64.NO_WRAP);
        } catch (CryptoException e) {
            throw e;
        } catch (Throwable t) {
            throw new CryptoException("保存凭据时加密失败，请重试", t);
        }
    }

    public static String decrypt(String encrypted, String aad) throws CryptoException {
        if (encrypted == null || !encrypted.startsWith(VERSION_PREFIX)) {
            throw new CryptoException("凭据格式无效或版本不受支持，可删除该条目后重新添加");
        }
        String body = encrypted.substring(VERSION_PREFIX.length());
        int sep = body.indexOf(':');
        if (sep <= 0 || sep >= body.length() - 1) {
            throw new CryptoException("凭据格式无效，可删除该条目后重新添加");
        }
        try {
            byte[] iv = Base64.decode(body.substring(0, sep), Base64.NO_WRAP);
            byte[] ct = Base64.decode(body.substring(sep + 1), Base64.NO_WRAP);
            if (iv.length < 12 || ct.length < 16) {
                throw new CryptoException("凭据数据不完整，可删除该条目后重新添加");
            }
            SecretKey key = getOrCreateKey();
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            if (aad != null) cipher.updateAAD(aad.getBytes(StandardCharsets.UTF_8));
            byte[] plain = cipher.doFinal(ct);
            String value = new String(plain, StandardCharsets.UTF_8);
            java.util.Arrays.fill(plain, (byte) 0);
            return value;
        } catch (CryptoException e) {
            throw e;
        } catch (Throwable t) {
            // 不把密文、明文或底层异常信息放进用户提示
            throw new CryptoException("无法解密该条目，请确认系统密钥未丢失；可删除后重新添加", t);
        }
    }

    /** 仅供测试或诊断：不返回任何密钥内容。 */
    public static String randomRequestKey() {
        byte[] b = new byte[12];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder("__wig_lh_");
        for (byte x : b) sb.append(Integer.toHexString((x & 0xff) | 0x100).substring(1));
        return sb.toString();
    }
}