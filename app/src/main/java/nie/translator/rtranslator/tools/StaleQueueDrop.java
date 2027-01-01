package nie.translator.rtranslator.tools;

import java.text.Normalizer;
import java.util.regex.Pattern;

/**
 * magi.422 (setting voiceQueueDropStale, off by default): a voice sentence that waited more than 45 s in the
 * translation queue with 3 or more behind it, or 20 s with 5 or more, is not translated (its translation would come long after the talk
 * moved on, and every sentence behind it later still). Never the text screen, never a planned translation (a jaFix
 * draft or correction, whose final result must arrive), never a sentence that may tell an amount, a medicine, a "not", an emergency
 * or a call to do something now ({@link #keep}). The sentence stays on the screen with a mark in the place of its translation (magi.530: it used to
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
    private static final String NOT_BEFORE = "(?<![\\p{L}\\p{M}])", NOT_AFTER = "(?![\\p{L}\\p{M}])";
    /** what is kept, by the name {@link #kept} gives it; the first that is found is named */
    private static final String[] NAMES = {"medicine", "emergency", "not", "number"};
    private static final Pattern[] KEEP = {
            words("薬|くすり|錠|注射|点滴|インスリン|血圧|血糖|アレルギー|剤|酸素|औषधि|दबाइ|दवाइ|सुई|इन्सुलिन|चक्की|एलर्जी|गोली|ट्याब्लेट|ट्याबलेट|प्रेसर|रक्तचाप|सुगर|अक्सिजन|इन्हेलर|सलाइन|डोज|एमजी|एमएल|युनिट|बीपी|पल्स|पोइन्ट|मेडिसिन|पेन ?किलर|ओभर ?डोज|इन्जेक्सन|इन्जेक्ट|आ[इई]भी|ड्रिप|स्लिपिङ|सपोजिटरी|ल्याक्सेटिभ|आइ ?ड्रप|कुसुरी|तेन्तेकी|मेगुसुरी",
                    "thuốc|tiêm|chích|insulin|dị ứng|huyết áp"),
            words("転ん|転び|転倒|転落|倒れ|落ち|痛|苦し|息|呼吸|意識|血|骨折|熱|けが|怪我|助け|救急|急変|発作|けいれん|痙攣|吐|むせ|詰ま|窒息|誤嚥|溺|しびれ|めまい|ふらつ|火事|危な|危険|死|行方|迷子|見当たら|事故"
                    + "|飲み込|飲みこ|飲んでしま|飲んじゃ|誤飲|漂白|洗剤|電池|毒|危篤|峠|顔色|紫|青白|青ざめ|真っ青|チアノーゼ|ぐったり|反応|脈|心臓|麻痺|まひ|やけど|火傷|煙|ガス|挟ま"
                    + "|重体|容体|容態|命|瞳孔|白目|泡を|蘇生|心肺|心拍|唇|震え|呂律|ろれつ|マヒ|梗塞|脳卒中|脱水|様子がおかしい|様子が変|消毒液|ハイター|のみこ|口に入れ|痰|喉|のど(?!か)|離設|徘徊|いなくな|居なくな|管[がをも]|チューブ|カテーテル|カニューレ|バルーン|抜[いきけこ]|噛ま|咬ま|叩[いかき]|殴|蹴|暴れ|暴力|AED|ナースコール|(?:先生|看護師さん|看護師)を呼"
                    + "|लड्|लडे|लडी|खस्|खसे|ढल|दुख|सास|रगत|बेहोस|मद्दत|गुहार|बचाउ|ज्वरो|बान्ता|वाकवाक|चोट|भाँचि|एम्बुलेन्स|खतरा|आगो|निसास|उल्टी|हराए|हराउनु|हराइ|अचेत|दुर्घटना"
                    + "|निल्|निलेर|निलिन|ब्लिच|ब्याट्री|विष(?!य)|सर्कि|सर्के|निलो|नीलो|सिकिस्त|मुर्छा|बेहोश|धुवाँ|पोल्यो|पोलेको|मुटु|पक्षाघात"
                    + "|सर्क्यो|अड्कि|निले|होस (?:छैन|हरा|गुम|आए)|होसमा|नाडी|हार्ट|अट्याक|एट्याक|स्ट्रोक|लरबर|चक्कर|रिँगटा|रिंगटा|करेन्ट|काँप|छारे|फिँज|सुन्नि|जल्यो|डुब|मट्टितेल|स्पिरिट|सर्फ|मर्यो|मृत्यु|निधन|चिप्ल|गम्भीर|अस्पताल|तुरुन्त|एक्सिडे|डेन्जर|अर्जेन्|हेल्प|हाइड्रेसन|हस्पिटल|होस्पिटल|ब्रिदिङ|ब्रेथिङ|अनकन्स|कन्सियस|फेन्ट|कोल्याप्स|कोलाप्स|ब्लिडिङ|ब्लीडिङ|चेस्ट|पेन (?:कम|बढ|घट|भयो|भएको|भइ|हुन्छ|कति)|चोकिङ|स्वेलिङ|फिभर|फिवर|भोमिट|भमिट|नजिया|डिज्जी|हेडेक|इन्जुरी|इन्जरी|स्प्रेन|उन्ड|वुन्ड|र्‍यास|रेस्पोन्|प्वाइजन|पोइजन|मिसिङ|वान्डरिङ|फिट्स|फिट आ|सिजर (?:आ|भ|रोकि|कति)|फल (?:भयो|भएको|भएन|हुनु|डाउन|रिस्क)|रङ (?:मेडिसिन|औषधि|डोज|पेसेन्ट|इन्जेक्सन)|सकमा|सक लाग|अर्थक्वेक|इभ्याकु|इन्फेक्सन|प्यारालाइसिस|बर्न|कट भ|ह्वीज|सिरियस|क्रिटिकल|कोमा|तेन्तो|गोएन|जिको|केत्सुआत्सु|हियारी|इमर्जेन्सी|स्टप|कन्टिन्यु|इन्क्रिज|डिक्रिज",
                    "ngã|té|đau|thở|máu|bất tỉnh|ngất|cứu|sốt|co giật|nôn|ói|sặc|nghẹn|gãy|bị thương|nguy hiểm|cháy|chóng mặt|chết|mất tích|bị lạc|đi lạc|hôn mê|ngạt|ngộp|tai nạn|nuốt|hóc|thuốc tẩy|nước tẩy|ngộ độc|chất độc|nguy kịch|hấp hối|tím|tím tái|tái nhợt|lả đi|lịm|bỏng|khói|đột quỵ|co cứng|xỉu|phỏng|đuối|lên cơn|tẩy|cồn|pin"),
            words("ない|なく|なかっ|ません|ぬよう|ずに|だめ|ダメ|駄目|禁止|禁食|絶食|やめ|止め"
                    + "|" + NOT_BEFORE + "न[\\p{L}\\p{M}]*(?:नुहोस्|नुस्|नु|ऊ|ने|िकन|ेको|एको)" + NOT_AFTER + "|(?:दैन|दैनन्|एन|एनन्|ेन|ेनन्|ैनन्|िनँ|इनँ)" + NOT_AFTER + "|छैन|हुन्न|हुँदैन|हुदैन|होइन|थिएन|भएन|बन्द",
                    "không|đừng|chưa|chớ|chẳng|cấm|ngừng|dừng"),
            words("\\p{Nd}|[一二三四五六七八九十百千半]|[ひふみ]とつ|ふたつ|みっつ|よっつ|いつつ"
                    + "|" + NOT_BEFORE + "(?:एक|दुई|तीन|चार|पाँच|पांच|छ(?= (?:वटा|ओटा|जना|पटक|बजे|दिन|घण्टा|चक्की|गोली))|सात|आठ|नौ|दस|आधा|डेढ|अढाई)" + NOT_AFTER,
                    VI_NUMBER)};

    /** {@code vi}: whole words */
    private static Pattern words(String anywhere, String vi) {
        return Pattern.compile(anywhere + "|(?<!\\p{L})(?:" + vi + ")(?!\\p{L})", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** what may be in it that is translated however late: "medicine", "emergency", "not" or "number"; null: none of them. Rather one too many */
    public static String kept(String text) {
        if (text == null) return null;
        String t = Normalizer.normalize(text, Normalizer.Form.NFC);
        for (int i = 0; i < KEEP.length; i++) if (KEEP[i].matcher(t).find()) return NAMES[i];
        return null;
    }

    /** a call to do something now that {@link #kept} does not name; only never dropped */
    private static final Pattern NOW = words("待っ|待て|まって|逃げ|にげ|止ま|とめて|とまって|離し|離れ|はなして|どいて|気をつけ|気を付け|つかま|掴ま|押さえ|おさえ|支え|早く|はやく|急い|すぐ|今すぐ|呼んで|ストップ|そのまま|ゆっくり|じっと|消して|座って|すわって|(?:^|[、。,.!！\\s])来て(?:$|[、。,.!！?？\\s])|来て(?:ください|下さい|くれ)"
                    + "|पर्ख|पख्|रुक|होशियार|छाड|थाम|तुरुन्त|बचाउ|गुहार|चाँडै|रोक|भाग|छिटो|चाँडो|होसियार|सावधान|बोलाउ|समात|छोड|अहिले नै",
            "chờ|đợi|khoan|chạy|mau|nhanh|ngay|gọi|cẩn thận|coi chừng|buông|giữ|đỡ|tránh ra|lẹ|kêu|từ từ|yên|tắt|ráng");

    /** whether it is translated however late: {@link #kept}, or a call to do something now */
    public static boolean keep(String text) {
        return text != null && (kept(text) != null || NOW.matcher(Normalizer.normalize(text, Normalizer.Form.NFC)).find());
    }

    /** a "not" that denies nothing, and the sayings that only hold one: 〜じゃないですか, 〜んじゃないかと, 〜なきゃいけない, かもしれない, 間違いなく */
    private static final Pattern NO_DENIAL = Pattern.compile("(?:じゃ|では)(?:ない|ありません)(?=(?:の|ん)?(?:です|でしょう)?(?:か(?![らもぎ])|かね|よね))|(?:なければ|なくては|なくちゃ|なきゃ|ないと)、?(?:いけ|なら|なり|だめ|ダメ|まず)(?:なかった|ない|ません|い)?"
            + "|かも(?:しれ|知れ)(?:ない|ません)|(?:間違い|まちがい|違い|何気|さりげ|限り|とめど)なく|(?:間違い|違い|仕方|仕方が|しょうが|とんでも|もったい|つまら|さりげ|少|すく)ない(?!で)|すみません|すいません|ないし(?:は|、)|(?:わけ|訳)(?:では|じゃ)(?:ない|ありません)"
            + "|なんじゃないん");
    /** a number that tells no amount: 一つの方法, 一番, 一体, 21世紀, 一個一個 */
    private static final Pattern NO_AMOUNT = Pattern.compile("(?:一|1|１|ひと)つの?(?=(?:方法|考え|理由|例|話|こと|解決|選択|その)|と(?:して|か|言))|その一つ|一番(?!目)|一体|一応|一般|一部|一致|一緒|一方|一生懸命|一旦|一瞬|一気|一言|ひと言|一個一個|一つ一つ|ひとつひとつ|一人一人|一人ひとり|第一に|統一|唯一|世界一|万が一|万一|"
            + "[0-9０-９一二三四五六七八九十]{1,3}(?:世紀|年代|倍(?!量))|百科|千葉|三角|四角|七夕|八百屋|十分に");
    private static final Pattern JAPANESE = Pattern.compile("[ぁ-んァ-ヶ一-龥]");

    static final long RUNAWAY_MS = 90_000;
    static final int RUNAWAY_BEHIND = 8, SHORT = 15;
    /** what a "not" or a number must be about in a talk that ran away (a lecture, a television): care, an order not to, a measured amount */
    private static final Pattern OF_CARE = Pattern.compile("飲[まみむめんも]|のま(?:せ|な)|食べ|食事|水分|塗[らりるっ]|貼[らりるっ]|利用者|入居者|患者|入浴|風呂|トイレ|排泄|尿|便(?![利所箋])|おむつ|オムツ|体温|検温|体位|車椅子|車いす|ベッド|居室|号室|夜勤|申し送り|介助"
            + "|ください|下さい|もらえ|とろみ|やめ|止め|右|左|歩か|歩け|立た|立て|起こさ|触ら|さわら|動かさ|ないで(?:ください|下さい|ね|くれ|[。、！!]|$)|ないように|て(?:は|も)?(?:いけ|だめ|ダメ)|ちゃ(?:いけ|だめ|ダメ)|禁"
            + "|[0-9０-９一二三四五六七八九十百半](?:錠|包|滴|ミリ|cc|ml|mg|グラム|度(?!目|合)|時(?!代|期|点)|分(?!野|割|類|の)|単位|パーセント|%|％|℃)", Pattern.CASE_INSENSITIVE);

    /**
     * Whether a sentence left behind is translated however late. As {@link #keep}, but a Japanese "not" that denies nothing and a number that is no
     * amount do not count; and with more than {@link #RUNAWAY_MS} and {@link #RUNAWAY_BEHIND} behind it, a "not" or a number counts only in care or in a short
     * sentence. A talk of 16 minutes had 61 of 70 sentences kept, and the translation came up to 283 s late (device magi.691, 2027-01-01).
     */
    public static boolean keepLate(String text, long waitedMs, int behind) {
        if (!keep(text)) return false;
        String t = Normalizer.normalize(text, Normalizer.Form.NFC);
        if (!JAPANESE.matcher(t).find()) return true;
        t = NO_AMOUNT.matcher(NO_DENIAL.matcher(t).replaceAll("、")).replaceAll("、");
        if (!keep(t)) return OF_CARE.matcher(text).find();   //飲ませなければなりません
        String why = kept(t);
        return !("not".equals(why) || "number".equals(why)) || waitedMs <= RUNAWAY_MS || behind < RUNAWAY_BEHIND || NOW.matcher(t).find()
                || text.trim().length() <= SHORT || OF_CARE.matcher(t).find();
    }
}
