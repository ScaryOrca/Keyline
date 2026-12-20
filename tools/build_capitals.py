#!/usr/bin/env python3
"""Give app/src/main/assets/words.txt the capitals of proper nouns.

The frequency list words.txt comes from is lower-case, so names, places, days,
months and languages would be suggested as "london" or "monday". This reads a
cased sentence corpus (Tatoeba's English sentences) and, for every dictionary
word, looks at how it is written away from the start of a sentence. A word
written one way other than lower-case (London, TV) most of the time is
rewritten in that form. Run it after build_dict.py and before build_bigrams.py,
which takes the dictionary's spelling.

Usage: python3 tools/build_capitals.py eng_sentences.tsv.bz2 \\
           app/src/main/assets/words.txt [list.txt]
(list.txt, if given, gets the changes for review.)
"""
import bz2
import re
import sys
from collections import Counter, defaultdict

MIN_SEEN = 5      # mid-sentence sightings needed to judge a word
MIN_SHARE = 0.9   # share of those in its one capitalized form
TOKEN = re.compile(r"[A-Za-z]+(?:'[A-Za-z]+)*")
# Tatoeba's stock characters: real names, but so common there that they'd
# outweigh how English is written elsewhere. Left as the list has them.
SKIP = {"tom", "mary"}


def main(src, words_file, review=None):
    lines = [l.rstrip("\n").split("\t") for l in open(words_file, encoding="utf-8")]
    known = {w.lower() for w, _ in lines}
    forms = defaultdict(Counter)
    with bz2.open(src, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 3:
                continue
            text = parts[2].replace("\u2019", "'")
            for m in TOKEN.finditer(text):
                # Skip a sentence's (or a quote's) first word: capitalized anyway.
                before = text[:m.start()].rstrip()
                if not before or before[-1] in ".!?:\"“(—-":
                    continue
                tok = m.group()
                low = tok.lower()
                if low in known:
                    forms[low][tok] += 1

    changed = []
    out = []
    for w, count in lines:
        low = w.lower()
        c = forms.get(low)
        if c and low not in SKIP and w == low:
            seen = sum(c.values())
            form, n = c.most_common(1)[0]
            if seen >= MIN_SEEN and form != low and n / seen >= MIN_SHARE:
                changed.append((form, count, seen, n / seen))
                w = form
        out.append((w, count))
    with open(words_file, "w", encoding="utf-8") as f:
        for w, count in out:
            f.write(f"{w}\t{count}\n")
    if review:
        with open(review, "w", encoding="utf-8") as f:
            for form, count, seen, share in changed:
                f.write(f"{form}\t{count}\t{seen}\t{share:.2f}\n")
    print(f"capitalized {len(changed)} words")


if __name__ == "__main__":
    if len(sys.argv) not in (3, 4):
        sys.exit(__doc__)
    main(*sys.argv[1:])
