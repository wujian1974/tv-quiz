package com.wb.tvquiz;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

/**
 * 常驻看门狗：屏幕一亮就立刻恢复 ADB 并重新上锁。
 *
 * 为什么需要它：
 * 小米电视遥控器按「关机」是深度待机，不是真断电。系统不发 BOOT_COMPLETED，
 * 静态注册的 SCREEN_ON 在 Android 8+ 也收不到，进程只能靠 AlarmManager 闹钟
 * 拉起。实测开机后 24~61 秒才醒，这段时间门禁和 ADB 都是空白。
 *
 * 做法：前台服务常驻（进程不被回收），进程活着就动态注册 SCREEN_ON 广播，
 * 亮屏瞬间 1~3 秒内响应，把空窗压到最短。再加一层 5 秒轮询兜底，防止某些
 * 定制系统不投递动态广播。前台通知在电视上基本看不到，可忽略。
 */
public class WatchdogService extends Service {
    private static final String TAG = "TVQuizWatch";
    private static final String CH = "tvquiz_watchdog";
    private static final int NID = 0x7A01;
    private static final long POLL_MS = 5000L;

    private Handler handler;
    private boolean lastLit = true;
    private BroadcastReceiver screenRx;
    private boolean polling = false;

    @Override
    public void onCreate() {
        super.onCreate();
        handler = new Handler();
        startForeground(NID, buildNotification());

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        lastLit = pm != null && pm.isInteractive();

        screenRx = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                String a = (i == null) ? "" : String.valueOf(i.getAction());
                if (Intent.ACTION_SCREEN_ON.equals(a)) {
                    if (!lastLit) onScreenOn("动态 SCREEN_ON");
                    lastLit = true;
                } else if (Intent.ACTION_SCREEN_OFF.equals(a)) {
                    lastLit = false;
                }
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        try {
            registerReceiver(screenRx, f);
        } catch (Throwable t) {
            Log.e(TAG, "注册亮屏广播失败", t);
        }

        if (!polling) {
            polling = true;
            handler.postDelayed(poller, POLL_MS);
        }
        Log.i(TAG, "看门狗已启动，当前屏幕=" + (lastLit ? "亮" : "暗"));
    }

    /** 轮询兜底：动态广播没投递时靠它发现亮屏。 */
    private final Runnable poller = new Runnable() {
        @Override
        public void run() {
            try {
                PowerManager p = (PowerManager) getSystemService(POWER_SERVICE);
                boolean lit = p != null && p.isInteractive();
                if (lit && !lastLit) {
                    onScreenOn("轮询发现亮屏");
                }
                lastLit = lit;
            } catch (Throwable t) {
                Log.e(TAG, "轮询出错", t);
            }
            handler.postDelayed(this, POLL_MS);
        }
    };

    /** 亮屏统一处理：走和静态广播完全相同的流程。 */
    private void onScreenOn(String why) {
        Log.i(TAG, "亮屏处理 | " + why);
        try {
            AdbKeeper.handle(this, Intent.ACTION_SCREEN_ON, null);
        } catch (Throwable t) {
            Log.e(TAG, "亮屏处理失败", t);
        }
        // 兜底再直接弹一次密码页：万一 GateService 还没绑定，也不至于漏锁。
        try {
            LockActivity.show(this, "boot");
        } catch (Throwable t) {
            Log.e(TAG, "弹密码页失败", t);
        }
    }

    private Notification buildNotification() {
        NotificationManager nm =
                (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            if (nm.getNotificationChannel(CH) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CH, "电视门禁保活", NotificationManager.IMPORTANCE_MIN);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
        Notification.Builder b = (Build.VERSION.SDK_INT >= 26)
                ? new Notification.Builder(this, CH)
                : new Notification.Builder(this);
        return b.setContentTitle("电视门禁")
                .setContentText("守护运行中")
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setOngoing(true)
                .build();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;   // 被杀后系统尽量重建
    }

    @Override
    public void onDestroy() {
        Log.i(TAG, "看门狗被销毁，尝试重启");
        polling = false;
        if (handler != null) handler.removeCallbacksAndMessages(null);
        try {
            if (screenRx != null) unregisterReceiver(screenRx);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
        // 兜底自拉起
        try {
            AdbKeeper.ensureWatchdog(this);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
