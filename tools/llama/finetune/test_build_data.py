"""build_data.py must not leak held-out examples into training: no dev or test pair appears in a training prompt or
target (as the text to translate, as history, or as a glossary / term example). Plain Python, no model.
run: python3 -I tools/llama/finetune/test_build_data.py"""
import json
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))


def main():
    d = tempfile.mkdtemp()
    # 400 numbered pairs, so history (the previous 1-2 pairs of the file) often sits next to a dev pair
    with open(os.path.join(d, 'phrases.tsv'), 'w', encoding='utf-8') as f:
        for i in range(400):
            f.write(f'文{i:03d}番目の例です\tवाक्य{i:03d} उदाहरण हो\n')
    # term tables whose entries are also dev / test texts: they must not come back as term examples
    with open(os.path.join(d, 'jn.tsv'), 'w', encoding='utf-8') as f:
        f.write('#!jane ja-ne-terms\n' + ''.join(f'文{i:03d}番目の例です\tवाक्य{i:03d} उदाहरण हो\n' for i in range(0, 400, 7)))
    with open(os.path.join(d, 'nj.tsv'), 'w', encoding='utf-8') as f:
        f.write('#!jane ne-ja-terms\n' + ''.join(f'वाक्य{i:03d} उदाहरण हो\t文{i:03d}番目の例です\n' for i in range(0, 400, 11)))
    test_ids = range(390, 400)
    with open(os.path.join(d, 'test.tsv'), 'w', encoding='utf-8') as f:
        for i in test_ids:
            f.write(f'ja\t文{i:03d}番目の例です\tवाक्य{i:03d} उदाहरण हो\n')
    out = os.path.join(d, 'out')
    subprocess.run([sys.executable, '-I', os.path.join(HERE, 'build_data.py'), os.path.join(d, 'phrases.tsv'),
                    os.path.join(d, 'jn.tsv'), os.path.join(d, 'nj.tsv'), os.path.join(d, 'test.tsv'), out],
                   check=True, stdout=subprocess.DEVNULL)

    held = set()
    with open(os.path.join(out, 'dev.tsv'), encoding='utf-8') as f:
        for l in f:
            c = l.rstrip('\n').split('\t')
            held.update((c[1], c[2]))
    assert held, 'no dev set written'
    for i in test_ids:
        held.update((f'文{i:03d}番目の例です', f'वाक्य{i:03d} उदाहरण हो'))
    failures = []
    with open(os.path.join(out, 'train.jsonl'), encoding='utf-8') as f:
        for n, l in enumerate(f, 1):
            e = json.loads(l)
            text = e['prompt'] + e['target']
            for h in held:
                if h in text:
                    failures.append(f'example {n} ({e["dir"]}) contains held-out text {h!r}')
                    break
    if failures:
        print('\n'.join(failures[:20]))
        print(f'{len(failures)} FAILED')
        sys.exit(1)
    print('ok   no dev or test text in any training prompt or target (history, glossary, term examples)')
    print('ALL PASSED')


if __name__ == '__main__':
    main()
