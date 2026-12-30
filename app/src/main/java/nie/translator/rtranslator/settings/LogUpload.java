package nie.translator.rtranslator.settings;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.util.Log;
import android.widget.Toast;

import androidx.preference.PreferenceManager;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import nie.translator.rtranslator.R;
import nie.translator.rtranslator.tools.CrashLog;

/**
 * The whole log in one file of the user's own Google Drive (or wherever they chose in the system's file picker): the
 * place is chosen once, later saves write over the same file, and it can be deleted from here. The app holds no Drive
 * login: the Drive app does the upload. Nothing is sent without a tap.
 */
final class LogUpload {
    static final String FILE_NAME = "MagiTranslator_log.txt";
    /** named "...Url" so that the log hides its value (CrashLog.appendAll) */
    private static final String KEY = "logUploadUrl";
    private static final int GRANT = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;

    private LogUpload() { }

    /** the file chosen before; null: none, or the permission to it is gone */
    static Uri chosen(Context c) {
        String s = PreferenceManager.getDefaultSharedPreferences(c).getString(KEY, null);
        if (s == null) return null;
        Uri uri = Uri.parse(s);
        for (android.content.UriPermission p : c.getContentResolver().getPersistedUriPermissions())
            if (p.isWritePermission() && uri.equals(p.getUri())) return uri;
        return null;
    }

    /** a file the picker has just made: kept for the next time, and written */
    static void choose(Context c, Uri uri) {
        forget(c);
        try {
            c.getContentResolver().takePersistableUriPermission(uri, GRANT);
            PreferenceManager.getDefaultSharedPreferences(c).edit().putString(KEY, uri.toString()).apply();
        } catch (SecurityException e) {   //a place that gives no lasting permission: this once only
            Log.i("log_upload", "no lasting permission");
        }
        save(c, uri);
    }

    static void save(Context c, Uri uri) {
        Toast.makeText(c, R.string.log_drive_saving, Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            boolean ok = write(c, uri, CrashLog.readAll(c));
            say(c, ok ? R.string.log_drive_saved : R.string.log_drive_failed);
        }, "log-upload").start();
    }

    /** Deletes the file; when the place does not let the app delete it, empties it and says that it is still there. */
    static void delete(Context c, Uri uri) {
        new Thread(() -> {
            boolean gone = false;
            try {
                gone = DocumentsContract.deleteDocument(c.getContentResolver(), uri);
            } catch (Exception e) {
                Log.i("log_upload", "not deleted: " + e.getClass().getSimpleName());
            }
            if (gone) forget(c);
            say(c, gone ? R.string.log_drive_deleted : write(c, uri, "") ? R.string.log_drive_emptied : R.string.log_drive_failed);
        }, "log-upload").start();
    }

    private static boolean write(Context c, Uri uri, String text) {
        try (OutputStream out = c.getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) return false;
            out.write(text.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Exception e) {   //deleted on Drive, no Drive app, signed out
            Log.i("log_upload", "not written: " + e.getClass().getSimpleName());
            return false;
        }
    }

    private static void forget(Context c) {
        String s = PreferenceManager.getDefaultSharedPreferences(c).getString(KEY, null);
        if (s == null) return;
        PreferenceManager.getDefaultSharedPreferences(c).edit().remove(KEY).apply();
        ContentResolver r = c.getContentResolver();
        try { r.releasePersistableUriPermission(Uri.parse(s), GRANT); } catch (SecurityException ignored) { }
    }

    private static void say(Context c, int text) {
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(c, text, Toast.LENGTH_LONG).show());
    }
}
