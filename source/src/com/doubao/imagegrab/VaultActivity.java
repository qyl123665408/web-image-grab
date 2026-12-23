package com.doubao.imagegrab;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewStructure;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * 账号管家（v1.11.0；v1.11.1 起不要求系统锁屏验证）。
 * - 窗口 FLAG_SECURE，禁止截图与最近任务缩略图
 * - 打开即可管理网站与账号；离开页面回来不重新验证、不关闭正在填写的表单
 * - 密码只写入 Keystore AES-GCM 加密库；编辑账号时密码留空表示不修改，不回显旧密码
 * - 账号 / 密码输入框完全退出系统自动填充，避免弹出系统密码管理器与无关账号
 */
public class VaultActivity extends Activity {

    public static final String EXTRA_PREFILL_URL = "prefill_url";
    public static final String EXTRA_PREFILL_NAME = "prefill_name";

    private VaultStore store;
    private LinearLayout bodyContainer;
    private TextView headerTitleTv;
    private long openSiteId = 0;

    private boolean prefillHandled = false;
    private String prefillUrl = "";
    private String prefillName = "";

    private AlertDialog activeDialog;
    private EditText activePasswordEdit;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        store = new VaultStore(this);
        Intent it = getIntent();
        if (it != null) {
            prefillUrl = it.getStringExtra(EXTRA_PREFILL_URL);
            prefillName = it.getStringExtra(EXTRA_PREFILL_NAME);
            if (prefillUrl == null) prefillUrl = "";
            if (prefillName == null) prefillName = "";
        }
        buildUnlockedUi();
        handlePrefillOnce();
        render();
    }

    @Override
    public void onBackPressed() {
        if (openSiteId != 0) {
            openSiteId = 0;
            render();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        dismissActiveDialog();
        if (store != null) store.close();
        super.onDestroy();
    }

    private void dismissActiveDialog() {
        if (activePasswordEdit != null) {
            activePasswordEdit.setText("");
            activePasswordEdit = null;
        }
        if (activeDialog != null) {
            try {
                activeDialog.dismiss();
            } catch (Throwable ignored) {
            }
            activeDialog = null;
        }
    }

    // ==================== 主界面 ====================

    private void buildUnlockedUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0D0D0F);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(0xFF1C1C1E);
        top.setPadding(dp(14), dp(10), dp(10), dp(10));
        headerTitleTv = new TextView(this);
        headerTitleTv.setText("账号管家");
        headerTitleTv.setTextColor(Color.WHITE);
        headerTitleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        headerTitleTv.getPaint().setFakeBoldText(true);
        top.addView(headerTitleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button close = mkBtn("关闭");
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        top.addView(close, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        root.addView(top, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setBackgroundColor(0xFF0D0D0F);
        bodyContainer = new LinearLayout(this);
        bodyContainer.setOrientation(LinearLayout.VERTICAL);
        bodyContainer.setPadding(dp(14), dp(14), dp(14), dp(24));
        sv.addView(bodyContainer, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private void handlePrefillOnce() {
        if (prefillHandled) return;
        prefillHandled = true;
        final String url = prefillUrl == null ? "" : prefillUrl.trim();
        final String name = prefillName == null ? "" : prefillName.trim();
        if (url.isEmpty()) return;
        final String host = VaultStore.hostFromWebUrl(url);
        if (host == null) return;
        try {
            VaultStore.Site existing = store.findSiteByHost(host);
            if (existing != null) {
                openSiteId = existing.id;
                toast("该网站已收录");
                return;
            }
        } catch (VaultStore.VaultException e) {
            toast(e.getMessage());
            return;
        }
        String defaultName = name.isEmpty() || name.length() > VaultStore.MAX_SITE_NAME ? host : name;
        bodyContainer.post(new Runnable() {
            @Override
            public void run() {
                if (!isFinishing() && openSiteId == 0) {
                    showSiteDialog(null, defaultName, url);
                }
            }
        });
    }

    private void render() {
        if (bodyContainer == null) return;
        dismissActiveDialog();
        bodyContainer.removeAllViews();
        if (openSiteId > 0) renderDetail(); else renderSiteList();
    }

    private void renderSiteList() {
        headerTitleTv.setText("账号管家");
        List<VaultStore.Site> sites;
        try {
            sites = store.listSites();
        } catch (VaultStore.VaultException e) {
            addText(bodyContainer, e.getMessage(), 0xFFFF6B6B, 14);
            return;
        }

        Button add = mkBtn("＋ 添加网站");
        add.setTextColor(Color.WHITE);
        add.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        add.setBackground(roundBg(0xFF0A84FF, 10));
        add.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSiteDialog(null, "", "");
            }
        });
        bodyContainer.addView(add, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)));

        TextView tip = addText(bodyContainer,
                "账号与密码使用系统密钥（Android Keystore AES-256-GCM）加密保存在本机；输入框已关闭系统自动填充，不会弹出手机里其他应用的保存密码。",
                0xFF8E8E93, 12);
        LinearLayout.LayoutParams tlp = (LinearLayout.LayoutParams) tip.getLayoutParams();
        tlp.topMargin = dp(10);

        if (sites.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("还没有网站\n点上方“添加网站”收录一个站点，再为它添加账号和密码。");
            empty.setTextColor(0xFF9A9AA0);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(0, 1.3f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(70);
            bodyContainer.addView(empty, lp);
            return;
        }

        LinearLayout.LayoutParams firstLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        firstLp.topMargin = dp(14);
        boolean first = true;
        for (final VaultStore.Site s : sites) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(roundBg(0xFF232326, 12));
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            card.setClickable(true);
            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openSiteId = s.id;
                    render();
                }
            });

            LinearLayout row1 = new LinearLayout(this);
            row1.setOrientation(LinearLayout.HORIZONTAL);
            row1.setGravity(Gravity.CENTER_VERTICAL);
            TextView nameTv = new TextView(this);
            nameTv.setText(s.name);
            nameTv.setTextColor(Color.WHITE);
            nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            nameTv.getPaint().setFakeBoldText(true);
            row1.addView(nameTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView countTv = new TextView(this);
            countTv.setText(s.accountCount + " 个账号");
            countTv.setTextColor(0xFF64D2FF);
            countTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            row1.addView(countTv);
            card.addView(row1);

            TextView hostTv = new TextView(this);
            hostTv.setText(s.host);
            hostTv.setTextColor(0xFFB0B0B5);
            hostTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = dp(4);
            card.addView(hostTv, hlp);

            TextView supportTv = new TextView(this);
            boolean supported = SiteAdapters.isSupported(s.host);
            supportTv.setText(supported
                    ? "支持一键切换（通用「我的」页文字识别，仅 HTTPS）"
                    : "自动登录暂未适配");
            supportTv.setTextColor(supported ? 0xFF6EE7B7 : 0xFF9A9AA0);
            supportTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(6);
            card.addView(supportTv, slp);

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (first) {
                clp.topMargin = 0;
                first = false;
            } else {
                clp.topMargin = dp(10);
            }
            bodyContainer.addView(card, clp);
        }
    }

    private void renderDetail() {
        VaultStore.Site site;
        try {
            site = store.getSite(openSiteId);
        } catch (VaultStore.VaultException e) {
            openSiteId = 0;
            renderSiteList();
            return;
        }
        if (site == null) {
            openSiteId = 0;
            renderSiteList();
            return;
        }
        final VaultStore.Site fSite = site;
        headerTitleTv.setText("账号管家");

        LinearLayout headRow = new LinearLayout(this);
        headRow.setOrientation(LinearLayout.HORIZONTAL);
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        Button back = mkBtn("← 返回");
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSiteId = 0;
                render();
            }
        });
        headRow.addView(back, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        TextView title = new TextView(this);
        title.setText(site.name + "（" + site.host + "）");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        title.getPaint().setFakeBoldText(true);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = dp(8);
        tlp.rightMargin = dp(8);
        headRow.addView(title, tlp);
        Button edit = mkBtn("编辑");
        edit.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSiteDialog(fSite, fSite.name, fSite.homepageUrl);
            }
        });
        headRow.addView(edit, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)));
        bodyContainer.addView(headRow);

        boolean supported = SiteAdapters.isSupported(site.host);
        TextView sub = addText(bodyContainer, supported
                        ? "支持「我的」页一键切换账号（通用文字识别，仅 HTTPS 页面）\n主页：" + site.homepageUrl
                        : "自动登录暂未适配（仍可录入账号）\n主页：" + site.homepageUrl,
                supported ? 0xFF6EE7B7 : 0xFF9A9AA0, 12);
        LinearLayout.LayoutParams subLp = (LinearLayout.LayoutParams) sub.getLayoutParams();
        subLp.topMargin = dp(10);

        Button addAcc = mkBtn("＋ 添加账号");
        addAcc.setTextColor(Color.WHITE);
        addAcc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        addAcc.setBackground(roundBg(0xFF0A84FF, 10));
        addAcc.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAccountDialog(fSite, null);
            }
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46));
        alp.topMargin = dp(14);
        bodyContainer.addView(addAcc, alp);

        List<VaultStore.Account> accounts;
        try {
            accounts = store.listAccounts(site.id);
        } catch (VaultStore.VaultException e) {
            addText(bodyContainer, e.getMessage(), 0xFFFF6B6B, 14);
            accounts = null;
        }

        if (accounts != null && accounts.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("这个网站还没有账号\n点上方“添加账号”保存登录账号和密码。");
            empty.setTextColor(0xFF9A9AA0);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(0, 1.3f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = dp(44);
            bodyContainer.addView(empty, lp);
        } else if (accounts != null) {
            LinearLayout.LayoutParams firstLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            firstLp.topMargin = dp(12);
            for (int i = 0; i < accounts.size(); i++) {
                final VaultStore.Account a = accounts.get(i);
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(roundBg(0xFF232326, 12));
                card.setPadding(dp(14), dp(10), dp(10), dp(10));

                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout texts = new LinearLayout(this);
                texts.setOrientation(LinearLayout.VERTICAL);
                TextView labelTv = new TextView(this);
                labelTv.setText(a.label);
                labelTv.setTextColor(Color.WHITE);
                labelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                labelTv.getPaint().setFakeBoldText(true);
                texts.addView(labelTv);
                TextView accTv = new TextView(this);
                accTv.setText(a.account);
                accTv.setTextColor(a.decryptFailed ? 0xFFFF6B6B : 0xFFB8B8BD);
                accTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                LinearLayout.LayoutParams accLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                accLp.topMargin = dp(3);
                texts.addView(accTv, accLp);
                row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                Button editBtn = mkBtn("编辑");
                editBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                editBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (a.decryptFailed) {
                            toast("该条目无法解密，请删除后重新添加");
                            return;
                        }
                        showAccountDialog(fSite, a);
                    }
                });
                row.addView(editBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));

                Button delBtn = mkBtn("删除");
                delBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                delBtn.setTextColor(0xFFFF6B6B);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
                dlp.leftMargin = dp(6);
                delBtn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        confirmDeleteAccount(fSite, a);
                    }
                });
                row.addView(delBtn, dlp);
                card.addView(row);

                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.topMargin = i == 0 ? firstLp.topMargin : dp(8);
                bodyContainer.addView(card, clp);
            }
        }

        Button delSite = mkBtn("删除这个网站");
        delSite.setTextColor(0xFFFF6B6B);
        delSite.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        delSite.setBackground(roundBg(0xFF2A1C1E, 10));
        delSite.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmDeleteSite(fSite);
            }
        });
        LinearLayout.LayoutParams dslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        dslp.topMargin = dp(28);
        bodyContainer.addView(delSite, dslp);
    }

    // ==================== 站点表单 ====================

    private void showSiteDialog(final VaultStore.Site editing, String initName, String initUrl) {
        dismissActiveDialog();
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(6));

        EditText nameEt = mkInput("网站名称（例如 星空社区）", InputType.TYPE_CLASS_TEXT, false);
        nameEt.setText(initName == null ? "" : initName);
        form.addView(nameEt);

        EditText urlEt = mkInput("网址（例如 https://example.com）", InputType.TYPE_TEXT_VARIATION_URI, false);
        urlEt.setSingleLine(true);
        urlEt.setText(initUrl == null ? "" : initUrl);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        ulp.topMargin = dp(10);
        form.addView(urlEt, ulp);

        TextView errTv = new TextView(this);
        errTv.setTextColor(0xFFFF6B6B);
        errTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        errTv.setVisibility(View.GONE);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = dp(8);
        form.addView(errTv, elp);

        TextView tip = new TextView(this);
        tip.setText("支持 http:// 与 https:// 收录；带密码的自动登录只在 HTTPS 页面启用。主机名相同的网站不会重复收录。");
        tip.setTextColor(0xFF9A9AA0);
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = dp(8);
        form.addView(tip, tlp);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(editing == null ? "添加网站" : "编辑网站")
                .setView(form)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .create();
        activeDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                if (activeDialog == dialog) activeDialog = null;
            }
        });
        dialog.show();
        hardenDialog(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String name = nameEt.getText().toString();
                String url = urlEt.getText().toString();
                try {
                    if (editing == null) {
                        VaultStore.Site s = store.addSite(name, url);
                        dialog.dismiss();
                        openSiteId = s.id;
                        render();
                        toast("已收录网站：" + s.name);
                    } else {
                        VaultStore.Site s = store.updateSite(editing.id, name, url);
                        dialog.dismiss();
                        openSiteId = s.id;
                        render();
                        toast("已保存网站");
                    }
                } catch (VaultStore.DuplicateSiteException dup) {
                    dialog.dismiss();
                    openSiteId = dup.existingId;
                    render();
                    toast(dup.getMessage());
                } catch (VaultStore.VaultException e) {
                    errTv.setText(e.getMessage());
                    errTv.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    // ==================== 账号表单 ====================

    private void showAccountDialog(final VaultStore.Site site, final VaultStore.Account editing) {
        dismissActiveDialog();
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(20), dp(8), dp(20), dp(6));

        EditText labelEt = mkInput("备注名（选填，例如主账号）", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, false);
        if (editing != null) labelEt.setText(editing.label);
        form.addView(labelEt);

        final EditText accountEt = mkInput("登录账号（手机号 / 邮箱 / 用户名）", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, false);
        accountEt.setSingleLine(true);
        if (editing != null) accountEt.setText(editing.account);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        alp.topMargin = dp(10);
        form.addView(accountEt, alp);

        // 不声明为系统密码输入类型：仅用 PasswordTransformationMethod 遮蔽显示，
        // 彻底避免系统密码管理器 / 自动填充在点输入框时弹出「保存的密码 / 其他账号」和生物验证。
        final EditText pwdEt = mkInput(editing == null ? "密码（必填）" : "新密码（留空表示不修改）",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, true);
        pwdEt.setSingleLine(true);
        pwdEt.setSaveEnabled(false);
        pwdEt.setTransformationMethod(PasswordTransformationMethod.getInstance());
        pwdEt.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        plp.topMargin = dp(10);
        form.addView(pwdEt, plp);
        activePasswordEdit = pwdEt;

        CheckBox showPwd = new CheckBox(this);
        showPwd.setText("显示密码");
        showPwd.setTextColor(0xFFB8B8BD);
        showPwd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        showPwd.setOnCheckedChangeListener(new android.widget.CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(android.widget.CompoundButton buttonView, boolean isChecked) {
                int start = pwdEt.getSelectionStart();
                int end = pwdEt.getSelectionEnd();
                if (isChecked) {
                    pwdEt.setTransformationMethod(null);
                } else {
                    pwdEt.setTransformationMethod(PasswordTransformationMethod.getInstance());
                }
                pwdEt.setSelection(Math.max(0, Math.min(start, pwdEt.length())),
                        Math.max(0, Math.min(end, pwdEt.length())));
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(4);
        form.addView(showPwd, slp);

        if (editing != null) {
            TextView tip = new TextView(this);
            tip.setText("已保存的密码不会回显；留空保持原密码，输入新密码才会替换。");
            tip.setTextColor(0xFF9A9AA0);
            tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = dp(8);
            form.addView(tip, tlp);
        }

        TextView errTv = new TextView(this);
        errTv.setTextColor(0xFFFF6B6B);
        errTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        errTv.setVisibility(View.GONE);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = dp(8);
        form.addView(errTv, elp);

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(editing == null ? "添加账号" : "编辑账号")
                .setView(form)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null)
                .create();
        activeDialog = dialog;
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                pwdEt.setText("");
                if (activePasswordEdit == pwdEt) activePasswordEdit = null;
                if (activeDialog == dialog) activeDialog = null;
            }
        });
        dialog.show();
        hardenDialog(dialog);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String label = labelEt.getText().toString();
                String account = accountEt.getText().toString();
                String pwd = pwdEt.getText().toString();
                try {
                    if (editing == null) {
                        store.addAccount(site.id, label, account, pwd);
                        toast("已保存账号");
                    } else {
                        store.updateAccount(editing.id, label, account, pwd.isEmpty() ? null : pwd);
                        toast("已保存账号");
                    }
                    pwdEt.setText("");
                    dialog.dismiss();
                    render();
                } catch (VaultStore.VaultException e) {
                    errTv.setText(e.getMessage());
                    errTv.setVisibility(View.VISIBLE);
                }
            }
        });
    }

    /** 密码表单对话框：禁止截图/录屏，也禁止系统自动填充与 Google 密码管理器保存提示。 */
    private void hardenDialog(AlertDialog dialog) {
        try {
            Window w = dialog.getWindow();
            if (w != null) {
                w.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
                View decor = w.getDecorView();
                if (decor != null) {
                    decor.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private void confirmDeleteAccount(final VaultStore.Site site, final VaultStore.Account a) {
        new AlertDialog.Builder(this)
                .setTitle("删除账号")
                .setMessage("确定删除「" + a.label + "」吗？删除后无法恢复。")
                .setPositiveButton("删除", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        try {
                            store.deleteAccount(a.id);
                            render();
                            toast("已删除账号");
                        } catch (VaultStore.VaultException e) {
                            toast(e.getMessage());
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmDeleteSite(final VaultStore.Site site) {
        new AlertDialog.Builder(this)
                .setTitle("删除网站")
                .setMessage("确定删除网站「" + site.name + "」吗？\n\n将同时删除该网站下的 "
                        + site.accountCount + " 个账号，且无法恢复。\n不影响浏览器里的登录状态、浏览记录、书签和已抓图片。")
                .setPositiveButton("删除网站", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        try {
                            store.deleteSite(site.id);
                            openSiteId = 0;
                            render();
                            toast("已删除网站");
                        } catch (VaultStore.VaultException e) {
                            toast(e.getMessage());
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ==================== 小工具 ====================

    private TextView addText(LinearLayout parent, String text, int color, int sp) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setLineSpacing(0, 1.2f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        parent.addView(tv, lp);
        return tv;
    }

    private Button mkBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setPadding(dp(10), 0, dp(10), 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setBackground(roundBg(0xFF2C2C30, 8));
        return b;
    }

    private EditText mkInput(String hint, int inputType, boolean password) {
        NoAutofillEditText et = new NoAutofillEditText(this);
        et.setHint(hint);
        et.setHintTextColor(0xFF8E8E93);
        et.setTextColor(Color.WHITE);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        et.setInputType(inputType);
        et.setSingleLine(true);
        et.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        et.setSaveEnabled(false);
        et.setImeOptions(EditorInfo.IME_ACTION_NEXT
                | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        et.setBackground(roundBg(0xFF2A2A2D, 8));
        et.setPadding(dp(12), dp(10), dp(12), dp(10));
        et.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        return et;
    }

    /**
     * 自定义输入框：不向系统自动填充框架暴露任何字段信息。
     * Android 对密码类型输入框会无视 importantForAutofill=no 继续弹出系统密码库，
     * 因此这里同时从输入类型与 View 自动填充结构两层退出系统自动填充。
     */
    private static class NoAutofillEditText extends EditText {
        NoAutofillEditText(Context c) {
            super(c);
        }

        @Override
        public int getAutofillType() {
            return AUTOFILL_TYPE_NONE;
        }

        @Override
        public void onProvideAutofillStructure(ViewStructure structure, int flags) {
            // 不提供任何自动填充节点信息
        }

        @Override
        public void onProvideAutofillVirtualStructure(ViewStructure structure, int flags) {
            // 不提供任何自动填充节点信息
        }
    }

    private GradientDrawable roundBg(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String s) {
        android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show();
    }
}