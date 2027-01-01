package nie.translator.rtranslator.jane;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.CRC32;

/** Vietnamese speech comes without a single mark, and two sentences in one breath are read as one: "bà không ăn được báo y tá đi".
 *  Puts the full stops back, only in a short text that has no mark at all (a long read sentence was cut in the wrong place 16 times in 350). A gap is weighed by the words around it: vi_stops.bin holds one
 *  signed byte for each of 2^20 boxes (CRC-32 of the clue), learnt from subtitle lines (OpenSubtitles 2024, Lison and Tiedemann 2016). */
final class ViStops {
    private ViStops() {}

    private static final String RESOURCE = "/jane/vi_stops.bin";
    private static final int BOXES = 1 << 20, LINE = 44, ASKED_FOR = 32, LONGEST = 24;
    private static final Set<String> PERSON = words("bà ông cụ bác cô chú anh chị em con cháu tôi mình chúng mẹ bố ba má họ nó cậu tớ ta"),
            GOES_ON_AFTER = words("đỡ cho giúp mời tới ơi và của là thì nếu khi để đừng đã đang sẽ phải bị mà kẻo dìu nhờ xin bảo báo"),
            GOES_ON_WITH = words("nên và nhưng mà để kẻo thì là rồi hoặc hay vì do khi nếu ạ nhé nha à đấy đó sau quá một hai ba bốn năm sáu bảy tám chín mười trăm nghìn lại khoảng vậy thấp"),
            POLITE = words("ạ nhé à ơi nha"), CANNOT_ENDS = words("# nữa luôn ạ nên vì do tại chỉ toàn phải hả à đâu chị anh"), ASKED = words("chưa à hả nhỉ"),
            DO = words("báo lấy gọi đỡ dìu dọn rót lau đo xoa thay nhắc mang đưa đắp bật tắt mở đóng cho ra xem kiểm giữ đừng để cởi mặc rửa đút mau chờ"),
            REQUEST_ENDS = words("đi với nhé em giùm ngay liền"), HELPER = words("chị anh em cô chú bạn cháu con"), AND_THEN = words("uống ăn ngủ về đi mới hãy tắm nằm ngồi ép thổi"), NUMBER = words("không một hai ba bốn năm sáu bảy tám chín mười mươi trăm nghìn"), DATE = words("năm tháng ngày thứ lúc hôm sáng trưa chiều tối đêm"), BEWARE = words("cẩn coi chào thành"),
            LAID = words("nằm ngồi uống ăn đi dậy đứng nghỉ mặc xuống ngủ"), HARM = words("ngã té cảm sặc nghẹn trượt bỏng"), SIDED = words("ngực tay chân mắt tai bên vai hông mông đùi sườn"), HEARD = words("hiểu rõ nghe thấy");
    /** never the first word of a sentence, and what a number counts */
    private static final Set<String> IN_NUMBER = words("lăm nhăm mốt mươi chục rưỡi rưởi phẩy phảy linh lẻ ngàn"),
            COUNTED = words("tư chấm phết đơn mi mili mililít mililit miligam miligram microgam micro xi cc ml mg mcg gam gram li lít ly ký kí ki kg cân tạ độ phần xăng centimet cm mm mét phân viên giọt gói ống lọ muỗng thìa cốc chén bát tô miếng cái chiếc mũi liều bước vòng cây tấm lần lượt người tuổi tiếng giờ phút giây ngày tuần tháng đồng triệu tỷ phòng giường nhịp yên đô xê gờ trên hộp vỉ chai túi lon ca lượt ngụm bữa");
    private static final Set<String> MEAL = words("trước sau giữa mỗi từng các"), MEDICINE = words("hạ giảm kháng an nhỏ bổ xịt huyết tiểu");
    private static final Set<String> READ = words("mạch spo2 oxy huyết nhịp đường nhiệt thân cân"), WHEN = words("hôm sáng trưa chiều tối đêm bây lúc"), WHOSE = words("của áp huyết tim thở độ nhiệt nặng ấy này kia nội ngoại"),
            OF_SHIFT = words("ai mấy khi bao có thiếu đến đã"), SPEAKER = words("em cháu con tôi mình"), SAID_ALL = words("quá rồi lắm xong"), MY_TURN = words("làm lo dọn rửa lau"), OF_TIME = words("ngày hôm tiếng giờ buổi bữa tuần tháng"), WAY = words("ra vào lên xuống"), HOLD = words("vịn bám nắm cầm tựa giữ"),
            OLD = words("bác ông bà cụ"), FEELS = words("nóng lạnh rét mệt run khát đói ướt bẩn lệch đau"), WENT_WRONG = words("lệch ướt bẩn rơi tuột nguội đổ tràn"), TO_DO = words("bỏ đắp lấy mở bật tắt thay chỉnh kéo cởi mặc lau dọn"),
            ANY = words("nào gì đâu mấy ai sao"), FOR_ME = words("giúp hộ giùm dùm"), DONE_TO = words("đỡ dìu lau rửa cắt thay xoa chải gãi bế nâng kê kéo cởi mặc đắp gội sấy cạo bôi dán băng mang đeo tháo giữ nhấc đút đẩy"),
            BODY = words("chân tay lưng đầu bụng vai cổ người"), NOT_TOLD = words("bỏ_ăn bỏ_bữa bỏ_cơm bỏ_uống bỏ_thuốc bỏ_đi bỏ_về bỏ_ngủ bỏ_làm bỏ_cuộc bỏ_dở lấy_tay lấy_cớ bật_khóc tắt_thở kéo_dài kéo_đến kéo_theo mặc_kệ"),
            HOW_IT_IS = words("cao thấp tốt ổn tăng giảm tụt bình yếu nhanh chậm hơi rồi vẫn xuống lên đo đều đẹp kém được có không chưa đã đang");
    private static final Set<String> BED = words("phòng giường");
    private static final Set<String> SPAN = words("ngày tuần tháng năm"), NOT_PER = words("nay qua trước sau nữa rồi này tới đầu");
    private static byte[] table;

    private static Set<String> words(String s) { return new HashSet<>(Arrays.asList(s.split(" "))); }

    private static synchronized byte[] table() {
        if (table != null) return table;
        byte[] b = new byte[BOXES];
        try (InputStream in = ViStops.class.getResourceAsStream(RESOURCE)) {
            if (in != null) new DataInputStream(in).readFully(b);
        } catch (IOException e) {
            b = new byte[BOXES];
        }
        return table = b;
    }

    static String restore(String t) {
        if (!Boolean.parseBoolean(System.getProperty("jane.viStops", "true"))) return t;
        for (int i = 0; i < t.length(); i++) if (".,!?;:…\n\"()".indexOf(t.charAt(i)) >= 0) return t;
        String[] said = t.trim().split(" +"), w = new String[said.length];
        if (w.length < 4 || w.length > LONGEST) return t;
        for (int i = 0; i < w.length; i++) w[i] = said[i].toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder(said[0]);
        int last = 0;
        for (int i = 1; i < w.length; i++) {
            if (mayEnd(w, i, last) && (toDo(w, i, last) || Math.max(weight(w, i, last), toldTo(w, i) ? weight(w, i + 1, last) : -999) >= LINE - (askedFor(w, i, last) || toldTo(w, i) ? ASKED_FOR : 0))) {
                b.append(ASKED.contains(w[i - 1]) ? "? " : ". ").append(said[i].substring(0, 1).toUpperCase(Locale.ROOT)).append(said[i].substring(1));
                last = i;
            } else b.append(' ').append(said[i]);
        }
        return last == 0 ? t : b.toString();
    }

    private static boolean mayEnd(String[] w, int i, int last) {
        int left = i - last, right = w.length - i;
        if (left < 2 || right < 2 || GOES_ON_AFTER.contains(w[i - 1]) || GOES_ON_WITH.contains(w[i])) return false;
        if (goesOn(w, i, last) || perWeek(w, i, last) || valueToCome(w, i, last)) return false;
        // tiêm hai mươi | lăm đơn vị insulin: 25 units came out as "the 20th injection"
        if (w[i].equals("tư") && (w[i - 1].equals("tháng") || w[i - 1].equals("thứ"))) return false;   // hẹn khám ngày mười hai tháng | tư có hẹn: April, Wednesday
        if (IN_NUMBER.contains(w[i]) || COUNTED.contains(w[i]) && (NUMBER.contains(w[i - 1]) || IN_NUMBER.contains(w[i - 1]) || w[i - 1].equals("tư") || Character.isDigit(w[i - 1].charAt(0)))) return false;
        // trước | bữa ăn, thuốc | hạ sốt
        if (w[i].equals("bữa") && MEAL.contains(w[i - 1]) || w[i - 1].equals("thuốc") && MEDICINE.contains(w[i])) return false;
        // năm xê | xê, năm gờ | ram; a telephone number: ba | không năm
        if (w[i].equals("xê") && w[i - 1].equals("xê") || w[i].equals("ram") && w[i - 1].equals("gờ")
                || w[i].equals("không") && NUMBER.contains(w[i - 1]) && NUMBER.contains(at(w, i + 1))) return false;
        // chưa bà chưa uống thuốc: cut behind chưa it becomes "drink it"
        if ((w[i - 1].equals("chưa") || w[i - 1].equals("không")) && !PERSON.contains(w[i])) return false;
        if (Character.isDigit(w[i].charAt(0)) || w[i].equals("không") && (at(w, i + 1).equals("trăm") || at(w, i + 1).equals("phẩy") || at(w, i + 1).equals("phảy"))) return false;
        // bác nào huyết áp trên một trăm sáu mươi thì nghỉ tắm: whoever ...; cut behind nào it becomes a question with the answer "no"
        if (w[i - 1].equals("nào") && Arrays.asList(w).subList(i, w.length).contains("thì")) return false;
        // năm hai nghìn không trăm mười bà bị ngã
        if (DATE.contains(w[last]) && (NUMBER.contains(w[i - 1]) || Character.isDigit(w[i - 1].charAt(0)))) return false;
        // phòng 2 | hôm nay có khách: the room alone is no sentence; phòng 3 | bác Lan bị ngã is
        if (BED.contains(w[last]) && left <= 3 && number(w[i - 1]) && !PERSON.contains(w[i])) return false;
        // gọi cấp cứu rồi ép tim: call, then press
        if (w[i - 1].equals("rồi") && Arrays.asList(w).subList(Math.min(last + 2, i), i).contains("gọi")) return false;
        // bà ăn rồi uống thuốc: "and then"
        if (w[i - 1].equals("rồi") && AND_THEN.contains(w[i]) && !at(w, i + 1).equals("nhanh")) return false;
        if (w[last].equals("để") || left == 2 && (BEWARE.contains(w[last]) || PERSON.contains(w[last]) && (PERSON.contains(w[i - 1]) || w[i - 1].equals("ta")))) return false;
        // bác đi đứng cẩn thận, bác thôi hút thuốc đi
        if (left == 2 && PERSON.contains(w[last]) && (w[i - 1].equals("đi") || w[i - 1].equals("thôi"))) return false;
        return !(right == 2 && PERSON.contains(w[i]) && POLITE.contains(w[i + 1]));
    }

    /** tay em bẩn, chị mở cửa giúp em; tôi ở đây, anh hãy gọi: the one who is asked begins the next sentence */
    private static boolean toldTo(String[] w, int i) {
        return HELPER.contains(w[i]) && !w[i - 1].equals("ơn") && (at(w, i + 1).equals("hãy") || DO.contains(at(w, i + 1)) && REQUEST_ENDS.contains(w[w.length - 1]));
    }

    /** một tuần đi | bệnh viện 3 lần: three times a week, cut behind đi it came out as "a week in hospital" */
    private static boolean perWeek(String[] w, int i, int last) {
        int k = PERSON.contains(w[last]) ? last + 1 : last;
        if (!at(w, k).equals("một") && !at(w, k).equals("1") || !SPAN.contains(at(w, k + 1)) || NOT_PER.contains(at(w, k + 2))) return false;
        for (int j = i; j + 1 < w.length && j < last + 12; j++)
            if (w[j + 1].equals("lần") && (NUMBER.contains(w[j]) || w[j].equals("mấy") || Character.isDigit(w[j].charAt(0)))) return true;
        return false;
    }

    /** huyết áp của bác | hôm nay trăm hai, đường huyết | bác Hà 180, mạch | bác giường 3 82: the reading's number is still to come. Not huyết áp bác ổn rồi | hôm nay hai người nghỉ */
    private static boolean valueToCome(String[] w, int i, int last) {
        int k = last + 1;
        if (!READ.contains(w[last])) return false;
        while (k < w.length && (WHOSE.contains(w[k]) || PERSON.contains(w[k]) || PERSON.contains(w[k - 1]) && !HOW_IT_IS.contains(w[k]) && !WHEN.contains(w[k]) && !BED.contains(w[k]))) k++;
        if (k - last > 6) return false;
        if (BED.contains(at(w, k))) {
            k += at(w, k + 1).equals("số") ? 3 : 2;
            while (IN_NUMBER.contains(at(w, k)) && !at(w, k).equals("trăm")) k++;   // giường mười lăm | một trăm tám
        }
        else if (WHEN.contains(at(w, k))) k += 2;
        if (at(w, k).equals("là")) k++;
        return i <= k && number(at(w, k)) && !at(w, k + 1).equals("người");
    }

    private static boolean number(String x) { return NUMBER.contains(x) || Character.isDigit(x.charAt(0)); }

    /** The two words around the gap belong together. */
    private static boolean goesOn(String[] w, int i, int last) {
        String b = i - 2 >= last ? w[i - 2] : "^", a = w[i - 1], x = w[i], y = at(w, i + 1);
        boolean number = NUMBER.contains(y) || Character.isDigit(y.charAt(0));
        // không được đứng dậy kẻo ngã: cut behind được it becomes "stand up"
        if (i - last == 2 && b.equals("không") && a.equals("được") || NUMBER.contains(w[last]) && a.equals("sau")) return true;
        if (toldTo(w, i - 1)) return true;
        // ca sáng ai làm, ca của em mấy giờ bắt đầu, ca nào em cũng làm được: the shift that is asked about is no sentence
        if (w[last].equals("ca") && i - last <= 7 && !SAID_ALL.contains(a) && (OF_SHIFT.contains(x) || a.equals("nào") && (y.equals("cũng") || at(w, i + 2).equals("cũng")))) return true;
        // anh tuấn xin lỗi em rồi, ông kato cảm ơn em nhiều, bà suzuki xin em một cốc nước; tôi xin lỗi chị ấy rồi; đi một mình được không ạ
        boolean thanks = (x.equals("cảm") || x.equals("cám")) && y.equals("ơn") || x.equals("xin") && y.equals("lỗi");
        if (i - last <= 3 && (x.equals("xin") && SPEAKER.contains(y) || thanks && (SPEAKER.contains(at(w, i + 2)) || w[w.length - 1].equals("chưa") && PERSON.contains(at(w, i + 2))))) return true;
        // chị ơi để đó | em làm, thôi để đó | chị làm cho: leave it to me; con trai | bác nhờ em: your son
        if (b.equals("để") && (a.equals("đó") || a.equals("đấy") || a.equals("đây")) && (SPEAKER.contains(x) || PERSON.contains(x)) && MY_TURN.contains(y)
                || b.equals("con") && (a.equals("trai") || a.equals("gái") || a.equals("dâu") || a.equals("rể")) && PERSON.contains(x)) return true;
        if (a.equals("lỗi") && PERSON.contains(x) && y.equals("ấy") || a.equals("được") && x.equals("không") && POLITE.contains(y)) return true;
        // chưa đi | đại tiện; dùng khung tập đi | hãy quan sát: the walker
        if (a.equals("đi") && (x.equals("đại") && y.equals("tiện") || b.equals("tập") && i - last >= 3 && w[i - 3].equals("khung"))) return true;
        // ba ngày rồi | bác chưa đi ngoài: it became "after three days"
        if (a.equals("rồi") && PERSON.contains(x) && i - last >= 3 && i - last <= 4 && OF_TIME.contains(b) && (number(w[i - 3]) || w[i - 3].equals("mấy") || w[i - 3].equals("vài")) && (y.equals("chưa") || y.equals("không") || at(w, i + 2).equals("chưa") || at(w, i + 2).equals("không"))) return true;
        // bác nhổ | ra đi ạ, đeo tạp dề | vào đi em; vịn thanh này | đứng lên nào
        if (WAY.contains(x) && y.equals("đi") && !SAID_ALL.contains(a) && (i + 2 == w.length || i + 3 == w.length && (POLITE.contains(w[i + 2]) || PERSON.contains(w[i + 2])))) return true;
        if (x.equals("đứng") && (y.equals("lên") || y.equals("dậy")) && (HOLD.contains(w[last]) || HOLD.contains(at(w, last + 1))) && !SAID_ALL.contains(a)) return true;
        // bà ngã rồi, đi nhanh lên; chào bà, hôm nay bà khỏe không
        if (a.equals("đi") && x.equals("nhanh") || b.equals("hôm") && (a.equals("nay") || a.equals("qua")) && PERSON.contains(x)) return true;
        // không là ngã đấy: a sentence that begins with không is read as the answer "no"
        if (x.equals("không") && (y.equals("lại") || y.equals("là") || y.equals("thì"))) return true;
        // bà đứng dậy | không được, em mở cửa | không được nên gọi thợ: cannot; cut, it became "stand up. No!"
        if (x.equals("không") && y.equals("được") && CANNOT_ENDS.contains(at(w, i + 2)) && !w[last].equals("đừng") && !w[last].equals("thôi")) return true;
        // tối nào | ông cũng mất ngủ, cái gì | bà cũng ăn: every night, anything; thịt này | ôi rồi: gone bad; đỡ lưng | bà giúp em: do it to her for me
        if (ANY.contains(a) && (y.equals("cũng") || at(w, i + 2).equals("cũng") || at(w, i + 3).equals("cũng")) || x.equals("ôi") && y.equals("rồi")) return true;
        if (PERSON.contains(x) && FOR_ME.contains(y) && i + 3 == w.length && (SPEAKER.contains(w[i + 2]) || PERSON.contains(w[i + 2])) && DONE_TO.contains(w[last])) return true;
        // cho bà nằm xuống; đường huyết có bốn mươi, bà lơ mơ rồi
        if (PERSON.contains(a) && !a.equals("mình") && (b.equals("cho") && LAID.contains(x) || NUMBER.contains(b) || Character.isDigit(b.charAt(0)))) return true;
        // dán vào ngực phải; ngã bây giờ; bà hiểu con nói gì không
        if (SIDED.contains(a) && (x.equals("phải") || x.equals("trái")) || HARM.contains(a) && x.equals("bây")) return true;
        if (HEARD.contains(a) && !b.equals("không") && (y.equals("nói") || at(w, i + 2).equals("nói"))) return true;
        if (x.equals("giúp") && !a.equals("rồi") && !a.equals("quá") || a.equals("phanh") && x.equals("xe") || a.equals("người") && x.equals("tránh")) return true;
        return x.equals("từ") && y.equals("từ") || x.equals("xin") && y.equals("nghe") || x.equals("không") && y.equals("quá") || x.equals("còn") && number;
    }

    /** bà lạnh | đắp thêm chăn, bác nằm lệch rồi | chỉnh lại: read as one it became "dry the blanket" */
    private static boolean toDo(String[] w, int i, int last) {
        if (!TO_DO.contains(w[i])) return false;
        // bà mệt bỏ ăn, bác đau kéo dài: what he does and how it goes on, no request
        boolean bad = OLD.contains(w[last]) && (i - last == 2 && FEELS.contains(w[i - 1]) || i - last == 3 && FEELS.contains(w[last + 1]) && BODY.contains(w[i - 1])) && !NOT_TOLD.contains(w[i] + "_" + at(w, i + 1));
        return bad || i - last >= 3 && w[i - 1].equals("rồi") && WENT_WRONG.contains(w[i - 2]) || i - last >= 2 && w[i - 1].equals("lệch") && w[i].equals("chỉnh");
    }

    /** bà lạnh lấy chăn cho bà đi: how she is, then what to do */
    private static boolean askedFor(String[] w, int i, int last) {
        return DO.contains(w[i]) && (w[i].equals("đừng") || REQUEST_ENDS.contains(w[w.length - 1])) && !HELPER.contains(w[last]) && !DO.contains(w[last]);
    }

    private static int weight(String[] w, int i, int last) {
        byte[] t = table();
        String a = at(w, i - 1), b = i - 2 >= last ? w[i - 2] : "^", c = i - 3 >= last ? w[i - 3] : "^", x = at(w, i), y = at(w, i + 1), z = at(w, i + 2), s = at(w, last);
        int d = i - last;
        String[] clues = {"a " + a, "x " + x, "ba " + b + " " + a, "xy " + x + " " + y, "cba " + c + " " + b + " " + a, "xyz " + x + " " + y + " " + z, "ax " + a + " " + x,
                "bax " + b + " " + a + " " + x, "axy " + a + " " + x + " " + y, "b " + b, "y " + y, "d " + Math.min(d, 8), "e " + Math.min(w.length - i, 6),
                "ad " + a + " " + Math.min(d, 4), "s " + s + " " + Math.min(d, 6), "sx " + s + " " + x};
        int sum = 0;
        CRC32 crc = new CRC32();
        for (String clue : clues) {
            crc.reset();
            crc.update(clue.getBytes(StandardCharsets.UTF_8));
            sum += t[(int) (crc.getValue() & (BOXES - 1))];
        }
        return sum;
    }

    private static String at(String[] w, int i) { return i < w.length ? w[i] : "#"; }
}
