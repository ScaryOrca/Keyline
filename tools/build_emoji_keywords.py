#!/usr/bin/env python3
"""Build app/src/main/assets/emoji_keywords.txt: for each English keyword, the
emoji it suggests, best first.

Inputs, from Unicode CLDR (https://github.com/unicode-org/cldr-json):
  cldr-annotations-full/annotations/en/annotations.json
  cldr-annotations-derived-full/annotationsDerived/en/annotations.json
and app/src/main/assets/emoji.txt (only emoji in the picker are used).

An emoji's own name ranks first ("pizza" -> pizza), then a word of its name
("dog" -> dog face), then its other keywords ("hungry" -> pizza). Keywords
that would suggest more than MAX_SHARED emoji are vague, and kept only for emoji
with the word in their name; past twice that (face, flag...), only for an emoji
named exactly that. At most 3 emoji per keyword.

Usage: python3 tools/build_emoji_keywords.py annotations.json derived.json \\
           app/src/main/assets/emoji.txt app/src/main/assets/emoji_keywords.txt
"""
import json
import re
import sys
from collections import defaultdict

MAX_SHARED = 12
PER_KEYWORD = 3
WORD = re.compile(r"^[a-z]{2,}$")
# Small words that only join an emoji's name ("skull and crossbones").
STOP = {"a", "an", "and", "the", "of", "with", "in", "on", "at", "to", "for", "by",
        "from", "or", "you", "me", "my", "it", "is", "be", "up", "out", "off", "over"}
# The words people pair with emoji most, picked by hand: the data's own ranking
# puts the obvious ones (red heart for love) behind ones named after the word.
CHOSEN = {
    "love": "❤️ 😍 🥰", "heart": "❤️ 💕 💖", "happy": "😊 😀 🥳", "sad": "😢 😞 ☹️",
    "smile": "😊 😀 🙂", "laugh": "😂 🤣 😆", "lol": "😂 🤣 😆", "haha": "😂 🤣 😆",
    "lmao": "🤣 😂", "kiss": "😘 💋 😚", "cool": "😎 🆒", "thanks": "🙏 😊",
    "thank": "🙏 😊", "yes": "👍 ✅", "ok": "👌 👍", "okay": "👌 👍", "wow": "😮 🤩 😲",
    "omg": "😱 😮 🙀", "sorry": "😔 🙏 😞", "hello": "👋 😊", "hi": "👋 😊", "hey": "👋",
    "bye": "👋", "congrats": "🎉 🥳 👏", "congratulations": "🎉 🥳 👏", "sleep": "😴 💤 🛌",
    "tired": "😴 😩 🥱", "angry": "😠 😡 🤬", "mad": "😠 😡", "cry": "😢 😭",
    "crying": "😭 😢", "hug": "🤗 🫂", "party": "🎉 🥳 🎊", "birthday": "🎂 🥳 🎉",
    "car": "🚗 🚙 🏎️", "night": "🌙 😴 🌃", "morning": "☀️ 🌅 ☕", "think": "🤔",
    "thinking": "🤔", "eyes": "👀", "fun": "😄 🎉", "funny": "😂 🤣", "cute": "🥰 😊 🥺",
    "please": "🙏 🥺", "great": "👍 🙌 😃", "nice": "👍 😊 👌", "good": "👍 😊 👌",
    "awesome": "🤩 🙌 👏", "beautiful": "😍 🌸 ✨", "excited": "🤩 🥳 😆", "scared": "😨 😱",
    "sick": "🤒 🤢 😷", "hot": "🥵 🔥 ☀️", "cold": "🥶 ❄️", "money": "💰 💵 🤑",
    "music": "🎵 🎶 🎧", "food": "🍔 🍕 😋", "hungry": "😋 🍔 🍕", "home": "🏠 🏡",
    "work": "💼 💻", "dance": "💃 🕺", "win": "🏆 🥇 🎉", "rain": "🌧️ ☔ ⛈️",
}


def main(base, derived, emoji_file, dst):
    order = {}
    for line in open(emoji_file, encoding="utf-8"):
        for e in line.rstrip("\n").split("\t", 1)[1].split(" "):
            order.setdefault(e, len(order))
    plain = {e.replace("\ufe0f", ""): e for e in order}

    notes = {}
    for f in (base, derived):
        data = json.load(open(f, encoding="utf-8"))
        anns = data.get("annotations", data.get("annotationsDerived", {}))
        notes.update(anns.get("annotations", anns))

    found = defaultdict(dict)  # keyword -> emoji -> weight
    for key, ann in notes.items():
        e = plain.get(key.replace("\ufe0f", ""))
        if e is None:
            continue
        tts = (ann.get("tts") or [""])[0].lower()
        name_words = set(re.findall(r"[a-z]+", tts))
        for kw in [tts] + sorted(name_words) + [k.lower() for k in ann.get("default", [])]:
            if not WORD.match(kw) or kw in STOP:
                continue
            weight = 3 if kw == tts else 2 if kw in name_words else 1
            found[kw][e] = max(found[kw].get(e, 0), weight)

    for kw, chosen in CHOSEN.items():
        picks = [plain[e.replace("\ufe0f", "")] for e in chosen.split() if e.replace("\ufe0f", "") in plain]
        found[kw] = {e: 10 - i for i, e in enumerate(picks)}

    lines = []
    for kw in sorted(found):
        items = found[kw]
        if kw in CHOSEN:
            pass
        elif len(items) > MAX_SHARED:  # vague: keep emoji with it in their name
            items = {e: w for e, w in items.items() if w >= 2}
        if kw not in CHOSEN and len(items) > 2 * MAX_SHARED:  # very vague (face, flag): only an exact name
            items = {e: w for e, w in items.items() if w == 3}
        best = sorted(items, key=lambda e: (-items[e], order[e]))[:PER_KEYWORD]
        if best:
            lines.append(kw + "\t" + " ".join(best))
    with open(dst, "w", encoding="utf-8") as out:
        out.write("\n".join(lines) + "\n")
    print(len(lines), "keywords")


if __name__ == "__main__":
    if len(sys.argv) != 5:
        sys.exit(__doc__)
    main(*sys.argv[1:])
