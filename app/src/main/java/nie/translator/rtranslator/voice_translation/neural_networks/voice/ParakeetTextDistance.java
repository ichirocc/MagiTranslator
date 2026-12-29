package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** Plain Java, so that what compares two recognised texts runs on a PC. */
final class ParakeetTextDistance {
    private ParakeetTextDistance() {}

    /** characters that differ between two texts (edit distance), punctuation and spaces left out */
    static int of(String a, String b) {
        a = a.replaceAll("[\\s、。，．,.!?！？「」]", "");
        b = b.replaceAll("[\\s、。，．,.!?！？「」]", "");
        int[] prev = new int[b.length() + 1], cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++)
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }
}
