package com.keyline.engine;

/**
 * The one-dimensional letter layout.
 *
 * Every QWERTY key is projected onto the horizontal axis, keeping the stagger of
 * a physical keyboard for the order, so the strip reads q a z w s x e d c ... and
 * anyone who knows QWERTY already knows roughly where each letter is. The letters
 * are then spaced evenly in that order. Positions are in key widths, from 0 to
 * {@link #WIDTH}.
 */
public final class Layout {
    public static final int LETTERS = 26;
    public static final float WIDTH = 10f;

    private static final String[] ROWS = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
    private static final float[] ROW_OFFSET = {0f, 0.25f, 0.75f};

    private static final float[] X = new float[LETTERS];
    private static final int[] ROW = new int[LETTERS];
    /** Letter indices sorted by position along the strip. */
    private static final int[] ORDER = new int[LETTERS];

    static {
        for (int r = 0; r < ROWS.length; r++) {
            String row = ROWS[r];
            for (int i = 0; i < row.length(); i++) {
                int l = row.charAt(i) - 'a';
                X[l] = ROW_OFFSET[r] + i + 0.5f;
                ROW[l] = r;
            }
        }
        Integer[] boxed = new Integer[LETTERS];
        for (int i = 0; i < LETTERS; i++) boxed[i] = i;
        java.util.Arrays.sort(boxed, (a, b) -> Float.compare(X[a], X[b]));
        for (int i = 0; i < LETTERS; i++) ORDER[i] = boxed[i];
        // Then even spacing in that order, as Minuum did: the stagger's alternating
        // quarter- and half-key gaps made the letters clump (qa, zws, xed, ...).
        for (int i = 0; i < LETTERS; i++) X[ORDER[i]] = (i + 0.5f) * WIDTH / LETTERS;
    }

    private Layout() {}

    /** Position of a letter (0 = 'a') along the strip, in key widths. */
    public static float x(int letter) {
        return X[letter];
    }

    /** QWERTY row of a letter: 0 top, 1 home, 2 bottom. */
    public static int row(int letter) {
        return ROW[letter];
    }

    /** The letter at position {@code i} of the strip, left to right. */
    public static int atRank(int i) {
        return ORDER[i];
    }

    /** Where a letter sits in the left-to-right strip order. */
    public static int rankOf(int letter) {
        for (int i = 0; i < LETTERS; i++) if (ORDER[i] == letter) return i;
        return -1;
    }

    /** The letter whose centre is closest to {@code x}. */
    public static int nearest(float x) {
        int best = 0;
        float bestD = Float.MAX_VALUE;
        for (int l = 0; l < LETTERS; l++) {
            float d = Math.abs(X[l] - x);
            if (d < bestD) {
                bestD = d;
                best = l;
            }
        }
        return best;
    }

    /** Letter index of {@code c}, or -1 if it is not an ASCII letter. */
    public static int index(char c) {
        if (c >= 'a' && c <= 'z') return c - 'a';
        if (c >= 'A' && c <= 'Z') return c - 'A';
        return -1;
    }
}
