package nie.translator.rtranslator.tools;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Application;
import android.app.DownloadManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import nie.translator.rtranslator.BuildConfig;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.downloader.AppUpdate;
import nie.translator.rtranslator.voice_translation.VoiceTranslationService;
import nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie.WalkieTalkieService;

/**
 * Setting autoUpdate (on by default; in the dialog of the version row): once a day, on a network that is not metered, the latest release on GitHub is
 * looked up, downloaded and installed over this version. Only what changed is downloaded where the release has a patch for
 * this version (ApkPatch), else the whole APK. An installation ends the app, so it waits until no screen of the
 * app is shown and no conversation, translation or model download runs.
 *
 * Android asks the user once to allow this app to install apps, and may ask to confirm an installation; both are shown
 * as a notification. Only an APK of this app, signed with the same key and newer than this one, is installed (checked
 * here, and again by Android).
 */
public final class AppUpdater {
    public static final String KEY = "autoUpdate";
    private static final String TAG = "app_update";
    private static final int JOB_DAILY = 5801, JOB_SOON = 5802, NOTIFICATION = 58;
    private static final long DAY_MS = 24L * 60 * 60 * 1000, RETRY_MS = 15L * 60 * 1000;
    private static final String CHANNEL_ID = "service_background_notification";   // created by Global
    // state (its own file): the version being downloaded, the download, the version that failed, the version told about
    private static final String STATE = "app_update", S_TAG = "tag", S_ID = "id", S_FAILED = "failed", S_TOLD = "told", S_NOW = "now",
            S_PATCH = "patch", S_MADE = "made";   // the download is a patch; the APK has been built from it
    private static final Object MAKING = new Object();   // not the class: the main thread waits for that one

    private static int shown = 0;   //main thread writes: screens of the app

    private AppUpdater() {}

    /** at the start of the app */
    public static void init(Application app) {
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityStarted(Activity a) { synchronized (AppUpdater.class) { shown++; } }
            @Override public void onActivityStopped(Activity a) {
                synchronized (AppUpdater.class) { shown--; }
                if (!a.isChangingConfigurations() && state(app).contains(S_TAG)) soon(app, 60_000);
            }
            @Override public void onActivityCreated(Activity a, Bundle b) { }
            @Override public void onActivityResumed(Activity a) { }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
        JobScheduler js = app.getSystemService(JobScheduler.class);
        if (js != null && js.getPendingJob(JOB_DAILY) == null) {
            js.schedule(new JobInfo.Builder(JOB_DAILY, new ComponentName(app, Job.class))
                    .setPeriodic(DAY_MS).setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED).build());
        }
    }

    /** the user asked for this version now: on any network, installed even while the app is shown */
    public static void updateNow(Context c, String tag) {
        state(c).edit().remove(S_FAILED).remove(S_TOLD).putBoolean(S_NOW, true).apply();
        new Thread(() -> {
            try {
                if (ready(c) != null && tag.equals(state(c).getString(S_TAG, null))) install(c);
                else download(c, tag, true, true);
            } catch (Exception e) {
                failed(c, e.getClass().getSimpleName());
            }
        }, "app-update").start();
    }

    private static void soon(Context c, long delayMs) {
        JobScheduler js = c.getSystemService(JobScheduler.class);
        if (js != null) js.schedule(new JobInfo.Builder(JOB_SOON, new ComponentName(c, Job.class)).setMinimumLatency(delayMs).build());
    }

    /** worker thread. @param look also ask GitHub for a newer version */
    private static void step(Context c, boolean look) throws Exception {
        SharedPreferences s = state(c);
        boolean now = s.getBoolean(S_NOW, false);
        if (!now && !on(c)) return;
        String tag = s.getString(S_TAG, null);
        if (tag != null && !AppUpdate.newer(BuildConfig.VERSION_NAME, tag)) { forget(c); tag = null; }   //installed by now
        if (look) {
            String latest = AppUpdate.latestTag();
            if (AppUpdate.newer(BuildConfig.VERSION_NAME, latest) && !latest.equals(tag) && !latest.equals(s.getString(S_FAILED, null))) {
                download(c, latest, false, true);
                return;
            }
        }
        if (tag == null || ready(c) == null) return;
        if (tag.equals(s.getString(S_FAILED, null))) return;
        if (now || !busy(c)) install(c);
        else {
            Log.i(TAG, tag + " is ready, waits: the app is in use");
            soon(c, RETRY_MS);
        }
    }

    public static void set(Context c, boolean on) {
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).edit().putBoolean(KEY, on).apply();
    }

    public static boolean on(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(KEY, true);
    }

    /** a conversation left open with the microphone off for so long is no reason to wait (its text is in the history) */
    private static final long RESTING_MS = 10L * 60 * 1000;

    /** a screen of the app is shown, or it works in a foreground service (conversation, translation, model download) */
    private static boolean busy(Context c) {
        synchronized (AppUpdater.class) { if (shown > 0) return true; }
        ActivityManager am = c.getSystemService(ActivityManager.class);
        if (am == null) return true;
        boolean resting = TalkHistory.on(c) && VoiceTranslationService.restingMillis() >= RESTING_MS;
        for (ActivityManager.RunningServiceInfo i : am.getRunningServices(100)) {   //the app's own only
            if (i.foreground && !(resting && WalkieTalkieService.class.getName().equals(i.service.getClassName()))) return true;
        }
        return false;
    }

    private static void download(Context c, String tag, boolean anyNetwork, boolean patch) {
        forgetFile(c);
        String name = patch ? AppUpdate.patchName(BuildConfig.VERSION_NAME, tag) : AppUpdate.apkName(tag);
        DownloadManager dm = c.getSystemService(DownloadManager.class);
        long id = dm.enqueue(new DownloadManager.Request(Uri.parse(
                patch ? AppUpdate.patchAddress(BuildConfig.VERSION_NAME, tag) : AppUpdate.apkAddress(tag)))
                .setTitle(c.getString(R.string.app_update_downloading, tag))
                .setAllowedOverMetered(anyNetwork).setAllowedOverRoaming(false)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationInExternalFilesDir(c, "update", name));
        state(c).edit().putString(S_TAG, tag).putLong(S_ID, id).putBoolean(S_PATCH, patch).apply();
        Log.i(TAG, "download started: " + name);
    }

    /** worker thread: the finished APK (built here from a downloaded patch), null while it is downloading or when there is none */
    private static File ready(Context c) {
        synchronized (MAKING) { return readyLocked(c); }
    }

    private static File readyLocked(Context c) {
        SharedPreferences s = state(c);
        String tag = s.getString(S_TAG, null);
        long id = s.getLong(S_ID, -1);
        if (tag == null || id < 0) return null;
        File apk = new File(c.getExternalFilesDir("update"), AppUpdate.apkName(tag));
        if (s.getBoolean(S_MADE, false)) return apk.isFile() ? apk : null;
        boolean patch = s.getBoolean(S_PATCH, false);
        DownloadManager dm = c.getSystemService(DownloadManager.class);
        try (android.database.Cursor q = dm.query(new DownloadManager.Query().setFilterById(id))) {
            if (q == null || !q.moveToFirst()) { forget(c); return null; }   //cancelled in the notification
            int status = q.getInt(q.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
            if (status == DownloadManager.STATUS_FAILED) {
                Log.w(TAG, (patch ? "no patch: " : "download failed: ") + q.getInt(q.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)));
                if (patch) download(c, tag, s.getBoolean(S_NOW, false), false);
                else forget(c);
                return null;
            }
            if (status != DownloadManager.STATUS_SUCCESSFUL) return null;
        }
        if (!patch) return apk.isFile() ? apk : null;
        File p = new File(c.getExternalFilesDir("update"), AppUpdate.patchName(BuildConfig.VERSION_NAME, tag));
        try {
            long t = System.currentTimeMillis(), size = p.length();
            ApkPatch.apply(new File(c.getApplicationInfo().sourceDir), p, apk);
            s.edit().putBoolean(S_MADE, true).apply();
            p.delete();
            Log.i(TAG, "built from a patch of " + size + " bytes in " + (System.currentTimeMillis() - t) + " ms");
            return apk;
        } catch (IOException e) {
            Log.w(TAG, "patch not usable, the whole APK instead: " + e.getMessage());
            download(c, tag, s.getBoolean(S_NOW, false), false);
            return null;
        }
    }

    /** this app, the same signing key, newer: else it is not even offered to Android */
    private static boolean ours(Context c, File apk) throws PackageManager.NameNotFoundException {
        PackageManager pm = c.getPackageManager();
        PackageInfo mine = pm.getPackageInfo(c.getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES);
        PackageInfo its = pm.getPackageArchiveInfo(apk.getPath(), PackageManager.GET_SIGNING_CERTIFICATES);
        return its != null && c.getPackageName().equals(its.packageName) && its.getLongVersionCode() > mine.getLongVersionCode()
                && its.signingInfo != null && mine.signingInfo != null && !signers(its).isEmpty() && signers(its).equals(signers(mine));
    }

    private static Set<Signature> signers(PackageInfo p) {
        Signature[] s = p.signingInfo.getApkContentsSigners();
        return s == null ? new HashSet<>() : new HashSet<>(Arrays.asList(s));
    }

    private static synchronized void install(Context c) throws Exception {
        File apk = ready(c);
        if (apk == null) return;
        String tag = state(c).getString(S_TAG, "");
        if (!ours(c, apk)) { failed(c, "not a newer version of this app"); return; }
        if (!c.getPackageManager().canRequestPackageInstalls()) {
            Intent allow = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName()));
            tell(c, tag, c.getString(R.string.app_update_allow), allow);
            soon(c, RETRY_MS);
            return;
        }
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        for (PackageInstaller.SessionInfo old : pi.getMySessions()) {
            try { pi.abandonSession(old.getSessionId()); } catch (RuntimeException ignored) { }
        }
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName());
        p.setSize(apk.length());
        p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = pi.createSession(p);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (InputStream in = new FileInputStream(apk); OutputStream out = s.openWrite("app", 0, apk.length())) {
                in.transferTo(out);
                s.fsync(out);
            }
            Intent result = new Intent(c, Answer.class);
            //mutable: Android adds the result
            PendingIntent pending = PendingIntent.getBroadcast(c, 0, result, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            Log.i(TAG, "installing " + tag);
            s.commit(pending.getIntentSender());
        } catch (IOException | RuntimeException e) {
            try { pi.abandonSession(id); } catch (RuntimeException ignored) { }
            throw e;
        }
    }

    private static void failed(Context c, String why) {
        Log.w(TAG, "not updated: " + why);
        String tag = state(c).getString(S_TAG, null);
        if (tag == null) return;
        state(c).edit().putString(S_FAILED, tag).remove(S_NOW).apply();   //this version is not tried again by itself
        tell(c, tag, c.getString(R.string.app_update_failed), new Intent(Intent.ACTION_VIEW, Uri.parse(AppUpdate.RELEASES + "tag/" + tag)));
        forgetFile(c);
    }

    /** one notification per version and text */
    private static void tell(Context c, String tag, String text, Intent open) {
        String told = tag + text;
        SharedPreferences s = state(c);
        if (told.equals(s.getString(S_TOLD, null))) return;
        s.edit().putString(S_TOLD, told).apply();
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Notification n = new NotificationCompat.Builder(c, CHANNEL_ID)
                .setSmallIcon(R.drawable.mic_icon)
                .setContentTitle(c.getString(R.string.app_update_title, tag))
                .setContentText(text).setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(PendingIntent.getActivity(c, 1, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true).build();
        c.getSystemService(NotificationManager.class).notify(NOTIFICATION, n);
    }

    private static SharedPreferences state(Context c) { return c.getSharedPreferences(STATE, Context.MODE_PRIVATE); }

    private static void forget(Context c) {
        forgetFile(c);
        state(c).edit().remove(S_NOW).apply();
    }

    private static void forgetFile(Context c) {
        SharedPreferences s = state(c);
        long id = s.getLong(S_ID, -1);
        if (id >= 0) c.getSystemService(DownloadManager.class).remove(id);   //its file too
        File[] left = c.getExternalFilesDir("update") == null ? null : c.getExternalFilesDir("update").listFiles();
        if (left != null) for (File f : left) f.delete();
        s.edit().remove(S_TAG).remove(S_ID).remove(S_PATCH).remove(S_MADE).apply();
    }

    /** the daily look, and the installation once the app is free */
    public static final class Job extends JobService {
        @Override
        public boolean onStartJob(JobParameters params) {
            new Thread(() -> {
                try {
                    step(getApplicationContext(), params.getJobId() == JOB_DAILY);
                } catch (IOException e) {
                    Log.w(TAG, "GitHub not reached: " + e.getClass().getSimpleName());
                } catch (Exception e) {
                    failed(getApplicationContext(), e.getClass().getSimpleName());
                }
                jobFinished(params, false);
            }, "app-update").start();
            return true;
        }

        @Override
        public boolean onStopJob(JobParameters params) { return params.getJobId() == JOB_SOON; }
    }

    /** the download has ended, or the new version is in place */
    public static final class Events extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            final Context c = context.getApplicationContext();
            String action = intent.getAction();
            if (DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(action)) {
                if (intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -2) == state(c).getLong(S_ID, -1)) soon(c, 0);
            } else if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
                String tag = state(c).getString(S_TAG, null);
                if (tag == null) return;   //updated by hand
                forget(c);
                Intent open = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
                if (open != null) tell(c, BuildConfig.VERSION_NAME, c.getString(R.string.app_update_done), open);
            }
        }
    }

    /** Android's answer to an installation. Not exported: it opens the confirmation it is given */
    public static final class Answer extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            final Context c = context.getApplicationContext();
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_SUCCESS) return;   //ACTION_MY_PACKAGE_REPLACED tells it
            String tag = state(c).getString(S_TAG, "");
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
                if (confirm == null) return;
                boolean visible;
                synchronized (AppUpdater.class) { visible = shown > 0; }
                if (visible) {
                    try { c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return; } catch (RuntimeException ignored) { }
                }
                tell(c, tag, c.getString(R.string.app_update_confirm), confirm);
            } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                Log.i(TAG, "not wanted now");   //cancelled by the user, or replaced by a newer session: kept for the next try
                state(c).edit().remove(S_NOW).apply();
            } else {
                failed(c, "status " + status);
            }
        }
    }
}
