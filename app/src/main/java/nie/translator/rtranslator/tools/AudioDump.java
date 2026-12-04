package nie.translator.rtranslator.tools;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Debugging misrecognitions: with the setting {@link #KEY} on (off by default), the audio of each recognised
 * Japanese part is saved as a 16 kHz mono 16-bit WAV in Download/MagiTranslator/ (MediaStore: no permission,
 * reachable with the Files app or a PC). The file name goes into the log next to the recognised text, so a
 * log line can be matched with its audio. Only the newest {@link #MAX_FILES} files are kept.
 */
public final class AudioDump {
    /** preference key: save the recognised Japanese audio (off by default) */
    public static final String KEY = "saveRecognitionAudio";
    static final int MAX_FILES = 200;
    private static final String DIR = Environment.DIRECTORY_DOWNLOADS + "/MagiTranslator/";
    private static volatile Context app;
    private static volatile SharedPreferences prefs;
    private static final ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "audioDump");
        t.setDaemon(true);
        return t;
    });

    private AudioDump() {}

    public static void init(Context context) {
        app = context.getApplicationContext();
        prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(app);
    }

    public static boolean enabled() {
        SharedPreferences p = prefs;
        return p != null && p.getBoolean(KEY, false);
    }

    /**
     * Saves a copy of the audio in the background; returns the file name (for the log), or null when off.
     * @param samples float PCM in [-1, 1]
     */
    public static String save(float[] samples, int sampleRate, String language) {
        if (!enabled() || samples == null || samples.length == 0 || app == null) return null;
        final String name = "asr_" + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(new Date())
                + "_" + (language == null ? "xx" : language) + ".wav";
        final byte[] wav = toWav(samples.clone(), sampleRate);
        writer.execute(() -> {
            try {
                write(name, wav);
                prune();
            } catch (Exception e) {
                android.util.Log.w("audioDump", "not saved: " + e);
            }
        });
        return name;
    }

    static byte[] toWav(float[] s, int rate) {
        int dataLen = s.length * 2;
        ByteBuffer b = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN);
        b.put(new byte[]{'R', 'I', 'F', 'F'}).putInt(36 + dataLen).put(new byte[]{'W', 'A', 'V', 'E'});
        b.put(new byte[]{'f', 'm', 't', ' '}).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        b.put(new byte[]{'d', 'a', 't', 'a'}).putInt(dataLen);
        for (float f : s) {
            float c = Math.max(-1f, Math.min(1f, f));
            b.putShort((short) Math.round(c * 32767f));
        }
        return b.array();
    }

    private static void write(String name, byte[] wav) throws IOException {
        ContentResolver cr = app.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, DIR);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IOException("insert failed");
        try (OutputStream os = cr.openOutputStream(uri)) {
            if (os == null) throw new IOException("no stream");
            os.write(wav);
        }
        v.clear();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        cr.update(uri, v, null, null);
    }

    /** keeps the newest MAX_FILES of our own files (the app sees only the files it created) */
    private static void prune() {
        ContentResolver cr = app.getContentResolver();
        Uri base = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        try (Cursor c = cr.query(base, new String[]{MediaStore.MediaColumns._ID},
                MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE 'asr\\_%' ESCAPE '\\'",
                new String[]{DIR}, MediaStore.MediaColumns.DATE_ADDED + " DESC, " + MediaStore.MediaColumns._ID + " DESC")) {
            if (c == null) return;
            int n = 0;
            while (c.moveToNext()) {
                if (++n > MAX_FILES) cr.delete(android.content.ContentUris.withAppendedId(base, c.getLong(0)), null, null);
            }
        }
    }
}
