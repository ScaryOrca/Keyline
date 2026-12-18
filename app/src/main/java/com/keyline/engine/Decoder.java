package com.keyline.engine;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Turns a sequence of imprecise taps into ranked words with Bayes' rule:
 *
 * <pre>
 *   P(word | taps, prev)  ∝  P(word | prev) · Π_i P(x_i | word[i])
 * </pre>
 *
 * Each tap is scored against every letter once, then every vocabulary word
 * whose length matches is scored by summing its letters' log likelihoods.
 * Longer words are scored the same way on their first letters, to offer
 * completions. A letter picked exactly (from the magnifier) is treated as
 * certain.
 *
 * Typing slips are forgiven once per word, at a cost ({@link #setEditPenalty}):
 * a word one letter longer than the taps, with one letter (not its last) never
 * tapped, and a word one letter shorter, with one ordinary tap extra. Each is
 * scored on its best alignment.
 *
 * A missed space is also forgiven ({@link #setSplitPenalty}): for 4 or more taps,
 * every split into two words is tried ("ofthe" as "of the"), the second word in
 * the context of the first.
 */
public final class Decoder {
    public static final int MAX_TAPS = 24;
    /** Log prior of a string that is not in the vocabulary. */
    private static final double OOV_LOG_PRIOR = -18;
    /** Log likelihood of an exact tap for any letter but the one picked. */
    private static final float EXACT_MISS = -40f;
    /** How many letters past the taps a completion may run. */
    private static final int MAX_COMPLETION_EXTRA = 8;
    private static final int MIN_TAPS_FOR_COMPLETION = 2;
    /** Fewest taps before a slip (a skipped letter or an extra tap) is considered. */
    private static final int MIN_TAPS_FOR_EDIT = 3;
    /** Default log cost of a slip: rare, so it wins only on clearly better evidence. */
    public static final double DEFAULT_EDIT_PENALTY = -6.0;
    /** Fewest taps for trying two words in one (a missed space). */
    private static final int MIN_TAPS_FOR_SPLIT = 4;
    /** Default log cost of a missed space. */
    public static final double DEFAULT_SPLIT_PENALTY = -4.0;
    /** Candidates kept for each part of each split, before scoring the pairs. */
    private static final int SPLIT_FIRSTS = 2, SPLIT_SECONDS = 3;

    public static final class Tap {
        public final float x;
        /** Letter index the user picked exactly, or -1 for an ordinary tap. */
        public final int exact;
        /**
         * A key pressed on the full keyboard: {@link #exact} is the key, but the
         * keys around it (on the QWERTY grid) are possible slips, and it may be an
         * extra tap.
         */
        public final boolean near;

        public Tap(float x, int exact) {
            this(x, exact, false);
        }

        private Tap(float x, int exact, boolean near) {
            this.x = x;
            this.exact = exact;
            this.near = near;
        }

        /** A key pressed on the full keyboard, which may have been a neighbour. */
        public static Tap key(int letter) {
            return new Tap(Layout.x(letter), letter, true);
        }

        public static Tap at(float x) {
            return new Tap(x, -1);
        }

        public static Tap exactly(int letter) {
            return new Tap(Layout.x(letter), letter);
        }

        public boolean isExact() {
            return exact >= 0;
        }
    }

    public static final class Candidate {
        public static final int WORD = 0;
        public static final int COMPLETION = 1;
        /** The most likely letter for each tap, not in the vocabulary. */
        public static final int LITERAL = 2;
        /** Two words, for taps that missed the space between them; the word has a space in it. */
        public static final int SPLIT = 3;

        public final String word;
        public final double score;
        public final int kind;

        Candidate(String word, double score, int kind) {
            this.word = word;
            this.score = score;
            this.kind = kind;
        }

        @Override
        public String toString() {
            return word + String.format(java.util.Locale.ROOT, "(%.2f)", score);
        }
    }

    public static final class Result {
        /** Whole-word interpretations of the taps, best first, the literal string among them. */
        public final List<Candidate> words;
        /** Longer words that begin with an interpretation of the taps, best first. */
        public final List<Candidate> completions;
        /** The most likely letter for each tap. */
        public final String literal;

        Result(List<Candidate> words, List<Candidate> completions, String literal) {
            this.words = words;
            this.completions = completions;
            this.literal = literal;
        }

        public Candidate best() {
            return words.isEmpty() ? null : words.get(0);
        }

        static final Result EMPTY = new Result(Collections.emptyList(), Collections.emptyList(), "");
    }

    private final LanguageModel lm;
    private final TouchModel touch;
    private double editPenalty = DEFAULT_EDIT_PENALTY;
    private double splitPenalty = DEFAULT_SPLIT_PENALTY;

    public Decoder(LanguageModel lm, TouchModel touch) {
        this.lm = lm;
        this.touch = touch;
    }

    public LanguageModel languageModel() {
        return lm;
    }

    public TouchModel touchModel() {
        return touch;
    }

    /** Log cost of a missed space; negative infinity turns splitting off. */
    public void setSplitPenalty(double penalty) {
        splitPenalty = penalty;
    }

    /**
     * Log likelihood of pressing key {@code [i]} when meaning letter {@code [j]}, on
     * the full keyboard's QWERTY grid: falling off with the square of the distance
     * in keys, so a neighbour costs about 3 and two keys away about 12.
     */
    private static final float[][] NEAR = new float[Layout.LETTERS][Layout.LETTERS];
    /** Spread of a key press on the full keyboard, in keys. */
    private static final float KEY_SIGMA = 0.4f;
    /**
     * Log costs, on the full keyboard, of a skipped letter or extra tap, and of two
     * letters typed the other way round. Tuned on held-out sentences with typos made
     * in each way: this balance fixes about 92% of neighbour slips and swaps, 95% of
     * extra or doubled letters and 72% of skipped ones.
     */
    private static final double KEY_EDIT = -4.5, KEY_SWAP = -3.5;

    static {
        String[] rows = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
        float[] indent = {0f, 0.5f, 1.5f};
        float[] kx = new float[Layout.LETTERS], ky = new float[Layout.LETTERS];
        for (int r = 0; r < rows.length; r++) {
            for (int i = 0; i < rows[r].length(); i++) {
                int l = rows[r].charAt(i) - 'a';
                kx[l] = indent[r] + i;
                ky[l] = r;
            }
        }
        for (int i = 0; i < Layout.LETTERS; i++) {
            for (int j = 0; j < Layout.LETTERS; j++) {
                float dx = kx[i] - kx[j], dy = ky[i] - ky[j];
                float ll = -(dx * dx + dy * dy) / (2 * KEY_SIGMA * KEY_SIGMA);
                NEAR[i][j] = Math.max(EXACT_MISS, ll);
            }
        }
    }

    /**
     * What space should type instead of the letters pressed, for autocorrect on the
     * full keyboard: the best whole word, if the letters aren't a word themselves
     * and it's likelier than them as typed. Null to keep them.
     */
    public static Candidate autocorrection(Result r) {
        Candidate literal = null, word = null;
        for (Candidate c : r.words) {
            if (c.kind == Candidate.LITERAL) {
                if (literal == null) literal = c;
            } else if (word == null && (c.kind == Candidate.WORD || c.kind == Candidate.SPLIT)) {
                word = c;
            }
        }
        // No literal candidate means the letters are a word: keep them.
        if (literal == null || word == null || !literal.word.equals(r.literal)) return null;
        if (r.literal.length() < 2) return null; // "u" or "x" is meant as typed
        return word.score > literal.score ? word : null;
    }

    /** Log cost of one skipped letter or extra tap; negative infinity turns slips off. */
    public void setEditPenalty(double penalty) {
        editPenalty = penalty;
    }

    public Result decode(List<Tap> taps, String prevWord, int maxWords, int maxCompletions) {
        int n = taps.size();
        if (n == 0) return Result.EMPTY;

        float[][] table = new float[n][Layout.LETTERS];
        StringBuilder literal = new StringBuilder(n);
        double literalScore = OOV_LOG_PRIOR;
        float lowestBest = Float.MAX_VALUE; // the weakest tap's best letter, for the extra-tap bound
        boolean[] droppable = new boolean[n];
        float[] bestOf = new float[n]; // each tap's best letter score, for the split bounds
        for (int i = 0; i < n; i++) {
            Tap t = taps.get(i);
            float[] row = table[i];
            if (t.near) {
                System.arraycopy(NEAR[t.exact], 0, row, 0, Layout.LETTERS);
            } else if (t.isExact()) {
                java.util.Arrays.fill(row, EXACT_MISS);
                row[t.exact] = 0f;
            } else {
                touch.logLikelihoods(t.x, row);
            }
            int best = 0;
            for (int l = 1; l < Layout.LETTERS; l++) if (row[l] > row[best]) best = l;
            literal.append((char) ('a' + best));
            literalScore += row[best];
            bestOf[i] = row[best];
            droppable[i] = !t.isExact() || t.near; // a letter picked on purpose is never a slip
            if (droppable[i]) lowestBest = Math.min(lowestBest, row[best]);
        }
        boolean edits = n >= MIN_TAPS_FOR_EDIT && editPenalty > Double.NEGATIVE_INFINITY;
        boolean keys = true; // all from the full keyboard's keys: swaps and a missed last letter too
        for (Tap t : taps) keys &= t.near;
        double editPenalty = keys ? KEY_EDIT : this.editPenalty;

        // No word can score more likelihood than the best letter for every tap.
        double maxLikelihood = literalScore - OOV_LOG_PRIOR;
        // Nor, with one tap left out, more than that less the weakest tap that can go.
        double maxWithoutOne = lowestBest == Float.MAX_VALUE ? Double.NEGATIVE_INFINITY
                : maxLikelihood - lowestBest;

        LanguageModel.Context ctx = lm.context(prevWord);
        Map<Integer, Double> seen = ctx.seen;
        double unseen = ctx.rest;

        // Splits: firsts[k] are words for taps 0..k-1, seconds[k] words for taps k..n-1.
        boolean split = n >= MIN_TAPS_FOR_SPLIT && splitPenalty > Double.NEGATIVE_INFINITY;
        TopK[] firsts = new TopK[split ? n : 0], seconds = new TopK[split ? n : 0];
        double[] upTo = new double[n + 1]; // the most likelihood taps 0..k-1 can give
        for (int i = 0; i < n; i++) upTo[i + 1] = upTo[i] + bestOf[i];
        for (int k = 1; k < firsts.length; k++) {
            firsts[k] = new TopK(SPLIT_FIRSTS);
            seconds[k] = new TopK(SPLIT_SECONDS);
        }

        TopK words = new TopK(maxWords);
        TopK completions = new TopK(n >= MIN_TAPS_FOR_COMPLETION && n < MAX_TAPS ? maxCompletions : 0);
        int size = lm.size();
        for (int w = 0; w < size; w++) {
            if (lm.isBlocked(w)) continue;
            byte[] key = lm.key(w);
            int len = key.length;
            if (split && len < n && (len > 1 || isOneLetterWord(lm.word(w)))) {
                // As the first word (in context), and as the second (with its own prior
                // here, replaced by its prior after the first once the pairs are formed).
                Double first = seen.isEmpty() ? null : seen.get(w);
                double fp = first != null ? first : lm.logPrior(w) + unseen;
                if (firsts[len].wouldAccept(fp + upTo[len])) {
                    double s1 = fp;
                    for (int i = 0; i < len; i++) s1 += table[i][key[i]];
                    firsts[len].offer(w, s1);
                }
                int k = n - len;
                double sp = lm.logPrior(w);
                if (seconds[k].wouldAccept(sp + upTo[n] - upTo[k])) {
                    double s2 = sp;
                    for (int i = 0; i < len; i++) s2 += table[k + i][key[i]];
                    seconds[k].offer(w, s2); // its own prior for now; the pair's context replaces it
                }
            }
            boolean extraTap = edits && len == n - 1;
            if ((len < n && !extraTap) || len > n + MAX_COMPLETION_EXTRA) continue;
            boolean skipped = edits && len == n + 1;
            boolean lastSkipped = skipped && keys;

            Double known = seen.isEmpty() ? null : seen.get(w);
            double prior = known != null ? known : lm.logPrior(w) + unseen;
            if (extraTap) {
                if (words.wouldAccept(prior + editPenalty + maxWithoutOne)) {
                    words.offer(w, prior + editPenalty + withExtraTap(table, key, droppable));
                }
                continue;
            }
            if (skipped && words.wouldAccept(prior + editPenalty + maxLikelihood)) {
                words.offer(w, prior + editPenalty + withSkippedLetter(table, key, lastSkipped));
            }
            TopK target = len == n ? words : completions;
            if (target.capacity == 0) continue;
            if (!target.wouldAccept(prior + maxLikelihood)) continue;
            double s = prior;
            for (int i = 0; i < n; i++) s += table[i][key[i]];
            if (keys && edits && len == n) s = Math.max(s, prior + KEY_SWAP + withSwap(table, key));
            target.offer(w, s);
        }

        List<Candidate> wordList = words.toCandidates(lm, Candidate.WORD);
        if (split) addSplits(wordList, firsts, seconds, maxWords);
        List<Candidate> completionList = completions.toCandidates(lm, Candidate.COMPLETION);
        String lit = literal.toString();
        int litIndex = lm.find(lit);
        if (!containsIgnoreCase(wordList, lit) && (litIndex < 0 || lm.isBlocked(litIndex))) {
            // Always offer the literal string, in its place by score.
            Candidate c = new Candidate(lit, literalScore + unseen, Candidate.LITERAL);
            int at = 0;
            while (at < wordList.size() && wordList.get(at).score >= c.score) at++;
            if (at == wordList.size() || wordList.size() < maxWords) {
                wordList.add(at, c);
            } else {
                wordList.set(wordList.size() - 1, c);
                wordList.sort((a, b) -> Double.compare(b.score, a.score));
            }
        }
        return new Result(wordList, completionList, lit);
    }

    /**
     * The best score of {@code key} (one letter longer than the taps) with one of its
     * letters, any but the last, not tapped: taps before it match the letters
     * before it, and taps after it the letters after it.
     */
    private static double withSkippedLetter(float[][] table, byte[] key, boolean last) {
        int n = table.length;
        double[] after = new double[n + 1]; // after[j]: taps j.. matched to letters j+1..
        for (int i = n - 1; i >= 0; i--) after[i] = after[i + 1] + table[i][key[i + 1]];
        double best = Double.NEGATIVE_INFINITY, before = 0;
        for (int j = 0; j < n; j++) { // letter j skipped
            best = Math.max(best, before + after[j]);
            before += table[j][key[j]];
        }
        return last ? Math.max(best, before) : best;
    }

    /** The best score of {@code key} with two neighbouring taps the other way round. */
    private static double withSwap(float[][] table, byte[] key) {
        int n = table.length;
        double all = 0;
        for (int i = 0; i < n; i++) all += table[i][key[i]];
        double best = Double.NEGATIVE_INFINITY;
        for (int i = 0; i + 1 < n; i++) {
            if (key[i] == key[i + 1]) continue;
            best = Math.max(best, all - table[i][key[i]] - table[i + 1][key[i + 1]]
                    + table[i][key[i + 1]] + table[i + 1][key[i]]);
        }
        return best;
    }

    /**
     * The best score of {@code key} (one letter shorter than the taps) with one
     * ordinary tap left out as a slip.
     */
    private static double withExtraTap(float[][] table, byte[] key, boolean[] droppable) {
        int n = table.length;
        double[] after = new double[n + 1]; // after[j]: taps j.. matched to letters j-1..
        for (int i = n - 1; i >= 1; i--) after[i] = after[i + 1] + table[i][key[i - 1]];
        double best = Double.NEGATIVE_INFINITY, before = 0;
        for (int j = 0; j < n; j++) { // tap j left out
            if (droppable[j]) best = Math.max(best, before + after[j + 1]);
            if (j < n - 1) before += table[j][key[j]];
        }
        return best;
    }

    /** Only "a" and "I" stand as one-letter words; the dictionary's other single letters don't. */
    private static boolean isOneLetterWord(String w) {
        return w.equals("a") || w.equals("I");
    }

    /**
     * Pairs each split's best first words with its best second words, scores the
     * second in the context of the first, charges the missed space, and puts the
     * best pairs into {@code list} where their scores place them.
     */
    private void addSplits(List<Candidate> list, TopK[] firsts, TopK[] seconds, int max) {
        List<Candidate> pairs = new ArrayList<>();
        for (int k = 1; k < firsts.length; k++) {
            for (int a = 0; a < firsts[k].count; a++) {
                String first = lm.word(firsts[k].ids[a]);
                LanguageModel.Context after = lm.context(first);
                for (int b = 0; b < seconds[k].count; b++) {
                    int w = seconds[k].ids[b];
                    Double known = after.seen.get(w);
                    double prior = known != null ? known : lm.logPrior(w) + after.rest;
                    double score = firsts[k].scores[a] + seconds[k].scores[b] - lm.logPrior(w) + prior
                            + splitPenalty;
                    pairs.add(new Candidate(first + " " + lm.word(w), score, Candidate.SPLIT));
                }
            }
        }
        pairs.sort((x, y) -> Double.compare(y.score, x.score));
        for (int i = 0; i < Math.min(2, pairs.size()); i++) {
            Candidate c = pairs.get(i);
            int at = 0;
            while (at < list.size() && list.get(at).score >= c.score) at++;
            if (at >= max) break;
            list.add(at, c);
            if (list.size() > max) list.remove(list.size() - 1);
        }
    }

    private static boolean containsIgnoreCase(List<Candidate> list, String w) {
        for (Candidate c : list) if (c.word.equalsIgnoreCase(w)) return true;
        return false;
    }

    /** A small best-k list of (word index, score), best first. */
    private static final class TopK {
        final int capacity;
        final int[] ids;
        final double[] scores;
        int count;
        TopK(int capacity) {
            this.capacity = capacity;
            this.ids = new int[capacity];
            this.scores = new double[capacity];
        }

        /** Whether a word whose score can be at most {@code bound} could still make the list. */
        boolean wouldAccept(double bound) {
            return count < capacity || bound > scores[count - 1];
        }

        void offer(int id, double score) {
            if (count == capacity && score <= scores[count - 1]) return;
            int at = count == capacity ? count - 1 : count++;
            while (at > 0 && scores[at - 1] < score) {
                ids[at] = ids[at - 1];
                scores[at] = scores[at - 1];
                at--;
            }
            ids[at] = id;
            scores[at] = score;
        }

        List<Candidate> toCandidates(LanguageModel lm, int kind) {
            ArrayList<Candidate> out = new ArrayList<>(count + 1);
            for (int i = 0; i < count; i++) out.add(new Candidate(lm.word(ids[i]), scores[i], kind));
            return out;
        }
    }
}
