"""asr_eval: list saved recordings into a TSV to fill in (file, hyp, ref, note). Usage: make_sheet.py AUDIO_DIR OUT.tsv [--log LOG]"""
import os, re, sys


def hyps_from_log(path):
    """file name -> recognised text, from log lines that name an asr_*.m4a and carry text after ': ' (best effort)"""
    out = {}
    if not path:
        return out
    with open(path, encoding='utf-8', errors='replace') as f:
        return hyps_from_log_lines(f)


def hyps_from_log_lines(lines):
    out = {}
    pat = re.compile(r'(asr_[^\s/:]+\.m4a)[^:]*:\s(.+)$')   # magi.432: "asr_1.m4a: text" was missed
    for line in lines:
        m = pat.search(line)
        if m:
            out[m.group(1)] = m.group(2).strip()
    return out


def main(argv):
    if len(argv) < 3:
        print(__doc__); return 2
    audio, out = argv[1], argv[2]
    log = argv[argv.index('--log') + 1] if '--log' in argv else None
    hyps = hyps_from_log(log)
    files = sorted(f for f in os.listdir(audio) if f.startswith('asr_') and f.endswith('.m4a'))
    old = {}
    if os.path.exists(out):   # keep what was already written
        for row in read_sheet(out):
            old[row['file']] = row
    filled = 0
    with open(out, 'w', encoding='utf-8') as f:
        f.write('file\thyp\tref\tnote\n')
        for name in files:
            r = old.get(name, {})
            hyp = r.get('hyp') or hyps.get(name, '')
            filled += not r.get('hyp') and bool(hyps.get(name))   # magi.432: only the rows the log filled
            f.write('\t'.join([name, clean(hyp), clean(r.get('ref', '')), clean(r.get('note', ''))]) + '\n')
    print(f'{len(files)} recordings, {filled} with a text from the log -> {out}')
    return 0


def clean(s):
    return (s or '').replace('\t', ' ').replace('\n', ' ').strip()


def read_sheet(path):
    with open(path, encoding='utf-8') as f:
        head = f.readline().rstrip('\n').split('\t')
        for line in f:
            cells = line.rstrip('\n').split('\t')
            yield dict(zip(head, cells + [''] * (len(head) - len(cells))))


if __name__ == '__main__':
    sys.exit(main(sys.argv))
