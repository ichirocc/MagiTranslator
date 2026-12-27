# MagiTranslator

日本語⇄ネパール語、日本語⇄ベトナム語に特化した、オフラインで動く Android 用のリアルタイム翻訳アプリです。
[RTranslator](https://github.com/niedev/RTranslator)（Apache License 2.0）を元にしています。

- **トランシーバーモード**：1 台の端末で、2 つの言語を交互に話す
- **テキスト翻訳**
- **カメラ翻訳**：カメラで撮った写真か保存した画像の日本語を読み取って、ネパール語かベトナム語に訳す（テキスト画面の左下のカメラ）。読み間違いらしい文字は、写真のその部分と並べて直しの候補を出す

（RTranslator にあった、Bluetooth で 2 台の端末をつなぐ会話モードは削除しました。Bluetooth と位置情報の権限も使いません。）

| 役目 | 主に使うモデル | 控え（主のモデルが無いとき、使えないとき） |
|---|---|---|
| 翻訳 | PLaMo 3 Translate 0.8B（Built with PLaMo） | ネパール語は Madlad、ベトナム語は HY-MT |
| 日本語の聞き取り | Parakeet を、介護の言葉で追加で学習したもの | Whisper |
| ネパール語の聞き取り | IndicConformer を追加で学習したもの（アプリでは「新しいモデル」） | Whisper |
| ベトナム語の聞き取り | VietASR | 端末の Gemini、次に Whisper |
| 写真の文字の読み取り | ML Kit（モデルは APK に同梱） | — |

日本語⇄ネパール語は、英語を経由しない専用の処理（`jane`）を通します。
どれも端末の中で動くので、モデルをダウンロードした後はインターネットなしで使えます。

## インストール

1. [Releases](https://github.com/ichirocc/MagiTranslator/releases) から APK をダウンロードしてインストールする（Android 16 以上）
2. 初回起動時にモデルをダウンロードする（Wi-Fi 推奨）
3. 設定 → モデル管理 で、上の表のモデルをダウンロードする。PLaMo は、使用条件（PLaMo コミュニティライセンス）に同意してからダウンロードする

モデルは、このリポジトリのリリース [`models-v1`](https://github.com/ichirocc/MagiTranslator/releases/tag/models-v1) からダウンロードします。
次のものだけは、公開元の決まった版を直接ダウンロードします：PLaMo とベトナム語の聞き取りの前の版 VietASR（Hugging Face）、日本語・ネパール語・ベトナム語の聞き取り（ColabMagi のリリース、[日本語](https://github.com/ichirocc/ColabMagi/releases/tag/parakeet-ja-v5)・[ネパール語](https://github.com/ichirocc/ColabMagi/releases/tag/parakeet-ne-v2)・[ベトナム語](https://github.com/ichirocc/ColabMagi/releases/tag/vietasr-v2)）、話す人の声の聞き分け（[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-recongition-models) のリリース。お試しの設定を使うときだけ）。
ダウンロードしたファイルは SHA-256 を照合し、違っていれば使いません（[models/](models/)）。
パソコンからモデルを入れる（サイドロード）方法は、現在の版では使えません（[Sideloading.md](Sideloading.md)）。

## 通信とプライバシー

- アプリがインターネットに接続するのは、モデルをダウンロードするときと、利用者がアドレスを入れて辞書を読み込むとき、設定で「新しい版があるか確かめる」を押したときだけです
- 認識した文章や訳を、ほかの端末に送ることはありません
- 利用状況の解析やクラッシュ報告を、送ることはありません（ML Kit が利用状況を送る部品は、外してあります）
- プライバシーポリシー：[日本語](privacy/Privacy_Policy_MagiTranslator_ja.md)・[English](privacy/Privacy_Policy_MagiTranslator_en.md)
- 訳の読み上げは、今の版では使いません（端末の読み上げエンジンにも接続しません）

## 開発

- 仕様：[docs/spec_v2/SPEC_v2.md](docs/spec_v2/SPEC_v2.md)（正本。旧版 [docs/SPEC.md](docs/SPEC.md) は履歴）
- 相談と決定の記録：[docs/history/](docs/history/)（会話どうしの連絡は [docs/CONSULT.md](docs/CONSULT.md)）
- 評価記録：[docs/eval/](docs/eval/)、依存ライブラリ：[docs/DEPENDENCIES.md](docs/DEPENDENCIES.md)、ユーザー辞書：[dictionaries/](dictionaries/)
- 日本語⇄ネパール語の処理：[app/src/main/java/nie/translator/rtranslator/jane/README.md](app/src/main/java/nie/translator/rtranslator/jane/README.md)
- 翻訳の評価ツール：[tools/eval/](tools/eval/)、ネパール語 Whisper の書き出し：[tools/whisper_ne/](tools/whisper_ne/)

## ライセンスと謝辞

Apache License 2.0（[LICENSE.txt](LICENSE.txt)、[NOTICE.txt](NOTICE.txt)）。
元になった RTranslator は Luca Martino（niedev）さんの作品です。元の README は [docs/UPSTREAM_README.md](docs/UPSTREAM_README.md) に残してあります。
MagiTranslator への問い合わせや不具合報告は、RTranslator の作者ではなく、このリポジトリの [Issues](https://github.com/ichirocc/MagiTranslator/issues) にお願いします。
