package nie.translator.rtranslator.jane;

/** A Japanese name in Latin letters, as Vietnamese writes it. */
public final class KanaRomaji {
    private KanaRomaji() {}

    private static final String[][] DIGRAPHS = {
            {"きゃ","kya"},{"きゅ","kyu"},{"きょ","kyo"},{"しゃ","sha"},{"しゅ","shu"},{"しょ","sho"},{"ちゃ","cha"},{"ちゅ","chu"},{"ちょ","cho"},
            {"にゃ","nya"},{"にゅ","nyu"},{"にょ","nyo"},{"ひゃ","hya"},{"ひゅ","hyu"},{"ひょ","hyo"},{"みゃ","mya"},{"みゅ","myu"},{"みょ","myo"},
            {"りゃ","rya"},{"りゅ","ryu"},{"りょ","ryo"},{"ぎゃ","gya"},{"ぎゅ","gyu"},{"ぎょ","gyo"},{"じゃ","ja"},{"じゅ","ju"},{"じょ","jo"},
            {"びゃ","bya"},{"びゅ","byu"},{"びょ","byo"},{"ぴゃ","pya"},{"ぴゅ","pyu"},{"ぴょ","pyo"}};
    private static final String KANA = "あいうえおかきくけこさしすせそたちつてとなにぬねのはひふへほまみむめもやゆよらりるれろわをんがぎぐげござじずぜぞだぢづでどばびぶべぼぱぴぷぺぽ";
    private static final String[] ROMA = {"a","i","u","e","o","ka","ki","ku","ke","ko","sa","shi","su","se","so","ta","chi","tsu","te","to",
            "na","ni","nu","ne","no","ha","hi","fu","he","ho","ma","mi","mu","me","mo","ya","yu","yo","ra","ri","ru","re","ro","wa","o","n",
            "ga","gi","gu","ge","go","za","ji","zu","ze","zo","da","ji","zu","de","do","ba","bi","bu","be","bo","pa","pi","pu","pe","po"};

    /** Hepburn without long marks (いとう -> Ito, おおしま -> Oshima), capitalised; null when not all kana. */
    public static String of(String kana) {
        if (kana == null || kana.isEmpty()) return null;
        StringBuilder h = new StringBuilder();
        for (char c : kana.toCharArray()) h.append(c >= 'ァ' && c <= 'ヶ' ? (char) (c - 0x60) : c);
        String s = h.toString();
        StringBuilder r = new StringBuilder();
        boolean geminate = false;
        for (int i = 0; i < s.length(); ) {
            char c = s.charAt(i);
            if (c == 'っ') { geminate = true; i++; continue; }
            if (c == 'ー') { i++; continue; }
            String syl = null;
            if (i + 1 < s.length()) for (String[] d : DIGRAPHS) if (s.startsWith(d[0], i)) { syl = d[1]; i += 2; break; }
            if (syl == null) {
                int k = KANA.indexOf(c);
                if (k < 0) return null;
                syl = ROMA[k];
                i++;
                //a long vowel (いとう, ゆうこ, おおしま) is not written; 井上 いのうえ keeps its う (a vowel follows)
                char next = i < s.length() ? s.charAt(i) : 0;
                boolean vowelNext = next != 0 && "あいうえお".indexOf(next) >= 0;
                int len = r.length();
                char prev = len == 0 ? 0 : r.charAt(len - 1);
                if (!vowelNext && ((c == 'う' && (prev == 'o' || prev == 'u')) || (c == 'お' && prev == 'o'))) continue;
            }
            if (geminate) { r.append(syl.startsWith("ch") ? 't' : syl.charAt(0)); geminate = false; }
            r.append(syl);
        }
        String out = r.toString();
        return out.isEmpty() ? null : Character.toUpperCase(out.charAt(0)) + out.substring(1);
    }
}
