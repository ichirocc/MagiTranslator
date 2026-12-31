package nie.translator.rtranslator.voice_translation._text_translation;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The photo with each translation drawn in the place of the words it translates: the words are covered with their
 * background (ruled lines stay, {@link PhotoPaint}), and the translation is fitted into their box ({@link PhotoFit}).
 * A translation that does not fit is numbered under the picture ({@link PhotoList}), its words covered and framed in orange
 * with the number. Words stay only where there is no translation, where the edge of the photo cuts the sentence, or when
 * there is no list: then the whole translation is in the text below the photo.
 */
final class PhotoDraw {
    private PhotoDraw() {}

    /** the colour of the frame around a translation that was cut */
    static final int CUT_FRAME = 0xFFE07B00;
    /** the round behind a number: darker than the frame, so that the white number is read (5 to 1) */
    private static final int NUMBER_ROUND = 0xFFB34700;
    /** the box is widened by this share of the height of its words, so that the soft edges of the strokes are covered too */
    private static final float MARGIN = 0.15f;
    /** a translation that grows into the blank paper to its right stays this share of the word height away from what is next */
    private static final float GAP = 0.4f;

    /** Words on the photo and their translation. */
    static final class Spot {
        final RectF box;
        /** the corners of the line (clockwise from the start: start top, end top, end bottom, start bottom); a tilted line is covered and drawn along its slant */
        final float[] corners;
        final float wordHeight;
        /** null: these words stay as they are, in a frame */
        @Nullable
        final String translation;
        /** spots with the same column (not -1), such as the cells of one table column, get one size */
        final int column;

        Spot(@NonNull RectF box, float wordHeight, @NonNull String translation, int column) {
            this(box, null, wordHeight, translation, column);
        }

        /** @param corners as {@code PhotoMarks.Row.corners}; null: the upright {@code box} */
        Spot(@NonNull RectF box, @Nullable float[] corners, float wordHeight, @Nullable String translation, int column) {
            this.box = box;
            this.corners = corners != null && corners.length == 8 ? corners : PhotoStrip.corners(box.left, box.top, box.right, box.bottom);
            this.wordHeight = wordHeight;
            this.translation = translation;
            this.column = column;
        }
    }

    /** A new picture; {@code photo} is not changed. */
    static Bitmap draw(@NonNull Bitmap photo, @NonNull List<Spot> spots, @NonNull Typeface font) {
        return draw(photo, spots, font, null);
    }

    /**
     * @param cutNote when given (setting photoList): the translations that do not fit are numbered and written under the
     *                photo, and so are those of sentences the edge of the photo cuts, which get this note
     */
    static Bitmap draw(@NonNull Bitmap photo, @NonNull List<Spot> spots, @NonNull Typeface font, @Nullable String cutNote) {
        Bitmap out = photo.copy(Bitmap.Config.ARGB_8888, true);
        int iw = out.getWidth(), ih = out.getHeight();
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(font);
        PhotoFit.Measure measure = (text, size) -> {
            paint.setTextSize(size);
            return paint.measureText(text);
        };
        //on the photo as it was: the next words still there
        PhotoStrip[] words = new PhotoStrip[spots.size()], strips = new PhotoStrip[spots.size()];
        for (int i = 0; i < spots.size(); i++) {
            words[i] = PhotoStrip.of(spots.get(i).corners, MARGIN * spots.get(i).wordHeight, 0);
            strips[i] = room(photo, spots, words, i);
        }
        PhotoFit.Fit[] fits = fits(spots, strips, measure);
        List<Integer> listed = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        if (cutNote != null) for (int i = 0; i < spots.size(); i++) {
            Spot spot = spots.get(i);
            if (spot.translation == null) continue;
            boolean edge = PhotoList.cutByEdge(spot.corners, spot.wordHeight, iw, ih);
            if (edge) fits[i] = new PhotoFit.Fit(spot.wordHeight, new ArrayList<>(), true);   //its words stay
            if (!fits[i].cut) continue;
            listed.add(i);
            texts.add(edge ? spot.translation + "\n" + cutNote : spot.translation);
        }
        float size = Math.max(12, PhotoList.SIZE * iw);
        List<PhotoList.Entry> entries = PhotoList.entries(texts, iw - 2.6f * size - size, PhotoList.HIGHEST * ih, size, measure);
        //their translation is in the list: the words need not stay (the photo as it was is one tap away)
        boolean[] covered = new boolean[spots.size()];
        for (PhotoList.Entry e : entries) {
            int i = listed.get(e.number - 1);
            covered[i] = !PhotoList.cutByEdge(spots.get(i).corners, spots.get(i).wordHeight, iw, ih);
        }
        //all words are covered before anything is drawn: the strips of close lines overlap by their margins
        PhotoPaint.Colours[] colours = new PhotoPaint.Colours[spots.size()];
        for (int i = 0; i < spots.size(); i++) {
            PhotoStrip s = covered[i] ? words[i] : strips[i];
            int[] b = s.bounds(iw, ih);
            int w = b[2] - b[0], h = b[3] - b[1];
            if (!covered[i] && (fits[i].cut || fits[i].lines.isEmpty()) || s.w <= 0 || s.h <= 0 || w <= 0 || h <= 0) continue;
            int[] part = new int[w * h];
            out.getPixels(part, 0, w, b[0], b[1], w, h);
            int[] before = s.sample(part, b);
            colours[i] = PhotoPaint.colours(before, s.w, s.h);
            s.putBack(part, b, PhotoPaint.cover(before, s.w, s.h), PhotoPaint.rules(before, s.w, s.h));
            out.setPixels(part, 0, w, b[0], b[1], w, h);
        }
        //words that stay: what the margin of a strip beside them covered is put back
        for (int i = 0; i < spots.size(); i++) if (colours[i] == null) {
            int[] b = words[i].bounds(iw, ih);
            int w = b[2] - b[0], h = b[3] - b[1];
            if (w <= 0 || h <= 0) continue;
            int[] was = new int[w * h], part = new int[w * h];
            photo.getPixels(was, 0, w, b[0], b[1], w, h);
            out.getPixels(part, 0, w, b[0], b[1], w, h);
            words[i].copyInside(was, part, b);
            out.setPixels(part, 0, w, b[0], b[1], w, h);
        }
        Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);
        frame.setStyle(Paint.Style.STROKE);
        frame.setColor(CUT_FRAME);
        for (int i = 0; i < spots.size(); i++) {
            PhotoFit.Fit fit = fits[i];
            if (fit.lines.isEmpty() && !fit.cut) continue;
            canvas.save();
            if (fit.cut) {
                //does not fit: never drawn cut (a cut "do not ..." would read as "do ..."), only framed
                PhotoStrip s = words[i];
                canvas.translate(s.ox, s.oy);
                canvas.rotate(s.degrees());
                frame.setStrokeWidth(Math.max(2, spots.get(i).wordHeight / 8));
                canvas.drawRect(0, 0, s.w, s.h, frame);
            } else if (colours[i] != null) {
                PhotoStrip s = strips[i];
                canvas.translate(s.ox, s.oy);
                canvas.rotate(s.degrees());
                paint.setTextSize(fit.size);
                paint.setColor(colours[i].text());
                Paint.FontMetrics fm = paint.getFontMetrics();
                float tall = PhotoFit.tall(fit.lines.size(), fit.size);
                float y = Math.max(0, (s.h - tall) / 2) - fm.ascent * fit.size / (fm.descent - fm.ascent);
                for (String line : fit.lines) {
                    canvas.drawText(line, 0, y, paint);
                    y += PhotoFit.LEADING * fit.size;
                }
            }
            canvas.restore();
        }
        return entries.isEmpty() ? out : withList(out, spots, listed, entries, paint, size);
    }

    /** The picture with a number at each spot of {@code listed}, and their translations under it by number. */
    private static Bitmap withList(Bitmap picture, List<Spot> spots, List<Integer> listed, List<PhotoList.Entry> entries, Paint paint, float size) {
        int iw = picture.getWidth(), ih = picture.getHeight();
        float left = 2.6f * size;
        Canvas onPhoto = new Canvas(picture);
        float high = size;
        for (PhotoList.Entry e : entries) {
            Spot spot = spots.get(listed.get(e.number - 1));
            float round = Math.max(0.5f * spot.wordHeight, 0.4f * size);
            //beside the start of the words, over the frame; inside the photo
            float x = Math.max(round, Math.min(iw - round, (spot.corners[0] + spot.corners[6]) / 2 - round));
            float y = Math.max(round, Math.min(ih - round, (spot.corners[1] + spot.corners[7]) / 2));
            number(onPhoto, paint, e.number, x, y, round);
            high += PhotoList.tall(e.lines.size(), size);
        }
        Bitmap all = Bitmap.createBitmap(iw, ih + Math.round(high), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(all);
        canvas.drawColor(0xFFFFFFFF);
        canvas.drawBitmap(picture, 0, 0, null);
        picture.recycle();
        float top = ih + size;
        for (PhotoList.Entry e : entries) {
            number(canvas, paint, e.number, 1.3f * size, top + size / 2, 0.75f * size);
            paint.setTextSize(size);
            paint.setColor(0xFF1A1A1A);
            Paint.FontMetrics fm = paint.getFontMetrics();
            float y = top - fm.ascent * size / (fm.descent - fm.ascent);
            for (String line : e.lines) {
                canvas.drawText(line, left, y, paint);
                y += PhotoFit.LEADING * size;
            }
            top += PhotoList.tall(e.lines.size(), size);
        }
        return all;
    }

    /** a white number on a round of the colour of the frame */
    private static void number(Canvas canvas, Paint paint, int number, float x, float y, float round) {
        String n = String.valueOf(number);
        paint.setColor(NUMBER_ROUND);
        canvas.drawCircle(x, y, round, paint);
        paint.setColor(0xFFFFFFFF);
        paint.setTextSize(n.length() > 1 ? round : 1.3f * round);
        Paint.FontMetrics fm = paint.getFontMetrics();
        canvas.drawText(n, x - paint.measureText(n) / 2, y - (fm.ascent + fm.descent) / 2, paint);
    }

    /** each spot's fit; spots of one column together */
    private static PhotoFit.Fit[] fits(List<Spot> spots, PhotoStrip[] strips, PhotoFit.Measure measure) {
        PhotoFit.Fit[] out = new PhotoFit.Fit[spots.size()];
        Map<Integer, List<Integer>> columns = new HashMap<>();
        for (int i = 0; i < spots.size(); i++) {
            Spot s = spots.get(i);
            if (s.translation == null) out[i] = new PhotoFit.Fit(s.wordHeight, new ArrayList<>(), true);
            else if (s.column < 0) out[i] = PhotoFit.fit(s.translation, strips[i].w, strips[i].h, s.wordHeight, measure);
            else columns.computeIfAbsent(s.column, k -> new ArrayList<>()).add(i);
        }
        for (List<Integer> column : columns.values()) {
            List<String> texts = new ArrayList<>();
            float[] widths = new float[column.size()], heights = new float[column.size()];
            float word = Float.MAX_VALUE;
            for (int j = 0; j < column.size(); j++) {
                int i = column.get(j);
                texts.add(spots.get(i).translation);
                widths[j] = strips[i].w;
                heights[j] = strips[i].h;
                word = Math.min(word, spots.get(i).wordHeight);
            }
            List<PhotoFit.Fit> fits = PhotoFit.sameSize(texts, widths, heights, word, measure);
            for (int j = 0; j < column.size(); j++) out[column.get(j)] = fits.get(j);
        }
        return out;
    }

    /**
     * The strip of spot {@code i} grown along its line into the blank paper after its words, up to a ruled line, other
     * writing, the next spot on its line or the edge of the photo, less a gap.
     */
    private static PhotoStrip room(Bitmap photo, List<Spot> spots, PhotoStrip[] words, int i) {
        PhotoStrip s = words[i];
        float gap = GAP * spots.get(i).wordHeight;
        float end = s.w;   //the words with their margin
        float limit = end + s.roomInPhoto(end, photo.getWidth(), photo.getHeight());
        for (int k = 0; k < spots.size(); k++) {
            if (k == i) continue;
            float[] c = spots.get(k).corners;
            float t = Float.MAX_VALUE;
            boolean beside = false;
            for (int q = 0; q < 4; q++) {
                float across = s.across(c[2 * q], c[2 * q + 1]);
                if (across > 0 && across < s.h) beside = true;
                t = Math.min(t, s.along(c[2 * q], c[2 * q + 1]));
            }
            if (beside && t >= end - 1) limit = Math.min(limit, t);
        }
        if (limit - end < 2 * gap) return s;
        PhotoStrip longest = s.length((int) Math.floor(limit));
        int[] b = longest.bounds(photo.getWidth(), photo.getHeight());
        int w = b[2] - b[0], h = b[3] - b[1];
        if (w <= 0 || h <= 0) return s;
        int[] part = new int[w * h];
        photo.getPixels(part, 0, w, b[0], b[1], w, h);
        int[] px = longest.sample(part, b);
        int found = PhotoPaint.room(px, longest.w, longest.h, Math.round(end + gap), PhotoPaint.colours(px, longest.w, longest.h).paper);
        return s.length(Math.max(s.w, Math.round(Math.min(found, limit) - gap)));
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(max, v));
    }
}
