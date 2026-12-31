package nie.translator.rtranslator.jane;

import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Collections;

/** Plain Java, run by the release workflow: the unit of a number, and a lost "do not" (setting safetyCheck). The sentences are made up;
 *  the right ones are translations of a public model. */
public class SafetyCheckTest {
    private static int failures = 0;

    private static void check(boolean ok, String what) {
        System.out.println((ok ? "ok   " : "FAIL ") + what);
        if (!ok) failures++;
    }

    private static final String[][] UNIT_WRONG = {
            {"脈拍は64回/分です。", "नाडी 64 मिनेट हो।"},
            {"薬を2錠飲んでください。", "औषधि 2 मिलिलिटर खानुहोस्।"},
            {"薬を2錠飲んでください。", "औषधि 2 दिन खानुहोस्।"},
            {"インスリンを4単位打ちました。", "4 एमएल इन्सुलिन लगाएँ।"},
            {"薬を5mg飲みました。", "औषधि 5 एमएल खाएँ।"},
            {"薬を5mg飲みました。", "औषधि 5 ग्राम खाएँ।"},
            {"熱が38.5度あります。", "ज्वरो 38.5 प्रतिशत छ।"},
            {"8時間おきに薬を飲ませてください。", "8 बजे औषधि खुवाउनुहोस्।"},
            {"8時に薬を飲ませてください。", "8 घण्टा औषधि खुवाउनुहोस्।"},
            {"30分後に来ます。", "30 घण्टापछि आउँछु।"},
            {"3日間続けてください。", "3 हप्ता जारी राख्नुहोस्।"},
            {"水を200ml飲みました。", "पानी 200 लिटर खाएँ।"},
            {"点滴は1分に20滴です。", "स्लाइन 20 मिनेटमा 1 थोपा हो।"},
            {"脈拍は64回/分です。", "Mạch là 64 phút."},
            {"薬を2錠飲んでください。", "Hãy uống thuốc 2 ngày."},
            {"インスリンを4単位打ちました。", "Đã tiêm 4 ml insulin."},
            {"薬を5mg飲みました。", "Đã uống 5 ml thuốc."},
            {"8時間おきに薬を飲ませてください。", "Hãy cho uống thuốc lúc 8 giờ."},
            {"熱が38.5度あります。", "Sốt 38,5%."},
            {"水を200ml飲みました。", "Đã uống 200 lít nước."},
            {"औषधि 2 चक्की खानुहोस्।", "薬を2回飲んでください。"},
            {"8 घण्टामा औषधि दिनुहोस्।", "8時に薬をあげてください。"},
            {"नाडी प्रति मिनेट 64 पटक छ।", "脈拍は64分です。"},
            {"5 एमजी औषधि खाएँ।", "薬を5ml飲みました。"},
            {"Uống 2 viên thuốc.", "薬を2日飲んでください。"},
            {"Tiêm 4 đơn vị insulin.", "インスリンを4ml打ちます。"},
            {"1日3回、2錠ずつ飲みます。", "चक्कीहरू दिनमा 3 पटक, 2 पटक मात्र सेवन गर्नुहोस्।"},
    };
    private static final String[][] UNIT_RIGHT = {
            {"脈拍は64回/分です。", "नाडी प्रति मिनेट 64 पटक छ।"},
            {"1月5日に来ます。", "Tôi sẽ đến ngày 5 tháng 1."},
            {"10時30分に来てください。", "10:30 बजे आउनुहोस्।"},
            {"10時30分に来てください。", "Hãy đến lúc 10 giờ 30 phút."},
            {"1日1回飲みます。", "दिनको 1 पटक खान्छु।"},
            {"熱が38.5度あります。", "Sốt 38,5 độ."},
            {"脈拍は64回/分です。", "Mạch 64 lần/phút."},
            {"薬を2錠ください。", "औषधि दुई चक्की दिनुहोस्।"},
            {"8時間おきに飲ませてください。", "Hãy cho uống mỗi 8 giờ."},
            {"2度目です。", "दोस्रो पटक हो।"},
            {"水を200cc飲みました。", "२०० मिलिलिटर पानी"},
            {"3回、3錠ずつ", "3 पटक, 3-3 चक्की"},
            {"週2回", "Hai lần một tuần"},
            {"薬を2錠飲んでください。", "2 वटा औषधि सेवन गर्नुहोस्।"},
            {"薬を2錠飲んでください。", "Hãy uống 2 viên thuốc."},
            {"痛み止めを6時間おきに1錠飲ませてください。", "कृपया चक्की र दुखाइ कम गर्ने औषधि हरेक 6 घण्टामा एकवटा दिनुहोस्।"},
            {"痛み止めを6時間おきに1錠飲ませてください。", "Hãy cho bạn uống 1 viên thuốc giảm đau mỗi 6 giờ một lần."},
            {"インスリンを4単位打ちました。", "मैले 4 एकाइ इन्सुलिन सुई लगाएँ।"},
            {"インスリンを4単位打ちました。", "Tôi đã tiêm 4 đơn vị insulin."},
            {"血糖値が250です。インスリンを6単位お願いします。", "रक्तशर्करा 250 छ। इन्सुलिन 6 एकाइ कृपया दिनुहोला।"},
            {"血糖値が250です。インスリンを6単位お願いします。", "Lượng đường trong máu là 250. Vui lòng cho tôi 6 đơn vị insulin."},
            {"薬を5mg飲みました。", "मैले 5 मिलीग्राम औषधि लिएँ।"},
            {"薬を5mg飲みました。", "Tôi đã uống 5mg thuốc."},
            {"0.5mgの錠剤を2錠飲ませてください。", "0.5 मिलीग्रामका दुईवटा चक्कीहरू खुवाउनुहोस्।"},
            {"0.5mgの錠剤を2錠飲ませてください。", "Hãy cho bạn uống 2 viên nén 0,5mg."},
            {"熱が38.5度あります。", "मेरो ज्वरो 38.5 डिग्री छ।"},
            {"熱が38.5度あります。", "Sốt 38,5 độ."},
            {"体温は36度8分です。", "शरीरको तापक्रम 36.8 डिग्री छ।"},
            {"体温は36度8分です。", "Thân nhiệt là 36,8 độ."},
            {"点滴は1分に20滴です。", "सलाइन प्रति मिनेट 20 थोपा हुन्छ।"},
            {"点滴は1分に20滴です。", "Liều truyền dịch là 20 giọt mỗi phút."},
            {"8時間おきに薬を飲ませてください。", "हरेक 8 घण्टामा एकपटक सेवाग्राहीलाई औषधि दिनुहोस्।"},
            {"8時間おきに薬を飲ませてください。", "Hãy cho người được chăm sóc uống thuốc mỗi 8 tiếng một lần."},
            {"1日3回、2錠ずつ飲みます。", "Mỗi ngày uống 3 lần, mỗi lần 2 viên."},
            {"水を200ml飲みました。", "मैले 200 मिलीलिटर पानी पिएँ।"},
            {"水を200ml飲みました。", "Tôi đã uống 200ml nước."},
            {"目薬を2滴さしてください。", "कृपया दुई थोपा आँखाको औषधि हाल्नुहोस्।"},
            {"目薬を2滴さしてください。", "Hãy nhỏ 2 giọt thuốc nhỏ mắt."},
            {"朝5mg、夜10mgです。", "बिहान 5 मिलीग्राम, राति 10 मिलीग्राम हो।"},
            {"朝5mg、夜10mgです。", "5mg vào buổi sáng, 10mg vào buổi tối."},
            {"尿は300mlでした。", "पिसाब 300 मिलीलिटर थियो।"},
            {"尿は300mlでした。", "Lượng nước tiểu là 300ml."},
            {"2時間ごとに体の向きを変えてください。", "हरेक 2 घण्टामा शरीरको दिशा बदल्नुहोस्।"},
            {"2時間ごとに体の向きを変えてください。", "Hãy xoay người lại mỗi 2 tiếng một lần."},
            {"औषधि २ चक्की खानुहोस्।", "薬2錠飲んでください。"},
            {"औषधि दुई चक्की दिनको तीन पटक खानुहोस्।", "薬を2錠1日3回服用してください。"},
            {"आठ घण्टाको फरकमा औषधि दिनुहोस्।", "８時間おきに薬を飲ませてください。"},
            {"Uống 2 viên thuốc.", "薬を2錠飲んでください。"},
            {"Uống hai viên, ngày ba lần.", "１日３回、２錠ずつ飲んでください。"},
            {"Bà uống 200 ml nước.", "彼女は水を200ml飲みました。"},
            {"Uống thuốc 5 mg.", "5mgの薬を飲んでください。"},
    };
    private static final String[][] NOT_LOST = {
            {"ja", "vi", "利用者さんに薬を飲ませないでください。", "Hãy cho người được chăm sóc uống thuốc."},
            {"ja", "vi", "一人で立たないで。", "Hãy đứng một mình."},
            {"ja", "vi", "まだ薬を飲んでいません。", "Đã uống thuốc rồi."},
            {"ja", "vi", "水を飲ませてはいけません。", "Hãy cho uống nước."},
            {"vi", "ja", "Đừng cho uống thuốc.", "薬を飲ませてください。"},
            {"vi", "ja", "Vẫn chưa uống thuốc.", "もう薬を飲みました。"},
            {"vi", "ja", "Không được cho uống nước.", "水を飲ませてください。"},
            // spoken: no question mark. An answer (not yet), a question told as a fact, and a second sentence that lost its "not"
            {"vi", "ja", "dạ vẫn chưa ạ", "もう飲みましたか。"},
            {"vi", "ja", "bác uống thuốc chưa", "薬を飲みました。"},
            {"vi", "ja", "Con quên chưa khóa xe lăn", "車椅子に鍵をかけました。"},
            {"vi", "ja", "Cháu quên chưa cho bà uống thuốc, đừng đánh thức bà", "薬を飲ませるのを忘れました。起こしてください。"},
            {"ja", "vi", "一錠しか飲んでいません。ご飯は食べていません。", "Tôi chỉ uống một viên. Tôi đã ăn cơm."},
            // need not, told as "has to"
            {"vi", "ja", "bác khỏi cần dậy", "起き上がる必要があります。"},
            {"vi", "ja", "Hôm nay bà không cần tắm.", "今日はお風呂に入る必要があります。"},
            {"ja", "vi", "今日はお風呂に入らなくてもいいです。", "Hôm nay bác tắm đi ạ."},
    };
    private static final String[][] NOT_KEPT = {
            {"ja", "vi", "うがい薬は飲み込まないで、吐き出してください。", "Hãy nhổ nước súc miệng ra thay vì nuốt vào."},
            {"ja", "vi", "利用者さんに薬を飲ませないでください。", "Đừng cho người được chăm sóc uống thuốc."},
            {"ja", "vi", "すみません、遅くなりました。", "Xin lỗi, tôi đến muộn."},
            {"ja", "vi", "お変わりありませんか？", "Mọi việc vẫn bình thường chứ ạ?"},
            {"vi", "ja", "Bà uống thuốc chưa ạ?", "薬は飲みましたか？"},
            {"vi", "ja", "Đừng lo.", "安心してください。"},
            {"vi", "ja", "Đừng cho uống nước.", "水は控えてください。"},
            {"vi", "ja", "Đừng đứng dậy.", "立つな。"},
            {"vi", "ja", "bác uống thuốc chưa", "お薬は飲みましたか。"},
            {"vi", "ja", "Con quên chưa khóa xe lăn", "車椅子のロックを忘れました。"},
            {"vi", "ja", "Cháu quên mất chưa cho bà uống thuốc", "薬を飲ませるのを忘れていました。"},
            {"vi", "ja", "bà ăn cơm chưa ạ", "おばあさん、ご飯は食べましたか"},
            {"vi", "ja", "bây giờ uống nước được chưa", "今、水を飲んでもいい？"},
            {"ja", "vi", "薬は一錠しか飲んでいません。", "Tôi chỉ uống một viên thuốc."},
            {"vi", "ja", "không cần vội đâu ạ", "ゆっくりどうぞ。"},
            {"vi", "ja", "không cần phải lo", "安心してください。"},
            {"vi", "ja", "Bác không cần dậy.", "起きる必要はありません。"},
            {"ja", "vi", "急がなくていいですよ。", "Cứ từ từ thôi ạ."},
            {"ja", "vi", "起きなくていいです。", "Bác khỏi dậy ạ."},
    };

    public static void main(String[] args) throws Exception {
        for (String[] p : UNIT_WRONG) check(UnitCheck.wrong(p[0], p[1]) != null, "found: " + p[0] + " -> " + p[1]);
        for (String[] p : UNIT_RIGHT) check(UnitCheck.wrong(p[0], p[1]) == null, "right: " + p[0] + " -> " + p[1]);
        for (String[] p : NOT_LOST) check("not".equals(SafetyCheck.wrong(p[0], p[1], p[2], p[3])), "not lost: " + p[2] + " -> " + p[3]);
        for (String[] p : NOT_KEPT) check(SafetyCheck.wrong(p[0], p[1], p[2], p[3]) == null, "nothing wrong: " + p[2] + " -> " + p[3]);
        // the built-in phrases are right: none may be marked
        for (String file : new String[]{"phrases_ja_vi.tsv", "phrases_builtin.tsv"}) {
            int marked = 0, n = 0;
            boolean vi = file.contains("vi");
            for (String line : Files.readAllLines(Paths.get("app/src/main/assets/jane/" + file))) {
                String[] p = line.split("\t");
                if (line.startsWith("#") || p.length < 2) continue;
                n++;
                if (UnitCheck.wrong(p[0], p[1]) != null || UnitCheck.wrong(p[1], p[0]) != null
                        || vi && (SafetyCheck.wrong("ja", "vi", p[0], p[1]) != null || SafetyCheck.wrong("vi", "ja", p[1], p[0]) != null)) { marked++; System.out.println(line); }
            }
            check(n > 500 && marked == 0, file + ": " + marked + " of " + n + " marked");
        }
        // Nepali: a serious fault of the validator, so PLaMo translates again; nothing with the setting off
        String src = "脈拍は64回/分です。", out = "नाडी 64 मिनेट हो।";
        check(TranslationValidator.hardCount(TranslationValidator.validateJaToNe(src, out, Collections.emptyList())) == 1, "a serious fault");
        System.setProperty("jane.safetyCheck", "false");
        check(TranslationValidator.hardCount(TranslationValidator.validateJaToNe(src, out, Collections.emptyList())) == 0, "setting off: as before");
        check(SafetyCheck.wrong("ja", "vi", "一人で立たないで。", "Hãy đứng một mình.") == null, "setting off: ja -> vi as before");
        if (failures > 0) { System.out.println(failures + " failure(s)"); System.exit(1); }
        System.out.println("ALL PASSED");
    }
}
