# 本人用の翻訳モデル（暗号化、Built with PLaMo）

Built with PLaMo. PLaMo 3 Translate 0.8B（Preferred Networks）用の LoRA アダプタを AES-256-GCM で暗号化したもの。
PLaMo Community License の「派生モデル」。使用・再配布はライセンス（`PLaMo-Community-License-*.txt`）に従うこと。

鍵はこのリポジトリ、Actions、インストール用ファイルのどれにも入れない。鍵がなければ開けない。

| ファイル | 版 | .enc の大きさ / SHA-256 | 元の .gguf の大きさ / SHA-256 |
|---|---|---|---|
| `plamo-3-translate-0.8b-personal-20261226-2.gguf.enc` | 20261226-2 | 29,631,356 / `9107a5740eb8262767dd6ab35c2e3195a2a97cdea7bbc5d762bb4678166b6ccc` | 29,631,328 / `54f860317277059b4638d83dd1392eb632c5f6e7499108c18975f684dea8a857` |

- 中身は 20261226-1 と同じ重み（元の .gguf の SHA-256 が同じ）。公開の場所に置くために新しい鍵で暗号化し直したので、版の名前を変えた。前の版の鍵では開かない。
- 形式は `PersonalModelCrypto` と同じ：nonce(12) + 暗号文 + GCM タグ(16)、AAD は版の文字列（UTF-8）。
- 一度公開したファイルは、この名前のまま中身を変えない。次の版は新しい名前で足す。
