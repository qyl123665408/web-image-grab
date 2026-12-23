package com.doubao.imagegrab;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;

/**
 * 账号管家访问门槛（v1.11.0）：每次打开/回到前台都调用系统锁屏验证，不保存验证结果。
 * - Android 10+（API 29+）：系统 BiometricPrompt，允许指纹/面容 + 系统锁屏密码/图案/PIN
 * - Android 9（API 28）：系统 BiometricPrompt，失败或选择“使用锁屏密码”时回退 KeyguardManager
 * - Android 8.0/8.1（API 26–27）：KeyguardManager 系统锁屏验证
 * 设备没有安全锁屏时拒绝并引导先去设置锁屏。
 */
public class VaultAuth {

    public static final int REQ_KEYGUARD = 9101;

    public interface Callback {
        void onSuccess();
        void onCancel();
        void onFailed(String message);
        void onNoLock();
    }

    private final Activity activity;
    private Callback pendingCallback;
    private boolean inProgress = false;
    private boolean keyguardLaunched = false;
    private Object promptObj;
    private CancellationSignal cancellationSignal;

    public VaultAuth(Activity activity) {
        this.activity = activity;
    }

    public boolean isInProgress() {
        return inProgress;
    }

    public static boolean isDeviceSecure(Context ctx) {
        try {
            KeyguardManager km = (KeyguardManager) ctx.getSystemService(Context.KEYGUARD_SERVICE);
            return km != null && km.isDeviceSecure();
        } catch (Throwable t) {
            return false;
        }
    }

    public void authenticate(String title, String subtitle, Callback cb) {
        if (inProgress) return;
        if (!isDeviceSecure(activity)) {
            if (cb != null) cb.onNoLock();
            return;
        }
        inProgress = true;
        keyguardLaunched = false;
        pendingCallback = cb;
        if (Build.VERSION.SDK_INT >= 29) {
            startBiometric29(title, subtitle);
        } else if (Build.VERSION.SDK_INT == 28) {
            startBiometric28(title, subtitle);
        } else {
            startKeyguard();
        }
    }

    private void startBiometric29(String title, String subtitle) {
        try {
            BiometricPrompt.Builder b = new BiometricPrompt.Builder(activity)
                    .setTitle(title)
                    .setSubtitle(subtitle);
            if (Build.VERSION.SDK_INT >= 30) {
                b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK
                        | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
            } else {
                b.setDeviceCredentialAllowed(true);
            }
            BiometricPrompt prompt = b.build();
            promptObj = prompt;
            cancellationSignal = new CancellationSignal();
            prompt.authenticate(cancellationSignal, activity.getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                            finishSuccess();
                        }

                        @Override
                        public void onAuthenticationError(int errorCode, CharSequence errString) {
                            if (!inProgress) return;
                            if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                                    || errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED) {
                                finishCancel();
                            } else if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS
                                    || errorCode == BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT
                                    || errorCode == BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE) {
                                // 没有可用生物识别时回退系统锁屏凭据
                                promptObj = null;
                                startKeyguard();
                            } else {
                                finishFailed("系统验证未通过，请重试");
                            }
                        }
                    });
        } catch (Throwable t) {
            // 某些定制系统在 API 29 上 BiometricPrompt 异常时回退系统锁屏验证
            promptObj = null;
            startKeyguard();
        }
    }

    private void startBiometric28(String title, String subtitle) {
        try {
            BiometricPrompt prompt = new BiometricPrompt.Builder(activity)
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setNegativeButton("使用锁屏密码", activity.getMainExecutor(),
                            new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialog, int which) {
                                    if (!inProgress) return;
                                    promptObj = null;
                                    startKeyguard();
                                }
                            })
                    .build();
            promptObj = prompt;
            cancellationSignal = new CancellationSignal();
            prompt.authenticate(cancellationSignal, activity.getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                            finishSuccess();
                        }

                        @Override
                        public void onAuthenticationError(int errorCode, CharSequence errString) {
                            if (!inProgress) return;
                            if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED
                                    || errorCode == BiometricPrompt.BIOMETRIC_ERROR_CANCELED) {
                                if (!keyguardLaunched) finishCancel();
                            } else {
                                // 无可用指纹/选择了使用锁屏密码/验证锁定等情况，回退系统锁屏凭据
                                promptObj = null;
                                startKeyguard();
                            }
                        }
                    });
        } catch (Throwable t) {
            promptObj = null;
            startKeyguard();
        }
    }

    private void startKeyguard() {
        if (keyguardLaunched || !inProgress) return;
        try {
            KeyguardManager km = (KeyguardManager) activity.getSystemService(Context.KEYGUARD_SERVICE);
            if (km == null) {
                finishNoLock();
                return;
            }
            Intent intent = km.createConfirmDeviceCredentialIntent("验证身份", "访问账号管家");
            if (intent == null) {
                finishNoLock();
                return;
            }
            keyguardLaunched = true;
            activity.startActivityForResult(intent, REQ_KEYGUARD);
        } catch (Throwable t) {
            finishFailed("无法打开系统锁屏验证，请重试");
        }
    }

    /** Activity.onActivityResult 中调用。 */
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_KEYGUARD) return;
        if (!inProgress) return;
        if (resultCode == Activity.RESULT_OK) finishSuccess();
        else finishCancel();
    }

    private void finishSuccess() {
        Callback cb = pendingCallback;
        clear();
        if (cb != null) cb.onSuccess();
    }

    private void finishCancel() {
        Callback cb = pendingCallback;
        clear();
        if (cb != null) cb.onCancel();
    }

    private void finishFailed(String msg) {
        Callback cb = pendingCallback;
        clear();
        if (cb != null) cb.onFailed(msg);
    }

    private void finishNoLock() {
        Callback cb = pendingCallback;
        clear();
        if (cb != null) cb.onNoLock();
    }

    private void clear() {
        inProgress = false;
        keyguardLaunched = false;
        pendingCallback = null;
        promptObj = null;
        cancellationSignal = null;
    }

    public void cancelPending() {
        if (cancellationSignal != null) {
            try {
                cancellationSignal.cancel();
            } catch (Throwable ignored) {
            }
        }
        clear();
    }
}