package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

import nie.translator.rtranslator.downloader.ModelSources;
import nie.translator.rtranslator.downloader.ParallelDownload;

/**
 * The encoders for the Tensor G5's TPU (ParakeetTpu), fetched without a tap like the newer models (AutoModels): only on
 * that chip, only for the installed model they belong to, only on a network that is not metered, each once (the user may
 * have deleted it). Hearing uses a file from the next loading of the model.
 */
public final class TpuFiles {
    private TpuFiles() {}

    private static final String TAG = "tpu_files";
    private static final long ROOM = 1L << 30;   //left free beside the file
    /** held while one of these files is written: the measurement fetches the same ones */
    public static final ReentrantLock LOCK = new ReentrantLock();
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private static volatile boolean failed;   //tried again at the next start of the app

    /** any screen shown: returns at once */
    public static void fetch(final Context c) {
        if (failed || !SpeakerTpu.chip() || metered(c) || !RUNNING.compareAndSet(false, true)) return;
        new Thread(() -> {
            try {
                if (ParakeetJa.fitsTpu(c)) one(c, ParakeetTpu.FILE);
                if (ParakeetNe.fitsTpu(c)) one(c, ParakeetTpu.FILE_NE);
            } catch (Exception e) {
                failed = true;
                Log.w(TAG, "not fetched: " + e);
            } finally {
                RUNNING.set(false);
            }
        }, "tpuFiles").start();
    }

    private static boolean metered(Context c) {
        ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
        return cm == null || cm.getActiveNetwork() == null || cm.isActiveNetworkMetered();
    }

    private static void one(final Context c, String name) throws Exception {
        SharedPreferences got = c.getSharedPreferences("auto_models", Context.MODE_PRIVATE);
        if (failed || got.getBoolean(name, false) || metered(c)) return;
        File to = new File(ParakeetTpu.file(c).getParentFile(), name), dir = to.getParentFile();
        LOCK.lock();
        try {
            if (!ParakeetTpu.there(to)) {
                if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("no folder");
                long size = ModelSources.tpuSize(name);
                if (dir.getUsableSpace() < size + ROOM) { Log.i(TAG, name + ": not enough room"); failed = true; return; }
                if (to.length() != size) {
                    ParakeetTpu.unchecked(to);   //what was learnt about the file before does not hold for the next
                    if (to.exists() && !to.delete()) throw new java.io.IOException("not deleted");
                    final ParallelDownload[] d = new ParallelDownload[1];
                    final long[] looked = {SystemClock.elapsedRealtime()};
                    d[0] = new ParallelDownload(ModelSources.downloadUrl(name), to, (bytes, total) -> {
                        long now = SystemClock.elapsedRealtime();
                        synchronized (looked) {
                            if (now - looked[0] < 3000) return;
                            looked[0] = now;
                        }
                        if (metered(c)) d[0].stop(false);   //goes on from there on the next network that is not
                    });
                    Log.i(TAG, name + ": download started (" + (size >> 20) + " MB)");
                    ParallelDownload.Result r = d[0].run();
                    if (r == ParallelDownload.Result.STOPPED) { Log.i(TAG, name + ": waits for a network that is not metered"); return; }
                    if (r != ParallelDownload.Result.DONE) throw new java.io.IOException(r + " " + d[0].failure());
                }
                if (!ModelSources.verify(to, name)) {
                    if (!to.delete()) Log.w(TAG, "not deleted: " + to);
                    throw new java.io.IOException(name + ": SHA-256");
                }
                ParakeetTpu.checked(to, ModelSources.expectedSha256(name));
                Log.i(TAG, name + ": downloaded, used from the next loading of the model");
            }
        } finally {
            LOCK.unlock();
        }
        got.edit().putBoolean(name, true).apply();
    }
}
