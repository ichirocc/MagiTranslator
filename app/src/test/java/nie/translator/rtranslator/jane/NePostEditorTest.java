package nie.translator.rtranslator.jane;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class NePostEditorTest {
    /** magi.210: a case ending written twice is written once; words that end in the same letters are left alone */
    @Test
    public void doubledPostpositionCollapsed() {
        assertEquals("बिरामीलाई पानी दिनुहोस्।", NePostEditor.edit("बिरामीलाईलाई पानी दिनुहोस्।"));
        assertEquals("घरको ढोका", NePostEditor.edit("घरकोको ढोका"));
        assertEquals("मामा आमामा", NePostEditor.edit("मामा आमामा"));
        assertEquals("उहाँलाई", NePostEditor.edit("उहाँलाई"));
    }
}
