package com.keyline.ime;

import android.content.Context;
import android.graphics.Paint;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Skin tones, from assets/emoji_tones.txt (built by tools/build_emoji.py): for
 * each emoji that takes one, its five toned forms. The user's chosen tone
 * ({@link Prefs#skinTone}) applies everywhere emoji are offered.
 */
final class EmojiTones {
    /** Tones, counting the default yellow: 0 (default) to 5 (dark). */
    static final int TONES = 6;

    private static EmojiTones instance;

    /** Base emoji to its six forms, the base first. */
    private final Map<String, String[]> forms = new HashMap<>();
    /** Any form (toned or not) to its base. */
    private final Map<String, String> bases = new HashMap<>();
    private final Context app;

    private EmojiTones(Context c) {
        app = c.getApplicationContext();
        Paint probe = new Paint();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                app.getAssets().open("emoji_tones.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab < 0) continue;
                String base = line.substring(0, tab);
                String[] toned = line.substring(tab + 1).split(" ");
                if (toned.length != TONES - 1) continue;
                String[] all = new String[TONES];
                all[0] = base;
                boolean drawable = true;
                for (int i = 0; i < toned.length; i++) {
                    all[i + 1] = toned[i];
                    drawable &= probe.hasGlyph(toned[i]);
                }
                if (!drawable) continue; // this phone's fonts can't show the tones
                forms.put(base, all);
                for (String f : all) bases.put(f, base);
            }
        } catch (IOException ignored) {
            // No tones file: emoji stay as they are.
        }
    }

    static synchronized EmojiTones get(Context c) {
        if (instance == null) instance = new EmojiTones(c);
        return instance;
    }

    /** The six forms of {@code e}'s emoji, the default first; null if it takes no tone. */
    String[] forms(String e) {
        String base = bases.get(e);
        return base == null ? null : forms.get(base);
    }

    /** {@code e} in the user's chosen tone (unchanged if it takes none). */
    String toned(String e) {
        String[] f = forms(e);
        return f == null ? e : f[Prefs.skinTone(app)];
    }

    /** Which of its forms {@code e} is: 0 (default) to 5; 0 if it takes no tone. */
    int toneOf(String e) {
        String[] f = forms(e);
        if (f == null) return 0;
        for (int i = 0; i < f.length; i++) if (f[i].equals(e)) return i;
        return 0;
    }
}
