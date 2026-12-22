# 日本語音声認識の非公開テスト集（asr_eval）

スマホが保存した録音（`Download/MagiTranslator/asr_*_ja.m4a`、設定「認識した音声を保存」）に正しい文字起こしを付け、認識の誤りを数えるための道具。

**録音と文字起こしはリポジトリに入れない。** 作業フォルダは `tools/asr_eval/data/` で、ここは `.gitignore` 済み。受け渡しは暗号化してから。

## 手順
1. 録音を `data/audio/` にコピーする。
2. 一覧を作る：`python3 -I make_sheet.py data/audio data/sheet.tsv`
   - 列：`file`、`hyp`（アプリの認識結果）、`ref`（正しい文字起こし）、`note`。
   - `hyp` は、ログに `asr_*` のファイル名と結果が並んでいれば `--log app.log` で自動で埋める。埋まらない行は手で埋める。
3. `ref` に、実際に言った通りの文字を書く（句読点は不要。数字は聞いた通りの書き方で）。
4. 採点：`python3 -I score.py data/sheet.tsv`
   - 出るもの：
     - 全体の文字誤り率（CER）
     - 末尾の語が抜けた件数（`ref` の最後の2文字以上が `hyp` に無い）
     - 先頭が抜けた件数
     - 言っていない文字が足された件数
     - 誤りの多い順に上位10件

目安は100〜200件。設定（parakeetValidLength、ctcOneCharTail など）をオンにした版とオフの版で同じ録音を比べるときは、`hyp` 列だけ入れ替えて採点する。
