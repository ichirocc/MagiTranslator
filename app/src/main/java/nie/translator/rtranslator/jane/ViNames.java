package nie.translator.rtranslator.jane;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The people named in a Vietnamese sentence: bà Yamada, Yamada san. The rows of SourceWords, ViRequests and FixedTerms know a person by the
 * bare word (bà ngất năm phút rồi). With a name behind it two sentences in three were left as they were, and the translation model read
 * "Bà Yamada tỉnh rồi." (she has come to) as 亡くなりました and 気絶しました (106 of 165 own sentences, 2026-12-31). So a text is read without its
 * names, and each name goes back to where its person is said first.
 */
final class ViNames {
    private ViNames() {}

    private static final String START = "(?<![\\p{L}-])", END = "(?![\\p{L}\\p{N}-])",
            TITLE = "[Ôô]ng cụ|[Bb]à cụ|[Bb]ệnh nhân|[Nn]gười bệnh|[Bb]ác s[ĩỹ]|[Yy] tá|[Đđ]iều dưỡng|[Hh]ộ lý|[Ôô]ng|[Bb]à|[Cc]ụ|[Bb]ác|[Cc]ô|[Cc]hú|[Cc]hị|(?<!(?<!\\p{L})(?:tiếng|[Nn]gười|[Nn]ước) )[Aa]nh",
            // ông bà Yamada are two people
            ONE = "(?<!(?<!\\p{L})(?:[Ôô]ng|[Bb]à|[Aa]nh) )",
            // her title, her name, or Yamada san. Not bác Sĩ, Bà Rịa (a town). Not em Lan either: em alone is mostly the one who speaks
            PERSON = "(?:" + ONE + "(" + TITLE + ")(?! (?:Sĩ|Sỹ|Rịa|Nà)(?!\\p{L}))((?: \\p{Lu}(?:[\\p{Ll}'-][\\p{L}'-]{0,20})?){1,4}(?: san)?)|(\\p{Lu}[a-zâêôơư]{1,15} san))" + END;
    /** a vowel, a consonant and a vowel in one word: yamada, sato, never a Vietnamese syllable */
    private static final String VOWEL = "[aeiouyâêôơư]", CONSONANT = "[bcdfghjklmnpqrstvwxz]", FOREIGN = CONSONANT + "{0,2}" + VOWEL + "{1,2}" + CONSONANT + "{1,3}" + VOWEL + "[a-zâêôơư]{0,10}",
            // cho bà insulin: what she is given is not her name
            NO_NAME = "(?!(?:oxy|oxi|insulin|vitamin|covid|corona|tivi|video|radio|karaoke|menu|cola|coca|soda|cacao|robot|camera|email|facebook|zalo|omega|canxi|kali|protein|paracetamol|panadol|aspirin|morphine|metformin"
            + "|ofuro|omutsu|toire|kaigo|udon|soba|ramen|sushi|miso|natto|tofu|sake|matcha|kimono|yukata|futon|tatami|pajama|pijama|yogurt|salad|banana)(?!\\p{L}))";
    private static final Pattern SMALL = Patterns.of(START + ONE + "((?:" + TITLE + "|[Ee]m) )(" + NO_NAME + FOREIGN + "(?: " + NO_NAME + FOREIGN + ")?)" + END),
            // Yamada xăng: san written as the word for petrol (đưa takahashi xăng vào phòng ăn: carry Takahashi's petrol to the dining room). Not xe honda xăng
            SAN = any(START + "(?<!(?:xe|máy) )" + NO_NAME + "(" + FOREIGN + "?)[ -]?(?:san|xăng|xan|săng)" + END + "(?! (?:sẻ|bằng|hô|lấp|phẳng)(?!\\p{L}))"),
            NAMED = Patterns.of(START + PERSON),
            // nằm yên nhé bà Yamada
            BEFORE_CALL = Patterns.of("(?<!\\p{L})(?:nhé|nha|nhá|nghe|nghen|hen|ha|không|hông|chưa|thôi|vậy|đâu|giờ|ạ|rồi|đi|hả|đó|đấy|nào|nè|này|à|nhỉ),? $"),
            OTHER_CALL = any("(?<!\\p{L})(?:ơi|thưa)(?!\\p{L})"),
            // gọi bác sĩ giúp em Yamada san
            HELP_ME = Patterns.of("(?<=^|[.!?\\n]\\s?)((?:(?!(?:(?:[Đđ]ể )?(?:[Tt]ôi|[Ee]m|[Cc]on|[Cc]háu|[Mm]ình|[Cc]húng)|[Tt]ụi|[Bb]ọn)(?!\\p{L}))[^.!?\\n]{2,90} giúp|[Gg]iúp) (?:em|con|cháu|tôi|mình)(?: với| nhé| nha)?),? " + PERSON + "(?=\\s*(?:[.!…]|$))"),
            // Chị Lan nhờ em đo nhiệt độ, Em bảo chị Lan lấy thuốc, Em tìm chị Lan, Mẹ chị Lan: the rows know by her name that she is not the one spoken to
            ASKS_ANOTHER = Patterns.of(START + "(?:tìm|[Mm]ẹ|[Bb]ố|[Mm]á|[Cc]ha|[Pp]hòng|[Qq]uần áo)(?: của)? " + PERSON + "|" + START + PERSON + " (?:(?:đã|vừa|mới|có|muốn|định) )?(?:nhờ|xin lỗi|cảm ơn|cám ơn|hỏi xin|hỏi|xin|mượn|vay|chúc|kêu) (?:em|cháu|con|tôi|mình|tớ|chị|anh|cô|chú|bạn|bác|ông|bà|cụ)(?!\\p{L})"
                    + "|(?<=^|[.!?,\\n]\\s?)(?:[Ee]m|[Cc]háu|[Cc]on|[Tt]ôi|[Mm]ình) (?:(?:đã|vừa|mới|có) )?(?:(?:bảo|nói|khuyên|hỏi|xin phép|xin|chỉ|chỉ cho) " + PERSON + "|(?:xin lỗi|cảm ơn|cám ơn|chào) " + PERSON + " rồi(?!\\p{L})|cho " + PERSON + " (?:mượn|vay)(?!\\p{L}))"),
            // có gì thì bà Yamada gọi con nhé: she is the one asked; read as 山田さんを呼んでください (call her)
            ASKED_IF = Patterns.of("(?<=^|[.!?\\n]\\s?)([^.!?\\n]{2,80}?)(?:,? thì|(?<=(?:[Cc]ó|[Cc]ần) (?:chuyện |việc |vấn đề )?gì)),? " + PERSON + " (?=(?:hãy|đừng|cứ|nhớ) "
                    + "|(?:gọi|nói|bảo|báo|kêu|bấm|nhấn|chỉ|ngồi|nằm|nghỉ|uống|ăn|mặc|đắp|vịn|bám|giơ|đi|dừng|đợi|chờ)(?!\\p{L})[^.!?\\n]*(?<!\\p{L})(?:nhé|nha|nhá|nghe|nghen|nhen|hen|ạ)\\s*(?:[.!…]|$))"),
            // mời bà Yamada vào: please come in; read as 山田さんをお呼びします
            INVITED = Patterns.of("(?<=^|[.!?\\n]\\s?)((?:(?:[Ee]m|[Cc]on|[Cc]háu) )?(?:[Xx]in |[Kk]ính )?[Mm]ời) " + PERSON + " (?=(?:vào|ngồi|lên|ra|xuống|qua|sang|đi|theo|nằm|đứng)(?!\\p{L}))");

    private static Pattern any(String regex) { return Patterns.of(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE); }

    /** {@code rules} of a text with names in it */
    static String read(String text, UnaryOperator<String> rules) {
        String t = spelled(text);
        Unnamed u = unnamed(t);
        if (u == null) return rules.apply(t);
        if (!u.others) {
            t = calledFirst(HELP_ME, t);
            u = unnamed(t);
        }
        String r = read(t, u, rules);
        return OTHER_CALL.matcher(r).find() ? r : calledFirst(INVITED, calledFirst(ASKED_IF, r));
    }

    private static String read(String t, Unnamed u, UnaryOperator<String> rules) {
        if (u.unclear) return asNamed(t, rules);
        String r = rules.apply(u.text);
        if (r.equals(u.text)) return t;
        for (Map.Entry<String, String> n : u.names.entrySet()) {
            String who = n.getKey(), name = n.getValue();
            boolean san = !name.startsWith(" "), again = san && !u.more;   // Yamada san may be a man: no bà is left behind
            int at = said(who, r, 0);
            if (at < 0) {   // đi ngủ thôi bà, con xin phép thay tã cho bà nhé: the rows leave out the one spoken to
                String as = u.called ? null : asNamed(t, rules);
                if (as != null && !as.equals(t) || u.names.size() > 1 || u.others || r.indexOf(' ') < 0) return as == null ? t : as;
                return (san ? name : capital(who) + name) + " ơi, " + r.substring(0, 1).toLowerCase(Locale.ROOT) + r.substring(1);
            }
            do {
                String rest = r.substring(at);
                if (rest.startsWith(" ấy")) rest = rest.substring(3);
                String head = r.substring(0, san ? at - who.length() : at) + name;
                r = head + rest;
                at = again ? said(who, r, head.length()) : -1;
            } while (at >= 0);
        }
        return r;
    }

    /** bà Yamada ơi, có gì thì gọi con nhé: the person of the first find is called before what is asked of her */
    private static String calledFirst(Pattern asked, String t) {
        Matcher m = asked.matcher(t);
        if (!m.find()) return t;
        boolean san = m.group(4) != null;
        String who = san ? m.group(4) : capital(m.group(2)) + m.group(3), what = m.group(1);
        if (asked == INVITED) what = "mời" + (san ? "" : " " + m.group(2).toLowerCase(Locale.ROOT)) + " ";
        else {
            Matcher first = NAMED.matcher(what);
            if (!first.lookingAt() || first.group(3) == null) what = what.substring(0, 1).toLowerCase(Locale.ROOT) + what.substring(1);
            if (asked == ASKED_IF) what += " thì ";
        }
        return t.substring(0, m.start()) + who + " ơi, " + what + t.substring(m.end());
    }

    /** the rules with the names left in, or the text itself when that breaks a name (cẩn thận kẻo ngã Yamada) */
    private static String asNamed(String t, UnaryOperator<String> rules) {
        String as = rules.apply(t);
        for (Matcher m = NAMED.matcher(t); m.find(); )
            if (!as.contains(m.group()) && (m.group(3) != null || !as.contains(capital(m.group())) && !as.contains(m.group().substring(0, 1).toLowerCase(Locale.ROOT) + m.group().substring(1)))) return t;
        return as;
    }

    private static String capital(String w) { return w.substring(0, 1).toUpperCase(Locale.ROOT) + w.substring(1); }

    /** names in small letters (the speech model writes no others) get their capital, and what was heard for san is written san */
    private static String spelled(String t) {
        Matcher m = SMALL.matcher(t);
        StringBuffer b = new StringBuffer(t.length());
        while (m.find()) {
            StringBuilder name = new StringBuilder(m.group(2));
            for (int i = 0; i < name.length(); i++) if (i == 0 || name.charAt(i - 1) == ' ') name.setCharAt(i, Character.toUpperCase(name.charAt(i)));
            m.appendReplacement(b, Matcher.quoteReplacement(m.group(1) + name));
        }
        m = SAN.matcher(m.appendTail(b).toString());
        b = new StringBuffer(t.length());
        while (m.find()) m.appendReplacement(b, Matcher.quoteReplacement(capital(m.group(1)) + " san"));
        return m.appendTail(b).toString();
    }

    /** the end of the first {@code word} said in {@code t} at or after {@code from}, or -1 */
    private static int said(String word, String t, int from) {
        for (int i = from, e; (e = i + word.length()) <= t.length(); i++)
            if (t.regionMatches(true, i, word, 0, word.length()) && (i == 0 || !Character.isLetter(t.charAt(i - 1))) && (e == t.length() || !Character.isLetter(t.charAt(e)))) return e;
        return -1;
    }

    /** a text without its names: bà Yamada tỉnh rồi, Yamada san tỉnh rồi are bà tỉnh rồi */
    static final class Unnamed {
        final String text;
        private final Map<String, String> names = new LinkedHashMap<>();   // bà => " Yamada"; bà => "Yamada san" when bà is not said
        private final Set<Integer> ends = new HashSet<>();
        private boolean unclear, called, more;
        private final boolean others;

        private Unnamed(String t, Matcher m) {
            Set<String> titles = new HashSet<>();
            for (Matcher all = NAMED.matcher(t); all.find(); ) if (all.group(1) != null) titles.add(all.group(1).toLowerCase(Locale.ROOT));
            boolean man = said("ông", t, 0) >= 0 && said("bà", t, 0) < 0;
            String standIn = man && !titles.contains("ông") || titles.contains("bà") ? titles.contains("ông") ? "cụ" : "ông" : "bà";
            others = OTHER_CALL.matcher(t).find();
            unclear = ASKS_ANOTHER.matcher(t).find();
            StringBuilder b = new StringBuilder(t.length());
            int last = 0;
            do {
                boolean san = m.group(3) != null;
                String who = san ? standIn : m.group(1).toLowerCase(Locale.ROOT), name = san ? m.group(3) : m.group(2), had = names.putIfAbsent(who, name);
                if (had == null ? said(who, t.substring(0, m.start()), 0) >= 0 : !had.equals(name)) unclear = true;   // bà ơi, bà Yamada đâu rồi: two people
                b.append(t, last, san ? m.start() : m.end(1));
                if (san) b.append(b.length() == 0 || b.toString().matches("(?s).*[.!?\\n]\\s*") ? capital(who) : who);
                ends.add(b.length());
                called = !others && (m.start() == 0 || BEFORE_CALL.matcher(t.substring(0, m.start())).find() && t.substring(m.end()).matches("[\\s.!?…]*"));
                last = m.end();
            } while (m.find());
            text = b.append(t, last, t.length()).toString();
            more = said(standIn, t, 0) >= 0;
        }

        /** the first find of {@code m} that is not the person alone: that word is the one named (Bà = おばあさん, Bác ơi = すみません) */
        boolean find(Matcher m) {
            while (m.find()) if (!ends.contains(m.end()) && !m.group().endsWith(" ơi")) return true;
            return false;
        }
    }

    /** null when nobody is named */
    static Unnamed unnamed(String t) {
        Matcher m = NAMED.matcher(t);
        return m.find() ? new Unnamed(t, m) : null;
    }
}
