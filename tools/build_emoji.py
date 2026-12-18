#!/usr/bin/env python3
"""Build the emoji picker's data from Unicode's emoji-test.txt.

Input: https://unicode.org/Public/emoji/latest/emoji-test.txt
Outputs:
  emoji.txt: one line per group, "Group name TAB emoji SPACE emoji ...", in
    Unicode's order. Only fully-qualified emoji, without skin-tone variants (the
    base emoji stay) and without the Component group.
  emoji_tones.txt: one line per emoji that takes a skin tone, "base TAB light
    SPACE medium-light SPACE medium SPACE medium-dark SPACE dark". Only variants
    with one tone throughout (two people in the same tone, not mixed).

Usage: python3 tools/build_emoji.py emoji-test.txt app/src/main/assets/emoji.txt \
           app/src/main/assets/emoji_tones.txt
"""
import sys

SKIN_TONES = {0x1F3FB, 0x1F3FC, 0x1F3FD, 0x1F3FE, 0x1F3FF}


def main(src, dst, tones_dst):
    groups, current = [], None
    # Tone-free sequence (without FE0F) -> {tone: variant}
    toned = {}
    with open(src, encoding="utf-8") as f:
        for line in f:
            if line.startswith("# group:"):
                name = line.split(":", 1)[1].strip()
                current = None if name == "Component" else (name, [])
                if current:
                    groups.append(current)
                continue
            if current is None or line.startswith("#") or ";" not in line:
                continue
            codes, rest = line.split(";", 1)
            if not rest.strip().startswith("fully-qualified"):
                continue
            points = [int(c, 16) for c in codes.split()]
            tones = {p for p in points if p in SKIN_TONES}
            if tones:
                if len(tones) == 1:
                    base = tuple(p for p in points if p not in SKIN_TONES and p != 0xFE0F)
                    toned.setdefault(base, {})[tones.pop()] = "".join(chr(p) for p in points)
                continue
            current[1].append("".join(chr(p) for p in points))
    with open(dst, "w", encoding="utf-8") as f:
        for name, emoji in groups:
            f.write(name + "\t" + " ".join(emoji) + "\n")
    print(", ".join(f"{n}: {len(e)}" for n, e in groups))
    count = 0
    with open(tones_dst, "w", encoding="utf-8") as f:
        for _, emoji in groups:
            for e in emoji:
                key = tuple(ord(ch) for ch in e if ord(ch) != 0xFE0F)
                variants = toned.get(key, {})
                if len(variants) == len(SKIN_TONES):
                    f.write(e + "\t" + " ".join(variants[t] for t in sorted(SKIN_TONES)) + "\n")
                    count += 1
    print(f"{count} emoji take a skin tone")


if __name__ == "__main__":
    if len(sys.argv) != 4:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2], sys.argv[3])
