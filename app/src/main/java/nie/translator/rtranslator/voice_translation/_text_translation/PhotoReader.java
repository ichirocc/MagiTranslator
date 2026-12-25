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
        /** magi.445: what the writer had crossed out and is not in the text, and the photo with it */
        final List<String> removed;
        @Nullable final Photo withRemoved;
        /** magi.446: words perhaps crossed out, still in the text, and the photo without them */
        List<String> maybe = new ArrayList<>();
        @Nullable Photo withoutMaybe = null;
        /** the printed lines the text was read from, in the coordinates of {@link #jpeg}: where the translation goes back (PhotoOverlay) */
        List<PhotoMarks.Row> rows = new ArrayList<>();
        /** the tables of the photo with their rows and columns (tabs between the cells), null without one or with the setting off */
        @Nullable String table = null;

        Photo(String text, List<PhotoFix.Char> chars, @Nullable byte[] jpeg, List<String> removed, @Nullable Photo withRemoved) {
            this.removed = removed;
            this.withRemoved = withRemoved;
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
        } catch (java.util.concurrent.ExecutionException | RuntimeException | OutOfMemoryError e) {
            Log.w("photo", "not turned", e);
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
                Reading level = readLevel(recognizer, reading);
                if (level != reading && reading.bitmap != bitmap) reading.bitmap.recycle();
                reading = level;
                Reading even = readEven(recognizer, reading);
                if (even != reading && reading.bitmap != bitmap) reading.bitmap.recycle();
                reading = even;
                List<PhotoMarks.Row> rows = readParts(recognizer, reading);
                try {
                    findStruck(reading.bitmap, rows);
                } catch (RuntimeException | OutOfMemoryError e) {
                    Log.w("photo", "crossed out characters not looked for", e);
                }
                rows = PhotoMarks.split(rows);   //before anything is taken out: its place is no gap
                List<PhotoMarks.Row> ordered = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PhotoOrder.KEY, true)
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
                if (whole != null) whole.rows = all;
                photo = new Photo(text, PhotoMarks.chars(shown), picture, kept.removed, whole);
                photo.rows = shown;
                List<PhotoMarks.Row> doubted = PhotoMarks.withMaybe(rows);
                if (doubted != null) {
                    PhotoMarks.Result less = PhotoMarks.apply(doubted);
                    String shorter = PhotoLines.join(PhotoMarks.blocks(less.rows));
                    if (PhotoLines.hasJapanese(shorter)) {
                        photo.maybe = PhotoMarks.maybe(rows);
                        photo.withoutMaybe = new Photo(shorter, PhotoMarks.chars(less.rows), picture, less.removed, whole != null ? whole : photo);   //putting back brings all of them back
                        photo.withoutMaybe.rows = less.rows;
                    }
                }
                if (androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PhotoOrder.TABLE_KEY, false)) {
                    try {
                        photo.table = table(reading.bitmap, shown);   //the same for the photo with or without what was crossed out
                        if (whole != null) whole.table = photo.table;
                        if (photo.withoutMaybe != null) photo.withoutMaybe.table = photo.table;
                    } catch (RuntimeException | OutOfMemoryError e) {
                        Log.w("photo", "table not made", e);
                    }
                }
                Log.i("photo", "read in " + (System.currentTimeMillis() - t0) + " ms, " + bitmap.getWidth() + "x" + bitmap.getHeight() + ", turned=" + reading.turn + ", chars=" + text.length() + ", crossed out=" + kept.removed.size() + ", perhaps=" + photo.maybe.size() + ", reordered=" + reordered + ", table=" + (photo.table != null));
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

    /** the longer side of the copy the ruled lines are looked for in: a whole photo of 3072 px would take 36 MB */
    private static final int RULES_SIDE = 2048;

    /** The tables of the photo, cells by its ruled lines where they make a grid ({@link PhotoOrder#cells(List, PhotoRules)}); null without one. */
    @Nullable
    private static String table(Bitmap picture, List<PhotoMarks.Row> rows) {
        int side = Math.max(picture.getWidth(), picture.getHeight());
        float k = side > RULES_SIDE ? (float) side / RULES_SIDE : 1f;
        Bitmap small = k > 1f ? Bitmap.createScaledBitmap(picture, Math.max(1, Math.round(picture.getWidth() / k)), Math.max(1, Math.round(picture.getHeight() / k)), true) : picture;
        int w = small.getWidth(), h = small.getHeight();
        int[] g = new int[w * h];
        small.getPixels(g, 0, w, 0, 0, w, h);
        if (small != picture) small.recycle();
        for (int i = 0; i < g.length; i++) {
            int p = g[i];
            g[i] = (299 * ((p >> 16) & 255) + 587 * ((p >> 8) & 255) + 114 * (p & 255)) / 1000;
        }
        PhotoRules rules = PhotoRules.of(g, w, h);
        List<List<String>> cells = PhotoOrder.cells(rows, k > 1f ? rules.scaled(k) : rules);
        if (cells == null) return null;
        for (List<String> row : cells) if (row.size() > 1) return PhotoOrder.tabbed(cells);
        return null;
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
        if (page == null) return first;
        Bitmap level = null;
        boolean taken = false;
        try {
            level = cut(first.bitmap, page.from, page.width, page.height);
            Reading r = read(recognizer, level, first.turn);
            taken = PhotoTurn.score(r.chars) >= PhotoTurn.score(first.chars) * 0.98;   //as good: the lines are easier to join
            Log.i("photo", "level: " + Math.round(PhotoTurn.score(first.chars)) + " -> " + Math.round(PhotoTurn.score(r.chars)) + " taken=" + taken);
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
            int w = first.bitmap.getWidth(), h = first.bitmap.getHeight();
            PhotoLight light = new PhotoLight(w, h);
            int[] rows = new int[w * PhotoLight.CELL];
            for (int y = 0; y < h; y += PhotoLight.CELL) {
                int n = Math.min(PhotoLight.CELL, h - y);
                first.bitmap.getPixels(rows, 0, w, 0, y, w, n);
                light.measure(rows, n, y / PhotoLight.CELL);
            }
            light.smooth();
            even = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < h; y += PhotoLight.CELL) {
                int n = Math.min(PhotoLight.CELL, h - y);
                first.bitmap.getPixels(rows, 0, w, 0, y, w, n);
                light.even(rows, n, y);
                even.setPixels(rows, 0, w, 0, y, w, n);
            }
            Reading r = read(recognizer, even, first.turn);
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
    private static List<PhotoMarks.Row> readParts(TextRecognizer recognizer, Reading reading) throws Exception {
        List<PhotoMarks.Row> rows = rows(reading.text);
        List<float[][]> symbols = symbolCorners(reading.text);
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
