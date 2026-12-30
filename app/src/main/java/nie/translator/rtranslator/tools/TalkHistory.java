package nie.translator.rtranslator.tools;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.annotation.Nullable;

import java.io.File;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Supplier;

import javax.crypto.SecretKey;

/**
 * The history of the conversations (setting talkStage): the finished rows are written into encrypted files a few seconds
 * after they change ({@link TalkHistoryStore}), and stay until the user clears them. With the setting off nothing is
 * written. The files are read and written on one thread; its failures are logged without any text.
 */
public final class TalkHistory {
    /** the new conversation screen, with 対面 and the history (setting, off until seen on a device) */
    public static final String KEY = "talkStage";
    private static final String CLEARED = "talkHistoryCleared", ALIAS = "magi_talk_history", TAG = "talk_history";
    private static final long DELAY_MS = 3000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "talk-history");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static TalkHistoryStore store;   //worker only

    // main thread only
    @Nullable
    private static Supplier<List<ScreenOffStore.Row>> rows;
    @Nullable
    private static Context app;
    private static final Runnable WRITE = TalkHistory::writeNow;

    private TalkHistory() {}

    public static boolean on(@Nullable Context c) {
        return c != null && prefs(c).getBoolean(KEY, false);
    }

    private static SharedPreferences prefs(Context c) {
        return androidx.preference.PreferenceManager.getDefaultSharedPreferences(c);
    }

    /** a note that the rows on the screen will go: they stay in the history when it is on */
    public static String keptNote(Context c, int note) {
        String s = c.getString(note);
        return on(c) ? s + " " + c.getString(nie.translator.rtranslator.R.string.talk_kept_note) : s;
    }

    /** main thread: a conversation starts; {@code shown}: its rows now */
    public static void begin(Context context, Supplier<List<ScreenOffStore.Row>> shown) {
        app = context.getApplicationContext();
        rows = shown;
        long now = System.currentTimeMillis();
        run(app, s -> s.begin(now));
    }

    /** any thread: a row of the conversation changed */
    public static void rowsChanged() {
        MAIN.post(() -> {
            if (rows != null && !MAIN.hasCallbacks(WRITE)) MAIN.postDelayed(WRITE, DELAY_MS);
        });
    }

    /** main thread: the conversation ends: what is not written yet is */
    public static void end() {
        writeNow();
        rows = null;
    }

    private static void writeNow() {
        MAIN.removeCallbacks(WRITE);
        if (rows == null || !on(app)) return;
        final List<ScreenOffStore.Row> now = rows.get();
        run(app, s -> s.write(now));
    }

    private static String lastPhotoSource = "";
    private static long lastPhotoTime = 0;
    private static String lastPhotoFrom = "", lastPhotoTo = "";

    /** main thread: a photo was translated */
    public static void photo(Context context, String from, String to, String source, String translation) {
        if (!on(context)) return;
        //the same photo translated again takes the place of its row
        long now = lastPhotoSource.equals(source) ? lastPhotoTime : System.currentTimeMillis();
        lastPhotoSource = source;
        lastPhotoTime = now;
        lastPhotoFrom = from;
        lastPhotoTo = to;
        ScreenOffStore.Row r = new ScreenOffStore.Row(now, true, true, from, to, source, translation);
        run(context.getApplicationContext(), s -> s.photo(r));
    }

    /** main thread: the user took another wording for the photo translated last; a text that is not that photo's changes nothing */
    public static void photoReworded(Context context, String source, String translation) {
        if (source != null && !lastPhotoSource.isEmpty() && source.trim().equals(lastPhotoSource.trim()))
            photo(context, lastPhotoFrom, lastPhotoTo, lastPhotoSource, translation);
    }

    /** main thread: the newest rows, the conversation of now with them; {@code then} on the main thread */
    public static void read(Context context, int atLeast, Consumer<TalkHistoryStore.Read> then) {
        writeNow();
        run(context.getApplicationContext(), s -> {
            TalkHistoryStore.Read r = s.read(atLeast);
            if (r.lost > 0) Log.w(TAG, "files not read: " + r.lost);
            MAIN.post(() -> then.accept(r));
        });
    }

    public static void replace(Context context, TalkHistoryStore.Entry e, String text) {
        run(context.getApplicationContext(), s -> s.replace(e, text));
    }

    /** the user cleared the history; {@code then}: whether every file is gone, on the main thread */
    public static void clear(Context context, Consumer<Boolean> then) {
        MAIN.removeCallbacks(WRITE);
        lastPhotoSource = "";
        final long now = System.currentTimeMillis();
        prefs(context).edit().putLong(CLEARED, now).apply();
        run(context.getApplicationContext(), s -> {
            boolean all = s.clear(now);
            Log.i(TAG, "cleared=" + all);
            MAIN.post(() -> then.accept(all));
        });
    }

    private interface Work { void run(TalkHistoryStore s) throws Exception; }

    private static void run(Context c, Work w) {
        WORKER.execute(() -> {
            try {
                if (store == null) store = new TalkHistoryStore(new File(c.getNoBackupFilesDir(), "talk_history"), TalkHistory::key, prefs(c).getLong(CLEARED, 0));
                w.run(store);
            } catch (Exception e) {
                Log.w(TAG, "failed: " + e.getClass().getSimpleName());   //no message: it could hold a path
            }
        });
    }

    private static SecretKey key(File dir) throws IOException, GeneralSecurityException {
        return KeystoreFileKey.exists(dir) ? KeystoreFileKey.read(dir, ALIAS) : KeystoreFileKey.make(dir, ALIAS);
    }
}
