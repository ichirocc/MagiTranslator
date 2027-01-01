package nie.translator.rtranslator.jane;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Nepali -> Japanese: उहाँ, the one a colleague is told about, is said when the Japanese names nobody. उहाँ आज निल्न सक्नुहुन्न came out as
 * 今日は飲み込めません on every model, which reads as the speaker's own trouble, and उहाँलाई पानी नदिनुहोस् as お水をあげないでください (to whom?).
 * As a hint (उहाँ=あの方) the word turned other words of the public model (उहाँ मान्नुभयो: 亡くなられました), so it goes into the finished
 * Japanese. Left as it was when the Nepali speaks of somebody else too, or its place in the Japanese is not clear. Plain Java (2026-12-31).
 */
public final class JaAboutPerson {
    private JaAboutPerson() {}

    private static final String W = "\\u0900-\\u0963\\u0966-\\u097F", L = "(?<![" + W + "])", R = "(?![" + W + "])", END = "[" + W + "]*";
    /** दिदी, उहाँ लड्नुभयो: the one called is not the one told about */
    private static final Pattern NE_CALL = Patterns.of("^\\s*(?:(?:दिदी|दाइ|दाजु|बहिनी|भाइ|सर|म्याडम|मिस|नर्स|डाक्टर(?: साहेब| साब)?|साथी|हजुर|सुन्नु(?:होस्|स्)|हेर्नु(?:होस्|स्)|ओहो|लौ|ल|हो|अँ|तर)\\s*[,،]\\s*|(?:दिदी|दाइ|दाजु|बहिनी|भाइ|तर)\\s+(?=उहा|आज |हिजो |राति |बिहान ))+"),
            NE_SENTENCE = Patterns.of("^[^।॥?!？！\\n]+"), NE_THIRD = Patterns.of(L + "उहा[ँं](हर[ूु])?(ले|लाई|को|की|का)?" + R),
            // where the part of उहाँ ends: उहाँ लड्नुभयो, छिटो आउनुहोस् / उहाँ उठ्नुभयो भने / उहाँ सुत्नुभएपछि / उहाँ नआई
            NE_PART_END = Patterns.of("\\s*[,،;]|\\s(?:भने|पछि|बेला(?:मा)?|अघि|अगाडि|सम्म|अनि|तर|त्यसैले|किनभने)(?=\\s)|(?:एपछि|एसम्म|[ँं]दा|न्दा|नुअघि|नुअगाडि|एका?ले|एको?मा|[ञन]्जेल)(?=\\s)|\\sन[" + W + "]+ई(?=\\s)");
    private static final String KIN = "छोर[ाी]|श्रीमान|श्रीमती|आमा|आमै|बुबा|बाबा|दाइ|दाजु|भाइ|दिदी|बहिनी|नाति|नातिनी|परिवार|आफन्त|साथी|बुहारी|ज्वाइँ";
    private static final Pattern NE_KIN = Patterns.of("^\\s*(?:" + KIN + ")" + END),
            // somebody else who does something; somebody else it is done to; the speaker as that one, the speaker's
            NE_OTHER = Patterns.of(L + "(?:म|मैले|मबाट|हामी(?:ले)?|तपाई[ँं]?(?:हर[ूु])?(?:ले)?|हजुर(?:हर[ूु])?(?:ले)?|तिमी(?:हर[ूु])?(?:ले)?|तँ|तैँले|ऊ|उसले|उनी(?:हर[ूु])?(?:ले)?|उनले|यिनी(?:हर[ूु])?(?:ले)?|यिनले|तिनी(?:हर[ूु])?(?:ले)?|तिनले"
                    + "|(?:" + KIN + "|नर्स|डाक्टर|म्याडम|छिमेकी|मान्छे|मानिस|केट[ाी]|बच्चा|महिला|पुरुष|स्टाफ|कर्मचारी|प्रहरी|पुलिस|पाहुना|आन्टी|अंकल|लामखुट्टे|हजुरबा|हजुरआमा|हजुरबुबा|हजुरबुवा)(?:हर[ूु])?(?:ले|जी|ज्यू)?"
                    + "|डा|सर(?:ले)?|मिस(?:ले)?|बा(?:ले)?|बिरामी(?:ले|हर[ूु](?:ले)?)|कोही|कसैले|कसले|सबै(?:ले|जना(?:ले)?)|अर[ूु](?:ले)?|(?!एलर्जी|एनर्जी|सब्जी|मर्जी|अर्जी)[" + W + "]+(?:जी|ज्यू)(?:ले)?)" + R),
            NE_WHOM = Patterns.of(L + "(?!उहा|मलाई|हामीलाई|त्यसलाई|यसलाई|केलाई)[" + W + "]+(?:लाई|सँग|सित)" + R), NE_ME = Patterns.of(L + "(?:मलाई|हामीलाई|मसँग|मसित|हामीसँग|मेर[ोाी]|हाम्र[ोाी])" + R),
            // the speaker's own doing (छु, एँ, यौँ), a request, his own doing
            NE_MINE = Patterns.of("(?:छु|[ँं])(?:\\s+(?:है|त|नि|र|न|कि|होला|ल))*\\s*$"), NE_ASKED = Patterns.of("(?:नुहोस्?|नुहोला|नुस्?|नु)(?:\\s+(?:है|न|ल|त|नि))*\\s*$"),
            NE_HIS = Patterns.of("नु\\s?(?:भ|हु[नँं]|पर्)" + END + "(?:\\s+[" + W + "]+){0,3}\\s*$"), NE_SAID = Patterns.of("(?:भन्|सोध्)नु" + END),
            NE_BESIDE = Patterns.of("^\\s*(?:नजिक|छेउ|अगाडि|पछाडि|माथि|मुनि|साथ|लागि|बारे|तर्फ|सट्टा|विषय|कारण|बदला|पालो|इच्छा)" + END), NE_WORRY = Patterns.of(L + "(?:चिन्ता|पीर)" + R),
            NE_WHEN = Patterns.of("^\\s*(?:(?:आज|हिजो|भोलि|अहिले|अब|अझै|राति|बिहान|दिउँसो|साँझ|बेलुका|कहिल्यै|कृपया|पहिले|सधैँ|सधैं|एकछिन|छिटो|फेरि|खाना|हरेक|दिन|[" + W + "]+(?:देखि|सम्म|एपछि))\\s+)*$"),
            NE_TEACHER = Patterns.of(L + "(?:डाक्टर|डा|सर|शिक्षक|शिक्षिका|गुरु|मास्टर|मिस|म्याडम|टिचर|चिकित्सक)" + END);
    /** what befalls one: उहाँलाई ज्वरो आयो */
    private static final Pattern NE_FEELS = Patterns.of(L + "(?:ज्वरो|दुख" + END + "|भोक|तिर्खा|प्यास|निद्रा|रि[ँङं]गटा|चक्कर|वाकवाकी|वाक्वाकी|बान्ता|उल्टी|खोकी|रुघा|चिसो|जाडो|गर्मी|पसिना|गाह्रो|सजिलो|अप्ठ्यारो|थकाइ|थकान|डर|पीर|लाज|सास|दम|एलर्जी|सुगर|मधुमेह|प्रेसर|रक्तचाप"
            + "|सन्चो|बिसन्चो|आराम|कब्जियत|पखाला|झाडा|पिसाब|दिसा|चिला[यउए]" + END + "|पोल" + END + "|होस|थाहा|मन|याद|चाहि" + END + "|रोग|समस्या|इन्फेक्सन|संक्रमण|स्ट्रोक|निमोनिया|कोरोना|फ्लु|क्यान्सर|डिमेन्सिया|चोट|घाउ|के भ(?:यो|एको)|कस्तो)" + R);

    /**
     * छिटो आउनुस्, उहाँ लड्नुभयो: what is asked first is asked of the listener, and उहाँ comes after it. Put in front of the whole answer it turned
     * the order round (あの方は早く来てください、転びました; 16 of 18 such sentences, 2027-01-01), so he is said in what follows the order.
     */
    private static final Pattern NE_ORDER = Patterns.of("^(?:(?!उहा)[^,،।॥?!？！\\n])*?(?:नुहोस्?|नुहोला|नुस्?|नू|" + L + "(?:न?आ[ऊउ]|न?जा[ऊउ]|न?हेर|न?गर|न?दे[ऊउ]|न?बोला[ऊउ]|न?राख|पर्ख))(?:\\s+(?:है|न|ल|त|नि))*(?:\\s*[,،।॥!！]\\s*|\\s+(?=उहा))"),
            JA_ORDER = Patterns.of("^[^。！!？?]*?(?:ください|下さい|なさい|お願いします|ましょう|ないで)[ねよ]?[、。！!]\\s*"), JA_TE = Patterns.of("^[^。、！!？?]*?[てで][ねよ]?[、。！!]\\s*"),
            JA_STAFF = Patterns.of("看護師?|お?医者|医師|先生|介護(?:士|職|福祉士)|スタッフ|職員|ご?家族|息子|娘|みんな|皆|誰|私|あなた|(?<=師|者|族|子|娘)さん");

    private static final Pattern JA_LEAD = Patterns.of("^(?:(?:はい|ええ|いいえ|いえ|うん|あの|あのう|ねえ|ねぇ|すみません|すいません|先生|でも|だから|ですから|それで|しかし|なので|じゃあ|では|それでは|さて|そして|ただ|実は|[^。！？!?、,]{1,12}さん)[、,。]\\s*|(?:でも|しかし|だから|それで|なので)(?![、,。]))+"),
            JA_WHEN = Patterns.of("^(?:(?:今日|昨日|明日|昨夜|昨晩|今朝|夜間)(?:は|に|から|、|(?=[お\\p{IsHan}\\p{IsKatakana}]))[、,]?|(?:ゆうべ|今夜|今晩|今|朝|昼|夜|夕方|夜中|食後|食前|食事の(?:後|あと|前)|最近|いま)(?:は|に|から|、)[、,]?"
                    + "|(?:これから|もう少し|もう(?![ろひ一])|まだ|絶対に|決して|必ず|どうか|今すぐ|すぐに|いつも|さっき|先ほど|さあ|さ)[、,]?)+"),
            JA_SENTENCE = Patterns.of("^[^。！？!?]+"), JA_UNDER = Patterns.of("^.*?(?:たら|[れえけせめね]ば|なら|とき|時|まで|前に|後に|あと|ので|限り|と、|、)");
    private static final String PERSON = "おばあ|おじい|お婆|お爺|祖母|祖父|ばあ|じい|利用者|患者|入居者|彼|[あこそ]の[人方子]|本人|(?<!たく)さん|様(?!子)|さま(?!ざ)|旦那|主人|お年寄り|高齢者|女性|男性|誰(?!とも|にも|かに|かと)|私|僕|俺|あなた|先生|医師|医者|看護|介護(?:士|職|福祉)|スタッフ|職員|家族|息子|娘|子ども|子供|お子|孫|妻|夫(?!婦)|奥(?!歯)|母|父|兄|弟|姉|妹|友達|友人|仲間|同僚|みんな|皆|お客"
            + "|(?<![一二三四五六七八九十百0-9０-９何数])人(?=[がはにもを])";
    private static final Pattern JA_NAMED = Patterns.of(PERSON), JA_KIN = Patterns.of("^(?:ご?家族|息子|娘|お子|子ども|子供|お?孫|妻|夫|奥|旦那|ご?主人|お?母|お?父|お?兄|弟|お?姉|妹|ご?親戚|お?友達|友人)"),
            // 看護師を叩こうとしました: the one it is done to, nobody who does it
            JA_WHOM = Patterns.of("^[^はがも、]{0,3}(?:" + PERSON + ")[^はがも、。]{0,6}?[をにと]"), JA_WHO = Patterns.of("(?:" + PERSON + ")[^、。をにとはがも]{0,6}[はがも]"),
            JA_ME = Patterns.of("^(?:私|僕|俺)(?:たち|達)?(?:[をにと]|の(?=[^、。はがも]{1,8}[をに]))"),
            JA_ASKED = Patterns.of("(?:ください|下さい|なさい|ましょう|ましょうか|てね|てよ|お願いします|くれますか|もらえますか|いただけますか|はいけません|はいけない|はダメです|はだめです|なければなりません|必要があります)[！!?？\\s]*$"),
            JA_NOT = Patterns.of("(?:ないで|はいけ|はダメ|はだめ|な)[^。]{0,8}$"), JA_PASSIVE = Patterns.of("[かがさたなばまらわ]れ(?:まし|て|た(?!い)|そう)"),
            // 噛まれました for उहाँले मलाई टोक्नुभयो
            JA_HARMED = Patterns.of("(?:叩か|たたか|噛ま|嚙ま|かま|殴ら|蹴ら|引っかか|引っ掻か|ひっかか|つねら|押さ|つかま|掴ま|怒鳴ら|叱ら|怒ら|言わ|呼ば|頼ま|断ら|拒ま|罵ら|襲わ|突き飛ばさ|つけら|かけら)れ|(?:噛みつ|叩|殴|蹴|つか|つね)[^。、]{0,4}うとされ"),
            JA_GAVE = Patterns.of("[てで]くれ|くださいました|をくれ"), JA_GOT = Patterns.of("(?<![てで])(?:いただ|頂|もら)(?:いた|きました|った|いました)"),
            JA_TO = Patterns.of("(?<![てで])あげ(?!る?よう)|渡[しさせ]|与え|差し上げ|飲ませ|のませ|食べさせ|[取摂と]らせ|打[ったち]|投与|注射|話しかけ|話[しさ]|言[っわい]|伝え|聞[いかき]|尋ね|見せ|塗[っらり]|貼[っらり]|知らせ|着せ|[履は]かせ|触[らっれ]|さわ[らっ]|近づ|注意|気をつけ|気を配|手を貸|声を|(?<!気に)かけて|譲|電話し|連絡|報告|相談|お願い|挨拶|返事|頼[んま]|謝|お礼|確認し|[てで](?:もら|いただ)"),
            JA_MOVED = Patterns.of("連れ|起こ|座ら|寝かせ|支え|動か|運ん|運び|見守|揺|待[たっ]|呼[びんば]|入れ(?!歯)|降ろ|下ろ|抱|移[しすさ]|立た|歩か|助け|送[りっ]|迎え|案内|誘|止め|預|放置|残|洗|拭|診|介助|付き添|一人に|入院させ|戻"),
            // 血圧が高いです, 入れ歯を抜かないでください: what is his stands first
            JA_THING = Patterns.of("^(?:[お御ご]?[\\p{IsHan}\\p{IsKatakana}ー]{1,8}(?:の[\\p{IsHan}\\p{IsKatakana}ー]{1,8})?(?:(?![がはもをにのとへでや])[ぁ-ん](?:(?![がはもをにのとへでや])[ぁ-ん])?\\p{IsHan}{1,3})?(?:すり|いす|[りえみれちきけ])?|おしっこ|おむつ|めがね|かかと|めまい|むくみ|せき|たん)([がはもをにへ])"),
            JA_THERE = Patterns.of("^(?:ご?家族|お?(?:傷口|傷|部屋|手|足|体|顔|頭|目|耳|口|背中|腰|肌|皮膚|ベッド|服|腹|胸|肩|腕|首|膝|名前|食事|居室|枕元))[にへ]"), JA_BESIDE = Patterns.of("^(?:隣|となり|横|そば|傍|近く|前|後ろ)[にで]"),
            JA_HIS = Patterns.of("^お?(?:むつ|体温|体|手足|手|足|顔|頭|髪|爪|服|洋服|靴下|靴|入れ歯|眼鏡|めがね|補聴器|血圧|熱|脈拍|脈|傷口|傷|背中|腰|口|目(?!を離)|耳|鼻|車椅子|車いす|布団|枕|ベッド|部屋|食事|トイレ|入浴|着替え|歩行|荷物|包帯|様子|名前)を"),
            JA_WORRY = Patterns.of("^(?:とても|すごく|本当に|大変)?心配"), JA_GUESSED = Patterns.of("彼女?(?=[はがのをにもとへ])"),
            JA_HE_OF = Patterns.of("^彼女?の"), JA_THAT = Patterns.of("^その(?=[お\\p{IsHan}\\p{IsKatakana}])");

    /** the Japanese with the one told about; as it was when it names somebody, or the Nepali does not speak of उहाँ alone */
    public static String say(String ne, String ja) {
        return ne == null || ja == null ? ja : MagiText.pick("unsaid_ne", () -> sayJava(ne, ja), ja, ne);
    }

    private static boolean has(Pattern p, String s) { return p.matcher(s).find(); }

    /** where p stops at the head of s, 0 when it does not stand there */
    private static int past(Pattern p, String s) {
        Matcher m = p.matcher(s);
        return m.find() ? m.end() : 0;
    }

    private static String sayJava(String ne, String ja) {
        // what was said comes without marks: the sentences are told apart as they were for the model
        String v = NePunctuation.restore(java.text.Normalizer.normalize(ne, java.text.Normalizer.Form.NFC));
        v = v.substring(past(NE_CALL, v));
        int order = v.contains("उहा") ? past(NE_ORDER, v) : 0;
        if (order > 0) {
            int cut = past(JA_ORDER, ja);
            if (cut == 0) cut = past(JA_TE, ja);
            String rest = v.substring(order), next = rest.substring(0, past(NE_SENTENCE, rest));
            // छिटो आउनुस् मद्दत गर्नुस् उहाँ लड्नुभयो: two orders in one breath are one Nepali sentence and two Japanese ones
            for (int more = cut; more > 0 && !has(NE_ASKED, next); cut += more) more = past(JA_ORDER, ja.substring(cut));
            String head = ja.substring(Math.min(cut, past(JA_LEAD, ja)), cut);
            return cut == 0 || has(JA_NAMED, JA_STAFF.matcher(head).replaceAll("")) ? ja : ja.substring(0, cut) + sayJava(rest, ja.substring(cut));
        }
        String said = v.substring(0, past(NE_SENTENCE, v));
        Matcher who = NE_THIRD.matcher(said);
        if (!who.find()) return ja;
        String before = said.substring(0, who.start()), after = said.substring(who.end()), as = who.group(2) == null ? "" : who.group(2), them = who.group(1) == null ? "あの方" : "あの方たち";
        boolean does = as.isEmpty() || as.equals("ले"), alone = !has(NE_OTHER, said);
        // उहाँलाई दुख्दैन came out as 先生は痛くありません, उहाँले डाक्टरलाई भेट्न चाहनुहुन्छ as 先生は先生に会いたいそうです, उहाँ छोरीसँग बोल्दै हुनुहुन्छ as 彼は娘と
        String t = !has(NE_TEACHER, ne) ? ja.replace("先生", them) : does && alone && ja.startsWith("先生は") ? them + ja.substring(2) : ja;
        if (does && alone) t = JA_GUESSED.matcher(t).replaceAll(them);
        int from = past(JA_LEAD, t);
        String front = t.substring(0, from), body = t.substring(from), first = body.substring(0, past(JA_SENTENCE, body));
        if (first.length() < 2 || !t.equals(ja)) return t;
        Matcher end = NE_PART_END.matcher(after);
        boolean parts = end.find(), under = parts && ",،;".indexOf(after.charAt(end.end() - 1)) < 0, asked = has(JA_ASKED, first);
        String part = parts ? after.substring(0, under ? end.end() : end.start()) : after, rest = parts ? after.substring(end.end()) : "";
        int comma = first.indexOf('、');
        if (comma > 0 && has(JA_ASKED, first.substring(0, comma)) && !has(NE_ASKED, part)) return t;
        int stop = under ? past(JA_UNDER, first) : parts ? first.indexOf('、') : 0, at = past(JA_WHEN, body);
        String head = stop > 0 ? first.substring(0, stop) : first, when = body.substring(0, at), what = body.substring(at);
        boolean named = has(JA_NAMED, head);
        if (as.startsWith("क")) {
            if (!has(NE_WHEN, before)) return has(NE_WORRY, after) && has(JA_WORRY, body) ? front + them + "のことが" + body : t;
            if (has(NE_BESIDE, after)) return has(JA_BESIDE, what) ? front + when + them + "の" + what : t;
            if (has(NE_KIN, after)) {
                what = what.substring(past(JA_HE_OF, what));
                return has(JA_KIN, what) ? front + when + them + "の" + what : t;
            }
            if (named || has(NE_OTHER, part) || has(NE_ME, part)) return t;
            what = what.substring(past(JA_THAT, what));
            Matcher thing = JA_THING.matcher(what);
            boolean done = asked || has(NE_HIS, part);
            if (thing.find() && ("がはも".contains(thing.group(1)) || done && (thing.group(1).equals("を") || has(JA_THERE, what)))) return front + when + them + "の" + what;
            return done || has(NE_MINE, said) ? t : front + them + "は" + body;
        }
        if (has(NE_OTHER, before) || has(NE_OTHER, part) || has(NE_ME, before)) return t;
        if (as.equals("लाई")) {
            if (named || has(NE_ME, part)) return t;
            if (has(NE_FEELS, part) && !has(NE_ASKED, part) && !has(NE_MINE, part) && (!has(NE_HIS, part) || has(NE_SAID, part))) return front + them + (under && head.indexOf('が') < 0 ? "が" : "は") + body;
            if (has(NE_OTHER, rest)) return t;
            if (!asked && has(JA_PASSIVE, first)) return front + them + "は" + body;
            if (first.contains("目を離")) return front + them + "から" + body;
            if (has(JA_TO, first)) return front + them + (asked && has(JA_NOT, first) ? "には" : "に") + body;
            if (has(JA_HIS, what)) return front + when + them + "の" + what;
            return first.indexOf('を') < 0 && (asked || has(JA_MOVED, first)) ? front + them + "を" + body : t;
        }
        if (has(NE_ME, part)) {
            // उहाँले मलाई टोक्नुभयो: 噛まれました, 私を噛みました
            int me = past(JA_ME, head);
            if (under || has(JA_NAMED, head.substring(me))) return t;
            if (has(JA_HARMED, head)) return front + them + "に" + body;
            if (has(JA_GOT, head)) return front + them + "から" + body;
            return me > 0 || has(JA_GAVE, head) ? front + them + "は" + body : t;
        }
        if (has(JA_HARMED, head) || named && !(has(NE_WHOM, part) && has(JA_WHOM, head) && !has(JA_WHO, head))) return t;
        if (!parts) return asked && !has(NE_HIS, said) || has(NE_MINE, said) || has(NE_ASKED, said) ? t : front + them + "は" + body;
        return front + them + (!under || has(NE_HIS, said) && !asked && !has(NE_OTHER, rest) && !has(NE_ME, rest) ? "は" : "が") + body;
    }
}
