package com.keyline.ime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.List;

public class ClipHistoryTest {
    @Rule
    public TemporaryFolder dir = new TemporaryFolder();

    private static final long HOUR = ClipHistory.LIFETIME_MS;

    @Test
    public void newestFirstAndOnce() {
        ClipHistory h = new ClipHistory(new File("unused"));
        h.add("a", 0);
        h.add("b", 1);
        h.add("a", 2);
        List<ClipHistory.Item> items = h.items(3);
        assertEquals(2, items.size());
        assertEquals("a", items.get(0).text);
        assertEquals("b", items.get(1).text);
    }

    @Test
    public void unpinnedExpireAfterAnHourPinnedStay() {
        ClipHistory h = new ClipHistory(new File("unused"));
        h.add("keep", 0);
        h.add("go", 0);
        h.setPinned(h.items(0).get(1), true); // "keep"
        List<ClipHistory.Item> items = h.items(HOUR + 1);
        assertEquals(1, items.size());
        assertEquals("keep", items.get(0).text);
    }

    @Test
    public void survivesSavingIncludingLineBreaks() throws Exception {
        File d = dir.newFolder();
        ClipHistory h = ClipHistory.load(d);
        h.add("line one\nline\ttwo \\ end", System.currentTimeMillis());
        h.add("pinned", System.currentTimeMillis());
        h.setPinned(h.items(System.currentTimeMillis()).get(0), true);
        h.save();
        List<ClipHistory.Item> back = ClipHistory.load(d).items(System.currentTimeMillis());
        assertEquals(2, back.size());
        assertTrue(back.get(0).pinned);
        assertEquals("line one\nline\ttwo \\ end", back.get(1).text);
    }
}
