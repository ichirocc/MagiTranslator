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

package nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie;

import android.os.Looper;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.LocaleSpan;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityEvent;
import android.widget.AdapterView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.appcompat.widget.Toolbar;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.core.view.accessibility.AccessibilityViewCommand;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.Locale;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.ErrorCodes;
import nie.translator.rtranslator.tools.Tools;
import nie.translator.rtranslator.tools.gui.ButtonMic;
import nie.translator.rtranslator.tools.gui.ButtonSound;
import nie.translator.rtranslator.tools.gui.DeactivableButton;
import nie.translator.rtranslator.tools.gui.GuiTools;
import nie.translator.rtranslator.tools.gui.messages.GuiMessage;
import nie.translator.rtranslator.tools.gui.messages.MessagesAdapter;
import nie.translator.rtranslator.tools.services_communication.ServiceCommunicator;
import nie.translator.rtranslator.tools.services_communication.ServiceCommunicatorListener;
import nie.translator.rtranslator.voice_translation.VoiceTranslationActivity;
import nie.translator.rtranslator.voice_translation.VoiceTranslationFragment;
import nie.translator.rtranslator.voice_translation.VoiceTranslationService;


public class WalkieTalkieFragment extends VoiceTranslationFragment {
    public static final int ACCESSIBILITY_ACTIVATE_INPUTS_DELAY = 5000;
    public static final int INITIALIZE = 0;
    public static final long LONG_PRESS_THRESHOLD_MS = 700;
    private boolean isMicAutomatic = true;
    private ConstraintLayout container;
    protected ButtonMic microphone;
    private ButtonMic leftMicrophone;
    private ButtonMic rightMicrophone;
    private ConstraintLayout constraintLayout;
    //magi.417: the panel shown while the microphone is not allowed, and whether this start asked for the service
    @Nullable
    private View micPermissionPanel;
    @Nullable
    private TextView micPermissionText;
    @Nullable
    private MaterialButton micPermissionButton;
    private boolean connectAsked = false;
    private boolean started = false;
    private MaterialButton firstLanguageSelector;
    private MaterialButton secondLanguageSelector;
    private AppCompatImageButton settingsButton;
    private ButtonSound sound;
    private long lastPressedLeftMic = -1;
    private long lastPressedRightMic = -1;
    private Handler mHandler = new Handler(Looper.myLooper());
    //connection
    protected WalkieTalkieService.WalkieTalkieServiceCommunicator walkieTalkieServiceCommunicator;
    protected VoiceTranslationService.VoiceTranslationServiceCallback walkieTalkieServiceCallback;

    public WalkieTalkieFragment() {
        // Required empty public constructor
    }

    /** whether the conversation shows rows, which leaving it would drop (they are not stored) */
    public boolean hasRows() {
        return mAdapter != null && mAdapter.getItemCount() > 0;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        walkieTalkieServiceCommunicator = new WalkieTalkieService.WalkieTalkieServiceCommunicator(0);
        walkieTalkieServiceCallback = new WalkieTalkieServiceCallback();
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        // Inflate the layout for this fragment
        return inflater.inflate(R.layout.fragment_walkie_talkie, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        constraintLayout = view.findViewById(R.id.container);
        container = view.findViewById(R.id.walkie_talkie_main_container);
        firstLanguageSelector = view.findViewById(R.id.first_lang_selector);
        secondLanguageSelector = view.findViewById(R.id.second_lang_selector);
        sound = view.findViewById(R.id.soundButton);
        //magi.289: reading aloud is off (res tts_enabled=false): its button is not shown
        if (!nie.translator.rtranslator.tools.TTS.enabled(view.getContext())) sound.setVisibility(View.GONE);
        microphone = view.findViewById(R.id.buttonMic);
        microphone.initialize(this, view.findViewById(R.id.leftLine), view.findViewById(R.id.centerLine), view.findViewById(R.id.rightLine));
        leftMicrophone = view.findViewById(R.id.buttonMicFirst);
        leftMicrophone.initialize(null, view.findViewById(R.id.leftLineL), view.findViewById(R.id.centerLineL), view.findViewById(R.id.rightLineL));
        rightMicrophone = view.findViewById(R.id.buttonMicSecond);
        rightMicrophone.initialize(null, view.findViewById(R.id.leftLineR), view.findViewById(R.id.centerLineR), view.findViewById(R.id.rightLineR));
        //magi.415: a language keeps one colour everywhere (header chip, row badge, microphone, label): the first
        //language's microphone is in colour A, the second's in colour B. Idle = a tint, open = the solid colour.
        //Set before the first state (deactivateInputs below), so no state is drawn with the shared colours.
        android.content.Context themed = view.getContext();
        leftMicrophone.setPalette(
                micColor(themed, R.attr.magiOnSpeakerA, R.attr.magiSpeakerA),
                micColor(themed, R.attr.magiSpeakerAText, R.attr.magiSpeakerASoft));
        rightMicrophone.setPalette(
                micColor(themed, R.attr.magiOnSpeakerB, R.attr.magiSpeakerB),
                micColor(themed, R.attr.magiSpeakerBText, R.attr.magiSpeakerBSoft));
        //the centre microphone: open = the key colour as before, idle = a neutral surface a little stronger than the dock
        microphone.setPalette(null, micColor(themed, R.attr.colorPrimaryStrong, R.attr.colorBackgroundStrong));
        //magi.415 (review): with the language buttons both side microphones are open at once: only the one recording is
        //solid, the other keeps its tint (the centre one stays solid while open: it is listening all the time)
        leftMicrophone.setSolidOnlyWhileListening(true);
        rightMicrophone.setSolidOnlyWhileListening(true);
        emptyHintFirst = view.findViewById(R.id.emptyHintFirst);
        emptyHintSecond = view.findViewById(R.id.emptyHintSecond);
        createStage(view);
        //magi.374 (desk check): the label under the centre mic (自動), not the layout's invisible placeholder: the status of
        //magi.197 / 370 / 371 was written to a view never shown
        busyLabel = view.findViewById(R.id.textButton3);   //magi.197: 認識中… / 翻訳中… for the operator
        settingsButton = view.findViewById(R.id.settingsButton);
        boolean group = getArguments() != null && getArguments().getBoolean("group", false);
        int titleRes = group ? R.string.title_fragment_group : R.string.title_fragment_walkie_talkie;
        //magi.417: the mode is a chip that opens the sheet to choose ふたり / グループ
        TextView titleView = view.findViewById(R.id.title);
        if (titleView != null) {
            titleView.setText(titleRes);
            titleView.setContentDescription(getString(R.string.mode_chip_description, getString(titleRes)));
            titleView.setOnClickListener(v -> showModeSheet());
        }
        View textSizeButton = view.findViewById(R.id.textSizeButton);
        if (textSizeButton != null) textSizeButton.setOnClickListener(v -> showTextSizeSheet());
        micPermissionPanel = view.findViewById(R.id.micPermissionPanel);
        micPermissionText = view.findViewById(R.id.micPermissionText);
        micPermissionButton = view.findViewById(R.id.micPermissionButton);
        if (micPermissionButton != null) micPermissionButton.setOnClickListener(v -> {
            if (activity != null && activity.hasMicPermission() && activity.isConversationStoppedByBack()) { resumeAfterBack(); return; }   //magi.420
            if (activity != null && !activity.isFinishing()) activity.requestMicPermission();
        });
        gettingReadyIcon = view.findViewById(R.id.translationGettingReady);
        powerSaveLabel = view.findViewById(R.id.powerSaveLabel);
        if (powerSaveLabel != null) powerSaveLabel.setOnClickListener(v -> {
            android.widget.Toast.makeText(v.getContext(), R.string.power_save_hint, android.widget.Toast.LENGTH_LONG).show();
            try {
                startActivity(new android.content.Intent(android.provider.Settings.ACTION_BATTERY_SAVER_SETTINGS));
            } catch (Exception ignored) { }
        });
        description.setText(group ? R.string.description_group : R.string.description_walkie_talkie);
        deactivateInputs(DeactivableButton.DEACTIVATED);
        //container.setVisibility(View.INVISIBLE);  //we make the UI invisible until the restore of the attributes from the service (to avoid instant changes of the UI).
        Global globalApp = (Global) requireActivity().getApplication();
        //Set TalkBack initial brief
        String accessibilityBrief = getResources().getString(titleRes) + ", " + getResources().getString(R.string.from) + " "
                + globalApp.getFirstLanguage(true).getDisplayNameWithoutTTS() + " " + getResources().getString(R.string.to) + " "
                + globalApp.getSecondLanguage(true).getDisplayNameWithoutTTS();
        view.setAccessibilityPaneTitle(accessibilityBrief);
    }

    //magi.415: the two side hints of the empty conversation (which microphone is whose)
    @Nullable
    private TextView emptyHintFirst;
    @Nullable
    private TextView emptyHintSecond;

    private static ButtonMic.ButtonMicColor micColor(android.content.Context context, int iconAttr, int backgroundAttr) {
        return new ButtonMic.ButtonMicColor(GuiTools.getColorStateList(context, iconAttr), GuiTools.getColorStateList(context, backgroundAttr));
    }

    /**
     * magi.415 (review): the name of a language's microphone in the empty screen's hint: the app-language name (as on
     * the header chip) with the name written under that microphone, e.g. 「ネパール語（नेपाली）」. One name when both are equal.
     */
    private String hintMicName(CustomLocale language) {
        String name = language.getDisplayNameWithoutTTS();
        String own = nativeName(language);
        if (own == null || own.equalsIgnoreCase(name)) return name;
        return getString(R.string.empty_hint_name_pair, name, own);
    }

    /**
     * magi.415: the language's own name ("日本語", "नेपाली", "Tiếng Việt") for the label under its microphone, so that
     * the partner can read which microphone is theirs. The app-language name is used when the platform has none.
     */
    private static String nativeName(CustomLocale language) {
        java.util.Locale locale = language.getLocale();
        String name = locale == null ? null : locale.getDisplayLanguage(locale);
        if (name == null || name.isEmpty()) return language.getDisplayNameWithoutTTS();
        return name.substring(0, 1).toUpperCase(locale) + name.substring(1);
    }

    private String getViewName(View view) {
        if (view.getId() == View.NO_ID) {
            return view.getClass().getSimpleName();
        }

        try {
            return getResources()
                    .getResourceEntryName(view.getId());
        } catch (Exception e) {
            return view.getClass().getSimpleName();
        }
    }

    @SuppressWarnings("deprecation")  // kept: moving these bodies to onViewCreated reorders base/subclass initialisation
    @Override
    public void onActivityCreated(@Nullable Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);
        final View.OnClickListener deactivatedClickListener = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                //Toast.makeText(activity, getResources().getString(R.string.error_wait_initialization), Toast.LENGTH_SHORT).show();
                if (activity != null && activity.isConversationStoppedByBack()) resumeAfterBack();   //magi.420: a tap resumes
            }
        };
        final View.OnClickListener micMissingClickListener = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                activity.requestMicPermission();   //magi.417: the system's dialog or its settings page (it was the app's own dialog)
            }
        };
        Toolbar toolbar = activity.findViewById(R.id.toolbarWalkieTalkie);
        activity.setSupportActionBar(toolbar);
        // we give the constraint layout the information on the system measures (status bar etc.), which has the fragmentContainer,
        // because they are not passed to it if started with a Transaction and therefore it overlaps the status bar because it fitsSystemWindows does not work
        WindowInsets windowInsets = activity.getFragmentContainer().getRootWindowInsets();
        if (windowInsets != null) {
            constraintLayout.dispatchApplyWindowInsets(windowInsets.replaceSystemWindowInsets(windowInsets.getSystemWindowInsetLeft(),windowInsets.getSystemWindowInsetTop(),windowInsets.getSystemWindowInsetRight(),0));
        }

        // setting of the selected languages
        setFirstLanguage(global.getFirstLanguage(true));
        setSecondLanguage(global.getSecondLanguage(true));

        settingsButton.setOnClickListener(v -> activity.openSettings());
        //magi.417: 会話 / テキスト at the top of the screen
        //opening テキスト stops listening and the rows are not kept: asked first when there are rows to lose
        nie.translator.rtranslator.tools.gui.PlaceSwitch.bind(getView(), activity, false, this::hasRows);

        sound.setOnClickListenerForDeactivated(deactivatedClickListener);
        sound.setOnClickListenerForTTSError(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(global, R.string.error_tts_toast, Toast.LENGTH_SHORT).show();
            }
        });
        sound.setOnClickListenerForActivated(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (sound.isMute()) {
                    startSound();
                } else {
                    stopSound();
                }
            }
        });

        microphone.setOnClickListenerForActivated(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (microphone.getState() == ButtonMic.STATE_NORMAL) {
                    pulse(microphone, !isMicAutomatic || microphone.isMute());
                    if(isMicAutomatic) {
                        if (microphone.isMute()) {
                            startMicrophone(true);
                        } else {
                            stopMicrophone(true);
                        }
                    }else{
                        switchMicMode(true);
                    }
                }
            }
        });
        microphone.setOnClickListenerForDeactivatedForMissingMicPermission(micMissingClickListener);
        microphone.setOnClickListenerForDeactivated(deactivatedClickListener);
        setAutoMicDescriptionHandlerForAccessibility(microphone);

        leftMicrophone.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch(event.getAction()) {
                    //magi.212: the press taken away (a system gesture, a dialog): a hold ends as when released, a tap stays
                    case MotionEvent.ACTION_CANCEL:
                        if (lastPressedLeftMic != -1 && System.currentTimeMillis() - lastPressedLeftMic > LONG_PRESS_THRESHOLD_MS
                                && leftMicrophone.isListening() && walkieTalkieServiceCommunicator != null) {
                            walkieTalkieServiceCommunicator.stopRecognizingFirstLanguage();
                        }
                        lastPressedLeftMic = -1;
                        return true;
                    case MotionEvent.ACTION_DOWN:  // PRESSED
                        if (walkieTalkieServiceCommunicator == null) return true;   //magi.212: not connected yet
                        if (leftMicrophone.getActivationStatus() == DeactivableButton.ACTIVATED && leftMicrophone.getState() == ButtonMic.STATE_NORMAL) {
                            if(isMicAutomatic) {
                                switchMicMode(false);
                            }
                            pulse(leftMicrophone, !leftMicrophone.isListening());
                            if(!leftMicrophone.isListening()){
                                walkieTalkieServiceCommunicator.startRecognizingFirstLanguage();
                                //leftMicrophone.onVoiceStarted();
                            }else{
                                //leftMicrophone.onVoiceEnded();
                                walkieTalkieServiceCommunicator.stopRecognizingFirstLanguage();
                            }
                            lastPressedLeftMic = System.currentTimeMillis();
                        }
                        return true;
                    case MotionEvent.ACTION_UP:  // RELEASED
                        if(leftMicrophone.getActivationStatus() == DeactivableButton.ACTIVATED){
                            if(leftMicrophone.getState() == ButtonMic.STATE_NORMAL && lastPressedLeftMic != -1){
                                if(System.currentTimeMillis() - lastPressedLeftMic <= LONG_PRESS_THRESHOLD_MS){  //short click release
                                    //we already started the recording in the ACTION_DOWN, so we do nothing here (the stop will be done in the next click in ACTION_DOWN)
                                }else{   //long click release
                                    if(leftMicrophone.isListening()){
                                        //leftMicrophone.onVoiceEnded();
                                        walkieTalkieServiceCommunicator.stopRecognizingFirstLanguage();
                                    }
                                }
                            }
                        }else{
                            leftMicrophone.performClick();
                        }
                        lastPressedLeftMic = -1;
                        return true;
                }
                return false;
            }
        });
        leftMicrophone.setOnClickListenerForDeactivatedForMissingMicPermission(micMissingClickListener);
        leftMicrophone.setOnClickListenerForDeactivated(deactivatedClickListener);
        setManualMicClickListenerForAccessibility(leftMicrophone, Global.LanguageNumber.FIRST);
        setManualMicDescriptionHandlerForAccessibility(leftMicrophone, Global.LanguageNumber.FIRST);

        rightMicrophone.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                switch(event.getAction()) {
                    //magi.212: the press taken away (a system gesture, a dialog): a hold ends as when released, a tap stays
                    case MotionEvent.ACTION_CANCEL:
                        if (lastPressedRightMic != -1 && System.currentTimeMillis() - lastPressedRightMic > LONG_PRESS_THRESHOLD_MS
                                && rightMicrophone.isListening() && walkieTalkieServiceCommunicator != null) {
                            walkieTalkieServiceCommunicator.stopRecognizingSecondLanguage();
                        }
                        lastPressedRightMic = -1;
                        return true;
                    case MotionEvent.ACTION_DOWN:  // PRESSED
                        if (walkieTalkieServiceCommunicator == null) return true;   //magi.212: not connected yet
                        if (rightMicrophone.getActivationStatus() == DeactivableButton.ACTIVATED && rightMicrophone.getState() == ButtonMic.STATE_NORMAL) {
                            if(isMicAutomatic) {
                                switchMicMode(false);
                            }
                            pulse(rightMicrophone, !rightMicrophone.isListening());
                            if(!rightMicrophone.isListening()){
                                //rightMicrophone.onVoiceStarted();
                                walkieTalkieServiceCommunicator.startRecognizingSecondLanguage();
                            }else{
                                walkieTalkieServiceCommunicator.stopRecognizingSecondLanguage();
                            }
                            lastPressedRightMic = System.currentTimeMillis();
                        }
                        return true;
                    case MotionEvent.ACTION_UP:  // RELEASED
                        if(rightMicrophone.getActivationStatus() == DeactivableButton.ACTIVATED){
                            if(rightMicrophone.getState() == ButtonMic.STATE_NORMAL && lastPressedRightMic != -1){
                                if(System.currentTimeMillis() - lastPressedRightMic <= LONG_PRESS_THRESHOLD_MS){  //short click release

                                }else{   //long click release
                                    if(rightMicrophone.isListening()){
                                        walkieTalkieServiceCommunicator.stopRecognizingSecondLanguage();
                                    }
                                }
                            }
                        }else{
                            rightMicrophone.performClick();
                        }
                        lastPressedRightMic = -1;
                        return true;
                }
                return false;
            }
        });
        rightMicrophone.setOnClickListenerForDeactivatedForMissingMicPermission(micMissingClickListener);
        rightMicrophone.setOnClickListenerForDeactivated(deactivatedClickListener);
        setManualMicClickListenerForAccessibility(rightMicrophone, Global.LanguageNumber.SECOND);
        setManualMicDescriptionHandlerForAccessibility(rightMicrophone, Global.LanguageNumber.SECOND);

    }

    // ===== magi.417: the mode sheet, the text size sheet, the microphone permission panel =====

    /**
     * ふたり / グループ. Choosing the other mode restarts the screen and the listening service the way the text
     * screen's two mode buttons did (the recorder's noise gate and the notification are built for one mode):
     * the rows shown now are not kept, and the sheet says so.
     */
    private void showModeSheet() {
        if (activity == null || !isAdded() || activity.isFinishing()) return;
        final boolean group = getArguments() != null && getArguments().getBoolean("group", false);
        //setting talkStage: 対面 is chosen here too (it opens by itself when the phone is laid flat)
        final boolean withFace = stage != null && !group;
        String two = getString(R.string.title_fragment_walkie_talkie), many = getString(R.string.title_fragment_group);
        String twoHint = getString(R.string.mode_two_hint), manyHint = getString(R.string.mode_group_hint);
        nie.translator.rtranslator.tools.gui.Sheets.choices(activity, getString(R.string.mode_sheet_title), keptNote(R.string.mode_sheet_note),
                withFace ? new CharSequence[]{two, many, getString(R.string.mode_face)} : new CharSequence[]{two, many},
                withFace ? new CharSequence[]{twoHint, manyHint, getString(R.string.mode_face_hint)} : new CharSequence[]{twoHint, manyHint},
                null, group ? 1 : 0, true, index -> {
                    if (index == 2) { showFace(false); return; }
                    boolean wantGroup = index == 1;
                    if (wantGroup != group && activity != null && !activity.isFinishing() && isAdded()) activity.switchVoiceMode(wantGroup);
                });
    }

    /**
     * The text size of the rows (the setting 文字の大きさ, key fontScale, the same five values). Applied at once to
     * the rows on screen; the activity takes the new size as its own, so nothing is left to rebuild on the next
     * resume. The sheet stays open to try sizes. The conversation goes on listening under it.
     */
    private void showTextSizeSheet() {
        if (activity == null || !isAdded() || activity.isFinishing()) return;
        final String[] entries = getResources().getStringArray(R.array.font_scale_entries);
        final String[] values = getResources().getStringArray(R.array.font_scale_values);
        if (entries.length == 0 || entries.length != values.length) return;
        final android.content.SharedPreferences prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(activity);
        float now = nie.translator.rtranslator.tools.gui.AppFontScale.of(activity);
        int checked = 0;
        float[] scales = new float[values.length];
        for (int i = 0; i < values.length; i++) {
            scales[i] = nie.translator.rtranslator.tools.gui.FontScale.parse(values[i]);
            if (scales[i] == now) checked = i;
        }
        nie.translator.rtranslator.tools.gui.Sheets.choices(activity, getString(R.string.font_scale), getString(R.string.text_size_note),
                entries, null, scales, checked, false, index -> {
                    if (activity == null || index < 0 || index >= values.length) return;
                    prefs.edit().putString(nie.translator.rtranslator.tools.gui.FontScale.KEY, values[index]).apply();
                    activity.adoptFontScale();   //no recreate on the next resume for a size already shown
                    if (mAdapter != null) mAdapter.setFontScale(nie.translator.rtranslator.tools.gui.FontScale.parse(values[index]));
                    refreshStage();
                });
    }

    /**
     * The panel under the header while the microphone is not allowed: what is missing and one button. The button
     * asks the system; once the system no longer shows its dialog it opens the app's page in the system settings.
     */
    private void updateMicPermissionPanel() {
        if (micPermissionPanel == null || activity == null) return;
        boolean granted = activity.hasMicPermission();
        if (granted && activity.isConversationStoppedByBack()) {
            //magi.420: Back stopped the conversation: the same panel says it is paused, its button (or a microphone) resumes
            micPermissionPanel.setVisibility(View.VISIBLE);
            if (micPermissionText != null) micPermissionText.setText(R.string.conversation_paused_by_back);
            if (micPermissionButton != null) micPermissionButton.setText(R.string.conversation_resume);
            return;
        }
        micPermissionPanel.setVisibility(granted ? View.GONE : View.VISIBLE);
        if (granted) return;
        boolean blocked = activity.isMicBlocked();
        if (micPermissionText != null) micPermissionText.setText(blocked ? R.string.mic_permission_blocked : R.string.description_permission_walkietalkie);
        if (micPermissionButton != null) micPermissionButton.setText(blocked ? R.string.mic_permission_open_settings : R.string.mic_permission_grant);
    }

    /**
     * magi.420: the user resumes the conversation Back stopped: the service starts as when the screen opens (it
     * listens as it did before Back, in the mode it was in).
     */
    private void resumeAfterBack() {
        if (activity == null || !isAdded() || getView() == null) return;
        activity.resumeConversationAfterBack();
        updateMicPermissionPanel();
        if (started && !connectAsked && activity.hasMicPermission()) {
            connectAsked = true;
            connectToService();
        }
    }

    /** the answer to the permission request (also called when it was already granted) */
    @Override
    public void onMicPermissionResult(boolean granted) {
        if (!isAdded() || getView() == null) return;
        updateMicPermissionPanel();
        if (granted && activity != null && activity.isConversationStoppedByBack()) {
            //magi.420: granted while Back's stop holds: do not connect (the gate would refuse and leave connectAsked
            //stuck true, so 再開 would do nothing). The microphones become tappable to resume.
            connectAsked = false;
            deactivateInputs(DeactivableButton.DEACTIVATED);
            return;
        }
        if (granted && started && !connectAsked) {
            connectAsked = true;
            connectToService();   //the service starts now; the inputs open when its attributes arrive
        }
    }

    /** shown while the translation models load (first translation after the start): the operator knows to wait */
    @Nullable
    private View gettingReadyIcon;
    private final Runnable gettingReadyPoll = new Runnable() {
        @Override
        public void run() {
            nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator tr = global != null ? global.getTranslator() : null;
            boolean on = false;
            if (tr != null) {
                tr.preloadJaNe(global.getFirstLanguage(true), global.getSecondLanguage(true));   //once; nothing for other pairs
                tr.preloadJaVi(global.getFirstLanguage(true), global.getSecondLanguage(true));   //magi.204: HY-MT, once for ja<->vi
                tr.preloadAsrTerms(global.getFirstLanguage(true), global.getSecondLanguage(true));   //magi.291: dictionaries for Parakeet, any pair
                on = tr.isGettingReady();
            }
            if (gettingReadyIcon != null) gettingReadyIcon.setVisibility(on ? View.VISIBLE : View.GONE);
            mHandler.postDelayed(this, 500);
        }
    };

    //magi.229: the power save label (Gemini and Nano are not used in power save mode)
    private TextView powerSaveLabel;
    private boolean powerSaveRegistered = false;
    private final android.content.BroadcastReceiver powerSaveReceiver = new android.content.BroadcastReceiver() {
        @Override
        public void onReceive(android.content.Context context, android.content.Intent intent) { updatePowerSave(); }
    };

    private void updatePowerSave() {
        if (powerSaveLabel == null || getContext() == null) return;
        android.os.PowerManager pm = (android.os.PowerManager) getContext().getSystemService(android.content.Context.POWER_SERVICE);
        boolean on = pm != null && pm.isPowerSaveMode();
        powerSaveLabel.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    @Override
    public void onStart() {
        super.onStart();
        //magi.229: power save mode shown on the screen, kept up to date while the screen is visible
        updatePowerSave();
        try {
            androidx.core.content.ContextCompat.registerReceiver(requireContext(), powerSaveReceiver,
                    new android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), androidx.core.content.ContextCompat.RECEIVER_EXPORTED);
            powerSaveRegistered = true;
        } catch (Exception ignored) { }
        mHandler.post(gettingReadyPoll);   //removed in onStop with the handler's other callbacks
        started = true;
        watchFlat(true);
        //magi.417: without the microphone permission the screen is shown but nothing is connected: the listening
        //service (a microphone foreground service) is not started, the microphones say what is missing and the
        //panel offers the button. Until magi.416 this screen was not opened without the permission.
        updateMicPermissionPanel();
        if (!activity.hasMicPermission()) {
            connectAsked = false;
            if (getArguments() != null) getArguments().remove("firstStart");
            deactivateInputs(DeactivableButton.DEACTIVATED_FOR_MISSING_MIC_PERMISSION);
            //the languages can be chosen without the service (they are stored; the service reads them when it starts)
            bindLanguageSelectors();
            return;
        }
        if (activity.isConversationStoppedByBack()) {
            //magi.420: Back stopped the conversation: coming back does not start listening by itself. The service is
            //not started; the microphones stay tappable (deactivatedClickListener) and the panel offers 再開.
            //The language chips are not bound: they talk to the service (null here).
            connectAsked = false;
            if (getArguments() != null) getArguments().remove("firstStart");
            deactivateInputs(DeactivableButton.DEACTIVATED);
            return;
        }
        connectAsked = true;
        if (getArguments() != null) {
            if (getArguments().getBoolean("firstStart", false)) {
                getArguments().remove("firstStart");
                mHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        connectToService();
                    }
                }, 300);
            } else {
                connectToService();
            }
        } else {
            connectToService();
        }
    }

    /** the two language chips open the language list (removed in onStop) */
    private void bindLanguageSelectors() {
        firstLanguageSelector.setOnClickListener(v -> showLanguageListDialog(Global.LanguageNumber.FIRST));
        secondLanguageSelector.setOnClickListener(v -> showLanguageListDialog(Global.LanguageNumber.SECOND));
    }

    /** a pick of the language the other side has swaps the two. The same path as two picks in the language sheet (the
     *  service is told each new language, which drops a listening row of the old pair; the pair is stored), but the
     *  pair is stored and its resources loaded once (Global.switchLanguages), not through an intermediate pair. */
    private void swapLanguages() {
        CustomLocale first = global.getFirstLanguage(true);
        CustomLocale second = global.getSecondLanguage(true);
        if (first == null || second == null || first.equals(second)) return;
        walkieTalkieServiceCommunicator.changeFirstLanguage(second);
        walkieTalkieServiceCommunicator.changeSecondLanguage(first);
        global.switchLanguages(null);
        showFirstLanguage(second);
        showSecondLanguage(first);
    }

    @Override
    protected void connectToService() {
        activity.connectToWalkieTalkieService(walkieTalkieServiceCallback, new ServiceCommunicatorListener() {
            @Override
            public void onServiceCommunicator(ServiceCommunicator serviceCommunicator) {
                walkieTalkieServiceCommunicator = (WalkieTalkieService.WalkieTalkieServiceCommunicator) serviceCommunicator;
                restoreAttributesFromService();
                // listener setting for the two language selectors
                bindLanguageSelectors();
                Log.d("restore_attributes", "language selector listeners");

                // the selected languages are already set from the service above (a second, commented-out copy was removed)
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                WalkieTalkieFragment.super.onFailureConnectingWithService(reasons, value);
            }
        });
    }

    @Override
    public void restoreAttributesFromService() {
        walkieTalkieServiceCommunicator.getAttributes(new VoiceTranslationService.AttributesListener() {
            @Override
            public void onSuccess(ArrayList<GuiMessage> messages, boolean isMicMute, boolean isAudioMute, boolean isTTSError, final boolean isEditTextOpen, boolean isBluetoothHeadsetConnected, boolean isMicAutomatic, boolean isMicActivated, long speakingUtteranceId, int listeningMic) {
                if (!isAdded() || getView() == null) return;   //magi.214: the answer came after the screen left
                // initialization with service values
                //container.setVisibility(View.VISIBLE);
                mAdapter = new MessagesAdapter(messages, global, speakingUtteranceId, new MessagesAdapter.Callback() {
                    @Override
                    public void onFirstItemAdded() {
                        descriptionContainer.setVisibility(View.GONE);
                        mRecyclerView.setVisibility(View.VISIBLE);
                    }

                    @Override
                    public void onRowLongPress(final GuiMessage message) {
                        showAlternatives(message);
                    }

                    @Override
                    public void onReviewAgain(final GuiMessage message) {
                        translateAgain(message);
                    }

                    @Override
                    public void onTTSButtonClick(final GuiMessage message, final boolean play) {
                        if(play){
                            final String textToSpeak = message.getMessage().getText();
                            final String utteranceId = String.valueOf(message.getMessageID());
                            //the language the text was written in (kept with the message); the current selection only for
                            //old messages without it: after changing languages an old translation was read with the new voice
                            CustomLocale contentLanguage = message.getContentLanguage();
                            String localeCode = contentLanguage != null ? contentLanguage.getCode()
                                    : message.isMine() ? global.getSecondLanguage(true).getCode() : global.getFirstLanguage(true).getCode();
                            walkieTalkieServiceCommunicator.speakText(textToSpeak, localeCode, utteranceId);
                        }else{
                            walkieTalkieServiceCommunicator.stopSpeakingText();
                        }
                    }
                });
                mRecyclerView.setAdapter(mAdapter);
                watchRows();
                Log.d("restore_attributes", "adapter");
                // restore microphone and sound status
                if(isMicAutomatic) {
                    WalkieTalkieFragment.this.isMicAutomatic = true;   //magi.210: the manual branch set it, this one did not
                    microphone.setMute(isMicMute, false);
                    leftMicrophone.setMute(true, false);
                    rightMicrophone.setMute(true, false);
                    if(isMicActivated) {
                        if (listeningMic == VoiceTranslationService.AUTO_LANGUAGE) {
                            microphone.onVoiceStarted(false);
                        } else {
                            microphone.onVoiceEnded(false);
                        }
                    }else{
                        microphone.onVoiceEnded(false);
                    }
                    leftMicrophone.onVoiceEnded(false);
                    rightMicrophone.onVoiceEnded(false);
                }else{
                    WalkieTalkieFragment.this.isMicAutomatic = false;
                    microphone.setMute(true, false);
                    leftMicrophone.setMute(false, false);
                    rightMicrophone.setMute(false, false);
                    if(isMicActivated) {
                        if (listeningMic == VoiceTranslationService.FIRST_LANGUAGE) {
                            leftMicrophone.onVoiceStarted(false);
                        } else {
                            leftMicrophone.onVoiceEnded(false);
                        }
                        if (listeningMic == VoiceTranslationService.SECOND_LANGUAGE) {
                            rightMicrophone.onVoiceStarted(false);
                        } else {
                            rightMicrophone.onVoiceEnded(false);
                        }
                    }else{
                        leftMicrophone.onVoiceEnded(false);
                        rightMicrophone.onVoiceEnded(false);
                    }
                    microphone.onVoiceEnded(false);
                }
                Log.d("restore_attributes", "mics");

                sound.setMute(isAudioMute);
                if(isTTSError){
                    sound.deactivate(DeactivableButton.DEACTIVATED_FOR_TTS_ERROR);
                }
                Log.d("restore_attributes", "sound");

                if(!Tools.hasPermissions(activity, Global.REQUIRED_PERMISSIONS_VOICE)){
                    deactivateInputs(DeactivableButton.DEACTIVATED_FOR_MISSING_MIC_PERMISSION);
                } else {
                    if (isMicActivated) {
                        if (!microphone.isMute()) {
                            if(GuiTools.isTalkBackActive(global)) {
                                // if talkBack is used we delay the inputs and mic activations to have the time to read the initial brief.
                                // Only in this mode, system animation of the mic recording interrupts the initial brief, so this is necessary.
                                // Plus a user wouldn't speak when he/she hears the initia brief, so this shouldn't be a problem.
                                mHandler.postDelayed(() -> activateInputs(true), ACCESSIBILITY_ACTIVATE_INPUTS_DELAY);
                            }else{
                                activateInputs(true);
                            }
                        } else {
                            activateInputs(false);
                        }
                    } else {
                        deactivateInputs(DeactivableButton.DEACTIVATED);
                    }
                }
            }
        });
    }


    /** a note that the rows shown will go; with the setting talkStage they stay in the history */
    private String keptNote(int note) {
        return nie.translator.rtranslator.tools.TalkHistory.keptNote(requireContext(), note);
    }

    /** ほかの言い方 for a finished row */
    private void showAlternatives(final GuiMessage message) {
        if (!isAdded() || message.getSourceLanguage() == null || message.getContentLanguage() == null) return;
        final String shown = message.getMessage().getText();
        nie.translator.rtranslator.tools.gui.AlternativesSheet.show(activity, global, message.getMessage().getTextToTranslate(),
                message.getSourceLanguage().getLanguage(), message.getContentLanguage().getLanguage(), shown,
                chosen -> { if (mAdapter != null) mAdapter.replaceText(message.getMessageID(), shown, chosen); });
    }

    /** 「訳し直す」 of a row to be checked */
    private void translateAgain(final GuiMessage message) {
        final nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator translator = global.getTranslator();
        final MessagesAdapter adapter = mAdapter;
        if (!isAdded() || translator == null || adapter == null) return;
        final long id = message.getMessageID();
        final String source = message.getMessage().getTextToTranslate(), shown = message.getMessage().getText();
        final String src = message.getSourceLanguage().getLanguage(), tgt = message.getContentLanguage().getLanguage();
        adapter.setReviewTry(id, nie.translator.rtranslator.tools.gui.ReviewBox.Try.RUNNING);
        Thread again = new Thread(() -> {   //the microphone goes on: speech stops this, not the other way round
            final String t = translator.translateAgain(source, src, tgt, shown, null);
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                adapter.setReviewTry(id, t == null ? nie.translator.rtranslator.tools.gui.ReviewBox.Try.BUSY
                        : t.isEmpty() ? nie.translator.rtranslator.tools.gui.ReviewBox.Try.FAILED : nie.translator.rtranslator.tools.gui.ReviewBox.Try.NONE);
                if (t != null && !t.isEmpty()) adapter.replaceText(id, shown, t);
            });
        }, "review_again");
        again.setDaemon(true);
        again.start();
    }

    // ===== setting talkStage: the sentence of now over the list, 対面 and the history =====

    @Nullable
    private TalkStage stage;   //null: the setting is off
    @Nullable
    private TalkFaceDialog face;
    @Nullable
    private TalkHistoryDialog history;
    private boolean stageRefreshPlanned = false;
    private final FlatPhone flatPhone = new FlatPhone();
    private boolean faceDue = false;   //laid down, and 対面 not opened for it yet

    private final TalkHost talkHost = new TalkHost() {
        @Override public java.util.List<GuiMessage> rows() { return mAdapter == null ? new ArrayList<>() : mAdapter.getMessages(); }
        @Override public nie.translator.rtranslator.tools.gui.ReviewBox.Try reviewTry(GuiMessage row) {
            return mAdapter == null ? nie.translator.rtranslator.tools.gui.ReviewBox.Try.NONE : mAdapter.getReviewTry(row.getMessageID());
        }
        @Override public void again(GuiMessage row) { translateAgain(row); }
        @Override public void alternatives(GuiMessage row) { showAlternatives(row); }
        @Override public void fullScreen(String text, @Nullable CustomLocale language) {
            if (isAdded()) MessagesAdapter.startFullScreenTextActivity(requireActivity(), text, language);
        }
        @Override public void openHistory() { showHistory(); }
        @Override public String status() {
            int busy = busyClock.state();
            boolean listening = microphone.isListening() || leftMicrophone.isListening() || rightMicrophone.isListening();
            int text = listening ? R.string.instant_row_listening
                    : busy == nie.translator.rtranslator.tools.BusyClock.RECOGNIZING ? R.string.status_recognizing
                    : busy == nie.translator.rtranslator.tools.BusyClock.TRANSLATING ? R.string.status_translating
                    : !isMicAutomatic ? R.string.talk_status_buttons
                    : microphone.isMute() ? R.string.talk_status_paused : R.string.talk_status_ready;
            return getString(text);
        }
        @Override public boolean languageButtons() { return !isMicAutomatic; }
        @Override public boolean micOpen(boolean first) { return (first ? leftMicrophone : rightMicrophone).isListening(); }
        @Override public void languageMic(boolean first) {
            pressLanguageMic(first ? leftMicrophone : rightMicrophone, first ? Global.LanguageNumber.FIRST : Global.LanguageNumber.SECOND);
        }
        @Override public CustomLocale language(boolean first) { return first ? global.getFirstLanguage(true) : global.getSecondLanguage(true); }
        @Override public boolean group() { return getArguments() != null && getArguments().getBoolean("group", false); }
    };

    private void createStage(View view) {
        android.view.ViewStub stub = view.findViewById(R.id.talkStageStub);
        if (stub == null || !nie.translator.rtranslator.tools.TalkHistory.on(view.getContext())) return;
        View root = stub.inflate();
        root.setVisibility(View.GONE);
        stage = new TalkStage(root, talkHost);
        stageRefreshPlanned = false;
        //the list goes on under it; a screen reader reads the sentence of now, not both
        mRecyclerView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
    }

    /** the list was made: what changes in it changes the screen over it */
    private void watchRows() {
        if (stage == null || mAdapter == null) return;
        mAdapter.registerAdapterDataObserver(new androidx.recyclerview.widget.RecyclerView.AdapterDataObserver() {
            @Override public void onChanged() { rowsChanged(); }
            @Override public void onItemRangeChanged(int start, int count) { rowsChanged(); }
            @Override public void onItemRangeInserted(int start, int count) { rowsChanged(); }
            @Override public void onItemRangeRemoved(int start, int count) { rowsChanged(); }
        });
        rowsChanged();
    }

    private void rowsChanged() {
        nie.translator.rtranslator.tools.TalkHistory.rowsChanged();   //another wording chosen, too
        refreshStage();
    }

    /** once for all that changes in one go */
    private void refreshStage() {
        View view = getView();
        if (stage == null || view == null || stageRefreshPlanned) return;
        stageRefreshPlanned = true;
        view.post(() -> {
            stageRefreshPlanned = false;
            if (!isAdded() || getView() == null || stage == null) return;
            stage.refresh();
            if (face != null) face.refresh();
            if (history != null) history.refresh();
            faceWhenFlat();
        });
    }

    private void showHistory() {
        if (stage == null || !isAdded() || activity.isFinishing() || history != null) return;
        final TalkHistoryDialog d = new TalkHistoryDialog(activity, global, talkHost);
        d.setOnDismissListener(x -> {
            if (history == d) history = null;
            if (stage != null) stage.historyChanged();
        });
        history = d;
        d.show();
    }

    /** @param byItself the phone was laid down between the two: it ends when the phone is picked up */
    private void showFace(boolean byItself) {
        if (stage == null || !isAdded() || activity.isFinishing() || face != null) return;
        final TalkFaceDialog d = new TalkFaceDialog(activity, talkHost, byItself, this::closeFace);
        d.setOnDismissListener(x -> { if (face == d) face = null; });
        face = d;
        d.show();
    }

    private void closeFace() {
        if (face != null) face.dismiss();
    }

    private final android.hardware.SensorEventListener flatListener = new android.hardware.SensorEventListener() {
        @Override public void onSensorChanged(android.hardware.SensorEvent e) {
            if (!flatPhone.feel(e.values[0], e.values[1], e.values[2], e.timestamp / 1_000_000L)) return;
            faceDue = flatPhone.isFlat();
            if (!faceDue && face != null && face.byItself) closeFace();
            faceWhenFlat();
        }
        @Override public void onAccuracyChanged(android.hardware.Sensor sensor, int accuracy) { }
    };

    /** opens 対面 once for each time the phone is laid down, when there is something to show; left by hand, it stays closed */
    private void faceWhenFlat() {
        if (!faceDue || !started || stage == null || !stage.isShown() || activity == null) return;
        if (face != null) { faceDue = false; return; }
        if (!activity.hasWindowFocus()) return;   //not over a sheet or the history
        faceDue = false;
        showFace(true);
    }

    private void watchFlat(boolean on) {
        if (stage == null || activity == null) return;
        android.hardware.SensorManager sensors = (android.hardware.SensorManager) activity.getSystemService(android.content.Context.SENSOR_SERVICE);
        if (sensors == null) return;
        sensors.unregisterListener(flatListener);
        boolean group = getArguments() != null && getArguments().getBoolean("group", false);   //対面 is for two
        android.hardware.Sensor s = on && !group ? sensors.getDefaultSensor(android.hardware.Sensor.TYPE_ACCELEROMETER) : null;
        if (s != null) sensors.registerListener(flatListener, s, 200_000);   //5 a second
    }

    /** what a tap of a screen reader does on a language microphone, and the button of the 対面 screen */
    private void pressLanguageMic(ButtonMic buttonMic, Global.LanguageNumber languageNumber) {
        if (buttonMic.getActivationStatus() == DeactivableButton.ACTIVATED && buttonMic.getState() == ButtonMic.STATE_NORMAL && walkieTalkieServiceCommunicator != null) {
            if(isMicAutomatic) {
                switchMicMode(false);
            }
            if(!buttonMic.isListening()){
                if(languageNumber == Global.LanguageNumber.FIRST) {
                    walkieTalkieServiceCommunicator.startRecognizingFirstLanguage();
                }else{
                    walkieTalkieServiceCommunicator.startRecognizingSecondLanguage();
                }
            }else{
                if(languageNumber == Global.LanguageNumber.FIRST) {
                    walkieTalkieServiceCommunicator.stopRecognizingFirstLanguage();
                }else{
                    walkieTalkieServiceCommunicator.stopRecognizingSecondLanguage();
                }
            }
        }
    }

    @Override
    public void onDestroyView() {
        closeFace();
        if (history != null) history.dismiss();
        stage = null;
        super.onDestroyView();
    }

    @Override
    public void startMicrophone(boolean changeAspect) {
        if (changeAspect) {
            microphone.setMute(false);
        }
        walkieTalkieServiceCommunicator.startMic();
    }

    @Override
    public void stopMicrophone(boolean changeAspect) {
        if (changeAspect) {
            microphone.setMute(true);
        }
        walkieTalkieServiceCommunicator.stopMic(changeAspect);
    }

    protected void startSound() {
        sound.setMute(false);
        walkieTalkieServiceCommunicator.startSound();
    }

    protected void stopSound() {
        sound.setMute(true);
        walkieTalkieServiceCommunicator.stopSound();
    }

    @Override
    protected void deactivateInputs(int cause) {
        microphone.deactivate(cause);
        leftMicrophone.deactivate(cause);
        rightMicrophone.deactivate(cause);
        if (cause == DeactivableButton.DEACTIVATED) {
            sound.deactivate(DeactivableButton.DEACTIVATED);
        } else {
            sound.activate(false);  // to activate the button sound which otherwise remains deactivated and when clicked it shows the message "wait for initialization"
        }
    }

    @Override
    protected void activateInputs(boolean start) {
        Log.d("mic", "activatedInputs");
        microphone.activate(start);
        leftMicrophone.activate(false);
        rightMicrophone.activate(false);
        sound.activate(false);
    }

    private void switchMicMode(boolean automatic){
        if(isMicAutomatic != automatic){
            //magi.210: the listening look of the mode left is cleared (it stayed on the button next to the mute look)
            microphone.onVoiceEnded(false);
            leftMicrophone.onVoiceEnded(false);
            rightMicrophone.onVoiceEnded(false);
            isMicAutomatic = automatic;
            if(!isMicAutomatic){  //we switched from automatic to manual
                microphone.setMute(true);
                leftMicrophone.setMute(false);
                rightMicrophone.setMute(false);
                walkieTalkieServiceCommunicator.startManualRecognition();
            }else{  //we switched from manual to automatic
                walkieTalkieServiceCommunicator.stopManualRecognition();
                microphone.setMute(false);
                leftMicrophone.setMute(true);
                rightMicrophone.setMute(true);
            }
        }
    }


    private void showLanguageListDialog(final Global.LanguageNumber languageNumber) {
        String title = "";
        switch (languageNumber) {
            case FIRST: {
                title = global.getResources().getString(R.string.dialog_select_first_language);
                break;
            }
            case SECOND: {
                title = global.getResources().getString(R.string.dialog_select_second_language);
                break;
            }
        }

        final ArrayList<CustomLocale> languages = global.getLanguages(Global.RTranslatorMode.WALKIE_TALKIE_MODE, true);
        CustomLocale selectedLanguage;
        if (languageNumber == Global.LanguageNumber.FIRST) {
            selectedLanguage = global.getFirstLanguage(false);
        } else {  //languageNumber == 2
            selectedLanguage = global.getSecondLanguage(false);
        }

        GuiTools.showLanguageListDialog(activity, title, languages, selectedLanguage, true, new GuiTools.OnLanguageClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id, CustomLocale item) {
                if (item != null && languages.contains(item)) {
                    if (item.equals(languageNumber == Global.LanguageNumber.FIRST ? global.getSecondLanguage(true) : global.getFirstLanguage(true))) {
                        swapLanguages();
                        return;
                    }
                    switch (languageNumber) {
                        case FIRST: {
                            setFirstLanguage(item);
                            break;
                        }
                        case SECOND: {
                            setSecondLanguage(item);
                            break;
                        }
                    }
                    activity.warnIfNepaliWithoutMadlad(item);
                }
            }
        });
    }

    @Override
    public void onStop() {
        super.onStop();
        started = false;
        watchFlat(false);
        connectAsked = false;
        if (powerSaveRegistered) {
            try { requireContext().unregisterReceiver(powerSaveReceiver); } catch (Exception ignored) { }
            powerSaveRegistered = false;
        }
        showBusy(nie.translator.rtranslator.voice_translation.VoiceTranslationService.BUSY_IDLE);   //magi.197: no pulse left running
        //a manual (M) recording still running when the screen goes away was never stopped: each segment ended at the
        //~29 s limit and the next one started, every 27.8 s for 30 minutes (device log magi.27). Only the button that
        //is listening is stopped (the service has one recorder: stopping another side would end this one too).
        //magi.324: the screen only turned off (power button, timeout): the recording goes on in the foreground service
        //(microphone type) and the results show when the screen comes back; only leaving the screen cancels it
        boolean screenOff = false;
        try {
            android.os.PowerManager pm = (android.os.PowerManager) requireContext().getSystemService(android.content.Context.POWER_SERVICE);
            screenOff = pm != null && !pm.isInteractive();
        } catch (Exception ignored) { }
        if (screenOff) Log.d("voice", "screen off: listening goes on");
        //another app is shown (the owner, 12-30: Japanese was no longer heard in the background, while the automatic
        //microphone went on for a minute): the button's recording goes on too. The service knows whether one of our own
        //screens, or the settings, came instead, and drops the recording then
        boolean hiding = activity != null && activity.isHiding();
        if (!screenOff && hiding && !isMicAutomatic && walkieTalkieServiceCommunicator != null) {
            walkieTalkieServiceCommunicator.cancelManualListening(true);
        } else if (!screenOff && !isMicAutomatic && walkieTalkieServiceCommunicator != null) {
            //dropped, not recognised: stopping like the button translated the half-said audio behind the next screen
            //magi.212: always asked (the service checks whether a manual recording runs): in conversation mode the
            //recording goes on between parts while no button shows it listening (device 12-09 04:26:36-04:28: the
            //settings screen open, rustling recognised and saved five times behind it)
            {
                walkieTalkieServiceCommunicator.cancelManualListening(false);
                //magi.210: the service's onVoiceEnded is dropped below (handler cleared): the look is reset here
                if (leftMicrophone != null) leftMicrophone.onVoiceEnded(false);
                if (rightMicrophone != null) rightMicrophone.onVoiceEnded(false);
                if (microphone != null) microphone.onVoiceEnded(false);
            }
        }
        mHandler.removeCallbacksAndMessages(null);
        firstLanguageSelector.setOnClickListener(null);
        secondLanguageSelector.setOnClickListener(null);
        activity.disconnectFromWalkieTalkieService(walkieTalkieServiceCommunicator);
    }

    private void setFirstLanguage(CustomLocale language) {
        // new language setting in the WalkieTalkieService
        walkieTalkieServiceCommunicator.changeFirstLanguage(language);
        // save firstLanguage selected
        global.setFirstLanguage(language, null);
        showFirstLanguage(language);
    }

    /** the first language on the screen: chip, microphone label, empty hint, screen-reader label */
    private void showFirstLanguage(CustomLocale language) {
        firstLanguageSelector.setText(nativeName(language));   //in its own language: the other person reads it too
        firstLanguageSelector.setContentDescription(getString(R.string.language_chip_description, language.getDisplayNameWithoutTTS()));
        if (emptyHintFirst != null) emptyHintFirst.setText(getString(R.string.empty_hint_side, language.getDisplayNameWithoutTTS(), hintMicName(language)));
        leftMicrophone.setLanguageLabel(language.getDisplayNameWithoutTTS());   // screen readers: which mic is which
    }

    private void setSecondLanguage(CustomLocale language) {
        // new language setting in the WalkieTalkieService
        walkieTalkieServiceCommunicator.changeSecondLanguage(language);
        // save secondLanguage selected
        global.setSecondLanguage(language, null);
        showSecondLanguage(language);
    }

    private void showSecondLanguage(CustomLocale language) {
        secondLanguageSelector.setText(nativeName(language));
        secondLanguageSelector.setContentDescription(getString(R.string.language_chip_description, language.getDisplayNameWithoutTTS()));
        if (emptyHintSecond != null) emptyHintSecond.setText(getString(R.string.empty_hint_side, language.getDisplayNameWithoutTTS(), hintMicName(language)));
        rightMicrophone.setLanguageLabel(language.getDisplayNameWithoutTTS());
    }

    /** felt in the hand, so that the eyes can stay on the other person: one kind when a microphone opens, another when it closes */
    private static void pulse(View mic, boolean opens) {
        mic.performHapticFeedback(opens ? android.view.HapticFeedbackConstants.CONTEXT_CLICK : android.view.HapticFeedbackConstants.CONFIRM);
    }

    private void setManualMicClickListenerForAccessibility(ButtonMic buttonMic, Global.LanguageNumber languageNumber){
        // Accessibility click listener for TalkBack users (overwrites the default touch listener when the user uses TalkBack)
        // That's because onTouchListener doesn't work with Talkback (only onClickListener does).
        ViewCompat.replaceAccessibilityAction(
                buttonMic,
                AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                null,
                new AccessibilityViewCommand() {
                    @Override
                    public boolean perform(@NonNull View view, @Nullable CommandArguments arguments) {
                        pressLanguageMic(buttonMic, languageNumber);
                        return true;
                    }
                }
        );
    }

    private void setManualMicDescriptionHandlerForAccessibility(ButtonMic buttonMic, Global.LanguageNumber languageNumber){
        // Intercepts TalkBack interaction with leftMicLanguage and changes the description based on the current selected language and mic status.
        ViewCompat.setAccessibilityDelegate(buttonMic, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                // Grab the current language name
                String language;
                if(languageNumber == Global.LanguageNumber.FIRST){
                    language = global.getFirstLanguage(true).getDisplayNameWithoutTTS();
                }else{
                    language = global.getSecondLanguage(true).getDisplayNameWithoutTTS();
                }

                // Grab whatever text is currently inside the EditText
                CharSequence description;
                if(buttonMic.isMute() || !buttonMic.isListening()){
                    description = getResources().getString(R.string.description_start_manual_recognition, language);
                }else{  //buttonMic is listening  (so also not mute)
                    description = getResources().getString(R.string.description_stop_manual_recognition, language);
                }

                // Tell TalkBack to read this specific description
                info.setText(description);
            }
        });
    }

    private void setAutoMicDescriptionHandlerForAccessibility(ButtonMic buttonMic){
        // Intercepts TalkBack interaction with the passed buttonMic and changes the description based on the current selected language and mic status.
        ViewCompat.setAccessibilityDelegate(buttonMic, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                // Grab whatever text is currently inside the EditText
                CharSequence description;
                if(buttonMic.isMute()){
                    description = getResources().getString(R.string.description_start_automatic_recognition);
                }else{
                    description = getResources().getString(R.string.description_stop_automatic_recognition);
                }

                // Tell TalkBack to read this specific description
                info.setText(description);
            }
        });
    }



    public class WalkieTalkieServiceCallback extends VoiceTranslationService.VoiceTranslationServiceCallback {
        @Override
        public void onTTSStarted(String utteranceId) {
            super.onTTSStarted(utteranceId);
            if(utteranceId != null && mAdapter != null) {   //magi.385: see onMessage
                long id = Long.parseLong(utteranceId);
                mAdapter.setPlayingMessageID(id);
            }
        }

        @Override
        public void onTTSDone(String utteranceId) {
            super.onTTSDone(utteranceId);
            if (utteranceId != null && mAdapter != null) {   //magi.385: see onMessage
                mAdapter.setPlayingMessageID(-1);
            }
        }

        @Override
        public void onVoiceStarted(int mode) {
            super.onVoiceStarted(mode);
            refreshStage();
            if(mode == VoiceTranslationService.AUTO_LANGUAGE && !microphone.isMute()) {
                microphone.onVoiceStarted(true);
                Log.d("onVoiceStart", "onVoiceStart center");
            }else if(mode == VoiceTranslationService.FIRST_LANGUAGE && !leftMicrophone.isMute()) {
                leftMicrophone.onVoiceStarted(true);
                Log.d("onVoiceStart", "onVoiceStart left");
            }else if(mode == VoiceTranslationService.SECOND_LANGUAGE && !rightMicrophone.isMute()) {
                rightMicrophone.onVoiceStarted(true);
                Log.d("onVoiceStart", "onVoiceStart right");
            }
        }

        @Override
        public void onVoiceEnded() {
            super.onVoiceEnded();
            refreshStage();
            microphone.onVoiceEnded(true);
            leftMicrophone.onVoiceEnded(true);
            rightMicrophone.onVoiceEnded(true);
        }

        @Override
        public void onVolumeLevel(float volumeLevel) {
            super.onVolumeLevel(volumeLevel);
            if(microphone.isListening()) {
                microphone.updateVolumeLevel(volumeLevel);
            }else if(leftMicrophone.isListening()){
                leftMicrophone.updateVolumeLevel(volumeLevel);
            }else if(rightMicrophone.isListening()){
                rightMicrophone.updateVolumeLevel(volumeLevel);
            }
        }

        @Override
        public void onMicActivated() {
            super.onMicActivated();
            //sent after every utterance: logged only when a button really turns on
            if (!microphone.isActivated() || !leftMicrophone.isActivated() || !rightMicrophone.isActivated()) Log.d("mic", "onMicActivated");
            if(!microphone.isActivated()) {
                microphone.activate(false);
            }
            if(!leftMicrophone.isActivated()) {
                leftMicrophone.activate(false);
            }
            if(!rightMicrophone.isActivated()) {
                rightMicrophone.activate(false);
            }
        }

        @Override
        public void onMicDeactivated() {
            super.onMicDeactivated();
            if (microphone.getState() == ButtonMic.STATE_NORMAL && microphone.isActivated()) {
                microphone.deactivate(DeactivableButton.DEACTIVATED);
            }
            if (leftMicrophone.getState() == ButtonMic.STATE_NORMAL && leftMicrophone.isActivated()) {
                leftMicrophone.deactivate(DeactivableButton.DEACTIVATED);
            }
            if (rightMicrophone.getState() == ButtonMic.STATE_NORMAL && rightMicrophone.isActivated()) {
                rightMicrophone.deactivate(DeactivableButton.DEACTIVATED);
            }
        }

        @Override
        public void onBusy(int state, int progress) {   //magi.197: the label under the centre mic says what the app is doing
            super.onBusy(state, progress);
            showBusy(state, progress);
            refreshStage();
        }

        @Override
        public void onMessageRemoved(long messageID) {   //magi.191: an early bubble with nothing to translate
            super.onMessageRemoved(messageID);
            if (mAdapter == null) return;   //magi.385: see onMessage
            if (mRecyclerView.getItemAnimator() != null) mRecyclerView.getItemAnimator().endAnimations();
            //magi.414: a listening row that was the only row (the first voice on a new screen, a noise) hid the
            //description; when it goes with nothing recognised the description comes back, or the screen stayed
            //blank. Only for a listening row: an early bubble taken away leaves the list as in magi.413
            int index = mAdapter.getMessageIndex(messageID);
            boolean listening = index != -1 && mAdapter.getMessage(index).getState() != GuiMessage.STATE_NORMAL;
            mAdapter.removeMessage(messageID);
            if (listening && mAdapter.getItemCount() == 0) {
                mRecyclerView.setVisibility(View.GONE);
                descriptionContainer.setVisibility(View.VISIBLE);
            }
        }

        /** magi.414: drafts not shown because the list was scrolling, logged with each final result (a count only) */
        private int draftsSkipped = 0;

        @Override
        public void onMessage(GuiMessage message) {
            super.onMessage(message);
            //magi.385 (desk check): the callbacks are registered when the service connects, the adapter is made when the
            //attributes come back (a message later). A result arriving between them on a new screen (opened again while
            //a translation finished) hit a null adapter and the app crashed; skipped, the attributes' list holds it
            if (mAdapter == null) return;
            if (message != null) {
                int messageIndex = mAdapter.getMessageIndex(message.getMessageID());
                if(messageIndex != -1) {
                    //desk check magi.191: an early bubble (negative ID) was just inserted, so its insert animation is usually
                    //running when the first draft arrives; skipped like other drafts, a single draft (proofreading, Nano)
                    //left "…" on screen until the final result. Its first fill is always applied
                    boolean earlyFill = message.getMessageID() < -1 && "\u2026".equals(String.valueOf(mAdapter.getMessage(messageIndex).getMessage().getText()));
                    //magi.414: a draft taken back ("…" again: its answer was rejected and another engine translates) is
                    //always applied, or the rejected text stayed readable for the whole fallback; and so is every change
                    //of a listening row (its text heard ahead, the recognised sentence taking the row over)
                    boolean draftReset = !message.isFinal() && "\u2026".equals(String.valueOf(message.getMessage().getText()));
                    boolean instant = message.getState() != GuiMessage.STATE_NORMAL
                            || mAdapter.getMessage(messageIndex).getState() != GuiMessage.STATE_NORMAL;
                    boolean listBusy = mRecyclerView.isAnimating() || mRecyclerView.getLayoutManager().isSmoothScrolling();
                    //magi.414: how often a draft is skipped (item animations are off, so only a smooth scroll does it)
                    if (listBusy && !message.isFinal() && !earlyFill && !draftReset && !instant) draftsSkipped++;
                    if(!listBusy || message.isFinal() || earlyFill || draftReset || instant) {
                        if(message.isFinal()){
                            if(mRecyclerView.getItemAnimator() != null) {
                                mRecyclerView.getItemAnimator().endAnimations();
                            }
                        }
                        if (message.isFinal() && draftsSkipped > 0) {
                            android.util.Log.i("display", "drafts skipped while the list scrolled: " + draftsSkipped);
                            draftsSkipped = 0;
                        }
                        mAdapter.setMessage(messageIndex, message);
                    }
                }else{
                    if(mRecyclerView.getItemAnimator() != null) {
                        mRecyclerView.getItemAnimator().endAnimations();
                    }
                    mAdapter.addMessage(message);
                    //we do an eventual automatic scroll (only if we are at the bottom of the recyclerview)
                    if(((LinearLayoutManager) mRecyclerView.getLayoutManager()).findLastVisibleItemPosition() == mAdapter.getItemCount()-2){
                        mRecyclerView.smoothScrollToPosition(mAdapter.getItemCount()-1);
                    }
                }
            }
        }

        @Override
        public void onError(int[] reasons, long value) {
            for (int aReason : reasons) {
                switch (aReason) {
                    case ErrorCodes.SAFETY_NET_EXCEPTION:
                    case ErrorCodes.MISSED_CONNECTION:
                        activity.showInternetLackDialog(R.string.error_internet_lack_services, null);
                        break;
                    case ErrorCodes.MISSING_GOOGLE_TTS:
                        sound.deactivate(DeactivableButton.DEACTIVATED_FOR_TTS_ERROR);
                        //activity.showMissingGoogleTTSDialog();
                        break;
                    case ErrorCodes.GOOGLE_TTS_ERROR:
                        sound.deactivate(DeactivableButton.DEACTIVATED_FOR_TTS_ERROR);
                        //activity.showGoogleTTSErrorDialog();
                        break;
                    /*case ErrorCodes.MISSING_MIC_PERMISSION: {
                        if(getContext() != null) {
                            requestPermissions(VoiceTranslationService.REQUIRED_PERMISSIONS, VoiceTranslationService.REQUEST_CODE_REQUIRED_PERMISSIONS);
                        }
                        break;
                    }*/
                    default: {
                        activity.onError(aReason, value);
                        break;
                    }
                }
            }
        }
    }

    // ---- magi.197: what the app is doing, under the centre mic (asked 12-08: the operator could not tell a freeze
    // from work). The label's own text (自動) comes back when idle; while busy it pulses, so it is visibly alive ----
    private TextView busyLabel;
    private CharSequence busyLabelIdleText;
    private android.animation.ObjectAnimator busyPulse;

    // magi.370: the seconds in the state, counted on the screen, and a stuck warning past BusyClock.STUCK_*_MS. A frozen
    // screen stops the pulse and the count; a stuck engine keeps them going while the seconds grow past the warning.
    // magi.379 (desk check): counted by tools.BusyClock from the last recognition or translation that ended (the service
    // sends them): from leaving idle (magi.371) a long talk whose parts kept coming out showed 「翻訳詰まり」 after 30 s
    private final nie.translator.rtranslator.tools.BusyClock busyClock = new nie.translator.rtranslator.tools.BusyClock();
    private int spinnerFrame = 0;
    /** magi.371: a turning circle while stuck (red), one frame every SPINNER_MS */
    private static final String[] SPINNER = {"◐", "◓", "◑", "◒"};
    private static final long SPINNER_MS = 250;
    private android.content.res.ColorStateList busyLabelColors;
    private final android.os.Handler busyTicker = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable busyTick = new Runnable() {
        @Override public void run() {
            if (busyLabel == null || busyClock.state() == nie.translator.rtranslator.tools.BusyClock.IDLE) return;
            boolean rec = busyClock.state() == nie.translator.rtranslator.tools.BusyClock.RECOGNIZING;
            long now = android.os.SystemClock.elapsedRealtime();
            long ms = busyClock.waitedMs(now);
            boolean stuck = busyClock.stuck(now);
            String s = busyLabel.getContext().getString(rec ? R.string.status_recognizing : R.string.status_translating) + " " + (ms / 1000) + "s";
            //magi.374: short, to fit the label: 「◐ 聞き取り遅延 35s」 / "◐ Transl. slow 35s". magi.415 (review): the label
            //has 124 dp for the text at 13sp and is rewritten every 250 ms (a text that scrolls would never show its
            //end, the seconds); measured at a desk with another font, the longest (3-digit seconds) is about 117. magi.379 (desk check): a string's leading space
            //is dropped when the app is built (aapt2 trims an unquoted string), so English read 「◐ MTstuck 35s」: quoted there
            if (stuck) {
                spinnerFrame = (spinnerFrame + 1) % SPINNER.length;
                s = SPINNER[spinnerFrame] + " " + busyLabel.getContext().getString(rec ? R.string.status_recognizing_short : R.string.status_translating_short)
                        + busyLabel.getContext().getString(R.string.status_stuck) + " " + (ms / 1000) + "s";
            }
            if (stage != null) stage.work(s, rec, stuck);
            if (stage != null && stage.isShown()) {   //said there; the label stays the name of the microphone
                quietLabel();
                busyTicker.postDelayed(this, stuck ? SPINNER_MS : 1000);
                return;
            }
            busyLabel.setText(s);
            //magi.415: the theme's error colour (0xFFE53935 was 3.87:1 on the chip; this is 5.99 light / 9.56 dark)
            if (stuck) busyLabel.setTextColor(GuiTools.getColor(busyLabel.getContext(), R.attr.colorError));
            else if (busyLabelColors != null) busyLabel.setTextColor(busyLabelColors);
            busyTicker.postDelayed(this, stuck ? SPINNER_MS : 1000);
        }
    };

    /** the label under the centre microphone says its name again */
    private void quietLabel() {
        if (busyPulse != null) busyPulse.cancel();
        busyPulse = null;
        busyLabel.setAlpha(1f);
        if (busyLabel.getBackground() != null) busyLabel.getBackground().setAlpha(255);
        if (busyLabelColors != null) busyLabel.setTextColor(busyLabelColors);
        if (busyLabelIdleText != null && !busyLabelIdleText.toString().contentEquals(busyLabel.getText())) busyLabel.setText(busyLabelIdleText);
    }

    private void showBusy(int state) {
        showBusy(state, nie.translator.rtranslator.voice_translation.VoiceTranslationService.BUSY_IDLE);
    }

    /** @param progress what ended meanwhile (VoiceTranslationService.BUSY_*: a recognition, a part's translation) */
    private void showBusy(int state, int progress) {
        if (busyLabel == null) return;
        if (busyLabelIdleText == null) busyLabelIdleText = busyLabel.getText();
        if (busyLabelColors == null) busyLabelColors = busyLabel.getTextColors();
        busyTicker.removeCallbacks(busyTick);
        busyClock.update(state, progress, android.os.SystemClock.elapsedRealtime());   //magi.379: BUSY_* are BusyClock's 0/1/2
        if (busyClock.state() == nie.translator.rtranslator.tools.BusyClock.IDLE) {
            quietLabel();
            if (stage != null) stage.work(null, false, false);
            return;
        }
        busyTick.run();
        if (stage != null && stage.isShown()) return;
        if (busyPulse == null) {
            //magi.415 (review): the chip behind the text pulses, not the text (a text at alpha 0.6 was under 4.5:1 for a
            //part of every cycle, red included). With the chip faded the text is on the dock's background, where its
            //contrast is higher than on the chip in both themes.
            android.graphics.drawable.Drawable chip = busyLabel.getBackground() == null ? null : busyLabel.getBackground().mutate();
            if (chip == null) return;
            busyPulse = android.animation.ObjectAnimator.ofInt(chip, "alpha", 255, 60);
            busyPulse.setDuration(600);
            busyPulse.setRepeatMode(android.animation.ValueAnimator.REVERSE);
            busyPulse.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            busyPulse.start();
        }
    }
}
