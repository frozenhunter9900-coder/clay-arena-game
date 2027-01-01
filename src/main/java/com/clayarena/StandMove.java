package com.clayarena;

import java.util.regex.Pattern;

/** "!get up", "!stand", "!walk", also with a "." and as they get mistyped: a walk round the stands. */
final class StandMove {
    private StandMove() { }

    private static final Pattern WALK = Pattern.compile("(?<!\\S)[!.]\\s?(?:g[ei]t+\\s?up+|gte\\s?up|gt\\s?up|stand+(?:\\s?up)?|stnad|satnd|stadn|stan|walk+(?:\\s?a?round)?|wlak|wakl|wak|walkin+g?|wander|stroll|roam)(?![\\p{L}\\p{N}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    static boolean asked(String text) { return text != null && WALK.matcher(text).find(); }

    /** The chat without it, for the bubble: it is done, not said. */
    static String strip(String text) { return text == null ? null : WALK.matcher(text).replaceAll("").replaceAll("\\s+", " ").strip(); }
}
