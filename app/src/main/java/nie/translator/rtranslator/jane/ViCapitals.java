package nie.translator.rtranslator.jane;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The capital letters of names and places, put back into Vietnamese that has none: the Vietnamese speech model (VietASR) writes small
 * letters only. The translation model then reads them as the words they also are: chị lan ơi came out as お姉さん, ở hải phòng as "offshore",
 * từ hồ chí minh as "from Minnesota", bác sơn bị sốt as a burn (60 own sentences, 2026-12-24: nearly all right with the capitals).
 * <ul>
 *   <li>places of two words and more; those that are words too (hòa bình = peace, cao bằng = as tall as) only after ở, tỉnh, quê ...;</li>
 *   <li>one-word countries after nước, tiếng, người, sang ...: tiếng nhật, sang mỹ; not tiếng anh gọi (your voice);</li>
 *   <li>a given name after a title when what follows is said of a person: chị lan ơi, bác sơn bị sốt; not chị hoa mắt (is dizzy),
 *       bác thu tiền (collects the money), chị mai đi làm (goes to work tomorrow);</li>
 *   <li>one's own name: em tên là nguyễn thị lan.</li>
 * </ul>
 */
final class ViCapitals {
    private ViCapitals() {}

    private static final String START = "(?<![\\p{L}-])", END = "(?![\\p{L}-])";
    private static final Pattern PLACES = any(START + "(?:"
            // Vietnam
            + "an giang|bà rịa|vũng tàu|bạc liêu|bắc giang|bắc kạn|bắc cạn|bắc ninh|bến tre|bình dương|bình phước|bình thuận|biên ho[àa]|cà mau|cần thơ|đà lạt|đà nẵng"
            + "|đắk lắk|đắc lắc|đắk nông|đắc nông|điện biên|đồng nai|đồng tháp|gia lai|hà đông|hà giang|hà nam|hà nội|hà tĩnh|hạ long|hải phòng|hậu giang|hồ chí minh|hội an(?! ninh)|hưng yên"
            + "|khánh h[oò][àa]|kiên giang|kon tum|lai châu|lâm đồng|lạng sơn|lào cai|long an|long xuyên|mỹ tho|nam định|nghệ an|nha trang|ninh bình|ninh thuận|phan thiết"
            + "|phú quốc|phú thọ|phú yên|quảng bình|quảng nam|quảng ngãi|quảng ninh|quảng trị|quy nhơn|rạch giá|sài gòn|sóc trăng|tây ninh|thái nguyên|thanh h[oó][áa]|thừa thiên huế|thừa thiên"
            + "|thủ đức|tiền giang|trà vinh|tuyên quang|vĩnh long|vĩnh phúc|yên bái"
            // the world
            + "|việt nam|(?<!cập )nhật bản|hàn quốc|triều tiên|bắc triều tiên|trung quốc|đài loan|hồng kông|thái lan|nam phi|hoa kỳ|ấn độ|nê pan|miến điện|bắc kinh|thượng hải"
            + "|thái bình dương|đại tây dương|ấn độ dương)" + END);
    private static final Pattern CONTINENTS = any(START + "châu (?<name>á|âu|mỹ|phi|úc)" + END);
    private static final Pattern PLACES_AFTER = any(START + "(?:(?<=(?:ở|tại|từ|tỉnh|quê|thành phố|về) )(?:bình định|cao bằng|hải dương|h[oò][àa] bình|sơn la|thái bình|vinh)|(?<=(?:ở|tại|từ|người|sang|đến) )(?:huế|nhật|mỹ|úc))" + END
            + "(?! (?:học|ký|báo|thực|phẩm|thuật|viện|mãn|lệ|hơn|dương|dự|quang|hạnh|danh))");
    private static final Pattern HUE = any(START + "(?<=(?:về|đi|bún bò|miền trung) )(?:huế|nhật|mỹ)" + END + "(?! (?:học|ký|báo|thực|phẩm|thuật|viện|mãn|lệ))");
    private static final Pattern COUNTRY = any(START + "(?:(?<=nước )(?:nhật|mỹ|pháp|đức|nga|hàn|úc|lào|thái)|(?<=người )(?:nhật|việt|mỹ|pháp|đức|nga|hàn|lào|thái|philippines)"
            + "|(?<=bên )(?:nhật|mỹ|pháp(?! [yl])|đức(?! (?:vua|chúa|cha|mẹ|phật|ngài))|nga|hàn|úc|lào|thái)|(?<=tiếng )(?:nhật|việt|pháp|đức|nga|hàn|trung(?! (?:bình|tâm|thực|niên|gian|thu|đoàn|đội))|lào|thái|tây ban nha"
            + "|anh(?! (?:ấy|ta|gọi|nói|ho|khóc|la|cười|bước|thở|ngáy|rên|hét|kêu|gào|quát|mắng|chửi|rú|nấc|hắt|khò|gõ|đập|chạy|em|trai|đang|đã|bị|vừa|lớn|nhỏ|to|về|đi|đến|ra|vào|mở|đóng|hát|và)" + END + ")))" + END);

    private static final String TITLE = "(?:anh|chị|cô|chú|bác|ông|bà|cậu|dì|cụ|bé|bạn|em|bác sĩ|y tá|điều dưỡng|hộ lý)";
    /** what is said of a person only */
    private static final String SURE = "ơi|đang|đã|sẽ|vừa|bị|bảo|nói|nhờ|gọi|hỏi|nghỉ|trực|vẫn|quê|tên";
    private static final String SAID = SURE + "|à|ạ|không|chưa|chẳng|muốn|cần|ở|là|và|với|rồi|đâu|cũng|có|ăn|uống|ngủ|nằm|ngồi|tắm|mặc|mang|lấy|giúp|đau|sốt|ho|ốm|mệt|lái|làm|xem|nhé|nha|hay|thì|nên|phải|khỏe|khoẻ|mới|còn"
            + "|mà|thay|dậy|ngã|té|nhập|xuất|kêu|than|thích|biết|quên|dặn|cứ|hôm|sáng|trưa|chiều|tối|vì|gặp|nhìn|nghe|thấy|chuẩn bị|trông|chăm|rửa|giặt|dọn|nấu|pha|gửi|trả|chở|đón|mua|bán|học|dạy|viết|đọc|chơi|khóc|cười"
            + "|tập|nhận|tìm|kiểm tra|thở|run|buồn|vui|bận|mất|chuyển|báo|hẹn|hứa|nhắc|mở|đóng|tắt|bật|ký|khám|tiêm|xoa|cởi|đeo|thức|tỉnh|la|hét|tự|hơi(?! (?:ra|vào))|rất|lúc|giờ|cùng|được|chỉ|giỏi|mượn|vay|chúc|khuyên|xin|cảm ơn|cám ơn|tặng|đổi|cách|mấy|năm nay";
    private static final String WAYS = "|đi|về|đến|tới|ra|vào|lên|xuống|lại|cho|đưa|hết|từ|để";
    private static final String CLOSED = "(?=\\s*(?:$|[,.;:!?…]))";
    /** never a name here (anh, bác tài = the driver), or only with the words behind it: mai = tomorrow, bảo = say, toàn = always, như = like */
    private static final String[][] WITH = {
            {"mai", "ơi|đang|đã|vừa|bị|bảo|vẫn|quê|năm nay|hôm qua|(?:học )?lớp mấy|học lớp|(?:mấy|bao nhiêu) tuổi|(?:\\p{L}+ ){1,4}chưa(?: (?:ạ|nhỉ|vậy|thế|rồi))?(?=\\s*(?:$|[,.;:!?…]))"}, {"toàn", "ơi|đang|đã|sẽ|vừa"}, {"như", "ơi|sẽ|nghỉ|trực"}, {"bảo", "ơi"}, {"khoa", "ơi|đang|đã|sẽ|vừa|bị|bảo|nói|nhờ|gọi|hỏi|nghỉ"},
            {"trang", SAID.replace("|bị|", "|") + WAYS + "|bị (?:ngã|té|sốt|đau|ốm|ho|bệnh|cảm|mệt|chóng|trượt|bỏng|thương|gãy|tiêu|nôn|táo|khó|dị|sưng|chảy|đứt|covid|cúm)"},
            {"đông", SURE + "|muốn|cần|ở|là|và|với|ăn|uống|ngủ|nằm|ngồi|đi|về|đến|không|chưa|cũng"},
            // da chị hồng lên, má em hồng ra: the skin gets pink
            {"(?<!(?:da|má|mặt|môi|mắt|mũi|tay) (?:anh|chị|em|cô|chú|bác|bé|bà|ông|cụ|bạn|cậu|dì) )hồng", (SAID + WAYS).replace("|ra|", "|").replace("|lên|", "|").replace("|đi|", "|").replace("|lại|", "|") + "|đi (?:làm|chợ|học|đâu|về|ngủ|ăn|vệ|tắm|khám|chơi|mua)", CLOSED},
            {"(?<!(?:bác|chú) )tài", SURE}, {"long", SURE + "|đi|đến|ở|là|và|với|muốn|cần|lái|làm|ăn|uống|ngủ|nằm|ngồi|cho|giúp|đưa|mang|lấy|nhé|ạ|mượn|vay|chúc|xin|cảm ơn|đổi|mấy"},
            {"(?<!chú )tâm", SAID}, {"thu(?! dọn)", SAID, CLOSED}, {"(?:thái|thoa|thuận|lâm|tiến|sơn)", SAID, CLOSED}};
    /** also ordinary words, right after a title too: hùng (anh hùng = a hero), hiền = gentle, tiên = a fairy, thắng = to win */
    private static final Set<String> WORDS_TOO = new HashSet<>(Arrays.asList("hoàng", "hiền", "hoài", "hòa", "hoà", "ly", "mạnh", "mỹ", "nhàn", "thắng", "thơ", "thư", "thương", "tiên", "chi", "chung", "công", "đạt", "danh",
            "nghĩa", "thành", "quốc", "nam"));
    private static final Set<String> APART = new HashSet<>(Arrays.asList("anh", "ánh", "tài", "đông", "mai", "toàn", "như", "bảo", "khoa", "trang", "long", "tâm", "thu", "thái", "thoa", "thuận", "lâm", "tiến", "sơn", "hùng", "hồng"));
    /** two names that are one word together: hạnh phúc = happy */
    private static final String ONE_WORD = "(?!(?:hạnh phúc|chung th[ủu][ỷy]|thanh bình|h[oò][àa] bình|bình (?:minh|an)|hiếu thảo|vinh quang|vinh hạnh|quang vinh|đức hạnh|trung hậu|thanh xuân|thanh minh|kiên cường|trang trí|hân hạnh|kim (?:chi|tiêm|khâu|chỉ|truyền)|ngọc trai)" + END + ")";
    private static final String ME = "(?:tôi|em|cháu|con|mình|anh|chị|cô|chú|bác|ông|bà)";
    /** not a name either: tôi tên là y tá trưởng, tên em là học sinh */
    private static final String A_ROLE = "(?!(?:y tá|bác sĩ|bác sỹ|điều dưỡng|hộ lý|học sinh|sinh viên|học viên|bệnh nhân|giáo viên|nhân viên|công nhân|kỹ sư|thực tập|du học|giám đốc|quản lý|trưởng|phó|khách|chủ|lễ tân|đầu bếp|tài xế|phiên dịch|thư ký|kế toán|bảo vệ|nông dân|nội trợ|dược sĩ|nha sĩ|ca sĩ|"
            + "vợ|chồng|bố|mẹ|cha|má|bạn|cháu|mình|tôi|chưa|chắc|sai|đúng|tiếng)" + END + ")";
    private static final String NOT_A_NAME = A_ROLE + "(?!(?:là|gì|chi|ai|nào|đó|này|kia|rồi|gọi|thật|thuốc|của|không|cái|con|người|một|bác|anh|chị|ông|bà|cô|em)" + END + ")";
    private static final String BEHIND_NAME = "(?=\\s*(?:$|[,.;:!?…])| (?:ạ|và|năm nay|quê|đến từ|từ|ở|làm|rất|hôm nay|sẽ là|mới đến|đúng không|phải không|nhé)" + END + ")";
    private static final Pattern OWN_NAME = any(START + "(?:" + ME + " tên là|tên " + ME + " là) (?<name>" + NOT_A_NAME + "\\p{L}+(?: (?!(?:ạ|và|năm|quê|đến|từ|ở|làm|rất|hôm|sẽ|mới|đúng|phải|thay|đi|nhé|có)" + END + ")\\p{L}+){0,3})" + BEHIND_NAME);
    private static volatile Pattern[] names;

    /** {@code t} with the capitals of its names and places; {@code t} itself when there is nothing to change. */
    static String restore(String t) {
        String s = capitals(PLACES, t);
        s = capitals(CONTINENTS, s);
        s = capitals(PLACES_AFTER, s);
        s = capitals(HUE, s);
        s = capitals(COUNTRY, s);
        for (Pattern p : names()) s = capitals(p, s);
        return capitals(OWN_NAME, s);
    }

    /** a capital for every word of what {@code p} finds, or of its group "name" */
    private static String capitals(Pattern p, String t) {
        Matcher m = p.matcher(t);
        if (!m.find()) return t;
        StringBuilder b = new StringBuilder(t);
        boolean named = p.pattern().contains("(?<name>");
        do {
            for (int i = named ? m.start("name") : m.start(), end = named ? m.end("name") : m.end(); i < end; i++)
                if (Character.isLetter(b.charAt(i)) && (i == 0 || !Character.isLetter(b.charAt(i - 1)))) b.setCharAt(i, Character.toUpperCase(b.charAt(i)));
        } while (m.find());
        return b.toString();
    }

    private static Pattern[] names() {
        Pattern[] n = names;
        if (n != null) return n;
        List<String> plain = new ArrayList<>(), words = new ArrayList<>(), every = new ArrayList<>();
        for (String name : PersonNames.vietnamese()) {
            String l = name.toLowerCase(Locale.ROOT);
            if (!l.equals("anh")) every.add(l);
            if (!APART.contains(l)) (WORDS_TOO.contains(l) ? words : plain).add(l);
        }
        String all = String.join("|", every), titled = START + TITLE + " (?<name>";
        List<Pattern> l = new ArrayList<>();
        l.add(any(titled + ONE_WORD + "(?:(?:" + all + ") )?(?:" + String.join("|", plain) + "))(?:(?= (?:" + SAID + WAYS + ")" + END + ")|" + CLOSED + ")"));
        l.add(any(titled + "(?:" + String.join("|", words) + "))(?= (?:" + SURE + ")" + END + ")"));
        l.add(any(START + "(?:anh|chú|bác|ông|em|cậu) (?<name>nam)(?! (?:hay|hoặc|hoặc là|hay là|và|với) (?:là )?(?:nữ|gái|con gái)" + END + ")(?:(?= (?:" + SAID + WAYS + ")" + END + ")|" + CLOSED + ")"));
        l.add(any(titled + "(?:" + all + ") hồng)(?:(?= (?:" + SAID + WAYS + ")" + END + ")|" + CLOSED + ")"));   // chị thúy hồng: two parts, always a name
        for (String[] w : WITH) l.add(any(titled + w[0] + ")(?:(?= (?:" + w[1] + ")" + END + ")" + (w.length > 2 ? "|" + w[2] : "") + ")"));
        // call Mr Hùng, ask Mr Nam; not see you tomorrow (gặp chị mai)
        l.add(any(START + "(?:gọi|gặp|hỏi|nhờ|báo|cho|với|đợi|chờ) (?:anh|chị|cô|chú|bác|ông|bà|cậu|dì|em) (?<name>(?:hùng|long|nam(?! (?:hay|hoặc|và) (?:nữ|gái))|hoàng|thành|đạt|quốc|công|đông|nghĩa|mạnh|thắng|h[oò][àa]|trang|toàn|tâm))(?:" + CLOSED + "|(?= (?:" + SAID + "|đưa|đến|vào|cho|qua|sang)" + END + "))"));
        l.add(any(START + "(?<!(?:những|các|một|siêu|vị|là|như|người|nữ) )anh (?<name>hùng)(?= (?:" + SURE + ")" + END + ")"));
        every.remove("tài");
        l.add(any(START + "(?<!thần )(?<name>" + String.join("|", every) + "|(?<!(?:bác|chú) )tài)(?= ơi" + END + ")"));
        l.add(any(START + "(?<name>(?:nguyễn|(?:trần|lê|phạm|phan|đặng|bùi|đỗ|hoàng|huỳnh|vũ|võ|ngô|hồ|dương|đinh|đoàn|trương|trịnh|đào)(?= (?:thị|văn) ))(?: (?:thị|văn) (?!(?:trường|phòng|xã|trấn)" + END + ")\\p{L}+)?(?: (?:" + all + ")" + END + "){0,2})" + END));
        l.add(any(START + ME + " là (?<name>(?:" + String.join("|", plain) + "|trang|long|sơn|thu|thái|thư|mai|tâm|hồng))" + CLOSED));
        return names = l.toArray(new Pattern[0]);
    }

    private static Pattern any(String p) { return Patterns.of(p, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE); }
}
