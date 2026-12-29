#!/usr/bin/env python3
"""RealPersonaChat (CC BY-SA 4.0, nu-dialogue/real-persona-chat 28d0b6b) as one utterance per line, a blank line between dialogues."""
import json, pathlib, sys

dialogues = sorted(pathlib.Path(sys.argv[1]).glob("*.json"))
out = sys.stdout
for path in dialogues:
    d = json.loads(path.read_text(encoding="utf-8"))
    for u in sorted(d["utterances"], key=lambda u: u["utterance_id"]):
        out.write(" ".join(u["text"].split()) + "\n")
    out.write("\n")
