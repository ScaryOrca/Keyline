package com.keyline.ime;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.keyline.engine.Decoder;
import com.keyline.engine.LanguageModel;
import com.keyline.engine.TouchModel;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The decoder and what it has learned, shared by the keyboard service and the
 * setup screen (one process). Loading happens off the main thread; everything
 * else is called on the main thread only.
 */
public final class Engine {
    private static final String TAG = "Keyline";
    private static final String USER_FILE = "user_words.tsv";
    private static final String TOUCH_FILE = "touch_model.txt";

    private static Engine instance;

    private final Context app;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Runnable> onReady = new ArrayList<>();
    private Decoder decoder;
    /** Emoji suggested for a word (lower case), best first; only ones this phone can draw. */
    private java.util.Map<String, String[]> emojiKeywords = java.util.Collections.emptyMap();
    private int unsavedChanges;

    public static synchronized Engine get(Context context) {
        if (instance == null) instance = new Engine(context.getApplicationContext());
        return instance;
    }

    private Engine(Context app) {
        this.app = app;
        io.execute(this::load);
    }

    /** The decoder, or null while the dictionary is still loading. */
    public Decoder decoder() {
        return decoder;
    }

    /** Emoji to suggest for {@code word}, best first; empty if none (or not loaded yet). */
    public String[] emojiFor(String word) {
        String[] e = word == null ? null : emojiKeywords.get(word.toLowerCase(java.util.Locale.ROOT));
        return e == null ? new String[0] : e;
    }

    /** Runs {@code r} on the main thread once the dictionary is loaded. */
    public void whenReady(Runnable r) {
        if (decoder != null) r.run();
        else onReady.add(r);
    }

    private void load() {
        LanguageModel lm = new LanguageModel();
        TouchModel touch = new TouchModel();
        try (InputStreamReader r = new InputStreamReader(app.getAssets().open("words.txt"), StandardCharsets.UTF_8)) {
            lm.loadBase(r);
        } catch (IOException e) {
            Log.e(TAG, "Could not load the dictionary", e);
        }
        try (InputStreamReader r = new InputStreamReader(app.getAssets().open("bigrams.txt"), StandardCharsets.UTF_8)) {
            lm.loadBigrams(r);
        } catch (IOException e) {
            Log.w(TAG, "Could not load word pairs", e);
        }
        File user = new File(app.getFilesDir(), USER_FILE);
        if (user.exists()) {
            try (InputStreamReader r = new InputStreamReader(new FileInputStream(user), StandardCharsets.UTF_8)) {
                lm.readUserData(r);
            } catch (IOException e) {
                Log.w(TAG, "Could not read learned words", e);
            }
        }
        String touchLine = readSmallFile(new File(app.getFilesDir(), TOUCH_FILE));
        if (touchLine != null) touch.deserialize(touchLine);
        Decoder d = new Decoder(lm, touch);
        java.util.Map<String, String[]> keywords = loadEmojiKeywords();
        main.post(() -> {
            decoder = d;
            emojiKeywords = keywords;
            for (Runnable r : onReady) r.run();
            onReady.clear();
        });
    }

    /** assets/emoji_keywords.txt ("keyword TAB emoji emoji ..."), built by tools/build_emoji_keywords.py. */
    private java.util.Map<String, String[]> loadEmojiKeywords() {
        java.util.HashMap<String, String[]> map = new java.util.HashMap<>();
        android.graphics.Paint probe = new android.graphics.Paint();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new InputStreamReader(
                app.getAssets().open("emoji_keywords.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab <= 0) continue;
                List<String> kept = new ArrayList<>();
                for (String e : line.substring(tab + 1).split(" ")) {
                    if (!e.isEmpty() && probe.hasGlyph(e)) kept.add(e);
                }
                if (!kept.isEmpty()) map.put(line.substring(0, tab), kept.toArray(new String[0]));
            }
        } catch (IOException e) {
            Log.w(TAG, "Could not load emoji keywords", e);
        }
        return map;
    }

    /** Call after each learned word; saves every so often. */
    public void noteChange() {
        if (++unsavedChanges >= 10) save();
    }

    /** Snapshots the learned data on the main thread and writes it in the background. */
    public void save() {
        if (decoder == null || unsavedChanges == 0) return;
        unsavedChanges = 0;
        StringWriter words = new StringWriter();
        try {
            decoder.languageModel().writeUserData(words);
        } catch (IOException e) {
            return; // StringWriter does not throw
        }
        String touch = decoder.touchModel().serialize();
        io.execute(() -> {
            writeAtomically(new File(app.getFilesDir(), USER_FILE), words.toString());
            writeAtomically(new File(app.getFilesDir(), TOUCH_FILE), touch);
        });
    }

    /** Forgets every learned word, bigram and touch adjustment. */
    public void resetLearning() {
        whenReady(() -> {
            decoder.languageModel().clearUserData();
            decoder.touchModel().reset();
            unsavedChanges = 0;
            io.execute(() -> {
                new File(app.getFilesDir(), USER_FILE).delete();
                new File(app.getFilesDir(), TOUCH_FILE).delete();
            });
        });
    }

    private static String readSmallFile(File f) {
        if (!f.exists()) return null;
        try (InputStreamReader r = new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8)) {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[1024];
            int n;
            while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
            return sb.toString();
        } catch (IOException e) {
            return null;
        }
    }

    private static void writeAtomically(File target, String content) {
        File tmp = new File(target.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            w.write(content);
        } catch (IOException e) {
            Log.w(TAG, "Could not save " + target.getName(), e);
            return;
        }
        if (!tmp.renameTo(target)) Log.w(TAG, "Could not replace " + target.getName());
    }
}
