package nie.translator.rtranslator.jane;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Amounts and readings said in Vietnamese words -> digits, before {@link ViNormalizer}, for the forms it does not read. The model
 * made another amount of them (made-up sentences, 2026-12-31): không phẩy một hai lăm miligam (0.125 mg) "250 mg", không chấm năm
 * miligam (0.5 mg) "5 mg", nửa miligam "1/500 mg", hai mi li lít rưỡi "2 ml and one and a half litres".
 * - decimals: không phẩy hai mươi lăm -> 0,25, một phẩy hai lăm -> 1,25, không phẩy năm | hai lần (0,5 twice), chấm and phết like phẩy
 *   before a unit
 * - halves with a unit: nửa miligam -> 0,5 mg, hai mi li lít rưỡi -> 2,5 ml, hai trăm rưỡi mi li lít -> 250 ml
 * - short tens before a unit: hai lăm miligam -> 25 mg, trăm hai lăm -> 125, năm chục -> 50, một trăm hai mi li lít -> 120 ml
 * - blood pressure: một trăm ba mươi tám mươi -> 130/80 mmHg (was 138), một hai mươi trên tám mươi, trăm hai trên tám mươi, mười hai trên tám -> 120/80 mmHg
 * - fever: ba tám rưỡi, ba tám năm -> 38,5 độ. Pulse, oxygen, blood sugar, weight: mạch bảy hai -> 72, nặng năm hai ký -> 52 kg
 * What could be two things stays as it was said. -Djane.viAmounts=false turns it off. Never throws.
 */
public final class ViAmounts {
    private ViAmounts() {}

    private static Set<String> set(String words) { return new HashSet<>(Arrays.asList(words.split(" "))); }
    private static final Map<String, Integer> DIGIT = new HashMap<>();
    static {
        String[] d = "không một hai ba bốn năm sáu bảy tám chín".split(" ");
        for (int k = 0; k < 10; k++) DIGIT.put(d[k], k);
        DIGIT.put("mốt", 1); DIGIT.put("tư", 4); DIGIT.put("lăm", 5); DIGIT.put("nhăm", 5); DIGIT.put("bẩy", 7);
    }
    /** said only behind the tens: hai lăm is 25, hai mốt 21, hai tư 24 */
    private static final Set<String> BEHIND = set("mốt tư lăm nhăm");
    private static final Set<String> POINT = set("phẩy phảy chấm phết"), HALF = set("rưỡi rưởi"), ODD = set("lẻ linh"), THOUSAND = set("nghìn ngàn");
    /** what is counted after a number: không phẩy năm | hai lần */
    private static final Set<String> COUNTED = set("lần ngày giờ tiếng phút hôm bữa tuần tháng người đêm cữ buổi");
    /** units of an amount as they are said, longest first, and as they are written */
    private static final String[][] UNIT = {
            {"mi li gam", "mg"}, {"mi li gờ ram", "mg"}, {"mi li gram", "mg"}, {"mi ly gam", "mg"}, {"mili gam", "mg"}, {"mili gram", "mg"}, {"mi ligam", "mg"}, {"miligam", "mg"}, {"miligram", "mg"}, {"milligram", "mg"}, {"mg", "mg"},
            {"mi li lít", "ml"}, {"mi ly lít", "ml"}, {"mili lít", "ml"}, {"mililít", "ml"}, {"mililit", "ml"}, {"milliliter", "ml"}, {"ml", "ml"},
            {"mi li mét", "mm"}, {"mili mét", "mm"}, {"milimét", "mm"}, {"milimet", "mm"}, {"mm", "mm"}, {"mi li", "ml"}, {"mi ly", "ml"},
            {"mi crô gam", "micrôgam"}, {"mi cờ rô gam", "micrôgam"}, {"mi cơ rô gam", "micrôgam"}, {"mi cro gam", "micrôgam"}, {"micro gam", "micrôgam"}, {"micrô gam", "micrôgam"}, {"micrôgam", "micrôgam"}, {"microgam", "micrôgam"}, {"microgram", "micrôgam"}, {"mcg", "micrôgam"},
            {"xi xi", "ml"}, {"xê xê", "ml"}, {"cc", "ml"},
            {"ki lô gam", "kg"}, {"ki lô", "kg"}, {"kilôgam", "kg"}, {"kilogam", "kg"}, {"ký lô", "kg"}, {"kí lô", "kg"}, {"ký", "kg"}, {"kí", "kg"}, {"cân", "kg"}, {"kg", "kg"},
            {"xăng ti mét", "cm"}, {"xen ti mét", "cm"}, {"xăng ti", "cm"}, {"centimet", "cm"}, {"cm", "cm"},
            {"gờ ram", "gam"}, {"gam", "gam"}, {"gram", "gam"}, {"g", "gam"}, {"lít", "lít"}, {"đơn vị", "đơn vị"}, {"phần trăm", "%"}, {"độ", "độ"}, {"mét", "mét"}, {"phân", "cm"},
            {"viên", "viên"}, {"giọt", "giọt"}, {"gói", "gói"}, {"ống", "ống"}, {"muỗng", "muỗng"}, {"thìa", "thìa"}};
    /** 130 trên 80, 130 phần 80, 130 xẹt 80 */
    private static final Set<String> OVER = set("trên phần xẹt xẹc sẹc xuyệt suyệt");
    /** không chấm ba viên, không phết một muỗng: a verb. Only these make a point of it */
    private static final Set<String> AFTER_DOT = set("mg ml mm micrôgam gam kg lít độ %");
    /** năm is "year" before these: mạch bốn năm nay yếu */
    private static final Set<String> YEARS = set("nay qua trước sau rồi liền trời");
    private static final Set<String> PERSON = set("bác ông bà cụ anh chị em cô chú cháu");
    /** no nếu when one of these stands before huyết áp: said already, one person of many, a day that is over */
    private static final Set<String> NO_IF = set("nếu khi lúc mà hễ nào ai người đo qua nay nãy");
    private static final Set<String> WHEN = set("nay giờ sáng trưa chiều tối còn đã");
    private static final Set<String> SOME = set("lần ngày tiếng phút hôm bữa tuần tháng người đêm giờ viên giọt gói ống muỗng thìa cái miếng ly cốc chén bát bước mũi vòng liều lít"),
            NOT_FEW = set("thứ tháng ngày phòng số tầng giường"), MONEY = set("đồng yên đô bước calo ca kcal"), ROOM = set("phòng giường số tủ");
    private static final Set<String> PERIOD = set("ngày hôm tuần tháng tiếng giờ");
    private static final Set<String> NOT_EVERY = set("cứ mỗi cách trong suốt được thứ mới hơn gần sau khoảng tận tới đã còn hết mất đợi chờ ở nằm nghỉ sốt đau ốm ho");
    private static final Pattern OXYGEN_GIVEN = Pattern.compile("(?<!\\p{L})(?:lít|lit|giảm|tăng|hạ|bớt)(?!\\p{L})");
    private static final Set<String> AFTER_TENTH = set("cao tăng giảm rồi thôi nặng và nhé nha ạ à hả đó đấy mà nhưng thì là có nước sữa cháo dịch mỗi trong hôm sáng chiều tối");
    private static final Set<String> PULSE = set("nhanh chậm yếu");
    /** bác hai uống thuốc: a person called by her place among the children. In small letters it came out as two tablets, September, No. 7 */
    private static final Set<String> TITLE = set("bác ông bà cụ anh chị cô chú cậu dì thím mợ dượng"), RANK = set("hai ba tư năm sáu bảy bẩy tám chín"),
            SAID = set("ơi đang đã sẽ vừa bị bảo nói nhờ gọi hỏi nghỉ trực vẫn quê tên à ạ không chưa chẳng muốn cần ở là và với rồi đâu cũng có ăn uống ngủ nằm ngồi tắm mặc mang lấy giúp đau sốt ho ốm mệt lái làm xem nhé nha hay thì nên phải khỏe khoẻ còn mà thay dậy ngã té nhập xuất kêu than thích biết quên dặn cứ vì gặp nhìn nghe thấy trông chăm rửa giặt dọn nấu pha gửi trả chở đón mua bán học dạy viết đọc chơi khóc cười tập nhận tìm thở run buồn vui bận mất chuyển báo hẹn hứa nhắc mở đóng tắt bật ký khám tiêm xoa cởi đeo thức tỉnh la hét tự rất được chỉ đi về đến tới ra vào lên xuống cho đưa nặng đo chóng nhức sặc nghẹn nôn ói tiểu huyết"),
            TO_WHOM = set("gọi mời chào đưa gặp thăm đỡ dìu đón của với phòng giường thay tắm nhắc bảo báo giúp hỏi");
    private static final Set<String> NEXT = new HashSet<>(Arrays.asList("huyết áp", "nhịp tim", "nhiệt độ", "thân nhiệt", "đường huyết", "mạch", "oxy", "oxi", "ôxy", "spo2"));
    private static final Set<String> TAKEN_AT_BED = new HashSet<>(Arrays.asList("nhịp thở", "nồng độ", "cân nặng", "cân được", "sốt", "nặng", "sp")), VESSEL = set("tĩnh động tim huyết nhồi mao"),
            NO_ROOM = set("độ đề dự tiêm xin thuốc văn quốc xả mỗi từng mấy các những cả"), AGO = set("nay qua kia trước sau ngoái tới"),
            NOT_THE_ROOM = set("người giường tầng mình chút lát tí xíu hồi lúc ngày tiếng giờ phút lần tuần tháng buổi hôm bữa bên cái chiếc mũi nơi chỗ loại nửa bộ cửa góc phía gian tay chân loạt số vài bệnh thứ triệu nghìn ngàn đồng yên đô");
    private static final Set<String> DOWN = set("tụt xuống hạ giảm rớt sụt là"), FEEL = set("quá cao thấp");
    /** what may stand around a blood pressure that is told alone */
    private static final Set<String> ALONE = set("dạ vâng ừ ờ à là thì được đo còn nay hôm qua bây giờ sáng trưa chiều tối vừa mới bác ông bà cụ của em vẫn khoảng tầm chừng lên xuống tăng hạ"),
            SAID_AFTER = set("ạ nhé nha à thôi rồi đó đấy chị anh em cô chú bác sáng trưa chiều tối hôm");
    private static final Set<String> NOT_BODY = set("phòng nước trời ngoài máy tủ bồn sữa cháo lò nhà điều");
    /** no là between these and a reading: huyết áp còn 90/60, mạch nhanh 110 */
    private static final Set<String> NO_BE = set("là được còn có lên xuống tăng giảm tụt hạ rớt sụt tới đến hơn trên dưới khoảng gần quá cao thấp nhanh chậm yếu chỉ vẫn đang ra tận tầm cỡ chừng và hay hoặc từ thì mà nhưng số mức bằng nữa rồi mới bị đo ở vào sang qua mấy nào không chưa đã sẽ nếu khi với cũng");
    private static final Set<String> GIVEN = set("thở bình máy ống dây nạ");
    private static final Set<String> LIQUID = set("nước sữa"), DRUNK = set("uống bơm truyền pha");
    /** a number behind these may be the number of the thing: lần hai | bốn giờ */
    private static final Set<String> NTH = set("thứ tháng ngày mùng mồng phòng số tầng giường cữ ca lần mũi bữa buổi đợt vòng bước loại cấp mức bậc khu tổ nhóm lớp khoa câu bài tuần");
    /** what a grown person weighs is said after these too: bác còn bảy tám ký */
    private static final Set<String> WEIGHS = set("còn được là cân");
    /** what stands behind the 24th, and behind the word month */
    private static final Set<String> ON_DAY = set("này tới sau em con tôi mình có là thì phải đi khám tái về rồi nhé nha ạ"),
            THAT_MONTH = set("này sau trước tới đó rồi"), MONTH = set("một hai ba tư bốn năm sáu bảy bẩy tám chín mười giêng chạp 1 2 3 4 5 6 7 8 9 10 11 12");
    /** a number read out: số điện thoại là năm hai không hai lăm is no year. sinh viên năm hai: the second year of a course */
    private static final Set<String> READ_OUT = set("số điện thoại gọi bấm mã phòng giường"), COURSE = set("viên hoạt nhật lý tố tồn"), PUPIL = set("học thực vệ phát nảy");
    private static final Set<String> TO_WEIGHT = set("xuống lên còn tới đến"), CHANGED = set("xuống lên còn tới đến giảm tăng sụt");
    private static final Set<String> BED = set("phòng giường"), AFTER_ROOM = set("rồi nhé nha ạ à có bị gọi đang và thì là đã cần");
    private static final Set<String> MEASURING = set("huyết mạch sốt nhiệt oxy spo2 cân nặng đo");
    private static final Set<String> LOTUS = set("đá trắng hồng vàng tươi"), YEN_TO = set("đến tới hoặc hay"), AFTER_PART = set("yên rồi nhé nha ạ à thôi một mỗi là thì và nhưng mà đó đấy");
    private static final Set<String> MEASURED = set("% độ cm kg gam"), OTHERWISE = set("ba năm chín"), TO_DAD = set("cho giúp của với đưa nhắc bảo đỡ"), HOW_MANY = set("có khoảng hơn gần được chừng tầm đến tới lên sau trong đợi chờ thêm viện nghỉ");
    /** always in digits: the model reads the words as other amounts */
    private static final Set<String> SMALL = set("mg ml mm micrôgam");
    /** hai viên rưỡi, 38 độ rưỡi (ViNormalizer), một muỗng rưỡi, hai giọt rưỡi: read right in words */
    private static final Set<String> SPOONS = set("viên độ % muỗng thìa giọt");
    /** cân, ký, gam ... are other words too: cân nặng, cân đối, ký tên */
    private static final Set<String> NOT_KILO = set("nặng đo lại thử điện bằng tên hiệu vào đối xứng nhắc túc sinh");

    /** The vi->ja hook, before ViNormalizer.forViJa: the text itself when there is nothing to do or on any failure. */
    public static String toDigits(String text) {
        if (text == null || text.isEmpty() || !Boolean.parseBoolean(System.getProperty("jane.viAmounts", "true"))) return text;
        try {
            String nfc = Normalizer.normalize(text, Normalizer.Form.NFC), t = new Run(nfc).result();
            return t.equals(nfc) ? text : t;
        } catch (RuntimeException e) {
            return text;
        }
    }

    /** a number that was read: how it is written, the word after it, its value. odd: ViNormalizer does not read it. loose: 120 or 102, read only where an amount is sure */
    private static final class Num {
        final double value; final String text; final int end; boolean odd, loose, point;
        Num(double value, String text, int end) { this.value = value; this.text = text; this.end = end; }
        Num(int value, int end) { this(value, String.valueOf(value), end); }
        Num odd() { odd = true; return this; }
        Num loose() { odd = loose = true; return this; }
        Num like(Num o) { odd |= o.odd; loose |= o.loose; return this; }
    }

    private static final class Run {
        final String s; final int w; final int[][] at; final String[] tok; final boolean[] joined;
        final StringBuilder out = new StringBuilder(); int done = 0; boolean air, yens;

        Run(String s) {
            this.s = s;
            List<int[]> spans = new ArrayList<>();
            for (int i = 0, n = s.length(); i < n; ) {
                if (!Character.isLetterOrDigit(s.charAt(i))) { i++; continue; }
                int j = i;   // 38,5 stays one word
                while (j < n && (Character.isLetterOrDigit(s.charAt(j)) || (s.charAt(j) == '.' || s.charAt(j) == ',') && j + 1 < n && digit(s.charAt(j - 1)) && digit(s.charAt(j + 1)))) j++;
                spans.add(new int[]{i, j}); i = j;
            }
            w = spans.size(); at = spans.toArray(new int[0][]); tok = new String[w]; joined = new boolean[w];
            for (int k = 0; k < w; k++) {
                tok[k] = s.substring(at[k][0], at[k][1]).toLowerCase(Locale.ROOT);
                yens |= tok[k].equals("man") || tok[k].equals("sen");
                String gap = k > 0 ? s.substring(at[k - 1][1], at[k][0]) : ".";
                joined[k] = gap.trim().isEmpty() || gap.equals("-");
            }
            // đường huyết một trăm hai mươi man: a measured value, not 1,200,000 yen
            for (int k = 0; k < w && yens; k++) if (MEASURING.contains(tok[k])) yens = false;
        }

        static boolean digit(char c) { return c >= '0' && c <= '9'; }
        /** word k when it follows word k-1 with only a space between, "" otherwise */
        String at(int k) { return k > 0 && k < w && joined[k] ? tok[k] : ""; }
        String word(int k) { return k >= 0 && k < w ? tok[k] : ""; }
        String before(int k) { return k > 0 && joined[k] ? tok[k - 1] : ""; }
        boolean isDigit(String x) { return DIGIT.containsKey(x); }
        /** a digit word that begins a number: not lăm, mốt, tư */
        boolean first(String x) { return DIGIT.containsKey(x) && !BEHIND.contains(x); }
        boolean number(String x) { return !x.isEmpty() && (isDigit(x) || digit(x.charAt(0)) || Arrays.asList("mười", "mươi", "trăm", "chục", "nghìn", "ngàn", "lẻ", "linh").contains(x)); }

        /** mạch nhanh | 110, mạch nhanh quá | 120 */
        boolean pulse(int k) { return PULSE.contains(before(k)) || before(k).equals("quá") && PULSE.contains(before(k - 1)); }

        boolean rank(int k) {
            if (!RANK.contains(tok[k]) || !TITLE.contains(before(k)) || number(before(k - 1)) || TITLE.contains(before(k - 1))) return false;
            String b = at(k + 1), c = at(k + 2);
            return b.isEmpty() ? TO_WHOM.contains(before(k - 1)) : SAID.contains(b) && !(number(c) && set("đến tới hay hoặc và rồi còn là").contains(b));
        }

        /** bác Hai, bà Năm: a person called by a number. oxy bà năm chín lăm is 95, not 59 */
        boolean named(int k) {
            if (!PERSON.contains(before(k))) return false;
            if (word(k).equals("tư")) return true;
            if (!first(word(k)) || word(k).equals("không") || word(k).equals("một") || tensAfter(k + 1)) return false;
            String b = at(k + 1), c = at(k + 2);
            return Character.isUpperCase(s.charAt(at[k][0])) || b.equals("mười") || b.equals("trăm") || first(b) && (isDigit(c) || tensAfter(k + 2) || POINT.contains(c));
        }

        void put(int from, int to, String text) {
            out.append(s, done, at[from][0]).append(text);
            done = at[to - 1][1];
        }

        String result() {
            Integer pressure = null, fever = null, reading = null, weight = null;   // the word a reading was announced by
            int last = 0;   // the last pressure, or huyết áp: sáng 120/70 chiều 130/80
            for (int k = 0; k < w; ) {
                if (!joined[k] && k > 0 && ".!?;".indexOf(s.charAt(at[k - 1][1])) >= 0) pressure = fever = reading = weight = null;
                String a = tok[k], b = at(k + 1);
                // 140/90 mmHg mạch 82 nhiệt độ 36,5 độ: one after the other, the pulse came out in degrees
                if (k > 0 && done == at[k - 1][1] && joined[k] && (pressure != null || fever != null || reading != null) && (NEXT.contains(a + " " + b) || NEXT.contains(a))) out.append(',');
                if (a.equals("huyết") && b.equals("áp")) { pressure = last = k; fever = reading = weight = null; k += 2; continue; }
                if (a.equals("sốt") || a.equals("nhiệt") && b.equals("độ") || a.equals("cặp") && b.equals("nhiệt") || a.equals("thân") && b.equals("nhiệt")) { fever = k; pressure = reading = weight = null; k += a.equals("sốt") ? 1 : 2; continue; }
                if (rank(k)) { put(k, k + 1, a.substring(0, 1).toUpperCase(Locale.ROOT) + a.substring(1)); k++; continue; }
                int money = yens ? yen(k) : 0;
                if (money > 0) { k = money; continue; }
                int y = a.equals("năm") ? year(k) : BED.contains(a) ? room(k, pressure != null || fever != null || reading != null || weight != null) : 0;
                if (y > 0) { k = y; continue; }
                boolean oxygen = a.equals("oxy") || a.equals("oxi") || a.equals("ôxy");
                if (oxygen && GIVEN.contains(before(k))) { reading = null; k++; continue; }
                if (oxygen && !b.equals("spo2") && !before(k).equals("hòa") && !before(k).equals("hoà")) saturation(k);
                if (a.equals("mạch") || a.equals("nhịp") && b.equals("tim") || oxygen || a.equals("spo2") || a.equals("đường") && b.equals("huyết")) { reading = k; air = oxygen || a.equals("spo2"); pressure = fever = weight = null; k += a.equals("nhịp") || a.equals("đường") ? 2 : 1; continue; }
                if (a.equals("nặng")) { weight = k; pressure = fever = reading = null; k++; continue; }
                int e = pressure == null ? alone(k) : k - last <= 9 ? pressure(k, pressure) : 0;
                if (e > 0) last = e;
                if (e > 0 && pressure == null) { pressure = k; fever = reading = weight = null; }
                if (e == 0 && fever != null && k - fever <= 7) e = fever(k, fever);
                if (e == 0) e = half(k);
                if (e == 0) e = amount(k, reading != null && k - reading <= 7, weight != null && k - weight <= 5);
                if (e > 0) { if (e > k) { k = e; continue; } }
                k++;
            }
            return out.append(s, done, s.length()).toString();
        }

        /**
         * Mười tám man, một man hai sen, bốn man tám: 180000, 12000 and 48000 yen, as those who work in Japan say it (万, 千);
         * read as 1万ドン, 3時半 (ba man rưỡi), 5銭 (7 of 13 made-up sentences, 2026-12-31)
         */
        int yen(int k) {
            Num n = amountOfYen(k), high = n == null || at(n.end).isEmpty() ? null : amountOfYen(YEN_TO.contains(at(n.end)) ? n.end + 1 : n.end);
            boolean both = high != null && high.value > n.value && high.value <= 2 * n.value && (at(high.end).equals("man") || at(high.end).equals("sen"));
            Num x = both ? high : n;
            if (x == null || x.value <= 0) return 0;
            int e = x.end + 1;
            boolean man = at(x.end).equals("man");
            if (!man && !(at(x.end).equals("sen") && !LOTUS.contains(at(e)))) return 0;
            long unit = man ? 10000 : 1000, much = Math.round(x.value * unit);
            if (HALF.contains(at(e))) { much += unit / 2; e++; }
            else if (!at(e).isEmpty()) {
                Num y = whole(e, false);
                boolean one = y != null && y.value >= 1 && y.value < 10;
                if (man && one && at(y.end).equals("sen")) {   // một man hai sen (năm trăm)
                    much += (long) y.value * 1000; e = y.end + 1;
                    y = at(e).isEmpty() ? null : whole(e, false);
                }
                if (y != null && y.value >= 100 && y.value < unit && y.value % 100 == 0) { much += (long) y.value; e = y.end; }
                else if (one && e == x.end + 1 && (at(y.end).isEmpty() || AFTER_PART.contains(at(y.end)))) { much += (long) y.value * unit / 10; e = y.end; }
            }
            if (at(e).equals("yên")) e++;
            put(k, e, (both ? Math.round(n.value * unit) + " đến " : "") + much + " yên");
            return e;
        }

        private Num amountOfYen(int k) {
            String a = word(k);
            if (a.length() > 1 && a.length() < 6 && digit(a.charAt(0)) && a.chars().allMatch(c -> digit((char) c) || c == '.' || c == ','))
                return new Num(Double.parseDouble(a.replace(',', '.')), a, k + 1);
            return whole(k, false);
        }

        /**
         * The number of a room or a bed in figures: phòng hai came out as 二病棟, 2階, phòng mười as トイレ (23 of 60 made-up sentences; in figures 6). Thay ga giường 3 is
         * "change three sheets" (17 of 50), with số 1. Before a reading a comma: Bác giường số 12, mạch 110. Between two numbers là, and whose reading it is with của:
         * Mạch bác giường 3 82 was 3.82, 3110, マットレス (26 of 45), Mạch của bác giường số 3 là 82 is right in all
         */
        int room(int k, boolean announced) {
            boolean no = at(k + 1).equals("số");
            int q = no ? k + 2 : k + 1, e = q;
            if (at(q).isEmpty() || NO_ROOM.contains(before(k)) || number(before(k)) && !ROOM.contains(before(k - 1)) && !before(k - 1).equals("tầng")) return 0;   // có năm phòng hai giường
            boolean figure = digit(tok[q].charAt(0));
            String bed = no || !tok[k].equals("giường") ? "" : "số ";
            Num n = whole(q, true);
            StringBuilder said = new StringBuilder();
            while (isDigit(at(e))) said.append(DIGIT.get(tok[e++]));
            if (n != null && !n.loose && taken(n.end)) { put(q, n.end, bed + n.text + ","); return n.end; }
            if (e - q > 1 && e - q < 5 && taken(e)) { put(q, e, bed + said + ","); return e; }   // phòng một không ba sốt
            int of = e - q;   // oxy bác giường ba chín lăm: bed 3, 95; came out as 395
            boolean both = announced && of > 2 && of < 6 && said.charAt(0) != '0' && !number(at(e));
            if (both && of == 3 && (at(e).equals("là") || said.charAt(1) == '0')) n = new Num(Integer.parseInt(said.toString()), e);   // mạch bác phòng hai không ba (là tám hai)
            else {
                both = both && !at(e).equals("là") && Integer.parseInt(said.substring(of - 2)) >= 40;
                if (both) n = new Num(Integer.parseInt(said.substring(0, of - 2)), e - 2);
            }
            boolean tens = n != null && !n.odd && n.value < 100 && (tok[q].equals("mười") || at(q + 1).equals("mươi"));
            if (n == null || n.loose || n.value < 1 || !figure && !tens && !both && (n.end > q + 1 || n.value > 10) || unit(n.end) != null) return 0;   // cách giường một mét hai
            String x = at(n.end), y = at(n.end + 1);
            Num told = announced && number(x) ? value(n.end, true) : null;
            boolean next = told != null && told.value >= 30 && (!COUNTED.contains(at(told.end)) || beats(told.end)) || announced && x.matches("[3-9][0-9][.,][0-9]{1,2}");
            if (next || announced && x.equals("là") && number(y)) {
                int p = PERSON.contains(before(k)) ? k - 1 : PERSON.contains(before(k - 1)) && !NO_BE.contains(before(k)) ? k - 2 : 0;
                if (p > 0 && !before(p).isEmpty() && !before(p).equals("của") && done <= at[p][0]) put(p, k, "của " + s.substring(at[p][0], at[k - 1][1]));
                put(q, n.end, bed + n.text + (next ? " là" : ""));
                return n.end;
            }
            boolean two = n.value < 3 && PERSON.contains(x), day = x.equals("hôm") && AGO.contains(y), again = (x.equals("giường") || x.equals("tầng") || x.equals("lúc") && n.value > 1) && number(y);
            boolean other = number(x) || two || POINT.contains(x) || HALF.contains(x) || NOT_THE_ROOM.contains(x) && !day && !again || tok[q].equals("năm") && AGO.contains(x) || tok[q].equals("ba") && (x.equals("mẹ") || x.equals("má"));
            if (figure && (other || bed.isEmpty())) return n.end;   // Mạch bác phòng 203 là 82: came out as là 203
            if (other) return 0;
            put(q, n.end, bed + n.text);
            return n.end;
        }

        /** mạch 82 | lần một phút */
        boolean beats(int k) { return at(k).equals("lần") && (at(k + 1).equals("phút") || at(k + 2).equals("phút")); }

        /** a reading begins at word k */
        boolean taken(int k) {
            String a = at(k), b = a + " " + at(k + 1);
            return NEXT.contains(a) || NEXT.contains(b) || TAKEN_AT_BED.contains(a) || TAKEN_AT_BED.contains(b);
        }

        /** oxy chín tám -> SpO2 98 (the word alone came out as "オキシ"); not of oxygen that is given: thở oxy hai lít */
        void saturation(int k) {
            if ((at(k + 1).equals("trên") || at(k + 1).equals("dưới")) && OXYGEN_GIVEN.matcher(s).find()) return;   // oxy trên 95 thì giảm xuống một lít: SourceWords knows it
            for (int q = k + 1; q <= k + 6 && !at(q).isEmpty(); q++) {
                Num n = named(q) ? null : value(q, true);
                if (n == null) continue;
                Object[] u = unit(n.end);
                if (n.value >= 70 && n.value <= 100 && (u == null || u[0].equals("%")) && !COUNTED.contains(at(n.end))) put(k, k + 1, "SpO2");
                return;
            }
        }

        /** the unit at word k: {how it is written, the word after it}, null when there is none */
        Object[] unit(int k) {
            if (at(k).isEmpty()) return null;
            for (String[] u : UNIT) {
                String[] x = u[0].split(" "); int q = 0;
                while (q < x.length && at(k + q).equals(x[q])) q++;
                if (q < x.length) continue;
                if (u[1].equals("kg") && NOT_KILO.contains(at(k + q))) return null;
                if (u[1].equals("độ") && (at(k + q).equals("tuổi") || at(k + q).equals("dài") || at(k + q).equals("cao"))) return null;
                return new Object[]{u[1], k + q};
            }
            return null;
        }

        /** nửa miligam -> 0,5 mg (nửa viên, nửa gói, nửa lít nước are read right) */
        int half(int k) {
            if (!tok[k].equals("nửa")) return 0;
            Object[] u = unit(k + 1);
            if (u == null || !(SMALL.contains(u[0]) || u[0].equals("gam") || u[0].equals("đơn vị") || u[0].equals("cm"))) return 0;
            put(k, (int) u[1], "0,5 " + u[0]);
            return (int) u[1];
        }

        /** the tens and the ones from word k on. short: ba bảy is 37 (after a hundred, or where a reading of two digits is expected) */
        Num tens(int k, boolean shortForm) {
            String a = word(k), b = at(k + 1), c = at(k + 2);
            if (a.equals("mười")) {
                boolean five = b.equals("năm") && dosed(k + 2);
                return isDigit(b) && !b.equals("không") && !b.equals("mốt") && !b.equals("tư") && (!b.equals("năm") || five) && !tensAfter(k + 2) ? new Num(10 + DIGIT.get(b), k + 2) : new Num(10, k + 1);
            }
            if (!first(a) || a.equals("không")) return null;
            int d = DIGIT.get(a) * 10;
            if (b.equals("mươi") || b.equals("chục")) {
                boolean chuc = b.equals("chục");
                if (d == 10 && !chuc) return null;
                boolean one = isDigit(c) && !c.equals("không") && !tensAfter(k + 3) && (BEHIND.contains(c) || !c.equals("năm") && !c.equals("một") && !chuc || (c.equals("năm") || c.equals("một")) && dosed(k + 3));
                Num n = one ? new Num(d + DIGIT.get(c), k + 3) : new Num(d, k + 2);
                return chuc || one && (c.equals("năm") || c.equals("một")) || !one && isDigit(c) && tensAfter(k + 3) ? n.odd() : n;
            }
            if (BEHIND.contains(b) && !tensAfter(k + 2)) return new Num(d + DIGIT.get(b), k + 2).odd();
            return shortForm && isDigit(b) && !tensAfter(k + 2) ? new Num(d + DIGIT.get(b), k + 2).odd() : null;
        }

        /** the word k makes a number of the word before it: tám | mươi, hai | trăm */
        boolean tensAfter(int k) { return Arrays.asList("mươi", "trăm", "chục", "nghìn", "ngàn").contains(at(k)); }

        /** nothing is counted by the digit before word k: một lít hai | rồi, not một lít hai | chai, một mét hai | bên */
        boolean tail(int k) { return at(k).isEmpty() || AFTER_TENTH.contains(at(k)); }

        /** a unit of an amount, or "over" of a blood pressure, comes at word k */
        boolean dosed(int k) { return unit(k) != null || at(k).equals("trên"); }

        /** a whole number from word k on, null when there is none */
        Num whole(int k, boolean shortForm) {
            String a = word(k);
            if (a.isEmpty()) return null;
            if (digit(a.charAt(0))) return a.length() <= 4 && a.chars().allMatch(c -> digit((char) c)) ? new Num(Integer.parseInt(a), k + 1) : null;
            int h = 0, e = k; boolean bare = a.equals("trăm");
            if (bare) { h = 100; e = k + 1; }
            else if (first(a) && !a.equals("không") && at(k + 1).equals("trăm")) { h = DIGIT.get(a) * 100; e = k + 2; }
            Num n = null;
            if (h > 0) {
                String b = at(e);
                if (HALF.contains(b)) n = new Num(h + 50, e + 1);
                else if (ODD.contains(b) && isDigit(at(e + 1))) n = new Num(h + DIGIT.get(at(e + 1)), e + 2);
                else if (b.equals("mốt") || b.equals("tư")) n = new Num(h + 10 * DIGIT.get(b), e + 1).odd();   // trăm mốt: 110
                else {
                    Num r = b.isEmpty() ? null : tens(e, true);
                    if (r != null) n = new Num(h + (int) r.value, r.end).like(r);
                    else if (first(b) && !b.equals("không") && !at(e + 1).equals("mười") && !at(e + 1).equals("trăm")) n = new Num(h + 10 * DIGIT.get(b), e + 1).loose();   // một trăm hai: 120; hai trăm | một trăm
                    else n = new Num(h, e);
                }
                if (bare) n.odd();
            }
            if (n == null) n = tens(k, shortForm);
            if (n == null && first(a) && (!tensAfter(k + 1) || THOUSAND.contains(at(k + 1)))) n = new Num(DIGIT.get(a), k + 1);
            if (n != null && THOUSAND.contains(at(n.end)) && n.value >= 1 && n.value <= 20) {
                int th = (int) n.value * 1000, q = n.end + 1;
                if (HALF.contains(at(q))) return new Num(th + 500, q + 1);
                Num r = at(q).isEmpty() ? null : whole(q, false);
                if (first(at(q)) && r != null && r.value < 10 && r.end == q + 1) return new Num(th + 100 * (int) r.value, r.end).loose();   // một ngàn hai: 1200
                return r == null || r.value < 100 ? new Num(th, q) : new Num(th + (int) r.value, r.end).like(r);
            }
            return n;
        }

        /** the digits after the point: hai lăm and hai mươi lăm 25, một hai lăm and một trăm hai mươi lăm 125, không năm 05; {digits, the word after them} */
        Object[] fraction(int j) {
            String a = at(j);
            if (a.isEmpty()) return null;
            if (digit(a.charAt(0))) return a.length() <= 3 && a.chars().allMatch(c -> digit((char) c)) ? new Object[]{a, j + 1} : null;
            if (a.equals("mười") || first(a) && !a.equals("không") && tensAfter(j + 1)) {
                Num n = whole(j, false);
                if (n == null || n.value < 10 || n.value > 999) return null;
                String f = n.text.replaceAll("0+$", "");
                return new Object[]{f, n.end};
            }
            StringBuilder f = new StringBuilder(); int q = j;
            while (isDigit(at(q)) && f.length() < 4 && !(q > j && tensAfter(q + 1))) f.append(DIGIT.get(at(q++)));
            if (f.length() > 1 && COUNTED.contains(at(q)) && !BEHIND.contains(tok[q - 1])) { f.setLength(f.length() - 1); q--; }
            return f.length() == 0 ? null : new Object[]{f.toString(), q};
        }

        /** a number with what is said after its point. A dot (chấm) or a smear (phết) is a point only before a unit, after nought, or in a reading */
        Num value(int k, boolean shortForm) {
            Num n = whole(k, shortForm || POINT.contains(at(k + 2)));
            if (n == null || !POINT.contains(at(n.end))) return n;
            Object[] f = fraction(n.end + 1);
            if (f == null) return n;
            boolean comma = at(n.end).startsWith("ph") && !at(n.end).equals("phết");
            int e = (int) f[1];
            if (POINT.contains(at(e)) || !comma && !shortForm && (unit(e) == null || !AFTER_DOT.contains(unit(e)[0]) && !(at(n.end).equals("chấm") && unit(e)[0].equals("đơn vị")))) return n;
            Num r = new Num(Double.parseDouble((int) n.value + "." + f[0]), (int) n.value + "," + f[0], e).odd();
            r.point = true;
            return r;
        }

        /** ... một lần, at most three words further: hai ba tiếng uống một lần */
        boolean often(int m) {
            for (int end = m + 3; m <= end; m++) if ((at(m).equals("một") || at(m).equals("1")) && at(m + 1).equals("lần")) return !at(m + 2).equals("nữa");
            return false;
        }

        /** sốt ba bốn ngày: 3-4 days came out as 34 days, ngủ bảy tám tiếng as 78 hours; ba bốn mươi phút 30-40, hai ba trăm mi li lít 200-300 ml, mười lăm hai mươi phút 15-20. thứ hai ba, năm sáu tuổi (56, or 5 and 6) stay */
        int range(int k, boolean weight) {
            if (NOT_FEW.contains(before(k)) || number(before(k)) && !named(k - 1)) return 0;
            int low = -1, high = -1, e = 0;
            String a = tok[k], b = at(k + 1), c = at(k + 2);
            int d = first(a) && !a.equals("không") ? DIGIT.get(a) : 0, f = first(b) && !b.equals("không") ? DIGIT.get(b) : b.equals("mười") && d == 9 ? 10 : 0;
            if (d > 0 && f == d + 1 || d == 5 && f == 7 || d == 3 && f == 5) {
                int ten = c.equals("chục") || c.equals("mươi") && d > 1 ? 10 : c.equals("trăm") ? 100 : THOUSAND.contains(c) ? 1000 : 1;
                if (f < 10 && f == d + 1 && ten > 1 && !isDigit(at(k + 3))) { low = d * ten; high = f * ten; e = k + 3; }
                else if (ten == 1) { low = d; high = f; e = k + 2; }
            }
            if (low < 0) {
                Num x = a.equals("mười") || b.equals("mươi") ? tens(k, false) : null;
                if (x != null && x.end == k + 3 && x.end - 1 > k && first(tok[x.end - 1]) && BEHIND.contains(at(x.end))) x = new Num((int) x.value / 10 * 10, x.end - 1);   // hai mươi | hai lăm
                Num y = x == null || at(x.end).isEmpty() ? null : tens(x.end, false);
                if (y == null || y.value <= x.value || y.value - x.value > 20 || y.value > 2 * x.value) return 0;
                low = (int) x.value; high = (int) y.value; e = y.end;
            }
            String next = at(e); Object[] u = unit(e);
            boolean years = next.equals("năm") && (at(e + 1).isEmpty() || YEARS.contains(at(e + 1))), old = next.equals("tuổi") && high >= 20;
            if (!(SOME.contains(next) || years || old || MONEY.contains(next) && high >= 100 || u != null)) return 0;
            boolean kilo = u != null && u[0].equals("kg"), small = u != null && (SMALL.contains(u[0]) || kilo && e == k + 2);
            if (kilo && e == k + 2 && (weight ? low > 2 || high > low + 1 : grown(k))) return 0;   // sụt hai ba ký: 2-3 kg; nặng năm bảy ký: 57
            // hai ba tiếng một lần: the number rules put cứ in front of the second number (2-cứ 3 tiếng); not after tới
            boolean often = !small && PERIOD.contains(next) && often(e + 1);
            put(k, small ? (int) u[1] : e, (often && !NOT_EVERY.contains(before(k)) ? "cứ " : "") + low + (often ? " tới " : "-") + high + (small ? " " + u[0] : ""));
            return small ? (int) u[1] : e;
        }

        /** ngày hai bốn tháng bảy, hai ba tháng chín: the 24th, the 23rd; not hai ba tháng một lần, bé hai bốn tháng tuổi */
        boolean day(int k) {
            String b = at(k + 1), next = at(k + 2), m = at(k + 3), after = at(k + 4);
            if (!(tok[k].equals("hai") && isDigit(b) && !b.equals("không") || tok[k].equals("ba") && isDigit(b) && DIGIT.get(b) == 1)) return false;
            boolean named = before(k).equals("ngày");
            if (!next.equals("tháng")) return named && first(b) && !b.equals("năm") && (next.isEmpty() || PERSON.contains(next) || ON_DAY.contains(next));
            if (m.equals("mười") && isDigit(after)) after = at(k + 5);
            return named && THAT_MONTH.contains(m) || MONTH.contains(m) && !COUNTED.contains(after) && !tensAfter(k + 4) && (named || !m.equals("năm") || !YEARS.contains(after));
        }

        /** the last two figures of a year: không ba 3, một chín 19, bốn tám 48 */
        Num ofYear(int k) {
            String a = at(k), b = at(k + 1);
            if (a.isEmpty()) return null;
            if (digit(a.charAt(0))) return a.length() == 2 && digit(a.charAt(1)) ? new Num(Integer.parseInt(a), k + 1) : null;
            return a.equals("không") || ODD.contains(a) ? isDigit(b) && !tensAfter(k + 2) ? new Num(DIGIT.get(b), k + 2) : null : tens(k, true);
        }

        /** one of the words within the last words before k, with no mark between */
        boolean near(int k, int most, Set<String> words) {
            for (int q = k; q > k - most && !before(q).isEmpty(); q--) if (words.contains(before(q))) return true;
            return false;
        }

        /** sinh năm, sinh ngày hai tháng ba năm; not sinh viên năm, học sinh năm */
        boolean born(int k) {
            for (int q = k; q > k - 9 && !before(q).isEmpty(); q--) if (before(q).equals("sinh")) return !COURSE.contains(tok[q]) && !PUPIL.contains(before(q - 1));
            return false;
        }

        /**
         * sinh năm bốn tám 1948, năm một chín bốn năm 1945, năm hai không hai lăm 2025: in words they came out as "born on the 8th of September",
         * 1999, 2001. bác năm nay 82 tuổi: "52", with được in front of the number it is read. Not sinh con năm hai mươi tuổi, nor a telephone number.
         */
        int year(int k) {
            String a = at(k + 1), b = at(k + 2);
            boolean month = before(k - 1).equals("tháng") || before(k - 1).equals("mười") && before(k - 2).equals("tháng");
            if (a.isEmpty() || number(before(k)) && !month) return 0;
            if (a.equals("nay")) {
                Num n = !before(k).equals("bác") || !before(k - 1).isEmpty() || b.isEmpty() ? null : value(k + 2, true);
                if (n == null || !at(n.end).equals("tuổi")) return 0;
                put(k + 1, k + 2, "nay được");
                return k + 2;
            }
            boolean before2000 = a.equals("một") && b.equals("chín");
            Num n = before2000 || a.equals("hai") && b.equals("không") ? ofYear(k + 3) : null;
            double year = 0;
            if (n != null && !READ_OUT.contains(before(k)) && !(before(k).equals("nhà") && before(k - 1).equals("số")) && !(before(k).equals("là") && near(k, 9, READ_OUT))) year = (before2000 ? 1900 : 2000) + n.value;
            else if (born(k) && (n = ofYear(k + 1)) != null && (n.value >= 20 || a.startsWith("0") || a.equals("không") || ODD.contains(a))) year = (n.value >= 20 ? 1900 : 2000) + n.value;
            else if ((n = whole(k + 1, true)) != null && n.odd && n.value >= 1900 && n.value < 2100) year = n.value;
            if (year == 0 || number(at(n.end)) || at(n.end).equals("tuổi") || COUNTED.contains(at(n.end))) return 0;
            put(k + 1, n.end, String.valueOf((int) year));
            return n.end;
        }

        /** từ bảy tư ký xuống sáu bảy ký: 67 kg, not 6-7; a puppy từ hai ba ký lên bốn năm ký */
        boolean fromTo(int k, int e) {
            if (DIGIT.get(tok[k]) < 3) return false;
            if (before(k).equals("từ")) return CHANGED.contains(at(e));
            if (!TO_WEIGHT.contains(before(k))) return false;
            for (int q = k - 1; q > k - 9 && !before(q).isEmpty(); q--)
                if (before(q).equals("từ")) { Num n = value(q, true); return n != null && n.value >= 30; }
            return false;
        }

        /** bác bảy tám ký, còn năm sáu ký: what a grown person weighs, as after nặng */
        boolean grown(int k) { return DIGIT.get(tok[k]) > 3 && (PERSON.contains(before(k)) || WEIGHS.contains(before(k))); }

        /** mg, ml, insulin: nothing is counted loosely in them */
        boolean dose(Object[] u) { return u != null && (SMALL.contains(u[0]) || u[0].equals("đơn vị")); }

        /**
         * hai tám đơn vị is 28 units, hai sáu ngày 26 days: ViNormalizer made "hai 8 đơn vị" of it and the model "8 units, twice". With năm
         * (25 written with the word for five) only of a dose. hai hai đơn vị is 22 (was "2 units, twice"); hai hai viên (2, said twice?),
         * bác hai | sáu ngày and lần hai | bốn giờ stay, and what is no digit at all: mỗi năm | một lần (a year), ba | tám giờ về (father), chín (done, ripe).
         */
        int pair(int k) {
            String a = tok[k], b = at(k + 1), c = before(k), next = at(k + 2);
            if (!first(a) || !first(b) || a.equals("không") || number(c) && !named(k - 1)) return 0;
            Object[] u = unit(k + 2);
            if ((a.equals("một") || b.equals("không")) && !dose(u)) return 0;   // một sáu đơn vị: 16, hai không miligam: 20; not phòng hai | không có ai
            if (BED.contains(c) && (next.isEmpty() || AFTER_ROOM.contains(next))) { put(k, k + 2, "" + DIGIT.get(a) + DIGIT.get(b)); return k + 2; }   // phòng ba hai
            boolean measured = dose(u) || u != null && MEASURED.contains(u[0]);
            if (u == null && !COUNTED.contains(next) && !next.equals("bước") || a.equals(b) && (!measured || a.equals("một")) || b.equals("năm") && !dose(u) || PERSON.contains(c) && !dose(u) && !(u != null && u[0].equals("kg") && grown(k)) || NTH.contains(c) && !(c.equals("phòng") && u != null && u[0].equals("độ") || c.equals("vòng") && before(k - 1).equals("trong"))) return 0;
            if (!measured && (OTHERWISE.contains(a) && !HOW_MANY.contains(c) || b.equals("một")) || a.equals("ba") && TO_DAD.contains(c)) return 0;
            int e = u == null ? k + 2 : (int) u[1];
            if (HALF.contains(at(e)) || isDigit(at(e)) && !(at(e).equals("một") && COUNTED.contains(at(e + 1)))) return 0;   // hai sáu giọt | một phút
            put(k, e, "" + DIGIT.get(a) + DIGIT.get(b) + (u == null ? "" : (u[0].equals("%") ? "" : " ") + u[0]));
            return e;
        }

        /** a reading said digit by digit or without its trăm: một sáu năm, một không hai, một bốn lăm, một hai mươi, hai bốn tám; not ba bốn năm (three or four years) */
        Num digits(int k) {
            String a = tok[k], b = at(k + 1), c = at(k + 2);
            if (!first(a) || !first(b)) return null;
            Num n = null;
            int h = DIGIT.get(a), t = DIGIT.get(b);
            if (a.equals("một") && c.equals("mươi")) { Num r = tens(k + 1, true); if (r != null) n = new Num(100 + (int) r.value, r.end); }
            else if (h >= 1 && h <= 4 && isDigit(c) && (t > 0 || first(c))) n = new Num(100 * h + 10 * t + DIGIT.get(c), k + 3);
            if (n == null) return null;
            String x = at(n.end);
            if (tensAfter(n.end) || isDigit(x) || POINT.contains(x) || c.equals("năm") && (t == h + 1 || YEARS.contains(x))) return null;
            boolean beats = x.equals("lần") && (at(n.end + 1).equals("phút") || at(n.end + 2).equals("phút"));
            return beats || !COUNTED.contains(x) && !x.equals("tuổi") ? n : null;
        }

        /** an amount: a decimal, or a number and its unit. Returns the word after it, 0 when nothing is written */
        int amount(int k, boolean reading, boolean weight) {
            if (!(isDigit(tok[k]) || tok[k].equals("mười") || tok[k].equals("trăm") || digit(tok[k].charAt(0))) || BEHIND.contains(tok[k]) || number(before(k)) && done < at[k][0] - 1 && !before(k - 1).equals("thứ") && !named(k - 1) || reading && named(k)) return 0;
            if (tok[k].equals("trăm") && Arrays.asList("phần", "vài", "mấy", "hàng").contains(before(k))) return 0;
            if (day(k)) { put(k, k + 2, (before(k).equals("ngày") ? "" : "ngày ") + DIGIT.get(tok[k]) + DIGIT.get(tok[k + 1])); return k + 2; }
            Object[] few = first(tok[k]) && first(at(k + 1)) && DIGIT.get(tok[k + 1]) == DIGIT.get(tok[k]) + 1 ? unit(k + 2) : null;
            if (few != null && few[0].equals("kg") && fromTo(k, (int) few[1])) { put(k, (int) few[1], "" + DIGIT.get(tok[k]) + DIGIT.get(tok[k + 1]) + " kg"); return (int) few[1]; }
            if (few != null && few[0].equals("kg") && (weight ? DIGIT.get(tok[k]) > 2 : grown(k))) {   // nặng bảy tám ký: 78 of a person, 7-8 of a parcel. Of bốn năm the model said 4
                boolean who = PERSON.contains(before(k - 1)) || !before(k - 1).isEmpty() && PERSON.contains(before(k - 2)) || PERSON.contains(before(k)) || before(k - 1).equals("cân");
                put(k, (int) few[1], (!tok[k].equals("bốn") ? s.substring(at[k][0], at[k + 1][1]) : who ? "45" : "4-5") + " kg");
                return (int) few[1];
            }
            boolean full = air && few != null && few[0].equals("%") && DIGIT.get(tok[k]) > 5;   // oxy dưới tám chín phần trăm: 89%
            int r = reading && (full || at(k + 2).equals("lần") && (at(k + 3).equals("phút") || at(k + 4).equals("phút"))) ? 0 : range(k, weight);   // mạch bảy tám lần một phút: 78
            if (r > 0) return r;
            r = reading || weight ? 0 : pair(k);
            if (r > 0) return r;
            // đường huyết một sáu năm, mạch một không hai: 165, 102
            Num beat = reading ? digits(k) : null;
            if (beat != null) { tell(k, beat.end, beat.text); return beat.end; }
            // một hai năm miligam, hai năm không miligam: 125, 250; not một hai ba
            if (first(tok[k]) && !tok[k].equals("không") && first(at(k + 1)) && isDigit(at(k + 2)) && dose(unit(k + 3))) {
                int x = DIGIT.get(tok[k]), y = DIGIT.get(tok[k + 1]), z = DIGIT.get(tok[k + 2]);
                if (y != x + 1 || z != y + 1) { put(k, (int) unit(k + 3)[1], (100 * x + 10 * y + z) + " " + unit(k + 3)[0]); return (int) unit(k + 3)[1]; }
            }
            Num n = value(k, reading || weight);
            if (n == null) return 0;
            Object[] u = unit(n.end);
            String name = u == null ? null : (String) u[0];
            int e = u == null ? n.end : (int) u[1];
            // uống một trăm rưỡi nước: 150 ml, came out as 150 glasses
            if (u == null && !n.point && n.value >= 50 && n.value <= 3000 && n.value % 10 == 0 && LIQUID.contains(at(n.end)) && drunk(k, n.end)) { put(k, n.end, n.text + " ml"); return n.end; }
            // hai mi li lít rưỡi, một gam rưỡi, bốn đơn vị rưỡi
            if (u != null && !n.point && HALF.contains(at(e)) && !SPOONS.contains(name)) {
                put(k, e + 1, n.text + ",5 " + name);
                return e + 1;
            }
            // một lít hai 1,2 lít, hai lít tư 2,4 lít, một lít hai trăm 1,2 lít, nặng bốn tám ký tám 48,8 kg
            if (u != null && !n.point && (name.equals("lít") || weight && name.equals("kg")) && isDigit(at(e)) && !at(e).equals("không")) {
                boolean hundred = name.equals("lít") && at(e + 1).equals("trăm") && !number(at(e + 2));
                int to = hundred ? e + 2 : e + 1;
                if ((hundred || tail(to)) && !COUNTED.contains(at(to)) && (unit(to) == null || hundred && unit(to)[0].equals("ml"))) {
                    put(k, unit(to) == null ? to : (int) unit(to)[1], n.text + "," + DIGIT.get(at(e)) + " " + name);
                    return unit(to) == null ? to : (int) unit(to)[1];
                }
            }
            // cao một mét sáu lăm 1,65 mét (was 165 metres), một mét bảy 1,7 mét
            if (u != null && !n.point && name.equals("mét") && n.value <= 9 && isDigit(at(e)) && !at(e).equals("không")) {
                Num cm = tens(e, true);
                int to = cm != null ? cm.end : e + 1;
                if ((cm == null ? tail(to) : cm.value > 9) && !number(at(to)) && !COUNTED.contains(at(to)) && unit(to) == null) {
                    put(k, to, n.text + "," + (cm != null ? cm.text.replaceAll("0$", "") : String.valueOf(DIGIT.get(at(e)))) + " mét");
                    return to;
                }
            }
            if (n.point) {
                String text = n.text + (u == null ? "" : (name.equals("%") ? "" : " ") + name);
                if (reading && (u == null || name.equals("%"))) tell(k, e, text); else put(k, e, text);
                return e;
            }
            if (n.loose && MONEY.contains(at(n.end))) { put(k, n.end, n.text); return n.end; }
            if (n.loose && !(reading || dose(u) || "gam".equals(name) || "kg".equals(name))) return 0;
            boolean pair = n.end == k + 2 && isDigit(tok[k]) && first(tok[k + 1]);   // bảy hai, not bảy lăm: read as 72 only where a reading is told
            if (pair && (weight ? !"kg".equals(name) : tok[k + 1].equals("năm"))) return 0;   // mạch bốn năm nay yếu
            boolean beats = beats(n.end);
            boolean counted = COUNTED.contains(at(n.end)) && !(at(n.end).equals("hôm") && AGO.contains(at(n.end + 1)));   // hôm qua mạch 82 hôm nay mạch 96
            if (reading && isDigit(at(n.end))) return 0;
            if (reading && n.odd && !pulse(k) && n.value >= 40 && n.value <= 600 && (beats || !counted && !at(n.end).equals("tuổi")) && !YEARS.contains(at(n.end))) { tell(k, n.end, n.text); return n.end; }
            if (reading && !n.point && n.value >= 30 && n.value <= 250 && pulse(k) && u == null && !counted && done <= at[k - 1][0]) {
                put(k - 1, n.end, s.substring(at[k - 1][0], at[k - 1][1]) + ", " + n.text);   // mạch yếu 50 came out as "a little under 50"
                return n.end;
            }
            if (reading && !n.point && n.value >= 30 && n.value <= 600 && ofPerson(k) && (u == null || name.equals("%")) && !at(n.end).equals("tuổi") && !at(n.end).equals("giây") && (beats || !counted)) { tell(k, n.end, n.text); return n.end; }
            if (pair && !weight) return 0;
            // hai lăm is 25 and nothing else, whatever comes after it: phòng hai lăm, từ hai lăm lên năm mươi miligam
            if (u == null && n.odd && !n.loose && tok[n.end - 1].endsWith("ăm") && BEHIND.contains(tok[n.end - 1]) && !tok[k].equals("một")) { put(k, n.end, n.text); return n.end; }
            if (u == null && n.odd && !n.loose && BEHIND.contains(tok[n.end - 1]) && (COUNTED.contains(at(n.end)) || at(n.end).equals("tuổi") || ROOM.contains(before(k)))) { put(k, n.end, n.text); return n.end; }
            if (u == null && n.odd && !n.loose && n.value > 100 && (COUNTED.contains(at(n.end)) || at(n.end).equals("bước") || at(n.end).equals("tuổi"))) { put(k, n.end, n.text); return n.end; }   // trăm hai mươi ngày; cả trăm người is no number
            if (u == null || !(n.odd || SMALL.contains(name) || at(n.end - 1).startsWith("rư")) || name.equals("viên") && !n.odd) return 0;
            if (!n.odd && n.value < 1000 && name.equals("ml") && e > n.end + 1 && !at(n.end + 1).equals("xi") && !at(n.end - 1).startsWith("rư") && (at(n.end).equals("xê") || at(e - 1).startsWith("l") && !at(e - 1).equals("li"))) return 0;   // năm mi li lít, mười xê xê: ViNormalizer writes them, and Hãy cho stays
            put(k, e, n.text + (name.equals("%") ? "" : " ") + name);
            return e;
        }

        /** uống được một trăm rưỡi | nước, hai trăm | nước tiểu */
        boolean drunk(int k, int e) {
            if (at(e + 1).equals("tiểu")) return true;
            for (int q = k; q > k - 6; q--) if (before(q).isEmpty() || DRUNK.contains(before(q))) return !before(q).isEmpty();
            return false;
        }

        /** a reading: Mạch của bác 72 came out as "the pulse of No. 72", đo được 90/60 as "60 mmHg's 90"; with là the number is a value. mạch bác 72 -> mạch của bác là 72 */
        void tell(int k, int to, String text) {
            int p = PERSON.contains(before(k)) ? k - 1 : named(k - 1) ? k - 2 : -1;
            if (p >= 0 && done <= at[p][0] && !(before(p).equals("của") && p == k - 1)) {
                String who = tok[p] + (p == k - 1 ? "" : " " + tok[k - 1].substring(0, 1).toUpperCase(Locale.ROOT) + tok[k - 1].substring(1));
                put(p, to, (before(p).equals("của") ? "" : "của ") + who + " là " + text);
            } else put(k, to, (before(k).isEmpty() || before(k).equals("nay") && before(k - 1).equals("hôm") || NO_BE.contains(before(k)) && !(before(k).equals("được") && before(k - 1).equals("đo")) || number(before(k)) ? "" : "là ") + text);
        }

        /** bác | 72, bác Hai | 72, bác Lan | 72 */
        boolean ofPerson(int k) { return before(k).equals("spo2") || before(k).equals("oxy") || before(k).equals("mạch") && !VESSEL.contains(before(k - 1)) || PERSON.contains(before(k)) || named(k - 1) || PERSON.contains(before(k - 1)) && !before(k).isEmpty() && !NO_BE.contains(before(k)) && !number(before(k)); }

        /** nhiệt độ 36,8 độ came out as the temperature of the air */
        void body(int named, int k) {
            if (!tok[named].equals("nhiệt") || at(named + 2).equals("cơ") || done > at[named][0]) return;
            for (int q = named + 2; q < k; q++) if (NOT_BODY.contains(tok[q])) return;
            put(named, named + 2, Character.isUpperCase(s.charAt(at[named][0])) ? "Thân nhiệt" : "thân nhiệt");
        }

        /** ba tám rưỡi, ba tám năm, ba tám phẩy năm -> 38,5 độ; ba tám | hai ngày rồi */
        int fever(int k, int named) {
            if (tok[k].matches("3[5-9][.,][0-9]|4[0-2][.,][0-9]") && !number(before(k))) { body(named, k); return 0; }
            if (!(tok[k].equals("ba") || tok[k].equals("bốn") || tok[k].equals("3") || tok[k].equals("38"))) return 0;
            if (number(before(k)) && !named(k - 1)) return 0;
            Num n = tens(k, true);
            if (n == null || n.value < 35 || n.value > 42 || at(k + 1).equals("năm")) return 0;   // sốt ba năm trước
            int e = n.end; String x = at(e);
            Num up = x.isEmpty() ? null : tens(e, true);
            if (up != null && up.value == n.value + 1 && !COUNTED.contains(at(up.end))) {   // ba tám ba chín, ba chín bốn mươi
                body(named, k);
                put(k, at(up.end).equals("độ") ? up.end + 1 : up.end, n.text + "-" + up.text + " độ");
                return at(up.end).equals("độ") ? up.end + 1 : up.end;
            }
            if (x.equals("độ") || POINT.contains(x)) { body(named, k); return 0; }   // ViNormalizer and value()
            if (HALF.contains(x)) { body(named, k); put(k, e + 1, n.text + ",5 độ"); return e + 1; }
            if (isDigit(x) && !tensAfter(e + 1) && !COUNTED.contains(at(e + 1))) { body(named, k); put(k, e + 1, n.text + "," + DIGIT.get(x) + " độ"); return e + 1; }
            if (COUNTED.contains(x) || !n.odd) return 0;   // sốt ba năm ngày
            body(named, k);
            put(k, e, n.text + " độ");
            return e;
        }

        /** a number of a blood pressure: 120, trăm hai, một hai mươi, một ba lăm, mười hai (120) */
        Num mmHg(int k) {
            if (k >= w || !(isDigit(tok[k]) || tok[k].equals("mười") || tok[k].equals("trăm") || digit(tok[k].charAt(0)))) return null;
            if (tok[k].equals("một") && first(at(k + 1)) && !at(k + 2).equals("trăm")) {   // one twenty, one three five
                Num r = tens(k + 1, true);
                if (r != null) return new Num(100 + (int) r.value, r.end).odd();
            }
            if (tok[k].matches("[0-9]{1,2}[.,][0-9]")) return new Num(Double.parseDouble(tok[k].replace(',', '.')), tok[k], k + 1);
            Num n = whole(k, true);
            if (n == null || n.loose || n.value < 4 || n.value > 26) return n;
            // mười ba rưỡi trên tám rưỡi, mười hai phẩy năm trên tám: 135/85, 125/80
            if (HALF.contains(at(n.end))) return new Num(n.value + 0.5, "", n.end + 1);
            boolean tenth = POINT.contains(at(n.end)) && isDigit(at(n.end + 1)) && !isDigit(at(n.end + 2)) && !tensAfter(n.end + 2);
            return tenth ? new Num(n.value + DIGIT.get(at(n.end + 1)) / 10.0, "", n.end + 2) : n;
        }

        /** Mười hai trên tám ạ, Đo được mười bốn trên chín: a blood pressure when nothing else is said but whose and when; read as 8分の12. Not of xẹt, a date */
        int alone(int k) {
            for (int q = k; !before(q).isEmpty(); q--) if (!ALONE.contains(before(q))) return 0;
            Num high = mmHg(k), low = high == null || !at(high.end).equals("trên") || at(high.end + 1).isEmpty() ? null : mmHg(high.end + 1);
            if (low == null || !at(low.end).isEmpty() && !SAID_AFTER.contains(at(low.end)) && !taken(low.end)) return 0;
            double h = high.value, l = low.value;
            if (h >= 8 && h <= 26 && l >= 4 && l <= 16 && h - l >= 3) { h = Math.round(h * 10); l = Math.round(l * 10); }
            else if (h < 80 || h > 260 || l < 40 || l > 140 || h - l < 20) return 0;
            put(k, low.end, (Character.isUpperCase(s.charAt(at[k][0])) ? "Huyết áp " : "huyết áp ") + (int) h + "/" + (int) l + " mmHg");
            return low.end;
        }

        /** huyết áp của bác một trăm sáu, trên hơn một trăm bảy: 160, 170 (came out as 106, 100) */
        int upper(int k, Num n) {
            if (!n.odd || number(before(k)) || before(k).equals("phần") || n.value < 70 || n.value > 260 || COUNTED.contains(at(n.end)) || at(n.end).equals("tuổi") || unit(n.end) != null && !unit(n.end)[0].equals("mm")) return 0;
            put(k, n.end, n.text);
            return n.end;
        }

        /** một trăm ba mươi trên tám mươi, một trăm ba mươi tám mươi, mười hai trên tám -> 130/80, 130/80, 120/80 */
        int pressure(int k, int named) {
            Num high = mmHg(k);
            if (high == null) return 0;
            if (at(high.end).equals("phần") && at(high.end + 1).equals("trăm")) return 0;   // Huyết áp ổn, cho một trăm tám mươi phần trăm: 180%, was 180/100
            int e = high.end; boolean over = OVER.contains(at(e)), slash = e < w && s.substring(at[e - 1][1], at[e][0]).trim().equals("/");
            // trên một trăm bốn mươi dưới chín mươi: the upper and the lower one, unless it is a limit (... thì báo)
            boolean both = before(k).equals("trên") && at(e).equals("dưới") && done <= at[k - 1][0];
            if (over || both) e++;
            Num low = at(e).isEmpty() && !slash ? null : mmHg(e);
            // một trăm ba mươi tám lăm is 130/85 and một trăm hai chín tám 120/98: the last digit of the upper number belongs to the lower one
            String x = tok[high.end - 1], y = at(e);
            if (!over && !both && high.end - 1 > k && first(x) && isDigit(y) && !y.equals("không") && (BEHIND.contains(y) || low != null && low.end == e + 1)
                    && (int) high.value % 10 == DIGIT.get(x) && !ODD.contains(tok[e - 2]) && (high.value >= 100 || tok[e - 2].equals("mươi"))) {
                int h = (int) high.value - DIGIT.get(x), l = 10 * DIGIT.get(x) + DIGIT.get(y);
                if (l >= 40 && h - l >= 15) { high = new Num(h, e - 1); low = new Num(l, e + 1); }
            }
            if (low == null) return over ? 0 : upper(k, high);
            double h = high.value, l = low.value;
            if (h <= 26 && l <= 16 && h >= 7 && l >= 4) { h = Math.round(h * 10); l = Math.round(l * 10); }
            else if (h >= 70 && l <= 12 && l >= 4) l = Math.round(l * 10);
            if (h < 60 || h > 260 || l < 30 || l > 160 || l >= h || !over && COUNTED.contains(at(low.end))) return 0;
            if (both && (l < 40 || l > 110 || h < 80 || at(low.end).equals("là"))) return 0;
            if (both && at(low.end).equals("thì")) { put(k, low.end, (int) h + " hoặc dưới " + (int) l); return low.end; }
            boolean unit = at(low.end).startsWith("mm") || at(low.end).startsWith("mi");
            if (both) { put(k - 1, low.end, "là " + (int) h + "/" + (int) l + (unit ? "" : " mmHg")); return low.end; }
            // Huyết áp 80/50 thì gọi bác sĩ: "50分の80"; with nếu it is a limit. uống thuốc huyết áp 80/50 thì ...: the medicine for it
            if (at(low.end).equals("thì") && !WHEN.contains(at(low.end + 1)) && !(at(low.end + 1).equals("hôm") || at(low.end + 1).equals("bây"))) {
                boolean said = false;
                for (int q = named; joined[q] && q > 0; q--) said |= NO_IF.contains(tok[q - 1]) && !(tok[q - 1].equals("khi") && (before(q - 1).equals("trước") || before(q - 1).equals("sau")));
                if (!joined[named] && done <= at[named][0]) put(named, named + 1, Character.isUpperCase(s.charAt(at[named][0])) ? "Nếu huyết" : "nếu huyết");
                else if (!said && named > 0 && done <= at[named - 1][0]) put(named - 1, named + 1, s.substring(at[named - 1][0], at[named - 1][1]) + ", nếu huyết");
            }
            // dưới 90/60, thấp hơn 90/60 came out as "under 60 mmHg", cao quá 170/100 as "over 170/100"
            boolean less = before(k).equals("hơn") && before(k - 1).equals("thấp"), under = before(k).equals("dưới") && !DOWN.contains(before(k - 1));
            if ((less || under) && done <= at[less ? k - 2 : k - 1][0]) put(less ? k - 2 : k - 1, k, "là dưới");
            else if (FEEL.contains(before(k)) && done <= at[k - 1][0]) put(k - 1, k, s.substring(at[k - 1][0], at[k - 1][1]) + ",");
            tell(k, low.end, (int) h + "/" + (int) l + (unit ? "" : " mmHg"));   // 90/60 alone came out as "60 to 90", "90 of 60 people"
            return low.end;
        }
    }
}
