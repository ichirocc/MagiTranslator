# これまでの不具合と、改善に使える論文（2026-12-02）

これまで実機ログで見つけた不具合ごとに、使える手法を載せた論文と、このアプリでの具体的な使い方をまとめる。
各論文については要旨と検索結果で確認した範囲だけを書いている。数値は論文側の条件（GPU、英語など）での値で、この端末で同じ効果が出る保証はない。

## 1. 同時翻訳で短い断片が誤認識される・語の途中で切れる

**これまでの問題**
- 2 秒程度の部分を認識させると誤認識が多かった。暫定対策として `MIN_PART_MILLIS = 4000` にした。
- 区切りは無音（`PAUSE_MILLIS`）と `jaContinues` の手作りルールだけで決めている。

**使える論文**

| 論文 | 要点 | 使い方 |
|---|---|---|
| Macháček, Dabre, Bojar. *Turning Whisper into Real-Time Transcription System* (IJCNLP-AACL 2023 demo) [arXiv:2307.14743](https://arxiv.org/abs/2307.14743) / [code](https://github.com/ufal/whisper_streaming) | 音声バッファを伸ばしながら繰り返し認識し、連続 2 回の結果で一致した先頭部分（LocalAgreement-2）だけを確定させる。 | 「4 秒たったら切る」をやめ、確定した部分だけを翻訳に渡す。エンコーダ長はすでに可変（`EncoderLength`、最小 1000 フレーム）なので、再認識のコストは抑えられる。課題は 1 回 2.4〜3.8 秒かかる認識時間で、再認識の頻度をどこまで上げられるかを実機で確かめる必要がある。 |
| Wang et al. *Simul-Whisper: Attention-Guided Streaming Whisper with Truncation Detection* (Interspeech 2024) [arXiv:2406.10052](https://arxiv.org/abs/2406.10052) | 学習なしで、クロスアテンションの時間位置から「どこまで読んでよいか」を決める。境界で切れた最後の語は捨てて次のチャンクを待つ（truncation detection）。1 秒チャンクで WER の悪化は平均 1.46 ポイント。 | 区切りの最後の語を捨てて次の部分に回せば、語の途中で切れる誤認識に直接効く。ただしデコーダのクロスアテンション出力が必要で、分割 ONNX モデルの出力を増やす必要がある。 |
| Bain et al. *WhisperX* (Interspeech 2023) [arXiv:2303.00747](https://arxiv.org/abs/2303.00747) | VAD の区間を、最長の上限で切り（min-cut）、短い区間は上限まで結合する（merge）。切り目は発話の少ない位置に置く。 | 今の「最低 4 秒」と「保持音声で上限を判定」は、この cut & merge の簡易版にあたる。切る位置を「VAD 確率が最も低い点」にすれば、語の途中で切れることを減らせる。 |

## 2. 無音・雑音からの幻覚、取りこぼし

**これまでの問題**
- 無音や雑音を短いテキストとして出力していた。暫定対策は `isNoise`（4 文字以下かつ平均 logprob < −0.8）と silence rule。
- 一方で、無音を捨てすぎて発話を取りこぼした（`executeSkip` の保持時間の調整）。

**使える論文**

| 論文 | 要点 | 使い方 |
|---|---|---|
| Koenecke et al. *Careless Whisper: Speech-to-Text Hallucination Harms* (FAccT 2024) [arXiv:2402.08021](https://arxiv.org/abs/2402.08021) | 約 1% のセグメントで音声にない文が生成された。間（ポーズ）の長い話者ほど起きやすい。 | 介護の現場は高齢者のゆっくりした発話が多く、リスクが高い。無音部分を Whisper に渡さない現在の方針（VAD でトリム）を維持する根拠になる。 |
| *Investigation of Whisper ASR Hallucinations Induced by Non-Speech Audio* (2025) [arXiv:2501.11378](https://arxiv.org/abs/2501.11378) | 非音声入力で繰り返し出る幻覚文を集めて除去する（bag of hallucinations）。 | 「ありがとうございました」「ご視聴ありがとうございました」などの定番の幻覚文を一覧で持ち、`isNoise` で logprob と併用して落とす。追加コストはほぼない。 |
| Wang et al. *Calm-Whisper* (Interspeech 2025) [arXiv:2505.12969](https://arxiv.org/abs/2505.12969) | 非音声での幻覚は、デコーダの一部の自己注意ヘッドに偏っている。そのヘッドだけを非音声と空ラベルで微調整すると、幻覚が 80% 以上減り、WER の悪化は 0.1% 未満。 | 対象は large-v3 なので、使っている Whisper にそのまま当てはまるかは要確認。再学習が必要なので中長期の候補。 |

## 3. 専門用語・人名の誤認識（例：移乗が「異常」「以上」になる）

**これまでの問題**
- 文字列の後処理（`JaCareAsrFix`）で個別に直している。新しい語が出るたびに規則が増える。

**使える論文**

| 論文 | 要点 | 使い方 |
|---|---|---|
| *CB-Whisper* (LREC-COLING 2024) [arXiv:2309.09552](https://arxiv.org/abs/2309.09552) | キーワード検出で候補語を選び、Whisper のプロンプト（前文脈）として入れる。長いプロンプトは計算コストが高く、幻覚も招くと報告。 | 介護用語の短いリスト（移乗、ベッド、車椅子など）を `<\|startofprev\|>` の後に入れる。デコーダのキャッシュ初期化に数十トークン分のコストがかかるので、語数は絞る。 |
| Sun et al. TCPGen for Whisper [arXiv:2306.01942](https://arxiv.org/abs/2306.01942) | パラメータを変えずに、木構造の語リストでデコードを特定の語へ寄せる。1000 語のリストでも対象語の誤りが大きく減った。 | プロンプトと違って入力長が増えない。デコーダのロジットに語彙ツリーでボーナスを足す形なら、Rust 側だけで実装できる。 |
| *How to Recognize New Words* [arXiv:2608.05759](https://arxiv.org/abs/2608.05759) | プロンプト中の無関係な語（distractor）が増えると、バイアスの効果が急に落ちる。 | リストは場面ごとに短く保つ根拠になる。 |
| Chen et al. *HyPoradise* (NeurIPS 2023 D&B) [arXiv:2309.15701](https://arxiv.org/abs/2309.15701) | ASR の N-best 候補を LLM に渡して正しい文を生成させる（生成的誤り訂正）。 | `JaCareAsrFix` の規則を一般化する方向。ただし端末上で LLM 呼び出しが 1 回増えるので、遅延の予算と合わせて判断する。 |

## 4. 同時翻訳の方針（いつ訳し始めるか）

**これまでの問題**
- 日本語は文末で意味が決まる（SOV）ので、`jaContinues`（助詞やて形で続く場合は待つ）と `HELD_MAX_MILLIS` という手作りの READ/WRITE 方針を使っている。

**使える論文**

| 論文 | 要点 | 使い方 |
|---|---|---|
| Ma et al. *STACL* (ACL 2019) [ACL Anthology](https://aclanthology.org/P19-1289/) | wait-k：原文が k 語遅れで進むように訳す。学習済みの全文翻訳モデルに推論時だけ wait-k を適用すると、k が小さいときに大きく劣化する。 | PLaMo は全文翻訳で学習されているので、細かい wait-k は避け、今の「節・文単位で待つ」方針を続ける根拠になる。 |
| Wang et al. *Simultaneous Machine Translation with Large Language Models* [arXiv:2309.06706](https://arxiv.org/abs/2309.06706) | 学習なしで、LLM に incremental decoding と LocalAgreement（RALCP）を組み合わせる。 | 翻訳側にも LocalAgreement を使い、前回と今回の訳で一致した部分だけを表示すれば、訳が揺れて見える問題を抑えられる。 |
| *Conversational SiMT* [arXiv:2402.10552](https://arxiv.org/abs/2402.10552) | 原文と訳文のチャンクを多ターン対話として交互に積み、KV キャッシュを再利用する。 | 今の会話プレフィックスのキャッシュと warm-up（reused=237/263）と同じ考え方。部分翻訳も同じスロットに追記していけば、再 prefill をさらに減らせる。 |

## 5. 翻訳の生成が遅い（約 60〜67 ms/token、長文で 5〜14 秒）

| 論文 | 要点 | 使い方 |
|---|---|---|
| Leviathan, Kalman, Matias. *Fast Inference from Transformers via Speculative Decoding* (ICML 2023) [arXiv:2211.17192](https://arxiv.org/abs/2211.17192) | 小さいモデルが候補を出し、大きいモデルが並列に検証する。出力は同一のまま 2〜3 倍速い。 | 0.8B より小さいドラフトモデルがないので、そのままでは使いにくい。 |
| Saxena. Prompt Lookup Decoding [GitHub](https://github.com/apoorvumang/prompt-lookup-decoding) / 後継 PLD+ [arXiv:2412.01447](https://arxiv.org/abs/2412.01447) | ドラフトモデルの代わりに、プロンプト中の n-gram 一致から候補を作り、本体で一括検証する。 | 一番手を付けやすい候補。訳文には会話履歴の固有名詞・用語・定型句（用語集の訳語）が繰り返し出る。検証は複数行の forward で、改善済みの `Unpacked` prefill 経路（約 2.1〜2.3 倍）をそのまま使える。出力は貪欲デコードと同一なので品質は変わらない。 |

## 優先順位の提案（効果とコスト）

1. **幻覚文リストを `isNoise` に追加する**：小さい変更で、すぐ効く。
2. **PLaMo に Prompt Lookup Decoding を入れる**：Rust のみの変更。出力が同一であることはテストで確認できる。
3. **介護用語のプロンプト（または TCPGen 型のロジットバイアス）**：`JaCareAsrFix` の規則が増え続けるのを止める。
4. **切る位置を VAD 確率の最小点に置く（WhisperX）／境界の語を次に回す（Simul-Whisper）**：短い断片の誤認識を減らす。
5. **LocalAgreement による確定表示**：認識時間がもっと短くなってから取り組む。
