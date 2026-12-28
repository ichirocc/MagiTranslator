"""5文 × 5地域の、1拍ごとの高低の表。H=高い L=低い、/ は文節の切れ目、| は間（ま）。"""
TEXTS = {
 1: "朝ごはんのあと、薬を飲みましたか。",
 2: "枕が低いと、首が痛くなります。",
 3: "足が重いです。外は歩かないでください。",
 4: "雨がやんだら、橋まで散歩します。",
 5: "涙が出たら、目を洗ってください。",
}
KANA = {
 1: "あさごはんの/あと|くすりを/のみましたか",
 2: "まくらが/ひくいと|くびが/いたく/なります",
 3: "あしが/おもいです|そとは/あるかないで/ください",
 4: "あめが/やんだら|はしまで/さんぽします",
 5: "なみだが/でたら|めを/あらってください",
}
P = {
 "東": {
  1: "LHHLLL/HL|LHHH/LHHLLL",
  2: "HLLL/LHLL|LHH/HLL/LHHL",
  3: "LHL/LHLLL|HLL/LHHLLL/LHHL",
  4: "HLL/LHHL|LHLL/LHHHHL",
  5: "HLLL/HLL|HL/LHHHHHHL",
 },
 "西": {
  1: "LLHLLL/LH|LHLL/LLHLLL",
  2: "HLLL/HLLL|HHH/HLL/LLLH",
  3: "HLL/HLLLL|LLH/LLHLLL/HHLL",
  4: "LHL/HLLL|HLLL/HHHHHH",
  5: "HLLL/HLL|LH/HLLL/HHLL",
 },
 "北": {
  1: "LLHHHH/LH|LLLH/LLHHHL",
  2: "LHHH/LHHH|LLH/LHH/LLHL",
  3: "LHH/LLLHL|LHH/LLLHHH/LLHL",
  4: "LHH/LLHH|LLLH/LLLLHL",
  5: "LHHH/HHH|HH/LLLLLLHL",
 },
 "南": {
  1: "LLLLLH/LH|LLLH/LLLLLH",
  2: "LLLH/LLLH|LHL/LLH/LLLH",
  3: "LLH/LLLHL|LLH/LLLLLH/LHLL",
  4: "LLH/LLHL|LLHL/LLLLHL",
  5: "LLLH/LLH|LH/LHHL/LHLL",
 },
}
P["上伊那"] = dict(P["東"])
P["上伊那"][2] = "LHLL/LHLL|LHH/HLL/LHHL"
P["上伊那"][3] = "LHL/LHHHL|HLL/LHHHLL/LHHL"
P["上伊那"][5] = "LHLL/HLL|HL/LHHHHHHL"
VOICED = {"西", "上伊那"}      # 母音を無声にしない地域
QUESTION = {1: {"東": +1, "西": +1, "北": +1, "上伊那": +1, "南": -1}}  # 文末 +1=上げる -1=下げる

import re as _re
def _cuts(s, sep="[/|]"):
    out, n = [], 0
    for x in _re.split(sep, s):
        n += len([c for c in x if c not in "ゃゅょ/"]); out.append(n)
    return out
for _r, _d in P.items():          # 拍の数と切れ目が合わなければ止める
    for _n, _s in _d.items():
        assert _cuts(KANA[_n], r"\|") == _cuts(_s, r"\|") and set(_cuts(KANA[_n])) <= set(_cuts(_s)), (_r, _n)
