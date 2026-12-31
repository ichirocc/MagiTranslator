package nie.translator.rtranslator.tools;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import androidx.preference.PreferenceManager;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

import nie.translator.rtranslator.downloader.GitHubFiles;
import nie.translator.rtranslator.jane.UserDictionary;
import nie.translator.rtranslator.jane.UserGlossary;

/**
 * A newer version of the user's own dictionary is fetched without a tap. The address is the one the user typed in the
 * settings (userDictionaryUrl); the file's version is the mark the server gives it (ETag), kept with the day it was
 * fetched. At the app's start, at most every {@link #EVERY_MS}, the server is asked whether the file still carries
 * that mark; a changed file is imported as the settings screen would: a word table adds its new words and keeps the
 * stored ones, any other dictionary replaces the stored one of its kind. Only jane dictionaries: a model, a key or a
 * web page at the address is left to the settings screen. The log gets counts only.
 */
public final class AutoDictionary {
    private AutoDictionary() {}

    private static final String TAG = "auto_dictionary", PREFS = "auto_dictionary";
    static final long EVERY_MS = 6 * 3600_000L;

    public static void init(final Context app) {
        new Thread(() -> {
            try {
                look(app.getApplicationContext());
            } catch (RuntimeException e) {
                Log.w(TAG, "not looked: " + e.getClass().getSimpleName());
            }
        }, "auto-dictionary").start();
    }

    /** what the settings screen shows under the address: when the file was last fetched; "" when never */
    public static String version(Context c) {
        long at = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("fetchedAt", 0);
        return at == 0 ? "" : new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(new java.util.Date(at));
    }

    /** the user deleted the dictionaries (true): they do not come back by themselves until one is imported from the address again (false) */
    public static void deleted(Context c, boolean gone) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("deleted", gone).apply();
    }

    static void look(Context app) {
        String url = PreferenceManager.getDefaultSharedPreferences(app).getString("userDictionaryUrl", "").trim();
        if (url.isEmpty() || !GitHubFiles.isAllowed(url)) return;
        SharedPreferences mine = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (mine.getBoolean("deleted", false)) return;
        long now = System.currentTimeMillis();
        boolean same = url.equals(mine.getString("url", null));
        if (same && Math.abs(now - mine.getLong("lookedAt", 0)) < EVERY_MS) return;
        String etag = same ? mine.getString("etag", null) : null;
        String[] mark = new String[1];
        byte[] data;
        try (InputStream in = GitHubFiles.openIfChanged(url, etag, mark)) {
            data = in == null ? null : read(in);
            mine.edit().putString("url", url).putLong("lookedAt", now).apply();   //after the reading: one cut off is tried again at the next start
            if (in == null) { Log.i(TAG, "unchanged"); return; }
        } catch (IOException e) {
            Log.i(TAG, "not fetched: " + e.getClass().getSimpleName());   //no network, or the file is gone: asked again next time
            return;
        }
        if (data == null || !dictionary(data)) {
            mine.edit().putString("etag", mark[0]).apply();   //not asked for again until it changes
            Log.i(TAG, "the file at the address is no dictionary: left to the settings screen");
            return;
        }
        File dir = new File(app.getFilesDir(), UserDictionary.DIR_NAME);
        String text = new String(data, StandardCharsets.UTF_8);
        final String done;
        try {
            if (wordTable(text) && !UserGlossary.stored(dir).isEmpty()) {
                UserGlossary.Merge m = UserGlossary.add(dir, new StringReader(text));
                done = "word table: " + m.added + " added, " + m.same + " the same, " + m.differing.size() + " kept as stored";
            } else {
                UserDictionary.Parsed p = UserDictionary.importStream(new ByteArrayInputStream(data), dir);
                done = String.valueOf(p);
            }
        } catch (IOException | IllegalArgumentException e) {
            Log.w(TAG, "not imported: " + e.getClass().getSimpleName());
            return;
        }
        mine.edit().putString("etag", mark[0]).putLong("fetchedAt", now).apply();
        Log.i(TAG, (etag == null ? "fetched: " : "newer version fetched: ") + done);
        //the first fetch after this version came is the file the user imported themselves: nothing new to say
        if (etag != null) new Handler(Looper.getMainLooper()).post(() ->
                Toast.makeText(app, "辞書を新しい版に更新しました。次にアプリを開いたときから使います。", Toast.LENGTH_LONG).show());
    }

    /** the whole file, null when it is larger than a dictionary may be */
    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) {
            buf.write(b, 0, n);
            if (buf.size() > UserDictionary.MAX_BYTES) return null;
        }
        return buf.toByteArray();
    }

    private static String firstLine(byte[] data) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new ByteArrayInputStream(data, 0, Math.min(data.length, 512)), StandardCharsets.UTF_8))) {
            return r.readLine();
        } catch (IOException e) {
            return null;
        }
    }

    static boolean dictionary(byte[] data) {
        return UserDictionary.kindOf(firstLine(data)) != null;
    }

    private static boolean wordTable(String text) {
        int end = text.indexOf('\n');
        return UserDictionary.kindOf(end < 0 ? text : text.substring(0, end)) == UserDictionary.Kind.MY_WORDS;
    }
}
