package nie.translator.rtranslator.npu;

import android.app.Service;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

import java.io.File;

/** magi.193: runs NpuProbe's measurement in the ":npuprobe" process, then ends that process. */
public class NpuProbeService extends Service {
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Thread t = new Thread(() -> {
            try {
                if (nie.translator.rtranslator.plamo.PlamoEngine.loadLibrary()) {
                    String path = new File(getFilesDir(), NpuProbe.RESULT).getPath();
                    NpuProbe.nativeProbe(path);
                } else {
                    Log.i("npu", "npu probe: native library not loaded");
                }
            } catch (Throwable e) {
                Log.w("npu", "npu probe failed", e);
            }
            stopSelf();
            android.os.Process.killProcess(android.os.Process.myPid());   //frees the probe's memory at once
        }, "npu-probe");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
