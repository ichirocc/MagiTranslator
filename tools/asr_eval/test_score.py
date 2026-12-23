import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import score
import make_sheet

def ok(c, m):
    print(('ok   ' if c else 'FAIL ') + m)
    return c

r = [ok(score.edits('あいう', 'あいう') == (0, 0, 0), 'same text: no edits'),
     ok(score.edits('あいうえ', 'あいう') == (0, 1, 0), 'one dropped'),
     ok(score.tail_lost(score.norm('行きましたよ。'), score.norm('行きました')), 'the end lost'),
     ok(not score.tail_lost(score.norm('行きましたよ。'), score.norm('行きましたよ')), 'the end kept'),
     ok(score.norm('８億５０００万、円。') == '8億5000万円', 'normalised: width and punctuation'),
     # magi.432
     ok(not score.tail_lost(score.norm('行きました'), score.norm('行きました、それから帰ります')), 'words added after: the end not lost'),
     ok(not score.head_lost(score.norm('行きました'), score.norm('ええと、あの、行きました')), 'words added before: the start not lost'),
     ok(score.head_lost(score.norm('行きました'), score.norm('きました')), 'the start lost'),
     ok(score.norm('カード') != score.norm('カド'), 'the long vowel mark is kept'),
     ok(make_sheet.hyps_from_log_lines(['I/asr: asr_12.m4a: こんにちは']) == {'asr_12.m4a': 'こんにちは'}, 'log line with the text right after the file name'),
     ok(make_sheet.hyps_from_log_lines(['D/x saved /sdcard/asr_3.m4a (2.1 s) text: おはよう']) == {'asr_3.m4a': 'おはよう'}, 'log line with a path and words before the text'),
     ok(score.score([{'file': 'a', 'ref': 'あいう', 'hyp': 'あいう'}, {'file': 'b', 'ref': '', 'hyp': 'x'}])['n'] == 1, 'rows with no ref skipped')]
raise SystemExit(0 if all(r) else 1)
