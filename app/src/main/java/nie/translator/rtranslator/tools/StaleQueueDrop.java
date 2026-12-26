package nie.translator.rtranslator.tools;

import java.text.Normalizer;
import java.util.regex.Pattern;

/**
 * magi.422 (setting voiceQueueDropStale, off by default): a voice sentence that waited more than a minute in the
 * translation queue with 3 or more behind it is not translated (its translation would come long after the talk
 * moved on, and every sentence behind it later still). Never the text screen, never a planned translation (a jaFix
 * draft or correction, whose final result must arrive), never a sentence that may tell an amount, a medicine or a "not"
 * ({@link #keep}). The sentence stays on the screen with a mark in the place of its translation (magi.530: it used to
 * vanish, and nobody saw that something said was lost). Pure Java.
 */
public final class StaleQueueDrop {
    public static final String KEY = "voiceQueueDropStale";
    static final long WAITED_MS = 60_000;
    static final int BEHIND = 3;

    private StaleQueueDrop() {}

    /** true when the request is dropped: {@code voice} not the text screen, {@code planned} a jaFix plan */
    public static boolean drop(boolean voice, boolean planned, long waitedMs, int behind, boolean on) {
        return on && voice && !planned && waitedMs > WAITED_MS && behind >= BEHIND;
    }

    /** the start of the mark shown for a dropped sentence; no translation begins so. The mark is not read out */
    private static final String MARK = "\u23ED ";

    public static String mark(String words) { return MARK + words; }

    public static boolean isMark(String translated) { return translated != null && translated.startsWith(MARK); }

    private static final String VI_NUMBER = "một|hai|ba|bốn|tư|năm|sáu|bảy|bẩy|tám|chín|mười|mươi|trăm|nửa|rưỡi";
    private static final Pattern KEEP = Pattern.compile("\\p{Nd}|[一二三四五六七八九十百千半]|[ひふみ]とつ|ふたつ|みっつ|よっつ|いつつ"
            + "|薬|くすり|錠|注射|点滴|インスリン|血圧|血糖|アレルギー"
            + "|ない|なく|なかっ|ません|ぬよう|ずに|だめ|ダメ|駄目|禁止|禁食|絶食|やめ|止め"
            + "|औषधि|दबाइ|दवाइ|सुई|इन्सुलिन|चक्की|एलर्जी|(?<![\\p{L}\\p{M}])(?:एक|दुई|तीन|चार|पाँच|पांच|छ(?= (?:वटा|ओटा|जना|पटक|बजे|दिन|घण्टा|चक्की|गोली))|सात|आठ|नौ|दस|आधा|डेढ|अढाई|न[\\p{L}\\p{M}]*(?:नुहोस्|नुस्|नु|ऊ))(?![\\p{L}\\p{M}])|छैन|हुन्न|हुँदैन|हुदैन|होइन|थिएन|भएन|बन्द"
            + "|(?<!\\p{L})(?:" + VI_NUMBER + "|thuốc|tiêm|chích|insulin|dị ứng|huyết áp|không|đừng|chưa|chớ|chẳng|cấm|ngừng|dừng)(?!\\p{L})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** an amount, a medicine or a "not" may be in it: translated however late. Rather one too many */
    public static boolean keep(String text) { return text != null && KEEP.matcher(Normalizer.normalize(text, Normalizer.Form.NFC)).find(); }
}
