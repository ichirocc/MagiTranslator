package nie.translator.rtranslator.voice_translation.neural_networks.voice;

/** CareFrameFix (magi.173): the 34 desk-check sentences, the old rules after it, and the log entries. */
public class CareFrameFixTest {
    static int failures = 0;

    static void has(String in, String expected) {
        String out = JaCareAsrFix.fix(in);
        if (!out.contains(expected)) { failures++; System.out.println("FAIL " + in + " -> " + out + " (expected " + expected + ")"); }
    }

    static void eq(String expected, String actual) {
        if (!expected.equals(actual)) { failures++; System.out.println("FAIL expected " + expected + " got " + actual); }
    }

    public static void main(String[] args) {
        has("鈴木さんを教室にお連れしてください", "居室");
        has("鈴木さんを今日室にお連れして", "居室");
        has("鈴木さんを京室にお連れして", "居室");
        has("鈴木さんを去室にお連れして", "居室");
        has("鈴木さんを居室に遅れしてください", "お連れ");
        has("鈴木さんを居室にお釣れして", "お連れ");
        has("鈴木さんを教室にお追入れして", "居室");
        has("ふるたさんをベッドから車椅子に移して", "移乗");
        has("鈴木さんをベッドから車椅子に移動します", "移乗");
        has("古田さんを、ベッドから車椅子に移して", "古田さんを、ベッドから車椅子に移乗して");   //magi.274: a comma after を
        has("もう眠いので鈴木さんを今日室にお連れしてください。もう眠いので鈴木さんを教室にお連れしてベッドで寝てもらってください。", "居室にお連れしてベッド");
        has("鈴木さんを体操教室にお連れして", "体操教室");
        has("鈴木さんを浴室にお入れして", "浴室にお入れ");
        has("鈴木さんを病室にお連れして", "病室");
        has("鈴木さんを和室にお連れして", "和室");
        has("荷物をベッドから車椅子に移して", "移して");
        // magi.197: device 12-08 07:19-07:20, and ストレッチャー (asked)
        has("古田さんをペットから車椅子に移してください。", "古田さんをベッドから車椅子に移乗してください");
        has("古田さんをベットから車椅子に移乗してください。", "ベッドから車椅子に移乗");
        has("古田さんがベッドから車椅子に移動してください。", "古田さんがベッドから車椅子に移乗してください");
        has("古田さんのベッドから車いすに異常してください", "ベッドから車椅子に移乗して");
        has("鈴木さんをベッドからストレッチャーに移してください", "ストレッチャーに移乗して");
        has("鈴木さんをストレッチャーからベッドに移動します", "ベッドに移乗します");
        // magi.211: ストレッチャー as a place of the frame: it is right where it stands
        eq("鈴木さんをストレッチャーにお連れしてください", JaCareAsrFix.fix("鈴木さんをストレッチャーにお連れしてください"));
        eq("鈴木さんを居室にお連れしてください", JaCareAsrFix.fix("鈴木さんを教室にお連れしてください"));
        eq("上伊那生協病院。", JaCareAsrFix.fix("カミーナ生協病院。"));   //magi.305 device 12-13
        eq("これから誤嚥性肺炎で発熱するかもしれません", JaCareAsrFix.fix("これから誤えん性肺炎で発熱するかもしれません"));   //magi.306
        eq("ごえんがありますね", JaCareAsrFix.fix("ごえんがありますね"));
        eq("カミーナさん", JaCareAsrFix.fix("カミーナさん"));
        has("荷物をストレッチャーからベッドに移して", "移して");
        has("ペットからエサを移して", "ペット");
        has("鈴木さんを食堂に案内します", "食堂に案内");
        has("鈴木さんを寝室にお連れして", "寝室");
        has("鈴木さんを部屋に運動して", "運動");
        has("鈴木さんを玄関にお通しして", "お通し");
        has("鈴木さんをトイレに誘導します", "トイレに誘導");
        has("伊藤さんをトイレに移動します", "移動");
        has("古田さんをストレッチャーに移動します。", "古田さんをストレッチャーに移乗します");   //magi.314: device 12-14 10:15:17
        has("伊藤さんを車いすに移動してください", "伊藤さんを車椅子に移乗してください");
        has("荷物をストレッチャーに移動します", "荷物をストレッチャーに移動します");
        //magi.354: how many help, before or after the places (device magi.345 12-16 15:08)
        has("古田さんを三人でベッドに移動します。", "古田さんを三人でベッドに移乗します");
        has("伊藤さんを二人介助でストレッチャーに移動します", "伊藤さんを二人介助でストレッチャーに移乗します");
        has("田中さんを車いすからベッドに三名介助で移動します", "田中さんを車椅子からベッドに三名介助で移乗します");
        has("荷物を三人でベッドに移動します", "荷物を三人でベッドに移動します");
        has("古田さんを三人で食堂に移動します", "古田さんを三人で食堂に移動します");
        has("二人で移動を行います。", "二人で移動を行います");
        has("鈴木さんを私室にお戻しして", "私室にお戻し");
        has("鈴木さんを教室に送ってください", "教室");
        has("鈴木さんにお疲れしてと言う", "お疲れ");
        has("鈴木さんを、教室にお連れして", "居室");
        has("鈴木さんを教室へお連れして", "居室へ");
        has("鈴木さんを教室にお連れしました", "居室");
        has("鈴木さんを京にお連れして", "京に");
        has("鈴木さんをきにお連れして", "きに");
        has("鈴木さんを、隣の教室にお連れしてください", "隣の教室");
        has("鈴木さんを教室にお連れしてフルタさんを京室にお連れします", "居室にお連れしてフルタさんを居室");
        has("鈴木さんを教室へ行かせました", "教室へ");
        has("鈴木さんを駅へお連れしました", "駅へ");
        has("鈴木さんを部屋へお戻ししました", "部屋へお戻し");
        //Source 24 (device magi.162): the part said twice, both fixed, nothing removed
        eq("もう眠いので鈴木さんを居室にお連れしてください。もう眠いので鈴木さんを居室にお連れしてベッドで寝てもらってください。",
                JaCareAsrFix.fix("もう眠いので鈴木さんを今日室にお連れしてください。もう眠いので鈴木さんを教室にお連れしてベッドで寝てもらってください。"));
        eq("もう眠いので、鈴木さんを居室にお連れして下さい。", JaCareAsrFix.fix("もう眠いので、鈴木さんを教室に遅れして下さい。"));
        //kept: right words, the old rules
        eq("トイレのロック解除をしてください", JaCareAsrFix.fix("トイレのロック解除をしてください"));
        eq("体に異常をきたしました", JaCareAsrFix.fix("体に異常をきたしました"));
        eq("おむつ交換の介助をお願いします", JaCareAsrFix.fix("おむつ交換の解除をお願いします"));   //magi.210: now fixed (settings test 12-09)
        eq("歩行介助をして食堂まで行きます", JaCareAsrFix.fix("歩行解除をして食堂まで行きます"));
        eq("食事の介助をお願いします", JaCareAsrFix.fix("食事の解除をお願いします"));
        eq("車椅子を介助してお風呂に連れてってください", JaCareAsrFix.fix("車椅子を解除してお風呂に連れてってください"));
        eq("その後、古田さんをベッドから車椅子に移乗します。", NameHints.fix(JaCareAsrFix.fix("その後、フルタさんをベッドから車椅子に移乗します。"), ""));
        //the log entries
        java.util.List<String> ch = new java.util.ArrayList<>();
        CareFrameFix.fix("鈴木さんを教室に遅れして", ch);
        eq("[frame_place 教室->居室, frame_act 遅れ->お連れ]", ch.toString());
        ch.clear();
        CareFrameFix.fix("鈴木さんを居室にお連れして", ch);
        eq("[]", ch.toString());
        //magi.278: grooming context
        eq("洗面台前にお連れし、整容を行っていただこう。化粧水は顔につけます。", CareFrameFix.fix("洗面台前におつるし、静養を行っていただこう。化粧水は顔につけます。", null));
        eq("ゆっくり静養してください。", CareFrameFix.fix("ゆっくり静養してください。", null));
        if (failures > 0) { System.out.println(failures + " FAILED"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
