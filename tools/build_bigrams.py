#!/usr/bin/env python3
"""Build app/src/main/assets/bigrams.txt: for common words, the words that most
often follow them, from the Tatoeba English sentences (CC BY 2.0 FR).

Input: https://downloads.tatoeba.org/exports/per_language/eng/eng_sentences.tsv.bz2
and app/src/main/assets/words.txt (only its words are counted, in its spelling).

Every HOLD_OUT-th sentence is left out of the counts and written, one per line,
to the test file, to measure the model on sentences it hasn't seen.

Output lines: "prev TAB total TAB next TAB count TAB next TAB count ...", where
total is how often prev is followed by any known word (not only those listed).

Usage: python3 tools/build_bigrams.py eng_sentences.tsv.bz2 app/src/main/assets/words.txt \\
           app/src/main/assets/bigrams.txt held_out_sentences.txt
"""
import bz2
import re
import sys
from collections import Counter, defaultdict

HOLD_OUT = 50
MIN_CONTEXT = 30      # a word must be followed this often to get a row
MIN_COUNT = 3         # and a follower seen this often to be listed
PER_CONTEXT = 160
TOKEN = re.compile(r"[a-z]+(?:'[a-z]+)*")
# Tatoeba's stock characters, in a large share of its sentences: counted as
# unknown words, so they neither follow nor lead anything.
SKIP = {"tom", "mary", "tom's", "mary's"}


def main(src, words_file, dst, test_file):
    form = {}
    for line in open(words_file, encoding="utf-8"):
        w = line.split("\t", 1)[0]
        form.setdefault(w.lower(), w)

    pairs = defaultdict(Counter)
    totals = Counter()
    held = []
    with bz2.open(src, "rt", encoding="utf-8") as f:
        for n, line in enumerate(f):
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 3:
                continue
            text = parts[2]
            if n % HOLD_OUT == 0:
                held.append(text)
                continue
            prev = None
            for tok in TOKEN.findall(text.lower().replace("\u2019", "'")):
                w = None if tok in SKIP else form.get(tok)
                if w is not None and prev is not None:
                    pairs[prev][w] += 1
                    totals[prev] += 1
                prev = w  # an unknown word breaks the context

    rows = 0
    with open(dst, "w", encoding="utf-8") as out:
        for prev, total in totals.most_common():
            if total < MIN_CONTEXT:
                break
            top = [(w, c) for w, c in pairs[prev].most_common(PER_CONTEXT) if c >= MIN_COUNT]
            if not top:
                continue
            out.write(prev + "\t" + str(total) + "".join(f"\t{w}\t{c}" for w, c in top) + "\n")
            rows += 1
    with open(test_file, "w", encoding="utf-8") as out:
        out.write("\n".join(held) + "\n")
    print(rows, "contexts;", len(held), "held-out sentences")


if __name__ == "__main__":
    if len(sys.argv) != 5:
        sys.exit(__doc__)
    main(*sys.argv[1:])
