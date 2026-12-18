import com.keyline.engine.Decoder;
import com.keyline.engine.LanguageModel;
import com.keyline.engine.Layout;
import com.keyline.engine.TouchModel;

import java.io.FileReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Simulated typist: picks words by corpus frequency, taps each letter with
 * Gaussian noise, and reports how often the decoder's first choice (what space
 * commits) and its top three are right.
 *
 * With a slip rate, that share of words (of 3+ letters) has one slip: half a
 * letter not tapped (never the last), half an extra tap near a letter. The
 * penalty is the decoder's cost of a slip; "off" disables slips in decoding.
 *
 * Usage: ./gradlew -q simulate --args="words.txt [sigma] [trials] [biasShift] [adaptFirst] [slipRate] [penalty|off]"
 *
 * Sentence mode types held-out sentences word by word, with the true previous
 * word as context, and also scores next-word prediction (is the next word in
 * the top three?). Corpus pairs are loaded unless "none"; mu tunes them.
 *
 *        ./gradlew -q simulate --args="words.txt --sentences held_out.txt bigrams.txt|none [mu] [sentences] [mergeRate] [splitPenalty|off]"
 *
 * With a merge rate, that share of words is typed together with the next one,
 * as if the space between them were missed; the target is then "first second".
 */
public class Simulate {
    public static void main(String[] args) throws Exception {
        if (args.length > 1 && args[1].equals("--sentences")) {
            sentences(args);
            return;
        }
        String dict = args[0];
        float sigma = args.length > 1 ? Float.parseFloat(args[1]) : 0.4f;
        int trials = args.length > 2 ? Integer.parseInt(args[2]) : 3000;
        float shift = args.length > 3 ? Float.parseFloat(args[3]) : 0f;
        int adapt = args.length > 4 ? Integer.parseInt(args[4]) : 0;
        double slipRate = args.length > 5 ? Double.parseDouble(args[5]) : 0;
        String penaltyArg = args.length > 6 ? args[6] : String.valueOf(Decoder.DEFAULT_EDIT_PENALTY);

        LanguageModel lm = new LanguageModel();
        try (FileReader r = new FileReader(dict)) {
            lm.loadBase(r);
        }
        TouchModel touch = new TouchModel();
        Decoder decoder = new Decoder(lm, touch);
        decoder.setEditPenalty(penaltyArg.equals("off") ? Double.NEGATIVE_INFINITY : Double.parseDouble(penaltyArg));

        // Sample targets from the 5000 most common words, in proportion to frequency.
        int pool = Math.min(5000, lm.size());
        double[] cdf = new double[pool];
        double acc = 0;
        for (int i = 0; i < pool; i++) cdf[i] = acc += Math.exp(lm.logPrior(i));
        Random rnd = new Random(42);

        // Optional warm-up: the user accepts words, and the touch model learns from them.
        for (int t = 0; t < adapt; t++) {
            String w = lm.word(sample(cdf, rnd));
            byte[] key = LanguageModel.keyOf(w);
            for (byte l : key) touch.observe(noisy(l, sigma, shift, rnd), l);
        }

        int top1 = 0, top3 = 0, letters = 0;
        long nanos = 0;
        for (int t = 0; t < trials; t++) {
            String w = lm.word(sample(cdf, rnd));
            byte[] key = LanguageModel.keyOf(w);
            List<Decoder.Tap> taps = new ArrayList<>();
            for (byte l : key) taps.add(Decoder.Tap.at(noisy(l, sigma, shift, rnd)));
            if (key.length >= 3 && rnd.nextDouble() < slipRate) {
                if (rnd.nextBoolean()) {
                    taps.remove(rnd.nextInt(key.length - 1)); // a letter not tapped
                } else {
                    int at = rnd.nextInt(key.length + 1); // an extra tap, near a neighbour
                    int near = key[Math.min(at, key.length - 1)];
                    taps.add(at, Decoder.Tap.at(noisy(near, sigma * 2, shift, rnd)));
                }
            }
            long t0 = System.nanoTime();
            Decoder.Result res = decoder.decode(taps, null, 3, 2);
            nanos += System.nanoTime() - t0;
            letters += key.length;
            if (res.best().word.equals(w)) top1++;
            for (int i = 0; i < Math.min(3, res.words.size()); i++) {
                if (res.words.get(i).word.equals(w)) {
                    top3++;
                    break;
                }
            }
        }
        System.out.printf("sigma=%.2f shift=%.2f adapt=%d slips=%.2f penalty=%s learnedSigma=%.3f  top1=%.1f%%  top3=%.1f%%  avg %.2f ms/decode (%.1f letters)%n",
                sigma, shift, adapt, slipRate, penaltyArg, touch.sigma(), 100.0 * top1 / trials, 100.0 * top3 / trials,
                nanos / 1e6 / trials, letters / (double) trials);
    }

    static void sentences(String[] args) throws Exception {
        LanguageModel lm = new LanguageModel();
        try (FileReader r = new FileReader(args[0])) {
            lm.loadBase(r);
        }
        String pairs = args[3];
        if (!pairs.equals("none")) {
            try (FileReader r = new FileReader(pairs)) {
                lm.loadBigrams(r);
            }
        }
        if (args.length > 4) lm.setBaseBigramMu(Double.parseDouble(args[4]));
        int limit = args.length > 5 ? Integer.parseInt(args[5]) : 3000;
        Decoder decoder = new Decoder(lm, new TouchModel());
        double mergeRate = args.length > 6 ? Double.parseDouble(args[6]) : 0;
        String splitArg = args.length > 7 ? args[7] : String.valueOf(Decoder.DEFAULT_SPLIT_PENALTY);
        decoder.setSplitPenalty(splitArg.equals("off") ? Double.NEGATIVE_INFINITY : Double.parseDouble(splitArg));
        int merged = 0, mergedRight = 0, falseSplits = 0;
        Random rnd = new Random(7);
        java.util.regex.Pattern token = java.util.regex.Pattern.compile("[a-z]+(?:'[a-z]+)*");
        int words = 0, top1 = 0, top3 = 0, predicted = 0, withPrev = 0, done = 0;
        try (java.io.BufferedReader r = new java.io.BufferedReader(new FileReader(args[2]))) {
            String line;
            while ((line = r.readLine()) != null && done++ < limit) {
                java.util.regex.Matcher m = token.matcher(line.toLowerCase(java.util.Locale.ROOT).replace('\u2019', '\''));
                List<Integer> ids = new ArrayList<>();
                while (m.find()) {
                    String tok = m.group();
                    ids.add(tok.startsWith("tom") || tok.startsWith("mary") ? -1 : lm.find(tok));
                }
                String prev = null;
                for (int at = 0; at < ids.size(); at++) {
                    int i = ids.get(at);
                    if (i < 0) {
                        prev = null;
                        continue;
                    }
                    String w = lm.word(i);
                    if (at + 1 < ids.size() && ids.get(at + 1) >= 0 && rnd.nextDouble() < mergeRate) {
                        // This word and the next, with no space between.
                        int j = ids.get(++at);
                        String target = w + " " + lm.word(j);
                        List<Decoder.Tap> taps = new ArrayList<>();
                        for (byte l : lm.key(i)) taps.add(Decoder.Tap.at(noisy(l, 0.4f, 0f, rnd)));
                        for (byte l : lm.key(j)) taps.add(Decoder.Tap.at(noisy(l, 0.4f, 0f, rnd)));
                        if (taps.size() <= Decoder.MAX_TAPS) {
                            merged++;
                            if (decoder.decode(taps, prev, 3, 2).best().word.equals(target)) mergedRight++;
                        }
                        prev = lm.word(j);
                        continue;
                    }
                    if (prev != null) {
                        withPrev++;
                        if (lm.predict(prev, 3).contains(w)) predicted++;
                    }
                    List<Decoder.Tap> taps = new ArrayList<>();
                    for (byte l : lm.key(i)) taps.add(Decoder.Tap.at(noisy(l, 0.4f, 0f, rnd)));
                    Decoder.Result res = decoder.decode(taps, prev, 3, 2);
                    words++;
                    if (res.best().word.equals(w)) top1++;
                    else if (res.best().kind == Decoder.Candidate.SPLIT) falseSplits++;
                    for (int k = 0; k < Math.min(3, res.words.size()); k++) {
                        if (res.words.get(k).word.equals(w)) {
                            top3++;
                            break;
                        }
                    }
                    prev = w;
                }
            }
        }
        System.out.printf("pairs=%s mu=%s split=%s  words=%d  top1=%.1f%%  top3=%.1f%%  next in top 3 predictions=%.1f%%"
                        + "  wrongly split=%.2f%%  merged=%d fixed=%.1f%%%n",
                pairs.equals("none") ? "none" : "corpus", args.length > 4 ? args[4] : "default", splitArg, words,
                100.0 * top1 / words, 100.0 * top3 / words, 100.0 * predicted / Math.max(1, withPrev),
                100.0 * falseSplits / words, merged, 100.0 * mergedRight / Math.max(1, merged));
    }

    static float noisy(int letter, float sigma, float shift, Random rnd) {
        float x = Layout.x(letter) + shift + (float) rnd.nextGaussian() * sigma;
        return Math.max(0f, Math.min(Layout.WIDTH, x));
    }

    static int sample(double[] cdf, Random rnd) {
        double u = rnd.nextDouble() * cdf[cdf.length - 1];
        int lo = 0, hi = cdf.length - 1;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (cdf[mid] < u) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }
}
