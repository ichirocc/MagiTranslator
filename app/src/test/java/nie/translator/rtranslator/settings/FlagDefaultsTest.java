package nie.translator.rtranslator.settings;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * magi.378 (desk check of the A/B evaluations), plain Java, run from the repository root. The "reset the trial settings"
 * button (FlagDefaults.KEYS) had missed the 13 switches added since magi.221, and the config line of the log (Global,
 * what an A/B comparison groups the logs by) two of them. Read from the sources as ModelSourcesTest does:
 *  - every switch and list of the settings files is reset (KEYS), the user's own (KEPT) or AdoptedFlags' (always on / held);
 *  - KEYS and KEPT do not overlap and name only keys that exist;
 *  - every switch KEYS resets (not held by AdoptedFlags) is in the config line.
 * magi.416: the settings are several files (res/xml/preferences*.xml, one per screen): all of them are read. The rows
 * AdoptedFlags holds are no longer in the files (nor in KEYS); the count below is the switches that are left.
 */
public class FlagDefaultsTest {
    static int fail = 0;

    static void check(boolean ok, String what) {
        if (ok) System.out.println("ok   " + what);
        else { fail++; System.out.println("FAIL " + what); }
    }

    static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    /** the string literals of "NAME = { ... };" in a Java source, line comments left out */
    static List<String> literals(String src, String name) {
        int i = src.indexOf(name + " = {");
        if (i < 0) throw new IllegalStateException(name + " not found");
        String b = src.substring(i, src.indexOf("};", i)).replaceAll("//[^\n]*", "");
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("\"([^\"]+)\"").matcher(b);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    /** the keys not reset, kept nor adopted/held */
    static Set<String> uncovered(Set<String> screen, List<String> keys, List<String> kept, List<String> alwaysOn, Set<String> hidden) {
        Set<String> out = new LinkedHashSet<>(screen);
        out.removeAll(keys); out.removeAll(kept); out.removeAll(alwaysOn); out.removeAll(hidden);
        return out;
    }

    /** every settings file (res/xml/preferences*.xml), in name order, as one text */
    static String settingsXml() throws Exception {
        List<String> names = new ArrayList<>();
        try (java.nio.file.DirectoryStream<java.nio.file.Path> d = Files.newDirectoryStream(Paths.get("app/src/main/res/xml"), "preferences*.xml")) {
            for (java.nio.file.Path f : d) names.add(f.toString());
        }
        java.util.Collections.sort(names);
        StringBuilder b = new StringBuilder();
        for (String n : names) b.append(read(n)).append('\n');
        settingsFiles = names.size();
        return b.toString();
    }

    static int settingsFiles = 0;

    public static void main(String[] args) throws Exception {
        String xml = settingsXml();
        Set<String> switches = new LinkedHashSet<>(), lists = new LinkedHashSet<>(), all = new LinkedHashSet<>();
        Matcher e = Pattern.compile("<([\\w.]+)\\s([^>]*?)/?>").matcher(xml);
        while (e.find()) {
            Matcher k = Pattern.compile("android:key=\"([^\"]+)\"").matcher(e.group(2));
            if (!k.find()) continue;
            String tag = e.group(1).substring(e.group(1).lastIndexOf('.') + 1);
            all.add(k.group(1));
            if (tag.equals("SwitchPreference") || tag.equals("SwitchPreferenceCompat")) switches.add(k.group(1));
            if (tag.equals("ListPreference")) lists.add(k.group(1));
        }
        //magi.416: 33 switches and 6 lists are left (25 rows held by AdoptedFlags went out of the files); a file not read
        //or a group of rows lost shows here
        //12-25 settings review: 33 switches and 3 lists in 5 files (the measured ones are held by AdoptedFlags, the CPU lists
        //are held with their stored values)
        //12-30 settings review: 30 switches and 4 lists (42 rows more are held by AdoptedFlags)
        check(settingsFiles >= 5 && switches.size() == 30 && lists.size() == 4 && switches.contains("rustMic") && switches.contains("instantRow") && switches.contains("conversationMode"),
                "settings files read: " + settingsFiles + " files, " + switches.size() + " switches, " + lists.size() + " lists");

        String fd = read("app/src/main/java/nie/translator/rtranslator/settings/FlagDefaults.java");
        String af = read("app/src/main/java/nie/translator/rtranslator/settings/AdoptedFlags.java");
        List<String> keys = literals(fd, "KEYS"), kept = literals(fd, "KEPT"), alwaysOn = literals(af, "ALWAYS_ON");
        Map<String, String> hidden = new LinkedHashMap<>();
        String hb = af.substring(af.indexOf("HIDDEN = {"), af.indexOf("};", af.indexOf("HIDDEN = {"))).replaceAll("//[^\n]*", "");
        Matcher h = Pattern.compile("\\{\\s*\"([^\"]+)\"\\s*,\\s*(null|true|false)\\s*\\}").matcher(hb);
        while (h.find()) hidden.put(h.group(1), h.group(2));
        check(keys.contains("micBeamform") && kept.contains("sceneLog") && alwaysOn.contains("geluNeon") && hidden.containsKey("asrCompareJa") && hidden.containsKey("abCompareMic"),
                "lists read: KEYS " + keys.size() + ", KEPT " + kept.size() + ", ALWAYS_ON " + alwaysOn.size() + ", HIDDEN " + hidden.size());

        Set<String> screen = new LinkedHashSet<>(switches);
        screen.addAll(lists);
        Set<String> left = uncovered(screen, keys, kept, alwaysOn, hidden.keySet());
        check(left.isEmpty(), "every switch and list is reset, kept or adopted" + (left.isEmpty() ? "" : ": not in any " + left));
        // the check itself: a switch added to the screen and to no list is found
        Set<String> withNew = new LinkedHashSet<>(screen);
        withNew.add("someNewTrialSwitch");
        check(uncovered(withNew, keys, kept, alwaysOn, hidden.keySet()).contains("someNewTrialSwitch"), "a new switch in no list is found");

        Set<String> both = new LinkedHashSet<>(keys);
        both.retainAll(kept);
        check(both.isEmpty(), "KEYS and KEPT do not overlap" + (both.isEmpty() ? "" : ": " + both));
        List<String> stale = new ArrayList<>();
        for (String k : keys) if (!all.contains(k)) stale.add(k);
        for (String k : kept) if (!all.contains(k)) stale.add(k);
        check(stale.isEmpty(), "KEYS and KEPT name existing settings" + (stale.isEmpty() ? "" : ": not in the settings files " + stale));
        check(hidden.containsKey("sceneControl") && alwaysOn.contains("gateDenoised") && alwaysOn.contains("plamoShortHistory") && alwaysOn.contains("numberRepair"),
                "the magi.344-376 trial switches are always on");

        String g = read("app/src/main/java/nie/translator/rtranslator/Global.java");
        int c = g.indexOf("new StringBuilder(\"config\")");
        check(c >= 0, "Global's config line found");
        Set<String> config = new LinkedHashSet<>();
        Matcher q = Pattern.compile("\"([^\"]+)\"").matcher(g.substring(c, g.indexOf("})", c)));
        while (q.find()) config.add(q.group(1));
        List<String> unlogged = new ArrayList<>();
        for (String k : keys) {
            String held = hidden.get(k);
            if (switches.contains(k) && !"true".equals(held) && !"false".equals(held) && !config.contains(k)) unlogged.add(k);
        }
        check(unlogged.isEmpty(), "every reset switch is in the config line" + (unlogged.isEmpty() ? "" : ": missing " + unlogged));
        check(config.contains("jaTransferContext") && config.contains("plamoBusyLastTurn"), "magi.344 / magi.348 switches in the config line");

        //magi.432: jaPhrases / fixedTerms (merged always-on) have a switch, on by default, reset, logged and read by Translator
        String tr = read("app/src/main/java/nie/translator/rtranslator/voice_translation/neural_networks/translation/Translator.java");
        //12-25 settings review: adopted, always on (AdoptedFlags), no row; still logged and passed to the jane property
        for (String k : new String[]{"jaPhrases", "fixedTerms", "neRequests", "viWords"}) {   //magi.435: neRequests / viWords too
            check(!all.contains(k) && alwaysOn.contains(k) && !keys.contains(k) && config.contains(k)
                    && tr.contains("System.setProperty(\"jane." + k + "\"") && tr.contains(".getBoolean(\"" + k + "\", true)"),
                    k + ": always on, no row, logged and passed to the jane property");
        }

        //a switch turned on once on the phones that have the old default stored is on by default for a new one, and logged
        for (String k : literals(af, "ON_ONCE"))
            check(Pattern.compile("android:key=\"" + k + "\"\\s+android:defaultValue=\"true\"").matcher(xml).find() && keys.contains(k) && config.contains(k),
                    k + ": turned on once, on by default, reset and logged");
        check(alwaysOn.contains("photoOrder") && read("app/src/main/java/nie/translator/rtranslator/voice_translation/_text_translation/PhotoReader.java").contains("getBoolean(PhotoOrder.KEY, true)"),
                "photoOrder: on also where nothing is stored");
        check(alwaysOn.contains("photoOverlay") && read("app/src/main/java/nie/translator/rtranslator/voice_translation/_text_translation/TranslationFragment.java").contains("getBoolean(PhotoOverlay.KEY, true)"),
                "photoOverlay: on also where nothing is stored");
        check(alwaysOn.contains("myWordsSound") && read("app/src/main/java/nie/translator/rtranslator/voice_translation/neural_networks/voice/ParakeetJa.java").contains("getBoolean(KEY_MY_WORDS_SOUND, true)"),
                "myWordsSound: on also where nothing is stored");

        //geminiViAsr: a new install read false until a settings screen wrote the default of the file
        check(Pattern.compile("android:key=\"geminiViAsr\"\\s+android:defaultValue=\"true\"").matcher(xml).find() && g.contains("getBoolean(\"geminiViAsr\", true)")
                        && read("app/src/main/java/nie/translator/rtranslator/voice_translation/neural_networks/voice/GeminiJaAsr.kt").contains("KEY_VI, true)"),
                "geminiViAsr: on also where nothing is stored");
        //Gemini's answer is taken first, so with that default on VietASR was never asked for a Vietnamese part
        check(read("app/src/main/java/nie/translator/rtranslator/voice_translation/neural_networks/voice/GeminiJaAsr.kt").contains("l.code == \"vi\" && VietAsr.enabled(context)"),
                "geminiViAsr: gives way to VietASR once it is downloaded and on");

        if (fail > 0) { System.out.println(fail + " FAILED"); System.exit(1); }
        System.out.println("FlagDefaultsTest: all passed");
    }
}
