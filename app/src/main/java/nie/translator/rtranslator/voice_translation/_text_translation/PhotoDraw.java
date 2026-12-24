package nie.translator.rtranslator.voice_translation._text_translation;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import androidx.annotation.NonNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The photo with each translation drawn in the place of the words it translates: the words are covered with their
 * background (ruled lines stay, {@link PhotoPaint}), and the translation is fitted into their box ({@link PhotoFit}).
 * A translation that does not fit is not drawn: its words stay and get an orange frame, and the whole translation is in
 * the text below the photo.
 */
final class PhotoDraw {
    private PhotoDraw() {}

    /** the colour of the frame around a translation that was cut */
    static final int CUT_FRAME = 0xFFE07B00;
    /** the box is widened by this share of the height of its words, so that the soft edges of the strokes are covered too */
    private static final float MARGIN = 0.15f;
    /** a translation that grows into the blank paper to its right stays this share of the word height away from what is next */
    private static final float GAP = 0.4f;

    /** Words on the photo and their translation. */
    static final class Spot {
        final RectF box;
        final float wordHeight;
        final String translation;
        /** spots with the same column (not -1), such as the cells of one table column, get one size */
        final int column;

        Spot(@NonNull RectF box, float wordHeight, @NonNull String translation, int column) {
            this.box = box;
            this.wordHeight = wordHeight;
            this.translation = translation;
            this.column = column;
        }
    }

    /** A new picture; {@code photo} is not changed. */
    static Bitmap draw(@NonNull Bitmap photo, @NonNull List<Spot> spots, @NonNull Typeface font) {
        Bitmap out = photo.copy(Bitmap.Config.ARGB_8888, true);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(font);
        PhotoFit.Measure measure = (text, size) -> {
            paint.setTextSize(size);
            return paint.measureText(text);
        };
        float[] rights = new float[spots.size()];
        for (int i = 0; i < spots.size(); i++) rights[i] = room(photo, spots, i);   //on the photo as it was: the next words still there
        List<RectF> boxes = new ArrayList<>();
        for (int i = 0; i < spots.size(); i++) {
            Spot s = spots.get(i);
            float m = MARGIN * s.wordHeight;
            boxes.add(new RectF(clamp(Math.round(s.box.left - m), out.getWidth()), clamp(Math.round(s.box.top - m), out.getHeight()),
                    clamp(Math.round(Math.max(s.box.right + m, rights[i])), out.getWidth()), clamp(Math.round(s.box.bottom + m), out.getHeight())));
        }
        PhotoFit.Fit[] fits = fits(spots, boxes, measure);
        //all words are covered before anything is drawn: the boxes of close lines overlap by their margins
        PhotoPaint.Colours[] colours = new PhotoPaint.Colours[spots.size()];
        for (int i = 0; i < spots.size(); i++) {
            RectF b = boxes.get(i);
            int left = (int) b.left, top = (int) b.top, w = (int) b.width(), h = (int) b.height();
            if (fits[i].cut || fits[i].lines.isEmpty() || w <= 0 || h <= 0) continue;
            int[] px = new int[w * h];
            out.getPixels(px, 0, w, left, top, w, h);
            colours[i] = PhotoPaint.colours(px, w, h);
            out.setPixels(PhotoPaint.cover(px, w, h), 0, w, left, top, w, h);
        }
        for (int i = 0; i < spots.size(); i++) if (colours[i] == null) restore(photo, out, spots.get(i).box);
        Paint frame = new Paint(Paint.ANTI_ALIAS_FLAG);
        frame.setStyle(Paint.Style.STROKE);
        frame.setColor(CUT_FRAME);
        for (int i = 0; i < spots.size(); i++) {
            PhotoFit.Fit fit = fits[i];
            RectF b = boxes.get(i);
            if (fit.lines.isEmpty()) continue;
            if (fit.cut) {
                //does not fit: the words stay as they are, only framed (a cut "do not ..." would read as "do ...")
                Spot s = spots.get(i);
                float m = MARGIN * s.wordHeight;
                frame.setStrokeWidth(Math.max(2, s.wordHeight / 8));
                canvas.drawRect(s.box.left - m, s.box.top - m, s.box.right + m, s.box.bottom + m, frame);
                continue;
            }
            if (colours[i] == null) continue;
            paint.setTextSize(fit.size);
            paint.setColor(colours[i].text());
            Paint.FontMetrics fm = paint.getFontMetrics();
            float tall = PhotoFit.tall(fit.lines.size(), fit.size);
            float y = b.top + Math.max(0, (b.height() - tall) / 2) - fm.ascent * fit.size / (fm.descent - fm.ascent);
            for (String line : fit.lines) {
                canvas.drawText(line, b.left, y, paint);
                y += PhotoFit.LEADING * fit.size;
            }
        }
        return out;
    }

    /** words that stay: what the margin of a box beside them covered is put back */
    private static void restore(Bitmap photo, Bitmap out, RectF box) {
        int left = clamp(Math.round(box.left), out.getWidth()), top = clamp(Math.round(box.top), out.getHeight());
        int w = clamp(Math.round(box.right), out.getWidth()) - left, h = clamp(Math.round(box.bottom), out.getHeight()) - top;
        if (w <= 0 || h <= 0) return;
        int[] px = new int[w * h];
        photo.getPixels(px, 0, w, left, top, w, h);
        out.setPixels(px, 0, w, left, top, w, h);
    }

    /** each spot's fit; spots of one column together */
    private static PhotoFit.Fit[] fits(List<Spot> spots, List<RectF> boxes, PhotoFit.Measure measure) {
        PhotoFit.Fit[] out = new PhotoFit.Fit[spots.size()];
        Map<Integer, List<Integer>> columns = new HashMap<>();
        for (int i = 0; i < spots.size(); i++) {
            Spot s = spots.get(i);
            if (s.column < 0) out[i] = PhotoFit.fit(s.translation, boxes.get(i).width(), boxes.get(i).height(), s.wordHeight, measure);
            else columns.computeIfAbsent(s.column, k -> new ArrayList<>()).add(i);
        }
        for (List<Integer> column : columns.values()) {
            List<String> texts = new ArrayList<>();
            float[] widths = new float[column.size()], heights = new float[column.size()];
            float word = Float.MAX_VALUE;
            for (int j = 0; j < column.size(); j++) {
                int i = column.get(j);
                texts.add(spots.get(i).translation);
                widths[j] = boxes.get(i).width();
                heights[j] = boxes.get(i).height();
                word = Math.min(word, spots.get(i).wordHeight);
            }
            List<PhotoFit.Fit> fits = PhotoFit.sameSize(texts, widths, heights, word, measure);
            for (int j = 0; j < column.size(); j++) out[column.get(j)] = fits.get(j);
        }
        return out;
    }

    /**
     * Where the box of spot {@code i} may end on the right: the blank paper after its words, up to a ruled line, other
     * writing or the next spot on its line, less a gap.
     */
    private static float room(Bitmap photo, List<Spot> spots, int i) {
        RectF b = spots.get(i).box;
        float limit = photo.getWidth();
        for (Spot o : spots) if (o != spots.get(i) && o.box.left >= b.right && o.box.top < b.bottom && o.box.bottom > b.top) limit = Math.min(limit, o.box.left);
        int left = clamp(Math.round(b.left), photo.getWidth()), top = clamp(Math.round(b.top), photo.getHeight());
        int w = clamp(Math.round(limit), photo.getWidth()) - left, h = clamp(Math.round(b.bottom), photo.getHeight()) - top;
        if (w <= 0 || h <= 0) return b.right;
        int[] px = new int[w * h];
        photo.getPixels(px, 0, w, left, top, w, h);
        int words = Math.round(b.right) - left;
        int end = PhotoPaint.room(px, w, h, words + Math.round(GAP * spots.get(i).wordHeight), PhotoPaint.colours(px, w, h).paper);
        return Math.max(b.right, left + end - GAP * spots.get(i).wordHeight);
    }

    private static int clamp(int v, int max) {
        return Math.max(0, Math.min(max, v));
    }
}
