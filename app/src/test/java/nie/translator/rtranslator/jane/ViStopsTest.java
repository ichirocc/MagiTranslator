package nie.translator.rtranslator.jane;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class ViStopsTest {
    /** a number and what it counts stay in one sentence; a real break is still found */
    @Test
    public void amountsAreNotCut() {
        String[][] cases = {
                {"tiêm hai mươi lăm đơn vị insulin", "tiêm hai mươi lăm đơn vị insulin"},
                {"nước tiểu bảy trăm rưỡi mi li lít", "nước tiểu bảy trăm rưỡi mi li lít"},
                {"cho bà ăn nửa chén cháo bà không ăn nữa", "cho bà ăn nửa chén cháo. Bà không ăn nữa"},
        };
        for (String[] c : cases) assertEquals(c[1], ViStops.restore(c[0]));
    }
}
