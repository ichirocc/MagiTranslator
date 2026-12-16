// Modified for MagiTranslator by the MagiTranslator contributors (2026); the changes are in the git history.
package nie.translator.rtranslator.voice_translation.neural_networks.translation;

import androidx.annotation.Nullable;

import java.util.Objects;

import nie.translator.rtranslator.tools.CustomLocale;
import nie.translator.rtranslator.tools.TextTools;

// Errors: the native library raises a Java RuntimeException (e.g. a dictionary that cannot be opened) instead of
// aborting the process; a word that is not found returns null / false.
public class DictionaryTranslator {
    //Used to load BergamotTranslator.cpp with bergamot library on application startup
    static {
        nie.translator.rtranslator.tools.NativeLibs.load("dictionary_translator_interface");
    }

    public static void initializeService(String dbPath){
        initializeServiceNative(dbPath);
    }

    public static void loadDictionary(CustomLocale lang){
        String langCode = convertToMacroLanguage(lang).getISO3Language();
        if(!Objects.equals(langCode, "eng")) {
            loadDictionaryNative(langCode);
        }
    }

    public static void unloadDictionary(CustomLocale lang){
        unloadDictionaryNative(convertToMacroLanguage(lang).getISO3Language());
    }

    @Nullable
    public static String[] translateWord(String word, CustomLocale srcLang, CustomLocale tgtLang){
        long time = System.currentTimeMillis();
        String normalizedWord = TextTools.normalizeText(word);
        srcLang = convertToMacroLanguage(srcLang);
        tgtLang = convertToMacroLanguage(tgtLang);
        String[] result;
        try {
            result = translateWordNative(normalizedWord, srcLang.getISO3Language(), tgtLang.getISO3Language());
        } catch (RuntimeException notLoaded) {
            //the Rust library throws for a dictionary that is not loaded (the C++ one returned nothing): no translation
            android.util.Log.w("dict", "no dictionary: " + notLoaded.getMessage());
            result = null;
        }
        if(result != null) {
            for (int i = 0; i < result.length; i++) {
                result[i] = TextTools.capitalizeFirstLetter(result[i], tgtLang);
            }
        }
        android.util.Log.i("dict_performance", "dictionary translation done in: " + (System.currentTimeMillis()-time) + "ms");
        return result;
    }

    public static boolean containsWord(String word, CustomLocale lang){
        long time = System.currentTimeMillis();
        lang = convertToMacroLanguage(lang);
        boolean result;
        try {
            result = containsWordNative(word, lang.getISO3Language());
        } catch (RuntimeException notLoaded) {
            //"Missing loaded dict: nep" (device log, magi.27) made language detection give up for the whole utterance:
            //a dictionary that is not loaded just does not contain the word
            result = false;
        }
        android.util.Log.i("dict_performance", "dictionary search done in: " + (System.currentTimeMillis()-time) + "ms");
        return result;
    }

    private static CustomLocale convertToMacroLanguage(CustomLocale lang) {
        if(lang == null) return null;
        String langCode = lang.getISO3Language();

        // Convert to lowercase to ensure the check is case-insensitive
        switch (langCode.toLowerCase(java.util.Locale.ROOT)) {   //magi.212: not the default locale (Turkish i)

            // Chinese (zho)
            case "cmn": case "cjy": case "czh": case "gan":
            case "hsn": case "wuu": case "hak":
                return new CustomLocale("zho");

            // Persian (fas)
            case "pes": case "prs":
                return new CustomLocale("fas");

            // Malay (msa)
            case "zsm": case "meo": case "vkt": case "mfa":
                return new CustomLocale("msa");

            // Arabic (ara)
            case "arb": case "arz": case "apc": case "acm":
            case "afb": case "ary":
                return new CustomLocale("ara");

            // Norwegian (nor)
            case "nob":
                return new CustomLocale("nor");

            // Serbo-Croatian (hbs)
            case "srp": case "hrv": case "bos":
                return new CustomLocale("hbs");

            // Kurdish (kur)
            case "kmr":
                return new CustomLocale("kur");

            // Default: return the original code if no match is found
            default:
                return lang;
        }
    }



    public static void cleanup(){
        cleanupNative();
    }

    private static native void initializeServiceNative(String dbPath);

    private static native void loadDictionaryNative(String lang);

    private static native void unloadDictionaryNative(String lang);

    @Nullable
    private static native String[] translateWordNative(String word, String srcLang, String tgtLang);

    private static native boolean containsWordNative(String word, String lang);

    private static native void cleanupNative();
}
