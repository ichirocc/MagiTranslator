package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.List;

/** Plain Java, run by the release workflow: the set phrases PLaMo misreads, put into words or hints it reads right */
public class FixedExpressionsTest {
    static int failures = 0;

    static void eq(String got, String want, String what) {
        boolean ok = java.util.Objects.equals(want, got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + got);
        if (!ok) failures++;
    }

    static String hints(String src, String tgt, String text) {
        StringBuilder b = new StringBuilder();
        for (Glossary.Term t : FixedTerms.add(src, tgt, text, new ArrayList<>())) b.append(b.length() > 0 ? " " : "").append(t.source).append('=').append(t.target);
        return b.toString();
    }

    /**
     * The look-behind of a pattern that has an open-ended repeat (* + {2,}) in it, "" when there is none. Java takes it, Android's
     * regex engine (ICU) does not: such a pattern passes every test here and fails on the phone.
     */
    static String openLookBehind(String regex) {
        for (int at = 0; at < regex.length(); at++) {
            if (regex.charAt(at) == '\\') { at++; continue; }
            if (!regex.startsWith("(?<=", at) && !regex.startsWith("(?<!", at)) continue;
            int depth = 1;
            boolean set = false;
            for (int i = at + 4; i < regex.length() && depth > 0; i++) {
                char c = regex.charAt(i);
                if (c == '\\') i++;
                else if (set) set = c != ']';
                else if (c == '[') set = true;
                else if (c == '(') depth++;
                else if (c == ')') depth--;
                else if (c == '*' || c == '+' && "?*+}".indexOf(regex.charAt(i - 1)) < 0 || c == '{' && regex.startsWith(",}", regex.indexOf(',', i))) return regex.substring(at, i + 1);
            }
        }
        return "";
    }

    /**
     * A look-around with a repeat behind it, as in (?=a)?, "" when there is none. Java takes it, Android's regex engine (ICU) refuses
     * the whole pattern, and with it the class that holds it (magi.444 to magi.454).
     */
    static String repeatedLookAround(String regex) {
        for (int at = 0; at < regex.length(); at++) {
            if (regex.charAt(at) == '\\') { at++; continue; }
            if (!regex.startsWith("(?=", at) && !regex.startsWith("(?!", at) && !regex.startsWith("(?<=", at) && !regex.startsWith("(?<!", at)) continue;
            int depth = 1, i = at + 1;
            boolean set = false;
            for (; i < regex.length() && depth > 0; i++) {
                char c = regex.charAt(i);
                if (c == '\\') i++;
                else if (set) set = c != ']';
                else if (c == '[') set = true;
                else if (c == '(') depth++;
                else if (c == ')') depth--;
            }
            if (depth == 0 && i < regex.length() && "?*+{".indexOf(regex.charAt(i)) >= 0) return regex.substring(at, i + 1);
        }
        return "";
    }

    /** what Android cannot read in a pattern, "" when nothing is known */
    static String unreadable(String regex) {
        String open = openLookBehind(regex);
        return open.isEmpty() ? repeatedLookAround(regex) : open;
    }

    /** every string literal of the app's sources, and the rules put together from several */
    static String unreadablePatterns() throws Exception {
        StringBuilder found = new StringBuilder();
        java.util.regex.Pattern literal = java.util.regex.Pattern.compile("\"([^\"\\\\\\n]*+(?:\\\\.[^\"\\\\\\n]*+)*+)\"");
        java.nio.file.Path src = java.nio.file.Paths.get("app/src/main/java");
        if (java.nio.file.Files.isDirectory(src)) try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.walk(src)) {
            for (java.nio.file.Path f : (Iterable<java.nio.file.Path>) files.filter(x -> x.toString().endsWith(".java"))::iterator) {
                String code = new String(java.nio.file.Files.readAllBytes(f), java.nio.charset.StandardCharsets.UTF_8).replaceAll("\"\\s*\\+\\s*\"", "");
                for (java.util.regex.Matcher m = literal.matcher(code); m.find(); ) {
                    String open = unreadable(m.group(1).replace("\\\\", "\\"));
                    if (!open.isEmpty()) found.append(f.getFileName()).append(' ').append(open).append('\n');
                }
            }
        }
        java.lang.reflect.Field rules = FixedTerms.class.getDeclaredField("RULES");
        rules.setAccessible(true);
        java.lang.reflect.Field more = FixedTerms.More.class.getDeclaredField("RULES");
        more.setAccessible(true);
        List<Object> every = new ArrayList<>(java.util.Arrays.asList((Object[]) rules.get(null)));
        every.addAll(java.util.Arrays.asList((Object[]) more.get(null)));
        for (Object r : every) for (String name : new String[]{"regex", "unlessRegex"}) {
            java.lang.reflect.Field f = r.getClass().getDeclaredField(name);
            f.setAccessible(true);
            String open = f.get(r) == null ? "" : unreadable((String) f.get(r));
            if (!open.isEmpty()) found.append("rule ").append(open).append('\n');
        }
        return found.toString();
    }

    /** magi.517: fixed_terms_more.tsv, the hints written and measured in the Windows version (its own_hints_take_the_place_of_the_table) */
    private static void sharedWithWindows() {
        eq(String.valueOf(FixedTerms.More.count() >= 136), "true", "fixed_terms_more.tsv is read");
        for (String[] p : new String[][]{
                {"ja", "ne", "膝があまり曲がりません。", "膝があまり曲がりません=घुँडा धेरै खुम्चिँदैन"}, {"ja", "vi", "膝があまり曲がりません。", "膝があまり曲がりません=không gập đầu gối được nhiều"},
                {"ja", "ne", "膝が曲がりませんでした。", "膝が曲がりませんでした=घुँडा खुम्च्याउन सकिएन"}, {"ja", "ne", "膝が曲がらないようです。", "膝が曲がらない=घुँडा खुम्च्याउन सकिँदैन"},
                {"ja", "ne", "腰が曲がりません。", "腰が曲がりません=कम्मर झुकाउन नसकिने"}, {"ja", "ne", "ろれつが少し回りにくいです。", "ろれつが少し回りにくい=बोली अलि स्पष्ट छैन"},
                {"ja", "ne", "首が回りません。", "首が回りません=घाँटी घुमाउन सकिँदैन"}, {"ja", "ne", "借金で首が回りません。", ""}, {"ja", "ne", "口が開きません。", "口が開きません=मुख खोल्न सकिँदैन"},
                {"ja", "ne", "薬が飲み込みにくいです。", "飲み込みにくい=निल्न गाह्रो"}, {"ja", "vi", "手に力が入りません。", "手に力が入りません=tay không có sức"},
                {"ja", "vi", "手に力が入らないようにしてください。", ""}, {"ja", "ne", "膝が曲がらないように支えてください。", ""}, {"ja", "vi", "首が回らないように支えてください。", ""},
                // the slurring itself: the hints said it in the positive, and the model kept the Japanese negative with them
                {"ja", "ne", "ろれつが回りません。", "ろれつが回りません=बोली स्पष्ट छैन"}, {"ja", "vi", "ろれつが回っていません。", "ろれつが回っていません=không nói rõ"}, {"ja", "vi", "ろれつが回っています。", ""},
                // the washing machine, not the body
                {"ja", "ne", "洗濯物を脱水にかけてください。", "脱水にかけ=निचोर्नु"}, {"ja", "vi", "タオルを固く絞ってください。", "絞って=vắt khô"}, {"ja", "ne", "人数を絞ってください。", ""},
                {"ne", "ja", "औषधि निल्न गाह्रो छ।", "निल्न गाह्रो=飲み込みにくい"}, {"vi", "ja", "Tôi khó nuốt.", "khó nuốt=飲み込みにくい"}, {"vi", "ja", "Bác sĩ nói không rõ nguyên nhân.", ""},
                {"vi", "ja", "Phân của cụ không lẫn máu.", "Phân=便"}, {"vi", "ja", "Phân công không có tên em.", ""},
                // care homes, therapists and exercises the model read as something else
                {"ja", "ne", "この施設は特養です。", "特養=विशेष वृद्ध हेरचाह केन्द्र"}, {"ja", "vi", "言語聴覚士に相談しましたか？", "言語聴覚士=chuyên viên ngôn ngữ trị liệu"}, {"ja", "ne", "坐骨神経痛があります。", "坐骨神経痛=साइटिका"},
                {"ja", "ne", "指が冷たくて測れません。", "指=औँला"}, {"ja", "vi", "坐骨神経痛があります。", ""}, {"ja", "vi", "手拍子をしながら歌いましょう。", "手拍子=vỗ tay"},
                {"ja", "ne", "口の中に残渣があります。", "残渣=बाँकी रहेको खाना"}, {"ja", "ne", "便の残渣が残っています。", ""}, {"ja", "ne", "夕食後は禁食にしてください。", "禁食=केही नखाने"}, {"ja", "ne", "明日は絶食です。", "絶食=केही नखाने"}, {"ja", "ne", "禁食にしないでください。", "禁食にしないで=खाना बन्द नगर्नुहोस्"}, {"ja", "vi", "腸に残渣があります。", ""},
                // magi.518: the side to lie on, the diaper, a call that is not a telephone call, twice and three times
                {"ja", "ne", "おむつを替えましょう。", "おむつを替えましょう=डायपर फेरौँ"}, {"ja", "vi", "浅く腰かけてください。", "浅く腰かけ=ngồi ở mép"}, {"ja", "vi", "ご飯を食べ残しました。", "食べ残し=ăn không hết"},
                {"ja", "ne", "右側を下にして寝かせてください。", "右側を下にして=दाहिने कोल्टे पारेर"}, {"ja", "ne", "左を下にして寝ています。", "左を下にして=देब्रे कोल्टे परेर"}, {"ja", "vi", "右側を下にしないでください。", "右側を下に=nằm nghiêng bên phải"},
                {"ja", "ne", "薬を床に落としました。", "床に落としました=भुइँमा खसालेको"}, {"ja", "vi", "呼びかけに反応がありません。", "呼びかけに=khi gọi"},
                {"ne", "ja", "डायपर फेरिदिएँ।", "फेरिदिएँ=取り替えた"}, {"ne", "ja", "फोनबाट बोलाउँदा जवाफ आएन।", ""}, {"ne", "ja", "राति तीन पटक उठ्नुभयो।", "तीन पटक=3回"},
                {"vi", "ja", "Gọi điện thoại mà ông không trả lời.", ""}, {"vi", "ja", "Bà đang nằm nghiêng bên trái.", "nằm nghiêng bên trái=左を下にして横になる"},
        }) eq(hints(p[0], p[1], p[2]), p[3], "shared " + p[0] + ">" + p[1] + " " + p[2]);
    }

    /** shifts, leave and gloves (2026-12-27) */
    private static void shifts() {
        for (String[] p : new String[][]{
                {"ja", "vi", "遅れるときは、必ず電話してください。", "遅れる=bị trễ"}, {"ja", "vi", "電車が遅れることがあります。", ""},
                {"ja", "vi", "明日の早番を代わってもらえませんか。", "代わってもらえませんか=làm thay tôi được không"},
                {"ja", "ne", "手袋は1人ごとに替えてください。", "1人ごとに替=एक जनाको काम सकिएपछि हरेक पटक फेर"}, {"ja", "ne", "1人ごとに名前を呼びます。", ""},
                {"ja", "ne", "消毒液が切れています。", "消毒液=कीटाणुनाशक झोल"},
                {"ja", "ne", "給料日は25日ですが、今月は金曜に入ります。", "入ります=खातामा आउँछ"}, {"ja", "ne", "お風呂は金曜に入ります。", ""}, {"ja", "vi", "お風呂は金曜に入ります。", ""},
                {"ja", "vi", "給料日は25日ですが、今月は金曜に入ります。", "入ります=được trả"},
                {"ne", "ja", "बस छुटेकोले दश मिनेट ढिलो हुन्छ।", "दश मिनेट ढिलो=10分遅れ"}, {"ne", "ja", "दश मिनेट पर्खनुहोस्।", ""},
                {"vi", "ja", "Không phải tại em đâu.", "tại em=私のせい"}, {"vi", "ja", "Chị để ở tại em.", ""},
                {"vi", "ja", "Hết giờ rồi.", ""}, {"vi", "ja", "Hết tã rồi, lấy ở đâu ạ?", "Hết=もうない"}
        }) eq(hints(p[0], p[1], p[2]), p[3], "shifts " + p[1] + " " + p[2]);
    }

    /** what staff watch in a resident, from Japanese (2026-12-27) */
    /** magi.570: who is given the medicine or the meal is the resident, when nobody is named (JaSubject.givenTo) */
    private static void givenTo() {
        String[][] rows = {
                {"薬を飲ませてください。", "利用者さんに薬を飲ませてください。"},
                {"食後に薬を飲ませてください。", "食後に利用者さんに薬を飲ませてください。"},
                {"寝る前に薬を2錠飲ませてください。", "寝る前に利用者さんに薬を2錠飲ませてください。"},
                {"この薬は、食事の前に飲ませてください。", "この薬は、食事の前に利用者さんに飲ませてください。"},
                {"薬は必ず水で飲ませてください。", "薬は必ず水で利用者さんに飲ませてください。"},
                {"1時間後に昼の薬を飲ませてください。", "1時間後に利用者さんに昼の薬を飲ませてください。"},
                {"わかりました。薬を飲ませましたか。", "わかりました。利用者さんに薬を飲ませましたか。"},
                {"とろみをつけてから飲ませてください。", "とろみをつけてから利用者さんに飲ませてください。"},
                {"体を起こしてから食べさせてください。", "利用者さんの体を起こしてから食べさせてください。"},
                {"熱が38度を超えたら、解熱剤を飲ませてください。", "熱が38度を超えたら、利用者さんに解熱剤を飲ませてください。"},
                {"目薬をさしてあげてください。", "利用者さんに目薬をさしてあげてください。"},
                {"薬を飲んだか確認してください。", "利用者さんが薬を飲んだか確認してください。"},
                {"昼の薬を飲んだかどうか聞いてください。", "利用者さんが昼の薬を飲んだかどうか聞いてください。"},
        };
        for (String[] p : rows) eq(JaSubject.givenTo(p[0]), p[1], "given to " + p[0]);
        String[] same = {
                "田中さんに薬を飲ませてください。",
                "薬は田中さんに飲ませてください。",
                "患者に薬を飲ませてください。",
                "子どもに薬を飲ませてください。",
                "犬に薬を飲ませてください。",
                "私に薬を飲ませてください。",
                "水を飲ませてください。",
                "もっとゆっくり食べさせてください。",
                "おかゆを食べさせてください。",
                "痛み止めを飲ませてください。",
                "まだ薬を飲ませないでください。",
                "薬を飲んだかどうか分かりません。",
                "薬を飲んだか確認しますね。",
                "田中さんが薬を飲んだか確認してください。",
                "田中さんは、薬を飲んだか確認してください。",
                "電気をつけてあげてください。",
                "薬を塗ってください。",
                "自分で薬を飲んだか確認してください。",
        };
        for (String s : same) eq(JaSubject.givenTo(s), s, "given to, unchanged " + s);
        eq(JaNumberPhrases.forNepali("食後に薬を飲ませてください。"), "食後に利用者さんに薬を飲ませてください。", "given to, in the sentence for Nepali");
        eq(JaNumberPhrases.forVietnamese("食後に薬を飲ませてください。"), "食後に利用者さんに薬を飲ませてください。", "given to, in the sentence for Vietnamese");
    }

    private static void watched() {
        for (String[] p : new String[][]{
                {"薬を飲むのを嫌がっています。", "利用者さんが薬を飲むのを嫌がっています。"}, {"お風呂を嫌がっています。", "利用者さんが入浴を嫌がっています。"},
                {"利用者さんがお風呂を嫌がっています。", "利用者さんが入浴を嫌がっています。"}, {"田中さんはシャワーを嫌がっています。", "田中さんはシャワーを浴びるのを嫌がっています。"},
                {"お茶でむせていました。", "利用者さんがお茶でむせていました。"}, {"母がお茶でむせていました。", "母がお茶でむせていました。"}, {"私はむせていました。", "私はむせていました。"},
                {"車いすからずり落ちそうになっていました。", "利用者さんが車いすからずり落ちそうになっていました。"}, {"手すりにつかまらずに歩いていました。", "利用者さんが手すりにつかまらずに歩いていました。"},
                {"手すりにつかまらずに歩いてください。", "手すりにつかまらずに歩いてください。"},
                {"転んだところは見ていません。", "利用者さんが転んだ瞬間は見ていません。"}, {"家に帰りたいと何度も言っています。", "利用者さんが家に帰りたいと何度も言っています。"},
                {"トイレに行きたいとしきりに訴えています。", "利用者さんがトイレに行きたいとしきりに訴えています。"}, {"夫がキャンプしたいとずっと言っています。", "夫がキャンプしたいとずっと言っています。"},
                {"帰りたいと何度も言っていますか？", "帰りたいと何度も言っていますか？"}, {"おかゆを3割しか食べられませんでした。", "利用者さんがおかゆを3割しか食べられませんでした。"},
                {"食事は全部ご自分で召し上がりました。", "利用者さんが食事は全部ご自分で召し上がりました。"}, {"食事は半分しか食べられなかったけど、おいしかった。", "食事は半分しか食べられなかったけど、おいしかった。"}, {"起き上がろうとしたら、声をかけてください。", "利用者さんが起き上がろうとしたら、声をかけてください。"},
                {"管を抜こうとしたら、知らせてください。", "利用者さんが管を抜こうとしたら、知らせてください。"}, {"母が立とうとしたら、教えてください。", "母が立とうとしたら、教えてください。"},
                {"帰ろうとしたら雨が降ってきました。", "帰ろうとしたら雨が降ってきました。"}, {"帰りたいと言っています。", "帰りたいと言っています。"}, {"転んだところを教えてください。", "転んだところを教えてください。"},
                {"危篤です。", "利用者さんが危篤です。"}, {"急に容体が急変しました。", "利用者さんが急に容体が急変しました。"}, {"一命を取り留めました。", "利用者さんの命が助かりました。"}, {"父は一命を取り留めました。", "父は一命を取り留めました。"},
                {"息をし始めました。", "利用者さんが息をし始めました。"}, {"白目をむいて、泡を吹いています。", "利用者さんが白目をむいて、泡を吹いています。"},
                {"妹が危篤です。", "妹が危篤です。"}, {"白目をむいて寝ています。", "白目をむいて寝ています。"}, {"危篤ですか？", "危篤ですか？"},
        }) {
            eq(JaNumberPhrases.forNepali(p[0]), p[1], "watched " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[1], "watched, Vietnamese " + p[0]);
        }
        for (String[] p : new String[][]{
                {"ベッドから落ちて、頭を打ちました。", "打ち=bị va đập 頭を打ちました=bị đập đầu"}, {"頭を打っていません。", "打っ=bị va đập 頭を打って=bị đập đầu"}, {"頭を打った可能性があります。", "打っ=bị va đập"},
                {"とろみをつけ忘れました。", "とろみをつけ=pha chất làm đặc"}, {"とろみなしのお茶を出しました。", "とろみなし=không pha chất làm đặc"},
        }) eq(hints("ja", "vi", p[0]), p[1], "a fall, into Vietnamese " + p[0]);
        for (String[] p : new String[][]{
                {"vi", "とろみをつけてから、お茶を飲ませてください。", "飲ませて=cho bác ấy uống とろみをつけ=pha chất làm đặc"}, {"vi", "とろみをつけてください。", "とろみをつけ=pha chất làm đặc"},
                {"vi", "食後三十分は、体を起こしておいてください。", "体を起こして=giữ tư thế ngồi thẳng"}, {"vi", "体を起こしてください。", "体を起こして=ngồi dậy"},
                {"vi", "転びそうになったら、支えてください。", "支えて=đỡ"}, {"ne", "倒れそうになったら支えてください。", "支えて=समातेर अड्याइदिनु"},
                {"ne", "吐いたものは拭いてください。", "吐いたもの=बान्ता"}, {"vi", "かいせんの疑いがあります。", "かいせん=bệnh ghẻ"}, {"vi", "熱がある人は、ほかの人と部屋を分けてください。", "部屋を分けて=cho ở phòng riêng"},
                {"vi", "横で支えてください。", ""}, {"ne", "家族を支えてください。", ""},
        }) eq(hints("ja", p[0], p[1]), p[2], "a safety step " + p[1]);
        for (String[] p : new String[][]{
                {"看護師に確認してから、薬を飲ませてください。", "看護師に聞いてから、利用者さんに薬を飲ませてください。"}, {"先生に確認してから、湿布を貼ってください。", "先生に聞いてから、湿布を貼ってください。"},
                {"卵のアレルギーがあるので、出さないでください。", "利用者さんは卵のアレルギーがあるので、あげないでください。"}, {"グレープフルーツは出さないでください。", "グレープフルーツはあげないでください。"},
                {"おもちは、のどに詰まるので出しません。", "おもちは、のどに詰まるのであげません。"}, {"大きな声を出さないでください。", "大きな声を出さないでください。"}, {"ごみは出さないでください。", "ごみは出さないでください。"},
                {"温度を確認してから、入れてください。", "温度を確認してから、入れてください。"}, {"看護師に確認してください。", "看護師に確認してください。"},
        }) {
            eq(JaNumberPhrases.forNepali(p[0]), p[1], "ask first " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[1], "ask first, Vietnamese " + p[0]);
        }
        eq(hints("vi", "ja", "Bệnh nhân nằm dưới sàn nhà."), "nằm dưới sàn nhà=床の上に倒れて", "a patient on the floor");
        for (String[] p : new String[][]{
                {"ne", "पातलो दिसा तीन पटक भयो।", "तीन पटक=3回 पातलो दिसा=下痢"}, {"ne", "दिसा पातलो छ।", "पातलो=ゆるい दिसा=便"}, {"ne", "डाक्टरलाई बोलाउँ?", "बोलाउँ=呼びましょうか"},
                {"ne", "औषधि दिऊँ?", "दिऊँ=あげましょうか"}, {"ne", "पानी दिऊँ?", "दिऊँ=あげましょうか"}, {"vi", "Bà không cho đo nhiệt độ.", "không cho đo nhiệt độ=熱を測らせてくれません"}, {"ne", "बान्ता होला जस्तो छ।", "बान्ता होला जस्तो=吐きそう"}, {"ne", "बान्ता भयो।", ""},
                {"vi", "Bà không cho thay tã.", "không cho thay tã=おむつを替えさせてくれません"}, {"vi", "Bà không cho đo huyết áp.", "không cho đo huyết áp=血圧を測らせてくれません"},
                {"vi", "Huyết áp một trăm tám, có gọi bác sĩ không?", "một trăm tám=180"}, {"vi", "Huyết áp một trăm tám mươi.", ""},
                {"ne", "यो औषधि पिसेर दिन हुन्छ?", "दिन हुन्छ=飲ませてもいいですか"}, {"ne", "यो औषधि पिसेर दिन हुँदैन।", ""}, {"ne", "एक्लै हिँड्न दिन हुन्छ?", "दिन हुन्छ=歩かせてもいいですか"},
                {"ne", "उहाँलाई चिनी बार्नु भनेको छ।", "बार्नु=控える"}, {"ne", "खाएपछि जीउभरि बिबिरा आयो।", "बिबिरा=じんましん जीउभरि=体中に"},
                {"ne", "अक्सिजन बन्द नगर्नुस्।", "बन्द=止める"}, {"ne", "ढोका बन्द नगर्नुस्।", ""}, {"ne", "पट्टी फुकाल्न हुन्छ?", "पट्टी=包帯"},
                {"vi", "Nghiền thuốc này cho bà uống được không?", "Nghiền thuốc này=薬を砕いて"}, {"vi", "Không được nghiền thuốc này.", "nghiền thuốc=薬をすりつぶす"},
                {"vi", "Cho bà tự đi lại được không?", "tự đi lại=一人で歩かせる"}, {"vi", "Đừng để giường cao rồi bỏ đi.", "bỏ đi=そばを離れる"}, {"vi", "Cái này cũ rồi bỏ đi được không?", ""},
                {"vi", "Đừng pha thuốc tẩy với nước rửa khác.", "thuốc tẩy=漂白剤 pha=混ぜる"}, {"vi", "Đừng pha trà với sữa.", ""}, {"vi", "Bà bị tiêu chảy, phải cách ly.", "phải cách ly=隔離しなければなりません Bà=おばあさん"},
        }) eq(hints(p[0], "ja", p[1]), p[2], "a report " + p[1]);
    }

    /** staff about themselves, and a toilet that is near: PR 321, 322 narrowed (2026-12-28) */
    private static void staffThemselves() {
        for (String ja : new String[]{"風邪薬を飲んでいるので、眠いです。", "薬を飲んでいるので、お酒は飲めません。", "頭痛の薬を飲んでいるので、運転できません。", "今日は薬を飲んでいるので、早く帰ります。",
                "この部屋は夜、トイレが近いので便利です。", "夜はトイレが近い部屋がいいです。"}) eq(JaNumberPhrases.forNepali(ja), ja, "staff themselves " + ja);
        for (String ja : new String[]{"昨日、駅の階段で転んで、腰を打ちました。", "家で転んで、足を骨折しました。明日休みます。", "休憩中に椅子から落ちて、腰を打ちました。"})
            eq(JaNumberPhrases.forVietnamese(ja), ja, "staff themselves " + ja);
        eq(JaNumberPhrases.forNepali("血圧の薬を飲んでいるので、グレープフルーツは食べられません。"), "利用者さんは血圧の薬を飲んでいるので、グレープフルーツは食べられません。", "the resident takes it");
        for (String ja : new String[]{"一人だけで、トイレには行かないでください。", "片手だけで、持ち上げないでください。", "自分だけで、ベッドには移さないでください。"})
            eq(JaNumberPhrases.forVietnamese(ja), ja, "how it is done " + ja);
        eq(JaNumberPhrases.forVietnamese("目薬は右目だけで、左目にはささないでください。"), "目薬は右目だけです。左目にはささないでください。", "this eye only");
        eq(JaNumberPhrases.forVietnamese("休憩中に疲れたら、連れて帰ってください。"), "休憩中に疲れたら、連れて帰ってください。", "staff themselves, tired");
        eq(JaNumberPhrases.forVietnamese("ベッドから落ちて、頭を打ちました。"), "利用者さんがベッドから落ちて、頭を打ちました。", "the resident fell");
    }

    /** falls, insulin and medicine told by staff, into Japanese (2026-12-27) */
    private static void fallsAndDoses() {
        for (String[] p : new String[][]{
                {"ne", "इन्सुलिन लगाउन बिर्सेँ।", "लगाउन=注射するの"}, {"ne", "बिहानको इन्सुलिन लगाउन भुलेँ।", "लगाउन=注射するの"}, {"ne", "क्रिम लगाउन बिर्सेँ।", ""},
                {"ne", "इन्सुलिन लगाएको छैन।", "लगाएको=注射"}, {"ne", "जुत्ता लगाएको छैन।", ""},
                {"ne", "उहाँ लडिरहनुभएको थियो, मैले देखिनँ।", "लडिरहनुभएको=倒れていました"}, {"ne", "उहाँ भुइँमा लडिरहनुभएको छ।", "लडिरहनुभएको=倒れています"},
                {"ne", "उहाँ छिमेकीसँग लडिरहनुभएको थियो।", ""}, {"ne", "उहाँ लड्दा म थिइनँ।", "लड्दा=転んだとき"}, {"ne", "युद्धमा लड्दा घाइते भए।", ""},
                {"vi", "Lúc tôi vào thì bà đang nằm dưới sàn.", "nằm dưới sàn=床の上に倒れて"}, {"vi", "Con mèo nằm dưới đất.", ""}, {"vi", "Ông thích nằm dưới sàn ngủ.", ""},
                {"vi", "Đừng để bà nằm dưới đất.", ""}, {"vi", "Cho bà uống nước có pha chất làm đặc nhé.", "chất làm đặc=とろみ剤"},
        }) eq(hints(p[0], "ja", p[1]), p[2], "falls and doses " + p[1]);
        // the source and its translation read side by side, both directions (2026-12-31)
        for (String[] p : new String[][]{
                {"बेलुका जुलाब दिनुहोस्।", "जुलाब=下剤"},
                {"जुलाबको औषधि खानुभयो।", "जुलाब=下剤"},
                {"हिजोदेखि जुलाब लागेको छ।", ""},
                {"आधा घण्टासम्म नढल्किनुहोस्।", "नढल्किनुहोस्=横にならないで"},
                {"एकातिर नढल्किनुहोस्।", ""},
                {"लडेँ, तर टाउकोमा ठोक्किएन।", "लडेँ=転んだ"},
                {"म झगडामा लडेँ।", ""},
                {"सार्नुअघि ब्रेक लागेको छ कि छैन हेर्नुहोस्।", "ब्रेक=ブレーキ"},
                {"एक्लै हिँड्न खोजे तुरुन्तै रोक्न जानुहोस्।", "रोक्न जानुहोस्=止めに行く"},
                {"बिहान हातमुख धोइदिनुहोस्।", "हातमुख=手と顔"},
                {"हजुरआमाले दायाँ कानले सुन्नुहुन्न।", "सुन्नुहुन्न=聞こえない"},
                {"बिहान चिनी धेरै घटेको थियो।", "चिनी=血糖値"},
                {"चियामा चिनी घटाउनुहोस्।", ""},
        }) eq(hints("ne", "ja", p[0]), p[1], "side by side " + p[0]);
        for (String[] p : new String[][]{
                {"बिहानको औषधि अझै दिएको छैन।", "बिहानको औषधि अझै खुवाएको छैन।"}, {"डाक्टरले औषधि अझै दिएको छैन।", "डाक्टरले औषधि अझै दिएको छैन।"},
                {"औषधि दिएको छैन।", "औषधि दिएको छैन।"},
        }) eq(SourceWords.ne(p[0]), p[1], "not given yet " + p[0]);
        for (String[] p : new String[][]{
                {"Tôi chưa cho bà uống thuốc buổi sáng.", "Tôi vẫn chưa cho bà uống 朝の薬."}, {"Chưa cho ông uống thuốc.", "Vẫn chưa cho ông uống thuốc."},
                {"Tôi vẫn chưa cho bà ăn.", "Tôi vẫn chưa cho bà ăn."}, {"Bác sĩ chưa cho bà về.", "Bác sĩ chưa cho phép bà về nhà."},
        }) eq(SourceWords.vi(p[0]), p[1], "not given yet " + p[0]);
        // bác sĩ, em gái, ông bà are one word: Bác đã sĩ đến chưa? was read as 手術はもう終わりましたか (2027-01-01)
        for (String[] p : new String[][]{
                {"Bác sĩ đến chưa?", "Bác sĩ đã đến chưa?"}, {"Bác sĩ có nói gì chưa?", "Bác sĩ đã nói gì chưa?"}, {"Chị ơi, bác sĩ về chưa ạ?", "Chị ơi, bác sĩ đã về chưa ạ?"},
                {"Bác sỹ khám cho bà chưa?", "Bác sỹ đã khám cho bà chưa?"}, {"Bác sĩ đã đến chưa?", "Bác sĩ đã đến chưa?"}, {"Y tá tiêm chưa?", "Y tá đã tiêm chưa?"},
                {"Bác sĩ sắp đến chưa?", "Bác sĩ sắp đến chưa?"}, {"Bác ngủ chưa?", "Bác đã ngủ chưa?"},
                {"Em gái bác đến chưa?", "Em gái bác đã đến chưa?"}, {"Ông bà ăn cơm chưa?", "Ông bà đã ăn cơm chưa?"}, {"Bà ngoại ngủ chưa ạ?", "Bà ngoại đã ngủ chưa ạ?"},
                {"Bạn cùng phòng về chưa?", "Bạn cùng phòng đã về chưa?"}, {"Chú ý nghe chưa?", "Chú ý nghe chưa?"}, {"Em trai bác biết chưa?", "Em trai bác biết chưa?"}, {"Anh ấy đến chưa?", "Anh ấy đã đến chưa?"},
        }) eq(SourceWords.vi(p[0]), p[1], "has the doctor " + p[0]);
    }

    /** emergencies and calls to the family, into Japanese (2026-12-27) */
    private static void emergencies() {
        for (String[] p : new String[][]{
                {"ne", "सास फेरिरहनुभएको छैन।", "सास फेरिरहनुभएको छैन=息をしていません"}, {"ne", "हजुरआमाले सास लिइरहनुभएको छैन।", "सास लिइरहनुभएको छैन=息をしていません"},
                {"ne", "सास राम्रोसँग फेरिरहनुभएको छैन।", ""}, {"ne", "राम्ररी सास फेरिरहनुभएको छैन।", "राम्ररी सास फेरिरहनुभएको छैन=息がうまくできていません"},
                {"ne", "उहाँको बोली अचानक लर्बरिएको छ।", "बोली अचानक लर्बरिएको=ろれつが回らない"}, {"vi", "Đến nhanh lên, ông bị hóc rồi!", "bị hóc=のどに詰まった Đến nhanh lên=早く来てください"},
                {"ne", "बोली लर्बरिएको छ।", "बोली लर्बरिएको=ろれつが回らない"}, {"ne", "नाडी पनि छैन।", "नाडी=脈"},
                {"vi", "Em không bắt được mạch.", "không bắt được mạch=脈が触れません"}, {"vi", "Không sờ thấy mạch.", "Không sờ thấy mạch=脈が触れません"},
                {"vi", "Đừng xê dịch bà.", "xê dịch=動かす"}, {"vi", "Đừng di chuyển bà.", "di chuyển=動かす"}, {"vi", "Đừng di chuyển xe.", ""},
                {"vi", "Ông ngã rồi, đến nhanh lên!", "đến nhanh lên=早く来てください"}, {"vi", "Anh ấy đến nhanh lên được không?", ""},
                {"vi", "Có mỗi mình em, ai đến giúp với.", "mỗi mình em=私一人だけ"}, {"vi", "Bà co giật rồi.", "co giật=けいれんを起こす"},
        }) eq(hints(p[0], "ja", p[1]), p[2], "emergency " + p[1]);
        eq(SourceWords.vi("Bảo con trai ông đến bệnh viện nhé."), "Hãy nói với con trai ông là đến bệnh viện nhé.", "tell the son");
        eq(SourceWords.vi("Bà bảo con trai ông đến rồi."), "Bà bảo con trai ông đến rồi.", "she said");
    }

    /** the handover, into Japanese (2026-12-27) */
    private static void handoverToJapanese() {
        for (String[] p : new String[][]{
                {"vi", "Lúc ăn ông bị sặc hai lần.", "bị sặc=むせる"}, {"vi", "Cho bà ăn từ từ kẻo sặc.", "sặc=むせる"}, {"vi", "Căn phòng sặc mùi thuốc lá.", ""},
                {"vi", "Người ca sau vẫn chưa đến.", "Người ca sau=次の勤務の人"}, {"vi", "Người ca trước quên ghi sổ.", "Người ca trước=前の勤務の人"}, {"vi", "Người ca sĩ đến rồi.", ""},
                {"vi", "Bà ba ngày nay chưa ăn gì.", "ba ngày nay=この3日間"}, {"vi", "Bà ngủ li bì từ sáng đến giờ.", "ngủ li bì=うとうと眠ってばかり"},
                {"vi", "Gọi thì chỉ mở mắt, không nói gì.", "Gọi thì chỉ mở mắt=呼んでも目を開けるだけ"},
                {"ne", "अर्को पालोको मान्छे अझै आएको छैन।", "अर्को पालोको मान्छे=次の勤務の人"}, {"ne", "अघिल्लो पालोको साथीले भन्यो।", "अघिल्लो पालोको साथी=前の勤務の人"}, {"ne", "अब मेरो पालो हो।", ""},
                {"ne", "पिसाबको रङ गाढा छ र कम आयो।", "कम आ=少なく出"}, {"ne", "आज मान्छे कम आयो।", ""}
        }) eq(hints(p[0], "ja", p[1]), p[2], "handover " + p[1]);
    }

    /** the handover between shifts (2026-12-27) */
    private static void handover() {
        for (String[] p : new String[][]{
                {"ne", "便は3日出ていません。", "便=दिसा"}, {"ne", "今日は便が出ました。", "便=दिसा"}, {"ne", "昨日から便が出ていません。", "便=दिसा"}, {"ne", "便がゆるいです。", "便=दिसा"},
                {"ne", "次の便は何時に出ますか。", ""}, {"ne", "郵便が出ました。", ""}, {"vi", "今朝、便が少し出ました。", "便=đại tiện"}, {"vi", "便が硬いです。", ""},
                {"ne", "次の交換は午後3時です。", "交換=फेर्ने काम"}, {"vi", "次の交換は午後3時です。", "交換=lần thay"}, {"ne", "ガーゼの交換をお願いします。", ""},
                {"ne", "目を離さないようにお願いします。", "目を離さないようにお願いします=नजर नहटाउनुहोस्"}, {"ne", "もし吐いたら、顔を横に向けてください。", "顔を横に向けて=अनुहार एकातिर फर्काइदिनु"},
                {"vi", "トイレの前に座り込んでいました。", "座り込ん=ngồi bệt"}, {"vi", "右足をかばって歩いています。", "足をかばって歩=đi khập khiễng vì đau chân"},
                {"vi", "水分は500ミリリットルしかとれていません。", "とれて=uống được"}, {"ne", "歩くときは横についてください。", "横について=छेउमै सँगै हिँड्नु"}
        }) eq(hints("ja", p[0], p[1]), p[2], "handover " + p[0] + " " + p[1]);
    }

    /** magi.538: what a resident complains of, and the signs of an emergency */
    private static void complaints() {
        for (String[] p : new String[][]{
                {"ne", "ja", "मलाई दिसा लागेको छ।", "दिसा लागेको छ=便がしたい"}, {"ne", "ja", "मलाई पातलो दिसा लागेको छ।", "पातलो दिसा=下痢"}, {"ne", "ja", "मलाई दिसा लागेको छैन।", "दिसा=便"}, {"ne", "ja", "हिजोदेखि दिसा लागेको छ।", "दिसा लागेको=下痢をする"}, {"vi", "ja", "Tôi buồn đi cầu.", "buồn đi cầu=便がしたい"},
                {"ne", "ja", "मेरो टाउको बेस्सरी दुखेको छ।", "बेस्सरी=ひどく"}, {"ne", "ja", "उहाँ बोलाउँदा बोल्नुहुन्न।", "बोलाउँदा बोल्नुहुन्न=呼びかけても返事がない"},
                {"ne", "ja", "मलाई जाडो लागिरहेको छ।", "जाडो लागिरहेको छ=寒い"},
                {"vi", "ja", "Tôi buồn đi ngoài.", "buồn đi ngoài=便がしたい"}, {"vi", "ja", "Tôi buồn quá.", ""}, {"vi", "ja", "Bà ngừng thở rồi.", "ngừng thở=呼吸が止まった"},
                {"vi", "ja", "Mau lên, bà không thở được.", "Mau lên=急いで"}, {"vi", "ja", "Bà gọi không trả lời.", "gọi không trả lời=呼んでも返事がない"},
                {"vi", "ja", "Gọi điện không trả lời.", ""}, {"vi", "ja", "Tôi nhìn mờ.", "nhìn mờ=ぼやけて見える"}, {"vi", "ja", "Tôi đi tiểu bị buốt.", "đi tiểu bị buốt=排尿のとき痛む"},
                {"ja", "ne", "今日はお風呂に入れないでください。", "お風呂に入れないでください=नुहाउन नदिनुहोस्"}, {"ja", "ne", "お風呂に入れてください。", ""},
                {"ja", "ne", "この薬は、かまずに飲み込んでください。", "かまずに飲み込=नचपाई निल्नु"}, {"ja", "ne", "着替えを済ませてください。", "着替えを済ませて=लुगा फेरिसक्नु"}
        }) eq(hints(p[0], p[1], p[2]), p[3], "complaint " + p[0] + ">" + p[1] + " " + p[2]);
    }

    /** magi.537: a permission came out in Nepali as "I can" or "can I?" */
    private static void permissions() {
        for (String[] p : new String[][]{
                {"左足に少しだけ体重をかけてもいいです。", "左足に少しだけ体重をかけてもかまいません。"}, {"お酒はだめですが、水は飲んでもいいですよ。", "お酒はだめですが、水は飲んでもかまいません。"},
                {"水を飲んでいいですよ。", "水を飲んでもかまいません。"}, {"もう食べてもいい", "もう食べてもかまいません"}, {"私の傘を使ってもいいですよ。", "私の傘を使ってもかまいません。"},
                {"先に帰ってもいいです。", "先に帰ってもいいですよ。"}, {"座ってもいいですよ。お茶を飲んでもいいですか？", "座ってもかまいません。お茶を飲んでもいいですか？"},
                // need not, very, said of oneself, asked, agreed with, set phrases
                {"食べなくてもいいです。", null}, {"食べなくていいです。", null}, {"とってもいいです。", null}, {"私は床で寝てもいいです。", null}, {"飲んでもいいですか。", null},
                {"お風呂に入ってもいいですね。", null}, {"安心していいですよ。", null}, {"これでいいです。", null}, {"安全でいいです。", null}
        }) eq(JaNumberPhrases.forNepali(p[0]), p[1] == null ? p[0] : p[1], "may " + p[0]);
        for (String[] p : new String[][]{{"今日はお風呂に入ってもいいです。", "お風呂に入=tắm"}, {"お風呂に入りましょう。", "お風呂に入=tắm"}, {"お風呂に入れてください。", ""}})
            eq(hints("ja", "vi", p[0]), p[1], "bath " + p[0]);
        eq(JaNeTranslator.validate("体重をかけてもかまいません。", "तौल दिए पनि हुन्छ।", java.util.Collections.emptyList(), "ne").toString(), "[]", "check of かまいません");
    }

    /** magi.535: bans and intervals the public model turned round, and "do not ... without ..." in Nepali */
    private static void bansAndIntervals() {
        for (String[] p : new String[][]{
                {"ja", "vi", "私が来るまで立たないでください。", "立たないでください=đừng đứng dậy"}, {"ja", "vi", "一人で立ち上がらないで。", "立ち上がらないで=đừng đứng dậy"},
                {"ja", "vi", "そこに立たないでください。", ""}, {"ja", "vi", "目立たないでください。", ""},
                {"ja", "vi", "薬は4時間以上あけて飲んでください。", "以上あけて=cách ít nhất"}, {"ja", "vi", "窓を開けてください。", ""},
                {"ja", "ne", "右足に体重をかけないでください。", "体重をかけないでください=भर नदिनुहोस्"}, {"ja", "ne", "まだ体重をかけてはいけません。", "体重をかけては=भर दिनु"},
                {"ne", "ja", "आमा लड्नुभएन।", "लड्नुभएन=転んでいません"}, {"ne", "ja", "उहाँ चुनाव लड्नुभएन।", ""},
                {"vi", "ja", "Đừng đi mà không vịn tay vịn.", "vịn tay vịn=手すりにつかまる"}, {"vi", "ja", "Bác bám vào tay vịn nhé.", "bám vào tay vịn=手すりにつかまる"},
                {"vi", "ja", "Đừng buông tay vịn ra.", ""}, {"vi", "ja", "Nắm tay vịn xe lăn nhé.", ""}
        }) eq(hints(p[0], p[1], p[2]), p[3], "bans " + p[0] + ">" + p[1] + " " + p[2]);
        for (String[] p : new String[][]{
                {"रेलिङ नसमाती नहिँड्नुहोस्।", "रेलिङ समातेर मात्र हिँड्नुहोस्।"}, {"रेलिङ नसमाती भर्‍याङ नओर्लनुहोस्।", "रेलिङ समातेर मात्र भर्‍याङ ओर्लनुहोस्।"},
                {"ब्रेक नलगाई नउठ्नुहोस् है।", "ब्रेक लगाएर मात्र उठ्नुहोस् है।"}, {"जुत्ता नलगाई बाहिर नजानुहोस्।", "जुत्ता लगाएर मात्र बाहिर जानुहोस्।"},
                // only one of the two is negative, another object, a verb that begins with न, verbs read right as they are
                {"रेलिङ नसमाती हिँड्नुहोस्।", null}, {"रेलिङ समाती नहिँड्नुहोस्।", null}, {"मलहम नलगाई नसुत्नुहोस्।", null}, {"चप्पल नलगाई बाहिर नजानुहोस्।", null}, {"रेलिङ नसमाती नुहाउनुहोस्।", null},
                {"डाक्टरलाई नसोधी औषधि नछोड्नुहोस्।", null}, {"रेलिङ नसमाती नहिँड्नुहोस् भनेको थिएँ।", null}
        }) eq(NeRequests.rewrite(p[0]), p[1] == null ? p[0] : p[1], "not without " + p[0]);
    }

    /** 2026-12-26: Vietnamese dates and intervals, symptom and care words the model read as something else */
    private static void datesAndSymptoms() {
        for (String[] p : new String[][]{
                {"Tuần sau, thứ tư, em nghỉ.", "Thứ tư tuần sau, em nghỉ."}, {"Thứ tư, chín giờ bác sĩ đến.", "Vào thứ tư, chín giờ bác sĩ đến."},
                {"Bà đi khám ngày mấy?", "Bà đi khám vào ngày bao nhiêu?"}, {"Hôm nay ngày mấy?", "Hôm nay ngày mấy?"}, {"Hôm nay là ngày bao nhiêu?", "Hôm nay là ngày bao nhiêu?"},
                {"Ngày mấy lần bà uống thuốc?", "Mỗi ngày mấy lần bà uống thuốc?"}, {"Bảy rưỡi tối bà đi ngủ.", "Bảy giờ rưỡi tối bà đi ngủ."}, {"Bà ở đây một năm rưỡi rồi.", "Bà ở đây một năm rưỡi rồi."},
                {"Bà nằm viện hai tuần rưỡi.", "Bà nằm viện hai tuần rưỡi."}, {"Tuần này bà ăn được.", "Tuần này bà ăn được."},
        }) eq(SourceWords.vi(p[0]), p[1], "dates " + p[0]);
        for (String[] p : new String[][]{{"Bà sinh năm một chín ba lăm.", "1935"}, {"Ông sinh năm một chín bốn hai.", "1942"}, {"Bà sinh năm một chín bốn mươi.", "1940"}})
            eq(String.valueOf(ViNormalizer.normalize(p[0]).contains(p[1])), "true", "year of birth " + p[0]);
        // magi.528: with the public model "careful not to choke" came out as "not saying it got stuck", "do not empty the bag" as "do not pour into the bag"
        for (String[] p : new String[][]{
                {"ja", "ne", "ご飯を喉に詰まらせました。", "喉に詰まらせ=घाँटीमा अड्कियो ご飯を喉に詰まらせ=घाँटीमा खाना अड्किने"}, {"ja", "ne", "ご飯を喉に詰まらせないように気をつけてください。", "ご飯を喉に詰まらせない=घाँटीमा खाना नअड्किने"},
                {"ja", "ne", "喉に詰まらせないように気をつけてください。", "喉に詰まらせない=घाँटीमा नअड्किने"},
                {"ja", "vi", "尿バッグを空にしないでください。", "空にしないで=đừng xả túi nước tiểu 尿バッグ=túi nước tiểu"}, {"ja", "vi", "尿バッグの中身を捨ててください。", "尿バッグの中身を捨て=đổ nước tiểu trong túi"},
        }) eq(hints(p[0], p[1], p[2]), p[3], "choking and the urine bag " + p[2]);
        // magi.527: năm is the digit five in a number, a year after sinh and after a month
        for (String s : new String[]{"Số điện thoại là không chín năm một chín ba hai bốn sáu.", "Gọi năm một chín ba hai giúp tôi.", "Số điện thoại của con tôi là năm một chín ba hai.", "Không ba năm một chín bốn hai bảy tám."})
            eq(String.valueOf(ViNormalizer.normalize(s).contains("năm 19")), "false", "not a year " + s);
        for (String[] p : new String[][]{{"Bà sinh tháng ba năm một chín ba hai.", "năm 1932"}, {"Ông sinh ngày hai tháng mười một năm một chín bốn lăm.", "năm 1945"}, {"Từ năm một chín bảy lăm bà ở đây.", "năm 1975"}, {"Bà ở phòng ba, sinh năm một chín ba hai.", "năm 1932"}, {"Một số người sinh năm một chín bốn mươi.", "năm 1940"}})
            eq(String.valueOf(ViNormalizer.normalize(p[0]).contains(p[1])), "true", "a year " + p[0]);
        for (String[] p : new String[][]{
                {"vi", "ja", "Bà ngã lần thứ hai tuần trước.", "月曜"}, {"vi", "ja", "Lần thứ ba tuần rồi bà ngã.", "火曜"}, {"vi", "ja", "Người thứ tư tuần sau là ai?", "水曜"}, {"vi", "ja", "Mũi thứ hai tuần sau tiêm.", "月曜"},
        }) eq(String.valueOf(hints(p[0], p[1], p[2]).contains(p[3])), "false", "the second time, not Monday: " + p[2]);
        for (String[] p : new String[][]{{"Thứ hai tuần trước bà ngã.", "先週の月曜日"}, {"Bà đi khám thứ tư tuần sau.", "来週の水曜日"}, {"Em nghỉ vào thứ ba tuần tới.", "来週の火曜日"}})
            eq(String.valueOf(hints("vi", "ja", p[0]).contains(p[1])), "true", "the weekday stays: " + p[0]);
        // digits told one by one after "the number is" (2026-12-26): 090 1234 5678 came out as 0238678, room 103 as 13 rooms
        for (String[] p : new String[][]{
                {"Số điện thoại của em là không chín không một hai ba bốn năm sáu bảy tám.", "Số điện thoại của em là 09012345678."},
                {"Gọi cho con trai bà số không tám không, ba một hai hai, bốn năm sáu bảy nhé.", "Gọi cho con trai bà số 080-3122-4567 nhé."},
                {"Số điện thoại là không chín năm một chín ba hai bốn sáu.", "Số điện thoại là 095193246."}, {"Số phòng là một không ba không?", "Số phòng là 103 không?"}, {"Số phòng của bà là hai không năm.", "Số phòng của bà là 205."},
                {"Bà gọi điện thoại cho con gái là một chuyện tốt.", "Bà gọi điện thoại cho con gái là một chuyện tốt."}, {"Số điện thoại của em là gì?", "Số điện thoại của em là gì?"},
                // magi.533: what is counted after the number stays apart from it
                {"Số điện thoại của em là không chín không, một hai ba bốn, năm sáu bảy tám.", "Số điện thoại của em là 090-1234-5678."}, {"Gọi số không tám không một hai ba, chín giờ tối nhé.", "Gọi số 080123, 9 giờ tối nhé."},
                {"Số phòng là một không hai, hai người.", "Số phòng là 102, hai người."}, {"Số phòng là hai không ba, ba bà ở đó.", "Số phòng là 203, ba bà ở đó."}, {"Số điện thoại là không chín không một hai, bốn năm phút nữa gọi.", "Số điện thoại là 09012, bốn năm phút nữa gọi."},
        }) eq(ViNormalizer.normalize(p[0]), p[1], "number told " + p[0]);
        eq(hints("vi", "ja", "Mũi một bà tiêm chưa?"), "Mũi một=1回目の注射", "injection");
        eq(hints("vi", "ja", "Mũi đầu tiên tiêm hôm qua."), "Mũi đầu tiên=1回目の注射", "injection, one hint");
        eq(String.valueOf(hints("ja", "vi", "旦那さんが迎えに来ました。").contains("旦那さん=chồng bác")), "true", "her husband");
        eq(String.valueOf(hints("ja", "vi", "私の旦那さんは会社員です。").contains("chồng bác")), "false", "my husband");
        eq(hints("vi", "ja", "Mũi thứ ba chưa có."), "Mũi thứ ba=注射の3回目", "injection 3");
        eq(hints("ja", "ne", "喉に詰まらせないように、ゆっくり食べてください。"), "喉に詰まらせない=घाँटीमा नअड्किने", "choking without the food");
        eq(hints("vi", "ja", "Số phòng là 103 không?"), "Số phòng=部屋番号", "room number");
        eq(hints("vi", "ja", "Đừng để bác ấy ngã."), "bác ấy=あの方 ngã=転ぶ", "let nobody fall");
        eq(hints("ne", "ja", "मेरो दाइ कतारमा काम गर्नुहुन्छ।"), "कतार=カタール", "Qatar");
        eq(hints("ne", "ja", "कतारमा बस्नुहोस्।"), "कतारमा बस्=列に並ぶ", "a queue");
        eq(hints("ne", "ja", "पैतालाको माथिल्लो भाग सुन्निएको छ।"), "पैतालाको माथिल्लो भाग=足の甲", "top of the foot");
        // hai mười một, mười năm phút: how a speech model writes 21 and 15 (2026-12-27); 125/80 came out as "100 and 20, 80"
        for (String[] p : new String[][]{
                {"Huyết áp là một trăm hai mười năm trên tám mười.", "Huyết áp là 125/80."}, {"Mạch là bảy mười sáu.", "Mạch là 76."},
                {"Nghỉ mười năm phút rồi đi tiếp nhé.", "Nghỉ 15 phút rồi đi tiếp nhé."}, {"Uống thuốc lúc bảy giờ mười năm phút.", "Uống thuốc lúc 7 giờ 15 phút."},
                {"Số là ba bảy chín mười hai lăm.", "Số là ba bảy chín 12 lăm."}, {"Đây là ca trực thứ tư trong tuần của em.", "Đây là ca trực thứ tư trong tuần của em."}, {"Đêm thứ ba ở viện, ông ngủ không yên.", "Đêm thứ ba ở viện, ông ngủ không yên."}, {"Mai trực đêm với em hôm qua.", "Mai trực đêm với em hôm qua."}, {"Mai em trực đêm.", "Ngày mai em trực đêm."}, {"Đêm thứ hai bà ngủ ngon.", "Đêm thứ Hai bà ngủ ngon."}, {"Ông nặng sáu mười hai cân.", "Ông nặng 62 kg."}, {"Bà uống nửa viên thuốc ngủ lúc chín giờ tối.", "Bà uống nửa viên thuốc ngủ lúc 9 giờ tối."}, {"Ông đi vệ sinh lúc một giờ đêm.", "Ông đi vệ sinh lúc 1 giờ đêm."},
                {"Hai mười một tháng mười có lịch khám.", "21 tháng mười có lịch khám."}, {"Ngày mười năm tháng một có họp.", "Ngày 15 tháng 1 có họp."},
                {"Đợi năm mười phút nhé.", "Đợi 5-10 phút nhé."}, {"Tôi làm ở đây mười năm rồi.", "Tôi làm ở đây mười năm rồi."}, {"Bác ấy bị bệnh mười năm trước.", "Bác ấy bị bệnh mười năm trước."},
                {"Thứ ba mười giờ có lịch khám.", "Thứ Ba mười giờ có lịch khám."}, {"Tháng hai mười ngày tôi nghỉ.", "Tháng 2 mười ngày tôi nghỉ."}, {"Ba mười giờ về.", "Ba mười giờ về."},
                // ten years in Japan, an elder brother or father in ten minutes, ten times a year
                {"Sau mười năm trên đất Nhật, tôi nhớ nhà.", "Sau mười năm trên đất Nhật, tôi nhớ nhà."}, {"Mười năm trên giường bệnh.", "Mười năm trên giường bệnh."},
                {"Anh Hai mười phút nữa tới.", "Anh Hai mười phút nữa tới."}, {"Chú Ba mười phút nữa tới.", "Chú Ba mười phút nữa tới."}, {"Ba mười phút nữa về.", "Ba mười phút nữa về."},
                {"Mỗi năm mười lần khám.", "Mỗi năm mười lần khám."}, {"Một năm mười ngày nghỉ.", "Một năm mười ngày nghỉ."}, {"Đợi ba mười phút nhé.", "Đợi 30 phút nhé."},
                {"Bà vào viện năm hai nghìn không trăm năm", "Bà vào viện năm 2005"},
                {"Tháng ba năm hai nghìn không trăm năm bà ngã", "Tháng 3 năm 2005 bà ngã"},
                {"Bà sinh năm một nghìn chín trăm bốn mươi năm", "Bà sinh năm 1945"},
                {"Năm hai nghìn không trăm mười năm bà bị ngã", "Năm 2015 bà bị ngã"},
                {"Đến năm hai nghìn không trăm năm mươi", "Đến năm 2050"},
                {"Năm hai nghìn không trăm hai mươi bà vào viện", "Năm 2020 bà vào viện"},
                {"Ông sống ở đây hai mươi năm rồi", "Ông sống ở đây 20 năm rồi"},
                {"Nhà này có từ hai trăm năm trước", "Nhà này có từ 200 năm trước"},
        }) eq(ViNormalizer.normalize(p[0]), p[1], "tens " + p[0]);
        for (String[] p : new String[][]{
                {"尿は朝から350ミリリットル出ました。", "尿が朝から350ミリリットル出ました。"},
                {"奥さんに食べさせてもらっていました。", "奥さんが食べさせてくれていました。"},
                {"娘さんにご飯を食べさせてもらいました。", "娘さんがご飯を食べさせてくれました。"},
                {"転んだところは誰も見ていません。", "利用者さんが転んだのを誰も見ていません。"},
                {"倒れるところを誰も見ていませんでした。", "倒れたのを誰も見ていませんでした。"},
                {"奥さんに食べさせてもらってください。", "奥さんに食べさせてもらってください。"},
                {"看護師さんに食べさせてもらっていいですか。", "看護師さんに食べさせてもらっていいですか。"},
                {"尿は薄い黄色です。", "尿は薄い黄色です。"},
                {"尿は出ました。", "尿は出ました。"},
                {"転んだところが青くなっています。", "転んだところが青くなっています。"},
                {"抗生剤は、症状がなくなっても最後まで飲んでください。", "症状がなくなっても、抗生剤は最後まで飲んでください。"},
                {"この薬は熱が下がっても、最後まで飲んでください。", "熱が下がっても、この薬は最後まで飲んでください。"},
                {"一人で立ち上がらないとは限りません。", "一人で立ち上がる可能性があります。"},
                {"また転ばないとは限りません。", "また転ぶ可能性があります。"},
                {"薬を間違えないとは限りません。", "薬を間違える可能性があります。"},
                {"急変しないとは限らないので、見ていてください。", "急変する可能性があるので、見ていてください。"},
                {"チーズを食べないとは限らないです。", "チーズを食べる可能性があります。"},
                {"一人で歩くかもしれません。", "一人で歩く可能性があります。"},
                {"吐いたものが気管に入ったかもしれません。", "吐いたものが気管に入った可能性があります。"},
                {"頭を打ったかもしれないです。", "利用者さんが頭を打った可能性があります。"},
                {"雨が降ったかもしれません。", "雨が降ったかもしれません。"},
                {"ご飯がのどに詰まって、声が出せません。", "食べ物がのどに詰まって、声が出せません。"},
                {"ご飯がおいしいです。", "ご飯がおいしいです。"},
                {"夜中に一人で立ち上がるかもしれないので、見ていてください。", "夜中に一人で立ち上がる可能性があるので、見ていてください。"},
                {"必ず治るとは限りません。", "必ず治るとは限りません。"},
                {"雨が降るかもしれません。", "雨が降るかもしれません。"},
                {"薬は最後まで飲んでください。", "薬は最後まで飲んでください。"},
                {"持ち上げたまま動かして、落ちるとかないよね。", "持ち上げたまま動かして、落ちる心配はないよね？"},
                {"途中で止まるとかないですよね。", "途中で止まる心配はないですよね？"},
                {"ベルトがずれるとかないよね？", "ベルトがずれる心配はないよね？"},
                {"誰か来るとかないよね。", "誰か来ることはないよね？"},
                {"転ぶとかなかったよね。", "転ぶことはなかったよね？"},
                {"落ちたりとかないよね。", "落ちたりしないよね？"},
                {"体を釣り上げたら、ゆっくり下ろしてください。", "体を持ち上げたら、ゆっくり下ろしてください。"},
                {"川上さんを釣り上げたら、目の前で止めてください。", "川上さんを持ち上げたら、目の前で止めてください。"},
                {"体をつり上げたら、ゆっくり下ろしてください。", "体を持ち上げたら、ゆっくり下ろしてください。"},
                {"リフトで吊って、車椅子に移します。", "リフトで持ち上げて、車椅子に移します。"},
                {"体を吊ったまま、止めないでください。", "体を持ち上げたまま、止めないでください。"},
                {"リフトで吊り下げたまま、待たせないでください。", "リフトで持ち上げたまま、待たせないでください。"},
                {"足がつりました。", "足がつりました。"},
                {"腕を三角巾で吊っています。", "腕を三角巾で吊っています。"},
                {"点滴の袋を吊り下げてください。", "点滴の袋を吊り下げてください。"},
                {"これから吊り上げますね。", "これから持ち上げますね。"},
                {"釣り下げている袋です。", "吊り下げている袋です。"},
                {"川で大きな魚を釣り上げました。", "川で大きな魚を釣り上げました。"},
                {"海で釣り上げた鯛です。", "海で釣り上げた鯛です。"},
                {"値段を釣り上げる店です。", "値段を釣り上げる店です。"},
                {"目を吊り上げて怒っています。", "目を吊り上げて怒っています。"},
                {"おむつとかないよね。", "おむつとかないよね。"},
                {"お茶とかないよね。", "お茶とかないよね。"},
                {"落ちるところを見ました。", "落ちるところを見ました。"},
        }) eq(SourceWords.ja(p[0]), p[1], "scene " + p[0]);
        eq(SourceWords.vi("Bác ơi bác uống thuốc chưa?"), "Bác ơi bác đã uống thuốc chưa?", "a call is not the subject");
        for (String[] p : new String[][]{
                {"ja", "ne", "この薬はグレープフルーツと一緒に飲めません。", "グレープフルーツ=ग्रेपफ्रुट"},
                {"ja", "vi", "まだ痰が切れていません。", "痰が切れていません=đờm không ra được"},
                {"ja", "vi", "顔の片方が下がっています。", "顔の片方=một bên mặt"},
                {"ja", "ne", "顔の片方が下がっています。", "顔の片方=अनुहारको एक छेउ"},
                {"ja", "vi", "脈が触れません。", "脈が触れ=bắt được mạch"},
                {"ja", "ne", "傷が化膿しています。", "化膿=पिप भरिएको"}, {"ja", "ne", "膝を立てないでください。", ""}, {"ja", "ne", "シーツにしわがあります。", "シーツにしわ=तन्ना मुजा परेको"},
                {"ja", "ne", "禁食を守ってください。", "禁食=केही नखाने 禁食を守=केही नखाने नियम पालना"}, {"ja", "ne", "今日は禁食にしないでください。", "禁食にしないで=खाना बन्द नगर्नुहोस्"},
                {"ja", "vi", "みぞおちが痛いです。", "みぞおち=vùng thượng vị"}, {"ja", "vi", "点滴が漏れています。", "点滴=dịch truyền"}, {"ja", "vi", "点滴をしています。", ""},
                {"ja", "vi", "尿バッグを空にしてください。", "尿バッグを空に=đổ nước tiểu trong túi"}, {"ja", "vi", "尿バッグはまだ空にしないでください。", "まだ=lúc này 空にしないで=đừng xả túi nước tiểu 尿バッグ=túi nước tiểu"},
                {"ja", "vi", "ゴミ箱を空にしないでください。", "ゴミ箱=thùng rác"}, {"ja", "vi", "膝を立ててください。", "膝を立て=co đầu gối lên"}, {"ja", "vi", "あごを引いてください。", "あごを引=thu cằm vào"},
        }) eq(hints(p[0], p[1], p[2]), p[3], "symptoms " + p[0] + ">" + p[1] + " " + p[2]);
    }

    /** magi.529: whom a round found asleep, and "not yet" in a request for Vietnamese (the examples of the Windows version) */
    private static void roundAndNotYet() {
        for (String[] p : new String[][]{{"巡視のときは眠っていました。", "巡視のときは、利用者さんは眠っていました。"}, {"2時の巡視では起きていました。", "2時の巡視では、利用者さんは起きていました。"},
                {"見回りに行ったら、目を覚ましていました。", "見回りに行ったら、利用者さんは目を覚ましていました。"}, {"おはようございます。巡視の時は良眠でした。", "おはようございます。巡視の時は、利用者さんは良眠でした。"}}) {
            eq(JaSubject.onARound(p[0]), p[1], "a round " + p[0]);
            eq(String.valueOf(JaNumberPhrases.forNepali(p[0]).contains("利用者さんは")), "true", "a round, for Nepali " + p[0]);
            eq(String.valueOf(JaNumberPhrases.forVietnamese(p[0]).contains("利用者さんは")), "true", "a round, for Vietnamese " + p[0]);
        }
        for (String s : new String[]{"巡視のとき、田中さんは眠っていました。", "巡視のとき、私は起きていました。", "巡視のあと、仮眠室で寝ました。", "巡視中に寝てしまいました。", "巡視のときは眠かったです。", "巡視に行ってきます。", "夜は眠っていました。"})
            eq(JaSubject.onARound(s), s, "no round " + s);
        for (String[] p : new String[][]{{"包帯はまだ外さないでください。", "今は包帯は外さないでください。"}, {"まだ車椅子から降りないでください。", "今は車椅子から降りないでください。"}, {"危ないです。まだ立たないでください。", "危ないです。今は立たないでください。"}})
            eq(JaNumberPhrases.forVietnamese(p[0]), p[1], "not yet " + p[0]);
        for (String s : new String[]{"まだ食べていません。", "痛いからまだ立たないでください。", "まだ痛いから立たないでください。", "今はまだ立たないでください。", "まだ熱があるので、入浴しないでください。", "まだですか。"})
            eq(String.valueOf(JaNumberPhrases.forVietnamese(s).contains("まだ")), "true", "yet stays " + s);
    }

    /** 2026-12-29, from the check of the Windows version: no pulse, no thickener, tablets as persons, "let me drink" */
    private static void pulseThickenerTablets() {
        for (String[] p : new String[][]{{"Ông không có mạch.", "Ông không có mạch đập."}, {"Có mạch không?", "Có mạch đập không?"}, {"Bệnh nhân mất mạch rồi.", "Bệnh nhân không còn mạch đập rồi."},
                {"Phòng này không có mạch điện."}, {"Mạch máu không có vấn đề."}, {"Phòng 302, hai viên.", "Phòng 302, hai viên thuốc."}, {"Phòng 302, 2 viên ạ.", "Phòng 302, 2 viên thuốc ạ."},
                {"Bà Suzuki, ba viên kẹo."}, {"Bà ăn thịt, hai viên."}, {"Sáng một viên, tối hai viên."}})
            eq(SourceWords.vi(p[0]), p[p.length - 1], "pulse, tablets " + p[0]);
        for (String[] p : new String[][]{{"पानीमा थिकनर नहाली खुवाएँ।", "बाक्लो नबनाई पानी खुवाएँ।"}, {"चियामा थिकनर नहालेर दिएँ।", "बाक्लो नबनाई चिया दिएँ।"}, {"पानीमा थिकनर हालेर खुवाएँ।"}})
            eq(SourceWords.ne(p[0]), p[p.length - 1], "thickener " + p[0]);
        for (String[] p : new String[][]{{"水を200ml飲ませてください。", "利用者さんに水を200ml飲ませてください。"}, {"朝も5mg、昼も5mg、夜も5mg飲ませてください。", "利用者さんに、朝も5mg、昼も5mg、夜も5mg飲ませてください。"}, {"朝は2錠、夜は1錠飲ませてください。"},
                {"水を飲ませてください。"}, {"私に水を200ml飲ませてください。"}, {"田中さんに水を200ml飲ませてください。"}, {"ろれつが回っていません。", "利用者さんはろれつが回っていません。"}, {"私はろれつが回っていません。"}, {"ろれつが回っていませんか？"}})
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "an amount, a sign " + p[0]);
        eq(hints("ne", "ja", "ब्रेक नलगाई ह्वीलचेयरबाट उठाएँ।"), "ब्रेक नलगाई=ブレーキをかけずに", "without the brake");
        eq(hints("ne", "ja", "ब्रेक नलगाई नउठाउनुहोस्।"), "", "not without the brake: no hint against the rewriting");
        eq(JaNeTranslator.validate("薬を取り違えないでください。", "औषधि एकअर्कासँग नसाट्नुहोस्।", java.util.Collections.emptyList(), "ne").toString(), "[]", "नसाट्नुहोस् is a not");
        eq(String.valueOf(nie.translator.rtranslator.jane.ir.NeAnalyzer.hasNegation("नसा देखिन्छ।")), "false", "नसा is a vein");
    }

    /** 2026-12-24: capitals of names (VietASR), who acts, everyday talk. Apart from main, which had grown to the size limit of a method. */
    private static void everydayTalk() {
        // --- the capitals of names and places, which the Vietnamese speech model leaves out (VietASR, 2026-12-24) ---
        for (String[] p : new String[][]{
                {"Chị hà ơi, qua đây giúp em", "Chị Hà ơi, qua đây giúp em"}, {"Nhờ anh hùng đưa bác xuống nhà ăn", "Nhờ anh Hùng đưa bác xuống nhà ăn"},
                {"Em gọi anh nam rồi mà anh ấy chưa đến", "Em gọi anh Nam rồi mà anh ấy chưa đến"}, {"Anh long đang ở phòng tắm", "Anh Long đang ở phòng tắm"},
                {"Chị trang bị ngã ở cầu thang", "Chị Trang bị ngã ở cầu thang"}, {"Cô trang bị cho mình nhiều kiến thức", "Cô trang bị cho mình nhiều kiến thức"},
                {"Chị mai nghỉ nhé", "Chị mai nghỉ nhé"}, {"Chị mai ơi, bác gọi chị kìa", "Chị Mai ơi, bác gọi chị kìa"}, {"Anh mai có đi làm không", "Anh mai có đi làm không"},
                {"Chị mai đang thay tã cho bà", "Chị Mai đang thay tã cho bà"}, {"Bác hoa mắt chóng mặt", "Bác hoa mắt chóng mặt"},
                {"Chị hoa cho bác uống thuốc rồi", "Chị Hoa cho bác uống thuốc rồi"}, {"Em thu tiền của bác rồi", "Em thu tiền của bác rồi"},
                {"Em thu dọn bàn ăn nhé", "Em thu dọn bàn ăn nhé"}, {"Chị thu đang dọn bàn", "Chị Thu đang dọn bàn"}, {"Anh bình tĩnh đi", "Anh bình tĩnh đi"},
                {"Anh bình vừa về nhà", "Anh Bình vừa về nhà"}, {"Bác tài ơi, cho tôi xuống đây", "Bác tài ơi, cho tôi xuống đây"}, {"Anh hùng cứu người", "Anh hùng cứu người"},
                {"Ông ấy là một anh hùng", "Ông ấy là một anh hùng"}, {"Chị hạnh phúc không", "Chị hạnh phúc không"}, {"Chị hạnh đau lưng nên nghỉ", "Chị Hạnh đau lưng nên nghỉ"},
                {"Bác sĩ sơn đã khám cho bà", "Bác sĩ Sơn đã khám cho bà"}, {"Bác thoa thuốc vào chân giúp em", "Bác thoa thuốc vào chân giúp em"},
                {"Bà thoa lên da nhé", "Bà thoa lên da nhé"}, {"Anh sơn lại tường", "Anh sơn lại tường"}, {"Anh thái rau giúp em", "Anh thái rau giúp em"},
                {"Anh thái đang nấu cơm", "Anh Thái đang nấu cơm"}, {"Chị lan xuống bếp rồi", "Chị Lan xuống bếp rồi"}, {"Bác minh mẫn lắm", "Bác minh mẫn lắm"},
                {"Hẹn gặp chị mai", "Hẹn gặp chị mai"}, {"Mai em gặp chị thảo", "Mai em gặp chị Thảo"}, {"Em tên là nguyễn thị hồng nhung ạ", "Em tên là Nguyễn Thị Hồng Nhung ạ"},
                {"Tôi tên là trần văn đức", "Tôi tên là Trần Văn Đức"}, {"Tên em là quế", "Tên em là Quế"}, {"Em tên là gì", "Em tên là gì"}, {"Thuốc này tên là gì", "Thuốc này tên là gì"},
                {"Chị hiền lắm", "Chị hiền lắm"}, {"Chị hiền đang trực", "Chị Hiền đang trực"}, {"Cô thư ký gọi bác", "Cô thư ký gọi bác"},
                {"Anh công nhận là đúng", "Anh công nhận là đúng"}, {"Chị kim tiêm cho bác rồi", "Chị kim tiêm cho bác rồi"}, {"Em nghe tiếng anh gọi", "Em nghe tiếng anh gọi"},
                {"Em học tiếng anh", "Em học tiếng Anh"}, {"Anh nói tiếng nhật giỏi quá", "Anh nói tiếng Nhật giỏi quá"}, {"Em viết nhật ký chăm sóc rồi", "Em viết nhật ký chăm sóc rồi"},
                {"Em cập nhật bản ghi chép rồi", "Em cập nhật bản ghi chép rồi"}, {"Em cao bằng chị", "Em cao bằng chị"}, {"Chúc bác ngủ ngon và bình an", "Chúc bác ngủ ngon và bình an"},
                {"Bác thái thịt nhỏ ra giúp em", "Bác thái thịt nhỏ ra giúp em"}, {"Chị phương pháp này dễ hơn", "Chị phương pháp này dễ hơn"},
                {"Em nhờ chị ngọc trông bà một chút", "Em nhờ chị Ngọc trông bà một chút"}, {"Hôm qua cô yến có đến thăm bà không", "Hôm qua cô Yến có đến thăm bà không"},
                {"Anh tuấn với chị linh trực đêm nay", "Anh Tuấn với chị Linh trực đêm nay"}, {"Chiều nay bác quang tắm lúc ba giờ", "Chiều nay bác Quang tắm lúc ba giờ"},
                {"Bác dũng cảm lắm", "Bác dũng cảm lắm"}, {"Anh dũng cũng bị sốt", "Anh Dũng cũng bị sốt"}, {"Chị vân nói bà ăn được một nửa", "Chị Vân nói bà ăn được một nửa"},
                {"Bác khoa nào", "Bác khoa nào"}, {"Chị ở khoa nội phải không", "Chị ở khoa nội phải không"}, {"Em về việt nam ăn tết", "Em về Việt Nam ăn tết"},
                {"Tháng sau em về nước", "Tháng sau em về nước"}, {"Người nhật bản rất lịch sự", "Người Nhật Bản rất lịch sự"}, {"Con gái bác sống ở mỹ", "Con gái bác sống ở Mỹ"},
                {"Hôm nay trời nắng, chị mai mới về", "Hôm nay trời nắng, chị mai mới về"}, {"Tôi quê ở nghệ an", "Tôi quê ở Nghệ An"}, {"Em sinh ra ở hà nội", "Em sinh ra ở Hà Nội"},
                {"Chị ấy sống ở sài gòn", "Chị ấy sống ở Sài Gòn"}, {"Tôi đến từ việt nam", "Tôi đến từ Việt Nam"}, {"Gia đình em ở hải phòng", "Gia đình em ở Hải Phòng"},
                {"Tháng sau tôi về việt nam", "Tháng sau tôi về Việt Nam"}, {"Tôi đã sống ở nhật bản ba năm", "Tôi đã sống ở Nhật Bản ba năm"},
                {"Con trai tôi làm việc ở hàn quốc", "Con trai tôi làm việc ở Hàn Quốc"}, {"Em muốn đi đà lạt", "Em muốn đi Đà Lạt"},
                {"Chồng tôi đang ở đài loan", "Chồng tôi đang ở Đài Loan"}, {"Mẹ tôi ở thanh hóa", "Mẹ tôi ở Thanh Hóa"}, {"Quê bác ở quảng ninh", "Quê bác ở Quảng Ninh"},
                {"Bạn tôi ở đà nẵng", "Bạn tôi ở Đà Nẵng"}, {"Em học tiếng nhật ở huế", "Em học tiếng Nhật ở Huế"}, {"Tôi thích món ăn thái lan", "Tôi thích món ăn Thái Lan"},
                {"Anh ấy là người trung quốc", "Anh ấy là người Trung Quốc"}, {"Ông từng làm việc ở nam phi", "Ông từng làm việc ở Nam Phi"},
                {"Con gái tôi học ở hoa kỳ", "Con gái tôi học ở Hoa Kỳ"}, {"Tôi đi máy bay từ hồ chí minh", "Tôi đi máy bay từ Hồ Chí Minh"}, {"Nhà em ở cần thơ", "Nhà em ở Cần Thơ"},
                {"Em ở bắc giang", "Em ở Bắc Giang"}, {"Tôi ở thái bình", "Tôi ở Thái Bình"}, {"Quê em ở nam định", "Quê em ở Nam Định"}, {"Em đến từ phú thọ", "Em đến từ Phú Thọ"},
                {"Tôi ở hải dương", "Tôi ở Hải Dương"}, {"Chị lan quê ở bắc ninh", "Chị Lan quê ở Bắc Ninh"},
                {"Tôi tên là y tá trưởng", "Tôi tên là y tá trưởng"}, {"Tên em là học sinh", "Tên em là học sinh"}, {"Tên em là như", "Tên em là Như"}, {"Con em nam hay nữ", "Con em nam hay nữ"},
                {"Cậu nam hay nữ vậy", "Cậu nam hay nữ vậy"}, {"Bác nam đang ngủ", "Bác Nam đang ngủ"}, {"Da chị hồng lên rồi", "Da chị hồng lên rồi"}, {"Má em hồng ra", "Má em hồng ra"},
                {"Chị hồng đang ngủ", "Chị Hồng đang ngủ"}, {"Chị thúy hồng lên lầu rồi", "Chị Thúy Hồng lên lầu rồi"}, {"Nhờ cô bích hồng đưa bác về phòng", "Nhờ cô Bích Hồng đưa bác về phòng"}, {"Em nghe tiếng anh rên suốt đêm", "Em nghe tiếng anh rên suốt đêm"}, {"Tiếng anh hét to quá", "Tiếng anh hét to quá"},
                {"Bà nói tiếng trung bình thường", "Bà nói tiếng trung bình thường"}, {"Em học tiếng trung", "Em học tiếng Trung"}})
            eq(ViCapitals.restore(p[0]), p[1], "capitals " + p[0]);
        // --- 私は for the model, where the speaker leaves himself out (JaSubject, 2026-12-24) ---
        String[] lunch = {"お昼は食べましたか？", "तपाईंले खाजा खानुभयो?"}, meal = {"ご飯を食べましたか？", "खाना खानुभयो?"}, mother = {"お母さんは食べましたか？", "आमाले खाना खानुभयो?"},
                hobby = {"趣味は何ですか？", "तपाईंको शौक के हो?"}, tanaka = {"田中さんはどうですか？", "तानाकाजी कस्तो हुनुहुन्छ?"},
                tanakaAte = {"田中さんは何を食べましたか？", "तानाकाले के खानुभयो?"}, child = {"お子さんはもう寝ましたか？", "बच्चा सुत्नुभयो?"}, asChild = {"子供の頃は何が好きでしたか？", "सानो छँदा तपाईंलाई के मन पर्थ्यो?"},
                drink = {"お酒はよく飲みますか？", "तपाईं धेरै रक्सी पिउनुहुन्छ?"}, well = {"元気です。", "सन्चै हुनुहुन्छ।"};
        for (Object[] p : new Object[][]{{lunch, "食べました。", "私は食べました。"}, {lunch, "はい、食べました。", "はい、私は食べました。"}, {lunch, "うどんを食べましたよ！", "私はうどんを食べましたよ！"},
                {lunch, "いえ、まだ食べていません。", "いえ、私はまだ食べていません。"}, {lunch, "お弁当を食べました。", "私はお弁当を食べました。"}, {lunch, "母と食べました。", "私は母と食べました。"},
                {lunch, "母が食べました。", "母が食べました。"}, {lunch, "田中さんは食べました。", "田中さんは食べました。"}, {lunch, "おいしかったです。", "おいしかったです。"}, {lunch, "一緒に食べますか？", "一緒に食べますか？"},
                {lunch, "食べてください。", "食べてください。"}, {lunch, "私も食べました。", "私も食べました。"}, {lunch, "薬が効いてきました。", "薬が効いてきました。"}, {meal, "食べました。", "私は食べました。"}, {mother, "食べました。", "食べました。"},
                {tanakaAte, "カレーを食べました。", "カレーを食べました。"}, {child, "もう寝ました。", "もう寝ました。"}, {asChild, "野球が好きでした。", "私は野球が好きでした。"},
                {lunch, "そうなんですよ、食べました。", "そうなんですよ、私は食べました。"},
                {drink, "月に一回くらい飲みますかね。", "私は月に一回くらい飲みますね。"}, {drink, "はい、飲みますかね。でも少しです。", "はい、私は飲みますね。でも少しです。"}, {drink, "あまり飲まないですね。", "私はあまり飲まないですね。"},
                {drink, "全然しないですね。", "私は全然しないですね。"}, {drink, "父は飲まないです。", "父は飲まないです。"}, {drink, "雨は降らないです。", "雨は降らないです。"}, {drink, "飲まないですか？", "飲まないですか？"}, {null, "あまり飲まないですね。", "あまり飲まないですね。"}, {null, "そうですよね、お酒は苦手です。", "そうですよね、私はお酒は苦手です。"}, {null, "納豆が嫌いだそうですよ。", "納豆が嫌いだそうですよ。"},
                {hobby, "毎日走っています。", "私は毎日走っています。"}, {hobby, "そうですね。料理が好きですね。", "そうですね。私は料理が好きですね。"}, {null, "食べました。", "食べました。"}, {null, "甘いものが好きです。", "私は甘いものが好きです。"},
                {null, "犬が好きです。", "私は犬が好きです。"}, {null, "我々は、そんなものを見たことがありません。", "我々は、そんなものを見たことがありません。"},
                {null, "国連はその国を非難したことがある。", "国連はその国を非難したことがある。"}, {null, "86歳の山本氏は、手紙を読むのが好きだ。", "86歳の山本氏は、手紙を読むのが好きだ。"},
                {null, "そうだなぁ、よく食べるし、散歩も大好きだよ。", "そうだなぁ、私はよく食べるし、散歩も大好きだよ。"}, {null, "京都は行ったことがある。", "私は京都は行ったことがある。"}, {null, "母は甘いものが好きです。", "母は甘いものが好きです。"}, {null, "甘いものが好きですね。", "甘いものが好きですね。"}, {null, "コーヒーは好きですか？", "コーヒーは好きですか？"},
                {null, "その映画は見たことがあります。", "私はその映画は見たことがあります。"}, {null, "転んだことがあります。", "転んだことがあります。"}, {null, "お酒は苦手なんです。", "私はお酒は苦手なんです。"},
                {null, "どちらも飲みますよ。でもご飯の時はお茶が好きです。", "どちらも飲みますよ。でも私はご飯の時はお茶が好きです。"}, {null, "いやー苦手です。", "いやー私は苦手です。"}, {null, "ですよね～焼き魚が大好きです。", "ですよね～私は焼き魚が大好きです。"},
                {null, "それからお恥ずかしいのですが、船には乗ったことがないです。", "それから私はお恥ずかしいのですが、船には乗ったことがないです。"}, {null, "演歌？なのかな、古い歌が好きです。", "演歌？なのかな、古い歌が好きです。"},
                {null, "もうご覧になったとは思うんですが、この映画が大好きです。", "もうご覧になったとは思うんですが、私はこの映画が大好きです。"}, {null, "あら、その歌は聞いたことがありますよ。", "あら、私はその歌は聞いたことがありますよ。"}}) {
            String[] asked = (String[]) p[0];
            List<String[]> talk = new ArrayList<>();
            if (asked != null) talk.add(asked);
            eq(JaSubject.add((String) p[1], asked == null ? null : asked[0], talk), (String) p[2], "who acts: " + p[1] + (asked == null ? "" : " after " + asked[0]));
        }
        for (String[] p : new String[][]{{"元気です。あなたは？", "元気です。"}, {"家で寝ています！ちなみに、そちらは？", "家で寝ています！"}, {"犬が好きです。 あなたは？", "犬が好きです。"},
                {"はい、この後は仕事です。そちらは？", "はい、この後は仕事です。"}, {"これから寝ます。そちらは？", "これから寝ます。"}, {"こちらは雨です。そちらは？", "こちらは雨です。"},
                {"これは私のタオルです。そちらは？"}, {"この薬は朝の分です。そちらは？"}, {"この薬は苦手です。あなたは？", "この薬は苦手です。"},
                {"あなたは？"}, {"次はあなたは？"}, {"元気です。あなたはどうですか？"}, {"元気です。あなたは何歳ですか？"}, {"元気ですか？"}})
            eq(JaSubject.withoutBack(p[0]), p[p.length - 1], "the question back: " + p[0]);
        for (String[] p : new String[][]{{"म ठीक छु।", "म ठीक छु। तपाईं नि?"}, {"म ठीक छु। तपाईं नि?"}, {"म ठीक छु, तपाईंलाई नि"}, {"मलाई पनि मन पर्छ नि।", "मलाई पनि मन पर्छ नि। तपाईं नि?"}, {""}})
            eq(JaSubject.withBack(p[0]), p[p.length - 1], "the question back, once: " + p[0]);
        for (String[] p : new String[][] {{"いい、自分でやるで。", "大丈夫です、私は自分でやります。"}, {"自分でできるから大丈夫です。", "大丈夫です、私は自分でできます。"}, {"「いい、一人でやるで」と言われる。", "「大丈夫です、私は一人でやります」と言われる。"},
                {"いい、自分で食べるで。", "大丈夫です、私は自分で食べます。"}, {"いいよ、自分で歩くで。", "大丈夫です、私は自分で歩きます。"}, {"自分で洗うからいい。", "大丈夫です、私は自分で洗います。"},
                {"自分でやるからいい？", "自分でやるからいい？"}, {"いい、自分でやるでしょう。", "いい、自分でやるでしょう。"}, {"いいです、自分でやってください。", "いいです、自分でやってください。"}, {"本人が自分でやるからいい。", "本人が自分でやるからいい。"},
                {"テーブル拭きを手伝ってくださる。", "ご本人がテーブル拭きを手伝ってくれます。"}, {"洗濯物をたたんでくださった。", "ご本人が洗濯物をたたんでくれました。"},
                {"田中さんがテーブル拭きを手伝ってくださる。", "田中さんがテーブル拭きを手伝ってくださる。"}, {"テーブル拭きを手伝ってくださる？", "テーブル拭きを手伝ってくださる？"}, {"窓を閉めてください。", "窓を閉めてください。"},
                {"いい、一人で立つな。", "いい、一人で立つな。"}, {"大丈夫、一人で歩くな。", "大丈夫、一人で歩くな。"}, {"大丈夫、自分でできるね。", "大丈夫、自分でできるね。"},
                {"薬を塗ってくださった。", "薬を塗ってくださった。"}, {"検査を行ってくださる。", "検査を行ってくださる。"}, {"着替えを手伝ってくださる。", "着替えを手伝ってくださる。"},
                {"大丈夫、自分でできるよ。", "大丈夫、自分でできるよ。"}, {"洗濯物を届けてくださった。", "洗濯物を届けてくださった。"}, {"エプロンを着けてくださる。", "エプロンを着けてくださる。"}, {"洗濯をしてくださる。", "ご本人が洗濯をしてくれます。"}})
            eq(JaNumberPhrases.forVietnamese(p[0]), p[1], "record " + p[0]);
        for (String[] p : new String[][] {{"廊下で職員を手招きで呼ばれ、水が欲しいと話される。", "廊下でご本人が職員を手招きで呼び、水が欲しいと話されました。"}, {"職員を呼ばれる。", "ご本人が職員を呼びます。"},
                {"田中さんは大きな声で職員を呼ばれました。", "田中さんは大きな声で職員を呼びました。"}, {"職員に呼ばれました。"}, {"名前を呼ばれました。"}, {"職員を呼ばれないでください。"},
                {"めいご様が来て下さる。", "姪御様が来て下さる。"}, {"昨日はおいごさんと話しました。", "昨日は甥御さんと話しました。"}, {"かめいごさんです。"},
                {"私の分は部屋に取ってあるから大丈夫。", "私の分は部屋に残してあるから大丈夫。"}, {"私の分は部屋取ってあるから大丈夫。", "私の分は部屋に残してあるから大丈夫。"}, {"部屋を取ってあります。"},
                {"スマホがバグってる。", "スマホが不具合が起きてる。"}, {"アプリがバグったので、直してください。", "アプリが不具合が起きましたので、直してください。"}, {"このアプリはバグが多いです。"}, {"デバッグっています。"}, {"利用者様に薬を渡すのを忘れてきました。"}, {"うさぎが、二羽います。"}, {"会社にスマホを忘れてきてしまった。", "会社にスマホを置き忘れました。"}, {"会社に忘れてきたよ。", "会社に置き忘れましたよ。"}, {"スマホを忘れてきた。"}, {"会社に忘れてきたスマホです。"}, {"若いころに覚えた歌を忘れてきました。"}, {"最近、すぐに忘れてきちゃった。", "最近、すぐに忘れてきてしまった。"}, {"だんだん人の名前を、本当に忘れてきた。"}, {"家に帰る道を忘れてきました。"}, {"前に習った漢字を忘れてきました。"}, {"施設に名前を忘れてきました。"}, {"施設に連絡を忘れてきました。"}, {"病院に予約を忘れてきました。"}, {"昔のことを、すぐに忘れてきました。"}, {"息子に約束を忘れてきました。"}, {"傘を家に忘れてきました。", "傘を家に置き忘れました。"}, {"病院に薬を忘れてきたから、取りに行きます。", "病院に薬を置き忘れましたから、取りに行きます。"}, {"五匹目です。", "五番目です。"}, {"魚は五匹目です。"}, {"六羽います。", "6羽の鳥がいます。"}, {"12羽。", "12羽の鳥。"}, {"千羽鶴を折りました。"}, {"鳥が六羽います。"}, {"積雪ゼロです。", "雪は積もっていません。"}, {"触らないよ。", "触りませんよ。"}, {"傷に触らないように気をつけて。"}, {"触らないでください。"},
                {"「眠れない」と言われる。", "「眠れない」とご本人が言っています。"}, {"家に帰りたいと言われる。", "家に帰りたいとご本人が言っています。"}, {"よく若いと言われる。"}, {"医師に「安静に」と言われる。"},
                {"先生から痛いと言われる。"}, {"日本は安全だと言われる。"}, {"「眠れない」と言われるか？"},
                {"プリンを冷蔵庫に入れてもらう。", "プリンを冷蔵庫に入れるように頼みます。"}, {"窓を開けてもらう？"}, {"窓を開けてもらいました。"},
                {"主治医に電話し、「今夜の血圧の薬は飲ませないでください」と言われる。", "主治医に電話し、「今夜の血圧の薬は飲ませないでください」と主治医が言っています。"}, {"ナースに報告し、「様子を見て」と言われる。", "ナースに報告し、「様子を見て」とナースが言っています。"}, {"娘様に連絡すると、「明日行きます」と言われました。", "娘様に連絡すると、「明日行きます」と娘様が言っていました。"}, {"主治医に電話し、家族から「入院は嫌だ」と言われる。"}, {"家族と話し、「延命は希望しない」と言われる。"}, {"娘様から電話。「入院させたい」と言われる。"},
                {"奥様は、廊下で職員を呼ばれました。", "奥様は、廊下で職員を呼びました。"}, {"隣の利用者様に職員を呼ばれる。", "隣の利用者様が職員を呼びます。"}, {"息子さんに職員を呼ばれました。", "息子さんが職員を呼びました。"}, {"田中さんは、息子さんに職員を呼ばれました。", "田中さんは、息子さんが職員を呼びました。"}, {"利用者様に名前を呼ばれました。"}, {"息子様に大声で職員を呼ばれる。"}, {"主治医に電話したが不在、「後でかけ直します」と言われる。"}, {"隣の利用者様に職員を呼ばれないように見守る。"}, {"腫瘍の部分は取ってある。"},
                {"くすりを勝手にやめないでください。", "くすりを勝手にやめないでください。"}, {"勝手にくすりをやめないでください。", "自分の判断で、くすりを飲むのをやめないでください。"}, {"このおくすりをやめないでください。", "このおくすりを飲むのをやめないでください。"}, {"目のくすりをやめないでください。"}, {"塗るくすりをやめないでください。"}})
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "record, for Nepali: " + p[0]);
        for (String[] p : new String[][] {{"3-10割", "30-100%"}, {"3～10割", "30-100%"}, {"5ー8割", "50-80%"}, {"3割〜8割", "30-80%"}, {"3から8割", "30%から80%"}, {"3割から8割", "30%から80%"}, {"2、3割", "20、30%"},
                {"8割から", "80%から"}, {"12/3 8割", "12/3 80%"}, {"12/3-8割", "12/3-80%"}, {"2割引", "2割引"}, {"3割か", "3割か"}, {"朝8割、昼10割", "朝80%、昼100%"}, {"居室1、8割", "居室1、80%"}, {"8割、10割", "80%、100%"},
                {"田中千歳さん、受付へどうぞ。", "田中千歳さん、受付へどうぞ。"}, {"千歳さんは今日休みです。", "千歳さんは今日休みです。"}, {"千才", "千才"}, {"三千歳", "3000歳"}, {"千人", "1000人"}, {"百歳まで", "100歳まで"}, {"九十歳です", "90歳です"}})
            eq(nie.translator.rtranslator.jane.text.KanjiNumber.toDigits(p[0]), p[1], "share " + p[0]);
        eq(hints("ja", "ne", "後遺症があります。"), "後遺症=दीर्घकालीन असर", "after-effects");
        eq(hints("ja", "ne", "お客様が来られました。"), "お客様=पाहुना", "a visitor");
        eq(hints("ja", "ne", "お客様が来店されました。"), "", "a customer");
        eq(hints("ja", "ne", "店にお客さんが来ました。"), "", "a customer in the shop");
        eq(JaNumberPhrases.forVietnamese("これから寝ます。そちらは？"), "これから寝ます。あなたは？", "the question back, for Vietnamese");
        eq(JaNumberPhrases.forVietnamese("これは私のタオルです。そちらは？"), "これは私のタオルです。そちらは？", "that one, not you, for Vietnamese");
        eq(JaSubject.add("食べました。", meal[0], java.util.Arrays.asList(tanaka, well, meal)), "食べました。", "who acts: the talk is about Tanaka-san");
        eq(JaSubject.add("食べました。", lunch[0], java.util.Arrays.asList(tanaka, well, lunch)), "私は食べました。", "who acts: but you were asked");
        eq(JaSubject.add("甘いものが好きです。", null, java.util.Arrays.asList(tanaka, well)), "甘いものが好きです。", "who acts: what Tanaka-san likes");
        eq(JaSubject.add("食べました。", "食べましたか？", java.util.Arrays.asList(tanaka, well)), "食べました。", "who acts: the question was not kept");
        eq(JaNumberPhrases.forVietnamese("コーヒーが大好きです。"), "私はコーヒーが大好きです。", "who acts, for Vietnamese");
        // --- everyday talk: said so that it came out as its opposite, words the model does not know (2026-12-24) ---
        for (String[] p : new String[][]{
            {"この料理はまずいです。", "この料理はおいしくないです。"}, {"病院のご飯はまずかったです。", "病院のご飯はおいしくなかったです。"}, {"このスープはまずくて飲めません。", "このスープはおいしくなくて飲めません。"}, {"まずい薬ですね。", "おいしくない薬ですね。"}, {"それはまずいですね。"}, {"まずは手を洗いましょう。"}, {"昔は細かったです。", "昔は痩せていました。"},
            {"前はもっと細かったんですよ。", "前はもっと痩せていたんですよ。"}, {"規則が細かったです。"}, {"最近、眠りが浅いです。", "最近、ぐっすり眠れないです。"}, {"眠りが浅くて疲れます。", "ぐっすり眠れなくて疲れます。"}, {"昨日は眠りが浅かったです。", "昨日はぐっすり眠れなかったです。"}, {"立つと目が回ります。", "立つとめまいがします。"},
            {"目が回って倒れました。", "めまいがして倒れました。"}, {"忙しくて目が回ります。"}, {"目が回るほど忙しいです。"}, {"朝が苦手です。", "朝起きるのが苦手です。"}, {"朝に弱いんです。", "朝起きるのが苦手なんです。"}, {"私は朝が弱いです。", "私は朝起きるのが苦手です。"}, {"朝は苦手なんですよ。", "朝起きるのが苦手なんですよ。"},
            {"日に焼けました。", "日焼けしました。"}, {"日に焼けて黒くなりました。", "日焼けして黒くなりました。"}, {"3日に焼けた家です。"}, {"私は猫舌なんです。", "私は熱い食べ物が苦手なんです。"}, {"猫舌なので冷ましてください。", "熱い食べ物が苦手なので冷ましてください。"}, {"足にタコができました。", "足の皮が硬くなりました。"},
            {"足の裏にタコがあります。", "足の裏の皮が硬くなっています。"}, {"タコが好きです。"}, {"たこ焼きを食べました。"}, {"野菜は嫌いじゃないです。", "野菜はわりと好きです。"}, {"この仕事は嫌いではありません。", "この仕事はわりと好きです。"}, {"お風呂は嫌いじゃないんですよ。", "お風呂はわりと好きなんですよ。"}, {"昔は嫌いではありませんでした。", "昔はわりと好きでした。"},
            {"運動は嫌いじゃないけど、時間がありません。", "運動はわりと好きだけど、時間がありません。"}, {"嫌いじゃないですか？"}, {"お肉、嫌いじゃないですよね。"}, {"納豆は嫌いなわけじゃないです。", "納豆はわりと好きです。"}, {"辛いものは平気です。", "辛いものは大丈夫です。"}, {"注射は平気ですか？"}, {"平気ですから、心配しないでください。", "大丈夫ですから、心配しないでください。"},
            {"平気で嘘をつきます。"}, {"何時間でも平気で寝ます。"}, {"好き嫌いはありません。", "嫌いな食べ物はありません。"}, {"食べられないものはありません。", "何でも食べられます。"}, {"はい、食べられないものは特にありません。", "はい、何でも食べられます。"}, {"食べられないものはありませんか？"}, {"食べられないものはありませんでした。"},
            {"田中さんは好き嫌いが多いです。", "田中さんは嫌いな食べ物が多いです。"}, {"食べ物の好き嫌いはありますか？", "嫌いな食べ物はありますか？"}, {"この映画は好き嫌いが分かれます。"}, {"財布を落としました。", "財布をなくしました。"}, {"お金を落としてしまいました。", "お金をなくしてしまいました。"}, {"トイレに財布を落としました。"}, {"スマホを落としました。"},
            {"カードを落として割ってしまいました。"}, {"昨日が誕生日でした。", "昨日が私の誕生日でした。"}, {"今日が誕生日ですか？"}, {"田中さんは、明日が誕生日です。"}, {"私は違うと思います。", "私はそうは思いません。"}, {"私は違うと思いますか？"}, {"私は三人兄弟です。", "兄弟は私を入れて三人です。"}, {"三人兄弟の長男です。"}, {"田中さんは三人兄弟です。"},
            {"何人兄弟ですか？"}, {"食わず嫌いではないです。"}, {"負けず嫌いじゃないです。"}, {"人間嫌いではありません。"}, {"そんなに嫌いじゃないです。", "わりと好きです。"}, {"眠りが浅い時があります。", "ぐっすり眠れない時があります。"},
            {"ですね。お互い気をつけましょう。", "そうですね。お互い気をつけましょう。"}, {"ですよね！また行きたいです。", "そうですよね！また行きたいです。"}, {"ですよね？"}, {"うわー大変ですね。", "うわー、大変ですね。"}, {"おー釣りですか！", "おー、釣りですか！"},
            {"あーそうですか。"}, {"えーっと、何でしたっけ。"}, {"それで持ちますか？", "それで大丈夫ですか？"}, {"お昼まで持ちますか？", "お昼まで大丈夫ですか？"}, {"お荷物、駅まで持ちますか？"},
            {"一緒ですね。私も毎日食べています。", "同じですね。私も毎日食べています。"}, {"みんな一緒ですね。"},
            {"家で寝ています。そちらは？", "家で寝ています。あなたは？"}, {"元気です！ちなみにそちらは？", "元気です！ちなみにあなたは？"}, {"そちらは？"}, {"そちらは雨ですか？"}, {"こちらは雨です。そちらはどうですか？"}})
            eq(JaNumberPhrases.apply(p[0]), p[p.length - 1], "everyday " + p[0]);
        for (String[] p : new String[][]{
            {"ja", "ne", "検温を行う。", "検温=तापक्रम जाँच"}, {"ja", "ne", "検温計はどこですか。", ""}, {"ja", "ne", "声掛けを行いました。", "声掛け=बोलेर जानकारी दिने"}, {"ja", "ne", "手続きのことは、事務所で聞いてください。", ""}, {"ja", "ne", "入院したときのことを覚えていますか？", ""}, {"ja", "ne", "野菜ときのこを炒めます。", "きのこ=च्याउ"}, {"ja", "ne", "兄弟はいますか？", "兄弟=दाजुभाइ दिदीबहिनी"},
            {"ja", "ne", "双子の兄弟が生まれました。", "双子=जुम्ल्याहा"}, {"ja", "ne", "おかずを残さず召し上がりました。", "残さず召し上が=सबै खानु"}, {"ja", "ne", "仲間が残りを拾いました。", "拾い=टिप्नु"},
            {"ja", "ne", "まだ一度もかまれてないです。", "かまれて=टोकेको"}, {"ja", "ne", "猫にかまれたことがあります。", "かまれた=टोकेको"}, {"ja", "ne", "犬にかまれました。", "かまれました=टोक्यो"}, {"ja", "ne", "好きなバンドが解散しました。", "解散=विघटन"},
            {"ja", "ne", "クラスは3時に解散しました。", ""}, {"ja", "ne", "警察がデモのグループを解散させました。", ""}, {"ja", "ne", "そうなんですよ！だから毎日歩いています。", "そうなんですよ=हो नि"}, {"ja", "ne", "そうなんですね。知りませんでした。", ""},
                {"ja", "ne", "私は元気ですが、あなたは？", "あなたは？=तपाईं नि?"}, {"ja", "ne", "明日、あなたは休みですか？", ""},
                {"ja", "ne", "海外に行ったことありますか？", "行ったこと=जानुभएको"}, {"ja", "ne", "ネパールに行ったことがありますか？", "行ったこと=जानुभएको"}, {"ja", "ne", "海外に行ったことがあります。", ""},
                {"ja", "ne", "前に入院したことはありますか？", "入院したこと=भर्ना हुनुभएको"}, {"ja", "ne", "行ったことを話しました。", ""}, {"ja", "ne", "車の免許を持っていません。", "車の免許=गाडी चलाउने लाइसेन्स"}, {"ja", "ne", "私が残りを拾いました。", "拾い=टिपेँ"},
            {"ja", "ne", "何かが落ちていたので、拾いました。", "拾い=टिपेँ"}, {"ja", "ne", "嫌いな食べ物はありません。", "嫌いな=मन नपर्ने"}, {"ja", "ne", "嫌いなわけがありません。", ""}, {"ja", "vi", "嫌いな人はいません。", "嫌いな=ghét"}, {"ja", "vi", "嫌いな野菜はありません。", ""},
            {"ja", "ne", "父は痩せています。", "痩せ=दुब्लो"}, {"ja", "ne", "少し痩せました。", ""}, {"ja", "ne", "痩せたいです。", ""}, {"ja", "ne", "寝坊が多いです。", "寝坊=ढिलो उठ्नु"}, {"ja", "ne", "今朝は寝坊しました。", "寝坊=ढिलो उठेँ"},
            {"ja", "ne", "床を掃きました。", "掃き=बढारेँ"}, {"ja", "ne", "床を掃いてください。", "掃いて=बढार्नु"}, {"ja", "ne", "床を掃いてから帰ります。", "掃いて=बढारेर"}, {"ja", "ne", "床を掃いて、少し休みました。", "掃いて=बढारेर"}, {"ja", "ne", "床を掃いているところです。", "掃いて=बढार्नु"},
            {"ja", "ne", "床を掃きませんでした。", "掃き=बढारिनँ"}, {"ja", "ne", "母が床を掃きました。", "掃き=बढार्नु"}, {"ja", "ne", "布団を敷いておきました。", "布団を敷い=ओछ्यान लगाएँ"}, {"ja", "ne", "布団を敷いたら教えてください。", "布団を敷い=ओछ्यान लगाउनु"},
            {"ja", "ne", "田中さんは布団を敷きました。", "布団を敷き=ओछ्यान लगाउनु"}, {"ja", "ne", "今日は早退しました。", "早退=चाँडै घर गएँ"}, {"ja", "ne", "今日は早退します。", "早退=चाँडै घर जानु"}, {"ja", "ne", "日焼けしました。", "日焼け=घामले डढेँ"},
            {"ja", "ne", "二度寝してしまいました。", "二度寝=फेरि सुतेँ"}, {"ja", "ne", "病気が再発しました。", "再発=फेरि बल्झियो"}, {"ja", "ne", "再発しないか心配です。", "再発=फेरि बल्झिनु"}, {"ja", "ne", "指を挟まれました。", "挟まれ=च्यापियो"},
            {"ja", "ne", "腰が抜けました。", "腰が抜け=खुट्टा लुलो भएर उठ्न सकिनँ"}, {"ja", "ne", "父が車にはねられました。", "車にはねられ=गाडीले ठक्कर दियो"}, {"ja", "ne", "背中をさすりました。", "さすり=सुमसुम्याएँ"}, {"ja", "ne", "ご飯をよそいました。", "よそいました=पस्किएँ"},
            {"ja", "ne", "海外に行ったことがありません。", "行ったことがありません=कहिल्यै गएको छैन"}, {"ja", "ne", "京都に行ったことはありませんか？", ""}, {"ja", "ne", "朝ご飯は食べません。", "食べません=खाँदिनँ"}, {"ja", "ne", "一緒に食べませんか？", ""}, {"ja", "ne", "昨日は食べませんでした。", ""},
            {"ja", "ne", "まだ食べないでください。", "まだ=अहिले 食べないでください=नखानुहोस्"}, {"ja", "ne", "食べすぎてお腹が苦しいです。", "お腹が苦し=पेट भारी"}, {"ja", "vi", "苦いものは苦手です。", "苦いもの=đồ đắng"}, {"ja", "vi", "苦い経験をしました。", ""},
            {"ja", "ne", "定期を忘れました。", "定期=रेलको पास"}, {"ja", "ne", "実家は遠いです。", "実家=आमाबाबुको घर"}, {"ja", "ne", "実家の母から電話がありました。", ""}, {"ja", "ne", "虫歯があります。", ""}, {"ja", "ne", "朝寝坊は気持ちいいです。", "朝寝坊=ढिलो उठ्नु"},
            {"ja", "ne", "虫歯が痛いです。", "虫歯=कीराले खाएको दाँत"}, {"ja", "vi", "休みの日は家でダラダラしています。", "ダラダラ=lười biếng"}, {"ja", "vi", "だらだらした汗が出ます。", ""}, {"ja", "vi", "喉がイガイガします。", "イガイガ=ngứa rát"},
            {"ja", "ne", "最近、お腹が出てきました。", "お腹が出=भुँडी लागेको"}, {"ja", "vi", "最近、お腹が出てきました。", "お腹が出=bụng phệ"}, {"ja", "ne", "お腹が痛いです。", ""}, {"ja", "vi", "息子は足が速いです。", "足が速=chạy nhanh"}, {"ja", "vi", "このお粥は薄いです。", "薄=loãng"},
            {"ja", "vi", "この本は薄いです。", ""}, {"ja", "ne", "父は几帳面です。", "几帳面=सबै काम मिलाएर गर्ने स्वभाव"}, {"ja", "ne", "母は涙もろいです。", "涙もろ=सजिलै आँसु आउने"}, {"ja", "ne", "いとこに会いました。", "いとこ=कजिन"}, {"ja", "ne", "遠いところから来ました。", ""},
            {"vi", "ja", "Chị Hiền đang trực.", "trực=当直 Chị Hiền=ヒエンさん"}, {"vi", "ja", "Tôi đang trực tiếp nói chuyện với bác ấy.", "bác ấy=あの方"}, {"vi", "ja", "Y tá trực đã kiểm tra rồi.", "Y tá trực=当直の看護師"},
            {"vi", "ja", "Phòng trực ở tầng hai.", "Phòng trực=当直室"}, {"vi", "ja", "Tuần này em trực ba đêm.", "trực ba đêm=夜勤3回"}})
            eq(hints(p[0], p[1], p[2]), p[3], "everyday hint " + p[1] + " " + p[2]);
        // care words that came out wrong (2026-12-24), what must stay as it is, and requests not to do something before another act
        for (String[] p : new String[][]{{"ja", "ne", "朝は何も食べないで来てください。", "何も食べないで=केही नखाईकन"}, {"ja", "ne", "円座を使うと、お尻が楽になります。", "円座=बीचमा प्वाल भएको गद्दी"},
                {"ja", "vi", "円座を使うと、お尻が楽になります。", "円座=đệm tròn có lỗ お尻=mông"}, {"ja", "ne", "円座になって、みんなで歌いましょう。", ""}, {"ja", "vi", "円座で話しましょう。", ""},
                {"ja", "ne", "検査が終わるまで、待っていてください。", "終わるまで=सकिन्जेलसम्म"}, {"ja", "vi", "脈が速くなっています。", "脈=mạch đập"},
                {"ja", "ne", "ドアに指をはさんで、血が出ています。", "はさんで=च्यापिएर"}, {"ja", "ne", "傷をなめないで、呼んでください。", "なめないで=नचाटीकन"}, {"ja", "ne", "熱いものを持たせないでください。", "持たせないでください=समाउन दिनु हुँदैन"}, {"ja", "ne", "お風呂では一人にさせないでください。", "一人にさせないでください=एक्लै नछोड्नुहोस्"},
                {"ja", "ne", "電気は消さないで、寝てください。", "消さないで=बन्द नगरीकन"}, {"ja", "ne", "電気は消さないでください。", "消さないでください=बन्द गर्नु हुँदैन"}})
            eq(hints(p[0], p[1], p[2]), p[3], "care hint " + p[1] + " " + p[2]);
        // one thing left undone: said, for Nepali, for Vietnamese
        for (String[] p : new String[][]{
                {"薬だけ飲んでいません。", "薬だけ飲んでいません。", "薬だけは、飲んでいません。"},
                {"田中さんは、朝の薬だけ飲んでいないんです。", "田中さんは、朝の薬だけ飲んでいないんです。", "田中さんは、ただ朝の薬だけは飲んでいないんです。"},
                {"血圧だけまだ測っていないので、お願いします。", "血圧だけまだ測っていないので、お願いします。", "血圧だけは、まだ測っていないので、お願いします。"},
                {"飲んでいないのは、薬だけです。", "薬だけ飲んでいません。", "薬だけは、飲んでいません。"},
                {"飲まなかったのは、水だけです。", "水だけ飲みませんでした。", "水だけは、飲みませんでした。"},
                {"食べられなかったのは、魚だけでした。", "魚だけ食べられませんでした。", "食べられなかったのは、魚だけでした。"},
                {"田中さんがまだ食べていないのは、おかずだけです。", "田中さんは、おかずだけまだ食べていません。", "田中さんがまだ食べていないのは、おかずだけです。"},
                {"田中さんが飲んでいないのは、薬だけです。", "田中さんは、薬だけ飲んでいません。", "田中さんは、ただ薬だけは飲んでいません。"},
                {"まだ飲んでいないのは、夜の薬だけです。", "夜の薬だけまだ飲んでいません。", "まだ飲んでいないのは、夜の薬だけです。"},
                {"夜の薬だけまだ飲んでいませんか？", "夜の薬だけは、まだ飲んでいないのですか？"},
                {"まだ食べていないのは、おかずだけですか？", "おかずだけは、まだ食べていないのですか？"},
                {"測っていないのは、体温だけですか？", "体温だけ、測っていないのですか？", "体温だけは、測っていないのですか？"},
                {"まだ飲んでいないのは、田中さんだけですか？"},
                {"粉薬だけ飲めません。"}, {"水だけ飲みました。"}, {"水しか飲みませんでした。"}, {"薬だけ飲んでいませんか？"}, {"薬だけ飲まないでください。"}, {"飲んでいないのは、田中さんだけです。"}, {"お風呂だけ入っていません。"},
        }) {
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length == 1 ? 0 : 1], "only one left, Nepali " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "only one left, Vietnamese " + p[0]);
        }
        for (String[] p : new String[][]{{"独語が多くて、眠れていません。", "独り言が多くて、眠れていません。"}, {"独語学を学んでいます。"}, {"独語で話してください。"}, {"離設しました。"}, {"次に来る日は何曜日ですか？", "次回は何曜日ですか？"}, {"息をしていません。", "利用者さんの息が止まっています。"}, {"けいれんしました。", "けいれんを起こしました。"},
                {"あおむけで寝てください。", "仰向けで寝てください。"}, {"私のそばを離れないでね。", "私の側を離れないでね。"}, {"立たないで、ここで待っていてください。", "ここで待っていてください。立たないでください。"},
                {"窓は開けたままにしておいてください。", "窓は開けておいてください。"}, {"勝手に薬をやめないでください。", "自分の判断で、薬を飲むのをやめないでください。"}, {"年子の弟がいます。", "1歳違いの弟がいます。"},
                {"目薬をやめないでください。"}, {"塗り薬をやめないでください。"}, {"湿布薬をやめないでください。"}, {"目のお薬をやめないでください。"}, {"お薬をやめないでください。", "お薬を飲むのをやめないでください。"},
                {"窓を開けたままでいいですか？"}, {"横に立たないで待っていてください。"}, {"立たないで待っていてもらえますか？", "待っていてもらえますか？立たないでください。"}})
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "care word " + p[0]);
        for (String[] p : new String[][]{{"何度呼んでも返事がありません。", "何度声をかけても返事がありません。"}, {"名前を呼んでも反応が鈍いです。"}, {"熱が37度5分あります。", "熱が37.5度あります。"}})
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "for Vietnamese " + p[0]);
        for (String[] p : new String[][] {{"ブレーキをかけないで、離れないでください。", "ブレーキをかけずに離れないでください。"}, {"ブレーキをかけないで、そばを離れないでください。", "ブレーキをかけずに離れないでください。"},
                {"手を洗わないで、食べないでください。", "手を洗わずに食べないでください。"}, {"手袋をしないで、触らないでください。", "手袋をせずに触らないでください。"}, {"手袋をつけずに触らないで。", "手袋をつけずに触らないで。"},
                {"鍵をかけないで出かけないでください。", "鍵をかけてから出かけてください。"}, {"鍵をかけないで出かけないでね。", "鍵をかけてから出かけてね。"},
                // with 、 it can be two bans, 済みました is no request: a ban must not come out as leave to go (PR 170 review)
                {"鍵をかけないで、出かけないでください。", "鍵をかけないで、出かけないでください。"}, {"今日は鍵をかけないで、外出しないでください。", "今日は鍵をかけないで、外出しないでください。"}, {"鍵をかけないで出かけないで済みました。", "鍵をかけないで出かけないで済みました。"}, {"鍵をかけずに外出しないでくださいね。", "鍵をかけてから外出してくださいね。"},
                {"走らないで、押さないでください。", "走らないで、押さないでください。"}, {"ブレーキをかけないで、待っていてください。", "ブレーキをかけないで、待っていてください。"}, {"鍵をかけないでください。", "鍵をかけないでください。"}})
            eq(JaNumberPhrases.forVietnamese(p[0]), p[1], "not without " + p[0]);
        eq(JaNumberPhrases.forVietnamese("田中さんが離設しました。"), "田中さんが無断外出しました。", "care word, Vietnamese");
        for (String[] p : new String[][]{{"हजुर धन्यवाद", "हजुर धन्यवाद"}, {"हजुर नमस्ते", "हजुर नमस्ते"}})
            eq(NeNumberNormalizer.forNeJa(p[0]), p[1], "a lone हजुर before a greeting");
        // a pattern that cannot be read leaves out its own rule only
        int before = Patterns.refused();
        eq(String.valueOf(Patterns.of("(").matcher("(").find()) + (Patterns.refused() - before), "false1", "an unreadable pattern finds nothing");
        eq(String.valueOf(before), "0", "every pattern of the tables is readable");
    }

    /** Sentences the desk check of PR 170 found: no hint where it would be wrong, and the hint kept beside them. (main is at the size limit of a method.) */
    private static void reviewed() {
        String[] vi = {
                "Sáu tháng sau nữa khám lại.", "", "Năm tuần sau nữa mới khỏi.", "", "Mười năm sau nữa tôi về nước.", "", "Nửa tháng sau nữa thuốc hết.", "", "Hai mươi năm sau nữa tôi về nước.", "",
                "Hai tuần trước nữa ông bị ngã.", "", "Ba tháng trước nữa ông nhập viện.", "", "Ba năm trước nữa ông nhập viện.", "", "Phòng số năm kia có người gọi.", "", "Người thứ năm kia là ai?", "",
                "Thứ Năm tuần sau nữa em nghỉ.", "tuần sau nữa=再来週", "Thứ Sáu tuần sau nữa em nghỉ.", "tuần sau nữa=再来週", "Thứ Hai tuần trước nữa ông bị sốt.", "tuần trước nữa=先々週",
                "Tháng sáu năm sau nữa tôi thi.", "năm sau nữa=再来年", "Năm trước nữa tôi sang Nhật.", "Năm trước nữa=おととし", "Hồi năm kia ông nhập viện.", "năm kia=おととし"};
        for (int i = 0; i < vi.length; i += 2) eq(hints("vi", "ja", vi[i]), vi[i + 1], "date hint " + vi[i]);
        String[] ja = {
                "手は片方しか動きません。", "", "片方しか見えません。", "", "耳は片方しか聞こえません。", "", "足は片方だけ動きます。", "", "親は片方しかいません。", "",
                "靴下が片方しかありません。", "靴下=tất 片方しか=chỉ có một chiếc", "補聴器を片方しかつけていません。", "片方しか=chỉ có một chiếc", "靴下の片方がありません。", "靴下=tất 片方=một chiếc"};
        for (int i = 0; i < ja.length; i += 2) eq(hints("ja", "vi", ja[i]), ja[i + 1], "one of a pair " + ja[i]);
        String[] source = {
                "Mấy hôm kìa trời lạnh.", "Mấy hôm trước trời lạnh.", "Anh tắt ga điều hòa chưa?", "Anh đã tắt ga điều hòa chưa?", "Bật ga điều hoà.", "Bật ga điều hoà.", "Anh tắt ga bếp chưa?", "Anh đã tắt ga bếp chưa?"};
        for (int i = 0; i < source.length; i += 2) eq(ViNormalizer.normalize(source[i]), source[i + 1], "left alone " + source[i]);
    }

    /** magi.534: 〜ず、〜してください as 〜ないで、 for Nepali */
    private static void notButDo() {
        for (String[] p : new String[][]{
                {"一人で立たず、ナースコールを押してください。", "一人で立たないで、ナースコールを押してください。"},
                {"一人で立たず呼んでください。", "一人で立たないで、呼んでください。"},
                {"電気を消さず、そのままにしてください。", "電気を消さないで、そのままにしてください。"},
                {"勝手に出かけず、待っていてください。", "勝手に出かけないで、待っていてください。"},
                {"立ち上がらず待っていてください。", "待っていてください。立ち上がらないでください。"},
                {"一人で立たないで、待っていてください。", "待っていてください。一人で立たないでください。"},
                {"自分で車椅子から降りないで、待っていてください。", "待っていてください。自分で車椅子から降りないでください。"},
                {"床に寝ず、私を呼んでください。", "床に寝ないで、私を呼んでください。"},
                {"必ず、呼んでください。", "必ず、呼んでください。"},
                {"まず、手を洗ってください。", "まず、手を洗ってください。"},
                {"思わず、笑ってください。", "思わず、笑ってください。"},
                {"とりあえず、座ってください。", "とりあえず、座ってください。"},
                {"構わず、進めてください。", "構わず、進めてください。"},
                {"相変わらず、元気でいてください。", "相変わらず、元気でいてください。"},
                {"薬を飲まず、寝ました。", "薬を飲まず、寝ました。"},
                {"水を飲まずに来てください。", "水を飲まずに来てください。"},
                {"無理をせず、休んでください。", "無理をせず、休んでください。"},
        }) eq(JaNumberPhrases.forNepali(p[0]), p[1], "ず " + p[0]);
        eq(JaNumberPhrases.forVietnamese("電気を消さず、そのままにしてください。"), "電気を消さず、そのままにしてください。", "ず, Vietnamese: as it was");
    }

    /** "remove the rail and do not go", "do not let others take medicine" */
    private static void bansMisread() {
        for (String[] p : new String[][]{
                {"柵を外して行かないでください。", "柵を外したまま行かないでください。"},
                {"点滴を抜いて行かないでください。", "点滴を抜いたまま行かないでください。"},
                {"手を洗わないで触らないでください。", "手を洗う前に触らないでください。"},
                {"手を洗わないでください。", "手を洗わないでください。"},
                {"窓を開けて行かないでください。", "窓を開けて行かないでください。"},
        }) eq(JaNumberPhrases.forNepali(p[0]), p[1], "ban " + p[0]);
        for (String[] p : new String[][]{
                {"ほかの人の薬を飲ませないでください。", "利用者さんにほかの人の薬を飲ませないでください。"},
                {"意識がなかったら、水を飲ませないでください。", "意識がなかったら、利用者さんに水を飲ませないでください。"},
                {"トイレに一人で行かせないでください。", "利用者さんをトイレに一人で行かせないでください。"},
                {"ほかの人に触らないでください。", "ほかの人に触れないでください。"},
                {"私に飲ませないでください。", "私に飲ませないでください。"},
                {"田中さんに薬を飲ませないでください。", "田中さんに薬を飲ませないでください。"},
                {"子どもに食べさせないでください。", "子どもに食べさせないでください。"},
                {"薬を飲まないでください。", "薬を飲まないでください。"},
        }) eq(JaNumberPhrases.forVietnamese(p[0]), p[1], "ban, Vietnamese " + p[0]);
        for (String[] p : new String[][]{
                {"ne", "素手で触らないでください。", "素手=नाङ्गो हात"}, {"vi", "転んだら、すぐに起こさないでください。", "起こさないで=đừng đỡ dậy"},
                {"vi", "薬を混ぜないでください。", "混ぜないで=đừng trộn"}, {"vi", "急かさないでください。", "急かさないで=đừng hối thúc"}})
            eq(String.valueOf(FixedTerms.add("ja", p[0], p[1], new java.util.ArrayList<>()).stream().anyMatch(t -> (t.source + "=" + t.target).equals(p[2]))), "true", "ban, hint " + p[1]);
    }

    /** "leave the room, please do not" for 部屋から出て行かないでください */
    private static void notToLeaveTheRoom() {
        for (String[] p : new String[][]{
                {"部屋から出て行かないでください。", "部屋から外へ行かないでください。"},
                {"一人で部屋から出ないでください。", "一人で部屋から外へ行かないでください。"},
                {"食堂から出ていかないでください。", "食堂から外へ行かないでください。"},
                {"夜は廊下に出ないでください。", "夜は廊下に行かないでください。"},
                {"黙って出て行かないでください。", "何も言わずに出て行かないでください。"},
                {"黙って部屋を出ないでください。", "何も言わずに部屋から外へ行かないでください。"},
                {"黙って帰らないでください。", "何も言わずに帰らないでください。"},
                {"黙っていないでください。", "黙っていないでください。"},
                {"黙って座っていてください。", "黙って座っていてください。"},
                {"黙って食べないでください。", "黙って食べないでください。"},
                {"電話に出ないでください。", "電話に出ないでください。"},
                {"ベッドから出ないでください。", "ベッドから出ないでください。"},
                {"部屋から出てください。", "部屋から出てください。"},
                {"前に出ないでください。", "前に出ないでください。"},
        }) eq(JaNumberPhrases.forNepali(p[0]), p[1], "not to leave " + p[0]);
        eq(JaNumberPhrases.forVietnamese("部屋から出て行かないでください。"), "部屋から出て行かないでください。", "not to leave, Vietnamese: as it was");
    }

    /** "I was lying in the corridor" for a resident who was found there */
    private static void whoWasFoundDown() {
        for (String[] p : new String[][]{
                {"廊下で倒れていました。", "利用者さんが廊下で倒れていました。"},
                {"今朝、トイレの前に座り込んでいました。", "今朝、利用者さんがトイレの前に座り込んでいました。"},
                {"浴室でうずくまっていました。", "利用者さんが浴室でうずくまっていました。"},
                {"ベッドの横に倒れていた。", "利用者さんがベッドの横に倒れていた。"},
                {"田中さんが廊下で倒れていました。", "田中さんが廊下で倒れていました。"},
                {"私は廊下で倒れていました。", "私は廊下で倒れていました。"},
                {"台風で倒れていました。", "台風で倒れていました。"},
                {"トイレで倒れています。", "利用者さんがトイレで倒れています。"}, {"庭で倒れています。", "利用者さんが庭で倒れています。"},
                {"101号室で倒れていて、動きません。", "利用者さんが101号室で倒れていて、動きません。"}, {"庭で転んでいます。", "利用者さんが庭で転んでいます。"},
                {"車の中でうずくまっています。", "利用者さんが車の中でうずくまっています。"}, {"庭で倒れていますか？", "庭で倒れていますか？"},
                {"昨日は熱で倒れていました。", "昨日は熱で倒れていました。"}, {"熱で倒れていました。", "熱で倒れていました。"},
                {"庭で木が倒れています。", "庭で木が倒れています。"}, {"私は庭で倒れています。", "私は庭で倒れています。"},
                {"点滴台が廊下で倒れていました。", "点滴台が廊下で倒れていました。"},
                {"廊下で転びました。", "利用者さんが廊下で転びました。"},   // SourceWords; other falls in Vietnamese: JaRequests.fell
                {"廊下で田中さんが倒れていました。", "廊下で田中さんが倒れていました。"},
        }) {
            eq(JaNumberPhrases.forNepali(p[0]), p[1], "found down " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p.length > 2 ? p[2] : p[1], "found down, Vietnamese " + p[0]);
        }
    }

    /** "I can stand up alone" for a resident who may: who it is, unless somebody is named or it is about work */
    private static void whoMayActAlone() {
        for (String[] p : new String[][]{
                {"一人で立ち上がらないとは限りません。", "利用者さんが一人で立ち上がる可能性があります。"},
                {"一人で外に出る可能性があります。", "利用者さんが一人で外に出る可能性があります。"},
                {"夜中に一人で歩くかもしれないので、見ていてください。", "夜中に利用者さんが一人で歩く可能性があるので、見ていてください。"},
        }) {
            eq(JaNumberPhrases.forNepali(p[0]), p[1], "alone " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[1], "alone, Vietnamese " + p[0]);
        }
        for (String s : new String[]{"私は一人で行くかもしれません。", "田中さんが一人で歩くかもしれません。", "また転ばないとは限りません。", "一人で夜勤に入る可能性があります。",
                "明日は一人で行く可能性があります。", "一人で大丈夫かもしれません。"})
            eq(String.valueOf(JaNumberPhrases.forNepali(s).contains("利用者さん")), "false", "alone, somebody else or work " + s);
    }

    /** Nepali reading round of 2026-12-28: medicine bags, gargle, minutes, breathing, the toilet at night, who brings, who takes the medicine; what must stay */
    private static void nepaliRound4() {
        for (String[] p : new String[][]{
                {"体動はあるも協力得られず、清拭は全介助にて実施。", "体動はありますが、協力が得られないため、清拭は全介助にて実施。"},
                {"両上肢に浮腫あり。", "両腕に浮腫あり。"},
                {"左の腸骨部に水疱を認める。", "左の腰骨のあたりに水疱を認める。"},
                {"踵部に発赤あり。", "かかとに発赤あり。"},
                {"眠剤は飲まれず。", "眠剤は飲まれませんでした。"},
                {"下剤飲まれず", "下剤は飲まれませんでした"},
                {"眠剤は飲まれず、朝まで起きておられた。", "眠剤は飲まれず、朝まで起きておられた。"},
                {"朝の薬はお飲みにならず、看護師に報告。", "朝の薬は飲まれず、看護師に報告。"},
                {"両踵に水疱あり。", "両方のかかとに水疱あり。"},
                {"左の踵が痛いそうです。", "左のかかとが痛いそうです。"},
                {"右踵骨骨折の既往あり。", "右踵骨骨折の既往あり。"},
                {"おやつは抜きでお願いします。", "おやつは出さないでください。"},
                {"姿勢変換介助を2時間ごとに行う。", "体位変換の介助を2時間ごとに行う。"},
                {"車いすで移動して来られる。", "車いすに乗って来られました。"},
                {"車椅子にて移動して来られました。", "車椅子に乗って来られました。"},
                {"リフトにて継続実施し、経過をみる。", "リフトを使って続け、経過をみる。"},
                {"薬はあるものの、飲んでいません。"},
                {"同意を得られずに帰りました。"},
                {"上肢装具を外してください。"},
                {"水分は1日1500ミリリットルまでです。", "1日の水分は1500ミリリットルまでです。"},
                {"夜勤者は2人です。", "夜勤の職員は2人です。"},
                {"夜中にトイレの失敗が1回ありました。", "夜中に便や尿を漏らすことが1回ありました。"},
                {"昨夜はトイレの失敗はありませんでした。", "昨夜はトイレで服を汚すことはありませんでした。"},
                {"トイレに間に合わず、失敗してしまいました。", "利用者さんがトイレに間に合わず、漏らしてしまいました。"},
                {"仕事で失敗しました。"},
                {"薬は白い袋が朝、青い袋が夜です。", "白い袋の薬は朝、青い袋の薬は夜です。"},
                {"うがい薬は飲み込まないで、吐き出してください。", "うがい薬は飲み込まないで、口から出してください。"},
                {"歩く練習は1日2回、十分ずつにしてください。", "歩く練習は1日2回、10分ずつにしてください。"},
                {"息を吸うたびに、ヒューヒューと音がします。", "息を吸うとき、ヒューヒューと音がします。"},
                {"夜は眠れなかったのではなく、トイレが近かったそうです。", "夜は眠れなかったのではなく、何度もトイレに行きたくなったそうです。"},
                {"最近、トイレが近いそうです。", "最近、何度もトイレに行きたくなるそうです。"},
                {"お薬手帳を、ご家族に持ってきてもらってください。", "ご家族に、お薬手帳を持ってきてくださいと頼んでください。"},
                {"ワーファリンを飲んでいるので、納豆は食べられません。", "利用者さんはワーファリンを飲んでいるので、納豆は食べられません。"},
                {"血をさらさらにする薬を飲んでいるので、ぶつけないように気をつけてください。", "利用者さんは血をさらさらにする薬を飲んでいるので、ぶつけないように気をつけてください。"},
                // stay as they are
                {"ドアの前には立たないようにしてください。", "ドアの前に立たないでください。"},
                {"薬を机の上に置いたままにしないでください。", "薬を机の上に出しっぱなしにしないでください。"},
                {"利用者さんを車いすに置いたままにしないでください。"}, {"一人で立たないようにしてください。", JaNumberPhrases.forNepali("一人で立たないようにしてください。")},
                {"十分間に合います。", "余裕で間に合います。"}, {"もう十分です。"}, {"二十分ずつ歩きます。"}, {"部屋からトイレが近いので便利です。"}, {"痰を吐き出してください。"},
                {"私は薬を飲んでいるので、運転できません。"}, {"田中さんは薬を飲んでいるので、お酒は飲めません。"}, {"薬を飲んだので、少し眠いそうです。"},
                {"急に冷や汗をかいて、呼んでもぼんやりしています。", "急に冷や汗をかいて、呼んでも反応がはっきりしません。"}, {"今日はぼんやりしています。", "利用者さんが今日はぼんやりしています。"},
                {"足がむくんで、靴がはけなくなりました。", "足がむくんで、靴が入らなくなりました。"}, {"靴がはけなくなりました。"},
                {"夜勤の間、三号室の方は一度も起きませんでした。", "夜勤の間、三号室の方は一度も目を覚ましませんでした。"}, {"今朝は七時に起きました。", JaNumberPhrases.forNepali("今朝は七時に起きました。")}, {"一度も起き上がれませんでした。"},
                {"夜は一度も起きませんでした。", "利用者さんは夜は一度も目を覚ましませんでした。"}, {"昨日の夜は一回も起きなかったそうです。", "昨日の夜は一回も目を覚まさなかったそうです。"},
                {"発作は一度も起きませんでした。", JaNumberPhrases.forNepali("発作は一度も起きませんでした。")}, {"夜は発作は一度も起きませんでした。", JaNumberPhrases.forNepali("夜は発作は一度も起きませんでした。")},
                {"転倒は一度も起きなかったです。", JaNumberPhrases.forNepali("転倒は一度も起きなかったです。")}, {"事故は1回も起きませんでした。"},
                {"夜、痛みは一度も起きなかった。"}, {"夜間、ナースコールは一度も起きませんでした。"}, {"昨夜は地震が一度も起きませんでした。"}, {"夜間の転倒は、一度も起きませんでした。"}, {"昨夜、転倒、一度も起きませんでした。"}, {"夜勤中、事故、一度も起きなかったです。"}, {"夜は問題なく、トラブル等一度も起きませんでした。"}, {"夜中に一度も起きませんでした。", "利用者さんは夜中に一度も目を覚ましませんでした。"},
                {"夜はよく眠れて、一度も起きませんでした。", "夜はよく眠れて、一度も目を覚ましませんでした。"}, {"夜勤中、山田さんは一度も起きませんでした。", "夜勤中、山田さんは一度も目を覚ましませんでした。"},
                {"昨夜は田中さんは一度も起きませんでした。", "昨夜は田中さんは一度も目を覚ましませんでした。"}, {"朝まで、本人は一度も起きませんでした。", "朝まで、本人は一度も目を覚ましませんでした。"},
                {"この薬を飲むと、ふらつくことがあります。", "この薬を飲むと、足元がふらつくことがあります。"}, {"足元がふらつくことがあります。"},
                {"目薬と塗り薬を間違えないでください。", "目薬と塗り薬を取り違えないでください。"}, {"木村さんの薬と中村さんの薬を間違えないようにしてください。", "木村さんの薬と中村さんの薬を取り違えないようにしてください。"},
                {"薬の量を間違えないでください。"}, {"道を間違えないでください。"},
                {"インスリンの前に、必ず血糖値を測ってください。", "インスリンを打つ前に、必ず血糖値を測ってください。"},
                {"この方は糖尿病なので、甘いものは控えてください。", "この方は糖尿病なので、甘いものはあまり食べさせないでください。"}, {"甘いものは控えてください。"},
                {"1人だけで、トイレには行かないでください。", "トイレには1人で行かないでください。"}, {"トイレには行かないでください。"},
                {"グレープフルーツジュースで飲まないでください。", "薬をグレープフルーツジュースと一緒に飲まないでください。"},
                {"薬はグレープフルーツジュースで飲まないでください。", "薬はグレープフルーツジュースと一緒に飲まないでください。"}, {"グレープフルーツジュースを飲まないでください。"},
                {"お薬手帳を持ってきてください。"}, {"奥さんに食べさせてもらってください。", JaNumberPhrases.forNepali("奥さんに食べさせてもらってください。")}})
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "Nepali round 4 " + p[0]);
        eq(JaNumberPhrases.forVietnamese("ワーファリンを飲んでいるので、納豆は食べられません。"), "利用者さんはワーファリンを飲んでいるので、納豆は食べられません。", "Nepali round 4, Vietnamese untouched");
        for (String[] p : new String[][]{{"ja", "ne", "息を吸うとき、ヒューヒューと音がします。", "ヒューヒュー=सिट्ठी बजेजस्तो"}, {"ja", "ne", "シャントのある左腕です。", "シャント=डायलासिसको नसा"},
                {"ja", "ne", "爪はやすりで削ってください。", "やすり=रेती"}, {"ja", "ne", "吐いたものにコーヒーのかすのようなものが混じっていました。", "吐いたもの=बान्ता コーヒーのかす=कफीको धुलो"},
                {"ja", "ne", "目薬と塗り薬を取り違えないでください。", "取り違えないでください=एकअर्कासँग नसाट्नुहोस्"},
                {"ja", "ne", "杖は、悪いほうの足と反対の手で持ちます。", "悪いほうの足=कमजोर खुट्टा"}, {"ja", "ne", "避難訓練は来週です。", "避難訓練=आपतकालीन निकासी अभ्यास"}, {"ja", "ne", "発作は一度もありませんでした。", "発作=दौरा"}, {"ja", "ne", "物価高対策で注目の現場です。", "物価高対策=महँगी नियन्त्रणका उपाय"}, {"ne", "ja", "बेडको बार तल नझार्नुहोस्।", "तल नझार्नुहोस्=下ろさないでください"}, {"ja", "ne", "酸素のチューブが折れていないか確かめてください。", "チューブが折れていないか=ट्युब मोडिएको छैन कि"}, {"ja", "ne", "骨が折れていないか調べます。", ""}})
            eq(hints(p[0], p[1], p[2]), p[3], "Nepali round 4 hint " + p[2]);
    }

    /** Emergencies told with nobody named, tubes and sores (public model, 2026-12-28): 窒息しています came out as "is breathing" in Nepali, as "I" in Vietnamese */
    private static void emergenciesUnnamed() {
        for (String[] p : new String[][]{
                {"窒息しています。背中を強く叩いてください。", "利用者さんが窒息しています。背中を強く叩いてください。"},
                {"大変です、窒息しています。", "大変です、利用者さんが窒息しています。"},
                {"けいれんしているので、口に物を入れないでください。", "利用者さんがけいれんを起こしているので、口に物を入れないでください。"},
                {"頭を打ったので、動かさないで看護師を呼んでください。", "頭を打ったので、動かさないで看護師を呼んでください。", "利用者さんが頭を打ったので、動かさないで看護師を呼んでください。"},
                {"やけどをしたので、すぐに水で冷やしてください。", "利用者さんがやけどをしたので、すぐに水で冷やしてください。"},
                {"足が折れているかもしれないので、立たせないでください。", "利用者さんの足が折れているかもしれないので、立たせないでください。"},
                {"胃ろうの方なので、口から食べさせないでください。", "利用者さんは胃ろうなので、口から食べさせないでください。", "利用者さんは胃ろうなので、利用者さんに口から食べさせないでください。"},
                {"低血糖なので、すぐにブドウ糖を飲ませてください。", "低血糖なので、すぐに利用者さんにブドウ糖を飲ませてください。"},
                {"尿バッグは膀胱より低い位置に下げてください。", "尿バッグは膀胱より低い位置につるしてください。"},
                {"褥瘡があるので、右側を下にしないでください。", "褥瘡があるので、右側を下にして寝かせないでください。", "褥瘡があるので、利用者さんを右側を下にして寝かせないでください。"},
                // stay as they are: somebody is named, oneself, no request, another thing
                {"田中さんが窒息しています。"}, {"頭を打ったので、病院に行きます。"}, {"頭を打ったので、少し痛いです。"}, {"私が頭を打ったので、看護師を呼んでください。"},
                {"餅で窒息しないように見ていてください。"}, {"やけどをしたので、明日は休みます。"}, {"田中さんは胃ろうの方です。"}, {"荷物は下に下げてください。"},
        }) {
            eq(JaNumberPhrases.forNepali(p[0]), p.length > 1 ? p[1] : p[0], "emergency " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "emergency, Vietnamese " + p[0]);
        }
        for (String[] p : new String[][]{
                {"離れてください。電気ショックをします。", "離れてください。患者さんに電気ショックをします。"},
                {"利用者さんを車椅子に乗せたまま、一人にしないでください。", "利用者さんを車椅子に乗せたまま、一人きりにしないでください。"},
                {"お風呂で一人にしないでください。", "お風呂で利用者さんを一人きりにしないでください。"},
                {"一人にしないでください。"}, {"私を一人にしないでください。"}, {"電気ショックは痛いですか？"}})
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "left alone, Vietnamese " + p[0]);
        for (String[] p : new String[][]{
                {"Ông bị ngã, gọi điều dưỡng ngay.", "Ông ấy bị ngã, hãy gọi điều dưỡng ngay."},
                {"Bà ngừng thở rồi, gọi xe cấp cứu ngay.", "Bà bị ngừng thở rồi. Hãy gọi xe cấp cứu ngay."},
                {"Bà ngã rồi, gọi cấp cứu nhanh", "Bà bị ngã rồi. Hãy gọi cấp cứu nhanh"},
                {"Tôi đưa nhầm thuốc của người khác cho ông.", "Tôi đưa nhầm thuốc của người khác cho ông ấy."},
                {"Em cho bà uống nhầm thuốc của ông rồi.", "Em cho bà ấy uống nhầm thuốc của ông ấy rồi."},
                {"Bà ngã rồi, tôi gọi điều dưỡng ngay.", "Bà bị ngã rồi, tôi gọi điều dưỡng ngay."}, {"Tôi thấy bà ngã, gọi điều dưỡng ngay."}, {"Tôi gọi xe cấp cứu ngay."}, {"Ông ngã rồi, gọi bác sĩ ngay!", "Ông ấy bị ngã rồi. Hãy gọi bác sĩ ngay!"},
                {"Tôi đưa nhầm thuốc cho ông Sato."}, {"Tôi đưa nhầm thuốc cho ông rồi, xin lỗi ông."}, {"Tôi đưa nhầm thuốc cho ông ấy."}, {"Bà uống nhầm thuốc của ông Sato rồi."}})
            eq(SourceWords.vi(p[0]), p[p.length - 1], "call at once, whom " + p[0]);
        for (String[] p : new String[][]{
                {"ja", "ne", "利用者さんが窒息しています。", "窒息=सास अड्किएको 利用者さん=सेवाग्राही"}, {"ja", "ne", "窒息する危険があります。", "窒息=सास अड्कने"},
                {"ja", "vi", "口に物を入れないでください。", "口に物=bất cứ thứ gì vào miệng"},
                {"ne", "ja", "उहाँलाई नलीबाट खाना दिनुहोस्।", "नलीबाट खाना=管から栄養"}, {"ne", "ja", "उहाँको चिनीको मात्रा ४५ छ।", "चिनीको मात्रा=血糖値"},
                {"ne", "ja", "चियामा चिनीको मात्रा कम गर्नुहोस्।", ""}, {"ne", "ja", "पिसाबको नली निस्कियो।", "पिसाबको नली=尿の管"},
                {"vi", "ja", "Môi bà bị tím.", "Môi bà bị tím=唇が紫色"}, {"vi", "ja", "Bà bị tím ở cánh tay.", ""},
                {"vi", "ja", "Tôi dán miếng dán hạ sốt cho bé.", ""}})
            eq(hints(p[0], p[1], p[2]), p[3], "emergency hint " + p[2]);
    }

    /** The same with words in front: 呼んでも意識がありません, トイレで意識を失いました (public model, 2026-12-29). */
    /** Signs that another sees, a fall, what was swallowed, with nobody named: not the one who speaks (public model, 2026-12-29). */
    private static void signsOfAnother() {
        String[] care = {"転んで、立てません。", "転倒して、腰を痛がっています。", "薬を飲んだあと、意識がもうろうとしています。", "熱が39度あって、ぐったりしています。",
                "さっきから、けいれんしています。", "急に、ろれつが回らなくなりました。", "急に顔色が悪くなって、冷や汗をかいています。", "血を吐いて、苦しそうです。",
                "朝から何も食べていなくて、低血糖みたいです。", "薬を2回分飲んでしまいました。", "薬を床に落としていました。", "トイレで転んで、頭から血が出ています。",
                "脈が弱くて、手が冷たいです。", "胸が痛いと言って、倒れました。", "もちを食べて、のどに詰まらせました。", "足がはれて、痛がっています。",
                "昨日から、おしっこが出ていません。", "夜中に一人で歩いて、転びました。"};
        for (String c : care) {
            String want = "利用者さんは" + c;
            for (String got : new String[]{JaNumberPhrases.forNepali(c), JaNumberPhrases.forVietnamese(c)})
                eq(String.valueOf(got.startsWith("利用者さんは") && got.indexOf("利用者さん", 1) < 0), "true", "a sign with nobody named: " + want + " / " + got);
        }
        for (String[] p : new String[][]{
                {"声をかけても、目を開けません。", "利用者さんは、名前を呼ばれても目を開けません。"},
                {"血を吐いて、苦しそうです。", "利用者さんは吐血して、苦しそうです。"},
                {"右手が動かなくなりました。", "利用者さんの右手が動かなくなりました。"},
                {"吐いたものが、のどに詰まっています。", "利用者さんの吐いたものが、のどに詰まっています。"},
                {"お風呂でのぼせて、倒れました。", "利用者さんはお風呂で気分が悪くなって、倒れました。"},
        }) for (String got : new String[]{JaNumberPhrases.forNepali(p[0]), JaNumberPhrases.forVietnamese(p[0])}) eq(got, p[1], "a sign with nobody named " + p[0]);
        eq(JaNumberPhrases.forNepali("朝から 熱があって ぐったりしています。"), "朝から 熱があって 利用者さんがぐったりしています。", "named once");
        // somebody named, oneself, one who hears it, a question, a condition, a limb asleep
        for (String c : new String[]{"私はぐったりしています。", "母が転んで、立てません。", "駅で転んで、立てません。", "子どもがさっきから、ぐったりしています。", "熱が39度あって、ぐったりしていますか？",
                "ぐったりしていたら、呼んでください。", "足がけいれんしています。", "仕事で疲れて、ぐったりしています。", "田中さんは熱が39度あって、ぐったりしています。",
                "犬がぐったりしています。", "薬を床に落としました。", "のどが痛いです。", "右手が痛いです。", "ぐったりしていると言われました。", "おしっこが出ていませんか？"})
            for (String got : new String[]{JaNumberPhrases.forNepali(c), JaNumberPhrases.forVietnamese(c)}) eq(String.valueOf(got.contains("利用者さん")), "false", "not of the one in care: " + c + " / " + got);
        eq(String.valueOf(JaNumberPhrases.forNepali("田中さんが来ました。ぐったりしています。").contains("利用者さん")), "false", "named the sentence before");
    }

    /** 2026-12-29: a fall in the home, what to do when the one in care falls, vomits or is not awake */
    private static void fallsAndWhatIfs() {
        for (String[] p : new String[][]{
                {"ベッドから落ちました。", "利用者さんがベッドから落ちました。"},
                {"廊下で滑って転びました。", "利用者さんが廊下で滑って転びました。"},
                {"さっき、トイレで転びました。", "さっき、利用者さんがトイレで転びました。"},
                {"車いすから、ずり落ちました。", "利用者さんが車いすから、ずり落ちました。"},
                {"意識がなかったら、水を飲ませないでください。", "意識がなかったら、利用者さんに水を飲ませないでください。"},
                {"発作が起きたら、薬を飲ませないでください。", "発作が起きたら、利用者さんに薬を飲ませないでください。"},
                {"転びそうになったら、すぐに支えてください。", "利用者さんが転びそうになったら、すぐに支えてください。"},
                {"薬を吐いたら、もう一度飲ませないで、私に知らせてください。", "利用者さんが薬を吐いたら、もう一度飲ませないで、私に知らせてください。"},
        }) for (String got : new String[]{JaNumberPhrases.forNepali(p[0]), JaNumberPhrases.forVietnamese(p[0])}) eq(got, p[1], "who fell, vomited or is not awake: " + p[0]);
        // somebody named, oneself, outside, a question, no fall
        for (String c : new String[]{"私はベッドから落ちました。", "田中さんが、廊下で転びました。", "駅の階段で転びました。", "子どもの頃、ベッドから落ちました。", "母がトイレで転びました。",
                "ベッドから落ちましたか？", "廊下で転びましたか？", "椅子から立ちました。", "部屋で寝ました。", "意識がなかったら、救急車を呼んでください。", "転びそうになったら、手すりにつかまってください。", "転びそうになったら、支えてください。",
                "薬を吐いたら、教えてください。", "意識がなかったら、田中さんに水を飲ませないでください。"})
            for (String got : new String[]{JaNumberPhrases.forNepali(c), JaNumberPhrases.forVietnamese(c)}) eq(String.valueOf(got.contains("利用者さん")), "false", "not of the one in care: " + c + " / " + got);
    }

    private static void emergencyWithWordsInFront() {
        for (String[] p : new String[][]{
                {"呼んでも意識がありません。", "利用者さんは意識を失っていて、名前を呼ばれても反応をしません。"},
                {"何度呼んでも意識が戻りません。", "利用者さんは、まだ意識が戻っていなくて、名前を呼ばれても反応をしません。"},
                {"揺すっても意識がありません。", "利用者さんは意識を失っていて、体を揺すられても反応をしません。"},
                {"肩をたたいても反応がありません。", "利用者さんは、肩をたたかれても反応をしません。"},
                {"さっきから意識がありません。", "利用者さんは、さっきから意識を失っています。"},
                {"5分前から意識がありません。", "利用者さんは、5分前から意識を失っています。"},
                {"転んで、意識がありません。", "利用者さんは、転んで、意識を失っています。"},
                {"頭を打って、意識がありません。", "利用者さんは、頭を打って、意識を失っています。"},
                {"頭を打って、意識がなくなりました。", "利用者さんが頭を打って、意識を失いました。"},
                {"部屋に行ったら、意識がありませんでした。", "部屋に行ったら、利用者さんは意識を失っていました。"},
                {"見に行ったら、息をしていませんでした。", "見に行ったら、利用者さんは息が止まっていました。"},
                {"トイレで意識を失いました。", "利用者さんがトイレで意識を失いました。"},
                {"食事中に意識がなくなりました。", "利用者さんが食事中に意識を失いました。"},
                {"食事中に息が止まりました。", "食事中に利用者さんの息が止まりました。"},
                {"お風呂で息をしていません。", "お風呂で利用者さんの息が止まっています。"},
                {"呼んでも息をしていません。", "利用者さんは息が止まっていて、名前を呼ばれても反応をしません。"},
                {"倒れて、息をしていません。", "倒れて、利用者さんの息が止まっています。"},
                {"意識が戻りません。", "利用者さんは、まだ意識が戻っていません。"},
                {"目を閉じたまま、動きません。", "利用者さんは目を閉じたまま、動きません。"},
                {"呼んでも起きません。", "利用者さんは、名前を呼ばれても目を覚ましません。"},
                {"階段から落ちて、意識がないので、救急車を呼んでください。", "利用者さんは、階段から落ちて、意識を失っているので、救急車を呼んでください。"},
                {"田中さんは、呼んでも意識がありません。"},
                {"田中さんがトイレで意識を失いました。"},
                {"私は転んで、意識を失いました。"},
                {"トイレで意識を失ったと言われました。"},
                {"今朝から反応がありません。"},
                {"呼んでも意識がありませんか？"},
                {"鼻で息をしています。"},
                {"自分で息をしていません。"},
                {"部屋に行ったら、誰もいませんでした。"},
                {"なんで意識がないのですか。"},
                {"鼻で息をしていません。"},
                {"自力で息をしていません。"},
        }) {
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "emergency, words in front " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "emergency, words in front, Vietnamese " + p[0]);
        }
    }

    /** An emergency told with nobody named is not about the one who speaks (public model, 2026-12-29). */
    private static void emergencyOfAnother() {
        for (String[] p : new String[][]{
                {"意識がありません。", "利用者さんは意識を失っています。"},
                {"意識がない！", "利用者さんは意識を失っています！"},
                {"急に意識がなくなりました。", "利用者さんが急に意識を失いました。"},
                {"意識がないので、救急車を呼んでください。", "利用者さんは意識を失っているので、救急車を呼んでください。"},
                {"意識がありませんでした。", "利用者さんは意識を失っていました。"},
                {"廊下で倒れていて、意識がありません。", "廊下で利用者さんが倒れていて、意識を失っています。"},
                {"意識が戻りました。", "利用者さんは意識が戻りました。"},
                {"意識はあります。", "利用者さんは意識はあります。"},
                {"意識も呼吸もありません。", "利用者さんは意識を失っていて、呼吸も止まっています。"},
                {"呼んでも反応がありません。", "利用者さんは、名前を呼ばれても反応をしません。"},
                {"呼びかけに反応しません。", "利用者さんは、名前を呼ばれても反応をしません。"},
                {"呼吸がありません。", "利用者さんは息が止まっています。"},
                {"呼吸が止まりました。", "利用者さんの息が止まりました。"},
                {"呼吸が苦しそうです。", "利用者さんは息が苦しそうです。"},
                {"心臓が止まっています。", "利用者さんの心臓が止まっています。"},
                {"脈がありません。心臓マッサージをしてください。", "脈がありません。利用者さんに心臓マッサージをしてください。"},
                {"田中さんの意識がありません。"},
                {"私は意識があります。"},
                {"意識がありませんか？"},
                {"意識がないと言われました。"},
                {"反応がありません。"},
                {"脈がありません。"},
        }) {
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "emergency " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "emergency, Vietnamese " + p[0]);
        }
    }

    /** Medicine: how much and when, who gives it to whom, a slip told as one (public model, 2026-12-29) */
    private static void medicineSlips() {
        for (String[] p : new String[][]{
                {"別の人の薬を飲ませてしまいました。", "利用者さんに、間違えてほかの人の薬を飲ませてしまいました。"},
                {"間違えて、ほかの人の薬を飲ませてしまいました。", "利用者さんに、間違えてほかの人の薬を飲ませてしまいました。"},
                {"薬を間違えて飲ませてしまいました。", "利用者さんに間違った薬を飲ませてしまいました。"},
                {"朝の薬を2回飲ませてしまいました。", "利用者さんに朝の薬を2回飲ませてしまいました。"},
                {"薬を飲ませるのを忘れました。", "利用者さんに薬を飲ませるのを忘れました。"},
                {"薬を吐き出してしまいました。", "利用者さんが薬を吐き出してしまいました。"},
                {"朝なのに起きません。", "朝なのに利用者さんが起きません。"},
                {"何度声をかけても起きません。", "利用者さんは、何度声をかけても目を覚ましません。"},
                {"田中さんに薬を間違えて飲ませてしまいました。", "田中さんに間違った薬を飲ませてしまいました。"},
                {"子供に薬を飲ませました。"},
                {"私は朝なのに起きません。"},
        }) {
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "medicine slip " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "medicine slip, Vietnamese " + p[0]);
        }
        for (String[] p : new String[][]{
                {"पाँच मिलिग्राम औषधि दिनुहोस्।", "5 mg औषधि दिनुहोस्।"},
                {"दुई सय पचास मिलिग्राम औषधि दिनुहोस्।", null},
                {"बिहान 1 चक्की औषधि दिनुहोस्।", "बिहान औषधि 1 चक्की दिनुहोस्।"},
                {"हजुरबुबालाई बेलुका 2 चक्की औषधि दिनुहोस्।", "हजुरबुबालाई बेलुका औषधि 2 चक्की दिनुहोस्।"},
                {"अर्को मान्छेको औषधि खुवाएछु।", "अर्को मान्छेको औषधि गल्तीले खुवाएछु।"},
                {"अर्को बिरामीको औषधि दिएछु।", "अर्को बिरामीको औषधि गल्तीले खुवाएछु।"},
                {"अर्को मान्छेको औषधि दिनुहोस्।", "अर्को मान्छेको औषधि दिनुहोस्।"},
                {"औषधि दिन बिर्सेँ।", "औषधि खुवाउन बिर्सेँ।"},
        }) {
            if (p[1] == null) eq(String.valueOf(SourceWords.ne(p[0]).contains("50 mg")), "false", "a number cut in two: " + SourceWords.ne(p[0]));
            else eq(SourceWords.ne(p[0]), p[1], "medicine " + p[0]);
        }
        for (String[] p : new String[][]{
                {"Cho bà uống thuốc sau khi ăn.", "Hãy cho bà uống thuốc sau khi ăn."},
                {"Cho ông uống 5 mg thuốc nhé.", "Hãy cho ông uống 5 mg thuốc nhé."},
                {"Có được cho uống thuốc này không?", "Cho người bệnh uống thuốc này được không?"},
                {"Bây giờ cho uống thuốc được chưa?", "Bây giờ cho người bệnh uống thuốc được không?"},
                {"Cho bà ăn từ từ kẻo sặc.", "Hãy cho bà ăn từ từ để không bị sặc."},
                {"Đừng cho uống nhanh kẻo ông bị sặc.", "Đừng cho uống nhanh để ông không bị sặc."},
                {"Khóa xe lăn lại kẻo trượt.", "Hãy khóa xe lăn lại để không bị trượt."},
                {"Cho bà uống thuốc rồi."},
                {"Cho bà uống thuốc sáng nay."},
                {"Cho bà uống thuốc này được không?"},
                {"Em cho bà uống thuốc sau khi ăn."},
        }) eq(SourceWords.vi(p[0]), p[p.length - 1], "medicine " + p[0]);
    }

    /** Gone missing, sorry, sick or displeased (public model, 2026-12-29) */
    private static void missingSorrySick() {
        for (String[] p : new String[][]{
                {"おじいさんがいなくなりました。", "おじいさんが行方不明になりました。"},
                {"おじいさんがいなくなり、みんなで探しています。", "おじいさんが行方不明になり、みんなで探しています。"},
                {"利用者さんが部屋からいなくなりました。", "利用者さんが部屋から行方不明になりました。"},
                {"田中さんがいなくなったので、探してください。", "田中さんが行方不明になったので、探してください。"},
                {"子どもがいなくなったと聞きました。", "子どもが行方不明になったと聞きました。"},
                {"猫がいなくなり、探しています。", "猫が行方不明になり、探しています。"},
                {"鈴木さんがいなくなって、寂しいです。"},
                {"お母さんがいなくなりました。"},
                {"田中さんがいなくなったら、教えてください。"},
                {"痛みがなくなりました。"},
                {"鈴木さんがいなくなって、人手が足りません。"},
                {"申し訳ないなと思いました。", "謝らなければならないと思いました。"}, {"申し訳ないと思いました。", "謝らなければならないと思いました。"},
                {"手伝えなくて申し訳ないと思っています。", "手伝えなくて謝りたいと思っています。"},
                {"申し訳なく思っています。", "謝りたいと思っています。"},
                {"申し訳ないことをしました。", "迷惑をかけることをしました。"},
                {"申し訳ないですが、少し待ってください。"},
                {"お気持ちが悪いですか？", "吐き気がありますか？"},
                {"気持ち悪そうにしています。", "利用者さんは吐き気がありそうです。"},
                {"田中さんは気持ち悪そうです。", "田中さんは吐き気がありそうです。"},
                {"あの人の態度は気持ちが悪いです。", "あの人の態度は不快です。"},
                {"その話を聞いて、気持ちが悪いと思いました。", "その話を聞いて、不快だと思いました。"},
                {"気持ちが悪いです。"},
                {"気持ちが悪いので、少し休みます。"},
                {"食べたあと、気持ちが悪くなりました。"},
                {"メールを見ながら食べたら、気持ちが悪いです。"},
                {"薬を飲んだら、気持ちが悪いです。"}}) {
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "missing, sorry, sick " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "missing, sorry, sick, Vietnamese " + p[0]);
        }
    }

    /** The phone's care sentences, the serious mistakes (public model, 2026-12-29) */
    private static void careSentences() {
        for (String[] p : new String[][]{
                {"急に顔の片側が下がって、言葉が出にくくなっています。", "利用者さんの顔の片側が急に下がって、言葉が出にくくなっています。"},
                {"言葉が出にくくなっています。", "利用者さんは言葉が出にくくなっています。"},
                {"食事中にむせて、顔が赤くなって咳が止まりません。", "利用者さんが食事中にむせて、顔が赤くなって咳が止まりません。"},
                {"薬を飲み込めないときは、無理に飲ませないで看護師を呼んでください。", "利用者さんが薬を飲み込めないときは、無理に飲ませないで看護師を呼んでください。"},
                {"口の中に食べ物が残っていないか、見てから寝かせてください。", "口の中に食べ物が残っていないか、見てから利用者さんを寝かせてください。"},
                {"お風呂は熱があるので、今日は入らないでおきましょう。", "利用者さんは熱があるので、今日はお風呂に入らないでおきましょう。"},
                {"呼んでも目を開けないので、すぐ救急車を呼んでください。", "利用者さんに声をかけても目を開けないので、すぐ救急車を呼んでください。"},
                {"呼んでも返事がありません。", "利用者さんは、名前を呼ばれても返事をしません。"},
                {"私は言葉が出にくくなっています。"},
                {"田中さんの顔の片側が下がっています。"},
                {"呼んでもいいですか？"},
                {"お風呂は熱いので、気をつけてください。"},
                {"薬を飲み込めないです。"}}) {
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "care sentence " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "care sentence, Vietnamese " + p[0]);
        }
        for (String[] p : new String[][]{
                {"मैले उहाँको डायपर बिहान छ बजे फेरेँ।", "मैले उहाँको डायपर बिहान 6 बजे फेरेँ।"},
                {"छ बजेसम्म आउनुहोस्।", "6 बजेसम्म आउनुहोस्।"},
                {"छ घण्टापछि फेरि दिनुहोस्।", "6 घण्टापछि फेरि दिनुहोस्।"},
                {"साढे छ घण्टा सुत्नुभयो।"},
                {"खाना तयार छ।"},
                {"कति छ?"},
                {"चिनी कम भएको हुन सक्छ, जुस दिनुहोस्।", "रगतमा चिनी कम भएको हुन सक्छ, जुस दिनुहोस्।"},
                {"चियामा चिनी कम छ।"},
                {"चिनी कम छ, किन्नुपर्छ।"}})
            eq(SourceWords.neInput(p[0]), p[p.length - 1], "care sentence " + p[0]);
        for (String[] p : new String[][]{
                {"Em đã gọi xe cấp cứu rồi, chị đến giúp em với.", "Em đã gọi xe cấp cứu rồi, chị hãy đến giúp em với."},
                {"Chị đến giúp em với.", "Chị hãy đến giúp em với."},
                {"Chị ơi, ông bị ngã ở hành lang, đầu bị chảy máu.", "Chị ơi, ông bị ngã ở hành lang, bị thương ở đầu và chảy máu."},
                {"Đầu bà chảy máu.", "Bà bị thương ở đầu và chảy máu."},
                {"Nhiệt độ của bà là 37,8 độ.", "Thân nhiệt của bà là 37,8 độ."},
                {"Em không thể đỡ ông một mình, ông nặng quá.", "Em không thể đỡ ông ấy một mình, ông ấy nặng quá."},
                {"Chị đến giúp em rồi."},
                {"Nhiệt độ phòng là 25 độ."},
                {"Tay ông bị chảy máu."}})
            eq(ViNormalizer.forViJa(p[0]), p[p.length - 1], "care sentence " + p[0]);
    }

    /** The words of care records: short, and nobody named (public model, 2026-12-29) */
    private static void careRecords() {
        for (String[] p : new String[][]{
                {"途中から開口が見られなくなり、左記の量で終了した。", "利用者さんが途中から口を開けてくれなくなり、左に書いた量で終了した。"},
                {"開口が見られません。", "利用者さんは口を開けません。"},
                {"開口が見られませんでした。", "利用者さんは口を開けませんでした。"},
                {"左記の量を飲まれた。", "利用者さんは、左に書いた量を飲みました。"},
                {"食べた物を口から出してしまった。", "利用者さんが、食べた物を口から吐き出してしまった。"},
                {"お茶を口から出された。", "利用者さんが、お茶を口から吐き出しました。"},
                {"副菜を手で出してしまう。", "利用者さんは、口に入れた副菜を手で口から出してしまう。"},
                {"口に入れたおかずを手で出された。", "利用者さんは、口に入れたおかずを手で口から出しました。"},
                {"入眠中です。", "利用者さんは入眠中です。"},
                {"22時に入眠されました。", "利用者さんは22時に入眠されました。"},
                {"先生に確認してから薬を飲ませてください。", "先生に聞いてから、利用者さんに薬を飲ませてください。"},
                {"先生、すぐ来てください。息をしていません。", "ドクター、すぐ来てください。利用者さんの息が止まっています。"},
                {"先生、教科書の10ページですか。"},
                {"田中さんは口を開けません。"},
                {"私は入眠が遅いです。"},
                {"おかずを手で出してください。"}}) {
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "care record " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "care record, Vietnamese " + p[0]);
        }
    }

    /** Nobody is named: no breath, may fall again; two people named with 禁食 (public model, 2026-12-29) */
    private static void notOfOneself() {
        for (String[] p : new String[][]{
                {"息をしていません。救急車を呼んでください。", "利用者さんの息が止まっています。救急車を呼んでください。"},
                {"呼吸をしていません。", "利用者さんの息が止まっています。"},
                {"呼吸していません。", "利用者さんの息が止まっています。"},
                {"もう息をしていません。", "もう利用者さんの息が止まっています。"},
                {"大変です、息をしていません。", "大変です、利用者さんの息が止まっています。"},
                {"息をしていなかったら、すぐ呼んでください。", "利用者さんの息が止まっていたら、すぐ私を呼んでください。"},
                {"息をしていなければ、すぐ救急車を呼んでください。", "利用者さんの息が止まっていれば、すぐ救急車を呼んでください。"},
                {"田中さんが息をしていません。", "田中さんの息が止まっています。"},
                {"寝ているとき、息が止まっていると言われました。"},
                {"息が止まっていると言われました。"},
                {"鼻で息をしていません。"},
                {"うまく呼吸をしていません。"},
                {"呼吸をしてください。"},
                {"また転ぶかもしれません。", "利用者さんがまた転ぶかもしれません。"},
                {"また転ぶかもしれないので、見ていてください。", "利用者さんがまた転ぶかもしれないので、見ていてください。"},
                {"また倒れるかもしれません。", "利用者さんがまた倒れるかもしれません。"},
                {"一人で歩くと、また転ぶかもしれません。", "利用者さんは一人で歩くと、また転ぶかもしれません。"},
                {"1人で歩くと、また転ぶかもしれません。", "利用者さんは1人で歩くと、また転ぶかもしれません。"},
                {"田中さんはまた転ぶかもしれません。"},
                {"私はまた転ぶかもしれません。"},
                {"また転ぶかもしれないので怖いです。"},
                {"また転ぶかもしれないので、支えてください。"},
                {"看護師さんは、田中さんを禁食にしてください。", "看護師さんは、田中さんに何も食べさせないでください。"},
                {"山田さんは、佐藤さんを夕食後から禁食にしてください。", "山田さんは、佐藤さんに夕食後から何も食べさせないでください。"},
                {"田中さんを明日の朝から禁食にしてください。", "田中さんに明日の朝から何も食べさせないでください。"},
                // what only another can see (§319)
                {"息はしていますが、反応がありません。", "利用者さんは息をしていますが、反応がありません。"},
                {"急に倒れました。", "利用者さんが急に倒れました。"},
                {"目を開けません。", "利用者さんが目を開けていません。"},
                {"看護師さん、すぐ来てください。急に倒れました。", "看護師さん、すぐ来てください。利用者さんが急に倒れました。"},
                {"脈があるか確認してください。", "利用者さんの脈拍があるか確認してください。"},
                {"口から泡を吹いています。", "利用者さんが口から泡を吹いています。"},
                {"頭から血が出ています。", "利用者さんの頭から血が出ています。"},
                {"唇が紫色です。", "利用者さんの唇が紫色です。"},
                {"苦しそうです。", "利用者さんは苦しんでいるようです。"},
                {"のどに詰まっています。", "利用者さんののどに何かが詰まっています。"},
                {"のどに餅が詰まっています。", "利用者さんののどに餅が詰まっています。"},
                {"喉に詰まらせないように気をつけてください。"},
                {"意識があるか確認してください。", "利用者さんに意識があるか確認してください。"},
                {"息をしているか確認してください。", "利用者さんが息をしているか確認してください。"},
                {"田中さんが転びました。頭から血が出ています。"},
                {"私は吐いています。"},
                {"顔が白いと言われました。"},
                // asked about the one in care (§318)
                {"まだ息をしていますか？", "利用者さんはまだ息をしていますか？"},
                {"息はありますか？", "利用者さんは息をしていますか？"},
                {"田中さんはまだ息をしていますか？"},
                {"息をしてください。"},
                {"意識はありますか？", "利用者さんは意識がありますか？"},
                {"意識ある？", "利用者さんは意識がありますか？"},
                {"田中さんは意識がありますか？"},
                {"禁食にしないでください。", "利用者さんに、いつもどおり食事を出してください。"},
                {"田中さんを禁食にしないでください。", "田中さんに、いつもどおり食事を出してください。"}}) {
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "not of oneself " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "not of oneself, Vietnamese " + p[0]);
        }
    }

    /** Bans, conditions and questions of the staff, into Japanese (§316) */
    private static void bansAndConditions() {
        for (String[] p : new String[][]{
                {"उठाउँदा पिठ्युँमा दुख्यो भने रोक्नुहोस्।", "उठाउँदा पिठ्युँमा दुख्यो भने, त्यहीँ रोक्नुहोस्।"},
                {"नर्सले भन्नुभन्दा अगाडि केही नखुवाउनुहोस्।", "नर्सले नभनेसम्म केही पनि खान नदिनुहोस्।"},
                {"डाक्टरले भन्नुभन्दा अगाडि औषधि नदिनुहोस्।", "डाक्टरले नभनेसम्म औषधि नदिनुहोस्।"},
                {"उहाँ हिँड्न सक्नुहुन्छ तर एक्लै होइन।", "उहाँ हिँड्न सक्नुहुन्छ, तर एक्लै सक्नुहुन्न।"},
                {"यो औषधि अहिले दिएर हुन्छ?", "यो औषधि अहिले खुवाउन मिल्छ?"},
                {"औषधि दिए हुन्छ कि हुँदैन?", "औषधि खुवाउन मिल्छ?"},
                {"मलाई औषधि दिनुहुन्छ?"},
                {"बिहान ५ एमजी, बेलुका १० एमएल दिनुहोस्।", "बिहान ५ mg, बेलुका १० ml दिनुहोस्।"},
                {"बिहान ५ मिलिग्राम, बेलुका १० मिलिलिटर दिनुहोस्।", "बिहान ५ mg, बेलुका १० ml दिनुहोस्।"},
                {"दुख्यो भने भन्नुहोस्।"},
                {"उहाँ एक्लै होइन।"}})
            eq(SourceWords.neInput(p[0]), p[p.length - 1], "ban " + p[0]);
        eq(NeRequests.notWithout("ब्रेक नलगाई उहाँलाई नउठाउनुहोस्।"), "ब्रेक लगाएपछि मात्र उहाँलाई उठाउनुहोस्।", "not before the brake");
        for (String[] p : new String[][]{
                {"Ăn xong mới cho uống thuốc nhé.", "Phải ăn xong rồi mới cho uống thuốc nhé."},
                {"Khóa bánh xe xong mới đỡ bà dậy nhé.", "Phải khóa phanh xe lăn xong rồi mới đỡ bà dậy nhé."},
                {"Khóa phanh xe lăn xong mới được đỡ ông dậy.", "Phải khóa phanh xe lăn xong rồi mới đỡ ông dậy."},
                {"Đo huyết áp xong mới cho uống thuốc rồi."},
                {"Coi chừng cho uống thuốc hai lần đó.", "Cẩn thận đừng cho uống thuốc hai lần."},
                {"Tôi không biết ông đã uống thuốc hay chưa.", "Tôi không biết ông ấy đã uống thuốc hay chưa."},
                {"Hôm nay bà không tắm được vì đang sốt.", "Hôm nay bà không thể tắm vì đang sốt."},
                {"Ông đi được nhưng không được đi một mình.", "Ông đi lại được nhưng không được đi một mình."},
                {"Hôm qua bà không tắm được."},
                {"Ông đi được rồi."}})
            eq(ViNormalizer.forViJa(p[0]), p[p.length - 1], "ban " + p[0]);
    }

    /** What staff report in Nepali and Vietnamese: the dose, the fall, the blood pressure, the throat (2026-12-28) */
    /** magi.597: the wrong dose given, one medicine for another, whose operation it is (public model, 2026-12-29) */
    private static void wrongDose() {
        for (String[] p : new String[][]{
                {"एउटा दिनुपर्नेमा दुईवटा औषधि दिएँ।", "औषधि १ चक्की दिनुपर्ने थियो, तर २ चक्की दिएँ।"},
                {"एउटा मात्र दिनुपर्ने औषधि दुईवटा दिएँ।", "औषधि १ चक्की मात्र दिनुपर्ने थियो, तर २ चक्की दिएँ।"},
                {"एउटा खानुपर्नेमा दुईवटा औषधि खानुभयो।", "औषधि १ चक्की खानुपर्ने थियो, तर २ चक्की खानुभयो।"},
                {"औषधि दुईवटा दिएँ, एउटा मात्र दिनुपर्थ्यो।", "औषधि १ चक्की मात्र दिनुपर्ने थियो, तर २ चक्की दिएँ।"},
                {"एउटा औषधि दिनुपर्छ।"},
                {"औषधि दुईवटा दिएँ।"},
                {"खाना खानुपर्नेमा सुत्नुभयो।"}})
            eq(SourceWords.neInput(p[0]), p[p.length - 1], "wrong dose " + p[0]);
        for (String[] p : new String[][]{
                {"Đáng lẽ cho 5 ml mà tôi cho 10 ml.", "Phải cho 5 ml nhưng tôi đã cho 10 ml."},
                {"Đáng lẽ cho thuốc sáng mà tôi cho nhầm thuốc tối.", "Phải cho 朝の薬 nhưng tôi đã cho nhầm 夜の薬."},
                {"Lẽ ra phải tiêm 10 đơn vị nhưng tôi lại tiêm 20 đơn vị.", "Phải tiêm 10 đơn vị nhưng tôi đã tiêm 20 đơn vị."},
                {"Bà uống thuốc sáng nay chưa?", "Bà đã uống thuốc sáng nay chưa?"},
                {"Đáng lẽ không cho uống mà tôi cho uống."},
                {"Phòng thuốc tối quá."}})
            eq(ViNormalizer.forViJa(p[0]), p[p.length - 1], "wrong dose " + p[0]);
        for (String[] p : new String[][]{
                {"5ミリのところ、10ミリ飲ませてしまいました。", "5ミリ飲ませるはずでしたが、10ミリ飲ませてしまいました。"},
                {"10単位のところ、間違えて20単位打ってしまいました。", "10単位注射するはずでしたが、間違えて20単位注射してしまいました。"},
                {"朝の薬と夜の薬を間違えて飲ませてしまいました。", "朝の薬と夜の薬を逆に飲ませてしまいました。"},
                {"朝の薬と夜の薬を間違えて渡してしまいました。", "朝の薬と夜の薬を、間違えて渡してしまいました。"},
                {"薬を間違えて飲ませてしまいました。", "利用者さんに間違った薬を飲ませてしまいました。"},
                {"明日は手術なので、田中さんに水を飲ませないでください。", "明日は田中さんの手術なので、田中さんに水を飲ませないでください。"},
                {"明日は検査なので、佐藤さんは朝から禁食にしてください。", "明日は佐藤さんの検査なので、朝から佐藤さんに何も食べさせないでください。"},
                {"明日は検査なので、田中さんに仕事を頼んでください。"},
                {"私は明日は手術なので、田中さんに水を飲ませないでください。"},
                {"痛いところ、2錠飲ませました。"}})
            eq(SourceWords.ja(p[0]), p[p.length - 1], "wrong dose " + p[0]);
    }

    private static void staffReports() {
        for (String[] p : new String[][]{
                {"औषधि दिन बाँकी छ।", "औषधि अझै खुवाएको छैन।"},
                {"बेलुकाको औषधि खान बाँकी छ।", "बेलुकाको औषधि अझै खानुभएको छैन।"},
                {"इन्सुलिन १० युनिट दिनुपर्नेमा २० युनिट दिएँ।", "इन्सुलिन १० युनिट दिनुपर्ने थियो, तर २० युनिट दिएँ।"},
                {"पानी बाक्लो नबनाई दिएँछु।", "बाक्लो नबनाई पानी दिएँछु।"},
                {"अक्सिजन ८८ मा झर्यो।", "अक्सिजन ८८ सम्म घट्यो।"},
                {"मैले औषधि खान बाँकी छ।"},
                {"औषधि दुई दिनको बाँकी छ।"},
                {"भाडा दिन बाँकी छ।"},
                {"पात झर्यो।"},
                {"पानी बाक्लो बनाएर दिनुहोस्।"}})
            eq(SourceWords.neInput(p[0]), p[p.length - 1], "staff report " + p[0]);
        for (String[] p : new String[][]{
                {"Huyết áp của ông tụt xuống 80 trên 50.", "Huyết áp của ông giảm còn 80/50 mmHg."},
                {"Huyết áp tụt xuống 90/60.", "Huyết áp giảm còn 90/60 mmHg."},
                {"Huyết áp giảm xuống chín mươi trên sáu mươi.", "Huyết áp giảm còn 90/60 mmHg."},
                {"Đụng vào là bà kêu đau.", "Khi chạm vào thì bà nói là bị đau."},
                {"Chạm vào chân là ông kêu đau.", "Khi chạm vào chân thì ông nói là bị đau."},
                {"Bà kêu đau đầu dữ dội.", "Bà nói là bị đau đầu dữ dội."},
                {"Sợ là ông nuốt mất răng giả rồi.", "Có lẽ ông đã nuốt răng giả rồi."},
                {"Sợ là bà ngã rồi.", "Có lẽ bà đã ngã rồi."},
                {"Tay phải của ông không cử động được.", "Tay phải của ông ấy không cử động được."},
                {"Tay phải của ông có cử động được không?"},
                {"Sợ là bà sẽ ngã."},
                {"Bà kêu tôi lại.", "Bà gọi tôi lại."},
                {"Ông xuống 80 cân rồi.", "Ông xuống 80 kg rồi."},
                {"Đừng chạm vào ông.", "Đừng chạm vào người ông."},
                {"Tay phải của ông ấy không cử động được."}})
            eq(ViNormalizer.forViJa(p[0]), p[p.length - 1], "staff report " + p[0]);
        for (String[] p : new String[][]{
                {"ne", "लडेको कसैले देखेन।", "लडेको=転んだところ"}, {"ne", "म लडेको कसैले पनि देखेको छैन।", "लडेको=転んだところ"}, {"ne", "दुई जना झगडा गरेर लडेको कसैले देखेन।", ""},
                {"ne", "फेरि लड्न सक्नुहुन्छ।", "लड्न सक्नुहुन्छ=転ぶかもしれません"}, {"ne", "उहाँलाई एक्लै नछोड्नुहोस्, फेरि लड्न सक्नुहुन्छ।", "लड्न सक्नुहुन्छ=転ぶかもしれません"},
                {"ne", "उहाँ रोगसँग लड्न सक्नुहुन्छ।", ""}, {"ne", "उहाँ लड्न सक्नुहुन्छ।", "लड्न=転ぶ"},
                {"ne", "भोलि अपरेशन छ।", "अपरेशन=手術"}, {"ne", "उहाँले नक्कली दाँत निल्नुभयो होला।", "निल्नुभयो=飲み込んだ"},
                {"ne", "उहाँले औषधि निल्नुभयो।", ""}, {"ne", "बेडको रेलिङ राख्न बिर्सिएँ।", "रेलिङ राख्न=柵を上げるの"},
                {"vi", "Bà bị xương cá mắc ở cổ.", "mắc ở cổ=のどに詰まる"}, {"vi", "Bà bị đau ở cổ.", ""},
                {"vi", "Bà đang ở dưới sàn.", "ở dưới sàn=床の上にいる"}, {"vi", "Thuốc rơi ở dưới sàn.", ""}})
            eq(hints(p[0], "ja", p[1]), p[2], "staff report, hint " + p[1]);
    }

    /** 禁食にしてください is asked of the staff: "do not eat" was said to the one who hears it (device, 2026-12-28) */
    private static void fasting() {
        for (String[] p : new String[][]{
                {"夕食後は禁食にしてください。", "夕食後は利用者さんに何も食べさせないでください。"},
                {"今日は禁食にしてください。", "今日は利用者さんに何も食べさせないでください。"},
                {"明日の朝から絶食にしてください。", "明日の朝から利用者さんに何も食べさせないでください。"},
                {"検査があるので、朝は禁食にしてください。", "検査があるので、朝は利用者さんに何も食べさせないでください。"},
                {"検査があるので朝は禁食でお願いします。", "検査があるので朝は利用者さんに何も食べさせないでください。"},
                {"田中さんは今日、禁食にしてください。", "今日、田中さんに何も食べさせないでください。"},
                {"田中さんを禁食にしてください。", "田中さんに何も食べさせないでください。"},
                {"夕食後は禁食にして、水だけ飲ませてください。", "夕食後は利用者さんに何も食べさせないで、水だけ飲ませてください。"},
                {"今日は禁食にしておいてください。", "今日は利用者さんに何も食べさせないでください。"},
                {"明日は検査なので、佐藤さんは朝から禁食にしてください。", "明日は佐藤さんの検査なので、朝から佐藤さんに何も食べさせないでください。"},
                {"禁食にしないでください。", "利用者さんに、いつもどおり食事を出してください。"},
                {"田中さんは禁食です。"},
                {"禁食を守ってください。"},
                {"明日は禁食ですか？"},
                {"禁食にしました。"},
                {"私は今日、禁食にしています。"},
                {"利用者さんは禁食にしています。"},
                {"禁食にしてもいいですか？"}}) {
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "fasting " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "fasting, Vietnamese " + p[0]);
        }
        eq(JaNumberPhrases.forNepali("検査なので田中さんは今日禁食にしてください。"), "検査なので田中さんには今日何も食べさせないでください。", "fasting, the name inside the clause");
    }

    /** 十分ずつ in Vietnamese ("evenly", "bit by bit"); 十分間に合う is not ten minutes (KanjiNumber) */
    // spoken reports of the one in care (2026-12-29): 〜ちゃって, ムセ, 振戦, ご飯のとき, うんち 3日, 酸素 2リットル流してます, 二、三回, サチュ, 上が九十切って, 錠ずつ, もう一か月
    // own sentences run on Kaggle (2026-12-29): meal amounts read as "I ate", 薬をつぶさないで, 八時十分前 in kanji for Vietnamese; 水1200 read as Wednesday
    private static void ownBatch1229() {
        // proverbs in kanji or kana: the meaning, not the words (gods and curses, the sound alone)
        for (String[] p : new String[][] {{"相変わらずさわらぬ神にたたりなしという態度です。", "相変わらず余計なことに関わらなければ災いは起きないという態度です。"},
                {"いそがばまわれですね。", "急ぐときほど遠回りでも確かな方法がよいですね。"}, {"猿も木から落ちるって言いますから。", "上手な人でも失敗することがあるって言いますから。"},
                {"石の上にも3年ですよ。", "我慢して続ければいつか報われるですよ。"}, {"転ばぬ先の杖です。", "失敗しないように前もって用心することです。"},
                {"神社にお参りして、さわらないでね。"}})
            eq(JaNormalizer.modernize(p[0]), p[p.length - 1], "proverb " + p[0]);
        // 止めて after 〜ようとしたら: the resident is held back, not the listener told to stop
        for (String[] p : new String[][] {{"一人で立とうとしたら、止めてください。", "一人で立とうとしたら、制止してください。"}, {"車を止めてください。"}})
            eq(JaNormalizer.modernize(p[0]), p[p.length - 1], "held back " + p[0]);
        // who does it, and to whom: 〜さんに飲ませてもらいました
        for (String[] p : new String[][] {{"おばあさんは、お孫さんに薬を飲ませてもらいました。", "お孫さんが、おばあさんに薬を飲ませてあげました。"}, {"昨日、田中さんは看護師さんに血圧を測ってもらった。", "昨日、看護師さんが、田中さんの血圧を測ってあげた。"}, {"佐藤さんは、息子さんに散歩に連れて行ってもらいました。", "息子さんが、佐藤さんを散歩に連れて行ってあげました。"}, {"おばあさんは、看護師さんに爪を切ってもらっています。", "看護師さんが、おばあさんの爪を切ってあげています。"}, {"新しい職員は、看護師に手順を見せてもらいました。", "看護師が、新しい職員に手順を見せてあげました。"}, {"お父さんは娘さんにご飯を食べさせてもらっていました。", "娘さんが、お父さんにご飯を食べさせてあげていました。"}, {"おじいさんは、お嫁さんに薬を塗ってもらいました。", "お嫁さんが、おじいさんに薬を塗ってあげました。"}, {"おばあさんは、娘さんに薬を飲ませてもらっていません。", "娘さんが、おばあさんに薬を飲ませてあげていません。"},
                {"職員は、利用者さんに手を洗ってもらいました。"}, {"看護師さんは、おばあさんに体を起こしてもらいました。"}, {"田中さんは、鈴木さんに手を洗ってもらいました。"}, {"職員は、利用者さんに薬を塗ってもらいました。"}, {"おばあさんは、娘さんに薬を飲ませてもらってください。"}, {"おばあさんは、娘さんに薬を飲ませてもらって、眠りました。"}, {"おばあさんは、娘さんに薬を飲ませました。"}})
            for (String got : new String[]{JaNumberPhrases.forNepali(p[0]), JaNumberPhrases.forVietnamese(p[0])}) eq(got, p[p.length - 1], "cared for by " + p[0]);
        // forms that lost or turned their meaning (training thread, 2026-12-31)
        for (String[] p : new String[][] {{"奥さんは、ご主人に水を飲ませてもらっています。", "ご主人が、奥さんに水を飲ませてあげています。"},
                {"薬を飲み込んだことを、確認してください。", "利用者さんが薬を飲み込んだことを、確認してください。"},
                {"説明が分かったか、確認してください。", "利用者さんが説明を理解できたか、確認してください。"},
                {"好きな食べ物を、家族に聞いてください。", "利用者さんの好きな食べ物を、家族に聞いてください。"},
                {"帰りたい気持ちを受け止めてください。", "利用者さんの帰りたい気持ちを受け止めてください。"},
                {"入浴を中止した場合は、理由を記録してください。", "利用者さんの入浴を中止した場合は、理由を記録してください。"},
                {"食事を断った時は、時間を記録してください。", "利用者さんが食事を断った時は、時間を記録してください。"},
                {"以前転倒した場所を、共有してください。", "利用者さんが以前転倒した場所を、共有してください。"},
                {"目を見て、名前を呼んで声をかけてください。", "利用者さんの目を見て、名前を呼んで声をかけてください。"},
                {"同じ目線で話しかけてください。", "利用者さんと同じ目線で話しかけてください。"},
                {"本人の同意を確認してください。", "利用者さん本人の同意を確認してください。"},
                {"手すりを清拭してください。", "手すりを拭いてください。"},
                {"車椅子を清拭しないでください。", "車椅子を拭かないでください。"},
                {"連絡が取れない職員は、名前を記録してください。", "連絡が取れない職員の名前を記録してください。"},
                {"けんかになったら、利用者さん同士を離してください。", "けんかになったら、利用者さん同士を離れた場所に移してください。"},
                {"薬を飲み込んだか教えてください。", "薬を飲み込んだか教えてください。"},
                {"私の好きな食べ物を、家族に聞いてください。", "私の好きな食べ物を、家族に聞いてください。"},
                {"私の目を見て話しかけてください。", "私の目を見て話しかけてください。"},
                {"息子が薬を飲み込んだか、確認してください。", "息子が薬を飲み込んだか、確認してください。"},
                {"祖父のことです。薬を飲み込んだか、確認してください。", "祖父のことです。薬を飲み込んだか、確認してください。"},
                {"職員の休みは、本人の希望を確認してください。", "職員の休みは、本人の希望を確認してください。"},
                {"椅子に座ったまま、足を清拭してください。", "椅子に座ったまま、足を清拭してください。"},
                {"手すりにつかまってもらって清拭してください。", "手すりにつかまってもらって清拭してください。"},
                {"利用者さんから目を離してください。", "利用者さんから目を離してください。"},
                {"課長に残るように言われました。", "課長から残るように言われました。"},
                {"部長に残ってと言われました。", "部長から残ってと言われました。"},
                {"係長に明日来るように言われました。", "係長から明日来るように言われました。"},
                {"先生に水をたくさん飲むように言われました。", "先生から水をたくさん飲むように言われました。"},
                {"先生に運動するように言われました。", "先生から運動するように言われました。"},
                {"主任に夜勤をしてくださいと頼まれました。", "主任から夜勤をしてくださいと頼まれました。"},
                {"医師に塩分を控えるように言われました。", "医師から塩分を控えるように言われました。"},
                {"看護師にゆっくり歩くように言われました。", "看護師からゆっくり歩くように言われました。"},
                {"施設長に早く帰るように言われました。", "施設長から早く帰るように言われました。"},
                {"先生にたばこを吸わないように言われました。", "先生からたばこを吸わないように言われました。"},
                {"ランさんに田中さんのことを頼まれました。", "ランさんから、田中さんの世話を頼まれました。"},
                {"ランさんに薬を取りに行ってもらいました。", "ランさんが薬を取りに行ってくれました。"},
                {"ランさんに荷物を取りに行ってもらった。", "ランさんが荷物を取りに行ってくれた。"},
                {"田中さんに着替えを見られました。", "着替えているところを田中さんに見られました。"},
                {"私は課長に残るように言われました。", "私は課長から残るように言われました。"},
                {"田中さんに待ってと言われました。", "田中さんから待ってと言われました。"},
                {"先生に聞くように言われました。", "先生に聞くように言われました。"},
                {"課長に報告するように言われました。", "課長に報告するように言われました。"},
                {"先生に電話するように言われました。", "先生に電話するように言われました。"},
                {"課長に渡すように言われました。", "課長に渡すように言われました。"},
                {"看護師に薬を渡すように言われました。", "看護師に薬を渡すように言われました。"},
                {"田中さんに薬を飲ませるように言われました。", "田中さんに薬を飲ませるように言われました。"},
                {"田中さんに水を飲んでもらうように言われました。", "田中さんに水を飲んでもらうように言われました。"},
                {"利用者さんに座ってもらうように言われました。", "利用者さんに座ってもらうように言われました。"},
                {"課長に言いました。", "課長に言いました。"},
                {"課長に残ってもらいました。", "課長に残ってもらいました。"},
                {"課長に残るように言いました。", "課長に残るように言いました。"},
                {"田中さんに残るように言ってくださいと頼まれました。", "田中さんに残るように言ってくださいと頼まれました。"},
                {"ランさんに薬を取りに行ってもらってください。", "ランさんに薬を取りに行ってもらってください。"},
                {"ランさんに薬を取りに行ってもらいましょう。", "ランさんに薬を取りに行ってもらいましょう。"},
                {"ランさんに薬を取りに行ってもらいましたか？", "ランさんに薬を取りに行ってもらいましたか？"},
                {"母に会いに来るように言われました。", "母に会いに来るように言われました。"},
                {"田中さんに食べさせるように言われました。", "田中さんに食べさせるように言われました。"},
                {"先生に来てもらうように言われました。", "先生に来てもらうように言われました。"},
                {"田中さんに起きてもらうように頼まれました。", "田中さんに起きてもらうように頼まれました。"},
                {"先生に診てもらうように言われました。", "先生に診てもらうように言われました。"},
                {"娘さんに来るように伝えてと言われました。", "娘さんに来るように伝えてと言われました。"},
                {"田中さんに歩いてもらってと言われました。", "田中さんに歩いてもらってと言われました。"},
                {"利用者さんに待つように言ってと頼まれました。", "利用者さんに待つように言ってと頼まれました。"},
                {"先生に見られました。", "先生に見られました。"},
                {"田中さんに書類を書いてもらうように言われました。", "田中さんに書類を書いてもらうように言われました。"},
                {"だれか、まだ薬を飲んでいませんか？", "まだ薬を飲んでいない人はいますか？"},
                {"だれが、お昼を食べていませんか？", "お昼を食べていない人は誰ですか？"},
                {"まだお風呂に入っていない人を教えてください。", "誰がまだお風呂に入っていないか、教えてください。"},
                {"赤いボタンを押すだけです。", "赤いボタンを押すだけでいいです。"},
                {"おばあさんを急がせずに、ゆっくり歩いてください。", "おばあさんを急がせないで、ゆっくり歩いてください。"},
                {"看護師さんは傷を見るだけで、薬は塗りませんでした。", "看護師さんは傷を見ましたが、薬は塗りませんでした。"},
                {"先輩に見てもらいながら、オムツを替えてください。", "先輩がそばで見ている中で、オムツを替えてください。"},
                {"咳が出ている人をすぐに報告してください。", "咳が出ている人がいたら、すぐに報告してください。"},
                {"隣の人に押されて、転びました。", "横にいた人に押されて、転びました。"},
                {"誰か手伝ってくれませんか？"}, {"あとは運ぶだけです。"}, {"母は横に置くだけです。"}, {"見ているだけです。"}, {"電車で出かけるだけです。"}, {"財布を見つけるだけです。"}, {"待たせずにすみました。"}, {"看護師さんに傷を見てもらいました。"}, {"隣の人に挨拶しました。"}, {"薬を飲んでいない人を教えてください。"}})
            for (String got : new String[]{JaNumberPhrases.forNepali(p[0]), JaNumberPhrases.forVietnamese(p[0])}) eq(got, p[p.length - 1], "form " + p[0]);
        // マヒ, 片まひ in kana
        for (String[] p : new String[][] {{"マヒはありますか？", "麻痺はありますか？"}, {"片まひがあります。", "片麻痺があります。"}, {"ヒマヒマしていました。"}, {"まひるさんが来ました。"}, {"左まひるさんです。"}})
            eq(JaNormalizer.modernize(p[0]), p[p.length - 1], "kana " + p[0]);
        // 熱は下がりました, 指示で…は抜きです: see JaNumberPhrases.WORDS
        for (String[] p : new String[][] {{"熱は下がりましたが、まだ食欲が戻っていません。", "熱が下がりましたが、まだ食欲が戻っていません。"},
                {"主治医の指示で、明日の朝食は抜きです。", "主治医の指示で、明日の朝食はなしです。"}, {"検査なので、昼食は抜きになります。", "検査なので、昼食はなしになります。"},
                {"私は朝ごはん抜きです。"}, {"夜だけ抜きですね。"}, {"微熱は下がりません。"}})
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "fever, skipped meal " + p[0]);
        // the one replaced is the one named; a door is not the resident; 半泣き is no half day
        for (String[] p : new String[][] {{"佐藤さんの夜勤を代わってください。", "佐藤さんの代わりに夜勤をしてください。"}, {"私の夜勤を代わってください。", "私の代わりに夜勤をしてください。"},
                {"ドアが閉まろうとしたら、知らせてください。"}, {"1日半泣きでした。"},
                {"犬がさわろうとしたら、教えてください。"}, {"猫がりんごを取ろうとしたら、教えてください。"}, {"起き上がろうとしたら、教えてください。", "利用者さんが起き上がろうとしたら、教えてください。"},
                {"おむつを脱がせようとしたら、教えてください。", "利用者さんがおむつを脱がせようとしたら、教えてください。"}})
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "desk check " + p[0]);
        // a word with two senses, chosen by the words around it: see JaNumberPhrases.WORDS
        for (String[] p : new String[][] {{"薬が切れてきたみたいで、痛がっています。", "薬の効き目が切れてきたみたいで、痛がっています。"},
                {"痛み止めが切れる時間です。", "痛み止めの効き目が切れる時間です。"}, {"薬が切れたので、もらってきてください。"},
                {"痰が切れません。", "痰を出しにくいです。"}, {"痰が切れにくいようです。", "痰を出しにくいようです。"}, {"糸が切れません。"},
                {"痰が切れなくて、苦しそうです。"}, {"痰が切れませんでした。", "痰を出しにくかったです。"}, {"痰が出せませんでした。", "痰を出しにくかったです。"}, {"痰が切れないで困っています。"},
                {"漂白剤を飲んでしまいました。", "利用者さんが漂白剤を飲んでしまいました。"}, {"ボタン電池を飲み込みました。", "利用者さんがボタン電池を飲み込みました。"}, {"ティッシュを食べてしまったようです。", "利用者さんがティッシュを食べてしまったようです。"}, {"間違えて洗剤を飲んでしまって、苦しそうです。", "利用者さんは間違えて洗剤を飲んでしまって、苦しそうです。"}, {"おむつを口に入れています。", "利用者さんがおむつを口に入れています。"}, {"たばこを食べてしまいました。", "利用者さんがたばこを食べてしまいました。"},
                {"私が洗剤を飲んでしまいました。"}, {"子どもがボタン電池を飲み込みました。"}, {"誰が漂白剤を飲みましたか？"}, {"洗剤を飲んでしまいましたか？"}, {"漂白剤を飲まないでください。"}, {"洗剤を飲んでいません。"}, {"入れ歯を口に入れました。"}, {"洗剤を飲んでしまいました、孫が。"}, {"弟が昨日、間違えて洗剤を飲んでしまいました。"}, {"お茶を飲んでしまいました。"}, {"洗剤を飲んでしまったら、すぐ知らせてください。"}, {"母のことです。洗剤を飲んでしまいました。"},
                {"今夜が峠だそうです。", "今夜が命に関わる一番危ない時だそうです。"}, {"先生から、今夜が峠だと言われました。", "先生から、今夜が命に関わる一番危ない時だと言われました。"},
                {"仕事は今日が峠です。"}, {"暑さは今週が峠です。"}, {"この峠です。"},
                {"薬がきれて、痛がっています。", "薬の効き目が切れて、痛がっています。"}, {"薬がきれいに並んでいます。"}, {"薬がきれたので、もらってきてください。"},
                {"祖父のことです。危篤です。"}, {"父が倒れました。瞳孔が開いています。"}, {"祖父が入院しました。一命を取り留めました。"}, {"大変です。危篤です。", "大変です。利用者さんが危篤です。"}, {"薬が切れたのに、時間がなくて病院に行けません。"}, {"お腹が下ってしまいました。", "下痢をしてしまいました。"}, {"痰が切れなかったので、吸引しました。", "痰が出せなかったので、吸引しました。"}, {"痰が切れないように加湿します。"},
                {"薬が切れたようなので、もらってきてください。"}, {"薬が切れたので、頭痛の薬をもらってきてください。"},
                {"薬が切れたので、時間があるときに取りに行ってください。"}, {"薬が切れる頃なので、注文してください。"}, {"麻酔が切れて痛いそうです。"},
                {"お腹が下っています。", "下痢をしています。"}, {"坂を下っています。"}, {"容体は峠を越えました。", "容体は危ない時期を越えました。"}, {"車で峠を越えました。"}}) {
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "two senses " + p[0]);
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "two senses, Nepali " + p[0]);
        }
        // words written half in kana (交ぜ書き): the kanji; not inside other words (から致します, いちばん回って)
        for (String[] p : new String[][] {{"こん身の選曲でした。", "渾身の選曲でした。"},
                {"食事のとき誤えんに注意してください。", "食事のとき誤嚥に注意してください。"},
                {"脳こうそくで入院しました。", "脳梗塞で入院しました。"},
                {"じょくそうができています。", "褥瘡ができています。"},
                {"吸たんをお願いします。", "吸痰をお願いします。"},
                {"失きんがありました。", "失禁がありました。"},
                {"点数をばん回しました。", "点数を挽回しました。"},
                {"こちらから致します。"},
                {"いちばん回ってます。"},
                {"ありがとう痛みが取れました。"}, {"背中がそう痒くないです。"}, {"一ばん回数が多いのは朝です。"}, {"応えん下さい。"},
                {"とう痛の訴えがあります。", "疼痛の訴えがあります。"}, {"そう痒感があります。", "瘙痒感があります。"},
                {"急こうそくで走る。"}})
            eq(JaNormalizer.modernize(p[0]), p[p.length - 1], "mazegaki " + p[0]);
        // なると as an item of a list of foods was read as "then": なると巻き; not a clause (そうなると, なると、大変。)
        for (String[] p : new String[][] {{"なると、ラーメン、餃子。", "なると巻き、ラーメン、餃子。"}, {"ちくわ、なると、ラーメン。", "ちくわ、なると巻き、ラーメン。"},
                {"なると、大変。"}, {"なると、困る、大変。"}, {"そうなると、ラーメン、餃子。"}, {"大人になると、驚きます。"}})
            eq(JaNumberPhrases.apply(p[0]), p[p.length - 1], "なると in a list " + p[0]);
        // 30000000円 came out as 300,000,000 येन in Nepali; with thousands commas it is read right. Amounts only, not a phone number or a year
        for (String[] p : new String[][] {{"30000000円かかりました。", "30,000,000円かかりました。"}, {"2500000円です。", "2,500,000円です。"}, {"4500円です。", "4,500円です。"},
                {"電話番号は09012345678です。"}, {"2026年です。"}, {"12,000円です。"}, {"10万5000円です。"}})
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "grouped amount, Nepali " + p[0]);
        eq(JaNumberPhrases.forVietnamese("30000000円かかりました。"), "30000000円かかりました。", "grouped amount, not Vietnamese");
        // a care record in the honorific present: "will visit", "must eat" in both languages; the past is read right
        for (String[] p : new String[][] {{"午後、長女が面会される。", "午後、長女が面会されました。"}, {"昼食は全量召し上がる。", "利用者さんが昼食は全量召し上がりました。"}, {"夜間は良眠される。", "夜間は良眠されました。"}, {"入浴後、水分を200ml飲まれる。", "入浴後、ご本人が水分を200ml飲まれました。"}, {"明日、長女が面会される予定です。"}, {"毎朝、新聞を読まれる。"}, {"午後から面会される。"}, {"十時に入浴される。"}, {"注意される。", "注意されました。"}, {"食べられる。"}, {"むせ込みあり。昼食は8割召し上がる。", "むせ込みあり。利用者さんが昼食は8割召し上がりました。"}, {"こちらは田中様がよく利用される部屋です。"}, {"見ていて癒される。"}, {"野菜ジュースを飲まれました。", "ご本人が野菜ジュースを飲まれました。"}, {"昼食後、お茶を飲まれました。", "昼食後、ご本人がお茶を飲まれました。"}, {"お茶は飲まれましたか。"}, {"田中様が新聞を読まれました。"}, {"警察に保護されました。"}})
            for (String r : new String[] {JaNumberPhrases.apply(p[0])}) eq(r, p[p.length - 1], "record present " + p[0]);
        for (String t : new String[] {"角度は七度五分です。", "冷蔵庫は七度五分です。", "ベッドを七度五分に上げてください。", "お風呂は七度五分ぬるいです。", "温度は七度五分です。", "八度五分休んだ。", "六度五分前に来た。"}) eq(JaAmounts.toDigits(t).contains("3") ? "fever" : "stays", "stays", "no body temperature " + t);
        eq(SafetyCheck.find("vi", "ja", "Mở cửa ra", "\u05DC\u05D4"), "script", "a third script"); eq(SafetyCheck.find("ja", "vi", "手を出して。", "Đưa \u0440\u0430 tay."), "script", "a third script, Vietnamese"); eq(String.valueOf(SafetyCheck.find("vi", "ja", "Đau α", "αが痛い、OK。")), "null", "Greek and Latin stay");
        // a care record's own spelling (made-up sentences): came out as an order, "good at speaking", "the left side's amount", "contact"
        for (String[] p : new String[][] {{"左記量召し上がる。", "利用者さんが左に書いた量を召し上がりました。"}, {"開口良く、完食。", "口をよく開けて、完食。"}, {"左量が飲み終わる頃に声をかけた。", "左に書いた量を飲み終わる頃に声をかけた。"},
                {"鈴木CWが検温した。", "鈴木さんが検温した。"}, {"声掛けしてもらうも、返事なし。", "声をかけてもらいましたが、返事なし。"}, {"検温するも、37.9度。", "検温しましたが、37.9度。"},
                {"食堂においでになる。", "食堂に来られました。"}, {"「また明日。」と食堂へ戻られる。", "「また明日。」と食堂へ戻られました。"},
                {"2点クーリングを開始する。", "体の2か所を冷やす処置を開始する。"}, {"起きずに朝食はとられなかった。", "起きずに朝食は召し上がらなかった。"}, {"昼食には手をつけられず、下膳した。", "昼食は召し上がらず、下膳した。"}, {"両脇をクーリングする。", "両方のわきの下を冷やす。"}, {"開口してください。", "口を開けてください。"},
                {"夜勤CWが対応した。", "夜勤の職員が対応した。"}, {"どなたがおいでになる。"}, {"お客様が毎週おいでになる。"}, {"医者に相談するも良し。"}, {"相談するもしないも自由です。"}, {"食事代をとられなかった。"}, {"クーリングオフの説明を受けました。"}, {"クーリングダウンをします。"}, {"開口部を閉めてください。"}, {"検温するもの。"}, {"明日おいでになる予定です。"}})
            eq(JaNumberPhrases.apply(p[0]), p[p.length - 1], "care record " + p[0]);
        for (String[] p : new String[][] {{"みそ汁で咽て、せきが続いた。", "みそ汁でむせて、せきが続いた。"}, {"咽なく飲み込めた。", "むせなく飲み込めた。"}, {"お茶で咽せたため、休んだ。", "お茶でむせたため、休んだ。"}, {"咽が渇きました。"}, {"嗚咽が聞こえました。"}, {"咽び泣いていました。"}, {"咽頭が赤いです。"},
                {"3時にナースコールあり。", "3時にナースコールが鳴りました。"}, {"ナースコールがありますので、押してください。"}, {"朝の脈拍HR110と高めで、休む。", "朝の脈拍は110で少し高く、休む。"}, {"血圧は低めです。", "血圧は少し低いです。"}, {"体温が高めでした。", "体温が少し高かったです。"}, {"値段は高めです。"}, {"血圧の高い人はいますか。"},
                {"お尻に赤身がある。", "お尻に赤みがある。"}, {"赤身の魚が好きです。"}, {"足が悪いので、赤身の肉を買ってきました。"}, {"無理に起床を促すことはしない。", "無理に起こすことはしない。"}, {"夕食の声掛けのため、部屋へ行った。", "夕食の時間だと知らせるため、部屋へ行った。"}})
            eq(JaNumberPhrases.apply(p[0]), p[p.length - 1], "care record word " + p[0]);
        eq(HintWords.add("ja", "ne", "仕事が進まないため、手伝います。", new java.util.ArrayList<>()).stream().noneMatch(t -> t.toString().contains("चपिङ") || String.valueOf(t.target).contains("चपिङ")) ? "none" : "board", "none", "進まないため is no cutting board");
        // ja -> vi: a symptom said without a subject keeps none ("tôi" the model guessed goes); kept when the Japanese says who
        for (String[] p : new String[][] {{"頭が少し痛いです。", "Đầu tôi hơi đau một chút.", "Đầu hơi đau một chút."}, {"胸が苦しいです。", "Tôi bị tức ngực.", "Bị tức ngực."},
                {"最近、体重が二キロ減りました。", "Dạo gần đây cân nặng của tôi giảm được 2 kg.", "Dạo gần đây cân nặng giảm được 2 kg."},
                {"私は頭が少し痛いです。", "Tôi hơi đau đầu."}, {"おかゆは全部食べました。", "Tôi đã ăn hết cháo rồi."}, {"まだ来ていません。", "Tôi vẫn chưa đến.", "Vẫn chưa đến."}, {"まだ帰っていません。", "Tôi vẫn chưa về.", "Vẫn chưa về."}, {"私はまだ着いていません。", "Tôi vẫn chưa đến."}, {"最近、少し疲れています。", "Dạo gần đây tôi hơi mệt."},
                {"頭が痛いので、あとで血圧を測ってください。", "Hãy đo huyết áp cho tôi sau."}, {"田中さんの手がしびれています。", "Tay tôi bị tê."}, {"頭が痛い。", "Tôi."}, {"体が熱っぽいです。", "Người tôi bị nóng."}, {"朝から体が痛いです。", "Từ sáng người tôi bị đau nhức."}, {"背中がかゆいので、かいてくれますか。", "Lưng tôi ngứa, bạn có thể gãi cho tôi không?"}, {"お腹が痛いので、誰か来て。", "Bụng đau quá, có ai đến giúp tôi không?"}, {"なんか、だるくて。", "Tôi thấy mệt mỏi.", "Thấy mệt mỏi."}})
            eq(ViUnsaidSubject.drop(p[0], p[1]), p[p.length - 1], "unsaid subject, Vietnamese " + p[0]);
        // 起きたら、すぐ教えてください: "I will tell you when I wake up" in Vietnamese; only requests to tell / call, only the sentence head
        for (String[] p : new String[][] {{"起きたら、すぐ教えてください。", "起きたのが分かったら、すぐ教えてください。"}, {"朝、目が覚めたら知らせてね。", "朝、目が覚めたのが分かったら知らせてね。"},
                {"私が起きたら、すぐ教えてください。"}, {"終わったら、すぐ教えてください。"}, {"起きたら、顔を洗ってください。"}})
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "woken, Vietnamese " + p[0]);
        eq(JaNumberPhrases.forNepali("起きたら、すぐ教えてください。"), "起きたら、すぐ教えてください。", "woken, not Nepali");
        for (String[] p : new String[][]{
                {"おかゆ、八割食べました。", "利用者さんがおかゆ、八割食べました。"},
                {"昼ごはんは三分の一くらい残しました。", "利用者さんが昼ごはんは三分の一くらい残しました。"},
                {"朝ごはんを半分残しました。", "利用者さんが朝ごはんを半分残しました。"},
                {"お茶は一口も飲みませんでした。", "利用者さんがお茶は一口も飲みませんでした。"},
                {"私はお昼は全部食べました。"},
                {"山田さんは朝ごはんを半分残しました。"},
                {"お茶は少し熱いです。"},
                {"薬をつぶさないでください。", "薬を細かくつぶさないでください。"},
                {"八時十分前に起こしてください。", "7時50分に起こしてください。"},
                {"九時十三分前です。"},
                {"朝8昼5夕10水1200", "朝8昼5夕10水分1200"},
                {"食事は朝8昼5夕10、水1200でした。", "食事は朝8昼5夕10、水分1200でした。"},
                {"月2水3で通所です。"},
                {"水1200、尿900。"},
                {"昼ごはんを全部食べました、おいしかったです。"}, {"お昼は全部食べて、お腹いっぱいです。"}})
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "own 12-29, Nepali " + p[0]);
        for (String[] p : new String[][]{
                {"おかゆ、八割食べました。", "利用者さんがおかゆ、八割食べました。"},
                {"昼ごはんは三分の一くらい残しました。", "利用者さんが昼ごはんは三分の一くらい残しました。"},
                {"朝ごはんを半分残しました。", "利用者さんが朝ごはんを半分残しました。"},
                {"お茶は一口も飲みませんでした。", "利用者さんがお茶は一口も飲みませんでした。"},
                {"私はお昼は全部食べました。"},
                {"山田さんは朝ごはんを半分残しました。"},
                {"お茶は少し熱いです。"},
                {"薬をつぶさないでください。", "薬を細かくつぶさないでください。"},
                {"八時十分前に起こしてください。", "7時50分に起こしてください。"},
                {"九時十三分前です。"},
                {"朝8昼5夕10水1200", "朝8昼5夕10水分1200"},
                {"食事は朝8昼5夕10、水1200でした。", "食事は朝8昼5夕10、水分1200でした。"},
                {"月2水3で通所です。"},
                {"水1200、尿900。"},
                {"昼ごはんを全部食べました、おいしかったです。"}, {"お昼は全部食べて、お腹いっぱいです。"}})
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "own 12-29, Vietnamese " + p[0]);
    }

    private static void spokenReports() {
        for (String[] p : new String[][]{
                {"夜中に何回も起きちゃってました。", "夜中に何回も起きていました。"},
                {"お昼、半分くらい残しちゃいました。", "利用者さんがお昼、半分くらい残してしまいました。"},
                {"吐いちゃって、茶色っぽいのが混じってました。", "吐いてしまって、茶色っぽいのが混じってました。"},
                {"お薬飲むの嫌がっちゃって、飲んでくれませんでした。", "お薬飲むの嫌がってしまって、飲んでくれませんでした。"},
                {"薬を飲んじゃってたので、様子を見ています。", "薬を飲んでいたので、様子を見ています。"},
                {"おもちゃって楽しいですね。"},
                {"かぼちゃって甘いですね。"},
                {"大丈夫だったんじゃって思いました。"},
                {"食事中ムセ込みあり。", "食事中むせ込みあり。"},
                {"手指振戦、発汗あり。", "手の震え、発汗あり。"},
                {"ご飯のときむせちゃって、咳込んでました。", "食事のときむせてしまって、咳込んでました。"},
                {"ご飯の時間です。"},
                {"ご飯の炊き方を教えてください。"},
                {"うんち、三日出てないんですよ。"},
                {"うんちが3日出ていません。", "利用者さんは3日間、排便がありません。"},
                {"酸素、2リットルで流してます。", "酸素の流量は毎分2リットルです。"},
                {"酸素は2リットルで流しています。", "酸素の流量は毎分2リットルです。"},
                {"酸素は2リットルで流してください。"},
                {"二、三回せき込んでました。", "2〜3回せき込んでました。"},
                {"月に2、3回くらいです。", "月に2〜3回くらいです。"},
                {"1、2個で止めます。", "1〜2個で止めます。"},
                {"サチュレーション、九十二まで下がりました。", "酸素飽和度、九十二まで下がりました。"},
                {"血圧、上が九十切ってます。", "上の血圧が九十を下回ってます。"},
                {"朝の薬、二錠ずつ飲んでもらってます。", "朝の薬、1回二錠飲んでもらってます。"}, {"痛み止めは1錠ずつ減らしていきます。"}, {"二錠ずつ増やしてください。"}, {"1錠ずつ減量します。"}, {"1錠ずつ、1週間ごとに減らします。"}, {"1錠ずつ様子を見ながらやめていきます。"},
                {"入院してもう一か月になります。", "入院してから一か月になります。"},
                {"勤めてもう3年になるんです。", "勤めてから3年になるんです。"},
                {"痛み止め、四時間たたないと次は飲めないです。"},
                {"10、11回目です。"},
                {"トイレ行くときは呼んでくれなきゃ困ります。", "トイレ行くときは呼んでください。"},
                {"薬が効いてくれないと困りますよね。"},
                {"転んじゃうから、ゆっくりね。", "転ぶといけないから、ゆっくりね。"},
                {"お口、あーんしてください。", "口を開けてください。"}})
            eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "spoken report, Nepali " + p[0]);
        for (String[] p : new String[][]{
                {"夜中に何回も起きちゃってました。", "夜中に何回も起きていました。"},
                {"お昼、半分くらい残しちゃいました。", "利用者さんがお昼、半分くらい残してしまいました。"},
                {"吐いちゃって、茶色っぽいのが混じってました。", "吐いてしまって、茶色っぽいのが混じってました。"},
                {"お薬飲むの嫌がっちゃって、飲んでくれませんでした。", "お薬飲むの嫌がってしまって、飲んでくれませんでした。"},
                {"薬を飲んじゃってたので、様子を見ています。", "薬を飲んでいたので、様子を見ています。"},
                {"おもちゃって楽しいですね。"},
                {"かぼちゃって甘いですね。"},
                {"大丈夫だったんじゃって思いました。"},
                {"食事中ムセ込みあり。", "食事中むせ込みあり。"},
                {"手指振戦、発汗あり。", "手の震え、発汗あり。"},
                {"ご飯のときむせちゃって、咳込んでました。", "食事のときむせてしまって、咳込んでました。"},
                {"ご飯の時間です。"},
                {"ご飯の炊き方を教えてください。"},
                {"うんち、三日出てないんですよ。"},
                {"うんちが3日出ていません。", "利用者さんは3日間、排便がありません。"},
                {"酸素、2リットルで流してます。", "酸素の流量は毎分2リットルです。"},
                {"酸素は2リットルで流しています。", "酸素の流量は毎分2リットルです。"},
                {"酸素は2リットルで流してください。", "酸素の流量は毎分2リットルにしてください。"},
                {"二、三回せき込んでました。", "2〜3回せき込んでました。"},
                {"月に2、3回くらいです。", "月に2〜3回くらいです。"},
                {"1、2個で止めます。", "1〜2個で止めます。"},
                {"サチュレーション、九十二まで下がりました。", "酸素飽和度、九十二まで下がりました。"},
                {"血圧、上が九十切ってます。", "上の血圧が90を下回ってます。"},
                {"朝の薬、二錠ずつ飲んでもらってます。", "朝の薬、1回二錠飲んでもらってます。"}, {"痛み止めは1錠ずつ減らしていきます。"}, {"二錠ずつ増やしてください。"}, {"1錠ずつ減量します。"}, {"1錠ずつ、1週間ごとに減らします。"}, {"1錠ずつ様子を見ながらやめていきます。"},
                {"入院してもう一か月になります。", "入院してから一か月になります。"},
                {"勤めてもう3年になるんです。", "勤めてから3年になるんです。"},
                {"痛み止め、四時間たたないと次は飲めないです。", "痛み止め、四時間あけてから次を飲みます。"},
                {"10、11回目です。"},
                {"トイレ行くときは呼んでくれなきゃ困ります。", "トイレ行くときは呼んでください。"},
                {"薬が効いてくれないと困りますよね。"},
                {"転んじゃうから、ゆっくりね。", "転ぶといけないから、ゆっくりね。"},
                {"お口、あーんしてください。", "口を開けてください。"}})
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "spoken report, Vietnamese " + p[0]);
    }

    private static void juppun() {
        for (String[] p : new String[][]{
                {"足踏みを十分ずつ続けてください。", "足踏みを10分ずつ続けてください。"},
                {"歩く練習は1日2回、十分ずつにしてください。", "歩く練習は1日2回、10分ずつにしてください。"},
                {"二十分ずつ歩きます。", "20分ずつ歩きます。"}, {"十分おきに様子を見に行きます。", "10分おきに様子を見に行きます。"}, {"もう十分です。"}})
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "juppun, Vietnamese " + p[0]);
        for (String[] p : new String[][]{
                {"まだ十分間に合います。"}, {"今から出れば十分間にあいますよ。"}, {"十分間、座って休んでください。", "10分間、座って休んでください。"},
                {"十分後に戻ります。", "10分後に戻ります。"}})
            eq(nie.translator.rtranslator.jane.text.KanjiNumber.toDigits(p[0]), p[p.length - 1], "juppun, digits " + p[0]);
        for (String[] p : new String[][]{
                {"まだ十分間に合います。", "まだ余裕で間に合います。"}, {"今から出れば十分間にあいますよ。", "今から出れば余裕で間にあいますよ。"},
                {"バスには充分間に合いました。", "バスには余裕で間に合いました。"}, {"二十分間に合わせて作ります。", "20分間に合わせて作ります。"}}) {
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "in good time, Vietnamese " + p[0]);
            eq(JaNumberPhrases.forNepali(JaAmounts.toDigits(p[0])), p[p.length - 1], "in good time, Nepali " + p[0]);
        }
    }

    /** apart from main, which is at the size limit of a Java method (64 KB): new cases go here. A denial before "có ... đâu" stays the only one */
    private static void deniedVietnamese() {
        for (String[] p : new String[][]{
                {"Không phải là có đau đâu.", "Không phải là có đau đâu."},
                {"Tôi không nghĩ là bà có đau đâu.", "Tôi không nghĩ là bà có đau đâu."},
                {"Không, bà có đau đâu.", "Không, bà không đau đâu."},
                {"Bà có nhớ để kính đâu.", "Bà có nhớ để kính đâu."},
                // magi.532
                {"Tôi đâu có uống thuốc.", "Tôi không có uống thuốc."},
                {"Bà đâu có đau.", "Bà không có đau."},
                {"Con đâu có lấy ạ.", "Con không có lấy ạ."},
                {"Đâu có đau.", "Không có đau."},
                {"Đâu có phải thuốc của tôi.", "Không phải thuốc của tôi."},
                {"Bà đâu có bị ngã, em đừng lo.", "Bà không có bị ngã, em đừng lo."},
                {"Bà có bị dị ứng đâu.", "Bà không bị dị ứng đâu."},
                {"Có ai đến đâu.", "Không có ai đến đâu."},
                {"Có thuốc đâu mà uống.", "Không có thuốc nên không uống được."},
                {"Mẹ tôi có khỏe đâu mà đi làm.", "Mẹ tôi không khỏe nên không đi làm."},
                {"Bà có đau đâu mà uống thuốc.", "Bà không đau nên không uống thuốc."},
                {"Tôi không mệt đâu mà nghỉ ạ.", "Tôi không mệt nên không nghỉ ạ."},
                {"Ở đâu có nhà vệ sinh?", "Ở đâu có nhà vệ sinh?"},
                {"Tôi không biết đâu có nhà vệ sinh.", "Tôi không biết đâu có nhà vệ sinh."},
                {"Bà đau đâu có nói em nhé.", "Bà đau đâu có nói em nhé."},
                {"Đâu có đau?", "Đâu có đau?"},
                {"Đâu có gì.", "Đâu có gì."},
                {"Đâu có sao.", "Đâu có sao."},
                {"Có ai biết kính để đâu.", "Có ai biết kính để đâu."},
                {"Có ai đi đâu.", "Có ai đi đâu."},
                {"Không có ai đến đâu.", "Không có ai đến đâu."},
                {"Bà có bị đau ở đâu không?", "Bà có bị đau ở đâu không?"},
                {"Bà bị đau ở đâu?", "Bà bị đau ở đâu?"},
                {"Không đau đâu mà uống đi.", "Không đau đâu mà uống đi."},
                {"Không sao đâu mà uống.", "Không sao đâu mà uống."},
                {"Không đau đâu mà sợ.", "Không đau đâu mà sợ."},
                {"Thuốc đâu rồi?", "Thuốc ở đâu rồi?"},
                {"Đến đâu có người đón.", "Đến đâu có người đón."},
                {"Bà đâu có đau không?", "Bà đâu có đau không?"},
        }) eq(SourceWords.vi(p[0]), p[1], "có ... đâu " + p[0]);
    }

    /** Vietnamese for the model, apart from main, which had grown to the size limit of a method again (magi.486) */
    private static void vietnameseForModel() {
        // Vietnamese: the text for the model
        String[][] vi = {
            {"Con trai bà sẽ đến vào thứ ba.", "Con trai bà sẽ đến vào thứ Ba."},
            {"Thứ tư tuần này ông đi khám.", "Thứ Tư tuần này ông đi khám."},
            {"Tôi được nghỉ thứ 5.", "Tôi được nghỉ thứ Năm."},
            // the third of something is no Tuesday
            {"Đây là lần thứ ba bà bị ngã.", "Đây là lần thứ ba bà bị ngã."},
            {"Mũi thứ ba tiêm hôm nay.", "Mũi thứ ba tiêm hôm nay."},
            {"Con thứ hai của bà", "Con thứ hai của bà"},
            {"Trong lần nỗ lực thứ 3 này, bà đã đứng được.", "Trong lần nỗ lực thứ 3 này, bà đã đứng được."},
            {"Thứ ba này tôi nghỉ.", "Thứ Ba này tôi nghỉ."},
            {"Thứ ba, chúng ta phải đi ngay.", "Thứ ba, chúng ta phải đi ngay."},
            {"Và thứ ba, tôi phải học.", "Và thứ ba, tôi phải học."},
            {"Mưa vào thứ ba và thứ tư, với gió mạnh.", "Mưa vào thứ Ba và thứ Tư, với gió mạnh."},
            // days told in a row, after a verb, in short; the second and the third of something stay (2026-12-24)
            {"Thứ hai, thứ tư, thứ sáu tập vật lý trị liệu.", "Thứ Hai, thứ Tư, thứ Sáu tập vật lý trị liệu."}, {"Bà tập vào thứ hai, thứ tư, thứ sáu.", "Bà tập vào thứ Hai, thứ Tư, thứ Sáu."},
            {"Bà lọc máu thứ ba, thứ năm, thứ bảy.", "Bà lọc máu thứ Ba, thứ Năm, thứ Bảy."}, {"Bà tập thứ hai thứ tư thứ sáu.", "Bà tập thứ Hai thứ Tư thứ Sáu."}, {"Tôi làm thứ ba với thứ năm.", "Tôi làm thứ Ba với thứ Năm."},
            {"Buổi đi dạo chuyển sang thứ ba.", "Buổi đi dạo chuyển sang thứ Ba."}, {"Đổi sang thứ tư được không?", "Đổi sang thứ Tư được không?"}, {"Dời lại thứ năm nhé.", "Dời lại thứ Năm nhé."},
            {"Không phải thứ ba mà là thứ tư.", "Không phải thứ Ba mà là thứ Tư."}, {"Con gái bà về thứ ba.", "Con gái bà về thứ Ba."}, {"Mình gặp nhau thứ tư nhé.", "Mình gặp nhau thứ Tư nhé."},
            {"Tôi bận thứ năm.", "Tôi bận thứ Năm."}, {"Mai là thứ tư phải không?", "Ngày mai là thứ Tư phải không?"}, {"Mai là y tá mới.", "Mai là y tá mới."},
            {"Mai có người đến sửa máy giặt.", "Ngày mai có người đến sửa máy giặt."}, {"9 giờ thứ ba họp nhé.", "9 giờ thứ Ba họp nhé."}, {"Hẹn khám thứ ba lúc 3 giờ.", "Hẹn khám thứ Ba lúc 3 giờ."},
            {"Thứ ba ngày 4 tháng 2 đi khám.", "Thứ Ba ngày 4 tháng 2 đi khám."}, {"Lần thứ ba, thứ tư đều đau.", "Lần thứ ba, thứ tư đều đau."}, {"Người thứ hai, thứ ba xếp hàng.", "Người thứ hai, thứ ba xếp hàng."},
            {"Thứ nhất, thứ hai, thứ ba.", "Thứ nhất, thứ hai, thứ ba."}, {"Chuyến đi thứ hai rất vui.", "Chuyến đi thứ hai rất vui."}, {"Cuộc họp thứ hai của tuần.", "Cuộc họp thứ hai của tuần."},
            {"Giai đoạn thứ hai và thứ ba của bệnh.", "Giai đoạn thứ hai và thứ ba của bệnh."}, {"Vị trí thứ hai, thứ tư và thứ năm.", "Vị trí thứ hai, thứ tư và thứ năm."}, {"Phòng bên phải thứ ba.", "Phòng bên phải thứ ba."},
            {"Đại học thứ hai của cháu.", "Đại học thứ hai của cháu."}, {"Em học thứ hai với thứ năm.", "Em học thứ Hai với thứ Năm."}, {"Sáng mốt lấy máu nhé.", "Sáng ngày mốt lấy máu nhé."},
            {"Chiều mốt con gái bà đến.", "Chiều ngày mốt con gái bà đến."}, {"Mốt có người đến thăm bà.", "Ngày mốt có người đến thăm bà."}, {"Mốt mới nhất năm nay.", "Mốt mới nhất năm nay."},
            {"Lấy thứ ba cho tôi.", "Lấy thứ ba cho tôi."}, {"Mua thứ hai rẻ hơn.", "Mua thứ hai rẻ hơn."}, {"Nếu thứ ba không có thì lấy thứ tư.", "Nếu thứ ba không có thì lấy thứ tư."}, {"Chỉ thứ ba cho tôi.", "Chỉ thứ ba cho tôi."},
            {"Con về thứ hai trong lớp.", "Con về thứ hai trong lớp."}, {"Chị là thứ ba trong nhà.", "Chị là thứ ba trong nhà."}, {"Bác đi đầu tiên, em đi thứ hai.", "Bác đi đầu tiên, em đi thứ hai."}, {"Câu hỏi thứ hai, thứ tư khó quá.", "Câu hỏi thứ hai, thứ tư khó quá."},
            {"Nhóm thứ hai và thứ tư ra sân.", "Nhóm thứ hai và thứ tư ra sân."}, {"Ba giờ thứ hai của ca.", "Ba giờ thứ hai của ca."}, {"Mai là đầu bếp.", "Mai là đầu bếp."}, {"Mai là chủ nhà.", "Mai là chủ nhà."},
            {"Mai là sinh viên.", "Mai là sinh viên."}, {"Mai là lễ tân.", "Ngày mai là lễ tân."}, {"Mai là cuối cùng.", "Ngày mai là cuối cùng."}, {"Tối mốt nhất.", "Tối mốt nhất."},
            {"Chiều mốt mới.", "Chiều mốt mới."}, {"Cô Mai và mốt mới.", "Cô Mai và mốt mới."}, {"Trừ thứ ba, ngày nào em cũng rảnh.", "Trừ thứ Ba, ngày nào em cũng rảnh."}, {"Chỉ thứ sáu mới có bác sĩ.", "Chỉ thứ Sáu mới có bác sĩ."},
            {"Phải thứ năm mới xong.", "Phải thứ Năm mới xong."}, {"Có phải thứ ba không?", "Có phải thứ Ba không?"}, {"Nếu thứ ba mưa thì ở nhà.", "Nếu thứ Ba mưa thì ở nhà."}, {"Mai là sinh nhật bà.", "Ngày mai là sinh nhật bà."},
            {"Nước tiểu không có máu.", "Trong nước tiểu không có máu."}, {"Nước tiểu của cụ không có máu.", "Trong nước tiểu của cụ không có máu."}, {"Nước tiểu có máu.", "Nước tiểu có máu."},
            {"Đi ngoài không có máu.", "Phân không có máu."}, {"Bà đi ngoài ra máu.", "Phân của bà có lẫn máu."}, {"Đi ngoài hai lần rồi.", "Đi ngoài hai lần rồi."},
            {"Phân không lẫn máu.", "Phân không có máu."}, {"Phân không có máu.", "Phân không có máu."}, {"Phân có lẫn máu.", "Phân có lẫn máu."},
            {"Mấy hôm kia trời lạnh.", "Mấy hôm trước trời lạnh."}, {"Hôm kia cụ ngã.", "Hôm kia cụ ngã."}, {"Phòng số năm kia có người gọi.", "Phòng số 5 kia có người gọi."}, {"Giường số năm kia trống.", "Giường số 5 kia trống."}, {"Tổng số năm kia là ba.", "Tổng số năm kia là ba."},
            {"Hôm kìa cụ ngã.", "3 ngày trước cụ ngã."}, {"Em chưa tắt ga.", "Em chưa tắt bếp ga."}, {"Tắt bếp ga chưa?", "Tắt bếp ga chưa?"}, {"Có mùi ga.", "Có mùi ga."},
            {"Năm thứ ba em ở Nhật.", "Đây là năm thứ ba em ở Nhật."}, {"Năm thứ ba em ở Nhật, em thi đỗ.", "Năm thứ ba em ở Nhật, em thi đỗ."},
            {"Mai là cuối tuần.", "Ngày mai là cuối tuần."}, {"Chiều mốt mới có kết quả.", "Chiều ngày mốt mới có kết quả."}, {"Chị trực thứ hai, thứ năm.", "Chị trực thứ Hai, thứ Năm."},
            {"Đi thứ hai rồi rẽ phải.", "Đi thứ hai rồi rẽ phải."}, {"Vì thứ hai đắt hơn nên tôi chọn thứ ba.", "Vì thứ hai đắt hơn nên tôi chọn thứ ba."}, {"Mà thứ hai tốt hơn.", "Mà thứ hai tốt hơn."}, {"Chỉ thứ ba là đúng.", "Chỉ thứ ba là đúng."}, {"Vì thứ ba rảnh hơn nên hẹn thứ ba.", "Vì thứ Ba rảnh hơn nên hẹn thứ Ba."},
            {"Bà về thứ bảy là đúng.", "Bà về thứ Bảy là đúng."}, {"Phải thứ sáu mới đúng.", "Phải thứ Sáu mới đúng."}, {"Mình đi thứ năm rồi xuống quê.", "Mình đi thứ Năm rồi xuống quê."}, {"Chắc thứ ba tốt hơn.", "Chắc thứ Ba tốt hơn."}, {"Nếu thứ ba tốt hơn thì hẹn thứ ba.", "Nếu thứ Ba tốt hơn thì hẹn thứ Ba."}, {"Đi thứ hai rồi lên tầng.", "Đi thứ hai rồi lên tầng."}, {"Nhưng thứ hai rẻ hơn.", "Nhưng thứ hai rẻ hơn."},
            {"Mốt này đẹp quá.", "Mốt này đẹp quá."}, {"Áo này hợp mốt.", "Áo này hợp mốt."}, {"Hẹn mốt nhé.", "Hẹn ngày mốt nhé."}, {"Mai với mốt tôi nghỉ.", "Ngày mai với ngày mốt tôi nghỉ."}, {"Em nghỉ mai với mốt.", "Em nghỉ ngày mai với ngày mốt."},
            {"Mai mốt bà khỏe.", "Mai mốt bà khỏe."}, {"Thứ hai, bà cần uống thuốc.", "Thứ hai, bà cần uống thuốc."}, {"Thứ hai là uống thuốc.", "Thứ hai là uống thuốc."},
            {"Tôi nghỉ thứ hai, thứ ba.", "Tôi nghỉ thứ Hai, thứ Ba."}, {"Chị thứ ba của tôi.", "Chị thứ ba của tôi."}, {"Nghỉ thứ bảy, chủ nhật.", "Nghỉ thứ Bảy, chủ nhật."}, {"Không phải thứ bảy, chủ nhật cơ.", "Không phải thứ bảy, chủ nhật cơ."},
            {"Vào vòng đấu thứ hai.", "Vào vòng đấu thứ hai."}, {"Ngón thứ ba, thứ năm bị tê.", "Ngón thứ ba, thứ năm bị tê."}, {"Giao hàng thứ ba, thứ năm.", "Giao hàng thứ Ba, thứ Năm."}, {"Chắc thứ tư mới có kết quả.", "Chắc thứ Tư mới có kết quả."}, {"8 giờ rưỡi thứ hai có họp.", "8 giờ rưỡi thứ Hai có họp."}, {"Hẹn gặp chị thứ tư.", "Hẹn gặp chị thứ Tư."},
            {"Tầng thứ 3, 5, 7 có thang máy.", "Tầng thứ ba, thứ năm, thứ bảy có thang máy."}, {"Mũi thứ hai và mũi thứ ba.", "Mũi thứ hai và mũi thứ ba."}, {"Anh ấy về thứ ba trong cuộc đua.", "Anh ấy về thứ ba trong cuộc đua."},
            {"Quẹo trái ở nút giao thứ ba.", "Rẽ trái ở nút giao thứ ba."}, {"Hiến pháp có quyền sửa đổi thứ 5.", "Hiến pháp có quyền sửa đổi thứ 5."}, {"Lần nhập viện thứ hai của bà.", "Lần nhập viện thứ hai của bà."},
            {"Trong ngày làm việc thứ ba.", "Trong ngày làm việc thứ ba."}, {"Địa chỉ thứ hai của tôi.", "Địa chỉ thứ hai của tôi."}, {"Chuyến về thứ hai lúc 9 giờ.", "Chuyến về thứ hai lúc 9 giờ."},
            {"Vụ nổ thứ hai lúc 9 giờ.", "Vụ nổ thứ hai lúc 9 giờ."}, {"Bà lọc máu thứ hai tư sáu.", "Bà lọc máu thứ Hai, thứ Tư, thứ Sáu."}, {"Lịch tập của bà là ba năm bảy.", "Lịch tập của bà là thứ Ba, thứ Năm, thứ Bảy."},
            {"Tôi đi làm thứ 2, 4, 6.", "Tôi đi làm thứ Hai, thứ Tư, thứ Sáu."}, {"Tắm thứ 3 5 7.", "Tắm thứ Ba, thứ Năm, thứ Bảy."}, {"Tắm thứ 3-5-7 hàng tuần.", "Tắm thứ Ba, thứ Năm, thứ Bảy hàng tuần."},
            {"Thứ hai, tư, sáu em nghỉ.", "Thứ Hai, thứ Tư, thứ Sáu em nghỉ."}, {"Lớp tiếng Nhật học hai tư sáu.", "Lớp tiếng Nhật học thứ Hai, thứ Tư, thứ Sáu."}, {"Ngày hai tư sáu tôi về.", "Ngày hai tư sáu tôi về."},
            {"Bà ở đây ba năm bảy tháng rồi.", "Bà ở đây ba năm bảy tháng rồi."}, {"Tôi làm ba năm bảy tháng.", "Tôi làm ba năm bảy tháng."}, {"Tháng thứ ba năm bảy lăm.", "Tháng thứ ba năm bảy lăm."},
            {"Thứ ba năm sau.", "Thứ Ba năm sau."}, {"Thứ hai và thứ tư và thứ sáu.", "Thứ Hai và thứ Tư và thứ Sáu."}, {"Các ngày hai, tư, sáu có tắm.", "Các ngày thứ Hai, thứ Tư, thứ Sáu có tắm."},
            {"Lương và thưởng không cân xứng.", "Lương và thưởng không cân xứng."},
            {"Nước này có tám mươi triệu người.", "Nước này có tám mươi triệu người."},
            {"Ngân sách là một ngàn tỷ đồng.", "Ngân sách là một ngàn tỷ đồng."},
            {"Hôm nay bà đi được hai nghìn không trăm năm mươi bước.", "Hôm nay bà đi được 2050 bước."},
            {"Tôi sang Nhật năm hai nghìn không trăm hai mươi tư.", "Tôi sang Nhật năm 2024."},
            {"2 giờ kém 10", "1 giờ 50"},
            {"1 giờ kém 5 phút", "12 giờ 55"},
            {"Bà nặng 48 ký.", "Bà nặng 48 kg."},
            {"Ông sụt hai cân rưỡi.", "Ông sụt 2,5 kg."},
            {"Ông uống ba viên rưỡi rồi.", "Ông uống 3,5 viên thuốc rồi."}, {"Mỗi lần uống viên rưỡi, ngày hai lần.", "Mỗi lần uống 1,5 viên thuốc, mỗi ngày hai lần."},
            {"Bà uống một viên rưỡi thuốc ngủ.", "Bà uống 1,5 viên thuốc ngủ."}, {"Cho cháu một viên rưỡi kẹo.", "Cho cháu một viên rưỡi kẹo."}, {"Bác ăn một bát rưỡi cơm.", "Bác ăn một bát rưỡi cơm."},
            {"Bà lên cân.", "Bà lên cân."},
            {"Chờ nửa tiếng nhé.", "Chờ 30 phút nhé."},
            {"Bà sốt ba mươi tám độ hai.", "Bà sốt 38,2 độ."},
            {"Huyết áp một trăm bốn mươi trên chín mươi.", "Huyết áp là 140/90 mmHg."},
            {"Bà năm nay sáu tám tuổi.", "Bà năm nay 68 tuổi."},
            {"Bà chín mươi tám tuổi.", "Bà 98 tuổi."},
            {"Mùng ba tháng tư", "Ngày 3 tháng 4"},
            // how often: once in two days was read as twice a day, the "a day" was lost
            {"Uống ngày hai lần.", "Uống mỗi ngày hai lần."},
            {"Ngày uống 3 lần, sau bữa ăn.", "Mỗi ngày uống 3 lần, sau bữa ăn."},
            {"Đo huyết áp cho bác ngày 2 lần.", "Hãy đo huyết áp cho bác mỗi ngày 2 lần."},
            {"Uống mỗi ngày 2 lần, một ngày 2 viên.", "Uống mỗi ngày 2 lần, một ngày 2 viên."},
            {"Hai ngày ba lần.", "Hai ngày ba lần."},
            {"Ngày 3 tháng 4 lần đầu tôi gặp ông.", "Ngày 3 tháng 4 lần đầu tôi gặp ông."},
            {"Thuốc này 2 ngày uống một lần.", "Thuốc này cứ 2 ngày uống một lần."},
            {"Miếng dán thay ba ngày một lần.", "Miếng dán thay cứ ba ngày một lần."},
            {"Cứ 3 ngày thay băng một lần.", "Cứ 3 ngày thay băng một lần."},
            {"Mười hai tiếng đo một lần.", "Cứ 12 tiếng đo một lần."},
            {"3 ngày nay bà chỉ ăn một lần.", "3 ngày nay bà chỉ ăn một lần."},
            {"Trong 2 ngày bà ngã một lần.", "Trong 2 ngày bà ngã một lần."},
            {"Bà sốt 2 ngày uống thuốc một lần.", "Bà sốt 2 ngày uống thuốc một lần."},
            {"Hôm nay là ngày uống 2 viên.", "Hôm nay là ngày uống 2 viên."},
            {"2 ngày nữa gọi tôi một lần nữa.", "2 ngày nữa gọi tôi một lần nữa."},
            {"Uống liên tục trong năm ngày.", "Uống liên tục trong 5 ngày."},
            {"Bà ho bốn năm lần.", "Bà ho 4-5 lần."},
            {"Mỗi năm ngày sinh của bà đều có tiệc.", "Mỗi năm ngày sinh của bà đều có tiệc."},
            {"Ba tôi năm nay khỏe.", "Bố tôi năm nay khỏe."},
            {"Mỗi lần uống ba viên, ngày uống hai lần.", "Mỗi lần uống 3 viên, mỗi ngày uống hai lần."},
            {"Tôi đã uống ba viên.", "Tôi đã uống ba viên."},
            {"Tôi uống thuốc được hai tiếng rồi.", "Tôi uống thuốc cách đây hai tiếng."},
            {"Ông tiêm được 30 phút rồi.", "Ông tiêm cách đây 30 phút."},
            {"Bà ngủ được 2 tiếng rồi.", "Bà ngủ được 2 tiếng rồi."},
            {"Bác ăn trưa được 30 phút rồi.", "Bác ăn trưa được 30 phút rồi."},
            // tomorrow alone was read as May or "mother", last night as the night before last
            {"Mai tôi nghỉ.", "Ngày mai tôi nghỉ."},
            // not yet: khoan ... đã is read as "please do"
            {"Bác khoan ngủ đã nhé.", "Bác đừng ngủ lúc này nhé."},
            {"Khoan nuốt đã nhé.", "Đừng nuốt lúc này nhé."},
            {"Khoan hãy uống thuốc nhé.", "Đừng uống thuốc lúc này nhé."},
            {"Bác khoan đứng dậy đã, đợi cháu một chút.", "Bác đừng đứng dậy lúc này, hãy đợi tôi một chút."},
            {"Khoan tháo khẩu trang, đợi tôi một chút.", "Đừng tháo khẩu trang lúc này, đợi tôi một chút."},
            {"Khoan đứng dậy để tôi đỡ.", "Đừng đứng dậy lúc này để tôi đỡ."},
            {"Khoan đã, bác đừng đứng dậy.", "Khoan đã, bác đừng đứng dậy."},
            {"Nha sĩ khoan răng cho tôi.", "Nha sĩ khoan răng cho tôi."},
            {"Anh khoan vào tường đi.", "Anh khoan vào tường đi."},
            {"Máy khoan đi đâu rồi?", "Máy khoan đi đâu rồi?"},
            {"Tắm xong thấy khoan khoái.", "Tắm xong thấy khoan khoái."},
            {"Hẹn mai gặp lại.", "Hẹn ngày mai gặp lại."},
            {"Tối mai con đến.", "Tối ngày mai con đến."},
            {"Mai đi khám nhé.", "Ngày mai đi khám nhé."},
            {"Mai có lịch khám.", "Ngày mai có lịch khám."},
            {"Mai 8 giờ tôi đến.", "Ngày mai 8 giờ tôi đến."},
            {"Để mai tính nhé.", "Để ngày mai tính nhé."},
            {"Bác mai đi khám nhé.", "Bác ngày mai đi khám nhé."},
            {"Mai đi làm rồi.", "Mai đi làm rồi."},
            {"Có 400 loại phô mai sẽ được bày.", "Có 400 loại phô mai sẽ được bày."},
            {"Phô mai em mua ngon.", "Phô mai em mua ngon."},
            {"Hẹn gặp bác mai nhé.", "Hẹn gặp bác ngày mai nhé."},
            {"Trưa mai ăn gì?", "Trưa ngày mai ăn gì?"},
            {"Đêm mai tôi trực.", "Đêm ngày mai tôi trực."},
            {"Nay tôi mệt quá.", "Hôm nay tôi mệt quá."},
            {"Tối nay tôi trực.", "Tối nay tôi trực."},
            {"Mốt tôi về quê.", "Ngày mốt tôi về quê."},
            {"Mốt mới có thuốc.", "Ngày mốt mới có thuốc."},
            {"Mốt mới năm nay.", "Mốt mới năm nay."},
            {"Mai có nhà không?", "Mai có nhà không?"},
            {"Lấy giúp em cái khăn với ạ.", "Hãy lấy cái khăn ạ."}, {"Lấy giúp chị cái khăn.", "Hãy lấy cái khăn."},
            {"chị ơi lấy giúp em cái khăn với ạ", "chị ơi hãy lấy cái khăn ạ"},
            {"Chị thay giúp em ga giường nhé.", "Chị hãy thay ga trải giường nhé."},
            {"Mở cửa sổ hộ cái.", "Hãy mở cửa sổ."},
            {"Há miệng ra đi.", "Hãy há miệng ra đi."},
            {"Thở sâu giúp tôi.", "Hãy thở sâu."},
            {"Mặt bà tái mét, gọi y tá đi!", "Mặt bà tái mét, hãy gọi y tá đi!"},
            {"Mọi người dọn phòng giúp em nhé.", "Mọi người hãy dọn phòng nhé."},
            {"Kiểm tra lại giúp em xem có sốt không.", "Hãy kiểm tra lại xem có sốt không."},
            {"Cứu tôi với!", "Hãy cứu tôi!"},
            {"Mặc đồ bảo hộ đi.", "Hãy mặc đồ bảo hộ đi."},
            {"Lấy hộ chiếu đi.", "Hãy lấy hộ chiếu đi."},
            {"Tắm giúp con tôi.", "Hãy tắm giúp con tôi."},
            {"Nhờ anh lấy giùm em cái khăn.", "Anh hãy lấy cái khăn."},
            {"Em nhờ chị gọi y tá ạ.", "Chị hãy gọi y tá ạ."},
            {"Phiền bác đóng cửa giúp tôi.", "Bác hãy đóng cửa."},
            {"Con gái mua giùm tôi rồi.", "Con gái mua giúp tôi rồi."},
            {"Để em lấy giúp bà cái khăn.", "Em sẽ lấy cái khăn cho bà."},
            {"Để con đo nhiệt độ cho bác nhé.", "Em sẽ đo nhiệt độ cho bác nhé."},
            {"Bà để em gọi y tá cho.", "Em sẽ gọi y tá cho bà."},
            {"Trà đổ rồi, để tôi lấy khăn lau ngay nhé.", "Trà đổ rồi, tôi sẽ lấy khăn lau ngay nhé."},
            {"Để em kê gối cho bà dễ ngủ nhé.", "Em sẽ kê gối cho bà dễ ngủ nhé."},
            {"Để em bé ngủ.", "Hãy để em bé ngủ."},
            {"Để tôi yên.", "Để tôi yên."},
            {"Để tôi nghĩ đã.", "Để tôi nghĩ đã."},
            {"Hãy tắt đèn, để tôi ngủ.", "Hãy tắt đèn, để tôi ngủ."},
            {"Cho tôi về nhà.", "Tôi về nhà được không ạ?"},
            {"Cho em về sớm hôm nay nhé.", "Hôm nay tôi về sớm được không ạ?"}, {"Cho em nghỉ tuần sau ạ.", "Tuần sau tôi nghỉ được không ạ?"},
            {"Cho tôi nghỉ một chút, tôi mệt quá.", "Tôi nghỉ một chút được không ạ? tôi mệt quá."},
            {"Chị ơi cho em nghỉ ngày mai được không ạ?", "Chị ơi ngày mai tôi nghỉ được không ạ?"},
            {"Bác cho con đo huyết áp nhé.", "Tôi đo huyết áp được không ạ?"},
            {"Em đo huyết áp cho bà được không ạ?", "Tôi đo huyết áp được không ạ?"},
            {"Con xin phép thay tã cho bác nhé.", "Tôi thay tã được không ạ?"},
            {"Để tôi nằm xuống.", "Tôi nằm xuống được không ạ?"},
            {"Em xin phép về trước ạ.", "Em xin phép về trước ạ."},
            {"Con ăn được không ạ?", "Con ăn được không ạ?"},
            {"Bà cho cháu ăn cơm nhé.", "Bà cho cháu ăn cơm nhé."},
            {"Cho con uống thuốc sau bữa ăn.", "Cho con uống thuốc sau bữa ăn."},
            {"Cho em bé tắm nhé.", "Cho em bé tắm nhé."},
            {"Cho tôi xin ly nước.", "Cho tôi xin ly nước."},
            {"Cho tôi biết khi nào bà dậy.", "Cho tôi biết khi nào bà dậy."},
            {"Chị lấy giúp bà cái khăn.", "Chị lấy giúp bà cái khăn."},
            {"Bà gấp quần áo giúp em.", "Bà gấp quần áo giúp em."},
            {"Uống thuốc rồi.", "Uống thuốc rồi."},
            {"Uống thuốc rồi đi.", "Uống thuốc rồi đi."},
            {"Cho tôi đi với.", "Cho tôi đi với."},
            {"Tôi muốn đi.", "Tôi muốn đi."},
            {"Anh tắt đèn được không?", "Anh tắt đèn được không?"},
            {"Dậy đi.", "Dậy đi."},
            {"Làm ơn giúp.", "Làm ơn giúp."},
            {"Đặt gối giúp giảm đau.", "Đặt gối giúp giảm đau."},
            {"Người giúp việc đến rồi.", "Người giúp việc đến rồi."},
            {"Dọn phòng giúp em rồi.", "Dọn phòng giúp em rồi."},
            {"Mai nội soi dạ dày nhé.", "Ngày mai nội soi dạ dày nhé."},
            {"Mai ăn cơm chưa?", "Mai ăn cơm chưa?"},
            {"Em Mai đi làm chưa?", "Em Mai đi làm chưa?"},
            {"Chị Mai đến rồi.", "Chị Mai đến rồi."},
            {"Mai là y tá.", "Mai là y tá."},
            {"Mai mốt tôi về nước.", "Mai mốt tôi về nước."},
            {"Sáng mai bác khám bệnh.", "Sáng mai bác khám bệnh."},
            {"Tối qua bà không ngủ được.", "Tối hôm qua bà không ngủ được."},
            {"Trưa qua ông ăn cháo.", "Trưa hôm qua ông ăn cháo."},
            {"Tối qua nhà tôi ăn cơm nhé.", "Tối qua nhà tôi ăn cơm nhé."},
            // //magi.432 desk-check cases
            {"Năm hai tuổi tôi bị ốm.", "Năm hai tuổi tôi bị ốm."},
            {"Con thứ hai và thứ ba đều đi học.", "Con thứ hai và thứ ba đều đi học."},
            {"Thứ hai là phải uống thuốc.", "Thứ hai là phải uống thuốc."},
            {"hai giờ kém một khắc", "hai giờ kém một khắc"},
            {"hai giờ kém một chút", "hai giờ kém một chút"},
            {"Có hai ký túc xá.", "Có hai ký túc xá."},
            {"Có ba ký sinh trùng.", "Có ba ký sinh trùng."},
            {"Sốt 39 độ hai đêm liền.", "Sốt 39 độ, đã hai đêm liền."},
            {"Bé hai ngày ba tháng tuổi.", "Bé hai ngày ba tháng tuổi."},
            {"", ""},
        };
        for (String[] p : vi) eq(ViNormalizer.forViJa(p[0]), p[1], "vi " + p[0]);
    }

    /** insulin is injected (सुई लगाउनु), not given by mouth (खुराउनु) */
    private static void insulin() {
        for (String[] c : new String[][]{
                {"インスリンを4単位打ってください。", "打って=सुई लगाउनुहोस्"}, {"食事の前にインスリンを6単位打ってください。", "打って=सुई लगाउनुहोस्"},
                {"インスリンは食前に4単位打ってください。", "打って=सुई लगाउनुहोस्"}, {"お腹にインスリンを打ってください。", "打って=सुई लगाउनुहोस्"},
                {"インスリンは打たないでください。", "打たないで=सुई नलगाउनुहोस्"}, {"インスリンを打たないで、看護師を呼んでください。", "打たないで=सुई नलगाईकन"},
                {"インスリンを打ち忘れました。", "打ち忘れ=सुई लगाउन बिर्सेँ"}, {"インスリンを打ち忘れないでください。", "打ち忘れ=सुई लगाउन बिर्सनु"},
                {"インスリンはもう打ちましたか？", "打=सुई लगाउनु"}, {"インスリンを4単位打ちました。", "打=सुई लगाएँ"}, {"看護師がインスリンを打ちました。", "打=सुई लगाउनु"},
                {"インスリンはまだ打っていません。", "打=सुई लगाउनु"}, {"インスリンを打つ時間です。", "打=सुई लगाउनु"}, {"インシュリンを打ってから食べます。", "打=सुई लगाएर"},
                {"インスリンの後、転んで頭を打ちました。", "打ち=ठोक्कियो"}, {"インスリンの打ち合わせをします。", ""}, {"インスリンを冷蔵庫に入れてください。", ""},
                {"水を200ml飲ませてください。", "飲ませて=पिउन दिनुहोस्"}, {"田中さんにお茶を飲ませてください。", "飲ませて=पिउन दिनुहोस्"},
                {"私に水を飲ませてください。", ""}, {"水を飲ませてください。", ""}, {"吸い飲みで水を飲ませてください。", "吸い飲み=टुटी भएको कप"}, {"血圧は130/80mmHgです。", "mmHg=mmHg"},
                {"注射を打ってください。", ""}, {"ワクチンを打ちましたか？", ""}, {"インスリンは終わりました。釘を打ってください。", "釘=काँटी"}})
            eq(hints("ja", "ne", c[0]), c[1], "insulin " + c[0]);
        eq(hints("ja", "vi", "インスリンを4単位打ってください。"), "インスリン=insulin", "Vietnamese is right as it is");
        eq(hints("ja", "vi", "インスリンは食事の前に打ってください。"), "打って=tiêm インスリン=insulin", "read as drink it");
        eq(hints("ja", "vi", "インスリンは打ち合わせで話します。").contains("tiêm") + "", "false", "a meeting");
        eq(hints("ja", "ne", "血を吐いています。"), "血を吐いて=रगत बान्ता", "read as tie");
        eq(hints("vi", "ja", "Người được chăm sóc bị ngã trên cầu thang.").contains("=利用者さん") + "", "true", "read as the carer");
        // names with जी in one word; Vietnamese names in Nepali letters are read, never written (2027-01-01)
        eq(hints("ne", "ja", "मायाजीले फोन गर्नुभयो।").contains("मायाजी=マヤさん") + "", "true", "name with ji");
        eq(hints("ne", "ja", "श्रेष्ठज्यूलाई भन्नुहोस्।").contains("श्रेष्ठज्यू=シュレスタさん") + "", "true", "name with ji");
        eq(hints("ne", "ja", "लिन्हजीको ड्युटी कहिले हो?").contains("लिन्हजी=リンさん") + "", "true", "name with ji");
        eq(hints("ne", "ja", "सुशीलाजी आउनुभयो।").contains("सुशीलाजी=スシラさん") + "", "true", "name with ji");
        eq(hints("ne", "ja", "थकाली खाना खाएँ।").contains("タカリ") + "", "false", "no name");
        eq(hints("ne", "ja", "बाहिर लान सक्नुहुन्छ।").contains("ラン") + "", "false", "no name");
        eq(hints("ne", "ja", "एलर्जीले गर्दा खानुभएन।").contains("さん") + "", "false", "no name");
        eq(hints("ja", "ne", "ミンさんの荷物はどこですか。").contains("मिन्ह") + "", "false", "no name");
        eq(hints("ne", "ja", "इन्सुलिन खाना खानुअघि लगाउनुहोस्।").contains("लगाउनुहोस्=注射してください") + "", "true", "read as rub in");
        eq(hints("ne", "ja", "लडेको मान्छेलाई नउठाउनुहोस्।").contains("लडेको=転んだ") + "", "true", "read as fighting");
        eq(hints("ne", "ja", "साथीसँग लडेको मान्छे।").contains("転んだ") + "", "false", "a fight");
        eq(hints("ne", "ja", "मलम लगाउनुहोस्।").contains("注射") + "", "false", "an ointment");
        for (String[] c : new String[][]{
                {"インスリンを4単位打ってください。", "इन्सुलिन ४ एकाइ खुराउनुहोस्।", "true"}, {"インスリンを4単位打ってください。", "इन्सुलिन ४ एकाइ सुई लगाउनुहोस्।", "false"},
                {"食事の前にインスリンを6単位打ってください。", "खाना खानुअघि ६ एकाइ इन्सुलिन खुराउनुहोस्।", "true"}, {"食事の前にインスリンを6単位打ってください。", "खाना खानुअघि ६ एकाइ इन्सुलिन सुई लगाउनुहोस्।", "false"},
                {"インスリンはまだ打っていません。", "इन्सुलिन अझै खाएको छैन।", "true"}, {"インスリンの量を確認してください。", "इन्सुलिनको खुराक जाँच गर्नुहोस्।", "false"},
                {"インスリンを4単位打ってください。", "४ एकाइ इन्सुलिन सेवन गर्नुहोस्।", "true"}, {"食事の前にインスリンを6単位打ってください。", "खाना खानुअघि ६ एकाइ इन्सुलिन सेवन गर्नुहोस्।", "true"},
                {"食事の前にインスリンを6単位打ってください。", "खाना खानुअघि इन्सुलिन ६ एकाइ खानुहोस्।", "true"}, {"インスリンを打った後、食べてください。", "इन्सुलिन लगाएपछि खाना खानुहोस्।", "false"},
                {"インスリンを打って、薬を飲んでください。", "इन्सुलिन लगाउनुहोस् र औषधि सेवन गर्नुहोस्।", "false"},
                {"お粥を食べさせてください。", "जाउलो खुवाउनुहोस्।", "false"}})
            eq(String.valueOf(nie.translator.rtranslator.jane.ir.Traps.careWordSwapped(c[0], c[1])), c[2], "insulin by mouth " + c[1]);
    }

    /** 1日1錠 only when the source speaks of a day */
    private static void addedDay() {
        String one = "0.5 mgの錠剤を1日1錠投与してください。", plain = "0.5 mgの錠剤を1錠投与してください。";
        for (String[] c : new String[][]{
                {"०.५ mg को चक्की एउटा दिनुहोस्।", one, plain}, {"०.५ mg को चक्की एउटा दिनमा दिनुहोस्।", one, one},
                {"दिनको २ पटक दिनुहोस्।", "1日2回あげてください。", "1日2回あげてください。"}, {"सधैं एउटा चक्की खानुहोस्।", "毎日1錠飲んでください。", "毎日1錠飲んでください。"},
                {"बिहान र बेलुका एउटा चक्की दिनुहोस्।", "1日2回、1錠ずつあげてください。", "1日2回、1錠ずつあげてください。"}, {"एउटा चक्की खानुहोस्।", "１日に１錠飲んでください。", "１錠飲んでください。"},
                {"२१ तारिख एउटा चक्की खानुहोस्।", "21日1錠飲んでください。", "21日1錠飲んでください。"}, {"१ तारिख", "1日です。", "1日です。"},
                {"Uống 1 viên.", "1日1錠飲んでください。", "1錠飲んでください。"}, {"Uống 1 viên mỗi ngày.", "1日1錠飲んでください。", "1日1錠飲んでください。"}, {"Tối uống 1 viên.", "毎日1錠飲んでください。", "毎日1錠飲んでください。"}})
            eq(JaNeTranslator.finishJa(c[1], c[0]), JaNeTranslator.finishJa(c[2]), "added day " + c[0]);
    }

    /** what was left of Issue 189, and 22 reports and orders read against their translation (public model, 2026-12-29) */
    private static void readBack1229() {
        for (String[] p : new String[][]{
                {"5日間便が出ていません。", "利用者さんは5日間、排便がありません。"},
                {"田中さんは5日間便が出ていません。", "田中さんは5日間、排便がありません。"},
                {"うんちが3日出ていません。", "利用者さんは3日間、排便がありません。"},
                {"うんちがまだ出ていません。", "利用者さんはうんちがまだ出ていません。"},
                {"航空便が3日出ていません。", "航空便が3日間出ていません。"},
                {"5日間便が出ていませんか？"},
                {"最近、飲み込みが悪いです。", "利用者さんは最近、飲み込みが悪いです。"},
                {"飲み込みが悪くなりました。", "利用者さんは飲み込みにくくなりました。"}, {"田中さんは飲み込みが悪くなりました。", "田中さんは飲み込みにくくなりました。"},
                {"田中さんは飲み込みが悪いです。"},
                {"夜中に一度も起きませんでした。", "利用者さんは夜中に一度も目を覚ましませんでした。"},
                {"私は夜中に一度も起きませんでした。"},
                {"居室に戻られます。", "利用者さんが自分の部屋に戻ります。"},
                {"居室に戻られますか？"},
                {"食べ物がのどに詰まりました。", "利用者さんののどに食べ物が詰まりました。"},
                {"食べ物がのどに詰まりましたか？"},
                {"車いすから落ちそうになりました。", "利用者さんが車いすから落ちそうになりました。"},
                {"私は車いすから落ちそうになりました。"},
                {"頭を打ったかもしれません。", "利用者さんが頭を打った可能性があります。"},
                {"低血糖かもしれません。ジュースを飲ませてください。", "利用者さんは低血糖かもしれません。利用者さんにジュースを飲ませてください。"},
                {"アレルギーがあるので、この薬は飲ませないでください。", "利用者さんはアレルギーがあるので、この薬は飲ませないでください。"},
                {"私はアレルギーがあるので、この薬は飲ませないでください。"},
                {"階段で転びました。", "利用者さんが階段で転びました。"},
                {"今朝、血を吐きました。", "利用者さんは今朝、血を吐きました。"}, {"血を吐いたので、救急車を呼んでください。", "利用者さんは血を吐いたので、救急車を呼んでください。"}, {"私は血を吐きました。"},
                {"水を200ml飲ませてください。", "利用者さんに200mlの水を飲ませてください。"}, {"田中さんに水を200ml飲ませてください。", "田中さんに200mlの水を飲ませてください。"},
                {"階段の下で倒れていて、頭から血が出ています。", "利用者さんが階段の下で倒れていて、頭から血が出ています。"},
                {"転んだところは誰も見ていません。", "利用者さんが転んだのを誰も見ていません。"},
                {"明日の朝から禁食です。", "利用者さんは明日の朝から禁食です。"},
                {"私は明日の朝から禁食です。"},
                {"卵のアレルギーがあるので、出さないでください。", "利用者さんは卵のアレルギーがあるので、あげないでください。"},
                {"膝が曲がらないように支えてください。", "利用者さんの膝が曲がらないように支えてください。"},
                {"おつけものを食べました。", "漬物を食べました。"},
        }) eq(JaNumberPhrases.forNepali(p[0]), p[p.length - 1], "read back " + p[0]);
        for (String[] p : new String[][]{{"トイレに行ってもいいです", "トイレに行ってもいいです。"}, {"飲ませないで", "飲ませないで。"}, {"先生が来ますから、"}, {"血圧 138/84"}, {"食堂"}, {"行きますか"}, {"はい。"}})
            eq(JaNumberPhrases.closed(p[0]), p[p.length - 1], "full stop " + p[0]);
        for (String[] p : new String[][]{{"Phòng một không năm có hai người.", "Phòng 105 có hai người."}, {"Phòng hai không có ai.", "Phòng hai không có ai."}, {"Phòng hai một không có ai.", "Phòng hai một không có ai."}})
            eq(ViNormalizer.forViJa(p[0]), p[1], "room " + p[0]);
        for (String[] p : new String[][]{
                {"ब्रेक नलगाइकन नजानुहोस्।", "ब्रेक लगाएर मात्र जानुहोस्।"},
                {"रेलिङ नसमातिकन नहिँड्नुहोस्।", "रेलिङ समातेर मात्र हिँड्नुहोस्।"},
                {"ब्रेक नलगाइकन उठाएँ।", "ब्रेक नलगाई उठाएँ।"},
                {"पानी पियाएँ।", "पानी पिलाएँ।"},
                {"पानी पियाउनुहोस्।", "पानी पिलाउनुहोस्।"},
                {"पानी पिउनुहोस्।"},
                {"पानी बाक्लो नबनाई दिएँ।", "बाक्लो नबनाई पानी पिलाएँ।"},
                {"पानी दिएँ।"},
                {"हात नधोई खाना दिएँ।", "हात नधोई खाना खुवाएँ।"},
                {"नसोधी औषधि दिएँ।", "सोध्दै नसोधी औषधि दिएँ।"},
                {"नर्सलाई नसोधी औषधि दिएँ।"},
                {"ब्रेक नलगाई ह्वीलचेयरबाट उठाएँ।", "ब्रेक नलगाई उहाँलाई ह्वीलचेयरबाट उठाएँ।"},
                {"उहाँलाई ह्वीलचेयरबाट उठाएँ।"},
                {"बेडबाट उठेँ।"},
        }) eq(SourceWords.neInput(p[0]), p[p.length - 1], "read back " + p[0]);
    }

    /** 2026-12-30: "need not", soft requests and "without" that came out as something else on the phone's model or on the larger one (210 made-up sentences, both read) */
    private static void needNotAndSoftRequests() {
        for (String[] p : new String[][]{
                // khỏi cần, khỏi phải: need not, whatever the verb. Just got well and has to rest, out of, "so as not to have to" stay
                {"Bác khỏi cần dậy.", "Bác không cần dậy."}, {"Bác khỏi phải dậy đâu ạ.", "Bác không cần dậy đâu ạ."}, {"Bác khỏi dậy.", "Bác không cần dậy."},
                {"Vết thương lành rồi nên khỏi cần thay băng.", "Vết thương lành rồi nên không cần thay băng."}, {"Khỏi cần đo huyết áp nữa.", "Không cần đo huyết áp nữa."},
                {"Ông mới khỏi cần nghỉ thêm.", "Ông mới khỏi cần nghỉ thêm."}, {"Bác chưa khỏi cần uống thuốc tiếp.", "Bác chưa khỏi cần uống thuốc tiếp."},
                {"Bà ra khỏi phòng rồi.", "Bà ra khỏi phòng rồi."}, {"Đi sớm để khỏi phải chờ.", "Đi sớm để khỏi phải chờ."},
                // nào after a request is no "which"
                {"Bà nằm xuống nào.", "Bà hãy nằm xuống nhé."}, {"Bác ngồi dậy nào", "Bác hãy ngồi dậy nhé"}, {"Ông há miệng ra nào.", "Ông hãy há miệng ra nhé."},
                {"Bác ăn thêm miếng nữa nào.", "Bác hãy ăn thêm miếng nữa nhé."}, {"Ông đưa tay đây cho cháu nào.", "Ông hãy đưa tay ra đây nhé."}, {"Bà đưa chân đây nào.", "Bà hãy đưa chân ra đây nhé."},
                {"Bà đưa chân phải ra đây.", "Bà hãy đưa chân phải ra đây nhé."}, {"Bác đưa thuốc đây.", "Bác đưa thuốc đây."}, {"Ông đưa tay nào?", "Ông đưa tay nào?"},
                {"Bác muốn mặc áo nào?", "Bác muốn mặc áo nào?"}, {"Ông muốn đưa tay nào?", "Ông muốn đưa tay nào?"}, {"Bà ngồi ghế nào?", "Bà ngồi ghế nào?"}, {"Để thuốc ở đây cho cháu nào?", "Để thuốc ở đây cho cháu nào?"},
                {"Bà nằm xuống lúc nào?", "Bà nằm xuống lúc nào?"}, {"Bác đã đi lên tầng nào?", "Bác đã đi lên tầng nào?"},
                // dìa, vìa: to go home; dìa đường is the edge of the road
                {"Đừng có dìa sớm.", "Đừng có về sớm."}, {"Con gái bà vìa quê rồi.", "Con gái bà về quê rồi."}, {"Xe đậu ở dìa đường.", "Xe đậu ở dìa đường."},
                // may mà: luckily, not the month; may áo is to sew
                {"May mà bà không sao.", "Thật may là bà không sao."}, {"Bà ngã nhưng may mà không sao.", "Bà ngã nhưng thật may là không sao."}, {"May quá!", "Thật may quá!"},
                {"Đưa bà cốc nước.", "Hãy đưa cho bà cốc nước."}, {"Đưa bà đi tắm.", "Đưa bà đi tắm."},
                {"Bà đi bộ được một cây rưỡi.", "Bà đi bộ được một cây số rưỡi."}, {"Bà đi mua một cây kem.", "Bà đi mua một cây kem."}, {"Cho bà uống hai viên thuốc huyết áp.", "Sẽ cho bà uống hai viên thuốc huyết áp."}, {"Cho bà uống hai viên rồi.", "Cho bà uống hai viên rồi."},
                {"Bà ấy may áo cho cháu.", "Bà ấy may áo cho cháu."}, {"Cũng may là ông không sao.", "Cũng may là ông không sao."},
                // luôn after what is done: right away; before the verb it is "always", after không, hết, quên it adds weight
                {"Bác uống thuốc luôn nhé.", "Bác uống thuốc ngay nhé."}, {"Con đo huyết áp luôn ạ.", "Con sẽ đo huyết áp ngay ạ."}, {"Bác sĩ nói phải đi bệnh viện luôn.", "Bác sĩ nói phải đi bệnh viện ngay."},
                {"Ông không ăn mà uống thuốc luôn.", "Ông chưa ăn mà đã uống thuốc ngay."}, {"Ăn cơm xong uống thuốc luôn nhé.", "Ăn cơm xong uống thuốc ngay nhé."}, {"Ông luôn quên uống thuốc.", "Ông luôn quên uống thuốc."}, {"Bà không ăn gì luôn.", "Bà không ăn gì luôn."},
                {"Con quên luôn ạ.", "Con quên luôn ạ."}, {"Bà ăn hết cháo luôn nhé.", "Bà ăn hết cháo luôn nhé."}, {"Bà tắm luôn không ạ?", "Bà tắm luôn không ạ?"}, {"Bà ở đây với cháu luôn nhé.", "Bà ở đây với cháu luôn nhé."},
                // mới được: not before that. What has happened, and a question, stay
                {"Bác sĩ khám xong mới được về.", "Phải bác sĩ khám xong rồi mới được về."}, {"Có người đi cùng mới được ra ngoài.", "Phải có người đi cùng thì mới được ra ngoài."},
                {"Bà tắm xong mới được đi ngủ.", "Bà phải tắm xong rồi mới được đi ngủ."}, {"Hết sốt mới được tắm.", "Phải hết sốt thì mới được tắm."}, {"Người nhà đến mới được về.", "Phải đợi người nhà đến rồi mới được về."},
                {"Hai tiếng sau mới được ăn.", "Phải đợi hai giờ đồng hồ mới được ăn."}, {"Sau ba ngày mới được tắm.", "Phải đợi ba ngày mới được tắm."}, {"Phải đợi hai tiếng mới được ăn.", "Phải đợi hai giờ đồng hồ mới được ăn."},
                {"Hôm qua bác sĩ khám xong mới được về.", "Hôm qua bác sĩ khám xong mới được về."}, {"Bác sĩ khám xong mới được về rồi.", "Bác sĩ khám xong mới được về rồi."}, {"Hồi trước, hai tuần sau mới được xuất viện.", "Hồi trước, hai tuần sau mới được xuất viện."}, {"Tuần trước mổ xong mới được ăn.", "Tuần trước mổ xong mới được ăn."},
                {"Bác sĩ cho phép mới được xuống giường.", "Phải đợi bác sĩ cho phép rồi mới được xuống giường."}, {"Gia đình bà đồng ý mới được mổ.", "Phải đợi gia đình bà đồng ý rồi mới được mổ."}, {"Có kết quả mới được về.", "Phải có kết quả thì mới được về."},
                {"Hôm nay làm xong mới được về.", "Hôm nay phải làm xong rồi mới được về."}, {"Bác Lan khám xong mới được về.", "Bác Lan phải khám xong rồi mới được về."}, {"Bác Lan nằm xuống nào.", "Bác Lan hãy nằm xuống nhé."}, {"Chị Hoa ngồi dậy giúp em ạ.", "Chị Hoa hãy ngồi dậy nhé."},
                // only two days since, just told, a new patient: no "not before"
                {"Bà mổ xong mới được hai ngày.", "Bà mổ xong mới được hai ngày."}, {"Bà khỏi bệnh mới được mấy hôm.", "Bà khỏi bệnh mới được mấy hôm."}, {"Gia đình bà mới được báo tin.", "Gia đình bà mới được báo tin."},
                {"Có người mới được nhập viện.", "Có người mới được nhập viện."}, {"Nhân viên mới được vào phòng này.", "Nhân viên mới được vào phòng này."},
                {"Có người đi cùng mới được ra ngoài không?", "Có người đi cùng mới được ra ngoài không?"}, {"Bà mới được thay băng.", "Bà mới được thay băng."}, {"Em bé mới được ba tháng.", "Em bé mới được ba tháng."},
                // on an empty stomach; turning over
                {"Đừng uống thuốc khi chưa ăn.", "Đừng uống thuốc khi chưa ăn cơm."}, {"Bà uống thuốc khi chưa ăn sáng.", "Bà uống thuốc khi chưa ăn sáng."}, {"Bà nghiêng người qua bên này nhé.", "Bà hãy xoay người sang bên này nhé."},
                {"Bà nằm nghiêng sang bên này nhé.", "Bà hãy nằm nghiêng sang bên này nhé."}, {"Bà nghiêng người về phía trước nhé.", "Bà nghiêng người về phía trước nhé."}, {"Cái bàn bị nghiêng về phía này.", "Cái bàn bị nghiêng về phía này."},
                // a rest here, not a night; not before the family is here
                {"Bà nghỉ ở đây luôn nhé.", "Bà nghỉ ngơi ở đây nhé."}, {"Gia đình chưa đến thì đừng cho bà về.", "Đừng cho bà về nhà trước khi gia đình đến."}, {"Gia đình chưa đến thì đừng ăn.", "Gia đình chưa đến thì đừng ăn."},
                // giúp cháu after what somebody does himself is "please"; what has happened, and a refusal, stay
                {"Ông há miệng ra giúp cháu.", "Ông hãy há miệng ra nhé."}, {"Bà đưa tay giúp cháu ạ.", "Bà hãy đưa tay ra nhé."}, {"Bác chờ giúp cháu một chút.", "Bác hãy chờ một chút nhé."},
                {"Bà đưa tay giúp cháu rồi.", "Bà đưa tay giúp cháu rồi."}, {"Bà không ngồi dậy giúp cháu.", "Bà không ngồi dậy giúp cháu."}
        }) eq(ViNormalizer.forViJa(p[0]), p[1], "need not, soft requests " + p[0]);
        for (String[] p : new String[][]{
                {"अहिले नजानुहोस्।", "अहिले नजानुहोस्।"}, {"अहिले बाहिर नजानुहोस्।", "अहिलेलाई बाहिर नजानुहोस्।"}, {"अहिले नउठ्नुहोस्।", "अहिलेलाई नउठ्नुहोस्।"},
                {"केही नभनी नजानुहोस्।", "केही नभनी नजानुहोस्।"}, {"कसैलाई नभनी बाहिर नजानुहोस्।", "कसैलाई नभनीकन बाहिर नजानुहोस्।"}, 
                {"हात नधोई नछुनुहोस्।", "हात नधोईकन नछुनुहोस्।"}, {"हात नधोइ नखुवाउनुहोला है।", "हात नधोईकन नखुवाउनुहोला है।"},
                {"हात नधोई घाउ नछुनुहोस्।", "हात नधोई घाउ नछुनुहोस्।"}, {"हात नधोई छुनुभयो।", "हात नधोई छुनुभयो।"},
                // not before, not without: नफुकाली is a larger model's 靴の中を覗かないで
                {"जुत्ता नफुकाली भित्र नपस्नुहोस्।", "जुत्ता नफुकालीकन भित्र नपस्नुहोस्।"}, {"ज्वरो ननापी नुहाउन नदिनुहोस्।", "ज्वरो ननापीकन नुहाउन नदिनुहोस्।"},
                {"राम्ररी नचपाई निल्नु हुँदैन।", "राम्ररी नचपाईकन निल्नु हुँदैन।"}, {"बेल्ट नबाँधी नचलाउनुहोस्।", "बेल्ट बाँध्नुअघि नचलाउनुहोस्।"}, {"डाक्टर नआई खाना नदिनुहोस्।", "डाक्टर आउनुअघि खाना नदिनुहोस्।"},
                {"जुत्ता नफुकाली भित्र पस्नुभयो।", "जुत्ता नफुकाली भित्र पस्नुभयो।"}, {"नाम नसोधी औषधि दिनुभयो।", "नाम नसोधी औषधि दिनुभयो।"}, {"नदी किनारमा नजानुहोस्।", "नदी किनारमा नजानुहोस्।"}
        }) eq(SourceWords.ne(p[0]), p[1], "not now, without " + p[0]);
        for (String[] p : new String[][]{
                {"निल्न सक्नुहुन्न।", "निल्न सक्नुहुन्न=飲み込めない"}, {"उहाँले औषधि निल्न सक्नुभएन।", "निल्न सक्नुभएन=飲み込めなかった"}, {"निल्न सक्नुहुन्छ।", ""},
                {"दुख्यो भने सहेर नबस्नुहोस्।", "सहेर नबस्नुहोस्=我慢しないでください दुख्यो भने=痛かったら"}, {"उहाँ सहेर बस्नुभयो।", ""}, {"दुखे मलाई भन्नुहोस्।", "दुखे=痛かったら"},
                {"मन दुख्यो भने माफ गर्नुहोस्।", "मन दुख्यो=気持ちが傷つく"}, {"उहाँलाई पानी नदिनुहोस्।", "पानी नदिनुहोस्=水をあげないでください"}, {"मलाई पानी नदिनुहोस्।", ""},
                {"उहाँलाई अहिले औषधि नदिनुहोला।", "औषधि नदिनुहोला=薬を飲ませないでください"}, {"औषधि दिनुहोस्।", ""},
                {"उहाँलाई खाना नदिनुहोस्।", "खाना नदिनुहोस्=ご飯をあげないでください"}, {"मलाई खाना नदिनुहोस्।", ""},
                {"ढोका नढकढक्याई नखोल्नुहोस्।", "नढकढक्याई=ノックせずに"}, {"उहाँलाई नजनाई कोठामा नपस्नुहोस्।", "नजनाई=知らせずに"},
                {"सहारा नदिई हिँड्नु हुँदैन।", "सहारा नदिई=支えずに"}, {"सहारा नदिई उहाँलाई नउठाउनुहोस्।", "सहारा नदिई=支えずに"}, {"उहाँ सहारा नलिई हिँड्नुभयो।", "सहारा नलिई=支えなしで"}, {"सहारा दिनुहोस्।", ""}
        }) eq(hints("ne", "ja", p[0]), p[1], "swallowing, enduring " + p[0]);
        // mẹ con: my mother, or yours when the staff call her child con; not mother and child
        for (String[] p : new String[][]{
                {"Mẹ con bị sốt.", "Mẹ con=お母さん"}, {"Chị ơi, mẹ con đang ngủ.", "Chị ơi=すみません mẹ con=お母さん"}, {"Bố con đang nằm viện.", "Bố con=お父さん"}, {"Hai mẹ con đang chờ.", ""},
                {"Mẹ con đang nói chuyện với nhau.", ""}, {"Mẹ con chị Lan đang nằm viện.", "chị Lan=ランさん"},
                {"Đừng cho ông về một mình nhé.", "Đừng cho ông về=帰さないでください"}, {"Đừng cho bà về phòng vội nhé.", ""}, {"Đừng cho bà uống.", ""}
        }) eq(hints("vi", "ja", p[0]), p[1], "whose mother, do not send home " + p[0]);
        // the call bell, not the clock; the bell of a door or a bus is a bell
        for (String[] p : new String[][]{
                {"उहाँले घण्टी थिच्नुभयो।", "घण्टी=ナースコール"}, {"घण्टी कहाँ छ?", "घण्टी=ベル"}, {"ढोकाको घण्टी थिच्नुहोस्।", ""}, {"उहाँ घण्टी नथिची उठ्नुहुन्छ।", "घण्टी=ベル"}
        }) eq(hints("ne", "ja", p[0]), p[1], "call bell " + p[0]);
        eq(hints("ja", "ne", "この薬は食間に飲みます。"), "食間=दुई छाक खानाको बीचमा", "between meals");
        eq(hints("ja", "ne", "薬を飲み込まずに口にためています。"), "飲み込まずに=ननिली 口にため=मुखमै राखिराख्ने", "without swallowing");
        eq(String.valueOf(hints("ja", "ne", "飲み込まないでください。").contains("ननिली")), "false", "do not swallow");
        for (String[] p : new String[][]{
                // to endure, and to tell
                {"痛かったら我慢しないで言ってください。", "痛かったら我慢しないで知らせてください。"}, {"我慢せずにすぐに教えてね。", "我慢しないですぐに知らせてね。"},
                {"我慢しないで言ったら、怒られました。", "我慢しないで言ったら、怒られました。"}, {"我慢しないで、呼んでください。", "我慢しないで、呼んでください。"}, {"トイレは我慢しないで声をかけてください。", "トイレは我慢しないで、声をかけてください。"},
                {"食後でなく、食前に飲んでください。", "薬は食後でなく、食前に飲んでください。"}, {"薬は食後でなく食前に飲んでください。", "薬は食後でなく食前に飲んでください。"},
                {"腰が痛くないはずがありません。", "腰がきっと痛いはずです。"}, {"痛くないはずです。", "痛くないはずです。"}, {"知らないはずがありません。", "知らないはずがありません。"}
        }) eq(JaNumberPhrases.apply(p[0]), p[1], "enduring " + p[0]);
        // do not do this without that: what has to come first is said as "before that". Two bans, and what is no ban, stay
        for (String[] p : new String[][]{
                {"ご飯を食べないで薬を飲まないでください。", "ご飯を食べる前に薬を飲まないでください。"}, {"靴を脱がずに入らないでください。", "靴を脱ぐ前に入らないでください。"}, {"連絡せずに来ないでね。", "連絡する前に来ないでね。"},
                {"マスクをしないで部屋に入らないで。", "マスクをする前に部屋に入らないで。"}, {"エプロンをつけずに入らないでね。", "エプロンをつける前に入らないでね。"}, {"歯をみがかないで寝ないでください。", "歯をみがく前に寝ないでください。"},
                {"職員を呼ばずに一人で立たないでください。", "職員を呼ぶ前に一人で立たないでください。"}, {"私に言わないで外に出ないでください。", "私に言う前に外に出ないでください。"}, {"ノックしないで開けないでください。", "ノックする前に開けないでください。"},
                {"マスクをしないで、入らないでください。", "マスクをしないで、入らないでください。"}, {"動かないで話さないでください。", "動かないで話さないでください。"}, {"火を消さないで触らないでください。", "火を消さないで触らないでください。"}, {"火を消さないで離れないでください。", "火を消す前に離れないでください。"}, {"走らないで押さないでください。", "走らないで押さないでください。"},
                // read as two bans, or as "swallow it unchewed" (a larger model, Nepali)
                {"噛まないで飲み込まないでください。", "噛む前に飲み込まないでください。"}, {"よくかまないで飲み込まないでね。", "よく噛む前に飲み込まないでね。"}, {"テレビを消さないで寝ないでください。", "テレビを消す前に寝ないでください。"},
                {"ベルトを締めないで動かさないでください。", "ベルトを締める前に動かさないでください。"}, {"柵を上げないで離れないでください。", "柵を上げる前に離れないでください。"}, {"カギをかけないで出かけないでください。", "カギをかける前に出かけないでください。"},
                {"水を飲まないで薬を飲まないでください。", "水なしで薬を飲まないでください。"}, {"断らずに持って行かないでください。", "許可なく持って行かないでください。"},
                {"ご飯を食べないで水も飲まないでください。", "ご飯を食べないで水も飲まないでください。"}, {"ご飯を食べないで水を飲まないでください。", "ご飯を食べないで水を飲まないでください。"}, {"錠剤は噛まないで飲み込んでください。", "錠剤は噛まないで飲み込んでください。"},
                {"家族が来るまで帰らせないでください。", "家族が来るまで利用者さんを帰らせないでください。"}, {"田中さんを帰らせないでください。", "田中さんを帰らせないでください。"},
                {"マスクをしないで入ってください。", "マスクをしないで入ってください。"}, {"靴を脱がないで入りました。", "靴を脱がないで入りました。"}, {"確認しないでください。", "確認しないでください。"}
        }) {
            eq(JaNumberPhrases.forVietnamese(p[0]), p[1], "vi, not before " + p[0]);
            eq(JaNumberPhrases.forNepali(p[0]), p[1], "ne, not before " + p[0]);
        }
        eq(JaNumberPhrases.forVietnamese("声をかけないで入らないでください。"), "知らせずに入らないでください。", "vi, without a word");
        eq(JaNumberPhrases.forNepali("声かけをせずに体を動かさないでね。"), "一言も言わずに体を動かさないでね。", "ne, without a word");
        for (String s : new String[]{"声をかけずに帰りました。", "声をかけないで、入らないでください。", "声をかけないでください。"}) {
            eq(JaNumberPhrases.forVietnamese(s), s, "vi, no request to call first " + s);
            eq(JaNumberPhrases.forNepali(s), s, "ne, no request to call first " + s);
        }
    }

    /** everyday care lines read on PLaMo 8B and on the phone's own model (2026-12-30): who con is, warnings with bây giờ, nha, would you, one and a half; words both did not know */
    private static void everydayCare1230() {
        for (String[] p : new String[][]{
                {"Đừng đứng dậy, té bây giờ.", "Đừng đứng dậy để không bị ngã."}, {"Bà đi chậm thôi, bà ngã bây giờ.", "Bà hãy đi chậm thôi để bà không bị ngã."},
                {"Uống từ từ thôi, sặc bây giờ đó.", "Hãy uống từ từ thôi để không bị sặc."}, {"Cẩn thận, ngã bây giờ.", "Cẩn thận kẻo ngã."}, {"Coi chừng té bây giờ bà.", "Cẩn thận kẻo ngã."},
                {"Té bây giờ!", "Sẽ ngã đấy!"}, {"Bà ngã bây giờ!", "Bà sẽ ngã đấy!"}, {"Đừng chạy nữa, té giờ.", "Đừng chạy nữa để không bị ngã."}, {"Không uống là bị sốt bây giờ.", "Không uống là bị sốt đấy."},
                {"Bà có đau bây giờ không?", "Bây giờ bà có đau không?"}, {"Bà té bao giờ?", "Bà đã ngã khi nào?"}, {"Hết giờ rồi.", "Hết giờ rồi."}, {"Bây giờ bà bị sốt.", "Bây giờ bà bị sốt."},
                {"Bà uống thuốc bây giờ nhé.", "Bà uống thuốc bây giờ nhé."}, {"Trễ giờ rồi.", "Trễ giờ rồi."}, {"Bà uống thuốc nha.", "Bà uống thuốc nhé."},
                {"Bà nhớ mang kính nha bà.", "Bà đừng quên mang kính nhé."}, {"Bà uống thuốc nhá.", "Bà uống thuốc nhé."}, {"Mình đi tắm ha.", "Chúng ta đi tắm nhé."}, {"Bà ngủ ngon hen.", "Bà ngủ ngon nhé."},
                {"Bà nằm yên nghe.", "Bà hãy nằm yên nhé."}, {"Bà uống nước nè.", "Bà uống nước nhé."}, {"Bà bị hen.", "Bà bị hen."}, {"Ông lên cơn hen.", "Ông lên cơn hen."},
                {"Món này là mạch nha.", "Món này là mạch nha."}, {"Nha sĩ khám răng cho bà.", "Nha sĩ khám răng cho bà."}, {"Con kể cho bà nghe.", "Tôi sẽ kể cho bà nghe nhé."},
                {"Bà nằm nghe nhạc.", "Bà nằm nghe nhạc."}, {"Phòng này rộng 2 ha.", "Phòng này rộng 2 ha."}, {"Bà ở đây nè.", "Bà ở đây nè."}, {"Bà gọi con nhé.", "Bà hãy gọi tôi nhé."},
                {"Bà nghe con nói không?", "Bà có nghe thấy tiếng tôi không?"}, {"Bà nói cho con nghe nhé.", "Bà hãy nói cho tôi nghe nhé."}, {"Bà có biết con là ai không?", "Bà có biết tôi là ai không?"},
                {"Bà đừng đánh con.", "Bà đừng đánh tôi."}, {"Bà có giận con không?", "Bà giận tôi không?"}, {"Bà đau ở đâu thì nói con nghe nhé.", "Bà bị đau ở chỗ nào thì hãy nói cho tôi biết nhé."},
                {"Đợi con một chút nhé.", "Hãy đợi tôi một chút nhé."}, {"Bà đợi con gái nhé.", "Bà hãy đợi con gái nhé."}, {"Bà gọi con của bà nhé.", "Bà hãy gọi con của bà nhé."},
                {"Bà đừng đánh con chó.", "Bà đừng đánh con chó."}, {"Con là y tá.", "Tôi là y tá."}, {"Con cảm ơn bà.", "Tôi cảm ơn bà."}, {"Con mở cửa sổ được không bà?", "Tôi mở cửa sổ được không ạ?"},
                {"Con để nước ở đây nha.", "Tôi sẽ để nước ở đây nhé."}, {"Con đến từ Việt Nam.", "Tôi đến từ Việt Nam."}, {"Con không hiểu ạ.", "Tôi không hiểu ạ."},
                {"Con không hiểu à?", "Con không hiểu à?"}, {"Con mới vô làm.", "Tôi mới bắt đầu làm việc ở đây."}, {"Con thương bà lắm.", "Tôi thương bà lắm."},
                {"Con thương bà ấy lắm.", "Con thương bà ấy lắm."}, {"Con sợ ông té.", "Tôi lo ông bị ngã."}, {"Con không làm bà đau đâu.", "Sẽ không đau đâu."},
                {"Con đi một chút rồi quay lại.", "Tôi sẽ quay lại ngay."}, {"Bà muốn con làm gì?", "Bà muốn tôi làm gì?"}, {"Bà có cần con giúp không?", "Bà có cần tôi giúp gì không?"},
                {"Bà muốn con trai đến thăm không?", "Bà muốn gặp con trai không?"}, {"Bà vịn vai con nè.", "Bà hãy vịn vai tôi nhé."}, {"Mở cửa giúp tôi được không?", "Hãy mở cửa giúp tôi nhé."},
                {"Bật đèn giúp con được không bà?", "Hãy bật đèn giúp tôi nhé."}, {"Đỡ tôi dậy được không?", "Hãy đỡ tôi dậy nhé."}, {"Đút cho tôi ăn được không?", "Hãy đút cho tôi ăn nhé."},
                {"Bạn có thể xoa lưng giúp tôi không?", "Bạn hãy xoa lưng giúp tôi nhé."}, {"Chị kiểm tra giúp em được không?", "Chị hãy kiểm tra giúp tôi nhé."},
                {"Bạn mở cửa giúp tôi được không?", "Bạn mở cửa giúp tôi được không?"}, {"Tôi mở cửa sổ được không?", "Tôi mở cửa sổ được không?"}, {"Mở cửa sổ được không?", "Mở cửa sổ được không?"},
                {"Giúp tôi được không?", "Giúp tôi được không?"}, {"Cho tôi xem được không?", "Tôi xem thử được không ạ?"}, {"Lấy nước cho con được không?", "Lấy nước cho con được không?"},
                {"Bà thở bằng mũi nhé.", "Bà hãy thở bằng mũi nhé."}, {"Bà co chân lại nha.", "Bà hãy co chân lại nhé."}, {"Ông ho mạnh lên nhé.", "Ông hãy ho mạnh lên nhé."},
                {"Bà đánh răng nha bà.", "Bà hãy đánh răng nhé."}, {"Bà nằm yên nhé.", "Bà hãy nằm yên nhé."}, {"Bà thở được rồi nhé.", "Bà thở được rồi nhé."}, {"Bà uống thuốc nhé.", "Bà uống thuốc nhé."},
                {"Bà nắm tay con nhé.", "Bà hãy nắm tay tôi nhé."}, {"Bà uống viên rưỡi nhé.", "Bà uống 1,5 viên thuốc nhé."}, {"Mỗi lần uống một viên rưỡi.", "Mỗi lần uống 1,5 viên thuốc."},
                {"Ngủ được tiếng rưỡi.", "Ngủ được một tiếng rưỡi."}, {"Liều gấp rưỡi.", "Liều gấp 1,5 lần."}, {"Đợi tiếng rưỡi rồi.", "Đã đợi một tiếng rưỡi rồi."},
                {"Đợi một tiếng rồi mới được khám.", "Đợi một tiếng rồi mới được khám."}, {"Bây giờ là ba giờ rưỡi.", "Bây giờ là ba giờ rưỡi."}, {"Hai triệu rưỡi.", "Hai triệu rưỡi."},
                {"Bà đau ở đâu?", "Bà bị đau ở chỗ nào?"}, {"Bà nói đau ở đâu?", "Bà nói đau ở đâu?"}, {"Đàm của ông màu vàng.", "Đờm của ông màu vàng."},
                {"Đàm thoại với gia đình.", "Đàm thoại với gia đình."}, {"Ông ngồi yên nha.", "Ông hãy ngồi yên nhé."}, {"Nằm yên nào.", "Hãy nằm yên nhé."},
                {"Bà đứng yên đó nhé.", "Bà hãy đứng yên đó nhé."}, {"Con đọc báo cho bà nghe nhé.", "Tôi sẽ đọc báo cho bà nghe nhé."}, {"Con hát cho bà nghe nha.", "Tôi sẽ hát cho bà nghe nhé."},
                {"Bà vịn vào vai con nhé.", "Bà hãy vịn vào vai tôi nhé."}, {"Bà gọi y tá nhé.", "Bà hãy gọi y tá nhé."}, {"Tôi có thể xem được không ạ?", "Tôi có thể xem được không ạ?"},
                {"Tôi xem thử được không ạ?", "Tôi xem thử được không ạ?"}, {"Tôi xem cái này được không ạ?", "Tôi xem cái này được không ạ?"}, {"Con tắm cho bà nhé.", "Con sẽ tắm cho bà nhé."},
                {"Con tắm cho bà xong rồi.", "Con đã tắm cho bà xong rồi."}, {"Hôm nay ai tắm cho bà?", "Hôm nay ai tắm cho bà?"}, {"Giúp con tắm cho bà với.", "Hãy giúp con tắm cho bà."},
                {"Con dìu bà đi nhé.", "Tôi sẽ dìu bà đi nhé."}, {"Con đi lấy thuốc nhé.", "Tôi sẽ đi lấy thuốc nhé."}, {"Con đẩy bà ra vườn nhé.", "Tôi sẽ đẩy xe lăn đưa bà ra vườn nhé."},
                {"Bà cần con đỡ dậy không?", "Tôi sẽ đỡ bà dậy nhé?"}, {"Tôi có thể giúp gì cho bà?", "Tôi có thể giúp gì cho bà?"}, {"Con sẽ ở đây với bà.", "Con sẽ ở bên bà."},
                {"Con sẽ ở bên bà.", "Con sẽ ở bên bà."}, {"Bà đừng lo, con ở đây với bà.", "Bà đừng lo, con sẽ ở bên bà."}, {"Con nắm tay bà nha.", "Tôi sẽ nắm tay bà nhé."},
                {"Con ra ngay ạ.", "Tôi sẽ đến ngay ạ."}, {"Cho tôi uống nước được không?", "Tôi uống nước được không ạ?"}, {"Bà nằm yên tâm nhé.", "Bà hãy nằm yên tâm nhé."},
                {"Bà ngồi yên cho con cắt móng tay nhé.", "Bà hãy ngồi yên, tôi sẽ cắt móng tay nhé."}, {"Con cho bà uống thuốc rồi.", "Con đã cho bà uống thuốc rồi."}, {"Tăng thuốc lợi tiểu lên hai viên.", "Sẽ tăng 利尿剤 lên hai viên."}, {"Bác sĩ tăng thuốc lợi tiểu rồi.", "Bác sĩ tăng 利尿剤 rồi."}, {"Đừng cho bà uống thuốc lợi tiểu buổi tối.", "Đừng cho bà uống 利尿剤 vào buổi tối."}, {"Bà sốt 38 độ em cho uống thuốc hạ sốt rồi.", "Bà sốt 38 độ, em đã cho uống thuốc hạ sốt rồi."}, {"Bà chảy máu em băng lại rồi.", "Bà chảy máu, em đã băng vết thương xong rồi."}, {"Em cho thở oxy rồi.", "Em đã cho thở oxy rồi."}, {"Bà muốn em cho uống thuốc rồi.", "Bà muốn em cho uống thuốc rồi."}, {"Băng lại rồi mà vẫn chảy máu.", "Băng lại rồi mà vẫn chảy máu."},
                {"Con đo nhiệt độ cho bà.", "Tôi sẽ đo nhiệt độ cho bà nhé."}, {"Con thay tã cho bà rồi.", "Con đã thay tã cho bà rồi."}, {"Em cho bà ăn rồi.", "Em đã cho bà ăn rồi."},
                {"Chị Mai đang tắm cho bà Sato.", "Chị Mai đang tắm cho bà Sato."}, {"Em tắm cho ông nhé.", "Em sẽ tắm cho ông nhé."}, {"Con lấy nước cho bà.", "Tôi sẽ lấy nước cho bà nhé."},
                {"Con mở cửa rồi ạ.", "Con đã mở cửa rồi ạ."}, {"Em gọi bác sĩ rồi.", "Em đã gọi bác sĩ rồi."}, {"Cháu báo y tá rồi ạ.", "Cháu đã báo y tá rồi ạ."},
                {"Con cho bà uống thuốc chưa?", "Con cho bà uống thuốc chưa?"}, {"Em nấu cơm rồi.", "Em đã nấu cơm rồi."}, {"Con đo huyết áp cho bà rồi nhé.", "Con đã đo huyết áp cho bà rồi nhé."},
                {"Con cho bà uống thuốc nhé.", "Tôi sẽ cho bà uống thuốc nhé."}, {"Con cho bà uống thuốc.", "Tôi sẽ cho bà uống thuốc nhé."}, {"Nằm yên nhé bà.", "Hãy nằm yên nhé."},
                {"Nằm yên.", "Nằm yên."}, {"Bà bám vào đây nhé.", "Bà hãy bám vào đây nhé."}, {"Cho tôi xem vết thương được không?", "Tôi xem thử vết thương được không ạ?"},
                {"Ngồi yên đi.", "Hãy ngồi yên nhé."}, {"Con ở ngay đây mà.", "Tôi ở ngay đây mà."}, {"Con nghe đây.", "Tôi đang nghe đây."}, {"Bà đứng dậy đi.", "Bà hãy đứng dậy đi."},
                {"Bà ở đây với con nhé.", "Bà hãy ở đây với tôi nhé."}, {"Em ở đây với anh.", "Em ở đây với anh."}, {"Tối nay con ở lại đây với bà nhé.", "Tối nay con sẽ ở bên bà."},
                {"Để con đẩy bà ra ngoài cho mát nhé.", "Em sẽ đẩy xe lăn đưa bà ra ngoài cho mát nhé."}, {"Tôi đẩy ông về phòng nhé.", "Tôi sẽ đẩy xe lăn đưa ông về phòng nhé."},
                {"Em đẩy bác đi dạo nhé.", "Tôi sẽ đẩy xe lăn đưa bác đi dạo nhé."}, {"Chị đẩy bà vào phòng ăn giúp em với.", "Chị hãy đẩy xe lăn đưa bà vào phòng ăn."}, {"Đừng đẩy bà.", "Đừng đẩy bà."},
                {"Ai đẩy bà ngã vậy?", "Ai đẩy bà ngã vậy?"}, {"Đẩy bà ra hành lang giúp tôi nhé.", "Hãy đẩy xe lăn đưa bà ra hành lang nhé."}, {"Con đẩy xe cho bà nhé.", "Con sẽ đẩy xe lăn cho bà nhé."},
                {"Hãy giúp tôi tắm cho bà nhé.", "Hãy giúp tôi tắm cho bà nhé."}, {"Giúp em đỡ bà dậy với.", "Hãy giúp em đỡ bà dậy."}, {"Giúp con với.", "Hãy giúp con."}, {"Bà rặn đi.", "Bà hãy rặn đi."},
                {"Bà nằm sấp nhé.", "Bà hãy nằm sấp nhé."}, {"Ông nằm nghiêng sang trái nhé.", "Ông hãy nằm nghiêng sang trái nhé."}, {"Tôi rất lo cho bà.", "Tôi rất lo cho bà."},
                {"Bà rặn mạnh đi.", "Bà hãy rặn mạnh đi."}, {"Bà nằm nghiêng sang trái nhé.", "Bà hãy nằm nghiêng sang trái nhé."}, {"Ông nằm thẳng đi.", "Ông hãy nằm thẳng đi."},
                {"Bà ho mạnh lên đi.", "Bà hãy ho mạnh lên đi."}, {"Ông gọi điện cho con gái đi.", "Ông hãy gọi điện cho con gái đi."}, {"Bà gọi con đi.", "Bà hãy gọi tôi đi."},
                {"Bà nằm nghiêng rồi.", "Bà nằm nghiêng rồi."}, {"Bà nằm nghiêng được không?", "Bà nằm nghiêng được không?"}, {"Bà ho cả đêm rồi đi khám.", "Bà ho cả đêm rồi đi khám."},
                {"Bà gọi điện rồi đi.", "Bà gọi điện rồi đi."}, {"Bà rặn đi nào.", "Bà rặn đi nào."}, {"Bà thở sâu đi bà.", "Bà hãy thở sâu đi bà."},
                {"Bà gọi taxi đi bệnh viện.", "Bà gọi taxi đi bệnh viện."}, {"Ông gọi xe đi.", "Ông hãy gọi xe đi."}, {"Ông ở lại đây với cháu một lát nhé.", "Ông hãy ở lại đây với tôi một lát nhé."},
                {"Nói chậm lại được không?", "Hãy nói chậm lại nhé."}, {"Viết ra giấy được không?", "Hãy viết ra giấy nhé."}, {"Nói to lên một chút được không?", "Hãy nói to lên một chút nhé."},
                {"Nhắc lại lần nữa được không?", "Hãy nhắc lại lần nữa nhé."}, {"Nói tiếng Nhật được không?", "Nói tiếng Nhật được không?"},
                {"Nói chuyện một chút được không?", "Nói chuyện một chút được không?"}, {"Bà có muốn cháu đến thăm không?", "Bà muốn gặp cháu không?"},
                {"Ông đợi đến 3 giờ nhé.", "Ông hãy đợi đến 3 giờ nhé."}, {"Bà ngủ đi.", "Bà hãy ngủ đi."}, {"Bà ngủ thêm một chút nhé.", "Bà hãy ngủ thêm một chút nhé."},
                {"Bà ngủ ngon nhé.", "Bà ngủ ngon nhé."}, {"Bà ngủ rồi.", "Bà ngủ rồi."}, {"Bà nằm nghiêng cho con lau lưng nhé.", "Bà hãy nằm nghiêng, tôi sẽ lau lưng nhé."},
                {"Bà đưa tay ra cho con đo huyết áp nhé.", "Bà hãy đưa tay ra, tôi sẽ đo huyết áp nhé."}, {"Bà mua quà cho con gái nhé.", "Bà mua quà cho con gái nhé."},
                {"Bà đợi con một chút nhé.", "Bà hãy đợi tôi một chút nhé."}, {"Giải thích lại được không?", "Hãy giải thích lại nhé."}, {"Chị nói chậm lại được không ạ?", "Chị nói chậm lại được không ạ?"},
                {"Bà đợi xe đi.", "Bà hãy đợi xe đi."}, {"Ông chờ ở đây nhé.", "Ông hãy chờ ở đây nhé."}, {"Bà giơ tay lên cho con thay áo nhé.", "Bà hãy giơ tay lên, tôi sẽ thay áo nhé."},
                {"Ông ngồi dậy cho cháu thay áo nhé.", "Ông hãy ngồi dậy, tôi sẽ thay áo nhé."}, {"Bà mở mắt ra cho con nhỏ thuốc nhé.", "Bà hãy mở mắt ra, tôi sẽ nhỏ thuốc nhé."},
                {"Bà mở tivi cho con xem nhé.", "Bà hãy mở tivi để tôi xem nhé."}, {"Bà đừng cử động cho con tiêm nhé.", "Bà đừng cử động, tôi sẽ tiêm nhé."},
                {"Bác nằm im cho em đo huyết áp ạ.", "Bác hãy nằm im, tôi sẽ đo huyết áp ạ."}, {"Bà cho con xem vết thương nhé.", "Bà cho con xem vết thương nhé."},
                {"Bà mua sữa cho con nhé.", "Bà mua sữa cho con nhé."}, {"Bác đưa chân ra cho cháu xem ạ.", "Bác hãy đưa chân ra để tôi xem ạ."},
                {"Bà há miệng ra cho con xem nhé.", "Bà hãy há miệng ra để tôi xem nhé."}, {"Bà ơi, bà ngồi lên cho con chải tóc nhé.", "Bà ơi, bà hãy ngồi lên, tôi sẽ chải tóc nhé."},
                {"Em ơi, em đưa bà vào phòng nhé.", "Em ơi, em hãy đưa bà vào phòng nhé."}, {"Em ơi, bác gọi em kìa, em đi lấy nước cho bác nhé.", "Em ơi, bác gọi em kìa, em hãy đi lấy nước cho bác nhé."},
                {"Con ơi, bà nhìn con nè.", "Con ơi, bà nhìn con nè."}, {"Con ơi, bà ngồi đây nhé.", "Con ơi, bà ngồi đây nhé."},
                {"Cháu ơi, ông nằm nghỉ một chút nhé.", "Cháu ơi, ông nằm nghỉ một chút nhé."}, {"Em ơi, chị ngủ trước nhé.", "Em ơi, tôi sẽ ngủ trước nhé."},
                {"Con ơi, mẹ đợi ở đây nhé.", "Con ơi, mẹ đợi ở đây nhé."}, {"Em ơi, anh đưa bà ra vườn nhé.", "Em ơi, tôi sẽ đưa bà ra vườn nhé."},
                {"Em ơi, em đẩy bà ra vườn nhé.", "Em ơi, em hãy đẩy xe lăn đưa bà ra vườn nhé."}, {"Bà ơi, con đi lấy nước cho bà nhé.", "Bà ơi, tôi sẽ đi lấy nước cho bà nhé."},
                {"Chị Lan ơi, em sẽ đưa bà vào phòng nhé.", "Chị Lan ơi, em sẽ đưa bà vào phòng nhé."}, {"Em đưa bà vào phòng nhé em.", "Em hãy đưa bà vào phòng nhé."},
                {"Con đi lấy nước cho bà nhé con.", "Con hãy đi lấy nước cho bà nhé."}, {"Cháu ơi! Cháu đỡ ông dậy nhé.", "Cháu ơi! Cháu hãy đỡ ông dậy nhé."},
                {"Em ơi, giúp chị được không?", "Em ơi, giúp tôi được không?"}, {"Con ơi, con lấy giùm mẹ cái áo nhé.", "Con ơi, con hãy lấy giúp mẹ cái áo nhé."},
                {"Bác ơi, bác nhìn em nè.", "Bác ơi, bác hãy nhìn tôi nè."}, {"Em ơi, bà đừng đánh em.", "Em ơi, bà đừng đánh em."}, {"Cháu ơi, bà đang đợi cháu đó.", "Cháu ơi, bà đang đợi cháu đó."},
                {"Em ơi, mở cửa giúp chị được không?", "Em ơi, hãy mở cửa giúp tôi nhé."}, {"Con ơi, coi chừng té bây giờ!", "Con ơi, cẩn thận kẻo ngã!"},
                {"Em ơi, em uống thuốc chưa?", "Em ơi, em đã uống thuốc chưa?"}, {"Lan ơi, em đưa bà vào phòng nhé.", "Lan ơi, em hãy đưa bà vào phòng nhé."},
                {"lan ơi, em đẩy bà ra vườn nhé.", "Lan ơi, em hãy đẩy xe lăn đưa bà ra vườn nhé."}, {"Em Lan ơi, em đi lấy nước cho bác nhé.", "Em Lan ơi, em hãy đi lấy nước cho bác nhé."},
                {"Bà Hoa ơi, con đẩy bà ra vườn nhé.", "Bà Hoa ơi, tôi sẽ đẩy xe lăn đưa bà ra vườn nhé."}, {"Bác Nguyễn Văn Nam ơi, con đi lấy nước nhé.", "Bác Nguyễn Văn Nam ơi, tôi sẽ đi lấy nước nhé."},
                {"Tanaka san ơi, con đo huyết áp cho bà nhé.", "Tanaka san ơi, con sẽ đo huyết áp cho bà nhé."}, {"Em đưa bà vào phòng nhé Lan.", "Em đưa bà vào phòng nhé Lan."},
                {"Con đi lấy nước cho bà nhé ạ.", "Tôi sẽ đi lấy nước cho bà nhé ạ."}, {"Trời ơi, con thương bà quá.", "Trời ơi, tôi thương bà quá."},
                {"Mẹ ơi, con đi lấy nước cho mẹ nhé.", "Mẹ ơi, tôi sẽ đi lấy nước cho mẹ nhé."}, {"Y tá ơi, bà gọi con nhé.", "Y tá ơi, bà hãy gọi tôi nhé."},
                {"Cả nhà ơi, em đi lấy nước nhé.", "Cả nhà ơi, tôi sẽ đi lấy nước nhé."}, {"Em ơi, con gái bà Hoa đến rồi.", "Em ơi, con gái bà Hoa đến rồi."},
                {"Bác ơi, em ơi đến đây.", "Bác ơi, em ơi đến đây."}, {"Em ơi, để mai em làm nhé.", "Em ơi, ngày mai em hãy làm nhé."}, {"Em ơi, bà cần em giúp không?", "Em ơi, bà cần em giúp không?"},
                {"Bà ơi, bà cần con giúp không?", "Bà ơi, bà cần tôi giúp gì không?"}, {"Dạ con nghe đây ạ.", "Dạ con nghe đây ạ."}, {"Hoa ơi, bà gọi con kìa.", "Hoa ơi, bà gọi con kìa."},
                {"Con đưa bà đi chơi nhé bà.", "Tôi sẽ đưa bà đi chơi nhé."}, {"Em ơi, em làm xong chưa?", "Em ơi, em đã làm xong chưa?"}, {"Em đưa bà vào phòng nhé em ơi.", "Em hãy đưa bà vào phòng nhé."},
                {"Em uống thuốc chưa em?", "Em đã uống thuốc chưa?"}, {"Con ngồi xuống đi con.", "Con hãy ngồi xuống đi con."}, {"Con lấy cho bà ly nước đi con.", "Con hãy lấy cho bà một ly nước đi con."},
                {"Con đo huyết áp cho bà nhé bà.", "Con sẽ đo huyết áp cho bà nhé."}, {"Con kể chuyện cho bà nghe nhé.", "Tôi sẽ kể chuyện cho bà nghe nhé."},
                {"Con kể chuyện cho bà nghe đi con.", "Con hãy kể chuyện cho bà nghe đi con."}, {"Con ơi, con bám vào tay bà nhé.", "Con ơi, con hãy bám vào tay bà nhé."},
                {"Bà ơi, bà bám vào tay con nhé.", "Bà ơi, bà hãy bám vào tay tôi nhé."}, {"Anh em ơi, em đi lấy nước nhé.", "Anh em ơi, tôi sẽ đi lấy nước nhé."},
                {"Bà con ơi, con đi lấy nước nhé.", "Bà con ơi, tôi sẽ đi lấy nước nhé."}, {"Yamada xăng ơi, con đo huyết áp cho bà nhé.", "Yamada san ơi, con sẽ đo huyết áp cho bà nhé."},
                {"Em ơi, con đi học nhé.", "Em ơi, con đi học nhé."}, {"Em ơi, em ăn xong thì dọn bàn nhé.", "Em ơi, em ăn xong thì dọn bàn nhé."}, {"Em ơi, em ăn rồi nhé.", "Em ơi, em ăn rồi nhé."},
                {"Em ơi, em bé ngủ rồi, nhẹ nhàng nhé.", "Em ơi, em bé ngủ rồi, nhẹ nhàng nhé."}, {"Em ơi, em đo lại sau 5 phút nhé.", "Em ơi, em hãy đo lại sau 5 phút nhé."},
                {"Em ơi, em đỡ bà dậy, rồi thay áo cho bà nhé.", "Em ơi, em đỡ bà dậy, rồi thay áo cho bà nhé."}, {"Em ơi, em lấy cho chị cái khăn.", "Em ơi, em hãy lấy cho tôi cái khăn."},
                {"Các em ơi, các em ngồi xuống nhé.", "Các em ơi, các em hãy ngồi xuống nhé."}, {"Em ơi, em đi đâu đấy?", "Em ơi, em đi đâu đấy?"},
                {"Em gái ơi, em giúp chị nhé.", "Em gái ơi, em hãy giúp tôi nhé."}, {"Con ơi, con ngủ ngon nhé.", "Con ơi, con hãy ngủ ngon nhé."},
                {"Em ơi, em sẽ khỏe lại nhé.", "Em ơi, em sẽ khỏe lại nhé."}, {"Em ơi, em đừng khóc nhé.", "Em ơi, em đừng khóc nhé."},
                {"Em ơi, em về trước nhé, chị làm nốt.", "Em ơi, em hãy về trước nhé, tôi làm nốt."}, {"Chị ơi, em về trước nhé.", "Chị ơi, em về trước nhé."},
                {"Con cho bà uống thuốc nhé con.", "Con hãy cho bà uống thuốc nhé."}, {"Dạ, em lấy ngay ạ.", "Dạ, em lấy ngay ạ."},
                {"Con ơi, con lấy cho bà ly nước.", "Con ơi, con hãy lấy cho bà một ly nước."}, {"Em ơi, em lấy cho chị cái khăn rồi.", "Em ơi, em lấy cho tôi cái khăn rồi."},
                {"Em ơi, em mở cửa giúp anh.", "Em ơi, em hãy mở cửa giúp tôi."}, {"Em ơi, em lấy giùm chị cái ghế.", "Em ơi, em hãy lấy giúp tôi cái ghế."},
                {"Em ơi, em thay tã cho bà chưa?", "Em ơi, em đã thay tã cho bà chưa?"}, {"Em ơi, em thay tã cho bà rồi.", "Em ơi, em thay tã cho bà rồi."},
                {"Em ơi, em lấy cho chị cái khăn được không?", "Em ơi, em lấy cho tôi cái khăn được không?"}, {"Bà ơi, con lấy cho bà ly nước.", "Bà ơi, con lấy cho bà một ly nước."},
                {"Bà nắm chặt tay lại nhé.", "Bà hãy nắm chặt tay lại nhé."}, {"Bà há miệng to nhé.", "Bà hãy há miệng to nhé."}, {"Bà hít vào nhé.", "Bà hãy hít vào nhé."},
                {"Gãi lưng giúp tôi được không?", "Hãy gãi lưng giúp tôi nhé."}
        }) eq(ViNormalizer.forViJa(p[0]), p[1], "everyday " + p[0]);
        for (String[] p : new String[][]{
                {"vi", "Uống từ từ thôi, để không bị sặc.", "bị sặc=むせる"}, {"vi", "Bà hãy nằm yên nhé.", "nằm yên=じっとしている"}, {"vi", "Món này là mạch nha.", "mạch nha=水あめ"},
                {"vi", "Bà hãy vịn vai tôi nhé.", "vịn vai=肩につかまる"}, {"vi", "Hãy đút cho tôi ăn nhé.", "đút=食べさせる"}, {"vi", "Bạn hãy xoa lưng giúp tôi nhé.", "xoa lưng=背中をなでる"},
                {"vi", "Bà hãy co chân lại nhé.", "co chân lại=足を曲げる"}, {"vi", "Ông hãy ho mạnh lên nhé.", "ho=咳 ho mạnh=強くせきをする"}, {"vi", "Bà hãy nằm yên nhé.", "nằm yên=じっとしている"},
                {"vi", "Bà hãy nắm tay tôi nhé.", "nắm tay=手を握る"}, {"vi", "Đờm của ông màu vàng.", "Đờm=痰"}, {"vi", "Ông hãy ngồi yên nhé.", "ngồi yên=じっとしている"},
                {"vi", "Hãy nằm yên nhé.", "nằm yên=じっとしている"}, {"vi", "Bà hãy đứng yên đó nhé.", "đứng yên=じっとしている"}, {"vi", "Bà hãy vịn vào vai tôi nhé.", "vịn vào vai=肩につかまる"},
                {"vi", "Con sẽ tắm cho bà nhé.", "tắm cho=お風呂に入れる"}, {"vi", "Con đã tắm cho bà xong rồi.", "tắm cho=お風呂に入れる"}, {"vi", "Hôm nay ai tắm cho bà?", "tắm cho=お風呂に入れる ai=誰が"},
                {"vi", "Hãy giúp con tắm cho bà.", "tắm cho=お風呂に入れる"}, {"vi", "Tôi sẽ đỡ bà dậy nhé?", "đỡ bà dậy=おばあさんを起こす"}, {"vi", "Tôi sẽ nắm tay bà nhé.", "nắm tay=手を握る"},
                {"vi", "Bà hãy ngồi yên, tôi sẽ cắt móng tay nhé.", "ngồi yên=じっとしている"}, {"vi", "Tôi sẽ đo nhiệt độ cho bà nhé.", "đo nhiệt độ=体温を測る"},
                {"vi", "Chị Mai đang tắm cho bà Sato.", "tắm cho=お風呂に入れる Chị Mai=マイさん"}, {"vi", "Em sẽ tắm cho ông nhé.", "tắm cho=お風呂に入れる"}, {"vi", "Hãy nằm yên nhé.", "nằm yên=じっとしている"},
                {"vi", "Nằm yên.", "Nằm yên=じっとしている"}, {"vi", "Bà hãy bám vào đây nhé.", "bám vào=つかまる"}, {"vi", "Hãy ngồi yên nhé.", "ngồi yên=じっとしている"},
                {"vi", "Bà hãy ở đây với tôi nhé.", "ở đây với tôi=ここに一緒にいて"}, {"vi", "Hãy giúp tôi tắm cho bà nhé.", "tắm cho=お風呂に入れる"}, {"vi", "Hãy giúp em đỡ bà dậy.", "đỡ bà dậy=おばあさんを起こす"},
                {"vi", "Bà hãy rặn đi.", "rặn=いきむ"}, {"vi", "Bà hãy rặn mạnh đi.", "rặn=いきむ"}, {"vi", "Bà hãy ho mạnh lên đi.", "ho=咳 ho mạnh=強くせきをする"}, {"vi", "Bà ho cả đêm rồi đi khám.", "ho=咳"},
                {"vi", "Bà rặn đi nào.", "rặn=いきむ"}, {"vi", "Ông hãy ở lại đây với tôi một lát nhé.", "ở lại đây với tôi=ここに一緒にいて"}, {"vi", "Ông hãy ngồi dậy, tôi sẽ thay áo nhé.", "ngồi dậy=起き上がる"},
                {"vi", "Bà hãy mở mắt ra, tôi sẽ nhỏ thuốc nhé.", "nhỏ thuốc=薬をさす"}, {"vi", "Bác hãy nằm im, tôi sẽ đo huyết áp ạ.", "nằm im=じっとしている"},
                {"vi", "Bà hãy há miệng ra để tôi xem nhé.", "há miệng ra=口を開ける"}, {"vi", "Em ơi, em hãy đưa bà vào phòng nhé.", "Em ơi=ねえ bà=おばあさん"},
                {"vi", "Em ơi, bác gọi em kìa, em hãy đi lấy nước cho bác nhé.", "Em ơi=ねえ"}, {"vi", "Con ơi, bà nhìn con nè.", "Con ơi=ねえ"}, {"vi", "Con ơi, bà ngồi đây nhé.", "Con ơi=ねえ"},
                {"vi", "Cháu ơi, ông nằm nghỉ một chút nhé.", "Cháu ơi=ねえ"}, {"vi", "Em ơi, chị ngủ trước nhé.", "Em ơi=ねえ"}, {"vi", "Con ơi, mẹ đợi ở đây nhé.", "Con ơi=ねえ"},
                {"vi", "Em ơi, anh đưa bà ra vườn nhé.", "Em ơi=ねえ bà=おばあさん"}, {"vi", "Em ơi, em hãy đẩy xe lăn đưa bà ra vườn nhé.", "Em ơi=ねえ bà=おばあさん"}, {"vi", "Chị Lan ơi, em sẽ đưa bà vào phòng nhé.", "bà=おばあさん Chị Lan=ランさん"},
                {"vi", "Cháu ơi! Cháu hãy đỡ ông dậy nhé.", "Cháu ơi=ねえ đỡ ông dậy=おじいさんを起こす"}, {"vi", "Em ơi, giúp chị được không?", "Em ơi=ねえ"},
                {"vi", "Con ơi, con hãy lấy giúp mẹ cái áo nhé.", "Con ơi=ねえ"}, {"vi", "Bác ơi, bác hãy nhìn tôi nè.", "Bác ơi=すみません"}, {"vi", "Em ơi, bà đừng đánh em.", "Em ơi=ねえ bà=おばあさん"},
                {"vi", "Cháu ơi, bà đang đợi cháu đó.", "Cháu ơi=ねえ"}, {"vi", "Em ơi, mở cửa giúp chị được không?", "Em ơi=ねえ"}, {"vi", "Con ơi, cẩn thận kẻo ngã!", "Con ơi=ねえ"},
                {"vi", "Em ơi, em đã uống thuốc chưa?", "Em ơi=ねえ"}, {"vi", "Lan ơi, em sẽ đưa bà vào phòng nhé.", "Lan=ランさん"}, {"vi", "Lan ơi, em sẽ đẩy xe lăn đưa bà ra vườn nhé.", "Lan=ランさん"},
                {"vi", "Em Lan ơi, em hãy đi lấy nước cho bác nhé.", "Em Lan=ランさん"}, {"vi", "Bà Hoa ơi, tôi sẽ đẩy xe lăn đưa bà ra vườn nhé.", "Bà Hoa=ホアさん"},
                {"vi", "Bác Nguyễn Văn Nam ơi, tôi sẽ đi lấy nước nhé.", "Nam=ナムさん"}, {"vi", "Em ơi, con gái bà Hoa đến rồi.", "Em ơi=ねえ bà Hoa=ホアさん"},
                {"vi", "Bác ơi, em ơi đến đây.", "Bác ơi=すみません em ơi=ねえ"}, {"vi", "Em ơi, ngày mai tôi sẽ làm nhé.", "Em ơi=ねえ"}, {"vi", "Em ơi, bà cần em giúp không?", "Em ơi=ねえ bà=おばあさん"},
                {"vi", "Hoa ơi, bà gọi con kìa.", "Hoa=ホアさん"}, {"vi", "Em ơi, em đã làm xong chưa?", "Em ơi=ねえ"}, {"vi", "Con ơi, con hãy bám vào tay bà nhé.", "Con ơi=ねえ bám vào=つかまる"},
                {"vi", "Bà ơi, bà hãy bám vào tay tôi nhé.", "bám vào=つかまる"}, {"vi", "Em ơi, con đi học nhé.", "Em ơi=ねえ"}, {"vi", "Em ơi, em ăn xong thì dọn bàn nhé.", "Em ơi=ねえ"},
                {"vi", "Em ơi, em ăn rồi nhé.", "Em ơi=ねえ"}, {"vi", "Em ơi, em bé ngủ rồi, nhẹ nhàng nhé.", "Em ơi=ねえ"}, {"vi", "Em ơi, em hãy đo lại sau 5 phút nhé.", "Em ơi=ねえ"},
                {"vi", "Em ơi, em đỡ bà dậy, rồi thay áo cho bà nhé.", "Em ơi=ねえ đỡ bà dậy=おばあさんを起こす bà=おばあさん"}, {"vi", "Em ơi, em hãy lấy cho chị cái khăn.", "Em ơi=ねえ"}, {"vi", "Em ơi, em đi đâu đấy?", "Em ơi=ねえ"},
                {"vi", "Con ơi, con hãy ngủ ngon nhé.", "Con ơi=ねえ"}, {"vi", "Em ơi, em sẽ khỏe lại nhé.", "Em ơi=ねえ"}, {"vi", "Em ơi, em đừng khóc nhé.", "Em ơi=ねえ"},
                {"vi", "Em ơi, em hãy về trước nhé, chị làm nốt.", "Em ơi=ねえ"}, {"vi", "Chị ơi, em về trước nhé.", "Chị ơi=すみません về trước=お先に失礼します"},
                {"vi", "Con ơi, con hãy lấy cho bà một ly nước.", "Con ơi=ねえ"}, {"vi", "Em ơi, em lấy cho chị cái khăn rồi.", "Em ơi=ねえ"}, {"vi", "Em ơi, em hãy mở cửa giúp anh.", "Em ơi=ねえ"},
                {"vi", "Em ơi, em hãy lấy giúp chị cái ghế.", "Em ơi=ねえ"}, {"vi", "Em ơi, em đã thay tã cho bà chưa?", "Em ơi=ねえ bà=おばあさん"}, {"vi", "Em ơi, em thay tã cho bà rồi.", "Em ơi=ねえ bà=おばあさん"},
                {"vi", "Em ơi, em lấy cho chị cái khăn được không?", "Em ơi=ねえ"}, {"ne", "भात गिलो भयो।", "गिलो भयो=べちゃべちゃになった"}, {"ne", "भात अलि गिलो भयो।", "गिलो भयो=べちゃべちゃになった"},
                {"ne", "भात धेरै गिलो भयो, अर्को पटक पानी कम हाल्नुहोस्।", "गिलो भयो=べちゃべちゃになった"}, {"ne", "उहाँलाई गिलो भात खुवाउनुहोस्।", "गिलो=やわらかい खुवाउनुहोस्=食べさせてください"},
                {"ne", "भात गिलो पकाउनुहोस्।", "गिलो=やわらかい"}, {"ne", "आजको भात गिलो छ।", "गिलो=やわらかい"}, {"ne", "यहाँ बस्नुहोस्।", "बस्नुहोस्=座ってください"}, {"ne", "कुर्सीमा बस्नुहोस्।", "बस्नुहोस्=座ってください"},
                {"ne", "यो दाँत थुत्नुपर्छ।", "थुत्नुपर्छ=抜かなければならない"}, {"ne", "नली थुत्नुपर्छ।", "नली=管 थुत्नुपर्छ=抜かなければならない"}, {"ne", "भोलि क्याथेटर थुत्नुपर्ने छ।", "थुत्नुपर्ने=抜かなければならない"},
                {"ne", "दाँत थुत्नुपर्छ कि पर्दैन?", "थुत्नुपर्छ=抜かなければならない"}, {"ne", "दाँत थुत्नुपर्दैन।", "थुत्नुपर्दैन=抜く必要はない"}, {"ne", "दाँत पनि थुत्नुपर्छ भन्नुभयो।", "थुत्नुपर्छ=抜かなければならない"},
                {"ne", "नली थुत्नुपर्दैन।", "नली=管 थुत्नुपर्दैन=抜く必要はない"}, {"ne", "बुबाको दारी काट्दिनुहोस्।", "दारी=ひげ"}, {"ne", "उहाँको होस छैन।", "होस=意識"}, {"ne", "ध्यान दिनुहोस्।", ""},
                {"ne", "यो कागज नहराउनुहोस्।", "नहराउनुहोस्=なくさないでください"}, {"ne", "बाटो नहराउनुहोस्।", ""}, {"ne", "त्यहाँ बस्नुहोस्।", "बस्नुहोस्=座ってください"},
                {"ne", "दायाँ फर्किनुहोस्।", "दायाँ फर्किनुहोस्=右を向いてください"}, {"ne", "चोकबाट दायाँ फर्किनुहोस्।", ""}, {"ne", "बायाँतिर फर्किनुहोस्।", "बायाँतिर फर्किनुहोस्=左を向いてください"},
                {"ne", "मतिर फर्किनुहोस्।", "मतिर फर्किनुहोस्=こちらを向いてください"}, {"ne", "आज भात गिलो भयो।", "गिलो भयो=べちゃべちゃになった"}, {"ne", "गिलो भात दिनुहोस्।", "गिलो=やわらかい"}, {"ne", "भुइँ गिलो छ।", ""},
                {"ne", "कृपया नरिसाउनुहोस्।", "नरिसाउनुहोस्=怒らないでください"}, {"ne", "पेट फुलेर खान सक्नुभएन।", "पेट फुलेर=お腹が張って"}, {"ne", "पेट फुलेको छैन।", "पेट फुलेको छैन=お腹は張っていません"},
                {"ne", "पेट फुलेको छ।", "पेट फुलेको=お腹が張っている"}, {"ne", "उहाँलाई घुमाउन लैजान्छु।", "घुमाउन लैजान्छु=散歩に連れて行く"}, {"ne", "ह्वीलचेयर घुमाउन लाने हो?", ""}, {"ne", "बस कति बजे छुट्छ?", "बस=バス"},
                {"ne", "बस, अब पुग्यो।", ""}, {"ne", "भात खुवाउनुहोस्।", "खुवाउनुहोस्=食べさせてください"}, {"ne", "यो दिनुहोस्।", "यो दिनुहोस्=これをください"},
                {"ne", "पानी पर्न लाग्यो, लुगा उठाउनुहोस्।", "लुगा उठाउनुहोस्=洗濯物を取り込んでください पानी पर्न लाग्यो=雨が降ってきた"}, {"ne", "उहाँले मलाई हिर्काउनुभयो।", "हिर्काउनुभयो=叩く"},
                {"ne", "उहाँले मलाई हिर्काउन खोज्नुभयो।", "हिर्काउन खोज्नुभयो=叩こうとする"}, {"ne", "भित्तामा काँटी हिर्काउनुहोस्।", "काँटी=釘"}, {"ne", "उहाँले नली तान्नुभयो।", "नली=管"},
                {"ne", "उहाँले आफैँ नली थुत्नुभयो।", "नली=管 थुत्नुभयो=抜いた"}, {"ne", "उहाँले नली थुत्नुभएन।", "नली=管 थुत्नुभएन=抜かなかった"}, {"ne", "नली नथुत्नुहोस्।", "नली=管 नथुत्नुहोस्=抜かないでください"},
                {"ne", "प्लग थुत्नुहोस्।", "थुत्नुहोस्=抜く"}, {"ne", "उहाँले डायपर थुत्नुभयो।", "थुत्नुभयो=引きはがした"}, {"ne", "उहाँले नली निकाल्नुभयो।", "नली=管 निकाल्नुभयो=抜く"},
                {"ne", "उहाँले मलाई टोक्नुभयो।", "टोक्नुभयो=噛む"}, {"ne", "मलाई लामखुट्टेले टोक्यो।", ""}, {"ne", "उहाँको अनुहार फुस्रो छ।", "अनुहार फुस्रो=顔色が悪い"}, {"ne", "आज दम बढेको छ।", "दम=喘息"},
                {"ne", "जुत्ता लगाइदिनुहोस्।", "लगाइदिनुहोस्=履かせてください"}, {"ne", "म फर्कुन्जेल यहाँ बस्नुहोस्।", "बस्नुहोस्=座ってください"},
                {"vi", "Pha nước cho bà đặc lại nhé.", "Pha nước cho bà đặc lại=とろみをつける"}, {"vi", "Bà uống nước đặc nhé.", "nước đặc=とろみのついた水"}, {"vi", "Bà uống trà đặc.", ""},
                {"vi", "Cho bột làm đặc vào nước.", "bột làm đặc=とろみ剤"}, {"vi", "Bà ăn đi kẻo nguội.", "nguội=冷める"}, {"vi", "Đừng để đó kẻo rơi.", "rơi=落ちる"}, {"vi", "Bà đừng với tay.", "với tay=手を伸ばす"},
                {"vi", "Bà ngửa đầu ra sau nhé.", "ngửa đầu ra sau=頭を後ろに倒す"}, {"vi", "Bà ngước đầu lên nhé.", "ngước đầu lên=顔を上げる"}, {"vi", "Bụng đau âm ỉ.", "đau âm ỉ=鈍く痛む"},
                {"vi", "Bụng đau quặn.", "đau quặn=差し込むように痛む"}, {"vi", "Cả người ê ẩm.", "ê ẩm=体が痛い"}, {"vi", "Vết thương xót lắm.", "xót=しみて痛い"}, {"vi", "Bà đừng nhoài người ra.", "nhoài người ra=身を乗り出す"},
                {"vi", "Bà hãy nắm chặt tay lại nhé.", "nắm chặt tay lại=こぶしを握る"}, {"vi", "Bà hãy há miệng to nhé.", "há miệng to=口を開ける"}, {"vi", "Đút từ từ thôi.", "Đút=食べさせる"},
                {"vi", "Đút tiền vào khe.", ""}, {"vi", "Bà hãy hít vào nhé.", "hít vào=息を吸う"}, {"vi", "Đừng hít vào khói thuốc.", ""}, {"vi", "Lưng bà bị loét.", "loét=床ずれ"},
                {"vi", "Bà bị loét dạ dày.", ""}, {"vi", "Con bà mới tới.", "Con bà=お子さん"}, {"vi", "Con của bà có khỏe không?", "Con của bà=お子さん"}, {"vi", "Đo nhiệt độ phòng.", ""},
                {"vi", "Hãy gãi lưng giúp tôi nhé.", "gãi lưng=背中をかく"}, {"vi", "Cơm nguội rồi.", "nguội rồi=冷めてしまいました"}, {"vi", "Cơm sắp nguội rồi.", ""}
        }) eq(hints(p[0], "ja", p[1]), p[2], "everyday hints " + p[1]);
        for (String[] p : new String[][]{
                {"vi", "ひざが腫れています。", "ひざ=đầu gối"}, {"vi", "膝が赤いです。", "膝=đầu gối"}, {"vi", "膝を伸ばしてください。", "膝=đầu gối"}, {"vi", "膝から血が出ています。", "膝=đầu gối"}, {"vi", "膝をぶつけました。", "膝=đầu gối"},
                {"vi", "膝をさすってあげてください。", "膝=đầu gối"}, {"vi", "膝にあざがあります。", ""}, {"vi", "膝の上に置いてください。", ""}, {"ne", "車から降ろしてください。", "降ろし=ओराल्नु"}, {"ne", "ベッドから降ろしてください。", "降ろし=ओराल्नु"},
                {"ne", "車椅子から降ろしてください。", "降ろし=ओराल्नु"}, {"ne", "利用者さんをベッドから降ろしてください。", "降ろし=ओराल्नु 利用者さん=सेवाग्राही"}, {"ne", "車から降ろしました。", "降ろし=ओरालेँ"}, {"ne", "荷物を車から降ろしてください。", "降ろし=ओराल्नु"},
                {"ne", "バスから降ろしますね。", "降ろし=ओराल्नु"}, {"vi", "車から降ろしてください。", "車から降ろし=đỡ xuống xe"}, {"vi", "車から降ろしました。", "車から降ろし=đỡ xuống xe"}, {"vi", "バスから降ろしますね。", "バスから降ろし=đỡ xuống xe buýt"},
                {"vi", "利用者さんを車から降ろしてください。", "車から降ろし=đỡ xuống xe 利用者さん=người được chăm sóc"}, {"vi", "荷物を車から降ろしてください。", ""}, {"ne", "おしっこをするとしみるそうです。", "おしっこをするとしみ=पिसाब गर्दा पोल्ने"},
                {"ne", "傷がしみます。", "しみ=पोल्नु"}, {"ne", "シャンプーが目にしみる。", "しみ=पोल्नु"}, {"ne", "消毒液がしみます。", "消毒液=कीटाणुनाशक झोल しみ=पोल्नु"},
                {"ne", "口内炎がしみて食べられません。", "しみて食べられません=पोलेर खान सकिँदैन 口内炎=मुखको घाउ"}, {"ne", "この薬は少ししみますよ。", "しみ=पोल्नु"}, {"vi", "この薬は少ししみますよ。", "しみ=xót"},
                {"ne", "冷たい水が歯にしみます。", "歯にしみ=दाँत सिरिङ्ग हुने"}, {"ne", "傷にしみて痛いです。", "しみ=पोलेर"}, {"vi", "消毒液がしみます。", "しみ=xót"}, {"ne", "まだいらっしゃいません。", "まだいらっしゃいません=अझै आउनुभएको छैन"},
                {"ne", "ご家族はまだいらっしゃいません。", "まだいらっしゃいません=अझै आउनुभएको छैन"}, {"vi", "口内炎がしみて食べられません。", "口内炎=nhiệt miệng"}, {"ne", "大根に味がしみておいしいですね。", "大根=मूला"},
                {"ne", "おしっこの時にしみます。", "おしっこの時にしみ=पिसाब गर्दा पोल्ने"}, {"ne", "今朝はしみるね。", ""}, {"vi", "今朝は少ししみるね。", ""}, {"ne", "お味噌汁がしみておいしい。", ""}, {"ne", "汗が目にしみる。", ""},
                {"ne", "足をベッドから下ろしてください。", "下ろし=ओराल्नु"}, {"vi", "荷物をバスから降ろしてください。", ""}, {"ne", "まだいらっしゃいませんか。", ""}, {"vi", "膝掛けを持ってきてください。", ""}, {"vi", "膝が悪いです。", ""},
                {"ne", "歯がしみます。", "歯がしみ=दाँत सिरिङ्ग हुने"}, {"vi", "車から降りてください。", ""}
        }) eq(hints("ja", p[0], p[1]), p[2], "everyday hints, " + p[0] + " " + p[1]);
        // who it is about, where only somebody else can be meant (お連れして, 召し上がる, お休みになる, 〜てもらいましょう, 薬を飲んでもらいました)
        for (String[] p : new String[][]{
                {"トイレにお連れしてください。", "利用者さんをトイレにお連れしてください。"}, {"車椅子で食堂にお連れしてください。", "利用者さんを車椅子で食堂にお連れしてください。"}, {"佐藤さんをトイレにお連れしてください。", "佐藤さんをトイレにお連れしてください。"}, {"お部屋までお連れします。", "お部屋までお連れします。"},
                {"トイレにお連れしてもらえますか。", "利用者さんをトイレにお連れしてもらえますか。"}, {"ご家族をお部屋にお連れしてください。", "ご家族をお部屋にお連れしてください。"}, {"全部召し上がりました。", "利用者さんが全部召し上がりました。"}, {"お昼は召し上がりましたか。", "お昼は召し上がりましたか。"},
                {"朝から何も召し上がっていません。", "利用者さんが朝から何も召し上がっていません。"}, {"田中さんは全部召し上がりました。", "田中さんは全部召し上がりました。"}, {"今、お休みになっています。", "利用者さんは今、眠っています。"}, {"お休みになっていますか。", "利用者さんは眠っていますか。"},
                {"ぐっすりお休みになっていますよ。", "利用者さんはぐっすり眠っていますよ。"}, {"車椅子に移ってもらいましょう。", "利用者さんに車椅子に移ってもらいましょう。"}, {"ベッドで横になってもらいましょうか。", "利用者さんにベッドで横になってもらいましょうか。"}, {"先生に見てもらいましょう。", "先生に見てもらいましょう。"},
                {"私をトイレにお連れしてください。", "私をトイレにお連れしてください。"}, {"昨日は全部召し上がりました。", "利用者さんが昨日は全部召し上がりました。"}, {"ご飯を召し上がりました。", "利用者さんがご飯を召し上がりました。"}, {"受付までお連れして。", "利用者さんを受付までお連れして。"},
                {"一緒にトイレにお連れしてください。", "利用者さんを一緒にトイレにお連れしてください。"}, {"佐藤さんは、ご飯を召し上がりませんでした。", "佐藤さんは、ご飯を召し上がりませんでした。"}, {"もう召し上がりましたよ。", "利用者さんがもう召し上がりましたよ。"}, {"どうぞ召し上がってください。", "どうぞ召し上がってください。"},
                {"何を召し上がりますか。", "何を召し上がりますか。"}, {"お客様は全部召し上がりました。", "お客様は全部召し上がりました。"}, {"お茶をお持ちしました。どうぞ召し上がれ。", "お茶をお持ちしました。どうぞ召し上がれ。"}, {"お薬は飲まれました。", "利用者さんがお薬は飲まれました。"},
                {"朝の薬はもう飲まれましたよ。", "利用者さんが朝の薬はもう飲まれましたよ。"}, {"お薬は飲まれましたか。", "お薬は飲まれましたか。"}, {"薬はまだ飲まれていません。", "利用者さんが薬はまだ飲まれていません。"}, {"佐藤さん、お薬は飲まれました。", "佐藤さん、お薬は飲まれました。"},
                {"もうお休みになっていますか。", "利用者さんはもう眠っていますか。"}, {"まだお休みになっていますか。", "利用者さんはまだ眠っていますか。"}, {"今日はお休みになっていますか。", "今日はお休みになっていますか。"}, {"お店はお休みになっていますか。", "お店はお休みになっていますか。"},
                {"よくお休みになれましたか。", "よくお休みになれましたか。"}, {"ぐっすりお休みになっています。", "利用者さんはぐっすり眠っています。"}, {"お休みになっていますので、静かにしてください。", "利用者さんは眠っていますので、静かにしてください。"}, {"お休みになってください。", "お休みになってください。"},
                {"薬を飲んでもらいました。", "利用者さんに薬を飲んでもらいました。"}, {"お薬を飲んでもらってください。", "利用者さんにお薬を飲ませてください。"}, {"お風呂に入ってもらいました。", "利用者さんにお風呂に入ってもらいました。"}, {"着替えてもらいました。", "利用者さんに着替えてもらいました。"},
                {"トイレに行ってもらいました。", "利用者さんにトイレに行ってもらいました。"}, {"薬を飲んでもらった。", "利用者さんに薬を飲んでもらった。"}, {"朝の薬を飲んでもらってください。", "利用者さんに朝の薬を飲ませてください。"}, {"薬を取りに行ってもらいました。", "薬を取りに行ってもらいました。"},
                {"着替えてもらいますね。", "着替えてもらいますね。"}, {"手伝ってもらいました。", "手伝ってもらいました。"}, {"薬を塗ったらしみました。", "薬を塗ったら、しみました。"}, {"消毒したらしみて痛がっていました。", "消毒したら、しみて痛がっていました。"}, {"先生に診てもらいました。", "先生に診てもらいました。"},
                {"田中さんに着替えてもらいました。", "田中さんに着替えてもらいました。"}, {"応接室にお連れしてください。", "利用者さんを応接室にお連れしてください。"}, {"母をトイレにお連れしてください。", "母をトイレにお連れしてください。"}, {"薬を塗ったらしい。", "薬を塗ったらしい。"},
                {"夕食後の薬は飲まれず。", "利用者さんが夕食後の薬は飲まれず。"}, {"眠前薬は服用されず。", "利用者さんが眠前薬は服用されず。"},
                {"昼の薬は飲まれず、残っています。", "昼の薬は飲まれず、残っています。"}, {"夕食後の薬は飲まれず、床に落ちていました。", "夕食後の薬は飲まれず、床に落ちていました。"}, {"夕食後のお薬は飲まれました。", "利用者さんが夕食後のお薬は飲まれました。"},
                {"入浴を勧めるも協力得られず。", "利用者さんに入浴を勧めるも協力得られず。"}, {"田中さんに入浴を勧めるも拒否。", "田中さんに入浴を勧めるも拒否。"},
                {"私は薬を飲まず、寝ました。", "私は薬を飲まず、寝ました。"},
        }) eq(SourceWords.ja(p[0]), p[1], "everyday " + p[0]);
        // the cold of a winter morning (Nagano) is not the sting of a wound
        for (String[] p : new String[][]{{"おしっこをするとしみるそうです。", "しみ=xót"}, {"シャンプーが目にしみる。", "しみ=xót"}, {"心にしみる話ですね。", ""}, {"今朝はしみるね。", "しみる=lạnh buốt"}}) {
            StringBuilder b = new StringBuilder();
            for (Glossary.Term h : FixedTerms.add("ja", "vi", p[0], new ArrayList<>(java.util.Collections.singletonList(Glossary.Term.hint("しみる", "lạnh buốt"))))) b.append(b.length() == 0 ? "" : " ").append(h.source).append('=').append(h.target);
            eq(b.toString(), p[1], "stinging " + p[0]);
        }
    }

    /** staff talk and care equipment read on PLaMo 8B and on the phone's own model (2026-12-31): who does what (Em ơi, chị ...; Chị ơi, chị ..., em ...), who a colleague is told about, the names of things */
    private static void staffTalk1231() {
        for (String[] p : new String[][]{
                {"Em ơi, để mai em làm nhé.", "Em ơi, ngày mai em hãy làm nhé."}, {"Em ơi, để mai em làm cũng được nhé.", "Em ơi, ngày mai em làm cũng được nhé."},
                {"Em ơi, mai em làm cũng được nhé.", "Em ơi, ngày mai em làm cũng được nhé."}, {"Em ơi, lấy cho chị cái khăn.", "Em ơi, lấy cho tôi cái khăn."},
                {"Em ơi, lấy cho chị cái khăn nhé.", "Em ơi, lấy cho tôi cái khăn nhé."}, {"Em ơi, anh đưa bà ra vườn nhé.", "Em ơi, tôi sẽ đưa bà ra vườn nhé."},
                {"Em ơi, chị đi lấy thuốc cho bà nhé.", "Em ơi, tôi sẽ đi lấy thuốc cho bà nhé."}, {"Em ơi, chị nhờ em chút.", "Em ơi, tôi nhờ em chút."},
                {"Em ơi, chị nhờ em trông bà một lát nhé.", "Em ơi, tôi nhờ em trông bà một lát nhé."}, {"Em ơi, chị bận quá, em làm giúp chị nhé.", "Em ơi, tôi bận quá, em hãy làm giúp tôi nhé."},
                {"Em ơi, chị đang bận, em ra xem bà thế nào nhé.", "Em ơi, tôi đang bận, em hãy ra xem bà thế nào nhé."}, {"Em ơi, chị về trước đây.", "Em ơi, tôi về trước đây."},
                {"Em ơi, chị không hiểu, em nói lại đi.", "Em ơi, tôi không hiểu, em hãy nói lại đi."}, {"Em ơi, chị không nâng được bà, giúp chị với.", "Em ơi, tôi không nâng được bà, hãy giúp tôi."},
                {"Em ơi, em gọi chị Lan giúp chị nhé.", "Em ơi, em hãy gọi chị Lan giúp tôi nhé."}, {"Chị ơi, chị nghỉ đi, để em làm cho.", "Chị ơi, chị hãy nghỉ nhé. Tôi sẽ làm."},
                {"Con đẩy xe cho bà nhé.", "Con sẽ đẩy xe lăn cho bà nhé."}, {"Tôi xin lỗi bà.", "Tôi xin lỗi ạ."}, {"Con xin lỗi bà ạ.", "Tôi xin lỗi ạ."},
                {"Bà ăn xong rồi mình đi nhé.", "Bà hãy ăn xong rồi chúng ta đi nhé."}, {"Lan ơi, em đưa bà vào phòng nhé.", "Lan ơi, em hãy đưa bà vào phòng nhé."},
                {"Chị ơi, chị qua xem bà giúp em với.", "Chị ơi, chị hãy đến xem bà thế nào nhé."}, {"Chị ơi, chị giữ bà, em lấy xe lăn.", "Chị ơi, chị hãy giữ bà nhé. Tôi sẽ đi lấy xe lăn."},
                {"Chị ơi, chị qua xem bà một chút được không ạ?", "Chị ơi, chị hãy đến xem bà thế nào nhé."}, {"Bà ăn xong rồi chúng ta cùng đi nhé.", "Bà hãy ăn xong rồi chúng ta cùng đi nhé."},
                {"Em ơi, chị đi lấy thuốc cho bà.", "Em ơi, tôi đi lấy thuốc cho bà."}, {"Em ơi, chị đi lấy thuốc cho bà đây.", "Em ơi, tôi đi lấy thuốc cho bà đây."},
                {"Em ơi, chị thay tã cho bà nhé.", "Em ơi, tôi sẽ thay tã cho bà nhé."}, {"Em ơi, chị ra ngoài một lát nhé.", "Em ơi, tôi sẽ ra ngoài một lát nhé."},
                {"Em ơi, chị đi ăn trưa nhé.", "Em ơi, tôi sẽ đi ăn trưa nhé."}, {"Em ơi, chị đi trước nhé.", "Em ơi, tôi sẽ đi trước nhé."}, {"Em ơi, chị về đây.", "Em ơi, tôi về đây."},
                {"Em ơi, để chị làm cho.", "Em ơi, tôi sẽ làm cho."}, {"Em ơi, để chị đưa bà đi vệ sinh.", "Em ơi, tôi sẽ đưa bà đi vệ sinh."}, {"Em ơi, để đó chị làm.", "Em ơi, cứ để việc đó cho tôi."},
                {"Em ơi, đợi chị một chút.", "Em ơi, đợi tôi một chút."}, {"Em ơi, chờ chị với.", "Em ơi, hãy chờ tôi."}, {"Em ơi, đưa chị cái kéo.", "Em ơi, đưa tôi cái kéo."},
                {"Em ơi, đưa cho chị cái kéo nhé.", "Em ơi, đưa cho tôi cái kéo nhé."}, {"Em ơi, nói cho chị biết nhé.", "Em ơi, nói cho tôi biết nhé."},
                {"Em ơi, xong thì gọi chị nhé.", "Em ơi, xong thì gọi tôi nhé."}, {"Em ơi, có gì thì báo chị nhé.", "Em ơi, có gì thì báo tôi nhé."}, {"Em ơi, đi với chị.", "Em ơi, đi với tôi."},
                {"Em ơi, ra đây với chị một chút.", "Em ơi, ra đây với tôi một chút."}, {"Em ơi, lại đây giúp chị nâng bà lên.", "Em ơi, hãy đến đây giúp tôi nâng bà lên."},
                {"Em ơi, chị cần em giúp.", "Em ơi, tôi cần em giúp."}, {"Em ơi, chị chỉ cho em cách đo huyết áp nhé.", "Em ơi, tôi chỉ cho em cách đo huyết áp nhé."},
                {"Em ơi, chị làm trước, em xem nhé.", "Em ơi, tôi làm trước, em hãy xem nhé."}, {"Em ơi, chị đo huyết áp, em ghi lại nhé.", "Em ơi, tôi đo huyết áp, em hãy ghi lại nhé."},
                {"Em ơi, chị đỡ bên này, em đỡ bên kia nhé.", "Em ơi, tôi đỡ bên này, em hãy đỡ bên kia nhé."},
                {"Em ơi, chị bị đau lưng, em nâng giúp chị nhé.", "Em ơi, tôi bị đau lưng, em hãy nâng giúp tôi nhé."}, {"Em ơi, chị gọi bác sĩ rồi.", "Em ơi, tôi đã gọi bác sĩ rồi."},
                {"Em ơi, chị cho bà uống thuốc rồi nhé.", "Em ơi, tôi đã cho bà uống thuốc rồi nhé."}, {"Em ơi, chị chưa cho bà uống thuốc.", "Em ơi, tôi vẫn chưa cho bà uống thuốc."},
                {"Em ơi, chị xin lỗi nhé.", "Em ơi, tôi xin lỗi nhé."}, {"Em ơi, chị cảm ơn em nhiều.", "Em ơi, tôi cảm ơn em nhiều."},
                {"Em ơi, chị hỏi em cái này được không?", "Em ơi, tôi hỏi em cái này được không?"}, {"Em ơi, anh lấy xe lăn nhé.", "Em ơi, tôi sẽ đi lấy xe lăn nhé."},
                {"Em ơi, anh trông ông cho, em đi ăn đi.", "Em ơi, tôi trông ông cho, em hãy đi ăn đi."}, {"Em ơi, chị y tá đến chưa?", "Em ơi, chị y tá đến chưa?"},
                {"Em ơi, chị trực đêm nay, em về nghỉ đi.", "Em ơi, tôi trực đêm nay, em hãy về nghỉ đi."}, {"Em ơi, tối nay chị trực thay em nhé.", "Em ơi, tối nay tôi trực thay em nhé."},
                {"Em ơi, mai chị nghỉ, em làm thay chị nhé.", "Em ơi, ngày mai tôi nghỉ, em hãy làm thay tôi nhé."}, {"Em ơi, sáng mai chị đưa bà đi khám nhé.", "Em ơi, sáng mai tôi sẽ đưa bà đi khám nhé."},
                {"Lan ơi, chị đi lấy thuốc nhé.", "Lan ơi, tôi sẽ đi lấy thuốc nhé."}, {"Lan ơi, để chị làm cho.", "Lan ơi, tôi sẽ làm cho."}, {"Lan ơi, chờ chị một chút.", "Lan ơi, chờ tôi một chút."},
                {"Chị ơi, chị giúp em thay ga giường nhé.", "Chị ơi, chị hãy giúp em thay ga trải giường nhé."}, {"Chị phụ em đẩy xe lăn lên xe nhé.", "Chị hãy giúp em đẩy xe lăn lên xe nhé."},
                {"Chị ơi, chị ra xem ông giúp em với.", "Chị ơi, chị hãy đến xem ông thế nào nhé."},
                {"Chị ơi, chị trông bà giúp em, em đi gọi bác sĩ.", "Chị ơi, chị hãy trông bà giúp em nhé. Tôi sẽ đi gọi bác sĩ."},
                {"Chị ơi, chị giữ tay bà, em tiêm nhé.", "Chị ơi, chị hãy giữ tay bà nhé. Tôi sẽ tiêm."},
                {"Chị ơi, chị đẩy ông vào phòng tắm trước, em chuẩn bị quần áo.", "Chị ơi, chị hãy đẩy xe lăn đưa ông vào phòng tắm trước nhé. Tôi sẽ chuẩn bị quần áo."},
                {"Bà mặc áo xong rồi mình ra vườn nhé.", "Bà hãy mặc áo xong rồi chúng ta ra vườn nhé."}, {"Ông uống thuốc xong rồi mình đi ngủ nhé.", "Ông hãy uống thuốc xong rồi chúng ta đi ngủ nhé."},
                {"Mình đi thôi bà.", "Chúng ta đi thôi."}, {"Nhớ uống thuốc nhé.", "Đừng quên uống thuốc nhé."}, {"Bà nhớ uống thuốc nhé.", "Bà đừng quên uống thuốc nhé."},
                {"Em nhớ khóa cửa nhé.", "Em đừng quên khóa cửa nhé."}, {"Nhớ rửa tay trước khi ăn nhé.", "Đừng quên rửa tay trước khi ăn nhé."}, {"Chị nhớ ghi lại nhé.", "Chị đừng quên ghi lại nhé."},
                {"Nhớ gọi cho tôi nhé.", "Đừng quên gọi cho tôi nhé."}, {"Em nhớ đo huyết áp cho bà nhé.", "Em đừng quên đo huyết áp cho bà nhé."},
                {"Nhớ lấy thuốc cho ông nhé.", "Đừng quên lấy thuốc cho ông nhé."}, {"Em nhớ lấy nước tiểu của ông nhé.", "Em đừng quên lấy nước tiểu của ông nhé."},
                {"Em nhớ đến sớm nhé.", "Em đừng quên đến sớm nhé."}, {"Để con đẩy xe cho ông.", "Em sẽ đẩy xe lăn cho ông."},
                {"Chị ơi, chị đo huyết áp, em ghi lại nhé.", "Chị ơi, chị hãy đo huyết áp nhé. Tôi sẽ ghi lại."},
                {"Chị ơi, chị lau người cho bà, em thay ga giường nhé.", "Chị ơi, chị hãy lau người cho bà nhé. Tôi sẽ thay ga trải giường."},
                {"Chị ơi, chị cho ông ăn, em chuẩn bị thuốc.", "Chị ơi, chị hãy cho ông ăn nhé. Tôi sẽ chuẩn bị thuốc."},
                {"Chị ơi, chị nâng bên trái, em nâng bên phải nhé.", "Chị ơi, chị hãy nâng bên trái nhé. Tôi sẽ nâng bên phải."},
                {"Anh ơi, anh bế phần trên, em bế phần dưới.", "Anh ơi, anh hãy bế phần trên nhé. Tôi sẽ bế phần dưới."},
                {"Chị ơi, chị nghỉ trước đi, em làm cho.", "Chị ơi, chị hãy nghỉ trước nhé. Tôi sẽ làm."}, {"Đưa em cái bấm móng tay.", "Hãy đưa cho tôi cái bấm móng tay."},
                {"Nhớ khóa xe lăn lại nhé.", "Đừng quên khóa xe lăn lại nhé."}, {"Bà nhớ chống gậy nhé.", "Bà đừng quên chống gậy nhé."}, {"Bà nhớ đeo kính nhé.", "Bà đừng quên đeo kính nhé."},
                {"Em nhớ khóa xe lăn nhé.", "Em đừng quên khóa xe lăn nhé."}, {"Em ơi, em tháo tã cho bà nhé.", "Em ơi, em hãy tháo tã cho bà nhé."},
                {"Em ơi, chị đổ bô rồi nhé.", "Em ơi, tôi đã đổ bô rồi nhé."}, {"Em ơi, em treo túi nước tiểu thấp xuống nhé.", "Em ơi, em hãy treo túi nước tiểu thấp xuống nhé."},
                {"Con tháo tã cho bà rồi ạ.", "Con đã tháo tã cho bà rồi ạ."}, {"Bà ngồi yên cho con cởi áo nhé.", "Bà hãy ngồi yên, tôi sẽ cởi áo nhé."},
                {"Em khóa xe lăn rồi ạ.", "Em đã khóa xe lăn rồi ạ."}, {"Em ơi, chị khóa cửa rồi.", "Em ơi, tôi đã khóa cửa rồi."}, {"Đưa em cái khăn.", "Hãy đưa cho tôi cái khăn."},
                {"Đưa tôi cái kéo.", "Hãy đưa cho tôi cái kéo."}, {"Đưa cho em cái ghế.", "Hãy đưa cho tôi cái ghế."}, {"Đưa em hộp găng tay.", "Hãy đưa cho tôi hộp găng tay."},
                {"Em đổ túi nước tiểu rồi ạ.", "Em đã đổ túi nước tiểu rồi ạ."}, {"Đưa tôi hộp găng tay.", "Hãy đưa cho tôi hộp găng tay."}, {"Đưa em cái ly.", "Hãy đưa cho tôi cái ly."},
                {"Đưa em cốc nước.", "Hãy đưa cho tôi một cốc nước."}, {"Đưa cho em cái điều khiển.", "Hãy đưa cho tôi cái điều khiển."}, {"Đưa con cái khăn.", "Hãy đưa cho tôi cái khăn."},
                {"Đưa em cốc nước với.", "Hãy đưa cho tôi một cốc nước với."}, {"Đưa em cái khăn được không?", "Hãy đưa cho tôi cái khăn ạ."}, {"Cho con cái khăn.", "Cho tôi cái khăn."},
                {"Đưa em đôi găng tay nhé.", "Hãy đưa cho tôi đôi găng tay nhé."}, {"Đưa em cái khăn được không ạ?", "Hãy đưa cho tôi cái khăn ạ."},
                {"Đưa tôi hộp thuốc được không?", "Hãy đưa cho tôi hộp thuốc ạ."}, {"Cho cháu cái ghế.", "Cho tôi cái ghế."}, {"Đưa em cái ghế đó được không?", "Hãy đưa cho tôi cái ghế đó ạ."},
                {"Cho con cái này.", "Cho tôi cái này."}
        }) eq(ViNormalizer.forViJa(p[0]), p[1], "staff talk " + p[0]);
        for (String[] p : new String[][]{
                {"vi", "ja", "Chị ơi, ông vừa ngã trong nhà vệ sinh.", "Chị ơi=すみません ông=おじいさん"}, {"vi", "ja", "Chị ơi, bà bảo là đau bụng từ sáng.", "Chị ơi=すみません bà=おばあさん"},
                {"vi", "ja", "Chị ơi, bà ăn được nửa bát cơm.", "Chị ơi=すみません bà=おばあさん"}, {"vi", "ja", "Chị ơi, ông cứ đòi về nhà.", "Chị ơi=すみません ông=おじいさん đòi về nhà=家に帰りたがる"},
                {"vi", "ja", "Anh ơi, ông gọi anh đó.", "Anh ơi=すみません ông=おじいさん"}, {"vi", "ja", "Chị ơi, ông tự rút ống ra rồi.", "Chị ơi=すみません ông=おじいさん ống=チューブ"},
                {"vi", "ja", "Chị ơi, ông ấy ngã rồi.", "Chị ơi=すみません ông ấy=おじいさん"}, {"vi", "ja", "Chị ơi, cụ bị sặc rồi.", "Chị ơi=すみません bị sặc=むせる cụ=利用者さん"},
                {"vi", "ja", "Chị ơi, ông vừa mới đi ngoài.", "Chị ơi=すみません đi ngoài=便が出る ông=おじいさん"}, {"vi", "ja", "Chị ơi, bà tiểu ra giường rồi.", "Chị ơi=すみません tiểu ra giường=ベッドでおしっこをする bà=おばあさん"},
                {"vi", "ja", "Chị ơi, bà không cho em đo huyết áp.", "Chị ơi=すみません không cho em đo huyết áp=血圧を測らせてくれません bà=おばあさん"},
                {"vi", "ja", "Chị ơi, ông ấy tự rút ống truyền rồi.", "Chị ơi=すみません ông ấy=おじいさん ống=チューブ"}, {"vi", "ja", "Chị ơi, con trai bà đến rồi ạ.", "Chị ơi=すみません con trai bà=息子さん bà=おばあさん"},
                {"vi", "ja", "Em ơi, bà đã ngủ chưa?", "Em ơi=ねえ bà=おばあさん"}, {"vi", "ja", "Chị ơi, bà cụ phòng 203 gọi.", "Chị ơi=すみません bà cụ=おばあさん"}, {"ne", "ja", "उहाँ शौचालयमा लड्नुभयो।", ""},
                {"ne", "ja", "उहाँलाई ज्वरो आयो।", "ज्वरो=熱"}, {"ne", "ja", "उहाँले राति सुत्नुभएन।", ""}, {"ne", "ja", "उहाँको हात सुन्निएको छ।", ""},
                {"ne", "ja", "उहाँको रक्तचाप धेरै छ।", ""}, {"ne", "ja", "हजुरबुबाले औषधि खानुभएको छैन।", "खानुभएको छैन=まだ飲んでいない हजुरबुबा=おじいさん"}, {"ne", "ja", "आमैलाई सास फेर्न गाह्रो भयो।", "आमैलाई=おばあさん"},
                {"ne", "ja", "उहाँले औषधि खानुभएको छैन।", "खानुभएको छैन=まだ飲んでいない"}, {"ne", "ja", "आमै लड्नुभयो।", "आमै=おばあさん"}, {"ne", "ja", "उहाँहरू लड्नुभयो।", ""},
                {"vi", "ja", "Em ơi, tôi sẽ đưa bà ra vườn nhé.", "Em ơi=ねえ bà=おばあさん"}, {"vi", "ja", "Chị ơi, chị hãy đỡ bà dậy nhé.", "Chị ơi=すみません đỡ bà dậy=おばあさんを起こす bà=おばあさん"},
                {"vi", "ja", "Chị ơi, ông không cho em thay tã.", "Chị ơi=すみません không cho em thay tã=おむつを替えさせてくれません ông=おじいさん"},
                {"vi", "ja", "Chị ơi, ông cụ vừa ngã trong nhà vệ sinh.", "Chị ơi=すみません ông cụ=おじいさん"}, {"vi", "ja", "Chị ơi, cụ ông vừa bị ngã trong nhà vệ sinh.", "Chị ơi=すみません cụ ông=おじいさん"},
                {"vi", "ja", "Em ơi, tôi trông ông cho, em hãy đi ăn đi.", "Em ơi=ねえ ông=おじいさん"}, {"vi", "ja", "Em ơi, sáng mai tôi sẽ đưa bà đi khám nhé.", "Em ơi=ねえ bà=おばあさん sáng mai=明日の朝"},
                {"vi", "ja", "Chị ơi, sáng mai bà đi khám ạ.", "Chị ơi=すみません bà=おばあさん sáng mai=明日の朝"}, {"vi", "ja", "Em ơi, sáng mai em đến sớm nhé.", "Em ơi=ねえ sáng mai=明日の朝"},
                {"vi", "ja", "Chị ơi, hãy giúp em tắm cho ông.", "Chị ơi=すみません tắm cho=お風呂に入れる ông=おじいさん"}, {"vi", "ja", "Bà uống hết nước rồi ạ.", ""},
                {"ne", "ja", "उहाँले दारी काट्नुभयो।", "दारी=ひげ"}, {"ne", "ja", "उहाँ होसमा हुनुहुन्न।", "होस=意識"},
                {"ne", "ja", "उहाँलाई होस छैन, एम्बुलेन्स बोलाउनुहोस्।", "होस=意識"}, {"ne", "ja", "उहाँले आफैँ नली थुत्नुभयो।", "नली=管 थुत्नुभयो=抜いた"},
                {"ne", "ja", "उहाँले मलाई टोक्नुभयो।", "टोक्नुभयो=噛む"}, {"ne", "ja", "कृपया उहाँलाई खाना नदिनुहोस्।", "खाना नदिनुहोस्=ご飯をあげないでください"},
                {"ne", "ja", "उहाँलाई पानी नदिनुहोस्, निल्न गाह्रो छ।", "निल्न गाह्रो=飲み込みにくい पानी नदिनुहोस्=水をあげないでください"}, {"ne", "ja", "पिसाबको थैली खाली गर्नुहोस्।", "पिसाबको थैली=尿バッグ"},
                {"ne", "ja", "पिसाबको थैली भरियो।", "पिसाबको थैली=尿バッグ"}, {"ne", "ja", "पिसाबको थैलीमा संक्रमण भएको छ।", "पिसाबको थैली=膀胱"},
                {"ne", "ja", "उहाँले डायपर थुत्नुभयो।", "थुत्नुभयो=引きはがした"}, {"ne", "ja", "उहाँले डायपर थुतेर फाल्नुभयो।", "थुतेर=引きはがして"},
                {"ne", "ja", "उहाँले मलाई टोक्न खोज्नुभयो।", "टोक्न खोज्नुभयो=噛みつこうとした"}, {"ne", "ja", "हजुरबाले डायपर थुत्नुभयो।", "थुत्नुभयो=引きはがした हजुरबा=おじいさん"},
                {"ne", "ja", "बाले डायपर आफैँ थुत्नुहुन्छ।", "थुत्नुहुन्छ=引きはがす बाले=おじいさん"}, {"ne", "ja", "पिसाबको थैली खाली हुँदैन।", "पिसाबको थैली=膀胱"}, {"ne", "ja", "बाले खाना खानुभयो।", "बाले=おじいさん"},
                {"ne", "ja", "बालाई ज्वरो आयो।", "बालाई=おじいさん ज्वरो=熱"}, {"ne", "ja", "बाको खुट्टा सुन्निएको छ।", "बाको=おじいさんの"},
                {"ne", "ja", "उहाँले पट्टी थुत्नुभयो।", "थुत्नुभयो=引きはがした पट्टी=包帯"}, {"ne", "ja", "उहाँले डायपर थुत्न खोज्नुभयो।", "थुत्न खोज्नुभयो=引きはがそうとする"},
                {"vi", "ja", "Hãy đổ túi nước tiểu.", "đổ túi nước tiểu=尿バッグの中身を捨てる"}, {"vi", "ja", "Túi nước tiểu đầy rồi.", "Túi nước tiểu=尿バッグ"},
                {"vi", "ja", "Em sẽ treo túi nước tiểu thấp xuống nhé.", "túi nước tiểu=尿バッグ"}, {"ja", "ne", "尿バッグを空にしてください。", "尿バッグ=पिसाबको ब्याग"}, {"ja", "ne", "蓄尿バッグがいっぱいです。", "蓄尿バッグ=पिसाबको ब्याग"},
                {"ja", "vi", "蓄尿バッグがいっぱいです。", "蓄尿バッグ=túi nước tiểu"}, {"ja", "vi", "ウロバッグを交換してください。", "ウロバッグ=túi nước tiểu"}, {"ja", "vi", "尿バッグは膀胱より低い位置につるしてください。", "尿バッグ=túi nước tiểu 膀胱=bàng quang"},
                {"ja", "ne", "尿バッグを床に置かないでください。", "尿バッグ=पिसाबको ब्याग 置かないでください=राख्नु हुँदैन"}, {"ne", "ja", "सलाइनको सुई फुस्कियो।", "फुस्कियो=抜けた सलाइन=点滴"},
                {"ne", "ja", "नेबुलाइजर लगाउने समय भयो।", "नेबुलाइजर=吸入器"}, {"ne", "ja", "सक्सन मेसिन ल्याउनुहोस्।", "सक्सन मेसिन=吸引器"}, {"ne", "ja", "कफ सक्सन गरिदिनुहोस्।", "कफ=痰 सक्सन=吸引"},
                {"ne", "ja", "हावा भर्ने गद्दा बिग्रियो।", "हावा भर्ने गद्दा=エアマット"}, {"ne", "ja", "बेडप्यान ल्याइदिनुहोस्।", "बेडप्यान=差し込み便器"}, {"ne", "ja", "कोपरा ल्याउनुहोस्।", "कोपरा=差し込み便器"},
                {"ne", "ja", "थाली उठाउनुहोस्।", "उठाउनुहोस्=下げてください थाली=お皿"}, {"ne", "ja", "लिफ्टले सार्नुहोस्।", "लिफ्ट=リフト"}, {"ne", "ja", "नेलकटर दिनुहोस्।", "नेलकटर दिनुहोस्=爪切りを渡してください"},
                {"ne", "ja", "रेजर कहाँ छ?", "रेजर=かみそり"}, {"ne", "ja", "पेटको नलीबाट खाना दिनुहोस्।", "नलीबाट खाना=管から栄養 पेटको नली=胃ろう"}, {"ne", "ja", "नाकको नली फुस्कियो।", "नली=管 फुस्कियो=抜けた"},
                {"ne", "ja", "एसी कम गर्नुहोस्।", "एसी कम गर्नुहोस्=エアコンを弱くしてください"}, {"ne", "ja", "सेन्सर म्याट बिछ्याउनुहोस्।", "सेन्सर म्याट=センサーマット"},
                {"vi", "ja", "Chai truyền sắp hết rồi.", "Chai truyền=点滴"}, {"vi", "ja", "Kim truyền bị tuột rồi.", "Kim truyền=点滴の針"}, {"vi", "ja", "Bấm chuông nhé.", "chuông=ナースコール"},
                {"vi", "ja", "Để chuông gọi vào tay bà nhé.", "chuông gọi=ナースコール vào tay=手元に"}, {"vi", "ja", "Ông chống gậy đi nhé.", "chống gậy đi=杖をついて歩いてください chống gậy đi=杖をついて歩く"},
                {"vi", "ja", "Để ghế bô cạnh giường.", "ghế bô=ポータブルトイレ"}, {"vi", "ja", "Hãy lấy bô cho bà.", "bô=便器"}, {"vi", "ja", "Kẹp ngón tay đo oxy nhé.", "Kẹp ngón tay=指にはさんで"},
                {"vi", "ja", "Dao cạo ở đâu?", "Dao cạo=かみそり"}, {"vi", "ja", "Cho ăn qua ống thông dạ dày.", "Cho ăn qua ống thông=管から栄養を入れる"}, {"vi", "ja", "Đẩy xe thuốc lại đây.", "xe thuốc=薬のカート"},
                {"vi", "ja", "Hãy thay miếng lót đi.", "miếng lót=パッド"}, {"vi", "ja", "Khóa bánh xe lăn lại.", "Khóa bánh xe lăn lại=車椅子のブレーキをかける"},
                {"ja", "ne", "酸素ボンベが空になりました。", "酸素ボンベ=अक्सिजनको सिलिन्डर"}, {"ja", "vi", "酸素ボンベが空になりました。", "酸素ボンベ=bình oxy"}, {"ja", "ne", "貼り薬を貼り替えてください。", "貼り替えて=फेर्नु"},
                {"ja", "vi", "貼り薬を貼り替えてください。", "貼り薬=miếng dán thuốc"}, {"ja", "ne", "お膳を片付けてください。", "お膳を片付けて=खानाको ट्रे उठाउनु"}, {"ja", "vi", "お膳を片付けてください。", "お膳=khay cơm"},
                {"ja", "vi", "ひげそりはどこですか。", "ひげそりはどこ=dao cạo râu ở đâu"}, {"ja", "vi", "エアコンを弱くしてください。", "エアコンを弱くして=giảm điều hòa xuống"}, {"ne", "ja", "नेबुलाइजर ल्याउनुहोस्।", "नेबुलाइजर=吸入器"},
                {"ne", "ja", "दिनको दुई पटक नेबुलाइजर लगाउनुहोस्।", "दुई पटक=2回 नेबुलाइजर=吸入器"}, {"ne", "ja", "हावा भर्ने गद्दामा हावा छैन।", "हावा भर्ने गद्दा=エアマット"},
                {"ne", "ja", "थाली कहाँ राखूँ?", "थाली=お皿"}, {"ne", "ja", "रेजरले दारी काट्नुहोस्।", "दारी=ひげ रेजर=かみそり"}, {"ne", "ja", "सेन्सर म्याट बिग्रियो।", "सेन्सर म्याट=センサーマット"},
                {"ne", "ja", "पिसाबको थैलीमा पत्थरी भयो।", "पिसाबको थैली=膀胱 पत्थरी=結石"}, {"ne", "ja", "उहाँले ब्यान्डेज थुत्नुभयो।", "थुत्नुभयो=引きはがした"},
                {"ne", "ja", "डायपर नथुत्नुहोस्।", "नथुत्नुहोस्=引きはがさないでください"}, {"ne", "ja", "उहाँ जहिले पनि डायपर थुत्नुहुन्छ।", "थुत्नुहुन्छ=引きはがす"},
                {"ne", "ja", "उहाँले पट्टी थुतेर फाल्नुभयो।", "थुतेर=引きはがして पट्टी=包帯"}, {"ne", "ja", "ट्युब फुस्कियो।", "फुस्कियो=抜けた"},
                {"ne", "ja", "नली फुस्किएको छैन।", "नली=管 फुस्किएको छैन=抜けていない"}, {"ne", "ja", "नली फुस्किन सक्छ, ध्यान दिनुहोस्।", "नली=管 फुस्किन=抜ける"},
                {"ne", "ja", "हिटर अलि कम गर्नुहोस्।", "हिटर अलि कम गर्नुहोस्=暖房を弱くしてください"}, {"ne", "ja", "पंखा कम गर्नुहोस्।", "पंखा कम गर्नुहोस्=扇風機を弱くしてください"},
                {"ne", "ja", "लिफ्टले उहाँलाई सार्नुहोस्।", "लिफ्ट=リフト"}, {"ne", "ja", "पेटको नली सफा गर्नुहोस्।", "पेटको नली=胃ろう"}, {"ne", "ja", "मेरो बा बिरामी हुनुहुन्छ।", "बा=父"},
                {"ne", "ja", "बा बिरामी भएकोले मलाई छुट्टी चाहिन्छ।", "बा=父"}, {"ne", "ja", "बाको प्रेसर नाप्नुहोस्।", "प्रेसर=血圧 बाको=おじいさんの"}, {"ne", "ja", "तपाईंको बा कहाँ बस्नुहुन्छ?", "बा=お父さん"},
                {"ne", "ja", "उहाँ सधैं मलाई टोक्न खोज्नुहुन्छ।", "टोक्न खोज्नुहुन्छ=噛みつこうとする"}, {"vi", "ja", "Chai truyền còn bao nhiêu?", "Chai truyền=点滴"},
                {"vi", "ja", "Kim truyền bị lệch rồi.", "Kim truyền=点滴の針"}, {"vi", "ja", "Có gì thì bà bấm chuông nhé.", "chuông=ナースコール"},
                {"vi", "ja", "Bà bấm chuông nãy giờ rồi.", "nãy giờ=さっきからずっと chuông=ナースコール"}, {"vi", "ja", "Bà không với tới chuông gọi.", "chuông gọi=ナースコール không với tới=手が届かない"},
                {"vi", "ja", "Bà chống gậy vào.", "chống gậy vào=杖をついてください"}, {"vi", "ja", "Ông không chống gậy nên bị ngã.", "chống gậy=杖をつく"}, {"vi", "ja", "Ông quên chống gậy.", "chống gậy=杖をつく"},
                {"vi", "ja", "Đỡ bà ngồi lên ghế bô nhé.", "ghế bô=ポータブルトイレ"}, {"vi", "ja", "Hãy đổ bô.", "bô=便器"}, {"vi", "ja", "Bà muốn đi bô.", "đi bô=ポータブルトイレを使う"},
                {"vi", "ja", "Miếng lót ướt rồi.", "Miếng lót=パッド ướt=濡れる"}, {"vi", "ja", "Thay miếng lót cho bà nhé.", "miếng lót=パッド"}, {"vi", "ja", "Dao cạo để ở phòng tắm.", "Dao cạo=かみそり"},
                {"vi", "ja", "Đẩy xe thuốc sang phòng 205.", "xe thuốc=薬のカート"}, {"vi", "ja", "Đừng quên khóa xe lăn lại nhé.", "khóa xe lăn lại=車椅子のブレーキをかける"},
                {"vi", "ja", "Kẹp ngón tay để đo oxy nhé.", "Kẹp ngón tay=指にはさんで"}, {"vi", "ja", "Đổ túi nước tiểu rồi.", "Đổ túi nước tiểu=尿バッグの中身を捨てた"},
                {"vi", "ja", "Đừng để túi nước tiểu dưới sàn.", "dưới sàn=床に túi nước tiểu=尿バッグ"}, {"vi", "ja", "Cửa kẹp ngón tay, đau quá.", "Cửa kẹp ngón tay=ドアに指をはさんだ"},
                {"ja", "ne", "酸素ボンベの残りを確認してください。", "酸素ボンベ=अक्सिजनको सिलिन्डर"}, {"ja", "vi", "酸素ボンベの残りを確認してください。", "酸素ボンベ=bình oxy"}, {"ja", "ne", "お膳を運んでください。", "お膳=खानाको ट्रे"},
                {"ja", "vi", "お膳を運んでください。", "お膳=khay cơm"}, {"ja", "ne", "お膳を片付けてください。", "お膳を片付けて=खानाको ट्रे उठाउनु"}, {"ja", "vi", "貼り薬を胸に貼ってください。", "貼り薬=miếng dán thuốc"},
                {"ja", "ne", "湿布を貼り替えてください。", "湿布=दुखाइ कम गर्ने प्याच 貼り替えて=फेर्नु"}, {"ja", "vi", "暖房を少し弱くしてください。", "暖房を少し弱くして=giảm máy sưởi xuống"},
                {"ja", "vi", "扇風機を弱くしてください。", "扇風機を弱くして=vặn nhỏ quạt lại"}, {"ne", "ja", "पट्टी नथुत्नुहोस्।", "नथुत्नुहोस्=引きはがさないでください पट्टी=包帯"},
                {"ne", "ja", "डायपर आफैँ नथुत्नुहोस्।", "नथुत्नुहोस्=引きはがさないでください"}, {"ne", "ja", "लुगा फुस्कियो।", "फुस्कियो=脱げた"}, {"ne", "ja", "जुत्ता फुस्कियो।", "फुस्कियो=脱げた"},
                {"ne", "ja", "मेरो बाको खुट्टा दुख्छ।", "बाको=父の"}, {"ne", "ja", "तपाईंको बालाई भेट्न चाहन्छु।", "बालाई=お父さん"}, {"ne", "ja", "आमा र बा दुवै आउनुभयो।", "आमा र बा=両親"},
                {"ne", "ja", "बाले मलाई टोक्न खोज्नुभयो।", "टोक्न खोज्नुभयो=噛みつこうとした बाले=おじいさん"}, {"ne", "ja", "उहाँले नर्सलाई टोक्न खोज्यो।", "टोक्न खोज्यो=噛みつこうとした"},
                {"vi", "ja", "Bà với không tới cái cốc.", "với không tới=手が届かない"}, {"vi", "ja", "Bà đi bô xong rồi.", "đi bô=ポータブルトイレを使う"}, {"vi", "ja", "Bà ngã dưới sàn.", "dưới sàn=床に"},
                {"vi", "ja", "Nước đổ dưới sàn.", "dưới sàn=床に"}, {"vi", "ja", "Bà nằm dưới sàn nhà.", "nằm dưới sàn nhà=床の上に倒れて"}, {"vi", "ja", "Ông bị cửa kẹp tay.", "cửa kẹp tay=ドアに指をはさんだ"},
                {"vi", "ja", "Cẩn thận cửa kẹp tay.", "cửa kẹp tay=ドアに指をはさまないように"}, {"ja", "ne", "エアコンをもう少し弱くしてください。", "もう少し弱くして=अझ अलि कम गर्नु"},
                {"ja", "vi", "エアコンをもう少し弱くしてください。", "エアコンをもう少し弱くして=giảm điều hòa xuống"}, {"ja", "vi", "ストーブを弱くしてください。", "ストーブを弱くして=giảm máy sưởi xuống"},
                {"ne", "ja", "एसी अलि कम गरिदिनुहोस्।", "एसी अलि कम गरिदिनुहोस्=エアコンを弱くしてください"}, {"ne", "ja", "खाना सकियो, ट्रे उठाउनुहोस्।", "उठाउनुहोस्=下げてください"},
                {"ne", "ja", "भाँडा उठाउनुहोस्।", "उठाउनुहोस्=下げてください"}, {"ne", "ja", "मेरो आमाबा नेपालमा हुनुहुन्छ।", "आमाबा=両親"},
                {"vi", "ja", "Ông chống gậy mà đi nhé.", "chống gậy mà đi=杖をついて歩いてください chống gậy mà đi=杖をついて歩く"}, {"vi", "ja", "Bà chống gậy vào nhé.", "chống gậy vào=杖をついてください"},
                {"vi", "ja", "Cẩn thận kẻo cửa kẹp tay.", "cửa kẹp tay=ドアに指をはさまないように"}, {"vi", "ja", "Đặt chuông vào tay bà nhé.", "vào tay=手元に"}, {"ja", "vi", "ひげそりを貸してください。", "ひげそり=dao cạo râu"},
                {"ja", "ne", "暖房をもう少し弱くしてください。", "もう少し弱くして=अझ अलि कम गर्नु"}, {"ja", "vi", "くしを渡してください。", "くしを=lược"}, {"ja", "ne", "体重計を渡してください。", "体重計=तौल नाप्ने मेसिन"},
                {"ja", "vi", "体重計を渡してください。", "体重計=cái cân"}, {"vi", "ja", "Ông chống gậy đi từ từ nhé.", "chống gậy đi=杖をついて歩いてください chống gậy đi=杖をついて歩く"},
                {"vi", "ja", "Em ơi, tôi đã đổ bô rồi nhé.", "Em ơi=ねえ bô=便器"}, {"vi", "ja", "Em ơi, em hãy treo túi nước tiểu thấp xuống nhé.", "Em ơi=ねえ túi nước tiểu=尿バッグ"},
                {"vi", "ja", "Chị ơi, chị cởi áo cho ông nhé.", "Chị ơi=すみません ông=おじいさん cởi áo cho=服を脱がせる"}, {"ja", "vi", "ほうきを渡してください。", "ほうき=cây chổi"},
                {"ja", "ne", "体重計に乗ってください。", "体重計に乗って=तौल नाप्ने मेसिनमा उभिनु"}, {"ja", "vi", "体重計に乗ってください。", "体重計=cái cân"}, {"ja", "ne", "体重計はどこですか。", "体重計=तौल नाप्ने मेसिन"},
                {"ja", "vi", "くしで髪をとかしてください。", "くしで=lược"}, {"ja", "vi", "尿バッグを空にしないでください。", "空にしないで=đừng xả túi nước tiểu 尿バッグ=túi nước tiểu"},
                {"ja", "vi", "今は尿バッグは空にしないでください。", "空にしないで=đừng xả túi nước tiểu 尿バッグ=túi nước tiểu"}, {"ja", "ne", "尿バッグはまだ空にしないでください。", "まだ=अहिले 尿バッグ=पिसाबको ब्याग"},
                {"vi", "ja", "Bà nằm dưới sàn.", "nằm dưới sàn=床の上に倒れて"}, {"vi", "ja", "Chị ơi, bà nằm dưới sàn.", "Chị ơi=すみません nằm dưới sàn=床の上に倒れて bà=おばあさん"}, {"ne", "ja", "सक्सन गर्नुपर्छ।", "सक्सन=吸引"},
                {"ne", "ja", "नेलकटर कहाँ छ?", "नेलकटर=爪切り"}, {"ne", "ja", "उहाँको कफ धेरै छ।", "कफ=痰"}, {"ne", "ja", "कफ निस्कियो।", "कफ=痰"}, {"ne", "ja", "कफ थुक्नुहोस्।", "कफ=痰 थुक्नुहोस्=吐き出してください"},
                {"ne", "ja", "सुरुवाल फुस्कियो।", "फुस्कियो=脱げた सुरुवाल=ズボン"}, {"ne", "ja", "डायपर फुस्कियो।", "फुस्कियो=外れた"}, {"ne", "ja", "पट्टी फुस्कियो।", "पट्टी=包帯 फुस्कियो=外れた"},
                {"ne", "ja", "जुत्ता फुस्किएर लड्नुभयो।", "फुस्किएर=脱げて"}, {"ne", "ja", "ह्वीलचियरको चक्का फुस्कियो।", "फुस्कियो=外れた चक्का=車輪"},
                {"ne", "ja", "जुत्ता फुस्किन्छ, बाँध्नुहोस्।", "फुस्किन्छ=脱げる"}, {"ne", "ja", "कम्बल फुस्कियो।", "फुस्कियो=ずり落ちた"}, {"ne", "ja", "डायपर फुस्काउनुहोस्।", "फुस्काउनुहोस्=外してください"},
                {"ne", "ja", "बेल्ट फुस्काउनुहोस्।", "फुस्काउनुहोस्=外してください"}, {"ne", "ja", "जुत्ता फुस्किएर लड्न सक्नुहुन्छ।", "फुस्किएर=脱げて"}, {"ne", "ja", "मास्क फुस्किएको छैन।", "फुस्किएको छैन=外れていない"},
                {"ne", "ja", "चक्का फुस्किन सक्छ।", "फुस्किन=外れる चक्का=車輪"}, {"ne", "ja", "मास्क फुस्किएर सास फेर्न गाह्रो भयो।", "फुस्किएर=外れて"},
                {"ne", "ja", "कम्बल फुस्किएको छ, मिलाइदिनुहोस्।", "फुस्किएको छ=ずり落ちた"}, {"ne", "ja", "नक्कली दाँत फुस्किन्छ।", "फुस्किन्छ=外れる"},
                {"vi", "ja", "Đổ túi nước tiểu cho ông rồi.", "ông=おじいさん Đổ túi nước tiểu=尿バッグの中身を捨てた"}, {"vi", "ja", "Đổ túi nước tiểu chưa?", "Đổ túi nước tiểu=尿バッグの中身を捨てる"},
                {"vi", "ja", "Cho ăn qua ống thông mũi.", "Cho ăn qua ống thông=管から栄養を入れる"}, {"vi", "ja", "Hãy thoa thuốc cho ông.", "ông=おじいさん thoa thuốc=薬を塗る"},
                {"vi", "ja", "Hãy mặc áo cho ông.", "ông=おじいさん mặc áo cho=服を着せる"}, {"vi", "ja", "Thoa thuốc cho bà.", "Thoa thuốc=薬を塗る"}, {"vi", "ja", "Mặc áo cho ông nhé.", "ông=おじいさん Mặc áo cho=服を着せる"},
                {"vi", "ja", "Cởi áo cho ông nhé.", "ông=おじいさん Cởi áo cho=服を脱がせる"}, {"vi", "ja", "Đeo tất cho bà nhé.", "Đeo tất cho=靴下を履かせる"}, {"vi", "ja", "Mang tất cho bà nhé.", "Mang tất cho=靴下を履かせる"},
                {"vi", "ja", "Đi giày cho ông nhé.", "ông=おじいさん Đi giày cho=靴を履かせる"}, {"vi", "ja", "Đi giày cho ông giúp em.", "ông=おじいさん Đi giày cho=靴を履かせる"}, {"vi", "ja", "Hãy đưa cho tôi cái điều khiển.", "điều khiển=リモコン"},
                {"ne", "ja", "चक्का फुस्कियो।", "फुस्कियो=外れた चक्का=車輪"}, {"vi", "ja", "Đi dép cho bà nhé.", "Đi dép cho=スリッパを履かせる"},
                {"vi", "ja", "Chị đổ túi nước tiểu cho bà Hoa rồi.", "đổ túi nước tiểu=尿バッグの中身を捨てた bà Hoa=ホアさん"}, {"ne", "ja", "नेलकटर ल्याउनुहोस्।", "नेलकटर=爪切り"},
                {"vi", "ja", "Cái điều khiển tivi đâu rồi?", "điều khiển=リモコン"}, {"vi", "ja", "Bà uống bằng ống hút nhé.", "ống hút=ストロー"}, {"ne", "ja", "पिसाबको थैली सुन्निएको छ।", "पिसाबको थैली=膀胱"},
                {"ne", "ja", "एसीको तापक्रम कम गर्नुहोस्।", ""}, {"ne", "ja", "लिफ्टबाट तल जानुहोस्।", ""}, {"ne", "ja", "अहो बा, कति राम्रो!", ""}, {"vi", "ja", "Cụ ấy là một bô lão trong làng.", ""},
                {"vi", "ja", "Mua miếng lót giày.", ""}, {"ja", "vi", "体が弱くなりました。", ""}, {"ja", "ne", "お膳立てをお願いします。", ""}, {"vi", "ja", "Đây là nét đẹp hòa bình truyền thống.", ""},
                {"vi", "ja", "Cái chai truyền thống này đẹp quá.", ""}, {"vi", "ja", "Nút gọi thang máy ở đâu?", ""}, {"vi", "ja", "Có tiếng chuông gọi cửa.", ""}
        }) eq(hints(p[0], p[1], p[2]), p[3], "staff talk hints, " + p[0] + ">" + p[1] + " " + p[2]);
    }

    /** doses, and what the person in care is to be asked to do: made-up sentences read on the phone's own model and the public one (2026-12-31) */
    private static void doses1231() {
        for (String[] p : new String[][]{
                {"vi", "Cứ tám tiếng uống một viên.", "Cứ 8 tiếng uống một viên.", ""}, {"vi", "Cách tám tiếng uống một viên.", "Cứ 8 tiếng uống một viên.", ""},
                {"vi", "Cứ hai tiếng đổi tư thế cho bà một lần.", "Cứ 2 tiếng đổi tư thế cho bà một lần.", ""}, {"vi", "Hôm nay tiêm hai mươi tư đơn vị.", "Hôm nay sẽ tiêm 24 đơn vị.", "đơn vị=単位"},
                {"vi", "Tiêm mười hai đơn vị insulin trước bữa sáng.", "Sẽ tiêm 12 đơn vị insulin trước bữa sáng.", "đơn vị=単位"}, {"vi", "Tiêm tám đơn vị rồi ạ.", "Tiêm 8 đơn vị rồi ạ.", "đơn vị=単位"},
                {"vi", "Tiêm mười đơn vị chưa?", "Tiêm 10 đơn vị chưa?", "đơn vị=単位"}, {"vi", "Bác sĩ bảo tiêm tám đơn vị.", "Bác sĩ bảo tiêm 8 đơn vị.", "đơn vị=単位"},
                {"vi", "Đường huyết trên hai trăm năm mươi thì tiêm bốn đơn vị.", "Đường huyết trên 250 thì tiêm 4 đơn vị.", "đơn vị=単位 Đường huyết=血糖値"},
                {"vi", "Sáng mười đơn vị, tối sáu đơn vị.", "Buổi sáng 10 đơn vị, buổi tối 6 đơn vị.", "đơn vị=単位 Buổi sáng=朝"}, {"vi", "Mỗi bữa uống hai viên.", "Mỗi bữa ăn uống hai viên.", ""},
                {"vi", "Trước mỗi bữa uống hai viên.", "Trước mỗi bữa ăn uống hai viên.", "Trước mỗi bữa ăn=毎食前"},
                {"vi", "Giảm từ một viên xuống nửa viên.", "Sẽ giảm từ một viên xuống còn nửa viên thuốc.", "nửa viên=半錠"}, {"vi", "Cho bà uống năm mi li lít si rô.", "Hãy cho bà uống 5 ml si rô.", ""},
                {"vi", "Pha một gói với một trăm mi li nước.", "Pha một gói với 100 ml nước.", ""}, {"vi", "Cho ông uống mười xê xê.", "Hãy cho ông uống 10 cc.", ""},
                {"vi", "Viên này năm miligam.", "Viên này 5 mg.", ""}, {"vi", "Mỗi ngày uống năm mi li gam.", "Mỗi ngày uống 5 mg.", ""}, {"vi", "Dài năm mi li mét.", "Dài 5 mm.", ""},
                {"vi", "Vết loét dài ba xen ti mét.", "Vết loét dài 3 cm.", ""}, {"vi", "Vết thương rộng ba phân, sâu một phân.", "Vết thương rộng 3 cm, sâu 1 cm.", ""},
                {"vi", "Cho ông thở oxy hai lít một phút.", "Hãy cho ông thở oxy hai lít mỗi phút.", "oxy=酸素"}, {"vi", "Oxy hai lít rưỡi một phút.", "Oxy 2,5 lít mỗi phút.", "Oxy=酸素"},
                {"vi", "Hôm nay bà mới uống được tám trăm mi li.", "Hôm nay bà mới chỉ uống được 800 ml.", ""}, {"vi", "Bà mới đi được mười bước.", "Bà mới chỉ đi được mười bước.", ""},
                {"vi", "Nhỏ mỗi mắt hai giọt.", "Nhỏ hai giọt vào mỗi mắt.", ""}, {"vi", "Nhỏ mũi hai giọt mỗi bên.", "Nhỏ hai giọt vào mỗi bên mũi.", ""},
                {"vi", "Nhỏ tai phải ba giọt.", "Nhỏ ba giọt vào tai phải.", "tai=耳"}, {"vi", "Xịt mỗi bên mũi hai nhát.", "Xịt hai lần vào mỗi bên mũi.", ""},
                {"vi", "Xịt họng hai nhát.", "Xịt hai lần vào họng.", ""}, {"vi", "Quên uống thì không uống bù nhé.", "Quên uống thì đừng uống bù nhé.", "uống bù=忘れた分をまとめて飲む"},
                {"vi", "Đường huyết dưới bảy mươi thì cho uống nước đường.", "Đường huyết dưới 70 thì hãy cho uống nước pha đường.", "Đường huyết=血糖値"},
                {"vi", "Nếu đau thì cho uống thuốc giảm đau.", "Nếu đau thì hãy cho uống thuốc giảm đau.", ""}, {"vi", "Uống nửa gói thôi.", "Uống nửa gói thôi.", "nửa gói=半包"},
                {"vi", "Uống trong năm ngày rồi ngưng.", "Sẽ uống trong 5 ngày rồi ngưng.", ""}, {"vi", "Uống thuốc này lúc bụng đói.", "Uống thuốc này lúc bụng đói.", "lúc bụng đói=空腹時に"},
                {"vi", "Bà thích uống nước đường phèn.", "Bà thích uống nước đường phèn.", "đường phèn=氷砂糖"},
                {"ne", "बेलुका आठ युनिट इन्सुलिन लगाउनुहोस्।", "बेलुका इन्सुलिन आठ युनिट लगाउनुहोस्।", "लगाउनुहोस्=注射してください युनिट=単位"},
                {"ne", "आज चौबीस युनिट लगाउनुहोस्।", "आज 24 युनिट लगाउनुहोस्।", "युनिट=単位 लगाउनुहोस्=注射してください"},
                {"ne", "सुगर दुई सय पचासभन्दा माथि भए चार युनिट दिनुहोस्।", "सुगर 250भन्दा माथि भए चार युनिट दिनुहोस्।", "सुगर=血糖値 युनिट=単位 दिनुहोस्=注射してください"},
                {"ne", "सुगर सत्तरीभन्दा कम भए चिनीपानी दिनुहोस्।", "सुगर 70भन्दा कम भए चिनीपानी दिनुहोस्।", "सुगर=血糖値 चिनीपानी=砂糖水 दिनुहोस्=飲ませてください"},
                {"ne", "सुगर सत्तरीभन्दा कम भए चिनी हालेको पानी दिनुहोस्।", "सुगर 70भन्दा कम भए चिनी हालेको पानी दिनुहोस्।", "सुगर=血糖値"},
                {"ne", "बिहान इन्सुलिन छ युनिट दिएँ।", "बिहान इन्सुलिन 6 युनिट दिएँ।", "युनिट=単位 दिएँ=注射しました"}, {"ne", "हिजो चार युनिट लगाउनुभयो।", "हिजो चार युनिट लगाउनुभयो।", "युनिट=単位 लगाउनुभयो=注射しました"},
                {"ne", "कति युनिट लगाउने?", "कति युनिट लगाउने?", "युनिट=単位 लगाउने=注射する"}, {"ne", "तीन दिनको एक पटक खानुहोस्।", "तीन दिनको एक पटक खानुहोस्।", "खानुहोस्=飲んでください"},
                {"ne", "एक दिन बिराएर खानुहोस्।", "एक दिन बिराएर खानुहोस्।", "एक दिन बिराएर=1日おき खानुहोस्=飲んでください"},
                {"ne", "बिहान आधा, बेलुका डेढ चक्की।", "बिहान आधा चक्की, बेलुका डेढ चक्की।", "आधा चक्की=半錠 डेढ चक्की=1錠半"}, {"ne", "पाँच दिनसम्म खाएर रोक्नुहोस्।", "पाँच दिन औषधि खाएपछि रोक्नुहोस्।", ""},
                {"ne", "यो औषधि दुई हप्तालाई पुग्छ।", "यो औषधि दुई हप्ताको लागि पुग्छ।", ""}, {"ne", "अक्सिजन दुई लिटर बनाउनुहोस्।", "अक्सिजन दुई लिटर गर्नुहोस्।", "अक्सिजन=酸素"},
                {"ne", "अक्सिजन नब्बेभन्दा कम भए बोलाउनुहोस्।", "अक्सिजनको मात्रा 90भन्दा कम भएमा बोलाउनुहोस्।", ""}, {"ne", "दुखेको बेला मात्र खानुहोस्।", "दुखेको बेला मात्र औषधि खानुहोस्।", ""},
                {"ne", "ज्वरो आएको बेला मात्र एउटा खानुहोस्।", "ज्वरो आएको बेला मात्र एउटा औषधि खानुहोस्।", "ज्वरो=熱"}, {"ne", "खाना खाएको दुई घण्टापछि खानुहोस्।", "खाना खाएको दुई घण्टापछि औषधि खानुहोस्।", ""},
                {"ne", "खानुभन्दा आधा घण्टा अगाडि खानुहोस्।", "खाना खानुभन्दा आधा घण्टा अगाडि औषधि खानुहोस्।", ""},
                {"ne", "खाना खाएपछि तुरुन्तै खुवाउनुहोस्।", "खाना खाएपछि तुरुन्तै औषधि खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"}, {"ne", "प्याच फेर्नुहोस्।", "प्याच बदल्नुहोस्।", ""},
                {"ne", "आधा प्याकेट खुवाउनुहोस्।", "आधा प्याकेट खुवाउनुहोस्।", "आधा प्याकेट=半包 खुवाउनुहोस्=飲ませてください"},
                {"ne", "अक्सिजन नब्बेभन्दा कम भए दुई लिटर पुर्‍याउनुहोस्।", "अक्सिजनको मात्रा 90भन्दा कम भएमा दुई लिटर पुर्याउनुहोस्।", "अक्सिजन=酸素"},
                {"ne", "अक्सिजन 92 भन्दा तल भए तीन लिटरमा बढाउनुहोस्।", "अक्सिजनको मात्रा 92 भन्दा तल भएमा तीन लिटरमा बढाउनुहोस्।", "अक्सिजन=酸素"},
                {"ne", "अक्सिजन पन्चानब्बेभन्दा माथि भए एक लिटरमा घटाउनुहोस्।", "अक्सिजनको मात्रा 95भन्दा माथि भएमा घटाएर एक लिटरमा राख्नुहोस्।", "अक्सिजन=酸素"},
                {"ne", "अक्सिजन एक लिटरमा घटाउनुहोस्।", "अक्सिजन घटाएर एक लिटरमा राख्नुहोस्।", "अक्सिजन=酸素"}, {"ne", "डाक्टरले इन्सुलिन दस युनिटमा घटाउनुभयो।", "डाक्टरले इन्सुलिन दस युनिटसम्म घटाउनुभयो।", ""},
                {"ne", "अक्सिजन नब्बेभन्दा कम भए पनि सास फेर्न गाह्रो छैन।", "अक्सिजनको मात्रा 90भन्दा कम भए पनि सास फेर्न गाह्रो छैन।", ""},
                {"ne", "इन्सुलिन दुई युनिट घटाउनुहोस्।", "इन्सुलिन दुई युनिट घटाउनुहोस्।", "युनिट=単位"},
                {"ne", "सुगर सत्तरीभन्दा कम भए चिनी पानी दिनुहोस्।", "सुगर 70भन्दा कम भए चिनी पानी दिनुहोस्।", "सुगर=血糖値 चिनी पानी=砂糖水 दिनुहोस्=飲ませてください"},
                {"vi", "Giảm oxy xuống một lít.", "Sẽ giảm oxy xuống còn một lít.", "oxy=酸素"}, {"vi", "Giảm oxy còn một lít.", "Sẽ giảm oxy xuống còn một lít.", "oxy=酸素"},
                {"vi", "Giảm oxy đi một lít.", "Sẽ giảm oxy đi một lít.", "oxy=酸素"}, {"vi", "Giảm oxy từ ba lít xuống hai lít.", "Sẽ giảm oxy từ ba lít xuống còn hai lít.", "oxy=酸素"},
                {"vi", "Giảm thuốc còn hai viên.", "Sẽ giảm thuốc xuống còn hai viên.", ""}, {"vi", "Bác sĩ đã giảm insulin còn mười đơn vị.", "Bác sĩ đã giảm insulin xuống còn 10 đơn vị.", ""},
                {"vi", "Từ hôm nay thuốc giảm còn hai viên.", "Từ hôm nay thuốc giảm xuống còn hai viên.", ""}, {"vi", "Thuốc này giảm còn một viên mỗi ngày.", "Thuốc này giảm xuống còn một viên mỗi ngày.", ""},
                {"vi", "Tăng oxy lên ba lít.", "Sẽ tăng oxy lên ba lít.", "oxy=酸素"}, {"vi", "Tăng insulin thêm hai đơn vị.", "Sẽ tăng insulin thêm 2 đơn vị.", ""},
                {"vi", "Giảm một viên thuốc.", "Sẽ giảm một viên thuốc.", ""}, {"vi", "Nếu oxy trên chín mươi lăm thì giảm xuống một lít.", "Nếu oxy trên 95 thì hãy giảm xuống còn một lít.", "oxy=酸素"},
                {"vi", "Nếu đường huyết dưới một trăm thì giảm insulin hai đơn vị.", "Nếu đường huyết dưới 100 thì hãy giảm insulin 2 đơn vị.", "đường huyết=血糖値"},
                {"vi", "Giảm tốc độ truyền xuống bốn mươi ml một giờ.", "Sẽ giảm tốc độ truyền xuống còn 40 ml một giờ.", ""},
                {"vi", "Hôm qua giảm oxy xuống một lít rồi.", "Hôm qua giảm oxy xuống còn một lít rồi.", "oxy=酸素"}, {"vi", "Đã tăng oxy lên ba lít chưa?", "Đã tăng oxy lên ba lít chưa?", "oxy=酸素"},
                {"vi", "Tăng oxy lên ba lít được không?", "Tăng oxy lên ba lít được không?", "oxy=酸素"}, {"vi", "Nước tiểu giảm còn ba trăm ml.", "Nước tiểu giảm xuống còn 300 ml.", ""},
                {"ne", "हिजो अक्सिजन एक लिटरमा घटाइयो।", "हिजो अक्सिजन घटाएर एक लिटरमा राखियो।", "अक्सिजन=酸素"},
                {"ne", "डाक्टरले अक्सिजन दुई लिटरमा घटाउनुभयो।", "डाक्टरले अक्सिजन घटाएर दुई लिटरमा राख्नुभयो।", "अक्सिजन=酸素"},
                {"ne", "सुत्ने बेला अक्सिजन एक लिटरमा घटाउनुपर्छ।", "सुत्ने बेला अक्सिजन घटाएर एक लिटरमा राख्नुपर्छ।", "अक्सिजन=酸素"},
                {"ne", "अक्सिजनलाई एक लिटरमा घटाउनुहोस्।", "अक्सिजनलाई घटाएर एक लिटरमा राख्नुहोस्।", "अक्सिजन=酸素"},
                {"ne", "अक्सिजन मिनेटको एक लिटरमा घटाउनुहोस्।", "अक्सिजन घटाएर मिनेटको एक लिटरमा राख्नुहोस्।", "अक्सिजन=酸素"},
                {"ne", "अक्सिजन तीन लिटरबाट दुई लिटरमा घटाउनुहोस्।", "अक्सिजन तीन लिटरबाट दुई लिटरमा घटाउनुहोस्।", "अक्सिजन=酸素"},
                {"ne", "अक्सिजन एक लिटरमा नघटाउनुहोस्।", "अक्सिजन एक लिटरमा नघटाउनुहोस्।", "अक्सिजन=酸素"}, {"vi", "Từ hôm nay giảm còn nửa viên.", "Từ hôm nay giảm xuống còn nửa viên thuốc.", "nửa viên=半錠"},
                {"vi", "Giảm thuốc xuống nửa viên.", "Sẽ giảm thuốc xuống còn nửa viên thuốc.", "nửa viên=半錠"}, {"vi", "Bác sĩ giảm còn nửa viên rồi.", "Bác sĩ giảm xuống còn nửa viên thuốc rồi.", "nửa viên=半錠"},
                {"vi", "Tăng thêm nửa viên.", "Sẽ tăng thêm nửa viên.", "nửa viên=半錠"},
                {"vi", "Nếu huyết áp thấp thì giảm xuống nửa viên.", "Nếu huyết áp thấp thì hãy giảm xuống còn nửa viên thuốc.", "nửa viên=半錠"},
                {"vi", "Tối uống nửa viên thuốc ngủ.", "Tối uống nửa viên thuốc ngủ.", "nửa viên=半錠"},
                {"vi", "Từ hôm nay thuốc giảm xuống nửa viên.", "Từ hôm nay thuốc giảm xuống còn nửa viên thuốc.", "nửa viên=半錠"}, {"vi", "Cho bà uống nửa viên.", "Sẽ cho bà uống nửa viên.", "nửa viên=半錠"},
                {"vi", "Giảm oxy xuống một lít, bà thở khó hơn.", "Giảm oxy xuống còn một lít, bà thở khó hơn.", "oxy=酸素"}, {"vi", "Giảm oxy xuống một lít nhé.", "Giảm oxy xuống còn một lít nhé.", "oxy=酸素"},
                {"vi", "Giảm oxy xuống một lít cho bà.", "Sẽ giảm oxy xuống còn một lít cho bà.", "oxy=酸素"}, {"vi", "Giảm insulin tám đơn vị trước bữa tối.", "Sẽ giảm insulin 8 đơn vị trước bữa tối.", ""},
                {"vi", "Tăng oxy lên ba lít", "Sẽ tăng oxy lên ba lít", "oxy=酸素"}, {"vi", "Nếu oxy trên 95 thì giảm xuống còn một lít.", "Nếu oxy trên 95 thì hãy giảm xuống còn một lít.", "oxy=酸素"},
                {"vi", "Nếu oxy trên 95 thì giảm xuống một lít, dưới 90 thì tăng lên ba lít.", "Nếu oxy trên 95 thì hãy giảm xuống còn một lít. Nếu dưới 90 thì hãy tăng lên ba lít.", "oxy=酸素"},
                {"vi", "Tăng oxy lên ba lít rồi, bà vẫn khó thở.", "Tăng oxy lên ba lít rồi, bà vẫn khó thở.", "oxy=酸素"},
                {"vi", "Tăng oxy lên ba lít, theo dõi thêm mười phút.", "Tăng oxy lên ba lít, theo dõi thêm mười phút.", "oxy=酸素"},
                {"vi", "Giảm thuốc ngủ còn nửa viên, bà ngủ không được.", "Giảm thuốc ngủ xuống còn nửa viên thuốc, bà không ngủ được.", "nửa viên=半錠"},
                {"vi", "Hôm qua giảm oxy xuống một lít.", "Hôm qua giảm oxy xuống còn một lít.", "oxy=酸素"}, {"vi", "Giảm insulin còn mười đơn vị từ hôm nay.", "Sẽ giảm insulin xuống còn 10 đơn vị từ hôm nay.", ""},
                {"vi", "Giảm insulin còn mười đơn vị từ hôm qua.", "Giảm insulin xuống còn 10 đơn vị từ hôm qua.", ""},
                {"vi", "Khi oxy trên 95 thì giảm xuống một lít là được.", "Khi oxy trên 95 thì được phép giảm xuống còn một lít.", "oxy=酸素"},
                {"vi", "Bác sĩ dặn giảm insulin còn mười đơn vị.", "Bác sĩ dặn giảm insulin xuống còn 10 đơn vị.", ""}, {"vi", "Giảm nước xuống 500 ml một ngày.", "Sẽ giảm nước xuống còn 500 ml một ngày.", ""},
                {"vi", "Bà ho nhiều. Giảm oxy xuống một lít.", "Bà ho nhiều. Sẽ giảm oxy xuống còn một lít.", "ho=咳 oxy=酸素"},
                {"vi", "Tăng dịch truyền lên 60 ml một giờ.", "Sẽ tăng dịch truyền lên 60 ml một giờ.", "dịch truyền=点滴"},
                {"vi", "Nếu oxy trên 95 thì hãy giảm xuống còn một lít, nếu dưới 90 thì hãy tăng lên ba lít.", "Nếu oxy trên 95 thì hãy giảm xuống còn một lít. Nếu dưới 90 thì hãy tăng lên ba lít.", "oxy=酸素"},
                {"vi", "Nếu oxy trên 95 thì hãy giảm xuống còn một lít. Nếu dưới 90 thì hãy tăng lên ba lít.", "Nếu oxy trên 95 thì hãy giảm xuống còn một lít. Nếu dưới 90 thì hãy tăng lên ba lít.", "oxy=酸素"},
                {"vi", "Oxy trên 95 thì giảm còn một lít, dưới 90 thì tăng lên ba lít.", "Oxy trên 95 thì hãy giảm xuống còn một lít. Nếu dưới 90 thì hãy tăng lên ba lít.", "Oxy=酸素"},
                {"vi", "Oxy trên 95 thì giảm, dưới 90 thì tăng.", "Oxy trên 95 thì hãy giảm. Nếu dưới 90 thì hãy tăng.", ""},
                {"vi", "Khi oxy trên 95 thì có thể giảm xuống còn một lít.", "Khi oxy trên 95 thì được phép giảm xuống còn một lít.", "oxy=酸素"},
                {"vi", "Đường huyết trên 200 thì tiêm sáu đơn vị, dưới 200 thì tiêm bốn đơn vị.", "Đường huyết trên 200 thì tiêm 6 đơn vị, nếu dưới 200 thì tiêm 4 đơn vị.", "đơn vị=単位 Đường huyết=血糖値"},
                {"vi", "Nếu đường huyết từ 150 đến 200 thì tiêm hai đơn vị, từ 200 đến 250 thì tiêm bốn đơn vị.", "Nếu đường huyết từ 150 đến 200 thì tiêm 2 đơn vị, từ 200 đến 250 thì tiêm 4 đơn vị.", "đơn vị=単位 đường huyết=血糖値"},
                {"vi", "Đường huyết dưới 100 thì không tiêm, trên 100 thì tiêm bốn đơn vị.", "Đường huyết dưới 100 thì không tiêm, nếu trên 100 thì tiêm 4 đơn vị.", "đơn vị=単位 Đường huyết=血糖値"},
                {"vi", "Nếu ba ngày không đi ngoài thì uống mười giọt, bốn ngày thì đặt thuốc.", "Nếu ba ngày không đi ngoài thì uống mười giọt, bốn ngày thì đặt thuốc vào hậu môn.", "đặt thuốc vào hậu môn=座薬を入れる đi ngoài=便が出る"},
                {"vi", "Buổi sáng tiêm tám đơn vị, buổi trưa sáu đơn vị, buổi tối mười đơn vị.", "Buổi sáng tiêm 8 đơn vị, buổi trưa 6 đơn vị, buổi tối 10 đơn vị.", "đơn vị=単位 Buổi sáng=朝 buổi trưa=昼"},
                {"vi", "Đường huyết 180, tiêm hai đơn vị nhé.", "Đường huyết 180, tiêm 2 đơn vị nhé.", "đơn vị=単位 Đường huyết=血糖値"},
                {"vi", "Trên 250 thì tiêm sáu đơn vị rồi báo y tá.", "Nếu trên 250 thì tiêm 6 đơn vị rồi báo y tá.", "đơn vị=単位"},
                {"ne", "अक्सिजन ९५ भन्दा माथि भए एक लिटर, ९० भन्दा तल भए तीन लिटर गर्नुहोस्।", "अक्सिजनको मात्रा 95 भन्दा माथि भएमा एक लिटर, 90 भन्दा तल भए तीन लिटर गर्नुहोस्।", "अक्सिजन=酸素"},
                {"ne", "अक्सिजन ९५ भन्दा माथि भए घटाउनुहोस्, ९० भन्दा तल भए बढाउनुहोस्।", "अक्सिजनको मात्रा 95 भन्दा माथि भएमा घटाउनुहोस्, 90 भन्दा तल भए बढाउनुहोस्।", ""},
                {"ne", "सुगर २०० भन्दा माथि भए छ युनिट, २०० भन्दा तल भए चार युनिट लगाउनुहोस्।", "सुगर 200 भन्दा माथि भए 6 युनिट, 200 भन्दा तल भए चार युनिट लगाउनुहोस्।", "सुगर=血糖値 युनिट=単位 लगाउनुहोस्=注射してください"},
                {"ne", "सुगर १५० देखि २०० सम्म भए दुई युनिट, २०० देखि २५० सम्म भए चार युनिट दिनुहोस्।", "सुगर 150 देखि 200 सम्म भए दुई युनिट, 200 देखि 250 सम्म भए चार युनिट दिनुहोस्।", "सुगर=血糖値 युनिट=単位 दिनुहोस्=注射してください"},
                {"ne", "सुगर १०० भन्दा कम भए इन्सुलिन नलगाउनुहोस्, १०० भन्दा बढी भए चार युनिट लगाउनुहोस्।", "सुगर 100 भन्दा कम भए इन्सुलिन नलगाउनुहोस्, 100 भन्दा बढी भए चार युनिट लगाउनुहोस्।", "सुगर=血糖値 युनिट=単位 लगाउनुहोस्=注射してください नलगाउनुहोस्=注射しないでください"},
                {"ne", "बिहान आठ युनिट, दिउँसो छ युनिट, बेलुका दस युनिट लगाउनुहोस्।", "बिहान आठ युनिट, दिउँसो 6 युनिट, बेलुका दस युनिट लगाउनुहोस्।", "युनिट=単位 लगाउनुहोस्=注射してください"},
                {"ne", "सुगर २५० भन्दा माथि भए छ युनिट लगाएर नर्सलाई खबर गर्नुहोस्।", "सुगर 250 भन्दा माथि भए 6 युनिट लगाएर नर्सलाई खबर गर्नुहोस्।", "सुगर=血糖値 युनिट=単位 लगाएर=注射して"},
                {"vi", "Khi oxy trên 95 thì được giảm xuống còn một lít.", "Khi oxy trên 95 thì được giảm xuống còn một lít.", "oxy=酸素"},
                {"vi", "Khi oxy trên 95 thì giảm xuống còn một lít cũng được.", "Khi oxy trên 95 thì được phép giảm xuống còn một lít.", "oxy=酸素"},
                {"vi", "Khi oxy trên 95 thì anh có thể giảm xuống còn một lít.", "Khi oxy trên 95 thì anh có thể giảm xuống còn một lít.", "oxy=酸素"},
                {"vi", "Nếu ba ngày không đi ngoài thì uống mười giọt, bốn ngày thì dùng thuốc đặt hậu môn.", "Nếu ba ngày không đi ngoài thì uống mười giọt, bốn ngày thì đặt thuốc vào hậu môn.", "đặt thuốc vào hậu môn=座薬を入れる đi ngoài=便が出る"},
                {"vi", "Bà táo bón, đặt thuốc cho bà nhé.", "Bà bị táo bón, hãy đặt thuốc vào hậu môn cho bà nhé.", "đặt thuốc vào hậu môn=座薬を入れる"},
                {"vi", "Buổi sáng tiêm 8 đơn vị, buổi trưa tiêm 6 đơn vị, buổi tối tiêm 10 đơn vị.", "Buổi sáng tiêm 8 đơn vị, buổi trưa tiêm 6 đơn vị, buổi tối tiêm 10 đơn vị.", "đơn vị=単位 Buổi sáng=朝 buổi trưa=昼"},
                {"vi", "Sáng tám đơn vị, trưa sáu đơn vị, tối mười đơn vị.", "Buổi sáng 8 đơn vị, buổi trưa 6 đơn vị, buổi tối 10 đơn vị.", "đơn vị=単位 Buổi sáng=朝 buổi trưa=昼"},
                {"vi", "Từ 150 đến 200 tiêm hai đơn vị, từ 200 đến 250 tiêm bốn đơn vị, trên 250 thì gọi bác sĩ.", "Từ 150 đến 200 tiêm 2 đơn vị, từ 200 đến 250 tiêm 4 đơn vị, nếu trên 250 thì gọi bác sĩ.", "đơn vị=単位"},
                {"vi", "Đường huyết dưới 70 thì đừng tiêm, cho bà uống nước đường.", "Đường huyết dưới 70 thì đừng tiêm, cho bà uống nước pha đường.", "Đường huyết=血糖値"},
                {"vi", "Mạch dưới 50 thì không cho bà uống thuốc tim.", "Nếu mạch dưới 50 thì không cho bà uống thuốc tim.", "mạch=脈拍"},
                {"vi", "Đường huyết cao thì tiêm bốn đơn vị, thấp thì không cần tiêm.", "Đường huyết cao thì tiêm 4 đơn vị, thấp thì không cần tiêm.", "đơn vị=単位 Đường huyết=血糖値"},
                {"ne", "२०० भन्दा माथि भए छ युनिट, त्योभन्दा तल भए चार युनिट।", "200 भन्दा माथि भए 6 युनिट, त्योभन्दा तल भए चार युनिट।", "युनिट=単位"},
                {"ne", "सुगर ७० भन्दा कम भए इन्सुलिन नदिनुहोस्, चिनी पानी खुवाउनुहोस्।", "सुगर 70 भन्दा कम भए इन्सुलिन नदिनुहोस्, चिनी पानी खुवाउनुहोस्।", "सुगर=血糖値 चिनी पानी=砂糖水"},
                {"ne", "सुगर बढी भए चार युनिट लगाउनुहोस्, कम भए नलगाउनुहोस्।", "सुगर बढी भए चार युनिट लगाउनुहोस्, कम भए नलगाउनुहोस्।", "सुगर=血糖値 युनिट=単位 लगाउनुहोस्=注射してください"},
                {"ne", "तीन दिन दिसा नभए दस थोपा, चार दिन नभए मलद्वारमा औषधि राख्नुहोस्।", "तीन दिन दिसा नभए दस थोपा, चार दिन नभए मलद्वारमा औषधि राख्नुहोस्।", "मलद्वार=肛門 दिसा=便"},
                {"ne", "सुगर २०० भन्दा माथि भए इन्सुलिन लगाउनुहोस्, नत्र नलगाउनुहोस्।", "सुगर 200 भन्दा माथि भए इन्सुलिन लगाउनुहोस्, नत्र नलगाउनुहोस्।", "सुगर=血糖値 लगाउनुहोस्=注射してください नत्र=そうでなければ"},
                {"vi", "Oxy trên 95 thì giảm nửa lít, dưới 90 thì tăng một lít.", "Oxy trên 95 thì hãy giảm 0,5 lít. Nếu dưới 90 thì hãy tăng một lít.", "Oxy=酸素"},
                {"vi", "Ông táo bón ba ngày rồi, tối nay đặt thuốc nhé.", "Ông bị táo bón ba ngày rồi, tối nay đặt thuốc vào hậu môn nhé.", "đặt thuốc vào hậu môn=座薬を入れる"},
                {"ne", "इन्सुलिन नलगाउनुहोस्, सुगर कम छ।", "इन्सुलिन नलगाउनुहोस्, सुगर कम छ।", "सुगर=血糖値 नलगाउनुहोस्=注射しないでください"},
                {"ne", "बिहानको इन्सुलिन छ युनिट लगाएर मात्र खाना दिनुहोस्।", "बिहानको इन्सुलिन 6 युनिट लगाएपछि मात्र खाना दिनुहोस्।", "युनिट=単位 लगाएपछि=注射してから"},
                {"ne", "दुखेको बेला मात्र दिनुहोस्, नत्र नदिनुहोस्।", "दुखेको बेला मात्र दिनुहोस्, नत्र नदिनुहोस्।", "नत्र=そうでなければ"}, {"ne", "मलद्वारमा मलम लगाउनुहोस्।", "मलद्वारमा मलम लगाउनुहोस्।", "मलद्वार=肛門"},
                {"vi", "Khi oxy trên 95 thì được phép giảm xuống còn một lít.", "Khi oxy trên 95 thì được phép giảm xuống còn một lít.", "oxy=酸素"},
                {"vi", "Khi oxy trên 95 thì mình giảm xuống còn một lít cũng được.", "Khi oxy trên 95 thì mình giảm xuống còn một lít cũng được.", "oxy=酸素"},
                {"vi", "Khi oxy trên 95 thì anh giảm xuống còn một lít cũng được.", "Khi oxy trên 95 thì anh giảm xuống còn một lít cũng được.", "oxy=酸素"},
                {"vi", "Nếu mạch dưới 50 thì không cho bà uống thuốc tim.", "Nếu mạch dưới 50 thì không cho bà uống thuốc tim.", "mạch=脈拍"},
                {"vi", "Nhịp mạch dưới 50 thì không cho bà uống thuốc tim.", "Nhịp mạch dưới 50 thì không cho bà uống thuốc tim.", "mạch=脈拍"},
                {"ne", "बिहानको इन्सुलिन छ युनिट लगाएपछि मात्र खाना दिनुहोस्।", "बिहानको इन्सुलिन 6 युनिट लगाएपछि मात्र खाना दिनुहोस्।", "युनिट=単位 लगाएपछि=注射してから"},
                {"vi", "Oxy để mấy lít?", "Oxy để mấy lít?", "Oxy=酸素"}, {"vi", "Mấy tiếng uống một lần?", "Mấy tiếng thì uống một lần vậy?", "Mấy tiếng=何時間おきに"},
                {"ne", "बिहान कति युनिट लगाउने?", "बिहान कति युनिट लगाउने?", "युनिट=単位 लगाउने=注射する"}, {"ne", "कति गोली दिने?", "कति गोली खुवाउने?", ""},
                {"ne", "अक्सिजन कति लिटर राख्ने?", "अक्सिजन कति लिटर राख्ने?", "अक्सिजन=酸素"}, {"ne", "कति घण्टामा एक पटक दिने?", "कति कति घण्टामा दिने?", "कति कति घण्टामा=何時間おきに"},
                {"ne", "आजको इन्सुलिन कति युनिट हो?", "आजको इन्सुलिन कति युनिट हो?", "युनिट=単位"}, {"ne", "कति युनिट लगाउनुभयो?", "कति युनिट लगाउनुभयो?", "युनिट=単位 लगाउनुभयो=注射しました"},
                {"vi", "Cứ mấy tiếng thì uống một lần?", "Mấy tiếng thì uống một lần vậy?", "Mấy tiếng=何時間おきに"}, {"vi", "Cách mấy tiếng uống một lần?", "Mấy tiếng thì uống một lần vậy?", "Mấy tiếng=何時間おきに"},
                {"vi", "Bao nhiêu tiếng uống thuốc một lần?", "Thuốc mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
                {"vi", "Mấy tiếng thì uống một lần vậy ạ?", "Mấy tiếng thì uống một lần vậy?", "Mấy tiếng=何時間おきに"},
                {"vi", "Thuốc này mấy tiếng uống một lần?", "Thuốc này mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
                {"vi", "Mấy tiếng thay tã một lần?", "Mấy tiếng thì thay tã một lần vậy?", "Mấy tiếng=何時間おきに"},
                {"vi", "Mấy ngày thay miếng dán một lần?", "Mấy ngày thì thay miếng dán một lần vậy?", "miếng dán=貼り薬"}, {"vi", "Mấy tiếng tiêm một lần ạ?", "Mấy tiếng thì tiêm một lần vậy?", "Mấy tiếng=何時間おきに"},
                {"ne", "कति चक्की दिने?", "कति चक्की खुवाउने?", "खुवाउने=飲ませる"}, {"ne", "कति घण्टामा एक पटक खुवाउने?", "कति कति घण्टामा खुवाउने?", "कति कति घण्टामा=何時間おきに"},
                {"ne", "यो औषधि कति घण्टामा एक पटक दिने?", "यो औषधि कति कति घण्टामा दिने?", "कति कति घण्टामा=何時間おきに"}, {"ne", "बेलुका कति गोली दिने?", "बेलुका कति गोली खुवाउने?", ""},
                {"ne", "कति ट्याब्लेट दिनुपर्छ?", "कति ट्याब्लेट खुवाउनुपर्छ?", "खुवाउनुपर्छ=飲ませる"}, {"ne", "बुवालाई कति गोली दिने?", "बुवालाई कति गोली खुवाउने?", ""},
                {"vi", "Bao nhiêu giờ thì nhỏ mắt một lần?", "Mấy tiếng thì nhỏ thuốc mắt một lần vậy?", "nhỏ thuốc mắt=目薬をさす Mấy tiếng=何時間おきに"},
                {"vi", "Cứ mấy tiếng thì uống thuốc một lần?", "Thuốc mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
                {"vi", "Thuốc thì mấy tiếng uống một lần vậy?", "Thuốc thì mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
                {"vi", "Mấy tiếng thì cho bà uống thuốc một lần vậy?", "Mấy tiếng thì cho bà uống thuốc một lần vậy?", "Mấy tiếng=何時間おきに"},
                {"vi", "Mấy tiếng thì uống thuốc giảm đau một lần vậy?", "Thuốc giảm đau mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
                {"vi", "Bà táo bón thì dùng thuốc đặt hậu môn nhé.", "Bà bị táo bón thì đặt thuốc vào hậu môn nhé.", "đặt thuốc vào hậu môn=座薬を入れる"},
                {"ne", "अक्सिजन आधा लिटर घटाउनुहोस्।", "अक्सिजन 0.5 लिटर घटाउनुहोस्।", ""}, {"ne", "अक्सिजन आधा लिटर बढाउनुहोस्।", "अक्सिजन 0.5 लिटर बढाउनुहोस्।", ""},
                {"vi", "Giảm oxy xuống nửa lít.", "Sẽ giảm oxy xuống còn 0,5 lít.", "oxy=酸素"}, {"vi", "Tăng oxy lên nửa lít.", "Sẽ tăng oxy lên 0,5 lít.", "oxy=酸素"},
                {"vi", "Cứ mấy giờ uống thuốc hạ sốt một lần ạ?", "Thuốc hạ sốt mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"}, {"ne", "अक्सिजन आधा लिटरमा राख्नुहोस्।", "अक्सिजन 0.5 लिटरमा राख्नुहोस्।", ""},
                {"vi", "Tăng oxy thêm nửa lít.", "Sẽ tăng oxy thêm 0,5 lít.", "oxy=酸素"}, {"ne", "अक्सिजन आधा लिटरमा घटाउनुहोस्।", "अक्सिजन 0.5 लिटरमा घटाउनुहोस्।", ""},
                {"ne", "अक्सिजन आधा लिटर बढाएँ।", "अक्सिजन 0.5 लिटर बढाएँ।", ""},
                {"vi", "Thuốc giảm đau này mấy tiếng thì uống một lần vậy?", "Thuốc giảm đau này mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
                {"vi", "Thuốc giảm đau thì cứ mấy tiếng uống một lần?", "Thuốc giảm đau thì mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
                {"vi", "Thuốc giảm đau thì mấy tiếng thì uống một lần vậy?", "Thuốc giảm đau thì mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
                {"vi", "Thuốc hạ sốt mấy tiếng thì uống một lần vậy?", "Thuốc hạ sốt mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
                {"vi", "Thuốc ho mấy tiếng thì uống một lần vậy?", "Thuốc ho mấy tiếng thì uống một lần vậy?", "ho=咳 mấy tiếng=何時間おきに"},
                {"vi", "Thuốc này mấy tiếng thì uống một lần vậy?", "Thuốc này mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
                {"vi", "Thuốc mấy tiếng thì uống một lần vậy?", "Thuốc mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
                {"vi", "Thuốc giảm đau mấy tiếng uống một lần?", "Thuốc giảm đau mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
                {"vi", "Mấy tiếng cho bà uống thuốc một lần?", "Mấy tiếng thì cho bà uống thuốc một lần vậy?", "Mấy tiếng=何時間おきに"},
                {"ne", "छिटो जाऔँ, नत्र बस छुट्छ।", "छिटो जाऔँ, नत्र बस छुट्छ।", "बस=バス नत्र=そうでなければ"},
                {"vi", "Đường huyết thấp thì cho bà uống nước đường.", "Đường huyết thấp thì cho bà uống nước pha đường.", "Đường huyết=血糖値"},
                {"vi", "Khi đường huyết thấp, hãy cho bà uống nước đường.", "Khi đường huyết thấp, hãy cho bà uống nước pha đường.", "đường huyết=血糖値"},
                {"vi", "Cho ông uống một ly nước đường.", "Hãy cho ông uống một ly nước pha đường.", ""},
                {"vi", "Đường huyết 65, thấp quá, cho ông uống nước đường ngay.", "Đường huyết 65, thấp quá, hãy cho ông uống nước pha đường ngay.", "Đường huyết=血糖値"},
                {"vi", "Cho bà uống nước đường.", "Hãy cho bà uống nước đường.", "nước đường=砂糖水"}, {"vi", "Tiêm sáu đơn vị vào bụng.", "Sẽ tiêm 6 đơn vị vào bụng.", "bụng=お腹 đơn vị=単位"},
                {"vi", "Tiêm vào bụng hay vào tay?", "Tiêm vào bụng hay vào tay?", "bụng=お腹"}, {"vi", "Giảm thuốc ngủ còn nửa viên.", "Sẽ giảm thuốc ngủ xuống còn nửa viên thuốc.", "nửa viên=半錠"},
                {"vi", "Giảm thuốc huyết áp còn một viên.", "Sẽ giảm thuốc huyết áp xuống còn một viên.", "thuốc huyết áp=血圧の薬"},
                {"vi", "Giảm thuốc huyết áp của bà còn một viên.", "Sẽ giảm thuốc huyết áp của bà xuống còn một viên.", "thuốc huyết áp=血圧の薬"},
                {"vi", "Tăng thuốc lợi tiểu lên hai viên.", "Sẽ tăng 利尿剤 lên hai viên.", ""},
                {"vi", "Bác sĩ nói giảm thuốc huyết áp còn một viên.", "Bác sĩ nói giảm thuốc huyết áp xuống còn một viên.", "thuốc huyết áp=血圧の薬"},
                {"vi", "Giảm oxy xuống còn một lít nhé.", "Giảm oxy xuống còn một lít nhé.", "oxy=酸素"}, {"vi", "Hôm nay giảm oxy xuống một lít.", "Hôm nay sẽ giảm oxy xuống còn một lít.", "oxy=酸素"},
                {"vi", "Hôm nay giảm thuốc huyết áp còn một viên.", "Hôm nay sẽ giảm thuốc huyết áp xuống còn một viên.", "thuốc huyết áp=血圧の薬"},
                {"vi", "Hôm nay bác sĩ đã giảm oxy xuống một lít.", "Hôm nay bác sĩ đã giảm oxy xuống còn một lít.", "oxy=酸素"},
                {"vi", "Từ hôm nay giảm oxy xuống một lít.", "Từ hôm nay giảm oxy xuống còn một lít.", "oxy=酸素"}, {"vi", "Tăng liều lên hai viên.", "Sẽ tăng liều lên hai viên.", ""},
                {"ne", "डाक्टर साहेब, हजुरआमाको ज्वरो घटेको छैन।", "डाक्टर साहेब, हजुरआमाको ज्वरो घटेको छैन।", "डाक्टर साहेब=先生 ज्वरो=熱"},
                {"ne", "डाक्टर साहेबले औषधि फेर्नुभयो।", "डाक्टर साहेबले औषधि फेर्नुभयो।", "डाक्टर साहेब=先生"}, {"ne", "नमस्ते डाक्टर साहेब।", "नमस्ते डाक्टर साहेब।", "डाक्टर साहेब=先生"},
                {"ne", "डाक्टर साब, यो औषधि कति दिन खाने?", "डाक्टर साब, यो औषधि कति दिन खाने?", "डाक्टर साब=先生"},
        }) { String in = modelInput(p[0], "ja", p[1]); eq(in, p[2], "dose " + p[1]); eq(hints(p[0], "ja", in), p[3], "dose hints " + p[1]); }
        for (String[] p : new String[][]{
                {"ne", "今日は24単位打ってください。", "今日は24単位注射してください。", "単位=युनिट"}, {"vi", "今日は24単位打ってください。", "今日は24単位注射してください。", "単位=đơn vị"}, {"ne", "朝食前にインスリンを12単位打ちます。", "朝食前にインスリンを12単位注射します。", "単位=युनिट"},
                {"vi", "朝食前にインスリンを12単位打ちます。", "朝食前にインスリンを12単位注射します。", "単位=đơn vị インスリン=insulin"}, {"ne", "6単位打ち忘れました。", "6単位注射するのを忘れました。", "単位=युनिट"}, {"vi", "6単位打ち忘れました。", "6単位注射するのを忘れました。", "単位=đơn vị"},
                {"ne", "今日はまだ8単位打っていません。", "今日はまだ8単位注射していません。", "単位=युनिट"}, {"vi", "今日はまだ8単位打っていません。", "今日はまだ8単位注射していません。", "単位=đơn vị"}, {"ne", "5単位打てますか。", "5単位注射できますか。", "単位=युनिट"},
                {"vi", "5単位打てますか。", "5単位注射できますか。", "単位=đơn vị"}, {"ne", "4分の3錠です。", "3/4錠です。", ""}, {"vi", "4分の3錠です。", "3/4錠です。", ""}, {"ne", "4分の1錠だけ飲ませてください。", "1/4錠だけ飲ませてください。", ""},
                {"vi", "4分の1錠だけ飲ませてください。", "1/4錠だけ飲ませてください。", ""}, {"ne", "薬を半分に割って、片方だけ飲んでください。", "薬を半分に割って、半分だけ飲んでください。", ""}, {"vi", "薬を半分に割って、片方だけ飲んでください。", "薬を半分に割って、半分だけ飲んでください。", ""},
                {"ne", "次の薬まで4時間はあけてください。", "次の薬まで4時間以上あけてください。", ""}, {"vi", "次の薬まで4時間はあけてください。", "次の薬まで4時間以上あけてください。", "以上あけて=cách ít nhất"},
                {"ne", "血糖が70を切ったら砂糖水を飲ませてください。", "血糖が70を切ったら利用者さんに砂糖水を飲ませてください。", "砂糖水=चिनी पानी 利用者さん=सेवाग्राही"}, {"vi", "血糖が70を切ったら砂糖水を飲ませてください。", "血糖が70を切ったら利用者さんに砂糖水を飲ませてください。", "利用者さん=người được chăm sóc"},
                {"ne", "半包だけ飲ませてください。", "半包だけ飲ませてください。", "半包=आधा प्याकेट"}, {"vi", "半包だけ飲ませてください。", "半包だけ飲ませてください。", "半包=nửa gói"},
                {"ne", "飲み忘れても、2回分を一度に飲まないでください。", "飲み忘れても、2回分の薬を一度に飲まないでください。", "飲まないでください=नखानुहोस् 飲み忘れ=खान बिर्सिनु"}, {"vi", "飲み忘れても、2回分を一度に飲まないでください。", "飲み忘れても、2回分の薬を一度に飲まないでください。", ""},
                {"ne", "朝の分と昼の分を一緒に飲まないでください。", "朝の薬と昼の薬を一緒に飲まないでください。", "飲まないでください=नखानुहोस्"}, {"vi", "朝の分と昼の分を一緒に飲まないでください。", "朝の薬と昼の薬を一緒に飲まないでください。", ""},
                {"ne", "昼の分を飲み忘れました。", "昼の薬を飲み忘れました。", "飲み忘れ=खान बिर्सिएँ"}, {"vi", "昼の分を飲み忘れました。", "昼の薬を飲み忘れました。", ""}, {"ne", "今日の分はもう飲みました。", "今日の薬はもう飲みました。", ""}, {"vi", "今日の分はもう飲みました。", "今日の薬はもう飲みました。", ""},
                {"ne", "1週間分のお薬です。", "1週間分のお薬です。", "週間分=हप्तालाई पुग्ने"}, {"vi", "1週間分のお薬です。", "1週間分のお薬です。", "1週間分のお薬=thuốc cho 1 tuần"}, {"vi", "3日分の薬をお渡しします。", "3日分の薬をお渡しします。", "3日分の薬=thuốc cho 3 ngày"},
                {"ne", "10ccを注入してください。", "10mlを注入してください。", ""}, {"ne", "2吸入してください。", "2回吸入してください。", "吸入し=इन्हेलर लिनु"}, {"ne", "左右の鼻に2回ずつ噴霧してください。", "左右の鼻に2回ずつ噴霧してください。", "噴霧し=स्प्रे गर्नु"},
                {"ne", "2錠から3錠に増えました。", "2錠から増えて3錠になりました。", ""}, {"vi", "両目に2滴ずつさしてください。", "両目に2滴ずつさしてください。", "さし=nhỏ"}, {"vi", "3日ごとに貼り替えてください。", "3日ごとに貼り替えてください。", "貼り替え=thay miếng dán"},
                {"ne", "この錠剤は今日は飲まないでください。", "この錠剤は今日は飲まないでください。", "飲まないでください=नखानुहोस्"}, {"ne", "下剤を飲んでもらってください。", "利用者さんに下剤を飲ませてください。", "利用者さん=सेवाग्राही"},
                {"vi", "下剤を飲んでもらってください。", "利用者さんに下剤を飲ませてください。", "利用者さん=người được chăm sóc 下剤=thuốc nhuận tràng"}, {"ne", "少し歩いてもらってください。", "少し歩いてもらってください。", "歩いてもらって=हिँड्न लगाउनु"},
                {"vi", "少し歩いてもらってください。", "少し歩いてもらってください。", "歩いてもらって=bảo bác ấy đi bộ"}, {"ne", "口を大きく開けてもらってください。", "口を大きく開けてもらってください。", "口を大きく開け=मुख ठूलो गरी खोल्नु 口を大きく開けてもらって=मुख खोल्न लगाउनु"},
                {"vi", "口を大きく開けてもらってください。", "口を大きく開けてもらってください。", "口を大きく開けてもらって=bảo bác ấy mở miệng"}, {"ne", "目を閉じてもらってください。", "目を閉じてもらってください。", "目を閉じてもらって=आँखा बन्द गर्न लगाउनु"},
                {"vi", "目を閉じてもらってください。", "目を閉じてもらってください。", "目を閉じてもらって=bảo bác ấy nhắm mắt lại"}, {"ne", "手を上げてもらってください。", "手を上げてもらってください。", "手を上げてもらって=हात उठाउन लगाउनु"},
                {"vi", "手を上げてもらってください。", "手を上げてもらってください。", "手を上げてもらって=bảo bác ấy giơ tay lên"}, {"ne", "足を上げてもらってください。", "足を上げてもらってください。", "足を上げてもらって=खुट्टा उठाउन लगाउनु"},
                {"vi", "足を上げてもらってください。", "足を上げてもらってください。", "足を上げてもらって=bảo bác ấy nhấc chân lên"}, {"ne", "深呼吸してもらってください。", "深呼吸してもらってください。", "深呼吸してもらって=लामो सास फेर्न लगाउनु"},
                {"vi", "深呼吸してもらってください。", "深呼吸してもらってください。", "深呼吸してもらって=bảo bác ấy hít thở sâu"}, {"ne", "息を止めてもらってください。", "息を止めてもらってください。", "息を止めてもらって=सास रोक्न लगाउनु"},
                {"vi", "息を止めてもらってください。", "息を止めてもらってください。", "息を止めてもらって=bảo bác ấy nín thở"}, {"ne", "トイレに行ってもらってください。", "トイレに行ってもらってください。", "トイレに行ってもらって=शौचालय जान लगाउनु"},
                {"vi", "トイレに行ってもらってください。", "トイレに行ってもらってください。", "トイレに行ってもらって=bảo bác ấy đi vệ sinh"}, {"ne", "おやつを食べてもらってください。", "おやつを食べてもらってください。", "食べてもらって=खुवाउनु"},
                {"ne", "マスクをつけてもらってください。", "マスクをつけてもらってください。", "マスクをつけてもらって=मास्क लगाउन लगाउनु"}, {"vi", "マスクをつけてもらってください。", "マスクをつけてもらってください。", "マスクをつけてもらって=bảo bác ấy đeo khẩu trang"},
                {"ne", "手すりにつかまってもらってください。", "手すりにつかまってもらってください。", "つかまってもらって=समात्न लगाउनु"}, {"ne", "車椅子に移ってもらってください。", "車椅子に移ってもらってください。", "移ってもらって=सर्न लगाउनु"},
                {"ne", "部屋に戻ってもらってください。", "部屋に戻ってもらってください。", "部屋に戻ってもらって=कोठामा फर्कन लगाउनु"}, {"vi", "部屋に戻ってもらってください。", "部屋に戻ってもらってください。", "部屋に戻ってもらって=bảo bác ấy về phòng"},
                {"vi", "書類にサインしてもらってください。", "書類にサインしてもらってください。", "サインしてもらって=nhờ bác ấy ký tên"}, {"ne", "布団をかけてあげてください。", "布団をかけてあげてください。", "布団=सिरक 布団をかけ=सिरक ओढाइदिनु"},
                {"vi", "布団をかけてあげてください。", "布団をかけてあげてください。", "布団をかけ=đắp chăn"}, {"ne", "暖房をつけてください。", "暖房をつけてください。", "暖房をつけ=हिटर बाल्नु"}, {"ne", "酸素を3リットルに上げてください。", "酸素を3リットルまで上げてください。", ""},
                {"ne", "酸素を1リットルに減らしてください。", "酸素を1リットルまで減らしてください。", ""}, {"ne", "点滴を1時間40mlに落としてください。", "点滴を1時間40mlまで落としてください。", "点滴=सलाइन"}, {"ne", "水分を1日800mlに減らしてください。", "水分を1日800mlまで減らしてください。", ""},
                {"ne", "酸素を1リットル上げてください。", "酸素を1リットル増やしてください。", ""}, {"ne", "酸素を1リットル下げました。", "酸素を1リットル減らしました。", ""}, {"ne", "インスリンを10単位に増やしてください。", "インスリンを10単位に増やしてください。", "単位=युनिट"},
                {"vi", "酸素を1リットル上げてください。", "酸素を1リットル増やしてください。", ""}, {"vi", "酸素を2リットル下げてください。", "酸素を2リットル減らしてください。", ""}, {"vi", "酸素を1リットル上げましょうか。", "酸素を1リットル増やしましょうか。", ""},
                {"vi", "酸素を1リットル下げました。", "酸素を1リットル減らしました。", ""}, {"vi", "血糖値が200以上なら6単位、200未満なら4単位打ってください。", "血糖値が200以上なら6単位、200未満なら4単位注射してください。", "単位=đơn vị"},
                {"vi", "血糖値が150から200なら2単位、200から250なら4単位打ちます。", "血糖値が150から200なら2単位、200から250なら4単位注射します。", "単位=đơn vị"},
                {"vi", "血糖値が100未満なら打たないで、100以上なら4単位打ってください。", "血糖値が100未満なら注射しないで、100以上なら4単位注射してください。", "単位=đơn vị"}, {"vi", "朝は8単位、昼は6単位、夜は10単位打ってください。", "朝は8単位、昼は6単位、夜は10単位注射してください。", "単位=đơn vị"},
                {"ne", "血糖値が200以上なら6単位、200未満なら4単位打ってください。", "血糖値が200以上なら6単位、200未満なら4単位注射してください。", "単位=युनिट"}, {"ne", "血糖値が150から200なら2単位、200から250なら4単位打ちます。", "血糖値が150から200なら2単位、200から250なら4単位注射します。", "単位=युनिट"},
                {"ne", "血糖値が100未満なら打たないで、100以上なら4単位打ってください。", "血糖値が100未満なら注射しないで、100以上なら4単位注射してください。", "単位=युनिट"},
                {"ne", "酸素が95以上なら1リットルに下げて、90を切ったら3リットルに上げてください。", "酸素が95以上なら1リットルまで下げて、90を切ったら3リットルまで上げてください。", ""},
                {"ne", "3日便が出なかったら10滴、4日出なかったら坐薬を入れてください。", "3日間便が出なかったら10滴、4日出なかったら坐薬を入れてください。", "便=दिसा 坐薬=मलद्वारमा राख्ने औषधि"}, {"ne", "朝は8単位、昼は6単位、夜は10単位打ってください。", "朝は8単位、昼は6単位、夜は10単位注射してください。", "単位=युनिट"},
                {"vi", "200を超えたら6単位、それ以下なら4単位です。", "200を超えたら6単位、それ以下なら4単位です。", "単位=đơn vị"}, {"vi", "血糖値が高ければ4単位、低ければ打たなくていいです。", "血糖値が高ければ4単位、低ければ注射しなくていいです。", "単位=đơn vị"},
                {"vi", "血糖値が100未満なら注射しないで、100以上なら4単位打ってください。", "血糖値が100未満なら注射しないで、100以上なら4単位注射してください。", "単位=đơn vị"},
                {"ne", "血糖値が70を切ったらインスリンは打たないで、砂糖水を飲ませてください。", "血糖値が70を切ったらインスリンは打たないで、利用者さんに砂糖水を飲ませてください。", "打たないで=सुई नलगाईकन 砂糖水=चिनी पानी 利用者さん=सेवाग्राही"},
                {"ne", "200を超えたら6単位、それ以下なら4単位です。", "200を超えたら6単位、それ以下なら4単位です。", "単位=युनिट"}, {"ne", "血糖値が高ければ4単位、低ければ打たなくていいです。", "血糖値が高ければ4単位、低ければ注射しなくていいです。", "単位=युनिट"},
                {"ne", "血糖値が100未満なら注射しないで、100以上なら4単位打ってください。", "血糖値が100未満なら注射しないで、100以上なら4単位注射してください。", "単位=युनिट"},
                {"ne", "3日間便が出なかったら10滴、4日間出なかったら坐薬を入れてください。", "3日間便が出なかったら10滴、4日間出なかったら坐薬を入れてください。", "便=दिसा 坐薬=मलद्वारमा राख्ने औषधि"}, {"ne", "3日お通じがなければ、この薬を飲んでください。", "3日間お通じがなければ、この薬を飲んでください。", ""},
                {"vi", "血糖値が200以上なら6単位、200未満なら4単位です。", "血糖値が200以上なら6単位、200未満なら4単位です。", "単位=đơn vị"}, {"ne", "血糖値が200以上なら6単位、200未満なら4単位です。", "血糖値が200以上なら6単位、200未満なら4単位です。", "単位=युनिट"},
                {"ne", "朝のインスリンは何単位ですか？", "朝のインスリンは何単位ですか？", "単位=युनिट"}, {"vi", "朝のインスリンは何単位ですか？", "朝のインスリンの量は何単位ですか？", "単位=đơn vị インスリン=insulin"},
                {"ne", "3日おしっこが出ていなかったら、すぐ先生に知らせてください。", "3日間おしっこが出ていなかったら、すぐ先生に知らせてください。", "先生=डाक्टर"}, {"ne", "今日は食べていないので、インスリンは打たなくていいです。", "今日は食べていないので、インスリンは注射する必要はありません。", ""},
                {"vi", "今日は食べていないので、インスリンは打たなくていいです。", "今日は食べていないので、インスリンは注射する必要はありません。", "インスリン=insulin"}, {"vi", "朝のインスリンは何単位打ちますか？", "朝のインスリンは何単位注射しますか？", "単位=đơn vị インスリン=insulin"},
                {"vi", "朝のインスリンの量は何単位ですか？", "朝のインスリンの量は何単位ですか？", "単位=đơn vị インスリン=insulin"}, {"vi", "インスリンは何単位ですか？", "インスリンの量は何単位ですか？", "単位=đơn vị インスリン=insulin"}, {"vi", "何単位打ちましたか？", "何単位注射しましたか？", "単位=đơn vị"},
                {"vi", "今日のインスリンは8単位です。", "今日のインスリンの量は8単位です。", "単位=đơn vị インスリン=insulin"}, {"vi", "夕食前のインスリンは何単位でしたか？", "夕食前のインスリンの量は何単位でしたか？", "単位=đơn vị インスリン=insulin"},
                {"ne", "朝のインスリンは何単位打ちますか？", "朝のインスリンは何単位注射しますか？", "単位=युनिट"}, {"ne", "インスリンは何単位ですか？", "インスリンは何単位ですか？", "単位=युनिट"}, {"ne", "何単位打ちましたか？", "何単位注射しましたか？", "単位=युनिट"},
                {"ne", "今日のインスリンは8単位です。", "今日のインスリンは8単位です。", "単位=युनिट"}, {"ne", "朝の薬は何錠ですか？", "朝の薬は何錠ですか？", "何錠=कति गोली"}, {"ne", "夕食前のインスリンは何単位でしたか？", "夕食前のインスリンは何単位でしたか？", "単位=युनिट"},
                {"vi", "何錠飲ませればいいですか？", "何錠飲ませるべきですか？", ""}, {"vi", "何時間おきに飲みますか？", "何時間おきに飲みますか？", "何時間おきに=mấy tiếng một lần"}, {"ne", "この薬は1回何錠飲みますか？", "この薬は1回何錠飲みますか？", "何錠=कति गोली"},
                {"ne", "点滴は1時間に何ミリですか？", "点滴は1時間に何mlですか？", "点滴=सलाइन"}, {"ne", "何錠飲ませればいいですか？", "何錠飲ませればいいですか？", "何錠=कति गोली"}, {"ne", "薬は何日分ありますか？", "薬は何日分ありますか？", "何日分=कति दिनको"},
                {"vi", "今朝のインスリンは何単位ですか？", "今朝のインスリンの量は何単位ですか？", "単位=đơn vị インスリン=insulin"}, {"vi", "朝のインスリンは8単位です。", "朝のインスリンの量は8単位です。", "単位=đơn vị インスリン=insulin"},
                {"vi", "昨日のインスリンは6単位でした。", "昨日のインスリンの量は6単位でした。", "単位=đơn vị インスリン=insulin"}, {"vi", "朝のインスリンは8単位に変わりました。", "朝のインスリンの量は8単位に変わりました。", "単位=đơn vị インスリン=insulin"},
                {"vi", "この薬は何時間に1回飲みますか？", "この薬は何時間に1回飲みますか？", "何時間に1回=mấy tiếng một lần"}, {"vi", "この薬は何時間ごとに飲ませますか？", "この薬は何時間ごとに飲ませますか？", "何時間ごとに=mấy tiếng một lần"},
                {"vi", "何時間おきに体の向きを変えますか？", "何時間おきに体の向きを変えますか？", "何時間おきに=mấy tiếng một lần"}, {"vi", "何時間に1回おむつを替えますか？", "何時間に1回おむつを替えますか？", "何時間に1回=mấy tiếng một lần おむつ=tã"},
                {"ne", "朝の薬は何錠飲みますか？", "朝の薬は何錠飲みますか？", "何錠=कति गोली"}, {"ne", "夕食後の薬は何錠ですか？", "夕食後の薬は何錠ですか？", "何錠=कति गोली"}, {"ne", "点滴は1時間に60ミリです。", "点滴は1時間に60mlです。", "点滴=सलाइन"},
                {"ne", "経管栄養は400ミリです。", "経管栄養は400mlです。", ""}, {"ne", "薬は何日分残っていますか？", "薬は何日分残っていますか？", "何日分=कति दिनको"}, {"vi", "今日は食べていないので、インスリンは打たなくて大丈夫です。", "今日は食べていないので、インスリンは注射する必要はありません。", "インスリン=insulin"},
                {"vi", "今日はインスリンは打たなくていいです。", "今日はインスリンは注射する必要はありません。", "インスリン=insulin"}, {"vi", "インスリンは打たなくていいです。", "インスリンは注射する必要はありません。", "インスリン=insulin"},
                {"vi", "血糖値が低いので、インスリンは打たなくていいです。", "血糖値が低いので、インスリンは注射する必要はありません。", "インスリン=insulin"}, {"vi", "夕食を食べなかったので、インスリンは打たなくていいですよ。", "夕食を食べなかったので、インスリンは注射する必要はありませんよ。", "インスリン=insulin"},
                {"ne", "今日はインスリンは打たなくていいです。", "今日はインスリンは注射する必要はありません。", ""}, {"ne", "血糖値が低いので、インスリンは打たなくていいです。", "血糖値が低いので、インスリンは注射する必要はありません。", ""}, {"vi", "酸素を0.5リットル下げてください。", "酸素を0.5リットル減らしてください。", ""},
                {"ne", "酸素を0.5リットル下げてください。", "酸素を0.5リットル減らしてください。", ""}, {"vi", "インスリンは打たなくていいんですか？", "インスリンは注射しなくていいんですか？", "インスリン=insulin"}, {"ne", "インスリンは打たなくていいんですか？", "インスリンは注射しなくていいんですか？", ""},
                {"ne", "3日便が出ないときは、看護師に知らせてください。", "3日間便が出ないときは、看護師に知らせてください。", "便=दिसा"}, {"ne", "薬が2錠から3錠に増えました。", "薬が2錠から増えて3錠になりました。", ""}, {"ne", "朝の薬が4錠に増えました。", "朝の薬が増えて4錠になりました。", ""},
                {"ne", "インスリンが8単位に増えました。", "インスリンが増えて8単位になりました。", "単位=युनिट"}, {"ne", "明日から2錠に増えます。", "明日から増えて2錠になります。", ""},
        }) { String in = modelInput("ja", p[0], p[1]); eq(in, p[2], "dose " + p[0] + " " + p[1]); eq(hints("ja", p[0], in), p[3], "dose hints " + p[0] + " " + p[1]); }
        // the same words in another role: units of blood, of electricity and of a school, a meal, a report
        for (String[] p : new String[][]{
                {"vi", "ja", "Bà không chịu tiêm.", "Bà không chịu tiêm.", ""}, {"vi", "ja", "Đơn vị điều dưỡng ở tầng ba.", "Đơn vị điều dưỡng ở tầng ba.", ""},
                {"vi", "ja", "Bà được truyền hai đơn vị máu.", "Bà được truyền hai đơn vị máu.", ""}, {"vi", "ja", "Uống ba ngày rồi mà chưa đỡ.", "Uống ba ngày rồi mà chưa đỡ.", ""},
                {"vi", "ja", "Mỗi bữa bà ăn được nửa bát cơm.", "Mỗi bữa bà ăn được nửa bát cơm.", ""}, {"vi", "ja", "Bà ăn nửa bát thôi.", "Bà ăn nửa bát thôi.", ""},
                {"vi", "ja", "Cách đây hai tiếng bà uống thuốc rồi.", "Cách đây hai tiếng bà uống thuốc rồi.", ""}, {"vi", "ja", "Hai nhà cách nhau năm trăm mét.", "Hai nhà cách nhau 500 mét.", ""},
                {"vi", "ja", "Cắt tóc ngắn năm phân nhé.", "Cắt tóc ngắn năm phân nhé.", ""}, {"vi", "ja", "Mới ăn được hai tuần.", "Mới ăn được hai tuần.", ""},
                {"vi", "ja", "Con mèo nhỏ mỗi ngày ăn hai lần.", "Con mèo nhỏ mỗi ngày ăn hai lần.", ""}, {"vi", "ja", "Xịt phòng hai lần rồi.", "Xịt phòng hai lần rồi.", ""},
                {"vi", "ja", "Hôm qua đau nên cho uống thuốc rồi.", "Hôm qua đau nên cho uống thuốc rồi.", ""}, {"vi", "ja", "Mua nửa gói mì.", "Mua nửa gói mì.", ""},
                {"vi", "ja", "Uống hai lít nước một ngày.", "Uống hai lít nước một ngày.", ""}, {"ne", "ja", "बिजुली पचास युनिट सकियो।", "बिजुली 50 युनिट सकियो।", ""},
                {"ne", "ja", "दुई युनिट रगत चढाइयो।", "दुई युनिट रगत चढाइयो।", "रगत चढाइयो=輸血"}, {"ne", "ja", "तीन दिन खाएर पनि निको भएन।", "तीन दिन खाएर पनि निको भएन।", ""},
                {"ne", "ja", "अक्सिजन सकियो।", "अक्सिजन सकियो।", ""}, {"ne", "ja", "भोक लागेको बेला खानुहोस्।", "भोक लागेको बेला खानुहोस्।", ""},
                {"ne", "ja", "खाना खाएपछि फलफूल खानुहोस्।", "खाना खाएपछि फलफूल खानुहोस्।", ""}, {"ne", "ja", "खानुभन्दा अगाडि हात धुनुहोस्।", "खानुभन्दा अगाडि हात धुनुहोस्।", ""},
                {"ne", "ja", "आधा प्याकेट चाउचाउ खानुभयो।", "आधा प्याकेट चाउचाउ खानुभयो।", "चाउचाउ=インスタントラーメン"}, {"ne", "ja", "ब्याट्री फेर्नुहोस्।", "ब्याट्री फेर्नुहोस्।", ""},
                {"ja", "ne", "大学で24単位取りました。", "大学で24単位取りました。", ""}, {"ja", "vi", "大学で24単位取りました。", "大学で24単位取りました。", ""}, {"ja", "ne", "くぎを4本打ってください。", "くぎを4本打ってください。", ""},
                {"ja", "vi", "くぎを4本打ってください。", "くぎを4本打ってください。", ""}, {"ja", "ne", "予防接種を2回打ちました。", "予防接種を2回打ちました。", ""}, {"ja", "vi", "予防接種を2回打ちました。", "予防接種を2回打ちました。", ""},
                {"ja", "ne", "会場の4分の3が埋まりました。", "会場の3/4が埋まりました。", ""}, {"ja", "vi", "会場の4分の3が埋まりました。", "会場の3/4が埋まりました。", ""}, {"ja", "ne", "会議室は1時間は空いています。", "会議室は1時間は空いています。", ""},
                {"ja", "vi", "会議室は1時間は空いています。", "会議室は1時間は空いています。", ""}, {"ja", "ne", "2時間は空けておいてください。", "2時間は空けておいてください。", ""}, {"ja", "vi", "2時間は空けておいてください。", "2時間は空けておいてください。", ""},
                {"ja", "ne", "体重が2キロに増えました。", "体重が2キロに増えました。", "体重=तौल"}, {"ja", "vi", "体重が2キロに増えました。", "体重が2キロに増えました。", ""}, {"ja", "ne", "お茶は、今日の分をもう飲みました。", "お茶は、今日の分をもう飲みました。", ""},
                {"ja", "vi", "お茶は、今日の分をもう飲みました。", "お茶は、今日の分をもう飲みました。", ""}, {"ja", "ne", "今日の分の仕事は終わりました。", "今日の分の仕事は終わりました。", ""}, {"ja", "vi", "今日の分の仕事は終わりました。", "今日の分の仕事は終わりました。", ""},
                {"ja", "vi", "お弁当を3日分作りました。", "お弁当を3日分作りました。", "お弁当=cơm hộp"}, {"ja", "ne", "トイレに行ってもらって助かりました。", "トイレに行ってもらって助かりました。", ""}, {"ja", "vi", "トイレに行ってもらって助かりました。", "トイレに行ってもらって助かりました。", ""},
                {"ja", "ne", "少し歩いてもらっています。", "少し歩いてもらっています。", ""}, {"ja", "vi", "少し歩いてもらっています。", "少し歩いてもらっています。", ""}, {"ja", "ne", "お茶を飲んでもらってください。", "お茶を飲んでもらってください。", "飲んでもらって=पिउन लगाउनु"},
                {"ja", "vi", "お茶を飲んでもらってください。", "お茶を飲んでもらってください。", ""}, {"ja", "ne", "牛乳を飲まないでください。", "牛乳を飲まないでください。", "飲まないでください=नपिउनुहोस्"}, {"ja", "ne", "暖房をつけっぱなしにしないでください。", "暖房をつけっぱなしにしないでください。", ""},
                {"ja", "ne", "布団をかけて寝ました。", "布団をかけて寝ました。", "布団=सिरक"}, {"ja", "vi", "布団をかけて寝ました。", "布団をかけて寝ました。", ""}, {"ja", "vi", "壁紙を貼り替えました。", "壁紙を貼り替えました。", ""},
                {"ne", "ja", "औषधि दुई चक्कीमा घटाउनुहोस्।", "औषधि दुई चक्कीमा घटाउनुहोस्।", "चक्की=錠"}, {"ne", "ja", "थोपा एक घण्टामा चालीस एमएलमा घटाउनुहोस्।", "थोपा एक घण्टामा 40 एमएलमा घटाउनुहोस्।", ""},
                {"ne", "ja", "औषधि दुई चक्कीमा घट्यो।", "औषधि दुई चक्कीमा घट्यो।", "चक्की=錠"}, {"ne", "ja", "एक लिटरमा कति गिलास हुन्छ?", "एक लिटरमा कति गिलास हुन्छ?", ""},
                {"ne", "ja", "यो अक्सिजन मास्क सफा गर्नुहोस्।", "यो अक्सिजन मास्क सफा गर्नुहोस्।", ""}, {"ne", "ja", "तीन दिनमा तौल घटाउन सकिँदैन।", "तीन दिनमा तौल घटाउन सकिँदैन।", "तौल=体重"},
                {"vi", "ja", "Thuốc giảm đau còn hai viên.", "Thuốc giảm đau còn hai viên.", ""}, {"vi", "ja", "Thuốc hạ sốt còn một gói.", "Thuốc hạ sốt còn một gói.", ""},
                {"vi", "ja", "Thuốc giảm ho còn ba viên thôi.", "Thuốc giảm ho còn ba viên thôi.", "ho=咳"}, {"vi", "ja", "Bác uống thuốc giảm đau, còn hai viên.", "Bác uống thuốc giảm đau, còn hai viên.", ""},
                {"vi", "ja", "Cân nặng giảm xuống bốn mươi ký.", "Cân nặng giảm xuống 40 kg.", ""}, {"vi", "ja", "Nhiệt độ giảm xuống ba mươi bảy độ.", "Thân nhiệt giảm xuống 37 độ.", ""},
                {"vi", "ja", "Giảm giá còn hai trăm yên.", "Giảm giá còn 200 yên.", ""}, {"vi", "ja", "Tăng giá lên ba trăm yên.", "Tăng giá lên 300 yên.", ""},
                {"vi", "ja", "Giảm oxy rồi, bà vẫn ổn.", "Giảm oxy rồi, bà vẫn ổn.", ""}, {"vi", "ja", "Còn hai viên thuốc trong hộp.", "Còn hai viên thuốc trong hộp.", ""},
                {"vi", "ja", "Bình oxy còn một nửa.", "Bình oxy còn một nửa.", ""}, {"ja", "ne", "ベッドを30度に上げてください。", "ベッドを30度に上げてください。", ""}, {"ja", "ne", "室温を25度に上げてください。", "室温を25度に上げてください。", ""},
                {"ja", "ne", "荷物を3階に上げてください。", "荷物を3階に上げてください。", ""}, {"ja", "ne", "牛乳を1リットル買ってきてください。", "牛乳を1リットル買ってきてください。", ""}, {"ja", "ne", "血圧が20下がりました。", "血圧が20下がりました。", ""},
                {"ja", "ne", "1リットルの水を机に上げてください。", "1リットルの水を机に上げてください。", ""}, {"ja", "vi", "酸素を3リットルに上げてください。", "酸素を3リットルに上げてください。", ""}, {"ja", "vi", "点滴を1時間に40mlに減らしてください。", "点滴を1時間に40mlに減らしてください。", ""},
                {"ja", "vi", "血圧が20下がりました。", "血圧が20下がりました。", ""}, {"ja", "vi", "音量を2つ上げてください。", "音量を2つ上げてください。", ""}, {"ja", "vi", "膝を少し上げてください。", "膝を少し上げてください。", ""}, {"ja", "vi", "熱が2度下がりました。", "熱が2度下がりました。", ""},
                {"vi", "ja", "Bà ăn nửa viên kẹo.", "Bà ăn nửa viên kẹo.", ""}, {"ja", "vi", "今日から半錠に減らしてください。", "今日から半錠に減らしてください。", ""}, {"ja", "ne", "薬を半分に減らしてください。", "薬を半分に減らしてください。", ""},
                {"vi", "ja", "Tăng thuốc lên hai viên, bà bị chóng mặt.", "Tăng thuốc lên hai viên, bà bị chóng mặt.", ""},
                {"vi", "ja", "Huyết áp trên 140 thì uống một viên, dưới 140 thì không uống.", "Huyết áp trên 140 thì uống một viên, nếu dưới 140 thì không uống.", ""},
                {"vi", "ja", "Sốt trên 38 độ thì uống một viên, trên 39 độ thì gọi bác sĩ.", "Sốt trên 38 độ thì uống một viên, nếu trên 39 độ thì gọi bác sĩ.", ""},
                {"ne", "ja", "प्रेसर १४० भन्दा माथि भए एक गोली दिनुहोस्, १४० भन्दा तल भए नदिनुहोस्।", "प्रेसर 140 भन्दा माथि भए एक गोली दिनुहोस्, 140 भन्दा तल भए नदिनुहोस्।", "प्रेसर=血圧"},
                {"ne", "ja", "ज्वरो ३८ भन्दा माथि भए एक चक्की खुवाउनुहोस्, ३९ भन्दा माथि भए डाक्टरलाई बोलाउनुहोस्।", "ज्वरो 38 भन्दा माथि भए एक चक्की खुवाउनुहोस्, 39 भन्दा माथि भए डाक्टरलाई बोलाउनुहोस्।", "चक्की=錠 खुवाउनुहोस्=飲ませる ज्वरो=熱"},
                {"ja", "vi", "酸素が95以上なら1リットルに下げて、90を切ったら3リットルに上げてください。", "酸素が95以上なら1リットルに下げて、90を切ったら3リットルに上げてください。", ""},
                {"ja", "vi", "上の血圧が140以上なら1錠飲ませて、140未満なら飲ませないでください。", "上の血圧が140以上なら1錠飲ませて、利用者さんに140未満なら飲ませないでください。", "利用者さん=người được chăm sóc"},
                {"ja", "vi", "熱が38度以上なら1錠、39度以上なら先生に電話してください。", "熱が38度以上なら1錠、39度以上なら先生に電話してください。", "先生=bác sĩ"},
                {"ja", "vi", "3日便が出なかったら10滴、4日出なかったら坐薬を入れてください。", "3日便が出なかったら10滴、4日出なかったら坐薬を入れてください。", "坐薬=thuốc đặt hậu môn"},
                {"ja", "ne", "上の血圧が140以上なら1錠飲ませて、140未満なら飲ませないでください。", "上の血圧が140以上なら1錠飲ませて、140未満なら飲ませないでください。", ""}, {"ja", "ne", "熱が38度以上なら1錠、39度以上なら先生に電話してください。", "熱が38度以上なら1錠、39度以上なら先生に電話してください。", "先生=डाक्टर"},
                {"vi", "ja", "Nếu oxy trên 95 thì hãy giảm. Nếu dưới 90 thì hãy tăng.", "Nếu oxy trên 95 thì hãy giảm. Nếu dưới 90 thì hãy tăng.", ""},
                {"vi", "ja", "Nếu ba ngày không đi ngoài thì uống mười giọt, bốn ngày thì đặt thuốc vào hậu môn.", "Nếu ba ngày không đi ngoài thì uống mười giọt, bốn ngày thì đặt thuốc vào hậu môn.", "đặt thuốc vào hậu môn=座薬を入れる đi ngoài=便が出る"},
                {"vi", "ja", "Trên 200 thì sáu đơn vị, dưới 200 thì bốn đơn vị.", "Nếu trên 200 thì sáu đơn vị, dưới 200 thì bốn đơn vị.", ""},
                {"vi", "ja", "Nếu huyết áp dưới 100 thì không cho uống thuốc huyết áp, báo y tá ngay.", "Nếu huyết áp dưới 100 thì không cho uống thuốc huyết áp, hãy báo cho y tá ngay.", ""},
                {"vi", "ja", "Sốt trên 38 độ rưỡi mới cho uống thuốc hạ sốt.", "Sốt trên 38,5 độ mới cho uống thuốc hạ sốt.", "thuốc hạ sốt=解熱剤"},
                {"vi", "ja", "Nếu ho ra máu thì ngưng thuốc, còn nếu chỉ ho thì cứ uống tiếp.", "Nếu ho ra máu thì ngừng uống thuốc, còn nếu chỉ ho thì cứ uống tiếp.", "ho=咳"},
                {"ne", "ja", "प्रेसर १०० भन्दा कम भए प्रेसरको औषधि नदिनुहोस्, नर्सलाई भन्नुहोस्।", "प्रेसर 100 भन्दा कम भए प्रेसरको औषधि नदिनुहोस्, नर्सलाई भन्नुहोस्।", "प्रेसरको औषधि=血圧の薬 प्रेसर=血圧 औषधि नदिनुहोस्=薬を飲ませないでください"},
                {"ne", "ja", "नाडी ५० भन्दा कम भए मुटुको औषधि नदिनुहोस्।", "नाडी 50 भन्दा कम भए मुटुको औषधि नदिनुहोस्।", "औषधि नदिनुहोस्=薬を飲ませないでください"},
                {"ne", "ja", "ज्वरो ३८ भन्दा माथि भए मात्र औषधि दिनुहोस्।", "ज्वरो 38 भन्दा माथि भए मात्र औषधि दिनुहोस्।", "ज्वरो=熱"},
                {"ja", "vi", "血糖値が70を切ったらインスリンは打たないで、砂糖水を飲ませてください。", "血糖値が70を切ったらインスリンは打たないで、利用者さんに砂糖水を飲ませてください。", "打た=tiêm インスリン=insulin 利用者さん=người được chăm sóc"},
                {"ja", "vi", "血圧が100を下回ったら、血圧の薬は飲ませないで看護師に知らせてください。", "血圧が100を下回ったら、血圧の薬は飲ませないで看護師に知らせてください。", ""}, {"ja", "vi", "脈が50以下なら、心臓の薬は止めておいてください。", "脈が50以下なら、心臓の薬は止めておいてください。", ""},
                {"ja", "vi", "38度5分以上のときだけ、解熱剤を飲ませてください。", "38.5度以上のときだけ、利用者さんに解熱剤を飲ませてください。", "利用者さん=người được chăm sóc"},
                {"ja", "ne", "血圧が100を下回ったら、血圧の薬は飲ませないで看護師に知らせてください。", "血圧が100を下回ったら、血圧の薬は飲ませないで看護師に知らせてください。", ""}, {"ja", "ne", "脈が50以下なら、心臓の薬は止めておいてください。", "脈が50以下なら、心臓の薬は止めておいてください。", ""},
                {"ja", "ne", "38度5分以上のときだけ、解熱剤を飲ませてください。", "38度5分以上のときだけ、利用者さんに解熱剤を飲ませてください。", "利用者さん=सेवाग्राही"}, {"ja", "ne", "2日熱が下がらなかったら、先生に電話してください。", "2日熱が下がらなかったら、先生に電話してください。", "先生=डाक्टर"},
                {"vi", "ja", "Bà hay táo bón nên cho bà uống nhiều nước.", "Bà hay táo bón nên cho bà uống nhiều nước.", ""}, {"ja", "ne", "4日も便が出ていません。", "利用者さんは4日間も便が出ていません。", "便=दिसा 利用者さん=सेवाग्राही"},
                {"ja", "ne", "朝8単位、夕方10単位です。", "朝8単位、夕方10単位です。", ""}, {"ja", "vi", "朝8単位、夕方10単位です。", "朝8単位、夕方10単位です。", ""},
                {"vi", "ja", "Mạch đập dưới 50 thì không cho bà uống thuốc tim.", "Mạch đập dưới 50 thì không cho bà uống thuốc tim.", "Mạch=脈"},
                {"vi", "ja", "Nhịp tim dưới 50 thì không cho bà uống thuốc tim.", "Nhịp tim dưới 50 thì không cho bà uống thuốc tim.", ""}, {"vi", "ja", "Mạch 48, thấp quá.", "Mạch là 48, thấp quá.", "Mạch=脈拍"},
                {"ne", "ja", "इन्सुलिन लगाएर मात्र खाना दिनुहोस्।", "इन्सुलिन लगाएर मात्र खाना दिनुहोस्।", ""},
                {"ne", "ja", "इन्सुलिन लगाएपछि मात्र खाना खुवाउनुहोस्।", "इन्सुलिन लगाएपछि मात्र खाना खुवाउनुहोस्।", "खुवाउनुहोस्=食べさせてください"},
                {"ne", "ja", "औषधि खुवाएर मात्र सुताउनुहोस्।", "औषधि खुवाएर मात्र सुताउनुहोस्।", "खुवाएर=飲ませる सुताउनुहोस्=寝かせてください"},
                {"ne", "ja", "औषधि खुवाएपछि मात्र सुताउनुहोस्।", "औषधि खुवाएपछि मात्र सुताउनुहोस्।", "खुवाएपछि=飲ませる सुताउनुहोस्=寝かせてください"}, {"ja", "vi", "朝の薬は何錠ですか？", "朝の薬は何錠ですか？", ""},
                {"ja", "vi", "朝のインスリンはもう打ちましたか？", "朝のインスリンはもう打ちましたか？", "打ち=tiêm インスリン=insulin"}, {"ja", "ne", "朝のインスリンはもう打ちましたか？", "朝のインスリンはもう打ちましたか？", "打=सुई लगाउनु"},
                {"ja", "vi", "この薬は1回何錠飲みますか？", "この薬は1回何錠飲みますか？", ""}, {"ja", "vi", "目薬は何滴ですか？", "目薬は何滴ですか？", "目薬=thuốc nhỏ mắt"}, {"ja", "vi", "粉薬は何包飲ませましたか？", "粉薬は何包利用者さんに飲ませましたか？", ""},
                {"ja", "vi", "点滴は1時間に何ミリですか？", "点滴は1時間に何ミリですか？", ""}, {"ja", "vi", "薬は何日分ありますか？", "薬は何日分ありますか？", ""}, {"ja", "ne", "目薬は何滴ですか？", "目薬は何滴ですか？", ""},
                {"ja", "ne", "粉薬は何包飲ませましたか？", "粉薬は何包利用者さんに飲ませましたか？", "利用者さん=सेवाग्राही"}, {"ja", "ne", "何時間おきに飲みますか？", "何時間おきに飲みますか？", ""}, {"ja", "ne", "酸素は何リットルですか？", "酸素は何リットルですか？", ""},
                {"vi", "ja", "Sáng nay tiêm mấy đơn vị?", "Sáng nay tiêm mấy đơn vị?", ""}, {"vi", "ja", "Bà uống mấy viên?", "Bà uống mấy viên?", ""}, {"vi", "ja", "Nhỏ mấy giọt vậy chị?", "Nhỏ mấy giọt vậy?", ""},
                {"vi", "ja", "Thuốc bột uống mấy gói?", "Thuốc bột uống mấy gói?", ""}, {"vi", "ja", "Insulin tối nay mấy đơn vị ạ?", "Insulin tối nay mấy đơn vị ạ?", ""},
                {"ne", "ja", "आँखामा कति थोपा हाल्ने?", "आँखामा कति थोपा हाल्ने?", ""}, {"ja", "vi", "今日は食べていないので、インスリンは打つ必要はありません。", "今日は食べていないので、インスリンは打つ必要はありません。", "打つ=tiêm インスリン=insulin"},
                {"ja", "vi", "今日は食べていないので、インスリンの注射は要りません。", "今日は食べていないので、インスリンの注射は要りません。", "インスリン=insulin"}, {"ja", "vi", "今日は食べていないので、インスリンの注射はしなくていいです。", "今日は食べていないので、インスリンの注射はしなくていいです。", "インスリン=insulin"},
                {"vi", "ja", "Uống thuốc mấy tiếng một lần?", "Thuốc mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"}, {"ja", "vi", "今日はインスリンは注射する必要はありません。", "今日はインスリンは注射する必要はありません。", "インスリン=insulin"},
                {"ja", "vi", "インスリンは注射する必要はありませんよ。", "インスリンは注射する必要はありませんよ。", "インスリン=insulin"}, {"ja", "ne", "酸素を1.5リットルにしてください。", "酸素を1.5リットルにしてください。", ""},
                {"ne", "ja", "अक्सिजन डेढ लिटर गर्नुहोस्।", "अक्सिजन 1.5 लिटर गर्नुहोस्।", ""}, {"ja", "ne", "インスリンは注射する必要はありませんよ。", "インスリンは注射する必要はありませんよ。", ""},
                {"ja", "vi", "今日は食べていないので、インスリンは注射する必要はありません。", "今日は食べていないので、インスリンは注射する必要はありません。", "インスリン=insulin"}, {"ja", "ne", "今日はインスリンは注射する必要はありません。", "今日はインスリンは注射する必要はありません。", ""},
                {"ja", "ne", "血糖値が低いので、インスリンは注射する必要はありません。", "血糖値が低いので、インスリンは注射する必要はありません。", ""}, {"ja", "vi", "酸素を1.5リットルにしてください。", "酸素の流量は毎分1.5リットルにしてください。", ""},
                {"ja", "ne", "今日は食べていないので、インスリンは注射する必要はありません。", "今日は食べていないので、インスリンは注射する必要はありません。", ""}, {"vi", "ja", "Uống thuốc giảm đau mấy tiếng một lần?", "Thuốc giảm đau mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
                {"ja", "ne", "インスリンはもう打たなくていいですよ。", "インスリンはもう打たなくていいですよ。", "打=सुई लगाउनु"}, {"ja", "ne", "注射は打たなくていいです。", "注射は打たなくていいです。", ""}, {"ja", "vi", "注射は打たなくていいです。", "注射は打たなくていいです。", ""},
                {"ne", "ja", "पानी आधा लिटर मात्र दिनुहोस्।", "पानी 500 ml मात्र दिनुहोस्।", ""},
                {"vi", "ja", "Bà đi ngoài xong rồi, chị đặt thuốc lên bàn giúp em.", "Bà đi ngoài xong rồi, chị hãy đặt thuốc lên bàn.", "đi ngoài=便が出る"},
                {"vi", "ja", "Ông đi cầu rồi, em đặt thuốc ở đầu giường nhé.", "Ông đi cầu rồi, em sẽ đặt thuốc ở đầu giường nhé.", "đi cầu=便が出る đầu giường=枕元"}, {"vi", "ja", "Mấy giờ uống thuốc?", "Mấy giờ thì uống thuốc?", ""},
                {"vi", "ja", "Mấy tiếng nữa thì xong?", "Mấy tiếng nữa thì xong?", ""}, {"vi", "ja", "Mấy giờ thì cho bà ăn thêm một lần nữa?", "Mấy giờ thì cho bà ăn thêm một lần nữa?", ""},
                {"vi", "ja", "Buổi sáng uống một ly nước ấm.", "Buổi sáng uống một ly nước ấm.", "nước ấm=お湯"}, {"vi", "ja", "Bà mua táo cho cháu.", "Bà mua táo cho cháu.", ""},
                {"vi", "ja", "Nửa lít nước mắm là đủ rồi.", "Nửa lít nước mắm là đủ rồi.", ""}, {"vi", "ja", "Trời trên 30 độ thì tăng điều hòa lên một chút.", "Trời trên 30 độ thì tăng điều hòa lên một chút.", ""},
                {"vi", "ja", "Giảm cân thì tốt, tăng cân thì không tốt.", "Giảm cân thì tốt, tăng cân thì không tốt.", ""}, {"vi", "ja", "Mỗi ngày bà đi bộ một lần.", "Mỗi ngày bà đi bộ một lần.", ""},
                {"vi", "ja", "Cách mấy nhà thì tới nơi?", "Cách mấy nhà thì tới nơi?", ""}, {"vi", "ja", "Uống được mấy ngày một lần thì cũng khó nói.", "Uống được mấy ngày một lần thì cũng khó nói.", ""},
                {"vi", "ja", "Bà có thể giảm cân nếu ăn ít cơm.", "Bà có thể giảm cân nếu ăn ít cơm.", ""}, {"ne", "ja", "कति घण्टामा पुगिन्छ?", "कति घण्टामा पुगिन्छ?", ""},
                {"ne", "ja", "दिनमा कति पटक दिने?", "दिनमा कति पटक दिने?", ""}, {"ne", "ja", "पानी आधा लिटर दिनुहोस्।", "पानी 500 ml दिनुहोस्।", ""},
                {"ne", "ja", "यो महिना बिजुली कति युनिट आयो?", "यो महिना बिजुली कति युनिट आयो?", ""}, {"ne", "ja", "ज्याकेट लगाएर मात्र बाहिर जानुहोस्।", "ज्याकेट लगाएर मात्र बाहिर जानुहोस्।", ""},
                {"ne", "ja", "चश्मा नलगाउनुहोस्, आँखा पोल्छ।", "चश्मा नलगाउनुहोस्, आँखा पोल्छ।", "चश्मा=眼鏡"}, {"ne", "ja", "कतिवटा रोटी दिने?", "कतिवटा रोटी दिने?", ""},
                {"ja", "ne", "頭を打たないように気をつけてください。", "頭を打たないように気をつけてください。", ""}, {"ja", "vi", "頭を打たないように気をつけてください。", "頭を打たないように気をつけてください。", ""}, {"ja", "ne", "大学の授業は、60点以上なら2単位もらえます。", "大学の授業は、60点以上なら2単位もらえます。", ""},
                {"ja", "vi", "大学の授業は、60点以上なら2単位もらえます。", "大学の授業は、60点以上なら2単位もらえます。", ""}, {"ja", "ne", "薬が何錠か残っています。", "薬が何錠か残っています。", ""}, {"ja", "ne", "8月3日便が届きませんでした。", "8月3日便が届きませんでした。", ""},
                {"ja", "ne", "3日は便が出ませんでした。", "3日は便が出ませんでした。", "便=दिसा"}, {"ja", "ne", "15日便が出ていません。", "利用者さんは15日便が出ていません。", "利用者さん=सेवाग्राही"}, {"ja", "ne", "この布は60ミリの幅です。", "この布は60ミリの幅です。", ""},
                {"ja", "vi", "インスリンの単位を間違えないでください。", "インスリンの単位を間違えないでください。", "インスリン=insulin"}, {"ja", "ne", "血圧が高いなら、頭を打たないように気をつけて。", "血圧が高いなら、頭を打たないように気をつけて。", ""},
                {"ja", "vi", "何時間か休んでください。", "何時間か休んでください。", ""}, {"ja", "ne", "砂糖を水に入れてください。", "砂糖を水に入れてください。", ""}, {"ja", "vi", "何錠か飲ませました。", "何錠か飲ませました。", ""},
                {"ja", "vi", "今日のご飯は何がいいですか？", "今日のご飯は何がいいですか？", ""}, {"vi", "ja", "Nước đường ống bị rò.", "Nước đường ống bị rò.", ""}, {"vi", "ja", "Hôm nay bà bị đau bụng.", "Hôm nay bà bị đau bụng.", ""},
                {"vi", "ja", "Bà quên uống thuốc huyết áp.", "Bà quên uống thuốc huyết áp.", ""}, {"ja", "ne", "ご飯はご自分で食べてもらってください。", "ご飯はご自分で食べてもらってください。", "食べてもらって=खान लगाउनु"},
                {"ja", "ne", "点滴の針は25ミリです。", "点滴の針は25ミリです。", "点滴=सलाइन"}, {"ja", "ne", "3日便が届かないと困ります。", "3日便が届かないと困ります。", ""}, {"ja", "vi", "ご自分で手を上げてもらってください。", "ご自分で手を上げてもらってください。", ""},
                {"ja", "ne", "利用者さんが30人に増えました。", "利用者さんが30人に増えました。", "利用者さん=सेवाग्राही"}, {"ne", "ja", "डाक्टर आउनुभयो।", "डाक्टर आउनुभयो।", ""},
        }) { String in = modelInput(p[0], p[1], p[2]); eq(in, p[3], "no dose " + p[2]); eq(hints(p[0], p[1], in), p[4], "no dose, hints " + p[1] + " " + p[2]); }
        for (String[] p : new String[][]{
                {"今日は800mlしか飲まれました。", "今日は800mlだけ飲まれました。"}, {"10歩しか歩けました、疲れました。", "10歩だけ歩けました、疲れました。"}, {"半分しか食べました。", "半分だけ食べました。"},
                {"2人しかいません。", "2人しかいません。"}, {"3回しか行かずに帰りました。", "3回しか行かずに帰りました。"}, {"2錠しかないので、頼みました。", "2錠しかないので、頼みました。"},
                {"5分しか待てないと言いました。", "5分しか待てないと言いました。"}, {"しかし、今日は来ました。", "しかし、今日は来ました。"},
        }) eq(JaNeTranslator.finishJa(p[0], "आज"), p[1], "only " + p[0]);
    }

    /** emergencies: breathing, pulse, cannot be woken, choking, burns, what was drunk by mistake; made-up sentences read on the phone's own model and the public one (2026-12-31).
     *  From, to, sentence, what the model is given ("" = the sentence itself), hints */
    /** Words with two senses, choking and things swallowed by mistake (Nepali). */
    private static void twoSenses1231() {
        for (String[] p : new String[][]{
            {"ja", "ne", "火を消さないでください。", "消さないで=निभाउनु हुँदैन"},
            {"ja", "ne", "データを消さないでください。", "消さないで=मेटाउनु हुँदैन"},
            {"ja", "ne", "電源を入れないでください。", "入れないで=अन गर्नु हुँदैन"},
            {"ja", "ne", "部屋に人を入れないでください。", "入れないで=भित्र आउन दिनु हुँदैन"},
            {"ja", "ne", "食べ過ぎに注意してください。", "食べ過ぎに注意してください=धेरै खानु हुँदैन"},
            {"ja", "ne", "お酒の飲み過ぎに気をつけてください。", "飲み過ぎに気をつけてください=धेरै नपिउनुहोस्"},
            {"ja", "ne", "赤いボタンを押さないでください。", "押さないでください=नथिच्नुहोस्"},
            {"ja", "ne", "会議の時間を伸ばさないでください。", "伸ばさないで=बढाउनु हुँदैन"},
            {"ja", "ne", "派遣会社に電話しました。", "派遣会社=म्यानपावर कम्पनी"},
            {"ja", "ne", "ツボを押すと気持ちいいです。", "ツボ=एक्युप्रेसर बिन्दु"},
            {"ja", "ne", "利用者さんが転びました。", "利用者さん=सेवाग्राही"},
            {"ne", "ja", "दायाँ पट्टी फर्कनुहोस्।", ""},
            {"ne", "ja", "घाउमा पट्टी बाँध्नुहोस्।", "पट्टी=包帯"},
            {"ne", "ja", "साबुनको चक्की दिनुहोस्।", "साबुनको चक्की=固形石けん"},
            {"ne", "ja", "चर्चको सिस्टर आउनुभयो।", "चर्चको सिस्टर=教会のシスター"},
            {"ne", "ja", "सिस्टर, यता आउनुहोस्।", ""},
            {"ja", "ne", "吸入は6時間ごとです。", "吸入=इन्हेलर"}, {"ja", "ne", "吸入薬はどこですか？", "吸入薬=इन्हेलर औषधि"}, {"ja", "ne", "吸入をしてください。", "吸入をし=इन्हेलर लिनु"}, {"ja", "ne", "酸素の吸入は続けてください。", ""},
            {"ja", "ne", "かゆがっています。", "かゆがって=चिलाइरहेको"},
            {"ne", "ja", "औषधि तीनवटा दिनको एक पटक दिनुहोस्।", "तीनवटा=1回3錠 दिनको एक पटक=1日1回"},
            {"ne", "ja", "स्याउ तीनवटा दिनुहोस्।", ""},
            {"ja", "ne", "廊下を走らないでください。", "走らないでください=दौड्नु हुँदैन"},
            {"ja", "ne", "廊下を走らないで、歩いてください。", "走らないで=नदौडीकन"},
            {"ja", "ne", "薬を取り違えました。", "取り違えました=साटियो"},
            {"ja", "ne", "朝食はおかゆです。", "おかゆ=जाउलो"},
            {"ja", "ne", "娘さんが来ました。", "娘さん=उहाँकी छोरी"},
            {"ja", "ne", "田中さんの娘さんが来ました。", ""},
            {"ja", "ne", "転んだのは私ではなく、田中さんが転びました。", "私ではなく=म होइन"},
            {"ja", "ne", "食後30分に飲みます。", "食後=खाना खाएपछि"},
            {"ja", "ne", "先生が来るまで待ってください。", "先生=डाक्टर 来るまで=आउन्जेल"},
            {"ne", "ja", "बाजे सुत्नुभयो।", "बाजे=おじいさん"},
            {"ja", "ne", "お風呂では側を離れないでください。", "側を離れないでください=छेउ छोड्नु हुँदैन"},
            {"ja", "ne", "ふらつきがないか見てください。", "ふらつき=लरखराउने समस्या"}, {"ja", "ne", "立ち上がるとふらつきました。", "ふらつ=लरखराउनु"},
            {"ja", "ne", "転んだことを隠さずに看護師に伝えてください。", "隠さずに=नलुकाईकन"},
            {"ja", "ne", "中央自動車道で雪が降っています。", "中央自動車道=चुओ राजमार्ग"}, {"ja", "ne", "このグループは結成20周年です。", "結成20周年=गठन भएको 20 वर्ष"},
            {"ja", "ne", "意識がはっきりしません。", "意識がはっきりしません=होस राम्रोसँग नभएको"}, {"ja", "ne", "記憶がはっきりしません。", ""},
            {"ja", "ne", "薬のことは介護職だけで決めないでください。", "介護職=केयरगिभर"}, {"ja", "ne", "避難経路を確認しましょう。", "避難経路=निकासी बाटो"}, {"ja", "ne", "車の揺れで気分が悪くなりました。", ""},
            {"ja", "ne", "朝なのに起きません。", "起きません=ब्युँझिनुहुन्न"}, {"ja", "ne", "地震は起きません。", ""},
            {"ja", "ne", "むせたら、前かがみにしてください。", "むせたら=सर्कियो भने"},
            {"ja", "ne", "お昼はむせずに全部食べました。", "むせずに=नसर्किकन"},
            {"ja", "ne", "口をゆすがせてください。", "口をゆすがせ=कुल्ला गराउनुहोस्"},
            {"ja", "ne", "部屋を片付けてください。", ""},
            {"ja", "ne", "はさみを片付けてください。", "片付け=ठाउँमा राख्नु"},
            {"ne", "ja", "सर्केमा तुरुन्तै रोक्नुहोस्।", "सर्केमा=むせたら"},
            {"ne", "ja", "हजुरआमालाई सर्क्यो।", "सर्क्यो=むせた"},
            {"ne", "ja", "बेड अलि यता सर्क्यो।", ""},
            {"ne", "ja", "भुइँ चिप्लो छ, लड्नुहोला।", "लड्नुहोला=転びますよ"},
            {"ne", "ja", "उहाँसँग लड्नुहोला।", ""},
            {"ne", "ja", "उहाँले मट्टितेल पिउनुभयो।", "मट्टितेल=灯油"},
            {"ne", "ja", "नसर्कियोस् भनेर बिस्तारै खुवाउनुहोस्।", "नसर्कियोस् भनेर=むせないように बिस्तारै खुवाउनुहोस्=ゆっくり食べさせてください"},
        }) eq(hints(p[0], p[1], p[2]), p[3], "hint " + p[0] + ">" + p[1] + " " + p[2]);
    }

    private static void emergencies1231() {
        for (String[] p : new String[][]{
                {"ja", "ne", "AEDの電源は切らないでください。", "", "切らないで=बन्द नगर्नुहोस्"}, {"ja", "ne", "あごを上げて、気道を確保してください。", "", "あご=चिउँडो"}, {"ja", "ne", "お餅がのどに詰まりました。", "利用者さんののどにお餅が詰まりました。", "お餅=मोची 利用者さん=सेवाग्राही"},
                {"ja", "ne", "けいれんは何分続きましたか。", "", "何分=कति मिनेट けいれん=काँप्ने दौरा"}, {"ja", "ne", "すぐ戻るので、そばにいてください。", "", "そばにいて=साथमै बस्नु"}, {"ja", "ne", "そばについていてください。", "", "そばについていて=साथमै बस्नु"},
                {"ja", "ne", "やけどをしました。すぐに水で冷やしてください。", "", "やけどをしました=पोलेको छ"}, {"ja", "ne", "ショックは必要ありません。胸骨圧迫を続けてください。", "電気ショックは必要ありません。胸骨圧迫を続けてください。", "電気ショック=बिजुलीको झट्का 胸骨圧迫=छाती थिच्ने"},
                {"ja", "ne", "ハンカチで口と鼻をおおってください。", "", "ハンカチ=रुमाल"}, {"ja", "ne", "ペースメーカーを避けて貼ってください。", "", "ペースメーカーを避けて=पेसमेकर भएको ठाउँ छोडेर"}, {"ja", "ne", "余震があるかもしれません。", "", "余震=भूकम्पको अर्को झट्का"},
                {"ja", "ne", "停電で酸素の機械が止まりました。", "", "停電=बिजुली गएको"}, {"ja", "ne", "刺さったものは抜かないでください。", "", "刺さったもの=घोपिएको चीज"}, {"ja", "ne", "動かさずに、そのまま待ってください。", "動かさないで、そのまま待ってください。", "動かさないで=नचलाईकन"},
                {"ja", "ne", "口に物を入れないでください。", "", "口に物=मुखमा केही पनि 入れないでください=नहाल्नुहोस्"}, {"ja", "ne", "吐かせないでください。", "吐かせようとしないでください。", "吐かせようとしないで=बान्ता नगराउनुहोस्"},
                {"ja", "ne", "吸引器を持ってきてください。", "", "吸引器=सक्सन मेसिन"}, {"ja", "ne", "回復体位にしてください。", "", "回復体位=कोल्टे सुताउने अवस्था"}, {"ja", "ne", "強く、速く、絶え間なく押してください。", "", "押し=थिच्नु"},
                {"ja", "ne", "後ろから抱えて、お腹を突き上げてください。", "", "お腹を突き上げ=पेट माथितिर जोडले धकेल्नु"}, {"ja", "ne", "息を吹き込んでください。", "", "息を吹き込んで=मुखमा सास फुक्नु"},
                {"ja", "ne", "折れた所は動かさないで、添え木で固定してください。", "", "折れた所=भाँचिएको ठाउँ 添え木で固定=काम्रो बाँध्नु 動かさないで=नचलाईकन"}, {"ja", "ne", "揺さぶらないでください。", "", "揺さぶらないで=नहल्लाउनु"},
                {"ja", "ne", "揺すらないでください。", "", "揺すらないで=नहल्लाउनु"}, {"ja", "ne", "救急車が来たら、玄関まで案内してください。", "救急車が来たら、救急隊の人を玄関まで案内してください。", "案内して=बाटो देखाउनु 救急隊の人=एम्बुलेन्स टोली 救急車=एम्बुलेन्स"},
                {"ja", "ne", "救急隊が来るまで、胸骨圧迫を続けてください。", "", "救急隊=एम्बुलेन्स टोली 来るまで=नआउन्जेल 胸骨圧迫=छाती थिच्ने"}, {"ja", "ne", "普通に息をしていなければ、胸骨圧迫を始めてください。", "普段どおりの息をしていなければ、胸骨圧迫を始めてください。", "胸骨圧迫=छाती थिच्ने"},
                {"ja", "ne", "水ぶくれは破らないでください。", "", "破らないで=नफुटाउनुहोस् 水ぶくれ=पानी भरिएको फोका"}, {"ja", "ne", "水ぶくれをつぶさないでください。", "", "つぶさないで=नफुटाउनुहोस् 水ぶくれ=पानी भरिएको फोका"},
                {"ja", "ne", "水ぶくれを潰さないでください。", "", "潰さないで=नफुटाउनुहोस् 水ぶくれ=पानी भरिएको फोका"}, {"ja", "ne", "水を少しずつ飲ませてください。", "", "少しずつ飲ませて=अलि अलि गरी खुवाउनु"},
                {"ja", "ne", "煙を吸わないで、姿勢を低くして逃げてください。", "", "煙を吸わない=धुवाँ नसुँघ्ने 姿勢を低くして=निहुरिएर"}, {"ja", "ne", "煙を吸わないように、低い姿勢で逃げてください。", "", "煙を吸わない=धुवाँ नसुँघ्ने 低い姿勢で=निहुरिएर"},
                {"ja", "ne", "玄関で救急車を待って、案内してください。", "", "案内して=बाटो देखाउनु 救急車=एम्बुलेन्स"}, {"ja", "ne", "疲れる前に、ほかの人と交代してください。", "", "交代して=पालो फेर्नु"}, {"ja", "ne", "瞳の大きさが左右で違います。", "", "瞳=आँखाको नानी"},
                {"ja", "ne", "背中を強く叩いてください。", "", "叩い=हान्नु"}, {"ja", "ne", "胸が上がるのを確認してください。", "", "胸が上がる=छाती माथि उठेको"}, {"ja", "ne", "胸骨圧迫を代わってください。", "私の代わりに胸骨圧迫をしてください。", "胸骨圧迫=छाती थिच्ने"},
                {"ja", "ne", "脈が触れないので、心臓マッサージを始めます。", "", "脈が触れない=नाडी भेटिँदैन 心臓マッサージ=सीपीआर (छाती थिच्ने)"}, {"ja", "ne", "脈が触れなければ、すぐにAEDを使ってください。", "", "脈が触れなければ=नाडी भेटिएन भने"},
                {"ja", "ne", "脈が触れません。", "", "脈が触れません=नाडी भेटिँदैन"}, {"ja", "ne", "電気ショックが必要です。", "", "電気ショック=बिजुलीको झट्का"}, {"ja", "ne", "頭を動かさずに、そのまま待っていてください。", "", "頭=टाउको"},
                {"ja", "ne", "鼻血が出たら、下を向いて鼻をつまんでください。", "", "鼻をつまん=नाक च्याप्नु 下を向いて=टाउको तल झुकाएर"}, {"ja", "vi", "1分間に100回から120回のペースで押してください。", "", "押し=ấn"},
                {"ja", "vi", "30回押したら、2回息を吹き込んでください。", "", "吹き込=thổi hơi vào"}, {"ja", "vi", "AEDのパッドを胸に貼ってください。", "", "AEDのパッド=miếng dán điện cực của AED"},
                {"ja", "vi", "AEDの電極パッドを貼ってください。", "", "AEDの電極パッド=miếng dán điện cực của AED"}, {"ja", "vi", "あなたは119番に電話して、あなたはAEDを持ってきてください。", "あなたは119番に電話してください。あなたはAEDを持ってきてください。", ""},
                {"ja", "vi", "ご家族に連絡してください。", "", "ご家族に連絡=liên lạc với người nhà"}, {"ja", "vi", "すぐに心臓マッサージをしてください。", "利用者さんにすぐに心臓マッサージをしてください。", "すぐに心臓マッサージ=ép tim ngay 利用者さん=người được chăm sóc"},
                {"ja", "vi", "そばについていてください。", "", "そばについていて=ở bên cạnh trông chừng"}, {"ja", "vi", "みんな離れて！", "", "離れて=tránh xa ra"}, {"ja", "vi", "インスリンは打たないでください。", "", "打た=tiêm インスリン=insulin"},
                {"ja", "vi", "インスリンを打ちましたか。", "", "打ち=tiêm インスリン=insulin"}, {"ja", "vi", "インスリンを打ったのに、ご飯を食べていません。", "", "打った=tiêm インスリン=insulin"}, {"ja", "vi", "インスリンを打ってください。", "", "打って=tiêm インスリン=insulin"},
                {"ja", "vi", "インスリンを打つ時間です。", "", "打つ=tiêm インスリン=insulin"}, {"ja", "vi", "インスリンを自分で打てますか。", "", "打て=tiêm インスリン=insulin"},
                {"ja", "vi", "スポーツドリンクを少しずつ飲ませてください。", "", "少しずつ飲ませて=cho uống từng chút một スポーツドリンク=nước điện giải"}, {"ja", "vi", "スポーツドリンクを飲ませてください。", "", "スポーツドリンク=nước điện giải"},
                {"ja", "vi", "パッドがしっかり貼られていません。", "", "パッド=miếng dán"}, {"ja", "vi", "パッドを右胸と左のわき腹に貼ってください。", "", "パッド=miếng dán điện cực 左のわき腹=sườn trái"},
                {"ja", "vi", "ペースメーカーを避けて貼ってください。", "", "ペースメーカーを避けて=tránh chỗ có máy tạo nhịp tim"}, {"ja", "vi", "今からショックをします、離れてください！", "患者さんに今から電気ショックをします、離れてください！", "電気ショック=sốc điện 離れて=tránh xa ra"},
                {"ja", "vi", "余震があるかもしれません。", "", "余震=dư chấn"}, {"ja", "vi", "全員離れてください。電気が流れます。", "", "電気が流れ=có dòng điện chạy qua 離れて=tránh xa ra"},
                {"ja", "vi", "動かさずに、そのまま待ってください。", "動かさないで、そのまま待ってください。", "動かさないで=đừng di chuyển bác ấy"}, {"ja", "vi", "右足に力が入らないと言っています。", "", "右足に力が入らない=chân phải không có sức"},
                {"ja", "vi", "吐かせないでください。", "吐かせようとしないでください。", ""}, {"ja", "vi", "左半身が動きません。", "", "左半身=nửa người bên trái"}, {"ja", "vi", "左半身に力が入りません。", "", "左半身に力が入りません=nửa người bên trái không còn sức"},
                {"ja", "vi", "強く、速く、絶え間なく押してください。", "", "速く=nhanh 押し=ấn"}, {"ja", "vi", "急に右半身がしびれてきたそうです。", "", "右半身=nửa người bên phải"}, {"ja", "vi", "息が弱くなっています。", "", "息が弱=hơi thở yếu"},
                {"ja", "vi", "押したあとは、胸が元の高さに戻るまで力を抜いてください。", "", "力を抜いて=thả lỏng tay"}, {"ja", "vi", "揺すらないでください。", "", "揺すらないで=đừng lắc mạnh"},
                {"ja", "vi", "救急車が来たら、玄関まで案内してください。", "救急車が来たら、救急隊の人を玄関まで案内してください。", ""}, {"ja", "vi", "普段どおりの息をしていなければ、胸骨圧迫を始めてください。", "", "胸骨圧迫=ép tim"},
                {"ja", "vi", "最後に元気だったのは何時ですか。", "", "最後に元気だった=lần cuối còn khỏe"}, {"ja", "vi", "最後に普段どおりだったのはいつですか。", "", "最後に普段どおりだった=lần cuối còn khỏe"},
                {"ja", "vi", "水ぶくれをつぶさないでください。", "", "水ぶくれ=bọng nước つぶさないで=đừng làm vỡ"}, {"ja", "vi", "水を少しずつ飲ませてください。", "", "少しずつ飲ませて=cho uống từng chút một"}, {"ja", "vi", "添え木を当ててください。", "", "添え木=nẹp"},
                {"ja", "vi", "無理に起こさないでください。", "", "無理に起こさないで=đừng cố dựng dậy"}, {"ja", "vi", "疲れたら、交代してください。", "疲れたら、ほかの人と交代してください。", ""}, {"ja", "vi", "瞳の大きさが左右で違います。", "", "瞳=đồng tử"},
                {"ja", "vi", "瞳孔が開いています。", "利用者さんの瞳孔が開いています。", "瞳孔=đồng tử 利用者さん=người được chăm sóc"}, {"ja", "vi", "胸が上がるのを確認してください。", "", "胸が上がる=lồng ngực phồng lên"}, {"ja", "vi", "胸骨圧迫を代わってください。", "私の代わりに胸骨圧迫をしてください。", "胸骨圧迫=ép tim"},
                {"ja", "vi", "足に力が入らなくて、立てません。", "", "足に力が入らなく=chân không có sức"}, {"ja", "vi", "離れてください。今から電気ショックをします。", "離れてください。患者さんに今から電気ショックをします。", "電気ショック=sốc điện 離れて=tránh xa ra"},
                {"ja", "vi", "電気ショックをします。離れてください。", "患者さんに電気ショックをします。離れてください。", "電気ショック=sốc điện 離れて=tránh xa ra"}, {"ja", "vi", "骨が折れているかもしれません。", "", "骨が折れ=gãy xương"},
                {"ne", "ja", "अचानक बोली लरबरायो।", "", "बोली लरबरायो=ろれつが回らない"}, {"ne", "ja", "आँखा एकातिर मात्र हेर्नुहुन्छ।", "", "आँखा एकातिर मात्र हेर्नुहुन्छ=目が片方ばかり向いています"},
                {"ne", "ja", "उठाउँदा पनि उठ्नुहुन्न भने नर्सलाई बोलाउनुहोस्।", "", "उठाउँदा पनि उठ्नुहुन्न भने=起こしても起きなければ"}, {"ne", "ja", "उहाँ उठाउँदा पनि उठ्नुहुन्न।", "", "उठाउँदा पनि उठ्नुहुन्न=起こしても起きません"},
                {"ne", "ja", "उहाँ लडेको पन्ध्र मिनेट भयो।", "उहाँ लडेको 15 मिनेट भइसक्यो।", "लडेको=転んだ"}, {"ne", "ja", "उहाँ लड्नुभयो, आधा घण्टा भयो।", "उहाँ लड्नुभएको आधा घण्टा भइसक्यो।", ""},
                {"ne", "ja", "उहाँले जवाफ दिनुहुन्न, सास त फेरिरहनुभएको छ।", "", "सास त फेरिरहनुभएको छ=息はしています"}, {"ne", "ja", "एईडी कहाँ छ?", "", "एईडी=AED"},
                {"ne", "ja", "एक्लै नछोड्नुहोस्, म नर्स बोलाउँछु।", "", "एक्लै नछोड्नु=一人にしないで"}, {"ne", "ja", "एक्सरे खिच्दा सास नफेर्नुहोस्।", "एक्सरे खिच्दा सास रोक्नुहोस्।", "सास रोक्नुहोस्=息を止めてください एक्सरे=レントゲン"},
                {"ne", "ja", "कडा भुइँमा उत्तानो सुताउनुहोस्।", "", "सुताउनुहोस्=寝かせてください उत्तानो सुताउनुहोस्=仰向けに寝かせてください"}, {"ne", "ja", "के उहाँ सास फेर्दै हुनुहुन्छ?", "", "सास फेर्दै हुनुहुन्छ=息をしています"},
                {"ne", "ja", "घाँटीमा मोची अड्कियो, सास फेर्न सक्नुहुन्न।", "", "घाँटीमा=のどに मोची=餅"}, {"ne", "ja", "घाउ सफा गर्ने औषधि ल्याउनुहोस्।", "", "घाउ सफा गर्ने औषधि=傷の消毒薬"},
                {"ne", "ja", "घोचिएको चीज नतान्नुहोस्।", "घोचिएको चीज 引っ張らないでください।", "घोचिएको=刺さった"}, {"ne", "ja", "छाती कसिएको छ भन्नुहुन्छ।", "", "छाती कसिएको=胸が締めつけられる"},
                {"ne", "ja", "छाती थिच्न सुरु गर्नुहोस्।", "", "छाती थिच्न=胸骨圧迫"}, {"ne", "ja", "छाती थिच्नुहोस्, म एम्बुलेन्स बोलाउँछु।", "", "छाती थिच्नुहोस्=胸骨圧迫をしてください"},
                {"ne", "ja", "छाती दुखेको आधा घण्टा भयो।", "छाती दुखेको आधा घण्टा भइसक्यो।", ""}, {"ne", "ja", "झट्का दिनु पर्दैन, छाती थिचिरहनुहोस्।", "", "झट्का=電気ショック छाती थिचिरहनुहोस्=胸骨圧迫を続けてください"},
                {"ne", "ja", "तातो पानीले पोल्यो, चिसो पानी खन्याउनुहोस्।", "तातो पानीले पोल्यो। चिसो पानी खन्याउनुहोस्।", "खन्याउनुहोस्=注いでください पोल्यो=やけどをした"},
                {"ne", "ja", "तातो पानीले पोल्यो, चिसो पानीले सेकाउनुहोस्।", "तातो पानीले पोल्यो। चिसो पानीले सेकाउनुहोस्।", "पोल्यो=やけどをした चिसो पानीले सेकाउनुहोस्=冷たい水で冷やしてください"},
                {"ne", "ja", "तीस पटक थिचेपछि दुई पटक सास फुक्नुहोस्।", "30 पटक थिचेपछि दुई पटक सास फुक्नुहोस्।", "दुई पटक=2回 सास फुक्नुहोस्=息を吹き込んでください"}, {"ne", "ja", "दायाँ हात उठ्दैन।", "", "उठ्दैन=上がりません"},
                {"ne", "ja", "दाहिने खुट्टा चल्दैन।", "", "दाहिने खुट्टा=右足"}, {"ne", "ja", "दिनमा तीन पटक खाना खाएपछि एक गोली खानुहोस्।", "दिनमा तीन पटक, खाना खाएपछि एक गोली खानुहोस्।", "तीन पटक=3回"},
                {"ne", "ja", "दिनमा दुईपटक खाना खाएपछि आँखाको औषधि हाल्नुहोस्।", "दिनमा दुईपटक, खाना खाएपछि आँखाको औषधि हाल्नुहोस्।", ""}, {"ne", "ja", "देब्रे खुट्टा दुखेको छ।", "बायाँ खुट्टा दुखेको छ।", ""},
                {"ne", "ja", "देब्रे हात उठ्दैन, बोली पनि लरबराएको छ।", "बायाँ हात उठ्दैन, बोली पनि लरबराएको छ।", "उठ्दैन=上がりません बोली पनि लरबराएको=ろれつが回らない"}, {"ne", "ja", "देब्रे हात उठ्दैन।", "बायाँ हात उठ्दैन।", "उठ्दैन=上がりません"},
                {"ne", "ja", "दौरा पर्यो, दुई मिनेट भयो।", "दौरा परेको दुई मिनेट भइसक्यो।", "दौरा=けいれん発作"}, {"ne", "ja", "दौरा सुरु भयो, पाँच मिनेट भइसक्यो।", "दौरा सुरु भएको पाँच मिनेट भइसक्यो।", "दौरा=けいれん発作"},
                {"ne", "ja", "नाडी एकदमै कमजोर छ।", "", "नाडी=脈"}, {"ne", "ja", "नाडी चलिरहेको छैन।", "", "नाडी=脈 नाडी चलिरहेको छैन=脈がありません"},
                {"ne", "ja", "नाडी चलेको छैन भने छाती थिच्नुहोस्।", "", "नाडी=脈 छाती थिच्नुहोस्=胸骨圧迫をしてください नाडी चलेको छैन भने=脈がなければ"},
                {"ne", "ja", "नाडी चलेको छैन, सास पनि छैन।", "", "नाडी=脈 सास पनि छैन=息もしていません नाडी चलेको छैन=脈がありません"}, {"ne", "ja", "नाडी छैन भने मुटुको मालिस गर्नुहोस्।", "", "नाडी=脈 नाडी छैन भने=脈がなければ"},
                {"ne", "ja", "नाडी पनि छ, सास पनि छ।", "", "सास पनि छ=息もしています नाडी=脈"}, {"ne", "ja", "पिठ्युँमा जोडले हान्नुहोस्।", "", "हान्नु=叩く"},
                {"ne", "ja", "पेट सफा गर्ने औषधि खानुभयो।", "", "पेट सफा गर्ने औषधि=下剤"}, {"ne", "ja", "फिनाइल पिउनुभयो।", "", "फिनाइल=消毒用の洗剤"},
                {"ne", "ja", "बोलाउँदा उठ्नुभएन भने मलाई भन्नुहोस्।", "", "बोलाउँदा उठ्नुभएन भने=呼んでも起きなければ"}, {"ne", "ja", "बोलाउँदा जवाफ छैन, सास छ।", "", "बोलाउँदा=呼んでも सास छ=息をしています"},
                {"ne", "ja", "बोलाउँदा पनि ब्युँझनुहुन्न।", "", "बोलाउँदा पनि ब्युँझनुहुन्न=呼んでも起きません"}, {"ne", "ja", "बोली पनि लरबराएको छ।", "", "बोली पनि लरबराएको=ろれつが回らない"},
                {"ne", "ja", "ब्लिच पिउनुभयो, के गर्ने?", "", "ब्लिच=漂白剤"}, {"ne", "ja", "भाँचिएको ठाउँ नचलाउनुहोस्।", "", "भाँचिएको ठाउँ=折れた所"},
                {"ne", "ja", "भुइँचालो आयो, टेबलमुनि लुक्नुहोस्।", "", "टेबलमुनि लुक्नुहोस्=机の下に隠れてください लुक्नुहोस्=隠れてください भुइँचालो=地震"}, {"ne", "ja", "मस्तिष्कघात हुन सक्छ।", "मस्तिष्कघात भएको हुन सक्छ।", ""},
                {"ne", "ja", "मुटु चलिरहेको छैन।", "", "मुटु चलिरहेको छैन=心臓が動いていません"}, {"ne", "ja", "मुटु चलेको छैन।", "", "मुटु चलेको छैन=心臓が動いていません"},
                {"ne", "ja", "सधैंभन्दा फरक हुनुहुन्छ, झुल्नुभएको छ।", "", "झुल्नुभएको छ=うとうとしています"}, {"ne", "ja", "सफा गर्ने औषधि पिउनुभयो।", "", "सफा गर्ने औषधि=洗剤"},
                {"ne", "ja", "सबैजना टाढा हुनुहोस्, अब झट्का दिन्छु।", "", "झट्का=電気ショック"}, {"ne", "ja", "समय टिप्नुहोस्।", "", "समय टिप्नुहोस्=時刻を書きとめてください"},
                {"ne", "ja", "सास चलिरहेको छ भने कोल्टे सुताउनुहोस्।", "", "सुताउनुहोस्=寝かせてください सास चलिरहेको छ भने=息をしていれば"},
                {"ne", "ja", "सास चलिरहेको छैन, मुटुको मालिस सुरु गर्नुहोस्।", "", "सास चलिरहेको छैन=息をしていません"}, {"ne", "ja", "सास चलिरहेको छ।", "", "सास चलिरहेको छ=息をしています"},
                {"ne", "ja", "सास चलेको छैन।", "", "सास चलेको छैन=息をしていません"}, {"ne", "ja", "सास चल्दैछ।", "", "सास चल्दैछ=息をしています"}, {"ne", "ja", "सास छ कि छैन?", "", "सास छ कि छैन=息をしているか"},
                {"ne", "ja", "सास छ भने कोल्टे सुताउनुहोस्।", "", "सुताउनुहोस्=寝かせてください सास छ भने=息をしていれば"}, {"ne", "ja", "सास छिटो चलिरहेको छ।", "", "सास छिटो=呼吸が速い"},
                {"ne", "ja", "सास छैन भने तुरुन्तै बोलाउनुहोस्।", "", "सास छैन भने=息をしていなければ"}, {"ne", "ja", "सास छैन, छिटो एम्बुलेन्स बोलाउनुहोस्।", "", "सास छैन=息をしていません"},
                {"ne", "ja", "सास त चलिरहेको छ, तर होस छैन।", "", "होस=意識 सास त चलिरहेको छ=息はしています"}, {"ne", "ja", "सास त छ, नाडी पनि छ।", "", "सास त छ=息はしています नाडी=脈"},
                {"ne", "ja", "सास त फेरिरहनुभएको छ, नाडी पनि छ।", "", "सास त फेरिरहनुभएको छ=息はしています नाडी=脈"},
                {"ne", "ja", "सास त फेर्दै हुनुहुन्छ तर बोलाउँदा उठ्नुहुन्न", "", "सास त फेर्दै हुनुहुन्छ=息はしています बोलाउँदा उठ्नुहुन्न=呼んでも起きません"},
                {"ne", "ja", "सास फेरिरहनुभएको छ।", "", "सास फेरिरहनुभएको छ=息をしています"}, {"ne", "ja", "सास फेर्दै हुनुहुन्न।", "", "सास फेर्दै हुनुहुन्न=息をしていません"},
                {"ne", "ja", "सास फेर्नुभएन भने एम्बुलेन्स बोलाउनुहोस्।", "", "सास फेर्नुभएन भने=息をしていなければ"}, {"ne", "ja", "सास फेर्नुभएन।", "", "सास फेर्नुभएन=息をしていません"},
                {"ne", "ja", "सास फेर्नुहुन्न भने मुटुको मालिस सुरु गर्नुहोस्।", "", "सास फेर्नुहुन्न भने=息をしていなければ"}, {"ne", "ja", "सास फेर्नुहुन्न, नाडी पनि छैन।", "", "नाडी=脈 सास फेर्नुहुन्न=息をしていません"},
                {"ne", "ja", "सास बन्द भयो।", "", "सास बन्द भयो=息が止まりました"}, {"ne", "ja", "सास रोकिएको तीन मिनेट भयो।", "सास रोकिएको तीन मिनेट भइसक्यो।", "सास रोकिएको=息が止まって"},
                {"ne", "ja", "सुगर चालीस छ, होस कम छ।", "सुगर 40 छ, होस कम छ।", "सुगर=血糖値 होस कम=意識がもうろうとする"}, {"ne", "ja", "सुगर धेरै घटेको छ, चिनी पानी दिनुहोस्।", "सुगर धेरै घटेको छ, चिनी पानी खुवाउनुहोस्।", "सुगर=血糖値 चिनी पानी=砂糖水"},
                {"ne", "ja", "हल्लाउँदा पनि ब्युँझनुहुन्न।", "", "हल्लाउँदा=揺すっても"}, {"ne", "ja", "हात पोलेको छ, बरफले सेकिदिनुहोस्।", "", "बरफले सेकिदिनुहोस्=氷で冷やしてください"},
                {"ne", "ja", "होस छैन, सास त छ।", "", "होस=意識 सास त छ=息はしています"}, {"ne", "ja", "होस छैन, सास पनि छैन, एईडी ल्याउनुहोस्।", "", "होस=意識 सास पनि छैन=息もしていません एईडी=AED"},
                {"vi", "ja", "Bà bị co giật.", "", "Bà=おばあさん bị co giật=けいれん"}, {"vi", "ja", "Bà co giật được hai phút rồi.", "Đã hai phút kể từ khi bà bắt đầu co giật.", "co giật=けいれん"},
                {"vi", "ja", "Bà co giật, mắt trợn ngược.", "Bà đang co giật, mắt trợn ngược.", "co giật=けいれん"}, {"vi", "ja", "Bà còn mạch không?", "Bà còn mạch đập không?", "mạch=脈"}, {"vi", "ja", "Bà còn thở không?", "Bà vẫn đang thở chứ?", ""},
                {"vi", "ja", "Bà có còn thở không?", "Bà vẫn đang thở chứ?", ""}, {"vi", "ja", "Bà có thở không?", "Bà có đang thở không?", ""}, {"vi", "ja", "Bà ho sặc sụa, mặt đỏ bừng.", "", "ho sặc sụa=激しくせき込む"},
                {"vi", "ja", "Bà lên cơn co giật.", "", "lên cơn co giật=けいれん"}, {"vi", "ja", "Bà lên cơn động kinh, được hai phút rồi.", "Đã hai phút kể từ khi bà bắt đầu lên cơn động kinh.", ""},
                {"vi", "ja", "Bà lịm đi rồi.", "Bà mất ý thức rồi.", ""}, {"vi", "ja", "Bà ngã rồi, lấy xe lăn lại đây.", "Bà bị ngã rồi, hãy mang xe lăn đến đây.", "Bà=おばあさん mang xe lăn đến=車椅子を持ってくる"},
                {"vi", "ja", "Bà ngã được mười lăm phút rồi.", "Đã 15 phút kể từ khi bà ngã.", ""}, {"vi", "ja", "Bà ngất nửa tiếng rồi.", "Đã 30 phút kể từ khi bà ngất.", ""},
                {"vi", "ja", "Bà ngất rồi, đỡ bà nằm xuống.", "Bà bị ngất rồi, hãy đỡ bà nằm xuống.", "Bà=おばあさん đỡ bà nằm xuống=寝かせてあげて"}, {"vi", "ja", "Bà ngất được năm phút rồi.", "Đã 5 phút kể từ khi bà ngất.", ""},
                {"vi", "ja", "Bà ngừng thở ba phút rồi.", "Đã ba phút kể từ khi bà bị ngừng thở.", "ngừng thở=呼吸が止まった"},
                {"vi", "ja", "Bà ngừng tim rồi, lấy máy AED!", "Bà bị ngừng tim rồi, hãy mang máy AED lại đây!", "bị ngừng tim=心停止"},
                {"vi", "ja", "Bà nôn rồi, cho bà nằm nghiêng.", "Bà bị nôn rồi, hãy cho bà nằm nghiêng sang một bên.", "Bà=おばあさん"}, {"vi", "ja", "Bà thở thoi thóp.", "", "thở thoi thóp=かすかに息をしている"},
                {"vi", "ja", "Bà tím tái hết rồi.", "Mặt và môi bà đã chuyển sang màu tím.", "môi=唇"},
                {"vi", "ja", "Bà tụt huyết áp, cho bà nằm xuống.", "Bà tụt huyết áp, hãy cho bà nằm xuống.", "tụt huyết áp=血圧が下がる cho bà nằm xuống=寝かせてあげて"},
                {"vi", "ja", "Bà uống nhầm nước tẩy rồi.", "Bà uống nhầm thuốc tẩy rồi.", "thuốc tẩy=漂白剤"}, {"vi", "ja", "Bà uống nhầm thuốc của người khác rồi.", "", "thuốc của người khác=他の人の薬"},
                {"vi", "ja", "Bà đau ngực mười phút rồi.", "Đã mười phút kể từ khi bà bắt đầu đau ngực.", ""}, {"vi", "ja", "Bác ấy còn mạch nhưng không thở.", "", "Bác ấy=あの方 mạch=脈"},
                {"vi", "ja", "Bảo bà ho mạnh ra.", "Hãy bảo bà ho mạnh ra.", "ho=咳 ho mạnh=強くせきをする"},
                {"vi", "ja", "Chuẩn bị sốc điện, mọi người tránh ra!", "Tôi sắp tiến hành sốc điện cho bệnh nhân, mọi người tránh ra!", "sốc điện=電気ショック tránh ra=離れて"},
                {"vi", "ja", "Chảy máu rồi, lấy bông băng lại đây.", "Chảy máu rồi, hãy mang bông băng lại đây.", "bông băng=ガーゼと包帯"},
                {"vi", "ja", "Co giật được ba phút rồi, gọi cấp cứu đi!", "Đã ba phút kể từ khi bắt đầu co giật. Hãy gọi cấp cứu đi!", "co giật=けいれん"}, {"vi", "ja", "Còn thở không?", "Vẫn đang thở chứ?", ""},
                {"vi", "ja", "Có mạch lại rồi!", "", "mạch=脈 Có mạch lại rồi=脈が戻りました"}, {"vi", "ja", "Dán miếng dán vào ngực phải và sườn trái.", "", "miếng dán=電極パッド"},
                {"vi", "ja", "Gọi hoài không tỉnh.", "Dù gọi tên mãi cũng không tỉnh.", ""}, {"vi", "ja", "Gọi không thấy trả lời, còn thở.", "Gọi tên mà không trả lời, còn thở.", ""},
                {"vi", "ja", "Gọi không trả lời, còn thở.", "Gọi tên mà không trả lời, còn thở.", ""}, {"vi", "ja", "Gọi mà không trả lời, nhưng vẫn còn thở.", "Gọi tên mà không trả lời, nhưng vẫn còn thở.", ""},
                {"vi", "ja", "Huyết áp tụt còn bảy mươi.", "Huyết áp giảm còn 70.", ""}, {"vi", "ja", "Há miệng bà ra xem có gì mắc không.", "Hãy mở miệng bà ra xem có gì mắc trong họng không.", "mở miệng=口を開ける"},
                {"vi", "ja", "Hô hấp nhân tạo đi.", "Hãy hô hấp nhân tạo đi.", "hô hấp nhân tạo=人工呼吸"},
                {"vi", "ja", "Hôm nay bà lạ lắm, cứ lơ mơ.", "Hôm nay bà khác mọi khi lắm, cứ lơ mơ.", "lơ mơ=意識がもうろうとする khác mọi khi=いつもと違う"},
                {"vi", "ja", "Hôm nay thực đơn khác mọi khi.", "", "khác mọi khi=いつもと違う"}, {"vi", "ja", "Lay bà mãi mà bà không dậy.", "Dù lắc người bà, bà vẫn không dậy.", ""},
                {"vi", "ja", "Lay gọi đều không phản ứng.", "Dù lay người và gọi tên cũng không phản ứng.", ""}, {"vi", "ja", "Lay mãi không dậy.", "Dù lay người cũng không dậy.", ""},
                {"vi", "ja", "Lấy khăn lại đây.", "Hãy mang khăn đến đây.", ""}, {"vi", "ja", "Lấy nẹp lại đây.", "Hãy mang thanh nẹp đến đây.", "thanh nẹp=添え木"},
                {"vi", "ja", "Lắc mãi bà không dậy.", "Dù lắc người bà, bà vẫn không dậy.", ""}, {"vi", "ja", "Mang máy AED lại đây nhanh lên.", "Hãy mang máy AED lại đây nhanh lên.", ""},
                {"vi", "ja", "Máu chảy nhiều quá, lấy khăn ép chặt vào.", "Máu chảy nhiều quá, hãy lấy khăn ép chặt vào.", ""}, {"vi", "ja", "Móc đồ ăn trong miệng bà ra.", "Hãy lấy đồ ăn ra khỏi miệng bà.", ""},
                {"vi", "ja", "Mạch chỉ có bốn mươi.", "Mạch chỉ có 40.", "Mạch=脈拍"}, {"vi", "ja", "Mạch giảm rồi.", "", "Mạch=脈拍"}, {"vi", "ja", "Mạch tụt còn bốn mươi.", "Mạch giảm còn 40.", "Mạch=脈拍"},
                {"vi", "ja", "Mọi người tránh ra, tôi sắp sốc điện.", "Mọi người tránh ra, tôi sắp tiến hành sốc điện cho bệnh nhân.", "sốc điện=電気ショック tránh ra=離れて"},
                {"vi", "ja", "Người bà nóng ran mà không ra mồ hôi.", "Thân nhiệt của bà rất cao nhưng không ra mồ hôi.", ""},
                {"vi", "ja", "Ngắn mạch rồi, tắt điện đi.", "Ngắn mạch rồi, hãy tắt điện đi.", "Ngắn mạch=電気がショート"}, {"vi", "ja", "Nâng cằm lên để thông đường thở.", "", "Nâng cằm lên=あごを上げて"},
                {"vi", "ja", "Nếu không có mạch thì ép tim ngay.", "", "ép tim=心臓マッサージ mạch=脈"}, {"vi", "ja", "Nới lỏng quần áo cho bà.", "Hãy nới lỏng quần áo cho bà.", ""},
                {"vi", "ja", "Ra cổng đón xe cấp cứu đi.", "Hãy ra cổng đón xe cấp cứu đi.", "đón xe cấp cứu=救急車を出迎えて"}, {"vi", "ja", "Ra cửa chờ xe cấp cứu.", "Hãy ra cửa chờ xe cấp cứu.", "cửa=玄関"},
                {"vi", "ja", "Sốc điện, mọi người tránh ra!", "", "Sốc điện=電気ショック"}, {"vi", "ja", "Tay phải không nhấc lên được.", "", "không nhấc lên được=上がりません"},
                {"vi", "ja", "Tay trái không giơ lên được.", "", "không giơ lên được=上がりません"}, {"vi", "ja", "Tim bà không đập nữa.", "Tim bà ngừng đập rồi.", "Tim=心臓"},
                {"vi", "ja", "Tôi trông ở đây, anh gọi cấp cứu đi.", "Tôi sẽ ở lại đây, anh hãy gọi cấp cứu đi.", ""}, {"vi", "ja", "Ép ba mươi lần rồi thổi hai lần.", "Ép 30 lần rồi thổi hai lần.", "thổi=息を吹き込む"},
                {"vi", "ja", "Ép tim đi, đừng dừng lại.", "Hãy ép tim đi, đừng dừng lại.", "ép tim=心臓マッサージ"},
                {"vi", "ja", "Đường huyết có bốn mươi, bà lơ mơ rồi.", "Đường huyết có 40, bà lơ mơ rồi.", "lơ mơ=意識がもうろうとする Đường huyết=血糖値"},
                {"vi", "ja", "Đặt bà nằm ngửa trên sàn.", "Hãy đặt bà nằm ngửa trên sàn.", ""}, {"vi", "ja", "Đỡ bà ngồi dậy.", "Hãy đỡ bà ngồi dậy.", "ngồi dậy=起き上がる đỡ bà ngồi dậy=体を起こしてあげる"},
                {"vi", "ja", "Đừng cử động chỗ gãy, nẹp lại đi.", "", "nẹp lại=添え木で固定"}, {"vi", "ja", "Đừng lay mạnh, bà bị thương ở đầu.", "Đừng lắc mạnh, bà bị thương ở đầu.", "Đừng lắc mạnh=揺すらないで"},
                {"vi", "ja", "Đừng lay ông, ông bị đập đầu.", "Đừng lắc người ông, ông vừa bị đập đầu.", "bị đập đầu=頭を打つ Đừng lắc người=揺すらないで"},
                {"vi", "ja", "Đừng lắc ông, ông bị đập đầu.", "Đừng lắc ông, ông vừa bị đập đầu.", "bị đập đầu=頭を打つ Đừng lắc=揺すらないで"},
                {"vi", "ja", "Đừng nhét gì vào miệng bà.", "", "Đừng nhét gì vào miệng bà=口に何も入れないで"}, {"vi", "ja", "Ống thông bị tuột ra rồi, làm sao đây?", "", "Ống thông=カテーテル"},
                {"ne", "ja", "दौरा परेको कति मिनेट भयो?", "", "दौरा=けいれん発作"}, {"ne", "ja", "सास रोकिएको कति बेर भयो?", "", "सास रोकिएको=息が止まって"},
                {"vi", "ja", "Ba tiếng nữa cho bà ăn nhé.", "Sau ba tiếng, hãy cho bà ăn nhé.", ""}, {"vi", "ja", "Ba tiếng sau khi mổ mới được uống nước.", "Sau khi mổ, phải đợi ba tiếng mới được uống nước.", ""},
                {"vi", "ja", "Bà bị ngã bao lâu rồi?", "Đã bao lâu kể từ khi bà bị ngã?", ""}, {"vi", "ja", "Bà chảy máu mũi hai mươi phút rồi.", "Đã 20 phút kể từ khi bà bắt đầu chảy máu mũi.", ""},
                {"vi", "ja", "Bà chảy máu mũi được mười phút rồi mà chưa cầm.", "Đã mười phút kể từ khi bà bắt đầu chảy máu mũi. máu vẫn chưa ngừng chảy.", ""},
                {"vi", "ja", "Bà co giật được ba phút rồi, chưa hết.", "Đã ba phút kể từ khi bà bắt đầu co giật. bà vẫn chưa hết co giật.", "co giật=けいれん"},
                {"vi", "ja", "Bà co giật được hai phút rồi mà chưa dứt.", "Đã hai phút kể từ khi bà bắt đầu co giật. bà vẫn chưa hết co giật.", "co giật=けいれん"},
                {"vi", "ja", "Bà hôn mê hai ngày rồi.", "Đã hai ngày kể từ khi bà hôn mê.", "hôn mê=昏睡状態"}, {"vi", "ja", "Bà hôn mê rồi.", "", "hôn mê=昏睡状態"},
                {"vi", "ja", "Bà khó thở được bao lâu rồi ạ?", "Đã bao lâu kể từ khi bà bắt đầu khó thở?", ""}, {"vi", "ja", "Bà khó thở được mười phút rồi.", "Đã mười phút kể từ khi bà bắt đầu khó thở.", ""},
                {"vi", "ja", "Bà khó thở được nửa tiếng rồi, gọi bác sĩ giúp em.", "Đã 30 phút kể từ khi bà bắt đầu khó thở. Hãy gọi bác sĩ giúp em.", ""},
                {"vi", "ja", "Bà không ngủ được hai tiếng rồi.", "Bà chưa ngủ suốt hai giờ đồng hồ rồi.", ""}, {"vi", "ja", "Bà không uống nước tám tiếng rồi.", "Bà chưa uống nước suốt tám giờ đồng hồ rồi.", ""},
                {"vi", "ja", "Bà không đi tiểu sáu tiếng rồi.", "Bà chưa đi tiểu suốt sáu giờ đồng hồ rồi.", ""}, {"vi", "ja", "Bà ngã hai tiếng rồi.", "Đã hai giờ đồng hồ kể từ khi bà ngã.", ""},
                {"vi", "ja", "Bà ngã được mười phút rồi, không đứng dậy được.", "Đã mười phút kể từ khi bà ngã. bà vẫn không đứng dậy được.", "đứng dậy được=立てる"},
                {"vi", "ja", "Bà ngã được năm phút rồi mà chưa đứng dậy được.", "Đã 5 phút kể từ khi bà ngã. bà vẫn chưa đứng dậy được.", "đứng dậy được=立てる"},
                {"vi", "ja", "Bà ngất mấy phút rồi?", "Đã mấy phút kể từ khi bà ngất?", ""}, {"vi", "ja", "Bà ngất một tiếng rưỡi rồi.", "Đã một tiếng rưỡi kể từ khi bà ngất.", ""},
                {"vi", "ja", "Bà ngất xỉu được ba phút rồi, mau gọi bác sĩ!", "Đã ba phút kể từ khi bà ngất xỉu. Hãy mau gọi bác sĩ!", ""},
                {"vi", "ja", "Bà ngất được năm phút rồi mà vẫn chưa tỉnh.", "Đã 5 phút kể từ khi bà ngất. bà vẫn chưa tỉnh.", ""},
                {"vi", "ja", "Bà ngừng thở bao lâu rồi?", "Đã bao lâu kể từ khi bà bị ngừng thở?", "ngừng thở=呼吸が止まった"},
                {"vi", "ja", "Bà ngừng thở được một phút rồi, ép tim đi!", "Đã một phút kể từ khi bà bị ngừng thở. hãy ép tim đi!", "ngừng thở=呼吸が止まった ép tim=心臓マッサージ"},
                {"vi", "ja", "Bà ngừng tim được hai phút rồi.", "Đã hai phút kể từ khi bà bị ngừng tim.", "bị ngừng tim=心停止"},
                {"vi", "ja", "Bà nôn được một tiếng rồi.", "Đã một giờ đồng hồ kể từ khi bà bắt đầu nôn.", ""}, {"vi", "ja", "Bà nằm một tư thế ba tiếng rồi.", "Bà nằm nguyên một tư thế ba tiếng đồng hồ rồi.", ""},
                {"vi", "ja", "Bà nằm một tư thế hai tiếng rồi, trở mình cho bà đi.", "Bà nằm nguyên một tư thế hai tiếng đồng hồ rồi, hãy trở mình cho bà đi.", "trở mình=寝返り"},
                {"vi", "ja", "Bà sốt hai tiếng rồi, giờ hết sốt rồi.", "Bà đã sốt suốt hai giờ đồng hồ, giờ hết sốt rồi.", "hết sốt=熱が下がる Bà=おばあさん"},
                {"vi", "ja", "Bà sốt mấy tiếng rồi?", "Đã bao nhiêu giờ đồng hồ kể từ khi bà bị sốt?", ""}, {"vi", "ja", "Bà sốt được hai tiếng rồi.", "Đã hai giờ đồng hồ kể từ khi bà bắt đầu sốt.", ""},
                {"vi", "ja", "Bà uống thuốc hạ sốt hai tiếng rồi mà vẫn sốt.", "Bà uống thuốc hạ sốt cách đây hai tiếng mà vẫn sốt.", "thuốc hạ sốt=解熱剤"},
                {"vi", "ja", "Bà uống thuốc mấy tiếng rồi?", "Đã mấy giờ đồng hồ kể từ khi bà uống thuốc?", ""},
                {"vi", "ja", "Bà uống thuốc ngủ một tiếng rồi mà chưa ngủ.", "Bà uống thuốc ngủ cách đây một tiếng mà chưa ngủ.", ""},
                {"vi", "ja", "Bà ăn xong hai tiếng mới được uống thuốc.", "Bà phải chờ hai tiếng sau khi ăn mới được uống thuốc.", ""}, {"vi", "ja", "Bà đang hôn mê.", "", "hôn mê=昏睡状態"},
                {"vi", "ja", "Bà đau bụng mấy tiếng nay.", "Đã mấy giờ đồng hồ kể từ khi bà bắt đầu đau bụng.", ""},
                {"vi", "ja", "Bà đau đầu được hai tiếng rồi, có cần gọi bác sĩ không?", "Đã hai giờ đồng hồ kể từ khi bà bắt đầu đau đầu, có cần gọi bác sĩ không?", ""},
                {"vi", "ja", "Bảy giờ rưỡi rồi bà chưa dậy.", "Bây giờ đã là bảy giờ rưỡi rồi mà bà chưa dậy.", ""},
                {"vi", "ja", "Chín giờ rồi mà ông chưa uống thuốc.", "Bây giờ đã là chín giờ rồi mà ông chưa uống thuốc.", ""},
                {"vi", "ja", "Chảy máu mũi được nửa tiếng rồi, chưa cầm.", "Đã 30 phút kể từ khi bắt đầu chảy máu mũi. Máu vẫn chưa ngừng chảy.", ""},
                {"vi", "ja", "Chồng tôi đau ngực nửa tiếng rồi.", "Đã 30 phút kể từ khi chồng tôi bắt đầu đau ngực.", ""},
                {"vi", "ja", "Co giật mấy phút rồi?", "Đã mấy phút kể từ khi bắt đầu co giật?", "co giật=けいれん"},
                {"vi", "ja", "Co giật được hai phút rồi mà chưa dứt.", "Đã hai phút kể từ khi bắt đầu co giật. Vẫn chưa hết co giật.", "co giật=けいれん"},
                {"vi", "ja", "Con tôi sốt ba tiếng rồi.", "Đã ba giờ đồng hồ kể từ khi con tôi bắt đầu sốt.", ""}, {"vi", "ja", "Còn hai tiếng nữa là hết ca.", "", "hết ca=勤務が終わる"},
                {"vi", "ja", "Cụ sốt cao ba tiếng rồi.", "Đã ba giờ đồng hồ kể từ khi cụ bắt đầu sốt cao.", ""}, {"vi", "ja", "Em hết ca rồi.", "", "hết ca=勤務が終わる"},
                {"vi", "ja", "Em không ngủ được mấy tiếng rồi.", "Em chưa ngủ suốt mấy giờ đồng hồ rồi.", ""},
                {"vi", "ja", "Gần hết ca rồi, chị bàn giao giúp em.", "Gần hết ca rồi, chị hãy bàn giao giúp em.", "hết ca=勤務が終わる bàn giao=申し送り"},
                {"vi", "ja", "Hai giờ đồng hồ rồi bà chưa đi tiểu.", "Bà chưa đi tiểu suốt hai giờ đồng hồ rồi.", ""},
                {"vi", "ja", "Hai tiếng nữa cho bà uống thuốc nhé.", "Sau hai tiếng, hãy cho bà uống thuốc nhé.", ""},
                {"vi", "ja", "Hai tiếng sau khi tiêm mới được ăn.", "Sau khi tiêm, phải đợi hai tiếng mới được ăn.", ""}, {"vi", "ja", "Hai tiếng sau tôi quay lại.", "Hai giờ đồng hồ sau, tôi quay lại.", ""},
                {"vi", "ja", "Mấy giờ chị hết ca?", "Mấy giờ thì chị hết ca?", "hết ca=勤務が終わる"}, {"vi", "ja", "Mẹ tôi ngất năm phút rồi, làm ơn giúp tôi!", "Đã 5 phút kể từ khi mẹ tôi ngất. làm ơn giúp tôi!", ""},
                {"vi", "ja", "Một tiếng nữa gọi em dậy nhé.", "Sau một tiếng, hãy gọi em dậy nhé.", ""}, {"vi", "ja", "Một tiếng sau bà lại sốt.", "Một giờ đồng hồ sau, bà lại sốt.", ""},
                {"vi", "ja", "Sau ba mươi phút đo lại đường huyết.", "Sau 30 phút, sẽ đo lại đường huyết.", "đường huyết=血糖値"},
                {"vi", "ja", "Sau bốn tiếng cho bà uống lại thuốc giảm đau nhé.", "Sau bốn tiếng, hãy cho bà uống lại thuốc giảm đau nhé.", ""},
                {"vi", "ja", "Sau hai tiếng đo lại nhiệt độ nhé.", "Sau hai tiếng, hãy đo lại nhiệt độ nhé.", ""},
                {"vi", "ja", "Sau mười lăm phút đo lại nhiệt độ giúp em nhé.", "Sau 15 phút, hãy đo lại nhiệt độ giúp em nhé.", ""},
                {"vi", "ja", "Sau một tiếng uống thuốc tiếp nhé.", "Sau một tiếng, hãy uống thuốc tiếp nhé.", ""},
                {"vi", "ja", "Sau một tiếng uống thuốc, bà đỡ đau.", "Một tiếng sau khi uống thuốc, bà đỡ đau.", ""}, {"vi", "ja", "Sau một tiếng đo lại huyết áp.", "Sau một tiếng, sẽ đo lại huyết áp.", ""},
                {"vi", "ja", "Sau nửa tiếng uống thuốc hạ sốt bà vẫn sốt.", "30 phút sau khi uống thuốc hạ sốt, bà vẫn sốt.", "thuốc hạ sốt=解熱剤"},
                {"vi", "ja", "Sáu tiếng rồi bà chưa đi tiểu.", "Bà chưa đi tiểu suốt sáu giờ đồng hồ rồi.", ""}, {"vi", "ja", "Thuốc có tác dụng bốn tiếng.", "Thuốc có tác dụng bốn tiếng đồng hồ.", ""},
                {"vi", "ja", "Thuốc giảm đau có tác dụng khoảng sáu tiếng.", "Thuốc giảm đau có tác dụng khoảng sáu tiếng đồng hồ.", ""},
                {"vi", "ja", "Truyền hết bịch này thì gọi em nhé.", "Truyền dịch hết túi này thì gọi em nhé.", "Truyền dịch=点滴"},
                {"vi", "ja", "Truyền xong chai này mất bốn tiếng.", "Truyền dịch hết chai này mất bốn tiếng.", "Truyền dịch=点滴"},
                {"vi", "ja", "Tám giờ rồi bà chưa ăn.", "Bây giờ đã là tám giờ rồi mà bà chưa ăn.", ""}, {"vi", "ja", "Tám tiếng rồi ông chưa ăn gì.", "Ông chưa ăn gì suốt tám giờ đồng hồ rồi.", ""},
                {"vi", "ja", "Tôi chưa ăn gì tám tiếng rồi.", "Tôi chưa ăn gì suốt tám giờ đồng hồ rồi.", ""},
                {"vi", "ja", "Tôi sốt mấy tiếng rồi mà không hạ.", "Đã mấy giờ đồng hồ kể từ khi tôi bắt đầu sốt. tôi vẫn không hạ sốt.", ""},
                {"vi", "ja", "Tôi đau bụng hai tiếng rồi.", "Đã hai giờ đồng hồ kể từ khi tôi bắt đầu đau bụng.", ""},
                {"vi", "ja", "Vết thương vẫn còn chảy máu, chưa cầm được.", "Vết thương vẫn còn chảy máu, vẫn chưa cầm được máu.", ""},
                {"vi", "ja", "Ông bất tỉnh một tiếng rồi.", "Đã một giờ đồng hồ kể từ khi ông bất tỉnh.", ""},
                {"vi", "ja", "Ông nói ngọng được nửa tiếng rồi, đưa đi viện ngay!", "Đã 30 phút kể từ khi ông bắt đầu nói ngọng. Hãy đưa đi viện ngay!", "nói ngọng=ろれつが回らない"},
                {"vi", "ja", "Ông nôn ói hai tiếng nay.", "Đã hai giờ đồng hồ kể từ khi ông bắt đầu nôn.", ""}, {"vi", "ja", "Ông đau ngực bao lâu rồi?", "Đã bao lâu kể từ khi ông bắt đầu đau ngực?", ""},
                {"vi", "ja", "Ông đau ngực nửa tiếng rồi.", "Đã 30 phút kể từ khi ông bắt đầu đau ngực.", ""},
                {"vi", "ja", "Ăn cơm xong nửa tiếng mới uống thuốc.", "Phải chờ 30 phút sau khi ăn mới được uống thuốc.", ""},
                {"vi", "ja", "Ăn xong hai tiếng mới được uống thuốc.", "Phải chờ hai tiếng sau khi ăn mới được uống thuốc.", ""},
                {"vi", "ja", "Ăn xong một tiếng mới được nằm.", "Phải chờ một tiếng sau khi ăn mới được nằm.", ""}, {"ja", "vi", "左のわき腹が痛いと言っています。", "", "左のわき腹=sườn trái"},
                {"ja", "vi", "右の脇腹にあざがあります。", "", "右の脇腹=sườn phải"}, {"vi", "ja", "Hai tiếng rồi mà bà vẫn chưa tỉnh.", "Đã hai giờ đồng hồ rồi mà bà vẫn chưa tỉnh lại.", "tỉnh lại=意識が戻る"},
                {"vi", "ja", "Bà đi lạc hai tiếng rồi.", "Đã hai giờ đồng hồ kể từ khi bà đi lạc.", ""}, {"vi", "ja", "Tìm bà hai tiếng rồi mà không thấy.", "Đã tìm bà suốt hai giờ đồng hồ rồi mà không thấy.", ""},
                {"vi", "ja", "Bà uống thuốc hạ sốt lúc hai giờ, bốn tiếng sau mới được uống lại.", "Bà uống thuốc hạ sốt lúc hai giờ. phải cách bốn giờ đồng hồ mới được uống lần tiếp theo.", "thuốc hạ sốt=解熱剤"},
                {"vi", "ja", "Đỡ bà ngồi dậy đi.", "Hãy đỡ bà ngồi dậy đi.", "ngồi dậy=起き上がる đỡ bà ngồi dậy=体を起こしてあげる"},
                {"vi", "ja", "Giúp tôi ngồi dậy với.", "Hãy giúp tôi ngồi dậy.", "ngồi dậy=起き上がる giúp tôi ngồi dậy=体を起こすのを手伝う"},
                {"vi", "ja", "Để em đỡ bà ngồi dậy nhé.", "Em sẽ đỡ bà ngồi dậy nhé.", "ngồi dậy=起き上がる đỡ bà ngồi dậy=体を起こしてあげる"},
                {"vi", "ja", "Đỡ ông ngồi dậy từ từ thôi.", "Hãy đỡ ông ngồi dậy từ từ thôi.", "ngồi dậy=起き上がる đỡ ông ngồi dậy=体を起こしてあげる"},
                {"vi", "ja", "Bà vừa ngồi dậy thì chóng mặt.", "Khi bà vừa ngồi dậy, bà bị chóng mặt.", "ngồi dậy=起き上がる"},
                {"vi", "ja", "Bà sốt được hai tiếng rồi, giờ đỡ rồi.", "Bà đã sốt suốt hai giờ đồng hồ, giờ đỡ rồi.", "đỡ=良くなる Bà=おばあさん"},
                {"vi", "ja", "Bà đau bụng hai tiếng rồi, giờ hết đau rồi.", "Bà đã đau bụng suốt hai giờ đồng hồ, giờ hết đau rồi.", ""},
                {"vi", "ja", "Bà co giật hai phút rồi, giờ hết rồi.", "Bà đã co giật suốt hai phút, giờ hết rồi.", "Bà=おばあさん co giật=けいれん"},
                {"vi", "ja", "Bà chảy máu mũi mười phút rồi, giờ cầm rồi.", "Bà đã chảy máu mũi suốt mười phút, giờ máu đã ngừng chảy rồi.", "Bà=おばあさん"},
                {"vi", "ja", "Ông khó thở nửa tiếng rồi, giờ thở được rồi.", "Ông đã khó thở suốt 30 phút, giờ thở được rồi.", "Ông=おじいさん"},
                {"vi", "ja", "Bà nôn hai tiếng rồi, bây giờ đỡ nôn rồi.", "Bà đã nôn suốt hai giờ đồng hồ, bây giờ đỡ rồi.", "đỡ=良くなる Bà=おばあさん"}, {"vi", "ja", "Bà co giật ba phút rồi mới hết.", "", "co giật=けいれん"},
                {"vi", "ja", "Bà sốt hai ngày rồi, giờ hết rồi.", "Bà đã sốt suốt hai ngày, giờ hết rồi.", "Bà=おばあさん"},
                {"vi", "ja", "Bà ngã hai tiếng rồi mới có người thấy.", "Bà ngã. hai giờ đồng hồ sau mới có người phát hiện ra bà.", ""},
                {"vi", "ja", "Năm phút rồi mà ông vẫn chưa tỉnh lại.", "Đã 5 phút rồi mà ông vẫn chưa tỉnh lại.", "tỉnh lại=意識が戻る"},
                {"vi", "ja", "Bà chưa tỉnh ba tiếng rồi.", "Đã ba giờ đồng hồ rồi mà bà vẫn chưa tỉnh lại.", "tỉnh lại=意識が戻る"},
                {"vi", "ja", "Bà không tỉnh dậy mười phút rồi.", "Đã mười phút rồi mà bà vẫn chưa tỉnh lại.", "tỉnh lại=意識が戻る"},
                {"vi", "ja", "Bà đi lạc mấy tiếng rồi?", "Đã mấy giờ đồng hồ kể từ khi bà đi lạc?", ""}, {"vi", "ja", "Bà mất tích ba tiếng rồi.", "Đã ba giờ đồng hồ kể từ khi bà mất tích.", ""},
                {"vi", "ja", "Em tìm bà một tiếng rồi mà chưa thấy.", "Em đã tìm bà suốt một giờ đồng hồ rồi mà chưa thấy.", ""},
                {"vi", "ja", "Bà ngã mười phút rồi mới được phát hiện.", "Bà ngã. mười phút sau mới có người phát hiện ra bà.", ""},
                {"vi", "ja", "Phải đợi bốn tiếng mới được uống lại.", "Phải cách bốn giờ đồng hồ mới được uống lần tiếp theo.", ""},
                {"vi", "ja", "Bốn tiếng sau mới được uống lại.", "Phải cách bốn giờ đồng hồ mới được uống lần tiếp theo.", ""},
                {"vi", "ja", "Phải đợi sáu tiếng mới được tiêm lại.", "Phải cách sáu giờ đồng hồ mới được tiêm lần tiếp theo.", ""},
                {"vi", "ja", "Phải đợi bốn tiếng mới được uống tiếp thuốc giảm đau.", "Phải cách bốn giờ đồng hồ mới được uống thuốc giảm đau lần tiếp theo.", ""},
                {"vi", "ja", "Bà vừa đứng dậy thì chóng mặt.", "Khi bà vừa đứng dậy, bà bị chóng mặt.", ""}, {"vi", "ja", "Bà vừa đứng dậy là choáng.", "Khi bà vừa đứng dậy, bà bị choáng.", ""},
                {"vi", "ja", "Truyền vào là bà nổi mẩn đỏ.", "Vừa truyền dịch vào là bà nổi mẩn đỏ.", "nổi mẩn đỏ=赤い発疹が出る truyền dịch=点滴"},
                {"vi", "ja", "Vừa truyền xong thì bà khó thở.", "Vừa 点滴 xong thì bà khó thở.", ""},
                {"vi", "ja", "Chưa khóa phanh xe lăn, coi chừng!", "Phanh xe lăn vẫn chưa được khóa, coi chừng!", "Phanh xe lăn=車椅子のブレーキ"},
                {"vi", "ja", "Chưa khóa phanh, cẩn thận.", "Phanh xe vẫn chưa được khóa, cẩn thận.", "Phanh xe=ブレーキ"}, {"vi", "ja", "Khóa bánh xe lại trước khi đỡ bà.", "Hãy khóa phanh xe lăn trước khi đỡ bà.", "khóa phanh=ブレーキをかける"},
                {"vi", "ja", "Khóa phanh xe lăn lại.", "Hãy khóa phanh xe lăn.", "khóa phanh=ブレーキをかける"}, {"vi", "ja", "Bà sắp rớt xuống giường.", "Bà sắp rơi khỏi giường.", ""},
                {"vi", "ja", "Tay bà bị kẹt vào bánh xe.", "Tay của bà bị kẹt vào bánh xe.", ""}, {"vi", "ja", "Chân ông bị kẹt dưới xe lăn.", "Chân của ông bị kẹt dưới xe lăn.", "ông=おじいさん"},
                {"vi", "ja", "Đỡ bà ngồi lên xe lăn.", "Hãy đỡ bà ngồi lên xe lăn.", "đỡ bà ngồi lên xe lăn=車椅子に座るのを手伝う"},
                {"vi", "ja", "Đỡ ông ngồi xuống ghế.", "Hãy đỡ ông ngồi xuống ghế.", "đỡ ông ngồi xuống ghế=椅子に座るのを手伝う"}, {"vi", "ja", "Hạ đầu giường xuống.", "", "đầu giường=ベッドの頭側"},
                {"vi", "ja", "Nâng đầu giường lên ba mươi độ.", "Nâng đầu giường lên 30 độ.", "đầu giường=ベッドの頭側"}, {"vi", "ja", "Kéo bà lên phía đầu giường.", "", "đầu giường=ベッドの頭側 Kéo bà lên=体を引き上げる"},
                {"vi", "ja", "Bà tuột xuống cuối giường rồi.", "", "cuối giường=ベッドの足側 tuột xuống=ずり落ちる"}, {"vi", "ja", "Bà sắp tuột khỏi xe lăn.", "", "tuột khỏi xe lăn=車椅子からずり落ちる"},
                {"vi", "ja", "Kéo thanh chắn giường lên.", "", "thanh chắn giường=ベッドの柵"}, {"vi", "ja", "Hạ thanh chắn giường xuống.", "", "thanh chắn giường=ベッドの柵"},
                {"ja", "vi", "体を起こしてあげてください。", "体を起こして座らせてあげてください。", ""}, {"ja", "vi", "体を起こすのを手伝ってあげてください。", "体を起こして座るのを手伝ってあげてください。", ""}, {"ja", "vi", "ベッドの端に寄りすぎています。", "", "端に寄りすぎ=nằm quá sát mép"},
                {"ja", "vi", "ブレーキがかかっていません。", "", "ブレーキがかかっていません=chưa khóa phanh"}, {"ja", "vi", "車椅子のブレーキがかかっていないので、動いてしまいます。", "", "ブレーキがかかっていない=chưa khóa phanh"},
                {"ja", "vi", "ベッドの頭を三十度上げてください。", "ベッドの頭側を30度上げてください。", ""}, {"ja", "ne", "ベッドの頭を三十度上げてください。", "ベッドの頭側を三十度上げてください。", ""},
                {"ne", "ja", "ओछ्यानको टाउकोपट्टि तल झार्नुहोस्।", "ओछ्यानको टाउकोपट्टिको भाग तल झार्नुहोस्।", ""}, {"ne", "ja", "उहाँलाई उठाएर बसाउनुहोस्।", "", "उठाएर बसाउनुहोस्=体を起こして座らせてください"},
                {"ne", "ja", "उहाँ ओछ्यानको छेउमा हुनुहुन्छ, खस्न सक्नुहुन्छ।", "", "ओछ्यानको छेउमा=ベッドの端に खस्न=落ちる"}, {"ne", "ja", "उहाँको खुट्टा खुट्टा राख्ने ठाउँबाट खसेको छ।", "", "खुट्टा राख्ने ठाउँ=フットレスト"},
                {"ne", "ja", "रेलिङ झारेको बेला उहाँलाई छोडेर नजानुहोस्।", "", "रेलिङ झारेको बेला=柵を下ろしているときに"}, {"ja", "vi", "上半身を起こしてあげてください。", "体を起こして座らせてあげてください。", ""},
                {"ja", "ne", "体を起こしてあげてください。", "体を起こして座らせてあげてください。", ""}, {"ja", "ne", "体を起こすのを手伝ってください。", "体を起こして座るのを手伝ってください。", ""}, {"ja", "ne", "上半身を起こしてあげてください。", "体を起こして座らせてあげてください。", ""},
                {"ja", "vi", "体を起こしてください。", "", "体を起こして=ngồi dậy"}, {"ne", "ja", "रेलिङ झारेर उहाँलाई एक्लै नछोड्नुहोस्।", "", "रेलिङ झारेर=柵を下ろしたまま"},
                {"ne", "ja", "ओछ्यानको टाउकोपट्टि तीस डिग्री माथि उठाउनुहोस्।", "ओछ्यानको टाउकोपट्टिको भाग 30 डिग्री माथि उठाउनुहोस्।", ""}, {"vi", "ja", "Bà lăn xuống giường rồi.", "Bà lăn khỏi giường rồi.", ""},
                {"vi", "ja", "Để cái đèn ở đầu giường.", "", "đầu giường=枕元"}, {"vi", "ja", "Ly nước ở đầu giường bà.", "", "đầu giường=枕元"}, {"vi", "ja", "Bà tỉnh rồi.", "", "tỉnh=目が覚める"},
                {"vi", "ja", "Bà chưa tỉnh ba ngày rồi.", "Đã ba ngày rồi mà bà vẫn chưa tỉnh lại.", "tỉnh lại=意識が戻る"}, {"vi", "ja", "Tay bà bị kẹt ở cửa.", "Tay của bà bị kẹt ở cửa.", ""},
                {"vi", "ja", "Đỡ em ngồi dậy với.", "Hãy đỡ em ngồi dậy.", "ngồi dậy=起き上がる đỡ em ngồi dậy=体を起こすのを手伝う"},
                {"vi", "ja", "Bà sốt hai tiếng rồi, giờ em đo lại nhé.", "Đã hai giờ đồng hồ kể từ khi bà bắt đầu sốt, giờ em đo lại nhé.", ""}, {"vi", "ja", "Ông tỉnh rồi.", "", "tỉnh=目が覚める"},
                {"vi", "ja", "Bà đã tỉnh.", "", "tỉnh=目が覚める"}, {"vi", "ja", "Bà tỉnh hẳn rồi.", "", "tỉnh hẳn=すっかり目が覚める"}, {"vi", "ja", "Bà có tỉnh không?", "", "tỉnh=意識がある"},
                {"vi", "ja", "Bà vẫn tỉnh.", "", "vẫn tỉnh=意識がある"}, {"vi", "ja", "Bà tỉnh táo.", "", "tỉnh táo=意識がはっきりしている"}, {"vi", "ja", "Bà qua khỏi rồi.", "", "qua khỏi=持ち直した"},
                {"vi", "ja", "Bà qua cơn nguy kịch rồi.", "", "qua cơn nguy kịch=危篤を脱した"}, {"vi", "ja", "Bà nói được rồi.", "", "nói được=話せるようになった"}, {"vi", "ja", "Bà trở nặng rồi.", "", "trở nặng=容体が悪くなる"},
                {"vi", "ja", "Bà chuyển nặng rồi.", "", "chuyển nặng=容体が悪くなる"}, {"vi", "ja", "Bà yếu lắm rồi.", "", "yếu lắm=とても弱っている"}, {"vi", "ja", "Bà đang hấp hối.", "", "hấp hối=危篤"},
                {"vi", "ja", "Bà khá hơn rồi.", "", "khá hơn=良くなった"}, {"vi", "ja", "Bà không qua khỏi.", "", "không qua khỏi=助からなかった"},
                {"vi", "ja", "Bà trút hơi thở cuối cùng lúc ba giờ sáng.", "Bà trút hơi thở cuối cùng lúc 3 giờ sáng.", "trút hơi thở cuối cùng=息を引き取る"}, {"vi", "ja", "Bà tắt thở rồi.", "", "tắt thở=息が止まる"},
                {"vi", "ja", "Bà hết thở rồi.", "", "hết thở=息が止まる"}, {"vi", "ja", "Bà nói nhảm.", "", "nói nhảm=うわごとを言う"}, {"vi", "ja", "Bà đờ đẫn.", "", "đờ đẫn=ぼんやりしている"},
                {"vi", "ja", "Bà lừ đừ từ sáng.", "", "lừ đừ=ぐったりしている"}, {"vi", "ja", "Bà không nhận ra ai.", "", "không nhận ra ai=誰のことも分からない"}, {"ne", "ja", "उहाँ सिकिस्त हुनुहुन्छ।", "", "सिकिस्त=危篤"},
                {"ne", "ja", "उहाँ सिकिस्त बिरामी हुनुहुन्छ।", "", "सिकिस्त बिरामी=重体"}, {"ne", "ja", "उहाँलाई होस आयो।", "", "होस=意識 होस आयो=意識が戻りました"},
                {"ne", "ja", "होस फर्कियो।", "", "होस=意識 होस फर्कियो=意識が戻りました"}, {"ne", "ja", "उहाँ लठ्ठ पर्नुभएको छ।", "", "लठ्ठ पर्नुभएको=意識がもうろうとしている"},
                {"ne", "ja", "उहाँ कसैलाई चिन्नुहुन्न।", "", "कसैलाई चिन्नुहुन्न=誰のことも分からない"}, {"ne", "ja", "उहाँले अन्तिम सास लिनुभयो।", "", "अन्तिम सास लिनुभयो=息を引き取りました"},
                {"ja", "vi", "利用者さんの体を起こしてください。", "", "体を起こして=đỡ ngồi dậy 利用者さん=người được chăm sóc"}, {"ja", "vi", "峠を越えました。", "", "峠を越え=qua cơn nguy kịch"},
                {"ja", "vi", "今夜が山です。", "", "今夜が山=lúc này là lúc quyết định"}, {"ja", "vi", "うわごとを言っています。", "利用者さんがうわごとを言っています。", "うわごとを言って=nói sảng 利用者さん=người được chăm sóc"}, {"ja", "ne", "峠を越えました。", "", "峠を越えました=खतरामुक्त हुनुभयो"},
                {"ja", "ne", "息を引き取りました。", "", "息を引き取りました=बित्नुभयो"}, {"ja", "ne", "うわごとを言っています。", "利用者さんがうわごとを言っています。", "うわごとを言って=बरबराउनु 利用者さん=सेवाग्राही"}, {"vi", "ja", "Bà khá hơn hôm qua.", "", "khá hơn=良くなった"},
                {"vi", "ja", "Đỡ bà nằm xuống.", "Hãy đỡ bà nằm xuống.", "đỡ bà nằm xuống=寝かせてあげて"}, {"vi", "ja", "Đỡ bà ngồi xuống ghế.", "Hãy đỡ bà ngồi xuống ghế.", "đỡ bà ngồi xuống ghế=椅子に座るのを手伝う"},
                {"vi", "ja", "Dìu bà ra phòng ăn.", "Hãy 支えて bà ra phòng ăn.", ""}, {"vi", "ja", "Chân bà bị kẹt dưới xe lăn.", "Chân của bà bị kẹt dưới xe lăn.", ""},
                {"ne", "ja", "ओछ्यानबाट खस्न लाग्नुभयो।", "", "खस्न=落ちる"}, {"ne", "ja", "होस आयो।", "", "होस=意識 होस आयो=意識が戻りました"},
                {"vi", "ja", "Bốn tiếng nữa mới được uống thuốc tiếp.", "Phải đợi bốn giờ đồng hồ mới được uống thuốc tiếp.", ""}, {"vi", "ja", "Hôm qua bà nôn, cho bà nằm nghiêng là đỡ.", "", "đỡ=楽になる"},
                {"vi", "ja", "Bà nôn, cho bà nằm nghiêng là đỡ.", "Bà bị nôn, cho bà nằm nghiêng là đỡ.", "Bà=おばあさん đỡ=楽になる"}, {"vi", "ja", "Bà nôn rồi, cho bà nằm nghiêng đi.", "Bà bị nôn rồi, hãy cho bà nằm nghiêng sang một bên đi.", "Bà=おばあさん"},
                {"vi", "ja", "Bà rớt xuống giường lúc ba giờ sáng.", "Bà rơi khỏi giường lúc 3 giờ sáng.", ""}, {"vi", "ja", "Coi chừng bà rớt xuống giường!", "Coi chừng bà rơi khỏi giường!", ""},
                {"vi", "ja", "Đêm qua bà rơi xuống giường.", "Đêm qua bà rơi khỏi giường.", ""}, {"vi", "ja", "Đừng để bà lăn xuống giường.", "Đừng để bà lăn khỏi giường.", ""},
                {"vi", "ja", "Chị ơi, bà cụ rớt xuống giường rồi.", "Chị ơi, bà cụ rơi khỏi giường rồi.", "Chị ơi=すみません bà cụ=おばあさん"}, {"vi", "ja", "Bà hôn mê hai ngày rồi, hôm qua mới tỉnh.", "", "hôn mê=昏睡状態"},
                {"vi", "ja", "Bà hôn mê hai ngày rồi, giờ đã tỉnh.", "", "hôn mê=昏睡状態"}, {"ja", "ne", "口に指を入れて吐かせないでください。", "口に指を入れて吐かせようとしないでください。", "吐かせようとしないで=बान्ता नगराउनुहोस्"},
                {"ja", "vi", "口に指を入れて吐かせないでください。", "口に指を入れて吐かせようとしないでください。", ""},
                {"ja", "ne", "漂白剤を飲んだときは、吐かせないで、すぐに救急車を呼んでください。", "漂白剤を飲んだときは、吐かせようとしないで、すぐに救急車を呼んでください。", "吐かせようとしないで=बान्ता नगराईकन 救急車=एम्बुलेन्स"},
                {"ja", "vi", "漂白剤を飲んだときは、吐かせないで、すぐに救急車を呼んでください。", "漂白剤を飲んだときは、吐かせようとしないで、すぐに救急車を呼んでください。", ""}, {"ja", "ne", "疲れたら、ほかの人と交代してください。", "", "交代して=पालो फेर्नु"},
                {"ja", "ne", "疲れたら交代してください。", "疲れたらほかの人と交代してください。", "交代して=पालो फेर्नु"}, {"ja", "vi", "疲れたら交代してください。", "疲れたらほかの人と交代してください。", ""},
                {"ja", "ne", "疲れる前に、代わってください。", "疲れる前に、ほかの人と交代してください。", "交代して=पालो फेर्नु"}, {"ja", "vi", "疲れる前に、代わってください。", "疲れる前に、ほかの人と交代してください。", ""},
                {"vi", "ja", "Bà nằm trên giường, hôm qua bà ngã, đỡ bà ngồi dậy rồi.", "", "ngồi dậy=起き上がる đỡ bà ngồi dậy=体を起こしてあげる"},
                {"vi", "ja", "Bà ngất, đặt bà nằm nghiêng!", "Bà bị ngất, hãy đặt bà nằm nghiêng!", "Bà=おばあさん"}, {"vi", "ja", "Uống thuốc là đỡ.", "", "đỡ=楽になる"},
                {"vi", "ja", "Bà uống nước ấm thì đỡ.", "", "nước ấm=お湯 đỡ=楽になる"}, {"vi", "ja", "Em sẽ đỡ bà ngồi dậy nhé.", "", "ngồi dậy=起き上がる đỡ bà ngồi dậy=体を起こしてあげる"},
                {"vi", "ja", "Nghỉ một lát là đỡ ngay.", "", "đỡ=楽になる"}, {"vi", "ja", "Bà sốt hai ngày rồi, giờ đỡ rồi.", "Bà đã sốt suốt hai ngày, giờ đỡ rồi.", "đỡ=良くなる Bà=おばあさん"},
                // the same words in another role: hard to breathe, to phone, food, the pad of a nappy, somebody asleep
                {"ja", "ne", "あと何分で着きますか。", "", ""}, {"ja", "ne", "そばにいてください。", "", ""}, {"ja", "ne", "そばにいてくれてありがとう。", "", ""}, {"ja", "ne", "とげが刺さったので抜いてください。", "", ""}, {"ja", "ne", "カルチャーショックを受けました。", "", ""},
                {"ja", "ne", "下あごが少し赤いです。", "", ""}, {"ja", "ne", "口に物を入れたまま話さないでください。", "", "話さないでください=नबोल्नुहोस्"}, {"ja", "ne", "昼はそばを食べました。", "", ""}, {"ja", "ne", "水を飲ませてください。", "", ""},
                {"ja", "ne", "肩を叩いて知らせてください。", "", ""}, {"ja", "ne", "背中を優しくトントンしてください。", "", ""}, {"ja", "ne", "車椅子を強く押してください。", "", ""}, {"ja", "ne", "送迎車が来るまで、テレビを見ていてください。", "", ""},
                {"ja", "ne", "電話を切らないでください。", "", "電話を切らないでください=फोन नकाट्नुहोस्"}, {"ja", "vi", "お風呂に入ると疲れるので、休み休み入ってください。", "", "お風呂に入=tắm"}, {"ja", "vi", "これは骨が折れる仕事ですね。", "", ""},
                {"ja", "vi", "もうパッドを替えましたか。", "", "パッド=miếng lót"}, {"ja", "vi", "インスリンを4単位打ってください。", "インスリンを4単位注射してください。", "単位=đơn vị インスリン=insulin"}, {"ja", "vi", "ショックを受けました。", "", ""},
                {"ja", "vi", "ドアを強く押してください。", "", ""}, {"ja", "vi", "パッドを交換してください。", "", "パッド=miếng lót"}, {"ja", "vi", "今月の売り上げが上がるのを確認してください。", "", ""}, {"ja", "vi", "代わってもらえますか。", "", ""},
                {"ja", "vi", "動かさずに運ぶ方法はありますか。", "", ""}, {"ja", "vi", "危ないので、離れてください。", "", ""}, {"ja", "vi", "家族が来たら、玄関まで案内してください。", "", ""}, {"ja", "vi", "家族に連絡してください。", "", ""},
                {"ja", "vi", "眠っているので、無理に起こさないでください。", "", ""}, {"ja", "vi", "私は掃除をして、あなたは洗濯をしてください。", "", ""}, {"ja", "vi", "部屋の電気をつけてください。", "", ""}, {"ne", "ja", "आँखाले राम्ररी देख्नुहुन्न।", "", ""},
                {"ne", "ja", "आफैँ सास फेर्नुहुन्न, मेसिन चाहिन्छ।", "", ""}, {"ne", "ja", "उहाँ राम्ररी सास फेर्नुहुन्न।", "", ""}, {"ne", "ja", "उहाँ सुत्नुभएको दुई घण्टा भयो।", "", ""},
                {"ne", "ja", "औषधि खाँदा पेट पोल्यो।", "", "पेट पोल्यो=胃が焼けるように痛い"}, {"ne", "ja", "औषधि खाएको एक घण्टा भयो।", "औषधि खाएपछि एक घण्टा भयो।", ""}, {"ne", "ja", "के भयो, किन रुनुभयो?", "", ""},
                {"ne", "ja", "घाउ थिच्नुहोस्।", "", ""}, {"ne", "ja", "छाती थिचेजस्तो दुख्छ।", "", ""}, {"ne", "ja", "दिनमा तीन पटक खाना खानुहुन्छ।", "", "तीन पटक=3回"},
                {"ne", "ja", "दिनमा दुई पटक खाना खाएपछि पनि भोक लाग्छ।", "", "दुई पटक=2回"}, {"ne", "ja", "नाकबाट सास फेर्नुहुन्न, मुखबाट फेर्नुहुन्छ।", "", ""}, {"ne", "ja", "मन्त्रीको दौरा रद्द भयो।", "", ""},
                {"ne", "ja", "मन्त्रीको दौरा सुरु भयो।", "", ""}, {"ne", "ja", "मलाई एक्लै नछोड्नुहोस्।", "", ""}, {"ne", "ja", "मलाई बोलाउनुहोस्।", "", ""}, {"ne", "ja", "यो खबरले मलाई झट्का दियो।", "", ""},
                {"ne", "ja", "सरकारले नयाँ नियम हान्यो।", "", ""}, {"ne", "ja", "सास फेर्नुहोस्।", "", ""}, {"ne", "ja", "सास लामो तान्नुहोस्।", "", ""}, {"ne", "ja", "सासू छैन।", "", ""},
                {"ne", "ja", "सुगर कति छ?", "", "सुगर=血糖値"}, {"vi", "ja", "Bà bị ngã hôm qua.", "", "Bà=おばあさん"}, {"vi", "ja", "Bà còn khó thở không?", "", ""}, {"vi", "ja", "Bà có dễ thở không?", "", ""},
                {"vi", "ja", "Bà có khó thở không?", "", ""}, {"vi", "ja", "Bà ngủ được hai tiếng rồi.", "", ""}, {"vi", "ja", "Bà thở đều rồi.", "", ""},
                {"vi", "ja", "Dán miếng dán vào ngực bà sau khi tắm.", "Hãy dán miếng dán vào ngực bà sau khi tắm.", "miếng dán=貼り薬"}, {"vi", "ja", "Gọi điện mãi không ai nghe máy.", "", ""}, {"vi", "ja", "Hôm nay trời lạ lắm.", "", ""},
                {"vi", "ja", "Lấy cho tôi cái khăn.", "", ""}, {"vi", "ja", "Mạch bốn mươi.", "Mạch là 40.", "Mạch=脈拍"}, {"vi", "ja", "Mạch máu bà yếu lắm.", "", ""},
                {"vi", "ja", "Nhấn chuông hai lần rồi thổi nến.", "", "chuông=ナースコール"}, {"vi", "ja", "Ra cửa mua hai cái bánh.", "", ""}, {"vi", "ja", "Tim tôi đập nhanh vì hồi hộp.", "", ""},
                {"ne", "ja", "उहाँ लडेको कति बेर भयो?", "", "लडेको=転んだ"}, {"ne", "ja", "औषधि खाएको कति घण्टा भयो?", "", ""}, {"ne", "ja", "खाना खाएको दुई घण्टापछि मात्र औषधि खानुहोस्।", "", ""},
                {"ne", "ja", "छ घण्टा भयो, पिसाब आएको छैन।", "6 घण्टा भयो, पिसाब आएको छैन।", "पिसाब आएको छैन=おしっこが出ない"}, {"ne", "ja", "छ घण्टादेखि पिसाब भएको छैन।", "6 घण्टादेखि पिसाब भएको छैन।", ""},
                {"ne", "ja", "ज्वरो आएको कति घण्टा भयो?", "", "ज्वरो=熱"}, {"ne", "ja", "दुई घण्टापछि औषधि दिनुहोस्।", "", ""}, {"ne", "ja", "बेहोस भएको कति बेर भयो?", "", ""},
                {"vi", "ja", "Ba tiếng nữa bác sĩ đến.", "", ""}, {"vi", "ja", "Ba tiếng thay tã một lần.", "Thay tã cứ ba tiếng một lần.", ""}, {"vi", "ja", "Bà bị ngã mấy giờ?", "", ""},
                {"vi", "ja", "Bà bị ngất hai lần rồi.", "", "Bà=おばあさん"}, {"vi", "ja", "Bà gọi hai tiếng rồi im luôn.", "", ""}, {"vi", "ja", "Bà gọi một tiếng nữa là em tới liền.", "", ""},
                {"vi", "ja", "Bà ho hai tiếng.", "", "ho=咳"}, {"vi", "ja", "Bà ho suốt hai tiếng.", "", "ho=咳"}, {"vi", "ja", "Bà ngã cách đây một tiếng.", "", ""},
                {"vi", "ja", "Bà ngã tám giờ sáng.", "Bà ngã 8 giờ sáng.", ""}, {"vi", "ja", "Bà ngồi xe lăn ba tiếng rồi, cho bà nằm nghỉ đi.", "Bà ngồi xe lăn ba tiếng rồi, hãy cho bà nằm nghỉ đi.", ""},
                {"vi", "ja", "Bà ngủ được ba tiếng rồi.", "", ""}, {"vi", "ja", "Bà uống thuốc hai giờ mà.", "", ""}, {"vi", "ja", "Bà uống thuốc được một tiếng rồi.", "Bà uống thuốc cách đây một tiếng.", ""},
                {"vi", "ja", "Bà ăn một tiếng mới đi ngủ.", "", ""}, {"vi", "ja", "Bà ăn xong một tiếng rồi mới uống thuốc.", "", ""}, {"vi", "ja", "Bà đau suốt ba tiếng đồng hồ.", "", ""},
                {"vi", "ja", "Bà đợi hai tiếng rồi.", "", ""}, {"vi", "ja", "Bình oxy còn dùng được ba tiếng.", "", ""},
                {"vi", "ja", "Cho bà ngồi xe lăn không quá hai tiếng nhé.", "Hãy cho bà ngồi xe lăn không quá hai tiếng nhé.", ""}, {"vi", "ja", "Chị ơi, ba tiếng nữa em quay lại.", "", "Chị ơi=すみません"},
                {"vi", "ja", "Chị ấy mệt, chị bàn giao giúp em rồi.", "", "bàn giao=申し送り"}, {"vi", "ja", "Cách đây hai tiếng bà còn khỏe.", "", ""},
                {"vi", "ja", "Cứ hai tiếng trở mình cho bà một lần.", "Cứ 2 tiếng trở mình cho bà một lần.", "trở mình=寝返り"}, {"vi", "ja", "Em vào phòng, trở mình cho bà.", "Em vào phòng, làm 体位変換 cho bà.", ""},
                {"vi", "ja", "Hai lần uống phải cách nhau sáu tiếng.", "", ""}, {"vi", "ja", "Hai tiếng trước bà có uống thuốc hạ sốt.", "", "thuốc hạ sốt=解熱剤"},
                {"vi", "ja", "Hôm nay em làm thêm hai tiếng.", "", ""}, {"vi", "ja", "Khoảng hai tiếng nữa con gái bà đến.", "", "con gái bà=娘さん"}, {"vi", "ja", "Mất hai tiếng mới đến bệnh viện.", "", ""},
                {"vi", "ja", "Mỗi ca tám tiếng.", "", ""}, {"vi", "ja", "Nhịn ăn tám tiếng trước khi xét nghiệm.", "絶食 tám tiếng trước khi xét nghiệm.", ""}, {"vi", "ja", "Sau hai tiếng bà vẫn còn sốt.", "", ""},
                {"vi", "ja", "Sau một tiếng đo lại huyết áp vẫn cao.", "", ""}, {"vi", "ja", "Trong vòng hai tiếng đừng cho bà ăn.", "", ""}, {"vi", "ja", "Truyền dịch hết bốn tiếng.", "", "Truyền dịch=点滴"},
                {"vi", "ja", "Tám giờ rồi, đi ngủ thôi bà.", "Tám giờ rồi, chúng ta đi ngủ nhé.", ""}, {"vi", "ja", "Tối qua bà ngủ có hai tiếng.", "Tối hôm qua bà ngủ có hai tiếng.", ""},
                {"vi", "ja", "Điện thoại rơi xuống giường.", "", ""}, {"vi", "ja", "Bà ngã xuống giường.", "", ""}, {"vi", "ja", "Bà chưa tỉnh ngủ.", "", ""}, {"vi", "ja", "Tìm bà mãi mà không thấy.", "", ""},
                {"vi", "ja", "Em tìm thuốc hai tiếng rồi mà không thấy.", "", ""}, {"vi", "ja", "Bà đỡ ngồi dậy được rồi.", "", "ngồi dậy được=起き上がれる"}, {"vi", "ja", "Bà sốt hai ngày rồi, giờ vẫn sốt.", "", ""},
                {"vi", "ja", "Bà vừa ngồi dậy thì ngã.", "", "ngồi dậy=起き上がる"}, {"vi", "ja", "Đừng khóa bánh xe.", "Đừng khóa phanh xe lăn.", "khóa phanh=ブレーキをかける"}, {"vi", "ja", "Khóa bánh xe lại rồi.", "Khóa phanh xe lăn rồi.", "Khóa phanh=ブレーキをかける"},
                {"vi", "ja", "Em khóa phanh rồi.", "Em đã khóa phanh rồi.", "khóa phanh=ブレーキをかける"}, {"vi", "ja", "Bà ngã rồi mới có người thấy.", "Bà bị ngã rồi mới có người thấy.", "Bà=おばあさん"}, {"vi", "ja", "Bà không tỉnh táo lắm.", "", ""},
                {"ja", "vi", "峠を越えて、温泉に行きました。", "", ""}, {"vi", "ja", "Bà tỉnh ngủ chưa?", "Bà đã tỉnh ngủ chưa?", ""}, {"vi", "ja", "Bà sống ở tỉnh Nghệ An.", "", ""}, {"vi", "ja", "Quê em ở tỉnh khác.", "", ""},
                {"vi", "ja", "Chân bà yếu lắm.", "", ""}, {"vi", "ja", "Mắt bà yếu quá.", "", ""}, {"vi", "ja", "Bà nói được không?", "", ""}, {"vi", "ja", "Bà nói được tiếng Nhật.", "", ""},
                {"vi", "ja", "Xe này chở nặng quá.", "", ""}, {"vi", "ja", "Bà không thở được.", "", ""}, {"vi", "ja", "Bà hết thở dốc rồi.", "", "thở dốc=息切れ"}, {"vi", "ja", "Bà đi qua khỏi cầu rồi.", "", ""},
                {"vi", "ja", "Uống cà phê cho tỉnh táo.", "", ""}, {"vi", "ja", "Bà tỉnh giấc lúc hai giờ.", "", ""}, {"vi", "ja", "Bà tỉnh dậy rồi.", "", ""}, {"vi", "ja", "Bà chưa tỉnh.", "", ""},
                {"vi", "ja", "Bà vừa ăn xong thì nôn.", "", ""}, {"vi", "ja", "Bà vừa đứng lên thì ngã.", "", ""}, {"vi", "ja", "Vừa tiêm xong thì bà khó thở.", "", ""},
                {"vi", "ja", "Vừa uống thuốc xong là bà nôn.", "", ""}, {"vi", "ja", "Bà vừa uống thuốc xong đã nôn.", "", ""}, {"vi", "ja", "Vừa ra khỏi phòng thì bà gọi.", "", ""},
                {"vi", "ja", "Em vừa vào phòng thì thấy bà nằm dưới đất.", "", "nằm dưới đất=床の上に倒れて"}, {"vi", "ja", "Bà vừa tắm xong thì bị lạnh run.", "", "lạnh run=寒くて震える"},
                {"vi", "ja", "Ông vừa nằm xuống đã ngủ.", "", ""}, {"vi", "ja", "Bà vừa uống một ngụm là sặc.", "", "sặc=むせる"}, {"vi", "ja", "Bà vừa đi vừa ho.", "", "ho=咳"},
                {"vi", "ja", "Bà vừa tỉnh dậy.", "", ""}, {"vi", "ja", "Bà vừa ngất.", "", "Bà=おばあさん"}, {"vi", "ja", "Cứ ngồi dậy là bà chóng mặt.", "", "ngồi dậy=起き上がる"},
                {"vi", "ja", "Hễ ăn vào là bà nôn.", "", ""}, {"vi", "ja", "Cứ đứng lên là ông ngã.", "", ""}, {"vi", "ja", "Mỗi lần ho là ông đau ngực.", "", "ho=咳"},
                {"vi", "ja", "Ăn vào là bà nôn ra hết.", "", ""}, {"vi", "ja", "Uống thuốc vào là bà buồn ngủ.", "", ""}, {"vi", "ja", "Sau khi tiêm, bà nổi mẩn khắp người.", "", "nổi mẩn=発疹が出る"},
                {"vi", "ja", "Tiêm xong bà bị khó thở.", "", ""}, {"vi", "ja", "Uống thuốc này xong bà bị nổi mẩn.", "", "bị nổi mẩn=発疹が出る"}, {"vi", "ja", "Ăn tôm xong là bà ngứa khắp người.", "", ""},
                {"vi", "ja", "Bà về tỉnh rồi.", "", ""}, {"vi", "ja", "Con gái bà ở tỉnh.", "", "Con gái bà=娘さん"}, {"vi", "ja", "Ông lên tỉnh rồi.", "", ""}, {"vi", "ja", "Bà chuyển sang tỉnh khác rồi.", "", ""},
                {"vi", "ja", "Bà ấy ở trên tỉnh.", "", ""}, {"vi", "ja", "Bà thở hết hơi rồi ngồi nghỉ.", "", ""}, {"vi", "ja", "Hết thở khò khè rồi.", "", "thở khò khè=ゼーゼーする"},
                {"vi", "ja", "Bà lăn xe xuống giường.", "", ""}, {"vi", "ja", "Điện thoại của bà rơi xuống giường.", "", ""}, {"vi", "ja", "Ông ngồi dậy rồi xuống giường.", "", "ngồi dậy=起き上がる"},
                {"vi", "ja", "Hai tiếng rồi em chưa nghỉ.", "", ""}, {"vi", "ja", "Bà nói hai tiếng Nhật và Việt.", "", ""}, {"vi", "ja", "Bà ấy biết bốn thứ tiếng.", "", ""},
                {"vi", "ja", "Nghe hai tiếng chuông rồi hãy vào.", "", ""}, {"vi", "ja", "Bà ho hai tiếng rồi thôi.", "", "ho=咳"}, {"vi", "ja", "Bà gọi hai tiếng rồi mà không ai nghe.", "", ""},
                {"vi", "ja", "Bà ợ một tiếng rồi nằm xuống.", "", ""}, {"vi", "ja", "Trong ba tiếng tới không được ăn gì.", "", ""}, {"vi", "ja", "Trước khi mổ tám tiếng không được ăn.", "", ""},
                {"vi", "ja", "Truyền nước biển mất bốn tiếng.", "", "Truyền nước biển=点滴"}, {"vi", "ja", "Hai tiếng sau khi uống thuốc bà mới hạ sốt.", "", ""},
                {"vi", "ja", "Hai tiếng nữa phải uống thuốc.", "", ""}, {"vi", "ja", "Đợi hai tiếng rồi đo lại.", "", ""},
                {"vi", "ja", "Con gái bà ngất năm phút rồi.", "Con gái bà ngất 5 phút rồi.", "Con gái bà=娘さん"}, {"vi", "ja", "Con của bà ngất năm phút rồi.", "Con của bà ngất 5 phút rồi.", ""},
                {"vi", "ja", "Chồng bà ngất năm phút rồi.", "Chồng bà ngất 5 phút rồi.", ""}, {"vi", "ja", "Bạn của bà té hai tiếng rồi.", "Bạn của bà ngã hai tiếng rồi.", ""},
                {"vi", "ja", "Ông phòng bên té hai tiếng rồi.", "Ông phòng bên ngã hai tiếng rồi.", ""}, {"vi", "ja", "Kính của bà cụ rơi xuống giường.", "", ""},
                {"vi", "ja", "Con gái bà ngã hai tiếng rồi mới có người thấy.", "", "Con gái bà=娘さん"}, {"vi", "ja", "Con gái bà ngừng thở ba phút rồi.", "Con gái bà bị ngừng thở ba phút rồi.", "Con gái bà=娘さん ngừng thở=呼吸が止まった"},
                {"vi", "ja", "Lúc nãy bà ngất, đỡ bà nằm xuống là tỉnh lại.", "", "tỉnh lại=意識が戻る"}, {"vi", "ja", "Sáng nay bà nôn, cho bà nằm nghiêng.", "", ""},
                {"vi", "ja", "Hôm qua bà ngất. Đặt bà nằm nghiêng.", "", ""}, {"vi", "ja", "Nước mắt bà rơi xuống giường.", "", ""}, {"vi", "ja", "Mồ hôi bà rơi xuống giường.", "", ""},
                {"vi", "ja", "Mệt quá, bà lăn xuống giường ngủ luôn.", "", ""}, {"vi", "ja", "Kính bà rơi xuống giường.", "", ""}, {"vi", "ja", "Bà ngất hai tiếng rồi, vừa mới tỉnh.", "", ""},
                {"ja", "vi", "疲れたら、ほかの人と交代してください。", "", ""}, {"ne", "ja", "उहाँ रक्सी खाएर लठ्ठ पर्नुभयो।", "", ""}, {"ne", "ja", "गीत सुनेर लठ्ठ पर्नुभयो।", "", ""}, {"ja", "vi", "無理に吐かせないでください。", "", ""},
                {"ja", "ne", "無理に吐かせないでください。", "", ""}, {"vi", "ja", "Nếu bà ngã thì đỡ bà nhé.", "", ""}, {"vi", "ja", "Việc của em là đỡ bà dậy.", "", "đỡ bà dậy=おばあさんを起こす"},
                {"vi", "ja", "Bà ngất năm phút rồi, giờ tỉnh rồi.", "Bà ngất 5 phút rồi, giờ tỉnh rồi.", ""},
        }) { String in = modelInput(p[0], p[1], p[2]); eq(in, p[3].isEmpty() ? p[2] : p[3], "emergency " + p[1] + " " + p[2]); eq(hints(p[0], p[1], in), p[4], "emergency, hints " + p[1] + " " + p[2]); }
    }

    /** a number is never cut in itself or before what it counts: "tiêm hai mươi lăm đơn vị" came out as the 20th and 5 units (2026-12-31) */
    private static void numbersWhole1231() {
        String[] ones = "không một hai ba bốn năm sáu bảy tám chín".split(" ");
        java.util.List<String> said = new java.util.ArrayList<>(java.util.Arrays.asList("mười lăm", "ba mươi bảy phẩy năm", "ba mươi tám độ rưỡi", "một trăm hai mươi trên tám mươi", "một trăm linh năm", "hai viên rưỡi", "không chín không ba bảy hai không năm"));
        for (int t = 2; t < 10; t++) for (int o = 0; o < 10; o++)
            for (String last : o == 0 ? new String[]{""} : o == 1 ? new String[]{" mốt"} : o == 4 ? new String[]{" bốn", " tư"} : o == 5 ? new String[]{" lăm"} : new String[]{" " + ones[o]}) {
                said.add(ones[t] + " mươi" + last);
                said.add("một trăm " + ones[t] + " mươi" + last);
            }
        for (String n : said) for (String unit : new String[]{"đơn vị", "viên", "ml", "mg", "giờ", "lần", "độ", "nhịp", "người", "xê xê", "gờ ram"})
            for (String frame : new String[]{"tiêm insulin %s cho bà", "cho bà uống %s thuốc hạ sốt nhé", "hôm nay bà tiểu được %s", "bà sốt %s báo y tá đi"}) {
                String t = String.format(frame, n + " " + unit), r = ViStops.restore(t);
                if (!r.toLowerCase(java.util.Locale.ROOT).contains(n + " " + unit)) throw new AssertionError("a number cut in two: " + t + " -> " + r);
            }
    }

    /** speech has no marks: the full stops are put back between two sentences, and one sentence stays whole (2026-12-31) */
    private static void stops1231() {
        for (String[] p : new String[][]{
                {"bà ăn xong rồi dọn khay đi", "bà ăn xong rồi. Hãy dọn khay đi"},
                {"bà khát rồi rót nước giúp em", "bà khát rồi. Hãy rót nước"},
                {"bà mỏi rồi đỡ bà ngồi xuống", "bà mỏi rồi. Hãy đỡ bà ngồi xuống"},
                {"bà gọi kìa ra xem bà cần gì đi", "bà gọi kìa. Ra xem bà cần gì đi"},
                {"đèn hỏng rồi báo quản lý đi", "đèn hỏng rồi. Hãy báo cho quản lý đi"},
                {"em bận rồi chị lấy giúp em cái khăn", "em bận rồi. Chị hãy lấy cái khăn"},
                {"bà uống thuốc rồi em ghi vào sổ rồi", "bà uống thuốc rồi. Em ghi vào sổ rồi"},
                {"bà ngã rồi có ai ở đó không", "bà bị ngã rồi. Có ai ở đó không"},
                {"bà có đau không em xoa cho bà nhé", "bà có đau không. Em sẽ xoa cho bà nhé"},
                {"bà cần gì em lấy cho", "bà cần gì. Em lấy cho"},
                {"nói nhỏ thôi bà ngủ rồi", "hãy nói nhỏ thôi. Bà ngủ rồi"},
                {"vâng ạ em sẽ gọi bác sĩ", "vâng ạ. Em sẽ gọi bác sĩ"},
                {"ông kato ngất rồi gọi bác sĩ", "ông Kato bị ngất rồi. Hãy gọi bác sĩ"},
                {"chưa bà chưa uống thuốc", "chưa bà chưa uống thuốc"},
                {"bà sốt mấy tiếng rồi mà không hạ ạ", "đã mấy giờ đồng hồ kể từ khi bà bắt đầu sốt. bà vẫn không hạ sốt ạ"},
                {"tôi sốt mấy tiếng rồi mà không hạ", "đã mấy giờ đồng hồ kể từ khi tôi bắt đầu sốt. tôi vẫn không hạ sốt"},
                {"bà sốt hai tiếng rồi mà chưa hạ", "đã hai giờ đồng hồ kể từ khi bà bắt đầu sốt. bà vẫn chưa hạ sốt"},
                {"tay em bẩn chị mở cửa giúp em với", "tay em bẩn. Chị hãy mở cửa"},
                {"tôi ở lại đây với bà yoshida anh hãy gọi cấp cứu", "tôi sẽ ở bên bà Yoshida. Anh hãy gọi cấp cứu"},
                {"ông muốn đi vệ sinh dìu ông đi", "ông muốn đi vệ sinh dìu ông đi"},
                {"bà ngã rồi đi nhanh lên", "bà bị ngã rồi đi nhanh lên"},
                {"chào bà hôm nay bà khỏe không", "chào bà hôm nay bà khỏe không"},
                {"bà nằm nghỉ đi không lại mệt", "bà hãy nằm nghỉ đi để không bị mệt"},
                {"bà yamada đi chậm thôi không là ngã đấy", "bà Yamada hãy đi chậm thôi để không bị ngã"},
                {"ăn chậm thôi không thì nghẹn đấy", "hãy ăn chậm thôi để không bị nghẹn"},
                {"bà nhờ em lấy chăn đi", "bà nhờ tôi lấy chăn đi"},
                {"con gái bà mở cửa rồi", "con gái bà mở cửa rồi"},
                {"áo của chị giặt giúp em nhé", "áo của chị giặt giúp em nhé"},
                {"bà ngủ rồi chị tắt đèn giúp em", "bà ngủ rồi. Chị hãy tắt đèn"},
                {"cảm ơn em đỡ bà giúp chị nhé", "cảm ơn em. Hãy đỡ bà nhé"},
                {"không được đứng dậy kẻo ngã", "không được đứng dậy để không bị ngã"},
                {"bà sato hiểu con nói gì không", "bà Sato hiểu con nói gì không"},
                {"tôi không hiểu chị nói lại được không", "tôi không hiểu. Chị nói lại được không"},
                {"hai tiếng rồi mà bà vẫn chưa tỉnh", "đã hai giờ đồng hồ rồi mà bà vẫn chưa tỉnh lại"},
                {"dán miếng dán vào ngực phải và sườn trái", "dán miếng dán vào ngực phải và sườn trái"},
                {"cất kéo đi kẻo bà lấy", "hãy cất kéo đi để bà không lấy"},
                {"em không thể đỡ ông nakamura một mình ông nặng quá", "em không thể đỡ ông Nakamura một mình. Ông nặng quá"},
                {"chảy máu rồi lấy bông băng lại đây", "chảy máu rồi. Hãy mang bông băng lại đây"},
                {"bà ngất rồi gọi cấp cứu rồi ép tim đi", "bà bị ngất rồi. Hãy gọi cấp cứu rồi ép tim đi"},
                {"ép ba mươi lần rồi thổi hai lần", "ép 30 lần rồi thổi hai lần"},
                {"đường huyết có bốn mươi bà lơ mơ rồi", "đường huyết có 40 bà lơ mơ rồi"},
                {"hai tiếng sau tôi quay lại", "hai giờ đồng hồ sau, tôi quay lại"},
                {"bà tụt huyết áp cho bà nằm xuống", "bà tụt huyết áp, hãy cho bà nằm xuống"},
                {"sốc điện mọi người tránh ra", "sốc điện mọi người tránh ra"},
                {"mạch tụt còn bốn mươi", "mạch giảm còn 40"},
                {"khóa phanh xe lăn lại", "hãy khóa phanh xe lăn"},
                {"bà cứ đi từ từ thôi ạ", "bà hãy đi chậm thôi ạ"},
                {"bác đi đứng cẩn thận nhé", "bác đi đứng cẩn thận nhé"},
                {"bác thôi hút thuốc đi", "bác thôi hút thuốc đi"},
                {"bà nhờ em lấy chăn đi", "bà nhờ tôi lấy chăn đi"},
                {"bà để em đỡ bà dậy nhé", "em sẽ đỡ bà dậy cho bà nhé"},
                {"bà đứng dậy để em thay ga nhé", "bà đứng dậy để em thay ga trải giường nhé"},
                {"đỡ bà ra ghế cho em thay ga với", "hãy đỡ bà ra ghế cho em thay ga trải giường với"},
                {"bà tự lau mặt đi", "bà tự lau mặt đi"},
                {"bà đi chợ rồi về", "bà đi chợ rồi về"},
                {"bà ăn rồi uống thuốc", "bà ăn rồi uống thuốc"},
                {"bà uống thuốc trước khi ăn", "bà uống thuốc trước khi ăn"},
                {"bà không ăn được cá", "bà không ăn được cá"},
                {"bà yamada không uống sữa", "bà Yamada không uống sữa"},
                {"ông ơi cháu đỡ ông dậy nhé", "ông ơi cháu sẽ đỡ ông dậy nhé"},
                {"em chưa cho bà uống thuốc", "em vẫn chưa cho bà uống thuốc"},
                {"bà không mở mắt ra được", "bà không mở mắt ra được"},
                {"đừng cho bà uống nước", "đừng cho bà uống nước"},
                {"bà đi vệ sinh đi", "bà đi vệ sinh đi"},
        }) eq(modelInput("vi", "ja", p[0]), p[1], "stops " + p[0]);
    }

    /** a name after bà, ông ..., or before "san": the sentence is read as if it had none. Made-up sentences read on the phone's own model and the public one (2026-12-31).
     *  Sentence, what the model is given ("" = the sentence itself), hints */
    private static void named1231() {
        for (String[] p : new String[][]{
                {"Bà Yamada tỉnh rồi.", "", "tỉnh=目が覚める"}, {"Yamada san tỉnh rồi.", "", "tỉnh=目が覚める"}, {"Yamada xăng tỉnh rồi.", "Yamada san tỉnh rồi.", "tỉnh=目が覚める"},
                {"yamada xăng tỉnh rồi", "Yamada san tỉnh rồi", "tỉnh=目が覚める"}, {"Bà yamada tỉnh rồi", "Bà Yamada tỉnh rồi", "tỉnh=目が覚める"},
                {"Ông Watanabe ngất năm phút rồi.", "Đã 5 phút kể từ khi ông Watanabe ngất.", ""}, {"Bà Yamada bị co giật ba phút rồi.", "Đã ba phút kể từ khi bà Yamada bắt đầu co giật.", "co giật=けいれん"},
                {"Bà Kato sốt hai tiếng rồi.", "Đã hai giờ đồng hồ kể từ khi bà Kato bắt đầu sốt.", ""}, {"Bà Sato hôn mê hai ngày rồi.", "Đã hai ngày kể từ khi bà Sato hôn mê.", "hôn mê=昏睡状態"},
                {"Tim bà Yamada không đập nữa.", "Tim bà Yamada ngừng đập rồi.", "Tim=心臓"}, {"Tim ông Kato ngừng đập rồi.", "", "Tim=心臓"},
                {"Bà Yamada rớt xuống giường lúc ba giờ sáng.", "Bà Yamada rơi khỏi giường lúc 3 giờ sáng.", ""}, {"Ông Kobayashi lăn xuống giường rồi.", "Ông Kobayashi lăn khỏi giường rồi.", ""},
                {"Bà Yamada nuốt mất răng giả rồi.", "", "nuốt=飲み込む"}, {"Bà Yamada nuốt phải hàm giả rồi, gọi bác sĩ ngay!", "Bà Yamada nuốt phải hàm giả rồi. Hãy gọi bác sĩ ngay!", "nuốt=飲み込む"},
                {"Bà Yamada bị nghẹn, vỗ lưng cho bà Yamada đi!", "Bà Yamada bị nghẹn, hãy vỗ lưng cho bà đi!", "vỗ lưng=背中をたたく"}, {"Bà Yamada ngất rồi, gọi cấp cứu!", "Bà Yamada bị ngất rồi. Hãy gọi cấp cứu!", ""},
                {"Ông Watanabe không thở, gọi cấp cứu!", "Ông Watanabe không thở, hãy gọi cấp cứu!", ""}, {"Em ơi, bà Yamada ngất rồi, gọi cấp cứu!", "Em ơi, bà Yamada bị ngất rồi. Hãy gọi cấp cứu!", "Em ơi=ねえ"},
                {"Bà Kato khó thở, gọi y tá!", "Bà Kato khó thở, hãy gọi y tá!", ""}, {"Khi ông Kato ngã, gọi bác sĩ.", "Khi ông Kato ngã, hãy gọi bác sĩ.", ""},
                {"Hãy đỡ ông Watanabe ngồi lên xe lăn.", "", "đỡ ông ngồi lên xe lăn=車椅子に座るのを手伝う"}, {"Đỡ bà Yamada ngồi lên ghế giúp em.", "Hãy đỡ bà Yamada ngồi lên ghế.", "đỡ bà ngồi lên ghế=椅子に座るのを手伝う"},
                {"Đỡ ông Kato ngồi lên ghế bô giúp em.", "Hãy đỡ ông Kato ngồi lên ghế bô.", "đỡ ông ngồi lên ghế bô=ポータブルトイレに座るのを手伝う ghế bô=ポータブルトイレ"},
                {"Tay chân bà Yamada tím tái hết rồi.", "Tay chân bà Yamada đã chuyển sang màu tím.", ""}, {"Người bà Yamada tím tái hết rồi.", "Toàn thân bà Yamada đã chuyển sang màu tím.", ""},
                {"Bà Yamada tím tái rồi, không thở!", "Mặt và môi bà Yamada đã chuyển sang màu tím, không thở!", "môi=唇"}, {"Môi ông Kato có tím tái không?", "Môi ông Kato có chuyển sang màu tím không?", "Môi=唇"},
                {"Bà Yamada hết tím tái rồi.", "Mặt và môi bà Yamada không còn tím nữa.", "môi=唇"}, {"Môi bà Yamada không tím tái.", "Môi bà Yamada không chuyển sang màu tím.", "Môi=唇"},
                {"Môi bà Yamada bớt tím rồi.", "", "bớt tím=紫色が薄くなる"}, {"Gọi mãi mà bà Yamada không mở mắt.", "Bà Yamada không mở mắt khi được gọi tên.", ""},
                {"Gọi ông Kato mãi không tỉnh.", "Gọi tên mãi mà ông Kato không tỉnh.", "tỉnh=目が覚める"}, {"Gọi mãi bà Yamada không trả lời, không thở!", "Gọi tên bà Yamada nhưng không trả lời, không thở!", ""},
                {"Bà Yamada sốt mấy tiếng rồi?", "Đã bao nhiêu giờ đồng hồ kể từ khi bà Yamada bị sốt?", ""}, {"Ông Kato ngã mấy tiếng rồi?", "Đã mấy giờ đồng hồ kể từ khi ông Kato ngã?", ""},
                {"Yamada xăng ơi, uống thuốc nhé.", "Yamada san ơi, uống thuốc nhé.", ""}, {"Có gì thì bà Yamada gọi con nhé.", "Bà Yamada ơi, có gì thì hãy gọi tôi nhé.", ""},
                {"Đau thì ông Kato bấm chuông nhé.", "Ông Kato ơi, đau thì bấm chuông nhé.", "chuông=ナースコール"}, {"Cần gì bà Yamada cứ gọi em nhé.", "Bà Yamada ơi, cần gì thì hãy gọi tôi nhé.", ""},
                {"Mời bà Yamada vào ạ.", "Bà Yamada ơi, mời bà vào ạ.", ""}, {"Mời ông Kato lên xe.", "Ông Kato hãy lên xe.", ""}, {"Gọi bác sĩ giúp em Yamada san.", "Yamada san ơi, hãy gọi bác sĩ giúp em.", ""},
                {"Đưa takahashi xăng vào phòng ăn giúp em với.", "Hãy đưa Takahashi san vào phòng ăn.", ""}, {"Tối qua yamada xăng không ngủ được.", "Tối hôm qua Yamada san không ngủ được.", ""},
                {"Anh Kato tỉnh rồi.", "", "tỉnh=目が覚める"}, {"Bà Yamada đau ngực ba mươi phút rồi, gọi cấp cứu ngay!", "Đã 30 phút kể từ khi bà Yamada bắt đầu đau ngực. Hãy gọi cấp cứu ngay!", ""},
                {"Bà Yamada tỉnh hẳn rồi.", "", "tỉnh hẳn=すっかり目が覚める"}, {"Bà Sato qua khỏi rồi.", "", "qua khỏi=持ち直した"},
                {"Nắm chặt tay lại nhé bà Yamada.", "Bà Yamada ơi, nắm chặt tay lại nhé.", "nắm chặt tay lại=こぶしを握る"},
                // the same as before: a rule that already knew the name, petrol, a name that is no person, a sentence that no rule changes
                {"Ông Watanabe trở nặng rồi.", "", "trở nặng=容体が悪くなる"}, {"Bà Yamada không thở.", "", ""}, {"Bà Yamada còn mạch nhưng không thở.", "", "mạch=脈"},
                {"Bà Yamada bị ngừng tim rồi, ép tim đi!", "Bà Yamada bị ngừng tim rồi, hãy ép tim đi!", "ép tim=心臓マッサージ bị ngừng tim=心停止"}, {"Yamada san ơi, có đau không?", "", ""},
                {"Có đau không, Yamada san?", "", ""}, {"Bà Yamada ơi, bà há miệng ra ạ.", "Bà Yamada ơi, bà hãy há miệng ra ạ.", "há miệng ra=口を開ける"}, {"Cô Yoshida ngất rồi.", "", ""},
                {"Chú Kobayashi trở nặng rồi.", "", "trở nặng=容体が悪くなる"}, {"Cụ Yamada tắt thở rồi.", "", "tắt thở=息が止まる"}, {"Bệnh nhân Sato hôn mê rồi.", "", "hôn mê=昏睡状態"},
                {"Bà Yamada ăn xong hai tiếng rồi.", "", ""}, {"Bà Yamada chưa uống thuốc hai tiếng rồi.", "", ""},
                {"Bà Yamada uống thuốc hai tiếng rồi mà chưa đỡ.", "Bà Yamada uống thuốc cách đây hai tiếng mà chưa đỡ.", ""}, {"Bà Yamada vẫn còn tỉnh.", "", "vẫn còn tỉnh=意識がある"},
                {"Ông Kato lừ đừ quá.", "", "lừ đừ=ぐったりしている"}, {"Bà Yamada đờ đẫn cả người.", "", "đờ đẫn=ぼんやりしている"}, {"Ông Watanabe không qua khỏi.", "", "không qua khỏi=助からなかった"},
                {"Bà Yamada co giật, gọi cấp cứu đi!", "Bà Yamada đang co giật, hãy gọi cấp cứu đi!", "co giật=けいれん"}, {"Hết xăng rồi.", "", ""}, {"Xe honda hết xăng rồi.", "", ""}, {"Đổ xăng rồi hãy đi.", "", ""},
                {"Cho bà insulin chưa?", "", ""}, {"Ông bà Yamada đến rồi.", "", ""}, {"Bà ơi bà Yamada đâu rồi?", "Bà ơi bà Yamada ở đâu rồi?", ""}, {"Em học tiếng Anh ở Tokyo.", "", ""},
                {"Khi bà Yamada gọi thì anh Kato chạy đến.", "", ""}, {"Người Anh Quốc đó là bác sĩ.", "", ""}, {"Bà Yamada là mẹ của anh Kato.", "", ""}, {"Con gái bà Yamada đến thăm.", "", ""},
                {"Tôi là Yamada.", "", ""}, {"Em tên là Kato.", "", ""}, {"Phòng của bà Yamada ở tầng hai.", "", ""}, {"Bà Yamada thích uống trà.", "", ""}, {"Hôm nay ông Kato vui.", "", ""},
                {"Bà Yamada đi dạo rồi.", "", ""}, {"Hôm qua bà Yamada ngất, gọi cấp cứu.", "", ""}, {"Bà Yamada mặc áo tím.", "", ""}, {"Bà Yamada cười rồi.", "", ""},
        }) { String in = modelInput("vi", "ja", p[0]); eq(in, p[1].isEmpty() ? p[0] : p[1], "named " + p[0]); eq(hints("vi", "ja", in), p[2], "named, hints " + p[0]); }
    }

    /** choking, "or you will fall", out of reach, hurry up, call somebody; made-up sentences read on both models (2026-12-31).
     *  Sentence, what the model is given ("" = the sentence itself), hints */
    private static void warnings1231() {
        for (String[] p : new String[][]{
                {"Bà bị sặc rồi.", "", "bị sặc=むせる Bà=おばあさん"}, {"Bà sặc rồi!", "Bà bị sặc rồi!", "bị sặc=むせる Bà=おばあさん"}, {"Bà Yamada có bị sặc không?", "", "bị sặc=むせる"},
                {"Bà uống nước hay sặc.", "Bà hay bị sặc khi uống nước.", "bị sặc=むせる"}, {"Ông Kato ăn cháo hay bị sặc.", "Ông Kato hay bị sặc khi ăn cháo.", "bị sặc=むせる"},
                {"Coi chừng sặc đấy.", "Cẩn thận kẻo sặc đấy.", "sặc=むせる"}, {"Bà lại sặc nữa rồi.", "", "sặc=むせる Bà=おばあさん"}, {"Uống từ từ kẻo sặc nhé.", "Hãy uống từ từ để không bị sặc nhé.", "bị sặc=むせる"},
                {"Đi chậm thôi, kẻo ngã đấy.", "Hãy đi chậm thôi để không bị ngã.", ""}, {"Nằm yên kẻo đau.", "Hãy nằm yên để không bị đau.", "nằm yên=じっとしている"},
                {"Bà Yamada ơi, đi từ từ kẻo ngã nhé.", "Bà Yamada ơi, hãy đi từ từ để không bị ngã nhé.", ""}, {"Đừng chạy kẻo ngã nhé.", "Đừng chạy để không bị ngã nhé.", ""},
                {"Bà uống thuốc đi kẻo quên.", "Bà hãy uống thuốc đi để không quên.", ""}, {"Ông Kato ngồi dậy từ từ kẻo choáng.", "Ông Kato hãy ngồi dậy từ từ để không bị choáng.", "ngồi dậy=起き上がる"},
                {"Đừng để bà nằm một mình kẻo bà ngã.", "Đừng để bà nằm một mình để bà không bị ngã.", ""}, {"Không được đứng dậy kẻo ngã.", "Không được đứng dậy để không bị ngã.", ""},
                {"Trở mình cho bà hai tiếng một lần kẻo loét.", "Hãy trở mình cho bà cứ hai tiếng một lần để không bị loét.", "loét=床ずれ trở mình=寝返り"},
                {"Kiểm tra lại tên kẻo nhầm thuốc.", "Hãy kiểm tra lại tên để không bị nhầm thuốc.", ""}, {"Uống từ từ không là sặc đấy.", "Hãy uống từ từ để không bị sặc.", "bị sặc=むせる"},
                {"Đứng dậy từ từ, nếu không thì chóng mặt đấy.", "Hãy đứng dậy từ từ để không bị chóng mặt.", ""}, {"Đừng đứng dậy một mình, ngã đấy!", "Đừng đứng dậy một mình để không bị ngã!", ""},
                {"Bà đừng chạy, ngã đấy!", "Bà đừng chạy để không bị ngã!", ""}, {"Đừng sờ vào ấm nước, bỏng đấy!", "Đừng sờ vào ấm nước để không bị bỏng!", ""},
                {"Mặc áo vào không thì cảm lạnh.", "Hãy mặc áo vào để không bị cảm lạnh.", ""}, {"Em đi trước kẻo trễ.", "Em đi trước để không trễ.", ""},
                {"Con ăn từ từ kẻo sặc nhé.", "Con hãy ăn từ từ để không bị sặc nhé.", "bị sặc=むせる"}, {"Bà ăn đi kẻo nguội.", "Bà hãy ăn đi kẻo nguội.", "nguội=冷める"},
                {"Nâng thành giường lên kẻo ông Kato ngã xuống đất.", "Hãy nâng thành giường lên để ông Kato không bị ngã xuống đất.", ""}, {"Bà mặc áo nhanh lên.", "Bà hãy mặc áo nhanh lên.", ""},
                {"Đi nhanh lên.", "Hãy đi nhanh lên.", "đi nhanh lên=急いで行く"}, {"Bà ngã rồi, đi nhanh lên!", "Bà bị ngã rồi, hãy đi nhanh lên!", "đi nhanh lên=急いで行く Bà=おばあさん"},
                {"Đi nhanh lên kẻo muộn.", "Hãy đi nhanh lên để không muộn.", "đi nhanh lên=急いで行く"}, {"Đừng cho bà ăn nhanh.", "Đừng cho bà ăn quá nhanh.", ""},
                {"Ông Kato đừng với tay, ngã đấy.", "Ông Kato đừng vươn tay ra để không bị ngã.", ""}, {"Đừng với tay lấy cốc nước kẻo ngã.", "Đừng vươn tay ra lấy cốc nước để không bị ngã.", ""},
                {"Khi ông Kato ngã, gọi bác sĩ.", "Khi ông Kato ngã, hãy gọi bác sĩ.", ""}, {"Có gì, gọi bác sĩ.", "Nếu có chuyện gì, hãy gọi bác sĩ.", ""},
                {"Cần gì, gọi y tá nhé.", "Nếu cần gì, hãy gọi y tá nhé.", ""}, {"Bà Yamada nuốt phải pin, gọi bác sĩ ngay.", "Bà Yamada lỡ nuốt nhầm pin, hãy gọi bác sĩ ngay.", "pin=電池"},
                {"Bà Yamada co cứng cả người, gọi bác sĩ!", "Bà Yamada co cứng cả người, hãy gọi bác sĩ!", ""},
                {"Bà Sato ngừng thở rồi, gọi cấp cứu và mang AED lại đây!", "Bà Sato bị ngừng thở rồi. Hãy gọi cấp cứu và mang AED lại đây!", "ngừng thở=呼吸が止まった"},
                {"Gọi bà Yamada mãi mà bà không tỉnh.", "Gọi tên mãi mà bà Yamada không tỉnh.", "tỉnh=目が覚める"}, {"Gọi 119.", "Hãy gọi 119.", ""}, {"Mau gọi bác sĩ!", "Hãy mau gọi bác sĩ!", ""},
                {"Hôm qua bà ngất, gọi cấp cứu ngay.", "", ""}, {"Hôm qua ông Kato ngã, gọi cấp cứu ngay là đỡ.", "", "đỡ=楽になる"}, {"Khóa cửa lại kẻo bà ra ngoài.", "Hãy khóa cửa lại để bà không ra ngoài.", ""},
                {"Để thuốc xa tầm tay kẻo bà uống nhầm.", "Hãy để thuốc xa tầm tay để bà không uống nhầm.", "xa tầm tay=手の届かないところ"},
                {"Để thuốc xa tầm tay trẻ em.", "Hãy để thuốc xa tầm tay trẻ em.", "xa tầm tay=手の届かないところ"}, {"Thuốc này để ngoài tầm với của bà Yamada nhé.", "", "ngoài tầm với=手の届かないところ"},
                {"Bà bị hăm rồi.", "", "bị hăm=おむつかぶれ"}, {"Thay tã cho bà kẻo hăm.", "Hãy thay tã cho bà để không bị hăm.", "bị hăm=おむつかぶれ"},
                {"Đừng để cốc ở mép bàn kẻo rơi.", "Đừng đặt cốc ở mép bàn để không rơi.", ""}, {"Bà ngậm miệng lại kẻo nước chảy ra.", "Bà hãy ngậm miệng lại để nước không chảy ra.", "ngậm miệng lại=口を閉じる"},
                {"Đóng cổng lại kẻo ông Kato đi lạc.", "Hãy đóng cổng lại để ông Kato không đi lạc.", ""}, {"Giữ tay bà kẻo bà rút kim.", "Hãy giữ tay bà để bà không rút kim.", ""},
                {"Bà không thở gọi cấp cứu", "Bà không thở, hãy gọi cấp cứu", ""}, {"Bà yamada không thở gọi cấp cứu", "Bà Yamada không thở, hãy gọi cấp cứu", ""},
                {"Bà ngất rồi gọi bác sĩ đi", "Bà bị ngất rồi. Hãy gọi bác sĩ đi", "Bà=おばあさん"}, {"Bà ngất mau gọi bác sĩ", "Bà ngất. Hãy mau gọi bác sĩ", ""},
                {"Bà co giật gọi cấp cứu đi", "Bà đang co giật, hãy gọi cấp cứu đi", "co giật=けいれん"}, {"Bà ngã rồi gọi bác sĩ giúp em", "Bà bị ngã rồi. Hãy gọi bác sĩ giúp em", "Bà=おばあさん"},
                {"Bà không thở được gọi cấp cứu ngay", "Bà không thở được. Hãy gọi cấp cứu ngay", ""}, {"Bà không thở chị gọi cấp cứu đi", "Bà không thở. Chị gọi cấp cứu đi", ""},
                {"Bà ngất năm phút rồi gọi cấp cứu", "Đã 5 phút kể từ khi bà ngất. Hãy gọi cấp cứu", ""}, {"Nếu bà không thở gọi cấp cứu", "Nếu bà không thở, hãy gọi cấp cứu", ""},
                {"Khi bà đau gọi y tá nhé", "Khi bà đau, hãy gọi y tá nhé", ""}, {"Ông hóc gọi một một chín", "Ông ấy bị hóc, hãy gọi 119", "bị hóc=のどに詰まった"},
                {"Bà bất tỉnh gọi cấp cứu rồi ép tim đi", "Bà bất tỉnh, hãy gọi cấp cứu rồi ép tim đi", "ép tim=心臓マッサージ"},
                {"Bà hóc rồi gọi điều dưỡng nhanh lên", "Bà bị hóc rồi. Hãy gọi điều dưỡng nhanh lên", "bị hóc=のどに詰まった"}, {"Đi nhanh lên, bà ngã rồi!", "Hãy đi nhanh lên! Bà bị ngã rồi!", "đi nhanh lên=急いで行く Bà=おばあさん"},
                {"Đưa bà vào nhà kẻo lạnh.", "Hãy đưa bà vào nhà để không bị lạnh.", ""}, {"Để dao và kéo xa tầm tay của bà.", "Hãy để dao và kéo xa tầm tay của bà.", "kéo=はさみ xa tầm tay=手の届かないところ"},
                {"Chị Mai đẩy xe lăn từ từ kẻo bà ngã.", "Chị Mai hãy đẩy xe lăn từ từ để bà ấy không bị ngã.", "Chị Mai=マイさん"}, {"Cất kéo đi kẻo bà lấy.", "Hãy cất kéo đi để bà không lấy.", "kéo=はさみ"},
                {"Đếm lại số kéo nhé.", "", "kéo=はさみ"}, {"Bà leo lên ghế kìa!", "Bà đang leo lên ghế kìa!", ""}, {"Bà cầm kéo kìa!", "Bà đang cầm kéo kìa!", "kéo=はさみ"},
                {"Cất dao với kéo vào tủ.", "Hãy cất dao và kéo vào tủ.", "kéo=はさみ"}, {"Bà không thở tôi gọi cấp cứu", "Bà không thở. Tôi gọi cấp cứu", ""}, {"Bà đau quá bà gọi y tá", "Bà đau quá. Bà gọi y tá", ""},
                {"Cắt nhỏ ra không là bà hóc đấy.", "Hãy cắt nhỏ ra để bà không bị hóc.", "bị hóc=のどに詰まった"}, {"Trông bà không là bà ngã đấy.", "Hãy trông bà để bà không bị ngã.", ""},
                {"Khóa bánh xe lại không là bà trượt đấy.", "Hãy khóa phanh xe lăn để bà không bị trượt.", "khóa phanh=ブレーキをかける"}, {"Bà hóc rồi!", "Bà bị hóc rồi!", "bị hóc=のどに詰まった"},
                {"Môi ông Kato có tím tái không?", "Môi ông Kato có chuyển sang màu tím không?", "Môi=唇"}, {"Để dao xa tầm tay của bà chưa?", "", "xa tầm tay=手の届かないところ"},
                {"Để dao xa tầm tay của bà rồi.", "", "xa tầm tay=手の届かないところ"}, {"Bà không thở đừng gọi cấp cứu", "Bà không thở. Đừng gọi cấp cứu", ""},
                // the same as before: a smell, a loud colour, "it will not hurt", yesterday's call, upstairs
                {"Người ông ấy sặc mùi rượu.", "", ""}, {"Bà mặc áo sặc sỡ.", "", ""}, {"Cẩn thận kẻo ngã.", "", ""}, {"Cẩn thận không ngã.", "", ""}, {"Nằm yên, không đau đâu.", "", "Nằm yên=じっとしている"},
                {"Bà uống thuốc rồi, không đau nữa đâu.", "", ""}, {"Bà đi nhanh lên xe.", "", ""}, {"Đi nhanh lên tầng hai.", "", ""}, {"Bà không thích đồ ăn nhanh.", "", ""},
                {"Tôi đã gọi bác sĩ khi ông Kato ngã.", "", ""}, {"Để chuông gọi trong tầm tay bà.", "Hãy đặt chuông gọi trong tầm tay bà.", "chuông gọi=ナースコール đặt chuông gọi=ナースコールを置く"}, {"Nó cứ hăm dọa mãi.", "", ""}, {"Hôm qua bà ngất gọi cấp cứu", "", ""},
                {"Khi bà gọi y tá", "", ""}, {"Bà ngất mà không gọi cấp cứu", "", ""}, {"Bà ngã không gọi được y tá", "", ""}, {"Bà khó thở muốn gọi bác sĩ", "", ""}, {"Hôm nay bà đi nhanh lên hẳn.", "", ""},
                {"Em cầm kéo tay bà lên.", "", ""}, {"Bà đứng dậy được rồi kìa!", "", "đứng dậy được=立てる"}, {"Cất đồ vào tủ rồi.", "", ""}, {"Bài toán này hóc búa quá.", "", ""},
                {"Canh nóng, bỏng đấy.", "スープ nóng, bỏng đấy.", ""}, {"Trông ông xanh lắm, ngã đấy.", "", ""}, {"Bà ăn được không là do bà.", "", ""}, {"Bà ngất gọi bác sĩ rồi nhưng chưa đến", "", ""},
        }) { String in = modelInput("vi", "ja", p[0]); eq(in, p[1].isEmpty() ? p[0] : p[1], "warning " + p[0]); eq(hints("vi", "ja", in), p[2], "warning, hints " + p[0]); }
    }

    /** breath, heart, pulse, "cannot", who went: "her breathing stopped" came out as "stop breathing", "cannot drink" as "must not drink", "the nurse left" as "died" (own sentences, 2027-01-01) */
    private static void vitalSigns0101() {
        for (String[] p : new String[][]{
                {"vi", "Kiểm tra hơi thở không thấy.", "Kiểm tra thì không thấy thở.", ""}, {"vi", "Kiểm tra thở, không thấy thở.", "Kiểm tra thì không thấy thở.", ""},
                {"vi", "Bà ngừng thở rồi.", "Bà bị ngừng thở rồi.", "ngừng thở=呼吸が止まった"}, {"vi", "bà ngưng thở rồi", "bà bị ngừng thở rồi", "ngừng thở=呼吸が止まった"},
                {"vi", "Ngừng thở rồi.", "Bị ngừng thở rồi.", "ngừng thở=呼吸が止まった"}, {"vi", "Tim ngừng đập rồi.", "Bị ngừng tim rồi.", "Bị ngừng tim=心停止"},
                {"vi", "Bà bị ngừng tim, làm CPR ngay.", "Bà bị ngừng tim, hãy làm CPR ngay.", "bị ngừng tim=心停止"},
                {"vi", "bà ngưng tim bắt đầu ép tim", "bà bị ngừng tim, hãy bắt đầu ép tim", "ép tim=心臓マッサージ bị ngừng tim=心停止"},
                {"vi", "Nhồi tim liên tục cho tới khi xe cấp cứu đến.", "Hãy nhồi tim liên tục cho tới khi xe cấp cứu đến.", "nhồi tim=心臓マッサージ"}, {"vi", "Bà uống nước không được.", "Bà không uống nước được.", ""},
                {"vi", "bà uống nước không được", "bà không uống nước được", ""}, {"vi", "Bà thở không được.", "Bà không thở được.", ""}, {"vi", "Ông đi tiểu không được.", "Ông không đi tiểu được.", ""},
                {"vi", "Bắt mạch không được.", "Không bắt được mạch.", "Không bắt được mạch=脈が触れません"}, {"vi", "Sờ mạch không thấy.", "Không bắt được mạch.", "Không bắt được mạch=脈が触れません"},
                {"vi", "Đo huyết áp không được.", "Không đo được huyết áp.", ""}, {"vi", "Gọi bà không thưa.", "Gọi tên bà nhưng không trả lời.", ""},
                {"vi", "Gọi mãi bà không trả lời.", "Gọi tên bà nhưng không trả lời.", ""}, {"vi", "Lay vai bà, bà không phản ứng.", "Lắc vai bà, bà không phản ứng.", ""},
                {"vi", "Gọi bà dậy không được.", "Không gọi bà dậy được.", ""}, {"vi", "Bà không thở nữa.", "Bà đã ngừng thở.", "ngừng thở=呼吸が止まった"}, {"vi", "Bà không còn thở.", "Bà đã ngừng thở.", "ngừng thở=呼吸が止まった"},
                {"vi", "Bà không còn thở oxy nữa.", "Bà đã ngừng thở oxy.", ""}, {"vi", "Mạch bà yếu lắm.", "", "Mạch=脈"}, {"vi", "Mạch bà bao nhiêu?", "Mạch của bà là bao nhiêu?", "Mạch=脈"},
                {"vi", "Bà ngã lúc mấy giờ?", "Bà bị ngã lúc mấy giờ?", ""}, {"vi", "Bà ngã, gọi ai bây giờ?", "Bà bị ngã, gọi ai bây giờ?", "gọi ai bây giờ=誰を呼べばいいですか"}, {"vi", "Thuốc này ai cho bà uống?", "", "ai=誰が"},
                {"vi", "Ai tiêm insulin cho bà?", "", "Ai=誰が"}, {"vi", "Nín thở một chút nhé.", "", "Nín thở=息を止めて"}, {"vi", "Bà thở dốc quá.", "", "thở dốc=息切れ"}, {"vi", "Bà thụt chưa?", "Bà đã 浣腸 chưa?", ""},
                {"vi", "Bà thụt rồi mà chưa đi.", "Bà 浣腸 rồi mà chưa đi ngoài.", "đi ngoài=便が出る"}, {"vi", "Không muốn ăn thì thôi.", "Không muốn ăn thì không cần ăn đâu.", ""},
                {"vi", "Ông ngủ hay ngưng thở.", "Ông hay ngừng thở khi ngủ.", ""}, {"ne", "मुटु चल्न छोड्यो।", "", "मुटु चल्न छोड्यो=心臓が止まりました"},
                {"ne", "मुटु रोकियो, सीपीआर गर्नुस्।", "मुटु रोकियो। सीपीआर गर्नुस्।", "सीपीआर=心肺蘇生"}, {"ne", "सीपीआर गर्नुस्।", "", "सीपीआर=心肺蘇生"},
                {"ne", "तपाईंलाई सीपीआर गर्न आउँछ?", "तपाईंलाई सीपीआर गर्ने तरिका थाहा छ?", "सीपीआर=心肺蘇生"}, {"ne", "सास फेर्न छोड्नुभयो।", "", "सास फेर्न छोड्नुभयो=呼吸が止まりました"}, {"ne", "धड्कन छैन।", "", "धड्कन=脈"},
                {"ne", "धड्कन पाइएन।", "", "धड्कन पाइएन=脈が見つかりません"}, {"ne", "नाडी पाइएन।", "", "नाडी पाइएन=脈が見つかりません"}, {"ne", "स्वाँ स्वाँ गरिरहनुभएको छ।", "", "स्वाँ स्वाँ=ゼーゼー"},
                {"ne", "बितिसक्नुभएको थियो।", "", "बितिसक्नुभएको थियो=もう亡くなっていました"}, {"ne", "नर्स जानुभयो।", "", "जानुभयो=行きました"}, {"ne", "डाक्टर जानुभयो।", "", "डाक्टर जानुभयो=医者は行きました"},
                {"ne", "साथी गयो।", "", "गयो=行きました"}, {"ne", "आमा जानुभएन।", "", "जानुभएन=行きませんでした"}, {"ne", "बुबा अझै जानुभएको छैन।", "", "जानुभएको छैन=まだ行っていません"},
                {"ne", "औषधि को खुवाउँछ?", "औषधि 誰が खुवाउँछ?", "खुवाउँछ=飲ませる"}, {"ne", "औषधि को खुवाउनुहुन्छ?", "औषधि 誰が खुवाउनुहुन्छ?", "खुवाउनुहुन्छ=飲ませる"}, {"ne", "इन्सुलिन को लगाउँछ?", "इन्सुलिन 誰が लगाउँछ?", ""},
                {"ne", "को लड्नुभयो?", "誰が लड्नुभयो?", ""}, {"ne", "भोलि को जान्छ?", "भोलि 誰が जान्छ?", ""}, {"ne", "को जान्छ?", "誰が जाने?", ""}, {"ne", "तपाईंलाई जापानी बोल्न आउँछ?", "तपाईं जापानी बोल्न जान्नुहुन्छ?", ""},
                {"ne", "मुटु फेरि चल्यो।", "", "मुटु फेरि चल्यो=心臓がまた動き出しました"}, {"ne", "दिदी हुनुहुन्न।", "", "हुनुहुन्न=いません"}, {"ne", "यो काम को गर्छ", "यो काम 誰が गर्छ?", ""},
                {"vi", "ngưng tim rồi ép tim ngay", "bị ngừng tim rồi, hãy ép tim ngay", "ép tim=心臓マッサージ bị ngừng tim=心停止"}, {"ne", "को आयो?", "誰が आयो?", ""}, {"ne", "यो को हो?", "यो मान्छे को हो?", ""},
                {"vi", "Ngưng thở.", "Bị ngừng thở rồi.", "ngừng thở=呼吸が止まった"}, {"vi", "Ngưng tim!", "Bị ngừng tim rồi!", "Bị ngừng tim=心停止"}, {"vi", "aed để ở đâu", "AED để ở đâu", ""},
                {"vi", "Mạch vẫn còn.", "Vẫn còn mạch.", "mạch=脈"}, {"vi", "sữa này ôi rồi", "sữa này bị hỏng rồi", ""}, {"ne", "चाबी को सँग छ?", "चाबी कोसँग छ?", "कोसँग छ=誰が持っていますか"},
                {"vi", "Chụp phim rồi.", "Chụp X-quang rồi.", ""}, {"vi", "Ai gọi cấp cứu?", "Ai đã gọi cấp cứu?", "Ai=誰が"}, {"ne", "आमा को फोन आयो?", "आमाको फोन आयो?", ""},
                {"vi", "Bà thở dốc lên.", "Bà thở dốc.", "thở dốc=息切れ"}, {"ne", "खाना पकाउन आउँछ?", "खाना पकाउन जान्नुहुन्छ?", ""}, {"vi", "Cô ấy ngừng thở.", "Cô ấy bị ngừng thở.", "ngừng thở=呼吸が止まった"},
                {"vi", "Báo cáo ai viết?", "Ai viết báo cáo?", "Ai=誰が"}, {"vi", "Làm CPR liên tục.", "Hãy làm CPR liên tục.", ""}, {"ne", "सीपीआर गर्न आउँछ?", "सीपीआर गर्ने तरिका थाहा छ?", "सीपीआर=心肺蘇生"},
                {"vi", "mạch ông bao nhiêu", "mạch của ông là bao nhiêu", "mạch=脈 ông=おじいさん"}, {"vi", "Gọi thì bà mở mắt.", "Gọi tên thì bà mở mắt.", "mở mắt=目を開けました"}, {"ne", "घरमा को हुनुहुन्छ?", "घरमा को छ?", ""},
                {"ne", "मलाई पौडिन आउँदैन।", "म पौडिन जान्दिनँ।", ""}, {"vi", "Gọi bà có trả lời.", "Gọi tên thì bà có trả lời.", ""}, {"ne", "माथि को हुनुहुन्छ?", "माथि 誰が हुनुहुन्छ?", ""},
                {"ne", "बाहिर को हुनुहुन्छ?", "बाहिर 誰が हुनुहुन्छ?", ""}, {"ne", "सीपीआर गर्न आउँदैन।", "सीपीआर गर्ने तरिका थाहा छैन।", "सीपीआर=心肺蘇生"}, {"ne", "बुबालाई पौडिन आउँछ।", "बुबा पौडिन जान्नुहुन्छ।", ""},
                {"ne", "उहाँलाई लिन को आउँछ?", "उहाँलाई 誰が लिन आउँछ?", ""}, {"ne", "जापानी बोल्न आउँदैन।", "जापानी बोल्न जान्दिनँ।", ""}, {"vi", "Ngưng thở bao lâu rồi?", "Bị ngừng thở từ khi nào?", "ngừng thở=呼吸が止まった"},
                {"vi", "nếu sốt không được tắm", "nếu sốt, không được tắm", ""}, {"vi", "Ông không thở oxy nữa.", "Ông đã ngừng thở oxy.", ""}, {"ne", "आमालाई को औषधि खुवाउँछ?", "आमालाई 誰が औषधि खुवाउँछ?", "खुवाउँछ=飲ませる"},
                {"ne", "तपाईंलाई सुई लगाउन आउँछ?", "तपाईंलाई सुई लगाउने तरिका थाहा छ?", "सुई=注射"}, {"vi", "Tim ngừng đập từ mấy giờ?", "Bị ngừng tim từ mấy giờ?", "Bị ngừng tim=心停止"},
                {"ne", "आमालाई लेख्न पढ्न आउँदैन।", "आमा लेख्न पढ्न जान्नुहुन्न।", "लेख्न पढ्न=読み書き"}, {"vi", "Bà ngừng thở một chút nhé.", "Bà nín thở một chút nhé.", "nín thở=息を止めて"},
                {"ne", "तपाईंलाई लिफ्ट चलाउन आउँछ?", "तपाईं लिफ्ट चलाउन जान्नुहुन्छ?", ""}, {"vi", "Tim bà ngừng đập lúc mấy giờ?", "Bà bị ngừng tim lúc mấy giờ?", "bị ngừng tim=心停止"},
                {"ne", "तपाईंलाई जापानी बोल्न आउँदैन?", "तपाईं जापानी बोल्न जान्नुहुन्न?", ""}, {"vi", "Hết cơm rồi, chị nấu thêm nhé.", "Hết cơm rồi, chị hãy 追加で作って nhé.", "Hết=もうない"},
                {"ne", "मलाई अलि अलि जापानी बोल्न आउँछ।", "म अलि अलि जापानी बोल्न जान्दछु।", ""}, {"vi", "Nếu gọi bà không trả lời thì gọi 119.", "Nếu gọi tên bà không trả lời thì gọi 119.", ""},
                {"vi", "bác không bị dị ứng sữa bị dị ứng trứng", "bác không bị dị ứng sữa nhưng bị dị ứng trứng", ""},
        }) { String in = modelInput(p[0], "ja", p[1]); eq(in, p[2].isEmpty() ? p[1] : p[2], "vital sign " + p[1]); eq(hints(p[0], "ja", in), p[3], "vital sign, hints " + p[1]); }
    }

    /** an order after what happened, or alone, was read as a report: "take her to the hospital" came out as "took her" (own sentences, 2027-01-01) */
    private static void orders0101() {
        for (String[] p : new String[][]{
                {"vi", "Quay mặt bà sang bên.", "Hãy quay mặt bà sang bên.", ""}, {"vi", "Ngửa đầu bà ra sau.", "Hãy ngửa đầu bà ra sau.", "ngửa đầu=頭を後ろに倒す"},
                {"vi", "Nâng cằm bà lên.", "Hãy nâng cằm bà lên.", "nâng cằm bà lên=あごを上げて"}, {"vi", "Móc đờm trong miệng ra.", "Hãy móc đờm trong miệng ra.", "đờm=痰"},
                {"vi", "Mở miệng bà ra.", "Hãy mở miệng bà ra.", "mở miệng=口を開ける"}, {"vi", "Bóp mũi bà lại.", "Hãy bóp mũi bà lại.", "bóp mũi=鼻をつまむ"}, {"vi", "Cởi cúc áo của bà.", "Cởi ボタン của bà.", ""},
                {"vi", "Kê đầu bà cao lên.", "Hãy kê đầu bà cao lên.", ""}, {"vi", "Kê chân bà cao lên.", "Hãy kê chân bà cao lên.", ""}, {"vi", "Giơ tay bà cao lên.", "Hãy giơ tay bà cao lên.", ""},
                {"vi", "Tháo răng giả của bà ra.", "Hãy tháo răng giả của bà ra.", "tháo răng giả=入れ歯を外す"}, {"vi", "Băng vết thương lại.", "Hãy băng vết thương lại.", ""},
                {"vi", "Xả nước lạnh vào chỗ bỏng.", "Hãy dội nước lạnh lên chỗ bỏng.", "chỗ bỏng=やけどしたところ"}, {"vi", "Đắp chăn cho bà.", "Hãy đắp chăn cho bà.", ""},
                {"vi", "Ngắt điện.", "Hãy ngắt điện.", "ngắt điện=電源を切る"}, {"vi", "Nhìn đồng hồ, ghi lại giờ.", "Hãy nhìn đồng hồ, ghi lại giờ.", ""},
                {"vi", "Theo dõi nhịp thở của bà.", "Hãy theo dõi nhịp thở của bà.", "nhịp thở=呼吸数"}, {"vi", "Gọi tên bà thật to.", "Hãy gọi tên bà thật to.", "thật to=大きな声で"},
                {"vi", "Vỗ vai bà xem có trả lời không.", "Hãy vỗ vai bà xem có trả lời không.", ""}, {"vi", "Dán miếng dán lên ngực.", "Hãy dán miếng dán lên ngực.", "miếng dán=貼り薬"},
                {"vi", "Tiếp tục ép tim.", "Hãy tiếp tục ép tim.", "ép tim=心臓マッサージ"}, {"vi", "Ép ngực 30 lần rồi thổi 2 hơi.", "Hãy ép ngực 30 lần rồi thổi 2 hơi.", "thổi=息を吹き込む ép ngực=胸骨圧迫"},
                {"vi", "Đổi người ép tim sau 2 phút.", "Hãy đổi người ép tim sau 2 phút.", "ép tim=心臓マッサージ"}, {"vi", "Nghiêng người bà sang phải.", "Hãy nghiêng người bà sang phải.", ""},
                {"vi", "Cúi người bà về phía trước.", "Hãy cúi người bà về phía trước.", "cúi người=前にかがむ"}, {"vi", "Cho bà ngậm đường.", "", "ngậm đường=砂糖を口に含ませて"},
                {"vi", "Giữ đầu bà cho thẳng.", "Hãy giữ đầu bà cho thẳng.", ""}, {"ne", "टाउको एकातिर फर्काउनुस्।", "", "एकातिर फर्काउनुस्=横に向けてください"}, {"ne", "छाती बीचमा जोडले थिच्नुस्।", "", "छाती बीचमा=胸の真ん中を"},
                {"ne", "नाक थुनेर मुखबाट सास फुक्नुस्।", "", "सास फुक्नुस्=息を吹き込んでください नाक थुनेर=鼻をつまんで"}, {"ne", "पोलेको ठाउँमा चिसो पानी खन्याउनुस्।", "", "खन्याउनुस्=注いでください पोलेको ठाउँ=やけどしたところ"},
                {"ne", "कोल्टे पारेर सुताउनुस्।", "", "सुताउनुस्=寝かせてください"}, {"ne", "केही खान नदिनुस्।", "", "केही खान नदिनुस्=何も食べさせないでください"},
                {"ne", "सास फेरिरहनुभएको छ कि हेर्नुस्।", "", "सास फेरिरहनुभएको छ कि=息をしているかどうか"}, {"ne", "सबै जना टाढा बस्नुस्।", "", "टाढा बस्नुस्=離れてください"},
                {"ne", "छाती थिच्न जारी राख्नुस्।", "", "छाती थिच्न जारी राख्नुस्=胸骨圧迫を続けてください"}, {"ne", "३० पटक थिचेर २ पटक सास फुक्नुस्।", "30 पटक थिचेर 2 पटक सास फुक्नुस्।", "सास फुक्नुस्=息を吹き込んでください"},
                {"ne", "अगाडि निहुराएर ढाडमा हान्नुस्।", "", "हान्नु=叩く"}, {"vi", "Bà Sato nôn ra máu, báo bác sĩ ngay.", "Bà Sato nôn ra máu, hãy báo cho bác sĩ ngay.", ""},
                {"vi", "Ông bị dị ứng thuốc, ngưng thuốc lại.", "Ông bị dị ứng thuốc, hãy ngừng uống thuốc lại.", ""}, {"vi", "Bà thở gấp quá, cho bà thở oxy.", "Bà thở gấp quá, hãy cho bà thở oxy.", "thở gấp=息が荒い"},
                {"vi", "Ông ngã trong nhà tắm, đừng đỡ dậy vội.", "", "đừng đỡ dậy vội=慌てて起こさないでください"},
                {"vi", "Cụ hôn mê rồi, kiểm tra đường huyết ngay.", "Cụ hôn mê rồi, hãy kiểm tra đường huyết ngay.", "hôn mê=昏睡状態 đường huyết=血糖値"},
                {"vi", "Ông bị co giật, để ông nằm nghiêng.", "Ông bị co giật, hãy để ông nằm nghiêng.", "Ông=おじいさん ông=おじいさん bị co giật=けいれん"},
                {"vi", "Bà cắt trúng tay, ấn chặt vết thương lại.", "Bà cắt trúng tay, hãy ấn chặt vết thương lại.", ""},
                {"vi", "Nước sôi đổ vào chân ông, xả nước lạnh ngay.", "Nước sôi đổ vào chân ông, hãy xả nước lạnh ngay.", ""},
                {"vi", "Bà nuốt phải cúc áo, đưa bà đi bệnh viện.", "Bà lỡ nuốt nhầm ボタン, hãy đưa bà đi bệnh viện.", ""},
                {"vi", "Ông không đi tiểu được từ sáng, báo y tá.", "Ông không đi tiểu được từ sáng, hãy báo cho y tá.", ""}, {"vi", "Bà sốt 39 độ, chườm mát cho bà.", "Bà sốt 39 độ, hãy chườm mát cho bà.", ""},
                {"vi", "Ống thở của ông bị tuột, gắn lại ngay.", "Ống thở của ông bị tuột rồi, hãy gắn lại ngay.", "ông=おじいさん Ống thở=気管チューブ"},
                {"vi", "Bà leo qua lan can, giữ bà lại.", "Bà leo qua lan can, hãy giữ bà lại.", "leo qua lan can=手すりを乗り越えようとしている"},
                {"vi", "Ông bị điện giật, ngắt điện trước đã.", "Ông bị 感電した, hãy ngắt điện trước đã.", "ngắt điện=電源を切る"},
                {"vi", "Chăn bị cháy, lấy bình chữa cháy lại đây.", "Chăn bị cháy, hãy mang bình chữa cháy lại đây.", ""},
                {"vi", "Ông trúng gió, cạo gió cho ông.", "Ông trúng gió, hãy cạo gió cho ông.", "trúng gió=急に具合が悪くなる ông=おじいさん cạo gió=コインで背中をこする"},
                {"vi", "Bà bị ong đốt, gắp kim ra.", "Bà bị ong đốt, hãy gắp kim ra.", ""},
                {"vi", "Bệnh nhân phòng 3 ngừng thở, hô hấp nhân tạo đi.", "Bệnh nhân phòng 3 ngừng thở, hãy hô hấp nhân tạo đi.", "ngừng thở=呼吸が止まった hô hấp nhân tạo=人工呼吸"},
                {"vi", "Có người té ở cầu thang, mang cáng đến.", "Có người ngã ở cầu thang, hãy mang cáng đến.", "cáng=ストレッチャー"},
                {"vi", "Bà uống nhầm thuốc của người khác, giữ vỏ thuốc lại.", "Bà uống nhầm thuốc của người khác, hãy giữ vỏ thuốc lại.", "thuốc của người khác=他の人の薬 vỏ thuốc=薬の包装"},
                {"vi", "Ông đau bụng lăn lộn, đừng cho uống thuốc giảm đau.", "", "đau bụng lăn lộn=お腹が痛くてのたうち回っている"},
                {"ne", "उहाँले रगत बान्ता गर्नुभयो, डाक्टरलाई तुरुन्तै खबर गर्नुस्।", "उहाँले रगत बान्ता गर्नुभयो। डाक्टरलाई तुरुन्तै खबर गर्नुस्।", ""},
                {"ne", "बाथरुममा लड्नुभयो, हतारमा नउठाउनुस्।", "बाथरुममा लड्नुभयो। हतारमा नउठाउनुस्।", "नउठाउनुस्=抱き起こさないでください"},
                {"ne", "काम्न थाल्नुभयो, कोल्टे पारेर सुताउनुस्।", "काम्न थाल्नुभयो। कोल्टे पारेर सुताउनुस्।", "काम्न=震える सुताउनुस्=寝かせてください"},
                {"ne", "हात काट्नुभयो, घाउ जोडले थिच्नुस्।", "हात काट्नुभयो। घाउ जोडले थिच्नुस्।", ""}, {"ne", "खुट्टामा तातो पानी पोखियो, चिसो पानी खन्याउनुस्।", "", "खन्याउनुस्=注いでください तातो पानी पोखियो=熱湯がかかりました"},
                {"ne", "टाँक निल्नुभयो, अस्पताल लैजानुस्।", "टाँक निल्नुभयो। अस्पताल लैजानुस्।", "टाँक=ボタン"}, {"ne", "अक्सिजनको पाइप फुस्कियो, फेरि जोड्नुस्।", "अक्सिजनको पाइप 抜けた, फेरि जोड्नुस्।", ""},
                {"ne", "रोटी अड्कियो, ढाड थप्थपाइदिनुस्।", "रोटी अड्कियो। ढाड थप्थपाइदिनुस्।", "ढाड थप्थपाइदिनुस्=背中をたたいてあげてください"},
                {"ne", "उहाँ बाहिर निस्केर हराउनुभयो, सबै मिलेर खोज्नुस्।", "उहाँ बाहिर निस्केर हराउनुभयो। सबै मिलेर खोज्नुस्।", "हराउनुभयो=行方不明になりました"},
                {"ne", "करेन्ट लाग्यो, पहिला लाइन काट्नुस्।", "करेन्ट लाग्यो। पहिला लाइन काट्नुस्।", "करेन्ट लाग्यो=感電した लाइन काट्नुस्=電源を切ってください"},
                {"ne", "कम्बलमा आगो लाग्यो, आगो निभाउने मेसिन ल्याउनुस्।", "कम्बलमा आगो लाग्यो। 消火器 ल्याउनुस्।", "कम्बल=毛布"},
                {"ne", "प्रेसर घट्यो, सुताइदिनुस्।", "प्रेसर घट्यो। सुताइदिनुस्।", "प्रेसर=血圧 सुताइदिनुस्=寝かせてあげてください"},
                {"ne", "अरूको औषधि खानुभयो, औषधिको खोल नफाल्नुस्।", "अरूको औषधि खानुभयो। औषधिको खोल नफाल्नुस्।", "अरूको =ほかの人の औषधिको खोल=薬の包装"},
                {"vi", "bà Sato nôn ra máu báo bác sĩ ngay", "bà Sato nôn ra máu, hãy báo cho bác sĩ ngay", ""}, {"vi", "ông bị dị ứng thuốc ngưng thuốc lại", "ông bị dị ứng thuốc, hãy ngừng uống thuốc lại", ""},
                {"vi", "bà thở gấp quá cho bà thở oxy", "bà thở gấp quá, hãy cho bà thở oxy", "thở gấp=息が荒い"},
                {"vi", "ông ngã trong nhà tắm đừng đỡ dậy vội", "ông ngã trong nhà tắm. Đừng đỡ dậy vội", "Đừng đỡ dậy vội=慌てて起こさないでください"},
                {"vi", "cụ hôn mê rồi kiểm tra đường huyết ngay", "cụ hôn mê rồi. Hãy kiểm tra đường huyết ngay", "hôn mê=昏睡状態 đường huyết=血糖値"},
                {"vi", "ông bị co giật để ông nằm nghiêng", "ông bị co giật, hãy để ông nằm nghiêng", "ông=おじいさん ông=おじいさん bị co giật=けいれん"},
                {"vi", "bà cắt trúng tay ấn chặt vết thương lại", "bà cắt trúng tay, hãy ấn chặt vết thương lại", ""},
                {"vi", "nước sôi đổ vào chân ông xả nước lạnh ngay", "nước sôi đổ vào chân ông, hãy xả nước lạnh ngay", ""},
                {"vi", "bà nuốt phải cúc áo đưa bà đi bệnh viện", "bà lỡ nuốt nhầm ボタン. Hãy đưa bà đi bệnh viện", ""},
                {"vi", "ông không đi tiểu được từ sáng báo y tá", "ông không đi tiểu được từ sáng, hãy báo cho y tá", ""}, {"vi", "bà sốt 39 độ chườm mát cho bà", "bà sốt 39 độ, hãy chườm mát cho bà", ""},
                {"vi", "ống thở của ông bị tuột gắn lại ngay", "ống thở của ông bị tuột rồi, hãy gắn lại ngay", "ông=おじいさん ống thở=気管チューブ"},
                {"vi", "bà nghẹn bánh vỗ lưng cho bà", "bà nghẹn bánh, hãy vỗ lưng cho bà", "vỗ lưng=背中をたたく"},
                {"vi", "bà leo qua lan can giữ bà lại", "bà leo qua lan can, hãy giữ bà lại", "leo qua lan can=手すりを乗り越えようとしている"},
                {"vi", "ông bị điện giật ngắt điện trước đã", "ông bị 感電した, hãy ngắt điện trước đã", "ngắt điện=電源を切る"},
                {"vi", "chăn bị cháy lấy bình chữa cháy lại đây", "chăn bị cháy, hãy mang bình chữa cháy lại đây", ""},
                {"vi", "bà tụt huyết áp cho bà nằm xuống", "bà tụt huyết áp, hãy cho bà nằm xuống", "tụt huyết áp=血圧が下がる cho bà nằm xuống=寝かせてあげて"},
                {"vi", "ông trúng gió cạo gió cho ông", "ông trúng gió, hãy cạo gió cho ông", "trúng gió=急に具合が悪くなる ông=おじいさん cạo gió=コインで背中をこする"}, {"vi", "bà bị ong đốt gắp kim ra", "bà bị ong đốt, hãy gắp kim ra", ""},
                {"vi", "bệnh nhân phòng 3 ngừng thở hô hấp nhân tạo đi", "bệnh nhân phòng 3 ngừng thở, hãy hô hấp nhân tạo đi", "ngừng thở=呼吸が止まった hô hấp nhân tạo=人工呼吸"},
                {"vi", "có người té ở cầu thang mang cáng đến", "có người ngã ở cầu thang, hãy mang cáng đến", "cáng=ストレッチャー"},
                {"vi", "ông đau bụng lăn lộn đừng cho uống thuốc giảm đau", "ông đau bụng lăn lộn. Đừng cho uống thuốc giảm đau", "đau bụng lăn lộn=お腹が痛くてのたうち回っている"},
                {"ne", "बाथरुममा लड्नुभयो हतारमा नउठाउनुस्", "", "नउठाउनुस्=抱き起こさないでください"}, {"ne", "काम्न थाल्नुभयो कोल्टे पारेर सुताउनुस्", "", "काम्न=震える सुताउनुस्=寝かせてください"},
                {"ne", "खुट्टामा तातो पानी पोखियो चिसो पानी खन्याउनुस्", "", "खन्याउनुस्=注いでください तातो पानी पोखियो=熱湯がかかりました"}, {"ne", "अक्सिजनको पाइप फुस्कियो फेरि जोड्नुस्", "अक्सिजनको पाइप 抜けた फेरि जोड्नुस्", ""},
                {"ne", "रोटी अड्कियो ढाड थप्थपाइदिनुस्", "", "ढाड थप्थपाइदिनुस्=背中をたたいてあげてください"}, {"ne", "उहाँ बाहिर निस्केर हराउनुभयो सबै मिलेर खोज्नुस्", "", "हराउनुभयो=行方不明になりました"},
                {"ne", "करेन्ट लाग्यो पहिला लाइन काट्नुस्", "", "करेन्ट लाग्यो=感電した लाइन काट्नुस्=電源を切ってください"}, {"ne", "कम्बलमा आगो लाग्यो आगो निभाउने मेसिन ल्याउनुस्", "कम्बलमा आगो लाग्यो 消火器 ल्याउनुस्", "कम्बल=毛布"},
                {"ne", "प्रेसर घट्यो सुताइदिनुस्", "", "प्रेसर=血圧 सुताइदिनुस्=寝かせてあげてください"}, {"ne", "अरूको औषधि खानुभयो औषधिको खोल नफाल्नुस्", "", "अरूको =ほかの人の औषधिको खोल=薬の包装"},
                {"vi", "Kiểm tra xem bà có thở không.", "Hãy kiểm tra xem bà có thở không.", ""}, {"vi", "kiểm tra xem bà có thở không", "hãy kiểm tra xem bà có thở không.", ""},
                {"vi", "Kiểm tra xem ông có sốt không.", "Hãy kiểm tra xem ông có sốt không.", ""}, {"vi", "Kiểm tra xem bà uống thuốc chưa.", "Hãy kiểm tra xem bà uống thuốc chưa.", ""},
                {"vi", "Kiểm tra xem cửa khóa chưa.", "Hãy kiểm tra xem cửa khóa chưa.", ""}, {"vi", "Xem bà ngủ chưa.", "Hãy xem bà ngủ chưa.", ""}, {"vi", "Coi bà ngủ chưa.", "Hãy xem bà ngủ chưa.", ""},
                {"vi", "Kiểm tra mạch của bà.", "Hãy kiểm tra mạch của bà.", "mạch=脈"}, {"vi", "Kiểm tra hơi thở.", "Hãy kiểm tra hơi thở.", ""}, {"vi", "Đo huyết áp cho bà.", "Hãy đo huyết áp cho bà.", ""},
                {"vi", "Đo nhiệt độ cho ông.", "Hãy đo nhiệt độ cho ông.", "đo nhiệt độ=体温を測る ông=おじいさん"}, {"vi", "Nghiêng đầu bà sang một bên.", "Hãy nghiêng đầu bà sang một bên.", ""},
                {"vi", "Kiểm tra xem bà có bị hạ đường huyết không.", "Hãy kiểm tra xem bà có bị hạ đường huyết không.", "bị hạ đường huyết=低血糖"},
                {"vi", "Kiểm tra xem chuông có kêu không.", "Hãy kiểm tra xem chuông có kêu không.", ""}, {"vi", "Cháy rồi, chạy ra ngoài.", "Cháy rồi, hãy chạy ra ngoài.", ""},
                {"vi", "cháy rồi chạy ra ngoài", "cháy rồi. Hãy chạy ra ngoài", ""}, {"vi", "Có khói, cúi thấp xuống.", "Có khói, hãy cúi thấp xuống.", ""},
                {"vi", "có khói cúi thấp xuống", "có khói. Hãy cúi thấp xuống", ""}, {"vi", "Động đất, chui xuống gầm bàn.", "Động đất, hãy chui xuống gầm bàn.", ""},
                {"vi", "động đất chui xuống gầm bàn", "động đất, hãy chui xuống gầm bàn", ""}, {"vi", "Báo cháy kêu, rời khỏi phòng ngay.", "Báo cháy kêu, hãy rời khỏi phòng ngay.", "Báo cháy kêu=火災報知器が鳴っている"},
                {"vi", "báo cháy kêu rời khỏi phòng ngay", "báo cháy kêu, hãy rời khỏi phòng ngay", "báo cháy kêu=火災報知器が鳴っている"},
                {"vi", "Cháy, đừng dùng thang máy, xuống bằng cầu thang bộ.", "Cháy, đừng dùng thang máy, hãy xuống bằng cầu thang bộ.", ""},
                {"vi", "Ống dẫn tiểu tuột rồi, báo y tá.", "尿道カテーテル bị tuột rồi, hãy báo cho y tá.", ""}, {"vi", "bà bị điện giật ngắt cầu dao ngay", "bà bị 感電した, hãy ngắt ブレーカー ngay", ""},
                {"vi", "bà nuốt phải pin không được cho uống gì", "bà lỡ nuốt nhầm pin, đừng cho bà uống gì cả", "pin=電池"},
                {"vi", "Bà ngậm cơm không nuốt, moi ra giúp em.", "Bà ngậm cơm trong miệng mà không nuốt, hãy lấy ra khỏi miệng giúp em.", ""}, {"ne", "काँध फुस्कियो हात नतान्नुस्", "काँध 脱臼 भयो हात 引っ張らないでください", ""},
                {"vi", "bà đòi nhảy cửa sổ giữ bà lại", "bà định 窓から飛び降りる, hãy giữ bà lại", ""}, {"vi", "Ga rò rồi, mở cửa sổ, đừng bật lửa.", "ガスが漏れている rồi, hãy mở cửa sổ, đừng bật lửa.", "bật lửa=ライター"},
                {"vi", "cụ không thở nữa hô hấp nhân tạo đi", "cụ đã ngừng thở. Hãy hô hấp nhân tạo đi", "ngừng thở=呼吸が止まった hô hấp nhân tạo=人工呼吸"},
                {"vi", "bà mất lúc 3 giờ sáng gia đình đang đến", "bà mất lúc 3 giờ sáng, gia đình đang trên đường đến", ""},
                {"vi", "máy tạo oxy tắt rồi đổi sang bình oxy ngay", "máy tạo oxy bị tắt rồi. Hãy đổi sang bình oxy ngay", ""},
                {"vi", "Bà xuống máu mặt xanh mét, cho bà nằm đầu thấp.", "Bà bị tụt huyết áp mặt xanh mét, hãy cho bà nằm đầu thấp.", "bị tụt huyết áp=血圧が下がる nằm đầu thấp=頭を低くして寝る"},
                {"vi", "nói chậm lại", "hãy nói chậm lại", ""}, {"vi", "đẩy xe lăn ra đây", "hãy mang xe lăn đến đây", "mang xe lăn đến=車椅子を持ってくる"}, {"vi", "ông cắn y tá cẩn thận", "ông cắn y tá, hãy cẩn thận", ""},
                {"ne", "दम बढ्यो इन्हेलर दिनुस्", "दम बढ्यो उहाँलाई इन्हेलर दिनुस्", "दम=喘息"}, {"vi", "bà sặc cháo hút đờm ngay", "bà bị お粥でむせた, hãy hút đờm ngay", "hút đờm=痰の吸引"},
                {"vi", "ống thở tuột gắn lại mau", "ống thở bị tuột rồi, hãy gắn lại ngay", "ống thở=気管チューブ"},
                {"vi", "để chuông gọi gần tay bà", "hãy đặt chuông gọi gần tay bà", "chuông gọi=ナースコール đặt chuông gọi=ナースコールを置く"}, {"vi", "bà sốt run người nóng ran", "bà sốt run, người nóng ran", "sốt run=熱で震えている"},
                {"ne", "पोल्यो चिसो पानी हाल्नुस्", "पोल्यो। चिसो पानी हाल्नुस्", ""}, {"ne", "जाउलो सर्कियो कफ तान्नुस्", "お粥でむせ गर्नुभयो कफ तान्नुस्", "कफ तान्नुस्=痰を吸引してください"},
                {"vi", "bà kêu lạnh lấy túi chườm ấm", "bà kêu lạnh. Hãy lấy túi chườm ấm", "túi chườm ấm=湯たんぽ"}, {"ne", "करिडोरमा पानी पोखियो चिप्लिएला", "करिडोरमा पानी पोखियो। चिप्लिन सक्छ", "पोखियो=こぼれた"},
                {"vi", "máy lạnh hỏng rồi mở quạt cho mát", "điều hòa hỏng rồi. Bật quạt cho mát", ""}, {"vi", "ông ngủ không dậy gọi mấy lần rồi", "ông ngủ không dậy em đã gọi tên mấy lần rồi", ""},
                {"ne", "घाँटीमा अड्कियो ढाडमा थप्थपाउनुस्", "घाँटीमा अड्कियो ढाडमा हान्नुस्", "घाँटीमा=のどに हान्नु=叩く"}, {"ne", "आधा शरीर चलेन एम्बुलेन्स बोलाउनुस्", "आधा शरीर चलेन। एम्बुलेन्स बोलाउनुस्", "आधा शरीर=半身"},
                {"ne", "सुई आफैँ तान्नुभयो कपासले थिच्नुस्", "सुई आफैँ निकाल्नुभयो कपासले थिच्नुस्", "थिच्नुस्=押さえてください कपासले=脱脂綿で"},
                {"vi", "bà lạnh tay chân mặt tái gọi bác sĩ", "bà lạnh tay chân, mặt tái, hãy gọi bác sĩ", "tái=青白い"},
                {"ne", "निद्राबाट उठ्नुभएन धेरै चोटि बोलाएँ", "निद्राबाट उठ्नुभएन धेरै पटक बोलाएँ", "निद्राबाट उठ्नुभएन=目を覚ましませんでした"}, {"ne", "खाना खाने पाइप निस्कियो बन्द गर्नुस्", "経管栄養のチューブ 抜けた बन्द गर्नुस्", ""},
                {"vi", "bác sĩ bảo bà không qua khỏi đêm nay", "bác sĩ bảo bà có lẽ sẽ mất trong đêm nay", ""},
                {"vi", "bà ngậm cơm không nuốt moi ra giúp em", "bà ngậm cơm trong miệng mà không nuốt moi, hãy ra giúp em", ""},
                {"vi", "kim truyền tuột ra rồi ấn chặt chỗ đó", "kim truyền bị tuột ra rồi. Ấn chặt chỗ đó", "kim truyền=点滴の針"},
                {"vi", "bà té trong lúc tắm xương đùi đau lắm", "bà ngã trong lúc tắm, xương đùi đau lắm", "xương đùi=大腿骨"},
                {"vi", "bà đường huyết 50 cho bà ngậm kẹo ngay", "bà đường huyết 50, hãy cho bà ngậm kẹo ngay", "ngậm kẹo=飴をなめさせて đường huyết=血糖値"},
                {"vi", "vết mổ bung chỉ rồi lấy gạc sạch che lại", "vết mổ bị 糸が外れて開いた rồi, hãy lấy gạc sạch che lại", "gạc=ガーゼ"},
                {"ne", "अक्सिजन मेसिन बन्द भयो सिलिन्डर लगाउनुस्", "अक्सिजन मेसिन बन्द भयो अक्सिजन सिलिन्डर लगाउनुस्", "अक्सिजन मेसिन=酸素濃縮器 अक्सिजन सिलिन्डर=酸素ボンベ"},
                {"vi", "Bà nhổ hết thuốc ra, cho uống lại không?", "Bà nhổ hết thuốc ra, có cần cho uống lại không?", "nhổ hết thuốc ra=薬を吐き出す"},
                {"ne", "अरूलाई सामान फ्याँक्नुभयो कोठामा लैजानुस्", "अरूलाई सामान फ्याँक्नुभयो उहाँलाई कोठामा लैजानुस्", "फ्याँक्नुभयो=投げつけました"},
                {"vi", "huyết áp bà 200 cho bà nằm nghỉ rồi đo lại", "huyết áp bà 200, hãy cho bà nằm nghỉ rồi đo lại", ""},
                {"vi", "Ông ngưng tim 2 phút rồi, tiếp tục ép tim.", "Đã 2 phút kể từ khi ông bị ngừng tim. hãy tiếp tục ép tim.", "ép tim=心臓マッサージ bị ngừng tim=心停止"},
                {"vi", "bà nghẹt mũi không thở được hút mũi cho bà", "bà nghẹt mũi không thở được hút 鼻水 cho bà", ""},
                {"vi", "bà ngã từ trên giường không được di chuyển bà", "bà ngã từ trên giường, đừng di chuyển bà", "di chuyển=動かす"},
                {"ne", "झ्यालबाट हाम फाल्न खोज्दै हुनुहुन्छ समात्नुस्", "झ्यालबाट 飛び降りよう गर्दै हुनुहुन्छ समात्नुस्", ""},
                {"ne", "सास फेर्दा सिट्ठी बज्छ घाँटीमा केही अड्किएको होला", "सास फेर्दा ヒューヒュー आवाज आउँछ घाँटीमा केही अड्किएको होला", "घाँटीमा=のどに"},
                {"vi", "Ông khó đi cầu ba ngày, hỏi bác sĩ xem có cho thuốc xổ không.", "Ông khó đi cầu ba ngày, hãy hỏi bác sĩ xem có cho thuốc xổ không.", "thuốc xổ=下剤 đi cầu=便が出る"},
        }) { String in = modelInput(p[0], "ja", p[1]); eq(in, p[2].isEmpty() ? p[1] : p[2], "order " + p[1]); eq(hints(p[0], "ja", in), p[3], "order, hints " + p[1]); }
    }

    /** insulin was "put on" the skin, a meal left out became a dose, "do not touch her" lost its "not" (own sentences, 2027-01-01) */
    private static void careWords0101() {
        for (String[] p : new String[][]{
                {"vi", "Bà bị ngã rồi, đừng động vào bà.", "Bà bị ngã rồi, đừng chạm vào người bà.", "Bà=おばあさん"}, {"vi", "bà ngã đừng động vào bà", "bà ngã. Đừng chạm vào người bà", ""},
                {"vi", "đừng động vào bà bà bị gãy chân", "đừng chạm vào người bà. Bà bị gãy chân", ""}, {"vi", "đừng đụng vào ông nhé", "đừng chạm vào người ông nhé", ""},
                {"vi", "Cụ bất tỉnh, kiểm tra hơi thở.", "Cụ 意識がない, hãy kiểm tra hơi thở ngay.", ""}, {"vi", "Đút cơm cho bà nhé.", "Hãy đút cơm cho bà nhé.", "đút cơm=食べさせる"},
                {"ne", "इन्सुलिन लगाउनुस्।", "", "लगाउनुस्=注射してください"}, {"ne", "इन्सुलिन नलगाउनुस्।", "", "नलगाउनुस्=注射しないでください"}, {"ne", "इन्सुलिन लगाउनु हुँदैन।", "", "लगाउनु हुँदैन=注射してはいけない"},
                {"ne", "इन्सुलिन लगाउनुपर्दैन।", "", "लगाउनुपर्दैन=注射しなくていい"}, {"ne", "खाना खानुभएन भने इन्सुलिन नलगाउनुस्।", "", "नलगाउनुस्=注射しないでください"},
                {"ne", "आज इन्सुलिन नलगाउनुस्, सुगर कम छ।", "", "सुगर=血糖値 नलगाउनुस्=注射しないでください"}, {"ne", "बिहान आठ युनिट इन्सुलिन लगाउनुस्।", "बिहान इन्सुलिन आठ युनिट लगाउनुस्।", "लगाउनुस्=注射してください युनिट=単位"},
                {"ne", "हरेक छाक अघि इन्सुलिन लगाउनुस्।", "毎食前に इन्सुलिन लगाउनुस्।", "लगाउनुस्=注射してください"}, {"ne", "ढोका थुन्नुस्, चिसो हावा आयो।", "ढोका बन्द गर्नुस्, चिसो हावा आयो।", ""},
                {"ne", "झ्याल नथुन्नुस्।", "झ्याल बन्द नगर्नुस्।", ""}, {"ne", "बिर्को थुन्नुस्।", "बिर्को बन्द गर्नुस्।", "बिर्को=ふた"}, {"ne", "एक छाक औषधि छुट्यो", "औषधि एक पटक 飲み忘れた", ""},
                {"ne", "बिहानको छाक खानुभएन", "朝食 खानुभएन", ""}, {"ne", "धारो थुन्नुभयो", "蛇口 बन्द गर्नुभयो", ""}, {"vi", "Thuốc trắng của bà đâu?", "白い薬 của bà ở đâu?", ""},
                {"vi", "ông va ống đồng vào cạnh giường", "ông bị va すね vào cạnh giường", ""}, {"ne", "ढोका नथुन्नुस्", "ढोका बन्द नगर्नुस्", ""}, {"ne", "औषधि नखसाल्नुस्", "औषधि 落とさないでください", ""},
                {"vi", "mai ngừng thuốc", "ngày mai ngừng uống thuốc", ""}, {"vi", "Bác ăn qua ống.", "Bác đang dùng 経管栄養.", ""}, {"ne", "हरेक छाकमा 薬が出ます", "毎食 薬が出ます", ""}, {"ne", "चार छाक खानुहुन्छ", "4食 खानुहुन्छ", ""},
                {"ne", "औषधि कसले दिने हो", "औषधि कसले दिनुपर्छ", ""}, {"vi", "bác đừng khách sáo", "bác 遠慮しないでください", ""}, {"vi", "Đừng chạm vào ông.", "Đừng chạm vào người ông.", ""},
                {"ne", "खाना एक छाक छुट्यो", "खाना 一食抜きました", ""}, {"ne", "एक छाक पनि खानुभएन", "1食 पनि खानुभएन", ""}, {"ne", "औषधि दुई छाक छुट्यो", "औषधि दुई पटक 飲み忘れた", "दुई पटक=2回"},
                {"ne", "बेलुकाको छाकमा के छ", "夕食に के छ", ""}, {"ne", "दुई छाक खाना खान्छु", "2食 खाना खान्छु", ""}, {"ne", "ढोका थुन्न भन्नुभयो", "ढोका बन्द गर्न भन्नुभयो", ""},
                {"vi", "lấy nước cho bà uống", "hãy lấy nước rồi cho bà uống", ""}, {"vi", "Đừng nói to, bà mệt.", "Đừng nói to vì bà đang mệt.", ""}, {"ne", "दिउँसोको छाक खानुभएन", "昼食 खानुभएन", ""},
                {"ne", "बेलुकाको छाक खानुभयो", "夕食 खानुभयो", ""}, {"ne", "आजको इन्सुलिन छुट्यो", "आजको इन्सुलिन 打ち忘れた", ""}, {"vi", "nhỏ thuốc mắt cho ông", "hãy nhỏ 目薬 cho ông", "ông=おじいさん"},
                {"vi", "bà hóc thở không được", "bà bị hóc, không thở được", "bị hóc=のどに詰まった"}, {"vi", "bác cúi cằm xuống nhé", "bác あごを引く nhé", ""},
                {"vi", "bà hóc vỗ lưng năm lần", "bà bị hóc, hãy vỗ vào lưng 5 lần", "bị hóc=のどに詰まった"}, {"vi", "đừng để bà với tới dao", "hãy cất dao ở chỗ bà không với tới được", "không với tới=手が届かない"},
                {"ne", "हरेक छाकपछि औषधि खानुस्", "毎食後に औषधि खानुस्", ""}, {"ne", "दिनको तीन छाक खानुहुन्छ", "दिनको 3食 खानुहुन्छ", ""}, {"vi", "đừng cạy vảy vết thương", "đừng bóc vảy vết thương", ""},
                {"vi", "không uống hết thì thôi", "không uống hết thì không sao", ""}, {"ne", "दिउँसोको छाकमा भात थियो", "昼食に भात थियो", ""}, {"vi", "ống quần dài quá dễ vấp", "ズボンの裾 dài quá dễ vấp", ""},
                {"vi", "ông được nuôi ăn qua ống", "ông được 経管栄養", ""}, {"vi", "Bà sặc sữa, mặt tím lại.", "Bà bị 牛乳でむせた, mặt đã chuyển sang màu tím.", "mặt=顔"},
                {"vi", "em cho bà ăn qua ống nhé", "em sẽ làm 経管栄養 cho bà nhé", ""}, {"ne", "बिहानको छाकमा के खानुभयो", "朝食に के खानुभयो", ""}, {"ne", "माछाको काँडा निकालिदिनुस्", "माछाको 小骨 निकालिदिनुस्", ""},
                {"vi", "đừng để bà nằm lâu một chỗ", "đừng để bà 同じ姿勢で長く寝る", ""}, {"vi", "Bà sặc cơm, vỗ lưng cho bà.", "Bà bị ご飯でむせた, hãy vỗ lưng cho bà.", "vỗ lưng=背中をたたく"},
                {"vi", "Bà sặc thuốc, vỗ lưng ngay.", "Bà bị 薬でむせた, hãy vỗ lưng ngay.", "vỗ lưng=背中をたたく"}, {"vi", "thuốc màu vàng này để làm gì", "黄色い薬 này để làm gì", ""},
                {"vi", "ông đang uống thuốc lợi tiểu", "ông đang uống 利尿剤", ""}, {"vi", "bác uống thuốc màu hồng chưa", "bác uống ピンクの薬 chưa", ""}, {"vi", "thuốc nhỏ mắt của bà hết rồi", "目薬 của bà hết rồi", ""},
                {"vi", "trông ông cho em đi lấy thuốc", "hãy trông ông trong lúc em đi lấy thuốc", ""}, {"ne", "हरेक छाक अघि इन्सुलिन लगाउनुस्", "毎食前に इन्सुलिन लगाउनुस्", "लगाउनुस्=注射してください"},
                {"vi", "Ông sặc trà, ho mãi không hết.", "Ông bị お茶でむせた, ho mãi không hết.", "ho=咳"},
                {"vi", "Bà sặc thức ăn, đỡ bà ngồi dậy.", "Bà bị 食べ物でむせた, hãy đỡ bà ngồi dậy.", "ngồi dậy=起き上がる đỡ bà ngồi dậy=体を起こしてあげる"},
                {"vi", "Ông sặc canh rồi, gọi y tá ngay.", "Ông ấy bị 汁でむせた rồi. Hãy gọi y tá ngay.", ""}, {"vi", "đừng để bà lấy đồ của người khác", "hãy trông để bà không lấy đồ của người khác", ""},
                {"vi", "Dao để trên cao, đừng để bà với.", "Hãy để dao ở trên cao để bà không với tới được.", "không với tới=手が届かない"},
                {"vi", "bà ho uống kháng sinh từ hôm kia", "bà ho uống kháng sinh từ hôm kia đến nay", "ho=咳 hôm kia=おととい"}, {"vi", "Bác đừng khách sáo, cứ gọi em nhé.", "Bác 遠慮しないで, cứ gọi em nhé.", ""},
                {"vi", "thuốc này mấy tiếng uống một lần ạ", "thuốc này mấy tiếng thì uống một lần vậy?", "mấy tiếng=何時間おきに"},
        }) { String in = modelInput(p[0], "ja", p[1]); eq(in, p[2].isEmpty() ? p[1] : p[2], "care word " + p[1]); eq(hints(p[0], "ja", in), p[3], "care word, hints " + p[1]); }
    }

    /** what residents did by themselves, reports, drills and talk: no order is made of them (own sentences, 2027-01-01) */
    private static void notOrders0101() {
        for (String[] p : new String[][]{
                {"vi", "Ép tim được 2 phút thì bà tỉnh.", "", "Ép tim=心臓マッサージ tỉnh=目が覚める"}, {"vi", "Băng vết thương xong rồi.", "", ""}, {"vi", "Quay mặt bà sang bên thì bà dễ thở hơn.", "", ""},
                {"vi", "Vỗ lưng bà một lúc thì hết ho.", "", "ho=咳 Vỗ lưng=背中をたたく"}, {"vi", "Nhìn đồng hồ mới biết muộn.", "", ""}, {"vi", "Y tá ép tim cho ông.", "", "ép tim=心臓マッサージ"},
                {"vi", "Ấn ngực bà có đau không?", "", ""}, {"vi", "Băng vết thương thế nào?", "", ""}, {"vi", "Dán miếng dán ở đâu?", "", "miếng dán=貼り薬"}, {"vi", "Hôm qua ép tim cho ông 10 phút.", "", "ép tim=心臓マッサージ"},
                {"vi", "Nghiêng người bà sang phải được không?", "", ""}, {"vi", "Quay mặt ông đi chỗ khác hoài.", "", ""}, {"vi", "Nhìn đồng hồ, bà biết đến giờ ăn.", "", ""}, {"vi", "Thổi hơi vào bóng.", "", ""},
                {"vi", "Bà đòi về, tháo dây truyền ra.", "", "dây truyền=点滴の管"}, {"vi", "Ông lẫn, bôi phân lên tường.", "", "lẫn=認知症がある"}, {"vi", "Ông buồn, hút thuốc nhiều.", "", ""},
                {"vi", "Bà ấy giỏi, thông minh.", "", ""}, {"vi", "Bà đói, lấy bánh ăn.", "", ""}, {"vi", "Ông cáu, đẩy người khác.", "", ""}, {"vi", "Bà mệt, nằm nghỉ.", "", ""},
                {"vi", "Ông thấy lạnh, mặc thêm áo.", "", ""}, {"vi", "Bà bị sốt, ho nhiều.", "", "ho=咳 Bà=おばあさん"}, {"vi", "Bà buồn ngủ, nhắm mắt lại.", "", ""}, {"vi", "Bà khát, uống hết ly nước.", "", ""},
                {"vi", "Bà đau lưng, trở mình khó.", "", "trở mình=寝返り"}, {"vi", "Bà đau ngực, bóp nghẹt.", "", ""}, {"vi", "Lúc nãy bà ngã, đưa bà đi bệnh viện.", "", ""},
                {"vi", "Con gái bà đến, đưa bà đi chơi.", "", "Con gái bà=娘さん"}, {"vi", "Bà siêng lắm, lau nhà.", "", "siêng=働き者"}, {"vi", "Bà nóng, cởi áo ra.", "", ""}, {"vi", "Bà mất ngủ, bật đèn cả đêm.", "", ""},
                {"vi", "bà đòi về tháo dây truyền ra", "", "dây truyền=点滴の管"}, {"vi", "ông lẫn bôi phân lên tường", "", ""}, {"vi", "ông buồn hút thuốc nhiều", "", ""}, {"vi", "bà ấy giỏi thông minh", "", ""},
                {"vi", "bà đói lấy bánh ăn", "bà đói. Lấy bánh ăn", ""}, {"vi", "ông cáu đẩy người khác", "", ""}, {"vi", "bà mệt nằm nghỉ", "", ""}, {"vi", "ông thấy lạnh mặc thêm áo", "", ""},
                {"vi", "bà bị sốt ho nhiều", "", "ho=咳 bà=おばあさん"}, {"vi", "bà buồn ngủ nhắm mắt lại", "", ""}, {"vi", "bà khát uống hết ly nước", "", ""}, {"vi", "bà đau lưng trở mình khó", "", "trở mình=寝返り"},
                {"vi", "ông nôn đỡ hơn rồi", "", "đỡ hơn=良くなる"}, {"vi", "bà đau ngực bóp nghẹt", "", ""}, {"vi", "lúc nãy bà ngã đưa bà đi bệnh viện", "", ""}, {"vi", "con gái bà đến đưa bà đi chơi", "", "con gái bà=娘さん"},
                {"vi", "bà siêng lắm lau nhà", "", "siêng=働き者"}, {"vi", "bà nóng cởi áo ra", "bà nóng. Cởi áo ra", ""}, {"vi", "bà mất ngủ bật đèn cả đêm", "", ""}, {"vi", "Em đưa bác sĩ đến rồi.", "", ""},
                {"vi", "Khăn bẩn để trong giỏ nhé.", "", ""}, {"vi", "Trái đất nằm trong thái dương hệ.", "", ""}, {"vi", "Bà còn nằm trên giường.", "", ""}, {"vi", "Đừng khóc, bà ơi.", "Đừng khóc.", ""},
                {"vi", "Em bị mệt, không được khỏe.", "", "không được khỏe=体調がよくない"}, {"vi", "Ở đây, không được hút thuốc.", "", ""}, {"vi", "Em bỏ kính xuống bàn.", "", ""}, {"vi", "Túi này của ai để đây?", "", ""},
                {"vi", "Em thông cảm với bà.", "", ""}, {"vi", "Lấy mẫu nước tiểu của bà.", "", ""}, {"vi", "Hết việc rồi, em không phải làm thêm.", "", "Hết=もうない"}, {"vi", "Bác sĩ hỏi bà có đau không.", "", ""},
                {"vi", "Không phải lỗi của em, chị đừng lo.", "", ""}, {"vi", "Em đang đến công ty.", "", ""}, {"vi", "Tắt bếp ga chưa?", "", ""}, {"vi", "Ông thích xem phim chiếu rạp.", "", ""},
                {"vi", "Miệng bà bị khô.", "", ""}, {"vi", "Ba giờ bà uống thuốc một lần nữa.", "", ""}, {"vi", "Để bà với ông ngồi cạnh nhau.", "", ""}, {"vi", "Dán mẫu ở đây.", "", ""},
                {"vi", "Xe đạp để ngoài mưa bị gỉ.", "", ""}, {"vi", "Ống dẫn nước bị tuột.", "", ""}, {"vi", "Đai an toàn bị đứt.", "", ""}, {"ne", "50 सिसी पानी दिनुस्।", "50 ml पानी दिनुस्।", ""},
                {"ne", "आज बत्ती बाल्न बिर्सिएँ।", "", ""}, {"ne", "मुख धुनुभयो?", "अनुहार धुनुभयो?", ""}, {"ne", "टिकट हरायो।", "", ""}, {"ne", "मलाई साह्रो गाह्रो भयो।", "", ""}, {"ne", "दादालाई बोलाउनुस्।", "", ""},
                {"ne", "उहाँलाई पानी खुवाइदिनुस्।", "", ""}, {"ne", "म घर पुगेँ।", "", ""}, {"ne", "कपडा सुकेन।", "", ""}, {"ne", "नङ काट्ने कैँची कहाँ छ?", "", "कैँची=はさみ"}, {"ne", "पानीको पाइप फुट्यो।", "", ""},
                {"ne", "नाकको पाइपबाट रगत निस्कियो।", "", ""}, {"ne", "ढाडमा घाउ भएको छ।", "", ""}, {"ne", "लाइन लाग्नुस्।", "", ""}, {"ne", "खुट्टामा घाउ छ।", "", ""}, {"ne", "सुप तातो छ।", "", ""},
                {"ne", "दही खुवाइदिनुभयो?", "", ""}, {"ne", "मुख कुल्ला गर्नुस्।", "", "कुल्ला=うがい"}, {"vi", "Trông bà mệt quá.", "", ""}, {"vi", "Trông cụ xanh xao.", "", "xanh xao=青白い"},
                {"vi", "Trông bệnh nhân yếu lắm.", "", ""}, {"vi", "trông bà mệt quá", "", ""}, {"vi", "Trông bà giúp em.", "Hãy trông bà.", ""},
                {"vi", "Trông bà lạ lắm, gọi y tá đi.", "Trông bà lạ lắm, hãy gọi y tá đi.", ""}, {"vi", "Nhìn bà mệt quá.", "", ""}, {"vi", "Mở miệng đau lắm.", "", "Mở miệng=口を開ける"},
                {"vi", "Vỗ vai thấy bà không phản ứng.", "", ""}, {"vi", "Theo dõi nhịp thở thấy bình thường.", "", "nhịp thở=呼吸数"}, {"vi", "Ở cạnh bà em thấy yên tâm.", "", ""},
                {"vi", "Kiểm tra nhiệt độ thấy 38 độ.", "", ""}, {"vi", "Hút đờm bà đau lắm.", "", "Hút đờm=痰の吸引"}, {"vi", "Ghi sổ mất thời gian lắm.", "", ""}, {"vi", "vỗ vai bà không phản ứng", "", ""},
                {"vi", "Tháo răng giả của bà khó quá.", "", ""}, {"vi", "Ông bị sốt, trông ông yếu quá.", "", "Ông=おじいさん"}, {"vi", "Bà ho nhiều, trông bà mệt lắm.", "", "ho=咳"},
                {"vi", "Bà khóc suốt, trông bà tội lắm.", "", ""}, {"vi", "Bà khó thở, trông bà hoảng sợ.", "", ""}, {"vi", "Hôm nay trông bà vui.", "", ""},
                {"vi", "Ông bị té, trông ông bình thường.", "Ông bị ngã, trông ông bình thường.", "Ông=おじいさん"}, {"vi", "Bà ăn rồi, canh bà nấu ngon.", "", ""}, {"vi", "Đẩy xe lăn lên dốc nặng lắm.", "", ""},
                {"vi", "Bà ăn ít, cân lại còn 42 ký.", "Bà ăn ít, cân lại còn 42 kg.", ""}, {"vi", "Ông khó thở, cho thở oxy vẫn mệt.", "", ""}, {"vi", "Bà ngứa, bôi thuốc hai ngày nay.", "", "hai ngày nay=この2日間"},
                {"vi", "Ông yếu, đi lại phải có người đỡ.", "", ""}, {"vi", "Bà đau tay, giơ tay lên là đau.", "", ""}, {"vi", "Ông hay quên, nhắc mãi vẫn quên.", "", ""},
                {"vi", "Bà khó tính, tắm cho bà vất vả lắm.", "", "tắm cho=お風呂に入れる"}, {"vi", "Bà đau chân, dán cao dán cho bà hai hôm nay.", "", "cao dán=湿布"}, {"vi", "Bà ho, hút đờm ra nhiều.", "", "hút đờm=痰の吸引 ho=咳"},
                {"vi", "Bà đau ngực, đưa đi viện lúc 8 giờ tối.", "", ""}, {"vi", "Bà mất ngủ, đổi thuốc từ tuần này.", "", ""}, {"vi", "Bà khóc, an ủi mãi không nín.", "", ""},
                {"vi", "Bà ăn ít, đút được nửa bát.", "", ""}, {"vi", "trông bà khỏe hơn hôm qua", "", ""}, {"vi", "trông bà hôm nay không khỏe", "", ""}, {"vi", "trông cụ sato giúp chị", "hãy trông cụ Sato", ""},
                {"vi", "nhìn ông có vẻ đau", "", ""}, {"vi", "gọi tên mãi bà mới mở mắt", "", ""}, {"vi", "ép tim mệt lắm", "hãy ép tim mệt lắm", "ép tim=心臓マッサージ"}, {"vi", "giữ đầu bà khó quá", "", ""},
                {"vi", "mở miệng ra thấy lưỡi trắng", "", "mở miệng ra=口を開ける"}, {"vi", "bà mới tỉnh trông vẫn còn mệt", "", ""}, {"vi", "bà ngã trông có vẻ đau", "bà ngã. Trông có vẻ đau", ""},
                {"vi", "bà nôn trông mặt bà tái lắm", "", "tái=青白い"}, {"vi", "bôi thuốc này cho bà rát lắm", "", ""}, {"vi", "ông sốt chườm đá mãi mới hạ", "", "chườm đá=冷やす"},
                {"vi", "bà chóng mặt đứng lên là ngã", "", ""}, {"vi", "ông nặng tai nói to mới nghe", "", "nặng tai=耳が遠い"}, {"vi", "bà lú lẫn gọi tên con mình cũng nhầm", "", ""},
                {"vi", "ông tiểu khó đặt ống ra 500 ml", "", ""}, {"vi", "bà lạnh bật sưởi cả đêm", "bà lạnh. Bật sưởi cả đêm", ""}, {"vi", "bà hóc vỗ lưng ra được miếng thịt", "", "hóc=のどに詰まる vỗ lưng=背中をたたく"},
                {"vi", "bà mệt đo huyết áp bình thường", "", ""}, {"vi", "bà sốt kiểm tra họng đỏ", "", ""}, {"vi", "Bà khó thở, cho thở oxy bao nhiêu lít?", "", "oxy=酸素"}, {"vi", "Bà đau, gọi bác sĩ hả?", "", ""},
                {"vi", "Bà lạnh, đắp thêm chăn hả chị?", "Bà lạnh, đắp thêm chăn hả?", ""}, {"vi", "Gọi ai bây giờ?", "", ""}, {"vi", "Kiểm tra mạch ở đâu?", "", "mạch=脈"},
                {"vi", "Vỗ lưng bà thế nào?", "", "Vỗ lưng=背中をたたく"}, {"vi", "Thay tã cho bà lúc mấy giờ?", "", ""}, {"vi", "Bôi thuốc cho bà chỗ nào?", "", ""},
                {"vi", "Trông bà giúp em được không?", "Hãy trông bà giúp tôi nhé.", ""}, {"vi", "Tắt điều hòa cho bà hả?", "", ""},
        }) { String in = modelInput(p[0], "ja", p[1]); eq(in, p[2].isEmpty() ? p[1] : p[2], "no order " + p[1]); eq(hints(p[0], "ja", in), p[3], "no order, hints " + p[1]); }
    }

    /** somebody comes to do it (not "knows how to"), a medicine left somewhere (not a missed dose), a call tomorrow (own sentences, 2027-01-01) */
    private static void otherSense0101() {
        for (String[] p : new String[][]{
                {"ne", "तपाईंलाई नर्स सुई लगाउन आउँछ।", "", "सुई=注射"},
                {"ne", "तपाईंलाई दिदी नुहाउन आउँछ।", "", ""},
                {"ne", "तपाईंलाई नर्स औषधि खुवाउन आउँछ।", "", "खुवाउन=飲ませる"},
                {"ne", "तपाईंलाई इन्सुलिन लगाउन आउँछ?", "तपाईंलाई इन्सुलिन लगाउने तरिका थाहा छ?", ""},
                {"ne", "उहाँको औषधि अस्पतालमा छुटेको छ।", "उहाँको औषधि अस्पतालमा बिर्सेर आएँ।", ""},
                {"ne", "आज बिहानको औषधि छुट्यो।", "आज बिहानको औषधि 飲み忘れた।", ""},
                {"ne", "भोलि छोरालाई फोन दिन्छु।", "", ""},
                {"ne", "म भोलि परिवारलाई फोन दिन्छु।", "", ""},
                {"ne", "छोरालाई फोन दिन्छु।", "電話を छोरालाई 代わります।", ""},
                {"ne", "अड्कियो, थप्थपाउनुस्।", "अड्कियो। थप्थपाउनुस्।", "थप्थपाउनु=軽くたたく"},
                {"ne", "बच्चा सर्कियो, ढाडमा बिस्तारै थप्थपाउनुस्।", "बच्चा सर्कियो। ढाडमा बिस्तारै हान्नुस्।", "हान्नु=叩く"},
                {"ne", "उहाँ सर्किनुभयो, हात थप्थपाउनुहोस्।", "उहाँ सर्किनुभयो। हात थप्थपाउनुहोस्।", "थप्थपाउनु=軽くたたく"},
                {"ne", "सुतक परेको छ, मन्दिर जान मिल्दैन।", "忌み期間 परेको छ, मन्दिर जान मिल्दैन।", ""},
                {"ne", "मुटु चलिरहेको छ।", "", "मुटु चलिरहेको छ=心臓が動いています"},
                {"ne", "सास फुक्नुस्, चिया तातो छ।", "", ""},
        }) { String in = modelInput(p[0], "ja", p[1]); eq(in, p[2].isEmpty() ? p[1] : p[2], "other sense " + p[1]); eq(hints(p[0], "ja", in), p[3], "other sense, hints " + p[1]); }
    }

    private static String modelInput(String src, String tgt, String text) {
        if (src.equals("ja")) return tgt.equals("ne") ? JaNumberPhrases.forNepali(text) : JaNumberPhrases.forVietnamese(text);
        return src.equals("vi") ? ViNormalizer.forViJa(text) : SourceWords.neInput(NeNumberNormalizer.forNeJa(text));
    }

    /** decimals, "four or five" and blood pressures in kanji (own sentences, 2026-12-31); what may be read two ways stays */
    private static void amounts1231() {
        for (String[] c : new String[][] {
                {"二点五ミリグラム飲ませてください。", "2.5ミリグラム飲ませてください。"},
                {"2点5ミリグラムです。", "2.5ミリグラムです。"},
                {"零点二五ミリグラムです。", "0.25ミリグラムです。"},
                {"ワーファリンは〇点五錠です。", "ワーファリンは0.5錠です。"},
                {"血糖値は五点六です。", "血糖値は5.6です。"},
                {"三七度五分です。", "37.5度です。"},
                {"今朝は七度五分ありました。", "今朝は37.5度ありました。"}, {"昨日は八度二分で、今日は六度八分です。", "昨日は38.2度で、今日は36.8度です。"}, {"7度5分です。", "37.5度です。"},
                {"四五日前から便が出ていません。", "4〜5日前から便が出ていません。"},
                {"二三百ミリリットル飲みました。", "200〜300ミリリットル飲みました。"},
                {"十五六分かかります。", "15〜16分かかります。"},
                {"二十、三十分待ってください。", "20〜30分待ってください。"},
                {"九、十日熱が続いています。", "9〜10日熱が続いています。"},
                {"尿は一リットル二百でした。", "尿は1.2リットルでした。"},
                {"血圧は九十の六十です。", "血圧は90/60です。"},
                {"血圧は百三十八十です。", "血圧は130/80です。"},
                {"血圧は百五十でした。", "血圧は150でした。"},
                {"百五歳の方です。", "105歳の方です。"},
                {"千五十円かかります。", "1050円かかります。"},
                {"二百四号室です。", "204号室です。"},
                {"二〇四号室です。", "204号室です。"},
                {"百十一グラム減りました。", "111グラム減りました。"},
                {"血糖値は百八です。", "血糖値は108です。"},
                {"百十九番に電話してください。", "119番に電話してください。"},
                {"十分間待ってください。", "10分間待ってください。"},
                {"十分です。", "十分です。"},
                {"数十人います。", "数十人います。"},
                {"何百回も言いました。", "何百回も言いました。"},
                {"百日咳です。", "百日咳です。"},
                {"百名店です。", "百名店です。"},
                {"百人一首をします。", "百人一首をします。"},
                {"十人十色です。", "十人十色です。"},
                {"五十歩百歩です。", "五十歩百歩です。"},
                {"百歩譲ってください。", "百歩譲ってください。"},
                {"千枚漬けです。", "千枚漬けです。"},
                {"百歳体操をします。", "百歳体操をします。"},
                {"カラオケは十八番です。", "カラオケは十八番です。"},
                {"三十分の一です。", "三十分の一です。"},
                {"一万二千円です。", "一万二千円です。"},
                {"千歳空港です。", "千歳空港です。"},
                {"一人で行きます。", "一人で行きます。"},
                {"十時二十分です。", "十時二十分です。"},
                {"九十錠もらいました。", "90錠もらいました。"},
                {"九十分かかります。", "90分かかります。"},
                {"九十日間続きます。", "90日間続きます。"},
                {"九十人います。", "90人います。"},
                {"九十時間です。", "90時間です。"},
                {"二十日間休みます。", "20日間休みます。"},
                {"四十五分待ってください。", "45分待ってください。"},
                {"血圧は上が百三十、下が八十です。", "血圧は上が130、下が80です。"},
                {"血圧は昨日と今日で百五十と百四十でした。", "血圧は昨日と今日で百五十と百四十でした。"},
                {"二・三錠です。", "二・三錠です。"},
                {"1・2錠です。", "1・2錠です。"},
                {"昭和四五年生まれです。", "昭和四五年生まれです。"},
                {"七八歳のおばあさんです。", "七八歳のおばあさんです。"},
                {"二三時に巡回します。", "二三時に巡回します。"},
                {"十二月十四五日です。", "十二月十四五日です。"},
                {"十時四五分です。", "十時四五分です。"},
                {"テストは三点五人でした。", "テストは三点五人でした。"},
                {"一リットル二百円です。", "一リットル200円です。"},
                {"要点三時間で話します。", "要点三時間で話します。"},
        }) eq(JaAmounts.toDigits(c[0]), c[1], "amount " + c[0]);
        eq(JaNormalizer.normalize("二三百ミリリットル飲みました。"), "200〜300ミリリットル飲みました。", "amount before KanjiNumber");
    }

    public static void main(String[] args) throws Exception {
        amounts1231();
        staffTalk1231();
        doses1231();
        emergencies1231();
        vitalSigns0101();
        orders0101();
        careWords0101();
        notOrders0101();
        otherSense0101();
        named1231();
        warnings1231();
        stops1231();
        numbersWhole1231();
        twoSenses1231();
        everydayCare1230();
        needNotAndSoftRequests();
        readBack1229();
        reviewed();
        vietnameseForModel();
        deniedVietnamese();
        nepaliRound4();
        juppun();
        spokenReports();
        ownBatch1229();
        notButDo();
        // a reading told with the time of the day was read as the hour, 119 said one by one as a quarter past nine
        for (String[] p : new String[][]{
            {"Sáng nay 97, bây giờ 92.", "Sáng nay đo được 97, bây giờ đo được 92."}, {"Sáng 130/80.", "Sáng đo được 130/80."}, {"Đêm qua 330, đã tiêm insulin.", "Đêm qua đo được 330, đã tiêm insulin."}, {"Mạch sáng 60, chiều 72.", "Mạch sáng đo được 60, chiều đo được 72."},
            {"Mạch sáng nay 60.", "Mạch sáng nay 60."}, {"Sáng 30, tôi đi khám.", "Sáng 30, tôi đi khám."}, {"Tối 45 phút.", "Tối 45 phút."}, {"Chiều 8 giờ.", "Chiều 8 giờ."},
            {"Chiều nay 36,4, tối 37,9.", "Chiều nay 36,4 độ, tối 37,9 độ."}, {"Trên 37 rưỡi thì báo em.", "Nếu trên 37,5 độ thì báo em."}, {"Dưới 90 thì gọi bác sĩ.", "Nếu dưới 90 thì gọi bác sĩ."}, {"Mạch trên 120 thì báo em.", "Nếu mạch trên 120 thì báo em."}, {"Trên 80 tuổi.", "Trên 80 tuổi."}, {"Sốt 38 rưỡi.", "Sốt 38,5 độ."}, {"Nặng 37 rưỡi.", "Nặng 37 rưỡi."}, {"Bà nặng 38,5.", "Bà nặng 38,5."}, {"Ăn lúc 8 rưỡi.", "Ăn lúc 8 rưỡi."}, {"Sốt 38,5 độ.", "Sốt 38,5 độ."},
            {"Gọi một một chín.", "Hãy gọi 119."}, {"Gọi số một một không.", "Gọi số 110."}, {"Phòng một không hai.", "Phòng 102."}, {"Giường hai không ba bấm chuông.", "Giường 203 bấm chuông."}, {"Phòng ba một hai.", "Phòng 312."},
            {"Phòng một hai ba.", "Phòng một hai ba."}, {"Phòng hai không một ai.", "Phòng hai không một ai."}, {"Phòng hai một không?", "Phòng hai một không?"}, {"Số một không có ai.", "Số một không có ai."}})
            eq(ViNormalizer.forViJa(p[0]), p[1], "vi reading " + p[0]);
        // amounts told by the time of the day were read as the hour or the day of the month; digits one by one only of a room, a bed or a call
        for (String[] p : new String[][]{
            {"Thuốc này sáng 1, tối 1.", "Thuốc này sáng 1 viên, tối 1 viên."},
            {"Cho bà uống thuốc sáng hai, trưa một, tối hai.", "Hãy cho bà uống thuốc sáng hai viên, trưa một viên, tối hai viên."},
            {"Thuốc huyết áp sáng 1, tối 2 viên.", "Thuốc huyết áp sáng 1 viên, tối 2 viên."}, {"Sáng mười hai, tối mười đơn vị insulin.", "Buổi sáng tiêm 12 đơn vị, buổi tối tiêm 10 đơn vị insulin."},
            {"Insulin sáng 10, tối 8 đơn vị.", "Insulin buổi sáng tiêm 10 đơn vị, buổi tối tiêm 8 đơn vị."}, {"Sáng 12 đơn vị insulin nhé.", "Buổi sáng tiêm 12 đơn vị insulin nhé."},
            {"Buổi sáng 8 đơn vị, buổi tối 6 đơn vị.", "Buổi sáng 8 đơn vị, buổi tối 6 đơn vị."}, {"Trước ăn 1, sau ăn 2 viên.", "Trước ăn 1 viên, sau ăn 2 viên."},
            {"Sáng 2 viên, tối không uống.", "Sáng uống 2 viên, tối không uống."}, {"Sáng 40, tối 50 người.", "Sáng 40 người, tối 50 người."},
            {"Sáng 2, chiều 3 lần đi tiểu.", "Sáng 2 lần, chiều 3 lần đi tiểu."}, {"Sáng 7, tối 6 giờ ăn cơm.", "Sáng 7 giờ, tối 6 giờ ăn cơm."}, {"Sáng 1, tối 1.", "Sáng 1, tối 1."}, {"Sáng 12, chiều 3 giờ tiêm 10 đơn vị.", "Sáng 12, chiều 3 giờ tiêm 10 đơn vị."},
            {"Thuốc nước sáng 1, tối 1.", "Thuốc nước sáng 1, tối 1."}, {"Số hai không ba mươi lăm.", "Số hai không 35."}, {"Gọi một một năm phút nữa.", "Gọi một một năm phút nữa."},
            {"Về phòng ba năm năm.", "Về phòng 355."}, {"Phòng ba năm năm rồi chưa sửa.", "Phòng ba năm năm rồi chưa sửa."}, {"Oxy sáng nay 40,5.", "Oxy sáng nay 40,5."},
            {"Sáng nay 97 nhé, bây giờ 92.", "Sáng nay 97 nhé, bây giờ 92."}, {"Gọi số một một chín ngay đi!", "Hãy gọi số 119 ngay đi!"}})
            eq(ViNormalizer.forViJa(p[0]), p[1], "vi amount " + p[0]);
        eq(ViNormalizer.forViJa(null), null, "vi null");
        // Japanese: the text for the model
        String[][] ja = {
            {"会議は8時10分前に始まります。", "会議は7時50分に始まります。"},
            {"8時の5分前です。", "7時55分です。"},
            {"1時10分前", "12時50分"},
            {"8時10分前後に来ます。", "8時10分前後に来ます。"},
            {"8時13分前", "8時13分前"},
            {"18時10分前", "17時50分"},
            {"食事の10分前に飲みます。", "食事の10分前に飲みます。"},
            {"しあさって退院します。", "しあさって退院します。"},
            {"1日おきに入浴します。", "2日ごとに入浴します。"},
            {"11日おきに", "11日おきに"},
            {"隔日でリハビリをします。", "2日ごとにリハビリをします。"},
            {"再来週の月曜日", "2週間後の月曜日"},
            // half a tablet and one and a half (2026-12-31)
            {"1回半錠、1日2回です。", "1回に半錠、1日2回です。"}, {"この薬は一日半錠です。", "この薬は一日に半錠です。"}, {"毎食後半錠飲んでください。", "毎食後に半錠飲んでください。"},
            {"夜半錠だけ飲ませてください。", "夜に半錠だけ飲ませてください。"}, {"3日間半錠にします。", "3日間は半錠にします。"}, {"8時半錠剤を飲みました。", "8時半錠剤を飲みました。"},
            {"1日半包帯を巻いていました。", "1日半包帯を巻いていました。"}, {"今日から半錠に減らします。", "今日から半錠に減らします。"},
            {"粉薬を1包半飲みました。", "粉薬を1.5包飲みました。"}, {"お茶を一杯と半分飲みました。", "お茶を1.5杯飲みました。"}, {"薬を二錠半飲みました。", "薬を2.5錠飲みました。"},
            {"薬を1錠半飲みました。", "薬を1錠半飲みました。"}, {"パンを2枚半額で買いました。", "パンを2枚半額で買いました。"}, {"体重が1キロ半減りました。", "体重が1.5キロ減りました。"},
            {"先々週から", "2週間前から"},
            {"おととし", "2年前"},
            {"再来年", "2年後"},
            {"4分の3食べました。", "3/4食べました。"},
            {"3分の10", "3分の10"},
            {"来月のついたちに受診します。", "来月の1日に受診します。"},
            {"どうしようか。", "どうしようか。"},
            {"明後日の朝", "明後日の朝"},
            // //magi.432 desk-check cases
            {"今月はつかれた", "今月はつかれた"},
            {"今月とおかまで", "今月10日まで"},
            {"毎日30分の3セット", "毎日30分の3セット"},
            {"4分の3", "3/4"},
            {"", ""},
        };
        for (String[] p : ja) eq(JaNumberPhrases.apply(p[0]), p[1], "ja " + p[0]);
        for (String[] p : new String[][]{   // only Nepali read these wrong: 1時間半 as an hour and three minutes, 3錠半 as three pieces and a tablet
                {"1時間半眠りました。", "1.5時間眠りました。"}, {"薬を3錠半飲みました。", "薬を3.5錠飲みました。"}, {"1か月半入院しました。", "1.5か月入院しました。"},
                {"1分半かかりました。", "1分30秒かかりました。"}, {"明日半休です。", "明日半休です。"}, {"今日は1日半日勤務です。", "今日は1日半日勤務です。"}, {"3年半ばに来ました。", "3年半ばに来ました。"},
                {"1時間半面会しました。", "1.5時間面会しました。"}, {"4時間半透析を受けました。", "4.5時間透析を受けました。"}, {"2年半生活しています。", "2.5年生活しています。"}, {"1時間半休憩しました。", "1.5時間休憩しました。"},
                {"1週間半身浴をしました。", "1週間半身浴をしました。"}, {"2日半熟卵を食べました。", "2日半熟卵を食べました。"}, {"3年半世紀前", "3年半世紀前"}}) {
            eq(JaNumberPhrases.forNepali(p[0]), p[1], "half ne " + p[0]); eq(JaNumberPhrases.apply(p[0]), p[0], "half " + p[0]);
        }
        String[][] jaAsk = {
            {"窓を開けてもらっていい？", "窓を開けてもらえますか？"},
            {"車椅子を押してもらってもいいですか。", "車椅子を押してもらえますか。"},
            {"ちょっと待ってもらっていいかな。", "ちょっと待ってもらえますか。"},
            {"田中さんに伝えてもらっていい？", "田中さんに伝えてもらえますか？"},
            {"救急車を呼んでほしいんだけど。", "救急車を呼んでください。"},
            {"触らないでほしいんですけど。", "触らないでください。"},
            {"タオルを取ってください。", "タオルを渡してください。"},
            {"ひげそりを取ってください。", "ひげそりを渡してください。"},
            {"尿器を取ってください。", "尿器を渡してください。"},
            {"ゴミ袋を取ってください。", "ゴミ袋を渡してください。"},
            {"薬箱を取ってください。", "薬箱を渡してください。"},
            {"湿布を取ってください。", "湿布を取ってください。"},   // take it off
            {"リモコン取って。", "リモコンを渡して。"},
            {"お茶を取ってもらっていいですか？", "お茶を渡してもらえますか？"},
            {"窓を開けてもらってもよろしいでしょうか？", "窓を開けていただけますか？"},
            {"来てほしいんだけど、今いい？", "来てください、今いい？"},
            // somebody else does it, or nobody can
            {"先生に診てもらっていいですか？", "先生に診てもらっていいですか？"},
            {"窓を開けてもらっていいです。", "窓を開けてもらっていいです。"},
            {"これ、もらっていい？", "これ、もらっていい？"},
            {"早く治ってほしいんですけど。", "早く治ってほしいんですけど。"},
            {"熱が下がってほしいんだけど。", "熱が下がってほしいんだけど。"},
            {"息子に来てほしいんだけど。", "息子に来てほしいんだけど。"},
            {"彼に手伝ってほしいんだけど。", "彼に手伝ってほしいんだけど。"},
            {"あの子に来てほしいんだけど。", "あの子に来てほしいんだけど。"},
            {"来てほしいんだけど、無理かな。", "来てほしいんだけど、無理かな。"},
            // to take off, to answer, to fetch
            {"帽子を取ってください。", "帽子を取ってください。"},
            {"電話を取ってください。", "電話を取ってください。"},
            {"タオルを取ってきてください。", "タオルを取ってきてください。"},
        };
        for (String[] p : jaAsk) eq(JaNumberPhrases.apply(p[0]), p[1], "ja asks " + p[0]);
        String[][] neAsk = {
            {"झ्याल खोलिदिनु पर्‍यो।", "झ्याल खोलिदिनुहोस्।"},
            {"मलाई औषधि ल्याइदिनुपर्यो न।", "मलाई औषधि ल्याइदिनुहोस् न।"},
            {"नर्सलाई बोलाइदिनुभए राम्रो हुन्थ्यो।", "नर्सलाई बोलाइदिनुहोस्।"},
            {"झ्याल खोलिदिए हुन्थ्यो।", "झ्याल खोलिदिनुहोस्।"},
            {"झ्याल खोलिदिन मिल्छ?", "झ्याल खोलिदिनुहुन्छ?"},
            {"झ्याल खोलिदिनु पर्‍यो, गर्मी भयो।", "झ्याल खोलिदिनुहोस्, गर्मी भयो।"},
            {"आमालाई लुगा लगाइदिनु पर्‍यो।", "आमालाई लुगा लगाइदिनुपर्छ।"},
            // somebody else did it, long ago, or nobody can
            {"मैले झ्याल खोलिदिनु पर्‍यो।", "मैले झ्याल खोलिदिनु पर्‍यो।"},
            {"मैले झ्याल खोलिदिन मिल्छ?", "मैले झ्याल खोलिदिन मिल्छ?"},
            {"हिजो झ्याल खोलिदिनु पर्‍यो।", "हिजो झ्याल खोलिदिनु पर्‍यो।"},
            {"पानी परिदिए हुन्थ्यो।", "पानी परिदिए हुन्थ्यो।"},
            {"औषधि खाइदिए हुन्थ्यो।", "औषधि खाइदिए हुन्थ्यो।"},
            {"ढोका खोलिदिए हुन्थ्यो भनेर सोचेको थिएँ।", "ढोका खोलिदिए हुन्थ्यो भनेर सोचेको थिएँ।"},
            {"राम्रो गरिदिए हुन्थ्यो, तर गरेनन्।", "राम्रो गरिदिए हुन्थ्यो, तर गरेनन्।"},
            {"ढोका खोलिदिनु पर्‍यो कि?", "ढोका खोलिदिनु पर्‍यो कि?"},
            {"त्यहाँ फोटो खिच्न मिल्छ?", "त्यहाँ फोटो खिच्न मिल्छ?"},
            {"गाडी बिग्रियो, धकेल्नुपर्‍यो।", "गाडी बिग्रियो, धकेल्नुपर्‍यो।"},
        };
        for (String[] p : neAsk) eq(NeRequests.rewrite(p[0]), p[1], "ne asks " + p[0]);
        eq(JaNumberPhrases.apply(null), null, "ja null");
        // hints: the text stays, the right word is given beside it
        String[][] terms = {
            {"ja", "ne", "明後日の朝、ご家族が来ます。", "明後日=पर्सि"},
            {"ja", "vi", "あさってまでに出してください。", "あさって=ngày kia"},
            {"ja", "ne", "一昨日から半錠です。", "一昨日=अस्ति 半錠=आधा चक्की"},
            {"ja", "vi", "おととい転びました。", "おととい=hôm kia"},
            {"ja", "ne", "しあさって、さきおととい", "しあさって=3 दिनपछि さきおととい=3 दिनअघि"},
            {"ja", "vi", "しあさっての朝", "しあさって=3 ngày nữa"},
            {"ja", "ne", "あさっての方を見ています。", ""},
            {"ne", "ja", "पर्सिदेखि बिदा हो।", "पर्सि=あさって"},
            {"ne", "ja", "अस्तिको औषधि", "अस्ति=おととい"},
            {"ne", "ja", "भोलि वा पर्सि आउँछु।", "पर्सि=あさって"},
            // lately, some day soon, the week before last, Persian: other words
            {"ne", "ja", "हिजो अस्ति धेरै चिसो छ।", ""},
            {"ne", "ja", "भोलि पर्सि हेरौंला।", ""},
            {"ne", "ja", "अस्तिको हप्ता आएँ।", ""},
            {"ne", "ja", "पर्सियन कार्पेट", ""},
            {"ne", "ja", "आधा चक्की दिनुहोस्।", "आधा चक्की=半錠"},
            {"ne", "ja", "डेढ चक्की", "डेढ चक्की=1錠半"},
            {"ne", "ja", "बिहान 1 चक्की, बेलुका दुई चक्की खानुहोस्।", "चक्की=錠"},
            {"ne", "ja", "3 चक्कीबाट 2 चक्कीमा घटाउँछौँ।", "चक्की=錠"},
            {"ne", "ja", "एक चक्की साबुन दिनुहोस्।", ""},
            {"ne", "ja", "गहुँ पिस्ने चक्की", ""},
            // symptoms and care, whose words change their ending
            {"ja", "ne", "夜中に足がつりました。", "足がつりました=खुट्टा बाउँडियो"},
            {"ja", "ne", "足がつって目が覚めました。", "足がつって=खुट्टा बाउँडिएर"},
            {"ja", "ne", "寝ているとき、足がよくつります。", "足がよくつります=खुट्टा बाउँडिन्छ"},
            {"ja", "ne", "足がつるつるです。", ""},
            {"ne", "ja", "खुट्टा बाउँडिएर ब्युँझिएँ।", "खुट्टा बाउँडिएर=足がつる"},
            {"vi", "ja", "Tôi bị chuột rút nên tỉnh giấc.", "bị chuột rút=足がつる"},
            {"vi", "ja", "Tay tôi bị chuột rút.", "bị chuột rút=手がつる"},
            {"ja", "ne", "魚をつりました。", ""},
            {"ja", "ne", "足首をくじきました。", "くじきました=मर्कियो"},
            {"ja", "ne", "犬に手をかまれました。", "かまれました=टोक्यो"},
            {"ja", "vi", "犬に手を噛まれました。", "噛まれました=bị chó cắn"},
            {"ja", "vi", "猫にかまれて血が出ています。", "かまれて=bị mèo cắn"},
            {"ja", "vi", "子どもに腕をかまれました。", "かまれました=bị cắn"},
            {"ja", "vi", "唇をかまれました。", ""},
            {"ja", "ne", "鼻をかまれました。", ""},
            {"ja", "ne", "よく噛まれて食べました。", ""},
            {"ja", "vi", "蚊に刺されてかゆいです。", "蚊に刺されて=bị muỗi đốt"},
            {"ja", "vi", "何かに刺されました。", ""},
            {"ja", "vi", "お餅がのどに詰まりました。", "のどに詰まりました=mắc ở cổ họng"},
            {"ja", "ne", "蜂に刺されました。", "刺されました=चिल्यो 蜂=मौरी"},
            {"ja", "vi", "声がかれています。", "声がかれています=khàn giọng"},
            {"ja", "ne", "トイレに間に合わず、もらしました。", "もらしました=लुगामै पिसाब"},
            {"ja", "ne", "秘密をもらしました。", ""},
            {"ja", "ne", "おしっこをもらしてしまいました。", "おしっこをもらしてしまいました=लुगामै पिसाब भयो"},
            {"ne", "ja", "राति पटक पटक कोल्टे फेर्छु।", "कोल्टे फेर्छु=寝返り"},
            {"ne", "ja", "2 घण्टामा कोल्टे फेराउँछौँ।", "कोल्टे फेराउँछौँ=体の向きを変える"},
            {"ne", "ja", "कुकुरले हातमा टोक्यो।", "टोक्यो=かまれた"},
            {"ne", "ja", "बच्चालाई कुकुरले टोकेर रोइरहेको छ।", "टोकेर=かまれて"},
            {"ne", "ja", "यो कुकुरले टोक्छ।", "टोक्छ=かむ"},
            {"ne", "ja", "लामखुट्टेले टोकेर चिलायो।", ""},
            {"ne", "ja", "टोक्यो जापानको राजधानी हो।", ""},
            {"ne", "ja", "हिजोदेखि सन्चो छैन।", "सन्चो छैन=具合が悪い"},
            {"ne", "ja", "अब सन्चो भयो।", "सन्चो भयो=具合が良くなる"},
            {"ne", "ja", "यहाँ सही गर्नुहोस्।", "सही गर्नुहोस्=サイン"},
            {"ne", "ja", "यो सही छ।", ""},
            {"ne", "ja", "जीउ उठाइदिन्छु है।", "जीउ उठाइदिन्छु=体を起こす"},
            {"ne", "ja", "गीत गाएर स्वर बस्यो।", "स्वर बस्यो=声がかれる"},
            {"ne", "ja", "लडेर नाडी मर्कियो।", "मर्कियो=捻挫"},
            {"ne", "ja", "उहाँलाई मर्का पर्यो।", ""},
            {"vi", "ja", "Ăn xong tôi bị nấc cụt.", "nấc cụt=しゃっくり"},
            {"vi", "ja", "Cháu khóc nấc lên.", ""},
            {"vi", "ja", "Trong đờm có lẫn máu.", "đờm=痰"},
            {"vi", "ja", "Hôm nay có đàm phán.", ""},
            {"vi", "ja", "Bác từ từ ngồi dậy nhé.", "ngồi dậy=起き上がる"},
            {"vi", "ja", "Sau mỗi bữa ăn uống 1 viên.", "Sau mỗi bữa ăn=毎食後"},
            {"vi", "ja", "Đừng uống gộp hai liều.", "gộp hai liều=2回分をまとめて"},
            {"ne", "ja", "एक दिन बिराएर नुहाउनुहुन्छ।", "एक दिन बिराएर=1日おき"},
            {"ne", "ja", "11 दिन बिराएर", ""},
            {"vi", "ja", "Hôm kia bà bị ngã.", "Hôm kia=おととい"},
            {"vi", "ja", "Ngày mốt tôi nghỉ.", "Ngày mốt=あさって"},
            {"vi", "ja", "Hôm nay bà khỏe.", ""},
            {"ja", "ne", "2日おきに飲みます。", "2日おき=2 दिन बिराएर"},
            {"ja", "vi", "３日おきに注射します。", "３日おき=cách 3 ngày một lần"},
            {"ja", "ne", "12日おき", ""},
            {"ja", "ne", "電気がついたままです。", "ついたまま=बलिरहेको"},
            {"ja", "ne", "テレビがついたままです。", "ついたまま=चलिरहेको"},
            {"ja", "ne", "窓が開いたままです。", "開いたまま=खुलै"},
            {"ja", "ne", "猫にひっかかれました。", "ひっかかれました=चिथोर्यो"},
            {"ne", "ja", "उहाँले ओकल्नुभयो।", "ओकल्नुभयो=吐く"},
            {"ne", "ja", "ओके, हुन्छ।", ""},
            {"ne", "ja", "मलाई सघाउनुहोस्।", "सघाउनुहोस्=手伝う"},
            {"ne", "ja", "घाउको पट्टी फेर्नुहोस्।", "पट्टी=包帯"},
            {"vi", "ja", "Y tá thay băng cho bác.", "thay băng=包帯を交換する"},
            {"vi", "ja", "Tí nữa tôi quay lại.", "Tí nữa=あとで"},
            {"vi", "ja", "Mai mốt bác khỏe thì về.", "Mai mốt=そのうち"},
            {"vi", "ja", "Ngày kia tôi nghỉ.", "Ngày kia=あさって"},
            {"vi", "ja", "Một ngày kia, có một người đến.", ""},
            // the medicine: not to stop it, not to miss it
            {"ja", "ne", "薬をやめないでください。", "やめないでください=नछोड्नुहोस्"},
            {"ne", "ja", "बीचमै औषधि नछोड्नुहोस्।", "औषधि नछोड्नुहोस्=薬をやめないでください"},
            {"ne", "ja", "औषधि खान छोड्नु हुँदैन।", "औषधि खान छोड्नु हुँदैन=薬をやめてはいけない"},
            {"ne", "ja", "औषधि नछुटाउनुहोस्।", "औषधि नछुटाउनुहोस्=薬を飲み忘れないでください"},
            {"ne", "ja", "आज औषधि खान छुट्यो।", "औषधि खान छुट्यो=薬を飲み忘れた"},
            {"ne", "ja", "घरमा औषधि छुट्यो।", ""},
            {"ne", "ja", "औषधि खानुहोस्।", ""},
            {"ne", "ja", "मलाई एक्लै नछोड्नुहोस्।", ""},
            {"vi", "ja", "Bác đừng tự ý bỏ thuốc.", "bỏ thuốc=薬をやめる"},
            {"vi", "ja", "Tôi bỏ thuốc lá rồi.", ""},
            {"vi", "ja", "Bác bỏ thuốc vào hộp nhé.", ""},
            {"vi", "ja", "Hôm qua tôi quên một liều.", "quên một liều=薬を飲み忘れる"},
            {"vi", "ja", "Nếu quên thì đừng uống bù nhé.", "uống bù=忘れた分をまとめて飲む"},
            {"vi", "ja", "Bác nhớ uống bù nước nhé.", ""},
            {"vi", "ja", "Tí nữa thì tôi ngã.", ""},
            {"vi", "ja", "Tôi nhỏ mắt ngày 3 lần.", "nhỏ mắt=目薬をさす"},
            {"vi", "ja", "Cho tôi thuốc nhỏ mắt.", "thuốc nhỏ mắt=目薬"},
            {"vi", "ja", "Thuốc nhỏ mắt nhỏ hai giọt.", "Thuốc nhỏ mắt=目薬"},
            {"vi", "ja", "Bác đừng cuống nhé.", "cuống=慌てる"},
            {"vi", "ja", "Tôi luống cuống quá.", "luống cuống=慌てる"},
            {"vi", "ja", "Cuống rốn của bé đã rụng.", ""},
            {"vi", "ja", "Đau cuống họng.", ""},
            {"vi", "ja", "Phơi khô những cuống hoa.", ""},
            {"ja", "ne", "私のいとこは看護師です。", "いとこ=कजिन"},
            {"ja", "ne", "いいとこですね。", ""},
            {"ja", "ne", "おじの家に泊まりました。", "おじ=काका"},
            {"ja", "ne", "母のおばが来ます。", "おば=काकी"},
            {"ja", "ne", "おじぎをしました。", ""},
            {"ja", "vi", "昨日、足をひねりました。", "ひねりました=bị trẹo"},
            {"ne", "ja", "औषधि एक छाक छुट्यो।", "एक छाक छुट्यो=1回飲み忘れた"},
            {"ne", "ja", "अलि सघाइदिनुहोस् न।", "सघाइदिनुहोस्=手伝ってください"},
            {"ne", "ja", "अलि सन्चो हुँदैछ।", "सन्चो हुँदै=具合が良くなる"},
            {"ne", "ja", "जाडोले काम्दै हुनुहुन्छ।", "काम्दै=震える"},
            {"ne", "ja", "आज काम छ।", ""},
            {"ne", "ja", "खाना रुच्दैन।", "खाना रुच्दैन=食欲がない"},
            {"ne", "ja", "यो खाना रुच्दैन।", ""},
            {"ne", "ja", "घाँटीमा माछाको काँडा अड्कियो।", "घाँटीमा=のどに"},
            {"ne", "ja", "घाँटीमा पट्टी बाँध्नुहोस्।", "पट्टी=包帯"},
            {"vi", "ja", "Tôi bị hóc xương cá.", "bị hóc xương cá=魚の骨がのどに刺さった"},
            {"vi", "ja", "Kê lại gối cho bà nhé.", "Kê lại gối=枕を直す"},
            {"vi", "ja", "Hâm lại canh giúp tôi.", "Hâm lại=温め直す canh=スープ"},
            {"vi", "ja", "Đừng để canh nguội.", "canh=スープ"},
            {"vi", "ja", "Tôi canh cụ cả đêm.", ""},
            {"vi", "ja", "Chườm đá vào chỗ sưng nhé.", "Chườm đá=冷やす"},
            {"vi", "ja", "Bác đỡ chưa?", "đỡ=良くなる"},
            {"vi", "ja", "Đỡ bà ngồi dậy nhé.", "ngồi dậy=起き上がる Đỡ bà ngồi dậy=体を起こしてあげる"},
            {"vi", "ja", "Tôi đỡ bác sang xe lăn.", ""},
            {"vi", "ja", "Bà lên máu rồi.", "lên máu=血圧が上がる"},
            {"vi", "ja", "Giúp tôi một tay với.", "Giúp tôi một tay=手伝ってください"},
            {"ne", "ja", "गम्छाले मुख पुछ्नुहोस्।", "गम्छा=タオル"},
            {"ne", "ja", "जन्डिस भएको छ।", "जन्डिस=黄疸"},
            {"ne", "ja", "मुख गनाउँछ।", "गनाउँछ=臭い"},
            {"ne", "ja", "गुहार! कोही छ?", "गुहार=助けて"},
            {"ne", "ja", "घाउ चर्किन्छ।", "चर्किन्छ=ズキズキ痛む"},
            {"ne", "ja", "भित्ता चर्किएको छ।", ""},
            {"ne", "ja", "हात लाटो भयो।", "लाटो भयो=しびれる"},
            {"ne", "ja", "लाटो मान्छे आयो।", ""},
            {"ne", "ja", "बगलमा थर्मामिटर राख्नुहोस्।", "बगल=わきの下"},
            {"ne", "ja", "मेरो बगलमा बस्नुहोस्।", ""},
            {"ne", "ja", "ढक्कन सारो छ।", "सारो=固い"},
            {"ne", "ja", "सारो दुख्यो।", ""},
            {"ne", "ja", "पिसाब लाग्यो।", "पिसाब लाग्यो=おしっこがしたい"},
            {"ne", "ja", "उहाँलाई दम छ।", "दम=喘息"},
            {"ne", "ja", "दम भए आइज।", ""},
            {"ne", "ja", "किन हाई आइरहेको?", "हाई=あくび"},
            {"ne", "ja", "हाई स्कूल पढ्छु।", ""},
            {"ne", "ja", "खुट्टामा प्लास्टर गरेको छ।", "प्लास्टर=ギプス"},
            {"ne", "ja", "भित्तामा प्लास्टर गर्नुहोस्।", ""},
            {"ne", "ja", "प्लास्टर कहाँ छ?", ""},
            {"ne", "ja", "धाराको पानी पिउन मिल्छ।", "धारा=水道"},
            {"ne", "ja", "मासु गलेर लुलो भयो।", ""},
            {"ne", "ja", "बहिनीको बिहे छ।", "बिहे=結婚式"},
            {"ne", "ja", "भाइले बिहे गर्यो।", ""},
            {"ne", "ja", "घाँटी दुख्यो।", "घाँटी=のど"},
            {"ne", "ja", "ओठ फुट्यो।", "फुट्यो=ひび割れる"},
            {"ne", "ja", "गिलास फुट्यो।", ""},
            {"ne", "ja", "पाद आयो।", "पाद=おなら"},
            {"ne", "ja", "नकोतर्नुहोस्, घाउ हुन्छ।", "नकोतर्नुहोस्=引っかかないでください"},
            {"ne", "ja", "राति कराउनुभयो।", "कराउनुभयो=大声を出す"},
            {"ne", "ja", "कुकुर करायो।", ""},
            {"ne", "ja", "औषधि थुकिदिनुभयो।", "थुकिदिनुभयो=吐き出す"},
            {"ne", "ja", "उहाँले जहाँतहीँ थुक्नुहुन्छ।", "थुक्नुहुन्छ=つばを吐く"},
            {"ne", "ja", "भुइँमा नथुक्नुहोस्।", "नथुक्नुहोस्=つばを吐かないでください"},
            {"ne", "ja", "आज मन दुखी छ।", ""},
            {"ne", "ja", "चप्पल खुस्कियो।", ""},
            {"ne", "ja", "पट्टी खुस्कियो।", "पट्टी=包帯 खुस्कियो=外れる"},
            {"ne", "ja", "राम्ररी चपाउनुहोस्।", "चपाउनुहोस्=噛んでください"},
            {"ne", "ja", "पर्दा लगाउनुहोस्।", "पर्दा लगाउनुहोस्=カーテンを閉めてください"},
            {"ne", "ja", "हाजिर गर्नुभयो?", "हाजिर गर्नुभयो=打刻する"},
            {"ne", "ja", "दिसा पातलो भयो।", "पातलो=ゆるい दिसा=便"},
            {"ne", "ja", "पातलो लुगा लगाउनुहोस्।", ""},
            {"ne", "ja", "घाउमा 15 टाँका लाग्यो।", "15 टाँका=15針"},
            {"ne", "ja", "घाउमा टाँका लगाउनुभयो।", "टाँका लगाउनुभयो=縫った"},
            {"ne", "ja", "अघि कसले बोलाउनुभयो?", "अघि=さっき"},
            {"ne", "ja", "अघि बढ्नुहोस्।", ""},
            {"ne", "ja", "खानाअघि औषधि खानुहोस्।", ""},
            {"ne", "ja", "पोहोर साल ढल्नुभयो।", "ढल्नुभयो=倒れる पोहोर साल=去年"},
            {"ne", "ja", "घाम ढल्यो।", ""},
            {"ne", "ja", "कान बज्छ।", "कान बज्छ=耳鳴りがする"},
            {"ne", "ja", "धारा बन्द गर्नुहोस्।", "धारा=蛇口"},
            {"ne", "ja", "धारा 12 हेर्नुहोस्।", ""},
            {"ne", "ja", "काँटाले खानुहोस्।", "काँटा=フォーク"},
            {"vi", "ja", "Tôi muốn xỉu.", "muốn xỉu=気を失いそう"},
            {"vi", "ja", "Ông xỉu rồi.", "xỉu=気を失う"},
            {"vi", "ja", "Phải thụt tháo cho bà.", "thụt tháo=浣腸"},
            {"vi", "ja", "Bữa trước tôi quên nói.", "Bữa trước=この前"},
            {"vi", "ja", "Uống sau bữa trước.", ""},
            {"vi", "ja", "Cặp sốt để đâu rồi?", "Cặp sốt=体温計"},
            {"vi", "ja", "Cặp sốt cho ông đi.", "Cặp sốt=体温を測る"},
            {"vi", "ja", "Người tôi mệt quá.", "Người=体"},
            {"vi", "ja", "Hổm rày bà ho nhiều.", "Hổm rày=ここ数日 ho=咳"},
            {"vi", "ja", "Hồi hôm bà mất ngủ.", "Hồi hôm=昨夜"},
            {"vi", "ja", "Bà xây xẩm mặt mày.", "xây xẩm mặt mày=めまいがする"},
            {"vi", "ja", "Lợi bà chảy máu.", "Lợi=歯ぐき"},
            {"vi", "ja", "Việc này có lợi cho bà.", ""},
            {"vi", "ja", "Tai bà chảy mủ.", "Tai=耳"},
            {"vi", "ja", "Tai nạn rồi.", ""},
            {"vi", "ja", "Cổ tôi rát.", "Cổ=のど"},
            {"vi", "ja", "Cổ tôi đau.", ""},
            {"vi", "ja", "Gối tôi kêu.", "Gối=膝"},
            {"vi", "ja", "Lấy cho bà cái gối.", ""},
            {"vi", "ja", "Bụng ông sôi.", "sôi=鳴る"},
            {"vi", "ja", "Nước sôi rồi.", ""},
            {"vi", "ja", "Bà ị rồi.", "ị=うんちをする"},
            {"vi", "ja", "Mặt ông tái.", "tái=青白い"},
            {"vi", "ja", "Bà lả đi.", "lả đi=ぐったりする"},
            {"vi", "ja", "Ông lờ đờ.", "lờ đờ=ぼんやりする"},
            {"vi", "ja", "Bà gãi chảy máu.", "gãi=かきむしる"},
            {"vi", "ja", "Đừng gãi, xước da đấy.", ""},
            {"vi", "ja", "Thay ga giường cho bà.", "ga giường=シーツ"},
            {"ne", "ja", "उहाँले मास्क लगाउन बिर्सनुभएन।", "मास्क लगाउन=マスクを着ける"}, {"ne", "ja", "उहाँले मास्क लगाउन बिर्सनुभयो।", ""},
            {"ne", "ja", "ग्यासको गन्ध आयो।", "ग्यासको गन्ध=ガスのにおい"}, {"ne", "ja", "हात चिलाएको छैन।", "चिलाएको छैन=かゆくない"},
            {"vi", "ja", "Có mùi ga.", "mùi ga=ガスのにおい"}, {"vi", "ja", "Tuần sau nữa tôi về nước.", "Tuần sau nữa=再来週"}, {"vi", "ja", "Thứ Hai tuần sau nữa em nghỉ.", "tuần sau nữa=再来週"},
            {"vi", "ja", "Tuần sau nữa là đủ một tháng.", ""}, {"vi", "ja", "Hai tuần sau nữa mới có.", ""}, {"vi", "ja", "Tuần trước nữa ông bị sốt.", "Tuần trước nữa=先々週"},
            {"vi", "ja", "Tháng sau nữa cháu cưới.", "Tháng sau nữa=再来月"}, {"vi", "ja", "Tháng trước nữa ông nhập viện.", "Tháng trước nữa=先々月"},
            {"vi", "ja", "Năm sau nữa tôi thi.", "Năm sau nữa=再来年"}, {"vi", "ja", "Năm kia tôi sang Nhật.", "Năm kia=おととし"},
            {"vi", "ja", "Bà đập đầu.", "đập đầu=頭を打つ"},
            {"vi", "ja", "Lật bà sang trái.", "Lật=体の向きを変える"},
            {"vi", "ja", "Lật trang sau.", ""},
            {"vi", "ja", "Đút cơm cho ông.", "Đút cơm=食べさせる ông=おじいさん"}, {"vi", "ja", "Hãy đút ăn bằng thìa nhé.", "đút ăn=食事介助をする"},
            {"vi", "ja", "Bón phân cho cây.", ""},
            {"vi", "ja", "Tôi bị kẹt xe.", "bị kẹt xe=渋滞"},
            {"vi", "ja", "Trẻ con khóc nhè.", ""},
            {"vi", "ja", "Sạt lở đất.", "Sạt lở đất=土砂崩れ"},
            {"vi", "ja", "Tối bà hay ho.", "ho=咳"},
            {"vi", "ja", "Tối nào ông cũng ho khan.", "ho khan=乾いた咳"}, {"vi", "ja", "Bà bị ho có đờm.", "đờm=痰 ho=咳"}, {"vi", "ja", "Bụng bà có chướng không?", "chướng=張り"},
            {"vi", "ja", "Tôi đút cháo cho bà nhé.", "đút cháo=お粥を食べさせる"}, {"vi", "ja", "Bà tự ăn được, không cần đút.", "đút=食べさせる tự ăn được=自分で食べられる"}, {"vi", "ja", "Đừng đút tay vào ổ điện.", ""},
            {"vi", "ja", "Câu chuyện hay ho lắm.", ""},
            {"vi", "ja", "Ho\u0323 đi rồi.", ""},
            {"vi", "ja", "Ho-Ren-So là gì?", ""},
            {"vi", "ja", "Tay bà bị bầm.", "bị bầm=あざができる"},
            {"vi", "ja", "Tay bà có vết bầm.", "vết bầm=あざ"},
            {"vi", "ja", "Gạt gác chân lên rồi mới đứng dậy.", "gác chân=フットレスト"},
            {"vi", "ja", "Bà ngủ lơ mơ thôi.", "ngủ lơ mơ=うとうとする"},
            {"vi", "ja", "Pha trà cho ông đi.", "ông=おじいさん"},
            {"vi", "ja", "Khay cơm của ông đâu?", "Khay cơm=配膳トレイ"},
            {"vi", "ja", "Thịt bầm này ngon.", ""},
            {"vi", "ja", "Ông tê chân.", "tê=しびれる"},
            {"vi", "ja", "Bác sĩ tiêm thuốc tê.", ""},
            {"vi", "ja", "Tai ông ù.", "ù=耳鳴りがする Tai=耳"},
            {"vi", "ja", "Một vỉ có mười viên.", "vỉ=シート"},
            {"vi", "ja", "Lát tôi quay lại.", "Lát=あとで"},
            {"vi", "ja", "Cắt một lát bánh.", ""},
            {"vi", "ja", "Tôi hâm mộ cô ấy.", ""},
            {"vi", "ja", "Lấy gối chườm lạnh cho bà.", ""},
            {"vi", "ja", "Cần nâng đỡ nhiều.", ""},
            {"vi", "ja", "Lấy cặp sốt giúp tôi.", "cặp sốt=体温計"},
            {"vi", "ja", "Người tôi yêu là Lan.", ""},
            {"vi", "ja", "Mặt bà buồn thiu.", ""},
            {"vi", "ja", "Cơm thiu rồi.", "thiu=傷んだ"},
            {"vi", "ja", "Bà đi cầu chưa?", "đi cầu=便が出る"},
            {"vi", "ja", "Bà đi cầu nguyện rồi.", ""},
            {"vi", "ja", "Tối nay tôi tăng ca.", "tăng ca=残業"},
            {"vi", "ja", "Vắt khăn cho khô.", "Vắt=しぼる"},
            {"vi", "ja", "Vắt khăn lên ghế.", ""},
            {"vi", "ja", "Mai mốt bác khỏe.", "Mai mốt=そのうち"},
            {"ne", "ja", "धन्दा नमान्नुहोस्।", "धन्दा नमान्नुहोस्=心配しないでください"},
            {"ne", "ja", "भरे फेरि आउँछु।", "भरे=今晩"},
            {"ne", "ja", "बाल्टिनमा पानी भरे पुग्छ।", ""},
            {"ne", "ja", "नाडी छाम्नुहोस्।", "नाडी=脈"},
            {"ne", "ja", "नाडी मर्कियो।", "मर्कियो=捻挫"},
            {"vi", "ja", "Cốc hết nước rồi.", "hết nước=水がなくなる"},
            {"vi", "ja", "Bác húp canh đi cho nóng.", "cho nóng=温かいうちに canh=スープ"},
            {"vi", "ja", "Tôi trẹo cổ khi ngủ.", "trẹo cổ=首を寝違える"},
            {"vi", "ja", "Bà bị trẹo cổ chân.", "trẹo=捻挫"},
            {"vi", "ja", "Vai tôi mỏi quá.", "mỏi=こる"},
            {"vi", "ja", "Chân tôi mỏi rồi.", ""},
            {"vi", "ja", "Lâu lâu tôi mới bị chóng mặt.", "Lâu lâu=たまに"},
            {"ja", "ne", "遠いとこからありがとう。", ""},
            // "pressure" and "sugar" are the blood's, but not at work or in the tea
            {"ne", "ja", "प्रेसरको औषधि खानुभयो?", "प्रेसरको औषधि=血圧の薬"},
            {"ne", "ja", "उहाँलाई हाई प्रेसर छ।", "हाई प्रेसर=高血圧"},
            {"ne", "ja", "प्रेसर घट्यो।", "प्रेसर=血圧"},
            {"ne", "ja", "कामको प्रेसर धेरै छ।", ""},
            {"ne", "ja", "मलाई प्रेसर नदिनुहोस्।", ""},
            {"ne", "ja", "सुगर कति छ?", "सुगर=血糖値"},
            {"ne", "ja", "उहाँलाई सुगर लागेको छ।", "सुगर लागेको=糖尿病"},
            {"ne", "ja", "चियामा सुगर हाल्नुहोस्।", ""},
            {"ne", "ja", "सुगरको बिरामी हुनुहुन्छ।", "सुगर=糖尿病"},
            {"ne", "ja", "आफूखुसी औषधि बन्द नगर्नुहोस्।", "आफूखुसी=勝手に"},
            // not yet, not "still not"
            {"ja", "ne", "まだ立たないでください。", "まだ=अहिले 立たないでください=नउठ्नुहोस्"},
            {"ja", "vi", "まだ食べないでね。", "まだ=lúc này"},
            {"ja", "ne", "まだ来ていません。", ""},
            {"ja", "ne", "まだ熱いので飲まないでください。", "飲まないでください=नपिउनुहोस्"},
            {"ja", "ne", "お嫁さんが来ました。", "お嫁さん=बुहारी"},
            {"ja", "vi", "お嫁さんに電話します。", "お嫁さん=con dâu"},
            {"ja", "ne", "お嫁さんになりたいです。", ""},
            {"ja", "ne", "主人が迎えに来ます。", "主人=श्रीमान"},
            {"ja", "ne", "犬は主人を待っています。", ""},
            {"ja", "ne", "女主人が出てきました。", ""},
            {"ja", "ne", "点滴の管が外れています。", "点滴の管=सलाइनको पाइप"},
            {"ja", "ne", "鼻の管に触りました。", "管=पाइप"},
            {"ja", "ne", "血管とレーザー管を管理します。", ""},
            {"vi", "ja", "Con cả của tôi ở Việt Nam.", "Con cả=一番上の子"},
            {"vi", "ja", "Con cả ngày không ăn.", ""},
            {"ja", "ne", "意識が戻りました！", "意識が戻りました=होस आयो"},
            {"ja", "ne", "意識がありません。", ""}, {"ja", "ne", "意識がありますか？", "意識=होस"}, {"ja", "ne", "明日の朝から薬を飲ませないでください。", "明日の朝=भोलि बिहान"},
            {"ja", "ne", "誰か来て！", "誰か=कोही"},
            {"ja", "ne", "誰かに聞いてください。", ""},
            {"ja", "ne", "傷口を強く押さえてください。", "押さえてください=थिचिराख्नुहोस्"},
            {"ja", "ne", "ドアを押さえてください。", ""},
            {"ja", "ne", "頭を守ってください！", "守ってください=जोगाउनुहोस्"},
            {"ja", "ne", "約束を守ってください。", ""},
            {"ja", "ne", "お餅がのどに詰まった！", "のどに詰まった=घाँटीमा अड्कियो お餅=मोची"},
            {"ja", "ne", "すぐに避難してください。", "避難=सुरक्षित ठाउँमा जाने"},
            {"ja", "ne", "避難訓練があります。", "避難訓練=आपतकालीन निकासी अभ्यास"},
            {"ja", "ne", "脇に挟んでください。", "脇=काखी 挟んでください=च्याप्नुहोस्"}, {"ja", "ne", "膝の間にクッションを挟んでください。", "挟んでください=च्याप्नुहोस्"}, {"ja", "ne", "本棚の脇に置いてください。", ""},
            {"ja", "ne", "脇腹が痛いです。", "脇腹=कोखा"}, {"ja", "vi", "おかゆを作ってください。", "おかゆを作=nấu cháo"},
            {"ja", "vi", "早く逃げてください！", "逃げてください=chạy thoát ra ngoài"}, {"ja", "vi", "外に出たいです。", "外に出=ra ngoài"}, {"ja", "vi", "今年の夏は県外に出ました。", ""}, {"ja", "vi", "国外に出たことがありません。", ""},
            {"ja", "vi", "泥棒が逃げていきました。", ""},
            {"ja", "vi", "火を消して！", "火を消して=dập lửa"},
            {"ja", "vi", "胸が苦しいです。", "胸が苦しい=tức ngực"},
            {"ne", "ja", "करेन्ट लाग्यो!", "करेन्ट लाग्यो=感電した"},
            {"ne", "ja", "करेन्ट कति हो?", ""},
            {"ne", "ja", "करेन्ट लाग्छ।", "करेन्ट लाग्छ=感電する"}, {"ne", "ja", "स्ट्याटिक करेन्ट लाग्छ।", ""},
            {"ne", "ja", "पिरो नदिनुहोस्।", "पिरो=辛いもの"}, {"ne", "ja", "अचार अलि पिरो छ।", ""}, {"ne", "ja", "पिरो नगरिदिनुहोस्।", ""}, {"ne", "ja", "पिरो खाना मन पर्दैन।", ""},
            {"ne", "ja", "उहाँको होस हराएको छ।", "होस हराएको=意識がない"},
            {"ne", "ja", "बाथ हुन सक्छ।", "बाथ=リウマチ"},
            {"ne", "ja", "बाथ टब सफा गर्नुहोस्।", ""},
            {"ne", "ja", "भोलि सुई छ।", "सुई=注射"},
            {"ne", "ja", "घडीको सुई रोकियो।", ""},
            {"ne", "ja", "सुई धागो दिनुहोस्।", ""},
            {"ne", "ja", "भोलि रगत चढाउनु पर्छ।", "रगत चढाउनु=輸血"},
            {"ne", "ja", "पट्टी कहाँ छ?", "पट्टी=包帯"},
            {"ne", "ja", "पट्टी नखोल्नुहोस्।", "पट्टी=包帯"},
            {"ne", "ja", "पट्टी खुकुलो छ।", "पट्टी=包帯 खुकुलो=ゆるい"},
            {"ne", "ja", "पट्टीमा रगत छ।", "पट्टी=包帯"},
            {"ne", "ja", "दुखाइको पट्टी नहटाउनुहोस्।", ""},
            {"ne", "ja", "घाउ छुनुहोस्।", "घाउ छुनुहोस्=傷に触ってください"},
            {"ne", "ja", "दाल दिनुहोस्।", "दाल=豆のスープ（ダール）"},
            {"ne", "ja", "दाल भात खानुभयो।", ""},
            {"ne", "ja", "त्यो पट्टी जानुहोस्।", ""},
            {"ne", "ja", "ह्वीलचेयर ठेलिदिनुहोस् न।", "ठेलिदिनुहोस्=押す"},
            {"ne", "ja", "मलाई नठेल्नुहोस्।", "नठेल्नुहोस्=押さないでください"},
            {"ne", "ja", "ठेलामा तरकारी बेच्छ।", ""},
            {"ne", "ja", "ह्वीलचेयर बिस्तारै गुडाउनुहोस्।", "गुडाउनुहोस्=押す"},
            {"ne", "ja", "बल गुडाउनुहोस्।", ""},
            {"vi", "ja", "Bà bị hạ đường huyết.", "bị hạ đường huyết=低血糖"},
            {"vi", "ja", "Bà uống thuốc hạ đường huyết chưa?", "đường huyết=血糖値"},
            {"vi", "ja", "Bà hút đờm chưa?", "hút đờm=痰の吸引"},
            // out of bed, not onto it
            {"vi", "ja", "Đừng tự xuống giường nhé.", "xuống giường=ベッドから降りる"}, {"vi", "ja", "Trước khi xuống giường, bác ngồi một lát.", "xuống giường=ベッドから降りる"},
            {"vi", "ja", "Hạ thấp giường để bác dễ xuống giường.", "xuống giường=ベッドから降りる"}, {"vi", "ja", "Cụ xuống khỏi giường rồi.", "xuống khỏi giường=ベッドから降りる"},
            {"vi", "ja", "Bà nằm xuống giường nghỉ ạ.", ""}, {"vi", "ja", "Đặt cụ xuống giường nhé.", ""}, {"vi", "ja", "Đỡ bà ngồi xuống giường.", ""}, {"vi", "ja", "Hạ người bà xuống giường.", ""},
            // after a fall; typed / gave an injection / made a deal are other senses of 打つ
            {"ja", "ne", "転んで腰を打ちました。", "打ち=ठोक्कियो"}, {"ja", "vi", "どこか打ちましたか。", "打ち=bị va đập"}, {"ja", "ne", "注射を打ちました。", ""},
            {"ja", "ne", "今更遅いです。", "今更=अब त"}, {"ja", "vi", "もう勘弁してください。", "勘弁して=tha cho"}, {"ja", "ne", "全部食べて偉いですね。", "偉いです=धेरै राम्रो"},
            {"ja", "ne", "偉い人が来ます。", ""}, {"ja", "vi", "ラーメンを食べに行きましょう。", "食べに行きましょう=chúng ta đi ăn"},
            {"ja", "ne", "ネギを刻んでください。", "ネギ=हरियो प्याज"}, {"ja", "ne", "玉ねぎを切ります。", "玉ねぎ=प्याज"}, {"ja", "ne", "ねぎは入れないでください。", "ねぎ=हरियो प्याज 入れないでください=नहाल्नुहोस्"}, {"ja", "ne", "みんなをねぎらいました。", ""}, {"ja", "ne", "ガムテープはどこですか。", ""},
            {"ja", "ne", "etcカードが投入されました。", "etcカード=ETC कार्ड"}, {"ja", "vi", "ETCカードを入れてください。", "ETCカード=thẻ ETC"}, {"ja", "ne", "鉛筆、ペンetc", ""},
            {"ja", "ne", "歩かないように言われました。", "歩かない=नहिँड्नु"}, {"ne", "ja", "मही पिउनुहुन्छ?", "मही=バターミルク"}, {"vi", "ja", "Tôi hết hơi rồi.", "hết hơi=息が切れる"}, {"vi", "ja", "Bánh xe hết hơi rồi.", ""},
            {"ja", "ne", "1人にしてください。", "1人にして=मलाई एक्लै छोड्नु"}, {"ja", "ne", "父を1人にしてください。", ""}, {"ja", "ne", "彼はコックです。", "コック=कुक"}, {"ja", "ne", "ガスのコックを閉めます。", ""},
            {"vi", "ja", "Lấy đường giúp tôi.", "đường=砂糖"}, {"vi", "ja", "Giảm đường huyết.", "đường huyết=血糖値"}, {"vi", "ja", "Bà đo đường huyết chưa?", "đường huyết=血糖値"}, {"vi", "ja", "Hết đường rồi.", "đường=砂糖"}, {"vi", "ja", "Tôi lạc đường rồi.", ""},
            {"vi", "ja", "Cho ít hành thôi.", "hành=ねぎ"}, {"vi", "ja", "Cho hành khách lên xe.", ""}, {"vi", "ja", "Tắt đài đi.", "đài=ラジオ"}, {"vi", "ja", "Đài truyền hình Nhật Bản.", ""},
            {"vi", "ja", "Tôi mới mổ ruột thừa.", "mổ ruột thừa=虫垂の手術"}, {"vi", "ja", "Tôi bị viêm ruột thừa.", "viêm ruột thừa=虫垂炎"},
            {"vi", "ja", "Mạch của bà nhanh quá.", "Mạch=脈"}, {"vi", "ja", "Khuỷu tay tôi bị đau.", "Khuỷu tay=肘"}, {"vi", "ja", "Bà khạc đờm ra máu.", "đờm=痰"}, {"vi", "ja", "Hút đờm cho bà nhé.", "Hút đờm=痰の吸引"}, {"vi", "ja", "Cho tôi găng tay vô trùng.", "găng tay vô trùng=滅菌手袋"}, {"vi", "ja", "Nhịp thở của bà hơi nhanh.", "Nhịp thở=呼吸数"}, {"ne", "ja", "नाडी छिटो चलिरहेको छ।", "नाडी=脈"},
            {"ne", "ja", "हजुरको चिनी बढी छ।", "चिनी=血糖値"}, {"ne", "ja", "चियामा चिनी राख्नुहोस्।", ""}, {"ne", "ja", "तौल नाप्नुहोस्।", "तौल=体重"}, {"vi", "ja", "Món này là mạch nha.", "mạch nha=水あめ"},
            {"ja", "vi", "目薬は五分あけて、もう一つさしてください。", "目薬=thuốc nhỏ mắt もう一つさし=nhỏ thêm loại thứ hai"}, {"ja", "vi", "昼ご飯は手をつけていません。", "手をつけていません=chưa động đến"}, {"ja", "vi", "妹さんに着替えを持ってきてもらいます。", "妹さん=em gái bác 持ってきてもら=nhờ mang đến"},
            {"ja", "vi", "まだ自分でトイレに行けません。", "自分でトイレに行け=tự đi vệ sinh"}, {"ja", "vi", "水分を減らすように言われています。", "ように言われてい=đã được dặn là"}, {"ja", "vi", "先生に、水分を減らすように言われています。", "先生=bác sĩ"},
            {"ja", "vi", "急に話が通じなくなりました。", "話が通じなく=không hiểu được lời nói"}, {"ja", "vi", "熱があるうちは、面会はできません。", "面会=thăm gặp"},
            {"ja", "vi", "おしっこの管から血が出ています。", "おしっこの管=ống thông tiểu"}, {"ja", "vi", "意識がもうろうとしています。", "もうろう=lơ mơ"},
            {"ja", "vi", "歯みがきを嫌がって、口を開けてくれません。", "嫌がって=không chịu"},
            {"vi", "ja", "Em đã gọi xe cấp cứu rồi, chị đến giúp em với.", "chị đến giúp em với=手伝いに来てください"}, {"vi", "ja", "Hôm qua chị đến giúp em dọn phòng.", ""},
            {"vi", "ja", "Ông không nhớ mình đã tắm rồi, cứ đòi tắm lại.", "đòi tắm lại=また入浴したがる"}, {"ja", "vi", "娘さんが来たら、洗濯物を持って帰ってもらってください。", "娘さん=con gái bác"},
            {"vi", "ja", "Chưa ạ.", "Chưa ạ=まだです"}, {"vi", "ja", "Đêm thứ năm sau mổ, bà bị sốt nhẹ.", "Đêm thứ năm=5日目の夜"}, {"vi", "ja", "Bà nằm giường số năm.", "giường số năm=5番"}, {"vi", "ja", "Mai bị cảm nên hôm nay nghỉ làm.", "Mai=マイさん"}, {"vi", "ja", "Đến ngày thứ tư sau mổ, bà ăn được cơm.", "ngày thứ tư=4日目"}, {"vi", "ja", "Ngày thứ sáu tuần sau bà đi khám.", "thứ sáu tuần sau=来週の金曜日"}, {"vi", "ja", "Tháng thứ bảy em làm ở đây.", "Tháng thứ bảy=7か月目"}, {"vi", "ja", "Lấy hộp ở hàng thứ ba từ trên xuống.", ""}, {"vi", "ja", "Ông ngồi hàng thứ bảy.", "hàng thứ bảy=7列目"}, {"vi", "ja", "Đây là ngày thứ ba ở viện dưỡng lão.", ""}, {"ja", "vi", "意識がぼんやりしています。", "意識がぼんやり=ý thức lơ mơ"}, {"ja", "vi", "料理に失敗しました。", ""}, {"ja", "vi", "左の腸骨部に水疱を認める。", "腸骨=xương chậu"}, {"ja", "vi", "上の棚です。下が空いています。", ""}, {"ja", "vi", "左の膝が痛いです。", "膝=đầu gối"}, {"ja", "vi", "酸素は外さないでください。", "酸素=ống thở oxy"}, {"ja", "vi", "今日は酸素を外してもいいです。", "酸素を外=tháo ống thở oxy"}, {"vi", "ja", "Bà chưa ăn ạ.", ""}, {"ja", "vi", "柵を外そうとします。", "柵=thanh chắn giường"}, {"ja", "vi", "ベッドの柵を外そうとします。", "ベッドの柵=thanh chắn giường"},
            {"vi", "ja", "Ông cứ đòi về nhà suốt cả đêm.", "đòi về nhà=家に帰りたがる"}, {"vi", "ja", "Ông đòi đi ra ngoài.", "đòi đi ra ngoài=外に出たがる"}, {"vi", "ja", "Em không phải là người cho bà uống thuốc.", "Em=私"},
            {"vi", "ja", "Em không phải lo đâu.", ""}, {"vi", "ja", "Anh giúp em đỡ ông dậy được không?", "đỡ ông dậy=おじいさんを起こす"}, {"vi", "ja", "Chị đỡ bà dậy giúp em nhé.", "đỡ bà dậy=おばあさんを起こす"},
            {"ja", "ne", "", ""},
        };
        for (String[] p : terms) eq(hints(p[0], p[1], p[2]), p[3], "hint " + p[0] + ">" + p[1] + " " + p[2]);
        // --- words of the survey of real sentences (2026-12-23) ---
        String[][] source = {
            {"ja", "たんが出ます。", "痰が出ます。"}, {"ja", "黄色いたんが出ます。", "黄色い痰が出ます。"}, {"ja", "牛のたんが好きです。", "牛のたんが好きです。"}, {"ja", "どうしたんですか。", "どうしたんですか。"},
            {"ja", "月の費用はいくらですか。", "毎月の費用はいくらですか。"}, {"ja", "今月の費用です。", "今月の費用です。"}, {"ja", "国に帰りたいです。", "自分の国に帰りたいです。"}, {"ja", "この国では暑いです。", "この国では暑いです。"},
            {"ja", "私に捕まってください。", "私につかまってください。"}, {"ja", "犯人が警察に捕まって安心しました。", "犯人が警察に捕まって安心しました。"},
            {"ja", "店員に捕まって、怒られました。", "店員に捕まって、怒られました。"}, {"ja", "手すりに捕まって、ゆっくり立ちます。", "手すりにつかまって、ゆっくり立ちます。"},
            {"ja", "ぶんたんの回数です。", "ぶんたんの回数です。"}, {"ja", "たんの回数が多いです。", "痰の回数が多いです。"}, {"ja", "その月の給料です。", "その月の給料です。"},
            {"ne", "काम सिद्धियो।", "काम सकियो।"}, {"ne", "गाला सुनियो।", "गाला सुन्नियो।"}, {"ne", "आवाज सुनियो।", "आवाज सुनियो।"}, {"ne", "आधा केजी दिनुहोस्।", "500 ग्राम दिनुहोस्।"},
            {"ne", "अगाडि पट्टि बस्नुहोस्।", "अगाडिपट्टि बस्नुहोस्।"}, {"ne", "पट्टि बाँध्नुहोस्।", "पट्टि बाँध्नुहोस्।"}, {"ne", "तपाईंको नाउ के हो?", "तपाईंको नाम के हो?"}, {"ne", "नाउ आज आएन।", "नाउ आज आएन।"},
            {"ne", "साथी बिरामी भयो, मगर म आउँछु।", "साथी बिरामी भयो, तर म आउँछु।"}, {"ne", "मगर दाइ आउनुभयो।", "मगर दाइ आउनुभयो।"},
            {"ne", "तन्ना सम्म पार्नुहोस्।", "तन्ना समतल पार्नुहोस्।"}, {"ne", "बेलुका सम्म पर्खनुहोस्।", "बेलुका सम्म पर्खनुहोस्।"},
            {"vi", "Ăn cơm thôi bác ơi.", "Chúng ta ăn cơm nhé."}, {"vi", "Chỉ ăn cơm thôi.", "Chỉ ăn cơm thôi."}, {"vi", "Bác ơi, dậy thôi.", "Bác ơi, chúng ta dậy nhé."}, {"vi", "Chào bác ơi.", "Chào bác ơi."},
            {"vi", "Ăn cơm thôi, không ăn cháo.", "Ăn cơm thôi, không ăn cháo."}, {"vi", "Em ăn được chưa?", "Em ăn được chưa?"}, {"vi", "Bác lại đây à?", "Bác lại đây à?"},
            {"vi", "Mình đi rửa mặt nhé.", "Chúng ta đi rửa mặt nhé."}, {"vi", "Mình về trước nhé.", "Mình về trước nhé."}, {"vi", "Mình ăn trước nhé.", "Mình ăn trước nhé."}, {"vi", "Mình thay tã cho bác nhé.", "Mình thay tã cho bác nhé."},
            {"vi", "Mấy giờ xong ạ?", "Mấy giờ thì xong ạ?"}, {"vi", "Mấy giờ rồi?", "Mấy giờ rồi?"}, {"vi", "Mấy giờ cũng được.", "Mấy giờ cũng được."},
            {"vi", "Bác ngủ chưa?", "Bác đã ngủ chưa?"}, {"vi", "Em Mai đi làm chưa?", "Em Mai đi làm chưa?"}, {"vi", "Bác đã ăn chưa ạ?", "Bác đã ăn chưa ạ?"}, {"vi", "Bác ăn hay chưa?", "Bác ăn hay chưa?"},
            {"vi", "Em dọn được chưa ạ?", "Tôi dọn được chưa ạ?"}, {"vi", "Bác có muốn uống nước không?", "Bác muốn uống nước không?"}, {"vi", "Bác thấy thế nào ạ?", "Bác thấy trong người thế nào ạ?"},
            {"vi", "Chị chỉ em cách làm với.", "Hãy chỉ cho tôi cách làm."}, {"vi", "Anh dạy em với.", "Hãy chỉ cho tôi."}, {"vi", "Chị chỉ em cách làm rồi.", "Chị chỉ em cách làm rồi."},
            {"vi", "Bác vịn vào tay cháu nhé.", "Bác hãy vịn vào tay tôi nhé."}, {"vi", "Bác nắm tay em bé nhé.", "Bác hãy nắm tay em bé nhé."},
            {"vi", "Bác lại đây ngồi ạ.", "Bác hãy đến đây ngồi ạ."}, {"vi", "Lại đây nào.", "Hãy đến đây nào."}, {"vi", "Cháu lại đây bà bảo.", "Cháu hãy đến đây, bà có chuyện muốn nói."}, {"vi", "Mang cáng lại đây nhanh lên!", "Hãy mang cáng lại đây nhanh lên!"},
            {"vi", "Bà bảo cháu lại đây.", "Bà bảo cháu lại đây."},
            {"vi", "Cháu lại đây rồi ạ.", "Cháu lại đây rồi ạ."}, {"vi", "Bác lại đây rồi à?", "Bác lại đây rồi à?"}, {"vi", "Em lại đây để đo huyết áp cho bác ạ.", "Em lại đây để đo huyết áp cho bác ạ."},
            {"vi", "Bác lại đây lâu chưa ạ?", "Bác đã lại đây lâu chưa ạ?"}, {"vi", "Cháu lại đây với bà nào.", "Cháu hãy đến đây với bà."}, {"vi", "Lại đây rồi bác kể cho nghe.", "Hãy đến đây rồi bác kể cho nghe."}, {"vi", "Về thôi, muộn rồi.", "Chúng ta về nhé, muộn rồi."}, {"vi", "Bác đỡ chưa ạ?", "Bác đã thấy đỡ hơn chưa ạ?"}, {"vi", "Bác đỡ em bé nhé.", "Bác đỡ em bé nhé."},
            {"ne", "नाउँ लेख्नुहोस्।", "नाम लेख्नुहोस्।"}, {"ne", "बिरामी किन कराई रहनुभएको छ?", "बिरामी किन कराइरहनुभएको छ?"}, {"ne", "कराई तातो छ।", "कराई तातो छ।"},
            {"vi", "Thuốc của bác đây ạ.", "Mời bác, đây là thuốc của bác."}, {"vi", "Đây là thuốc của bác đây.", "Đây là thuốc của bác đây."}, {"vi", "Nhà của ông ở đây.", "Nhà của ông ở đây."},
            {"vi", "Cháu mang thuốc đến cho ông nhé.", "Tôi sẽ mang thuốc đến cho ông nhé."}, {"vi", "Em mang về cho bà nhé.", "Em mang về cho bà nhé."}, {"vi", "Em bưng canh ra cho bà nhé.", "Tôi sẽ mang canh ra cho bà nhé."},
            {"ja", "同じ月の給料です。", "同じ月の給料です。"}, {"ja", "今の月の家賃を払います。", "今の月の家賃を払います。"}, {"ja", "国では介護保険制度が変わります。", "国では介護保険制度が変わります。"},
            {"ja", "国では何を食べますか。", "自分の国では何を食べますか。"}, {"ne", "राम, मगर समुदायका हुन्।", "राम, मगर समुदायका हुन्।"},
            {"vi", "Ăn cơm thôi, cháo thì không.", "Ăn cơm thôi, cháo thì không."}, {"vi", "Ăn cơm thôi, muộn rồi.", "Chúng ta ăn cơm nhé, muộn rồi."},
            {"vi", "Anh lại đây một lần rồi.", "Anh lại đây một lần rồi."}, {"vi", "Chị lại đây hai lần.", "Chị lại đây hai lần."}, {"vi", "Anh lại đây một chút.", "Anh hãy đến đây một chút."},
            // spoken negatives (म खान्न, I do not eat), "at what time", "leave me alone"
            {"ne", "म मासु खान्न।", "म मासु खाँदिनँ।"}, {"ne", "ऊ मासु खान्न।", "ऊ मासु खाँदैन।"}, {"ne", "म यो औषधि लिन्न।", "म यो औषधि लिँदिनँ।"},
            {"ne", "तिमी किन खान्नौ?", "तिमी किन खाँदैनौ?"}, {"ne", "म त्यहाँ जान्न।", "म त्यहाँ जाँदिनँ।"}, {"ne", "म जान्न चाहन्छु।", "म जान्न चाहन्छु।"},
            {"ne", "खान्न सक्दिनँ।", "खान्न सक्दिनँ।"}, {"ne", "यसको भाउ कति हो?", "यसको मूल्य कति हो?"}, {"ne", "उनी भाउ खोज्छिन्।", "उनी भाउ खोज्छिन्।"},
            {"ne", "अबेरसम्म नबस्नुहोस्।", "ढिलासम्म नबस्नुहोस्।"}, {"ne", "राति अबेर सम्म काम गरेँ।", "राति ढिलासम्म काम गरेँ।"}, {"ne", "हिजो अबेर सुतेँ।", "हिजो ढिलो सुतेँ।"},
            {"ne", "यो काम मबाट हुन्न।", "यो काम म गर्न सक्दिनँ।"}, {"ne", "मबाट यो हुँदैन, अर्कोलाई भन्नुहोस्।", "म यो गर्न सक्दिनँ, अर्कोलाई भन्नुहोस्।"}, {"ne", "मबाट गल्ती हुँदैन।", "मबाट गल्ती हुँदैन।"}, {"ne", "दाइको बुढी बिरामी छिन्।", "दाइको श्रीमती बिरामी छिन्।"}, {"ne", "उहाँको बुढी आमा हुनुहुन्छ।", "उहाँको बुढी आमा हुनुहुन्छ।"},
            {"ne", "कति खेर आउनुहुन्छ?", "कति बजे आउनुहुन्छ?"}, {"ne", "कतिखेरसम्म बस्नुहुन्छ?", "कति बजेसम्म बस्नुहुन्छ?"}, {"ne", "कति पैसा खेर गयो?", "कति पैसा खेर गयो?"},
            {"ne", "मलाई एक्लै छाडिदेउ!", "मलाई एक्लै छाडिदिनुहोस्!"}, {"ne", "मलाई एक्लै छोडिदिनुस् न।", "मलाई एक्लै छाडिदिनुहोस्।"}, {"ne", "मलाई एक्लै नछोड्नुहोस्।", "मलाई एक्लै नछोड्नुहोस्।"},
            {"ne", "यिनी को हुन्?", "उनी को हुन्?"}, {"ne", "यिनी मेरी छोरी हुन्।", "यिनी मेरी छोरी हुन्।"}, {"ne", "मैन बत्ती बाल्नुहोस्।", "मैनबत्ती बाल्नुहोस्।"},
            // the past negative without its last sign (म गइन for म गइनँ, I did not go); of a woman, आइन / खाइन says that she did
            {"ne", "म हिजो काममा गइन।", "म हिजो काममा गइनँ।"}, {"ne", "मैले औषधि खाइन।", "मैले औषधि खाइनँ।"}, {"ne", "मैले केही खाइन्।", "मैले केही खाइनँ।"},
            {"ne", "हिजो राति सुतिन।", "हिजो राति सुतिनँ।"}, {"ne", "बुझिन।", "बुझिनँ।"}, {"ne", "अहिलेसम्म केही खाइन।", "अहिलेसम्म केही खाइनँ।"},
            {"ne", "म त्यहाँ थिइन।", "म त्यहाँ थिइनँ।"}, {"ne", "मैले टाउको ठोक्काइन।", "मैले टाउको ठोक्काइनँ।"}, {"ne", "उनी हिजो आइन।", "उनी हिजो आइन।"},
            {"ne", "आमा हिजो आइन्।", "आमा हिजो आइन्।"}, {"ne", "सीताले भात खाइन।", "सीताले भात खाइन।"}, {"ne", "मैले दिएको औषधि आमाले खाइन।", "मैले दिएको औषधि आमाले खाइन।"},
            {"ne", "उनले मलाई बोलाइन।", "उनले मलाई बोलाइन।"}, {"ne", "मैले भर्ना नपाए मर्छु भनेकी थिइन्।", "मैले भर्ना नपाए मर्छु भनेकी थिइन्।"},
            {"ne", "यदि उनले मैले बच्चा हराएको पत्ता लगाइन् भने भन्नुहोस्।", "यदि उनले मैले बच्चा हराएको पत्ता लगाइन् भने भन्नुहोस्।"}, {"ne", "दिदी भर्खर आइन।", "दिदी भर्खर आइन।"},
            // fever and its length, "come along", "what is wrong", sugar; then the words of the south and of Nghệ An, with the same letters in other words
            {"vi", "Sốt 39 độ hai ngày rồi.", "Sốt 39 độ, đã hai ngày rồi."}, {"vi", "Sốt 38 độ hai lần.", "Sốt 38 độ, hai lần."}, {"vi", "Sốt 39 độ.", "Sốt 39 độ."},
            {"vi", "Đi với chú nào.", "Đi cùng chú nhé."}, {"vi", "Ngồi cạnh bà nào.", "Ngồi cạnh bà nhé."}, {"vi", "Bác đi với chú nào?", "Bác đi với chú nào?"},
            {"vi", "Sao vậy?", "Có chuyện gì vậy?"}, {"vi", "Bà bị sao vậy?", "Có chuyện gì vậy?"}, {"vi", "Tại sao vậy?", "Tại sao vậy?"},
            {"vi", "Có sao không bà?", "Có sao không bà?"}, {"vi", "Bà làm gì đó?", "Đang làm gì vậy?"}, {"vi", "Nó làm gì vậy?", "Nó làm gì vậy?"},
            {"vi", "Anh làm nghề gì?", "Anh làm nghề gì?"}, {"vi", "Bỏ đường cát vào trà đi.", "Cho đường vào trà đi."}, {"vi", "Đừng bỏ đường vào cà phê.", "Đừng cho đường vào cà phê."},
            {"vi", "Đừng bỏ rau.", "Đừng bỏ rau."}, {"vi", "Ông bỏ thuốc vào năm ngoái.", "Ông bỏ thuốc vào năm ngoái."}, {"vi", "Đừng bỏ thuốc nhé.", "Đừng bỏ thuốc nhé."},
            {"vi", "Đừng bỏ hành nhé.", "Đừng cho hành nhé."}, {"vi", "Ông ăn gì chưa?", "Ông đã ăn chưa?"}, {"vi", "Bà đã uống gì chưa?", "Bà đã uống nước chưa?"}, {"vi", "Cô ấy đã ăn uống gì chưa?", "Cô ấy đã ăn uống gì chưa?"}, {"vi", "Cô ấy đã ăn cơm chưa?", "Cô ấy đã ăn cơm chưa?"},
            {"vi", "Sáng nay ông ăn gì?", "Sáng nay ông ăn gì?"}, {"vi", "Bà bị té rồi.", "Bà bị ngã rồi."}, {"vi", "Té nước vào mặt.", "Té nước vào mặt."},
            {"vi", "Bà ngủ hổng được.", "Bà không ngủ được."}, {"vi", "Tường có lỗ hổng.", "Tường có lỗ hổng."}, {"vi", "Bà mệt hông?", "Bà mệt không?"},
            {"vi", "Bà đau hông.", "Bà đau hông."}, {"vi", "Bà có đau hông không?", "Bà có đau hông không?"}, {"vi", "Trán có nóng hông.", "Trán có nóng không."},
            {"vi", "Bà vô nhà đi.", "Bà vào nhà đi."}, {"vi", "Găng tay vô trùng.", "Găng tay vô trùng."}, {"vi", "Ông ngồi một mình, vô cùng buồn.", "Ông ngồi một mình, vô cùng buồn."},
            {"vi", "Tôi vô công ty rồi.", "Tôi vào công ty rồi."}, {"vi", "Ông cầm vô lăng.", "Ông cầm vô lăng."}, {"vi", "Con vô lại đây.", "Con vào lại đây."},
            {"vi", "Tôi đọc truyện của Ngụy Vô Tiện.", "Tôi đọc truyện của Ngụy Vô Tiện."}, {"vi", "Ba tôi bị cao huyết áp.", "Bố tôi bị cao huyết áp."}, {"vi", "Tháng ba tôi về nước.", "Tháng ba tôi về nước."},
            {"vi", "Phòng số ba tôi dọn rồi.", "Phòng số ba tôi dọn rồi."}, {"vi", "Ba người đang chờ.", "Ba người đang chờ."}, {"vi", "Má tôi già rồi.", "Mẹ tôi già rồi."},
            {"vi", "Má bà bị sưng đỏ.", "Gò má bà bị sưng đỏ."}, {"vi", "Má phải của tôi bị đau.", "Gò má phải của tôi bị đau."}, {"vi", "Má ơi, con về rồi.", "Mẹ ơi, con về rồi."},
            {"vi", "Anh hai tôi làm thợ điện.", "Anh trai tôi làm thợ điện."}, {"vi", "Chị ba tôi có hai con.", "Chị gái tôi có hai con."}, {"vi", "Hai chị em tôi đi chợ.", "Hai chị em tôi đi chợ."},
            {"vi", "Bà bị phỏng tay.", "Bà bị bỏng tay."}, {"vi", "Hôm nay có buổi phỏng vấn.", "Hôm nay có buổi phỏng vấn."}, {"vi", "Bà bị mắc xương cá.", "Bà bị hóc xương cá."},
            {"vi", "Bà mắc bệnh gì?", "Bà mắc bệnh gì?"}, {"vi", "Thuốc này mắc quá.", "Thuốc này đắt quá."}, {"vi", "Bà đi mô rứa?", "Bà đi đâu thế?"},
            {"vi", "Cái ni là cái chi?", "Cái này là cái gì?"}, {"vi", "Chi phí bao nhiêu?", "Chi phí bao nhiêu?"}, {"vi", "Tay chi dưới bị yếu.", "Tay chi dưới bị yếu."},
            {"vi", "Bể bơi mở cửa.", "Bể bơi mở cửa."}, {"vi", "Ly bể rồi.", "Ly vỡ rồi."}, {"vi", "Bể nước đầy rồi.", "Bể nước đầy rồi."},
            {"vi", "Kêu y tá đi.", "Hãy gọi y tá đi."}, {"vi", "Bà kêu đau.", "Bà nói là bị đau."}, {"vi", "Chuông kêu rồi.", "Chuông kêu rồi."},
            {"vi", "Thiệt hông?", "Thật không?"}, {"vi", "Bà bị thiệt hại.", "Bà bị thiệt hại."}, {"vi", "Tôi kiếm tiền.", "Tôi kiếm tiền."},
            {"vi", "Kiếm giúp tôi cái kính.", "Tìm giúp tôi cái kính."}, {"vi", "Chừng nào bà về?", "Khi nào bà về?"}, {"vi", "Đội nón vô.", "Đội mũ vào."},
            {"vi", "Đội nón lá.", "Đội nón lá."}, {"vi", "Nhà cầu ở đâu?", "Nhà vệ sinh ở đâu?"}, {"vi", "Xíu nữa tôi qua.", "Lát nữa tôi qua."},
            {"vi", "Chờ một xíu nữa nhé.", "Chờ một xíu nữa nhé."}, {"vi", "Cho nước nóng vô bình thủy.", "Cho nước nóng vào bình thủy."}, {"vi", "Rờ trán coi có nóng hông.", "Sờ trán coi có nóng không."},
            {"vi", "Bên hông bà có vết bầm.", "Bên hông bà có vết bầm."}, {"vi", "Đàm có lẫn máu.", "Đờm có lẫn máu."}, {"vi", "Cuộc đàm phán đã xong.", "Cuộc đàm phán đã xong."},
            {"vi", "Bà bị la hoài.", "Bà bị mắng hoài."}, {"vi", "Đừng la bà.", "Đừng mắng bà."}, {"vi", "La hét ầm ĩ.", "La hét ầm ĩ."},
            {"vi", "Bà bưng mặt khóc.", "Bà bưng mặt khóc."}, {"vi", "Bác xúc miệng nhé.", "Bác súc miệng nhé."}, {"vi", "Bác xúc cơm nhé.", "Bác xúc cơm nhé."},
            // an egg or a flower, to get well or a caste
            {"ne", "बिहान फुल खानुभयो।", "बिहान अण्डा खानुभयो।"}, {"ne", "कुखुराको फुल किन्नुपर्छ।", "कुखुराको अण्डा किन्नुपर्छ।"}, {"ne", "बगैँचामा फुल फुलेको छ।", "बगैँचामा फुल फुलेको छ।"},
            {"ne", "छिट्टै जाती हुनुहोस्।", "छिट्टै निको हुनुहोस्।"}, {"ne", "उहाँ अझै जाती हुनुभएको छैन।", "उहाँ अझै निको हुनुभएको छैन।"}, {"ne", "तपाईं कुन जाती हुनुहुन्छ?", "तपाईं कुन जाती हुनुहुन्छ?"},
            {"ne", "तल्लो जाती भएकोले विवाह गर्न दिएनन्।", "तल्लो जाती भएकोले विवाह गर्न दिएनन्।"}, {"ne", "उहाँ धेरै जाती मान्छे हुनुहुन्छ।", "उहाँ धेरै असल मान्छे हुनुहुन्छ।"}, {"ne", "उनको बुढी हजुरआमा आउनुभयो।", "उनको बुढी हजुरआमा आउनुभयो।"},
            // hông: "no" or the hip; ngoại, má, ba, chi, vô, mô are words of the standard language as well
            {"vi", "Hông có đau không?", "Hông có đau không?"}, {"vi", "Hông bị đau từ hôm qua.", "Hông bị đau từ hôm qua."}, {"vi", "Hông phải đau lắm.", "Hông phải đau lắm."}, {"vi", "Bà có vết bầm ở hông.", "Bà có vết bầm ở hông."},
            {"vi", "Bà ngã đập hông có sao không?", "Bà ngã đập hông có sao không?"}, {"vi", "Hông có sưng không bác?", "Hông có sưng không bác?"}, {"vi", "Hông được chụp X-quang chưa?", "Hông được chụp X-quang chưa?"}, {"vi", "Hông tôi đau quá.", "Hông tôi đau quá."},
            {"vi", "Đau lan đến hông?", "Đau lan đến hông?"}, {"vi", "Bác nằm bên hông phải.", "Bác nằm bên hông phải."}, {"vi", "Bác đau hông?", "Bác đau hông?"}, {"vi", "Bác có đau hông?", "Bác có đau không?"}, {"vi", "Đau hông bác?", "Đau không bác?"}, {"vi", "Bác có đau hông không?", "Bác có đau hông không?"},
            {"vi", "Bác sĩ có đến hông?", "Bác sĩ có đến không?"}, {"vi", "Hông có gì đâu.", "Không có gì đâu."}, {"vi", "Hông phải của tôi.", "Không phải của tôi."}, {"vi", "Hông được đâu.", "Không được đâu."},
            {"vi", "Tôi hông có tiền.", "Tôi không có tiền."}, {"vi", "Hông có sốt.", "Không có sốt."}, {"vi", "Hông còn đau nữa.", "Không còn đau nữa."}, {"vi", "Bác khỏe hông ạ?", "Bác khỏe không ạ?"},
            {"vi", "Thuốc ngoại đắt lắm.", "Thuốc ngoại đắt lắm."}, {"vi", "Bác nằm ở khoa ngoại.", "Bác nằm ở khoa ngoại."}, {"vi", "Ngoại tôi bị té.", "Bà ngoại tôi bị ngã."}, {"vi", "Tôi nhớ ngoại tôi lắm.", "Tôi nhớ bà ngoại tôi lắm."},
            {"vi", "Má tôi bị sưng chân.", "Mẹ tôi bị sưng chân."}, {"vi", "Má tôi bị tê tay.", "Mẹ tôi bị tê tay."}, {"vi", "Má tôi bị sưng.", "Gò má tôi bị sưng."}, {"vi", "Má bị đau bụng.", "Mẹ bị đau bụng."},
            {"vi", "Má em bé đỏ quá.", "Má em bé đỏ quá."}, {"vi", "Má tôi năm nay 80 tuổi.", "Mẹ tôi năm nay 80 tuổi."}, {"vi", "Răng bác bị xỉn màu.", "Răng bác bị xỉn màu."}, {"vi", "Ông ấy xỉn rồi.", "Ông ấy say rồi."},
            {"vi", "Răng bác bị hổng.", "Răng bác bị hổng."}, {"vi", "Tôi hổng biết.", "Tôi không biết."}, {"vi", "Ngày mười ba tôi đi khám.", "Ngày mười ba tôi đi khám."}, {"vi", "Bác lên lầu ba tôi chờ.", "Bác lên lầu ba tôi chờ."},
            {"vi", "Ba tôi bị cao huyết áp.", "Bố tôi bị cao huyết áp."}, {"vi", "Tôi gặp Chi hôm qua.", "Tôi gặp Chi hôm qua."}, {"vi", "Chị bị bể ối rồi.", "Chị bị vỡ ối rồi."}, {"vi", "Chị bị bể nước ối rồi.", "Chị bị vỡ nước ối rồi."},
            {"vi", "Bệnh vô căn là gì?", "Bệnh vô căn là gì?"}, {"vi", "Bà vô căn phòng này.", "Bà vào căn phòng này."}, {"vi", "Mần răng chừ?", "Làm sao bây giờ?"}, {"vi", "Đừng chần chừ nữa.", "Đừng chần chừ nữa."},
            {"vi", "Tổn thương lan đến mô.", "Tổn thương lan đến mô."}, {"vi", "Bác đi mô rứa?", "Bác đi đâu thế?"}, {"vi", "Bác bị phỏng tay.", "Bác bị bỏng tay."}, {"vi", "Phỏng có ích gì?", "Phỏng có ích gì?"},
            {"vi", "Giá rớt nhiều.", "Giá rớt nhiều."}, {"vi", "Bà bị rớt xuống giường.", "Bà bị rơi khỏi giường."},
            // ba and má with nobody named, sinh of a birth, một tuần ... 3 lần, the number of a room or a bed, the wage (2026-12-31)
            {"vi", "Ba bị đau chân.", "Bố bị đau chân."}, {"vi", "Ba mất năm ngoái.", "Bố mất năm ngoái."}, {"vi", "Ba năm nay 61 tuổi.", "Bố năm nay 61 tuổi."},
            {"vi", "Ba năm nay con không về nhà.", "Ba năm nay con không về nhà."}, {"vi", "Ba có đau không?", "Bố có đau không?"}, {"vi", "Ba hay quên lắm.", "Bố hay quên lắm."},
            {"vi", "Ba hay bốn viên.", "Ba hay bốn viên."}, {"vi", "Ba không ăn được.", "Bố không ăn được."}, {"vi", "Ba không hai.", "Ba không hai."},
            {"vi", "Ba còn lại để ngày mai.", "Ba còn lại để ngày mai."}, {"vi", "Ba người bị đau chân.", "Ba người bị đau chân."}, {"vi", "Ba lần một ngày.", "Ba lần một ngày."},
            {"vi", "Một hai ba đi.", "Một hai ba đi."}, {"vi", "Một, hai, ba, đứng lên.", "いち、に、さん, đứng lên nào."}, {"vi", "Đếm đến ba là đứng dậy.", "Đếm đến ba là đứng dậy."},
            {"vi", "Phòng ba không hai.", "Phòng ba không hai."}, {"vi", "Anh ba bị đau chân.", "Anh ba bị đau chân."}, {"vi", "Hôm nay ba ăn ít quá.", "Hôm nay bố ăn ít quá."},
            {"vi", "Hôm nay ba người nghỉ.", "Hôm nay ba người nghỉ."}, {"vi", "Tối qua ba ngủ không được.", "Tối qua bố ngủ không được."}, {"vi", "Con thương ba lắm.", "Con thương bố lắm."},
            {"vi", "Con gọi ba lần rồi.", "Con đã gọi ba lần rồi."}, {"vi", "Đưa ba đi tắm nhé.", "Đưa bố đi tắm nhé."}, {"vi", "Đưa ba viên thuốc.", "Đưa ba viên thuốc."},
            {"vi", "Để con đưa má đi khám.", "Để con đưa mẹ đi khám."}, {"vi", "Phòng của ba ở đâu?", "Phòng của bố ở đâu?"}, {"vi", "Đây là thuốc của ba.", "Đây là thuốc của bố."},
            {"vi", "Mười hai chia cho ba.", "Mười hai chia cho ba."}, {"vi", "Cho ba uống thuốc.", "Cho bố uống thuốc."}, {"vi", "Cho ba viên.", "Cho ba viên."},
            {"vi", "Ba với má ở quê.", "Bố với mẹ ở quê."}, {"vi", "Ba má đang ở quê.", "Bố mẹ đang ở quê."}, {"vi", "Má mất rồi.", "Mẹ mất rồi."},
            {"vi", "Má bị té.", "Mẹ bị ngã."}, {"vi", "Má bị sưng.", "Gò má bị sưng."}, {"vi", "Má có đau không?", "Má có đau không?"},
            {"vi", "Má phải sưng to.", "Gò má phải sưng to."}, {"vi", "Cho má hồng lên.", "Cho má hồng lên."}, {"vi", "Bôi kem lên má.", "Bôi kem lên má."},
            {"vi", "Con nhớ má quá.", "Con nhớ mẹ quá."}, {"vi", "Bác sinh ngày 11 tháng 9 năm 1945.", "Bác ra đời ngày 11 tháng 9 năm 1945."}, {"vi", "Bác sinh năm bao nhiêu?", "Bác ra đời năm bao nhiêu?"},
            {"vi", "Bác sinh ở Huế.", "Bác ra đời ở Huế."}, {"vi", "Bác sinh ở phòng 5.", "Bác sinh ở phòng 5."}, {"vi", "Bác Sinh ngày mai đi khám.", "Bác Sinh ngày mai đi khám."},
            {"vi", "Bác sinh ngày mai đi khám.", "Bác sinh ngày mai đi khám."}, {"vi", "Bác sinh năm người con.", "Bác đã sinh năm người con."}, {"vi", "Bác sinh con ở bệnh viện.", "Bác đã sinh con ở bệnh viện."}, {"vi", "Vợ bác sinh con rồi.", "Vợ bác sinh con rồi."}, {"vi", "Bác Sinh con cả ở Huế.", "Bác Sinh con cả ở Huế."}, {"vi", "Con gái bác sinh ngày 3 tháng 5.", "Con gái bác sinh ngày 3 tháng 5."},
            {"vi", "Một tuần đi bệnh viện 3 lần.", "Mỗi tuần đi bệnh viện 3 lần."}, {"vi", "Bác một tuần tắm hai lần.", "Bác mỗi tuần tắm hai lần."}, {"vi", "Một tuần nay bác sốt 3 lần.", "Một tuần nay bác sốt 3 lần."},
            {"vi", "Một tuần trước bác ngã 2 lần.", "Một tuần trước bác ngã 2 lần."}, {"vi", "Một tuần có 7 ngày.", "Một tuần có 7 ngày."}, {"vi", "Bác ăn tối đa 2 bát.", "Bác ăn không quá 2 bát."},
            {"vi", "Bác ăn tối chưa?", "Bác đã ăn tối chưa?"}, {"vi", "Uống tối đa 3 viên.", "Uống tối đa 3 viên."},
            {"vi", "Một tháng tập phục hồi chức năng 3 lần.", "Mỗi tháng tập phục hồi chức năng 3 lần."}, {"vi", "Một tháng nay bác ngã 3 lần.", "Một tháng nay bác ngã 3 lần."}, {"vi", "Trong một tháng bác ngã 2 lần.", "Trong một tháng bác ngã 2 lần."},
            {"vi", "Ba là bác sĩ.", "Bố là bác sĩ."}, {"vi", "Ba là người Huế.", "Bố là người Huế."}, {"vi", "Ba là người bệnh phải nghỉ ngơi.", "Ba là người bệnh phải nghỉ ngơi."}, {"vi", "Một là nghỉ ngơi, hai là uống thuốc, ba là bác sĩ khám lại.", "Một là nghỉ ngơi, hai là uống thuốc, ba là bác sĩ khám lại."},
            {"vi", "Má là giáo viên về hưu.", "Mẹ là giáo viên về hưu."}, {"vi", "Má năm nay yếu lắm.", "Mẹ năm nay yếu lắm."}, {"vi", "Má là chỗ dễ bị nẻ.", "Má là chỗ dễ bị nẻ."},
            // the working life and the daily life of those who came to work here (2026-12-31)
            {"vi", "Em muốn xin nghỉ bù.", "Em muốn xin 代休."}, {"vi", "Mai em nghỉ bù.", "Ngày mai em 代休."}, {"vi", "Mùa hè có thưởng không?", "Mùa hè có tiền thưởng không?"},
            {"vi", "Năm nay được thưởng bao nhiêu?", "Năm nay được tiền thưởng bao nhiêu?"}, {"vi", "Bao giờ có thưởng?", "Khi nào có tiền thưởng?"}, {"vi", "Bác được thưởng một chuyến du lịch.", "Bác được thưởng một chuyến du lịch."},
            {"vi", "Em thích thưởng thức trà.", "Em thích thưởng thức trà."}, {"vi", "Lương thực lĩnh được bao nhiêu?", "手取り được bao nhiêu?"}, {"vi", "Lương thực lĩnh tháng này là mười bảy vạn yên.", "手取り tháng này là mười bảy vạn yên."},
            {"vi", "Trong kho còn lương thực không?", "Trong kho còn lương thực không?"}, {"vi", "Nghỉ trưa mấy tiếng?", "Nghỉ trưa bao nhiêu tiếng?"}, {"vi", "Dạo này em căng thẳng lắm.", "Dạo này em bị stress lắm."},
            {"vi", "Tiền ga mùa đông cao lắm.", "ガス代 mùa đông cao lắm."}, {"vi", "Em chưa đóng tiền ga.", "Em chưa đóng ガス代."}, {"vi", "Rác cháy được đổ thứ mấy?", "Rác cháy được đổ vào 何曜日?"},
            {"vi", "Bác tắm thứ mấy?", "Bác tắm vào thứ mấy?"}, {"vi", "Em được nghỉ thứ mấy?", "Em được nghỉ vào thứ mấy?"}, {"vi", "Đây là lần thứ mấy?", "Đây là lần thứ mấy?"},
            {"vi", "Hôm nay là thứ mấy?", "Hôm nay là thứ mấy?"}, {"vi", "Hàng xóm kêu ồn.", "Hàng xóm bảo là ồn quá."}, {"vi", "Bác phòng bên kêu ồn quá.", "Bác phòng bên bảo là ồn quá."},
            {"vi", "Siêu thị gần đây ở đâu?", "Siêu thị quanh đây ở đâu?"}, {"vi", "Bệnh viện gần đây ở đâu?", "Bệnh viện quanh đây ở đâu?"}, {"vi", "Nhà thuốc gần đây mấy giờ mở cửa?", "Nhà thuốc ở gần đây mấy giờ mở cửa?"},
            {"vi", "Bác bị tiểu gắt từ hôm qua.", "Bác bị tiểu buốt từ hôm qua."}, {"vi", "Em muốn thi bằng kaigo fukushishi.", "Em muốn thi bằng 介護福祉士."}, {"vi", "Trước em là du học sinh.", "Trước đây em là du học sinh."},
            {"vi", "Trước em ở Osaka.", "Trước đây em ở Osaka."}, {"vi", "Trước em có hai người.", "Trước em có hai người."}, {"vi", "Trước bác có làm ruộng không?", "Trước đây bác có làm ruộng không?"},
            {"vi", "Trước khi ăn bác uống thuốc.", "Trước khi ăn bác uống thuốc."}, {"vi", "Em muốn bảo lãnh vợ sang.", "Em muốn gọi vợ sang Nhật."}, {"vi", "Em bảo lãnh vợ sang Nhật được không?", "Em gọi vợ sang Nhật được không?"},
            {"vi", "Vợ em sắp sinh.", "Vợ em sắp đẻ."}, {"vi", "Chị Lan sắp sinh con.", "Chị Lan sắp đẻ."}, {"vi", "Bác sắp sinh nhật tám mươi tuổi.", "Bác sắp sinh nhật tám mươi tuổi."},
            {"vi", "Con gái bác sắp sinh con trai.", "Con gái bác sắp sinh con trai."}, {"vi", "Trợ cấp nuôi con là bao nhiêu?", "Trợ cấp trẻ em là bao nhiêu?"}, {"vi", "Bạn con bị ốm.", "Bạn của con bị ốm."},
            {"vi", "Bạn anh làm ở đâu?", "Bạn của anh làm ở đâu?"}, {"vi", "Bạn có mệt không?", "Bạn có mệt không?"}, {"vi", "Phòng em bị dột.", "Phòng của em bị dột."},
            {"vi", "Phòng em bé ở đâu?", "Phòng em bé ở đâu?"}, {"vi", "Xe em để ở ngoài.", "Xe của em để ở ngoài."}, {"vi", "Ba em đang nằm viện.", "Bố em đang nằm viện."},
            {"vi", "Ba em ở Nghệ An.", "Bố em ở Nghệ An."}, {"vi", "Ba em gọi điện.", "Bố em gọi điện."}, {"vi", "Ba em năm nay sáu mươi tuổi.", "Bố em năm nay sáu mươi tuổi."},
            {"vi", "Ba em đang chờ ở ngoài.", "Ba em đang chờ ở ngoài."}, {"vi", "Ba em ở phòng hai.", "Ba em ở phòng hai."}, {"vi", "Hôm nay có zangyo không?", "Hôm nay có 残業 không?"},
            {"vi", "Tiền yachin tháng này chưa đóng.", "Tiền 家賃 tháng này chưa đóng."}, {"vi", "Em có visa tokutei ginou.", "Em có visa 特定技能."}, {"vi", "Tháng này kyuryou bao nhiêu?", "Tháng này 給料 bao nhiêu?"},
            // do I have to, need not, fasting, tomorrow in the middle of a sentence, a name written small (2026-12-31)
            {"vi", "Em có phải trả tiền không?", "Em có cần phải trả tiền không?"}, {"vi", "Có phải đóng thêm tiền không?", "Có cần phải đóng thêm tiền không?"}, {"vi", "Em có phải ký vào đây không ạ?", "Em có cần phải ký vào đây không ạ?"},
            {"vi", "Bác có phải nằm viện lâu không?", "Bác có cần phải nằm viện lâu không?"}, {"vi", "Em có phải là người mới không?", "Em có phải là người mới không?"}, {"vi", "Em có phải học sinh không?", "Em có phải học sinh không?"},
            {"vi", "Em có phải học tiếng Nhật không?", "Em có cần phải học tiếng Nhật không?"}, {"vi", "Anh có phải đến từ Việt Nam không?", "Anh có phải đến từ Việt Nam không?"}, {"vi", "Có phải bác bị đau không?", "Có phải bác bị đau không?"},
            {"vi", "Có phải uống thuốc rồi không?", "Có phải uống thuốc rồi không?"}, {"vi", "Có phải ăn cái này bị đau bụng không?", "Có phải ăn cái này bị đau bụng không?"}, {"vi", "Cái này có phải của bác không?", "Cái này có phải của bác không?"},
            {"vi", "Bác có phải đi tiểu đêm không?", "Bác có phải đi tiểu đêm không?"}, {"vi", "Con có phải nhịn ăn không?", "Con có cần phải 絶食 không?"}, {"vi", "Hôm nay không phải tắm.", "Hôm nay không cần tắm."},
            {"vi", "Không phải thay tã đâu.", "Không cần thay tã đâu."}, {"vi", "Không phải thay tã mà thay băng.", "Không phải thay tã mà thay băng."}, {"vi", "Bác phải nhịn ăn từ tối nay.", "Bác phải 絶食 từ tối nay."},
            {"vi", "Em hay nhịn ăn sáng.", "Em hay nhịn ăn sáng."}, {"vi", "Phải nhịn ăn uống từ nửa đêm.", "Phải 絶飲食 từ nửa đêm."}, {"vi", "Em làm đêm nay.", "Em làm ca đêm nay."},
            {"vi", "Việc này làm đêm nay.", "Việc này làm đêm nay."}, {"vi", "Bác giường số 25 ăn rồi", "Bác giường số 25 đã ăn rồi"}, {"vi", "Bác phòng 2 ngủ rồi ạ", "Bác phòng 2 đã ngủ rồi ạ"},
            {"vi", "Bác giường số 3 ăn rồi chứ?", "Bác giường số 3 ăn rồi chứ?"}, {"vi", "Kết quả xét nghiệm mai có.", "Ngày mai sẽ có kết quả xét nghiệm."}, {"vi", "Kết quả xét nghiệm máu của bác mai có.", "Ngày mai sẽ có kết quả xét nghiệm máu của bác."},
            {"vi", "Quần áo mai mới khô.", "Ngày mai quần áo sẽ khô."}, {"vi", "Thuốc mai mới có.", "Thuốc ngày mai sẽ có."}, {"vi", "Công ty mai trả lương.", "Công ty ngày mai trả lương."},
            {"vi", "Bệnh viện bạch mai ở Hà Nội.", "Bệnh viện bạch mai ở Hà Nội."}, {"vi", "Y tá mai thay băng.", "Y tá ngày mai thay băng."}, {"vi", "Y tá mai thay băng rồi.", "Y tá Mai thay băng rồi."},
            {"vi", "Cuộc họp mai lúc mấy giờ?", "Cuộc họp ngày mai lúc mấy giờ?"}, {"vi", "Ca mai ai làm?", "Ca ngày mai ai làm?"}, {"vi", "Ca sáng mai ai làm?", "Ca sáng mai ai làm?"},
            {"vi", "Nay mai em về nước.", "Nay mai em về nước."}, {"vi", "Hoa mai nở rồi.", "Hoa mai nở rồi."}, {"vi", "Ai đã ăn hết phô mai thế?", "Ai đã ăn hết phô mai thế?"},
            {"vi", "Bệnh giang mai lây qua đường tình dục.", "Bệnh giang mai lây qua đường tình dục."}, {"vi", "Chị mai đến rồi.", "Chị Mai đến rồi."}, {"vi", "Em mai về nước rồi.", "Em ngày mai về nước rồi."},
            {"vi", "Cháu bác mai cưới.", "Cháu bác ngày mai cưới."}, {"vi", "Trời hôm nay nắng, mai mưa.", "Trời hôm nay nắng, ngày mai mưa."}, {"vi", "Phòng 3 mai sửa.", "Phòng 3 ngày mai sửa."},
            {"vi", "Thuốc này mai uống.", "Thuốc này ngày mai uống."}, {"vi", "Người của nghiệp đoàn mai đến.", "Người của 組合 ngày mai đến."}, {"vi", "Em gửi về nhà 100000 yên.", "Em gửi cho gia đình 100000 yên."},
            {"vi", "Em gửi về nhà ít thôi.", "Em gửi về nhà ít thôi."}, {"vi", "Em gửi về nhà bao nhiêu tiền?", "Em gửi cho gia đình bao nhiêu tiền?"}, {"vi", "Mai nhịn ăn từ chín giờ tối.", "Ngày mai 絶食 từ chín giờ tối."},
            {"vi", "Mai nghỉ bù.", "Ngày mai 代休."}, {"vi", "Hàng mai mới về.", "Ngày mai hàng hóa sẽ đến."},
            {"ne", "महिनावारी तलब कति हो?", "मासिक तलब कति हो?"}, {"ne", "नयाँ औषधिको परीक्षण अवधि तीन महिना हो।", "नयाँ औषधिको परीक्षण अवधि तीन महिना हो।"},
            {"ne", "महिनावारी दुई महिनादेखि भएको छैन।", "दुई महिनादेखि 生理 भएको छैन।"}, {"ne", "महिनावारी भएको छैन।", "生理 भएको छैन।"}, {"ne", "महिनावारी एक महिनादेखि रोकिएको छैन।", "生理 एक महिनादेखि रोकिएको छैन।"},
            // the next shift, let me see, I thought, she asked me, crowded, since when, to put; who has not, though it hurt, all but the water, the medicine of the evening (2027-01-01)
            {"vi", "Ca sau ai làm?", "次のシフト ai làm?"}, {"vi", "Ca trước ai làm?", "前のシフト ai làm?"}, {"vi", "Ca này còn ai chưa ăn?", "今のシフトの人で ai vẫn chưa ăn?"},
            {"vi", "Ca sáng có mấy người?", "朝のシフト có mấy người?"}, {"vi", "Ca của em mấy giờ bắt đầu?", "シフト của em mấy giờ bắt đầu?"}, {"vi", "Ca nào em cũng làm được.", "シフト nào em cũng làm được."},
            {"vi", "Một ca mấy tiếng?", "Một シフト mấy tiếng?"}, {"vi", "Ca này nặng lắm.", "Ca này nặng lắm."}, {"vi", "Ca sau là ca mổ.", "Ca sau là ca mổ."},
            {"vi", "Ca này còn nước không?", "Ca này còn nước không?"}, {"vi", "Cuộc họp đến mấy giờ?", "Cuộc họp mấy giờ kết thúc?"}, {"vi", "Em làm đến mấy giờ?", "Em làm đến mấy giờ?"},
            {"vi", "Để em xem.", "Em sẽ xem thử."}, {"vi", "Để em xem lại đã.", "Em sẽ xem lại."}, {"vi", "Để em xem vết thương.", "Em sẽ xem vết thương."},
            {"vi", "Để em xem có thuốc không.", "Em sẽ xem có thuốc không."}, {"vi", "Để em xem huyết áp bác thế nào.", "Để em xem huyết áp bác thế nào."}, {"vi", "Đợi chút, để tôi xem lại.", "Đợi chút. tôi sẽ xem lại."},
            {"vi", "Em tưởng bác ngủ rồi.", "Em cứ tưởng bác ngủ rồi."}, {"vi", "Tưởng chị về rồi.", "Tôi cứ tưởng là chị đã về nhà rồi."}, {"vi", "Dễ hơn tôi tưởng.", "Dễ hơn tôi tưởng."},
            {"vi", "Em không tưởng tượng được.", "Em không tưởng tượng được."}, {"vi", "Em tưởng chị không biết à?", "Em tưởng chị không biết à?"}, {"vi", "Bác tưởng em là con gái bác.", "Bác tưởng em là con gái bác."},
            {"vi", "Y tá nhờ em đo nhiệt độ.", "Y tá bảo tôi là hãy đo nhiệt độ giúp."}, {"vi", "Trưởng phòng nhờ em báo lại.", "課長 bảo tôi là hãy báo lại giúp."}, {"vi", "Con gái bác nhờ em mua thuốc.", "Con gái bác bảo tôi là hãy đi mua thuốc giúp."},
            {"vi", "Chị ấy nhờ em trực thay.", "Chị ấy bảo tôi là hãy làm thay giúp."}, {"vi", "Bà ấy nhờ em tìm kính hộ.", "Bà ấy bảo tôi là hãy tìm kính giúp."}, {"vi", "Y tá nhờ em làm giúp việc này.", "Y tá bảo tôi là hãy làm việc này giúp."},
            {"vi", "Y tá nhờ em mua thuốc nhưng em quên mất.", "Y tá bảo tôi là hãy đi mua thuốc giúp nhưng em quên mất."}, {"vi", "Bác nhờ em mở cửa sổ.", "Bác bảo tôi là hãy mở cửa sổ giúp."}, {"vi", "Y tá nhờ chị gọi bác sĩ.", "Y tá nói là chị hãy gọi bác sĩ giúp."},
            {"vi", "Y tá nhờ chị Lan mua thuốc.", "Y tá nhờ chị Lan mua thuốc."}, {"vi", "Y tá nhờ em làm gì?", "Y tá nhờ em làm gì?"}, {"vi", "Em nhờ bác sĩ khám rồi.", "Em nhờ bác sĩ khám rồi."},
            {"vi", "Hôm nay đông quá.", "Hôm nay đông người quá."}, {"vi", "Trên tàu đông quá.", "Trên tàu đông người quá."}, {"vi", "Mùa đông lạnh quá.", "Mùa đông lạnh quá."},
            {"vi", "Khách đông quá.", "Khách đông quá."}, {"vi", "Máu đông rồi.", "Máu đông rồi."}, {"vi", "Bác được ăn cơm rồi.", "Bác được phép ăn cơm rồi."},
            {"vi", "Hôm nay bác được xuất viện rồi ạ.", "Hôm nay bác được phép xuất viện rồi ạ."}, {"vi", "Bác được tắm rồi.", "Bác được tắm rồi."}, {"vi", "Bị bao lâu rồi?", "Bị từ khi nào?"},
            {"vi", "Bác đau lưng bao lâu rồi?", "Bác đau lưng từ khi nào?"}, {"vi", "Bác ở đây bao lâu rồi?", "Bác ở đây bao lâu rồi?"}, {"vi", "Bao giờ xong?", "Khi nào xong?"},
            {"vi", "Bao giờ cũng đau.", "Bao giờ cũng đau."}, {"vi", "Bác ngã từ bao giờ?", "Bác đã ngã khi nào?"}, {"vi", "Để ở đâu ạ?", "Đặt ở đâu ạ?"},
            {"vi", "Em để cái này ở đâu ạ?", "Cái này để ở đâu ạ?"}, {"vi", "Để khăn bẩn ở đâu?", "Đặt khăn bẩn ở đâu?"}, {"vi", "Đừng để ở đây.", "Đừng đặt ở đây."},
            {"vi", "Em không biết để thuốc ở đâu.", "Em không biết phải để thuốc ở đâu."}, {"vi", "Để đó em làm.", "Để việc đó cho em."}, {"vi", "Thuốc để trong tủ.", "Thuốc đang ở trong tủ."},
            {"vi", "Bác tắm một mình được không?", "Bác có tự tắm được không?"}, {"vi", "Bác đi lại một mình được không?", "Bác tự đi được không?"}, {"vi", "Em về một mình được không?", "Em về một mình được không?"},
            {"vi", "Để bác tự ăn.", "Cứ để bác ấy tự ăn."}, {"vi", "Để bác ngủ thêm.", "Cứ để bác ấy ngủ thêm."}, {"vi", "Để bác ngủ thêm nhé.", "Hãy để bác ngủ thêm nhé."},
            {"vi", "Ca sớm ai làm?", "早番 ai làm?"}, {"vi", "Ca sớm ngày mai có mấy người?", "早番 ngày mai có mấy người?"}, {"vi", "Ca ngày có mấy người?", "日勤 có mấy người?"},
            {"vi", "Ca ngày mai ai làm?", "Ca ngày mai ai làm?"}, {"vi", "Ca tối mệt lắm.", "夜勤 mệt lắm."}, {"vi", "Ca tối nay có mấy người?", "シフト tối nay có mấy người?"},
            {"vi", "Ca thứ hai có mấy người?", "シフト thứ hai có mấy người?"}, {"vi", "Ca mổ sớm có mấy người?", "Ca mổ sớm có mấy người?"}, {"vi", "Em đặt tạm ở đây nhé.", "Em sẽ đặt cái này tạm ở đây nhé."},
            {"vi", "Em để tạm ở đây được không ạ?", "Em để tạm cái này ở đây được không ạ?"}, {"vi", "Chị để tạm ở đây nhé.", "Chị để cái này tạm ở đây nhé."}, {"vi", "Cứ để đây cho em.", "Để việc này cho em."},
            {"vi", "Cứ để đó em làm cho.", "Để việc đó cho em."}, {"vi", "Chị ơi, để đó em làm.", "Chị ơi, cứ để việc đó cho em."}, {"vi", "Thôi, để đó cháu làm.", "Thôi, để việc đó cho cháu."},
            {"vi", "Cho bà uống thuốc sáng hai, trưa một, tối hai.", "Hãy cho bà uống thuốc sáng hai, trưa một, tối hai."}, {"vi", "Thuốc tối hai viên.", "夜の薬 hai viên."}, {"vi", "Để đây nhé.", "Đặt ở đây nhé."},
            {"vi", "Người nhà nhờ em gọi bác sĩ.", "Gia đình bảo tôi là hãy gọi bác sĩ giúp."}, {"vi", "Người nhà bác Tanaka nhờ em mua tã.", "Người nhà bác Tanaka bảo tôi là hãy đi mua tã giúp."}, {"vi", "Con gái bác Tanaka nhờ em mua tã.", "Con gái bác Tanaka bảo tôi là hãy đi mua tã giúp."},
            {"vi", "Chị Lan xin lỗi em.", "Chị Lan nói xin lỗi em."}, {"vi", "Em xin lỗi chị Lan rồi.", "Tôi đã xin lỗi chị Lan rồi."}, {"vi", "Em xin lỗi chị Lan.", "Em xin lỗi chị Lan."},
            {"vi", "Chị xin lỗi em nhé.", "Chị xin lỗi em nhé."}, {"vi", "Em bảo chị Lan rồi.", "Tôi đã nói với chị Lan rồi."}, {"vi", "Em bảo chị Lan lấy thuốc.", "Tôi đã bảo chị Lan lấy thuốc."},
            {"vi", "Quản lý bảo em ở lại.", "マネージャー bảo tôi là hãy ở lại."}, {"vi", "Quản lý không cho em nghỉ.", "マネージャー không cho em nghỉ."}, {"vi", "Sếp cho em về trước.", "Sếp đã cho tôi về sớm."},
            {"vi", "Sếp cho em nghỉ thứ hai.", "Sếp đã cho tôi nghỉ thứ hai."}, {"vi", "Sếp cho em nghỉ nhé?", "Sếp cho em nghỉ nhé?"}, {"vi", "Chị Lan mượn em cái ô.", "Chị Lan đã mượn cái ô từ tôi."},
            {"vi", "Em cho chị Lan mượn tiền.", "Chị Lan đã vay tiền từ tôi."}, {"vi", "Em cho chị mượn cái ô nhé.", "Em cho chị mượn cái ô nhé."}, {"vi", "Chị Lan hỏi em mấy giờ họp.", "Chị Lan đã hỏi tôi mấy giờ họp."},
            {"vi", "Chị hỏi em mấy giờ họp à?", "Chị hỏi em mấy giờ họp à?"}, {"vi", "Chị Lan xin em số điện thoại.", "Chị Lan đã hỏi tôi số điện thoại."}, {"vi", "Chị Hoa chúc em ngủ ngon.", "Chị Hoa đã chúc tôi ngủ ngon."},
            {"vi", "Bác sĩ cho bác về.", "Bác sĩ đã cho phép bác về nhà."}, {"vi", "Bác sĩ chưa cho bác ăn.", "Bác sĩ vẫn chưa cho phép bác ăn."}, {"vi", "Bác sĩ cho bác thuốc.", "Bác sĩ cho bác thuốc."},
            {"vi", "Con bác gửi quà cho bác.", "Con bác đã gửi quà cho bác."}, {"vi", "Em chỉ chị Lan cách làm.", "Tôi đã chỉ cho chị Lan cách làm."}, {"vi", "Chị chỉ em cách làm nhé.", "Hãy chỉ cho tôi cách làm."},
            {"vi", "Chị Lan trông con giúp em.", "Chị Lan trông con của tôi giúp em."}, {"vi", "Chị ấy nhờ em nói lại với chị.", "Chị ấy bảo tôi là hãy truyền đạt lại điều này cho chị."}, {"vi", "Trưởng phòng nhờ em gọi anh.", "課長 bảo tôi là hãy gọi anh đến."},
            {"vi", "Người nhà nhờ em chụp ảnh bác.", "Gia đình bảo tôi là hãy chụp ảnh của bác."}, {"vi", "Còn mỗi thuốc là chưa uống.", "Chỉ có thuốc là chưa uống."}, {"vi", "Mỗi nước là bác không uống.", "Chỉ có nước là bác không uống."},
            {"vi", "Còn mỗi bác Sato chưa tắm.", "Chỉ có bác Sato chưa tắm."}, {"vi", "Mỗi bác uống một viên.", "Mỗi bác uống một viên."}, {"vi", "Mỗi bạn không được quá hai viên.", "Mỗi bạn không được quá hai viên."},
            {"vi", "Thuốc chiều uống chưa?", "夕方の薬 uống chưa?"}, {"vi", "Đừng quên thuốc tối nhé.", "Đừng quên 夜の薬 nhé."}, {"vi", "Thuốc tối uống mấy viên?", "Thuốc uống buổi tối uống mấy viên?"},
            {"vi", "Thuốc tối của bác Tanaka đâu?", "夜の薬 của bác Tanaka ở đâu?"}, {"vi", "Thuốc chiều nay chưa uống.", "今日の夕方の薬 chưa uống."}, {"vi", "Bác uống thuốc tối qua rồi.", "Bác uống 昨夜の薬 rồi."},
            {"vi", "Thuốc buổi chiều uống lúc 14 giờ.", "午後の薬 uống lúc 14 giờ."}, {"vi", "Còn mỗi thuốc tối là chưa uống.", "Chỉ có 夜の薬 là chưa uống."}, {"vi", "Thuốc sáng hai viên, trưa một viên, tối hai viên.", "Thuốc sáng hai viên, trưa một viên, tối hai viên."},
            {"vi", "Thuốc sáng và tối khác nhau.", "Thuốc buổi sáng và tối khác nhau."}, {"vi", "Liều thuốc tối đa là bao nhiêu?", "Liều thuốc tối đa là bao nhiêu?"}, {"vi", "Hiệu thuốc tối có mở không?", "Hiệu thuốc tối có mở không?"},
            {"vi", "Bác hút thuốc buổi tối.", "Bác hút thuốc buổi tối."}, {"vi", "Đừng quên thuốc trước khi ngủ nhé.", "Đừng quên 寝る前の薬 nhé."}, {"vi", "Bác uống thuốc trước khi ngủ nhé.", "Bác uống thuốc trước khi ngủ nhé."},
            {"vi", "Thuốc trước bữa ăn uống mấy viên?", "食前の薬 uống mấy viên?"}, {"vi", "Em muốn đổi ca.", "Em muốn đổi シフト."}, {"vi", "Chị đổi ca cho em nhé.", "Chị hãy đổi シフト cho em nhé."},
            {"vi", "Đổi ca sáng sang ca tối.", "Đổi ca sáng sang ca tối."}, {"vi", "Bác nhờ em lấy hộ cái kính.", "Bác bảo tôi là hãy mang cái kính đến cho bác."}, {"vi", "Bà Mori nhờ em lấy hộ điện thoại.", "Bà Mori bảo tôi là hãy mang điện thoại đến cho bà."},
            {"vi", "Bác Sato nhờ em lấy máu.", "Bác Sato bảo tôi là hãy lấy máu giúp."}, {"vi", "Bà Mori nhờ em đỡ dậy.", "Bà Mori bảo tôi là hãy đỡ ngồi dậy giúp."}, {"vi", "Ca trước quên khóa cửa.", "前のシフト quên không khóa cửa."},
            {"vi", "Ai quên khóa cửa vậy?", "Ai đã quên không khóa cửa vậy?"}, {"vi", "Đừng quên khóa cửa nhé.", "Đừng quên khóa cửa nhé."}, {"vi", "Để bà tự đi.", "Cứ để bà ấy tự đi bộ."},
            {"vi", "Em không quên tắt đèn đâu.", "Tôi không quên tắt đèn đâu."}, {"vi", "Em không quên khóa cửa phòng đâu.", "Tôi không quên không khóa cửa phòng đâu."}, {"vi", "ca của em mấy giờ bắt đầu", "シフト của em mấy giờ bắt đầu"},
            {"vi", "ca của anh nam mấy giờ kết thúc", "シフト của anh nam mấy giờ kết thúc"}, {"vi", "ca nào em cũng làm được", "シフト nào em cũng làm được"}, {"vi", "ca sáng ai làm", "朝のシフト ai làm"},
            {"vi", "ca của chị lan đến mấy giờ", "シフト của chị lan đến mấy giờ"}, {"vi", "ca này mệt quá ai đổi ca với em không", "今のシフト mệt quá ai đổi シフト với em không"}, {"vi", "bác đau bao lâu rồi", "bác đau từ khi nào"},
            {"vi", "bác ngã từ bao giờ", "bác đã ngã khi nào"}, {"vi", "để cái này ở đâu ạ", "cái này để ở đâu ạ"}, {"vi", "để quần áo sạch ở đâu ạ", "đặt quần áo sạch ở đâu ạ"},
            {"vi", "bác tắm một mình được không", "bác có tự tắm được không"}, {"vi", "bà ở nhà một mình được không ạ", "bà ở nhà một mình có sao không ạ"}, {"vi", "buổi họp đến mấy giờ ạ", "buổi họp mấy giờ kết thúc ạ"},
            {"vi", "anh tuấn xin lỗi em rồi", "anh tuấn xin lỗi em rồi"}, {"vi", "ông kato cảm ơn em nhiều", "ông kato cảm ơn em nhiều"}, {"vi", "tôi xin lỗi chị ấy rồi", "tôi đã xin lỗi chị ấy rồi"},
            {"vi", "bác ngã rồi xin lỗi bác", "bác bị ngã rồi xin lỗi bác"}, {"vi", "anh tuấn mượn em cái ô", "anh tuấn mượn em cái ô"}, {"vi", "chị hoa vay em 5000 yên", "chị hoa vay em 5000 yên"},
            {"vi", "em cho anh tuấn vay tiền", "em cho anh tuấn vay tiền"}, {"vi", "bà suzuki xin em một cốc nước", "bà suzuki xin em một cốc nước"}, {"vi", "em xin phép chị hoa đổi ca", "em xin phép chị hoa đổi シフト"},
            {"vi", "em chỉ anh tuấn cách đo huyết áp", "em chỉ anh tuấn cách đo huyết áp"}, {"vi", "anh tuấn chúc em mau khỏe", "anh tuấn chúc em mau khỏe"}, {"vi", "con trai bác nhờ cháu nói lại với bác", "con trai bác bảo tôi là hãy truyền đạt lại điều này cho bác"},
            {"vi", "chị ơi để đó em làm", "chị ơi cứ để việc đó cho em"}, {"vi", "dạ để đó em làm", "dạ, để việc đó cho em"}, {"vi", "thuốc tối của ông suzuki đâu ạ", "夜の薬 của ông suzuki ở đâu ạ"},
            {"vi", "Trở người cho bác hai tiếng một lần.", "Làm 体位変換 cho bác hai tiếng một lần."}, {"vi", "Kê gối dưới chân cho bà.", "Hãy đặt gối ở dưới 足 cho bà."}, {"vi", "Kê cao đầu giường lên.", "Nâng cao đầu giường lên."},
            {"vi", "Kéo khóa áo lên giúp ông.", "Kéo ファスナー áo lên giúp ông."}, {"vi", "Em khóa bánh xe rồi.", "Em đã khóa phanh xe lăn rồi."}, {"vi", "Khóa phanh xe lăn lại đi.", "Hãy khóa phanh xe lăn."},
            {"vi", "Khóa phanh chưa?", "Đã khóa phanh chưa?"}, {"vi", "Gác chân lên đi bác.", "Bác hãy gác chân lên."}, {"vi", "Truyền xong chưa?", "点滴 xong chưa?"},
            {"vi", "Tháo răng giả ra ngâm nhé.", "Tháo răng giả ra ngâm nước nhé."}, {"vi", "Ông trớ hết cơm ra rồi.", "Ông nôn hết cơm ra rồi."}, {"vi", "Bà xì hơi suốt.", "Bà おなら suốt."},
            {"vi", "Bỉm đầy rồi.", "Tã đầy rồi."}, {"vi", "Đưa vịt cho ông đi tiểu.", "Đưa 尿器 cho ông."}, {"vi", "Nhà em nuôi vịt.", "Nhà em nuôi vịt."},
            {"vi", "Bác són ra quần rồi.", "Bác lỡ đi tiểu ra quần rồi."}, {"vi", "Bác chưa đi được, bụng hơi cứng.", "Bác chưa đi ngoài được, bụng hơi cứng."}, {"vi", "Bác chưa đi được.", "Bác chưa đi được."},
            {"vi", "Thụt cho bác chưa?", "浣腸 cho bác chưa?"}, {"vi", "Bác ngứa lưng, gãi giúp với.", "Bác ngứa lưng, 掻いて cho bác."}, {"vi", "Bác vã mồ hôi.", "Bác ra rất nhiều mồ hôi."},
            {"vi", "Bác vã mồ hôi lạnh.", "Bác toát mồ hôi lạnh."}, {"vi", "Gọi mà bác không thưa.", "Gọi tên mà bác không trả lời."}, {"vi", "Bác bước hụt.", "Bác 足を踏み外しました."},
            {"vi", "Bác ngậm cơm hoài không nuốt.", "Bác ngậm cơm trong miệng mãi mà không nuốt."}, {"vi", "Pha đặc hơn một chút.", "Hãy pha đặc hơn một chút."}, {"vi", "Bác chê cơm.", "Bác không chịu ăn cơm."},
            {"vi", "Bác chê cơm dở.", "Bác chê cơm dở."}, {"vi", "Bác ăn được nửa bát.", "Bác đã ăn nửa bát."}, {"vi", "Lau sàn chưa khô, coi chừng trơn.", "Sàn nhà chưa khô, cẩn thận kẻo trượt."},
            {"vi", "Cảm biến kêu hoài.", "Cảm biến cứ kêu liên tục."}, {"vi", "Rơ lưỡi cho bác.", "Vệ sinh lưỡi cho bác."}, {"vi", "Thay áo cho bác, mặc tay đau trước.", "Thay áo cho bác, hãy mặc áo từ bên bị đau trước."},
            {"vi", "Cởi tay lành trước.", "Hãy cởi áo từ bên không bị đau trước."}, {"vi", "Vịn thanh này đứng lên nào.", "Hãy bám vào thanh này rồi đứng dậy."}, {"vi", "Một hai ba, lên nào.", "いち、に、さん, đứng lên nào."},
            {"vi", "Bác xoay người lại giúp em.", "Bác hãy đổi hướng người nhé."}, {"vi", "Bác nhắm mắt lại.", "Bác hãy nhắm mắt lại."}, {"vi", "Bác hít vào thở ra.", "Bác hãy hít vào, rồi thở ra."},
            {"vi", "Bác nằm nghiêng sang trái.", "Bác hãy nằm nghiêng sang trái."}, {"vi", "Bác đi nặng chưa?", "Bác đã đi ngoài chưa?"}, {"vi", "Bác ị mấy lần rồi?", "Bác đi ngoài bao nhiêu lần rồi?"},
            {"vi", "Bác đi nhẹ ra tã.", "Bác đi tiểu ra tã."}, {"vi", "Bác tè chưa?", "Bác đã đi tiểu chưa?"}, {"vi", "Bác muốn đi cầu.", "Bác muốn 排便."},
            {"vi", "Bác muốn đi cầu thang.", "Bác muốn đi cầu thang."}, {"vi", "Bác bị lác đồng tiền.", "Bác bị たむし."}, {"vi", "Bác bị nấm móng.", "Bác bị 爪水虫."},
            {"vi", "Lau khô chỗ kẽ tay.", "Lau khô chỗ 指の間."}, {"vi", "Bác lúc nhớ lúc quên.", "Bác có lúc nhớ, có lúc quên."}, {"vi", "Bác lẫn rồi, đừng cãi bác.", "Bác bị 認知症 nên đừng cãi lại."},
            {"vi", "Bác đuổi em ra ngoài.", "Tôi bị bác ấy đuổi ra ngoài."}, {"vi", "Bác đánh em.", "Tôi bị bác ấy đánh."}, {"vi", "Bác véo em.", "Tôi bị bác ấy つねられました."},
            {"vi", "Bác cào em.", "Tôi bị bác ấy cào."}, {"vi", "Bác sờ ngực em.", "Tôi bị bác ấy sờ ngực."}, {"vi", "Bác nhổ nước bọt vào em.", "Tôi bị bác ấy nhổ nước bọt vào người."},
            {"vi", "Bác bóp tay em.", "Tôi bị bác ấy bóp chặt tay."}, {"vi", "Bác không cho em chạm vào người.", "Bác không chịu để tôi chạm vào người."}, {"vi", "Bác nhầm em với con gái.", "Tôi bị bác ấy nhầm với con gái."},
            {"vi", "Bác quý em lắm.", "Bác ấy quý tôi lắm."}, {"vi", "Bác cho em kẹo.", "Bác ấy cho tôi kẹo."}, {"vi", "Cho em kẹo đi.", "Cho em kẹo đi."},
            {"vi", "Bác quên tên em rồi.", "Bác ấy quên tên tôi rồi."}, {"vi", "Bác nhớ con.", "Bác thấy nhớ các con của mình."}, {"vi", "Bác buồn vì con không đến.", "Bác ấy buồn vì các con không đến."},
            {"vi", "Bác buồn vì phải ở viện.", "Bác ấy buồn vì phải ở viện."}, {"vi", "Con bác bận không đến được.", "Con của bác bận không đến được."}, {"vi", "Con bác sĩ Lan học lớp mấy?", "Con của bác sĩ Lan học lớp mấy?"},
            {"vi", "Người nhà bác xin về sớm.", "Người nhà bác xin 早退."}, {"vi", "Em xin về sớm.", "Cho em về sớm được không ạ?"}, {"vi", "Em xin về sớm hôm qua.", "Em xin về sớm hôm qua."},
            {"vi", "Bác có điện thoại.", "Có điện thoại gọi cho bác."}, {"vi", "Bác được về nhà mấy hôm.", "Bác được phép về nhà vài ngày."}, {"vi", "Bác mất hôm qua rồi.", "Bác đã mất vào hôm qua."},
            {"vi", "Kẹp nhiệt độ cho bác.", "Đo nhiệt độ cho bác."}, {"vi", "Bác ăn qua ống.", "Bác đang dùng 経管栄養."}, {"vi", "Bơm sữa cho bác.", "Cho bác 経管栄養."},
            {"vi", "Bác giật ống ra.", "Bác đã tự rút ống ra."}, {"vi", "Bác thắng cờ rồi.", "Bác thắng 将棋 rồi."}, {"vi", "Em chơi cờ vua.", "Em chơi cờ vua."},
            {"vi", "Bác không nói.", "Bác ấy không nói."}, {"vi", "Bác không đi được.", "Bác không đi được."}, {"vi", "Gấp đồ.", "Hãy gấp quần áo."},
            {"vi", "Khóa cửa.", "Hãy khóa cửa."}, {"vi", "Cho bác uống thuốc.", "Hãy cho bác uống thuốc."}, {"vi", "Cho bác uống thuốc chưa?", "Cho bác uống thuốc chưa?"},
            {"vi", "Cho bác ngồi dậy.", "Hãy 起こして cho bác."}, {"vi", "Có ai chưa ăn cơm không?", "Ai vẫn chưa ăn cơm?"}, {"vi", "Tôi mắc tè quá.", "Tôi muốn đi tiểu."},
            {"vi", "Bác buồn đi ngoài không?", "Bác có 便意 không?"}, {"vi", "Con mắc ị quá.", "Con có 便意."}, {"vi", "Bác mắc tiểu đường.", "Bác mắc tiểu đường."},
            {"vi", "Bác muốn tiểu.", "Bác muốn đi tiểu."}, {"vi", "Ba ngày rồi bác chưa đi nhẹ.", "Ba ngày rồi bác chưa tiểu."}, {"vi", "Bác đi tiêu mấy lần rồi?", "Bác đi ngoài bao nhiêu lần rồi?"},
            {"vi", "Tôi nói mấy lần rồi.", "Tôi nói mấy lần rồi."}, {"vi", "Đỡ lưng cho bác.", "Hãy 支えて lưng cho bác."}, {"vi", "Bác gọi em.", "Bác ấy gọi tên tôi."},
            {"vi", "Lau nhà chưa khô, coi chừng té.", "Sàn nhà chưa khô, cẩn thận kẻo trượt."}, {"vi", "Con bác Sơn năm nay học lớp mấy?", "Con của bác Sơn năm nay học lớp mấy?"}, {"vi", "bác có điện thoại", "có điện thoại gọi cho bác."},
            {"vi", "ba ngày rồi bác chưa đi ngoài", "ba ngày rồi bác chưa đi ngoài"}, {"vi", "bác nhổ ra đi ạ", "bác nhổ ra đi ạ"}, {"vi", "đeo tạp dề vào đi em", "em hãy đeo tạp dề vào"},
            {"vi", "vịn thanh này đứng lên nào", "hãy bám vào thanh này rồi đứng dậy"}, {"vi", "bà lạnh đắp thêm chăn", "bà lạnh đắp thêm chăn"}, {"vi", "bác nằm lệch rồi chỉnh lại", "bác nằm lệch rồi chỉnh lại"},
            {"vi", "nước nóng mở bên nào", "nước nóng mở bên nào"}, {"vi", "lau sàn chưa khô coi chừng trơn", "sàn nhà chưa khô, cẩn thận kẻo trượt"}, {"vi", "con chị lan năm nay học lớp mấy", "con chị lan năm nay học lớp mấy"},
            {"vi", "bác gọi em", "bác gọi em ạ?"}, {"vi", "bà lạnh lùng với em lắm", "bà ấy lạnh lùng với tôi lắm"}, {"vi", "cửa mở rồi vào đi em", "em hãy cửa mở rồi vào"},
            {"vi", "Bác vịn vai em đứng lên nhé.", "Bác hãy bám vào vai tôi rồi đứng dậy nhé."}, {"vi", "Bác nắm tay em đứng dậy nhé.", "Bác hãy nắm tay tôi rồi đứng dậy nhé."}, {"vi", "Chị Lan có điện thoại.", "Có điện thoại gọi cho chị Lan."},
            {"vi", "Chị có điện thoại không?", "Chị có điện thoại không?"}, {"vi", "Bác buồn đi cầu mà không đi được.", "Bác có 便意 mà không ra."}, {"vi", "mấy ngày rồi bác chưa tắm", "mấy ngày nay bác chưa tắm"},
            {"vi", "Bà lạnh lùng với em lắm.", "Bà ấy lạnh lùng với tôi lắm."}, {"vi", "Bác nhờ em chỉnh lại gối.", "Bác bảo tôi là hãy chỉnh lại gối giúp."}, {"vi", "chị mai đi làm chưa", "chị ngày mai đi làm chưa"},
            {"vi", "chị mai đi làm", "chị ngày mai đi làm"}, {"vi", "con cô mai học lớp mấy rồi", "con cô mai học lớp mấy rồi"}, {"vi", "Bao giờ xong thì gọi em nhé.", "Khi nào xong thì gọi em nhé."},
            {"vi", "bác lạnh chân lấy tất cho bác", "bác lạnh chân lấy tất cho bác"}, {"vi", "bác khát lấy nước cho bác", "bác khát lấy nước cho bác"}, {"vi", "bác nằm lệch chỉnh lại", "bác nằm lệch chỉnh lại"},
            {"vi", "gối lệch rồi chỉnh lại", "gối lệch rồi chỉnh lại"}, {"vi", "chăn rơi rồi đắp lại cho bác", "chăn bị rơi xuống đất rồi đắp lại cho bác"}, {"vi", "bác nóng tính lắm đừng cãi", "bác nóng tính lắm. Đừng cãi lại"},
            {"vi", "bà mệt bỏ ăn", "bà mệt bỏ ăn"}, {"vi", "bác đau kéo dài mấy ngày nay", "bác đau kéo dài mấy ngày nay"}, {"vi", "bà đau lấy tay ôm bụng", "bà đau lấy tay ôm bụng"},
            {"vi", "bác đau đầu lấy thuốc cho bác", "bác đau đầu lấy thuốc cho bác"},
            {"ne", "कसले हात धोएन?", "誰が हात नधोएको हो?"}, {"ne", "कसले औषधि खाएन, मलाई भन्नुहोस्।", "誰が औषधि नखाएको हो? मलाई भन्नुहोस्।"}, {"ne", "कसलाई पानी दिनुभएन?", "誰に पानी नदिएको हो?"},
            {"ne", "को आएन?", "誰がまだ नआएको हो?"}, {"ne", "आज को आएन?", "誰が आज नआएको हो?"}, {"ne", "को भोलि आउँदैन?", "誰が भोलि नआउने हो?"},
            {"ne", "को हिँड्न सक्दैन?", "誰が हिँड्न नसक्ने हो?"}, {"ne", "को यहाँ छैन?", "誰が यहाँ नभएको हो?"}, {"ne", "आज को छैन?", "誰が आज यहाँ नभएको हो?"},
            {"ne", "कसलाई थाहा छैन?", "誰が थाहा नपाएको हो?"}, {"ne", "कसको नाम छैन?", "誰の नाम यहाँ छैन?"}, {"ne", "कसलाई खाना चाहिँदैन?", "誰に खाना नचाहिने हो?"},
            {"ne", "कसलाई पानी दिन मिल्दैन?", "कसलाई पानी दिन हुँदैन?"}, {"ne", "को मिटिङमा आएको छैन?", "誰が मीटिङमा नआएको हो?"}, {"ne", "को अझै फर्केको छैन?", "誰がまだ नफर्केको हो?"},
            {"ne", "को घर गएको छैन?", "誰がまだ घर नगएको हो?"}, {"ne", "कसलाई ट्वाइलेट लगेको छैन?", "誰を ट्वाइलेटमा नलगेको हो?"}, {"ne", "कसलाई नुहाइदिएको छैन?", "誰がまだ नुहाएको छैन?"},
            {"ne", "कसलाई औषधि खुवाएको छैन?", "誰がまだ औषधि नखाएको हो?"}, {"ne", "कसलाई उठाएको छैन?", "誰を निद्राबाट नउठाएको हो?"}, {"ne", "कसले साँचो फर्काएको छैन?", "誰が चाबी नफर्काएको हो?"},
            {"ne", "कसले अनुमति लिएको छैन?", "誰が 許可 नलिएको हो?"}, {"ne", "कसलाई फोन गरेको छैन?", "誰に 電話 नगरेको हो?"}, {"ne", "कसले एक्सरे गरेको छैन?", "誰が एक्सरे नखिचेको हो?"},
            {"ne", "कसले भाँडा माझेको छैन?", "誰が भाँडा नधोएको हो?"}, {"ne", "कसले लुगा फेरेको छैन?", "誰が लुगा फेरेको छैन?"}, {"ne", "कसलाई निको भएको छैन?", "誰がまだ निको भएको छैन?"},
            {"ne", "कसलाई ज्वरो आएको छैन?", "誰が ज्वरो नआएको हो?"}, {"ne", "कसलाई औषधि दिएको छैन, लेख्नुहोस्।", "誰がまだ औषधि नपाएको हो? लेख्नुहोस्।"}, {"ne", "मैले कसलाई औषधि दिएको छैन?", "मैले 誰にまだ औषधि दिएको छैन?"},
            {"ne", "कसले लियो पेन?", "कसले लियो पेन?"}, {"ne", "कसैले पनि खाना खाएको छैन।", "誰も खाना खाएको छैन।"}, {"ne", "अझै कसैले पनि नुहाएको छैन।", "誰もまだ नुहाएको छैन।"},
            {"ne", "कसैले मलाई औषधि दिएको छैन।", "誰も मलाई औषधि दिएको छैन।"}, {"ne", "कसैलाई पनि खाना दिएको छैन।", "誰にもまだ खाना दिएको छैन।"}, {"ne", "कसैले काम सकेको छैन।", "誰も काम सकेको छैन।"},
            {"ne", "उहाँलाई कसैले भनेको छैन भने भन्नुहोस्।", "उहाँलाई कसैले भनेको छैन भने भन्नुहोस्।"}, {"ne", "कम्मल दिनुहोस्।", "कम्बल दिनुहोस्।"}, {"ne", "साँचो दिनुहोस्।", "चाबी दिनुहोस्।"},
            {"ne", "साँचो भन्नुहोस्।", "साँचो भन्नुहोस्।"}, {"ne", "एक्सरसाइज गर्नुहोस्।", "व्यायाम गर्नुहोस्।"}, {"ne", "मिटिङ सकियो।", "मीटिङ सकियो।"},
            {"ne", "कसले औषधि खाएको छैन, मलाई भन्नुहोस्।", "誰が औषधि नखाएको हो? मलाई भन्नुहोस्।"}, {"ne", "कसले नुहाउनुभएको छैन?", "誰がまだ नुहाएको छैन?"}, {"ne", "कसलाई औषधि दिएको छैन?", "誰がまだ औषधि नपाएको हो?"},
            {"ne", "कसले पनि खाएको छैन।", "誰も खाएको छैन।"}, {"ne", "कसले के खाएको छैन?", "कसले के खाएको छैन?"}, {"ne", "कोको आएका छैनन्?", "को-को आएका छैनन्?"},
            {"ne", "आज को आएको छैन, भन्नुहोस्।", "誰が आज नआएको हो? मलाई भन्नुहोस्।"}, {"ne", "को आएको छैन, भन्नुहोस्।", "誰がまだ नआएको हो? मलाई भन्नुहोस्।"}, {"ne", "को आएको छैन?", "誰がまだ नआएको हो?"},
            {"ne", "कसले सही गरेको छैन?", "誰が हस्ताक्षर नगरेको हो?"}, {"ne", "सही गर्न बिर्सनुभयो।", "हस्ताक्षर गर्न बिर्सनुभयो।"}, {"ne", "यहाँ सही गर्नुहोस्।", "यहाँ 署名 गर्नुहोस्।"},
            {"ne", "दुखे पनि खानुभयो।", "दुखेको भए पनि खानुभयो।"}, {"ne", "थाके पनि काम गर्नुपर्छ।", "थाके पनि काम गर्नुपर्छ।"}, {"ne", "मन नलागे पनि खानुहोस्।", "खान मन नलागे पनि खानुहोस्।"},
            {"ne", "भोक नलागे पनि खानुहोस्।", "भोक नलागे पनि खानुहोस्।"}, {"ne", "तपाईंको कुन हो?", "तपाईंको चाहिँ कुन हो?"}, {"ne", "यीमध्ये तपाईंको कुन हो?", "यीमध्ये तपाईंको कुनचाहिँ हो?"},
            {"ne", "तपाईंको चश्मा कुन हो?", "तपाईंको चश्मा कुनचाहिँ हो?"}, {"ne", "तपाईंको कोठा कुन हो?", "तपाईंको कोठा कुन हो?"}, {"ne", "राति निद्रा लाग्यो?", "राति राम्रो निद्रा लाग्यो?"},
            {"ne", "हिजो राति निद्रा लाग्यो?", "हिजो राति निद्रा लाग्यो?"}, {"ne", "तनाकाजीले मात्र खानुभयो।", "केवल तनाकाजीले खानुभयो।"}, {"ne", "उहाँले मात्र थाहा पाउनुभएन।", "उहाँले मात्र थाहा पाउनुभएन।"},
            {"ne", "मोरीजीले मलाई हिर्काउनुभयो।", "मोरीजीले 私を 叩きました।"}, {"ne", "भित्तामा काँटी हिर्काउनुभयो।", "भित्तामा काँटी हिर्काउनुभयो।"}, {"ne", "बिरामीले मलाई चिमोट्नुभयो।", "बिरामीले मलाई つねりました।"},
            {"ne", "उहाँले मलाई चिथोर्नुभयो।", "उहाँले मलाई 引っかきました।"}, {"ne", "तनाकाजीले मलाई धक्का दिनुभयो।", "तनाकाजीले मलाई धकेल्नुभयो।"}, {"ne", "ढोका धक्का दिनुहोस्।", "ढोका धक्का दिनुहोस्।"},
            {"ne", "आज नजान भन्नुभयो।", "आज जान हुँदैन भन्नुभयो।"}, {"ne", "नजानु भएको छ।", "नजानु भएको छ।"}, {"ne", "भाँजीले फोन गर्नुभयो।", "भान्जीले फोन गर्नुभयो।"},
            {"ne", "भाञ्जा आयो।", "भान्जा आयो।"}, {"ne", "म राजी छु।", "म सहमत छु।"}, {"ne", "उहाँ राजी हुनुभएन।", "उहाँ सहमत हुनुभएन।"},
            {"ne", "राजीखुशी छु।", "राजीखुशी छु।"}, {"ne", "नामजीलाई भन्नुहोस्।", "ナムさん लाई भन्नुहोस्।"}, {"ne", "मेरो नाम लेख्नुहोस्।", "मेरो नाम लेख्नुहोस्।"},
            {"ne", "माईजीले भन्नुभयो।", "माई जीले भन्नुभयो।"}, {"ne", "देवीजीको पूजा छ।", "देवीजीको पूजा छ।"}, {"ne", "झन्डै ढिलो भयो।", "ढिलो हुनै लागेको थियो।"},
            {"ne", "झन्डै लड्नुभयो।", "झन्डै लड्नुभयो।"}, {"ne", "कसले सुगर नापेको छैन, मलाई भन्नुहोस्।", "誰がまだ सुगर नापेको छैन? मलाई भन्नुहोस्।"}, {"ne", "कसले अझै ज्वरो नाप्नुभएको छैन?", "誰がまだ ज्वरो नापेको छैन?"},
            {"ne", "कसले खाएको छैन?", "誰が खाना नखाएको हो?"}, {"ne", "कसलाई पानी दिएको छैन, मलाई भन्नुहोस्।", "誰に पानी नदिएको हो? मलाई भन्नुहोस्।"}, {"ne", "कसले ज्याकेट लगाएको छैन?", "誰が ज्याकेट नलगाएको हो?"},
            {"ne", "कसले नाम लेखेको छैन, भन्नुहोस्।", "誰が नाम नलेखेको हो? मलाई भन्नुहोस्।"}, {"ne", "कसलाई बोलाएको छैन?", "誰を नबोलाएको हो?"}, {"ne", "कसले दाँत माझेको छैन, मलाई भन्नुहोस्।", "誰が 歯磨き नगरेको हो? मलाई भन्नुहोस्।"},
            {"ne", "कसले पैसा तिरेको छैन?", "誰が पैसा बुझाएको छैन?"}, {"ne", "कसले काम सकेको छैन?", "誰が काम नसिध्याएको हो?"}, {"ne", "कसले खाएको छैन भने मलाई भन्नुहोस्।", "誰が खाना खाएको छैन भने मलाई भन्नुहोस्।"},
            {"ne", "को अझै उठेको छैन?", "誰がまだ निद्राबाट नउठेको हो?"}, {"ne", "आज को काममा आएको छैन?", "誰が आज काममा नआएको हो?"}, {"ne", "आज को औषधि खाएको छैन।", "आज को औषधि खाएको छैन।"},
            {"ne", "कसको प्रेसर नापेको छैन?", "誰の अझै प्रेसर नापेको छैन?"}, {"ne", "कसलाई सुई दिएको छैन?", "誰にまだ सुई दिएको छैन?"}, {"ne", "उहाँले नर्सलाई हिर्काउनुभयो।", "उहाँले नर्सलाई 叩きました।"},
            {"ne", "बिरामीले सुई लगाउँदा मलाई हिर्काउनुभयो।", "बिरामीले सुई लगाउँदा मलाई हिर्काउनुभयो।"}, {"ne", "पानी मात्र पिउनुभएन।", "水だけ まだ पिउनुभएको छैन।"}, {"ne", "औषधि मात्र खानुभएको छैन।", "औषधि मात्र नखानुभएको छ।"},
            {"ne", "औषधि मात्र अझै खानुभएको छैन।", "औषधि मात्र अझै नखानुभएको छ।"}, {"ne", "औषधि मात्र खानुभएको छैन, खाना पनि खानुभयो।", "औषधि मात्र खानुभएको छैन, खाना पनि खानुभयो।"}, {"ne", "एक पटक मात्र खानुभएको छैन।", "एक पटक मात्र खानुभएको छैन।"},
            {"ne", "दूध मात्र पिउनुहुन्न।", "牛乳だけは पिउनुहुन्न।"}, {"ne", "इन्सुलिन मात्र लगाउनुभएको छैन।", "इन्सुलिन मात्र नलगाउनुभएको छ।"}, {"ne", "लुगा मात्र फेरेको छैन।", "लुगा मात्र नफेरेको छ।"},
            {"ne", "पानी मात्र पिउनुभयो।", "पानी मात्र पिउनुभयो।"}, {"ne", "उहाँले पानी मात्रै पिउनुभएको छैन।", "उहाँले 水だけ まだ पिउनुभएको छैन।"}, {"ne", "बाजेले भात मात्र खानुभएको छैन।", "बाजेले ご飯だけ नखानुभएको छ।"},
            {"ne", "उहाँले चिया मात्र पिउनुभएन।", "उहाँले お茶だけ まだ पिउनुभएको छैन।"}, {"ne", "हजुरआमाले माछा मात्र खानुभएको छैन।", "हजुरआमाले 魚だけ नखानुभएको छ।"}, {"ne", "बेलुकाको खाना मात्र खानुभएको छैन।", "夕食だけ नखानुभएको छ।"},
            {"ne", "नर्सले औषधि मात्र दिनुभएन।", "नर्सले 薬だけ まだ दिनुभएको छैन।"}, {"ne", "दुई नम्बर कोठालाई खाना मात्र दिएको छैन।", "दुई नम्बर कोठालाई 食事だけ まだ दिएको छैन।"}, {"ne", "उहाँले पानी मात्र पिउनुभएको छैन, चिया पनि पिउनुभयो।", "उहाँले पानी मात्र पिउनुभएको छैन, चिया पनि पिउनुभयो।"},
            {"ne", "औषधि कति वटा खाने?", "औषधि कति चक्की खाने?"}, {"ne", "सुत्ने बेलाको औषधि खानुभयो?", "寝る前の薬 खानुभयो?"}, {"ne", "सुत्ने बेलामा औषधि खानुहोस्।", "सुत्ने बेलामा औषधि खानुहोस्।"},
            {"ne", "टावल पट्याएँ।", "タオル पट्याएँ।"}, {"ne", "दुई घण्टामा एक पटक कोल्टे फेरिदिनुहोस्।", "दुई घण्टामा एक पटक 体位変換 गरिदिनुहोस्।"}, {"ne", "चेन लगाइदिनुहोस्।", "ファスナー माथि तानिदिनुहोस्।"},
            {"ne", "टाँक लगाइदिनुहोस्।", "ボタンを留めて दिनुहोस्।"}, {"ne", "बटन थिच्नुहोस्।", "बटन थिच्नुहोस्।"}, {"ne", "तार निकाल्नुहोस्।", "प्लग निकाल्नुहोस्।"},
            {"ne", "चार्जरको तार कहाँ छ?", "चार्जरको तार कहाँ छ?"}, {"ne", "उहाँले आफैँ सुई निकाल्नुभयो।", "उहाँले आफैँ सुई झिक्नुभयो।"}, {"ne", "तातो पानीले सेकिदिनुहोस्।", "温罨法 गरिदिनुहोस्।"},
            {"ne", "खाएको सबै उल्टी भयो।", "खाएको सबै बान्ता गर्नुभयो।"}, {"ne", "कनेर पनि आएन।", "いきんでも दिसा आएन।"}, {"ne", "धेरै पादिरहनुभएको छ।", "धेरै おなら गरिरहनुभएको छ।"},
            {"ne", "कोपरा खन्याइदिनुहोस्।", "कोपराको 中身 फालिदिनुहोस्।"}, {"ne", "पाइन्टमै भयो।", "पाइन्टमै 失禁 भयो।"}, {"ne", "ढाड चिलायो, कन्याइदिनुहोस्।", "ढाड かゆい छ, 掻いて दिनुहोस्।"},
            {"ne", "सास फेर्दा घ्यारघ्यार आउँछ।", "सास फेर्दा ゼーゼー आवाज आउँछ।"}, {"ne", "रिंगटा लाग्यो, सुताइदिनुहोस्।", "रिंगटा लाग्यो। उहाँलाई 寝かせて दिनुहोस्।"}, {"ne", "उहाँलाई सुताइदिनुहोस्।", "उहाँलाई 寝かせて दिनुहोस्।"},
            {"ne", "मुखमा भात राखिराख्नुहुन्छ, निल्नुहुन्न।", "मुखमा भात राखिराख्नुहुन्छ, तर निल्नुहुन्न।"}, {"ne", "तनाकाजी बोल्नुहुन्न।", "तनाकाजीले बोल्नुहुन्न।"}, {"ne", "गुलियो खान मन लाग्छ रे।", "गुलियो खान मन छ रे।"},
            {"ne", "भाँडा उठाइदिनुहोस्।", "भाँडाहरू हटाइदिनुहोस्।"}, {"ne", "एउटा गोली कम छ।", "औषधि एउटा चक्की कम छ।"}, {"ne", "औषधि साटियो।", "औषधि 取り違え भयो।"},
            {"ne", "कान कोट्याइदिनुहोस्।", "कान सफा गरिदिनुहोस्।"}, {"ne", "दुखेको हातबाट पहिले लगाइदिनुहोस्।", "लुगा लगाउँदा दुखेको हातबाट पहिले लगाइदिनुहोस्।"}, {"ne", "निको हातबाट पहिले फुकाल्नुहोस्।", "लुगा फुकाल्दा 痛くない方 को हातबाट पहिले फुकाल्नुहोस्।"},
            {"ne", "उता फर्किनुहोस्।", "反対側を向いて दिनुहोस्।"}, {"ne", "राम्रोसँग समात्नुहोस्।", "राम्रोसँग つかまって ください।"}, {"ne", "देब्रेतिर जानुहोस्।", "बायाँतिर जानुहोस्।"},
            {"ne", "देब्रे आँखामा औषधि हाल्नुहोस्।", "बायाँ आँखामा औषधि हाल्नुहोस्।"}, {"ne", "देब्रेतिर फर्केर सुत्नुहोस्।", "बायाँतिर फर्केर सुत्नुहोस्।"}, {"ne", "दाहिनेतिर जानुहोस्।", "दाहिनेतिर जानुहोस्।"},
            {"ne", "औषधि गलत मान्छेलाई दिइयो।", "औषधि 間違えて अर्कै मान्छेलाई दिइयो।"}, {"ne", "मुख आँ गर्नुहोस्।", "मुख ठूलो खोल्नुहोस्।"}, {"ne", "घुटुक्क निल्नुहोस्।", "ごくんと निल्नुहोस्।"},
            {"ne", "पानी सर्कियो।", "水でむせ गर्नुभयो।"}, {"ne", "पिसाबको पाइप लगाइदिनुहोस्।", "尿道カテーテル लगाइदिनुहोस्।"}, {"ne", "जीउ चिलायो।", "जीउ かゆい छ।"},
            {"ne", "ढोका लगाउनुहोस्।", "ढोका बन्द गर्नुहोस्।"}, {"ne", "बत्ती लगाउनुहोस्।", "बत्ती लगाउनुहोस्।"}, {"ne", "हजुरबुबाले मलाई हान्नुभयो।", "हजुरबुबाले मलाई कुट्नुभयो।"},
            {"ne", "हजुरबुबाले मेरो हात टोक्नुभयो।", "हजुरबुबाले मेरो हात 噛みつき गर्नुभयो।"}, {"ne", "हजुरबुबाले मलाई चिथोर्नुभयो।", "हजुरबुबाले मलाई 引っかきました।"}, {"ne", "हजुरबुबाले मेरो कपाल तान्नुभयो।", "हजुरबुबाले मेरो कपाल जोडले तान्नुभयो।"},
            {"ne", "हजुरबुबाले मलाई सामान फ्याँक्नुभयो।", "हजुरबुबाले मतिर सामान फ्याँक्नुभयो।"}, {"ne", "हजुरबुबाले मलाई कोठाबाट निकाल्नुभयो।", "हजुरबुबाले मलाई कोठाबाट 追い出し गर्नुभयो।"}, {"ne", "हजुरबुबाले मलाई छोरी ठान्नुभयो।", "हजुरबुबाले मलाई छोरी भनेर 勘違い गर्नुभयो।"},
            {"ne", "औषधि गनेर हेर्नुहोस्।", "औषधिको संख्या गन्नुहोस्।"}, {"ne", "सेतो औषधि कुन हो?", "सेतो रङको औषधि कुन हो?"}, {"ne", "उठेर बस्नुहोस्।", "体を起こして बस्नुहोस्।"},
            {"ne", "सीधा बस्नुहोस्।", "ढाड सीधा गरेर बस्नुहोस्।"}, {"ne", "पछाडि आड लिनुहोस्।", "背もたれ मा आड लिनुहोस्।"}, {"ne", "मुन्टो उठाउनुहोस्।", "टाउको उठाउनुहोस्।"},
            {"ne", "दिसा गर्न जोर लगाउनुहोस्।", "いきんで दिसा गर्नुहोस्।"}, {"ne", "भोलि को आउँछ?", "भोलि 誰が आउँछ?"}, {"ne", "भोलि को को आउँछ?", "भोलि 誰が आउँछ?"},
            {"ne", "हिजो को आयो?", "हिजो 誰が आयो?"}, {"ne", "भोलि को काम गर्छ?", "भोलि 誰が काम गर्छ?"}, {"ne", "भोलि को छ?", "भोलि 誰が छ?"},
            {"ne", "राति को बस्छ?", "राति 誰が 泊まり?"}, {"ne", "हिजो राति को बस्यो?", "हिजो राति 誰が 泊まり?"}, {"ne", "भोलि को बिदा हो?", "भोलि 誰が बिदा हो?"},
            {"ne", "हिजो को काम सकियो।", "हिजोको काम सकियो।"}, {"ne", "आज को खाना पकाउँछ?", "आज को खाना पकाउँछ?"}, {"ne", "दाँत माझिदिनुभयो?", "तपाईंले दाँत माझिदिनुभयो?"},
            {"ne", "मेरो दाँत माझिदिनुभयो?", "मेरो दाँत माझिदिनुभयो?"}, {"ne", "हजुरबुबाको कपाल कोरिदिनुभयो?", "तपाईंले हजुरबुबाको कपाल कोरिदिनुभयो?"}, {"ne", "दाह्री काटिदिनुभयो?", "दाह्री काट्नुभयो?"},
            {"ne", "तन्ना फेरिदिनुभयो?", "तन्ना फेर्नुभयो?"}, {"ne", "खाना खुवाइदिनुहोस्।", "खाना 食べさせて दिनुहोस्।"}, {"ne", "औषधि खुवाइदिनुहोस्।", "औषधि खुवाइदिनुहोस्।"},
            {"ne", "शौचालय लगिदिनुभयो?", "トイレに連れて行って दिनुभयो?"}, {"ne", "मुख धोइदिनुहोस्।", "अनुहार धोइदिनुहोस्।"}, {"ne", "हात मुख धुनुहोस्।", "हातमुख धुनुहोस्।"},
            {"ne", "मुख धोएर कुल्ला गर्नुहोस्।", "मुख धोएर कुल्ला गर्नुहोस्।"}, {"ne", "उता फर्कनुहोस्।", "反対側を向いて दिनुहोस्।"}, {"ne", "मतिर फर्किनुहोस्।", "私の方を向いて दिनुहोस्।"},
            {"ne", "झ्यालतिर फर्किनुहोस्।", "झ्यालतिर मुख फर्काउनुहोस्।"}, {"ne", "मुन्टो यता फर्काउनुहोस्।", "टाउको こちら फर्काउनुहोस्।"}, {"ne", "यहाँ टेक्नुहोस्।", "यहाँ 手をついて ください।"},
            {"ne", "दुवै हात यहाँ टेक्नुहोस्।", "यहाँ 両手をついて ください।"}, {"ne", "लौरो टेकेर हिँड्नुहोस्।", "लौरो टेकेर हिँड्नुहोस्।"}, {"ne", "डन्डी राम्रोसँग समात्नुहोस्।", "手すり राम्रोसँग つかまって ください।"},
            {"ne", "गोली भाँचेर दिनुहोस्।", "औषधि 半分に割って दिनुहोस्।"}, {"ne", "एक दुई तीन उठौँ", "いち、に、さん, उठौँ"}, {"ne", "को भोलि बिदा हो", "भोलि 誰が बिदा हो?"},
            {"ne", "टाउको उता फर्काउनुहोस्।", "टाउको 反対側 फर्काउनुहोस्।"}, {"ne", "लौरो यहाँ टेक्नुहोस्।", "लौरो यहाँ टेक्नुहोस्।"}, {"ne", "एक दुई तीन बसौँ", "いち、に、さん, 座りましょう"},
            {"ne", "एक, दुई, तीन, उचालौँ।", "いち、に、さん, 持ち上げましょう।"}, {"ne", "मलाई राम्रोसँग समात्नुहोस्।", "私に राम्रोसँग つかまって ください।"}, {"ne", "मेरो काँध समातेर उठ्नुहोस्।", "私の肩につかまって उठ्नुहोस्।"},
            {"ne", "उहाँले मेरो हात समातेर रुनुभयो।", "उहाँले मेरो हात समातेर रुनुभयो।"}, {"ne", "उहाँलाई भित्तातिर फर्काउनुहोस्।", "उहाँको 体を壁の方に向けて ください।"}, {"ne", "मलाई भित्तातिर फर्काउनुहोस्।", "मलाई भित्तातिर फर्काउनुहोस्।"},
            {"ne", "कुर्सी यता फर्काउनुहोस्।", "कुर्सी यता फर्काउनुहोस्।"},
            {"ne", "निवृत्तिभरणको पैसा तिर्नुपर्छ?", "पेन्सनको पैसा तिर्नुपर्छ?"}, {"ne", "परीक्षणकाल कति महिनाको हो?", "試用期間 कति महिनाको हो?"}, {"ne", "म अहिले परीक्षणकालमा छु।", "म अहिले 試用期間 मा छु।"},
            {"ne", "पालो बुझाउने समय कति बजे हो?", "申し送りの समय कति बजे हो?"}, {"ne", "मेरा दुई जना आश्रित छन्।", "मेरा दुई जना 扶養家族 छन्।"}, {"ne", "आश्रितको फारम भर्नुहोस्।", "扶養家族 को फारम भर्नुहोस्।"},
            {"ne", "म विशेष सीपको भिसामा छु।", "म 特定技能 को भिसामा छु।"}, {"ne", "तलबी बिदा कति दिन बाँकी छ?", "有給 कति दिन बाँकी छ?"}, {"ne", "आज बिरामी बिदा लिन्छु।", "आज 病欠 लिन्छु।"},
            {"ne", "ठेगाना दर्ता गर्नुहोस्।", "ठेगानाको दर्ता गर्नुहोस्।"}, {"ne", "काममा मलाई हेप्छन्।", "काममा मलाई सताउँछन्।"}, {"ne", "दसैंमा घर जान्छु।", "ダサイン祭 मा घर जान्छु।"},
            {"ne", "दशैँको बिदा कहिले हो?", "ダサイン祭 को बिदा कहिले हो?"}, {"ne", "महिनावारीले पेट दुख्यो।", "生理 ले पेट दुख्यो।"}, {"ne", "आज महिनावारी भयो।", "आज 生理 भयो।"},
            {"ne", "कम्मरको पेटी लगाउनुहोस्।", "腰ベルト लगाउनुहोस्।"}, {"ne", "दलाललाई पैसा तिरेँ।", "ブローカー लाई पैसा तिरेँ।"}, {"ne", "दलालमार्फत आएँ।", "ブローカー मार्फत आएँ।"},
            {"ne", "म प्राविधिक प्रशिक्षार्थी हुँ।", "म 技能実習生 हुँ।"}, {"ne", "बल्ने फोहोर कुन बार फाल्ने?", "बल्ने फोहोर 何曜日 फाल्ने?"}, {"ne", "तपाईंको बिदा कुन बार हो?", "तपाईंको बिदा 何曜日 हो?"},
            {"ne", "आज कुन फोहोर फाल्ने दिन हो?", "आज कुन फोहोर फाल्ने?"}, {"ne", "परिचयपत्र घरमा छुट्यो।", "परिचयपत्र घरमा बिर्सेर आएँ।"}, {"ne", "मोबाइल घरमा छुट्यो।", "मोबाइल घरमा बिर्सेर आएँ।"},
            {"ne", "बस छुट्यो।", "बस छुट्यो।"}, {"ne", "मलाई फोहोर छुट्याउन आउँदैन।", "मलाई फोहोर छुट्याउने तरिका थाहा छैन।"}, {"ne", "मलाई गाडी चलाउन आउँदैन।", "मलाई गाडी चलाउने तरिका थाहा छैन।"},
            {"ne", "मलाई पकाउन आउँछ।", "मलाई पकाउने तरिका थाहा छ।"}, {"ne", "ऊ मलाई भेट्न आउँदैन।", "ऊ मलाई भेट्न आउँदैन।"}, {"ne", "श्रीमती सुत्केरी हुने बेला भयो।", "श्रीमती बच्चा जन्माउने बेला भयो।"},
            {"ne", "उहाँ अर्को महिना सुत्केरी हुनुहुन्छ।", "उहाँ अर्को महिना बच्चा जन्माउनुहुन्छ।"}, {"ne", "दिदी हिजो सुत्केरी हुनुभयो।", "दिदी हिजो बच्चा जन्माउनुभयो।"}, {"ne", "सुत्केरी महिलालाई तातो खाना दिनुहोस्।", "सुत्केरी महिलालाई तातो खाना दिनुहोस्।"},
            {"ne", "RNA आश्रित RNA पोलिमरेज।", "RNA आश्रित RNA पोलिमरेज।"}, {"ne", "तिहारमा घर जान्छु।", "ティハール祭 मा घर जान्छु।"}, {"ne", "मेरा तीन जना आश्रित परिवार छन्।", "मेरा तीन जना 扶養家族 परिवार छन्।"},
            {"vi", "Bạn em sắp về nước.", "Bạn của em sắp về nước."}, {"vi", "Bạn em gái ở đâu?", "Bạn của em gái ở đâu?"}, {"vi", "Em đóng nenkin rồi.", "Em đã đóng lương hưu rồi."},
            {"vi", "Em hỏi nghiệp đoàn rồi.", "Em hỏi 組合 rồi."}, {"vi", "Mai em lên cục xuất nhập cảnh.", "Ngày mai em lên 入管."}, {"vi", "Em là thực tập sinh.", "Em là thực tập sinh kỹ năng."},
            {"vi", "Tháng sau em xin nghỉ việc.", "Tháng sau em xin thôi việc."}, {"vi", "Em xin nghỉ việc ba ngày.", "Em xin nghỉ việc ba ngày."}, {"vi", "Em gửi tiền về nhà mỗi tháng.", "Em gửi tiền về cho gia đình mỗi tháng."},
            {"vi", "Anh ấy đi làm chui.", "Anh ấy lao động bất hợp pháp."}, {"vi", "Tết năm nay em không về.", "Tết Nguyên đán năm nay em không về."}, {"vi", "Tết Trung thu có bánh.", "Tết Trung thu có bánh."},
            {"vi", "Tết tóc cho bà nhé.", "Tết tóc cho bà nhé."}, {"vi", "Tiền thưởng được mấy man?", "Tiền thưởng được mấy vạn yên?"}, {"vi", "Mỗi người vài sen.", "Mỗi người vài nghìn yên."},
            {"ne", "यहाँको ज्याला कति हो?", "यहाँको पारिश्रमिक कति हो?"}, {"ne", "ज्यालामा गल्ती छ।", "पारिश्रमिकमा गल्ती छ।"}, {"ne", "ज्यालादारी काम गर्छु।", "ज्यालादारी काम गर्छु।"},
        };
        for (String[] p : source) eq(p[0].equals("ja") ? SourceWords.ja(p[1]) : p[0].equals("ne") ? SourceWords.ne(p[1]) : SourceWords.vi(p[1]), p[2], "source " + p[0] + " " + p[1]);
        // what one does to oneself, asked for; carrying something away is told
        String[][] oneself = {
            {"Bà súc miệng đi ạ.", "Bà hãy súc miệng đi ạ."}, {"Bác nằm nghỉ đi ạ.", "Bác hãy nằm nghỉ đi ạ."}, {"Bác thở sâu đi ạ.", "Bác hãy thở sâu đi ạ."}, {"Bà cắt móng tay đi ạ.", "Bà hãy cắt móng tay đi ạ."},
            {"Bác mang cơm đi rồi.", "Bác mang cơm đi rồi."}, {"Bác mang cơm đi ạ.", "Bác mang cơm đi ạ."}, {"Bà lấy khăn đi đâu ạ?", "Bà lấy khăn đi đâu ạ?"}, {"Bác ăn cơm đi làm.", "Bác ăn cơm đi làm."}, {"Anh tra giờ tàu giúp em nhé.", "Anh hãy tra giờ tàu nhé."},
        };
        for (String[] p : oneself) eq(ViRequests.rewrite(p[0]), p[1], "oneself " + p[0]);
        // may I ...?, something is needed now
        String[][] may = {
            {"यहाँ बसे हुन्छ?", "यहाँ बस्न मिल्छ?"}, {"झ्याल खोले हुन्छ कि?", "झ्याल खोल्न मिल्छ कि?"}, {"यहाँ बसे पनि हुन्छ?", "यहाँ बसे पनि हुन्छ?"}, {"यहाँ बसे हुन्छ।", "यहाँ बसे पनि हुन्छ।"},
            {"कति बजे आए हुन्छ?", "कति बजे आउँदा हुन्छ?"}, {"यो कहाँ राखे हुन्छ?", "यो कहाँ राख्नु पर्छ?"}, {"के गरे हुन्छ?", "के गरे हुन्छ?"}, {"मैले के गरे हुन्छ?", "मैले के गर्नु पर्छ?"},
            {"मलाई पानी चाहियो।", "मलाई पानी चाहिन्छ।"}, {"हिजो पानी चाहियो।", "हिजो पानी चाहियो।"}, {"पानी चाहियो भने भन्नुहोस्।", "पानी चाहियो भने भन्नुहोस्।"},
        };
        for (String[] p : may) eq(NeRequests.rewrite(p[0]), p[1], "may I " + p[0]);
        // may, need not, must not (yet, today): read as "must", as what will happen or as what has happened
        for (String[] p : new String[][]{
            {"यहाँ बस्न हुन्छ?", "यहाँ बस्न मिल्छ?"}, {"म भोलि आउन हुन्छ?", "म भोलि आउन मिल्छ?"}, {"झ्याल खोल्न हुन्छ।", "झ्याल खोले पनि हुन्छ।"}, {"आज नगए हुन्छ।", "आज नगए पनि हुन्छ।"}, {"अब घर गए हुन्छ है।", "अब घर गए पनि हुन्छ है।"},
            {"कति बजे आउन हुन्छ?", "कति बजे आउँदा हुन्छ?"}, {"झोला कहाँ राख्न हुन्छ?", "झोला कहाँ राख्नु पर्छ?"}, {"म के खान हुन्छ?", "म के खान हुन्छ?"}, {"उहाँलाई पानी दिन हुन्छ?", "उहाँलाई पानी दिन मिल्छ?"}, {"यो औषधि दिन हुन्छ।", "यो औषधि दिए पनि हुन्छ।"},
            {"कति दिन हुन्छ?", "कति दिन हुन्छ?"}, {"दुई दिन हुन्छ।", "दुई दिन हुन्छ।"}, {"दुई चक्की खाए हुन्छ।", "दुई चक्की खाए हुन्छ।"}, {"औषधि रोक्न हुन्छ।", "औषधि रोके पनि हुन्छ।"}, {"खुट्टा तन्काउन हुन्छ?", "खुट्टा तन्काउन मिल्छ?"}, {"अब ओछ्यानबाट ओर्लन हुन्छ।", "अब ओछ्यानबाट ओर्ले पनि हुन्छ।"},
            {"रुन हुन्छ, केही छैन।", "रोए पनि हुन्छ, केही छैन।"}, {"यो काम कठिन हुन्छ।", "यो काम कठिन हुन्छ।"}, {"भरे हुन्छ।", "भरे हुन्छ।"}, {"कम्पनीलाई बुझाए हुन्छ है?", "कम्पनीलाई बुझाए हुन्छ है?"}, {"अब गए हुन्छ है।", "अब गए पनि हुन्छ है।"}, {"त्यसो भने हुन्छ।", "त्यसो भने हुन्छ।"}, {"झ्याल खोले पनि हुन्छ।", "झ्याल खोले पनि हुन्छ।"}, {"खाना खानुभए हुन्छ।", "खाना खानुभए हुन्छ।"}})
            eq(NeRequests.rewrite(p[0]), p[1], "allowed " + p[0]);
        for (String[] p : new String[][]{
            {"Mở cửa sổ được ạ.", "Mở cửa sổ cũng được ạ."}, {"Đến muộn được nhé.", "Đến muộn cũng được nhé."}, {"Đi dép được ạ.", "Đi dép cũng được ạ."}, {"Đi được ạ.", "Đi được ạ."}, {"Gọi em lúc nào được ạ.", "Gọi em lúc nào được ạ."},
            {"Bác về được rồi ạ.", "Bác có thể về rồi ạ."}, {"Mọi người về được rồi.", "Mọi người có thể về rồi."}, {"Ông ăn được rồi ạ.", "Ông ăn được rồi ạ."},
            {"Bác chưa được về.", "Bác chưa được phép về."}, {"Bà chưa được tắm.", "Bà chưa được tắm."}, {"Bà chưa được tắm đâu ạ.", "Bà chưa được phép tắm đâu ạ."}, {"Ba ngày rồi bà chưa được tắm.", "Ba ngày rồi bà chưa được tắm."},
            {"Hôm nay bà không được ăn gì.", "Bà không được ăn gì hôm nay đâu ạ."}, {"Hôm nay em không được nghỉ.", "Em không được nghỉ hôm nay."}, {"Hôm nay bà không được khỏe.", "Hôm nay bà không được khỏe."},
            {"Về được rồi ạ.", "Bác có thể về rồi ạ."}, {"Bà mặc áo ấm vào kẻo lạnh.", "Bà hãy mặc áo ấm vào để không bị lạnh."}, {"Bà đi tất vào cho ấm.", "Bà hãy đi tất vào cho ấm."}, {"Bà mặc áo ấm cho cháu.", "Bà mặc áo ấm cho cháu."},
            {"Hôm nay bác không được đi ngoài.", "Hôm nay bác không được đi ngoài."}, {"Hôm nay bà không được tắm à?", "Hôm nay bà không được tắm à?"}})
            eq(SourceWords.vi(p[0]), p[1], "allowed " + p[0]);
        // かむ in hiragana is to bite or to chew, not to blow the nose, to grab, to be shy
        for (String[] p : new String[][]{
            {"よくかんで食べてください。", "よく噛んで食べてください。"}, {"かまないで飲んでください。", "噛まないで飲んでください。"}, {"利用者さんに手をかまれました。", "利用者さんに手を噛まれました。"}, {"硬くてかめません。", "硬くて噛めません。"},
            {"入れ歯が合わなくてかみにくいです。", "入れ歯が合わなくて噛みにくいです。"}, {"かむと歯が痛いです。", "噛むと歯が痛いです。"}, {"何でもかめますか。", "何でも噛めますか。"}, {"舌をかんだ。", "舌を噛んだ。"},
            {"ティッシュで鼻をかんでください。", "ティッシュで鼻をかんでください。"}, {"鼻をかみますか。", "鼻をかみますか。"}, {"はにかんで笑いました。", "はにかんで笑いました。"}, {"手をつかんでください。", "手をつかんでください。"}, {"しゃがんでください。", "しゃがんでください。"},
            {"座ってもかまいません。", "座ってもかまいません。"}, {"それでもかまない。", "それでもかまない。"}, {"人目もかまわず泣きました。", "人目もかまわず泣きました。"}, {"かみを切りに行きます。", "かみを切りに行きます。"}, {"確かめてください。", "確かめてください。"},
            {"行くかもう少し待ちます。", "行くかもう少し待ちます。"}, {"何かまだありますか。", "何かまだありますか。"}, {"手すりにつかまってください。", "手すりにつかまってください。"}})
            eq(JaNormalizer.modernize(p[0]), p[1], "bite " + p[0]);
        // Vietnamese: what the listener may do was read as "I may" and as "no need to"
        for (String[] p : new String[][]{
            {"上着を脱いでもかまいません。", "上着を脱いでもいいですよ。"}, {"マスクを外しても大丈夫だよ。", "マスクを外してもいいよ。"}, {"マスクを外しても大丈夫ですか。", "マスクを外しても大丈夫ですか。"}, {"薬をやめても大丈夫です。", "薬を中止してもいいですよ。"},
            {"リハビリをやめてもかまいません。", "リハビリを中止してもいいですよ。"}, {"仕事を休んでも大丈夫ですよ。", "仕事を休んでもいいですよ。"}, {"帰ってもいいです。", "帰ってもいいですよ。"}, {"帰ってもいいですか。", "帰ってもいいですか。"},
            {"食べなくてもいいです。", "食べなくてもいいです。"}, {"とってもいいです。", "とってもいいです。"}, {"私は床で寝てもいいです。", "私は床で寝てもいいです。"}, {"明日でもいいです。", "明日でもいいです。"}, {"少し遠くてもいいです。", "少し遠くてもいいです。"},
            {"休んでもいいですよ。", "休んでもかまいませんよ。"}, {"部屋で休んでもいいですよ。", "部屋で休んでもいいですよ。"}, {"お風呂に入ってもいいですよ。", "お風呂に入ってもかまいませんよ。"}, {"10分くらい遅れても大丈夫です。", "10分くらい遅れて来ても大丈夫です。"},
            {"返事が遅れても大丈夫です。", "返事が遅れても大丈夫です。"}, {"歳を取っても大丈夫です。", "歳を取っても大丈夫です。"}, {"座ってもかまいません。", "座ってもかまいません。"},
            // a fall or an untouched meal with nobody named: "Tôi" (I fell) without 本人が
            {"廊下で転んで、膝を擦りむきました。", "利用者さんが廊下で転んで、膝を擦りむきました。"}, {"昨日の夜、トイレで転びました。", "昨日の夜、利用者さんがトイレで転びました。"}, {"夜中にベッドから落ちていました。", "利用者さんが夜中にベッドから落ちていました。"},
            {"昼ご飯はほとんど手をつけていません。", "利用者さんが昼ご飯はほとんど手をつけていません。"}, {"私が廊下で転んでしまいました。", "私が廊下で転んでしまいました。"}, {"田中さんがベッドから落ちました。", "田中さんがベッドから落ちました。"},
            {"薬がベッドから落ちていました。", "薬がベッドから落ちていました。"}, {"転んだら、無理に起こさないでください。", "転んだら、無理に起こさないでください。"}, {"この仕事には、まだ手をつけていません。", "この仕事には、まだ手をつけていません。"},
            {"芝生で寝転んで読みました。", "芝生で寝転んで読みました。"}, {"実は職場で転倒しまして。", "実は職場で転倒しまして。"}, {"転んだことはありますか？", "転んだことはありますか？"},
            {"同じことを何度も聞いてきますが、怒らないでください。", "利用者さんが同じことを何度も聞いてきますが、怒らないでください。"}, {"着替えは自分でできるので、見守ってください。", "利用者さんが着替えは自分でできるので、見守ってください。"},
            {"散歩の途中で疲れたら、車いすに乗せてください。", "利用者さんが散歩の途中で疲れたら、車いすに乗せてください。"}, {"夕食は半分食べました。", "利用者さんが夕食は半分食べました。"},
            {"そこは自分で調節できるので便利です。", "そこは自分で調節できるので便利です。"}, {"私が何度も聞いてしまいました。", "私が何度も聞いてしまいました。"}, {"疲れたら休んでください。", "疲れたら休んでください。"},
            // 一回一個まで: "once at most"
            {"坐薬は、一回一個までです。", "坐薬は、一回に一個だけ使います。"}, {"この薬は1回1錠までです。", "この薬は1回に1錠だけ使います。"}, {"一日三回までです。", "一日三回までです。"},
            // 右目だけで、左目にはささないで: reversed; 酸素は二リットルで流して: "every 2 litres"; who in what is told of the one in care
            // 呼んでも目を開けない: "call me"; 6時間あけないと次を飲めません: garbled
            {"呼んでも目を開けないので、すぐ救急車を呼んでください。", "声をかけても目を開けないので、すぐ救急車を呼んでください。"}, {"痛み止めは6時間あけないと次を飲めません。", "痛み止めは6時間あけてから次を飲みます。"},
            {"六時間あけないと、次は飲めません。", "六時間あけてから次を飲みます。"}, {"予約をあけないと入れません。", "予約をあけないと入れません。"},
            {"目薬は右目だけで、左目にはささないでください。", "目薬は右目だけです。左目にはささないでください。"}, {"この仕事は私だけで、なんとかなります。", "この仕事は私だけで、なんとかなります。"},
            {"酸素は二リットルで流しています。", "酸素の流量は毎分二リットルです。"}, {"酸素を3リットルにしてください。", "酸素の流量は毎分3リットルにしてください。"}, {"酸素は毎分二リットルです。", "酸素は毎分二リットルです。"},
            {"今日はお風呂に入らず、体を拭くだけにしました。", "利用者さんが今日はお風呂に入らず、体を拭くだけにしました。"}, {"お昼の体操には参加しませんでした。", "利用者さんがお昼の体操には参加しませんでした。"},
            {"歯みがきのあと、うがいはできませんでした。", "歯みがきのあと、利用者さんがうがいはできませんでした。"}, {"先生から、来週まで入浴は控えるように言われました。", "先生から、利用者さんが来週まで入浴は控えるように言われました。"},
            {"息が苦しいと言ったら、すぐに私を呼んでください。", "利用者さんが息が苦しいと言ったら、すぐに私を呼んでください。"}, {"胸が痛いと言えば、看護師を呼んでください。", "利用者さんが胸が痛いと言えば、看護師を呼んでください。"}, {"私が息が苦しいと言ったら、どうしますか。", "私が息が苦しいと言ったら、どうしますか。"}, {"田中さんが、苦しいと言ったら、呼んでください。", "田中さんが、苦しいと言ったら、呼んでください。"}, {"朝の薬は飲みましたか。", "朝の薬は飲みましたか。"}, {"夜の薬は飲んだの？", "夜の薬は飲んだの？"},
            {"柵を外そうとするので、目を離さないでください。", "利用者さんが柵を外そうとするので、目を離さないでください。"}, {"自分でスプーンを持てるので、全部は手伝わないでください。", "利用者さんが自分でスプーンを持てるので、全部は手伝わないでください。"},
            {"玄関から外に出ようとするので、気をつけてください。", "利用者さんが玄関から外に出ようとするので、気をつけてください。"}, {"入れ歯を外したまま寝てしまったので、明日の朝つけてください。", "利用者さんが入れ歯を外したまま寝てしまったので、明日の朝つけてください。"}, {"私は外に出ようとしたら、雨が降ってきました。", "私は外に出ようとしたら、雨が降ってきました。"},
            {"寒いと言うので、エアコンを一度上げました。", "寒いと言うので、エアコンの温度を1度上げました。"}, {"エアコンを一度つけました。", "エアコンを一度つけました。"},
            {"寝る前の薬は、もう飲みました。", "利用者さんが寝る前の薬は、もう飲みました。"}, {"私は朝の薬はもう飲みました。", "私は朝の薬はもう飲みました。"},
            {"財布を盗まれたと言っていますが、引き出しの中にありました。", "利用者さんが財布を盗まれたと言っていますが、引き出しの中にありました。"}, {"私は体操には参加しませんでした。", "私は体操には参加しませんでした。"}})
            eq(JaRequests.forVietnamese(p[0]), p[1], "allowed " + p[0]);
        // an entry of the built-in glossary that the model is better off without is no hint; an entry of the user is
        String[][] skip = {
            {"ja", "ne", "誤嚥", "खाना वा पानी श्वासनलीमा जानु", "誤嚥に注意してください。", ""}, {"ja", "ne", "ボタン", "टाँक", "赤いボタンを押してください。", ""}, {"ja", "ne", "ボタン", "टाँक", "シャツのボタンが取れました。", "ボタン=टाँक"},
            {"ja", "ne", "お熱", "ज्वरो", "お熱いのでお気をつけください。", ""}, {"ja", "ne", "お熱", "ज्वरो", "お熱を測りますね。", "お熱=ज्वरो"}, {"ja", "ne", "ぐるぐる", "रिंगटा लागेर घुमेजस्तो", "腕をぐるぐる回しましょう。", ""},
            {"ja", "ne", "ゴロゴロ", "गडगड", "お腹がゴロゴロします。", "ゴロゴロ=गडगड"}, {"ja", "ne", "ゴロゴロ", "गडगड", "家でゴロゴロしています。", "ゴロゴロ=पल्टिरहनु"},
            {"ja", "vi", "お盆", "lễ Obon", "お盆に帰省します。", "お盆=lễ Obon"}, {"ja", "vi", "お盆", "lễ Obon", "お盆を下げますね。", "お盆=khay"}, {"ja", "vi", "インフルエンザ", "cúm mùa", "インフルエンザです。", ""},
            {"ne", "ja", "प्रकाश", "プラカシュ", "कोठामा प्रकाश कम छ।", ""}, {"ne", "ja", "प्रकाश", "プラカシュ", "यस विषयमा प्रकाश पार्नुहोस्।", ""}, {"ne", "ja", "प्रकाश", "プラカシュ", "प्रकाश पार्क गयो।", "प्रकाश=プラカシュ"}, {"ne", "ja", "प्रकाश", "プラカシュ", "प्रकाश आज आएन।", "प्रकाश=プラカシュ"}, {"ne", "ja", "अधिकारी", "アディカリ", "सरकारी अधिकारी आउनुभयो।", ""}, {"ne", "ja", "अधिकारी", "アディカリ", "उहाँको थर अधिकारी हो।", "अधिकारी=アディカリ"},
            {"ne", "ja", "बन्दा", "キャベツ", "नर्स बन्दा खुसी लाग्यो।", ""}, {"ne", "ja", "बन्दा", "キャベツ", "बन्दा काट्नुहोस्।", "बन्दा=キャベツ"}, {"ne", "ja", "गोली", "錠剤", "गोली लागेर घाइते भयो।", ""}, {"ne", "ja", "गोली", "錠剤", "दिनको 2 गोली लाग्छ।", "गोली=錠剤"},
            {"ne", "ja", "चाकु", "チャク", "चाकु कहाँ छ?", "चाकु=包丁"}, {"ne", "ja", "चाकु", "チャク", "माघमा घिउ चाकु खाइन्छ।", "चाकु=チャク"}, {"ne", "ja", "जुका", "ヒル", "पेटमा जुका परेको छ।", "जुका=寄生虫"}, {"ne", "ja", "जुका", "ヒル", "खुट्टामा जुका टाँसियो।", "जुका=ヒル"},
            {"ne", "ja", "लड्नुभएको", "転倒", "उहाँ झण्डै लड्नुभएको थियो।", ""}, {"ne", "ja", "लड्नुभयो", "転倒", "बुबा लड्नुभयो।", "लड्नुभयो=転倒"}, {"ne", "ja", "पूजा", "プジャ", "आज पूजा छ।", ""}, {"ne", "ja", "पूजा", "プジャ", "पूजाले भनिन्।", "पूजा=プジャ"},
        };
        for (String[] p : skip) {
            List<Glossary.Term> t = new ArrayList<>();
            t.add(Glossary.Term.hint(p[2], p[3]));
            StringBuilder b = new StringBuilder();
            for (Glossary.Term h : FixedTerms.add(p[0], p[1], p[4], t)) if (h.source.equals(p[2])) b.append(h.source).append('=').append(h.target);
            eq(b.toString(), p[5], "glossary " + p[2] + ": " + p[4]);
        }
        // a word of the table is no hint where it means something else
        String[][] sense = {
            {"vi", "ja", "Nhớ mở khóa phanh rồi mới đẩy nhé.", "mở khóa phanh=ブレーキを外す"}, {"vi", "ja", "Bác đã khóa phanh chưa?", "khóa phanh=ブレーキをかける"},
            {"vi", "ja", "Trời hôm nay ẩm ướt.", ""}, {"vi", "ja", "Anh cũng đầy tàn nhang.", ""}, {"vi", "ja", "Tôi được chẩn đoán mắc tiểu đường.", ""}, {"vi", "ja", "Tôi ngứa ngáy suốt.", ""}, {"vi", "ja", "Mẹ cho nó uống thuốc hạ sốt rồi.", "thuốc hạ sốt=解熱剤"}, {"vi", "ja", "Vì sợ bị phù phép.", ""}, {"vi", "ja", "Đừng đứng gần tôi, tôi mắc tiểu quá.", "mắc tiểu=おしっこがしたい"}, {"ja", "vi", "まだ痰が切れていません。", "痰が切れていません=đờm không ra được"}, {"ja", "vi", "痰が切れなくて苦しそうです。", "苦しそう=trông khó chịu 痰が切れなく=đờm không ra được"}, {"ja", "vi", "痰が切れて楽になりました。", "痰が切れて=đờm long ra"}, {"ja", "vi", "痰がきれなくて困っています。", "痰がきれなく=đờm không ra được"}, {"vi", "ja", "Ông uống cồn rồi.", "cồn=消毒用アルコール"}, {"vi", "ja", "Bia này có cồn không?", ""}, {"vi", "ja", "Bụng đói cồn cào quá.", ""}, {"vi", "ja", "Cho cháu uống thuốc tẩy giun.", ""}, {"vi", "ja", "Cháu nuốt cục pin rồi.", "cục pin=電池"}, {"vi", "ja", "Điện thoại hết pin rồi.", ""}, {"vi", "ja", "Bà ăn thuốc lá rồi.", "ăn thuốc lá=たばこを食べる"}, {"vi", "ja", "Ông hút thuốc lá ngoài sân.", ""}, {"ja", "vi", "看板が目に入りました。", ""}, {"ja", "vi", "サイズがマッチしています。", ""}, {"ja", "vi", "早く食べるとむせます。", "むせます=bị sặc"}, {"ja", "vi", "痰を出しにくかったです。", "痰を出しにく=khó khạc đờm ra"}, {"ja", "vi", "佐藤さん、部屋へどうぞ。", "部屋へどうぞ=mời vào phòng"}, {"ja", "vi", "どうぞ、お茶です。", "どうぞ、お茶です=mời uống trà"}, {"ja", "vi", "点滴をクランプしてください。", "点滴をクランプ=kẹp dây truyền"}, {"ja", "vi", "酸素が切れそうです。", "酸素が切れ=bình oxy sắp hết"}, {"ja", "vi", "酸素ボンベが切れました。", "酸素ボンベが切れ=bình oxy đã hết"}, {"ja", "vi", "電池が切れそうです。", ""}, {"vi", "ja", "Quần áo ướt hết rồi.", "ướt hết=濡れる"}, {"vi", "ja", "Mọi người sử dụng thang máy.", ""}, {"vi", "ja", "Hôm nay có 5 người sử dụng.", "người sử dụng=利用者さん"},
            {"vi", "ja", "Ủy ban cũng nói vậy.", ""}, {"vi", "ja", "Tôi lên ủy ban làm giấy.", "ủy ban=役所"}, {"vi", "ja", "Tôi đến ủy ban nhân dân quận.", "ủy ban nhân dân quận=区役所"}, {"vi", "ja", "Ủy ban thành phố ở đâu ạ?", "Ủy ban thành phố=市役所"}, {"vi", "ja", "Tôi lên ủy ban xã.", "ủy ban xã=役場"}, {"vi", "ja", "Tôi hạ phần tựa lưng xuống.", "tựa lưng=背もたれ"}, {"vi", "ja", "Bác tựa lưng vào ghế nhé.", "tựa lưng=もたれる"},
            {"ne", "ja", "भोलि जापानी कक्षा छ।", ""}, {"ne", "ja", "छोरा कक्षा छमा पढ्छ।", "कक्षा छमा=6年生"}, {"ne", "ja", "जुवामा गोरु नार्नुहोस्।", "जुवा=くびき"}, {"ne", "ja", "जुवा नखेल्नुहोस्।", "जुवा=賭け事"},
            {"ne", "ja", "कोरोनाको टीका लगाएँ।", "टीका=ワクチン"}, {"ne", "ja", "टीका र जमरा लगाएँ।", "टीका=ティカ जमरा=大麦の若芽"}, {"ne", "ja", "कामी-इनामा हिउँ पर्छ।", ""}, {"ne", "ja", "यसबाट छुटकारा पाएँ।", ""}, {"ne", "ja", "आज छुट छ।", "छुट=割引"},
            {"ne", "ja", "दाँत सफा गर्ने झोलमा राख्नुहोस्।", ""}, {"ne", "ja", "रोमेन चाउचाउ खाएँ।", "चाउचाउ=麺"}, {"ne", "ja", "चाउचाउ खाने?", "चाउचाउ=インスタントラーメン"}, {"ne", "ja", "पाइन्टको तुना चुँडियो।", "तुना=ひも"},
            {"ne", "ja", "भात बसाल्नुहोस्।", "भात बसाल्नुहोस्=ご飯を炊く"}, {"ne", "ja", "पाहुनालाई बसाल्नुहोस्।", ""},
            {"vi", "ja", "Bác tự tắm được không ạ?", "tự tắm được=自分でお風呂に入れる"}, {"vi", "ja", "Bác tự đứng dậy được không ạ?", "tự đứng dậy được=自分で立ち上がれる"}, {"vi", "ja", "Bà tự tắm nhé.", ""},
            {"vi", "ja", "Em tra số điện thoại rồi ạ.", "tra=調べる"}, {"vi", "ja", "Bác sĩ kiểm tra số thuốc.", ""}, {"vi", "ja", "Bà chỉ ăn cơm với canh.", "canh=スープ"}, {"vi", "ja", "Bác uống canh miso nhé.", "canh miso=味噌汁"}, {"vi", "ja", "Em canh chừng bà nhé.", ""},
            {"vi", "ja", "Bác đã thấy đỡ hơn chưa ạ?", ""}, {"vi", "ja", "Hôm nay bà thấy đỡ hơn.", "đỡ hơn=良くなる"},
            {"ja", "ne", "洗濯をお願いします。", "洗濯=लुगा धुनु"}, {"ja", "ne", "このズボンは洗濯したら縮みました。", ""}, {"ja", "ne", "シーツを洗濯します。", ""}, {"ja", "ne", "今日は洗濯しますか。", "洗濯=लुगा धुनु"},
            {"ne", "ja", "कुर्ता सुरुवाल लगाएँ।", "कुर्ता सुरुवाल=クルタ・スルワール"}, {"ne", "ja", "सुरुवाल फेर्नुहोस्।", "सुरुवाल=ズボン"}, {"vi", "ja", "Bác đo điện tim nhé.", "điện tim=心電図"},
            {"ja", "vi", "今朝の利用者さんの様子です。", "利用者さん=người được chăm sóc"},
            {"vi", "ja", "Hãy mang xe lăn đến phòng 305.", ""}, {"vi", "ja", "Tôi sẽ mang xe lăn đến nhé.", "mang xe lăn đến=車椅子を持ってくる"}, {"ne", "ja", "दुखेमा घण्टी थिच्नुहोस्।", "दुखेमा=痛かったら घण्टी=ナースコール"}, {"ne", "ja", "ढोकाको घण्टी बज्यो।", "घण्टी=ベル"},
            {"ne", "ja", "मालपोत कार्यालय जानुभयो।", "मालपोत कार्यालय=土地の登記事務所"}, {"ne", "ja", "मालपोत तिर्नुभयो?", "मालपोत=土地の税金"},
            {"ja", "ne", "目がゴロゴロします。", "目がゴロゴロ=आँखा बिझाउँछ"}, {"ja", "ne", "家でゴロゴロしていました。", "ゴロゴロ=पल्टिरहनु"}, {"ja", "ne", "気持ち悪くなったら教えてください。", "気持ち悪=वाकवाकी लाग्छ"}, {"ja", "ne", "気持ち悪い虫がいます。", ""},
            // a cyst / the nurse, the blood sugar / sugar in the tea, to be left alone / one person, a blow / an injection
            {"ne", "ja", "मिर्गौलामा सानो सिस्ट देखियो।", "सिस्ट=嚢胞"},
            {"ne", "ja", "हजुरआमालाई दिसा लाग्यो।", "दिसा लाग्यो=便意がある"}, {"ne", "ja", "हिजोदेखि दिसा लाग्यो।", "दिसा लाग्यो=下痢をする"}, {"ne", "ja", "औषधिको दराजमा ताला लगाउनुहोस्।", "ताला=鍵"}, {"ne", "ja", "दोस्रो तालामा जानुहोस्।", ""}, {"ne", "ja", "सिस्टरलाई बोलाउनुहोस्।", ""}, {"ne", "ja", "तपाईंको चिनी कम छ।", "चिनी=血糖値"}, {"ne", "ja", "मेरो चिनी कम हाल्नुहोस्।", ""},
            {"ja", "ne", "担当は一人にしてください。", ""}, {"ja", "ne", "疲れているので、一人にしてください。", "一人にして=मलाई एक्लै छोड्नु"}, {"ja", "ne", "肩を打ってもらいました。", ""}, {"ja", "ne", "昨日、肩を打ちました。", "打ち=ठोक्कियो 肩=काँध"},
            {"ja", "ne", "お水を飲んでくれないので心配です。", "飲んでくれない=पिउन मान्नुहुन्न"}, {"ja", "ne", "鍵を開けてください。", "鍵を開け=ताल्चा खोल्नु"},
        };
        for (String[] p : sense) {
            StringBuilder b = new StringBuilder();
            for (Glossary.Term h : FixedTerms.add(p[0], p[1], p[2], new ArrayList<>())) b.append(b.length() == 0 ? "" : " ").append(h.source).append('=').append(h.target);
            eq(b.toString(), p[3], "sense " + p[2]);
        }
        List<Glossary.Term> users = new ArrayList<>();
        users.add(Glossary.Term.hint("ボタン", "बटन"));
        eq(String.valueOf(FixedTerms.add("ja", "ne", "ボタン。", users) == users), "true", "a translation of the user's own stays");
        for (String[] p : new String[][]{{"ボタン", "टाँक", "シャツの一番上のボタンがありません。", "1"}, {"ボタン", "टाँक", "ボタンを押して、上着を持ってください。", "0"}, {"シーティング", "बसाइ मिलाउने हेरचाह (सिटिङ)", "シーティングを見直します。", "0"}}) {
            List<Glossary.Term> built = new ArrayList<>();
            built.add(Glossary.Term.hint(p[0], p[1]));
            int n = 0;
            for (Glossary.Term h : FixedTerms.add("ja", "ne", p[2], built)) if (h.target.equals(p[1])) n++;
            eq(String.valueOf(n), p[3], "glossary hint " + p[2]);
        }
        eq(String.valueOf(HintSkip.rows() > 40), "true", "every row can be read");
        PhraseBook book = new PhraseBook();
        book.add("お疲れ様です", "थकाइ लाग्यो होला।", true);
        book.add("気をつけてください", "ध्यान दिनुहोस्।", true);
        for (String[] p : new String[][]{{"お疲れさまです。", "थकाइ लाग्यो होला।"}, {"お疲れさんです", "थकाइ लाग्यो होला।"}, {"気を付けて下さいね。", "ध्यान दिनुहोस्।"}, {"気をつけてくださいよ", "ध्यान दिनुहोस्।"}, {"気をつけています。", null}}) eq(book.lookupJaNe(p[0]), p[1], "phrase " + p[0]);
        // everyday spellings of one sentence; a greeting and the phrase after it
        PhraseBook mine = new PhraseBook().withFallback(book);
        mine.add("よろしくお願いします", "मेरो शब्द", true);
        for (String[] p : new String[][]{{"こんにちは", "नमस्ते"}, {"こんばんは", "शुभ सन्ध्या"}, {"よろしくお願いします", "कृपया सहयोग गर्नुहोला"}, {"いいですね", "राम्रो छ नि"}, {"美味しそうです", "मीठो होला जस्तो छ"}, {"いいなあ", "कति रमाइलो है"}, {"はじめまして", "भेटेर खुसी लाग्यो"}, {"お元気ですか", "सन्चै हुनुहुन्छ?"}}) book.add(p[0], p[1], true);
        book.add("一緒です", "उस्तै हो", true, false, false);
        book.add("こちらこそいいですね", "तपाईंलाई पनि", true);
        for (String[] p : new String[][]{{"こんにちわー", "नमस्ते"}, {"いいですねぇ。", "राम्रो छ नि"}, {"良いですねえ！", "राम्रो छ नि"}, {"いいねえ。", null}, {"おいしそうです！", "मीठो होला जस्तो छ"}, {"いいなぁ。", "कति रमाइलो है"}, {"良いなー", "कति रमाइलो है"}, {"いっしょです。", "उस्तै हो"}, {"一緒です？", null},
            {"こんばんは、よろしくおねがいします！", "शुभ सन्ध्या। कृपया सहयोग गर्नुहोला"}, {"どうも、初めまして。", "भेटेर खुसी लाग्यो"}, {"こんにちは！はじめまして、宜しくお願いします。", "नमस्ते। भेटेर खुसी लाग्यो। कृपया सहयोग गर्नुहोला"}, {"こんにちは。お元気ですか？", "नमस्ते। सन्चै हुनुहुन्छ?"}, {"こんにちは、田中です。", null}, {"いいですね、よろしくお願いします。", null}, {"こちらこそ、いいですね。", "तपाईंलाई पनि"}})
            eq(book.lookupJaNe(p[0]), p[1], "everyday phrase " + p[0]);
        eq(mine.lookupJaNe("こんにちは、よろしくお願いします。"), "नमस्ते। मेरो शब्द", "the user's own phrase after a greeting");
        eq(String.valueOf(book.examples().similar("息子と一緒ですから、大丈夫です。", "ja", 9, .1).stream().anyMatch(e -> e[0].equals("一緒です"))), "false", "for the whole sentence only");
        mine.add("可愛いです", "धेरै राम्रो छ", true);
        mine.add("かわいいです", "प्यारो छ", true);
        for (String[] p : new String[][]{{"可愛いです。", "धेरै राम्रो छ"}, {"かわいいです。", "प्यारो छ"}}) eq(mine.lookupJaNe(p[0]), p[1], "each of two spellings has its own line: " + p[0]);
        // 702: a line of the book after a call; neither anh nor chị, and not what tells about the one named
        try {
            ViPhrases called = ViPhrases.load(new java.io.StringReader("手を洗ってください\tXin hãy rửa tay\nお風呂に入りました\tĐã tắm rồi\n座ってください\tMời anh/chị ngồi\nOKですか\tOK không?\n"));
            eq(called.lookupJaVi("田中さん、手を洗ってください。"), "Tanaka san ơi, xin hãy rửa tay", "a call, then a line of the book");
            eq(called.lookupJaVi("大野様、OKですか"), "Ono san ơi, OK không?", "OK stays in capitals");
            for (String s : new String[]{"田中さん、お風呂に入りました", "田中さん、座ってください", "看護師さん、手を洗ってください", "田中さん、佐藤さん、手を洗ってください"})
                if (called.lookupJaVi(s) != null) throw new AssertionError(s + ": " + called.lookupJaVi(s));
        } catch (java.io.IOException e) { throw new AssertionError(e); }
        try { ViPhrases viBook = ViPhrases.load(new java.io.StringReader("こんにちは\tXin chào\nよろしくお願いします\tRất mong được giúp đỡ\n")); eq(viBook.lookupJaVi("こんにちわ！よろしくおねがいします。"), "Xin chào. Rất mong được giúp đỡ", "Vietnamese phrase after a greeting"); } catch (java.io.IOException e) { eq(e.toString(), "", "Vietnamese phrases"); }
        nepaliAsSpoken();
    }

    /** care and emergency words in English or Japanese inside Nepali talk; the last list must stay as it is */
    private static void careLoans1231() {
        eq(SourceWords.ne("डाइपर चेन्ज नगर्नुहोस्"), "डाइपर नफेर्नुहोस्", "loan words");
        eq(SourceWords.ne("उहाँ सिक हुनुहुन्न"), "उहाँ बिरामी हुनुहुन्न", "loan words");
        eq(SourceWords.ne("इसुमा बस्नुहोस्"), "इसुमा बस्नुहोस्", "loan words");
        eq(SourceWords.ne("औषधि 3 टाइम्स अ डे दिनुहोस्"), "औषधि दिनमा 3 पटक दिनुहोस्", "loan words");
        eq(SourceWords.ne("9 पीएममा दिनुहोस्"), "बेलुका 9 बजेमा दिनुहोस्", "loan words");
        eq(SourceWords.ne("नाइस टु मिट यु"), "はじめまして", "loan words");
        eq(SourceWords.ne("माइन्ड नगर्नुहोस्"), "नराम्रो नमान्नुहोस्", "loan words");
        eq(SourceWords.ne("कल बेल प्रेस नगर्नुहोस्"), "कल बेल नथिच्नुहोस्", "loan words");
        eq(SourceWords.ne("एक विक पछि"), "एक हप्ता पछि", "loan words");
        eq(SourceWords.ne("लिफ्ट बिग्रियो"), "लिफ्ट बिग्रियो", "loan words");
        eq(SourceWords.ne("कपाल कोम्ब नगर्नुहोस्"), "कपाल नकोर्नुहोस्", "loan words");
        eq(SourceWords.ne("AED को पावर अन नगर्नुहोस्"), "AED को 電源を入れる काम नगर्नुहोस्", "loan words");
        eq(SourceWords.ne("AED अन नगर्नुहोस्"), "AED नचलाउनुहोस्", "loan words");
        eq(SourceWords.ne("AED को पावर अन गर्नुहोस्"), "AED को पावर चालु गर्नुहोस्", "loan words");
        eq(SourceWords.ne("केस झर्यो"), "कपाल झर्यो", "loan words");
        eq(SourceWords.ne("ब्रिदिङ छैन"), "सास चलेको छैन", "loan words");
        eq(SourceWords.ne("पेसेन्टले मेडिसिन खानुभएन"), "बिरामीले औषधि खानुभएन", "loan words");
        eq(SourceWords.ne("मेडिसिन स्टप नगर्नुहोस्"), "औषधि नरोक्नुहोस्", "loan words");
        eq(SourceWords.ne("डोज इन्क्रिज नगर्नुहोस्"), "मात्रा नबढाउनुहोस्", "loan words");
        eq(SourceWords.ne("सिजर आएको छैन"), "seizure आएको छैन", "loan words");
        eq(SourceWords.ne("सिजर दिनुहोस्"), "कैँची दिनुहोस्", "loan words");
        eq(SourceWords.ne("राति फल भएर उठ्न सक्नुभएन"), "राति fall भएर उठ्न सक्नुभएन", "loan words");
        eq(SourceWords.ne("यस वर्ष धेरै फल भयो"), "यस वर्ष धेरै फल भयो", "loan words");
        eq(SourceWords.ne("हातमा पेन छ लेख्नुहोस्"), "हातमा पेन छ लेख्नुहोस्", "loan words");
        eq(SourceWords.ne("सोल्डरमा पेन छ"), "shoulder मा pain छ", "loan words");
        eq(SourceWords.ne("रङ पेसेन्टलाई औषधि दिइयो"), "अर्कै बिरामीलाई औषधि दिइयो", "loan words");
        eq(SourceWords.ne("रातो रङको औषधि दिनुहोस्"), "रातो रङको औषधि दिनुहोस्", "loan words");
        eq(SourceWords.ne("तेन्तो भएको छैन"), "転倒 भएको छैन", "loan words");
        eq(SourceWords.ne("अर्थक्वेक आयो"), "भूकम्प आयो", "loan words");
        for (String s : new String[]{"तानाका जीको बायाँ हात", "मलाई फल मन पर्छ", "फल खानुभयो कि", "फलको जुस दिनुहोस्", "मेहनतको फल पाइयो", "रूखमा फल लाग्यो", "पेन दिनुहोस्", "पेनले नाम लेख्नुहोस्", "रातो पेन छ", "मेरो पेन हरायो", "यो रङ राम्रो छ", "कुन रङ मन पर्छ", "रातो रङको लुगा लगाउनुभयो", "म आफैं गर्न सक्छु", "उहाँ हिँड्न सक्नुहुन्न", "स्टूलमा बस्नुहोस्", "फ्यान बन्द गर्नुहोस्", "कट्टु फेर्नुहोस्", "डेटमा जान्छु", "बस स्टपमा छु", "परीक्षामा पास भयो", "भरे कल गर्छु", "पानीको कल बिग्रियो", "लक राम्रो छ", "ढोका लक गर्नुहोस्", "फूल फुल्यो", "पुस महिनामा जाडो हुन्छ", "मलाई शङ्का छ", "आमासँग कुरा गरेँ", "कोदाली दिनुहोस्", "बल छैन", "सास फेर्न गाह्रो छ", "नून कम हाल्नुहोस्", "दिन दिनै आउनुहुन्छ", "उहाँ नेक काम गर्नुहुन्छ", "यी सबै फल हुन्", "राम्रो फल भयो", "फल भएको बोट हेर्नुहोस्", "इजो गरेको काम", "जुत्ता फिट आयो", "यो लुगा फिट छ", "भेट गर्न आउँछु", "रेलको लिक", "बसको स्टपमा झर्छु", "देवताको वास गर्ने ठाउँ", "त्यो कपडाको रङ हेर्नुहोस्", "पेनको मसी सकियो"})
            eq(SourceWords.ne(s), s, "loan words");
    }

    /** English words in Nepali talk, and the sentences they must leave alone (2026-12-31) */
    private static void loanWords1231() {
        eq(SourceWords.ne("लुज मोसन भएको छैन।"), "पखाला भएको छैन।", "loan words");
        eq(SourceWords.ne("म लिभमा छु।"), "म बिदामा छु।", "loan words");
        eq(SourceWords.ne("ब्रेक कति बजे हो?"), "विश्राम कति बजे हो?", "loan words");
        eq(SourceWords.ne("व्हिलचेयरको ब्रेक लगाउनुहोस्।"), "व्हिलचेयरको ब्रेक लगाउनुहोस्।", "loan words");
        eq(SourceWords.ne("भाइ दौडमा सेकेन्ड भयो।"), "भाइ दौडमा दोस्रो भयो।", "loan words");
        eq(SourceWords.ne("दस सेकेन्ड भयो।"), "दस सेकेन्ड भयो।", "loan words");
        eq(SourceWords.ne("डोज बढाउनुहुँदैन।"), "मात्रा बढाउनुहुँदैन।", "loan words");
        eq(SourceWords.ne("दोस्रो डोज लगाएँ।"), "दोस्रो डोज लगाएँ।", "loan words");
        eq(SourceWords.ne("परमिसन नलिई बाहिर नजानुहोस्।"), "अनुमति नलिईकन बाहिर नजानुहोस्।", "loan words");
        eq(SourceWords.ne("यो हप्ता होलिडे छैन।"), "यो हप्ता बिदा छैन।", "loan words");
        eq(SourceWords.ne("ह्याप्पी बर्थडे।"), "ह्याप्पी बर्थडे।", "loan words");
        eq(SourceWords.ne("यी दुईटा डिफरेन्ट औषधि हुन्।"), "यी दुईटा फरक औषधि हुन्।", "loan words");
        eq(SourceWords.ne("मेरो एन्सर ठीक छ।"), "मेरो जवाफ ठीक छ।", "loan words");
        eq(SourceWords.ne("सबै बगानको हातमा छ।"), "सबै भगवानको हातमा छ।", "loan words");
        eq(SourceWords.ne("बगानको फूल राम्रो छ।"), "बगानको फूल राम्रो छ।", "loan words");
        eq(SourceWords.ne("एन्सर थाहा छैन।"), "जवाफ थाहा छैन।", "loan words");
        eq(SourceWords.ne("उहाँलाई क्यान्सर छ।"), "उहाँलाई क्यान्सर छ।", "loan words");
        eq(SourceWords.ne("सबै क्वेसनको एन्सर लेख्नुहोस्।"), "सबै प्रश्नको जवाफ लेख्नुहोस्।", "loan words");
        eq(SourceWords.ne("मार्क्स कति आयो?"), "अङ्क कति आयो?", "loan words");
        eq(SourceWords.ne("यो माक्स लगाउनुहोस्।"), "यो मास्क लगाउनुहोस्।", "loan words");
        eq(SourceWords.ne("अंग्रेजीमा जिरो पो आयो।"), "अंग्रेजीमा शून्य अङ्क आयो।", "loan words");
        eq(SourceWords.ne("छोरी स्कुलमा फर्स्ट भई।"), "छोरी स्कुलमा पहिलो भई।", "loan words");
        eq(SourceWords.ne("थ्याङ्क्यु दिदी।"), "धन्यवाद दिदी।", "loan words");
        eq(SourceWords.ne("बरू चिया दिनुहोस्।"), "बरु चिया दिनुहोस्।", "loan words");
        eq(SourceWords.ne("के के खानु मन लागिसक्यो।"), "धेरै थोक खान मन लाग्यो।", "loan words");
        eq(SourceWords.ne("के के खान मन लाग्छ?"), "के के खान मन लाग्छ?", "loan words");
        eq(SourceWords.ne("पैसा नलिई कहाँ दिन्छु त?"), "पैसा नलिई त दिन्नँ", "loan words");
        eq(SourceWords.ne("चाबी कहाँ राख्छु त?"), "चाबी कहाँ राख्छु त?", "loan words");
        eq(SourceWords.ne("दिमाग ह्याङ भयो।"), "दिमागले काम गरेन।", "loan words");
        eq(SourceWords.ne("कम्प्युटर ह्याङ भयो।"), "कम्प्युटर ह्याङ भयो।", "loan words");
        eq(SourceWords.ne("आमा कति धेरै मान्छे"), "ओहो, कति धेरै मान्छे!", "loan words");
        eq(SourceWords.ne("आमा कति धेरै खानुहुन्छ?"), "आमा कति धेरै खानुहुन्छ?", "loan words");
    }

    private static void nepaliAsSpoken() throws Exception {
        // Nepali as spoken and typed: the usual spelling, then the final mark speech recognition leaves out
        String[][] written = {
            {"तपाई कहाँ हिड्दै हुनुहुन्छ", "तपाईं कहाँ हिँड्दै हुनुहुन्छ?"}, {"मान्छेहरु आउदैछन", "मान्छेहरू आउँदैछन।"}, {"भुईमा नसुत्नुहोस", "भुइँमा नसुत्नुहोस्।"},
            {"बुवालाई केहि चाहिन्छ कि", "बुबालाई केही चाहिन्छ कि?"}, {"म जादैछु", "म जाँदैछु।"}, {"जादा नखानुहोस्।", "जादा नखानुहोस्।"},
            // each is a word of its own: to ask / research, only / empty, news / condemnation, context / with
            {"डाक्टरलाई सोध।", "डाक्टरलाई सोध।"}, {"खालि पेटमा खानुहोस्।", "खालि पेटमा खानुहोस्।"}, {"उहाँको निंदा नगर्नुहोस्।", "उहाँको निंदा नगर्नुहोस्।"}, {"प्रसंग बदल्नुहोस्।", "प्रसंग बदल्नुहोस्।"},
            {"औषधि कहिले खाने", "औषधि कहिले खाने?"}, {"कहिले काहीँ टाउको दुख्छ", "कहिले काहीँ टाउको दुख्छ।"}, {"झ्याल खोलिदिनुहुन्छ", "झ्याल खोलिदिनुहुन्छ?"}, {"छोराले खाना ल्याइदिनुहुन्छ", "छोराले खाना ल्याइदिनुहुन्छ।"},
            {"तपाईंलाई चिसो लाग्यो", "तपाईंलाई चिसो लाग्यो?"}, {"मलाई चिसो लाग्यो", "मलाई चिसो लाग्यो।"}, {"आज आइतबार हो नि हैन र", "आज आइतबार हो नि हैन र?"}, {"भोलि पानी पर्छ होला", "भोलि पानी पर्छ होला।"},
            // spellings that are words of their own: a little / the name Ali, a flower / an egg, a thing / cheese, the village / let us sing, half past / a bull, tears / a name
            {"टाउको अली दुखेको छ", "टाउको अलि दुखेको छ।"}, {"अली सरले बोलाउनुभयो", "अली सरले बोलाउनुभयो।"}, {"अली आज आउँदैन", "अली आज आउँदैन।"}, {"अली कति बजे आउनुहुन्छ?", "अली कति बजे आउनुहुन्छ?"}, {"अली पर्खनुहोस्", "अली पर्खनुहोस्।"}, {"अलीकति दिनुहोस्", "अलिकति दिनुहोस्।"},
            {"फुल फुलेको हेर्न जाऔँ", "फूल फुलेको हेर्न जाऔँ।"}, {"बगैंचामा रातो फुल छ", "बगैंचामा रातो फूल छ।"}, {"फुलहरु फुलेका छन्", "फूलहरू फुलेका छन्।"}, {"फुलहरू फ्रिजमा राख्नुहोस्", "फुलहरू फ्रिजमा राख्नुहोस्।"}, {"बिहान फुल खानुभयो", "बिहान फुल खानुभयो।"}, {"कुखुराको फुलहरू", "कुखुराको फुलहरू।"}, {"दुइटा फुलहरू खाएँ", "दुइटा फुलहरू खाएँ।"},
            {"यी चिजहरु कहाँ राखौँ", "यी चीजहरू कहाँ राखौँ?"}, {"यस्तो चिज नखानुहोस्", "यस्तो चीज नखानुहोस्।"}, {"पिज्जामा धेरै चिज हाल्नुहोस्", "पिज्जामा धेरै चिज हाल्नुहोस्।"},
            {"मेरो गाऊँ धेरै टाढा छ", "मेरो गाउँ धेरै टाढा छ।"}, {"गाऊँमा आमा हुनुहुन्छ", "गाउँमा आमा हुनुहुन्छ।"}, {"सबै मिलेर गाऊँ", "सबै मिलेर गाऊँ।"}, {"एउटा गीत गाऊँ है", "एउटा गीत गाऊँ है।"}, {"हामी गाऊँ अनि नाचौं", "हामी गाऊँ अनि नाचौं।"},
            {"साँढे सात बजे आउनुहोस्", "साढे सात बजे आउनुहोस्।"}, {"साँढेले हान्यो", "साँढेले हान्यो।"}, {"आशु झर्यो", "आँसु झर्यो।"}, {"मलाई आशु आयो", "मलाई आँसु आयो।"}, {"आशु आज आउनुहुन्छ", "आशु आज आउनुहुन्छ।"}, {"बुवालाई आशु भेट्न आउनुहुन्छ", "बुबालाई आशु भेट्न आउनुहुन्छ।"}, {"आमालाई आशु फोन गर्छ", "आमालाई आशु फोन गर्छ।"}, {"आमालाई आशु आउँछ", "आमालाई आँसु आउँछ।"}, {"आँखामा आशु छ", "आँखामा आँसु छ।"}, {"आशु रोकिनुभयो", "आशु रोकिनुभयो।"},
            {"बिजय सरलाई बोलाउनुहोस्", "बिजय सरलाई बोलाउनुहोस्।"}, {"हाम्रो टोलीको बिजय भयो", "हाम्रो टोलीको विजय भयो।"}, {"मेरो नाम पुजा हो", "मेरो नाम पूजा हो।"}, {"बिहान पुजा गर्छु", "बिहान पूजा गर्छु।"}, {"शितल दिदीको ड्युटी", "शितल दिदीको ड्युटी।"}, {"शितल पानी दिनुहोस्", "शीतल पानी दिनुहोस्।"},
            {"प्रकासले औषधि खानुभयो", "प्रकाशले औषधि खानुभयो।"}, {"बिशालले औषधि खानुभयो", "बिशालले औषधि खानुभयो।"}, {"मेरो नाम आसा हो", "मेरो नाम आसा हो।"}, {"कोठामा प्रकास आउँदैन", "कोठामा प्रकाश आउँदैन।"}, {"आसालाई फोन गर्नुहोस्", "आसालाई फोन गर्नुहोस्।"}, {"मलाई आसा छ", "मलाई आशा छ।"}, {"बिकास आज आउनुहुन्छ", "बिकास आज आउनुहुन्छ।"}, {"बिशाल भवन हो", "विशाल भवन हो।"}, {"पाठेघरमा सिस्ट छ", "पाठेघरमा सिस्ट छ।"},
            // an instruction, "what I say is", "because", के said for emphasis: statements
            {"कति खाने हो डाक्टरलाई सोध्नुहोस्", "कति खाने हो डाक्टरलाई सोध्नुहोस्।"}, {"के खान मन लाग्छ भन्नुहोस्", "के खान मन लाग्छ भन्नुहोस्।"}, {"म के भन्छु भने औषधि राम्रो छ", "म के भन्छु भने औषधि राम्रो छ।"},
            {"म आएँ किन भने तपाईंले बोलाउनुभयो", "म आएँ किन भने तपाईंले बोलाउनुभयो।"}, {"खानुहोस् के", "खानुहोस् के।"}, {"कति बजे आउनुहोला", "कति बजे आउनुहोला?"}, {"उहाँहरू कहिले आउँछन्", "उहाँहरू कहिले आउँछन्?"}, {"कति खाने हो डाक्टरलाई सोध्नुहोला", "कति खाने हो डाक्टरलाई सोध्नुहोला।"}, {"त्यो के", "त्यो के?"}, {"डाक्टरले के भने", "डाक्टरले के भने?"}, {"डाक्टरलाई के सोध्नुभयो", "डाक्टरलाई के सोध्नुभयो?"},
            // न softens a request; a "not" written apart, "neither ... nor", "whether or not" and "right?" stay
            {"औषधि खानु न", "औषधि खानुहोस्।"}, {"यता आउनु न म देखाउँछु", "यता आउनुहोस्। म देखाउँछु।"}, {"बिस्तारै उठ्नुस् न।", "बिस्तारै उठ्नुहोस्।"}, {"भोलि आउनुहोला न है", "भोलि आउनुहोला है।"},
            {"बस्नु न औषधि खानु न", "बस्नुहोस्। औषधि खानुहोस्।"}, {"बत्ती निभाऊ न", "बत्ती निभाऊ।"}, {"सँगै बस न।", "सँगै बस।"}, {"अहिले नखानु न", "अहिले नखानुहोस्।"},
            {"उहाँ अझै आउनु न भएको", "उहाँ अझै आउनु न भएको।"}, {"यो औषधि खानु न पर्ने हो", "यो औषधि खानु न पर्ने हो।"}, {"भित्र जानु न होला", "भित्र जानु न होला।"}, {"यहाँ बस्नु न उठ्नु", "यहाँ बस्नु न उठ्नु।"},
            {"न खानु न पिउनु।", "न खानु न पिउनु।"}, {"न खाना खानु न पानी पिउनु", "न खाना खानु न पानी पिउनु।"}, {"जानु न जानु तपाईंको इच्छा", "जानु न जानु तपाईंको इच्छा।"}, {"घर न जाऊ", "घर न जाऊ।"}, {"ठीक छ न?", "ठीक छ न?"}, {"मेनु न आएको", "मेनु न आएको।"},
            {"उहाँले भन्नुभयो:", "उहाँले भन्नुभयो:"}, {"कोसंग जानुहुन्छ", "कोसंग जानुहुन्छ?"}, {"कस्तो राम्रो फूल", "कस्तो राम्रो फूल।"}, {"आमालाई कस्तो छ", "आमालाई कस्तो छ?"}, {"उहाँ कहाँ हुनुहुन्छ भनेर सोध्नुहोस्", "उहाँ कहाँ हुनुहुन्छ भनेर सोध्नुहोस्।"},
        };
        for (String[] p : written) eq(PlamoTranslator.written(p[0]), p[1], "written " + p[0]);
        eq(String.valueOf(NeSpelling.size() > 600), "true", "the spelling table can be read");
        // दबाइ (medicine) was read as "to press"; pressing a button, a leg or a wound stays
        for (String[] p : new String[][]{{"दबाइ खानुभयो?", "दबाई खानुभयो?"}, {"दबाइको असर", "दबाईको असर"}, {"घाउमा दबाइ लगाउनुहोस्।", "घाउमा दबाई लगाउनुहोस्।"}, {"आमाको दबाई सकियो।", "आमाको दबाई सकियो।"},
            {"बटन दबाई दिनुहोस्।", "बटन दबाइ दिनुहोस्।"}, {"बटन दबाइ खोल्नुहोस्।", "बटन दबाइ खोल्नुहोस्।"}, {"मेरो खुट्टा दबाई दिनुहोस्।", "मेरो खुट्टा दबाइ दिनुहोस्।"}, {"घाउमा कपडाले दबाई राख्नुहोस्।", "घाउमा कपडाले दबाइ राख्नुहोस्।"}, {"दबाइयो", "दबाइयो"},
            {"हातमा दबाई दिनुहोस्।", "हातमा दबाई दिनुहोस्।"}, {"घाउमा दबाई दिनुहोस्।", "घाउमा दबाई दिनुहोस्।"}, {"टेबलमा दबाई राख्नुहोस्।", "टेबलमा दबाई राख्नुहोस्।"}, {"दबाई रहेको छ?", "दबाई रहेको छ?"}, {"जोरले दबाई राख्नुहोस्।", "जोरले दबाइ राख्नुहोस्।"}})
            eq(NeSpelling.usual(p[0]), p[1], "spelling " + p[0]);
        eq(NeRequests.rewrite("किन गए हुन्छ?"), "किन गए हुन्छ?", "why");
        for (String[] p : new String[][]{{"家族と過ごしたいです。", "0"}, {"今日はごしたいです。", "1"}, {"少し横になったほうがいいですよ。", "0"}, {"食後のうがいをお願いします。", "1"}}) {
            List<Glossary.Term> built = new ArrayList<>();
            built.add(p[0].contains("うがい") ? Glossary.Term.hint("うがい", "कुल्ला") : Glossary.Term.hint("ごしたい", "थाकेको"));
            eq(String.valueOf(FixedTerms.add("ja", "ne", p[0], built).size()), p[1], "glossary hint " + p[0]);
        }
        // people's names: a hint with さん; the same word used as a word gets none
        String[][] names = {
            {"ne", "आज आशा दिदीको ड्युटी हो।", "आशा दिदी=アシャさん"}, {"ne", "सुनिता श्रेष्ठ जीलाई सोध्नुहोस्।", "सुनिता श्रेष्ठ जी=スニタ・シュレスタさん"}, {"ne", "थापा सर आउनुभयो।", "थापा सर=タパさん"}, {"ne", "अधिकारी सर आउनुभयो।", "अधिकारी सर=アディカリさん"}, {"ne", "घिमिरेले भन्नुभयो।", "घिमिरे=ギミレさん"}, {"ne", "मेरो थर राई हो।", "राई=ライ"},
            {"ne", "मेरो नाम आशा हो।", "आशा=アシャ"}, {"ne", "म विकास बोल्दैछु।", "विकास=ビカス"}, {"ne", "प्रकाशले फोन गर्नुभयो।", "प्रकाश=プラカシュさん"}, {"ne", "माया आज आउनुहुन्न।", "माया=マヤさん"},
            {"ne", "सागरलाई बोलाउनुहोस्।", "सागर=サガルさん"}, {"ne", "मेरो साथी विकास आयो।", "विकास=ビカス"}, {"ne", "सुनिताले भन्नुभयो।", "सुनिता=スニタさん"}, {"ne", "सुनिता आयो।", "सुनिता=スニタ"},
            {"ne", "कोठामा प्रकाश आउँदैन।", ""}, {"ne", "मलाई आशा छ।", ""}, {"ne", "राति सपना देख्नुभयो?", ""}, {"ne", "मेरो साथी माया गर्छ।", ""}, {"ne", "छोरा बिना बाँच्न सक्दिनँ।", ""}, {"ne", "दिपकले बिदा मागेको छ।", "दिपक=ディパク"}, {"ne", "हामी माया गर्छौं।", ""}, {"ne", "आफ्नो घुँडा टेक।", ""}, {"ne", "पूर्ण आराम गर्नुहोस्।", ""},
            {"vi", "Chị Nga hôm nay nghỉ.", "Chị Nga=ガーさん"}, {"vi", "Gọi anh Hùng đến đây.", "anh Hùng=フンさん"}, {"vi", "Chị Thanh Mai ở đâu?", "Chị Thanh Mai=タイン・マイさん"}, {"vi", "Mai ơi, giúp chị với.", "Mai=マイさん"}, {"vi", "Em tên là Mai.", "Mai=マイ"},
            {"vi", "Nhờ chị Hà ký giúp.", "chị Hà=ハーさん"}, {"vi", "Hỏi anh Công an.", ""}, {"vi", "Bà Nam tước đến rồi.", ""}, {"vi", "Chúng tôi là Quân đội.", ""}, {"vi", "Cha tôi là Trường.", ""}, {"vi", "Trẻ em Mỹ rất tự tin.", ""}, {"vi", "Đội quyền anh Mỹ đã thắng.", ""}, {"vi", "Các anh Đức đến rồi.", ""}, {"vi", "Hai anh Nam, Hùng nghỉ.", "anh Nam=ナムさん"},
                {"vi", "Anh Bình thường đến muộn.", "Anh Bình=ビンさん"}, {"vi", "Chào chị, tôi là Nam.", "Nam=ナム"}, {"vi", "Tôi là người Nga.", ""}, {"vi", "Bạn Nga của tôi đến rồi.", ""}, {"vi", "Một người đàn ông Trung Quốc.", ""}, {"vi", "Tôi đến từ Anh Quốc.", ""}, {"vi", "Anh ơi, cho em hỏi.", "Anh ơi=すみません"}, {"vi", "Tôi là anh hùng.", ""},
        };
        for (String[] p : names) eq(hints(p[0], "ja", p[1]), p[2], "name " + p[1]);
        // the person spoken to, without a comma: put in front in Japanese, or left out at the end; a sentence about that person stays as it is
        String[][] calls = {
            {"दिदी म घर जान्छु।", "すみません、", "म घर जान्छु।"}, {"दिदी मैले औषधि खाएँ।", "すみません、", "मैले औषधि खाएँ।"}, {"दाइ मेरो टाउको दुख्यो।", "すみません、", "मेरो टाउको दुख्यो।"}, {"दिदी शौचालय कहाँ छ?", "すみません、", "शौचालय कहाँ छ?"},
            {"म्याम बुबाको ज्वरो 38 डिग्री छ।", "すみません、", "बुबाको ज्वरो 38 डिग्री छ।"}, {"सर के गर्ने?", "すみません、", "के गर्ने?"}, {"दिदी बिरामी लड्नुभयो छिटो आउनुहोस्।", "すみません、", "बिरामी लड्नुभयो छिटो आउनुहोस्।"},
            {"दिदी तानाका सानले खाना खानुभएन।", "すみません、", "तानाका सानले खाना खानुभएन।"}, {"भाइ यता आऊ।", "ねえ、", "यता आऊ।"}, {"आमा म आएँ।", "お母さん、", "म आएँ।"}, {"डाक्टर मेरो टाउको दुख्यो।", "先生、", "मेरो टाउको दुख्यो।"},
            {"आशा दिदी यो कहाँ राख्ने?", "アシャさん、", "यो कहाँ राख्ने?"}, {"थापा सर, तपाईंको फोन आयो।", "タパさん、", "तपाईंको फोन आयो।"}, {"तानाका सान मलाई भन्नुहोस्।", "", "तानाका सान, मलाई भन्नुहोस्।"},
            {"ए बाबु, यहाँ आऊ।", "ねえ、", "यहाँ आऊ।"}, {"दिदी सातो सानको ज्वरो 38 डिग्री छ।", "すみません、", "सातो सानको ज्वरो 38 डिग्री छ।"},
            {"हुन्छ दिदी म गर्छु।", "", "हुन्छ, म गर्छु।"}, {"माफ गर्नुहोस् म्याम म ढिला भएँ।", "", "माफ गर्नुहोस्, म ढिला भएँ।"}, {"हो दिदी आउनुभयो।", "", "हो दिदी आउनुभयो।"}, {"मैले सबै काम सकेँ सर।", "", "मैले सबै काम सकेँ।"}, {"दिदी घर जानुभयो।", "", "दिदी घर जानुभयो।"}, {"दिदी आज आउनुहुन्न।", "", "दिदी आज आउनुहुन्न।"}, {"भाइ स्कुल गयो।", "", "भाइ स्कुल गयो।"},
            {"दाइ अहिले कहाँ छ?", "", "दाइ अहिले कहाँ छ?"}, {"सर कोठामा हुनुहुन्छ।", "", "सर कोठामा हुनुहुन्छ।"}, {"दिदी र दाइलाई बोलाउनुहोस्।", "", "दिदी र दाइलाई बोलाउनुहोस्।"},
            {"हजुरआमा मुर्छा पर्नुभयो छिटो आउनुहोस्।", "", "हजुरआमा मुर्छा पर्नुभयो छिटो आउनुहोस्।"}, {"दिदी आउनुभयो भने भन्नुहोस्।", "", "दिदी आउनुभयो भने भन्नुहोस्।"}, {"दिदी आएपछि भन्नुहोस्।", "", "दिदी आएपछि भन्नुहोस्।"},
            {"दिदी मेरो साथी हो।", "", "दिदी मेरो साथी हो।"}, {"दिदी मलाई फोन गर्नुहुन्छ।", "", "दिदी मलाई फोन गर्नुहुन्छ।"}, {"भाइ मलाई पिट्छ।", "", "भाइ मलाई पिट्छ।"}, {"दाइ म भन्दा ठूलो छ।", "", "दाइ म भन्दा ठूलो छ।"},
            {"मेरो दिदी घर जानुभयो।", "", "मेरो दिदी घर जानुभयो।"}, {"आशा दिदी घर जानुभयो।", "", "आशा दिदी घर जानुभयो।"}, {"तानाका सान लड्नुभयो।", "", "तानाका सान लड्नुभयो।"}, {"ए, के भयो?", "", "ए, के भयो?"},
            {"धन्यवाद दिदी।", "", "धन्यवाद।"}, {"यो कहाँ राख्ने सर?", "", "यो कहाँ राख्ने?"}, {"म जान्छु है दाइ।", "", "म जान्छु है।"}, {"मलाई थाहा छैन, म्याम।", "", "मलाई थाहा छैन।"}, {"काम सकियो दिदी", "", "काम सकियो"},
            {"उहाँ मेरो दिदी।", "", "उहाँ मेरो दिदी।"}, {"आशा दिदी।", "アシャさん、", ""}, {"दिदी!", "すみません、", ""}, {"बहिनी", "ねえ、", ""}, {"मेरो दिदी।", "", "मेरो दिदी।"}, {"दिदी कहाँ हुनुहुन्छ?", "", "दिदी कहाँ हुनुहुन्छ?"}, {"कहाँ जानुभयो दाइ?", "", "कहाँ जानुभयो दाइ?"},
            {"काम गर्ने दिदी।", "", "काम गर्ने दिदी।"}, {"दाइ र भाइ।", "", "दाइ र भाइ।"}, {"हुन्छ, आमा।", "お母さん、", "हुन्छ।"}, {"डाक्टर बिरामी लड्नुभयो।", "先生、", "बिरामी लड्नुभयो।"},
            {"डाक्टर ह्यानको सर्जरी भोलि छ।", "", "डाक्टर ह्यानको सर्जरी भोलि छ।"}, {"डाक्टर यामादालाई फोन गर्नुहोस्।", "", "डाक्टर यामादालाई फोन गर्नुहोस्।"}, {"आमा तपाईंलाई हेर्न आउँछिन्।", "", "आमा तपाईंलाई हेर्न आउँछिन्।"},
            {"तानाका जी लड्नुभएको घटनाबारे परिवारलाई खबर गर्नुहोस्।", "", "तानाका जी लड्नुभएको घटनाबारे परिवारलाई खबर गर्नुहोस्।"},
            {"आमा लडिन् छिटो आउनुहोस्।", "", "आमा लडिन् छिटो आउनुहोस्।"}, {"हजुरबुबा बाथरुममा लडे छिटो आउनुहोस्।", "", "हजुरबुबा बाथरुममा लडे छिटो आउनुहोस्।"}, {"आमा बेहोस भइन् छिटो आउनुहोस्।", "", "आमा बेहोस भइन् छिटो आउनुहोस्।"},
            {"आमा भर्खर सुतिन् बिस्तारै बोल्नुहोस्।", "", "आमा भर्खर सुतिन् बिस्तारै बोल्नुहोस्।"}, {"बुबा बेहोस भए डाक्टर बोलाउनुहोस्।", "", "बुबा बेहोस भए डाक्टर बोलाउनुहोस्।"},
            {"दिदी लड्नुभयो! छिटो आउनुहोस्!", "", "दिदी लड्नुभयो! छिटो आउनुहोस्!"}, {"बुबा, आमा, दिदी र म।", "", "बुबा, आमा, दिदी र म।"}, {"हजुरबुबा हजुरआमा गाउँमा बस्नुहुन्छ।", "", "हजुरबुबा हजुरआमा गाउँमा बस्नुहुन्छ।"},
            {"सर, माफ गर्नुहोस्।", "", "माफ गर्नुहोस्।"},
            {"छोरा बोलाउनुहोस्।", "", "छोरा बोलाउनुहोस्।"}, {"तानाका सान उठाउनुहोस्।", "", "तानाका सान उठाउनुहोस्।"}, {"आमा म घर जान्छु भन्नुहुन्छ।", "", "आमा म घर जान्छु भन्नुहुन्छ।"},
            {"बुबा मैले दिएको औषधि खानुभयो।", "", "बुबा मैले दिएको औषधि खानुभयो।"}, {"बुबा म आउँदा सुत्नुभएको थियो।", "", "बुबा म आउँदा सुत्नुभएको थियो।"}, {"दिदी तानाका सान सँग कुरा गर्दै हुनुहुन्छ।", "", "दिदी तानाका सान सँग कुरा गर्दै हुनुहुन्छ।"},
            {"दिदी म आउँछु भनेर उहाँलाई भन्नुहोस्।", "すみません、", "म आउँछु भनेर उहाँलाई भन्नुहोस्।"},
            // who did it, said last: he took the medicine; not somebody told that the work is done
            {"औषधि खायो बाबु।", "", "औषधि खायो बाबु।"}, {"पानी खायो भाइ।", "", "पानी खायो भाइ।"}, {"आज स्कुल गयो छोरा।", "", "आज स्कुल गयो छोरा।"}, {"दूध खाएन नानी।", "", "दूध खाएन नानी।"}, {"सुतेको छ बाबु।", "", "सुतेको छ बाबु।"},
            {"घरमा छ छोरा।", "", "घरमा छ छोरा।"}, {"सकियो भाइ।", "", "सकियो।"}, {"बस आयो भाइ।", "", "बस आयो।"}, {"काम भयो भाइ।", "", "काम भयो।"}, {"पैसा आयो भाइ।", "", "पैसा आयो।"}, {"मोबाइल हरायो भाइ।", "", "मोबाइल हरायो।"}, {"धेरै दुख्यो नानी।", "", "धेरै दुख्यो।"}, {"बिरामीले खायो भाइ।", "", "बिरामीले खायो।"}, {"औषधि खायो, बाबु।", "", "औषधि खायो।"}, {"तपाईंलाई थाहा थियो बाबु?", "", "तपाईंलाई थाहा थियो?"},
            {"खाना खायो दाइ।", "", "खाना खायो।"}
        };
        for (String[] p : calls) eq(String.join("|", NeCalls.split(NeCalls.withoutLast(p[0]))), p[1] + "|" + p[2], "call " + p[0]);
        eq(PlamoTranslator.written("पानी पिउन चाहनुहुन्छ सर"), "पानी पिउन चाहनुहुन्छ?", "the mark after the call is taken off");
        eq(PlamoTranslator.written("म कहिले काँही भूल्छु सर"), "म कहिले काँही भूल्छु।", "sometimes is no question");
        // two sentences said in one breath
        for (String[] p : new String[][]{
            // "if", "whether or not" and six are no end of a sentence
            {"ज्वरो आए औषधि दिनुहोस्", "ज्वरो आए औषधि दिनुहोस्।"}, {"एकछिन सुते ठीक हुन्छ", "एकछिन सुते ठीक हुन्छ।"}, {"ढोका खुला छ छैन हेर्नुहोस्", "ढोका खुला छ छैन हेर्नुहोस्।"}, {"औषधि खायो खाएन सोध्नुहोस्", "औषधि खायो खाएन सोध्नुहोस्।"},
            {"उहाँलाई छ ट्याब्लेट दिनुहोस्", "उहाँलाई छ ट्याब्लेट दिनुहोस्।"}, {"पुस छ गते आउनुहोस्", "पुस छ गते आउनुहोस्।"}, {"धागो र सियो ल्याउनुहोस्", "धागो र सियो ल्याउनुहोस्।"}, {"गाह्रो भयो त बोलाउनुहोस्", "गाह्रो भयो त बोलाउनुहोस्।"}, {"मलाई दुखेको त छैन", "मलाई दुखेको त छैन।"}, {"उहाँ आवाज सुन्नुहुन्छ", "उहाँ आवाज सुन्नुहुन्छ।"},
            {"आमा लडिन् छिटो आउनुहोस्", "आमा लडिन्। छिटो आउनुहोस्।"}, {"हजुरबुबा बाथरुममा लडे छिटो आउनुहोस्", "हजुरबुबा बाथरुममा लडे। छिटो आउनुहोस्।"}, {"अक्सिजन सकियो छिटो ल्याउनुहोस्", "अक्सिजन सकियो। छिटो ल्याउनुहोस्।"},
            {"सास फेर्न गाह्रो भयो एम्बुलेन्स बोलाउनुहोस्", "सास फेर्न गाह्रो भयो। एम्बुलेन्स बोलाउनुहोस्।"}, {"मैले खाना खाएँ अब औषधि खान्छु", "मैले खाना खाएँ। अब औषधि खान्छु।"}, {"पर्खनुहोस् म आउँछु", "पर्खनुहोस्। म आउँछु।"},
            {"बिस्तारै उठ्नुहोस् लड्न सक्नुहुन्छ", "बिस्तारै उठ्नुहोस्। लड्न सक्नुहुन्छ।"}, {"औषधि गलत दिइयो डाक्टर बोलाउनुहोस्", "औषधि गलत दिइयो। डाक्टर बोलाउनुहोस्।"}, {"सुई लगाउँछु नचल्नुहोस्", "सुई लगाउँछु। नचल्नुहोस्।"}, {"भोक लाग्यो के खाने", "भोक लाग्यो। के खाने?"},
            {"बिस्तारै उठौं है हतार गर्नुपर्दैन", "बिस्तारै उठौं है। हतार गर्नुपर्दैन।"}, {"ढोका बन्द छ चाबी दिनुहोस् म खोल्छु", "ढोका बन्द छ। चाबी दिनुहोस्। म खोल्छु।"},
            {"केही समस्या भए मलाई भन्नुहोस्", "केही समस्या भए मलाई भन्नुहोस्।"}, {"भोलि साढे छ बजे आउनुहोस्", "भोलि साढे छ बजे आउनुहोस्।"}, {"उहाँ कहाँ जानुभयो हेर्नुहोस्", "उहाँ कहाँ जानुभयो हेर्नुहोस्।"},
            {"मलाई लाग्छ म भोलि जान्छु", "मलाई लाग्छ म भोलि जान्छु।"}, {"हरियो लुगा दिनुहोस्", "हरियो लुगा दिनुहोस्।"}, {"साँझमा दियो बाल्नुहोस्", "साँझमा दियो बाल्नुहोस्।"}, {"तपाईंलाई जे मन लाग्छ त्यही गर्नुहोस्", "तपाईंलाई जे मन लाग्छ त्यही गर्नुहोस्।"}, {"तपाईंलाई चक्कर लाग्यो बस्नुहोस्", "तपाईंलाई चक्कर लाग्यो? बस्नुहोस्।"}, {"डाक्टरले औषधि खानुहोस् भन्नुभयो", "डाक्टरले औषधि खानुहोस् भन्नुभयो।"},
            {"बिरामी सुत्नुभयो भने बत्ती निभाउनुहोस्", "बिरामी सुत्नुभयो भने बत्ती निभाउनुहोस्।"}, {"आमा लडिन्, छिटो आउनुहोस्", "आमा लडिन्, छिटो आउनुहोस्।"},
            {"तानाका जी मेरो आवाज सुन्नुभएको छ आँखा खोल्नुहोस्", "तानाका जी मेरो आवाज सुन्नुभएको छ? आँखा खोल्नुहोस्।"}, {"जाडो त छैन नि", "जाडो त छैन नि?"}, {"घाँटी दुखेको त छैन", "घाँटी दुखेको त छैन?"}, {"खाने पैसा त छैन", "खाने पैसा त छैन।"},
            {"ठीक हुनुहुन्छ", "ठीक हुनुहुन्छ?"}, {"उहाँ ठीक हुनुहुन्छ", "उहाँ ठीक हुनुहुन्छ।"}, {"मेरो नाम याद छ", "मेरो नाम याद छ?"}, {"मलाई याद छ", "मलाई याद छ।"}})
            eq(PlamoTranslator.written(p[0]), p[1], "stop " + p[0]);
        // a long speech in one breath: every finite verb ends a sentence. Not "whether or not", neither ... nor, when, if, a question that is asked or shown
        String[] speech = {
            "बुबा बिहानैदेखि खाना खानुहुन्न|पानी पनि एकदम थोरै मात्र पिउनुभयो|अनुहार अलि पहेँलो देखिन्छ|रक्तचाप नाप्दा सधैंभन्दा कम आयो|नर्सलाई खबर गरिसकेको छु|तर अझै कोही आउनुभएको छैन",
            "नयाँ आएको बिरामीलाई चिनी रोग छ|बिहान र बेलुका सुई लगाउनुपर्छ|खाना खानुभन्दा पहिले सुगर नाप्नुहोस्|धेरै कम आयो भने तुरुन्त नर्सलाई भन्नुहोस्|मिठाई खाने बानी छ|ध्यान दिनुहोस्",
            "मेरो घर स्टेसनबाट नजिकै छ|हिँडेर दस मिनेट लाग्छ|बिहान सात बजे निस्कन्छु|पानी परेको दिन बसमा आउँछु|आज हिउँ परेकोले रेल ढिलो भयो|त्यसैले म पनि ढिलो भएँ",
            "गाडी अस्पतालको अगाडि रोक्न मिल्दैन|पछाडिको ढोकामा गएर रोक्नुहोस्|त्यहाँ सुरक्षा गार्ड हुनुहुन्छ|उहाँलाई नाम भन्नुहोस्|म व्हीलचेयर लिएर तल आउँछु|पाँच मिनेट जति लाग्छ",
            "बुबाको खुट्टामा घाउ छ|घाउमा पिप लागेको छ कि छैन जाँच गर्नुहोस्|पिप देखिए फोटो खिचेर नर्सलाई पठाउनुहोस्|पट्टी भोलि बिहान फेर्ने हो|आजलाई नछोई राखिदिनुहोस्",
            "हजुरआमा आज खाना खानुहुन्छ न पानी पिउनुहुन्छ|आँखा पनि खोल्नुहुन्न|बोलाउँदा टाउको मात्र हल्लाउनुहुन्छ|शरीर अलि तातो छ|डाक्टर कति बजे आउनुहुन्छ सोध्नुहोस्",
            "जब हजुरबुबा रिसाउनुहुन्छ म बिस्तारै कोठाबाट बाहिर निस्कन्छु|पाँच मिनेटपछि फेरि गएर अर्को कुरा सुरु गर्छु|त्यसो गर्दा उहाँ शान्त हुनुहुन्छ|जबर्जस्ती गर्नु हुँदैन",
            "नयाँ कर्मचारीलाई औषधि कहाँ राखेको छ देखाउनुहोस्|साँचो कसले राख्छ त्यो पनि भन्नुहोस्|राति केही भयो भने कसलाई फोन गर्ने हो लेखेर भित्तामा टाँस्नुहोस्",
            "उहाँलाई जे मन पर्छ त्यही खान दिनुहोस्|डाक्टरले पनि ठीक छ भन्नुभएको छ|नुन भने कम हाल्नुहोस्|पानी धेरै पिउनुपर्छ भनेर सम्झाइरहनुहोस् है",
            "पहिलो हप्ता काम सिक्न धेरै गाह्रो भयो|अहिले बानी पर्‍यो|साथीहरूले पनि धेरै सहयोग गर्छन्|मलाई लाग्छ म यहाँ लामो समय काम गर्न सक्छु",
            "यदि राति ज्वरो आयो भने यो औषधि दिनुहोस्|अरू बेला दिनु पर्दैन|औषधि सेतो बट्टामा छ|बट्टा दराजको माथिल्लो खण्डमा राखेको छु|अँध्यारोमा बत्ती बालेर हेर्नुहोस्"
        };
        for (String x : speech) eq(String.join("|", NeStops.split(x.replace('|', ' '))), x, "speech " + x);
        for (String x : new String[]{"मलाई यहाँ आएको पाँच वर्ष भयो|पहिले होटलमा काम गर्थें|अहिले नर्सिङ होममा काम गर्छु|काम अलि गाह्रो छ|तपाईंलाई भेटेर धेरै खुसी लाग्यो|कति वर्ष भयो जापानमा बस्नुभएको",
                "मैले यो काम थालेको दुई वर्ष भयो|मेरो छोरी नेपालमा छिन्|हामी हरेक दिन फोनमा कुरा गर्छौं|उनलाई भेट्न मन लाग्छ|अर्को वर्ष घर जान्छु"})
            eq(String.join("|", NeStops.split(x.replace('|', ' '))), x, "how long: " + x);
        String shorter = "आज दिउँसो परिवारका मानिसहरू भेट्न आउनुहुन्छ त्यसैले कोठा सफा गरिदिनुहोस् अनि चिया तयार गर्नुहोस्";
        eq(String.join("|", NeStops.split(shorter)), shorter, "short enough to be read in one piece");
        for (String[] p : new String[][]{{"दिदी अक्सिजन सकियो छिटो ल्याउनुहोस्", "すみません、", "अक्सिजन सकियो। छिटो ल्याउनुहोस्।"}, {"दाइ बस आयो हिँड्नुहोस्", "すみません、", "बस आयो। हिँड्नुहोस्।"},
                {"दिदी लड्नुभयो छिटो आउनुहोस्", "", "दिदी लड्नुभयो। छिटो आउनुहोस्।"}, {"दिदी बिरामी लड्नुभयो छिटो आउनुहोस्", "すみません、", "बिरामी लड्नुभयो। छिटो आउनुहोस्।"}, {"दाइ घर गयो पछि आउनुहोस्", "", "दाइ घर गयो। पछि आउनुहोस्।"},
                {"दाइ तानाका सानलाई चक्कर लाग्यो छिटो आउनुहोस्", "すみません、", "तानाका सानलाई चक्कर लाग्यो। छिटो आउनुहोस्।"}, {"दिदी बिरामीलाई औषधि दिनुभयो अब जानुहोस्", "", "दिदी बिरामीलाई औषधि दिनुभयो। अब जानुहोस्।"}})
            eq(String.join("|", NeCalls.split(PlamoTranslator.written(p[0]))), p[1] + "|" + p[2], "call and stop " + p[0]);
        // what somebody says: the person's own words in quotation marks, "I" is not the speaker
        for (String[] p : new String[][]{
                {"तानाका सान म घर जान्छु भन्नुहुन्छ", "तानाका सान \"म घर जान्छु\" भन्दै हुनुहुन्छ।"}, {"बिरामीले म औषधि खाँदिन भन्नुभयो", "बिरामीले \"म औषधि खाँदिन\" भन्नुभयो।"}, {"आमा मलाई खाना मन छैन भन्नुहुन्छ", "आमा \"मलाई खाना मन छैन\" भन्दै हुनुहुन्छ।"},
                {"तानाका सानले आज नुहाउँदिन भन्नुभयो", "तानाका सानले \"म आज नुहाउँदिन\" भन्नुभयो।"}, {"सर म आउँदिन भन्नुभयो", "सरले \"म आउँदिन\" भन्नुभयो।"}, {"बुबाले मेरो चस्मा कहाँ छ भन्नुभयो", "बुबाले \"मेरो चस्मा कहाँ छ?\" भन्नुभयो।"},
                {"तानाका सान मेरो छोरा कहाँ छ सोध्नुभयो", "तानाका सानले \"मेरो छोरा कहाँ छ?\" भनेर सोध्नुभयो।"}, {"डाक्टरले भोलि आउनु भन्नुभयो", "डाक्टरले \"भोलि आउनु\" भन्नुभयो।"}, {"दिदीले मलाई म आउँदिन भन्नुभयो", "दिदीले मलाई \"म आउँदिन\" भन्नुभयो।"},
                {"सातो सान पानी दिनुहोस् भन्नुहुन्छ", "सातो सान \"पानी दिनुहोस्\" भन्दै हुनुहुन्छ।"}, {"सातो सान पानी दिनुहोस् भन्नुहुन्छ छिटो आउनुहोस्", "सातो सान \"पानी दिनुहोस्\" भन्दै हुनुहुन्छ। छिटो आउनुहोस्।"}, {"तानाका सान मलाई दुख्छ भन्नुहुन्छ के गरूँ", "तानाका सान \"मलाई दुख्छ\" भन्दै हुनुहुन्छ। के गरूँ?"},
                // left as they are: told me to, no "I" in it, already marked, "what did he say", "tell him"
                {"उहाँले मलाई भोलि आउनु भन्नुभयो", "उहाँले मलाई भोलि आउनु भन्नुभयो।"}, {"डाक्टरले औषधि दिनुहोस् भन्नुभयो", "डाक्टरले औषधि दिनुहोस् भन्नुभयो।"}, {"उहाँले चिसो लाग्यो भन्नुभयो", "उहाँले चिसो लाग्यो भन्नुभयो।"}, {"उहाँले \"म जान्छु\" भन्नुभयो।", "उहाँले \"म जान्छु\" भन्नुभयो।"},
                {"डाक्टरले पानी खानु हुन्न भन्नुभयो", "डाक्टरले पानी खानु हुन्न भन्नुभयो।"}, {"नर्सले अहिले नुहाउनु हुन्न भन्नुभयो", "नर्सले अहिले नुहाउनु हुन्न भन्नुभयो।"},
                {"उहाँले के भन्नुभयो", "उहाँले के भन्नुभयो?"}, {"म घर जान्छु भन्नुहोस्", "म घर जान्छु भन्नुहोस्।"}, {"मैले उहाँलाई म आउँछु भनें", "मैले उहाँलाई म आउँछु भनें।"}, {"उहाँ आउँछु भनेर आउनुभएन", "उहाँ आउँछु भनेर आउनुभएन।"},
                // about me, not about the doctor; told me this; told me to buy; two things told
                {"डाक्टरले मेरो रक्तचाप ठीक छ भन्नुभयो", "डाक्टरले मेरो रक्तचाप ठीक छ भन्नुभयो।"}, {"म्यानेजरले म जान्छु भन्नुभयो", "म्यानेजरले \"म जान्छु\" भन्नुभयो।"}, {"उसले मलाई प्रेम गर्थ्यो भन्यो", "उसले मलाई प्रेम गर्थ्यो भन्यो।"},
                {"साथीले मलाई यो भन्यो", "साथीले मलाई यो भन्यो।"}, {"बिरामीले मलाई पानी किन्न भन्नुभयो", "बिरामीले मलाई पानी किन्न भन्नुभयो।"}, {"बिरामीले मलाई नर्सले पिट्यो भन्नुभयो", "बिरामीले \"मलाई नर्सले पिट्यो\" भन्नुभयो।"},
                {"उहाँले खाना खानुभएन र म जान्छु भन्नुभयो", "उहाँले खाना खानुभएन र म जान्छु भन्नुभयो।"}})
            eq(NeQuotes.mark(SourceWords.ne(NeRequests.rewrite(PlamoTranslator.written(p[0])))), p[1], "says " + p[0]);
        eq(String.join("|", NeCalls.split(PlamoTranslator.written("दिदी तानाका सान म घर जान्छु भन्नुहुन्छ"))), "すみません、|तानाका सान म घर जान्छु भन्नुहुन्छ।", "a call before what somebody says");
        // careful!: होस् गर्नुहोस् was read as どうぞ; a stop before it and before what will happen
        for (String[] p : new String[][]{
                {"होस् गर्नुहोस्", "ध्यान दिनुहोस्।"}, {"होस गर्नुस् है", "ध्यान दिनुस् है।"}, {"होस् गर", "ध्यान देऊ।"}, {"होस् गरेर उठ्नुहोस्", "ध्यान दिएर उठ्नुहोस्।"}, {"विचार गरेर हिँड्नुहोस्", "ध्यान दिएर हिँड्नुहोस्।"},
                {"भुइँ भिजेको छ होस् गर्नुहोस्", "भुइँ भिजेको छ। ध्यान दिनुहोस्।"}, {"होस् गर्नुहोस् तातो छ", "ध्यान दिनुहोस्। तातो छ।"}, {"होस् गर्नुहोस् लड्नुहोला", "ध्यान दिनुहोस्। लड्नुहोला।"}, {"भुइँ चिप्लो छ लड्नुहुन्छ", "भुइँ चिप्लो छ। लड्नुहुन्छ।"},
                {"तातो छ मुख पोल्ला", "तातो छ। मुख पोल्ला।"}, {"उहाँ दुख्यो भन्नुहुन्छ डाक्टर बोलाउनुहोस्", "उहाँ दुख्यो भन्नुहुन्छ। डाक्टर बोलाउनुहोस्।"}, {"खाना नखाई औषधि खानु हुँदैन", "खाली पेटमा औषधि खानु हुँदैन।"},
                {"बिरामीको होस आयो", "बिरामीको होस आयो।"}, {"जे होस् गर्नुहोस्", "जे होस् गर्नुहोस्।"}, {"राम्ररी विचार गरेर भन्नुहोस्", "राम्ररी विचार गरेर भन्नुहोस्।"}, {"केही नखाई सुत्नुभयो", "केही नखाई सुत्नुभयो।"}})
            eq(SourceWords.ne(PlamoTranslator.written(p[0])), p[1], "careful " + p[0]);
        for (String[] p : new String[][]{
                {"ध्यान दिनुहोस्। लड्नुहोला।", "लड्नुहोला=転びますよ"}, {"भुइँ चिप्लो छ। लड्नुहुन्छ।", "लड्नुहुन्छ=転びますよ"}, {"म हिजो लडेँ।", "लडेँ=転んだ"}, {"बुबा लड्न सक्नुहुन्छ।", "लड्न=転ぶ"}, {"उहाँलाई लड्न नदिनुहोस्।", "लड्न=転ぶ"}, {"लड्ने खतरा छ।", "लड्ने=転ぶ"},
                {"नलड्नुहोस् है।", "नलड्नुहोस्=転ばないで"}, {"उहाँ रोगसँग लड्नुहुन्छ।", ""}, {"हामी सँगै लड्छौं।", ""}, {"दुई देश लडे।", ""}, {"निद्रा नलागेमा भन्नुहोस्।", "निद्रा नलागेमा=眠れない"}, {"औषधि खाएपछि निद्रा लाग्दैन।", ""},
                {"निद्रा लाग्ने औषधि दिनुहोस्।", "निद्रा लाग्ने औषधि=睡眠薬"}, {"अगाडि खुड्किलो छ।", "खुड्किलो=段差"}, {"यो सफलताको खुड्किलो हो।", ""}, {"छाती पोल्छ।", "छाती पोल्छ=胸やけがする"}, {"खान भ्याइनँ।", "भ्याइनँ=時間がなかった"}, {"शौचालय पुग्न भ्याइनँ।", "भ्याइनँ=間に合わなかった"}, {"नत्र भ्याइँदैन।", "भ्याइँदैन=間に合わない"}, {"खुड्किलो भर्याङ प्रयोग गर्नुहोस्।", "खुड्किलो भर्याङ=脚立"}, {"तातो पानीले छाला पोल्यो।", "पोल्यो=やけどする"}, {"घाउ नभिजाउनुहोस्।", "नभिजाउनुहोस्=濡らさないでください"},
                {"मेरो कुरा मान्नुहुन्न।", "कुरा मान्नुहुन्न=言うことを聞かない"}, {"खाना खान मान्नुहुन्न।", "मान्नुहुन्न=嫌がる"}, {"औषधि खान मान्नुभएन।", "मान्नुभएन=嫌がった"}, {"दुई जना बिरामी लडे।", "लडे=転んだ"}, {"दुई जना लडे।", ""}, {"नलडी हिँड्नुहोस्।", "नलडी=転ばないように"}, {"पोल्ने चिया नदिनुहोस्।", "पोल्ने=やけどするほど熱い"}, {"मैले दुखाएँ कि?", "मैले दुखाएँ=痛くした"}, {"चाँडै सन्चो होस्।", "सन्चो=元気"},
                {"मैले झन्डै लडेँ।", "झन्डै लडेँ=転びそうになった"}, {"उहाँ झण्डै लड्नुभएको थियो।", "झण्डै लड्नुभएको=転びそうになった"}, {"बिरामी भुइँमा लडेको देखेँ।", ""}, {"बिरामी कोठामा लडेको भेटियो।", ""}, {"बिरामी भुइँमा लडेको वा बसेको देख्नुभयो भने बोलाउनुहोस्।", ""},
                {"कोठा गुम्म छ।", "गुम्म=蒸し暑い"}, {"गुम्म भएर निद्रा लागेन।", "निद्रा लागेन=眠れなかった गुम्म=蒸し暑い"}, {"उहाँ गुम्म बस्नुभयो।", ""}})
            eq(hints("ne", "ja", p[0]), p[1], "falls, sleep, comfort " + p[0]);
        // who: a question, and को goes to the head, where it is not read as "of"
        for (String[] p : new String[][]{{"आज को आउनुभएको छ दिदी", "आज 誰が आउनुभएको छ?"}, {"राति को बस्छ", "राति 誰が 泊まり?"}, {"भोलि ड्युटीमा को छ", "भोलि ड्युटीमा को छ?"}, {"को लड्नुभयो", "誰が लड्नुभयो?"}, {"आज राति को सुत्नुहुन्न", "को आज राति सुत्नुहुन्न?"},
                {"आज को खाना राम्रो छ", "आजको खाना राम्रो छ।"}, {"आशा दिदी को ड्युटी छ", "आशा दिदीको ड्युटी छ।"}, {"हिजो को कुरा गरेको", "हिजो को कुरा गरेको।"}})
            eq(SourceWords.ne(PlamoTranslator.written(p[0])), p[1], "who " + p[0]);
        // from Japanese: the name in its own letters; フオン is Hương or Phương
        for (String[] p : new String[][]{{"ne", "アシャさんを呼んでください。", "アシャ=आशा"}, {"ne", "名前はプラカシュです。", "プラカシュ=प्रकाश"}, {"ne", "スニータ・シュレスタさんの当番です。", "スニータ・シュレスタ=सुनीता श्रेष्ठ"}, {"ne", "タパさんはお休みです。", "タパ=थापा"}, {"vi", "クック氏の友人です。", ""}, {"ne", "おサルさんがいます。", ""}, {"vi", "ガーさんを呼んでください。", "ガー=Nga"}, {"vi", "フオンさんは休みです。", ""}, {"vi", "担当のナムです。", "ナム=Nam"}, {"vi", "ゴーさんの当番です。", "ゴー=Ngô"}, {"vi", "チャンさんは休みです。", ""}})
            eq(hints("ja", p[0], p[1]), p[2], "name " + p[1]);
        for (String god : new String[]{"राम राम, के भयो?", "हे राम!", "कृष्ण मन्दिर जानुहुन्छ?", "सरस्वती पूजामा बिदा छ।", "शिवको मन्दिर जान्छु।", "गंगा नदी ठूलो छ।", "रवि बार बिदा छ।", "सोनी टिभी किनेँ।"}) eq(hints("ne", "ja", god), "", "a god " + god);
        eq(hints("ne", "ja", "हे रवि, यता आऊ।"), "रवि=ラビ", "hey Ravi");
        eq(hints("ne", "ja", "रवि बारेमा सोध्नुभयो।"), "रवि=ラビさん", "about Ravi, not Sunday");
        eq(hints("ne", "ja", "सीता नदीमा नुहाउनुभयो।"), "सीता=シタさん", "Sita bathed in the river");
        eq(hints("ne", "ja", "सोनी टिभी हेर्दै हुनुहुन्छ।"), "सोनी=ソニさん", "Soni is watching television");
        for (String maker : new String[]{"सोनी टिभी हेरेँ।", "सोनी टिभी हेर्नुहुन्छ।", "सोनी फोन हेर्नुभयो।"}) eq(hints("ne", "ja", maker), "", "the maker " + maker);
        // Vietnamese: calling somebody, short phrases said on their own, leaving work; the same words inside a sentence get no hint
        for (String[] p : new String[][]{
            {"Chị ơi, giúp em với.", "Chị ơi=すみません"}, {"Chị Mai Anh ơi, giúp em với.", "Chị Mai Anh=マイ・アインさん"}, {"Dạ chị ơi!", "chị ơi=すみません"}, {"Cô ơi!", "Cô ơi=すみません"}, {"Em ơi, nhìn đây.", "Em ơi=ねえ"}, {"Các bác ơi, ăn cơm thôi.", ""}, {"A lô.", "A lô=もしもし"},
            {"Alo, em nghe đây ạ.", "Alo=もしもし"}, {"Không có gì ạ.", "Không có gì=いいえ、大丈夫です"}, {"Dạ, không có gì đâu chị.", "không có gì đâu=いいえ、大丈夫です"}, {"Có gì đâu.", "Có gì đâu=いいえ、大丈夫です"},
            {"Không có gì, chỉ là em hơi mệt.", "Không có gì=何でもありません"}, {"Không có gì à?", ""}, {"Trong tủ không có gì.", ""}, {"Không tên, không địa chỉ, không có gì.", ""}, {"Ổn ạ.", "Ổn=大丈夫です"},
            {"Bà ấy ổn rồi.", ""}, {"Thế à.", "Thế à=そうなんですか"}, {"Vậy sao ạ?", "Vậy sao ạ=そうなんですか"}, {"Sao vậy?", ""}, {"Mấy giờ rồi ạ?", "Mấy giờ rồi=何時ですか"}, {"Mấy giờ bác ăn?", ""},
            {"Kệ nó đi.", "Kệ nó đi=気にしないで"}, {"Lấy ở trên kệ đi.", ""}, {"Hèn gì bác không ăn.", "Hèn gì=だからですね"}, {"Chết rồi, em quên chìa khóa.", "Chết rồi=しまった"}, {"Con cá chết rồi.", ""}, {"Ông ấy ngã, chết rồi.", ""},
            {"Bà ấy chết rồi.", ""}, {"Xong ngay đây.", "Xong ngay đây=すぐ終わります"}, {"Đỡ quá.", "Đỡ quá=助かります"}, {"Vậy nhờ chị nhé.", "nhờ chị=お願いします"}, {"Nhờ chị lấy khăn.", ""},
            {"Chị ơi, có điện thoại ạ.", "Chị ơi=すみません có điện thoại=電話です"}, {"Chị có điện thoại không?", ""}, {"Chị vất vả rồi ạ.", "vất vả rồi=お疲れさまでした"},
            {"Chào mừng bác đến với viện.", "Chào mừng=ようこそ"}, {"Hôm nay có tiệc chào mừng.", "tiệc chào mừng=歓迎会"}, {"Mọi người đến để chào mừng.", ""}, {"Bác cứ tự nhiên ạ.", "tự nhiên=ごゆっくり"}, {"Nếu bác muốn thì cứ tự nhiên.", "tự nhiên=ご自由に"},
            {"Đi lại tự nhiên lắm.", ""}, {"Em đo lại cho chắc ăn.", "cho chắc ăn=念のため"}, {"Bác nắm cho chắc nhé.", ""}, {"Đừng để bụng nhé.", "để bụng=気にする"}, {"Đừng để bụng đói.", ""},
            {"Em bó tay rồi.", "bó tay=お手上げ"}, {"Bó tay trước, rồi bó chân.", ""}, {"Không được bó tay bệnh nhân.", ""}, {"Gia đình đang sốt ruột chờ.", "sốt ruột=落ち着かない"}, {"Bác đừng sốt ruột.", "sốt ruột=焦る"},
            {"Chị giữ máy nhé.", "giữ máy=電話を切らずにお待ちください"}, {"Họ đang giữ máy bay.", ""}, {"Cảm ơn chị đã giữ máy.", ""}, {"Tôi no căng rồi.", "no căng=お腹いっぱい"}, {"Thuốc này dở quá.", "dở=まずい"},
            {"Tính tiền giúp tôi.", "Tính tiền=お会計"}, {"Tôi muốn hỏi cách tính tiền bảo hiểm.", ""}, {"Đếm đến ba thì đứng dậy.", "Đếm đến ba thì=3つ数えたら"}, {"Đếm đến ba mươi.", ""}, {"Xin lỗi, em nhầm rồi.", "nhầm=間違えました"},
            {"Em đi đây ạ.", "đi đây=もう行きます"}, {"Tôi đi đây đó.", ""}, {"Em về trước nhé.", "về trước=お先に失礼します"}, {"Em về trước nhé, chị làm nốt cho.", ""}, {"Em xin phép về ạ.", "xin phép về=お先に失礼します"}, {"Một tiếng nữa em về nhé.", ""},
            {"Có lẽ con về trước.", ""}, {"Em tên Nga.", "Nga=ガー"}, {"Một tên Mỹ trắng.", ""}})
            eq(hints("vi", "ja", p[0]), p[1], "phrase " + p[0]);
        for (String[] p : new String[][]{
            {"Xong rồi anh.", "Xong rồi."}, {"Em không biết chị ạ.", "Em không biết ạ."}, {"Em không thấy bà ạ.", "Em không thấy bà ạ."}, {"Dạ thưa cô.", "Dạ."}, {"Dạ thưa cô em hiểu rồi.", "Dạ, em hiểu rồi."},
            {"Thưa bác, em là nhân viên mới.", "Em là nhân viên mới."}, {"Đi thôi anh.", "Chúng ta đi nhé."}, {"Con ơi, giúp ông với.", "Con ơi, giúp tôi với."}, {"Giúp ông với.", "Giúp ông với."}})
            eq(SourceWords.vi(p[0]), p[1], "spoken to " + p[0]);
        // cẩn thận trượt: read as 気をつけて滑ってください; khỏi: no need to, get well; mai: tomorrow, not May
        for (String[] p : new String[][]{
            {"Cẩn thận trượt.", "Cẩn thận kẻo trượt."}, {"Coi chừng té nghe bác.", "Cẩn thận kẻo ngã nhé."}, {"Coi chừng bà ngã.", "Cẩn thận kẻo bà ngã."}, {"Bà ăn từ từ thôi.", "Bà hãy ăn từ từ thôi."}, {"Bà ra khỏi giường đi ạ.", "Bà hãy ra khỏi giường ạ."}, {"Cẩn thận kẹt tay.", "Cẩn thận kẻo kẹp tay."}, {"Coi chừng nóng.", "Cẩn thận, nóng đấy."}, {"Trà nóng lắm, cẩn thận nhé.", "Trà nóng lắm, cẩn thận kẻo bỏng nhé."},
            {"Bác cẩn thận trượt chân nhé.", "Bác cẩn thận kẻo trượt chân nhé."}, {"Em không cẩn thận trượt chân.", "Em không cẩn thận trượt chân."}, {"Cẩn thận chó dữ.", "Cẩn thận chó dữ."}, {"Để ý bậc nhé.", "Chú ý bậc nhé."}, {"Bác đi từ từ thôi.", "Bác hãy đi chậm thôi."},
            {"Khỏi uống thuốc này.", "Không cần uống thuốc này."}, {"Thôi khỏi đi, chị làm rồi.", "Không cần đâu, chị làm rồi."}, {"Hôm nay bà khỏi tắm nhé.", "Hôm nay bà không cần tắm nhé."}, {"Thôi khỏi.", "Không cần đâu."}, {"Khỏi bệnh rồi.", "Khỏi bệnh rồi."}, {"Đi ra khỏi phòng.", "Đi ra khỏi phòng."}, {"Bác mau khỏi nhé.", "Bác mau khỏe lại nhé."},
            {"Vết thương mau khỏi nhé.", "Vết thương mau khỏi nhé."}, {"Bác hết muốn ăn cơm rồi.", "Bác không muốn ăn cơm nữa."}, {"Bác hết đau chưa?", "Bác đã hết đau chưa?"}, {"Em lỡ tay làm rơi.", "Em lỡ làm rơi."}, {"Mai em nghỉ.", "Ngày mai em nghỉ."}, {"Mai ơi, giúp chị với.", "Mai ơi, giúp tôi với."},
            {"Mai đi đâu rồi?", "Mai đi đâu rồi?"}, {"Để mai em làm.", "Ngày mai tôi sẽ làm."}, {"Con mời bà ăn cơm.", "Bà hãy ăn cơm."}, {"Mời bác ngồi.", "Mời bác ngồi."}, {"Tôi mời anh ăn cơm.", "Tôi mời anh ăn cơm."}})
            eq(SourceWords.vi(p[0]), p[1], "careful, wishes " + p[0]);
        for (String[] p : new String[][]{
            {"Bác khỏi rồi.", "khỏi=治る"}, {"Uống thuốc là khỏi.", "khỏi=治る"}, {"Đi ra khỏi phòng.", ""}, {"Không khỏi lo lắng.", ""}, {"Có con đây rồi.", "Có con đây=私がここにいます"}, {"Đừng lo, có con đây.", "có con đây=私がここにいます"}, {"Ở đây với em nhé.", "Ở đây với em=ここに一緒にいて"}, {"Bác hết sốt rồi.", "hết sốt=熱が下がる"}, {"Con ở đây với bà.", "ở đây với bà=そばにいます"}, {"Em xin chia buồn.", "xin chia buồn=お悔やみ申し上げます"}, {"Tôi gửi lời chia buồn.", ""},
            {"Nhớ cho bác uống thuốc nhé.", "cho bác uống thuốc=薬を飲ませる"}, {"Cẩn thận kẻo làm đổ.", "làm đổ=こぼす"}, {"Bà lẫn rồi.", "lẫn=認知症がある"}, {"Đừng giúp lẫn nhau.", ""},
            {"Dán miếng dán giảm đau vào lưng cho tôi.", "miếng dán giảm đau=湿布"}, {"Bà dán cao vào vai nhé.", "dán cao=湿布を貼る"}, {"Dán cao lên một chút.", ""}, {"Bà vừa đặt thuốc hậu môn.", "đặt thuốc hậu môn=座薬を入れる"}, {"Em nhét thuốc vào hậu môn cho bà.", "nhét thuốc vào hậu môn=座薬を入れる"},
            {"Bà cần thuốc đặt hậu môn không ạ?", "thuốc đặt hậu môn=座薬"}, {"Em đặt thuốc đặt hậu môn rồi.", "đặt thuốc đặt hậu môn=座薬を入れる"}, {"Bà dùng viên đặt chưa ạ?", "viên đặt=座薬"}, {"Thuốc đặt trên bàn.", ""}, {"Bác thả lỏng tay ra ạ.", "thả lỏng=力を抜く"}, {"Thả lỏng tâm trạng đi.", ""}})
            eq(hints("vi", "ja", p[0]), p[1], "wishes " + p[0]);
        // I will turn off the light; not after em ơi
        for (String[] p : new String[][]{
            {"Em tắt đèn nhé.", "Em sẽ tắt đèn nhé."}, {"Em tắm cho bác nhé.", "Em sẽ tắm cho bác nhé."}, {"Em ơi, em tắt đèn nhé.", "Em ơi, em tắt đèn nhé."},
            {"Em đưa tay ra nhé.", "Em đưa tay ra nhé."}, {"Em giữ sức khỏe nhé.", "Em giữ sức khỏe nhé."}, {"Em bỏ qua cho chị nhé.", "Em bỏ qua cho chị nhé."},
            {"Em ơi, lấy giúp chị cái khăn.", "Em ơi, hãy lấy cái khăn."}})
            eq(ViRequests.rewrite(p[0]), p[1], "offer " + p[0]);
        // everyday care: meals, changing, the toilet, asking for a hand (measured 2026-12-23 on 410 sentences of our own)
        for (String[] p : new String[][]{
            {"म सघाऊँ?", "सघाऊँ=手伝いましょうか"}, {"दाँत झिक्नुहोस्।", "दाँत=入れ歯"}, {"दाँत निकालेर धुनुहोस्।", "दाँत=入れ歯"}, {"दाँत दुख्यो, झिक्नुहोस्।", ""}, {"दाँत माझ्नुहोस्।", ""},
            {"पानी बाक्लो बनाइदिनुहोस्।", "पानी बाक्लो=水にとろみ"}, {"दाल बाक्लो बनाइदिनुहोस्।", ""}, {"चियामा बाक्लो बनाउने पाउडर हाल्नुहोस्।", "बाक्लो बनाउने पाउडर=とろみ剤"}, {"पेट कडा छ।", "पेट कडा=お腹が硬い"},
            {"मलाई घर पठाइदिनुहोस्।", "पठाइदिनुहोस्=帰してください"}, {"पैसा घर पठाइदिनुहोस्।", ""}, {"एकछिन बुबालाई हेरिदिनुहोस्।", "हेरिदिनुहोस्=見ていてください"},
            {"तीन भनेपछि उठाउनुहोस्।", "तीन भनेपछि=3と言ったら उठाउनुहोस्=持ち上げてください"}, {"यो झोला गह्रुङ्गो छ।", "गह्रुङ्गो=重い"}, {"टाउको गह्रौँ भएको छ।", "गह्रौँ=重い"}, {"अब काम गरौँ।", ""},
            {"चिसो भयो तताइदिऊँ?", "चिसो भयो=冷めました"}, {"आज चिसो भयो।", ""}})
            eq(hints("ne", "ja", p[0]), p[1], "care " + p[0]);
        for (String[] p : new String[][]{
            {"कत्तिको दुख्छ", "कत्तिको दुख्छ?"}, {"को को आउँदै हुनुहुन्छ", "को को आउँदै हुनुहुन्छ?"}, {"को आउँछ यहाँ", "को आउँछ यहाँ?"}, {"थप भात दिऊँ", "थप भात दिऊँ?"}, {"शौचालय लैजाऊँ", "शौचालय लैजाऊँ?"},
            {"चिया कि कफी", "चिया कि कफी?"}, {"शौचालय जानुहुन्छ", "शौचालय जानुहुन्छ?"}, {"उहाँ पानी पिउनुहुन्छ", "उहाँ पानी पिउनुहुन्छ।"}, {"एउटा कुरा सोधौँ", "एउटा कुरा सोधौँ?"},
            {"उहाँले औषधि नदिऊँ भन्नुभयो", "उहाँले औषधि नदिऊँ भन्नुभयो।"}, {"अलि कति मात्र खानुभयो", "अलिकति मात्र खानुभयो।"}})
            eq(PlamoTranslator.written(p[0]), p[1], "care, written " + p[0]);
        // ja -> vi terms: the longest one only, in table order
        List<String[]> postures = java.util.Arrays.asList(new String[]{"座位", "ngồi"}, new String[]{"端座位", "mép giường"}, new String[]{"側臥位", "nghiêng"}, new String[]{"左側臥位", "nghiêng trái"});
        for (String[] p : new String[][]{{"端座位になってください。", "[端座位=mép giường?]"}, {"左側臥位から座位にします。", "[座位=ngồi?, 左側臥位=nghiêng trái?]"},
            {"座位と端座位です。", "[座位=ngồi?, 端座位=mép giường?]"}, {"立ってください。", "[]"}})
            eq(Glossary.longestHints(p[0], postures).toString(), p[1], "longest " + p[0]);
        // a carer's report: who gave the medicine, who did it (measured 2026-12-24)
        for (String[] p : new String[][]{
            {"दिउँसोको औषधि मैले खुवाएँ।", "खुवाएँ=飲ませる"}, {"औषधि अझै खुवाएको छैन।", "खुवाएको=飲ませる"}, {"औषधि खुवाइयो?", "खुवाइयो=飲ませる"},
            {"औषधि र भात खुवाएँ।", ""}, {"औषधि खाएपछि उहाँलाई खाना पनि खुवाएँ।", ""}, {"खाना खाएपछि औषधि खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"},
            {"औषधि पानीमा घोलेर खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"}, {"औषधि खाएर दूध खुवाएँ।", ""}, {"अर्को बिरामीको नाम के हो?", ""}, {"म अर्को कोठामा सरेको छु।", ""}, {"उहाँलाई खाना खुवाएँ।", ""}, {"अहिले औषधि नखुवाउनुहोस्।", ""}, {"उहाँलाई पानी मैले पिलाएँ।", "पिलाएँ=飲ませる"},
            {"औषधि खाना अघि खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"}, {"औषधि खाना पछि खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"}, {"औषधि खानासँग खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"},
            {"बेलुकाको औषधि खाना खाएपछि खुवाएँ।", "खुवाएँ=飲ませる"}, {"औषधि खाना खानुअघि खुवाउनुभयो?", "खुवाउनुभयो=飲ませる"}, {"औषधि पछि भात खुवाउनुहोस्।", "खुवाउनुहोस्=食べさせてください"}, {"औषधि दिएर खाना खुवाएँ।", ""},
            {"औषधि दिएपछि खाना अघि फलफूल खुवाउनुहोस्।", "खुवाउनुहोस्=食べさせてください"}, {"औषधि दिनुहोस् र खाना सँग फलफूल खुवाउनुहोस्।", "खुवाउनुहोस्=食べさせてください"}, {"औषधि र खानासँग रोटी खुवाउनुहोस्।", ""}, {"औषधिपछि खाना अघि सुप खुवाउनुहोस्।", "खुवाउनुहोस्=食べさせてください"}, {"औषधि र खाना सँगै खुवाउनुहोस्।", ""}, {"औषधि अनि खाना पछि खुवाएँ।", ""}, {"औषधि र दूध खाना पछि खुवाउनुहोस्।", ""}, {"औषधि र फलफूल खुवाएँ।", ""},
            {"औषधि खानामा मिसाएर खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"}, {"औषधि खाना पछि मैले उहाँलाई खुवाएँ।", "खुवाएँ=飲ませる"},
            {"औषधि खाना पछि पानीसँग खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"}, {"औषधि खाना पछि मनतातो पानीसँग खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"}, {"औषधि खाना पछि सधैं खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"},
            {"खाना पछि पानीसँग खुवाउनुहोस्।", ""}, {"औषधि खाना पछि पानी खुवाउनुहोस्।", ""}, {"औषधि खाना पछि पानीसँग रोटी खुवाउनुहोस्।", ""}, {"औषधि र खाना पछि पानीसँग खुवाउनुहोस्।", ""},
            {"औषधि खाना पछि केरा खुवाउनुहोस्।", ""}, {"औषधि खाना पछि खिचडी खुवाउनुहोस्।", ""}, {"औषधि तथा खाना पछि खुवाउनुहोस्।", ""}, {"औषधि नदिई खाना पछि उहाँलाई खुवाउनुहोस्।", ""}, {"औषधि बन्द गरेर खाना पछि खुवाउनुहोस्।", ""}, {"औषधि नर्सले खाना पछि खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"},
            {"औषधि खाना खानुभन्दा पहिले खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"}, {"औषधि खाना पहिले खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"}, {"औषधि खाना भन्दा पहिले खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"}, {"औषधि खाना पछि बिस्तारै खुवाउनुहोस्।", "खुवाउनुहोस्=飲ませる"},
            {"मलाई पनि सर्यो।", "सर्यो=うつる"}, {"म नयाँ घरमा सरेँ।", ""}, {"घर सर्यो।", ""}, {"अर्को बिरामीको औषधि दिएँ।", "अर्को=別の"}, {"अर्को बिरामी बोलाउनुहोस्।", ""}})
            eq(hints("ne", "ja", p[0]), p[1], "gave " + p[0]);
        for (String[] p : new String[][]{
            {"तपाईंलाई उठ्न सघाऔं?", "तपाईंलाई उठ्न मद्दत गरौं?"}, {"म सघाऊँ?", "म सघाऊँ?"}, {"एकचोटि सघाउनुस् न।", "अलि सघाइदिनुस् न।"},
            {"त्यो औषधि मैले होइन, नर्सले दिनुभएको हो।", "त्यो औषधि नर्सले दिनुभएको हो, मैले होइन।"}, {"मैले होइन, डाक्टरले भन्नुभएको हो।", "मैले होइन, डाक्टरले भन्नुभएको हो।"}})
            eq(SourceWords.ne(p[0]), p[1], "helped " + p[0]);
        eq(SourceWords.ne("म आज नुहाएँ।"), "मैले आज नुहाएँ।", "I bathed");
        eq(SourceWords.ne("औषधि खान नबिर्स्नुहोला।"), "औषधि खान नबिर्सनुहोस्।", "please do not forget");
        eq(SourceWords.ne("औषधि खान नबिर्सनुहोस्।"), "औषधि खान नबिर्सनुहोस्।", "do not forget");
        eq(SourceWords.ne("औषधि खान बिर्सिनँ।"), "औषधि खान बिर्सेको छैन।", "I did not forget");
        eq(SourceWords.ne("अहिले हजुरआमाको चश्मा नफुकाल्नुहोस्।"), "अहिलेलाई हजुरआमाको चश्मा नफुकाल्नुहोस्।", "not now: do not take off");
        // not now, in the middle or at the end; there has been a stool
        for (String[] p : new String[][] {
                {"उहाँको चश्मा अहिले नफुकाल्नुहोस्।", "अहिलेलाई उहाँको चश्मा नफुकाल्नुहोस्।"},
                {"उहाँको परिवारलाई अहिले नभन्नुहोस्।", "अहिलेलाई उहाँको परिवारलाई नभन्नुहोस्।"},
                {"लुगा नफेर्नुहोस् है, अहिले।", "अहिलेलाई लुगा नफेर्नुहोस् है।"},
                {"कृपया पानी नदिनुहोस् अहिले।", "कृपया अहिलेलाई पानी नदिनुहोस्।"},
                {"यहाँ अहिले नजानुहोस्।"},
                {"लुगा अहिले फेर्नुहोस्।"},
                {"अहिलेसम्म दिसा भयो।", "अहिलेसम्म दिसा भएको छ।"},
                {"आज दिसा भयो।"},
                {"दुखेन भने अहिले औषधि नदिनुहोस्।"},
                {"अहिले नै नजानुहोस्।"},
                {"प्रेसरको औषधि नदिनुहोस्।"},
                {"हिजोको खाना नदिनुहोस्।"},
                {"कुखुराको मासु नदिनुहोस्।"},
                {"बिरामीको औषधि नदिनुहोस्।", "बिरामीलाई औषधि नदिनुहोस्।"},
                {"उहाँहरूको औषधि नदिनुहोस्।", "उहाँहरूलाई औषधि नदिनुहोस्।"},
        }) eq(SourceWords.ne(p[0]), p[p.length - 1], "for now " + p[0]);
        eq(SourceWords.ne("अहिले उहाँको बेडको बार तल नझार्नुहोस्।"), "अहिलेलाई उहाँको बेडको बार तल नझार्नुहोस्।", "not now: do not lower");
        eq(SourceWords.ne("अहिले नुहाउनुहोस्।"), "अहिले नुहाउनुहोस्।", "bathe now: no negation");
        eq(SourceWords.ne("हजुरआमाको पानी नदिनुहोस्।"), "हजुरआमालाई पानी नदिनुहोस्।", "do not give grandmother water");
        loanWords1231();
        careLoans1231();
        eq(SourceWords.ne("उहाँको हार्ड रेट धेरै छ।"), "उहाँको हार्ट रेट धेरै छ।", "heart rate misheard");
        eq(SourceWords.ne("हार्ड अट्याक भयो।"), "हार्ट अट्याक भयो।", "heart attack misheard");
        eq(SourceWords.ne("हार्ड कपी दिनुहोस्।"), "हार्ड कपी दिनुहोस्।", "hard copy stays");
        eq(SourceWords.ne("सूची अत्यावधिक गर्नुहोस्।"), "सूची अद्यावधिक गर्नुहोस्।", "updated misheard");
        eq(JaRequests.forNepali("『とろみA』にて違和感なく飲めた。"), "『とろみ剤A段階』にて違和感なく飲めた。", "thickener level");
        eq(JaRequests.forNepali("トロミなしの水分ではむせた。"), "とろみ剤なしの水分ではむせた。", "no thickener");
        eq(JaRequests.forNepali("とろみ付きのお茶を出した。"), "とろみ剤を入れたお茶を出した。", "with thickener");
        eq(JaRequests.forNepali("お茶にとろみをつけないでください。"), "お茶にとろみ剤を入れないでください。", "no thickener, request");
        eq(JaRequests.forNepali("とろみが強すぎます。"), "とろみが強すぎます。", "thickness stays");
        eq(JaRequests.forNepali("髭もそれました。"), "髭も剃れました。", "beard shaved");
        eq(JaRequests.forNepali("それました。"), "それました。", "それ stays");
        eq(JaRequests.forNepali("残留音もクリアでした。"), "残留音もありませんでした。", "no residue sound");
        eq(JaRequests.forNepali("友だちと会う時間を間違えないでください。"), "友だちと会う時間を間違えないでください。", "one thing: 間違えない stays");
        eq(JaRequests.forNepali("田中さんは糖尿病なので、甘いものは控えています。"), "田中さんは糖尿病なので、甘いものは控えています。", "控えています stays");
        eq(JaRequests.forNepali("インスリンの前にある箱を取ってください。"), "インスリンの前にある箱を取ってください。", "a place stays");
        eq(JaRequests.forNepali("鼻水を2口すすった。"), "鼻水を2口すすった。", "runny nose stays");
        eq(JaRequests.forNepali("味噌汁を2口飲まれた。"), "味噌汁を2すすり飲まれた。", "soup sips");
        eq(JaRequests.forNepali("ベッドから立ち上がる時にふらつきがあります。"), "ベッドから立ち上がる時に足元がふらつきます。", "unsteady feet");
        eq(JaRequests.forNepali("めまいでふらつきがあります。"), "めまいでふらつきがあります。", "dizziness stays");
        eq(JaRequests.forNepali("酸素は2リットルで続けてください。"), "酸素は2リットルのまま続けてください。", "oxygen flow");
        eq(JaRequests.forNepali("肩で息をしています。"), "肩を大きく動かして苦しそうに息をしています。", "laboured breathing");
        eq(JaRequests.forNepali("洗濯物は乾いたら、名前を確かめてから戻してください。"), "洗濯物は乾いたら、名前を確かめてから元の場所に戻してください。", "put the laundry back");
        eq(JaRequests.forNepali("この方は甘いものが好きですが、食べ過ぎないようにしてください。"), "この方は甘いものが好きですが、食べ過ぎさせないでください。", "do not let them overeat");
        eq(JaRequests.forNepali("あなたも食べ過ぎないようにしてください。"), "あなたも食べ過ぎないようにしてください。", "yourself stays");
        eq(JaRequests.forNepali("誰も見ていないときに、勝手に薬を飲まないように注意してください。"), "誰も見ていないときに、利用者さんが勝手に薬を飲まないように気をつけてください。", "the resident's medicine");
        eq(JaRequests.forNepali("話がかみ合いません。"), "話のつじつまが合いません。", "talk does not fit");
        eq(JaRequests.forNepali("とろみの濃さは、人によって違います。"), "とろみ剤の濃さは、人によって違います。", "thickness of the thickener");
        eq(JaRequests.forNepali("病気のことを聞かれたら、看護師に代わってください。"), "病気のことを聞かれたら、看護師に答えてもらってください。", "hand over to the nurse");
        eq(JaRequests.forNepali("電話をリーダーに代わってください。"), "電話をリーダーに渡してください。", "hand the phone over");
        eq(JaRequests.forNepali("私に代わってください。"), "私に代わってください。", "me: stays");
        eq(JaRequests.forNepali("看護師に代わってもらいました。"), "看護師に代わってもらいました。", "past: stays");
        eq(JaRequests.forNepali("203号室の佐藤さんを担当してください。"), "203号室の佐藤さんの担当をしてください。", "take charge of");
        eq(JaRequests.forNepali("私が鈴木さんを担当しています。"), "私が鈴木さんを担当しています。", "担当: statement stays");
        eq(JaRequests.forNepali("粉薬はとろみ剤を入れた水で飲んでもらってください。"), "粉薬はとろみ剤を入れた水で飲ませてください。", "have them take medicine");
        eq(JaRequests.forNepali("お薬はご自分で飲んでもらってください。"), "お薬はご自分で飲んでもらってください。", "by themselves: stays");
        eq(JaRequests.forNepali("お茶を飲んでもらってください。"), "お茶を飲んでもらってください。", "not medicine: stays");
        eq(JaRequests.forNepali("薬は自分の手で飲んでもらってください。"), "薬は自分の手で飲んでもらってください。", "taken by themselves or by another: stays");
        eq(JaRequests.forNepali("お薬は一人で飲んでもらってください。"), "お薬は一人で飲んでもらってください。", "taken by themselves or by another: stays");
        eq(JaRequests.forNepali("薬は自分でお水と一緒に飲んでもらってください。"), "薬は自分でお水と一緒に飲んでもらってください。", "taken by themselves or by another: stays");
        eq(JaRequests.forNepali("薬はご家族に飲んでもらってください。"), "薬はご家族に飲んでもらってください。", "taken by themselves or by another: stays");
        eq(JaRequests.forNepali("ご本人に、お薬を飲んでもらってください。"), "ご本人に、お薬を飲んでもらってください。", "taken by themselves or by another: stays");
        eq(JaRequests.forNepali("朝の薬は白湯で飲んでもらってください。"), "朝の薬は白湯で飲ませてください。", "have them take medicine 2");
        eq(JaRequests.forNepali("麦茶を2口飲まれる。"), "麦茶を2すすり飲まれる。", "sips of a drink");
        eq(JaRequests.forNepali("紅茶はひと口ずつ召し上がる。"), "紅茶は1すすり召し上がる。", "sips, honorific");
        eq(JaRequests.forNepali("お茶をふた口ほど飲まれました。"), "お茶を約2すすり飲まれました。", "sips, about");
        eq(JaRequests.forNepali("ご飯を2口食べられた。"), "ご飯を2口食べられた。", "food: mouthfuls stay");
        eq(JaRequests.forNepali("4時前に食べてしまうのがとてもいいです。"), "4時前に食べてしまうのがとてもいいです。", "とても is no 〜ても: a recommendation, not a permission");
        eq(JaRequests.forNepali("座ってもいいです。"), "座ってもかまいません。", "a permission stays");
        eq(SourceWords.ne("अहिले बिरामीको खाना नदिनुहोस्।"), "अहिलेलाई बिरामीलाई खाना नदिनुहोस्।", "not now: do not give the patient food");
        eq(SourceWords.ne("बिरामीको औषधि अरूलाई नदिनुहोस्।"), "बिरामीको औषधि अरूलाई नदिनुहोस्।", "the patient's medicine to others");
        eq(SourceWords.ne("बिरामीको पानी दिनुहोस्।"), "बिरामीको पानी दिनुहोस्।", "give: not touched");
        eq(SourceWords.ne("आमाको दूध नदिनुहोस्।"), "आमाको दूध नदिनुहोस्।", "breast milk");
        eq(SourceWords.ne("तपाईंको पानी नदिनुहोस्।"), "तपाईंको पानी नदिनुहोस्।", "the listener's");
        eq(SourceWords.ne("अहिले चश्मा फुकाल्नुहोस्।"), "अहिले चश्मा फुकाल्नुहोस्।", "take off now");
        eq(SourceWords.ne("उहाँ अहिले सुत्नुभयो, नउठाउनुहोस्।"), "उहाँ अहिले सुत्नुभयो। नउठाउनुहोस्।", "अहिले not at the head");
        for (String[] p : new String[][]{
            {"Anh phụ em với!", "Anh hãy giúp em!"}, {"Hãy phụ tôi 1 tay.", "Hãy giúp tôi một tay."}, {"Em phụ chị nhé.", "Em sẽ giúp chị nhé."}, {"Để em phụ cho.", "Em sẽ giúp cho."}, {"Chị hỗ trợ em một chút ạ.", "Chị giúp em một chút ạ."}, {"Tác dụng phụ của thuốc này là gì?", "Tác dụng phụ của thuốc này là gì?"},
            {"Đó chỉ là phản ứng phụ với thuốc.", "Đó chỉ là phản ứng phụ với thuốc."}, {"Bác há miệng ra ạ.", "Bác hãy há miệng ra ạ."}, {"Bác ngồi thẳng lên ạ.", "Bác hãy ngồi thẳng lên ạ."}, {"Bác xích ra một chút.", "Bác hãy nhích ra một chút."},
            {"Bác sĩ quay lại ạ.", "Bác sĩ quay lại ạ."}, {"Bà ngồi dậy rồi ạ.", "Bà ngồi dậy rồi ạ."}, {"Cháu đến ngay đây.", "Cháu sẽ đến ngay."}, {"Để cháu đi hỏi.", "Tôi sẽ đi hỏi."}, {"Em bận chút, chị chờ nhé.", "Em bận chút, chị hãy chờ nhé."},
            {"Bác ăn thêm cơm không ạ?", "Bác muốn ăn thêm cơm không ạ?"}, {"Bác nuốt chưa ạ?", "Bác đã nuốt xong chưa ạ?"}, {"Bà chỉ ăn có mấy miếng.", "Bà chỉ ăn được vài miếng."}, {"Đau có nhiều không ạ?", "Đau nhiều không ạ?"},
            {"Nước có nóng không ạ?", "Nước có nóng quá không ạ?"}, {"Có nước nóng không ạ?", "Có nước nóng không ạ?"}, {"Hôm nay làm gì ạ?", "Hôm nay chúng ta làm gì ạ?"}, {"Sáng rồi, bà dậy thôi.", "Sáng rồi, bà hãy dậy nhé."}})
            eq(ViNormalizer.forViJa(p[0]), p[1], "care " + p[0]);
        for (String[] p : new String[][]{
            {"Bác tháo răng ra ạ.", "tháo răng=入れ歯を外す"}, {"Em đang dở tay.", "dở tay=手が離せない"}, {"Bà mắc đi vệ sinh.", "mắc đi vệ sinh=トイレに行きたい"}, {"Bà đi vệ sinh rồi.", ""}, {"Cơm nguội rồi ạ.", "nguội rồi=冷めてしまいました"},
            {"Cơm nguội ngắt.", "nguội ngắt=冷めきっている"}, {"Sáng rồi, bà hãy dậy nhé.", "Sáng rồi=朝ですよ"}, {"Bác cúi xuống ạ.", "cúi xuống=前にかがむ"}, {"Em sẽ giúp chị một tay nhé.", "giúp chị một tay=手伝います"}, {"Giúp em một tay.", "Giúp em một tay=手伝ってください"}})
            eq(hints("vi", "ja", p[0]), p[1], "care " + p[0]);
        for (String[] p : new String[][]{
            {"Bác mang giày vào ạ.", "Bác hãy đi giày vào ạ."}, {"Cô mang giày cỡ mấy?", "Cô đi giày cỡ mấy?"}, {"Mang giày của bà lại đây.", "Hãy mang giày của bà lại đây."}, {"Mở tivi to lên giúp bà.", "Hãy vặn to tivi lên giúp bà."}, {"Mở tivi lên đi.", "Hãy mở tivi lên đi."}, {"Bà muốn phụ em nấu cơm.", "Bà muốn giúp nấu cơm."},
            {"Bác có bỏ đường không ạ?", "Bác muốn thêm đường không ạ?"}, {"Con trai tôi mai đến.", "Con trai tôi ngày mai đến."}, {"Chị Mai đến rồi.", "Chị Mai đến rồi."},
            {"Đừng đi ngoài đó ra quần nhé.", "Đừng đi ngoài đó ra quần nhé."}, {"Bà đi ngoài đó với máu.", "Bà đi ngoài đó với máu."}, {"Bà đi ngoài đó xem tã có bẩn không.", "Bà đi ngoài đó xem tã có bẩn không."}, {"Ra đi ngoài đó với bà đi.", "Ra đi ra ngoài đó với bà đi."}})
            eq(ViNormalizer.forViJa(p[0]), p[1], "care " + p[0]);
        for (String[] p : new String[][]{
            {"Bà tè ra giường rồi.", "tè ra giường=ベッドでおしっこをする"}, {"Bà đi ngoài rồi.", "đi ngoài=便が出る"}, {"Bà đi ra ngoài rồi.", ""}, {"Ông đi ngoài trời lạnh lắm.", ""}, {"Để bà yên.", "Để bà yên=そっとしておいてください"}, {"Để bà yên tâm.", ""},
            {"Ông nhổ thuốc ra rồi.", "nhổ thuốc ra=薬を吐き出す"}, {"Bà không muốn làm gì cả.", "không muốn làm gì cả=何もしたくない"}, {"Xà phòng vào mắt rồi.", "vào mắt=目に入る"}, {"Nhìn vào mắt tôi.", ""}, {"Bác nhìn thẳng vào mắt.", ""}, {"Em nhỏ thuốc vào mắt.", "nhỏ thuốc=薬をさす"},
            // to go out; how long it takes; em in a question is the listener
            {"Ông đi ra ngoài vườn rồi.", ""}, {"Bà muốn đi ngoài chơi.", ""}, {"Bà đi ngoài lỏng.", "đi ngoài=便が出る"}, {"Bà đi ngoài đấy.", ""}, {"Bà đi ngoài đó rồi.", ""}, {"Bà đi ngoài đó lỏng lắm.", ""}, {"Bà đi ngoài đó chưa?", ""}, {"Bà không đi ngoài đó được.", ""}, {"Đi ngoài kia lạnh lắm.", ""}, {"Bà đi ngoài kia.", ""}, {"Ông đi ngoài đó chơi đi.", ""}, {"Cháu đi ngoài đó làm gì?", ""}, {"Bà đi ngoài đó ba lần rồi.", ""}, {"Đừng đi ngoài đó, lạnh lắm.", ""}, {"Bà đi ngoài đó, thay tã nhé.", "đi ngoài=便が出る"}, {"Bà đi ngoài đó xem tã có bẩn không.", "đi ngoài=便が出る"}, {"Hôm qua con trai em gọi, nó hỏi bà khỏe không?", "con trai em=私の息子"}, {"Con trai em mấy tuổi rồi, đi học chưa?", "Con trai em=息子さん"}, {"Lâu không ạ?", "Lâu không=時間がかかりますか"}, {"Có lâu không chị?", "Có lâu không=時間がかかりますか"}, {"Lâu chưa ạ?", "Lâu chưa=もう長いですか"},
            {"Chờ có lâu không ạ?", "Chờ có lâu không=長く待ちますか"}, {"Bà bị đau lâu chưa?", ""}, {"Lâu không gặp chị.", ""},
            {"Con trai em mấy tuổi rồi?", "Con trai em=息子さん"}, {"Con gái cháu tên gì?", "Con gái cháu=娘さん"}, {"Con trai em ngày mai đến.", "Con trai em=私の息子"}, {"Tôi có một phòng cho con trai của em.", ""}, {"Con gái em không ăn cơm.", "Con gái em=私の娘"}, {"Con trai em gái tôi ngày mai đến.", ""}, {"Con trai tôi 5 tuổi.", "Con trai tôi=息子"},
            {"Em nhớ mẹ lắm.", "nhớ=会いたい"}, {"Em nhớ nhà.", "nhớ=恋しい"}, {"Bà có nhớ uống thuốc không?", ""}, {"Em mời chị ăn tối nhé.", "mời=ごちそうする"}, {"Đút thuốc cho bà đi em.", "Đút thuốc=薬を口に入れる"},
            {"Uống nước ấm nhé.", "nước ấm=お湯"}, {"Nước ấm quá.", ""}, {"Cá này sống ở vùng nước ấm.", ""}, {"Tôi thi trượt nên buồn lắm.", "thi trượt=試験に落ちる"}, {"Cậu ấy thắng cuộc thi trượt băng.", ""}, {"Bỏ lá thư này vào hòm thư giúp tôi.", ""},
            {"Em không có tiền lẻ.", "tiền lẻ=小銭"}})
            eq(hints("vi", "ja", p[0]), p[1], "care " + p[0]);
        // whose son, whose daughter: con trai bà khi nào đến? was read as 娘さんはいつ来ますか
        for (String[] p : new String[][]{
            {"Con trai bà khi nào đến?", "Con trai bà=息子さん"}, {"Hôm nay con trai của bà có đến không ạ?", "con trai của bà=息子さん"}, {"Con trai tôi ngày mai đến.", "Con trai tôi=息子"}, {"Bà ấy nhớ con trai bà ấy lắm.", "con trai bà ấy=息子さん nhớ=会いたい"}, {"Con gái bà đến rồi.", "Con gái bà=娘さん"}, {"Con gái út của bà mới sinh em bé.", "Con gái út của bà=末の娘さん sinh em bé=赤ちゃんを産む"}, {"Con trai cả của tôi ở Tokyo.", "Con trai cả của tôi=長男"}, {"Cháu trai tôi mới đến.", ""}, {"Tôi là con gái bà ấy.", ""}, {"Đây là con gái của bạn tôi.", ""}, {"Ông gửi thư cho con trai của ông Sharon.", ""}, {"Con gái ông ta ở Nga.", "Con gái ông ta=娘さん"}, {"Chúng cháu bác sắp đi học.", ""},
            {"Con không thể mang tất cả theo.", ""}, {"Bác mang tất vào ạ.", "mang tất=靴下を履く"}, {"Chị không muốn làm gì mà không có em.", ""}, {"Để nguội rồi hãy ăn.", ""}, {"Tôi sẽ để anh yên.", "để anh yên=そっとしておく"}, {"Họ không để tôi yên.", ""}, {"Con gái ông gọi điện đến ạ.", "Con gái ông=娘さん"},
            {"Cô ấy là con gái.", ""}, {"Con rể bà khi nào đến?", "Con rể bà=お婿さん"}, {"Cháu bà dễ thương quá ạ.", "Cháu bà=お孫さん"}, {"Bà có mấy cháu rồi ạ?", "cháu=お孫さん"}, {"Cháu đến ngay ạ.", ""}})
            eq(hints("vi", "ja", p[0]), p[1], "family " + p[0]);
        for (String[] p : new String[][]{
            {"आज तपाईंको भाइ आउनुहुन्छ।", "भाइ=弟さん"}, {"मेरो भाइ भोलि आउँछ।", "भाइ=弟"}, {"भाइ, यता आऊ।", ""}, {"नातिनीले यो चित्र बनाएकी हो।", "नातिनी=孫娘"}, {"तपाईंको नातिनी कहिले आउनुहुन्छ?", "तपाईंको नातिनी=お孫さん"}, {"मेरो नातिनी भोलि आउँछ।", "नातिनी=孫娘"}, {"नाति नातिनी आउँछन्।", ""}, {"सक्नुहुन्छ भने मलाई समात्नुहोस्!", ""}, {"बुहारीको बच्चा भयो।", "बच्चा भयो=赤ちゃんが生まれました"}, {"छोराले खबर छोड्नुभएको छ।", "खबर=伝言"}, {"के खबर छ?", ""},
            {"मलाई समातेर हिँड्नुहोस्।", "मलाई समातेर=私につかまって"}, {"मलाई समात्नुहोस्।", "मलाई समात्नुहोस्=私につかまってください"},
            {"नुन धेरै भयो।", "धेरै भयो=多すぎます"}, {"धेरै भयो भेट नभएको।", ""}, {"राति बाहिर भौंतारिनुहुन्छ।", "भौंतारिनुहुन्छ=歩き回る"}, {"घर्रामा राखेको छु।", "घर्रा=引き出し"}, {"यो ताबिज आमाले दिनुभएको हो।", "ताबिज=お守り"}})
            eq(hints("ne", "ja", p[0]), p[1], "family " + p[0]);
        // she has not slept well for a long time: lâu rồi bà không ngủ ngon was read as 久しぶりにぐっすり眠れました, बाहिर नगएको धेरै दिन भयो as 久しぶりのお出かけ
        for (String[] p : new String[][]{
            {"Lâu rồi bà không ngủ ngon.", "Từ lâu bà không ngủ ngon."}, {"Con trai bà đã lâu không đến.", "Từ lâu con trai bà không đến."}, {"Lâu rồi không ra ngoài.", "Từ lâu không ra ngoài."}, {"Lâu rồi bà không gặp con trai.", "Từ lâu bà không gặp con trai."},
            {"Lâu rồi không gặp chị.", "Lâu rồi không gặp chị."}, {"Lâu rồi tôi không gặp anh.", "Lâu rồi tôi không gặp anh."}, {"Lâu rồi mới ăn phở.", "Lâu rồi mới ăn phở."}, {"Bao lâu rồi bà chưa tắm?", "Bà không tắm bao lâu rồi?"}, {"Mấy ngày rồi bác chưa đi ngoài ạ?", "Bác không đi ngoài mấy ngày rồi ạ?"},
            {"Bao lâu rồi bà ở đây?", "Bao lâu rồi bà ở đây?"}, {"Bao lâu rồi chú không gặp cháu nhỉ?", "Chú không gặp cháu bao lâu rồi nhỉ?"}, {"Con gái tôi mai mới về.", "Con gái tôi ngày mai sẽ về."}, {"Tuần sau mới mở cửa.", "Tuần sau sẽ mở cửa."}, {"Tuần sau bác sĩ mới đến.", "Tuần sau bác sĩ mới đến."}, {"Mai mới về.", "Mai mới về."},
            {"Bà ba ngày chưa đi ngoài.", "Ba ngày rồi bà chưa đi ngoài."}, {"Đến giờ bà vẫn chưa dậy.", "Đến bây giờ bà vẫn chưa dậy."}, {"Bà mới ngủ thôi.", "Bà vừa mới ngủ."}, {"Bà mới mua áo.", "Bà mới mua áo."},
            // có ... đâu: it is not so (12-25); a question stays one
            {"Bà có đau đâu.", "Bà không đau đâu."}, {"Tôi có muốn đi viện đâu.", "Tôi không muốn đi viện đâu."}, {"Một mình tôi có nâng nổi đâu.", "Một mình tôi không nâng nổi đâu."}, {"Có phải tại tôi đâu.", "Không phải tại tôi đâu."}, {"Tôi có làm vỡ đâu, nó tự rơi.", "Tôi không làm vỡ đâu, nó tự rơi."}, {"Mẹ tôi có khỏe đâu mà đi làm.", "Mẹ tôi không khỏe nên không đi làm."}, {"Ông có đau ở đâu không?", "Ông có đau ở đâu không?"}, {"Bà có đau đâu không ạ?", "Bà có đau đâu không ạ?"}, {"Chị có biết bà đi đâu?", "Chị có biết bà đi đâu?"}, {"Bà có đau đâu?", "Bà có đau đâu?"}, {"Tôi không có đau đâu.", "Tôi không có đau đâu."}, {"Đi ngoài mất nhiều tiền lắm.", "Đi ra ngoài mất nhiều tiền lắm."},
            {"Lâu không ạ?", "Lâu không ạ?"}, {"Lâu chưa chị?", "Lâu chưa?"}, {"Lâu không ra ngoài.", "Từ lâu không ra ngoài."}, {"Bà muốn đi ngoài chơi.", "Bà muốn đi ra ngoài chơi."}, {"Bà đi ngoài đó rồi.", "Bà đi ngoài đó rồi."}, {"Bà đi ngoài đó lỏng lắm.", "Bà đi ngoài đó lỏng lắm."}, {"Bà đi ngoài đó trong quần.", "Bà đi ngoài đó trong quần."}, {"Bà đi ngoài đó bẩn hết.", "Bà đi ngoài đó bẩn hết."}, {"Bà đi ngoài đó xong chưa?", "Bà đã đi ngoài đó xong chưa?"}, {"Bà không đi ngoài đó được.", "Bà không đi ngoài đó được."}, {"Ông đi ngoài đó chơi đi.", "Ông đi ra ngoài đó chơi đi."}, {"Bà muốn đi ngoài đó với cháu.", "Bà muốn đi ra ngoài đó với cháu."}, {"Đi ngoài kia lạnh lắm.", "Đi ra ngoài kia lạnh lắm."}, {"Bà đi ngoài kia, nhanh lên.", "Bà đi ra ngoài kia, nhanh lên."}, {"Đi ngoài đấy mà xem.", "Đi ra ngoài đấy mà xem."}, {"Cháu đi ngoài đó làm gì?", "Cháu đi ra ngoài đó làm gì?"}, {"Bà đi ngoài rồi đấy ạ.", "Bà đi ngoài rồi đấy ạ."}, {"Đừng đi ngoài đó, lạnh lắm.", "Đừng đi ra ngoài đó, lạnh lắm."}, {"Bà không ăn, bà chờ.", "Bà không ăn, bà chờ."}, {"Em bận chút, chị chờ nhé.", "Em bận chút, chị hãy chờ nhé."}})
            eq(SourceWords.vi(p[0]), p[1], "how long " + p[0]);
        // a short answer: already done, not "I will" (では、飲みます)
        for (String[] p : new String[][]{
            {"Rồi, tôi uống rồi.", "Vâng, tôi đã uống rồi."}, {"rồi, cháu làm rồi ạ", "vâng, cháu đã làm rồi ạ"}, {"Rồi ạ, cháu gọi rồi.", "Vâng ạ, cháu đã gọi rồi."},
            {"Rồi, ăn rồi.", "Vâng, đã ăn rồi."}, {"Rồi, tôi đã tắm rồi.", "Vâng, tôi đã tắm rồi."}, {"Rồi, con gái tôi đến rồi.", "Vâng, con gái tôi đã đến rồi."},
            {"Rồi, bác Lan uống thuốc rồi.", "Vâng, bác Lan đã uống thuốc rồi."}, {"Rồi, bà ấy ngủ rồi.", "Vâng, bà ấy đã ngủ rồi."},
            {"Rồi, tôi hiểu rồi.", "Rồi, tôi hiểu rồi."}, {"Rồi, đến giờ rồi.", "Rồi, đến giờ rồi."}, {"Rồi, tôi chưa uống.", "Rồi, tôi chưa uống."},
            {"Rồi, bây giờ tôi uống.", "Rồi, bây giờ tôi uống."}, {"Uống rồi, ăn rồi.", "Uống rồi, ăn rồi."},
            {"Rồi, tôi sẽ uống rồi.", "Rồi, tôi sẽ uống rồi."}, {"Rồi, tôi sắp đi rồi.", "Rồi, tôi sắp đi rồi."}, {"Rồi, trời mưa rồi.", "Rồi, trời mưa rồi."}, {"Rồi, ba ngày rồi.", "Rồi, ba ngày rồi."}, {"Rồi, Ba ngày rồi.", "Rồi, Ba ngày rồi."}, {"Rồi, ông ấy chết rồi.", "Rồi, ông ấy chết rồi."}, {"Rồi, bà ngã rồi.", "Rồi, bà bị ngã rồi."}, {"Rồi, bà đi rồi.", "Rồi, bà đi rồi."}, {"Rồi, cháu nhớ rồi.", "Rồi, cháu nhớ rồi."}, {"Rồi, tôi có uống rồi.", "Rồi, tôi có uống rồi."}, {"Rồi, tôi khỏe rồi.", "Vâng, tôi đã khỏe rồi."}})
            eq(SourceWords.vi(p[0]), p[1], "already done " + p[0]);
        for (String[] p : new String[][]{
            {"धेरै दिन भयो बाहिर नगएको।", "धेरै दिनदेखि बाहिर गएको छैन।"}, {"छोरा नआएको दुई महिना भयो।", "दुई महिनादेखि छोरा आएको छैन।"}, {"दुई जना चाहिन्छ उठाउन।", "उठाउन दुई जना चाहिन्छ।"}, {"दुई जना चाहिन्छ भोलि।", "दुई जना चाहिन्छ भोलि।"}, {"नुहाउनु नभएको एक हप्ता भयो।", "एक हप्तादेखि नुहाउनुभएको छैन।"}, {"दिसा नभएको तीन दिन भयो।", "तीन दिनदेखि दिसा भएको छैन।"},
            {"धेरै दिन भयो नभेटेको।", "धेरै दिन भयो नभेटेको।"}, {"धेरै समय भयो भेट नभएको।", "धेरै समय भयो भेट नभएको।"}, {"धेरै समय भयो छोरीसँग भेट नभएको।", "धेरै समयदेखि छोरीसँग भेट भएको छैन।"}, {"मैले नुहाएको दुई दिन भयो।", "मैले नुहाएको दुई दिन भयो।"}, {"नाचेको एक घण्टा भयो।", "नाचेको एक घण्टा भयो।"}, {"यहाँ काम गरेको दुई वर्ष भयो।", "यहाँ काम गरेको दुई वर्ष भयो।"}, {"यहाँ आएको कति भयो?", "यहाँ आउनुभएको कति भयो?"}, {"अहिलेसम्म उठ्नुभएको छैन।", "अझै उठ्नुभएको छैन।"}, {"अहिलेसम्म जापान गएको छैन।", "अहिलेसम्म जापान गएको छैन।"}})
            eq(SourceWords.ne(p[0]), p[1], "how long " + p[0]);
        // everyday care speech from Japanese: what the model reads for Nepali | for Vietnamese (null: the same)
        for (String[] p : new String[][]{
            {"膝がガクガクします。", "膝が震えます。", null}, {"膝がガクガクです。", "膝が震えています。", null}, {"お腹がゆるいです。", "便がゆるいです。", null}, {"耳が遠いので、大きな声で話してください。", "耳がよく聞こえないので、大きな声で話してください。", null},
            {"いち、に、さん、で立ちますよ。", "3つ数えたら、立ちましょう。", null}, {"1、2の3で持ち上げましょう。", "3つ数えたら、持ち上げましょう。", null}, {"1、2、3番の部屋です。", "1、2、3番の部屋です。", null},
            {"3日、お通じがありません。", "3日間、お通じがありません。", null}, {"3日にお風呂に入りました。", "3日にお風呂に入りました。", null}, {"5月3日お風呂に入っていません。", "5月3日お風呂に入っていません。", null}, {"5日、何も食べないでください。", "5日、何も食べないでください。", null},
            {"3日、お風呂に入らないでください。", "3日、お風呂に入らないでください。", null}, {"5日、何も食べていません。", "5日間、何も食べていません。", null}, {"お風呂は何時に上がりますか。", "お風呂は何時に上がりますか。", null}, {"熱は夜9時に上がります。", "熱は夜9時に上がります。", null}, {"お風呂、何時に上がりますか。", "お風呂、何時に上がりますか。", null}, {"熱があるので、3時に上がります。", "熱があるので、3時に帰ります。", null}, {"明日、何時に上がりますか。", "明日、何時に仕事が終わりますか。", null}, {"今日は何時に上がりますか。", "今日は何時に仕事が終わりますか。", null}, {"3日便が出ない時は、教えてください。", "3日間便が出ない時は、教えてください。", null},
            {"便は3日出ていません。", "便は3日間出ていません。", null}, {"お風呂に4日入っていません。", "お風呂に4日間入っていません。", null}, {"シーツを3日替えていません。", "シーツを3日間替えていません。", null}, {"便が3日出ないです。", "便が3日間出ないです。", null}, {"便は3日に出ました。", "便は3日に出ました。", null}, {"便は3日出ました。", "便は3日出ました。", null}, {"お風呂に3日入ってください。", "お風呂に3日入ってください。", null}, {"お風呂は5月3日入っていません。", "お風呂は5月3日入っていません。", null}, {"お風呂に3日入ってはいけません。", "お風呂に3日入ってはいけません。", null}, {"お風呂に3日入っていないで、清拭にしてください。", "お風呂に3日入っていないで、清拭にしてください。", null},
            {"3日、お風呂に入らないように言われました。", "3日、お風呂に入らないように言われました。", null}, {"3日お通じがないです。", "3日間お通じがないです。", null},
            {"先に佐藤さんのお風呂をお願いします。", "先に佐藤さんのお風呂の介助をお願いします。", "先に佐藤さんをお風呂に入れてください。"}, {"お風呂をお願いします。", "お風呂をお願いします。", null},
            {"田中さんのトイレをお願いします。", "田中さんをトイレに連れていってください。", null}, {"田中さんの着替えをお願いします。", "田中さんの着替えを手伝ってください。", null},
            {"田中さんの食事をお願いします。", "田中さんの食事をお願いします。", "田中さんの食事介助をお願いします。"}, {"もう上がっていいですよ。", "もう出ていいですよ。", null},
            {"お風呂からもう上がってもいいですよ。", "お風呂からもう出てもいいですよ。", null}, {"2階に上がっていいですよ。", "2階に上がっていいですよ。", null},
            {"一緒についていってください。", "一緒に行ってあげてください。", null}, {"薬を間違えて渡してしまいました。", "間違った薬を渡してしまいました。", null},
            {"田中さんの歯磨きをお願いします。", "田中さんの歯磨きをしてあげてください。", null}, {"田中さんの名前をお願いします。", "田中さんの名前をお願いします。", null}, {"田中さんに薬をお願いします。", "田中さんに薬を渡してください。", null},
            {"田中さんには、とろみをつけてください。", "田中さんの飲み物にとろみをつけてください。", null}, {"食べ終わったお皿を下げてください。", "食べ終わったお皿を片付けてください。", null}, {"熱を下げてください。", "熱を下げてください。", null},
            {"交代してください。", "代わってください。", null}, {"電池を交代してください。", "電池を交代してください。", null},
            {"お先に上がります。", "お先に帰ります。", null}, {"今日は5時に上がります。", "今日は5時に帰ります。", null}, {"花火が8時に上がります。", "花火が8時に上がります。", null},
            {"何時に上がりますか。", "何時に仕事が終わりますか。", null}, {"先に上がっていいですよ。", "先に帰っていいですよ。", null}, {"今日はもう上がってください。", "今日はもう帰ってください。", null},
            {"お風呂から先に上がってください。", "お風呂から先に上がってください。", null}, {"どうぞ、上がってください。", "どうぞ、入ってください。", null}, {"どうぞ2階に上がってください。", "どうぞ2階に上がってください。", null},
            {"どうぞお上がりください。", "どうぞお入りください。", null}, {"田中さん、ご飯ですよ。", "田中さん、ご飯の時間ですよ。", null}, {"これは昼ご飯です。", "これは昼ご飯です。", null},
            {"もうすぐご飯です。", "もうすぐご飯の時間です。", null},
            {"立ち上がりますよ。せーの。", "立ち上がりましょう。せーの。", null}, {"私が立ちますよ。", "私が立ちますよ。", null}, {"カーテンを閉めましょうか。", "カーテンを閉めましょうか。", "私がカーテンを閉めましょうか。"},
            {"もう着きましたか。", "もう到着しましたか。", null}, {"私が、電話しましょうか。", "私が、電話しましょうか。", "私が、電話しましょうか。"}, {"起きましょうか？", "起きましょうか？", "起きましょう。"}, {"ケーキも気をつけないとね。", "ケーキも気をつけないとね。", "ケーキも気をつけないとね。"}, {"テンションクランプを外します。", "テンションクランプを外します。", null}, {"もう落ち着きましたか。", "もう落ち着きましたか。", null}, {"もう着替えましたか。", "もう着替えましたか。", null},
            {"佐藤さんに手伝ってもらってください。", "佐藤さんに手伝いを頼んでください。", null}, {"佐藤さんに手伝ってもらいました。", "佐藤さんに手伝ってもらいました。", null},
            {"看護師さんに見てもらってください。", "看護師さんに見せてください。", null}, {"子どもを職員さんに見てもらってください。", "子どもを職員さんに見てもらってください。", null},
            {"私は手が離せません。", "私は忙しくて対応できません。", null}, {"背中をかじっちゃだめだに。", "背中を掻いちゃだめだよ。", null}, {"足がパンパンにむくんでいます。", "足がひどくむくんでいます。", null}, {"歯がズキズキします。", "歯がズキズキします。", null},
            // offers and warnings: Vietnamese only
            {"窓を閉めましょうか。", "窓を閉めましょうか。", "私が窓を閉めましょうか。"}, {"自分で薬を塗りましょうか。", "自分で薬を塗りましょうか。", null}, {"薬をご自分で塗りましょうか。", "薬をご自分で塗りましょうか。", null},
            {"ご自身で体を拭きましょうか。", "ご自身で体を拭きましょうか。", null}, {"窓を一緒に開けましょうか。", "窓を一緒に開けましょうか。", null}, {"自分で、窓を開けましょうか。", "自分で、窓を開けましょうか。", null}, {"私、窓を閉めましょうか。", "私、窓を閉めましょうか。", null}, {"私、寒いので、窓を閉めましょうか。", "私、寒いので、窓を閉めましょうか。", null}, {"皆さん、写真を撮りましょうか。", "皆さん、写真を撮りましょうか。", null},
            {"みなさん、窓を開けましょうか。", "みなさん、窓を開けましょうか。", null}, {"ご自身、窓を開けましょうか。", "ご自身、窓を開けましょうか。", null}, {"田中さん、窓を閉めましょうか。", "田中さん、窓を閉めましょうか。", "田中さん、私が窓を閉めましょうか。"}, {"窓を開けましょうか、一緒に。", "窓を開けましょうか、一緒に。", null},
            {"寒いですね、窓を閉めましょうか。", "寒いですね、窓を閉めましょうか。", "寒いですね、私が窓を閉めましょうか。"}, {"私が窓を閉めましょうか。", "私が窓を閉めましょうか。", null}, {"田中さんが窓を閉めましょうか。", "田中さんが窓を閉めましょうか。", null},
            {"寒いですね。体を拭きましょうか？", "寒いですね。体を拭きましょうか？", "寒いですね。私が体を拭きましょうか？"}, {"靴を履かせましょうか。", "靴を履かせましょうか。", null}, {"一緒に行きましょうか。", "一緒に行きましょうか。", null}, {"靴を履きましょうか。", "靴を履きましょうか。", "靴を履きましょう。"}, {"上着を着ましょうか。", "上着を着ましょうか。", "上着を着ましょう。"}, {"落ち着きましょうか。", "落ち着きましょうか。", null},
            {"そろそろ寝ましょうか。", "そろそろ寝ましょうか。", "そろそろ寝ましょう。"}, {"何時に寝ましょうかと聞きました。", "何時に寝ましょうかと聞きました。", null},
            {"気をつけないと転びますよ。", "気をつけないと転びますよ。", "気をつけなかったら転びますよ。"}, {"早く飲まないと冷めちゃいますよ。", "早く飲まないと冷めちゃいますよ。", "早く飲まなかったら冷めちゃいますよ。"}, {"早く飲まないといけません。", "早く飲まないといけません。", null}, {"早く寝ないと。", "早く寝ないと。", null}}) {
            String ne = JaNumberPhrases.apply(JaIdioms.rewrite(JaNormalizer.modernize(p[0])));
            eq(ne, p[1], "care ja-ne " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[2] == null ? p[1] : p[2], "care ja-vi " + p[0]);
        }
        for (String[] p : new String[][]{
            {"ne", "少し腰を浮かせてください。", "腰を浮かせ=कम्मर उठाउनु"}, {"vi", "少し腰を浮かせてください。", "腰を浮かせ=nâng mông lên"}, {"vi", "私の首に手を回してください。", "首に手を回=vòng tay qua cổ"},
            {"ne", "ご主人によろしくお伝えください。", "主人=श्रीमान よろしくお伝えください=मेरो सम्झना सुनाइदिनुहोस्"}, {"ne", "コードに足を引っかけないでください。", "コード=बिजुलीको तार 足を引っかけないで=खुट्टा नअल्झाउनु"},
            {"vi", "コードが抜けています。", "コード=dây điện"}, {"vi", "バーコードを読み取ってください。", ""}, {"vi", "コードを入力してください。", ""}, {"ne", "ベッドの柵を下ろしてください。", "ベッドの柵=खाटको रेलिङ"}, {"ne", "庭の柵が壊れました。", ""},
            {"ne", "田中さんが転びそうになりました。", "転びそうにな=झन्डै लड्नु"}, {"ne", "転びそうになりました。", "転びそうにな=झन्डै लडेँ"}, {"ne", "転びそうになったら呼んでください。", "転びそうになったら=लड्न लागेमा"}, {"ne", "田中さんが転びそうになったら支えてください。", "転びそうになったら=लड्न लागेमा 支えて=समातेर अड्याइदिनु"}, {"ne", "田中さんに叩かれました。", "叩かれました=हिर्काउनुभयो"}, {"ne", "ドアが叩かれました。", ""},
            {"ne", "鼻をかんでください。", "鼻をかん=सिँगान फाल्नु"}, {"ne", "残さず食べましたね。", "残さず食べ=सबै खानु"}, {"ne", "水を出しっぱなしにしないでください。", "出しっぱなしにしない=खुल्लै नछोड्नु"}, {"ne", "ベッド柵を上げてください。", "ベッド柵=खाटको रेलिङ"},
            {"ne", "今日は早退します。", "早退=चाँडै घर जानु"}, {"ne", "有給を取りたいです。", "有給=तलबी बिदा"}, {"ne", "在留カードを持ってきてください。", "在留カード=रेसिडेन्स कार्ड"},
            {"ne", "リーダーに報告してください。", "リーダー=लिडर"}, {"ne", "カードリーダーを使ってください。", ""}, {"ne", "私が代わりに行きます。", "代わりに=सट्टामा"}, {"ne", "やり方を教えてください。", "やり方=गर्ने तरिका"},
            {"ne", "手を消毒してください。", "手を消毒=हात स्यानिटाइजरले सफा गर्नु"}, {"ne", "田中さんは飲み込みが悪いです。", "飲み込み=निल्न"}, {"ne", "仕事の飲み込みが悪いです。", ""},
            {"ne", "そばにいてあげてください。", "そばにいてあげ=उहाँको छेउमा बस्नु"}, {"ne", "そばにいてください。", ""}, {"ne", "一緒に行ってあげてください。", "一緒に行ってあげ=उहाँसँगै जानु"},
            {"ne", "もうすぐ終わります。", "もうすぐ=अब चाँडै"}, {"ne", "さっきまでここにいました。", "ここにいました=यहाँ हुनुहुन्थ्यो"}, {"ne", "私はさっきまでここにいました。", ""},
            {"ne", "足を踏まれました。", "足を踏まれました=खुट्टा कुल्चियो"}, {"ne", "上着を着てください。", "上着=ज्याकेट"}, {"ne", "座ってもらってください。", "座ってもらって=बस्न लगाउनु"}, {"vi", "座ってもらってください。", "座ってもらって=bảo bác ấy ngồi xuống"},
            {"vi", "田中さんに座ってもらってください。", ""}, {"vi", "靴が片方しかありません。", "片方しか=chỉ có một chiếc"}, {"vi", "隣の部屋に移ってもらってください。", "移ってもらって=nhờ bác ấy chuyển sang"}, {"vi", "田中さんに隣の部屋に移ってもらってください。", ""}, {"vi", "食事の前に手を洗ってもらってください。", "手を洗ってもらって=bảo bác ấy rửa tay"}, {"ne", "お風呂に入ってもらってください。", "入ってもらって=नुहाउन लगाउनु"},
            {"ne", "看護師に来てもらってください。", "来てもらって=आउन भन्नु"}, {"vi", "ここに名前を書いてもらってもいいですか。", ""}, {"vi", "家賃について教えてください。", "教えてください=cho tôi biết"}, {"vi", "名前を教えてください。", ""},
            {"ne", "爪切りはどこですか。", "爪切り=नेलकटर"}, {"vi", "爪切りを持ってきてください。", "爪切り=cái bấm móng tay"}, {"ne", "お盆はどこですか。", "お盆=ट्रे"}, {"ne", "お盆はいつですか。", ""},
            {"ne", "パスポートを見せてください。", "パスポート=पासपोर्ट"}, {"vi", "カルテを持ってきてください。", "カルテ=hồ sơ bệnh án"}, {"vi", "カルテットを聞きました。", ""}, {"ne", "お守りを枕の下に置いています。", "お守り=ताबिज 枕=सिरानी"}, {"ne", "必ずお守りします。", ""},
            {"ne", "右手を上げてください。", "右手=दायाँ हात"}, {"ne", "右手に見えるのが病院です。", ""}, {"ne", "足元が濡れています。", "足元=भुइँ"}, {"vi", "足元が滑りやすいです。", "足元=sàn nhà"}, {"vi", "足元に気をつけてください。", "足元に気をつけて=để ý bước chân"}, {"vi", "足元が滑って転びました。", ""}, {"ne", "足元が滑らないように歩きます。", "滑らないように=नचिप्लने गरी"}, {"vi", "入れ歯を洗浄剤につけます。", ""}, {"ne", "リーダーに聞いてください。", "リーダー=लिडर"}, {"ne", "あの党のリーダーです。", ""}, {"ne", "いつでも呼んでください。", "いつでも=जुनसुकै बेला"}, {"ne", "疲れたときはいつでも休みます。", ""}, {"ne", "いつでも水を切らしません。", ""}, {"vi", "冷たいものが歯にしみます。", ""}, {"ne", "先生にほめられました。", ""},
            {"vi", "電球が切れています。", "電球が切れ=bóng đèn bị cháy"}, {"vi", "入れ歯を洗ってください。", "入れ歯を洗=rửa răng giả"}, {"ne", "お部屋に戻りましょうか。", "戻りましょうか=फर्कौं"}, {"ne", "洗濯物を干してきます。", "干してき=सुकाएर आउनु"}, {"ne", "少し残れますか。", "少し残れ=अलिक बेर बस्न सक्नु"},
            {"ne", "先生を呼んでください。", "先生=डाक्टर"}, {"ne", "先生と呼んでください。", ""}, {"vi", "先生って呼ばないでください。", ""}, {"vi", "先生に教わりました。", ""}, {"vi", "先生のおかげで合格しました。", ""}, {"vi", "先生のおかげで助かりました。", "先生=bác sĩ"},
            {"ne", "息子は先生です。", "息子=छोरा"}, {"vi", "この方は元先生です。", ""}, {"ne", "この方が担当の先生です。", "先生=डाक्टर"}, {"ne", "息をゆっくり吐き出してください。", "息をゆっくり吐き出=सास बाहिर छोड्ने"}, {"ne", "息を吸って、ゆっくり吐き出してください。", "息を吸=सास भित्र तान्ने ゆっくり吐き出=सास बाहिर छोड्ने"}, {"vi", "息をゆっくり吐き出してください。", ""}, {"vi", "食べ物を吐き出しました。", "吐き出=nhổ ra"}, {"ne", "平手で背中をたたいてください。", "平手で=हत्केलाले"}, {"ne", "今、外出しています。", "外出しています=बाहिर जानुभएको छ"}, {"ne", "来週外出します。", "外出=बाहिर जाने"}, {"ne", "太股が痛いです。", ""}, {"ne", "まめをつぶさないでください。", "まめをつぶ=फोका फुटाउने"}, {"ne", "夜は尿を漏らしませんでした。", "尿を漏らしませんでした=पिसाब चुहाउनुभएन"}, {"ne", "貼り薬はまだです。", "貼り薬はまだです=टाँस्ने औषधि अझै टाँसेको छैन"}, {"ne", "利用者さんが隣の人の分も飲んでしまいました。", "利用者さん=सेवाग्राही 隣の人の分=छेउको व्यक्तिको भाग"}, {"ne", "看護師さんに痰を吸ってもらってください。", "痰を吸ってもらって=खकार तान्न लगाउनु"}, {"ne", "ストローで吸ってもらってください。", "吸ってもらって=पिउन लगाउनु"}, {"ne", "たばこを吸ってもらってください。", ""}, {"ne", "荷物を持ってもらってください。", "持ってもらって=बोक्न लगाउनु"}, {"ne", "手すりを持ってもらってください。", "持ってもらって=समात्न लगाउनु"}, {"ne", "薬はつぶさないで、飲ませてください。", "つぶさないで、=नपिँधीकन"}, {"ne", "利用者さんが壁や床に便を塗っています。", "利用者さん=सेवाग्राही 便を塗=दिसा दल्ने"}, {"ne", "便を壁に塗りつけていました。", "塗りつけ=दल्ने"}, {"ne", "壁に便を塗らないでください。", "便を塗らないでください=दिसा दल्नु हुँदैन"}, {"ne", "便を拭いて、薬を塗ってください。", ""}, {"ne", "日焼け止めを塗ってください。", "日焼け止め=सनस्क्रिन"}, {"ne", "日焼けして痛いです。", "日焼け=घामले डढेर"}, {"vi", "今日のおかずは酢の物です。", "おかず=món ăn kèm 酢の物=món trộn giấm"}, {"vi", "佐藤先生が来ました。", "先生=bác sĩ"}, {"ne", "先生、すみません。", ""}, {"vi", "先生、熱があります。", "先生=bác sĩ"}, {"ne", "先生方が回診に来ます。", "先生方=डाक्टरहरू 回診=डाक्टरको जाँच"}, {"vi", "この先生は優しいです。", "先生=bác sĩ"},
            {"ne", "学校の先生に電話します。", ""}, {"vi", "お花の先生が来ます。", ""}, {"vi", "日本語の先生が来ました。", ""}, {"ne", "国で先生をしていました。", ""}, {"vi", "先生に宿題を出しました。", ""},
            {"ne", "先生はまだですか。", "まだですか=अझै आउनुभएको छैन 先生=डाक्टर"}, {"ne", "薬はまだですか。", "まだですか=अझै आएको छैन"}, {"vi", "検査の結果はまだですか。", "まだですか=vẫn chưa có à"}, {"vi", "お風呂はまだですか。", ""}, {"vi", "お茶を飲ませてください。", "飲ませて=cho bác ấy uống"},
            {"vi", "主任に報告してください。", "主任=tổ trưởng"}, {"ne", "仕送りはいくらですか。", "仕送り=घर पठाउने पैसा"}, {"vi", "家族に仕送りしています。", ""}, {"ne", "スポットライトをつけてください。", ""}, {"ne", "ポットのお湯がありません。", "ポット=थर्मस"}, {"ne", "田中さんがトイレで倒れています。", "倒れてい=लडिरहनु"}, {"ne", "木が倒れています。", ""}, {"ne", "何かあったら、いつでも言ってください。", "いつでも=जुनसुकै बेला"},
            {"ne", "辛いものは食べられますか。", "辛い=पिरो"}, {"ne", "辛いですか。", ""}, {"ne", "燃えるゴミは月曜日です。", "燃えるゴミ=जल्ने फोहोर"}, {"ne", "給料明細を見せてください。", "見せて=देखाउनु"},
            {"ne", "爪が長いので、切ってきてください。", "切ってきて=काटेर आउनु"}, {"vi", "爪が長いので、切ってきてください。", "切ってきて=cắt rồi hãy đến"}, {"ne", "あとはお願いします。", "あとはお願いします=बाँकी काम तपाईंले गरिदिनुहोस्"},
            {"vi", "あとはお願いします。", "あとはお願いします=phần còn lại nhờ bạn nhé"}, {"vi", "これをお願いします。", "これをお願いします=nhờ bạn cái này"}, {"vi", "大きな声でゆっくり話してください。", "大きな声で=nói to"},
            {"vi", "大きな声で歌いましょう。", ""}, {"vi", "薬を飲み込むまで見ていてください。", "見ていて=theo dõi bác ấy"}, {"vi", "吐いたものは触らないでください。", "吐いたもの=chất nôn"},
            {"vi", "頭を打ったかもしれないので、動かさないでください。", "打っ=bị va đập 動かさないで=đừng di chuyển bác ấy"}, {"vi", "この机を動かさないでください。", ""}, {"vi", "熱いので、冷ましてから出してください。", "出して=mang ra"},
            {"vi", "ゴミは分けて出してください。", "分けて=phân loại"}, {"vi", "田中さんが寒そうです。", "寒そう=trông có vẻ bị lạnh"},
            {"vi", "違う人の薬を飲ませてしまいました。", "違う人の薬=nhầm thuốc của người khác"}, {"vi", "他の人の薬を飲ませないでください。", ""},
            {"vi", "意識がありません。", "意識がありません=bất tỉnh"}, {"vi", "意識がないときは、救急車を呼んでください。", ""}, {"vi", "あっちに持っていってください。", "持っていって=mang đi"},
            {"ne", "いつから痛みますか。", "いつから痛みますか=कहिलेदेखि दुखिरहेको छ"}, {"ne", "お口を大きく開けてください。", "口を大きく開け=मुख ठूलो गरी खोल्नु"}, {"ne", "ボタンを押してください。", "ボタンを押=बटन थिच्नु"},
            {"vi", "あとで来ますね。", "あとで=lát nữa"}, {"vi", "背後で音がします。", ""}, {"vi", "午後でも大丈夫です。", ""}, {"vi", "後で分かりました。", ""}, {"vi", "食べたあとで飲んでください。", ""}, {"vi", "食事の後で薬を飲んでください。", ""}, {"vi", "目薬をさします。", "目薬をさ=nhỏ thuốc mắt"}, {"vi", "目薬はどこですか。", "目薬=thuốc nhỏ mắt"}, {"ne", "背中を流しましょうか。", "背中を流しましょうか=ढाड धोइदिऊँ"}, {"ne", "背中を流しますね。", "背中を流=ढाड धोइदिनु"},
            {"ne", "お客様をご案内してください。", "お客様をご案内=पाहुनालाई बाटो देखाउनु"}, {"ne", "着替えを手伝いましょうか。", "手伝いましょうか=मद्दत गरिदिऊँ"}, {"ne", "誰が来たか覚えていますか。", "覚えていますか=सम्झनुहुन्छ"},
            {"vi", "奥さんが来ています。", "奥さん=vợ bác"}, {"vi", "田中さんの奥さんが来ています。", ""}, {"vi", "昨日、娘さんが来ました。", "娘さん=con gái bác"}, {"vi", "その娘さんは元気です。", ""}, {"vi", "息子さんを亡くした人です。", ""},
            {"vi", "寒くないですか。", "寒くないですか=có lạnh không ạ"}, {"vi", "右手から脱がせてください。", "右手から脱=cởi tay phải trước"}, {"vi", "左手から着せてください。", "左手から着=mặc tay trái trước"}, {"vi", "パジャマのボタンを外してください。", "ボタンを外=cởi cúc áo"}, {"vi", "ナースコールのボタンを外してください。", ""},
            {"vi", "先生に診てもらいましょう。", "先生=bác sĩ"}, {"vi", "先生に勉強を見てもらいました。", ""}, {"vi", "先生に傷を見てもらいました。", "先生=bác sĩ"}, {"vi", "咳が止まりません。", "咳=ho"}, {"vi", "最期のお見送りをしました。", ""}, {"vi", "車椅子のブレーキをかけてください。", "ブレーキをかけ=khóa phanh"}, {"vi", "急ブレーキをかけました。", ""},
            {"vi", "ちょっと手伝ってください。", "手伝って=giúp tôi với"}, {"vi", "田中さんを手伝ってあげてください。", ""}, {"vi", "せーので持ち上げましょう。", "せーので=một, hai, ba cùng"}, {"vi", "アイパッドを貸してください。", ""}})
            eq(hints("ja", p[0], p[1]), p[2], "care ja-" + p[0] + " " + p[1]);
        everydayTalk();
        insulin();
        addedDay();
        sharedWithWindows();
        bansAndIntervals();
        permissions();
        complaints();
        handover();
        handoverToJapanese();
        shifts();
        emergencies();
        fallsAndDoses();
        watched();
        givenTo();
        staffThemselves();
        whoMayActAlone();
        whoWasFoundDown();
        emergenciesUnnamed();
        staffReports();
        wrongDose();
        bansAndConditions();
        notOfOneself();
        careSentences();
        careRecords();
        missingSorrySick();
        emergencyOfAnother();
        medicineSlips();
        emergencyWithWordsInFront();
        signsOfAnother();
        fallsAndWhatIfs();
        fasting();
        notToLeaveTheRoom();
        bansMisread();
        datesAndSymptoms();
        roundAndNotYet();
        pulseThickenerTablets();
        // --- end of the survey ---
        eq(String.valueOf(FixedTerms.check() > 300), "true", "every rule can be read");
        for (String[] p : new String[][]{{"(?<=a\\s+)b", "(?<=a\\s+"}, {"(?<!x|y*)b", "(?<!x|y*"}, {"(?<=a{2,})b", "(?<=a{"}, {"(?<=[*+]\\+a{1,3}+)b+", ""}, {"(?=a+)(?<=\\s)b*", ""}})
            eq(openLookBehind(p[0]), p[1], "look-behind " + p[0]);
        for (String[] p : new String[][]{{"a(?=b(?:c|d))?$", "(?=b(?:c|d))?"}, {"(?<![(?*])*b", "(?<![(?*])*"}, {"(?!a){2}b", "(?!a){"}, {"(?:(?=a))?b", ""}, {"(?=a\\))b?\\(?=c", ""}, {"(?:a)?(?=b)", ""}})
            eq(repeatedLookAround(p[0]), p[1], "look-around " + p[0]);
        eq(unreadablePatterns(), "", "patterns Android can read");
        eq(hints("ne", "ja", "कोरोना विरुद्धको टीका लगाउनुभयो?"), "टीका=ワクチン", "vaccine against");
        eq(hints("ne", "ja", "फ्लुको टीका लगाएँ।"), "टीका=ワクチン", "flu vaccine");
        List<Glossary.Term> own = new ArrayList<>();
        own.add(Glossary.Term.hint("明後日", "पर्सिको दिन"));
        eq(String.valueOf(FixedTerms.add("ja", "ne", "明後日です。", own) == own), "true", "an entry of the glossary is kept instead");
        // the answer checks accept the natural word (a rewrite to 2日後 would ask for a 2 in it)
        eq(JaNeTranslator.validate("पर्सि आउनुहोस्।", "あさって来てください。", java.util.Collections.emptyList(), "ja").toString(), "[]", "check of あさって");
        eq(JaNeTranslator.validate("आधा चक्की दिनुहोस्।", "半錠ください。", java.util.Collections.emptyList(), "ja").toString(), "[]", "check of 半錠");
        // a report that does not say who: 職員を叩きました came out as "I hit the staff"; who answers the call bell, who is in the room (2027-01-01)
        for (String[] p : new String[][]{
            {"うつろな目をしています。", "利用者さんはうつろな目をしています。"}, {"おかわりを欲しがっています。", "利用者さんはおかわりを欲しがっています。"}, {"おしっこを漏らしました。", "利用者さんがおしっこを漏らしました。"}, {"おねしょをしていたら、着替えを手伝ってください。", "利用者さんがおねしょをしていたら、着替えを手伝ってください。"},
            {"おねしょをしていないか見てください。", "利用者さんがおねしょをしていないか見てください。"}, {"おねしょをしていました。", "利用者さんがおねしょをしていました。"}, {"おねしょをしました。", "利用者さんがおねしょをしました。"}, {"おねしょをしませんでした。", "利用者さんがおねしょをしませんでした。"},
            {"おむつの中に手を入れていました。", "利用者さんがおむつの中に手を入れていました。"}, {"お腹が空いたと何度も言います。", "利用者さんは、お腹が空いたと何度も言います。"}, {"お茶でむせました。", "利用者さんがお茶でむせました。"}, {"お風呂を嫌がりました。", "利用者さんは入浴を嫌がりました。"},
            {"お風呂を嫌がります。", "利用者さんは入浴を嫌がります。"}, {"お風呂を拒否されました。", "利用者さんがお風呂を拒否されました。"}, {"かさぶたをはがしてしまいました。", "利用者さんがかさぶたをはがしてしまいました。"}, {"この服は別に洗います。", "この服は、ほかの物と分けて洗います。"},
            {"これは別に洗ってください。", "これは、ほかの物と分けて洗ってください。"}, {"ごくんと飲み込んでください。", "飲み込んでください。"}, {"ごっくんしてください。", "飲み込んでください。"}, {"ごっくんしましたか。", "飲み込みましたか。"},
            {"ごっくんできましたか。", "飲み込みましたか。"}, {"ご家族に会いたがっています。", "利用者さんはご家族に会いたがっています。"}, {"ご飯を口にためています。", "利用者さんがご飯を口にためています。"}, {"ずっと独り言を言っています。", "利用者さんがずっと独り言を言っています。"},
            {"つじつまの合わないことを言います。", "利用者さんがつじつまの合わないことを言います。"}, {"ぼんやりしています。", "利用者さんがぼんやりしています。"}, {"よく噛んで、ごっくんしましょう。", "よく噛んで、飲み込みましょう。"}, {"オムツを自分で外しました。", "利用者さんがオムツを自分で外しました。"},
            {"オムツ交換を拒否しました。", "利用者さんがオムツ交換を拒否しました。"}, {"コールが鳴っています。", "ナースコールが鳴っています。"}, {"コールに出てください。", "ナースコールに返事をしてください。"}, {"コール対応をお願いします。", "ナースコールの返事をお願いします。"},
            {"ゴクンと飲んでください。", "飲み込んでください。"}, {"ズボンに便を漏らしていました。", "利用者さんがズボンに便を漏らしていました。"}, {"ズボンに漏らしました。", "利用者さんがズボンに漏らしました。"}, {"トイレに行きたがりません。", "利用者さんはトイレに行きたがりません。"},
            {"トイレに間に合いませんでした。", "利用者さんがトイレに間に合いませんでした。"}, {"トイレの場所が分からなくなっていました。", "利用者さんはトイレの場所が分からなくなっていました。"}, {"ナースコールが鳴ったら出てください。", "ナースコールが鳴ったら返事をしてください。"}, {"ナースコールが鳴っても、誰も出ません。", "ナースコールが鳴っても、誰も返事をしません。"},
            {"ナースコールに出てください。", "ナースコールに返事をしてください。"}, {"ナースコールに出ました。", "ナースコールに返事をしました。"}, {"ナースコールに応えてください。", "ナースコールに返事をしてください。"}, {"ナースコールの対応をお願いします。", "ナースコールの返事をお願いします。"},
            {"ナースコールを何度も押しました。", "利用者さんがナースコールを何度も押しました。"}, {"パンだけ残しました。", "利用者さんがパンだけ残しました。"}, {"ブレーキをかけずに立とうとしました。", "利用者さんがブレーキをかけずに立とうとしました。"}, {"ベッドで漏らしてしまいました。", "利用者さんがベッドで漏らしてしまいました。"},
            {"ベッドにいませんでした。", "利用者さんがベッドにいませんでした。"}, {"ベッド柵を乗り越えようとしました。", "利用者さんがベッド柵を乗り越えようとしました。"}, {"一人でトイレに行こうとしました。", "利用者さんが一人でトイレに行こうとしました。"}, {"一口しか食べません。", "利用者さんは一口しか食べません。"},
            {"亡くなった奥さんを探しています。", "利用者さんは、亡くなった奥さんを探しています。"}, {"今、事務所に誰がいますか。", "今、事務所にいるのは誰ですか。"}, {"今夜は誰が働きますか。", "今夜は誰が勤務ですか。"}, {"今夜は誰が勤務しますか。", "今夜は誰が勤務ですか。"},
            {"他の人の部屋に入ってしまいました。", "利用者さんが他の人の部屋に入ってしまいました。"}, {"何度も同じことを聞きます。", "利用者さんが何度も同じことを聞きます。"}, {"便をいじっていました。", "利用者さんが便をいじっていました。"}, {"便を漏らしていました。", "利用者さんが便を漏らしていました。"},
            {"便を漏らしてしまいました。", "利用者さんが便を漏らしてしまいました。"}, {"便を漏らしました。", "利用者さんが便を漏らしました。"}, {"傷をかきむしってしまいます。", "利用者さんが傷をかきむしってしまいます。"}, {"先週入所したばかりです。", "利用者さんが先週入所したばかりです。"},
            {"入れ歯をなくしました。", "利用者さんが入れ歯をなくしました。"}, {"入浴を拒否しました。", "利用者さんが入浴を拒否しました。"}, {"包帯を自分で取ってしまいました。", "利用者さんが包帯を自分で取ってしまいました。"}, {"口臭がします。", "利用者さんは口臭がします。"},
            {"口臭がひどいです。", "利用者さんは口臭がひどいです。"}, {"同じ服ばかり着たがります。", "利用者さんは同じ服ばかり着たがります。"}, {"壁に向かって話しています。", "利用者さんが壁に向かって話しています。"}, {"夕方、誰が来ますか。", "夕方に誰が来ますか。"},
            {"夕方になると落ち着かなくなります。", "利用者さんは夕方になると落ち着かなくなります。"}, {"夕方は誰が来ますか。", "夕方に誰が来ますか。"}, {"夜になると落ち着きません。", "利用者さんは夜になると落ち着きません。"}, {"夜中に3回起きられました。", "利用者さんが夜中に3回起きました。"},
            {"夜中に廊下を歩いていました。", "利用者さんが夜中に廊下を歩いていました。"}, {"大声を出していました。", "利用者さんが大声を出していました。"}, {"完食しました。", "利用者さんが完食しました。"}, {"家族の顔が分かりません。", "利用者さんは家族の顔が分かりません。"},
            {"尿の管を自分で抜いてしまいました。", "利用者さんが尿の管を自分で抜いてしまいました。"}, {"尿を漏らしていないか見てください。", "利用者さんが尿を漏らしていないか見てください。"}, {"左手を貸してください。", "左手を出してください。"}, {"帰ると言って玄関に行きました。", "利用者さんが帰ると言って玄関に行きました。"},
            {"廊下でおしっこをしてしまいました。", "利用者さんが廊下でおしっこをしてしまいました。"}, {"怒っています。", "利用者さんが怒っています。"}, {"息子さんの顔も分からなくなりました。", "利用者さんは息子さんの顔も分からなくなりました。"}, {"意味の分からないことを言っています。", "利用者さんが意味の分からないことを言っています。"},
            {"意識がはっきりしません。", "利用者さんは意識がはっきりしません。"}, {"手を握っても反応がありません。", "利用者さんは手を握っても反応がありません。"}, {"手を握り返してくれました。", "利用者さんが手を握り返してくれました。"}, {"手を握り返しません。", "利用者さんは手を握っても反応がありません。"},
            {"日曜日は誰が働きますか。", "日曜日は誰が勤務ですか。"}, {"昨夜は2回起きられました。", "利用者さんが昨夜は2回起きました。"}, {"昼夜が逆転しています。", "利用者さんは昼夜が逆転しています。"}, {"朝からずっと怒っています。", "利用者さんが朝からずっと怒っています。"},
            {"朝まで一度も起きませんでした。", "利用者さんは朝まで一度も起きませんでした。"}, {"水を飲みたがりません。", "利用者さんは水を飲みたがりません。"}, {"水分をあまり取りません。", "利用者さんは水分をあまり取りません。"}, {"湿布をはがしてしまいます。", "利用者さんが湿布をはがしてしまいます。"},
            {"点滴の管を引っ張っています。", "利用者さんが点滴の管を引っ張っています。"}, {"点滴を抜こうとしています。", "利用者さんが点滴を抜こうとしています。"}, {"点滴を自分で抜いてしまいました。", "利用者さんが点滴を自分で抜いてしまいました。"}, {"片麻痺があります。", "利用者さんは片麻痺があります。"},
            {"物を投げました。", "利用者さんが物を投げました。"}, {"玄関の外に出てしまいました。", "利用者さんが玄関の外に出てしまいました。"}, {"目がうつろです。", "利用者さんの目がうつろです。"}, {"目を閉じて動きません。", "利用者さんは目を閉じて動きません。"},
            {"着替えを嫌がりました。", "利用者さんは着替えを嫌がりました。"}, {"着替えを拒否しました。", "利用者さんが着替えを拒否しました。"}, {"私のことを娘だと思っています。", "利用者さんは私のことを娘だと思っています。"}, {"紙パンツを破いていました。", "利用者さんが紙パンツを破いていました。"},
            {"耳かきをしてあげましょうか。", "耳掃除をしてあげましょうか。"}, {"耳かきをしてください。", "耳掃除をしてください。"}, {"耳かきをしましょうか。", "耳掃除をしてあげましょうか。"}, {"耳掃除をしましょうか。", "耳掃除をしてあげましょうか。"},
            {"職員に唾を吐きました。", "利用者さんが職員に唾を吐きました。"}, {"職員に手を上げました。", "利用者さんが職員に手を上げました。"}, {"職員の腕を噛みました。", "利用者さんが職員の腕を噛みました。"}, {"職員を叩きました。", "利用者さんが職員を叩きました。"},
            {"肩を貸してください。", "肩につかまらせてください。"}, {"肩を貸しましょうか。", "私の肩につかまりますか。"}, {"腕を貸してください。", "腕を出してください。"}, {"自分で針を抜いてしまいました。", "利用者さんが自分で針を抜いてしまいました。"},
            {"自分の年が分かりません。", "利用者さんは自分の年が分かりません。"}, {"薬を嫌がって飲みません。", "利用者さんは薬を嫌がって飲みません。"}, {"薬を拒否しています。", "利用者さんが薬を拒否しています。"}, {"薬を枕の下に隠していました。", "利用者さんが薬を枕の下に隠していました。"},
            {"薬を間違えて別の人にあげてしまいました。", "間違えて、薬を別の人に渡してしまいました。"}, {"薬を飲みたがりません。", "利用者さんは薬を飲みたがりません。"}, {"触られるのを嫌がります。", "利用者さんは触られるのを嫌がります。"}, {"誰もナースコールに出ません。", "誰もナースコールに返事をしません。"},
            {"財布がないと騒いでいます。", "利用者さんが財布がないと騒いでいます。"}, {"部屋にいません。", "利用者さんが部屋にいません。"}, {"酸素マスクを自分で外してしまいます。", "利用者さんが酸素マスクを自分で外してしまいます。"}, {"間違えて、薬を別の人にあげてしまいました。", "間違えて、薬を別の人に渡してしまいました。"},
            {"隣の人のおかずを食べてしまいました。", "利用者さんが隣の人のおかずを食べてしまいました。"}, {"食べこぼしが多いです。", "利用者さんは食べこぼしが多いです。"}, {"食べたことを忘れています。", "利用者さんは食べたことを忘れています。"}, {"食べながら寝てしまいました。", "利用者さんが食べながら寝てしまいました。"},
            {"夕食は召し上がらなかった。", "利用者さんが夕食は召し上がらなかった。"}, {"昨日の夕食は全量召し上がりました。", "利用者さんが昨日の夕食は全量召し上がりました。"}, {"食欲がなく、昼食は召し上がらなかった。", "利用者さんが食欲がなく、昼食は召し上がらなかった。"}, {"夕食は手をつけられなかった。", "利用者さんが夕食は手をつけられなかった。"}, {"朝食は手をつけていません。", "利用者さんは朝食を一口も食べていません。"}, {"おかずは残されました。", "利用者さんがおかずは残されました。"}, {"夕食は完食されました。", "利用者さんが夕食は完食されました。"}, {"ベッドから落ちていました。", "利用者さんがベッドから落ちていました。"}, {"昨日の夜中、ベッドから落ちていました。", "昨日の夜中、利用者さんがベッドから落ちていました。"}, {"ベッドから落ちていたので、起こしました。", "利用者さんがベッドから落ちていたので、起こしました。"}, {"車椅子からずり落ちそうです。", "利用者さんが車椅子からずり落ちそうです。"}, {"お風呂は嫌だと言っています。", "利用者さんはお風呂は嫌だと言っています。"}, {"薬は飲みたくないと言いました。", "利用者さんは薬は飲みたくないと言いました。"}, {"ご飯を食べようとしません。", "利用者さんはご飯を食べようとしません。"}, {"今日は全然ご飯を食べようとしません。", "利用者さんは今日は全然ご飯を食べようとしません。"}, {"酸素がなくなりそうです。", "利用者さんの酸素がなくなりそうです。"}, {"食事に手をつけません。", "利用者さんは食事を一口も食べません。"}, {"食事を拒否します。", "利用者さんが食事を拒否します。"}, {"食器を投げました。", "利用者さんが食器を投げました。"}, {"飲み込めましたか。", "飲み込みましたか。"}, {"便を壁に塗りつけていました。", "利用者さんが便を壁に塗りつけていました。"}, {"便を手すりになすりつけてしまいました。", "利用者さんが便を手すりになすりつけてしまいました。"}, {"壁や床に便を塗っています。", "利用者さんが壁や床に便を塗っています。"}, {"壁に便を塗りつけていました。", "利用者さんが壁に便を塗りつけていました。"},
            {"鼻の管を引き抜きました。", "利用者さんが鼻の管を引き抜きました。"}, {"鼻の管を自分で抜いてしまいました。", "利用者さんが鼻の管を自分で抜いてしまいました。"}, {"今日は一日ぼんやりしています。", "利用者さんが今日は一日ぼんやりしています。"}, {"ご飯にほとんど手をつけませんでした。", "利用者さんはご飯をほとんど食べませんでした。"},
            {"夕食に手をつけていません。", "利用者さんは夕食を一口も食べていません。"}, {"そこに誰がいますか。", "そこにいるのは誰ですか。"}, {"部屋に誰がいますか。", "部屋にいるのは誰ですか。"}, {"毎日、亡くなったご主人を待っています。", "利用者さんは、毎日、亡くなったご主人を待っています。"},
            {"食堂に誰がいますか？", "食堂にいるのは誰ですか？"}, {"お風呂場に誰がいますか。", "お風呂場にいるのは誰ですか。"}, {"トイレの中に誰がいますか。", "トイレの中にいるのは誰ですか。"}, {"トイレに誰がいますか。", "トイレにいるのは誰ですか。"},
            {"コールがありました。", "ナースコールが鳴りました。"}, {"便を触っていました。", "利用者さんが便を触っていました。"}, {"おかずを半分残しました。", "利用者さんがおかずを半分残しました。"}, {"尿を漏らしていました。", "利用者さんが尿を漏らしていました。"},
            {"まぶたにものもらいができています。", "まぶたに、ものもらいができています。"}, {"薬は飲み込めましたか。", "薬は飲み込みましたか。"}, {"知らない人がいると何度も言います。", "利用者さんは、知らない人がいると何度も言います。"}, {"息子に会いたいと何度も言います。", "利用者さんは、息子に会いたいと何度も言います。"},
            {"財布を盗られたと何度も言います。", "利用者さんは、財布を盗られたと何度も言います。"}, {"水を飲みたいと何度も言っています。", "利用者さんは、水を飲みたいと何度も言っています。"}, {"最近、お風呂を嫌がります。", "利用者さんは最近、入浴を嫌がります。"}, {"寒がっています。", "利用者さんは寒がっています。"},
            {"尿を漏らしています。", "利用者さんが尿を漏らしています。"}, {"ベッドで尿を漏らしていました。", "利用者さんがベッドで尿を漏らしていました。"}, {"おしっこを漏らしています。", "利用者さんがおしっこを漏らしています。"}, {"朝、尿を漏らしていました。", "利用者さんが朝、尿を漏らしていました。"},
            {"あざやかな色ですね。"}, {"いきなり倒れました。", "利用者さんがいきなり倒れました。"}, {"おならをしてしまいました。"}, {"おねしょをしたら教えてください。"},
            {"おねしょをしても大丈夫ですよ。"}, {"おねしょをしましたか。"}, {"おむつの中に手を入れて確認しました。"}, {"おむつを自分で外さないでください。"},
            {"お客様が大声を出していました。"}, {"お弁当を完食しました。"}, {"お腹が張っていませんか。"}, {"お腹が空いたと言ってください。"},
            {"お茶でむせないように、ゆっくり飲んでください。"}, {"お茶をひっくり返してしまいました。"}, {"お金を貸してください。"}, {"お風呂を嫌がったら、どうしますか。", "入浴を嫌がったら、どうしますか。"},
            {"お風呂を嫌がる時は、無理に入れないでください。", "入浴を嫌がる時は、無理に入れないでください。"}, {"すぐいきます。"}, {"昼食は全量召し上がった？"}, {"夕食は召し上がりましたか。"}, {"どうぞお召し上がりください。"}, {"全部召し上がりましたね。"}, {"母は夕食を召し上がりました。"}, {"社長が来ました。昼食は召し上がりませんでした。"}, {"田中さんは部屋です。夕食は召し上がりませんでした。"}, {"全員召し上がりました。"}, {"召し上がれる物を教えてください。"}, {"妻を起こしたら、怒っていました。"}, {"主任に声をかけたら、怒りました。"}, {"携帯を落としていました。"}, {"枕がベッドから落ちていました。"}, {"床に落ちていました。"}, {"私はベッドから落ちました。"}, {"会議には行きたくないと言っています。"}, {"店長は嫌だと言っています。"}, {"妻はお風呂は嫌だと言っています。"}, {"子どもがご飯を食べようとしません。"}, {"食べようとしないときは、教えてください。"}, {"食べようとしませんか。"}, {"暖房でのぼせました。", "暖房でめまいがしました。"}, {"すみません、おならをしました。"}, {"ご飯を少し残しました、すみません。"}, {"便を漏らしてしまいました。ごめんなさい。"}, {"店長が来ました。怒っています。"}, {"同じことを何度も言いますが、手を洗ってください。"}, {"電話のコールに出てください。"}, {"たむしの薬です。"}, {"便を壁に塗りつけましたか。"}, {"便を壁に塗りつけないでください。"}, {"壁にペンキを塗りました。"}, {"田中さんは部屋です。便を壁に塗りつけていました。"},
            {"ぼんやりしていました。"}, {"みんながお菓子を欲しがります。"}, {"もっと水分を取ってください。"}, {"わざわざありがとうございます。"},
            {"オムツを外しました。"}, {"コールセンターに電話してください。"}, {"ゴミを投げました。"}, {"トイレにいきました。"},
            {"トイレに紙がありません。"}, {"トイレに間に合いましたか。"}, {"トイレに間に合いませんでしたか。"}, {"ナースコールを何度も押さないでください。"},
            {"ナースコールを何度も押しましたか。"}, {"ナースコールを何度も押しましたが、誰も来ません。"}, {"ファスナー付きの服を着せてください。"}, {"ボールを投げました。"},
            {"一人でオムツを交換しました。"}, {"一人でトイレに行こうとしないでください。"}, {"一人で点滴を外しました。"}, {"一人で立たせようとしました。"},
            {"一人で起こそうとしました。"}, {"一人で運ぼうとしましたが、重くて無理でした。"}, {"佐藤さんが点滴を自分で抜いてしまいました。"}, {"体をひっくり返してください。"},
            {"何度もナースコールを押したのに、来てくれませんでした。"}, {"何度も言いますが、薬は毎日飲んでください。"}, {"便を触ってしまったので、手を洗ってきます。"}, {"傷のガーゼを取りました。"},
            {"入れ歯をなくさないでください。"}, {"入れ歯をなくしましたか。"}, {"入浴を拒否しましたか。"}, {"全部食べましたね。"},
            {"別に急ぎません。"}, {"別に洗わなくてもいいです。"}, {"別に洗濯しなくてもいいです。"}, {"反対の意見があります。"},
            {"反対側の袖から通してください。"}, {"口臭が気になりますか。"}, {"同じことを何度も聞かれました。"}, {"同じことを何度も言いました。"},
            {"同じ話を何度もされました。"}, {"名前が分かりません。"}, {"外に出てください。"}, {"外に出ようとしたら、雨が降ってきました。"},
            {"外出しますか。"}, {"外泊の届けを出してください。"}, {"夜勤が続いて、昼夜逆転しています。"}, {"大きな声で怒鳴られました。"},
            {"大声を出さないでください。"}, {"子どもがお菓子を欲しがっています。"}, {"完食しましたか。"}, {"完食しましたね。"},
            {"居眠りをしてしまいました。"}, {"左手を手伝ってください。"}, {"布団をひっくり返しました。"}, {"手を貸してください。"},
            {"暴言を言われました。"}, {"朝まで一度も休みませんでした。"}, {"朝まで働きました。"}, {"朝まで起きていました。"},
            {"椅子の上に膝をつかないでください。"}, {"検査で便を取りました。"}, {"残業を拒否しました。"}, {"水分をあまり取りませんね。"},
            {"混乱しています。"}, {"湿布をはがしてください。"}, {"湿布をはがしました。"}, {"点滴の針を抜きました。"},
            {"点滴を抜きました。"}, {"点滴を自分で抜いたのは、田中さんです。"}, {"点滴を自分で抜かないでください。"}, {"点滴を自分で抜きましたか。"},
            {"父は薬を飲みたがりません。"}, {"片麻痺の方を介助しました。"}, {"田中さんは水を飲みたがりません。"}, {"病院にいきましょう。"},
            {"痛いと何度も言われました。"}, {"目を閉じて、動かないでください。"}, {"目を閉じてください。"}, {"着替えをロッカーから出してください。"},
            {"確かに欲しがりますね。"}, {"私が物を投げました。"}, {"私のことをどう思っていますか。"}, {"私のことを先生と呼ばないでください。"},
            {"私のことを呼びましたか。"}, {"私は入浴を拒否しました。"}, {"私は薬を枕の下に隠しました。"}, {"管を抜いてください。"},
            {"膝をついて拭きました。"}, {"自分の名前を書いてください。"}, {"荷物を投げないでください。"}, {"薬を隠しましたか。"},
            {"薬を飲みたがらない時は、教えてください。"}, {"行きます。"}, {"誰が欲しがっていますか。"}, {"課長が怒鳴っていました。"},
            {"課長は部屋にいません。"}, {"足の裏にあざがあります。"}, {"部屋に田中さんがいません。"}, {"部屋に誰もいません。"},
            {"電話に出てください。"}, {"食べながら話さないでください。"}, {"魚をひっくり返して焼いてください。"},
        }) eq(SourceWords.ja(p[0]), p[p.length - 1], "who did it " + p[0]);
        // struck, not patted; pinched, spat at, leaked, pulled out, passed wind (2027-01-01)
        for (String[] h : new String[][]{
            {"ne", "あざは痛いですか。", "あざ=निलो दाग"}, {"ne", "あの方に平手打ちされました。", "平手打ちされ=थप्पड हान्नुभयो"}, {"ne", "いきまないでください。", "いきまない=बल गर्ने"},
            {"ne", "いきんでも出ません。", "いきんでも=बल गर्दा पनि"}, {"ne", "うんちがしたいですか。", "うんちがした=दिसा गर्न मन"}, {"ne", "おしっこがしたいです。", "おしっこがした=पिसाब गर्न मन"},
            {"ne", "おじいさんが私の顔をひっぱたきました。", "ひっぱた=थप्पड हान्ने おじいさん=हजुरबुबा"}, {"ne", "おじいさんに押されました。", "押され=धकेलिने おじいさん=हजुरबुबा"}, {"ne", "おならが出ません。", "おなら=पाद"},
            {"ne", "おねしょをしましたか。", "おねしょを=ओछ्यानमै पिसाब गर्ने"}, {"ne", "おばあさんに顔をたたかれました。", "たたかれました=हिर्काउनुभयो 顔をたたかれ=अनुहारमा हिर्काउनुभयो おばあさん=हजुरआमा"}, {"ne", "お腹が張っています。", "お腹が張=पेट फुल्ने"},
            {"ne", "お腹を蹴られました。", "お腹を蹴られ=पेटमा लात हानियो"}, {"ne", "かかとのまめがつぶれています。", "まめがつぶれています=फोका फुटेको छ かかと=कुर्कुच्चा"}, {"ne", "さいきんでは、よく眠れています。", ""},
            {"ne", "さいきんでも、よく来ます。", ""}, {"ne", "すりつぶしたご飯です。", "すりつぶしたご飯=पिसेको खाना"}, {"ne", "すりつぶして出してください。", "すりつぶして出=पिसेर खान दिने"},
            {"ne", "たたかれました。", "たたかれ=हिर्काइयो"}, {"ne", "たむしです。", "たむし=दाद"}, {"ne", "つねられました。", "つねられ=चिमोटियो"},
            {"ne", "なかなか起きません。", "なかなか起き=सजिलै उठ्ने"}, {"ne", "ぼんやりしていました。", "ぼんやりして=टोलाएर बस्ने"}, {"ne", "グーにしてください。", "グーに=मुठी पार्ने"},
            {"ne", "ミトンを外してしまいました。", "ミトン=मिटन"}, {"ne", "便を漏らしていませんか。", "便を漏らし=लुगामै दिसा गर्ने"}, {"ne", "冷罨法をお願いします。", "冷罨法=चिसोले सेक्ने"},
            {"ne", "利用者さんがおしっこを漏らしました。", "おしっこを漏らしました=लुगामै पिसाब भयो 利用者さん=सेवाग्राही おしっこを漏らし=लुगामै पिसाब गर्ने"}, {"ne", "利用者さんがご飯を口にためています。", "利用者さん=सेवाग्राही 口にため=मुखमै राखिराख्ने"}, {"ne", "利用者さんがズボンに漏らしました。", "利用者さん=सेवाग्राही ズボンに漏らし=पाइन्टमै पिसाब गर्ने"},
            {"ne", "利用者さんがベッドで漏らしてしまいました。", "利用者さん=सेवाग्राही ベッドで漏らし=ओछ्यानमै पिसाब गर्ने"}, {"ne", "利用者さんが便をいじっていました。", "利用者さん=सेवाग्राही 便をいじ=दिसा हातले चलाउने"}, {"ne", "利用者さんが傷をかきむしってしまいます。", "利用者さん=सेवाग्राही 傷をかきむし=घाउ चिथोर्ने"},
            {"ne", "利用者さんが尿を漏らしていないか見てください。", "利用者さん=सेवाग्राही 尿を漏らし=पिसाब चुहाउने"}, {"ne", "利用者さんが尿を漏らしていました。", "利用者さん=सेवाग्राही 尿を漏らしていました=पिसाब चुहाउनुभएको थियो"}, {"ne", "利用者さんが尿を漏らしています。", "利用者さん=सेवाग्राही 尿を漏らしています=पिसाब चुहाउनुभएको छ"},
            {"ne", "利用者さんが私の手をたたきました。", "利用者さん=सेवाग्राही 手をたた=हातमा हिर्काउने"}, {"ne", "利用者さんが私の頬をたたきました。", "利用者さん=सेवाग्राही 頬をたた=गालामा हिर्काउने"}, {"ne", "利用者さんが私の頭をたたきました。", "利用者さん=सेवाग्राही 頭をたた=टाउकोमा हिर्काउने"},
            {"ne", "利用者さんが私をたたきました。", "利用者さん=सेवाग्राही たた=हिर्काउने"}, {"ne", "利用者さんが職員に唾を吐きました。", "利用者さん=सेवाग्राही 唾を吐=थुक्ने"}, {"ne", "利用者さんが職員に平手打ちをしました。", "利用者さん=सेवाग्राही 平手打ち=थप्पड हान्ने"},
            {"ne", "利用者さんが職員のお腹をたたきました。", "利用者さん=सेवाग्राही お腹をたた=पेटमा हिर्काउने"}, {"ne", "利用者さんが職員の腕をたたきました。", "利用者さん=सेवाग्राही 腕をたた=पाखुरामा हिर्काउने"}, {"ne", "利用者さんが職員の足をたたきました。", "利用者さん=सेवाग्राही 足をたた=खुट्टामा हिर्काउने"},
            {"ne", "利用者さんが職員の顔をたたきました。", "利用者さん=सेवाग्राही 顔をたた=अनुहारमा हिर्काउने"}, {"ne", "利用者さんが職員を蹴りました。", "利用者さん=सेवाग्राही 蹴=लात हान्ने"}, {"ne", "利用者さんにお腹をたたかれました。", "たたかれました=हिर्काउनुभयो 利用者さん=सेवाग्राही お腹をたたかれ=पेटमा हिर्काउनुभयो 腹をたたかれ=पेटमा हिर्काइयो"},
            {"ne", "利用者さんに背中をたたかれました。", "たたかれました=हिर्काउनुभयो 利用者さん=सेवाग्राही 背中をたたかれ=ढाडमा हिर्काउनुभयो"}, {"ne", "利用者さんに腕をたたかれました。", "たたかれました=हिर्काउनुभयो 利用者さん=सेवाग्राही 腕をたたかれ=पाखुरामा हिर्काउनुभयो"}, {"ne", "利用者さんに足をたたかれました。", "たたかれました=हिर्काउनुभयो 利用者さん=सेवाग्राही 足をたたかれ=खुट्टामा हिर्काउनुभयो"},
            {"ne", "利用者さんに頬をたたかれました。", "利用者さん=सेवाग्राही 頬をたたかれ=गालामा हिर्काउनुभयो"}, {"ne", "利用者さんに頭をたたかれました。", "たたかれました=हिर्काउनुभयो 利用者さん=सेवाग्राही 頭をたたかれ=टाउकोमा हिर्काउनुभयो"}, {"ne", "利用者さんの目がうつろです。", "利用者さん=सेवाग्राही 目がうつろ=शून्य आँखा"},
            {"ne", "利用者さんは薬を嫌がって飲みません。", "利用者さん=सेवाग्राही 嫌がって飲みません=मन नलागेर खानुहुन्न"}, {"ne", "利用者さんは触られるのを嫌がります。", "利用者さん=सेवाग्राही 触られるの=अरूले छोएको"}, {"ne", "利用者さんは食べこぼしが多いです。", "利用者さん=सेवाग्राही 食べこぼし=खाँदा खाना पोखिने"},
            {"ne", "反対を向いてください。", "反対を向=अर्कोतिर फर्किने"}, {"ne", "口の中の物を吐き出してください。", "口の中の物=मुखमा भएको कुरा 吐き出=थुक्ने"}, {"ne", "味噌汁をひっくり返しました。", "汁をひっくり返=घोप्ट्याउने"},
            {"ne", "唾をかけられました。", "唾をかけられ=थुकियो"}, {"ne", "外出しますか。", "外出=बाहिर जाने"}, {"ne", "外泊しています。", "外泊=बाहिर रात बिताउने"},
            {"ne", "平手で顔をたたかれました。", "顔をたたかれ=अनुहारमा हिर्काइयो 平手で=थप्पडले"}, {"ne", "心臓が悪いです。", "心臓が悪い=मुटुको रोग"}, {"ne", "息を吸ってください。", "息を吸=सास भित्र तान्ने"},
            {"ne", "手にまめができました。", "まめ=फोका"}, {"ne", "手のまめがつぶれました。", "まめがつぶれました=फोका फुट्यो"}, {"ne", "手をたたかれました。", "手をたたかれ=हातमा हिर्काइयो"},
            {"ne", "手をつねられました。", "手をつねられ=हातमा चिमोटियो"}, {"ne", "手を出してください。", "手を出=हात अगाडि ल्याउने"}, {"ne", "杖をついてください。", "杖をつ=लौरो टेक्ने"},
            {"ne", "水分をあまり取りませんね。", "水分をあまり取り=पानी धेरै नपिउने"}, {"ne", "温罨法をしてください。", "温罨法=तातोले सेक्ने"}, {"ne", "点滴が落ちていません。", "点滴が落ち=सलाइन थोपा-थोपा झर्ने"},
            {"ne", "無断外出に気をつけてください。", ""}, {"ne", "田中さんに手をたたかれました。", "たたかれました=हिर्काउनुभयो 手をたたかれ=हातमा हिर्काउनुभयो"}, {"ne", "痛くない方の手でつかまってください。", "つかまって=समात्नु 痛くない方の手=नदुखेको हात"},
            {"ne", "痰を吸引しました。", "痰を吸引=खकार तान्ने"}, {"ne", "股にたむしができています。", "たむしができています=दादको रोग लागेको छ 股=काछ"}, {"ne", "股にたむしができました。", "股=काछ たむしができました=दादको रोग लाग्यो"},
            {"ne", "肩を貸しました。", "肩を貸=काँधको सहारा दिने"}, {"ne", "背中をたたかれました。", "背中をたたかれ=ढाडमा हिर्काइयो"}, {"ne", "背中を蹴られました。", "背中を蹴られ=ढाडमा लात हानियो"},
            {"ne", "腕にぶつぶつが出ています。", "ぶつぶつ=बिमिरा"}, {"ne", "腕をたたかれました。", "腕をたたかれ=पाखुरामा हिर्काइयो"}, {"ne", "腕をつねられました。", "腕をつねられ=पाखुरामा चिमोटियो"},
            {"ne", "腰を蹴られました。", "腰を蹴られ=कम्मरमा लात हानियो"}, {"ne", "膝をつきました。", "膝をつ=घुँडा टेक्ने"}, {"ne", "薬を吐いてしまいました。", "薬を吐いて=औषधि बान्ता"},
            {"ne", "薬を吐き出さないでください。", "薬を吐き出=औषधि थुक्ने"}, {"ne", "誰が転びましたか。", "誰が転び=को लड्यो"}, {"ne", "足にたむしがあります。", "たむし=दादको रोग"},
            {"ne", "足をたたかれました。", "足をたたかれ=खुट्टामा हिर्काइयो"}, {"ne", "足をつねられました。", "足をつねられ=खुट्टामा चिमोटियो"}, {"ne", "足を蹴られました。", "足を蹴られ=खुट्टामा लात हानियो"},
            {"ne", "蹴られました。", "蹴られ=लात हानियो"}, {"ne", "頬をたたかれました。", "頬をたたかれ=गालामा हिर्काइयो"}, {"ne", "頬を平手打ちされました。", "平手打ちされ=थप्पड हानियो 頬=गाला"},
            {"ne", "頭をたたかれました。", "頭をたたかれ=टाउकोमा हिर्काइयो"}, {"ne", "顔をつねられました。", "顔をつねられ=गालामा चिमोटियो"}, {"ne", "顔を蹴られました。", "顔を蹴られ=अनुहारमा लात हानियो"},
            {"ne", "飲み込みましたか。", "飲み込みましたか=निल्नुभयो"}, {"vi", "いきまないでください。", "いきまない=rặn"}, {"vi", "いきんでも出ません。", "いきんでも=dù có rặn"},
            {"vi", "おかずだけ食べました。", "おかず=món ăn kèm"}, {"vi", "おかわりをせがまれました。", "おかわりをせがまれ=bị đòi ăn thêm"}, {"vi", "おならが出ません。", "おなら=xì hơi"},
            {"vi", "おねしょでシーツが汚れています。", "シーツ=ga trải giường おねしょ=tè dầm"}, {"vi", "お腹をたたかれました。", "お腹をたたかれ=đánh vào bụng"}, {"vi", "かかとのまめがつぶれています。", "かかと=gót chân まめがつぶれています=mụn nước đã bị vỡ"},
            {"vi", "さいきんでは、よく眠れています。", ""}, {"vi", "さいきんでも、よく来ます。", ""}, {"vi", "たたかれました。", "たたかれ=đánh"},
            {"vi", "たむしです。", "たむし=bệnh hắc lào"}, {"vi", "つねられました。", "つねられ=véo"}, {"vi", "なかなか寝つけません。", "なかなか寝つけません=mãi không ngủ được"},
            {"vi", "なかなか起きません。", "なかなか起きません=mãi không chịu dậy"}, {"vi", "グーにしてください。", "グーに=nắm tay lại"}, {"vi", "ズボンのファスナーを下ろしてください。", "ファスナーを下ろ=kéo khóa xuống"},
            {"vi", "ファスナーが壊れました。", "ファスナー=khóa kéo"}, {"vi", "ファスナーを閉めてください。", "ファスナーを閉め=kéo khóa lên"}, {"vi", "ベビーパウダーを塗ってください。", "ベビーパウダー=phấn rôm"},
            {"vi", "ミトンを外してしまいました。", "ミトン=bao tay"}, {"vi", "一晩中寝つけないようです。", "寝つけない=không ngủ được"}, {"vi", "今夜は誰が泊まりますか。", "誰が泊まり=ai sẽ ngủ lại"},
            {"vi", "今日来るのは誰ですか。", "来るのは誰=ai sẽ đến"}, {"vi", "仰向けに寝かせてください。", "仰向けに寝かせ=cho nằm ngửa"}, {"vi", "便を漏らしていませんか。", "便を漏ら=són phân"},
            {"vi", "冷ましてから食べさせてください。", "食べさせて=cho ăn"}, {"vi", "冷罨法をお願いします。", "冷罨法=chườm lạnh"}, {"vi", "利用者さんがズボンに漏らしました。", "漏ら=són tiểu 利用者さん=người được chăm sóc"},
            {"vi", "利用者さんが傷をかきむしってしまいます。", "傷をかきむし=gãi vết thương 利用者さん=người được chăm sóc"}, {"vi", "利用者さんが包帯を自分で取ってしまいました。", "包帯=băng gạc 利用者さん=người được chăm sóc"}, {"vi", "利用者さんが尿の管を自分で抜いてしまいました。", "管を自分で抜=tự rút ống ra 利用者さん=người được chăm sóc"},
            {"vi", "利用者さんが私の手をたたきました。", "手をたた=đánh vào tay 利用者さん=người được chăm sóc"}, {"vi", "利用者さんが私の頬をたたきました。", "頬をたた=tát vào mặt 利用者さん=người được chăm sóc"}, {"vi", "利用者さんが私の頭をたたきました。", "頭をたた=đánh vào đầu 利用者さん=người được chăm sóc"},
            {"vi", "利用者さんが私をたたきました。", "たた=đánh 利用者さん=người được chăm sóc"}, {"vi", "利用者さんが職員のお腹をたたきました。", "お腹をたた=đánh vào bụng 利用者さん=người được chăm sóc"}, {"vi", "利用者さんが職員の腕をたたきました。", "腕をたた=đánh vào cánh tay 利用者さん=người được chăm sóc"},
            {"vi", "利用者さんが職員の足をたたきました。", "足をたた=đánh vào chân 利用者さん=người được chăm sóc"}, {"vi", "利用者さんが自分で針を抜いてしまいました。", "自分で針を抜=tự rút ra 利用者さん=người được chăm sóc"}, {"vi", "利用者さんの目がうつろです。", "目がうつろ=mắt lờ đờ 利用者さん=người được chăm sóc"},
            {"vi", "利用者さんはうつろな目をしています。", "うつろな目=đôi mắt lờ đờ 利用者さん=người được chăm sóc"}, {"vi", "利用者さんは意識がはっきりしません。", "意識がはっきりしません=không tỉnh táo 利用者さん=người được chăm sóc"}, {"vi", "利用者さんは食べこぼしが多いです。", "食べこぼし=rơi vãi thức ăn 利用者さん=người được chăm sóc"},
            {"vi", "口臭が気になりますか。", "口臭=hôi miệng"}, {"vi", "右の片麻痺がある方です。", "片麻痺=liệt nửa người"}, {"vi", "吐き出してください。", "吐き出=nhổ ra"},
            {"vi", "味噌汁をひっくり返しました。", "汁をひっくり返=làm đổ"}, {"vi", "唾をかけられました。", "唾をかけられ=nhổ nước bọt vào"}, {"vi", "外泊しています。", "外泊=ngủ qua đêm ở ngoài"},
            {"vi", "平手で顔をたたかれました。", "平手で顔をたた=tát vào mặt 顔をたたかれ=tát vào mặt"}, {"vi", "手のまめがつぶれました。", "まめ=mụn nước"}, {"vi", "手をたたかれました。", "手をたたかれ=đánh vào tay"},
            {"vi", "手をつねられました。", "手をつねられ=véo vào tay"}, {"vi", "抱きつかれました。", "抱きつかれ=ôm chầm lấy"}, {"vi", "横向きに寝かせてください。", "横向きに寝かせ=cho nằm nghiêng"},
            {"vi", "温罨法をしてください。", "温罨法=chườm ấm"}, {"vi", "湿布をはがしました。", "湿布をはが=bóc miếng dán giảm đau"}, {"vi", "点滴が落ちていません。", "点滴が落ちていません=dịch truyền không chảy"},
            {"vi", "点滴を抜きました。", "点滴を抜=rút kim truyền dịch 点滴を抜=rút dây truyền dịch"}, {"vi", "点滴を自分で抜きましたか。", "点滴を自分で抜=tự rút dây truyền dịch"}, {"vi", "点耳薬は朝と夜に2滴です。", "点耳薬=thuốc nhỏ tai"},
            {"vi", "無断外出に気をつけてください。", ""}, {"vi", "管が抜けそうです。", "管が抜けそう=sắp bị tuột"}, {"vi", "肩をたたいて起こしてください。", "肩をたたいて起こ=vỗ vai đánh thức"},
            {"vi", "背中に湿疹があります。", "湿疹=chàm 背中=lưng"}, {"vi", "背中をたたかれました。", "背中をたたかれ=đánh vào lưng"}, {"vi", "腕にぶつぶつが出ています。", "ぶつぶつ=mẩn đỏ"},
            {"vi", "腕をたたかれました。", "腕をたたかれ=đánh vào cánh tay"}, {"vi", "腕をつねられました。", "腕をつねられ=véo vào cánh tay"}, {"vi", "腰を上げてください。", "腰を上げ=nâng hông lên"},
            {"vi", "膝にかさぶたができています。", "かさぶたができています=vết thương đã đóng vảy"}, {"vi", "膝をついて拭きました。", "膝をついて=quỳ gối"}, {"vi", "膝をつきました。", "膝をつき=khuỵu gối"},
            {"vi", "膿がたまっています。", "膿=mủ"}, {"vi", "誰がいますか。", "誰がい=ai đang có mặt"}, {"vi", "誰が来ますか。", "誰が来=ai sẽ đến"},
            {"vi", "足に水虫があります。", "水虫=nấm da chân"}, {"vi", "足をたたかれました。", "足をたたかれ=đánh vào chân"}, {"vi", "足をつねられました。", "足をつねられ=véo vào chân"},
            {"vi", "針が抜けています。", "針が抜け=kim truyền bị tuột"}, {"vi", "靴を左右逆に履いています。", "左右逆に=ngược bên trái phải"}, {"vi", "頬を平手打ちされました。", "平手打ち=tát"},
            {"vi", "頭をたたかれました。", "頭をたたかれ=đánh vào đầu"}, {"vi", "顔にしみが増えました。", "しみ=vết nám"}, {"vi", "顔をつねられました。", "顔をつねられ=véo vào má"},
            {"vi", "顔をひっぱたかれました。", "ひっぱた=tát"},
        }) eq(hints("ja", h[0], h[1]), h[2], "hint " + h[0] + " " + h[1]);
        // how he spent the day, who woke up angry, whom to dress: 昼寝をしました came out as "I took a nap" (2027-01-01)
        for (String[] p : new String[][]{
            {"水分は取れていますが、尿が少ないです。", "利用者さんは水分は取れていますが、尿が少ないです。"}, {"車いすに移るとき、少しふらつきました。", "利用者さんが車いすに移るとき、少しふらつきました。"}, {"目を離したら、いなくなっていました。", "目を離したら、利用者さんが行方不明になっていました。"}, {"奥さんが亡くなったことを、まだ知りません。", "利用者さんは、奥さんが亡くなったことを、まだ知りません。"},
            {"手早く着替えさせてください。", "利用者さんを手早く着替えさせてください。"}, {"順番に案内してください。", "利用者さんを順番に案内してください。"}, {"娘さんと一緒に出かけました。", "利用者さんは娘さんと一緒に出かけました。"}, {"食べ終わったら、薬を渡してください。", "食べ終わったら、利用者さんに薬を渡してください。"},
            {"足がつくまで、手を離さないでください。", "足が床につくまで、手を離さないでください。"}, {"声をかけてから、布団をめくってください。", "利用者さんに声をかけてから、布団をめくってください。"}, {"できることは、自分でやってもらってください。", "利用者さんができることは、自分でやってもらってください。"}, {"左側に置いた物に気づきません。", "利用者さんは、左側に置いた物に気づきません。"},
            {"食べ物で遊んでいます。", "利用者さんが食べ物で遊んでいます。"}, {"ほかの人の分まで食べてしまいます。", "利用者さんがほかの人の分まで食べてしまいます。"}, {"食べたのに、まだ食べていないと言います。", "食べたのに、利用者さんは「まだ食べていない」と言います。"}, {"静かに過ごしています。", "利用者さんは静かに過ごしています。"},
            {"起こしたら、怒っていました。", "起こしたら、利用者さんが怒っていました。"}, {"リハビリはまだです。", "利用者さんはリハビリがまだです。"}, {"奥さんが亡くなったことを知りません。", "利用者さんは、奥さんが亡くなったことを知りません。"}, {"ご主人が亡くなったことを、まだ話していません。", "ご主人が亡くなったことを、利用者さんにはまだ話していません。"},
            {"息子さんが亡くなったことを、分かっていません。", "利用者さんは、息子さんが亡くなったことを、分かっていません。"}, {"いいと言うまで、起きないでください。", "私がいいと言うまで、起きないでください。"}, {"食堂に案内してください。", "利用者さんを食堂に案内してください。"}, {"お部屋に案内してください。", "利用者さんをお部屋に案内してください。"},
            {"順番に食堂へ案内してください。", "利用者さんを順番に食堂へ案内してください。"}, {"着替えさせてください。", "利用者さんを着替えさせてください。"}, {"パジャマに着替えさせてください。", "利用者さんをパジャマに着替えさせてください。"}, {"早く着替えさせてあげてください。", "利用者さんを早く着替えさせてあげてください。"},
            {"娘さんと一緒に散歩しました。", "利用者さんは娘さんと一緒に散歩しました。"}, {"息子さんと一緒に帰りました。", "利用者さんは息子さんと一緒に帰りました。"}, {"ご家族と一緒に外出しました。", "利用者さんはご家族と一緒に外出しました。"}, {"お孫さんの写真を見ていました。", "利用者さんはお孫さんの写真を見ていました。"},
            {"体を動かす前に、必ず声をかけてください。", "利用者さんの体を動かす前に、必ず声をかけてください。"}, {"声をかけてから、体を起こしてください。", "利用者さんに声をかけてから、体を起こしてください。"}, {"声をかけてから、ズボンを下ろしてください。", "利用者さんに声をかけてから、ズボンを下ろしてください。"}, {"穏やかに過ごしています。", "利用者さんは穏やかに過ごしています。"},
            {"穏やかに過ごしていました。", "利用者さんは穏やかに過ごしていました。"}, {"今日は一日、穏やかに過ごしました。", "利用者さんは今日は一日、穏やかに過ごしました。"}, {"落ち着いて過ごしています。", "利用者さんは落ち着いて過ごしています。"}, {"昨日は落ち着いて過ごしていました。", "利用者さんは昨日は落ち着いて過ごしていました。"},
            {"特に問題なく過ごしました。", "利用者さんは特に問題なく過ごしました。"}, {"日中はホールで過ごしています。", "利用者さんは日中はホールで過ごしています。"}, {"ベッドの上で過ごすことが多いです。", "利用者さんはベッドの上で過ごすことが多いです。"}, {"いいと言うまで、動かないでください。", "私がいいと言うまで、動かないでください。"},
            {"食後に、この薬を渡してください。", "食後に、利用者さんにこの薬を渡してください。"}, {"朝の薬を渡してください。", "利用者さんに朝の薬を渡してください。"}, {"気づいたら、いなくなっていました。", "気づいたら、利用者さんが行方不明になっていました。"}, {"左側のおかずに気づかないことがあります。", "利用者さんは、左側のおかずに気づかないことがあります。"},
            {"さっき食べたのに、食べていないと言います。", "さっき食べたのに、利用者さんは「食べていない」と言います。"}, {"薬を飲んだのに、まだ飲んでいないと言います。", "薬を飲んだのに、利用者さんは「まだ飲んでいない」と言います。"}, {"食べていないのに、もう食べたと言います。", "食べていないのに、利用者さんは「もう食べた」と言います。"}, {"ほかの人の分まで食べてしまいました。", "利用者さんがほかの人の分まで食べてしまいました。"},
            {"他の人の分も食べました。", "利用者さんが他の人の分も食べました。"}, {"痛いのに、痛くないと言います。", "痛いのに、利用者さんは「痛くない」と言います。"}, {"熱があるのに、大丈夫だと言います。", "熱があるのに、利用者さんは「大丈夫だ」と言います。"}, {"まだ昼なのに、もう夜だと言います。", "まだ昼なのに、利用者さんは「もう夜だ」と言います。"},
            {"ご飯を食べたのに、まだ食べていないと言っています。", "ご飯を食べたのに、利用者さんは「まだ食べていない」と言っています。"}, {"薬を飲んでいないのに、飲んだと言います。", "薬を飲んでいないのに、利用者さんは「飲んだ」と言います。"}, {"トイレに行ったのに、行っていないと言います。", "トイレに行ったのに、利用者さんは「行っていない」と言います。"}, {"居室で静かに過ごしています。", "利用者さんは居室で静かに過ごしています。"},
            {"食堂でゆっくり過ごしていました。", "利用者さんは食堂でゆっくり過ごしていました。"}, {"昼間はほとんどベッドで過ごしています。", "利用者さんは昼間はほとんどベッドで過ごしています。"}, {"今日は変わりなく過ごしました。", "利用者さんは今日は変わりなく過ごしました。"}, {"朝起こしたら、急に泣き出しました。", "朝起こしたら、利用者さんが急に泣き出しました。"},
            {"触ったら、怒りました。", "触ったら、利用者さんが怒りました。"}, {"体を動かそうとしたら、嫌がりました。", "体を動かそうとしたら、利用者さんが嫌がりました。"}, {"声をかけたら、怒っていました。", "声をかけたら、利用者さんが怒っていました。"}, {"足を動かす前に、声をかけてください。", "利用者さんの足を動かす前に、声をかけてください。"},
            {"体を拭く前に、必ず声をかけてください。", "利用者さんの体を拭く前に、必ず声をかけてください。"}, {"できることは、なるべくご自分でやってもらってください。", "利用者さんができることは、なるべくご自分でやってもらってください。"}, {"自分でできることは、自分でしてもらってください。", "利用者さんができることは、自分でしてもらってください。"}, {"汚れたので、着替えさせてください。", "汚れたので、利用者さんを着替えさせてください。"},
            {"濡れているので、すぐに着替えさせてください。", "濡れているので、利用者さんをすぐに着替えさせてください。"}, {"お風呂のあとに、着替えさせてください。", "お風呂のあとに、利用者さんを着替えさせてください。"}, {"寝る前に、パジャマに着替えさせてください。", "寝る前に、利用者さんをパジャマに着替えさせてください。"}, {"新しい服に着替えさせてあげてください。", "利用者さんを新しい服に着替えさせてあげてください。"},
            {"体を動かそうとしたら、怒りました。", "体を動かそうとしたら、利用者さんが怒りました。"}, {"汗をかいたので、すぐ着替えさせてください。", "汗をかいたので、利用者さんをすぐ着替えさせてください。"}, {"服が汚れたら、着替えさせてあげてください。", "服が汚れたら、利用者さんを着替えさせてあげてください。"}, {"今日は一人で寂しそうです。", "利用者さんは今日は一人で寂しそうです。"},
            {"今日も一人で寂しそうでした。", "利用者さんは今日も一人で寂しそうでした。"}, {"寂しそうです。", "利用者さんは寂しそうです。"}, {"今日は寂しそうにしていました。", "利用者さんは今日は寂しそうにしていました。"}, {"リハビリはまだなんです。", "利用者さんはリハビリがまだなんです。"},
            {"他の人の分まで食べてしまいました。", "利用者さんが他の人の分まで食べてしまいました。"}, {"隣の人の分も飲んでしまいました。", "利用者さんが隣の人の分も飲んでしまいました。"}, {"他の人のお茶を飲んでしまいました。", "利用者さんが他の人のお茶を飲んでしまいました。"}, {"お孫さんと遊んでいました。", "利用者さんはお孫さんと遊んでいました。"},
            {"寂しそうにしていました。", "利用者さんは寂しそうにしていました。"}, {"何か言いたそうにしています。", "利用者さんは何か言いたがっています。"}, {"何か探しているようです。", "利用者さんは何か探しているようです。"}, {"食べたそうにしています。", "利用者さんは食べたがっています。"},
            {"帰りたそうにしています。", "利用者さんは帰りたがっています。"}, {"何か食べたそうにしています。", "利用者さんは何か食べたがっています。"}, {"水を飲みたそうにしています。", "利用者さんは水を飲みたがっています。"}, {"外に行きたそうにしていました。", "利用者さんは外に行きたがっていました。"},
            {"話したそうにしていました。", "話したがっていました。"}, {"寝たそうにしています。", "利用者さんは寝たがっています。"}, {"トイレに行きたそうにしています。", "利用者さんはトイレに行きたがっています。"}, {"道に迷っているようです。", "利用者さんは道に迷っているようです。"},
            {"誰かを探しているようです。", "利用者さんは誰かを探しているようです。"}, {"よく聞こえていないようです。", "利用者さんはよく聞こえていないようです。"}, {"リハビリはまだなので、待ってください。", "利用者さんはリハビリがまだなので、待ってください。"}, {"静かにしてください。"},
            {"静かに寝ています。"}, {"手を洗わせてください。"}, {"自分で食べさせてください。"}, {"先生がいいと言うまで、歩かないでください。"},
            {"薬を受付に渡してください。"}, {"ご家族は何人ですか。"}, {"家でゆっくり過ごしました。"}, {"お風呂はまだですか。"},
            {"薬はまだですよね。"}, {"ご飯はまだですか？"}, {"楽しい時間を過ごしました。"}, {"いかがお過ごしですか。"},
            {"娘は静かに過ごしています。"}, {"私は穏やかに過ごしています。"}, {"連休は実家で過ごしました。"}, {"妻と一緒に散歩しました。"},
            {"友達と出かけました。"}, {"私は娘さんと一緒に帰りました。"}, {"田中さんは息子さんと帰りました。"}, {"母が亡くなったことを、まだ知りません。"},
            {"父が亡くなったことを、まだ話していません。"}, {"奥さんが亡くなったことを、知っていますか。"}, {"財布がなくなっていました。"}, {"田中さんがいなくなっていました。", "田中さんが行方不明になっていました。"},
            {"犬がいなくなっていました。"}, {"気づいたら、寝ていました。"}, {"間違いに気づきませんでした。"}, {"右側の車に気づきませんでした。"},
            {"私は田中と言います。"}, {"田中さんは、食べたのに、食べていないと言います。"}, {"ベトナム語では、何と言いますか。"}, {"食べたのに、お腹がすきました。"},
            {"これは日本語で何と言いますか。"}, {"食後に、看護師に薬を渡してください。"}, {"薬を渡してください。"}, {"食後に飲んでください。"},
            {"食べ終わったら、お皿を渡してください。"}, {"田中さんがいいと言うまで、待ってください。"}, {"私に声をかけてから、ベッドを動かしてください。"}, {"看護師に声をかけてから、体を起こしてください。"},
            {"お客様を食堂に案内してください。"}, {"ご家族をお部屋に案内してください。"}, {"駅まで案内してください。"}, {"受付に案内してください。"},
            {"子供が食べ物で遊んでいます。"}, {"食べ物で遊ばないでください。"}, {"私はベッドに戻りました。"}, {"部屋に戻りました。"},
            {"家に戻りました。"}, {"私は昼寝をしています。"}, {"昼寝をしましょう。"}, {"水分は取れていますか。"},
            {"水分は取れていますね。"}, {"車いすに移るとき、手伝ってください。"}, {"ベッドから起き上がるとき、めまいがします。"}, {"静かにしていれば大丈夫です。"},
            {"仕事に遅れて来ました。"}, {"バスが遅いです。"}, {"起きるのが遅いです。"}, {"体を起こしたら、めまいがしました。"},
            {"事故を起こしたら、連絡してください。"}, {"問題が起きないようにしてください。"}, {"前から知っています。"}, {"1週間前から咳が出ます。"},
            {"前から歩いてきました。"}, {"右に曲がってください。"}, {"私に渡してください。"}, {"水だけ飲みました。"},
            {"水だけでいいです。"}, {"少しだけでもいいです。"}, {"ご家族はお元気ですか。"}, {"あなたのご家族は元気ですか。"},
            {"お金を預かってください。"}, {"自分でやってください。"}, {"見ていてください。"}, {"テレビを見ていて、眠くなりました。"},
            {"赤ちゃんを見ていてください。"}, {"歯を磨いてください。"}, {"休ませてください。"}, {"やらせてください。"},
            {"帰らせてください。"}, {"トイレに行かせてください。"}, {"ちょっと座らせてください。"}, {"ここに座らせてください。"},
            {"母に声をかけてから、体を動かしてください。"}, {"友達に声をかけました。"}, {"声がかれています。"}, {"写真を見ていました。"},
            {"私の娘の写真を見ていました。"}, {"ひ孫さんの写真です。"}, {"来週まで待ってください。"}, {"仕事はまだあります。"},
            {"時間はまだあります。"}, {"まだ大丈夫です。"}, {"まだ熱があります。"}, {"田中さんはまだです。"},
            {"電車はまだです。"}, {"彼は大丈夫だと言います。"}, {"疲れたのに、眠れません。"},
        }) eq(SourceWords.ja(p[0]), p[p.length - 1], "the day of the one in care " + p[0]);
        // orders between carers: not done yet, tell him before you touch him, from his left, have him hold it, at least some water (2027-01-01)
        for (String[] h : new String[][]{
            {"ne", "おやつはまだです。", "おやつはまだです=खाजा अझै खाएको छैन"}, {"ne", "お孫さんが遊びに来ました。", "お孫さん=नाति-नातिनी 遊びに来=घुम्न आउने"}, {"ne", "お盆を片付けました。", "お盆=ट्रे お盆を片付け=ट्रे उठाएँ"},
            {"ne", "お膳を片付けました。", "お膳を片付け=खानाको ट्रे उठाएँ"}, {"ne", "お風呂はまだですか。", ""}, {"ne", "この薬は、つぶさないでください。", "つぶさない=नपिँध्नु"},
            {"ne", "ひ孫さんが来ました。", "ひ孫=पनाति"}, {"ne", "インスリンはまだです。", "インスリンはまだです=इन्सुलिन अझै लगाएको छैन"}, {"ne", "オムツ交換はまだです。", "オムツ交換はまだです=डाइपर अझै फेरेको छैन"},
            {"ne", "コップを片付けてください。", "コップを片付け=गिलास उठाउनु"}, {"ne", "シャワーはまだです。", "シャワーはまだです=अझै नुहाएको छैन"}, {"ne", "シーツ交換はまだです。", "シーツ交換はまだです=तन्ना अझै फेरेको छैन"},
            {"ne", "トイレはまだです。", "トイレはまだです=अझै शौचालय गएको छैन"}, {"ne", "トイレ誘導はまだです。", "トイレ誘導はまだです=अझै शौचालय लगेको छैन"}, {"ne", "プレゼントをもらわないでください。", ""},
            {"ne", "一人で寂しそうなので、声をかけてあげてください。", "声をかけて=कुरा गरिदिनु 一人で寂しそう=एक्लो भएर दुःखी देखिने"}, {"ne", "一人で歩けるようになるまで、付き添ってください。", "歩けるようになるまで=हिँड्न नसकुन्जेल"}, {"ne", "事故を起こしたら、連絡してください。", ""},
            {"ne", "井戸を開けてください。", ""}, {"ne", "体を起こしたら、めまいがしました。", ""}, {"ne", "体重はまだです。", "体重はまだです=तौल अझै नापेको छैन"},
            {"ne", "傷口を押さえてもらってください。", "押さえてもらって=थिचिराख्न लगाउनु"}, {"ne", "先に座らせてください。", ""}, {"ne", "入浴はまだです。", "入浴はまだです=अझै नुहाएको छैन"},
            {"ne", "利用者さんができることは、自分でしてもらってください。", "利用者さん=सेवाग्राही してもらって=गर्न लगाउनु"}, {"ne", "利用者さんが他の人の分も食べました。", "利用者さん=सेवाग्राही 他の人の分=अरूको भाग"}, {"ne", "利用者さんはリハビリがまだです。", "利用者さん=सेवाग्राही リハビリがまだです=पुनर्स्थापना अभ्यास अझै गरेको छैन"},
            {"ne", "利用者さんをパジャマに着替えさせてください。", "利用者さん=सेवाग्राही 着替えさせて=लगाइदिनु"}, {"ne", "動くほうの足から脱がせてください。", "動くほうの足=चल्ने खुट्टा"}, {"ne", "反対側に回って、支えてください。", "反対側に回って=अर्को पट्टि गएर"},
            {"ne", "反対側に回ってください。", "反対側に回って=अर्को पट्टि जानु"}, {"ne", "受診はまだです。", "受診はまだです=अझै जँचाउन गएको छैन"}, {"ne", "右から左に渡してください。", ""},
            {"ne", "右側から渡してください。", "右側から=दायाँ पट्टिबाट 渡して=दिनु"}, {"ne", "右側に回って、手伝ってください。", "右側に回って=दायाँ पट्टि गएर"}, {"ne", "右側に回ってください。", "右側に回って=दायाँ पट्टि जानु"},
            {"ne", "右手で持ってもらってください。", "右手=दायाँ हात 持ってもらって=समात्न लगाउनु"}, {"ne", "名前を言ってもらってください。", "言ってもらって=भन्न लगाउनु"}, {"ne", "困っている人がいたら、声をかけてください。", "声をかけて=के भयो भनेर सोध्नु"},
            {"ne", "塗り薬はまだです。", "塗り薬はまだです=मलहम अझै लगाएको छैन"}, {"ne", "声をかけながら、ゆっくり食べさせてください。", "声をかけながら=कुरा गर्दै"}, {"ne", "夕食はまだです。", "夕食はまだです=बेलुकाको खाना अझै खाएको छैन"},
            {"ne", "左から降ろしてください。", "降ろして=ओराल्नु"}, {"ne", "左側から渡してください。", "左側から=बायाँ पट्टिबाट 渡して=दिनु"}, {"ne", "左側に回って、支えてください。", "左側に回って=बायाँ पट्टि गएर"},
            {"ne", "左側に回ってください。", "左側に回って=बायाँ पट्टि जानु"}, {"ne", "座り終わるまで、手を離さないでください。", "座り終わるまで=राम्ररी नबसुन्जेल 手を離さないでください=हात छोड्नु हुँदैन"}, {"ne", "息をゆっくり吐いてもらってください。", "息をゆっくり吐いてもらって=सास बाहिर फाल्न लगाउनु"},
            {"ne", "息を吸ってもらってください。", "息を吸=सास भित्र तान्ने 吸ってもらって=भित्र तान्न लगाउनु"}, {"ne", "戸田さんに渡してください。", ""}, {"ne", "手すりにつかまれば、立てます。", "つかまれば=समातेमा"},
            {"ne", "掃除はまだです。", "まだ=अझै भएको छैन"}, {"ne", "昼食はまだです。", "昼食はまだです=दिउँसोको खाना अझै खाएको छैन"}, {"ne", "朝食はまだです。", "朝食はまだです=बिहानको खाना अझै खाएको छैन"},
            {"ne", "果物だけでも食べてください。", "果物だけでも=फलफूल मात्र भए पनि"}, {"ne", "検温はまだです。", "検温=तापक्रम जाँच 検温はまだです=तापक्रम अझै नापेको छैन"}, {"ne", "歯磨きはまだです。", "歯磨きはまだです=दाँत अझै माझेको छैन"},
            {"ne", "気軽に話してもらっていいですよ。", ""}, {"ne", "水分補給はまだです。", "水分補給はまだです=अझै पानी पिलाएको छैन"}, {"ne", "注射はまだです。", "注射はまだです=सुई अझै लगाएको छैन"},
            {"ne", "洗濯はまだです。", "洗濯はまだです=लुगा अझै धोएको छैन"}, {"ne", "湿布はまだです。", "湿布=दुखाइ कम गर्ने प्याच 湿布はまだです=दुखाइ कम गर्ने प्याच अझै टाँसेको छैन"}, {"ne", "灰皿を片付けてください。", "灰皿=एस्ट्रे"},
            {"ne", "灰皿を片付けてください。", "灰皿=एस्ट्रे"}, {"ne", "点滴が落ちないように、しっかり留めてください。", "点滴が落ち=सलाइन थोपा-थोपा झर्ने"}, {"ne", "点滴はまだです。", "点滴はまだです=सलाइन अझै लगाएको छैन"},
            {"ne", "田中さんのご家族は来ましたか。", ""}, {"ne", "田中さんを着替えさせてください。", "着替えさせて=लुगा फेरिदिनु"}, {"ne", "目が覚めても、起きないでください。", "起きないでください=नउठ्नुहोस्"},
            {"ne", "目薬はまだです。", "目薬はまだです=आँखाको औषधि अझै हालेको छैन"}, {"ne", "看護師に声をかけてから、体を起こしてください。", ""}, {"ne", "着替えはまだです。", "着替えはまだです=लुगा अझै फेरेको छैन"},
            {"ne", "着替え終わるまで、外で待っていてください。", "着替え終わるまで=लुगा फेरिसकुन्जेल"}, {"ne", "私は家で穏やかに過ごしています。", ""}, {"ne", "私を着替えさせてください。", ""},
            {"ne", "私を着替えさせてください。", ""}, {"ne", "立てるようになるまで、車いすを使ってください。", "立てるようになるまで=उभिन नसकुन्जेल"}, {"ne", "腕を上げてもらってください。", "上げてもらって=उठाउन लगाउनु"},
            {"ne", "自分で着替えさせてください。", ""}, {"ne", "自分で食べてもらってください。", "食べてもらって=खान लगाउनु"}, {"ne", "自分で飲んでもらってください。", "飲んでもらって=पिउन लगाउनु"},
            {"ne", "薬はまだです。", "薬はまだです=औषधि अझै खाएको छैन"}, {"ne", "薬はまだですよね。", ""}, {"ne", "血圧はまだです。", "血圧はまだです=रक्तचाप अझै नापेको छैन"},
            {"ne", "血糖値はまだです。", "血糖値はまだです=रगतको चिनी अझै नापेको छैन"}, {"ne", "触る前に、声をかけてください。", "声をかけて=बोलेर जानकारी दिनु"}, {"ne", "記録はまだです。", "記録はまだです=रेकर्ड अझै लेखेको छैन"},
            {"ne", "静かに戸を閉めてください。", "戸=ढोका 静かに=आवाज नगरी बिस्तारै"}, {"ne", "食事はまだです。", "食事はまだです=खाना अझै खाएको छैन"}, {"ne", "食器を片付けてください。", "食器を片付け=भाँडा उठाउनु"},
            {"ne", "飲み終わるまで、見ていてください。", "飲み終わるまで=पिइसकुन्जेल"}, {"vi", "お粥だけでも食べさせてください。", "食べさせて=cho ăn お粥だけでも=ít nhất là cháo"}, {"vi", "お茶だけでも飲んでください。", "お茶だけでも=ít nhất là trà"},
            {"vi", "お金を預からないでください。", "預からない=đừng nhận giữ"}, {"vi", "お風呂はまだですか。", ""}, {"vi", "ご家族に声をかけてください。", "声をかけて=báo ご家族=người nhà"},
            {"vi", "ご飯が無理なら、おかずだけでも食べてください。", "おかず=món ăn kèm おかずだけでも=ít nhất là thức ăn kèm"}, {"vi", "ご飯だけでも食べてください。", "ご飯だけでも=ít nhất là cơm"}, {"vi", "そっと起こしてください。", "起こして=đánh thức"},
            {"vi", "ひ孫さんが来ました。", "ひ孫=chắt"}, {"vi", "まず私がやるので、見ていてください。", "見ていて=quan sát"}, {"vi", "シャツを脱がせてあげてください。", "シャツを脱がせて=cởi áo cho bác ấy"},
            {"vi", "ジュースだけでも飲んでください。", "ジュースだけでも=ít nhất là nước ép"}, {"vi", "ズボンをゆっくり脱がせてください。", "ズボンをゆっくり脱がせて=cởi quần cho bác ấy"}, {"vi", "ゼリーだけでも食べさせてください。", "食べさせて=cho ăn ゼリーだけでも=ít nhất là thạch"},
            {"vi", "パジャマを脱がせてください。", "パジャマを脱がせて=cởi đồ ngủ cho bác ấy"}, {"vi", "プレゼントをもらわないでください。", ""}, {"vi", "一人で寂しそうなので、声をかけてあげてください。", "声をかけて=đến nói chuyện với bác ấy 一人で寂しそう=buồn vì ở một mình"},
            {"vi", "上着を脱がせてください。", "上着を脱がせて=cởi áo khoác cho bác ấy"}, {"vi", "事故を起こしたら、連絡してください。", ""}, {"vi", "井戸を開けてください。", ""},
            {"vi", "体を動かしたら、痛がりました。", "体を動か=di chuyển người bác ấy"}, {"vi", "体を起こしたら、めまいがしました。", ""}, {"vi", "傷口を押さえてもらってください。", "押さえてもらって=bảo bác ấy giữ chặt"},
            {"vi", "先に座らせてください。", ""}, {"vi", "利用者さんができることは、自分でやってもらってください。", "やってもらって=để bác ấy tự làm 利用者さん=người được chăm sóc"}, {"vi", "利用者さんに声をかけてから、体を起こしてください。", "声をかけてから=lên tiếng báo trước rồi mới 体を起こして=đỡ ngồi dậy 利用者さん=người được chăm sóc"},
            {"vi", "利用者さんはリハビリがまだです。", "まだ=chưa tập 利用者さん=người được chăm sóc"}, {"vi", "利用者さんは落ち着いて過ごしています。", "落ち着いて過ごし=ở trong trạng thái ổn định, bình tĩnh 利用者さん=người được chăm sóc"}, {"vi", "前から声をかけてください。", "前から=từ phía trước mặt 声をかけて=nói chuyện với bác ấy"},
            {"vi", "動かないほうの腕から袖を通してください。", "袖=tay áo 動かないほうの腕から袖を通して=xỏ tay áo từ bên tay không cử động được trước"}, {"vi", "動くほうの足から脱がせてください。", "動くほうの足から脱がせて=cởi từ bên chân cử động được trước"}, {"vi", "反対側に回ってください。", "反対側に回って=đi vòng sang phía bên kia"},
            {"vi", "右から左に渡してください。", ""}, {"vi", "右から渡してください。", "右から=từ bên phải 渡して=đưa"}, {"vi", "右側に回ってください。", "右側に回って=đi vòng sang bên phải"},
            {"vi", "右手で持ってもらってください。", "持ってもらって=bảo bác ấy cầm"}, {"vi", "名前を言ってもらってください。", "言ってもらって=bảo bác ấy nói"}, {"vi", "困っている人がいたら、声をかけてください。", "声をかけて=đến hỏi thăm"},
            {"vi", "塗り薬はまだです。", "まだ=chưa bôi 塗り薬=thuốc bôi"}, {"vi", "壁側を向いて寝かせてください。", "壁側を向いて=quay mặt vào tường"}, {"vi", "声をかけながら、ゆっくり食べさせてください。", "食べさせて=cho ăn 声をかけながら=vừa nói chuyện vừa"},
            {"vi", "娘は静かに過ごしています。", "静かに過ごし=nghỉ ngơi yên tĩnh"}, {"vi", "家族から物をもらわないでください。", "もらわない=đừng nhận"}, {"vi", "寂しそうですね。", "寂しそう=có vẻ buồn"},
            {"vi", "左から渡してください。", "左から=từ bên trái 渡して=đưa"}, {"vi", "左側に回ってください。", "左側に回って=đi vòng sang bên trái"}, {"vi", "帽子を脱がせてください。", "帽子を脱がせて=cởi mũ cho bác ấy"},
            {"vi", "後ろに回ってください。", "後ろに回って=đi vòng ra phía sau"}, {"vi", "息をゆっくり吐いてもらってください。", "息をゆっくり吐いてもらって=bảo bác ấy thở ra"}, {"vi", "息を吸ってもらってください。", "息を吸ってもらって=bảo bác ấy hít vào"},
            {"vi", "戸田さんに渡してください。", ""}, {"vi", "服を脱がせてください。", "服を脱がせて=cởi quần áo cho bác ấy"}, {"vi", "果物だけでも食べてください。", "果物だけでも=ít nhất là trái cây"},
            {"vi", "歯を磨かせてください。", "歯を磨かせて=cho bác ấy đánh răng"}, {"vi", "気軽に話してもらっていいですよ。", ""}, {"vi", "水だけでも飲んでください。", "水だけでも=ít nhất là nước"},
            {"vi", "水分を取らせてください。", "水分を取らせて=cho bác ấy uống nước"}, {"vi", "清拭はまだです。", "清拭はまだ=chưa lau người"}, {"vi", "灰皿を片付けてください。", "灰皿=gạt tàn thuốc lá"},
            {"vi", "灰皿を片付けてください。", "灰皿=gạt tàn thuốc lá"}, {"vi", "点滴が落ちていますか。", "点滴が落ち=dịch truyền chảy"}, {"vi", "点滴が落ちない。", "点滴が落ちない=dịch truyền không chảy"},
            {"vi", "点滴が落ちないように、しっかり留めてください。", ""}, {"vi", "点滴が落ちないように、しっかり留めてください。", ""}, {"vi", "牛乳だけでも飲ませてください。", "牛乳だけでも=ít nhất là sữa"},
            {"vi", "田中さんのご家族は来ましたか。", ""}, {"vi", "田中さんを着替えさせてください。", ""}, {"vi", "申し送りはまだです。", "申し送りはまだ=chưa bàn giao ca"},
            {"vi", "目が覚めても、起きないでください。", "起きないで=đừng ngồi dậy"}, {"vi", "看護師に声をかけてから、体を起こしてください。", "体を起こして=ngồi dậy"}, {"vi", "看護師に声をかけてから、体を起こしてください。", "体を起こして=ngồi dậy"},
            {"vi", "着替えるのが遅いです。", "着替えるのが遅=thay quần áo chậm"}, {"vi", "私がいいと言うまで、起きないでください。", "起きないで=đừng ngồi dậy 私がいいと言うまで=cho đến khi tôi nói là được"}, {"vi", "私の手を握ってもらってください。", "握ってもらって=bảo bác ấy nắm"},
            {"vi", "私は家で穏やかに過ごしています。", ""}, {"vi", "私は穏やかに過ごしています。", ""}, {"vi", "私を着替えさせてください。", ""},
            {"vi", "私を着替えさせてください。", ""}, {"vi", "腕を上げてもらってください。", "上げてもらって=bảo bác ấy đưa lên"}, {"vi", "腰を落として、足を開いてください。", "腰を落として=hạ thấp hông, khuỵu gối"},
            {"vi", "自分で着替えさせてください。", ""}, {"vi", "薬だけでも飲ませてください。", "薬だけでも=ít nhất là thuốc"}, {"vi", "薬はまだです。", "まだ=chưa uống"},
            {"vi", "薬はまだですよね。", ""}, {"vi", "血圧はまだです。", "まだ=chưa đo"}, {"vi", "記録はまだです。", "記録はまだ=chưa ghi hồ sơ"},
            {"vi", "起こしたら、怒られました。", "起こしたら=khi đánh thức bác ấy"}, {"vi", "部屋に入る前に、利用者さんに声をかけてください。", "声をかけて=lên tiếng báo trước 利用者さん=người được chăm sóc"}, {"vi", "靴を脱がせてください。", "靴を脱がせて=cởi giày cho bác ấy"},
            {"vi", "靴下を脱がせてください。", "靴下を脱がせて=cởi tất cho bác ấy"}, {"vi", "食べないときは、飲み物だけでもあげてください。", "飲み物だけでも=ít nhất là đồ uống"}, {"vi", "食べられないなら、スープだけでも飲ませてください。", "スープだけでも=ít nhất là nước súp"},
            {"vi", "食べるのが遅いです。", "食べるのが遅=ăn chậm"}, {"vi", "食事の前に、手を洗わせてください。", "手を洗わせて=cho bác ấy rửa tay"}, {"vi", "食事はまだです。", "まだ=chưa ăn"},
            {"vi", "飲み終わるまで、見ていてください。", "見てい=trông chừng bác ấy"},
        }) eq(hints("ja", h[0], h[1]), h[2], "an order between carers " + h[0] + " " + h[1]);
        for (String[] p : new String[][]{{"100割る5は20です。", "100÷5は20です。"}, {"qrコードを見せてください。", "QRコードを見せてください。"}, {"明日、mriを撮ります。", "明日、MRIを撮ります。"}, {"ctの検査があります。", "CTの検査があります。"}, {"spo2を測ります。", "SpO2を測ります。"}, {"gpuが速いです。", "GPUが速いです。"}, {"ccの話です。", "ccの話です。"}, {"5割る2", "5÷2"}}) {
            eq(JaNumberPhrases.forNepali(p[0]), p[1], "small letters, division " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[1], "small letters, division, Vietnamese " + p[0]);
        }
        // out of the bath, dizzy from the hot water, offers, who got angry, take along, clap (2027-01-01)
        for (String[] p : new String[][]{
            {"お風呂から上がってください。", "浴室から出てください。", "お風呂から上がってください。"}, {"お風呂から上がったら、水を飲んでください。", "浴室から出たら、水を飲んでください。", "お風呂から上がったら、水を飲んでください。"},
            {"お風呂から出たら、体を拭いてください。", "浴室から出たら、体を拭いてください。", "お風呂から出たら、体を拭いてください。"}, {"お風呂から上がりました。", "浴室から出ました。", "お風呂から上がりました。"},
            {"お風呂から上がる前に、手すりを持ってください。", "浴室から出る前に、手すりを持ってください。", "お風呂から上がる前に、手すりを持ってください。"}, {"お風呂から出たいと言っています。", "浴室から出たいと言っています。", "お風呂から出たいと言っています。"},
            {"お風呂から出るのを手伝ってください。", "浴室から出るのを手伝ってください。", "お風呂から出るのを手伝ってください。"}, {"そろそろ上がりましょうか。", "そろそろ出ましょうか。"}, {"長湯をすると、のぼせますよ。", "長湯をすると、めまいがしますよ。"},
            {"のぼせやすいので、短めにしてください。", "お湯でめまいがしやすいので、短い時間にしてください。"}, {"のぼせていませんか。", "お湯でめまいがしていませんか。"}, {"サウナでのぼせました。", "サウナでめまいがしました。"},
            {"のぼせた時は、冷たい水を飲ませてください。", "お湯でめまいがした時は、冷たい水を飲ませてください。"}, {"お湯が熱いと、のぼせるかもしれません。", "お湯が熱いと、めまいがするかもしれません。"},
            {"来月の勤務希望は、十五日までに書いてください。", "来月の勤務希望は、十五日までに書いてください。", "来月の勤務希望を、十五日までに書き終えてください。"}, {"来月の予定表は、二十五日までに出してください。", "来月の予定表は、二十五日までに出してください。", "来月の予定表を、二十五日までに出してください。"},
            {"土曜日の日勤を代わってもらえませんか。", "私の代わりに土曜日の日勤をしてもらえませんか。"}, {"田中さんの早番を代わってもらえますか。", "田中さんの代わりに早番をしてもらえますか。"}, {"誰か、遅番を代わってくれませんか。", "誰か、私の代わりに遅番をしてくれませんか。"},
            {"田中さんが、夜勤を代わってくれました。", "田中さんが、私の代わりに夜勤をしてくれました。"}, {"日曜日の当番を代わっていただけますか。", "私の代わりに日曜日の当番をしていただけますか。"}, {"見守りを代わります。", "私が代わりに見守りをします。"},
            {"食事介助を代わりましょうか。", "私が代わりに食事介助をしましょうか。"}, {"記録を代わりましょうか。", "私が代わりに記録をしましょうか。"}, {"数十人の利用者さんがいます。", "何十人の利用者さんがいます。"}, {"参加者は数十名です。", "参加者は何十名です。"},
            {"ほかの利用者さんと口論になりました。", "利用者さんがほかの利用者さんと口論になりました。"}, {"同室の人とけんかをしました。", "利用者さんが同室の人とけんかをしました。"}, {"隣の席の人と言い合いになりました。", "利用者さんが隣の席の人と言い合いになりました。"},
            {"待ちきれずに、怒り出しました。", "利用者さんが待ちきれずに、怒り出しました。"}, {"食事を待てなくて、怒ってしまいました。", "利用者さんが食事を待てなくて、怒ってしまいました。"}, {"急に怒り出しました。", "利用者さんが急に怒り出しました。"},
            {"話を聞いてもらえず、すねています。", "誰も利用者さんの話を聞かなかったので、利用者さんがすねています。"}, {"職員をにらんでいました。", "利用者さんが職員をにらんでいました。"}, {"隣の人を、じっとにらんでいました。", "利用者さんが隣の人を、じっとにらんでいました。"},
            {"今日は、ずっと天井を見ています。", "利用者さんは今日は、ずっと天井を見ています。"}, {"玄関ばかり見ています。", "利用者さんは玄関ばかり見ています。"}, {"一日中、時計ばかり見ています。", "利用者さんは一日中、時計ばかり見ています。"}, {"声をかけると、笑ってくれます。", "声をかけると、利用者さんは笑ってくれます。"},
            {"音楽をかけると、落ち着いてくれます。", "音楽をかけると、利用者さんは落ち着いてくれます。"}, {"ゆっくり話すと、分かってくれます。", "ゆっくり話すと、利用者さんは分かってくれます。"}, {"手を握ると、眠ってくれます。", "手を握ると、利用者さんは眠ってくれます。"},
            {"細かく切れば、食べてくれます。", "細かく切れば、利用者さんは食べてくれます。"}, {"水で溶かすと、飲んでくれます。", "水で溶かすと、利用者さんは飲んでくれます。"}, {"お薬手帳を持たせてください。", "利用者さんにお薬手帳を持たせてください。", "お薬手帳を利用者さんに持たせてください。"},
            {"忘れずに、傘を持たせてください。", "忘れずに、利用者さんに傘を持たせてください。", "忘れずに、傘を利用者さんに持たせてください。"}, {"お弁当を持たせました。", "利用者さんにお弁当を持たせました。", "お弁当を利用者さんに持たせました。"},
            {"帰りに、荷物を持たせてください。", "帰りに、利用者さんに荷物を持たせてください。", "帰りに、荷物を利用者さんに持たせてください。"}, {"ナースコールを持たせてください。", "利用者さんにナースコールを持たせてください。", "ナースコールを利用者さんに持たせてください。"},
            {"手をたたいて笑っています。", "利用者さんは拍手をして笑っています。"}, {"手をたたいて喜んでいます。", "利用者さんは拍手をして喜んでいます。"}, {"手を叩きながら歌っていました。", "拍手をしながら歌っていました。"}, {"音楽に合わせて、手をたたきましょう。", "音楽に合わせて、拍手をしましょう。"},
            {"花は、本物を使わないでください。", "本物の花は使わないでください。", "花は、本物を使わないでください。"}, {"お金は、本物を使わないでください。", "本物のお金は使わないでください。", "お金は、本物を使わないでください。"},
            {"折り返しお電話してほしいそうです。", "こちらから電話をかけ直してほしいそうです。", "折り返しお電話してほしいそうです。"}, {"もう一度説明してほしいそうです。", "もう一度説明してほしいと言っています。", "もう一度説明してほしいそうです。"},
            {"ゆっくり話してほしいそうです。", "もう少しゆっくり話してほしいと言っています。", "ゆっくり話してほしいそうです。"}, {"荷物は預かれません。", "荷物はお預かりできません。", "荷物は預かれません。"}, {"現金は預かれません。", "現金はお預かりできません。", "現金は預かれません。"},
            {"鍵は預かれませんので、持って帰ってください。", "鍵はお預かりできませんので、持って帰ってください。", "鍵は預かれませんので、持って帰ってください。"}, {"冷房をつけましょうか。", "私が冷房をつけましょうか。"}, {"扇風機をつけましょうか。", "私が扇風機をつけましょうか。", "扇風機をつけましょうか。"},
            {"お皿を下げましょうか。", "私がお皿を片付けましょうか。"}, {"お膳を下げましょうか。", "私がお膳を片付けましょうか。"}, {"代わりに読みましょうか。", "私が代わりに読みましょうか。", "代わりに読みましょうか。"}, {"代わりに持ちましょうか。", "私が代わりに持ちましょうか。", "代わりに持ちましょうか。"},
            {"もう一枚、毛布をかけましょうか。", "私がもう一枚、毛布をかけましょうか。", "もう一枚、毛布をかけましょうか。"}, {"手荒れがひどいので、手袋をしています。", "手がひどく荒れているので、手袋をしています。", "手荒れがひどいので、手袋をしています。"},
            {"髪の毛を乾かしましょうか。", "髪の毛を乾かしましょうか。", "私が髪の毛を乾かしましょうか。"}, {"背中を洗いましょうか。", "背中を洗いましょうか。", "私が背中を洗いましょうか。"}, {"頭を洗いましょうか。", "頭を洗いましょうか。", "私が頭を洗いましょうか。"},
            {"カーテンを開けましょうか。", "カーテンを開けましょうか。", "私がカーテンを開けましょうか。"}, {"シーツを交換しましょうか。", "シーツを交換しましょうか。", "私がシーツを交換しましょうか。"}, {"枕カバーを替えましょうか。", "枕カバーを替えましょうか。", "私が枕カバーを替えましょうか。"},
            {"おむつを替えましょうか。", "おむつを替えましょうか。", "私がおむつを替えましょうか。"}, {"お皿を片付けましょうか。", "私がお皿を片付けましょうか。"}, {"ラジオの音を大きくしましょうか。", "ラジオの音を大きくしましょうか。", "私がラジオの音を大きくしてあげましょうか。"},
            {"テレビの音を上げましょうか。", "テレビの音を上げましょうか。", "私がテレビの音を大きくしてあげましょうか。"}, {"本を読みましょうか。", "本を読みましょうか。", "本を読んであげましょうか。"}, {"手紙を読みましょうか。", "手紙を読みましょうか。", "手紙を読んであげましょうか。"},
            {"メニューを読みましょうか。", "メニューを読みましょうか。", "メニューを読んであげましょうか。"}, {"明日、娘さんがいらっしゃいます。", "明日、娘さんがいらっしゃいます。", "明日、娘さんが来られます。"},
            {"三時ごろ、お客様がいらっしゃいます。", "三時ごろ、お客様がいらっしゃいます。", "三時ごろ、お客様が来られます。"}, {"来週、先生がいらっしゃいますので、準備してください。", "来週、先生がいらっしゃいますので、準備してください。", "来週、先生が来られますので、準備してください。"},
            {"暖房をつけましょうか。", "私が暖房をつけましょうか。"}, {"カーテンを閉めましょうか。", "カーテンを閉めましょうか。", "私がカーテンを閉めましょうか。"}, {"シーツを替えましょうか。", "シーツを替えましょうか。", "私がシーツを替えましょうか。"},
            {"新聞を読みましょうか。", "新聞を読みましょうか。", "新聞を読んであげましょうか。"}, {"代わりに書きましょうか。", "私が代わりに書きましょうか。", "代わりに書きましょうか。"}, {"食器を下げましょうか。", "私が食器を片付けましょうか。"},
            {"もう一枚、かけましょうか。", "私がもう一枚、かけましょうか。", "もう一枚、かけましょうか。"}, {"テレビの音を下げましょうか。", "テレビの音を下げましょうか。", "私がテレビの音を小さくしてあげましょうか。"}, {"足からかけてください。", "足からお湯をかけてください。"},
            {"折り返し電話してほしいそうです。", "こちらから電話をかけ直してほしいそうです。", "折り返し電話してほしいそうです。"}, {"もっとゆっくり話してほしいそうです。", "もっとゆっくり話してほしいと言っています。", "もっとゆっくり話してほしいそうです。"},
            {"財布は預かれません。", "財布はお預かりできません。", "財布は預かれません。"}, {"ろうそくは、本物を使わないでください。", "本物のろうそくは使わないでください。", "ろうそくは、本物を使わないでください。"},
            {"保険証を持たせてください。", "利用者さんに保険証を持たせてください。", "保険証を利用者さんに持たせてください。"}, {"着替えを持たせてください。", "利用者さんに着替えの服を持たせてください。", "着替えの服を利用者さんに持たせてください。"},
            {"水筒を持たせました。", "利用者さんに水筒を持たせました。", "水筒を利用者さんに持たせました。"}, {"杖を持たせてください。", "利用者さんに杖を持たせてください。", "杖を利用者さんに持たせてください。"}, {"手をたたいていました。", "拍手をしていました。"},
            {"手をたたいて、喜んでいました。", "利用者さんは拍手をして、喜んでいました。"}, {"歌に合わせて、手をたたきました。", "歌に合わせて、拍手をしました。"}, {"みんなで手をたたきましょう。", "みんなで拍手をしましょう。"}, {"怒ってしまいました。", "利用者さんが怒ってしまいました。"},
            {"順番を待てずに、怒ってしまいました。", "利用者さんが順番を待てずに、怒ってしまいました。"}, {"隣の人とけんかになりました。", "利用者さんが隣の人とけんかになりました。"}, {"ほかの利用者さんとけんかをしました。", "利用者さんがほかの利用者さんとけんかをしました。"},
            {"急に泣き出しました。", "利用者さんが急に泣き出しました。"}, {"ほかの人と口論になりました。", "利用者さんがほかの人と口論になりました。"}, {"すねてしまいました。", "利用者さんがすねてしまいました。"}, {"ほかの人をにらんでいました。", "利用者さんがほかの人をにらんでいました。"},
            {"話を変えると、忘れてくれます。", "話を変えると、利用者さんは忘れてくれます。"}, {"声をかけると、起きてくれます。", "声をかけると、利用者さんは起きてくれます。"}, {"歌うと、笑ってくれます。", "歌うと、利用者さんは笑ってくれます。"}, {"説明すると、分かってくれます。", "説明すると、利用者さんは分かってくれます。"},
            {"一緒に行くと、食べてくれます。", "一緒に行くと、利用者さんは食べてくれます。"}, {"待っていれば、落ち着いてくれます。", "待っていれば、利用者さんは落ち着いてくれます。"}, {"手をつなぐと、歩いてくれます。", "手をつなぐと、利用者さんは歩いてくれます。"},
            {"来月の希望休は、十日までに出してください。", "来月の希望休は、十日までに出してください。", "来月の希望休を、十日までに出してください。"}, {"月末までに、書いてください。", "月末までに、書いてください。", "月末までに、書き終えてください。"},
            {"のぼせるので、早めに上がりましょう。", "お湯でめまいがするので、早めに浴室から出ましょう。"}, {"のぼせたようです。", "お湯でめまいがしたようです。"}, {"お風呂から上がりましょう。", "浴室から出ましょう。", "お風呂から出ましょう。"}, {"そろそろ上がりますか。", "そろそろ出ますか。"},
            {"長く入ると、のぼせます。", "長くお風呂に入ると、お湯でめまいがします。"}, {"お風呂で、のぼせてしまいました。", "お風呂で、めまいがしてしまいました。"}, {"のぼせないように、気をつけてください。", "めまいがしないように、気をつけてください。"},
            {"手荒れがひどいです。", "手がひどく荒れています。", "手荒れがひどいです。"}, {"明日の早番を代わってくれませんか。", "私の代わりに明日の早番をしてくれませんか。"}, {"夜勤を代わってもらえますか。", "私の代わりに夜勤をしてもらえますか。"},
            {"日曜日の勤務を代わってほしいです。", "私の代わりに日曜日の勤務をしてほしいです。"}, {"受付を代わります。", "私が代わりに受付をします。"}, {"介助を代わりましょうか。", "私が代わりに介助をしましょうか。"}, {"午後、ご家族がいらっしゃいます。", "午後、ご家族がいらっしゃいます。", "午後、ご家族が来られます。"},
            {"数十人が来ました。", "何十人が来ました。"}, {"話を聞いてもらえなくて、怒ってしまいました。", "誰も利用者さんの話を聞かなかったので、利用者さんが怒ってしまいました。"}, {"言うことを聞いてもらえず、すねてしまいました。", "誰も利用者さんの言うことを聞かなかったので、利用者さんがすねてしまいました。"},
            {"田中さんが話を聞いてもらえず、すねています。", "誰も田中さんの話を聞かなかったので、田中さんがすねています。"}, {"誰にも話を聞いてもらえず、泣き出しました。", "誰も利用者さんの話を聞かなかったので、利用者さんが泣き出しました。"},
            {"のぼせないように、早めに上がってください。", "めまいがしないように、早めに浴室から出てください。"}, {"のぼせるので、そろそろ上がりましょうか。", "お湯でめまいがするので、そろそろ浴室から出ましょうか。"}, {"もう上がりましょうか。", "もう出ましょうか。"},
            {"お湯に長く入ると、のぼせますよ。", "お湯に長く入ると、めまいがしますよ。"}, {"サウナに長く入ると、のぼせます。", "サウナに長く入ると、めまいがします。"}, {"お風呂は、短めにしてください。", "お風呂は、短い時間にしてください。"}, {"シャワーは短めにしてください。", "シャワーは短い時間にしてください。"},
            {"見守りを代わりますね。", "私が代わりに見守りをしますね。"}, {"夜勤を代わりますよ。", "私が代わりに夜勤をしますよ。"}, {"夜勤を代わりましょうか。", "私が代わりに夜勤をしましょうか。"}, {"入浴介助を代わります。", "私が代わりに入浴介助をします。"},
            {"運転を代わりましょうか。", "私が代わりに運転をしましょうか。"}, {"髪を洗いましょうか。", "髪を洗いましょうか。", "私が髪を洗いましょうか。"}, {"足を洗いましょうか。", "足を洗いましょうか。", "私が足を洗いましょうか。"}, {"体を洗いましょうか。", "体を洗いましょうか。", "私が体を洗いましょうか。"},
            {"お尻を洗いましょうか。", "お尻を洗いましょうか。", "私がお尻を洗いましょうか。"}, {"音を小さくしましょうか。", "音を小さくしましょうか。", "私が音を小さくしてあげましょうか。"}, {"音量を上げましょうか。", "音量を上げましょうか。", "私が音を大きくしてあげましょうか。"},
            {"ボリュームを下げましょうか。", "ボリュームを下げましょうか。", "私が音を小さくしてあげましょうか。"}, {"補聴器の音を大きくしましょうか。", "補聴器の音を大きくしましょうか。", "私が補聴器の音を大きくしてあげましょうか。"},
            {"来月のシフトは、二十日までに出してください。", "来月のシフトは、二十日までに出してください。", "来月のシフトを、二十日までに出してください。"}, {"三時までに書いてください。", "三時までに書いてください。", "三時までに書き終えてください。"},
            {"記録は、五時までに書いてくださいね。", "記録は、五時までに書いてくださいね。", "記録は、五時までに書き終えてくださいね。"}, {"着替えを、忘れずに持たせてください。", "忘れずに、利用者さんに着替えの服を持たせてください。", "忘れずに、着替えの服を利用者さんに持たせてください。"},
            {"大きな声で話してほしいそうです。", "もう少し大きな声で話してほしいと言っています。", "大きな声で話してほしいそうです。"}, {"はっきり言ってほしいそうです。", "もう少しはっきり言ってほしいと言っています。", "はっきり言ってほしいそうです。"},
            {"もっと大きな声で言ってほしいそうです。", "もっと大きな声で言ってほしいと言っています。", "もっと大きな声で言ってほしいそうです。"}, {"田中さんが、ゆっくり話してほしいと言っています。", "田中さんが、もう少しゆっくり話してほしいと言っています。", "田中さんが、ゆっくり話してほしいと言っています。"},
            {"足からゆっくりかけてください。", "足からゆっくりお湯をかけてください。"}, {"足元からかけてくださいね。", "足元からお湯をかけてくださいね。"}, {"食事を待てなくて、怒っています。", "利用者さんが食事を待てなくて、怒っています。"},
            {"血圧が高いので、お風呂は短めにしてください。", "血圧が高いので、お風呂は短い時間にしてください。"}, {"薬を飲んだら、落ち着いてくれました。", "薬を飲んだら、利用者さんは落ち着いてくれました。"}, {"薬を飲むと、眠ってくれます。", "薬を飲むと、利用者さんは眠ってくれます。"},
            {"痛み止めを飲ませると、落ち着いてくれます。", "痛み止めを飲ませると、利用者さんは落ち着いてくれます。"}, {"血糖が低いときは、ジュースを持たせてください。", "血糖が低いときは、利用者さんにジュースを持たせてください。", "血糖が低いときは、ジュースを利用者さんに持たせてください。"},
            {"お薬を持たせてください。", "利用者さんにお薬を持たせてください。", "お薬を利用者さんに持たせてください。"}, {"お薬を持たせました。", "利用者さんにお薬を持たせました。", "お薬を利用者さんに持たせました。"}, {"のぼせるので、早めに上がってください。", "お湯でめまいがするので、早めに浴室から出てください。"},
            {"長湯は体に悪いので、そろそろ上がってくださいね。", "長湯は体に悪いので、そろそろ浴室から出てくださいね。"}, {"田中さんは言うことを聞いてもらえなくて、怒っています。", "誰も田中さんの言うことを聞かなかったので、田中さんが怒っています。"},
            {"血圧の薬を飲むと、落ち着いてくれます。", "血圧の薬を飲むと、利用者さんは落ち着いてくれます。"}, {"テレビの音量を下げましょうか。", "テレビの音量を下げましょうか。", "私がテレビの音を小さくしてあげましょうか。"},
            {"着替えを利用者さんに持たせてください。", "利用者さんに着替えの服を持たせてください。", "着替えの服を利用者さんに持たせてください。"}, {"ジュースを持たせてください。", "利用者さんにジュースを持たせてください。", "ジュースを利用者さんに持たせてください。"},
            {"ブドウ糖を持たせてください。", "利用者さんにブドウ糖を持たせてください。", "ブドウ糖を利用者さんに持たせてください。"}, {"血糖が低い時は、ブドウ糖を持たせてください。", "血糖が低い時は、利用者さんにブドウ糖を持たせてください。", "血糖が低い時は、ブドウ糖を利用者さんに持たせてください。"},
            {"眼鏡を必ず持たせてください。", "必ず、利用者さんに眼鏡を持たせてください。", "必ず、眼鏡を利用者さんに持たせてください。"}, {"佐藤さんの夜勤を代わってくれますか。", "佐藤さんの代わりに夜勤をしてくれますか。"}, {"お風呂は、もう上がってください。", "お風呂は、もう浴室から出てください。"},
            {"佐藤さんは話を聞いてもらえず、怒っています。", "誰も佐藤さんの話を聞かなかったので、佐藤さんが怒っています。"}, {"夜勤を代わってくれる人がいません。", "私の代わりに夜勤をしてくれる人がいません。"}, {"手をたたいて歌っていました。", "利用者さんは拍手をして歌っていました。"},
            {"田中さんが手をたたいて喜んでいます。", "田中さんが拍手をして喜んでいます。"}, {"みんなで手をたたいて笑っています。", "みんなで拍手をして笑っています。"}, {"忘れずに着替えを持たせてください。", "忘れずに利用者さんに着替えの服を持たせてください。", "忘れずに着替えの服を利用者さんに持たせてください。"},
            {"水筒を、必ず持たせてください。", "必ず、利用者さんに水筒を持たせてください。", "必ず、水筒を利用者さんに持たせてください。"}, {"お薬手帳を忘れずに持たせてください。", "忘れずに、利用者さんにお薬手帳を持たせてください。", "忘れずに、お薬手帳を利用者さんに持たせてください。"},
            {"杖をちゃんと持たせてください。", "ちゃんと、利用者さんに杖を持たせてください。", "ちゃんと、杖を利用者さんに持たせてください。"}, {"連絡帳を、念のため持たせました。", "念のため、利用者さんに連絡帳を持たせました。", "念のため、連絡帳を利用者さんに持たせました。"},
            {"保険証を忘れずに利用者さんに持たせてください。", "忘れずに、利用者さんに保険証を持たせてください。", "忘れずに、保険証を利用者さんに持たせてください。"}, {"帰りに、お薬を忘れずに持たせてください。", "帰りに忘れずに、利用者さんにお薬を持たせてください。", "帰りに忘れずに、お薬を利用者さんに持たせてください。"},
            {"二階に上がりましょう。"}, {"ベッドに上がりましょう。"}, {"湯船から出ましょう。"}, {"来週の資料は、金曜日までに作ってください。"}, {"再来月の休みは、五日までに教えてください。", "2か月後の休みは、五日までに教えてください。"}, {"明日の夜勤を代わってほしいのですが。", "私の代わりに明日の夜勤をしてください。"},
            {"何十人も並んでいます。"}, {"十人くらい来ました。", "十人くらい来ました。", "10人くらい来ました。"}, {"夫とけんかをしました。"}, {"友達とけんかをしました。"}, {"つい、怒ってしまいました。"}, {"ご飯の時間に、ふてくされていました。"}, {"テレビを見ています。"}, {"窓の外を見ています。"},
            {"ボールばかり見ています。"}, {"頼むと、手伝ってくれます。"}, {"呼ぶと、すぐ来てくれます。"}, {"娘さんが来ると、笑ってくれます。"}, {"田中さんは、歌うと、笑ってくれます。"}, {"ご家族に、着替えを持たせてください。"}, {"職員に鍵を持たせてください。"}, {"職員の手をたたきました。", "利用者さんが職員の手をたたきました。"},
            {"手をたたかれました。"}, {"手をたたいてしまいました。"}, {"折り返し連絡してほしいそうです。"}, {"手伝ってほしいそうです。"}, {"業者さんは、十時に来ます。"}, {"業者に見積もりを頼みました。"}, {"修理の業者が来ました。"}, {"エアコンの業者さんに電話してください。"}, {"毛布をかけましょうか。"}, {"冬は、手が荒れます。"},
            {"手が荒れやすいです。"}, {"肌が荒れているところに、薬を塗ってください。"}, {"海が荒れています。"}, {"髪を乾かしてあげてください。"}, {"ドライヤーで、髪をしっかり乾かしてください。"}, {"背中を洗ってください。"}, {"頭を洗ってください。"}, {"カーテンを閉めてください。"}, {"カーテンは閉めないでください。"},
            {"カーテンを開けてください。"}, {"今、ご家族がいらっしゃいます。"}, {"受付に、ご家族がいらっしゃいます。"}, {"話を聞いてもらえませんでした。"}, {"血圧は、上がりますか。"}, {"熱は、もう上がりますか。"}, {"腕は、もう上がりますか。"}, {"雨はもう上がりますか。"}, {"仕事は、もう上がりますか。"},
            {"髪は、短めにしてください。"}, {"お風呂の前に、髪を短めにしてください。"}, {"私が夜勤を代わります。"}, {"田中さんが夜勤を代わります。"}, {"今日の夜勤を代わります。"}, {"手を洗いましょうか。", "手を洗いましょうか。", "手を洗いましょう。"}, {"自分で体を洗いましょうか。"}, {"一緒に足を洗いましょうか。"},
            {"テレビの音を小さくしてください。"}, {"来月の三日までに出してください。"}, {"金曜日までに書いておいてください。"}, {"着替えを手伝ってください。"}, {"ゆっくり話してほしいです。"}, {"清掃業者が来ています。"}, {"専門業者に依頼しました。"}, {"業者さんがいらっしゃいました。"}, {"業者が入れ替わりました。"},
            {"足から毛布をかけてください。"}, {"お湯を足からかけてください。"}, {"お皿を洗いましょうか。", "お皿を洗いましょうか。", "私がお皿を洗いましょうか。"}, {"髪の毛を乾かしてもいいですか。"}, {"頭を洗ってもいいですか。"}, {"背中を流しましょうか。", "背中を流しましょうか。", "私が背中を流しましょうか。"},
            {"血糖を測る前に、手を洗いましょうか。", "血糖を測る前に、手を洗いましょうか。", "血糖を測る前に、手を洗いましょう。"}, {"めまいがするので、早めに上がってください。"}, {"お風呂掃除が終わったら、二階に上がってください。"}, {"話を聞いてもらえて、よかったです。"}, {"業者に薬の箱を運んでもらいました。"},
            {"薬の業者さんが来ました。"}, {"血圧を下げましょうか。"}, {"体温を上げましょうか。"}, {"自営業者は大変です。"}, {"作業者はヘルメットをかぶってください。"}, {"事業者に連絡しました。"}, {"工事業者が来ています。"}, {"ハサミを持たせないでください。"}, {"鍵を持たせないでください。"},
            {"田中さんが、夜勤を代わってほしいそうです。"}, {"田中さんが夜勤を代わってほしいと言っています。"}, {"お風呂の準備ができたので、もう上がってください。"}, {"長湯はしないでください。"}, {"長湯が好きです。", "長湯が好きです。", "私は長湯が好きです。"}, {"長湯をしてしまいました。"},
            {"長湯しないように、声をかけてください。"}, {"業者さんに、鍵を渡してください。"}, {"業者が忘れ物をしました。"}, {"エレベーターの業者に修理を頼みました。"}, {"車椅子の業者さんが来ました。"}, {"今日、業者さんが来ます。"},
        }) {
            eq(JaNumberPhrases.forNepali(p[0]), p[Math.min(1, p.length - 1)], "weak spots " + p[0]);
            eq(JaNumberPhrases.forVietnamese(p[0]), p[p.length - 1], "weak spots, Vietnamese " + p[0]);
        }
        for (String[] h : new String[][]{
            {"ne", "かかとが荒れています。", "かかとが荒れてい=कुर्कुच्चा फुटेको"}, {"ne", "冬は、手が荒れます。", "手が荒れ=हातको छाला खस्रो हुनु"}, {"ne", "利用者さんがすねてしまいました。", "利用者さん=सेवाग्राही すね=ठुस्किनु"},
            {"ne", "利用者さんが職員をにらんでいました。", "利用者さん=सेवाग्राही にらん=घुरेर हेर्नु"}, {"ne", "唇が荒れています。", "唇が荒れてい=ओठ फुटेको"}, {"ne", "手がひどく荒れています。", "手がひどく荒れてい=हातको छाला खस्रो भएको"},
            {"ne", "業者を呼びました。", "業者=सेवा कम्पनी"}, {"ne", "肌が荒れています。", "肌が荒れてい=छाला खस्रो भएको"}, {"ne", "長湯が好きです。", "長湯=लामो समय नुहाउनु"},
            {"vi", "かかとが荒れています。", "かかと=gót chân かかとが荒れて=gót chân bị nứt nẻ"}, {"vi", "カーテンを閉めてください。", "カーテンを閉め=đóng rèm"}, {"vi", "カーテンを開けてください。", "カーテンを開け=mở rèm"},
            {"vi", "利用者さんがすねてしまいました。", "すねて=hờn dỗi 利用者さん=người được chăm sóc"}, {"vi", "唇が荒れています。", "唇が荒れて=môi bị nứt nẻ"}, {"vi", "手が荒れているので、クリームを塗っています。", "手が荒れて=da tay bị khô ráp"},
            {"vi", "手荒れがひどいです。", "手荒れ=da tay khô ráp"}, {"vi", "業者を呼びました。", "業者=người của công ty dịch vụ"}, {"vi", "私が髪を洗いましょうか。", "髪を洗=gội đầu"},
            {"vi", "肌が荒れています。", "肌が荒れて=da bị khô ráp"}, {"vi", "背中を洗いますね。", "背中を洗=rửa lưng"}, {"vi", "頭を洗いますね。", "頭を洗=gội đầu"}, {"vi", "髪を乾かしますね。", "髪を乾か=sấy tóc"},
        }) eq(hints("ja", h[0], h[1]), h[2], "weak spots, hints " + h[1]);
        // Vietnamese speech: a capital letter, and a mark only where the words tell which (2027-01-01)
        for (String[] c : new String[][]{
            {"bác ăn cơm chưa", "Bác ăn cơm chưa?"}, {"bác có đau không", "Bác có đau không?"}, {"bác đau ở đâu", "Bác bị đau ở chỗ nào?"},
            {"mấy giờ bác uống thuốc", "Mấy giờ bác uống thuốc?"}, {"bác uống thuốc lúc mấy giờ ạ", "Bác uống thuốc lúc mấy giờ ạ?"}, {"ai trực đêm nay", "Ai trực đêm nay?"},
            {"bác muốn uống gì", "Bác muốn uống gì?"}, {"bác ngủ được bao lâu rồi", "Bác ngủ được bao lâu rồi?"}, {"hôm nay bà ăn được bao nhiêu", "Hôm nay bà ăn được bao nhiêu?"},
            {"bác uống trà hay cà phê", "Bác uống trà hay cà phê?"}, {"nước nóng hay lạnh", "Nước nóng hay lạnh?"}, {"bác tắm hôm nay hay ngày mai", "Bác tắm hôm nay hay ngày mai?"},
            {"đi xe lăn hay đi bộ", "Đi xe lăn hay đi bộ?"}, {"uống thuốc trước hay sau khi ăn", "Uống thuốc trước hay sau khi ăn?"}, {"sao bác không ăn", "sao bác không ăn"},
            {"bác mệt à", "Bác mệt à?"}, {"bác ơi có đau không", "Bác ơi có đau không?"}, {"em thay tã cho bà rồi", "Em đã thay tã cho bà rồi."},
            {"bà ngã trong nhà vệ sinh", "Bà ngã trong nhà vệ sinh."}, {"huyết áp 150 trên 90", "Huyết áp là 150/90 mmHg."}, {"bác sốt 38 độ", "Bác sốt 38 độ."},
            {"em không biết ai làm", "em không biết ai làm"}, {"xem bác có sốt không", "Hãy xem bác có sốt không."}, {"không ai thấy bà ngã", "không ai thấy bà ngã"},
            {"ai cũng mệt", "ai cũng mệt"}, {"bác không ăn gì cả", "bác không ăn gì cả"}, {"bác hay uống trà", "bác hay uống trà"},
            {"trà nóng hay trà lạnh cũng được", "trà nóng hay trà lạnh cũng được"}, {"khi nào hạ sốt thì cho bác ăn", "khi nào hạ sốt thì cho bác ăn"}, {"em không", "em không"},
            {"dạ chưa", "dạ chưa"}, {"con trai ông sống ở osaka ạ", "Con trai ông sống ở osaka ạ."}, {"bà lạnh đắp thêm chăn", "Bà lạnh. Đắp thêm chăn."},
            {"bác chưa ăn cơm", "Bác chưa ăn cơm."}, {"Bác ăn cơm chưa", "Bác ăn cơm chưa"}, {"bác ăn cơm chưa?", "bác đã ăn cơm chưa?"},
            {"bác ăn, uống được rồi", "bác ăn, uống được rồi"},
        }) eq(JaViTranslator.read(c[0], "vi"), c[1], "mark at the end " + c[0]);
        for (String k : new String[]{"jane.jaPhrases", "jane.viWords", "jane.fixedTerms", "jane.neRequests", "jane.sourceWords", "jane.hintSkip", "jane.neSpelling", "jane.nePunct", "jane.viDialect", "jane.personNames", "jane.neCalls", "jane.neQuotes"}) System.setProperty(k, "false");
        eq(JaNumberPhrases.apply("再来週"), "再来週", "Japanese off");
        eq(ViNormalizer.forViJa("vào thứ ba"), "vào thứ ba", "Vietnamese off");
        eq(JaViTranslator.read("bác ăn cơm chưa", "vi"), "bác ăn cơm chưa", "mark at the end off");
        eq(NeRequests.rewrite("झ्याल खोलिदिनु पर्‍यो।"), "झ्याल खोलिदिनु पर्‍यो।", "Nepali requests off");
        eq(PlamoTranslator.written("तपाई कहाँ"), "तपाई कहाँ", "Nepali spelling and marks off");
        eq(hints("ja", "ne", "明後日"), "", "hints off");
        eq(hints("ne", "ja", "आज आशा दिदीको ड्युटी हो।"), "", "names off");
        eq(NeCalls.split("दिदी म घर जान्छु।")[1], "दिदी म घर जान्छु।", "calls off");
        eq(NeQuotes.mark("तानाका सान म घर जान्छु भन्नुहुन्छ।"), "तानाका सान म घर जान्छु भन्नुहुन्छ।", "quotation marks off");
        eq(ViDialect.standard("Bà bị té rồi."), "Bà bị té rồi.", "Vietnamese dialect off");
        System.out.println(failures == 0 ? "ALL OK" : failures + " FAILED");
        if (failures > 0) System.exit(1);
    }
}
