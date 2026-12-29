package nie.translator.rtranslator.voice_translation._text_translation;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Setting photoSecond (trial, off by default): the printed lines of a photo are read a second time by another model
 * (PhotoSecondTpu), and where the two readings differ in a number, its unit or a negation the place is offered to the
 * user beside the piece of the photo (PhotoFixSearch). The text itself stays ML Kit's: nothing is changed without a tap.
 */
final class PhotoSecond {
    static final String KEY = "photoSecond";
    static final int MAX = 6, MAX_ROWS = 80;
    /** a line the two read less alike than this is another line, a drawing or a stamp: not compared */
    static final double SAME_LINE = 0.6;
    private static final int MAX_CHANGE = 6, AROUND = 8;
    private static final String KANJI_NUMBERS = "〇一二三四五六七八九十百千半";
    /** differ in shape only; read either way the reader sees the same thing */
    private static final String[] TWINS = {"一ー", "二ニ", "三ミ", "八ハ", "千チ", "〇○", "〇O", "一-", "一—", "十+"};
    private static final Pattern UNIT_END = Pattern.compile(".*[0-9][ 　]*[A-Za-z%℃㎎㎖㏄°]{0,3}$");
    private static final Pattern NEGATION = Pattern.compile("な[いしくかけ]|せん|ず|ぬ|未|不|無|非|禁|否|中止|止め");

    private PhotoSecond() {}

    /**
     * The rows worth a second look, those with a digit first; at most {@link #MAX_ROWS}, as places in {@code rows}.
     * @param whole the rows before crossed out characters were taken out, null when none were: a row that lost some still shows them
     */
    static List<Integer> wanted(List<PhotoMarks.Row> rows, List<PhotoMarks.Row> whole) {
        List<Integer> digits = new ArrayList<>(), others = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            PhotoMarks.Row r = rows.get(i);
            if (r.vertical() || r.chars.size() < 2 || r.corners == null || !PhotoLines.hasContent(r.line.text)) continue;
            if (whole != null) {
                boolean untouched = false;
                for (PhotoMarks.Row w : whole) untouched |= w == r;
                if (!untouched) continue;
            }
            (r.line.text.chars().anyMatch(Character::isDigit) ? digits : others).add(i);
        }
        digits.addAll(others);
        return digits.size() > MAX_ROWS ? new ArrayList<>(digits.subList(0, MAX_ROWS)) : digits;
    }

    /** Where a row lies, for the reader: {centre x, centre y, width, height, degrees}, a little wider than its characters. */
    static double[] box(float[] c) {
        double wx = (c[2] - c[0] + c[4] - c[6]) / 2, wy = (c[3] - c[1] + c[5] - c[7]) / 2;
        double hx = (c[6] - c[0] + c[4] - c[2]) / 2, hy = (c[7] - c[1] + c[5] - c[3]) / 2;
        double w = Math.hypot(wx, wy), h = Math.hypot(hx, hy);
        return new double[]{(c[0] + c[2] + c[4] + c[6]) / 4, (c[1] + c[3] + c[5] + c[7]) / 4, w + h * WIDER, h * (1 + HIGHER), Math.toDegrees(Math.atan2(wy, wx))};
    }

    /**
     * Of the line's height: added to the width and to the height. On six made-up pages (CPU version of the model, boxes
     * around the ink) 98.7% of the letters were read right with these, 96.2% with nothing added: a tight box loses the ends.
     */
    static final double WIDER = 0.8, HIGHER = 0.3;

    /** How alike two readings of a line are (0 to 1), whatever the width of the characters and the spaces. */
    static double alike(String a, String b) {
        String x = plain(a), y = plain(b);
        int[] row = new int[y.length() + 1];
        for (int i = 0; i < x.length(); i++) for (int j = 0, corner = 0; j < y.length(); j++) {
            int above = row[j + 1];
            row[j + 1] = x.charAt(i) == y.charAt(j) ? corner + 1 : Math.max(above, row[j]);
            corner = above;
        }
        return x.length() + y.length() == 0 ? 1 : 2.0 * row[y.length()] / (x.length() + y.length());
    }

    private static String plain(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC).replaceAll("\\s", "");
    }

    /**
     * @param text    the text of the photo
     * @param chars   its characters ({@code line} counts the rows from 1) and their places in the text (PhotoFix.places)
     * @param reads   the second reading of each row, null where there is none
     * @param offered changes already offered
     */
    static List<PhotoFix.Candidate> find(String text, List<PhotoFix.Char> chars, int[] places, String[] reads, List<PhotoFix.Candidate> offered) {
        int[] at = new int[chars.size()];   //the place of each character in the text
        java.util.Arrays.fill(at, -1);
        for (int i = places.length - 1; i >= 0; i--) if (places[i] >= 0) at[places[i]] = i;
        List<PhotoFix.Candidate> found = new ArrayList<>();
        for (int from = 0, to; from < chars.size(); from = to) {
            int row = chars.get(from).line;
            to = from;
            while (to < chars.size() && chars.get(to).line == row) to++;
            if (row < 1 || row > reads.length || reads[row - 1] == null) continue;
            StringBuilder line = new StringBuilder();
            List<Integer> of = new ArrayList<>();   //of each letter of the line its place in the text
            boolean known = true;
            for (int k = from; k < to; k++) {
                String s = chars.get(k).text;
                if (s.trim().isEmpty()) continue;
                known &= at[k] >= 0;
                for (int n = 0; n < s.length(); n++) of.add(at[k] + n);
                line.append(s);
            }
            String read = reads[row - 1].replaceAll("\\s", "");
            if (!known || line.length() == 0 || alike(line.toString(), read) < SAME_LINE) continue;
            for (PhotoFix.Candidate c : differences(text, line.toString(), of, read)) {
                boolean taken = false;
                for (PhotoFix.Candidate o : offered) taken |= meets(c, o);
                for (PhotoFix.Candidate o : found) taken |= meets(c, o);
                if (!taken) found.add(c);
            }
        }
        while (found.size() > MAX) {   //numbers stay
            int last = found.size() - 1;
            for (int i = last; i >= 0; i--) if (!found.get(i).number) { last = i; break; }
            found.remove(last);
        }
        return found;
    }

    private static boolean meets(PhotoFix.Candidate a, PhotoFix.Candidate b) {
        return a.start < b.start + Math.max(1, b.before.length()) && b.start < a.start + Math.max(1, a.before.length());
    }

    private static List<PhotoFix.Candidate> differences(String text, String line, List<Integer> of, String read) {
        int n = line.length(), m = read.length();
        int[][] same = new int[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) for (int j = m - 1; j >= 0; j--)
            same[i][j] = equal(line.charAt(i), read.charAt(j)) ? same[i + 1][j + 1] + 1 : Math.max(same[i + 1][j], same[i][j + 1]);
        List<PhotoFix.Candidate> out = new ArrayList<>();
        int i = 0, j = 0;
        while (i < n || j < m) {
            if (i < n && j < m && equal(line.charAt(i), read.charAt(j))) { i++; j++; continue; }
            int a = i, b = j;
            while ((i < n || j < m) && !(i < n && j < m && equal(line.charAt(i), read.charAt(j)))) {
                if (j >= m || (i < n && same[i + 1][j] >= same[i][j + 1])) i++; else j++;
            }
            String before = line.substring(a, i), after = read.substring(b, j);
            if (before.length() > MAX_CHANGE || after.length() > MAX_CHANGE) continue;
            boolean number = number(line, a, i, before, after);
            if (!number && !negation(line, a, i, before, after)) continue;
            //an addition goes behind the letter before it, or before the first
            int start = before.isEmpty() ? (a > 0 ? of.get(a - 1) + 1 : of.get(0)) : of.get(a);
            int end = before.isEmpty() ? start : of.get(i - 1) + 1;
            if (end < start) continue;
            if (!before.isEmpty() && !after.isEmpty()) {   //138m [ -> 138ml: a space inside a number or its unit goes as well
                int k = start;
                while (k > 0 && (text.charAt(k - 1) == ' ' || text.charAt(k - 1) == '　')) k--;
                if (k > 0 && k < start && latin(text.charAt(k - 1)) && latin(after.charAt(0))) start = k;
            }
            String was = text.substring(start, end);
            if (was.indexOf('\n') >= 0 || was.indexOf('\t') >= 0) continue;
            int left = start, right = end;
            while (left > 0 && start - left < AROUND && text.charAt(left - 1) != '\n' && text.charAt(left - 1) != '\t') left--;
            while (right < text.length() && right - end < AROUND && text.charAt(right) != '\n' && text.charAt(right) != '\t') right++;
            String head = text.substring(left, start), tail = text.substring(end, right);
            out.add(new PhotoFix.Candidate(start, was, after, head + was + tail, head + after + tail, number, head.length()));
        }
        return out;
    }

    /** a figure, a mark between two figures, or the unit behind one */
    private static boolean number(String line, int from, int to, String before, String after) {
        String b = Normalizer.normalize(before, Normalizer.Form.NFKC), f = Normalizer.normalize(after, Normalizer.Form.NFKC);
        if (b.equals(f)) return false;
        for (String t : TWINS) if (t.contains(before) && t.contains(after) && before.length() == 1 && after.length() == 1) return false;
        if (figure(b) || figure(f)) return true;
        String head = Normalizer.normalize(line.substring(0, from), Normalizer.Form.NFKC);
        boolean behind = !head.isEmpty() && UNIT_END.matcher(head).matches();
        if (!behind) return false;
        boolean inside = to < line.length() && Character.isDigit(line.charAt(to)) && Character.isDigit(line.charAt(from - 1));
        if (inside) return !(b + f).replace(",", "").isEmpty();   //1000 and 1,000 are the same
        //a unit has letters of its own: 12個 and 12箇 count, a comma behind a number does not
        return (b + f).codePoints().anyMatch(c -> Character.isLetter(c) || c == '%' || c == '°');
    }

    private static boolean latin(char c) {
        return c < 128 && Character.isLetterOrDigit(c);
    }

    private static boolean figure(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isDigit(s.charAt(i)) || KANJI_NUMBERS.indexOf(s.charAt(i)) >= 0) return true;
        return false;
    }

    /** the change makes or takes away a negation */
    private static boolean negation(String line, int from, int to, String before, String after) {
        String head = line.substring(Math.max(0, from - 3), from), tail = line.substring(to, Math.min(line.length(), to + 3));
        return count(head + before + tail) != count(head + after + tail);
    }

    private static int count(String s) {
        java.util.regex.Matcher m = NEGATION.matcher(s);
        int n = 0;
        while (m.find()) n++;
        return n;
    }

    private static boolean equal(char a, char b) {
        return a == b || Normalizer.normalize(String.valueOf(a), Normalizer.Form.NFKC).equals(Normalizer.normalize(String.valueOf(b), Normalizer.Form.NFKC));
    }
}
