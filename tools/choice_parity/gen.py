"""Takes the choice between two languages out of Recognizer.java as it is and puts it into Harness.java, where the models
are made up: python3 gen.py REPO OUT.java"""
import re
import sys

repo, out = sys.argv[1:]
src = open(repo + '/app/src/main/java/nie/translator/rtranslator/voice_translation/neural_networks/voice/Recognizer.java', encoding='utf-8').read()


def block(start):
    """from `start` to the end of its braces; braces in strings, characters and comments do not count"""
    i = src.index(start)
    depth, j = 0, src.index('{', i)
    while True:
        m = re.compile(r'//[^\n]*|/\*.*?\*/|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])\'|[{}]', re.S).search(src, j)
        depth += {'{': 1, '}': -1}.get(m.group(0), 0)
        j = m.end()
        if depth == 0:
            return src[i:j]


# the made-up models carry the constants of the real ones
for name, line in {'ParakeetJa': 'FIRST_DUAL_MIN_SCORE = -0.3;', 'ParakeetNe': 'ASK_BELOW = -0.16;|TAKE_FROM = -0.5;|CLEAR_WORDS = 3;|CLEAR_FROM = -0.3;',
                   'VietAsr': 'TAKE_WORDS = 3;|TAKE_FROM = -0.3;|TAKE_OVER_SURE = -0.2;'}.items():
    real = open(repo + '/app/src/main/java/nie/translator/rtranslator/voice_translation/neural_networks/voice/' + name + '.java', encoding='utf-8').read()
    for l in line.split('|'):
        if ' ' + l not in real:
            sys.exit(name + ' no longer has ' + l + ': change Harness.java.in and flow/choose.rs')

methods = [block('    ' + m) for m in (
    'private boolean hearTwo(', 'private void compareChoice(', 'private boolean loaded(', 'private void describe(', 'private Boolean leadTwo(', 'private boolean give(', 'private ParakeetJa.Result hearJapaneseInDual(', 'private boolean decideTwo(', 'private static final class Heard ', 'private Heard heardAs(',
    'private String usable(', 'private static void noteHeard(', 'private static VietAsr.Result noted(', 'private boolean nepaliFirstInDual(', 'private void takeNepali(', 'private ParakeetJa.Result orNeBase(',
    'private boolean vietnameseFirstInDual(', 'private boolean speaksOnly(', 'private boolean ownLanguageFirst(', 'private boolean parakeetFirstInDual(',
    'static boolean sparse(', 'static boolean japaneseScript(', 'private static int letters(', 'private static String bareLanguage(', 'private static class DataContainer')]
text = open(repo + '/tools/choice_parity/Harness.java.in', encoding='utf-8').read().replace('/*METHODS*/', '\n\n'.join(methods))
text = text.replace('@Nullable ', '').replace('android.util.Log', 'Log').replace('nie.translator.rtranslator.tools.CpuSplit', 'CpuSplit')
text = text.replace('nie.translator.rtranslator.tools.PrivacyLog', 'PrivacyLog').replace('nie.translator.rtranslator.plamo.PlamoEngine', 'PlamoEngine')
open(out, 'w', encoding='utf-8').write(text)
