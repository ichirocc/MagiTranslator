# 日本語の聞き違いの表の確かめ（`.github/workflows/asr-rules-check.yml`）

表（`app/src/main/resources/jane/asr_*.tsv`）や JaCareAsrFix・CareFrameFix を変える PR で自動で走り、main とその PR を比べる。結果は実行の Summary に出る。

- 会話：RealPersonaChat（nu-dialogue/real-persona-chat 28d0b6b、CC BY-SA 4.0）の 408,619 発話を `talk.py` で 1 行 1 発話にする。アプリと同じ順（規則 → 前の 3 発話で選ぶ規則 → CareFrameFix）で当て、main と変わった行を数える。新しい規則が変える行は、ここで見えるので、1 行ずつ害かどうかを読む。
- 聞き取りの組（`heard/*.tsv`）：機械の声（Kokoro）を Parakeet_ja_v5 が書いた文字。列は 2 つの形のどちらか。(1) 番号、fix（直るべき）か keep（変わってはいけない）、声の番号、正しい書き方、前の発話の聞き取り、文の聞き取り。(2) 12-29 からの形：組、使い切り、fix/keep、声、条件（quiet / noise）、正しい書き方、前の発話の聞き取り、文の聞き取り、番号。(2) は「組_条件」ごとに数える。直った数が減るか、keep の文が変わると失敗する。
- 聞き取った会話（`chat_heard/*.tsv.gz`）：上の会話の一部 13,583 文を機械の声で読ませ、Parakeet_ja_v5 が書いた文字（同じ音の言葉の担当が Kaggle CPU で作った、CC BY-SA 4.0 の会話から作ったもの）。列は、番号、声、前の発話の聞き取り、文の聞き取り、正しい文。前の 1 文を文脈にして当て、main と変わった文を数えて並べる（失敗にはしない。1 文ずつ害かどうかを読む）。
- どの組も、規則を作るときに一度使ったもの（使い切り）。規則を決める材料にはせず、退行の見張りにだけ使う。新しい組は、同じ列で `heard/` に足す。
- 手元で走らせる：`python3 tools/asr_rules/talk.py <dialogues> > talk.txt` のあと、RuleCheck を main と PR の classes で 1 回ずつ走らせ、`compare.py base.out head.out talk.txt`（約 2 分ずつ）。
