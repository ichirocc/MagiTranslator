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
    /** the longer side the photo is read at: a 50 MP photo does not fill the memory; print too small there is read once more (readTiles) */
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
        /** magi.445: what the writer had crossed out and is not in the text, and the photo with it */
        final List<String> removed;
        @Nullable final Photo withRemoved;
        /** magi.446: words perhaps crossed out, still in the text, and the photo without them */
        List<String> maybe = new ArrayList<>();
        @Nullable Photo withoutMaybe = null;
        /** the printed lines the text was read from, in the coordinates of {@link #jpeg}: where the translation goes back (PhotoOverlay) */
        List<PhotoMarks.Row> rows = new ArrayList<>();
        /** the cells of its table by the block of a row (PhotoGrid), empty when none was found; and the size of {@link #jpeg} */
        java.util.Map<Integer, int[]> cells = new java.util.HashMap<>();
        int width = 0, height = 0;

        Photo(String text, List<PhotoFix.Char> chars, @Nullable byte[] jpeg, List<String> removed, @Nullable Photo withRemoved) {
            this.removed = removed;
            this.withRemoved = withRemoved;
            this.text = text;
            this.chars = chars;
            this.jpeg = jpeg;
        }

        private void inTable(java.util.Map<Integer, int[]> cells, Bitmap read) {
            this.cells = cells;
            width = read.getWidth();
            height = read.getHeight();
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
        prefs(c).edit().remove(PENDING_KEY).remove(ASK_PAIR_KEY).apply();
        file(c).delete();
    }

    /** setting photoGuide: the photo of the app's own camera (a jpeg) becomes the photo waiting. @return whether it was written */
    static boolean put(@NonNull Context c, @NonNull java.nio.ByteBuffer jpeg) {
        expect(c);   //counted from now, not from when the camera was opened
        File part = new File(file(c).getParentFile(), "photo.part");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(part)) {
            while (jpeg.hasRemaining()) out.getChannel().write(jpeg);
        } catch (java.io.IOException e) {
            Log.w("photo", "photo not written: " + e.getClass().getSimpleName());
            part.delete();
            return false;
        }
        return part.renameTo(file(c));   //in one step: a half photo is never read
    }

    /** a picture shared from another app: the text screen asks -> Nepali or -> Vietnamese before reading it */
    private static final String ASK_PAIR_KEY = "photoAskPair";

    static void askPair(Context c, boolean ask) {
        prefs(c).edit().putBoolean(ASK_PAIR_KEY, ask).apply();
    }

    static boolean asksPair(Context c) {
        return prefs(c).getBoolean(ASK_PAIR_KEY, false);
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
        boolean known = !Double.isNaN(PhotoTurn.common(first.ways));
        first = laidLevel(recognizer, upright, first);   //one reading more instead of up to twelve
        int before = first.turn;
        Reading best = readInSteps(recognizer, upright, first, known);
        if (best != first && first.bitmap != upright) first.bitmap.recycle();
        return best.turn == before ? best : laidLevel(recognizer, upright, best);
    }

    /** Turned by the way its lines run. The steps go by how much was read, and lines on their side are read as well. */
    private static Reading laidLevel(TextRecognizer recognizer, Bitmap upright, Reading first) {
        double way = PhotoTurn.way(first.ways);
        int turn = PhotoTurn.straight(way, first.turn);
        if (turn < 0 || turn == first.turn) return first;
        Bitmap turned = null;
        boolean taken = false;
        try {
            turned = turned(upright, turn);
            Reading r = read(recognizer, turned, turn);
            turnedFrom(upright, turn).invert(r.toPhoto);
            taken = PhotoTurn.straighter(PhotoTurn.score(first.chars), PhotoTurn.score(r.chars), way);
            Log.i("photo", "lines run by " + Math.round(way) + ": " + Math.round(PhotoTurn.score(first.chars)) + " -> " + Math.round(PhotoTurn.score(r.chars)) + " taken=" + taken);
            if (taken && first.bitmap != upright) first.bitmap.recycle();
            return taken ? r : first;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return first;
        } catch (Exception | OutOfMemoryError e) {   //the first reading stands
            Log.w("photo", "not laid level", e);
            return first;
        } finally {
            if (!taken && turned != null) turned.recycle();
        }
    }

    /** @param known the lines of {@code first} run one way, and it was laid level by it where that helped */
    private static Reading readInSteps(TextRecognizer recognizer, Bitmap upright, Reading first, boolean known) throws Exception {
        List<Integer> turns = PhotoTurn.others(first.angles, first.chars, known);
        if (turns.isEmpty()) return first;
        long t0 = System.currentTimeMillis(), end = t0 + TURNING_MS;
        int best = first.turn, tried = 0;
        Bitmap small = upright;
        try {
            float scale = Math.min(1f, (float) TURN_SIDE / Math.max(upright.getWidth(), upright.getHeight()));
            if (scale < 1) small = Bitmap.createScaledBitmap(upright, Math.max(1, Math.round(upright.getWidth() * scale)), Math.max(1, Math.round(upright.getHeight() * scale)), true);
            double most = small == upright ? PhotoTurn.score(first.chars) : PhotoTurn.score(readSmall(recognizer, small, first.turn).chars);   //compared at the same size
            for (int by : turns) {
                if (System.currentTimeMillis() > end) break;
                int turn = (first.turn + by) % 360;
                tried++;
                Reading r = readSmall(recognizer, small, turn);
                double score = PhotoTurn.score(r.chars);
                boolean settled = PhotoTurn.settled(r.angles, r.chars);
                if (settled || score > most) { most = score; best = turn; }
                if (settled) break;
            }
            Log.i("photo", "turned: known=" + known + " tried=" + tried + " best=" + best + " in " + (System.currentTimeMillis() - t0) + " ms");
            if (best == first.turn) return first;
            Bitmap turned = turned(upright, best);
            try {
                Reading r = read(recognizer, turned, best);
                turnedFrom(upright, best).invert(r.toPhoto);
                return r;
            } catch (Exception e) {
                turned.recycle();
                throw e;
            }
        } catch (java.util.concurrent.ExecutionException | RuntimeException | OutOfMemoryError e) {
            Log.w("photo", "not turned", e);
            return first;
        } finally {
            if (small != upright) small.recycle();
        }
    }

    /** The small copy read in this direction; its picture is not kept. */
    private static Reading readSmall(TextRecognizer recognizer, Bitmap small, int turn) throws Exception {
        if (turn == 0) return read(recognizer, small, 0);
        Bitmap turned = turned(small, turn);
        try {
            return read(recognizer, turned, turn);
        } finally {
            turned.recycle();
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
        android.graphics.Matrix m = turnedFrom(b, degrees);
        android.graphics.RectF box = new android.graphics.RectF(0, 0, b.getWidth(), b.getHeight());
        m.mapRect(box);
        Bitmap out = Bitmap.createBitmap(Math.max(1, Math.round(box.width())), Math.max(1, Math.round(box.height())), Bitmap.Config.ARGB_8888);
        out.eraseColor(android.graphics.Color.WHITE);
        new android.graphics.Canvas(out).drawBitmap(b, m, new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    /** Takes a place in the picture to its place in {@link #turned}. */
    private static android.graphics.Matrix turnedFrom(Bitmap b, int degrees) {
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setRotate(degrees);
        android.graphics.RectF box = new android.graphics.RectF(0, 0, b.getWidth(), b.getHeight());
        m.mapRect(box);
        m.postTranslate(-box.left, -box.top);
        return m;
    }

    private static final class Reading {
        /** takes a place in {@link #bitmap} to its place in the photo as it was decoded for reading */
        final android.graphics.Matrix toPhoto = new android.graphics.Matrix();
        final Text text;
        final Bitmap bitmap;
        final int turn;
        final List<PhotoFix.Char> chars;
        final List<Float> angles = new ArrayList<>();
        /** the way each line of two characters or more runs (degrees clockwise from level) and its length */
        final List<double[]> ways = new ArrayList<>();

        Reading(Text text, Bitmap bitmap, int turn) {
            this.text = text;
            this.bitmap = bitmap;
            this.turn = turn;
            chars = characters(text);
            for (Text.TextBlock block : text.getTextBlocks()) for (Text.Line line : block.getLines()) {
                angles.add(line.getAngle());
                android.graphics.Point[] p = line.getCornerPoints();
                if (p == null || p.length != 4 || line.getText().trim().length() < 2) continue;
                double dx = p[1].x - p[0].x, dy = p[1].y - p[0].y;
                ways.add(new double[]{Math.toDegrees(Math.atan2(dy, dx)), Math.hypot(dx, dy)});
            }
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
            final int[] taken = new int[2];   //the size the photo was taken at
            try {
                //ImageDecoder turns the photo upright by itself (EXIF)
                bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f), (decoder, info, source) -> {
                    decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                    int w = taken[0] = info.getSize().getWidth(), h = taken[1] = info.getSize().getHeight();
                    double scale = PhotoTiles.pageScale(w, h, MAX_SIDE);
                    if (scale < 1) decoder.setTargetSize(Math.max(1, (int) (w * scale)), Math.max(1, (int) (h * scale)));
                });
                recognizer = TextRecognition.getClient(new JapaneseTextRecognizerOptions.Builder().build());
                reading = readTurned(recognizer, bitmap);
                for (int i = 0; i < 2; i++) {   //lines that were not parallel (a screen seen from the side) leave a rest
                    Reading level = readLevel(recognizer, reading);
                    if (level == reading) break;
                    if (reading.bitmap != bitmap) reading.bitmap.recycle();
                    reading = level;
                }
                Reading even = readEven(recognizer, reading);
                if (even != reading && reading.bitmap != bitmap) reading.bitmap.recycle();
                reading = even;
                List<PhotoMarks.Row> first = rows(reading.text);
                List<PhotoMarks.Row> rows = readParts(recognizer, reading, first, readRed(recognizer, reading, readTiles(recognizer, f, bitmap, taken[0], reading, first)));
                try {
                    findStruck(reading.bitmap, rows);
                } catch (RuntimeException | OutOfMemoryError e) {
                    Log.w("photo", "crossed out characters not looked for", e);
                }
                rows = PhotoMarks.split(rows);   //before anything is taken out: its place is no gap
                rows = PhotoMarks.withoutRules(rows);
                android.content.SharedPreferences settings = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context);
                java.util.Map<Integer, int[]> cells = new java.util.HashMap<>();
                List<PhotoMarks.Row> ordered = settings.getBoolean(PhotoGrid.KEY, false) || settings.getBoolean(PhotoCards.KEY, false) ? byCells(reading.bitmap, rows, cells) : null;   //trial: the cells of a ruled table
                if (ordered == null) ordered = settings.getBoolean(PhotoOrder.KEY, true)
                        ? PhotoOrder.order(rows) : rows;   //a table row by row, a side panel apart, vertical tiers
                boolean reordered = ordered != rows;
                rows = ordered;
                PhotoMarks.Result kept = PhotoMarks.apply(rows);
                List<PhotoMarks.Row> shown = kept.rows, all = rows;
                String text = PhotoLines.join(PhotoMarks.blocks(shown));
                String full = PhotoLines.join(PhotoMarks.blocks(all));
                java.io.ByteArrayOutputStream jpeg = new java.io.ByteArrayOutputStream(1 << 20);
                boolean hasJpeg = PhotoLines.hasJapanese(full) && reading.bitmap.compress(Bitmap.CompressFormat.JPEG, 80, jpeg);
                byte[] picture = hasJpeg ? jpeg.toByteArray() : null;
                Photo whole = kept.removed.isEmpty() ? null
                        : new Photo(full, PhotoMarks.chars(all), picture, new ArrayList<>(), null);
                if (whole != null) {
                    whole.rows = all;
                    whole.inTable(cells, reading.bitmap);
                }
                photo = new Photo(text, PhotoMarks.chars(shown), picture, kept.removed, whole);
                photo.rows = shown;
                photo.inTable(cells, reading.bitmap);
                List<PhotoMarks.Row> doubted = PhotoMarks.withMaybe(rows);
                if (doubted != null) {
                    PhotoMarks.Result less = PhotoMarks.apply(doubted);
                    String shorter = PhotoLines.join(PhotoMarks.blocks(less.rows));
                    if (PhotoLines.hasJapanese(shorter)) {
                        photo.maybe = PhotoMarks.maybe(rows);
                        photo.withoutMaybe = new Photo(shorter, PhotoMarks.chars(less.rows), picture, less.removed, whole != null ? whole : photo);   //putting back brings all of them back
                        photo.withoutMaybe.rows = less.rows;
                        photo.withoutMaybe.inTable(cells, reading.bitmap);
                    }
                }
                Log.i("photo", "read in " + (System.currentTimeMillis() - t0) + " ms, " + bitmap.getWidth() + "x" + bitmap.getHeight() + ", turned=" + reading.turn + ", chars=" + text.length() + ", crossed out=" + kept.removed.size() + ", perhaps=" + photo.maybe.size() + ", reordered=" + reordered);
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

    // ===== magi.445: level and parallel lines, doubtful pieces read again, what the writer crossed out =====

    private static final long PARTS_MS = 12_000L;
    private static final int STRIP = 72, SHEET_STRIPS = 24, SHEET_WIDTH = 2400, MAX_PIECES = 40;

    private static List<PhotoMarks.Row> rows(Text recognised) {
        List<PhotoMarks.Row> rows = new ArrayList<>();
        int block = 0;
        for (Text.TextBlock b : recognised.getTextBlocks()) {
            block++;
            for (Text.Line line : b.getLines()) {
                Rect r = line.getBoundingBox();
                if (r == null) r = new Rect();
                List<PhotoFix.Char> chars = new ArrayList<>();
                for (Text.Element element : line.getElements()) for (Text.Symbol symbol : element.getSymbols()) {
                    Rect s = symbol.getBoundingBox();
                    if (s == null) s = new Rect();
                    chars.add(new PhotoFix.Char(symbol.getText(), 0, s.left, s.top, s.right, s.bottom, symbol.getConfidence()));
                }
                PhotoLines.Line l = new PhotoLines.Line(line.getText(), r.left, r.top, r.right, r.bottom);
                rows.add(new PhotoMarks.Row(block, l, chars, corners(line.getCornerPoints(), r, l.vertical())));
            }
        }
        return rows;
    }

    /** Clockwise from the start of the line. */
    private static float[] corners(@Nullable android.graphics.Point[] p, Rect r, boolean vertical) {
        float[] c = p != null && p.length == 4 ? new float[]{p[0].x, p[0].y, p[1].x, p[1].y, p[2].x, p[2].y, p[3].x, p[3].y}
                : new float[]{r.left, r.top, r.right, r.top, r.right, r.bottom, r.left, r.bottom};
        if (!vertical) return c;
        //whichever way ML Kit gives them for vertical writing: the first side runs down the line
        boolean down = Math.abs(c[3] - c[1]) > Math.abs(c[2] - c[0]);
        return down ? c : PhotoLevel.alongLine(c, true);
    }

    /** The page with level and parallel lines, when that reads better. */
    private static Reading readLevel(TextRecognizer recognizer, Reading first) throws Exception {
        List<PhotoLevel.Slant> slants = new ArrayList<>();
        int vertical = 0, horizontal = 0;
        for (PhotoMarks.Row r : rows(first.text)) {
            if (r.vertical()) vertical++; else if (r.chars.size() > 1) { horizontal++; slants.add(PhotoLevel.Slant.of(r.corners)); }
        }
        if (vertical > horizontal) return first;
        PhotoLevel.Page page = PhotoLevel.page(slants, first.bitmap.getWidth(), first.bitmap.getHeight());
        if (page == null) {
            Log.i("photo", "not levelled: lines=" + slants.size());
            return first;
        }
        Bitmap level = null;
        boolean taken = false;
        try {
            level = cut(first.bitmap, page.from, page.width, page.height);
            Reading r = read(recognizer, level, first.turn);
            r.toPhoto.setPolyToPoly(new float[]{0, 0, page.width, 0, page.width, page.height, 0, page.height}, 0, page.from, 0, 4);
            r.toPhoto.postConcat(first.toPhoto);
            taken = PhotoLevel.better(PhotoTurn.score(first.chars), PhotoTurn.score(r.chars), page.degrees);   //as good: the lines are easier to join
            Log.i("photo", "level by " + Math.round(page.degrees) + ": " + Math.round(PhotoTurn.score(first.chars)) + " -> " + Math.round(PhotoTurn.score(r.chars)) + " taken=" + taken);
            return taken ? r : first;
        } catch (java.util.concurrent.ExecutionException | RuntimeException | OutOfMemoryError e) {   //the first reading stands
            Log.w("photo", "not levelled", e);
            return first;
        } finally {
            if (!taken && level != null) level.recycle();
        }
    }

    /** magi.446: a photo read badly, once more without its shadows, when that reads better. */
    private static Reading readEven(TextRecognizer recognizer, Reading first) throws Exception {
        if (PhotoTurn.readsWell(first.chars)) return first;
        Bitmap even = null;
        boolean taken = false;
        try {
            even = evened(first.bitmap, false);
            Reading r = read(recognizer, even, first.turn);
            r.toPhoto.set(first.toPhoto);
            taken = PhotoTurn.score(r.chars) > PhotoTurn.score(first.chars) * 1.02;
            Log.i("photo", "even light: " + Math.round(PhotoTurn.score(first.chars)) + " -> " + Math.round(PhotoTurn.score(r.chars)) + " taken=" + taken);
            return taken ? r : first;
        } catch (java.util.concurrent.ExecutionException | RuntimeException | OutOfMemoryError e) {
            Log.w("photo", "light not evened", e);
            return first;
        } finally {
            if (!taken && even != null) even.recycle();
        }
    }

    /** The picture without its shadows; {@code darkRed}: in grey, red writing as dark as black. */
    private static Bitmap evened(Bitmap from, boolean darkRed) {
        int w = from.getWidth(), h = from.getHeight();
        PhotoLight light = new PhotoLight(w, h);
        int[] rows = new int[w * PhotoLight.CELL];
        for (int y = 0; y < h; y += PhotoLight.CELL) {
            int n = Math.min(PhotoLight.CELL, h - y);
            from.getPixels(rows, 0, w, 0, y, w, n);
            light.measure(rows, n, y / PhotoLight.CELL);
        }
        light.smooth();
        Bitmap even = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < h; y += PhotoLight.CELL) {
            int n = Math.min(PhotoLight.CELL, h - y);
            from.getPixels(rows, 0, w, 0, y, w, n);
            light.even(rows, n, y);
            if (darkRed) PhotoLight.darkenRed(rows, w * n);
            even.setPixels(rows, 0, w, 0, y, w, n);
        }
        return even;
    }

    /** from this share of red pixels on, the photo is read once more */
    private static final double RED_SHARE = 0.0005;

    /** Red writing is pale to the recogniser, which goes by brightness: once more with it darkened; each line as it is surer. */
    private static List<PhotoMarks.Row> readRed(TextRecognizer recognizer, Reading reading, List<PhotoMarks.Row> rows) throws InterruptedException {
        Bitmap dark = null;
        long t0 = System.currentTimeMillis();
        try {
            int w = reading.bitmap.getWidth(), h = reading.bitmap.getHeight(), step = 4;
            int[] line = new int[w];
            long red = 0;
            for (int y = 0; y < h; y += step) {
                reading.bitmap.getPixels(line, 0, w, 0, y, w, 1);
                red += PhotoLight.red(line, w);
            }
            if (red * step < RED_SHARE * w * h) return rows;
            dark = evened(reading.bitmap, true);
            List<PhotoMarks.Row> again = rows(Tasks.await(recognizer.process(InputImage.fromBitmap(dark, 0))));
            List<PhotoMarks.Row> out = PhotoTiles.merge(rows, again, true);
            int better = 0;
            for (int i = 0; i < rows.size(); i++) if (out.get(i) != rows.get(i)) better++;
            Log.i("photo", "red darkened: lines better=" + better + " new=" + (out.size() - rows.size()) + ", " + (System.currentTimeMillis() - t0) + " ms");
            return out;
        } catch (java.util.concurrent.ExecutionException | RuntimeException | OutOfMemoryError e) {
            Log.w("photo", "red not darkened", e);
            return rows;
        } finally {
            if (dark != null) dark.recycle();
        }
    }

    /** What lies within these corners as an upright picture. */
    private static Bitmap cut(Bitmap from, float[] corners, int width, int height) {
        Bitmap out = Bitmap.createBitmap(Math.max(1, width), Math.max(1, height), Bitmap.Config.ARGB_8888);
        out.eraseColor(android.graphics.Color.WHITE);
        paste(new android.graphics.Canvas(out), from, corners, 0, 0, width, height);
        return out;
    }

    private static void paste(android.graphics.Canvas canvas, Bitmap from, float[] corners, int x, int y, int width, int height) {
        android.graphics.Matrix m = new android.graphics.Matrix();
        float[] to = {x, y, x + width, y, x + width, y + height, x, y + height};
        if (!m.setPolyToPoly(corners, 0, to, 0, 4)) return;
        canvas.save();
        canvas.clipRect(x, y, x + width, y + height);
        canvas.drawBitmap(from, m, new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
        canvas.restore();
    }

    private static final long TILES_MS = 12_000L;

    /**
     * Small print once more, from the photo as it was taken, in tiles of about 1024 pixels (PhotoTiles).
     *
     * @param page the photo as it was decoded for reading
     * @param width the width the photo was taken at
     */
    private static List<PhotoMarks.Row> readTiles(TextRecognizer recognizer, File f, Bitmap page, int width, Reading reading, List<PhotoMarks.Row> first) throws InterruptedException {
        double finer = Math.max(1, (double) width / page.getWidth());
        PhotoTiles.Plan plan = PhotoTiles.plan(first, reading.bitmap.getWidth(), reading.bitmap.getHeight(), finer);
        if (plan == null) return first;
        long t0 = System.currentTimeMillis();
        List<PhotoMarks.Row> again = new ArrayList<>();
        int read = 0;
        Bitmap from = null;
        try {
            android.graphics.Matrix back = new android.graphics.Matrix();
            if (!reading.toPhoto.invert(back)) return first;
            double detail = Math.min(finer, plan.scale);
            boolean decode = detail > 1.05;   //else the photo has nothing more to show than the page
            for (List<PhotoTiles.Tile> row : plan.rows) {
                if (System.currentTimeMillis() - t0 > TILES_MS) break;
                android.graphics.Matrix toPage = new android.graphics.Matrix();
                if (decode) {   //one row of tiles at a time: the whole photo would not fit into the memory
                    android.graphics.RectF place = new android.graphics.RectF((float) row.get(0).read[0], (float) row.get(0).read[1], (float) row.get(row.size() - 1).read[2], (float) row.get(0).read[3]);
                    reading.toPhoto.mapRect(place);
                    int w = (int) Math.round(page.getWidth() * detail), h = (int) Math.round(page.getHeight() * detail);
                    float kx = (float) w / page.getWidth(), ky = (float) h / page.getHeight();
                    Rect crop = new Rect((int) Math.floor(place.left * kx), (int) Math.floor(place.top * ky), (int) Math.ceil(place.right * kx), (int) Math.ceil(place.bottom * ky));
                    if (!crop.intersect(0, 0, w, h)) continue;
                    from = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f), (decoder, info, source) -> {
                        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        decoder.setTargetSize(w, h);
                        decoder.setCrop(crop);
                    });
                    toPage.postTranslate(crop.left, crop.top);
                    toPage.postScale(1 / kx, 1 / ky);
                }
                toPage.postConcat(back);
                for (PhotoTiles.Tile t : row) {
                    if (System.currentTimeMillis() - t0 > TILES_MS) break;
                    android.graphics.Matrix m = new android.graphics.Matrix(toPage);
                    m.postTranslate((float) -t.read[0], (float) -t.read[1]);
                    m.postScale((float) plan.scale, (float) plan.scale);
                    Bitmap tile = Bitmap.createBitmap((int) Math.ceil((t.read[2] - t.read[0]) * plan.scale), (int) Math.ceil((t.read[3] - t.read[1]) * plan.scale), Bitmap.Config.ARGB_8888);
                    try {
                        tile.eraseColor(android.graphics.Color.WHITE);
                        new android.graphics.Canvas(tile).drawBitmap(decode ? from : page, m, new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
                        for (PhotoMarks.Row r : rows(Tasks.await(recognizer.process(InputImage.fromBitmap(tile, 0))))) {
                            PhotoMarks.Row placed = PhotoTiles.placed(r, t, plan.scale);
                            if (placed != null) again.add(placed);
                        }
                    } finally {
                        tile.recycle();
                    }
                    read++;
                }
                if (from != null) from.recycle();
                from = null;
            }
        } catch (java.util.concurrent.ExecutionException | java.io.IOException | RuntimeException | OutOfMemoryError e) {   //what was read so far counts
            Log.w("photo", "tiles not read", e);
        } finally {
            if (from != null) from.recycle();
        }
        List<PhotoMarks.Row> rows = PhotoTiles.merge(first, again);
        int better = 0;
        for (int i = 0; i < first.size(); i++) if (rows.get(i) != first.get(i)) better++;
        Log.i("photo", "tiles: " + read + " of " + plan.count() + ", " + Math.round(100 * plan.scale) + "%, finer=" + Math.round(100 * finer) + "%, lines better=" + better
                + " new=" + (rows.size() - first.size()) + ", " + (System.currentTimeMillis() - t0) + " ms");
        return rows;
    }

    /** One way of laying out one doubtful piece. */
    private static final class Try {
        final int row, from, to;
        /** one strip, or one cell for each character */
        final List<float[]> cells;

        Try(int row, int from, int to, List<float[]> cells) {
            this.row = row;
            this.from = from;
            this.to = to;
            this.cells = cells;
        }
    }

    /**
     * Doubtful pieces of lines are laid out in several ways, one below the other on one sheet, and the surest reading is
     * taken: level; each character upright by itself, all of one size with even gaps; tilted a little; short ones turned.
     */
    private static List<PhotoMarks.Row> readParts(TextRecognizer recognizer, Reading reading, List<PhotoMarks.Row> first, List<PhotoMarks.Row> rows) throws Exception {
        List<float[][]> symbols = symbolCorners(reading.text);
        for (int i = 0; i < rows.size(); i++) if (i >= first.size() || rows.get(i) != first.get(i)) {   //read again on a tile
            List<float[]> of = new ArrayList<>();
            for (PhotoFix.Char c : rows.get(i).chars) of.add(new float[]{c.left, c.top, c.right, c.top, c.right, c.bottom, c.left, c.bottom});
            if (i < symbols.size()) symbols.set(i, of.toArray(new float[0][])); else symbols.add(of.toArray(new float[0][]));
        }
        List<Try> tries = new ArrayList<>();
        int pieces = 0;
        for (int i = 0; i < rows.size(); i++) {
            PhotoMarks.Row r = rows.get(i);
            if (r.vertical() || r.chars.isEmpty() || !PhotoLines.hasContent(r.line.text)) continue;
            for (int[] p : PhotoParts.of(r, PhotoLevel.ownWay(PhotoLevel.Slant.of(r.corners)))) {
                if (pieces++ >= MAX_PIECES) break;
                float[] c = PhotoLevel.padded(PhotoParts.corners(r.corners, r.chars.subList(p[0], p[1] + 1)), 0.12);
                tries.add(new Try(i, p[0], p[1], java.util.Collections.singletonList(c)));
                List<float[]> cells = new ArrayList<>();
                for (int k = p[0]; k <= p[1]; k++) if (symbols.get(i)[k] != null) cells.add(PhotoLevel.padded(symbols.get(i)[k], 0.08));
                if (cells.size() == p[1] - p[0] + 1) tries.add(new Try(i, p[0], p[1], cells));
                tries.add(new Try(i, p[0], p[1], java.util.Collections.singletonList(PhotoParts.turned(c, 12))));
                tries.add(new Try(i, p[0], p[1], java.util.Collections.singletonList(PhotoParts.turned(c, -12))));
                if (p[1] - p[0] < 4) for (int q = 1; q <= 3; q++) tries.add(new Try(i, p[0], p[1], java.util.Collections.singletonList(PhotoParts.quarter(c, q))));
            }
        }
        if (tries.isEmpty()) return rows;
        java.util.Map<Long, List<PhotoFix.Char>> best = new java.util.TreeMap<>(java.util.Collections.reverseOrder());   //the last piece of a line first: the places before it stay
        java.util.Map<Long, Try> of = new java.util.HashMap<>();
        long end = System.currentTimeMillis() + PARTS_MS;
        try {
            for (int s = 0; s < tries.size() && System.currentTimeMillis() < end; s += SHEET_STRIPS) {
                List<Try> on = tries.subList(s, Math.min(tries.size(), s + SHEET_STRIPS));
                List<List<PhotoFix.Char>> read = readSheet(recognizer, reading.bitmap, on);
                for (int k = 0; k < on.size(); k++) {
                    Try t = on.get(k);
                    PhotoMarks.Row r = rows.get(t.row);
                    List<PhotoFix.Char> old = r.chars.subList(t.from, t.to + 1), now = read.get(k);
                    if (!PhotoParts.better(old, now)) continue;
                    long key = (long) t.row << 32 | t.from;
                    List<PhotoFix.Char> known = best.get(key);
                    if (known != null && PhotoParts.sure(known) >= PhotoParts.sure(now)) continue;
                    //its place in the photo is that of the piece
                    int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE, right = 0, bottom = 0;
                    for (PhotoFix.Char c : old) { left = Math.min(left, c.left); top = Math.min(top, c.top); right = Math.max(right, c.right); bottom = Math.max(bottom, c.bottom); }
                    List<PhotoFix.Char> placed = new ArrayList<>();
                    for (int n = 0; n < now.size(); n++) if (now.size() == old.size()) {
                        PhotoFix.Char o = old.get(n);
                        placed.add(new PhotoFix.Char(now.get(n).text, 0, o.left, o.top, o.right, o.bottom, now.get(n).sure));
                    } else placed.add(new PhotoFix.Char(now.get(n).text, 0, left + (right - left) * n / now.size(), top,
                            left + (right - left) * (n + 1) / now.size(), bottom, now.get(n).sure));
                    best.put(key, placed);
                    of.put(key, t);
                }
            }
        } catch (java.util.concurrent.ExecutionException | RuntimeException | OutOfMemoryError e) {
            Log.w("photo", "pieces not read again", e);
        }
        for (java.util.Map.Entry<Long, List<PhotoFix.Char>> e : best.entrySet()) {
            Try t = of.get(e.getKey());
            rows.set(t.row, PhotoParts.replaced(rows.get(t.row), t.from, t.to, e.getValue()));
        }
        Log.i("photo", "pieces: doubtful=" + pieces + " tries=" + tries.size() + " taken=" + best.size());
        return rows;
    }

    private static List<float[][]> symbolCorners(Text text) {
        List<float[][]> out = new ArrayList<>();
        for (Text.TextBlock b : text.getTextBlocks()) for (Text.Line line : b.getLines()) {
            List<float[]> of = new ArrayList<>();
            for (Text.Element element : line.getElements()) for (Text.Symbol symbol : element.getSymbols()) {
                android.graphics.Point[] p = symbol.getCornerPoints();
                of.add(p == null || p.length != 4 ? null : corners(p, new Rect(), false));
            }
            out.add(of.toArray(new float[0][]));
        }
        return out;
    }

    /** What is read on each strip, from left to right. */
    private static List<List<PhotoFix.Char>> readSheet(TextRecognizer recognizer, Bitmap photo, List<Try> tries) throws Exception {
        int pitch = STRIP * 8 / 5;
        Bitmap sheet = Bitmap.createBitmap(SHEET_WIDTH, pitch * tries.size() + STRIP, Bitmap.Config.ARGB_8888);
        try {
            sheet.eraseColor(android.graphics.Color.WHITE);
            android.graphics.Canvas canvas = new android.graphics.Canvas(sheet);
            for (int i = 0; i < tries.size(); i++) {
                int x = STRIP / 2, y = STRIP / 2 + i * pitch;
                List<float[]> cells = tries.get(i).cells;
                int total = 0;
                for (float[] c : cells) total += PhotoLevel.stripWidth(c, STRIP) + STRIP / 8;
                float fit = Math.min(1f, (float) (SHEET_WIDTH - STRIP) / Math.max(1, total));   //a long line is made smaller, not cut off
                int height = Math.max(8, Math.round(STRIP * fit));
                for (float[] c : cells) {
                    int w = PhotoLevel.stripWidth(c, height);
                    paste(canvas, photo, c, x, y, w, height);
                    x += w + height / 8;
                }
            }
            List<List<PhotoFix.Char>> out = new ArrayList<>();
            for (int i = 0; i < tries.size(); i++) out.add(new ArrayList<>());
            for (PhotoFix.Char c : characters(Tasks.await(recognizer.process(InputImage.fromBitmap(sheet, 0))))) {
                int i = ((c.top + c.bottom) / 2 - STRIP / 2) / pitch;
                if (i >= 0 && i < out.size()) out.get(i).add(c);
            }
            for (List<PhotoFix.Char> l : out) l.sort((a, b) -> Integer.compare(a.left + a.right, b.left + b.right));
            return out;
        } finally {
            sheet.recycle();
        }
    }

    /** The rows by the cells of the table's ruled lines, or null when there is no such table. */
    @Nullable
    private static List<PhotoMarks.Row> byCells(Bitmap photo, List<PhotoMarks.Row> rows, java.util.Map<Integer, int[]> cells) {
        long t0 = System.currentTimeMillis();
        Bitmap small = photo;
        try {
            double scale = Math.min(1, (double) PhotoGrid.SIDE / Math.max(photo.getWidth(), photo.getHeight()));
            if (scale < 1) small = Bitmap.createScaledBitmap(photo, Math.max(1, (int) Math.round(photo.getWidth() * scale)), Math.max(1, (int) Math.round(photo.getHeight() * scale)), true);
            int w = small.getWidth(), h = small.getHeight();
            int[] p = new int[w * h];
            small.getPixels(p, 0, w, 0, 0, w, h);
            for (int i = 0; i < p.length; i++) p[i] = ((p[i] >> 16 & 0xff) * 299 + (p[i] >> 8 & 0xff) * 587 + (p[i] & 0xff) * 114) / 1000;
            PhotoGrid grid = PhotoGrid.of(p, w, h);
            List<PhotoMarks.Row> out = grid.order(rows, (double) w / photo.getWidth(), cells);
            Log.i("photo", "grid: across=" + grid.across.size() + " down=" + grid.down.size() + " used=" + (out != null) + " rows=" + rows.size() + "->" + (out == null ? rows.size() : out.size())
                    + ", " + (System.currentTimeMillis() - t0) + " ms");
            return out;
        } catch (RuntimeException | OutOfMemoryError e) {   //read as without it
            Log.w("photo", "grid not looked for", e);
            return null;
        } finally {
            if (small != photo) small.recycle();
        }
    }

    /** Marks the characters the writer crossed out or blacked out. */
    private static void findStruck(Bitmap photo, List<PhotoMarks.Row> rows) {
        long end = System.currentTimeMillis() + 8_000L;
        for (PhotoMarks.Row r : rows) {
            if (r.chars.isEmpty()) continue;
            if (System.currentTimeMillis() > end) {
                Log.w("photo", "crossed out characters: out of time");
                break;
            }
            float[] c = PhotoLevel.padded(r.corners, 0.12);
            int width = PhotoLevel.stripWidth(c, PhotoInk.HEIGHT);
            if (width < PhotoInk.HEIGHT / 2 || width > 6000) continue;
            Bitmap strip = cut(photo, c, width, PhotoInk.HEIGHT);
            int[] pixels = new int[width * PhotoInk.HEIGHT];
            strip.getPixels(pixels, 0, width, 0, 0, width, PhotoInk.HEIGHT);
            strip.recycle();
            List<PhotoInk.Span> spans = PhotoInk.takenBack(pixels, width);
            if (spans.isEmpty()) continue;
            android.graphics.Matrix m = new android.graphics.Matrix();
            if (!m.setPolyToPoly(c, 0, new float[]{0, 0, width, 0, width, PhotoInk.HEIGHT, 0, PhotoInk.HEIGHT}, 0, 4)) continue;
            for (int k = 0; k < r.struck.length; k++) {
                PhotoFix.Char ch = r.chars.get(k);
                float[] middle = {(ch.left + ch.right) / 2f, (ch.top + ch.bottom) / 2f};
                m.mapPoints(middle);
                for (PhotoInk.Span s : spans) if (s.covers(middle[0])) (s.unsure ? r.maybe : r.struck)[k] = true;
            }
        }
    }

    /** The characters of the lines with something to read. */
    private static List<PhotoFix.Char> characters(Text recognised) {
        return PhotoMarks.chars(rows(recognised));
    }
}
