package com.keyline.ime;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Text copied lately, newest first, as other keyboards keep it: an item lasts an
 * hour unless pinned, and pinned ones stay until unpinned or deleted. Kept in a
 * file (in the app's no-backup folder), so a restart keeps the hour's copies.
 * Callers leave out what shouldn't be kept: copies marked sensitive, and copies
 * made in a password field or incognito.
 */
final class ClipHistory {
    static final long LIFETIME_MS = 60 * 60 * 1000L;
    /** Unpinned items kept at most, and the longest text kept. */
    static final int MAX_ITEMS = 30, MAX_LENGTH = 20_000;

    static final class Item {
        final String text;
        final long time;
        boolean pinned;

        Item(String text, long time, boolean pinned) {
            this.text = text;
            this.time = time;
            this.pinned = pinned;
        }
    }

    private final File file;
    private final List<Item> items = new ArrayList<>();

    ClipHistory(File file) {
        this.file = file;
    }

    /** The history in {@code dir}, as saved there, less what has expired. */
    static ClipHistory load(File dir) {
        ClipHistory h = new ClipHistory(new File(dir, "clips.txt"));
        if (h.file.exists()) {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(
                    new FileInputStream(h.file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    String[] f = line.split("\t", 3);
                    if (f.length < 3) continue;
                    try {
                        h.items.add(new Item(unescape(f[2]), Long.parseLong(f[1]), f[0].equals("p")));
                    } catch (NumberFormatException ignored) {
                        // a damaged line: skipped
                    }
                }
            } catch (IOException ignored) {
                // nothing kept: an empty history
            }
        }
        return h;
    }

    /** Newest first, less any unpinned item over an hour old. */
    List<Item> items(long now) {
        prune(now);
        return Collections.unmodifiableList(items);
    }

    /** The newest item, or null. */
    Item latest(long now) {
        prune(now);
        return items.isEmpty() ? null : items.get(0);
    }

    /** {@code text} copied at {@code now}: to the top, once (a pin stays with it). */
    void add(String text, long now) {
        if (text == null || text.trim().isEmpty()) return;
        if (text.length() > MAX_LENGTH) text = text.substring(0, MAX_LENGTH);
        boolean pinned = false;
        for (int i = items.size() - 1; i >= 0; i--) {
            if (items.get(i).text.equals(text)) pinned |= items.remove(i).pinned;
        }
        items.add(0, new Item(text, now, pinned));
        prune(now);
        int unpinned = 0;
        for (int i = 0; i < items.size(); i++) {
            if (!items.get(i).pinned && ++unpinned > MAX_ITEMS) items.remove(i--);
        }
    }

    void setPinned(Item item, boolean pinned) {
        item.pinned = pinned;
    }

    void remove(Item item) {
        items.remove(item);
    }

    private void prune(long now) {
        for (int i = items.size() - 1; i >= 0; i--) {
            Item it = items.get(i);
            if (!it.pinned && (now - it.time > LIFETIME_MS || it.time > now + LIFETIME_MS)) items.remove(i);
        }
    }

    /** Writes the history out; quietly keeps the old file if it can't. */
    void save() {
        File tmp = new File(file.getPath() + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            for (Item it : items) {
                w.write((it.pinned ? "p" : "u") + "\t" + it.time + "\t" + escape(it.text) + "\n");
            }
        } catch (IOException e) {
            tmp.delete();
            return;
        }
        if (!tmp.renameTo(file)) tmp.delete();
    }

    static String escape(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default: b.append(c);
            }
        }
        return b.toString();
    }

    static String unescape(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                b.append(n == 'n' ? '\n' : n == 'r' ? '\r' : n == 't' ? '\t' : n);
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }
}
