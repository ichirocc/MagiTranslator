package nie.translator.rtranslator.tools;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.net.ConnectivityManager;
import android.os.Bundle;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.LoadingActivity;
import nie.translator.rtranslator.access.AccessActivity;
import nie.translator.rtranslator.downloader.DownloadGroupInfo;
import nie.translator.rtranslator.downloader.DownloadInfo;
import nie.translator.rtranslator.downloader.DownloadManager;

/**
 * The models of this version of the app, fetched without a tap. The file name of a model carries its version
 * (Parakeet_ja_v5.zip), so after an update of the app a model whose file is not on the phone yet is a newer version:
 * it is downloaded once the app is shown, on a network that is not metered, and the model before it is used until
 * then. The first start keeps its own download screen. The translation model is fetched only after its licence was
 * accepted on this phone. A file that was fetched this way once is not fetched again (the user may have deleted it).
 */
public final class AutoModels {
    private AutoModels() {}

    private static final String TAG = "auto_models";
    private static boolean looked;   //main thread: once for each start of the app

    public static void init(final Global app) {
        app.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override public void onActivityResumed(Activity a) {
                if (a instanceof LoadingActivity || a instanceof AccessActivity) return;
                nie.translator.rtranslator.voice_translation.neural_networks.voice.TpuFiles.fetch(app);
                if (looked) return;
                looked = true;
                try {
                    look(app);
                } catch (RuntimeException e) {
                    Log.w(TAG, "not looked: " + e);
                }
            }
            @Override public void onActivityCreated(Activity a, Bundle b) { }
            @Override public void onActivityStarted(Activity a) { }
            @Override public void onActivityPaused(Activity a) { }
            @Override public void onActivityStopped(Activity a) { }
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) { }
            @Override public void onActivityDestroyed(Activity a) { }
        });
    }

    /** the models of this version that are not complete on the phone (one that is being downloaded is left alone) */
    static List<DownloadGroupInfo> missing(List<DownloadGroupInfo> wanted, List<DownloadGroupInfo> saved) {
        List<DownloadGroupInfo> out = new ArrayList<>();
        for (DownloadGroupInfo g : wanted) {
            int at = saved.indexOf(g);
            if (at == -1) out.add(g);
            else if (!saved.get(at).isAllDownloadCompleted() && saved.get(at).getRunningDownloadIndex() == -1) out.add(g);
        }
        return out;
    }

    private static void look(final Global app) {
        if (app.isFirstStart()) return;
        List<DownloadGroupInfo> wanted = new ArrayList<>();
        wanted.add(app.getParakeetJaDownloadInfo());
        wanted.add(app.getParakeetNeDownloadInfo());
        wanted.add(app.getVietAsrDownloadInfo());
        java.io.File files = app.getFilesDir();
        nie.translator.rtranslator.plamo.PlamoModels.Variant small = nie.translator.rtranslator.plamo.PlamoModels.Variant.SMALL;
        if (nie.translator.rtranslator.plamo.PlamoModels.isLicenseAccepted(files) && !nie.translator.rtranslator.plamo.PlamoModels.isInstalled(files, small)) {
            wanted.add(app.getPlamoDownloadInfo(small));
        }
        ArrayList<DownloadGroupInfo> saved = DownloadManager.getSavedDownloadStatus(app);
        if (saved.contains(app.getInitialDownloadInfo())) return;   //the first download is still shown on its own screen
        final android.content.SharedPreferences got = app.getSharedPreferences("auto_models", Context.MODE_PRIVATE);
        final List<DownloadGroupInfo> todo = new ArrayList<>();
        for (DownloadGroupInfo g : missing(wanted, saved)) if (!got.getBoolean(g.downloadsInfo[0].getName(), false)) todo.add(g);
        if (todo.isEmpty()) return;
        ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null || cm.getActiveNetwork() == null || cm.isActiveNetworkMetered()) {
            Log.i(TAG, todo.size() + " newer model(s) wait for a network that is not metered");
            looked = false;   //asked again the next time a screen of the app is shown
            return;
        }
        final DownloadManager manager = new DownloadManager(app);
        final int[] left = {todo.size()};
        manager.subscribeAndResumeDownload(new DownloadManager.Callback() {
            @Override public void onServiceConnected() { }
            @Override public void onProgress(DownloadGroupInfo g, DownloadInfo d, int total, int progress, boolean unzipping, boolean testing) { }
            @Override public void onCompleted(DownloadGroupInfo g, DownloadInfo d) { }
            @Override public void onAllCompleted(DownloadGroupInfo g) {
                if (todo.contains(g)) got.edit().putBoolean(g.downloadsInfo[0].getName(), true).apply();
                done(g, "downloaded");
            }
            @Override public void onError(DownloadGroupInfo g, DownloadInfo d, int reason) { done(g, "failed (" + reason + ")"); }
            private void done(DownloadGroupInfo g, String how) {
                if (!todo.contains(g)) return;
                Log.i(TAG, g.downloadsInfo[0].getName() + ": " + how);
                if (--left[0] <= 0) manager.unsubscribe();
            }
        });
        for (DownloadGroupInfo g : todo) {
            Log.i(TAG, g.downloadsInfo[0].getName() + ": not on the phone, download started");
            manager.startDownload(g);
        }
    }
}
