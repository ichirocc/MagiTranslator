// Modified for MagiTranslator by the MagiTranslator contributors (2026); the changes are in the git history.
/*
 * Copyright 2016 Luca Martino.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copyFile of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package nie.translator.rtranslator;

import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.FragmentActivity;

import javax.annotation.Nullable;

import nie.translator.rtranslator.access.AccessActivity;
import nie.translator.rtranslator.settings.SettingsActivity;
import nie.translator.rtranslator.tools.ErrorCodes;


public abstract class GeneralActivity extends AppCompatActivity {
    // Android 16 (targetSdk 36) enforces predictive back: Activity.onBackPressed() overrides are no
    // longer called by the system. This callback routes the back gesture to the (sub)class override.
    private final androidx.activity.OnBackPressedCallback backCallback = new androidx.activity.OnBackPressedCallback(true) {
        @Override
        public void handleOnBackPressed() {
            GeneralActivity.this.onBackPressed();
        }
    };

    /** the text size factor this activity was created with (Settings: 文字の大きさ) */
    private float fontScale = 1.0f;

    /** magi.416: the speaker colour pair this activity was created with (Settings: ふたりの色) */
    private String accentPalette = nie.translator.rtranslator.tools.gui.AccentPalette.DEFAULT;

    @Override
    protected void attachBaseContext(android.content.Context base) {
        fontScale = nie.translator.rtranslator.tools.gui.AppFontScale.of(base);
        accentPalette = nie.translator.rtranslator.tools.gui.AccentPalette.of(base);   //before the theme is built
        super.attachBaseContext(nie.translator.rtranslator.tools.gui.AppFontScale.wrap(base));
    }

    /**
     * magi.416: the chosen speaker colours are laid over the activity theme each time the theme is built (also when the
     * splash screen swaps the theme). The default pair has no overlay: the theme stays exactly as in magi.415.
     */
    @Override
    protected void onApplyThemeResource(android.content.res.Resources.Theme theme, int resid, boolean first) {
        super.onApplyThemeResource(theme, resid, first);
        int overlay = nie.translator.rtranslator.tools.gui.AccentPalette.overlay(accentPalette);
        if (overlay != 0) theme.applyStyle(overlay, true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // the text size was changed in Settings while this activity was in the back stack: create it again
        // magi.416: the same for the speaker colours
        if (!(this instanceof LoadingActivity) && (nie.translator.rtranslator.tools.gui.AppFontScale.of(this) != fontScale
                || !nie.translator.rtranslator.tools.gui.AccentPalette.of(this).equals(accentPalette))) recreate();
    }

    @Override
    protected void onCreate(@androidx.annotation.Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getOnBackPressedDispatcher().addCallback(this, backCallback);
        // if the models are not loaded and an activity different than LoadingActivity or AccessActivity is created,
        // that means that the system has killed the app, and now it is launching the app with the last activity (restoring it).
        // In this case we start the loading activity instead, otherwise the app will crash for the lack of loaded models.
        // After the loading of the models, the app will handle itself the restore of the latest opened fragment (using the "fragment" key in sharedPreferences).
        boolean isLoadingActivity = this instanceof LoadingActivity;
        boolean isAccessActivity = this instanceof AccessActivity;
        if(!isLoadingActivity && !isAccessActivity && !((Global) getApplication()).areModelsLoaded()){
            //start LoadingActivity
            Intent intent = new Intent(this, LoadingActivity.class);
            intent.putExtra("activity", "general");
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
            finish();
        }
    }

    public void showMissingGoogleTTSDialog(@Nullable DialogInterface.OnClickListener continueListener) {
        if (isFinishing() || isDestroyed()) return;   //magi.214: a late call on a gone window threw BadTokenException
        final AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setMessage(R.string.error_missing_tts);
        builder.setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                Intent intent = new Intent(Intent.ACTION_VIEW);
                intent.setData(Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.tts"));
                intent.setPackage("com.android.vending");
                try {
                    startActivity(intent);
                }catch (Exception e){
                    e.printStackTrace();
                    finish();
                }
            }
        });
        if(continueListener != null){
            builder.setNegativeButton(R.string.continue_without_tts, continueListener);
        }
        builder.create().show();
    }

    public void showGoogleTTSErrorDialog() {
        final AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setMessage(R.string.error_tts);
        builder.setPositiveButton(android.R.string.ok, null);
        builder.create().show();
    }

    public void showGoogleTTSErrorDialog(DialogInterface.OnClickListener continueListener) {
        if (isFinishing() || isDestroyed()) return;
        final AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setMessage(R.string.error_tts);
        builder.setPositiveButton(R.string.continue_without_tts, continueListener);
        builder.setNegativeButton(R.string.exit, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                finish();
            }
        });
        builder.create().show();
    }

    public void showInternetLackDialog(int message, DialogInterface.OnClickListener listener) {
        if (isFinishing() || isDestroyed()) return;
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setCancelable(true);
        builder.setMessage(message);
        builder.setPositiveButton(android.R.string.ok, listener);
        AlertDialog dialog = builder.create();
        dialog.show();
    }

    public void showApiKeyFileErrorDialog(int message, DialogInterface.OnClickListener confirmListener, DialogInterface.OnClickListener cancelListener) {
        if (isFinishing() || isDestroyed()) return;
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setCancelable(true);
        builder.setMessage(message);
        builder.setPositiveButton(android.R.string.ok, confirmListener);
        builder.setNegativeButton(R.string.exit, cancelListener);
        AlertDialog dialog = builder.create();
        dialog.show();
    }

    public void showConfirmDeleteDialog(DialogInterface.OnClickListener confirmListener) {
        if (isFinishing() || isDestroyed()) return;
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setCancelable(true);
        builder.setMessage(R.string.dialog_confirm_delete);
        builder.setPositiveButton(android.R.string.ok, confirmListener);
        builder.setNegativeButton(android.R.string.cancel, null);
        builder.create().show();
    }

    protected void showConfirmExitDialog(DialogInterface.OnClickListener confirmListener) {
        //creazione del dialog.
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setCancelable(true);
        builder.setMessage(R.string.dialog_confirm_exit);
        builder.setPositiveButton(android.R.string.ok, confirmListener);
        builder.setNegativeButton(android.R.string.cancel, null);

        AlertDialog dialog = builder.create();
        dialog.show();
    }

    /**
     * Reached when a subclass calls super.onBackPressed() (the "default behaviour"), both from the back
     * gesture and from code such as a toolbar "up" button calling onBackPressed() directly. The callback
     * is disabled meanwhile so that the dispatcher performs the default action instead of calling the
     * override a second time (which ran the subclass logic twice).
     */
    @SuppressWarnings("deprecation")  // the bridge between the predictive-back callback and the subclasses\x27 onBackPressed overrides (see above)
    @Override
    public void onBackPressed() {
        backCallback.setEnabled(false);
        try {
            super.onBackPressed();
        } finally {
            backCallback.setEnabled(true);
        }
    }

    private AlertDialog missingMadladDialog;
    // once the user dismissed the dialog, voice modes (which fail on every utterance) only show a toast
    private boolean missingMadladDismissed = false;

    //MagiTranslator (SPEC 19.9): Nepali needs Madlad; guide the user to the Models Manager instead of failing silently
    public void showMissingMadladDialog() {
        showMissingMadladDialog(false);
    }

    //MagiTranslator (SPEC 19.9): warn as soon as Nepali is selected while Madlad is missing (the selection itself is not blocked)
    public void warnIfNepaliWithoutMadlad(@Nullable nie.translator.rtranslator.tools.CustomLocale language) {
        //magi.214: ne-NP too (the bare language), and no warning when PLaMo, which translates ja⇄ne, is installed
        if (language == null || language.getLanguage() == null || !"ne".equals(language.getLanguage())) {
            return;
        }
        Global global = (Global) getApplication();
        if (nie.translator.rtranslator.plamo.PlamoModels.usable(global.getFilesDir()) != null) return;
        if (!new nie.translator.rtranslator.downloader.DownloadManager(global).checkDownloadCompleted(global.getMadladDownloadInfo())) {
            showMissingMadladDialog(true);   //explicit user action: always show the dialog, even if dismissed before
        }
    }

    private void showMissingMadladDialog(boolean force) {
        if (isFinishing() || (missingMadladDialog != null && missingMadladDialog.isShowing())) {
            return;
        }
        if (missingMadladDismissed && !force) {
            android.widget.Toast.makeText(this, R.string.missing_madlad_nepali_title, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setCancelable(true);
        builder.setTitle(R.string.missing_madlad_nepali_title);
        builder.setMessage(R.string.missing_madlad_nepali_message);
        builder.setPositiveButton(R.string.open_models_manager, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                Intent intent = new Intent(GeneralActivity.this, SettingsActivity.class);
                intent.putExtra("startWithModelManager", true);
                startActivity(intent);
            }
        });
        builder.setOnCancelListener(dialog -> missingMadladDismissed = true);
        builder.setNegativeButton(android.R.string.cancel, (dialog, which) -> missingMadladDismissed = true);
        missingMadladDialog = builder.create();
        missingMadladDialog.show();
    }

    private long lastMemoryNotice = 0;

    public void onError(int reason, long value) {
        if (reason == ErrorCodes.ERROR_MISSING_MADLAD) {
            showMissingMadladDialog();
            return;
        }
        //magi.243: the conversation modes reached here with a translation's OUT_OF_MEMORY and it was dropped (only the
        //text screen showed it): device 12-10, 12 failures without a word. Shown at most once a minute
        if (reason == ErrorCodes.ERROR_OUT_OF_MEMORY) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (now - lastMemoryNotice > 60_000L || lastMemoryNotice == 0) {
                lastMemoryNotice = now;
                runOnUiThread(() -> android.widget.Toast.makeText(this, R.string.error_translation_out_of_memory, android.widget.Toast.LENGTH_LONG).show());
            }
        }
        /*switch (reason) {
            case ErrorCodes.MISSING_PLAY_SERVICES: {
                GoogleApiAvailability.getInstance().getErrorDialog(this, (int) value, 34).show();
                break;
            }
        }*/
    }
}
