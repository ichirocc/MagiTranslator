package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import java.util.regex.Pattern;

/** Texts a speech model makes up on noise (collected while Whisper was the app's model; the patterns stop any model's text). */
public final class WhisperQuirks {
    private WhisperQuirks() {}

    /** magi.296: patterns of made-up texts (data: /jane/whisper_made_up.txt) */
    private static final java.util.List<Pattern> MADE_UP = loadMadeUp();

    private static java.util.List<Pattern> loadMadeUp() {
        java.util.List<Pattern> out = new java.util.ArrayList<>();
        try (java.io.InputStream in = WhisperQuirks.class.getResourceAsStream("/jane/whisper_made_up.txt")) {
            if (in == null) return out;
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
            for (String line; (line = r.readLine()) != null; ) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                try { out.add(Pattern.compile(line)); } catch (RuntimeException ignored) { }   //a broken line is skipped
            }
        } catch (java.io.IOException ignored) { }
        return out;
    }

    /** magi.296: whether the text has one of the made-up forms (the whole text is then dropped) */
    public static boolean madeUpText(String text) {
        if (text == null) return false;
        for (Pattern p : MADE_UP) if (p.matcher(text).find()) return true;
        return false;
    }
}
