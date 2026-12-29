#!/usr/bin/env python3
"""Compares RuleCheck's output for main and for the PR: chat lines that changed, and per heard set the places put right
(a fix row whose heard text lacks the right word and whose output has it) and the keep rows changed. Markdown on stdout;
exit 1 when the PR puts fewer places right, changes more keep rows or breaks more right places than main."""
import sys
from collections import defaultdict

def read(path):
    chat, heard, said = [], {}, {}
    for line in open(path, encoding="utf-8"):
        line = line.rstrip("\n")
        if line.startswith("#chat\t"):
            _, i, text, out = line.split("\t")
            said[i] = (text, out)
        elif line.startswith("#heard\t"):
            _, s, i, kind, voice, word, text, out = line.split("\t")
            heard[(s, i, voice)] = (kind, word, text, out)
        else:
            chat.append(line)
    return chat, heard, said

base_chat, base_heard, base_said = read(sys.argv[1])
head_chat, head_heard, head_said = read(sys.argv[2])
talk = open(sys.argv[3], encoding="utf-8").read().split("\n")
changed = [(t, b, h) for t, b, h in zip(talk, base_chat, head_chat) if b != h]
utter = sum(1 for t in talk if t)
print("## 日本語の聞き違いの表の確かめ\n")
print(f"会話 {utter:,} 発話（RealPersonaChat、CC BY-SA 4.0）のうち、main と変わった行: **{len(changed)}**\n")
for t, b, h in changed[:20]:
    print(f"- {t} → main「{b}」 / この PR「{h}」")
if len(changed) > 20:
    print(f"- ほか {len(changed) - 20} 行")

if head_said:
    moved = [(i, t, base_said[i][1], o) for i, (t, o) in head_said.items() if i in base_said and base_said[i][1] != o]
    print(f"\n聞き取った会話 {len(head_said):,} 文（同じ会話を機械の声で読ませ Parakeet_ja_v5 が書いた文字）のうち、main と変わった文: **{len(moved)}**\n")
    for i, t, b, h in moved[:20]:
        print(f"- {t} → main「{b}」 / この PR「{h}」")
    if len(moved) > 20:
        print(f"- ほか {len(moved) - 20} 文")

def score(heard):
    s = defaultdict(lambda: [0, 0, 0, 0, 0])   # wrong, put right, keep, keep changed, right ones broken
    for (name, _, _), (kind, word, text, out) in heard.items():
        r = s[name]
        if kind == "fix":
            if word not in text:
                r[0] += 1
                r[1] += word in out
            else:
                r[4] += word not in out
        else:
            r[2] += 1
            r[3] += out != text
    return s

b, h = score(base_heard), score(head_heard)
print("\n| 聞き取りの組（使い切り＝見張り専用） | 間違えた所 | 直った main → PR | 変わってはいけない | 変わった main → PR | 正しかった所が崩れた main → PR |")
print("|---|---|---|---|---|---|")
worse = False
for name in sorted(set(b) | set(h)):
    x, y = b.get(name, [0, 0, 0, 0, 0]), h.get(name, [0, 0, 0, 0, 0])
    print(f"| {name} | {y[0]} | {x[1]} → {y[1]} | {y[2]} | {x[3]} → {y[3]} | {x[4]} → {y[4]} |")
    worse |= y[1] < x[1] or y[3] > x[3] or y[4] > x[4]
if worse:
    print("\n**直った数が減ったか、変わってはいけない文が変わったか、正しかった所が崩れました。**")
sys.exit(1 if worse else 0)
