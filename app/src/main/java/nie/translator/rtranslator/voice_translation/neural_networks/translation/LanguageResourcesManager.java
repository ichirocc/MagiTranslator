// Modified for MagiTranslator by the MagiTranslator contributors (2026); the changes are in the git history.
package nie.translator.rtranslator.voice_translation.neural_networks.translation;

import android.os.Environment;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.github.pemistahl.lingua.api.IsoCode639_3;
import com.github.pemistahl.lingua.api.Language;
import com.github.pemistahl.lingua.api.LanguageDetector;
import com.github.pemistahl.lingua.api.LanguageDetectorBuilder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;

import nie.translator.rtranslator.Global;
import nie.translator.rtranslator.databases.tatoeba.LinksData;
import nie.translator.rtranslator.databases.tatoeba.TatoebaDbWrapper;
import nie.translator.rtranslator.tools.CustomLocale;

// Concurrency: Translator uses these resources under its langResourcesLock; the Lingua detector, which LanguageDetector
// calls from its own thread without that lock, is guarded by linguaLock (detection vs. swap / unload).

/**
 * This class will manage the resources for the languages used in each rtranslatorMode (TEXT_TRANSLATION_MODE || WALKIE_TALKIE_MODE || CONVERSATION_MODE),
 * normally, each mode has a srcLang and tgtLang associated with it (except CONVERSATION_MODE, which has a different structure), the language resources of each mode are:
 *  - the Mozilla model of srcLang  (if Mozilla is used for this rtranslatorMode)
 *  - the Mozilla model of tgtLang  (if Mozilla is used for this rtranslatorMode)
 *  - the translation dictionary of srcLang  (if useTranslationDictionaries is enabled)
 *  - the translation dictionary of tgtLang  (if useTranslationDictionaries is enabled)
 *  - the tatoeba data structure of the srcLang and tgtLang combo  (if useTatoeba is enabled)
 * <p>
 * To set the language resources for the language combo and rtranslatorMode, the method setLanguageResources shoul be called,
 * this method will unload the previous language resources of the previous language combo assigned to this rtranslatorMode
 * and load the new language resources of the new language combo passed, that will also be assigned to this rtranslatorMode.
 * <p>
 * (The two-phone Bluetooth conversation mode, which also kept a target language and one source language per
 * connected peer here, was removed.)
 * In the case of CONVERSATION_MODE, this manager stored the tgtLang (via setTgtLangResourcesForConversation),
 * which is the language used in this device for conversation mode.
 * And it will also store for each connected peer the data of the peer, associated with its language, called srcLang (via setSrcLangResourcesForPeer).
 * The language combos associated to the CONVERSATION_MODE will be, for each srcLang of each peer, the couple composed of the srcLang and the only tgtLang (the same for all the srcLangs).
 * <p>
 * Also note that the language resources will be transparently recycled between all the different languages, language combos and modes of this manager.
 */
public class LanguageResourcesManager {
    private Global global;
    private final LanguageResourcesIndicator languageResourcesIndicator = new LanguageResourcesIndicator();
    private final TatoebaDbWrapper tatoebaDb;
    private final Map<String, LinksData.DataMap> tatoebaLinks = new HashMap<>();
    @Nullable
    private LanguageDetector linguaLanguageDetector;   //guarded by linguaLock
    private final Object linguaLock = new Object();
    private boolean useMozillaForTranslation = false;
    private boolean useMozillaForVoiceTranslation = false;
    private boolean useTatoeba = false;
    private boolean useTranslationDictionaries = false;

    public LanguageResourcesManager(
            @NonNull Global global,
            boolean useMozillaForTranslation,
            boolean useMozillaForVoiceTranslation,
            boolean useTatoeba,
            boolean useTranslationDictionaries,
            CustomLocale firstTextLanguage,
            CustomLocale secondTextLanguage,
            CustomLocale firstLanguage,
            CustomLocale secondLanguage
    ) throws Exception {

        this.global = global;
        String basePath;
        if(Global.USE_EXTERNAL_MEMORY_FOR_RESOURCES){
            basePath = Environment.getExternalStorageDirectory().getPath() + "/models";
        }else{
            basePath = global.getFilesDir().getPath();
        }
        String tatoebaDbPath = basePath + "/Translation/Tatoeba/tatoeba.db";
        String translationDictionariesDbPath = basePath + "/Translation/TranslationDictionaries/translation_dict_ordered.db";
        tatoebaDb = new TatoebaDbWrapper(tatoebaDbPath);
        BergamotTranslator.initializeService();
        DictionaryTranslator.initializeService(translationDictionariesDbPath);
        //the word dictionaries (each language <-> English, none for Nepali) are not used and no longer downloaded: the
        //deu dictionary that was loaded here for English detection is not loaded (one-word detection goes on with
        //Lingua and FastText)
        setStatus(useMozillaForTranslation, useMozillaForVoiceTranslation, useTatoeba, useTranslationDictionaries,
                firstTextLanguage, secondTextLanguage, firstLanguage, secondLanguage, null);
    }

    /**
     * This method is called when one of the settings regarding the language resources is changed (or to initialize the LanguageResourcesManager).
     * Since, when we change the translation model for some rtranslator mode (so if we change translator model or useMozillaForVoiceTranslation),
     * the selected language can change (in the case a previously selected lang is not supported by the new mode), we also receive the selected languages for all modes.
     * When called, this method will update all the language resources of all rtranslator modes (TEXT_TRANSLATION_MODE || WALKIE_TALKIE_MODE || CONVERSATION_MODE)
     * based on the new settings and selected languages.
     * @param useMozillaForTranslation
     * @param useMozillaForVoiceTranslation
     * @param useTatoeba
     * @param useTranslationDictionaries
     * @param firstTextLanguage
     * @param secondTextLanguage
     * @param firstLanguage
     * @param secondLanguage
     * @param language
     * @throws Exception
     */
    public void setStatus(
            boolean useMozillaForTranslation,
            boolean useMozillaForVoiceTranslation,
            boolean useTatoeba,
            boolean useTranslationDictionaries,
            CustomLocale firstTextLanguage,
            CustomLocale secondTextLanguage,
            CustomLocale firstLanguage,
            CustomLocale secondLanguage,
            @Nullable CustomLocale language
    ) throws Exception {

        this.useMozillaForTranslation = useMozillaForTranslation;
        this.useMozillaForVoiceTranslation = useMozillaForVoiceTranslation;
        this.useTatoeba = useTatoeba;
        this.useTranslationDictionaries = useTranslationDictionaries;

        //eventual unloads
        if(!useMozillaForTranslation && !useMozillaForVoiceTranslation){
            unloadAllMozillaResources();
        }
        if(!useTatoeba){
            unloadAllTatoebaResources();
        }
        if(!useTranslationDictionaries){
            unloadAllTranslationDictionariesResources();
        }

        // initial load (if called by the constructor), or change of resources / load due to the new languages and parameters
        setLanguageResources(firstTextLanguage, secondTextLanguage, Global.RTranslatorMode.TEXT_TRANSLATION_MODE);
        setLanguageResources(firstLanguage, secondLanguage, Global.RTranslatorMode.WALKIE_TALKIE_MODE);
        // (the conversation-mode resources of the two-phone Bluetooth mode are gone with that mode)
    }

    /**
     * This method will set the language resources for the language combo composed of srcLang and tgtLang
     * and the rtranslatorMode passed (TEXT_TRANSLATION_MODE || WALKIE_TALKIE_MODE || CONVERSATION_MODE (excluded with this method)),
     * (usually its is called when the app starts, when we change the settings, or when a different language of TEXT_TRANSLATION_MODE or WALKIE_TALKIE_MODE is selected by the user)
     * the language resources are:
     *  - the Mozilla model of srcLang  (if Mozilla is used for this rtranslatorMode)
     *  - the Mozilla model of tgtLang  (if Mozilla is used for this rtranslatorMode)
     *  - the translation dictionary of srcLang  (if useTranslationDictionaries is enabled)
     *  - the translation dictionary of tgtLang  (if useTranslationDictionaries is enabled)
     *  - the tatoeba data structure of the srcLang and tgtLang combo  (if useTatoeba is enabled)
     * <p>
     * To set the language resources for the language combo and rtranslatorMode passed, this method will
     * unload the previous language resources of the previous language combo assigned to this rtranslatorMode
     * and load the new language resources of the new language combo passed, that will also be assigned to this rtranslatorMode.
     * <p>
     * Also note that the language resources will be transparently recycled between all the different languages, language combos and modes of this manager.
     *
     * @param srcLang
     * @param tgtLang
     * @param rtranslatorMode
     * @throws Exception
     */
    public void setLanguageResources(@NonNull CustomLocale srcLang, @NonNull CustomLocale tgtLang, Global.RTranslatorMode rtranslatorMode) throws Exception {
        Log.i("language_resource", "setLanguageResources for "+srcLang.getDisplayLanguage()+", "+tgtLang.getDisplayLanguage()+", "+rtranslatorMode.name());
        CustomLocale[] currentModeResources = null;
        switch (rtranslatorMode) {
            case TEXT_TRANSLATION_MODE:
                currentModeResources = languageResourcesIndicator.textTranslationResources;
                break;
            case WALKIE_TALKIE_MODE:
                currentModeResources = languageResourcesIndicator.walkieTalkieResources;
                break;
            case CONVERSATION_MODE:
                // cannot use this method for conversation mode
                return;
        }
        //the same pair with every enabled resource type already loaded: nothing to do. The device log (magi.27) showed the same
        //WALKIE_TALKIE_MODE pair loaded 4-5 times in a row at ~500 ms each (unload, then reload of the same resources)
        if (srcLang.equals(currentModeResources[0]) && tgtLang.equals(currentModeResources[1])
                && (!isMozillaEnabled(rtranslatorMode) || languageResourcesIndicator.isResourceTypeLoaded(rtranslatorMode, LanguageResourcesIndicator.ResourceType.MOZILLA))
                && (!useTatoeba || languageResourcesIndicator.isResourceTypeLoaded(rtranslatorMode, LanguageResourcesIndicator.ResourceType.TATOEBA))
                && (!useTranslationDictionaries || languageResourcesIndicator.isResourceTypeLoaded(rtranslatorMode, LanguageResourcesIndicator.ResourceType.TRANSLATION_DICTIONARY))) {
            Log.i("language_resource", "already loaded, skipped");
            return;
        }
        //we unload the resources of these languages of this mode that will no longer be used by this mode or the others
        for (CustomLocale resource : currentModeResources) {
            if (resource != null && !resource.equals(srcLang) && !resource.equals(tgtLang) && !languageResourcesIndicator.isResourceContainedInOtherModes(resource, rtranslatorMode)) {
                BergamotTranslator.unloadModelFromCache(resource);
                DictionaryTranslator.unloadDictionary(resource);
            }
        }
        if (currentModeResources[0] != null &&
                currentModeResources[1] != null &&
                !(currentModeResources[0].equals(srcLang) && currentModeResources[1].equals(tgtLang)) &&
                !languageResourcesIndicator.isResourcePairContainedInOtherModes(currentModeResources[0], currentModeResources[1], rtranslatorMode)) {
            tatoebaLinks.remove(currentModeResources[0].getISO3Language() + "-" + currentModeResources[1].getISO3Language());
        }
        //the old resources of this mode may be unloaded already: until the new ones are loaded the indicator holds none
        //(a failed load left it naming the old languages, so their resources were taken as loaded and never reloaded)
        currentModeResources[0] = null;
        currentModeResources[1] = null;
        //we load all the resources of the new languages that are not already loaded
        performLoadLanguageResources(srcLang, tgtLang, rtranslatorMode);
        //we update the indicator to reflect the new resources status
        currentModeResources[0] = srcLang;
        currentModeResources[1] = tgtLang;
        if(isMozillaEnabled(rtranslatorMode)) {
            languageResourcesIndicator.setResourceTypeLoadStatus(rtranslatorMode, LanguageResourcesIndicator.ResourceType.MOZILLA, true);
        }
        if(useTatoeba){
            languageResourcesIndicator.setResourceTypeLoadStatus(rtranslatorMode, LanguageResourcesIndicator.ResourceType.TATOEBA, true);
        }
        if(useTranslationDictionaries){
            languageResourcesIndicator.setResourceTypeLoadStatus(rtranslatorMode, LanguageResourcesIndicator.ResourceType.TRANSLATION_DICTIONARY, true);
        }
    }

    /**
     * The language code Tatoeba uses for a language: its ISO 639-3 code, except Nepali, which Tatoeba files under the
     * individual language npi (Locale gives the macrolanguage nep): the Japanese -> Nepali pairs were never found.
     */
    static String tatoebaCode(CustomLocale lang) {
        String c = lang.getISO3Language();
        return "nep".equals(c) ? "npi" : c;
    }

    public Map<String, LinksData.DataMap> getTatoebaLinks() {
        return tatoebaLinks;
    }

    public TatoebaDbWrapper getTatoebaDb() {
        return tatoebaDb;
    }

    public String detectLanguageWithLingua(String text){
        //a detection (milliseconds) and a language switch (unload + rebuild) never overlap: the switch used to unload the
        //models of the detector a running detection was using
        synchronized (linguaLock) {
            return detectLanguageWithLinguaLocked(text);
        }
    }

    private String detectLanguageWithLinguaLocked(String text){
        if (linguaLanguageDetector == null || text == null || text.trim().isEmpty()) {
            return "und";
        }

        try {
            long time = System.currentTimeMillis();
            Language detectedLanguage = linguaLanguageDetector.detectLanguageOf(text);
            android.util.Log.i("lid_performance", "Lingua language identification done in: " + (System.currentTimeMillis()-time) + "ms");

            // Intercept cases where Lingua cannot confidently identify the language
            if (detectedLanguage == Language.UNKNOWN || detectedLanguage.getIsoCode639_3() == IsoCode639_3.NONE) {
                return "und";
            }

            // getIsoCode639_3() yields an enum constant (e.g. ENG, FRA)
            // We read its string name and drop it to lowercase to match the "und" standard format
            return detectedLanguage.getIsoCode639_3().name().toLowerCase(Locale.ROOT);

        } catch (Exception e) {
            // Fallback safety barrier against unexpected platform/string parsing hiccups
            return "und";
        }
    }


    private void unloadAllMozillaResources(){
        /*for (CustomLocale resource : languageResourcesIndicator.getAllUniqueResources()) {
            BergamotTranslator.unloadModelFromCache(resource);
        }*/
        BergamotTranslator.cleanup();
        languageResourcesIndicator.setResourceTypeLoadStatus(LanguageResourcesIndicator.ResourceType.MOZILLA, false);
    }

    private void unloadAllTatoebaResources() {
        for (String langPairCode : languageResourcesIndicator.getAllUniqueResourcePairs()) {
            tatoebaLinks.remove(langPairCode);
        }
        languageResourcesIndicator.setResourceTypeLoadStatus(LanguageResourcesIndicator.ResourceType.TATOEBA, false);
    }

    private void unloadAllTranslationDictionariesResources(){
        //we unload all the dicts resources, except for the ones used by WalkieTalkie mode, where the dicts must be kept in memory for the LID
        for (CustomLocale resource : languageResourcesIndicator.getAllUniqueResources()) {
            boolean found = false;
            for(CustomLocale walkieTalkieRes : languageResourcesIndicator.walkieTalkieResources){
                if(walkieTalkieRes != null && walkieTalkieRes.equalsLanguage(resource)){   //magi.212: an unset slot is null
                    found = true;
                    break;
                }
            }
            if(!found){
                DictionaryTranslator.unloadDictionary(resource);
            }
        }
        languageResourcesIndicator.setResourceTypeLoadStatus(LanguageResourcesIndicator.ResourceType.TRANSLATION_DICTIONARY, false);
    }

    private void performLoadLanguageResources(@NonNull CustomLocale srcLang, @NonNull CustomLocale tgtLang, Global.RTranslatorMode rtranslatorMode) throws Exception {
        Log.d("language_resources", "Language loaded: "+srcLang.getLanguage());
        long time = System.currentTimeMillis();
        if(isMozillaEnabled(rtranslatorMode)){
            if (!srcLang.getLanguage().equals("en")) {
                BergamotTranslator.loadModelIntoCache(global, srcLang);
            }
            if (!tgtLang.getLanguage().equals("en")) {
                BergamotTranslator.loadModelIntoCache(global, tgtLang);
            }
        }
        if(useTranslationDictionaries){   //never: the word dictionaries are not used (no Nepali); one-word LID goes on with Lingua / FastText
            if (!srcLang.getISO3Language().equals("eng")) {
                DictionaryTranslator.loadDictionary(srcLang);
            }
            if (!tgtLang.getISO3Language().equals("eng")) {
                DictionaryTranslator.loadDictionary(tgtLang);
            }
        }
        if(useTatoeba){
            String langPairCode = srcLang.getISO3Language() + "-" + tgtLang.getISO3Language();
            if(!tatoebaLinks.containsKey(langPairCode)){
                //the map keeps the app's codes ("jpn-nep"), the database is asked with Tatoeba's (Nepali is npi there)
                LinksData.DataMap links = tatoebaDb.getLinkData(tatoebaCode(srcLang), tatoebaCode(tgtLang));
                tatoebaLinks.put(
                        langPairCode,
                        links
                );
            }
        }
        //load of lingua resources for language detection in walkieTalkie mode
        if(rtranslatorMode == Global.RTranslatorMode.WALKIE_TALKIE_MODE) {
            synchronized (linguaLock) {
                //the same pair again (start-up, screen changes and settings call this several times): the detector
                //already built for it is kept (a rebuild took ~0.5 s on the Pixel 10 Pro XL, five times at start-up)
                String pair = linguaPairKey(srcLang, tgtLang);
                if (linguaLanguageDetector == null || !pair.equals(linguaPair)) {
                    if(linguaLanguageDetector != null) linguaLanguageDetector.unloadLanguageModels();
                    linguaLanguageDetector = buildDetectorFromLocales(new CustomLocale[]{srcLang, tgtLang});
                    linguaPair = pair;
                }
            }
        }
        Log.d("performance_resources", "Resources loaded in: "+(System.currentTimeMillis()-time));
    }

    /** the languages the current detector was built for (order-free: the detector is symmetric) */
    private String linguaPair = null;

    static String linguaPairKey(CustomLocale a, CustomLocale b) {
        String x = a.getISO3Language(), y = b.getISO3Language();
        return x.compareTo(y) <= 0 ? x + "|" + y : y + "|" + x;
    }

    private static LanguageDetector buildDetectorFromLocales(CustomLocale[] locales) {
        List<IsoCode639_3> linguaIsoCodes = new ArrayList<>();

        // Map and filter valid 3-letter enum mappings
        for (CustomLocale locale : locales) {
            try {
                // Explicitly fetching the 3-letter ISO code string
                String upperCaseLanguage = locale.getISO3Language().toUpperCase(Locale.ROOT);
                IsoCode639_3 code = IsoCode639_3.valueOf(upperCaseLanguage);

                // Prevent duplicate entries in our config list
                if (!linguaIsoCodes.contains(code)) {
                    linguaIsoCodes.add(code);
                }
            } catch (MissingResourceException | IllegalArgumentException e) {
                // MissingResourceException: thrown if Java/Android lacks a 3-letter map for the locale
                // IllegalArgumentException: thrown if the code isn't supported by Lingua
                // Both are skipped safely to prevent runtime crashes
            }
        }

        // Validate constraint (Lingua requires at least 2 languages to build)
        if (linguaIsoCodes.size() >= 2) {
            IsoCode639_3[] codesArray = linguaIsoCodes.toArray(new IsoCode639_3[0]);
            return LanguageDetectorBuilder
                    .fromIsoCodes639_3(codesArray)
                    .build();
        }

        return null; // Fallback if an adequate language pool couldn't be formed
    }

    private boolean isMozillaEnabled(Global.RTranslatorMode rtranslatorMode){
        return useMozillaForTranslation || ((rtranslatorMode == Global.RTranslatorMode.WALKIE_TALKIE_MODE || rtranslatorMode == Global.RTranslatorMode.CONVERSATION_MODE) && useMozillaForVoiceTranslation);
    }
}
