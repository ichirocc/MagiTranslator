#!/usr/bin/env python3
"""Unit tests for the scoring part of eval_wer_cer.py (pure Python: no model, no audio, no numpy).

    python3 -I tools/whisper_ne/test_eval_wer_cer.py
"""
import contextlib
import io
import json
import os
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.dont_write_bytecode = True
sys.path.insert(0, HERE)
import eval_wer_cer as e  # noqa: E402

STORED = os.path.join(HERE, "results_fleurs_ne15.json")
RAW_KEYS = ("wer", "cer", "ref_words", "ref_chars")


def read(path, mode="r"):
    with open(path, mode, encoding=None if "b" in mode else "utf-8") as f:
        return f.read()


class RawScore(unittest.TestCase):
    def test_stored_results_are_reproduced(self):
        """The raw numbers of the committed results file must not move (they are what earlier runs reported)."""
        res = json.loads(read(STORED))
        self.assertTrue(res["systems"])
        for name, v in res["systems"].items():
            s = e.score(zip(res["refs"], v["hyps"]))
            for k in RAW_KEYS:
                self.assertEqual(s[k], v[k], f"{name} {k}")

    def test_raw_norm_keeps_spelling_variants(self):
        self.assertEqual(e.norm("ज़रा\u200dक। १२"), "ज़रा\u200dक 12")
        self.assertNotEqual(e.norm("हाँ"), e.norm("हां"))

    def test_raw_differs_from_normalised_only_by_variants(self):
        s = e.score([("यहाँ छ", "यहां छ")], frozenset())
        self.assertEqual((s["wer"], s["wer_norm"]), (0.5, 0.0))
        self.assertGreater(s["cer"], 0.0)
        self.assertEqual(s["cer_norm"], 0.0)

    def test_a_wrong_word_stays_wrong_when_normalised(self):
        s = e.score([("म घर जान्छु", "मैं घर जाता हूँ")], frozenset())
        self.assertEqual(s["wer"], s["wer_norm"])
        self.assertGreater(s["wer_norm"], 0.0)


class RawEdgeCases(unittest.TestCase):
    """Raw keys on tokenisation edge cases; the expected values are what origin/main returned for the same input."""

    def raw(self, pairs):
        s = e.score(pairs, frozenset())
        return s, tuple(s[k] for k in RAW_KEYS)

    def test_empty_and_punctuation_only_hypothesis(self):
        self.assertEqual(self.raw([("म घर जान्छु", "")])[1], (1.0, 1.0, 3, 9))
        self.assertEqual(self.raw([("म घर जान्छु", "।, ?")])[1], (1.0, 1.0, 3, 9))

    def test_mixed_scripts_and_digits(self):
        s, raw = self.raw([("Kathmandu मा १२ जना", "kathmandu मा 12 जना।")])
        self.assertEqual(raw, (0.0, 0.0, 4, 16))
        self.assertEqual((s["wer_norm"], s["cer_norm"]), (0.0, 0.0))

    def test_one_empty_reference_among_others(self):
        self.assertEqual(self.raw([("", "छ"), ("छ", "छ")])[1], (1.0, 1.0, 1, 1))

    def test_reference_empty_only_after_spelling_normalisation(self):
        for ref in ("\u200d", "\u093c"):
            s, raw = self.raw([(ref, "छ")])
            self.assertEqual(raw, (1.0, 1.0, 1, 1))
            self.assertEqual((s["wer_norm"], s["cer_norm"], s["ref_words_norm"], s["ref_chars_norm"]),
                             (None, None, 0, 0))
            self.assertIn("n/a", e.extra_lines({"s": s})[0])

    def test_no_reference_text_at_all_still_raises(self):
        with self.assertRaises(ZeroDivisionError):
            e.score([("।", "छ")], frozenset())


class Spelling(unittest.TestCase):
    def test_variants(self):
        n = e.norm_spelling
        self.assertEqual(n("हाँ"), n("हां"))                    # chandrabindu / anusvara
        self.assertEqual(n("ज़रा"), "जरा")                       # combining nukta
        self.assertEqual(n("\u0958"), "क")                      # precomposed qa: NFC gives base + nukta
        self.assertEqual(n("\u095c"), "ड")
        for pre, base in (("\u0929", "न"), ("\u0931", "र"), ("\u0934", "ळ")):   # NFC keeps these precomposed
            self.assertEqual(n(pre), base)
            self.assertEqual(n(base + "\u093c"), base)
        self.assertEqual(n("गर्\u200dयो"), n("गर्यो"))            # ZWJ
        self.assertEqual(n("श्री\u200cमान"), "श्रीमान")            # ZWNJ
        self.assertEqual(n("\ufeffछ। ॥ छ, छ?"), "छ छ छ")         # BOM, danda, double danda, punctuation
        self.assertEqual(n("१२३ 45"), "123 45")                 # digits
        self.assertEqual(n("क\u093e\u0901"), n("का\u0902"))

    def test_no_word_is_replaced(self):
        # ne_word_fix.tsv (हाँ -> हजुर, आईना -> ऐना) is a vocabulary change and is not part of the normalisation
        self.assertEqual(e.norm_spelling("हाँ"), "हां")
        self.assertEqual(e.norm_spelling("आईना"), "आईना")
        self.assertNotEqual(e.norm_spelling("कि"), e.norm_spelling("की"))  # vowel length is not folded


class Markers(unittest.TestCase):
    def setUp(self):
        self.m = e.load_markers()

    def rows(self):
        out = []
        for line in read(e.MARKERS_TSV).splitlines():
            if line.strip() and not line.startswith("#"):
                out.append(line.rstrip("\n").split("\t"))
        return out

    def test_table_shape_and_every_row_unverified(self):
        rows = self.rows()
        self.assertGreater(len(rows), 10)
        for c in rows:
            self.assertEqual(len(c), 5, c)
            self.assertIn(c[2], ("0", "1"), c)
            self.assertEqual(c[3], "unverified", c)
            if c[2] == "0":
                self.assertTrue(c[4].startswith("left out:"), c)
        forms = [e.norm_spelling(c[0]) for c in rows]
        self.assertEqual(len(forms), len(set(forms)), "a form is listed twice")
        self.assertEqual(len(self.m), sum(c[2] == "1" for c in rows))

    def test_included_and_left_out(self):
        for w in ("हैं", "में", "नहीं", "और", "मैं"):
            self.assertIn(e.norm_spelling(w), self.m, w)
        self.assertIn(e.norm_spelling("हूं"), self.m)           # anusvara spelling of हूँ
        for w in ("है", "का", "की", "था", "पर", "कर", "क्या", "भी", "किया", "होता", "छ", "को", "मा", "छैन", "र", "थियो", "म", "मै", "हुँ"):
            self.assertNotIn(e.norm_spelling(w), self.m, w)

    def test_bad_rows_are_rejected(self):
        for bad in ("हैं\tछन्\t1\tunverified\n", "हैं\tछन्\tyes\tunverified\tx\n", "अब से\tअब\t1\tunverified\tx\n"):
            with tempfile.NamedTemporaryFile("w", suffix=".tsv", encoding="utf-8", delete=False) as f:
                f.write(bad)
            try:
                with self.assertRaises(ValueError):
                    e.load_markers(f.name)
            finally:
                os.unlink(f.name)


class HindiForms(unittest.TestCase):
    def setUp(self):
        self.m = e.load_markers()

    def test_counts(self):
        h = e.hindi_forms([("म घरमा छु", "मैं घर में हूं।"), ("यो राम्रो छैन", "यो राम्रो छैन")], self.m)
        self.assertEqual((h["hyp_markers"], h["hyp_words"]), (3, 7))
        self.assertEqual((h["ref_markers"], h["ref_words"]), (0, 6))
        self.assertEqual(h["extra_markers"], 3)
        self.assertAlmostEqual(h["hyp_ratio"], 3 / 7)
        self.assertEqual(h["ref_ratio"], 0.0)
        self.assertIs(h["markers_verified"], False)

    def test_a_marker_in_the_reference_is_visible_and_not_extra(self):
        h = e.hindi_forms([("उसले नहीं भन्यो", "उसले नहीं नहीं भन्यो")], self.m)
        self.assertEqual((h["ref_markers"], h["hyp_markers"], h["extra_markers"]), (1, 2, 1))
        h = e.hindi_forms([("उसले नहीं भन्यो", "उसले नहीं भन्यो")], self.m)
        self.assertEqual((h["ref_markers"], h["hyp_markers"], h["extra_markers"]), (1, 1, 0))

    def test_extra_is_per_utterance(self):
        # a marker in another utterance's reference does not excuse one in this hypothesis
        h = e.hindi_forms([("नहीं", "छैन"), ("छैन", "नहीं")], self.m)
        self.assertEqual((h["ref_markers"], h["hyp_markers"], h["extra_markers"]), (1, 1, 1))

    def test_whole_words_only_and_nepali_is_clean(self):
        h = e.hindi_forms([("x", "मेरो घरमा पानी छैन र खाना पनि थिएन है")], self.m)
        self.assertEqual(h["hyp_markers"], 0)
        self.assertEqual(e.hindi_forms([("x", "औरत हमला सेतो")], self.m)["hyp_markers"], 0)

    def test_nepali_letter_v_and_brand_names_are_not_counted(self):
        for t in ("एच.आई.भी. को परीक्षण", "म टी भी हेर्छु ।", "एन.टी.भी.", "उसले किया गाडी किन्यो ।"):
            h = e.hindi_forms([(t, t)], self.m)
            self.assertEqual((h["hyp_markers"], h["ref_markers"]), (0, 0), t)

    def test_empty_hypothesis(self):
        h = e.hindi_forms([("छ", "")], self.m)
        self.assertEqual((h["hyp_words"], h["hyp_ratio"], h["extra_markers"]), (0, 0.0, 0))


class Rescore(unittest.TestCase):
    def run_main(self, argv):
        old, out, err = sys.argv, io.StringIO(), io.StringIO()
        sys.argv = ["eval_wer_cer.py"] + argv
        try:
            with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
                try:
                    e.main()
                    code = 0
                except SystemExit as x:
                    code = x.code
        finally:
            sys.argv = old
        return code, out.getvalue(), err.getvalue()

    def test_rescore_keeps_raw_fields_and_the_input_file(self):
        before = read(STORED, "rb")
        old = json.loads(before.decode("utf-8"))
        with tempfile.TemporaryDirectory() as d:
            dst = os.path.join(d, "o.json")
            code, out, _ = self.run_main(["--rescore", STORED, "--out", dst])
            new = json.loads(read(dst))
        self.assertEqual(code, 0)
        self.assertEqual(read(STORED, "rb"), before)
        self.assertEqual((new["files"], new["refs"]), (old["files"], old["refs"]))
        for name, v in old["systems"].items():
            for k, val in v.items():                    # every old field is still there with the same value
                self.assertEqual(new["systems"][name][k], val, f"{name} {k}")
            added = set(new["systems"][name]) - set(v)
            self.assertEqual(added, {"wer_norm", "cer_norm", "ref_words_norm", "ref_chars_norm", "hindi"})
        self.assertIn("not verified by a native speaker", out)

    def test_exit_code_without_arguments_is_still_2(self):
        code, _, err = self.run_main([])
        self.assertEqual(code, 2)
        self.assertIn("--wavdir", err)

    def test_rescore_rejects_a_file_out_of_step(self):
        with tempfile.TemporaryDirectory() as d:
            p = os.path.join(d, "bad.json")
            with open(p, "w", encoding="utf-8") as f:
                json.dump({"files": ["a"], "refs": ["छ"], "systems": {"s": {"hyps": []}}}, f)
            code, _, _ = self.run_main(["--rescore", p])
        self.assertNotIn(code, (0, 2))


if __name__ == "__main__":
    unittest.main()
