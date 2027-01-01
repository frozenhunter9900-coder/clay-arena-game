package com.clayarena;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the give command out of a chat, however viewers spell it: "!give", "! Give All", "!giveall",
 * "/give everything", "!giv all", "give all". Words come from the config; a command written with a "!" there only counts
 * with a mark (! / . #) in front, the others also when the whole chat is nothing but the command.
 */
final class GiveWords {
    private GiveWords() { }

    /** A word, with the mark right before it if there is one. "wow! give" has no mark: the ! belongs to "wow". */
    private static final Pattern WORD = Pattern.compile("(?:(?<=^|\\s)([!/.#\\\\]+)\\s*)?([a-z]+)");
    private static final Set<String> FILLER = Set.of("my", "please", "pls", "plz", "away", "now", "the", "in", "into", "to", "of", "it", "items", "gear");
    private static final Set<String> POLITE = Set.of("please", "pls", "plz", "away", "now");
    private static final Set<String> ASKING = Set.of("me", "us"); // "!give me a sword" asks for something

    /** "", "all", "arena" or "all arena"; null when the chat isn't a give command. */
    static String order(String text, List<String> commands, List<String> allWords, List<String> arenaWords) {
        if (text == null || commands == null) return null;
        String s = Normalizer.normalize(text, Normalizer.Form.NFKD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT)
                .replace('\u00A1', '!').replaceAll("(^|\\s)@\\S+", " ").replaceAll("[_\\-'\"]+", " ").replaceAll("([a-z])\\1{2,}", "$1").strip();
        List<String> words = new ArrayList<>();
        List<Boolean> marks = new ArrayList<>();
        Matcher m = WORD.matcher(s);
        while (m.find()) {
            words.add(m.group(2));
            marks.add(m.group(1) != null);
        }
        for (int i = 0; i < words.size(); i++) {
            boolean mark = marks.get(i);
            if (!mark && i > 0) continue;
            for (String c : commands) {
                String cmd = c == null ? "" : c.toLowerCase(Locale.ROOT).replaceAll("[^a-z]", "");
                if (cmd.isEmpty() || (!mark && c.strip().startsWith("!"))) continue;
                String w = words.get(i), glued = "";
                if (w.startsWith(cmd)) glued = w.substring(cmd.length());
                else if (!mark || !near(w, cmd)) {
                    // a typo with the rest glued on: "!givall", "!gvieall"
                    if (!mark) continue;
                    String rest = null;
                    for (int cut = Math.max(2, cmd.length() - 1); cut <= cmd.length() + 1 && cut < w.length(); cut++) {
                        String r = w.substring(cut);
                        if (near(w.substring(0, cut), cmd) && (any(r, allWords) || any(r, arenaWords))) rest = r;
                    }
                    if (rest == null) continue;
                    glued = rest;
                }
                boolean all = any(glued, allWords), arena = any(glued, arenaWords);
                if (!glued.isEmpty() && !glued.equals("s") && !all && !arena) {
                    // "!giveallarena", else another word ("giveaway", "given")
                    for (String a : allWords) if (glued.startsWith(a) && any(glued.substring(a.length()), arenaWords)) all = arena = true;
                    if (!all) continue;
                }
                List<String> after = words.subList(i + 1, words.size());
                if (!after.isEmpty() && ASKING.contains(after.get(0))) continue;
                boolean other = false, bare = true;
                for (String a : after) {
                    if (any(a, allWords)) all = true;
                    else if (any(a, arenaWords)) arena = true;
                    else {
                        if (!FILLER.contains(a)) other = true;
                        if (!POLITE.contains(a)) bare = false;
                    }
                }
                if (!mark && (other || !(all || arena || bare))) continue; // just talking
                return ((all ? "all " : "") + (arena ? "arena" : "")).trim();
            }
        }
        return null;
    }

    private static boolean any(String w, List<String> list) {
        if (list != null) for (String x : list) if (x != null && near(w, x.toLowerCase(Locale.ROOT).strip())) return true;
        return false;
    }

    /** The same word, or one slip away: a letter missing, extra, wrong or swapped (the first letter has to be right). */
    static boolean near(String a, String b) {
        if (a.equals(b)) return !a.isEmpty();
        int n = a.length(), k = b.length();
        if (n < 2 || k < 3 || Math.abs(n - k) > 1 || a.charAt(0) != b.charAt(0)) return false;
        int i = 0;
        while (i < Math.min(n, k) && a.charAt(i) == b.charAt(i)) i++;
        if (n == k) return a.substring(i + 1).equals(b.substring(i + 1))
                || (i + 1 < n && a.charAt(i) == b.charAt(i + 1) && a.charAt(i + 1) == b.charAt(i) && a.substring(i + 2).equals(b.substring(i + 2)));
        return n > k ? a.substring(i + 1).equals(b.substring(i)) : a.substring(i).equals(b.substring(i + 1));
    }
}
