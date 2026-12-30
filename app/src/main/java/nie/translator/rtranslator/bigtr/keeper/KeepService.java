package nie.translator.rtranslator.bigtr.keeper;

import nie.translator.rtranslator.BuildConfig;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 画面を消したり別のアプリに移っても、このアプリ（＝開いている Colab のページ）を Android に止めさせないための常駐。
 * 通知を出し続け、CPU と Wi-Fi を起こしたままにする。アプリごと止められたときは Android がこの常駐を起こし直すので、
 * 最後に開いていたページを画面なしで開き直す。ページの操作は何もしない。
 */
public class KeepService extends Service {
    static final String ACTION_STOP = "cc.ichiro.colabkeeper.STOP";
    private static final String CH = "bigtr_keep";
    private static final String CH_TELL = "bigtr_tell";
    private static final int ID_KEEP = 7101;
    private static final int ID_TELL = 7102;
    private static final int ID_STATE = 7646;
    private static boolean running;
    private static String shown = "";       // 通知に出しているページの名前
    private PowerManager.WakeLock wake;
    private WifiManager.WifiLock wifi;

    @Override
    public void onCreate() {
        super.onCreate();
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "colabkeeper:keep");
        wake.setReferenceCounted(false);
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            wifi = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "colabkeeper:wifi");
            wifi.setReferenceCounted(false);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            running = false;
            Keeper.get(this).shutdown();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        Notification n = keepNotification(this, shown);
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(ID_KEEP, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(ID_KEEP, n);
            }
            running = true;
        } catch (IllegalStateException e) {     // 電池の制限があると、裏からの常駐の再開を Android が断ることがある
            KeepLog.get(this).add("常駐を再開できません（「電池の制限を外す」が必要です）: " + e.getClass().getSimpleName());
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!wake.isHeld()) {
            wake.acquire();
        }
        if (wifi != null && !wifi.isHeld()) {
            wifi.acquire();
        }
        boolean restarted = intent == null;     // アプリごと止められたあと、Android が常駐を起こし直した
        Keeper.get(this).ensureOpen(restarted ? "アプリごと止められたので再開" : "常駐を開始", restarted);
        return START_STICKY;
    }

    private static PendingIntent openApp(Context c) {
        return PendingIntent.getActivity(c, 0, new Intent(c, BigTrDetailActivity.class), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static NotificationManager manager(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "高精度の訳", NotificationManager.IMPORTANCE_LOW));
        nm.createNotificationChannel(new NotificationChannel(CH_TELL, "ページを開き直した知らせ", NotificationManager.IMPORTANCE_DEFAULT));
        return nm;
    }

    private static Notification keepNotification(Context c, String label) {
        manager(c);
        PendingIntent stop = PendingIntent.getService(c, 1, new Intent(c, KeepService.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(c, CH)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("高精度の訳を利用中")
                .setContentText("画面を消しても、別のアプリに移っても続きます")
                .setContentIntent(openApp(c))
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "終了（ページを閉じる）", stop).build())
                .build();
    }

    /** 開いているページが変わったら、通知の名前を合わせる。 */
    static void refresh(Context c, String label) {
        if (!label.equals(shown)) {
            shown = label;
            if (running) {
                manager(c).notify(ID_KEEP, keepNotification(c, label));
            }
        }
    }

    /** 裏で開き直したときの知らせ。Colab のセルにつなぎ直すには、画面で確かめてもらう必要がある。 */
    static void tellReopened(Context c, String label) {
        String t = new SimpleDateFormat("H:mm", Locale.US).format(new Date());
        manager(c).notify(ID_TELL, new Notification.Builder(c, CH_TELL)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(t + " に「" + label + "」のページを開き直しました")
                .setContentText("学習中なら、開いてセルをもう一度実行すると続きにつながります")
                .setContentIntent(openApp(c))
                .setAutoCancel(true)
                .build());
    }

    /** 準備が終わった・終わりになった・できなかったときの知らせ（別のアプリを見ていても分かるように）。会話のじゃまをしないよう、音は出さない。 */
    static void tellState(Context c, String title, String text) { tellState(c, title, text, openApp(c)); }

    /** {@code tap}: what a tap on it opens */
    static void tellState(Context c, String title, String text, PendingIntent tap) {
        NotificationManager nm = manager(c);
        NotificationChannel ch = new NotificationChannel("bigtr_state", "準備が終わった知らせ", NotificationManager.IMPORTANCE_HIGH);
        ch.setSound(null, null);
        ch.enableVibration(true);
        nm.createNotificationChannel(ch);
        nm.notify(ID_STATE, new Notification.Builder(c, "bigtr_state")
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("高精度の訳: " + title)
                .setContentText(text)
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build());
    }

    @Override
    public void onDestroy() {
        running = false;
        if (wake != null && wake.isHeld()) {
            wake.release();
        }
        if (wifi != null && wifi.isHeld()) {
            wifi.release();
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
