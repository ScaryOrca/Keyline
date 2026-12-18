#!/usr/bin/env python3
"""Build app/src/main/assets/emoji_search.txt, for searching the emoji picker:
one line per emoji, in the picker's order, "emoji TAB name TAB keywords", the
name and keywords lowercase words separated by spaces.

Inputs, from Unicode CLDR (https://github.com/unicode-org/cldr-json):
  cldr-annotations-full/annotations/en/annotations.json
  cldr-annotations-derived-full/annotationsDerived/en/annotations.json
and app/src/main/assets/emoji.txt (only emoji in the picker are used).

Usage: python3 tools/build_emoji_search.py annotations.json derived.json \\
           app/src/main/assets/emoji.txt app/src/main/assets/emoji_search.txt
"""
import json
import re
import sys

WORD = re.compile(r"[a-z0-9]+")


def main(base, derived, emoji_file, dst):
    order = []
    for line in open(emoji_file, encoding="utf-8"):
        order += line.rstrip("\n").split("\t", 1)[1].split(" ")
    notes = {}
    for f in (base, derived):
        data = json.load(open(f, encoding="utf-8"))
        anns = data.get("annotations", data.get("annotationsDerived", {}))
        notes.update(anns.get("annotations", anns))
    plain = {k.replace("\ufe0f", ""): v for k, v in notes.items()}
    kept = 0
    with open(dst, "w", encoding="utf-8") as out:
        for e in order:
            ann = plain.get(e.replace("\ufe0f", ""))
            if not ann:
                continue
            # "flag: Japan" and the like: the words, without the colon.
            name = " ".join(WORD.findall((ann.get("tts") or [""])[0].lower()))
            seen = set(name.split())
            extra = []
            for k in ann.get("default", []):
                for w in WORD.findall(k.lower()):
                    if w not in seen:
                        seen.add(w)
                        extra.append(w)
            if name:
                out.write(f"{e}\t{name}\t{' '.join(extra)}\n")
                kept += 1
    print(f"{kept} of {len(order)} emoji have names")


if __name__ == "__main__":
    main(*sys.argv[1:5])
