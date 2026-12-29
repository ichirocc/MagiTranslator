# 聞き取った会話（chat_heard）の出典と使用許諾

このフォルダの `chat.*.tsv.gz` は、RealPersonaChat の発話を機械の声（Kokoro-82M）で読ませ、音声認識モデル Parakeet_ja_v5 が書いた文字と、元の発話を並べたものです。元の発話を改変（読み上げと書き起こし）した二次的著作物です。

- 出典：RealPersonaChat（nu-dialogue/real-persona-chat、コミット 28d0b6b）https://github.com/nu-dialogue/real-persona-chat
- 作者：山下紗苗、井上昂治、郭傲、望月翔太、河原達也、東中竜一郎（Yamashita et al., "RealPersonaChat: A Realistic Persona Chat Corpus with Interlocutors' Own Personalities", PACLIC 37, 2023）
- 使用許諾：クリエイティブ・コモンズ 表示 - 継承 4.0 国際（CC BY-SA 4.0）https://creativecommons.org/licenses/by-sa/4.0/deed.ja
- このフォルダのファイルも、同じ CC BY-SA 4.0 の下で配ります。変更点：発話を機械の声で読ませて認識させた文字を加え、列を「番号、声、前の発話の聞き取り、文の聞き取り、元の発話」に並べ替えた。
- 作者からのお願い（元のコーパスの説明より）：このデータから個人を特定しようとしないこと。特定の話者へのなりすましに用いないこと。
