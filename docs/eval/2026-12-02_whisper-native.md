# Whisper（基本モデル）の Rust 専用実装（2026-12-02）

## 何を変えたか
- Whisper-small の **デコーダ・エンコーダ（12 層）・cache_initializer** を、グラフ解釈器を通さない Rust の専用実装にした（`rtranslator-native/src/whisper_native.rs`）。
- 重みは今の ONNX をそのまま使う（再学習・再量子化なし）。
- エンコーダの前段（畳み込み 2 つと GELU、位置埋め込み）だけは、切り出した小さなグラフとして解釈器で実行する。
- アプリ側の変更は不要。
  - `Session::run` がエンコーダと cache_initializer のグラフを見分けて、専用実装に切り替える。
  - デコードループ（`whisper_decode.rs`）は、基本モデルのデコーダで専用実装を使う。
- ネパール語の微調整モデル（ノード名が違う）と、環境変数 `RTRANSLATOR_NO_NATIVE_WHISPER` を付けた場合は、今までどおり解釈器で動く。

## 結果は 1 ビットも変わらない
- 量子化（デコーダはトークンごと、エンコーダはテンソル全体）、注意の fma の順序と SGEMM の K ブロック、LayerNorm・Softmax・erf のカーネルを、解釈器と同じにした。
- 検査結果：

| 検査 | 結果 |
|---|---|
| `examples/whisper_native_check.rs`（デコーダ単体、プロンプト付き 11 トークンを一括入力してから生成、バッチ 1・2） | 全呼び出しで logits の差 0（x86・arm64 qemu） |
| `examples/whisper_native_e2e.rs`（実物のエンコーダ出力でデコードループ全体、12 ケース） | トークン・スコア・無音確率がすべて一致 |
| `examples/whisper_native_enc_check.rs`（エンコーダ、cache_initializer、バッチ版） | 出力の差 0（x86・arm64 qemu） |

## なくした無駄
| 場所 | 解釈器 | 専用実装 |
|---|---|---|
| デコーダ 1 ステップ | 約 900 ノード（形の計算・Gather・Concat・Reshape・Transpose・Add）、KV キャッシュ全体を毎ステップ新しいテンソルへ連結コピー、q・k・v を別々の行列積で計算 | キャッシュは追記のみ、q・k・v は 1 回の行列積、cross-attention のキーは認識ごとに 1 回だけ転置して 4 キーずつベクトル計算 |
| エンコーダ | 行列積ごとの Transpose・Add（実機ログで約 2 割）、[12, T, T] のスコア行列 | 加算と並べ替えを行列積の出力処理にまとめる、行ごとにスコア→Softmax→値（スコア行列を作らない） |
| cache_initializer | 24 個の行列積と 24 回の Transpose | 1 回の行列積、ヘッド順に直接書き込み。2 言語用（同じ入力が 2 行）は 1 行だけ計算して複製 |

## 測定（x86 と qemu：int8 行列積が遅い汎用経路／模擬のため、実機より差が小さく出る）
| | x86 | arm64（qemu） |
|---|---|---|
| デコーダ（8 ステップ） | 1.05〜1.25 倍 | 1.14〜1.51 倍 |
| エンコーダ（1000 / 600 フレーム） | 1.13 倍 | 1.07 倍 |
| cache_initializer | 1.10 倍 | 1.05 倍 |
| cache_initializer（2 言語） | **2.29 倍** | 1.27 倍（複製の前） |
| エンコーダ、4 行同時のスコア（2026-12-02 追加） | 1000 フレーム 1.24 倍、3000 フレーム 1.22 倍 | 600 フレーム 1.15 倍 |
| cache_initializer（2 言語、3000 フレーム） | **2.40 倍** | — |

## 実機での確認
- ログ `whisper: Whisper_decoder.onnx: native`（エンコーダ・cache_initializer も同様）が出れば、専用実装が使われている。
- 比べる値は次のとおり。`RTRANSLATOR_NO_NATIVE_WHISPER` を付けて動かせば、同じ端末で切り替えて比べられる。
  - `Decoder: N steps in X ms (avg …)`：これまで 1 ステップ 37〜57 ms。
  - `SPEECH RECOGNITION DONE IN`：これまで 2.3〜4.1 秒。
- 完全一致の制約のまま 2 倍に届かない場合の次の手段（結果が変わるため、音声での精度評価が必要）：
  - 注意計算を FP16 にする。
  - エンコーダ入力の下限（1000 フレーム）を見直す。
