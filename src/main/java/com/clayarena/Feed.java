package com.clayarena;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Recent gifts and combat events, shown in chat, on the action bar and in the browser overlay. */
public final class Feed {
    public static final int NEUTRAL = 0, RED = 1, BLUE = 2, GOLD = 3;

    public record Line(long time, String text, int color) {}

    private final Deque<Line> lines = new ArrayDeque<>();
    private final List<Line> unsent = new ArrayList<>();

    public synchronized void add(String text, int color) {
        Line l = new Line(System.currentTimeMillis(), text, color);
        lines.addFirst(l);
        while (lines.size() > 12) lines.removeLast();
        unsent.add(l);
    }

    /** Only for the web overlay: nothing on the streamer's own screen. */
    public synchronized void quiet(String text, int color) {
        lines.addFirst(new Line(System.currentTimeMillis(), text, color));
        while (lines.size() > 12) lines.removeLast();
    }

    public synchronized List<Line> recent() { return List.copyOf(lines); }

    /** Lines not yet pushed to players' chat (Hud drains this). */
    public synchronized List<Line> drain() {
        List<Line> out = List.copyOf(unsent);
        unsent.clear();
        return out;
    }

    public synchronized void clear() {
        lines.clear();
        unsent.clear();
    }
}
