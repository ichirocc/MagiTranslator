# 個人辞書で学習した PLaMo（Built with PLaMo）

Built with PLaMo. PLaMo 3 Translate（Preferred Networks）を、このリポジトリの辞書（会話集・用語）で追加学習したもの。
PLaMo Community License の「派生モデル」。使用・再配布はライセンス（`PLaMo-Community-License-*.txt`）に従うこと。

| ファイル | 大きさ | 中身 | 使い方 |
|---|---|---|---|
| `plamo-0.8b_personal-dict_step600.gguf` | 15 MB | PLaMo 3 Translate **0.8B** 用 LoRA アダプタ（step 600） | アプリの「設定 → 辞書を読み込む」で取り込む。モデルは 0.8B（小）を選ぶ。開発用120組：日→ネ 54.9 / ネ→日 48.2、テスト80文：53.1 / 44.4 |
| `plamo-2b_personal-dict_step527.gguf` | 37 MB | PLaMo 3 Translate **2B** 用 LoRA アダプタ（step 527） | アプリの「設定 → 辞書を読み込む」で取り込む。モデルは 2B（大）を選ぶ |
| `plamo-0.8b_personal-dict-4874_step600.gguf` | 15 MB | 0.8B 用 LoRA アダプタ（step 600）。会話集を4,874文に増やした後の辞書（10,634例）で学習し直したもの（2026-11-27、別セッション）。**推奨**：別の80文で日→ネ chrF++ 44.1（元 39.8、旧アダプタ 39.3）、ネ→日 30.0（元 30.6）。`docs/eval/2026-11-27_plamo-personal-adapters-80.md` | 上と同じ。どちらか一方を取り込む |
| `plamo-0.8b_personal-dict-noleak_step800.gguf` | 15 MB | 0.8B 用 LoRA アダプタ（step 800）。開発用の文が学習データに入らないように直したデータ（10,718例、`tools/llama/finetune/data/noleak-2026-11-30/`）で最初から学習（2026-11-30）。漏れのない開発用226行：日→ネ 58.5 / ネ→日 48.0。学習外の厚労省の文（386文）では推奨のアダプタと同等（日→ネ 49.3 対 49.8、ネ→日 39.4 対 39.2、差はどちらも誤差の範囲）。`docs/eval/2026-11-30_retrain-noleak.md` | 上と同じ。推奨と同等の代わり |
| `plamo-3-translate-2b-personal-step527-Q4_K_M.gguf.part00`〜`part18` | 計 1.8 GB | 上のアダプタを 2B に焼き込んだ単体モデル（Q4_K_M） | 結合してから使う（下） |

結合（PC）:

```bash
cat plamo-3-translate-2b-personal-step527-Q4_K_M.gguf.part* > plamo-3-translate-2b-personal-step527-Q4_K_M.gguf
```

```bash
sha256sum -c SHA256SUMS
```

- 焼き込み版は「元の 2B（f16）＋アダプタ」と出力が一致することを確認してから量子化した（2026-11-27、3文）。
- 精度（別セッションの開発用120組、chrF）：日→ネ 57.8 / ネ→日 52.7。80文の評価は未実施。
- 速さは 2B なので 0.8B の約2.5倍遅い。
- アプリは今のところ焼き込み版の単体モデルを読み込む画面を持たない。スマホではアダプタ（37 MB）を使う。

## 試験用アダプタ（蒸留の実験、2026-11-28〜29、**不採用**）

どれも上の推奨アダプタ（`plamo-0.8b_personal-dict-4874_step600.gguf`）から続けて学習した 0.8B 用 LoRA。アプリの採否基準（オーナーの会話集の参照訳で測る dev/A/B の日→ネが下がらないこと）を満たさなかったので**アプリでは使わない**。**5 つのファイルは 2026-12-26 に main から消した**（利用者の決定。提供された会話で学習したものを含むため）。下の表は結果の記録として残す。詳細は `docs/eval/2026-11-28_glossary-error-analysis.md`。

| ファイル | 学習データ | 日→ネ chrF++ dev / A / B（推奨アダプタ 54.8 / 49.8 / 53.5） | メモ |
|---|---|---|---|
| `plamo-0.8b_kd3-experimental.gguf` | 2B 教師の訳843文＋元データ | 55.1 / 47.2 / 53.6 | 2B の癖を真似る（A で下がる） |
| `plamo-0.8b_kd4-experimental.gguf` | 5系の合意（MBR）で選んだ75文＋元データ | 54.8 / 49.6 / 52.5 | 合意は79%が生徒自身の訳 |
| `plamo-0.8b_kd5-experimental.gguf` | オーナー提供の介護会話964文（chosen と alt_ref）＋元データ | 未評価 | v4 に含まれるため6回目に置き換え |
| `plamo-0.8b_kd6-experimental.gguf` | オーナー提供 v4 学習データ10,453文＋元データ | 52.4 / 48.3 / 49.9 | v4 検証200文は 43.9→67.1、ネ→日 B は 26.8→30.8 |

| `plamo-0.8b_kd-merged-experimental.gguf`（59 MB） | 上の4つの重み差分の平均（rank 64、厳密に統合） | 54.8 / 48.3 / 53.4 | ネ→日 A/B 31.9→32.4・26.8→32.7、v4 検証 43.9→48.6。日→ネ A が −1.5（重大 1→3）で不採用 |

- 評価文（dev/A/B）とその言い換えは学習データから除いた。

- 注意（2026-11-30）：上の「開発用120組」の点数を出した学習データでは、開発用 221 行のうち 126 行の原文が学習データにも入っていた（`build_data.py` の履歴の作り方の誤り、修正済み）。その点数は実際より高めの可能性がある。学習外の文での比較は `docs/eval/2026-11-30_retrain-noleak.md`。
