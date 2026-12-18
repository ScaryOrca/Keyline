package com.keyline.engine;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * P(word | previous word).
 *
 * A base unigram distribution from a frequency list is mixed with the user's
 * own word counts. Word pairs from a sentence corpus, then the user's own word
 * pairs, sit on top of that, each Dirichlet-smoothed toward the level below:
 *
 * <pre>
 *   P0(w)       = (1 - u) * Pbase(w) + u * c_user(w) / (N_user + k)
 *   P1(w | prev) = (b(prev, w) + (muB + r(prev)) * P0(w)) / (b(prev) + muB)
 *   P(w | prev)  = (c(prev, w) + mu * P1(w | prev)) / (c(prev) + mu)
 * </pre>
 *
 * where r(prev) is the part of prev's count in followers too rare to be listed.
 * With no pairs for {@code prev} at a level, that level passes the one below
 * through unchanged. See {@link Context} for using it.
 *
 * A word the user has forgotten ({@link #forget}) is blocked: never suggested,
 * dictionary word or not, until the user writes it again.
 */
public final class LanguageModel {
    private static final double USER_WEIGHT = 0.15;
    private static final double USER_PSEUDO_COUNT = 200;
    private static final double BIGRAM_MU = 3;
    /** Smoothing of the corpus word pairs toward P0; tuned on held-out sentences. */
    private static final double DEFAULT_BASE_BIGRAM_MU = 100;
    private static final double MIN_P = 1e-12;
    /** Stop learning new bigram contexts beyond this, to bound memory and storage. */
    private static final int MAX_BIGRAM_CONTEXTS = 20000;

    private String[] words = new String[0];
    private byte[][] keys = new byte[0][];
    private double[] baseP = new double[0];
    private int[] userCount = new int[0];
    private boolean[] blocked = new boolean[0];
    private float[] logP0 = new float[0];
    private int size;
    private long userTotal;

    private final HashMap<String, Integer> index = new HashMap<>();
    /** Every word by its lower-case form, so "london" finds "London". */
    private final HashMap<String, Integer> lowerIndex = new HashMap<>();
    /** Words whose capitals the user changed ({@link #setForm}), with their old form. */
    private final HashMap<Integer, String> formerForm = new HashMap<>();
    /** A base word at least this common keeps its form: the user's capitals are for rarer words. */
    private static final double MAX_P_FOR_NEW_FORM = 3.4e-6; // about the 10,000th word
    private final HashMap<Integer, HashMap<Integer, Integer>> bigrams = new HashMap<>();
    private final HashMap<Integer, Integer> bigramTotals = new HashMap<>();
    /** Corpus word pairs: for a word, the words that most often follow it, their counts, and its total. */
    private final HashMap<Integer, int[]> baseNext = new HashMap<>();
    private final HashMap<Integer, int[]> baseNextCount = new HashMap<>();
    private final HashMap<Integer, Integer> baseNextTotal = new HashMap<>();
    private double baseBigramMu = DEFAULT_BASE_BIGRAM_MU;

    /** Loads "word TAB count" lines, replacing nothing already loaded. */
    public void loadBase(Reader in) throws IOException {
        BufferedReader r = new BufferedReader(in);
        HashMap<String, Long> counts = new HashMap<>();
        java.util.ArrayList<String> order = new java.util.ArrayList<>();
        long total = 0;
        String line;
        while ((line = r.readLine()) != null) {
            int tab = line.indexOf('\t');
            if (tab <= 0) continue;
            String w = line.substring(0, tab);
            long c;
            try {
                c = Long.parseLong(line.substring(tab + 1).trim());
            } catch (NumberFormatException e) {
                continue;
            }
            if (keyOf(w) == null || c <= 0) continue;
            if (!counts.containsKey(w)) order.add(w);
            counts.merge(w, c, Long::sum);
            total += c;
        }
        if (total == 0) return;
        for (String w : order) {
            Integer existing = index.get(w);
            double p = counts.get(w) / (double) total;
            if (existing != null) baseP[existing] = p;
            else add(w, p);
        }
        recompute();
    }

    /**
     * Loads corpus word pairs: "prev TAB total TAB next TAB count ..." lines (from
     * tools/build_bigrams.py). Words not in the vocabulary are skipped; call after
     * {@link #loadBase}.
     */
    public void loadBigrams(Reader in) throws IOException {
        BufferedReader r = new BufferedReader(in);
        String line;
        while ((line = r.readLine()) != null) {
            String[] p = line.split("\t");
            if (p.length < 4) continue;
            int prev = find(p[0]);
            if (prev < 0) continue;
            int total;
            try {
                total = Integer.parseInt(p[1]);
            } catch (NumberFormatException e) {
                continue;
            }
            int[] next = new int[(p.length - 2) / 2];
            int[] count = new int[next.length];
            int n = 0;
            for (int i = 2; i + 1 < p.length; i += 2) {
                int w = find(p[i]);
                if (w < 0) continue;
                try {
                    count[n] = Integer.parseInt(p[i + 1]);
                } catch (NumberFormatException e) {
                    continue;
                }
                next[n++] = w;
            }
            if (n == 0 || total <= 0) continue;
            baseNext.put(prev, Arrays.copyOf(next, n));
            baseNextCount.put(prev, Arrays.copyOf(count, n));
            baseNextTotal.put(prev, total);
        }
    }

    /** For tuning: smoothing of corpus pairs toward P0; 0 or less ignores them. */
    public void setBaseBigramMu(double mu) {
        baseBigramMu = mu;
    }

    /**
     * log P(w | prev) for every word, cheaply: words seen after {@code prev} (in
     * the corpus or by the user) have their own value; every other word is its
     * context-free prior shifted by {@link #rest}.
     */
    public static final class Context {
        /** log P(w | prev) for words seen after prev. */
        public final HashMap<Integer, Double> seen;
        /** log P(w | prev) - log P0(w), for words never seen after prev. */
        public final double rest;

        Context(HashMap<Integer, Double> seen, double rest) {
            this.seen = seen;
            this.rest = rest;
        }
    }

    private static final Context NO_CONTEXT = new Context(new HashMap<>(), 0);

    /** The distribution of the word after {@code prev} (null or unknown: no context). */
    public Context context(String prev) {
        int p = find(prev);
        if (p < 0) return NO_CONTEXT;
        int[] next = baseBigramMu > 0 ? baseNext.get(p) : null;
        HashMap<Integer, Integer> user = bigrams.get(p);
        if (next == null && user == null) return NO_CONTEXT;

        // Level 1: corpus pairs over P0.
        HashMap<Integer, Double> p1 = new HashMap<>();
        double rest1 = 1;
        if (next != null) {
            int[] count = baseNextCount.get(p);
            double total = baseNextTotal.get(p);
            double denom = total + baseBigramMu;
            // Only the commonest followers are listed; the count left over is spread
            // over all words like P0, as the smoothing is.
            double listed = 0;
            for (int c : count) listed += c;
            rest1 = (baseBigramMu + Math.max(0, total - listed)) / denom;
            for (int i = 0; i < next.length; i++) {
                p1.put(next[i], count[i] / denom + rest1 * Math.exp(logP0[next[i]]));
            }
        }
        // Level 2: the user's pairs over level 1.
        HashMap<Integer, Double> seen = new HashMap<>();
        double rest = rest1;
        if (user != null) {
            double denom = bigramTotals.get(p) + BIGRAM_MU;
            rest = rest1 * BIGRAM_MU / denom;
            for (Map.Entry<Integer, Double> e : p1.entrySet()) {
                Integer c = user.get(e.getKey());
                seen.put(e.getKey(), Math.log(((c == null ? 0 : c) + BIGRAM_MU * e.getValue()) / denom));
            }
            for (Map.Entry<Integer, Integer> e : user.entrySet()) {
                if (seen.containsKey(e.getKey())) continue;
                double below = rest1 * Math.exp(logP0[e.getKey()]);
                seen.put(e.getKey(), Math.log((e.getValue() + BIGRAM_MU * below) / denom));
            }
        } else {
            for (Map.Entry<Integer, Double> e : p1.entrySet()) seen.put(e.getKey(), Math.log(e.getValue()));
        }
        return new Context(seen, Math.log(rest));
    }

    /**
     * The words most likely to follow {@code prev}, best first, at most {@code k}:
     * only words actually seen after it, never forgotten ones.
     */
    public java.util.List<String> predict(String prev, int k) {
        Context ctx = context(prev);
        java.util.List<Map.Entry<Integer, Double>> all = new java.util.ArrayList<>(ctx.seen.entrySet());
        all.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        java.util.List<String> out = new java.util.ArrayList<>();
        for (Map.Entry<Integer, Double> e : all) {
            if (out.size() >= k) break;
            if (!blocked[e.getKey()]) out.add(words[e.getKey()]);
        }
        return out;
    }

    public int size() {
        return size;
    }

    public String word(int i) {
        return words[i];
    }

    /** The word's letters as indices 0-25; punctuation such as apostrophes is skipped. */
    public byte[] key(int i) {
        return keys[i];
    }

    public boolean contains(String w) {
        return index.containsKey(w);
    }

    /** Index of a word, as written or else in any case ("london" for London); -1 if unknown. */
    public int find(String w) {
        if (w == null || w.isEmpty()) return -1;
        Integer i = index.get(w);
        if (i == null) i = lowerIndex.get(w.toLowerCase(Locale.ROOT));
        return i == null ? -1 : i;
    }

    /**
     * Gives a word new capitals ("keyline" to "Keyline"), because the user wrote
     * it so mid-sentence. Only for words of their own, or rare ones: a common
     * word keeps its form. Returns whether it changed.
     */
    public boolean setForm(String form) {
        int i = find(form);
        if (i < 0 || words[i].equals(form) || baseP[i] >= MAX_P_FOR_NEW_FORM) return false;
        rename(i, form);
        return true;
    }

    private void rename(int i, String form) {
        formerForm.putIfAbsent(i, words[i]);
        index.remove(words[i]);
        words[i] = form;
        index.put(form, i);
    }

    /** Whether the user has forgotten this word: it is not to be suggested. */
    public boolean isBlocked(int i) {
        return blocked[i];
    }

    /**
     * Forgets a word: drops everything learned about it (its count, and the word
     * pairs it is in) and blocks it, so it is no longer suggested. Writing it
     * again ({@link #learn}) unblocks it. Returns false if the word is unknown.
     */
    public boolean forget(String word) {
        int i = find(canonical(word));
        if (i < 0) return false;
        userTotal -= userCount[i];
        userCount[i] = 0;
        blocked[i] = true;
        HashMap<Integer, Integer> own = bigrams.remove(i);
        if (own != null) bigramTotals.remove(i);
        java.util.Iterator<Map.Entry<Integer, HashMap<Integer, Integer>>> it = bigrams.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, HashMap<Integer, Integer>> e = it.next();
            Integer c = e.getValue().remove(i);
            if (c == null) continue;
            int left = bigramTotals.merge(e.getKey(), -c, Integer::sum);
            if (left <= 0 || e.getValue().isEmpty()) {
                bigramTotals.remove(e.getKey());
                it.remove();
            }
        }
        recompute();
        return true;
    }

    /** log P0(w): the context-free prior. */
    public float logPrior(int i) {
        return logP0[i];
    }

    /** Bigram counts that follow {@code prev}, or null if none. */
    public Map<Integer, Integer> followers(int prev) {
        return prev < 0 ? null : bigrams.get(prev);
    }

    public int followerTotal(int prev) {
        Integer t = bigramTotals.get(prev);
        return t == null ? 0 : t;
    }

    /** log P(w | prev) given the precomputed row for {@code prev}. */
    public double logConditional(int i, Map<Integer, Integer> row, int rowTotal) {
        if (row == null) return logP0[i];
        Integer c = row.get(i);
        double p0 = Math.exp(logP0[i]);
        return Math.log(((c == null ? 0 : c) + BIGRAM_MU * p0) / (rowTotal + BIGRAM_MU));
    }

    /** log(mu / (c(prev) + mu)): the shift applied to every word never seen after {@code prev}. */
    public double unseenShift(int rowTotal) {
        return Math.log(BIGRAM_MU / (rowTotal + BIGRAM_MU));
    }

    /**
     * Records that the user wrote {@code word} after {@code prev} (which may be
     * null). Unknown words are added to the vocabulary. Returns false if the
     * word has no letters and was ignored.
     */
    public boolean learn(String word, String prev) {
        String w = canonical(word);
        if (keyOf(w) == null) return false;
        int i = index.containsKey(w) ? index.get(w) : add(w, 0);
        blocked[i] = false; // written on purpose: no longer forgotten
        userCount[i]++;
        userTotal++;
        int p = find(prev);
        if (p >= 0 && (bigrams.containsKey(p) || bigrams.size() < MAX_BIGRAM_CONTEXTS)) {
            bigrams.computeIfAbsent(p, k -> new HashMap<>()).merge(i, 1, Integer::sum);
            bigramTotals.merge(p, 1, Integer::sum);
        }
        recompute();
        return true;
    }

    /** Takes back one {@link #learn} call, for when the user undoes a commit. */
    public void unlearn(String word, String prev) {
        int i = find(canonical(word));
        if (i < 0 || userCount[i] == 0) return;
        userCount[i]--;
        userTotal--;
        int p = find(prev);
        HashMap<Integer, Integer> row = p < 0 ? null : bigrams.get(p);
        if (row != null && row.containsKey(i)) {
            if (row.merge(i, -1, Integer::sum) <= 0) row.remove(i);
            if (bigramTotals.merge(p, -1, Integer::sum) <= 0) {
                bigramTotals.remove(p);
                bigrams.remove(p);
            }
        }
        recompute();
    }

    /**
     * The form a word is stored in: as written if known, else the known word in
     * any case ("london" is London), else lower-case if the word is only
     * capitalized at the start (as a sentence start or shift would leave it),
     * else as written.
     */
    public String canonical(String w) {
        if (index.containsKey(w)) return w;
        String lower = w.toLowerCase(Locale.ROOT);
        Integer known = lowerIndex.get(lower);
        if (known != null) return words[known];
        if (w.length() > 1 && w.substring(1).equals(w.substring(1).toLowerCase(Locale.ROOT))) {
            return lower;
        }
        return w;
    }

    public void clearUserData() {
        for (Map.Entry<Integer, String> e : formerForm.entrySet()) {
            index.remove(words[e.getKey()]);
            words[e.getKey()] = e.getValue();
            index.put(e.getValue(), e.getKey());
        }
        formerForm.clear();
        Arrays.fill(userCount, 0);
        Arrays.fill(blocked, false);
        userTotal = 0;
        bigrams.clear();
        bigramTotals.clear();
        recompute();
    }

    /**
     * Writes the user's counts: "u TAB word TAB n" and "b TAB prev TAB word TAB n"
     * lines, "x TAB word" for each forgotten word, and "c TAB Word" for each word
     * the user gave capitals (after the counts, which may add the word).
     */
    public void writeUserData(Writer out) throws IOException {
        for (int i = 0; i < size; i++) {
            if (userCount[i] > 0) out.write("u\t" + words[i] + "\t" + userCount[i] + "\n");
            if (blocked[i]) out.write("x\t" + words[i] + "\n");
        }
        for (int i : formerForm.keySet()) out.write("c\t" + words[i] + "\n");
        for (Map.Entry<Integer, HashMap<Integer, Integer>> e : bigrams.entrySet()) {
            String prev = words[e.getKey()];
            for (Map.Entry<Integer, Integer> f : e.getValue().entrySet()) {
                out.write("b\t" + prev + "\t" + words[f.getKey()] + "\t" + f.getValue() + "\n");
            }
        }
    }

    public void readUserData(Reader in) throws IOException {
        BufferedReader r = new BufferedReader(in);
        String line;
        while ((line = r.readLine()) != null) {
            String[] p = line.split("\t");
            try {
                if (p.length == 2 && p[0].equals("x")) {
                    int i = find(p[1]);
                    if (i >= 0) blocked[i] = true;
                } else if (p.length == 2 && p[0].equals("c")) {
                    setForm(p[1]);
                } else if (p.length == 3 && p[0].equals("u") && keyOf(p[1]) != null) {
                    int n = Integer.parseInt(p[2]);
                    if (n <= 0) continue;
                    String w = canonical(p[1]);
                    int i = index.containsKey(w) ? index.get(w) : add(w, 0);
                    userCount[i] += n;
                    userTotal += n;
                } else if (p.length == 4 && p[0].equals("b")) {
                    int a = find(p[1]);
                    int b = find(p[2]);
                    int n = Integer.parseInt(p[3]);
                    if (a < 0 || b < 0 || n <= 0) continue;
                    bigrams.computeIfAbsent(a, k -> new HashMap<>()).merge(b, n, Integer::sum);
                    bigramTotals.merge(a, n, Integer::sum);
                }
            } catch (NumberFormatException ignored) {
                // Skip a damaged line, keep the rest.
            }
        }
        recompute();
    }

    /** A word's letters as indices 0-25, or null if it has none or has non-ASCII letters. */
    public static byte[] keyOf(String w) {
        if (w == null) return null;
        byte[] k = new byte[w.length()];
        int n = 0;
        for (int i = 0; i < w.length(); i++) {
            char c = w.charAt(i);
            int l = Layout.index(c);
            if (l >= 0) k[n++] = (byte) l;
            else if (Character.isLetter(c)) return null;
        }
        return n == 0 ? null : Arrays.copyOf(k, n);
    }

    private int add(String w, double p) {
        if (size == words.length) {
            int cap = Math.max(1024, size * 2);
            words = Arrays.copyOf(words, cap);
            keys = Arrays.copyOf(keys, cap);
            baseP = Arrays.copyOf(baseP, cap);
            userCount = Arrays.copyOf(userCount, cap);
            blocked = Arrays.copyOf(blocked, cap);
            logP0 = Arrays.copyOf(logP0, cap);
        }
        words[size] = w;
        keys[size] = keyOf(w);
        baseP[size] = p;
        index.put(w, size);
        lowerIndex.putIfAbsent(w.toLowerCase(Locale.ROOT), size);
        return size++;
    }

    private void recompute() {
        double userNorm = USER_WEIGHT / (userTotal + USER_PSEUDO_COUNT);
        for (int i = 0; i < size; i++) {
            double p = (1 - USER_WEIGHT) * baseP[i] + userCount[i] * userNorm;
            logP0[i] = (float) Math.log(Math.max(p, MIN_P));
        }
    }
}
