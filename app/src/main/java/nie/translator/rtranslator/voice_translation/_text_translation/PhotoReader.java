package nie.translator.rtranslator.voice_translation._text_translation;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * magi.441: the photo of the camera translation, and the Japanese text in it (ML Kit, the model is in the app: on the
 * phone, without internet). There is one photo at a time, in the app's cache; it is deleted once it has been read.
 */
final class PhotoReader {
    /** the longer side the photo is read at: small print stays readable, and a 50 MP photo does not fill the memory */
    private static final int MAX_SIDE = 3072;
    /** a photo left by an interrupted run is not read later than this */
    private static final long MAX_AGE_MS = 10 * 60 * 1000L;
    private static final String PENDING_KEY = "photoPendingAt";

    private PhotoReader() {}

    interface Listener {
        /** @param photo what was read, null when the photo could not be read; on the main thread */
        void onRead(@Nullable Photo photo);
    }

    /** What was read from a photo. */
    static final class Photo {
        /** the lines, "" when there is no text */
        final String text;
        /** magi.442: the single characters, and the photo in memory for the pieces shown beside a likely misreading (PhotoFixSearch) */
        final List<PhotoFix.Char> chars;
        @Nullable final byte[] jpeg;

        Photo(String text, List<PhotoFix.Char> chars, @Nullable byte[] jpeg) {
            this.text = text;
            this.chars = chars;
            this.jpeg = jpeg;
        }
    }

    private static File file(Context c) {
        return new File(new File(c.getCacheDir(), "camera"), "photo.jpg");
    }

    private static android.content.SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("default", Context.MODE_PRIVATE);
    }

    /** Where the camera app writes the photo. From here on a photo is awaited, also by a new process. */
    static Uri expect(Context c) {
        File f = file(c);
        f.delete();
        f.getParentFile().mkdirs();
        prefs(c).edit().putLong(PENDING_KEY, System.currentTimeMillis()).commit();   //commit: the process may be ended behind the camera
        return FileProvider.getUriForFile(c, c.getPackageName() + ".photos", f);
    }

    /** A photo was taken and has not been read yet. */
    static boolean isWaiting(Context c) {
        long at = prefs(c).getLong(PENDING_KEY, 0);
        if (at == 0) return false;
        long age = System.currentTimeMillis() - at;
        if (age < 0 || age > MAX_AGE_MS) {
            discard(c);
            return false;
        }
        return file(c).length() > 0;
    }

    /** The photo is not needed any more (read, or not taken). */
    static void discard(Context c) {
        prefs(c).edit().remove(PENDING_KEY).apply();
        file(c).delete();
    }

    /** magi.443: a saved picture the user chose becomes the photo waiting (a copy; the picture itself is not touched). */
    static void take(@NonNull Context context, @NonNull Uri picture, @NonNull java.util.function.Consumer<Boolean> done) {
        final Context c = context.getApplicationContext();
        expect(c);
        new Thread(() -> {
            boolean ok = false;
            File part = new File(file(c).getParentFile(), "photo.part");
            try (java.io.InputStream in = c.getContentResolver().openInputStream(picture);
                 java.io.OutputStream out = new java.io.FileOutputStream(part)) {
                if (in != null) {
                    byte[] buffer = new byte[1 << 16];
                    for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                    ok = true;
                }
            } catch (Exception e) {
                Log.w("photo", "picture not copied: " + e.getClass().getSimpleName());
            }
            ok = ok && part.renameTo(file(c));   //in one step: a half copy is never read
            if (!ok) part.delete();
            final boolean taken = ok;
            new Handler(Looper.getMainLooper()).post(() -> done.accept(taken));
        }, "photoCopy").start();
    }

    /**
     * magi.443/444: reads the photo. One that cannot be read as it is, is tried in the other directions, in steps of 30
     * degrees, on a smaller copy; the direction that reads well, or else the one with the most Japanese, is then read in full.
     */
    private static Reading readTurned(TextRecognizer recognizer, Bitmap upright) throws Exception {
        Reading first = read(recognizer, upright, 0);
        List<Integer> turns = PhotoTurn.others(first.angles, first.chars);
        if (turns.isEmpty()) return first;
        long end = System.currentTimeMillis() + TURNING_MS;
        int best = 0, tried = 0;
        Bitmap small = upright;
        try {
            float scale = Math.min(1f, (float) TURN_SIDE / Math.max(upright.getWidth(), upright.getHeight()));
            if (scale < 1) small = Bitmap.createScaledBitmap(upright, Math.max(1, Math.round(upright.getWidth() * scale)), Math.max(1, Math.round(upright.getHeight() * scale)), true);
            double most = small == upright ? PhotoTurn.score(first.chars) : PhotoTurn.score(read(recognizer, small, 0).chars);   //compared at the same size
            for (int turn : turns) {
                if (System.currentTimeMillis() > end) break;
                tried++;
                Bitmap turned = turned(small, turn);
                Reading r;
                try {
                    r = read(recognizer, turned, turn);
                } finally {
                    turned.recycle();
                }
                double score = PhotoTurn.score(r.chars);
                boolean settled = PhotoTurn.settled(r.angles, r.chars);
                if (settled || score > most) { most = score; best = turn; }
                if (settled) break;
            }
            Log.i("photo", "turned: tried=" + tried + " best=" + best);
            if (best == 0) return first;
            Bitmap turned = turned(upright, best);
            try {
                return read(recognizer, turned, best);
            } catch (Exception e) {
                turned.recycle();
                throw e;
            }
        } catch (OutOfMemoryError e) {
            Log.w("photo", "not turned: out of memory");
            return first;
        } finally {
            if (small != upright) small.recycle();
        }
    }

    /** the size the directions are tried at, and the time they may take */
    private static final int TURN_SIDE = 2048;
    private static final long TURNING_MS = 20_000L;

    private static Reading read(TextRecognizer recognizer, Bitmap bitmap, int turn) throws Exception {
        return new Reading(Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0))), bitmap, turn);
    }

    /** The picture turned clockwise on a white ground, nothing cut off. */
    private static Bitmap turned(Bitmap b, int degrees) {
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setRotate(degrees);
        android.graphics.RectF box = new android.graphics.RectF(0, 0, b.getWidth(), b.getHeight());
        m.mapRect(box);
        m.postTranslate(-box.left, -box.top);
        Bitmap out = Bitmap.createBitmap(Math.max(1, Math.round(box.width())), Math.max(1, Math.round(box.height())), Bitmap.Config.ARGB_8888);
        out.eraseColor(android.graphics.Color.WHITE);
        new android.graphics.Canvas(out).drawBitmap(b, m, new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    private static final class Reading {
        final Text text;
        final Bitmap bitmap;
        final int turn;
        final List<PhotoFix.Char> chars;
        final List<Float> angles = new ArrayList<>();

        Reading(Text text, Bitmap bitmap, int turn) {
            this.text = text;
            this.bitmap = bitmap;
            this.turn = turn;
            chars = characters(text);
            for (Text.TextBlock block : text.getTextBlocks()) for (Text.Line line : block.getLines()) angles.add(line.getAngle());
        }
    }

    static void read(@NonNull Context context, @NonNull Listener listener) {
        final File f = file(context);
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Photo photo = null;
            long t0 = System.currentTimeMillis();
            TextRecognizer recognizer = null;
            Bitmap bitmap = null;
            Reading reading = null;
            try {
                //ImageDecoder turns the photo upright by itself (EXIF)
                bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f), (decoder, info, source) -> {
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    int w = info.getSize().getWidth(), h = info.getSize().getHeight(), side = Math.max(w, h);
                    if (side > MAX_SIDE) decoder.setTargetSize(Math.max(1, (int) ((long) w * MAX_SIDE / side)), Math.max(1, (int) ((long) h * MAX_SIDE / side)));
                });
                recognizer = TextRecognition.getClient(new JapaneseTextRecognizerOptions.Builder().build());
                reading = readTurned(recognizer, bitmap);
                String text = PhotoLines.join(lines(reading.text));
                java.io.ByteArrayOutputStream jpeg = new java.io.ByteArrayOutputStream(1 << 20);
                boolean kept = PhotoLines.hasJapanese(text) && reading.bitmap.compress(Bitmap.CompressFormat.JPEG, 80, jpeg);
                photo = new Photo(text, reading.chars, kept ? jpeg.toByteArray() : null);
                Log.i("photo", "read in " + (System.currentTimeMillis() - t0) + " ms, " + bitmap.getWidth() + "x" + bitmap.getHeight() + ", turned=" + reading.turn + ", chars=" + text.length());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception | OutOfMemoryError e) {
                Log.e("photo", "photo not read", e);
            } finally {
                if (recognizer != null) recognizer.close();
                if (reading != null && reading.bitmap != bitmap) reading.bitmap.recycle();
                if (bitmap != null) bitmap.recycle();
            }
            final Photo result = photo;
            main.post(() -> listener.onRead(result));
        }, "photoReader").start();
    }

    /** The characters in the order of PhotoLines.join (the lines it leaves out are left out here too). */
    private static List<PhotoFix.Char> characters(Text recognised) {
        List<PhotoFix.Char> chars = new ArrayList<>();
        int n = 0;
        for (Text.TextBlock block : recognised.getTextBlocks()) for (Text.Line line : block.getLines()) {
            n++;
            if (!PhotoLines.hasContent(line.getText())) continue;
            for (Text.Element element : line.getElements()) for (Text.Symbol symbol : element.getSymbols()) {
                Rect r = symbol.getBoundingBox();
                if (r == null) r = new Rect();
                chars.add(new PhotoFix.Char(symbol.getText(), n, r.left, r.top, r.right, r.bottom, symbol.getConfidence()));
            }
        }
        return chars;
    }

    private static List<List<PhotoLines.Line>> lines(Text recognised) {
        List<List<PhotoLines.Line>> blocks = new ArrayList<>();
        for (Text.TextBlock block : recognised.getTextBlocks()) {
            List<PhotoLines.Line> lines = new ArrayList<>();
            for (Text.Line line : block.getLines()) {
                Rect r = line.getBoundingBox();
                lines.add(r == null ? new PhotoLines.Line(line.getText(), 0, 0, 0, 0) : new PhotoLines.Line(line.getText(), r.left, r.top, r.right, r.bottom));
            }
            blocks.add(lines);
        }
        return blocks;
    }
}
