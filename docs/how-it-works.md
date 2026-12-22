# How Keyline works

## Decoding

Each tap is just a position `x` along the strip. For a word `w` and taps
`x1..xn`, Bayes' rule gives

```
P(w | taps, prev) ∝ P(w | prev) · Π P(x_i | w_i)
```

- **Touch model** (`engine/TouchModel.kt`): `P(x | letter)` is a Gaussian
  centered on the letter's position plus a learned per-letter bias, with a
  learned shared spread, mixed with a 2% uniform floor so one stray tap can't
  veto a word. The order comes from projecting a staggered QWERTY onto one axis
  (`engine/Layout.kt`); the letters are then spaced evenly in that order, as
  Minuum did, so neighbors are 10/26 of a key apart (10/27 in Spanish) and
  ambiguity is expected.
  (Even spacing typed 1 to 2 points better in simulation than the raw stagger,
  whose quarter-key gaps put some neighbors very close.)
- **Language model** (`engine/LanguageModel.kt`): a 45k-word unigram prior
  from a subtitle frequency list, mixed with the user's own word counts. On top
  of it, word pairs from a sentence corpus (the 160 commonest followers of about
  10k words), then the user's own word pairs, each Dirichlet-smoothed toward the
  level below. On held-out sentences typed with simulated taps, the corpus pairs
  lift top-1 from 87.0% to 91.0%.
- **Search** (`engine/Decoder.kt`): each tap is scored against all the layout's
  letters once, then every word of the right length is a sum of table lookups.
  Completions score longer words on their first `n` letters. An upper bound on
  likelihood prunes most words before scoring. The literal string (the best
  letter for each tap) is always offered. On the strip it is the first choice only
  when no word is anywhere near: ranked as an ordinary rare word, it was chosen
  over the right word 1 to 2% of the time.
- **Slips**: one skipped letter (a word one longer than the taps) or one extra
  tap (a word one shorter) is forgiven at a fixed cost (log −6), on the word's
  best alignment, for 3 or more taps. In simulation with 15% of words slipped,
  this lifts top-1 from 78% to 81% and top-3 from 88% to 93%, for 0.3 points
  of top-1 on clean typing. Letters picked exactly are never treated as slips.
- **Missed spaces**: for 4 or more taps, every split into two words is tried,
  the second word in the context of the first, at a cost (log −4) for the
  missing space. On held-out sentences this fixes about 70% of simulated
  missed spaces, and splits about 1 in 1,400 ordinary words wrongly.
- **Learning**: every accepted word updates word and bigram counts and, tap by
  tap, the touch model's bias and spread. So the keyboard adapts to how you aim.
  Password fields (PINs too) and fields that ask for no personalized learning (incognito
  tabs in Chrome, Firefox and most other browsers set this) keep nothing at
  all: no word or pair counts, no touch model changes, no taps kept in memory
  for reopening words, and no recent emoji or skin tone saved. Suggestions there
  still draw on what was learned elsewhere; nothing flows back.

## Dictionary

`app/src/main/assets/words.txt` is built by `tools/build_dict.py` from
[FrequencyWords](https://github.com/hermitdave/FrequencyWords) `en_50k.txt`
(OpenSubtitles 2018, content licensed CC-BY-SA-4.0). The script rebuilds
contractions ("don't", "I'm") that the corpus splits apart; these are typed
without the apostrophe. It also leaves out 21 common misspellings the subtitles
carry ("untill", "realy", "wich") and 25 contractions without their apostrophe
("dont", "im"), so autocorrect fixes them.

That list is lower-case, so `tools/build_capitals.py` then gives proper nouns
their capitals from the Tatoeba sentences: a word written one capitalized way
(London, Monday, English, TV) at least 90% of the time away from a sentence
start becomes that form, 2,194 words in all. Words that are often common nouns
(may, will, bill, polish, turkey) stay lower-case. Rebuild `bigrams.txt` after
it, since that takes the dictionary's spelling. Typing a known word in another
case still counts as the same word.

Companies, apps, websites and brands come from `tools/names.txt`, about 790
names spelled as they spell themselves (GitHub, iPhone, McDonald's). It was
drafted from [Wikidata](https://www.wikidata.org) and reviewed by hand: names
that are also everyday words (Brave, Signal, Slack) are left out, as are ones a
typo away from an everyday word (Naver, Olay). `tools/build_names.py` puts them in
the dictionary after the capitals, as common as they are in
[wordfreq](https://github.com/rspeer/wordfreq), which is newer than the
subtitles. To add a name, put it in the list and run that script. The names don't
change how well other words are typed: on held-out sentences the strip's first
choice is right as often with them as without.

`tools/accented.txt` lists words and names written with accents (café, José), which the
same script adds. Accented letters count as the plain letter on their key, so a word
and its accented spelling fit the same taps. The plain one is listed as commoner, so
it comes first until you have picked the other more.

The keyboard also learns capitals from you: a word of your own (or a rare one,
past about the 10,000 commonest) that you capitalize with shift away from a
sentence start is suggested with its capital from then on. Common words keep
their form, so writing "Will" as a name once doesn't capitalize "will".

## Word pairs

`app/src/main/assets/bigrams.txt` is built by `tools/build_bigrams.py` from the
English sentences of [Tatoeba](https://tatoeba.org), licensed
[CC BY 2.0 FR](https://creativecommons.org/licenses/by/2.0/fr/). Every 50th
sentence is held out to test with
(the simulator's `words.txt --sentences held_out.txt bigrams.txt`).

## Spanish

`app/src/main/assets/es/` holds the Spanish data, built by `tools/build_spanish.py`
from the same two sources as English: FrequencyWords `es_50k.txt` for the words,
and Tatoeba's Spanish sentences for the word pairs, with every 50th held out.

The subtitles often leave accents off ("tenias") or add them where they don't
belong ("nó"). Accented letters are typed with the plain key, so a spelling like
that would be offered in place of the real word. The script checks each word
against a [Hunspell](https://hunspell.github.io) Spanish dictionary (LibreOffice's
`es_ES`, used only while building, not shipped). A word it doesn't know is left out
when another spelling with different accents is a word, which drops 819 misspellings.
Names get their capitals from Hunspell, or from how Tatoeba writes them.

Many Spanish words differ only by an accent, such as el and él, que and qué, or si
and sí. The word before rarely tells them apart ("con el coche", "con él"), but
the word after usually does. So once the next word, punctuation or enter is typed,
Keyline looks again at the word before. If the other spelling fits better with what
came before and after, it swaps the word. `es/ends.txt` holds, for those words, how
often each comes right before punctuation, since "él" often ends a sentence and
"el" never does. Before a `?` the question words (qué, cómo, dónde...) are favored,
and so are they right after `¿`. A word picked from the bar, or typed with its
accent on the full keyboard, is never changed.

Ñ is a letter of its own, not n with an accent: it has its own place on the strip,
and words are told apart by it (una, uña). Spanish keyboards have it right of l, so
projected the same way as the others it sits at the far right end, after p. Typed
the same way, with the first choice counted before the accent swap:

| Spanish strip | All words | Words with ñ | Words with an n/ñ twin |
|---|---|---|---|
| 26 letters, ñ on n | 89.5% | 93.7% | 98.0% |
| 27, ñ after p | 89.2% | 97.7% | 99.0% |
| 27, ñ right after n | 89.5% | 93.2% | 98.0% |

Right after n, ñ helped nothing; after p, words with it come out right more often,
for a little on the rest from narrower letters. Tapping n still finds a word with
ñ, at a cost (`Decoder.plainPenalty`), as someone used to a keyboard without it
would type it; the simulated typist never does, so the cost changes nothing above.
Rare words still lose to common ones as everywhere on the strip, so the bar offers
a word's twin with or without ñ, as it offers other accents. The swap by the next
word never changes n to ñ or back: the key tapped decides.

Measured the same way as English (3,000 held-out sentences, taps with noise of 0.4
of a key, the true previous word as context), the first choice is right:

| | Tatoeba | Subtitles |
|---|---|---|
| English | 91.1% | 89.1% |
| Spanish, without the accent swap | 89.8% | 88.7% |
| Spanish | 91.3% | 89.8% |

The subtitles are 3,000 lines from OpenSubtitles 2018 in each language, none of them
used to build the data. Word pairs from 10 million lines of Spanish subtitles were
also tried, alone and with Tatoeba's. They did no better on the subtitles and worse
on Tatoeba, at seven times the size.

## Emoji

`app/src/main/assets/emoji.txt` is built from Unicode's
[emoji-test.txt](https://unicode.org/Public/emoji/latest/emoji-test.txt) by
`tools/build_emoji.py` (fully-qualified emoji, no skin-tone variants). Emoji the
phone's fonts can't draw are hidden at run time.

`app/src/main/assets/emoji_search.txt`, each emoji's name and keywords for
search, is built by `tools/build_emoji_search.py` from the same CLDR annotations.

`app/src/main/assets/emoji_keywords.txt`, the words that suggest emoji, is built
by `tools/build_emoji_keywords.py` from the English
[CLDR annotations](https://github.com/unicode-org/cldr-json) (Unicode License
v3), with a short hand-picked list for the most common words.

Hold a hand or person emoji for its six skin tones. The one picked is typed and
becomes the tone for every emoji that takes one, in the picker and in
suggestions. `tools/build_emoji.py` also writes `emoji_tones.txt`: each such
emoji (332 in Emoji 18.0) and its five toned forms, one tone throughout.

## Font

The keyboard and its settings screen are set in
[Host Grotesk](https://github.com/Element-Type/HostGrotesk), the variable
release as is (82 KB): weight 400 for keys and suggestions, 350 for the full
keyboard's letters, 600 for the best suggestion. Characters it lacks (emoji, the
star, ✓) come from the system fonts, and if it can't be loaded the keyboard
falls back to the system font.
