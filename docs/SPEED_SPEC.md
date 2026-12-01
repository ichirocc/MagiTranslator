# MagiTranslator 高速化仕様（Pixel 10 Pro XL・一時利用）— 実装との対応表

元の仕様（2026-12-01、利用者提示）を、確定済みの決定「C++ と ONNX Runtime は中止、ネイティブは Rust（rtranslator-native）のみ」に合わせて読み替えたもの。
実装 AI・レビュー AI は、この表の「Rust での扱い」を正とする。

## 前提（変更なし）

- 端末：Pixel 10 Pro XL（Tensor G5：X4 1 基 3.78GHz、A725 5 基 3.05GHz、A520 2 基 2.25GHz、ARMv9.2-A、16GB）。他の CPU 向けの最適化はしない。
- 利用形態：同時通訳は一時的・短時間。目標は持続スループットではなく **一発のレイテンシ最小化**。熱の平準化は必須にしない。
- 正しさ：出力は arm64 ORT 1.31.1 / llama.cpp と bit-exact（qemu cortex-a710 で照合）。速さは実機ログで判断する。

## 仕様項目と実装状況

| 仕様 | Rust での扱い | 状態 |
|---|---|---|
| 3.1 モデル常駐・セッション再利用 | アプリ起動時（LoadingActivity）にロードし保持。16GB 前提で解放しない | 済み（既存） |
| 3.1 ウォームアップ | 整数重みのパックをロード時に常駐プールで並列実行（初回推論が温まった推論と同じ速さ）。qemu：Whisper デコーダ 2.16→0.75 秒、NLLB デコーダ 3.06→0.91 秒 | 済み（PR #30） |
| 3.2 1 要求内の並列最大化 | 常駐ワーカープール（演算ごとのスレッド起動なし、約 80µs/演算の削減）。PC でデコーダ 1 ステップ約 15% 短縮 | 済み（PR #29） |
| 3.2 コア配分 | ワーカーは高性能コア（X4＋A725）に固定、A520 は録音・UI・Java に残す。スレッド数既定 5（高性能コア 6 − 1） | 済み（PR #29 と main の既定値） |
| 3.3 全体ロック廃止・Lease | Bergamot の全体ロックを撤廃。各要求がモデルの `Arc`（参照カウント＝Lease）を持つ | 済み（本 PR） |
| 3.3 JNI ハンドルの安全化 | `src/handles.rs`：ID 登録表＋`Arc<Mutex<T>>`、解放済みハンドルは例外 | 済み（既存） |
| 4.1 ORT を KleidiAI / `-march=armv9.2-a` でビルド | **対象外**（ORT は使わない）。同等の内容を Rust のカーネルで実装：5 章 | 読み替え |
| 4.2 SessionOptions（最適化レベル ALL、intra 6、inter 1、spinning 無効） | 最適化レベルは ORT EXTENDED を Rust で再現（`fuse.rs`）。スレッド数は 4/5/6 を実機で比較。inter-op は 1（直列）。spinning なし（プールは条件変数で待機） | 実機比較待ち |
| 4.2 EP：XNNPACK / NNAPI | **対象外**。NNAPI は Android 15 から非推奨。TPU は別ルート（下記） | 読み替え |
| 4.3 INT8 静的量子化・`.ort` 変換 | **保留**：モデルを変えると出力が変わり bit-exact の照合基準を失う。品質評価（chrF・検証器）で判断する別ルート | 判断待ち |
| 4.3 入出力バッファの事前確保 | 演算ごとの確保が残る。Reshape 等の入力を移動して複製を省く案は qemu で速くならず取り消し（2026-12-01） | 見送り |
| 3.1 読み込みの短縮 | ONNX を mmap で読む（PC：NLLB エンコーダ 0.27→0.12 秒） | 済み（PR #34） |
| 5.1 INT8 MatMul を i8mm（SMMLA）へ | DynamicQuantizeMatMul / MatMulIntegerToFloat / ConvInteger が SMMLA。SDOT は切替用に残す | 済み（PR #28） |
| 5.1 FP32 を NEON で | 8x12 レジスタタイル＋4x16（計算順序は MLAS と同一）。qemu：Whisper エンコーダ 110.7→99.9 秒。デコーダの q·Kᵀ は転置コピーなしで計算（Whisper デコーダ 1 ステップ約 16% 短縮） | 済み（PR #32、#37） |
| 5.1 SVE2 | Tensor G5 の SVE 幅は 128bit（NEON と同じ）で得が小さい。対応しない | 判断済み |
| 5.2 重みの事前パック・K のパディング | 起動時パック、K は 16 の倍数にパディング | 済み |
| 5.2 M=1 は GEMV 経路 | 1 行の整数 GEMM は SDOT、作業量（m·n·k）で常駐プールに分割。qemu：NLLB デコーダ約 0.98→0.72 秒 | 済み（PR #33、#35） |
| PLaMo（主経路）の並列 | 行列積と注意を常駐プールで実行（同じトークン列、qemu 9.2→6.3 秒） | 済み（PR #38） |
| 5.2 端数処理 | 端数の行・列はゼロ行で補い、結果を書かない（単体テストで SDOT と一致） | 済み |
| 6 の 7 自前 NEON / i8mm カーネル | 上記の通り Rust で実装 | 進行中 |
| TPU（Edge TPU） | Google Tensor SDK はベータで利用申請が必要、出力が変わる。CPU 側の後に「品質で評価する別ルート」として検討 | 判断待ち（利用者） |

## 検証（7 章の読み替え）

| 項目 | 方法 |
|---|---|
| 冷スタート | `onnx_check` の `RUN2=1`（1 回目と 2 回目の比較）、実機ログの `rt_profile` |
| 温時レイテンシ p50 / p95 | 実機ログ（音声認識から翻訳まで）。magi.27 以降のログ待ち |
| スレッド数 4 / 5 / 6 | `RTRANSLATOR_THREADS` で実機比較 |
| カーネル選択 | `RTRANSLATOR_NO_I8MM` / `RTRANSLATOR_NO_SDOT` / `RTRANSLATOR_NO_POOL` / `RTRANSLATOR_NO_PREPACK` で切り替えて比較 |
| 精度 | bit-exact（qemu、全モデル）。モデルを変える場合は chrF と検証器 |
| メモリ | 実機の RSS（常駐時） |

合否：クラッシュ・取り違え・欠落ゼロ、出力 bit-exact、温時レイテンシが現行より短いこと。
