package com.wb.tvquiz;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 密码锁页：开机/唤醒/进云视听时弹出，输对 4 位密码才放行云视听。
 * 遥控器方向键在数字键盘移动、确定键输入；也支持遥控器数字键直接输入。
 * 可在本页修改密码；忘了密码用 ADB 广播 com.wb.tvquiz.PW_RESET 重置。
 */
public class LockActivity extends Activity {
    private static final String TAG = "TVQuizLock";
    static final String PREFS = "gate_state";
    static final String KEY_PW = "pw_plain";
    static final String KEY_UNLOCKED = "pw_unlocked";
    private static final String DEFAULT_PW = "1234";
    private static final int PIN_LEN = 4;

    private static final int BG = 0xFF10182A;
    private static final int BTN_OFF = 0xFF1E2C46;
    private static final int BTN_FOCUS = 0xFF2D7FF9;
    private static final int TXT = 0xFFE8EEF8;
    private static final int TXT_DIM = 0xFF8FA3C2;
    private static final int RED = 0xFFFF9A8A;

    private static final int MODE_VERIFY = 0;
    private static final int MODE_CHANGE_OLD = 1;
    private static final int MODE_CHANGE_NEW = 2;
    private static final int MODE_CHANGE_CONFIRM = 3;

    private final Handler handler = new Handler();
    private int mode = MODE_VERIFY;
    private final StringBuilder input = new StringBuilder();
    private String newPin = "";
    private TextView titleView, displayView, hintView;
    private Button firstBtn;

    /** 当前密码（没设过就用默认值并写入）。 */
    static String getPin(Context c) {
        SharedPreferences sp = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String p = sp.getString(KEY_PW, "");
        if (p == null || p.length() != PIN_LEN) {
            p = DEFAULT_PW;
            sp.edit().putString(KEY_PW, p).apply();
        }
        return p;
    }

    /** 本次会话是否已输对密码。 */
    static boolean isUnlocked(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_UNLOCKED, false);
    }

    static void setUnlocked(Context c, boolean v) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_UNLOCKED, v).apply();
    }

    /** 从任意地方拉起密码页。reason 仅用于日志。 */
    public static void show(Context c, String reason) {
        Log.i(TAG, "show lock: " + reason);
        try {
            Intent it = new Intent(c, LockActivity.class);
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            it.putExtra("reason", String.valueOf(reason));
            c.startActivity(it);
        } catch (Throwable t) {
            Log.e(TAG, "show failed", t);
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(dp(40), dp(22), dp(40), dp(16));
        setContentView(root, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT));

        titleView = new TextView(this);
        titleView.setTextColor(TXT);
        titleView.setTextSize(26);
        titleView.setGravity(Gravity.CENTER);
        titleView.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(46)));
        root.addView(titleView);

        // 零反馈：这一格不再显示 ●/— 进度，只留一点高度当间距，不占版面。
        displayView = new TextView(this);
        displayView.setTextColor(TXT);
        displayView.setTextSize(42);
        displayView.setGravity(Gravity.CENTER);
        displayView.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(8)));
        root.addView(displayView);

        hintView = new TextView(this);
        hintView.setTextColor(TXT_DIM);
        hintView.setTextSize(17);
        hintView.setGravity(Gravity.CENTER);
        hintView.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42)));
        root.addView(hintView);

        int[][] rows = {{1, 2, 3}, {4, 5, 6}, {7, 8, 9}, {-2, 0, -1}};
        for (int[] row : rows) {
            LinearLayout lr = new LinearLayout(this);
            lr.setOrientation(LinearLayout.HORIZONTAL);
            lr.setGravity(Gravity.CENTER);
            lr.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(74)));
            for (int v : row) {
                final Button btn = new Button(this);
                btn.setAllCaps(false);
                btn.setTextColor(Color.WHITE);
                btn.setTextSize(24);
                btn.setFocusable(true);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(150), dp(64));
                lp.leftMargin = dp(8);
                lp.rightMargin = dp(8);
                if (v >= 0) btn.setText(String.valueOf(v));
                else if (v == -1) btn.setText("确认");
                else btn.setText("删除");
                final int vv = v;
                btn.setOnClickListener(new View.OnClickListener() {
                    public void onClick(View x) { onKey(vv); }
                });
                // 关键：建出来就统一成深色底。之前只在 onFocusChange 里改背景，
                // 没碰过的键还留着系统默认浅底，看起来就是一片片白块，
                // 反而把「哪些格子已经走过」暴露出来（2026-12-02 用户指出）。
                paint(btn, false);
                btn.setOnFocusChangeListener(new View.OnFocusChangeListener() {
                    public void onFocusChange(View x, boolean f) { paint(btn, f); }
                });
                lr.addView(btn, lp);
                if (v == 1) firstBtn = btn;
            }
            root.addView(lr);
        }

        Button change = new Button(this);
        change.setText("修改密码");
        change.setAllCaps(false);
        change.setTextColor(TXT_DIM);
        change.setTextSize(16);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(200), dp(46));
        cp.topMargin = dp(14);
        change.setLayoutParams(cp);
        // 同样去掉系统浅底和焦点框，否则它也是一块白板
        GradientDrawable cg = new GradientDrawable();
        cg.setColor(BG);
        change.setBackground(cg);
        change.setStateListAnimator(null);
        change.setForeground(null);
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            change.setDefaultFocusHighlightEnabled(false);
        }
        change.setOnClickListener(new View.OnClickListener() {
            public void onClick(View x) {
                mode = MODE_CHANGE_OLD;
                resetInput();
                refresh();
            }
        });
        root.addView(change);

        refresh();
        if (firstBtn != null) firstBtn.requestFocus();
    }

    private void onKey(int v) {
        if (v == -2) {            // 删除
            if (input.length() > 0) {
                input.deleteCharAt(input.length() - 1);
                refreshDisplay();
            }
            return;
        }
        if (v == -1) {            // 确认
            if (input.length() == PIN_LEN) onPinComplete(input.toString());
            else hint("请输入 4 位密码");
            return;
        }
        if (v >= 0 && v <= 9 && input.length() < PIN_LEN) {
            input.append((char) ('0' + v));
            refreshDisplay();
            if (input.length() == PIN_LEN) onPinComplete(input.toString());
        }
    }

    private void onPinComplete(String pin) {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        switch (mode) {
            case MODE_VERIFY:
                if (pin.equals(getPin(this))) {
                    setUnlocked(this, true);
                    try { GateService.notifyPasswordOk(this); } catch (Throwable ignored) {}
                    hint("密码正确，请稍候…");
                    Toast.makeText(this, "密码正确，接着答进门题", Toast.LENGTH_SHORT).show();
                    handler.postDelayed(new Runnable() {
                        public void run() { finish(); }
                    }, 800);
                } else {
                    bad("密码错误，请重试");
                }
                break;
            case MODE_CHANGE_OLD:
                if (pin.equals(getPin(this))) {
                    mode = MODE_CHANGE_NEW;
                    newPin = "";
                    resetInput();
                    refresh();
                } else {
                    bad("当前密码错误");
                }
                break;
            case MODE_CHANGE_NEW:
                newPin = pin;
                mode = MODE_CHANGE_CONFIRM;
                resetInput();
                refresh();
                break;
            case MODE_CHANGE_CONFIRM:
                if (pin.equals(newPin)) {
                    sp.edit().putString(KEY_PW, newPin).apply();
                    setUnlocked(this, true);
                    mode = MODE_VERIFY;
                    newPin = "";
                    resetInput();
                    refresh();
                    hint("密码已修改");
                    Toast.makeText(this, "密码已修改", Toast.LENGTH_SHORT).show();
                } else {
                    mode = MODE_CHANGE_NEW;
                    newPin = "";
                    resetInput();
                    refresh();
                    bad("两次不一致，重新输入新密码");
                }
                break;
        }
    }

    private void resetInput() { input.setLength(0); }

    private void hint(String s) {
        hintView.setText(s);
        hintView.setTextColor(TXT_DIM);
    }

    private void bad(String s) {
        resetInput();
        hintView.setText(s);
        hintView.setTextColor(RED);
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
        handler.postDelayed(new Runnable() {
            public void run() { refresh(); }
        }, 1500);
    }

    private void refresh() {
        switch (mode) {
            case MODE_VERIFY:
                titleView.setText("请输入开机密码");
                hint("");   // 零反馈：不提示操作方式，也不显示输入进度
                break;
            case MODE_CHANGE_OLD:
                titleView.setText("修改密码 · 第1步");
                hint("请输入当前密码");
                break;
            case MODE_CHANGE_NEW:
                titleView.setText("修改密码 · 第2步");
                hint("请输入 4 位新密码");
                break;
            case MODE_CHANGE_CONFIRM:
                titleView.setText("修改密码 · 第3步");
                hint("请再输一次新密码");
                break;
        }
        hintView.setTextColor(TXT_DIM);
        refreshDisplay();
    }

    /**
     * 零反馈（用户要求，2026-12-02）：不显示已输入几位，也不回显任何字符。
     * 像 Linux 登录那样盲输——旁边的人看不出输到第几位、按了什么。
     */
    private void refreshDisplay() {
        displayView.setText("");
    }

    /**
     * 按键外观固定，焦点移动不改变任何样式。
     * 原来的高亮会把「光标现在停在第几个键」暴露给旁人，等于泄露输入进度。
     * 用户明确要求：自己数格子就行，屏幕上不要有任何提示。
     *
     * 另外必须关掉三样系统自带效果，否则焦点一变屏幕上还是有痕迹：
     * 1. setDefaultFocusHighlightEnabled(false) —— Android 8+ 的默认焦点白框
     * 2. setStateListAnimator(null) —— 按下时的缩放/阴影动画
     * 3. setForeground(null) —— 部分主题会在这里画 ripple
     */
    private void paint(Button b, boolean focused) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        g.setColor(BTN_OFF);
        g.setStroke(dp(3), 0xFF33456A);
        b.setBackground(g);
        b.setTextColor(Color.WHITE);
        b.setStateListAnimator(null);
        b.setForeground(null);
        if (android.os.Build.VERSION.SDK_INT >= 26) {
            b.setDefaultFocusHighlightEnabled(false);
        }
    }

    @Override
    public boolean onKeyDown(int code, KeyEvent e) {
        if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
            onKey(code - KeyEvent.KEYCODE_0);
            return true;
        }
        if (code == KeyEvent.KEYCODE_DEL) {
            onKey(-2);
            return true;
        }
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                || code == KeyEvent.KEYCODE_NUMPAD_ENTER) {
            onKey(-1);
            return true;
        }
        if (code == KeyEvent.KEYCODE_BACK) {
            // 只锁云视听：允许退出去用其它应用；未解锁进云视听会被门禁盖回密码页
            finish();
            return true;
        }
        return super.onKeyDown(code, e);
    }

    private int dp(float v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }
}
