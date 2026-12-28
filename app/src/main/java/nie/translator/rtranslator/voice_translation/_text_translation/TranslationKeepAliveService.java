package nie.translator.rtranslator.voice_translation._text_translation;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import nie.translator.rtranslator.R;

/**
 * Keeps the process running while a text translation runs, so leaving the app does not stop it.
 * <p>
 * Device log (magi.29, 2026-12-02): a 1,300-character text was being translated piece by piece (about 15 s a
 * piece) when the user switched to another app; Android froze the process (a cached app), and the piece then
 * running took 345 s, i.e. it only went on when the user came back 34 minutes later. A foreground service (with a
 * "translating" notification) keeps the process out of the cached state until the translation ends.
 * <p>
 * Started from the screen when a translation starts (the app is in the foreground then, as Android requires),
 * stopped by {@link #stop} when no text translation is left; a stop that comes before the service has started is
 * remembered, so the service never outlives the work (and always calls startForeground, as Android requires).
 */
public class TranslationKeepAliveService extends Service {
    private static final String CHANNEL_ID = "service_background_notification";   // created by Global
    private static final int NOTIFICATION_ID = 41;
    private static final Object LOCK = new Object();
    private static TranslationKeepAliveService running;
    private static boolean wanted = false;
    private int lastStartId;   //main thread

    /** Starts the service (call from the foreground, when a text translation starts). */
    public static void start(Context context) {
        synchronized (LOCK) {
            if (wanted) return;
            wanted = true;
        }
        try {
            context.startForegroundService(new Intent(context, TranslationKeepAliveService.class));
        } catch (RuntimeException e) {
            //not allowed now (e.g. the app is already in the background): the translation runs as before
            synchronized (LOCK) { wanted = false; }
            Log.w("keepAlive", "translation keep-alive not started: " + e);
        }
    }

    /** Stops the service once no text translation is left (any thread). */
    public static void stop() {
        TranslationKeepAliveService s;
        synchronized (LOCK) {
            wanted = false;
            s = running;
        }
        if (s != null) s.finish();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        lastStartId = startId;
        Notification n = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.mic_icon)
                .setContentTitle(getString(R.string.notification_translating))
                .setOngoing(true)
                .setSilent(true)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
        } catch (RuntimeException e) {
            Log.w("keepAlive", "startForeground refused: " + e);
            synchronized (LOCK) { wanted = false; }   //magi.211: left true, start() returned at once from then on
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        boolean stillWanted;
        synchronized (LOCK) {
            running = this;
            stillWanted = wanted;
        }
        if (!stillWanted) finish();   //the translation already ended
        return START_NOT_STICKY;
    }

    /**
     * Any thread. Two translations one right after the other (device log magi.581: 18 ms apart): the stop of the first
     * must not end the service while the start of the second is on its way, Android ends the app for that
     * (ForegroundServiceDidNotStartInTimeException). So it stops only when nobody wants it, and by the number of the
     * last start seen: a newer start keeps it.
     */
    private void finish() {
        getMainExecutor().execute(() -> {
            synchronized (LOCK) {
                if (wanted) return;
                if (running == this) running = null;
            }
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelfResult(lastStartId);
        });
    }

    @Override
    public void onTimeout(int startId, int fgsType) {
        //Android 15+: the daily data-sync time is used up; the translation goes on without the service
        synchronized (LOCK) { wanted = false; }   //magi.211: so the next translation can ask again
        finish();
    }

    @Override
    public void onDestroy() {
        synchronized (LOCK) { if (running == this) running = null; }
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
