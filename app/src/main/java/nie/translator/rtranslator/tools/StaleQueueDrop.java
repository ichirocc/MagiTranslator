package nie.translator.rtranslator.tools;

import java.text.Normalizer;
import java.util.regex.Pattern;

/**
 * magi.422 (setting voiceQueueDropStale, off by default): a voice sentence that waited more than 45 s in the
 * translation queue with 3 or more behind it, or 20 s with 5 or more, is not translated (its translation would come long after the talk
 * moved on, and every sentence behind it later still). Never the text screen, never a planned translation (a jaFix
 * draft or correction, whose final result must arrive), never a sentence that may tell an amount, a medicine, a "not" or an emergency
 * ({@link #keep}). The sentence stays on the screen with a mark in the place of its translation (magi.530: it used to
 * vanish, and nobody saw that something said was lost). Pure Java.
 */
public final class StaleQueueDrop {
    public static final String KEY = "voiceQueueDropStale";
    static final long WAITED_MS = 45_000;
    static final int BEHIND = 3;
    /** never by the number alone: one recording of a talk gives 5 to 8 sentences at once, and the first of them would go */
    static final long WAITED_MANY_MS = 20_000;
    static final int BEHIND_MANY = 5;

    private StaleQueueDrop() {}

    /** true when the request is dropped: {@code voice} not the text screen, {@code planned} a jaFix plan */
    public static boolean drop(boolean voice, boolean planned, long waitedMs, int behind, boolean on) {
        return on && voice && !planned && (waitedMs > WAITED_MS && behind >= BEHIND || waitedMs > WAITED_MANY_MS && behind >= BEHIND_MANY);
    }

    /** the start of the mark shown for a dropped sentence; no translation begins so. The mark is not read out */
    private static final String MARK = "\u23ED ";

    public static String mark(String words) { return MARK + words; }

    public static boolean isMark(String translated) { return translated != null && translated.startsWith(MARK); }

    private static final String VI_NUMBER = "một|hai|ba|bốn|tư|năm|sáu|bảy|bẩy|tám|chín|mười|mươi|trăm|nửa|rưỡi";
    private static final Pattern KEEP = Pattern.compile("\\p{Nd}|[一二三四五六七八九十百千半]|[ひふみ]とつ|ふたつ|みっつ|よっつ|いつつ"
            + "|薬|くすり|錠|注射|点滴|インスリン|血圧|血糖|アレルギー"
            + "|ない|なく|なかっ|ません|ぬよう|ずに|だめ|ダメ|駄目|禁止|禁食|絶食|やめ|止め"
            + "|転ん|転び|転倒|転落|倒れ|落ち|痛|苦し|息|呼吸|意識|血|骨折|熱|けが|怪我|助け|救急|急変|発作|けいれん|痙攣|吐|むせ|詰ま|窒息|誤嚥|溺|しびれ|めまい|ふらつ|火事|危な|危険|死|行方|迷子|見当たら|事故"
            + "|लड्|लडे|लडी|खस्|खसे|ढल|दुख|सास|रगत|बेहोस|मद्दत|गुहार|बचाउ|ज्वरो|बान्ता|वाकवाक|चोट|भाँचि|एम्बुलेन्स|खतरा|आगो|निसास|उल्टी|हराए|हराउनु|हराइ|अचेत|दुर्घटना"
            + "|औषधि|दबाइ|दवाइ|सुई|इन्सुलिन|चक्की|एलर्जी|(?<![\\p{L}\\p{M}])(?:एक|दुई|तीन|चार|पाँच|पांच|छ(?= (?:वटा|ओटा|जना|पटक|बजे|दिन|घण्टा|चक्की|गोली))|सात|आठ|नौ|दस|आधा|डेढ|अढाई|न[\\p{L}\\p{M}]*(?:नुहोस्|नुस्|नु|ऊ))(?![\\p{L}\\p{M}])|छैन|हुन्न|हुँदैन|हुदैन|होइन|थिएन|भएन|बन्द"
            + "|(?<!\\p{L})(?:" + VI_NUMBER + "|thuốc|tiêm|chích|insulin|dị ứng|huyết áp|không|đừng|chưa|chớ|chẳng|cấm|ngừng|dừng|ngã|té|đau|thở|máu|bất tỉnh|ngất|cứu|sốt|co giật|nôn|ói|sặc|nghẹn|gãy|bị thương|nguy hiểm|cháy|chóng mặt|chết|mất tích|bị lạc|đi lạc|hôn mê|ngạt|ngộp|tai nạn)(?!\\p{L})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    /** an amount, a medicine, a "not" or an emergency may be in it: translated however late. Rather one too many */
    public static boolean keep(String text) { return text != null && KEEP.matcher(Normalizer.normalize(text, Normalizer.Form.NFC)).find(); }
}
