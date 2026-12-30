"""Translation quality metrics for ja<->ne evaluation (SPEC §20.2).

Pure Python 3, no dependencies. Negation / number logic is a faithful port of
app/src/main/java/nie/translator/rtranslator/jane/TranslationValidator.java and
QualityScorer.numbers(); keep both in sync when either changes.
"""
import decimal
import re
import string
import unicodedata
from collections import Counter

# ---------------------------------------------------------------- chrF++
CHAR_ORDER, WORD_ORDER, BETA = 6, 2, 2
_EPS = 1e-16


def _char_ngrams(s, n):
    s = "".join(s.split())  # sacrebleu: whitespace removed for char n-grams
    return Counter(s[i:i + n] for i in range(len(s) - n + 1))


def _words(s):
    """sacrebleu chrF++ word split: one punctuation char split off a token edge."""
    out = []
    for tok in s.split():
        if len(tok) == 1:
            out.append(tok)
        elif tok[-1] in string.punctuation:
            out.extend([tok[:-1], tok[-1]])
        elif tok[0] in string.punctuation:
            out.extend([tok[0], tok[1:]])
        else:
            out.append(tok)
    return out


def _word_ngrams(words, n):
    return Counter(tuple(words[i:i + n]) for i in range(len(words) - n + 1))


def chrf_stats(hyp, ref, char_order=CHAR_ORDER, word_order=WORD_ORDER):
    """[hyp_count, ref_count, match] per n-gram order (chars 1..6, then words 1..2)."""
    stats = []
    for n in range(1, char_order + 1):
        h, r = _char_ngrams(hyp, n), _char_ngrams(ref, n)
        stats.append([sum(h.values()), sum(r.values()), sum((h & r).values())])
    hw, rw = _words(hyp), _words(ref)
    for n in range(1, word_order + 1):
        h, r = _word_ngrams(hw, n), _word_ngrams(rw, n)
        stats.append([sum(h.values()), sum(r.values()), sum((h & r).values())])
    return stats


def _f_from_stats(stats, beta=BETA):
    """sacrebleu 2.x default (effective-order smoothing): average P and R over orders, then F_beta."""
    factor = beta ** 2
    avg_p = avg_r = 0.0
    eff = 0
    for n_hyp, n_ref, n_match in stats:
        if n_hyp > 0 and n_ref > 0:
            avg_p += n_match / n_hyp
            avg_r += n_match / n_ref
            eff += 1
    if eff == 0:
        return 0.0
    avg_p /= eff
    avg_r /= eff
    if avg_p + avg_r == 0:
        return 0.0
    return 100.0 * (1 + factor) * avg_p * avg_r / (factor * avg_p + avg_r)


def chrf_pp_sentence(hyp, ref):
    return _f_from_stats(chrf_stats(hyp, ref))


def chrf_pp_corpus(hyps, refs):
    """Corpus chrF++ (stats summed over sentences, as sacrebleu does)."""
    hyps, refs = list(hyps), list(refs)
    if len(hyps) != len(refs):   # zip() dropped the extra sentences silently
        raise ValueError(f"hypothesis/reference length mismatch: {len(hyps)} != {len(refs)}")
    total = None
    for h, r in zip(hyps, refs):
        st = chrf_stats(h, r)
        total = st if total is None else [[a + b for a, b in zip(x, y)] for x, y in zip(total, st)]
    return 0.0 if total is None else _f_from_stats(total)


def chrf_pp_corpus_multi(hyps, refs_list):
    """Corpus chrF++ with several references per sentence (sacrebleu's rule): each sentence adds the stats of
    the reference it matches best. refs_list[i] is a list of references for hyps[i]; empty ones are ignored."""
    hyps, refs_list = list(hyps), list(refs_list)
    if len(hyps) != len(refs_list):
        raise ValueError(f"hypothesis/reference length mismatch: {len(hyps)} != {len(refs_list)}")
    total = None
    for h, refs in zip(hyps, refs_list):
        refs = [r for r in refs if r and r.strip()]
        if not refs:
            continue
        st = max((chrf_stats(h, r) for r in refs), key=_f_from_stats)
        total = st if total is None else [[a + b for a, b in zip(x, y)] for x, y in zip(total, st)]
    return 0.0 if total is None else _f_from_stats(total)


# ---------------------------------------------------------------- numbers (QualityScorer.numbers)
# a minus is a sign unless it follows a digit, a Latin letter or a Devanagari letter (same rule as Numbers.java):
# "気温は-5度" -> -5, "5-10" / "COVID-19" / "पेज-2" -> dashes
_NUMBER = re.compile(r"(?:(?<![0-9A-Za-z\u0900-\u0963\u0966-\u097F])-)?[0-9]+(?:\.[0-9]+)?")  # Java \d is ASCII-only by default


# digits of a name, not a count: SpO2, CO2, HbA1c
_NAME_DIGITS = re.compile(r"(?<![A-Za-z])(?:(?:SpO|SaO|PaO|PaCO|CO|O)2|HbA1c|A1c)(?![A-Za-z0-9])", re.I | re.A)

_NE_LETTER = "\u0900-\u0963\u0966-\u097F"
# whole Nepali number words 1-20, the tens and 25 (छ = 6 is left out: it is also the copula "is"; सत्र = 17 also "session")
_NE_NUMBER_VALUE = {"एक": "1", "एक्लै": "1", "दुई": "2", "तीन": "3", "चार": "4", "पाँच": "5", "सात": "7", "आठ": "8", "नौ": "9", "दश": "10", "दस": "10", "एघार": "11", "बाह्र": "12", "तेह्र": "13", "चौध": "14", "पन्ध्र": "15", "सोह्र": "16", "अठार": "18", "उन्नाइस": "19", "बीस": "20", "पच्चीस": "25", "तीस": "30", "चालीस": "40", "पचास": "50", "साठी": "60", "सत्तरी": "70", "असी": "80", "नब्बे": "90"}
# एक in एक छिन (a moment), एक पटक (once), एक-एक / एक-अर्का (one by one, each other) ... is not a count
_NE_ONE_IDIOM = "(?!\\s*(?:छिन|पटक|चोटि|चोटी|गाँस|किसिम|प्रकार|दम|साथ|-|‑))"
_NE_NUMBER_WORD = re.compile("(?<![" + _NE_LETTER + "])(" + "|".join("(?<![-‑])" + w + _NE_ONE_IDIOM if w == "एक" else w for w in sorted(_NE_NUMBER_VALUE, key=len, reverse=True)) + ")(?=(?:(?<!एक)ै)?(?:वटा|ओटा|जना|एस)?(?![" + _NE_LETTER + "]))")   # तीनवटा, दसजना: a counter suffix
_NE_REPEATED = re.compile("(?<![" + _NE_LETTER + "])((" + "|".join(sorted(_NE_NUMBER_VALUE, key=len, reverse=True)) + ")(?:वटा|ओटा)?)[\\s\\-‑]+\\1(?![" + _NE_LETTER + "])")
# पाँचौँ पटक = 5回目 (magi.606, NUMBER_LOST on a right translation). दशौँ, बीसौँ, पचासौँ are left out: also "tens of", "scores of"
_NE_ORDINAL_VALUE = {"दोस्रो": "2", "तेस्रो": "3", "चौथो": "4", "पाँच": "5", "पाच": "5", "छैट": "6", "छैठ": "6", "छठ": "6", "सात": "7", "आठ": "8", "नव": "9", "एघार": "11", "बाह्र": "12", "तेह्र": "13", "चौध": "14", "पन्ध्र": "15", "सोह्र": "16", "सत्र": "17", "अठार": "18", "उन्नाइस": "19", "पच्चीस": "25"}
_NE_ORDINAL = re.compile("(?<![" + _NE_LETTER + "])(?:(दोस्रो|तेस्रो|चौथो)(?![" + _NE_LETTER + "])|(" + "|".join(list(_NE_ORDINAL_VALUE)[3:]) + ")(?:ौँ|ौं|औँ|औं)(?=(?:को|का|की|मा|बाट)?(?![" + _NE_LETTER + "])))")
_NE_MULTIPLIED = re.compile("(?<![0-9.])([0-9]+(?:\\.[0-9]+)?)\\s*(सय|हजार|लाख|करोड|अर्ब|खर्ब|मिलियन|बिलियन)(?![" + _NE_LETTER + "])")
# magi.506: ३ लाख ५० हजार = 350000: one number, each scale below the one before (same rule as Numbers.java NE_SCALES)
_NE_SCALES = re.compile("(?<![0-9.])[0-9]{1,9}\\s+(?:हजार|लाख|करोड|अर्ब)(?:\\s+[0-9]{1,3}\\s+(?:सय|हजार|लाख|करोड))+(?![" + _NE_LETTER + "])")
_NE_HALF_PAST = re.compile(r"साढे\s*([0-9]+)\s*(?=बजे)")
# magi.422: a minus said in words before a number is its sign (same rule as Numbers.java NE_MINUS)
_NE_MINUS = re.compile("(?<![" + _NE_LETTER + "])(?:माइनस|शून्यभन्दा\\s*तल(?:को)?|ऋण(?=\\s*[0-9]+(?:\\.[0-9]+)?\\s*डिग्री))\\s*(?=[0-9])")
_NE_MULT = {"सय": 100, "हजार": 1000, "लाख": 100000, "करोड": 10000000, "अर्ब": 10**9, "खर्ब": 10**11, "मिलियन": 10**6, "बिलियन": 10**9}   # magi.511: from अर्ब on


def numbers(s):
    if s is None:
        return []
    t = unicodedata.normalize("NFKC", s)
    t = "".join(chr(ord("0") + ord(c) - 0x0966) if 0x0966 <= ord(c) <= 0x096F else "-" if c == "\u2212" else c for c in t)
    t = _NAME_DIGITS.sub(" ", t)
    t = re.sub(r"(?<=[0-9]),(?=[0-9]{3})", "", t)
    t = _NE_REPEATED.sub(r"\1", t)   # दुईवटा दुईवटा, एक-एक (= 2個ずつ, 一つずつ): one number
    t = _NE_ORDINAL.sub(lambda m: _NE_ORDINAL_VALUE[m.group(1) or m.group(2)], t)   # दोस्रो वर्ष = 2年目
    t = _NE_NUMBER_WORD.sub(lambda m: _NE_NUMBER_VALUE[m.group(1)], t)
    t = _NE_MINUS.sub(" -", t)   # माइनस पाँच = -5 (magi.422)
    t = _NE_HALF_PAST.sub(r"\1 30 ", t)   # साढे दुई बजे = 2時半 (2:30)
    # up to 12 digits are multiplied (a longer digit run is left as written: no overflow, same as Java)
    t = _NE_SCALES.sub(_scales, t)
    t = _NE_MULTIPLIED.sub(_multiply, t)
    return [re.sub(r"^(-?)0+(?=[0-9])", r"\1", m.group()) for m in _NUMBER.finditer(t)]


# ---------------------------------------------------------------- magi.506: NePieces.lost
_P_COUNTS = {"ए": 1, "द": 2, "त": 3, "च": 4, "प": 5}
_P_MED = "औषधि|औषधी|दबाई|दवाई|दवा|ट्याब्लेट|क्याप्सुल|सिटामोल"
_P_SAID = re.compile("(?<![" + _NE_LETTER + "])(?:(एउटा|दुईटा|दुइटा|दुईवटा|दुइवटा|तीनटा|तीनवटा|चारवटा|पाँचवटा|(?:एक|दुई|दुइ|तीन|चार|पाँच) वटा)|([1-9१-९]) ?(?:वटा|ओटा|थान|चक्की))(?![" + _NE_LETTER + "])")
_P_DOSE = re.compile("(?<![" + _NE_LETTER + "])(?:" + _P_MED + "|चक्की|गोली)")
_P_TIME = re.compile("दिन(?!ु|े|्|छ|होस)|पटक|चोटि|चोटी|पल्ट|हप्ता|महिना|महीना|गते|तारिख|खुराक|मात्रा|छाक|रोज|सधैं|सधैँ|हरेक|प्रति|दैनिक")
_P_NOT_IN = "(?<![0-9０-９一二三四五六七八九十月第])"
_P_DAYS_OR_TIMES = re.compile(_P_NOT_IN + "([1-9１-９一二三四五六七八九])(?:日|回)(?!目)")
_P_EVERY_DAYS = re.compile(_P_NOT_IN + "([2-9２-９二三四五六七八九])日(?:に|おき|ごと|毎|分)")
_P_DAYS_SAID = re.compile(r"([1-9१-९]|दुई|दुइ|तीन|चार|पाँच|छ|सात|आठ|नौ)\s*दिन(?!ु|े|्|छ|होस)")
_P_DAY_WORDS = {"दुई": 2, "दुइ": 2, "तीन": 3, "चार": 4, "पाँच": 5, "छ": 6, "सात": 7, "आठ": 8, "नौ": 9}


def pieces_lost(ne, ja):
    """The count of a thing (दुईवटा) that became days or times (2日分, 2回) in the Japanese, or None."""
    src = unicodedata.normalize("NFC", ne)
    said = {_P_COUNTS[m.group(1)[0]] if m.group(1) else int(m.group(2)) for m in _P_SAID.finditer(src)}
    if not _P_DOSE.search(src):
        said.discard(1)
    if not said:
        return None
    for m in _P_DAYS_SAID.finditer(src):
        said.discard(_P_DAY_WORDS[m.group(1)] if m.group(1) in _P_DAY_WORDS else int(m.group(1)))
    for m in (_P_EVERY_DAYS if _P_TIME.search(src) else _P_DAYS_OR_TIMES).finditer(ja):
        k = "一二三四五六七八九".find(m.group(1))
        n = k + 1 if k >= 0 else int(m.group(1))
        if n in said:
            return str(n)
    return None


def _scales(m):
    w = m.group(0).split()
    total, above = 0, None
    for n, u in zip(w[::2], w[1::2]):
        part = int(n) * _NE_MULT[u]
        if above is not None and part >= above:
            return m.group(0)
        total += part
        above = _NE_MULT[u]
    return str(total)


def _multiply(m):
    digits = m.group(1)
    if len(digits.split(".")[0]) > 12:
        return m.group(0)
    v = (decimal.Decimal(digits) * _NE_MULT[m.group(2)]).normalize()
    return format(v, "f")


# ---------------------------------------------------------------- kanji numerals (KanjiNumber.toDigits)
_DIGITS = "〇一二三四五六七八九"
_NUM_COUNTER = re.compile("([〇一二三四五六七八九十百千万億兆]+)(?=時|分|秒|円|人|名|日|月|年|歳|才|個|回|本|枚|階|週間|時間|ヶ月|か月|キロ|メートル)")
_HALF_HOUR = re.compile(r"([0-9]+)時半")
_IDIOMS = ("一時金", "何十", "も一日", "一人前", "一人っ子", "一人ひとり", "一日中", "一時的", "一回り", "二人三脚", "一枚岩", "十人十色", "一年中",
           "三日月", "三日坊主", "万年筆", "万年床", "一時停止", "一時期", "一時帰国", "一時保存", "二日酔い", "百人一首", "五月雨", "五月蝿", "一時中断", "一時外出", "一時退院", "一時預かり")
_JUPPUN_AFTER = re.compile("分(?:間|後|前|以内|ほど|くらい|ぐらい|程度|おき|ごと)")


def _parse_kanji(k):
    if not any(c in k for c in "十百千万億兆"):
        v = 0
        for c in k:
            d = _DIGITS.find(c)
            if d < 0:
                return -1
            v = v * 10 + d
        return v
    total = man = section = num = 0
    for c in k:
        d = _DIGITS.find(c)
        if d >= 0:
            num = d
            continue
        unit = {"十": 10, "百": 100, "千": 1000}.get(c)
        if unit:
            section += (num or 1) * unit
            num = 0
        elif c == "万":
            man += (section + num or 1) * 10000
            section = num = 0
        elif c in "億兆":
            total += (man + section + num or 1) * (100000000 if c == "億" else 1000000000000)
            man = section = num = 0
        else:
            return -1
    return total + man + section + num


# a bare 一時 before 、/は/の = "for a while" unless the text talks about clock times (KanjiNumber.ichijiPeriod)
_ICHIJI = re.compile("(?<![〇一二三四五六七八九十百千0-9０-９])一時(?=[、,はの])")
_CLOCK = re.compile("午前|午後|時半|[0-9０-９]+分|(?<![〇一二三四五六七八九十百千0-9０-９])(?:[〇二三四五六七八九十0-9０-９][〇一二三四五六七八九十0-9０-９]*|一[〇一二三四五六七八九十0-9０-９]+)時(?!間|期|的|代)")


def ichiji_period(text):
    if text is None or "一時" not in text or _CLOCK.search(text):
        return text
    return _ICHIJI.sub(lambda m: "\ue002" if text.startswith("の", m.end()) else "一時期", text)


def kanji_to_digits(text):
    """Port of KanjiNumber.toDigits: 三人 -> 3人, 三時半 -> 3時30分; idioms and 十分 (= enough) kept."""
    text = ichiji_period(text)
    saved = []
    for idiom in _IDIOMS:
        if idiom in text:
            saved.append(idiom)
            text = text.replace(idiom, "\ue000%d\ue001" % (len(saved) - 1))

    def repl(m):
        k = m.group(1)
        if k in ("万", "億", "兆"):
            return k
        if k == "十" and text.startswith("分", m.end()):
            after_hour = m.start() > 0 and text[m.start() - 1] == "時"
            if not (after_hour or _JUPPUN_AFTER.match(text, m.end())):
                return k
        v = _parse_kanji(k)
        return k if v < 0 else str(v)

    text = _mixed(text)
    out = _HALF_HOUR.sub(r"\1時30分", _NUM_COUNTER.sub(repl, text))
    for i, idiom in enumerate(saved):
        out = out.replace("\ue000%d\ue001" % i, idiom)
    return _same_value(out.replace("\ue002", "一時"))


_MIXED = re.compile(r"(?<![0-9０-９.,．])((?:[0-9０-９]+(?:[.．][0-9０-９]+)?[億万千百])+[0-9０-９]*)(?![0-9０-９])")


def _mixed(t):
    """Port of KanjiNumber.mixed (magi.239): 4万5千 -> 45000, 50万 -> 500000, 1億2000万 -> 120000000."""
    from decimal import Decimal
    if not any(u in t for u in "万千百億"):
        return t

    def repl(m):
        total = section = Decimal(0)
        num = ""
        for c in m.group(1):
            if "０" <= c <= "９":
                c = chr(ord("0") + ord(c) - ord("０"))
            if c == "．":
                c = "."
            if c.isdigit() or c == ".":
                num += c
                continue
            n = Decimal(num) if num else Decimal(1)
            num = ""
            if c == "百":
                section += n * 100
            elif c == "千":
                section += n * 1000
            elif c == "万":
                total += (section + n) * 10000
                section = Decimal(0)
            else:
                total += (section + n) * 100000000
                section = Decimal(0)
        if num:
            section += Decimal(num)
        v = (total + section).normalize()
        return format(v, "f")
    return _MIXED.sub(repl, t)


_TEMP_BU = re.compile(r"([0-9]+)度([0-9])分")
_WARI = re.compile(r"([0-9]+)割(?![引増合りか])")


def _same_value(t):
    """Port of KanjiNumber.sameValue: 38度2分 -> 38.2度, 8割 -> 80% (半年 stays as text, as in Java since magi.326)."""
    t = _TEMP_BU.sub(r"\1.\2度", t)
    t = _WARI.sub(lambda m: str(int(m.group(1)) * 10) + "%", t)
    return t


def numbers_preserved(src, hyp, hyp_lang=None):
    """True if every source number appears in hyp (multiset). None if source has no numbers.
    With hyp_lang == "ja", kanji numerals in hyp are converted first (as validateNeToJa does)."""
    a = numbers(src)
    if not a:
        return None
    rest = list(numbers(kanji_to_digits(hyp) if hyp_lang == "ja" else hyp))
    for n in a:
        if n in rest:
            rest.remove(n)
        else:
            return False
    return True


# ---------------------------------------------------------------- negation (TranslationValidator)
JA_NEG = re.compile(r"(ない|なかった|なくて|ないで|ません|ませんでした|(?:では|じゃ)なく|(?<=[ぁ-ん一-龯])ず(?=[、。に]|$)|(?<=[さかがたばまらわな])ず(?=[一-龯そすこあ])|ぬ(?=[、。]|$))")
# 〜くない? / 〜じゃない? asks for agreement, like the Nepali tag question …होइन र? (mirrors JaAnalyzer.CONFIRM_QUESTION)
JA_CONFIRM_QUESTION = re.compile(r"(く|じゃ|では|でわ)ない(?:ですか|でしょうか|の|かな|よね|か)?(?=[?？])")
JA_NOT_NEGATION = re.compile(
    r"((?:少|すく|危|あぶ|切|せつ|だらし|つまら|くだら|もったい|勿体|仕方が?|しかたが?|間違い|違い|半端|きた|おさ|はか|儚|ぎこち|"
    r"情け|なさけ|頼り|たより|物足り|もの足り|ものたり|申し訳|申しわけ|そっけ|素っ気|あどけ|あっけ|呆気|味気|あじけ)な(?:い|く|かっ|さ|け)|"
    r"汚い|幼い|ない形|必ず|死ぬ|欠かせ(?:ない|ません)|しか[^。！？、]{0,12}?(?:ない|ません|ず|なかっ)|なきゃなり(?:ません|ない)|(?:よく|いいんじゃ)ない(?=？|\?|。?$)|欠かさ(?:ず|ない)|すみません|すいません|申し訳(あり|ござい)ません|かもしれ(ない|ません|なく|なかっ)|なければ(なら|なり|いけ)(ない|ません)|なくては(なら|なり|いけ)(ない|ません)|ないと(いけ|だめ|ダメ)(ない|ません|なく|なかっ)?|ませんか(?!ら)|(?:じゃ|では)ない(?:です|でしょう)?か(?!も)|ないか(?=[、]?[^。！？]{0,16}?(?:確認|見|観察|チェック|調べ|伸ばし|直し|点検|検査|測))|ないうちに|手が離せ(?:ない|ません)|変わり(?:は)?(?:ない|ありません)|(?<![一-龯])まず|はず|ずつ|ずっと|(?:し)?なきゃ(?:いけ|なら)(?:ない|ません)|ないかどうか|なくちゃ(?:いけ|なら|だめ|ダメ)(?:ない|ません)?|なくはない|ないわけには(?:いか|行か)(?:ない|ず|ん)|ないと(?=[ねな]?[。！]?$|ね)|なかったか(?=[、]?[^。！？]{0,16}?(?:どうか|確認|見|調べ|点検|チェック|測))|ないか(?=[、]?考え)|(?:いただけ|もらえ|くれ)ない(?:(?:でしょうか|ですか|か)(?=[?？。]|$)|(?=[?？]))|ない(?:ですか|でしょうか|の|かな|か)?(?=[?？])|とりあえず|相変わらず|何となく|なんとなく|間もなく|まもなく|遠慮なく|限りなく|(?:少|すく)なからず|ないがしろ)")
NE_NEG_WORD = re.compile(r"(छैन|छैनन्|छैनौं|छैनौ|होइन|होइनन्|हुँदैन|हुन्न|दैन|दैनन्|दैनौं|दैनौ|दिनँ|दिनौं|दिनौ|(?:[ँं]|[क-तन-ह]्)दिन|हुन्नँ|न्नँ)[ँं]?(?:थ्यो|थे|थिन्|थ्यौं)?$")
NE_NEG_NN = re.compile(r"[\u093E-\u094C\u0901\u0902]न्नँ?$")
NE_NN_NOT_NEGATION = {"भिन्न", "विभिन्न", "खिन्न", "छिन्न", "छिन्नभिन्न", "सुन्न", "किन्न", "बुन्न", "चिन्न", "थुन्न"}
NE_TAG_QUESTION = re.compile(r"[,،]?\s*(?:होइन|हैन)\s*(?:र|त|नि)?\s*[?？]")
NE_ALTERNATIVE = re.compile(r"(\S+)\s+कि\s+\S+")
# magi.180: तातो त छैन (नि)? = 熱くないですか？ (agreement, as JA_CONFIRM_QUESTION); …थिएन र? = 〜ましたよね (mirrors NeAnalyzer)
NE_CONFIRM_QUESTION = re.compile(r"(?<![\u0900-\u0963\u0966-\u097F])त\s+छैन\s*(?:नि|र)?\s*[?？]|(?:थिएन|छैन)\s*र\s*[?？]")
# negative past: गएन / आएन / गरेन (3rd person), गइनँ / गरिनँ (1st/2nd person); loanwords in े+न listed
NE_NEG_PAST = re.compile("(?:[एइ]न|ेन|िनँ|िनन्|िनौं|िनौ)(?:ँ|न्|ौं|ौँ|ौ)?(?:छ)?$")
NE_NEG_PAST_NOT = {"येन", "ट्रेन", "प्लेन", "ब्रेन", "स्पेन", "चेन", "लेन", "सेन", "मेन", "जेन", "डेन", "केन", "पेन", "टेन",
                   "हेन", "क्रेन", "भेन", "चिकेन", "सुमिमासेन", "ब्योउइन", "ब्योइन", "किन्डरगार्टेन"}
NE_NEG_PREFIX = re.compile(r"^न(?:[क-ह]|[अआइईउऊएऐओऔ])")
NE_NOT_NEGATION = ("नमस्ते", "नमस्कार", "नर्भस", "नली", "नयाँ", "नजिक", "नदी", "नक्सा", "नक्शा", "नम्बर", "नरम", "नर्स", "नवीकरण", "नवौँ", "नवौं", "नलको", "नलमा", "नलबाट", "नलका", "नलले", "नसाको", "नसामा", "नसाबाट", "नसाले", "नसालाई", "नसाह", "नसाका", "नसाकी",
                   "नक्कली", "नतिजा", "नर्सरी", "नगरपालिका", "नगरमा", "नगरको", "नगरका", "नगरले", "नगरबाट", "नगरवासी",
                   "नगद", "नमुना", "नम्र", "नजर", "नरक", "नमन", "नशा", "नकल", "नरिवल", "नवीन", "नवम्बर", "नब्बे", "नहर",
                   "नवजात", "नक्सली", "नमक", "नवौं", "नरेन्द्र", "नरेश", "नवराज", "नकारात्मक", "नक्षत्र", "नक्कल", "नवशिशु", "नङ", "नलिहाड")
# ne->ja: the Japanese says "no" without ない (だめ, 防ぐ, 〜な！, だけでなく, いいえ, まだです ...)
JA_POTENTIAL_NEG = re.compile(r"(?:られ|[えけげせねべめれ])(?:ない(?!で(?![すし]))|ません)|そうに(?:ない|ありません|もない)")
NE_DIFFICULT = re.compile(r"गाह्रो|मुस्किल|कठिन")
JA_NEG_MEANING = re.compile(r"ませんか|だめ|思わぬ|なけれ|苦手|よかったら|ないように|ううん|ダメ|駄目|いいえ|^いえ|[、。\s]いえ[、。]|けっこう|結構|まだ(?:です|[。]|$)|嫌い|きらい|防[ぐぎ]|避け|づらい|にくい|違[いうっ]|おかしい|悪い|わるい|不在|無意識|残念|大丈夫|ゆっくりで|[るぐむぶつすくう]な[！!]|[るぐむぶつすく]なって|せず(?![っつ])|(?:(?<=[^あ絶敢]え)|(?<=[けげてねべめれ])|(?<=でき)|(?<=起き)|(?<=足り))ず(?=[一-龯])|でなく|いやです|やめた方|久しぶり|不足|不勉強|拒否|席を外|予防|平気|禁食|滑り止め|洗い残し|抜けて|しか[^。！？]{0,12}?(?:ない|ません)|まだなん|遠慮しておきます|遠慮します|(?<!よう)に気をつけ")
# polysemous care words: (sense, ja context, ne wrong-sense, ne right-sense); soft WORD_SENSE when only the wrong sense appears
WORD_SENSES = [
    ('下げる(熱・血圧)', re.compile(r"(熱|血圧|体温|熱さまし)[^。]{0,6}下げ"), re.compile(r"लैजा|हटाउ"), re.compile(r"घट|कम")),
    ('下げる(食器)', re.compile(r"(食器|お皿|皿|お膳|トレー|下膳)[^。]{0,6}下げ|下膳"), re.compile(r"घटाउ|कम गर"), re.compile(r"लैजा|हटाउ|उठाउ|सफा")),
    ('かける(声)', re.compile(r"声を?かけ|声かけ"), re.compile(r"फोन"), re.compile(r"बोला|कुरा|भन")),
    ('かける(布団)', re.compile(r"(布団|毛布|タオルケット|ひざ掛け|膝掛け)[^。]{0,4}かけ"), re.compile(r"फोन|बोला"), re.compile(r"ओढा|ढाक|राख")),
    ('上がる(熱)', re.compile(r"熱が上が"), re.compile(r"माथि"), re.compile(r"बढ|आयो|आउ")),
    ('出る(便)', re.compile(r"(便|うんち|おしっこ|尿)が出"), re.compile(r"बाहिर"), re.compile(r"दिसा|पिसाब|मल|मूत्र")),
]
# opposite pairs (label, ja1, ne1, ja2, ne2): the source says one side, the output only the other (昨日 -> भोलि)
ANTONYM_PAIRS = [
    ('昨日/明日', re.compile(r"昨日|きのう"), re.compile(r"हिजो"), re.compile(r"明日|あした"), re.compile(r"भोलि")),
    ('右/左', re.compile(r"右"), re.compile(r"दायाँ|दाहिने"), re.compile(r"左"), re.compile(r"बायाँ|देब्रे")),
    ('朝/夜', re.compile(r"朝"), re.compile(r"बिहान"), re.compile(r"夜|晩|夕方"), re.compile(r"बेलुका|राति|साँझ")),
    ('熱/冷', re.compile(r"熱い|暑い|あつい"), re.compile(r"तातो|गर्मी"), re.compile(r"冷たい|寒い|つめたい|さむい"), re.compile(r"चिसो|जाडो")),
]


def antonym_swapped(src, hyp, src_lang):
    for name, ja1, ne1, ja2, ne2 in ANTONYM_PAIRS:
        sides = [(ja1, ne1, ja2, ne2), (ja2, ne2, ja1, ne1)] if src_lang == "ja" else [(ne1, ja1, ne2, ja2), (ne2, ja2, ne1, ja1)]
        for s1, t1, s2, t2 in sides:
            if s1.search(src) and not s2.search(src) and t2.search(hyp) and not t1.search(hyp):
                return name
    return None


NE_ANSWER_NO = re.compile(r"^\s*(?:होइन|हैन|अहँ|अँह|अहं)\s*[,،।]?\s*")
JA_ANSWER_NO = re.compile(r"^\s*(?:いいえ|いえ|(?:いや)+)\s*[、,。]?\s*")


def _ja_for_neg_cover(ne, ja):
    """A leading いいえ only covers the Nepali "no" answer word: when the rest of the Nepali is negated too
    (होइन, अझै सबै सम्झेको छैन), the rest of the Japanese must carry the negation (いいえ、まだ全部覚えています is wrong)."""
    rest = NE_ANSWER_NO.sub("", ne, count=1)
    if rest != ne and ne_has_negation(rest):
        return JA_ANSWER_NO.sub("", ja, count=1)
    return ja


# magi.412: the blanks are spelled out (ASCII blanks + NBSP + full-width space), the same class as TranslationValidator.WS,
# so that the JVM (ASCII \s), Android (ICU, Unicode \s) and this port agree
JA_ANSWER_IYA = re.compile(r"^[ \t\n\x0b\f\r\u00a0\u3000]*(?:いや)+[ \t\n\x0b\f\r\u00a0\u3000]*[、,。]")
# the "no" as an answer word of its own: a separator must follow (not होइन भने / होइनन् / होइन यो ...)
NE_ANSWER_NO_ALONE = re.compile(r"^[ \t\n\x0b\f\r\u00a0\u3000]*(?:होइन|हैन|अहँ|अँह|अहं)[ \t\n\x0b\f\r\u00a0\u3000]*[,،।][ \t\n\x0b\f\r\u00a0\u3000]*")


# magi.429 (#28): a question word inside an instruction to check or report (「どこから煙が出たか確認して」 → 火元を確認して,
# 「どこにいるか電話で知らせて」 → 居場所を…知らせて, 「いつかは決まっていますか」 → もう決まっていますか) is no question
# of its own: the Japanese may say it with a noun. Kept in sync with TranslationValidator.neEmbeddedWh.
_NE_SENTENCE_END = re.compile(r"[?？।.!！]")
_NE_EMBED_AFTER = re.compile(r"(जाँच गर्नुहोस्|जानकारी दिनुहोस्|पक्का भइसकेको)")


def _ne_embedded_wh(src, surface):
    i = src.find(surface) if surface else -1
    if i < 0:
        return False
    j = i + len(surface)
    end = _NE_SENTENCE_END.search(src, j)   # magi.431: within the question word's own sentence only
    return bool(_NE_EMBED_AFTER.search(src, j, end.start() if end else len(src)))


def _answer_no_kept(ne, ja):
    """Port of TranslationValidator.answerNoKept: a leading いや、/ いやいや、 is the "no" of a leading होइन,
    only when the rest of the Nepali is not negated."""
    rest = NE_ANSWER_NO_ALONE.sub("", ne, count=1)
    return rest != ne and not ne_has_negation(rest) and bool(JA_ANSWER_IYA.search(ja))


JA_SWALLOW_WHOLE = re.compile("丸[飲呑]み")
NE_UNCHEWED = re.compile("नचपाई(?:कन)?")


def _swallow_whole_kept(ne, ja):
    """Port of TranslationValidator.swallowWholeKept: नचपाई निल्नु (swallow without chewing) = 丸飲み,
    when that adverb is the only negation of the Nepali."""
    if not JA_SWALLOW_WHOLE.search(ja):
        return False
    rest = NE_UNCHEWED.sub("", ne)
    return rest != ne and not ne_has_negation(rest)


NE_WORD = re.compile("[ऀ-ॣ०-ॿ]+")  # excludes danda । ॥
JA_SCRIPT = re.compile("[぀-ヿ一-鿿]")
DEVANAGARI = re.compile("[ऀ-ॿ]")


def ja_has_negation(ja):
    t = unicodedata.normalize("NFKC", ja)
    t = JA_NOT_NEGATION.sub("", t)
    t = JA_CONFIRM_QUESTION.sub(r"\1", t)
    return JA_NEG.search(t) is not None


# loanwords / names that end like a negative past (लाइन line, साइन sign, रामेन ramen, आरिमासेन ありません) and
# किनौँ "let's buy" (the -इनौँ ending); काम नलाग्ने "useless" (waste products) is one word in meaning
_NE_LOAN_ENDING = ("ाइन", "ामेन", "ासेन")


def _ne_loan_ending(w):
    return w.endswith(_NE_LOAN_ENDING) or w in ("किनौँ", "किनौं")


_NE_DOUBLE_NEG = re.compile(r"नभई(?:कन)?\s+नहुने")
_NE_FREELY = re.compile(r"(?:स[ङं]कोच|सङ्कोच)\s*नमानी(?:कन)?|नहिचकिचाई(?:कन)?|(?<!जबरजस्ती )नरोकी(?:कन)?")  # "freely" / "without pause": adverbs


def ne_has_negation(ne):
    t = NE_ALTERNATIVE.sub(r"\1", NE_CONFIRM_QUESTION.sub("", NE_TAG_QUESTION.sub("", unicodedata.normalize("NFC", ne)))).replace("काम नलाग्ने", "")
    t = _NE_DOUBLE_NEG.sub("", t)  # नभई नहुने = "indispensable"
    t = _NE_FREELY.sub("", t)
    for m in NE_WORD.finditer(t):
        w = m.group()
        if w == "दिन":  # "day"
            continue
        if w.startswith("न") and w.endswith("न्जेल"):  # magi.180: नआउन्जेल = "until it comes"
            continue
        if NE_NEG_WORD.search(w):
            return True
        if len(w) >= 3 and NE_NEG_PAST.search(w) and w not in NE_NEG_PAST_NOT and not _ne_loan_ending(w):
            return True
        if NE_NEG_NN.search(w) and w not in NE_NN_NOT_NEGATION:
            return True
        if len(w) >= 4 and w[0] == "न" and w.endswith(("ईकन", "इकन", "ीकन")):  # नलुकाईकन "without hiding"
            return True
        if len(w) >= 3 and NE_NEG_PREFIX.search(w):
            if w != "नसा" and not any(w.startswith(x) for x in NE_NOT_NEGATION):
                return True
    return False


def has_negation(text, lang):
    return ja_has_negation(text) if lang == "ja" else ne_has_negation(text)


def negation_consistent(src, hyp, direction):
    """True if negation polarity of hyp matches the source (validator semantics)."""
    s, t = direction.split("-")
    return has_negation(src, s) == has_negation(hyp, t)


# ---------------------------------------------------------------- terms / leftover script
def term_fold(x):
    """TranslationValidator.termFold (magi.199): NFKC, candrabindu == anusvara, no ZWJ/ZWNJ/nukta, व्ह == ह्व,
    long == short i / u (required-term checks only)."""
    c = unicodedata.normalize("NFKC", x).replace("\u0901", "\u0902")
    c = c.replace("\u200d", "").replace("\u200c", "").replace("\u093c", "")
    c = c.replace("\u0935\u094d\u0939", "\u0939\u094d\u0935")
    return c.replace("\u0940", "\u093f").replace("\u0942", "\u0941").replace("\u0908", "\u0907").replace("\u090a", "\u0909")


def term_hits(hyp, terms):
    """(hits, total) of required target terms found (validateJaToNe uses containsTermLoose)."""
    terms = [t for t in (terms or []) if t]
    h = term_fold(hyp)
    return sum(1 for t in terms if term_fold(t) in h), len(terms)


def leftover_source_script(hyp, direction):
    """True if hyp contains source script (ja-ne: kana/kanji; ne-ja: Devanagari)."""
    return (JA_SCRIPT if direction == "ja-ne" else DEVANAGARI).search(hyp) is not None


# ---------------------------------------------------------------- Stage 1 Language IR + full validator
# Port of jane/ir (JaAnalyzer, NeAnalyzer) and TranslationValidator.validateJaToNe / validateNeToJa.
# CI compares this port with the Java validator (check_validator_parity.py); keep both in step.
_NE_CH = "ऀ-ॣ०-ॿ"
_NE_L = "(?<![" + _NE_CH + "])"
_NE_R = "(?![" + _NE_CH + "])"


def _ne_word(alt):
    return re.compile("(?<![" + _NE_CH + "])(?:" + alt + ")(?![" + _NE_CH + "])")


def canon(s):
    """TranslationValidator.canonTerm / IrText.canon: NFKC, candrabindu == anusvara."""
    return unicodedata.normalize("NFKC", s).replace("ँ", "ं")


JA_QUESTION = re.compile(r"(か[。？]?$|？|\?)")
NE_QUESTION = re.compile(
    r"(\?|？|को हो|(?<![ऀ-ॣ०-ॿ])(?:के|किन|कसरी|कस्तो|कस्ती|कस्ता|कुन|कुनचाहिँ|कुनचाहिं|कहाँ\S*|"
    r"कति(?!पय)\S*|कहिले(?!काहीं|काहीँ|काहिँ|काहिं))(?![ऀ-ॣ०-ॿ]))")

_JA_WH = [("TIME_OCLOCK", re.compile("何時(?![間代])")), ("COUNT_PERSON", re.compile("何人(?!分も(?![らっりどうちとつ]))")), ("PRICE", re.compile("いくら")),
          ("WHO", re.compile("(?:誰|(?<!よ)だれ|どなた)(?![かも])")), ("WHERE", re.compile("どこ(?![かも])(?!の[^。？?]{0,8}でも)")),
          ("WHEN", re.compile("いつ(?![かも])(?![^。？?]{0,10}ても)")), ("WHY", re.compile("(?:なぜ|どうして(?!も|い|る)|なんで(?!す|しょう))")),
          ("HOW", re.compile("(?:どうやって|どのように|どうすれば)")), ("WHICH", re.compile("(?:どれ|どの(?!よう|くらい|ぐらい|位)|どちら|どっち)(?![かも])"))]
_JA_WH_COVER = [("QUANTITY", re.compile("いくら|幾ら|いくつ|幾つ|どれ(くらい|ぐらい|位)|どの(くらい|ぐらい|位)|"
                                        "何[人個歳回時日本枚台度分秒年月週円階番件杯匹冊着名]|"
                                        "なん(にん|こ|さい|かい|じ|にち|ぼん|まい|だい|ど|ぷん|ふん|ねん)|何(?:センチ|ミリ|割|か月|ヶ月|カ月|キロ|グラム|メートル|リットル)|どれだけ|量")),
                ("WHY", re.compile("なぜ|何故|どうして|なんで|何で|理由")), ("WHERE", re.compile("どこ|何処|どちら|どっち")),
                ("WHEN", re.compile("いつ|何時|何日|何曜|タイミング")), ("HOW", re.compile("どう|どのよう|どうやって|如何|何と|なんて|どんな|方[、。はをが]")),
                ("WHO", re.compile("誰|だれ|どなた|どちら様|どの方")), ("WHICH", re.compile("どれ|どの|どちら|どっち|何|どこ|どう"))]
_NE_WH = [("QUANTITY", re.compile(_NE_L + r"कति(?!पय|खेर|\s*बेला)\S*")), ("WHY", re.compile(_NE_L + "किन" + _NE_R)),
          ("WHERE", re.compile(_NE_L + r"कह[ाँां]{2}(?!\s*हुनु[।!?]?$)\S*")),
          ("WHEN", re.compile(_NE_L + "कहिले(?!काहीं|काहीँ|काहिँ|काहिं)" + _NE_R)),
          ("HOW", re.compile(_NE_L + "कसरी" + _NE_R)),
          # who / which: the case forms only (bare को is also the genitive "of"; कुनै = "any")
          ("WHO", re.compile(_NE_L + "(?:कसले|कसलाई|कसको|कसका|कसकी)" + _NE_R)),
          ("WHICH", re.compile(_NE_L + "कुन" + _NE_R + "(?=[^।]*[?？])"))]  # a direct question only (कुन in an embedded clause is often paraphrased)
_NE_WH_COVER = [("TIME_OCLOCK", _ne_word(r"बजे\S*|बज्यो|बेला\S*")), ("COUNT_PERSON", _ne_word(r"कति|कतिजना\S*")),
                ("PRICE", _ne_word(r"कति\S*|मूल्य|दाम|पैसा")), ("WHO", _ne_word("को|कसले|कसको|कसलाई|कोसँग|कोही")),
                ("WHERE", _ne_word(r"कहाँ\S*|कता\S*|कुन ठाउँ\S*")), ("WHEN", _ne_word(r"कहिले\S*|कुन दिन\S*|कति बेला|कति बजे|कतिखेर\S*|कुन बेला\S*")),
                ("WHY", _ne_word(r"किन|कारण\S*|कसरी")), ("HOW", _ne_word(r"कसरी|के गर\S*")), ("WHICH", _ne_word(r"कुन\S*|कुनचाहिँ|कुनचाहिं|कि\s.+\sकि|कति\S*|कस्तो\S*|कता\S*|कहाँ\S*|के|\S+\sकि\s.+[?？]"))]
_JA_MOD = [("OBLIGATION", re.compile("(なければ(なら|なり|いけ)|なくては(なら|なり|いけ)|ないと(いけ|だめ|ダメ)|なきゃ|なくちゃ|べき)")),
           ("REQUEST", re.compile("(ください|下さい|(?:て|(?<!どこ)で)(くれ(?:ませんか|ますか|る(?:[?？]|か(?!ら))|ない(?:[?？]|か(?!ら))|るかな|ないかな|[。！!？?]|$)|ちょうだい|もらえ(?:ませんか|ますか|る(?:[?？]|か(?!ら))|ない(?:[?？]|か(?!ら))|るかな|ないかな)|いただけ(?:ませんか|ますか|る(?:[?？]|か(?!ら))|ない(?:[?？]|か(?!ら))|るかな|ないかな))|(?<!よろしく)お願い(?!し(?:まし|てい|た)|する(?:か|の)|でき(?:ます|る)(?![か?？])))")),
           ("CONJECTURE", re.compile("(でしょう(?!か)|だろう|かもしれ|と思い|と思う|みたい|らしい|はず)")),
           ("PERMISSION", re.compile("[てで]も(いい|良い|よい|大丈夫|かまわ|構わ)"))]
_NE_MOD = [("OBLIGATION", re.compile("(पर्दो|न\\S+[िीइई]\\s+हुँदैन|पर्छ|पर्छन्|पर्ने|पर्यो|पर्‍यो|पर्थ्यो|पर्दछ|पर्नेछ|पर्नुहुन्छ|नुपर|चाहिन्छ|अनिवार्य)")),
           ("REQUEST", re.compile("(नुहोस्|नुस्|नुहोला|होस्|देऊ|देउ|दिनु|कृपया|अनुरोध|सक्नुहुन्छ|नुहुन्छ\\s*(?:कि\\s*)?\\?|सक्छौ|दिन्छौ|दिन्छ्यौ|(?:(?<=[्उ])|(?<=खा|ला|दि|लि|हु|धु|रु|छु))नू(?=(?:[ \\t\\n\\x0b\\f\\r\\u00a0\\u3000]+(?:न|है|ल))?[ \\t\\n\\x0b\\f\\r\\u00a0\\u3000]*[।!]?[ \\t\\n\\x0b\\f\\r\\u00a0\\u3000]*\\Z)|(?:पाउँछु|सक्छु)\\s*कि|मिल्छ\\s*\\?|(?:ौं|ौँ|औं|औँ)(?=\\s*(?:है|न|कि)?\\s*[।?!]?\\s*$)|(?<=[" + _NE_CH + "])ऊ(?![" + _NE_CH + "])|(?<=[" + _NE_CH + "])ओ(?![" + _NE_CH + "]))")),
           ("CONJECTURE", re.compile("(होला|ला(?![" + _NE_CH + "])|सक्छ|सक्छन्|जस्तो|जस्तै|लाग्छ|लाग्यो|ठान्छु|सायद|शायद|पक्का|हुनुपर्छ|होइन र)")),
           ("PERMISSION", re.compile("(हुन्छ|सकिन्छ|सक्नुहुन्छ|सक्छ|ठीक|ठिक|अनुमति|पाइन्छ|पर्दैन|मिल्छ)"))]
# past in form only: set phrases (ありがとうございました, お疲れさまでした, かしこまりました ...) and the explanatory
# -nda (苦手なんだよね, あるんだよ), which a Nepali present renders correctly
JA_PAST_NOT = re.compile("(?:ありがとう(?:ございました)?|お疲れ(?:さま|様)でした|ご苦労(?:さま|様)でした|申し訳(?:あり|ござい)ませんでした|すみませんでした|失礼(?:いた)?しました|かしこまりました|承知(?:いた)?しました|(?:わか|分か)り?ました|(?:わか|分か)った|やった|お邪魔しました|お待たせ(?:いた)?しました|ごちそう(?:さま|様)でした|お世話になりました)(?:よ|ね|よね)?[。！!？?]?$|^(?:ありがとう(?:ございました)?|お疲れ(?:さま|様)でした|ご苦労(?:さま|様)でした|申し訳(?:あり|ござい)ませんでした|すみませんでした|失礼(?:いた)?しました|かしこまりました|承知(?:いた)?しました|(?:わか|分か)り?ました|(?:わか|分か)った|やった|お邪魔しました|お待たせ(?:いた)?しました|ごちそう(?:さま|様)でした|お世話になりました)|(?:な|る|う|く|す|つ|ぬ|む|い)んだ(?:よ|ね|よね|けど)?[。！!？?]?$")
JA_PAST = re.compile("(ました|でした|かった(です)?|[っんいきしちにびみりえけせてねべめれげ]た|[っん]だ)(よ|ね|よね|か)?[。！!？?]?$")
NE_PAST = _ne_word(r"\S*(?:थियो|थिए|थिइन्|थिएँ|थियौं|ेँ|ें|यौं|यौँ|थ्यो|यो|एको|एका|एकी|भयो|भएको|सक्यो|सके|इन्|इनँ|इनौं|(?<!द)िनँ|(?<!द)िनन्|(?<!द)िनौं|(?<!द)िनौँ|ए|एँ|एन|एनन्|ेन|ेनन्|ेको|ेका|ेकी|्यो|"
                   "‍यो)")
# magi.432: the negative past after a consonant (सकिनँ, गरिनँ, गरिनन्) is past too; दिनँ (I do not give) is not
# magi.432 review: not after द, the present negative गर्दिनँ / जान्दिनँ (I do not do / know)
# magi.519: the bare past in े (तौलिया निचोरे), as the last word of a sentence only (mirrors NeAnalyzer.PLAIN_PAST)
NE_PLAIN_PAST = re.compile("(?<![\u0900-\u0963\u0966-\u097F])(?:गर|निचोर|उठ|बस|सुत|हिँड|हिंड|सुन|देख|राख|पुग|निस्क|फर्क|काट|बोल|सोध|खोल|फेर|फाल|पार|मार|पढ|लेख|खेल|हाल|निकाल|उठाल|टेक|समात|ओढ|पस|चढ|ओर्ल|झर|लड|भेट|किन|बेच|तिर|माग|सक|थाल|छोड|जोड|मिल|हाँस|डाक|पोख|खस|खसाल|बिर्स|सम्झ|बढार|पखाल|थुक|मर|हेर|कुर|घुम|दौड|रोक|पर्ख)े(?=[\\s\"'”’」]*(?:[।.!?！？।…]|$))")
NE_PAST_NOT = {"यो", "त्यो", "जो", "उनको", "दिनँ", "दिनौं", "दिनौँ"}
_JA_CUR = [("RUPEE", re.compile("ルピー")), ("YEN", re.compile(r"[0-9０-９〇一二三四五六七八九十百千万億]\s*円|円(?![滑満形熟周])")),
           ("DOLLAR", re.compile("(?<![ァ-ヶー])ドル"))]  # not ハンドル / アイドル
_NE_CUR = [("RUPEE", re.compile("रुपैयाँ|रुपैयां|रुपियाँ|रुपियां|" + _NE_L + r"(रु|रू)\.?\s*[0-9०-९]|NPR|Rs\.?\s*[0-9]")),
           ("YEN", re.compile(_NE_L + "(येन|जापानी येन)(?:को|का|की|मा|ले|लाई|सम्म|भन्दा|बाट|जति)?" + _NE_R)), ("DOLLAR", re.compile(_NE_L + "डलर"))]
_DEMONYM = re.compile("(ネパール|日本|インド|中国|アメリカ)(脳炎|語|人|料理|食|風|式|製|酒|茶|の方)|インドネシア")
_DAY_THEN_HON = re.compile("(?<=[昨明毎翌])日(?=本)")  # 昨日本屋に: yesterday + 本屋, no 日本 (mirrors JaAnalyzer); magi.433: no 先 (留学先日本で)
# a loop: a unit of 3+ kana repeated, or a 2-kana unit repeated 3 times, or doubled when it is not a mimetic word.
# Mimetic words double a 2-kana unit ending in ラ/カ/タ/サ-row, ワ, ン or パ-row (バタバタ, ソワソワ, サラサラ, ゼロゼロ);
# ラムラム (a name doubled by the recognizer) is not one
_KATAKANA_REPEAT = re.compile(r"([ァ-ヺー]{3,})\1|([ァ-ヺー]{2})\2\2|([ァ-ヺ](?![ラリルレロカキクケコタチツテトサシスセソワンパピプペポッ])[ァ-ヺー])\3")
_KATAKANA_LOOP = re.compile(r"([ァ-ヺー]{3,})\1|([ァ-ヺー]{2})\2\2")
# a Nepali echo word (ढुकढुक, हुँदैन हुँदैन, थपथपाउँदा): the Japanese echo word (ドキドキ, ダメダメ) translates it
_NE_ECHO = re.compile(r"([\u0900-\u0963\u0966-\u097F]{2,})[\s-]?\1")
PLACES = [("ネパール", "नेपाल"), ("カトマンズ", "काठमाडौं", "काठमाडौँ"), ("ポカラ", "पोखरा"), ("日本", "जापान"),
          ("東京", "टोकियो", "तोक्यो"), ("大阪", "ओसाका"), ("インド", "भारत", "इन्डिया"), ("中国", "चीन"),
          ("アメリカ", "अमेरिका"), ("ネバダ", "नेभाडा"), ("シアトル", "सियाटल"), ("カタルーニャ", "क्याटालोनिया"),
          ("ルンビニ", "लुम्बिनी"), ("チトワン", "चितवन"), ("エベレスト", "सगरमाथा", "एभरेस्ट")]


def _last_sentence(ja):
    t = ja.strip()
    for p in reversed(re.split("(?<=[。！!？?])", t)):
        if p.strip():
            return p.strip()
    return t


def analyze_ja(text):
    """Port of JaAnalyzer.analyze (Stage 1 IR) as a dict."""
    raw = text or ""
    ja = unicodedata.normalize("NFKC", raw)
    place_text = _DAY_THEN_HON.sub("日、", ja)
    as_place = _DEMONYM.sub("", place_text)
    return {
        "negated": ja_has_negation(raw), "question": JA_QUESTION.search(ja.strip()) is not None,
        "wh": [(k, m.group()) for k, p in _JA_WH for m in [p.search(ja)] if m],
        "wh_cover": {k for k, p in _JA_WH_COVER if p.search(ja)},
        "mod": {k for k, p in _JA_MOD if p.search(ja)}, "mod_cover": set(),
        "tense": "PAST" if JA_PAST.search(_last_sentence(ja)) and not JA_PAST_NOT.search(_last_sentence(ja)) else "NON_PAST",
        "numbers": numbers(raw), "numbers_norm": numbers(kanji_to_digits(raw)),
        "cur": {k for k, p in _JA_CUR if p.search(ja)},
        "places": {p[0] for p in PLACES if p[0] in place_text}, "places_as_place": {p[0] for p in PLACES if p[0] in as_place},
        "repeat": _KATAKANA_REPEAT.search(raw) is not None,
    }


def analyze_ne(text):
    """Port of NeAnalyzer.analyze (Stage 1 IR) as a dict."""
    raw = text or ""
    ne = unicodedata.normalize("NFC", raw)
    c = canon(raw)
    places = {p[0] for p in PLACES if any(re.search(_NE_L + re.escape(canon(st)) + "(?!ी)", c) for st in p[1:])}
    nums = numbers(raw)
    return {
        "negated": ne_has_negation(raw), "question": NE_QUESTION.search(raw) is not None,
        "wh": [(k, m.group()) for k, p in _NE_WH for m in [p.search(ne)] if m],
        "wh_cover": {k for k, p in _NE_WH_COVER if p.search(ne)},
        "mod": set(), "mod_cover": {k for k, p in _NE_MOD if p.search(ne)},
        "tense": "PAST" if any(m.group() not in NE_PAST_NOT for m in NE_PAST.finditer(ne)) or NE_PLAIN_PAST.search(ne) else "UNKNOWN",
        "numbers": nums, "numbers_norm": nums,
        "cur": {k for k, p in _NE_CUR if p.search(ne)}, "places": places, "places_as_place": set(), "repeat": False,
    }


# --- counter (助数詞) swapped (Traps.counterMismatch): the same number with another unit, 3人 -> ३ पटक
_COUNTERS = [("PERSON", r"人|名", r"जना"), ("TIMES", r"回|度", r"पटक|चोटि|पल्ट"), ("DAY", r"日|日間", r"दिन|गते"),
             ("HOUR", r"時間", r"घण्टा"), ("MINUTE", r"分", r"मिनेट"), ("YEN", r"円", r"येन"), ("KG", r"キロ|kg", r"किलो|केजी"),
             ("TIME_OCLOCK", r"時", r"बजे|बज्यो"), ("AGE", r"歳|才", r"वर्ष|बर्ष|उमेर"),
             ("MONTH", r"月|ヶ月|か月", r"महिना|महिने|मार्च|अप्रिल|जनवरी")]
_JA_COUNTER = re.compile(r"([0-9０-９]+)\s*(人|名|回|度|日間|日|時間|時|分|円|キロ|kg|歳|才|ヶ月|か月|月)")
_NE_COUNTER = re.compile(r"([0-9]+)\s*(\S+)")


def _units(t, ja):
    out = {}
    for m in (_JA_COUNTER if ja else _NE_COUNTER).finditer(t):
        n = m.group(1).translate(str.maketrans("０１２３４５６７８９", "0123456789")).lstrip("0") or "0"
        for k, jr, nr in _COUNTERS:
            if (re.fullmatch(jr, m.group(2)) if ja else re.match("(?:" + nr + ")", m.group(2))):
                out.setdefault(n, set()).add(k)
    return out


def _counter_mismatch(ja_digits, ne):
    t = "".join(chr(48 + ord(c) - 0x966) if 0x966 <= ord(c) <= 0x96F else c for c in ne)
    a, b = _units(ja_digits, True), _units(t, False)
    for n, ks in a.items():
        if n in b and not (ks & b[n]):
            return n
    return None


# --- Nepali output stuck in a loop (Traps.neLoop): a 1-4 word group three times in a row, at least 4 letters
_NE_SPLIT = re.compile(r'[\s\u0964\u0965,.!?;:"\u201c\u201d()\u2026\-]+')


def _ne_loop(ne):
    w = [x for x in _NE_SPLIT.split(ne or "") if x]
    for n in range(1, 5):
        for i in range(len(w) - 3 * n + 1):
            g = w[i:i + n]
            if len("".join(g)) < 4:
                continue
            if w[i + n:i + 2 * n] == g and w[i + 2 * n:i + 3 * n] == g:
                return " ".join(g)
    return None


_NE_SIX_MONTHS = re.compile(r"(?<![0-9०-९.])[6६][ \t\n\x0b\f\r\u00a0\u3000]*महिना")   # साढे ६ महिना = 6.5 months (magi.412)
# Python's re has no variable-width lookbehind: साढे/साढ़े + up to 3 blanks or hyphens is checked by hand (magi.419)
_NE_HALF_PREFIX = re.compile(r"(?:साढे|साढ़े|सा\u095Dे)[ \t\n\x0b\f\r\u00a0\u3000-]{0,3}$")


def _six_months(ne):
    for m in _NE_SIX_MONTHS.finditer(ne):
        if not _NE_HALF_PREFIX.search(ne, 0, m.start()):
            return True
    return False


def _with_half_year(ne, ja, ja_numbers):
    """Port of TranslationValidator.withHalfYear: ६ महिना = 半年, which has no numeral."""
    out = list(ja_numbers)
    if "半年" in ja and _six_months(ne):
        out.append("6")
    # magi.429 (#28): 直角 = ९० डिग्री, 先々週 = दुई हप्ता अगाडि (Japanese words with no numeral)
    if "直角" in ja and _NE_90_DEG.search(ne):
        out.append("90")
    if "先々週" in ja and _NE_TWO_WEEKS_AGO.search(ne):
        out.append("2")
    return out


_NE_90_DEG = re.compile(r"(?<![0-9०-९.])(90|९०)\s*डिग्री")
_NE_TWO_WEEKS_AGO = re.compile(r"(दुई|२|2)\s*हप्ता\s*(अगाडि|अघि|पहिले)")


def _check_numbers(a, b, issues):
    rest = list(b)
    lost = []
    for n in a:
        if n in rest:
            rest.remove(n)
        else:
            lost.append(n)
    # a lost "1" with no other number in its place is soft (एक्लै / 一人で, एकजना, दैनिक ...); 1 -> 2 stays hard
    only_ones = bool(lost) and not rest and all(n == "1" for n in lost)
    for n in lost:
        issues.append(("NUMBER_LOST", not only_ones, n))
    for n in rest:
        issues.append(("NUMBER_ADDED", False, n))
    # the same numbers in another order (3月5日 -> 5月3日, 10人と20人 -> 20人と10人): soft, a word order change can be right
    if len(a) >= 2 and sorted(a) == sorted(b) and list(a) != list(b):
        issues.append(("NUMBER_ORDER_CHANGED", False, None))


# --- speaker/listener reversal (ir/Person.java)
_P_JA_SELF = re.compile(r"(します|いたします|致します|てきます|でてきます|ていきます|ておきます|てあげます|てみます|てまいります|まいります|伺います|[いきしちにびみりぎ]ます)(ね|よ|ね。|よ。)?[。！!]?$")
_P_JA_BLOCK = re.compile(r"(ください|下さい|お願い|ませんか|ましょう|でしょう|か[。？?]?$|？|\?|[^私僕]が[^、]*ます[。！]?$|さんは|様は|方は|者は|ご家族は|看護師[がは]|先生[がは]|医師[がは]|失礼します)")
_P_JA_STRONG = re.compile(r"(私|僕|わたし|わたくし|自分)[がはも]|ますね[。！]?$|(てきます|でてきます|てまいります|てきますね)[。！]?$")
_P_NE_IMP = re.compile(r"(नुहोस्|नुहोला|नुस्)[!।\s]*$")
_P_NE_DID = re.compile(r"नु(?:भयो|भएछ|भएन|भएको\s+(?:छ|छैन|थियो|थिएन))\s*[।.!]?\s*$")
_P_JA_REQUEST_END = re.compile(r"[てで](?:ください|下さい)(?:ね|よ)?[。！!\s]*$")
_P_NE_FIRST = re.compile(r"(छु|छौं|छौँ|एँ|यौं|औं|औँ|उँला|ौंला|ुँला|थें|थिएँ)(?![\u0900-\u097F])")


def _last(s, pat):
    parts = [x.strip() for x in re.split(pat, s.strip()) if x.strip()]
    return parts[-1] if parts else s.strip()


# --- everyday traps (ir/Traps.java)
_T_MORE = re.compile(r"もう少し|もうちょっと|あと少し|もう一度|もういちど")
_T_DONE_JA = re.compile(r"終わ|済|完了|しまい|ました")
_T_DONE_NE = re.compile(r"सकियो|सकिएको|सकिसक्यो|सकिसकेको")
_T_LEND = re.compile(r"貸して(ください|下さい|もらえ|くれ|いただけ)")
_T_BORROW = re.compile(r"借り(て|ます|たい|る|ても)")
_T_TAKE = re.compile(r"सापटी\s*लिनुहोस्")
_T_GIVE = re.compile(r"सापटी\s*दि(न्छु|न्छौं|एँ|एको छु)")
_T_MED = re.compile(r"薬[^。]*飲")
_T_MED_NE = re.compile(r"औषधि[^।]{0,15}पि(उ|औं|ए|इ|यो)")


_O_ALONE = re.compile(r"一人で|ひとりで|自分で")
_O_SELFWILL_JA = re.compile(r"勝手|好き")
_O_SELFWILL_NE = re.compile(r"आफूखुसी|मनपरी")
_O_USED = re.compile(r"慣れ")
_O_CARELESS_JA = re.compile(r"油断|不注意|雑")
_O_CARELESS_NE = re.compile(r"लापरवाही|हेलचेक्र्याइँ")
_O_ADVISED = re.compile(r"注意され|注意した|注意を受け|指導され")
_O_ANGER_JA = re.compile(r"怒|叱")
_O_ANGER_NE = re.compile(r"रिसा|रिस उठ|गाली")
_O_WATCH = re.compile(r"見守")
_O_WATCH_NE = re.compile(r"निगरानी|रेखदेख|छेउ|नजिक|साथ|सहयोग|ध्यान|सुरक्षा")


def ja_states_own_action(ja):
    if ja is None:
        return False
    last = _last(ja, r"(?<=[。！!？?])")
    return bool(_P_JA_SELF.search(last)) and not _P_JA_BLOCK.search(last) and bool(_P_JA_STRONG.search(last))


def ne_only_listener_imperative(ne):
    if ne is None:
        return False
    last = _last(ne, r"(?<=[।!?])\s*")
    return bool(_P_NE_IMP.search(last)) and not _P_NE_FIRST.search(last)


# ---------------------------------------------------------------- magi.508: port of SameMeaning
_SAME_JA_NEG = [
    (re.compile(r"開いて(?:い)?(?:ない|ません)"), re.compile(r"बन्द")),
    (re.compile(r"悪く(?:は)?(?:ない|ありません)"), re.compile(r"राम्र|ठिक|ठीक")),
    (re.compile(r"元気(?:が|は)?(?:ない|なさ|ありません)"), re.compile(r"कमजोर|थकित|थाके|उदास")),
    (re.compile(r"麻痺(?:の|が)?ない(?=側|方|ほう|手|足|腕)"), re.compile(r"राम्ररी चल्ने|स्वस्थ")),
    (re.compile(r"(?:構|かま)(?:い|わ)(?:ません|ない(?!で))"), re.compile(r"(?<!न)हुन्छ|ठिक|ठीक|मिल्छ")),
    (re.compile(r"遠慮(?:し|なさら|せ)?(?:ないで|ず)"), re.compile(r"नहिचकिचाई|(?:स[ङं]कोच|सङ्कोच)\s*नमानी|नि[ःस]स[ंङ]्?कोच")),
    (re.compile(r"滅相も(?:ない|ありません|ございません)|めっそうもない|そんなわけ(?:が|は)?(?:ない|ありません)"), re.compile(r"त्यस्तो[^।]{0,6}कहाँ")),
    (re.compile(r"感謝してもしきれ(?:ない|ません)|かたじけない"), re.compile(r"धन्यवाद|आभार|अनुगृहीत")),
    (re.compile(r"すまな(?:い|かった)(?!か)"), re.compile(r"माफ|गल्ती|क्षमा")),
    (re.compile(r"面目(?:が)?(?:ない|ありません|ございません)"), re.compile(r"लाज")),
    (re.compile(r"(?:しょう|しよう)が(?:ない|ありません)|やむを得(?:ない|ません)"), re.compile(r"के गर्नु|बाध्य")),
    (re.compile(r"(?:な(?:い|かった)|ません)か(?=も?[、]?[^。！？?]{0,16}?(?:聞い|聞き|きいて|声を|確かめ|尋ね|見て|見ま))"), re.compile(r"(?<=[ \u00a0])कि(?![\u0900-\u0963])")),
    (re.compile(r"問題(?:は|が)?ない(?:です|でしょう)か(?=。?$)"), re.compile(r"छैन")),
    (re.compile(r"くない(?:です|でしょう)か(?=。?$)"), re.compile(r"[?？][ \u00a0]*$")),
]
_SAME_NE_NEG = [
    (re.compile(r"नसुत्ने"), re.compile(r"眠るまで|寝るまで|ねるまで")),
    (re.compile(r"मन\s*नपर्ने"), re.compile(r"好み|好き嫌い")),
    (re.compile(r"नभ्याउन"), re.compile(r"乗り遅れ|間に合")),
    (re.compile(r"नहुनुपर्ने"), re.compile(r"まさか")),
    (re.compile(r"नगरौ[ँं]"), re.compile(r"やめ")),
    (re.compile(r"मिलेन"), re.compile(r"変[だでな]")),
    (re.compile(r"छैन[ \u00a0]*(?:नि|र|होला)?[ \u00a0]*[?？]"), re.compile(r"ない(?:です|でしょう)か|ません(?:でした)?か")),
    (re.compile(r"नसक्ने|नसक्नु"), re.compile(r"なくな[るっりら]")),
    # magi.512: 変わりなく / 熱もなく / 異常なし: なく and なし are read as a negation only beside the same thing in Nepali
    (re.compile(r"(?:परिवर्तन|फरक|समस्या|असामान्य|गडबडी?)(?:[ \u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
     re.compile(r"(?:変化|変わり|違い|問題|異常|異状|支障)(?:[はがも]?(?:なく(?![なてし])|なし(?!で))|は?ありません|は?ない)")),
    (re.compile(r"(?:ज्वरो|जरो)(?:[ \u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
     re.compile(r"(?:熱|発熱)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")),
    (re.compile(r"(?:दुखाइ|पीडा)(?:[ \u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)|दुखेको[ \u00a0]*(?:छैन|थिएन)|दुखेन|नदुखी|नदुखे"),
     re.compile(r"(?:痛み|疼痛|苦痛)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")),
    (re.compile(r"(?:खाने[ \u00a0]*मन|भोक|खानाको[ \u00a0]*रुचि)(?:[ \u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
     re.compile(r"食欲(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")),
    (re.compile(r"(?:दिसा)(?:[ \u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
     re.compile(r"(?:便|お通じ|排便)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")),
    (re.compile(r"(?:पिसाब)(?:[ \u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
     re.compile(r"(?:尿|おしっこ|排尿)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")),
    (re.compile(r"(?:वान्ता|बान्ता|वाकवाकी|वाक्वाकी)(?:[ \u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
     re.compile(r"(?:吐き気|嘔吐|嘔気)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")),
    (re.compile(r"(?:खोकी)(?:[ \u00a0]*(?:पनि|केही|कुनै|आएको|भएको|हुनुभएको|लागेको|देखिएको))*[ \u00a0]*(?:छैन|थिएन|भएन|आएन|लागेन|देखिएन)"),
     re.compile(r"(?:咳|せき)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")),
    (re.compile(r"(?:लड्नु|ढल्नु|लडे|लडेको|ढलेको)(?:भएको|भएको[ \u00a0]*पनि)?[ \u00a0]*(?:छैन|थिएन|भएन)|नलडी|नलडिकन"),
     re.compile(r"(?:転倒|転落)(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")),
    (re.compile(r"सर्केको[ \u00a0]*(?:छैन|थिएन)|सर्केन|नसर्की"),
     re.compile(r"むせ(?:込み|こみ)?(?:[はがも]?(?:なく(?![なてし])|なし(?!で)))")),
    (re.compile(r"सकेन"), re.compile(r"ご無沙汰|ごぶさた")),
    # सहारा नलिई उठ्नुभयो = 支えなしで
    (re.compile(r"(?<![\u0900-\u0963])न[\u0900-\u0963]+(?:(?:ी|ई)(?:कन)?|(?:ि|इ)कन)(?![\u0900-\u0963])"), re.compile(r"なし(?:で(?![すし])|に)")),
]
_SAME_PAST = [
    (re.compile(r"(?:迷惑|心配|不安|手数|面倒)[^。]{0,4}おかけ(?:いた)?しました|お騒がせ(?:いた)?しました"), re.compile(r"माफ|क्षमा")),
    (re.compile(r"畏まりました"), re.compile(r"हस|हुन्छ")),
    (re.compile(r"した"), re.compile(r"सक्यौ(?![\u0900-\u0963])")),
    (re.compile(r"[しいっ]た|かった"), re.compile(r"रहेछ(?:न्|ौ)?(?![\u0900-\u0963])")),
]
_SAME_REQUEST = [
    (re.compile(r"(?:払い|カード|現金|持ち帰り)で、?お願いします"), re.compile(r"तिर्छु|लैजान|लिएर जान्छु")),
    (re.compile(r"あとは?お願いします"), re.compile(r"छोडे[ँं]|जिम्मा")),
    (re.compile(r"聞いてください"), re.compile(r"सोध्नुभए\s*पनि\s*हुन्छ|सोध्दा\s*(?:पनि\s*)?हुन्छ")),
    # magi.524: 入浴しないでください -> नुहाउनु हुँदैन, "you must not"; not नखोल्नु हुँदैन ("must open")
    (re.compile(r"ないで(?:ください|下さい|くださいね|ね|よ)"), re.compile(r"(?<![\u0900-\u0963])(?<!नबन्द )(?!न(?!ुहा|ाच|ाप|ाघ|िका|िको|िचो|िल|िस्क|िदा|िभा|िहु))[\u0900-\u0963]+नु\s+(?:हुँदैन|हुदैन|हुन्न)")),
]


def _same_rest(rows, text, other):
    """text without the negative phrases that the other language says in another way"""
    for said, way in rows:
        if way.search(other):
            text = said.sub("", text)
    return text


def _same_kept(rows, ja, ne):
    j, n = unicodedata.normalize("NFKC", ja), unicodedata.normalize("NFC", ne)
    return any(a.search(j) and b.search(n) for a, b in rows)


def validate(src, hyp, direction, required_targets=None):
    """Port of TranslationValidator.validateJaToNe / validateNeToJa: [(kind, hard, detail)] in Java order."""
    if hyp is None or not hyp.strip():
        return [("EMPTY", True, None)]
    issues = []
    if direction == "ja-ne":
        s, t = analyze_ja(src), analyze_ne(hyp)
        _check_numbers(s["numbers_norm"], t["numbers_norm"], issues)
        if s["negated"] and not t["negated"]:
            rest = _same_rest(_SAME_JA_NEG, unicodedata.normalize("NFKC", src), unicodedata.normalize("NFC", hyp))
            # magi.180: a "cannot" form and गाह्रो (difficult) say the same (mirrors TranslationValidator)
            if ja_has_negation(rest) and not (JA_POTENTIAL_NEG.search(src) and NE_DIFFICULT.search(hyp)):
                issues.append(("NEGATION_LOST", True, None))
        elif t["negated"] and not s["negated"]:
            issues.append(("NEGATION_ADDED", False, None))
        for term in required_targets or []:
            if term_fold(term) not in term_fold(hyp):
                issues.append(("TERM_MISSING", True, term))
        if JA_SCRIPT.search(hyp):
            issues.append(("UNTRANSLATED_SOURCE_SCRIPT", True, None))
        if s["question"] and not t["question"]:
            issues.append(("QUESTION_LOST", False, None))
        if s["question"]:
            issues += [("WH_LOST", True, surface) for k, surface in s["wh"] if k not in t["wh_cover"]]
        for k, hard in (("OBLIGATION", True), ("REQUEST", True), ("CONJECTURE", False), ("PERMISSION", False)):
            if k in s["mod"] and k not in t["mod_cover"] and not (k == "REQUEST" and _same_kept(_SAME_REQUEST, src, hyp)):
                issues.append((k + "_LOST", hard, None))
        if s["tense"] == "PAST" and t["tense"] != "PAST" and not _same_kept(_SAME_PAST, src, hyp):
            issues.append(("PAST_LOST", True, None))
        if ja_states_own_action(src) and ne_only_listener_imperative(hyp):
            issues.append(("PERSON_REVERSED", True, None))
        if _T_MORE.search(src) and not _T_DONE_JA.search(src) and _T_DONE_NE.search(hyp):
            issues.append(("ADVERB_REVERSED", True, None))
        if (_T_LEND.search(src) and _T_TAKE.search(hyp)) or (not _T_LEND.search(src) and _T_BORROW.search(src) and _T_GIVE.search(hyp)):
            issues.append(("DIRECTION_REVERSED", True, None))
        if _T_MED.search(src) and _T_MED_NE.search(hyp):
            issues.append(("MEDICINE_VERB", False, None))
        if ((_O_ALONE.search(src) and not _O_SELFWILL_JA.search(src) and _O_SELFWILL_NE.search(hyp))
                or (_O_USED.search(src) and not _O_CARELESS_JA.search(src) and _O_CARELESS_NE.search(hyp))
                or (_O_ADVISED.search(src) and not _O_ANGER_JA.search(src) and _O_ANGER_NE.search(hyp))):
            issues.append(("GUIDANCE_REVERSED", True, None))
        if _O_WATCH.search(src) and not _O_WATCH_NE.search(hyp):
            issues.append(("WATCH_OVER_LOST", False, None))
        if ((re.search(r"かゆ|痒", src) and not re.search(r"痛", src) and re.search(r"दुख", hyp) and not re.search(r"चिला", hyp))
                or (re.search(r"飲ませ|食べさせ", src) and re.search(r"खानुहोस्|पिउनुहोस्", hyp) and not re.search(r"खुवा|पिला|लगाउ", hyp))
                or (re.search(r"目薬|点眼", src) and (not re.search(r"आँखा|आंखा", hyp) or re.search(r"खानुहोस्|पिउनुहोस्|निल्नुहोस्|लिनुहोस्", hyp)))
                or (re.search(r"休憩", src) and not re.search(r"休み|休暇|有給", src) and re.search(r"बिदा", hyp))):
            issues.append(("CARE_WORD_SWAPPED", True, None))
        a = antonym_swapped(src, hyp, "ja")
        if a:
            issues.append(("ANTONYM_SWAPPED", True, a))
        for sense, j, wrong, right in WORD_SENSES:
            if j.search(src) and wrong.search(hyp) and not right.search(hyp):
                issues.append(("WORD_SENSE", False, sense))
                break
        if ((re.search(r"熱中症", src) and re.search(r"ज्वरो", hyp) and not re.search(r"हिट|गर्मी|लु ", hyp))
                or (re.search(r"(スイッチ|電源|暖房|ヒーター)[^。]*(切|消)", src) and re.search(r"चलाउनुहोस्|अन गर्नुहोस्", hyp) and not re.search(r"बन्द|अफ", hyp))
                or (re.search(r"冷える|冷えない|冷え込", src) and re.search(r"चिसो बनाउनुहोस्|चिसो पार्नुहोस्", hyp))):
            issues.append(("SEASONAL_REVERSED", True, None))
        cm = _counter_mismatch(kanji_to_digits(src), hyp)
        if cm is not None:
            issues.append(("COUNTER_MISMATCH", False, cm))
        loop = _ne_loop(hyp)
        if loop is not None:
            issues.append(("REPETITION", True, loop))
        # currency (TranslationValidator.checkCurrencyJaToNe)
        if "YEN" in s["cur"] and "YEN" not in t["cur"]:
            issues.append(("CURRENCY_MISMATCH", True, "येन"))
        if "RUPEE" in s["cur"] and "RUPEE" not in t["cur"]:
            issues.append(("CURRENCY_MISMATCH", True, "रुपैयाँ"))
        if "RUPEE" not in s["cur"] and "RUPEE" in t["cur"]:
            issues.append(("CURRENCY_MISMATCH", True, "रुपैयाँ"))
        if "DOLLAR" not in s["cur"] and "DOLLAR" in t["cur"]:
            issues.append(("CURRENCY_MISMATCH", True, "डलर"))
        if "DOLLAR" in s["cur"] and "DOLLAR" not in t["cur"]:
            issues.append(("CURRENCY_MISMATCH", True, "डलर"))
        if "YEN" not in s["cur"] and "YEN" in t["cur"]:
            issues.append(("CURRENCY_MISMATCH", True, "येन"))
        if re.search(r"युआन|युवान|चिनियाँ\s*युआन", hyp):
            issues.append(("CURRENCY_MISMATCH", True, "युआन"))
        return issues
    s, t = analyze_ne(src), analyze_ja(hyp)
    _check_numbers(s["numbers"], _with_half_year(src, hyp, t["numbers_norm"]), issues)
    if s["negated"] and not t["negated"] and ne_has_negation(_same_rest(_SAME_NE_NEG, unicodedata.normalize("NFC", src), unicodedata.normalize("NFKC", hyp))) and not JA_NEG_MEANING.search(_ja_for_neg_cover(src, hyp)) and not _answer_no_kept(src, hyp) and not _swallow_whole_kept(src, hyp):
        issues.append(("NEGATION_LOST", True, None))
    if t["negated"] and not s["negated"]:
        issues.append(("NEGATION_ADDED", False, None))
    if DEVANAGARI.search(hyp):
        issues.append(("UNTRANSLATED_SOURCE_SCRIPT", True, None))
    if t["repeat"] and (_KATAKANA_LOOP.search(hyp) or not _NE_ECHO.search(src)):
        issues.append(("REPETITION", True, None))
    issues += [("QUESTION_WORD_LOST", True, surface) for k, surface in s["wh"] if k not in t["wh_cover"] and not _ne_embedded_wh(src, surface)]
    if "RUPEE" in s["cur"] and "RUPEE" not in t["cur"]:
        issues.append(("CURRENCY_MISMATCH", True, "ルピー"))
    if "YEN" not in s["cur"] and "YEN" in t["cur"]:
        issues.append(("CURRENCY_MISMATCH", True, "円"))
    if "DOLLAR" not in s["cur"] and "DOLLAR" in t["cur"]:
        issues.append(("CURRENCY_MISMATCH", True, "ドル"))
    if "YEN" in s["cur"] and "YEN" not in t["cur"]:
        issues.append(("CURRENCY_MISMATCH", True, "円"))
    if "DOLLAR" in s["cur"] and "DOLLAR" not in t["cur"]:
        issues.append(("CURRENCY_MISMATCH", True, "ドル"))
    for p in PLACES:
        if p[0] in s["places"] and p[0] not in t["places"]:
            issues.append(("PLACE_MISSING", True, p[0]))
        if p[0] not in s["places"] and p[0] in t["places_as_place"]:
            issues.append(("PLACE_ADDED", True, p[0]))
        m = re.search("[北南東西]" + p[0], hyp)  # 北ネパール for plain नेपाल: an invented direction
        if m and p[0] in s["places"] and not re.search("उत्तर|दक्षिण|पूर्व|पश्चिम", src):
            issues.append(("PLACE_ADDED", True, m.group()))
    pieces = pieces_lost(src, hyp)
    if pieces is not None:
        issues.append(("COUNTER_MISMATCH", True, pieces))
    if (re.search(r"(ज्यू|जी|ज्यु|आमाजु|बुबाजु|उहाँ)(ले)?\s", src) and re.search(r"नुभयो|नुहुन्छ|नुभएको", src)
            and not re.search(r"(^|[\s,।])(म|मैले|मलाई|मेरो|हामी|हामीले)(?=[\s,।])", src) and re.search(r"私|僕|わたし", hyp)):
        issues.append(("PERSON_REVERSED", True, None))
    if _P_JA_REQUEST_END.search(_last(hyp, r"(?<=[。！!？?])")) and _P_NE_DID.search(_last(src, r"(?<=[।!?])\s*")):
        issues.append(("PAST_LOST", True, None))   # what somebody did, told as a request
    a = antonym_swapped(src, hyp, "ne")
    if a:
        issues.append(("ANTONYM_SWAPPED", True, a))
    if re.search(r"सक्छु कि सक्दिनँ|सक्छु कि सक्दिन", src) and not re.search(r"かどうか|か不安|か心配|か分から|自信|務まるか|できるか", hyp):
        issues.append(("ALTERNATIVE_LOST", True, None))
    return issues


def hard_count(issues):
    return sum(1 for _, h, _ in issues if h)


def format_issues(issues):
    """Same text as Java List<Issue>.toString()."""
    return "[" + ", ".join(("HARD " if h else "soft ") + k + ("" if d is None else "(" + d + ")") for k, h, d in issues) + "]"


def name_extra_vowel(candidate, extra_vowel_forms):
    """Port of JaNeTranslator's NAME_EXTRA_VOWEL rule: one hard issue per name spelled with the extra
    katakana u (रामु) while a bare rendering (राम) exists."""
    return [("NAME_EXTRA_VOWEL", True, d) for d in extra_vowel_forms if canon(d) in canon(candidate)]
