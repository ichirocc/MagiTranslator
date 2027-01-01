package nie.translator.rtranslator.tools;

/** magi.422: which queued voice sentences are dropped (setting voiceQueueDropStale) */
public class StaleQueueDropTest {
    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        check(StaleQueueDrop.drop(true, false, 45_001, 3, true), "voice, 45 s waited, 3 behind: dropped");
        check(!StaleQueueDrop.drop(true, false, 45_001, 3, false), "setting off: never");
        check(!StaleQueueDrop.drop(false, false, 600_000, 10, true), "the text screen: never");
        check(!StaleQueueDrop.drop(true, true, 600_000, 10, true), "a jaFix draft / correction: never");
        check(!StaleQueueDrop.drop(true, false, 45_000, 3, true), "exactly 45 s: kept");
        check(StaleQueueDrop.drop(true, false, 20_001, 5, true), "20 s waited, 5 behind: dropped");
        check(!StaleQueueDrop.drop(true, false, 20_001, 4, true), "20 s waited, 4 behind: kept");
        check(!StaleQueueDrop.drop(true, false, 3_000, 8, true), "the first of 9 sentences of one recording: kept");
        check(!StaleQueueDrop.drop(true, false, 90_000, 2, true), "2 behind: kept");
        for (String s : new String[]{"血圧は120です。", "薬を二錠飲みました。", "まだ飲まないでください。", "食べていません。", "औषधि खानुभयो।", "पानी नदिनुहोस्।", "दुई पटक", "छ वटा दिनुहोस्।", "Bà chưa ăn cơm.", "Uống hai viên.", "Đừng đứng dậy.", "Uống thuốc rồi.",
                "利用者さんが転びました。", "胸が苦しいです。", "廊下で倒れています。", "助けて！", "頭から血が出ています。", "おじいさんが行方不明です。", "उहाँले उल्टी गर्नुभयो।", "हजुरबुबा हराउनुभयो।", "Ông bị lạc rồi.", "Bà đang hôn mê.", "बाथरुममा लड्नुभयो।", "छाती दुख्यो।", "रगत आयो।", "Bà bị ngã.", "Ông khó thở.",
                "漂白剤を飲んでしまいました。", "ボタン電池を飲み込みました。", "危篤です。", "今夜が峠だそうです。", "顔が紫色です。", "ぐったりしています。", "उहाँले ब्लिच पिउनुभयो।", "ब्याट्री निल्नुभयो।", "खाना सर्कियो।", "ओठ निलो छ।", "Bà nuốt răng giả rồi.", "Môi bà tím rồi.", "Ông nguy kịch rồi.", "Bà xỉu rồi.", "Ông uống cồn rồi.",
                "瞳孔が開いています。", "唇が紫です。", "ハイターを口に入れました。", "先生を呼んで。", "徘徊しています。", "हजुरआमालाई सर्क्यो।", "उहाँले मट्टितेल पिउनुभयो।", "उहाँले खाना खाएन।", "अक्सिजन सकियो।", "हिँड्न सक्दैन।", "नखाने भन्नुभयो।"})
            check(StaleQueueDrop.keep(s), "always translated: " + s);
        for (String s : new String[]{"待って。", "待って", "まって。", "ちょっと待ってください。", "止まって。", "とめて。", "止めて。", "危ない。", "逃げて。", "にげて！", "離して。", "手を離して。", "離さないで。", "飲ませないで。", "起こさないで。", "動かさないで。", "触らないで。", "立たないで。", "押さないで。", "一人にしないで。", "救急車を呼んで。", "看護師を呼んで。", "来て。", "早く来て。", "すぐ来てください。", "そのまま。", "押さえて。", "おさえて。", "どいて。", "気をつけて。", "つかまって。", "ストップ。", "座って。", "पर्ख।", "पर्खनुहोस्।", "रोक।", "रोक्नुहोस्।", "भाग्नुहोस्।", "नछोड्नुहोस्।", "छोड्नुहोस्।", "छिटो आउनुहोस्।", "एम्बुलेन्स बोलाउनुहोस्।", "नर्सलाई बोलाउनुहोस्।", "होसियार।", "Dừng lại.", "Chờ đã.", "Đợi đã.", "Khoan đã.", "Chạy đi.", "Đến ngay.", "Gọi xe cấp cứu.", "Gọi y tá.", "Cẩn thận.", "Buông ra.", "Giữ chặt.", "Lẹ lên.", "Kêu y tá đi.", "Từ từ thôi.", "Nằm yên.", "Tắt bếp đi.", "ゆっくり。", "じっとして。", "火を消して。"})
            check(StaleQueueDrop.keep(s), "a call to act now: " + s);
        for (String t : new String[]{"鼻の管を自分で抜きました。", "バルーンを引っ張っています。", "また抜いてしまいました。", "職員を叩きました。", "腕を噛まれました。", "大声で暴れています。", "目を離したら、いなくなっていました。"})
            check("emergency".equals(StaleQueueDrop.kept(t)), "kept: " + t);
        check(StaleQueueDrop.kept("待って。") == null, "what the TPU and the talk screen ask is as it was");
        for (String s : new String[]{"今日はいい天気ですね。", "おはようございます。", "आज मौसम राम्रो छ।", "भित्र आउनुहोस्।", "म नेपाली हुँ।", "यो विषय राम्रो छ।", "आज राम्रो दिन हो।", "のどかな町ですね。", "Hôm nay trời đẹp quá.", "Con chào bà ạ.", null})
            check(!StaleQueueDrop.keep(s), "may be dropped: " + s);
        for (String[] k : new String[][]{{"medicine", "薬を二錠飲まないでください。"}, {"emergency", "息が苦しいです。"}, {"not", "पानी नदिनुहोस्।"}, {"not", "Đừng đứng dậy."}, {"number", "Uống hai ly."}, {"number", "दुई पटक"}, {"number", "明日は5月です。"}})
            check(k[0].equals(StaleQueueDrop.kept(k[1])), k[0] + ": " + k[1]);
        for (String s : new String[]{"今日の夕食は全部は食べませんでした。", "水分は三百ミリ飲みました。", "右足は動かさないようにしてください、さっき手術をしたばかりなので。", "このお茶にはとろみがついていないので、出すのをやめてください。", "二〇三号室の方がまだ戻っていないようです、見てきてもらえますか。", "右ではなく左の手すりを使ってもらってくださいね、お願いします。", "飲ませなければなりません。", "アレルギーかもしれません。", "危ないです。", "まだです、行っていません。", "पानी नदिनुहोस्।", "Đừng đứng dậy."})
            check(StaleQueueDrop.keepLate(s, 200_000, 20), "kept in a talk that ran away: " + s);
        for (String s : new String[]{"雨が降るかもしれません。", "間違いなく鍵をかけたと思います。", "一番いい方法を考えましょう。", "これは便利じゃないですか。", "明日までに決めなきゃいけないんです。"})
            check(!StaleQueueDrop.keepLate(s, 46_000, 3), "denies nothing, no amount: " + s);
        for (String s : new String[]{"この会社では去年から三百人の社員が新しい仕組みを使い始めています。", "昔の映画は今のように色がついていないので、想像しながら見るのが楽しいんです。"})
            check(StaleQueueDrop.keepLate(s, 90_000, 20) && StaleQueueDrop.keepLate(s, 200_000, 7) && !StaleQueueDrop.keepLate(s, 90_001, 8), "left out only in a talk that ran away: " + s);
        String mark = StaleQueueDrop.mark("訳を省きました");
        check(StaleQueueDrop.isMark(mark) && mark.endsWith("訳を省きました"), "the mark is known again");
        check(!StaleQueueDrop.isMark("今日はいい天気ですね。") && !StaleQueueDrop.isMark("") && !StaleQueueDrop.isMark(null), "a translation is no mark");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
