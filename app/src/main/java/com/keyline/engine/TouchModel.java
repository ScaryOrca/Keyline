package com.keyline.engine;

import java.util.Locale;

/**
 * P(touch position | intended letter).
 *
 * Each letter's taps are modelled as a Gaussian along the strip, centred on the
 * letter's position plus a learned per-letter bias, with a shared learned
 * spread. A small uniform component absorbs wild taps, so a single stray touch
 * cannot rule a word out.
 *
 * The model adapts to its user: every word the user accepts tells us which
 * letter each tap was aimed at, and the residuals update the bias and spread.
 */
public final class TouchModel {
    public static final float DEFAULT_SIGMA = 0.5f;
    private static final float MIN_SIGMA = 0.2f;
    private static final float MAX_SIGMA = 1.2f;
    private static final float MAX_BIAS = 0.75f;
    /** Probability mass given to "the tap could have been anywhere". */
    private static final float OUTLIER = 0.02f;
    private static final float BIAS_RATE = 0.05f;
    private static final float VARIANCE_RATE = 0.01f;

    private final float[] bias = new float[Layout.LETTERS];
    private float variance = DEFAULT_SIGMA * DEFAULT_SIGMA;
    private long observations;

    public float sigma() {
        return (float) Math.sqrt(variance);
    }

    public long observations() {
        return observations;
    }

    /** Where taps aimed at {@code letter} land on average. */
    public float mean(int letter) {
        return Layout.x(letter) + bias[letter];
    }

    /** Fills {@code out[letter]} with log P(x | letter) for every letter. */
    public void logLikelihoods(float x, float[] out) {
        double var = variance;
        double norm = 1.0 / Math.sqrt(2 * Math.PI * var);
        double floor = OUTLIER / Layout.WIDTH;
        for (int l = 0; l < Layout.LETTERS; l++) {
            double d = x - mean(l);
            double p = (1 - OUTLIER) * norm * Math.exp(-d * d / (2 * var)) + floor;
            out[l] = (float) Math.log(p);
        }
    }

    /** Learns from a tap at {@code x} that the user confirmed was aimed at {@code letter}. */
    public void observe(float x, int letter) {
        float residual = x - Layout.x(letter);
        float b = bias[letter] + BIAS_RATE * (residual - bias[letter]);
        bias[letter] = Math.max(-MAX_BIAS, Math.min(MAX_BIAS, b));
        float e = residual - bias[letter];
        observations++;
        // Leave clear misses out of the spread estimate; the outlier term covers them.
        if (e * e > 9 * variance) return;
        float v = variance + VARIANCE_RATE * (e * e - variance);
        variance = Math.max(MIN_SIGMA * MIN_SIGMA, Math.min(MAX_SIGMA * MAX_SIGMA, v));
    }

    public void reset() {
        java.util.Arrays.fill(bias, 0f);
        variance = DEFAULT_SIGMA * DEFAULT_SIGMA;
        observations = 0;
    }

    /**
     * The layout the biases are measured against. Saved models from another keep
     * their spread but start their biases again.
     */
    private static final String LAYOUT_TAG = "even";

    /** One line: the layout, variance, observation count, then the 26 biases. */
    public String serialize() {
        StringBuilder sb = new StringBuilder(LAYOUT_TAG).append(' ');
        sb.append(String.format(Locale.ROOT, "%.5f %d", variance, observations));
        for (float b : bias) sb.append(String.format(Locale.ROOT, " %.5f", b));
        return sb.toString();
    }

    public void deserialize(String line) {
        String[] p = line.trim().split(" ");
        boolean sameLayout = p.length > 0 && p[0].equals(LAYOUT_TAG);
        if (sameLayout) p = java.util.Arrays.copyOfRange(p, 1, p.length);
        if (p.length != 2 + Layout.LETTERS) return;
        try {
            float v = Float.parseFloat(p[0]);
            long n = Long.parseLong(p[1]);
            float[] b = new float[Layout.LETTERS];
            for (int i = 0; i < Layout.LETTERS; i++) b[i] = Float.parseFloat(p[2 + i]);
            variance = Math.max(MIN_SIGMA * MIN_SIGMA, Math.min(MAX_SIGMA * MAX_SIGMA, v));
            observations = n;
            if (sameLayout) System.arraycopy(b, 0, bias, 0, Layout.LETTERS);
            else java.util.Arrays.fill(bias, 0f); // measured against the old positions
        } catch (NumberFormatException ignored) {
            // Keep the current model rather than load a corrupt one.
        }
    }
}
