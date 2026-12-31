package nie.translator.rtranslator.jane;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * vi->ja 翻訳の直前の前処理。PLaMo が読みちがえる決まった言い方だけを、同じ意味で正しく訳せる書き方に直す
 * （画面に出る原文は変えない）。いまの本番の翻訳モデルで測った結果（自作の文、2026-12-23）:
 * - 曜日: thứ ba（火曜）を水曜、thứ tư（水曜）を木曜、thứ năm（木曜）を金曜と訳す（18 文で正解 2 文）。大文字の
 *   thứ Ba なら 18 文とも正解。「3 番目」の thứ ba（lần thứ ba, mũi thứ ba）を大文字にすると逆にまちがえるので、
 *   前後の語で曜日と分かるときだけ直す
 * - 〜時〜分前: 2 giờ kém 10 を 2時40分・10時25分などと訳す（12 文で正解 0 文）。1 giờ 50 なら 12 文とも正解
 * - キロ: hai cân を「2.5ポンド」「2つの体重計」、3 ký を「3900語」と訳す（24 文で正解 12 文）。kg なら 12 文とも正解
 * - 数の言葉（11 以上）: chín mươi tám（98）を 80、một nghìn rưỡi（1500）を 15000 と訳す（22 文で正解 15 文）。数字なら
 *   22 文とも正解。1〜10 は単独では直さない（năm は「年」、ba は「お父さん」でもあるため）
 * - まだ〜しないで: khoan nuốt đã（まだ飲み込まないで）を「ゆっくり飲み込んで」と、khoan uống thuốc を「お薬を飲んで」と訳す
 *   （24 文で正解 3 文）。đừng … lúc này なら 12 文とも正解
 * - 測った値（直したあとに書いた 16 文で 7 -> 16 文。2026-12-24 測定）: Sáng 130/80 を「80年8月13日の朝」と訳す -> Sáng đo được 130/80、
 *   36,4 を「36時45分」-> 36,4 độ、Dưới 90 thì を「90歳未満は」-> Nếu dưới 90 thì
 * - 朝・昼・夜や食前・食後で言う量: thuốc sáng 1, tối 1 を「午前1時と午後1時」と訳す -> sáng 1 viên, tối 1 viên。単位を最後にだけ言うときは
 *   前の数にも付ける。Sáng 12, tối 10 đơn vị insulin を「12日の朝」と訳す -> Buổi sáng tiêm 12 đơn vị, buổi tối tiêm 10 đơn vị insulin
 * - 並べた曜日と、動詞や「nếu, chắc」のあとの曜日: Thứ hai, thứ tư, thứ sáu tập vật lý trị liệu を「第2、第3、第4金曜日は理学療法です」、Con gái bà về thứ ba を
 *   「娘さんは3番目です」と訳す -> thứ Hai, thứ Tư, thứ Sáu / về thứ Ba。thứ hai tư sáu、thứ 3-5-7 も開く。giai đoạn thứ hai và thứ ba（第2・第3段階）、
 *   câu hỏi thứ hai, thứ tư、nút giao thứ ba、lấy / mua thứ ba（3つ目）、về thứ ba trong cuộc đua（3位）は直さない
 * - あさって: Mốt có khách を「流行」、Sáng mốt を「朝早く」と訳す -> ngày mốt（用語「あさって」が付く）。Mai là ngày nghỉ lễ を「5月は祝日」-> Ngày mai là …
 *   （Mai là đầu bếp は人の名前、mốt mới は流行なので直さない）
 * - 1 けたずつ言う番号: gọi một một chín を「一に九を呼ぶ」と訳す -> gọi 119、phòng hai không bảy -> phòng 207
 * 迷う形（hai trăm hai = 202 か 220、hai mươi mấy = 20 いくつ、32 より小さい Sáng 25 = 日付）は語のまま残す。
 */
public final class ViNormalizer {
    private ViNormalizer() {}

    private static final Map<String, Integer> DIGIT = new HashMap<>();
    private static final Map<String, Long> SCALE = new HashMap<>();
    private static final Map<String, String> WEEKDAY = new HashMap<>();
    static {
        String[][] d = {{"không", "0"}, {"một", "1"}, {"mốt", "1"}, {"hai", "2"}, {"ba", "3"}, {"bốn", "4"}, {"tư", "4"}, {"năm", "5"}, {"lăm", "5"},
                {"nhăm", "5"}, {"sáu", "6"}, {"bảy", "7"}, {"bẩy", "7"}, {"tám", "8"}, {"chín", "9"}};
        for (String[] x : d) DIGIT.put(x[0], Integer.valueOf(x[1]));
        SCALE.put("nghìn", 1000L); SCALE.put("ngàn", 1000L); SCALE.put("triệu", 1000000L); SCALE.put("tỷ", 1000000000L); SCALE.put("tỉ", 1000000000L);
        String[][] w = {{"hai", "Hai"}, {"ba", "Ba"}, {"tư", "Tư"}, {"năm", "Năm"}, {"sáu", "Sáu"}, {"bảy", "Bảy"}, {"bẩy", "Bảy"},
                {"2", "Hai"}, {"3", "Ba"}, {"4", "Tư"}, {"5", "Năm"}, {"6", "Sáu"}, {"7", "Bảy"}};
        for (String[] x : w) WEEKDAY.put(x[0], x[1]);
    }
    // the word before thứ ba when it is a weekday (vào thứ ba, sáng thứ ba, nghỉ thứ ba); any other word before it: the third of something
    private static final Set<String> BEFORE_WEEKDAY = new HashSet<>(Arrays.asList("vào", "hôm", "sáng", "trưa", "chiều", "tối", "đêm", "khuya", "mỗi", "đến", "tới",
            "từ", "và", "hoặc", "hay", "là", "nghỉ", "trực", "làm", "trước", "sau", "cả", "qua", "khoảng", "đúng", "ngay", "nay", "mai", "cuối", "hẹn", "khám", "tắm", "シフト"));
    // verbs and links that are never counted: con về thứ ba, họp thứ tư, chuyển sang thứ năm; not chuyến đi thứ ba (the third trip), lấy / mua thứ ba (the third one)
    private static final Set<String> BEFORE_DAY = new HashSet<>(Arrays.asList("về", "gặp", "bận", "rảnh", "họp", "sang", "dời", "đổi", "chuyển", "hoãn", "giao", "gửi", "nhận", "trả", "đi", "để", "đón", "giặt", "phơi", "ủi", "nấu", "dọn", "lau", "tưới", "gội", "chụp", "mổ"));
    // links and adverbs, whatever stands before them: nếu thứ tư mưa, 8 giờ rưỡi thứ hai
    private static final Set<String> LINK_DAY = new HashSet<>(Arrays.asList("thì", "nên", "nhưng", "mà", "vì", "nếu", "chắc", "riêng", "trừ", "nhằm", "trúng", "hết", "tận", "rưỡi"));
    private static final Set<String> MAKES_NOUN = new HashSet<>(Arrays.asList("chuyến", "cuộc", "buổi", "lần", "đợt", "sự", "việc", "lượt", "kỳ", "môn", "năm", "trường", "lớp", "khóa", "khoá", "bài", "tiết", "giờ", "bên", "người", "cái", "món", "ca", "đường", "lối", "bước", "ảnh", "tấm", "bức", "hình", "điểm", "nút", "sửa", "thay", "trao", "biến", "phiên", "địa", "ngày", "tuần"));
    // two words that say it: lọc máu thứ ba, chạy thận thứ hai, xuất viện thứ sáu, về nhà thứ bảy
    private static final Set<String> BEFORE_DAY_PAIR = new HashSet<>(Arrays.asList("lấy máu", "lọc máu", "thử máu", "chạy thận", "xuất viện", "nhập viện", "ra viện", "vào viện", "về nhà", "ở nhà", "giao hàng", "nhận hàng",
            "đặt lịch", "đổi lịch", "dời lịch", "xem lịch", "dời lại", "hẹn lại", "đổi lại", "lùi lại", "dời lên", "đổi lên", "lùi xuống", "gặp nhau", "bắt đầu", "tổ chức", "phát lương", "lãnh lương", "nhận lương", "trả lương"));
    private static final Pattern RACE = Patterns.of("(?i)(?<!\\p{L})(?:đua|giải|đích|huy chương|vô địch|chung kết|thi đấu|cuộc thi|về nhất|về nhì|vận động viên|đội|hạng|xếp|cuộc chạy|(?:trong|toàn|của) (?:lớp|trường|khối|nhóm|tổ|cuộc|danh sách|quốc))(?!\\p{L})");   // về thứ ba: he came third
    private static final Pattern FIRST_LAST = Patterns.of("(?i)(?<!\\p{L})(?:thứ nhất|đầu tiên|(?<=\\p{L} )cuối cùng|hạng nhất)(?!\\p{L})");   // Bác đi đầu tiên, em đi thứ hai
    // chỉ thứ sáu mới có bác sĩ, phải thứ năm mới xong; not chỉ thứ ba cho tôi (show me the third)
    private static final Set<String> ONLY_THEN = new HashSet<>(Arrays.asList("mới", "thôi", "có", "là", "làm", "nghỉ"));
    // Nếu thứ ba không có thì lấy thứ tư: the third and the fourth thing
    private static final Pattern A_THING = Patterns.of("(?i)(?<!\\p{L})(?:nếu|không có) (?:[^.!?\\n]{0,40}\\s)?(?:lấy|chọn|dùng|mua) (?:cái )?thứ ");
    // Vì thứ hai đắt hơn, Chỉ thứ ba là đúng, Đi thứ hai rồi rẽ phải: things that are compared, chosen, passed; not thứ ba đông / rảnh hơn (a day)
    private static final Pattern A_THING_AFTER = Patterns.of("(?:(?:rất|lại|thì|cũng|trông|có vẻ) )?(?:đắt|mắc|rẻ|to|lớn|nhỏ|bé|đẹp|xấu|ngon|dở|dài|ngắn|nặng|nhẹ|mềm|cứng|bền|hợp|vừa|mới|cũ|sạch|tốt|chắc|êm|ấm|rộng|chật|cao|thấp|dễ|khó)(?: \\p{L}+)? hơn"
            + "|(?:là|mới) (?:đúng|sai|của|cái|(?:tốt|đẹp|rẻ|hợp|ngon) nhất)|rồi (?:rẽ|quẹo|đi thẳng|(?:lên|xuống)(?! (?:quê|chơi|thăm|gặp)))|(?:ở )?(?:bên|tay) (?:trái|phải)|(?:tính )?từ (?:trái|phải|trên|dưới|cửa|ngoài)");
    private static final Set<String> BETTER_DAY = new HashSet<>(Arrays.asList("chắc", "nếu"));   // Chắc thứ ba tốt hơn: Tuesday
    private static final Set<String> MEETS = new HashSet<>(Arrays.asList("gặp", "đón", "thăm", "hẹn"));   // hẹn gặp chị thứ tư
    // told in a row they are counted too: ngón thứ ba, thứ năm bị tê (the third and the fifth finger)
    private static final Set<String> IN_ORDER = new HashSet<>(Arrays.asList("dòng", "hàng", "trang", "chương", "phần", "mục", "bài", "đoạn", "ghế", "tủ", "ngăn", "kệ", "dãy", "cửa", "chiếc", "vòng", "hiệp", "trận", "đời", "hệ", "cột", "ô", "nút", "ly", "cốc",
            "chén", "tô", "bát", "hộp", "gói", "ống", "chai", "vợ", "chồng", "vị", "trí", "giải", "loại", "cách", "do", "ngón", "răng", "đốt", "xương", "buổi", "cuộc", "chuyến", "đợt", "lượt", "kỳ", "quyển", "cuốn", "tờ", "bức", "tấm", "món", "điểm"));
    private static final Set<String> JOINS = new HashSet<>(Arrays.asList("và", "với", "hoặc", "hay", "rồi"));
    // a word that is counted: lần thứ ba này is still the third time
    private static final Set<String> COUNTED = new HashSet<>(Arrays.asList("lần", "người", "đứa", "con", "trai", "gái", "cháu", "ngày", "tháng", "tuần", "tầng", "mũi",
            "liều", "viên", "cái", "phòng", "giường", "bữa", "ca", "bước", "điều", "câu", "số", "đứng", "xếp", "hạng"));
    private static final Set<String> AFTER_WEEKDAY = new HashSet<>(Arrays.asList("tuần", "hàng", "hằng"));
    private static final Set<String> KILO = new HashSet<>(Arrays.asList("cân", "ký", "kí"));
    private static final BigDecimal HALF = new BigDecimal("0.5");
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);
    // a number before one of these counts it: tháng hai lần (twice a month) is not February
    private static final Set<String> AMOUNT = new HashSet<>(Arrays.asList("lần", "viên", "ngày", "buổi", "tuần", "kỳ", "tiếng", "giờ", "phút", "người", "cái", "đồng", "yên",
            "nghìn", "ngàn", "triệu", "trăm", "mươi", "kg", "cân", "ký", "lít", "hôm", "bữa", "lượt"));

    private static final Set<String> FIVE_OF = new HashSet<>(Arrays.asList("ngày", "hôm", "tuần", "tiếng", "phút", "lần", "viên"));
    private static final Set<String> YEAR = new HashSet<>(Arrays.asList("một", "mỗi", "cả", "hằng", "hàng", "những", "các", "vài", "mấy", "nhiều", "từng", "cuối", "đầu", "giữa", "quanh", "trọn", "suốt", "thứ"));
    private static final Set<String> PERIOD = new HashSet<>(Arrays.asList("ngày", "hôm", "tuần", "tháng", "tiếng", "giờ"));
    // cứ 2 ngày, mỗi 2 ngày are read right; trong 2 ngày, được 2 ngày is how long it took
    private static final Set<String> NOT_EVERY = new HashSet<>(Arrays.asList("cứ", "mỗi", "cách", "trong", "suốt", "được", "thứ", "ngày", "mới", "hơn", "gần", "sau",
            "khoảng", "tận", "tới", "đã", "còn", "hết", "mất", "đợi", "chờ", "ở", "nằm", "nghỉ", "sốt", "đau", "ốm", "ho"));
    private static final Set<String> NOT_BETWEEN = new HashSet<>(Arrays.asList("nay", "qua", "rồi", "trước", "sau", "nữa", "tới", "liền", "liên", "tôi", "chỉ", "mới", "đã", "chưa", "không", "có", "trong", "lần"));
    private static final Set<String> NOT_PER_DAY = new HashSet<>(Arrays.asList("mỗi", "một", "hằng", "hàng", "trong", "mấy", "cả", "nhiều", "vài", "các", "những", "ban", "nửa", "từng", "cách",
            "là", "vào", "hôm", "đến", "tới", "từ", "qua", "sau", "trước", "đúng", "cùng", "theo", "đầu", "cuối"));   // hôm nay là ngày uống 2 viên: that day
    private static final Set<String> PER_DAY_VERB = new HashSet<>(Arrays.asList("uống", "bôi", "tiêm", "nhỏ", "đo", "xịt", "ăn", "thay", "tắm", "súc", "đánh", "rửa", "dán", "xoa", "đi", "tập"));
    private static final Set<String> PER_DAY = new HashSet<>(Arrays.asList("lần", "viên", "bữa", "buổi", "cữ", "gói"));

    private static final Set<String> PERSON = new HashSet<>(Arrays.asList("em", "tôi", "cháu", "bác", "chị", "anh", "con", "mình", "ông", "bà", "cô", "chú", "chúng", "tớ", "trời"));
    private static final Set<String> BEFORE_TOMORROW = new HashSet<>(Arrays.asList("hẹn", "đến", "tới", "từ", "và", "nếu", "tối", "để"));
    private static final Set<String> AFTER_TOMORROW = new HashSet<>(Arrays.asList("đi", "làm", "nghỉ", "về", "có", "phải", "được", "không", "mấy", "ai", "ca", "khám", "lại", "sẽ", "nhớ", "gặp", "cụ", "còn", "mới", "nội", "siêu", "xét", "chụp", "mổ", "phẫu",
            "tiêm", "truyền", "uống", "ăn", "nhịn", "cắt", "thay", "tắm", "gội", "họp", "trực", "tăng", "nhận", "lãnh", "đổi", "chuyển", "xuất", "nhập", "tái", "gọi", "mua", "mang", "đưa", "đón", "nộp", "trả", "dọn", "giặt"));
    private static final Set<String> PART_OF_DAY = new HashSet<>(Arrays.asList("sáng", "trưa", "chiều", "tối", "đêm", "khuya"));
    // Mai là thứ tư, Mai là sinh nhật bà; Mai là đầu bếp, chủ nhà, sinh viên, lễ tân, thứ ba trong nhà: a name
    private static final Pattern A_DAY = Patterns.of("(?:thứ (?:hai|ba|tư|năm|sáu|bảy|bẩy|mấy|[2-7])(?! (?:trong|của|từ))|chủ nhật|ngày|sinh nhật|(?:đầu|cuối) (?:tuần|tháng|năm)|mùng|mồng|rằm|tết|giỗ|hạn|lễ(?! tân))(?!\\p{L}).*");
    private static final Set<String> DONE = new HashSet<>(Arrays.asList("rồi", "chưa", "xong"));   // never said of tomorrow
    // khoan ngủ đã: not yet; khoan răng, khoan tường: to drill. Only before a verb of daily life
    private static final Set<String> NOT_YET_VERB = new HashSet<>(Arrays.asList("ăn", "uống", "ngủ", "nuốt", "đứng", "ngồi", "nằm", "dậy", "đi", "về", "ra", "vào", "lên", "xuống", "tháo", "cởi", "mặc",
            "mở", "đóng", "tắt", "bật", "bấm", "nhấn", "gọi", "nói", "làm", "dùng", "lấy", "bỏ", "vứt", "rút", "gỡ", "thay", "tắm", "rửa", "cử", "động", "di", "xoay", "nhai", "thở", "buông", "thả",
            "cho", "đưa", "chạy", "bước", "tiêm", "bôi", "gửi", "ký", "mua", "trả", "dọn", "sờ", "chạm", "gãi", "súc", "đánh", "bế", "đỡ", "nhổ", "ho", "xì", "đeo", "xuất", "nhập"));
    private static final Set<String> NOT_YET_END = new HashSet<>(Arrays.asList("đã", "vội", "nhé", "nha", "nghe", "nghen", "ạ", "nhá", "để", "đợi", "chờ", "kẻo", "vì", "rồi", "mà", "nếu", "khi", "trước"));
    private static final Set<String> DRILLED = new HashSet<>(Arrays.asList("tường", "gỗ", "răng", "bê", "đá", "sắt", "đất", "lỗ", "ván", "xương", "giếng"));
    private static final Set<String> HOLDER = new HashSet<>(Arrays.asList("bác", "ông", "bà", "cụ", "anh", "chị", "em", "cháu", "con", "cô", "chú", "bạn", "mẹ", "bố", "hãy", "thì", "nên"));
    private static final Pattern YESTERDAY_TODAY = Patterns.of("(?<!\\p{L})(?:[Hh]ôm qua|[Tt]ối qua|[Đđ]êm qua|[Hh]ôm nay)(?!\\p{L})");
    private static final Set<String> NOT_TOMORROW = new HashSet<>(Arrays.asList("mốt", "kia", "sau", "mối", "táng", "ơi", "hoa", "cây", "mỉa", "nay", "sáng", "trưa", "chiều", "đêm", "ngày", "khuya", "sớm", "phô", "phó", "pho", "ban", "sương", "cành"));
    private static final Set<String> POLITE_END = new HashSet<>(Arrays.asList("", "nhé", "nha", "nhá", "ạ"));
    private static final Set<String> LINK = new HashSet<>(Arrays.asList("thì", "nhưng", "vì", "mà", "cứ"));

    /** The vi->ja hook: normalised unless -Djane.viWords=false, the raw text on any failure. */
    public static String forViJa(String t) {
        if (t == null || !Boolean.parseBoolean(System.getProperty("jane.viWords", "true"))) return t;
        return normalize(ViAmounts.toDigits(ViStops.restore(t)));
    }

    /** Never throws: on any failure the text comes back as it was. */
    public static String normalize(String text) { return MagiText.pick("viin", () -> normalizeJava(text), text); }

    private static String normalizeJava(String text) {
        if (text == null || text.isEmpty()) return text;
        try {
            String nfc = Normalizer.normalize(text, Normalizer.Form.NFC), t = ViNames.read(ViCapitals.restore(nfc), ViNormalizer::read);
            return t.equals(nfc) ? text : t;
        } catch (RuntimeException e) {
            return text;
        }
    }

    private static String read(String t) {
        return clockDigits(readings(new Run(ViRequests.rewrite(SourceWords.vi(everyOther(oneByOne(birthYear(toldNumber(heardTens(ViStops.restore(t))))))))).result()));
    }

    // thứ hai tư sáu, thứ 3-5-7 (Monday, Wednesday, Friday; Tuesday, Thursday, Saturday). ngày hai tư sáu is the 24th, ba năm bảy tháng is three years and seven months
    private static final String AND_DAY = "(?:\\s*[,/-]\\s*|\\s+(?:và\\s+)?)";
    private static final Pattern EVERY_OTHER = any("(?<!\\p{L})(?:(thứ) (?:(?:hai|2)" + AND_DAY + "(?:tư|4)" + AND_DAY + "(sáu|6)|(?:ba|3)" + AND_DAY + "(?:năm|5)" + AND_DAY + "(?:bảy|bẩy|7))"
            + "|(?<=(?:lịch|các ngày|chạy thận|lọc thận|lọc máu|lịch tập|lịch tắm|lịch là|tập là|tắm là|học|tập|tắm|làm) )(?:hai" + AND_DAY + "tư" + AND_DAY + "(sáu)|ba" + AND_DAY + "năm" + AND_DAY + "(?:bảy|bẩy))"
            + "|(?<=(?:lịch|ca)[^.!?\\n]{0,24} là )(?:hai" + AND_DAY + "tư" + AND_DAY + "(sáu)|ba" + AND_DAY + "năm" + AND_DAY + "(?:bảy|bẩy)))"
            + "(?![\\p{L}0-9:/%]|[.,][0-9]| (?:lăm|nhăm|mốt|tư|tháng|ngày|năm|tuần (?!này|sau|tới)|giờ|phút|người|lần|viên|tuổi|mươi|trăm|nghìn|ngàn|triệu|cái|lít|kg|cân|ký))");

    private static String everyOther(String t) {
        return EVERY_OTHER.matcher(t).replaceAll(m -> (m.group(1) != null && Character.isUpperCase(m.group(1).charAt(0)) ? "T" : "t") + (m.group(2) != null || m.group(3) != null || m.group(4) != null ? "hứ hai, thứ tư, thứ sáu" : "hứ ba, thứ năm, thứ bảy"));
    }

    private static Pattern any(String p) { return Patterns.of(p, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE); }
    private static final String A_DIGIT = "(?:không|một|hai|ba|bốn|tư|năm|sáu|bảy|bẩy|tám|chín)";
    private static final Pattern ONE_BY_ONE = any("(?<!\\p{L})(?:phòng|giường|số|gọi|bấm|điện thoại|điện|nhà) " + A_DIGIT + "(?!\\p{L})(?: " + A_DIGIT + "(?!\\p{L})){2,10}+(?! (?:mươi|mốt|lăm|trăm|nghìn|ngàn|triệu|tỷ|tỉ|chục|linh|lẻ|rưỡi|ai|người|bóng|chút|lần|ngày|phút|giờ|tiếng|giây|tuần|tháng|năm|tuổi|viên|gói|ống|ly|cốc|cái|chiếc|con|độ|kg|ký|cân|lít|ml|mét|đồng|yên|bước|tầng)(?!\\p{L}))(?!(?<=không) có(?!\\p{L}))");
    private static final Set<String> EMERGENCY = new HashSet<>(Arrays.asList("110", "113", "114", "115", "119"));

    private static final Pattern BIRTH_YEAR = any("(?<=(?<!\\p{L})năm )một chín (hai|ba|bốn|năm|sáu|bảy|bẩy|tám|chín)(?: (mươi))?(?: (một|mốt|hai|ba|bốn|tư|lăm|nhăm|sáu|bảy|bẩy|tám|chín))?(?!\\p{L})");

    private static final Pattern SURELY_YEAR = any("(?<!\\p{L})(?:sinh|tháng (?:\\d{1,2}|mười(?: một| hai)?|" + A_DIGIT + ")) năm $");
    /** năm is the digit five here: after another digit or số, or in a sentence that tells a number (số điện thoại là năm một chín …) */
    private static final Pattern FIVE = any("(?<!\\p{L})(?:(?:" + A_DIGIT + "|mốt|lăm|nhăm|\\d+|số) |(?:điện thoại|số (?:phòng|máy|nhà|hồ sơ|thẻ|bảo hiểm|tài khoản)|phòng số|gọi|bấm)(?!\\p{L})[^.,!?;\\n]*(?<!\\p{L}))năm $");
    private static final Pattern MORE_DIGITS = any("^ (?:" + A_DIGIT + "|mốt|lăm|nhăm|\\d)(?!\\p{L})");

    /** sinh năm một chín ba lăm -> sinh năm 1935: said without "hundred" the year came out as 1955, một chín bốn hai as 1924.
     *  Not in a telephone number: không chín năm một chín ba hai bốn sáu became "không chín năm 1932 bốn sáu" (magi.526) */
    private static String birthYear(String t) {
        return BIRTH_YEAR.matcher(t).replaceAll(m -> m.group(2) == null && m.group(3) == null || !yearAt(t.substring(0, m.start()), t.substring(m.end())) ? m.group()
                : "19" + DIGIT.get(m.group(1).toLowerCase(Locale.ROOT)) + (m.group(3) == null ? 0 : DIGIT.get(m.group(3).toLowerCase(Locale.ROOT))));
    }

    private static boolean yearAt(String before, String after) {
        return SURELY_YEAR.matcher(before).find() || !FIVE.matcher(before).find() && !MORE_DIGITS.matcher(after).find();
    }

    /** digits up to a word that counts something: … một hai ba, chín giờ tối: the hour is no part of the number */
    private static final String TOLD_MORE = "(?: " + A_DIGIT + "(?!\\p{L})){0,14}+(?! (?:mươi|mốt|lăm|trăm|nghìn|ngàn|triệu|rưỡi|giờ|phút|giây|tiếng|ngày|tuần|tháng|tuổi|lần|người|viên|bữa|bà|ông|cô|chú|bác|cái|con)(?!\\p{L}))";
    private static final String TOLD = A_DIGIT + "(?!\\p{L})" + TOLD_MORE;
    private static final Pattern TOLD_NUMBER = any("(?<!\\p{L})((?:điện thoại|số (?:máy|phòng|nhà|hồ sơ|thẻ|bảo hiểm|tài khoản)|phòng số)(?!\\p{L})[^.,!?;\\n0-9]{0,30}? là |gọi [^.,!?;\\n0-9]{0,30}?(?<!\\p{L})số )("
            + TOLD + "(?:, " + A_DIGIT + "(?= " + A_DIGIT + "(?!\\p{L}))" + TOLD_MORE + ")*+)");

    // a speech model writes hai mươi mốt as "hai mười một", mười lăm as "mười năm" (ten years). Not Thứ Ba mười giờ, tháng hai mười ngày,
    // Ba mười giờ về (father comes home at ten), năm mười phút (five or ten minutes)
    // Anh Hai mười phút nữa tới, Chú Ba, Ba mười phút nữa về: people named after their place in the family, father
    private static final String NAMED_BY_ORDER = "(?<!(?:anh|chị|chú|cô|bác|dì|cậu|mợ|thím|dượng|ông|bà|em) )(?!ba mười (?:phút|ngày|tiếng) nữa(?: (?:là|thì|sẽ|mới))? (?:về|đến|tới|đi|qua|sang|gọi|ra|vào|lên|xuống|làm|xong)(?!\\p{L}))";
    // ba bảy chín mười hai lăm hai bảy: digits read one by one (a phone number), chín mười hai is not 92
    private static final Pattern TENS = any("(?<!\\p{L})(?<!(?:thứ|tháng|chủ|số) )(?<!(?:không|một|hai|ba|bốn|lăm|sáu|bảy|bẩy|tám|chín) )" + NAMED_BY_ORDER + "((?:hai|ba|bốn|sáu|bảy|bẩy|tám|chín)|(?<=trăm )năm) mười(?!\\p{L})(?! giờ| rưỡi)|(?<!\\p{L})(?<!(?:thứ|tháng) )(hai) mười(?= giờ)");
    private static final Pattern TENS_ONE = any("(?<=(?<!\\p{L})(?:hai|ba|bốn|năm|sáu|bảy|bẩy|tám|chín) mươi )một(?!\\p{L})(?! (?:trăm|nghìn|ngàn|triệu|chút|ít|lần nữa))");
    private static final Pattern TENS_FIVE = any("(?<=(?<!\\p{L})m[ưu][ờơ]i )năm(?= (?:phút|giây|độ|phẩy|trên(?= (?:\\d|một|hai|ba|bốn|năm|sáu|bảy|bẩy|tám|chín|mười)(?!\\p{L}))|mi ?-?li|ml|mg|cc|gam|gram|viên|giọt|đơn vị|phần trăm|tuổi|mét|xen ?-?ti|cm|km|ki ?-?lô|ký|kí|cân|nghìn|ngàn|triệu|người"
            + "|tháng (?:một|hai|ba|tư|năm|sáu|bảy|tám|chín|mười|chạp|giêng|này|sau|tới|\\d))(?!\\p{L}))|(?<=(?<!\\p{L})ngày (?:hai )?m[ưu][ờơ]i )năm(?!\\p{L})");

    // năm hai nghìn không trăm năm is the year 2005, not "the year 2000, a year"; not hai nghìn không trăm năm mươi (2050)
    private static final Pattern YEAR_OH_FIVE = any("(?<!\\p{L})((?:một|hai) (?:nghìn|ngàn) không trăm) năm(?!\\p{L})(?! (?:m[ưu][ờơ]i|lăm|nhăm|mốt)(?!\\p{L}))");
    // sinh năm một nghìn chín trăm bốn mươi năm: 1945 (a speech model writes năm for lăm)
    private static final Pattern YEAR_TENS_FIVE = any("(?<!\\p{L})(năm (?:một|hai) (?:nghìn|ngàn) (?:không|tám|chín) trăm (?:(?:hai|ba|bốn|năm|sáu|bảy|bẩy|tám|chín) )?m[ưu][ờơ]i) năm(?!\\p{L})");

    private static String heardTens(String t) {
        String out = YEAR_OH_FIVE.matcher(t).replaceAll("$1 lẻ năm");
        out = YEAR_TENS_FIVE.matcher(out).replaceAll("$1 lăm");
        t = out;
        out = TENS.matcher(t).replaceAll(m -> (m.group(1) != null ? m.group(1) : m.group(2)) + " mươi");
        out = TENS_FIVE.matcher(out).replaceAll("lăm");
        if (!out.equals(t)) out = TENS_ONE.matcher(out).replaceAll("mốt");
        return FIVE_OR_TEN.matcher(out).replaceAll("5-10");
    }

    // đợi năm mười phút: read as 50 minutes
    private static final Pattern FIVE_OR_TEN = any("(?<!\\p{L})(?<!(?:trăm|mươi|mười|tháng|giờ|thứ|mỗi|một|hàng|cả|trong|tầng|lầu|phòng|số|giường|nhóm|khu|bàn|lớp|đầu|cuối|hết|suốt|từng|nửa) )năm mười(?= (?:phút|giây|ngày|bước|cái|người|lần)(?!\\p{L}))");
    // bảy giờ 15 phút was read as 15 o'clock; uống nửa viên thuốc ngủ lúc chín giờ tối as 11 p.m. (9 giờ tối is read right)
    private static final Pattern CLOCK_WORD = any("(?<![\\p{L}\\d])(?<!(?:mười|mươi|trăm) )(một|hai|ba|bốn|năm|sáu|bảy|bẩy|tám|chín|mười một|mười hai|mười) giờ(?= \\d{1,2} phút(?!\\p{L})| (?:sáng|trưa|chiều|tối|đêm|khuya)(?!\\p{L}))");

    private static String clockDigits(String t) {
        return CLOCK_WORD.matcher(t).replaceAll(m -> {
            String[] w = m.group(1).toLowerCase(Locale.ROOT).split(" ");
            return (w[0].equals("mười") ? 10 + (w.length > 1 ? DIGIT.get(w[1]) : 0) : DIGIT.get(w[0])) + " giờ";
        });
    }

    /** Số điện thoại của em là không chín không, một hai ba bốn -> là 090-1234: digits after "is", which came out as other digits (0238678), a room 103 as "13 rooms" */
    private static String toldNumber(String t) {
        return TOLD_NUMBER.matcher(t).replaceAll(m -> {
            String said = m.group(2), tail = "";
            if (said.split(" ").length < 3) return Matcher.quoteReplacement(m.group());
            if (said.endsWith(" không") && t.substring(m.end()).matches("\\s*\\?.*")) {   // … là một không ba không?: a question
                tail = " không";
                said = said.substring(0, said.length() - tail.length());
            }
            StringBuilder b = new StringBuilder();
            for (String w : said.toLowerCase(Locale.ROOT).split("(?<=,) | ")) b.append(DIGIT.get(w.replace(",", ""))).append(w.endsWith(",") ? "-" : "");
            return Matcher.quoteReplacement(m.group(1) + b + tail);
        });
    }

    private static final Pattern GOING = any("(?<!\\p{L})(?:về|đến|tới|sang|vào|qua|lên|xuống|ra) $");

    /** gọi một một chín -> gọi 119, phòng hai không ba -> phòng 203: digits said one by one (119 was read as a quarter past nine). phòng một hai ba: three rooms, or more */
    private static String oneByOne(String t) {
        Matcher m = ONE_BY_ONE.matcher(t);
        StringBuilder b = new StringBuilder();
        int from = 0;
        while (m.find()) {
            String[] w = m.group().split(" ");
            StringBuilder d = new StringBuilder();
            int end = m.end(), i = w.length;
            while (i > 1 && DIGIT.containsKey(w[i - 1].toLowerCase(Locale.ROOT))) d.insert(0, DIGIT.get(w[--i].toLowerCase(Locale.ROOT)));
            if (w[w.length - 1].equals("không") && !d.toString().equals("110") && t.substring(end).matches("\\s*(?:\\?.*|$)")) {   // phòng hai một không?: a question
                d.setLength(d.length() - 1);
                end -= " không".length();
            }
            if (w[w.length - 1].equals("năm") && !w[w.length - 2].equals("không") && !EMERGENCY.contains(d.toString()) && !GOING.matcher(t.substring(0, m.start())).find()) continue;   // ở phòng ba năm năm rồi: for five years
            boolean rising = true;
            for (int k = 1; k < d.length(); k++) rising &= d.charAt(k) == d.charAt(k - 1) + 1;
            if (d.length() < 3 || rising || d.indexOf("0") < 0 && !EMERGENCY.contains(d.toString()) && !w[0].equalsIgnoreCase("phòng")) continue;
            b.append(t, from, m.start()).append(String.join(" ", Arrays.copyOf(w, i))).append(' ').append(d);
            from = end;
        }
        return b.append(t, from, t.length()).toString();
    }

    // Sáng 130/80 was read as a date, buổi trưa 165 as 16:50, sáng nay 60, chiều 80 as hours: "measured" keeps a reading a number. Up to 31 it may be the day of the month
    private static final String A_READING = " (?=(?:(?:3[2-9]|[4-9][0-9]|[1-9][0-9]{2})(?:/[0-9]{2,3})?|[0-9]{1,2}[.,][0-9])(?![0-9:%/]|[.,][0-9])(?:\\s*(?:$|[.,;!?…])| (?:thôi|rồi|mà|ạ|đấy|đó|còn|với|xuống|lên)(?!\\p{L})))";
    private static final Pattern READING = any("(?<!\\p{L})((?:sáng|trưa|chiều|tối|đêm|khuya)(?: (?:hôm )?(?:nay|qua))?)" + A_READING), READING_NOW = any("(?<!\\p{L})((?:bây giờ|giờ|hiện tại|hiện giờ))" + A_READING);
    private static final Pattern READ_THING = any("(?:mạch|nhịp tim|huyết áp|đường huyết|oxy|oxi|spo2|sốt|nhiệt độ|cân nặng|nặng|đo)(?!\\p{L})");
    // 36,4 in the afternoon was read as 36:45, 37 rưỡi as half past 37: a body temperature whose degree is not said
    private static final Pattern BODY = any("(?<![0-9.,:/-]|\\p{L})((?:3[5-9]|4[0-2])[.,][0-9])(?![0-9%])(?=\\s*(?:$|[.,;!?…](?![0-9])| (?:thôi|rồi|mà|ạ|đấy|đó|nhé|thì|là|trở|và|còn|xuống|lên|đến|tới)(?!\\p{L})))");
    private static final Pattern BODY_HALF = any("(?<![0-9.,:/-]|\\p{L})(3[5-9]|4[0-2]) rưỡi(?!\\p{L})(?! (?:kg|ký|kí|cân|lít|tuổi|phút|tiếng|giờ|mét|phân|tháng|năm|ngày|triệu|nghìn|ngàn|phần)(?!\\p{L}))");
    private static final Pattern NO_BODY = any("(?:kg|ký|kí|cân|nặng|đường huyết|lít|giá|tiền|đồng|yên|tuổi|điểm|size|cỡ|phần trăm)(?!\\p{L})|%");

    // Trên 37,5 độ thì báo em was read as "when it is 37.5", Dưới 90 thì as "under ninety years old": with nếu both are a limit
    private static final Pattern LIMIT = any("(^|[.!?…,]\\s+)(trên|dưới|hơn|quá) (?=[0-9][0-9.,/]*(?: (?:độ|%|kg|ml|mg|lần|phút))? thì(?!\\p{L}))");

    // Oxy 40,5 is no fever; sáng 40, tối 50 khách: one of them is counted, so all are
    private static final Pattern NO_FEVER = any("(?<!\\p{L})(?:mạch|nhịp tim|huyết áp|oxy|oxi|spo2) (?:[^.,;!?]{0,15} )?(?:3[5-9]|4[0-2])(?:[.,][0-9]| rưỡi)");
    private static final Pattern OTHER_UNIT = any("(?<!\\p{L})(?:sáng|trưa|chiều|tối|đêm|khuya)(?: (?:hôm )?(?:nay|qua))? [0-9]+ (?!(?:thôi|rồi|mà|ạ|đấy|đó|nhé|còn|với|xuống|lên|và|thì|là|độ|bây|giờ|hiện)(?!\\p{L}))\\p{L}");

    private static final String TIME_OF_DAY = "(?<!\\p{L})(?:(?:buổi )?(?:sáng|trưa|chiều|tối|đêm)|(?:trước|sau)(?: khi)? (?:ăn|ngủ))(?: uống)? ", TAKEN = "(?:viên|đơn vị|gói|muỗng|thìa|ml|mg|giọt|lần|người|ly|cốc|bát|chén|ống|liều|giờ|phút|độ)";
    private static final Pattern BY_TIME = any(TIME_OF_DAY + "([0-9]+|một|hai|ba|bốn|năm|sáu|bảy|tám|chín|mười)(?: (" + TAKEN + "))?(?!\\p{L}|[0-9:/%]|[.,][0-9])");
    private static final Pattern AND = any("\\s*(?:[,;]| và)?\\s*"), MEDICINE = any("(?<!\\p{L})(?:thuốc|uống)(?!\\p{L})"), DRINK = any("(?<!\\p{L})(?:nước|sữa|trà|cà phê|siro|si rô|bột|gói|canh|cháo|rượu|bia)(?!\\p{L})");
    private static final Pattern CLOCK = any("giờ|phút"), DOSE_UNIT = any("(?<!\\p{L})(?:viên|đơn vị|gói|muỗng|thìa|ml|mg|giọt|ống|liều)(?!\\p{L})");
    private static final Pattern NOT_AT_NIGHT = any("^((?:buổi )?(?:sáng|trưa|chiều|tối)) (?=\\p{L}*[0-9]*\\p{L}* (?:viên|gói|lần|đơn vị|ml)(?!\\p{L})[^.!?]*(?:sáng|trưa|chiều|tối)(?: thì)? không uống)");
    /** Sáng 12 đơn vị, tối 10 đơn vị insulin was read as the morning of the 12th */
    private static final Pattern UNITS_AT = any("(?<!\\p{L})(?:buổi )?(sáng|trưa|chiều|tối)(?= [0-9]+ đơn vị(?!\\p{L}))"), INSULIN = any("(?<!\\p{L})insulin(?!\\p{L})"), INJECT = any("(?<!\\p{L})(?:tiêm|chích)(?!\\p{L})");

    /**
     * Amounts told by the time of the day: Thuốc uống sáng 2, tối 1 was read as twice in the morning -> sáng 2 viên, tối 1 viên. When only the last has its unit, the others get it
     * (Insulin sáng 10, tối 8 đơn vị was read as "at ten in the morning"). Sáng 2 viên, tối không uống was read as "took it in the evening" -> Sáng uống 2 viên.
     */
    private static String amounts(String t) {
        t = NOT_AT_NIGHT.matcher(t).replaceAll("$1 uống ");
        StringBuilder b = new StringBuilder();
        int from = 0;
        Matcher m = BY_TIME.matcher(t);
        for (boolean more = m.find(); more; ) {
            java.util.List<int[]> run = new java.util.ArrayList<>();
            String unit = null;
            boolean few = true;
            int end = m.start();
            while (more && (run.isEmpty() || AND.matcher(t.substring(end, m.start())).matches())) {
                unit = m.group(2);
                run.add(new int[]{m.start(1), m.end(1), unit == null ? 0 : 1});
                few &= unit == null && m.group(1).toLowerCase(Locale.ROOT).matches("[1-4]|một|hai|ba|bốn");
                end = m.end();
                more = m.find();
            }
            if (run.size() < 2 || (unit == null ? !(few && MEDICINE.matcher(t).find() && !DRINK.matcher(t).find()) : CLOCK.matcher(unit).matches() && DOSE_UNIT.matcher(t.substring(end)).find())) continue;   // Sáng 12, chiều 3 giờ tiêm 10 đơn vị: is the twelve an hour?
            for (int[] r : run) {
                String n = t.substring(r[0], r[1]), d = DIGIT.containsKey(n.toLowerCase(Locale.ROOT)) ? DIGIT.get(n.toLowerCase(Locale.ROOT)).toString() : n.equalsIgnoreCase("mười") ? "10" : n;
                b.append(t, from, r[0]).append(d.compareTo("4") > 0 || d.length() > 1 ? d : n).append(r[2] == 1 ? "" : " " + (unit == null ? "viên" : unit));   // tám đơn vị was read as 88 units a day
                from = r[1];
            }
        }
        String verb = INSULIN.matcher(t).find() && !INJECT.matcher(t).find() ? " tiêm" : "";
        return UNITS_AT.matcher(b.append(t, from, t.length())).replaceAll(r -> (Character.isUpperCase(r.group().charAt(0)) ? "Buổi " : "buổi ") + r.group(1).toLowerCase(Locale.ROOT) + verb);
    }

    private static String readings(String t) {
        t = amounts(t);
        if (!NO_BODY.matcher(t).find() && !NO_FEVER.matcher(t).find()) t = BODY.matcher(BODY_HALF.matcher(t).replaceAll("$1,5 độ")).replaceAll("$1 độ");
        Matcher l = LIMIT.matcher(t);
        if (l.find()) t = t.substring(0, l.end(1)) + (Character.isUpperCase(l.group(2).charAt(0)) ? "Nếu " : "nếu ") + l.group(2).toLowerCase(Locale.ROOT) + t.substring(l.end(2));
        Matcher m = READING.matcher(t);
        if (!m.find() || OTHER_UNIT.matcher(t).find()) return t;
        boolean named = READ_THING.matcher(t.substring(0, m.start())).find(), now = READING_NOW.matcher(t).find();
        if (named && !now && !m.find()) return t;
        t = m.replaceAll("$1 đo được ");
        return now ? READING_NOW.matcher(t).replaceAll("$1 đo được ") : t;
    }

    /** One text split into words, with the words that are written anew. */
    private static final class Run {
        final String s;
        final List<int[]> spans = new ArrayList<>();
        final String[] tok;        // the words in lower case
        final boolean[] joined;    // joined[k]: only white space between word k-1 and word k
        final String[] repl;       // the replacement of words k..runEnd[k]
        final int[] runEnd;
        private int runTo = -1, ordinalTo = -1;    // up to this word: weekdays told in a row; the second, the third … told in a row
        final int w;
        int next;                  // the word after the number that number() has read

        Run(String s) {
            this.s = s;
            int n = s.length();
            for (int i = 0; i < n; ) {
                if (!Character.isLetterOrDigit(s.charAt(i))) { i++; continue; }
                int j = i;   // 38,5 and 1.000 stay one word
                while (j < n && (Character.isLetterOrDigit(s.charAt(j)) || ((s.charAt(j) == '.' || s.charAt(j) == ',') && j + 1 < n && digit(s.charAt(j - 1)) && digit(s.charAt(j + 1))))) j++;
                spans.add(new int[]{i, j});
                i = j;
            }
            w = spans.size();
            tok = new String[w]; joined = new boolean[w]; repl = new String[w]; runEnd = new int[w];
            for (int k = 0; k < w; k++) {
                tok[k] = s.substring(spans.get(k)[0], spans.get(k)[1]).toLowerCase(Locale.ROOT);
                joined[k] = k > 0 && s.substring(spans.get(k - 1)[1], spans.get(k)[0]).trim().isEmpty();
            }
        }

        static boolean digit(char c) { return c >= '0' && c <= '9'; }

        /** word k when it follows word k-1 with only white space between, "" otherwise */
        String at(int k) { return k > 0 && k < w && joined[k] ? tok[k] : ""; }

        /** the word before word k, "" when k starts the text or follows a punctuation mark */
        String before(int k) { return k > 0 && joined[k] ? tok[k - 1] : ""; }

        void put(int from, int to, String text) {
            boolean upper = Character.isUpperCase(s.charAt(spans.get(from)[0]));
            repl[from] = upper ? text.substring(0, 1).toUpperCase(Locale.ROOT) + text.substring(1) : text;
            runEnd[from] = to;
        }

        String result() {
            boolean pressure = s.toLowerCase(Locale.ROOT).contains("huyết áp");
            for (int k = 0; k < w; k++) {
                if (weekday(k) || half(k) || date(k) || spoken(k) || perDay(k) || tomorrow(k) || today(k) || yesterday(k) || notYet(k)) { k = runEnd[k]; continue; }
                BigDecimal v = number(k);
                if (v == null) continue;
                int e = next;   // the word after the number
                if (clock(k, v, e) || kilo(k, v, e) || degrees(k, v, e) || share(k, v, e) || (pressure && pressure(k, v, e)) || every(k, v, e) || tabletHalf(k, v, e) || tablets(k, v, e) || dose(k, v, e)) { k = runEnd[k]; continue; }
                if (since(k, v, e)) { k = e + 1; continue; }
                // năm is also "year": trong năm ngày (five days) is read as 56 hours a day, trong 5 ngày is read right
                if (tok[k].equals("năm") && e == k + 1 && FIVE_OF.contains(at(e)) && !YEAR.contains(before(k)) && !counts(before(k))) { put(k, k, "5"); continue; }
                // one to ten, and a million and more (tám mươi triệu, một ngàn tỷ), are read right as words
                boolean misread = (v.scale() > 0 || (v.compareTo(BigDecimal.TEN) > 0 && v.compareTo(MILLION) < 0)) && !SCALE.containsKey(at(e));
                if (misread && !digit(tok[k].charAt(0))) put(k, e - 1, v.toPlainString().replace('.', ','));
                k = e - 1;
            }
            StringBuilder b = new StringBuilder(s.length());
            int from = 0;
            for (int k = 0; k < w; k++) if (repl[k] != null) {
                b.append(s, from, spans.get(k)[0]).append(repl[k]);
                from = spans.get(runEnd[k])[1];
                k = runEnd[k];
            }
            return from == 0 && b.length() == 0 ? s : b.append(s, from, s.length()).toString();
        }

        /** vào thứ ba -> vào thứ Ba; lần thứ ba, a "thứ ba," or "thứ ba là" of a list (first, second, third) stay */
        boolean weekday(int k) {
            if (!tok[k].equals("thứ") || k + 1 >= w || !joined[k + 1]) return false;
            String day = WEEKDAY.get(tok[k + 1]);
            if (day == null) return false;
            String before = before(k), after = at(k + 2);
            boolean listed = before.isEmpty();   // the first word of a sentence, or after a comma
            if (before.equals("ngày") && (before(k - 1).equals("vào") && !after.equals("sau") || before(k - 1).equals("các") || before(k - 1).equals("những"))) before = "vào";   // vào ngày thứ ba, các ngày thứ hai, thứ tư
            if (listed && (s.contains("thứ nhất") || s.contains("Thứ nhất"))) return false;
            if (k < runTo) return day(k, day);
            if (before.equals("nếu") && A_THING.matcher(s).find()) return false;
            // con về thứ hai trong lớp, chị là thứ ba trong nhà: a rank, not the day
            if (after.equals("trong") && Arrays.asList("nhà", "gia", "lớp", "trường", "nhóm", "đội", "tổ", "khối", "số", "danh", "các", "hàng", "cuộc", "giải").contains(at(k + 3))) return false;
            // ca trực thứ hai trong tuần, lần tắm thứ hai trong tuần này: the second shift, bath of the week
            if (after.equals("trong") && (at(k + 3).equals("tuần") || at(k + 3).equals("tháng")) && MAKES_NOUN.contains(before(k - 1))) return false;
            // đêm thứ ba ở viện, ngày thứ sáu sau mổ: the third night in hospital, the sixth day after the operation
            if ((before.equals("đêm") || before.equals("ngày")) && inHospital(after, at(k + 3))) return false;
            if (k < ordinalTo) return false;
            // Nhưng thứ hai là tốn tiền: secondly; vì thứ hai là ngày lễ: Monday. Để thứ ba ở đây: the third thing; Ai đi thứ hai? may ask for the order
            if (LINK.contains(before) && after.equals("là") && !A_DAY.matcher(rest(k + 3)).matches()) return false;
            if (before.equals("để") && Arrays.asList("ở", "lại", "xuống", "lên", "vào", "ra", "trên", "dưới", "trong").contains(after) || before.equals("đi") && before(k - 1).equals("ai")) return false;
            boolean thing = A_THING_AFTER.matcher(rest(k + 2)).lookingAt() && (!BEFORE_DAY.contains(before) || before.equals("đi")) && !(before.equals("phải") && after.equals("mới")) && !(BETTER_DAY.contains(before) && after.equals("tốt"));
            boolean verb = !FIRST_LAST.matcher(s).find() && !thing && (LINK_DAY.contains(before) || before.equals("xong") && after.isEmpty() || !MAKES_NOUN.contains(before(k - 1)) && (BEFORE_DAY.contains(before) && !(before.equals("về") && RACE.matcher(s).find())
                    || (before.equals("chỉ") && !before(k - 1).equals("địa") || before.equals("phải")) && (ONLY_THEN.contains(after) || PERSON.contains(after)) || before.equals("phải") && (before(k - 1).equals("không") || before(k - 1).equals("có"))
                    || before.equals("học") && (PERSON.contains(before(k - 1)) || before(k - 1).equals("đi")) || PERSON.contains(before) && MEETS.contains(before(k - 1)))
                    || k > 1 && joined[k - 1] && BEFORE_DAY_PAIR.contains(tok[k - 2] + " " + before) && !MAKES_NOUN.contains(before(k - 2)));
            // thứ hai, thứ tư, thứ sáu: read as "the second, the third, the sixth". After another word (giai đoạn thứ hai, thứ ba) only days that do not follow each other
            int last = run(k);
            if (last > k) {
                if (!listed && (COUNTED.contains(before) || !verb && !BEFORE_WEEKDAY.contains(before) && (IN_ORDER.contains(before) || !apart(k, last) || last - k < 4 && !(PERSON.contains(before) && before(k - 1).equals("cho"))))) { ordinalTo = last + 1; return false; }
                runTo = last + 1;
                return day(k, day);
            }
            if (sunday(k + 2) && !listed && !BEFORE_WEEKDAY.contains(before)) return false;   // Không phải thứ bảy, chủ nhật cơ is read right as it is
            // "Thứ ba, ..." and "Và thứ ba, ..." go through a list (third); after another weekday "và thứ tư," is Wednesday
            int end = spans.get(k + 1)[1];
            boolean comma = end < s.length() && (s.charAt(end) == ',' || s.charAt(end) == ':');
            boolean paired = JOINS.contains(before) && k >= 3 && repl[k - 3] != null && runEnd[k - 3] == k - 2;
            if (comma && (listed || before.equals("và")) && !paired) return false;
            // //magi.432 thứ hai và thứ ba (second and third): after và only when the word before và was a weekday too
            if (before.equals("và") && !paired) return false;
            // //magi.432 "Thứ hai là ..." opens a list (secondly), not Monday
            if (listed && after.equals("là")) return false;
            if (COUNTED.contains(before)) return false;
            // after another word only with "of the week": lần nỗ lực thứ ba này is the third attempt
            boolean clock = before.equals("giờ") && k > 1 && (digit(tok[k - 2].charAt(0)) || DIGIT.containsKey(tok[k - 2]) || tok[k - 2].equals("mười")) && !after.equals("của");   // 9 giờ thứ ba, not giờ thứ ba
            boolean dated = after.equals("ngày") && !at(k + 3).isEmpty() && digit(at(k + 3).charAt(0));   // thứ ba ngày 4
            if (!listed && !paired && !verb && !clock && !dated && !BEFORE_WEEKDAY.contains(before) && !AFTER_WEEKDAY.contains(after)) return false;
            return day(k, day);
        }

        private boolean inHospital(String a, String b) {
            return a.equals("ở") && (b.equals("viện") || b.equals("bệnh")) || (a.equals("nằm") || a.equals("nhập")) && b.equals("viện")
                    || a.equals("sau") && Arrays.asList("mổ", "khi", "phẫu", "sinh").contains(b) || a.equals("kể") && b.equals("từ");
        }

        /** the text from word k on, in small letters */
        private String rest(int k) {
            return k < w ? s.substring(spans.get(k)[0]).toLowerCase(Locale.ROOT) : "";
        }

        private boolean day(int k, String day) {
            put(k, k + 1, "thứ " + day);
            return true;
        }

        /** "chủ nhật" at word k, after a comma, và or nothing */
        private boolean sunday(int k) {
            if (k < w && JOINS.contains(tok[k])) k++;
            return k + 1 < w && tok[k].equals("chủ") && tok[k + 1].equals("nhật") && s.substring(spans.get(k - 1)[1], spans.get(k)[0]).trim().length() < 2;
        }

        /** the last "thứ" of a run of weekdays that starts at k (thứ hai, thứ tư và thứ sáu; also without commas), k when it stands alone */
        private int run(int k) {
            int last = k;
            for (int j = k; ; ) {
                int n = j + 2;
                if (n >= w) return last;
                String gap = s.substring(spans.get(j + 1)[1], spans.get(n)[0]).trim();
                if (!gap.isEmpty() && !gap.equals(",") && !gap.equals("-") && !gap.equals("/")) return last;
                if (JOINS.contains(tok[n]) && n + 1 < w && joined[n + 1]) n++;
                if (!tok[n].equals("thứ") || n + 1 >= w || !joined[n + 1] || !WEEKDAY.containsKey(tok[n + 1])) return last;
                last = j = n;
            }
        }

        /** no two of the days of a run follow each other: thứ ba, thứ năm */
        private boolean apart(int k, int last) {
            for (int j = k, day = 0; j <= last; j++) {
                if (!tok[j].equals("thứ")) continue;
                int d = digit(tok[j + 1].charAt(0)) ? tok[j + 1].charAt(0) - '0' : DIGIT.get(tok[j + 1]);
                if (day > 0 && d - day < 2) return false;
                day = d;
            }
            return true;
        }

        /** nửa tiếng -> 30 phút, nửa cân -> 0,5 kg (hôm kia, ngày mốt ...: {@link FixedTerms}) */
        boolean half(int k) {
            if (k + 1 >= w || !joined[k + 1]) return false;
            String a = tok[k], b = tok[k + 1], t = null;
            if (a.equals("nửa") && (b.equals("tiếng") || (b.equals("giờ") && !Arrays.asList("sáng", "đêm", "chiều").contains(at(k + 2))))) t = "30 phút";
            else if (a.equals("nửa") && KILO.contains(b)) t = "0,5 kg";   // a scale is cái cân
            if (t == null) return false;
            put(k, k + 1, t);
            return true;
        }

        /** 2 giờ kém 10 -> 1 giờ 50 (southern: 2 giờ thiếu 10) */
        boolean clock(int k, BigDecimal v, int e) {
            if (!at(e).equals("giờ") || !(at(e + 1).equals("kém") || at(e + 1).equals("thiếu")) || at(e + 2).isEmpty()) return false;
            BigDecimal m = number(e + 2);
            if (m == null || v.scale() > 0 || m.scale() > 0) return false;
            int h = v.intValue(), x = m.intValue(), end = next - 1;
            if (h < 1 || h > 24 || x < 1 || x > 59) return false;
            // //magi.432 kém một khắc / một chút / một tí: a quarter or a little before, not minutes
            if (Arrays.asList("khắc", "chút", "tí").contains(at(next))) return false;
            if (at(end + 1).equals("phút")) end++;
            put(k, end, (h == 1 ? 12 : h - 1) + " giờ " + (60 - x));
            return true;
        }

        /** hai cân rưỡi -> 2,5 kg, 48 ký -> 48 kg; cân nặng, cân lại (to weigh) stay */
        boolean kilo(int k, BigDecimal v, int e) {
            if (at(e).equals("lạng")) { put(k, e, v.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + " g"); return true; }
            // cân bằng, cân đối, cân xứng, cân nhắc are words of their own (không cân xứng: not in proportion)
            if (v.signum() == 0 || !KILO.contains(at(e)) || Arrays.asList("nặng", "đo", "lại", "thử", "điện", "bằng", "tên", "hiệu", "vào", "đối", "xứng", "nhắc", "túc", "sinh").contains(at(e + 1))) return false;
            int end = e;
            if (Arrays.asList("lô", "gam", "gram").contains(at(e + 1))) end++;   // ký lô
            if (at(end + 1).equals("rưỡi")) { v = v.add(HALF); end++; }
            put(k, end, v.toPlainString().replace('.', ',') + " kg");
            return true;
        }

        /** ba mươi tám độ hai -> 38,2 độ, 38 độ rưỡi -> 38,5 độ */
        boolean degrees(int k, BigDecimal v, int e) {
            if (!at(e).equals("độ") || v.scale() > 0 || v.intValue() < 30 || v.intValue() > 43) return false;
            String d = at(e + 1);
            Integer x = d.equals("rưỡi") ? Integer.valueOf(5) : d.length() == 1 && digit(d.charAt(0)) ? Integer.valueOf(d) : DIGIT.get(d);
            if (x == null || AMOUNT.contains(at(e + 2))) return false;   // 38 độ hai lần: twice
            // //magi.432 39 độ hai đêm liền: two nights (only here; AMOUNT is also date()'s)
            if (Arrays.asList("đêm", "hôm", "sáng", "tối", "bữa").contains(at(e + 2))) return false;
            put(k, e + 1, v.toPlainString() + "," + x + " độ");
            return true;
        }

        /** ba phần tư -> 3/4 */
        boolean share(int k, BigDecimal v, int e) {
            if (!at(e).equals("phần") || v.scale() > 0 || v.intValue() >= 10) return false;
            String d = at(e + 1);
            Integer x = d.length() == 1 && digit(d.charAt(0)) ? Integer.valueOf(d) : d.equals("mười") ? Integer.valueOf(10) : DIGIT.get(d);
            if (x == null || x <= v.intValue()) return false;
            put(k, e + 1, v.toPlainString() + "/" + x);
            return true;
        }

        /** huyết áp một trăm bốn mươi trên chín mươi -> 140/90 */
        boolean pressure(int k, BigDecimal v, int e) {
            if (!at(e).equals("trên") || v.scale() > 0 || v.intValue() < 60 || v.intValue() > 260) return false;
            BigDecimal low = at(e + 1).isEmpty() ? null : number(e + 1);
            if (low == null || low.scale() > 0 || low.intValue() < 30 || low.compareTo(v) >= 0) return false;
            put(k, next - 1, v.toPlainString() + "/" + low.toPlainString());
            return true;
        }

        /** the number of a day or a month at word k: 1..max, next = the word after it; 0 when there is none */
        int small(int k, int max) {
            BigDecimal v = at(k).isEmpty() ? null : number(k);
            return v == null || v.scale() > 0 || v.compareTo(BigDecimal.valueOf(max)) > 0 ? 0 : v.intValue();
        }

        /** mùng năm tháng tư -> ngày 5 tháng 4, ngày mười lăm tháng sau -> ngày 15 của tháng sau, tháng ba -> tháng 3 */
        boolean date(int k) {
            String a = tok[k];
            if (a.equals("mùng") || a.equals("mồng") || (a.equals("ngày") && !before(k).equals("mỗi"))) {
                // //magi.432 hai ngày ba tháng tuổi: a number before ngày makes it a duration, as in the tháng branch
                if (a.equals("ngày") && k > 0 && joined[k] && (DIGIT.containsKey(tok[k - 1]) || tok[k - 1].equals("mười") || tok[k - 1].equals("mươi") || digit(tok[k - 1].charAt(0)))) return false;
                int d = small(k + 1, 31), e = next;
                if (d == 0 || (a.equals("ngày") && !at(e).equals("tháng"))) return false;   // ngày ba lần: three times a day
                String t = (!a.equals("ngày") && before(k).equals("ngày") ? "" : "ngày ") + d;   // ngày mùng 3
                if (at(e).equals("tháng")) {
                    int m = small(e + 1, 12);
                    if (m > 0 && !AMOUNT.contains(at(next))) { put(k, next - 1, t + " tháng " + m); return true; }
                    if (Arrays.asList("sau", "trước", "tới", "này").contains(at(e + 1))) { put(k, e, t + " của tháng"); return true; }   // 1 tháng sau: in a month
                }
                put(k, e - 1, t);
                return true;
            }
            if (!a.equals("tháng") || before(k).equals("ngày") || before(k).equals("mỗi") || before(k).equals("hàng") || before(k).equals("mấy")
                    || before(k).equals("vài") || (k > 0 && joined[k] && (DIGIT.containsKey(tok[k - 1]) || tok[k - 1].equals("mười") || digit(tok[k - 1].charAt(0))))) return false;
            int m = small(k + 1, 12);   // ba tháng hai lần, mỗi tháng hai lần: a number of months or times
            if (m == 0 || digit(tok[k + 1].charAt(0)) || AMOUNT.contains(at(next))) return false;
            put(k, next - 1, "tháng " + m);
            return true;
        }

        /** a word that is a number or a part of one: bốn năm lần (four or five times), hai ngày ba lần */
        boolean counts(String b) {
            return !b.isEmpty() && (digit(b.charAt(0)) || DIGIT.containsKey(b) || SCALE.containsKey(b) || Arrays.asList("mười", "mươi", "trăm", "lẻ", "linh", "phẩy", "rưỡi").contains(b));
        }

        /** 2 ngày uống một lần (once in two days) is read as twice a day; with cứ before it, it is read right */
        boolean every(int k, BigDecimal v, int e) {
            if (v.scale() > 0 || v.intValue() < 2 || v.intValue() > 60 || !PERIOD.contains(at(e)) || NOT_EVERY.contains(before(k))) return false;
            int m = e + 1;   // at most three words between: 2 ngày thay băng một lần
            while (m <= e + 4 && !(at(m).equals("một") || at(m).equals("1"))) if (at(m).isEmpty() || NOT_BETWEEN.contains(at(m++))) return false;
            if (m > e + 4 || !at(m + 1).equals("lần") || at(m + 2).equals("nữa")) return false;
            put(k, e - 1, "cứ " + (v.compareTo(BigDecimal.TEN) > 0 || e > k + 1 ? v.toPlainString() : tok[k]));
            return true;
        }

        /** ba viên rưỡi -> 3,5 viên thuốc: read as 35 tablets, một viên rưỡi as a pinch or as half a tablet (the small models, 2026-12-31) */
        boolean tabletHalf(int k, BigDecimal v, int e) {
            if (!at(e).equals("viên") || v.scale() > 0 || v.signum() == 0) return false;
            int end = at(e + 1).equals("thuốc") ? e + 2 : e + 1;
            if (!at(end).equals("rưỡi") || Arrays.asList("kẹo", "đá", "bi", "gạch", "ngói", "than").contains(at(end + 1))) return false;
            put(k, at(end + 1).equals("thuốc") ? end + 1 : end, v.toPlainString() + ",5 viên thuốc");
            return true;
        }

        /** mỗi lần uống ba viên, mỗi ngày uống hai lần is read as two tablets a day; with 3 viên both numbers stay in their place */
        boolean tablets(int k, BigDecimal v, int e) {
            if (e != k + 1 || digit(tok[k].charAt(0)) || !(at(e).equals("viên") || at(e).equals("gói"))) return false;
            int m = PER_DAY_VERB.contains(before(k)) ? k - 1 : k;   // mỗi lần ba viên, mỗi lần uống ba viên
            if (!before(m).equals("lần") || !Arrays.asList("mỗi", "một").contains(before(m - 1))) return false;
            put(k, k, v.toPlainString());
            return true;
        }

        /** Cứ tám tiếng uống một viên (every eight hours) is read as eight tablets, Tiêm tám đơn vị as eight times, năm ml as five plums; right in digits */
        boolean dose(int k, BigDecimal v, int e) {
            if (e != k + 1 || digit(tok[k].charAt(0)) || v.scale() > 0 || v.signum() == 0) return false;
            String u = at(e), b = before(k);
            boolean hours = (u.equals("tiếng") || u.equals("giờ")) && v.compareTo(BigDecimal.ONE) > 0 && (b.equals("cứ") || b.equals("mỗi")) && !at(e + 1).equals("rưỡi");
            if (!hours && !u.equals("ml") && !u.equals("cc") && !u.equals("mg") && !u.equals("mm") && !u.equals("cm") && !(u.equals("đơn") && at(e + 1).equals("vị") && (INJECT.matcher(s).find() || INSULIN.matcher(s).find()))) return false;
            put(k, k, v.toPlainString());
            return true;
        }

        /** uống thuốc được 2 tiếng rồi (two hours since) is read as two hours of taking it; cách đây 2 tiếng is read right */
        boolean since(int k, BigDecimal v, int e) {
            if (!before(k).equals("được") || !(at(e).equals("tiếng") || at(e).equals("giờ") || at(e).equals("phút")) || !at(e + 1).equals("rồi")) return false;
            int m = k - 1;   // the last word before được; only a deed of a moment, ngủ được 2 tiếng rồi is how long
            String a = before(m), b = before(m - 1);
            if (!(b + " " + a).matches("uống thuốc|đi tiểu|vệ sinh|đi ngoài|thay tã|thay bỉm|thay băng|tiêm thuốc|tiêm insulin|.* tiêm")
                    && !(at(e).equals("phút") ? "" : b + " " + a).matches("ăn (?:sáng|trưa|tối|cơm)|uống sữa")) return false;
            repl[m] = "cách đây"; runEnd[m] = m;
            put(k, e + 1, s.substring(spans.get(k)[0], spans.get(e)[1]));
            return true;
        }

        /** Mai tôi nghỉ, hẹn mai gặp: mai (tomorrow) is read as May, "mother" or "another time"; ngày mai is read right. Mai is a name too (chị Mai, Mai là ...). */
        boolean tomorrow(int k) {
            if (!tok[k].equals("mai")) return false;
            String b = before(k), a = at(k + 1);
            boolean first = b.isEmpty(), small = Character.isLowerCase(s.charAt(spans.get(k)[0]));
            if ((b.equals("trưa") || b.equals("đêm") || b.equals("khuya")) && !NOT_TOMORROW.contains(a)) { put(k, k, "ngày mai"); return true; }   // read as the day after tomorrow
            if (at(k + 2).equals("ơi")) return false;   // Mai em ơi: she is called
            if (!small && YESTERDAY_TODAY.matcher(s).find()) return false;   // Mai trực đêm với em hôm qua, Mai bị cảm nên hôm nay nghỉ: the girl called Mai
            if (!first && !small || NOT_TOMORROW.contains(a) || NOT_TOMORROW.contains(b)) return false;
            // Mai đi làm rồi: the girl called Mai has gone to work
            boolean name = !small && (!PERSON.contains(a) && DONE.contains(tok[tok.length - 1]) || a.equals("có") && Arrays.asList("nhà", "ở", "đây").contains(at(k + 2)));
            boolean deed = !name && !a.isEmpty() && (first || PERSON.contains(b) || LINK.contains(b)) && (AFTER_TOMORROW.contains(a) || digit(a.charAt(0)));
            deed |= (first || small) && JOINS.contains(a) && at(k + 2).equals("mốt") && !at(k + 3).equals("mới");   // Mai với mốt tôi nghỉ
            deed |= a.equals("là") && (first || LINK.contains(b)) && A_DAY.matcher(rest(k + 2)).matches();   // Mai là thứ tư phải không? was read as the 4th of May
            boolean parting = small && PERSON.contains(b) && POLITE_END.contains(a);   // hẹn gặp bác mai nhé
            if (!(PERSON.contains(a) || deed || parting || (small && BEFORE_TOMORROW.contains(b)))) return false;
            put(k, k, "ngày mai");
            return true;
        }

        /** Nay tôi mệt, Mốt tôi về quê (spoken: today, the day after tomorrow) are read as "now", "already" or "the fashion" */
        boolean today(int k) {
            boolean nay = tok[k].equals("nay");
            if (!nay && !tok[k].equals("mốt")) return false;
            String a = at(k + 1), b = before(k);
            if (!nay && (Arrays.asList("nhất", "này", "đó", "ấy", "của", "hơn", "nào", "thời").contains(a) || a.equals("mới") && !AFTER_TOMORROW.contains(at(k + 2)))) return false;   // the newest fashion; Mốt mới về
            if (!nay && (PART_OF_DAY.contains(b) || JOINS.contains(b) && k > 1 && tok[k - 2].equals("mai") && !PERSON.contains(before(k - 2)) || (b.equals("hẹn") || b.equals("để") || b.equals("nghỉ")) && POLITE_END.contains(a) || b.equals("để") && (a.equals("hãy") || a.equals("rồi") || a.equals("đi") || a.equals("làm")))) { put(k, k, "ngày mốt"); return true; }
            if (!b.isEmpty() || !(PERSON.contains(a) || a.equals("ai") || a.equals("cụ") || AFTER_TOMORROW.contains(a))) return false;
            put(k, k, nay ? "hôm nay" : "ngày mốt");
            return true;
        }

        /** trưa qua, tối qua (yesterday) is read as the day before yesterday; trưa hôm qua is read right; chiều qua nhà tôi: come to my house */
        boolean yesterday(int k) {
            if (!(tok[k].equals("trưa") || tok[k].equals("tối")) || !at(k + 1).equals("qua") || Arrays.asList("nhà", "đây", "đó", "bên", "phòng", "khoa", "chỗ", "thăm", "lấy", "đón", "tầng", "khu", "viện", "bệnh").contains(at(k + 2))) return false;
            put(k, k + 1, tok[k] + " hôm qua");
            return true;
        }

        /** Bác khoan ngủ đã nhé, khoan hãy uống thuốc (not yet) is read as "please do" or as an injection; đừng ngủ lúc này is read right */
        boolean notYet(int k) {
            if (!tok[k].equals("khoan") || !(before(k).isEmpty() || HOLDER.contains(before(k)))) return false;
            int m = at(k + 1).equals("hãy") || at(k + 1).equals("vội") ? k + 2 : k + 1;
            if (!NOT_YET_VERB.contains(at(m))) return false;
            int e = m;   // the last word of what is not to be done: up to đã, nhé or a punctuation mark, at most six words
            while (!at(e + 1).isEmpty() && !NOT_YET_END.contains(at(e + 1))) if (++e > m + 5 || DRILLED.contains(at(e))) return false;
            int end = at(e + 1).equals("đã") || at(e + 1).equals("vội") ? e + 1 : e;
            put(k, end, "đừng " + s.substring(spans.get(m)[0], spans.get(e)[1]) + " lúc này");
            return true;
        }

        /** đo huyết áp ngày 2 lần, ngày uống 2 lần: the "a day" is lost or read as two days; mỗi ngày 2 lần is read right */
        boolean perDay(int k) {
            String b = before(k);
            if (!tok[k].equals("ngày") || NOT_PER_DAY.contains(b) || counts(b)) return false;
            int n = PER_DAY_VERB.contains(at(k + 1)) ? k + 2 : k + 1;
            if (small(n, 20) == 0 || !PER_DAY.contains(at(next)) || at(next + 1).equals("thứ")) return false;
            put(k, k, "mỗi ngày");
            return true;
        }

        /** a number said digit by digit: ba bảy độ -> 37 độ, sáu tám tuổi -> 68 tuổi (bảy tám tuổi: 78, or seven or eight) */
        boolean spoken(int k) {
            Integer a = DIGIT.get(tok[k]), b = DIGIT.get(at(k + 1));
            // //magi.432 năm with nothing before it is "year" (Năm hai tuổi: at two years old), not 5
            if (tok[k].equals("năm") && before(k).isEmpty()) return false;
            if (a == null || b == null || a == 0 || b == a + 1 || !before(k).isEmpty() && DIGIT.containsKey(before(k))) return false;
            boolean years = at(k + 2).equals("tuổi"), warm = a * 10 + b >= 34 && a * 10 + b <= 42, heat = warm && at(k + 2).equals("độ");
            if (warm && at(k + 2).equals("phẩy") && DIGIT.containsKey(at(k + 3))) {   // ba tám phẩy hai
                put(k, k + 3, a * 10 + b + "," + DIGIT.get(at(k + 3)));
                return true;
            }
            if (!years && !heat) return false;
            if (heat && degrees(k, BigDecimal.valueOf(a * 10 + b), k + 2)) return true;
            put(k, k + 1, String.valueOf(a * 10 + b));
            return true;
        }

        /** The number that starts at word k (next = the word after it), null when there is none or its reading is not certain. */
        BigDecimal number(int k) {
            next = k + 1;
            if (k >= w) return null;
            String t = tok[k];
            if (digit(t.charAt(0))) {
                int c = t.indexOf(',');
                if (t.length() > 9 || !t.replace(",", "").chars().allMatch(x -> x >= '0' && x <= '9') || (c >= 0 && t.indexOf(',', c + 1) >= 0)) return null;
                return new BigDecimal(t.replace(',', '.'));
            }
            long total = 0, last = Long.MAX_VALUE;
            boolean scaled = false;
            int j = k;
            while (true) {
                long v = below1000(j, scaled);
                if (v == -2) return null;    // not certain
                if (v < 0) break;
                int e = next;
                Long u = SCALE.get(at(e));
                if (u == null) {
                    if (scaled && v < 10 && !lead(j)) return null;   // hai nghìn hai: 2002 or 2200
                    total += v;
                    j = e;
                    break;
                }
                if (u >= last) return null;
                total += v * u;
                last = u;
                scaled = true;
                j = e + 1;
                if (at(j).equals("rưỡi")) { total += u / 2; j++; break; }
                if (at(j).isEmpty()) break;
            }
            if (j == k || at(j).equals("mấy")) return null;
            next = j;
            if (!at(j).equals("phẩy")) return BigDecimal.valueOf(total);
            StringBuilder point = new StringBuilder();   // ba mươi tám phẩy năm: 38,5
            for (j++; DIGIT.containsKey(at(j)) && point.length() < 3; j++) point.append(DIGIT.get(at(j)));
            next = j;
            return point.length() == 0 || point.length() > 2 || DIGIT.containsKey(before(k)) ? null : new BigDecimal(total + "." + point);
        }

        boolean lead(int j) { return tok[j].equals("lẻ") || tok[j].equals("linh") || tok[j].equals("không"); }

        /** 0..999 from word j (next = the word after it), -1: no number here, -2: a number of uncertain reading */
        long below1000(int j, boolean afterScale) {
            String a = j < w && (joined[j] || !afterScale) ? tok[j] : "";
            if (afterScale && (a.equals("lẻ") || a.equals("linh"))) {
                Integer d = DIGIT.get(at(j + 1));
                next = j + 2;
                return d == null ? -2 : d;
            }
            Integer d = DIGIT.get(a);
            if (d != null && at(j + 1).equals("trăm") && !a.equals("mốt") && !a.equals("lăm") && !a.equals("nhăm") && !a.equals("tư")) {
                long v = d * 100L;
                int e = j + 2;
                String b = at(e);
                if (b.equals("rưỡi")) { next = e + 1; return v + 50; }
                if (b.equals("lẻ") || b.equals("linh")) {
                    Integer x = DIGIT.get(at(e + 1));
                    next = e + 2;
                    return x == null ? -2 : v + x;
                }
                long x = below100(e, true);
                if (x >= 10) return v + x;
                if (x >= 0 && !b.equals("năm")) return -2;   // một trăm hai: 102 or 120 (một trăm năm: a hundred years)
                next = e;
                return v;
            }
            return below100(j, afterScale);
        }

        long below100(int j, boolean needJoin) {
            String a = j < w && (joined[j] || !needJoin) ? tok[j] : "", b = at(j + 1), c = at(j + 2);
            if (a.equals("mười")) {   // mười năm: ten years, fifteen is mười lăm
                Integer x = b.equals("năm") || b.equals("không") || b.equals("mốt") || b.equals("tư") ? null : DIGIT.get(b);
                next = x == null ? j + 1 : j + 2;
                return x == null ? 10 : 10 + x;
            }
            Integer d = DIGIT.get(a);
            if (d == null || a.equals("mốt") || a.equals("lăm") || a.equals("nhăm")) return -1;
            if (b.equals("mươi") && d >= 2 && !a.equals("tư")) {
                Integer x = c.equals("năm") || c.equals("không") || c.equals("một") ? null : DIGIT.get(c);
                next = x == null ? j + 2 : j + 3;
                return d * 10 + (x == null ? 0 : x);
            }
            next = j + 1;
            return d;
        }
    }
}
