package com.keyline.ime;

import android.content.Context;
import android.graphics.Paint;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The emoji picker's contents: Unicode's groups from assets/emoji.txt (built by
 * tools/build_emoji.py), keeping only emoji this phone's fonts can draw, and the
 * user's recently used emoji, which come first.
 */
final class EmojiData {
    /** One per tab: recent, then Unicode's groups in order (the view draws each as a line icon). */
    static final String[] TAB_ICONS = {"🕘", "😀", "👋", "🐻", "🍔", "🚗", "⚽", "💡", "🔣", "🏁"};
    private static final int MAX_RECENT = 36;

    private final List<String[]> groups = new ArrayList<>();
    private final ArrayList<String> recent = new ArrayList<>();

    static EmojiData load(Context c) {
        EmojiData d = new EmojiData();
        Paint probe = new Paint();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                c.getAssets().open("emoji.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null && d.groups.size() < TAB_ICONS.length - 1) {
                int tab = line.indexOf('\t');
                if (tab < 0) continue;
                List<String> kept = new ArrayList<>();
                for (String e : line.substring(tab + 1).split(" ")) {
                    if (!e.isEmpty() && probe.hasGlyph(e)) kept.add(e);
                }
                d.groups.add(kept.toArray(new String[0]));
            }
        } catch (IOException ignored) {
            // No emoji file: the picker shows only recent emoji.
        }
        String saved = Prefs.recentEmoji(c);
        if (!saved.isEmpty()) d.recent.addAll(Arrays.asList(saved.split(" ")));
        return d;
    }

    /** Number of tabs: recent plus the groups. */
    int tabs() {
        return 1 + groups.size();
    }

    /** The emoji on a tab, in the chosen skin tone; tab 0 is recent, as typed. */
    String[] items(Context c, int tab) {
        if (tab == 0) return recent.toArray(new String[0]);
        EmojiTones tones = EmojiTones.get(c);
        String[] group = groups.get(tab - 1).clone();
        for (int i = 0; i < group.length; i++) group[i] = tones.toned(group[i]);
        return group;
    }

    /** For search: each emoji's name words and keywords, in the picker's order. */
    private String[] searchEmoji;
    private String[][] searchNames, searchWords;
    /** The emoji suggested for a word as it's typed (assets/emoji_keywords.txt), best first. */
    private Map<String, String[]> picks;
    private static final int MAX_RESULTS = 160;

    /**
     * Emoji for a search, best first, in the chosen skin tone: each word of
     * {@code query} must begin a word of an emoji's name or keywords. Ranked by
     * the emoji suggested for the word as typed, then a whole word of the name,
     * then the start of one, then keywords; ties in the picker's order. Empty for
     * an empty query.
     */
    String[] search(Context c, String query) {
        String[] terms = query.trim().toLowerCase(Locale.ROOT).split("\\s+");
        if (terms.length == 0 || terms[0].isEmpty()) return new String[0];
        loadSearch(c);
        String[] chosen = picks.get(terms[terms.length - 1]);
        List<Integer> found = new ArrayList<>();
        List<Integer> scores = new ArrayList<>();
        for (int i = 0; i < searchEmoji.length; i++) {
            int score = 0;
            for (String t : terms) {
                int best = 0;
                for (String w : searchNames[i]) {
                    if (w.equals(t)) best = Math.max(best, 4);
                    else if (w.startsWith(t)) best = Math.max(best, 3);
                }
                for (String w : searchWords[i]) {
                    if (w.equals(t)) best = Math.max(best, 2);
                    else if (w.startsWith(t)) best = Math.max(best, 1);
                }
                if (best == 0) {
                    score = 0;
                    break;
                }
                score += best;
            }
            if (score == 0) continue;
            if (chosen != null) {
                for (int k = 0; k < chosen.length; k++) {
                    if (same(chosen[k], searchEmoji[i])) score += 100 - k;
                }
            }
            // A name that is just the query ("cat", "pizza") first of all.
            if (String.join(" ", searchNames[i]).equals(String.join(" ", terms))) score += 50;
            found.add(i);
            scores.add(score);
        }
        Integer[] idx = new Integer[found.size()];
        for (int k = 0; k < idx.length; k++) idx[k] = k;
        Arrays.sort(idx, (a, b) -> scores.get(b) - scores.get(a)); // stable: picker order on ties
        EmojiTones tones = EmojiTones.get(c);
        int n = Math.min(MAX_RESULTS, idx.length);
        String[] out = new String[n];
        for (int k = 0; k < n; k++) out[k] = tones.toned(searchEmoji[found.get(idx[k])]);
        return out;
    }

    private static boolean same(String a, String b) {
        return a.replace("\uFE0F", "").equals(b.replace("\uFE0F", ""));
    }

    private void loadSearch(Context c) {
        if (searchEmoji != null) return;
        Set<String> shown = new HashSet<>();
        for (String[] g : groups) shown.addAll(Arrays.asList(g));
        List<String> emoji = new ArrayList<>();
        List<String[]> names = new ArrayList<>(), words = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                c.getAssets().open("emoji_search.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] f = line.split("\t", -1);
                if (f.length < 3 || !shown.contains(f[0])) continue; // one this phone can't draw
                emoji.add(f[0]);
                names.add(f[1].split(" "));
                words.add(f[2].isEmpty() ? new String[0] : f[2].split(" "));
            }
        } catch (IOException ignored) {
            // No search data: searches find nothing.
        }
        picks = new HashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                c.getAssets().open("emoji_keywords.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab > 0) picks.put(line.substring(0, tab), line.substring(tab + 1).split(" "));
            }
        } catch (IOException ignored) {
            // No keywords: ranking by names alone.
        }
        searchEmoji = emoji.toArray(new String[0]);
        searchNames = names.toArray(new String[0][]);
        searchWords = words.toArray(new String[0][]);
    }

    /** Puts {@code e} first in recent, and saves the list. */
    void use(Context c, String e) {
        // One entry per emoji, in the tone last used.
        String[] forms = EmojiTones.get(c).forms(e);
        if (forms != null) for (String f : forms) recent.remove(f);
        recent.remove(e);
        recent.add(0, e);
        while (recent.size() > MAX_RECENT) recent.remove(recent.size() - 1);
        Prefs.setRecentEmoji(c, String.join(" ", recent));
    }
}
