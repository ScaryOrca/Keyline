package com.keyline.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

public class DecoderTest {
    private LanguageModel lm;
    private TouchModel touch;
    private Decoder decoder;

    @Before
    public void setUp() throws IOException {
        lm = new LanguageModel();
        File words = new File("src/main/assets/words.txt");
        if (!words.exists()) words = new File("app/src/main/assets/words.txt");
        try (FileReader r = new FileReader(words)) {
            lm.loadBase(r);
        }
        touch = new TouchModel();
        decoder = new Decoder(lm, touch);
    }

    /** Taps on the centre of each letter of {@code word}, offset by {@code shift} key widths. */
    private static List<Decoder.Tap> tapsFor(String word, float shift) {
        List<Decoder.Tap> taps = new ArrayList<>();
        for (byte l : LanguageModel.keyOf(word)) taps.add(Decoder.Tap.at(Layout.x(l) + shift));
        return taps;
    }

    private String best(List<Decoder.Tap> taps, String prev) {
        return decoder.decode(taps, prev, 3, 2).best().word;
    }

    /** Whether {@code w} is among the decoder's first three whole-word choices. */
    private boolean inTopThree(List<Decoder.Tap> taps, String w) {
        List<Decoder.Candidate> words = decoder.decode(taps, null, 3, 2).words;
        for (Decoder.Candidate c : words) if (c.word.equals(w)) return true;
        return false;
    }

    @Test
    public void forgivesASkippedLetter() {
        // "peple" and "becuse": one letter never tapped.
        assertTrue(inTopThree(tapsFor("peple", 0f), "people"));
        assertTrue(inTopThree(tapsFor("becuse", 0f), "because"));
    }

    @Test
    public void forgivesAnExtraTap() {
        // "keyboarrd" and "theree": one tap too many.
        assertTrue(inTopThree(tapsFor("keyboarrd", 0f), "keyboard"));
        assertTrue(inTopThree(tapsFor("theree", 0f), "there"));
    }

    @Test
    public void exactLettersAreNeverDroppedAsSlips() {
        // Four exact letters spelling "xthe" must not become "the" by dropping the x.
        List<Decoder.Tap> taps = new ArrayList<>();
        for (char ch : "xthe".toCharArray()) taps.add(Decoder.Tap.exactly(ch - 'a'));
        assertEquals("xthe", best(taps, null));
    }

    @Test
    public void forgottenWordsAreNotSuggestedUntilWrittenAgain() {
        assertEquals("the", best(tapsFor("the", 0f), null));
        assertTrue(lm.forget("the"));
        assertNotEquals("the", best(tapsFor("the", 0f), null));
        // Kept forgotten through a save and load.
        StringWriter out = new StringWriter();
        try {
            lm.writeUserData(out);
            LanguageModel fresh = new LanguageModel();
            File words = new File("src/main/assets/words.txt");
            if (!words.exists()) words = new File("app/src/main/assets/words.txt");
            try (FileReader r = new FileReader(words)) {
                fresh.loadBase(r);
            }
            fresh.readUserData(new StringReader(out.toString()));
            assertTrue(fresh.isBlocked(fresh.find("the")));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        // Written again on purpose, it comes back.
        lm.learn("the", null);
        assertEquals("the", best(tapsFor("the", 0f), null));
    }

    private void loadPairs() throws IOException {
        File pairs = new File("src/main/assets/bigrams.txt");
        if (!pairs.exists()) pairs = new File("app/src/main/assets/bigrams.txt");
        try (FileReader r = new FileReader(pairs)) {
            lm.loadBigrams(r);
        }
    }

    @Test
    public void predictsLikelyNextWords() throws IOException {
        loadPairs();
        assertTrue(lm.predict("want", 3).contains("to"));
        assertTrue(lm.predict("thank", 3).contains("you"));
        assertTrue(lm.predict("qzxv", 3).isEmpty()); // unknown: no guesses
    }

    @Test
    public void corpusPairsHelpDecoding() throws IOException {
        loadPairs();
        // After "new", taps on "york" read as york.
        assertEquals("York", best(tapsFor("york", 0f), "new"));
    }

    @Test
    public void missedSpaceGivesTwoWords() throws IOException {
        loadPairs();
        assertTrue(inTopThree(tapsFor("ofthe", 0f), "of the"));
        assertTrue(inTopThree(tapsFor("iwant", 0f), "I want"));
        // A real long word is left alone.
        for (String w : new String[]{"keyboard", "because", "something", "another"}) {
            assertEquals(w, best(tapsFor(w, 0f), null));
        }
    }

    @Test
    public void layoutKeepsQwertyOrder() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Layout.LETTERS; i++) sb.append((char) ('a' + Layout.atRank(i)));
        assertEquals("qazwsxedcrfvtgbyhnujmikolp", sb.toString());
    }

    @Test
    public void centredTapsGiveCommonWords() {
        for (String w : new String[]{"the", "and", "you", "hello", "people", "because", "keyboard"}) {
            assertEquals(w, best(tapsFor(w, 0f), null));
        }
    }

    @Test
    public void contractionsNeedNoApostrophe() {
        assertEquals("don't", best(tapsFor("dont", 0f), null));
        assertEquals("I'm", best(tapsFor("im", 0f), null));
    }

    @Test
    public void exactLettersSpellUnknownWords() {
        List<Decoder.Tap> taps = new ArrayList<>();
        for (char c : "zxqv".toCharArray()) taps.add(Decoder.Tap.exactly(c - 'a'));
        Decoder.Result r = decoder.decode(taps, null, 3, 2);
        assertEquals("zxqv", r.best().word);
        assertEquals(Decoder.Candidate.LITERAL, r.best().kind);
    }

    @Test
    public void literalIsAlwaysOffered() {
        Decoder.Result r = decoder.decode(tapsFor("the", 0f), null, 3, 2);
        boolean found = false;
        for (Decoder.Candidate c : r.words) found |= c.word.equals(r.literal);
        assertTrue(found);
    }

    @Test
    public void completionsExtendTheTaps() {
        Decoder.Result r = decoder.decode(tapsFor("peop", 0f), null, 3, 2);
        assertEquals("people", r.completions.get(0).word);
    }

    @Test
    public void learnsNewWordsAndUnlearns() {
        // Slightly off-centre taps for an unknown word read as a common word...
        List<Decoder.Tap> taps = tapsFor("zorb", 0.1f);
        assertNotEquals("zorb", best(taps, null));
        // ...until the user has written it a few times.
        for (int i = 0; i < 3; i++) lm.learn("zorb", null);
        Decoder.Result r = decoder.decode(taps, null, 3, 2);
        assertEquals("zorb", r.best().word);
        assertEquals(Decoder.Candidate.WORD, r.best().kind);
        for (int i = 0; i < 3; i++) lm.unlearn("zorb", null);
        assertNotEquals("zorb", best(taps, null));
    }

    @Test
    public void previousWordChangesTheChoice() {
        // "york" and "took" share taps closely enough that context decides.
        List<Decoder.Tap> taps = tapsFor("york", 0f);
        for (int i = 0; i < 5; i++) lm.learn("york", "new");
        assertEquals("York", best(taps, "new"));
        assertEquals("York", best(taps, "New"));
    }

    @Test
    public void touchModelLearnsAConsistentOffset() {
        Decoder.Result before = decoder.decode(tapsFor("hello", 0.45f), null, 3, 2);
        for (int i = 0; i < 1500; i++) {
            int l = i % Layout.LETTERS;
            touch.observe(Layout.x(l) + 0.45f, l);
        }
        assertEquals(0.45f, touch.mean(0) - Layout.x(0), 0.05f);
        assertEquals("hello", best(tapsFor("hello", 0.45f), null));
        assertTrue(before.words.size() > 0);
    }

    @Test
    public void userDataRoundTrips() throws IOException {
        lm.learn("keyline", "use");
        lm.learn("keyline", "use");
        StringWriter out = new StringWriter();
        lm.writeUserData(out);
        touch.observe(Layout.x(0) + 0.3f, 0);

        LanguageModel copy = new LanguageModel();
        try (FileReader r = new FileReader(new File("src/main/assets/words.txt").exists()
                ? "src/main/assets/words.txt" : "app/src/main/assets/words.txt")) {
            copy.loadBase(r);
        }
        copy.readUserData(new StringReader(out.toString()));
        assertTrue(copy.contains("keyline"));
        int use = copy.find("use");
        assertEquals(2, copy.followerTotal(use));

        TouchModel t2 = new TouchModel();
        t2.deserialize(touch.serialize());
        assertEquals(touch.mean(0), t2.mean(0), 1e-4f);
        assertEquals(touch.sigma(), t2.sigma(), 1e-4f);
    }

    @Test
    public void properNounsComeWithCapitals() {
        assertEquals("London", best(tapsFor("london", 0f), "in"));
        assertEquals("Monday", best(tapsFor("monday", 0f), "on"));
        // Written in lower case, it still counts as the same word.
        assertEquals("London", lm.canonical("london"));
        assertEquals(lm.find("London"), lm.find("london"));
        // Words that are often common nouns stay lower-case.
        assertEquals("may", lm.canonical("may"));
    }

    @Test
    public void namesTheUserCapitalizesKeepTheirCapitals() throws IOException {
        lm.learn("keyline", null);
        assertTrue(lm.setForm("Keyline"));
        assertEquals("Keyline", lm.canonical("keyline"));
        assertTrue(!lm.setForm("Will")); // a common word keeps its form

        StringWriter out = new StringWriter();
        lm.writeUserData(out);
        LanguageModel copy = new LanguageModel();
        try (FileReader r = new FileReader(new File("src/main/assets/words.txt").exists()
                ? "src/main/assets/words.txt" : "app/src/main/assets/words.txt")) {
            copy.loadBase(r);
        }
        copy.readUserData(new StringReader(out.toString()));
        assertEquals("Keyline", copy.canonical("keyline"));

        lm.clearUserData();
        assertEquals("keyline", lm.canonical("keyline"));
    }

    private static List<Decoder.Tap> keysFor(String typed) {
        List<Decoder.Tap> taps = new ArrayList<>();
        for (byte l : LanguageModel.keyOf(typed)) taps.add(Decoder.Tap.key(l));
        return taps;
    }

    private String corrected(String typed) {
        Decoder.Candidate c = Decoder.autocorrection(decoder.decode(keysFor(typed), null, 6, 4));
        return c == null ? typed : c.word;
    }

    @Test
    public void autocorrectFixesANeighbourKey() {
        assertEquals("hello", corrected("hwllo"));
        assertEquals("because", corrected("becausr"));
        assertEquals("people", corrected("peoplw"));
    }

    @Test
    public void autocorrectFixesSwappedMissedAndDoubledLetters() {
        assertEquals("the", corrected("teh"));
        assertEquals("because", corrected("becuase"));
        assertEquals("people", corrected("peopel"));
        assertEquals("because", corrected("becuse"));
        assertEquals("because", corrected("becaus"));
        assertEquals("until", corrected("untill"));
        assertEquals("tomorrow", corrected("tomorow"));
    }

    @Test
    public void autocorrectKeepsRealWords() {
        assertEquals("fir", corrected("fir"));
        assertEquals("the", corrected("the"));
        assertEquals("cat", corrected("cat"));
    }

    @Test
    public void autocorrectKeepsWhatIsFarFromAnyWord() {
        assertEquals("zqxv", corrected("zqxv"));
    }
}
