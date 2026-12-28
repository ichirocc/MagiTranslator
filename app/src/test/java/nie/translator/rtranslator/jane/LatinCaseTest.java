package nie.translator.rtranslator.jane;

import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.Collections;

import org.junit.After;
import org.junit.Test;

public class LatinCaseTest {
    @After
    public void clear() {
        LatinCase.set("a", Collections.<String>emptyList());
        LatinCase.set("b", Collections.<String>emptyList());
    }

    @Test
    public void theUsersCapitalsComeBack() {
        LatinCase.set("a", Arrays.asList("BPSD", "ADL", "iPad", "移乗", "ok"));
        assertEquals("BPSD。", LatinCase.restore("bpsd。"));
        assertEquals("ADLの評価とiPadで", LatinCase.restore("adlの評価とipadで"));
        assertEquals("ok です", LatinCase.restore("ok です"));
    }

    @Test
    public void onlyAWordOfItsOwnInSmallLetters() {
        LatinCase.set("a", Collections.singletonList("ADL"));
        assertEquals("badly", LatinCase.restore("badly"));
        assertEquals("Adl", LatinCase.restore("Adl"));
        assertEquals("adl2", LatinCase.restore("adl2"));
    }

    @Test
    public void eachTableReplacesOnlyItsOwnWords() {
        LatinCase.set("a", Collections.singletonList("BPSD"));
        LatinCase.set("b", Collections.singletonList("ADL"));
        LatinCase.set("a", Collections.<String>emptyList());
        assertEquals("bpsd ADL", LatinCase.restore("bpsd adl"));
    }
}
