#!/usr/bin/env python3
"""Put the names in tools/names.txt into app/src/main/assets/words.txt.

A name the dictionary has in lower case gets its own spelling, and one it lacks
is added. How common each is comes from wordfreq's English list (data licensed
CC BY-SA 4.0), which is newer than the subtitles words.txt is built from; a name
is never made rarer than it was, or than the dictionary's rarest word. Run it
after build_capitals.py and before build_bigrams.py. Running it again changes
nothing.

Usage: python3 tools/build_names.py large_en.msgpack.gz \\
           app/src/main/assets/words.txt
(the first from https://github.com/rspeer/wordfreq, in wordfreq/data)
"""
import gzip
import os
import sys

NAMES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "names.txt")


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


def main(freq_file, words_file):
    lines = [l.rstrip("\n").split("\t") for l in open(words_file, encoding="utf-8")]
    words = {w: int(n) for w, n in lines}
    spelled = {w.lower(): w for w in words}
    freq = frequencies(freq_file)
    names = [l.rstrip("\n").partition("\t") for l in open(NAMES, encoding="utf-8")
             if l.strip() and not l.startswith("#")]
    # Without the names, whose counts this changes, so that a second run agrees.
    ours = {name.lower() for name, _, _ in names}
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

    with open(words_file, "w", encoding="utf-8") as f:
        for w, n in sorted(words.items(), key=lambda kv: (-kv[1], kv[0])):
            f.write(f"{w}\t{n}\n")
    print(f"added {added} names, respelled {respelled}")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(*sys.argv[1:])
