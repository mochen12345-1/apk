package com.viaimgdloader55;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Set;

/**
 * 密码管理对话框
 * 查看已保存的账号密码，显示/隐藏密码，删除
 */
public class PasswordManageDialog {

    private final Context context;
    private final PasswordManager passwordManager;
    private android.app.Dialog dialog;

    public PasswordManageDialog(Context context, PasswordManager passwordManager) {
        this.context = context;
        this.passwordManager = passwordManager;
    }

    public void show() {
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#1a1a2e"));
        root.setPadding(dp(16), dp(16), dp(16), dp(16));

        // 标题
        TextView title = new TextView(context);
        title.setText("🔐 密码管理");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, dp(16));
        root.addView(title, ViewGroup.LayoutParams.MATCH_PARENT, dp(36));

        ScrollView scroll = new ScrollView(context);
        LinearLayout listLayout = new LinearLayout(context);
        listLayout.setOrientation(LinearLayout.VERTICAL);

        Set<String> domains = passwordManager.getSavedDomains();
        if (domains == null || domains.isEmpty()) {
            TextView empty = new TextView(context);
            empty.setText("暂无保存的密码\n\n登录网站后提交表单会自动保存");
            empty.setTextColor(Color.parseColor("#888888"));
            empty.setTextSize(14);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(30), 0, dp(30));
            listLayout.addView(empty, ViewGroup.LayoutParams.MATCH_PARENT, dp(120));
        } else {
            for (String domain : domains) {
                listLayout.addView(createCredentialCard(domain));
            }
        }

        scroll.addView(listLayout, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // 底部按钮
        LinearLayout bottomBar = new LinearLayout(context);
        bottomBar.setOrientation(LinearLayout.HORIZONTAL);
        bottomBar.setGravity(Gravity.CENTER);
        bottomBar.setPadding(0, dp(12), 0, 0);

        Button btnClose = new Button(context);
        btnClose.setText("关闭");
        btnClose.setTextColor(Color.WHITE);
        btnClose.setTextSize(14);
        GradientDrawable closeBg = new GradientDrawable();
        closeBg.setColor(Color.parseColor("#667eea"));
        closeBg.setCornerRadius(dp(20));
        btnClose.setBackgroundDrawable(closeBg);
        btnClose.setPadding(dp(24), dp(8), dp(24), dp(8));
        btnClose.setOnClickListener(v -> {
            if (dialog != null) dialog.dismiss();
        });
        bottomBar.addView(btnClose);

        if (domains != null && !domains.isEmpty()) {
            Button btnClear = new Button(context);
            btnClear.setText("清除全部");
            btnClear.setTextColor(Color.WHITE);
            btnClear.setTextSize(14);
            GradientDrawable clearBg = new GradientDrawable();
            clearBg.setColor(Color.parseColor("#c62828"));
            clearBg.setCornerRadius(dp(20));
            btnClear.setBackgroundDrawable(clearBg);
            btnClear.setPadding(dp(16), dp(8), dp(16), dp(8));
            btnClear.setLayoutParams(new ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            ((ViewGroup.MarginLayoutParams) btnClear.getLayoutParams()).leftMargin = dp(12);
            btnClear.setOnClickListener(v -> {
                new AlertDialog.Builder(context)
                    .setTitle("确认清除")
                    .setMessage("将删除所有保存的密码，确定吗？")
                    .setPositiveButton("确定", (d, w) -> {
                        passwordManager.clearAll();
                        Toast.makeText(context, "已清除所有密码", Toast.LENGTH_SHORT).show();
                        d.dismiss();
                        dialog.dismiss();
                        show(); // 刷新
                    })
                    .setNegativeButton("取消", null)
                    .show();
            });
            bottomBar.addView(btnClear);
        }

        root.addView(bottomBar, ViewGroup.LayoutParams.MATCH_PARENT, dp(44));

        builder.setView(root);
        dialog = builder.create();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        }
        dialog.show();
    }

    private View createCredentialCard(String domain) {
        PasswordManager.SavedCredentials creds = passwordManager.getCredentials(domain);
        if (creds == null) return new View(context);

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        card.setBackgroundDrawable(createCardBg());
        card.setLayoutParams(new ViewGroup.MarginLayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ((ViewGroup.MarginLayoutParams) card.getLayoutParams()).bottomMargin = dp(8);

        // 域名
        TextView domainTv = new TextView(context);
        domainTv.setText("🌐 " + domain);
        domainTv.setTextColor(Color.parseColor("#667eea"));
        domainTv.setTextSize(14);
        domainTv.setPadding(0, 0, 0, dp(4));
        card.addView(domainTv);

        // 账号行
        LinearLayout userRow = new LinearLayout(context);
        userRow.setOrientation(LinearLayout.HORIZONTAL);
        userRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView userLabel = new TextView(context);
        userLabel.setText("账号: ");
        userLabel.setTextColor(Color.parseColor("#aaaaaa"));
        userLabel.setTextSize(12);
        userRow.addView(userLabel);

        TextView userVal = new TextView(context);
        userVal.setText(creds.usernameValue);
        userVal.setTextColor(Color.WHITE);
        userVal.setTextSize(13);
        userRow.addView(userVal, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        Button copyUser = new Button(context);
        copyUser.setText("复制");
        copyUser.setTextSize(10);
        copyUser.setTextColor(Color.parseColor("#aaaaaa"));
        copyUser.setBackgroundDrawable(null);
        copyUser.setPadding(dp(6), dp(2), dp(6), dp(2));
        copyUser.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    context.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("user", creds.usernameValue));
            Toast.makeText(context, "已复制账号", Toast.LENGTH_SHORT).show();
        });
        userRow.addView(copyUser);

        card.addView(userRow);

        // 密码行（可显示/隐藏）
        LinearLayout pwdRow = new LinearLayout(context);
        pwdRow.setOrientation(LinearLayout.HORIZONTAL);
        pwdRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView pwdLabel = new TextView(context);
        pwdLabel.setText("密码: ");
        pwdLabel.setTextColor(Color.parseColor("#aaaaaa"));
        pwdLabel.setTextSize(12);
        pwdRow.addView(pwdLabel);

        final boolean[] pwdVisible = {false};
        String masked = creds.passwordValue.replaceAll(".", "●");
        TextView pwdVal = new TextView(context);
        pwdVal.setText(masked);
        pwdVal.setTextColor(Color.WHITE);
        pwdVal.setTextSize(13);
        pwdRow.addView(pwdVal, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        // 显示/隐藏按钮
        Button togglePwd = new Button(context);
        togglePwd.setText("👁");
        togglePwd.setTextSize(12);
        togglePwd.setTextColor(Color.parseColor("#aaaaaa"));
        togglePwd.setBackgroundDrawable(null);
        togglePwd.setPadding(dp(4), dp(2), dp(4), dp(2));
        togglePwd.setOnClickListener(v -> {
            pwdVisible[0] = !pwdVisible[0];
            pwdVal.setText(pwdVisible[0] ? creds.passwordValue : masked);
        });
        pwdRow.addView(togglePwd);

        // 复制密码
        Button copyPwd = new Button(context);
        copyPwd.setText("复制");
        copyPwd.setTextSize(10);
        copyPwd.setTextColor(Color.parseColor("#aaaaaa"));
        copyPwd.setBackgroundDrawable(null);
        copyPwd.setPadding(dp(4), dp(2), dp(4), dp(2));
        copyPwd.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    context.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("pwd", creds.passwordValue));
            Toast.makeText(context, "已复制密码", Toast.LENGTH_SHORT).show();
        });
        pwdRow.addView(copyPwd);

        // 删除按钮
        Button delBtn = new Button(context);
        delBtn.setText("🗑");
        delBtn.setTextSize(14);
        delBtn.setTextColor(Color.parseColor("#ef5350"));
        delBtn.setBackgroundDrawable(null);
        delBtn.setPadding(dp(4), dp(2), dp(4), dp(2));
        delBtn.setOnClickListener(v -> {
            new AlertDialog.Builder(context)
                .setTitle("删除密码")
                .setMessage("删除 " + domain + " 的登录信息？")
                .setPositiveButton("删除", (d, w) -> {
                    passwordManager.deleteCredentials(domain, creds.usernameField);
                    Toast.makeText(context, "已删除", Toast.LENGTH_SHORT).show();
                    d.dismiss();
                    dialog.dismiss();
                    show(); // 刷新
                })
                .setNegativeButton("取消", null)
                .show();
        });
        pwdRow.addView(delBtn);
        card.addView(pwdRow);

        return card;
    }

    private GradientDrawable createCardBg() {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor("#16213e"));
        gd.setCornerRadius(dp(8));
        return gd;
    }

    private int dp(int dp) {
        return (int) (dp * context.getResources().getDisplayMetrics().density + 0.5f);
    }
}
