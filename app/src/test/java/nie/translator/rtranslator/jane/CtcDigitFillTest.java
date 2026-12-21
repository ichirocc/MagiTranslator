package nie.translator.rtranslator.jane;

/** Plain Java, run by the release workflow: magi.423 a number the TDT left out put back from CTC (setting ctcDigitFill) */
public class CtcDigitFillTest {
    static int failures = 0;
    static void eq(String got, String want, String what) {
        boolean ok = want == null ? got == null : want.equals(got);
        System.out.println((ok ? "ok   " : "FAIL ") + what + " -> " + got);
        if (!ok) failures++;
    }

    public static void main(String[] args) {
        eq(CtcDigitFill.fill("一二三五。", "一二三4五。"), "一二三四五。", "device magi.419: 4 put back as kanji");
        eq(CtcDigitFill.fill("一、二、三、五。", "一二三4五"), "一、二、三、四、五。", "separator repeated, punctuation ignored");
        eq(CtcDigitFill.fill("1、2、3、5", "1、2、3、4、5"), "1、2、3、4、5", "ASCII between separate numbers");
        eq(CtcDigitFill.fill("1 2 3 5", "１ ２ ３ ４ ５"), "1 2 3 ４ 5", "fullwidth equal to ASCII, written as CTC");
        eq(CtcDigitFill.fill("1235", "12345"), null, "inside a digit run: ambiguous, left");
        eq(CtcDigitFill.fill("三五", "三十五"), null, "place-value kanji inserted: magnitude change, left");
        eq(CtcDigitFill.fill("一人", "一万人"), null, "place-value kanji (万) inserted: left");
        eq(CtcDigitFill.fill("三十五", "三十四五"), null, "next to a place-value kanji: left");
        eq(CtcDigitFill.fill("12、5", "12、3、5"), "12、3、5", "separate tokens with separators");
        eq(CtcDigitFill.fill("1235", "123、4、5"), null, "different tokens: left");
        eq(CtcDigitFill.fill("会社の前で", "車の前で"), null, "会社の vs 車の: no change");
        eq(CtcDigitFill.fill("慢性腎臓病が進んだ進行すると", "慢性腎臓病が進行すると"), null, "CTC shorter: no change");
        eq(CtcDigitFill.fill("今度は全て入れた。", "今ドアて。"), null, "different text: no change");
        eq(CtcDigitFill.fill("寒気で氷点下5度です", "寒気で氷点下度です"), null, "CTC missing the number: no change");
        eq(CtcDigitFill.fill("一二三五。", "一二三あ五。"), null, "not a number: no change");
        eq(CtcDigitFill.fill("一二三五。", "一二三4五です。"), null, "a second difference: no change");
        eq(CtcDigitFill.fill("一二三", "一二三四"), null, "at the end: no change");
        eq(CtcDigitFill.fill("氷点下度です", "氷点下5度です"), null, "neighbours not numbers: no change");
        eq(CtcDigitFill.fill("一二三四五。", "一二三四五。"), null, "same: nothing");
        eq(CtcDigitFill.fill("一二三五。", "一二34五。"), null, "CTC 34 is one run, not 三 plus 4: no change");
        eq(CtcDigitFill.inserted("一二三五。", "一二三四五。"), "四", "logged number");
        eq(CtcDigitFill.inserted("1、2、3、5", "1、2、3、4、5"), "4", "logged number (ASCII)");
        if (failures > 0) { System.out.println(failures + " failed"); System.exit(1); }
        System.out.println("all ok");
    }
}
