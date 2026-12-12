# 第21部 実機ログ（magi.268, 2026-12-12）とコード指摘の照合 — 仕様 v2.5

> 外部から提示された「ボトルネック 4 件」「論理バグ 8 件」を、実機ログ（06:41–06:52, 約 10 分）と main のコードで
> 机上検証した結果。**事実と確認できたものだけを採用**し、前提が実際と違うものは理由とともに不採用とした。

## 1. 実機ログで確認できた現状（magi.268）
- クラッシュ 0。Parakeet RTF 0.22–0.27（特徴量 10–76 ms、デコード 45–316 ms）。
- 指向性マイク（micBeamform）: `stereo (beamforming)`、`microphones: [21 dir 0]`、beam corr 0.8–0.97 が大半。
- 小声の拾い: `amplitude threshold 250/400`（背景 60 → 下限 250）。level 97–120 の発話開始も検出。
- CTC 名前補正: `name(s) by CTC spotting` は 0 回（v4 未導入。v4 は magi.269 以降のアプリで取得）。

## 2. 採用（実装済み）
| 項目 | 根拠 | 版 |
|---|---|---|
| 介護定型文 25 文（右/左を向いて・おしりふきます・髪の毛とかします 等） | Nano がヒンディー語（दाईं ओर）で却下 → PLaMo 落ちで +3–5 s、または誤訳 | magi.271 |
| Parakeet 空出力かつ voiced reads ≤ 2・max voicing < 0.70 の部分は Whisper に渡さない | 空出力 17 回中、この条件の 9 回はすべて (笑)(パンッ)(音) 等。Whisper が認識した「はい」は 0.77–0.78 で対象外 | magi.271 |
| `ParakeetJa.setNames` を中身で比較し、ネイティブ設定成功時のみ記憶 | 失敗後に「変更なし」と誤認し再送されなかった | magi.272 |
| `transcribe` のネイティブハンドルを 1 回だけ読む | アイドル解放と競合するとハンドル 0 で呼び、不要な Whisper 実行 | magi.272 |
| argmax の NaN 対策（`parakeet.rs`） | 先頭値 NaN で毎フレーム piece 0 を出力し得た | magi.272 |
| Nano が ja→ne を担う間は PLaMo slot=0 の履歴ウォームアップを止める | Nano 後のフォールバックは履歴なしで slot=2 を使い、slot=0 は読まれない | magi.272 |

## 3. 不採用（理由）
| 指摘 | 判断 |
|---|---|
| ホットワードで信頼度スコアが下がる | 事実だがスコアは全トークン平均、しきい値 −2.0 に名前 1–2 トークンでは届かない。モデル自身の確信度を示す値としてはブーストを含めない方が正しい |
| ホットワードの Mutex をエンコーダ中も保持 | 事実だが `setNames` は認識と同じスレッドで認識前に呼ばれるため競合相手がない |
| overlap 指標が開始時の値のみ | 計測値のみ、動作に影響なし |
| 停止判定が transcribe 後のみ | 停止時に最大数秒の計算を捨てるだけ |
| ホットワード追跡に KMP なし | 照合単位はサブワードで、先頭の同じ piece が連続する名前はまれ |
| voiced reads ≤ 2 かつ max voicing < 0.85 で録音側遮断 | 正しく認識された「はい」（0.77–0.78）まで捨てる。0.70 に変更して採用（§2） |
| エンコーダの Pad/Transpose/Where、EdgeTPU 移行 | 数値はログと一致。長発話は 10 分で 2 回のみで、NPU 経路の作り直しは効果に比して大きい。保留 |

## 4. 次の実機ログで見るもの
- `plamo: warm-up done` の回数（magi.272 で減るはず。定型文ヒットでも PLaMo 扱いとなり再開する点に注意）
- `nothing written, …: noise, Whisper not run`（magi.271）
- v4 導入後の `name(s) by CTC spotting`

## 5. 運用メモ
- 「聞き取る名前」推奨: `ユマニチュード、征矢=曽谷/ソヤ、杉江=住江/すげえ/すみえ、富田、古田`
  （「そりゃ」「そうや」は日常語のため登録せず v4 の名前補正に任せる）。
- 未着手: 名前が頭に付いた定型文（「杉江さん、右を向いてください」）の照合、Nano への例文追加、
  Nano フォールバック用 slot=2 の事前ウォームアップ（認識との CPU 競合を測ってから）。

## 6. 追補（同日・机上検証 2 回目）
- magi.273: magi.272 の停止フラグが定型文ヒット（「はい」等）で解除されていた → PLaMo が履歴付きで訳した時のみ解除。
- 外部指摘 7 件（plamo_core / NanoJaNe / PhraseSplit / CareFrameFix）の照合:

| 指摘 | 判断 |
|---|---|
| PLaMo キャンセルで KV キャッシュを全消去 | **事実・採用（magi.274）**。中断は次のデコード前なのでキャッシュは `cached` と一致。drop は処理失敗時のみに |
| CareFrameFix の TRANSFER が「を、」で外れる | **事実・採用（magi.274）**。`[をがの]、?` に。テスト追加 |
| Nano の CACHE_PROCESSING_ERROR で永久にキャッシュ停止 | 誤り。`rebuildCache` で作り直している（NanoJaNe.kt:241, 173） |
| Nano lane の詰まり連鎖 | 待ち時間込みの予算 800 ms 未満は即スキップ（magi.212/270）で連鎖は打ち切られる |
| startProbe が AiCoreGate を通らない | 事実だが設定画面の手動診断のみ。見送り |
| カタカナ略語の Latin 訳を誤却下 | 事実だがログに発生例なし。ネパール語でも सीटी 等の表記が普通。発生を見てから |
| 先頭 5 秒の無音保持 | 誤り。先頭の無音は LEAD_SILENCE_MILLIS 1.5 s に切り詰め（magi.219）、ログも lead-in 500 ms |
| shouldCut の 500 ms 窓で永久に切れない | 誤り。1.5 s 超は「speaker stopped」の区切りで切れる（ログで多数確認） |
| JA_CONTINUES の て/の で保留 | 事実だが保留は最長 6 s（HELD_MAX_MILLIS）で単独送出。見送り |
| currentTimeMillis 基準 | 該当箇所は区切り判定の差分のみで、時計の巻き戻りは稀。見送り |
| カタカナ 1 字誤りの自動推定なし | 事実。READ 登録で対応可能。見送り |

## 7. 追補（論文との照合 5 件）
| 指摘 | 判断 |
|---|---|
| TDT: blank で duration 0 が 1 位のとき 1 フレームずつ進む | NeMo の greedy TDT も同じ扱い（blank かつ 0 → 1 進める）。不採用 |
| TDT: ブーストで blank → 名前に変えたとき、blank 前提の step で飛ぶ | 起こり得る。保存録音の A/B（名前の後の語欠け数）で効果を測ってから採否（未実施） |
| ホットワード: 撤回なしの加点・800 語無フィルタ・blank とのマージンなし | 起こり得る。同じく録音 A/B で「語数」「blank マージン」を測ってから（未実施） |
| 動的 INT8 の per-tensor スケールが突発ノイズで潰れる | 推測のみ。量子化は各層の活性化に対してで、入力の 1 フレームが直接スケールを決めるわけではない。fp32 との雑音録音比較が要るため保留 |
| Nano の「用語は必ず使う」が多義語で誤訳を強制 | 検証での強制（required）は magi.203/207/237 で辞書の短い語と名前だけに絞り済み（利用者辞書・長い説明・カタカナはヒント）。プロンプト文言の緩和は Nano キャッシュ作り直しを伴うため保留 |
| PLaMo slot=2 に REST の下書きデータがない | **事実・採用（magi.275）**。Nano 時の ja→ne は slot=2 のフォールバックなので Nepali データを slot=2 にも設定。訳文は不変（REST） |

## 8. 追補（GitHub issue 由来 5 件の机上照合）

| # | 指摘 | 照合結果 | 判定 |
|---|---|---|---|
| 1 | Nano BUSY(9)/バッテリー枠で固定1時間停止 | `AiCoreGate` が Google の `retryDelay` を優先し、無い時のみ1時間。BUSY は retryDelay 付きのみ共有停止。NanoJaNe に固定時間なし | 既対応・変更なし |
| 2 | 長い無音で予測網(LSTM)状態が固着 | `parakeet.rs decode` は発話ごとに状態0・blank から開始（hotword も `reset`）。発話をまたいで状態を持ち越さない | 誤り・変更なし |
| 3 | 末尾パディング/長さ処理 | encoder に実フレーム長 `length` を渡し、出力の有効長で decode を打ち切る。正規化は音声区間のみ（magi.267, NeMo #15562 準拠） | 既対応・変更なし |
| 4 | Rust PLaMo に swa_full が必要 | Rust 版 KV はセルを削除せず SWA はマスクのみ（`model.rs` の可視判定）＝ swa_full 相当。キャッシュ再利用は壊れない | 既対応・変更なし |
| 5 | ビームサーチは罠 | greedy を維持（ビーム未使用） | 方針一致・変更なし |

補足: magi.276 で boost-over-blank の A/B（step 制限・blank マージン）を端末音声37本で測定。全件 off と同一出力のため不採用（`AB_MODE=0` 既定、計測ツール `examples/parakeet_ab.rs` のみ残す）。

## 9. 追補（magi.275 実機ログ 12-12 11:40 の照合）

| # | 指摘 | 照合結果 | 判定 |
|---|---|---|---|
| 1 | voiced 0 でも speech reads 3 で事前ゲートをすり抜ける | `PhraseSplit.unvoicedPart` は magi.246 で意図的に緩和（小声の日本語が認識されなかった）。すり抜けた分も Parakeet 後の `skipWhisperAfterEmpty` で止まり、損失は Parakeet 533 ms のみ | 不採用（小声取りこぼしの再発リスク） |
| 2 | 画面離脱キャンセル後に recorder started | ログは出るが `startVoiceRecorder` は手動モード（`isMicAutomatic=false`）では何も開かない。マイク再開は起きていない | 誤り（ログのみ）・変更なし |
| 3 | 初回翻訳で辞書・datastore を二重ロード | `ensureJaneLibrary` はファイルの stamp 変化時のみ再構築。直前に設定画面で辞書を取り込み直したため正しく再読込。127 ms の大半は PLaMo 生成 | 誤り・変更なし |
| 4 | 毎発話 cgroup の avc denied | 事実。`parakeet.rs` の features と CTC spotting が `available_parallelism()`（cgroup 読み）を毎回呼んでいた | **採用 magi.278**: `onnx::pool::cpu_count()`（sysfs・OnceLock）へ |
| 5 | 介護語「静養→整容」「おつるし→お連れし」 | 録音 114115 で確認 | **採用 magi.278**: `CareFrameFix.grooming`（洗面/洗顔/化粧/歯磨き/整髪がある文のみ。「ゆっくり静養」は不変、テスト追加） |
| 6 | Whisper 起動を voiced reads ≥4 に締める | 114117 は voiced 3 / max 0.93 で Whisper 795 ms →「バター。」幻覚だが後段で破棄済み。短い「はい」等の取りこぼし回復を失うリスクの方が大きい | 保留（同型が溜まれば再測定） |

## 10. 追補（AudioRing 境界＋magi.275 ログ細部 6 件）

| # | 指摘 | 照合結果 | 判定 |
|---|---|---|---|
| 1 | AudioRing tail==head で全消失（`>` 判定） | 現行 L51 は `tail >= head`（magi.212 で修正済み）。例 head=0,oldTail=900→tail=0,jumped で head=1 | 既対応 |
| 2 | 折り返し後の2回目 read 失敗で head 補正を通らず return | 現行は size2<=0 でも return せず補正へ進む（magi.212） | 既対応 |
| 3 | 定型文ヒットで古い lastStats を出力 | 事実（PLaMo 未実行なのにプリロードの値）。ログのみの誤計測 | **採用 magi.279**: phrase 時は「PLaMo not run」と出す |
| 4 | recorder started 多重発火 | `startVoiceRecorder` は `startIfIdle`（録音中は何もしない）、手動モードでは開かない。ログ行が先に出るだけ | 誤り・変更なし |
| 5 | Parakeet 空→Whisper にプロンプト注入で幻覚 | 事実（「バター。」12-11/12-12、「ビクラム」も同型）。Parakeet 空は大半がノイズ | **採用 magi.279**: `parakeetEmpty` 時はプロンプト無し |
| 6 | 起動時 Whisper を Parakeet より先に全展開 | Whisper は Parakeet 空/不確実時のフォールバックで即必要。読込はバックグラウンドで操作を待たせず、メモリ余裕あり（avail 5 GB）。遅延化すると初回フォールバックが +1.5 s | 不採用 |

## 11. 追補（スレッド競合・ライフサイクル 6 件）

前提: 読み上げ（TTS）は運用で使わない（ユーザー確認 12-12）。

| # | 指摘 | 照合結果 | 判定 |
|---|---|---|---|
| 1 | startVoiceRecorder と onDestroy の競合でゾンビ録音 | 窓は狭いが事実（認識スレッドが `destroyed` 確認後に onDestroy が走り得る）。synchronized 化はデッドロック懸念 | **採用 magi.279**: 末尾で `destroyed` を再確認し、作った/開始した Recorder を即 stop+destroy（destroy は冪等） |
| 2 | TTS 終了後の notifyMicActivated がミュート中も発火 | TTS 不使用のため対象外 | 不要 |
| 3 | WakeLock 更新で旧インスタンスをリーク | 現行は新規取得後に旧を `release()`（L410）、onDestroy 後の更新も停止（magi.212） | 既対応 |
| 4 | AiCoreGate asr アンダーフロー／漏れで永久3秒 | `asrDone` は下限0（magi.212）、`FutureTask.done()` で必ず1回（キャンセル・拒否含む, magi.179） | 既対応 |
| 5 | containsWord が正規化なし | 唯一の呼び元 LanguageDetector が正規化済みテキストを渡す | 誤り・変更なし |
| 6 | 並列時の確定順ずれ／定型文が PLaMo 履歴に残らない | 定型文ヒットも `remember()` で履歴に入る。順序ずれは具体的な再現ログなし | 誤り／保留（再現ログ待ち） |

## 12. 追補（日本語 ASR 論文 4 件）

| # | 指摘 | 照合結果 | 判定 |
|---|---|---|---|
| 1 | Hotwords が表層のみで「静→整容」に逸れると無力／Top-K なしで全語彙加算 | 加算は前置木で進行中の語の次トークンのみ（`emitted`、同時 64 語）で全語彙ではない。読み違いは `NameHints` の別表記（征矢=曽谷/ソヤ 等）と CTC 照合（v4）で補う設計。整容は**そもそも内蔵語に無かった**のが根本 | **採用 magi.281**: 内蔵語に 整容/洗面/洗面台/洗顔/化粧水/整髪 ＋整容・更衣・入浴・体位・排泄・バイタルの未登録 36 語（歯磨き・入れ歯・髭剃り・洗髪・仰向け・尿器・服薬・転倒 等）を追加（Parakeet の優先語にも入る）。読み空間オートマトンは規模大・効果未測定のため保留 |
| 2 | 雑音に空を返すモデルを Whisper が打ち消す／相づち（ああ・はあ・んー・あれ）を isNoise が消す | 前者は magi.271（事前抑止）と magi.279（プロンプト無し）で対処済み。後者: isNoise は 4 文字以下かつ score<-0.8 のみ対象。実ログ「ああ」-0.34・「んー」-0.14/-0.23・「はあ」-0.29・「あれ?」-0.18 はすべて訳出済み | 既対応／誤り |
| 3 | 高齢者の 1.1 秒の息継ぎで文中カット／事前破棄と Whisper 抑止の閾値分離 | 文の途中（助詞・接続形で終わる）は `JA_CONTINUES` で最大 6 秒保持。閾値は既に分離（`unvoicedPart` と `skipWhisperAfterEmpty`） | 既対応 |
| 4 | お尻/おしり の重複で枠を二重消費／difference が表記ゆれを差分扱い | 表記が違えばトークン列も違い、どちらの出力も後押しするので重複ではない（800 枠に余裕: 522 内蔵語）。difference はログ用の目安で採否判定には未使用（A/B は完全一致で比較） | 誤り・変更なし |

## 13. 方針: コードとデータの分離（ユーザー指示 12-12）

語・言い換え・閾値の語彙はコードに直接書かず、データファイルに置く。
- magi.282: magi.278 の整容補正（静養→整容 等）をコードから `app/src/main/resources/jane/asr_context_fix.tsv`（名前・文脈・誤り・置換）へ移した。`CareFrameFix` は読むだけ。語を足すときはこのファイルに 1 行足す。
- 既存でコードに語を持つもの（`JaCareAsrFix` の介護語置換、`PhraseSplit.SHORT_REPLIES`、`CareFrameFix` の PLACE/ACT 表 等）は順次同じ形式へ移す（別タスク）。
