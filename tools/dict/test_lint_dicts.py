"""Tests for lint_dicts.py with words written for this test (and one check of the real dictionaries)."""
import io
import os
import sys
import tempfile
import unittest
from contextlib import redirect_stdout

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import lint_dicts as L  # noqa: E402

JA_NE = "#!jane ja-ne-terms\n車いす\tह्वीलचियर\n車椅子\tह्वीलचियर\n準備\tतयारी\n手首\tनाडी\n脈拍\tनाडी\n"
NE_JA = "#!jane ne-ja-terms\nह्वीलचियर\t車椅子\nतयारी\t用意\nनाडी\t脈拍\n"
PHRASES = "#!jane phrases\nおはよう\tशुभ प्रभात\n"


class LintTest(unittest.TestCase):
    def setUp(self):
        self.d = tempfile.mkdtemp()
        self.put("ja_ne_terms.tsv", JA_NE)
        self.put("ne_ja_terms.tsv", NE_JA)
        self.put("phrases.tsv", PHRASES)

    def put(self, name, text):
        path = os.path.join(self.d, name)
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w", encoding="utf-8") as f:
            f.write(text)

    def run_main(self, *flags):
        out = io.StringIO()
        with redirect_stdout(out):
            code = L.main([self.d] + list(flags))
        return code, out.getvalue()

    def test_without_review_file_every_disagreement_is_reported(self):
        errors, warnings, hidden = L.lint(self.d)
        self.assertEqual(errors, [])
        self.assertEqual(len(warnings), 3)      # 車いす, 準備, 手首
        self.assertEqual(hidden, [])
        self.assertEqual(self.run_main(), (0, "0 errors, 3 warnings\n"))   # the summary line is unchanged

    def test_variant_and_synonym_are_hidden_shift_is_still_reported(self):
        self.put(L.REVIEWED, "# comment\n車いす\tह्वीलचियर\t車椅子\tvariant\n準備\tतयारी\t用意\tsynonym\tnote\n"
                             "手首\tनाडी\t脈拍\tshift\twrist or pulse\n")
        errors, warnings, hidden = L.lint(self.d)
        self.assertEqual(errors, [])
        self.assertEqual(len(hidden), 2)
        self.assertEqual(len(warnings), 1)
        self.assertIn("手首", warnings[0])
        self.assertIn("native review", warnings[0])
        code, text = self.run_main("--warnings")
        self.assertEqual(code, 0)
        self.assertNotIn("車いす", text)
        self.assertTrue(text.endswith("0 errors, 1 warnings (2 reviewed two-way pairs not shown)\n"))
        self.assertIn("ok    terms: 車いす", self.run_main("--warnings", "--all")[1])

    def test_a_row_stops_counting_when_the_dictionary_changes(self):
        self.put(L.REVIEWED, "準備\tतयारी\t用意\tsynonym\n")
        self.put("ne_ja_terms.tsv", NE_JA.replace("用意", "支度"))
        _, warnings, hidden = L.lint(self.d)
        self.assertEqual(hidden, [])
        self.assertTrue(any("準備 -> तयारी, but तयारी -> 支度" in w for w in warnings))   # reported again
        self.assertTrue(any("stale row" in w and "用意" in w for w in warnings))

    def test_bad_rows_are_warnings_and_hide_nothing(self):
        self.put(L.REVIEWED, "準備\tतयारी\t用意\tfine\n準備\tतयारी\n車いす\tह्वीलचियर\t車椅子\tvariant\n"
                             "車いす\tह्वीलचियर\t車椅子\tsynonym\n")
        errors, warnings, hidden = L.lint(self.d)
        self.assertEqual(errors, [])
        self.assertEqual(len(hidden), 1)
        self.assertEqual(sum("not used" in w for w in warnings), 3)   # unknown class, 2 columns, same pair twice
        self.assertTrue(any(w.startswith("terms: 準備") for w in warnings))

    def test_review_file_never_hides_an_error(self):
        self.put(L.REVIEWED, "車いす\tह्वीलचियर\t車椅子\tvariant\n")
        self.put("ja_ne_terms.tsv", JA_NE + "ह्वीलचियर\t車いす\n")   # columns swapped
        code, text = self.run_main()
        self.assertEqual(code, 1)
        self.assertIn("ERROR", text)

    def test_published_dictionaries(self):
        # the repository's own files: no error, no stale or unusable review row, every hidden pair is a real one
        d = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "dictionaries")
        if not os.path.isfile(os.path.join(d, L.REVIEWED)):
            self.skipTest("no review file")
        errors, warnings, hidden = L.lint(d)
        self.assertEqual(errors, [])
        self.assertEqual([w for w in warnings if w.startswith(L.REVIEWED)], [])
        self.assertGreater(len(hidden), 0)


if __name__ == "__main__":
    unittest.main()
