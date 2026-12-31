// Modified for MagiTranslator by the MagiTranslator contributors (2026); the changes are in the git history.
package nie.translator.rtranslator.voice_translation._text_translation;

import static android.content.Context.CLIPBOARD_SERVICE;

import android.animation.Animator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.LocaleSpan;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.appcompat.widget.Toolbar;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

import java.util.ArrayList;
import java.util.Locale;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.R;
import nie.translator.rtranslator.tools.ErrorCodes;
import nie.translator.rtranslator.tools.gui.messages.Message;
import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.TTS;
import nie.translator.rtranslator.tools.Tools;
import nie.translator.rtranslator.tools.gui.GuiTools;
import nie.translator.rtranslator.tools.gui.animations.CustomAnimator;
import nie.translator.rtranslator.tools.gui.messages.GuiMessage;
import nie.translator.rtranslator.voice_translation.FullScreenTextActivity;
import nie.translator.rtranslator.voice_translation.VoiceTranslationActivity;
import nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator;

public class TranslationFragment extends Fragment {
    public static final int DEFAULT_BEAM_SIZE = 1;
    public static final int MAX_BEAM_SIZE = 6;
    private VoiceTranslationActivity activity;
    private Global global;
    private Translator.TranslateListener translateListener;
    private TextWatcher inputTextListener;
    private TextWatcher outputTextListener;
    private TTS tts;
    private UtteranceProgressListener ttsListener;

    //TranslatorFragment's GUI
    private MaterialButton translateButton;
    private EditText inputText;
    private EditText outputText;
    private MaterialButton firstLanguageSelector;
    private MaterialButton secondLanguageSelector;
    private AppCompatImageButton invertLanguagesButton;
    private View lineSeparator;
    private AppCompatImageButton settingsButton;
    private FloatingActionButton copyInputButton;
    private FloatingActionButton copyOutputButton;
    private FloatingActionButton fullScreenOutputButton;
    private FloatingActionButton cancelTextButton;
    private FloatingActionButton ttsInputButton;
    private FloatingActionButton ttsOutputButton;
    private LinearLayout mainContainer;
    private ConstraintLayout inputContainer;
    private ConstraintLayout outputContainer;
    private TextView resultTypeText;
    private TextView synonymsText;
    private CustomAnimator animator = new CustomAnimator();
    private Animator colorAnimator = null;
    private int activatedColor = R.attr.colorPrimary;
    private int deactivatedColor = R.attr.colorDeactivated;
    private boolean isInputEmpty = true;
    private boolean isOutputEmpty = true;
    private boolean isOutputTypeVisible = false;
    private boolean isSynonymsTextVisible = false;
    private boolean isRestoringOutputText = false;
    /** set by the clear button until the next translation starts: results of the cleared request are not shown */
    private boolean outputCleared = false;
    //magi.441: the camera translation (PhotoReader)
    private final androidx.activity.result.ActivityResultLauncher<android.net.Uri> takePhoto =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.TakePicture(), this::onPhotoTaken);
    /** setting photoGuide: the app's own camera, which says how to hold the phone (PhotoGuideActivity) */
    private final androidx.activity.result.ActivityResultLauncher<android.content.Intent> guidedPhoto =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == PhotoGuideActivity.RESULT_PHONE_CAMERA) launchCamera(true);
                else onPhotoTaken(result.getResultCode() == android.app.Activity.RESULT_OK);
            });
    /** an app that declares the camera permission needs it for the phone's camera app too, else Android refuses to open that */
    private final androidx.activity.result.ActivityResultLauncher<String> askCamera =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) launchCamera(false);
                else if (getContext() != null) Toast.makeText(getContext(), R.string.camera_permission_needed, Toast.LENGTH_LONG).show();
            });
    /** magi.443: a saved picture instead of the camera (the system's photo picker: no permission) */
    private final androidx.activity.result.ActivityResultLauncher<androidx.activity.result.PickVisualMediaRequest> pickPicture =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(), this::onPicturePicked);
    /** a picture from a file (the system's file chooser: the Files app's folders, Drive and other document providers) */
    private final androidx.activity.result.ActivityResultLauncher<String[]> openPictureFile =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.OpenDocument(), this::onPicturePicked);
    /** counts the photos read: a result of an older number is not shown (cleared, or another photo since) */
    private int photoNumber = 0;
    private boolean photoReading = false;
    //magi.442: likely misreadings of the photo's text (PhotoFixSearch), offered under the input text
    /** the photo whose text is being translated; the search starts when its translation is there (Nano translates first) */
    @Nullable
    private PhotoReader.Photo photoToCheck = null;
    @Nullable
    private PhotoReader.Photo photoSearched = null;
    @Nullable
    private com.google.android.material.snackbar.Snackbar removedNote = null;
    @Nullable
    private PhotoFixSearch fixSearch = null;
    private java.util.List<PhotoFixSearch.Offer> fixOffers = new java.util.ArrayList<>();
    /** the text the search or its offers are about: once the field holds another one they are gone */
    private String fixText = "";
    private MaterialButton photoFixButton;
    //the translation drawn back onto the photo (PhotoOverlay, setting photoOverlay, on by default since magi.523)
    /** the photo whose text is in the field: its translation can go back onto it */
    @Nullable
    private PhotoReader.Photo photoShown = null;
    @Nullable
    private android.graphics.Bitmap overlay = null;
    /** where the lines of the translation go on the photo; none: no button */
    private java.util.List<PhotoOverlay.Placed> overlayPlaces = new ArrayList<>();
    /** counts the drawings: one for an older translation is not shown */
    private int overlayNumber = 0;
    /** printed lines that keep their words though they should have a translation: framed */
    private java.util.List<PhotoMarks.Row> overlayStays = new ArrayList<>();
    private MaterialButton photoOverlayButton;
    //setting recordCards: the record table of the photo as cards (PhotoCards), and the screen that shows them
    @Nullable
    private java.util.List<PhotoCards.Card> cards = null;
    @Nullable
    private PhotoCardsDialog cardsDialog = null;
    /** the photo whose cards have opened by themselves: once is enough */
    @Nullable
    private PhotoReader.Photo cardsOpened = null;
    private MaterialButton photoCardsButton;
    /** 代案: the button, and what it asks about: the shown translation, its source and the pair it was made in */
    private MaterialButton alternativesButton;
    /** 逆翻訳: the button, the line under the translation, and the translation that line is about ("": none) */
    private MaterialButton backTranslateButton;
    private android.widget.TextView backTranslationText;
    private String backShown = "";
    /** counts the back translations: the result of an older one is not shown */
    private volatile int backNumber = 0;
    /** one is running / it waits among the ordinary translations */
    private boolean backRunning = false, backQueued = false;
    private MaterialButton pasteButton;
    private String altShown = "", altSource = "", altFrom = "", altTo = "";
    private static final int synonymsTopMargin = 4;

    //animations
    @Nullable
    private Animator animationInput;
    @Nullable
    private Animator animationOutput;
    @Nullable
    private Animator animationResultType;
    @Nullable
    private Animator animationSynonyms;


    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        // Inflate the layout for this fragment
        return inflater.inflate(R.layout.fragment_translation, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        firstLanguageSelector = view.findViewById(R.id.first_lang_selector);
        secondLanguageSelector = view.findViewById(R.id.second_lang_selector);
        invertLanguagesButton = view.findViewById(R.id.invertLanguages);
        translateButton = view.findViewById(R.id.buttonTranslate);
        inputText = view.findViewById(R.id.multiAutoCompleteTextView);
        outputText = view.findViewById(R.id.multiAutoCompleteTextView2);
        //magi.417: the setting 文字の大きさ applies here too (the layout's 18sp and 22sp are the sizes at "標準").
        //A change of the setting re-creates the activity (GeneralActivity), so the size is read once.
        float textScale = nie.translator.rtranslator.tools.gui.AppFontScale.of(view.getContext());
        if (inputText != null) inputText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18f * textScale);
        if (outputText != null) outputText.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 22f * textScale);
        lineSeparator = view.findViewById(R.id.lineSeparator);
        settingsButton = view.findViewById(R.id.settingsButton);
        View historyButton = view.findViewById(R.id.historyButton);
        if (historyButton != null) historyButton.setOnClickListener(v -> showHistory());
        view.findViewById(R.id.cameraButton).setOnClickListener(v -> showCameraChoice());
        photoFixButton = view.findViewById(R.id.photoFixButton);
        photoOverlayButton = view.findViewById(R.id.photoOverlayButton);
        photoOverlayButton.setOnClickListener(v -> { if (cardsOn()) openCards(true); else openOverlay(); });
        photoCardsButton = view.findViewById(R.id.photoCardsButton);
        photoCardsButton.setOnClickListener(v -> openCards(false));
        photoFixButton.setOnClickListener(v -> showPhotoFixes());
        alternativesButton = view.findViewById(R.id.alternativesButton);
        alternativesButton.setOnClickListener(v -> showAlternatives());
        backTranslateButton = view.findViewById(R.id.backTranslateButton);
        backTranslateButton.setOnClickListener(v -> translateBack());
        backTranslationText = view.findViewById(R.id.backTranslationText);
        pasteButton = view.findViewById(R.id.pasteButton);
        pasteButton.setOnClickListener(v -> pasteText());
        copyInputButton = view.findViewById(R.id.copyButtonInput);
        copyOutputButton = view.findViewById(R.id.copyButtonOutput);
        fullScreenOutputButton = view.findViewById(R.id.fullscreenButtonOutput);
        cancelTextButton = view.findViewById(R.id.cancelButtonInput);
        ttsInputButton = view.findViewById(R.id.tts_button);
        ttsOutputButton = view.findViewById(R.id.ttsButtonOutput);
        mainContainer = view.findViewById(R.id.mainContainer);
        inputContainer = view.findViewById(R.id.inputContainer);
        outputContainer = view.findViewById(R.id.outputContainer);
        resultTypeText = view.findViewById(R.id.resultTypeText);
        synonymsText = view.findViewById(R.id.synonymsText);
        //we set the initial tag for the tts buttons
        ttsInputButton.setTag(R.drawable.sound_icon);
        ttsOutputButton.setTag(R.drawable.sound_icon);
    }

    @SuppressWarnings("deprecation")  // kept: moving these bodies to onViewCreated reorders base/subclass initialisation
    public void onActivityCreated(@Nullable Bundle savedInstanceState) {
        super.onActivityCreated(savedInstanceState);
        activity = (VoiceTranslationActivity) requireActivity();
        global = (Global) activity.getApplication();
        Toolbar toolbar = activity.findViewById(R.id.toolbarTranslator);
        activity.setSupportActionBar(toolbar);
        //inputText.setImeOptions(EditorInfo.IME_ACTION_GO);
        //inputText.setRawInputType(InputType.TYPE_CLASS_TEXT);

        // setting of the selected languages
        setDisplayedFirstLanguage(global.getFirstTextLanguage(true));
        setDisplayedSecondLanguage(global.getSecondTextLanguage(true));

        //magi.417: this screen is one of the app's two places, not the hub: its four mode buttons are gone. The
        //conversation is reached by the place switch at the top (or Back); the mode is chosen on the conversation.
        nie.translator.rtranslator.tools.gui.PlaceSwitch.bind(getView(), activity, true, null);
        translateListener = new Translator.TranslateListener() {
            @Override
            public void onTranslatedText(String textToTranslate, String translatedText, String[] synonyms, long resultID, boolean isFinal, ResultType resultType, CustomLocale inputLanguage, CustomLocale outputLanguage) {
                if (outputCleared) return;   //a partial or final result of the request the user cleared
                if (!isAdded()) return;   //magi.214: posted before onStop removed this listener, run after (getString threw)
                outputText.setText(isFinal ? withReviewMark(translatedText) : translatedText);
                if (isFinal) rememberTranslation(textToTranslate, translatedText);
                if (isFinal && isPhotoText() && inputLanguage != null && outputLanguage != null)
                    nie.translator.rtranslator.tools.TalkHistory.photo(activity, inputLanguage.getCode(), outputLanguage.getCode(), textToTranslate, translatedText);
                if (isFinal) offerAlternatives(textToTranslate, translatedText, inputLanguage, outputLanguage);
                if(isFinal){
                    //eventually we show result type text
                    if(resultType != ResultType.NORMAL){
                        isOutputTypeVisible = true;
                        if(animationResultType != null) {
                            animationResultType.cancel();
                        }
                        if(resultType == ResultType.DICTIONARY){
                            resultTypeText.setText(getString(R.string.dictionary));
                        }
                        animationResultType = animator.animateViewAppearance(activity, resultTypeText, new CustomAnimator.Listener() {
                            @Override
                            public void onAnimationEnd() {
                                super.onAnimationEnd();
                                animationResultType = null;
                            }
                        });
                    }
                    //eventually we show the synonyms of the translated word
                    if(synonyms != null && synonyms.length > 0){
                        isSynonymsTextVisible = true;
                        if(animationSynonyms != null) {
                            animationSynonyms.cancel();
                        }
                        StringBuilder t = new StringBuilder(synonyms[0]);
                        for(int i=1; i<synonyms.length; i++){
                            t.append(", ").append(synonyms[i]);
                        }
                        synonymsText.setText(t.toString());
                        animationSynonyms = animator.animateSynonymsTextEnlargement(activity, synonymsText, synonymsTopMargin, new CustomAnimator.Listener() {
                            @Override
                            public void onAnimationEnd() {
                                super.onAnimationEnd();
                                animationSynonyms = null;
                            }
                        });
                    }
                    activateTranslationButton();
                    checkPhotoText();
                    offerOverlay(textToTranslate);
                }
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                if (!isAdded()) return;   //magi.214
                activateTranslationButton();
                if (outputCleared) return;   //the failure of the request the user cleared
                checkPhotoText();
                if (reasons != null && activity != null) {
                    for (int aReason : reasons) {
                        if (aReason == ErrorCodes.ERROR_MISSING_MADLAD) {
                            activity.showMissingMadladDialog();
                            break;
                        }
                        if (aReason == ErrorCodes.ERROR_OUT_OF_MEMORY) {
                            Toast.makeText(activity, R.string.error_translation_out_of_memory, Toast.LENGTH_LONG).show();
                            break;
                        }
                    }
                }
            }
        };
        translateButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                String text = inputText.getText().toString();
                //while translating the button is a stop button: the running text translation is cancelled
                //magi.386 (desk check): the text screen's own translations (isTranslating counted the walkie-talkie's too)
                if(!translateButton.isActivated() && global.getTranslator().isTextTranslating()) {
                    global.getTranslator().cancelTranslations(Global.RTranslatorMode.TEXT_TRANSLATION_MODE);
                    activateTranslationButton();
                    checkPhotoText();
                    return;
                }
                //an empty field does nothing (it used to fill in and translate a fixed English test sentence)
                if(!text.trim().isEmpty()) {
                    if (!isPhotoText()) dropPhoto();   //the text of the photo again, perhaps corrected by hand: its translation goes back onto it
                    startTranslation(text);
                }
            }
        });
        settingsButton.setOnClickListener(v -> activity.openSettings());   //magi.417: the one gear (the second one and the back arrow are gone)
        copyInputButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = inputText.getText().toString();
                if(!text.isEmpty()){
                    ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(CLIPBOARD_SERVICE);
                    ClipData clip = ClipData.newPlainText("text", text);
                    clipboard.setPrimaryClip(clip);
                }
            }
        });
        copyOutputButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String text = plainOutputText();
                if(!text.isEmpty()){
                    ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(CLIPBOARD_SERVICE);
                    ClipData clip = ClipData.newPlainText("text", text);
                    clipboard.setPrimaryClip(clip);
                }
            }
        });
        cancelTextButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clearTexts();
            }
        });
        fullScreenOutputButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startFullScreenTextActivity(plainOutputText(), global.getSecondTextLanguage(true));
            }
        });
        // accessibility initialization
        setTextLanguageInfoForAccessibility(inputText, Global.LanguageNumber.FIRST);
        setTextLanguageInfoForAccessibility(outputText, Global.LanguageNumber.SECOND);
        setTextLanguageInfoForAccessibility(synonymsText, Global.LanguageNumber.SECOND);
    }

    public void onStart() {
        super.onStart();
        if (global.getTranslator() == null) return;   //magi.214: models not loaded (the activity goes to the loading screen)
        GuiMessage lastInputText = global.getTranslator().getLastInputText();
        GuiMessage lastOutputText = global.getTranslator().getLastOutputText();

        //we hide the keyboard
        if(getView() != null) {
            InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
            imm.hideSoftInputFromWindow(getView().getWindowToken(), 0);
        }

        inputTextListener = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                before = s.toString();
            }

            private boolean replacedAll = false;
            private String before = "";

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                replacedAll = start == 0 && before > 0 && before == this.before.length();
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (!fixText.contentEquals(s)) dropPhotoFixes();   //magi.442
                if(global.getTranslator() != null){
                    //magi.441: the photo's text was emptied or replaced as a whole, not corrected
                    if (s.length() == 0 || (replacedAll && !before.contentEquals(s))) global.getTranslator().setInputFromPhoto(false);
                    CustomLocale language = global.getFirstTextLanguage(true);
                    global.getTranslator().setLastInputText(new GuiMessage(new Message(global, s.toString()), language, language, true, true));
                }
                if(isInputEmpty != s.toString().isEmpty()){  //the input editText transitioned from empty to not empty or vice versa
                    isInputEmpty = s.toString().isEmpty();
                    if(animationInput != null) {
                        animationInput.cancel();
                    }
                    if(!s.toString().isEmpty()) {
                        animationInput = animator.animateInputAppearance(activity, ttsInputButton, copyInputButton, cancelTextButton, new CustomAnimator.Listener() {
                            @Override
                            public void onAnimationEnd() {
                                super.onAnimationEnd();
                                animationInput = null;
                            }
                        });
                    }else{
                        animationInput = animator.animateInputDisappearance(activity, ttsInputButton, copyInputButton, cancelTextButton, new CustomAnimator.Listener() {
                            @Override
                            public void onAnimationEnd() {
                                super.onAnimationEnd();
                                animationInput = null;
                            }
                        });
                    }
                }
            }
        };
        inputText.addTextChangedListener(inputTextListener);
        inputText.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                //we start the compress animations
                /*if (!isKeyboardShowing) {
                    isKeyboardShowing = true;
                    onKeyboardVisibilityChanged(true);
                }*/
            }
        });

        outputTextListener = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {

            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {

            }

            @Override
            public void afterTextChanged(Editable s) {
                if(!isRestoringOutputText) {
                    //we eventually make the result type disappear
                    if (isOutputTypeVisible) {
                        isOutputTypeVisible = false;
                        if (animationResultType != null) {
                            animationResultType.cancel();
                        }
                        animationResultType = animator.animateViewDisappearance(activity, resultTypeText, new CustomAnimator.Listener() {
                            @Override
                            public void onAnimationEnd() {
                                super.onAnimationEnd();
                                animationResultType = null;
                            }
                        });
                    }
                    //we eventually make the synonyms of the result disappear
                    if (isSynonymsTextVisible) {
                        isSynonymsTextVisible = false;
                        if (animationSynonyms != null) {
                            animationSynonyms.cancel();
                        }
                        animationSynonyms = animator.animateSynonymsTextReduction(activity, synonymsText, synonymsTopMargin, new CustomAnimator.Listener() {
                            @Override
                            public void onAnimationEnd() {
                                super.onAnimationEnd();
                                animationSynonyms = null;
                            }
                        });
                    }
                }
                if (!backShown.isEmpty() && !backShown.equals(plainOutputText())) dropBackTranslation();
                if (!altShown.isEmpty() && !altShown.equals(plainOutputText())) dropAlternatives();   //another translation, or none
                //if the output text is empty we make it disappear, if it is not we eventually make it appear
                if(isOutputEmpty != s.toString().isEmpty()){  //the output editText transitioned from empty to not empty or vice versa
                    isOutputEmpty = s.toString().isEmpty();
                    if(animationOutput != null) {
                        animationOutput.cancel();
                    }
                    if(!s.toString().isEmpty()) {
                        animationOutput = animator.animateOutputAppearance(activity, outputContainer, lineSeparator, new CustomAnimator.Listener() {
                            @Override
                            public void onAnimationEnd() {
                                super.onAnimationEnd();
                                animationOutput = null;
                            }
                        });
                    }else{
                        animationOutput = animator.animateOutputDisappearance(activity, outputContainer, lineSeparator, new CustomAnimator.Listener() {
                            @Override
                            public void onAnimationEnd() {
                                super.onAnimationEnd();
                                animationOutput = null;
                            }
                        });
                    }
                }
                isRestoringOutputText = false;
            }
        };
        outputText.addTextChangedListener(outputTextListener);

        mainContainer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (outputContainer.getVisibility() != View.VISIBLE) {
                    focusAndShowKeyboard(inputText);
                }
            }
        });

        inputContainer.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                focusAndShowKeyboard(inputText);
            }
        });

        //we restore the last input and output text
        if(lastInputText != null){
            inputText.setText(lastInputText.getMessage().getText());
        }
        if(lastOutputText != null){
            isRestoringOutputText = true;
            //same rendering as a fresh final result: a translation marked for review keeps its "要確認" line
            outputText.setText(withReviewMark(lastOutputText.getMessage().getText()));
        }
        //we attach the translate listener
        global.getTranslator().addCallback(translateListener);
        //we attach the click listener for the language selectors
        firstLanguageSelector.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showLanguageListDialog(Global.LanguageNumber.FIRST);
            }
        });
        secondLanguageSelector.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showLanguageListDialog(Global.LanguageNumber.SECOND);
            }
        });
        invertLanguagesButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                animator.animateSwitchLanguages(activity, firstLanguageSelector, secondLanguageSelector, invertLanguagesButton, new CustomAnimator.Listener() {
                    @Override
                    public void onAnimationEnd() {
                        super.onAnimationEnd();
                        switchLanguages();
                    }
                });
            }
        });
        //we restore the translation button state based on the translation status
        //magi.386 (desk check): only a text translation makes it the stop button. Counting the voice translations, a screen
        //opened from the walkie-talkie while its last sentence was translated showed 「停止」 with nothing of its own to
        //wait for: no result came to turn it back, and a tap with an empty field did nothing
        if(global.getTranslator().isTextTranslating()){
            deactivateTranslationButton();
        }else{
            activateTranslationButton();
            checkPhotoText();   //the photo's translation ended while the screen was left
        }
        //magi.417: the header no longer collapses when the keyboard opens (the layout listener that measured the
        //keyboard, the smaller mode buttons, the second gear and the back arrow went with the mode buttons)

        // tts initialization
        ttsListener = new UtteranceProgressListener() {
            @Override
            public void onStart(String s) {
            }

            @Override
            public void onDone(String s) {
                resetTtsButtons();
            }

            //magi.211: TextToSpeech calls these on its own thread (the views were changed there), and an error left
            //the stop icon on the button
            private void resetTtsButtons() {
                android.app.Activity a = getActivity();
                if (a == null) return;
                a.runOnUiThread(() -> {
                    if (!isAdded() || ttsInputButton == null || ttsOutputButton == null) return;
                    if (Integer.valueOf(R.drawable.stop_icon).equals(ttsInputButton.getTag())) {
                        ttsInputButton.setImageResource(R.drawable.sound_icon);
                        ttsInputButton.setTag(R.drawable.sound_icon);
                    }
                    if (Integer.valueOf(R.drawable.stop_icon).equals(ttsOutputButton.getTag())) {
                        ttsOutputButton.setImageResource(R.drawable.sound_icon);
                        ttsOutputButton.setTag(R.drawable.sound_icon);
                    }
                });
            }

            @SuppressWarnings("deprecation")  // abstract in UtteranceProgressListener: must be overridden
            @Override
            public void onError(String s) {
                resetTtsButtons();
            }
        };
        initializeTTS();

        ttsInputButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if(((int) ttsInputButton.getTag()) == R.drawable.stop_icon){
                    if (tts != null) tts.stop();   //magi.212: null after a failed TTS start or after onStop
                    ttsListener.onDone("");  //we call this to make eventual visual updates to the tts buttons (stop() doesn't call onDone automatically)
                }else {
                    CustomLocale firstLanguage = global.getFirstTextLanguage(true);
                    global.getTTSLanguages(true, new Global.GetLocalesListListener() {
                        @Override
                        public void onSuccess(ArrayList<CustomLocale> ttsLanguages) {
                            if (CustomLocale.containsLanguage(ttsLanguages, firstLanguage)) { // check if the language can be speak
                                if (tts != null) tts.stop();
                                ttsListener.onDone("");  //we call this to make eventual visual updates to the tts buttons (stop() doesn't call onDone automatically)
                                speak(inputText.getText().toString(), firstLanguage);
                                ttsInputButton.setImageResource(R.drawable.stop_icon);
                                ttsInputButton.setTag(R.drawable.stop_icon);
                            }
                        }

                        @Override
                        public void onFailure(int[] reasons, long value) {
                            //we do nothing
                        }
                    });
                }
            }
        });

        ttsOutputButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if(((int) ttsOutputButton.getTag()) == R.drawable.stop_icon){
                    if (tts != null) tts.stop();
                    ttsListener.onDone("");  //we call this to make eventual visual updates to the tts buttons (stop() doesn't call onDone automatically)
                }else {
                    CustomLocale secondLanguage = global.getSecondTextLanguage(true);
                    global.getTTSLanguages(true, new Global.GetLocalesListListener() {
                        @Override
                        public void onSuccess(ArrayList<CustomLocale> ttsLanguages) {
                            if (CustomLocale.containsLanguage(ttsLanguages, secondLanguage)) { // check if the language can be speak
                                if (tts != null) tts.stop();
                                ttsListener.onDone("");  //we call this to make eventual visual updates to the tts buttons (stop() doesn't call onDone automatically)
                                speak(plainOutputText(), secondLanguage);
                                ttsOutputButton.setImageResource(R.drawable.stop_icon);
                                ttsOutputButton.setTag(R.drawable.stop_icon);
                            }
                        }

                        @Override
                        public void onFailure(int[] reasons, long value) {
                            //we do nothing
                        }
                    });
                }
            }
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        //magi.441: a photo whose result did not reach this screen: Android ended the app behind the camera, or the screen
        //was made again (rotation) after the photo was taken. A picture shared from another app asks the pair first
        if (!askSharedPair()) readPhoto();
    }

    /** Translates the text of the input field; its result comes to translateListener. */
    private void startTranslation(String text) {
        dropBackTranslation();
        dropOverlay();   //drawn again when this translation has ended
        if (fixSearch != null) {   //magi.442: Gemini Nano translates first; the search starts again after it
            fixSearch.cancel();
            fixSearch = null;
            photoToCheck = photoSearched;
            photoSearched = null;
            photoFixButton.setVisibility(View.GONE);
        }
        CustomLocale firstLanguage = global.getFirstTextLanguage(true);
        CustomLocale secondLanguage = global.getSecondTextLanguage(true);
        //we deactivate translate button
        deactivateTranslationButton();   //it becomes the stop button until the result arrives
        outputCleared = false;   //this request's results are shown
        //a new request supersedes any text translation still queued or running (its result is never shown)
        global.getTranslator().cancelTranslations(Global.RTranslatorMode.TEXT_TRANSLATION_MODE);
        //we start the translation
        if (global.getTranslator().isInputFromPhoto() && "ja".equals(firstLanguage.getLanguage())) {
            global.getTranslator().translateLines(text, firstLanguage, secondLanguage, global.getBeamSize());
            return;
        }
        //a Nepali text of several sentences goes by sentence (as one piece the model turned some round)
        java.util.List<TextParts.Part> parts = "ne".equals(firstLanguage.getLanguage()) ? TextParts.nepali(text) : new java.util.ArrayList<>();
        if (TextParts.several(parts)) {
            global.getTranslator().translateParts(text, parts, firstLanguage, secondLanguage, global.getBeamSize());
        } else {
            global.getTranslator().translate(text, firstLanguage, secondLanguage, global.getBeamSize(), true, Global.RTranslatorMode.TEXT_TRANSLATION_MODE);
        }
    }

    // ===== magi.441: camera translation, Japanese -> Nepali and Japanese -> Vietnamese =====

    /** where the picture comes from (showCameraChoice) */
    private static final int FROM_CAMERA = 0, FROM_SAVED = 1, FROM_FILE = 2, FROM_PASTE = 3;

    /**
     * The two camera translations, each from the camera, the saved pictures, a file and (when one is copied) a copied
     * picture; a tap on one sets the language pair and takes the picture from there.
     */
    private void showCameraChoice() {
        if (activity == null || !isAdded()) return;
        final String[] targets = {"ne", "vi"};
        final android.net.Uri copied = copiedPicture();
        final int[] sources = copied != null ? new int[]{FROM_CAMERA, FROM_SAVED, FROM_FILE, FROM_PASTE} : new int[]{FROM_CAMERA, FROM_SAVED, FROM_FILE};
        int[] hintOf = {R.string.camera_from_camera, R.string.camera_from_saved, R.string.camera_from_file, R.string.camera_from_paste};
        CharSequence[] titles = new CharSequence[sources.length * 2], hints = new CharSequence[sources.length * 2];
        for (int i = 0; i < titles.length; i++) {
            titles[i] = getString(i % 2 == 0 ? R.string.camera_ja_ne : R.string.camera_ja_vi);
            hints[i] = getString(hintOf[sources[i / 2]]);
        }
        nie.translator.rtranslator.tools.gui.Sheets.choices(activity, getString(R.string.camera_translate), getString(R.string.camera_translate_note),
                titles, hints, null, -1, true,
                index -> openCamera(targets[index % 2], sources[index / 2], copied));
    }

    /** the picture on the clipboard (one copied in another app), or null; read only when the user opens the choice */
    @Nullable
    private android.net.Uri copiedPicture() {
        if (activity == null) return null;
        try {
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(CLIPBOARD_SERVICE);
            if (clipboard == null || !clipboard.hasPrimaryClip()) return null;
            android.content.ClipDescription d = clipboard.getPrimaryClipDescription();
            if (d == null || !d.hasMimeType("image/*")) return null;
            android.content.ClipData clip = clipboard.getPrimaryClip();
            return clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).getUri();
        } catch (RuntimeException e) {   //a clip of another app that can no longer be read
            Log.w("photo", "copied picture not read: " + e.getClass().getSimpleName());
            return null;
        }
    }

    /** Sets the language pair and takes the picture from the camera, the picker, a file or the clipboard. */
    private void openCamera(String target, int source, @Nullable android.net.Uri copied) {
        if (!isAdded()) return;
        setPhotoPair(target);
        dropPhoto();
        try {
            switch (source) {
                case FROM_SAVED:
                    pickPicture.launch(new androidx.activity.result.PickVisualMediaRequest.Builder()
                            .setMediaType(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build());
                    break;
                case FROM_FILE:
                    openPictureFile.launch(new String[]{"image/*", "text/plain"});
                    break;
                case FROM_PASTE:
                    onPicturePicked(copied);
                    break;
                default:
                    launchCamera(false);
            }
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            Log.w("photo", "picture source not opened: " + e.getClass().getSimpleName());
            PhotoReader.discard(activity);
            Toast.makeText(activity, R.string.camera_picker_not_available, Toast.LENGTH_LONG).show();
        }
    }

    /** The app's own camera with setting photoGuide, else (or with {@code phone}) the phone's camera app. */
    private void launchCamera(boolean phone) {
        Context c = getContext();
        if (c == null) return;
        if (androidx.core.content.ContextCompat.checkSelfPermission(c, android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            askCamera.launch(android.Manifest.permission.CAMERA);
            return;
        }
        try {
            android.net.Uri photo = PhotoReader.expect(c);
            if (!phone && androidx.preference.PreferenceManager.getDefaultSharedPreferences(c).getBoolean(PhotoGuide.KEY, false))
                guidedPhoto.launch(new android.content.Intent(c, PhotoGuideActivity.class));
            else takePhoto.launch(photo);
        } catch (android.content.ActivityNotFoundException | SecurityException e) {
            Log.w("photo", "camera not opened: " + e.getClass().getSimpleName());
            PhotoReader.discard(c);
            Toast.makeText(c, R.string.camera_not_available, Toast.LENGTH_LONG).show();
        }
    }

    /** Japanese -> target as the text screen's pair */
    private void setPhotoPair(String target) {
        CustomLocale japanese = CustomLocale.getInstance("ja"), second = CustomLocale.getInstance(target);
        if (!japanese.equalsLanguage(global.getFirstTextLanguage(true))) setFirstLanguage(japanese);
        if (!second.equalsLanguage(global.getSecondTextLanguage(true))) setSecondLanguage(second);
    }

    /**
     * A picture shared from another app waits (PhotoShareActivity): the pair is asked first, then it is read. Closing
     * the choice without a pick drops the picture.
     * @return whether the choice was shown (the picture is not read before it)
     */
    private boolean askSharedPair() {
        if (activity == null || !PhotoReader.asksPair(activity) || !PhotoReader.isWaiting(activity)) return false;
        PhotoReader.askPair(activity, false);
        final String[] targets = {"ne", "vi"};
        final boolean[] picked = {false};
        com.google.android.material.bottomsheet.BottomSheetDialog sheet = nie.translator.rtranslator.tools.gui.Sheets.choices(activity,
                getString(R.string.camera_translate), getString(R.string.camera_shared_note),
                new CharSequence[]{getString(R.string.camera_ja_ne), getString(R.string.camera_ja_vi)}, null, null, -1, true,
                index -> {
                    picked[0] = true;
                    if (!isAdded()) return;
                    setPhotoPair(targets[index]);
                    readPhoto();
                });
        if (sheet == null) return false;
        sheet.setOnDismissListener(d -> { if (!picked[0] && activity != null) PhotoReader.discard(activity); });
        return true;
    }

    private void onPicturePicked(@Nullable android.net.Uri picture) {
        Context c = getContext();
        if (picture == null || c == null) return;
        String type = c.getContentResolver().getType(picture);
        if (type != null && type.startsWith("text/")) {
            openTextFile(picture);
            return;
        }
        final int number = ++photoNumber;   //clear, another photo or a translation meanwhile: this one is not read
        PhotoReader.take(c, picture, taken -> {
            if (number != photoNumber || !isAdded()) return;   //left meanwhile: read at the next onResume
            if (taken) {
                if (getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) readPhoto();
            } else {
                PhotoReader.discard(activity);
                Toast.makeText(activity, R.string.camera_read_failed, Toast.LENGTH_LONG).show();
            }
        });
    }

    /** A text file chosen in "ファイルから選ぶ": its text goes into the input field, to be translated by the button. */
    private void openTextFile(android.net.Uri file) {
        final android.content.ContentResolver resolver = activity.getContentResolver();
        final int number = ++photoNumber;
        new Thread(() -> {
            String text = null;
            boolean tooLong = false;
            try (java.io.InputStream in = resolver.openInputStream(file)) {
                if (in != null) {
                    byte[] b = in.readNBytes(TextFile.MAX_BYTES + 1);
                    tooLong = b.length > TextFile.MAX_BYTES;
                    if (!tooLong) text = TextFile.decode(b);
                }
            } catch (java.io.IOException | SecurityException e) {
                Log.w("photo", "text file not read: " + e.getClass().getSimpleName());
            }
            final String read = text;
            final int say = tooLong ? R.string.text_file_too_long : R.string.text_file_not_read;
            if (activity != null) activity.runOnUiThread(() -> {
                if (number != photoNumber || !isAdded() || inputText == null) return;
                if (read == null || read.trim().isEmpty()) {
                    Toast.makeText(activity, say, Toast.LENGTH_LONG).show();
                    return;
                }
                inputText.setText(read.trim());
                inputText.setSelection(inputText.getText().length());
            });
        }, "text-file").start();
    }

    private void onPhotoTaken(boolean taken) {
        if (taken) {
            readPhoto();
        } else {
            Context c = getContext();
            if (c != null) PhotoReader.discard(c);
        }
    }

    /** Reads the photo that is waiting, if there is one, and translates its text. */
    private void readPhoto() {
        if (photoReading || !isAdded() || getView() == null || global == null || global.getTranslator() == null) return;
        final Context c = global;
        if (!PhotoReader.isWaiting(c)) {
            inputText.setHint(R.string.hint_text);   //a reading that ended while the screen was left, too old by now
            return;
        }
        photoReading = true;
        global.speechModelsAway();
        photoShown = null;
        dropOverlay();   //the button of the photo before: this one may hold no Japanese
        final int number = ++photoNumber;
        outputCleared = true;   //the texts of before make room, as with the clear button
        global.getTranslator().cancelTranslations(Global.RTranslatorMode.TEXT_TRANSLATION_MODE);
        inputText.setText("");
        outputText.setText("");
        global.getTranslator().resetLastOutput();
        activateTranslationButton();
        inputText.setHint(R.string.camera_reading);
        PhotoReader.read(c, read -> {
            //nothing left but what looks crossed out: then rather all of it
            final PhotoReader.Photo photo = read != null && !PhotoLines.hasJapanese(read.text) && read.withRemoved != null ? read.withRemoved : read;
            if (number != photoNumber) return;   //dropped: dropPhoto has cleaned up
            photoReading = false;
            //the screen was left or made again meanwhile: the photo stays and is read at the next onResume
            if (!isAdded() || getView() == null || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
                    || global.getTranslator() == null) return;
            PhotoReader.discard(c);
            inputText.setHint(R.string.hint_text);
            String text = photo == null ? null : photo.text;
            if (text == null || !PhotoLines.hasJapanese(text)) {
                Toast.makeText(activity, text == null ? R.string.camera_read_failed : R.string.camera_no_japanese, Toast.LENGTH_LONG).show();
                return;
            }
            usePhoto(photo);
            if (!photo.removed.isEmpty() || !photo.maybe.isEmpty()) showRemoved(photo);
        });
    }

    private void usePhoto(PhotoReader.Photo photo) {
        photoShown = photo;
        inputText.setText(photo.text);
        global.getTranslator().setInputFromPhoto(true);   //after the text: emptying or replacing the field resets it
        fixText = photo.text;
        photoToCheck = photo;
        startTranslation(photo.text);
    }

    /** magi.445: characters the writer crossed out are not translated; the user sees which, and can have them back. */
    private void showRemoved(PhotoReader.Photo photo) {
        View view = getView();
        if (view == null) return;
        if (removedNote != null) removedNote.dismiss();
        String note = photo.removed.isEmpty() ? "" : getString(R.string.photo_removed, shortened(photo.removed));
        if (!photo.maybe.isEmpty()) note += (note.isEmpty() ? "" : "\n") + getString(R.string.photo_maybe_removed, shortened(photo.maybe));
        removedNote = com.google.android.material.snackbar.Snackbar.make(view, note,
                com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE).setTextMaxLines(5);
        if (photo.withoutMaybe != null) removedNote.setAction(R.string.photo_maybe_leave_out, v -> {   //then the note comes again with the way back
            if (!isAdded() || getView() == null || global.getTranslator() == null || !photo.text.contentEquals(inputText.getText())) return;
            usePhoto(photo.withoutMaybe);
            showRemoved(photo.withoutMaybe);
        });
        else if (photo.withRemoved != null) removedNote.setAction(R.string.photo_removed_undo, v -> {
            if (!isAdded() || getView() == null || global.getTranslator() == null || !photo.text.contentEquals(inputText.getText())) return;
            usePhoto(photo.withRemoved);
        });
        removedNote.setAnchorView(view.findViewById(R.id.bottomBar));   //the buttons stay free
        removedNote.show();
    }

    private static String shortened(java.util.List<String> words) {
        String s = android.text.TextUtils.join("、", words);
        return s.length() > 60 ? s.substring(0, 60) + "…" : s;
    }

    // ===== magi.442: likely misreadings in the text of the photo =====

    /** Looks for them, once for each photo, when its translation has ended. */
    private void checkPhotoText() {
        PhotoReader.Photo photo = photoToCheck;
        photoToCheck = null;
        if (photo == null || getView() == null || !photo.text.contentEquals(inputText.getText())) return;
        photoFixButton.setVisibility(View.GONE);   //shown when there is something to choose, not while looking
        photoSearched = photo;
        fixSearch = PhotoFixSearch.start(activity, photo, (offers, complete, asked) -> {
            fixSearch = null;
            photoSearched = null;
            if (!isAdded() || getView() == null) return;
            if (offers == null || offers.isEmpty()) {
                photoFixButton.setVisibility(View.GONE);
                Toast.makeText(activity, offers == null ? R.string.photo_fix_unavailable : complete ? R.string.photo_fix_none : R.string.photo_fix_partial, Toast.LENGTH_SHORT).show();
                return;
            }
            if (!complete) Toast.makeText(activity, asked ? R.string.photo_fix_partial : R.string.photo_fix_only_doubtful, Toast.LENGTH_SHORT).show();
            fixOffers = offers;
            photoFixButton.setText(getString(R.string.photo_fix_offers, offers.size()));
            if (cardsDialog != null) cardsDialog.misreadChanged();
            photoFixButton.setEnabled(true);
            photoFixButton.setVisibility(View.VISIBLE);
        });
    }

    private void showPhotoFixes() {
        if (fixOffers.isEmpty() || !isAdded()) return;
        final String about = fixText;
        PhotoFixSheet.show(activity, fixOffers, taken -> {
            if (!isAdded() || getView() == null || global.getTranslator() == null || !about.contentEquals(inputText.getText())) return;
            String text = PhotoFix.applyAll(about, taken);
            dropPhotoFixes();
            inputText.setText(text);
            if (text.trim().isEmpty()) return;   //everything was taken out
            global.getTranslator().setInputFromPhoto(true);
            startTranslation(text);
        });
    }

    private void dropPhotoFixes() {
        if (removedNote != null) removedNote.dismiss();
        removedNote = null;
        photoToCheck = null;
        photoSearched = null;
        if (fixSearch != null) fixSearch.cancel();
        fixSearch = null;
        fixOffers = new java.util.ArrayList<>();
        fixText = "";
        if (photoFixButton != null) photoFixButton.setVisibility(View.GONE);
    }

    @Override
    public void onDestroyView() {
        dropPhotoFixes();
        if (cardsDialog != null) cardsDialog.dismiss();
        super.onDestroyView();
    }

    /** The field still holds the text of the photo shown, as read or corrected, not emptied or replaced as a whole. */
    private boolean isPhotoText() {
        return photoShown != null && !photoReading && global.getTranslator().isInputFromPhoto()
                && "ja".equals(global.getFirstTextLanguage(true).getLanguage());
    }

    /** A photo being read or waiting is given up: the user went on with something else. */
    private void dropPhoto() {
        photoShown = null;
        dropOverlay();
        photoNumber++;
        photoReading = false;
        PhotoReader.discard(global);
        inputText.setHint(R.string.hint_text);
    }

    // ===== the translation drawn back onto the photo =====

    /** When the photo's translation has ended: whether a line of it goes back onto the photo. It is drawn when asked for (openOverlay). */
    private void offerOverlay(String translated) {
        final PhotoReader.Photo photo = photoShown;
        if (photo == null || photo.jpeg == null || photo.rows.isEmpty() || global == null || global.getTranslator() == null) return;
        final boolean onPhoto = androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(PhotoOverlay.KEY, true);
        if (!onPhoto && !cardsOn()) return;
        final nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator.LineResults lines = global.getTranslator().lastLines();
        if (lines == null || !lines.text.equals(translated) || !translated.contentEquals(inputText.getText())) return;
        dropOverlay();
        placeLines(photo, lines);
        photoOverlayButton.setEnabled(true);
        photoOverlayButton.setVisibility(overlayPlaces.isEmpty() || !onPhoto || cards != null ? View.GONE : View.VISIBLE);   //the cards have the photo too: one button
        if (cards == null) return;
        photoCardsButton.setVisibility(View.VISIBLE);
        if (cardsOpened == photo || !getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) return;
        cardsOpened = photo;
        openCards(false);
    }

    /** Where the lines of the translation go on the photo, and the cards of its table (null: none that is certain). */
    private void placeLines(PhotoReader.Photo photo, nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator.LineResults lines) {
        overlayNumber++;   //one being drawn is of the lines before
        overlay = null;
        cards = null;
        try {
            java.util.List<PhotoMarks.Row> stay = new ArrayList<>();
            java.util.List<PhotoOverlay.Piece> pieces = PhotoOverlay.pieces(photo.rows);
            overlayPlaces = PhotoOverlay.place(pieces, lines.parts, lines.results, stay);
            overlayStays = stay;
            if (!cardsOn()) return;
            cards = PhotoCards.of(pieces, photo.cells, lines.parts, lines.results, photo.width, photo.height);
            Log.i("photo_overlay", "cards=" + (cards == null ? "none" : String.valueOf(cards.size())));
        } catch (RuntimeException e) {
            Log.w("photo_overlay", "no places: " + e.getClass().getSimpleName());
        }
    }

    private boolean cardsOn() {
        return global != null && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(PhotoCards.KEY, false);
    }

    /** The cards of the photo's table over the whole screen, or the photo with its translation ({@code photoFirst}, or no cards). */
    private void openCards(boolean photoFirst) {
        final PhotoReader.Photo photo = photoShown;
        if (photo == null || photo.jpeg == null || activity == null || !isAdded() || global.getTranslator() == null || cardsDialog != null) return;
        final CustomLocale from = global.getFirstTextLanguage(true), to = global.getSecondTextLanguage(true);
        cardsDialog = new PhotoCardsDialog(activity, global, photo.jpeg, from, to, new PhotoCardsDialog.Host() {
            @Override
            public java.util.List<PhotoCards.Card> cards() {
                return cards;
            }

            @Override
            public void overlay(java.util.function.Consumer<android.graphics.Bitmap> then) {
                if (overlay != null || photoShown != photo) then.accept(overlay);
                else drawOverlay(photo, then);
            }

            @Override
            public boolean replace(int part, String shown, String translation) {
                nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator tr = global.getTranslator();
                nie.translator.rtranslator.voice_translation.neural_networks.translation.Translator.LineResults lines = tr == null ? null : tr.lastLines();
                if (lines == null || photoShown != photo || !isAdded() || getView() == null || part < 0 || part >= lines.results.length
                        || !shown.isEmpty() && !shown.equals(lines.results[part] == null ? "" : lines.results[part].trim())) return false;   //"": it had none
                String all = tr.replaceLine(lines, part, translation);
                if (all == null) return false;
                outputText.setText(withReviewMark(all));
                rememberTranslation(lines.text, all);
                nie.translator.rtranslator.tools.TalkHistory.photoReworded(activity, lines.text, all);
                placeLines(photo, tr.lastLines());
                return true;
            }

            @Override
            public int misread() {
                return fixOffers.size();
            }

            @Override
            public void act(PhotoCardsDialog.Act act) {
                if (!isAdded() || getView() == null) return;
                if (act == PhotoCardsDialog.Act.PHOTO) showCameraChoice();
                else if (act == PhotoCardsDialog.Act.MISREAD) showPhotoFixes();
            }
        });
        cardsDialog.setOnDismissListener(d -> cardsDialog = null);
        cardsDialog.open(photoFirst || cards == null);
    }

    /** The button: the lines drawn where their words were, off the main thread, then shown; drawn once for a translation. */
    private void openOverlay() {
        final PhotoReader.Photo photo = photoShown;
        if (overlay != null) {
            showOverlay();
            return;
        }
        if (photo == null || photo.jpeg == null || overlayPlaces.isEmpty()) return;
        photoOverlayButton.setEnabled(false);   //until it is drawn
        drawOverlay(photo, result -> {
            photoOverlayButton.setEnabled(true);
            if (result == null) Toast.makeText(activity, R.string.photo_overlay_failed, Toast.LENGTH_SHORT).show();
            else if (getLifecycle().getCurrentState().isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) showOverlay();
        });
    }

    /** Off the main thread; {@code then} is told on it, with null when it could not be drawn, and not at all when the lines have changed since. */
    private void drawOverlay(final PhotoReader.Photo photo, final java.util.function.Consumer<android.graphics.Bitmap> then) {
        final java.util.List<PhotoOverlay.Placed> places = overlayPlaces;
        final java.util.List<PhotoMarks.Row> stays = overlayStays;
        final int number = overlayNumber;
        final String cutNote = global != null && androidx.preference.PreferenceManager.getDefaultSharedPreferences(global).getBoolean(PhotoList.KEY, false)
                ? getString(R.string.photo_list_cut_by_edge) : null;
        final android.graphics.Typeface font = outputText.getTypeface() != null ? outputText.getTypeface() : android.graphics.Typeface.DEFAULT;
        new Thread(() -> {
            android.graphics.Bitmap drawn = null;
            long t0 = System.currentTimeMillis();
            try {
                android.graphics.Bitmap picture = android.graphics.BitmapFactory.decodeByteArray(photo.jpeg, 0, photo.jpeg.length);
                if (picture != null) {
                    java.util.List<PhotoDraw.Spot> spots = new ArrayList<>();
                    for (PhotoOverlay.Placed p : places) {
                        float[] b = p.piece.box();
                        spots.add(new PhotoDraw.Spot(new android.graphics.RectF(b[0], b[1], b[2], b[3]), p.piece.corners, p.piece.wordHeight, p.translation, -1));
                    }
                    for (PhotoMarks.Row r : stays)
                        spots.add(new PhotoDraw.Spot(new android.graphics.RectF(r.line.left, r.line.top, r.line.right, r.line.bottom), r.corners, PhotoOverlay.height(r), null, -1));
                    drawn = PhotoDraw.draw(picture, spots, font, cutNote);
                    picture.recycle();
                }
            } catch (RuntimeException | OutOfMemoryError e) {
                Log.w("photo_overlay", "not drawn: " + e.getClass().getSimpleName());
            }
            Log.i("photo_overlay", "placed=" + places.size() + " stay=" + stays.size() + " drawn=" + (drawn != null) + " in " + (System.currentTimeMillis() - t0) + " ms");
            final android.graphics.Bitmap result = drawn;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (number != overlayNumber || !isAdded() || getView() == null || photoShown != photo) return;
                overlay = result;   //not recycled: a screen may still show the one before
                then.accept(result);
            });
        }, "photo_overlay").start();
    }

    private void dropOverlay() {
        overlayNumber++;
        if (photoOverlayButton != null) photoOverlayButton.setVisibility(View.GONE);
        if (photoCardsButton != null) photoCardsButton.setVisibility(View.GONE);
        if (cardsDialog != null) cardsDialog.dismiss();
        cards = null;
        overlay = null;
        overlayPlaces = new ArrayList<>();
        overlayStays = new ArrayList<>();
    }

    /** The photo with the translation, full screen; two fingers enlarge it; a tap shows the photo as it was, and again the translation. */
    private void showOverlay() {
        final PhotoReader.Photo photo = photoShown;
        if (overlay == null || photo == null || photo.jpeg == null || activity == null || !isAdded()) return;
        final android.app.Dialog dialog = new android.app.Dialog(activity, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        final nie.translator.rtranslator.tools.gui.ZoomImageView image = new nie.translator.rtranslator.tools.gui.ZoomImageView(activity);
        image.setBackgroundColor(0xFF000000);
        image.setImageBitmap(overlay);
        image.setContentDescription(getString(R.string.photo_overlay_switch));
        final android.graphics.Bitmap[] original = {null};
        final boolean[] translated = {true};
        image.setOnClickListener(v -> {
            if (original[0] == null) original[0] = android.graphics.BitmapFactory.decodeByteArray(photo.jpeg, 0, photo.jpeg.length);
            if (original[0] == null || overlay == null) return;
            translated[0] = !translated[0];
            image.setImageBitmap(translated[0] ? overlay : original[0]);
        });
        dialog.setContentView(image);
        dialog.setOnDismissListener(d -> {
            image.setImageDrawable(null);
            if (original[0] != null) original[0].recycle();
        });
        dialog.show();
        Toast.makeText(activity, R.string.photo_overlay_switch, Toast.LENGTH_SHORT).show();
    }

    private void initializeTTS() {
        tts = new TTS(activity, new TTS.InitListener() {  // tts initialization (to be improved, automatic package installation)
            @Override
            public void onInit() {
                if(tts != null) {
                    tts.setOnUtteranceProgressListener(ttsListener);
                }
            }

            @Override
            public void onError(int reason) {
                tts = null;
                //notifyError(new int[]{reason}, -1);
            }
        });
    }

    public void speak(String text, CustomLocale language) {
        if (tts != null && tts.isActive()) {
            if (tts.getVoice() != null && tts.getVoice().getLocale() != null && language.equals(new CustomLocale(tts.getVoice().getLocale()))) {
                tts.speak(text, TextToSpeech.QUEUE_ADD, null, "c01");
            } else {
                tts.setLanguage(language, activity);
                tts.speak(text, TextToSpeech.QUEUE_ADD, null, "c01");
            }
        }
    }

    private void activateTranslationButton(){
        translateButton.setText(R.string.translate);
        translateButton.setContentDescription(getString(R.string.translate));
        if(colorAnimator != null){
            colorAnimator.cancel();
        }
        if(!translateButton.isActivated()) {
            colorAnimator = animator.createAnimatorColor(translateButton, GuiTools.getColorStateList(activity, deactivatedColor).getDefaultColor(), GuiTools.getColorStateList(activity, activatedColor).getDefaultColor(), activity.getResources().getInteger(R.integer.durationShort));
            colorAnimator.addListener(new Animator.AnimatorListener() {
                @Override
                public void onAnimationStart(@NonNull Animator animation) {
                }

                @Override
                public void onAnimationEnd(@NonNull Animator animation) {
                    translateButton.setActivated(true);
                    colorAnimator = null;
                }

                @Override
                public void onAnimationCancel(@NonNull Animator animation) {
                }

                @Override
                public void onAnimationRepeat(@NonNull Animator animation) {
                }
            });
            colorAnimator.start();
        }else{
            translateButton.setBackgroundColor(GuiTools.getColorStateList(activity, activatedColor).getDefaultColor());
        }
    }

    private void deactivateTranslationButton(){
        translateButton.setText(R.string.stop_translation);
        translateButton.setContentDescription(getString(R.string.stop_translation));
        if(colorAnimator != null){
            colorAnimator.cancel();
        }
        if(translateButton.isActivated()) {
            translateButton.setActivated(false);
            colorAnimator = animator.createAnimatorColor(translateButton, GuiTools.getColorStateList(activity, activatedColor).getDefaultColor(), GuiTools.getColorStateList(activity, deactivatedColor).getDefaultColor(), activity.getResources().getInteger(R.integer.durationShort));
            colorAnimator.addListener(new Animator.AnimatorListener() {
                @Override
                public void onAnimationStart(@NonNull Animator animation) {
                }

                @Override
                public void onAnimationEnd(@NonNull Animator animation) {
                    colorAnimator = null;
                }

                @Override
                public void onAnimationCancel(@NonNull Animator animation) {
                }

                @Override
                public void onAnimationRepeat(@NonNull Animator animation) {
                }
            });
            colorAnimator.start();
        }else{
            translateButton.setBackgroundColor(GuiTools.getColorStateList(activity, deactivatedColor).getDefaultColor());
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

        final ArrayList<CustomLocale> languages = global.getTranslatorLanguages(Global.RTranslatorMode.TEXT_TRANSLATION_MODE, true);
        CustomLocale selectedLanguage;
        if (languageNumber == Global.LanguageNumber.FIRST) {
            selectedLanguage = global.getFirstTextLanguage(false);
        } else {
            selectedLanguage = global.getSecondTextLanguage(false);
        }

        GuiTools.showLanguageListDialog(activity, title, languages, selectedLanguage, false, new GuiTools.OnLanguageClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id, CustomLocale item) {
                if (item != null && languages.contains(item)) {
                    switch (languageNumber) {
                        case FIRST: {
                            if (photoReading && !"ja".equals(item.getLanguage())) dropPhoto();   //magi.441
                            if (!"ja".equals(item.getLanguage())) dropPhotoFixes();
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
        firstLanguageSelector.setOnClickListener(null);
        secondLanguageSelector.setOnClickListener(null);
        invertLanguagesButton.setOnClickListener(null);
        inputText.removeTextChangedListener(inputTextListener);
        outputText.removeTextChangedListener(outputTextListener);
        inputText.clearFocus();
        outputText.clearFocus();
        //the TTS is created in every onStart(): release it here, or each return to the screen leaks one engine connection
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
        //we detach the translate listener
        if (backRunning) dropBackTranslation();   //the screen is left before it came
        Translator tr = global.getTranslator();   //magi.214: null-safe (models released)
        if (tr != null) tr.removeCallback(translateListener);
        //leaving the app's screen for good: stop the text translation instead of keeping the model busy
        if (tr != null && activity != null && activity.isFinishing()) {
            tr.cancelTranslations(Global.RTranslatorMode.TEXT_TRANSLATION_MODE);
        }
        //magi.214: the button colour animation ends here (its end listener ran on a stopped screen)
        if (colorAnimator != null) colorAnimator.cancel();
    }

    private void setFirstLanguage(CustomLocale language) {
        deactivateTranslationButton();
        // save firstLanguage selected
        global.setFirstTextLanguage(language, new Translator.GeneralListener() {
            @Override
            public void onSuccess() {
                activateTranslationButton();
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                activateTranslationButton();   //a failed resource load must not leave the button disabled (translating reloads them)
            }
        });
        // change language displayed
        setDisplayedFirstLanguage(language);
    }

    private void setSecondLanguage(CustomLocale language) {
        deactivateTranslationButton();
        // save secondLanguage selected
        global.setSecondTextLanguage(language, new Translator.GeneralListener() {
            @Override
            public void onSuccess() {
                activateTranslationButton();
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                activateTranslationButton();   //a failed resource load must not leave the button disabled (translating reloads them)
            }
        });
        // change language displayed
        setDisplayedSecondLanguage(language);
    }

    private void setDisplayedFirstLanguage(CustomLocale language){
        // change language displayed
        firstLanguageSelector.setText(language.getDisplayNameWithoutTTS());
    }

    private void setDisplayedSecondLanguage(CustomLocale language){
        // change language displayed
        secondLanguageSelector.setText(language.getDisplayNameWithoutTTS());
    }

    private void switchLanguages() {
        if (photoReading) dropPhoto();   //magi.441: Japanese is no longer the source
        dropPhotoFixes();
        deactivateTranslationButton();
        global.switchTextLanguages(new Translator.GeneralListener() {
            @Override
            public void onSuccess() {
                activateTranslationButton();
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                activateTranslationButton();   //a failed resource load must not leave the button disabled (translating reloads them)
            }
        });
        // change language displayed
        firstLanguageSelector.setText(global.getFirstTextLanguage(true).getDisplayNameWithoutTTS());
        secondLanguageSelector.setText(global.getSecondTextLanguage(true).getDisplayNameWithoutTTS());
    }

    // Helper method to handle focus and keyboard visibility
    private void focusAndShowKeyboard(EditText editText) {
        // Request focus for the EditText
        editText.requestFocus();

        // Summon the soft keyboard
        InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void startFullScreenTextActivity(String text, CustomLocale language) {
        Intent intent = new Intent(activity, FullScreenTextActivity.class);
        intent.putExtra(FullScreenTextActivity.EXTRA_TEXT, text);
        intent.putExtra(FullScreenTextActivity.EXTRA_LANGUAGE, language);
        startActivity(intent);
    }

    private void setTextLanguageInfoForAccessibility(View view, Global.LanguageNumber languageNumber){
        // Intercepts TalkBack interaction with the passed view and adds the language info to the text read by it.
        // This way, if the system TTS supports the language, TalkBack with read it with that language (otherwise it will use the default system language).
        ViewCompat.setAccessibilityDelegate(view, new AccessibilityDelegateCompat() {
            @Override
            public void onInitializeAccessibilityNodeInfo(@NonNull View host, @NonNull AccessibilityNodeInfoCompat info) {
                super.onInitializeAccessibilityNodeInfo(host, info);

                // Grab the current language
                Locale language;
                if(languageNumber == Global.LanguageNumber.FIRST) {
                    language = global.getFirstTextLanguage(true).getLocale();
                } else {
                    language = global.getSecondTextLanguage(true).getLocale();
                }

                // Grab whatever text is currently inside the EditText
                CharSequence currentText = info.getText();

                if (currentText != null && currentText.length() > 0) {
                    SpannableString accessibleText = new SpannableString(currentText);

                    // Tell TalkBack to read this specific node in the source language
                    accessibleText.setSpan(
                            new LocaleSpan(language),
                            0,
                            accessibleText.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                    );

                    info.setText(accessibleText);
                }
            }
        });
    }

    /** The final output as displayed: with the "要確認" line (display only) when the translation is marked for review. */
    private String withReviewMark(String translatedText) {
        if (translatedText != null && nie.translator.rtranslator.jane.ReviewMarks.isMarked(translatedText)) {
            return translatedText + "\n" + outputText.getContext().getString(R.string.translation_needs_review);
        }
        if (nie.translator.rtranslator.jane.DraftPhrases.isDraft(translatedText)) return translatedText + "\n" + outputText.getContext().getString(R.string.translation_draft);
        return translatedText;
    }

    /** The output without the display-only "要確認" line, for copy / TTS / full screen. */
    private String plainOutputText() {
        String shown = outputText.getText().toString();
        for (int mark : new int[]{R.string.translation_needs_review, R.string.translation_draft}) {
            String marker = "\n" + outputText.getContext().getString(mark);
            if (shown.endsWith(marker)) return shown.substring(0, shown.length() - marker.length());
        }
        return shown;
    }

    /** Both fields emptied, with everything that belongs to their texts. */
    private void clearTexts() {
        //the running translation is stopped and its late results ignored: they used to bring the cleared
        //text back after the fields were emptied
        outputCleared = true;
        dropBackTranslation();
        dropPhoto();
        global.getTranslator().setInputFromPhoto(false);
        global.getTranslator().cancelTranslations(Global.RTranslatorMode.TEXT_TRANSLATION_MODE);
        inputText.setText("");
        outputText.setText("");
        global.getTranslator().resetLastOutput();
        activateTranslationButton();
    }

    /** The copied text in the place of the text in the field; it is translated when the user asks for it. */
    private void pasteText() {
        if (!isAdded() || activity == null || global.getTranslator() == null) return;
        CharSequence copied = null;
        try {
            ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(CLIPBOARD_SERVICE);
            ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
            //getText, not coerceToText: that makes the address of a copied picture a text
            if (clip != null && clip.getItemCount() > 0) copied = clip.getItemAt(0).getText();
        } catch (RuntimeException e) {   //a clip of another app that can no longer be read
            Log.w("paste", "copied text not read: " + e.getClass().getSimpleName());
        }
        if (copied == null || copied.toString().trim().isEmpty()) {
            Toast.makeText(activity, R.string.paste_nothing, Toast.LENGTH_SHORT).show();
            return;
        }
        clearTexts();
        inputText.setText(copied.toString());   //without the colours and links of where it was copied
        inputText.setSelection(inputText.getText().length());
    }

    // ===== 逆翻訳: the shown translation back in the language it was made from =====

    /** The button: the back translation under the translation; a second tap takes it away. */
    private void translateBack() {
        final Translator translator = global.getTranslator();
        final String shown = plainOutputText();
        if (!isAdded() || translator == null || shown.trim().isEmpty()) return;
        boolean again = shown.equals(backShown);
        dropBackTranslation();
        if (again) return;
        if (translator.isTextTranslating()) {   //the translation is still being written
            Toast.makeText(activity, R.string.back_translation_wait, Toast.LENGTH_SHORT).show();
            return;
        }
        //the languages it was made in: the selectors may show others by now
        GuiMessage last = translator.getLastOutputText();
        boolean known = last != null && shown.equals(last.getMessage().getText()) && last.getSourceLanguage() != null && last.getContentLanguage() != null;
        final CustomLocale from = known ? last.getContentLanguage() : global.getSecondTextLanguage(true);
        final CustomLocale to = known ? last.getSourceLanguage() : global.getFirstTextLanguage(true);
        backShown = shown;
        backRunning = true;
        final int number = ++backNumber;
        backTranslationText.setText(R.string.back_translation_running);
        backTranslationText.setVisibility(View.VISIBLE);
        Thread t = new Thread(() -> {
            String back = null;
            try {
                back = translator.backTranslation(shown, from.getLanguage(), to.getLanguage(), () -> number != backNumber);
            } catch (RuntimeException e) {
                Log.i("back_translation", "not finished: " + e.getClass().getSimpleName());
            }
            final String result = back;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                if (number != backNumber || !isAdded() || getView() == null) return;
                if (result != null) showBackTranslation(result, to);
                else translateBackQueued(translator, shown, from, to, number);
            });
        }, "backTranslation");
        t.setDaemon(true);
        t.start();
    }

    /** Without PLaMo, for another pair or a long text: as an ordinary translation, which waits for its turn. */
    private void translateBackQueued(Translator translator, String shown, CustomLocale from, CustomLocale to, final int number) {
        backQueued = true;
        translator.noHistoryFor(shown);   //the conversation holds the source: it would be copied from there
        translator.translate(shown, from, to, global.getBeamSize(), false, Global.RTranslatorMode.TEXT_TRANSLATION_MODE, new Translator.TranslateListener() {
            @Override
            public void onTranslatedText(String text, String translated, String[] synonyms, long resultID, boolean isFinal, ResultType resultType, CustomLocale in, CustomLocale out) {
                if (isFinal && number == backNumber && isAdded() && getView() != null) showBackTranslation(translated, to);
            }

            @Override
            public void onFailure(int[] reasons, long value) {
                if (number == backNumber && isAdded() && getView() != null) showBackTranslation(null, to);
            }
        });
    }

    private void showBackTranslation(@Nullable String text, CustomLocale to) {
        backRunning = false;
        backQueued = false;
        if (text == null || text.trim().isEmpty()) {
            backTranslationText.setText(R.string.back_translation_failed);
            backShown = "";   //the next tap tries again
            return;
        }
        backTranslationText.setText(getString(R.string.back_translation_result, to.getDisplayNameWithoutTTS(), text));
    }

    private void dropBackTranslation() {
        backNumber++;
        if (backQueued && global.getTranslator() != null) global.getTranslator().cancelTranslations(Global.RTranslatorMode.TEXT_TRANSLATION_MODE);
        backRunning = false;
        backQueued = false;
        backShown = "";
        if (backTranslationText != null) {
            backTranslationText.setText("");
            backTranslationText.setVisibility(View.GONE);
        }
    }

    // ===== 代案: other wordings of the shown translation =====

    /** the button under a finished translation of one short text */
    private void offerAlternatives(String source, String translation, CustomLocale from, CustomLocale to) {
        dropAlternatives();
        if (from == null || to == null || translation == null || translation.trim().isEmpty() || !translation.equals(plainOutputText())) return;
        if (!nie.translator.rtranslator.jane.Alternatives.offered(from.getLanguage(), to.getLanguage(), source)) return;
        altShown = translation;
        altSource = source;
        altFrom = from.getLanguage();
        altTo = to.getLanguage();
        alternativesButton.setVisibility(View.VISIBLE);
    }

    private void dropAlternatives() {
        altShown = "";
        if (alternativesButton != null) alternativesButton.setVisibility(View.GONE);
    }

    private void showAlternatives() {
        if (altShown.isEmpty() || !isAdded()) return;
        final String shown = altShown, source = altSource;
        nie.translator.rtranslator.tools.gui.AlternativesSheet.show(activity, global, source, altFrom, altTo, shown, chosen -> {
            if (!isAdded() || getView() == null || !shown.equals(altShown)) return;   //translated again in the meantime
            altShown = chosen;   //the button stays, for the wording now shown
            outputText.setText(withReviewMark(chosen));
            rememberTranslation(source, chosen);
            if (isPhotoText()) nie.translator.rtranslator.tools.TalkHistory.photoReworded(activity, source, chosen);
            GuiMessage last = global.getTranslator() == null ? null : global.getTranslator().getLastOutputText();
            if (last != null && shown.equals(last.getMessage().getText())) last.getMessage().setText(chosen);   //shown again when the screen comes back
        });
    }

    // ===== recent translations (kept on this device only) =====
    private static final String HISTORY_KEY = "textTranslationHistory";

    private TextHistory loadHistory() {
        android.content.Context c = getContext();
        if (c == null) return new TextHistory();
        return TextHistory.parse(c.getSharedPreferences("default", android.content.Context.MODE_PRIVATE).getString(HISTORY_KEY, ""));
    }

    private void saveHistory(TextHistory h) {
        android.content.Context c = getContext();
        if (c != null) c.getSharedPreferences("default", android.content.Context.MODE_PRIVATE).edit().putString(HISTORY_KEY, h.serialize()).apply();
    }

    private void rememberTranslation(String source, String translation) {
        TextHistory h = loadHistory();
        h.add(source, translation);
        saveHistory(h);
    }

    /**
     * The recent translations. magi.417: a bottom sheet (it was a centred dialog whose rows were deleted by a long
     * press, told by a toast). A tap on a row puts that text and its translation back on the screen; the × of a row
     * asks whether to delete that one translation; 「履歴を消去」 asks before clearing all of them.
     */
    private void showHistory() {
        if (activity == null || !isAdded() || getContext() == null) return;
        final java.util.List<TextHistory.Entry> list = loadHistory().entries();
        final LayoutInflater inflater = activity.getLayoutInflater();
        final View content = inflater.inflate(R.layout.sheet_history, null);
        final com.google.android.material.bottomsheet.BottomSheetDialog sheet = nie.translator.rtranslator.tools.gui.Sheets.create(activity, content);
        if (sheet == null) return;
        View clear = content.findViewById(R.id.historyClear);
        View empty = content.findViewById(R.id.historyEmpty);
        View scroll = content.findViewById(R.id.historyScroll);
        LinearLayout rows = content.findViewById(R.id.historyRows);
        if (list.isEmpty()) {
            empty.setVisibility(View.VISIBLE);
            scroll.setVisibility(View.GONE);
            clear.setVisibility(View.GONE);
        }
        for (final TextHistory.Entry e : list) {
            View row = inflater.inflate(R.layout.component_row_history, rows, false);
            ((TextView) row.findViewById(R.id.historySource)).setText(shorten(e.source));
            ((TextView) row.findViewById(R.id.historyTranslation)).setText(shorten(e.translation));
            row.setOnClickListener(v -> {
                sheet.dismiss();
                if (!isAdded() || getView() == null) return;
                //magi.214: a running translation stopped and its late result ignored (it replaced the restored one), as the
                //clear button does
                outputCleared = true;
                dropPhoto();
                Translator tr = global.getTranslator();
                if (tr != null) tr.setInputFromPhoto(false);
                if (tr != null) tr.cancelTranslations(Global.RTranslatorMode.TEXT_TRANSLATION_MODE);
                activateTranslationButton();
                inputText.setText(e.source);
                outputText.setText(e.translation);
            });
            row.findViewById(R.id.historyDelete).setOnClickListener(v -> confirmDeleteHistory(sheet, e));
            rows.addView(row);
        }
        clear.setOnClickListener(v -> confirmClearHistory(sheet));
        sheet.show();
    }

    /** Asks whether to delete one translation from the history; deletes it and shows the list again. */
    private void confirmDeleteHistory(android.app.Dialog listDialog, TextHistory.Entry e) {
        android.content.Context c = getContext();
        if (c == null) return;
        new androidx.appcompat.app.AlertDialog.Builder(c)
                .setTitle(R.string.text_history_delete_title)
                .setMessage(shorten(e.source) + "\n→ " + shorten(e.translation))
                .setPositiveButton(R.string.text_history_delete, (d, w) -> {
                    TextHistory h = loadHistory();
                    if (h.remove(e.source)) saveHistory(h);
                    listDialog.dismiss();
                    showHistory();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Asks before the whole history is cleared (it was cleared on one tap). */
    private void confirmClearHistory(android.app.Dialog listDialog) {
        android.content.Context c = getContext();
        if (c == null) return;
        new androidx.appcompat.app.AlertDialog.Builder(c)
                .setMessage(R.string.text_history_clear_confirm)
                .setPositiveButton(R.string.text_history_clear, (d, w) -> {
                    saveHistory(new TextHistory());
                    listDialog.dismiss();   //magi.417: the sheet showed the cleared rows until it was closed
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private static String shorten(String s) {
        String one = s.replace('\n', ' ');
        return one.length() > 60 ? one.substring(0, 60) + "…" : one;
    }
}
