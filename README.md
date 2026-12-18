# Keyline

A one-line keyboard for Android, after the idea behind Minuum: all 26 letters
on a single strip in QWERTY order, typed sloppily, with statistics working out
which word was meant.

```
[ **here** | her | because | bed … ]   suggestions, scrolls sideways (space takes the boxed one)
[ q a z w s x e d c r f v t g b y h n u j m i k o l p ]   the strip
[ ?123  ⇧  ,  ─────space─────  .  ⌫  ⏎ ]
```

## How it decodes

Each tap is just a position `x` along the strip. For a word `w` and taps
`x1..xn`, Bayes' rule gives

```
P(w | taps, prev) ∝ P(w | prev) · Π P(x_i | w_i)
```

- **Touch model** (`engine/TouchModel.java`): `P(x | letter)` is a Gaussian
  centred on the letter's position plus a learned per-letter bias, with a
  learned shared spread, mixed with a 2% uniform floor so one stray tap can't
  veto a word. The order comes from projecting a staggered QWERTY onto one axis
  (`engine/Layout.java`); the letters are then spaced evenly in that order, as
  Minuum did, so neighbours are 10/26 of a key apart and ambiguity is expected.
  (Even spacing typed 1 to 2 points better in simulation than the raw stagger,
  whose quarter-key gaps put some neighbours very close.)
- **Language model** (`engine/LanguageModel.java`): a 45k-word unigram prior
  from a subtitle frequency list, mixed with the user's own word counts. On top
  of it, word pairs from a sentence corpus (the 160 commonest followers of about
  10k words), then the user's own word pairs, each Dirichlet-smoothed toward the
  level below. On held-out sentences typed with simulated taps, the corpus pairs
  lift top-1 from 84.9% to 89.5%.
- **Search** (`engine/Decoder.java`): each tap is scored against all 26 letters
  once, then every word of the right length is a sum of table lookups.
  Completions score longer words on their first `n` letters. An upper bound on
  likelihood prunes most words before scoring. The literal string (the best
  letter for each tap) is always offered.
- **Slips**: one skipped letter (a word one longer than the taps) or one extra
  tap (a word one shorter) is forgiven at a fixed cost (log −6), on the word's
  best alignment, for 3 or more taps. In simulation with 15% of words slipped,
  this lifts top-1 from 78% to 81% and top-3 from 88% to 93%, for 0.3 points
  of top-1 on clean typing. Letters picked exactly are never treated as slips.
- **Missed spaces**: for 4 or more taps, every split into two words is tried,
  the second word in the context of the first, at a cost (log −4) for the
  missing space. On held-out sentences this fixes half of simulated missed
  spaces, and splits 1 in 2,000 ordinary words wrongly.
- **Learning**: every accepted word updates word and bigram counts and, tap by
  tap, the touch model's bias and spread. So the keyboard adapts to how you aim.
  Password fields and fields that ask for no personalised learning (incognito
  tabs in Chrome, Firefox and most other browsers set this) keep nothing at
  all: no word or pair counts, no touch model changes, no taps kept in memory
  for reopening words, and no recent emoji or skin tone saved. Suggestions there
  still draw on what was learned elsewhere; nothing flows back.

## Using it

- Tap roughly where letters are. Space accepts the boxed word, and tapping a
  suggestion picks it. Drag the bar sideways to see more.
- Right after a word, the bar offers `, . ? ! :`, which go before the space.
  Two spaces end a sentence, and tapping `?` or `!` then swaps out the period.
- Backspace straight after a word brings its taps back, to choose again.
- Hold the strip, then slide, to pick one exact letter (for names and new
  words). Exact letters are treated as certain. Slide up while holding to reach
  a second row of numbers and punctuation above the letters. Its last option,
  ★, opens the emoji picker (tabs, a scrolling grid, and recently used emoji
  first; ABC goes back to letters).
- On the strip: swipe left deletes a word (hold to keep deleting, faster the
  longer you hold), swipe right types a space, and swipe up slides up the full
  keyboard (swipe down on it to come back). Mid-word, the shift key cycles the
  word through as typed, Capitalized and UPPER.
- The same swipes (delete a word, space, and up-right for enter if it's on)
  work from the keys of the full, symbol and number keyboards; a finger that
  moves a swipe's length from a key doesn't press it. Not on the emoji panel,
  where dragging scrolls.
- Hold a letter on the full keyboard for its accents (é è ê ë …), or some
  symbols for their kin ($ for € £ ¥, ? for ¿, - for – —, quotes for curly
  ones): the popup widens into a row; slide to one and let go. Accented
  letters are typed as is; words with them aren't in the dictionary or
  learned yet. With the number row hidden (the default; it can be turned on
  on the setup screen), the top row's letters show their digit in the corner
  and offer it first when held.
- The symbol keyboard follows Gboard's: two pages, digits and common symbols
  first, and =\< (bottom left of the letters, where shift is) for the second
  (~ ` | • √ π ÷ × ¶ ∆, currencies, { } \ % © ® ™ ✓ [ ], and < > by space).
  An empty bar where the suggestions are, so it is as tall as the full
  keyboard, and no shift; backspace and enter where the full keyboard has
  them. Swipe down on it to go back.
- The emoji panel matches the full keyboard: a bar taller (for nearly five
  rows of emoji, and as tall as emoji search), larger emoji with more room
  (one held grows a little instead of being boxed), line icons for the tabs
  (the open one in the accent), and a sideways swipe on the grid to the next
  or previous tab, its tabs in the suggestion bar's place with the open
  one boxed, and a flat bottom row (ABC where ?123 is, a bracket for space,
  backspace where enter is).
- Emoji search: the magnifier at the left of the emoji tabs opens a query bar,
  a row of the emoji found (recent ones until something is typed; drag to
  see more) and letter keys to type the search with. It matches the start of
  any word of an emoji's name or keywords ("lau" finds the laughing faces),
  the emoji suggested for a word first. Tap one to type it. The search key
  (bottom right) fills the panel's grid with the results to scroll through,
  the query in place of the tabs: tap it to change the search. ← at the
  left of the query (or the phone's back) leaves the search for the tabs,
  whether typing it or looking through its results. While typing a search, swipes work as on the full keyboard
  (left deletes a word of it, right is a space, down goes back to the panel);
  ABC goes back to letters. The panel's grid sits on the lighter band colour.
- The full and symbol keyboards are drawn after Fleksy, without its gaps: no
  key boxes, each row a band of shade (alternating, the middle letter row
  lighter), letters in a light weight, a cyan shift arrow (filled when
  it's on), and space a thin bracket.
- Autocorrect on the full keyboard (on by default; a switch on the setup
  screen): when the letters typed aren't a word and a likelier word is a
  slip away (a neighbouring key, two letters swapped, a letter missed, extra
  or doubled), the bar boxes that word and space (or punctuation) types it;
  what was typed stays on screen until then, and is the next suggestion, to
  keep it. Backspace straight after a correction takes it back: the letters
  as typed return, and space then keeps them (and learns the word). Real
  words and single letters are left alone. Only in fields that suit it: not
  addresses, email, passwords, filters, fields that ask for no suggestions,
  or web text boxes that don't ask for it. On held-out sentences with a typo
  added to each word, it fixes 92% of neighbouring-key slips, 92% of swaps,
  95% of extra letters, 94% of doubled or undoubled ones and 72% of missed
  ones (the rest left as typed or, mostly for short words, made another
  word), and changes 0.24% of correctly typed words (mostly adding a missed
  apostrophe).
- The full keyboard (QWERTY, as on Gboard: ?123 , ☺ space . enter along the
  bottom; the comma key can be hidden on the setup screen, as the suggestion
  bar offers it, leaving ?123 ☺ space . enter, with / or @ kept in address
  fields) types what you press: space
  keeps it as typed, and the suggestion bar above it offers completions, fixes
  and next words to tap. Web address, email and password fields open on it, with / or @
  next to space to suit. In addresses, punctuation comes without a space and
  nothing is learned; in password fields the bar stays empty. Its ☺ key opens emoji. Number, phone and date fields open on a number pad.
- Compact mode (on the setup screen) hides the bottom row: shift moves to the top
  left, enter and backspace to the top right, and space is a swipe. Symbols are
  on the full keyboard (swipe up), and numbers and punctuation in the
  hold-and-slide-up row.
- Optional (on the setup screen): swipe up and to the right on the strip for
  enter (straight up still opens the full keyboard). In compact mode this also removes the enter key from the top bar.
- Swiping left or right (on the strip, or from a key on the other keyboards)
  makes the letters lean after the finger, as if on elastic (those nearest
  it most, up to 10dp), and springs them back with a small wobble when let
  go.
- Heading up on the strip brings up a guide to where each swipe goes, with the
  one the finger is heading for lit up: cyan runs along its line and reaches
  the circle when letting go will act (it can be turned off on the setup
  screen). Swipes left and right don't show it. Sliding back to the start
  after any of these swipes cancels: no letter is typed.
- After a word and a space, the bar shows the likely next words (tap one to type
  it; backspace straight after takes it back out), then the punctuation marks.
- Hold a suggestion to forget it: the bar asks, and a forgotten word (even a
  dictionary one) is no longer suggested until you write it out again.
- Words with an emoji (pizza, love, dog...) offer it in the bar, after the best
  word; tapping it types the word, a space and the emoji.
- On the full and symbol keyboards, hold space a moment, then slide, to move
  the cursor a character at a time (the letters fade while it moves); letting
  go picks up the word there to fix. Hold the emoji key to switch keyboards
  (on the strip, hold space).
- Clipboard: a copy is offered in the suggestion bar for a minute (dots for
  one a password manager marks sensitive); tap to paste. After that, for the rest
  of the hour, the latest copy fills the bar whenever it would otherwise be
  empty (predictions and punctuation come first), until it is pasted. The bar above symbols
  shows the latest copy and opens the clipboard panel, listing copies newest
  first: tap to paste, hold then slide for pin or delete. Like other
  keyboards, it keeps copies for an hour (in the app's no-backup storage, so a
  restart keeps them) and pinned ones until unpinned; sensitive copies and
  copies made in a password field or incognito are never kept.

## Building

Requirements: JDK 17 or newer, and the Android SDK (platform 36). The easiest
route is to open this folder in Android Studio. From the command line:

```sh
gradle wrapper            # once, with a local Gradle 9.x, to create ./gradlew
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
./gradlew test            # engine unit tests
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Then open Keyline from the launcher and follow its two steps.

The engine (`app/src/main/java/com/keyline/engine`) is plain Java with no
Android dependency, so you can exercise it on any JVM:

```sh
javac -d /tmp/kl app/src/main/java/com/keyline/engine/*.java tools/Simulate.java
java -cp /tmp/kl Simulate app/src/main/assets/words.txt 0.4 3000   # tap noise σ=0.4 keys
```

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
[Host Grotesk](https://github.com/Element-Type/HostGrotesk), the
variable release as is (82 KB): weight 400 for keys and suggestions, 350 for
the strip's letters, 600 for the best suggestion. Copyright 2023 The Host
Grotesk Project Authors, under the SIL Open Font License 1.1
(`HostGrotesk-OFL.txt` beside it, in `app/src/main/assets/fonts/`).
Characters it lacks (emoji, the star, ✓) come from the system fonts, and if it
can't be loaded the keyboard falls back to the system font.

## Word pairs

`app/src/main/assets/bigrams.txt` is built by `tools/build_bigrams.py` from the
English sentences of [Tatoeba](https://tatoeba.org), licensed
[CC BY 2.0 FR](https://creativecommons.org/licenses/by/2.0/fr/). Every 50th
sentence is held out to test with
(`java Simulate words.txt --sentences held_out.txt bigrams.txt`).

## Dictionary

`app/src/main/assets/words.txt` is built by `tools/build_dict.py` from
[FrequencyWords](https://github.com/hermitdave/FrequencyWords) `en_50k.txt`
(OpenSubtitles 2018, content licensed CC-BY-SA-4.0). The script rebuilds
contractions ("don't", "I'm") that the corpus splits apart. It also leaves out
21 common misspellings the subtitles carry ("untill", "realy", "wich"), so
autocorrect fixes them. These are typed
without the apostrophe.

That list is lower-case, so `tools/build_capitals.py` then gives proper nouns
their capitals from the Tatoeba sentences: a word written one capitalised way
(London, Monday, English, TV) at least 90% of the time away from a sentence
start becomes that form, 2,194 words in all. Words that are often common nouns
(may, will, bill, polish, turkey) stay lower-case. Rebuild `bigrams.txt` after
it, since that takes the dictionary's spelling. Typing a known word in another
case still counts as the same word.

The keyboard also learns capitals from you: a word of your own (or a rare one,
past about the 10,000 commonest) that you capitalise with shift away from a
sentence start is suggested with its capital from then on. Common words keep
their form, so writing "Will" as a name once doesn't capitalise "will".

## Not done yet

- Next-word prediction before the first tap, from the bigram counts.
- Insertions and omissions (an extra or missing tap). The decoder assumes one
  tap per letter.
- Languages other than English, a settings screen for tuning, and themes.
