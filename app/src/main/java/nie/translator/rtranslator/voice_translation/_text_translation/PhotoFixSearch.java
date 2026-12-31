package nie.translator.rtranslator.voice_translation._text_translation;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

import nie.translator.rtranslator.jane.MagiText;
import nie.translator.rtranslator.tools.AppForeground;
import nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaFix;

/**
 * magi.442: looks for misread characters in the text of a photo with Gemini Nano (on the phone). The way of
 * "Rewrite, Then Veto" (arXiv 2611.05539): the model writes the lines again, the differences are split into small
 * changes (PhotoFix), and each is accepted or not. Here the user is the one who accepts, with the piece of the photo
 * beside the change.
 */
final class PhotoFixSearch {
    /** One change to offer. */
    static final class Offer {
        final PhotoFix.Candidate change;
        /** the characters in the photo, null when their place is not known */
        @Nullable final Bitmap piece;
        /** how sure ML Kit was of the least sure character, in percent; -1 when not known */
        final int sure;

        Offer(PhotoFix.Candidate change, @Nullable Bitmap piece, int sure) {
            this.change = change;
            this.piece = piece;
            this.sure = sure;
        }
    }

    interface Listener {
        /**
         * @param offers   the changes and doubtful places, null when there are none and Gemini Nano could not be asked; on the main thread, not after cancel()
         * @param complete false: only a part of the text was looked at
         * @param asked    false: Gemini Nano gave no answer, only doubtful characters are listed
         */
        void onFound(@Nullable List<Offer> offers, boolean complete, boolean asked);
    }

    private volatile boolean cancelled = false;
    private volatile boolean complete = false;
    private volatile boolean nanoAnswered = false;

    void cancel() {
        cancelled = true;
    }

    static PhotoFixSearch start(@NonNull android.content.Context context, @NonNull PhotoReader.Photo photo, @NonNull Listener listener) {
        PhotoFixSearch search = new PhotoFixSearch();
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            List<Offer> offers = null;
            try {
                offers = search.run(context.getApplicationContext(), photo);
            } catch (Exception | OutOfMemoryError e) {
                Log.e("photo_fix", "search failed", e);
            }
            List<Offer> found = offers;
            main.post(() -> {
                if (!search.cancelled) listener.onFound(found, search.complete, search.nanoAnswered);
            });
        }, "photoFix").start();
        return search;
    }

    @Nullable
    private List<Offer> run(android.content.Context context, PhotoReader.Photo photo) throws InterruptedException {
        long t0 = System.currentTimeMillis();
        rust = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).getBoolean(PhotoPage.KEY, false);
        String asks = pick("photo_ask", () -> {
            List<PhotoFix.Chunk> c = PhotoFix.chunks(photo.text);
            return PhotoRepair.chunks(c, PhotoFix.cutShort(photo.text, c));
        }, photo.text);
        List<PhotoFix.Chunk> chunks = PhotoRepair.readChunks(asks);
        List<PhotoFix.Candidate> all = new ArrayList<>();
        int answered = 0, asked = 0, failed = 0;
        for (int i = 0; i < chunks.size(); i++) {
            //Gemini Nano answers only an app on the screen: the search waits while it is left
            while (!cancelled && !AppForeground.isForeground()) Thread.sleep(300);
            if (cancelled) return null;
            PhotoFix.Chunk chunk = chunks.get(i);
            asked++;
            String answer = NanoJaFix.askAboutPhoto(chunk.prompt, chunk.chars, () -> cancelled);
            if (cancelled) return null;
            if (answer == null && !AppForeground.isForeground()) { i--; asked--; continue; }   //left meanwhile: asked again
            if (answer == null) {
                if (++failed >= 2 || !NanoJaFix.usable()) break;   //not ready, paused: the rest would fail too
                continue;
            }
            answered++;
            failed = 0;
            all.addAll(changes("photo_answer", () -> PhotoFix.candidates(photo.text, chunk, answer), photo.text, String.valueOf(chunk.from), String.valueOf(chunk.to), answer));
            Log.i("photo_fix", "answer " + (i + 1) + ": " + PhotoFix.tally(photo.text, chunk, answer));
        }
        nanoAnswered = answered > 0;
        complete = answered == chunks.size() && !PhotoRepair.cutShort(asks);
        int found = all.size();
        List<Offer> offers = new ArrayList<>();
        int[] places = PhotoFix.places(photo.text, photo.chars);
        List<String> books = ((nie.translator.rtranslator.Global) context).getTranslator() == null ? new ArrayList<>() : ((nie.translator.rtranslator.Global) context).getTranslator().phrasesJapanese();
        List<PhotoFix.Candidate> shown = changes("photo_phrases", () -> PhotoPhrases.find(photo.text, books), photo.text, String.join("\n", books));   //also without Gemini Nano
        int phrases = shown.size();
        for (PhotoFix.Candidate c : all.subList(0, Math.min(found, PhotoFix.MAX_CANDIDATES))) {
            boolean known = false;   //the phrase holds the whole of it
            for (PhotoFix.Candidate p : shown.subList(0, phrases)) known |= c.start < p.start + Math.max(1, p.before.length()) && p.start < c.start + Math.max(1, c.before.length());
            if (!known) shown.add(c);
        }
        String[] reads = PhotoSecondTpu.read(context, photo, () -> cancelled);   //trial photoSecond: null when it is off or cannot be used
        if (cancelled) return null;
        List<PhotoFix.Candidate> second = reads == null ? new ArrayList<>()
                : changes("photo_second", () -> PhotoSecond.find(photo.text, photo.chars, places, reads, shown), photo.text, PhotoRepair.chars(photo.chars), PhotoRepair.reads(reads), PhotoRepair.candidates(shown));
        shown.addAll(second);
        List<List<String>> cells = cells(photo);
        List<PhotoFix.Candidate> shapes = changes("photo_shapes", () -> PhotoShapes.find(photo.text, shown, cells), photo.text, PhotoRepair.candidates(shown), PhotoPage.writeCells(cells));   //times, measurements, half-width kana: also without Gemini Nano
        shown.addAll(shapes);
        List<PhotoFix.Candidate> doubtful = changes("photo_doubtful", () -> PhotoFix.doubtful(photo.text, photo.chars, places, shown), photo.text, PhotoRepair.chars(photo.chars), PhotoRepair.candidates(shown));   //also without Gemini Nano
        shown.addAll(doubtful);
        BitmapRegionDecoder decoder = null;
        for (PhotoFix.Candidate c : shown) {
            Bitmap piece = null;
            int[] box = PhotoFix.box(photo.text, photo.chars, places, c);
            if (box != null && photo.jpeg != null) {
                try {
                    if (decoder == null) decoder = BitmapRegionDecoder.newInstance(photo.jpeg, 0, photo.jpeg.length);
                    Rect r = new Rect(box[0], box[1], box[2], box[3]);
                    if (r.intersect(0, 0, decoder.getWidth(), decoder.getHeight())) {
                        BitmapFactory.Options o = new BitmapFactory.Options();
                        o.inSampleSize = Math.max(1, Integer.highestOneBit(Math.max(1, Math.min(r.width(), r.height()) / 160)));
                        piece = decoder.decodeRegion(r, o);
                    }
                } catch (Exception | OutOfMemoryError e) {
                    Log.w("photo_fix", "piece not shown: " + e.getClass().getSimpleName());
                }
            }
            offers.add(new Offer(c, piece, PhotoFix.sure(photo.chars, places, c)));
        }
        if (decoder != null) decoder.recycle();
        StringBuilder sure = new StringBuilder();   //whether ML Kit's own doubt points at the misread ones: to be judged from device logs
        for (Offer o : offers) sure.append(sure.length() > 0 ? "," : "").append(o.sure);
        Log.i("photo_fix", "found=" + found + " offered=" + offers.size() + " second=" + (reads == null ? "-" : second.size()) + " phrases=" + phrases + " shapes=" + shapes.size() + " doubtful=" + doubtful.size() + " sure=[" + sure + "] page_sure=" + PhotoFix.averageSure(photo.chars)
                + " asked=" + asked + "/" + chunks.size() + " answered=" + answered + " in " + (System.currentTimeMillis() - t0) + " ms");
        return answered == 0 && !chunks.isEmpty() && offers.isEmpty() ? null : offers;
    }

    /** the setting rustPhoto: the rules of the changes in Rust, by the mode of {@link MagiText} */
    private boolean rust;

    private String pick(String kind, MagiText.Rule java, String... fields) {
        return rust ? MagiText.pick(kind, java, fields) : java.run();
    }

    private List<PhotoFix.Candidate> changes(String kind, java.util.function.Supplier<List<PhotoFix.Candidate>> java, String... fields) {
        return rust ? PhotoRepair.readCandidates(MagiText.pick(kind, () -> PhotoRepair.candidates(java.get()), fields)) : java.get();
    }

    /** the table the photo was read from: a room number of four digits is told from a time by its column */
    private List<List<String>> cells(PhotoReader.Photo photo) {
        try {
            return photo.rows.isEmpty() ? null : PhotoPage.readCells(pick("photo_cells", () -> PhotoPage.writeCells(PhotoOrder.cells(photo.rows)), PhotoPage.rows(photo.rows)));
        } catch (RuntimeException e) {
            Log.w("photo_fix", "table not looked at", e);
            return null;
        }
    }
}
