package nie.translator.rtranslator.jane;

import java.util.regex.Pattern;

/** How often the phrase book answered a Japanese sentence, and what the ones it did not answer were like. Counts only, no text. */
public final class PhraseCount {
    private PhraseCount() {}

    private static final String[] WHY = {"2文以上か40字超", "名前あり", "くだけた短い形", "定型文に語が足されている", "ほか"};
    private static final Pattern NAME = Patterns.of("(?:さん|さま|様|くん|ちゃん)(?!方)"), RESIDENT = Patterns.of("(?:利用者|皆|看護師|お母|お父|おばあ|おじい|お疲れ)(?:さん|さま|様)");
    private static final Pattern CASUAL = Patterns.of("(?:(?<!です|ます|でした|ました|ません|でしょう)か?[?？]|[てで]|よ|ね|の)[。！!?？\\s]*$"), POLITE = Patterns.of("(?:です|ます|ました|でした|ません|ください|でしょう)(?:か|よ|ね|よね)?[。！!?？\\s]*$");

    private static final int[][] counts = new int[2][2 + WHY.length];   // Nepali, Vietnamese: asked, answered, one for each reason

    public static void ne(PhraseBook book, String ja, boolean answered) { count(0, ja, answered, !answered && book != null && !book.examples().similar(ja, "ja", 1, 0.3).isEmpty()); }

    public static void vi(String ja, boolean answered) { count(1, ja, answered, false); }

    private static void count(int tgt, String ja, boolean answered, boolean holdsLine) {
        if (ja == null || ja.trim().isEmpty()) return;
        synchronized (counts) {
            counts[tgt][0]++;
            counts[tgt][answered ? 1 : 2 + why(ja.trim(), holdsLine)]++;
        }
    }

    static int why(String ja, boolean holdsLine) {
        if (ja.length() > 40 || ja.replaceFirst("[。！？!?\\s]+$", "").matches("(?s).*[。！？!?\\n].*")) return 0;
        if (NAME.matcher(RESIDENT.matcher(ja).replaceAll("")).find()) return 1;
        if (ja.length() <= 20 && CASUAL.matcher(ja).find() && !POLITE.matcher(ja).find()) return 2;
        return holdsLine ? 3 : 4;
    }

    /** for the log; null: no Japanese sentence yet */
    public static String line() {
        StringBuilder b = new StringBuilder();
        synchronized (counts) {
            for (int t = 0; t < 2; t++) {
                int[] c = counts[t];
                if (c[0] == 0) continue;
                b.append(b.length() == 0 ? "" : " / ").append(t == 0 ? "ネパール語" : "ベトナム語").append(' ').append(c[0]).append(" 文のうち ").append(c[1]).append(" 文に当たり");
                String left = "";
                for (int i = 0; i < WHY.length; i++) if (c[2 + i] > 0) left += (left.isEmpty() ? "" : "、") + WHY[i] + " " + c[2 + i];
                if (!left.isEmpty()) b.append("。外れ: ").append(left);
            }
        }
        return b.length() == 0 ? null : b.toString();
    }
}
