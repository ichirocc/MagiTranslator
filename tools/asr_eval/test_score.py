import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import score

def ok(c, m):
    print(('ok   ' if c else 'FAIL ') + m)
    return c

r = [ok(score.edits('あいう', 'あいう') == (0, 0, 0), 'same text: no edits'),
     ok(score.edits('あいうえ', 'あいう') == (0, 1, 0), 'one dropped'),
     ok(score.tail_lost(score.norm('行きましたよ。'), score.norm('行きました')), 'the end lost'),
     ok(not score.tail_lost(score.norm('行きましたよ。'), score.norm('行きましたよ')), 'the end kept'),
     ok(score.norm('８億５０００万、円。') == '8億5000万円', 'normalised: width and punctuation'),
     ok(score.score([{'file': 'a', 'ref': 'あいう', 'hyp': 'あいう'}, {'file': 'b', 'ref': '', 'hyp': 'x'}])['n'] == 1, 'rows with no ref skipped')]
raise SystemExit(0 if all(r) else 1)
