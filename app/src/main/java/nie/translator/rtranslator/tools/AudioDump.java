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
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Debugging misrecognitions: with the setting {@link #KEY} on (off by default), the audio of each recognised
 * spoken part (every language: Japanese, Vietnamese, Nepali...) is saved as a 16 kHz mono AAC (.m4a, 24 kbps: about 3 KB a second, for listening by a person) in Download/MagiTranslator/ (MediaStore: no permission,
 * reachable with the Files app or a PC). The file name goes into the log next to the recognised text, so a
 * log line can be matched with its audio. Only the newest {@link #MAX_FILES} files, {@link #MAX_BYTES} in all, are kept.
 */
public final class AudioDump {
    /** preference key: save the recognised source audio of every language (off by default) */
    public static final String KEY = "saveRecognitionAudio";
    static final int MAX_FILES = 500;
    /** and at most this much in all (about 1.8 hours of speech) */
    static final long MAX_BYTES = 20L * 1024 * 1024;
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
                + "_" + (language == null ? "xx" : language) + ".m4a";
        final float[] copy = samples.clone();
        writer.execute(() -> {
            try {
                write(name, copy, sampleRate);
                prune();
            } catch (Exception e) {
                android.util.Log.w("audioDump", "not saved: " + e);
            }
        });
        return name;
    }

    private static void write(String name, float[] pcm, int rate) throws IOException {
        ContentResolver cr = app.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, "audio/mp4");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, DIR);
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IOException("insert failed");
        boolean ok = false;
        try (android.os.ParcelFileDescriptor fd = cr.openFileDescriptor(uri, "rw")) {
            if (fd == null) throw new IOException("no file");
            encodeAac(pcm, rate, fd.getFileDescriptor());
            ok = true;
        } finally {
            if (ok) {
                v.clear();
                v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                cr.update(uri, v, null, null);
            } else {
                cr.delete(uri, null, null);
            }
        }
    }

    /** float PCM -> AAC-LC in an MP4 container (MediaCodec + MediaMuxer, no extra library) */
    private static void encodeAac(float[] pcm, int rate, java.io.FileDescriptor out) throws IOException {
        android.media.MediaFormat fmt = android.media.MediaFormat.createAudioFormat(android.media.MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1);
        fmt.setInteger(android.media.MediaFormat.KEY_AAC_PROFILE, android.media.MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        fmt.setInteger(android.media.MediaFormat.KEY_BIT_RATE, 24000);
        fmt.setInteger(android.media.MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
        android.media.MediaCodec codec = android.media.MediaCodec.createEncoderByType(android.media.MediaFormat.MIMETYPE_AUDIO_AAC);
        android.media.MediaMuxer muxer = new android.media.MediaMuxer(out, android.media.MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        boolean muxerStarted = false;
        try {
            codec.configure(fmt, null, null, android.media.MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            android.media.MediaCodec.BufferInfo info = new android.media.MediaCodec.BufferInfo();
            int track = -1, pos = 0;
            boolean inputDone = false, outputDone = false;
            while (!outputDone) {
                if (!inputDone) {
                    int in = codec.dequeueInputBuffer(10_000);
                    if (in >= 0) {
                        ByteBuffer buf = codec.getInputBuffer(in);
                        buf.clear();
                        int n = Math.min(pcm.length - pos, buf.remaining() / 2);
                        buf.order(ByteOrder.LITTLE_ENDIAN);
                        for (int i = 0; i < n; i++) {
                            float c = Math.max(-1f, Math.min(1f, pcm[pos + i]));
                            buf.putShort((short) Math.round(c * 32767f));
                        }
                        long ptsUs = pos * 1_000_000L / rate;
                        pos += n;
                        inputDone = pos >= pcm.length;
                        codec.queueInputBuffer(in, 0, n * 2, ptsUs, inputDone ? android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    }
                }
                int o = codec.dequeueOutputBuffer(info, 10_000);
                if (o == android.media.MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    muxerStarted = true;
                } else if (o >= 0) {
                    ByteBuffer ob = codec.getOutputBuffer(o);
                    if ((info.flags & android.media.MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) info.size = 0;
                    if (info.size > 0 && muxerStarted) {
                        ob.position(info.offset).limit(info.offset + info.size);
                        muxer.writeSampleData(track, ob, info);
                    }
                    codec.releaseOutputBuffer(o, false);
                    outputDone = (info.flags & android.media.MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                }
            }
        } finally {
            try { codec.stop(); } catch (Exception ignored) {}
            codec.release();
            try { if (muxerStarted) muxer.stop(); } catch (Exception ignored) {}
            muxer.release();
        }
        if (!muxerStarted) throw new IOException("no AAC output");
    }

    /** deletes every saved recognition audio file (with the log, from the log screen); in the background */
    public static void deleteAll() {
        if (app == null) return;
        writer.execute(() -> {
            try {
                ContentResolver cr = app.getContentResolver();
                int n = cr.delete(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE 'asr\\_%' ESCAPE '\\'",
                        new String[]{DIR});
                android.util.Log.i("audioDump", "deleted " + n + " audio files");
            } catch (Exception e) {
                android.util.Log.w("audioDump", "not deleted: " + e);
            }
        });
    }

    /** keeps the newest MAX_FILES (MAX_BYTES in all) of our own files (the app sees only the files it created) */
    private static void prune() {
        ContentResolver cr = app.getContentResolver();
        Uri base = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
        try (Cursor c = cr.query(base, new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.SIZE},
                MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " + MediaStore.MediaColumns.DISPLAY_NAME + " LIKE 'asr\\_%' ESCAPE '\\'",
                new String[]{DIR}, MediaStore.MediaColumns.DATE_ADDED + " DESC, " + MediaStore.MediaColumns._ID + " DESC")) {
            if (c == null) return;
            int n = 0;
            long total = 0;
            while (c.moveToNext()) {
                total += c.getLong(1);
                if (++n > MAX_FILES || total > MAX_BYTES) cr.delete(android.content.ContentUris.withAppendedId(base, c.getLong(0)), null, null);
            }
        }
    }
}
