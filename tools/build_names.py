#!/usr/bin/env python3
"""Put the names in tools/names.txt, and the words in tools/accented.txt, into
app/src/main/assets/words.txt.

A name the dictionary has in lower case gets its own spelling, and one it lacks
is added. Accented words go in next to their plain spelling, less common than it
so that it stays the first choice, or replace it if marked with =; a name's plain
spelling gets its capitals.
How common each is comes from wordfreq's English list (data licensed CC BY-SA
4.0), which is newer than the subtitles words.txt is built from; a name is never
made rarer than it was, or than the dictionary's rarest word. Run it after
build_capitals.py and before build_bigrams.py. Running it again changes nothing.

Usage: python3 tools/build_names.py large_en.msgpack.gz \\
           app/src/main/assets/words.txt
(the first from https://github.com/rspeer/wordfreq, in wordfreq/data)
"""
import gzip
import os
import sys
import unicodedata

HERE = os.path.dirname(os.path.abspath(__file__))
NAMES = os.path.join(HERE, "names.txt")
ACCENTED = os.path.join(HERE, "accented.txt")


def unpack(data):
    """Decodes the little of MessagePack that wordfreq's files use."""
    at = 0

    def take(n):
        nonlocal at
        at += n
        return data[at - n:at]

    def size(n):
        return int.from_bytes(take(n), "big")

    def value():
        t = size(1)
        if t < 0x80:
            return t
        if t < 0x90:
            return {value(): value() for _ in range(t & 15)}
        if t < 0xA0:
            return [value() for _ in range(t & 15)]
        if t < 0xC0:
            return take(t & 31).decode()
        if t in (0xCC, 0xCD):
            return size(1 << (t - 0xCC))
        if t in (0xD9, 0xDA):
            return take(size(1 << (t - 0xD9))).decode()
        if t in (0xDC, 0xDD):
            return [value() for _ in range(size(2 << (t - 0xDC)))]
        raise ValueError(f"unexpected type {t:#x}")

    return value()


def frequencies(path):
    """Word to its share of all words. The file lists words by hundredths of a power of ten."""
    with gzip.open(path) as f:
        _, *buckets = unpack(f.read())
    return {w: 10 ** (-i / 100) for i, words in enumerate(buckets) for w in words}


def entries(path):
    return [l.rstrip("\n") for l in open(path, encoding="utf-8") if l.strip() and not l.startswith("#")]


def plain(word):
    """The word without its accents."""
    letters = unicodedata.normalize("NFD", word.replace("ø", "o").replace("Ø", "O"))
    return "".join(c for c in letters if not unicodedata.combining(c))


def main(freq_file, words_file):
    lines = [l.rstrip("\n").split("\t") for l in open(words_file, encoding="utf-8")]
    words = {w: int(n) for w, n in lines}
    spelled = {w.lower(): w for w in words}
    freq = frequencies(freq_file)
    names = [l.partition("\t") for l in entries(NAMES)]
    accented = [(l.lstrip("="), l.startswith("=")) for l in entries(ACCENTED)]
    # Without the names, whose counts this changes, so that a second run agrees.
    ours = {name.lower() for name, _, _ in names} | {w.lower() for w, _ in accented}
    total, rarest = sum(n for w, n in words.items() if w.lower() not in ours), min(words.values())

    added = respelled = 0
    for name, _, given in names:
        share = 10 ** (float(given) - 9) if given else freq.get(name.lower(), 0)
        old = spelled.get(name.lower())
        count = words.pop(old) if old else rarest
        added += old is None
        respelled += old not in (None, name)
        words[name] = max(count, round(share * total))
        if "'" in name:
            words.pop(name.lower().replace("'", ""), None)  # "mcdonalds", typed the same

    for word, only in accented:
        old = words.pop(word, 0)
        count = max(rarest, round(freq.get(word.lower(), 0) * total))
        base = spelled.get(plain(word).lower())
        if only:
            count = max(count, old, words.pop(base, 0))
        elif base in words:
            if word != word.lower() and base == base.lower():
                words[plain(word)] = words.pop(base)
                base = spelled[base] = plain(word)
            count = min(count, words[base] - 1)
        words[word] = count

    with open(words_file, "w", encoding="utf-8") as f:
        for w, n in sorted(words.items(), key=lambda kv: (-kv[1], kv[0])):
            f.write(f"{w}\t{n}\n")
    print(f"added {added} names, respelled {respelled}; {len(accented)} accented words")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(*sys.argv[1:])
