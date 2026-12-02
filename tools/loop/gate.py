"""Local gate for one loop iteration of checker (validator) work.

Runs, in order: false-alarm count on dictionaries/phrases.tsv, recall on injected errors, the Python metric tests,
the pure-Java library test, and Java/Python validator parity. Fails if any test fails, parity has a mismatch,
the false-alarm count rises or any injected-error "missed" count rises versus tools/loop/baseline.json.
--update rewrites the baseline after a passing run (commit it with the change).
"""
import glob, json, os, re, subprocess, sys

os.environ['LC_ALL'] = 'C.UTF-8'
BASE = 'tools/loop/baseline.json'
J = 'app/src/main/java/nie/translator/rtranslator/jane'
T = 'app/src/test/java/nie/translator/rtranslator/jane'


def run(cmd, **kw):
    r = subprocess.run(cmd, shell=isinstance(cmd, str), capture_output=True, text=True, **kw)
    return r.returncode, r.stdout + r.stderr


def main():
    fails = []
    _, out = run([sys.executable, 'tools/loop/fa_count.py'])
    fa = int(out.split()[0])
    _, out = run([sys.executable, 'tools/eval/inject_errors.py'])
    missed = {f'{m[0]} {m[1]}': int(m[2]) for m in re.findall(r"\('(\S+)', '(\S+)'\) \d+ missed (\d+)", out)}
    code, out = run([sys.executable, '-I', 'tools/eval/test_metrics.py'])
    if code: fails.append('test_metrics.py\n' + out[-800:])
    srcs = ' '.join(glob.glob(f'{J}/*.java') + glob.glob(f'{J}/ir/*.java') + glob.glob(f'{J}/text/*.java'))
    code, out = run(f'rm -rf /tmp/loopjt && javac -encoding UTF-8 -d /tmp/loopjt {srcs} {T}/JaNeLibraryTest.java {T}/ValidatorParityDump.java')
    if code: fails.append('javac\n' + out[-800:])
    else:
        code, out = run('java -Dfile.encoding=UTF-8 -cp /tmp/loopjt:app/src/main/assets nie.translator.rtranslator.jane.JaNeLibraryTest')
        if code or 'ALL PASSED' not in out: fails.append('JaNeLibraryTest\n' + out[-800:])
        code, out = run('java -Dfile.encoding=UTF-8 -cp /tmp/loopjt nie.translator.rtranslator.jane.ValidatorParityDump '
                        'tools/eval/testset_seed.tsv --testset tools/eval/testsets/test_v1_candidates.tsv '
                        'docs/eval/outputs/*.tsv > /tmp/loop_vd.tsv && python3 -I tools/eval/check_validator_parity.py /tmp/loop_vd.tsv')
        if code or ' 0 mismatches' not in out: fails.append('parity\n' + out[-800:])
    base = json.load(open(BASE)) if os.path.exists(BASE) else None
    print(f'false alarms: {fa}' + (f' (baseline {base["fa"]})' if base else ''))
    if base:
        if fa > base['fa']: fails.append(f'false alarms rose {base["fa"]} -> {fa}')
        for k, v in missed.items():
            b = base['missed'].get(k)
            if b is not None and v > b: fails.append(f'recall: {k} missed rose {b} -> {v}')
            elif b is not None and v != b: print(f'  recall {k}: {b} -> {v}')
    if fails:
        print('GATE FAILED'); [print(' -', f) for f in fails]; sys.exit(1)
    if '--update' in sys.argv or not base:
        json.dump({'fa': fa, 'missed': missed}, open(BASE, 'w'), indent=1, sort_keys=True); print('baseline updated')
    print('GATE OK')


main()
