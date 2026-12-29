package nie.translator.rtranslator.voice_translation._walkie_talkie_mode._walkie_talkie;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Words of the new conversation screen (setting talkStage) that depend on the texts or on the reader's language. Pure Java. */
final class TalkWords {
    private TalkWords() {}

    private static final String D = "[0-9０-９०-९]";
    private static final Pattern NUMBER = Pattern.compile(D + "+(?:[.,:：/．]" + D + "+)*");
    private static final Pattern JA_KANJI = Pattern.compile("[〇一二三四五六七八九十百千]+(?:時|分|錠|個|号|番|度|回|人|歳|階|週|枚|本|滴|包|割)");
    private static final Pattern CARE = Pattern.compile("薬|錠|痛|熱|血圧|体温|脈|酸素|呼吸|意識|転倒|転ん|転び|落ち|出血|血が|吐|下痢|便秘|排便|尿|咳|むせ|誤嚥|けいれん|アレルギー"
            + "|インスリン|点滴|注射|座薬|医師|先生|看護師|病院|救急|傷|腫れ|むくみ|むくん|発疹|かゆ|水分|禁止|絶食"
            + "|औषधि|दुख|ज्वर|रक्तचाप|अस्पताल|नर्स|डाक्टर|लड्नु|रगत|वान्ता"
            + "|thuốc|đau|sốt|huyết áp|bệnh viện|y tá|bác sĩ|ngã|máu|nôn", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** {start, end} of the numbers of a text, for the bold type */
    static List<int[]> numbers(String text) {
        List<int[]> at = new ArrayList<>();
        if (text == null) return at;
        Matcher m = NUMBER.matcher(text);
        while (m.find()) at.add(new int[]{m.start(), m.end()});
        return at;
    }

    /** 数値・医療: a number, or a word about health, on either side */
    static boolean important(String source, String text) {
        for (String s : new String[]{source, text})
            if (s != null && (NUMBER.matcher(s).find() || JA_KANJI.matcher(s).find() || CARE.matcher(s).find())) return true;
        return false;
    }

    /** what a person's half of the 対面 screen says, in that person's language */
    static final class Side {
        final String speak, more, start, check;

        private Side(String speak, String more, String start, String check) {
            this.speak = speak; this.more = more; this.start = start; this.check = check;
        }
    }

    private static final Side JA = new Side("話してください", "続き", "はじめに戻る", "この訳は間違っているかもしれません");
    private static final Side NE = new Side("बोल्नुहोस्", "थप", "सुरुमा फर्कनुहोस्", "अनुवाद गलत हुन सक्छ");
    private static final Side VI = new Side("Mời bạn nói", "Xem tiếp", "Về đầu", "Bản dịch có thể sai");
    private static final Side EN = new Side("Please speak", "More", "Back to the start", "This translation may be wrong");

    static Side side(String language) {
        return "ja".equals(language) ? JA : "ne".equals(language) ? NE : "vi".equals(language) ? VI : EN;
    }

    /**
     * Which rows the screen shows, of all rows in their order: {now, before, heard}, -1 for none.
     * @param instant for each row: it is only being heard, not recognised yet
     */
    static int[] pick(boolean[] instant) {
        int now = -1, before = -1, heard = -1;
        for (int i = instant.length - 1; i >= 0 && before < 0; i--) {
            if (instant[i]) { if (now < 0 && heard < 0) heard = i; }
            else if (now < 0) now = i;
            else before = i;
        }
        return new int[]{now, before, heard};
    }

    /** the rows in front of {@code before} that the group mode shows as well, oldest first; at most {@code most} */
    static int[] older(boolean[] instant, int before, int most) {
        int[] at = new int[Math.max(0, most)];
        int n = 0;
        for (int i = before - 1; i >= 0 && n < at.length; i--) if (!instant[i]) at[n++] = i;
        int[] rows = new int[n];
        for (int i = 0; i < n; i++) rows[i] = at[n - 1 - i];
        return rows;
    }

    /** how many of them have room: the sentences before take a third of the screen at most, the sentence of now the rest */
    static int olderRoom(float heightDp, float scale) {
        float last = Math.max(56, 12 + (13 + 16) * 1.4f * scale), row = Math.max(36, 8 + 16 * 1.4f * scale);
        return (int) Math.max(0, Math.min(2, (heightDp / 3 - last) / row));
    }
}
