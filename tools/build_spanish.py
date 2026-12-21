#!/usr/bin/env python3
"""Build the Spanish data in app/src/main/assets/es/: words.txt, bigrams.txt and ends.txt.

Inputs:
  es_50k.txt     FrequencyWords, from OpenSubtitles 2018 (content CC-BY-SA-4.0):
                 https://github.com/hermitdave/FrequencyWords (content/2018/es)
  spa_sentences.tsv.bz2
                 Tatoeba's Spanish sentences (CC BY 2.0 FR):
                 https://downloads.tatoeba.org/exports/per_language/spa/spa_sentences.tsv.bz2
  es_ES          a Hunspell dictionary, without its extension (es_ES.aff and es_ES.dic):
                 https://github.com/LibreOffice/dictionaries/tree/master/es
                 Only used to check spellings here; it is not shipped.

The subtitles often leave accents off, or put them where they don't belong
("tenias", "nó"). Since an accented letter is typed with the plain key, a
misspelling like that would be offered as the word: so a word Hunspell doesn't
know is left out when one of its other spellings, but for accents, is a word.
Names get their capitals, from Hunspell or from how Tatoeba writes them.

words.txt:   "word TAB count", commonest first, as for English.
bigrams.txt: as tools/build_bigrams.py makes for English, from the same corpus,
             every 50th sentence held out for testing.
ends.txt:    "word TAB count TAB total" for the words with other accents: how
             often each comes right before punctuation (or the end), and in all.
             Used to choose "él" over "el" when a sentence ends straight after.

Usage: python3 tools/build_spanish.py es_50k.txt spa_sentences.tsv.bz2 es_ES \\
           app/src/main/assets/es held_out_es.txt
"""
import bz2
import os
import re
import subprocess
import sys
import unicodedata
from collections import Counter, defaultdict

MAX_WORDS = 45000
SINGLE_LETTERS_KEPT = {"a", "e", "o", "u", "y"}
WORD = re.compile(r"[a-záéíóúüñ]+")
TOKEN = re.compile(r"[^\W\d_]+(?:'[^\W\d_]+)*|[.,;:!?]")
PUNCTUATION = set(".,;:!?")
HOLD_OUT = 50
# As for English: a word must be followed this often to get a row, a follower
# seen this often to be listed, and at most so many listed.
MIN_CONTEXT, MIN_COUNT, PER_CONTEXT = 30, 3, 160
MIN_ENDS_SEEN = 20
# Tatoeba's stock characters, in a large share of its sentences.
SKIP = {"tom", "mary"}
# A name: written capitalized this often away from a sentence start, and at least this much more than not.
MIN_NAME_SEEN, NAME_RATIO = 5, 9


def plain(w):
    return "".join(c for c in unicodedata.normalize("NFD", w) if unicodedata.category(c) != "Mn")


def nfc(s):
    return unicodedata.normalize("NFC", s)


def unknown(dictionary, words):
    """The ones Hunspell doesn't know."""
    out = subprocess.run(["hunspell", "-d", dictionary, "-l"], input="\n".join(words),
                         capture_output=True, text=True, check=True).stdout
    return set(out.split())


def sentences(src):
    """Tatoeba's sentences, and whether each is held out."""
    with bz2.open(src, "rt", encoding="utf-8") as f:
        for n, line in enumerate(f):
            parts = line.rstrip("\n").split("\t")
            if len(parts) >= 3:
                yield nfc(parts[2]), n % HOLD_OUT == 0


def main(freq, src, dictionary, out_dir, test_file):
    ranked = []
    for line in open(freq, encoding="utf-8"):
        parts = line.split()
        if len(parts) != 2:
            continue
        word = nfc(parts[0])
        if not WORD.fullmatch(word) or len(word) == 1 and word not in SINGLE_LETTERS_KEPT:
            continue
        ranked.append((word, int(parts[1])))
        if len(ranked) == MAX_WORDS:
            break

    # How Tatoeba writes each word away from a sentence start.
    capitalized, lower = Counter(), Counter()
    for text, _ in sentences(src):
        for t in re.findall(r"[^\W\d_]+", text)[1:]:
            if t[0].isupper() and t[1:].islower():
                capitalized[t.lower()] += 1
            elif t.islower():
                lower[t] += 1

    words = [w for w, _ in ranked]
    bad = unknown(dictionary, words)
    bad_capitalized = unknown(dictionary, [w.capitalize() for w in bad])
    spellings = defaultdict(list)
    for w in words:
        spellings[plain(w)].append(w)
    kept, dropped = [], []
    for w, count in ranked:
        if w not in bad:
            kept.append((w, count))
        elif w.capitalize() not in bad_capitalized or \
                capitalized[w] >= MIN_NAME_SEEN and capitalized[w] >= NAME_RATIO * lower[w]:
            kept.append((w.capitalize(), count))
        elif any(o not in bad for o in spellings[plain(w)] if o != w):
            dropped.append(w)
        else:
            kept.append((w, count))  # not a word Hunspell knows, but nothing else is meant: "ok"

    os.makedirs(out_dir, exist_ok=True)
    with open(os.path.join(out_dir, "words.txt"), "w", encoding="utf-8") as f:
        for w, count in kept:
            f.write(f"{w}\t{count}\n")

    form = {w.lower(): w for w, _ in kept}
    accents = defaultdict(set)
    for w in form:
        accents[plain(w)].add(w)
    pairs, totals = defaultdict(Counter), Counter()
    ends, seen = Counter(), Counter()
    held = []
    for text, held_out in sentences(src):
        if held_out:
            held.append(text)
            continue
        tokens = TOKEN.findall(text.lower())
        prev = None
        for i, tok in enumerate(tokens):
            if tok in PUNCTUATION:
                prev = None
                continue
            w = None if tok in SKIP else form.get(tok)
            if w is not None:
                if prev is not None:
                    pairs[prev][w] += 1
                    totals[prev] += 1
                seen[w] += 1
                if i + 1 == len(tokens) or tokens[i + 1] in PUNCTUATION:
                    ends[w] += 1
            prev = w  # an unknown word breaks the context

    rows = 0
    with open(os.path.join(out_dir, "bigrams.txt"), "w", encoding="utf-8") as f:
        for prev, total in totals.most_common():
            if total < MIN_CONTEXT:
                break
            top = [(w, c) for w, c in pairs[prev].most_common(PER_CONTEXT) if c >= MIN_COUNT]
            if top:
                f.write(prev + "\t" + str(total) + "".join(f"\t{w}\t{c}" for w, c in top) + "\n")
                rows += 1
    ambiguous = 0
    with open(os.path.join(out_dir, "ends.txt"), "w", encoding="utf-8") as f:
        for w, total in seen.most_common():
            if total >= MIN_ENDS_SEEN and len(accents[plain(w.lower())]) > 1:
                f.write(f"{w}\t{ends[w]}\t{total}\n")
                ambiguous += 1
    with open(test_file, "w", encoding="utf-8") as f:
        f.write("\n".join(held) + "\n")
    print(f"{len(kept)} words ({len(dropped)} misspellings left out), {rows} contexts, "
          f"{ambiguous} words with ends, {len(held)} held-out sentences")


if __name__ == "__main__":
    if len(sys.argv) != 6:
        sys.exit(__doc__)
    main(*sys.argv[1:])
