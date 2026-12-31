package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** 移乗 misheard as 異常 / 以上 / 上を, fixed only where the context says transfer. Plain Java. */
public class JaCareAsrFixTest {
    static int failures = 0;

    static void eq(String want, String got) {
        if (want.equals(got)) System.out.println("ok   " + got);
        else { failures++; System.out.println("FAIL want " + want + "\n     got  " + got); }
    }

    public static void main(String[] args) {
        newYorkIsBathing();
        firedLineNumbers();
        decimalsHeardAsTen();
        // magi.344: the context rules (setting jaTransferContext)
        eq("17", String.valueOf(JaCareAsrFix.contextRuleCount()));
        brokenSoundsOfCareWords();
        sameSoundByWhatWasSaidBefore();
        toldByWhatWasSaidBefore();
        eq("じゃあ移乗しましょう。", JaCareAsrFix.fixWithContext("じゃあ以上しましょう。", "車椅子のブレーキをかけてください。"));
        eq("二人で移乗をお願いします。", JaCareAsrFix.fixWithContext("二人で異常をお願いします。", "ベッドを下げます。"));
        eq("車椅子に乗ったら移乗します。", JaCareAsrFix.fixWithContext("車椅子に乗ったら以上します。", null));
        eq("じゃあ以上しましょう。", JaCareAsrFix.fixWithContext("じゃあ以上しましょう。", "お茶を飲みましょう。"));
        eq("これ以上しないでください。", JaCareAsrFix.fixWithContext("これ以上しないでください。", "ベッドで休みます。"));
        eq("3回以上してください。", JaCareAsrFix.fixWithContext("3回以上してください。", "ベッドで体操します。"));
        eq("1時間以上してから戻ります。", JaCareAsrFix.fixWithContext("1時間以上してから戻ります。", "ベッドで休みます。"));
        eq("二週間以上してください。", JaCareAsrFix.fixWithContext("二週間以上してください。", "車椅子で散歩。"));
        eq("10キロ以上します。", JaCareAsrFix.fixWithContext("10キロ以上します。", "車椅子の重さ。"));
        eq("以上です。", JaCareAsrFix.fixWithContext("以上です。", "車椅子を片付けました。"));
        eq("血圧に異常はありません。", JaCareAsrFix.fixWithContext("血圧に異常はありません。", "ベッドで測りました。"));
        diaperChangeAndPressureSore();
        helpAndMouthAlone();
        lyingPositions();
        dictionaryWords();
        quietPlaceWords();
        liftWords();
        brokenWords();
        wordsOfTheRecords();
        // device log magi.29
        eq("フルタさんをベッドに移乗して", JaCareAsrFix.fix("フルタさんをベッドに異常して"));
        // magi.638: a letter the model's vocabulary lacks is written " ?? "
        eq("南箕輪村。", JaCareAsrFix.fix("南 ?? 村。"));
        eq("南箕輪村田畑。", JaCareAsrFix.fix("南 ?? 村田端。"));
        eq("南箕輪村に住んでいます。", JaCareAsrFix.fix("南 ?? 輪村に住んでいます。"));
        eq("箕輪町です。", JaCareAsrFix.fix(" ?? 輪町です。"));
        eq("南の村です。", JaCareAsrFix.fix("南の村です。"));
        eq("三輪町です。", JaCareAsrFix.fix("三輪町です。"));
        eq("車椅子からベッドに移乗をしてください", JaCareAsrFix.fix("車椅子からベッドに上をしてください"));
        eq("ベッドから車椅子へ移乗します。", JaCareAsrFix.fix("ベッドから車椅子へ以上します。"));
        eq("トイレへの移乗介助をお願いします。", JaCareAsrFix.fix("トイレへの異常介助をお願いします。"));
        eq("移乗の介助が必要です。", JaCareAsrFix.fix("以上の介助が必要です。"));
        // magi.333: misfires of the bug audit (#45-52): ordinary sentences left as they are
        for (String t : new String[]{"田中さんの異常をすぐに報告して", "トイレに異常時は呼んでください", "以上の方法で行います", "これ以上の支援は難しい",
                "ネパールごはんを食べた", "ベトナムごはんが好き", "薬を食物に混ぜて飲ませて", "季節性があります", "基本は一度確認します",
                "今日はくじに当たりました", "3号出口で待って", "見守り以上の介助が必要です。", "一部介助以上の動作は難しい"})
            eq(t, JaCareAsrFix.fix(t));
        eq("田中さんの移乗をしてください", JaCareAsrFix.fix("田中さんの異常をしてください"));
        eq("ベッドに移乗します", JaCareAsrFix.fix("ベッドに異常します"));
        eq("移乗動作を確認します。", JaCareAsrFix.fix("移譲動作を確認します。"));
        eq("古田さんをストレッチャーからベッドに二人で移乗します。", JaCareAsrFix.fix("古田さんをストレッチャーからベッドに二人で移動します。"));   //magi.319
        eq("眠いですね。古田さんを二人で介助して、ベッドに移乗します。", JaCareAsrFix.fix("眠いですね。古田さんを二人で介助して、ベッドに移動します。"));   //magi.335
        eq("ベッドに移動します。", JaCareAsrFix.fix("ベッドに移動します。"));   //magi.335 介助 が無ければそのまま
        eq("介助して、食堂に移動します。", JaCareAsrFix.fix("介助して、食堂に移動します。"));   //magi.335 席でなければそのまま
        eq("介助しながら車椅子に移乗します。", JaCareAsrFix.fix("介助しながら車椅子に移動します。"));   //magi.335 類似
        eq("全介助でベッドへ移乗させます。", JaCareAsrFix.fix("全介助でベッドへ移動させます。"));
        eq("支えて車椅子に移乗しました。", JaCareAsrFix.fix("支えて車いすに移動しました。"));
        eq("介助して、ベッドに移乗をお願いします。", JaCareAsrFix.fix("介助して、ベッドに移動をお願いします。"));
        eq("介助してトイレに移動して、排泄します。", JaCareAsrFix.fix("介助してトイレに移動して、排泄します。"));   //トイレ=部屋なのでそのまま
        eq("支えて歩いて、トイレに移動します。", JaCareAsrFix.fix("支えて歩いて、トイレに移動します。"));
        eq("介助で、部屋に移動します。", JaCareAsrFix.fix("介助で、部屋に移動します。"));
        eq("ベッドから車椅子へ移乗します。", JaCareAsrFix.fix("ベッドから車椅子へ移動します。"));
        eq("食堂からホールへ移動します。", JaCareAsrFix.fix("食堂からホールへ移動します。"));
        eq("ベッドに移動します。", JaCareAsrFix.fix("ベッドに移動します。"));
        // device magi.35: 車椅子 written クルマイス (written as 車椅子 since magi.138)
        eq("鈴木さんをベッドから車椅子に移乗してください。", JaCareAsrFix.fix("鈴木さんをベッドからクルマイスに異常してください。"));
        eq("ベッドから車椅子に移乗します。", JaCareAsrFix.fix("ベットから車椅子に以上します。"));
        // device magi.50 (screenshot 2026-12-03)
        eq("フルタさんの移乗をしてください", JaCareAsrFix.fix("フルタさんの異常をしてください"));
        eq("ウルタさんの移乗をお願いします", JaCareAsrFix.fix("ウルタさんの以上をお願いします"));
        eq("移乗をしてください。", JaCareAsrFix.fix("異常をしてください。"));
        eq("フルタさんの目薬をしてください。", JaCareAsrFix.fix("フルタさんの目にすりをしてください。"));
        // the same kind: care words heard as everyday words
        eq("食事介助をお願いします。", JaCareAsrFix.fix("食事解除をお願いします。"));
        eq("入浴の介助をします。", JaCareAsrFix.fix("入浴の解除をします。"));
        eq("これから古田さんをストレッチャーから二人介助で。", JaCareAsrFix.fix("これから古田さんをストレッチャーから二人解除で。"));   //magi.316
        eq("全介助が必要です。", JaCareAsrFix.fix("全解除が必要です。"));
        eq("一部介助でお願いします。", JaCareAsrFix.fix("一部解除でお願いします。"));
        eq("二人で解除しました。", JaCareAsrFix.fix("二人で解除しました。"));
        eq("全身清拭をしてください。", JaCareAsrFix.fix("全身正式をしてください。"));
        eq("清拭タオルを持ってきて", JaCareAsrFix.fix("正式タオルを持ってきて"));
        eq("口腔ケアをします。", JaCareAsrFix.fix("航空ケアをします。"));
        eq("口腔内を確認します。", JaCareAsrFix.fix("航空内を確認します。"));
        eq("誤嚥性肺炎に注意してください。", JaCareAsrFix.fix("ご縁性肺炎に注意してください。"));
        eq("誤嚥しやすいのでゆっくり食べてください。", JaCareAsrFix.fix("ご縁しやすいのでゆっくり食べてください。"));
        eq("嚥下機能が低下しています。", JaCareAsrFix.fix("園芸機能が低下しています。"));
        eq("嚥下食に変更します。", JaCareAsrFix.fix("園芸食に変更します。"));
        eq("更衣介助をお願いします。", JaCareAsrFix.fix("行為介助をお願いします。"));
        eq("更衣を手伝ってください。", JaCareAsrFix.fix("好意を手伝ってください。"));
        eq("端座位になってください。", JaCareAsrFix.fix("単座位になってください。"));
        eq("摘便をします。", JaCareAsrFix.fix("適便をします。"));
        eq("胃ろうから栄養を入れます。", JaCareAsrFix.fix("慰労から栄養を入れます。"));
        eq("胃ろうのチューブを確認します。", JaCareAsrFix.fix("慰労のチューブを確認します。"));
        // left alone
        eq("トイレのロック解除をしてください。", JaCareAsrFix.fix("トイレのロック解除をしてください。"));
        eq("警報を解除しました。", JaCareAsrFix.fix("警報を解除しました。"));
        eq("正式に決まりました。", JaCareAsrFix.fix("正式に決まりました。"));
        eq("正式な書類です。", JaCareAsrFix.fix("正式な書類です。"));
        eq("航空券を予約しました。", JaCareAsrFix.fix("航空券を予約しました。"));
        eq("航空会社に電話します。", JaCareAsrFix.fix("航空会社に電話します。"));
        eq("ご縁がありますように。", JaCareAsrFix.fix("ご縁がありますように。"));
        eq("園芸が趣味です。", JaCareAsrFix.fix("園芸が趣味です。"));
        eq("その行為は禁止です。", JaCareAsrFix.fix("その行為は禁止です。"));
        eq("ご好意に感謝します。", JaCareAsrFix.fix("ご好意に感謝します。"));
        eq("慰労会を開きます。", JaCareAsrFix.fix("慰労会を開きます。"));
        eq("以上をお願いします。", JaCareAsrFix.fix("以上をお願いします。"));
        eq("以上をもって終わります。", JaCareAsrFix.fix("以上をもって終わります。"));
        eq("体に異常をきたしました。", JaCareAsrFix.fix("体に異常をきたしました。"));
        eq("フルタさんの異常に気づきました。", JaCareAsrFix.fix("フルタさんの異常に気づきました。"));
        eq("目にすりきずがあります。", JaCareAsrFix.fix("目にすりきずがあります。"));
        eq("ベッドに異常は見られません。", JaCareAsrFix.fix("ベッドに異常は見られません。"));
        eq("以上です。", JaCareAsrFix.fix("以上です。"));
        eq("異常はありません。", JaCareAsrFix.fix("異常はありません。"));
        eq("ベッドの上を片付けてください。", JaCareAsrFix.fix("ベッドの上を片付けてください。"));
        eq("38度以上の熱があります。", JaCareAsrFix.fix("38度以上の熱があります。"));
        eq("ベッドに異常がないか見てください。", JaCareAsrFix.fix("ベッドに異常がないか見てください。"));
        eq("チャパティができた", JaCareAsrFix.fix("キャパティができた"));
        eq("トマト、ターメリック、チリパウダー、", JaCareAsrFix.fix("トマト、カーメリク、シリパウダー、"));
        eq("キャパシティが足りない", JaCareAsrFix.fix("キャパシティが足りない"));
        eq("ネパール語の翻訳アプリを作っています。", JaCareAsrFix.fix("ネパール後の本役アプリを作っています。"));
        eq("ベトナム語もサポートする予定です。", JaCareAsrFix.fix("ベトナムゴもサポートする予定です。"));
        eq("この薬は食後に二錠飲んでください", JaCareAsrFix.fix("この薬は食語に二条飲んでください"));
        eq("料金は三千円です。", JaCareAsrFix.fix("両金は三千円です。"));
        eq("申し訳ありませんが", JaCareAsrFix.fix("もしわけありませんが"));
        eq("明日の会議は午前10時から始まります。", JaCareAsrFix.fix("明日の会議は、前10時から始まります。"));
        eq("今日の気温は25度です。", JaCareAsrFix.fix("今日の基本は25度です。"));
        eq("この書類を田中さんに渡してください", JaCareAsrFix.fix("この処理を田中さんに渡してください"));
        eq("基本は大事", JaCareAsrFix.fix("基本は大事"));
        eq("処理をする", JaCareAsrFix.fix("処理をする"));
        eq("二条城に行く", JaCareAsrFix.fix("二条城に行く"));
        eq("10分前10時", JaCareAsrFix.fix("10分前10時"));
        eq("東京行きの電車は何時に出ますか?", JaCareAsrFix.fix("東京雪の電車はいつに出ますか?"));
        eq("雪の日", JaCareAsrFix.fix("雪の日"));
        eq("バスは3分ごとに行きます。", JaCareAsrFix.fix("バスは3分後とに行きます。"));
        eq("料金は1000円です。", JaCareAsrFix.fix("両筋は1000円です。"));
        eq("今日の気温は8度です。", JaCareAsrFix.fix("今日の起温は8度です。"));
        eq("部屋番号は606号室です。", JaCareAsrFix.fix("部屋盤号は6例6号出です。"));
        eq("京都行きの電車は何時に出ますか?", JaCareAsrFix.fix("京都雪の電車はいつに出ますか?"));
        eq("先大駅までの道を教えてください", JaCareAsrFix.fix("先大生きまでの道を教えてください"));
        eq("予約は正午でお願いします。", JaCareAsrFix.fix("予約は生徒でお願いします。"));
        eq("飛行機は、午前9時に到着します。", JaCareAsrFix.fix("飛行機は、お前くじに到着します。"));
        eq("数量は8個です。", JaCareAsrFix.fix("数量は発壊です。"));
        eq("痛み止めは食後に一錠を服用してください", JaCareAsrFix.fix("痛み止めは食後に一情を含用してください"));
        eq("ネパール語で「こんにちは」はなんと言いますか?", JaCareAsrFix.fix("ネパール語でこんにちははなんと言いますか?"));
        eq("東京スカイツリーはいつ完成しましたか", JaCareAsrFix.fix("東京スカイツリーは、 スカン性しましたか"));
        eq("抗生物質は食後に塗ってください", JaCareAsrFix.fix("構成物質は食物に塗ってください"));
        eq("小林先生に連絡してください", JaCareAsrFix.fix("小林のお季節性に連絡してください"));
        eq("お先に失礼します", JaCareAsrFix.fix("お尻にセスマース"));
        eq("では、お先に失礼します", JaCareAsrFix.fix("で、付近性します"));
        eq("お尻に薬を塗ります", JaCareAsrFix.fix("お尻に薬を塗ります"));
        eq("お疲れ様でした", JaCareAsrFix.fix("お疲れさました"));
        eq("よろしくお願いします", JaCareAsrFix.fix("よろしくおねがします"));
        eq("よろしくお願いします", JaCareAsrFix.fix("よろしくお願います"));
        eq("ありがとうございます", JaCareAsrFix.fix("ありがとござます"));
        eq("ありがとうございます", JaCareAsrFix.fix("ありがとうございます"));
        eq("失礼します", JaCareAsrFix.fix("しつれします"));
        eq("お疲れ様でした", JaCareAsrFix.fix("お疲れ様でした"));
        eq("お願いします", JaCareAsrFix.fix("お願いします"));
        eq("これください", JaCareAsrFix.fix("これこりゃさい"));
        eq("やりづらくなってきてる今", JaCareAsrFix.fix("やりづらこなってきてる今"));
        eq("冷たくないよ", JaCareAsrFix.fix("つめかくないよ"));
        eq("こりゃいい", JaCareAsrFix.fix("こりゃいい"));
        eq("申し訳ございません", JaCareAsrFix.fix("もしわけござません"));
        eq("ありがとうございました", JaCareAsrFix.fix("ありがとござました"));
        eq("ありがとうございました", JaCareAsrFix.fix("ありがとうございました"));
        eq("朝食後のお薬です", JaCareAsrFix.fix("長食後のお薬です"));
        eq("かしこまりました", JaCareAsrFix.fix("貸し困りました"));
        eq("頭がガンガン痛い", JaCareAsrFix.fix("頭が癌々痛い"));
        eq("今日は夜勤明けです", JaCareAsrFix.fix("今日は焼きん明けです"));
        eq("主食は全量でした", JaCareAsrFix.fix("主食は善良でした"));
        eq("主食は半量", JaCareAsrFix.fix("就職は半量"));
        eq("就職が決まった", JaCareAsrFix.fix("就職が決まった"));
        eq("ホッチキス取って", JaCareAsrFix.fix("放置キス取って"));
        eq("植物に水をあげます。", JaCareAsrFix.fix("植物に水をあげます。"));
        eq("生徒に会いました。", JaCareAsrFix.fix("生徒に会いました。"));
        eq("部屋番号は707号室です。", JaCareAsrFix.fix("部屋番号は7例、7号室です。"));
        eq("部屋番号は305号室です。", JaCareAsrFix.fix("部屋番号は3.05室です。"));
        eq("部屋番号は20例20号室です。", JaCareAsrFix.fix("部屋番号は20例20号室です。"));
        eq("温度は3.05です。", JaCareAsrFix.fix("温度は3.05です。"));
        eq("番号は12番です。", JaCareAsrFix.fix("万号は12番です。"));
        eq("痛み止めは食後に一錠を服用してください", JaCareAsrFix.fix("痛み止めは食後に一致を含用してください"));
        eq("この薬は3錠を飲んでください", JaCareAsrFix.fix("この薬は3上を飲んでください"));
        eq("この薬は20錠飲んでください", JaCareAsrFix.fix("この薬は20常飲んでください"));
        eq("解熱剤は食後に飲んでください", JaCareAsrFix.fix("ゲネツ材は食語に飲んでください"));
        eq("抗生物質は食後に飲んでください", JaCareAsrFix.fix("構成物質は食語に飲んでください"));
        eq("構成物質を調べる", JaCareAsrFix.fix("構成物質を調べる"));
        eq("英語の翻訳アプリ", JaCareAsrFix.fix("英語の本訳アプリ"));
        eq("日本語の地図アプリ", JaCareAsrFix.fix("日本語のチーズアプリ"));
        eq("予約は午後3時でお願いします", JaCareAsrFix.fix("予約は5個3時でお願いします"));
        eq("15個3時", JaCareAsrFix.fix("15個3時"));
        eq("一致する", JaCareAsrFix.fix("一致する"));
        eq("リフトが動いてますよ", JaCareAsrFix.fix("リュフトが動いてますよ"));
        eq("ベッドに横になりました", JaCareAsrFix.fix("ベットに横になりました"));
        eq("ベットする", JaCareAsrFix.fix("ベットする"));
        eq("夕食後のお薬です", JaCareAsrFix.fix("有職後のお薬です"));
        eq("有職者", JaCareAsrFix.fix("有職者"));
        eq("古田さんをベッドから車椅子に移乗してその後に車椅子を介助してお風呂に",
                JaCareAsrFix.fix("古田さんをベッドからクルマイスに移乗してその後にクルマイスを解除してお風呂に"));
        eq("車椅子のブレーキを解除して", JaCareAsrFix.fix("車いすのブレーキを解除して"));
        eq("ロックを解除して", JaCareAsrFix.fix("ロックを解除して"));
        eq("入浴介助をお願い", JaCareAsrFix.fix("入浴解除をお願い"));
        eq("居室に戻りましょう", JaCareAsrFix.fix("今日室に戻りましょう"));
        eq("教室に行きます", JaCareAsrFix.fix("教室に行きます"));
        eq("今日室温が高いです", JaCareAsrFix.fix("今日室温が高いです"));
        eq("今日室内で過ごします", JaCareAsrFix.fix("今日室内で過ごします"));
        // magi.203: 勤務 / 届 (device 12-08 16:26-16:27)
        eq("勤務交代を行う場合は、必ず勤務変更届の提出をお願いします。", JaCareAsrFix.fix("金無交代を行う場合は、必ず金無変更届の提出をお願いします。"));
        eq("勤務シフトを行う場合は必ず勤務シフト届を提出してください", JaCareAsrFix.fix("金ムシフトを行う場合は必ず金ムシフトと時計を提出してください"));
        eq("金無垢の時計を買った", JaCareAsrFix.fix("金無垢の時計を買った"));
        // magi.203: caption tags inside speech
        eq("ありがとうございます", JaCareAsrFix.stripCaptionTags("(人)ありがとうございます"));
        eq("11日どっちに言っておりますか 先に質問でします", JaCareAsrFix.stripCaptionTags("(徳島新聞社) 11日どっちに言っておりますか(知事) 先に質問でします"));
        eq("お寿司を…", JaCareAsrFix.stripCaptionTags("お寿司を…(バクの音)"));
        eq("(ドアを開ける音)", JaCareAsrFix.stripCaptionTags("(ドアを開ける音)"));
        eq("(音)", JaCareAsrFix.stripCaptionTags("(音)"));
        eq("𠮷 日", JaCareAsrFix.stripCaptionTags("𠮷(知事)日"));   // a letter of two UTF-16 units is one letter, as in the Rust
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }

    static void newYorkIsBathing() {
        // device magi.150: Whisper 「…ニューヨーク室へお連れしてくださいその後あなたはニューヨークの解除をします」
        eq("入浴室へお連れしてください。その後あなたは入浴の介助をします",
                JaCareAsrFix.fix("ニューヨーク室へお連れしてくださいその後あなたはニューヨークの解除をします"));
        // Gemini: 「…ニューヨークの会場をします」
        eq("その後あなたが入浴の介助をします。", JaCareAsrFix.fix("その後あなたがニューヨークの会場をします。"));
        // a real New York and a real venue are left alone
        eq("ニューヨークに行きました。", JaCareAsrFix.fix("ニューヨークに行きました。"));
        eq("会場を準備します。", JaCareAsrFix.fix("会場を準備します。"));
    }

    /** magi.210: settings test 12-09 02:37 */
    static void diaperChangeAndPressureSore() {
        eq("おむつ交換の介助をお願いします", JaCareAsrFix.fix("おむつ交換の解除をお願いします"));
        eq("褥瘡の処置をします", JaCareAsrFix.fix("じょくそうの処置をします"));
        eq("ロックの解除をお願いします", JaCareAsrFix.fix("ロックの解除をお願いします"));
        // magi.212: device 12-09 04:26
        eq("古田さんと伊藤さんと鈴木さんはベッドに移乗してください。", JaCareAsrFix.fix("古田さんと伊藤さんと鈴木さんはベッド2上してください。"));
        eq("伊藤さんをベッドに移乗してください。", JaCareAsrFix.fix("伊藤さんをベットに上してください。"));   //magi.232
        eq("荷物を棚に上げてください。", JaCareAsrFix.fix("荷物を棚に上げてください。"));
        eq("リフトを使ってベッドに移動してください。", JaCareAsrFix.fix("リフトを使ってペットに移動してください。"));
        eq("ペットを飼っています。", JaCareAsrFix.fix("ペットを飼っています。"));
        eq("3秒以内に様子が確認できれば入室します。", JaCareAsrFix.fix("3秒以内に様子が確認できれば入出します。"));
        eq("入出金を確認します。", JaCareAsrFix.fix("入出金を確認します。"));
        eq("ノックは3回行い様子を3秒確認します。", JaCareAsrFix.fix("ノックは3回行い様相3秒確認します。"));
        eq("社会の様相を見る。", JaCareAsrFix.fix("社会の様相を見る。"));
        eq("ユマニチュードの技法を使ってケアを進めてください。", JaCareAsrFix.fix("イマニチュードの地方を使ってケアを進めてください。"));
        eq("地方を使って", JaCareAsrFix.fix("地方を使って"));
        eq("ユマニチュードの技法を使ってケアを進めてください。", JaCareAsrFix.fix("今に移動の技法を使ってケアを進めてください。"));
        eq("リフトを使ってベッドに移動してください。", JaCareAsrFix.fix("リュフトを使ってベッドに動してください。"));
        eq("前の誤認識に引きずられます", JaCareAsrFix.fix("前の5人式に引きずられます"));
        eq("今に見ていろ。", JaCareAsrFix.fix("今に見ていろ。"));
        eq("1人用の昇降テーブル", JaCareAsrFix.fix("1人用の商工テーブル"));
        eq("例えば、物価高騰や燃料高騰なので、", JaCareAsrFix.fix("例えば、物価高等や燃料高等なので、"));
        eq("高等学校", JaCareAsrFix.fix("高等学校"));
        eq("商工会議所", JaCareAsrFix.fix("商工会議所"));
        eq("鈴木さんは、ベッドに移乗してください。", JaCareAsrFix.fix("鈴木さんは、ベッドに上乗せください。"));
        eq("2上します", JaCareAsrFix.fix("2上します"));
    }

    /** 12-24: words of the care records as the model wrote them (machine voices), and the ordinary words beside them */
    private static void wordsOfTheRecords() {
        String[][] t = {{"昨夜から水曜便が続いています。", "昨夜から水様便が続いています。"}, {"服飾は半分残しました。", "副食は半分残しました。"},
                {"亜鉛家軟膏がなくなりました。", "亜鉛華軟膏がなくなりました。"}, {"年長単が出ました。", "粘稠痰が出ました。"},
                {"たんがらみが続いています。", "痰絡みが続いています。"}, {"そけい部が赤くなっています。", "鼠径部が赤くなっています。"},
                {"オフサイトが剥がれました。", "オプサイトが剥がれました。"}, {"健康維持加算の書類です。", "経口維持加算の書類です。"},
                {"左足に外反麻痺 ?? があります。", "左足に外反母趾があります。"}, {"左足に外反母 あります。", "左足に外反母趾あります。"},
                {"おむつかばんを替えました。", "おむつカバーを替えました。"}, {"かかとに皮むきがあります。", "かかとに皮むけがあります。"},
                {"ガチ保護しておきます。", "ガーゼ保護しておきます。"}, {"傷にゲンタンを塗ります。", "傷にゲンタシンを塗ります。"}};
        for (String[] r : t) eq(r[1], JaCareAsrFix.fix(r[0]));
        for (String k : new String[]{"服飾の学校に行きます。", "水曜日に便りが来ました。", "オフサイトで会議をします。", "りんごの皮むきをします。", "健康維持が大切です。",
                "外反母趾が痛いです。", "右足に麻痺があります。", "亜鉛を飲んでいます。"})
            eq(k, JaCareAsrFix.fix(k));
    }

    /** 12-24: the sentence alone cannot tell; the last texts can (setting jaTransferContext) */
    private static void toldByWhatWasSaidBefore() {
        String[][] t = {   //what was said before, heard, wanted
                {"立ち上がるとき、足に力が入りません。", "解除お願いします。", "介助お願いします。"},
                {"お風呂に入りたいです。\nトイレに行きたいそうです。", "開場をお願いします。", "介助をお願いします。"},
                {"アラームが鳴っています。", "解除お願いします。", "解除お願いします。"},
                {"車椅子のブレーキがかかっています。", "すみません、解除してください。", "すみません、解除してください。"},
                {null, "解除お願いします。", "解除お願いします。"},
                {"ドアのロックがかかっていて、開きません。", "はい、介助しますね。", "はい、解除しますね。"},
                {"センサーが鳴っています。", "はい、介助しますね。", "はい、介助しますね。"},
                {"受付は二階です。食事もできます。", "会場お願いします。", "会場お願いします。"},
                {"入れ歯を洗っておきました。", "次は航空をお願いします。", "次は口腔をお願いします。"},
                {"飛行機で帰ろうと思います。", "航空は高いですか。", "航空は高いですか。"},
                {"お昼ご飯が終わりました。", "そろそろ護水の時間です。", "そろそろ午睡の時間です。"},
                {"ご主人が来ました。", "ご主人の時間です。", "ご主人の時間です。"},
                {"膝が痛いそうですね。", "昨日、見てもらいました。", "昨日、診てもらいました。"},
                {"膝が痛いそうですね。", "写真を見てもらいました。", "写真を見てもらいました。"},
                {"水分は、何杯飲みましたか。", "お茶をいっぱい飲みました。", "お茶を一杯飲みました。"},
                {"今日は暑いですね。", "お茶をいっぱい飲みました。", "お茶をいっぱい飲みました。"},
                {"冷蔵庫に何がありますか。", "牛乳が一杯あります。", "牛乳がいっぱいあります。"}};
        for (String[] r : t) eq(r[2], JaCareAsrFix.fixWithContext(JaCareAsrFix.fixRules(r[1]), r[0]));
    }

    /** 介助 and 口腔 without a compound came out as 解除 and 航空 in every machine-voice clip (12-24); the everyday words stay */
    private static void helpAndMouthAlone() {
        eq("右側から介助してください。", JaCareAsrFix.fix("右側から解除してください。"));
        eq("立つときだけ介助します。", JaCareAsrFix.fix("立つときだけ解除します。"));
        eq("まだ介助に慣れていません。", JaCareAsrFix.fix("まだ解除に慣れていません。"));
        eq("介助が必要な方は五人です。", JaCareAsrFix.fix("解除が必要な方は五人です。"));
        eq("介助しますので、少し待ってください。", JaCareAsrFix.fix("解除しますので、少し待ってください。"));
        eq("田中さんを介助してください。", JaCareAsrFix.fix("田中さんを解除してください。"));
        eq("起床介助は、五人でした。", JaCareAsrFix.fix("起床解除は、五人でした。"));
        eq("昼食のあとは午睡の時間です。", JaCareAsrFix.fix("昼食のあとは御水の時間です。"));
        eq("午睡から起きました。", JaCareAsrFix.fix("ゴスイから起きました。"));
        eq("先生に診てもらいました。", JaCareAsrFix.fix("先生に見てもらいました。"));
        eq("口腔の中を見せてもらいます。", JaCareAsrFix.fix("航空の中を見せてもらいます。"));
        eq("口腔用のスポンジがありません。", JaCareAsrFix.fix("航空用のスポンジがありません。"));
        for (String t : new String[]{"ブレーキを解除してください。", "ブレーキは右側から解除してください。", "アラームは私が解除します。", "ドアのロックが解除されました。",
                "契約を解除しました。", "センサーを切って、解除しますので待ってください。", "解除してください。", "解除お願いします。", "ロックは立つときに解除します。", "アラームが鳴っています。解除しますので、お待ちください。", "私が解除します。",
                "神社の御水をいただきました。", "先生に写真を見てもらいました。", "航空会社に電話します。", "航空便で送りました。", "航空券を見せてください。",
                "シャーベットが食べたいです。", "アルファベットで書いてください。", "チベットに行きました。",
                "スマホで購入出来ます。", "雪の便りが届きました。", "日本訳を見せてください。", "解決までの道のりは長いです。", "終末期までの道のり",
                "相手を吹き飛ばしました。", "悪口を吹き込まないでください。"})
            eq(t, JaCareAsrFix.fix(t));
        eq("まひるさんが来ました。", JaCareAsrFix.fix("麻痺るさんが来ました。"));
        eq("右手が麻痺しています。", JaCareAsrFix.fix("右手が麻痺しています。"));
        for (String t : new String[]{"ベッドに寝てください。", "電動ベッドを上げます。"})
            eq(t, JaCareAsrFix.fix(t.replace("ベッド", "ベット")));
    }

    /** the Japanese model has no letter 臥: the lying positions, and the foot plate of a wheelchair (12-26) */
    private static void lyingPositions() {
        eq("苦しそうなので、仰臥位に戻しました。", JaCareAsrFix.fix("苦しそうなので、両が位に戻しました。"));
        eq("仰臥位でお願いします。", JaCareAsrFix.fix("錠臥位でお願いします。"));
        eq("仰臥位でお願いします。", JaCareAsrFix.fix("ぎょうが位でお願いします。"));
        eq("少しだけ腹臥位にします。", JaCareAsrFix.fix("少しだけ腹が位位にします。"));
        eq("右側臥位と左側臥位", JaCareAsrFix.fix("右側が位と左側が位"));
        eq("臥位から座位へ、ゆっくり起こします。", JaCareAsrFix.fix("が位から座位へ、ゆっくり起こします。"));
        eq("フットレストを上げてください。", JaCareAsrFix.fix("フィットレストを上げてください。"));
        for (String t : new String[]{"仰臥位", "側臥位", "右側臥位", "腹臥位", "臥位のままで血圧を測ります。", "右側が位置の目印です。", "両が位置", "あの人の方が位が高い。"})
            eq(t, JaCareAsrFix.fix(t));
    }

    /** words of the care dictionary the Japanese model (v5) mishears, said by machine voices (12-27) */
    private static void dictionaryWords() {
        eq("復唱確認をしてください。", JaCareAsrFix.fix("服床確認をしてください。"));
        eq("四点杖を使って歩いています。", JaCareAsrFix.fix("四天王を使って歩いています。"));
        eq("四点杖を渡してください。", JaCareAsrFix.fix("四点づえを渡してください。"));
        eq("朝から血痰が続いています。", JaCareAsrFix.fix("朝からけったんが続いています。"));
        eq("喀血したので、看護師を呼びました。", JaCareAsrFix.fix("かっ血したので、看護師を呼びました。"));
        eq("傷が化膿しています。", JaCareAsrFix.fix("傷が化のうしています。"));
        eq("歩くと動悸と息切れがあります。", JaCareAsrFix.fix("歩くと動きと息切れがあります。"));
        eq("動悸がすると言っています。", JaCareAsrFix.fix("動きがすると言っています。"));
        eq("今日も嚥下体操をしましょう。", JaCareAsrFix.fix("今日も演歌、体操をしましょう。"));
        eq("食介に入ってください。", JaCareAsrFix.fix("食会に入ってください。"));
        eq("副食を半分残しました。", JaCareAsrFix.fix("服食を半分残しました。"));
        eq("赤ちゃんの頭囲を測ります。", JaCareAsrFix.fix("赤ちゃんの頭位を測ります。"));
        eq("夜は尿器を使っています。", JaCareAsrFix.fix("夜は尿気を使っています。"));
        eq("床頭台に眼鏡を置いてください。", JaCareAsrFix.fix("床頭第二眼鏡を置いてください。"));
        eq("在宅酸素を始めました。", JaCareAsrFix.fix("在宅散歩を始めました。"));
        eq("水痘は人に移ります。", JaCareAsrFix.fix("すいとうは人に移ります。"));
        eq("麻疹の予防接種をしました。", JaCareAsrFix.fix("マシンの予防接種をしました。"));
        eq("混合栄養で育てています。", JaCareAsrFix.fix("今後栄養で育てています。"));
        eq("早めに報連相をお願いします。", JaCareAsrFix.fix("早めにほうれん草をお願いします。"));
        eq("今日の保清は、清拭にします。", JaCareAsrFix.fix("今日の補正は、清拭にします。"));
        eq("長座位で、靴下をはいてもらいます。", JaCareAsrFix.fix("調剤で、靴下をはいてもらいます。"));
        for (String t : new String[]{"ほうれん草をお願いします。", "ほうれん草が足りません。", "水筒とすいとんを持ってきました。", "四天王の像を見ました。", "試食会を楽しみにしています。", "昼食会に入ってください。", "演歌を歌いましょう。", "体の動き、息切れを見てください。", "動きや息切れを見てください。", "変な動きがすると言っています。", "マシンの使い方を教えてください。", "今後の栄養について話します。", "補正は明日します。", "錠剤で出してください。", "散歩に行きましょう。", "端座位にします。", "服装確認をしてください。"})
            eq(t, JaCareAsrFix.fix(t));
    }

    /** CONSULT 36: words misheard in a quiet place, and everyday sentences with the same words */
    private static void quietPlaceWords() {
        eq("足底全体を床につけます。", JaCareAsrFix.fix("側底全体を床につけます。"));
        eq("足底が床についているか確認します。", JaCareAsrFix.fix("測定が床についているか確認します。"));
        eq("食事形態を確認してください。", JaCareAsrFix.fix("食事、携帯を確認してください。"));
        eq("この形態は、食べられますか。", JaCareAsrFix.fix("この携帯は、食べられますか。"));
        eq("水分の形態も見てください。", JaCareAsrFix.fix("水分の携帯も見てください。"));
        eq("食事の形態を変えてください。", JaCareAsrFix.fix("食事の携帯を変えてください。"));
        eq("特養の申し込みをします。", JaCareAsrFix.fix("特用の申し込みをします。"));
        eq("特養で働いています。", JaCareAsrFix.fix("徳洋で働いています。"));
        eq("老健から戻りました。", JaCareAsrFix.fix("老犬から戻りました。"));
        eq("老健は家へ帰る支援もします。", JaCareAsrFix.fix("老犬は家へ帰る支援もします。"));
        eq("摂食状況を記録します。", JaCareAsrFix.fix("接触状況を記録します。"));
        eq("摂食嚥下の訓練をします。", JaCareAsrFix.fix("接触嚥下の訓練をします。"));
        eq("ブレーキの効きを確認してください。", JaCareAsrFix.fix("ブレーキの機器を確認してください。"));
        eq("洗浄前に写真を撮ります。", JaCareAsrFix.fix("洗場前に写真を撮ります。"));
        eq("口腔内の残渣を取ります。", JaCareAsrFix.fix("口腔内の残さを取ります。"));
        eq("尾骨が赤くなっています。", JaCareAsrFix.fix("鼻骨が赤くなっています。"));
        eq("異食の動きがあります。", JaCareAsrFix.fix("移植の動きがあります。"));
        eq("足を開いて、支持基底面を広げます。", JaCareAsrFix.fix("足を開いて、支持規定面を広げます。"));
        eq("頭部支持の位置を直します。", JaCareAsrFix.fix("頭部指示の位置を直します。"));
        eq("左向きに体交するね。", JaCareAsrFix.fix("左向きに対抗するね。"));
        eq("臥位に体交するね。", JaCareAsrFix.fix("臥位に対抗するね。"));
        eq("他施設から移ってきました。", JaCareAsrFix.fix("多施設から移ってきました。"));
        eq("多職種で支えます。", JaCareAsrFix.fix("多触手で支えます。"));
        eq("手洗いとうがいは大事です。", JaCareAsrFix.fix("手洗いと臥位は大事です。"));
        eq("歯磨きとうがいをします。", JaCareAsrFix.fix("歯磨き当がいをします。"));
        eq("移乗先を近くに置いてください。", JaCareAsrFix.fix("以上先を近くに置いてください。"));
        eq("移乗、二人でやろう。", JaCareAsrFix.fix("以上、二人でやろう。"));
        eq("次は移乗の前に、ブレーキです。", JaCareAsrFix.fix("次は以上の前に、ブレーキです。"));
        for (String t : new String[]{"前向きに対抗します。", "右に対抗馬がいます。", "濃厚接触状況を確認します。", "体温の測定をしっかりしてください。", "血圧の測定が終わりました。", "老犬に餌をあげました。", "老犬の散歩に行きます。", "この携帯は新しいです。", "携帯は持ち込みできません。", "携帯はきざみタバコと同じ所です。", "角膜移植の動きを説明します。", "腎臓移植の行為は病院でします。", "鼻骨の骨折です。", "鼻骨が折れています。", "この機器の使い方を教えてください。", "薬の機械を確認します。", "以上です。", "見守り以上の介助です。", "これ以上前に出ないでください。", "38度以上前にありました。", "次は異常がないか見ます。", "多施設共同研究に参加します。", "生殖機能の検査です。", "廊下と部屋の段差に注意してください。", "口の中に段差があります。", "戦場カメラマンです。", "彼は対抗するね。", "特用品を買いました。", "手洗い、臥位の順に説明します。", "外出のときは、水分の携帯を忘れないでください。", "水分の携帯をお願いします。", "食事、携帯は禁止です。", "おばあちゃん、ご飯を残さはったよ。"})
            eq(t, JaCareAsrFix.fix(t));
    }

    /** the lift: 吊り上げ and 吊り具 come out as fishing words (heard at work 12-27); fishing itself, prices and cramps stay */
    private static void liftWords() {
        eq("吊り上げたら、すぐに移動してください。", JaCareAsrFix.fix("釣り上げたら、すぐに移動してください。"));
        eq("体を吊り上げます。", JaCareAsrFix.fix("体をつり上げます。"));
        eq("田中さんを吊り上げました。", JaCareAsrFix.fix("田中さんを釣り上げました。"));
        eq("川上さんを吊り上げたら、止めてください。", JaCareAsrFix.fix("川上さんをつり上げたら、止めてください。"));
        eq("リフトから吊り下げています。", JaCareAsrFix.fix("リフトからつり下げています。"));
        eq("吊り具を体の下に入れてください。", JaCareAsrFix.fix("釣り具を体の下に入れてください。"));
        eq("リフトで吊っているときは、そばにいてください。", JaCareAsrFix.fix("リフトでつっているときは、そばにいてください。"));
        eq("吊り上げたら、足を見てください。昨日は魚を食べました。", JaCareAsrFix.fix("釣り上げたら、足を見てください。昨日は魚を食べました。"));
        eq("ネパール語に訳してください。", JaCareAsrFix.fix("ネバル語に訳してください。"));
        for (String t : new String[]{"魚を釣り上げたら写真を撮ります。", "昨日は大きいのを釣り上げましたよ。", "足がつっているので、もんでください。", "釣り具屋さんに行きました。", "休みの日は釣りに行きます。"})
            eq(t, JaCareAsrFix.fix(t));
    }

    /** care words whose sound breaks up into something that is no word, and everyday sentences with the same words */
    private static void brokenWords() {
        eq("誘導間隔を短くします。", JaCareAsrFix.fix("ゆど間隔を短くします。"));
        eq("日中の誘導間隔を教えてください。", JaCareAsrFix.fix("日中の誘導感覚を教えてください。"));
        eq("尿閉を疑ってください。", JaCareAsrFix.fix("よ弊を疑ってください。"));
        eq("尿閉かもしれません。", JaCareAsrFix.fix("よへかもしれません。"));
        eq("栄養職員が来ました。", JaCareAsrFix.fix("えよ職員が来ました。"));
        eq("口の中に残渣があります。", JaCareAsrFix.fix("口の中に残があります。"));
        eq("入れ歯に残渣がついています。", JaCareAsrFix.fix("入れ歯に残さがついています。"));
        eq("軟菜に変わりました。", JaCareAsrFix.fix("何歳に変わりました。"));
        eq("明日から軟菜です。", JaCareAsrFix.fix("明日から何歳です。"));
        eq("次は移乗です。", JaCareAsrFix.fix("次は以上です。"));
        eq("他施設から移ってきました。", JaCareAsrFix.fix("多指せずから移ってきました。"));
        eq("多職種と情報を共有します。", JaCareAsrFix.fix("また職種と情報を共有します。"));
        eq("まず支持基底面を作ります。", JaCareAsrFix.fix("まずしじき定麺を作ります。"));
        eq("頭部支持をお願いします。", JaCareAsrFix.fix("東部指示をお願いします。"));
        eq("摂食の様子を見てください。", JaCareAsrFix.fix("接触の様子を見てください。"));
        eq("母は特養にいます。", JaCareAsrFix.fix("母はとくように言います。"));
        eq("あおむけに体交します。", JaCareAsrFix.fix("あおむけに対抗します。"));
        eq("足底が浮いています。", JaCareAsrFix.fix("側手が浮いています。"));
        eq("足を開いて、支持基底面を広げてください。", JaCareAsrFix.fix("足を開いて、主力面を広げてください。"));
        eq("明日から軟菜になります。", JaCareAsrFix.fix("明日から何歳になります。"));
        for (String t : new String[]{"今日から何歳ですか。", "今日から何歳になりますか。", "この施設の主力面は何ですか。", "以上です。", "あの人は何歳に見えますか。", "接触事故がありました。", "皮膚の接触を避けてください。", "東部の指示を待ちます。", "臓器移植の心配があります。", "飛ぶ鳥を見ました。", "食べ物を残さないでください。", "残さず食べました。", "また施設に連絡します。", "また職員に相談します。", "染色体の検査をします。", "徳用のおむつを買いました。", "太鼓をたたきます。", "頭部姿勢を見てください。", "昨日よへんに行きました。", "次は以上の三点を確認します。", "相手に対抗します。", "方法に残りがあります。", "みどころは栄養食品です。", "部屋の姿勢面を見ます。"})
            eq(t, JaCareAsrFix.fix(t));
    }

    /** 12-28: 形態 / 老健 / 異食 / 他施設, chosen by what was said before */
    static void sameSoundByWhatWasSaidBefore() {
        eq("形態を見直しましょう。", JaCareAsrFix.fixWithContext("携帯を見直しましょう。", "むせ込みが増えています。"));
        eq("老健に帰られます。", JaCareAsrFix.fixWithContext("老犬に帰られます。", "ショートステイが終わります。"));
        eq("老健と相談しています。", JaCareAsrFix.fixWithContext("ろうけんと相談しています。", "退院の調整をしています。"));
        eq("異食が見られます。", JaCareAsrFix.fixWithContext("移植が見られます。", "認知症が進んできました。"));
        eq("異食防止のためです。", JaCareAsrFix.fixWithContext("異色防止のためです。", "ティッシュは片付けておきます。"));
        eq("他施設に送ります。", JaCareAsrFix.fixWithContext("また施設に送ります。", "情報提供書を書きました。"));
        eq("他施設の職員さんが来ます。", JaCareAsrFix.fixWithContext("また、施設の職員さんが来ます。", "入所の相談がありました。"));
        // phones, dogs, operations, colours and plain また stay
        eq("携帯を変えたいです。", JaCareAsrFix.fixWithContext("携帯を変えたいです。", "充電が切れそうです。"));
        eq("携帯を確認しました。", JaCareAsrFix.fixWithContext("携帯を確認しました。", "昼ご飯を食べました。"));
        eq("携帯はきざみタバコと同じ所です。", JaCareAsrFix.fixWithContext("携帯はきざみタバコと同じ所です。", null));
        eq("形態は刻み食です。", JaCareAsrFix.fixWithContext("携帯は刻み食です。", "むせ込みがあります。"));
        eq("老犬の世話をしています。", JaCareAsrFix.fixWithContext("老犬の世話をしています。", "犬を飼っています。"));
        eq("移植の手術を受けました。", JaCareAsrFix.fixWithContext("移植の手術を受けました。", "肝臓が悪くなりました。"));
        eq("また施設のお祭りに行きます。", JaCareAsrFix.fixWithContext("また施設のお祭りに行きます。", "また来ます。"));
        // 12-29: 口腔 / 移乗 heard as forms nobody uses in care talk
        eq("口腔ケアをします。", JaCareAsrFix.fixWithContext("こうこうケアをします。", "食後に歯磨きをします。"));
        eq("口腔ケアをお願いします。", JaCareAsrFix.fixWithContext("高校ケアをお願いします。", "入れ歯を外しました。"));
        eq("口腔内を見ます。", JaCareAsrFix.fixWithContext("高校内を見ます。", "うがいをしました。"));
        eq("移乗をします。", JaCareAsrFix.fixWithContext("委譲をします。", "車椅子のブレーキをかけます。"));
        eq("高校の友達に会いました。", JaCareAsrFix.fixWithContext("高校の友達に会いました。", "歯医者の帰りです。"));
        eq("高校野球を見ます。", JaCareAsrFix.fixWithContext("高校野球を見ます。", "食後に歯磨きをしました。"));
        eq("こうこうと明かりがついています。", JaCareAsrFix.fixWithContext("こうこうと明かりがついています。", "入れ歯を洗いました。"));
        eq("権限を委譲します。", JaCareAsrFix.fixWithContext("権限を委譲します。", "会議がありました。"));
    }

    /** 12-28 (magi.581 log): 1てん9億円 is 1.9億円; a count (2てん3回) stays */
    static void decimalsHeardAsTen() {
        eq("売上は1.9億円でした。", JaCareAsrFix.fix("売上は1てん9億円でした。"));
        eq("体温は36.5度です。", JaCareAsrFix.fix("体温は36てん5度です。"));
        eq("血糖値は5.6です。", JaCareAsrFix.fix("血糖値は5てん6です。"));
        eq("1.5時間かかりました。", JaCareAsrFix.fix("1てん5時間かかりました。"));
        eq("0.5ミリグラム飲みます。", JaCareAsrFix.fix("0てん5ミリグラム飲みます。"));
        for (String t : new String[]{"3点500円です。", "一年に2てん3回やってます。", "2てん3人来ます。", "2てん3日休みます。", "2てん3か月です。", "10てんのうち7てん取りました。", "3てんほど足りません。"})
            eq(t, JaCareAsrFix.fix(t));
    }

    /** 12-29: care words the model writes as no word (でん部, 犯座位, 陽弊, 離書), and 鼻骨 / 犯罪 by a sore or a bed position */
    static void brokenSoundsOfCareWords() {
        eq("臀部に発赤があります。", JaCareAsrFix.fix("でん部に発赤があります。"));
        eq("ご飯にでんぶをのせました。", JaCareAsrFix.fix("ご飯にでんぶをのせました。"));
        eq("半座位のまま様子を見ます。", JaCareAsrFix.fix("犯座位のまま様子を見ます。"));
        eq("尿閉のときは、先生に連絡してください。", JaCareAsrFix.fix("陽弊のときは、先生に連絡してください。"));
        eq("陽性でした。", JaCareAsrFix.fix("陽性でした。"));
        eq("離床を進めます。", JaCareAsrFix.fix("離書を進めます。"));
        eq("尾骨の除圧をお願いします。", JaCareAsrFix.fixWithContext("鼻骨の除圧をお願いします。", "体位交換をしました。"));
        eq("尾骨の痛みは減りました。", JaCareAsrFix.fixWithContext("鼻骨の痛みは減りました。", "エアマットに替えました。"));
        eq("鼻骨が折れているかもしれません。", JaCareAsrFix.fixWithContext("鼻骨が折れているかもしれません。", "鼻を強くぶつけました。"));
        eq("鼻骨に異常はありません。", JaCareAsrFix.fixWithContext("鼻骨に異常はありません。", "顔のレントゲンです。"));
        eq("半座位で休んでもらいます。", JaCareAsrFix.fixWithContext("犯罪で休んでもらいます。", "息が苦しそうです。"));
        eq("犯罪に巻き込まれたそうです。", JaCareAsrFix.fixWithContext("犯罪に巻き込まれたそうです。", "警察が来ました。"));
        eq("犯罪のニュースばかりです。", JaCareAsrFix.fixWithContext("犯罪のニュースばかりです。", "ベッドでテレビを見ています。"));
        // the "not when" part sees both texts: care talk before, a dog, an operation or a phone now
        eq("うちの犬は老犬です。", JaCareAsrFix.fixWithContext("うちの犬は老犬です。", "施設で介護しています。"));
        eq("老犬と散歩しました。", JaCareAsrFix.fixWithContext("老犬と散歩しました。", "施設に入りました。"));
        eq("携帯の画面が割れました。", JaCareAsrFix.fixWithContext("携帯の画面が割れました。", "とろみをつけています。"));
        eq("移植の手術を受けました。", JaCareAsrFix.fixWithContext("移植の手術を受けました。", "認知症の方です。"));
        eq("老健に入る方向です。", JaCareAsrFix.fixWithContext("老犬に入る方向です。", "特養の空きがありません。"));
    }

    /** 12-29: the asr_fix log line names the table lines that fired, numbers only */
    static void firedLineNumbers() {
        String fired = JaCareAsrFix.firedLines("ベッドに異常して");
        eq("true", String.valueOf(!fired.isEmpty() && fired.matches("[0-9]+(,[0-9]+)*")));
        eq("", JaCareAsrFix.firedLines("今日はいい天気です。"));
        eq("true", String.valueOf(JaCareAsrFix.firedContextLines("じゃあ以上しましょう。", "車椅子のブレーキをかけてください。").matches("[0-9]+")));
        eq("", JaCareAsrFix.firedContextLines("じゃあ以上しましょう。", "お茶を飲みましょう。"));
        eq("", JaCareAsrFix.firedContextLines("うちの犬は老犬です。", "施設で介護しています。"));
        try {
            java.util.List<String> table = new java.util.ArrayList<>();
            try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(
                    JaCareAsrFix.class.getResourceAsStream("/jane/asr_care_fix.tsv"), java.nio.charset.StandardCharsets.UTF_8))) {
                for (String l; (l = r.readLine()) != null; ) table.add(l);
            }
            String line = table.get(Integer.parseInt(fired.split(",")[0]) - 1);
            eq("true", String.valueOf(line.contains("異常")));
        } catch (java.io.IOException e) { eq("table read", e.toString()); }
    }
}
