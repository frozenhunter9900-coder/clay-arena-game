package com.clayarena;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "!cam focus @name" and "!cam auto": moderators, the crew and the streamer put the TV cameras on somebody's soldier,
 * from the stream chat, from Minecraft's chat or from the media control panel. All three end up in {@link Stadium#focus}.
 * Only what a chat means and who may do it is in here. See FOCUS.md.
 */
final class CamFocus {
    private static final Pattern ORDER = Pattern.compile("(?i)(?<!\\S)[!.]\\s?cam(?:era)?\\s*(focus|auto)(?![\\p{L}\\p{N}])");

    /** auto: back to the automatic cameras. name: what is left of the chat, whoever it is about ("" = nobody named). */
    record Order(boolean auto, String name) {}

    private CamFocus() {}

    /** What a chat asks of the cameras, the name before or after the command; null: nothing. */
    static Order parse(String text) {
        if (text == null) return null;
        Matcher m = ORDER.matcher(text);
        if (!m.find()) return null;
        String after = text.substring(m.end()).strip(), before = text.substring(0, m.start()).strip();
        // "@name !cam focus please" / "hey !cam focus @name": the side with the @ is the name
        String name = after.isEmpty() || after.indexOf('@') < 0 && before.indexOf('@') >= 0 ? before : after;
        int at = name.indexOf('@');
        return new Order(m.group(1).equalsIgnoreCase("auto"), at < 0 ? name : name.substring(at + 1).strip());
    }

    /** For now only the owner of the world, the streamer; the crew's names (/arena crew) come with the media control panel. */
    static boolean crew(ServerPlayer p) { return p.server.isSingleplayerOwner(p.getGameProfile()); }

    /** Who is meant: the platform's own "@" (ids, one a line) first, then the name as it was typed. from: who asks (their own platform goes first), or null. */
    static Viewers.Viewer find(Match match, Viewers.Viewer from, String mentions, String name) {
        if (mentions != null) for (String id : mentions.split("\n")) {
            Viewers.Viewer v = match.viewers.get(id.strip());
            if (v != null) return v;
        }
        return pick(from == null ? match.viewers.all() : match.viewers.near(from), name);
    }

    /** The first word is an @name or a shown name; or a shown name with spaces, the longest that fits; or the only one that begins like this. */
    static Viewers.Viewer pick(Iterable<Viewers.Viewer> all, String name) {
        String line = plain(name);
        if (line.isEmpty()) return null;
        String word = plain(name.strip().split("\\s+", 2)[0]);
        Viewers.Viewer shown = null, spaced = null, begins = null;
        int len = 0, many = 0;
        for (Viewers.Viewer v : all) {
            String id = plain(v.id), n = plain(v.name);
            if (!word.isEmpty() && id.equals(word)) return v; // an @name belongs to one person only
            if (n.isEmpty()) continue;
            if (shown == null && n.equals(word)) shown = v;
            if (v.name.strip().indexOf(' ') > 0 && n.length() > len && line.startsWith(n)) {
                spaced = v;
                len = n.length();
            }
            if (word.length() >= 3 && (id.startsWith(word) || n.startsWith(line))) {
                begins = v;
                many++;
            }
        }
        return spaced != null && len > word.length() ? spaced : shown != null ? shown : spaced != null ? spaced : many == 1 ? begins : null;
    }

    private static String plain(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}._]", ""); }

    /** Does it; its text is one line for whoever asked. by: their name. */
    static Stadium.Focus run(Match match, Order o, Viewers.Viewer from, String mentions, String by) {
        if (o.auto()) return new Stadium.Focus(true, match.stadium.focusAuto(by));
        Viewers.Viewer v = find(match, from, mentions, o.name());
        if (v != null) return match.stadium.focus(v, by, match.config().stadiumFocusSeconds);
        return new Stadium.Focus(false, o.name().isEmpty() ? "Whose soldier? !cam focus @name" : "Nobody called " + o.name() + " is here");
    }

    /** A chat from the stream. True: it was an order for the cameras from somebody who may give it, so it is not said out loud. */
    static boolean chat(Match match, Viewers.Viewer v, ViewerEvent e) {
        Order o = e.role() == null ? null : parse(e.text());
        if (o == null) return false;
        Stadium.Focus said = run(match, o, v, e.mentions(), v.name);
        ClayArena.LOGGER.info("Clay Arena camera focus: {} ({}) asks for {}: {}", v.name, e.role(), o.auto() ? "auto" : "\"" + o.name() + "\"", said.text());
        if (!said.ok()) tell(match, v.name + ": " + said.text()); // it didn't work: only the streamer and the crew hear of it
        return true;
    }

    private static void tell(Match match, String text) {
        for (ServerPlayer p : match.level().getServer().getPlayerList().getPlayers()) if (crew(p)) p.sendSystemMessage(Component.literal("[camera] " + text));
    }
}
