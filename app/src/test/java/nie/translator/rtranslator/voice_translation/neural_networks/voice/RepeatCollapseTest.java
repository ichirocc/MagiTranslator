package nie.translator.rtranslator.voice_translation.neural_networks.voice;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class RepeatCollapseTest {
    @Test public void twiceWithPeriods() {
        assertEquals("お薬を飲みましょう。", RepeatCollapse.collapse("お薬を飲みましょう。お薬を飲みましょう。"));
    }
    @Test public void threeTimesWithSpaces() {
        assertEquals("体位変換をします", RepeatCollapse.collapse("体位変換をします 体位変換をします 体位変換をします"));
    }
    @Test public void shortRepetitionKept() {
        assertEquals("ゆっくりゆっくり", RepeatCollapse.collapse("ゆっくりゆっくり"));
    }
    @Test public void differentSentencesKept() {
        String s = "お薬を飲みましょう。お水を飲みましょう。";
        assertEquals(s, RepeatCollapse.collapse(s));
    }
    @Test public void nullAndShort() {
        assertEquals(null, RepeatCollapse.collapse(null));
        assertEquals("こんにちは", RepeatCollapse.collapse("こんにちは"));
    }
}
