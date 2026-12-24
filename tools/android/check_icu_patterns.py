"""Checks that Android can read every regular expression of the app. Exit code 1 when one is refused.

Android uses ICU, not the JDK's engine. ICU refuses patterns that Java takes, e.g. a look-behind with an open-ended repeat,
(?<=a+)b, or a repeat right behind a look-around, (?=a)?. In a static table one such line takes the whole class down on the
phone, while every test on the JDK passes (magi.437 to 440, magi.444 to 454).

Input: the file written by nie.translator.rtranslator.jane.PatternDump (the patterns of the static tables) and the directory of
the Java and Kotlin sources (patterns written out where they are used). Needs only the ICU library that Ubuntu installs
(libicu74 on ubuntu-24.04). Usage: check_icu_patterns.py patterns.tsv app/src/main/java
"""
import base64
import ctypes
import glob
import pathlib
import re
import sys

# what java.util.regex.Pattern of Android accepts, and which of it reaches ICU (the bits are the same there)
SUPPORTED, TO_ICU = 0x7F, 0x3F
FLAGS = {"UNIX_LINES": 1, "CASE_INSENSITIVE": 2, "COMMENTS": 4, "MULTILINE": 8, "LITERAL": 16, "DOTALL": 32, "UNICODE_CASE": 64}
# pattern -> can Android read it; the check is worth nothing when the library answers these wrongly
KNOWN = {r"(?<=a+)b": False, r"a(?=b)?": False, r"a(?!b)*": False, r"(?U)a": False,
         r"(?<=a{1,3})b": True, r"a(?:(?=b))?": True, r"[\p{L}&&[^a]]\R?": True, r"(?<=^|\s)\p{IsDevanagari}": True}

STRING = r'"(?:[^"\\\n]|\\.)*"'
GAP = r'(?:\s|//[^\n]*\n)*'
TEXT = GAP + r'(' + STRING + r'(?:' + GAP + r'\+' + GAP + STRING + r')*)' + GAP   # "a" + "b" too, with comments between the lines
# a pattern written out in a call; Matcher.replaceAll(x) has one argument, and that one is no pattern
CALL = re.compile(r'(?:Pattern\s*\.\s*(?:compile|matches)|Patterns\s*\.\s*of|\.(?:matches|split)|\bRegex)\(' + TEXT + r'(?:,\s*((?:Pattern\.\w+[\s|]*)+))?[,)]'
                  r'|\.replace(?:All|First)\(' + TEXT + r',')
TO_REGEX = re.compile(r'(' + STRING + r')\.toRegex\(')
ESCAPES = {"n": "\n", "t": "\t", "r": "\r", "f": "\f", "b": "\b", "0": "\0"}


class Icu:
    def __init__(self):
        found = sorted(glob.glob("/usr/lib/*/libicui18n.so.*") + glob.glob("/usr/lib/libicui18n.so.*"))
        if not found:
            sys.exit("no ICU library (apt-get install libicu74)")
        self.version = re.search(r"\.so\.(\d+)", found[-1]).group(1)
        lib = ctypes.CDLL(found[-1])
        self._open = getattr(lib, "uregex_open_" + self.version)
        self._open.restype = ctypes.c_void_p
        self._open.argtypes = [ctypes.c_char_p, ctypes.c_int32, ctypes.c_uint32, ctypes.c_void_p, ctypes.POINTER(ctypes.c_int)]
        self._close = getattr(lib, "uregex_close_" + self.version)
        self._close.argtypes = [ctypes.c_void_p]

    def reads(self, regex, flags=0):
        if flags & ~SUPPORTED:
            return False
        text, status = regex.encode("utf-16-le"), ctypes.c_int(0)
        compiled = self._open(text, len(text) // 2, flags & TO_ICU, None, ctypes.byref(status))
        if compiled:
            self._close(compiled)
        return status.value <= 0


def unescape(literals):
    """the text of "..." + "..." as the compiler sees it"""
    text = "".join(s[1:-1] for s in re.findall(r"//[^\n]*\n|(" + STRING + ")", literals))
    return re.sub(r"\\(u+[0-9a-fA-F]{4}|.)", lambda m: chr(int(m.group(1).lstrip("u"), 16)) if m.group(1)[0] == "u" and len(m.group(1)) > 1
                  else ESCAPES.get(m.group(1), m.group(1)), text)


def from_tables(path):
    with open(path, encoding="utf-8") as f:
        for line in f:
            flags, regex, at = line.rstrip("\n").split("\t")
            yield at, base64.b64decode(regex).decode("utf-8"), int(flags)


def from_sources(root):
    for f in sorted(p for p in pathlib.Path(root).rglob("*") if p.suffix in (".java", ".kt")):
        code = f.read_text(encoding="utf-8")
        for m in CALL.finditer(code):
            text = m.group(1) or m.group(3)
            if f.suffix == ".kt" and "$" in text:
                continue   # a value put into the text: not readable from here
            yield f.name, unescape(text), sum(FLAGS.get(x, 0x100) for x in re.findall(r"Pattern\.(\w+)", m.group(2) or ""))
        for m in TO_REGEX.finditer(code):
            if "$" not in m.group(1):
                yield f.name, unescape(m.group(1)), 0


def tables_in_sources(root):
    """the classes with a static table of patterns: each must be in the dump"""
    for f in sorted(pathlib.Path(root).rglob("jane/**/*.java")):
        if re.search(r"static\s+final\s+(?:java\.util\.regex\.)?Pattern\b|static\s+Pattern\[\]", f.read_text(encoding="utf-8")):
            yield f.stem


def main(dump, sources):
    icu = Icu()
    wrong = [p for p, ok in KNOWN.items() if icu.reads(p) != ok]
    if wrong:
        sys.exit("ICU %s answers these wrongly, the check cannot be trusted: %s" % (icu.version, wrong))
    tables, literals = list(from_tables(dump)), list(from_sources(sources))
    dumped = {part for at, _, _ in tables for part in re.split(r"[.$]", at)}
    missing = [c for c in tables_in_sources(sources) if c not in dumped]
    bad = [(at, p) for at, p, flags in tables + literals if not icu.reads(p, flags)]
    for at, p in bad:
        print("ANDROID CANNOT READ %s: %s" % (at, p if len(p) < 400 else p[:400] + " ..."))
    for c in missing:
        print("NOT CHECKED: the patterns of %s are not in %s" % (c, dump))
    print("ICU %s: %d patterns of tables, %d written out, %d refused, %d classes not checked"
          % (icu.version, len(tables), len(literals), len(bad), len(missing)))
    return 1 if bad or missing else 0


if __name__ == "__main__":
    sys.exit(main(*sys.argv[1:]))
