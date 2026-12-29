package nie.translator.rtranslator.tools;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.PowerManager;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;

import java.io.File;
import java.nio.file.Files;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * While the screen is off, the conversation and the sound waiting for recognition are also kept in encrypted files, so
 * that they are not lost when the app is ended by the system or a fault. With the screen on nothing is kept in files.
 * The files are deleted when the screen comes on, when the user ends the conversation, and when they are older than a
 * day. They are read back only after the app ended without the user closing it.
 *
 * All file work runs on one thread; a failure there is logged and never reaches the conversation.
 */
public final class ScreenOffKeeper {
    /** the sound can be left out on its own: the text is kept either way */
    static final boolean KEEP_SOUND = true;
    static final long MAX_AGE_MS = 24L * 60 * 60 * 1000;
    private static final long ROWS_DELAY_MS = 2000;
    /** a recognised part's sound is deleted this long after, when its text is among the saved rows */
    private static final long DELETE_DELAY_MS = 3000;
    private static final String TAG = "screen_off_keep";
    private static final String KEY_ALIAS = "magi_screen_off", KEY_FILE = "key";

    /** what a conversation ended without the user left behind */
    public static final class Saved {
        public List<ScreenOffStore.Row> rows = new ArrayList<>();
        public List<HeardPart> parts = new ArrayList<>();
    }

    private static final ScheduledExecutorService WORKER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "screen-off-keep");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    // worker thread only
    private static final Map<HeardPart, Long> numbers = new LinkedHashMap<>();   //parts not recognised yet
    private static ScreenOffStore store;   //null: nothing is kept now
    private static long nextNumber = 1;
    private static boolean rowsPlanned = false;

    // main thread only
    private static BroadcastReceiver receiver;
    private static volatile Supplier<List<ScreenOffStore.Row>> rows;

    private ScreenOffKeeper() {}

    private static File dir(Context c) { return new File(c.getNoBackupFilesDir(), "screen_off"); }

    /** at the start of the app: what is older than a day goes, never read */
    public static void removeOld(Context context) {
        final Context app = context.getApplicationContext();
        run(() -> {
            long last = ScreenOffStore.lastWritten(dir(app));
            if (store == null && last != 0 && Math.abs(System.currentTimeMillis() - last) > MAX_AGE_MS) {
                Log.i(TAG, "older than a day: deleted, cleared=" + ScreenOffStore.clear(dir(app)));
            }
        });
    }

    /**
     * Main thread, when a conversation starts: what the last one left, then the files are deleted. Null when it left
     * nothing (it was closed by the user, or the screen was on). Waits for the file thread: a few MB at most in general.
     */
    public static Saved takeSaved(Context context) {
        final File dir = dir(context.getApplicationContext());
        if (!dir.exists()) return null;
        try {
            return WORKER.submit(() -> {
                if (store != null) return null;   //this app's own, not one left behind
                long last = ScreenOffStore.lastWritten(dir);
                Saved s = null;
                try {
                    if (last != 0 && Math.abs(System.currentTimeMillis() - last) <= MAX_AGE_MS) {
                        ScreenOffStore old = new ScreenOffStore(dir, readKey(dir));
                        s = new Saved();
                        s.rows = old.readRows();
                        if (KEEP_SOUND) s.parts = old.readParts();
                    }
                } catch (Exception e) {
                    Log.w(TAG, "not read back: " + e.getClass().getSimpleName());
                }
                ScreenOffStore.clear(dir);
                if (s != null) Log.i(TAG, "read back: " + s.rows.size() + " rows, " + s.parts.size() + " parts");
                return s == null || (s.rows.isEmpty() && s.parts.isEmpty()) ? null : s;
            }).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.w(TAG, "not read back: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** main thread: a conversation starts. {@code shown}: its rows now, any thread */
    public static void begin(Context context, Supplier<List<ScreenOffStore.Row>> shown) {
        final Context app = context.getApplicationContext();
        rows = shown;
        if (receiver == null) {
            receiver = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) {
                    screen(app, Intent.ACTION_SCREEN_OFF.equals(i.getAction()));
                }
            };
            IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_OFF);
            f.addAction(Intent.ACTION_SCREEN_ON);
            app.registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED);
        }
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        screen(app, pm != null && !pm.isInteractive());
    }

    /** main thread: the user ended the conversation: nothing is kept */
    public static void end(Context context) {
        final Context app = context.getApplicationContext();
        if (receiver == null) return;   //no conversation was started here: files of an earlier one stay
        try { app.unregisterReceiver(receiver); } catch (RuntimeException ignored) { }
        receiver = null;
        rows = null;
        screen(app, false);
    }

    private static void screen(Context app, boolean off) {
        run(() -> {
            if (off == (store != null)) return;
            File dir = dir(app);
            if (!off) {
                ScreenOffStore was = store;
                store = null;
                Log.i(TAG, "deleted, cleared=" + ScreenOffStore.clear(dir) + ", files written " + was.written() + ", rows not changed " + was.same());
                return;
            }
            ScreenOffStore.clear(dir);
            store = new ScreenOffStore(dir, ScreenOffKeeper::newKey);   //no folder, no key, no file before there is something to keep
            if (KEEP_SOUND) for (Map.Entry<HeardPart, Long> e : numbers.entrySet()) store.writePart(e.getValue(), e.getKey());
            writeRows();
            Log.i(TAG, "kept in files while the screen is off: " + numbers.size() + " parts waiting, files written " + store.written());
        });
    }

    /** any thread: a part was handed to the recognizer */
    public static void handed(HeardPart part) {
        run(() -> {
            long n = nextNumber++;
            numbers.put(part, n);
            if (store != null && KEEP_SOUND) store.writePart(n, part);
        });
    }

    /** any thread: a part was recognised, given up or dropped */
    public static void done(HeardPart part) {
        run(() -> {
            final Long n = numbers.remove(part);
            final ScreenOffStore s = store;
            if (n != null && s != null) WORKER.schedule(() -> { if (store == s) s.deletePart(n); }, DELETE_DELAY_MS, TimeUnit.MILLISECONDS);
        });
    }

    /** any thread: a row of the conversation changed */
    public static void rowsChanged() {
        run(() -> {
            if (store == null || rowsPlanned) return;
            rowsPlanned = true;
            WORKER.schedule(() -> {
                rowsPlanned = false;
                try { writeRows(); } catch (Exception e) { failed(e); }
            }, ROWS_DELAY_MS, TimeUnit.MILLISECONDS);
        });
    }

    private static void writeRows() throws Exception {
        Supplier<List<ScreenOffStore.Row>> r = rows;
        if (store != null && r != null) store.writeRows(r.get());
    }

    private interface Work { void run() throws Exception; }

    private static void run(Work w) {
        WORKER.execute(() -> { try { w.run(); } catch (Exception e) { failed(e); } });
    }

    private static void failed(Exception e) {
        Log.w(TAG, "not kept: " + e.getClass().getSimpleName());   //no message: it could hold a path
    }

    /** a new key for these files, itself encrypted by a key that never leaves the Android Keystore */
    private static SecretKey newKey(File dir) throws java.io.IOException, GeneralSecurityException {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, keystoreKey());
        byte[] body = c.doFinal(key), nonce = c.getIV();
        byte[] all = Arrays.copyOf(nonce, nonce.length + body.length);
        System.arraycopy(body, 0, all, nonce.length, body.length);
        Files.write(new File(dir, KEY_FILE).toPath(), all);
        return new SecretKeySpec(key, "AES");
    }

    private static SecretKey readKey(File dir) throws Exception {
        byte[] all = Files.readAllBytes(new File(dir, KEY_FILE).toPath());
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, keystoreKey(), new GCMParameterSpec(128, all, 0, 12));
        return new SecretKeySpec(c.doFinal(all, 12, all.length - 12), "AES");
    }

    private static SecretKey keystoreKey() throws GeneralSecurityException, java.io.IOException {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey k = (SecretKey) ks.getKey(KEY_ALIAS, null);
        if (k != null) return k;
        //usable while the phone is locked: the files are written then
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return g.generateKey();
    }
}
