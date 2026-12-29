package nie.translator.rtranslator.voice_translation._text_translation;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.ai.edge.litert.Accelerator;
import com.google.ai.edge.litert.CompiledModel;
import com.google.ai.edge.litert.Environment;
import com.google.ai.edge.litert.TensorBuffer;

import org.json.JSONArray;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

import nie.translator.rtranslator.downloader.ModelSources;
import nie.translator.rtranslator.downloader.ParallelDownload;
import nie.translator.rtranslator.settings.TpuOcrRead;
import nie.translator.rtranslator.tools.DeviceTurn;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.SpeakerTpu;

/**
 * Setting photoSecond (trial, off by default): the lines ML Kit found in a photo, read once more by PP-OCRv5's recognition
 * model on the TPU of the Tensor G5 (Pixel 10). What is done with the two readings is in {@link PhotoSecond}.
 * Another chip, no file, a hot phone, a model that does not open or reads nonsense: null, and the photo stays read once.
 */
public final class PhotoSecondTpu {
    private static final String TAG = "photo_second";
    public static final String KEY = PhotoSecond.KEY;
    public static final int MB = 9;
    /** set while the model is being opened: found set at the next start, the opening ended the app, and the switch goes off */
    private static final String KEY_OPENING = "photoSecondOpening";
    private static final String MODEL = "Photo_rec_tpu_g5.tflite", SIGNS = "Photo_rec_signs.json";
    private static final String SIGNATURE = "serving_default", IN = "x", OUT = "fetch_name_0";
    /** rows read in one turn on the TPU: speech waits for no more than these */
    private static final int ROWS_A_TURN = 8;
    private static final long MOST_MS = 6_000L;
    /** with this many rows compared, a middle likeness under {@link PhotoSecond#SAME_LINE} means the model does not work here */
    private static final int ENOUGH = 5;

    private static volatile boolean refused;   //until the app starts again

    private PhotoSecondTpu() {}

    private static File file(Context c, String name) { return new File(new File(c.getFilesDir(), "photo_second"), name); }

    public static boolean downloaded(Context c) { return file(c, MODEL).isFile() && file(c, SIGNS).isFile(); }

    /** blocks; null when both files are there and are the right ones, otherwise what went wrong */
    public static synchronized String download(Context c) {
        for (String name : new String[]{SIGNS, MODEL}) {
            File to = file(c, name), dir = to.getParentFile();
            if (to.isFile()) continue;
            if (dir == null || !dir.isDirectory() && !dir.mkdirs()) return "no folder";
            File got = new File(dir, name + ".new");   //under its own name only when checked
            try {
                ParallelDownload d = new ParallelDownload(ModelSources.downloadUrl(name), got, (bytes, total) -> { });
                if (d.run() != ParallelDownload.Result.DONE) return String.valueOf(d.failure() == null ? "download" : d.failure().getMessage());
                if (!ModelSources.verify(got, name)) return "SHA-256";
                if (!got.renameTo(to)) return "rename";
            } catch (Exception e) {
                return e.toString();
            } finally {
                if (got.exists() && !got.delete()) Log.w(TAG, "not deleted: " + got);
            }
        }
        return null;
    }

    /** The second reading of each of the photo's rows (null where there is none), or null when nothing was read. Not on the main thread. */
    @Nullable
    static synchronized String[] read(@NonNull Context c, @NonNull PhotoReader.Photo photo, @NonNull BooleanSupplier cancelled) {
        SharedPreferences sp = androidx.preference.PreferenceManager.getDefaultSharedPreferences(c);
        if (!sp.getBoolean(KEY, false) || refused || photo.jpeg == null || !SpeakerTpu.chip() || !downloaded(c)) return null;
        List<Integer> wanted = PhotoSecond.wanted(photo.rows, photo.withRemoved == null ? null : photo.withRemoved.rows);
        if (wanted.isEmpty()) return null;
        if (sp.getBoolean(KEY_OPENING, false)) {
            Log.w(TAG, "the app ended while the model was being opened: the switch is set back to off");
            sp.edit().putBoolean(KEY, false).putBoolean(KEY_OPENING, false).commit();
            refused = true;
            return null;
        }
        long t0 = System.currentTimeMillis();
        String[] reads = new String[photo.rows.size()];
        int read = 0;
        try {
            JSONArray sj = new JSONArray(new String(Files.readAllBytes(file(c, SIGNS).toPath()), StandardCharsets.UTF_8));
            String[] signs = new String[sj.length()];
            for (int i = 0; i < signs.length; i++) signs[i] = sj.isNull(i) ? null : sj.getString(i);
            Bitmap b = BitmapFactory.decodeByteArray(photo.jpeg, 0, photo.jpeg.length);
            if (b == null) return null;
            int w = b.getWidth(), h = b.getHeight();
            int[] argb = new int[w * h];
            b.getPixels(argb, 0, w, 0, 0, w, h);
            b.recycle();
            try (Model model = open(c, sp)) {
                if (model == null) return null;
                for (int from = 0; from < wanted.size() && !cancelled.getAsBoolean() && System.currentTimeMillis() - t0 < MOST_MS; from += ROWS_A_TURN) {
                    List<Integer> some = wanted.subList(from, Math.min(wanted.size(), from + ROWS_A_TURN));
                    byte[][] strips = new byte[some.size()][];
                    for (int i = 0; i < strips.length; i++) strips[i] = TpuOcrRead.crop(argb, w, h, PhotoSecond.box(photo.rows.get(some.get(i)).corners));
                    try (DeviceTurn turn = DeviceTurn.take("photo_second", DeviceTurn.REHEARING, some.size(), DeviceTurn.TPU)) {
                        if (turn == null) break;   //a hot phone
                        for (int i = 0; i < strips.length; i++) {
                            reads[some.get(i)] = TpuOcrRead.line(strips[i], model, signs);
                            if (reads[some.get(i)] != null) read++;
                        }
                        turn.done();
                    }
                }
            }
        } catch (Throwable e) {   //the vendor's library may fail in ways of its own
            Log.w(TAG, "not read: " + e);
            refused = true;
            return null;
        }
        double middle = middle(photo, wanted, reads);
        Log.i(TAG, "rows=" + photo.rows.size() + " wanted=" + wanted.size() + " read=" + read + " alike=" + Math.round(middle * 100) + "% in " + (System.currentTimeMillis() - t0) + " ms");
        if (read >= ENOUGH && middle < PhotoSecond.SAME_LINE) {
            Log.w(TAG, "unlike the first reading, not used any more");
            refused = true;
            return null;
        }
        return read == 0 ? null : reads;
    }

    /** the middle likeness of the two readings, 1 when there is none */
    private static double middle(PhotoReader.Photo photo, List<Integer> wanted, String[] reads) {
        double[] all = wanted.stream().filter(i -> reads[i] != null).mapToDouble(i -> PhotoSecond.alike(photo.rows.get(i).line.text, reads[i])).sorted().toArray();
        return all.length == 0 ? 1 : all[all.length / 2];
    }

    @Nullable
    private static Model open(Context c, SharedPreferences sp) {
        sp.edit().putBoolean(KEY_OPENING, true).commit();
        try {
            return new Model(c);
        } catch (Throwable e) {
            Log.w(TAG, "not opened: " + e);
            refused = true;
            return null;
        } finally {
            sp.edit().putBoolean(KEY_OPENING, false).commit();
        }
    }

    /** open for one photo only: it opens in some 10 ms */
    private static final class Model implements TpuOcrRead.Net, AutoCloseable {
        private Environment env;
        private CompiledModel model;
        private TensorBuffer in, out;

        Model(Context c) throws Exception {
            try {
                env = Environment.create(Collections.singletonMap(Environment.Option.DispatchLibraryDir, c.getApplicationInfo().nativeLibraryDir));
                model = CompiledModel.create(file(c, MODEL).getAbsolutePath(), new CompiledModel.Options(Accelerator.NPU), env);
                if (!model.isNonCpuFullyAccelerated()) throw new IllegalStateException("not all of it on the TPU");
                in = model.createInputBuffer(IN, SIGNATURE);
                out = model.createOutputBuffer(OUT, SIGNATURE);
            } catch (Throwable e) {
                close();
                throw e;
            }
        }

        @Override
        public float[] run(float[] x) throws Exception {
            in.writeFloat(x);
            model.run(Collections.singletonMap(IN, in), Collections.singletonMap(OUT, out), SIGNATURE);
            return out.readFloat();
        }

        @Override
        public void close() {
            if (in != null) in.close();
            if (out != null) out.close();
            if (model != null) model.close();
            if (env != null) env.close();
        }
    }
}
