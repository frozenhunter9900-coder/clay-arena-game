package com.clayarena.client.voice;

import java.text.Normalizer;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Turns a chat into mumbling: rough sounds, one letter each, and how loud it is meant.
 * Sounds: vowels A(ah) a(cat) e i E(ee) O(oh) c(aw) U(oo) u(uh) R(er), slides I(eye) Y(ay) W(ow) X(oy); consonants p b t d k g f v s z
 * S(sh) C(ch) J h T(th) m n N(ng) l r w y; ' ' between words, ',' a breath, ':' makes the vowel before it longer.
 * Only Java and (when it is there) ICU for other scripts; no Minecraft in here, so it can be tried outside the game.
 */
public final class Speech {
    /** What is said, 0 = talks, 1 = yells, 2 = screams; asks: the voice goes up at the end. */
    public record Said(String sounds, float level, boolean asks) {}

    /** The longest chat that is read at all. */
    private static final int MOST = 160;

    private Speech() {}

    // ---- how loud ------------------------------------------------------------------------------------------------

    private static final String HYPE = "\uD83D\uDD25\uD83D\uDE31\uD83E\uDD2F\uD83C\uDF89\uD83E\uDD73\uD83D\uDCA5\uD83D\uDE21\uD83E\uDD2C\uD83D\uDE20\uD83D\uDCE2\uD83D\uDCE3\uD83D\uDDE3\uD83D\uDEA8\uD83D\uDE24\uD83E\uDD29\uD83D\uDE80\uD83E\uDEE8\u26A1\uD83D\uDCAF\uD83D\uDE06";
    private static final String LAUGH = "\uD83D\uDE02\uD83E\uDD23\uD83D\uDE05\uD83D\uDE04\uD83D\uDE01\uD83D\uDE00\uD83D\uDC80\u2620", CRY = "\uD83D\uDE2D\uD83D\uDE22\uD83D\uDE25\uD83D\uDE29\uD83D\uDE2B",
            AWW = "\u2764\uD83E\uDD70\uD83D\uDE0D\uD83D\uDC95\uD83D\uDC96\uD83E\uDE77\uD83D\uDC97\uD83D\uDE18\uD83E\uDD7A\uD83D\uDC9C\uD83D\uDC99\uD83D\uDC9A\uD83D\uDC9B\uD83E\uDDE1";
    private static final String[] HYPE_WORDS = {"pog", "hype", "scream", "rage", "yell", "wild", "crazy", "angry", "shock", "letsgo", "lfg", "fire", "party", "poggers", "monkaw", "peepoclap", "ravetime", "headbang"};
    private static final String[] LAUGH_WORDS = {"kek", "lul", "omega", "lmao", "laugh", "icant", "funny", "joy"}, CRY_WORDS = {"sad", "cry", "bibl", "weep", "tear"}, AWW_WORDS = {"love", "heart", "cute", "blush"};

    private static boolean has(String all, int cp) { return all.indexOf(cp) >= 0; }

    private static boolean any(String word, String[] list) {
        for (String s : list) if (word.contains(s)) return true;
        return false;
    }

    /** What an emote sounds like when nothing else is said; upper case H, L, C, A: hype, laugh, cry, aww; 0 = just a hum. */
    private static char mood(String emote) {
        String w = emote.toLowerCase(Locale.ROOT);
        return any(w, HYPE_WORDS) ? 'H' : any(w, LAUGH_WORDS) ? 'L' : any(w, CRY_WORDS) ? 'C' : any(w, AWW_WORDS) ? 'A' : 0;
    }

    /** text: the chat without its commands; emotes: names in it that are pictures (KEKW is not somebody yelling). */
    public static Said read(String text, java.util.Collection<String> emotes) {
        if (text == null) return null;
        int upper = 0, lower = 0, bangs = 0, hyper = 0, pictures = 0;
        char feel = 0;
        boolean asks = false;
        StringBuilder words = new StringBuilder();
        if (text.length() > MOST) text = text.substring(0, MOST);
        for (String w : text.strip().split("\\s+")) {
            String l = w.toLowerCase(Locale.ROOT);
            if (l.startsWith("http://") || l.startsWith("https://") || l.startsWith("www.")) continue;
            boolean typed = w.length() > 2 && w.startsWith("[") && w.endsWith("]"); // TikTok's own: [laugh]
            if (typed || emotes != null && emotes.contains(w)) {
                char m = mood(w);
                pictures++;
                if (m == 'H') hyper++;
                if (feel == 0 || m == 'H') feel = m == 0 ? feel : m;
                continue;
            }
            if (w.matches("[!.]\\p{L}.*")) continue; // a command in the middle of a chat: done, not said
            for (int i = 0; i < w.length(); ) {
                int c = w.codePointAt(i);
                i += Character.charCount(c);
                if (Character.isUpperCase(c)) upper++;
                else if (Character.isLowerCase(c)) lower++;
                if (c == '!' || c == 0xFF01 || c == 0xA1 || c == 0x2757 || c == 0x2755) bangs++;
                else if (c == 0x203C) bangs += 2;
                else if (c == '?' || c == 0xFF1F || c == 0x2049) asks = true;
                else if (c > 0x2000 && !Character.isLetterOrDigit(c) && Character.getType(c) == Character.OTHER_SYMBOL) {
                    pictures++;
                    char m = has(HYPE, c) ? 'H' : has(LAUGH, c) ? 'L' : has(CRY, c) ? 'C' : has(AWW, c) ? 'A' : 0;
                    if (m == 'H') hyper++;
                    if (m != 0 && (feel == 0 || m == 'H')) feel = m;
                    words.append(' ');
                    continue;
                }
                words.appendCodePoint(c);
            }
            words.append(' ');
        }
        boolean caps = upper >= 2 && upper >= (upper + lower) * 0.7;
        float more = (bangs == 0 ? 0 : Math.min(1, 0.2f + 0.2f * (bangs - 1))) + (hyper == 0 ? 0 : Math.min(1, 0.4f + 0.25f * (hyper - 1)));
        float level = caps ? 1 + Math.min(1, more) : 0.8f * Math.min(1, more);
        String s = sounds(words.toString());
        if (s.isBlank()) {
            if (pictures == 0 && bangs == 0) return null;
            s = switch (feel) {
                case 'H' -> "wU:::"; // wooo
                case 'L' -> pictures > 2 ? "hahahahaha" : "hahaha";
                case 'C' -> "wA::Ah";
                case 'A' -> "Ac::";
                default -> bangs > 0 ? "hY:" : "m:m";
            };
        }
        return new Said(s, level, asks && bangs == 0);
    }

    // ---- which sounds --------------------------------------------------------------------------------------------

    private static final Map<String, String> KNOWN = new HashMap<>();
    static {
        String[] k = ("the Tu,you yU,u yU,ur yR,your yOr,youre yOr,to tU,too tU,two tU,do dU,does duz,is iz,are Ar,r Ar,was wuz,what wut,of uv,one wun,once wuns,"
                + "love luv,who hU,yo yO,go gO,so sO,no nO,hi hI,me mE,he hE,she SE,we wE,be bE,my mI,by bI,bye bI,have hav,give giv,come kum,some sum,said sed,"
                + "a u,i I,im Im,ill Il,lol lAl,lmao lumW,lmfao lumufW,omg OemJE,wtf wutTefuk,bro brO,bruh bru:,dude dUd,this Tis,that Tat,they TY,there Ter,their Ter,then Ten,"
                + "with wiT,from frum,were wR,where wer,why wI,how hW,now nW,wow wW,ok OkY,okay OkY,k kY,and and,an an,put put,good gud,could kud,would wud,should Sud,look luk,"
                + "gg JEJE,w dub,l el,hello helO,hey hY,ayo YO,people pEpul,please plEz,pls plEz,plz plEz,thanks TaNks,ty TaNkyU,thx TaNks,rn rItnW,idk IdOnO,fr frfr,ngl nOtgunulI,"
                + "live lIv,stream strEm,tiktok tiktAk,nice nIs,noob nUb,ez EzE,op OpE,king kiN,win win,won wun,eye I,here hEr,every evrE,says sez,goat gOt,any enE,many menE,"
                + "water woter,friend frend,because bEkuz,been bin,war wor,soldier sOlJR,soldiers sOlJRz,dead ded,head hed,great grYt,yeah yea,yea yea,nah na:,haha haha,uh u:,huh hu,"
                + "fuck fuk,shit Sit,xd eksdE,off of,phone fOn,sure SUr,sword sord,power pWR,put put,laugh laf,move mUv,only OnlE,over OvR,very verE").split(",");
        for (String e : k) KNOWN.put(e.substring(0, e.indexOf(' ')), e.substring(e.indexOf(' ') + 1));
    }
    private static final String[] LETTER = {"Y", "bE", "sE", "dE", "E", "ef", "JE", "YC", "I", "JY", "kY", "el", "em", "en", "O", "pE", "kyU", "Ar", "es", "tE", "yU", "vE", "dub", "eks", "wI", "zE"};
    private static final String[] DIGIT = {"zErO", "wun", "tU", "TrE", "for", "fIv", "siks", "sevn", "Yt", "nIn"};
    /** Longest first within a letter. */
    private static final String[][] RULES = {
            {"tion", "Sun"}, {"sion", "Zun"}, {"ough", "O"}, {"augh", "c"}, {"eigh", "Y"}, {"igh", "I"}, {"tch", "C"}, {"dge", "J"}, {"sch", "sk"}, {"eau", "O"}, {"ous", "us"}, {"ing", "iN"}, {"air", "er"}, {"ear", "Er"}, {"oor", "or"}, {"our", "Wr"},
            {"ch", "C"}, {"sh", "S"}, {"th", "T"}, {"ph", "f"}, {"wh", "w"}, {"ck", "k"}, {"ng", "N"}, {"qu", "kw"}, {"kn", "n"}, {"wr", "r"}, {"gh", "g"}, {"zh", "J"}, {"kh", "k"}, {"ts", "ts"},
            {"ee", "E"}, {"ea", "E"}, {"ai", "Y"}, {"ay", "Y"}, {"ei", "Y"}, {"ey", "E"}, {"ie", "E"}, {"oo", "U"}, {"ou", "W"}, {"ow", "W"}, {"oa", "O"}, {"oi", "X"}, {"oy", "X"}, {"au", "c"}, {"aw", "c"}, {"ew", "yU"}, {"ue", "U"}, {"ui", "U"},
            {"er", "R"}, {"ir", "R"}, {"ur", "R"}, {"ar", "Ar"}, {"or", "or"}, {"al", "cl"},
            {"a", "a"}, {"b", "b"}, {"c", "k"}, {"d", "d"}, {"e", "e"}, {"f", "f"}, {"g", "g"}, {"h", "h"}, {"i", "i"}, {"j", "J"}, {"k", "k"}, {"l", "l"}, {"m", "m"}, {"n", "n"}, {"o", "A"}, {"p", "p"}, {"q", "k"}, {"r", "r"}, {"s", "s"}, {"t", "t"},
            {"u", "u"}, {"v", "v"}, {"w", "w"}, {"x", "ks"}, {"y", "E"}, {"z", "z"}};

    static final String VOWELS = "AaeiEOcUuRIYWXo";

    private static String sounds(String text) {
        StringBuilder out = new StringBuilder();
        for (String raw : latin(text).split("\\s+")) {
            StringBuilder w = new StringBuilder();
            boolean pause = false;
            for (char c : raw.toCharArray()) {
                if (c >= 'a' && c <= 'z') w.append(c);
                else if (c >= '0' && c <= '9') {
                    word(out, w);
                    out.append(DIGIT[c - '0']).append(' ');
                } else if (",.;:!?-_/".indexOf(c) >= 0) {
                    word(out, w);
                    pause = true;
                } // an apostrophe joins: don't
            }
            word(out, w);
            if (pause && !out.isEmpty() && out.charAt(out.length() - 1) != ',') out.append(',');
        }
        return out.toString().strip();
    }

    private static void word(StringBuilder out, StringBuilder w) {
        if (w.isEmpty()) return;
        out.append(word(w.toString())).append(' ');
        w.setLength(0);
    }

    static String word(String w) {
        String known = KNOWN.get(w);
        if (known != null) return known;
        // "noooo", "yesss": the same letter three times or more is one, held for longer
        StringBuilder b = new StringBuilder();
        int held = -1, more = 0;
        for (int i = 0; i < w.length(); ) {
            int j = i;
            while (j < w.length() && w.charAt(j) == w.charAt(i)) j++;
            int n = j - i;
            b.append(w.charAt(i));
            if (n == 2) b.append(w.charAt(i));
            if (n >= 3 && n > more) { held = b.length() - 1; more = n; }
            i = j;
        }
        String s = b.toString();
        if (held >= 0 && s.length() <= 2 && more >= 3 && "wl".indexOf(s.charAt(held)) >= 0) return (s.charAt(held) == 'w' ? "dub" : "el").repeat(Math.min(4, more)); // WWWW
        String hold = held < 0 ? "" : ":".repeat(Math.min(5, 1 + more / 2));
        known = KNOWN.get(s);
        if (known != null) return hold.isEmpty() ? known : stretch(known, hold);
        boolean vowel = false, hum = true;
        for (char c : s.toCharArray()) {
            vowel |= "aeiouy".indexOf(c) >= 0;
            hum &= "hmszf".indexOf(c) >= 0;
        }
        if (!vowel && !hum && s.length() <= 4) { // "brb": letter by letter
            StringBuilder o = new StringBuilder();
            for (char c : s.toCharArray()) o.append(LETTER[c - 'a']);
            return o.toString();
        }
        StringBuilder o = new StringBuilder();
        int n = s.length();
        boolean silent = n >= 4 && s.endsWith("e") && "aeiou".indexOf(s.charAt(n - 2)) < 0 && "aeiou".indexOf(s.charAt(n - 3)) >= 0 && held != n - 1;
        for (int i = 0; i < n; ) {
            char c = s.charAt(i), next = i + 1 < n ? s.charAt(i + 1) : 0;
            int was = i;
            if (silent && i == n - 1) { i++; continue; }
            if (silent && i == n - 3 && (i == 0 || "aeiou".indexOf(s.charAt(i - 1)) < 0)) { o.append("YEIOU".charAt("aeiou".indexOf(c))); i++; }
            else if (i == n - 1 && n > 1 && "eo".indexOf(c) >= 0) { o.append(c == 'o' ? 'O' : 'E'); i++; }
            else if (c == 'y' && i == 0) { o.append('y'); i++; }
            else if (c == 'y' && i == n - 1 && n <= 3) { o.append('I'); i++; }
            else if ((c == 'c' || c == 'g') && (next == 'e' || next == 'i' || next == 'y')) { o.append(c == 'c' ? 's' : i == 0 ? 'g' : 'J'); i++; }
            else if (next == c && "aeiou".indexOf(c) < 0) { i++; continue; } // tt, ss: once
            else for (String[] r : RULES) if (s.startsWith(r[0], i)) {
                o.append(r[1]);
                i += r[0].length();
                break;
            }
            if (i == was) i++;
            if (held >= was && held < i) { o.append(hold); held = -1; }
        }
        // nothing to open the mouth for in "pfft" and the like: fine; long knots of consonants get an "uh"
        int dry = 0;
        for (int i = 0; i < o.length(); i++) {
            dry = VOWELS.indexOf(o.charAt(i)) >= 0 || o.charAt(i) == ':' ? 0 : dry + 1;
            if (dry == 4) { o.insert(i, 'u'); dry = 0; }
        }
        return o.toString();
    }

    private static String stretch(String s, String hold) {
        for (int i = s.length() - 1; i >= 0; i--) if (VOWELS.indexOf(s.charAt(i)) >= 0) return s.substring(0, i + 1) + hold + s.substring(i + 1);
        return s;
    }

    private static volatile Object translit;

    /** Every script in small plain letters. */
    static String latin(String t) {
        boolean plain = true;
        for (int i = 0; i < t.length() && plain; i++) plain = t.charAt(i) < 0x250 || t.charAt(i) >= 0x2000 && t.charAt(i) < 0x2100;
        if (!plain) {
            t = Normalizer.normalize(t, Normalizer.Form.NFKC);
            try {
                if (translit == null) translit = com.ibm.icu.text.Transliterator.getInstance("Any-Latin");
                t = ((com.ibm.icu.text.Transliterator) translit).transliterate(t);
            } catch (Throwable missing) { translit = missing; } // then letter by letter, below
        }
        t = Normalizer.normalize(t, Normalizer.Form.NFKD).toLowerCase(Locale.ROOT);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < t.length(); ) {
            int c = t.codePointAt(i);
            i += Character.charCount(c);
            int k = Character.getType(c);
            if (c < 128) b.append((char) c);
            else if (k == Character.NON_SPACING_MARK || k == Character.COMBINING_SPACING_MARK || k == Character.FORMAT || k == Character.MODIFIER_LETTER) continue;
            else if (Character.isDigit(c)) b.append((char) ('0' + Character.digit(c, 10)));
            else if (c == 0xDF) b.append("ss");
            else if (c == 0xF8) b.append('o');
            else if (c == 0xE6) b.append('e');
            else if (c == 0x131) b.append('i');
            else if (c == 0x142) b.append('w');
            else if (c == 0x111) b.append('d');
            else if (Character.isLetter(c)) b.append("kmntrslb".charAt((c >> 2) % 8)).append("aeiou".charAt(c % 5)); // no idea: some syllable, always the same one
            else b.append(' ');
        }
        return b.toString();
    }
}
