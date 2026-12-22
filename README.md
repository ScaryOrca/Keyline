<p align="center">
  <img src="docs/images/icon.svg" width="112" alt="">
</p>

<h1 align="center">Keyline</h1>

<p align="center">A one-line keyboard for Android.</p>

<p align="center">
  <a href="https://github.com/ScaryOrca/Keyline/releases/latest"><img src="https://img.shields.io/github/v/release/ScaryOrca/Keyline?label=release&amp;color=blue" alt="Latest release"></a>
  <a href="https://github.com/ScaryOrca/Keyline/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/ScaryOrca/Keyline/build.yml?branch=main&amp;label=build%20and%20tests" alt="Build and tests"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-blue" alt="Android 8.0 or newer">
  <a href="LICENSE"><img src="https://img.shields.io/github/license/ScaryOrca/Keyline?label=license&amp;color=blue" alt="MIT license"></a>
</p>

<p align="center">
  <img src="docs/images/strip.png" width="588" alt="The Keyline strip: a suggestion bar with weather boxed, above all 26 letters on one line with seven tap marks below them">
</p>

Keyline puts every letter on a single strip, in QWERTY order: 26, and ñ in Spanish. You tap roughly
where each letter is, and it works out which word you meant. In the picture, the
seven taps land nearest to `sxwgnxr`, and the suggestion is "weather".

The idea comes from Minuum, a one-line keyboard from the 2010s.

## Features

- A strip that takes up a fraction of the space of a full keyboard, with a
  compact mode that drops the bottom row as well
- Swipes for space, deleting words, enter, numbers and the full keyboard
- A full QWERTY keyboard one swipe away, with autocorrect, symbols, accents and
  cursor control
- Next-word suggestions, and learning from the words you use and how you aim
- Text shortcuts, such as "omw" for "on my way"
- Emoji with search and skin tones
- Clipboard history with pinned items, and an option to take tracking out of links
- Logins from your password manager in the suggestion bar, on Android 11 or newer
- No internet permission: what it learns stays on the phone unless you export it,
  and nothing is learned in password fields or incognito tabs
- English and Spanish, each with its own learned words
- Export and import, to move to another phone

[Using Keyline](docs/using-keyline.md) covers every gesture and setting.

## Installing

Keyline needs Android 8.0 or newer. Download the APK from the
[latest release](https://github.com/ScaryOrca/Keyline/releases/latest) and open it
on your phone, or add Keyline to [Obtainium](https://obtainium.imranr.dev), which
also installs updates:

<a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/ScaryOrca/Keyline"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/main/assets/graphics/badge_obtainium.png" height="54" alt="Get it on Obtainium"></a>

Then open Keyline from the launcher and follow its two steps.

### Building from source

You need JDK 17 or newer and the Android SDK (platform 36).

```sh
git clone https://github.com/ScaryOrca/Keyline.git
cd Keyline
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Opening the folder in Android Studio works too. A debug build and a release can't
replace each other: export first, uninstall one, then install the other and import.

## How it works

Each tap is a position along the strip. For a word `w` and taps `x1..xn`, Bayes'
rule gives

```
P(w | taps, previous word) ∝ P(w | previous word) · Π P(x_i | w_i)
```

The first part comes from a dictionary of about 45,000 words, common word pairs and
your own typing. The second is a bell curve around each letter, which adjusts to where your
taps tend to land. Every word of a suitable length is scored, allowing for one
missed or extra letter, or a missed space.

[How Keyline works](docs/how-it-works.md) has the details, the measurements, and
how the word lists are built.

## Development

```sh
./gradlew test    # unit tests, and the keyboard itself run in Robolectric
./gradlew -q simulate --args="app/src/main/assets/words.txt 0.4 3000"
```

The second command runs a simulated typist: here, 3,000 words with tap
noise of 0.4 of a key (one standard deviation).

| Path | Contents |
|---|---|
| `app/src/main/kotlin/com/keyline/engine` | Decoder, language model and touch model, with no Android code |
| `app/src/main/kotlin/com/keyline/ime` | The keyboard and the settings screens |
| `tools` | The simulator, and the scripts that build the word lists and emoji data |

[Releasing](docs/releasing.md) covers the signing key and making a release.

## License

The code is under the [MIT license](LICENSE). The bundled data, font and library
keep their own licenses:

| What | Source | License |
|---|---|---|
| Word list (`words.txt`) | [FrequencyWords](https://github.com/hermitdave/FrequencyWords), from OpenSubtitles 2018; changed as described in [How Keyline works](docs/how-it-works.md#dictionary) | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) |
| How common names are (in `words.txt`) | [wordfreq](https://github.com/rspeer/wordfreq) by Robyn Speer; the names themselves are from [Wikidata](https://www.wikidata.org) (CC0) and added by hand | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) |
| Word pairs (`bigrams.txt`) and capitals | [Tatoeba](https://tatoeba.org) | [CC BY 2.0 FR](https://creativecommons.org/licenses/by/2.0/fr/) |
| Spanish word list (`es/words.txt`) | [FrequencyWords](https://github.com/hermitdave/FrequencyWords), from OpenSubtitles 2018; changed as described in [How Keyline works](docs/how-it-works.md#spanish) | [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) |
| Spanish word pairs, capitals and sentence ends (`es/bigrams.txt`, `es/ends.txt`) | [Tatoeba](https://tatoeba.org) | [CC BY 2.0 FR](https://creativecommons.org/licenses/by/2.0/fr/) |
| Emoji lists, names and keywords (`emoji*.txt`) | [Unicode](https://unicode.org/Public/emoji/latest/) and [CLDR](https://github.com/unicode-org/cldr-json) | [Unicode License v3](https://www.unicode.org/license.txt) |
| AndroidX Autofill | [Android Open Source Project](https://developer.android.com/jetpack/androidx/releases/autofill) | [Apache 2.0](https://www.apache.org/licenses/LICENSE-2.0) |
| Host Grotesk | [The Host Grotesk Project Authors](https://github.com/Element-Type/HostGrotesk) | [SIL OFL 1.1](app/src/main/assets/fonts/HostGrotesk-OFL.txt) |
