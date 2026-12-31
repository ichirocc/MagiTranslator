"""Takes the steps of a recording out of Recorder.java as they are (the loop of the audio thread, the cuts, the end) and
puts them into Harness.java, where the microphone, the detectors and the clock are made up: python3 gen.py REPO OUT.java"""
import re
import sys

repo, out = sys.argv[1:]
src = open(repo + '/app/src/main/java/nie/translator/rtranslator/voice_translation/neural_networks/voice/Recorder.java', encoding='utf-8').read()


def block(start, text=src):
    """from `start` to the end of its braces"""
    i = text.index(start)
    depth, j = 0, text.index('{', i)
    while True:
        # braces in strings, characters and comments do not count
        m = re.compile(r'//[^\n]*|/\*.*?\*/|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])\'|[{}]', re.S).search(text, j)
        depth += {'{': 1, '}': -1}.get(m.group(0), 0)
        j = m.end()
        if depth == 0:
            return text[i:j]


def between(a, b, text=src):
    i = text.index(a)
    return text[i:text.index(b, i)]


methods = [block(m) for m in (
    'private void executeEnd()', 'private void executeDismiss()', 'private void clearPartCounts()', 'private float[] copyVoice(', 'private float[] soFarVoice(',
    'private void executeSkip(long now) {', 'private void executeSkip(long now, int', 'private void executePhrase(long now) {', 'private void executePhrase(long now, boolean atCap, String reason) {',
    'private void executePhrase(long now, boolean atCap, String reason, int cutAt)', 'private int getMBufferSize()', 'private int getMBufferRangeSize(', 'private int cutFlags()',
    'private CutRule.State cutState(long now)', 'private boolean phraseGateOpen()', 'private void compareRust(', 'private void resetAudioState()', 'private long lastVoiceMillis()',
    'private boolean speechLately(', 'public void midHeard(')]
loop = block('if (mAudioRecord != null) {\n                        int prevVoiceLength')
loop = loop.replace('Recorder.this::readAudio', 'this::readAudio')
loop = loop.replace('long[] found = midCutFound;', 'mCallback.later();\n                        long[] found = midCutFound;', 1)
assert 'mCallback.later();' in loop
hearing = block('private boolean isHearingVoice(')
automatic = between('            boolean confirmed = noiseGate.startConfirmed(nearSpeech);', '        }else{\n            // the recording runs until', hearing)
button = between('            long nowMillis = System.currentTimeMillis();', '\n        }\n    }', hearing)
names = '''soFarMillis soFarSkip soFarPart speculatedVoice endAtSentence midSentenceCut speculate midToken midStartIndex midBusy midCutFound midLead sentenceSaid sentenceNow
aheadToken aheadHandedAt mVoiceStartedMillis manualLastSpeechMillis partSpeechReads partVoicedReads partMaxVoicing partCarried partLeadSpoken phraseCutMillis
partSpeechStartMillis phraseSplitting keepListening manualSessionStartMillis lastRecognisedSpeechMillis silenceDroppedMs lastReopenMillis deadWindows nsHeldOff
DEAD_LEVEL reopenRecord recordBroken autoSpeechReads autoMaxVoicing autoCounting autoSpeechStartMillis lastVoiceUnvoiced silenceLoggedMillis windowMaxLevel
windowFarVoices mLastVoiceHeardMillis SPECULATE_QUIET_MILLIS SENTENCE_QUIET_MILLIS SO_FAR_QUIET_MILLIS headIndex tailIndex startVoiceIndex readSize
isManualMode isRecording steadyCut latencyGuards nearRunSamples sinceAutoEnd endedEarly cutInVoice AUTO_PART_CAP_MILLIS cutState rustRecorder missedFound
MANUAL_PRE_ROLL_SECONDS VAD_FRAME_SIZE SECOND_LOOK_READS windowVadAsked userStartMillis DEAD_CHECK_MILLIS pendingStart mBuffer mBufferShort ring sampleRate'''.split()
fields = []
for n in names:
    m = re.search(r'\n    (?:(?:private|static|final|volatile|protected|public) )*[\w.<>\[\]]+ (?:\w+(?: = [^;,]*)?, )*' + n + r'\b[^;(]*(?:\([^;]*)?;', src)
    if not m:
        sys.exit('no field ' + n)
    if m.group(0) not in fields:
        fields.append(m.group(0))
text = open(repo + '/tools/recorder_parity/Harness.java.in', encoding='utf-8').read()
for k, v in {'FIELDS': ''.join(fields), 'METHODS': '\n\n'.join(methods), 'LOOP': loop, 'AUTOMATIC': automatic, 'BUTTON': button}.items():
    text = text.replace('/*' + k + '*/', v)
open(out, 'w', encoding='utf-8').write(text.replace('System.currentTimeMillis()', 'clock').replace('android.util.Log', 'Log')
                                       .replace('Voicing.periodicity(buffer, begin, end, sampleRate)', 'r.nextDouble()'))
