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

package nie.translator.rtranslator.settings;

import android.os.Looper;
import android.content.DialogInterface;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.preference.Preference;
import androidx.preference.PreferenceFragmentCompat;
import androidx.preference.PreferenceGroupAdapter;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.tools.ErrorCodes;


public class SettingsFragment extends PreferenceFragmentCompat {
    public static final String DEFAULT_NAME = "user";
    //magi.416: the settings are four screens, one XML file each, all shown by this one class (the handlers below look
    //a row up and skip it when the screen does not have it). A key is in exactly one file; FlagDefaults.XML lists the
    //same four files for the defaults.
    public static final String ARG_SCREEN = "screen";
    public static final String SCREEN_MAIN = "main";
    public static final String SCREEN_WORDS = "words";
    public static final String SCREEN_DISPLAY = "display";
    public static final String SCREEN_ADVANCED = "advanced";
    public static final String SCREEN_TRIALS = "trials";   //12-25: the switches not measured yet
    //self callbacks
    public static final int ON_INTERNET_LACK = 0;
    //internet Lack types
    public static final int DOWNLOAD_LANGUAGES = 0;
    public static final int ON_MISSING_GOOGLE_TTS = 2;
    private static final int REQUEST_USER_DICTIONARY = 7342;
    //variables
    private int downloads = 0;
    private boolean isDownloading = false;
    //objects
    private ProgressBar progressBar;
    private Global global;
    private SettingsActivity activity;
    private SupportLanguagesQuality supportLanguagesQualityPreference;

    private ShowOriginalTranscriptionMsgPreference showOriginalTranscriptionMsgPreference;
    private SupportTtsQualityPreference supportTtsQualityPreference;
    private LanguagePreference languagePreference;

    private Handler selfHandler = new Handler(Looper.getMainLooper(), new Handler.Callback() {   //magi.212: the main looper by name
        @Override
        public boolean handleMessage(Message message) {
            //magi.212: the screen left meanwhile: no dialog on a gone window (BadTokenException)
            if (!isAdded() || activity == null || activity.isFinishing()) return true;
            final Bundle data = message.getData();
            removeDownload();
            switch (data.getInt("type")) {
                case ON_INTERNET_LACK: {
                    //creation of the dialog.
                    AlertDialog.Builder builder = new AlertDialog.Builder(activity);
                    builder.setCancelable(false);

                    switch (data.getInt("action")) {
                        case DOWNLOAD_LANGUAGES: {
                            builder.setMessage(R.string.error_internet_lack_loading_languages);
                            builder.setPositiveButton(R.string.retry, new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface dialogInterface, int i) {
                                    //magi.416: the TTS row is gone; the retry goes to the row that is there
                                    if (supportTtsQualityPreference != null) supportTtsQualityPreference.downloadLanguages();
                                    else if (supportLanguagesQualityPreference != null) supportLanguagesQualityPreference.downloadLanguages();
                                }
                            });
                            builder.setNegativeButton(android.R.string.cancel, null);
                            break;
                        }
                    }
                    AlertDialog dialog = builder.create();
                    dialog.setCanceledOnTouchOutside(false);
                    dialog.show();
                    break;
                }
                case ON_MISSING_GOOGLE_TTS:
                    activity.showMissingGoogleTTSDialog(null);
                    break;

            }
            return true;
        }
    });


    public static SettingsFragment newInstance(String screen) {
        SettingsFragment f = new SettingsFragment();
        Bundle b = new Bundle();
        b.putString(ARG_SCREEN, screen);
        f.setArguments(b);
        return f;
    }

    /** the screen this instance shows (the first one when started without arguments, as before magi.416) */
    String screen() {
        Bundle b = getArguments();
        String s = b == null ? null : b.getString(ARG_SCREEN);
        return s == null ? SCREEN_MAIN : s;
    }

    static int xmlOf(String screen) {
        switch (screen) {
            case SCREEN_WORDS: return R.xml.preferences_words;
            case SCREEN_DISPLAY: return R.xml.preferences_display;
            case SCREEN_ADVANCED: return R.xml.preferences_advanced;
            case SCREEN_TRIALS: return R.xml.preferences_trials;
            default: return R.xml.preferences;
        }
    }

    static int titleOf(String screen) {
        switch (screen) {
            case SCREEN_WORDS: return R.string.settings_screen_words;
            case SCREEN_DISPLAY: return R.string.settings_screen_display;
            case SCREEN_ADVANCED: return R.string.settings_screen_advanced;
            case SCREEN_TRIALS: return R.string.settings_screen_trials;
            default: return R.string.title_activity_settings;
        }
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        //magi.416: until magi.415 the one settings file wrote the default of every row when the screen opened. The rows
        //are in four files now, so the defaults of all four are written here (only for keys that have no value yet)
        if (SCREEN_MAIN.equals(screen())) FlagDefaults.writeDefaults(requireContext());
        // Load the preferences from an XML resource
        addPreferencesFromResource(xmlOf(screen()));
        AdoptedFlags.hide(this);   //magi.182: A/B-adopted and retired items are not shown
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        // The base view is discarded, but building it sets the base class's list: without it onDestroyView's
        // unbindPreferences() calls setAdapter on null and crashes when the screen closes.
        super.onCreateView(inflater, container, savedInstanceState);
        return inflater.inflate(R.layout.fragment_settings, container, false);
    }

    public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
        PreferenceGroupAdapter adapter = (PreferenceGroupAdapter) super.onCreateAdapter(super.getPreferenceScreen());
        RecyclerView recyclerView = view.findViewById(R.id.preference_recyclerview);
        recyclerView.setAdapter(adapter);
        recyclerView.setLayoutManager(new LinearLayoutManager(requireActivity()));
        // our own layout replaces the base view, so the base never set its list; its onDestroyView then called
        // setAdapter on null (device crash log 2026-11-30, PreferenceFragmentCompat.unbindPreferences:527)
        try {
            java.lang.reflect.Field list = androidx.preference.PreferenceFragmentCompat.class.getDeclaredField("mList");
            list.setAccessible(true);
            list.set(this, recyclerView);
        } catch (ReflectiveOperationException | RuntimeException ignored) {
        }


        // to scroll the scrollview up
        /*recyclerView.setFocusable(false);
        image.requestFocus();*/
    }

    @SuppressWarnings("deprecation")  // kept: moving these bodies to onViewCreated reorders base/subclass initialisation
    @Override
    public void onActivityCreated(Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);
        activity = (SettingsActivity) requireActivity();
        global = (Global) activity.getApplication();
        progressBar = activity.findViewById(R.id.progressBarSettings);

        // log viewer: the last crash and this app's recent log, to copy or share
        Preference showLog = findPreference("showLog");
        if (showLog != null) showLog.setOnPreferenceClickListener(pref -> { showLogDialog(); return true; });

        // theme preference initialization
        ThemePreference themePreference = (ThemePreference) findPreference("theme");
        if (themePreference != null) themePreference.initialize(activity);
        // text size applies only to translation history (MessagesAdapter reads AppFontScale.of() on screen resume)

        // change microphone sensibility initialization
        SeekBarPreference micSensibilityPreference = (SeekBarPreference) findPreference("micSensibilitySetting");
        if (micSensibilityPreference != null) micSensibilityPreference.initialize(activity, SeekBarPreference.MIC_SENSIBILITY_MODE);

        // language support option with low quality initialization
        supportLanguagesQualityPreference = (SupportLanguagesQuality) findPreference("languagesNNQualityLow");
        if (supportLanguagesQualityPreference != null) supportLanguagesQualityPreference.setFragment(this);

        // show transcription option initialization
        showOriginalTranscriptionMsgPreference = (ShowOriginalTranscriptionMsgPreference) findPreference("ShowOriginalTranscriptionMsgPreference");
        if (showOriginalTranscriptionMsgPreference != null) showOriginalTranscriptionMsgPreference.setFragment(this);

        // language support option with low quality tts initialization
        //magi.416: the rows "languagesQualityLow" and "tts" are no longer in the settings files (retired, AdoptedFlags.HIDDEN):
        //both lookups give null and are skipped. Putting a row back in a file is enough to have it work again
        supportTtsQualityPreference = (SupportTtsQualityPreference) findPreference("languagesQualityLow");
        if (supportTtsQualityPreference != null) supportTtsQualityPreference.setFragment(this);

        // languages list initialization
        languagePreference = (LanguagePreference) findPreference("language");
        if (languagePreference != null) {
            languagePreference.setFragment(this);
            languagePreference.initializeLanguagesList();
        }

        // link tts settings initialization
        Preference ttsPreference = findPreference("tts");
        if (ttsPreference != null) ttsPreference.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                Intent intent = new Intent();
                intent.setAction("com.android.settings.TTS_SETTINGS");
                intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(intent);
                return true;
            }
        });

        // link models manager initialization
        Preference modelsManagerPreference = findPreference("modelsManager");
        if (modelsManagerPreference != null) modelsManagerPreference.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
            @Override
            public boolean onPreferenceClick(Preference preference) {
                activity.startFragment(SettingsActivity.MODEL_MANAGER, null);
                return true;
            }
        });

        //magi.416: the rows that open another settings screen (they store nothing)
        openScreenOnClick("openWords", SCREEN_WORDS);
        openScreenOnClick("openDisplay", SCREEN_DISPLAY);
        openScreenOnClick("openAdvanced", SCREEN_ADVANCED);
        openScreenOnClick("openTrials", SCREEN_TRIALS);

        //magi.416: "faster Vietnamese translation" (nanoJaVi) is on the first screen, shown only while one of the chosen
        //languages is Vietnamese. Its key, its default (off) and its listener below are unchanged
        showVietnameseRow();

        // user dictionary (device-only): pick a file with the system picker, validate, store in files/user_dict/
        Preference userDictionaryImport = findPreference("userDictionaryImport");
        if (userDictionaryImport != null) {
            userDictionaryImport.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("text/*");
                    intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/*", "application/octet-stream"});
                    openUserDictionary.launch(intent);
                    return true;
                }
            });
        }
        // the same import from a GitHub address (Releases asset or raw file)
        Preference userDictionaryImportUrl = findPreference("userDictionaryImportUrl");
        if (userDictionaryImportUrl != null) {
            userDictionaryImportUrl.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    final android.content.SharedPreferences sp = androidx.preference.PreferenceManager.getDefaultSharedPreferences(activity);
                    final android.widget.EditText input = new android.widget.EditText(activity);
                    input.setHint(R.string.user_dictionary_url_hint);
                    input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
                    input.setSingleLine(true);
                    input.setText(sp.getString("userDictionaryUrl", ""));
                    new AlertDialog.Builder(activity)
                            .setTitle(R.string.preference_title_user_dictionary_import_url)
                            .setView(input)
                            .setPositiveButton(R.string.user_dictionary_url_download, new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface dialog, int which) {
                                    String url = input.getText().toString().trim();
                                    if (!nie.translator.rtranslator.jane.GitHubFiles.isAllowed(url)) {
                                        new AlertDialog.Builder(activity).setMessage(R.string.user_dictionary_url_invalid).setPositiveButton(android.R.string.ok, null).show();
                                        return;
                                    }
                                    sp.edit().putString("userDictionaryUrl", url).apply();
                                    importUserDictionaryFromUrl(url);
                                }
                            })
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                    return true;
                }
            });
        }
        Preference genAiProbe = findPreference("genAiSpeechProbe");
        if (genAiProbe != null) {
            genAiProbe.setOnPreferenceClickListener(preference -> {
                final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
                boolean started = nie.translator.rtranslator.voice_translation.neural_networks.voice.GenAiSpeechProbe.start(activity, summary -> {
                    main.post(() -> android.widget.Toast.makeText(activity.getApplicationContext(), summary, android.widget.Toast.LENGTH_LONG).show());
                    return kotlin.Unit.INSTANCE;
                });
                if (!started) android.widget.Toast.makeText(activity, R.string.genai_probe_running, android.widget.Toast.LENGTH_SHORT).show();
                return true;
            });
        }
        Preference androidAsrProbe = findPreference("androidAsrProbe");   //magi.167
        if (androidAsrProbe != null) {
            androidAsrProbe.setOnPreferenceClickListener(preference -> {
                final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
                boolean started = nie.translator.rtranslator.voice_translation.neural_networks.voice.AndroidAsrProbe.start(activity, summary -> {
                    main.post(() -> android.widget.Toast.makeText(activity.getApplicationContext(), summary, android.widget.Toast.LENGTH_LONG).show());
                    return kotlin.Unit.INSTANCE;
                });
                if (!started) android.widget.Toast.makeText(activity, R.string.genai_probe_running, android.widget.Toast.LENGTH_SHORT).show();
                return true;
            });
        }
        Preference geminiJaAsr = findPreference(nie.translator.rtranslator.voice_translation.neural_networks.voice.GeminiJaAsr.KEY);
        if (geminiJaAsr != null) geminiJaAsr.setOnPreferenceChangeListener((preference, value) -> {
            if (Boolean.TRUE.equals(value)) nie.translator.rtranslator.voice_translation.neural_networks.voice.GeminiJaAsr.prepare(requireContext());   //load before the first part
            return true;
        });
        askBeforeOn(nie.translator.rtranslator.tools.PrivacyLog.KEY, R.string.log_text_confirm);
        askBeforeOn(nie.translator.rtranslator.tools.AudioDump.KEY, R.string.save_audio_confirm);
        Preference geminiViAsr = findPreference(nie.translator.rtranslator.voice_translation.neural_networks.voice.GeminiJaAsr.KEY_VI);
        if (geminiViAsr != null) geminiViAsr.setOnPreferenceChangeListener((preference, value) -> {
            if (Boolean.TRUE.equals(value)) nie.translator.rtranslator.voice_translation.neural_networks.voice.GeminiJaAsr.prepare(requireContext(), "vi");
            return true;
        });
        Preference nanoJaVi = findPreference(nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaVi.KEY);
        if (nanoJaVi != null) nanoJaVi.setOnPreferenceChangeListener((preference, value) -> {
            if (Boolean.TRUE.equals(value)) nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaVi.prepare(requireContext());
            return true;
        });
        Preference nanoJaNe = findPreference(nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaNe.KEY);
        if (nanoJaNe != null) nanoJaNe.setOnPreferenceChangeListener((preference, value) -> {
            if (Boolean.TRUE.equals(value)) nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaNe.prepare(requireContext());
            return true;
        });
        Preference androidJaAsr = findPreference(nie.translator.rtranslator.voice_translation.neural_networks.voice.AndroidJaAsr.KEY);
        if (androidJaAsr != null) androidJaAsr.setOnPreferenceChangeListener((preference, value) -> {
            if (Boolean.TRUE.equals(value)) nie.translator.rtranslator.voice_translation.neural_networks.voice.AndroidJaAsr.prepare(requireContext());   //magi.183
            return true;
        });
        Preference jaFixDraft = findPreference(nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaFix.KEY);
        if (jaFixDraft != null) jaFixDraft.setOnPreferenceChangeListener((preference, value) -> {
            if (Boolean.TRUE.equals(value)) nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaFix.prepare();   //magi.176
            return true;
        });
        Preference nanoFixProbe = findPreference("nanoFixProbe");
        if (nanoFixProbe != null) {
            nanoFixProbe.setOnPreferenceClickListener(preference -> {
                final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
                boolean started = nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoFixProbe.start(activity, summary -> {
                    main.post(() -> android.widget.Toast.makeText(activity.getApplicationContext(), summary, android.widget.Toast.LENGTH_LONG).show());
                    return kotlin.Unit.INSTANCE;
                });
                if (!started) android.widget.Toast.makeText(activity, R.string.genai_probe_running, android.widget.Toast.LENGTH_SHORT).show();
                return true;
            });
        }
        Preference nanoJaNeProbe = findPreference("nanoJaNeProbe");
        if (nanoJaNeProbe != null) {
            nanoJaNeProbe.setOnPreferenceClickListener(preference -> {
                final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
                boolean started = nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaNe.startProbe(summary -> {
                    main.post(() -> android.widget.Toast.makeText(activity.getApplicationContext(), summary, android.widget.Toast.LENGTH_LONG).show());
                    return kotlin.Unit.INSTANCE;
                });
                android.widget.Toast.makeText(activity, started ? R.string.nano_jane_probe_started : R.string.genai_probe_running, android.widget.Toast.LENGTH_SHORT).show();
                return true;
            });
        }
        Preference tvSkip = findPreference("tvSkip");
        if (tvSkip != null) tvSkip.setOnPreferenceChangeListener((preference, value) -> { nie.translator.rtranslator.voice_translation.neural_networks.voice.TvPath.forget(); return true; });
        askSpeakerTpu();
        Preference speedBench = findPreference("speedBench");   //magi.488
        if (speedBench != null) speedBench.setOnPreferenceClickListener(preference -> { SpeedBenchDialog.show(this); return true; });
        Preference rustCompare = findPreference("rustTextCompare");   //magi.614: how many comparisons so far, under the switch
        if (rustCompare != null) {
            nie.translator.rtranslator.jane.MagiText.keepIn(new java.io.File(requireContext().getNoBackupFilesDir(), "rust_text_totals"),
                    nie.translator.rtranslator.BuildConfig.VERSION_NAME);
            String totals = nie.translator.rtranslator.jane.MagiText.totals();
            if (totals != null) rustCompare.setSummary(getString(R.string.preference_description_rust_text_compare) + "\n" + totals);
        }
        Preference nanoCompare = findPreference("nanoCompare");   //12-28: Gemini Nano against PLaMo on the same sentences
        if (nanoCompare != null) nanoCompare.setOnPreferenceClickListener(preference -> { NanoCompare.show(this); return true; });
        Preference gpuBench = findPreference("gpuEncoderBench");   //12-28: the speech encoder on the GPU (LiteRT), random weights
        if (gpuBench != null) gpuBench.setOnPreferenceClickListener(preference -> { GpuEncoderBench.show(this); return true; });
        //high-accuracy mode (off by default): the switch takes effect at once; the page is opened only from its row
        Preference bigTr = findPreference(nie.translator.rtranslator.bigtr.keeper.BigTrMode.KEY);
        if (bigTr != null) bigTr.setOnPreferenceChangeListener((preference, value) -> {
            boolean on = Boolean.TRUE.equals(value);
            //off ends the other side too (what was prepared there is gone): asked first, a tap on the switch alone ends nothing
            if (!on && nie.translator.rtranslator.bigtr.keeper.BigTrMode.on() && nie.translator.rtranslator.bigtr.keeper.BigTrMode.connected()) {
                new android.app.AlertDialog.Builder(requireContext()).setMessage("高精度の訳を終わりますか。準備したモデルは消え、次はもう一度準備から始まります。")
                        .setPositiveButton("終わる", (d, w) -> {
                            nie.translator.rtranslator.bigtr.keeper.BigTrMode.switched(requireContext(), false);
                            if (preference instanceof androidx.preference.SwitchPreference) ((androidx.preference.SwitchPreference) preference).setChecked(false);
                        })
                        .setNegativeButton("戻る", null).show();
                return false;
            }
            nie.translator.rtranslator.bigtr.keeper.BigTrMode.switched(requireContext(), on);
            //the page is shown for what only the user can do there (sign in, run the cell, choose the model)
            if (on && !nie.translator.rtranslator.bigtr.keeper.BigTrMode.connected()) {
                startActivity(new android.content.Intent(requireContext(), nie.translator.rtranslator.bigtr.keeper.KeeperActivity.class));
            } else if (on && nie.translator.rtranslator.bigtr.keeper.BigTrMode.chosen(requireContext()) == null) {
                nie.translator.rtranslator.bigtr.keeper.BigTrDetailActivity.open(requireContext(), true);   //never chosen: the list first
            }
            return true;
        });
        if (bigTr instanceof androidx.preference.SwitchPreference) {
            final androidx.preference.SwitchPreference row = (androidx.preference.SwitchPreference) bigTr;
            final CharSequence about = row.getSummary();
            Runnable show = () -> {
                if (!isAdded()) return;
                String state = nie.translator.rtranslator.bigtr.keeper.BigTrMode.label();
                row.setSummary(state.isEmpty() ? about : state + "\n" + about);
                boolean on = row.getSharedPreferences().getBoolean(row.getKey(), false);
                if (row.isChecked() != on) row.setChecked(on);   //the mode ended by itself
            };
            nie.translator.rtranslator.bigtr.keeper.BigTrMode.onChange(show);
            show.run();
        }
        Preference openBigTr = findPreference("openBigTr");
        if (openBigTr != null) openBigTr.setOnPreferenceClickListener(preference -> {
            nie.translator.rtranslator.bigtr.keeper.BigTrDetailActivity.open(requireContext(), false);
            return true;
        });
        Preference kaggleTrial = findPreference("kaggleTrial");   //12-30: the batch road of the high-accuracy mode, tried without a GPU
        if (kaggleTrial != null) kaggleTrial.setOnPreferenceClickListener(preference -> { KaggleTrial.open(this); return true; });
        Preference tpuBench = findPreference("tpuBench");   //12-29: hearing, translation, speakers and pictures, reading pages on the Tensor G5 TPU
        if (tpuBench != null) tpuBench.setOnPreferenceClickListener(preference -> { TpuSmallBench.choose(this); return true; });
        Preference plamoTpu = findPreference(nie.translator.rtranslator.plamo.TpuRoute.KEY);
        if (plamoTpu != null) plamoTpu.setOnPreferenceChangeListener((preference, value) -> {
            if (Boolean.TRUE.equals(value) && !nie.translator.rtranslator.plamo.tpu.PlamoTpuReader.checked(requireContext()))
                android.widget.Toast.makeText(requireContext(), R.string.plamo_tpu_no_file, android.widget.Toast.LENGTH_LONG).show();
            if (Boolean.FALSE.equals(value)) new Thread(nie.translator.rtranslator.plamo.tpu.PlamoTpuReader::closeAll, "plamoTpuClose").start();
            return true;
        });
        Preference openLicenses = findPreference("openLicenses");
        if (openLicenses != null) openLicenses.setSummary(getString(R.string.settings_licenses_summary, nie.translator.rtranslator.BuildConfig.VERSION_NAME));   //magi.502
        if (openLicenses != null) openLicenses.setOnPreferenceClickListener(preference -> { showLicenses(); return true; });
        Preference exitApp = findPreference("exitApp");
        if (exitApp != null) {
            exitApp.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    new AlertDialog.Builder(activity)
                            .setMessage(R.string.exit_app_confirm)
                            .setPositiveButton(R.string.exit_app_ok, new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface dialog, int which) { nie.translator.rtranslator.tools.AppExit.exit(activity); }
                            })
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                    return true;
                }
            });
        }

        //magi.221: the evaluated switches back to their defaults, then the app ends (most are read at start)
        Preference resetFlags = findPreference("resetFlags");
        if (resetFlags != null) {
            resetFlags.setOnPreferenceClickListener(preference -> {
                new AlertDialog.Builder(activity)
                        .setMessage(R.string.reset_flags_confirm)
                        .setPositiveButton(R.string.reset_flags_ok, (dialog, which) -> {
                            int n = FlagDefaults.reset(activity);
                            android.util.Log.i("settings", "flags back to their defaults: " + n + " had their own value");
                            nie.translator.rtranslator.tools.AppExit.exit(activity);
                        })
                        .setNegativeButton(android.R.string.cancel, null)
                        .show();
                return true;
            });
        }

        Preference deleteAllData = findPreference("deleteAllData");
        if (deleteAllData != null) {
            deleteAllData.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    final java.io.File files = activity.getFilesDir(), cache = activity.getCacheDir();
                    long size = nie.translator.rtranslator.tools.DataReset.sizeOf(files) + nie.translator.rtranslator.tools.DataReset.sizeOf(cache);
                    new AlertDialog.Builder(activity)
                            .setMessage(getString(R.string.delete_all_data_confirm, nie.translator.rtranslator.tools.DataReset.human(size)))
                            .setPositiveButton(R.string.delete_all_data_ok, new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface dialog, int which) {
                                    try { activity.stopService(new Intent(activity, nie.translator.rtranslator.downloader.DownloaderService.class)); } catch (Exception ignored) {}
                                    //magi.214: several GB deleted off the main thread (it could pass the 5 s of an ANR), then the exit there
                                    final android.app.Activity act = activity;
                                    new Thread(() -> {
                                        nie.translator.rtranslator.tools.DataReset.clear(files, cache);
                                        // the loaded models are now unlinked; end the process so nothing keeps using them.
                                        // On the next start the app asks to download the models again.
                                        act.runOnUiThread(() -> nie.translator.rtranslator.tools.AppExit.exit(act));
                                    }, "deleteAllData").start();
                                }
                            })
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                    return true;
                }
            });
        }

        //the built-in dictionaries, viewed and changed row by row (DictEditorActivity, DictOverlay)
        Preference builtinDictionaryEdit = findPreference("builtinDictionaryEdit");
        if (builtinDictionaryEdit != null) {
            builtinDictionaryEdit.setOnPreferenceClickListener(preference -> {
                startActivity(new Intent(activity, DictEditorActivity.class));
                return true;
            });
        }

        //the user's own word table, row by row (MyWordsActivity, UserGlossary)
        Preference myWordsEdit = findPreference("myWordsEdit");
        if (myWordsEdit != null) {
            myWordsEdit.setOnPreferenceClickListener(preference -> {
                startActivity(new Intent(activity, MyWordsActivity.class));
                return true;
            });
        }

        Preference personalModelSwitch = findPreference("personalModelSwitch");
        if (personalModelSwitch != null) personalModelSwitch.setOnPreferenceClickListener(preference -> { askPersonalModelSwitch(); return true; });
        showPersonalModelRow();

        Preference userDictionaryDelete = findPreference("userDictionaryDelete");
        if (userDictionaryDelete != null) {
            userDictionaryDelete.setOnPreferenceClickListener(new Preference.OnPreferenceClickListener() {
                @Override
                public boolean onPreferenceClick(Preference preference) {
                    //magi.416: asked first (until magi.415 one tap deleted the dictionaries and the adapter at once)
                    new AlertDialog.Builder(activity)
                            .setMessage(R.string.user_dictionary_delete_confirm)
                            .setPositiveButton(R.string.user_dictionary_delete_ok, new DialogInterface.OnClickListener() {
                                @Override public void onClick(DialogInterface dialog, int which) { deleteUserDictionaries(); }
                            })
                            .setNegativeButton(android.R.string.cancel, null)
                            .show();
                    return true;
                }
            });
        }

        // change microphone sensibility initialization
        SeekBarPreference beamSizePreference = (SeekBarPreference) findPreference("BeamSizeSetting");
        if (beamSizePreference != null) beamSizePreference.initialize(activity, SeekBarPreference.BEAM_SIZE_MODE);

        // change microphone sensibility initialization
        SeekBarPreference speechTimeoutPreference = (SeekBarPreference) findPreference("SpeechTimeoutSetting");
        if (speechTimeoutPreference != null) speechTimeoutPreference.initialize(activity, SeekBarPreference.SPEECH_TIMEOUT_MODE);

        // change microphone sensibility initialization
        SeekBarPreference prevVoiceDurationPreference = (SeekBarPreference) findPreference("PrevVoiceDurationSetting");
        if (prevVoiceDurationPreference != null) prevVoiceDurationPreference.initialize(activity, SeekBarPreference.PREV_VOICE_DURATION_MODE);
    }

    /** Asks GitHub for the latest version; it is updated in the app (AppUpdater) or from the release page in the browser. */
    private void checkForUpdate() {
        final android.app.Activity a = activity;
        if (a == null) return;
        final String installed = nie.translator.rtranslator.BuildConfig.VERSION_NAME;
        android.widget.Toast.makeText(a, R.string.app_version_checking, android.widget.Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String latest;
            try {
                latest = nie.translator.rtranslator.jane.AppUpdate.latestTag();
            } catch (java.io.IOException | RuntimeException e) {
                android.util.Log.w("AppUpdate", "check failed: " + e);
                latest = null;
            }
            final String tag = latest;
            a.runOnUiThread(() -> {
                if (a.isFinishing() || a.isDestroyed() || !isAdded()) return;
                boolean newer = nie.translator.rtranslator.jane.AppUpdate.newer(installed, tag);
                AlertDialog.Builder answer = new AlertDialog.Builder(a).setTitle(R.string.app_version_check)
                        .setMessage(tag == null ? a.getString(R.string.app_version_failed, installed)
                                : a.getString(newer ? R.string.app_version_newer : R.string.app_version_latest, installed, tag));
                if (!newer) {
                    answer.setPositiveButton(android.R.string.ok, null).show();
                    return;
                }
                final String page = nie.translator.rtranslator.jane.AppUpdate.RELEASES + "tag/" + tag;
                answer.setPositiveButton(R.string.app_update_now, (dialog, which) -> {
                    nie.translator.rtranslator.tools.AppUpdater.updateNow(a.getApplicationContext(), tag);
                    android.widget.Toast.makeText(a, R.string.app_update_started, android.widget.Toast.LENGTH_LONG).show();
                }).setNeutralButton(R.string.app_version_open, (dialog, which) -> {
                    try {
                        a.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(page)));
                    } catch (android.content.ActivityNotFoundException e) {
                        android.widget.Toast.makeText(a, page, android.widget.Toast.LENGTH_LONG).show();
                    }
                }).setNegativeButton(android.R.string.cancel, null).show();
            });
        }, "app-update").start();
    }

    /** The version check, the notices and licence texts of the APK (assets/licenses/, put there by copyLegalAssets), and PLaMo's page. */
    private void showLicenses() {
        if (activity == null || activity.isFinishing()) return;
        final String[] files = {"NOTICE.txt", "THIRD_PARTY.txt", "LICENSE.txt", "llama.cpp-LICENSE.txt"};
        final CharSequence[] names = {getString(R.string.app_version_check),
                getString(nie.translator.rtranslator.tools.AppUpdater.on(activity) ? R.string.app_update_is_on : R.string.app_update_is_off), getString(R.string.licenses_notice), getString(R.string.licenses_libraries), getString(R.string.licenses_app), "llama.cpp (MIT)", getString(R.string.plamo_license_title)};
        new AlertDialog.Builder(activity).setTitle(R.string.settings_licenses)
                .setItems(names, (dialog, which) -> {
                    if (which == 0) checkForUpdate();
                    else if (which == 1) askAutoUpdate();
                    else if (which - 2 < files.length) showLicense(names[which], files[which - 2]);
                    else if (hasLicense(PLAMO_LICENSE)) showLicense(names[which], PLAMO_LICENSE);   //in the APK together with the personal model
                    else try {
                        startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(nie.translator.rtranslator.plamo.PlamoModels.LICENSE_URL)));
                    } catch (android.content.ActivityNotFoundException e) {
                        android.widget.Toast.makeText(activity, nie.translator.rtranslator.plamo.PlamoModels.LICENSE_URL, android.widget.Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** the app updating itself (AppUpdater), on or off */
    private void askAutoUpdate() {
        final android.content.Context c = activity.getApplicationContext();
        new AlertDialog.Builder(activity).setTitle(R.string.preference_title_auto_update).setMessage(R.string.preference_description_auto_update)
                .setPositiveButton(R.string.app_update_turn_on, (dialog, which) -> nie.translator.rtranslator.tools.AppUpdater.set(c, true))
                .setNegativeButton(R.string.app_update_turn_off, (dialog, which) -> nie.translator.rtranslator.tools.AppUpdater.set(c, false))
                .show();
    }

    private static final String PLAMO_LICENSE = "PLaMo-Community-License-ja.txt";

    private boolean hasLicense(String file) {
        try (java.io.InputStream in = activity.getAssets().open("licenses/" + file)) { return true; } catch (java.io.IOException e) { return false; }
    }

    private void showLicense(CharSequence name, String file) {
        String text;
        try (java.io.InputStream in = activity.getAssets().open("licenses/" + file)) {
            text = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            text = file + ": " + e.getMessage();
        }
        new AlertDialog.Builder(activity).setTitle(name).setMessage(text).setPositiveButton(android.R.string.ok, null).show();
    }

    /** A switch that keeps other people's words or voices: turned on only after a yes. Turning it off asks nothing. */
    private void askBeforeOn(String key, final int message) {
        final androidx.preference.TwoStatePreference p = findPreference(key);
        if (p != null) p.setOnPreferenceChangeListener((preference, value) -> {
            if (!Boolean.TRUE.equals(value)) return true;
            if (activity == null || activity.isFinishing()) return false;
            new AlertDialog.Builder(activity).setTitle(p.getTitle()).setMessage(message)
                    .setPositiveButton(R.string.keep_confirm_on, (dialog, which) -> p.setChecked(true))   //stores it; asks no listener
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return false;
        });
    }

    /** setting speakerTpu: only on the chip its file is for, and the file (18 MB) is downloaded after a yes */
    private void askSpeakerTpu() {
        final androidx.preference.TwoStatePreference p = findPreference(nie.translator.rtranslator.voice_translation.neural_networks.voice.SpeakerTpu.KEY);
        if (p != null) p.setOnPreferenceChangeListener((preference, value) -> {
            if (!Boolean.TRUE.equals(value)) return true;
            if (activity == null || activity.isFinishing()) return false;
            if (!nie.translator.rtranslator.voice_translation.neural_networks.voice.SpeakerTpu.chip()) {
                new AlertDialog.Builder(activity).setTitle(p.getTitle()).setMessage(R.string.speaker_tpu_other_phone).setPositiveButton(android.R.string.ok, null).show();
                return false;
            }
            if (nie.translator.rtranslator.voice_translation.neural_networks.voice.SpeakerTpu.downloaded(activity)) return true;
            final android.content.Context app = activity.getApplicationContext();
            new AlertDialog.Builder(activity).setTitle(p.getTitle())
                    .setMessage(getString(R.string.speaker_tpu_download, nie.translator.rtranslator.voice_translation.neural_networks.voice.SpeakerTpu.MB))
                    .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                        p.setChecked(true);   //until the file is there the processor goes on telling the voices
                        new Thread(() -> {
                            final String error = nie.translator.rtranslator.voice_translation.neural_networks.voice.SpeakerTpu.download(app);
                            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> android.widget.Toast.makeText(app, error == null
                                    ? app.getString(R.string.speaker_tpu_ready) : app.getString(R.string.speaker_tpu_failed, error), android.widget.Toast.LENGTH_LONG).show());
                        }, "speaker-tpu-file").start();
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            return false;
        });
    }

    private void openScreenOnClick(String key, final String screen) {
        Preference p = findPreference(key);
        if (p != null) p.setOnPreferenceClickListener(preference -> { activity.openSettingsScreen(screen); return true; });
    }

    private void showVietnameseRow() {
        Preference row = findPreference(nie.translator.rtranslator.voice_translation.neural_networks.voice.NanoJaVi.KEY);
        if (row != null && activity != null) row.setVisible(vietnameseChosen(activity.getSharedPreferences("default", android.content.Context.MODE_PRIVATE)));
    }

    /** the choices between the Vietnamese speech models: each only on a phone that has both of its models */
    private void showVietnameseModelRow() {
        Preference row = rowOf(nie.translator.rtranslator.voice_translation.neural_networks.voice.VietAsr.KEY_V2);
        if (row != null && activity != null) {
            row.setVisible(nie.translator.rtranslator.voice_translation.neural_networks.voice.VietAsrFiles.both(activity.getFilesDir()));
        }
        Preference v3 = rowOf(nie.translator.rtranslator.voice_translation.neural_networks.voice.VietAsr.KEY_V3);
        if (v3 != null && activity != null) {
            v3.setVisible(nie.translator.rtranslator.voice_translation.neural_networks.voice.VietAsrFiles.bothTrained(activity.getFilesDir()));
        }
    }

    //the user's own language is chosen on this same screen: the Vietnamese row follows it at once (a field: the
    //preferences keep only a weak reference to their listeners)
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener languageListener = (sp, key) -> {
        for (String k : LANGUAGE_KEYS) if (k.equals(key)) { showVietnameseRow(); return; }
    };

    //the language keys Global stores: the user's own language, the conversation pair and the text-translation pair
    //(the faster ja<->vi path also serves the text screen)
    static final String[] LANGUAGE_KEYS = {"language", "firstLanguage", "secondLanguage", "firstTextLanguage", "secondTextLanguage"};

    //magi.416 review: android:dependency is never registered here (this fragment shows its own list and does not
    //call the base onViewCreated, the only place androidx binds the screen), so the greying is applied by hand.
    //{dependent, parent, another parent}, parents first; all rows of a line are in the same file
    //12-25: the parents of the other lines (parakeetFirstDual, parakeetSoundTerms, parakeetNe, vietAsr) are always on now
    static final String[][] DEPENDENCIES = {{"instantRowText", "instantRow"}, {"endAtSentence", "speculateAsr"}, {"myWordsSound", "userGlossary"},
            {"speakerColor3", "speakerColors"}, {"speakerColor4", "speakerColors"}, {"speakerTpu", "speakerSplit"}, {"photoAutoShutter", "photoGuide"}};

    /** a dependent row is usable only while its parent switches are on and usable (as androidx's dependency does for one) */
    private void applyDependencies() {
        for (String[] line : DEPENDENCIES) {
            Preference dependent = rowOf(line[0]);
            if (dependent == null) continue;
            boolean usable = true;
            for (int i = 1; i < line.length; i++) {
                Preference parent = rowOf(line[i]);
                if (parent instanceof androidx.preference.TwoStatePreference) {
                    usable &= parent.isEnabled() && ((androidx.preference.TwoStatePreference) parent).isChecked();
                }
            }
            dependent.setEnabled(usable);
        }
    }

    /** the summaries of the rows as the file has them, while a line of {@link #showNotWorking} stands before them */
    private final java.util.Map<String, CharSequence> summaries = new java.util.HashMap<>();

    /** under a trial that is on and does nothing: which other switch is the reason (TrialOverlap) */
    private void showNotWorking() {
        final android.content.SharedPreferences sp = getPreferenceManager().getSharedPreferences();
        if (sp == null) return;
        final java.util.function.Predicate<String> on = k -> sp.getBoolean(k, false);
        for (String key : TrialOverlap.keys()) {
            Preference row = rowOf(key);
            if (row == null) continue;
            if (!summaries.containsKey(key)) summaries.put(key, row.getSummary());
            CharSequence own = summaries.get(key);
            String by = TrialOverlap.blockedBy(key, on);
            Preference other = by == null ? null : rowOf(by);
            row.setSummary(other == null ? own : getString(TrialOverlap.blockedByOn(key, on)
                    ? R.string.trial_not_working_beside : R.string.trial_not_working_without, other.getTitle()) + "\n" + own);
        }
        for (String key : new String[]{nie.translator.rtranslator.tools.TrialEnds.TEXT, nie.translator.rtranslator.tools.FlowShadow.KEY}) {
            Preference row = rowOf(key);
            if (row == null || activity == null) continue;
            if (!summaries.containsKey(key)) summaries.put(key, row.getSummary());
            boolean ended = !on.test(key) && nie.translator.rtranslator.tools.TrialEnds.ended(activity, key);
            row.setSummary(ended ? getString(R.string.trial_ended_row) + "\n" + summaries.get(key) : summaries.get(key));
        }
    }

    /** the row of a key on the screen shown, or null (the row is on another screen or was removed) */
    @Nullable
    private Preference rowOf(String key) {
        return findPreference(key);
    }

    //a field for the same reason as languageListener; listens to the settings' own store, so the rows' own
    //change listeners are left alone
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener dependencyListener = (sp, key) -> {
        if (TrialOverlap.about(key) || nie.translator.rtranslator.tools.TrialEnds.TEXT.equals(key)
                || nie.translator.rtranslator.tools.FlowShadow.KEY.equals(key)) showNotWorking();
        for (String[] line : DEPENDENCIES) for (int i = 1; i < line.length; i++) if (line[i].equals(key)) { applyDependencies(); return; }
    };

    /** whether the user's own language or one of the conversation or text-translation languages is Vietnamese (codes as Global stores them) */
    public static boolean vietnameseChosen(android.content.SharedPreferences languages) {
        for (String k : LANGUAGE_KEYS) {
            String code = languages.getString(k, null);
            if (code != null && code.toLowerCase(java.util.Locale.ROOT).startsWith("vi")) return true;
        }
        return false;
    }

    /** the imported dictionaries and the adapter trained on them, deleted (after the user's confirmation) */
    private void deleteUserDictionaries() {
        final SettingsActivity a = activity;
        if (a == null) return;
        nie.translator.rtranslator.jane.UserDictionary.deleteAll(new java.io.File(a.getFilesDir(), nie.translator.rtranslator.jane.UserDictionary.DIR_NAME));
        nie.translator.rtranslator.plamo.PlamoModels.deleteAdapter(a.getFilesDir());   //trained on the same private data
        //magi.212: PLaMo loaded with the adapter kept using it until the app restarted: closed (opened again,
        //without it, by the next translation); the dictionaries are rebuilt by their file stamp
        nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator tr = ((nie.translator.rtranslator.Global) a.getApplication()).getTranslator();
        if (tr != null) new Thread(tr::releaseIdleModel, "dictionaryDeleted").start();
        showPersonalModelRow();
        if (a.isFinishing() || a.isDestroyed()) return;
        new AlertDialog.Builder(a).setMessage(R.string.user_dictionary_deleted).setPositiveButton(android.R.string.ok, null).show();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (activity != null) {
            final java.io.File files = activity.getFilesDir();
            new Thread(() -> nie.translator.rtranslator.plamo.PersonalModelCrypto.dropStaleKey(files), "personal-model-key").start();
        }
        //magi.416: the bar names the screen shown (a sub-screen is this same class with another file)
        if (activity != null && activity.getSupportActionBar() != null) activity.getSupportActionBar().setTitle(titleOf(screen()));
        if (activity != null) {
            showVietnameseRow();
            showVietnameseModelRow();
            activity.getSharedPreferences("default", android.content.Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(languageListener);
        }
        showPersonalModelRow();
        applyDependencies();
        showNotWorking();
        android.content.SharedPreferences store = getPreferenceManager().getSharedPreferences();
        if (store != null) store.registerOnSharedPreferenceChangeListener(dependencyListener);
    }

    @Override
    public void onPause() {
        android.content.SharedPreferences store = getPreferenceManager().getSharedPreferences();
        if (store != null) store.unregisterOnSharedPreferenceChangeListener(dependencyListener);
        if (activity != null) activity.getSharedPreferences("default", android.content.Context.MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(languageListener);
        super.onPause();
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
    }

    //Activity Result API (startActivityForResult / onActivityResult are deprecated): registered at construction, as
    //the API requires
    private final androidx.activity.result.ActivityResultLauncher<Intent> openUserDictionary = registerForActivityResult(
            new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
            r -> { Intent data = r.getData(); if (r.getResultCode() == android.app.Activity.RESULT_OK && data != null && data.getData() != null) importUserDictionary(data.getData()); });

    /** Copies the picked file into app-private storage off the main thread; only counts are shown, never contents. */
    private void importUserDictionary(final android.net.Uri uri) {
        final SettingsActivity a = activity;
        if (a == null) return;
        importUserDictionaryStream(a, () -> a.getContentResolver().openInputStream(uri), R.string.user_dictionary_import_failed, displayName(a, uri));
    }

    /** The picked file's name (the encrypted personal model is told by its name), or null. */
    private static String displayName(android.content.Context c, android.net.Uri uri) {
        try (android.database.Cursor cur = c.getContentResolver().query(uri, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (RuntimeException e) {
            // no name: the file is imported by its content alone
        }
        return uri.getLastPathSegment();
    }

    /** Downloads a GitHub file (size-capped, https / GitHub hosts only) and imports it as a picked file would be. */
    private void importUserDictionaryFromUrl(final String url) {
        final SettingsActivity a = activity;
        if (a == null) return;
        importUserDictionaryStream(a, () -> nie.translator.rtranslator.jane.GitHubFiles.open(url), R.string.user_dictionary_url_failed, url.substring(url.lastIndexOf('/') + 1));
    }

    private interface StreamSource { java.io.InputStream open() throws java.io.IOException; }

    /** Whether the stream starts like an HTML page (peeked: the stream is reset). */
    static boolean looksLikeHtml(java.io.InputStream in) throws java.io.IOException {
        in.mark(512);
        byte[] b = new byte[512];
        int n = 0, r;
        while (n < b.length && (r = in.read(b, n, b.length - n)) > 0) n += r;
        in.reset();
        String head = new String(b, 0, Math.max(n, 0), java.nio.charset.StandardCharsets.UTF_8).trim().toLowerCase(java.util.Locale.ROOT);
        if (head.startsWith("\ufeff")) head = head.substring(1);
        return head.startsWith("<!doctype html") || head.startsWith("<html") || head.startsWith("<head");
    }

    private void importUserDictionaryStream(final SettingsActivity a, final StreamSource source, final int failedMessage, final String name) {
        final java.io.File dir = new java.io.File(a.getFilesDir(), nie.translator.rtranslator.jane.UserDictionary.DIR_NAME);
        new Thread("user-dictionary-import") {
            @Override
            public void run() {
                String message;
                boolean personal = false;   //the encrypted personal model or its key: a failure has its own message
                try (java.io.InputStream raw = source.open()) {
                    if (raw == null) throw new java.io.IOException("no stream");
                    java.io.InputStream in = new java.io.BufferedInputStream(raw);
                    if (nie.translator.rtranslator.plamo.PersonalModelCrypto.looksLikeKey(in)) {
                        //the key of the encrypted personal model: kept in private files (no backup), never logged or shown
                        personal = true;
                        nie.translator.rtranslator.plamo.PersonalModelCrypto.storeKey(in, a.getFilesDir());
                        final String bundled = bundledPersonalModel(a);
                        message = personalModelMessage(a, nie.translator.rtranslator.plamo.PersonalModelCrypto.tryInstall(a.getFilesDir(), bundled, () -> a.getAssets().open("personal/" + bundled)));
                    } else if (nie.translator.rtranslator.plamo.PersonalModelCrypto.isEncryptedName(name)) {
                        //the user's own encrypted personal model (used before the one in the app): stored, decrypted once the key is here
                        personal = true;
                        nie.translator.rtranslator.plamo.PersonalModelCrypto.storeEncrypted(in, name, a.getFilesDir());
                        message = personalModelMessage(a, nie.translator.rtranslator.plamo.PersonalModelCrypto.tryInstall(a.getFilesDir()));
                    } else if (looksLikeHtml(in)) {
                        //a web page (the repository or a file page in a browser), not the file itself
                        message = a.getString(R.string.user_dictionary_import_html);
                    } else if (nie.translator.rtranslator.plamo.PlamoModels.looksLikeGguf(in)) {
                        //a PLaMo LoRA adapter trained on the user's own dictionary (tools/llama/finetune): device-only
                        long bytes = nie.translator.rtranslator.plamo.PlamoModels.importAdapter(in, a.getFilesDir());
                        message = a.getString(R.string.plamo_adapter_imported, bytes / (1024 * 1024));
                    } else if (askAddOrReplace(a, in, dir)) {
                        return;   //the word table over a stored one: the dialog asks whether to add or to replace
                    } else {
                        nie.translator.rtranslator.jane.UserDictionary.Parsed p = nie.translator.rtranslator.jane.UserDictionary.importStream(in, dir);
                        message = a.getString(R.string.user_dictionary_import_result, p.kind.header, p.accepted(), p.rejected, p.duplicates);
                    }
                } catch (java.io.IOException | IllegalArgumentException | SecurityException e) {
                    message = a.getString(e instanceof nie.translator.rtranslator.jane.GitHubFiles.DownloadException ? failedMessage
                            : personal && e instanceof java.io.IOException ? R.string.personal_model_failed : R.string.user_dictionary_import_failed);
                }
                final String shown = message;
                a.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (a.isFinishing() || a.isDestroyed()) return;
                        if (isAdded()) showPersonalModelRow();
                        new AlertDialog.Builder(a).setMessage(shown).setPositiveButton(android.R.string.ok, null).show();
                    }
                });
            }
        }.start();
    }

    /**
     * A word table (my-words) picked while the stored one has rows: shows how many words are new and which are there with
     * another reading or translation, and lets the user add the new words (keeping every stored row) or replace the table
     * as before. @return false (the stream is reset) for any other file or an empty stored table
     */
    private boolean askAddOrReplace(final SettingsActivity a, java.io.InputStream in, final java.io.File dir) throws java.io.IOException {
        in.mark(nie.translator.rtranslator.jane.UserDictionary.MAX_BYTES + 1);
        java.io.BufferedReader first = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8), 256);
        boolean words = nie.translator.rtranslator.jane.UserDictionary.kindOf(first.readLine()) == nie.translator.rtranslator.jane.UserDictionary.Kind.MY_WORDS;
        in.reset();
        if (!words) return false;
        final java.util.List<nie.translator.rtranslator.jane.UserGlossary.Row> stored = nie.translator.rtranslator.jane.UserGlossary.stored(dir);
        if (stored.isEmpty()) return false;
        java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) {
            buf.write(b, 0, n);
            if (buf.size() > nie.translator.rtranslator.jane.UserDictionary.MAX_BYTES) throw new IllegalArgumentException("dictionary file too large");
        }
        final byte[] data = buf.toByteArray();
        nie.translator.rtranslator.jane.UserGlossary.Merge m = nie.translator.rtranslator.jane.UserGlossary.merge(stored,
                nie.translator.rtranslator.jane.UserGlossary.parse(new java.io.StringReader(new String(data, java.nio.charset.StandardCharsets.UTF_8))));
        StringBuilder diff = new StringBuilder();
        for (int i = 0; i < m.differing.size() && i < 10; i++) diff.append(i == 0 ? "" : "、").append(m.differing.get(i));
        if (m.differing.size() > 10) diff.append(" ほか");
        final String question = a.getString(R.string.my_words_import_question, stored.size(), m.added, m.same, m.differing.size())
                + (m.differing.isEmpty() ? "" : "\n" + a.getString(R.string.my_words_import_differing, diff.toString()));
        a.runOnUiThread(() -> {
            if (a.isFinishing() || a.isDestroyed()) return;
            new AlertDialog.Builder(a)
                    .setTitle(R.string.my_words_import_title)
                    .setMessage(question)
                    .setPositiveButton(R.string.my_words_import_add, (d, w) -> storeWordTable(a, dir, data, true))
                    .setNeutralButton(R.string.my_words_import_replace, (d, w) -> storeWordTable(a, dir, data, false))
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
        });
        return true;
    }

    private void storeWordTable(final SettingsActivity a, final java.io.File dir, final byte[] data, final boolean add) {
        new Thread("my-words-import") {
            @Override
            public void run() {
                String message;
                try {
                    if (add) {
                        nie.translator.rtranslator.jane.UserGlossary.Merge m = nie.translator.rtranslator.jane.UserGlossary.add(dir,
                                new java.io.StringReader(new String(data, java.nio.charset.StandardCharsets.UTF_8)));
                        message = a.getString(R.string.my_words_import_added, m.added, m.table.size());
                    } else {
                        nie.translator.rtranslator.jane.UserDictionary.Parsed p = nie.translator.rtranslator.jane.UserDictionary.importStream(new java.io.ByteArrayInputStream(data), dir);
                        message = a.getString(R.string.user_dictionary_import_result, p.kind.header, p.accepted(), p.rejected, p.duplicates);
                    }
                } catch (java.io.IOException | IllegalArgumentException e) {
                    message = a.getString(R.string.user_dictionary_import_failed);
                }
                final String shown = message;
                a.runOnUiThread(() -> {
                    if (a.isFinishing() || a.isDestroyed()) return;
                    new AlertDialog.Builder(a).setMessage(shown).setPositiveButton(android.R.string.ok, null).show();
                });
            }
        }.start();
    }

    /** The encrypted personal model in the APK (assets/personal/, put there by copyPersonalModel), or null. */
    private static String bundledPersonalModel(SettingsActivity a) {
        try {
            String[] files = a.getAssets().list("personal");
            if (files != null) for (String f : files) if (nie.translator.rtranslator.plamo.PersonalModelCrypto.isEncryptedName(f)) return f;
        } catch (java.io.IOException e) { /* none */ }
        return null;
    }

    /** The row that goes back to the previous personal model: there only while a previous one is kept. */
    private void showPersonalModelRow() {
        Preference row = rowOf("personalModelSwitch");
        if (row == null || activity == null) return;
        java.io.File files = activity.getFilesDir();
        boolean has = nie.translator.rtranslator.plamo.PersonalModelCrypto.hasPrevious(files);
        row.setVisible(has);
        if (has) row.setSummary(getString(R.string.preference_description_personal_model_switch, personalModelLabel(activity, false), personalModelLabel(activity, true)));
    }

    private static String personalModelLabel(SettingsActivity a, boolean previous) {
        String l = nie.translator.rtranslator.plamo.PersonalModelCrypto.label(a.getFilesDir(), previous);
        return l == null ? a.getString(R.string.personal_model_none) : l;
    }

    private void askPersonalModelSwitch() {
        final SettingsActivity a = activity;
        if (a == null) return;
        new AlertDialog.Builder(a)
                .setMessage(getString(R.string.personal_model_switch_confirm, personalModelLabel(a, true)))
                .setPositiveButton(R.string.personal_model_switch_ok, (dialog, which) -> new Thread("personal-model-switch") {
                    @Override
                    public void run() {   //off the main thread: it waits for an import that is running
                        String message;
                        try {
                            message = nie.translator.rtranslator.plamo.PersonalModelCrypto.switchToPrevious(a.getFilesDir())
                                    ? a.getString(R.string.personal_model_switched, personalModelLabel(a, false)) : a.getString(R.string.personal_model_switch_failed);
                            android.util.Log.i("plamo", "personal model switched to " + nie.translator.rtranslator.plamo.PersonalModelCrypto.label(a.getFilesDir(), false));
                        } catch (java.io.IOException | RuntimeException e) {
                            message = a.getString(R.string.personal_model_switch_failed);
                        }
                        final String shown = message;
                        a.runOnUiThread(() -> {
                            if (a.isFinishing() || a.isDestroyed()) return;
                            if (isAdded()) showPersonalModelRow();
                            new AlertDialog.Builder(a).setMessage(shown).setPositiveButton(android.R.string.ok, null).show();
                        });
                    }
                }.start())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** The Japanese status of the personal model import (the key is never part of it). */
    private static String personalModelMessage(SettingsActivity a, nie.translator.rtranslator.plamo.PersonalModelCrypto.Result r) {
        android.util.Log.i("plamo", "personal model import: " + r);   // status and version only
        switch (r.status) {
            case INSTALLED:
                androidx.preference.PreferenceManager.getDefaultSharedPreferences(a).edit().putString("personalModelVersion", r.version).apply();
                return a.getString(R.string.personal_model_installed, r.version);
            case NEED_KEY: return a.getString(R.string.personal_model_need_key);
            case NEED_FILE: return a.getString(R.string.personal_model_need_file);
            case WRONG_KEY: return a.getString(R.string.personal_model_wrong_key);
            case NO_MEMORY: return a.getString(R.string.personal_model_no_memory);
            case FAILED: return a.getString(R.string.personal_model_failed);
            default: return a.getString(R.string.personal_model_corrupt);
        }
    }

    public boolean isDownloading() {
        return isDownloading;
    }

    public void addDownload() {
        if (downloads == 0) {
            isDownloading = true;
            progressBar.setVisibility(View.VISIBLE);
        }
        downloads++;
    }

    public void removeDownload() {
        if (downloads > 0) {
            if (downloads == 1) {
                progressBar.setVisibility(View.GONE);
                isDownloading = false;
            }
            downloads--;
        }
    }

    public LanguagePreference getLanguagePreference() {
        return languagePreference;
    }

    private void notifyInternetLack(int action, String data) {
        Messenger selfMessenger = new Messenger(selfHandler);
        Message message = Message.obtain();
        Bundle bundle = new Bundle();
        bundle.putInt("type", ON_INTERNET_LACK);
        bundle.putInt("action", action);
        bundle.putString("newPassword", data);
        message.setData(bundle);
        try {
            selfMessenger.send(message);
        } catch (RemoteException e) {
            e.printStackTrace();
        }
    }

    private void notifyMissingGoogleTTSDialog() {
        Messenger selfMessenger = new Messenger(selfHandler);
        Message message = Message.obtain();
        Bundle bundle = new Bundle();
        bundle.putInt("type", ON_MISSING_GOOGLE_TTS);   //magi.211: was "command": the handler reads "type" (showed the no-internet dialog)
        message.setData(bundle);
        try {
            selfMessenger.send(message);
        } catch (RemoteException e) {
            e.printStackTrace();
        }
    }


    public void onFailure(int[] reasons, long value, int action, @Nullable String data) {
        for (int aReason : reasons) {
            switch (aReason) {
                case ErrorCodes.SAFETY_NET_EXCEPTION:
                case ErrorCodes.MISSED_CONNECTION:
                    notifyInternetLack(action, data);
                    break;
                case ErrorCodes.MISSING_GOOGLE_TTS:
                    notifyMissingGoogleTTSDialog();
                    break;   //magi.211: fell through to the generic error as well
                default:
                    activity.onError(aReason, value);
                    break;
            }
        }
    }

    /** characters of the log shown in the dialog (the newest) */
    private static final int LOG_SHOWN = 30000;

    private void showLogDialog() {
        final android.content.Context ctx = requireContext().getApplicationContext();
        new Thread(() -> {
            final String log = nie.translator.rtranslator.tools.CrashLog.read(ctx);
            android.app.Activity act = getActivity();   //magi.212: detached between the check and requireActivity() threw
            if (act == null || !isAdded()) return;
            act.runOnUiThread(() -> {
                if (!isAdded()) return;
                android.widget.TextView tv = new android.widget.TextView(requireContext());
                //BUG-36: laying out the whole log (about 400,000 characters) held the main thread about 1 s (device
                //magi.581: "Skipped 62 frames" twice). The screen shows the end; copy and share are unchanged
                tv.setText(log.length() > LOG_SHOWN ? getString(R.string.log_tail_note) + "\n" + log.substring(log.indexOf('\n', log.length() - LOG_SHOWN) + 1) : log);
                tv.setTextIsSelectable(true);
                tv.setTypeface(android.graphics.Typeface.MONOSPACE);
                tv.setTextSize(11);
                int pad = (int) (12 * getResources().getDisplayMetrics().density);
                tv.setPadding(pad, pad, pad, pad);
                android.widget.ScrollView sv = new android.widget.ScrollView(requireContext());
                sv.addView(tv);
                new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                        .setTitle(R.string.preference_title_show_log)
                        .setView(sv)
                        .setPositiveButton(R.string.log_share, (d, w) -> {
                            android.content.Intent send = new android.content.Intent(android.content.Intent.ACTION_SEND);
                            send.setType("text/plain");
                            send.putExtra(android.content.Intent.EXTRA_SUBJECT, "MagiTranslator log");
                            send.putExtra(android.content.Intent.EXTRA_TEXT, log.length() > 100000 ? log.substring(log.length() - 100000) : log);
                            startActivity(android.content.Intent.createChooser(send, getString(R.string.log_share)));
                        })
                        .setNeutralButton(R.string.log_copy, (d, w) -> {
                            android.content.ClipboardManager cm = (android.content.ClipboardManager) requireContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("MagiTranslator log", log));
                        })
                        .setNegativeButton(R.string.log_clear, (d, w) -> new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                                .setMessage(R.string.log_clear_confirm)
                                .setPositiveButton(R.string.log_clear, (d2, w2) -> {
                                    nie.translator.rtranslator.tools.CrashLog.clearAll(ctx);
                                    nie.translator.rtranslator.tools.AudioDump.deleteAll();
                                })
                                .setNegativeButton(android.R.string.cancel, null)
                                .show())
                        .show();
            });
        }, "log-reader").start();
    }
}
