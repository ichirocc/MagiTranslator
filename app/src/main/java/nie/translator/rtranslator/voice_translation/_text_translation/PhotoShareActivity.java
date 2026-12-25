package nie.translator.rtranslator.voice_translation._text_translation;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.Nullable;

import nie.translator.rtranslator.LoadingActivity;
import nie.translator.rtranslator.R;

/**
 * A picture another app shares ("共有" -> this app): copied to the waiting photo of PhotoReader, then the app opens on
 * the text screen, which asks Japanese -> Nepali or -> Vietnamese and reads it (TranslationFragment.onResume). Shows
 * nothing of its own (a translucent window that ends when the copy is done).
 */
public class PhotoShareActivity extends Activity {
    /** the app's start route for a shared picture (StartRoute.ASK_PHOTO) */
    public static final String START_MODE = "photo";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Uri picture = pictureOf(getIntent());
        if (picture == null) {
            finish();
            return;
        }
        PhotoReader.take(this, picture, taken -> {
            if (taken) {
                PhotoReader.askPair(getApplicationContext(), true);
                Intent open = new Intent(this, LoadingActivity.class);
                open.putExtra("start_mode", START_MODE);
                open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(open);
            } else {
                PhotoReader.discard(this);
                Toast.makeText(this, R.string.camera_read_failed, Toast.LENGTH_LONG).show();
            }
            finish();
        });
    }

    /** the shared picture: one picture of type image/* (ACTION_SEND), or null */
    @Nullable
    static Uri pictureOf(@Nullable Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return null;
        String type = intent.getType();
        if (type == null || !type.startsWith("image/")) return null;
        try {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
            if (uri == null && intent.getClipData() != null && intent.getClipData().getItemCount() > 0) uri = intent.getClipData().getItemAt(0).getUri();
            return uri;
        } catch (RuntimeException e) {   //a malformed extra from another app
            Log.w("photo", "shared picture not taken: " + e.getClass().getSimpleName());
            return null;
        }
    }
}
