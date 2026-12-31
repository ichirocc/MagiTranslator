package nie.translator.rtranslator.jane;

import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Japanese <-> Vietnamese by PLaMo 3 Translate, one sentence without a conversation: what the model reads, its words, the
 * checks of the answer and the second draw. In the retry slot, so that the ja <-> ne conversation stays in the cache.
 * With the setting rustPlamo in Rust (magi-text src/plamo/vi.rs), and beside it with rustTextCompare, as PlamoTranslator.
 * Plain Java; the app's Translator gives the model and the settings.
 */
public final class JaViTranslator {
    private final TextCompletion model;
    /** the ja -> vi terms {Japanese, Vietnamese}; the same list as long as nothing changed in it */
    private final Supplier<List<String[]>> terms;
    /** what happened, for the log: no text */
    private final Consumer<String> log;

    /** setting plamoTightJaCap: fewer tokens into Japanese */
    public boolean tightJaCap;
    /** setting latencyGuards: an answer with a sentence too few is kept, no other engine is asked */
    public boolean keepShorter;
    /** setting safetyCheck */
    public boolean safetyCheck;

    public JaViTranslator(TextCompletion model, Supplier<List<String[]>> terms, Consumer<String> log) {
        this.model = model;
        this.terms = terms;
        this.log = log;
    }

    /** what PLaMo and Nano read for a ja<->vi text: "có đau đâu" as "không đau đâu", 8時10分前 as 7時50分 */
    public static String read(String text, String src) {
        return "ja".equals(src) ? JaNumberPhrases.closed(JaNumberPhrases.forVietnamese(JaNormalizer.dropUnread(text))) : ViEnds.mark(text, ViNormalizer.forViJa(text));
    }

    /** the words of a ja<->vi text that PLaMo and Nano are given with their translation */
    public static List<Glossary.Term> hints(String read, String src, String tgt, List<String[]> terms) {
        return FixedTerms.add(src, tgt, read, "ja".equals(src) && read != null ? Glossary.longestHints(read, terms) : new ArrayList<>());
    }

    /** the model asked by the Java's way; what it answers is taped for the Rust beside it when {@code tape} is set */
    private final class Asked {
        final PlamoTranslator.Remote alone = PlamoTranslator.only.get(), far = PlamoTranslator.remote;
        final Consumer<String> draft;
        final RustPlamo.Tape tape;

        Asked(Consumer<String> draft, RustPlamo.Tape tape) { this.draft = draft; this.tape = tape; }

        private String taped(String answer, String what, String... args) {
            if (tape != null) tape.add(answer == null ? "-" : "=" + answer, what, args);
            return answer;
        }

        String far(String src, String tgt, String read) {
            PlamoTranslator.Remote r = alone != null ? alone : far;
            if (r == null) return null;
            String got = null;
            try { got = r.complete(src, tgt, read, null); } catch (RuntimeException ignored) {}   //the mode never stops a translation
            return taped(got, alone != null ? "alone" : "far", src, tgt, read);
        }

        String complete(String prompt, int most, int repeats) throws Exception {
            String[] args = {String.valueOf(PlamoTranslator.SLOT_RETRY), prompt, String.valueOf(most), String.valueOf(repeats), draft == null ? "" : "="};
            try {
                String out = model.complete(PlamoTranslator.SLOT_RETRY, prompt, most, draft == null ? null
                        : part -> draft.accept(PlamoPrompt.clean(Normalizer.normalize(part, Normalizer.Form.NFC))), repeats, PlamoPrompt.STOPS);
                return taped(out == null ? "" : out, "complete", args);
            } catch (Exception e) {
                if (tape != null) tape.add(RustPlamo.failed(e), "complete", args);
                throw e;
            }
        }

        String again(String prompt, int most) throws Exception {
            String[] args = {String.valueOf(PlamoTranslator.SLOT_RETRY), prompt, String.valueOf(most)};
            try {
                String out = model.draw(PlamoTranslator.SLOT_RETRY, prompt, most, AGAIN_TEMPERATURE, AGAIN_SEED, PlamoPrompt.STOPS);
                return taped(out == null ? "" : out, "draw", args).trim();
            } catch (Exception e) {
                if (tape != null) tape.add(RustPlamo.failed(e), "draw", args);
                throw e;
            }
        }
    }

    private static final float AGAIN_TEMPERATURE = 0.4f;
    private static final long AGAIN_SEED = 1;

    /** @param draft gets the text so far while it is written, null: none
     *  @return null: not by this model (another engine translates) */
    public String translate(String text, String src, String tgt, Consumer<String> draft) throws Exception {
        int m = MagiText.mode();
        if (text == null || m == MagiText.OFF) return translateJava(text, src, tgt, new Asked(draft, null));
        if (RustPlamo.on && m != MagiText.COMPARE) {
            Exception[] thrown = {null};
            RustPlamo.Done done = RustPlamo.run(asked(draft, thrown), fields(text, src, draft));
            if (done != null) {
                if (done.how.equals("=")) return done.text();
                if (done.how.equals("-")) return null;
                throw thrown[0] != null ? thrown[0] : new IllegalStateException(done.how.substring(1));
            }
        }
        return m == MagiText.ON ? translateJava(text, src, tgt, new Asked(draft, null)) : translateBoth(text, src, tgt, draft);
    }

    private List<String> fields(String text, String src, Consumer<String> draft) {
        return new ArrayList<>(Arrays.asList("text", text, "from", src, "to", "ja".equals(src) ? "vi" : "ja",
                "books", Glossary.givenHints(terms.get()) + " " + UserGlossary.given(),
                "tight_ja_cap", flag(tightJaCap), "keep_shorter", flag(keepShorter), "safety_check", flag(safetyCheck && SafetyCheck.enabled()),
                "alone", flag(PlamoTranslator.only.get() != null), "draft", flag(draft != null)));
    }

    private static String flag(boolean b) { return b ? "1" : ""; }

    /** what the Rust asks, answered by the models */
    private RustPlamo.Asked asked(Consumer<String> draft, Exception[] thrown) {
        Asked models = new Asked(draft, null);
        return (what, a) -> {
            try {
                String r;
                switch (what) {
                    case "far": r = models.alone != null ? null : models.far(a[0], a[1], a[2]); break;
                    case "alone": r = models.far(a[0], a[1], a[2]); break;
                    case "complete": r = models.complete(a[1], Integer.parseInt(a[2]), Integer.parseInt(a[3])); break;
                    case "draw": r = models.again(a[1], Integer.parseInt(a[2])); break;
                    case "parts": log.accept(a[0]); r = null; break;
                    default: throw new IllegalArgumentException(what);
                }
                return r == null ? "-" : "=" + r;
            } catch (Exception e) {
                thrown[0] = e;
                return RustPlamo.failed(e);
            }
        };
    }

    /** the Java's way, and the Rust's beside it with the same answers of the models */
    private String translateBoth(String text, String src, String tgt, Consumer<String> draft) throws Exception {
        List<String> fields = fields(text, src, draft);
        RustPlamo.Tape tape = new RustPlamo.Tape(Arrays.asList("parts", PlamoTranslator.remote == null ? "far" : "parts"));
        String out = null, how = "=";
        try {
            return out = translateJava(text, src, tgt, new Asked(draft, tape));
        } catch (Exception e) {
            how = RustPlamo.failed(e);
            throw e;
        } finally {
            RustPlamo.Done done = RustPlamo.run(tape, fields);
            String java = how.equals("=") ? out == null ? "-" : "=" + out : how;
            MagiText.compared("plamo_vi", java, done == null ? null : (done.how.equals("=") ? "=" + done.text() : done.how)
                    + (tape.over() ? "" : "\nasked otherwise: " + tape.other), text);
        }
    }

    private String translateJava(String text, String src, String tgt, Asked models) throws Exception {
        boolean fromJa = "ja".equals(src), ruling = models.alone != null;
        //what the model reads: set phrases it misreads, written so that it reads them right (8時10分前 -> 7時50分, thứ ba -> thứ Ba)
        String read = read(text, src);
        String prompt = PlamoPrompt.build(src, tgt, read, null, hints(read, src, tgt, terms.get()), !fromJa);
        int most = !fromJa && tightJaCap ? PlamoTranslator.maxTokens(read, true, true)   //magi.351
                : 48 + 2 * read.getBytes(StandardCharsets.UTF_8).length;   //bounds a looping output
        //high-accuracy mode (setting bigTr, off by default): the larger model outside the phone first, the phone's own when it gives nothing
        String out = models.far(src, tgt, read);
        if (out != null && out.trim().isEmpty()) out = null;
        if (ruling && out == null) return null;
        //a number changed or a "not" lost: the larger model would say the same again, so the phone's own translates the sentence
        if (!ruling && out != null && (SafetyCheck.find(src, tgt, text, out) != null || fromJa && SourceNumbers.lost(read, out) != null)) {
            log.accept("the larger model's answer failed a check: the phone's own used");
            out = null;
        }
        //magi.337: the times the Japanese says one phrase in a row (走る、走る、走る): the loop guard lets the Vietnamese repeat it
        if (out == null) out = models.complete(prompt, most, fromJa ? nie.translator.rtranslator.jane.ir.Traps.jaRepeats(text) : 0);
        out = out.trim();
        if (!fromJa) out = AddedDay.without(text, out);   //magi.494: 1日1錠 only when a day was spoken of
        if (out.isEmpty()) return null;
        //magi.337 (as ja<->ne): fewer sentences than the source (the second one dropped): HY-MT instead
        if (sentences(text) >= 2 && sentences(out) < sentences(text)) {
            //magi.408 (setting latencyGuards; device 12-20 09:40:46): HY-MT took 36.5 s and made up a sentence while the
            //recognition queue waited. PLaMo's shorter answer is kept
            log.accept(keepShorter ? "sentence dropped: PLaMo's answer kept (latencyGuards)" : "sentence dropped: HY-MT used");
            return keepShorter ? out : null;
        }
        //magi.300: a number of the Japanese lost in the Vietnamese (the check Nano's answers get): HY-MT instead
        String lost = fromJa ? SourceNumbers.lost(read, out) : null;
        if (lost != null) { log.accept("rejected (number " + lost + " lost): HY-MT used"); return null; }
        if (ruling) return out;
        //magi.642: a list sentence (マカオ、マニラ、トマト、ピザ。) lost an item: drawn once more, kept only with every item
        if (fromJa && ListItems.dropped(text, out, "vi")) {
            String again = models.again(prompt, most);
            boolean all = !again.isEmpty() && !ListItems.dropped(text, again, "vi");
            log.accept("list item lost: translated once more, " + (all ? "used" : "no better"));
            if (all) out = again;
        }
        //setting safetyCheck: the unit of a number changed, or a prohibition lost its "not": drawn once more, and kept only
        //when that one is right. Still wrong: the mark "to be checked" is put at the end of the translation
        if (safetyCheck && SafetyCheck.wrong(src, tgt, text, out) != null) {
            String again = models.again(prompt, most);
            if (!fromJa) again = AddedDay.without(text, again);
            boolean right = !again.isEmpty() && sentences(again) >= sentences(out) && SafetyCheck.wrong(src, tgt, text, again) == null
                    && (!fromJa || SourceNumbers.lost(read, again) == null);
            log.accept("safety check: translated once more, " + (right ? "used" : "no better"));
            if (right) out = again;
            else if (SafetyCheck.otherScript(text, out)) return null;
        }
        return out;
    }

    /** magi.337: sentences of a Japanese or Vietnamese text (after 。？！?!.) */
    static int sentences(String t) {
        int k = 0;
        //magi.340 (desk check): a decimal point (37.5度, 1.000) and a pause (Ừ... được) are not a sentence end
        for (String x : t.split("(?<=[。？！?!])|(?<=[^.]\\.)(?![\\d.])")) if (!x.trim().isEmpty() && !x.trim().matches("[\\d.]+")) k++;
        return k;
    }
}
