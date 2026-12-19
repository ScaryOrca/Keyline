#!/usr/bin/env python3
"""Build app/src/main/assets/words.txt from a word-frequency list.

Input: a "word count" per line list, e.g. FrequencyWords en_50k.txt
(https://github.com/hermitdave/FrequencyWords, content CC-BY-SA-4.0).

Output: "display<TAB>count" per line, sorted by count descending. The engine
derives each entry's typing key from its letters, so "don't" is typed as d-o-n-t.

Usage: python3 tools/build_dict.py en_50k.txt app/src/main/assets/words.txt
"""
import re
import sys

MAX_WORDS = 45000

# Subtitle corpora split contractions ("don" + "'t"). These fragments are
# dropped as words and rebuilt as full contractions below.
FRAGMENTS = {
    "don", "didn", "isn", "wasn", "weren", "couldn", "wouldn", "shouldn",
    "haven", "hasn", "hadn", "doesn", "aren", "ain", "mustn", "needn",
}
SINGLE_LETTERS_KEPT = {"a", "i"}

# Contractions from a fragment: count is the fragment's own count.
FRAGMENT_CONTRACTIONS = {
    "don": "don't", "didn": "didn't", "isn": "isn't", "wasn": "wasn't",
    "weren": "weren't", "couldn": "couldn't", "wouldn": "wouldn't",
    "shouldn": "shouldn't", "haven": "haven't", "hasn": "hasn't",
    "hadn": "hadn't", "doesn": "doesn't", "aren": "aren't", "ain": "ain't",
    "mustn": "mustn't", "needn": "needn't",
}

# Contractions from a suffix token ("'re", "'ll", ...): share of its count.
SUFFIX_CONTRACTIONS = {
    "'m": {"I'm": 1.0},
    "'re": {"you're": 0.45, "we're": 0.25, "they're": 0.2, "who're": 0.01},
    "'ll": {"I'll": 0.45, "you'll": 0.15, "we'll": 0.15, "it'll": 0.08,
            "he'll": 0.05, "she'll": 0.03, "they'll": 0.07, "that'll": 0.02},
    "'ve": {"I've": 0.4, "you've": 0.2, "we've": 0.2, "they've": 0.1,
            "could've": 0.03, "would've": 0.03, "should've": 0.03},
    "'d": {"I'd": 0.5, "you'd": 0.15, "he'd": 0.07, "she'd": 0.05,
           "we'd": 0.07, "they'd": 0.05},
    "'s": {"it's": 0.35, "that's": 0.25, "what's": 0.1, "he's": 0.08,
           "she's": 0.05, "there's": 0.05, "let's": 0.05, "here's": 0.02,
           "where's": 0.01, "who's": 0.01},
    "'t": {"can't": 0.07, "won't": 0.04},
}

# Common misspellings the subtitles carry, each far rarer than its correct
# form. Kept out so autocorrect fixes them rather than taking them for words.
MISSPELLINGS = {
    "adress", "alot", "begining", "belive", "comming", "commited", "everytime",
    "goverment", "happend", "occured", "ofcourse", "okey", "realy", "rember",
    "sargent", "thankyou", "tommorow", "untill", "wich", "wont", "wouldnt",
}

# Contractions without their apostrophe, likewise. Not those that are words of
# their own, such as "its", "were", "ill", "lets" and "shed".
NO_APOSTROPHE = {
    "aint", "arent", "cant", "couldnt", "didnt", "doesnt", "dont", "havent",
    "hes", "im", "isnt", "ive", "shes", "thats", "theres", "theyre",
    "wasnt", "weve", "whats", "wheres", "whos", "youd", "youll", "youre",
    "youve",
}

# Lower-case corpus words that should be shown capitalized.
CAPITALIZED = {"i": "I"}


def main(src, dst):
    counts = {}
    with open(src, encoding="utf-8") as f:
        for line in f:
            parts = line.split()
            if len(parts) != 2:
                continue
            word, count = parts[0], int(parts[1])
            if word in MISSPELLINGS or word in NO_APOSTROPHE:
                continue
            counts[word] = counts.get(word, 0) + count

    out = {}
    for word, count in counts.items():
        if not re.fullmatch(r"[a-z]+", word):
            continue
        if word in FRAGMENTS:
            continue
        if len(word) == 1 and word not in SINGLE_LETTERS_KEPT:
            continue
        out[CAPITALIZED.get(word, word)] = count

    for frag, full in FRAGMENT_CONTRACTIONS.items():
        if frag in counts:
            out[full] = out.get(full, 0) + counts[frag]
    for suffix, shares in SUFFIX_CONTRACTIONS.items():
        base = counts.get(suffix, 0)
        for full, share in shares.items():
            out[full] = out.get(full, 0) + int(base * share)

    ranked = sorted(out.items(), key=lambda kv: (-kv[1], kv[0]))[:MAX_WORDS]
    with open(dst, "w", encoding="utf-8") as f:
        for word, count in ranked:
            f.write(f"{word}\t{count}\n")
    print(f"wrote {len(ranked)} words to {dst}")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
