package nie.translator.rtranslator.settings;

import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.416: the settings are four screens, one XML file each (res/xml/preferences*.xml), shown by one SettingsFragment.
 * Plain Java, run from the repository root, read from the sources as FlagDefaultsTest does. What can only go wrong on
 * the phone (a crash when a screen opens, a default never written) is checked here:
 *  - a key is in exactly one file (two rows of one key in two screens would each write the value);
 *  - an android:dependency names a row of the same file (androidx throws when the screen attaches otherwise);
 *  - every file is listed in FlagDefaults.XML (the defaults and the reset) and has a screen in SettingsFragment.xmlOf;
 *  - SettingsFragment and the preference classes use the result of findPreference only behind a null check (a row is
 *    on one screen only, the handlers run on every screen);
 *  - the rows AdoptedFlags holds are in no file, and are still held;
 *  - the key that was on the screen at magi.415 and is neither in a file nor held by AdoptedFlags: none;
 *  - the first screen stays short; the delete rows are not on it; the advanced screen stays short, the trials have their screen;
 *  - every value of the colour setting has its overlay style and its colours in both colour files.
 */
public class SettingsScreensTest {
    static int fail = 0;

    static void check(boolean ok, String what) {
        if (ok) System.out.println("ok   " + what);
        else { fail++; System.out.println("FAIL " + what); }
    }

    static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    static final String XML_DIR = "app/src/main/res/xml";
    static final String SETTINGS = "app/src/main/java/nie/translator/rtranslator/settings/";

    /** the keys the one settings file had at magi.415 (80 rows), to see that none is lost without being held */
    static final String[] MAGI_415 = {
            "exitApp", "resetFlags", "deleteAllData", "theme", "fontScale", "modelsManager", "userDictionaryImport", "userDictionaryImportUrl",
            "userDictionaryDelete", "micSensibilitySetting", "conversationMode", "earlySourceBubble", "instantRow", "instantRowText",
            "micNoiseSuppressor", "screenOffStop", "markRecognition", "parakeetJa", "parakeetNameBoost", "asrContextTerms", "jaTransferContext",
            "plamoBusyLastTurn", "plamoTightJaCap", "plamoViDraft", "plamoShortHistory", "parakeetCtcCheck", "gateDenoised", "sceneControl",
            "asrTopicTerms", "asrCompareTail", "parakeetNative", "parakeetParallel", "parakeetFirstDual", "dualGuard", "speculateAsr",
            "speculateStabilityLog", "latencyGuards", "countingFix", "parakeetTailPad", "micVoiceRecognition", "micBeamform",
            "recognitionNameHints", "asrReplacements", "geminiJaAsr", "androidJaAsr", "asrCompareJa", "abCompareAsr", "abCompareTranslation",
            "abCompareMic", "geminiViAsr", "geminiAudioPrep", "nanoJaNe", "jaFixDraft", "nanoJaVi", "languagesNNQualityLow",
            "languagesQualityLow", "language", "tts", "cpuSplitLanes", "cpuCores", "cpuThreads", "cpuDecoderThreads", "cpuAdaptiveShare",
            "cpuThreadBudget", "geluNeon", "npuEncoder", "npuStage1", "logConversationText", "saveRecognitionAudio", "sceneLog", "showLog",
            "genAiSpeechProbe", "androidAsrProbe", "nanoFixProbe", "nanoJaNeProbe", "ShowOriginalTranscriptionMsgPreference", "BeamSizeSetting",
            "SpeechTimeoutSetting", "PrevVoiceDurationSetting",
    };

    /** key -> the attributes of its row, for one file (comments left out) */
    static Map<String, String> rows(String xml) {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher e = Pattern.compile("<([\\w.]+)\\s([^>]*?)/?>").matcher(xml.replaceAll("(?s)<!--.*?-->", ""));
        while (e.find()) {
            Matcher k = Pattern.compile("android:key=\"([^\"]+)\"").matcher(e.group(2));
            if (k.find()) out.put(k.group(1), e.group(2));
        }
        return out;
    }

    static List<String> literals(String src, String name) {
        int i = src.indexOf(name + " = {");
        if (i < 0) throw new IllegalStateException(name + " not found");
        String b = src.substring(i, src.indexOf("};", i)).replaceAll("//[^\n]*", "");
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("\"([^\"]+)\"").matcher(b);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    /** the findPreference results of a source that are used without a null check: "variable (line)" */
    public static List<String> unguarded(String src) {
        List<String> out = new ArrayList<>();
        String[] lines = src.split("\n");
        Pattern assign = Pattern.compile("\\b(\\w+)\\s*=\\s*(?:\\([\\w.]+\\)\\s*)?findPreference\\(");
        for (int i = 0; i < lines.length; i++) {
            Matcher a = assign.matcher(lines[i]);
            if (!a.find()) {
                //not kept in a variable: the call itself must not be dereferenced
                if (Pattern.compile("findPreference\\([^)]*\\)\\s*\\)?\\s*\\.").matcher(lines[i]).find()) out.add("call (line " + (i + 1) + ")");
                continue;
            }
            String v = a.group(1);
            Pattern use = Pattern.compile("(?<![\\w.])" + Pattern.quote(v) + "\\.");
            Pattern guard = Pattern.compile("\\b" + Pattern.quote(v) + "\\s*!=\\s*null");
            //the uses in the lines after the lookup, up to the next lookup into the same variable or 40 lines
            for (int j = i + 1; j < Math.min(lines.length, i + 40); j++) {
                if (assign.matcher(lines[j]).find() && lines[j].contains(v + " =")) break;
                if (guard.matcher(lines[j]).find()) break;          //guarded from here on (an if block or a one-line if)
                if (use.matcher(lines[j]).find()) { out.add(v + " (line " + (j + 1) + ")"); break; }
            }
        }
        return out;
    }

    public static void main(String[] args) throws Exception {
        Map<String, Map<String, String>> files = new TreeMap<>();
        try (DirectoryStream<Path> d = Files.newDirectoryStream(Paths.get(XML_DIR), "preferences*.xml")) {
            for (Path f : d) files.put(f.getFileName().toString().replace(".xml", ""), rows(read(f.toString())));
        }
        check(files.size() == 5 && files.containsKey("preferences") && files.containsKey("preferences_advanced") && files.containsKey("preferences_trials"), "settings files found: " + files.keySet());

        // a key is in exactly one file
        Map<String, String> where = new LinkedHashMap<>();
        List<String> twice = new ArrayList<>();
        for (Map.Entry<String, Map<String, String>> f : files.entrySet())
            for (String k : f.getValue().keySet()) if (where.put(k, f.getKey()) != null) twice.add(k);
        check(twice.isEmpty(), "a key is in one file only" + (twice.isEmpty() ? "" : ": twice " + twice));

        // a dependency names a row of the same file
        List<String> lost = lostDependencies(files);
        int deps = 0;
        for (Map<String, String> f : files.values()) for (String r : f.values()) if (r.contains("android:dependency=")) deps++;
        check(lost.isEmpty() && deps >= 1, deps + " dependencies, each on a row of the same file" + (lost.isEmpty() ? "" : ": not there " + lost));
        //12-25: parakeetFirstDual is always on and speculateStabilityLog held off, so speculateAsr depends on nothing shown
        check(dep(files, "speculateAsr") == null && "instantRow".equals(dep(files, "instantRowText")),
                "the chain instantRow > instantRowText is kept; speculateAsr has no parent left");
        // the check itself: a dependency on a row of another file, or on a row that is gone, is found
        Map<String, Map<String, String>> two = new TreeMap<>();
        two.put("a", rows("<X android:key=\"parent\" />\n<X android:key=\"gone\" android:dependency=\"parakeetJa\" />"));
        two.put("b", rows("<X android:key=\"child\" android:dependency=\"parent\" />"));
        check(lostDependencies(two).size() == 2, "the check finds a dependency across files and one on a removed row");

        // every file is in FlagDefaults.XML and in SettingsFragment.xmlOf
        String fd = read(SETTINGS + "FlagDefaults.java"), sf = read(SETTINGS + "SettingsFragment.java"), af = read(SETTINGS + "AdoptedFlags.java");
        Set<String> inDefaults = new LinkedHashSet<>(), inFragment = new LinkedHashSet<>();
        Matcher x = Pattern.compile("R\\.xml\\.(\\w+)").matcher(fd.substring(fd.indexOf("XML = {"), fd.indexOf("};", fd.indexOf("XML = {"))));
        while (x.find()) inDefaults.add(x.group(1));
        x = Pattern.compile("R\\.xml\\.(\\w+)").matcher(sf.substring(sf.indexOf("static int xmlOf("), sf.indexOf("static int titleOf(")));
        while (x.find()) inFragment.add(x.group(1));
        check(inDefaults.equals(files.keySet()), "FlagDefaults.XML lists every settings file (defaults, reset): " + inDefaults);
        check(inFragment.equals(files.keySet()), "SettingsFragment.xmlOf has a screen for every settings file: " + inFragment);
        check(fd.contains("writeDefaults(context);") && !fd.contains("setDefaultValues(context, R.xml.preferences,"), "reset() applies the defaults of all the files");
        check(sf.contains("addPreferencesFromResource(xmlOf(screen()))") && !sf.contains("addPreferencesFromResource(R.xml."), "the fragment loads the file of its screen");

        // SettingsFragment.DEPENDENCIES greys the rows by hand: it has every android:dependency, and a line names rows of one file
        Map<String, List<String>> parents = new LinkedHashMap<>();
        int from = sf.indexOf("DEPENDENCIES = {{");
        for (String line : sf.substring(from, sf.indexOf("}};", from)).split("\\}")) {
            List<String> keys = new ArrayList<>();
            Matcher k = Pattern.compile("\"(\\w+)\"").matcher(line);
            while (k.find()) keys.add(k.group(1));
            parents.put(keys.get(0), keys.subList(1, keys.size()));
        }
        List<String> off = new ArrayList<>();
        for (Map<String, String> f : files.values())
            for (String k : f.keySet()) {
                List<String> of = parents.getOrDefault(k, new ArrayList<>());
                if (dep(files, k) != null && !of.contains(dep(files, k)) || !f.keySet().containsAll(of)) off.add(k + " -> " + of);
            }
        check(off.isEmpty() && parents.size() == deps, "SettingsFragment.DEPENDENCIES has the " + deps + " dependencies" + (off.isEmpty() ? "" : ": not the same " + off));

        // magi.513: a touch mark of a fixed colour does not show in one of the two themes
        List<String> fixedRipple = new ArrayList<>();
        for (String dir : new String[]{"layout", "values", "values-night"})
            try (DirectoryStream<Path> d = Files.newDirectoryStream(Paths.get("app/src/main/res/" + dir), "*.xml")) {
                for (Path f : d) if (Pattern.compile("rippleColor(?:=\"|\">)#").matcher(read(f.toString())).find()) fixedRipple.add(f.getFileName().toString());
            }
        check(fixedRipple.isEmpty(), "every rippleColor follows the theme" + (fixedRipple.isEmpty() ? "" : ": fixed in " + fixedRipple));

        // findPreference results are used behind a null check
        List<String> bare = new ArrayList<>();
        for (String name : new String[]{"SettingsFragment", "AdoptedFlags", "SupportLanguagesQuality", "SupportTtsQualityPreference", "ShowOriginalTranscriptionMsgPreference", "LanguagePreference", "SeekBarPreference", "ThemePreference"}) {
            for (String u : unguarded(read(SETTINGS + name + ".java"))) bare.add(name + ": " + u);
        }
        check(bare.isEmpty(), "findPreference results are used behind a null check" + (bare.isEmpty() ? "" : ": " + bare));
        check(unguarded("        Preference p = findPreference(\"x\");\n        p.setVisible(false);\n").size() == 1
                        && unguarded("        Preference p = findPreference(\"x\");\n        if (p != null) p.setVisible(false);\n").isEmpty()
                        && unguarded("        ((Foo) findPreference(\"x\")).go();\n").size() == 1,
                "the check finds an unguarded use");
        check(!sf.contains("getLanguagePreference().") , "the language row is not reached from the fragment without a check");
        for (String name : new String[]{"SupportLanguagesQuality", "SupportTtsQualityPreference"}) {
            String src = read(SETTINGS + name + ".java");
            check(src.contains("if (fragment.getLanguagePreference() != null) fragment.getLanguagePreference().initializeLanguagesList();")
                    && src.split("getLanguagePreference\\(\\)\\.", -1).length == 2, name + " reaches the language row behind a null check");
        }

        // the rows AdoptedFlags holds: in no file, still held; nothing else lost since magi.415
        List<String> alwaysOn = literals(af, "ALWAYS_ON");
        Set<String> held = new LinkedHashSet<>(alwaysOn);
        String hb = af.substring(af.indexOf("HIDDEN = {"), af.indexOf("};", af.indexOf("HIDDEN = {"))).replaceAll("//[^\n]*", "");
        Matcher h = Pattern.compile("\\{\\s*\"([^\"]+)\"\\s*,\\s*(null|true|false)\\s*\\}").matcher(hb);
        while (h.find()) held.add(h.group(1));
        //12-25 settings review (owner's card): +14 always on, +8 held off, +4 rows taken off with their stored values
        check(alwaysOn.size() == 32 && held.size() == 57, "AdoptedFlags holds 32 always-on and 25 retired keys: " + held.size());
        List<String> shown = new ArrayList<>(), gone = new ArrayList<>();
        for (String k : held) if (where.containsKey(k)) shown.add(k);
        for (String k : MAGI_415) if (!where.containsKey(k) && !held.contains(k)) gone.add(k);
        check(shown.isEmpty(), "the held rows are in no settings file" + (shown.isEmpty() ? "" : ": " + shown));
        check(MAGI_415.length == 79 && gone.isEmpty(), "every magi.415 key has a row or is held by AdoptedFlags" + (gone.isEmpty() ? "" : ": lost " + gone));
        List<String> keys = literals(fd, "KEYS");
        List<String> heldInKeys = new ArrayList<>(keys);
        heldInKeys.retainAll(held);
        check(heldInKeys.isEmpty(), "FlagDefaults.KEYS names no held key" + (heldInKeys.isEmpty() ? "" : ": " + heldInKeys));
        check(af.contains("for (String k : ALWAYS_ON) {") && af.contains("e.putBoolean(k, true)") && af.contains("e.putBoolean((String) h[0], (Boolean) h[1])"), "AdoptedFlags.apply still sets the held values");
        //12-29 (the owner's card): with the screen off it goes on listening in silence; the old default, stored on every phone, is changed one time
        check(files.get("preferences").get("screenOffStop").contains("android:defaultValue=\"0\"")
                && read("app/src/main/java/nie/translator/rtranslator/voice_translation/VoiceTranslationService.java").contains("getString(KEY_SCREEN_OFF_STOP, \"0\")")
                && af.contains("if (!sp.getBoolean(ON_ONCE_DONE + SCREEN_OFF_STOP, false))") && af.contains("OLD_SCREEN_OFF_STOP = \"30\""), "recording does not stop with the screen off unless a time is chosen");

        // where the rows are
        Map<String, String> first = files.get("preferences"), adv = files.get("preferences_advanced"), words = files.get("preferences_words");
        check(first.size() <= 16, "the first screen has " + first.size() + " rows (16 at most)");
        for (String k : new String[]{"conversationMode", "micSensibilitySetting", "SpeechTimeoutSetting", "screenOffStop", "language", "theme", "fontScale", "modelsManager", "exitApp", "nanoJaVi", "openWords", "openDisplay", "openAdvanced", "openLicenses"})
            check(first.containsKey(k), k + " is on the first screen");
        for (String k : new String[]{"deleteAllData", "userDictionaryDelete", "resetFlags"}) check(!first.containsKey(k), k + " is not on the first screen");
        //12-25 settings review: the advanced screen keeps what is used day to day; the switches not measured yet are on
        //the trial screen, opened from the advanced one, next to the reset
        Map<String, String> trials = files.get("preferences_trials");
        for (String k : new String[]{"showLog", "nanoJaNe", "geminiViAsr", "photoOrder", "photoOverlay", "openTrials", "resetFlags", "deleteAllData"})
            check(adv.containsKey(k), k + " is on the advanced screen");
        check(adv.size() <= 14, "the advanced screen has " + adv.size() + " rows (14 at most)");
        for (String k : new String[]{"micBeamform", "tvSkip", "rustMic", "rustMicUnprocessed", "gateDenoised", "speakerSplit", "speakerColors", "speakerColor3", "speakerColor4", "speakerLanguage", "speculateAsr", "endAtSentence", "micSteadyCut", "latencyGuards", "dualGuard", "voiceQueueDropStale", "numberRepair", "plamoShortHistory", "cpuThreadBudget"})
            check(trials.containsKey(k), k + " is on the trial screen");
        check(trials.size() == 59 && !trials.containsKey("kaggleTrial") && trials.containsKey("photoSecond") && trials.containsKey("photoList") && trials.containsKey("clauseDraft") && trials.containsKey("plamoTpuRead") && trials.containsKey("recordCards") && trials.containsKey("reviewBox") && trials.containsKey("talkStage") && trials.containsKey("photoGuide") && trials.containsKey("photoAutoShutter") && !trials.containsKey("parakeetCtcCheck") && !trials.containsKey("capPartJoin") && !trials.containsKey("bigTr") && first.containsKey("openBigTr") && trials.containsKey("midSentenceCut") && trials.containsKey("partVoiceCheck") && !trials.containsKey("whisperOnDemand") && trials.containsKey("vietAsrScoreFloor") && trials.containsKey("viBothDoubtful") && !trials.containsKey("parakeetTpu") && trials.containsKey("safetyCheck") && trials.containsKey("speakerTpu") && trials.containsKey("asrDoubt") && trials.containsKey("modelSwap") && trials.containsKey("noiseGuard") && trials.containsKey("thermalProfile") && trials.containsKey("photoGrid") && trials.containsKey("plamoThreadsCompare") && trials.containsKey("plamoColdNoHistory") && trials.containsKey("plamoLongHistory") && trials.containsKey("capWholeNow") && trials.containsKey("rustFlowShadow") && trials.containsKey("plamoReadAhead") && trials.containsKey("tpuBench") && trials.containsKey("coordinator") && trials.containsKey("nanoCompare") && trials.containsKey("speedBench") && trials.containsKey("gpuEncoderBench") && trials.containsKey("rustText") && trials.containsKey("rustTextCompare"), "the trial screen has 33 switches and the four measurements: " + trials.size());
        check(sf.contains("openScreenOnClick(\"openTrials\", SCREEN_TRIALS)"), "the trial screen is opened from its row");
        String advXml = read(XML_DIR + "/preferences_advanced.xml");
        int g0 = advXml.indexOf("settings_section_gemini"), g1 = advXml.indexOf("settings_section_hearing");
        check(g0 > 0 && g1 > g0 && advXml.indexOf("settings_gemini_note") > g0 && advXml.indexOf("settings_gemini_note") < g1
                        && advXml.indexOf("android:key=\"nanoJaNe\"") < g1 && advXml.indexOf("android:key=\"geminiViAsr\"") < g1,
                "the Gemini switches are in their own group, under the note that nothing leaves the device");
        check(adv.containsKey("deleteAllData") && adv.get("deleteAllData").contains("@layout/preference_warn")
                && words.containsKey("userDictionaryDelete") && words.get("userDictionaryDelete").contains("@layout/preference_warn"), "the delete rows are marked");
        check(sf.contains("R.string.user_dictionary_delete_confirm") && sf.indexOf("R.string.user_dictionary_delete_confirm") < sf.indexOf("UserDictionary.deleteAll("),
                "the dictionaries are deleted only after the confirmation");
        check(held.contains("languagesNNQualityLow") && held.contains("BeamSizeSetting") && hb.contains("{\"BeamSizeSetting\", null}")
                && first.get("SpeechTimeoutSetting").contains("preference_seekbar"), "languagesNNQualityLow held off, BeamSizeSetting keeps its stored value; the speech timeout is a slider");

        // the colour setting: values <-> overlay styles <-> colours in both themes
        String strings = read("app/src/main/res/values/strings.xml"), styles = read("app/src/main/res/values/styles.xml");
        String day = read("app/src/main/res/values/colors.xml"), night = read("app/src/main/res/values-night/colors.xml");
        String ap = read("app/src/main/java/nie/translator/rtranslator/tools/gui/AccentPalette.java");
        int v0 = strings.indexOf("<string-array name=\"accent_palette_values\"");
        check(v0 >= 0, "accent_palette_values found");
        List<String> values = new ArrayList<>();
        Matcher it = Pattern.compile("<item>([^<]+)</item>").matcher(strings.substring(v0, strings.indexOf("</string-array>", v0)));
        while (it.find()) values.add(it.group(1));
        check(values.size() >= 2 && values.get(0).equals("tsuzuki") && first.get("accentPalette").contains("android:defaultValue=\"tsuzuki\"") && ap.contains("DEFAULT = \"tsuzuki\""),
                "the default colour pair is the first value in the list, the file and the class: " + values);
        List<String> missing = new ArrayList<>();
        for (String v : values) {
            if (v.equals("tsuzuki")) continue;
            String style = "MagiPalette" + Character.toUpperCase(v.charAt(0)) + v.substring(1);
            if (!styles.contains("<style name=\"" + style + "\"")) missing.add(style);
            if (!ap.contains("case \"" + v + "\": return R.style." + style + ";")) missing.add("AccentPalette case " + v);
            for (String role : new String[]{"_a", "_on_a", "_a_text", "_a_soft", "_b", "_on_b", "_b_text", "_b_soft"}) {
                String c = "<color name=\"pal_" + v + role + "\">";
                if (!day.contains(c)) missing.add("values " + c);
                if (!night.contains(c)) missing.add("values-night " + c);
                if (!styles.contains("@color/pal_" + v + role + "<")) missing.add(style + " does not use pal_" + v + role);
            }
        }
        check(missing.isEmpty(), "every colour pair has its overlay, its case and its 8 colours in both themes" + (missing.isEmpty() ? "" : ": " + missing));
        for (String name : new String[]{"values/strings.xml", "values-ja/strings.xml"}) {
            String s = read("app/src/main/res/" + name);
            int e0 = s.indexOf("<string-array name=\"accent_palette_entries\"");
            int n = e0 < 0 ? -1 : s.substring(e0, s.indexOf("</string-array>", e0)).split("<item>", -1).length - 1;
            check(n == values.size(), name + ": as many colour names as values (" + n + ")");
        }
        String ga = read("app/src/main/java/nie/translator/rtranslator/GeneralActivity.java");
        check(ga.contains("onApplyThemeResource") && ga.contains("AccentPalette.overlay(accentPalette)") && ga.contains("AccentPalette.of(base)"), "GeneralActivity lays the pair over its theme");

        //magi.509: nothing is read aloud (tts_enabled=false): the first setup and the other wordings do not promise it
        if (read("app/src/main/res/values/bools.xml").contains("name=\"tts_enabled\">false<"))
            for (String f : new String[]{"values", "values-ja"}) {
                String texts = read("app/src/main/res/" + f + "/strings.xml");
                for (String name : new String[]{"description_fragment_setup", "alternatives_searching", "alternatives_choose"}) {
                    Matcher m = Pattern.compile("<string name=\"" + name + "\">(.*?)</string>", Pattern.DOTALL).matcher(texts);
                    check(m.find() && !m.group(1).contains("読み上げ") && !m.group(1).contains("aloud"), f + "/" + name + " does not speak of reading aloud");
                }
            }
        if (fail > 0) { System.out.println(fail + " FAILED"); System.exit(1); }
        System.out.println("SettingsScreensTest: all passed");
    }

    /** "row -> target (file)" for every android:dependency whose target is not a row of the same file */
    static List<String> lostDependencies(Map<String, Map<String, String>> files) {
        List<String> lost = new ArrayList<>();
        for (Map.Entry<String, Map<String, String>> f : files.entrySet())
            for (Map.Entry<String, String> r : f.getValue().entrySet()) {
                Matcher m = Pattern.compile("android:dependency=\"([^\"]+)\"").matcher(r.getValue());
                if (m.find() && !f.getValue().containsKey(m.group(1))) lost.add(r.getKey() + " -> " + m.group(1) + " (" + f.getKey() + ")");
            }
        return lost;
    }

    static String dep(Map<String, Map<String, String>> files, String key) {
        for (Map<String, String> f : files.values()) {
            String r = f.get(key);
            if (r == null) continue;
            Matcher m = Pattern.compile("android:dependency=\"([^\"]+)\"").matcher(r);
            return m.find() ? m.group(1) : null;
        }
        return null;
    }
}
