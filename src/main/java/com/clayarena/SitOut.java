package com.clayarena;

import java.util.Locale;
import java.util.regex.Pattern;

/** "!sitout": this soldier stays in the stands for every match, in every mode, until "!join". Remembered with the viewer. */
final class SitOut {
    private SitOut() { }

    private static final Pattern
            // also "!sitour", "!siout", "!sit me out", "!leave", "!quit": what viewers really typed
            OUT = Pattern.compile("(?:^|.*\\s)[!/]\\s?(?:sit+(?:ing)?[\\s_-]*(?:me[\\s_-]*)?(?:o[a-z]{1,3}|ut|ot)|si[\\s_-]*out|set[\\s_-]*out|leave|quit|out)(?![\\p{L}\\p{N}]).*|\\s*sit[\\s_-]*(?:me[\\s_-]*)?out[\\s.!]*", Pattern.DOTALL),
            AFK = Pattern.compile("(?:^|.*\\s)[!/]\\s?(?:afk|lurk(?:ing|er)?)(?![\\p{L}\\p{N}]).*|\\s*(?:afk|lurk(?:ing)?)[\\s.!]*", Pattern.DOTALL),
            SIT = Pattern.compile("(?:^|.*\\s)[!/]\\s?sit(?![\\p{L}\\p{N}]).*", Pattern.DOTALL),
            IN = Pattern.compile("(?:^|.*\\s)[!/]\\s?(?:(?:re)?join(?:[\\s_-]*in)?|enter)(?![\\p{L}\\p{N}]).*", Pattern.DOTALL);

    /** "!afk", "!lurk", or just "afk": sits out, in the very back row, until "!join" or "!fight". */
    static boolean afk(String text) {
        return text != null && AFK.matcher(text.toLowerCase(Locale.ROOT).replace('\u00A1', '!')).matches();
    }

    /** TRUE = sit out, FALSE = join in again, null = the chat is neither. A bare "!sit" sits out too, unless it is the "sit down" order (order = in Red vs. Blue, or fighting right now). */
    static Boolean asked(String text, boolean order) {
        if (text == null) return null;
        String t = text.toLowerCase(Locale.ROOT).replace('\u00A1', '!');
        return OUT.matcher(t).matches() || !order && SIT.matcher(t).matches() ? Boolean.TRUE : IN.matcher(t).matches() ? Boolean.FALSE : null;
    }
}
